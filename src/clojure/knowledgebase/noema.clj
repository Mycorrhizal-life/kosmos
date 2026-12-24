(ns knowledgebase.noema
  "Νόημα (noema): THOUGHT — the pure semantic layer of the seeking apparatus.

   GAP W3: zetesis seeks by lexical form; noema seeks by MEANING, as sketched
   by dense vectors. Vectors are derived data — never part of a piece's payload
   or digest: content addressing stays untouched, and this namespace never
   mutates links or structure. Xanadu ethos: results are auditable SUGGESTIONS.

   Model:
   - `embed-index` folds {topos → vector} into {:vectors {topos v}
     :norms {topos ||v||} :dim d :count n}. Norms are precomputed once so every
     later cosine is a single O(d) dot product. Inconsistent dimensions are an
     error (ex-info), never silent truncation.
   - `neighbors` ranks every vector against a query embedding by cosine
     similarity; ties break on topos order like zetesis, so results are
     deterministic. A zero vector scores 0.0 against everything — never NaN.
   - `merge-rank` fuses zetesis and noema result lists: each list is min-max
     normalized to [0,1] within itself (all-equal lists map to 1.0), then a
     weighted sum is taken over topoi present in BOTH lists. A nil/empty side
     degrades gracefully to the other list unchanged.

   Embedding computation is NOT here — models live at the edge and are injected
   as plain query vectors. Everything is a pure function of its arguments:
   no I/O, no HTTP, no state."
  (:require [clojure.set :as set]
            [knowledgebase.noema.hnsw :as hnsw]))

(def ^:private default-limit 10)

(defn dot
  "Euclidean dot product of two equal-length numeric seqs. Public for the
  HNSW layer's distance math (same arithmetic, one implementation)."
  [a b]
  (reduce + 0.0 (map * a b)))

(defn norm
  "The Euclidean length ||v||. Public for the HNSW layer."
  [v]
  (Math/sqrt (dot v v)))

(defn embed-index
  "Builds the semantic index over {topos → vector}:

      {:vectors {topos v} :norms {topos ||v||} :dim d :count n}

   Norms are computed here, once, so similarity lookups stay O(d). Throws
   ex-info when entries disagree on dimension; an empty map yields dim 0."
  [vectors]
  (let [dims    (into {} (map (fn [[t v]] [t (count v)])) vectors)
        by-dim  (group-by val dims)
        widths  (keys by-dim)]
    (when (< 1 (count widths))
      (throw (ex-info "inconsistent vector dimensions"
                      {:dimensions (into (sorted-map)
                                         (map (fn [[d es]] [d (mapv first es)]))
                                         by-dim)})))
    {:vectors (into {} vectors)
     :norms   (into {} (map (fn [[t v]] [t (norm v)])) vectors)
     :dim     (or (first widths) 0)
     :count   (count vectors)}))

(defn similarity
  "Cosine similarity of two plain numeric seqs of equal length. A zero vector
  (on either side) scores exactly 0.0 — division by zero is pre-empted, so no
  NaN can ever leak into a ranking."
  [va vb]
  (let [na (norm va)
        nb (norm vb)]
    (if (or (zero? na) (zero? nb))
      0.0
      (/ (dot va vb) na nb))))

(defn cosine
  "Cosine similarity between two indexed topoi, O(d) via the precomputed
  norms of `index` (from `embed-index`). Throws ex-info for unknown topoi."
  [index topos-a topos-b]
  (let [va (get-in index [:vectors topos-a])
        vb (get-in index [:vectors topos-b])]
    (when-not (and va vb)
      (throw (ex-info "unknown topos"
                      {:missing (cond-> []
                                  (nil? va) (conj topos-a)
                                  (nil? vb) (conj topos-b))})))
    (/ (dot va vb) (* (get-in index [:norms topos-a])
                      (get-in index [:norms topos-b])))))

