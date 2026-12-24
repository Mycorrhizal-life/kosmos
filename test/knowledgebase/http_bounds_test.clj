(ns knowledgebase.http-bounds-test
  "Request-side bounds for BOTH HTTP adapters (transport/http JSON-RPC and
  facade serve! EDN): body-size cap -> 413, bounded handler pool, and no
  handler-thread poisoning after a refused request."
  (:require [cheshire.core :as json]
            [clojure.edn :as edn]
            [clojure.test :refer [deftest is testing]]
            [knowledgebase.cosmos :as c]
            [knowledgebase.facade :as f]
            [knowledgebase.transport.http :as http])
  (:import (java.io ByteArrayInputStream BufferedReader InputStreamReader)
           (java.net Socket URI)
           (java.net.http HttpClient HttpRequest HttpRequest$BodyPublishers
                          HttpResponse$BodyHandlers)))

(def ^:private mcp-ref
  (atom {:cosmos c/empty-cosmos
         :noema  {:model "fake-model" :embedder identity
                  :sidecar-path nil :vectors {}}}))

(def ^:private edns-ref (atom c/empty-cosmos))

(def ^:private cap 128)

(defn- body-of [n]
  (apply str (repeat n "x")))

(defn- initiate-body [n]
  (json/generate-string {"jsonrpc" "2.0" "id" 1 "method" "initialize"
                         "params" {"pad" (body-of n)}}))

(defn- send-http
  "POSTs `body` with java.net.http. content-length? true sends a
  Content-Length body; false streams the body (chunked, no Content-Length)."
  [url ^String body content-length?]
  (let [client (HttpClient/newHttpClient)
        pub    (if content-length?
                 (HttpRequest$BodyPublishers/ofByteArray (.getBytes body "UTF-8"))
                 (HttpRequest$BodyPublishers/ofInputStream
                  (reify java.util.function.Supplier
                    (get [_] (ByteArrayInputStream. (.getBytes body "UTF-8"))))))
        req    (-> (HttpRequest/newBuilder (URI/create url))
                   (.header "Content-Type" "application/json")
                   (.POST pub)
                   (.build))
        resp   (.send client req (HttpResponse$BodyHandlers/ofString))]
    {:status (.statusCode resp) :body (.body resp)}))

(defn- header-only-post
  "Raw socket: announces a huge Content-Length and sends NO body, then reads
  the status line. Proves the server refuses from the header alone (a handler
  that tried to read the body would block)."
  [port path content-length]
  (with-open [sock (Socket. "localhost" (int port))]
    (.setSoTimeout sock 5000)
    (let [out (.getOutputStream sock)
          in  (.getInputStream sock)]
      (.write out (.getBytes (str "POST " path " HTTP/1.1\r\n"
                                  "Host: localhost\r\n"
                                  "Content-Type: application/json\r\n"
                                  "Content-Length: " content-length "\r\n"
                                  "Connection: close\r\n\r\n")
                             "UTF-8"))
      (.flush out)
      (.readLine (BufferedReader. (InputStreamReader. in "UTF-8"))))))

(defn- status-code [status-line]
  (some-> status-line (clojure.string/split #" ") second parse-long))

;; --- transport/http (JSON-RPC over HTTP) --------------------------------------

(deftest mcp-http-small-request-still-succeeds
  (let [server (http/serve-mcp! mcp-ref 0 "/mcp" {:max-body-bytes cap})
        port   (.getPort (.getAddress server))
        url    (str "http://localhost:" port "/mcp")]
    (try
      (let [{:keys [status body]} (send-http url (initiate-body 4) true)]
        (is (= 200 status))
        (is (= "knowledgebase" (-> (json/parse-string body true) :result :serverInfo :name))))
      (finally (.stop server 0)))))

(deftest mcp-http-oversized-body-is-refused-with-413
  (let [server (http/serve-mcp! mcp-ref 0 "/mcp" {:max-body-bytes cap})
        port   (.getPort (.getAddress server))
        url    (str "http://localhost:" port "/mcp")
        big    (initiate-body (* 4 cap))]
    (try
      ;; chunked (no Content-Length): server must read + detect the cap
      (let [{:keys [status body]} (send-http url big false)]
        (is (= 413 status))
        (let [parsed (json/parse-string body true)]
          (is (= -32600 (-> parsed :error :code)))
          (is (= "request too large" (-> parsed :error :message)))))
      ;; the pool is not poisoned: a following normal request still answers
      (let [{:keys [status body]} (send-http url (initiate-body 4) true)]
        (is (= 200 status))
        (is (= "knowledgebase" (-> (json/parse-string body true) :result :serverInfo :name))))
      (finally (.stop server 0)))))

(deftest mcp-http-content-length-over-cap-is-refused-without-reading
  (let [server (http/serve-mcp! mcp-ref 0 "/mcp" {:max-body-bytes cap})
        port   (.getPort (.getAddress server))]
    (try
      (is (= 413 (status-code (header-only-post port "/mcp" 1000000))))
      (finally (.stop server 0)))))

;; --- facade serve! (EDN over HTTP) --------------------------------------------

(deftest facade-small-request-still-succeeds
  (let [server (f/serve! edns-ref 0 {:max-body-bytes cap})
        port   (.getPort (.getAddress server))
        url    (str "http://localhost:" port "/kb")]
    (try
      (let [{:keys [status body]} (send-http url (pr-str {:op :cosmos.stats}) true)]
        (is (= 200 status))
        (is (= :ok (:status (edn/read-string body)))))
      (finally (.stop server 0)))))

(deftest facade-oversized-body-is-refused-with-413
  (let [server (f/serve! edns-ref 0 {:max-body-bytes cap})
        port   (.getPort (.getAddress server))
        url    (str "http://localhost:" port "/kb")
        big    (str "{" (body-of (* 4 cap)) "}")]
    (try
      (let [{:keys [status body]} (send-http url big false)]
        (is (= 413 status))
        (is (= {:status :error :cause :request-too-large} (edn/read-string body))))
      (let [{:keys [status body]} (send-http url (pr-str {:op :cosmos.stats}) true)]
        (is (= 200 status))
        (is (= :ok (:status (edn/read-string body)))))
      (finally (.stop server 0)))))

(deftest facade-content-length-over-cap-is-refused-without-reading
  (let [server (f/serve! edns-ref 0 {:max-body-bytes cap})
        port   (.getPort (.getAddress server))]
    (try
      (is (= 413 (status-code (header-only-post port "/kb" 1000000))))
      (finally (.stop server 0)))))
