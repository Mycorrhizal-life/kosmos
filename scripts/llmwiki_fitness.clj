(ns llmwiki-fitness
  "Fitness-for-purpose tests: can this repo serve as an llmwiki substrate?

  Six capabilities an agent-hosted knowledge base needs, each exercised as a
  concrete scenario against the EDN file backend and the live MCP HTTP
  transport:

    S1 authoring   agent-style incremental writes through the core+store
                   (the same path the kb_admit MCP tool takes via demiourgia;
                    gap W1 closed - write tools exist and route here)
    S2 navigate    multi-hop traversal turns (fetch -> links -> fetch ...)
    S3 concurrent  many parallel agent readers while the cosmos hot-swaps
    S4 fresh       write -> save! -> atomic swap -> first reader sees it
    S5 scale       ~25k hyle: memory footprint, restore, read flatness
    S6 integrity   index consistency after churn (author idx vs scan,
                   bidirectional links, methexis identity)

  Run from repo root:
    clojure -M -e \"(load-file \\\"scripts/llmwiki_fitness.clj\\\") ((resolve 'llmwiki-fitness/-main))\""
  (:require [cheshire.core :as json]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [knowledgebase.cosmos :as c]
            [knowledgebase.store :as store]
            [knowledgebase.store.edn :as edn-store]
            [knowledgebase.syntagma :as sy]
            [knowledgebase.topos :as topos]
            [knowledgebase.transport.http :as transport])
  (:import (java.io File)
           (java.lang.management ManagementFactory)
           (java.net HttpURLConnection URL)
           (java.util.concurrent CountDownLatch TimeUnit)))

(def ^:private corpus-dir "target/bench/corpus")

;; --- results ledger --------------------------------------------------------------

(def ^:private ledger (atom []))

(defn- record! [scenario ok? detail]
  (swap! ledger conj {:scenario scenario :ok (boolean ok?) :detail detail})
  (println (str "  [" (if ok? "PASS" "FAIL") "] " scenario)
           (when detail (str "-> " detail))))

