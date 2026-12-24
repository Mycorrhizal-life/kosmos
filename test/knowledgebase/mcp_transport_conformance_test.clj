(ns knowledgebase.mcp-transport-conformance-test
  "MCP Streamable-HTTP transport CONFORMANCE, pinned against the specification:

    https://modelcontextprotocol.io/specification/2025-06-18/basic/transports
    https://modelcontextprotocol.io/specification/2025-06-18/basic/lifecycle
      (§Version Negotiation)

  Real server over loopback, real HTTP requests (the repo's convention: measure
  the thing). Each assertion names the requirement it pins. The happy-path
  framing (POST 200 / notification 202 / GET SSE / PUT 405) stays pinned in
  `knowledgebase.transport.http-test`; this namespace covers the requirements
  that the adapter used to violate or not implement at all:

    - `initialize` version NEGOTIATION, instead of one hard-coded string;
    - the Origin MUST (DNS rebinding);
    - `MCP-Protocol-Version` validation (server MUST answer 400 on an
      unsupported version);
    - the request body MUST be ONE JSON-RPC message (2025-06-18 removed
      batching) — a batch must be refused, never silently dropped."
  (:require [cheshire.core :as json]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [knowledgebase.cosmos :as c]
            [knowledgebase.transport.http :as http])
  (:import (java.net URI)
           (java.net.http HttpClient HttpRequest HttpRequest$BodyPublishers
                          HttpResponse$BodyHandlers)))

(def ^:private embed-fixture
  {:model "fake-model" :embedder identity :sidecar-path nil :vectors {}})

(defn- fresh-ref
  "A minimal MCP server-state ref whose cosmos the tests may mutate."
  []
  (atom {:cosmos c/empty-cosmos :noema embed-fixture}))

(defn- post-http
  "POSTs `body` to `url`. `headers` may carry `:origin` and/or
  `:protocol-version`. Returns `{:status N :body STRING}`."
  ([url body] (post-http url body {}))
  ([url ^String body {:keys [origin protocol-version]}]
   (let [client  (HttpClient/newHttpClient)
         builder (-> (HttpRequest/newBuilder (URI/create url))
                     (.header "Content-Type" "application/json")
                     (.POST (HttpRequest$BodyPublishers/ofByteArray
                             (.getBytes body "UTF-8"))))
         builder (cond-> builder
                   origin           (.header "Origin" origin)
                   protocol-version (.header "MCP-Protocol-Version" protocol-version))
         resp    (.send client (.build builder) (HttpResponse$BodyHandlers/ofString))]
     {:status (.statusCode resp) :body (.body resp)})))

(defn- get-http
  "GETs `url`. `headers` may carry `:protocol-version`. Returns
  `{:status N :content-type S :body STRING}`."
  ([url] (get-http url {}))
  ([url {:keys [protocol-version]}]
   (let [client  (HttpClient/newHttpClient)
         builder (-> (HttpRequest/newBuilder (URI/create url)) (.GET))
         builder (cond-> builder
                   protocol-version (.header "MCP-Protocol-Version" protocol-version))
         resp    (.send client (.build builder) (HttpResponse$BodyHandlers/ofString))]
     {:status       (.statusCode resp)
      :content-type (-> (.firstValue (.headers resp) "Content-Type") (.orElse ""))
      :body         (.body resp)})))

(defn- error-code
  "The JSON-RPC error code in `body`, or nil when the body is not JSON at all —
  which the caller's own status assertion reports, so this stays a clean FAIL
  rather than a parse exception."
  [body]
  (try (get-in (json/parse-string ^String body true) [:error :code])
       (catch Exception _ nil)))

(defn- result
  "The parsed `:result` of a 200 response."
  [body]
  (:result (json/parse-string ^String body true)))

(defn- initialize-body
  "An `initialize` request. `version` nil omits `protocolVersion`."
  [version]
  (json/generate-string
   {"jsonrpc" "2.0" "id" 1 "method" "initialize"
    "params"  (cond-> {"capabilities" {} "clientInfo" {"name" "conformance"}}
                version (assoc "protocolVersion" version))}))

(defn- admit-body []
  (json/generate-string
   {"jsonrpc" "2.0" "id" 2 "method" "tools/call"
    "params" {"name" "kb_admit"
              "arguments" {"piece" {"kind" "payload" "payload" "cross-origin"}}}}))

(defn- stats-body []
  (json/generate-string
   {"jsonrpc" "2.0" "id" 3 "method" "tools/call"
    "params" {"name" "kb_stats" "arguments" {}}}))

(defn- batch-body []
  (json/generate-string
   [{"jsonrpc" "2.0" "id" 4 "method" "ping"}
    {"jsonrpc" "2.0" "id" 5 "method" "tools/list"}]))

(defn- base-url [server] (str "http://localhost:" (.getPort (.getAddress server)) "/mcp"))

;; --- lifecycle §Version Negotiation ------------------------------------------

