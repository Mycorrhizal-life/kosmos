(ns knowledgebase.bundled-default-test
  "The F2c1 DEFAULT (2026-10-16): a PLAIN boot — no embedding env vars exported —
  gets the BUNDLED in-process backend as its embedding default when the
  provisioner's cache is present.

  THE RULE SINCE 2026-10-25 (one rule for every runtime): the session model is
  the id the REGISTRY advertises as its default, so the vector cache is keyed by
  the identity that commits to the model. An Ollama default that IS pinned
  therefore keys the cache by its pin rather than by the inert `<name>@unpinned`
  — the old behaviour, which no pinned request could match. A registry whose
  default has no digest to pin is unchanged: its default is already the inert
  key.

  Why its own namespace: the test that covers `mcp/build-state`'s embedding
  wiring lives in mcp_test.clj, which another workstream owns right now.

  Hermetic by construction: the three wiring tests inject a registry through
  build-state's `:embedding` seam, so they neither read the environment nor
  touch the disk. The integration test is GATED on the provisioned cache
  actually being present (it prints a SKIPPED line otherwise), because the
  thing it proves is 'this machine resolves the cache path with nothing set'."
  (:require [cheshire.core :as json]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.test :refer [deftest is testing]]
            [knowledgebase.embedding :as embedding]
            [knowledgebase.mcp :as mcp]
            [knowledgebase.transport.noema-client :as nc]
            [knowledgebase.transport.ort :as ort]))

;; --- stubs (test utilities, not production seams) ----------------------------

(def ^:private stub-vec [4.0 1.0 2.0 3.0])

(defrecord StubBackend [id cap]
  embedding/EmbeddingBackend
  (models [_] {id cap})
  (embed [_ _id texts] (mapv (fn [_] stub-vec) texts)))

(defn- stub-registry
  "A one-model registry whose default is the stub, carrying `runtime` — so the
  wiring tests can pose as the bundled backend (:onnxruntime) or as Ollama."
  [runtime]
  (let [id "stub-model@stubbed"]
    (embedding/registry [(->StubBackend id {:id id :name "stub-model" :runtime runtime
                                            :dim 4 :pooling :mean :normalize true
                                            :max-tokens 512})]
                        id)))

(defn- tool-call [ref tool args]
  (let [line (json/generate-string {"jsonrpc" "2.0" "id" 1 "method" "tools/call"
                                    "params" {"name" tool "arguments" args}})
        resp (json/parse-string (mcp/handle-line ref line) true)
        body (get-in resp [:result :content 0 :text])]
    (when body (edn/read-string body))))

;; --- the wiring ---------------------------------------------------------------

(deftest an-in-process-registry-default-becomes-the-session-default
  ;; the bundled backend (here: any :onnxruntime runtime) is preferred for the
  ;; OMITTED-model path — and under its PINNED id, never a bare key.
  (let [ref   (atom (mcp/build-state {:embedding (stub-registry :onnxruntime)}))
        emb   (get-in @ref [:noema :embedder])
        model (get-in @ref [:noema :model])]
    (is (= "stub-model@stubbed" model) "the session default IS the pinned id")
    (is (embedding/pinned? model))
    (is (= [stub-vec] (emb ["anything"]))
        "…and the embedder is the in-process backend, not the Ollama client")))

(deftest an-ollama-default-keys-the-cache-by-its-advertised-pin
  ;; THE RULE IS ONE: the session model is the id the REGISTRY advertises as its
  ;; default, for ANY runtime — the vector cache is keyed by the identity that
  ;; commits to the model, and a key that no pinned request can match is the bug
  ;; (measured 2026-10-25 on a GPU row: 200 Ollama vectors sat under
  ;; `bge-m3@unpinned` while kb_stats advertised `bge-m3@f0761313…`, so a semantic
  ;; call NAMING the pin looked under the pin, found nothing, and re-embedded).
  ;;
  ;; The HTTP client is untouched: this is the cache KEY, not the transport.
  (let [ref (atom (mcp/build-state {:embedding (stub-registry :ollama)}))]
    (is (= "stub-model@stubbed" (get-in @ref [:noema :model]))
        "the session default IS the advertised pin, whatever the runtime")
    (is (embedding/pinned? (get-in @ref [:noema :model])))
    (is (= (nc/default-url) (get-in @ref [:noema :url]))
        "…while the Ollama HTTP client is still the embedder's transport")))

(deftest an-unpinned-ollama-default-keeps-the-inert-key
  ;; The half of the old rule that still holds: when the registry has NO digest
  ;; to pin, its default is already the inert `<name>@unpinned`, so the session
  ;; model is byte-identical to before — and a PINNED id still never reuses an
  ;; unpinned entry (`noema_cache_key_test` pins the reuse rule).
  (let [unpinned (embedding/unpinned-id "stub-model")
        ref      (atom (mcp/build-state {:embedding (assoc (stub-registry :ollama)
                                                          :default unpinned)}))]
    (is (= unpinned (get-in @ref [:noema :model])))
    (is (embedding/unpinned? (get-in @ref [:noema :model])))))

(deftest kb_stats-advertises-the-wired-default
  (let [ref (atom (mcp/build-state {:embedding (stub-registry :onnxruntime)}))]
    (is (contains? (:models (tool-call ref "kb_stats" {})) "stub-model@stubbed"))
    (is (= "stub-model@stubbed" (embedding/default-id (get-in @ref [:noema :embedding]))))))

;; --- the live default (gated on the provisioned cache) ------------------------

(deftest a-plain-boot-with-a-provisioned-cache-embeds-in-process
  ;; NO embedding env var is read here: `mcp/build-state {}` resolves whatever
  ;; the backend's own precedence resolves, exactly as a plain server boot does.
  (if-not (.isDirectory (io/file (ort/conventional-model-dir)))
    (println "bundled-default SKIPPED: nothing provisioned at"
             (ort/conventional-model-dir) "— run scripts/kb_embed_provision.clj")
    (let [ref   (atom (mcp/build-state {}))
          reg   (get-in @ref [:noema :embedding])
          model (get-in @ref [:noema :model])
          emb   (get-in @ref [:noema :embedder])
          v     (first (emb ["a short sentence"]))]
      (is (= "bge-small-en-v1.5" (:name (embedding/capability-for reg model)))
          "the decided bundled default resolved from the cache, with nothing set")
      (is (embedding/pinned? model) "keyed by the PINNED id, never a bare key")
      (is (= 384 (count v)))
      (is (every? #(Double/isFinite (double %)) v))
      (is (< (Math/abs (- 1.0 (Math/sqrt (reduce + (map #(* (double %) (double %)) v)))))
             1.0e-9)
          "L2 unit norm, the same shape the gated ort suite asserts")
      (testing "the advertised registry carries the same pin"
        (is (= model (embedding/default-id reg)))
        (is (contains? (:models (tool-call ref "kb_stats" {})) model)))
      (testing "and it is explicitly the bundled runtime"
        (is (= [:bundled :onnxruntime] (:labels (embedding/capability-for reg model))))))))