(defn neighbors
  "Ranks every vector in `index` against the raw `query-vector` by cosine
  similarity. Options:
      {:limit int      ; default 10
       :threshold num} ; minimum similarity to keep (applied before limit)
  Returns up to `limit` maps {:topos t :score double}, score descending,
  ties broken by topos ascending (zetesis convention). A zero query vector
  scores everything at 0.0 rather than NaN. Throws ex-info when the query's
  dimension disagrees with the index."
  ([index query-vector]
   (neighbors index query-vector {}))
  ([index query-vector {:keys [limit threshold] :or {limit default-limit}}]
   (let [{:keys [vectors norms]} index
         q-norm (norm query-vector)]
     (when (and (:dim index) (not= (:dim index) (count query-vector)))
       (throw (ex-info "query vector dimension mismatch"
                       {:expected (:dim index) :got (count query-vector)})))
     (->> vectors
          (map (fn [[t v]]
                 (let [n (get norms t)]
                   {:topos t
                    :score (if (or (zero? q-norm) (zero? n))
                             0.0
                             (/ (dot query-vector v) (* q-norm n)))})))
          (filter #(or (nil? threshold) (>= (:score %) threshold)))
          (sort-by (juxt (comp - :score) :topos))
          (take limit)
          vec))))

(defn- normalize-scores
  "Min-max normalization of one result list into {topos score'} with scores in
  [0,1]. All-equal (or single-element) lists map every entry to 1.0."
  [results]
  (let [scores (map :score results)
        lo     (apply min scores)
        hi     (apply max scores)]
    (into {}
          (map (fn [{:keys [topos score]}]
                 [topos (if (= lo hi)
                          1.0
                          (/ (double (- score lo)) (- hi lo)))]))
          results)))

(defn merge-rank
  "Hybrid ranking: fuses lexical results (e.g. zetesis/search) with semantic
  results (e.g. neighbors) — seqs of {:topos t :score x ...}. Each list is
  min-max normalized to [0,1] within itself; the final score is

      (+ (* lexical-weight lex') (* semantic-weight sem'))

  over topoi present in BOTH lists (an absent entry would silently claim a
  0 from its unseen side, which reads as evidence of dissimilarity it never
  earned). Options {:keys [lexical-weight semantic-weight]} default 0.5/0.5.
  If either input is nil/empty, the other list passes through unchanged.
  Ordering: score descending, then topos ascending — deterministic."
  ([lexical-results semantic-results]
   (merge-rank lexical-results semantic-results {}))
  ([lexical-results semantic-results {:keys [lexical-weight semantic-weight]
                                      :or {lexical-weight 0.5 semantic-weight 0.5}}]
   (cond
     (empty? lexical-results)  (vec semantic-results)
     (empty? semantic-results) (vec lexical-results)
     :else
     (let [lex    (normalize-scores lexical-results)
           sem    (normalize-scores semantic-results)
           common (set/intersection (set (keys lex)) (set (keys sem)))]
       (->> common
            (map (fn [t]
                   {:topos t
                    :score (+ (* lexical-weight  (get lex t))
                              (* semantic-weight (get sem t)))}))
            (sort-by (juxt (comp - :score) :topos))
            vec)))))

 (defn no-confident-match
  "The DOUBT the surface owes a reader when no hit cleared the model's floor
  (docs/research/corpus-floor.md): `scores` are the hits' scores ON THE FLOOR'S
  SCALE (semantic cosine; a hybrid caller passes its hits' `:semantic-score`, NOT
  the fused score, which is a min-maxed sum on another scale). `floor` is the
  pinned profile's measured floor, or nil when the model declares none.

  Returns nil when the best score clears the floor — a flag that is always on
  carries no signal — else

      {:floor <number>, :top_score <number>|nil, :model <pinned id>}

  FAIL-OPEN when the pin declares no floor: nil, i.e. NO flag at all, never a
  borrowed threshold. A model whose floor nobody measured is not judged, and the
  surface does not pretend it was. `:top_score` is nil when there were no scores
  at all (an empty result still cleared nothing).

  This is a doubt, never a verdict: the measurement behind the floor flags 15.41 %
  of ANSWERABLE queries at 0.70 while catching 63.32 % of out-of-corpus ones, so
  the key says `no-confident-match` — not `absent`, not `not-in-corpus`, which
  would assert a property of the corpus this surface cannot prove."
  [scores floor model]
  (let [top (when (seq scores) (apply max scores))]
    (cond
      (nil? floor)                             nil          ; fail-open, no flag
      (and top (>= (double top) (double floor))) nil
      :else {:floor     floor
             :top_score top
             :model     model})))

(defn search-semantic
   "Pure convenience composition for the facade wave: rank `vectors`
   ({topos → vector}) against `query-embedding`, restricted to the topoi that
   exist in `texts` ({topos → text}), each result carrying its :text alongside
   {:topos :score}. The embedding itself must be supplied by the caller — model
   inference lives at the edge; this stays a pure function of plain data.
   With an :ann HNSW graph in opts, candidate discovery is sub-linear
   (roadmap R1); scores remain exact either way."
   ([texts vectors query-embedding]
    (search-semantic texts vectors query-embedding {}))
   ([texts vectors query-embedding {:keys [limit threshold] :as opts}]
    (let [ann        (:ann opts)
          selected   (select-keys vectors (keys texts))
          idx        (if ann nil (embed-index selected))
          limit      (or limit default-limit)]
      (->> (if ann
             ;; The ANN graph names its result cap :k (see hnsw/knn's
             ;; docstring); the exact scan names it :limit. Translate at this
             ;; call site — keep one honest key per layer rather than teach
             ;; knn to guess between two names. `opts` still passes :threshold
             ;; and :ef through untouched.
             (hnsw/knn ann query-embedding (assoc opts :k limit))
             (neighbors idx query-embedding (assoc opts :limit limit)))
           (mapv (fn [{:keys [topos] :as hit}]
                   (assoc hit :text (get texts topos))))))))
