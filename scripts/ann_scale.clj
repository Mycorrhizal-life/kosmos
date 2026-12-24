(ns ann-scale
  "ANN-vs-linear scaling sweep across the REAL cached vector tiers on disk
   (mcp_bench's grown corpus): regrow 581 -> cosmos-1 ~7k -> cosmos-2 ~14k
   -> cosmos-4 ~28k. One JVM, sequential tiers, index work only:

   - LINEAR = knowledgebase.noema semantics as the facade uses it today:
     embed-index (norms REBUILT EVERY CALL) + neighbors scan.
   - HNSW   = prebuilt knowledgebase.noema.hnsw graph (build timed here,
     amortized in practice thanks to the persisted sidecar envelope).
   - Query vectors are PERTURBED REAL embeddings (5% noise) - no network,
     nothing mutated or persisted anywhere."
  (:require [clojure.edn :as edn]
            [clojure.set :as set]
            [knowledgebase.noema :as n]
            [knowledgebase.noema.hnsw :as hnsw]))

(def ^:private tiers
  [["regrow/fused"  "target/bench/regrow/cosmos.edn.noema.edn"]
   ["tier-7k"       "target/bench/cosmos-1.edn.noema.edn"]
   ["tier-14k"      "target/bench/cosmos-2.edn.noema.edn"]
   ["tier-28k"      "target/bench/cosmos-4.edn.noema.edn"]])

(def ^:private noise 0.05)
(def ^:private k 10)
(def ^:private anchors-n 8)

(defn- pct [xs p]
  (nth (sort xs) (long (* p (dec (count xs))))))

(defn- load-vectors
  "Sidecar file -> single model's {topos (vector-of-doubles)}. Releases the
  parsed EDN promptly by converting eagerly."
  [path]
  (let [side    (edn/read-string (slurp path))
        ;; R1 envelope or legacy bare map:
        vectors (if (and (map? side) (contains? side :vectors))
                  (:vectors side)
                  side)
        model   (ffirst vectors)]
    [model (into {} (map (fn [[t v]] [t (vec v)])) (get vectors model))]))

(defn- timed-ms ^double [f]
  (let [t0 (System/nanoTime)] (f) (/ (- (System/nanoTime) t0) 1e6)))

(defn- bench-tier [label path]
  (println)
  (println "== tier" label "loading" path "==")
  (flush)
  (let [[model have] (load-vectors path)
        d            (count (val (first have)))
        _            (println "   model:" model "| vectors:" (count have) "| dim:" d)
        _            (flush)

        idx-n   (delay (n/embed-index have))
        r       (java.util.Random. (hash label))

        query-of (fn [t]
                   (mapv #(+ % (* noise (- (* 2 (.nextDouble r)) 1)))
                         (get have t)))
        anchors  (vec (take anchors-n (shuffle (vec (keys have)))))

        linear-query
        (fn [q] (n/neighbors @idx-n q {:limit k}))
        ann-query
        (fn [g q] (hnsw/knn g q {:k k}))

        ;; ---- build (sorted keys => deterministic levels) ----
        build-s (/ (timed-ms #(def graph (hnsw/build have {}))) 1000.0)
        _       (println (format "   HNSW built %d members in %.1f s"
                                 (hnsw/member-count graph) build-s))
        _       (flush)

        ;; ---- warmups ----
        _       (dotimes [_ 2] (linear-query (query-of (first anchors))))
        _       (dotimes [_ 2] (ann-query graph (query-of (first anchors))))

        ;; ---- measured: 3 runs x anchors ----
        lin-runs  (doall
                   (for [t anchors, _r (range 3)] (timed-ms #(linear-query (query-of t)))))
        ann-runs  (doall
                   (for [t anchors, _r (range 3)] (timed-ms #(ann-query graph (query-of t)))))
        lp50 (pct lin-runs 0.5)  lp90 (pct lin-runs 0.9)
        ap50 (pct ann-runs 0.5)  ap90 (pct ann-runs 0.9)

        ;; ---- recall@10 vs exact brute force ----
        recalls (for [t anchors
                      :let [q     (query-of t)
                            truth (set (mapv :topos (n/neighbors @idx-n q {:limit k})))
                            got   (set (mapv :topos (ann-query graph q)))]]
                  (/ (double (count (set/intersection truth got)))
                     (max 1 (min k (count truth)))))
        rmean (* 100 (/ (reduce + recalls) (count recalls)))
        rmin  (* 100 (apply min recalls))]

    {:label label :nvectors (count have) :dim d :build-s build-s
     :lp50 lp50 :lp90 lp90 :ap50 ap50 :ap90 ap90
     :gain-p50 (/ lp50 ap50) :gain-p90 (/ lp90 ap90)
     :recall-mean rmean :recall-min rmin}))

(defn -main []
  (let [rows (doall (keep #(try (bench-tier (first %) (second %))
                                (catch Exception e
                                  (println "   TIER FAILED:" (.getMessage e)) nil))
                          tiers))]
    (println)
    (println "=== ANN scaling on real vector caches (index-work only) ===")
    (println)
    (println (format "| %-13s | %7s | %8s | %8s | %8s | %8s | %5s | %5s | %7s |"
                     "vectors" "build-s" "lin p50" "lin p90" "ann p50" "ann p90"
                     "x p50" "x p90" "recall"))
    (println "|-----------------|---------|----------|----------|----------|----------|-------|-------|------------|")
    (doseq [{:keys [label nvectors build-s lp50 lp90 ap50 ap90 gain-p50 gain-p90
                    recall-mean recall-min]} rows]
      (println (format "| %-13s | %7.1f | %8.1f | %8.1f | %8.1f | %8.1f | %4.1fx | %4.1fx | %4.0f/%3.0f%% |"
                       (str label " (" nvectors ")") build-s
                       lp50 lp90 ap50 ap90
                       gain-p50 gain-p90
                       recall-mean recall-min)))
    (println)
    (println "(ms; linear rebuilds embed-index norms every call per today's facade;")
    (println " recall = mean/min ANN@10 vs exact brute force over 8 perturbed-real")
    (println " queries at default ef=max(64,k); raise :ef for higher floor.)")))
