;; E7 bench v2: instrumented heap vs mmap kernel race on real x1 tier.
(require '[knowledgebase.store.vecstore :as vs])

(def dir "target/bench/vecstore-x1")
(def model "nomic-embed-text")
(def manifest (vs/load-manifest (vs/segments-dir dir model)))
(def dim (:dim manifest))
(def idx (:index manifest))
(println :dim dim :entries (count idx))

(def seg-files
  (into {} (map (fn [s]
                  [(:file s) (vs/map-segment (str (vs/segments-dir dir model)
                                                  "/" (:file s)))])
                (:segments manifest))))

(def q (double-array (repeatedly dim #(Math/random))))

(defn heap-dot ^double [^doubles a]
  (let [^doubles qq q]
    (loop [i 0 acc 0.0]
      (if (< i (alength a))
        (recur (inc i) (+ acc (* (aget qq i) (aget a i))))
        acc))))

(def t0 (System/nanoTime))
(def heap-arrs
  (into {} (map (fn [[t {:keys [segment offset]}]]
                  [t (let [bb (get seg-files segment)]
                       (loop [i 0 acc (double-array dim)]
                         (if (< i dim)
                           (do (aset acc i (.getDouble ^java.nio.ByteBuffer
                                                       bb (+ (long offset) (* 8 i))))
                               (recur (inc i) acc))
                           acc)))]) idx)))
(def t-mat (- (System/nanoTime) t0))
(println :heap-materialize-ms (long (/ t-mat 1e6)) :vectors (count heap-arrs))

(def sample (vec (take 5000 (shuffle (keys idx)))))
(def pairs (mapv (fn [t] [t (get idx t)]) sample))
(println :sample-size (count sample) :pairs (count pairs))

;; ONE timed heap pass first
(def t1 (System/nanoTime))
(reduce (fn [_ t] (heap-dot (get heap-arrs t))) 0.0 sample)
(println :heap-one-pass-ms (double (/ (- (System/nanoTime) t1) 1e6)))

;; ONE timed mmap pass
(def t2 (System/nanoTime))
(reduce (fn [_ [t e]] (vs/mmap-dot (get seg-files (:segment e)) (long (:offset e)) q dim))
        0.0 pairs)
(println :mmap-one-pass-ms (double (/ (- (System/nanoTime) t2) 1e6)))

;; warm, then 10 passes each
(dotimes [_ 2]
  (reduce (fn [_ t] (heap-dot (get heap-arrs t))) 0.0 sample)
  (reduce (fn [_ [t e]] (vs/mmap-dot (get seg-files (:segment e)) (long (:offset e)) q dim))
          0.0 pairs))

(def t3 (System/nanoTime))
(dotimes [_ 3] (reduce (fn [_ t] (heap-dot (get heap-arrs t))) 0.0 sample))
(def heap-10 (- (System/nanoTime) t3))

(def t4 (System/nanoTime))
(dotimes [_ 3]
  (reduce (fn [_ [t e]] (vs/mmap-dot (get seg-files (:segment e)) (long (:offset e)) q dim))
          0.0 pairs))
(def mmap-10 (- (System/nanoTime) t4))

(println :heap-us-per-5000 (long (/ heap-10 1000 3))
         :mmap-us-per-5000 (long (/ mmap-10 1000 3))
         :ratio (double (/ mmap-10 heap-10)))
