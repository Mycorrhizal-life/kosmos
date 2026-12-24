(ns ann-recall
  "Honest recall measurement: query vectors are PERTURBED REAL embeddings
   (not uniform noise), truth = exact brute force. Averaged over anchors."
  (:require [clojure.edn :as edn]
            [clojure.set :as set]
            [knowledgebase.noema :as n]
            [knowledgebase.noema.hnsw :as hnsw]
            [knowledgebase.store.edn :as es]))

(defn- pct [xs p]
  (nth (sort xs) (long (* p (dec (count xs))))))

(defn -main []
  (let [side  (es/restore-sidecar (es/sidecar-path "target/bench/regrow/cosmos.edn"))
        model (ffirst (:vectors side))
        have  (get (:vectors side) model)
        g     (hnsw/build have {})
        idx   (n/embed-index have)
        k     10
        d     (count (val (first have)))]
    (println "members:" (hnsw/member-count g) "dim:" (hnsw/dim g))
    (doseq [[label noise] [["perturb 1%" 0.01]
                           ["perturb 5%" 0.05]
                           ["perturb 10%" 0.10]]]
      (let [recalls (for [t (take 25 (keys have))
                          :let [v    (get have t)
                                q    (mapv #(+ % (* noise (- (* 2 (Math/random)) 1))) v)
                                truth (set (map :topos (n/neighbors idx q {:limit k})))
                                got   (set (map :topos (hnsw/knn g q {:k k})))]]
                      (/ (double (count (set/intersection truth got)))
                         (max 1 (min k (count truth)))))]
        (println (format "%s  recall@%d  min %.0f%%  mean %.0f%%  min-ef-mean %.0f%%"
                         label k
                         (* 100 (apply min recalls))
                         (* 100 (/ (reduce + recalls) (count recalls)))
                         (* 100 (pct recalls 0.1))))))
    ;; speed at scale, repeated queries
    (let [t (take 40 (keys have))]
      (let [ls (for [tt t
                     :let [q (get have tt) t0 (System/nanoTime)]
                     ]
                 (do (n/neighbors idx q {:limit 10})
                     (/ (- (System/nanoTime) t0) 1e6)))]
        (println (format "LINEAR self-query p50 %.2f ms" (pct ls 0.5))))
      (let [hs (for [tt t
                     :let [q (get have tt) t0 (System/nanoTime)]]
                 (do (hnsw/knn g q {:k 10})
                     (/ (- (System/nanoTime) t0) 1e6)))]
        (println (format "HNSW   self-query p50 %.2f ms" (pct hs 0.5)))))))
