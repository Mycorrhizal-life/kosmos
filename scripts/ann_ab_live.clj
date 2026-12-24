(ns ann-ab-live
  "Fast A/B: ANN vs linear semantic ops on the LIVE fused cosmos.
   Read-only: cosmos restored from disk, sidecar loaded, nothing persisted
   (no state ref at all - facade called directly with pure args), query
   vectors are perturbed real embeddings so no embedder/network is touched."
  (:require [clojure.set :as set]
            [knowledgebase.facade :as f]
            [knowledgebase.noema :as n]
            [knowledgebase.noema.hnsw :as hnsw]
            [knowledgebase.store :as store]
            [knowledgebase.store.edn :as es]
            [knowledgebase.zetesis :as zetesis]))

(def ^:private cosmos-path "target/bench/regrow/cosmos.edn")

(defn- pct [xs p]
  (nth (sort xs) (long (* p (dec (count xs))))))

(defn- ms-of
  "Runs f n times, returns elapsed ms per run."
  [f n]
  (doall
   (for [_ (range n)]
     (let [t0 (System/nanoTime)]
       (f)
       (/ (- (System/nanoTime) t0) 1e6)))))

(defn -main []
  (let [kosmos  (store/restore (es/edn-store cosmos-path))
        side    (es/restore-sidecar (es/sidecar-path cosmos-path))
        model   (ffirst (:vectors side))
        have    (get (:vectors side) model)
        d       (count (val (first have)))
        _       (println "cosmos hyle:" (count (:hyle kosmos))
                         "| vectors:" (count have) "| dim:" d "(read-only run)")
        index   (zetesis/index-cosmos kosmos)

        anchors (vec (take 8 (shuffle (vec (keys have)))))
        noise   0.05
        query-of
        (fn [t]
          (mapv #(+ % (* noise (- (* 2 (Math/random)) 1))) (get have t)))

        search-linear
        (fn [q] (f/handle kosmos {:op :hyle.search
                                  :args {:mode "semantic" :query "bench"
                                         :vectors have :query-embedding q
                                         :index index}}))
        search-ann
        (fn [graph q] (f/handle kosmos {:op :hyle.search
                                        :args {:mode "semantic" :query "bench"
                                               :vectors have :query-embedding q
                                               :index index :ann graph}}))

        ;; ---- warmups (JIT + first-call norm rebuilds land here) ----
        _ (dotimes [_ 3] (search-linear (query-of (first anchors))))
        graph      (hnsw/build have {})
        _          (println "graph members:" (hnsw/member-count graph))
        _          (dotimes [_ 3] (search-ann graph (query-of (first anchors))))

        ;; ---- measured runs ----
        lin-search (mapcat (fn [t] (ms-of #(search-linear (query-of t)) 3)) anchors)
        ann-search (mapcat (fn [t] (ms-of #(search-ann graph (query-of t)) 3)) anchors)
        lin-similar
        (mapcat (fn [t] (ms-of #(f/handle kosmos {:op :hyle.similar
                                                  :args {:topos t :vectors have :limit 10}}) 3))
                anchors)
        ann-similar
        (mapcat (fn [t] (ms-of #(f/handle kosmos {:op :hyle.similar
                                                  :args {:topos t :vectors have
                                                         :limit 10 :ann graph}}) 3))
                anchors)

        ;; ---- recall check on the same perturbed-query protocol ----
        idx-n   (n/embed-index have)
        recalls
        (for [t anchors
              :let [q     (query-of t)
                    truth (set (mapv :topos (n/neighbors idx-n q {:limit 10})))
                    got   (set (mapv :topos (hnsw/knn graph q {:k 10})))]]
          (/ (double (count (set/intersection truth got)))
             (max 1 (min 10 (count truth)))))]

    (println)
    (println "| metric                            | linear |   HNSW | gain |")
    (println "|-----------------------------------|-------:|-------:|-----:|")
    (doseq [[m l a] [["semantic search p50 (ms)" (pct lin-search 0.5) (pct ann-search 0.5)]
                     ["semantic search p90 (ms)" (pct lin-search 0.9) (pct ann-search 0.9)]
                     ["similar       p50 (ms)" (pct lin-similar 0.5) (pct ann-similar 0.5)]
                     ["similar       p90 (ms)" (pct lin-similar 0.9) (pct ann-similar 0.9)]]]
      (println (format "| %-33s | %6.1f | %6.1f | %4.1fx |" m l a (/ l a))))
    (println)
    (println (format "recall@10 of ANN vs exact brute force: mean %.0f%%  min %.0f%%"
                     (* 100 (/ (reduce + recalls) (count recalls)))
                     (* 100 (apply min recalls))))
    (println "(linear path includes its per-call O(n*d) embed-index rebuild;")
    (println " first call for it costs ~900 ms cold - excluded by warmup.)"))
)
