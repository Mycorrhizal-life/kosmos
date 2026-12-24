(ns knowledgebase.cosmos
  "A pure-functional Cosmos: one ordered world of hyle, syndesmoi and ekdoseis.

  This is the seed of the Clojure core (ROADMAP Phase 3). Everything is an
  immutable map built on persistent data structures, so:
  - every 'mutation' returns a new cosmos while the old one stays intact
    (enfilade-style virtual copies, for free);
  - structural sharing makes forks cost O(log n), not O(universe);
  - there is no global state to serialize — a cosmos value IS the database,
    which is what makes the Phase 5 adapters (memory/SQL/IPFS) trivial.

  Nomenclature: docs/GLOSSARY.md."
  (:require [clojure.set :as set]
            [knowledgebase.ref :as ref]
            [knowledgebase.topos :as topos]))

(def empty-cosmos
  "The boundless, before anything exists."
  {:hyle       (sorted-map)  ;; topos -> piece, sorted so hyle-page resumes O(log n)
   :links-fwd  {}             ;; topos -> #{topos}
   :links-back {}             ;; topos -> #{topos}
   :by-author  {}             ;; demiourgos name -> #{topos} (index, never walked)
   :spans      {}             ;; source topos -> #{span-topos} (G2 sub-payloads)
   ;; topos -> ISO-8601 instant the piece was ADMITTED: server-assigned, outside every
   ;; digest, and a RECORD rather than a derivation (nothing can recompute it). Empty
   ;; is the honest state for a universe whose pieces predate the record.
   :admitted   {}})

;; --- Hyle: admission and retrieval -------------------------------------------

