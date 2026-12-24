(ns knowledgebase.dokimasia-test
  "Dokimasia: the pure evaluation layer. Metrics are exactly the kind of code
  that lies silently, so every convention is pinned against a hand-computed
  number: graded-gain nDCG, recall/precision/MRR, the SKIP convention for
  queries with no relevant docs, ties, k beyond the result set, k = 0, and the
  loud structured errors of the BEIR loaders."
  (:require [clojure.test :refer [deftest is testing]]
            [knowledgebase.dokimasia :as dk]))

(def ^:private eps 1e-12)

(defn- close? [^double a ^double b]
  (< (Math/abs (- a b)) eps))

;; --- nDCG ----------------------------------------------------------------------

(deftest perfect-ranking-is-exactly-one
  (let [rels {"a" 2 "b" 1}
        run  ["a" "b"]]
    (is (close? 1.0 (dk/ndcg-at-k run rels 2)))
    (is (close? 1.0 (dk/ndcg-at-k run rels 10)))
    (testing "the ideal ranking's DCG is the normaliser"
      (is (close? (dk/ideal-dcg-at-k rels 2) (dk/dcg-at-k run rels 2))))))

(deftest ndcg-hand-computed-reversed-pair
  ;; qrels: a -> 2, b -> 1.  run: [b a] (worst-first), k = 2.
  ;;
  ;;   gain(r) = 2^r − 1 ;  discount(i) = 1 / log2(i+1)
  ;;
  ;;   DCG  = gain(1)/log2(2) + gain(2)/log2(3)
  ;;        = 1/1 + 3/1.5849625007211562
  ;;        = 1 + 1.8927892607143724 = 2.8927892607143724
  ;;   IDCG = gain(2)/log2(2) + gain(1)/log2(3)
  ;;        = 3 + 0.6309297535714574 = 3.6309297535714578
  ;;   nDCG = 2.8927892607143724 / 3.6309297535714578 = 0.7967075809905066
  (let [rels {"a" 2 "b" 1}]
    (is (close? 2.8927892607143724 (dk/dcg-at-k ["b" "a"] rels 2)))
    (is (close? 3.6309297535714578 (dk/ideal-dcg-at-k rels 2)))
    (is (close? 0.7967075809905066 (dk/ndcg-at-k ["b" "a"] rels 2)))))

(deftest ndcg-hand-computed-three-grades-reversed
  ;; qrels: a -> 3, b -> 2, c -> 1.  ideal [a b c]; reversed [c b a], k = 3.
  ;;   DCG(rev) = 1/1 + 3/1.5849625007211562 + 7/2 = 1 + 1.8927892607143724 + 3.5
  ;;            = 6.392789260714372
  ;;   IDCG     = 7/1 + 3/1.5849625007211562 + 1/2 = 7 + 1.8927892607143724 + 0.5
  ;;            = 9.392789260714372
  ;;   nDCG     = 6.392789260714372 / 9.392789260714372 = 0.6806060567602009
  (let [rels {"a" 3 "b" 2 "c" 1}]
    (is (close? 0.6806060567602009 (dk/ndcg-at-k ["c" "b" "a"] rels 3)))
    (is (close? 1.0 (dk/ndcg-at-k ["a" "b" "c"] rels 3)))))

(deftest ties-do-not-change-ndcg
  ;; Two docs with equal relevance: swapping them cannot change the gain sum.
  (let [rels {"a" 1 "b" 1 "c" 0}]
    (is (close? (dk/ndcg-at-k ["a" "b"] rels 2)
                (dk/ndcg-at-k ["b" "a"] rels 2)))
    (is (close? 1.0 (dk/ndcg-at-k ["a" "b"] rels 2)))))

(deftest unjudged-docs-contribute-zero-gain
  (let [rels {"a" 2}]
    ;; x and y are unjudged: they occupy ranks, so the real doc is discounted.
    (is (close? 0.6309297535714575 (dk/ndcg-at-k ["x" "a"] rels 2)))
    (is (close? 0.0 (dk/ndcg-at-k ["x" "y"] rels 2)))))

;; --- recall / precision / MRR ---------------------------------------------------

