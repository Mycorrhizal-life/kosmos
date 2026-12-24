(ns knowledgebase.koine.ranking-test
  "F2c2: the vector-free shard-ranking oracle and cross-shard RRF. Pure,
  hermetic — local handlers over plain vector maps, no network."
  (:require [clojure.test :refer [deftest is testing]]
            [knowledgebase.cosmos :as c]
            [knowledgebase.embedding :as embedding]
            [knowledgebase.koine.ranking :as ranking]
            [knowledgebase.topos :as topos]))

(defn- hx [ch] (apply str (repeat 64 ch)))

(def A (hx \a))
(def B (hx \b))
(def C (hx \c))
(def X (hx \1))
(def Y (hx \2))
(def Z (hx \3))

(def ^:private model
  (embedding/pinned-id {:name "shard-model" :runtime :local :dim 2 :max-tokens 8}))
(def ^:private other-model
  (embedding/pinned-id {:name "other-model" :runtime :local :dim 2}))

(defn- cosmos [topoi]
  (reduce (fn [k t] (c/admit k t {:kind :payload :payload t
                                  :demiourgos {:name "g"}}))
          c/empty-cosmos topoi))

(def ^:private vectors {A [1.0 0.0] B [0.0 1.0] C [1.0 1.0]})

(defn- shard
  ([] (shard {}))
  ([opts] (ranking/mem-ranking-shard (cosmos [A B C]) vectors
                                     (merge {:model model :dim 2} opts))))

