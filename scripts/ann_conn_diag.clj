(ns ann-conn-diag
  "Structural check: is the HNSW layer-0 graph fully reachable from :entry?
   Degree stats + component analysis over the real x1 cache."
  (:require [clojure.edn :as edn]
            [clojure.set :as set]
            [knowledgebase.noema.hnsw :as hnsw]))

(def ^:private sidecar "target/bench/cosmos-1.edn.noema.edn")

(defn -main []
  (let [side    (edn/read-string (slurp sidecar))
        vectors (if (contains? side :vectors) (:vectors side) side)
        model   (ffirst vectors)
        have    (into {} (get vectors model))
        _       (do (println "building...") (flush))
        g       (hnsw/build have {})
        adj0    (get (:adj g) 0 {})
        members (hnsw/members g)]
    ;; self-degree
    (let [degs (for [t members] (count (get adj0 t)))
          degs (sort degs)]
      (println "layer-0 degrees: min" (first degs)
               " p10" (nth degs (long (* 0.1 (dec (count degs)))))
               " median" (nth degs (quot (count degs) 2))
               " max" (last degs))
      (println "zero-degree nodes:" (count (filter zero? degs))))
    ;; reachability from :entry
    (loop [seen #{(:entry g)} frontier [(:entry g)]]
      (if-some [x (first frontier)]
        (recur (into seen (get adj0 x))
               (into (rest frontier) (remove seen (get adj0 x))))
        (do
          (println "reachable:" (count seen) "of" (count members)
                   "| UNREACHABLE:" (- (count members) (count seen)))
          ;; sample unreachable
          (println "sample unreachable:"
                   (vec (take 8 (set/difference members seen)))))))))
