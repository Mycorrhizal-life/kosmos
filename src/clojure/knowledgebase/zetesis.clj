(ns knowledgebase.zetesis
  "Ζήτησις (zetesis): SEEKING — pure lexical search over a cosmos.

   GAP W2: until now retrieval was exact addressing only; this namespace adds
   full-text seeking without leaving the pure core: an inverted index built
   from a cosmos value, tf-idf ranked conjunctive queries, snippet extraction.

   Model:
   - `index-cosmos` folds every piece's text fields (:title, :payload, :url)
     into {:postings {token {topos tf}} :texts {topos text} :meta {topos m}
          :n-docs N}. One token posting map gives membership, term frequency
     AND document frequency in a single lookup.
   - `search` answers queries with AND semantics: EVERY query term must match
     for a piece to be included (predictable precision for agent use);
     ranking is sum of tf * idf over matched terms, with
     idf = ln(1 + N/df) so unseen-in-corpus terms never divide by zero.
     Ties break on topos order, so results are deterministic.

   Everything is a pure function of its arguments — no I/O, no state. Index
   lifecycle is the caller's concern: at llmwiki scale (a few thousand hyle)
   transports simply rebuild per call, or cache keyed on cosmos identity."
  (:require [clojure.set :as set]
            [clojure.string :as str]
            [knowledgebase.cosmos :as c]
            ;; the ONE definition of a serialized kind's visible text lives with
            ;; the render recipes, and this namespace DELEGATES to it (F15)
            [knowledgebase.dispatch :as d]))

(def ^:private min-token-length
  "Tokens shorter than this are noise (articles, prepositions) — dropped."
  2)

(def ^:private text-fields
  "Payload fields searched for textual content of kinds WITHOUT a rule of their
  own (the open-datatype default, unchanged): a new kind whose payload IS its
  content stays searchable without touching this namespace."
  [:title :payload :url])

(def ^:private default-limit 10)

(def text-rule
  "Version of the extraction rule in `piece-text`, carried by every persisted
  index (see `persistable`). Rule 2 = the payload ENVELOPE is not content
  (docs/DOGFOOD.md F4). Rule 3 = a `:message`'s BODY is content in both payload
  shapes (string payload, or a record whose `:body` is a string): an index built
  under rule 2 holds no postings for a record-payload note's body, so it must be
  rebuilt too. A persisted index is a set of POSTINGS — term sets computed from
  the text the rule extracted — so an index built under a different rule must
  NOT be seeded: its old text would resurrect matches the current text no longer
  contains, and its absences would hide text the current rule extracts.
  `hydrate` refuses such a payload and the caller rebuilds (one O(n) pass)."
  3)

