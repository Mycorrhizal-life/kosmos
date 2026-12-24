(ns knowledgebase.noema.hnsw-test
  "Contract for the pure HNSW ANN index over noema vectors:

   - knn returns topoi whose EXACT cosine (computed by brute force here)
     matches-or-beats what a linear scan would give, to within recall;
     reported scores must equal true cosine of the CURRENT vectors
     (approximation affects only which candidates were considered).
   - construction is deterministic: two builds from identical data in any
     insertion order agree on layer assignment per topos.
   - incremental add extends an existing graph and stays consistent with
     a fresh build over the same union.
   - redefining an existing topos with a different vector is rejected -
     graph members are append-only (rebuild is the caller's escape hatch).
   - dimension disagreements throw ex-info, never silent truncation.
   - EDN round-trip (pr-str/read-string) preserves search behavior."
  (:require [clojure.edn :as edn]
            [clojure.set :as set]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [knowledgebase.noema :as noema]
            [knowledgebase.noema.hnsw :as hnsw]))

(defn- rand-vecs
  "n pseudo-random unit-ish vectors of dim d from a fixed seed."
  [seed n d]
  (let [r (java.util.Random. seed)]
    (into {}
          (for [i (range n)]
            [(str "t" (format "%04d" i))
             (repeatedly d #(.nextDouble r))]))))

(defn- brute-force-top-k
  "Ground truth: true-cosine ranking, zetesis tie order."
  [vectors q k]
  (->> (noema/neighbors (noema/embed-index vectors) q {:limit k})
       (mapv :topos)))

(deftest build-and-query-small-dense
  ;; On a small dense set with generous ef, recall@10 should be exact or near
  (let [vectors (rand-vecs 42 200 32)
        g       (hnsw/build vectors {})
        q       (vec (take 32 (iterate #(+ % 0.013) 0.5)))
        expect  (set (brute-force-top-k vectors q 10))
        got     (mapv :topos (hnsw/knn g q {:k 10 :ef 96}))]
    (is (= 10 (count got)) "returns exactly k")
    (is (>= (count (set/intersection expect (set got))) 7)
        "recall@10 >= 70% on dense random data")
    ;; scores are TRUE cosine, exactly matching the linear scan's scorer
    (doseq [{t :topos s :score} (hnsw/knn g q {:k 10 :ef 96})]
      (is (= s
             (:score (some #(when (= t (:topos %)) %)
                           (noema/neighbors (noema/embed-index vectors) q {:limit 200}))))
          "score equals exact brute-force cosine"))))

(deftest threshold-filters-before-limit
  (let [vectors (rand-vecs 7 120 16)
        g       (hnsw/build vectors {})
        q       (get vectors "t0000")
        hits    (hnsw/knn g q {:k 50 :ef 128 :threshold 0.99})]
    (is (every? #(>= (:score %) 0.99) hits))
    (is (some #(= "t0000" (:topos %)) hits) "self is the perfect match")))

(defn- rand-vecs-prefixed
  [prefix seed n d]
  (into {} (for [[k v] (rand-vecs seed n d)] [(str prefix (subs k 1)) v])))

(deftest incremental-add-matches-fresh-build-membership
  (let [a     (rand-vecs 1 80 24)
        b     (rand-vecs-prefixed "u" 2 40 24)
        ga    (hnsw/build a {})
        gfull (hnsw/add ga b {})
        g2    (hnsw/build (merge a b) {})]
    (is (= (into (sorted-set) (concat (keys a) (keys b)))
           (into (sorted-set) (hnsw/members gfull))))
    (is (= (into (sorted-set) (concat (keys a) (keys b)))
           (into (sorted-set) (hnsw/members g2)))
        "union present")
    (let [q (vec (take 24 (iterate #(+ % 0.031) 0.25)))]
      (is (>= (/ (count (set/intersection
                          (set (mapv :topos (hnsw/knn gfull q {:k 10 :ef 128})))
                          (set (brute-force-top-k (merge a b) q 10))))
                10)
              0.6)
          "incremental graph keeps usable recall"))))

(deftest duplicate-add-same-vector-is-idempotent-value
  ;; same topos + IDENTICAL vector value -> accepted as no-op
  (let [vectors (rand-vecs 3 20 8)
        g       (hnsw/build vectors {})]
    (is (identical? g (hnsw/add g vectors {})))))

(deftest redefinition-with-changed-vector-rejected
  (let [vectors (rand-vecs 4 20 8)
        g       (hnsw/build vectors {})
        bad     {"t0000" [1 2 3 4 5 6 7 8]}]
    (is (thrown? clojure.lang.ExceptionInfo (hnsw/add g bad {})))))

(deftest dim-mismatch-throws
  (is (thrown? clojure.lang.ExceptionInfo
               (hnsw/build {"a" [0.1 0.2] "b" [0.1]} {})))
  (let [g (hnsw/build {"a" [0.1 0.2]} {})]
    (is (thrown? clojure.lang.ExceptionInfo
                 (hnsw/knn g [0.1] {:k 1})))))

(deftest empty-and-single
  (let [g0 (hnsw/build {} {})]
    (is (zero? (count (hnsw/knn g0 [0.1 0.2] {:k 5}))))
    (let [g1 (hnsw/build {"only" [1.0 0.0]} {})]
      (is (= ["only"] (mapv :topos (hnsw/knn g1 [0.9 0.1] {:k 5})))))))

(deftest zero-query-vector-no-nan
  (let [g (hnsw/build (rand-vecs 5 30 12) {})]
    (doseq [h (hnsw/knn g (repeat 12 0.0) {:k 5})]
      (is (not (Double/isNaN (:score h)))))))

(deftest edn-round-trip-preserves-search
  (let [vectors (rand-vecs 9 60 16)
        g       (hnsw/build vectors {})
        q       (vec (take 16 (iterate #(+ % 0.021) 0.4)))
        before  (mapv (juxt :topos :score) (hnsw/knn g q {:k 10 :ef 64}))
        after   (-> g pr-str edn/read-string (hnsw/knn q {:k 10 :ef 64})
                    (->> (mapv (juxt :topos :score))))]
    (is (= before after) "EDN round-trip is search-identical")))

(deftest deterministic-levels-regardless-of-insertion-order
  ;; the layer of each node depends only on its own identity-hash
  (let [vectors (rand-vecs 11 100 10)
        g1      (hnsw/build vectors {})
        g2      (reduce (fn [g [t v]] (hnsw/add g {t v} {}))
                        (hnsw/build {} {}) vectors)]
    (is (= (select-keys (:levels g1) (keys (:levels g2)))
           (select-keys (:levels g2) (keys (:levels g1)))))))

(deftest clustered-self-queries-track-brute-force
  ;; HNSW Algorithm-4 connectivity: on tightly-packed far-apart clusters the
  ;; naive "keep closest" pruning strands subgraphs - self-queries then lose
  ;; their own node. Recall vs brute force on fixed-seed clustered data is
  ;; the regression contract (uniform random data never exposed this).
  (let [r       (java.util.Random. 13)
        vec-of  (fn [cx i]
                  (let [center (* 100 (inc cx))]
                    (into []
                          (concat
                           (mapv (constantly 0.0) (range (* 8 cx)))
                           (mapv (fn [_] (+ center
                                            (* 0.5 (- (* 2 (.nextDouble r)) 1))))
                                 (range 8))
                           (mapv (constantly 0.0)
                                 (range (* 8 (- 3 cx))))))))
        labels  (for [cx (range 4), i (range 30)] (str "c" cx "-" i))
        vs      (zipmap labels (map-indexed (fn [i l] (vec-of (quot i 30) (mod i 30)))
                                            labels))
        g      (hnsw/build vs {})
        idx    (noema/embed-index vs)]
    (is (= 120 (hnsw/member-count g)))
    (let [overlaps
          (for [t labels
                :let [truth (set (map :topos (noema/neighbors idx (get vs t) {:limit 10})))
                      got   (set (map :topos (hnsw/knn g (get vs t) {:k 10})))]]
            (/ (double (count (set/intersection truth got))) 10.0))]
      (is (>= (/ (reduce + overlaps) (count overlaps)) 0.9)
          "ANN must track brute force on clustered data"))))

(deftest layer-0-graph-is-fully-reachable
  ;; A monotone chain stresses incremental bridging: wholesale list
  ;; rebuilds evict bridge edges and strand whole ranges - this contract
  ;; pins hnswlib-style prune-only-on-overflow. (Second component breaks
  ;; cosine degeneracy - pure [i] makes every pair equidistant.)
  (let [vs   (into {} (for [i (range 200)]
                        [(str "node-" i) [(double i) 100.0]]))
        g    (hnsw/build vs {})
        adj0 (get (:adj g) 0 {})]
    (loop [seen #{(:entry g)} frontier [(:entry g)]]
      (if-some [x (first frontier)]
        (recur (into seen (get adj0 x))
               (into (rest frontier) (remove seen (get adj0 x))))
        (is (= seen (hnsw/members g))
            (str "unreachable nodes: " (- (count (hnsw/members g)) (count seen))))))))

(deftest stats-and-accessors
  (let [vs (rand-vecs 6 10 8)
        g  (hnsw/build vs {})]
    (is (= 10 (hnsw/member-count g)))
    (is (= 8 (hnsw/dim g)))
    (is (contains? (hnsw/members g) "t0009"))))
