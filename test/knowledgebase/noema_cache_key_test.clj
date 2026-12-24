(ns knowledgebase.noema-cache-key-test
  "The vector cache is keyed by a NORMALIZED model id — the one id that names a
  model everywhere: the registry's advertisement, the `[:noema :vectors]` /
  `[:noema :truncation]` caches, and the ANN graph's own `:model`.

  The defect this pins (AGENTS.md's limitations list, the legacy-sidecar-keys
  bullet): the REGISTRY always advertises a
  normalized id (`<name>@unpinned` when no digest is pinned — noema_client.clj's
  `ollama-backend`), while the session default was the BARE `nc/default-model`
  and the sidecar's keys were read verbatim. So the id the cache was keyed by was
  not an id the registry serves, and a pre-F2c1 sidecar's vectors were not found.

  A legacy deployment must REUSE the vectors it already has — not re-embed the
  whole corpus for the same model — and a PINNED request must never reuse an
  unpinned entry. Both are asserted here."
  (:require [cheshire.core :as json]
            [clojure.edn :as edn]
            [clojure.test :refer [deftest is testing]]
            [knowledgebase.cosmos :as c]
            [knowledgebase.embedding :as embedding]
            [knowledgebase.mcp :as mcp]
            [knowledgebase.store.edn :as edn-store]
            [knowledgebase.transport.noema-client :as nc])
  (:import (java.io File)))

(defn- tmp-cosmos []
  (let [f (File/createTempFile "noema-cache-key" ".edn")]
    (.deleteOnExit f)
    (spit f (pr-str c/empty-cosmos))
    (.getPath f)))

(defn- legacy-id
  "The bare name a pre-F2c1 deployment used as a model key, and the inert id it
  normalizes to."
  []
  (nc/default-model))

(defn- ollama-only
  "A registry serving ONE Ollama backend with no pinned digest: this is the
  deployment the legacy keys came from, and it advertises `<name>@unpinned`.
  Injecting it keeps the test independent of whatever is provisioned on the
  machine."
  []
  (embedding/registry [(nc/ollama-backend {})]))

(defn- state [path]
  (atom (mcp/build-state {:cosmos-path path :embedding (ollama-only)})))

(deftest the-session-model-key-is-an-id-the-registry-serves
  (testing "`[:noema :model]` drives the registry lookup AND keys the cache"
    (let [noema (:noema @(state (tmp-cosmos)))]
      (is (some? (embedding/backend-for (:embedding noema) (:model noema)))
          "the session model must be an id the registry actually serves — the
           BARE Ollama default is not one (the registry serves `<name>@unpinned`)
           and every `backend-for` lookup by it answered nil")
      (is (= (embedding/unpinned-id (legacy-id)) (:model noema))
          "the bare legacy name is read as the inert id"))))

(deftest a-legacy-bare-sidecar-key-is-read-as-the-inert-id
  (let [path (tmp-cosmos)]
    (edn-store/save-sidecar! (edn-store/sidecar-path path)
                             {:vectors {(legacy-id) {"aaaa" [0.25 0.5]}} :ann nil})
    (let [noema (:noema @(state path))
          inert (embedding/unpinned-id (legacy-id))]
      (testing "a pre-F2c1 sidecar keyed by the bare name"
        (is (contains? (:vectors noema) inert)
            "is read under the inert id, so the session key finds it")
        (is (not (contains? (:vectors noema) (legacy-id)))
            "and no bare key survives in the cache: one key per model")))))

(deftest a-legacy-sidecars-vectors-are-REUSED-not-refilled
  ;; The point of the tolerance, and the guard on it: the same model's vectors
  ;; must still be FOUND. The embedder is counted, so a silent refill cannot
  ;; pass this.
  (let [path (tmp-cosmos)
        topo "aaaa"]
    (edn-store/save-sidecar! (edn-store/sidecar-path path)
                             {:vectors {(legacy-id) {topo [0.25 0.5]}} :ann nil})
    (let [ref   (state path)
          calls (atom 0)]
      (swap! ref assoc-in [:noema :embedder]
             (fn [texts] (swap! calls inc) (mapv (constantly [0.25 0.5]) texts)))
      (swap! ref assoc :cosmos
             (c/admit c/empty-cosmos topo
                      {:kind :payload :payload "alpha" :demiourgos {:name "g"}}))
      (let [body (-> (mcp/handle-line ref (json/generate-string
                                           {"jsonrpc" "2.0" "id" 1 "method" "tools/call"
                                            "params" {"name" "kb_embed" "arguments" {}}}))
                     (json/parse-string true) :result :content first :text edn/read-string)]
        (is (zero? @calls) "the vectors were found: the embedder was never called")
        (is (= 1 (:covered body)) "and the piece is reported as covered")))))

(deftest a-pinned-request-never-reuses-an-unpinned-entry
  ;; The safety property pinning exists for. The registry serves only the inert
  ;; id here, so a PINNED request must refuse loudly — never serve `@unpinned`
  ;; vectors under a pinned name.
  (let [ref (state (tmp-cosmos))]
    (swap! ref assoc-in [:noema :vectors (embedding/unpinned-id (legacy-id))]
           {"aaaa" [0.25 0.5]})
    (let [resp (mcp/handle-line ref (json/generate-string
                                     {"jsonrpc" "2.0" "id" 1 "method" "tools/call"
                                      "params" {"name" "kb_search"
                                                "arguments" {"mode" "semantic"
                                                             "query" "alpha"
                                                             "model" "nomic-embed-text@deadbeef"}}}))
          body (-> (json/parse-string resp true) :result)
          text (-> body :content first :text)]
      (is (true? (:isError body))
          "an unserved pin is refused loudly, not silently downgraded")
      (is (re-find #"model-not-served|model-not-pinned" (str text))))))
