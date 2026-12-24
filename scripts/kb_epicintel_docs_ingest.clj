(ns kb-epicintel-docs-ingest
  "Ingest the EpicIntel repository's DOCUMENTATION into the dogfood cosmos.

   WHY. The maintainer's instruction (2026-10-16): 'add the epicintel documentation
   to your dogfood cosmos.' The loop stops being 'this repository's own documents'
   and becomes TWO repositories — which is stated as a finding in docs/DOGFOOD.md,
   because every earlier finding's corpus assumption is now conditional.

   THE DOC SET (discovered, not assumed — 20 markdown documents, 550,419 bytes):
     * README.md, AGENTS.md                                  (2 files,  38,317 B)
     * docs/**/*.md                                          (18 files, 512,102 B)
   EXCLUDED, each for a stated reason:
     * epicintel/**, tests/**  — source and tests; the CODE ingest
       (scripts/epicintel_ingest.clj, which writes :code pieces into
       target/bench/regrow/cosmos.edn) owns that path. Not touched here.
     * .superpowers/** (58 md) — agent working notes: session reports, reviews,
       diffs. Process artifacts, not project documentation.
     * .kilo/** — tool config plus a kilo working plan and third-party
       node_modules READMEs.
     * graphify-out/** (4 md: GRAPH_REPORT.md + three dated copies) — DERIVED by
       the graphify tool from the code and regenerated on every update (the dated
       directories are the churn). Same class as this loop's own gitignored graph
       HTML: a tool's output, not authored prose.
     * Studies/*.epicintel — study DATA, not documentation.
     * docs/screenshot.png — an image; the ingest layer has no image path.
     * pyproject.toml, uv.lock, kilo.json, .gitignore — config and locks.

   PROVENANCE, decided rather than defaulted:
     * `:uri` (and `:title`) are `EpicIntel/<repo-relative path>`. A bare
       repo-relative path would silently merge the two corpora in any later
       provenance query — EpicIntel has its own README.md and AGENTS.md.
     * `:license` is recorded as ABSENT: the EpicIntel repository has NO LICENSE
       file at its root and its pyproject.toml declares no license field. It is
       the operator's own project (author 'EpicIntel Dev'),
       but an absent licence is recorded as absent, not filled in from KB's.
     * `:retrieved-at` is the EPICINTEL repo's committer instant for the path
       (the F7 rule), with the file mtime as the documented fallback; the run
       prints which documents took the fallback.

   RE-RUN BEHAVIOUR. EpicIntel's docs evolve independently of KB's, so a CHANGED
   document is REFUSED (`:collision`) — the honest policy for the derived store is
   the loop's sanctioned `--rebuild` (scripts/kb_dogfood_build.clj) followed by the
   code ingest, this ingest, the curation pass and the annotator: tens of seconds,
   all idempotent.

   Everything mutating travels over the MCP surface: `an/ingest` is pure and
   returns a cosmos value; `kb_persist` is the mutation.

   WRAP THIS INTO THE MCP. This script exists because the surface has no ingest
   TOOL: `kb_admit` admits ONE piece at a time, so a document (a `:source` record
   plus its blocks) cannot be ingested in one call, and the doc-set discovery, the
   uri convention and the provenance rule have to live in a driver. The maintainer's
   rule — if a script is necessary, it should be noted that it should be wrapped
   into the MCP — applies here: a `kb_ingest` tool taking a corpus descriptor
   (root, glob, uri prefix, licence, author) would let an agent ingest a corpus
   without shelling out to Clojure, and would put the doc-set/provenance decisions
   where every MCP client can see them. Proposed, NOT built (it is a catalogue
   change, and the catalogue is a contract).

   Run from the KB repo root (scripts/ is NOT on the classpath):
     clojure -J-Xmx2g -M -e '(load-file \"scripts/kb_epicintel_docs_ingest.clj\") ((resolve (quote kb-epicintel-docs-ingest/-main)) \"--author\" \"<operator>/<agent>\")'

   Flags go INSIDE the evaluated form: `clojure -M -e FORM arg...` treats the
   first trailing argument as a script path, so it never reaches this driver.

   Flags: --author <operator>/<agent>  REQUIRED (no default; it is inside every topos)
          --root <path>                EpicIntel checkout (default ../EpicIntel)
          --cosmos <path>              default target/kb-dogfood/cosmos.edn
          --quiet                      summary only"
  (:require [cheshire.core :as json]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [knowledgebase.anagnosis :as an]
            [knowledgebase.mcp :as mcp])
  (:import (java.io File)
           (java.time Instant)))

(def ^:private default-cosmos "target/kb-dogfood/cosmos.edn")
(def ^:private default-root "../EpicIntel")

(def ^:private license-note
  "none stated (the EpicIntel repository has no LICENSE file and its pyproject declares none)")

;; --- the doc set ----------------------------------------------------------------

(defn- markdown-under
  "Every *.md under `dir`, sorted (deterministic order, so the run is reproducible)."
  [^File dir]
  (->> (file-seq dir)
       (filter #(.isFile ^File %))
       (filter #(str/ends-with? (str/lower-case (.getName ^File %)) ".md"))
       (sort-by #(.getPath ^File %))))

(defn- doc-set
  "The documentation files of the EpicIntel checkout: the root README/AGENTS plus
  every markdown under docs/. Root files first, then docs/ in path order."
  [^File root]
  (let [named (->> ["README.md" "AGENTS.md"]
                   (map #(io/file root %))
                   (filter #(.isFile ^File %)))
        docs  (let [d (io/file root "docs")] (when (.isDirectory d) (markdown-under d)))]
    (vec (concat named docs))))

;; --- provenance (the F7 rule, for the EPICINTEL repository) ----------------------

(defn- git-committed-at
  "The instant this file's content entered the EPICINTEL repository, or nil when
  git cannot answer. `-C root` because the file lives in another repository than
  the caller's CWD; ABSOLUTE pathspec (git resolves a relative one from the
  repository root and silently matches nothing)."
  [^File root ^File f]
  (try
    (let [pb (doto (ProcessBuilder. ^java.util.List
                                    ["git" "-C" (.getCanonicalPath root)
                                     "log" "-1" "--format=%ct" "--" (.getCanonicalPath f)])
               (.redirectErrorStream true))
          p   (.start pb)
          out (slurp (.getInputStream p))
          code (.waitFor p)
          secs (when (zero? code) (parse-long (str/trim out)))]
      (when secs (str (Instant/ofEpochSecond secs))))
    (catch Exception _ nil)))

(defn- provenance-time
  "The `:retrieved-at` value for one document: {:retrieved-at <string> :from :git|:mtime}."
  [^File root ^File f]
  (if-some [t (git-committed-at root f)]
    {:retrieved-at t :from :git}
    {:retrieved-at (str (Instant/ofEpochMilli (.lastModified f))) :from :mtime}))

;; --- the surface ----------------------------------------------------------------

(defn- call [ref name args]
  (let [line (json/generate-string {"jsonrpc" "2.0" "id" 1 "method" "tools/call"
                                    "params" {"name" name "arguments" args}})
        resp (json/parse-string (mcp/handle-line ref line) true)
        res  (:result resp)]
    (when (or (:isError res) (:error resp))
      (throw (ex-info (str name " failed") {:resp (pr-str resp)})))
    (edn/read-string (get-in res [:content 0 :text]))))

;; --- main -----------------------------------------------------------------------

(defn- parse-flags [args]
  (loop [a (seq args) cfg {:cosmos default-cosmos :root default-root :author nil :quiet false}]
    (if (empty? a)
      cfg
      (let [[k v & more] a]
        (case k
          "--cosmos" (recur more (assoc cfg :cosmos v))
          "--root"   (recur more (assoc cfg :root v))
          "--author" (recur more (assoc cfg :author v))
          "--quiet"  (recur (rest a) (assoc cfg :quiet true))
          (throw (ex-info (str "unknown flag: " k) {:flag k})))))))

(defn -main [& args]
  (let [{:keys [cosmos root author quiet]} (parse-flags args)]
    (when (str/blank? (str author))
      (println "usage: kb-epicintel-docs-ingest --author <operator>/<agent> [--root <path>] [--cosmos <path>] [--quiet]")
      (println "  --author is REQUIRED and has no default: it is inside every document's topos.")
      (System/exit 2))
    (let [root-dir (io/file root)]
      (when-not (.isDirectory root-dir)
        (println (str "no EpicIntel checkout at " (.getPath root-dir)))
        (System/exit 2))
      (let [files (doc-set root-dir)
            log   (if quiet (fn [& _] nil) (fn [& xs] (apply println xs)))
            ref   (atom (mcp/build-state {:cosmos-path cosmos}))
            k0    (:cosmos @ref)
            t0    (System/nanoTime)
            res   (reduce (fn [k ^File f]
                            (let [rel  (str (.relativize (.toPath root-dir) (.toPath f)))
                                  prov (provenance-time root-dir f)
                                  r    (an/ingest k {:text (slurp f) :format :text
                                                     :uri (str "EpicIntel/" rel)
                                                     :title (str "EpicIntel/" rel)
                                                     :license license-note
                                                     :retrieved-at (:retrieved-at prov)
                                                     :demiourgos author})]
                              (if (= :ok (:status r))
                                (do (log (format "  %-64s -> %s (%d blocks, %s)"
                                                 (str "EpicIntel/" rel)
                                                 (subs (get-in r [:result :document-topos]) 0 12)
                                                 (count (get-in r [:result :blocks]))
                                                 (name (:from prov))))
                                    (:kosmos r))
                                (do (log (str "  REFUSED " rel " " (pr-str (:cause r)))) k))))
                          k0 files)
            ms    (/ (- (System/nanoTime) t0) 1e6)]
        (log (format "epicintel docs: %d file(s) in %.0f ms; hyle %d -> %d (author %s, licence: %s)"
                     (count files) ms (count (:hyle k0)) (count (:hyle res)) author license-note))
        (swap! ref assoc :cosmos res :zetesis nil)
        (log (str "kb_persist: " (pr-str (call ref "kb_persist" {}))))
        (log (str "kb_stats: " (pr-str (select-keys (call ref "kb_stats" {}) [:topos :syntagmata :by-kind :link-arcs]))))
        {:author author :documents (count files) :hyle-before (count (:hyle k0)) :hyle-after (count (:hyle res))}))))
