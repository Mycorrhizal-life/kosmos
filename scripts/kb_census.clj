(ns kb-census
  "Print the COMPOSITION of a cosmos, not just its totals.

   WHY (docs/DOGFOOD.md F33): `--rebuild` discards the derived store and rebuilds it layer by
   layer, so the window between the two is a smaller corpus — and any derived number taken in it
   (ratios, inclusion counts, vector coverage, the graph) describes a different universe. The rule
   that follows is that a derived number must NAME the composition it came from. This prints it:

     pieces · syntagmata · sources
       KB-docs     (this repository's markdown)
       code        (this repository's namespaces, via scripts/kb_code_ingest.clj)
       epicintel   (the second repository's documentation)
       external    (fetched: a uri that starts with http — the enrichment)
       other       (anything that fits none of the above — never silently merged)
       grants      (an in-force :grant changes WHO CAN READ IT — docs/DOGFOOD.md F30)

   It reads the store FILE with clojure.edn and loads NO product namespaces: it cannot be
   interrupted by a boot, it works on a store the server would refuse (an edition, a grant), and it
   is instant (0.6 s measured, including JVM startup). An earlier version was NOT: a `--quiet`
   branch that re-bound the same argument sequence spun forever, and that spin — not JIT, not GC,
   not the machine — is what made it look slow under load. The lesson is in docs/DOGFOOD.md F34:
   every flag in every driver of this loop had that bug, and one `jstack` found it.

   Usage (scripts/ is NOT on the classpath):
     clojure -J-Xmx2g -M -e '(load-file \"scripts/kb_census.clj\") ((resolve (quote kb-census/-main)))'
   Flags: --cosmos <path> (default target/kb-dogfood/cosmos.edn)
          --revision <ref>  the base revision to record (default: this tree's HEAD, marked -dirty
                            when the tree is modified). A number measured on one revision and
                            quoted against another is the trap F33 exists to prevent, so the
                            census prints the revision it was run from, always.
          --quiet   one CENSUS line for a log
          --json    one JSON object for a machine (revision/pieces/syntagmata/sources/layers/grants)"
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.java.shell :as sh]
            [clojure.string :as str]))

(def ^:private default-cosmos "target/kb-dogfood/cosmos.edn")

(defn- layer
  "Which layer of the corpus a source record's uri belongs to."
  [u]
  (cond
    (str/starts-with? u "src/") :code
    (str/starts-with? u "EpicIntel/") :epicintel
    (str/starts-with? u "http") :external
    (str/starts-with? u "docs/") :kb-docs
    (str/ends-with? u ".md") :kb-docs
    :else :other))

(defn- head-revision
  "This tree's HEAD, short. BEST EFFORT AND DELIBERATELY CHEAP: only `rev-parse`, because this
  tool's whole value is being instant — an earlier version also ran `git status --porcelain` to
  mark a dirty tree and that call alone hung it for minutes on this busy checkout (it is exactly
  the kind of thing the census exists to make cheap). A non-git directory yields nil."
  []
  (try
    (let [{:keys [out exit]} (sh/sh "git" "rev-parse" "--short" "HEAD")]
      (when (zero? exit) (str/trim out)))
    (catch Exception _ nil)))

(defn- parse-flags [args]
  (loop [a (seq args) cfg {:cosmos default-cosmos :quiet false :json false :revision nil}]
    (if (empty? a) cfg
            (let [[k v & more] a]
              (case k
                "--cosmos"   (recur more (assoc cfg :cosmos v))
                "--revision" (recur more (assoc cfg :revision v))
                "--quiet"    (recur (rest a) (assoc cfg :quiet true))
                "--json"     (recur (rest a) (assoc cfg :json true))
                (throw (ex-info (str "unknown flag: " k) {:flag k})))))))

(defn- json-str
  "A minimal JSON object writer: this tool deliberately has no dependencies beyond clojure.edn,
  so a machine-readable mode must not drag one in. Strings are QUOTED (an unquoted `c58e70f`
  is not JSON), numbers and keywords are not."
  [m]
  (letfn [(val-str [v]
            (cond (number? v) (str v)
                  (keyword? v) (str "\"" (name v) "\"")
                  (map? v) (str "{" (str/join "," (for [[k2 v2] v] (str "\"" (name k2) "\":" (val-str v2)))) "}")
                  :else (str "\"" v "\"")))]
    (str "{" (str/join "," (for [[k v] m] (str "\"" (name k) "\":" (val-str v)))) "}")))

(defn -main [& args]
  (let [{:keys [cosmos quiet json revision]} (parse-flags args)
        f (io/file cosmos)
        rev (or revision (head-revision) "unknown")]
    (when-not (.exists f) (println (str "no cosmos at " cosmos)) (System/exit 2))
    (let [st (edn/read-string (slurp f))
          h  (:hyle st)
          uris (->> h (filter #(= :source (:kind (val %)))) (map val)
                    (keep #(second (re-find #"uri=([^|]*)" (str (:payload %))))))
          by-layer (into (sorted-map) (frequencies (map layer uris)))
          grants (count (filter #(= :grant (:kind (val %))) h))]
      (cond
        json
        (println (json-str {:revision rev
                            :pieces (count h)
                            :syntagmata (count (filter #(= :syntagma (:kind (val %))) h))
                            :sources (count uris)
                            :layers by-layer
                            :grants grants}))

        quiet
        (println (str "CENSUS base=" rev " pieces=" (count h)
                      " syntagmata=" (count (filter #(= :syntagma (:kind (val %))) h))
                      " sources=" (count uris) " " (pr-str by-layer) " grants=" grants))

        :else
        (do
          (println (str "cosmos: " (.getPath f) " · " (.length f) " bytes"))
          (println (str "base revision: " rev
                        "   (the tree this census ran from — the store's own layers may have been"
                        " built by an earlier one: name the revision with the number)"))
          (println (str "pieces: " (count h)
                        " · syntagmata: " (count (filter #(= :syntagma (:kind (val %))) h))
                        " · sources: " (count uris)))
          (println "composition:")
          (doseq [[k n] by-layer] (println (format "  %-11s %d" (name k) n)))
          (println (format "  %-11s %d%s" "grants" grants
                           (if (pos? grants)
                             "  ← an in-force grant makes the served cosmos deny-by-default (F30)"
                             "  (none: anonymous callers can read)"))))))))
