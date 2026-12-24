(ns knowledgebase.dokimasia
  "Δοκιμασία (dokimasia, \"examination, scrutiny\" — see docs/GLOSSARY.md): the
  EVALUATION layer. Where Anagnosis (ἀνάγνωσις, \"a reading\") turns documents
  into addressable pieces, Dokimasia judges the READINGS a retrieval system
  returns against ground truth. The word is the natural counterpart: in
  Athenian procedure the δοκιμασία was the scrutiny that decided whether
  something a citizen claimed (an inheritance, a magistracy, a right) actually
  held; here it decides whether a ranking actually retrieved — graded against
  relevance judgments, never against the machine's own reassurance that it ran
  fast.

  This namespace is PURE (architecture-test rule DIP/E): no filesystem, no
  network, no globals, no state. It holds three things and nothing else:

  1. Standard information-retrieval metrics over plain data —
     nDCG@k, recall@k, precision@k and MRR@k, plus an `evaluate` that scores a
     whole query set and reports PER-QUERY scores alongside the mean, so one
     bad query is visible instead of hidden inside an average.

  2. The CORPUS-FLOOR instruments (`quantile`, `score-summary`, `separation`,
     `flag-rates`, `floor-sweep`, `min-cost-floor`): the classification
     coordinates a no-confident-match threshold must be chosen from. They
     score a candidate floor by the answerable queries it wrongly refuses
     (false alarms) against the unanswerable ones it correctly flags (recall),
     and `separation` gives the floor-free AUC of the same score. A threshold
     asserted without them is an assertion, not a measurement.

  3. Pure loaders for the BEIR on-disk triple (corpus.jsonl, queries.jsonl,
     qrels TSV) — STRINGS IN, PLAIN MAPS OUT. The caller reads the files; this
     namespace only parses their contents, and a malformed line raises a loud
     structured `ex-info`, never a silent skip.

  ## Data conventions (plain maps, strings for ids)

    rels   {doc-id relevance-number}   one query's judged documents
    qrels  {query-id rels}             the whole ground truth
    run    {query-id [doc-id ...]}     ranked results, best first
                                       (a duplicate doc-id keeps its first rank)

  ## Metric formulations (stated explicitly)

  Graded gain:  g(r) = 2^r − 1                    (exponential gain)
  Discount:     d(i) = 1 / log2(i + 1)            (i = 1-based rank)

    DCG@k     = Σ_{i=1..k} g(rel(doc_i)) · d(i)
    IDCG@k    = DCG of the ideal ranking of the same judged docs
                (relevances sorted descending, truncated at k)
    nDCG@k    = DCG@k / IDCG@k    (BEIR reports nDCG@10), 0.0 if IDCG@k = 0
    recall@k  = |relevant ∩ top-k| / |relevant|          (0.0 if none relevant)
    precision@k = |relevant ∩ top-k| / k                 (FIXED denominator k,
                                                          the trec_eval rule)
    MRR@k     = 1 / rank of the first relevant doc within top-k, else 0.0

  A doc is relevant when its judged relevance is positive; a doc absent from
  `rels` scores gain 0 (the BEIR unjudged convention).

  ## The empty-qrels convention: SKIP, don't score

  A query with no positive judgment carries no information — any ranking is
  vacuously perfect or vacuously empty, and scoring it 0 would punish a system
  for ground truth that does not exist. The INDIVIDUAL metric functions return
  0.0 in that situation (they are total), but `evaluate` treats such a query as
  UNSCOREABLE: it is omitted from `:per-query` and from the mean, and listed
  under `:skipped`. A query that HAS relevance and whose run returns nothing is
  a genuine failure and scores 0.0 — visible in `:per-query`, never skipped."
  (:require [cheshire.core :as json]
            [clojure.string :as str]))

;; --- Graded gain and DCG --------------------------------------------------------

(defn gain
  "Graded gain of a relevance level: 2^rel − 1. Negative judgments contribute
  0 (unjudged and explicitly non-relevant alike)."
  ^double [rel]
  (if (and (number? rel) (pos? rel))
    (- (Math/pow 2.0 (double rel)) 1.0)
    0.0))

(def ^:private ln2 (Math/log 2.0))

(defn- rank-discount ^double [i]
  ;; i is the 1-based rank; 1/log2(i+1) is always positive for i >= 1.
  (/ ln2 (Math/log (+ (double i) 1.0))))

(defn- positive-count [rels]
  (count (filter #(pos? (double (val %))) rels)))

(defn- dedupe-run
  "The ranked doc-ids with duplicates removed, first occurrence kept."
  [doc-ids]
  (reduce (fn [acc d]
            (if (or (nil? d) (contains? (:seen acc) d))
              acc
              (-> acc (update :seen conj d) (update :ids conj d))))
          {:seen #{} :ids []}
          doc-ids))

(defn dcg-at-k
  "Discounted cumulative gain of `doc-ids` (ranked best first) under `rels`
  ({doc-id relevance}), truncated at rank k: Σ g(rel(doc_i)) / log2(i+1) for
  i = 1..k. Docs absent from `rels` contribute 0. k < 1 yields 0.0."
  ^double [doc-ids rels k]
  (if (< k 1)
    0.0
    (let [ids (take k (:ids (dedupe-run doc-ids)))]
      (reduce + 0.0
              (map-indexed (fn [i d]
                             (* (gain (get rels d)) (rank-discount (inc i))))
                           ids)))))

(defn ideal-dcg-at-k
  "DCG@k of the IDEAL ranking of the judged docs in `rels`: the graded
  relevances sorted descending, discounted by rank, truncated at k. This is
  the normaliser of nDCG@k. 0.0 when `rels` holds no positive judgment."
  ^double [rels k]
  (if (< k 1)
    0.0
    (let [rels' (->> (vals rels)
                     (filter #(pos? (double %)))
                     (map double)
                     (sort >))]
      (reduce + 0.0
              (map-indexed (fn [i r] (* (gain r) (rank-discount (inc i))))
                           (take k rels'))))))

(defn ndcg-at-k
  "Normalised DCG@k: DCG@k divided by the ideal ranking's DCG@k for the same
  qrels. A perfect ranking is 1.0. 0.0 when the qrels contain no positive
  judgment (IDCG@k = 0) — `evaluate` additionally skips such queries from the
  mean; see the namespace docstring."
  ^double [doc-ids rels k]
  (let [idcg (ideal-dcg-at-k rels k)]
    (if (zero? idcg)
      0.0
      (/ (dcg-at-k doc-ids rels k) idcg))))

;; --- Elementary metrics ---------------------------------------------------------

(defn recall-at-k
  "Fraction of the query's relevant docs that appear in the top k of
  `doc-ids`: |relevant ∩ top-k| / |relevant|. Relevant means judged relevance
  > 0. 0.0 when the qrels hold no positive judgment (nothing to recall)."
  ^double [doc-ids rels k]
  (let [total (positive-count rels)]
    (if (or (zero? total) (< k 1))
      0.0
      (let [top (set (take k (:ids (dedupe-run doc-ids))))]
        (/ (double (count (filter #(and (contains? top (key %))
                                        (pos? (double (val %))))
                                  rels)))
           (double total))))))

(defn precision-at-k
  "Fraction of the top k slots that hold a relevant doc:
  |relevant ∩ top-k| / k. The denominator is ALWAYS k (the trec_eval
  convention) — asking for 10 results from a system that returns 3 measured
  against 3 would hide the miss. 0.0 for k < 1."
  ^double [doc-ids rels k]
  (if (< k 1)
    0.0
    (let [top (take k (:ids (dedupe-run doc-ids)))]
      (/ (double (count (filter #(and (contains? rels %)
                                      (pos? (double (get rels %))))
                                top)))
         (double k)))))

(defn mrr-at-k
  "Reciprocal rank of the FIRST relevant doc within the top k, else 0.0.
  Relevant means judged relevance > 0."
  ^double [doc-ids rels k]
  (if (< k 1)
    0.0
    (let [ids (take k (:ids (dedupe-run doc-ids)))
          hit (first (keep-indexed
                      (fn [i d] (when (and (contains? rels d)
                                           (pos? (double (get rels d))))
                                  (inc i)))
                      ids))]
      (if hit (/ 1.0 (double hit)) 0.0))))

;; --- Whole-query-set evaluation -------------------------------------------------

(defn- metrics-for [doc-ids rels ks]
  (into {}
        (for [k ks
              [m f] {"ndcg"    ndcg-at-k
                     "recall"  recall-at-k
                     "precision" precision-at-k
                     "mrr"     mrr-at-k}]
          ;; STRING keys ("ndcg@10"): a keyword cannot carry `@` back through
          ;; the EDN reader (`@` is the deref macro), so a report written with
          ;; pr-str would not read back. Strings round-trip cleanly.
          [(str m "@" k) (f doc-ids rels k)])))

(defn- has-positive? [rels]
  (boolean (some #(pos? (double (val %))) rels)))

(defn- mean-of [xs]
  (when (seq xs)
    (/ (reduce + 0.0 xs) (double (count xs)))))

(defn evaluate
  "Score a whole query set. `qrels` is {query-id {doc-id relevance}}; `run` is
  {query-id [doc-id ...]} (ranked, best first). Options:
  {:ks [10]} — the cut-offs to report.

  Returns, for every k:
    {:ks        [k ...]
     :scored    n                    ; queries with positive ground truth
     :skipped   [query-id ...]       ; queries with no positive judgment
     :per-query {query-id {\"ndcg@k\" .. \"recall@k\" .. \"precision@k\" .. \"mrr@k\" ..}}
     :mean      {\"ndcg@k\" .. \"recall@k\" .. \"precision@k\" .. \"mrr@k\" ..}}

  Metric keys are STRINGS (\"ndcg@10\") so the result is EDN-round-trippable:
  `@` is the deref reader macro, so an `:ndcg@10` keyword literally cannot be
  written back and re-read.

  Queries listed under `:skipped` contribute to NEITHER `:per-query` nor
  `:mean` (see the namespace docstring). A scoreable query whose run is empty
  or missing is scored 0.0 on every metric — a real failure kept visible at the
  per-query level. `:mean` values are nil only when no query is scoreable."
  [qrels run {:keys [ks] :or {ks [10]}}]
  (let [ks     (vec (distinct ks))
        qids   (vec (sort-by str (keys qrels)))
        score  (fn [q] (has-positive? (get qrels q {})))
        scored (filterv score qids)
        skipped (filterv (complement score) qids)
        per-query (into {}
                        (map (fn [q]
                               [q (metrics-for (get run q []) (get qrels q {}) ks)]))
                        scored)
        mean (into {}
                   (for [k ks
                         m ["ndcg" "recall" "precision" "mrr"]
                         :let [key (str m "@" k)]]
                     [key (mean-of (map #(get-in per-query [% key]) scored))]))]
    {:ks        ks
     :scored    (count scored)
     :skipped   skipped
     :per-query per-query
     :mean      mean}))

;; --- The corpus floor: how well a SCORE separates answerable from not ----------
;; A floor flag ("no hit cleared this score") is a CLASSIFIER over queries, so
;; judging it needs classification coordinates, not a single number. Everything
;; below is a pure function of two score collections:
;;
;;   answerable   top scores of queries the corpus CAN answer (a flag here is a
;;                FALSE ALARM: the surface refused a real answer)
;;   unanswerable top scores of queries it cannot answer (a flag here is a HIT)
;;
;; `separation` answers "does the score separate the two AT ALL" (one number,
;; scale-free: the AUC / Mann–Whitney statistic). `flag-rates`/`floor-sweep`
;; answer "what does ONE candidate floor cost" (the error rates). The two are
;; deliberately separate: a high AUC with a bad floor table means a real signal
;; with no usable operating point, and the caller must say which one they have.

(defn quantile
  "The p-quantile (0 ≤ p ≤ 1) of `scores` by LINEAR INTERPOLATION between the
  two order statistics that bracket the fractional rank — R's type 7, numpy's
  default. Formally: sort ascending (n values, indices 1..n), let
  h = p·(n−1)+1, and return x⌊h⌋ + (h−⌊h⌋)·(x⌈h⌉ − x⌊h⌋). Throws on an empty
  seq rather than returning a made-up 0."
  ^double [scores p]
  (let [s (vec (sort (map double scores)))
        n (count s)]
    (when (zero? n)
      (throw (ex-info "quantile of an empty score set" {:p p})))
    (when-not (<= 0.0 (double p) 1.0)
      (throw (ex-info "quantile p outside [0,1]" {:p p})))
    (let [h   (+ (* (double p) (dec n)) 1.0)
          lo  (long (Math/floor h))
          hi  (long (Math/ceil h))
          xlo (double (nth s (dec (int lo))))
          xhi (double (nth s (dec (int hi))))]
      (if (= lo hi)
        xlo
        (+ xlo (* (- h lo) (- xhi xlo)))))))

(defn score-summary
  "The distribution of one score collection, as numbers: count, min, mean,
  median and the 5/25/75/95 percentiles. Deliberately no SD: these
  distributions are one-sided and often bimodal, and a floor is chosen from
  quantiles, not from a spread. Throws on empty input."
  [scores]
  (let [s (vec (map double scores))
        n (count s)]
    (when (zero? n)
      (throw (ex-info "score-summary of an empty score set" {})))
    {:n      n
     :min    (apply min s)
     :q05    (quantile s 0.05)
     :q25    (quantile s 0.25)
     :median (quantile s 0.5)
     :mean   (/ (reduce + 0.0 s) (double n))
     :q75    (quantile s 0.75)
     :q95    (quantile s 0.95)
     :max    (apply max s)}))

(defn separation
  "AUC of the score as a DISCRIMINATOR between two score collections: the
  probability that a uniformly random `positive` score exceeds a uniformly
  random `negative` score, ties counting one half — the Mann–Whitney U
  statistic, which needs no choice of floor. 0.5 = the score separates nothing
  (the two sets are interchangeable); 1.0 = perfect; below 0.5 = the direction
  is inverted. Throws when either side is empty (nothing to separate)."
  ^double [positive negative]
  (let [pos (vec (map double positive))
        neg (vec (map double negative))
        np  (count pos)
        nn  (count neg)]
    (when (or (zero? np) (zero? nn))
      (throw (ex-info "separation needs both sides non-empty"
                      {:positive np :negative nn})))
    (/ (reduce + 0.0
               (for [a pos b neg]
                 (cond (> a b) 1.0
                       (< a b) 0.0
                       :else   0.5)))
       (* (double np) (double nn)))))

(defn flag-rates
  "One row of a candidate-floor table: the flag's error rates when the floor is
  `floor` and a query is FLAGGED iff its top score is STRICTLY BELOW the floor
  (a score exactly ON the floor cleared it).

    :answerable-flagged-rate   share of answerable queries wrongly refused
                               (the FALSE-ALARM rate — the cost the decision
                               imposes on queries the corpus can answer)
    :unanswerable-flagged-rate share of unanswerable queries correctly flagged
                               (the flag's RECALL — the benefit it buys)
    :flag-precision            of the queries flagged, the share that really
                               were unanswerable
    :flag-f1                   harmonic mean of :flag-precision and
                               :unanswerable-flagged-rate

  Both sides must be non-empty; returning rates over an empty side would be a
  fabricated rate."
  [answerable unanswerable floor]
  (let [a  (vec (map double answerable))
        u  (vec (map double unanswerable))
        na (count a) nu (count u)
        _  (when (or (zero? na) (zero? nu))
             (throw (ex-info "flag-rates needs both sides non-empty"
                             {:answerable na :unanswerable nu})))
        f  (double floor)
        af (count (filter #(< % f) a))
        uf (count (filter #(< % f) u))
        fa (/ (double af) (double na))
        rc (/ (double uf) (double nu))
        pr (if (zero? (+ af uf)) 0.0 (/ (double uf) (double (+ af uf))))
        f1 (if (zero? (+ pr rc)) 0.0 (/ (* 2.0 pr rc) (+ pr rc)))]
    {:floor                     f
     :answerable                na
     :answerable-flagged        af
     :answerable-flagged-rate   fa
     :unanswerable              nu
     :unanswerable-flagged      uf
     :unanswerable-flagged-rate rc
     :flag-precision            pr
     :flag-f1                   f1}))

(defn floor-sweep
  "The candidate-floor table: `flag-rates` at every floor in `floors`, in the
  order given (so the caller's sweep reads left-to-right as the floor rises).
  This is the artefact a floor decision must be made FROM — one number cannot
  show the trade-off, and a floor without its false-alarm rate is an assertion,
  not a measurement."
  [answerable unanswerable floors]
  (mapv #(flag-rates answerable unanswerable %) floors))

(defn min-cost-floor
  "The row of a `floor-sweep` table that minimises `cost` (a function of one
  row). Ties resolve to the EARLIEST row in the given order, so a sweep that
  runs low-to-high floors prefers the lower (less refusing) floor on a tie.
  Returns nil for an empty table. The cost is the caller's to state: this
  namespace will not invent a weighting between refusing a real answer and
  serving a hallucinated one."
  [rows cost]
  (when (seq rows)
    (reduce (fn [best r]
              (let [cr (cost r) cb (cost best)]
                (if (< (double cr) (double cb)) r
                    (if (and (= (double cr) (double cb))
                             (< (:floor r) (:floor best))) r best))))
            (first rows)
            (rest rows))))

;; --- BEIR loaders: strings in, plain maps out -----------------------------------

(defn- malformed! [kind line-no text detail]
  (throw (ex-info (str "malformed " (name kind) " at line " line-no ": " detail)
                  {:error kind :line line-no :text text :detail detail})))

(defn- parse-json-line [^String line ^long n]
  (try
    (json/parse-string line true)
    (catch Exception e
      (malformed! :malformed-jsonl n line (.getMessage e)))))

(defn- string-id [id]
  (when (some? id) (str id)))

(defn parse-corpus-jsonl
  "BEIR corpus.jsonl -> {\"_id\" {:id \"_id\" :title s :text s}}.

  One JSON object per line, keys `_id`, `title`, `text`. Blank lines are
  skipped (a trailing newline is not an error); a line that is not valid JSON,
  or carries no `_id`, raises ex-info {:error :malformed-jsonl ...} /
  {:error :missing-field ...}."
  [s]
  (into {}
        (keep-indexed
         (fn [i line]
           (when-not (str/blank? line)
             (let [n (inc i)
                   m (parse-json-line line n)
                   id (string-id (:_id m))]
               (when (nil? id)
                 (malformed! :missing-field n line "corpus entry has no _id"))
               [id {:id    id
                    :title (str (get m :title ""))
                    :text  (str (get m :text ""))}]))))
        (str/split-lines s)))

(defn parse-queries-jsonl
  "BEIR queries.jsonl -> {\"_id\" {:id \"_id\" :text s}}. Same loud-on-malformed
  contract as `parse-corpus-jsonl`."
  [s]
  (into {}
        (keep-indexed
         (fn [i line]
           (when-not (str/blank? line)
             (let [n (inc i)
                   m (parse-json-line line n)
                   id (string-id (:_id m))]
               (when (nil? id)
                 (malformed! :missing-field n line "query entry has no _id"))
               [id {:id id :text (str (get m :text ""))}]))))
        (str/split-lines s)))

(defn- qrels-header? [line]
  (let [first-field (first (str/split line #"\t"))]
    (boolean (re-matches #"(?i)\s*query[-_]?id\s*" (str first-field)))))

(defn parse-qrels-tsv
  "BEIR qrels TSV -> {\"query-id\" {\"corpus-id\" score}}.

  Each line is `query-id<TAB>corpus-id<TAB>score`; a leading header line
  (`query-id corpus-id score`) is skipped, blank lines too. A line that is not
  exactly three tab-separated fields, or whose score is not an integer, raises
  ex-info {:error :malformed-qrels ...} — a malformed judgment is never
  silently dropped."
  [s]
  (reduce
   (fn [acc [i line]]
     (let [n (inc i)]
       (cond
         (str/blank? line) acc
         (qrels-header? line) acc
         :else
         (let [parts (str/split line #"\t")]
           (when-not (= 3 (count parts))
             (malformed! :malformed-qrels n line "expected 3 tab-separated fields"))
           (let [[qid did score-s] parts
                 score (parse-long (str/trim score-s))]
             (when (nil? score)
               (malformed! :malformed-qrels n line "score is not an integer"))
             (assoc-in acc [(str/trim qid) (str/trim did)] score))))))
   {}
   (map-indexed vector (str/split-lines s))))
