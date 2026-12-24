(ns knowledgebase.demiourgia
  "Δημιουργία (demiourgia): the WRITE surface — pure, validated mutations of
  a cosmos, mirroring `knowledgebase.facade`'s pure-handler pattern.

  Where the facade answers the Xanadu QUESTIONS (read), demiourgia performs
  the Xanadu ACTS: admitting hyle, tying syndesmoi, composing syntagmata,
  forking ekdoseis, and exporting a universe (or subgraph) as a portable EDN
  snapshot. Every operation is transport-free and returns BOTH the result and
  the new cosmos value — nothing is mutated in place:

    {:status :ok     :result ... :kosmos kosmos'}
    {:status :error  :cause {...}}

  Transports (MCP tools, HTTP) take the returned :kosmos and swap it into
  their derefable ref themselves. Validation is honest: bad digests, missing
  hyle and content-address collisions are errors, never silent overwrites.
  Every op is pure in its returned value, with ONE diagnostic exception: the
  unexpected-exception catch-all writes the unredacted message to stderr
  (`*err*`, never stdout, which carries the JSON-RPC protocol in the stdio
  server) before returning the scrubbed message."
  (:require [clojure.set :as set]
            [clojure.string :as str]
            [knowledgebase.cosmos :as c]
            [knowledgebase.dispatch :as d]
            [knowledgebase.grant :as grant]
            [knowledgebase.redact :as redact]
            [knowledgebase.ref :as ref]
            [knowledgebase.span :as span]
            [knowledgebase.syntagma :as sy]
            [knowledgebase.topos :as topos]
            ;; the write surface loads the :adoption datatype, so its
            ;; d/topos-of recipe is registered wherever demiourgia is (goal b:
            ;; a new datatype plugs in without touching the core)
            [knowledgebase.types.adoption :as adopt]
            ;; the boot boundary (mcp and facade both require demiourgia) must
            ;; load EVERY built-in datatype: the identity recipe is registered
            ;; by the datatype's own defmethod, so an unloaded datatype falls
            ;; back to :default and derivation, verification and rendering all
            ;; silently get it wrong for stored records of that kind.
            [knowledgebase.types.entity]
            ;; TS1 / D1: the relation kinds are hyle like any other, so a store
            ;; carrying them must verify under the STOCK boot — a writer-side
            ;; registration makes a fresh process derive a different address and
            ;; refuse the store (hartig-showcase R2). Loading here is the
            ;; deployment obligation, and the regression is
            ;; relation-kinds-test's fresh-process verify.
            [knowledgebase.types.relations]
            [knowledgebase.types.url]))

(defn- ok  [kosmos result] {:status :ok :result result :kosmos kosmos})
(defn- err [cause]         {:status :error :cause cause})

(defn- internal-error-message
  "Caller-facing text for a write-op exception message: internal paths/URLs
  scrubbed (ISO 27002 R7), while the FULL message goes to stderr only so it
  stays debuggable locally. stdout is never touched."
  ^String [^Exception e]
  (let [raw (.getMessage e)]
    (binding [*out* *err*]
      (println "kb: internal error:" raw))
    (redact/message raw)))

(defn- parse-topos
  "Validates a wire-supplied digest; nil passes through (optional topos).
  Returns the digest, nil, or ::invalid."
  [hex]
  (cond
    (nil? hex)         nil
    (topos/valid? hex) hex
    :else              ::invalid))

(defn- normalize-kind
  "Wire formats (JSON) deliver :kind as a string; hyle dispatches on keywords.
  Accept both, store keywords."
  [piece]
  (if (string? (:kind piece))
    (update piece :kind keyword)
    piece))

(defn- piece-map?
  "A wire-supplied piece must be plain data with a dispatchable :kind."
  [piece]
  (and (map? piece) (let [k (:kind piece)] (or (keyword? k) (string? k)))))

(defn normalize-demiourgos
  "Canonical maker provenance: a bare name string, a wire map ({:name s} or
  {:name s :key k}) and nil all become a map of SCALARS — {:name s} /
  {:name s :key k}. Storing the map itself as the maker used to poison the
  :by-author index (a map key is not Comparable, so any sort of the index
  threw). Digests are unchanged: the recipes read (:name dm)."
  [d]
  (cond
    (map? d) (cond-> {:name (or (:name d) "")}
               (some? (:key d)) (assoc :key (:key d)))
    (nil? d) {:name ""}
    :else    {:name d}))

(defn- canonicalize
  "Canonical refs, or an explicit {:bad-ref ...} cause: a malformed wire ref is
  an error value, never a leaked exception."
  [refs]
  (try
    {:refs (sy/canonical-refs refs)}
    (catch Exception e
      {:cause {:bad-ref (or (:ref (ex-data e)) refs)}})))

(defn- not-storable
  "The cause for a wire ref a WRITE op must refuse, or nil. Writes store EXACT
  addresses only: a SELECTOR (`T:+` / `T:*`) names a set, and a non-default
  pinned edition slot (`T:E`, E≠T) names a claim only a read can validate. Both
  are read-time vocabulary — storing either would leave the cosmos holding a ref
  nothing can resolve. The pre-check runs BEFORE every other validation, so a
  caller gets this cause and not a generic `:invalid-topos`."
  [x]
  (cond
    (not= ::ref/invalid (ref/parse-selector x))
    {:selector-not-storable x}

    :else
    (let [p (ref/parse x)]
      (when (and (map? p) (some? (:edition p)) (not= (:edition p) (:topos p)))
        {:edition-slot-not-storable x}))))

