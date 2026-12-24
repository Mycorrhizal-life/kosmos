(ns dokimasia-beir
  "Driver for the DOKIMASIA retrieval-quality harness (scripts/ is NOT on the
  classpath). This is where ALL the I/O lives: the pure metric/loader layer is
  `knowledgebase.dokimasia`, and the pure ingestion layer is
  `knowledgebase.anagnosis` — this script downloads a BEIR dataset, ingests its
  corpus through ANAGNOSIS (the ingest layer's first real-corpus exercise),
  runs the query set through the MCP surface (`mcp/handle-line`, exactly as
  `scripts/mcp_bench.clj` does), and scores the ranked topoi with Dokimasia.

  Usage:
    clojure -J-Xmx6g -M -e \"(load-file \\\"scripts/dokimasia_beir.clj\\\") \\
      ((resolve 'dokimasia-beir/-main) \\\"--datasets\\\" \\\"scifact,nfcorpus\\\")\"

  Flags: --datasets a,b  --modes lexical,semantic,hybrid  --depth 100
         --k 10  --docs N (cap the corpus, for a quick smoke run)
         --lexical and|or|bm25 (the lexical leg's scoring POLICY; default and,
           which reproduces the recorded baseline. or and bm25 are opt-in
           alternatives — see docs/research/retrieval-strategy-sketch.md)

  Scratch state lives under target/bench/dokimasia/ (gitignored): the zips,
  the extracted datasets, one EDN cosmos per dataset and its noema sidecar.
  Every run starts from a fresh cosmos unless KB_DOKIMASIA_KEEP=1.

  Semantic scoring binds `mcp/*ann-enabled*` FALSE: the linear path is EXACT
  (no approximate candidate discovery) and honours the requested depth, so a
  quality number is never an ANN artifact. All metrics are reported at k=10
  (the BEIR convention) and every query with no positive judgment is SKIPPED,
  not scored."
  (:require [cheshire.core :as json]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [knowledgebase.anagnosis :as an]
            [knowledgebase.cosmos :as c]
            [knowledgebase.dokimasia :as dk]
            [knowledgebase.mcp :as mcp]
            [knowledgebase.store :as store]
            [knowledgebase.store.edn :as edn-store])
  (:import (java.io File)
           (java.net HttpURLConnection URL)
           (java.nio.file Files)
           (java.security MessageDigest)
           (java.util.zip ZipInputStream)))

;; --- datasets -------------------------------------------------------------------

(def datasets
  "The BEIR sets this harness knows: canonical mirror URL, sha256 of the zip
  as downloaded on 2026-10-05, and the LICENCE of the corpus text.

  scifact  — corpus.jsonl holds S2ORC abstracts (ODC-By 1.0); the claims are
             CC BY 4.0 (allenai/scifact LICENSE.md). BEIR's own redistribution
             is tagged CC BY-SA 4.0 on HuggingFace.
  nfcorpus — 'free to use for academic purposes' (StatNLP Heidelberg terms);
             BEIR's redistribution is tagged CC BY-SA 4.0 on HuggingFace.
  Both are used here locally, unredistributed."
  {"scifact" {:url     "https://public.ukp.informatik.tu-darmstadt.de/thakur/BEIR/datasets/scifact.zip"
              :sha256  "536e14446a0ba56ed1398ab1055f39fe852686ecad24a6306c80c490fa8e0165"
              :license "ODC-By 1.0 (S2ORC abstracts; SciFact claims CC BY 4.0; BEIR redistribution tagged CC BY-SA 4.0)"}
   "nfcorpus" {:url     "https://public.ukp.informatik.tu-darmstadt.de/thakur/BEIR/datasets/nfcorpus.zip"
               :sha256  "efe5be03f8c5b86a5870102d0599d227c8c6e2484328e68c6522560385671b0b"
               :license "academic use only (NFCorpus / StatNLP Heidelberg terms; BEIR redistribution tagged CC BY-SA 4.0)"}})

(def ^:private root "target/bench/dokimasia")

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

(defn- ensure-dataset!
  "Returns {:dir :zip :sha256} for an extracted dataset, downloading and
  extracting when needed. Verifies the zip's sha256 against the recorded one."
  [name {:keys [url sha256]}]
  (let [zip  (io/file root "raw" (str name ".zip"))
        dir  (io/file root "data" name)
        file (fn [f] (io/file dir f))]
    (.mkdirs (.getParentFile zip))
    (when-not (.exists zip)
      (let [actual (download! url zip)]
        (when (not= actual sha256)
          (throw (ex-info "dataset sha256 mismatch"
                          {:dataset name :expected sha256 :actual actual})))))
    (let [sha (sha256-hex (Files/readAllBytes (.toPath zip)))]
      (when (not= sha sha256)
        (throw (ex-info "cached dataset sha256 mismatch"
                        {:dataset name :expected sha256 :actual sha})))
      (when-not (or (.exists (file (str name "/corpus.jsonl")))
                    (.exists (file "corpus.jsonl")))
        (unzip! zip dir))
      {:dir dir :zip zip :sha256 sha
       :corpus  (let [a (file (str name "/corpus.jsonl"))
                      b (file "corpus.jsonl")]
                  (if (.exists a) a b))
       :queries (let [a (file (str name "/queries.jsonl"))
                      b (file "queries.jsonl")]
                  (if (.exists a) a b))
       :qrels   (let [a (file (str name "/qrels/test.tsv"))
                      b (file "qrels/test.tsv")]
                  (if (.exists a) a b))})))

;; --- ingestion through ANAGNOSIS ------------------------------------------------

(defn- doc-text
  "The searchable text of one corpus entry: its title then its body, joined by
  a single newline so the plain-text adapter keeps them in one paragraph (a
  blank line would split it). nil when the entry is empty."
  [title text]
  (let [t (str/trim (str title))
        b (str/trim (str text))]
    (cond
      (and (seq t) (seq b)) (str t "\n" b)
      (seq b) b
      (seq t) t
      :else nil)))

(defn- ingest-corpus
  "One ANAGNOSIS ingest per corpus entry. Returns {:kosmos :topos->doc :docs
  :skipped :ingest-ms}. `topos->doc` maps a piece topos to the SET of corpus
  ids it belongs to (block topoi can in principle collide across identical
  entries; the document topos cannot)."
  [dataset cfg corpus]
  (let [t0 (System/nanoTime)]
    (loop [entries (seq corpus)
           k       c/empty-cosmos
           t->d    {}
           n       0
           skipped []]
      (if (empty? entries)
        {:kosmos k :topos->doc t->d :docs n :skipped skipped
         :ingest-ms (/ (- (System/nanoTime) t0) 1e6)}
        (let [[id {:keys [title text]}] (first entries)
              dt (doc-text title text)]
          (if (nil? dt)
            (recur (rest entries) k t->d n (conj skipped id))
            (let [r (an/ingest k {:text     dt
                                  :format   :text
                                  :title    (str "beir " dataset " " id)
                                  :demiourgos "beir"
                                  :uri      (:url cfg)
                                  :license  (:license cfg)
                                  ;; the source record's free-form slot: the
                                  ;; dataset name travels here (the URL carries
                                  ;; it too), so all entries share ONE
                                  ;; content-addressed source piece
                                  :extractor {:tool "dokimasia-beir" :dataset dataset}})]
              (if (not= :ok (:status r))
                (throw (ex-info "anagnosis ingest failed" {:id id :cause (:cause r)}))
                (let [k'     (:kosmos r)
                      dtopos (get-in r [:result :document-topos])
                      btopos (mapv :topos (get-in r [:result :blocks]))]
                  (recur (rest entries)
                         k'
                         (reduce (fn [m t]
                                   (if (contains? m t)
                                     (update m t conj id)
                                     (assoc m t #{id})))
                                 t->d
                                 (cons dtopos btopos))
                         (inc n)
                         skipped))))))))))

;; --- the MCP surface ------------------------------------------------------------

(defn- mcp-state
  "The state a REAL server boots from the saved cosmos — `mcp/build-state` over
  the scratch path, so the embedding registry, the pinned model id, the sidecar
  and the pin/negotiation rules are the ones a caller meets in production.

  This replaced a hand-built legacy `:noema` map (Ollama embedder, `nc/embed`)
  on 2026-10-19: since F2c1 the SESSION default is the bundled in-process ONNX
  backend, so the hand-built map measured a path no server runs and DEGRADED the
  semantic/hybrid legs whenever no Ollama happened to be listening. A quality
  number must be taken on the path the surface actually answers on."
  [cosmos-path]
  (mcp/build-state {:cosmos-path cosmos-path}))

(defn- mcp-call [ref tool args]
  (let [line (json/generate-string {"jsonrpc" "2.0" "id" 1 "method" "tools/call"
                                    "params" {"name" tool "arguments" args}})
        resp (json/parse-string (mcp/handle-line ref line) true)
        res  (:result resp)]
    (when (or (:error resp) (:isError res))
      (throw (ex-info (str "MCP call failed: " tool) {:resp (pr-str resp)})))
    (edn/read-string (get-in res [:content 0 :text]))))

(defn- fill-vectors!
  "Loop kb_embed until coverage converges; returns fill time and the coverage
  the tool reports (covered / total / skipped)."
  [ref]
  (loop [total-ms 0.0, filled 0]
    (let [t0  (System/nanoTime)
          r   (mcp-call ref "kb_embed" {"limit" 100000})
          dt  (/ (- (System/nanoTime) t0) 1e6)
          rem (long (or (:remaining r) 0))]
      (if (pos? rem)
        (recur (+ total-ms dt) (+ filled (long (or (:filled r) 0))))
        {:fill-ms       (+ total-ms dt)
         :filled        (+ filled (long (or (:filled r) 0)))
         :covered       (:covered r)
         :remaining     rem
         :skipped-count (:skipped-count r)}))))

(defn- hits-of
  "The ranked hits of one kb_search response, plus the honesty flags. ONE SHAPE
  PER MODE (2026-10-16): lexical is a bare hit vector; semantic/hybrid are
  `{:hits … }` with the flags as KEYS on that map (`:degraded`, `:cause`,
  `:indexing`, `:query-truncated`) — the shape never depends on coverage or on
  truncation, so this reader never has to guess."
  [raw]
  (cond
    (vector? raw) {:hits raw :degraded false :indexing nil}
    (map? raw)    {:hits (vec (or (:hits raw) [])) :degraded (boolean (:degraded raw))
                   :indexing (:indexing raw)}
    :else         {:hits [] :degraded false :indexing nil}))

(defn- run-queries
  "Runs every qrels query through kb_search in one mode. Returns
  {:run {qid [corpus-id ...]} :latencies [ms ...] :degraded? bool
   :indexing? bool :hits n}."
  [ref mode queries qrels topos->doc depth policy]
  (loop [qids (sort-by str (keys qrels))
         run  {}
         lat  []
         degraded? false
         indexing? false
         hit-count 0]
    (if (empty? qids)
      {:run run :latencies lat :degraded? degraded? :indexing? indexing? :hits hit-count}
      (let [qid (first qids)
            q   (get queries qid)]
        (when (nil? q)
          (throw (ex-info "qrels query missing from queries.jsonl" {:dataset-qid qid})))
        (let [t0  (System/nanoTime)
              raw (mcp-call ref "kb_search" (cond-> {"query" (:text q) "mode" mode "limit" depth}
                                              policy (assoc "lexical_policy" policy)))
              ms  (/ (- (System/nanoTime) t0) 1e6)
              parsed (hits-of raw)
              hs (:hits parsed)
              ranking (->> hs
                           (keep :topos)
                           (mapcat #(get topos->doc %))
                           distinct
                           vec)]
          (recur (rest qids)
                 (assoc run qid ranking)
                 (conj lat ms)
                 (or degraded? (:degraded parsed))
                 (or indexing? (some? (:indexing parsed)))
                 (+ hit-count (count hs))))))))

;; --- reporting ------------------------------------------------------------------

(defn- fmt-pct [x] (if (number? x) (format "%.4f" (double x)) "n/a"))

(defn- mode-row [dataset mode scored metrics]
  (format "  %-9s %-9s n=%3d skip=%2d  nDCG@10 %s  recall@10 %s  MRR@10 %s  prec@10 %s  %7.1f ms/q  %s%s"
          dataset mode scored
          (count (get-in metrics [:metrics :skipped]))
          (fmt-pct (get-in metrics [:metrics :mean "ndcg@10"]))
          (fmt-pct (get-in metrics [:metrics :mean "recall@10"]))
          (fmt-pct (get-in metrics [:metrics :mean "mrr@10"]))
          (fmt-pct (get-in metrics [:metrics :mean "precision@10"]))
          (:mean-ms metrics)
          (if (:degraded? metrics) "DEGRADED " "")
          (if (:indexing? metrics) "INDEXING" "")))

(defn- run-mode [ref dataset mode queries qrels topos->doc depth k policy]
  (println (str "    " mode " ..."))
  (let [{:keys [run latencies degraded? indexing? hits]} (run-queries ref mode queries qrels topos->doc depth policy)
        metrics (dk/evaluate qrels run {:ks [k]})
        mean-ms (if (seq latencies) (/ (reduce + latencies) (count latencies)) nil)]
    {:mode        mode
     :queries     (count latencies)
     :hits-total  hits
     :mean-ms     mean-ms
     :degraded?   degraded?
     :indexing?   indexing?
     :metrics     metrics}))

(defn- run-dataset [dataset {:keys [modes depth k docs lexical]}]
  (let [cfg (get datasets dataset)]
    (when-not cfg (throw (ex-info "unknown dataset" {:dataset dataset})))
    (println (str "\n==== dataset: " dataset " ===="))
    (let [{:keys [dir corpus queries qrels sha256]} (ensure-dataset! dataset cfg)
          corpus  (dk/parse-corpus-jsonl (slurp corpus))
          queries (dk/parse-queries-jsonl (slurp queries))
          qrels   (dk/parse-qrels-tsv (slurp qrels))
          corpus  (if docs
                    (into {} (take docs (sort-by (comp str key) corpus)))
                    corpus)
          ;; the evaluation universe: qrels queries that have query text
          qrels   (into {} (filter #(contains? queries (key %))) qrels)
          scratch (io/file root dataset)
          cpath   (io/file scratch "cosmos.edn")]
      (when-not (= "1" (System/getenv "KB_DOKIMASIA_KEEP"))
        (doseq [^File f (reverse (file-seq scratch))] (.delete f)))
      (.mkdirs scratch)
      (println (format "  corpus %d docs · %d queries · %d judged queries · sha256 %s"
                       (count corpus) (count queries) (count qrels) sha256))
      (println (str "  url: " (:url cfg)))
      (println (str "  licence: " (:license cfg)))
      (let [{:keys [kosmos topos->doc docs skipped ingest-ms]} (ingest-corpus dataset (assoc cfg :sha256 sha256) corpus)
            n-skipped (count skipped)
            _ (store/verify-cosmos! kosmos)
            _ (store/save! (edn-store/edn-store (.getPath cpath)) kosmos)
            n-hyle (count (:hyle kosmos))]
        (println (format "  ingested %d docs (skipped %d empty) -> %d hyle in %.1f s (%.2f ms/doc); verified + saved %s"
                         docs n-skipped n-hyle (/ ingest-ms 1000.0) (/ ingest-ms (max 1 docs))
                         (.getPath cpath)))
        (let [ref (atom (mcp-state (.getPath cpath)))]
          (binding [mcp/*ann-enabled* false]
            (let [{:keys [fill-ms filled covered remaining skipped-count]} (fill-vectors! ref)]
              (println (format "  vector fill: %.1f s (%.2f ms/piece, %d filled); coverage %s/%s; skipped %s; remaining %d"
                               (/ fill-ms 1000.0) (/ fill-ms (max 1 n-hyle)) filled
                               covered (+ (or covered 0) (or remaining 0)) skipped-count remaining))
              (let [results (mapv #(run-mode ref dataset % queries qrels topos->doc depth k lexical) modes)]
                (println (str "\n  " dataset " — retrieval quality (k=" k ")"))
                (doseq [r results] (println (mode-row dataset (:mode r) (:scored (:metrics r)) r)))
                {:dataset      dataset
                 :url          (:url cfg)
                 :sha256       sha256
                 :license      (:license cfg)
                 :docs         docs
                 :docs-skipped n-skipped
                 :hyle         n-hyle
                 :judged-queries (count qrels)
                 :ingest-ms    ingest-ms
                 :fill-ms      fill-ms
                 :coverage     {:covered covered :remaining remaining
                                :skipped skipped-count}
                 :modes        (into {} (map (fn [r] [(:mode r) r])) results)}))))))))

;; --- CLI ------------------------------------------------------------------------

(defn- parse-flags [args]
  (loop [args (vec args)
         cfg  {:datasets ["scifact" "nfcorpus"]
               :modes    ["lexical" "semantic" "hybrid"]
               :depth    100
               :k        10
               :docs     nil
               ;; the LEXICAL leg's scoring policy (2026-10-16): :and is the
               ;; default and reproduces the recorded baseline; :or and :bm25 are
               ;; the OPT-IN alternatives the retrieval-policy decision needs
               ;; measured (docs/research/retrieval-strategy-sketch.md).
               :lexical  "and"}]
    (if (empty? args)
      cfg
      (let [[k v & more] args]
        (recur (vec more)
               (case k
                 "--datasets" (assoc cfg :datasets (str/split v #","))
                 "--modes"    (assoc cfg :modes (str/split v #","))
                 "--depth"    (assoc cfg :depth (parse-long v))
                 "--k"        (assoc cfg :k (parse-long v))
                 "--docs"     (assoc cfg :docs (parse-long v))
                 "--lexical"  (assoc cfg :lexical v)
                 (throw (ex-info (str "unknown flag: " k) {:flag k}))))))))

(defn -main [& args]
  (let [cfg (parse-flags args)]
    (println "Dokimasia — BEIR retrieval-quality baseline over the ANAGNOSIS ingest + MCP read path")
    (println "=========================================================================================")
    (println (format "datasets=%s modes=%s depth=%d k=%d docs=%s lexical-policy=%s"
                     (str/join "," (:datasets cfg)) (str/join "," (:modes cfg))
                     (:depth cfg) (:k cfg) (or (:docs cfg) "all") (:lexical cfg)))
    (let [reports (mapv #(run-dataset % cfg) (:datasets cfg))]
      (.mkdirs (io/file root))
      (spit (io/file root "report.edn") (pr-str reports))
      (println (str "\nreport written to " root "/report.edn")))))
