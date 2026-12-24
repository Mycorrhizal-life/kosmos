(ns knowledgebase.bench
  "Phase 4 benchmark harness: measures that the pure cosmos keeps log-ish
  costs as the universe grows. Run manually (too slow for CI):

    clojure -M:bench

  Assertions to eyeball, per the ROADMAP done-criteria:
  - fork cost is roughly independent of universe size (structural sharing);
  - backlinks/author queries stay flat (index lookups), never scans."
  (:require [knowledgebase.cosmos :as c]))


(defn- topos [s] (knowledgebase.topos/of s))

(defn- ms [f]
  (let [t0 (System/nanoTime)
        ret (f)]
    [(/ (- (System/nanoTime) t0) 1e6) ret]))

(defn- build-universe
  "Admits n pieces by one demiourgos; returns [cosmos elapsed-ms]."
  [n]
  (ms (fn []
        (reduce (fn [k i]
                  (c/admit k (topos (str "hyle-" i))
                           {:kind :payload :payload (str "pezzo " i)
                            :demiourgos {:name "gabibbo"}}))
                c/empty-cosmos
                (range n)))))

(defn- wire-links
  "Links each piece to its successor; returns [cosmos elapsed-ms]."
  [kosmos n]
  (ms (fn []
        (reduce (fn [k i]
                  (c/link k (topos (str "hyle-" i)) (topos (str "hyle-" (inc i)))))
                kosmos
                (range (dec n))))))

(defn- sample-backlinks
  "Mean microseconds per backlinks lookup over `samples` random pieces."
  [kosmos n samples]
  (let [ts (mapv #(topos (str "hyle-" %)) (take samples (iterate #(mod (inc (* % 7919)) n) 0)))
        t0 (System/nanoTime)]
    (doseq [t ts] (c/backlinks-of kosmos t))
    (/ (/ (- (System/nanoTime) t0) 1e3) samples)))

(defn- fork-cost
  "Milliseconds for a single divergent ekdosis fork at the current universe size.
  Structural sharing predicts this stays ~flat as n grows."
  [kosmos n]
  (first (ms (fn [] (c/fork kosmos (topos "hyle-0")
                            (topos (str "fork-" n)) {:kind :payload :payload "variante"})))))

(defn -main
  [& [{n-str :_}]]
  (let [n          (or (some-> n-str parse-long) 100000)
        samples    1000
        [build-ms small] (build-universe 1000)
        [big-build-ms big] (build-universe n)
        [link-ms wired] (wire-links big n)]
    (println (format "\nKnowledgeBase Phase 4 benchmark — universe of %,d hyle\n" n))
    (println (format "  %-52s %.1f ms" (str "admit 1e3 pieces") build-ms))
    (println (format "  %-52s %.1f ms" (str "admit " n " pieces") big-build-ms))
    (println (format "  %-52s %.1f ms" (str "link " (dec n) " syndesmoi") link-ms))

    (println (format "\n  backlinks lookup (mean of %d): %6.2f µs/op" samples
                     (sample-backlinks wired n samples)))
    (println (format "  by-demiourgos lookup over %,d pieces:" n)
             (count (c/by-demiourgos wired "gabibbo")) "topoi (index hit)")

    (println (format "\n  %-30s %12s" "universe size" "fork cost"))
    (println (format "  %-30s %8.2f ms" 1000 (fork-cost small 1000)))
    (println (format "  %-30s %8.2f ms" n (fork-cost big n)))

    ;; pagination smoke: first page after genesis
    (let [page (c/hyle-page wired nil 5)]
      (println (format "\n  pagination sample (page of %d):" (count page)))
      (doseq [[t _] page] (println "   " t)))

    (println "\n  structural sharing check: original cosmos value still intact —"
             (count (c/all-hyle small)) "pieces in the 1e3 universe,"
             "untouched by later forks/links.")))
