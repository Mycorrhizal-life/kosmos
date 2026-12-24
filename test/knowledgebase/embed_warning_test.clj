(ns knowledgebase.embed-warning-test
  "The two stderr notices for 'no embedding backend resolved' (2026-10-16).

  The whole value of both is that they are QUIET when nothing failed, so every
  test here is paired with its negative: the degrade notice fires exactly ONCE
  per state (= once per process for a real server, which has one state per boot)
  and never for a lexical search or a WORKING semantic search; the boot notice
  fires only when an EXPLICIT intent failed (`KB_EMBED_MODEL_CACHE` set and its
  conventional child absent) and never on the no-config dev/CI boot that the
  conventional default was designed to leave alone.

  Both are stderr-only: no response shape changes, and the lines are static —
  asserted here against leaking the exception text (which carries URLs and
  absolute paths) into what is printed."
  (:require [cheshire.core :as json]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [knowledgebase.anagnosis :as an]
            [knowledgebase.cosmos :as c]
            [knowledgebase.embedding :as embedding]
            [knowledgebase.mcp :as mcp]
            [knowledgebase.store :as store]
            [knowledgebase.store.edn :as edn-store]
            [knowledgebase.transport.ort :as ort])
  (:import (java.io StringWriter)
           (java.nio.file Files)
           (java.nio.file.attribute FileAttribute)))

;; --- helpers -----------------------------------------------------------------

(defn- captured-err
  "Everything the thunk writes to *err* (the repo's `binding [*out* *err*]`
  idiom writes through *err*, so a binding capture sees it)."
  [f]
  (let [sw (StringWriter.)]
    (binding [*err* sw] (f))
    (str sw)))

(defn- lines [s] (vec (remove str/blank? (str/split-lines s))))

