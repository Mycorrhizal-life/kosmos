(ns knowledgebase.query-truncation-test
  "D2 (2026-10-16): the semantic leg truncated the QUERY at the bundled model's
  token budget with NO signal anywhere — `cos(prefix+tailA, prefix+tailB) = 1.0`
  for two queries differing only past the budget, and a 5,000-char and a
  50,000-char question returned identical hits. `wordpiece/encode` reports
  `:truncated?`; the adapter dropped it.

  What must now hold: a truncated query is REPORTED — additively in the payload
  (`:query-truncated {:tokens B :chars N}`, wrapped around the mode's result when
  the result is not already a map) and ONCE per state on stderr — while a query
  inside the budget carries nothing and prints nothing. The flags of the wrapped
  result must survive for kb_ask (normalize-hits), which is why this file also
  drives the ask.

  Gated on the provisioned bundled model (the only leg with a tokenizer here): it
  SKIPS loudly without one, like the rest of the bundled-backend suite."
  (:require [cheshire.core :as json]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [knowledgebase.anagnosis :as an]
            [knowledgebase.cosmos :as c]
            [knowledgebase.embedding :as embedding]
            [knowledgebase.embedding.wordpiece :as wp]
            [knowledgebase.mcp :as mcp]
            [knowledgebase.store :as store]
            [knowledgebase.store.edn :as edn-store]
            [knowledgebase.transport.ort :as ort])
  (:import (java.io StringWriter)
           (java.nio.file Files)
           (java.nio.file.attribute FileAttribute)))

;; --- fixtures ----------------------------------------------------------------

(def ^:private model-dir (delay (ort/default-model-dir)))

(defn- gated [label f]
  (if (and @model-dir (.isDirectory (io/file @model-dir)))
    (f)
    (println (str "query-truncation-test " label " SKIPPED: no provisioned bundled model (set "
                  "KB_EMBED_ONNX_MODEL_DIR or run scripts/kb_embed_provision.clj)"))))

(def ^:private long-query
  "Well past every BERT WordPiece budget: 1,600 repetitions of four words."
  (apply str (repeat 400 "vectors embedding sidecar model ")))

(def ^:private short-query "embedding backend tokenizer")

(def ^:private budget (delay (:max-tokens (ort/capability (ort/default-backend)))))

(def ^:private tiny-cosmos
  (delay
    (let [dir (str (Files/createTempDirectory "kb-trunc-test" (make-array FileAttribute 0)))
          path (str dir "/cosmos.edn")
          k (reduce (fn [k [t x]]
                      (:kosmos (an/ingest k {:title t :text x :format :text
                                             :uri (str "trunc://" (str/lower-case t))
                                             :license "test" :demiourgos "trunc-test"})))
                    c/empty-cosmos
                    [["Alpha" "Sourdough bread rises because wild yeast ferment flour."]
                     ["Beta" "Tectonic plates slide over the asthenosphere."]
                     ["Gamma" "Coffee beans roast and caramelise above 180 degrees."]])]
      (store/save! (edn-store/edn-store path) k)
      path)))

(defn- state [] (atom (mcp/build-state {:cosmos-path @tiny-cosmos})))

(defn- call [ref tool args]
  (let [line (json/generate-string {"jsonrpc" "2.0" "id" 1 "method" "tools/call"
                                    "params" {"name" tool "arguments" args}})
        resp (json/parse-string (mcp/handle-line ref line) true)
        body (get-in resp [:result :content 0 :text])]
    {:is-error (true? (get-in resp [:result :isError]))
     :parsed (when body (edn/read-string body))}))

(defn- err-of [f]
  (let [sw (StringWriter.)]
    (binding [*err* sw] (f))
    (str sw)))