(deftest recall-precision-mrr-hand-computed
  ;; qrels: a,b,c,d relevant (1 each); run [x a y]; relevant-in-top3 = {a}.
  (let [rels {"a" 1 "b" 1 "c" 1 "d" 1}
        run  ["x" "a" "y"]]
    (is (close? 0.25 (dk/recall-at-k run rels 3)))       ; 1 of 4 relevant found
    (is (close? (/ 1.0 3.0) (dk/precision-at-k run rels 3))) ; 1 hit / 3 slots
    (is (close? 0.5 (dk/mrr-at-k run rels 3)))           ; first hit at rank 2
    (testing "recall reaches the full relevant set when k covers the ranking"
      (is (close? 1.0 (dk/recall-at-k (conj run "b" "c" "d") rels 10))))
    (testing "a zero relevance doc is NOT a hit for MRR"
      (is (close? 0.0 (dk/mrr-at-k ["a"] {"a" 0} 1)))
      (is (close? 0.5 (dk/mrr-at-k ["a" "b"] {"a" 0 "b" 1} 2))))))

(deftest k-larger-than-result-set
  (let [rels {"a" 1 "b" 1}
        run  ["a"]]
    ;; recall is bounded by ground truth, not by k.
    (is (close? 0.5 (dk/recall-at-k run rels 100)))
    ;; precision keeps the FIXED denominator k (trec_eval rule): 1/100, not 1/1.
    (is (close? 0.01 (dk/precision-at-k run rels 100)))
    (is (close? (dk/ndcg-at-k run rels 2) (dk/ndcg-at-k run rels 100)))))

(deftest k-zero-is-zero
  (let [rels {"a" 1}]
    (doseq [[label f] {"ndcg"      dk/ndcg-at-k
                       "recall"    dk/recall-at-k
                       "precision" dk/precision-at-k
                       "mrr"       dk/mrr-at-k}]
      (is (close? 0.0 (f ["a"] rels 0)) (str label " @0 is 0.0")))))

(deftest duplicate-doc-ids-keep-the-first-rank
  (let [rels {"a" 1 "b" 1}]
    ;; "a" repeats: the second occurrence must not buy a second slot.
    (is (close? 0.5 (dk/precision-at-k ["a" "a"] rels 2)))
    (is (close? 0.5 (dk/recall-at-k ["a" "a"] rels 2)))
    (is (close? 1.0 (dk/mrr-at-k ["a" "a"] rels 2)))))

;; --- the empty-qrels convention: SKIP in evaluate --------------------------------

(deftest individual-metrics-are-total-on-empty-qrels
  (is (close? 0.0 (dk/ndcg-at-k ["a"] {} 10)))
  (is (close? 0.0 (dk/recall-at-k ["a"] {} 10)))
  (is (close? 0.0 (dk/mrr-at-k ["a"] {} 10))))