(defn- leaks-vector-or-payload?
  "True when any value is a numeric vector or any map carries a :vector /
  :payload / :embedding key — the D1 contract, asserted by SHAPE."
  [x]
  (boolean
   (cond
     (map? x)        (or (some #(contains? x %) [:vector :payload :embedding])
                         (some leaks-vector-or-payload? (vals x)))
     (sequential? x) (or (and (seq x) (every? number? x))
                         (some leaks-vector-or-payload? x))
     :else false)))

;; --- the protocol ------------------------------------------------------------

(deftest local-shard-advertises-its-pinned-model
  (is (= [model] (ranking/served-models (shard))))
  (is (= 2 (get-in (ranking/models (shard)) [model :dim])))
  (is (true? (embedding/pinned? (first (keys (ranking/models (shard))))))))

(deftest local-shard-ranks-by-cosine
  (let [res (ranking/rank-shard (shard) [1.0 0.0] {:model model :k 2})]
    (is (= :ok (:status res)))
    (is (= [A C] (mapv :topos (get-in res [:result :hits]))))
    (is (= [1 2] (mapv :rank (get-in res [:result :hits]))))
    (is (< (Math/abs (- 1.0 (get-in res [:result :hits 0 :score]))) 1e-12))
    (is (= {:pieces 3 :vectors 3} (get-in res [:result :coverage])))
    (is (= model (get-in res [:result :model])))
    (is (false? (get-in res [:result :degraded])))))

(deftest local-shard-with-no-vectors-answers-an-honest-empty
  (let [s   (ranking/mem-ranking-shard (cosmos [A]) {} {:model model :dim 2})
        res (ranking/rank-shard s [1.0 0.0] {:model model :k 2})]
    (is (= :ok (:status res)))
    (is (= [] (get-in res [:result :hits])))
    (is (= {:pieces 1 :vectors 0} (get-in res [:result :coverage])))))

;; --- vector-free contract (D1) -----------------------------------------------

(deftest shard-answer-is-vector-free
  (let [res (ranking/rank-shard (shard) [1.0 0.0] {:model model :k 3})]
    (is (false? (leaks-vector-or-payload? res))
        "no vector and no payload anywhere in a shard answer")))

;; --- refusals (loud, typed) --------------------------------------------------

(deftest shard-refuses-a-model-it-does-not-serve
  (let [res (ranking/rank-shard (shard) [1.0 0.0] {:model other-model :k 2})]
    (is (= :error (:status res)))
    (is (= other-model (get-in res [:cause :model-not-served :requested])))
    (is (= [model] (get-in res [:cause :model-not-served :served])))))

(deftest shard-refuses-an-unpinned-model
  (let [res (ranking/rank-shard (shard) [1.0 0.0] {:model "shard-model" :k 2})]
    (is (= :error (:status res)))
    (is (= "shard-model" (get-in res [:cause :model-not-pinned :requested])))))

(deftest shard-refuses-a-dimension-mismatch
  (let [res (ranking/rank-shard (shard) [1.0 0.0 0.0] {:model model :k 2})]
    (is (= :error (:status res)))
    (is (= {:model model :expected 2 :got 3}
           (get-in res [:cause :dimension-mismatch])))))

;; --- policy hooks ------------------------------------------------------------

(deftest ranks-only-policy-drops-the-raw-scores
  (let [s   (shard {:policy ranking/ranks-only-policy})
        res (ranking/rank-shard s [1.0 0.0] {:model model :k 2})]
    (is (= :ok (:status res)))
    (is (= [{:topos A :rank 1} {:topos C :rank 2}]
           (get-in res [:result :hits]))
        "ranks only — no :score key at all")))

(deftest a-policy-may-deny-ranking-for-a-requester
  (let [deny {:name :deny :rank (fn [_ctx] false) :scores (fn [_ctx] true)}
        s    (shard {:policy deny})
        res  (ranking/rank-shard s [1.0 0.0] {:model model :requester "alice" :k 2})]
    (is (= :error (:status res)))
    (is (= {:requester "alice" :model model}
           (get-in res [:cause :ranking-denied])))))

(deftest the-budget-hook-is-the-slot-f2d-plugs-into
  ;; F2c2 does not COUNT queries; it honours an explicit :budget predicate when
  ;; a policy supplies one.
  (let [p (fn [ctx] (< (:k ctx) 5))
        s (shard {:policy {:name :budgeted :rank (fn [_] true)
                           :scores (fn [_] true) :budget p}})]
    (is (= :ok (:status (ranking/rank-shard s [1.0 0.0] {:model model :k 2}))))
    (let [res (ranking/rank-shard s [1.0 0.0] {:model model :k 9})]
      (is (= :error (:status res)))
      (is (= {:requester "anonymous" :model model}
             (get-in res [:cause :query-budget-exceeded]))))))

;; --- RRF ---------------------------------------------------------------------

(defn- ans [shard-id hits] {:shard shard-id :hits (mapv (fn [t] {:topos t}) hits)})

(deftest rrf-over-two-disjoint-shards-has-a-hand-computed-order
  ;; k = 60 (the default):
  ;;   p = 1/61 + 1/62 = 0.01639344 + 0.01612903 = 0.03252247
  ;;   s = 1/61        = 0.01639344
  ;;   q = 1/62        = 0.01612903
  ;;   r = 1/63        = 0.01587302
  ;; so the fused order is p, s, q, r.
  (let [p (topos/of "p") q (topos/of "q") r (topos/of "r") s (topos/of "s")
        out (ranking/rrf [(ans :a [p q r]) (ans :b [s p])])]
    (is (= [p s q r] (mapv :topos (:hits out))))
    (is (= [1 2 3 4] (mapv :rank (:hits out))))
    (is (< (Math/abs (- (get-in out [:hits 0 :score])
                        (+ (/ 1.0 61) (/ 1.0 62))))
           1e-12))
    (is (= 60 ranking/*rrf-k*) "k is a var, default 60")
    (testing "per-shard provenance + raw score beside the fused rank"
      (is (= 1 (get-in out [:hits 0 :shards :a :rank])))
      (is (= 2 (get-in out [:hits 0 :shards :b :rank])))
      (is (nil? (get-in out [:hits 0 :shards :c]))))
    (testing "the stage that decided is named"
      (is (every? #(= :rrf (:decided-by %)) (:hits out))))))

(deftest rrf-tie-breaks-on-topos-ascending
  ;; x = 1/61 (shard a, rank 1 only) and z = 1/61 (shard b, rank 1 only) TIE;
  ;; y = 1/62. The tie must resolve to topos ascending.
  (let [out (ranking/rrf [(ans :a [X Y]) (ans :b [Z])])]
    (is (= [X Z Y] (mapv :topos (:hits out))))
    (is (= (get-in out [:hits 0 :score]) (get-in out [:hits 1 :score])))
    (is (< (compare X Z) 0) "X sorts before Z — the tie-break is ascending")))

(deftest rrf-shrinks-the-sum-for-an-unavailable-shard-and-flags-it
  (let [p   (topos/of "p")
        out (ranking/rrf [{:shard :a :hits [{:topos p}]}
                          {:shard :b :unavailable true
                           :cause {:remote-timeout {:url "http://b"}}}])]
    (is (= [p] (mapv :topos (:hits out))))
    (is (= [:b] (:unavailable-shards out)))
    (is (= (/ 1.0 61) (get-in out [:hits 0 :score]))
        "the sum is SHRUNK (absent shard contributes 0), never zeroed/penalised")
    (is (nil? (get-in out [:hits 0 :shards :b])))))

(deftest rrf-is-deterministic
  (let [p (topos/of "p") q (topos/of "q") s (topos/of "s")
        in [{:shard :a :hits [{:topos p} {:topos q}]}
            {:shard :b :hits [{:topos s} {:topos p}]}]]
    (is (= (ranking/rrf in) (ranking/rrf in)))
    (is (= (ranking/rrf in {:k 7}) (ranking/rrf in {:k 7})))))

(deftest rrf-k-is-a-knob-not-a-literal
  ;; A = 1/(k+1) + 1/(k+10)   (rank 1 in s1, rank 10 in s2)
  ;; B = 2/(k+5)              (rank 5 in both)
  ;; At k=0 A=1.1 > B=0.4; at k=60 A=0.03068 < B=0.03077 — the order FLIPS.
  (let [a  (topos/of "k-a") b (topos/of "k-b")
        s1 (mapv (fn [i] (cond (= i 1) a (= i 5) b :else (topos/of (str "s1-" i))))
                 (range 1 11))
        s2 (mapv (fn [i] (cond (= i 5) b (= i 10) a :else (topos/of (str "s2-" i))))
                 (range 1 11))
        in [{:shard :s1 :hits (mapv (fn [t] {:topos t}) s1)}
            {:shard :s2 :hits (mapv (fn [t] {:topos t}) s2)}]]
    (is (= a (-> (ranking/rrf in {:k 0}) :hits first :topos)))
    (is (= b (-> (ranking/rrf in {:k 60}) :hits first :topos)))))

;; --- two local cosmoi, end to end --------------------------------------------

(deftest two-local-cosmoi-fuse-hermetically
  (let [ca (cosmos [A]) cb (cosmos [B C])
        sa (ranking/mem-ranking-shard ca {A [1.0 0.0]} {:model model :dim 2})
        sb (ranking/mem-ranking-shard cb {B [0.9 0.1] C [0.8 0.2]} {:model model :dim 2})
        ra (ranking/rank-shard sa [1.0 0.0] {:model model :k 2})
        rb (ranking/rank-shard sb [1.0 0.0] {:model model :k 2})
        out (ranking/rrf [{:shard :a :hits (get-in ra [:result :hits])}
                          {:shard :b :hits (get-in rb [:result :hits])}])]
    (is (= [A B C] (mapv :topos (:hits out))))
    (is (every? #(= :rrf (:decided-by %)) (:hits out)))
    (is (false? (leaks-vector-or-payload? out)))
    (is (= [[:a] [:b] [:b]]
           (mapv #(vec (sort (keys (:shards %)))) (:hits out)))
        "each hit names the shard(s) that ranked it")))
