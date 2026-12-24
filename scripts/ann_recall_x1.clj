(ns ann-recall-x1
  "Recall verification on the tester's exact scenario: warm cosmos-1 sidecar,
   SELF-queries (stored vector asked back) plus perturbed queries, default
   params, ANN vs exact brute force."
  (:require [clojure.edn :as edn]
            [cheshire.core :as json]
            [clojure.set :as set]
            [knowledgebase.noema :as n]
            [knowledgebase.noema.hnsw :as hnsw]))

(def ^:private sidecar "target/bench/cosmos-1.edn.noema.edn")

(defn- load-side
  [path]
  (let [raw (slurp path)]
    (try
      [:edn (edn/read-string raw)]
      (catch Exception _
        [(cond (.startsWith raw "{") :json) (json/parse-string raw true)]))))

(defn -main []
  (println "loading" sidecar "...") (flush)
  (let [[kind t-load0 side] (do
                              (System/gc)
                              [nil (System/nanoTime) (load-side sidecar)])
        vectors (let [s (second side)]
                  (if (and (map? s) (contains? s :vectors)) (:vectors s) s))
        model   (ffirst vectors)
        have    (into {} (get vectors model))
        _       (println (format "loaded (%s) %d x %d-dim vectors in %.1f s"
                                 (first side)
                                 (count have)
                                 (count (val (first have)))
                                 (/ (- (System/nanoTime) t-load0) 1e9)))
        idx     (n/embed-index have)]
    (println "building HNSW (default m=8 efc=96)...") (flush)
    (let [tb (System/nanoTime)
          g  (hnsw/build have {})
          build-s (/ (- (System/nanoTime) tb) 1e9)]
      (println (format "built %d members in %.1f s (%.1f ms/node)"
                       (hnsw/member-count g) build-s
                       (* 1000 (/ build-s (hnsw/member-count g)))))
      (doseq [[label noise] [["self-query" nil]
                             ["perturb 5%" 0.05]]]
        (let [r      (java.util.Random. (hash label))
              sample (shuffle (vec (keys have)))
              recs   (for [t (take 120 sample)
                           :let [q    (if noise
                                        (mapv #(+ % (* noise (- (* 2 (.nextDouble r)) 1)))
                                              (get have t))
                                        (get have t))
                                 truth (set (map :topos (n/neighbors idx q {:limit 10})))
                                 got   (set (map :topos (hnsw/knn g q {:k 10})))]]
                       (/ (double (count (set/intersection truth got))) 10.0))
              n     (count recs)]
          (println (format "%s : recall@10 mean %.1f%%  min %.1f%%  p10 %.1f%%  (n=%d)"
                           label
                           (* 100 (/ (reduce + recs) n))
                           (* 100 (apply min recs))
                           (* 100 (nth (sort recs) (long (* 0.1 (dec n)))))
                           n))))))
)