(deftest evaluate-skips-queries-without-positive-judgments
  ;; q1 has ground truth; q2's qrels are empty; q3 is judged but only 0.
  (let [qrels {"q1" {"a" 1}
               "q2" {}
               "q3" {"z" 0}}
        run   {"q1" ["a"]
               "q2" ["whatever"]
               "q3" ["z"]}
        r     (dk/evaluate qrels run {:ks [10]})]
    (is (= 1 (:scored r)))
    (is (= #{"q2" "q3"} (set (:skipped r))))
    (is (contains? (:per-query r) "q1"))
    (is (not (contains? (:per-query r) "q2")))
    (is (not (contains? (:per-query r) "q3")))
    (is (close? 1.0 (get (:mean r) "ndcg@10")))
    (is (close? 1.0 (get (:mean r) "recall@10")))))

(deftest evaluate-mean-hides-nothing
  ;; one perfect query, one genuine failure: the mean must be 0.5 and the bad
  ;; query must stay visible per-query (never folded silently into the mean).
  (let [qrels {"qa" {"x" 1}
               "qb" {"y" 1}}
        run   {"qa" ["x"]
               "qb" []}
        r     (dk/evaluate qrels run {:ks [10]})]
    (is (= 2 (:scored r)))
    (is (close? 1.0 (get-in r [:per-query "qa" "ndcg@10"])))
    (is (close? 0.0 (get-in r [:per-query "qb" "ndcg@10"])))
    (is (close? 0.5 (get (:mean r) "ndcg@10")))
    (is (close? 0.5 (get (:mean r) "recall@10")))
    (is (close? 0.5 (get (:mean r) "mrr@10")))
    ;; a missing run entry is a failure too, not an error
    (let [r2 (dk/evaluate qrels {"qa" ["x"]} {:ks [10]})]
      (is (close? 0.0 (get-in r2 [:per-query "qb" "mrr@10"]))))))

(deftest evaluate-reports-multiple-cutoffs
  (let [qrels {"q" {"a" 1 "b" 1}}
        run   {"q" ["a" "b"]}
        r     (dk/evaluate qrels run {:ks [1 2]})]
    (is (= [1 2] (:ks r)))
    (is (close? 1.0 (get (:mean r) "ndcg@1")))
    (is (close? 1.0 (get (:mean r) "ndcg@2")))
    (is (close? 1.0 (get (:mean r) "mrr@1")))       ; first hit at rank 1 -> 1/1
    (is (close? 0.5 (get (:mean r) "recall@1")))))  ; 1 of 2 relevant found at k=1

;; --- BEIR loaders ---------------------------------------------------------------

(deftest corpus-loader-parses-tiny-fixture
  (let [s (str "{\"_id\":\"1\",\"title\":\"T1\",\"text\":\"Body one\"}\n"
               "{\"_id\":2,\"title\":\"\",\"text\":\"Body two\"}\n"
               "\n")]                                    ; trailing blank line OK
    (is (= {"1" {:id "1" :title "T1" :text "Body one"}
            "2" {:id "2" :title "" :text "Body two"}}
           (dk/parse-corpus-jsonl s)))))

(deftest queries-loader-parses-tiny-fixture
  (is (= {"0" {:id "0" :text "why is the sky blue"}
          "7" {:id "7" :text "what is transclusion"}}
         (dk/parse-queries-jsonl
          (str "{\"_id\":\"0\",\"text\":\"why is the sky blue\",\"metadata\":{}}\n"
               "{\"_id\":\"7\",\"text\":\"what is transclusion\"}\n")))))

(deftest qrels-loader-parses-tiny-fixture
  (let [s (str "query-id\tcorpus-id\tscore\n"
               "1\t31715818\t1\n"
               "1\t14717500\t2\n"
               "\n"
               "3\t14717500\t1\n")]
    (is (= {"1" {"31715818" 1, "14717500" 2}
            "3" {"14717500" 1}}
           (dk/parse-qrels-tsv s)))))

(deftest corpus-loader-is-loud-on-malformed-line
  (let [e (try (dk/parse-corpus-jsonl "{\"_id\":\"1\",\"text\":\"ok\"}\n{\"_id\":\"2\",")
               nil
               (catch clojure.lang.ExceptionInfo e e))]
    (is (some? e) "a malformed JSONL line must throw, never be skipped")
    (is (= :malformed-jsonl (:error (ex-data e))))
    (is (= 2 (:line (ex-data e))))))

(deftest corpus-loader-is-loud-on-missing-id
  (let [e (try (dk/parse-corpus-jsonl "{\"title\":\"no id\",\"text\":\"x\"}")
               nil
               (catch clojure.lang.ExceptionInfo e e))]
    (is (some? e))
    (is (= :missing-field (:error (ex-data e))))))

(deftest qrels-loader-is-loud-on-malformed-line
  (testing "not three fields"
    (let [e (try (dk/parse-qrels-tsv "query-id\tcorpus-id\tscore\n1\t2\n")
                 nil
                 (catch clojure.lang.ExceptionInfo e e))]
      (is (some? e))
      (is (= :malformed-qrels (:error (ex-data e))))
      (is (= 2 (:line (ex-data e))))))
  (testing "non-integer score"
    (let [e (try (dk/parse-qrels-tsv "1\t2\tnotanumber\n")
                 nil
                 (catch clojure.lang.ExceptionInfo e e))]
      (is (some? e))
      (is (= :malformed-qrels (:error (ex-data e)))))))
