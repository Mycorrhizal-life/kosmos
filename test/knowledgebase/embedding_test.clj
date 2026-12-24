(ns knowledgebase.embedding-test
  "F2c: the embedding backend SPI — pinned identity, capability advertisement,
  registry and negotiation. Pure; the Ollama derivation is exercised from a
  CANNED /api/tags response (no network)."
  (:require [cheshire.core :as json]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [knowledgebase.embedding :as emb]
            [knowledgebase.transport.noema-client :as nc]))

(def ^:private mxbai-weights
  "952f996d8cf46c311ee8654a750fa942b71c8b94aabe69d043dbb2bcaff5528e")
(def ^:private mxbai-vocab
  "07eced375cec144d27c900241f3e339478dec958f92fddbc551f295c992038a3")

(defn- mxbai
  "The settled bundled-model capability components."
  []
  {:name "mxbai-embed-xsmall-v1"
   :runtime :onnxruntime
   :weights mxbai-weights
   :tokenizer mxbai-vocab
   :pooling :mean
   :normalize :l2
   :max-tokens 512
   :dim 384
   :prefixes {:query "Represent this sentence: " :document ""}})

(defn- fake-backend [advertised]
  (reify emb/EmbeddingBackend
    (models [_] advertised)
    (embed [_ id texts] (mapv (fn [_] [1.0 0.0]) texts))))

(defn- fake-cap [id]
  {:id id :name "fake" :runtime :fake :dim 2 :max-tokens 8})

;; --- pinned identity ---------------------------------------------------------