(defn- first-bad-ref
  "The first ref that is malformed, or local-but-missing. Global refs point
  outside this cosmos and are accepted structurally (F2 resolves them)."
  [kosmos refs]
  (some (fn [r]
          (let [p (ref/parse r)]
            (cond
              (= ::ref/invalid p)                 r
              (= :global (:kind p))               nil
              (nil? (c/hyle-at kosmos (:topos p))) r)))
        refs))

(defn- as-long
  "Wire numbers may arrive as JSON numbers or numeric strings."
  [x]
  (cond
    (number? x) (long x)
    (string? x) (try (Long/parseLong x) (catch Exception _ nil))
    :else       nil))

(defn- parse-ref
  "A ref is a local topos, a global ref (`kosmos:<key-id>:<topos>`), or a
  span address (`<ref>@off.len`). Returns {:kind :topos :topos t},
  {:kind :global :ref s}, {:kind :span :source s :off o :len l}, or
  ::invalid."
  [r]
  (let [p (ref/parse r)]
    (cond
      (= :global (:kind p))       {:kind :global :ref (ref/canonical p)}
      (not= ::ref/invalid p)      {:kind :topos :topos (:topos p)}
      :else
      (let [sp (span/parse-span-address r)]
        ;; `span/parse-span-address` returns ITS OWN `::invalid` — comparing it
        ;; against this namespace's keyword is always false, which made every
        ;; malformed address fall through to `(assoc ::span/invalid :kind :span)`
        ;; and throw. A malformed address is a refusal, never a crash.
        (if (= ::span/invalid sp)
          ::invalid
          (assoc sp :kind :span))))))

(defn- resolve-ref
  "Resolves a plain topos or a span address to a concrete topos, admitting
  the span piece when `create-spans?` and it does not yet exist. Spans are
  validated against their source's text before any state changes."
  ([kosmos ref] (resolve-ref kosmos ref true))
  ([kosmos ref create-spans?]
   (let [parsed (parse-ref ref)]
     (cond
       (= ::invalid parsed)
       (err {:invalid-topos ref})

       (= :global (:kind parsed))
       ;; a global ref is structurally valid but not locally resolvable yet;
       ;; SYNTHESIS ops (methexis/span) keep F1's structural acceptance, while
       ;; the LINK ops refuse the spelling at their own end (see `link-end`).
       {:status :ok :kosmos kosmos :topos (:ref parsed)}

       (= :topos (:kind parsed))
       (let [t (:topos parsed)]
         (if (c/hyle-at kosmos t)
           {:status :ok :kosmos kosmos :topos t}
           (err {:missing-hyle ref})))

       :else
       (let [{:keys [source off len]} parsed]
         (cond
           (ref/global? source)
           (err {:unresolved-global-ref source})

           (nil? (c/hyle-at kosmos source))
           (err {:missing-hyle source})

           (not (span/valid-bounds? kosmos source off len))
           (err {:bad-span {:source source :off off :len len}})

           :else
           (let [t (span/span-topos-of kosmos source off len)]
             (if (c/hyle-at kosmos t)
               {:status :ok :kosmos kosmos :topos t}
               (if create-spans?
                 {:status :ok
                  :kosmos (c/admit kosmos t (span/span-piece source off len))
                  :topos  t}
                 (err {:missing-hyle ref}))))))))))

