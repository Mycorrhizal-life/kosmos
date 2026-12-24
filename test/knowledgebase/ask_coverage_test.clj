(ns knowledgebase.ask-coverage-test
  "D1 (2026-10-16): `kb_ask` + `mode hybrid` on a PARTIALLY covered corpus crashed
  with `java.lang.IllegalArgumentException: Key must be integer` — the crash lived
  in the gap between the payload SHAPES kb_search returns per mode and per
  coverage state, and nothing tested that matrix.

  The matrix: mode ∈ {lexical, semantic, hybrid} × coverage ∈ {full, partial,
  none}. Coverage is forced hermetically by binding `mcp/*max-fill-per-call*`
  (2 → partial, huge → full) rather than by ingesting a 4,000-piece corpus; `none`
  is a backend that throws (the documented degrade shape).

  The invariant every case must hold: an ask reply's `:hits` is a vector of MAPS
  that each carry `:topos`, and the reply's `:degraded`/`:cause` are the FLAGS the
  search produced — never a MapEntry, never a raw integer-key crash."
  (:require [cheshire.core :as json]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.test :refer [deftest is testing]]
            [knowledgebase.anagnosis :as an]
            [knowledgebase.cosmos :as c]
            [knowledgebase.embedding :as embedding]
            [knowledgebase.inclusion :as incl]
            [knowledgebase.mcp :as mcp]
            [knowledgebase.store :as store]
            [knowledgebase.store.edn :as edn-store])
  (:import (java.nio.file Files)
           (java.nio.file.attribute FileAttribute)))

;; --- fixtures ----------------------------------------------------------------

(defrecord LiveBackend [id cap]
  embedding/EmbeddingBackend
  (models [_] {id cap})
  (embed [_ _ texts] (mapv (fn [_] [0.5 0.5 0.25 0.25]) texts)))

(defrecord DeadBackend [id cap]
  embedding/EmbeddingBackend
  (models [_] {id cap})
  (embed [_ _ _] (throw (ex-info "no embedding backend reachable" {}))))

(defn- registry-of [backend id]
  (let [cap {:id id :name "stub" :runtime :onnxruntime :dim 4 :pooling :mean
             :normalize true :max-tokens 512}]
    (embedding/registry [(backend id cap)] id)))

(defn- live-id [] "live@stubbed")
(defn- dead-id [] "dead@stubbed")

(def ^:private tiny-cosmos
  "Nine embeddable pieces (3 documents), so a partial fill is a real state."
  (delay
    (let [dir (str (Files/createTempDirectory "kb-cov-test" (make-array FileAttribute 0)))
          path (str dir "/cosmos.edn")
          k (reduce (fn [k [t x]]
                      (:kosmos (an/ingest k {:title t :text x :format :text
                                             :uri (str "cov://" (clojure.string/lower-case t))
                                             :license "test" :demiourgos "cov-test"})))
                    c/empty-cosmos
                    [["Alpha" "Sourdough bread rises because wild yeast ferment flour."]
                     ["Beta" "Tectonic plates slide over the asthenosphere."]
                     ["Gamma" "Coffee beans roast and caramelise above 180 degrees."]])]
      (store/save! (edn-store/edn-store path) k)
      path)))

(defn- fresh-copy!
  "A private copy of the test cosmos, WITHOUT its sidecar. A fill PERSISTS its
  vectors beside the cosmos, so two states on the same path would leak coverage
  into each other — and the real-world partial state is exactly this: a cosmos
  whose sidecar carries no vectors under the CURRENT pin (a rebuild, a model
  switch, a first boot)."
  []
  (let [dir (str (Files/createTempDirectory "kb-cov-copy" (make-array FileAttribute 0)))
        dst (str dir "/cosmos.edn")]
    (io/copy (io/file @tiny-cosmos) (io/file dst))
    dst))

(defn- state
  ([] (state (fresh-copy!) true))
  ([cosmos-path live?]
   (atom (mcp/build-state
          {:cosmos-path cosmos-path
           :embedding (if live?
                        (registry-of ->LiveBackend (live-id))
                        (registry-of ->DeadBackend (dead-id)))}))))

(defn- call [ref tool args]
  (let [line (json/generate-string {"jsonrpc" "2.0" "id" 1 "method" "tools/call"
                                    "params" {"name" tool "arguments" args}})
        resp (json/parse-string (mcp/handle-line ref line) true)
        body (get-in resp [:result :content 0 :text])]
    {:is-error (true? (get-in resp [:result :isError]))
     :parsed (when body (edn/read-string body))}))

