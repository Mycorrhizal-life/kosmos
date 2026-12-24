(ns epicintel-map
  "Read-only structural cartography of the EpicIntel layer inside
   target/bench/regrow/cosmos.edn. Syndesmoi were tied at HYLE level
   (code pieces carry :path); arrangements nest syntagmata."
  (:require [clojure.string :as str]
            [knowledgebase.store :as store]
            [knowledgebase.store.edn :as edn-store]
            [knowledgebase.cosmos :as c]))

(def ^:private k (store/restore (edn-store/edn-store "target/bench/regrow/cosmos.edn")))

(defn- piece-at [t] (c/hyle-at k t))

(def ^:private code-pieces
  (->> (:hyle k)
       (filter #(= :code (:kind (val %))))
       (mapv key)))

(def ^:private rel->topos
  (into {}
        (comp (map #(:path (piece-at %)))
              (remove nil?)
              (map (fn [p] [p (first (filter #(= p (:path (piece-at %))) code-pieces))])))
        code-pieces))

(defn- has-rel? [t] (some? (:path (piece-at t))))

(defn- label-of [t]
  (let [p (piece-at t)]
    (or (:path p)
        (first (str/split-lines (str (:payload p))))
        (:title p)
        (subs t 0 10))))

(def ^:private doc-syntagmata
  (filter #(= :syntagma (:kind (val %))) (:hyle k)))

(defn- size-tag [t]
  (let [kids (:sequence (piece-at t))]
    (if (pos? (count kids))
      (str " {" (count kids) "}")
      (let [src (first kids)]
        (if-some [p (and src (piece-at src))]
          (str " [" (or (:lang p) "?") "]")
          "")))))

(defn- short-name ^String [^String s]
  (cond
    (str/ends-with? s "- whole repository") "* EPICINTEL REPO *"
    :else s))

(defn- render-tree []
  (println)
  (println "==========================================================")
  (println "        EPICINTEL SYNTAGMA TREE (arrangement nesting)")
  (println "==========================================================")
  (let [repo (some (fn [[t p]]
                     (when (= "EpicIntel - whole repository" (:title p)) t))
                   doc-syntagmata)]
    (when repo
      (letfn [(walk [t indent prefix last?]
                (let [docs (filter #(= :syntagma (:kind (piece-at %)))
                                   (:sequence (piece-at t)))]
                  (println (str indent prefix (short-name (:title (piece-at t))) (size-tag t)))
                  (doseq [kt docs]
                    (walk kt
                          (str indent (if last? "     " "|     "))
                          "+-- "
                          false))))]
        (walk repo "" "" true)))))

(defn- fmt-set [s]
  (if (empty? s) "(none)"
      (str/join ", " (map (fn [t] (or (:path (piece-at t)) (label-of t)))
                          (take 6 s)))))

(defn- arc-summary []
  (let [code-set (set code-pieces)
        arcs     (for [[f ts] (:links-fwd k)
                       t ts]
                   [f t])
        code-arcs (filter (fn [[f t]] (or (code-set f) (code-set t))) arcs)]
    code-arcs))

(defn- direction-maps []
  (println)
  (println "==========================================================")
  (println "      ADJACENCY BY DIRECTION (EpicIntel layer)")
  (println "==========================================================")

  ;; 1. import graph - three hub modules
  (println)
  (println "--- SYNDESMOS forward+back - import graph ---")
  (doseq [hub ["epicintel/app.py"
               "epicintel/transforms/dns.py"
               "epicintel/model/graph.py"]]
    (let [t (get rel->topos hub)]
      (println (format "* %s" hub))
      (println (format "    imports (%d): %s"
                       (count (c/links-from k t))
                       (fmt-set (c/links-from k t))))
      (println (format "    importers+tests (%d): %s"
                       (count (c/backlinks-of k t))
                       (fmt-set (c/backlinks-of k t))))))

  ;; 2. test mirrors
  (println)
  (println "--- SYNDESMOS - test mirrors (sample) ---")
  (doseq [rel (sort (filter #(str/starts-with? % "tests/") (keys rel->topos)))]
    (let [t (get rel->topos rel)]
      (println (format "* %-38s ==> %s" rel (fmt-set (c/links-from k t))))))

  ;; 3. concept dossiers wiring
  (println)
  (println "--- CONCEPT DOSSIERS -> code files touched ---")
  (let [dossiers (filter #(and (= :code (:kind (val %)))
                               (= "epicintel-analysis" (get-in (val %) [:demiourgos :name])))
                         (:hyle k))]
    (doseq [[t p] (sort-by #(first (str/split-lines (str (:payload (val %))))) dossiers)]
      (println (format "* %-24s wires %2d files; co-concept links %d"
                       (first (str/split-lines (str (:payload p))))
                       (count (c/links-from k t))
                       (count (c/backlinks-of k t))))))

  ;; 4. bridges into the pre-existing corpus layer
  (println)
  (println "--- BRIDGES into pre-existing corpus dossiers ---")
  (let [old-dossiers (filter (fn [[t p]]
                               (and (= :payload (:kind p))
                                    (str/includes? (str (:payload p)) "entity dossier:")
                                    (pos? (count (c/links-from k t)))))
                             (:hyle k))]
    (doseq [[t p] old-dossiers]
      (let [code-tgts (filter has-rel? (c/links-from k t))]
        (when (seq code-tgts)
          (println (format "* %-34s ==> %s"
                           (first (str/split-lines (str (:payload p))))
                           (str/join ", " (map #(:path (piece-at %)) code-tgts))))))))

  ;; 5. methexis
  (println)
  (println "--- METHEXIS - Code Atlas anthology ---")
  (let [atlas (some (fn [[t p]]
                      (when (= "Code Atlas (EpicIntel roots)" (:title p)) t))
                    doc-syntagmata)]
    (doseq [ref (:sequence (piece-at atlas))]
      (let [origin (piece-at (:source (piece-at ref)))]
        (println (format "* transclusion => «%s»" (or (:path origin) (:title origin)))))))

  ;; 6. ekdosis
  (println)
  (println "--- EKDOSEIS on code hyle ---")
  (let [forks (filter #(seq (c/alternatives-of k %)) code-pieces)]
    (if (seq forks)
      (doseq [f forks] (println "* alternates under" (:path (piece-at f))))
      (println "(none - code layer is first-edition throughout; versions live in corpus layer)")))

  ;; 7. summary numbers
  (println)
  (println "--- LAYER SUMMARY ---")
  (println (format "* EpicIntel :code pieces ......... %d" (count code-pieces)))
  (println (format "* arcs touching the code layer .. %d" (count (arc-summary)))))

(defn -main []
  (render-tree)
  (direction-maps)
  (println)
  (println "map complete"))
