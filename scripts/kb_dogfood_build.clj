(ns kb-dogfood-build
  "Driver for the KB DOGFOOD LOOP (see docs/DOGFOOD.md): builds a LOCAL,
  regenerable cosmos of THIS repository's own documents under
  `target/kb-dogfood/`, so that research questions we ask are answered by the
  product's own MCP surface and every bad answer is a finding.

  Division of labour (the point of this driver):

    * CONTENT comes from the ANAGNOSIS ingestion layer — the documented pure
      path (`knowledgebase.anagnosis`), exactly as `scripts/anagnosis_ingest.clj`
      does it. It maps each document into a syntagma of `:block` pieces plus one
      content-addressed `:source` record. This driver is that layer's only I/O:
      walking the corpus, reading bytes, and loading the cosmos.
    * PERSISTENCE and EVERY READ travel over the MCP surface: the ingested value
      is handed to the server state built by `mcp/build-state` (the `KB_COSMOS`
      convention) and written by the surface's own durability barrier
      (`kb_persist`); the statistics, the sequence check and the citation check
      are all MCP tool calls. Nothing writes into a cosmos value directly.

  RE-INGEST POLICY (one honest rule, no ambiguity):

    * A CHANGED document is REFUSED. `demiourgia/compose-syntagma` refuses a
      changed sequence without `:edition-of` with `:collision`, and the
      ingestion layer deliberately never mints an edition. When any document
      collides this driver prints the operator's choice and writes NOTHING —
      the on-disk cosmos stays exactly as it was.
    * `--rebuild` is the sanctioned answer: discard the derived cosmos and
      re-ingest every document from the markdown. Unchanged documents land at
      byte-identical topoi (content addressing), a changed document gets a new
      arrangement at its unchanged stable address (title+maker).

  Usage (scripts/ is NOT on the classpath):

    clojure -J-Xmx2g -M -e '(load-file \"scripts/kb_dogfood_build.clj\") ((resolve (quote kb-dogfood-build/-main)) \"--demiourgos\" \"<operator>/<agent>\")'
    clojure -J-Xmx2g -M -e '(load-file \"scripts/kb_dogfood_build.clj\") ((resolve (quote kb-dogfood-build/-main)) \"--rebuild\" \"--demiourgos\" \"<operator>/<agent>\")'

  EVERY flag goes INSIDE the evaluated form, as above: `clojure -M -e FORM
  arg...` treats the FIRST trailing argument as a script path, so it never
  reaches this driver and the run dies with its own `is REQUIRED` error.

  Flags:
    --rebuild            discard the derived cosmos first, then ingest from
                         scratch (the answer to a refused refresh)
    --dir <path>         where the cosmos lives (default target/kb-dogfood)
    --corpus <path>...   corpus override: files and/or directories whose `*.md`
                         children are the corpus (default: this repo's docs)
    --license <s>        recorded in every document's `:source` record
    --demiourgos <s>     REQUIRED. The maker every ingested document's :source
                         record and blocks carry — the agent that ran the ingest,
                         in the repo's principal shape <operator>/<agent> (see
                         docs/MCP.md's `ada/scribe`). NO default: a document
                         attributed to a generic name (or to another agent) is
                         worthless as an audit trail, and the curation pass binds
                         documents by this exact name, so a wrong value binds
                         nothing.

  Exit code is 1 when any document failed or collided (nothing is written in
  either case), 2 on a usage error."
  (:require [cheshire.core :as json]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.set :as set]
            [clojure.string :as str]
            [knowledgebase.anagnosis :as an]
            [knowledgebase.mcp :as mcp]
            [knowledgebase.store :as store]
            [knowledgebase.store.edn :as edn-store])
  (:import (java.io File)
           (java.nio.file Files)
           (java.time Instant)))

;; --- the corpus ----------------------------------------------------------------

(def default-dir "target/kb-dogfood")

(def ^:private default-corpus-docs
  "Root documents, in this order."
  ["AGENTS.md" "README.md" "SECURITY.md"])

