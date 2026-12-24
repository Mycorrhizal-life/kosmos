(ns knowledgebase.http-auth-test
  "Optional static Bearer authentication, the Origin guard and the guarded bind
  for BOTH HTTP adapters (transport/http JSON-RPC and facade serve! EDN)."
  (:require [cheshire.core :as json]
            [clojure.edn :as edn]
            [clojure.test :refer [deftest is testing]]
            [knowledgebase.cosmos :as c]
            [knowledgebase.facade :as f]
            [knowledgebase.transport.auth :as auth]
            [knowledgebase.transport.http :as http])
  (:import (java.io StringWriter)
           (java.net URI)
           (java.net.http HttpClient HttpRequest HttpRequest$BodyPublishers
                          HttpResponse$BodyHandlers)))

(def ^:private token "s3cr3t-token-value")

(def ^:private mcp-ref
  (atom {:cosmos c/empty-cosmos
         :noema  {:model "fake-model" :embedder identity
                  :sidecar-path nil :vectors {}}}))

(def ^:private edns-ref (atom c/empty-cosmos))

(defn- send-http+
  "POSTs `body` with an arbitrary `headers` map ({:authorization ... :origin ...}).
  Returns {:status N :body STRING}."
  [url ^String body {:keys [authorization origin]}]
  (let [client  (HttpClient/newHttpClient)
        builder (-> (HttpRequest/newBuilder (URI/create url))
                    (.header "Content-Type" "application/json")
                    (.POST (HttpRequest$BodyPublishers/ofByteArray
                            (.getBytes body "UTF-8"))))
        builder (cond-> builder
                  authorization (.header "Authorization" authorization)
                  origin        (.header "Origin" origin))
        resp (.send client (.build builder) (HttpResponse$BodyHandlers/ofString))]
    {:status (.statusCode resp) :body (.body resp)}))

(defn- send-http
  "The 3-arity the older tests use: `authorization` is the only extra header."
  [url body authorization]
  (send-http+ url body {:authorization authorization}))

(defn- admit-body []
  (json/generate-string
   {"jsonrpc" "2.0" "id" 1 "method" "tools/call"
    "params" {"name" "kb_admit"
              "arguments" {"piece" {"kind" "payload" "payload" "top-secret"}}}}))

(defn- stats-body []
  (json/generate-string
   {"jsonrpc" "2.0" "id" 2 "method" "tools/call"
    "params" {"name" "kb_stats" "arguments" {}}}))

(defn- edns-stats-body []
  (pr-str {:op :cosmos.stats}))