(defn- reachable
  "Every topos reachable from root — the transitive closure of what this piece
  knows about — across `:links-fwd` (the authored syndesmoi), the derived children
  index, methexis sources, span origins, AND the references a piece AUTHORED into
  itself: a `:syntagma`'s `:sequence` members and an edition's `:edition-of`.

  The last two matter for the artifact's HONESTY, not for its convenience: an
  export owes its reader a self-contained graph, because the receiver boots green
  (an edition whose parent is missing verifies its own address — the root is not in
  the identity) and would show a hole nothing else names. Same rule as the F-A gate
  in-cosmos: a claim the piece carries must resolve where the piece lives.

  Walking `:edition-of` is also why a share rooted at an EDITION carries its whole
  document: the parent arrives, and the parent's derived children (its other
  editions) come with it. That is the intended reading of `kb_share {root: <edition>}`
  — the document that edition belongs to — and it is stated in the memo §15."
  [kosmos root]
  (loop [frontier #{root}
         seen     #{}]
    (if (empty? frontier)
      seen
      (let [seen' (set/union seen frontier)
            next' (->> frontier
                       (mapcat (fn [t]
                                 (let [p (c/hyle-at kosmos t)]
                                   (concat (c/links-from kosmos t)
                                           (c/alternatives-of kosmos t)
                                           (when-some [src (c/methexis-source kosmos t)]
                                             [src])
                                           (when (and (= :span (:kind p))
                                                      (string? (:source p)))
                                             [(:source p)])
                                           ;; the references the piece AUTHORED: its
                                           ;; sequence and the arrangement it derives
                                           ;; from
                                           (when (and (= :syntagma (:kind p))
                                                      (sequential? (:sequence p)))
                                             (:sequence p))
                                           (when-some [eo (c/parent-of kosmos t)]
                                             [eo])))))
                       ;; global refs point outside this cosmos: not exportable
                       ;; locally until the F2 resolver exists
                       (remove ref/global?)
                       set)]
        (recur (set/difference next' seen') seen')))))

;; --- Ops -----------------------------------------------------------------------

(defn- empty-identity
  "The cause when a piece would derive its address from an EMPTY payload — i.e. when
  the piece has NO identity input at all.

  Measured 2026-10-18 over the MCP surface: `kb_admit {\"kind\":\"block\",\"text\":\"alpha\"}`
  landed at 85c04844 and the same call with \"beta\" returned `{:collision \"85c04844…\"}`.
  Identity is kind|provenance|payload and this piece carries no payload, so EVERY such
  piece is ONE piece; the collision was loud but the accepted piece was also
  unaddressable-by-distinctness AND unsearchable, and the warning that followed told the
  caller to add a top-level field, which reproduces the trap.

  Scoped to the kinds whose recipe READS the payload (`:default` and the kinds that
  inherit it): a :syntagma, :methexis, :span, :adoption or :url digests its OWN fields,
  so an absent payload is normal for them and the 727 :methexis pieces in the real
  corpora must keep admitting. The recipe itself is untouched — putting :text into the
  :block digest would re-key every existing block, and an address must not move under a
  fix."
  [piece]
  (let [kind (or (:kind piece) :default)]
    ;; the cheap pure test FIRST: introspection only matters once the payload is empty
    (when (and (str/blank? (str (:payload piece)))
               (not (d/explicit-recipe? kind)))
      {:empty-identity
       {:kind  kind
        :field :payload
        :hint  (str "a piece with no payload has no identity: identity is "
                    "kind|provenance|payload, so every '" kind "' piece derives the SAME "
                    "address and the first one owns it. Send a non-empty payload"
                    (when (= :block kind)
                      (str " — a block's payload is the ENVELOPE, e.g. "
                           "{\"kind\":\"block\",\"payload\":\"block|paragraph|text=…\","
                           "\"block\":{\"kind\":\"paragraph\",\"text\":\"…\"}}"))
                    " (or ingest the document through Anagnosis, which builds it for you).")}})))

(defn admit-hyle
  "Admits a piece of hyle under its content-addressed topos. The caller may
  supply an explicit `:topos` (valid digest) or let identity be derived from
  kind|provenance|payload via the open dispatch recipe. An explicit topos is
  VERIFIED against the derived digest — identity is content-addressed, so a
  mismatched pair is refused, never stored under a false address.
  Re-admitting the SAME piece at the same topos is idempotent; a DIFFERENT
  piece under an existing topos is refused — identity is never silently
  rewritten."
  [kosmos {:keys [topos piece]}]
  (if-some [cause (not-storable topos)]
    (err cause)
    (cond
      (not (piece-map? piece))
      (err {:bad-piece "piece must be a map with a :kind key"})

      (= ::invalid (parse-topos topos))
      (err {:invalid-topos topos})

      :else
      (let [piece'  (normalize-kind piece)
            ;; wire provenance may arrive as a bare string or a nested map;
            ;; normalize it so the :by-author index stays scalar-keyed. A piece
            ;; without a :demiourgos key never gains one.
            piece'  (cond-> piece'
                      (contains? piece' :demiourgos)
                      (update :demiourgos normalize-demiourgos))
            bad     (empty-identity piece')
            derived (when (nil? bad) (d/topos-of kosmos piece'))]
        (if-some [cause bad]
          (err cause)
          (if (and (some? topos) (not= topos derived))
          (err {:topos-mismatch {:supplied topos :derived derived}})
            (let [t       (or topos derived)
                  current (c/hyle-at kosmos t)]
              (if (and (some? current) (not= current piece'))
                (err {:collision t})
                (ok (c/admit kosmos t piece') {:topos t :piece piece'})))))))))

(defn- link-end
  "Resolves one link end to a BARE topos. A global spelling is REFUSED
  (`:unresolved-global-ref`) — the adapter resolves it and passes the BARE
  topos. Local and span ends go through `resolve-ref`; a bare topos ABSENT
  locally is accepted when `origins` carries its koine provenance — the adapter
  confirmed the far end EXISTS (structural metadata) without fetching its
  payload (existence ≠ payload)."
  [kosmos ref origins]
  (let [p (ref/parse ref)]
    (if (= :global (:kind p))
      (err {:unresolved-global-ref (ref/canonical p)})
      (let [r (resolve-ref kosmos ref)]
        (if (= :ok (:status r))
          r
          (if (and (= :local (:kind p))
                   (contains? origins (:topos p))
                   (contains? (:cause r) :missing-hyle))
            {:status :ok :kosmos kosmos :topos (:topos p)}
            r))))))

(defn- dissolve-end
  "The bare topos an UNLINK end names. A global spelling is refused (the adapter
  maps the spelling to its bare topos); a bare topos is used as-is — unlink
  removes an EDGE, so it needs no local existence (a remote-confirmed end is not
  in :hyle). Spans still resolve through `resolve-ref`."
  [kosmos ref]
  (let [p (ref/parse ref)]
    (cond
      (= :global (:kind p)) (err {:unresolved-global-ref (ref/canonical p)})
      (= :local (:kind p))  {:status :ok :kosmos kosmos :topos (:topos p)}
      :else                 (resolve-ref kosmos ref false))))

(defn- record-koine
  "Records koine provenance origins on the cosmos: `{topos origin}` lands in the
  `:koine` side map's `:provenance` as `{topos #{origin …}}` (UNIONED per topos,
  exactly like `cosmos/merge-koine`), so provenance survives later merges."
  [kosmos origins]
  (if (seq origins)
    (update kosmos :koine
            (fn [k]
              (-> (or k {})
                  (update :provenance
                          (fn [p]
                            (reduce-kv (fn [a t o] (update a t (fnil conj #{}) o))
                                       (or p {})
                                       origins))))))
    kosmos))

(defn tie-syndesmos
  "Creates a syndesmos between two refs; both directions recorded. A ref is a
  whole-piece topos or a span address (`<topos>@off.len`); span refs are
  materialized as span hyle first, so a missing end is still an error, never a
  dangling edge.

  A CROSS-COSMOS end is resolved by the ADAPTER, which passes the BARE topos in
  `:from`/`:to` plus, under `:koine-origins`, that end's remote origin — the
  proof the far end exists. `:koine-pieces` (the payload the resolve allowed)
  is admitted first. The edge is stored BARE and the origins land in the `:koine`
  provenance; a global `kosmos:` spelling is REFUSED here (`:unresolved-global-ref`).

  `:koine-pieces` is CONTENT from another cosmos, and content must never carry
  AUTHORITY: a `:grant` among those pieces is refused (`:imported-grant`), so a
  peer cannot mint a verb for one of our principals by shipping a well-formed
  record. This is the one place imported pieces are admitted, so the rule holds
  however the spelling reached here — the adapter's resolve or a caller's own
  arguments."
  [kosmos {:keys [from to koine-origins koine-pieces] :or {koine-origins {}}}]
  (if-some [cause (or (not-storable from) (not-storable to))]
    (err cause)
    (if-some [cause (grant/imported-grant koine-pieces)]
      (err cause)
      (let [kosmos (if (seq koine-pieces)
                     (c/admit-all kosmos (seq koine-pieces))
                     kosmos)
            rf (link-end kosmos from koine-origins)]
        (if (not= :ok (:status rf))
          rf
          (let [rt (link-end (:kosmos rf) to koine-origins)]
            (if (not= :ok (:status rt))
              rt
              (ok (-> (:kosmos rt)
                      (c/link (:topos rf) (:topos rt))
                      (record-koine koine-origins))
                  {:from (:topos rf) :to (:topos rt)}))))))))

(defn dissolve-syndesmos
  "Removes a syndesmos between two refs, both directions. A pure structural
  correction (audit S7): pieces and provenance are untouched, only the pointer
  ceases to exist. Span refs resolve to existing span hyle (never created here);
  a global spelling is refused (the adapter maps it to its BARE topos, so either
  spelling unlinks the one edge); unlinking a syndesmos that is not there is an
  error, not a silent no-op — corrections should know they corrected."
  [kosmos {:keys [from to]}]
  (if-some [cause (or (not-storable from) (not-storable to))]
    (err cause)
    (let [rf (dissolve-end kosmos from)]
      (if (not= :ok (:status rf))
        rf
        (let [rt (dissolve-end (:kosmos rf) to)]
          (if (not= :ok (:status rt))
            rt
            (let [f (:topos rf)
                  t (:topos rt)]
              (if (contains? (c/links-from kosmos f) t)
                (ok (c/unlink kosmos f t) {:from f :to t})
                (err {:missing-link {:from from :to to}})))))))))

(defn compose-syntagma
  "Composes an arrangement holding `:refs` (a seq of topoi) for the document
  addressed stably by title+maker. Every ref must already exist; the title
  must be a non-blank string.

  The stable address is the document's ORIGIN, never a mutable slot:
  composing a sequence the document already holds is idempotent (same address,
  input cosmos returned unchanged); composing a DIFFERENT one is an edit, and
  an edit must name the arrangement it derives from — `:edition-of` an
  arrangement of this document (the origin, or any edition of it) — so the new
  arrangement lands at its own address and the origin survives untouched.
  A changed sequence with no `:edition-of` is a collision, never a silent
  overwrite.

  The gate lives HERE: `syntagma/compose` is the raw builder and forks without
  being asked, while this validated surface refuses and owns the error value.
  Both mint branches delegate to it, so an arrangement is constructed in
  exactly one place."
  [kosmos {:keys [title demiourgos refs edition-of edition_of provenance]}]
  (if-some [cause (if (sequential? refs)
                    (or (not-storable edition-of) (not-storable edition_of)
                        (some not-storable refs))
                    (not-storable edition-of))]
    (err cause)
    (cond
      (or (not (string? title)) (str/blank? title))
      (err {:bad-title "title must be a non-blank string"})

      (not (sequential? refs))
      (err {:bad-refs "refs must be a sequence of topos digests"})

      ;; A ZERO-REF ARRANGEMENT IS NOT A DOCUMENT (measured 2026-12-17: a travel-georgia client bug sent
      ;; refs=[] and the MCP server ACCEPTED it, minting a title-only edition; the driver-side guard 86876a4 was
      ;; the only barrier). The invariant belongs HERE, with a typed cause the caller can render - never a silent
      ;; hollow document that compose's idempotence then makes permanent.
      (empty? refs)
      (err {:empty-arrangement "compose needs at least one ref; a title with no members is not a document"})

      :else
      (if-some [bad (first-bad-ref kosmos refs)]
        (err {:bad-ref bad})
        (let [canon  (canonicalize refs)
              ;; the MCP schema names this property "edition_of" (snake_case,
              ;; like include_payloads); the op's own key is :edition-of
              eo     (or edition-of edition_of)]
          (if-some [cause (:cause canon)]
            (err cause)
            (let [seq'   (:refs canon)
                  dm     (normalize-demiourgos demiourgos)
                  stable (sy/syntagma-topos title dm)
                  ;; the arrangement's identity commits to its PARENT: the declared
                  ;; `:edition-of`, or the stable origin for a first composition
                  parent (or eo stable)
                  a      (sy/arrangement-topos parent seq')
                  found  (sy/locate-arrangement kosmos parent seq')]
              (cond
                ;; the document already holds exactly this arrangement: no write
                ;; at all (callers may rely on the cosmos value's identity)
                found
                (ok kosmos {:topos found :stable stable :title title
                            :edition (not= found stable) :idempotent true
                            :edition-of (c/parent-of kosmos found)})

                ;; a first composition: the arrangement IS the document
                (nil? (c/hyle-at kosmos stable))
                (ok (sy/compose kosmos title dm seq'
                                (cond-> {} (map? provenance) (assoc :provenance provenance)))
                    {:topos stable :stable stable :title title
                     :edition false :idempotent false :edition-of nil})

                (nil? eo)
                (err {:collision {:doc stable
                                  :existing-arrangement (:arrangement (c/hyle-at kosmos stable))
                                  :requested-arrangement a
                                  :hint "pass :edition-of <topos> to create an edition"}})

                (= ::invalid (parse-topos eo))
                (err {:invalid-topos eo})

                (nil? (c/hyle-at kosmos eo))
                (err {:missing-hyle eo})

                (not (sy/arrangement-of? kosmos stable eo))
                (err {:not-an-arrangement-of {:edition-of eo :stable stable}})

                ;; an edit: a NEW arrangement at its own address, hanging from
                ;; the arrangement it derives from
                :else
                (ok (sy/compose kosmos title dm seq'
                                (cond-> {:edition-of eo}
                                  (map? provenance) (assoc :provenance provenance)))
                    {:topos a :stable stable :title title
                     :edition true :idempotent false :edition-of eo})))))))))

(defn- address-child
  "A `:syntagma` child of a fork carries `:arrangement` = its OWN topos: the
  field names the arrangement a piece IS, so a caller-supplied (or inherited)
  value must never survive the fork."
  [child piece]
  (if (= :syntagma (:kind piece))
    (assoc piece :arrangement child)
    piece))

(defn fork-ekdosis
  "A divergent edition hanging from `:parent`: the child carries its OWN
  payload while the parent gains an undecided alternative. The child topos
  derives from the payload's content address unless supplied explicitly.

  Forking an ARRANGEMENT derives the child from the arrangement itself —
  `arrangement|<parent-topos>|<canonical sequence joined by |>`
  (`syntagma/arrangement-topos`; parent-relative since `e602953`), where the
  middle field is the PARENT ARRANGEMENT's topos, never a title. A child that
  keeps the parent's title therefore cannot land on the parent's own address
  and overwrite it in place. Such a
  child must therefore BE an arrangement carrying `:title`, `:demiourgos` and
  `:sequence`; anything else is refused with `:child-topos-required` rather
  than silently derived into the parent.

  A `:syntagma` child always carries `:arrangement` = its OWN topos, in both
  the derived and the explicit case: the field names the arrangement a piece
  IS, so a stale caller-supplied value never survives the fork.

  The parent cosmos value survives untouched — alternatives coexist."
  [kosmos {:keys [parent child-topos piece]}]
  (if-some [cause (or (not-storable parent) (not-storable child-topos))]
    (err cause)
    (let [p        (parse-topos parent)
          explicit (parse-topos child-topos)]
      (cond
        (ref/global? parent)
        (err {:unresolved-global-ref parent})

        (= ::invalid p)
        (err {:invalid-topos parent})

        (not (piece-map? piece))
        (err {:bad-piece "piece must be a map with a :kind key"})

        (nil? (c/hyle-at kosmos p))
        (err {:missing-hyle parent})

        (= ::invalid explicit)
        (err {:invalid-topos child-topos})

        :else
        (let [piece' (normalize-kind piece)
              fork!  (fn [child piece]
                       (let [k' (c/fork kosmos p child piece)]
                         (ok k' {:parent       p
                                 :child        child
                                 :alternatives (vec (c/alternatives-of k' p))})))]
          (cond
            ;; an explicit address is authoritative, whatever the parent's kind
            (some? explicit)
            (fork! explicit (address-child explicit piece'))

            ;; an arrangement parent: the child must be one too, and its address
            ;; comes from the arrangement — never from title+maker, which would
            ;; self-loop onto the parent
            (= :syntagma (:kind (c/hyle-at kosmos p)))
            (if (and (= :syntagma (:kind piece'))
                     (contains? piece' :title)
                     (contains? piece' :demiourgos)
                     (sequential? (:sequence piece')))
              (let [canon (canonicalize (:sequence piece'))]
                (if-some [cause (:cause canon)]
                  (err cause)
                  (let [seq'  (:refs canon)
                        ;; the address derives from the PARENT the child declares
                        ;; (`:edition-of` = p), which is what the identity oracle
                        ;; derives from too (F-A): one hop, no walk to the root
                        child (sy/arrangement-topos p seq')]
                    (fork! child (address-child child (assoc piece' :sequence seq'))))))
              (err {:child-topos-required {:parent p}}))

            :else
            ;; derive the address from the piece the fork will STORE, `:edition-of`
            ;; included: a `:syntagma` child's address is its arrangement address,
            ;; and the oracle recomputes it from exactly that field (F-A)
            (let [child-piece (assoc piece' :edition-of p)]
              (fork! (d/topos-of kosmos child-piece) child-piece))))))))

;; --- Adoption: the recorded act of re-pinning a ref -----------------------------
;;
;; Adopting is how a document moves ONE position from the ref it holds to a
;; newer edition of that ref. It is a write, so it is recorded: a new
;; arrangement for the document plus an `:adoption` piece linked to the
;; document, the old ref and the new one. The lineage is read, never guessed —
;; a diverged lineage has no newest edition, so it must be named.

(defn- document-origin
  "The document's stable ORIGIN: the topmost ekdosis ancestor of `doc-topos`
  (a self-parented legacy node is its own root). An edit mints into the
  origin's address space, so the origin is what an adoption record names."
  [kosmos doc-topos]
  (or (first (c/lineage-ancestors kosmos doc-topos)) doc-topos))

(def ^:private max-participation-depth
  "Bound on the participation-chain walk (parity with the facade's citation
  resolver): deep chains are legitimate, cycles are not."
  16)

(defn- content-origin
  "Resolves a stored ref through PARTICIPATION chains to the content it names:
  {:origin <the first non-methexis topos in the chain> :participation? <the
  chain started at a methexis>}, or {:cause ...}.

  A participation is a reference, not a copy, so the lineage decisions of an
  adoption are made on the content it names. A span anywhere in the chain is
  refused — a span is measured against ONE edition's bytes, so re-pinning it is
  not sound. Bounded and cycle-guarded."
  [kosmos r]
  (loop [cur r, n 0, participation? false, seen #{}]
    (if (or (>= n max-participation-depth) (contains? seen cur))
      {:origin cur :participation? participation?}
      (let [piece (c/hyle-at kosmos cur)]
        (cond
          (= :methexis (:kind piece))
          (let [src (:source piece)]
            (cond
              (ref/global? src)            {:cause {:unresolved-global-ref src}}
              (nil? (c/hyle-at kosmos src)) {:cause {:missing-hyle src}}
              :else (recur src (inc n) true (conj seen cur))))

          (= :span (:kind piece))
          {:cause {:cannot-adopt-across-a-span {:ref r}}}

          :else
          {:origin cur :participation? participation?})))))

(defn- adopt-position
  "The position an adoption acts on, as [index current-ref] — or {:cause ...}.
  `:position` resolves by index; otherwise `:ref` resolves to the FIRST
  position holding that exact ref."
  [kosmos doc {:keys [position ref]}]
  (let [seq-vec (vec (sy/sequence-of kosmos doc))]
    (cond
      (some? position)
      (let [i (as-long position)]
        (if (and i (<= 0 i) (< i (count seq-vec)))
          [i (nth seq-vec i)]
          {:cause {:bad-position position}}))

      (some? ref)
      (if-some [i (first (keep-indexed (fn [i r] (when (= r ref) i)) seq-vec))]
        [i (nth seq-vec i)]
        {:cause {:no-such-ref ref}})

      :else
      {:cause {:missing-target "pass :position or :ref"}})))

(defn- adopt-target
  "The edition an adoption moves to, or {:cause ...}. `:to` wins when given
  (it must exist and be a descendant of `r`). Otherwise `:latest` resolves the
  leaf set of `r`'s lineage: exactly one leaf is the answer (the ref itself
  means nothing newer exists), and a DIVERGED lineage is refused — pass
  `:leaf` to name one of its leaves. Never picks a newest out of a set."
  [kosmos r leaves {:keys [to latest leaf]}]
  (let [root (or (first (c/lineage-ancestors kosmos r)) r)]
    (cond
      (some? to)
      (cond
        (ref/global? to)               {:cause {:unresolved-global-ref to}}
        (= ::invalid (parse-topos to)) {:cause {:invalid-topos to}}
        (nil? (c/hyle-at kosmos to))   {:cause {:missing-hyle to}}
        (not (sy/descendant? kosmos r to))
        {:cause {:not-a-descendant {:from r :to to}}}
        :else to)

      latest
      (cond
        (= 1 (count leaves))
        (let [l (first leaves)]
          (if (= l r)
            {:cause {:no-newer-edition {:ref r}}}
            l))

        (some #(= leaf %) leaves)
        leaf

        :else
        {:cause {:ambiguous-lineage {:root root :leaves leaves}}})

      :else
      {:cause {:missing-target "pass :to or :latest"}})))

(defn adopt-ref
  "ADOPTION: re-pins ONE position of a document from the ref it holds to a
  named or latest descendant edition of that ref, and RECORDS the act.

  `:doc` is the document (or one of its editions — the arrangement the edit
  derives from). The position is `:position` (index) or `:ref` (first position
  holding that ref); the current ref `r` is whatever the document stores there.
  The lineage decisions are made on the CONTENT `r` names — a position holding
  a participation is judged by the source it participates in, and is re-pinned
  to a NEW participation in the adopted edition, so transclusion survives the
  act and nothing is copied. The target is `:to` (explicit; must exist and
  descend from that content) or `:latest` (the single leaf of its lineage — a
  diverged lineage is refused unless `:leaf` names one of its leaves, because
  two divergent forks have no newest).

  The write is `syntagma/replace-at` (so it mints a NEW arrangement and the
  origin keeps rendering the old ref), and everything the act decided lands in
  an `:adoption` piece — content-addressed like any other hyle, admitted
  through the same validated path, and linked to the document origin, the old
  ref and the new one. Re-adopting the identical move is idempotent.

  Returns the new cosmos plus
  {:doc :edition :position :from :to :ref :participation :record :leaves}."
  [kosmos {:keys [doc why demiourgos] :as args}]
  (if-some [cause (some not-storable [doc (:ref args) (:to args) (:leaf args)])]
    (err cause)
    (let [d (parse-topos doc)]
      (cond
        (ref/global? doc)
        (err {:unresolved-global-ref doc})

        (= ::invalid d)
        (err {:invalid-topos doc})

        (nil? (c/hyle-at kosmos d))
        (err {:missing-hyle doc})

        (not= :syntagma (:kind (c/hyle-at kosmos d)))
        (err {:not-a-syntagma doc})

        :else
        (let [pos (adopt-position kosmos d args)]
          (if-some [cause (:cause pos)]
            (err cause)
            (let [[i r] pos
                  co    (content-origin kosmos r)]
              (if-some [cause (:cause co)]
                (err cause)
                (let [content        (:origin co)
                      participation? (:participation? co)
                      leaves (c/lineage-leaves kosmos content)
                      tgt    (adopt-target kosmos content leaves args)]
                  (if-some [cause (:cause tgt)]
                    (err cause)
                    (let [;; the EXTENT the position's participation names, when it
                          ;; names one: the re-pin must keep quoting the same passage
                          ;; of the adopted edition, never silently widen it to the
                          ;; whole piece (RULED 2026-10-16 — an extent is an
                          ;; ADDRESS, and the same address validated in the adopted
                          ;; edition's visible text is the well-defined re-pin)
                          ext     (when participation?
                                    (let [{:keys [off len]} (c/hyle-at kosmos r)]
                                      (when (and (some? off) (some? len))
                                        {:off off :len len})))
                          bad-ext (when (and ext
                                             (not (span/valid-bounds? kosmos tgt
                                                                      (:off ext) (:len ext))))
                                    {:extent-not-in-adopted-edition
                                     {:source   tgt
                                      :off      (:off ext)
                                      :len      (:len ext)
                                      :from-ref r
                                      :hint     (str "the position quotes an extent the "
                                                     "adopted edition does not have; "
                                                     "adopt an edition that holds it, or "
                                                     "re-pin the position explicitly")}})]
                      (if-some [cause bad-ext]
                        (err cause)
                        (let [;; a participating position is re-pinned to a NEW
                              ;; participation in the adopted edition: same content,
                              ;; knowably, at its own address — never a bare topos
                              ;; where a participation used to be, and never a wider
                              ;; extent than the one it held
                              new-mt  (when participation?
                                        (if ext
                                          (c/methexis kosmos tgt (:off ext) (:len ext))
                                          (c/methexis kosmos tgt)))
                              k0      (or new-mt kosmos)
                              written (if participation?
                                        (if ext
                                          (c/methexis-topos tgt (:off ext) (:len ext))
                                          (c/methexis-topos tgt))
                                        tgt)
                          [k1 new-arr] (sy/replace-at k0 d i written)
                          origin (document-origin kosmos d)
                          m      {:doc            origin
                                  :arrangement-from d
                                  :arrangement-to   new-arr
                                  :position       i
                                  :from-ref       r
                                  :to-ref         written
                                  :why            why}
                          name   (:name (normalize-demiourgos demiourgos))
                          rt     (adopt/adoption-topos name m)
                          ar     (admit-hyle k1 {:topos rt
                                                 :piece (adopt/adoption-piece name m)})]
                      (if (not= :ok (:status ar))
                        ar
                        (let [k2 (:kosmos ar)
                              ;; the record and the document point at each
                              ;; other: backlinks make the act visible FROM the
                              ;; document, and the forward link makes a
                              ;; doc-rooted export (:cosmos.export) reach the
                              ;; record. It also names the old ref and the new.
                              k3 (-> k2
                                     (c/link rt origin)
                                     (c/link origin rt)
                                     (c/link rt r)
                                     (c/link rt tgt))]
                          (ok k3 {:doc      origin
                                  :edition  new-arr
                                  :position i
                                  :from     r
                                  :to       tgt
                                  :ref      written
                                  :participation (when participation? written)
                                  :record   rt
                                  :leaves   (count leaves)}))))))))))))))))

(defn export-cosmos
  "Serializes the whole universe — or, given `:root`, only the subgraph
  reachable from it (syndesmoi, ekdosis children, methexis sources) — as a
  portable EDN string of entries plus the forward-link table among them.
  Pure `pr-str` output: persistence stays behind store adapters, transfer
  stays with transports. Round-trips through c/admit-all + c/link."
  [kosmos {:keys [root]}]
  (let [r (parse-topos root)]
    (cond
      (ref/global? root)
      (err {:unresolved-global-ref root})

      (= ::invalid r)
      (err {:invalid-topos root})

      (and (some? root) (nil? (c/hyle-at kosmos r)))
      (err {:missing-hyle root})

      :else
      (let [topoi  (if r (reachable kosmos r) (set (c/topoi kosmos)))
            links  (into {}
                         (for [t  topoi
                               :let [ls (set/intersection (c/links-from kosmos t) topoi)]
                               :when (seq ls)]
                           [t ls]))
            snapshot {:entries   (mapv (fn [t] [t (c/hyle-at kosmos t)]) (sort topoi))
                      :links-fwd links}]
        (ok kosmos {:edn (pr-str snapshot) :count (count topoi)})))))

;; --- Handler --------------------------------------------------------------------

(defn transclude-methexis
  "Creates a methexis participation: the SAME content, knowably, at a new
  identity-transparent address. The source is a whole-piece topos or an extent
  address (`<topos>@off.len`); nothing is copied and no digest changes, and the
  participation resolves back through methexis-source. Transcluding a missing
  source is an error — participation knows its origin.

  An ADDRESS IS NOT A PIECE (RULED 2026-10-16, `document-content-relations.md`
  §10.4/§10.5): a spanned participation no longer mints a span hyle to point at —
  the relation names its SOURCE and its EXTENT, and the extent is validated HERE,
  at mint, so the reification's only stated motive (\"a missing end is an error at
  admit, never a dangling edge\") survives as an authoring-time check. An absent
  extent means the whole piece, and that path is byte-identical to before."
  [kosmos {:keys [source]}]
  (if-some [cause (not-storable source)]
    (err cause)
    (let [parsed (when (string? source)
                   (span/parse-span-address source))]
      (if-not (map? parsed)
        ;; not an extent: the whole-piece path, unchanged
        (let [prefix (when (and (string? source) (str/includes? source "@"))
                       (first (str/split source #"@" 2)))
              bad    (and prefix (not-storable prefix))]
          ;; an address that does not parse is still checked by the write-ref
          ;; policy on its source part, so a caller gets `:selector-not-storable`
          ;; (or the edition-slot cause) rather than a generic `:invalid-topos`
          (if (some? bad)
            (err bad)
            (let [r (resolve-ref kosmos source)]
              (if (not= :ok (:status r))
                r
                (let [s  (:topos r)
                      k' (c/methexis (:kosmos r) s)]
                  (ok k' {:source         s
                          :methexis-topos (c/methexis-topos s)}))))))
        (let [{s :source, o :off, l :len} parsed]
          (cond
            ;; the SAME write-ref policy as a bare source: an extent's source is a
            ;; ref a write would store, so a selector or a pinned edition inside an
            ;; address refuses exactly as it does on its own
            (some? (not-storable s)) (err (not-storable s))
            (ref/global? s) (err {:unresolved-global-ref s})
            (nil? (c/hyle-at kosmos s)) (err {:missing-hyle s})
            (not (span/valid-bounds? kosmos s o l))
            (err {:bad-span {:source s :off o :len l}})
            :else
            (let [k' (c/methexis kosmos s o l)]
              (ok k' {:source         s
                      :off            o
                      :len            l
                      :methexis-topos (c/methexis-topos s o l)}))))))))

(defn handle
  "Pure request handling: [cosmos request] -> response map. On success the
  response carries the NEW cosmos under :kosmos (for exports, unchanged).
  Every ref a write op takes must be an EXACT address: a read-time selector
  (`<topos>:+` / `<topos>:*`) and a non-default pinned edition slot
  (`<topos>:<edition>`) are refused, each with its own cause.
  Requests: {:op :hyle.admit       :args {:topos hex-or-nil :piece {...}}}
            {:op :links.link       :args {:from ref :to ref}}
            {:op :links.unlink     :args {:from ref :to ref}}
            {:op :syntagma.compose :args {:title s :demiourgos s :refs [...]
                                          :edition-of hex-or-nil}}
            {:op :ekdosis.fork     :args {:parent hex :child-topos hex-or-nil :piece {...}}}
            {:op :syntagma.adopt   :args {:doc hex :position int? :ref hex?
                                          :to hex? :latest bool? :leaf hex?
                                          :why s? :demiourgos s-or-map?}}
            {:op :methexis.transclude :args {:source ref}}
            {:op :cosmos.export    :args {:root hex-or-nil}}"
  [kosmos {:keys [op args] :or {args {}}}]
  (try
    (case op
      :hyle.admit       (admit-hyle kosmos args)
      :links.link       (tie-syndesmos kosmos args)
      :links.unlink     (dissolve-syndesmos kosmos args)
      :syntagma.compose (compose-syntagma kosmos args)
      :ekdosis.fork     (fork-ekdosis kosmos args)
      :syntagma.adopt   (adopt-ref kosmos args)
      :methexis.transclude (transclude-methexis kosmos args)
      :cosmos.export    (export-cosmos kosmos args)
      (err {:unknown-op op}))
    (catch Exception e
      ;; a write-op exception is caller-facing (mcp passes demiourgia
      ;; responses through untouched): scrub internal paths/URLs, keep the
      ;; full message on stderr (R7)
      (err {:exception (internal-error-message e)}))))
