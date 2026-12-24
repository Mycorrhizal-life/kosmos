(ns knowledgebase.noema-test
  "Noema: the pure vector layer — index building, cosine similarity,
  neighbor ranking, hybrid merge-rank, and NaN-safety edge cases.
  Vectors are small hand-computed fixtures so expected scores are exact."
  (:require [clojure.test :refer [deftest is testing]]
            [knowledgebase.noema :as n]))

(def ^:private eps 1e-9)

(defn- approx
  "Approximate numeric equality within a fixed tolerance."
  [a b]
  (< (Math/abs (- (double a) (double b))) eps))

;; Fixture vectors (3-dim, norms hand-computable):
;;   alpha [1 0 0]  norm 1
;;   beta  [0 1 0]  norm 1
;;   gamma [1 1 0]  norm √2 ; cos(alpha,gamma)=cos(beta,gamma)=1/√2, cos(alpha,beta)=0
;;   zero  [0 0 0]  norm 0  — must never yield NaN
(def ^:private vecs {"alpha" [1 0 0]
                     "beta"  [0 1 0]
                     "gamma" [1 1 0]
                     "zero"  [0 0 0]})

(deftest embed-index-precomputes-norms-and-dim
  (let [idx (n/embed-index vecs)]
    (is (= 3 (:dim idx)))
    (is (= 4 (:count idx)))
    (is (= vecs (:vectors idx)))
    (is (approx 1.0 (get-in idx [:norms "alpha"])))
    (is (approx 1.0 (get-in idx [:norms "beta"])))
    (is (approx (Math/sqrt 2) (get-in idx [:norms "gamma"])))
    (is (approx 0.0 (get-in idx [:norms "zero"])))))

(deftest embed-index-empty-map-is-dim-zero
  (let [idx (n/embed-index {})]
    (is (= 0 (:dim idx)))
    (is (= 0 (:count idx)))))

(deftest embed-index-rejects-inconsistent-dimensions
  (is (thrown? Exception (n/embed-index {"a" [1 0] "b" [1 0 0]})))
  (try (n/embed-index {"a" [1 0] "b" [1 0 0]})
       (is false "expected ex-info")
       (catch Exception e
         (is (= {:dimensions {2 ["a"] 3 ["b"]}} (ex-data e))))))

(deftest similarity-matches-hand-computed-cosines
  (is (approx 0.0 (n/similarity [1 0 0] [0 1 0])))
  (is (approx 1.0 (n/similarity [1 1 0] [1 1 0])))
  (is (approx (/ 1 (Math/sqrt 2)) (n/similarity [1 0 0] [1 1 0])))
  (testing "orthogonal negative direction"
    (is (approx -1.0 (n/similarity [1 0 0] [-2 0 0])))))

(deftest cosine-uses-indexed-norms
  (let [idx (n/embed-index vecs)]
    (is (approx 0.7071067811865476 (n/cosine idx "alpha" "gamma")))
    (is (approx 0.0 (n/cosine idx "alpha" "beta")))
    (is (thrown? Exception (n/cosine idx "alpha" "nope")))))

(deftest zero-vector-never-yields-NaN
  (let [idx (n/embed-index vecs)]
    ;; decided behavior: a zero norm scores exactly 0.0
    (is (approx 0.0 (n/similarity [0 0 0] [1 1 0])))
    (is (approx 0.0 (n/similarity [1 1 0] [0 0 0])))
    (doseq [{:keys [score]} (n/neighbors idx [1 1 0])]
      (is (not (Double/isNaN score))))
    ;; zero QUERY vector also degrades to all-0.0, deterministically ranked
    (is (= ["alpha" "beta" "gamma" "zero"]
           (mapv :topos (n/neighbors idx [0 0 0]))))))

(deftest neighbors-rank-by-cosine-descending
  (let [hits (n/neighbors (n/embed-index vecs) [1 1 0])]
    ;; gamma matches the query exactly (1.0), alpha is 1/√2, beta and zero 0;
    ;; equal scores break on topos ascending ("beta" before "zero")
    (is (= ["gamma" "alpha" "beta" "zero"] (mapv :topos hits)))
    (is (approx 1.0 (:score (first hits))))
    (is (approx (/ 1 (Math/sqrt 2)) (:score (second hits))))))

(deftest neighbors-honors-limit-and-threshold
  (let [idx (n/embed-index vecs)]
    (is (= 2 (count (n/neighbors idx [1 1 0] {:limit 2}))))
    ;; threshold applied BEFORE limit: only self-similar entries survive 0.9
    (is (= ["gamma"] (mapv :topos (n/neighbors idx [1 1 0] {:threshold 0.9}))))
    (is (empty? (n/neighbors idx [1 1 0] {:threshold 1.1})))))

(deftest neighbors-tie-break-is-deterministic
  ;; identical vectors for two topoi: order must be topos ascending, always
  (let [idx (n/embed-index {"zz" [1 0 0] "aa" [1 0 0] "mm" [1 0 0]})
        run (fn [] (mapv :topos (n/neighbors idx [1 0 0])))]
    (is (= ["aa" "mm" "zz"] (run)))
    (is (= (run) (run) (run)))))

(deftest neighbors-rejects-wrong-query-dimension
  (is (thrown? Exception (n/neighbors (n/embed-index vecs) [1 0])))
  (try (n/neighbors (n/embed-index vecs) [1 0])
       (is false "expected ex-info")
       (catch Exception e
         (is (= {:expected 3 :got 2} (ex-data e))))))