(defn- allowed-origin?
  "The predicate under test, resolved at CALL time so this namespace still loads
  before the var exists (the RED half of its cycle). `::not-implemented` when it
  is still missing, so the assertions below fail as assertions rather than as a
  nil-invocation error. Once the implementation lands this is the same var both
  adapters call."
  [origin host]
  (if-some [f (requiring-resolve 'knowledgebase.transport.auth/allowed-origin?)]
    (f origin host)
    ::not-implemented))

;; --- auth unit surface --------------------------------------------------------

(deftest loopback-host-unit
  (is (auth/loopback-host? "localhost"))
  (is (auth/loopback-host? "127.0.0.1"))
  (is (auth/loopback-host? "127.0.0.5"))
  (is (auth/loopback-host? "::1"))
  (is (auth/loopback-host? "[::1]"))
  (is (not (auth/loopback-host? "0.0.0.0")))
  (is (not (auth/loopback-host? nil)))
  (is (not (auth/loopback-host? "")))
  (is (not (auth/loopback-host? "example.com"))))

(deftest allowed-origin-unit
  (testing "an ABSENT or blank Origin is allowed — no browser sent it"
    (is (true? (allowed-origin? nil "localhost:18080")))
    (is (true? (allowed-origin? "" "localhost:18080")))
    (is (true? (allowed-origin? "   " "localhost:18080"))))
  (testing "a LOOPBACK origin is allowed whatever the port (it is still the local host)"
    (is (true? (allowed-origin? "http://localhost:3000" "localhost:18080")))
    (is (true? (allowed-origin? "http://127.0.0.1:3000" "localhost:18080")))
    (is (true? (allowed-origin? "http://127.0.0.5:9" "localhost:18080")))
    (is (true? (allowed-origin? "http://[::1]:3000" "localhost:18080"))))
  (testing "the request's OWN origin is allowed (a same-origin page, e.g. a dashboard)"
    (is (true? (allowed-origin? "http://localhost:18080" "localhost:18080")))
    (is (true? (allowed-origin? "https://kb.example.com" "kb.example.com")))
    (is (true? (allowed-origin? "https://kb.example.com:8443" "kb.example.com:8443"))))
  (testing "everything else is refused"
    (is (false? (allowed-origin? "https://evil.example" "localhost:18080")))
    (is (false? (allowed-origin? "http://evil.example:18080" "localhost:18080")))
    (is (false? (allowed-origin? "null" "localhost:18080")))
    (is (false? (allowed-origin? "not a uri" "localhost:18080")))
    (is (false? (allowed-origin? "https://" "localhost:18080")))
    (is (false? (allowed-origin? "https://kb.example.com" nil)))))

(deftest authorized-unit
  (testing "no configured token disables auth"
    (is (auth/authorized? nil nil))
    (is (auth/authorized? "whatever" ""))
    (is (auth/authorized? "Bearer anything" nil)))
  (testing "exact Bearer match required when a token is configured"
    (is (auth/authorized? (str "Bearer " token) token))
    (is (not (auth/authorized? (str "Bearer wrong") token)))
    (is (not (auth/authorized? token token)))
    (is (not (auth/authorized? nil token)))
    (is (not (auth/authorized? "" token)))))

(deftest assert-bind-allowed-unit
  (testing "loopback is always allowed"
    (is (nil? (auth/assert-bind-allowed! "localhost" nil)))
    (is (nil? (auth/assert-bind-allowed! "127.0.0.1" nil))))
  (testing "non-loopback with a token is allowed"
    (is (nil? (auth/assert-bind-allowed! "0.0.0.0" token)))
    (is (nil? (auth/assert-bind-allowed! "example.com" token))))
  (testing "non-loopback without a token refuses, naming the env vars"
    (is (thrown-with-msg? clojure.lang.ExceptionInfo #"KB_AUTH_TOKEN"
                          (auth/assert-bind-allowed! "0.0.0.0" nil)))
    (is (thrown-with-msg? clojure.lang.ExceptionInfo #"KB_HTTP_HOST"
                          (auth/assert-bind-allowed! "example.com" nil)))))

;; --- transport/http (JSON-RPC over HTTP) --------------------------------------

(deftest mcp-http-no-token-still-succeeds
  (let [server (http/serve-mcp! mcp-ref 0 "/mcp")
        url    (str "http://localhost:" (.getPort (.getAddress server)) "/mcp")]
    (try
      (let [{:keys [status body]} (send-http url (stats-body) nil)]
        (is (= 200 status))
        (is (false? (-> (json/parse-string body true) :result :isError))))
      (finally (.stop server 0)))))

(deftest mcp-http-token-gates-requests
  (let [server (http/serve-mcp! mcp-ref 0 "/mcp" {:auth-token token})
        url    (str "http://localhost:" (.getPort (.getAddress server)) "/mcp")]
    (try
      (testing "missing header refused 401"
        (let [{:keys [status body]} (send-http url (stats-body) nil)]
          (is (= 401 status))
          (is (= {:jsonrpc "2.0" :id nil
                  :error {:code -32001 :message "unauthorized"}}
                 (json/parse-string body true)))
          (is (not (clojure.string/includes? body token)))))
      (testing "wrong token refused 401"
        (let [{:keys [status]} (send-http url (stats-body) "Bearer wrong-token")]
          (is (= 401 status))))
      (testing "exact Bearer token succeeds"
        (let [{:keys [status body]} (send-http url (stats-body) (str "Bearer " token))]
          (is (= 200 status))
          (is (false? (-> (json/parse-string body true) :result :isError)))
          (is (not (clojure.string/includes? body token)))))
      (finally (.stop server 0)))))

(deftest mcp-http-401-does-not-mutate-state
  (let [server (http/serve-mcp! mcp-ref 0 "/mcp" {:auth-token token})
        url    (str "http://localhost:" (.getPort (.getAddress server)) "/mcp")]
    (try
      (let [{:keys [status]} (send-http url (admit-body) "Bearer wrong-token")]
        (is (= 401 status)))
      (is (zero? (count (:hyle (:cosmos @mcp-ref))))
          "a refused write must not touch the cosmos")
      ;; and a properly authorized call still works afterwards
      (let [{:keys [status body]} (send-http url (admit-body) (str "Bearer " token))]
        (is (= 200 status))
        (is (false? (-> (json/parse-string body true) :result :isError))))
      (is (= 1 (count (:hyle (:cosmos @mcp-ref)))))
      (finally (.stop server 0)))))

;; --- facade serve! (EDN over HTTP) --------------------------------------------

(deftest facade-no-token-still-succeeds
  (let [server (f/serve! edns-ref 0)
        url    (str "http://localhost:" (.getPort (.getAddress server)) "/kb")]
    (try
      (let [{:keys [status body]} (send-http url (pr-str {:op :cosmos.stats}) nil)]
        (is (= 200 status))
        (is (= :ok (:status (edn/read-string body)))))
      (finally (.stop server 0)))))

(deftest facade-token-gates-requests
  (let [server (f/serve! edns-ref 0 {:auth-token token})
        url    (str "http://localhost:" (.getPort (.getAddress server)) "/kb")]
    (try
      (testing "missing header refused 401"
        (let [{:keys [status body]} (send-http url (pr-str {:op :cosmos.stats}) nil)]
          (is (= 401 status))
          (is (= {:status :error :cause :unauthorized} (edn/read-string body)))
          (is (not (clojure.string/includes? body token)))))
      (testing "wrong token refused 401"
        (let [{:keys [status body]} (send-http url (pr-str {:op :cosmos.stats})
                                               "Bearer wrong-token")]
          (is (= 401 status))
          (is (= {:status :error :cause :unauthorized} (edn/read-string body)))))
      (testing "exact Bearer token succeeds"
        (let [{:keys [status body]} (send-http url (pr-str {:op :cosmos.stats})
                                               (str "Bearer " token))]
          (is (= 200 status))
          (is (= :ok (:status (edn/read-string body))))
          (is (not (clojure.string/includes? body token)))))
      (finally (.stop server 0)))))

(deftest facade-origin-is-validated
  (let [server (f/serve! edns-ref 0)
        port   (.getPort (.getAddress server))
        url    (str "http://localhost:" port "/kb")]
    (try
      (testing "a FOREIGN origin cannot drive the EDN endpoint either (the same MUST)"
        (doseq [origin ["https://evil.example" "http://evil.example:18080" "null"]]
          (let [{:keys [status body]} (send-http+ url (edns-stats-body) {:origin origin})]
            (is (= 403 status) (str "origin " origin " must be refused"))
            (is (= {:status :error :cause :forbidden-origin} (edn/read-string body))))))
      (testing "an ABSENT Origin still works (curl, the UAT harness, the drivers)"
        (let [{:keys [status body]} (send-http+ url (edns-stats-body) {})]
          (is (= 200 status))
          (is (= :ok (:status (edn/read-string body))))))
      (testing "the endpoint's own origins still work"
        (doseq [origin [(str "http://localhost:" port) (str "http://127.0.0.1:" port)]]
          (let [{:keys [status body]} (send-http+ url (edns-stats-body) {:origin origin})]
            (is (= 200 status))
            (is (= :ok (:status (edn/read-string body)))))))
      (finally (.stop server 0)))))

(deftest origin-precedes-the-credential
  (testing "on /mcp: the Origin answer comes BEFORE the bearer answer, and cannot be bought"
    (let [server (http/serve-mcp! mcp-ref 0 "/mcp" {:auth-token token})
          url    (str "http://localhost:" (.getPort (.getAddress server)) "/mcp")]
      (try
        ;; the three orderings that discriminate: with a token CONFIGURED, a
        ;; credential-first implementation would answer 401 here, not 403
        (let [{:keys [status]} (send-http+ url (stats-body) {:origin "https://evil.example"})]
          (is (= 403 status) "foreign origin, NO credential: origin first ⇒ 403, not 401"))
        (let [{:keys [status]} (send-http+ url (stats-body)
                                           {:origin "https://evil.example"
                                            :authorization "Bearer wrong-token"})]
          (is (= 403 status) "foreign origin, WRONG credential ⇒ still 403"))
        (let [{:keys [status]} (send-http+ url (stats-body)
                                           {:origin "https://evil.example"
                                            :authorization (str "Bearer " token)})]
          (is (= 403 status) "a VALID credential does not buy a foreign origin past the guard"))
        ;; and the credential answers are still reachable, so the 403s above are
        ;; not simply "everything is refused"
        (let [{:keys [status]} (send-http+ url (stats-body) {:authorization "Bearer wrong-token"})]
          (is (= 401 status) "absent origin + wrong credential ⇒ 401"))
        (let [{:keys [status]} (send-http+ url (stats-body)
                                           {:authorization (str "Bearer " token)})]
          (is (= 200 status) "absent origin + valid credential ⇒ 200"))
        (finally (.stop server 0)))))
  (testing "on /kb: the same ordering, with the EDN refusal shape"
    (let [server (f/serve! edns-ref 0 {:auth-token token})
          port   (.getPort (.getAddress server))
          url    (str "http://localhost:" port "/kb")]
      (try
        (let [{:keys [status body]} (send-http+ url (edns-stats-body) {:origin "https://evil.example"})]
          (is (= 403 status) "foreign origin, NO credential: origin first ⇒ 403, not 401")
          (is (= {:status :error :cause :forbidden-origin} (edn/read-string body))
              "the facade's refusal is EDN, not the MCP adapter's JSON-RPC code"))
        (let [{:keys [status]} (send-http+ url (edns-stats-body)
                                           {:origin "https://evil.example"
                                            :authorization (str "Bearer " token)})]
          (is (= 403 status) "a VALID credential does not buy a foreign origin past the guard"))
        (let [{:keys [status body]} (send-http+ url (edns-stats-body)
                                                {:authorization "Bearer wrong-token"})]
          (is (= 401 status) "absent origin + wrong credential ⇒ 401")
          (is (= {:status :error :cause :unauthorized} (edn/read-string body))))
        (let [{:keys [status]} (send-http+ url (edns-stats-body)
                                           {:authorization (str "Bearer " token)})]
          (is (= 200 status) "absent origin + valid credential ⇒ 200"))
        (finally (.stop server 0))))))

(deftest token-never-written-to-stdout-or-stderr
  (let [out (StringWriter.) err (StringWriter.)]
    (binding [*out* out *err* err]
      (let [server (f/serve! edns-ref 0 {:auth-token token})
            url    (str "http://localhost:" (.getPort (.getAddress server)) "/kb")]
        (try
          (send-http url (pr-str {:op :cosmos.stats}) nil)
          (send-http url (pr-str {:op :cosmos.stats}) (str "Bearer " token))
          (finally (.stop server 0)))))
    (is (not (clojure.string/includes? (str out) token)))
    (is (not (clojure.string/includes? (str err) token)))))

(deftest bind-guard-refuses-non-loopback-without-token
  (is (thrown-with-msg? clojure.lang.ExceptionInfo #"KB_AUTH_TOKEN"
                        (http/serve-mcp! mcp-ref 0 "/mcp" {:bind-host "0.0.0.0"})))
  (is (thrown-with-msg? clojure.lang.ExceptionInfo #"KB_AUTH_TOKEN"
                        (f/serve! edns-ref 0 {:bind-host "0.0.0.0"}))))