(defn- truncation-lines [s]
  (vec (filter #(str/includes? % "token budget") (remove str/blank? (str/split-lines s)))))

;; --- the tokenizer's own verdict (pure) --------------------------------------

(deftest the-tokenizer-reports-the-budget-it-will-cut-at
  (gated "wordpiece"
         (fn []
           (let [vocab (wp/load-vocab (slurp (str @model-dir "/vocab.txt")))
                 short (wp/encode vocab short-query {:max-tokens @budget})
                 long  (wp/encode vocab long-query {:max-tokens @budget})]
             (is (false? (:truncated? short)))
             (is (true? (:truncated? long)))
             (is (= @budget (count (:tokens long))))))))

;; --- the payload report -------------------------------------------------------

(deftest a-truncated-query-is-reported-in-the-payload
  (gated "payload"
         (fn []
           (let [ref (state)]
             (testing "semantic: the map form, hits under :hits — TRUNCATED or not"
               (let [p (:parsed (call ref "kb_search" {"query" long-query "mode" "semantic" "limit" 3}))]
                 (is (map? p) "semantic always answers with the map form")
                 (is (vector? (:hits p)) "…hits under :hits, never a wrapper")
                 (is (not (contains? p :results)))
                 (is (= {:tokens @budget :chars (count long-query)} (:query-truncated p))))
               (let [p (:parsed (call ref "kb_search" {"query" short-query "mode" "semantic" "limit" 3}))]
                 (is (map? p) "…and the shape does NOT depend on truncation")
                 (is (vector? (:hits p)))))
             (testing "hybrid: the same map form, with the report as a key"
               (let [p (:parsed (call ref "kb_search" {"query" long-query "mode" "hybrid" "limit" 3}))]
                 (is (= {:tokens @budget :chars (count long-query)} (:query-truncated p)))
                 (is (contains? p :hits) "hybrid keeps its own :hits key")
                 (is (contains? p :degraded))))
             (testing "a query inside the budget carries NO report"
               (let [p (:parsed (call ref "kb_search" {"query" short-query "mode" "semantic" "limit" 3}))]
                 (is (not (contains? p :query-truncated)))))))))

(deftest kb_ask-carries-the-report-and-still-returns-map-hits
  (gated "ask"
         (fn []
           (let [ref (state)]
             (doseq [mode ["semantic" "hybrid"]]
               (let [p (:parsed (call ref "kb_ask" {"query" long-query "mode" mode "limit" 3}))]
                 (is (= {:tokens @budget :chars (count long-query)} (:query-truncated p))
                     (str mode " ask reports the truncation"))
                 (is (every? #(and (map? %) (:topos %)) (:hits p))
                     (str mode " ask hits are still maps (the D1 invariant, through the new wrapper)"))))
             (let [p (:parsed (call ref "kb_ask" {"query" short-query "mode" "hybrid" "limit" 3}))]
               (is (not (contains? p :query-truncated))))))))

;; --- the stderr notice --------------------------------------------------------

(deftest a-truncated-query-warns-once-per-state-on-stderr
  (gated "stderr"
         (fn []
           (let [ref (state)
                 sw  (StringWriter.)]
             (binding [*err* sw]
               (call ref "kb_search" {"query" long-query "mode" "semantic" "limit" 3}))
             (let [ls (truncation-lines (str sw))]
               (is (= 1 (count ls)) (pr-str ls))
               (is (str/includes? (first ls) (str @budget)))
               (is (str/includes? (first ls) (str (count long-query)))))
             (testing "and never again for this state"
               (let [sw2 (StringWriter.)]
                 (binding [*err* sw2]
                   (call ref "kb_search" {"query" long-query "mode" "hybrid" "limit" 3}))
                 (is (= [] (truncation-lines (str sw2))))))
             (testing "a query inside the budget prints nothing"
               (let [sw3 (StringWriter.)]
                 (binding [*err* sw3]
                   (call ref "kb_search" {"query" short-query "mode" "semantic" "limit" 3}))
                 (is (= [] (truncation-lines (str sw3))))))))))

;; --- the DOCUMENT side of the same problem (F22) ------------------------------

(def ^:private long-payload
  "F22's shape: well past the bundled model's token budget, carrying the marker
  ONLY at the end — so its vector is a PREFIX of this text and the tail is
  unreachable semantically while `:vectors-skipped` stays 0 and coverage reads
  full."
  (str (apply str (repeat 1200 "alpha beta gamma ")) "zzqtailmarkerone"))

(def ^:private twin "zzqtailmarkerone")

(def ^:private truncation-cosmos
  (delay
    (let [dir (str (Files/createTempDirectory "kb-trunc-doc" (make-array FileAttribute 0)))
          path (str dir "/cosmos.edn")
          k (reduce (fn [k [t x]]
                      (:kosmos (an/ingest k {:title t :text x :format :text
                                             :uri (str "trunc-doc://" (str/lower-case t))
                                             :license "test" :demiourgos "trunc-doc"})))
                    c/empty-cosmos
                    [["Long" long-payload]
                     ["Twin" twin]
                     ["Short" "sourdough bread rises"]])]
      (store/save! (edn-store/edn-store path) k)
      path)))

(deftest a-truncated-document-is-flagged-never-silently-indexed
  ;; The QUERY side is reported (:query-truncated). The DOCUMENT side was not:
  ;; a payload past the budget was embedded from its prefix while `kb_stats`
  ;; read `:vectors-covered == :vectors-embeddable` and `:vectors-skipped 0`.
  ;; What must now hold: the fill reports the count, kb_stats keeps the
  ;; prefix-count AND its denominator (so "unassessed" never reads as "clean"),
  ;; and a semantic read carries the flag.
  (gated "document truncation"
         (fn []
           (let [ref   (atom (mcp/build-state {:cosmos-path @truncation-cosmos}))
                 emb   (:parsed (call ref "kb_embed" {"limit" 100000}))
                 stats (:parsed (call ref "kb_stats" {}))
                 sem   (:parsed (call ref "kb_search" {"query" twin "mode" "semantic" "limit" 5}))]
             (testing "the fill says how many vectors are prefixes"
               (is (pos? (:truncated-count emb)) "the long payload is truncated")
               (is (= (:covered emb) (:assessed emb))
                   "every filled payload got a verdict, so the count is not 'unknown'"))
             (testing "kb_stats stops implying 'everything is indexed fully'"
               (is (pos? (:vectors-truncated stats)))
               (is (= (:vectors-covered stats) (:vectors-assessed stats))))
             (testing "a semantic read carries the document-side flag"
               (is (pos? (:vectors-truncated sem)))
               (is (vector? (:hits sem))))))))

(deftest an-untruncated-corpus-less-flag-on-both-channels
  (gated "clean corpus"
         (fn []
           (let [ref (atom (mcp/build-state {:cosmos-path @tiny-cosmos}))
                 emb (:parsed (call ref "kb_embed" {"limit" 100000}))
                 sem (:parsed (call ref "kb_search" {"query" short-query "mode" "semantic" "limit" 3}))]
             (is (zero? (:truncated-count emb)))
             (is (= (:covered emb) (:assessed emb)))
             (is (not (contains? sem :vectors-truncated))
                 "the flag appears only when it applies — the :indexing precedent")))))