(defn tokenize
  "Lowercase, split on non-alphanumerics, keep tokens of length >= 2."
  [s]
  (->> (str/lower-case (str s))
       (re-seq #"[a-z0-9]+")
       (filterv #(>= (count %) min-token-length))))

(defn- join-text
  "Non-blank string parts joined with a single space — the one separator every
  text path in this namespace uses (paragraph soft wraps do the same)."
  [xs]
  (str/join " " (remove str/blank? xs)))

(defn- block-text
  "The human-visible text of an ingested block — delegated to the ONE definition
  (`dispatch/visible-text`, the same one the span path renders through). A block
  carrying no structured text (a hand-made piece) indexes NOTHING rather than its
  payload envelope: that is what F4 fixed and this keeps."
  [piece]
  (or (d/visible-text piece) ""))

(defn- provenance-text
  "The human-visible text of a `:source` record: what the record SAYS — the
  document's uri and its licence. Never the envelope's keys, and never the
  machine fields (`format`/`retrieved-at`/`extractor`), which made a corpus-wide
  search for `markdown` match every source record. Delegated to the ONE
  definition (`dispatch/visible-text`), like `block-text`."
  [piece]
  (or (d/visible-text piece) ""))

(defn- message-text
  "The searchable text of a note (`:message`): its SUBJECT and its body.

  The body comes from the ONE definition (`dispatch/visible-text`), which reads
  BOTH payload shapes — a legacy string payload IS the body, a record's is its
  `:body` when that is a string — and never the record's machine fields (`:at`
  is the event time the identity digests, not text; a search for `2026` must not
  find every note posted in 2026).

  The SUBJECT is joined deliberately, unlike `:block`/`:source`, which index
  their visible text alone: a note's subject is authored human content that was
  searchable before this rule existed, and a body rule that dropped it would
  trade one invisible half of the note for the other."
  [piece]
  (join-text [(:title piece) (d/visible-text piece)]))

(defn piece-text
  "The searchable text of one piece: its HUMAN-VISIBLE text, never the payload
  envelope. The ingest layer serializes a block as
  `block|<kind>|text=…|level=2` and a source record as
  `source|format=…|license=…|uri=…`; indexing that serialization made every
  marker a term of every piece of that kind (docs/DOGFOOD.md F4: `ordered`
  matched a table row whose visible text never says it, and snippets opened
  with `block|paragraph|text=`). Rules:

    :block   the block's `:text` (a table row's `:cells`)
    :source  the provenance's `uri` and `license`
    :message the note's `:title` and its body — a string payload, or a
             record's `:body` (never its `:at`)
    other    the readable string fields (`text-fields`) — the open default

  This is the ONE place the rule lives: the inverted index, its snippets,
  `kb_lookup {by \"text\"}`, the metadata-mode hydration
  (`store.metadata/payload-texts`) and the embedder's input all read through it,
  so a text consumer never sees an envelope."
  [piece]
  (case (:kind piece)
    :block   (block-text piece)
    :source  (provenance-text piece)
    :message (message-text piece)
    (join-text (keep #(when (string? (get piece %)) (get piece %)) text-fields))))

(defn index-cosmos
  "Builds an inverted index over every piece in the kosmos:
   {:postings {token {topos term-frequency}}
    :texts    {topos indexed-text}
    :lengths  {topos token-count}              ; BM25's length normalisation
    :meta     {topos {:kind ... :title ...}}   ; when present on the piece
    :n-docs   total-piece-count}               ; corpus size for idf"
  [kosmos]
  (reduce-kv
   (fn [idx t p]
     (let [text (piece-text p)
           toks (tokenize text)
           tfs  (frequencies toks)]
       (as-> idx i
             (update i :n-docs inc)
             (assoc-in i [:texts t] text)
             (assoc-in i [:lengths t] (count toks))
             (reduce-kv (fn [i tok tf] (assoc-in i [:postings tok t] tf)) i tfs)
             (cond-> i
               (:kind p)  (assoc-in [:meta t :kind] (:kind p))
               (:title p) (assoc-in [:meta t :title] (:title p))))))
   {:postings {} :texts {} :lengths {} :meta {} :n-docs 0}
   (:hyle kosmos)))

(defn persistable
  "The derived-data subset safe to carry beside the cosmos (roadmap R2):
  postings/meta/n-docs survive EDN verbatim; :texts is DROPPED - it
  duplicates every payload string on disk, while rebuilding it from the
  restored cosmos costs one plain join per piece (no regex/tokenization).
  The extraction RULE rides along (`text-rule`), so `hydrate` can refuse a
  payload built by a different one.
  See hydrate."
  [idx]
  (assoc (dissoc idx :texts) :text-rule text-rule))
;; `:lengths` (BM25's normalisation input) rides the envelope: it is one int per
;; piece, and a hydrated index must be able to serve EVERY policy. An envelope
;; written before lengths existed hydrates fine — `hydrate` recomputes them.

(defn hydrate
  "Inverse of persistable against the cosmos the index was persisted beside:
  rejoins each piece's searchable text. Returns nil when the payload is not
  structurally an index, OR when it was built by a different `text-rule` (its
  postings encode term sets over a text this rule no longer produces), so
  callers can discard corrupt/foreign/stale-rule shapes instead of trusting
  them."
  [kosmos idx]
  (when (and (map? idx)
             (map? (:postings idx))
             (int? (:n-docs idx))
             (= text-rule (:text-rule idx)))
    (assoc idx
           :texts   (into {} (map (fn [[t p]] [t (piece-text p)])) (:hyle kosmos))
           :lengths (into {} (map (fn [[t p]] [t (count (tokenize (piece-text p)))]))
                          (:hyle kosmos)))))

(defn- snippet
  "A short window of `text` centered on the earliest occurrence of any query
  term (case-insensitive), with ellipses marking truncation."
  [text terms]
  (let [lower (str/lower-case text)
        hits  (keep #(str/index-of lower %) terms)]
    (when-some [i (and (seq hits) (apply min hits))]
      (let [start (max 0 (- i 20))
            end   (min (count text) (+ i 60))]
        (str (when (pos? start) "…")
             (subs text start end)
             (when (< end (count text)) "…"))))))

(def lexical-policies
  "The lexical policies this namespace serves, one NAME per behaviour (2026-10-16):

    :and   every query term must appear in the same piece — the DEFAULT, and the
           behaviour this namespace has always had (a sentence-length question
           matches nothing: 7 hits across 300 SciFact queries, nDCG@10 0.0180)
    :or    any term matches, ranked by the same summed tf-idf
    :bm25  any term matches, ranked by BM25 (tf saturation + length
           normalisation), which is the textbook answer to 'the same term
           repeated in a long block should not outrank a short relevant piece'

  OPT-IN: `:and` stays the default until the retrieval policy is decided with
  evidence (docs/research/retrieval-strategy-sketch.md)."
  #{:and :or :bm25})

(defn parse-policy
  "A wire or call-site policy name -> a member of `lexical-policies`, or a loud
  typed refusal (`:unsupported-lexical-policy`) — never a silent fallback to the
  default, because a scoring policy that quietly changes is a scoring policy
  nobody can compare."
  [x]
  (let [p (cond (keyword? x) x
                (string? x)  (keyword (str/lower-case (str/trim x)))
                :else        x)]
    (if (contains? lexical-policies p)
      p
      (throw (ex-info (str "unknown lexical policy " (pr-str x) ": expected one of "
                           (pr-str (sort lexical-policies)))
                      {:reason :unsupported-lexical-policy
                       :policy x :supported (vec (sort lexical-policies))})))))

(def ^:private bm25-k1 1.2)
(def ^:private bm25-b 0.75)

(defn search
  "Lexical search under an explicit POLICY (default `:and`). Accepts an index
  (from `index-cosmos`) or a raw kosmos (indexed on the fly), and returns up to
  `limit` results:

     {:topos hex :score double :snippet s :kind k? :title s?}

  `:and` requires every term to match (set intersection) and sums tf-idf;
  `:or` and `:bm25` take the union of the terms' postings and score with the
  summed tf-idf or with BM25 respectively. BM25 needs `:lengths` — an index
  without them (a lean, un-hydrated envelope) is REFUSED with
  `:no-document-lengths` rather than scored by a different formula.

  Empty/stopword-only/no-match queries return [] under every policy."
  ([index-or-kosmos query]
   (search index-or-kosmos query {}))
  ([index-or-kosmos query {:keys [limit policy] :or {limit default-limit policy :and}}]
   ;; a NIL policy means "not specified" (the wire path can hand the key on with
   ;; a nil value) — the default, never a refusal: refusing nil made kb_search
   ;; hybrid die with `unknown lexical policy nil` the first time it was called
   ;; without the argument.
   (let [policy (parse-policy (or policy :and))
         index  (if-some [_p (:postings index-or-kosmos)]
                  index-or-kosmos
                  (index-cosmos index-or-kosmos))
         terms  (vec (distinct (tokenize query)))
         n      (:n-docs index)
         dfs    (when (seq terms) (mapv #(count (get (:postings index) %)) terms))
         ;; AND semantics up front: any absent term empties the candidate set.
         ;; OR/BM25 take the union, so one present term is enough.
         absent? (some zero? dfs)
         empty?  (or (empty? terms) (zero? n) (and (= policy :and) (boolean absent?)))]
     (if empty?
       []
       (let [cands (if (= policy :and)
                     (->> (map #(keys (get (:postings index) %)) terms)
                          (map set)
                          (apply set/intersection))
                     (->> (map #(keys (get (:postings index) %)) terms)
                          (map set)
                          (apply set/union)))
             lengths (:lengths index)
             _  (when (and (= policy :bm25) (not (seq lengths)))
                  (throw (ex-info "BM25 needs per-document lengths (:lengths): this index has none, so it cannot normalise by length — hydrate it against its cosmos, or use :or"
                                  {:reason :no-document-lengths
                                   :hint   "index-cosmos/hydrate record :lengths; a lean persisted envelope does not"})))
             avgdl (when (seq lengths)
                     (/ (double (reduce + 0 (vals lengths))) (double (count lengths))))
             ;; df 0 means the term is absent: its idf plays no part (tf is 0
             ;; too), and it must not divide by zero under :or/:bm25 — the AND
             ;; path never reaches a 0 df (it returns [] first), so its
             ;; arithmetic is unchanged.
             idfs  (mapv #(if (zero? %) 0.0 (Math/log (inc (/ n %)))) dfs)
             bidfs (mapv (fn [df] (Math/log (inc (/ (+ (- n df) 0.5) (+ df 0.5))))) dfs)
             score (fn [t]
                     (if (= policy :bm25)
                       (transduce (map (fn [[term idf]]
                                         (let [tf  (get-in index [:postings term t] 0)
                                               dl  (double (get lengths t avgdl))
                                               dl' (/ dl avgdl)
                                               sat (/ (* tf (inc bm25-k1))
                                                      (+ tf (* bm25-k1 (- 1.0 bm25-b (* bm25-b dl')))))]
                                           (* idf sat))))
                                  + 0.0
                                  (map vector terms bidfs))
                       (transduce (map (fn [[term idf]]
                                         (* idf (get-in index [:postings term t] 0))))
                                  + 0.0
                                  (map vector terms idfs))))]
         (->> (for [t cands] {:topos t :score (score t)})
              (sort-by (juxt (comp - :score) :topos))
              (take limit)
              (mapv (fn [{:keys [topos] :as r}]
                      (merge (get (:meta index) topos)
                             r
                             {:snippet (snippet (get (:texts index) topos "") terms)})))))))))
