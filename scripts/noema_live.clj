(ns noema-live
  "LIVE counterpart of the fake-embedder semantic tests in mcp_test.clj:
   the exact same RPC paths (kb_admit -> kb_search lexical/semantic/hybrid ->
   kb_similar -> sidecar cache) exercised against a REAL Ollama at
   $KB_OLLAMA_URL (default http://localhost:11434) with model
   $KB_EMBED_MODEL (default nomic-embed-text). Noema (νόημα): the thought
   behind the text — here computed by an actual model, not a stub.

   WHAT IT CHECKS, and the shape each mode answers in (brought up to the
   current contracts 2026-10-25; the earlier version predated four of them):
     lexical   a BARE VECTOR of hits; a keyword AND query, because the leg is a
               term-AND engine by ruling and a natural-language question
               matches nothing by design
     semantic  {:hits …} with honesty flags (:degraded/:cause); scores in [0,1]
     hybrid    {:hits …} where each hit names its :legs and every NAMED leg has
               a numeric component score — the non-contributing leg is nil
     fusion    a keyword hybrid query, where BOTH legs have candidates and the
               fused domain is their INTERSECTION, so every fused hit carries
               both component scores
     similar   {:neighbors [{:topos :score} …]}; self dropped, links untouched
     sidecar   FORMAT 2 (memory tier) holds [:vectors model] = the admitted
               topoi; FORMAT 3 (durable tier) legitimately does not, carrying
               :ann/:zetesis instead — vectors live in the tier
   LEXICAL IS IN SCOPE (decided 2026-10-25): the pieces are `:payload` strings,
   so `zetesis/piece-text` reads them. TWO DIFFERENT WAYS A SEARCH ANSWERS ZERO
   are pinned apart, because conflating them puts a wrong mechanism in the
   record: (1) an AND query whose terms no single piece contains — the policy
   working; (2) a piece admitted with an envelope and no visible text — it
   exists, its topos resolves, the admit reply says `:unsearchable`, and no
   search mode can find it (F20).

   Run (scripts/ is NOT on the classpath):
     clojure -M -e \"(load-file \\\"scripts/noema_live.clj\\\") ((resolve 'noema-live/-main))\""
  (:require [cheshire.core :as json]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [knowledgebase.cosmos :as c]
            [knowledgebase.mcp :as mcp]
            [knowledgebase.store.edn :as edn-store]
            [knowledgebase.transport.noema-client :as nc]))

;; --- Harness (e2e_demo conventions) ---------------------------------------------

(def ^:private ^:dynamic *results* (atom []))

(defn- check! [label ok? & detail]
  (swap! *results* conj [label (boolean ok?)])
  (println (str "  [" (if ok? "OK" "FAIL") "] " label))
  (when-not ok?
    (println (str "      -> " (apply str detail))))
  ok?)

(defn- section [t] (println (str "\n== " t " ==")))

(def ^:private scratch-dir "target/noema-live")
(def ^:private scratch-sidecar
  (edn-store/sidecar-path (str scratch-dir "/cosmos.edn")))

(def ^:private embed-count (atom 0))

(defn- counting-embedder
  "Wraps the real Ollama client, counting every text sent to the edge."
  [texts]
  (let [vecs (nc/embed texts {})]
    (swap! embed-count + (count texts))
    vecs))

(defn- rpc
  "One MCP tools/call over handle-line, mirroring mcp_test's rpc-sema."
  [ref name arguments id]
  (json/parse-string
    (mcp/handle-line ref
                     (json/generate-string
                       {"jsonrpc" "2.0" "id" id
                        "method"  "tools/call"
                        "params"  {"name" name "arguments" arguments}}))
    true))

(defn- result-text [res] (-> res :result :content first :text))
(defn- parse-result [res] (edn/read-string (result-text res)))

(defn- ok?
  "A HEALTHY tools/call omits :isError entirely, so `(false? (:isError res))`
  is FALSE exactly when the call succeeded (the harness's oldest bug, fixed
  2026-10-25). Truthiness is the contract, not the literal value."
  [res]
  (not (true? (:isError res))))

(defn- hits-of
  "The ranked hits of a reply, ONE SHAPE PER MODE (ruling 2026-10-16): lexical
  is a bare vector; semantic/hybrid are `{:hits …}` maps carrying the honesty
  flags; `kb_similar` is `{:neighbors [{:topos :score} …]}`. A map's count is
  its KEY count, so reading a wrapped reply as a hit vector passes a
  non-empty check vacuously — which is exactly how this harness drifted."
  [payload]
  (cond
    (vector? payload) payload
    (map? payload)    (vec (or (:hits payload) (:neighbors payload) []))
    :else             []))

;; --- The three pieces of the docuverse drama ------------------------------------

(def ^:private tumbler-text
  "The tumbler addresses every document in the docuverse through hierarchical coordinates.")
(def ^:private syndesmoi-text
  "Syndesmoi tie bidirectional links between pieces across the docuverse.")
(def ^:private cooking-text
  "Knead flour, water and yeast into a soft dough, then let it rise for two hours.")

(defn- probe!
  "PROBE: one honest embedding attempt before anything else. Without a live
   Ollama there is no story to tell — remediate and retry."
  []
  (println "\nKnowledgeBase noema LIVE smoke (real Ollama)")
  (println "============================================")
  (println (str "model: " (nc/default-model) "  url: " (nc/default-url)))
  (try
    (let [probe-vec (first (nc/embed ["noema live probe"] {}))]
      (println (str "probe embedding ok (" (count probe-vec) " dims)\n")))
    (catch Exception e
      (println (str "\n[FATAL] cannot reach ollama — noema stays hidden: "
                    (.getMessage ^Exception e)))
      (println "remediation:")
      (println "    curl -s http://localhost:11434/api/tags")
      (println "    sudo docker exec -it $(sudo docker ps -qf name=ollama) ollama pull nomic-embed-text")
      (System/exit 1))))

(defn- cold-start!
  "Each run starts COLD: delete any pre-existing sidecar so the vector cache
   is refilled from the live model, not yesterday's."
  []
  (io/make-parents (io/file scratch-sidecar))
  (io/delete-file (io/file scratch-sidecar) true))

(defn- sema-state-ref
  "The server state, exactly like mcp_test's sema-state-ref but with the
   real embedder and the real model id under :noema."
  []
  (atom {:cosmos c/empty-cosmos
         :noema  {:model         (nc/default-model)
                  :url           (nc/default-url)
                  :embedder      counting-embedder
                  :sidecar-path  scratch-sidecar
                  :vectors       {}}}))

(defn- admit-three!
  "Admits the three pieces through the real kb_admit write path; returns
   their topoi."
  [ref]
  (let [id (atom 10)
        admit (fn [payload]
                (let [res (rpc ref "kb_admit" {"piece" {:kind :payload :payload payload}}
                               (swap! id inc))]
                  (when (:isError res)
                    (throw (ex-info "kb_admit failed" {:text (result-text res)})))
                  (:topos (parse-result res))))]
    [(admit tumbler-text) (admit syndesmoi-text) (admit cooking-text)]))

(defn- search-semantic-section! [ref query tumbler]
  (section "semantic search")
  (let [res (rpc ref "kb_search" {"query" query "mode" "semantic"} 20)]
    (when (check! "no isError" (ok? res) (pr-str (:result res)))
      (let [payload (parse-result res)
            hits    (hits-of payload)]
        (check! "not degraded (embeddings reachable)" (not (:degraded payload))
                "degraded " (pr-str (:degraded payload)) " cause " (pr-str (:cause payload)))
        (check! "hits non-empty" (pos? (count hits)) "got " (pr-str payload))
        (check! "the tumbler piece ranks FIRST"
                (= tumbler (:topos (first hits)))
                "top was " (pr-str (:topos (first hits))))
        (check! "every score is a number in [0,1]"
                (and (every? #(number? (:score %)) hits)
                     (every? #(<= 0.0 (:score %) 1.0) hits))
                "scores " (pr-str (mapv :score hits)))
        (check! "top-1 carries its text/snippet"
                (boolean (or (:text (first hits)) (:snippet (first hits)))))
        (println "  ranked order:")
        (doseq [[i hit] (map-indexed vector hits)]
          (println (format "    %d. %.4f %s" i (:score hit) (:topos hit))))))))

(defn- search-lexical-section! [ref tumbler]
  ;; LEXICAL IS IN SCOPE (decided 2026-10-25): the three pieces are `:payload`
  ;; strings, so `zetesis/piece-text` reads them and an AND query of words all
  ;; TUMBLER's text contains hits. A natural-language question cannot (the leg
  ;; is a term-AND engine by ruling), which is why this section asks a keyword
  ;; query and not the semantic section's question.
  (section "lexical search")
  (let [res (rpc ref "kb_search" {"query" "tumbler docuverse addresses" "mode" "lexical"} 24)]
    (when (check! "no isError" (ok? res) (pr-str (:result res)))
      (let [hits (hits-of (parse-result res))]
        (check! "a keyword AND query finds the tumbler piece"
                (= tumbler (:topos (first hits)))
                "hits " (pr-str (mapv :topos hits)))
        (check! "lexical hits are a BARE VECTOR (one shape per mode)"
                (vector? (parse-result res)))
        ;; THE AND BOUNDARY, pinned separately from F20 below: three terms no
        ;; single piece contains answer ZERO hits, and that is the POLICY
        ;; working, not a gap. Measured case (integrator, 2026-10-25): the
        ;; second piece says "Syndesmoi", so "syndesmos" matches no piece at
        ;; all; a 0 here must never be read as "the corpus lacks the text".
        (check! "a three-term AND query no piece satisfies answers NO hits (policy, not absence)"
                (let [r (rpc ref "kb_search" {"query" "docuverse tumbler syndesmos"
                                              "mode" "lexical"} 26)]
                  (and (ok? r) (empty? (hits-of (parse-result r)))))
                "query docuverse tumbler syndesmos")))))

(defn- unsearchable-section! [ref]
  ;; F20, the OTHER reason for zero hits — a piece that EXISTS and that no
  ;; search mode can find, because the envelope is not content. The two zeros
  ;; above and here are DIFFERENT mechanisms; a harness that cannot tell them
  ;; apart lets a real observation acquire the wrong explanation.
  (section "unsearchable piece (F20): it exists, and no search mode can find it")
  (let [token "zzqenvelopeword"
        res   (rpc ref "kb_admit" {"piece" {:kind    :block
                                            :payload (str "block|paragraph|text=" token)}} 27)]
    (when (check! "the admit succeeds — a payload gives the piece identity" (ok? res)
                  (pr-str (:result res)))
      (let [body (parse-result res)
            t    (:topos body)]
        (check! "the admit reply WARNS :unsearchable" (contains? body :unsearchable)
                "reply " (pr-str body))
        (check! "its topos RESOLVES (the piece exists, it is merely unfindable)"
                (let [r (rpc ref "kb_hyle_get" {"topos" t} 28)]
                  (and (ok? r)
                       ;; kb_hyle_get answers a WRAPPER {:piece … :admitted-at …};
                       ;; the piece itself carries no :topos, so identify it by
                       ;; the payload that minted its address.
                       (= (:payload (:piece body))
                          (:payload (:piece (parse-result r))))))
                "topos " (pr-str t))
        (check! "a query for the envelope's own token finds NOTHING (the envelope is not content)"
                (let [r (rpc ref "kb_search" {"query" token "mode" "lexical"} 29)]
                  (and (ok? r) (empty? (hits-of (parse-result r)))))
                "token " token)))))

(defn- search-hybrid-section! [ref query]
  (section "hybrid search")
  (let [res     (rpc ref "kb_search" {"query" query "mode" "hybrid"} 21)]
    (when (check! "no isError" (ok? res) (pr-str (:result res)))
      (let [payload (parse-result res)]
        (check! "not degraded (embeddings reachable)"
                (not (:degraded payload)) "degraded flag " (pr-str (:degraded payload)))
        (check! "payload carries :hits" (vector? (:hits payload)))
        ;; THE CONTRACT (fixed 2026-10-25): each hit names its :legs, and every
        ;; leg it NAMES has a numeric score; the non-contributing leg is nil by
        ;; design, so demanding both numbers contradicted the payload.
        (check! "every hit has a numeric score and a leg for each numeric component"
                (every? (fn [{:keys [score legs lexical-score semantic-score]}]
                          (and (number? score)
                               (seq legs)
                               (every? (fn [leg]
                                         (number? (case leg
                                                    :lexical  lexical-score
                                                    :semantic semantic-score
                                                    nil)))
                                       legs)))
                        (:hits payload))
                "hits " (pr-str (:hits payload)))
        (check! "each hit's :legs agrees with its nil/numeric components"
                (every? (fn [{:keys [lexical-score semantic-score legs]}]
                          (and (= (contains? (set legs) :lexical) (some? lexical-score))
                               (= (contains? (set legs) :semantic) (some? semantic-score))))
                        (:hits payload))
                "hits " (pr-str (:hits payload)))))))

(defn- search-fusion-section! [ref query]
  ;; A QUESTION leaves the lexical leg empty under the AND default, so the
  ;; fusion passes semantic through — correct, and it tests nothing about
  ;; fusion. A KEYWORD query puts hits in BOTH legs, and the fused domain is
  ;; their INTERSECTION, so every fused hit must carry BOTH component scores.
  (section "hybrid fusion (keyword query: both legs non-empty)")
  (let [res (rpc ref "kb_search" {"query" query "mode" "hybrid"} 25)]
    (when (check! "no isError" (ok? res) (pr-str (:result res)))
      (let [hits (:hits (parse-result res))]
        (check! "the fused list is non-empty" (pos? (count hits)) "hits " (pr-str hits))
        (check! "fused hits carry BOTH component scores (intersection domain)"
                (every? #(and (number? (:lexical-score %))
                              (number? (:semantic-score %))
                              (= #{:lexical :semantic} (set (:legs %))))
                        hits)
                "hits " (pr-str (mapv #(select-keys % [:legs :lexical-score :semantic-score]) hits)))))))

(defn- similar-section! [ref tumbler syndesmos cooking]
  (section "similar suggestions")
  (let [before (c/links-from (:cosmos @ref) tumbler)
        res    (rpc ref "kb_similar" {"topos" tumbler} 22)]
    (when (check! "no isError" (ok? res) (pr-str (:result res)))
      ;; the reply is {:neighbors [...]} — one shape per mode, like search
      (let [hits   (hits-of (parse-result res))
            rank-of (fn [t] (some (fn [[i hit]] (when (= t (:topos hit)) i))
                                  (map-indexed vector hits)))
            sy-rank (rank-of syndesmos)
            ck-rank (rank-of cooking)]
        (check! "neighbours are a non-empty ranked list" (pos? (count hits))
                "hits " (pr-str hits))
        (check! "self dropped" (not-any? #(= tumbler (:topos %)) hits))
        (check! "syndesmos/docuverse ranks above cooking"
                (and sy-rank ck-rank (< sy-rank ck-rank))
                "ranks: syndesmos " (pr-str sy-rank) ", cooking " (pr-str ck-rank))
        (check! "graph untouched — suggestions only, links unchanged"
                (= before (c/links-from (:cosmos @ref) tumbler)))))))

(defn- sidecar-section! [ref topoi]
  (section "sidecar cache")
  (let [model       (nc/default-model)
        on-disk-str (slurp scratch-sidecar)
        restored    (edn-store/restore-sidecar scratch-sidecar)
        fmt         (or (:format restored) 1)
        ;; FORMAT 2 (memory tier, this harness): vectors ride in the sidecar
        ;; under [:vectors model]. FORMAT 3 (durable tier, the production
        ;; boot): vectors live in the TIER and the sidecar carries :ann /
        ;; :zetesis metadata instead, so the model key is ABSENT by design —
        ;; the old check read that absence as a failure (fixed 2026-10-25).
        vecs        (get-in restored [:vectors model])]
    (check! "sidecar file exists on disk" (.exists (io/file scratch-sidecar)))
    (check! "restore-sidecar round-trips slurp+read-string"
            (= restored (edn/read-string on-disk-str)))
    (check! "sidecar declares a format this reader knows" (contains? #{1 2 3} fmt)
            "format " (pr-str fmt))
    (check! (if (= 2 fmt)
              "format 2: the model's vector cache holds the three admitted topoi"
              "format 3: the sidecar carries the derived metadata (vectors live in the tier)")
            (if (= 2 fmt)
              (= (set topoi) (set (keys vecs)))
              (boolean (or (:ann restored) (:zetesis restored))))
            "model " model " keys " (pr-str (some-> vecs keys)))
    ;; CACHE REUSE: a fresh query must embed ONLY the query itself
    (let [before @embed-count
          res    (rpc ref "kb_search" {"query" "A brand new question never seen before"
                                       "mode" "semantic"} 23)
          after  @embed-count]
      (check! "new-query semantic search succeeds" (ok? res) (pr-str (:result res)))
      (check! "cache reuse: exactly ONE new text embedded (the query only)"
              (= 1 (- after before))
              "embed count went " before " -> " after))))

(defn- summary! [t0]
  (let [total  (count @*results*)
        fails  (count (remove second @*results*))]
    (println (str "\n==== " (- total fails) "/" total " checks passed ===="))
    (println (str "embedded texts total: " @embed-count
                  "  wall time: " (/ (double (- (System/nanoTime) t0)) 1e9) "s"))
    (if (pos? fails)
      (throw (ex-info "noema LIVE: some checks failed" {:fails fails}))
      (println "noema LIVE: all checks passed"))))

(defn -main []
  (reset! *results* [])
  (reset! embed-count 0)
  (let [t0 (System/nanoTime)]
    (probe!)
    (cold-start!)
    (let [ref                              (sema-state-ref)
          [tumbler syndesmos cooking]      (do (section "admit via kb_admit")
                                               (admit-three! ref))]
      (search-semantic-section! ref "How does the docuverse address its documents?" tumbler)
      (search-lexical-section! ref tumbler)
      (unsearchable-section! ref)
      (search-hybrid-section! ref "How does the docuverse address its documents?")
      (search-fusion-section! ref "docuverse tumbler")
      (similar-section! ref tumbler syndesmos cooking)
      (sidecar-section! ref [tumbler syndesmos cooking]))
    (summary! t0)))

(comment)