(defn- mk-ask [ref mode coverage]
  (if (= coverage :none)
    (call ref "kb_ask" {"query" "why does bread rise" "mode" mode "limit" 3})
    ;; PARTIAL: the search may fill at most 2 pieces, so `remaining` stays > 0 for
    ;; nine embeddable pieces; FULL: one unbounded fill first, then the search.
    (binding [mcp/*max-fill-per-call* (if (= coverage :partial) 2 100000)]
      (when (= coverage :full) (call ref "kb_embed" {"limit" 100000}))
      (call ref "kb_ask" {"query" "why does bread rise" "mode" mode "limit" 3}))))

;; --- the matrix ---------------------------------------------------------------

(deftest every-mode-and-coverage-combination-returns-map-hits
  ;; each case gets its OWN state: the FULL case warms the cache, and a warmed
  ;; cache would make the PARTIAL case vacuous (0 assertions instead of the crash)
  (doseq [mode ["lexical" "semantic" "hybrid"]
           coverage [:full :partial :none]
           :let [r (case coverage :none (state (fresh-copy!) false) (state (fresh-copy!) true))]]
      (testing (str mode " / " coverage)
        (let [{:keys [parsed is-error]} (mk-ask r mode coverage)]
          (is (false? is-error) (str mode "/" coverage " must not error"))
          (is (map? parsed) (str mode "/" coverage " reply must be a map"))
          (is (vector? (:hits parsed)) (str mode "/" coverage " :hits must be a vector"))
          (testing "and the flag keys are KEYS on one map, never a wrapper"
            (is (not (contains? parsed :results))
                (str mode "/" coverage " must not wrap the result in :results")))
          (is (every? #(and (map? %) (:topos %)) (:hits parsed))
              (str mode "/" coverage " every hit must be a MAP with :topos, got "
                   (pr-str (take 2 (:hits parsed)))))
          (is (contains? parsed :degraded) (str mode "/" coverage " keeps :degraded"))
          (testing "and the search's own flags are carried up, not lost in the wrapper"
            (when-let [c (:cause parsed)]
              (is (string? c))))))))

(deftest one-shape-per-mode-regardless-of-coverage
  ;; the RULING (2026-10-16): lexical answers with a bare hit vector; semantic and
  ;; hybrid ALWAYS answer with the map payload (hits under :hits, flags as keys).
  ;; The shapes must not vary with coverage, because a shape that varies by
  ;; circumstance is what D1's crash was made of.
  (doseq [mode ["lexical" "semantic" "hybrid"]
           coverage [:full :partial :none]
           :let [r (case coverage :none (state (fresh-copy!) false) (state (fresh-copy!) true))]]
    (binding [mcp/*max-fill-per-call* (if (= coverage :partial) 2 100000)]
      (when (= coverage :full) (call r "kb_embed" {"limit" 100000}))
      (let [p (:parsed (call r "kb_search" {"query" "why does bread rise" "mode" mode "limit" 3}))]
        (testing (str mode " / " coverage)
          (if (= mode "lexical")
            (do (is (vector? p) "lexical stays a bare hit vector")
                (is (every? #(and (map? %) (:topos %)) p)))
            (do (is (map? p) "semantic/hybrid always answer with the MAP form")
                (is (vector? (:hits p)) "…hits under :hits")
                (is (every? #(and (map? %) (:topos %)) (:hits p)))
                (is (contains? p :degraded) "…and the flags are keys on it"))))))))

(deftest the-partial-coverage-wrapper-is-transparent
  ;; the exact crash case, pinned by SHAPE as well as by not throwing. The budget
  ;; is bound to 0 so the fill cannot change the state between the two calls: both
  ;; see the same (unfilled) coverage, so their hit sets are comparable — and the
  ;; inner map's :degraded/:cause must survive the wrapper.
  (let [live (state (fresh-copy!) true)]
    (binding [mcp/*max-fill-per-call* 0]
      (let [wrapped (:parsed (call live "kb_search" {"query" "why does bread rise" "mode" "hybrid" "limit" 3}))]
        (is (some? (:indexing wrapped)) "the search really is in the partial state")
        (is (vector? (:hits wrapped)) "the hits are top-level :hits, partial or not")
        (let [ask (:parsed (call live "kb_ask" {"query" "why does bread rise" "mode" "hybrid" "limit" 3}))]
          (is (every? #(and (map? %) (:topos %)) (:hits ask)))
          (is (= (set (map :topos (:hits wrapped)))
                 (set (map :topos (:hits ask))))
              "the ask's hits are exactly the search's hits")
          (is (true? (:degraded ask))
              "the INNER map's :degraded is carried up through the wrapper, not read off the wrapper")
          (is (string? (:cause ask)) "…and so is its :cause"))))))

(deftest attach-refuses-a-non-map-hit-with-a-typed-error
  ;; D1(c): the next shape change must be diagnosable, not a bare
  ;; `Key must be integer` from assoc-ing a keyword onto a vector.
  (let [e (try (incl/attach {} [:not "a" "hit"]) nil (catch clojure.lang.ExceptionInfo e e))]
    (is (some? e) "a non-map hit is refused")
    (is (= :not-a-hit (:reason (ex-data e))))
    (is (string? (ex-message e))))
  (testing "a real map hit still attaches"
    (is (= {:topos "abc" :citations []} (incl/attach {} {:topos "abc"})))))
