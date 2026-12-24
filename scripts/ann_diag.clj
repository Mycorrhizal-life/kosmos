(ns ann-recall-diag
  "Why is x1 recall low? (a) ef sensitivity, (b) tie analysis - whether
   'missed' truth neighbors share ~the same cosine as kept ones (near-
   duplicate clusters make strict set-overlap punish an equally-good
   neighborhood)."
  (:require [clojure.edn :as edn]
            [clojure.set :as set]
            [knowledgebase.noema :as n]
            [knowledgebase.noema.hnsw :as hnsw]))

(def ^:private sidecar "target/bench/cosmos-1.edn.noema.edn")

(defn- pct [xs p]
  (nth (sort xs) (long (* p (dec (count xs))))))

(defn -main []
  (println "loading + building...") (flush)
  (let [side    (edn/read-string (slurp sidecar))
        vectors (if (contains? side :vectors) (:vectors side) side)
        model   (ffirst vectors)
        have    (into {} (get vectors model))
        idx     (n/embed-index have)
        t0      (System/nanoTime)
        g       (hnsw/build have {})
        _       (println (format "built %d in %.0f s" (hnsw/member-count g)
                                 (/ (- (System/nanoTime) t0) 1e9)))
        r       (java.util.Random. 3)
        anchors (vec (take 100 (shuffle (vec (keys have)))))
        exact   n/dot

        sig-fn  (fn [v] (mapv #(Math/round (* % 1e6)) v))
        dup-groups
        (let [sigs (atom {})]
          (doseq [[t v] have]
            (swap! sigs update (mapv #(Math/round (* % 1e6)) v) conj t))
          (filter #(> (count (val %)) 1) @sigs))]
        _       (println (format "nodes=%d distinct=%d near-dup groups=%d (%d nodes)"
                                 (count have)
                                 (count (distinct (map (comp sig-fn val) have)))
                                 (count dup-groups)
                                 (reduce #(+ %1 (count (val %2))) 0 dup-groups)))

    ;; self-query recall + score-gap under increasing beam
    (doseq [ef [64 128 256 512]]
      (let [recalls    (atom [])
            gap-stats  (atom [])
            own-missed (atom 0)]
        (doseq [t anchors]
          (let [q     (get have t)
                truth (n/neighbors idx q {:limit 10})
                got   (hnsw/knn g q {:k 10 :ef ef})
                tg    (set (map :topos truth))
                gg    (set (map :topos got))
                rec   (/ (double (count (set/intersection tg gg))) 10)]
            (when-not (contains? gg t)
              (swap! own-missed inc))
            (swap! recalls conj rec)
            ;; quality gap: worst returned score vs best missed-truth score
            (let [best-ret (:score (apply max-key :score got))
                  best-miss (or (->> truth
                                     (remove #(contains? gg (:topos %)))
                                     (map :score)
                                     seq)
                                [nil])
                  bm       (first best-miss)]
              (when bm
                (swap! gap-stats conj (- best-ret bm))))))
        (println
         (format "ef=%4d recall@10 mean %.1f%% p10 %.1f%% min %.1f%% | own-node missed %d/100 | mean(bestRet-bestMissedGap) %.5f"
                 ef
                 (* 100 (/ (reduce + @recalls) (count @recalls)))
                 (* 100 (pct @recalls 0.1))
                 (* 100 (apply min @recalls))
                 @own-missed
                 (if (seq @gap-stats)
                   (/ (reduce + @gap-stats) (count @gap-stats))
                   Double/NaN)))))))