(deftest pinned-id-is-deterministic-and-auditable
  (let [c   (mxbai)
        id1 (emb/pinned-id c)]
    (is (= id1 (emb/pinned-id c)))
    (is (re-matches #"mxbai-embed-xsmall-v1@[0-9a-f]{64}" id1))
    (testing "the digest is over a fixed-order canonical string, not map order"
      (is (= (emb/canonical-string c)
             (emb/canonical-string (into {} (reverse (seq c))))))
      (is (= id1 (emb/pinned-id (into {} (reverse (seq c)))))))
    (testing "the canonical string is auditable: every component is named"
      (let [s (emb/canonical-string c)]
        (is (str/starts-with? s "model|"))
        (is (str/includes? s (str "runtime=onnxruntime")))
        (is (str/includes? s (str "weights=" mxbai-weights)))
        (is (str/includes? s (str "tokenizer=" mxbai-vocab)))
        (is (str/includes? s "pooling=mean"))
        (is (str/includes? s "normalize=l2"))
        (is (str/includes? s "max-tokens=512"))
        (is (str/includes? s "dim=384"))
        (is (str/includes? s "query-prefix=Represent this sentence: "))))))

(deftest changing-any-component-yields-a-new-pinned-id
  ;; a change to anything that determines a vector must yield a NEW key, so
  ;; stale vectors are NOT FOUND rather than silently wrong.
  (let [base (mxbai)
        id   (emb/pinned-id base)]
    (doseq [[label changed] [["weights"    (assoc base :weights (str mxbai-weights "0"))]
                             ["tokenizer"  (assoc base :tokenizer (str mxbai-vocab "0"))]
                             ["pooling"    (assoc base :pooling :cls)]
                             ["normalize"  (assoc base :normalize :none)]
                             ["max-tokens" (assoc base :max-tokens 4096)]
                             ["dim"        (assoc base :dim 768)]
                             ["query-prefix" (assoc-in base [:prefixes :query] "other: ")]
                             ["document-prefix" (assoc-in base [:prefixes :document] "doc: ")]]]
      (is (not= id (emb/pinned-id changed)) label))))

(deftest the-runtime-is-part-of-the-pinned-id
  ;; measured: identical f16 weights gave only ~0.85-0.91 cosine across
  ;; ONNX Runtime vs llama.cpp/Ollama, so cross-runtime equality is NEVER
  ;; assumed and the runtime must be pinned.
  (let [base (mxbai)]
    (is (not= (emb/pinned-id base)
              (emb/pinned-id (assoc base :runtime :llama-cpp))))
    (is (str/includes? (emb/canonical-string (assoc base :runtime :ollama))
                       "runtime=ollama"))))

(deftest legacy-names-normalize-to-an-inert-unpinned-key
  (is (= "nomic-embed-text@unpinned" (emb/normalize-id "nomic-embed-text")))
  (is (= "x@abc" (emb/normalize-id "x@abc")) "already-pinned passes through")
  (is (= "nomic-embed-text@unpinned" (emb/unpinned-id "nomic-embed-text")))
  (is (false? (emb/pinned? "nomic-embed-text")))
  (is (false? (emb/pinned? "nomic-embed-text@unpinned")))
  (is (true? (emb/pinned? "nomic-embed-text@0a109f422b47")))
  (is (true? (emb/unpinned? "nomic-embed-text@unpinned")))
  (is (false? (emb/unpinned? "nomic-embed-text@0a109f"))))

;; --- capability descriptor ---------------------------------------------------

(deftest token-budget-comes-from-an-explicit-policy-never-a-default
  ;; the trap: a tokenizer that honours a pinned tokenizer.json can silently
  ;; truncate (mxbai pins max_length=128); the budget must be explicit.
  (is (= 512 (emb/token-budget {:id "x" :max-tokens 512})))
  (let [e (try (emb/token-budget {:id "x"})
               (catch clojure.lang.ExceptionInfo e e))]
    (is (instance? clojure.lang.ExceptionInfo e))
    (is (= :token-budget-not-pinned (:reason (ex-data e))))))

;; --- registry ----------------------------------------------------------------

(deftest registry-flattens-backend-advertisements
  (let [id  (emb/pinned-id (mxbai))
        b   (fake-backend {id (assoc (mxbai) :id id)})
        reg (emb/registry [b])]
    (is (= [id] (emb/served-ids reg)))
    (is (= id (emb/default-id reg)))
    (is (= b (emb/backend-for reg id)))
    (is (= 384 (get-in (emb/advertised reg) [id :dim])))
    (is (= 512 (get-in (emb/advertised reg) [id :max-tokens])))))

(deftest registry-refuses-a-capability-whose-id-disagrees-with-its-key
  (let [id (emb/pinned-id (mxbai))
        b  (fake-backend {id (assoc (mxbai) :id "something-else")})]
    (is (thrown? clojure.lang.ExceptionInfo (emb/registry [b])))))

;; --- negotiation -------------------------------------------------------------

(deftest negotiation-resolves-a-served-pinned-id
  (let [id  (emb/pinned-id (mxbai))
        b   (fake-backend {id (assoc (mxbai) :id id)})
        reg (emb/registry [b])
        res (emb/negotiate reg id)]
    (is (= :ok (:status res)))
    (is (= id (get-in res [:result :id])))
    (is (= b (get-in res [:result :backend])))
    (is (= 384 (get-in res [:result :capability :dim])))))

(deftest negotiation-refuses-an-unserved-id-loudly
  (let [id    (emb/pinned-id (mxbai))
        other (emb/pinned-id {:name "not-here" :runtime :fake})
        reg   (emb/registry [(fake-backend {id (assoc (mxbai) :id id)})])
        res   (emb/negotiate reg other)]
    (is (= :error (:status res)))
    (is (= [id] (get-in res [:cause :model-not-served :served])))
    (is (= other (get-in res [:cause :model-not-served :requested])))))

(deftest negotiation-refuses-an-unpinned-name-loudly
  (let [id  (emb/pinned-id (mxbai))
        reg (emb/registry [(fake-backend {id (assoc (mxbai) :id id)})])
        res (emb/negotiate reg "nomic-embed-text")]
    (is (= :error (:status res)))
    (is (= "nomic-embed-text" (get-in res [:cause :model-not-pinned :requested])))
    (is (= [id] (get-in res [:cause :model-not-pinned :served])))))

(deftest negotiation-picks-the-first-served-of-an-acceptable-set
  (let [id  (emb/pinned-id (mxbai))
        reg (emb/registry [(fake-backend {id (assoc (mxbai) :id id)})])
        res (emb/negotiate reg ["nope@abc" id])]
    (is (= :ok (:status res)))
    (is (= id (get-in res [:result :id])))))

(deftest negotiation-refuses-when-nothing-in-the-set-is-served
  (let [id  (emb/pinned-id (mxbai))
        reg (emb/registry [(fake-backend {id (assoc (mxbai) :id id)})])]
    (is (= :error (:status (emb/negotiate reg ["a@b" "c@d"]))))))

;; --- the Ollama backend's pinned id (canned /api/tags) -----------------------

(def ^:private canned-tags
  (json/parse-string
   (str "{\"models\":[{\"name\":\"llama3:latest\",\"model\":\"llama3:latest\","
        "\"digest\":\"deadbeef\",\"size\":1},"
        "{\"name\":\"nomic-embed-text:latest\",\"model\":\"nomic-embed-text:latest\","
        "\"digest\":\"0a109f422b47c8f2f7a0e6b1e0b0b1a1\",\"size\":274290656}]}")
   true))

(deftest ollama-manifest-digest-is-read-from-tags
  (is (= "0a109f422b47c8f2f7a0e6b1e0b0b1a1"
         (nc/manifest-digest canned-tags "nomic-embed-text")))
  (is (nil? (nc/manifest-digest canned-tags "absent-model")))
  (is (nil? (nc/manifest-digest nil "nomic-embed-text"))))

(deftest ollama-pinned-id-derives-from-the-manifest-digest
  (let [digest (nc/manifest-digest canned-tags "nomic-embed-text")
        id     (nc/ollama-pinned-id "nomic-embed-text" digest)]
    (is (re-matches #"nomic-embed-text@[0-9a-f]{64}" id))
    (is (= id (nc/ollama-pinned-id "nomic-embed-text" digest)) "deterministic")
    (testing "the runtime is pinned: same weights, different runtime => different id"
      (is (not= id (emb/pinned-id {:name "nomic-embed-text"
                                   :runtime :onnxruntime
                                   :weights digest}))))
    (testing "the same name with a different manifest digest is a different model"
      (is (not= id (nc/ollama-pinned-id "nomic-embed-text" "other-digest"))))))

(deftest an-unpinned-ollama-backend-advertises-an-inert-key
  (let [b    (nc/ollama-backend {:url "http://example" :model "nomic-embed-text"})
        adv  (emb/models b)]
    (is (= ["nomic-embed-text@unpinned"] (vec (keys adv))))
    (is (false? (emb/pinned? (first (keys adv)))))
    (is (= "nomic-embed-text" (get-in adv ["nomic-embed-text@unpinned" :name])))))

(deftest a-pinned-ollama-backend-advertises-the-pinned-id
  (let [b   (nc/ollama-backend {:url "http://example" :model "nomic-embed-text"
                                :digest "0a109f422b47c8f2f7a0e6b1e0b0b1a1"
                                :dim 768})
        adv (emb/models b)]
    (is (= [(nc/ollama-pinned-id "nomic-embed-text" "0a109f422b47c8f2f7a0e6b1e0b0b1a1")]
           (vec (keys adv))))
    (is (true? (emb/pinned? (first (keys adv)))))
    (is (= 768 (get-in adv [(first (keys adv)) :dim])))
    (is (= :ollama (get-in adv [(first (keys adv)) :runtime])))))