(deftest merge-rank-normalizes-min-max-before-fusing
  ;; lexical: alpha 10, beta 6 -> 1.0 / 0.0 ; semantic: alpha 2, beta 3 -> 0.0 / 1.0
  (let [lex [{:topos "alpha" :score 10} {:topos "beta" :score 6}]
        sem [{:topos "alpha" :score 2} {:topos "beta" :score 3}]]
    (testing "equal weights"
      (is (= [["alpha" 0.5] ["beta" 0.5]]
             (mapv (juxt :topos :score)
                   (n/merge-rank lex sem)))))
    (testing "custom weights are exact linear combinations"
      (let [merged (into {} (map (juxt :topos :score))
                         (n/merge-rank lex sem {:lexical-weight 0.75
                                                :semantic-weight 0.25}))]
        (is (approx 0.75 (get merged "alpha")))
        (is (approx 0.25 (get merged "beta")))))))

(deftest merge-rank-three-way-normalization-math
  (let [lex [{:topos "a" :score 4} {:topos "b" :score 2} {:topos "c" :score 0}]
        sem [{:topos "a" :score 0} {:topos "b" :score 1} {:topos "c" :score 2}]
        merged (into {} (map (juxt :topos :score))
                     (n/merge-rank lex sem))]
    ;; lex' = 1 / 0.5 / 0 ; sem' = 0 / 0.5 / 1 ; sum with default halves
    (is (approx 0.5 (get merged "a")))
    (is (approx 0.5 (get merged "b")))
    (is (approx 0.5 (get merged "c")))))

(deftest merge-rank-all-equal-lists-map-to-one
  (let [lex [{:topos "a" :score 7} {:topos "b" :score 7}]
        sem [{:topos "a" :score 5} {:topos "b" :score 5}]
        merged (into {} (map (juxt :topos :score))
                     (n/merge-rank lex sem))]
    ;; degenerate min-max range maps to 1.0 on both sides
    (is (approx 1.0 (get merged "a")))
    (is (approx 1.0 (get merged "b")))))

(deftest merge-rank-drops-topoi-absent-from-either-list
  (let [lex [{:topos "common" :score 3} {:topos "lex-only" :score 9}]
        sem [{:topos "common" :score 1} {:topos "sem-only" :score 8}]]
    (is (= ["common"] (mapv :topos (n/merge-rank lex sem))))
    ;; "common" was the minimum on BOTH sides — its fused score is honestly 0.0,
    ;; never padded by an implicit value for the dropped entries
    (is (approx 0.0 (:score (first (n/merge-rank lex sem)))))))

(deftest merge-rank-orders-by-score-then-topos
  (let [lex [{:topos "z" :score 10} {:topos "a" :score 5}]
        sem [{:topos "a" :score 10} {:topos "z" :score 5}]
        merged (n/merge-rank lex sem)]
    ;; symmetric lists fuse to a 0.5 / 0.5 TIE — broken by topos ascending
    (is (= ["a" "z"] (mapv :topos merged)))
    (is (every? #(approx 0.5 %) (mapv :score merged)))))

(deftest merge-rank-degrades-gracefully-when-a-side-is-empty
  (let [sem [{:topos "x" :score 2} {:topos "y" :score 1}]
        lex [{:topos "x" :score 9}]]
    (is (= sem (n/merge-rank [] sem)))
    (is (= sem (n/merge-rank nil sem)))
    (is (= lex (n/merge-rank lex [])))
    (is (= lex (n/merge-rank lex nil)))
    (is (= [] (n/merge-rank [] [])))))

(deftest search-semantic-restricts-to-texts-and-carries-text
  (let [texts {"alpha" "enfilade text" "gamma" "transclusion text"}
        hits  (n/search-semantic texts vecs [1 1 0] {:limit 10})]
    ;; "beta"/"zero" have no text — they are not candidates at all;
    ;; ranking is unchanged: gamma 1.0, alpha 1/√2
    (is (= ["gamma" "alpha"] (mapv :topos hits)))
    (is (= "transclusion text" (:text (first hits))))
    (is (= "enfilade text" (:text (second hits))))
    (is (approx 1.0 (:score (first hits))))))

;; --- the corpus floor: a doubt, never a verdict (docs/research/corpus-floor.md) ---

(deftest no-confident-match-fires-when-nothing-cleared-the-floor
  (let [ncm (n/no-confident-match [0.63 0.61 0.44] 0.70 "bge-small-en-v1.5@abc")]
    (is (= 0.70 (:floor ncm)))
    (is (= 0.63 (:top_score ncm)) "the OBSERVED top, so a client can judge for itself")
    (is (= "bge-small-en-v1.5@abc" (:model ncm))
        "the pin the floor belongs to — 0.70 means nothing on another model")))

(deftest no-confident-match-is-silent-at-or-above-the-floor
  ;; a flag that is always on carries no signal: clearing the floor (exactly, or
  ;; comfortably) is NO key at all
  (is (nil? (n/no-confident-match [0.70 0.5] 0.70 "m@1")))
  (is (nil? (n/no-confident-match [0.91 0.2] 0.70 "m@1"))))

(deftest no-confident-match-fails-open-without-a-floor
  ;; F7's most-likely-to-be-got-wrong part: a pin that declares no floor is NOT
  ;; judged — never a borrowed threshold, and no key either way
  (is (nil? (n/no-confident-match [0.05 0.01] nil "unknown@pin")))
  (is (nil? (n/no-confident-match [] nil "unknown@pin"))))

(deftest no-confident-match-with-no-scores-cleared-nothing
  (let [ncm (n/no-confident-match [] 0.70 "m@1")]
    (is (= 0.70 (:floor ncm)))
    (is (nil? (:top_score ncm)) "an empty result still cleared nothing")))
