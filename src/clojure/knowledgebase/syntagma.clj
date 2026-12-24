(ns knowledgebase.syntagma
  "Σύνταγμα (syntagma): an ARRANGEMENT — Nelson's nonsequential document as
  an ordered path through shared hyle.

  A syntagma is itself hyle ({:kind :syntagma}) whose sequence holds references
  (topoi) to other pieces. Two-level identity model:

    - a syntagma's STABLE address derives from (demiourgos | title): it names
      the DOCUMENT (its origin), so deep links into 'the document' never rot;
    - each ARRANGEMENT of that document has its own content address,
      (arrangement|parent|sequence) — its PARENT, Git-style — so an edit mints a
      NEW arrangement instead of
      rewriting the one that was there — the previous arrangement and the
      previous cosmos value survive untouched (total modifiability WITHOUT
      destruction; history is just older values, enfilade-style).

  References may point at any hyle, including methexeis (which render through
  to their origins) and other syntagmata (nesting)."
  (:require [clojure.string :as str]
            [knowledgebase.cosmos :as c]
            [knowledgebase.ref :as ref]
            [knowledgebase.topos :as topos]))

(defn syntagma-topos
  "Stable address of an arrangement: digest over its maker and title. The
  maker is a name string or a normalized provenance map ({:name ...})."
  [title demiourgos]
  (let [nm (if (map? demiourgos) (:name demiourgos) demiourgos)]
    (topos/of (str "syntagma|" (or nm "") "|" title))))

(defn arrangement-topos
  "Address of ONE arrangement: digest over its PARENT and the canonical sequence
  itself — `arrangement|<parent-topos>|<canonical sequence joined by |>`, exactly
  how Git names a commit (a commit id commits to its parent's id plus its tree, and
  nobody walks to the root to name a commit).

  `parent` is the topos the arrangement was made FROM: for a FIRST composition it is
  the document's stable origin (`syntagma-topos` of title+maker), which is why a
  depth-1 document keeps exactly the address it always had; for an EDITION it is the
  arrangement being edited (`:edition-of`), which itself commits one hop up. So the
  address is O(1) to compute — no walk on any write or verification path — and the
  root is no longer inside the identity.

  Two consequences, both deliberate. Identity commits to HOW the arrangement came to
  be: the same sequence edited from two different parents is TWO arrangements. And
  \"editing back to a held sequence finds it\" now means \"…finds it when edited from
  the same parent\" — `locate-arrangement` takes the parent for exactly that reason."
  [parent sequence]
  (topos/of (str "arrangement|" parent "|" (str/join "|" sequence))))

(defn canonical-refs
  "Canonicalizes a seq of references (local topoi, global refs); a malformed one
  throws — an arrangement never stores a ref it cannot resolve. A SELECTOR is
  refused too (it names a set, not an address) and so is a non-default pinned
  edition slot: both are read-time vocabulary, and storing either would make the
  sequence unresolvable."
  [refs]
  (mapv (fn [r]
          (cond
            (not= ::ref/invalid (ref/parse-selector r))
            (throw (ex-info "syntagma: a selector is not storable" {:ref r}))

            :else
            (let [p (ref/parse r)]
              (cond
                (= ::ref/invalid p)
                (throw (ex-info "syntagma: malformed ref" {:ref r}))

                (and (some? (:edition p)) (not= (:edition p) (:topos p)))
                (throw (ex-info "syntagma: edition slot is not storable" {:ref r}))

                :else (ref/canonical p)))))
        refs))

(defn locate-arrangement
  "The topos where the arrangement `refs` (already canonical) of `doc-topos`
  already lives, or nil when this document does not hold it yet. Checked in
  order: the document's own address — its stored sequence IS an arrangement,
  true for a first composition and for every document stored before
  arrangements were addressed — then the arrangement's derived address. A
  stored sequence that cannot be canonicalized (legacy data) never matches,
  and never throws out of a read."
  [cosmos doc-topos refs]
  (let [holds? (fn [piece]
                 (and (= :syntagma (:kind piece))
                      (try (= refs (canonical-refs (:sequence piece)))
                           (catch Exception _ false))))]
    (cond
      (holds? (c/hyle-at cosmos doc-topos))
      doc-topos

      (c/hyle-at cosmos (arrangement-topos doc-topos refs))
      (arrangement-topos doc-topos refs))))

