(ns knowledgebase.architecture-test
  "Executable architecture assertions (post-retirement edition).

  The Java core is GONE: src/ contains only Clojure. These rules keep it
  that way and enforce the elasticity boundary on the Clojure side."
  (:require [clojure.test :refer [deftest is testing]]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [knowledgebase.cosmos :as cosmos]))

;; --- Rule RETIRE: no Java sources anywhere ----------------------------------
(deftest java-remains-retired
  (let [java-files (->> (file-seq (io/file "src"))
                        (filter #(and (.isFile %) (str/ends-with? (.getName %) ".java"))))]
    (is (empty? java-files)
        (str "Java crept back into the tree: "
             (str/join ", " (map (memfn getPath) java-files))))))

;; --- Rule DIP/E: I/O lives ONLY in adapter namespaces ------------------------
(def adapter-namespaces
  "Path prefixes of the only core namespaces allowed to touch files/network:
  everything under store/ is an Apeiron backend, facade/ and transport/ are
  protocol adapters."
  #{"store/" "facade" "transport/"})

(defn- clj-sources []
  (->> (file-seq (io/file "src/clojure"))
       (filter #(and (.isFile %) (str/ends-with? (.getName %) ".clj")))))

(deftest clojure-core-confines-io-to-adapters
  (let [violations
        (for [f   (clj-sources)
              :let [path (str/replace (.getPath f) "src/clojure/" "")
                    s    (slurp f)]
              :when (and (not (some #(re-find (re-pattern (java.util.regex.Pattern/quote %)) path)
                                    adapter-namespaces))
                         (or (re-find #"clojure\.java\.io|com\.sun\.net\.httpserver|java\.net\." s)
                             (re-find #"\(spit |\(slurp " s)))]
          path)]
    (is (empty? violations)
        (str "Non-adapter Clojure core performs I/O (goal-a violation): "
             (str/join ", " violations)))))

;; --- Rule ADP: acyclic namespace dependency graph ----------------------------
(defn- ns-name-of [source]
  (second (re-find #"\(ns\s+([\w.\-]+)" source)))

(defn- requires-from-core [source]
  (->> (re-seq #"\[knowledgebase[\w.\-]*\s*:as\s+(\S+)\]" source)
       (map second)
       set))

(defn- alias->ns-map [source]
  (into {}
        (for [[full as] (re-seq #"\[(knowledgebase[\w.\-]+)\s*:as\s+(\S+)\]" source)]
          [(symbol as) (symbol full)])))

(defn- namespace-graph []
  (reduce (fn [g f]
            (let [src (slurp f)
                  me  (ns-name-of src)
                  am  (alias->ns-map src)]
              (if me
                (assoc g me (set (for [[a n] am
                                       :when (and (not= n me)
                                                  (not (= "knowledgebase.topos" (str n))))]
                                   n)))
                g)))
          {}
          (clj-sources)))

(defn- cyclic? [graph]
  (letfn [(dfs [node path visited]
            (cond
              (some #{node} path) [:cycle node]
              (visited node) nil
              :else (some #(dfs % (conj path node) (conj visited node))
                          (get graph node))))]
    (some #(dfs % [] #{}) (keys graph))))

(deftest namespace-dependencies-are-acyclic
  (testing "ADP: no require cycles between knowledgebase namespaces"
    (is (nil? (cyclic? (namespace-graph)))
        (str "Namespace cycle detected in: " (pr-str (namespace-graph))))))

;; --- Universe isolation is structural ----------------------------------------
;; With plain data there is no singleton to isolate: every cosmos value is
;; independent by construction (covered by cosmos/syntagma tests).

;; --- Rule BOOT: the boot boundary loads every identity-recipe datatype -------
;; A datatype registers its identity recipe (a `topos-of` defmethod) in its OWN
;; namespace. `knowledgebase.demiourgia` is the single load point shared by
;; every entrypoint (both `facade` and `mcp` require it), so a datatype missing
;; from demiourgia's :require list means the boot boundary never registers that
;; recipe — stored records of the kind then fall back to :default for
;; derivation, verification and rendering. This scan reads SOURCE TEXT, so it is
;; order-independent by construction (unlike an assertion on the JVM-global
;; multimethod table, which any earlier-loading test namespace satisfies).

(defn- identity-recipe-namespaces
  "Namespaces whose source registers a `topos-of` identity recipe."
  []
  (->> (clj-sources)
       (filter #(re-find #"\(defmethod\s+[^\s()]*topos-of\b" (slurp %)))
       (keep (comp symbol ns-name-of slurp))
       set))

(defn- required-core-namespaces
  "Full knowledgebase.* namespace names named in `source`'s require form,
  aliased ([ns :as x]) or side-effect ([ns])."
  [source]
  (->> (re-seq #"\[(knowledgebase[\w.\-]+)" source)
       (map (comp symbol second))
       set))

(deftest boot-boundary-loads-every-datatype-that-registers-an-identity-recipe
  (let [datatypes (identity-recipe-namespaces)
        loaded    (required-core-namespaces
                   (slurp (io/file "src/clojure/knowledgebase/demiourgia.clj")))
        missing   (remove loaded datatypes)]
    (is (seq datatypes) "the scan found the identity recipes")
    (is (contains? loaded 'knowledgebase.types.adoption)
        "the scan reads demiourgia's require list")
    (is (empty? missing)
        (str "a datatype namespace registers an identity recipe but is NOT"
             " loaded by knowledgebase.demiourgia, the boot boundary shared by"
             " facade and mcp: " (str/join ", " (sort (map str missing)))))))
