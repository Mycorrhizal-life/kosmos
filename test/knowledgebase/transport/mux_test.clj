(ns knowledgebase.transport.mux-test
 "Mux: one HTTP server, kid-routed lazy states."
 (:require [cheshire.core :as json]
           [clojure.test :refer [deftest is]]
           [knowledgebase.cosmos :as c]
           [knowledgebase.topos :as topos]
           [knowledgebase.transport.http :as http])
 (:import (java.net HttpURLConnection URL)))

(defn- state-ref [text]
  (atom {:cosmos (c/admit c/empty-cosmos (topos/of (str "piece-" text))
                          {:kind :payload :payload text
                           :demiourgos {:name "test"}})
         :noema {:model "fake-model" :embedder identity
                 :sidecar-path nil :vectors {}}}))

(defn- post [url payload]
  (let [conn (doto ^HttpURLConnection (.openConnection (URL. ^String url))
               (.setRequestMethod "POST")
               (.setDoOutput true)
               (.setRequestProperty "Content-Type" "application/json"))]
    (try
      (with-open [out (.getOutputStream conn)]
        (.write out (.getBytes (json/generate-string payload) "UTF-8")))
      (let [status (.getResponseCode conn)
            body (slurp (.getInputStream conn))]
        {:status status :body (json/parse-string body true)})
      (finally (.disconnect conn)))))

(def ^:private kid-a (apply str (repeat 64 "a")))
(def ^:private kid-b (apply str (repeat 64 "b")))

(deftest mux-serves-two-lazy-kids-on-one-port
  (let [loaded (atom [])
        ref-a (state-ref "alpha")
        ref-b (state-ref "beta")
        server (http/serve-mux!
                 {kid-a ref-a
                  kid-b (fn [] (swap! loaded conj kid-b) ref-b)}
                 0 {:bind-host "127.0.0.1"})]
    (try
      (let [port (.getPort (.getAddress server))
            base (str "http://127.0.0.1:" port "/kid/")
            req (fn [kid text]
                  (post (str base kid "/mcp")
                        {"jsonrpc" "2.0" "id" 1 "method" "tools/call"
                         "params" {"name" "kb_hyle_get"
                                   "arguments" {"topos" (topos/of (str "piece-" text))}}}))]
        (is (empty? @loaded) "lazy factory is not resolved before a request")
        (let [ra (req kid-a "alpha")]
          (is (= 200 (:status ra)))
          (is (not (get-in ra [:body :result :isError])))
          (is (re-find #"alpha" (pr-str (get-in ra [:body :result])))))
        (is (empty? @loaded) "only touched kid resolves its factory (B still lazy)")
        (let [rb (req kid-b "beta")]
          (is (= 200 (:status rb)))
          (is (re-find #"beta" (pr-str (get-in rb [:body :result])))))
        (is (= [kid-b] @loaded) "resolved kid state is cached"))
      (finally (.stop server 0)))))

(deftest mux-rejects-unknown-kid
  (let [server (http/serve-mux! {kid-a (state-ref "alpha")} 0 {:bind-host "127.0.0.1"})]
    (try
      (let [port (.getPort (.getAddress server))
            conn (doto ^HttpURLConnection
                     (.openConnection (URL. (str "http://127.0.0.1:" port "/kid/" kid-b "/mcp")))
                     (.setRequestMethod "POST")
                     (.setDoOutput true))]
        (try
          (is (= 404 (.getResponseCode conn)))
          (finally (.disconnect conn))))
      (finally (.stop server 0)))))
