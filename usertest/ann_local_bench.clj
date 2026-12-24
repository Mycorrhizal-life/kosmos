;; Offline ANN vs regular-cosine query benchmark (scratch, no HTTP, no persist).
;; Usage: clojure -M -e "(load-file \"usertest/ann_local_bench.clj\")"
;; Reads the warm sidecar named by SIDECAR env (default cosmos-1.edn.noema.edn).
(require '[knowledgebase.noema.hnsw :as hnsw])
(require '[knowledgebase.store.edn :as edn])

(def sidecar-path (or (System/getenv "SIDECAR")
                      "target/bench/cosmos-1.edn.noema.edn"))
(def model "nomic-embed-text")

(def sc (edn/restore-sidecar sidecar-path))
(def V (get-in sc [:vectors model]))            ; {topos [vec]}
(def n (count V))
(println "sidecar:" sidecar-path)
(println "vectors :" n "dim:" (count (val (first V))))

;; query = an existing vector (self-query: fair ANN vs brute-force comparison)
(def qpair (first V))
(def qvec (val qpair))
(def qtopos (key qpair))

;; ---- linear (regular cosine) reference -------------------------------
(defn dot [a b] (reduce + 0.0 (map * a b)))
(defn norm [v] (Math/sqrt (dot v v)))
(defn cos [q v] (let [nq (norm q) nv (norm v)] (/ (dot q v) (* nq nv))))

(defn linear-knn [k]
  (->> V
       (map (fn [[t v]] [t (cos qvec v)]))
       (sort-by (comp - second))
       (take k)
       vec))

;; ---- ANN build (one-time) --------------------------------------------
(println "building HNSW graph ...")
(def t0 (System/nanoTime))
(def g (hnsw/build V))
(def build-ms (/ (- (System/nanoTime) t0) 1e6))
(println (format "  build: %.1f ms   graph nodes: %d" build-ms (hnsw/member-count g)))

;; ---- steady-state timing ---------------------------------------------
(def N 60)
(def k 10)

(defn time-ms [f]
  (let [t0 (System/nanoTime)]
    (dotimes [_ N] (f))
    (/ (- (System/nanoTime) t0) 1e6 N)))

(def ann-ms (time-ms #(hnsw/knn g qvec {:k k})))
(def lin-ms (time-ms #(linear-knn k)))

;; recall check: overlap of top-k
(def ann-set (set (map :topos (hnsw/knn g qvec {:k k}))))
(def lin-set (set (map first (linear-knn k))))
(def recall (/ (count (clojure.set/intersection ann-set lin-set)) (double k)))

(println "------------------------------------------------------------------")
(printf "  regular cosine  (linear scan) : %.2f ms / query   (N=%d, k=%d)\n" lin-ms N k)
(printf "  ANN (HNSW knn)                : %.2f ms / query   (N=%d, k=%d)\n" ann-ms N k)
(printf "  speedup                       : %.1fx\n" (/ lin-ms ann-ms))
(printf "  recall@%d (ANN vs exact)      : %.2f\n" k recall)
(println "------------------------------------------------------------------")
(println "done.")
