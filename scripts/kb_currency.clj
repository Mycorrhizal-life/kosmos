(ns kb-currency
  "Print whether a derived cosmos is CURRENT with the tree it was built from.

   WHY (missions/workstreams/slices/06-corpus/SPEC.md, mini-requirement 1): the corpus seat's claim
   every cycle is 'the store is current with the tree'. Until this tool that claim was prose — a seat
   asserted it, or named the documents it believed had landed after the docs layer's read. The
   `base=` a census prints cannot answer it either: it is the revision the CENSUS ran from, not the
   revision the store's layers read.

   The check is EXACT and cheap because the docs layer records the right fact. F7
   (docs/DOGFOOD.md) made a `:source` record's `:retrieved-at` the committer instant of the last
   commit that touched the path, so for a tracked document:

     current  <=>  the store's retrieved-at  ==  `git log -1 --format=%ct -- <path>`

   Any difference means the file changed AFTER the layer read it, so the store holds an older
   revision of that document. A path git cannot answer for (untracked, ignored, outside the
   repository) is reported as UNTRACKED rather than counted stale: a silent fallback is the class of
   bug this loop keeps fixing, and 'no answer' is not 'changed'.

   It reads the store FILE with clojure.edn and loads NO product namespaces, exactly like
   `scripts/kb_census.clj`: it cannot be interrupted by a boot, it works on a store the server would
   refuse, and it is instant (54 git calls on this corpus).

   Usage (scripts/ is NOT on the classpath, and every flag goes INSIDE the form — F40):
     clojure -M -e '(load-file \"scripts/kb_currency.clj\") ((resolve (quote kb-currency/-main)))'
   Flags: --cosmos <path> (default target/kb-dogfood/cosmos.edn)
          --revision <ref>  the base revision to record (default: this tree's HEAD)
          --quiet   one CURRENCY line for a log
          --json    one JSON object for a machine"
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.java.shell :as sh]
            [clojure.string :as str])
  (:import (java.time Instant)))

(def ^:private default-cosmos "target/kb-dogfood/cosmos.edn")

(defn- head-revision
  "BEST EFFORT AND DELIBERATELY CHEAP — the census learned this the expensive way (F34's neighbour):
  only `rev-parse`, never `git status`, which can hang this busy checkout for minutes."
  []
  (try
    (let [{:keys [out exit]} (sh/sh "git" "rev-parse" "--short" "HEAD")]
      (when (zero? exit) (str/trim out)))
    (catch Exception _ nil)))

(defn- repo-path?
  "A uri the working tree can be asked about: a relative path that exists. `http…` (fetched) and
  `EpicIntel/…` (the second repository) are outside this tree, and a missing file is not a
  currency question at all."
  [u]
  (and (string? u)
       (not (str/starts-with? u "http"))
       (not (str/starts-with? u "EpicIntel/"))
       (.exists (io/file u))))

(defn- recorded-instant
  "`git log -1 --format=%ct -- <path>` as the ISO instant the docs layer records, or nil when git
  cannot answer (untracked, ignored, outside the repository). Absolute paths are NOT used here:
  the driver passes canonical paths because git resolves a pathspec from the repository root, but
  this tool runs from the root like every other driver in `scripts/`."
  [u]
  (try
    (let [{:keys [out exit]} (sh/sh "git" "log" "-1" "--format=%ct" "--" u)
          secs (when (zero? exit) (parse-long (str/trim out)))]
      (when secs (str (Instant/ofEpochSecond secs))))
    (catch Exception _ nil)))

