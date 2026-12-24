(ns anagnosis-ingest
  "Driver for the ANAGNOSIS ingestion layer (scripts/ is NOT on the classpath).

  ALL I/O lives here and ONLY here (see test/knowledgebase/architecture_test.clj):
  walking the input, reading bytes, invoking the PDF extractor, and loading and
  saving the cosmos through an Apeiron store. The `knowledgebase.anagnosis`
  layer itself is pure — bytes/strings in, values out.

  Usage:
    (anagnosis-ingest/-main \"<file-or-dir>\" \"<store-path>\" [flags])

  Store selection mirrors the MCP wiring: `*.edn` -> EDN file, `*.db` -> SQL
  (SQLite), anything else -> an Apothiki directory.

  Flags:
    --license <s>       recorded in every document's :source record
    --demiourgos <s>    maker name (default \"anagnostes\")
    --retrieved-at <s>  override the retrieval timestamp (default: the git
                        committer instant of the last commit that touched the
                        path; a path git does not track falls back to the file
                        mtime, and the run SAYS SO — see below)
    --title <s>         force one title for every file (default: the document's
                        own title, else the file basename)

  PDF: detected from magic bytes, then extracted OUTSIDE the pure core with
  `pdftotext -layout <in> -` (preferred: layout mode keeps column/table
  structure readable and matches this repository's existing corpus scripts) or,
  when pdftotext is absent, `ebook-convert <in> <out.txt>`. The extractor's tool
  name and version are recorded in the :source record. When NEITHER tool is on
  PATH the file fails with a clear precondition error naming the install — never
  a silent skip.

  Determinism: the same directory gives the same topoi on a second run
  (re-ingest is idempotent). The :source record's `:retrieved-at` is the
  REVISION's committer instant, not the file's mtime — docs/DOGFOOD.md F7: an
  mtime there let a bare `touch` mint a NEW :source record for unchanged
  content. `scripts/kb_dogfood_build.clj` (the loop's driver) applies the same
  rule; the two agree. A path git cannot answer for keeps the mtime, and the run
  prints which documents did. Exit code is 1 when any file failed."
  (:require [clojure.java.io :as io]
            [cheshire.core :as json]
            [clojure.string :as str]
            [knowledgebase.anagnosis :as an]
            [knowledgebase.anagnosis.formats.pdf :as pdf]
            [knowledgebase.transport.pdf-docling :as pdfb]
            [knowledgebase.anagnosis.spi :as spi]
            [knowledgebase.store :as store]
            [knowledgebase.store.apothiki :as apothiki]
            [knowledgebase.store.edn :as edn-store]
            [knowledgebase.store.sql :as sql])
  (:import (java.io File)
           (java.nio.file Files)
           (java.time Instant)))

(def supported-extensions
  #{"md" "markdown" "txt" "text" "html" "htm" "docx" "pdf"})

(defn- extension [^File f]
  (let [n (str/lower-case (.getName f))
        i (str/last-index-of n ".")]
    (when i (subs n (inc i)))))

(defn- store-for [path]
  (cond
    (str/ends-with? path ".edn") (edn-store/edn-store path)
    (str/ends-with? path ".db")  (sql/sql-store (str "jdbc:sqlite:" path))
    :else                        (apothiki/apothiki-store path)))

(defn- run-tool
  "Run a command with stdout+stderr merged (avoids pipe deadlock); returns
  {:exit n :out text}."
  [cmd]
  (let [pb (doto (ProcessBuilder. ^java.util.List (vec cmd))
             (.redirectErrorStream true))
        p  (.start pb)
        out (slurp (.getInputStream p))
        code (.waitFor p)]
    {:exit code :out out}))

(defn- which [^String tool]
  (some (fn [dir]
          (let [f (io/file dir tool)]
            (when (.canExecute f) (.getPath f))))
        (str/split (or (System/getenv "PATH") "") (re-pattern (File/pathSeparator)))))

(defn- tool-version [tool]
  (let [{:keys [exit out]} (run-tool [tool (if (= tool "pdftotext") "-v" "--version")])]
    (when (zero? exit)
      (some-> (first (str/split-lines out)) str/trim))))

(defn- pdf-judgements
  "The two PDF-side judgements for a body of extracted text: the yield gate (always) and the page-map
  check (only when the extractor produced markers AND we know the real page count). Pure; never throws."
  [^File f text pages]
  (let [y (pdf/yield-verdict {:pdf-bytes (.length f) :text text})
        pm (when (and pages (seq (pdf/page-markers text)))
             (try (pdf/page-map-check text pages)
                  (catch clojure.lang.ExceptionInfo e
                    {:verdict :mismatch :error (:error (ex-data e))
                     :markers (:markers (ex-data e)) :pages (:pages (ex-data e))})))]
    {:yield y :page-map pm}))

(declare legacy-extract-pdf)

(defn- extract-pdf
  "Extract a PDF's text. DOCLING FIRST, through the env-named adapter (KB_PDF_DOCLING_PYTHON or
  KB_PDF_DOCLING_VENV); if no backend is configured the adapter refuses TYPED (:no-pdf-backend) and this
  function falls back to the older external tools (pdftotext, ebook-convert), reporting which one ran.
  Returns {:text :extractor :yield :page-map}."
  [^File f]
  (let [docling (try (pdfb/convert! (.getPath f)) (catch clojure.lang.ExceptionInfo e e))]
    (if (and (map? docling) (:markdown docling))
      (let [{:keys [markdown pages extractor]} docling
            {:keys [yield page-map]} (pdf-judgements f markdown pages)]
        {:text markdown
         :extractor {:tool (name extractor) :pages pages}
         :yield yield
         :page-map page-map})
      (legacy-extract-pdf f))))

(defn- legacy-extract-pdf
  "The pre-docling chain: pdftotext -layout, else ebook-convert. No page markers, so no page map; the
  yield gate still applies. Returns {:text :extractor :yield}."
  [^File f]
  (let [r (cond
            (which "pdftotext")
            (let [{:keys [exit out]} (run-tool ["pdftotext" "-layout" (.getPath f) "-"])]
              (when-not (zero? exit)
                (throw (ex-info "pdftotext failed" {:file (.getPath f) :output out})))
              {:text out
               :extractor {:tool "pdftotext" :version (tool-version "pdftotext") :mode "layout"}})

            (which "ebook-convert")
            (let [tmp (File/createTempFile "kb-anagnosis-" ".txt")
                  {:keys [exit out]} (run-tool ["ebook-convert" (.getPath f) (.getPath tmp)])]
              (when-not (zero? exit)
                (throw (ex-info "ebook-convert failed" {:file (.getPath f) :output out})))
              (try
                {:text (slurp tmp)
                 :extractor {:tool "ebook-convert" :version (tool-version "ebook-convert")}}
                (finally (.delete tmp))))

            :else
            (throw (ex-info
                    "no PDF extractor on PATH: install poppler-utils (pdftotext) or calibre (ebook-convert)"
                    {:file (.getPath f)
                     :required #{"pdftotext" "ebook-convert"}})))]
    (assoc r :yield (pdf/yield-verdict {:pdf-bytes (.length f) :text (:text r)}))))

(defn- files-under [path]
  (let [f (io/file path)]
    (if (.isDirectory f)
      (->> (file-seq f)
           (filter #(.isFile ^File %))
           (remove #(str/starts-with? (.getName ^File %) "."))
           (sort-by #(.getPath ^File %))
           vec)
      [f])))

(defn- read-bytes ^bytes [^File f] (Files/readAllBytes (.toPath f)))

;; --- provenance: the REVISION's instant, not the file's mtime (F7) --------------
;;
;; The same rule as the loop's driver (scripts/kb_dogfood_build.clj, where the
;; reasoning is written out): `:retrieved-at` is the committer instant of the
;; last commit that touched the path — a property of the revision, stable under
;; checkout and `touch`. An mtime there let an unchanged document mint a NEW
;; `:source` record (hyle +1, sources +1, link arcs +2) on the next refresh.
;; This driver ingests arbitrary trees, so git may not be able to answer (a
;; fixture under target/, an untracked file, a directory outside a repository):
;; then the mtime is the documented fallback and the run PRINTS which documents
;; took it. An explicit `--retrieved-at` still wins over both.

(defn- git-committed-at
  "The instant this file's content entered git, or nil when git cannot answer.
  ABSOLUTE paths only: git resolves a relative pathspec from the repository
  root, so a relative path silently matches nothing."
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
  :from :git|:mtime}. `:git` = the revision's committer instant; `:mtime` = the
  documented fallback for a path git does not track."
  [^File f]
  (if-some [t (git-committed-at f)]
    {:retrieved-at t :from :git}
    {:retrieved-at (str (Instant/ofEpochMilli (.lastModified f))) :from :mtime}))

(defn- summary-row
  "ONE document's agent-visible row: counts and topoi, never a payload.

  This is the rpc-discipline applied to ingestion - the caller learns what landed (document topos,
  its stable piece, how many blocks, each block's topos, extractor and gate verdicts) WITHOUT the document
  travelling back over the wire. `extra` carries the PDF-side facts (:extractor, :yield, :page-map) when
  there are any."
  [uri r extra]
  (if (= :ok (:status r))
    (let [res (:result r)]
      (merge {:uri uri
              :status :ok
              :topos (:document-topos res)          ; the document/arrangement address
              :source-topos (get-in res [:source :topos])
              :blocks (count (:blocks res))
              :piece-topoi (mapv :topos (:blocks res))
              :idempotent (boolean (:idempotent res))}
             extra))
    {:uri uri :status :error :cause (:cause r)}))

(defn- ingest-one
  "Ingest one file. Returns {:ingest <an/ingest result> :extra <pdf facts>} so the caller can report a
  row (counts + topoi) without the payload."
  [kosmos ^File f ^File root {:keys [license demiourgos retrieved-at title] :as cfg}]
  (let [det     (spi/detect-format (read-bytes f) {:hint (.getName f)})
        rel     (try (str (.relativize (.toPath root) (.toPath f)))
                     (catch Exception _ (.getName f)))
        base    (let [n (.getName f), i (str/last-index-of n ".")]
                  (if i (subs n 0 i) n))
        prov    (or retrieved-at (:retrieved-at (provenance-time f)))
        common  {:uri rel
                 :license license
                 :retrieved-at prov
                 :demiourgos (or demiourgos "anagnostes")}
        attempt (fn [t]
                  (if (= :pdf (:format det))
                    (let [{:keys [text extractor yield page-map]} (extract-pdf f)]
                      {:ingest (an/ingest kosmos (merge common {:text text :format :pdf
                                                                :extractor extractor :title t}))
                       :extra  {:extractor extractor :yield yield :page-map page-map}})
                    {:ingest (an/ingest kosmos (merge common {:bytes (read-bytes f)
                                                              :hint (.getName f) :title t}))
                     :extra  {}}))
        r       (attempt title)
        r       (if (and (= :error (:status (:ingest r)))
                         (contains? (:cause (:ingest r)) :missing-title))
                  (attempt base)
                  r)]
    r))

(defn- parse-flags [args]
  (loop [args (vec args), cfg {:license nil :demiourgos nil :retrieved-at nil :title nil}]
    (if (empty? args)
      cfg
      (let [[k v & more] args]
        (recur (vec more)
               (case k
                 "--license"      (assoc cfg :license v)
                 "--demiourgos"   (assoc cfg :demiourgos v)
                 "--retrieved-at" (assoc cfg :retrieved-at v)
                 "--title"        (assoc cfg :title v)
                 (throw (ex-info (str "unknown flag: " k) {:flag k}))))))))

(defn -main [& args]
  (let [[input store-path & flags] args]
    (when (or (nil? input) (nil? store-path))
      (println "usage: anagnosis-ingest <file-or-dir> <store-path> [--license L --demiourgos N --retrieved-at TS --title T]")
      (System/exit 2))
    (let [cfg   (parse-flags flags)
          root  (let [f (io/file input)] (if (.isDirectory f) f (.getParentFile f)))
          store (store-for store-path)
          k0    (store/restore store)
          files (files-under input)]
      (println (str "anagnosis: " (count files) " file(s) under " input
                    " -> " store-path
                    " (restored " (count (:hyle k0)) " hyle)"))
      (loop [fs files, k k0, done 0, idem 0, skipped 0, failed [], rows []]
        (if (empty? fs)
          (let [_ (store/verify-cosmos! k)
                _ (store/save! store k)]
            (println (str "anagnosis: ingested " done " (" idem " idempotent), "
                          "skipped " skipped ", failed " (count failed)
                          "; cosmos now " (count (:hyle k)) " hyle"))
            (println (json/generate-string
                      {:documents (count rows)
                       :ingested done :idempotent idem :skipped skipped :failed (count failed)
                       :hyle (count (:hyle k))
                       :rows rows}))
            (when-not (:retrieved-at cfg)
              (let [provs (->> files
                               (filter #(contains? supported-extensions (extension %)))
                               (map (fn [^File f] [f (provenance-time f)])))
                    mtime (remove #(= :git (:from (second %))) provs)]
                (println (str "provenance (retrieved-at): " (- (count provs) (count mtime))
                              " document(s) from the git commit that last touched the path"
                              (when (seq mtime)
                                (str ", " (count mtime) " from the file mtime (git does not track: "
                                     (str/join ", " (map #(.getPath ^File (first %)) mtime)) ")"))))))
            (doseq [[f e] failed] (println "  FAILED" f "->" (pr-str e)))
            (if (seq failed) (System/exit 1) (println "OK")))
          (let [^File f (first fs)
                outcome (if-not (contains? supported-extensions (extension f))
                          {:skip true}
                          (try
                            (let [r (ingest-one k f root cfg)]
                              (if (= :ok (:status (:ingest r)))
                                {:ok r}
                                {:fail [(.getPath f) (:cause (:ingest r))]}))
                            (catch Exception e
                              {:fail [(.getPath f) (or (ex-data e) (.getMessage e))]})))]
            (cond
              (:skip outcome)
              (recur (rest fs) k done idem (inc skipped) failed rows)

              (:ok outcome)
              (let [{:keys [ingest extra]} (:ok outcome)]
                (recur (rest fs) (:kosmos ingest) (inc done)
                       (+ idem (if (-> ingest :result :idempotent) 1 0))
                       skipped failed
                       (conj rows (summary-row (.getPath ^File f) ingest extra))))

              :else
              (recur (rest fs) k done idem skipped
                     (conj failed (:fail outcome))
                     (conj rows (summary-row (.getPath ^File f) {:status :error :cause (:fail outcome)} {}))))))))))