(deftest initialize-negotiates-the-protocol-version
  (let [server (http/serve-mcp! (fresh-ref) 0 "/mcp")]
    (try
      (testing "the version the client asks for IS echoed when the server supports it"
        (let [{:keys [status body]} (post-http (base-url server) (initialize-body "2025-06-18"))]
          (is (= 200 status))
          (is (= "2025-06-18" (:protocolVersion (result body))))))
      (testing "an unsupported request version gets the server's newest supported version
                (2024-11-05's HTTP+SSE transport is NOT what this endpoint implements)"
        (let [{:keys [status body]} (post-http (base-url server) (initialize-body "2024-11-05"))]
          (is (= 200 status))
          (is (= "2025-06-18" (:protocolVersion (result body))))))
      (testing "a client that sends no version at all still gets a version back"
        (let [{:keys [status body]} (post-http (base-url server) (initialize-body nil))]
          (is (= 200 status))
          (is (= "2025-06-18" (:protocolVersion (result body))))))
      (finally (.stop server 0)))))

;; --- transports §Security Warning (1): the Origin MUST ------------------------

(deftest foreign-origin-is-refused-before-any-work
  (let [ref    (fresh-ref)
        server (http/serve-mcp! ref 0 "/mcp")
        url    (base-url server)]
    (try
      (testing "a page on another origin cannot drive the endpoint
                (servers MUST validate Origin: DNS rebinding)"
        (doseq [origin ["https://evil.example" "http://evil.example:18080" "null"]]
          (let [{:keys [status body]} (post-http url (admit-body) {:origin origin})]
            (is (= 403 status) (str "origin " origin " must be refused"))
            (is (= -32002 (get-in (json/parse-string body true) [:error :code]))))))
      (is (zero? (count (:hyle (:cosmos @ref))))
          "a refused origin must not have mutated the cosmos")
      (testing "an ABSENT Origin is allowed: no browser sent it (curl, an agent SDK)"
        (let [{:keys [status]} (post-http url (stats-body))]
          (is (= 200 status))))
      (testing "the endpoint's own origins are allowed (same-origin page, loopback aliases)"
        (doseq [origin [(str "http://localhost:" (.getPort (.getAddress server)))
                        (str "http://127.0.0.1:" (.getPort (.getAddress server)))]]
          (let [{:keys [status]} (post-http url (stats-body) {:origin origin})]
            (is (= 200 status) (str origin " must be allowed")))))
      (finally (.stop server 0)))))

;; --- transports §Protocol Version Header -------------------------------------

(deftest protocol-version-header-is-validated
  (let [server (http/serve-mcp! (fresh-ref) 0 "/mcp")
        url    (base-url server)]
    (try
      (testing "an unsupported version is refused 400, naming what is supported"
        (let [{:keys [status body]} (post-http url (stats-body) {:protocol-version "1999-01-01"})]
          (is (= 400 status))
          (let [err (:error (json/parse-string body true))]
            (is (= -32602 (:code err)))
            (is (= "1999-01-01" (get-in err [:data :requested])))
            (is (= ["2025-06-18"] (get-in err [:data :supported]))))))
      (testing "a supported version is accepted"
        (let [{:keys [status]} (post-http url (stats-body) {:protocol-version "2025-06-18"})]
          (is (= 200 status))))
      (testing "an ABSENT header is accepted (the spec's backwards-compatibility
                rule: assume 2025-03-26 when there is no other way to know)"
        (let [{:keys [status]} (post-http url (stats-body))]
          (is (= 200 status))))
      (testing "the check is NOT POST-only: the spec says 'a request', any method"
        (let [{:keys [status body]} (get-http url {:protocol-version "1999-01-01"})]
          (is (= 400 status))
          (is (= -32602 (error-code body)))))
      (testing "a GET that carries a supported version — or none — still opens the stream"
        (let [{:keys [status content-type]} (get-http url {:protocol-version "2025-06-18"})]
          (is (= 200 status))
          (is (str/starts-with? content-type "text/event-stream")))
        (let [{:keys [status content-type]} (get-http url)]
          (is (= 200 status))
          (is (str/starts-with? content-type "text/event-stream"))))
      (finally (.stop server 0)))))

;; --- transports §Sending Messages to the Server (3) ---------------------------

(deftest a-batch-body-is-refused-not-silently-accepted
  (let [server (http/serve-mcp! (fresh-ref) 0 "/mcp")]
    (try
      (testing "2025-06-18 defines the body as ONE JSON-RPC message; a batch array
                must not be answered 202 (which discards every message in it)"
        (let [{:keys [status body]} (post-http (base-url server) (batch-body))]
          (is (= 400 status))
          (is (= -32600 (get-in (json/parse-string body true) [:error :code])))))
      (testing "a bare non-object body is refused the same way (not a message)"
        (let [{:keys [status body]} (post-http (base-url server) "42")]
          (is (= 400 status))
          (is (= -32600 (get-in (json/parse-string body true) [:error :code])))))
      (testing "malformed JSON is an HTTP error status, not a 200 with an error object"
        (let [{:keys [status body]} (post-http (base-url server) "{not json")]
          (is (= 400 status))
          (is (= -32700 (get-in (json/parse-string body true) [:error :code])))))
      (testing "a single message is still accepted"
        (let [{:keys [status]} (post-http (base-url server) (stats-body))]
          (is (= 200 status))))
      (finally (.stop server 0)))))
