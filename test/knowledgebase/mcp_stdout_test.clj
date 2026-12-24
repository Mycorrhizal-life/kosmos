(ns knowledgebase.mcp-stdout-test
  "Stdout purity for the STDIO MCP server (ISO 27002 R7 fallout): stdout is
  newline-delimited JSON-RPC and NOTHING else. A single stray non-JSON line —
  e.g. an informational log emitted MID-SESSION by a metadata-mode write
  promotion — corrupts the protocol stream for any host reading stdout.

  This test reproduces the real `-main` loop (handle each line, print the
  reply to *out*) with *out* and *err* captured, drives a sequence that
  includes the metadata-mode index derivation AND the write promotion, and
  asserts that every stdout line parses as JSON-RPC while the informational
  text lands on *err*."
  (:require [cheshire.core :as json]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [knowledgebase.cosmos :as c]
            [knowledgebase.dispatch :as d]
            [knowledgebase.mcp :as mcp]
            [knowledgebase.store :as store]
            [knowledgebase.store.edn :as stedn]
            [knowledgebase.store.enfilade :as se])
  (:import (java.io StringWriter)
           (java.nio.file Files)))

;; --- metadata-mode fixture (mirrors knowledgebase.metadata-test) ----------------

(defn- tmpdir []
  (str (Files/createTempDirectory "kb-stdout"
                                  (make-array java.nio.file.attribute.FileAttribute 0))))

(def ^:private piece
  {:kind :note
   :payload "transclusion is the same content knowably in more than one place"
   :demiourgos {:name "ada"}})

(defn- fixture []
  (let [pa  (assoc piece :payload "alpha payload about enfilades")
        pb  (assoc piece :payload "beta payload about zippers"
                     :demiourgos {:name "bob"})
        a   (d/topos-of {} pa)
        b   (d/topos-of {} pb)
        pd  {:kind :syntagma :payload "doc"
             :demiourgos {:name "ada"}
             :sequence [a b]}
        doc (d/topos-of {} pd)]
    (-> c/empty-cosmos
        (c/admit a pa)
        (c/admit b pb)
        (c/admit doc pd)
        (c/link a b)
        (as-> kk (c/methexis kk a)))))

(defn- metadata-ref
  "A metadata-mode server state over an on-disk cosmos + enfilade artifacts."
  []
  (let [cosmos (fixture)
        path   (str (tmpdir) "/cosmos.edn")]
    (store/save! (stedn/edn-store path) cosmos)
    (se/build-from-cosmos! path cosmos)
    (atom (mcp/build-state {:cosmos-path path :enfilade "metadata"}))))

(defn- request [id name args]
  {"jsonrpc" "2.0" "id" id "method" "tools/call"
   "params" {"name" name "arguments" args}})

;; --- the guard ------------------------------------------------------------------

(deftest stdio-transcript-carries-only-json-rpc
  (let [ref (metadata-ref)
        out (StringWriter.)
        err (StringWriter.)]
    ;; the exact -main loop: reply lines go to *out*, everything else *err*
    (binding [*out* out *err* err]
      (doseq [req [(request 1 "kb_search" {"query" "enfilades"})
                   (request 2 "kb_admit" {"piece" {:kind :note
                                                   :payload "stdout probe"}})]]
        (when-some [l (mcp/handle-line ref (json/generate-string req))]
          (println l)
          (flush))))
    (let [written (remove str/blank? (str/split-lines (str out)))]
      (testing "every stdout line is a well-formed JSON-RPC message"
        (is (= 2 (count written))
            (str "expected exactly the two protocol replies, got: " (pr-str written)))
        (doseq [l written]
          (let [parsed (try (json/parse-string l true)
                            (catch Exception _ ::not-json))]
            (is (not= ::not-json parsed)
                (str "non-JSON line on the protocol channel: " (pr-str l)))
            (is (= "2.0" (:jsonrpc parsed))
                (str "stdout line is not JSON-RPC: " (pr-str l)))
            (is (contains? parsed :id) (str "reply without id: " (pr-str l))))))
      (testing "the informational metadata-mode logs land on *err* only"
        (is (str/includes? (str err) "metadata mode: deriving lexical index")
            (str "index-derivation log missing from stderr: " (str err)))
        (is (str/includes? (str err) "metadata mode: write promotion")
            (str "write-promotion log missing from stderr: " (str err)))))))
