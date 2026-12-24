(ns knowledgebase.inclusion
  "INCLUSION (docs/research/inclusion-design.md): given a topos, which
  arrangements hold it in their `:sequence` — and, in the same structure, which
  document a search hit came from.

  WHY DERIVED, NOT SYNDESMOI. The memo owns this question and its §1 decision is
  deliberate: `compose`/`compose-syntagma` store the member topoi in the
  document's own `:sequence` and create NO syndesmoi, because the inverse is a
  fact about the universe's history of arrangement — derived, not authored. The
  three recorded reasons: editorial opinion stays out of invariant content
  (`docs/GLOSSARY.md`: a syntagma is opinion about order, not storage of
  content); Xanadu's one-way publication survives (a target is quotable without
  being able to enumerate its quoters); and an O(1) inverse is an unbudgeted
  membership oracle, while a scan is rate-limited by its own cost. Materializing
  the inverse as links would ALSO make a derived relation look authored — and by
  the Koine rule (`docs/research/koine-syndesmoi.md`: authored relations cross,
  derived ones do not) authored link ends are exactly what gets served across a
  boundary, which §4/§5/§7 of the inclusion memo forbid in bulk.

  So this is the shape the memo itself prescribes in §6: derive
  `member-ref → arrangement` and memoize it on cosmos identity exactly as the
  `:zetesis` index cache does; key by the ref AS WRITTEN; index each
  ARRANGEMENT topos, not just the stable origin (an edition would otherwise
  collapse that history). It is DERIVED DATA: never inside a piece, never in a
  digest, never crossing a Koine boundary.

  What this adds over the memo's map is one integer per edge — the member's
  POSITION in the sequence — because a citation must say where in the document
  the piece sits, and the same piece may be cited twice by one arrangement.
  Positions are defined by `:sequence` order, which is the same definition
  `kb_cite`'s manifest uses (a test pins the two against each other).

  Cost, per the memo's §2 algorithm: O(hyle + Σ|:sequence|), an outer scan for
  `:syntagma` pieces plus one walk of each sequence. Measured on this repo's
  11,359-hyle production corpus: see docs/DOGFOOD.md; the memo's own fit
  (0.2324 µs/hyle, R² = 0.986) is the prediction this has to meet."
  (:require [knowledgebase.cosmos :as c]))

(defn uri-of
  "The file an arrangement came from: the `:source` record it is LINKED to (an
  authored relation the ingest layer writes) carries the uri in its provenance.

  nil when there is none — a corpus built without an ingest driver (e.g.
  `target/bench/regrow/cosmos.edn`) has no source records at all, and the
  citation stays honest: it names the document. Several source records exist for
  one document only when a corpus was ingested under different retrieval times
  (dogfood F7); the lexicographically first is chosen so the answer is stable."
  [kosmos doc-topos]
  (->> (c/backlinks-of kosmos doc-topos)
       (filter (fn [t] (= :source (:kind (c/hyle-at kosmos t)))))
       (sort)
       (first)
       (c/hyle-at kosmos)
       :provenance
       :uri))

(defn- origin-of
  "The STABLE address of the document an arrangement belongs to: the topmost
  ekdosis ancestor, or the arrangement itself when it is the origin. Uses the
  public bounded ancestor walk — `lineage-summary` would answer the same and
  additionally scans for leaves, which an O(hyle) derivation cannot afford per
  arrangement."
  [kosmos topos]
  (or (first (c/lineage-ancestors kosmos topos)) topos))

