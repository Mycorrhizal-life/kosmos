(ns knowledgebase.transport.koine-test
  "F2c: HTTP CosmosHandler over streamable-HTTP MCP + loopback URL config."
  (:require [clojure.test :refer [deftest is testing]]
            [knowledgebase.cosmos :as c]
            [knowledgebase.dispatch :as d]
            [knowledgebase.koine :as koine]
            [knowledgebase.store.koine :as sk]
            [knowledgebase.topos :as topos]
            [knowledgebase.transport.http :as http]
            [knowledgebase.transport.koine :as tk]))

(def ^:private kid (topos/of "koine-http-kid"))
(def ^:private piece {:kind :payload :payload "remote http payload"
                      :demiourgos {:name "ada"}})
(def ^:private topos* (d/topos-of {} piece))

(def ^:private state
  (atom {:cosmos (c/admit c/empty-cosmos topos* piece)
         :noema {:model "fake-model" :embedder identity :sidecar-path nil :vectors {}}}))

(deftest url-handler-fetches-over-http-and-resolves
  (let [server (http/serve-mcp! state 0 "/mcp")
        port (.getPort (.getAddress server))
        url (str "http://127.0.0.1:" port "/mcp")]
    (try
      (let [h (sk/handler-from-config kid {:url url :policy :allow-all})]
        (is (koine/exists? h topos*))
        (is (= piece (koine/fetch h topos*)))
        (is (= [] (koine/links-from h topos*)))
        (is (nil? (koine/metadata h (topos/of "absent"))))
        (is (false? (koine/exists? h (topos/of "absent"))))
        (let [res (koine/resolve {kid h} (str "kosmos:" kid ":" topos*) {})]
          (is (= :ok (:status res)))
          (is (= piece (get-in res [:result :pieces topos*])))))
      (finally (.stop server 0)))))

(deftest url-entry-validation-is-loopback-only-and-xor-path
  (testing "non-loopback refused without escape"
    (is (thrown? clojure.lang.ExceptionInfo
                 (sk/handler-from-config kid {:url "http://example.com:7979/mcp"}))))
  (testing "malformed/both/neither refused naming config"
    (is (thrown? clojure.lang.ExceptionInfo
                 (sk/handler-from-config kid {})))
    (is (thrown? clojure.lang.ExceptionInfo
                 (sk/handler-from-config kid {:path "/tmp/x.edn" :url "http://127.0.0.1:1/mcp"})))
    (is (thrown? clojure.lang.ExceptionInfo
                 (sk/handler-from-config kid {:url "file:///tmp/x"}))))
  (testing "loopback URL accepted lazily"
    (let [h (sk/handler-from-config kid {:url "http://127.0.0.1:7979"})]
      (is (= :default (:name (koine/policy h)))))))
