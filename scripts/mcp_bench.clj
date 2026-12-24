(ns mcp-bench
  "Benchmark of the MCP surface against a realistic Wikipedia-derived corpus.

   Corpus: en.wikipedia articles (plaintext, cached under target/bench/corpus;
   grow with scripts/fetch_corpus.clj). Each article becomes a syntagma; every
   paragraph a piece of hyle; mention-derived cross-references become syndesmoi;
   an 'Outline' anthology participates (methexis) in every article lead; every
   19th paragraph carries a divergent ekdosis authored by a pseudo-editor.
   Replication tiers duplicate the corpus k times (replica payloads tagged
   unique): scaled tiers measure structure at scale with realistic per-piece
   sizes, not fresh information.

   Sections measured per tier:
     WRITE    ingest · save!/restore/+1-write across THREE Apeiron backends
              (EDN file, SQL/SQLite, Apothiki blocks) through one protocol
     READ     all structural kb_* tools over live MCP streamable-HTTP loopback,
              full-universe crawl, stdio framing comparison
     SEMANTIC the apples-to-apples agent-memory shape: COLD = embed every piece
              + sidecar persist (what Mem0/Zep-class systems pay per stored
              memory), WARM = kb_search lexical|semantic|hybrid + kb_similar,
              query embedding included, honestly
     CONCUR   parallel mixed-read clients while the served cosmos hot-swaps

   Run from repo root (heap headroom for 768-dim vector caches):
     clojure -M -J-Xmx6g -e \"(load-file \\\"scripts/mcp_bench.clj\\\") ((resolve 'mcp-bench/-main))\""
  (:require [cheshire.core :as json]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [knowledgebase.cosmos :as c]
            [knowledgebase.dispatch :as d]
            [knowledgebase.mcp :as mcp]
            [knowledgebase.store :as store]
            [knowledgebase.store.apothiki :as apothiki]
            [knowledgebase.store.edn :as edn-store]
            [knowledgebase.store.sql :as sql]
            [knowledgebase.syntagma :as sy]
            ;; the canonical identity recipe is registered by each datatype's
            ;; OWN defmethod, so every built-in datatype namespace must be
            ;; loaded here (exactly as demiourgia does) or an unloaded kind
            ;; falls back to :default and the script derives stale addresses.
            [knowledgebase.span]
            [knowledgebase.types.adoption]
            [knowledgebase.types.url]
            [knowledgebase.transport.http :as transport]
            [knowledgebase.transport.noema-client :as nc])
  (:import (java.io File)
           (java.net HttpURLConnection URL)))

;; --- corpus -------------------------------------------------------------------

(def ^:private corpus-dir "target/bench/corpus")

(def ^:private editors
  ["anna" "bruno" "chiara" "dario" "elena" "fabio" "giulia" "marco"])

