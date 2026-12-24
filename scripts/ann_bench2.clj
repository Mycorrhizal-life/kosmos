(ns ann-bench2
  "Pure algorithmic A/B for roadmap-R1: identical cosmos + vector cache,
   one fixed synthetic query vector, so every measured millisecond is
   INDEX WORK (linear scan vs HNSW beam), not transport."
  (:require [clojure.edn :as edn]
            [clojure.set :as set]
            [knowledgebase.facade :as f]
            [knowledgebase.mcp :as mcp]
            [knowledgebase.noema.hnsw :as hnsw]
            [knowledgebase.store :as store]
            [knowledgebase.store.edn :as edn-store]))

(def ^:private cosmos-path "target/bench/regrow/cosmos.edn")

(defn- pct [xs p]
  (nth (sort xs) (long (* p (dec (count xs))))))

(defn- sem-search [ref have index qvec ann graph]
  (binding [mcp/*ann-enabled* ann]
    (let [args  (cond-> {:mode "semantic" :query "whatever"
                         :vectors have :query-embedding qvec :index index}
                  (and ann graph) (assoc :ann graph))
          resp  (f/handle (:cosmos @ref) {:op :hyle.search :args args})]
      (assert (= :ok (:status resp)) (pr-str resp))
      (:result resp))))

(defn -main []
  (let [side    (edn-store/restore-sidecar (edn-store/sidecar-path cosmos-path))
        model   (ffirst (:vectors side))
        have    (get (:vectors side) model)
        _       (println "model:" model "| vectors:" (count have)
                         "| dim:" (count (val (first have))))
        ref     (atom {:cosmos (store/restore (edn-store/edn-store cosmos-path))
                       :noema  {:model model
                                :embedder (fn [& _] (throw (ex-info "no net in bench" {})))
                                :sidecar-path nil
                                :vectors {model have}}})
        index   (:index (#'mcp/ensure-index! ref))
        d       (count (val (first have)))
        qvec    (vec (repeatedly d #(- (* 2 (Math/random)) 1)))
        n       20]

    ;; ----- linear baseline -----
    (let [ts (for [_ (range n)]
               (let [t0 (System/nanoTime)]
                 (sem-search ref have index qvec false nil)
                 (/ (- (System/nanoTime) t0) 1e6)))
          t0 (System/nanoTime)
          lin-res (sem-search ref have index qvec false nil)]
      (println (format "LINEAR  semantic p50 %.1f ms  p90 %.1f ms   (first %.1f)"
                       (pct ts 0.5) (pct ts 0.9) (/ (- (System/nanoTime) t0) 1e6)))

      ;; ----- HNSW path -----
      (binding [mcp/*ann-enabled* true]
        (let [{:keys [graph]} (#'mcp/ensure-ann! ref have)
              _               (println "ANN members:" (hnsw/member-count graph))
              ts2             (for [_ (range n)]
                                (let [t0' (System/nanoTime)]
                                  (sem-search ref have index qvec true graph)
                                  (/ (- (System/nanoTime) t0') 1e6)))
              ann-res         (sem-search ref have index qvec true graph)
              truth           (set (map :topos lin-res))
              got             (set (map :topos ann-res))]
          (println (format "HNSW    semantic p50 %.1f ms  p90 %.1f ms"
                           (pct ts2 0.5) (pct ts2 0.9)))
          (println (format "recall@10 vs linear: %.0f%% (%d common of %d)"
                           (* 100 (/ (double (count (set/intersection truth got)))
                                     (max 1 (min 10 (count truth)))))
                           (count (set/intersection truth got))
                           (count truth)))
          ;; similar through both paths
          (let [anchor (first (sort (keys have)))
                tl     (for [_ (range n)]
                         (let [tx0 (System/nanoTime)]
                           (f/handle (:cosmos @ref)
                                     {:op :hyle.similar
                                      :args {:topos anchor :vectors have :limit 10}})
                           (/ (- (System/nanoTime) tx0) 1e6)))]
            (binding [mcp/*ann-enabled* true]
              (let [{g' :graph} (#'mcp/ensure-ann! ref have)
                    ta          (for [_ (range n)]
                                  (let [tb0 (System/nanoTime)]
                                    (f/handle (:cosmos @ref)
                                              {:op :hyle.similar
                                               :args {:topos anchor :vectors have
                                                      :limit 10 :ann g'}})
                                    (/ (- (System/nanoTime) tb0) 1e6)))]
                (println (format "similar LINEAR p50 %.1f ms | HNSW p50 %.1f ms"
                                 (pct tl 0.5) (pct ta 0.5))))))))))
)
