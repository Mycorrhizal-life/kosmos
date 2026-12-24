(ns knowledgebase.zetesis-policy-test
  "The lexical POLICIES, opt-in and off by default (2026-10-16).

  The recorded baseline (docs/ROADMAP.md:875, k=10 exact path) is that the
  conjunctive AND-only lexical leg scores nDCG@10 0.0180 on SciFact — every term
  must appear in one piece, so a sentence-length query matches nothing — while it
  still beats semantic on short-keyword NFCorpus (0.1933 vs 0.1741). This slice
  adds the alternatives as an OPT-IN parameter so both regimes can be measured;
  `:and` stays the default and its arithmetic must not move.

  Three policies, one name each:
    :and   every term must match (the default, unchanged)
    :or    any term matches, ranked by the existing summed tf-idf
    :bm25  any term matches, ranked by BM25 (term saturation + document-length
           normalisation: the textbook fix for 'the same term in a long block
           should count less')"
  (:require [cheshire.core :as json]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [knowledgebase.anagnosis :as an]
            [knowledgebase.cosmos :as c]
            [knowledgebase.mcp :as mcp]
            [knowledgebase.store :as store]
            [knowledgebase.store.edn :as edn-store]
            [knowledgebase.zetesis :as z])
  (:import (java.nio.file Files)
           (java.nio.file.attribute FileAttribute)))

;; --- a small corpus with a controlled shape ----------------------------------

(defn- piece [text] {:kind :text :payload text :demiourgos {:name "t"}})

(def ^:private repeated
  (str "alpha " (apply str (repeat 40 "filler ")) "alpha alpha alpha alpha alpha alpha alpha alpha alpha alpha alpha alpha alpha alpha alpha alpha alpha alpha alpha"))

(def ^:private corpus
  (reduce (fn [k [label text]] (assoc-in k [:hyle label] (piece text)))
          c/empty-cosmos
          [["p-both"     "alpha beta"]
           ["p-one"      "alpha only here"]
           ["p-repeat"   repeated]
           ["p-long-one" (str "alpha " (apply str (repeat 40 "filler ")))]
           ["p-short"    "alpha"]]))

(def ^:private idx (z/index-cosmos corpus))

(defn- hits [q opts] (z/search idx q opts))
(defn- snip [hit] (str (:snippet hit)))
(defn- has? [hit s] (str/includes? (snip hit) s))

;; --- :and stays exactly as it was --------------------------------------------

(deftest and-is-the-default-and-unchanged
  (testing "a query with a term no piece has returns nothing"
    (is (= [] (hits "alpha zzzterm" {})))
    (is (= [] (hits "alpha zzzterm" {:policy :and}))))
  (testing "every term must appear in the SAME piece"
    (is (= 1 (count (hits "alpha beta" {})))))
  (testing "and the 2-arity is the default"
    (is (= (z/search idx "alpha beta") (hits "alpha beta" {})))))

;; --- :or matches any term ----------------------------------------------------

(deftest or-matches-any-term
  (testing "a single present term is enough (the sentence-length case)"
    (is (pos? (count (hits "alpha zzzterm" {:policy :or}))))
    (is (pos? (count (hits "nothinghere alpha" {:policy :or})))))
  (testing "every `alpha` piece matches on :or, and the two-term piece outranks a single-term one"
    (let [hs (hits "alpha beta" {:policy :or})
          by (fn [t] (:score (first (filter #(= t (:topos %)) hs))))]
      (is (= 5 (count hs)) "any term is enough, so every alpha piece matches")
      (is (> (by "p-both") (by "p-one"))
          "p-both scores alpha+beta idf, p-one only alpha — the both-term piece outranks it")
      ;; NOTE: the 20x-repeated long piece still tops :or — linear tf with no
      ;; length term, and that is exactly the weakness :bm25 exists to fix
      ;; (asserted in the bm25 test).
      (is (= "p-repeat" (:topos (first hs))))))
  (testing "a query with NO term in the corpus is still empty — never the whole corpus"
    (is (= [] (hits "the of and" {:policy :or})))))

;; --- :bm25 fixes tf saturation and document length ---------------------------

(deftest bm25-counts-repetition-far-less-than-tf-idf-does
  ;; THE POINT of BM25 here. Two pieces say `alpha` ONCE and differ only in how
  ;; much other text surrounds it; another says it 20 times in a long block.
  ;; tf-idf cannot tell the first two apart (same tf, no length term) and lets
  ;; the 20x piece win by ~20x; BM25 normalises by length and saturates tf, so
  ;; the gap collapses and the short piece wins outright.
  (let [tfidf (hits "alpha" {:policy :or})
        bm25  (hits "alpha" {:policy :bm25})
        by    (fn [hs t] (:score (first (filter #(= t (:topos %)) hs))))
        ratio (fn [hs a b] (/ (double (by hs a)) (double (max 1.0e-9 (by hs b)))))]
    (testing "the match set is the same as :or (OR semantics, no extra filtering)"
      (is (= 5 (count bm25)))
      (is (= 5 (count tfidf)))
      (is (= (set (map :topos tfidf)) (set (map :topos bm25)))))
    (testing "tf-idf cannot distinguish the same term in a short and a long piece"
      (is (= (by tfidf "p-short") (by tfidf "p-long-one"))
          "same tf, and tf-idf has no length term"))
    (testing "bm25 ranks the SHORT one above the long one"
      (is (> (by bm25 "p-short") (by bm25 "p-long-one"))))
    (testing "bm25 collapses the repetition advantage tf-idf grants"
      (is (> (ratio tfidf "p-repeat" "p-short") 10.0) "tf-idf: the 20x piece dwarfs it")
      (is (< (ratio bm25 "p-repeat" "p-short") 2.0) "bm25: barely above it"))
    ;; HONEST LIMIT: BM25 COMPRESSES the repetition advantage, it does not invert
    ;; it — with a very common term (small idf) a tf of 20 still edges out tf 1
    ;; even after saturation + length normalisation. What changes on a real
    ;; corpus is the aggregate: long blocks no longer dominate every ranking
    ;; (measured on BEIR in the policy memo).
    ))

(deftest bm25-needs-document-lengths-and-says-so
  ;; BM25 normalises by document length, so a lean index (postings only — what a
  ;; persisted envelope holds before hydration) must REFUSE rather than silently
  ;; score with a different formula
  (let [lean {:postings (:postings idx) :meta (:meta idx) :n-docs (:n-docs idx)}
        e    (try (z/search lean "alpha" {:policy :bm25}) nil
                  (catch clojure.lang.ExceptionInfo e e))]
    (is (some? e))
    (is (= :no-document-lengths (:reason (ex-data e))))
    (testing "…while :and and :or still work on the same lean index"
      (is (vector? (z/search lean "alpha" {:policy :or})))
      (is (vector? (z/search lean "alpha" {}))))))

;; --- the index carries what BM25 needs ---------------------------------------

(deftest the-index-records-document-lengths
  (is (map? (:lengths idx)))
  (is (= (count (:hyle corpus)) (count (:lengths idx))))
  (is (every? pos-int? (vals (:lengths idx))))
  (testing "and the token counts are what the pieces actually hold"
    (is (< (long (get (:lengths idx) "p-short")) (long (get (:lengths idx) "p-repeat"))))
    (is (= 2 (long (get (:lengths idx) "p-both"))))
    (is (= 60 (long (get (:lengths idx) "p-repeat"))))
    (is (= 1 (long (get (:lengths idx) "p-short"))))))

;; --- an unknown policy refuses loudly ----------------------------------------

(deftest an-explicit-nil-policy-means-the-default
  ;; the wire layer may pass the key with a nil value (the facade reads :policy
  ;; off the arguments and hands it on explicitly), and nil must mean "not
  ;; specified" — NOT a refusal. Found live: `kb_search hybrid` died with
  ;; `unknown lexical policy nil` because `:or` in the destructuring only fires
  ;; when the key is ABSENT.
  (is (= (z/search idx "alpha beta" {}) (z/search idx "alpha beta" {:policy nil})))
  (is (= [] (z/search idx "alpha zzzterm" {:policy nil}))
      "and the default really is AND")
  (is (pos? (count (z/search idx "alpha zzzterm" {:policy :or :limit 1})))
      "control: the :or policy DOES match that query"))

(deftest an-unknown-policy-refuses-loudly
  (doseq [bad [:bogus "bogus" 42]]
    (let [e (try (z/search idx "alpha" {:policy bad}) nil
                 (catch clojure.lang.ExceptionInfo e e))]
      (is (some? e) (str "policy " (pr-str bad) " must be refused"))
      (is (= :unsupported-lexical-policy (:reason (ex-data e))))))
  (testing "the wire spelling parses to the same keyword and means the same thing"
    (is (= :or (z/parse-policy "or")))
    (is (= :bm25 (z/parse-policy :bm25)))
    (is (= (z/search idx "alpha" {:policy :or})
           (z/search idx "alpha" {:policy "or"})))))

;; --- the wire argument ---------------------------------------------------------

(def ^:private wire-cosmos
  "Two documents that share NO term, so AND and OR disagree on a two-term query."
  (delay
    (let [dir (str (Files/createTempDirectory "kb-policy-test" (make-array FileAttribute 0)))
          path (str dir "/cosmos.edn")
          k (reduce (fn [k [t x]]
                      (:kosmos (an/ingest k {:title t :text x :format :text
                                             :uri (str "policy://" (str/lower-case t))
                                             :license "test" :demiourgos "policy-test"})))
                    c/empty-cosmos
                    [["Sourdough" "Sourdough starter ferments flour."]
                     ["Plates" "Tectonic plates slide over the asthenosphere."]])]
      (store/save! (edn-store/edn-store path) k)
      path)))

(defn- call [ref args]
  (let [line (json/generate-string {"jsonrpc" "2.0" "id" 1 "method" "tools/call"
                                    "params" {"name" "kb_search" "arguments" args}})
        resp (json/parse-string (mcp/handle-line ref line) true)]
    {:is-error (true? (get-in resp [:result :isError]))
     :parsed (edn/read-string (get-in resp [:result :content 0 :text]))}))

(deftest the-wire-argument-is-opt-in-and-refuses-loudly
  (let [ref (atom (mcp/build-state {:cosmos-path @wire-cosmos}))
        q   "sourdough asthenosphere"]
    (testing "no argument (the default) is AND: a two-document query matches nothing"
      (let [r (call ref {"query" q "mode" "lexical" "limit" 5})]
        (is (false? (:is-error r)))
        (is (= [] (:parsed r)) "AND-only, exactly as before"))
      (let [r (call ref {"query" q "mode" "lexical" "limit" 5 "lexical_policy" "and"})]
        (is (= [] (:parsed r)) "…and naming it explicitly means the same")))
    (testing "lexical_policy or/bm25 match either term (the AND default matches neither)"
      (doseq [pol ["or" "bm25"]]
        (let [hits (:parsed (call ref {"query" q "mode" "lexical" "limit" 5 "lexical_policy" pol}))
              text (str/join " " (map :snippet hits))]
          (is (>= (count hits) 2) (str pol " returns hits"))
          (is (str/includes? (str/lower-case text) "sourdough")
              (str pol " reaches the first document"))
          (is (str/includes? (str/lower-case text) "asthenosphere")
              (str pol " reaches the second document")))))
    (testing "an unknown policy is a TYPED refusal, never a silent default"
      (let [r (call ref {"query" q "mode" "lexical" "lexical_policy" "bogus"})]
        (is (true? (:is-error r)))
        (is (= :unsupported-lexical-policy (get-in r [:parsed :cause :reason])))))))
