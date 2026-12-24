(ns knowledgebase.transport.http-test
  "Streamable-HTTP MCP transport: real JSON-RPC over loopback HTTP."
  (:require [cheshire.core :as json]
            [clojure.test :refer [deftest is]]
            [knowledgebase.topos :as topos]
            [knowledgebase.cosmos :as c]
            [knowledgebase.transport.http :as http])
  (:import (java.net HttpURLConnection URL)))

(def topos #(topos/of %))

(def ^:private kosmos-ref
  ;; the MCP surface now speaks a server-state map; embedder is a dummy here
  (atom {:cosmos (c/admit c/empty-cosmos (topos "origine")
                          {:kind :payload :payload "testo condiviso"
                           :demiourgos {:name "gabibbo"}})
         :noema  {:model "fake-model" :embedder identity
                  :sidecar-path nil :vectors {}}}))

(defn- post [server-path body]
  (let [conn (doto ^HttpURLConnection (.openConnection (URL. ^String server-path))
               (.setRequestMethod "POST")
               (.setDoOutput true))]
    (try
      (doto (.getOutputStream conn)
        (.write (.getBytes (if (string? body) body (json/generate-string body))))
        (.close))
      {:status (.getResponseCode conn)
       :body   (when (pos? (.getContentLength conn))
                 (json/parse-string ^String (slurp (.getInputStream conn)) true))}
      (finally (.disconnect conn)))))

(deftest hosted-agents-speak-mcp-over-http
  (let [server (http/serve-mcp! kosmos-ref 0 "/mcp")
        port   (.getPort (.getAddress server))
        url    (str "http://localhost:" port "/mcp")]
    (try
      ;; handshake
      (let [{:keys [status body]} (post url {"jsonrpc" "2.0" "id" 1 "method" "initialize"})]
        (is (= 200 status))
        (is (= "knowledgebase" (-> body :result :serverInfo :name))))
      ;; a tool call reaches the cosmos
      (let [{:keys [status body]} (post url {"jsonrpc" "2.0" "id" 2 "method" "tools/call"
                                             "params" {"name"    "kb_by_author"
                                                       "arguments" {"name" "gabibbo"}}})]
        (is (= 200 status))
        (is (false? (-> body :result :isError)))
        (is (.contains (-> body :result :content first :text) (topos "origine"))))
      ;; notifications: 202, empty body
      (let [{:keys [status body]} (post url {"jsonrpc" "2.0" "method" "notifications/initialized"})]
        (is (= 202 status))
        (is (nil? body)))
      ;; downstream SSE stream: GET opens text/event-stream
      (let [conn (doto ^HttpURLConnection (.openConnection (URL. ^String url))
                   (.setRequestMethod "GET"))]
        (try
          (is (= 200 (.getResponseCode conn)))
          (is (.startsWith (first (.split (.getContentType conn) ";")) "text/event-stream"))
          (finally (.disconnect conn))))
      ;; wrong verb rejected
      (let [conn (doto ^HttpURLConnection (.openConnection (URL. ^String url))
                   (.setRequestMethod "PUT"))]
        (try
          (is (= 405 (.getResponseCode conn)))
          (finally (.disconnect conn))))
      (finally
        (.stop server 0)))))
