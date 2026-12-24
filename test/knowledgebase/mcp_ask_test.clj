(ns knowledgebase.mcp-ask-test
  "kb_ask over the MCP surface: ONE call, ranked hits WITH attribution.

  The dogfood loop's driver (scripts/kb_ask.clj) spent 297-412 ms at 3.3-4.5k
  hyle — and 9,140 ms at 11,359 hyle — walking kb_page + kb_cite to find out
  which DOCUMENT a hit came from (docs/DOGFOOD.md F5). That is the part a plain
  MCP client cannot do cheaply, so it belongs in the surface: this test pins the
  contract (attribution in the hit, degradation REPORTED, a read that never
  swaps the cosmos) and the cache lifecycle (built once, invalidated by a
  write)."
  (:require [cheshire.core :as json]
            [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [knowledgebase.cosmos :as c]
            [knowledgebase.demiourgia :as dem]
            [knowledgebase.identity :as id]
            [knowledgebase.mcp :as mcp]
            [knowledgebase.syntagma :as sy]
            [knowledgebase.topos :as topos])
  (:import (java.security KeyPairGenerator)
           (java.util Base64)))

;; --- helpers -------------------------------------------------------------------

(defn- rpc-on [ref method params]
  (json/parse-string (mcp/handle-line ref (json/generate-string
                                          {"jsonrpc" "2.0" "id" 7 "method" method
                                           "params" params}))
                     true))

(defn- call
  "One tools/call; {:is-error bool :body <decoded payload>}."
  [ref name args]
  (let [resp (rpc-on ref "tools/call" {"name" name "arguments" args})]
    {:is-error (-> resp :result :isError)
     :raw      resp
     :body     (edn/read-string (-> resp :result :content first :text))}))

(defn- state
  "A served state with no store, no principals, and a deterministic fake
  embedder (the legacy path kb_search's no-`model` branch uses)."
  ([cosmos] (state cosmos (fn [texts] (mapv (constantly [1.0 0.0]) texts))))
  ([cosmos embedder]
   (atom {:cosmos     cosmos
          :transport  :stdio
          :version    0
          :persist-mode "manual"
          :noema      {:model "fake-model" :embedder embedder
                       :sidecar-path nil :vectors {}}})))

(defn- fixture
  "Two documents over three blocks, each document linked to its own `:source`
  record — the shape scripts/kb_dogfood_build.clj ingests:

    Doc A  [b1 b2]   docs/a.md     Doc B  [b2 b3]   docs/b.md

  b2 is SHARED, so a hit on it must cite BOTH documents."
  []
  (let [add (fn [k piece] (:kosmos (dem/admit-hyle k {:piece piece})))
        k0  (-> c/empty-cosmos
                (add {:kind :block :payload "block|paragraph|text=the enfilade links documents"
                      :block {:kind :paragraph :text "the enfilade links documents"}
                      :demiourgos {:name "anagnostes"}})
                (add {:kind :block :payload "block|paragraph|text=a shared enfilade claim"
                      :block {:kind :paragraph :text "a shared enfilade claim"}
                      :demiourgos {:name "anagnostes"}})
                (add {:kind :block :payload "block|paragraph|text=zeta enfilade tail"
                      :block {:kind :paragraph :text "zeta enfilade tail"}
                      :demiourgos {:name "anagnostes"}})
                (add {:kind :source :payload "source|uri=docs/a.md"
                      :provenance {:format :markdown :uri "docs/a.md" :license "cc-by"}
                      :demiourgos {:name "anagnostes"}})
                (add {:kind :source :payload "source|uri=docs/b.md"
                      :provenance {:format :markdown :uri "docs/b.md" :license "cc-by"}
                      :demiourgos {:name "anagnostes"}}))
        blocks (vec (sort (keep (fn [[t p]] (when (= :block (:kind p)) t)) (:hyle k0))))
        ;; bind each source record to the DOCUMENT it belongs to by its uri —
        ;; topos order says nothing about which file it describes
        src-of (fn [uri]
                 (some (fn [[t p]] (when (= uri (get-in p [:provenance :uri])) t)) (:hyle k0)))
        [b1* b2* b3*] blocks
        sa (src-of "docs/a.md")
        sb (src-of "docs/b.md")
        a  (dem/compose-syntagma k0 {:title "Doc A" :demiourgos "anagnostes"
                                     :refs [b1* b2*]})
        k1 (:kosmos a)
        b  (dem/compose-syntagma k1 {:title "Doc B" :demiourgos "anagnostes"
                                     :refs [b2* b3*]})
        k2 (:kosmos b)
        doc-a (get-in a [:result :stable])
        doc-b (get-in b [:result :stable])
        k3 (-> k2 (c/link sa doc-a) (c/link doc-a sa)
               (c/link sb doc-b) (c/link doc-b sb))]
    {:cosmos k3 :blocks [b1* b2* b3*] :sources [sa sb]
     :doc-a doc-a :doc-b doc-b}))

(defn- one-key-principals
  "A principal table with one operator — enough to switch the identity gate ON
  without caring about a signature."
  []
  (let [kp (.generateKeyPair (KeyPairGenerator/getInstance "Ed25519"))]
    (id/parse-principals
     {"ada" {:kind :operator
             :key  (str "ed25519:" (.encodeToString (Base64/getUrlEncoder)
                                                    (.getEncoded (.getPublic kp))))}})))

;; --- the contract ---------------------------------------------------------------

(deftest kb-ask-answers-with-attribution-in-one-call
  (let [{:keys [cosmos doc-a doc-b blocks]} (fixture)
        ref (state cosmos)
        {:keys [is-error body]} (call ref "kb_ask" {"query" "enfilade" "limit" 5})]
    (is (false? is-error))
    (is (= "enfilade" (:query body)) "the answer is self-describing")
    (is (= "lexical" (:mode body)))
    (is (= 5 (:limit body)))
    (is (false? (:degraded body)) "the lexical leg needed no backend")
    (is (seq (:hits body)))
    (testing "every hit carries its score AND the document(s) holding it"
      (doseq [h (:hits body)]
        (is (string? (:topos h)))
        (is (number? (:score h)))
        (is (seq (:citations h)) "a hit with no citation would be an unattributed answer")))
    (testing "the SHARED block cites BOTH documents, with the participation of each"
      (let [shared (some #(when (= (nth blocks 1) (:topos %)) %) (:hits body))
            by-doc (group-by :document (:citations shared))]
        (is (contains? by-doc doc-a))
        (is (contains? by-doc doc-b))
        (is (= [1] (mapv :participation (get by-doc doc-a))) "Doc A holds it at position 1")
        (is (= [0] (mapv :participation (get by-doc doc-b))) "Doc B holds it at position 0")
        (is (= "docs/a.md" (:uri (first (get by-doc doc-a)))))
        (is (= "Doc A" (:title (first (get by-doc doc-a)))))))
    (testing "the attribution cost is reported, not hidden"
      (is (map? (:attribution body)))
      (is (contains? #{true false} (get-in body [:attribution :rebuilt])))
      (is (number? (get-in body [:attribution :ms]))))))

(deftest kb-ask-is-advertised-and-the-catalogue-matches-reality
  (let [ref (state c/empty-cosmos)
        resp (rpc-on ref "tools/list" {})
        names (->> (get-in resp [:result :tools]) (map :name) set)
        schema (->> (get-in resp [:result :tools]) (filter #(= "kb_ask" (:name %))) first)]
    (is (contains? names "kb_ask"))
    (is (= 27 (count names))
        "the surface bookkeeping: docs/MCP.md's count and this number must agree")
    (is (= #{:type :properties :required} (set (keys (:inputSchema schema)))))
    ;; the WIRE view: JSON object keys come back keywordized
    (is (contains? (-> schema :inputSchema :properties) :query))
    (is (= ["query"] (:required (:inputSchema schema))) "a JSON array keeps its strings")
    (is (str/includes? (:description schema) "citation")
        "the description says what the tool adds over kb_search")))

(deftest a-degraded-search-is-reported-and-still-cites
  ;; the whole point of the contract: an agent must be able to tell what it got.
  (let [{:keys [cosmos doc-a]} (fixture)
        ref (state cosmos (fn [_] (throw (ex-info "cannot reach ollama at http://localhost:11434"
                                                  {:url "http://localhost:11434"}))))
        {:keys [is-error body]} (call ref "kb_ask" {"query" "enfilade" "mode" "semantic" "warm" true})]
    (is (false? is-error) "a degraded answer is still an answer…")
    (is (true? (:degraded body)) "…but it SAYS it degraded")
    (is (str/includes? (:cause body) "ollama")
        "and names the reason, so nobody mistakes it for a semantic result")
    (is (= "semantic" (:mode body)) "the RESPONSE echoes what was asked")
    (is (seq (:hits body)))
    (is (some #(= doc-a (:document %)) (:citations (first (:hits body))))
        "a degraded answer still attributes its hits")
    (is (not (contains? body :hint))
        "no in-process model is advertised here, so there is nothing to suggest")))

(deftest a-degraded-answer-names-the-in-process-model-to-pin
  ;; F12 of the dogfood log, answered at the surface: with the bundled backend
  ;; provisioned, a no-`model` semantic search degrades — and the response now
  ;; says which id to pass, so an agent recovers without reading any Clojure.
  (let [{:keys [cosmos]} (fixture)
        ref (atom {:cosmos     cosmos
                   :transport  :stdio
                   :version    0
                   :noema      {:model "nomic-embed-text"
                                :embedder (fn [_] (throw (ex-info "cannot reach ollama at http://localhost:11434" {})))
                                :sidecar-path nil
                                :vectors {}
                                ;; the F2c registry shape: a capability descriptor per pinned id
                                :embedding {:models  {"bge-small-en-v1.5@abc"
                                                      {:backend    (fn [_ _] (throw (ex-info "unused" {})))
                                                       :capability {:id "bge-small-en-v1.5@abc"
                                                                    :name "bge-small-en-v1.5"
                                                                    :runtime :onnxruntime
                                                                    :dim 384}}}
                                            :default "bge-small-en-v1.5@abc"}}})
        {:keys [body]} (call ref "kb_ask" {"query" "enfilade" "mode" "semantic" "warm" true})]
    (is (true? (:degraded body)))
    (is (str/includes? (:hint body) "bge-small-en-v1.5@abc")
        "the hint names the PINNED id to pass as \"model\"")
    (is (seq (:hits body)) "and the degraded answer is still an answer")))

(deftest a-cold-index-degrade-hint-names-warm-and-persist-not-a-model-pin
  (let [{:keys [cosmos]} (fixture)
        called (atom 0)
        ref (atom {:cosmos     cosmos
                   :transport  :stdio
                   :version    0
                   :noema      {:model "bge-small-en-v1.5@abc"
                                :embedder (fn [_] (swap! called inc)
                                            (throw (ex-info "embedder should be skipped on a cold miss" {})))
                                :sidecar-path nil
                                :vectors {}
                                :embedding {:models  {"bge-small-en-v1.5@abc"
                                                      {:backend    (fn [_ _] (throw (ex-info "unused" {})))
                                                       :capability {:id "bge-small-en-v1.5@abc"
                                                                    :name "bge-small-en-v1.5"
                                                                    :runtime :onnxruntime
                                                                    :dim 384}}}
                                            :default "bge-small-en-v1.5@abc"}}})
        {:keys [body]} (call ref "kb_ask" {"query" "enfilade" "mode" "hybrid"})]
    (is (true? (:degraded body)))
    (is (= "vector index unbuilt" (:cause body)))
    (is (seq (:hits body)) "the lexical leg still answered")
    (is (zero? @called) "a cold graph must not call the embedder (the 120s timeout source)")
    (is (str/includes? (:hint body) "warm=true")
        "the hint names the remedy that works for a cold index")
    (is (str/includes? (:hint body) "kb_persist"))
    (is (not (str/includes? (:hint body) "default embedding path is unreachable"))
        "the embedding backend was not the problem")))

(deftest kb-ask-is-a-read-the-gate-never-mistakes-for-a-write
  (let [{:keys [cosmos]} (fixture)
        ref (atom {:cosmos     cosmos
                   :transport  :stdio
                   :version    0
                   :koine      {:registry   {}
                                :principals (one-key-principals)
                                :seen       {}
                                :window     300
                                :requester  :anonymous}
                   :noema      {:model "fake-model"
                                :embedder (fn [texts] (mapv (constantly [1.0 0.0]) texts))
                                :sidecar-path nil :vectors {}}})
        {:keys [is-error body]} (call ref "kb_ask" {"query" "enfilade"})]
    (is (false? is-error) "an UNSIGNED read is tolerated while the gate is ON")
    (is (seq (:hits body)))
    (is (identical? cosmos (:cosmos @ref))
        "kb_ask never swaps the cosmos value: it is a read, not a write wearing a read's name")))

(deftest the-inclusion-index-is-built-once-and-invalidated-by-a-write
  (let [{:keys [cosmos]} (fixture)
        ref (state cosmos)
        rebuilt? (fn [] (get-in (call ref "kb_ask" {"query" "enfilade"})
                                [:body :attribution :rebuilt]))]
    (is (true? (rebuilt?)) "the first ask builds the index")
    (is (false? (rebuilt?)) "the second REUSES it — identity-keyed, like :zetesis")
    (let [{:keys [is-error]} (call ref "kb_admit"
                                   {"piece" {"kind" "block"
                                             "payload" "block|paragraph|text=a brand new enfilade line"
                                             "block" {"kind" "paragraph"
                                                      "text" "a brand new enfilade line"}
                                             "demiourgos" {"name" "t"}}})]
      (is (false? is-error)))
    (is (true? (rebuilt?)) "a write invalidates it — no stale attribution across a mutation")))

(deftest kb-ask-clamps-its-response-like-every-other-capped-read
  (let [;; 60 blocks all matching one term
        k (reduce (fn [k i]
                    (:kosmos (dem/admit-hyle k {:piece {:kind :block
                                                        :payload (str "block|paragraph|text=capstone line " i)
                                                        :block {:kind :paragraph
                                                                :text (str "capstone line " i)}
                                                        :demiourgos {:name "t"}}})))
                  c/empty-cosmos (range 60))
        ref (state k)
        {:keys [body]} (call ref "kb_ask" {"query" "capstone" "limit" 500})]
    (is (= 50 (:limit body)) "the requested limit is clamped to the documented cap")
    (is (= 50 (count (:hits body))))))

(deftest kb-ask-refuses-in-metadata-mode-instead-of-guessing
  ;; E6 metadata mode serves per-query windows, and its spine carries no titles
  ;; or uris (store/enfilade.clj structural-keys) — attribution there would be
  ;; an invention, so the tool refuses loudly.
  (let [ref (atom {:cosmos     c/empty-cosmos
                   :transport  :stdio
                   :enfilade   {:mode :metadata :path "/tmp/none" :metas {} :block-count 0}
                   :noema      {:model "fake-model" :sidecar-path nil :vectors {}}
                   :version    0})]
    (let [{:keys [is-error body]} (call ref "kb_ask" {"query" "anything"})]
      (is (true? is-error))
      (is (string? (get-in body [:cause :unsupported-mode]))
          "the typed refusal is self-describing, like every other one")
      (is (string? (get-in body [:cause :hint])) "the refusal names the way out"))))