(def ^:private default-corpus-dirs
  "Every `*.md` directly inside these directories. Deliberately NOT world's-end
  recursive: `docs/diagrams/**` is a pinned artifact and `docs/report/**` holds
  build output.

  `docs/handoffs` is listed EXPLICITLY (F49 in docs/DOGFOOD.md — numbered after F48 there, which
  another seat minted first for a different finding): AGENTS.md was split on 2026-10-18 so
  the 64 KB harness payload keeps the rules, and the handoff history moved to
  `docs/handoffs/HANDOFF-LOG.md`. The harness and the CORPUS are different readers —
  the history is institutional memory and must stay searchable — and a nested
  directory is invisible to the two globs above, so the split would have dropped 550
  block pieces (~250 KB) from the corpus without one line here. The block ADDRESS
  commits to the block's own text, not to the document holding it, so the moved
  blocks were already in the store: measured, 550 of the log's 553 distinct blocks
  and 3 new ones."
  ["docs" "docs/research" "docs/handoffs"])

(def ^:private default-license "repo-internal documentation (this repository)")

(defn- md-file? [^File f]
  (and (.isFile f) (str/ends-with? (str/lower-case (.getName f)) ".md")))

(defn- md-files-in
  "The `*.md` files directly inside `dir` (name-sorted), or [] when `dir` is not
  a directory."
  [dir]
  (let [d (io/file dir)]
    (if (.isDirectory d)
      (->> (.listFiles d) (filter md-file?) (sort-by #(.getName ^File %)) vec)
      [])))

(defn- default-corpus []
  (->> (concat (map io/file default-corpus-docs) (mapcat md-files-in default-corpus-dirs))
       (filter #(.isFile ^File %))
       vec))

(defn- corpus-of
  "The corpus file list: the explicit `--corpus` paths when given, else this
  repo's own documents. Duplicates are dropped, order is stable."
  [paths]
  (let [fs (if (seq paths)
             (->> paths
                  (mapcat (fn [p]
                            (let [f (io/file p)]
                              (if (.isDirectory f) (md-files-in p) [f]))))
                  (filter #(.isFile ^File %))
                  vec)
             (default-corpus))]
    (when (empty? fs)
      (throw (ex-info "empty corpus: no .md files matched" {:corpus (vec paths)})))
    (->> fs (map #(.getCanonicalPath ^File %)) distinct sort (map io/file) vec)))

(defn- uri-of
  "The corpus-relative uri recorded in the `:source` record: the path relative to
  the working directory when it is inside it, else the bare file name."
  [^File f]
  (let [cwd (.normalize (.toAbsolutePath (.toPath (io/file "."))))
        p   (.normalize (.toAbsolutePath (.toPath f)))]
    (try
      (let [rel (str (.relativize cwd p))]
        (if (str/starts-with? rel "..") (.getName f) rel))
      (catch Exception _ (.getName f)))))

;; --- provenance: when did this CONTENT enter the repository? --------------------
;;
;; F7 (docs/DOGFOOD.md): `:retrieved-at` used to be the file MTIME, which is not
;; provenance at all — a checkout, a copy or a bare `touch` moves it, so an
;; unchanged document minted a NEW `:source` record on the next refresh (hyle
;; +1, sources +1, link arcs +2, and a second searchable provenance row for the
;; same file) while every block stayed idempotent. The value is now the
;; committer instant of the last commit that touched the path: a property of the
;; REVISION, so it moves only when the document really changes (which then
;; collides on purpose and is answered by --rebuild).
;;
;; Trade-off, stated: the field's meaning shifts from "when we read these bytes"
;; to "when this revision entered the repository". For a cosmos derived from a
;; git working tree that is the more useful fact, and it is the only one that is
;; stable under checkout. The alternatives were worse: dropping the field for
;; tracked files changes the `:source` payload SHAPE (and loses the retrieval
;; event entirely), and hashing the content into it would duplicate the block
;; topoi the record is already linked to.
;;
;; A path git cannot answer for (untracked, ignored, outside the repository —
;; e.g. the fixture corpora under target/) keeps the mtime, and the build SAYS
;; SO in its report: a silent fallback is the class of bug this repo keeps
;; fixing.

(defn- git-committed-at
  "The instant this file's content entered git, or nil when git cannot answer.
  ABSOLUTE paths only: git resolves a relative pathspec from the repository
  root, so `-- WHY.md` silently matches nothing (measured), while an absolute
  path outside the repository fails loudly (exit 128)."
  [^File f]
  (try
    (let [pb (doto (ProcessBuilder. ^java.util.List
                                    ["git" "log" "-1" "--format=%ct" "--"
                                     (.getCanonicalPath f)])
               (.directory (io/file "."))
               (.redirectErrorStream true))
          p   (.start pb)
          out (slurp (.getInputStream p))
          code (.waitFor p)
          secs (when (zero? code) (parse-long (str/trim out)))]
      (when secs (str (Instant/ofEpochSecond secs))))
    (catch Exception _ nil)))

(defn- provenance-time
  "The `:retrieved-at` value for one document: {:retrieved-at <instant string>
  :from :git|:mtime}. `:git` = the revision's committer instant (stable under
  checkout/touch); `:mtime` = the documented fallback for a path git does not
  track."
  [^File f]
  (if-some [t (git-committed-at f)]
    {:retrieved-at t :from :git}
    {:retrieved-at (str (Instant/ofEpochMilli (.lastModified f))) :from :mtime}))

;; --- ingestion (the pure ANAGNOSIS layer; I/O only here) ------------------------

(defn- basename [^File f]
  (let [n (.getName f), i (str/last-index-of n ".")]
    (if i (subs n 0 i) n)))

(defn- ingest-one
  "One document into `kosmos` through `an/ingest`. Mirrors the anagnosis
  driver's title fallback: a document with no title of its own (markdown H1)
  falls back to its file basename rather than failing."
  [kosmos ^File f {:keys [license demiourgos]}]
  (let [prov    (provenance-time f)
        common  {:bytes        (Files/readAllBytes (.toPath f))
                 :hint         (.getName f)
                 :uri          (uri-of f)
                 :license      license
                 :demiourgos   demiourgos
                 :retrieved-at (:retrieved-at prov)}
        attempt (fn [title] (an/ingest kosmos (cond-> common title (assoc :title title))))
        r       (attempt nil)]
    (if (and (= :error (:status r))
             (map? (:cause r))
             (contains? (:cause r) :missing-title))
      (attempt (basename f))
      r)))

(defn- collision? [r]
  (and (= :error (:status r))
       (map? (:cause r))
       (contains? (:cause r) :collision)))

(defn- ingest-corpus
  "Ingests every file, accumulating the outcomes. A refused document does not
  abort the run — every failure is reported, and the caller decides what to
  write."
  [kosmos files cfg]
  (let [t0 (System/nanoTime)]
    (loop [fs (seq files), k kosmos, results []]
      (if (empty? fs)
        {:kosmos k :results results :ms (/ (- (System/nanoTime) t0) 1e6)}
        (let [^File f (first fs)
              prov (provenance-time f)
              r (try
                  (ingest-one k f cfg)
                  (catch Exception e
                    {:status :error :cause (or (ex-data e) (.getMessage e))}))]
          (recur (rest fs)
                 (if (= :ok (:status r)) (:kosmos r) k)
                 (conj results
                       {:file           (uri-of f)
                        :bytes          (.length f)
                        :provenance     (:from prov)
                        :retrieved-at   (:retrieved-at prov)
                        :status         (:status r)
                        :cause          (:cause r)
                        :idempotent     (boolean (get-in r [:result :idempotent]))
                        :title          (get-in r [:result :title])
                        :document-topos (get-in r [:result :document-topos])
                        :source-topos   (get-in r [:result :source :topos])
                        :source-uri     (get-in r [:result :source :metadata :uri])
                        :blocks         (mapv :topos (get-in r [:result :blocks]))})))))))

;; --- the MCP surface (the only writer and the only reader) ----------------------

(defn- mcp-call
  "One MCP tool call over `handle-line` (the same entry point the stdio server
  and the HTTP adapter use). Returns the decoded tool result; a tool error is
  thrown so the driver can never mistake a refusal for an answer."
  [ref tool args]
  (let [line (json/generate-string {"jsonrpc" "2.0" "id" 1 "method" "tools/call"
                                    "params" {"name" tool "arguments" args}})
        resp (json/parse-string (mcp/handle-line ref line) true)
        res  (:result resp)]
    (when (or (:error resp) (:isError res))
      (throw (ex-info (str "MCP call failed: " tool) {:tool tool :resp (pr-str resp)})))
    (edn/read-string (get-in res [:content 0 :text]))))

(defn- surface
  "The server state the KB_COSMOS convention wires, seeded with the value the
  pure ingestion layer produced. `:zetesis` is cleared so the surface rebuilds
  the lexical index for THIS cosmos (its cache is identity-keyed)."
  [dir kosmos]
  (let [path (str (io/file dir "cosmos.edn"))]
    (atom (-> (mcp/build-state {:cosmos-path path})
              (assoc :cosmos kosmos)
              (assoc :zetesis nil)))))

(defn- crawl-headers
  "The headers-only inventory crawl (`kb_page`): {:entries [{:topos :kind :title}]
  :calls n}."
  [ref]
  (loop [after nil, acc [], calls 0]
    (let [args (cond-> {"n" 200 "include_payloads" false}
                 after (assoc "after" after))
          page (vec (or (mcp-call ref "kb_page" args) []))]
      (if (>= (count page) 200)
        (recur (:topos (peek page)) (into acc page) (inc calls))
        {:entries (into acc page) :calls (inc calls)}))))

(defn- cosmos-uris
  "uri -> the set of document topoi the cosmos currently holds for that file,
  read through the surface: every `:source` record's provenance, and the
  document it is linked to."
  [ref]
  (let [{:keys [entries]} (crawl-headers ref)]
    (reduce (fn [m t]
              (let [ans (try (mcp-call ref "kb_hyle_get" {"topos" t}) (catch Exception _ nil))
                    ;; the answer may carry server-assigned metadata BESIDE the piece
                    ;; (`{:piece … :admitted-at …}`), so read the piece, not the envelope
                    uri (try (get-in (or (:piece ans) ans) [:provenance :uri])
                             (catch Exception _ nil))
                    doc (try (first (mcp-call ref "kb_links_from" {"topos" t}))
                             (catch Exception _ nil))]
                (if uri (update m uri (fnil conj #{}) doc) m)))
            {}
            (map :topos (filter #(= :source (:kind %)) entries)))))

(defn- stale-documents
  "The documents the cosmos holds that the corpus no longer produces at that
  uri: a RENAMED TITLE or a DROPPED FILE does not collide (the stable address
  is title+maker), so without this check the old document would silently stay
  behind — searchable, and citable, forever. Returns a vector of
  {:uri :held :expected}."
  [ref ingested]
  (let [held (cosmos-uris ref)]
    (vec (for [[uri topos] ingested
               :let [others (disj (get held uri #{}) topos)]
               :when (seq others)]
           {:uri uri :held (vec others) :expected topos}))))

(defn- check-document
  "The faithfulness check for ONE document, through the read surface:
  `kb_syntagma_render` must return exactly the admitted block refs with a
  resolved piece each, and `kb_cite` must emit one resolvable provenance row per
  participation. Returns the check row (never throws — a failure is data)."
  [ref {:keys [file title document-topos blocks]}]
  (try
    (let [stable   document-topos
          rendered (mcp-call ref "kb_syntagma_render" {"topos" stable})
          refs     (mapv :ref rendered)
          resolved (count (filter #(some? (:piece %)) rendered))
          cited    (:matches (mcp-call ref "kb_cite" {"topos" stable}))
          origins  (vec (distinct (keep :origin cited)))
          missing? (set/difference (set blocks) (set origins))]
      {:file        file
       :title       title
       :topos       stable
       :blocks      (count blocks)
       :rendered    (count rendered)
       :resolved    resolved
       :cited       (count cited)
       :cite-origins (count origins)
       :sequence-ok? (= (vec blocks) refs)
       :ok?         (and (= (count blocks) (count rendered))
                         (= (count rendered) resolved)
                         (= (vec blocks) refs)
                         (= (count cited) (count blocks))
                         (empty? missing?))})
    (catch Exception e
      {:file file :topos document-topos :blocks (count blocks) :ok? false
       :error (or (ex-data e) (.getMessage e))})))

(defn- inventory-edn [files results built-at stats]
  {:built-at   built-at
   :corpus     (mapv :file results)
   :corpus-dir (.getCanonicalPath (io/file "."))
   :files      (count files)
   :documents  (->> results
                    (filter #(= :ok (:status %)))
                    (mapv (fn [r] {:uri          (:file r)
                                   :title        (:title r)
                                   :topos        (:document-topos r)
                                   :source-topos (:source-topos r)
                                   :blocks       (count (:blocks r))})))
   :stats      stats
   :note       "Informational, written by the build. The cosmos is the truth; readers must resolve citations from the cosmos, not from this file."})

;; --- reporting -----------------------------------------------------------------

(defn- fmt-int [n] (if (number? n) (format "%,d" (long n)) (str n)))

(defn- print-usage []
  (println "usage: kb-dogfood-build [--rebuild] [--dir <path>] [--corpus <path>...] [--license <s>] [--demiourgos <s>]"))

(defn- parse-flags [args]
  (loop [args (vec args)
         cfg  {:rebuild false :dir default-dir :corpus [] :license default-license
               :demiourgos nil :help false}]
    (if (empty? args)
      cfg
      (let [k (first args)
            more (vec (rest args))
            ;; a path-valued flag may take several paths (--corpus), so its
            ;; values run until the next flag
            values (vec (take-while #(not (str/starts-with? % "--")) more))
            tail   (vec (drop-while #(not (str/starts-with? % "--")) more))]
        (case k
          "--help"       (recur tail (assoc cfg :help true))
          "--rebuild"    (recur tail (assoc cfg :rebuild true))
          "--dir"        (recur tail (assoc cfg :dir (first values)))
          "--corpus"     (recur tail (update cfg :corpus into values))
          "--license"    (recur tail (assoc cfg :license (first values)))
          "--demiourgos" (recur tail (assoc cfg :demiourgos (first values)))
          (throw (ex-info (str "unknown flag: " k) {:flag k})))))))

(defn- discard!
  "Discards the DERIVED cosmos for `--rebuild`: only the artifact files this
  driver owns, then the directory when it is left empty. Never a recursive
  delete of a directory tree."
  [dir]
  (let [d    (io/file dir)
        path (io/file d "cosmos.edn")
        victims [(io/file (str (io/file d "cosmos.edn") ".noema.edn"))
                 path
                 (io/file d "documents.edn")]
        removed (vec (for [^File f victims :when (.exists f)]
                       (do (.delete f) (.getName f))))]
    (when (and (.isDirectory d) (empty? (seq (.list d))))
      (.delete d))
    removed))

(defn- print-outcome [r]
  (cond
    (collision? r)
    (let [c (:collision (:cause r))]
      (println (str "  COLLISION " (:file r)))
      (println (str "    document topos   " (:doc c)))
      (println (str "    held arrangement " (:existing-arrangement c)))
      (println (str "    new arrangement  " (:requested-arrangement c))))

    (= :error (:status r))
    (println (str "  FAILED    " (:file r) " -> " (pr-str (:cause r))))))

(defn- report-stats [stats]
  (let [kinds (:by-kind stats)]
    (println (str "  hyle total        " (fmt-int (:topos stats))))
    (println (str "  syntagmata        " (fmt-int (:syntagmata stats))))
    (println (str "  sources           " (fmt-int (get kinds :source 0))))
    (println (str "  blocks            " (fmt-int (get kinds :block 0))))
    (println (str "  link arcs         " (fmt-int (:link-arcs stats))))
    (println (str "  authors           " (fmt-int (:authors stats))))
    (println (str "  cosmos version    " (fmt-int (:version stats))))))

(defn- run [cfg]
  (let [files       (corpus-of (:corpus cfg))
        corpus-bytes (reduce + (map #(.length ^File %) files))
        path        (.getCanonicalPath (io/file (:dir cfg) "cosmos.edn"))
        discarded   (when (:rebuild cfg) (discard! (:dir cfg)))
        _           (.mkdirs (io/file (:dir cfg)))]
    (println "kb-dogfood build — this repository's own documents as a queryable cosmos")
    (println (str "  corpus      " (count files) " markdown document(s), " (fmt-int corpus-bytes) " bytes"))
    (println (str "  cosmos      " path " (edn backend, derived + gitignored)"))
    (when (:rebuild cfg)
      (println (str "  mode        REBUILD — discarded " (pr-str discarded))))
    (when-not (:rebuild cfg)
      (println "  mode        refresh (ingest on top of the existing cosmos; a changed document refuses)"))
    (when (seq (:corpus cfg))
      (println (str "  corpus      OVERRIDE: " (str/join " " (:corpus cfg)))))
    (let [st  (edn-store/edn-store path)
          k0  (store/restore st)
          t0  (System/nanoTime)
          {:keys [kosmos results ms]} (ingest-corpus k0 files cfg)
          ok?  (filter #(= :ok (:status %)) results)
          collisions (filter collision? results)
          failures   (remove #(or (= :ok (:status %)) (collision? %)) results)
          idem (count (filter :idempotent ok?))]
      (println (str "\ningest (ANAGNOSIS, the pure layer): " (count ok?) "/" (count files)
                    " documents in " (format "%.0f" ms) " ms"
                    (when (pos? idem) (str " (" idem " idempotent)"))))
      (let [from-git  (count (filter #(= :git (:provenance %)) ok?))
            from-mtime (remove #(= :git (:provenance %)) ok?)]
        (println (str "provenance (retrieved-at): " from-git " document(s) from the git commit"
                      " that last touched them"
                      (when (seq from-mtime)
                        (str ", " (count from-mtime) " from the file mtime (git does not track: "
                             (str/join ", " (map :file from-mtime)) ")")))))
      (doseq [r results :when (not= :ok (:status r))] (print-outcome r))
      (when (seq failures)
        (println (str "\nREFUSED: " (count failures) " document(s) failed to ingest — nothing was written."))
        (System/exit 1))
      (when (seq collisions)
        (println (str "\nREFUSED: " (count collisions) " of " (count files)
                      " document(s) changed since this cosmos was built — nothing was written."))
        (println "The ingestion layer never overwrites and never mints an edition: a changed")
        (println "sequence is a collision by design (demiourgia/compose-syntagma). Your choices:")
        (println (str "  * re-run with --rebuild to discard " (:dir cfg) " and re-ingest every document."))
        (println "    Unchanged documents land at byte-identical topoi; each changed document gets")
        (println "    a NEW arrangement at its unchanged stable address (title+maker).")
        (println "  * or revert the changed documents to the ingested revision.")
        (System/exit 1))
      (let [ref (surface (:dir cfg) kosmos)
            ingested (into {} (map (juxt :file :document-topos)) ok?)
            stale (stale-documents ref ingested)]
        (when (seq stale)
          (println (str "\nREFUSED: " (count stale) " document(s) the cosmos holds are no longer"
                        " what the corpus produces at that uri — nothing was written."))
          (println "A renamed title or a dropped file does NOT collide (the stable address is")
          (println "title+maker), so without this check the old document would stay behind:")
          (doseq [{:keys [uri held expected]} stale]
            (println (str "  " uri))
            (println (str "    held by     " (str/join ", " held)))
            (println (str "    corpus now  " expected)))
          (println (str "Same operator action: re-run with --rebuild to discard " (:dir cfg)
                        " and re-ingest."))
          (System/exit 1))
      (let [t-verify (System/nanoTime)
            checks (mapv #(check-document ref %) ok?)
            verify-ms (/ (- (System/nanoTime) t-verify) 1e6)
            _ (println (str "\nself-check over the MCP surface (kb_syntagma_render + kb_cite per document): "
                            (format "%.0f" verify-ms) " ms"))
            _ (doseq [{:keys [file ok? rendered blocks cited sequence-ok? error]} checks
                      :when (not ok?)]
                (println (str "  CHECK FAILED " file " -> " (pr-str (or error
                                                                       {:blocks blocks
                                                                        :rendered rendered
                                                                        :cited cited
                                                                        :sequence-ok? sequence-ok?})))))
            bad (remove :ok? checks)]
        (when (seq bad)
          (println (str "\nREFUSED: " (count bad) " document(s) failed the citation/sequence check"))
          (System/exit 1))
        (let [stats  (mcp-call ref "kb_stats" {})
              t-persist (System/nanoTime)
              persist (mcp-call ref "kb_persist" {})
              persist-ms (/ (- (System/nanoTime) t-persist) 1e6)]
          (println "\nstatistics (MCP kb_stats, over the served cosmos):")
          (report-stats stats)
          (let [participations (reduce + (map :cited checks))
                distinct-blocks (get (:by-kind stats) :block 0)]
            (println (str "  participation rows  " (fmt-int participations)
                          " citation rows over " (count checks) " document(s), resolving to "
                          (fmt-int distinct-blocks) " distinct block pieces"
                          (when (pos? (- participations distinct-blocks))
                            (str " (" (- participations distinct-blocks)
                                 " reused: identical text is ONE piece)")))))
          (println (str "\ndurability barrier (MCP kb_persist): " (pr-str persist)
                        " in " (format "%.0f" persist-ms) " ms"))
          ;; read-back: the artifact must boot on its own, with its own digest check
          (let [t-boot (System/nanoTime)
                ref2 (atom (mcp/build-state {:cosmos-path path}))
                boot-ms (/ (- (System/nanoTime) t-boot) 1e6)
                stats2 (mcp-call ref2 "kb_stats" {})]
            (println (str "read-back (fresh boot from " path "): " (fmt-int (:topos stats2))
                          " hyle, " (fmt-int (:syntagmata stats2)) " syntagmata, "
                          (fmt-int (get (:by-kind stats2) :source 0)) " sources"
                          " in " (format "%.0f" boot-ms) " ms (store/verify-cosmos! passed)"))
            (when-not (= (:topos stats) (:topos stats2))
              (println "  WARNING: the read-back count differs from the served count")))
          (spit (io/file (:dir cfg) "documents.edn")
                (pr-str (inventory-edn files results (str (Instant/now)) stats)))
          (println (str "\ndocument inventory: " (io/file (:dir cfg) "documents.edn")))
          (doseq [c checks]
            (println (str "  " (:topos c) "  " (:file c)
                          "  (" (fmt-int (:blocks c)) " blocks, " (:title c) ")")))
          (println "\nOK")))))))

(defn -main [& args]
  (let [cfg (try (parse-flags args)
                 (catch Exception e
                   (println (str "error: " (.getMessage e)))
                   (print-usage)
                   (System/exit 2)))]
    (if (:help cfg)
      (print-usage)
      (if (str/blank? (str (:demiourgos cfg)))
        (do (println "error: --demiourgos <operator>/<agent> is REQUIRED (no default)")
            (print-usage)
            (System/exit 2))
        (try
          (run cfg)
          (catch Exception e
            (println (str "\nBUILD FAILED: " (or (ex-data e) (.getMessage e))))
            (System/exit 1)))))))
