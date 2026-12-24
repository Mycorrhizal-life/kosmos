(ns dokimasia-floor
  "Driver for the CORPUS-FLOOR calibration (scripts/ is NOT on the classpath).

  ANSWERS ONE QUESTION, WITH NUMBERS: can a semantic SCORE tell a query the
  corpus can answer from a query it cannot, and at what cost? It does NOT
  implement a floor anywhere — it measures the distributions a floor decision
  has to be made from, and writes them to an EDN artefact.

  Everything is separated into the repo's layers, and the score measured is the
  SURFACE's score: the piece text is `knowledgebase.zetesis/piece-text` (the one
  rule the index, the snippets and the embedder all read through), the vector is
  the bundled ONNX backend's (`knowledgebase.transport.ort`), and the score is
  `knowledgebase.noema`'s cosine over the full piece set — the exact scan
  `kb_search mode=semantic` runs (no ANN, so a number is never an approximation
  artefact). The pure statistics come from `knowledgebase.dokimasia`.

  ## The six conditions (each is a corpus × query-set pair)

    scifact→scifact    ANSWERABLE  (every query has a positive judgment here)
    nfcorpus→nfcorpus  ANSWERABLE
    scifact→nfcorpus   UNANSWERABLE, cross-dataset
    nfcorpus→scifact   UNANSWERABLE, cross-dataset
    scifact→dogfood    UNANSWERABLE, unrelated corpus (this repo's own docs)
    nfcorpus→dogfood   UNANSWERABLE, unrelated corpus

  The two answerable sets are the queries with at least one positive judgment
  in their own qrels; the same query STRINGS are re-run against the other
  corpora, so a difference between conditions is the corpus, never the queries.

  ## Signals measured per condition

    :top1        the absolute cosine of the best hit
    :gap         top1 − mean(top1..top5)                (list-local, no reference)
    :scaled      top1 − selfsim-median(corpus)          (corpus self-similarity)
    :ref         top1 / corpus-ref                      (corpus-ref = median
                 top-1 of ~200 SELF-TEXT probes of the corpus, the probe's own
                 piece EXCLUDED from its ranking — a query-independent measure
                 of what a typical in-corpus query scores on THIS corpus)

  The self-similarity and corpus-ref baselines are properties of the TARGET
  corpus alone: no evaluation query takes part in them.

  Scratch/output lives under target/bench/dokimasia/ (gitignored): the same
  dataset cache `scripts/dokimasia_beir.clj` fetches, and `floor.edn`. The
  dogfood cosmos (`target/kb-dogfood/cosmos.edn`) is READ ONLY — it is loaded,
  never saved, and its vectors are recomputed in memory.

  Usage:
    clojure -J-Xmx4g -M -e \"(load-file \\\"scripts/dokimasia_floor.clj\\\") \\
      ((resolve 'dokimasia-floor/-main) \\\"--models\\\" \\\"bundled\\\")\"

  Flags: --models bundled,mxbai,ollama  --datasets scifact,nfcorpus
         --data-root DIR  --dogfood PATH  --probes N  --selfsim-pairs N
         --max-queries N  --out PATH  --floors a,b,...
  The EDN is re-written after EVERY model finishes, so a later model failing
  cannot lose the earlier one's rows."
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [knowledgebase.anagnosis :as an]
            [knowledgebase.cosmos :as c]
            [knowledgebase.dokimasia :as dk]
            [knowledgebase.embedding :as emb]
            [knowledgebase.noema :as noema]
            [knowledgebase.store :as store]
            [knowledgebase.store.edn :as edn-store]
            [knowledgebase.transport.noema-client :as nc]
            [knowledgebase.transport.ort :as ort]
            [knowledgebase.zetesis :as z])
  (:import (java.io File)
           (java.net HttpURLConnection URL)
           (java.nio.file Files)
           (java.security MessageDigest)
           (java.util.zip ZipInputStream)))

(def ^:private root "target/bench/dokimasia")

;; --- datasets (the same zips/sha256 as scripts/dokimasia_beir.clj) --------------

(def datasets
  {"scifact"  {:url     "https://public.ukp.informatik.tu-darmstadt.de/thakur/BEIR/datasets/scifact.zip"
               :sha256  "536e14446a0ba56ed1398ab1055f39fe852686ecad24a6306c80c490fa8e0165"
               :license "ODC-By 1.0 (S2ORC abstracts; SciFact claims CC BY 4.0; BEIR redistribution tagged CC BY-SA 4.0)"}
   "nfcorpus" {:url     "https://public.ukp.informatik.tu-darmstadt.de/thakur/BEIR/datasets/nfcorpus.zip"
               :sha256  "efe5be03f8c5b86a5870102d0599d227c8c6e2484328e68c6522560385671b0b"
               :license "academic use only (NFCorpus / StatNLP Heidelberg terms; BEIR redistribution tagged CC BY-SA 4.0)"}})

(defn- sha256-hex ^String [^bytes bs]
  (let [d (.digest (MessageDigest/getInstance "SHA-256") bs)]
    (apply str (map #(format "%02x" (bit-and (int %) 0xff)) d))))

(defn- download! [^String url ^File dest]
  (println (str "  downloading " url))
  (let [conn (doto ^HttpURLConnection (.openConnection (URL. url))
               (.setRequestProperty "User-Agent" "knowledgebase-dokimasia/1.0")
               (.setInstanceFollowRedirects true))
        code (.getResponseCode conn)]
    (when-not (= 200 code)
      (throw (ex-info "dataset download failed" {:url url :status code})))
    (with-open [in (.getInputStream conn) out (io/output-stream dest)]
      (io/copy in out))
    (sha256-hex (Files/readAllBytes (.toPath dest)))))

(defn- unzip! [^File zip ^File dest]
  (.mkdirs dest)
  (with-open [zin (ZipInputStream. (io/input-stream zip))]
    (loop []
      (when-some [e (.getNextEntry zin)]
        (let [f (io/file dest (.getName e))]
          (if (.isDirectory e)
            (.mkdirs f)
            (do (.mkdirs (.getParentFile f))
                (with-open [out (io/output-stream f)]
                  (let [buf (byte-array 8192)]
                    (loop []
                      (let [n (.read zin buf)]
                        (when (pos? n)
                          (.write out buf 0 n)
                          (recur)))))))))
        (.closeEntry zin)
        (recur)))))

(defn- dataset-files
  "The BEIR triple for `name`, fetching + extracting under `data-root` when the
  extraction is absent. Verifies the zip sha256 exactly as the harness does."
  [data-root name {:keys [url sha256]}]
  (let [zip (io/file root "raw" (str name ".zip"))
        dir (io/file data-root name)
        f   (fn [p] (io/file dir p))
        sub (fn [p] (let [a (f (str name "/" p))] (if (.exists a) a (f p))))]
    (.mkdirs (.getParentFile zip))
    (when-not (.exists zip)
      (let [actual (download! url zip)]
        (when (not= actual sha256)
          (throw (ex-info "dataset sha256 mismatch" {:dataset name :expected sha256 :actual actual})))))
    (let [sha (sha256-hex (Files/readAllBytes (.toPath zip)))]
      (when (not= sha sha256)
        (throw (ex-info "cached dataset sha256 mismatch" {:dataset name :expected sha256 :actual sha}))))
    (when-not (.exists (sub "corpus.jsonl")) (unzip! zip dir))
    {:dir dir :sha256 sha256
     :corpus  (sub "corpus.jsonl")
     :queries (sub "queries.jsonl")
     :qrels   (sub "qrels/test.tsv")}))

;; --- corpora: pieces + their vectors -------------------------------------------

(def ^:private embed-chunk 16)

(defn- doc-text
  "The searchable text of one BEIR entry: title then body, one newline apart
  (the harness's rule, so the ingest is the same one the baseline used)."
  [title text]
  (let [t (str/trim (str title))
        b (str/trim (str text))]
    (cond
      (and (seq t) (seq b)) (str t "\n" b)
      (seq b) b
      (seq t) t
      :else nil)))

(defn- ingest-corpus
  "One ANAGNOSIS ingest per corpus entry -> the kosmos."
  [dataset cfg corpus]
  (let [t0 (System/nanoTime)]
    (loop [entries (sort-by key corpus), k c/empty-cosmos, n 0, skipped 0]
      (if (empty? entries)
        {:kosmos k :docs n :skipped skipped
         :ingest-ms (/ (- (System/nanoTime) t0) 1e6)}
        (let [[id {:keys [title text]}] (first entries)
              dt (doc-text title text)]
          (if (nil? dt)
            (recur (rest entries) k n (inc skipped))
            (let [r (an/ingest k {:text     dt
                                  :format   :text
                                  :title    (str "beir " dataset " " id)
                                  :demiourgos "beir"
                                  :uri      (:url cfg)
                                  :license  (:license cfg)
                                  :extractor {:tool "dokimasia-floor" :dataset dataset}})]
              (when (not= :ok (:status r))
                (throw (ex-info "anagnosis ingest failed" {:id id :cause (:cause r)})))
              (recur (rest entries) (:kosmos r) (inc n) skipped))))))))

(defn- embed-texts
  "Batched embedding of {topos text} through `backend`, in deterministic topos
  order. Blank texts are not embedded (the surface skips them too)."
  [backend texts]
  (let [entries (vec (sort-by key (remove (comp str/blank? val) texts)))
        pid     (first (sort (keys (emb/models backend))))]
    (loop [i 0, acc (transient {})]
      (if (>= i (count entries))
        (persistent! acc)
        (let [chunk (subvec entries i (min (count entries) (+ i embed-chunk)))
              vs    (emb/embed backend pid (mapv val chunk))]
          (recur (+ i embed-chunk)
                 (reduce (fn [a [e v]] (assoc! a (key e) v)) acc (map vector chunk vs))))))))

(defn- corpus-index
  "The surface's search universe for one kosmos: non-blank `piece-text` over
  every piece, embedded, plus `noema`'s index (precomputed norms)."
  [backend label kosmos]
  (let [texts (into {} (map (fn [[t p]] [t (z/piece-text p)])) (:hyle kosmos))
        t0    (System/nanoTime)
        vs    (embed-texts backend texts)
        ms    (/ (- (System/nanoTime) t0) 1e6)]
    (println (format "    %-9s %5d pieces · %5d embedded · %.1f s (%.2f ms/piece)"
                     label (count texts) (count vs) (/ ms 1000.0) (/ ms (max 1 (count vs)))))
    {:label   label
     :texts   texts
     :vectors vs
     :index   (noema/embed-index vs)}))

(defn- hit-scores
  "The ranked scores of one query against one corpus index, best first."
  [corpus qvec depth]
  (mapv :score (noema/neighbors (:index corpus) qvec {:limit depth})))

(defn- selfsim
  "The corpus's OWN similarity scale: cosines of `n-pairs` deterministic random
  DISTINCT piece pairs (topos-ordered sample, so a re-run reproduces it).
  Query-independent: no evaluation query takes part."
  [corpus n-pairs]
  (let [ts   (vec (sort (keys (:vectors corpus))))
        n    (count ts)
        step (max 1 (quot n (max 1 (min n-pairs 512))))]
    (->> (range 0 n step)
         (take n-pairs)
         (map (fn [i]
                (let [a (nth ts i)
                      b (nth ts (mod (+ i (max 1 (quot n 2))) n))]
                  (when (not= a b)
                    (noema/similarity (get (:vectors corpus) a)
                                      (get (:vectors corpus) b))))))
         (remove nil?)
         vec)))

(defn- self-text-probes
  "The corpus's typical in-corpus TOP-1, measured without any evaluation query:
  ~`n` deterministic pieces have their OWN text used as the query, the probe's
  own piece EXCLUDED from the ranking (otherwise every probe would top out at
  cosine 1.0 against itself). Returns {:top1 [scores] :ref double}."
  [corpus n]
  (let [ts   (vec (sort (keys (:texts corpus))))
        ts   (vec (remove #(str/blank? (get (:texts corpus) %)) ts))
        m    (count ts)
        step (max 1 (quot m (max 1 (min n 512))))]
    (->> (range 0 m step)
         (take n)
         (map (fn [i]
                (let [t  (nth ts i)
                      v  (get (:vectors corpus) t)
                      hs (noema/neighbors (:index corpus) v {:limit 2})
                      hs (remove #(= (:topos %) t) hs)]
                  (:score (first hs)))))
         (remove nil?)
         vec)))

;; --- queries ---------------------------------------------------------------------

(defn- judged-queries
  "The corpus's own ANSWERABLE query set: every qrel query with at least one
  positive judgment that also has query text."
  [queries qrels]
  (into {}
        (for [[qid rels] (sort-by key qrels)
              :when (and (contains? queries qid)
                         (some #(pos? (long (val %))) rels))]
          [qid (:text (get queries qid))])))

(defn- score-queries
  "Run each query string against one corpus. Returns [{:qid :top1 :top5 :gap
  :scaled :ref} ...] with the corpus-derived references filled in. Prints ONE
  surface-equivalence check per corpus: the first query's top-5 is recomputed
  through `noema/search-semantic` — the exact function `kb_search mode=semantic`
  calls — and compared with this driver's own ranking."
  [corpus backend queries corpus-ref selfsim-median]
  (let [pid    (first (sort (keys (emb/models backend))))
        qvecs (into {}
                    (map (fn [[qid text]]
                           [qid (first (emb/embed backend pid [text]))]))
                    queries)
        rows
        (vec
         (for [[qid text] (sort-by key queries)]
           (let [hs  (hit-scores corpus (get qvecs qid) 5)
                 t1  (double (or (first hs) 0.0))
                 t5  (if (seq hs) (/ (reduce + 0.0 hs) (count hs)) 0.0)]
             {:qid    qid
              :top1   t1
              :top5   (mapv double hs)
              :gap    (- t1 t5)
              :scaled (- t1 (double (or selfsim-median 0.0)))
              :ref    (if (and corpus-ref (pos? (double corpus-ref)))
                        (/ t1 (double corpus-ref))
                        nil)})))
        q0    (first (sort-by key queries))]
    (when q0
      (let [direct (mapv double (hit-scores corpus (get qvecs (key q0)) 5))
            via    (mapv double (map :score (noema/search-semantic
                                             (:texts corpus) (:vectors corpus)
                                             (get qvecs (key q0)) {:limit 5})))
            same?  (and (= direct via) (= direct (:top5 (first rows))))]
        (println (format "    %-9s surface check (%s): %s top5=%s"
                         (:label corpus) (key q0)
                         (if same? "IDENTICAL to noema/search-semantic" "MISMATCH")
                         (str/join "," (map #(format "%.4f" (double %)) direct))))))
    rows))

;; --- models ----------------------------------------------------------------------

(defn- bundled-backend []
  (or (ort/default-backend)
      (throw (ex-info "no bundled ONNX model directory (run scripts/kb_embed_provision.clj)"
                      {:env "KB_EMBED_ONNX_MODEL_DIR"}))))

(defn- mxbai-backend []
  (let [dir (io/file (ort/cache-root) "mxbai-embed-xsmall-v1-int8")]
    (when-not (.isDirectory dir)
      (throw (ex-info "mxbai-embed-xsmall-v1-int8 not provisioned" {:dir (str dir)})))
    (ort/onnx-backend {:model-dir (.getPath dir)})))

(defn- ollama-backend
  "The Ollama backend when the daemon answers, else nil (with the reason printed
  by the caller). Never throws: an absent Ollama is not a failure of the study."
  []
  (try (nc/default-backend) (catch Exception _ nil)))

(defn- model-backend [kind]
  (case kind
    "bundled" (bundled-backend)
    "mxbai"   (mxbai-backend)
    "ollama"  (let [b (ollama-backend)]
                (when-not b (throw (ex-info "Ollama backend unavailable" {})))
                b)
    (throw (ex-info (str "unknown model kind: " kind) {:kind kind}))))

;; --- reporting --------------------------------------------------------------------

(defn- fmt [x] (if (number? x) (format "%.4f" (double x)) "n/a"))

(defn- sweep-table
  "The candidate-floor table for one (answerable, unanswerable) pair, with the
  cost of two stated weightings. `w` = how many miss-unanswerable units one
  false-alarm unit is worth: cost = FArate + w·(1 − recall)."
  [a u floors]
  (dk/floor-sweep a u floors))

(defn- best-row [rows]
  (fn [w] (dk/min-cost-floor rows (fn [r] (+ (:answerable-flagged-rate r)
                                             (* w (- 1.0 (:unanswerable-flagged-rate r))))))))

(defn- print-sweep [title a u floors]
  (let [rows (sweep-table a u floors)]
    (println (str "\n  " title "   (n_answerable " (count a) ", n_unanswerable " (count u) ")"))
    (println "    floor  FA-flagged  FA-rate   U-flagged  U-rate(recall)  precision   f1")
    (doseq [r rows]
      (println (format "    %5.3f  %10d  %8.4f  %9d  %13.4f  %9.4f  %5.3f"
                       (:floor r) (:answerable-flagged r) (:answerable-flagged-rate r)
                       (:unanswerable-flagged r) (:unanswerable-flagged-rate r)
                       (:flag-precision r) (:flag-f1 r))))
    (let [bw (best-row rows)]
      (println "    min-cost floor (cost = FArate + w·miss):")
      (doseq [w [0.25 0.5 1.0 2.0 4.0]]
        (let [r (bw w)]
          (println (format "      w=%.2f -> floor %.3f  (FA %.4f, recall %.4f)"
                           w (:floor r) (:answerable-flagged-rate r) (:unanswerable-flagged-rate r))))))
    (let [f1 (dk/min-cost-floor rows (fn [r] (- (:flag-f1 r))))]
      (println (format "    max-F1 floor: %.3f (f1 %.4f, FA %.4f, recall %.4f)"
                       (:floor f1) (:flag-f1 f1) (:answerable-flagged-rate f1)
                       (:unanswerable-flagged-rate f1))))
    rows))

(defn- print-signals [title a u]
  (println (str "\n  " title))
  (println (format "    top1   AUC %.4f   (answerable median %.4f, unanswerable median %.4f)"
                   (dk/separation (map :top1 a) (map :top1 u))
                   (dk/quantile (map :top1 a) 0.5) (dk/quantile (map :top1 u) 0.5)))
  (doseq [[k f] [["gap" :gap] ["scaled" :scaled] ["ref" :ref]]]
    (let [as (keep f a) us (keep f u)]
      (println (format "    %-6s AUC %.4f   (answerable median %.4f, unanswerable median %.4f)"
                       k (dk/separation as us)
                       (dk/quantile as 0.5) (dk/quantile us 0.5)))))
  (println "    signal summary (min / q05 / q25 / median / mean / q75 / q95 / max)")
  (doseq [[k f] [["A top1" :top1] ["U top1" :top1] ["A gap" :gap] ["U gap" :gap]
                 ["A scaled" :scaled] ["U scaled" :scaled] ["A ref" :ref] ["U ref" :ref]]]
    (let [s (dk/score-summary (keep f (if (str/starts-with? k "A ") a u)))]
      (println (format "      %-9s %.4f %.4f %.4f %.4f %.4f %.4f %.4f %.4f"
                       k (:min s) (:q05 s) (:q25 s) (:median s) (:mean s) (:q75 s) (:q95 s) (:max s))))))

;; --- CLI --------------------------------------------------------------------------

(defn- parse-flags [args]
  (loop [args (vec args)
         cfg  {:models   ["bundled" "ollama"]
               :datasets ["scifact" "nfcorpus"]
               :data-root (str root "/data")
               :dogfood  "target/kb-dogfood/cosmos.edn"
               :probes   200
               :selfsim-pairs 512
               :out      (str root "/floor.edn")
               :floors   (map #(/ (double %) 100.0) (range 30 96 2))}]
    (if (empty? args)
      cfg
      (let [[k v & more] args]
        (recur (vec more)
               (case k
                 "--models"        (assoc cfg :models (str/split v #","))
                 "--datasets"      (assoc cfg :datasets (str/split v #","))
                 "--data-root"     (assoc cfg :data-root v)
                 "--dogfood"       (assoc cfg :dogfood v)
                 "--probes"        (assoc cfg :probes (parse-long v))
                 "--max-queries"   (assoc cfg :max-queries (parse-long v))
                 "--selfsim-pairs" (assoc cfg :selfsim-pairs (parse-long v))
                 "--out"           (assoc cfg :out v)
                 "--floors"        (assoc cfg :floors (mapv #(Double/parseDouble %) (str/split v #",")))
                 (throw (ex-info (str "unknown flag: " k) {:flag k}))))))))

(defn- run-model [kind cfg]
  (println (str "\n================ model: " kind " ================"))
  (let [backend (try (model-backend kind)
                     (catch Exception e
                       (println (str "  SKIPPED — " (.getMessage e)))
                       nil))]
    (when backend
      (let [advertised (emb/models backend)
            pid        (first (sort (keys advertised)))
            capability (get advertised pid)]
        (println (str "  pinned id: " pid))
        (println (str "  capability: " (pr-str capability)))
        ;; corpora
        (println "\n  building corpora ...")
        (let [beir (into {}
                         (map (fn [ds]
                                (let [cfg-ds (get datasets ds)
                                      {:keys [dir sha256 corpus queries qrels]}
                                      (dataset-files (:data-root cfg) ds cfg-ds)
                                      corpus (dk/parse-corpus-jsonl (slurp corpus))
                                      queries (dk/parse-queries-jsonl (slurp queries))
                                      qrels (dk/parse-qrels-tsv (slurp qrels))]
                                  (println (format "    %-9s %d docs · %d queries · %d judged · sha256 %s"
                                                   ds (count corpus) (count queries) (count qrels)
                                                   (subs sha256 0 16)))
                                  [ds {:cfg cfg-ds
                                       :sha256 sha256
                                       :corpus corpus
                                       :queries queries
                                       :qrels qrels
                                       :judged (cond->> (judged-queries queries qrels)
                                                 (:max-queries cfg) (into {} (take (:max-queries cfg))))}])))
                         (:datasets cfg))
              dog (let [f (io/file (:dogfood cfg))]
                    (when-not (.exists f)
                      (throw (ex-info "dogfood cosmos missing" {:path (.getPath f)})))
                    (let [sha (sha256-hex (Files/readAllBytes (.toPath f)))]
                      ;; the corpus is being rewritten by other sessions, so the
                      ;; digest is part of the record: two model passes that
                      ;; disagree on it did NOT measure the same corpus.
                      (println (format "    dogfood    %s  sha256 %s"
                                       (.getPath f) (subs sha 0 16)))
                      (store/restore (edn-store/edn-store (.getPath f)))))
              corpora (reduce (fn [m [k c]] (assoc m k (corpus-index backend k c)))
                              {}
                              (concat
                               (map (fn [ds]
                                      (let [{:keys [corpus]} (get beir ds)
                                            {:keys [kosmos]} (ingest-corpus ds (:cfg (get beir ds)) corpus)]
                                        [ds kosmos]))
                                    (:datasets cfg))
                               [[:dogfood dog]]))
              refs (into {}
                         (map (fn [[k c]]
                                (let [ss (selfsim c (:selfsim-pairs cfg))
                                      probes (self-text-probes c (:probes cfg))]
                                  (println (format "    %-9s baseline: selfsim p50 %.4f (n %d) · corpus-ref (self-text probes) p50 %.4f (n %d)"
                                                   k (dk/quantile ss 0.5) (count ss)
                                                   (dk/quantile probes 0.5) (count probes)))
                                  [k {:selfsim ss
                                      :selfsim-p50 (dk/quantile ss 0.5)
                                      :ref-probes probes
                                      :ref (dk/quantile probes 0.5)}])))
                         corpora)
              ;; score every query set against every corpus
              scored
              (into {}
                    (for [[target corpus] corpora
                          [qds {:keys [judged]}] beir]
                      (let [t0 (System/nanoTime)
                            rows (score-queries corpus backend judged (:ref (get refs target))
                                                (:selfsim-p50 (get refs target)))
                            ms (/ (- (System/nanoTime) t0) 1e6)]
                        (println (format "    %-9s→%-9s %4d queries · %.1f s (%.1f ms/q)"
                                         qds target (count rows) (/ ms 1000.0) (/ ms (max 1 (count rows)))))
                        [[qds target] rows])))]
          ;; answerable = the query set against its OWN corpus
          (let [ans (into {}
                          (map (fn [ds] [ds (vec (get scored [ds ds]))]))
                          (:datasets cfg))
                unas (into {}
                           (for [[qds target] (keys scored)
                                 :when (not= qds target)]
                             [[qds target] (vec (get scored [qds target]))]))
                all-a (vec (mapcat val ans))
                all-u (vec (mapcat val unas))]
            ;; distributions
            (println "\n  --- top-1 distributions (the raw finding) ---")
            (doseq [[k rows] (sort-by str (concat ans unas))]
              (let [s (dk/score-summary (map :top1 rows))]
                (println (format "    %-22s n %3d  min %.4f  q05 %.4f  median %.4f  mean %.4f  q95 %.4f  max %.4f"
                                 (str k) (:n s) (:min s) (:q05 s) (:median s) (:mean s)
                                 (:q95 s) (:max s)))))
            ;; separation per unanswerable condition (+ pooled)
            (println "\n  --- separation (AUC of each signal; A vs the pooled answerable set) ---")
            (doseq [[k rows] (sort-by str unas)]
              (print-signals (str "A(pooled) vs U" (pr-str k)) all-a rows))
            (print-signals "A(pooled) vs U(pooled)" all-a all-u)
            ;; sweeps
            (println "\n  --- candidate-floor tables (answerable = POOLED scifact+nfcorpus) ---")
            (let [tables (into {}
                               (concat
                                (map (fn [[k rows]]
                                       [k (print-sweep (str "A(pooled) vs U" (pr-str k))
                                                       (map :top1 all-a) (map :top1 rows) (:floors cfg))])
                                     (sort-by str unas))
                                [[:pooled (print-sweep "A(pooled) vs U(pooled)"
                                                       (map :top1 all-a) (map :top1 all-u) (:floors cfg))]]))]
               {:model      kind
               :pinned-id  pid
               :capability capability
               :datasets   (into {}
                                 (map (fn [[ds m]]
                                        [ds {:sha256 (:sha256 m)
                                             :docs   (count (:corpus m))
                                             :judged (count (:judged m))
                                             :pieces (count (:texts (get corpora ds)))}]))
                                 beir)
               :dogfood    {:path (:dogfood cfg)
                            :pieces (count (:texts (get corpora :dogfood)))}
               :baselines  (into {}
                                 (map (fn [[k r]]
                                        [k {:n (count (:selfsim r))
                                            :selfsim-median (:selfsim-p50 r)
                                            :corpus-ref (:ref r)
                                            :corpus-ref-n (count (:ref-probes r))}]))
                                 refs)
               :conditions (into {}
                                 (map (fn [[k rows]]
                                        [k {:n (count rows)
                                            :top1 (dk/score-summary (map :top1 rows))
                                            :gap (dk/score-summary (map :gap rows))
                                            :rows rows}]))
                                 scored)
               :separation (into {}
                                 (concat
                                  (map (fn [[k rows]]
                                         [k {:top1 (dk/separation (map :top1 all-a) (map :top1 rows))
                                             :gap (dk/separation (map :gap all-a) (map :gap rows))
                                             :scaled (dk/separation (keep :scaled all-a) (keep :scaled rows))
                                             :ref (dk/separation (keep :ref all-a) (keep :ref rows))}])
                                       (sort-by str unas))
                                  [[:pooled {:top1 (dk/separation (map :top1 all-a) (map :top1 all-u))
                                             :gap (dk/separation (map :gap all-a) (map :gap all-u))
                                             :scaled (dk/separation (keep :scaled all-a) (keep :scaled all-u))
                                             :ref (dk/separation (keep :ref all-a) (keep :ref all-u))}]]))
               :floors     (:floors cfg)
               :tables     tables})))))))

(defn -main [& args]
  (let [cfg (parse-flags args)]
    (println "Dokimasia — CORPUS-FLOOR calibration (can a semantic score tell answerable from not?)")
    (println "=========================================================================================")
    (println (format "models=%s datasets=%s probes=%d floors=%s"
                     (str/join "," (:models cfg)) (str/join "," (:datasets cfg))
                     (:probes cfg) (str/join "," (map fmt (:floors cfg)))))
    (let [reports (loop [kinds (:models cfg)
                         acc   []]
                    (if (empty? kinds)
                      acc
                      (let [r (run-model (first kinds) cfg)
                            acc' (if r (conj acc r) acc)]
                        (.mkdirs (io/file root))
                        (spit (io/file (:out cfg)) (pr-str acc'))
                        (recur (rest kinds) acc'))))]
      (.mkdirs (io/file root))
      (spit (io/file (:out cfg)) (pr-str reports))
      (println (str "\nraw numbers written to " (:out cfg))))))
