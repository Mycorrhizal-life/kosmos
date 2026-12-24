(ns kb-code-ingest
  "Ingest THIS repo's own code into the dogfood cosmos, after the markdown build.

   WHY this is a separate step from `kb_dogfood_build.clj`: the build ingests the repo's
   *documentation* (`*.md`) through `anagnosis/ingest`; the code is ingested the same way, one
   file at a time, with the true repo path as the `:uri` — so a citation into `cosmos.clj`
   names the file a reader can open. The earlier sessions ran this from a scratch file; it
   belongs with the loop.

   AUTHOR. `--author <operator>/<agent>` is REQUIRED and has no default: every document's
   `:source` record and every block carry it as `:demiourgos`, that value is inside the topos,
   and the curation pass binds these documents by the exact same name. Use the repo's
   principal shape (docs/MCP.md's `ada/scribe`).

   Run from the repo root (scripts/ is NOT on the classpath):

     clojure -J-Xmx2g -M -e '(load-file \"scripts/kb_code_ingest.clj\") ((resolve (quote kb-code-ingest/-main)) \"--author\" \"<operator>/<agent>\")'

   Flags go INSIDE the evaluated form: `clojure -M -e FORM arg...` treats the
   first trailing argument as a script path, so it never reaches this driver.

   Flags: --author <operator>/<agent>  REQUIRED
          --cosmos <path>              default target/kb-dogfood/cosmos.edn
          --quiet                      summary only

   Ingest is PURE except for the driver: it returns a new cosmos value, which is then persisted
   through the MCP surface (`kb_persist`), exactly like the build. Re-ingesting an UNCHANGED
   file is a no-op; a CHANGED file is REFUSED (`:collision`) — see docs/DOGFOOD.md §4."
  (:require [cheshire.core :as json]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [knowledgebase.anagnosis :as an]
            [knowledgebase.mcp :as mcp])
  (:import (java.io File)))

(def ^:private default-cosmos "target/kb-dogfood/cosmos.edn")

(def ^:private files
  "EVERY `.clj` under src/clojure/knowledgebase/, walked and sorted — not a hand-picked list. The
  list used to name ten files, and `enfilade.clj` was simply not among them (docs/DOGFOOD.md F32):
  the descent claim from Nelson 1965 lands exactly there, so the corpus was missing the namespace
  the lineage points at. A walk cannot develop that kind of hole."
  (->> (file-seq (io/file "src/clojure/knowledgebase"))
       (filter #(.isFile ^File %))
       (filter #(str/ends-with? (str/lower-case (.getName ^File %)) ".clj"))
       (map #(str (.getPath ^File %)))
       (sort)
       (vec)))

(defn- call [ref name args]
  (let [line (json/generate-string {"jsonrpc" "2.0" "id" 1 "method" "tools/call"
                                    "params" {"name" name "arguments" args}})
        resp (json/parse-string (mcp/handle-line ref line) true)
        res  (:result resp)]
    (when (or (:isError res) (:error resp))
      (throw (ex-info (str name " failed") {:resp (pr-str resp)})))
    (edn/read-string (get-in res [:content 0 :text]))))

(defn- parse-flags [args]
  (loop [a (seq args) cfg {:cosmos default-cosmos :author nil :quiet false}]
    (if (empty? a)
      cfg
      (let [[k v & more] a]
        (case k
          "--cosmos" (recur more (assoc cfg :cosmos v))
          "--author" (recur more (assoc cfg :author v))
          "--quiet"  (recur (rest a) (assoc cfg :quiet true))
          (throw (ex-info (str "unknown flag: " k) {:flag k})))))))

(defn -main [& args]
  (let [{:keys [cosmos author quiet]} (parse-flags args)]
    (when (str/blank? (str author))
      (println "usage: kb-code-ingest --author <operator>/<agent> [--cosmos <path>] [--quiet]")
      (println "  --author is REQUIRED and has no default: it is inside every document's topos,")
      (println "  and the curation pass binds these documents by this exact name.")
      (System/exit 2))
    (let [log (if quiet (fn [& _] nil) (fn [& xs] (apply println xs)))
          ref (atom (mcp/build-state {:cosmos-path cosmos}))
          k0  (:cosmos @ref)
          t0  (System/nanoTime)
          res (reduce (fn [k f]
                        (let [r (an/ingest k {:text (slurp (io/file f)) :format :text
                                              :uri f :title f
                                              :license "this repository (code)"
                                              :demiourgos author})]
                          (if (= :ok (:status r))
                            (do (log (format "  ingested %-55s -> %s (%d blocks)"
                                             f (subs (get-in r [:result :document-topos]) 0 12)
                                             (count (get-in r [:result :blocks]))))
                                (:kosmos r))
                            (do (log (str "  REFUSED " f " " (pr-str (:cause r)))) k))))
                      k0 files)
          ms (/ (- (System/nanoTime) t0) 1e6)]
      (log (format "ingest: %d files in %.0f ms; hyle %d -> %d (author %s)"
                   (count files) ms (count (:hyle k0)) (count (:hyle res)) author))
      (swap! ref assoc :cosmos res :zetesis nil)
      (log (str "kb_persist: " (pr-str (call ref "kb_persist" {}))))
      (log (str "kb_stats: " (pr-str (select-keys (call ref "kb_stats" {}) [:topos :syntagmata :by-kind :link-arcs]))))
      {:author author :hyle-before (count (:hyle k0)) :hyle-after (count (:hyle res))})))