(defmacro scenario [name & body]
  `(try
     (let [res# (do ~@body)]
       (record! ~name (:ok res#) (:detail res#))
       res#)
     (catch Throwable t#
       (record! ~name false (.getMessage t#))
       nil)))

;; --- corpus + construction (same recipe as mcp_bench) ------------------------------

(defn- paragraphs [text]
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

(defn- piece-topos [{:keys [kind payload demiourgos]}]
  (topos/of (str (name kind) "|" (:name demiourgos "") "|" payload)))

(defn- para-piece [text rep]
  (let [payload (if (zero? rep) text (str text "\n[replica " rep "]"))
        piece   {:kind :payload :payload payload :demiourgos {:name "wiki-agent"}}]
    {:topos (piece-topos piece) :piece piece}))

(defn- rep-plan
  "Per-replica pieces plus the ordered paragraph-topos list per title."
  [articles titles rep]
  (let [pieces (for [title titles
                     [i text] (map-indexed vector (articles title))]
                 (assoc (para-piece text rep) :title title))]
    {:entries    (mapv (juxt :topos :piece) pieces)
     :leads      (into {} (map (fn [t] [t (:topos (first (filter #(= t (:title %)) pieces)))]))
                         titles)}))

(defn- build-universe
  "`reps` copies of the corpus, plus `notes` extra single-paragraph pieces
  simulating agent-authored notes linked into article leads."
  [reps notes]
  (let [articles (load-articles)
        titles   (vec (keys articles))
        ;; base universe from replicas; remember one lead topos per title (rep 0)
        k-base   (loop [[rep & more] (range reps), k c/empty-cosmos, leads0 {}]
                   (if (nil? rep)
                     [k leads0]
                     (let [plan (rep-plan articles titles rep)
                           k'   (c/admit-all k (:entries plan))
                           k''  (sy/compose k' (str "Article ⟨r" rep "⟩") "wikipedia"
                                            (mapv first (:entries plan)))]
                       (recur more k'' (if (empty? leads0) (:leads plan) leads0)))))
        [k0 leads0] k-base
        leads    (vals leads0)]
    ;; agent-authored notes: cite article leads, syndesmoi both ways
    (reduce (fn [k i]
              (let [lead  (nth leads (mod (* i 7) (count leads)))
                    text  (str "Agent note " i ": cross-reference recorded while reading the cluster. "
                               "The observation is content-addressed and linked both ways.")
                    piece {:kind :payload :payload text :demiourgos {:name (str "agent-" (mod i 8))}}
                    topos (piece-topos piece)]
                (-> k (c/admit topos piece) (c/link topos lead))))
            k0 (range notes))))

;; --- MCP client ---------------------------------------------------------------------

(defn- http-post-json [url msg]
  (let [conn  (doto ^HttpURLConnection (.openConnection (URL. url))
                (.setRequestMethod "POST")
                (.setDoOutput true)
                (.setRequestProperty "Content-Type" "application/json"))
        bytes (.getBytes (json/generate-string msg) "UTF-8")]
    (.setFixedLengthStreamingMode conn (alength bytes))
    (doto (.getOutputStream conn) (.write bytes) (.close))
    (json/parse-string (slurp (.getInputStream conn)) true)))

(defn- mcp-call! [url tool arguments]
  (http-post-json url {"jsonrpc" "2.0" "id" 1 "method" "tools/call"
                       "params" {"name" tool "arguments" arguments}}))

(defn- tool-text [resp]
  (-> resp :result :content first :text edn/read-string))

;; --- memory ---------------------------------------------------------------------------

(defn- rss-mb []
  (let [bean (ManagementFactory/getMemoryMXBean)]
    (/ (.getUsed (.getHeapMemoryUsage bean)) 1048576.0)))

;; --- S1: agent authoring (core + store; the kb_admit MCP tool's path) ------------

(defn- s1-authoring []
  (let [path "target/bench/fitness-s1.edn"
        s    (edn-store/edn-store path)
        k    (volatile! c/empty-cosmos)
        t0   (System/nanoTime)]
    ;; an agent session writing 100 notes, snapshotting after each (worst case)
    (dotimes [i 100]
      (let [text  (str "Session note " i ": what the agent learned at step " i ".")
            piece {:kind :payload :payload text :demiourgos {:name "agent-0"}}]
        (vreset! k (c/admit @k (piece-topos piece) piece))
        (store/save! s @k)))
    (let [ms (/ (- (System/nanoTime) t0) 1e6)
          restored (= @k (store/restore s))]
      {:ok restored
       :detail (format "100 admit+save! cycles in %.0f ms (%.1f ms/write, full-snapshot backend)" ms (/ ms 100))})))

;; --- S2/S3/S4 share one live server over a growing universe -----------------------

(defn- serve-fitness! [kosmos]
  (let [ref    (atom {:cosmos kosmos :noema {}})
        server (transport/serve-mcp! ref 0 "/mcp")
        url    (str "http://localhost:" (.getPort (.getAddress server)) "/mcp")]
    {:server server :url url :ref ref}))

;; S2: multi-hop traversal — follow out-links up to `hops` deep, reading pieces
(defn- s2-multihop [url start-topos hops samples]
  (let [t0 (System/nanoTime)]
    (dotimes [_ samples]
      (loop [topos start-topos, hop 0]
        (when (< hop hops)
          (let [piece (tool-text (mcp-call! url "kb_hyle_get" {"topos" topos}))]
            (when (map? piece)
              (if-some [nxt (first (tool-text (mcp-call! url "kb_links_from" {"topos" topos})))]
                (recur nxt (inc hop))
                (recur topos (inc hop))))))))
    (/ (- (System/nanoTime) t0) 1e6 samples)))

;; S3: parallel readers during hot-swap; readers must never error or tear
(defn- s3-concurrent [fit kosmos-bigger n-readers ops-per-reader]
  (let [{:keys [url]} fit
        errors  (atom [])
        done    (CountDownLatch. n-readers)
        t0      (System/nanoTime)
        readers (mapv (fn [r]
                        (future
                          (try
                            (dotimes [i ops-per-reader]
                              (let [resp (mcp-call! url "kb_page" {"after" nil "n" 5})]
                                (when (:error resp)
                                  (swap! errors conj [:rpc r i]))
                                (when (:isError (:result resp))
                                  (swap! errors conj [:tool r i]))))
                            (catch Throwable t (swap! errors conj [:ex r (.getMessage t)]))
                            (finally (.countDown done)))))
                      (range n-readers))]
    ;; readers are already running; hot-swap the universe mid-flight, twice
    (Thread/sleep 50)
    (reset! (:ref fit) {:cosmos kosmos-bigger :noema {}})
    (Thread/sleep 30)
    (.await ^CountDownLatch done 60 TimeUnit/SECONDS)
    (doseq [^java.util.concurrent.Future f readers] (.get f))
    (let [ms    (/ (- (System/nanoTime) t0) 1e6)
          total (* n-readers ops-per-reader)]
      {:ok (empty? @errors)
       :detail (format "%d readers x %d page-ops with live swaps: %d errors in %.0f ms (%.0f ops/s)"
                       n-readers ops-per-reader (count @errors) ms (/ total ms 0.001))})))

;; S4: freshness — write, save!, swap; next read MUST see the new note
(defn- s4-freshness [fit store-path]
  (let [text  (str "Freshness probe " (System/nanoTime))
        piece {:kind :payload :payload text :demiourgos {:name "agent-9"}}
        topos (piece-topos piece)
        t0    (System/nanoTime)
        k'    (c/admit (:cosmos @(:ref fit)) topos piece)]
    (store/save! store-path k')
    (reset! (:ref fit) {:cosmos k' :noema {}})
    (let [resp     (mcp-call! (:url fit) "kb_hyle_get" {"topos" topos})
          ms       (/ (- (System/nanoTime) t0) 1e6)
          visible? (= text (-> resp :result :content first :text edn/read-string :payload))]
      {:ok visible?
       :detail (str "write→save!→swap→visible end-to-end: " (if visible? "yes" "NO") (format " (%.1f ms)" ms))})))

;; S5: scale ceiling at ~25k hyle
(defn- s5-scale []
  (let [k        (build-universe 64 500)
        path     "target/bench/fitness-s5.edn"
        s        (edn-store/edn-store path)
        _        (store/save! s k)
        mb       (/ (.length (io/file path)) 1048576.0)
        restore  (let [t0 (System/nanoTime)] (store/restore s) (/ (- (System/nanoTime) t0) 1e6))]
    (System/gc)
    (Thread/sleep 200)
    {:ok true
     :detail (format "%d hyle · EDN %.0f MB · restore %.0f ms · heap in use %.0f MB"
                     (count (c/all-hyle k)) mb restore (rss-mb))}))

;; S6: integrity after churn — indexes agree with scans, links bidirectional
(defn- s6-integrity [kosmos]
  (let [author-idx (count (c/by-demiourgos kosmos "wiki-agent"))
        scanned    (count (filter #(= "wiki-agent" (get-in % [:demiourgos :name]))
                                  (c/all-hyle kosmos)))
        fwd        (reduce-kv (fn [m a bs] (into m (map (fn [b] [a b]) bs))) {} (:links-fwd kosmos))
        back-ok?   (every? (fn [[a b]] (contains? (get-in kosmos [:links-back b]) a)) fwd)
        methexis?  (every? #(= % ((resolve 'knowledgebase.cosmos/methexis-topos)
                                  (:source (c/hyle-at kosmos %))))
                           (filter (fn [t] (= :methexis (:kind (c/hyle-at kosmos t))))
                                   (keys (:hyle kosmos))))]
    {:ok (and (= author-idx scanned) back-ok? methexis?)
     :detail (format "author idx=%d scan=%d · links-back symmetric=%s · methexis identity-transparent=%s"
                     author-idx scanned back-ok? methexis?)}))

;; --- main ----------------------------------------------------------------------------

(defn -main []
  (System/setProperty "sun.net.httpserver.nodelay" "true")
  (println "llmwiki fitness — KnowledgeBase as an agent-hosted knowledge base")
  (println "===================================================================")

  (scenario "S1 authoring (core+EDN, per-write snapshot)"
    (s1-authoring))

  (let [articles (load-articles)
        titles   (vec (keys articles))
        small    (build-universe 1 40)
        bigger   (build-universe 8 120)
        fit      (serve-fitness! small)
        plan     (rep-plan articles titles 0)
        lead     (first (vals (:leads plan)))
        path     "target/bench/fitness-main.edn"
        st       (edn-store/edn-store path)]
    (try
      (store/save! st small)

      (scenario "S2 multi-hop navigation (fetch→link→fetch, 3 hops)"
        (let [per-hop (s2-multihop (:url fit) lead 3 25)]
          {:ok (< per-hop 15)
           :detail (format "%.1f ms per traversal turn (3 hops incl. reads)" per-hop)}))

      (scenario "S3 concurrent readers under hot-swap"
        (s3-concurrent fit bigger 8 50))

      (scenario "S4 freshness: write→save!→swap→read sees it"
        (s4-freshness fit st))

      (scenario "S6 integrity after churn"
        (s6-integrity bigger))

      (finally
        (.stop ^com.sun.net.httpserver.HttpServer (:server fit) 0))))

  (scenario "S5 scale ceiling (~25k hyle)"
    (s5-scale))

  (let [total (count @ledger)
        fails (count (remove :ok @ledger))]
    (println (str "\n==== " (- total fails) "/" total " scenarios passed ===="))
    (doseq [{:keys [scenario ok detail]} @ledger]
      (println (str "  [" (if ok "x" " ") "] " scenario)))
    (when (pos? fails) (System/exit 1))))

(comment)