(defn arrangement-of
  "The arrangement a document topos currently holds: the piece's stored
  `:arrangement` when present, otherwise computed from its current canonical
  sequence (every document stored before arrangements were addressed). nil
  when there is no piece there, when the piece is not an arrangement, or when
  its stored sequence cannot be canonicalized — a legacy read never throws,
  and nothing is ever backfilled."
  [cosmos doc-topos]
  (let [piece (c/hyle-at cosmos doc-topos)]
    (when (= :syntagma (:kind piece))
      (or (:arrangement piece)
          (try (arrangement-topos (or (:edition-of piece) doc-topos)
                                  (canonical-refs (:sequence piece)))
               (catch Exception _ nil))))))

(defn sequence-of
  "The raw references of an arrangement."
  [cosmos doc-topos]
  (:sequence (c/hyle-at cosmos doc-topos)))

;; --- Ekdosis ancestry ----------------------------------------------------------

(defn descendant?
  "True when `to` is `from` itself or descends from it along authored ekdosis
  parents — the ADOPTION's claim (`adopt-target`: `:to` must be a newer edition of
  the ref the position pins), and a different question from `arrangement-of?`'s
  \"is this an arrangement of THAT document\".

  This one is genuinely transitive, so it is a WALK — the bounded, cycle-guarded one
  the lineage reads already use (`cosmos/lineage-ancestors`), so there is one walk
  with one bound in the tree and a truncated chain reports as not-a-descendant
  rather than hanging. Adoption is not on any address path: nothing here computes a
  topos."
  [cosmos from to]
  (or (= from to)
      (boolean (some #{from} (c/lineage-ancestors cosmos to)))))

(defn arrangement-of?
  "True when `x` is an arrangement of the document whose stable address is
  `stable`: the document's origin itself, or an edition that belongs to it.

  O(1) BY CONSTRUCTION. An arrangement's piece carries the document's title and
  maker, and (title, maker) IS the stable address (`syntagma-topos`), so the
  question is answered from the piece itself: no walk up the ekdosis chain, and
  therefore no bound that can saturate. The walk this replaces was bounded at 256
  hops and refused a legitimate deep chain at hop 257 (measured: building a
  300-edition chain through the write surface). With the arrangement's address
  committing to its PARENT (RULED 2026-10-16) there is nothing left for a walk to
  decide here, and the oracle no longer walks at all."
  [cosmos stable x]
  (or (= x stable)
      (when-some [piece (c/hyle-at cosmos x)]
        (and (= :syntagma (:kind piece))
             (= stable (syntagma-topos (:title piece) (:demiourgos piece)))))))

;; --- Composing and editing -----------------------------------------------------

(defn compose
  "A new arrangement holding `refs` (a seq of local or global references) for
  the document addressed stably by title+maker. Refs are canonicalized;
  malformed ones throw. It LOCATES or MINTS — it never overwrites:

    (i)   the document already holds exactly this sequence → nothing is
          written and the cosmos value comes back UNCHANGED (identity kept);
    (ii)  the document does not exist yet → the FIRST arrangement is admitted
          at the stable address, carrying its :sequence and :arrangement;
    (iii) the document exists but holds a DIFFERENT sequence → the arrangement
          is forked at its own address (arrangement-topos of the stable
          origin) with the stable origin as parent, so an in-process caller can
          never overwrite the origin either.

  The 5-arity names the arrangement an edit derives from: `:edition-of` must
  be an arrangement of this document (the origin itself, or a topos whose
  ekdosis ancestry reaches it); nil behaves exactly like the 4-arity. An
  invalid `:edition-of` throws — this is the raw builder, so the validated
  write surface (demiourgia) owns error values, and the gate that REFUSES a
  changed sequence without `:edition-of` lives only there."
  ([cosmos title demiourgos refs]
   (compose cosmos title demiourgos refs nil))
  ([cosmos title demiourgos refs {:keys [edition-of provenance]}]
   (let [seq'   (canonical-refs refs)
         ;; a maker may arrive as a bare name or as a normalized map; the
         ;; stored provenance is always {:name ...} plus the F1 :key when the
         ;; claim carries one — digests read (:name dm), so addresses hold
         nm     (if (map? demiourgos) (:name demiourgos) demiourgos)
         key    (when (map? demiourgos) (:key demiourgos))
         prov   (cond-> {:name (or nm "")} (some? key) (assoc :key key))
         stable (syntagma-topos title demiourgos)
         ;; the address commits to the PARENT this arrangement derives from: the
         ;; declared `:edition-of` when there is one, the stable origin otherwise
         parent (or edition-of stable)
         a      (arrangement-topos parent seq')]
     (when (and (some? edition-of) (not (arrangement-of? cosmos stable edition-of)))
       (throw (ex-info "syntagma: :edition-of is not an arrangement of this document"
                       {:edition-of edition-of :stable stable})))
     (cond
       ;; the SAME PARENT already holds this sequence: nothing to do (the parent
       ;; itself answers first, which is what makes a no-op edit idempotent)
       (some? (locate-arrangement cosmos parent seq'))
       cosmos

       (nil? (c/hyle-at cosmos stable))
       (c/admit cosmos stable
                (cond-> {:kind        :syntagma
                         :title       title
                         :sequence    seq'
                         :arrangement a
                         :demiourgos  prov}
                  (map? provenance) (assoc :provenance provenance)))

       :else
       (c/fork cosmos (or edition-of stable) a
                 (cond-> {:kind        :syntagma
                        :title       title
                        :sequence    seq'
                        :arrangement a
                        :demiourgos  prov}
                 (map? provenance) (assoc :provenance provenance)))))))

(defn- edit
  "The shared edit pipeline: canonicalize the edited sequence, then return the
  arrangement that already holds it (NO write — the input cosmos value comes
  back) or mint an edition of it.

  The ADDRESS derives from the PARENT the edit was applied to — one hop, no walk —
  which is what makes editing back to a sequence the SAME parent already holds find
  that arrangement instead of minting a duplicate. A different parent reaching the
  same sequence is a different arrangement (Git-correct: identity says how it came
  to be), and `locate-arrangement` therefore takes the PARENT.

  Returns [cosmos arrangement-topos]. A topos holding no piece throws: forking
  from a document that is not there would fabricate a phantom parent."
  [cosmos doc-topos seq']
  (let [piece (c/hyle-at cosmos doc-topos)]
    (when (nil? piece)
      (throw (ex-info "syntagma: no arrangement to edit at this topos"
                      {:topos doc-topos})))
    (let [seq'  (canonical-refs seq')
          ;; the PARENT is the topos this edit was applied to: the address commits
          ;; to it (Git-style), so no walk to the root happens here at all
          a     (arrangement-topos doc-topos seq')]
      (if-some [found (locate-arrangement cosmos doc-topos seq')]
        [cosmos found]
        [(c/fork cosmos doc-topos a
                 {:kind        :syntagma
                  :title       (:title piece)
                  :sequence    seq'
                  :arrangement a
                  :demiourgos  (:demiourgos piece)})
         a]))))

(defn append-to
  "Adds a reference at the end, as a new arrangement of the document.
  Returns [cosmos arrangement-topos]."
  [cosmos doc-topos ref]
  (edit cosmos doc-topos (conj (vec (sequence-of cosmos doc-topos)) ref)))

(defn insert-at
  "Inserts a reference at position i, as a new arrangement of the document.
  Returns [cosmos arrangement-topos]."
  [cosmos doc-topos i ref]
  (let [s (vec (sequence-of cosmos doc-topos))]
    (edit cosmos doc-topos
          (-> (subvec s 0 i)
              (conj ref)
              (into (subvec s i))))))

(defn remove-at
  "Drops the reference at position i, as a new arrangement of the document.
  Returns [cosmos arrangement-topos]."
  [cosmos doc-topos i]
  (let [s (vec (sequence-of cosmos doc-topos))]
    (edit cosmos doc-topos
          (into (subvec s 0 i) (subvec s (inc i))))))

(defn replace-at
  "Replaces the reference at position i, as a new arrangement of the document
  — same locate-or-mint contract as the other edits, so replacing a ref with
  itself writes nothing and replacing back to a known sequence finds it.
  Returns [cosmos arrangement-topos]."
  [cosmos doc-topos i ref]
  (let [s (vec (sequence-of cosmos doc-topos))]
    (edit cosmos doc-topos (assoc s i ref))))

(defn all-syntagmata
  "Every arrangement in the cosmos."
  [cosmos]
  (filterv #(= :syntagma (:kind %)) (c/all-hyle cosmos)))

;; --- Rendering -----------------------------------------------------------------

(def ^:private default-render-depth
  "How many arrangement levels a render expands by default. Depth 4 keeps the
  common anthology (a document holding documents holding their own passages) whole;
  a deeper one says where it stopped."
  4)

(def ^:private default-render-bytes
  "Byte budget for ONE render's EXPANSIONS, by default. An anthology whose members
  are themselves large documents cost 2.4 MB unwrapped (the research seat's
  enrichment measurement), and an unbounded response is the same class of defect as
  a silent truncation, just pointing the other way. Past this, members come back
  unexpanded and say why."
  1048576)

(defn- piece-bytes [p] (count (pr-str p)))

(defn- size-omitted
  "A member the budget could not pay for: IDENTITY, never content.

  An ALLOW-LIST, not a `dissoc`: a piece's weight is in `:payload` and in the
  envelope's `:block`, and a future heavy field must not leak by default. The
  row's `:ref` still addresses the member: read it with `kb_hyle_get` — a piece
  that is not an ARRANGEMENT has nothing to render, and `render` refuses it with
  `:not-an-arrangement` — or render it only if it is itself an arrangement, and
  give a member that ALONE exceeds the budget a LARGER `max_bytes`, since
  re-rendering it under the same budget omits it again. Nothing partial is ever
  emitted (F6: an EMITTED extent's `:text` stays byte-for-byte what `kb_cite`
  quotes; an omitted one has no text at all)."
  [piece]
  (-> (select-keys piece [:kind :demiourgos :title :source :off :len])
      (assoc :render-omitted :size)))

(declare render-ref)

(defn- attach-member
  "Render ONE member and CHARGE what it rendered to the budget.

  The charge is on the member's RENDERED size — leaf payload bytes included,
  which is where the weight actually is — not on an envelope. Before this, the
  budget was charged only for a `:syntagma`'s own envelope and a LEAF was
  charged nothing, so a document whose members are whole documents emitted at
  full size under any `max_bytes` (measured at the wire 2026-10-25: 992,339
  chars answered a 1,000-byte budget with no marker).

  When the budget cannot pay, the member is NOT emitted: the row keeps its
  `:ref` and carries `:render-omitted :size`, so it can be READ with
  `kb_hyle_get` — a non-arrangement has nothing to render (`render` refuses it),
  and a member that alone overflows needs a larger budget rather than the same
  one again.
  NEVER truncate — F6 requires an emitted extent's `:text` to stay byte-for-byte
  what `kb_cite` quotes for the same participation, so a member that does not fit
  is omitted WHOLE and marked, never cut.

  Once the budget is spent the member is marked WITHOUT being rendered: the
  bound is on work as well as on bytes, so a 14-whole-document anthology does
  not expand 14 documents to throw 13 away."
  [cosmos ref seen depth budget]
  (let [piece (c/hyle-at cosmos ref)]
    (if (neg? @budget)
      (size-omitted piece)
      (let [rendered (render-ref cosmos ref seen depth budget)]
        (if (neg? (swap! budget - (piece-bytes rendered)))
          (size-omitted piece)
          rendered)))))


(defn render-ref
  "Resolves one reference with full Xanadu transparency: methexis renders
  through to its origin, and an origin that is itself an arrangement renders
  its own references recursively — transclusion is transparent (audit round 5, L).

  Bounded on purpose, and HONESTLY so. A topos is expanded at most once per walk
  (a repeat carries `:render-omitted :cycle`); expansion stops at `depth`
  (`:render-omitted :depth`) and once the `budget` of expansion bytes is spent
  (`:render-omitted :size`). A member that did not expand ALWAYS says which of the
  three stopped it, so a reader can tell a bounded render from an empty one — the
  alternative, an unbounded response, is a silent truncation pointing the other way.
  Render the marked member on its own to see it."
  ([cosmos ref]
   (render-ref cosmos ref #{ref} default-render-depth (atom default-render-bytes)))
  ([cosmos ref seen]
   (render-ref cosmos ref seen default-render-depth (atom default-render-bytes)))
  ([cosmos ref seen depth budget]
   (let [piece  (c/hyle-at cosmos ref)
         cycle? (contains? seen ref)]
     (cond
       (ref/global? ref)
       (throw (ex-info "unresolved global ref"
                       {:cause :unresolved-global-ref :ref ref}))

       (and (= :methexis (:kind piece)) (not cycle?))
       (let [{:keys [source off len]} piece]
         (if (and (some? off) (some? len))
           ;; an EXTENT member's content is the slice, and only the RELATION renders
           ;; it (`dispatch/render :methexis`), so the row carries the relation
           ;; itself: the row's `:kind` is then the piece's REAL kind, where an
           ;; address-shaped view (a `:span` map) mislabelled it (F9). The row's
           ;; `:span`/`:text` — the same vocabulary `kb_cite` uses — are added by the
           ;; facade's `render-row`, which is where a row is made.
           piece
           (render-ref cosmos source (conj seen ref) depth budget)))

       (and (= :syntagma (:kind piece)) (not cycle?))
       (cond
         (<= depth 0)
         (assoc piece :render-omitted :depth)

         :else
         (assoc piece :rendered
                (mapv (fn [r]
                        {:ref r
                         :piece (attach-member cosmos r (conj seen ref) (dec depth) budget)})
                      (sequence-of cosmos ref))))

       ;; a repeat comes back raw because the walk already expanded this topos:
       ;; MARK it, so a reader can tell a bounded render from an empty one
       cycle? (assoc piece :render-omitted :cycle)

       :else piece))))

(defn render-syntagma
  "Resolution of the whole arrangement: [{:ref topos :piece hyle} ...].
  Methexeis render through their origins and nested syntagmata expand under
  :rendered — same content, knowably, at every depth, BOUNDED by `:depth`
  (default 4) and `:max-bytes` (default 1 MiB of expansion, per response), with
  every member that did not expand carrying `:render-omitted` = :cycle | :depth |
  :size. Render a marked member on its own to see it."
  ([cosmos doc-topos] (render-syntagma cosmos doc-topos {}))
  ([cosmos doc-topos {:keys [depth max-bytes]
                      :or   {depth default-render-depth
                             max-bytes default-render-bytes}}]
   (let [budget (atom max-bytes)
         depth  (or depth default-render-depth)]
     ;; seed seen with ONLY the document: a ref must never be pre-marked as a
     ;; cycle, or every methexis would come back unexpanded
     (mapv (fn [ref]
             {:ref ref :piece (attach-member cosmos ref #{doc-topos} depth budget)})
           (sequence-of cosmos doc-topos)))))
