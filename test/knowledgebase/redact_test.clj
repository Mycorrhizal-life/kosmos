(ns knowledgebase.redact-test
  "ISO 27002 R7 (8.28 / 5.14): error output must not disclose internal
  filesystem paths or backend URLs to callers. The redaction happens ONLY at
  the sites where an exception MESSAGE is placed into an error payload —
  user CONTENT (piece payloads) is never walked or rewritten.

  These tests are the regression guard for both halves of that contract:
  the leaked-text cases (paths/URLs scrubbed) and the content-preservation
  case (payloads byte-identical)."
  (:require [cheshire.core :as json]
            [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [knowledgebase.cosmos :as c]
            [knowledgebase.dispatch :as d]
            [knowledgebase.mcp :as mcp]
            [knowledgebase.redact :as redact]
            [knowledgebase.topos :as topos]
            [knowledgebase.store.edn :as edn-store])
  (:import (java.io StringWriter)
           (java.nio.file Files)))

;; --- helpers -------------------------------------------------------------------

(defn- temp-dir []
  (str (Files/createTempDirectory "kb-redact-test"
                                  (make-array java.nio.file.attribute.FileAttribute 0))))

(defn- tool-call
  "Drives one MCP tools/call through handle-line and returns the parsed reply."
  ([ref tool args] (tool-call ref tool args nil))
  ([ref tool args id]
   (json/parse-string
    (mcp/handle-line ref (json/generate-string
                          {"jsonrpc" "2.0" "id" (or id 1)
                           "method"  "tools/call"
                           "params"  {"name" tool "arguments" args}}))
    true)))

(defn- result-text [resp]
  (-> resp :result :content first :text))

(defn- boom-embedder
  "Stands in for an unreachable Ollama: the message carries the backend URL."
  [_texts]
  (throw (ex-info "cannot reach ollama at http://localhost:11434/api/embeddings: boom"
                  {:url "http://localhost:11434"})))

;; --- 1. unit: the two scrubbed shapes ------------------------------------------

(deftest absolute-paths-and-urls-are-replaced
  (testing "absolute POSIX paths (>= 2 segments) -> <path>"
    (is (= "<path>" (redact/message "/home/example/KnowledgeBase/target/x.edn")))
    (is (= "<path>" (redact/message "/tmp/kb-sql-1234.lock"))))
  (testing "scheme-bearing URLs -> <url>"
    (is (= "<url>" (redact/message "http://localhost:11434/api/embeddings")))
    (is (= "<url>" (redact/message "https://example.com/a/b")))
    ;; a JDBC URL embeds an absolute path; URL wins (applied first) so no
    ;; path fragment survives
    (is (= "<url>" (redact/message "jdbc:sqlite:/tmp/a/b.db")))
    (is (not (str/includes? (redact/message "jdbc:sqlite:/tmp/a/b.db") "/tmp")))))

(deftest conservative-leaves-prose-and-relative-paths-alone
  (testing "relative paths, single segments and ordinary prose are byte-identical"
    (is (= "docs/MCP.md" (redact/message "docs/MCP.md")))
    (is (= "src/clojure/knowledgebase/mcp.clj"
           (redact/message "src/clojure/knowledgebase/mcp.clj")))
    (is (= "either/or/both" (redact/message "either/or/both")))
    (is (= "/etc" (redact/message "/etc")))
    (is (= "bad query: expected a term" (redact/message "bad query: expected a term")))
    (is (= "no-store-configured" (redact/message "no-store-configured"))))
  (testing "nil and non-strings pass through untouched"
    (is (nil? (redact/message nil)))
    (is (= 42 (redact/message 42)))
    (is (= :keyword (redact/message :keyword)))
    (is (= {:a "x/y/z"} (redact/message {:a "x/y/z"})))))

(deftest diagnostic-words-survive-the-scrub
  (testing "word boundaries: prose around a URL survives; the URL collapses whole"
    (is (= "cannot reach ollama at <url>: boom"
           (redact/message "cannot reach ollama at http://localhost:11434/api/embeddings: boom")))
    ;; TRADE-OFF (explicit): a URL is collapsed WHOLE, host included, so no
    ;; host of an internal backend can leak; the trailing prose survives.
    (is (= "see <url> and the doc in docs/MCP.md"
           (redact/message "see https://example.com/a/b and the doc in docs/MCP.md")))))

;; --- 3. integration: a failing persist never leaks its path ---------------------

(deftest failing-persist-redacts-the-path-but-logs-it-locally
  (let [dir     (temp-dir)
        ;; the cosmos path's PARENT is a regular FILE, so the atomic temp
        ;; write fails with a FileNotFoundException naming the absolute path
        blocker (str dir "/blocker")
        _       (spit blocker "not a directory")
        bad     (str blocker "/cosmos.edn")
        ref     (atom {:cosmos c/empty-cosmos
                       :noema  {}
                       :store  (edn-store/edn-store bad)})
        err     (StringWriter.)
        out     (StringWriter.)
        resp    (binding [*out* out *err* err]
                  (tool-call ref "kb_persist" {}))]
    (is (true? (-> resp :result :isError)) "a broken store must fail honestly")
    (let [text (result-text resp)]
      (is (not (str/includes? text dir))
          (str "absolute path leaked into the error payload: " text))
      (is (not (str/includes? text "/"))
          (str "a bare slash survived redaction: " text))
      (is (str/includes? text "<path>")
          (str "the redaction placeholder should mark the scrubbed detail: " text)))
    ;; debuggability survives on stderr: the FULL unredacted message is there
    (is (str/includes? (str err) dir)
        (str "stderr must carry the raw detail for local debugging: " (str err)))
    ;; ...and stdout stayed pristine (the JSON-RPC wire is stdout)
    (is (= "" (str out)) (str "stdout was polluted: " (str out)))))

;; --- 4. integration: the embedder-degraded contract SURVIVES --------------------

(deftest embedder-degraded-contract-survives-the-scrub
  (let [src    (topos/of "radice")
        piece  {:kind :payload :payload "alpha docuverse"
                :demiourgos {:name "autore"}}
        ref    (atom {:cosmos (c/admit c/empty-cosmos src piece)
                      :noema  {:model        "fake-model"
                               :url          "http://localhost:11434"
                               :embedder     boom-embedder
                               :sidecar-path nil
                               :vectors      {}}})
        err    (StringWriter.)
        resp   (binding [*err* err]
                 (tool-call ref "kb_search"
                            {"query" "alpha" "mode" "semantic" "warm" true}))
        body   (edn/read-string (result-text resp))]
    (is (false? (-> resp :result :isError)) "degradation is not an error")
    (is (true? (:degraded body)) "the loud degrade flag survives")
    (is (= "cannot reach ollama at <url>: boom" (:cause body))
        "the readable words survive; the raw URL is gone")
    (is (not (str/includes? (str (:cause body)) "http://"))
        "no scheme survives in the cause")
    (is (str/includes? (str err) "http://localhost:11434")
        "stderr still carries the raw backend URL for the operator")))

;; --- 5. content preservation: redaction NEVER touches payloads ------------------

(deftest payload-content-is-returned-byte-identical
  (let [payload (str "asset at /home/example/KnowledgeBase/target/secret.edn "
                     "fetched from http://internal.backend:9999/api/x?q=1")
        piece   {:kind :payload :payload payload
                 :demiourgos {:name "autore"}}
        t       (d/topos-of nil piece)
        ref     (atom {:cosmos (c/admit c/empty-cosmos t piece)
                       :noema  {}})
        err     (StringWriter.)
        resp    (binding [*err* err]
                  (tool-call ref "kb_hyle_get" {"topos" t}))
        body    (:piece (edn/read-string (result-text resp)))]
    (is (false? (-> resp :result :isError)))
    (is (= payload (:payload body))
        "user content must survive redaction byte-identical")
    (is (str/includes? (:payload body) "/home/example/KnowledgeBase/target/secret.edn"))
    (is (str/includes? (:payload body) "http://internal.backend:9999/api/x?q=1"))
    (is (= "" (str err)) "a successful read logs nothing")))

;; --- 6. stdout purity -----------------------------------------------------------

(deftest erroring-call-writes-nothing-to-stdout
  (let [dir     (temp-dir)
        blocker (str dir "/blocker")
        _       (spit blocker "not a directory")
        ref     (atom {:cosmos c/empty-cosmos
                       :noema  {}
                       :store  (edn-store/edn-store (str blocker "/cosmos.edn"))})
        out     (StringWriter.)
        err     (StringWriter.)]
    (binding [*out* out *err* err]
      (tool-call ref "kb_persist" {}))
    (is (= "" (str out))
        "the stdio MCP wire is stdout: a stray byte corrupts JSON-RPC")
    (is (str/includes? (str err) "kb: internal error:")
        "the detail went to stderr, prefixed and locatable")))

;; --- 7. demiourgia catch-all (write path) ---------------------------------------

(deftest demiourgia-catch-all-redacts-and-logs-locally
  ;; The write path's catch-all returned (:exception (.getMessage e)) raw and
  ;; mcp passes demiourgia responses through untouched, so a throwing write op
  ;; leaked its message (paths/URLs) straight to the caller.
  (let [dir  "/home/example/KnowledgeBase/target/leak.edn"
        boom (fn [& _]
               (throw (ex-info (str "cannot open " dir
                                    " while embedding http://localhost:11434/api/x")
                               {})))
        ref  (atom {:cosmos c/empty-cosmos :noema {}})
        err  (StringWriter.)
        resp (binding [*err* err]
               (with-redefs [d/topos-of boom]
                 (tool-call ref "kb_admit"
                            {"piece" {:kind :payload :payload "x"}})))
        text (result-text resp)]
    (is (true? (-> resp :result :isError)) "a throwing write op is an honest error")
    (is (not (str/includes? text dir)) (str "path leaked from demiourgia: " text))
    (is (not (str/includes? text "http://")) (str "URL leaked from demiourgia: " text))
    (is (str/includes? text "<path>") (str "placeholder missing: " text))
    (is (str/includes? text "cannot open") (str "diagnostic words lost: " text))
    (is (str/includes? (str err) dir)
        (str "stderr must carry the raw detail: " (str err)))))