(defn admit
  "Places a piece of hyle into the cosmos under its topos. Idempotent:
  same topos, same piece — content-addressed identity means re-admission
  is a no-op by construction. Maintains the demiourgos index incrementally,
  so author queries stay O(1) however large the cosmos grows (goal c)."
  [cosmos topos piece]
  (let [cosmos' (assoc-in cosmos [:hyle topos] piece)
        cosmos' (if-some [nm (:name (:demiourgos piece))]
                  (update-in cosmos' [:by-author nm] (fnil conj #{}) topos)
                  cosmos')]
    (if (and (= :span (:kind piece)) (string? (:source piece)))
      (update-in cosmos' [:spans (:source piece)] (fnil conj #{}) topos)
      cosmos')))

(defn admit-all
  "Batch admission: folds a seq of [topos piece] pairs into the cosmos."
  [cosmos entries]
  (reduce (fn [k [t p]] (admit k t p)) cosmos entries))

(defn hyle-at
  "Retrieves the piece living at a topos."
  [cosmos topos]
  (get-in cosmos [:hyle topos]))

(defn all-hyle
  "Every piece in the cosmos."
  [cosmos]
  (vals (:hyle cosmos)))

(defn topoi
  "Lazy sequence of every topos in the cosmos — traversal without materializing
  the whole universe in memory."
  [cosmos]
  (keys (:hyle cosmos)))

(defn- migrate-koine
  "Moves a LEGACY `:federation` side map to its renamed key `:koine` (the
  federation → Koine rename). The side map lives in the cosmos MAP, never
  inside a piece, so this rename cannot affect any piece's topos. When a cosmos
  already carries `:koine` (already migrated) the legacy key is dropped."
  [kosmos]
  (if-some [legacy (get kosmos :federation)]
    (-> kosmos (dissoc :federation) (update :koine #(or % legacy)))
    kosmos))

(defn derive-child-index
  "The DERIVED inverse of the authored edges in `pieces` (a `{topos piece}` map,
  or a spine's `{digest meta-slice}` map — both carry `:edition-of`):
  `{parent #{children}}`. ONE derivation, shared by `normalize-cosmos` (restore),
  the metadata path (`store.metadata/children-index`) and the window builder —
  so no reader can disagree about the inverse of an authored edge."
  [pieces]
  (reduce-kv (fn [acc t p]
               (if-some [up (:edition-of p)]
                 (update acc up (fnil conj #{}) t)
                 acc))
             {}
             (or pieces {})))

(defn child-index
  "The children index OF a cosmos: `{parent #{children}}`, the DERIVED inverse of
  every authored `:edition-of`. Rebuilt from the pieces by `normalize-cosmos` (so
  it survives a restore), kept current by `fork`, and unioned by `merge-cosmoi`
  like `:spans`.

  An ABSENT key is DERIVED rather than read as \"no children\": the index is a
  mechanical consequence of the pieces, so its absence must not change an answer —
  a dropped or never-built index would otherwise make every parent look like a
  leaf, which flips an authorization decision (a superseded grant would look in
  force and re-grant a revoked verb). The derivation costs one pass over the
  pieces, and only a cosmos that carries NO index pays it."
  [cosmos]
  (or (:ekdosis-children cosmos)
      (derive-child-index (:hyle cosmos))))

(defn normalize-cosmos
  "Rebuilds a cosmos's :hyle as a sorted map. EDN round-trips (and stores that
  rebuild :hyle from raw pairs) lose sorted-map-ness; call this after restore
  so hyle-page keeps its O(log n) seek instead of degrading to an O(n) scan.
  Also migrates a LEGACY `:federation` side map to `:koine` (see
  `migrate-koine`), so every disk-store restore lands on the current key."
  [kosmos]
  (-> kosmos
      migrate-koine
      (assoc :hyle (into (sorted-map) (:hyle kosmos)))
      ;; spans arrived after the first persisted universes: default the index
      ;; so legacy EDN round-trips keep answering spans-of honestly
      (update :spans #(or % {}))
      ;; the admission RECORD arrived later still: default it to EMPTY, never to a
      ;; backfilled time. An old store therefore loads (not an error) and every read
      ;; reports :unknown — the honest state, and the reason this key exists at all:
      ;; a serving mode that assembles values without the key (the metadata spine)
      ;; can REFUSE an admission-ordered read instead of silently reordering.
      (update :admitted #(or % {}))
      ;; the ekdosis children set is DERIVED from the pieces' own authored
      ;; `:edition-of`, so it is rebuilt here rather than trusted from storage —
      ;; and it is present exactly when some piece HAS a parent, so a childless
      ;; cosmos round-trips to a value equal to the one it was saved from
      ;; (a legacy snapshot's old parent-side `:ekdosis` is simply gone).
      (as-> k (let [idx (derive-child-index (:hyle k))]
                (if (seq idx) (assoc k :ekdosis-children idx)
                    (dissoc k :ekdosis-children))))))

(defn hyle-page
  "A page of [topos piece] entries, for store-backed pagination (Phase 5).
  `after-topos` nil starts from the beginning. Iteration follows the sorted
  order of :hyle, so resuming after a known topos is an O(log n) subseq seek,
  not a linear scan — full-universe crawls stay linear in page count."
  [cosmos after-topos n]
  (let [m    (:hyle cosmos)
        m'   (if (nil? after-topos)
               m
               (subseq m > after-topos))]
    (->> m'
         (take n)
         (mapv identity))))

(defn mark-admitted
  "Records the server-assigned admission instant `at` (an ISO-8601 string) for every
  topos in `topoi` that has no record yet. FIRST WRITE WINS, deliberately: a
  re-admission is idempotent and answers \"this piece is already here\", so it must not
  move the instant — an admission time answers WHEN this universe first accepted the
  piece, not when it was last touched.

  The `:admitted` side map is the ONE part of a cosmos that is neither content (it is
  outside every digest, so it can never re-key a piece) nor a derivation (nothing can
  recompute it — the clock is gone). It is therefore PERSISTED with the snapshot and
  survives `normalize-cosmos`; an entry that was never recorded stays absent, and the
  surface says `:unknown` rather than inventing a time from a file mtime. Server-
  assigned means a caller cannot set it: the write path records it, a piece that
  carries an `:admitted-at` key is merely a different PIECE."
  [cosmos at topoi]
  (reduce (fn [k t]
            (if (or (nil? t) (some? (get-in k [:admitted t])))
              k
              (assoc-in k [:admitted t] at)))
          cosmos
          topoi))

(defn admitted-at
  "The recorded admission instant for `topos`, or nil — and nil is the honest answer
  (`:unknown` on the surface) for every piece admitted before the record existed."
  [cosmos topos]
  (get-in cosmos [:admitted topos]))

(defn admission-recorded?
  "Whether this cosmos VALUE carries an admission record at all. A serving mode that
  assembles values WITHOUT one — the metadata spine carries no timestamps — cannot
  order by admission, and says so instead of pretending every piece is equally old."
  [cosmos]
  (contains? cosmos :admitted))

(defn hyle-page-by-admission
  "A page of [topos piece] entries NEWEST FIRST by admission, for `order=admitted`
  (RULED 2026-10-18: newest-first is the policy, and the surface reports it unchanged
  rather than each caller inverting it).

  THE CURSOR CAVEAT, stated because it is a real property of a descending walk:
  `after-topos` resumes by ADDRESS and an admission instant never moves, so no
  returned row shifts — but a piece admitted WHILE a crawl is running lands at the
  HEAD, i.e. behind the cursor, and that crawl will not see it. A caller that needs
  'everything, including what arrives during my crawl' walks `order=topos` (whose
  order only grows at the tail) and sorts by `admitted-at` itself.

  `after-topos` nil starts from the beginning; otherwise the page resumes after that
  topos IN THIS ORDER (not in topos order).

  A piece with no recorded instant cannot be ordered by one: it goes LAST, in topos
  order, and is never dropped and never refused — a read must not fail because history
  predates the record. Cost: O(n log n) per call over the universe, because an
  admission order is not the `:hyle` key order and there is no second index to seek
  (reported, not hidden: `order=topos`, the default, keeps the O(log n) subseq seek)."
  [cosmos after-topos n]
  (let [adm     (get cosmos :admitted {})
        hyle    (:hyle cosmos)
        timed   (->> (keys adm)
                     (filter #(contains? hyle %))
                     (map (fn [t] [(get adm t) t]))
                     ;; ISO-8601 strings compare chronologically (fixed-width, one format);
                     ;; NEWEST first, and a timestamp tie breaks on the topos ASCENDING so
                     ;; two admissions in the same millisecond still have ONE stable order
                     (sort (fn [[ta a] [tb b]]
                             (let [c (compare tb ta)]
                               (if (zero? c) (compare a b) c))))
                     (map second))
        untimed (->> (keys hyle) (remove #(contains? adm %)) (sort))
        ordered (concat timed untimed)
        start   (if (nil? after-topos)
                  ordered
                  (let [v (vec ordered)
                        i (.indexOf v after-topos)]
                    (if (neg? i) ordered (subvec v (inc i)))))]
    (->> start
         (take n)
         (mapv (fn [t] [t (get hyle t)])))))

(defn by-demiourgos
  "All topoi authored by a demiourgos — answered from the index, not a scan."
  [cosmos author-name]
  (get (:by-author cosmos) author-name #{}))

(defn spans-of
  "Every span of `source-topos` — answered from the index, not a scan.
  Spans are sub-payload addresses (G2); this is how span-level syndesmoi and
  participations are discovered from their source piece."
  [cosmos source-topos]
  (get-in cosmos [:spans source-topos] #{}))

;; --- R8: deterministic merge (sharding primitive) -----------------------------

(defn- merge-index
  "Union two `topos -> #{topos}` indexes."
  [a b]
  (merge-with into (or a {}) (or b {})))

(defn- merge-koine
  "Union the `:koine` side maps of merged cosmoi. A topos reachable from
  two cosmoi is the SAME content-addressed piece, so its origins UNION into a
  set rather than conflicting; refusals union by ref. Window-level scalars
  (`:root`, `:requester`) keep the first present value. Returns nil when no
  input carried provenance, so merging plain cosmoi stays a no-op. A legacy
  `:federation` key on an input is read too (in-memory values predating the
  rename), and the result always uses `:koine`."
  [cosmoi]
  (let [feds (keep #(or (:koine %) (:federation %)) cosmoi)]
    (when (seq feds)
      (cond-> {:provenance (reduce (fn [acc f]
                                     (reduce-kv (fn [a t o]
                                                  (update a t (fnil into #{})
                                                          (if (set? o) o #{o})))
                                                acc
                                                (:provenance f)))
                                   {}
                                   feds)
               :refusals   (reduce (fn [a f] (merge a (:refusals f))) {} feds)}
        (some :root feds)      (assoc :root (:root (first (filter :root feds))))
        (some :requester feds) (assoc :requester (:requester (first (filter :requester feds))))))))

(defn- merge-child-index
  "Union the DERIVED `:ekdosis-children` indexes of merged cosmoi (the inverse of
  the authored `:edition-of`): the same topos in two cosmoi is the same piece, so
  its children union. Nil when no input carried one, so merging plain cosmoi adds
  no key — the `:spans` contract."
  [cosmoi]
  (let [idx (transduce (comp (map child-index) (remove empty?))
                       (fn ([] {}) ([acc] acc) ([acc i] (merge-with into acc i)))
                       {}
                       cosmoi)]
    (when (seq idx) idx)))

(defn- merge-authority
  "Union the `:authority` side maps of merged cosmoi — the delegation chain of
  each write, keyed by the topos of the record it produced (P2). The SAME topos
  is the same content wherever it came from, so the chain is provenance rather
  than identity: a later input wins for a topos both carry. Returns nil when no
  input carried one, so merging plain cosmoi adds no key."
  [cosmoi]
  (let [auth (transduce (comp (map :authority) (remove nil?)) merge {} cosmoi)]
    (when (seq auth) auth)))

(defn- merge-admitted
  "Union of two admission RECORDS, first side winning per topos: an admission time is
  a local fact (when THIS universe accepted the piece), so a later shard cannot
  overwrite one already recorded."
  [acc k]
  (reduce-kv (fn [m t at] (if (contains? m t) m (assoc m t at)))
             (or acc {}) (or k {})))

(defn merge-cosmoi
  "Deterministic union of cosmoi — the sharding primitive. Content-addressed
  identity makes disjoint shards safe to merge; the SAME topos carrying a
  DIFFERENT piece is a conflict, never a silent overwrite. Links, authors,
  spans, the `:authority` side map and the `:koine` side map are unioned; the
  result is normalized so sorted-map invariants hold.

  Koine provenance unions PER TOPOS (a topos reached through two cosmoi is
  the same piece, so its origins become a set); merging cosmoi that carry no
  provenance adds no `:koine` key, keeping the pre-koine contract — and
  likewise adds no `:authority` key when no input carried an authority record."
  [& cosmoi]
  (let [merged (reduce
                (fn [acc k]
                  (let [conflicts (for [[t p] (:hyle k)
                                        :when (some? (get (:hyle acc) t))
                                        :when (not= (get (:hyle acc) t) p)]
                                    t)]
                    (when (seq conflicts)
                      (throw (ex-info "cosmos merge conflict: same topos, different piece"
                                      {:topoi (vec conflicts)})))
                    (-> acc
                        (update :hyle #(into (or % {}) (:hyle k)))
                        (update :links-fwd merge-index (:links-fwd k))
                        (update :links-back merge-index (:links-back k))
                        (update :by-author merge-index (:by-author k))
                        (update :spans merge-index (:spans k))
                        ;; the admission RECORD unions per topos, FIRST side wins:
                        ;; two shards holding the same piece are the same content,
                        ;; and the earlier record is a fact about when the merge's
                        ;; first input accepted it — a materializing koine merge must
                        ;; not erase what the local universe already recorded
                        (update :admitted merge-admitted (:admitted k)))))
                empty-cosmos
                cosmoi)
        fed    (merge-koine cosmoi)
        auth   (merge-authority cosmoi)
        kids   (merge-child-index cosmoi)]
    (cond-> (normalize-cosmos merged)
      fed  (assoc :koine fed)
      auth (assoc :authority auth)
      kids (assoc :ekdosis-children kids))))

;; --- Syndesmos: bidirectional linkage ----------------------------------------

(defn link
  "Creates a syndesmos between two topoi; both directions are recorded so
  'what points here?' is an O(1) lookup, never a walk."
  [cosmos from to]
  (-> cosmos
      (update-in [:links-fwd from] (fnil conj #{}) to)
      (update-in [:links-back to] (fnil conj #{}) from)))

(defn unlink
  "Removes a syndesmos in both directions. Pure structural correction:
  pieces, their digests and provenance are untouched — only the pointer
  ceases to exist. Removing a syndesmos that is not there is idempotent."
  [cosmos from to]
  (let [drop-edge (fn [m k v]
                    (let [s (disj (get m k #{}) v)]
                      (if (seq s) (assoc m k s) (dissoc m k))))]
    (-> cosmos
        (update :links-fwd drop-edge from to)
        (update :links-back drop-edge to from))))

(defn links-from
  "Topoi this piece points to."
  [cosmos topos]
  (get (:links-fwd cosmos) topos #{}))

(defn backlinks-of
  "Topoi pointing at this piece."
  [cosmos topos]
  (get (:links-back cosmos) topos #{}))

;; --- Ekdosis: versions as undecided alternatives ------------------------------
;;
;; AUTHORSHIP RULE (the ekdosis layer, `document-content-relations.md` F-D): the
;; CHILD's `:edition-of` is the AUTHORED assertion — it is part of how the piece is
;; made, so it is immutable and inside the content-addressed identity (the
;; `:syntagma` recipe derives an edition's arrangement address from it). The
;; PARENT-side children set is the DERIVED INVERSE of that assertion, so it lives
;; at the COSMOS level (`:ekdosis-children`, the `:links-fwd`/`:spans` pattern)
;; rather than as mutable state on an otherwise immutable piece, where nothing
;; verifies it and nothing in any digest covers it.

(defn birth
  "First edition of a piece: no parent, and no parent-side state to write — the
  children set is derived (`child-index`)."
  [cosmos topos piece]
  (admit cosmos topos piece))

(defn fork
  "A divergent edition: child-topos carries its OWN payload and the AUTHORED
  `:edition-of` assertion naming `parent-topos`, which is what its address is
  derived from. The parent PIECE is not touched — alternatives coexist because
  nothing is ever overwritten, and the parent's children set is the derived
  `:ekdosis-children` index, updated here."
  [cosmos parent-topos child-topos child-piece]
  (-> cosmos
      (admit child-topos (assoc child-piece :edition-of parent-topos))
      (update :ekdosis-children
              (fn [idx] (update (or idx {}) parent-topos (fnil conj #{}) child-topos)))))

(defn alternatives-of
  "The undecided alternatives branching directly from an edition — read from the
  DERIVED index, not from mutable state on the parent piece."
  [cosmos topos]
  (get (child-index cosmos) topos #{}))

(defn parent-of
  "The parent topos a piece's own `:edition-of` names, or nil for a first edition."
  [cosmos topos]
  (get-in cosmos [:hyle topos :edition-of]))

(def ^:private max-ancestry-walk
  "Hop bound for the ancestor walk (leaf-walks get their own, larger bound)."
  1000)

(def ^:private max-leaf-walk
  "Node bound for the descendant walk."
  10000)

(defn- walk-ancestors
  "The ancestors of `topos`, ROOT-FIRST, with a truncation flag. A self-parented
  node is its own root (so it has no ancestor above it); any other cycle stops
  at the node whose parent was already seen."
  [cosmos topos]
  (loop [cur topos, seen #{topos}, acc []]
    (let [p (parent-of cosmos cur)]
      (cond
        (nil? p)                       {:ancestors (vec (reverse acc)) :truncated false}
        (contains? seen p)             {:ancestors (vec (reverse acc)) :truncated false}
        (>= (count acc) max-ancestry-walk)
        {:ancestors (vec (reverse acc)) :truncated true}
        :else (recur p (conj seen p) (conj acc p))))))

(defn- walk-descendants
  "Every node in the ekdosis subtree of `topos` (`topos` included),
  topos-sorted, with a truncation flag. Cycle-guarded: every topos is visited
  once, so a legacy cycle terminates."
  [cosmos topos]
  (loop [stack [topos], seen #{}]
    (cond
      (empty? stack)                  {:nodes (vec (sort seen)) :truncated false}
      (>= (count seen) max-leaf-walk) {:nodes (vec (sort seen)) :truncated true}
      :else
      (let [x     (peek stack)
            stack (pop stack)]
        (if (contains? seen x)
          (recur stack seen)
          (recur (into stack (alternatives-of cosmos x)) (conj seen x)))))))

(defn- walk-leaves
  "The nodes of `topos`'s subtree that have no children, topos-sorted, with a
  truncation flag."
  [cosmos topos]
  (let [{:keys [nodes truncated]} (walk-descendants cosmos topos)]
    {:leaves (filterv #(empty? (alternatives-of cosmos %)) nodes)
     :truncated truncated}))

(defn edition-root
  "The ORIGIN a chain of authored `:edition-of` assertions ends at: the ancestor
  with no `:edition-of` of its own (a self-referencing node IS its own root, so a
  legacy self-loop terminates there).

  ONE walk and ONE bound, shared with the lineage READS (`walk-ancestors`, which
  `lineage-ancestors`/`lineage-summary` use): this used to bound at 256 while the
  reads bound at 1000 and it saturated SILENTLY, so past 256 the derived
  arrangement address stopped deriving from the origin while `lineage-summary`
  still reported the true root — two public reads disagreeing about the root of
  one piece, with no error (reachable: a document edited ~300 times).

  THROWS in the two cases where an address must not be derived:
    :lineage-too-deep       the shared walk hit its bound, so the true origin is
                            not reachable — a truncated chain would still be
                            self-consistent between the writer and the verifier,
                            which is exactly why it has to be loud;
    :unresolvable-lineage   the chain names a topos the cosmos does not hold.

  LIMITS, stated rather than implied (measured on a 1000-deep chain):

    - the bound does not disappear, it AGREES: past `max-ancestry-walk` hops the
      readers and this derivation are consistently inexact, and this function
      REFUSES rather than deriving an address from the node it reached. A chain
      that deep therefore cannot be minted or verified at all — which is why the
      recommendation on record is to CAP the depth AT MINT (a fork past N would
      refuse with a typed cause, making the bound unreachable in valid data);
    - the address commits to the ROOT, not to the intermediate chain: repointing
      `:edition-of` straight at the origin is address-consistent whether or not the
      piece descended through an intermediate edition, so parentage is verified up
      to the root and the SHAPE of the tree below it is structural data (F-D), not
      address-covered. A forged parentage that changes the root derives a different
      address and is refused; one that names the true origin is the true parentage;
    - the walk cost is O(depth) per call and is paid PER EDITION at every boot by
      `store/verify-cosmos!`: ~0.4 µs at depth 1000 for one call, and a chain of
      1000 editions costs ~177 ms to verify (O(editions × depth)) — the number the
      bound is a compromise about, paid by the VERIFIER while the depth was the
      WRITER's decision."
  [cosmos topos]
  (let [{:keys [ancestors truncated]} (walk-ancestors cosmos topos)]
    (when truncated
      (throw (ex-info (str "ekdosis: the lineage is deeper than the walk bound ("
                           max-ancestry-walk "); its origin cannot be derived")
                      {:cause :lineage-too-deep :topos topos
                       :bound max-ancestry-walk})))
    (doseq [t (cons topos ancestors)]
      (when-not (get-in cosmos [:hyle t])
        (throw (ex-info "ekdosis: unresolvable lineage (a parent of this piece is not in the cosmos)"
                        {:cause :unresolvable-lineage :topos t}))))
    (or (first ancestors) topos)))

;; --- Lineage reads ------------------------------------------------------------
;;
;; The ekdosis tree is a DAG, and two divergent forks have NO newest. So a
;; lineage read answers with the SHAPE of the divergence — the root, how far a
;; node stands from it, and the leaf set — and never with a privileged
;; "current version". Both walks are cycle-guarded and internally bounded
;; (legacy data contains self-loops from the old fork bug), so a read always
;; terminates.

(defn lineage-ancestors
  "Every ancestor of `topos`, ROOT-FIRST (the topmost `:edition-of` first;
  `topos` itself excluded). A self-parented legacy node is its own root and has
  no ancestor above it. Cycle-guarded and bounded, so this always terminates."
  [cosmos topos]
  (:ancestors (walk-ancestors cosmos topos)))

(defn lineage-descendants
  "Every descendant of `topos`, topos-sorted (`topos` itself excluded).
  Cycle-guarded and bounded, so this always terminates."
  [cosmos topos]
  (vec (remove #(= topos %) (:nodes (walk-descendants cosmos topos)))))

(defn lineage-leaves
  "The topoi a lineage ENDS in: descendants with no children of their own,
  topos-sorted. `[topos]` when it has no children. Cycle-guarded and bounded."
  [cosmos topos]
  (:leaves (walk-leaves cosmos topos)))

(defn lineage-summary
  "The shape of one node's lineage: its :root (topmost `:edition-of` — a
  self-parented legacy node is its own root), how many nodes stand ABOVE it
  (:ancestors, excluding itself), and the topos-sorted :leaves the lineage ends
  in. :count is the LEAF count and :ambiguous is true when a divergence has
  more than one leaf — two divergent forks have no newest, and this reports the
  set rather than picking one. :truncated true is added when either walk hit
  its internal bound."
  [cosmos topos]
  (let [{anc :ancestors, anc-trunc? :truncated} (walk-ancestors cosmos topos)
        {leaves :leaves, leaf-trunc? :truncated} (walk-leaves cosmos topos)]
    (cond-> {:root      (or (first anc) topos)
             :current   topos
             :ancestors (count anc)
             :leaves    leaves
             :count     (count leaves)
             :ambiguous (> (count leaves) 1)}
      (or anc-trunc? leaf-trunc?) (assoc :truncated true))))

;; --- Methexis: participation by reference -------------------------------------

(defn methexis-topos
  "Identity of a RELATION: the EXTENT it asserts (RULED 2026-10-16,
  `document-content-relations.md` §10.5).

  `(methexis-topos source)` is the WHOLE piece — the maximal extent — and keeps
  the spelling `methexis|<source>`, so every whole-piece participation in the real
  corpora (some 10k of them) is unchanged. `(methexis-topos source off len)`
  commits to `methexis|<source>|<off>|<len>`: two extents of one source are two
  relations, where the old `sha256(\"methexis|\" source)` recipe could not tell
  them apart and said nothing about what it asserted.

  The HOLDER is never part of it: the same extent held twice is ONE relation with
  N holders — the holder IS the arrangement, attributed, immutable, and already
  committed in its own `:sequence`."
  ([source-topos] (topos/of (str "methexis|" source-topos)))
  ([source off len] (topos/of (str "methexis|" source "|" off "|" len))))

(defn methexis
  "A new piece that PARTICIPATES in an EXTENT of a source instead of copying it.
  No payload is stored — only the reference and the extent. Resolving it later is
  a lookup against any cosmos/store that knows the source topos (goal a).

  With no extent the WHOLE piece is meant — the maximal extent — and the piece
  shape is the one it always had."
  ([cosmos source-topos]
   (admit cosmos (methexis-topos source-topos)
          {:kind :methexis :source source-topos}))
  ([cosmos source off len]
   (admit cosmos (methexis-topos source off len)
          {:kind :methexis :source source :off off :len len})))

(defn methexis-extent
  "The extent a participation asserts: `{:source <topos-or-ref> :off n :len n}`,
  with `off`/`len` nil when the whole piece is meant."
  [cosmos participant-topos]
  (let [p (hyle-at cosmos participant-topos)]
    {:source (:source p) :off (:off p) :len (:len p)}))

;; --- The relation's inverse (RULED 2026-10-16, §10.4 point 4) -------------------
;;
;; The inverse belongs to the RELATION, not to the address: `:spans` is keyed by a
;; source and answers "which span PIECES exist for X" (an index of addresses, on
;; the wrong side — F-C), while the question "which extents of X are quoted, and by
;; whom" is answered from the relation records. Both helpers below are DERIVED: no
;; index to keep in step, so there is no index that can read as empty (#4 of the
;; F-audit's lesson).

(defn relations-of
  "The RELATIONS asserting an extent of `source`: every participation whose
  `:source` is `source`, topos-sorted. Each carries its extent, so 'which extents
  of X are quoted' is one scan, and it is authoritative — the records are."
  [cosmos source]
  (->> (:hyle cosmos)
       (keep (fn [[t p]]
               (when (and (= :methexis (:kind p)) (= source (:source p)))
                 (assoc p :topos t))))
       (sort-by :topos)
       vec))

(defn holders-of
  "The arrangements whose `:sequence` holds `member`, topos-sorted — the 'by whom'
  half of the inverse. Derived from the arrangements themselves, exactly as
  `inclusion/derive-index` derives `:by-member`."
  [cosmos member]
  (->> (:hyle cosmos)
       (keep (fn [[t p]]
               (when (and (= :syntagma (:kind p))
                          (some (fn [r]
                                  (let [parsed (ref/parse r)]
                                    (and (not= ::ref/invalid parsed)
                                         (= member (ref/canonical parsed)))))
                                (:sequence p)))
                 t)))
       sort
       vec))

(defn methexis-source
  "The topos a participation points at."
  [cosmos participant-topos]
  (:source (hyle-at cosmos participant-topos)))

(defn resolve-methexis
  "Follows a participation to its origin piece. A global source needs the F2
  resolver, so it fails loudly rather than silently returning nil."
  [cosmos participant-topos]
  (when-let [src (methexis-source cosmos participant-topos)]
    (if (ref/global? src)
      (throw (ex-info "unresolved global ref" {:cause :unresolved-global-ref
                                               :ref   src}))
      (hyle-at cosmos src))))
