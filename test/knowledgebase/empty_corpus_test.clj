(ns knowledgebase.empty-corpus-test
  "The review's pre-existing findings on an EMPTY-EMBEDDABLE corpus
  (found by the independent review of 1abdbd2..65a082d, proved on the parent):

  1(a) a corpus with nothing embeddable made the SEMANTIC leg throw an internal
       `query vector dimension mismatch` while HYBRID degraded politely — the
       circumstance is a state of the CORPUS, not a client error, so both must
       answer with the same flagged degrade;
  1(b) the once-per-process notice then blamed the BACKEND ('provision one with
       scripts/kb_embed_provision.clj') although a backend was resolved and the
       corpus simply carried no searchable text — the message must tell the two
       apart;
  2    `kb_embed` reported `remaining 0` as though the work were DONE, so a corpus
       with nothing embeddable looked covered. The fix is honest REPORTING (an
       envelope-less :block is deliberately invisible to search since F4 —
       `zetesis/block-text` indexes nothing rather than the payload envelope): the
       surface must distinguish 'nothing embeddable' from 'nothing left to do'.

  The corpus is the review's own repro: two `:block` pieces whose payload is a
  plain string, i.e. NOT the ingest envelope, so each indexes no text at all."
  (:require [cheshire.core :as json]
            [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [knowledgebase.anagnosis :as an]
            [knowledgebase.cosmos :as c]
            [knowledgebase.dispatch :as d]
            [knowledgebase.mcp :as mcp]
            [knowledgebase.store :as store]
            [knowledgebase.store.edn :as edn-store])
  (:import (java.io StringWriter)
           (java.nio.file Files)
           (java.nio.file.attribute FileAttribute)))

;; --- fixtures ----------------------------------------------------------------

(def ^:private empty-embeddable-cosmos
  "Two hand-made :block pieces with a plain-string payload: the F4 rule means
  `piece-text` is \"\" for each, so the corpus has nothing to embed and nothing to
  index."
  (delay
    (let [dir (str (Files/createTempDirectory "kb-empty" (make-array FileAttribute 0)))
          path (str dir "/cosmos.edn")
          kosmos (reduce (fn [k [txt]]
                           (let [p {:kind :block :payload txt :demiourgos {:name "hand"}}]
                             (assoc-in k [:hyle (d/topos-of k p)] p)))
                         c/empty-cosmos
                         [["a plain string payload, not the ingest envelope"]
                          ["a second hand-made block with no structured text"]])]
      (store/save! (edn-store/edn-store path) kosmos)
      path)))

(def ^:private normal-cosmos
  "A real ingested document, so the CONTRAST is measured: everything embeddable."
  (delay
    (let [dir (str (Files/createTempDirectory "kb-normal" (make-array FileAttribute 0)))
          path (str dir "/cosmos.edn")
          kosmos (:kosmos (an/ingest
                           c/empty-cosmos
                           {:title "Alpha" :text "Sourdough bread rises because wild yeast ferment flour."
                            :format :text :uri "empty-test://alpha" :license "test"
                            :demiourgos "empty-test"}))]
      (store/save! (edn-store/edn-store path) kosmos)
      path)))

(defn- call [ref tool args]
  (let [line (json/generate-string {"jsonrpc" "2.0" "id" 1 "method" "tools/call"
                                    "params" {"name" tool "arguments" args}})
        resp (json/parse-string (mcp/handle-line ref line) true)]
    {:is-error (true? (get-in resp [:result :isError]))
     :parsed (edn/read-string (get-in resp [:result :content 0 :text]))}))

(defn- err-of [f]
  (let [sw (StringWriter.)]
    (binding [*err* sw] (f))
    (str sw)))

(defn- advice-lines
  "The once-per-process DEGRADE advice, whichever of the two lines it is."
  [s]
  (vec (filter #(str/includes? % "degraded to lexical") (str/split-lines s))))

;; --- 1(a): one flagged degrade, two modes -------------------------------------

(deftest an-empty-embeddable-corpus-degrades-in-both-semantic-modes
  (let [ref (atom (mcp/build-state {:cosmos-path @empty-embeddable-cosmos}))
        sem (:parsed (call ref "kb_search" {"query" "plain string payload" "mode" "semantic" "limit" 5}))
        hyb (:parsed (call ref "kb_search" {"query" "plain string payload" "mode" "hybrid" "limit" 5}))]
    (testing "semantic ANSWERS a flagged degrade instead of erroring an internal exception"
      (let [r (call ref "kb_search" {"query" "plain string payload" "mode" "semantic" "limit" 5})]
        (is (false? (:is-error r)) (pr-str (:parsed r)))))
    (testing "and BOTH modes answer the SAME shape for the same corpus state"
      (doseq [p [sem hyb]]
        (is (map? p))
        (is (true? (:degraded p)))
        (is (= "no embeddings available" (:cause p)))
        (is (vector? (:hits p)))))))

;; --- 2: honest reporting ------------------------------------------------------

(deftest an-empty-embeddable-corpus-is-reported-not-called-done
  (let [ref (atom (mcp/build-state {:cosmos-path @empty-embeddable-cosmos}))
        emb (:parsed (call ref "kb_embed" {"limit" 100}))
        st  (:parsed (call ref "kb_stats" {}))]
    (testing "kb_embed says how many pieces ARE embeddable, and flags zero of them"
      (is (= 0 (:embeddable emb)))
      (is (= 0 (:covered emb)) "…so 'covered 0 of 0' no longer reads as done")
      (is (str/includes? (str/lower-case (str (:hint emb))) "embeddable")))
    (testing "kb_stats separates 'nothing embeddable' from 'nothing left to do'"
      (is (= 0 (:vectors-embeddable st)))
      (is (pos? (:topos st)) "…while the corpus itself is not empty")))
  (testing "and a corpus WITH content reports the full count"
    (let [ref (atom (mcp/build-state {:cosmos-path @normal-cosmos}))
          emb (:parsed (call ref "kb_embed" {"limit" 100}))]
      (is (pos? (:embeddable emb)))
      (is (= (:embeddable emb) (:covered emb))))))

;; --- 1(b): the notice must not blame the backend ------------------------------

(deftest the-degrade-notice-tells-a-corpus-state-from-a-missing-backend
  (let [ref (atom (mcp/build-state {:cosmos-path @empty-embeddable-cosmos}))
        sw  (StringWriter.)]
    (binding [*err* sw]
      (call ref "kb_search" {"query" "plain string payload" "mode" "semantic" "limit" 5}))
    (let [ls (advice-lines (str sw))]
      (is (= 1 (count ls)) (pr-str (str sw)))
      (testing "it does NOT tell the operator to provision a backend"
        (is (not (str/includes? (first ls) "kb_embed_provision.clj")))
        (is (not (str/includes? (first ls) "KB_EMBED_MODEL_CACHE"))))
      (testing "it names the real remedy"
        (is (str/includes? (str/lower-case (str (first ls))) "embeddable"))
        (is (str/includes? (str (first ls)) "kb_embed"))))))