(defn- advice
  "The ADVICE lines (either cause) — `internal-error-message` already prints the
  cause to stderr on every degrade (pre-existing, and by design: it is where the
  URL lives), so silence must be asserted about OUR lines, never the capture.
  There are TWO lines since 2026-10-16 and they are chosen by CAUSE: a missing
  backend, or a corpus with nothing embeddable."
  [s]
  (vec (filter #(str/includes? % "degraded to lexical") (lines s))))

(defn- boot-advice
  "The BOOT-time notice (an explicit KB_EMBED_MODEL_CACHE that failed to resolve)
  — a different circumstance from a degrade, so it has its own filter."
  [s]
  (vec (filter #(str/includes? % "KB_EMBED_MODEL_CACHE is set") (lines s))))

(declare ^:private tiny-cosmos)

(defrecord DeadBackend [id cap]
  embedding/EmbeddingBackend
  (models [_] {id cap})
  (embed [_ _ _texts]
    (throw (ex-info "cannot reach ollama at http://localhost:11434: ConnectException"
                    {:url "http://localhost:11434"}))))

(defrecord LiveBackend [id cap]
  embedding/EmbeddingBackend
  (models [_] {id cap})
  (embed [_ _ texts] (mapv (fn [_] [0.5 0.5 0.25 0.25]) texts)))

(defn- registry-of [runtime backend id]
  (embedding/registry [backend]
                      id))

(defn- dead-state []
  (let [id "dead@stubbed"
        backend (->DeadBackend id {:id id :name "dead" :runtime :ollama
                                   :dim 4 :pooling :mean :normalize true
                                   :max-tokens 512})
        st (mcp/build-state {:cosmos-path @tiny-cosmos
                             :embedding (registry-of :ollama backend id)})]
    ;; build-state keeps the legacy Ollama default embedder for :ollama
    ;; registries; wire the stubbed backend so a semantic call actually
    ;; exercises the dead-backend branch instead of the live HTTP client.
    (atom (assoc-in st [:noema :embedder]
                    (fn [texts] (embedding/embed backend id texts))))))

(defn- live-state
  ([] (live-state nil))
  ([cosmos-path]
   (let [id "live@stubbed"]
     (atom (mcp/build-state
            {:cosmos-path cosmos-path
             :embedding (registry-of :onnxruntime
                                     (->LiveBackend id {:id id :name "live" :runtime :onnxruntime
                                                        :dim 4 :pooling :mean :normalize true
                                                        :max-tokens 512})
                                     id)})))))

(def ^:private tiny-cosmos
  "A three-document cosmos, so a semantic search can actually SUCCEED (the
  empty-cosmos case is a different code path: the facade's no-vectors branch
  degrades, which is why it is its own test below)."
  (delay
    (let [dir (str (Files/createTempDirectory "kb-warn-test" (make-array FileAttribute 0)))
          path (str dir "/cosmos.edn")
          kosmos (reduce (fn [k [t x]]
                           (:kosmos (an/ingest k {:title t :text x :format :text
                                                  :uri (str "warn-test://" (str/lower-case t))
                                                  :license "test" :demiourgos "warn-test"})))
                         c/empty-cosmos
                         [["Alpha" "Sourdough bread rises because wild yeast ferment flour."]
                          ["Beta" "Tectonic plates slide over the asthenosphere."]
                          ["Gamma" "Coffee beans roast and caramelise above 180 degrees."]])]
      (store/save! (edn-store/edn-store path) kosmos)
      path)))

(defn- search [ref args]
  (let [line (json/generate-string {"jsonrpc" "2.0" "id" 1 "method" "tools/call"
                                    "params" {"name" "kb_search" "arguments" args}})
        resp (json/parse-string (mcp/handle-line ref line) true)
        body (get-in resp [:result :content 0 :text])]
    {:resp resp :parsed (when body (edn/read-string body))}))

;; --- the degrade notice -------------------------------------------------------

(deftest a-degraded-semantic-search-warns-once-per-state-on-stderr
  (let [ref (dead-state)]
    (testing "the FIRST degraded semantic search prints exactly one line, naming all three remedies"
      (let [sw  (StringWriter.)
            res (binding [*err* sw] (search ref {"query" "anything" "warm" true "mode" "semantic"}))
            ls  (advice (str sw))]
        (is (= 1 (count ls)) (pr-str (lines (str sw))))
        (is (str/includes? (str (first ls)) "KB_EMBED_MODEL_CACHE"))
        (is (str/includes? (str (first ls)) "KB_EMBED_ONNX=0"))
        (testing "and the response shape is untouched: :degraded + :cause + :hits"
          (is (true? (:degraded (:parsed res))))
          (is (string? (:cause (:parsed res))))
          (is (vector? (:hits (:parsed res)))))))
    (testing "the SECOND degraded search does not print again"
      (let [sw (StringWriter.)]
        (binding [*err* sw] (search ref {"query" "anything else" "warm" true "mode" "semantic"}))
        (is (= [] (advice (str sw))))))
    (testing "a degraded HYBRID search shares the same once-per-state flag"
      (let [sw (StringWriter.)]
        (binding [*err* sw] (search ref {"query" "hybrid" "warm" true "mode" "hybrid"}))
        (is (= [] (advice (str sw))))))
    (testing "the advice line is static: it never echoes the cause (URLs, absolute paths)"
      (let [ref (dead-state)
            sw  (StringWriter.)
            _   (binding [*err* sw] (search ref {"query" "x" "warm" true "mode" "semantic"}))
            l   (first (advice (str sw)))]
        (is (some? l))
        (is (not (str/includes? l "http")))
        (is (not (str/includes? l "/home/")))
        (is (not (str/includes? l "ConnectException")))))))

(deftest a-degraded-hybrid-search-with-no-vectors-warns-too
  ;; the graceful degrade (the facade's "no embeddings available" branch) returns
  ;; a :degraded payload instead of throwing — it must warn from the same place.
  (let [ref (live-state)
        sw  (StringWriter.)
        res (binding [*err* sw] (search ref {"query" "nothing was ingested here" "mode" "hybrid"}))]
    (is (true? (:degraded (:parsed res))))
    (is (= "no embeddings available" (:cause (:parsed res))))
    (is (= 1 (count (advice (str sw)))) (pr-str (lines (str sw))))
    (testing "and the line blames the CORPUS, not the backend (there is one)"
      (is (str/includes? (str/lower-case (first (advice (str sw)))) "embeddable"))
      (is (not (str/includes? (first (advice (str sw))) "kb_embed_provision.clj"))))
    (testing "and it is still once per state"
      (let [sw2 (StringWriter.)]
        (binding [*err* sw2] (search ref {"query" "again" "warm" true "mode" "hybrid"}))
        (is (= [] (advice (str sw2))))))))

(deftest the-degrade-notice-is-silent-when-nothing-degraded
  (testing "a LEXICAL search never touches the embedder: silent even on a dead backend"
    (let [ref (dead-state)
          sw  (StringWriter.)]
      (binding [*err* sw] (search ref {"query" "lexical" "mode" "lexical"}))
      (is (= "" (str sw)))))
  (testing "a WORKING backend over real content: semantic and hybrid are silent"
    (let [ref (live-state @tiny-cosmos)
          sw  (StringWriter.)]
      (binding [*err* sw]
        (let [sem (search ref {"query" "why does bread rise" "warm" true "mode" "semantic"})
              hyb (search ref {"query" "why does bread rise" "warm" true "mode" "hybrid"})]
          (is (vector? (:hits (:parsed sem))) "a real ranked list, no degrade")
          (is (false? (:degraded (:parsed sem))))
          (is (false? (:degraded (:parsed hyb))))))
      (is (= "" (str sw))))))

;; --- the boot notice ----------------------------------------------------------

(deftest a-cache-root-with-no-provisioned-model-warns-at-boot
  (let [sw (StringWriter.)
        d  (binding [*err* sw]
             (ort/default-model-dir {"KB_EMBED_MODEL_CACHE" "/no/such/models"}
                                    "/home/u"
                                    (constantly false)))
        ls (boot-advice (str sw))]
    (is (nil? d) "and the resolution itself is unchanged: nothing bundled")
    (is (= 1 (count ls)) (pr-str (lines (str sw))))
    (is (str/includes? (str (first ls)) "KB_EMBED_MODEL_CACHE"))
    (is (str/includes? (str (first ls)) "KB_EMBED_ONNX=0"))))

(deftest a-boot-that-lost-nothing-stays-silent
  (let [silent? (fn [env exists?]
                  (= "" (captured-err #(ort/default-model-dir env "/home/u" exists?))))]
    (testing "no configuration at all, no cache: the dev/CI boot"
      (is (silent? {} (constantly false))))
    (testing "no configuration, cache present: the default WORKED"
      (is (silent? {} (constantly true))))
    (testing "the opt-out is deliberate: never nag about it"
      (is (silent? {"KB_EMBED_ONNX" "0" "KB_EMBED_MODEL_CACHE" "/no/such/models"}
                   (constantly false))))
    (testing "an explicit dir is the intent, and it succeeded: the cache root is irrelevant"
      (is (silent? {"KB_EMBED_ONNX_MODEL_DIR" "/explicit"
                    "KB_EMBED_MODEL_CACHE" "/no/such/models"}
                   (constantly false))))
    (testing "a configured cache root that RESOLVED is not a failure"
      (is (silent? {"KB_EMBED_MODEL_CACHE" "/ok/models"} (constantly true))))))