(defn- arrangement-row
  "One arrangement -> its `{member-ref {arrangement #{position …}}}` slice."
  [topos piece]
  (reduce-kv (fn [acc pos member]
               (update-in acc [member topos] (fnil conj #{}) (long pos)))
             {}
             (vec (:sequence piece))))

(defn derive-index
  "Builds the inclusion index from a cosmos value. Pure; the lifecycle (when to
  rebuild, where to cache) is the transport's concern, exactly as it is for the
  zetesis index.

  Returns
    {:by-member     {ref {arrangement-topos #{position …}}}  ; the memo's relation
     :by-provenance {piece-topos #{arrangement-topos …}}     ; authored source links
     :documents     {arrangement-topos {:title t :uri u :origin o :members n}}
     :members       n                                        ; Σ|:sequence|
     :referrers     n}                                       ; distinct member refs"
  [kosmos]
  (let [arrangements (filter (fn [[_ p]] (= :syntagma (:kind p))) (:hyle kosmos))]
    (-> (reduce
         (fn [idx [topos piece]]
           (let [seqv (vec (:sequence piece))
                 srcs (->> (c/backlinks-of kosmos topos)
                           (filter (fn [t] (= :source (:kind (c/hyle-at kosmos t)))))
                           (vec))]
             (-> idx
                 (update :by-member
                         (fn [m]
                           (reduce-kv (fn [m member by-doc]
                                        (update m member
                                                (fnil #(merge-with into % by-doc) {})))
                                      m
                                      (arrangement-row topos piece))))
                 (assoc-in [:documents topos] {:title   (:title piece)
                                               :uri     (uri-of kosmos topos)
                                               :origin  (origin-of kosmos topos)
                                               :members (count seqv)})
                 (update :members + (count seqv))
                 (update :by-provenance
                         (fn [m] (reduce #(update %1 %2 (fnil conj #{}) topos) m srcs))))))
         {:by-member {} :by-provenance {} :documents {} :members 0}
         arrangements)
        (as-> idx (assoc idx :referrers (count (:by-member idx)))))))

(defn citations
  "Every document a topos belongs to, as citation rows, ordered deterministically:

    {:document <arrangement topos>   ; the arrangement whose sequence holds it
     :origin   <stable topos>        ; the document's stable address
     :title    <document title>
     :uri      <file it came from, when a source record exists>
     :role     :member | :document | :provenance
     :participation <index in the sequence, nil for :document/:provenance>}

  A topos can honestly be several things at once (a module document is itself a
  document AND a member of a package document — inclusion-design §6), so the rows
  are a vector, never a single winner. A topos nobody holds yields []."
  [index topos]
  (let [doc-row (fn [doc role participation]
                  (let [d (get (:documents index) doc)]
                    (cond-> {:document doc
                             :origin   (or (:origin d) doc)
                             :title    (:title d)
                             :uri      (:uri d)
                             :role     role}
                      (some? participation) (assoc :participation participation))))
        rows (concat
              (when (contains? (:documents index) topos)
                [(doc-row topos :document nil)])
              (for [[doc poss] (get (:by-member index) topos)
                    pos          (sort poss)]
                (doc-row doc :member pos))
              (for [doc (get (:by-provenance index) topos)]
                (doc-row doc :provenance nil)))]
    (vec (sort-by (juxt :document (comp name :role) #(or (:participation %) -1)) rows))))

(defn attach
  "A search hit plus its `:citations` (docs/DOGFOOD.md F5: search ranks pieces,
  a research answer names documents). Every search field is preserved — the
  citation is additive, so a consumer can ignore it.

  A non-map `hit` is REFUSED with `:reason :not-a-hit` (2026-10-16): the caller
  that once reached here with a MapEntry vector got a bare
  `IllegalArgumentException: Key must be integer` from `assoc`-ing a keyword onto
  a vector, which named neither the caller nor the shape. The next payload-shape
  change should be diagnosable, not fatal."
  [index hit]
  (when-not (map? hit)
    (throw (ex-info "attach needs a MAP hit (a search result), not a different shape"
                    {:reason :not-a-hit :hit hit})))
  (assoc hit :citations (citations index (:topos hit))))

(defn document-address
  "The stable address of the document an arrangement belongs to, for callers that
  have an arrangement topos and want the document identity. Derived the same way
  the write surface addresses documents: the origin arrangement IS the stable
  address, so an arrangement that is itself an origin answers with itself."
  [index topos]
  (get-in index [:documents topos :origin] topos))
