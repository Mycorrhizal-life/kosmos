(ns ann-bench
  "A/B measurement of roadmap-R1 ANN candidate discovery vs the legacy linear
   scan, through the live MCP surface on the fused regrow cosmos:
   semantic search + kb_similar, p50 over N samples, *ann-enabled* on/off."
  (:require [cheshire.core :as json]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [knowledgebase.mcp :as mcp]
            [knowledgebase.store :as store]
            [knowledgebase.store.edn :as edn-store]
            [knowledgebase.transport.http :as transport]
            [knowledgebase.transport.noema-client :as nc])
  (:import (java.net HttpURLConnection URL)))

(def ^:private cosmos-path "target/bench/regrow/cosmos.edn")
(def ^:private n-samples 12)

(defonce !url (volatile! nil))

(defn- boot! []
  (let [store (edn-store/edn-store cosmos-path)
        state {:cosmos (store/restore store)
               :noema {:model        (nc/default-model)
                       :url          (nc/default-url)
                       :embedder     #(nc/embed % {})
                       :sidecar-path (edn-store/sidecar-path cosmos-path)}
               :store nil :version 0
               :persist-mode "manual"}
        srv   (transport/serve-mcp! (atom state) 0 "/mcp")]
    (vreset! !url (str "http://localhost:"
                       (.getPort (.getAddress ^com.sun.net.httpserver.HttpServer srv))
                       "/mcp"))))

(defn- call! [tool args]
  (let [body  (json/generate-string {"jsonrpc" "2.0" "id" 1
                                     "method" "tools/call"
                                     "params" {"name" tool "arguments" args}})
        bytes (.getBytes ^String body "UTF-8")
        conn  (doto ^HttpURLConnection (.openConnection (URL. @!url))
                (.setRequestMethod "POST") (.setDoOutput true)
                (.setRequestProperty "Content-Type" "application/json"))]
    (.setFixedLengthStreamingMode conn (alength bytes))
    (with-open [os (.getOutputStream conn)] (.write os bytes))
    (let [resp (:result (json/parse-string (slurp (.getInputStream conn)) true))]
      (when (or (nil? resp) (:isError resp))
        (println "TOOL FAIL" tool ":" (pr-str resp)))
      (some-> resp :content first :text edn/read-string))))

(defn- pct50 [xs]
  (nth (sort xs) (long (* 0.5 (dec (count xs))))))

(defn -main []
  (System/setProperty "sun.net.httpserver.nodelay" "true")
  (boot!)
  (println "== warm vectors fully ==")
  (loop [i 0]
    (let [{:keys [remaining]} (call! "kb_embed" {"limit" 100})]
      (println " attempt" i "remaining:" remaining)
      (when (and (some-> remaining pos?) (< i 200))
        (recur (inc i)))))
  (println "== building ann graph implicitly ==")
  (call! "kb_search" {"query" "clausewitz war" "mode" "semantic"})
  (doseq [_ (range 6)]
    (call! "kb_search" {"query" "threat intelligence phishing dns" "mode" "hybrid"}))

  (let [queries ["transform registry maltego style canvas"
                 "clausewitz friction of war"
                 "adversarial machine learning poisoning"
                 "dns socks proxy intelligence"
                 "transclusion xanadu hypertext"
                 "phishing social engineering lure"]
        anchor  (:topos (first (call! "kb_search" {"query" "clausewitz war friction"})))]
    (println "== A/B ==")
    (doseq [ann? [false true]]
      (binding [mcp/*ann-enabled* ann?]
        ;; priming run per mode so index caches don't skew first sample
        (call! "kb_search" {"query" "warmup" "mode" "semantic"})
        (when anchor (call! "kb_similar" {"topos" anchor "limit" 8}))
        (let [sem-p50s
              (for [q queries]
                (let [t0 (System/nanoTime)]
                  (dotimes [_ n-samples] (call! "kb_search" {"query" q "mode" "semantic"}))
                  (/ (- (System/nanoTime) t0) n-samples 1e6)))
              sim-p50
              (let [ts (for [_ (range n-samples)]
                         (let [t0 (System/nanoTime)]
                           (call! "kb_similar" {"topos" anchor "limit" 8})
                           (/ (- (System/nanoTime) t0) 1e6)))]
                (pct50 ts))]
          (println (format "\n-- ann-enabled=%-5s --" ann?))
          (doseq [[q ms] (mapv vector queries sem-p50s)]
            (println (format "  semantic p50/search %7.1f ms  %s" ms (subs q 0 24))))
          (println (format "  similar  p50        %7.1f ms" sim-p50)))))))