(defn- source-records
  "Every `:source` piece as `{:topos :uri :retrieved-at}`. The payload is the digest-covered record
  (`source|format=…|license=…|retrieved-at=…|uri=…`), so the reading is taken from the recipe
  itself and not from a side map that a merge could drop."
  [cosmos]
  (for [[topos piece] (:hyle cosmos)
        :when (= :source (:kind piece))
        :let [payload (str (:payload piece))
              uri (second (re-find #"uri=([^|]*)" payload))
              at (second (re-find #"retrieved-at=([^|]*)" payload))]
        :when uri]
    {:topos topos :uri uri :retrieved-at at}))

(defn- classify [{:keys [uri retrieved-at]}]
  (if-not (repo-path? uri)
    {:uri uri :store retrieved-at :tree nil :state :outside}
    (let [tree (recorded-instant uri)]
      (cond
        ;; the CODE layer's source records carry no `retrieved-at` at all (measured: 62 of 138
        ;; store source payloads), so F7's equality test does not apply to them. Reporting them as
        ;; stale would invent a defect; they are UNDATED, and the checkable population is the
        ;; dated one.
        (nil? retrieved-at) {:uri uri :store nil :tree tree :state :undated}
        (nil? tree) {:uri uri :store retrieved-at :tree nil :state :untracked}
        (= retrieved-at tree) {:uri uri :store retrieved-at :tree tree :state :current}
        :else {:uri uri :store retrieved-at :tree tree :state :stale}))))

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
  "A minimal JSON writer, for the same reason `scripts/kb_census.clj` has one: no dependency beyond
  clojure.edn. Strings quoted, numbers bare, keywords by name, a vector of maps as an array."
  [m]
  (letfn [(val-str [v]
            (cond (number? v) (str v)
                  (keyword? v) (str "\"" (name v) "\"")
                  (vector? v) (str "[" (str/join "," (map val-str v)) "]")
                  (map? v) (str "{" (str/join "," (for [[k2 v2] v] (str "\"" (name k2) "\":" (val-str v2)))) "}")
                  (nil? v) "null"
                  :else (str "\"" v "\"")))]
    (str "{" (str/join "," (for [[k v] m] (str "\"" (name k) "\":" (val-str v)))) "}")))

(defn -main [& args]
  (let [{:keys [cosmos quiet json revision]} (parse-flags args)
        f (io/file cosmos)
        rev (or revision (head-revision) "unknown")]
    (when-not (.exists f) (println (str "no cosmos at " cosmos)) (System/exit 2))
    (let [rows (map classify (source-records (edn/read-string (slurp f))))
          by (group-by :state rows)
          n (fn [k] (count (get by k)))
          stale (sort-by :uri (get by :stale))]
      (cond
        json
        (println (json-str {:revision rev
                            :records (count rows)
                            :dated (+ (n :current) (n :stale) (n :untracked))
                            :current (n :current)
                            :stale (mapv (fn [{:keys [uri store tree]}]
                                           {:uri uri :store store :tree tree}) stale)
                            :undated (n :undated)
                            :untracked (mapv :uri (get by :untracked))
                            :outside (n :outside)}))

        quiet
        (println (str "CURRENCY base=" rev " records=" (count rows)
                      " dated=" (+ (n :current) (n :stale) (n :untracked))
                      " current=" (n :current) " stale=" (n :stale)
                      " undated=" (n :undated) " untracked=" (n :untracked)
                      " outside=" (n :outside)
                      (when (seq stale)
                        (str " :: " (str/join " " (map :uri stale))))))

        :else
        (do
          (println (str "cosmos: " (.getPath f) " · " (.length f) " bytes"))
          (println (str "base revision: " rev
                        "   (the tree THIS reading ran from — a store is current WRONG by a revision)"))
          (println (str "source records: " (count rows)
                        " · dated (the checkable population): " (+ (n :current) (n :stale) (n :untracked))
                        " · current: " (n :current)
                        " · stale: " (n :stale)
                        " · undated (no retrieved-at — the code layer): " (n :undated)
                        " · untracked: " (n :untracked)
                        " · outside this tree: " (n :outside)))
          (when (seq stale)
            (println "stale — the file changed after the layer read it:")
            (doseq [{:keys [uri store tree]} stale]
              (println (format "  %-56s store %s  tree %s" uri store tree)))
            (println "→ a --rebuild is the sanctioned path (a changed document is a refusal, F25)")))))))

