(ns knowledgebase.mcp-test
  "MCP framing: handshake, tool catalogue, tool calls over the pure cosmos,
  and newline-delimited stdio line handling. Protocol logic is pure — no
  process spawning needed."
  (:require [cheshire.core :as json]
            [clojure.edn :as edn]
            [clojure.test :refer [deftest is testing]]
            [knowledgebase.topos :as topos]
            [knowledgebase.cosmos :as c]
            [knowledgebase.dispatch :as d]
            [knowledgebase.embedding :as embedding]
            [knowledgebase.grant :as grant]
            [knowledgebase.identity :as id]
            [knowledgebase.koine :as koine]
            [knowledgebase.mcp :as mcp]
            [knowledgebase.span :as span]
            [knowledgebase.noema.hnsw :as hnsw]
            [knowledgebase.store :as store]
            [knowledgebase.transport.noema-client :as nc]
            [knowledgebase.transport.ort :as ort]
            [knowledgebase.zetesis :as zetesis]
            [knowledgebase.syntagma :as sy]
            [knowledgebase.store.edn :as edn-store]
            [knowledgebase.store.enfilade :as senf]
            [knowledgebase.store.koine :as koine-store]
            [knowledgebase.store.vecstore :as vs])
  (:import (java.io File)
           (java.nio.charset StandardCharsets)
           (java.nio.file Files)
           (java.security KeyPairGenerator)
           (java.util Base64)))