(defn- paragraphs
  "Encyclopedic prose paragraphs from a plaintext extract."
  [text]
  (->> (str/split text #"\n\s*\n")
       (map #(str/replace % #"\s+" " "))
       (mapv str/trim)
       (remove #(str/starts-with? % "=="))
       (remove str/blank?)
       (filter #(>= (count %) 120))))

(defn- load-articles []
  (into (sorted-map)
        (for [^File f (.listFiles (io/file corpus-dir))
              :when (.endsWith (.getName f) ".txt")
              :let [title (-> (.getName f) (str/replace #"_" " ") (str/replace #".txt" ""))
                    paras (paragraphs (slurp f))]
              :when (seq paras)]
          [title paras])))

;; --- universe construction ------------------------------------------------------

(defn- piece-topos
  "Canonical piece address, delegated to knowledgebase.dispatch/topos-of so
  this script cannot drift from the core recipe. Every piece this script
  builds is a cosmos-independent kind (:payload via the :default recipe;
  :syntagma and :methexis likewise ignore the cosmos), so an empty cosmos is
  passed. A :span (or any cosmos-dependent kind) CANNOT be addressed here:
  its recipe reads its source from a real cosmos — do not pass one to this
  helper."
  [piece]
  (d/topos-of {} piece))

(defn- para-piece
  "One paragraph as hyle; authors rotate across pseudo-editors so provenance
  queries have realistic spread. `rep` tags replicas for uniqueness."
  [text rep]
  (let [author  (nth editors (mod (hash text) (count editors)))
        payload (if (zero? rep) text (str text "\n[replica " rep "]"))
        piece   {:kind :payload :payload payload :demiourgos {:name author}}]
    {:topos (piece-topos piece) :piece piece}))

(defn- rep-plan
  "Everything one replica contributes, computed before touching the cosmos:
  entries, ordered paragraph topoi per title, leads, texts, fork targets."
  [articles titles rep]
  (let [pieces     (for [title titles
                         [i text] (map-indexed vector (articles title))]
                     (assoc (para-piece text rep) :title title :i i))
        entries    (mapv (fn [{:keys [topos piece]}] [topos piece]) pieces)
        para-topoi (into {}
                         (map (fn [t]
                                [t (mapv :topos (filter #(= t (:title %)) pieces))]))
                         titles)
        leads      (into {} (map (fn [t] [t (first (get para-topoi t))]) titles))
        texts      (into {} (map (fn [t]
                                   [t (str/lower-case (str/join "\n" (articles t)))])
                                 titles))
        forks      (->> pieces (filter #(zero? (mod (:i %) 19))) (mapv :topos))]
    {:entries entries :para-topoi para-topoi :leads leads :texts texts :forks forks}))

(defn- build-cosmos
  "`reps` copies of the real corpus merged into one cosmos. Returns
  {:cosmos k :sample-fork topos :titles [...]}."
  [reps]
  (let [articles (load-articles)
        titles   (vec (keys articles))]
    (loop [[rep & more] (range reps), k c/empty-cosmos, sample-fork nil, sample-lead nil]
      (if (nil? rep)
        {:cosmos k :sample-fork sample-fork :sample-lead sample-lead :titles titles}
        (let [plan   (rep-plan articles titles rep)
              suffix (if (zero? rep) "" (str " ⟨r" rep "⟩"))

              ;; 1) hyle: batch admission
              k1 (c/admit-all k (:entries plan))

              ;; 2) ekdoseis: divergent alternatives under every 19th paragraph
              k2 (reduce (fn [acc ptopos]
                           (let [text (:payload (:piece (c/hyle-at acc ptopos)))
                                 ap   {:kind :payload
                                       :payload (str text "\n[alternate reading]")
                                       :demiourgos {:name "editor-x"}}
                                 at   (piece-topos ap)]
                             (c/fork acc ptopos at ap)))
                         k1 (:forks plan))

              ;; 3) syndesmoi: article A mentions article B -> A-lead -> B-lead
              ;; word-boundary mention matching (Tier-2 corpus-quality fix):
              ;; raw includes? made "cern" ⊂ "concern" and every short title
              ;; a super-hub; boundaries + a 4-char floor keep edges honest
              lower-titles (zipmap titles (map str/lower-case titles))
              mention? (fn [text title]
                         (and (>= (count title) 4)
                              (boolean (re-find (re-pattern (str "(?i)(?<![a-z0-9])"
                                                                 (java.util.regex.Pattern/quote title)
                                                                 "(?![a-z0-9])"))
                                                text))))
              k3 (reduce (fn [acc a]
                           (reduce (fn [acc' b]
                                     (if (and (not= a b)
                                              (mention? (get-in plan [:texts a])
                                                        (lower-titles b)))
                                       (c/link acc' (get-in plan [:leads a])
                                               (get-in plan [:leads b]))
                                       acc'))
                                   acc titles))
                         k2 titles)

              ;; 4) syntagmata: one document per article
              k4 (reduce (fn [acc title]
                           (sy/compose acc (str title suffix) "wikipedia"
                                       (vec (get-in plan [:para-topoi title]))))
                         k3 titles)

              ;; 5) methexis anthology participating in every lead
              k5 (as-> k4 acc
                   (reduce (fn [acc t] (c/methexis acc (get-in plan [:leads t]))) acc titles)
                   (sy/compose acc (str "Outline" suffix) "wikipedia"
                               (mapv #(c/methexis-topos (get-in plan [:leads %])) titles)))]
          (recur more k5
                 (or sample-fork (first (:forks plan)))
                 (or sample-lead (get-in plan [:leads (first titles)]))))))))

;; --- timing helpers --------------------------------------------------------------

(defn- timed-once-ms ^double [f]
  (let [t0 (System/nanoTime)] (f) (/ (- (System/nanoTime) t0) 1e6)))

(defn- percentile-ms ^double [samples-nanos p]
  (let [s   (sort samples-nanos)
        idx (max 0 (min (dec (count s)) (dec (long (Math/ceil (* (/ p 100) (count s)))))))]
    (/ (nth s idx) 1e6)))

(defn- stats [samples-nanos]
  (let [n (count samples-nanos)]
    {:p50 (percentile-ms samples-nanos 50)
     :p95 (percentile-ms samples-nanos 95)
     :p99 (percentile-ms samples-nanos 99)
     :mean (/ (reduce + samples-nanos) n 1e6)}))

;; --- MCP clients ------------------------------------------------------------------

(defn- http-post-json [url msg]
  ;; NOTE: no .disconnect() - killing the socket every call would defeat
  ;; keep-alive and measure TCP setup stalls (~40ms delayed-ACK), not the
  ;; transport. Real MCP hosts hold the connection open.
  (let [conn  (doto ^HttpURLConnection (.openConnection (URL. url))
                (.setRequestMethod "POST")
                (.setDoOutput true)
                (.setRequestProperty "Content-Type" "application/json"))
        bytes (.getBytes (json/generate-string msg) "UTF-8")]
    (.setFixedLengthStreamingMode conn (alength bytes))
    (doto (.getOutputStream conn)
      (.write bytes)
      (.close))
    (json/parse-string (slurp (.getInputStream conn)) true)))

(defn- mcp-call! [url tool arguments]
  (http-post-json url {"jsonrpc" "2.0" "id" 1 "method" "tools/call"
                       "params" {"name" tool "arguments" arguments}}))

(defn- check-ok!
  "Fail loudly on error responses — benchmarks of broken calls are lies.
  Returns the EDN-decoded first text content when present."
  [label resp]
  (let [err   (:error resp)
        res   (:result resp)
        body  (some-> res :content first :text edn/read-string)]
    (when (or err (:isError res))
      (throw (ex-info (str "bench op failed: " label) {:resp (pr-str resp)})))
    body))

(defn- sample-op!
  "`warmup` + `n` calls of one MCP tool over HTTP; returns nanosecond samples."
  [url tool args warmup n]
  (dotimes [_ warmup] (check-ok! tool (mcp-call! url tool args)))
  (loop [i 0, s (transient [])]
    (if (>= i n)
      (persistent! s)
      (let [t0 (System/nanoTime)
            r  (mcp-call! url tool args)
            dt (- (System/nanoTime) t0)]
        (check-ok! tool r)
        (recur (inc i) (conj! s dt))))))

;; --- WRITE: three backends through one SPI -----------------------------------------

(defn- delete-recursively! [^File f]
  (when (.exists f)
    (doseq [^File c (reverse (file-seq f))]
      (.delete c))))

(defn- backend-report
  "save!/restore/+1-write timings for one backend on a fresh medium."
  [name make-store medium-path kosmos]
  (delete-recursively! (io/file medium-path))
  (let [s          (make-store)
        _          (store/save! s kosmos)          ; cold medium primed OUTSIDE timing
        _          (store/save! s kosmos)
        save-ms    (timed-once-ms #(store/save! s kosmos))
        restore-ms (timed-once-ms #(let [k' (store/restore s)] (count (c/all-hyle k'))))
        size-mb    (->
                     (let [f (io/file medium-path)]
                       (if (.isDirectory f)
                         (/ (double (reduce + (keep #(.length ^File %) (file-seq f))))
                            1048576.0)
                         (/ (.length f) 1048576.0))))
        new-piece  {:kind :payload :payload "A late addition to the universe."
                    :demiourgos {:name "late-comer"}}
        inc-save   (timed-once-ms
                    #(store/save! s (c/admit kosmos (piece-topos new-piece) new-piece)))]
    {:backend name :save-ms save-ms :restore-ms restore-ms
     :inc-save-ms inc-save :size-mb size-mb}))

(defn- write-reports [reps kosmos]
  [(backend-report "EDN file"
                   #(edn-store/edn-store (str "target/bench/cosmos-" reps ".edn"))
                   (str "target/bench/cosmos-" reps ".edn") kosmos)
   (backend-report "SQL (SQLite)"
                   #(sql/sql-store (str "jdbc:sqlite:target/bench/cosmos-" reps ".db"))
                   (str "target/bench/cosmos-" reps ".db") kosmos)
   (backend-report "Apothiki blocks"
                   #(apothiki/apothiki-store (str "target/bench/apothiki-" reps))
                   (str "target/bench/apothiki-" reps) kosmos)])

;; --- SEMANTIC: the apples-to-apples section -----------------------------------------

(def ^:private bench-queries
  ["transclusion and shared content in hypertext"
   "devices for extending human memory"
   "how version control tracks changing documents"
   "protocols behind the world wide web"])

(defn- state-with-noema
  "Server state carrying a live Ollama embedder + sidecar under `path`."
  [kosmos sidecar-path]
  {:cosmos kosmos
   :noema  {:model        (nc/default-model)
            :url          (nc/default-url)
            :embedder     #(nc/embed % {})
            :sidecar-path sidecar-path
            :vectors      {}}})

;; --- CONCURRENCY: mixed readers under hot-swap ---------------------------------------

(defn- concurrency-section
  "Eight parallel clients issue random mixed reads over HTTP while the served
  cosmos hot-swaps between prebuilt variants every ~200ms. Reports aggregate
  throughput and read latency percentiles across ALL readers."
  [ref url kosmos sample-lead some-doc page-after seconds]
  (let [variants (vec
                  (for [i (range 5)]
                    (let [p {:kind :payload
                             :payload (str "concurrency churn note " i " - "
                                           (apply str (repeatedly 40 #(char (+ 97 (rand-int 26))))))
                             :demiourgos {:name "churn"}}]
                      (c/admit kosmos (piece-topos p) p))))
        stop?    (atom false)
        reader   (fn [_]
                   (loop [samples (transient []), errs 0]
                     (if @stop?
                       {:samples (persistent! samples) :errors errs}
                       (let [[tool args] (rand-nth
                                          [["kb_hyle_get"             {"topos" sample-lead}]
                                           ["kb_links_backlinks"      {"topos" sample-lead}]
                                           ["kb_page"                 {"after" page-after "n" 20}]
                                           ["kb_syntagma_render"      {"topos" some-doc}]
                                           ["kb_search"               {"query" "hypertext"}]])
                             t0    (System/nanoTime)
                             ok?   (try
                                     (check-ok! tool (mcp-call! url tool args))
                                     true
                                     (catch Exception e
                                       (println "  reader error:" (.getMessage e))
                                       false))]
                         (if ok?
                           (recur (conj! samples (- (System/nanoTime) t0)) errs)
                           (recur samples (inc errs)))))))
        t0       (System/nanoTime)
        futs     (doall (mapv #(future (reader %)) (range 8)))
        _        (while (not @stop?)
                   (doseq [v variants]
                     (swap! ref assoc :cosmos v)
                     (Thread/sleep 200))
                   (when (> (/ (- (System/nanoTime) t0) 1e9) seconds)
                     (reset! stop? true)))
        results  (mapv deref futs)
        all      (into [] (mapcat :samples) results)
        errs     (reduce + (map :errors results))
        total    (count all)
        wall-s   (/ (- (System/nanoTime) t0) 1e9)]
    (when-not (pos? total) (throw (ex-info "concurrency run produced no ops" {})))
    {:ops total :errors errs :wall-s wall-s :ops-per-s (/ total wall-s)
     :read-p50 (percentile-ms all 50) :read-p95 (percentile-ms all 95)}))

(defn- run-concurrency [ref url kosmos sample-lead some-doc page-after]
  (concurrency-section ref url kosmos sample-lead some-doc page-after 12))

;; --- report formatting ---------------------------------------------------------------

(defn- fmt-stats [label samples]
  (let [{:keys [p50 p95 p99 mean]} (stats samples)]
    (format "  %-34s p50 %8.2f ms   p95 %8.2f ms   p99 %8.2f ms   mean %8.2f ms"
            label p50 p95 p99 mean)))

(defn- fmt-write [wr]
  (format "  %-16s save! %8.1f ms   restore %8.1f ms   +1 write %8.1f ms   (%6.2f MB)"
          (:backend wr) (:save-ms wr) (:restore-ms wr) (:inc-save-ms wr) (:size-mb wr)))

;; --- tier orchestration ---------------------------------------------------------------

(def ^:private tier-samples {1 200 2 150})
(def ^:private default-samples 80)

(defn- choose-tiers
  "Tiers [1 2 T] with T chosen so the top tier lands near ~28k hyle given the
  real corpus size (strictly increasing; cap 16 so runs stay sane)."
  []
  (let [base-hyle (count (c/all-hyle (:cosmos (build-cosmos 1))))
        top       (max 3 (min 16 (int (/ 28000 (max 1 base-hyle)))))]
    [1 2 top]))

(defn- run-tier
  "Builds, persists and measures one replication tier; prints the report.
  Returns the results map."
  [reps semantic? concur?]
  (println (str "\n==== tier: real corpus × " reps " ===="))
  (let [built      (build-cosmos reps)
        kosmos     (:cosmos built)
        n-hyle     (count (c/all-hyle kosmos))
        n-docs     (* reps (+ (count (:titles built)) 1))
        some-doc   (sy/syntagma-topos (first (:titles built)) "wikipedia")
        fork-t     (:sample-fork built)

        ;; --- WRITE path: three backends ---
        _          (println (format "corpus: %d hyle · %d syntagmata" n-hyle n-docs))
        writes     (write-reports reps kosmos)
        _          (doseq [wr writes] (println (fmt-write wr)))

        ;; --- READ path over live MCP streamable-HTTP loopback ---
        ref        (atom (state-with-noema kosmos nil))
        server     (transport/serve-mcp! ref 0 "/mcp")
        port       (.getPort (.getAddress server))
        url        (str "http://localhost:" port "/mcp")
        doc-lead   (:sample-lead built)
        anth-ref   (d/topos-of {} {:kind :methexis :source doc-lead})
        n          (get tier-samples reps default-samples)
        page-last  (last (c/hyle-page kosmos nil 20))
        ops        [["hyle.get deep-link fetch"     "kb_hyle_get"             {"topos" doc-lead}]
                    ["links.from out-links"         "kb_links_from"           {"topos" doc-lead}]
                    ["links.backlinks in-links"     "kb_links_backlinks"      {"topos" doc-lead}]
                    ["by-author provenance index"   "kb_by_author"            {"name" "anna"}]
                    ["methexis.resolve transclusion" "kb_methexis_resolve"    {"topos" anth-ref}]
                    ["ekdosis.alternatives versions" "kb_ekdosis_alternatives" {"topos" fork-t}]
                    ["page n=20"                    "kb_page"                 {"after" (first page-last) "n" 20}]
                    ["syntagma.render full article"  "kb_syntagma_render"     {"topos" some-doc}]]
        results    (into {}
                         (for [[label tool args] ops]
                           [label (sample-op! url tool args 15 n)]))
        _          (println (str "\nREAD via MCP streamable-HTTP loopback (" n " samples/op)"))
        _          (doseq [[label samples] results]
                     (println (fmt-stats label samples)))

        crawl-ms   (timed-once-ms
                    (fn []
                      (loop [after nil, pages 0]
                        (let [body (check-ok! "crawl" (mcp-call! url "kb_page" {"after" after "n" 20}))
                              ;; resume AFTER the last returned entry (exclusive seek)
                              after' (when (seq body) (ffirst (rseq (vec body))))]
                          (if (< (count body) 20)
                            pages
                            (recur after' (inc pages)))))))
        _          (println (fmt-stats "full-universe crawl (pages)" [(long (* crawl-ms 1e6))]))

        ;; --- FRAMING ---
        line       (json/generate-string {"jsonrpc" "2.0" "id" 1 "method" "tools/call"
                                          "params" {"name" "kb_hyle_get"
                                                    "arguments" {"topos" doc-lead}}})
        _          (mcp/handle-line ref line)
        stdio-smp  (loop [i 0 s (transient [])]
                     (if (>= i n)
                       (persistent! s)
                       (let [t0 (System/nanoTime)
                             _  (mcp/handle-line ref line)
                             dt (- (System/nanoTime) t0)]
                         (recur (inc i) (conj! s dt)))))
        _          (println "\nFRAMING")
        _          (println (fmt-stats "stdio JSON-RPC kb_hyle_get" stdio-smp))

        ;; --- SEMANTIC (live Ollama) ---
        sem        (when semantic?
                     (println (str "\nSEMANTIC via Ollama (" (nc/default-model) ") — apples-to-apples agent-memory shape"))
                     (let [sidecar (str "target/bench/cosmos-" reps ".noema.edn")]
                       ;; rebind THIS ref's noema onto the live server state
                       (swap! ref assoc-in [:noema :sidecar-path] sidecar)
                       (let [;; true cold fill: loop kb_embed until coverage
                             ;; is complete, so the warm samples measure
                             ;; STEADY STATE, not indexing work
                             cold-ms (loop [total 0.0]
                                       (let [t0   (System/nanoTime)
                                             body (check-ok! "kb_embed"
                                                             (mcp-call! url "kb_embed"
                                                                        {"limit" 2000}))
                                             dt   (/ (- (System/nanoTime) t0) 1e6)
                                             total' (+ total dt)]
                                         (if (pos? (or (:remaining body) 0))
                                           (recur total')
                                           total')))
                             per-piece (/ cold-ms n-hyle)
                             sidecar-ms (timed-once-ms
                                         #(count (edn-store/restore-sidecar sidecar)))
                             warm {"search lexical" (sample-op! url "kb_search" {"query" (nth bench-queries 0)} 5 n)
                                   "search semantic" (sample-op! url "kb_search" {"query" (nth bench-queries 1) "mode" "semantic"} 5 n)
                                   "search hybrid" (sample-op! url "kb_search" {"query" (nth bench-queries 2) "mode" "hybrid"} 5 n)
                                   "similar neighbors" (sample-op! url "kb_similar" {"topos" doc-lead "limit" 10} 5 n)}
                             warm-stats (into {} (map (fn [[l v]] [l (stats v)])) warm)]
                         (println (format "  cold fill: %,.0f ms total (%.2f ms/piece × %d pieces, sidecar persisted)"
                                          cold-ms per-piece n-hyle))
                         (println (format "  sidecar restore: %.1f ms" sidecar-ms))
                         (doseq [[label samples] warm]
                           (println (fmt-stats (str "  " label) samples)))
                         {:cold-total-ms cold-ms :cold-per-piece-ms per-piece
                          :sidecar-restore-ms sidecar-ms :warm warm-stats})))

        ;; --- CONCURRENCY (opt-in, top tier only) ---
        conc       (when concur?
                     (println (str "\nCONCURRENCY — 8 mixed readers under hot-swap (" n-hyle " hyle)"))
                     (let [r (run-concurrency ref url kosmos doc-lead some-doc (first page-last))]
                       (println (format "  %d ops in %.1f s (%.0f ops/s) · %d errors · read p50 %.2f ms / p95 %.2f ms"
                                        (:ops r) (:wall-s r) (:ops-per-s r) (:errors r)
                                        (:read-p50 r) (:read-p95 r)))
                       r))]
    (try
      {:reps reps :hyle n-hyle :docs n-docs :writes writes
       :reads (into {} (map (fn [[l v]] [l (stats v)]) results))
       :crawl-ms crawl-ms :stdio (stats stdio-smp)
       :semantic sem :concurrency conc}
      (finally
        (.stop server 0)))))

(defn -main []
  ;; The JDK HttpServer leaves Nagle ON unless told otherwise; on loopback
  ;; that manifests as a flat ~40ms stall per response (delayed-ACK interplay).
  (System/setProperty "sun.net.httpserver.nodelay" "true")
  (println "KnowledgeBase MCP benchmark — Wikipedia corpus, three Apeiron backends, live noema")
  (println "===============================================================================")
  (let [[t1 t2 t3 :as tiers] (choose-tiers)
        _        (println (str "tiers: " (pr-str tiers) " (chosen so the top lands near ~28k hyle)"))
        results  (into []
                       (comp (map-indexed (fn [i reps] [reps (= i (dec (count tiers)))]))
                             (map (fn [[reps last?]]
                                    (run-tier reps true last?))))
                       tiers)]
    (spit "target/bench/results.edn" (pr-str results))
    (println "\nresults written to target/bench/results.edn")))

(comment)