(def topos #(topos/of %))

(defn- plain-ref
  "A server-state holder over a fixed cosmos, for pure read-path tests."
  [kosmos]
  (atom {:cosmos  kosmos
         :noema   {:model "fake-model" :embedder (fn [texts] (mapv (constantly [1]) texts))
                   :sidecar-path nil :vectors {}}}))

(def ^:private kosmos-ref
  (plain-ref (let [src (topos "origine")]
          (-> c/empty-cosmos
              (c/admit src {:kind :payload :payload "testo condiviso"
                            :demiourgos {:name "gabibbo"}})
              (c/methexis src)))))

(defn- rpc [msg] (json/parse-string (mcp/handle-line kosmos-ref (json/generate-string msg)) true))

(deftest initialize-handshake
  (let [{:keys [jsonrpc id result]} (rpc {"jsonrpc" "2.0" "id" 1 "method" "initialize"})]
    (is (= "2.0" jsonrpc))
    (is (= 1 id))
    (is (= "knowledgebase" (-> result :serverInfo :name)))
    (is (re-matches #"\d{4}-\d{2}-\d{2}" (:protocolVersion result)))
    (is (contains? (:capabilities result) :tools))))

(deftest notifications-get-no-reply
  (is (nil? (mcp/rpc-handle kosmos-ref {"jsonrpc" "2.0" "method" "notifications/initialized"}))))

(deftest tools-list-advertises-the-xanadu-questions
  (let [{:keys [result]} (rpc {"jsonrpc" "2.0" "id" 2 "method" "tools/list"})]
    ;; R5 kb_lookup + R6 kb_cite + kb_spans + S2 kb_ekdosis_lineage
    ;; + S3 kb_adopt_latest + F2b kb_resolve + kb_ask
    ;; - 19 reads / 8 writes (kb_span retired: the address is not a piece, so
    ;;   transclusion is the one write verb over an extent — RULED 2026-10-16)
    (is (= 27 (count (:tools result))))
    (is (some #(= "kb_resolve" (:name %)) (:tools result)))
    (is (some #(= "kb_unlink" (:name %)) (:tools result)))
    (is (some #(= "kb_search" (:name %)) (:tools result)))
    (is (some #(= "kb_stats" (:name %)) (:tools result)))
    (is (some #(= "kb_persist" (:name %)) (:tools result)))
    (is (some #(= "kb_methexis_resolve" (:name %)) (:tools result)))
    (is (some #(= "kb_syntagma_render" (:name %)) (:tools result)))
    (is (some #(= "kb_spans" (:name %)) (:tools result)))
    (is (not-any? #(= "kb_span" (:name %)) (:tools result))
        "the address is not reified: there is no span-minting verb")
    ;; W1 write surface
    (doseq [[w required] [["kb_admit" "piece"] ["kb_link" "from"]
                          ["kb_compose" "title"] ["kb_fork" "parent"]]]
      (let [{:keys [inputSchema]} (some #(when (= w (:name %)) %) (:tools result))]
        (is (some? inputSchema))
        (is (some #(= required %) (:required inputSchema)))))
    (is (some #(= "kb_share" (:name %)) (:tools result)))
    ;; W3 wave 2: semantic retrieval surface
    (let [search (some #(when (= "kb_search" (:name %)) %) (:tools result))]
    (is (= ["lexical" "semantic" "hybrid"] (:enum (get-in search [:inputSchema :properties :mode]))))
    (is (= ["query"] (:required (:inputSchema search))))
    (is (= #{:query :mode :limit :model :lexical_policy :warm}
           (set (keys (:properties (:inputSchema search))))))
    ;; the OPT-IN lexical policy (2026-10-16): advertised with its allowed values,
    ;; so a client reading tools/list can discover it — and with "and" FIRST,
    ;; which is the default and the behaviour that does not change.
    (let [lp (get-in search [:inputSchema :properties :lexical_policy])]
      (is (= "string" (:type lp)))
      (is (= ["and" "or" "bm25"] (:enum lp)))
      (is (.contains ^String (:description lp) "default"))
      (is (.contains ^String (:description search) "lexical_policy"))))
    (let [similar (some #(when (= "kb_similar" (:name %)) %) (:tools result))
          props   (:properties (:inputSchema similar))]
      (is (.contains ^String (:description similar) "does not create links"))
      (is (= ["topos"] (:required (:inputSchema similar))))
      (is (= #{:topos :limit :threshold :model} (set (keys props)))))))

(deftest write-tools-persist-through-the-rpc-path
  ;; a FRESH universe holder: writes must land in the ref and stay there
  (let [ref  (atom {:cosmos c/empty-cosmos
                    :noema {:model "fake-model" :embedder identity
                            :sidecar-path nil :vectors {}}})
        rpc' #(let [{:keys [result]} (json/parse-string
                                       (mcp/handle-line ref (json/generate-string %)) true)]
                result)
        text #(edn/read-string (-> % :content first :text))
        admit #(rpc' {"jsonrpc" "2.0" "id" %1 "method" "tools/call"
                      "params" {"name" "kb_admit"
                                "arguments" {"piece" {:kind :payload
                                                      :payload %2
                                                      :demiourgos {:name "agente"}}}}})]
    ;; kb_admit returns the resulting topos...
    (let [res  (admit 10 "scritto dall agente")
          topos-a (:topos (text res))]
      (is (false? (:isError res)))
      (is (topos/valid? topos-a))
      ;; ...and the write PERSISTED in the server's cosmos
      (is (some? (c/hyle-at (:cosmos @ref) topos-a)))
      ;; a second admission gives kb_link an existing target
      (let [topos-b (:topos (text (admit 11 "secondo pezzo")))
            link-res (rpc' {"jsonrpc" "2.0" "id" 12 "method" "tools/call"
                            "params" {"name" "kb_link"
                                      "arguments" {"from" topos-a "to" topos-b}}})]
        (is (false? (:isError link-res)))
        (is (= {:from topos-a :to topos-b} (text link-res)))
        ;; visible through the READ path: bidirectional syndesmos, persisted
        (is (contains? (set (text (rpc' {"jsonrpc" "2.0" "id" 13 "method" "tools/call"
                                         "params" {"name" "kb_links_from"
                                                   "arguments" {"topos" topos-a}}})))
                       topos-b))
        (is (contains? (set (text (rpc' {"jsonrpc" "2.0" "id" 14 "method" "tools/call"
                                         "params" {"name" "kb_links_backlinks"
                                                   "arguments" {"topos" topos-b}}})))
                       topos-a))))))

(deftest span-tools-round-trip-through-the-rpc-path
  (let [ref  (atom {:cosmos c/empty-cosmos
                    :noema {:model "fake-model" :embedder identity
                            :sidecar-path nil :vectors {}}})
        rpc' #(let [{:keys [result]} (json/parse-string
                                       (mcp/handle-line ref (json/generate-string %)) true)]
                result)
        text #(edn/read-string (-> % :content first :text))
        call (fn [id name args]
               (rpc' {"jsonrpc" "2.0" "id" id "method" "tools/call"
                      "params" {"name" name "arguments" args}}))]
    (let [src      (:topos (text (call 20 "kb_admit"
                                      {"piece" {:kind :payload
                                                :payload "The enfilade links documents."
                                                :demiourgos {:name "ada"}}})))
          span-t   (span/span-topos src 4 8)]
      (testing "kb_transclude accepts an extent address: the relation names the SOURCE and the EXTENT"
        (let [mt-res (call 24 "kb_transclude" {"source" (str src "@4.8")})
              body   (text mt-res)]
          (is (false? (:isError mt-res)))
          (is (= src (:source body)))
          (is (= {:off 4 :len 8} (select-keys body [:off :len])))
          (is (= (c/methexis-topos src 4 8) (:methexis-topos body)))
          (is (not= span-t (:methexis-topos body))
              "the relation does not point at a reified address")))
      (testing "kb_spans answers the RELATION'S inverse: extents of the source, with holders"
        (let [spans-res (call 22 "kb_spans" {"topos" src})
              body      (text spans-res)]
          (is (false? (:isError spans-res)))
          (is (= [{:source src :off 4 :len 8 :holders [] :holder-docs []}]
                 (mapv (fn [r] (-> r (update :holders vec) (update :holder-docs vec)))
                       (:spans body))))
          (is (not-any? #(contains? % :topos) (:spans body))
              "a row is an extent, not an address reified as a piece")))
      (testing "kb_link accepts span addresses and returns resolved topoi"
        ;; link ends are still topoi, so the link path still materializes the
        ;; extent's ADDRESS into a piece (addresses-as-refs is the memo's R2, a
        ;; separate change) — the transclusion path does not.
        (let [link-res (call 23 "kb_link" {"from" (str src "@4.8") "to" src})]
          (is (false? (:isError link-res)))
          (is (= {:from span-t :to src} (text link-res)))))
      (testing "and a transclusion is a HOLDER of the extent it asserts"
        (let [doc-res (call 25 "kb_compose"
                            {"title" "Quoted" "demiourgos" "ada"
                             "refs" [(get (text (call 24 "kb_transclude"
                                                    {"source" (str src "@4.8")}))
                                          :methexis-topos)]})]
          (is (false? (:isError doc-res)))
          (let [holders (:holders (first (:spans (text (call 26 "kb_spans" {"topos" src})))))]
            (is (= [(:topos (text doc-res))] (vec holders))
                "the arrangement holding the relation is the holder")))))))

(deftest write-tools-fail-honestly
  (let [res (json/parse-string
              (mcp/handle-line kosmos-ref
                               (json/generate-string
                                 {"jsonrpc" "2.0" "id" 13 "method" "tools/call"
                                  "params" {"name" "kb_link"
                                            "arguments" {"from" (topos "origine")
                                                         "to" "not-a-digest"}}}))
              true)]
    (is (true? (-> res :result :isError)))))

(deftest tool-calls-reach-the-cosmos
  ;; by-author through the index
  (let [by-author-resp (rpc {"jsonrpc" "2.0" "id" 3 "method" "tools/call"
                             "params" {"name"    "kb_by_author"
                                       "arguments" {"name" "gabibbo"}}})]
    (is (false? (-> by-author-resp :result :isError)))
    (is (.contains (-> by-author-resp :result :content first :text)
                   (topos "origine"))))
  ;; methexis resolution follows the reference to the origin payload
  (let [meth-resp (rpc {"jsonrpc" "2.0" "id" 4 "method" "tools/call"
                        "params" {"name"      "kb_methexis_resolve"
                                  "arguments" {"topos" (c/methexis-topos (topos "origine"))}}})]
    (is (false? (-> meth-resp :result :isError)))
    (is (.contains (-> meth-resp :result :content first :text)
                   "testo condiviso"))))

(deftest unknown-things-fail-honestly
  (is (= -32601 (-> (rpc {"jsonrpc" "2.0" "id" 5 "method" "wat"}) :error :code)))
  (is (true? (-> (rpc {"jsonrpc" "2.0" "id" 6 "method" "tools/call"
                       "params" {"name" "kb_nonexistent"}})
                 :result :isError)))
  (is (= -32700 (let [resp (mcp/handle-line kosmos-ref "{not json")]
                  (-> (json/parse-string ^String resp true) :error :code)))))

(deftest ping-answers-empty-result
  (is (= {} (:result (rpc {"jsonrpc" "2.0" "id" 7 "method" "ping"})))))

(deftest search-answers-through-the-rpc-path
  ;; W2 retrieval surface: kb_search finds admitted content by words, not addresses
  (let [ref  (atom {:cosmos c/empty-cosmos
                    :noema {:model "fake-model" :embedder identity
                            :sidecar-path nil :vectors {}}})
        rpc' #(json/parse-string (mcp/handle-line ref (json/generate-string %)) true)
        text #(edn/read-string (-> % :result :content first :text))
        admit #(rpc' {"jsonrpc" "2.0" "id" %1 "method" "tools/call"
                      "params" {"name" "kb_admit"
                                "arguments" {"piece" {:kind :payload :payload %2}}}})]
    (admit 20 "The tumbler addresses every document in the docuverse.")
    (admit 21 "Syndesmoi tie bidirectional links across the docuverse.")
    ;; a hit comes back ranked with a snippet...
    (let [res  (rpc' {"jsonrpc" "2.0" "id" 22 "method" "tools/call"
                      "params" {"name" "kb_search"
                                "arguments" {"query" "tumbler docuverse"}}})
          hits (text res)]
      (is (false? (-> res :result :isError)))
      (is (= 1 (count hits)))
      (let [hit (first hits)]
        (is (topos/valid? (:topos hit)))
        (is (pos? (:score hit)))
        (is (.contains ^String (:snippet hit) "tumbler"))))
    ;; ...a miss is an empty (successful) result...
    (let [res (rpc' {"jsonrpc" "2.0" "id" 23 "method" "tools/call"
                     "params" {"name" "kb_search"
                               "arguments" {"query" "unindexed-word"}}})]
      (is (false? (-> res :result :isError)))
      (is (empty? (text res))))
    ;; ...limit flows through, and freshly written hyle IS searchable (no staleness)
    (let [res (rpc' {"jsonrpc" "2.0" "id" 24 "method" "tools/call"
                     "params" {"name" "kb_search"
                               "arguments" {"query" "docuverse links" "limit" 1}}})]
      (is (= 1 (count (text res)))))))

(deftest search-requires-a-query
  (let [res (json/parse-string
              (mcp/handle-line kosmos-ref
                               (json/generate-string
                                 {"jsonrpc" "2.0" "id" 25 "method" "tools/call"
                                  "params" {"name" "kb_search" "arguments" {}}}))
              true)]
    (is (true? (-> res :result :isError)))))

;; --- W3 wave 2: semantic retrieval over the RPC path ---------------------------
;; No network here either: the embedder is injected as a plain deterministic fn.

(defn- fake-embedder
  "Deterministic 2-dim embedder: [alpha-hits beta-hits] per text."
  [texts]
  (mapv (fn [t] [(count (re-seq #"alpha" (str t)))
                 (count (re-seq #"beta"  (str t)))])
        texts))

(defn- boom-embedder
  "Stands in for an unreachable Ollama."
  [_texts]
  (throw (ex-info "cannot reach ollama at http://localhost:11434"
                  {:url "http://localhost:11434"})))

(defn- sema-state-ref
  ([] (sema-state-ref fake-embedder))
  ([embedder]
   (atom {:cosmos c/empty-cosmos
          :noema  {:model "fake-model" :url "http://localhost:11434"
                   :embedder    embedder
                   :sidecar-path nil
                   :vectors     {}}})))

(defn- rpc-sema
  ([ref msg] (rpc-sema ref msg nil))
  ([ref msg id]
   (json/parse-string (mcp/handle-line ref (json/generate-string
                                            (merge {"jsonrpc" "2.0" "id" (or id 99)
                                                    "method"  "tools/call"}
                                                   msg)))
                      true)))

(defn- sema-admit
  "Admits one payload piece through the real write path; returns its topos."
  [ref id payload]
  (let [result (:result (rpc-sema ref {"params" {"name" "kb_admit"
                                                 "arguments" {"piece" {:kind :payload
                                                                       :payload payload}}}}
                                      id))]
    (:topos (edn/read-string (-> result :content first :text)))))

(deftest kb-search-mode-validation-fails-honestly
  (let [ref (sema-state-ref)
        res (rpc-sema ref {"params" {"name"    "kb_search"
                                     "arguments" {"query" "x" "mode" "psychic"}}})]
    (is (true? (-> res :result :isError)))
    (is (.contains ^String (-> res :result :content first :text) "bad-mode"))))

(deftest kb-search-semantic-ranks-by-meaning-and-caches-vectors
  (let [ref      (sema-state-ref)
        t-alpha  (sema-admit ref 30 "alpha piece about enfilades")
        t-beta   (sema-admit ref 31 "beta piece about tumblers")
        res      (rpc-sema ref {"params" {"name"    "kb_search"
                                          "arguments" {"query" "alpha alpha"
                                                       "mode"  "semantic"
                                                       "warm"  true}}} 32)
        ;; ONE SHAPE PER MODE (2026-10-16): semantic is the map form, hits under :hits
        body     (edn/read-string (-> res :result :content first :text))
        hits     (:hits body)]
    (is (false? (-> res :result :isError)))
    (is (not (contains? body :results)) "no wrapper: the flags are keys on the map")
    ;; the query [2 0] matches the alpha piece exactly; beta is orthogonal
    (is (= [t-alpha t-beta] (mapv :topos hits)))
    (is (= 1.0 (:score (first hits))))
    (is (.contains ^String (:text (first hits)) "alpha"))
    ;; lazily filled sidecar: both pieces now cached under their model id
    (is (= #{t-alpha t-beta} (set (keys (get-in @ref [:noema :vectors "fake-model"])))))))

(deftest a-cold-semantic-request-answers-lexically-and-names-the-unbuilt-vector-leg
  ;; CLAUSE-2 RESPONSE SHAPE (2026-12-01): with no warm graph a semantic request must NOT build or scan
  ;; vectors - it answers lexically, instantly, typed by :index-states, never an error and never a silent empty.
  (let [ref  (sema-state-ref)
        _    (sema-admit ref 60 "alpha piece about enfilades")
        _    (sema-admit ref 61 "beta piece about tumblers")
        res  (rpc-sema ref {"params" {"name"    "kb_search"
                                      "arguments" {"query" "enfilades"
                                                   "mode"  "semantic"}}})
        body (edn/read-string (-> res :result :content first :text))]
    (is (false? (-> res :result :isError)))
    (is (= :unbuilt (get-in body [:index-states :vector])) "the vector leg is named as unbuilt")
    (is (= :ok (get-in body [:index-states :lexical])))
    (is (true? (:degraded body)))
    (is (seq (:hits body)) "the lexical leg answered")
    (is (empty? (get-in @ref [:noema :vectors "fake-model"]))
        "nothing was embedded on the request path")))

(deftest kb-search-hybrid-fuses-with-component-scores
  (let [ref     (sema-state-ref)
        _       (sema-admit ref 40 "docuverse alpha")
        _       (sema-admit ref 41 "docuverse beta")
        res     (rpc-sema ref {"params" {"name"    "kb_search"
                                         "arguments" {"query" "docuverse"
                                                      "mode"  "hybrid" "warm" true}}} 42)
        payload (edn/read-string (-> res :result :content first :text))]
    (is (false? (-> res :result :isError)))
    (is (false? (:degraded payload)))
    (is (= 2 (count (:hits payload))))
    (doseq [{:keys [score lexical-score semantic-score snippet]} (:hits payload)]
      (is (number? score))
      (is (number? lexical-score))
      (is (number? semantic-score))
      (is (.contains ^String snippet "docuverse")))))

(deftest semantic-mode-degrades-flagged-like-hybrid
  ;; audit S9, ACCEPTED round 4: both semantic modes degrade uniformly,
  ;; loudly flagged — never a hard error when the embedder is down
  (let [ref (sema-state-ref boom-embedder)
        _   (sema-admit ref 50 "alpha piece")
        res (rpc-sema ref {"params" {"name"    "kb_search"
                                     "arguments" {"query" "alpha" "mode" "semantic"}}} 51)]
    (is (false? (-> res :result :isError)))
    (let [body (edn/read-string (-> res :result :content first :text))]
      (is (= true (:degraded body)))
      (is (vector? (:hits body))))))

(deftest hybrid-mode-degrades-to-lexical-loudly-when-embeddings-unreachable
  (let [ref     (sema-state-ref boom-embedder)
        _       (sema-admit ref 60 "docuverse alpha")
        _       (sema-admit ref 61 "docuverse beta")
        res     (rpc-sema ref {"params" {"name"    "kb_search"
                                         "arguments" {"query" "docuverse"
                                                      "mode"  "hybrid"
                                                      "warm"  true}}} 62)
        payload (edn/read-string (-> res :result :content first :text))]
    ;; NOT an error — but never a silent fallback either
    (is (false? (-> res :result :isError)))
    (is (true? (:degraded payload)))
    (is (.contains ^String (:cause payload) "ollama"))
    (is (= 2 (count (:hits payload))))
    (is (every? :snippet (:hits payload)))))

(deftest kb-similar-suggests-neighbors-without-touching-links
  (let [ref    (sema-state-ref)
        t1     (sema-admit ref 70 "alpha original")
        t2     (sema-admit ref 71 "alpha twin")
        t3     (sema-admit ref 72 "beta unrelated")
        before (c/links-from (:cosmos @ref) t1)
        res    (rpc-sema ref {"params" {"name"    "kb_similar"
                                        "arguments" {"topos" t1}}} 73)
        body   (edn/read-string (-> res :result :content first :text))
        hits   (:neighbors body)]
    (is (false? (-> res :result :isError)))
    ;; ONE SHAPE (F3): a map carrying :neighbors at EVERY coverage — the bare
    ;; vector is gone, so no client has to check `vector?` before reading.
    (is (map? body))
    (is (vector? hits))
    ;; self dropped, twin first (identical vector), beta last at honest 0.0
    (is (= [t2 t3] (mapv :topos hits)))
    (is (= 1.0 (:score (first hits))))
    (is (zero? (:score (second hits))))
    ;; SUGGESTIONS ONLY: the graph is untouched
    (is (= before (c/links-from (:cosmos @ref) t1)))
    (is (empty? (get-in @ref [:links-fwd t1])))))

(deftest kb-similar-unknown-topos-fails-early
  (let [res (rpc-sema (sema-state-ref)
                      {"params" {"name"    "kb_similar"
                                 "arguments" {"topos" "not-a-digest"}}} 74)]
    (is (true? (-> res :result :isError)))
    (is (.contains ^String (-> res :result :content first :text) "bad-topos")
        "a malformed address is :bad-topos, the same spelling every other read uses")))

(deftest kb-similar-answers-the-same-shape-when-the-backend-is-unreachable
  ;; F3: the backend-down case used to be a THIRD shape
  ;; (`{:status :error :cause "…"}`). It is now the same map with an empty
  ;; :neighbors and the honest flags (audit S9's uniform loud degrade) — only
  ;; the ADDRESS refusals above stay typed `:status :error`.
  (let [ref  (sema-state-ref boom-embedder)
        t    (sema-admit ref 80 "alpha piece that needs embedding")
        res  (rpc-sema ref {"params" {"name"    "kb_similar"
                                      "arguments" {"topos" t}}} 81)
        body (edn/read-string (-> res :result :content first :text))]
    (is (false? (-> res :result :isError)))
    (is (map? body))
    (is (true? (:degraded body)))
    (is (= [] (:neighbors body)))
    (is (string? (:cause body)))))

;; --- ANN round (roadmap R1 hardening): edit-staleness + persist discipline ----

(deftest ann-refreshes-graph-when-a-cached-vector-value-changes
  ;; tester round-ANN finding 1: a vector value that changes UNDER an existing
  ;; topos must reach the graph - silent staleness is the failure mode this
  ;; guards against. Same-address vectors cannot change through normal fills
  ;; (missing-only merge), which is exactly why a stale cache can go unnoticed.
  (let [ref  (sema-state-ref)
        ta   (sema-admit ref 50 "alpha piece")
        tb   (sema-admit ref 51 "beta piece")
        _    (rpc-sema ref {"params" {"name" "kb_search"
                                      "arguments" {"query" "alpha alpha"
                                                   "mode"  "semantic" "warm" true}}} 52)
        m    (get-in @ref [:noema :model])
        vs   (get-in @ref [:noema :vectors m])
        ;; simulate a stale/merged cache: beta's value silently differs now
        vs2  (assoc vs tb [0.0 9.0])
        {:keys [graph]} (#'mcp/ensure-ann! ref vs2)]
    (is (= #{ta tb} (hnsw/members graph)) "membership survives the refresh")
    (is (= [0.0 9.0] (get-in graph [:vectors tb]))
        "graph geometry reflects the NEW value, not the stale one")))

(deftest ann-insertion-defers-sidecar-writes-to-barriers
  ;; tester round-ANN finding 2: extending the graph must NOT rewrite the
  ;; whole sidecar per insert; durability rides kb_persist / fill batches.
  (let [dir     (str (Files/createTempDirectory
                      "kb-ann-persist" (make-array java.nio.file.attribute.FileAttribute 0)))
        path    (str dir "/cosmos.edn.noema.edn")
        ref     (doto (sema-state-ref)
                  (swap! assoc-in [:noema :sidecar-path] path))
        _       (sema-admit ref 70 "seed piece about enfilades")
        _       (rpc-sema ref {"params" {"name" "kb_search"
                                         "arguments" {"query" "enfilades enfilades"
                                                      "mode"  "semantic" "warm" true}}} 71)
        _       (is (.exists ^File (File. path))
                   "vector FILL persists as before (bounded batch)")
        before  (slurp path)
        m       (get-in @ref [:noema :model])
        ;; a hand-added topos joins the cache without any fill: extending the
        ;; graph is pure in-memory work and writes NOTHING to disk
        tk      (topos/of "hand-added-node")
        vs      (assoc (get-in @ref [:noema :vectors m]) tk [3.0 0.0])]
    (swap! ref assoc-in [:noema :vectors m] vs)
    (rpc-sema ref {"params" {"name" "kb_search"
                             "arguments" {"query" "enfilades enfilades"
                                          "mode"  "semantic" "warm" true}}} 72)
    (is (contains? (hnsw/members (get-in @ref [:noema :ann :graph])) tk)
        "insert happened")
    (is (= before (slurp path))
        "sidecar untouched by graph extension"))
  ;; ...but kb_persist IS the barrier for derived data too:
  (let [dir     (str (Files/createTempDirectory
                      "kb-ann-barrier" (make-array java.nio.file.attribute.FileAttribute 0)))
        path    (str dir "/cosmos.edn.noema.edn")
        ref     (doto (sema-state-ref)
                  (swap! assoc-in [:noema :sidecar-path] path))]
    (sema-admit ref 74 "barrier piece")
    (rpc-sema ref {"params" {"name" "kb_search"
                             "arguments" {"query" "barrier piece" "mode" "semantic" "warm" true}}} 75)
    (rpc-sema ref {"params" {"name" "kb_persist" "arguments" {}}} 76)
    (let [env (edn/read-string (slurp path))]
      (is (contains? env :format) "envelope shape on disk after barrier")
      (is (map? (:ann env)) "ANN state persisted with the barrier")
      (is (= (set (keys (get (:vectors env) "fake-model")))
             (set (keys (get-in @ref [:noema :vectors "fake-model"]))))
          "vectors durable too"))))

(deftest lazy-vector-fills-persist-through-the-sidecar
  (let [dir     (str (Files/createTempDirectory "kb-noema-sidecar"
                                                 (make-array java.nio.file.attribute.FileAttribute 0)))
        sidecar (str dir "/cosmos.edn.noema.edn")
        ref     (doto (sema-state-ref)
                  (swap! assoc-in [:noema :sidecar-path] sidecar))]
    (sema-admit ref 80 "alpha piece")
    ;; a semantic call fills the cache AND writes the sidecar beside the cosmos
    (rpc-sema ref {"params" {"name"    "kb_search"
                             "arguments" {"query" "alpha" "mode" "semantic" "warm" true}}} 81)
    (let [on-disk    (edn/read-string (slurp sidecar))
          model-vecs (get (:vectors on-disk) "fake-model")]
      (is (= 1 (count model-vecs)))
      (is (topos/valid? (first (keys model-vecs))))
      (is (vector? (first (vals model-vecs))))
      ;; restore shape: loadable back as the same derived data
      (is (= on-disk (edn-store/restore-sidecar sidecar))))))

;; --- Tier-1 hardening: durability (audit C1), stats (C8), caps (C4) --------------

(defn- stored-ref
  "A server-state holder backed by a real EDN store in a temp dir."
  []
  (let [dir   (str (Files/createTempDirectory "kb-persist-test"
                                                 (make-array java.nio.file.attribute.FileAttribute 0)))
        path  (str dir "/cosmos.edn")
        store (edn-store/edn-store path)
        _     (store/save! store c/empty-cosmos)]
    {:ref    (atom {:cosmos c/empty-cosmos :noema {} :store store})
     :path   path}))

(defn- rpc-on [ref msg]
  (json/parse-string (mcp/handle-line ref (json/generate-string msg)) true))

(deftest writes-auto-persist-through-the-backing-store
  ;; audit C1: agent writes must survive a restart
  (let [{:keys [ref path]} (stored-ref)
        piece {:kind :payload :payload "durable note"
               :demiourgos {:name "agent-kilo"}}
        resp  (rpc-on ref {"jsonrpc" "2.0" "id" 90 "method" "tools/call"
                           "params" {"name" "kb_admit" "arguments" {"piece" piece}}})]
    (is (false? (-> resp :result :isError)))
    (is (.contains ^String (-> resp :result :content first :text) ":persisted true"))
    ;; simulate restart: restore from disk and find the write
    (let [k2 (store/restore (edn-store/edn-store path))]
      (is (= "durable note"
             (:payload (c/hyle-at k2 (d/topos-of nil piece))))))))

(deftest kb-persist-flushes-explicitly
  (let [{:keys [ref path]} (stored-ref)]
    ;; break auto-persistence by removing the store, then flush manually
    (swap! ref assoc :store (edn-store/edn-store path))
    (let [resp (rpc-on ref {"jsonrpc" "2.0" "id" 91 "method" "tools/call"
                            "params" {"name" "kb_persist" "arguments" {}}})]
      (is (false? (-> resp :result :isError)))
      (is (.contains ^String (-> resp :result :content first :text) ":persisted true")))))

(deftest kb-persist-without-store-fails-honestly
  (let [resp (rpc-on (plain-ref c/empty-cosmos)
                     {"jsonrpc" "2.0" "id" 92 "method" "tools/call"
                      "params" {"name" "kb_persist" "arguments" {}}})]
    (is (true? (-> resp :result :isError)))
    (is (.contains ^String (-> resp :result :content first :text) "no-store-configured"))))

(deftest kb-stats-answers-cheaply
  (let [resp (rpc-on kosmos-ref {"jsonrpc" "2.0" "id" 93 "method" "tools/call"
                              "params" {"name" "kb_stats" "arguments" {}}})
        stats (edn/read-string (-> resp :result :content first :text))]
    (is (false? (-> resp :result :isError)))
    ;; fixture: 1 payload + 1 methexis participation piece
    (is (= 2 (:topos stats)))
    (is (= 1 (:methexeis stats)))
    (is (= 0 (:syntagmata stats)))
    (is (= 0 (:link-arcs stats)))
    (is (= 1 (:authors stats)))))

(deftest kb-stats-honors-author-limit-on-the-wire
  ;; the snake_case wire spelling (author_limit) reaches the facade's
  ;; :author-limit; absent keeps the documented default window
  (let [ref  (plain-ref
              (reduce (fn [k i]
                        (c/admit k (topos (format "wire-autore-%02d" i))
                                 {:kind :payload :payload (str "p" i)
                                  :demiourgos {:name (format "w-%02d" i)}}))
                      c/empty-cosmos (range 5)))
        call (fn [args]
               (edn/read-string
                (-> (rpc-on ref {"jsonrpc" "2.0" "id" 97 "method" "tools/call"
                                 "params" {"name" "kb_stats" "arguments" args}})
                    :result :content first :text)))]
    (is (= 3 (count (:author-sample (call {"author_limit" 3})))))
    (is (= ["w-00" "w-01" "w-02"] (:author-sample (call {"author_limit" 3}))))
    (is (= 5 (count (:author-sample (call {})))))))

(deftest by-author-is-bounded-by-default
  ;; audit C4: provenance queries carry an explicit total + bounded window
  (let [resp (rpc-on kosmos-ref {"jsonrpc" "2.0" "id" 94 "method" "tools/call"
                              "params" {"name" "kb_by_author"
                                        "arguments" {"name" "gabibbo"}}})
        body (edn/read-string (-> resp :result :content first :text))]
    (is (= 1 (:total body)))
    (is (= 1 (count (:topoi body))))
    (is (zero? (:offset body)))))

(deftest search-index-is-cached-on-cosmos-identity
  ;; audit C5: consecutive searches reuse the index; a write invalidates it
  (let [ref (plain-ref @kosmos-ref)
        q   {"params" {"name"    "kb_search"
                       "arguments" {"query" "testo"}}}
        _   (rpc-on ref (merge {"jsonrpc" "2.0" "id" 95 "method" "tools/call"} q))
        cached1 (get-in @ref [:zetesis :cosmos])
        _   (rpc-on ref (merge {"jsonrpc" "2.0" "id" 96 "method" "tools/call"} q))]
    ;; second search hit the cache: same cosmos value still cached
    (is (identical? cached1 (:cosmos @ref)))
    (is (identical? cached1 (get-in @ref [:zetesis :cosmos])))
    ;; a write swaps a new cosmos in -> cache must be invalidated
    (rpc-on ref {"jsonrpc" "2.0" "id" 97 "method" "tools/call"
                 "params" {"name" "kb_admit"
                           "arguments" {"piece" {:kind :payload
                                                 :payload "cache busting note"
                                                 :demiourgos {:name "cacher"}}}}})
    (is (not (identical? cached1 (:cosmos @ref))))
    (is (identical? cached1 (get-in @ref [:zetesis :cosmos]))) ; stale until next search
    (rpc-on ref (merge {"jsonrpc" "2.0" "id" 98 "method" "tools/call"} q))
    (is (identical? (:cosmos @ref) (get-in @ref [:zetesis :cosmos])))))

;; --- audit round 2: kb_transclude (S6), defer-persist (C9), share guard (C4) -------

(deftest kb-transclude-authors-a-real-methexis
  (let [{:keys [ref path]} (stored-ref)
        admit-res (rpc-on ref {"jsonrpc" "2.0" "id" 100 "method" "tools/call"
                               "params" {"name" "kb_admit"
                                         "arguments" {"piece" {:kind :payload
                                                               :payload "glossary entry"
                                                               :demiourgos {:name "lexicographer"}}}}})
        src       (-> admit-res :result :content first :text edn/read-string :topos)
        tr-res    (rpc-on ref {"jsonrpc" "2.0" "id" 101 "method" "tools/call"
                               "params" {"name" "kb_transclude"
                                         "arguments" {"source" src}}})
        tr-body   (edn/read-string (-> tr-res :result :content first :text))]
    (is (false? (-> tr-res :result :isError)))
    (is (topos/valid? (:methexis-topos tr-body)))
    ;; resolve the participation back to the origin over MCP
    (let [res-res (rpc-on ref {"jsonrpc" "2.0" "id" 102 "method" "tools/call"
                               "params" {"name" "kb_methexis_resolve"
                                         "arguments" {"topos" (:methexis-topos tr-body)}}})]
      (is (= "glossary entry" (-> res-res :result :content first :text edn/read-string :piece :payload))))))

(deftest writes-can-defer-persistence
  ;; audit C9: durability vs throughput is the agent's choice per write
  (let [{:keys [ref path]} (stored-ref)
        resp   (rpc-on ref {"jsonrpc" "2.0" "id" 103 "method" "tools/call"
                            "params" {"name" "kb_admit"
                                      "arguments" {"defer" true
                                                   "piece" {:kind :payload
                                                            :payload "lazy note"
                                                            :demiourgos {:name "deferrer"}}}}})
        body   (edn/read-string (-> resp :result :content first :text))]
    (is (false? (-> resp :result :isError)))
    (is (false? (:persisted body)))
    ;; not flushed yet: the note is absent from the disk snapshot
    (let [k-disk (store/restore (edn-store/edn-store path))]
      (is (nil? (c/hyle-at k-disk (d/topos-of nil {:kind :payload
                                                   :payload "lazy note"
                                                   :demiourgos {:name "deferrer"}})))))
    ;; explicit barrier flushes it
    (rpc-on ref {"jsonrpc" "2.0" "id" 104 "method" "tools/call"
                 "params" {"name" "kb_persist" "arguments" {}}})
    (let [k-disk (store/restore (edn-store/edn-store path))]
      (is (= "lazy note"
             (:payload (c/hyle-at k-disk (d/topos-of nil {:kind :payload
                                                          :payload "lazy note"
                                                          :demiourgos {:name "deferrer"}}))))))))

(deftest kb-share-without-root-requires-confirmation
  (let [guard-res (rpc-on (plain-ref c/empty-cosmos)
                          {"jsonrpc" "2.0" "id" 105 "method" "tools/call"
                           "params" {"name" "kb_share" "arguments" {}}})]
    (is (true? (-> guard-res :result :isError)))
    (is (.contains ^String (-> guard-res :result :content first :text) "share-requires-root-or-all"))))

(deftest by-author-honors-client-paging
  ;; audit C4b: limit/offset are declared in the schema AND honored
  (let [p1 (rpc-on kosmos-ref {"jsonrpc" "2.0" "id" 106 "method" "tools/call"
                               "params" {"name" "kb_by_author"
                                         "arguments" {"name" "gabibbo" "limit" 1 "offset" 0}}})
        body (edn/read-string (-> p1 :result :content first :text))]
    (is (= 1 (:total body)))
    (is (= 1 (count (:topoi body))))
    (is (zero? (:offset body)))))

;; --- Tier 2 / audit C10: incremental embedding -------------------------------------

(defn- cold-corpus-ref
  "A semantic server over `n` fresh pieces — nothing embedded yet."
  [n]
  (let [ref (sema-state-ref)]
    (dotimes [i n]
      (sema-admit ref 300 (str "cold piece number " i " about topic " (mod i 3))))
    ref))

(deftest semantic-search-flags-partial-coverage
  ;; budget smaller than corpus -> results carry :indexing coverage
  (let [ref (cold-corpus-ref 6)
        _   (sema-admit ref 306 "zzz blankless")
        res (binding [mcp/*max-fill-per-call* 2]
              (rpc-sema ref {"params" {"name"    "kb_search"
                                       "arguments" {"query" "cold piece" "mode" "semantic" "warm" true}}}))]
    (is (false? (-> res :result :isError)))
    (let [body (edn/read-string (-> res :result :content first :text))]
      (is (= {:covered 2 :total 7} (:indexing body)))
      ;; ONE SHAPE PER MODE (2026-10-16): semantic is ALWAYS the map form, with
      ;; the coverage flag as a key on it — never a wrapper holding :results.
      (is (vector? (:hits body)))
      (is (not (contains? body :results))))))

(deftest kb-embed-converges-to-full-coverage
  (let [ref   (cold-corpus-ref 5)
        embed (fn [limit]
                (-> (rpc-sema ref {"params" {"name"    "kb_embed"
                                             "arguments" (if limit {"limit" limit} {})}})
                    :result :content first :text edn/read-string))
        step1 (embed 2)
        step2 (embed 2)
        step3 (embed 10)]
    (is (= {:status :ok :filled 2 :covered 2 :remaining 3} (select-keys step1 [:status :filled :covered :remaining])))
    (is (= 2 (:filled step2)))
    (is (zero? (:remaining step3)))
    ;; converged: a search no longer flags indexing
    (let [res (rpc-sema ref {"params" {"name"    "kb_search"
                                       "arguments" {"query" "cold piece" "mode" "semantic"}}})]
      (is (nil? (-> res :result :content first :text edn/read-string :indexing))))))

;; --- fault isolation in the fill path (production defect) --------------------------
;; Measured: in the first 250 missing pieces exactly ONE payload (an
;; epicintel-project JSON, 14,753 chars) failed with HTTP 500; 249 succeeded —
;; yet the all-or-nothing batch rolled EVERY vector back and coverage never
;; moved. These tests pin the fixed contract: bounded chunks, per-text
;; fallback, skip-and-record, partial progress persisted, convergence.

(defn- embed-call
  "Invokes kb_embed over `ref` (optionally with a limit) and returns the EDN body."
  ([ref] (embed-call ref nil))
  ([ref limit]
   (-> (rpc-sema ref {"params" {"name"      "kb_embed"
                                "arguments" (if limit {"limit" limit} {})}})
       :result :content first :text edn/read-string)))

(deftest kb-embed-chunks-embedder-calls
  ;; one embedder call must never carry more than *embed-chunk-size* texts:
  ;; bounded chunks are what make a failure cheap to localize.
  (let [sizes    (atom [])
        embedder (fn [texts]
                   (swap! sizes conj (count texts))
                   (mapv (constantly [1.0]) texts))
        ref      (sema-state-ref embedder)]
    (dotimes [i 7]
      (sema-admit ref (+ 600 i) (str "chunked piece number " i)))
    (binding [mcp/*embed-chunk-size* 2]
      (let [body (embed-call ref 10)]
        (is (= 7 (:covered body)))
        (is (zero? (:remaining body)))))
    (is (seq @sizes))
    (is (every? #(<= % 2) @sizes) "no embedder call exceeds the chunk bound")
    (is (= 4 (count @sizes)) "7 texts / 2 => 3 full chunks + 1 remainder")))

(deftest kb-embed-isolates-a-poison-payload-and-converges
  (let [poison   "poison payload the model rejects"
        embedder (fn [texts]
                   (mapv (fn [t]
                           (if (= t poison)
                             (throw (ex-info "ollama embeddings call failed"
                                             {:status 500
                                              :body   "{\"error\":\"nope\"}"}))
                             [1.0 0.0]))
                         texts))
        dir      (str (Files/createTempDirectory
                       "kb-skip-sidecar"
                       (make-array java.nio.file.attribute.FileAttribute 0)))
        sidecar  (str dir "/cosmos.edn.noema.edn")
        ref      (doto (sema-state-ref embedder)
                   (swap! assoc-in [:noema :sidecar-path] sidecar))]
    (sema-admit ref 500 "alpha good one")
    (let [bad (sema-admit ref 501 poison)]
      (sema-admit ref 502 "beta good two")
      (let [step1 (embed-call ref nil)]
        (is (= :ok (:status step1)))
        (is (= 2 (:filled step1)) "the GOOD siblings still got vectors")
        (is (= 2 (:covered step1)))
        (is (zero? (:remaining step1)) "the offender cannot block convergence")
        (is (= {bad :embed-failed} (:skipped step1)) "skip recorded, not silent"))
      ;; the sidecar IS written, with the good vectors and without the poison
      (let [on-disk (edn/read-string (slurp sidecar))]
        (is (= 2 (count (get (:vectors on-disk) "fake-model"))))
        (is (not (contains? (get (:vectors on-disk) "fake-model") bad))))
      (is (= #{bad} (set (keys (get-in @ref [:noema :skipped])))))
      ;; a repeat fill CONVERGES: no retry loop, skip still reported
      (let [step2 (embed-call ref nil)]
        (is (zero? (:filled step2)))
        (is (zero? (:remaining step2)))
        (is (= 1 (:skipped-count step2)))
        (is (= {bad :embed-failed} (:skipped step2)))))))

(deftest coverage-advances-past-a-bad-payload
  ;; THE production regression: one failing text in a full-budget batch used
  ;; to take the whole batch (and its 249 successes) down with it.
  (let [poison   "unique unembeddable payload"
        embedder (fn [texts]
                   (mapv (fn [t]
                           (if (= t poison)
                             (throw (ex-info "boom" {:status 500}))
                             [1.0]))
                         texts))
        ref      (sema-state-ref embedder)]
    (sema-admit ref 700 "good one")
    (sema-admit ref 701 poison)
    (sema-admit ref 702 "good two")
    (sema-admit ref 703 "good three")
    (is (zero? (count (get-in @ref [:noema :vectors "fake-model"]))))
    (let [body (binding [mcp/*max-fill-per-call* 250] (embed-call ref 250))]
      (is (= 3 (:covered body)) "coverage ADVANCED (the batch was not rolled back)")
      (is (zero? (:remaining body)))
      (is (= 3 (count (get-in @ref [:noema :vectors "fake-model"])))))))

(deftest an-unreachable-embedder-is-not-recorded-as-unembeddable
  ;; the skip heuristic must never turn a transport outage into "this whole
  ;; corpus is unembeddable": with NO sibling success and no context-length
  ;; error, the failure propagates (kb_embed errors; search degrades loudly).
  (let [ref (sema-state-ref boom-embedder)]
    (sema-admit ref 800 "alpha piece")
    (let [body (embed-call ref nil)]
      (is (= :error (:status body)))
      (is (empty? (get-in @ref [:noema :skipped]))
          "an outage leaves no permanent skip record"))))

(deftest skipped-topoi-are-surfaced-in-search-and-stats
  (let [poison   "poison"
        embedder (fn [texts]
                   (mapv (fn [t]
                           (if (= t poison)
                             (throw (ex-info "x" {:status 500}))
                             [1.0]))
                         texts))
        ref      (sema-state-ref embedder)]
    (sema-admit ref 900 "alpha searchable piece")
    (sema-admit ref 901 poison)
    (embed-call ref nil)                    ;; converges: 1 covered, 1 skipped
    (let [body (-> (rpc-sema ref {"params" {"name" "kb_search"
                                            "arguments" {"query" "alpha"
                                                         "mode"  "semantic"}}})
                   :result :content first :text edn/read-string)]
      (is (= 1 (get-in body [:indexing :skipped])) "search flags the skip")
      (is (= 1 (get-in body [:indexing :covered])))
      (is (= 1 (get-in body [:indexing :total]))))
    (let [stats (-> (rpc-sema ref {"params" {"name" "kb_stats" "arguments" {}}})
                    :result :content first :text edn/read-string)]
      (is (= 1 (:vectors-skipped stats)))
      (is (= 1 (:vectors-covered stats))))))

(deftest similar-also-reports-partial-coverage
  (let [ref (cold-corpus-ref 4)
        src (sema-admit ref 310 "cold piece number 0 about topic 0")
        ;; seed ONLY the queried piece: coverage starts at 1 of 5
        _   (swap! ref assoc-in [:noema :vectors "fake-model"] {src [0 0]})
        res (binding [mcp/*max-fill-per-call* 2]
              (rpc-sema ref {"params" {"name"    "kb_similar"
                                       "arguments" {"topos" src}}}))
        body (edn/read-string (-> res :result :content first :text))]
    (is (false? (-> res :result :isError)))
    (let [{:keys [covered total]} (:indexing body)]
      ;; src duplicates corpus piece #0 -> same topos -> 4 embeddable total
      (is (= 3 covered))
      (is (= 4 total)))))

;; --- Tier 2 / audit C9: persistence modes -------------------------------------------

(defn- stored-ref-with-mode
  "A persisted server-state in the given KB_PERSIST_MODE."
  [mode]
  (let [dir   (str (Files/createTempDirectory "kb-mode-test"
                                                 (make-array java.nio.file.attribute.FileAttribute 0)))
        path  (str dir "/cosmos.edn")
        store (edn-store/edn-store path)
        _     (store/save! store c/empty-cosmos)]
    {:ref  (atom {:cosmos c/empty-cosmos :noema {} :store store
                  :persist-mode mode :persist-debounce-ms 200})
     :path path}))

(def ^:private mode-note-piece
  {:kind :payload :payload "mode probe" :demiourgos {:name "moder"}})

(deftest debounced-writes-queue-and-drain
  ;; audit C9: writes return instantly; durability lands via flush-pending!
  (let [{:keys [ref path]} (stored-ref-with-mode "debounced")
        resp (rpc-on ref {"jsonrpc" "2.0" "id" 110 "method" "tools/call"
                          "params" {"name" "kb_admit"
                                    "arguments" {"piece" mode-note-piece}}})
        body (edn/read-string (-> resp :result :content first :text))]
    ;; fast write, not yet on disk
    (is (false? (:persisted body)))
    (is (nil? (c/hyle-at (store/restore (edn-store/edn-store path))
                         (d/topos-of nil mode-note-piece))))
    ;; background drain equivalent: one flush-pending! step persists it
    (is (true? (mcp/flush-pending! ref)))
    (is (= "mode probe" (:payload (c/hyle-at (store/restore (edn-store/edn-store path))
                                             (d/topos-of nil mode-note-piece))))))
  ;; queue is empty afterwards: a second flush is a no-op
  )

(deftest manual-mode-never-flushes-until-barrier
  (let [{:keys [ref path]} (stored-ref-with-mode "manual")
        _ (rpc-on ref {"jsonrpc" "2.0" "id" 111 "method" "tools/call"
                       "params" {"name" "kb_admit"
                                 "arguments" {"piece" mode-note-piece}}})]
    (is (nil? (c/hyle-at (store/restore (edn-store/edn-store path))
                         (d/topos-of nil mode-note-piece))))
    ;; explicit barrier
    (let [p (rpc-on ref {"jsonrpc" "2.0" "id" 112 "method" "tools/call"
                         "params" {"name" "kb_persist" "arguments" {}}})]
      (is (false? (-> p :result :isError))))
    (is (= "mode probe" (:payload (c/hyle-at (store/restore (edn-store/edn-store path))
                                             (d/topos-of nil mode-note-piece)))))))

(deftest eager-mode-still-persists-synchronously
  ;; C1 regression guard: default mode unchanged
  (let [{:keys [ref path]} (stored-ref-with-mode "eager")
        resp (rpc-on ref {"jsonrpc" "2.0" "id" 113 "method" "tools/call"
                          "params" {"name" "kb_admit"
                                    "arguments" {"piece" mode-note-piece}}})]
    (is (.contains ^String (-> resp :result :content first :text) ":persisted true"))
    (is (= "mode probe" (:payload (c/hyle-at (store/restore (edn-store/edn-store path))
                                             (d/topos-of nil mode-note-piece)))))))

(deftest dirty-queue-survives-a-concurrent-newer-write
  ;; identity check: flushing a STALE captured value must not clear a newer one
  (let [{:keys [ref path]} (stored-ref-with-mode "manual")
        _ (rpc-on ref {"jsonrpc" "2.0" "id" 114 "method" "tools/call"
                       "params" {"name" "kb_admit"
                                 "arguments" {"piece" mode-note-piece}}})
        first-dirty (:dirty-cosmos @ref)
        _ (rpc-on ref {"jsonrpc" "2.0" "id" 115 "method" "tools/call"
                       "params" {"name" "kb_admit"
                                 "arguments" {"piece" {:kind :payload
                                                       :payload "newer note"
                                                       :demiourgos {:name "moder"}}}}})]
    ;; a drain that captured the FIRST value: saves it, but must NOT clear
    ;; the queue, which now holds the newer cosmos
    (is (true? (mcp/flush-pending! ref first-dirty)))
    (is (some? (:dirty-cosmos @ref)))
    ;; the next drain persists the newest and clears
    (is (true? (mcp/flush-pending! ref)))
    (is (nil? (:dirty-cosmos @ref)))
    (is (= "newer note" (:payload (c/hyle-at (store/restore (edn-store/edn-store path))
                                             (d/topos-of nil {:kind :payload
                                                              :payload "newer note"
                                                              :demiourgos {:name "moder"}})))))))

(deftest kb-page-headers-only-mode
  ;; retrieval-balance sketch: cheap crawls for link-following agents
  (let [res (rpc-on kosmos-ref {"jsonrpc" "2.0" "id" 120 "method" "tools/call"
                                "params" {"name" "kb_page"
                                          "arguments" {"n" 5 "include_payloads" false}}})
        body (edn/read-string (-> res :result :content first :text))]
    (is (false? (-> res :result :isError)))
    ;; fixture universe has 2 hyle (payload + methexis)
    (is (= 2 (count body)))
    (doseq [h body]
      (is (contains? h :topos))
      (is (contains? h :kind))
      (is (not (contains? h :payload))))))

;; --- audit C3/S5: structuredContent JSON alongside pr-str text ----------------------

(deftest tool-results-carry-structured-json
  ;; maps serialize as objects; keyword keys/values become strings
  (let [res (rpc-on kosmos-ref {"jsonrpc" "2.0" "id" 130 "method" "tools/call"
                                "params" {"name" "kb_stats" "arguments" {}}})
        sc  (-> res :result :structuredContent)]
    (is (false? (-> res :result :isError)))
    (is (map? sc))
    (is (= 1 (:authors sc)))
    (is (int? (:topos sc)))
    ;; text channel unchanged
    (is (.contains ^String (-> res :result :content first :text) ":authors"))))

(deftest list-results-wrap-as-result-object
  ;; MCP requires structuredContent be an OBJECT: bare arrays wrap
  (let [res (rpc-on kosmos-ref {"jsonrpc" "2.0" "id" 131 "method" "tools/call"
                                "params" {"name" "kb_page"
                                          "arguments" {"n" 5 "include_payloads" false}}})
        sc  (-> res :result :structuredContent)]
    (is (map? sc))
    (is (= 2 (count (:result sc))))
    (is (every? #(contains? % :kind) (:result sc)))
    (is (every? #(string? (:kind %)) (:result sc)))))

(deftest error-results-are-structured-too
  (let [res (rpc-on kosmos-ref {"jsonrpc" "2.0" "id" 132 "method" "tools/call"
                                "params" {"name" "kb_hyle_get"
                                          "arguments" {"topos" nil}}})
        sc  (-> res :result :structuredContent)]
    (is (true? (-> res :result :isError)))
    (is (= "error" (:status sc)))
    (is (map? (:cause sc)))))

(deftest oversized-results-skip-derivation
  ;; derivation re-reads the text; giant payloads opt out via the budget
  (binding [mcp/*structured-content-limit* 10]
    (let [res (rpc-on kosmos-ref {"jsonrpc" "2.0" "id" 133 "method" "tools/call"
                                  "params" {"name" "kb_stats" "arguments" {}}})]
      (is (nil? (-> res :result :structuredContent))))))

;; --- Tier 3: S8 optimistic concurrency + S7 kb_unlink -------------------------------

(deftest stale-if-match-refuses-write-with-conflict
  (let [{:keys [ref path]} (stored-ref-with-mode "eager")
        bad  (rpc-on ref {"jsonrpc" "2.0" "id" 140 "method" "tools/call"
                          "params" {"name" "kb_admit"
                                    "arguments" {"if-match" 999
                                                 "piece" mode-note-piece}}})
        body (edn/read-string (-> bad :result :content first :text))]
    (is (true? (-> bad :result :isError)))
    (is (= {:expected 999 :actual 0} (:conflict (:cause body))))
    ;; nothing written
    (is (nil? (c/hyle-at (store/restore (edn-store/edn-store path))
                         (d/topos-of nil mode-note-piece))))))

(deftest matching-if-match-writes-and-bumps-version
  (let [{:keys [ref path]} (stored-ref-with-mode "eager")
        p1   (rpc-on ref {"jsonrpc" "2.0" "id" 141 "method" "tools/call"
                          "params" {"name" "kb_admit"
                                    "arguments" {"if-match" 0
                                                 "piece" mode-note-piece}}})
        body (edn/read-string (-> p1 :result :content first :text))]
    (is (false? (-> p1 :result :isError)))
    (is (= 1 (:version body)))
    ;; next write with the OLD version now conflicts
    (let [p2 (rpc-on ref {"jsonrpc" "2.0" "id" 142 "method" "tools/call"
                          "params" {"name" "kb_admit"
                                    "arguments" {"if-match" 0
                                                 "piece" {:kind :payload
                                                          :payload "second"
                                                          :demiourgos {:name "moder"}}}}})]
      (is (true? (-> p2 :result :isError)))
      (is (= 1 (-> p2 :result :content first :text edn/read-string :cause :conflict :actual))))))

(deftest kb-unlink-removes-link-over-mcp
  (let [{:keys [ref]} (stored-ref-with-mode "eager")]
    (let [r1 (rpc-on ref {"jsonrpc" "2.0" "id" 150 "method" "tools/call"
                          "params" {"name" "kb_admit"
                                    "arguments" {"piece" {:kind :payload
                                                          :payload "note A"
                                                          :demiourgos {:name "un"}}}}})
          ta (-> r1 :result :content first :text edn/read-string :topos)
          r2 (rpc-on ref {"jsonrpc" "2.0" "id" 151 "method" "tools/call"
                          "params" {"name" "kb_admit"
                                    "arguments" {"piece" {:kind :payload
                                                          :payload "note B"
                                                          :demiourgos {:name "un"}}}}})
          tb (-> r2 :result :content first :text edn/read-string :topos)
          lk (rpc-on ref {"jsonrpc" "2.0" "id" 152 "method" "tools/call"
                          "params" {"name" "kb_link"
                                    "arguments" {"from" ta "to" tb}}})
          ul (rpc-on ref {"jsonrpc" "2.0" "id" 153 "method" "tools/call"
                          "params" {"name" "kb_unlink"
                                    "arguments" {"from" ta "to" tb}}})
          ul-body (edn/read-string (-> ul :result :content first :text))]
      (is (false? (-> lk :result :isError)))
      (is (false? (-> ul :result :isError)))
      (is (= ta (-> ul-body :from)))
      ;; backlinks empty after unlink
      (let [bl (rpc-on ref {"jsonrpc" "2.0" "id" 154 "method" "tools/call"
                            "params" {"name" "kb_links_backlinks"
                                      "arguments" {"topos" tb}}})]
        (is (= "[]" (-> bl :result :content first :text)))))))

(deftest stats-carries-version-and-vector-coverage
  (let [res (rpc-on kosmos-ref {"jsonrpc" "2.0" "id" 155 "method" "tools/call"
                                "params" {"name" "kb_stats" "arguments" {}}})
        body (edn/read-string (-> res :result :content first :text))]
    (is (int? (:version body)))
    (is (int? (:vectors-covered body)))
    (is (int? (:vectors-total body)))))

;; --- audit round 5, finding F: similar robustness at partial coverage ---------------

(deftest similar-resolves-methexis-pointers-transparently
  ;; kb_transclude a payload piece, then ask neighbors OF the participation
  (let [ref (sema-state-ref)
        t   (sema-admit ref 160 "alpha original")
        _   (rpc-on ref {"jsonrpc" "2.0" "id" 161 "method" "tools/call"
                         "params" {"name" "kb_transclude"
                                   "arguments" {"source" t}}})
        m   (c/methexis-topos t)
        res (rpc-sema ref {"params" {"name"    "kb_similar"
                                     "arguments" {"topos" m}}})
        body (edn/read-string (-> res :result :content first :text))]
    (is (false? (-> res :result :isError)))
    ;; full coverage -> the SAME map shape; participation excluded from own list
    (is (map? body))
    (is (vector? (:neighbors body)))
    (is (not-any? #(= (:topos %) m) (:neighbors body)))))

(deftest similar-targeted-fill-survives-partial-coverage
  ;; finding F: the queried topos must not depend on bulk-fill ordering
  (let [ref  (cold-corpus-ref 8)
        ;; fresh piece admitted AFTER the cold corpus; nothing embedded yet
        probe (sema-admit ref 162 "unique quokka fingerprint for targeted fill")
        res (binding [mcp/*max-fill-per-call* 1]
              (rpc-sema ref {"params" {"name"    "kb_similar"
                                       "arguments" {"topos" probe}}}))
        body (edn/read-string (-> res :result :content first :text))]
    (is (false? (-> res :result :isError)))
    ;; the queried topos got its vector via targeted fill and was excluded
    ;; from its own neighbor list
    (is (not-any? #(= (:topos %) probe) (:neighbors body)))
    (is (pos? (count (:neighbors body))))))

;; --- R2: persisted zetesis index -------------------------------------------------

(defn- r2-dir
  [tag]
  (str (Files/createTempDirectory tag (make-array java.nio.file.attribute.FileAttribute 0))))

(defn- r2-cosmos
  "Two-piece universe with discriminating payloads. Returns [kosmos t1 t2]."
  []
  (let [p1 {:kind :payload :payload "colibri ed enfiladi"
            :demiourgos {:name "gabibbo"}}
        p2 {:kind :payload :payload "strutture persistenti condivise"
            :demiourgos {:name "ceccherini"}}
        t1 (d/topos-of {} p1)
        t2 (d/topos-of {} p2)]
    [(-> c/empty-cosmos
         (c/admit t1 p1)
         (c/admit t2 p2))
     t1 t2]))

(deftest sidecar-envelope-carries-the-zetesis-index
  ;; The R2 envelope adds :zetesis next to :vectors/:ann; readers of older
  ;; shapes see nothing new (absent key), never a bogus partial index.
  (let [path (str (r2-dir "kb-zet-sidecar") "/cosmos.edn.noema.edn")
        idx {:postings {"token" {(topos "piece") 2}} :meta {} :n-docs 1}]
    (edn-store/save-sidecar! path {:vectors {} :ann nil :zetesis idx})
    (is (= idx (:zetesis (edn-store/restore-sidecar path)))
        "round-trips verbatim")
    (edn-store/save-sidecar! path {:vectors {} :ann nil})
    (is (not (contains? (edn-store/restore-sidecar path) :zetesis))
        "envelope without an index stays absent")))

(deftest persisted-index-warms-a-cold-boot
  ;; THE R2 contract: after restart, the FIRST search consumes zero O(n)
  ;; indexing work — the restored cosmos pairs with its persisted index.
  (let [dir (r2-dir "kb-zet-warm")
        cpath (str dir "/cosmos.edn")
        spath (str dir "/cosmos.edn.noema.edn")
        [kosmos t1 _] (r2-cosmos)]
    (store/save! (edn-store/edn-store cpath) kosmos)
    (edn-store/save-sidecar! spath
                             {:vectors {}
                              :ann nil
                              :zetesis (zetesis/persistable (zetesis/index-cosmos kosmos))})
    (let [state (mcp/build-state {:cosmos-path cpath})
          seeded-idx (get-in state [:zetesis :index])]
      (is (= kosmos (get-in state [:zetesis :cosmos])) "seeded for THIS cosmos")
      (is (some? seeded-idx) "index present from disk")
      (let [ref (atom state)
            resp (json/parse-string
                  (mcp/handle-line ref
                                   (json/generate-string
                                    {"jsonrpc" "2.0" "id" 9 "method" "tools/call"
                                     "params" {"name" "kb_search"
                                               "arguments" {"query" "colibri"}}}))
                  true)
            hits (edn/read-string (-> resp :result :content first :text))]
        ;; kb_search lexical returns a BARE vector of {:topos ... :snippet ...}
        (is (.contains ^String (:snippet (first hits)) "enfiladi")
            "hydrated snippets work: :texts rejoined from the restored cosmos")
        (is (= #{t1} (set (map :topos hits))))
        (is (identical? seeded-idx (get-in @ref [:zetesis :index]))
            "first search reused the seeded index verbatim (no O(n) rebuild)")))))

(deftest stale-persisted-index-is-discarded-not-trusted
  ;; Counts mismatch => the index cannot belong to this cosmos. Pieces are
  ;; immutable, so ANY real mutation changes the hyle count; a matching count
  ;; therefore implies search-equivalent membership (unlink mutates no hyle).
  (let [dir (r2-dir "kb-zet-stale")
        cpath (str dir "/cosmos.edn")
        spath (str dir "/cosmos.edn.noema.edn")
        [kosmos _ t2] (r2-cosmos)
        one-piece (-> c/empty-cosmos
                      (c/admit (topos "elsewhere") {:kind :payload
                                                    :payload "altro mondo"
                                                    :demiourgos {:name "x"}}))]
    (store/save! (edn-store/edn-store cpath) kosmos)
    (edn-store/save-sidecar! spath
                             {:vectors {} :ann nil
                              :zetesis (zetesis/persistable (zetesis/index-cosmos one-piece))})
    (let [state (mcp/build-state {:cosmos-path cpath})]
      (is (nil? (:zetesis state)) "foreign index not seeded")
      (let [ref (atom state)
            resp (json/parse-string
                  (mcp/handle-line ref
                                   (json/generate-string
                                    {"jsonrpc" "2.0" "id" 9 "method" "tools/call"
                                     "params" {"name" "kb_search"
                                               "arguments" {"query" "persistenti"}}}))
                  true)
            hits (edn/read-string (-> resp :result :content first :text))]
        (is (= #{t2} (set (map :topos hits)))
            "correctness unaffected: rebuild-on-mismatch")))))

(deftest persist-barrier-skips-stale-cache-and-strips-texts
  (let [dir (r2-dir "kb-zet-barrier")
        cpath (str dir "/cosmos.edn")
        spath (str dir "/cosmos.edn.noema.edn")]
    (store/save! (edn-store/edn-store cpath) c/empty-cosmos)
    (let [ref (atom {:cosmos c/empty-cosmos
                     :noema {:model "fake-model"
                             :embedder identity
                             :sidecar-path spath
                             :vectors {}}
                     :store (edn-store/edn-store cpath)
                     :version 0
                     :persist-mode "manual"
                     :persist-debounce-ms 200})
          id (atom 900)
          call (fn [name args]
                 (json/parse-string
                  (mcp/handle-line ref
                                   (json/generate-string
                                    {"jsonrpc" "2.0" "id" (swap! id inc)
                                     "method" "tools/call"
                                     "params" {"name" name "arguments" args}}))
                  true))]
      ;; write WITHOUT searching => cache stale relative to swapped cosmos
      (call "kb_admit" {"piece" {"kind" "payload" "payload" "primo pezzo"
                                 "demiourgos" {"name" "g"}}})
      (call "kb_persist" {})
      (is (not (contains? (edn/read-string (slurp spath)) :zetesis))
          "stale index never rides a barrier, and absence has no nil key")
      ;; search => cache now matches the CURRENT cosmos; a barrier records it,
      ;; minus the bulky :texts duplication
      (call "kb_search" {"query" "primo"})
      (call "kb_persist" {})
      (let [disk (:zetesis (edn/read-string (slurp spath)))]
        (is (some? disk) "fresh cache persisted")
        (is (= 1 (:n-docs disk)))
        (is (false? (contains? disk :texts))
            ":texts dropped - rehydrated at boot, payloads live once")))))

;; --- R3: background embedder ------------------------------------------------------

(defn- wait-for
  "Tolerant poll: waits up to `ms` for `(pred)`; returns its value or nil."
  [pred ms]
  (let [deadline (+ (System/nanoTime) (* ms 1000000))]
    (loop []
      (or (pred)
          (when (< (System/nanoTime) deadline)
            (Thread/sleep 10)
            (recur))))))

(defn- r3-state
  "Filesystem-backed server state with the deterministic two-token embedder
  and an explicit embed interval. `nil` interval => worker must never start."
  [interval-ms]
  (let [spath (str (r2-dir "kb-r3") "/cosmos.edn.noema.edn")
        ref   (doto (sema-state-ref)
                (swap! assoc :embed-interval-ms interval-ms)
                (swap! assoc-in [:noema :sidecar-path] spath))]
    {:ref ref :sidecar spath}))

(deftest background-cycle-drains-missing-vectors-batch-by-batch
  ;; one cycle = one bounded fill batch over the CURRENT cosmos; vectors are
  ;; additive, content-derived data, so a cycle racing a write can only
  ;; merge what is still missing - it can never corrupt anything.
  (let [{:keys [ref]} (r3-state nil)]
    (sema-admit ref 300 "alpha backlog piece")
    (sema-admit ref 301 "beta backlog piece")
    (sema-admit ref 302 "alpha beta mixed piece")
    (let [first-pass (binding [mcp/*max-fill-per-call* 2]
                       (mcp/embedder-cycle! ref))]
      (is (= 2 (:filled first-pass)) "respects the batch budget")
      (is (= 1 (:remaining first-pass)) "honest remaining")
      (is (= 2 (count (get-in @ref [:noema :vectors "fake-model"])))
          "vectors visible to concurrent readers immediately"))
    (let [drain (mcp/embedder-cycle! ref)]
      (is (= 1 (:filled drain)))
      (is (zero? (:remaining drain)) "converges like kb_embed"))
    (let [idle (mcp/embedder-cycle! ref)]
      (is (zero? (:filled idle)) "covered universe is an idle no-op"))
    (is (some? (get-in @ref [:noema :background-last]))
        "last cycle recorded for ops visibility")))

(deftest worker-is-opt-in-and-idempotent
  (let [{:keys [ref]} (r3-state nil)]
    (mcp/maybe-start-embedder! ref)
    (is (nil? (:embedder-worker @ref))
        "no KB_EMBED_INTERVAL_MS / state interval => worker never starts"))
  (let [{:keys [ref]} (r3-state 20)]
    (mcp/maybe-start-embedder! ref)
    (let [first-worker (:embedder-worker @ref)]
      (is (some? first-worker) "worker started when opted in")
      (mcp/maybe-start-embedder! ref)
      (is (identical? first-worker (:embedder-worker @ref))
          "second call is a no-op, not a second thread"))))

(deftest worker-drains-asynchronously-and-persists-progress
  (let [{:keys [ref sidecar]} (r3-state 20)
        t-alpha (sema-admit ref 310 "alpha steady drip piece")
        t-beta (sema-admit ref 311 "beta steady drip piece")]
    (mcp/maybe-start-embedder! ref)
    (let [both-drained? #(= #{t-alpha t-beta}
                           (set (keys (get-in @ref [:noema :vectors "fake-model"]))))]
      (is (wait-for both-drained? 15000)
          "worker drained the backlog without any request arriving")
      (is (wait-for #(.exists (java.io.File. sidecar)) 5000)
        "progress rode the existing sidecar barrier rules")
      (let [on-disk (edn/read-string (slurp sidecar))]
        (is (= #{t-alpha t-beta}
               (set (keys (get (:vectors on-disk) "fake-model"))))
            "embedded vectors are durable, not just in-memory")))))

(deftest broken-embedder-does-not-kill-the-worker
  ;; an unreachable Ollama must not take the server down or wedge requests:
  ;; the worker records the failure and keeps its cadence. The sync paths
  ;; keep their degrade-to-lexical contract untouched (audit S9).
  (let [{:keys [ref]} (r3-state 20)]
    (swap! ref assoc-in [:noema :embedder] boom-embedder)
    (sema-admit ref 320 "alpha will fail to embed")
    (mcp/maybe-start-embedder! ref)
    (is (wait-for #(some? (:error (get-in @ref [:noema :background-last]))) 5000)
        "failure surfaced in :background-last instead of crashing")
    (is (empty? (remove nil? (vals (get-in @ref [:noema :vectors "fake-model"]))))
        "no half-vectors materialized from failures")
    (let [stats (json/parse-string
                 (mcp/handle-line ref
                                  (json/generate-string
                                   {"jsonrpc" "2.0" "id" 330 "method" "tools/call"
                                    "params" {"name" "kb_stats" "arguments" {}}}))
                 true)]
      (is (false? (-> stats :result :isError))
          "server answers normally while the embedder is down"))))

;; --- R5: kb_lookup name -> address -------------------------------------------------

(defn- r5-caller
  "Wraps any tool call over `ref`: returns {:is-error bool :body <edn payload>}."
  [ref]
  (let [id (atom 400)]
    (fn [name args]
      (let [res (json/parse-string
                 (mcp/handle-line ref
                                  (json/generate-string
                                   {"jsonrpc" "2.0" "id" (swap! id inc)
                                    "method" "tools/call"
                                    "params" {"name" name "arguments" args}}))
                 true)]
        {:is-error (-> res :result :isError)
         :body     (edn/read-string (-> res :result :content first :text))}))))

(deftest lookup-syntagma-resolves-the-stable-address
  ;; THE real-use case: bind ("Antologia", ceccherini) -> stable topos in ONE
  ;; call instead of hand-rolled client scans. Pure computation plus an
  ;; existence check - O(1), and never a fabricated digest.
  (let [ref   (sema-state-ref)
        call  (r5-caller ref)
        admit (call "kb_admit"
                    {"piece" {"kind"    "payload"
                              "payload" "il testo condiviso del saggio"
                              "demiourgos" {"name" "ada"}}})
        t-src (-> admit :body :topos)
        _     (call "kb_compose"
                    {"title"      "Antologia"
                     "demiourgos" "ceccherini"
                     "refs"       [t-src]})
        hit   (call "kb_lookup"
                    {"by" "syntagma" "title" "Antologia" "demiourgos" "ceccherini"})
        miss  (call "kb_lookup"
                    {"by" "syntagma" "title" "Mai Composta" "demiourgos" "ada"})]
    (is (false? (:is-error hit)))
    (is (= #{(sy/syntagma-topos "Antologia" "ceccherini")}
           (set (map :topos (:matches (:body hit)))))
        "one call binds title+maker to the stable address")
    (is (= :syntagma (:kind (first (:matches (:body hit))))))
    (is (= "Antologia" (:title (first (:matches (:body hit))))))
    (is (false? (:is-error miss)))
    (is (empty? (:matches (:body miss)))
        "absence is honest: empty matches, never a fabricated digest")))

(deftest lookup-title-is-exact-and-honest-about-ambiguity
  (let [ref  (sema-state-ref)
        call (r5-caller ref)]
    (call "kb_admit" {"piece" {"kind" "payload" "title" "Manifesto"
                               "payload" "primo manifesto di gabibbo"
                               "demiourgos" {"name" "gabibbo"}}})
    (call "kb_admit" {"piece" {"kind" "payload" "title" "Manifesto"
                               "payload" "secondo manifesto di ceccherini"
                               "demiourgos" {"name" "ceccherini"}}})
    (call "kb_admit" {"piece" {"kind" "payload"
                               "payload" "senza titolo non si puo cercare cosi"
                               "demiourgos" {"name" "anon"}}})
    (let [both     (call "kb_lookup" {"by" "title" "title" "Manifesto"})
          fuzzy    (call "kb_lookup" {"by" "title" "title" "manifesto"})
          narrowed (call "kb_lookup" {"by" "title" "title" "Manifesto"
                                      "demiourgos-filter" "ceccherini"})]
      (is (= 2 (count (:matches (:body both))))
          "ambiguity comes back whole; no server-side guessing")
      (is (empty? (:matches (:body fuzzy)))
          "exactness contract: search owns fuzziness, lookup owns names")
      (is (= 1 (count (:matches (:body narrowed))))
          "author filter narrows via the provenance index"))))

(deftest lookup-text-matches-whole-words-and-filters-by-author
  ;; word boundaries are the contract here - learned the hard way when
  ;; substring linking made "cern" a super-hub inside "concern".
  (let [ref  (sema-state-ref)
        call (r5-caller ref)]
    (call "kb_admit"
          {"piece" {"kind"    "payload"
                    "payload" "SOCKS proxy chain served via apothiki blocks"
                    "demiourgos" {"name" "ada"}}})
    (call "kb_admit"
          {"piece" {"kind"    "payload"
                    "payload" "notes on aproximately chained measurements"
                    "demiourgos" {"name" "bob"}}})
    (let [hit (call "kb_lookup" {"by" "text" "contains" "proxy chain"})]
      (is (false? (:is-error hit)))
      (is (= 1 (count (:matches (:body hit))))
          "'chain' must not match 'chained': token edges are respected"))
    (let [by-bob (call "kb_lookup"
                       {"by" "text" "contains" "aproximately chained"
                        "demiourgos-filter" "bob"})
          by-ada (call "kb_lookup"
                       {"by" "text" "contains" "aproximately chained"
                        "demiourgos-filter" "ada"})]
      (is (false? (:is-error by-bob)))
      (is (= 1 (count (:matches (:body by-bob)))))
      (is (empty? (:matches (:body by-ada)))
          "author narrowing is honest both ways"))))

(deftest lookup-is-robust-on-empty-and-bad-inputs
  (let [ref  (plain-ref c/empty-cosmos)
        call (r5-caller ref)
        ok-syntagma-miss (call "kb_lookup"
                               {"by" "syntagma" "title" "x" "demiourgos" "y"})
        ok-title-miss    (call "kb_lookup" {"by" "title" "title" "x"})
        ok-text-miss     (call "kb_lookup" {"by" "text" "contains" "nothing here at all"})]
    (doseq [{:keys [is-error body]} [ok-syntagma-miss ok-title-miss ok-text-miss]]
      (is (false? is-error) "an empty cosmos answers, it does not explode")
      (is (vector? (:matches body))))
    (let [bad-mode (call "kb_lookup" {"by" "psychic"})
          bad-syn  (call "kb_lookup" {"by" "syntagma" "title" "no maker"})
          bad-text (call "kb_lookup" {"by" "text"})]
      (is (true? (:is-error bad-mode)))
      (is (contains? (:cause (:body bad-mode)) :bad-mode))
      (is (true? (:is-error bad-syn)))
      (is (contains? (:cause (:body bad-syn)) :bad-lookup))
      (is (true? (:is-error bad-text)))
      (is (contains? (:cause (:body bad-text)) :bad-query)))))

(deftest kb-lookup-is-advertised-in-the-tool-catalogue
  (let [tool (some #(when (= "kb_lookup" (:name %)) %)
                   (:tools (:result (rpc {"jsonrpc" "2.0" "id" 199 "method" "tools/list"}))))]
    (is (some? tool) "advertised")
    (is (= ["syntagma" "title" "text"]
           (get-in tool [:inputSchema :properties :by :enum])))
    (is (= ["by"] (:required (:inputSchema tool))))))

;; --- F2b: kb_resolve — cross-cosmos window resolution -------------------------

(def ^:private remote-key (topos "koine-cosmos-b"))
(def ^:private remote-piece
  {:kind :payload :payload "hello remote" :demiourgos {:name "remote-author"}})
;; DERIVED, never invented: the resolver re-derives every fetched piece with
;; `dispatch/topos-of` before admitting it, so a hand-picked digest here stubs a
;; piece at an address its own content does not derive — exactly the dishonesty
;; that check refuses (`:topos-mismatch`).
(def ^:private remote-topos (d/topos-of {} remote-piece))

(defn- gref [k topos] (str "kosmos:" k ":" topos))

(defn- koine-registry
  ([policy] (koine-registry (c/admit c/empty-cosmos remote-topos remote-piece) policy))
  ([remote policy]
   {remote-key (koine/mem-handler remote {:key-id remote-key :policy policy})}))

(defn- koine-state
  ([registry] (koine-state registry c/empty-cosmos))
  ([registry cosmos]
   (atom {:cosmos     cosmos
          :koine {:registry registry :requester "anonymous"}
          :noema      {:model "fake-model"
                       :embedder (fn [texts] (mapv (constantly [1.0]) texts))
                       :sidecar-path nil :vectors {}}})))

(defn- resolve-call
  [ref arguments]
  (rpc-on ref {"jsonrpc" "2.0" "id" 777 "method" "tools/call"
               "params" {"name" "kb_resolve" "arguments" arguments}}))

(defn- resolve-body
  "The kb_resolve tool result: {:is-error bool :body <edn>}."
  [ref arguments]
  (let [resp (resolve-call ref arguments)]
    {:is-error (-> resp :result :isError)
     :body     (edn/read-string (-> resp :result :content first :text))}))

(deftest kb-resolve-report-only-shows-provenance-and-touches-nothing
  (let [local (c/admit c/empty-cosmos (topos "koine-local-piece")
                       {:kind :payload :payload "local" :demiourgos {:name "local-author"}})
        ref   (koine-state (koine-registry koine/allow-all-policy) local)
        before @ref
        {:keys [is-error body]} (resolve-body ref {"ref" (gref remote-key remote-topos)})]
    (is (false? is-error))
    (is (= remote-piece (get-in body [:pieces remote-topos])))
    (is (= remote-key (get-in body [:provenance remote-topos :from])))
    (is (= (gref remote-key remote-topos) (get-in body [:provenance remote-topos :ref])))
    (is (= "anonymous" (:requester body)))
    (is (= 1 (get-in body [:stats :fetches])))
    (is (identical? before @ref)
        "report-only never mutates the served cosmos")))

(deftest kb-resolve-materialize-admits-the-remote-piece-at-its-bare-topos
  (let [ref (koine-state (koine-registry koine/allow-all-policy))
        {:keys [is-error body]} (resolve-body ref {"ref" (gref remote-key remote-topos)
                                                   "materialize" true})]
    (is (false? is-error))
    (is (= 1 (get-in body [:materialized :admitted])))
    (testing "the served cosmos now holds the remote piece at its bare topos + origin"
      (is (= remote-piece (c/hyle-at (:cosmos @ref) remote-topos)))
      ;; materialize MERGES the window, so origins are a set per topos
      (is (= #{remote-key}
             (set (map :from (get-in (:cosmos @ref)
                                     [:koine :provenance remote-topos]))))))
    (testing "a subsequent lexical search over the served cosmos finds it"
      (let [hits (edn/read-string
                  (-> (rpc-on ref {"jsonrpc" "2.0" "id" 778 "method" "tools/call"
                                   "params" {"name" "kb_search"
                                             "arguments" {"query" "remote"}}})
                      :result :content first :text))]
        (is (= #{remote-topos} (set (map :topos hits))))))))

(deftest kb-resolve-budget-exhaustion-refuses-loudly
  (let [ref (koine-state (koine-registry koine/allow-all-policy))
        {:keys [is-error body]} (resolve-body ref {"ref" (gref remote-key remote-topos)
                                                   "budgets" {"handlers" 0}})]
    (is (true? is-error))
    (is (= :handlers (get-in body [:cause :budget-exceeded :budget])))
    (is (= 0 (get-in body [:cause :budget-exceeded :limit])))))

(deftest kb-resolve-unknown-key-id-refuses-loudly
  (let [ref (koine-state {})
        {:keys [is-error body]} (resolve-body ref {"ref" (gref remote-key remote-topos)})]
    (is (true? is-error))
    (is (= :unknown-key-id (get-in body [:cause :unresolved-global-ref :reason])))))

(deftest kb-resolve-absent-piece-refuses-loudly
  (let [ref (koine-state (koine-registry c/empty-cosmos koine/allow-all-policy))
        {:keys [is-error body]} (resolve-body ref {"ref" (gref remote-key remote-topos)})]
    (is (true? is-error))
    (is (= :absent (get-in body [:cause :unresolved-global-ref :reason])))))

(deftest the-initialize-requester-is-not-a-credential
  ;; P1: the client-supplied "requester" string is gone. Declaring who you are
  ;; with no possession proof gains nothing; without a signed envelope (or with
  ;; no principals configured) the caller is `:anonymous`.
  (let [ref (koine-state (koine-registry koine/allow-all-policy))]
    (testing "the default"
      (is (= "anonymous" (:requester (:body (resolve-body ref {"ref" (gref remote-key remote-topos)}))))))
    (testing "initialize can no longer declare one"
      (rpc-on ref {"jsonrpc" "2.0" "id" 1 "method" "initialize"
                   "params" {"protocolVersion" "2025-03-26" "requester" "alice"}})
      (is (= "anonymous" (get-in @ref [:koine :requester]))
          "the session requester is untouched by initialize params")
      (let [{:keys [body]} (resolve-body ref {"ref" (gref remote-key remote-topos)})]
        (is (= "anonymous" (:requester body)))
        (is (= "anonymous" (get-in body [:provenance remote-topos :requester])))))))

(deftest kb-resolve-is-advertised-in-the-tool-catalogue
  (let [tool (some #(when (= "kb_resolve" (:name %)) %)
                   (:tools (:result (rpc {"jsonrpc" "2.0" "id" 200 "method" "tools/list"}))))]
    (is (some? tool) "advertised")
    (is (= ["ref"] (:required (:inputSchema tool))))
    (is (= #{:ref :materialize :budgets}
           (set (keys (:properties (:inputSchema tool))))))))

(deftest kb-resolve-hermetic-two-file-cosmoi-end-to-end
  ;; cosmos A (served, from a file) resolves a piece in cosmos B (a file) via a
  ;; file-configured registry, through the real MCP tool surface.
  (let [dir    (str (Files/createTempDirectory
                     "kb-fed-e2e" (make-array java.nio.file.attribute.FileAttribute 0)))
        apath  (str dir "/cosmos-a.edn")
        bpath  (str dir "/cosmos-b.edn")
        local  {:kind :payload :payload "local alpha" :demiourgos {:name "local-author"}}
        local-t (d/topos-of nil local)]
    (store/save! (edn-store/edn-store apath) (c/admit c/empty-cosmos local-t local))
    (store/save! (edn-store/edn-store bpath) (c/admit c/empty-cosmos remote-topos remote-piece))
    (let [registry (koine-store/registry-from-config {remote-key {:path bpath :policy :allow-all}})
          ref      (atom (mcp/build-state {:cosmos-path apath
                                           :koine-registry registry}))]
      (testing "report-only: provenance is shown, the served cosmos is untouched"
        (let [before @ref
              {:keys [is-error body]} (resolve-body ref {"ref" (gref remote-key remote-topos)})]
          (is (false? is-error))
          (is (= remote-key (get-in body [:provenance remote-topos :from])))
          (is (= remote-piece (get-in body [:pieces remote-topos])))
          (is (nil? (c/hyle-at (:cosmos @ref) remote-topos)))
          (is (identical? before @ref))))
      (testing "materialize: the remote piece is admitted and persisted"
        (let [{:keys [is-error body]} (resolve-body ref {"ref" (gref remote-key remote-topos)
                                                         "materialize" true})]
          (is (false? is-error))
          (is (true? (get-in body [:materialized :persisted])))
          (is (= 1 (get-in body [:materialized :admitted]))))
        (is (= remote-piece (c/hyle-at (:cosmos @ref) remote-topos)))
        ;; durability: the remote piece survives a restore from disk
        (let [restored (store/restore (edn-store/edn-store apath))]
          (is (= remote-piece (c/hyle-at restored remote-topos)))
          (is (= #{remote-key}
                 (set (map :from (get-in restored
                                         [:koine :provenance remote-topos])))))))
      (testing "the local piece is still there and searchable"
        (is (= local (c/hyle-at (:cosmos @ref) local-t)))))))

(deftest ^:live kb-resolve-materialize-then-semantic-search-ranks-the-remote-piece
  ;; the point of the slice: materialized remote hyle is ordinary local hyle,
  ;; so the repo's own semantic search ranks it. Live backend; skipped offline.
  (let [probe (try (nc/embed ["probe"] {}) (catch Exception _ nil))]
    (if (nil? probe)
      (println "kb-resolve live semantic leg SKIPPED: embedding backend unreachable")
      (let [live-piece {:kind :payload
                        :payload (str "Photosynthesis converts sunlight into chemical "
                                      "energy inside the chloroplasts of green plants.")
                        :demiourgos {:name "remote-author"}}
            live-topos (d/topos-of {} live-piece)
            remote     (c/admit c/empty-cosmos live-topos live-piece)
            registry   {remote-key (koine/mem-handler remote {:key-id remote-key
                                                            :policy koine/allow-all-policy})}
            local      (c/admit c/empty-cosmos (topos "live-local-distractor")
                                {:kind :payload
                                 :payload "The stock market fell sharply on Tuesday afternoon."
                                 :demiourgos {:name "local-author"}})
            ref        (atom {:cosmos     local
                              :koine {:registry registry :requester "anonymous"}
                              :noema      {:model        (nc/default-model)
                                           :embedder     #(nc/embed % {})
                                           :sidecar-path nil
                                           :vectors      {}}})]
        (testing "report-only admits nothing"
          (is (false? (:is-error (resolve-body ref {"ref" (gref remote-key live-topos)}))))
          (is (nil? (c/hyle-at (:cosmos @ref) live-topos))))
        (testing "materialize admits it"
          (let [{:keys [is-error body]} (resolve-body ref {"ref" (gref remote-key live-topos)
                                                           "materialize" true})]
            (is (false? is-error))
            (is (= 1 (get-in body [:materialized :admitted]))))
          (is (= live-piece (c/hyle-at (:cosmos @ref) live-topos))))
        (testing "the repo's own fill path + semantic search rank it"
          (rpc-on ref {"jsonrpc" "2.0" "id" 801 "method" "tools/call"
                       "params" {"name" "kb_embed" "arguments" {"limit" 10}}})
          (let [body (edn/read-string
                      (-> (rpc-on ref {"jsonrpc" "2.0" "id" 802 "method" "tools/call"
                                       "params" {"name" "kb_search"
                                                 "arguments" {"query" "how do plants make food from light"
                                                              "mode" "semantic" "warm" true "limit" 5}}})
                          :result :content first :text))
                hits (:hits body)]
            (is (seq hits))
            (is (some #(= live-topos (:topos %)) hits)
                "the materialized remote piece is in the semantic results")
            (println "live semantic leg:" (:topos (first hits))
                     "score" (:score (first hits)))))))))

;; --- F2c: the wire model contract (D2) ---------------------------------------

(defn- fake-pinned-id []
  (embedding/pinned-id {:name "fake-pinned" :runtime :fake :dim 2 :max-tokens 8}))

(defn- fake-pinned-backend [id]
  (reify embedding/EmbeddingBackend
    (models [_] {id {:id id :name "fake-pinned" :runtime :fake :dim 2 :max-tokens 8}})
    (embed [_ _id texts] (mapv (fn [t] [1.0 (double (count t))]) texts))))

(defn- pinned-state
  "A state whose advertised registry serves one PINNED id via a fake backend,
  with the legacy bare :model/:embedder still present."
  [cosmos]
  (let [id (fake-pinned-id)
        b  (fake-pinned-backend id)]
    (atom {:cosmos cosmos
           :noema  {:model        "fake-model"
                    :embedder     (fn [texts] (mapv (constantly [1.0 0.0]) texts))
                    :sidecar-path nil
                    :vectors      {}
                    :embedding    {:models  {id {:backend b :capability
                                                 {:id id :name "fake-pinned"
                                                  :runtime :fake :dim 2 :max-tokens 8}}}
                                   :default id}}})))

(defn- tool-call [ref name args]
  (let [resp (rpc-on ref {"jsonrpc" "2.0" "id" 900 "method" "tools/call"
                          "params" {"name" name "arguments" args}})]
    {:is-error (-> resp :result :isError)
     :body     (edn/read-string (-> resp :result :content first :text))}))

(defn- sem-cosmos []
  (c/admit c/empty-cosmos (topos "f2c-piece")
           {:kind :payload :payload "alpha" :demiourgos {:name "g"}}))

(deftest kb-search-refuses-an-unserved-model-loudly
  (let [ref (pinned-state (sem-cosmos))
        {:keys [is-error body]} (tool-call ref "kb_search"
                                           {"query" "alpha" "mode" "semantic"
                                            "model" "not-here@abc"})]
    (is (true? is-error))
    (is (contains? (:cause body) :model-not-served))
    (is (= "not-here@abc" (get-in body [:cause :model-not-served :requested])))
    (is (= [(fake-pinned-id)] (get-in body [:cause :model-not-served :served])))))

(deftest kb-search-refuses-an-unpinned-name-loudly
  (let [ref (pinned-state (sem-cosmos))
        {:keys [is-error body]} (tool-call ref "kb_search"
                                           {"query" "alpha" "mode" "semantic"
                                            "model" "nomic-embed-text"})]
    (is (true? is-error))
    (is (contains? (:cause body) :model-not-pinned))
    (is (= "nomic-embed-text" (get-in body [:cause :model-not-pinned :requested])))))

(deftest kb-embed-refuses-an-unserved-model-before-any-work
  (let [ref (pinned-state (sem-cosmos))
        {:keys [is-error body]} (tool-call ref "kb_embed"
                                           {"limit" 5 "model" "not-here@abc"})]
    (is (true? is-error))
    (is (contains? (:cause body) :model-not-served))
    (is (empty? (get-in @ref [:noema :vectors])) "nothing was embedded")))

(deftest kb-search-runs-under-a-served-pinned-model
  (let [ref (pinned-state (sem-cosmos))
        id  (get-in @ref [:noema :embedding :default])
        {:keys [is-error body]} (tool-call ref "kb_search"
                                           {"query" "alpha" "mode" "semantic" "warm" true
                                            "model" id})]
    (is (false? is-error))
    (is (seq body))
    (testing "the vector cache is keyed by the PINNED id, not the bare name"
      (is (contains? (get-in @ref [:noema :vectors]) id))
      (is (not (contains? (get-in @ref [:noema :vectors]) "fake-model"))))))

(deftest a-name-only-semantic-call-still-works-as-today
  (let [ref (pinned-state (sem-cosmos))
        {:keys [is-error body]} (tool-call ref "kb_search"
                                           {"query" "alpha" "mode" "semantic" "warm" true})]
    (is (false? is-error))
    (is (seq body))
    (testing "the legacy bare-name cache key is used when no model is given"
      (is (contains? (get-in @ref [:noema :vectors]) "fake-model")))))

(deftest kb-stats-advertises-the-served-models
  (let [ref (pinned-state c/empty-cosmos)
        id  (fake-pinned-id)
        {:keys [body]} (tool-call ref "kb_stats" {})]
    (is (contains? (:models body) id))
    (is (= 2 (get-in body [:models id :dim])))
    (is (= :fake (get-in body [:models id :runtime])))))

;; --- F2c2: schema/handler drift sweep ----------------------------------------

(defn- catalogue []
  (into {} (map (juxt :name identity))
        (:tools (:result (rpc {"jsonrpc" "2.0" "id" 300 "method" "tools/list"})))))

(deftest tool-schemas-advertise-exactly-the-arguments-their-handlers-accept
  ;; the drift matrix, pinned. tool -> [advertised properties, required].
  ;; Audited against the dispatch (call-tool + bounded-arguments + the
  ;; call-*-tool handlers) and each op's facade/demiourgia contract; a tool
  ;; ADDED without updating this table fails the coverage assertion below.
  (let [expected
        {"kb_hyle_get"             [#{:topos} ["topos"]]
         "kb_links_from"           [#{:topos :include-relations} ["topos"]]
         "kb_links_backlinks"      [#{:topos :include-relations} ["topos"]]
         "kb_spans"                [#{:topos} ["topos"]]
         "kb_by_author"            [#{:name :limit :offset} ["name"]]
         "kb_ekdosis_alternatives" [#{:topos} ["topos"]]
         "kb_ekdosis_lineage"      [#{:topos} ["topos"]]
         "kb_methexis_resolve"     [#{:topos} ["topos"]]
         "kb_page"                 [#{:after :n :include_payloads :order} []]
         "kb_syntagma_render"      [#{:topos :include_editions :depth :max_bytes} ["topos"]]
         "kb_search"               [#{:query :mode :limit :model :lexical_policy :warm} ["query"]]
         "kb_ask"                  [#{:query :mode :limit :model :lexical_policy :warm} ["query"]]
         "kb_similar"              [#{:topos :limit :threshold :model} ["topos"]]
         "kb_resolve"              [#{:ref :materialize :budgets} ["ref"]]
         "kb_stats"                [#{:author_limit} []]
         "kb_persist"              [#{} []]
         "kb_embed"                [#{:limit :model} []]
         "kb_lookup"               [#{:by :title :demiourgos :contains :demiourgos-filter}
                                    ["by"]]
         "kb_cite"                 [#{:topos :members :transitive :latent :backlinks} ["topos"]]
         "kb_admit"                [#{:piece :topos :defer :if-match} ["piece"]]
         "kb_link"                 [#{:from :to :defer :if-match} ["from" "to"]]
         "kb_unlink"               [#{:from :to :defer :if-match} ["from" "to"]]
         "kb_compose"              [#{:title :demiourgos :refs :edition_of :defer :if-match}
                                    ["title" "refs"]]
         "kb_fork"                 [#{:parent :child-topos :piece :defer :if-match}
                                    ["parent" "piece"]]
         "kb_adopt_latest"         [#{:doc :position :ref :to :latest :leaf :why
                                      :demiourgos :defer :if-match}
                                    ["doc"]]
         "kb_transclude"           [#{:source :defer :if-match} ["source"]]
         "kb_share"                [#{:root :all :defer :if-match} []]}
        cat (catalogue)]
    (is (= (set (keys expected)) (set (keys cat)))
        "every advertised tool is audited here (add new tools to this table)")
    (doseq [[tool [props required]] expected]
      (let [schema (:inputSchema (cat tool))]
        (is (= props (set (keys (:properties schema)))) (str tool " properties"))
        (is (= required (:required schema)) (str tool " required"))))))

(deftest semantic-tool-schemas-advertise-model-without-changing-required
  ;; the F2c1 gap: the handlers negotiate `model` but the schemas did not list it
  (let [cat (catalogue)]
    (doseq [[tool required] [["kb_search" ["query"]]
                             ["kb_similar" ["topos"]]
                             ["kb_embed" []]]]
      (let [schema (:inputSchema (cat tool))]
        (is (= {:type "string"} (get-in schema [:properties :model]))
            (str tool " advertises a string `model`"))
        (is (= required (:required schema))
            (str tool " :required unchanged"))
        (is (re-find #"model" (:description (cat tool)))
            (str tool " description tells an agent it can pin a model"))))))

(deftest kb-resolve-schema-advertises-materialize-and-budget-keys
  (let [schema (:inputSchema ((catalogue) "kb_resolve"))]
    (is (= ["ref"] (:required schema)))
    (is (= {:type "boolean"} (get-in schema [:properties :materialize])))
    (is (= #{:depth :fetches :bytes :wall-ms :handlers}
           (set (keys (get-in schema [:properties :budgets :properties]))))
        "budgets enumerates the five F2 budget knobs")))

;; --- F2c1: the BUNDLED in-process backend in the server state ----------------

(deftest build-state-keeps-ollama-as-the-embedding-default-without-a-bundled-model
  ;; the smallest wiring: with no KB_EMBED_ONNX_MODEL_DIR the registry is
  ;; exactly what it was — Ollama, advertising its inert unpinned key, and
  ;; nothing in the bundled adapter touches the disk.
  (when-not (ort/default-model-dir)
    (let [ref (atom (mcp/build-state {}))
          reg (get-in @ref [:noema :embedding])]
      (is (= 1 (count (embedding/served-ids reg))))
      (is (embedding/unpinned? (embedding/default-id reg)))
      (testing "kb_stats advertises exactly that registry"
        (let [{:keys [body]} (tool-call ref "kb_stats" {})]
          (is (= (set (embedding/served-ids reg)) (set (keys (:models body))))))))))

(deftest build-state-prefers-the-bundled-backend-when-configured
  ;; KB_EMBED_ONNX_MODEL_DIR set: the bundled backend becomes the registry
  ;; DEFAULT and Ollama stays served as a fallback.
  (if-not (ort/default-model-dir)
    (println "mcp-test bundled-backend SKIPPED: set KB_EMBED_ONNX_MODEL_DIR "
             "to a local model directory to run it")
    (let [ref (atom (mcp/build-state {}))
          reg (get-in @ref [:noema :embedding])
          id  (ort/pinned-id (ort/default-backend))]
      (is (= id (embedding/default-id reg)))
      (is (= 2 (count (embedding/served-ids reg))) "bundled + Ollama fallback")
      (testing "kb_stats advertises the resolved capability, wire-safe"
        (let [{:keys [body]} (tool-call ref "kb_stats" {})]
          (is (= 384 (get-in body [:models id :dim])))
          (is (= :onnxruntime (get-in body [:models id :runtime])))
          (is (true? (get-in body [:models id :normalize])))
          (is (re-matches #"[0-9a-f]{64}" (get-in body [:models id :weights-sha256]))))))))

;; --- cross-cosmos syndesmoi (koine link authoring) ---------------------------

(def ^:private kl-remote-key (topos "koine-link-cosmos-b"))
(def ^:private kl-remote-piece
  {:kind :payload :payload "remote alpha" :demiourgos {:name "rb"}})

(defn- kl-ref
  "A served state whose koine registry serves `kl-remote-key` with `policy` and
  a LINK trust `tier` (default `:link`), plus a local piece to link FROM."
  ([policy] (kl-ref policy :link))
  ([policy tier]
   (let [local-t (topos "koine-link-local")
         local   {:kind :payload :payload "local alpha" :demiourgos {:name "la"}}
         remote  (c/admit c/empty-cosmos (d/topos-of nil kl-remote-piece) kl-remote-piece)]
     (atom {:cosmos (c/admit c/empty-cosmos local-t local)
            :koine  {:registry  {kl-remote-key (koine/mem-handler
                                                remote {:key-id kl-remote-key :policy policy})}
                     :trust     {kl-remote-key tier}
                     :requester "anonymous"}
            :noema  {:model "fake-model" :sidecar-path nil :vectors {}
                     :embedder (fn [texts] (mapv (constantly [1.0]) texts))}}))))

(defn- kl-local-t [] (topos "koine-link-local"))
(defn- kl-remote-t [] (d/topos-of nil kl-remote-piece))

(deftest kb-link-with-a-global-end-resolves-then-links-bare
  (let [ref      (kl-ref koine/allow-all-policy)
        local-t  (kl-local-t)
        remote-t (kl-remote-t)
        {:keys [is-error body]} (tool-call ref "kb_link"
                                           {"from" local-t
                                            "to" (gref kl-remote-key remote-t)})]
    (is (false? is-error))
    (is (= local-t (:from body)))
    (is (= remote-t (:to body)))
    (is (= #{remote-t} (c/links-from (:cosmos @ref) local-t)) "the edge is stored BARE")
    (is (= kl-remote-piece (c/hyle-at (:cosmos @ref) remote-t)) "payload admitted")
    (is (some? (get-in (:cosmos @ref) [:koine :provenance remote-t])) "origin recorded")))

(deftest kb-link-authors-under-the-default-policy-without-payload
  (let [ref      (kl-ref koine/default-policy)
        local-t  (kl-local-t)
        remote-t (kl-remote-t)
        {:keys [is-error]} (tool-call ref "kb_link"
                                      {"from" local-t
                                       "to" (gref kl-remote-key remote-t)})]
    (is (false? is-error) "existence, not payload, is enough to author")
    (is (= #{remote-t} (c/links-from (:cosmos @ref) local-t)))
    (is (nil? (c/hyle-at (:cosmos @ref) remote-t)) "no payload was materialized")
    (is (= kl-remote-key
           (:from (first (get-in (:cosmos @ref) [:koine :provenance remote-t]))))
        "the origin names the cosmos the end was confirmed in")))

(deftest kb-link-records-an-existence-attributed-origin-for-a-payload-denied-peer
  ;; The `:default` policy denies the payload but ALLOWS structural metadata, so
  ;; the far end is CONFIRMED (the origin IS demiourgia's existence proof, see
  ;; tie-syndesmos) while nothing is materialized. The origin the adapter hands
  ;; the write must therefore name the peer it came from: an origin with no
  ;; `:from` cannot say where the bare topos came from and survives the merge as
  ;; an anonymous element in the per-topos union.
  (let [ref      (kl-ref koine/default-policy)
        local-t  (kl-local-t)
        remote-t (kl-remote-t)
        {:keys [is-error]} (tool-call ref "kb_link"
                                      {"from" local-t
                                       "to" (gref kl-remote-key remote-t)})
        origin   (first (get-in (:cosmos @ref) [:koine :provenance remote-t]))]
    (is (false? is-error))
    (is (nil? (c/hyle-at (:cosmos @ref) remote-t)) "no payload crossed the boundary")
    (is (= kl-remote-key (:from origin)) "the origin names the cosmos it came from")
    (is (= (gref kl-remote-key remote-t) (:ref origin)) "…and the ref the adapter resolved")
    (is (= "anonymous" (:requester origin)))
    (is (= :link (:trust origin)))
    (is (nil? (:fetched-at origin))
        "nothing was fetched, so no fetch facts are invented")
    (is (nil? (:policy origin))
        "…and no disclosure policy is claimed for a payload that stayed home")))

(deftest kb-link-refuses-an-unresolvable-end-and-writes-nothing
  (let [ref     (kl-ref koine/allow-all-policy)
        local-t (kl-local-t)
        before  (:cosmos @ref)
        {:keys [is-error body]} (tool-call ref "kb_link"
                                           {"from" local-t
                                            "to" (gref kl-remote-key (topos "koine-absent"))})]
    (is (true? is-error))
    (is (contains? (:cause body) :unresolved-global-ref))
    (is (empty? (c/links-from (:cosmos @ref) local-t)) "no edge was written")
    (is (= before (:cosmos @ref)) "the cosmos is untouched")))

(deftest kb-link-refuses-an-unknown-peer-key-id
  (let [ref (atom {:cosmos (c/admit c/empty-cosmos (kl-local-t)
                                    {:kind :payload :payload "local alpha"
                                     :demiourgos {:name "la"}})
                   ;; TRUSTED, but no handler registered: the end is unresolvable
                   :koine {:registry {} :trust {kl-remote-key :link} :requester "anonymous"}
                   :noema {:model "fake-model" :sidecar-path nil :vectors {}
                           :embedder (fn [t] (mapv (constantly [1.0]) t))}})
        {:keys [is-error body]} (tool-call ref "kb_link"
                                           {"from" (kl-local-t)
                                            "to" (gref kl-remote-key (kl-remote-t))})]
    (is (true? is-error))
    (is (contains? (:cause body) :unresolved-global-ref))))

;; --- the trust axis (orthogonal to disclosure) -------------------------------

(deftest kb-link-requires-a-link-trust-grant
  (testing "an UNTRUSTED peer is refused even when it may read everything (:allow-all)"
    (let [ref     (kl-ref koine/allow-all-policy :untrusted)
          local-t (kl-local-t)
          {:keys [is-error body]} (tool-call ref "kb_link"
                                             {"from" local-t
                                              "to" (gref kl-remote-key (kl-remote-t))})]
      (is (true? is-error) "disclosure does NOT imply trust")
      (is (contains? (:cause body) :insufficient-trust))
      (is (= kl-remote-key (get-in body [:cause :insufficient-trust :peer])))
      (is (= :link (get-in body [:cause :insufficient-trust :required])))
      (is (= :untrusted (get-in body [:cause :insufficient-trust :held])))
      (is (empty? (c/links-from (:cosmos @ref) local-t)) "no edge was written")
      (is (nil? (c/hyle-at (:cosmos @ref) (kl-remote-t))) "nothing was fetched")))
  (testing "a TRUSTED peer succeeds even under the default disclosure policy"
    (let [ref     (kl-ref koine/default-policy :link)
          local-t (kl-local-t)
          {:keys [is-error]} (tool-call ref "kb_link"
                                        {"from" local-t
                                         "to" (gref kl-remote-key (kl-remote-t))})]
      (is (false? is-error))
      (is (= #{(kl-remote-t)} (c/links-from (:cosmos @ref) local-t)))
      (is (= :link (:trust (first (get-in (:cosmos @ref)
                                          [:koine :provenance (kl-remote-t)]))))
          "the provenance records the trust tier under which the edge was authored"))))

(deftest linking-via-both-spellings-is-one-edge-and-unlink-takes-either
  (let [ref      (kl-ref koine/allow-all-policy)
        local-t  (kl-local-t)
        remote-t (kl-remote-t)
        g        (gref kl-remote-key remote-t)]
    (tool-call ref "kb_link" {"from" local-t "to" remote-t})   ; bare spelling
    (tool-call ref "kb_link" {"from" local-t "to" g})          ; global spelling
    (is (= #{remote-t} (c/links-from (:cosmos @ref) local-t)) "ONE edge, idempotent")
    (let [{:keys [is-error]} (tool-call ref "kb_unlink" {"from" local-t "to" g})]
      (is (false? is-error) "unlink accepts the global spelling")
      (is (empty? (c/links-from (:cosmos @ref) local-t))))
    (tool-call ref "kb_link" {"from" local-t "to" g})
    (let [{:keys [is-error]} (tool-call ref "kb_unlink" {"from" local-t "to" remote-t})]
      (is (false? is-error) "unlink accepts the bare spelling")
      (is (empty? (c/links-from (:cosmos @ref) local-t))))))

;; --- P1: identity — a VERIFIED Prosopon replaces the declared requester ------
;;
;; The MCP wire carries a signed-request envelope in the tool arguments
;; (`_kb_request`): the client signs `op` = the TOOL NAME and `args` = the
;; remaining arguments. The server rebuilds that exact request and verifies it.

(defn- id-keypair [] (.generateKeyPair (KeyPairGenerator/getInstance "Ed25519")))

(def ^:private id-op-kp    (delay (id-keypair)))  ; "ada", the operator
(def ^:private id-agent-kp (delay (id-keypair)))  ; "ada/scribe", its agent (DISTINCT key)
(def ^:private id-rogue-kp (delay (id-keypair)))  ; a key nobody configured

(defn- key-spec [^java.security.PublicKey pub]
  (str "ed25519:" (.encodeToString (Base64/getUrlEncoder) (.getEncoded pub))))

(defn- id-principals
  "The parsed principal table a booted server with KB_PRINCIPALS_EDN holds."
  []
  (id/parse-principals
   {"ada"        {:kind :operator :key (key-spec (.getPublic @id-op-kp))}
    "ada/scribe" {:kind :agent :key (key-spec (.getPublic @id-agent-kp))
                  :on-behalf-of "ada" :autonomy :interactive}}))

(defn- id-state
  "A served state WITH principals configured: the identity gate is ON."
  ([registry] (id-state registry c/empty-cosmos))
  ([registry cosmos]
   (atom {:cosmos    cosmos
          :transport :stdio
          :koine     {:registry   registry
                      :principals (id-principals)
                      :seen       {}
                      :window     id/default-window-seconds
                      :requester  :anonymous}
          :noema     {:model "fake-model" :sidecar-path nil :vectors {}
                      :embedder (fn [texts] (mapv (constantly [1.0]) texts))}})))

(defn- id-nonce []
  (.encodeToString (Base64/getUrlEncoder)
                   (.getBytes (str (java.util.UUID/randomUUID)) StandardCharsets/UTF_8)))

(defn- wire-args
  "The CLIENT-side view of tool arguments AS THE SERVER WILL READ THEM: the JSON
  round trip. The MCP transport keywordizes every JSON object key and JSON
  values keep their JSON types, so a client MUST sign this map — signing the map
  it built in memory (keyword values, symbol-ish keys) would compute a different
  digest and refuse as `:bad-signature`."
  [args]
  (json/parse-string (json/generate-string args) true))

(defn- signed-call
  "Tool arguments carrying a SIGNED envelope for `principal`. The client signs
  `op` = the TOOL NAME and `args` = the JSON ROUND TRIP of the arguments WITHOUT
  the envelope — exactly the map the server reconstructs."
  ([tool-name principal args priv]
   (signed-call tool-name principal nil args priv :stdio))
  ([tool-name principal on-behalf-of args priv]
   (signed-call tool-name principal on-behalf-of args priv :stdio))
  ([tool-name principal on-behalf-of args priv transport]
   (let [priv   (if (instance? java.security.KeyPair priv)
                  (.getPrivate ^java.security.KeyPair priv)
                  priv)
         n      (id-nonce)
         req    {:principal    principal
                 :on-behalf-of (or on-behalf-of "-")
                 :op           tool-name
                 :args         (wire-args args)
                 :target       "-"
                 :nonce        n
                 :timestamp    (long (/ (System/currentTimeMillis) 1000))
                 :transport    transport}
         signed (id/sign-request req priv)]
     (assoc args "_kb_request"
            {"principal"    principal
             "on-behalf-of" (or on-behalf-of "-")
             "target"       "-"
             "nonce"        n
             "ts"           (:timestamp signed)
             "transport"    (name transport)
             "signature"    (:signature signed)}))))

(defn- id-link-state
  "Principals configured AND a trusted remote peer, so a signed `kb_link`
  exercises the koine provenance of a WRITE."
  []
  (let [local-t (topos "id-link-local")
        local   {:kind :payload :payload "local id" :demiourgos {:name "ada"}}
        remote  (c/admit c/empty-cosmos (d/topos-of nil kl-remote-piece) kl-remote-piece)]
    (atom {:cosmos    (c/admit c/empty-cosmos local-t local)
           :transport :stdio
           :koine     {:registry   {kl-remote-key (koine/mem-handler
                                                   remote {:key-id kl-remote-key
                                                           :policy koine/allow-all-policy})}
                       :trust      {kl-remote-key :link}
                       :principals (id-principals)
                       :seen       {}
                       :window     id/default-window-seconds
                       :requester  :anonymous}
           :noema     {:model "fake-model" :sidecar-path nil :vectors {}
                       :embedder (fn [texts] (mapv (constantly [1.0]) texts))}})))

(deftest an-unsigned-write-is-refused-when-principals-are-configured
  ;; the default-deny write: an unsigned write is refused, and the cosmos is
  ;; byte-untouched (not merely "the response looks like an error")
  (let [ref    (id-state (koine-registry koine/allow-all-policy))
        before (:cosmos @ref)
        {:keys [is-error body]} (tool-call ref "kb_admit"
                                           {"piece" {:kind :block :payload "unsigned"
                                                     :demiourgos {:name "nobody"}}})]
    (is (true? is-error))
    (is (= "kb_admit" (get-in body [:cause :unauthenticated :op])))
    (is (identical? before (:cosmos @ref)) "the cosmos is untouched")
    (is (nil? (c/hyle-at (:cosmos @ref) (d/topos-of nil {:kind :block :payload "unsigned"
                                                         :demiourgos {:name "nobody"}}))))))

(deftest declaring-a-requester-in-initialize-gains-nothing
  ;; the decisive impersonation test: claiming to be the operator while holding
  ;; no credential must not authorise the very write the field used to authorise
  (let [ref    (id-state (koine-registry koine/allow-all-policy))
        before (:cosmos @ref)]
    (rpc-on ref {"jsonrpc" "2.0" "id" 1 "method" "initialize"
                 "params" {"protocolVersion" "2025-03-26" "requester" "ada"}})
    (let [{:keys [is-error body]} (tool-call ref "kb_admit"
                                             {"piece" {:kind :block :payload "claimed"
                                                       :demiourgos {:name "ada"}}})]
      (is (true? is-error) "an unauthenticated write is refused, not attributed to ada")
      (is (contains? (:cause body) :unauthenticated))
      (is (identical? before (:cosmos @ref)) "and the cosmos is untouched"))))

(deftest a-verified-write-is-authorised-by-its-signature-not-by-a-claim
  (let [ref  (id-state (koine-registry koine/allow-all-policy))
        args (signed-call "kb_admit" "ada/scribe" "ada"
                          {"piece" {:kind :block :payload "signed by the agent"
                                    :demiourgos {:name "ada/scribe"}}}
                          @id-agent-kp)
        {:keys [is-error body]} (tool-call ref "kb_admit" args)]
    (is (false? is-error))
    (testing "the write landed"
      (is (= "signed by the agent"
             (:payload (c/hyle-at (:cosmos @ref) (:topos body))))))
    (testing "the verified nonce is in the adapter-owned cache"
      (is (= 1 (count (get-in @ref [:koine :seen]))))
      (is (= ["ada/scribe" (get-in args ["_kb_request" "nonce"])]
             (first (keys (get-in @ref [:koine :seen]))))))
    (testing "and the envelope never reaches demiourgia as an argument"
      (is (nil? (:payload (get-in (:cosmos @ref) [:hyle (:topos body) :_kb_request])))))))

(deftest verified-requester-lands-in-koine-provenance
  (testing "on a read (kb_resolve)"
    (let [ref  (id-state (koine-registry koine/allow-all-policy))
          args (signed-call "kb_resolve" "ada/scribe" "ada"
                            {"ref" (gref remote-key remote-topos)} @id-agent-kp)
          {:keys [is-error body]} (tool-call ref "kb_resolve" args)]
      (is (false? is-error))
      (is (= "ada/scribe" (:requester body)))
      (is (= "ada" (:on-behalf-of body)))
      (is (= "ada/scribe" (get-in body [:provenance remote-topos :requester])))
      (is (= "ada" (get-in body [:provenance remote-topos :on-behalf-of])))))
  (testing "on a write (kb_link authors the edge under the verified delegation)"
    (let [ref  (id-link-state)
          args (signed-call "kb_link" "ada/scribe" "ada"
                            {"from" (topos "id-link-local")
                             "to"   (gref kl-remote-key (kl-remote-t))}
                            @id-agent-kp)
          {:keys [is-error]} (tool-call ref "kb_link" args)]
      (is (false? is-error))
      ;; the side map UNIONS provenance per topos, so the entry is one of a set
      (let [prov (first (get-in (:cosmos @ref) [:koine :provenance (kl-remote-t)]))]
        (is (= "ada/scribe" (:requester prov)) "the SIGNER is the actor, not a claim")
        (is (= "ada" (:on-behalf-of prov)))
        (is (= :link (:trust prov)))))))

(deftest an-operator-signs-for-itself-with-no-delegation
  (let [ref  (id-state (koine-registry koine/allow-all-policy))
        args (signed-call "kb_resolve" "ada" nil
                          {"ref" (gref remote-key remote-topos)} @id-op-kp)
        {:keys [is-error body]} (tool-call ref "kb_resolve" args)]
    (is (false? is-error))
    (is (= "ada" (:requester body)))
    (is (not (contains? body :on-behalf-of)) "an operator delegates to nobody")
    (is (not (contains? (get-in body [:provenance remote-topos]) :on-behalf-of)))))

(deftest a-replayed-signed-request-is-refused
  (let [ref  (id-state (koine-registry koine/allow-all-policy))
        args (signed-call "kb_resolve" "ada/scribe" "ada"
                          {"ref" (gref remote-key remote-topos)} @id-agent-kp)]
    (is (false? (:is-error (tool-call ref "kb_resolve" args))) "the first use is fine")
    (let [{:keys [is-error body]} (tool-call ref "kb_resolve" args)]
      (is (true? is-error))
      (is (= "ada/scribe" (get-in body [:cause :unverified-request :cause :replay :principal])))
      (is (= (get-in args ["_kb_request" "nonce"])
             (get-in body [:cause :unverified-request :cause :replay :nonce]))))))

(deftest a-signature-minted-for-another-transport-is-refused
  (let [ref       (id-state (koine-registry koine/allow-all-policy))   ; :stdio
        over-http (signed-call "kb_resolve" "ada/scribe" "ada"
                               {"ref" (gref remote-key remote-topos)} @id-agent-kp :http)
        {:keys [is-error body]} (tool-call ref "kb_resolve" over-http)]
    (is (true? is-error) "the transport is committed inside the signature")
    (is (= :http (get-in body [:cause :unverified-request :cause :transport-mismatch :signed])))
    (is (= :stdio (get-in body [:cause :unverified-request :cause :transport-mismatch :local])))
    (testing "the nonce was NOT consumed, so the caller may re-sign for this channel"
      (is (empty? (get-in @ref [:koine :seen]))))
    (testing "and the same call minted for :stdio works"
      (is (false? (:is-error (tool-call ref "kb_resolve"
                                        (signed-call "kb_resolve" "ada/scribe" "ada"
                                                     {"ref" (gref remote-key remote-topos)}
                                                     @id-agent-kp :stdio))))))))

(deftest a-key-nobody-configured-gains-nothing
  (let [ref  (id-state (koine-registry koine/allow-all-policy))
        args (signed-call "kb_resolve" "ada" nil
                          {"ref" (gref remote-key remote-topos)} @id-rogue-kp)
        {:keys [is-error body]} (tool-call ref "kb_resolve" args)]
    (is (true? is-error))
    (is (= "ada" (get-in body [:cause :unverified-request :cause :bad-signature :principal])))
    (testing "and a bearer of no key at all cannot write either"
      (is (true? (:is-error (tool-call ref "kb_link" {"from" (topos "x") "to" "y"})))))))

(deftest a-disabled-principal-is-refused
  (let [ref  (id-state (koine-registry koine/allow-all-policy))
        _    (swap! ref assoc-in [:koine :principals]
                    (assoc-in (id-principals) ["ada/scribe" :enabled?] false))
        args (signed-call "kb_resolve" "ada/scribe" "ada"
                          {"ref" (gref remote-key remote-topos)} @id-agent-kp)
        {:keys [is-error body]} (tool-call ref "kb_resolve" args)]
    (is (true? is-error))
    (is (= "ada/scribe" (get-in body [:cause :unverified-request :cause :principal-disabled :principal])))
    (testing "while the operator is untouched"
      (is (false? (:is-error (tool-call ref "kb_resolve"
                                        (signed-call "kb_resolve" "ada" nil
                                                     {"ref" (gref remote-key remote-topos)}
                                                     @id-op-kp))))))))

(deftest the-nonce-cache-is-bounded-and-window-safe
  (let [ref  (id-state (koine-registry koine/allow-all-policy))
        mk   #(signed-call "kb_resolve" "ada" nil {"ref" (gref remote-key remote-topos)} @id-op-kp)]
    (testing "a distinct nonce per call, so the cache grows by one per verified call"
      (dotimes [_ 5] (tool-call ref "kb_resolve" (mk)))
      (is (= 5 (count (get-in @ref [:koine :seen])))))
    (testing "entries older than the window are pruned on the next verified call"
      (swap! ref update-in [:koine :seen] assoc ["ada" "stale-nonce"] 1)
      (tool-call ref "kb_resolve" (mk))
      (is (not (contains? (get-in @ref [:koine :seen]) ["ada" "stale-nonce"])))
      (is (= 6 (count (get-in @ref [:koine :seen]))) "bounded by the window, not unbounded"))
    (testing "a nonce minted for ANOTHER principal never blocks this one"
      (let [agent-args (signed-call "kb_resolve" "ada/scribe" "ada"
                                    {"ref" (gref remote-key remote-topos)} @id-agent-kp)]
        (tool-call ref "kb_resolve" agent-args)
        (is (contains? (get-in @ref [:koine :seen])
                       ["ada/scribe" (get-in agent-args ["_kb_request" "nonce"])]))))))

(deftest the-dev-path-is-unchanged-without-principals
  (testing "no principals: an unsigned write still succeeds, exactly as before"
    (let [ref (koine-state (koine-registry koine/allow-all-policy))
          {:keys [is-error]} (tool-call ref "kb_admit"
                                        {"piece" {:kind :block :payload "dev write"
                                                  :demiourgos {:name "dev"}}})]
      (is (false? is-error))))
  (testing "and build-state defaults to NO principals, :stdio, and :anonymous"
    (let [ref (atom (mcp/build-state {:cosmos-path nil}))]
      (is (= {} (get-in @ref [:koine :principals])))
      (is (= :stdio (:transport @ref)))
      (is (= "anonymous" (get-in @ref [:koine :requester])))
      (is (empty? (get-in @ref [:koine :seen])))
      (let [{:keys [is-error]} (tool-call ref "kb_admit"
                                          {"piece" {:kind :block :payload "dev boot"
                                                    :demiourgos {:name "dev"}}})]
        (is (false? is-error) "with no principal configured, writes need no signature")))))

(deftest the-signed-arguments-are-the-json-round-trip
  ;; The transport keywordizes JSON object keys and keeps JSON VALUE types, so a
  ;; client signs the JSON round trip of its arguments. This test pins that rule
  ;; executably: the round-tripped spelling verifies, a spelling the wire cannot
  ;; carry (keyword values) commits to different bytes and refuses.
  (let [ref  (id-state (koine-registry koine/allow-all-policy))
        args {"piece" {:kind "block" :payload "round trip" :demiourgos {:name "ada"}}}]
    (testing "the round-tripped spelling verifies"
      (is (false? (:is-error (tool-call ref "kb_admit"
                                       (signed-call "kb_admit" "ada" args @id-op-kp))))))
    (testing "and a spelling the JSON wire cannot carry is refused, not guessed"
      (let [n      (id-nonce)
            req    {:principal    "ada"
                    :on-behalf-of "-"
                    :op           "kb_admit"
                    :args         {:piece {:kind :block :payload "round trip"
                                           :demiourgos {:name "ada"}}}
                    :target       "-"
                    :nonce        n
                    :timestamp    (long (/ (System/currentTimeMillis) 1000))
                    :transport    :stdio}
            signed (id/sign-request req (.getPrivate @id-op-kp))
            wire   (assoc args "_kb_request"
                          {"principal" "ada" "on-behalf-of" "-" "target" "-"
                           "nonce" n "ts" (:timestamp signed) "transport" "stdio"
                           "signature" (:signature signed)})
            {:keys [is-error body]} (tool-call ref "kb_admit" wire)]
        (is (true? is-error))
        (is (= "ada" (get-in body [:cause :unverified-request :cause
                                   :bad-signature :principal])))))))

(deftest kb-resolve-materialize-is-a-write-and-is-gated
  ;; `materialize: true` MERGES the resolved window into the served cosmos, so it
  ;; is a mutation wearing a read's name. The gate is CONDITIONAL: report-only
  ;; stays ungated, materialize is gated like any other write.
  (testing "with principals configured, an UNSIGNED materialize is refused and mutates NOTHING"
    (let [ref    (id-state (koine-registry koine/allow-all-policy))
          before (:cosmos @ref)
          {:keys [is-error body]} (tool-call ref "kb_resolve"
                                             {"ref" (gref remote-key remote-topos)
                                              "materialize" true})]
      (is (true? is-error))
      (is (= "kb_resolve" (get-in body [:cause :unauthenticated :op])))
      (is (identical? before (:cosmos @ref)) "the served cosmos is untouched")
      (is (nil? (c/hyle-at (:cosmos @ref) remote-topos)) "nothing was merged")))
  (testing "an unsigned REPORT-ONLY resolve still succeeds (it mutates nothing)"
    (let [ref    (id-state (koine-registry koine/allow-all-policy))
          before (:cosmos @ref)
          {:keys [is-error body]} (tool-call ref "kb_resolve"
                                             {"ref" (gref remote-key remote-topos)})]
      (is (false? is-error) "report-only is genuinely read-only, so it stays ungated")
      (is (= remote-piece (get-in body [:pieces remote-topos])))
      (is (identical? before (:cosmos @ref)))))
  (testing "a SIGNED materialize succeeds, merges the window, and burns its nonce"
    (let [ref  (id-state (koine-registry koine/allow-all-policy))
          args (signed-call "kb_resolve" "ada/scribe" "ada"
                            {"ref" (gref remote-key remote-topos) "materialize" true}
                            @id-agent-kp)
          {:keys [is-error]} (tool-call ref "kb_resolve" args)]
      (is (false? is-error))
      (is (= remote-piece (c/hyle-at (:cosmos @ref) remote-topos)) "the window was merged")
      (is (contains? (get-in @ref [:koine :seen])
                     ["ada/scribe" (get-in args ["_kb_request" "nonce"])])
          "a gated MUTATING resolve records its verified nonce, so it cannot be replayed")
      (testing "and the very same signed request is refused on the second use"
        (let [{:keys [is-error body]} (tool-call ref "kb_resolve" args)]
          (is (true? is-error))
          (is (= "ada/scribe"
                 (get-in body [:cause :unverified-request :cause :replay :principal])))))))
  (testing "with NO principals configured BOTH spellings still work (the dev path)"
    (let [ref (koine-state (koine-registry koine/allow-all-policy))]
      (is (false? (:is-error (tool-call ref "kb_resolve"
                                        {"ref" (gref remote-key remote-topos)}))))
      (is (false? (:is-error (tool-call ref "kb_resolve"
                                        {"ref" (gref remote-key remote-topos)
                                         "materialize" true}))))
      (is (= remote-piece (c/hyle-at (:cosmos @ref) remote-topos))))))

;; --- P2: grants — the authority model on the local surface --------------------
;;
;; A grant is an ordinary PIECE of kind :grant, admitted through the validated
;; write surface (`kb_admit`) and superseded with `kb_fork`, so revocation is a
;; real superseding act, not a flag flip. Once ONE grant is in force the surface
;; is deny-by-default: every call must be held by an in-force grant naming the
;; actor that SIGNED it. With no grant in force the gate does not exist, which is
;; what keeps the P1 (and dev) semantics byte-identical.

(defn- grant-record
  "A grant as the operator admits it: an ordinary piece of kind :grant."
  [grantee verbs]
  {:kind       :grant
   :payload    {:grantee grantee :target "local" :verbs (vec verbs)}
   :demiourgos {:name "ada"}})

(defn- granted-cosmos
  "A served cosmos already holding one such grant in force."
  [grantee verbs]
  (let [p (grant-record grantee verbs)]
    (c/admit c/empty-cosmos (d/topos-of nil p) p)))

(defn- granted-state
  "Principals configured AND a grant in force — the authority model is ON."
  [grantee verbs]
  (id-state (koine-registry koine/allow-all-policy) (granted-cosmos grantee verbs)))

(defn- in-force-grants [ref]
  (grant/in-force (:cosmos @ref)))

(defn- minting-state
  "Principals configured and TWO grants in force: one for the OPERATOR itself and
  one for its agent — the state the lockout repro starts from."
  []
  (let [op (grant-record "ada" ["read" "write"])
        ag (grant-record "ada/scribe" ["read" "write"])]
    (id-state (koine-registry koine/allow-all-policy)
              (-> c/empty-cosmos
                  (c/admit (d/topos-of nil op) op)
                  (c/admit (d/topos-of nil ag) ag)))))

(defn- grant-topos-for [ref grantee]
  (:topos (first (filter #(= grantee (:grantee %)) (in-force-grants ref)))))

(deftest an-ungranted-write-refuses-with-not-granted-and-touches-nothing
  (let [ref    (granted-state "someone-else" ["read" "write"])
        before (:cosmos @ref)
        piece  {:kind "block" :payload "ungranted" :demiourgos {:name "ada/scribe"}}
        {:keys [is-error body]} (tool-call ref "kb_admit"
                                           (signed-call "kb_admit" "ada/scribe" "ada"
                                                        {"piece" piece} @id-agent-kp))
        cause  (:cause body)]
    (is (true? is-error))
    (testing "the refusal names the verb, the actor, the target and the fix"
      (is (= #{:not-granted} (set (keys cause))) "a self-describing cause, ONE keyword")
      (is (not (contains? cause :insufficient-trust))
          "NOT the peer-tier link gate's cause, which means something else")
      (is (= "kb_admit" (get-in cause [:not-granted :op])))
      (is (= :write (get-in cause [:not-granted :needs])))
      (is (= "ada/scribe" (get-in cause [:not-granted :requester])) "the SIGNER, not a claim")
      (is (= "ada" (get-in cause [:not-granted :on-behalf-of])))
      (is (= "local" (get-in cause [:not-granted :target])))
      (is (= #{} (get-in cause [:not-granted :held])))
      (is (= {:kind :grant
              :payload {:grantee "ada/scribe" :target "local" :verbs ["write"]}}
             (get-in cause [:not-granted :required]))
          "the record that would fix it, as a PIECE kb_admit accepts"))
    (testing "and the cosmos is untouched"
      (is (identical? before (:cosmos @ref)))
      (is (nil? (c/hyle-at (:cosmos @ref) (d/topos-of nil {:kind :block :payload "ungranted"
                                                           :demiourgos {:name "ada/scribe"}})))))
    (testing "a READ is denied too — deny-by-default covers both axes"
      (let [{:keys [is-error body]} (tool-call ref "kb_stats"
                                               (signed-call "kb_stats" "ada/scribe" "ada"
                                                            {} @id-agent-kp))]
        (is (true? is-error))
        (is (= :read (get-in body [:cause :not-granted :needs])))))))

(deftest a-granted-write-succeeds-and-files-its-delegation-chain
  (let [ref    (granted-state "ada/scribe" ["read" "write"])
        g      (first (in-force-grants ref))
        {:keys [is-error body]} (tool-call ref "kb_admit"
                                           (signed-call "kb_admit" "ada/scribe" "ada"
                                                        {"piece" {:kind "block" :payload "granted"
                                                                  :demiourgos {:name "ada/scribe"}}}
                                                        @id-agent-kp))
        chain  {:actor "ada/scribe" :on-behalf-of "ada" :kind :agent
                :autonomy :interactive
                :authority (:topos g) :verb :write
                ;; the verified key's fingerprint rides the chain: it is
                ;; server-assigned provenance and must never enter a piece
                :key-id (get-in (id-principals) ["ada/scribe" :key-id])}]
    (is (false? is-error))
    (is (= "granted" (:payload (c/hyle-at (:cosmos @ref) (:topos body)))) "the write landed")
    (testing "the delegation chain is filed ON the record the write produced"
      (is (= chain (get-in (:cosmos @ref) [:authority (:topos body)]))))
    (testing "and echoed on the write's own result — the same chain, not a second one"
      (is (= chain (:authority body))))
    (testing "the granted grant itself is a citable piece"
      (is (grant/grant? (c/hyle-at (:cosmos @ref) (:topos g)))))))

(deftest a-read-only-grant-cannot-write
  (let [ref    (granted-state "ada/scribe" ["read"])
        before (:cosmos @ref)
        {:keys [is-error body]} (tool-call ref "kb_admit"
                                           (signed-call "kb_admit" "ada/scribe" "ada"
                                                        {"piece" {:kind "block" :payload "nope"
                                                                  :demiourgos {:name "ada/scribe"}}}
                                                        @id-agent-kp))]
    (is (true? is-error))
    (is (= #{:read} (get-in body [:cause :not-granted :held])))
    (is (= :write (get-in body [:cause :not-granted :needs])))
    (is (identical? before (:cosmos @ref)) "the cosmos is untouched")
    (testing "while the granted read works"
      (let [{:keys [is-error body]} (tool-call ref "kb_stats"
                                               (signed-call "kb_stats" "ada/scribe" "ada"
                                                            {} @id-agent-kp))]
        (is (false? is-error))
        (is (= 1 (:grant (:by-kind body))))))))

(deftest a-superseded-grant-loses-effect-on-the-next-request
  ;; REVOCATION is the OPERATOR's act: the grant is the operator's statement
  ;; about its agent, so the agent cannot supersede it (see
  ;; `an-agent-cannot-mint-authority`). The operator holds `:write` here, as it
  ;; must to perform the act at all.
  (let [ref  (minting-state)
        g    (first (filter #(= "ada/scribe" (:grantee %)) (in-force-grants ref)))
        gt   (:topos g)
        ok   (tool-call ref "kb_admit"
                        (signed-call "kb_admit" "ada/scribe" "ada"
                                     {"piece" {:kind "block" :payload "before revoke"
                                               :demiourgos {:name "ada/scribe"}}}
                                     @id-agent-kp))
        fork (tool-call ref "kb_fork"
                        (signed-call "kb_fork" "ada" nil
                                     {"parent" gt
                                      "piece" (grant-record "ada/scribe" ["read"])}
                                     @id-op-kp))
        ct   (:child (:body fork))]
    (is (false? (:is-error ok)) "the write verb works before the superseding")
    (is (false? (:is-error fork)) "superseding is a fork, like any other record")
    (testing "the superseded grant is no longer a leaf of its lineage"
      (is (= [{:grantee "ada/scribe" :target "local" :verbs #{:read} :topos ct}]
             (filterv #(= "ada/scribe" (:grantee %)) (in-force-grants ref)))
          "the AGENT's grant now reads :read only")
      (is (= [ct] (vec (c/alternatives-of (:cosmos @ref) gt)))))
    (testing "the very next request loses the write verb"
      (let [{:keys [is-error body]} (tool-call ref "kb_admit"
                                               (signed-call "kb_admit" "ada/scribe" "ada"
                                                            {"piece" {:kind "block" :payload "after revoke"
                                                                      :demiourgos {:name "ada/scribe"}}}
                                                            @id-agent-kp))]
        (is (true? is-error))
        (is (= :write (get-in body [:cause :not-granted :needs])))
        (is (= #{:read} (get-in body [:cause :not-granted :held])))))
    (testing "and what was written before the revocation is untouched"
      (is (= "before revoke"
             (:payload (c/hyle-at (:cosmos @ref)
                                  (d/topos-of nil {:kind :block :payload "before revoke"
                                                   :demiourgos {:name "ada/scribe"}}))))))))

(deftest a-malformed-grant-never-lands
  (testing "a grant that does not parse is refused before demiourgia runs"
    (let [ref    (id-state (koine-registry koine/allow-all-policy))
          before (:cosmos @ref)
          {:keys [is-error body]} (tool-call ref "kb_admit"
                                             (signed-call "kb_admit" "ada" nil
                                                          {"piece" {:kind "grant"
                                                                    :payload {:grantee "ada"
                                                                              :verbs ["raed"]}}}
                                                          @id-op-kp))]
      (is (true? is-error))
      (is (= :unknown-verb (get-in body [:cause :bad-grant :reason])))
      (is (= ["raed"] (get-in body [:cause :bad-grant :got])))
      (is (identical? before (:cosmos @ref)) "a malformed grant never lands")))
  (testing "a grant may only be superseded by a grant"
    (let [ref (granted-state "ada/scribe" ["read" "write"])
          gt  (:topos (first (in-force-grants ref)))
          {:keys [is-error body]} (tool-call ref "kb_fork"
                                             (signed-call "kb_fork" "ada/scribe" "ada"
                                                          {"parent" gt
                                                           "piece" {:kind "block"
                                                                    :payload "not a grant"
                                                                    :demiourgos {:name "ada/scribe"}}}
                                                          @id-agent-kp))]
      (is (true? is-error))
      (is (= :not-a-grant (get-in body [:cause :bad-grant :reason])))
      (is (= gt (:topos (first (in-force-grants ref)))) "the grant is still in force"))))

(deftest the-grant-gate-does-not-exist-until-a-grant-does
  ;; THE no-regression pin, written so it can FAIL: asserting only that the
  ;; no-grants path looks unchanged proves nothing on its own (a gate that is
  ;; never consulted looks unchanged, and so does a gate that is blind), so this
  ;; pins the TRANSITION as well — the SAME calls, gated the moment a grant
  ;; lands. Delete or blind the gate and the second half fails.
  (let [ref   (id-state (koine-registry koine/allow-all-policy))
        write (fn [] (tool-call ref "kb_admit"
                                (signed-call "kb_admit" "ada/scribe" "ada"
                                             {"piece" {:kind "block"
                                                       :payload (str (java.util.UUID/randomUUID))
                                                       :demiourgos {:name "ada/scribe"}}}
                                             @id-agent-kp)))
        read  (fn [] (tool-call ref "kb_stats" {}))]
    (testing "with NO grant in force, P1 semantics stand and nothing is filed"
      (is (false? (:is-error (write))) "a SIGNED write still succeeds")
      (is (false? (:is-error (read))) "an unsigned READ is still tolerated")
      (is (not (contains? (:cosmos @ref) :authority))
          "and no authority record is filed: P1 never claimed one"))
    (testing "an unsigned write is still refused by P1, with P1's own cause"
      (let [{:keys [is-error body]} (tool-call ref "kb_admit"
                                               {"piece" {:kind :block :payload "unsigned"}})]
        (is (true? is-error))
        (is (= "kb_admit" (get-in body [:cause :unauthenticated :op])))
        (is (not (contains? (:cause body) :not-granted)))))
    (testing "...and the gate APPEARS the moment a grant lands"
      (let [{:keys [is-error body]} (tool-call ref "kb_admit"
                                               (signed-call "kb_admit" "ada" nil
                                                            {"piece" (grant-record "someone-else"
                                                                                   ["read" "write"])}
                                                            @id-op-kp))]
        (is (false? is-error) (pr-str body))
        (testing "the SIGNED write that just succeeded is now refused"
          (let [{:keys [is-error body]} (write)]
            (is (true? is-error))
            (is (= :write (get-in body [:cause :not-granted :needs])))
            (is (= "ada/scribe" (get-in body [:cause :not-granted :requester])))))
        (testing "and so is the unsigned read that was tolerated"
          (let [{:keys [is-error body]} (read)]
            (is (true? is-error))
            (is (= "anonymous" (get-in body [:cause :not-granted :requester]))
          "the requester the gate reports is the STRING it matched (F17)")
            (is (= :read (get-in body [:cause :not-granted :needs])))))))))

(deftest an-unknown-tool-is-not-an-ungranted-verb
  ;; the gate asks the catalogue first: a typo keeps its honest answer instead of
  ;; being reported as a permission problem
  (let [ref  (granted-state "ada/scribe" ["read" "write"])
        resp (rpc-on ref {"jsonrpc" "2.0" "id" 91 "method" "tools/call"
                          "params" {"name" "kb_nope" "arguments" {}}})]
    (is (= "unknown tool: kb_nope" (-> resp :result :content first :text)))))

(deftest grants-close-an-unverified-callers-surface
  ;; An honest edge, pinned: a grant names a PRINCIPAL id, and an unverified
  ;; caller is `:anonymous` — so once a grant is in force the unverified dev path
  ;; is closed (deny-by-default), not silently waved through.
  (let [ref (koine-state (koine-registry koine/allow-all-policy)
                         (granted-cosmos "ada/scribe" ["read" "write"]))
        before (:cosmos @ref)
        {:keys [is-error body]} (tool-call ref "kb_admit"
                                           {"piece" {:kind :block :payload "dev"}})]
    (is (true? is-error))
    (is (= "anonymous" (get-in body [:cause :not-granted :requester])))
    (is (= "kb_admit" (get-in body [:cause :not-granted :op])))
    (is (identical? before (:cosmos @ref)))))

;; --- P2 x metadata mode (E6) — the gate must not be BLIND ---------------------
;;
;; In metadata mode the served `:cosmos` is EMPTY until the first write (E7
;; promotes it INSIDE `call-write-tool`, i.e. after the gate decided), while the
;; artifact the server serves holds the grants. A gate that read the authority
;; only from the served cosmos would see NO grant, wave the call through, and
;; turn deny-by-default off for exactly the calls that must be gated.

(defn- metadata-state
  "An artifact-backed METADATA-mode server over `cosmos`: `:cosmos` is the boot
  value (empty) until a write promotes it. `principals` nil = no principal
  configured (the unverified dev path)."
  [cosmos principals]
  (let [path (str (r2-dir "kb-p2-metadata") "/cosmos.edn")]
    (store/save! (edn-store/edn-store path) cosmos)
    (senf/build-from-cosmos! path cosmos)
    (atom (mcp/build-state (cond-> {:cosmos-path path :enfilade "metadata"}
                             principals (assoc :principals principals))))))

(defn- metadata-granted-state
  "The authority model ON, in metadata mode: a grant in force in the ARTIFACT."
  [grantee verbs]
  (metadata-state (granted-cosmos grantee verbs) (id-principals)))

(deftest a-grant-is-enforced-by-the-first-call-of-a-metadata-session
  (testing "an UNGRANTED first write refuses, and does not promote the session"
    (let [ref    (metadata-granted-state "someone-else" ["read" "write"])
          {:keys [is-error body]} (tool-call ref "kb_admit"
                                             (signed-call "kb_admit" "ada/scribe" "ada"
                                                          {"piece" {:kind "block" :payload "meta"
                                                                    :demiourgos {:name "ada/scribe"}}}
                                                          @id-agent-kp))]
      (is (true? is-error))
      (is (= "ada/scribe" (get-in body [:cause :not-granted :requester])))
      (is (= :write (get-in body [:cause :not-granted :needs])))
      (is (= c/empty-cosmos (:cosmos @ref)) "the served cosmos is still the boot value")
      (is (= :metadata (get-in @ref [:enfilade :mode]))
          "a REFUSED call must not promote the session")))
  (testing "a :read-only grantee cannot FORK ITS OWN GRANT as the first call"
    (let [cosmos (granted-cosmos "ada/scribe" ["read"])
          gt     (ffirst (:hyle cosmos))
          ref    (metadata-state cosmos (id-principals))
          {:keys [is-error body]} (tool-call ref "kb_fork"
                                             (signed-call "kb_fork" "ada/scribe" "ada"
                                                          {"parent" gt
                                                           "piece" (grant-record "ada/scribe"
                                                                                 ["read" "write"])}
                                                          @id-agent-kp))]
      (is (true? is-error))
      (is (= :write (get-in body [:cause :not-granted :needs])))
      (is (= #{:read} (get-in body [:cause :not-granted :held])))
      (is (= :metadata (get-in @ref [:enfilade :mode])) "nothing was written")))
  (testing "an UNSIGNED write with a grant in force refuses (no principals: the dev path is closed)"
    (let [ref    (metadata-state (granted-cosmos "ada/scribe" ["read" "write"]) nil)
          {:keys [is-error body]} (tool-call ref "kb_admit"
                                             {"piece" {:kind :block :payload "unsigned dev"}})]
      (is (true? is-error))
      (is (= "anonymous" (get-in body [:cause :not-granted :requester]))
          "the requester the gate reports is the STRING it matched (F17)")
      (is (= :metadata (get-in @ref [:enfilade :mode])))))
  (testing "a READ is denied too, without promoting"
    (let [ref (metadata-granted-state "someone-else" ["read" "write"])]
      (is (true? (:is-error (tool-call ref "kb_stats" {}))))
      (is (= :metadata (get-in @ref [:enfilade :mode])))))
  (testing "a GRANTED first write still works — the E7 promotion is preserved"
    (let [cosmos (granted-cosmos "ada/scribe" ["read" "write"])
          gt     (ffirst (:hyle cosmos))
          ref    (metadata-state cosmos (id-principals))
          {:keys [is-error body]} (tool-call ref "kb_admit"
                                             (signed-call "kb_admit" "ada/scribe" "ada"
                                                          {"piece" {:kind "block" :payload "promoted"
                                                                    :demiourgos {:name "ada/scribe"}}}
                                                          @id-agent-kp))]
      (is (false? is-error))
      (is (= :full (get-in @ref [:enfilade :mode])) "the first write still promotes")
      (is (= "promoted" (:payload (c/hyle-at (:cosmos @ref) (:topos body)))))
      (is (= {:actor "ada/scribe" :on-behalf-of "ada" :kind :agent
              :autonomy :interactive
              :authority gt :verb :write
              :key-id (get-in (id-principals) ["ada/scribe" :key-id])}
             (get-in (:cosmos @ref) [:authority (:topos body)]))
          "the chain is filed on the promoted cosmos too, kind included"))))

;; --- P2: authority records do NOT travel between cosmoi -----------------------
;;
;; A grant is a LOCAL statement about OUR callers. If a peer's bytes could put a
;; `:grant` in our cosmos, that peer could mint a verb for one of our principals
;; by shipping a well-formed record. Every import boundary therefore refuses one.

(defn- peer-holding-a-grant
  "A peer cosmos that holds a grant naming one of OUR principals, for OUR
  surface — the bytes a hostile (or merely grant-using) peer would serve."
  [grantee verbs]
  (let [g (grant-record grantee verbs)]
    (c/admit c/empty-cosmos (d/topos-of nil g) g)))

(deftest a-peers-grant-does-not-confer-local-authority
  (testing "kb_resolve {materialize: true} refuses the import instead of merging it"
    (let [peer   (peer-holding-a-grant "ada/scribe" ["read" "write"])
          gt     (ffirst (:hyle peer))
          ref    (id-state (koine-registry peer koine/allow-all-policy))
          before (:cosmos @ref)
          {:keys [is-error body]} (tool-call ref "kb_resolve"
                                             (signed-call "kb_resolve" "ada/scribe" "ada"
                                                          {"ref" (gref remote-key gt)
                                                           "materialize" true}
                                                          @id-agent-kp))]
      (is (true? is-error))
      (is (= :imported-grant (get-in body [:cause :bad-grant :reason])))
      (is (= gt (get-in body [:cause :bad-grant :topos])) "the refusing record is named")
      (is (identical? before (:cosmos @ref)) "nothing was merged")
      (is (empty? (in-force-grants ref)) "and no local authority was conferred")
      (testing "report-only still SHOWS it — import policy is not a read policy"
        (let [{:keys [is-error body]} (tool-call ref "kb_resolve"
                                                 (signed-call "kb_resolve" "ada/scribe" "ada"
                                                              {"ref" (gref remote-key gt)}
                                                              @id-agent-kp))]
          (is (false? is-error))
          (is (grant/grant? (get-in body [:pieces gt]))))))))

(deftest a-peers-grant-does-not-arrive-through-a-link
  (let [peer    (peer-holding-a-grant "ada/scribe" ["read" "write"])
        gt      (ffirst (:hyle peer))
        local-t (topos "p2-import-local")
        local   {:kind :payload :payload "local" :demiourgos {:name "la"}}
        ref     (atom {:cosmos    (c/admit c/empty-cosmos local-t local)
                       :transport :stdio
                       :koine     {:registry   {remote-key (koine/mem-handler
                                                           peer {:key-id remote-key
                                                                 :policy koine/allow-all-policy})}
                                   :trust      {remote-key :link}
                                   :principals (id-principals)
                                   :seen       {} :window id/default-window-seconds
                                   :requester  :anonymous}
                       :noema     {:model "fake-model" :sidecar-path nil :vectors {}
                                   :embedder (fn [texts] (mapv (constantly [1.0]) texts))}})
        before  (:cosmos @ref)]
    (testing "a link whose fetched END is the peer's grant writes no edge"
      (let [{:keys [is-error body]} (tool-call ref "kb_link"
                                               (signed-call "kb_link" "ada/scribe" "ada"
                                                            {"from" local-t
                                                             "to" (gref remote-key gt)}
                                                            @id-agent-kp))]
        (is (true? is-error))
        (is (= :imported-grant (get-in body [:cause :bad-grant :reason])))
        (is (= gt (get-in body [:cause :bad-grant :topos])))
        (is (empty? (c/links-from (:cosmos @ref) local-t)) "no edge was written")
        (is (nil? (c/hyle-at (:cosmos @ref) gt)) "and the payload never landed")))
    (testing "and the ADAPTER-VOUCHED channel cannot be smuggled into by a caller"
      (let [{:keys [is-error body]} (tool-call ref "kb_link"
                                               (signed-call "kb_link" "ada/scribe" "ada"
                                                            {"from" local-t "to" local-t
                                                             "koine-pieces" {gt (grant-record "ada/scribe" ["write"])}}
                                                            @id-agent-kp))]
        (is (true? is-error))
        (is (= :imported-grant (get-in body [:cause :bad-grant :reason])))
        (is (identical? before (:cosmos @ref)) "the cosmos is untouched")))))

(deftest the-delegation-chain-survives-a-wal-replay
  ;; The ledger is the mode chosen FOR durability, and replay re-runs `{:op
  ;; :args}` through demiourgia — so a chain that lived only in the adapter's
  ;; memory came back as a record with NO authority. The row carries the chain.
  (let [dir   (str (r2-dir "kb-p2-wal") "/cosmos.edn")
        _     (store/save! (edn-store/edn-store dir)
                           (granted-cosmos "ada/scribe" ["read" "write"]))
        ref   (atom (mcp/build-state {:cosmos-path dir :wal true
                                      :principals  (id-principals)}))
        {:keys [is-error body]} (tool-call ref "kb_admit"
                                           (signed-call "kb_admit" "ada/scribe" "ada"
                                                        {"piece" {:kind "block" :payload "durable"
                                                                  :demiourgos {:name "ada/scribe"}}}
                                                        @id-agent-kp))
        t     (:topos body)
        chain (get-in (:cosmos @ref) [:authority t])]
    (is (false? is-error))
    (is (some? chain) "the live session filed the chain")
    (testing "a restart replays the ledger and reproduces it"
      (let [r2 (atom (mcp/build-state {:cosmos-path dir :wal true
                                       :principals  (id-principals)}))]
        (is (some? (c/hyle-at (:cosmos @r2) t)) "the record itself did return")
        (is (= chain (get-in (:cosmos @r2) [:authority t]))
            "and its AUTHORITY must survive the replay too")))))

(deftest a-refusals-required-grant-is-pasteable
  ;; the refusal exists to tell an operator exactly what to admit, so the record
  ;; it names must BE a grant record — the piece shape `kb_admit` takes, not a
  ;; flattened sketch of one. Here the OPERATOR repairs its own authority: it
  ;; holds :write, a read is refused, and the refusal's own answer fixes it.
  (let [ref (granted-state "ada" ["write"])
        {:keys [is-error body]} (tool-call ref "kb_stats"
                                           (signed-call "kb_stats" "ada" nil
                                                        {} @id-op-kp))
        required (get-in body [:cause :not-granted :required])]
    (is (true? is-error) "the operator holds :write only, so the read is refused")
    (is (= {:kind :grant
            :payload {:grantee "ada" :target "local" :verbs ["read"]}}
           required))
    (testing "pasting it into kb_admit as the PIECE is accepted"
      (let [{:keys [is-error body]} (tool-call ref "kb_admit"
                                               (signed-call "kb_admit" "ada" nil
                                                            {"piece" required} @id-op-kp))]
        (is (false? is-error) (pr-str body))
        (is (grant/grant? (c/hyle-at (:cosmos @ref) (:topos body))))))
    (testing "and the very read that was refused now works"
      (is (false? (:is-error (tool-call ref "kb_stats"
                                        (signed-call "kb_stats" "ada" nil
                                                     {} @id-op-kp))))))))

(deftest a-materialize-is-gated-per-grantee-and-files-its-chain
  ;; `kb_resolve {materialize: true}` is the one read-shaped tool that MUTATES,
  ;; so it carries the WRITE verb and its chain — the seam P1 already had to
  ;; special-case must not be the one the grant gate forgets.
  (testing "an ungranted materialize refuses, and merges nothing"
    (let [ref    (granted-state "someone-else" ["read" "write"])
          before (:cosmos @ref)
          {:keys [is-error body]} (tool-call ref "kb_resolve"
                                             (signed-call "kb_resolve" "ada/scribe" "ada"
                                                          {"ref" (gref remote-key remote-topos)
                                                           "materialize" true}
                                                          @id-agent-kp))]
      (is (true? is-error))
      (is (= "kb_resolve" (get-in body [:cause :not-granted :op])))
      (is (= :write (get-in body [:cause :not-granted :needs])))
      (is (identical? before (:cosmos @ref)) "the served cosmos is untouched")
      (is (nil? (c/hyle-at (:cosmos @ref) remote-topos)) "nothing was merged")))
  (testing "a GRANTED materialize merges the window and files the chain under the window root"
    (let [ref  (granted-state "ada/scribe" ["read" "write"])
          g    (first (in-force-grants ref))
          {:keys [is-error body]} (tool-call ref "kb_resolve"
                                             (signed-call "kb_resolve" "ada/scribe" "ada"
                                                          {"ref" (gref remote-key remote-topos)
                                                           "materialize" true}
                                                          @id-agent-kp))]
      (is (false? is-error))
      (is (= remote-piece (c/hyle-at (:cosmos @ref) remote-topos)) "the window was merged")
      (is (= {:actor "ada/scribe" :on-behalf-of "ada" :kind :agent
              :autonomy :interactive
              :authority (:topos g) :verb :write
              :key-id (get-in (id-principals) ["ada/scribe" :key-id])}
             (get-in (:cosmos @ref) [:authority remote-topos]))
          "filed under the WINDOW ROOT's bare topos — ONE record per materialize")
      (is (= 1 (count (:authority (:cosmos @ref)))) "not one per merged piece")
      (is (= (get-in (:cosmos @ref) [:authority remote-topos]) (:authority body))
          "and echoed on the write's own result"))))

(deftest a-fork-of-a-grant-without-a-piece-reports-the-piece-error
  ;; the grant rule must not answer for a malformed PIECE: demiourgia's own
  ;; cause names the real problem and the operator can act on it
  (let [ref (granted-state "ada/scribe" ["read" "write"])
        gt  (:topos (first (in-force-grants ref)))
        {:keys [is-error body]} (tool-call ref "kb_fork"
                                           (signed-call "kb_fork" "ada/scribe" "ada"
                                                        {"parent" gt} @id-agent-kp))]
    (is (true? is-error))
    (is (= {:bad-piece "piece must be a map with a :kind key"} (:cause body))
        "demiourgia's cause, not the grant rule's")
    (is (= gt (:topos (first (in-force-grants ref)))) "the grant is untouched")))

(deftest an-ungranted-writes-ledger-row-is-unchanged
  ;; the no-regression MUST reaches the ledger too: a write with no grant in
  ;; force appends exactly the row it always did
  (let [dir (str (r2-dir "kb-p2-wal-plain") "/cosmos.edn")
        _   (store/save! (edn-store/edn-store dir) c/empty-cosmos)
        ref (atom (mcp/build-state {:cosmos-path dir :wal true}))]
    (is (false? (:is-error (tool-call ref "kb_admit"
                                      (signed-call "kb_admit" "ada/scribe" "ada"
                                                   {"piece" {:kind "block" :payload "plain"
                                                             :demiourgos {:name "ada/scribe"}}}
                                                   @id-agent-kp)))))
    (let [rows (edn/read-string (str "[" (slurp (str dir ".wal.edn")) "]"))]
      (is (= 1 (count rows)))
      ;; EVERY row carries the event instant now; what an ungranted row must still
      ;; NOT carry is the delegation chain (that is the conditional key)
      (is (= #{:gen :op :args :at} (set (keys (first rows))))
          "an ungranted row gains :at and nothing else — no :authority"))))

;; --- P2-x: MINTING authority requires an OPERATOR -----------------------------
;;
;; Measured repro: with the operator holding read+write and its agent holding the
;; same, the AGENT could fork the OPERATOR'S OWN grant with `:verbs []` — leaving
;; the operator holding nothing — and could not be recovered from in-band, because
;; admitting a grant is itself a `:write`. Only an operator-kind principal may
;; mint (or withdraw) authority, so "the pantokrator can be human" is expressible.


(deftest an-agent-cannot-mint-authority
  (testing "it cannot FORK the operator's own grant (the lockout repro)"
    (let [ref    (minting-state)
          op-g   (grant-topos-for ref "ada")
          before (:cosmos @ref)
          {:keys [is-error body]} (tool-call ref "kb_fork"
                                             (signed-call "kb_fork" "ada/scribe" "ada"
                                                          {"parent" op-g
                                                           "piece" (grant-record "ada" [])}
                                                          @id-agent-kp))]
      (is (true? is-error) "the withdrawal is refused")
      (is (= :not-an-operator (first (keys (:cause body)))))
      (is (= "ada/scribe" (get-in body [:cause :not-an-operator :principal])))
      (is (= :agent (get-in body [:cause :not-an-operator :kind])))
      (is (= :interactive (get-in body [:cause :not-an-operator :autonomy]))
          "and it shows WHY the interactive claim does not help")
      (is (= {:kind :operator} (get-in body [:cause :not-an-operator :required])))
      (is (= "kb_fork" (get-in body [:cause :not-an-operator :op])))
      (is (identical? before (:cosmos @ref)) "the cosmos is untouched")
      (is (= #{:read :write} (grant/held-verbs (in-force-grants ref) "ada" "local"))
          "the operator still holds its authority")))
  (testing "and cannot ADMIT a grant naming itself"
    (let [ref    (minting-state)
          {:keys [is-error body]} (tool-call ref "kb_admit"
                                             (signed-call "kb_admit" "ada/scribe" "ada"
                                                          {"piece" (grant-record "ada/scribe"
                                                                                 ["read" "write"])}
                                                          @id-agent-kp))]
      (is (true? is-error))
      (is (= :not-an-operator (first (keys (:cause body)))))
      (is (= "kb_admit" (get-in body [:cause :not-an-operator :op])))
      (is (= 2 (count (in-force-grants ref))) "no third grant landed")))
  (testing "and cannot admit a grant for anyone else either"
    (let [ref    (minting-state)
          {:keys [is-error body]} (tool-call ref "kb_admit"
                                             (signed-call "kb_admit" "ada/scribe" "ada"
                                                          {"piece" (grant-record "someone-else"
                                                                                 ["read" "write"])}
                                                          @id-agent-kp))]
      (is (true? is-error))
      (is (= :not-an-operator (first (keys (:cause body))))))))

(deftest an-operator-can-still-mint-authority
  (testing "the operator may admit a fresh grant"
    (let [ref (minting-state)
          {:keys [is-error]} (tool-call ref "kb_admit"
                                       (signed-call "kb_admit" "ada" nil
                                                    {"piece" (grant-record "someone-else" ["read"])}
                                                    @id-op-kp))]
      (is (false? is-error))
      (is (= #{:read} (grant/held-verbs (in-force-grants ref) "someone-else" "local")))))
  (testing "and may supersede ITS OWN grant — self-narrowing is the revocation lever"
    (let [ref  (minting-state)
          op-g (grant-topos-for ref "ada")
          {:keys [is-error]} (tool-call ref "kb_fork"
                                        (signed-call "kb_fork" "ada" nil
                                                     {"parent" op-g
                                                      "piece" (grant-record "ada" ["read"])}
                                                     @id-op-kp))]
      (is (false? is-error))
      (is (= #{:read} (grant/held-verbs (in-force-grants ref) "ada" "local"))
          "the operator's own withdrawal took effect"))))

(deftest minting-is-not-about-writing
  ;; the rule is about MINTING authority: an agent holding :write still writes
  ;; ordinary content, and still reads
  (let [ref (minting-state)
        w   (tool-call ref "kb_admit"
                       (signed-call "kb_admit" "ada/scribe" "ada"
                                    {"piece" {:kind "block" :payload "ordinary"
                                              :demiourgos {:name "ada/scribe"}}}
                                    @id-agent-kp))
        r   (tool-call ref "kb_stats"
                       (signed-call "kb_stats" "ada/scribe" "ada" {} @id-agent-kp))]
    (is (false? (:is-error w)) (pr-str (:body w)))
    (is (= "ordinary" (:payload (c/hyle-at (:cosmos @ref) (:topos (:body w))))))
    (is (false? (:is-error r)))))

(deftest the-authority-chain-records-the-kind-of-principal
  (let [ref (minting-state)
        ag  (tool-call ref "kb_admit"
                       (signed-call "kb_admit" "ada/scribe" "ada"
                                    {"piece" {:kind "block" :payload "by the agent"
                                              :demiourgos {:name "ada/scribe"}}}
                                    @id-agent-kp))]
    (testing "an agent's granted write says it was an agent"
      (is (= {:actor "ada/scribe" :kind :agent :autonomy :interactive
              :on-behalf-of "ada"
              :authority (grant-topos-for ref "ada/scribe") :verb :write
              :key-id (get-in (id-principals) ["ada/scribe" :key-id])}
             (get-in (:cosmos @ref) [:authority (:topos (:body ag))]))))
    (testing "an operator's granted write says it was an operator"
      (let [op (tool-call ref "kb_admit"
                          (signed-call "kb_admit" "ada" nil
                                       {"piece" {:kind "block" :payload "by the operator"
                                                 :demiourgos {:name "ada"}}}
                                       @id-op-kp))]
        (is (false? (:is-error op)))
        (is (= {:actor "ada" :kind :operator
                :authority (grant-topos-for ref "ada") :verb :write
                :key-id (get-in (id-principals) ["ada" :key-id])}
               (get-in (:cosmos @ref) [:authority (:topos (:body op))])))))))

(deftest minting-in-the-dev-path-is-unchanged
  ;; with NO principals configured there is no verified kind, so the operator
  ;; rule is inert: the dev path admits a grant exactly as it did before
  (let [ref (atom (mcp/build-state {:cosmos-path nil}))]
    (is (empty? (get-in @ref [:koine :principals])) "no principal is configured")
    (let [{:keys [is-error]} (tool-call ref "kb_admit"
                                        {"piece" (grant-record "ada" ["read" "write"])})]
      (is (false? is-error) "an unverified dev caller may still mint"))))

;; --- the artifacts must never be BEHIND the durable store ---------------------
;;
;; E7's promotion used to rebuild the session cosmos from the enfilade artifact and then
;; persist it over the base EDN. A metadata session's writes reach the base EDN and nothing
;; rebuilds the artifact, so the artifact falls behind — and then (a) the NEXT metadata
;; session's gate, which reads the artifact, is blind, and (b) the promotion destroys
;; everything the artifact could not see. Measured both ways below.

(defn- metadata-corpus
  "The on-disk state a metadata server boots from: `cosmos` as the durable base EDN
  plus its enfilade artifacts. Returns the cosmos path."
  [cosmos]
  (let [path (str (r2-dir "kb-p2-meta-corpus") "/cosmos.edn")]
    (store/save! (edn-store/edn-store path) cosmos)
    (senf/build-from-cosmos! path cosmos)
    path))

(defn- metadata-session
  "A metadata-mode server booted over `path`, principals configured."
  [path]
  (atom (mcp/build-state {:cosmos-path path :enfilade "metadata"
                          :principals  (id-principals)})))

(defn- durable-cosmos
  "The base EDN as it is ON DISK — the durable truth, not the session's memory."
  [path]
  (edn/read-string (slurp path)))

(defn- grant-held [cosmos grantee]
  (grant/held-verbs (grant/in-force cosmos) grantee "local"))

(deftest a-later-metadata-session-still-sees-a-previously-admitted-grant
  (let [seed-p {:kind :block :payload "seed" :demiourgos {:name "ada"}}
        seed   (c/admit c/empty-cosmos (d/topos-of nil seed-p) seed-p)
        path  (metadata-corpus seed)
        ;; session 1: the FIRST grant is admitted through the gate (the bootstrap)
        s1    (metadata-session path)
        g1    (tool-call s1 "kb_admit"
                         (signed-call "kb_admit" "ada" nil
                                      {"piece" (grant-record "ada" ["read" "write"])}
                                      @id-op-kp))]
    (is (false? (:is-error g1)) (pr-str (:body g1)))
    (is (some? (c/hyle-at (:cosmos @s1) (:topos (:body g1)))) "it landed in the session")
    (is (= #{:read :write} (grant-held (durable-cosmos path) "ada"))
        "and it reached durable storage")
    (testing "and the ARTIFACT the next session will read is current, not behind"
      (is (not (senf/artifact-behind? path (str path ".wal.edn")))
          "the invariant: the artifact is never behind the durable store")
      (is (contains? (set (keep (fn [[d m]] (when (= :grant (:kind m)) d))
                                (:leaf-metas (senf/load-dir path))))
                     (:topos (:body g1)))
          "the spine lists the grant just admitted, so a metadata boot needs no heal"))
    (testing "session 2 reads the truth: the gate is ON"
      (let [s2    (metadata-session path)
            write (tool-call s2 "kb_admit"
                             (signed-call "kb_admit" "ada/scribe" "ada"
                                          {"piece" {:kind "block" :payload "ungranted"}}
                                          @id-agent-kp))]
        (is (true? (:is-error write))
            "the agent holds nothing here, so the write must be REFUSED")
        (is (= :write (get-in (:body write) [:cause :not-granted :needs])))
        (is (empty? (grant-held (:cosmos @s2) "ada/scribe"))))
      (testing "and durable storage is untouched by the refusal"
        (is (= #{:read :write} (grant-held (durable-cosmos path) "ada")))))))

(deftest a-metadata-promotion-preserves-what-the-artifact-cannot-see
  ;; ONE session is enough to destroy it: the promotion rebuilt the cosmos from the
  ;; blocks, whose link indexes are EMPTY by design, and the next persist wrote that
  ;; linkless cosmos over the base EDN.
  (let [pa   {:kind :block :payload "a" :demiourgos {:name "ada"}}
        pb   {:kind :block :payload "b" :demiourgos {:name "ada"}}
        a    (d/topos-of nil pa)
        b    (d/topos-of nil pb)
        seed (-> c/empty-cosmos
                 (c/admit a pa)
                 (c/admit b pb)
                 (c/link a b)
                 ;; the SIDE MAPS no artifact carries: ekdosis/links are in the
                 ;; spine, but `:authority` and `:koine` live only in the cosmos
                 ;; value, so a promotion that rebuilds from the artifact drops them
                 (assoc :authority {a {:actor "ada" :kind :operator
                                       :authority "grant-1" :verb :write}}
                        :koine {:provenance {b #{{:from "peer-key" :ref "kosmos:peer-key:x"}}}}))
        path (metadata-corpus seed)
        s    (metadata-session path)
        w    (tool-call s "kb_admit"
                        (signed-call "kb_admit" "ada" nil
                                     {"piece" {:kind "block" :payload "c"
                                               :demiourgos {:name "ada"}}}
                                     @id-op-kp))]
    (is (false? (:is-error w)) (pr-str (:body w)))
    (testing "the durable store still holds the syndesmos the artifact never carried"
      (is (= #{b} (c/links-from (durable-cosmos path) a)))
      (is (= #{a} (get-in (durable-cosmos path) [:links-back b]))))
    (testing "and the other pieces are still there"
      (is (= "a" (:payload (c/hyle-at (durable-cosmos path) a))))
      (is (= "c" (:payload (c/hyle-at (durable-cosmos path) (:topos (:body w)))))))
    (testing "including the SIDE MAPS, which no artifact carries"
      (is (= {:actor "ada" :kind :operator :authority "grant-1" :verb :write}
             (get-in (durable-cosmos path) [:authority a]))
          "the delegation chain of an earlier write")
      (is (= {b #{{:from "peer-key" :ref "kosmos:peer-key:x"}}}
             (get-in (durable-cosmos path) [:koine :provenance]))
          "and the koine provenance of a materialized piece"))))

(deftest a-metadata-boot-heals-an-artifact-that-is-behind-the-durable-store
  ;; the safety net: an artifact can fall behind for reasons the process cannot see
  ;; (a crash between the base write and the artifact refresh, another process, an
  ;; operator edit). A boot must not SERVE the stale artifact as if it were the truth.
  (let [path  (metadata-corpus c/empty-cosmos)
        _     ;; the durable store gains a grant BEHIND the artifact's back
        (store/save! (edn-store/edn-store path)
                     (c/admit c/empty-cosmos
                              (d/topos-of nil (grant-record "ada" ["read" "write"]))
                              (grant-record "ada" ["read" "write"])))
        s     (metadata-session path)
        write (tool-call s "kb_admit"
                         (signed-call "kb_admit" "ada/scribe" "ada"
                                      {"piece" {:kind "block" :payload "ungranted"}}
                                      @id-agent-kp))]
    (is (true? (:is-error write))
        "the grant in the durable store is in force, so the agent's write is refused")
    (is (= :write (get-in (:body write) [:cause :not-granted :needs])))
    (is (= #{:read :write} (grant-held (durable-cosmos path) "ada"))
        "and the refusal did not damage it")))

(deftest a-metadata-boot-with-no-artifact-at-all-serves-the-durable-store
  ;; a metadata deployment over a path that has a base EDN but no artifact yet
  ;; (a fresh corpus, a deleted artifact dir) used to boot an EMPTY universe in
  ;; "metadata" mode and then overwrite the base EDN with whatever it was told to
  ;; write — silent, total data loss. The boot must build the artifact instead.
  (let [pa    {:kind :block :payload "durable a" :demiourgos {:name "ada"}}
        a     (d/topos-of nil pa)
        path  (str (r2-dir "kb-p2-no-artifact") "/cosmos.edn")
        _     (store/save! (edn-store/edn-store path)
                           (c/admit c/empty-cosmos a pa))
        ;; no `senf/build-from-cosmos!` call: there is no artifact at all
        s     (metadata-session path)]
    (is (= :metadata (get-in @s [:enfilade :mode])) "metadata mode is engaged")
    (is (= "durable a" (:payload (c/hyle-at (durable-cosmos path) a)))
        "and the durable piece is still there")
    (let [read (tool-call s "kb_hyle_get"
                          (signed-call "kb_hyle_get" "ada" nil {"topos" a} @id-op-kp))]
      (is (false? (:is-error read)) (pr-str (:body read)))
      (is (= "durable a" (:payload (-> read :body :piece)))
          "the piece the durable store holds is SERVED, not an empty universe"))
    (let [w (tool-call s "kb_admit"
                       (signed-call "kb_admit" "ada" nil
                                    {"piece" {:kind "block" :payload "new"
                                              :demiourgos {:name "ada"}}}
                                    @id-op-kp))]
      (is (false? (:is-error w)) (pr-str (:body w)))
      (is (= "durable a" (:payload (c/hyle-at (durable-cosmos path) a)))
          "and a write did not clobber it"))))

(deftest a-metadata-window-sees-what-superseded-a-grant
  ;; the grant leaf rule reads `alternatives-of`, and in metadata mode the gate
  ;; reads a WINDOW synthesized from the spine — so the window carries the derived
  ;; children index too, or a SUPERSEDED grant would look in force and a revoked
  ;; verb would still be granted.
  (let [parent (grant-record "ada/scribe" ["read" "write"])
        child  (grant-record "ada/scribe" ["read"])
        pt     (d/topos-of nil parent)
        ct     (d/topos-of nil child)
        cosmos (-> c/empty-cosmos
                   (c/admit pt parent)
                   (c/fork pt ct child))
        path   (str (r2-dir "kb-p2-meta-supersede") "/cosmos.edn")
        _      (store/save! (edn-store/edn-store path) cosmos)
        _      (senf/build-from-cosmos! path cosmos)
        s      (atom (mcp/build-state {:cosmos-path path :enfilade "metadata"
                                       :principals  (id-principals)}))
        write  (tool-call s "kb_admit"
                          (signed-call "kb_admit" "ada/scribe" "ada"
                                       {"piece" {:kind "block" :payload "after the revocation"}}
                                       @id-agent-kp))]
    (is (true? (:is-error write)) "the superseded :write verb must be gone")
    (is (= #{:read} (get-in (:body write) [:cause :not-granted :held]))
        "the window saw the CHILD grant in force and the parent superseded")))

;; --- the author claim is DERIVED from the verified principal -------------------
;;
;; P1 derived the REQUESTER from the verified Prosopon. `:demiourgos` is the last
;; caller-supplied identity claim in the write path, and it is not a note ABOUT the
;; piece: the recipes digest `(:name dm)`, so it is part of what the piece IS. A
;; claim that contradicts the signer is a forged attribution; with no principals
;; configured (the dev path) the claim stands exactly as it did before.

(deftest a-write-cannot-claim-an-author-that-is-not-the-signer
  (let [ref    (id-state (koine-registry koine/allow-all-policy))
        before (:cosmos @ref)
        args   (signed-call "kb_admit" "ada/scribe" "ada"
                            {"piece" {:kind :block :payload "signed but misattributed"
                                      :demiourgos {:name "ada"}}}
                            @id-agent-kp)
        {:keys [is-error body]} (tool-call ref "kb_admit" args)]
    (println "DEBUG forged:" (pr-str body) "err:" is-error)
    (is (true? is-error) "a claim that contradicts the signer is refused")
    (is (= "ada" (get-in body [:cause :demiourgos-mismatch :claimed]))
        "the cause names the CLAIM…")
    (is (= "ada/scribe" (get-in body [:cause :demiourgos-mismatch :verified]))
        "…and the VERIFIED principal")
    (is (identical? before (:cosmos @ref)) "nothing is written")
    (is (nil? (c/hyle-at (:cosmos @ref) (d/topos-of nil {:kind :block
                                                         :payload "signed but misattributed"
                                                         :demiourgos {:name "ada"}})))
        "and the forged piece is not in the cosmos")))

(deftest the-honest-claim-is-the-address-it-always-was
  ;; ADDRESS NEUTRALITY: when the claimed name IS the signer's, the write lands at
  ;; exactly the topos the same content derives, and the two digests are equal.
  (let [ref  (id-state (koine-registry koine/allow-all-policy))
        args (signed-call "kb_admit" "ada/scribe" "ada"
                          {"piece" {:kind :block :payload "honest"
                                    :demiourgos {:name "ada/scribe"}}}
                          @id-agent-kp)
        {:keys [is-error body]} (tool-call ref "kb_admit" args)
        supplied (:topos body)
        derived  (d/topos-of nil {:kind :block :payload "honest"
                                  :demiourgos {:name "ada/scribe"}})]
    (is (false? is-error))
    (is (= derived supplied) "the claimed-name path yields TODAY's topos")
    (is (= {:name "ada/scribe"} (-> (c/hyle-at (:cosmos @ref) supplied) :demiourgos)))))

(deftest a-call-that-supplies-no-author-derives-it-from-the-signer
  ;; the other calling convention: the name is DERIVED, and the piece that lands is
  ;; byte-identical to the one an explicit claim of the same name would have made.
  (let [ref  (id-state (koine-registry koine/allow-all-policy))
        args (signed-call "kb_admit" "ada/scribe" "ada"
                          {"piece" {:kind :block :payload "derived"}}
                          @id-agent-kp)
        {:keys [is-error body]} (tool-call ref "kb_admit" args)
        derived (:topos body)
        explicit (d/topos-of nil {:kind :block :payload "derived"
                                  :demiourgos {:name "ada/scribe"}})]
    (is (false? is-error))
    (is (= {:name "ada/scribe"} (-> (c/hyle-at (:cosmos @ref) derived) :demiourgos))
        "the piece carries the verified principal, not an empty name")
    (is (= explicit derived)
        "deriving the name lands the piece at the same address as claiming it")))

(deftest the-author-rule-follows-the-tool-that-carries-an-author
  (let [ref   (id-state (koine-registry koine/allow-all-policy))
        block (signed-call "kb_admit" "ada/scribe" "ada"
                           {"piece" {:kind :block :payload "member"}}
                           @id-agent-kp)
        _     (tool-call ref "kb_admit" block)
        member (-> (c/hyle-at (:cosmos @ref) (d/topos-of nil {:kind :block :payload "member"
                                                             :demiourgos {:name "ada/scribe"}})))
        bad  (signed-call "kb_compose" "ada/scribe" "ada"
                          {"title" "Misattributed" "demiourgos" "ada"
                           "refs" [(d/topos-of nil member)]}
                          @id-agent-kp)
        {:keys [is-error body]} (tool-call ref "kb_compose" bad)
        good (signed-call "kb_compose" "ada/scribe" "ada"
                          {"title" "Attributed" "refs" [(d/topos-of nil member)]}
                          @id-agent-kp)]
    (is (true? is-error))
    (is (= "ada" (get-in body [:cause :demiourgos-mismatch :claimed])))
    (is (= "kb_compose" (get-in body [:cause :demiourgos-mismatch :op])))
    (let [ok (tool-call ref "kb_compose" good)]
      (is (false? (:is-error ok)))
      (is (= "ada/scribe"
             (-> (:cosmos @ref) :hyle (get (-> ok :body :topos)) :demiourgos :name))
          "the derived author is the verified principal"))))

(deftest the-dev-path-keeps-the-claim
  ;; no principals configured: the claim stands, exactly as it always did
  (let [ref  (atom {:cosmos c/empty-cosmos :noema {:model "fake" :vectors {}}})
        {:keys [is-error body]} (tool-call ref "kb_admit"
                                           {"piece" {:kind :block :payload "dev"
                                                     :demiourgos {:name "chiunque"}}})]
    (is (false? is-error))
    (is (= {:name "chiunque"} (-> (c/hyle-at (:cosmos @ref) (:topos body)) :demiourgos)))))

(deftest the-verification-facts-are-recorded-beside-the-authority
  ;; the verified KEY-ID never enters the piece (it is digested by the `:default`
  ;; recipe and would move the address); it lands in the server-assigned side map,
  ;; which is where the authority chain already lives.
  (let [ref  (granted-state "ada/scribe" ["read" "write"])
        args (signed-call "kb_admit" "ada/scribe" "ada"
                          {"piece" {:kind :block :payload "recorded"}}
                          @id-agent-kp)
        {:keys [body]} (tool-call ref "kb_admit" args)
        t     (:topos body)
        piece (c/hyle-at (:cosmos @ref) t)
        entry (get-in (:cosmos @ref) [:authority t])]
    (is (= {:name "ada/scribe"} (:demiourgos piece))
        "the piece carries the NAME and nothing else")
    (is (not (contains? (:demiourgos piece) :key))
        "no key-id is digested into the address")
    (is (= "ada/scribe" (:actor entry)) "the side map records the verified actor")
    (is (= "ada" (:on-behalf-of entry)))
    (is (= (get-in (id-principals) ["ada/scribe" :key-id]) (:key-id entry))
      "and the verified key-id, which the piece must not hold")))

;; --- F17: the refusal's remedy must WORK, and name ONE identity type ------------

(deftest the-printed-remedy-is-satisfiable
  ;; F17 (the prober): on a gated store the `:not-granted` refusal printed a
  ;; `:required` grant that could be admitted and STILL did not hold, because the
  ;; gate matched `(when (string? requester) …)` while the dev-path requester was the
  ;; KEYWORD `:anonymous` — no grant could ever match, and there is no in-band
  ;; escalation because the admit itself needs `:write`. The identity is a STRING
  ;; end-to-end now, and the printed record is literally what the caller must mint.
  (let [ref    (granted-state "someone-else" ["read"])   ; gate ON, this caller holds nothing
        before (tool-call ref "kb_stats" {})]
    (is (true? (:is-error before)) "an ungranted call is refused while the gate is on")
    (let [req (get-in (:body before) [:cause :not-granted :required])]
      (is (string? (get-in req [:payload :grantee]))
          "the grantee the remedy names is a STRING — the type the gate matches")
      (is (= "anonymous" (get-in req [:payload :grantee]))
          "…and it is THIS caller's identity, not a keyword")
      (testing "minting exactly the printed record holds the next call"
        ;; the remedy is for whoever HOLDS `:write` — the operator, provisioning out
        ;; of band. The denied caller cannot self-escalate (its own `kb_admit` needs
        ;; `:write`), which is the design, not the defect: what was broken is that
        ;; even a correctly minted grant could never match this caller.
        (let [cosmos (:cosmos @ref)
              req-t  (d/topos-of nil req)]
          (swap! ref assoc :cosmos (c/admit cosmos req-t req)))
        (let [{:keys [is-error]} (tool-call ref "kb_stats" {})]
          (is (false? is-error) "and the call it advertised is now HELD, not refused"))))))

(deftest the-gate-matches-the-identity-it-reports
  ;; one type end-to-end: whatever the gate reports as `:requester`, it must also
  ;; MATCH — a keyword here and a string there is the defect F17 recorded.
  (let [ref (granted-state "someone-else" ["read"])
        r   (tool-call ref "kb_stats" {})
        gt  (get-in (:body r) [:cause :not-granted])]
    (is (= (:requester gt) (get-in gt [:required :payload :grantee])))
    (is (string? (:requester gt)))))

;; --- F18: the two deliberately-ungated tools --------------------------------

(deftest kb-embed-and-kb-persist-are-not-gated
  ;; F18: both are deliberately ungated — they mutate DERIVED/served state, not
  ;; content (see `mutating-call?`'s docstring and `docs/MCP.md`), so the gate must
  ;; not demand a verb for them. `kb_persist` flushes state that was already
  ;; authorized when it was written; `kb_embed` fills a vector cache.
  (let [path (str (r2-dir "kb-f18") "/cosmos.edn")
        _    (store/save! (edn-store/edn-store path)
                          (granted-cosmos "someone-else" ["read"]))
        ref  (atom (mcp/build-state {:cosmos-path path}))]  ; store-backed, gate ON
    (doseq [tool [["kb_embed" {"limit" 1}] ["kb_persist" {}]]]
      (let [[name args] tool
            {:keys [is-error body]} (tool-call ref name args)]
        (is (false? is-error) (str name " is ungated by design: " (pr-str body)))
        (is (nil? (get-in body [:cause :not-granted]))
            (str name " must not be refused by the grant gate"))))))

;; --- F19/F20: the ANN sync the reader pays, and the piece no search can find ---

(defn- sema-payload
  "The EDN payload of one semantic/hybrid search on `ref`."
  [ref query]
  (edn/read-string (-> (rpc-sema ref {"params" {"name"    "kb_search"
                                                "arguments" {"query" query
                                                             "mode"  "semantic"
                                                             "warm"  true
                                                             "limit" 3}}})
                       :result :content first :text)))

(deftest a-cold-read-says-it-paid-the-ann-sync-and-a-warm-one-says-nothing
  ;; F19-A: the read that BUILDS the graph took the minutes, not the query. The
  ;; flag is present only when it applies (the `:indexing` precedent) — a warm
  ;; read carries NOTHING, which is this adapter's stated choice — and a
  ;; diagnostic must not move a ranking, so the hits are pinned unchanged.
  (let [ref  (sema-state-ref)
        _    (sema-admit ref 90 "alpha piece about enfilades")
        _    (sema-admit ref 91 "beta piece about tumblers")
        cold (sema-payload ref "alpha")
        warm (sema-payload ref "alpha")]
    (is (= :build (get-in cold [:ann-sync :action])) "the cold read BUILT the graph")
    (is (= 2 (get-in cold [:ann-sync :added])) "…over the two members it inserted")
    (is (number? (get-in cold [:ann-sync :ms])))
    (is (not (contains? warm :ann-sync)) "a warm read carries nothing")
    (is (= (mapv :topos (:hits cold)) (mapv :topos (:hits warm)))
        "the diagnostic does not move the ranking")))

(deftest a-changed-vector-value-is-rebuilt-after-a-restart
  ;; F19-B: the reuse test compared against `:vecmap`, which `persist-sidecar!`
  ;; DROPS — so across a restart a vector VALUE changed under an existing topos
  ;; was undetectable and the graph stayed silently stale (the opposite of R1b's
  ;; intent). The digest is the evidence a reboot needs. The member-set case is
  ;; the EXISTING check's, and it still holds: a new topos is `pending`, not a
  ;; rebuild.
  (let [dir  (str (Files/createTempDirectory "kb-ann-digest"
                                             (make-array java.nio.file.attribute.FileAttribute 0)))
        side (str dir "/cosmos.edn.noema.edn")
        ref  (doto (sema-state-ref) (swap! assoc-in [:noema :sidecar-path] side))
        _    (sema-admit ref 92 "alpha piece about enfilades")
        _    (sema-admit ref 93 "beta piece about tumblers")
        _    (sema-payload ref "alpha")            ; warms cache + graph
        _    (rpc-sema ref {"params" {"name" "kb_persist"}})
        env  (edn/read-string (slurp side))
        _    (is (not (contains? (:ann env) :vecmap)) "the sidecar drops the exact copy")
        _    (is (some? (get-in env [:ann :vecmap-digest])) "…and carries the digest")
        ;; the state keys vectors by MODEL first, exactly as the sidecar does
        vs   (get (:vectors env) "fake-model")
        boot (fn [vectors]
               (atom {:cosmos (:cosmos @ref)
                      :noema  {:model "fake-model" :embedder fake-embedder
                               :sidecar-path nil
                               :vectors {"fake-model" vectors} :ann (:ann env)}}))
        ;; 1) unchanged cache: the digest vouches, so the graph is REUSED
        r1   (boot vs)
        _    (sema-payload r1 "alpha")
        ;; 2) one vector's VALUE changed under an existing topos (a re-fill or a
        ;;    model swap does this): the digest no longer matches
        [t0 v0] (first (seq vs))
        changed-v (mapv #(+ 0.5 %) v0)
        r2   (boot (assoc vs t0 changed-v))
        _    (sema-payload r2 "alpha")]
    (is (identical? (:graph (:ann env)) (get-in @r1 [:noema :ann :graph]))
        "an unchanged cache reuses the persisted graph")
    (is (not (identical? (:graph (:ann env)) (get-in @r2 [:noema :ann :graph])))
        "a changed value does NOT reuse it")
    (is (= changed-v (get-in @r2 [:noema :ann :graph :vectors t0]))
        "…it REBUILDS, so the graph holds the NEW value and the stale one is gone")))

(deftest an-unsearchable-admit-says-so-and-a-normal-one-does-not
  ;; F20: a hand-made `:block` with no `block.text` carries no VISIBLE text, so
  ;; no search mode can ever find it; the response that created it says so. A
  ;; warning that is always on carries no signal, so a normal admit is silent.
  (let [ref  (sema-state-ref)
        admit (fn [id piece]
                (edn/read-string (-> (rpc-sema ref {"params" {"name" "kb_admit"
                                                              "arguments" {"piece" piece}}}
                                              id)
                                     :result :content first :text)))
        bare (admit 94 {:kind "block" :payload "block|paragraph|text=zzq bare|"})
        ok   (admit 95 {:kind "block" :payload "block|paragraph|text=visible|"
                        :block {:kind "paragraph" :text "visible"}})]
    (is (= (:topos bare) (get-in bare [:unsearchable :topos])))
    (is (= "block.text" (get-in bare [:unsearchable :field])))
    (is (string? (get-in bare [:unsearchable :reason])))
    (is (string? (get-in bare [:unsearchable :hint])))
    (is (not (contains? ok :unsearchable)) "a readable admit carries nothing")))

;; --- the corpus floor on the surface: a DOUBT, added as a key (F7) -------------

(defn- floored-state-ref
  "A server state whose advertised profile declares `floor` for its pin — the
  bundled leg's shape, with the score scale replaced by a 2-dim stub."
  [floor]
  (let [id  "floored@test"
        cap (cond-> {:id id :name "floored" :runtime :onnxruntime :dim 2
                     :pooling :mean :normalize true :max-tokens 512}
              floor (assoc :no-confident-match-floor floor))
        backend (reify embedding/EmbeddingBackend
                  (models [_] {id cap})
                  (embed [_ _ texts]
                    (mapv (fn [t] [(count (re-seq #"alpha" (str t)))
                                   (count (re-seq #"beta"  (str t)))])
                          texts)))]
    (atom (mcp/build-state {:embedding (embedding/registry [backend] id)}))))

(deftest a-below-floor-query-says-no-confident-match-and-still-returns-its-hits
  ;; F7, RED first: the doubt rides the SAME map (never a new shape), the hits
  ;; are NOT truncated (the flag informs, it does not filter), and the value
  ;; carries the floor, the observed top score and the pin that floor belongs to.
  (let [ref  (floored-state-ref 0.9)
        _    (sema-admit ref 96 "alpha piece about enfilades")
        _    (sema-admit ref 97 "beta piece about tumblers")
        low  (sema-payload ref "zzz nothing here")     ; no term scores -> top 0.0
        high (sema-payload ref "alpha")]               ; cosine 1.0
    (is (= 0.9 (get-in low [:no-confident-match :floor])))
    (is (= 0.0 (get-in low [:no-confident-match :top_score])))
    (is (= "floored@test" (get-in low [:no-confident-match :model])))
    (is (= 2 (count (:hits low))) "the hits are returned, not filtered")
    (is (false? (:degraded low)) "and it is a doubt about a REAL semantic answer")
    (is (not (contains? high :no-confident-match))
        "a query that clears the floor carries NOTHING — always-on flags carry no signal")))

(deftest a-pin-without-a-floor-is-not-judged
  ;; fail-open, the part most likely to be got wrong: no declared floor means NO
  ;; key at all — never a borrowed threshold, never a verdict
  (let [ref (sema-state-ref)                            ; no :embedding registry
        _   (sema-admit ref 98 "alpha piece about enfilades")
        p   (sema-payload ref "zzz nothing here")]
    (is (not (contains? p :no-confident-match)))
    (is (vector? (:hits p)))))

(deftest kb_ask-carries-the-doubt-too
  ;; kb_ask reuses the search path verbatim, so a question answered from a
  ;; doubtful list must carry the doubt as well
  (let [ref  (floored-state-ref 0.9)
        _    (sema-admit ref 99 "alpha piece about enfilades")
        body (edn/read-string (-> (rpc-sema ref {"params" {"name"    "kb_ask"
                                                          "arguments" {"query" "zzz nothing here"
                                                                       "mode"  "semantic" "warm" true
                                                                       "limit" 3}}}
                                            100)
                                  :result :content first :text))]
    (is (= 0.9 (get-in body [:no-confident-match :floor])))
    (is (number? (get-in body [:no-confident-match :top_score])))
    (is (pos? (count (:hits body))))))

(deftest stdin-loop-terminates-at-eof
  ;; The server's stdio loop must END when its client closes stdin. The
  ;; shipped loop had `(recur)` outside the read, so EOF re-read a closed
  ;; stream forever: orphaned JVMs at full CPU (qitem-20261018113120).
  ;; A notification answers nil and must NOT terminate the loop.
  (let [lines (atom ["initialize" "notifications/initialized" "tools/list"])
        seen  (atom [])
        f     (future
                (mcp/stdin-loop
                 #(let [v (first @lines)]
                    (swap! lines rest)
                    v)
                 (fn [line] (when-not (= "notifications/initialized" line)
                              (str "resp:" line)))
                 #(swap! seen conj %)))
        r     (deref f 2000 ::timeout)]
    (when (= ::timeout r)
      (future-cancel f))
    (is (not= ::timeout r)
        "stdin-loop must return at EOF instead of spinning")
    (is (= ["resp:initialize" "resp:tools/list"] @seen)
        "every answered line is emitted in order; notifications are not")))

;; --- probe-F25: a vector tier the server REFUSES is reported, not trusted --------
(deftest a-tier-that-refuses-is-recorded-at-boot-and-never-counted-as-coverage
  ;; The WHOLE chain on real bytes: a tier on disk whose segment does not back its
  ;; manifest, booted with :vector-root pointing at it. An earlier version of this
  ;; test injected [:noema :tier-error] by hand, which pinned only the REPORTING half
  ;; and would still have passed with the boot recording deleted — the "check that
  ;; cannot go red" class this repo keeps recording, so it is replaced rather than kept.
  (let [root (str (r2-dir "kb-p25-root") "/vectors")
        dir  (str (r2-dir "kb-p25-store") "/cosmos.edn")
        [kosmos t1 t2] (r2-cosmos)
        _     (store/save! (edn-store/edn-store dir) kosmos)
        ;; the model id the server will key the tier by, so the fixture and the boot agree
        model (get-in (mcp/build-state {:cosmos-path dir :vector-root root}) [:noema :model])
        _     (vs/persist-vectors! root model
                                   {t1 (vec (repeat 384 0.5))
                                    t2 (vec (repeat 384 0.25))}
                                   384)
        seg   (->> (.listFiles (File. (vs/segments-dir root model)))
                   (filter #(.endsWith (.getName ^File %) ".vbin"))
                   first)
        _     (with-open [raf (java.io.RandomAccessFile. seg "rw")]
                (.setLength raf (- (.length raf) (* 384 8))))   ; one slot of bytes gone
        stats (:body (tool-call (atom (mcp/build-state {:cosmos-path dir :vector-root root}))
                                "kb_stats" {}))]
    (is (= :malformed (get-in stats [:vector-tier :status]))
        "the boot RECORDED the refusal — nothing else can make this assertion true")
    (is (contains? #{:short :shifted-offsets} (-> stats :vector-tier :segments first :reason))
        "and the cause names the shape, so an operator knows what to delete")
    (is (true? (:indexing stats)) "coverage is not final")
    (is (zero? (:vectors-covered stats)) "nothing from an untrusted tier is counted as served")))

(deftest a-healthy-tier-reports-ok
  (let [ref   (atom (mcp/build-state {}))
        stats (:body (tool-call ref "kb_stats" {}))]
    (is (= :ok (get-in stats [:vector-tier :status])))
    (is (not (contains? stats :indexing)))))

;; --- the admission order in METADATA mode, decided by the MODE -------------------
(deftest metadata-mode-refuses-an-admission-ordered-page-loudly
  ;; WHY the mode and not the value: `empty-cosmos` seeds `:admitted {}` and
  ;; `normalize-cosmos` defaults it, so EVERY window materialized from the spine
  ;; carries the key while holding no timestamps at all. A value-based refusal was
  ;; therefore unreachable on the shipped path (measured by cli-extraction: both rows
  ;; came back :unknown, exit 0) — a check that could not go red. This test drives a
  ;; REAL metadata session, so it fails if the refusal stops being reachable.
  (let [pa   {:kind :block :payload "a" :demiourgos {:name "ada"}}
        a    (d/topos-of nil pa)
        seed (-> c/empty-cosmos
                 (c/admit a pa)
                 (c/mark-admitted "2026-10-18T12:00:00.000Z" [a]))
        path (metadata-corpus seed)
        s    (metadata-session path)
        r    (tool-call s "kb_page" {"order" "admitted"})]
    (is (true? (:is-error r)) "an admission order this mode cannot serve is a REFUSAL")
    (is (contains? (:cause (:body r)) :admitted-unavailable))
    (is (= "admitted" (get-in (:body r) [:cause :admitted-unavailable :order])))
    (testing "and the default order still answers, with the honest :unknown per row"
      (let [ok (tool-call s "kb_page" {"n" 10})]
        (is (false? (:is-error ok)) (pr-str (:body ok)))
        (is (= :unknown (:admitted-at (first (:body ok))))
            "the spine carries no timestamps and the row says so")))))

;; --- the measured trap, pinned end to end (qitem-20261018132409) ------------------
(deftest a-payload-less-block-is-refused-and-no-topos-exists-for-either-text
  (let [ref (atom (mcp/build-state {}))
        r1  (tool-call ref "kb_admit" {"piece" {"kind" "block" "text" "alpha zippered lists"}})]
    (is (true? (:is-error r1)) "the FIRST admission is refused, not accepted-and-warned")
    (is (contains? (:cause (:body r1)) :empty-identity))
    (is (zero? (count (:hyle (:cosmos @ref)))) "nothing landed")
    (let [r2 (tool-call ref "kb_admit" {"piece" {"kind" "block" "text" "beta tumblers"}})]
      (is (true? (:is-error r2)))
      (is (contains? (:cause (:body r2)) :empty-identity)
          "the second is refused for the SAME reason — a collision is no longer the symptom")
      (is (zero? (count (:hyle (:cosmos @ref)))) "and the universe still holds nothing"))))

;; --- bounded numeric arguments: ONE validator, typed refusals, nothing escapes ------

(deftest a-malformed-numeric-argument-is-a-typed-refusal-not-a-throw
  ;; Measured 2026-10-19: kb_page {"n":"abc"} raised ClassCastException out of the
  ;; handler (bounded-arguments did (min (or % 20) 200) on a string), and
  ;; {"n":-5}/{"n":2.5} were accepted as an EMPTY page -- probe-F10's class.
  (let [ref (atom (mcp/build-state {}))]
    (testing "kb_page n: a non-numeric string is REFUSED, not thrown"
      (let [{:keys [is-error body]} (tool-call ref "kb_page" {"n" "abc"})]
        (is (true? is-error))
        (is (= "abc" (get-in body [:cause :bad-n])) (pr-str body))))
    (testing "a negative, zero and fractional page size are refused, not answered empty"
      (doseq [n [-5 0 2.5]]
        (let [{:keys [is-error body]} (tool-call ref "kb_page" {"n" n})]
          (is (true? is-error) (str "n=" n " must be refused"))
          (is (= n (get-in body [:cause :bad-n])) (str "n=" n " -> " (pr-str body))))))
    (testing "a numeric STRING is still accepted (JSON transports differ) and bounded"
      (is (false? (:is-error (tool-call ref "kb_page" {"n" "5"})))))
    (testing "the same validator serves the other bounded numerics"
      (is (= "abc" (get-in (:body (tool-call ref "kb_ask" {"query" "x" "limit" "abc"}))
                           [:cause :bad-limit]))
          "an ask limit")
      (is (= "abc" (get-in (:body (tool-call ref "kb_syntagma_render"
                                             {"topos" "00" "depth" "abc"}))
                           [:cause :bad-depth]))
          "a render depth"))))

(deftest an-exception-inside-a-tool-handler-cannot-leave-handle-line
  ;; The property, not the instance: whatever a handler does, the line handler
  ;; ANSWERS. A malformed argument must never end a stdio session.
  (let [ref  (atom (mcp/build-state {}))
        line (json/generate-string {:jsonrpc "2.0" :id 7 :method "tools/call"
                                    :params {:name "kb_page" :arguments {}}})]
    (with-redefs-fn {#'mcp/call-tool (fn [& _] (throw (RuntimeException. "boom")))}
      #(let [resp (mcp/handle-line ref line)]
         (is (string? resp) "handle-line produced a reply instead of raising")
         (let [m (json/parse-string resp true)]
           (is (or (contains? m :error) (true? (get-in m [:result :isError])))
               (str "and the reply reports a failure: " resp)))))))

;; --- a retired verb is not a typo (contract item 4) -------------------------------

(deftest a-retired-verb-names-its-replacement-and-a-typo-does-not
  ;; Measured 2026-10-19 at 956e67c: kb_span -- retired when kb_transclude took the
  ;; extent verbs (d7e7b18) -- answered "unknown tool: kb_span", byte-identical to a
  ;; nonsense name, so a client written against the old surface learned nothing.
  (let [ref (atom (mcp/build-state {}))]
    (testing "a RETIRED verb answers with the verb to use instead"
      (let [{:keys [is-error body]} (tool-call ref "kb_span" {})]
        (is (true? is-error))
        (is (= "kb_span" (get-in body [:cause :retired-tool :name])))
        (is (= "kb_transclude" (get-in body [:cause :retired-tool :replaced-by]))
            "the caller is told the route forward, not just that it failed")))
    (testing "a genuinely UNKNOWN name keeps the plain unknown-tool answer"
      (let [resp (rpc-on ref {"jsonrpc" "2.0" "id" 901 "method" "tools/call"
                              "params" {"name" "kb_nonesuch" "arguments" {}}})]
        (is (true? (-> resp :result :isError)))
        (is (= "unknown tool: kb_nonesuch" (-> resp :result :content first :text)))))))

;; --- kb_embed's limit: the typed refusal must SURVIVE the reply --------------------

(deftest a-typed-embed-refusal-survives-the-reply
  ;; Measured 2026-10-25 at 26bee65: kb_embed {"limit":0} answered
  ;; {:status :error, :cause "limit must be a positive integer"} — a STRING where
  ;; every sibling answers {:bad-limit v} — because call-embed-tool's own catch
  ;; formatted the ex-info MESSAGE and dropped the typed cause in ex-data.
  ;;
  ;; WHY the resolve-embedder redefinition and not KB_EMBED_ONNX=0: `limit` is
  ;; validated BEFORE the embedder is used, so this test is about an ARGUMENT
  ;; VALIDATOR and must not depend on an embedding setting. The redefinition only
  ;; takes the non-`:error` branch; a test that needed a backend configured to
  ;; check argument typing would be testing two things and would break the day the
  ;; embedder is unavailable. (The out-of-process repro DOES need KB_EMBED_ONNX=0,
  ;; because it has to build a whole state-ref — do not copy that form into a unit
  ;; test.)
  (let [ref (atom (mcp/build-state {}))]
    (with-redefs-fn {#'mcp/resolve-embedder (fn [_ _] {})}
      #(doseq [v [0 -1 "abc"]]
         (testing (str "limit=" (pr-str v))
           (let [{:keys [is-error body]} (tool-call ref "kb_embed" {"limit" v})]
             (is (true? is-error))
             (is (= {:bad-limit v} (:cause body))
                 (str "typed cause, not a string: " (pr-str body)))))))))

;; --- kb_stats names what the coverage is per: session model AND tier root ----------

(deftest stats-name-the-session-model-and-the-tier-root
  ;; Measured 2026-10-25 (two HOMEs, one store, one command): covered 0 vs 13212 with
  ;; :vector-tier :ok in BOTH, because coverage is per SESSION MODEL and per TIER ROOT
  ;; and the reply named neither. "covered 0" therefore read as an empty store.
  (let [tmp   (System/getProperty "java.io.tmpdir")
        root-a (str tmp "/kb-tier-a-" (System/nanoTime))
        root-b (str tmp "/kb-tier-b-" (System/nanoTime))
        stats (fn [opts]
                (:body (tool-call (atom (mcp/build-state opts)) "kb_stats" {})))
        a (stats {:vector-root root-a})
        b (stats {:vector-root root-b})
        m (stats {})]
    (testing "each boot NAMES the root it actually opened"
      (is (= root-a (:vectors-tier-root a)))
      (is (= root-b (:vectors-tier-root b)))
      (is (= :memory (:vectors-tier-root m)) "no root configured = the memory tier"))
    (testing "and the session model the counts are computed against"
      (is (string? (:vectors-model a)) (pr-str (:vectors-model a)))
      (is (= (:vectors-model a) (:vectors-model b)))
      (is (map? (:models a))
          ":models is still the advertised registry — a DIFFERENT thing from the session model"))
    (testing "the counts are unchanged by naming them"
      (is (= (:vectors-covered a) (:vectors-covered b)))
      (is (= (:vectors-total a) (:vectors-total b)))
      (is (= (:vector-tier a) {:status :ok}) "the tier's own status is untouched"))))

;; --- the session model IS the advertised pin, for ANY runtime ---------------------

(def ^:private ollama-pin
  "bge-m3@f0761313d1271068b0ca8b61301459767aee0e95e2f21d3c1dd9789ef079336b")

(deftest an-ollama-default-keys-the-cache-by-its-advertised-pin
  ;; Measured 2026-10-25 by the GPU row's finder: with an Ollama default the session
  ;; model was `bge-m3@unpinned` while the registry advertised `bge-m3@f0761313…`,
  ;; so 200 vectors sat under a key no pinned request can match — a semantic call
  ;; naming the pin looked under the pin, found nothing, and re-embedded.
  (let [reg {:models  {ollama-pin {:backend    nil
                                   :capability {:id ollama-pin :runtime :ollama
                                                :model "bge-m3"}}}
             :default ollama-pin}
        ref (atom (mcp/build-state {:embedding reg}))]
    (testing "the session model IS the pin, not the inert @unpinned key"
      (is (= ollama-pin (get-in @ref [:noema :model])))
      (is (embedding/pinned? (get-in @ref [:noema :model]))
          "a cache key that cannot match a pin is the defect"))
    (testing "and the reply names that same key, so the counts are attributable"
      (is (= ollama-pin (:vectors-model (:body (tool-call ref "kb_stats" {}))))))
    (testing "a request NAMING the pin resolves to the same cache key the fill uses"
      (is (= (get-in @ref [:noema :model])
             (get-in (embedding/negotiate reg ollama-pin) [:result :id]))))))

;; --- kb_embed reports the address it wrote to --------------------------------------

(deftest kb-embed-reports-the-cache-key-it-filled-under
  ;; The write's own response must name the key the vectors landed under, so an
  ;; operator can confirm from the WRITE that the fill is addressable by the pin
  ;; they intend to query with. Measured 2026-10-25: a fill under
  ;; `bge-m3@unpinned` while the registry advertised `bge-m3@f0761313…` was
  ;; invisible in the response, and the only honest way to know was to boot a
  ;; copy and read :noema :model.
  (let [reg  {:models  {ollama-pin {:backend    nil
                                    :capability {:id ollama-pin :runtime :ollama
                                                 :model "bge-m3"}}}
              :default ollama-pin}
        ref  (atom (mcp/build-state {:embedding reg}))
        body (:body (tool-call ref "kb_embed" {}))]
    (testing "the response NAMES the key the fill is filed under"
      (is (= ollama-pin (:vectors-model body)) (pr-str body))
      (is (= (get-in @ref [:noema :model]) (:vectors-model body))
          "the key it actually wrote under, not the advertised default"))
    (testing "and the tier root, so it reads like kb_stats"
      (is (= :memory (:vectors-tier-root body))))
    (testing "the six existing keys keep their names and meaning"
      (is (every? #(contains? body %)
                  [:filled :covered :remaining :skipped :skipped-count :embeddable])))))

(deftest kb-embed-names-the-sidecar-so-remaining-zero-is-attributable
  ;; Measured 2026-12-20 on a cold store copy: shared vector tier already had
  ;; `covered 98 / remaining 0` while the noema sidecar was absent, so the
  ;; count read as "warm" even though search was vector-index-unbuilt. The
  ;; report now names the sidecar path and whether it exists.
  (let [f       (File/createTempFile "kb-sidecar-report" ".edn")
        _       (spit f (pr-str c/empty-cosmos))
        path    (.getPath f)
        sidecar (str path ".noema.edn")
        reg     {:models  {ollama-pin {:backend    nil
                                       :capability {:id ollama-pin :runtime :ollama
                                                    :model "bge-m3"}}}
                 :default ollama-pin}
        embed   (fn []
                  (:body (tool-call
                          (atom (mcp/build-state {:cosmos-path path
                                                  :verify false
                                                  :embedding reg}))
                          "kb_embed" {})))
        before  (embed)]
    (testing "the report names the sidecar path beside the cosmos"
      (is (= sidecar (:sidecar-path before)) (pr-str before))
      (is (false? (:sidecar-present before)) "no sidecar file yet")
      (is (contains? before :embeddable) "counts stay explicit"))
    (edn-store/save-sidecar! sidecar {:vectors {} :ann nil})
    (testing "presence follows the sidecar file, not the shared tier"
      (is (true? (:sidecar-present (embed)))))))

;; --- :vectors-truncated must not read as CLEAN when nothing was assessed ----------

(deftest stats-never-call-truncation-clean-when-nothing-was-assessed
  ;; Measured 2026-10-25 on the user-cosmos (22,422 embeddable pieces):
  ;;   cold root   -> covered 0, assessed 0, truncated 0
  ;;   warm root   -> covered 4, assessed 0, truncated 0
  ;; The rule ("assessed below covered means UNKNOWN, never clean") is documented
  ;; and NOT enforced: the payload printed 0 in every run, and 0 < 0 is false, so
  ;; the rule was vacuous exactly when coverage was zero. The field named for the
  ;; question answered it wrongly.
  (let [pieces (mapv (fn [i] {:kind :payload :payload (str "text number " i)
                              :demiourgos {:name "g"}}) (range 4))
        topos  (mapv #(d/topos-of {} %) pieces)
        k      (reduce (fn [ko [t p]] (c/admit ko t p)) c/empty-cosmos (map vector topos pieces))
        f      (File/createTempFile "kb-trunc" ".edn")
        _      (spit f (pr-str k))
        ref    (atom (mcp/build-state {:cosmos-path (.getPath f) :verify false}))
        model  (get-in @ref [:noema :model])
        stats  (fn [] (:body (tool-call ref "kb_stats" {})))]
    (testing "(i) nothing READ at all: covered 0 of 4 embeddable"
      (let [b (stats)]
        (is (zero? (:vectors-covered b)))
        (is (= 4 (:vectors-embeddable b)))
        (is (not (contains? b :vectors-truncated))
            "a printed 0 reads as CLEAN over a zero denominator")
        (is (true? (:vectors-truncation-unknown b)) "the payload says the verdict is unknown")))
    (testing "(ii) four covered and NONE assessed — the same gap one case over"
      (swap! ref assoc-in [:noema :vectors model]
             (zipmap topos (repeat [1.0 0.0 0.0 0.0])))
      (let [b (stats)]
        (is (= 4 (:vectors-covered b)))
        (is (zero? (:vectors-assessed b)))
        (is (not (contains? b :vectors-truncated)))
        (is (true? (:vectors-truncation-unknown b)))))
    (testing "(iii) PARTIAL: four covered, TWO assessed of which one is truncated"
      ;; the case the review caught: a count over the assessed SUBSET is a real
      ;; measurement and a LOWER BOUND, so it stays in the payload WITH the marker.
      ;; Withholding it would delete a measured 22 as a side effect of fixing a
      ;; fabricated 0.
      (swap! ref assoc-in [:noema :truncation model]
             {:assessed  (set (take 2 topos))
              :truncated {(first topos) {:tokens 512}}})
      (let [b (stats)]
        (is (= 1 (:vectors-truncated b)) "the measured count is NOT withheld")
        (is (true? (:vectors-truncation-unknown b))
            "the marker rides WITH the number: it is a lower bound, not a total")))

    (testing "and an EMPTY cosmos stays honest — nothing to truncate"
      (let [f2 (File/createTempFile "kb-trunc-empty" ".edn")
            _  (spit f2 (pr-str c/empty-cosmos))
            r2 (atom (mcp/build-state {:cosmos-path (.getPath f2) :verify false}))
            b2 (:body (tool-call r2 "kb_stats" {}))]
        (is (zero? (:vectors-embeddable b2)))
        (is (contains? b2 :vectors-truncated) "no denominator, no doubt")
        (is (not (contains? b2 :vectors-truncation-unknown))
            "the marker is PRESENT ONLY WHEN TRUE — absence is how a client reads known")))))

(deftest stats-say-whether-the-tier-root-is-actually-there
  ;; probe-F28, measured 2026-10-25: a root that DOES NOT EXIST answered
  ;; `:vector-tier {:status :ok}` with coverage 0 — because file-tier constructs on
  ;; any path, read-vectors returns {} for a missing directory, and :tier-error
  ;; only records a THROWN operation. `:vectors-tier-root` lets a LOCAL consumer
  ;; stat the path; a remote client cannot stat the server's filesystem, so the
  ;; payload says it. ADDITIVE: the status word is untouched, because turning :ok
  ;; into :absent/:unavailable is the open §7 item 18 ruling.
  (let [missing (str "/tmp/kb-absent-" (System/nanoTime))
        st      (fn [opts] (:body (tool-call (atom (mcp/build-state opts)) "kb_stats" {})))]
    (testing "an absent root says so, and STILL says :ok"
      (let [b (st {:vector-root missing})]
        (is (= missing (:vectors-tier-root b)))
        (is (false? (:vectors-tier-present b)) "the client cannot stat the server's disk")
        (is (= :ok (get-in b [:vector-tier :status]))
            "ADDITIVE on purpose — item 18 decides whether a cold root is a status")))
    (testing "an existing root says so"
      (is (true? (:vectors-tier-present (st {:vector-root (System/getProperty "java.io.tmpdir")})))))
    (testing "the memory tier is present by definition, and names no path"
      (let [b (st {})]
        (is (= :memory (:vectors-tier-root b)))
        (is (true? (:vectors-tier-present b)))))))

(deftest the-memory-spelling-means-memory-not-a-directory-called-memory
  ;; `KB_VECTOR_STORE=memory` is the documented explicit in-memory form and
  ;; vectier/from-env honours it, but a caller passing the RESOLVED root
  ;; (`default-root` returns the string "memory") built a FILE tier rooted at a
  ;; literal path "memory". The new :vectors-tier-present field found it: a memory
  ;; tier reported present false, i.e. the FIELD was lying about the storage.
  ;;
  ;; The cosmos is NON-EMPTY on purpose: a memory tier over an empty universe is
  ;; honestly clean (nothing to truncate), while over one with payloads it has
  ;; assessed NOTHING and must read unknown — "clean" is the tempting misreading.
  (let [pieces (mapv (fn [i] {:kind :payload :payload (str "mem text " i)
                              :demiourgos {:name "g"}}) (range 2))
        topos  (mapv #(d/topos-of {} %) pieces)
        k      (reduce (fn [ko [t pp]] (c/admit ko t pp)) c/empty-cosmos (map vector topos pieces))
        f      (File/createTempFile "kb-mem" ".edn")
        _      (spit f (pr-str k))
        st     (fn [opts] (:body (tool-call (atom (mcp/build-state opts)) "kb_stats" {})))]
    (doseq [spelling ["memory" "MEMORY" "Memory"]]
      (let [b (st {:cosmos-path (.getPath f) :vector-root spelling})]
        (is (= :memory (:vectors-tier-root b)) (str "spelling " spelling))
        (is (true? (:vectors-tier-present b))
            (str spelling " is the memory tier — present by definition, not a missing dir"))
        (is (pos? (:vectors-embeddable b)) "there IS something to judge")
        (is (not (contains? b :vectors-truncated)))
        (is (true? (:vectors-truncation-unknown b))
            "a memory tier has assessed nothing — unknown, never clean")))))

;; --- a poison payload ALONE in its chunk must not abort the fill --------------------

(def ^:private poison-text "a payload the transport refuses as too large")
(def ^:private poison-413
  "The OTHER payload-specific refusal: typed nothing, so `unembeddable-error?`
  does not classify it. Measured 2026-10-26 on the user-cosmos: one such piece
  out of 39,303 left covered at total-1 with skipped 0, retried by every fill,
  and its throw aborted the semantic leg."
  (fn [texts]
    (mapv (fn [t]
            (if (= t poison-text)
              (throw (ex-info "input (4096 tokens) is too large to process" {:status 413}))
              [1.0 0.0]))
          texts)))

(deftest a-poison-piece-alone-in-a-chunk-is-a-recorded-skip-not-an-abort
  ;; With ONE poison piece as the ONLY missing piece, batch = [it]: there is no
  ;; sibling success to prove the backend alive, so the rethrow fired on every
  ;; call and coverage could never converge. The fix PROBES liveness with a fixed
  ;; sentinel text instead of inferring it from siblings.
  (let [ref (sema-state-ref poison-413)
        t   (sema-admit ref 900 poison-text)]
    (let [body (embed-call ref nil)]
      (is (= :ok (:status body)) (pr-str body))
      (is (= 1 (:skipped-count body)) "the poison piece is RECORDED, not retried forever")
      (is (zero? (:remaining body)) "coverage CONVERGED")
      (is (= :embed-failed (get-in @ref [:noema :skipped t]))
          "the reason is the transport's (:embed-failed when it typed none)"))
    (testing "(c) the sentinel is an INSTRUMENT, never a piece — it leaves no trace"
      (is (not-any? #(clojure.string/includes? (str %) "liveness")
                    (concat (keys (:hyle (:cosmos @ref)))
                            (keys (get-in @ref [:noema :skipped]))
                            (keys (get-in @ref [:noema :vectors "fake-model"]))))))
    (testing "and a SECOND call converges instead of re-embedding forever"
      (let [again (embed-call ref nil)]
        (is (zero? (:filled again)))
        (is (zero? (:remaining again)))
        (is (= 1 (:skipped-count again)))))))

(deftest a-semantic-ask-over-a-poisoned-fill-answers-instead-of-aborting
  ;; the consequence the corpus seat measured: the fill's throw aborted the
  ;; semantic leg, so essays came back EMPTY and were grounded lexically. With the
  ;; poison recorded as a skip, the leg answers over the rest and SAYS how many it
  ;; could not cover.
  (let [ref (sema-state-ref poison-413)]
    (sema-admit ref 901 poison-text)
    (sema-admit ref 902 "enfilades and tumblers are the structure of the docuverse")
    (embed-call ref nil)
    (let [body (-> (rpc-sema ref {"params" {"name" "kb_ask"
                                            "arguments" {"query" "enfilades tumblers"
                                                         "mode" "semantic"}}})
                   :result :content first :text edn/read-string)]
      (is (not= :error (:status body)) (pr-str body))
      (is (pos? (count (:hits body))) "hits come from the pieces that DID embed")
      (is (= 1 (get-in body [:indexing :skipped]))
          "and the skip is REPORTED on the answer, not hidden in state"))))
