(ns knowledgebase.transport.ingest
  "Deterministic document ingest for the `cosmos` CLI.

  I/O lives here (transport/ is the adapter layer): reading source bytes,
  spawning the external PDF tools, hashing, and computing the dry-run diff.
  The pure format adapters remain in `knowledgebase.anagnosis`.

  Byte-coherence contract (docs/INGEST-NORMALIZATION.md): the same bytes plus
  the same tool versions produce the same block topoi; the generator stamp is
  carried on every admitted block/source/syntagma; a re-ingest computes the
  proposed sequence before writing and reports added/removed/changed topoi by
  page. `--dry-run` writes nothing."
  (:require [clojure.java.io :as io]
            [clojure.set :as set]
            [clojure.string :as str]
            [knowledgebase.anagnosis :as an]
            [knowledgebase.anagnosis.formats.pdf :as pdf]
            [knowledgebase.anagnosis.spi :as spi]
            [knowledgebase.cosmos :as c]
            [knowledgebase.demiourgia :as dem]
            [knowledgebase.dispatch :as d]
            [knowledgebase.store :as store]
            [knowledgebase.syntagma :as sy]
            [knowledgebase.transport.pdf-docling :as pdfb])
  (:import (java.io ByteArrayInputStream File)
           (java.nio.charset StandardCharsets)
           (java.nio.file Files)
           (java.security MessageDigest)
           (java.text Normalizer Normalizer$Form)
           (java.util.concurrent TimeUnit)
           (java.util.zip ZipInputStream)))

(def formats
  "Formats the `cosmos ingest` verb accepts (the pure adapters in anagnosis)."
  #{:pdf :epub :html :markdown :text})

(defn format-keyword
  "CLI format spelling -> keyword, or nil."
  [s]
  (when (string? s)
    (case (str/lower-case (str/trim s))
      "pdf" :pdf
      "epub" :epub
      "html" :html "htm" :html
      "md" :markdown "markdown" :markdown
      "txt" :text "text" :text
      nil)))

(defn extension-format
  "Format inferred from a filename extension, or nil."
  [^File f]
  (let [n (str/lower-case (.getName f))
        i (str/last-index-of n ".")]
    (when i (format-keyword (subs n (inc i))))))

(def ^:private max-chunk-chars 4000)
(def ^:private chunk-overlap 0)
(def ^:private thin-words-per-page 25)
(def ^:private thin-cjk-per-page 25)
(def ^:private thin-min-pages 5)

(defn- fail [cause]
  (throw (ex-info (pr-str cause) {:cause cause})))

;; --- hashing / canonical normalization ----------------------------------------

(defn sha256-hex
  "Lowercase hex SHA-256 of bytes."
  ^String [^bytes bytes]
  (let [md (MessageDigest/getInstance "SHA-256")
        bs (.digest md bytes)]
    (apply str (map #(format "%02x" %) bs))))

(defn- sha256-string [^String s]
  (sha256-hex (.getBytes s StandardCharsets/UTF_8)))

(defn normalize-text
  "The pinned canonical text normalization (see docs/INGEST-NORMALIZATION.md):
  strip a leading BOM, Unicode NFC, LF line endings, strip trailing horizontal
  whitespace on each line, collapse 3+ newlines to two, and trim the ends.
  Horizontal whitespace inside a line is deliberately NOT collapsed (layout and
  code indentation are content)."
  [s]
  (let [s (-> (str (or s ""))
              (str/replace #"^\uFEFF" "")
              (#(Normalizer/normalize % Normalizer$Form/NFC))
              (str/replace #"\r\n?" "\n"))
        lines (map #(str/replace % #"[ \t]+$" "") (str/split s #"\n" -1))
        t (str/join "\n" lines)]
    (-> t
        (str/replace #"\n{3,}" "\n\n")
        str/trim)))

(defn- normalize-code-text
  "Steps 1-4 only (BOM, NFC, LF, trailing horizontal whitespace), preserving
  code line layout and blank runs (no step-5 collapse, no edge trim)."
  [s]
  (let [s (-> (str (or s ""))
              (str/replace #"^\uFEFF" "")
              (#(Normalizer/normalize % Normalizer$Form/NFC))
              (str/replace #"\r\n?" "\n"))
        lines (map #(str/replace % #"[ \t]+$" "") (str/split s #"\n" -1))]
    (str/join "\n" lines)))

(defn- normalize-block [b]
  (let [code? (= :code (:kind b))]
    (cond-> b
      (string? (:text b)) (update :text (if code? normalize-code-text normalize-text))
      (seq (:cells b)) (update :cells #(mapv normalize-text %)))))

(defn- normalize-document [doc]
  (-> doc
      (update :title #(when (string? %) (normalize-text %)))
      (update :blocks #(mapv normalize-block (or % [])))))

(defn- split-long-text [s]
  (loop [s (str/trim (str s)) out []]
    (if (<= (count s) max-chunk-chars)
      (conj out s)
      (let [window (subs s 0 max-chunk-chars)
            cut (last (keep-indexed (fn [i ch]
                                      (when (Character/isWhitespace ^char ch) (inc i)))
                                    window))
            cut (if (and cut (pos? cut)) cut max-chunk-chars)
            head (str/trim (subs s 0 cut))
            tail (str/trim (subs s cut))]
        (if (or (str/blank? head) (str/blank? tail))
          (conj out s)
          (recur tail (conj out head)))))))

(defn- chunk-block [b]
  (if (and (#{:paragraph :quote :list-item} (:kind b))
           (string? (:text b))
           (> (count (:text b)) max-chunk-chars))
    (mapv #(assoc b :text %) (split-long-text (:text b)))
    [b]))

(defn- chunk-document [doc]
  (update doc :blocks #(vec (mapcat chunk-block (or % [])))))

(defn- document-text
  "Canonical text of the normalized document: one line per block, with page
  sentinels and table cells rendered canonically."
  [doc]
  (->> (:blocks doc)
       (map (fn [b]
              (case (:kind b)
                :page-break (str "<!-- page: " (:page b) " -->")
                :table-row (str/join " | " (:cells b))
                (str (or (:text b) "")))))
       (str/join "\n")))

;; --- external tools ------------------------------------------------------------

(defn- which [^String tool]
  (some (fn [dir]
          (let [f (io/file dir tool)]
            (when (.canExecute f) (.getPath f))))
        (str/split (or (System/getenv "PATH") "") (re-pattern (File/pathSeparator)))))

(defn- run-cmd
  "Run argv with captured stdout/stderr in PID-unique temp files. Captures the
  exit status (never a shell pipeline) and kills the process tree on timeout."
  [argv timeout-s]
  (let [pid (.pid (java.lang.ProcessHandle/current))
        out (File/createTempFile (str "cosmos-ingest-" pid "-out") ".tmp")
        err (File/createTempFile (str "cosmos-ingest-" pid "-err") ".tmp")]
    (try
      (let [pb (doto (ProcessBuilder. ^java.util.List (vec argv))
                 (.redirectOutput out)
                 (.redirectError err))
            p (.start pb)
            done? (.waitFor p (long timeout-s) TimeUnit/SECONDS)]
        (when-not done?
          (try
            (doseq [d (iterator-seq (.iterator (.descendants (.toHandle p))))]
              (.destroyForcibly ^java.lang.ProcessHandle d))
            (catch Exception _ nil))
          (.destroyForcibly p))
        {:exit (if done? (.exitValue p) -1)
         :out (slurp out)
         :err (slurp err)
         :timed-out? (not done?)})
      (finally
        (.delete out)
        (.delete err)))))

(defn- tool-version [tool]
  (let [{:keys [exit out err]} (run-cmd [tool "-v"] 15)
        s (str/trim (str (or out "") "\n" (or err "")))]
    (when (zero? exit)
      (some-> (first (remove str/blank? (str/split-lines s)))
              str/trim))))

(defn- require-tool! [tool hint]
  (when-not (which tool)
    (fail {:tool-missing {:tool tool :hint hint}})))

(defn- pdfinfo-pages [f timeout-s]
  (require-tool! "pdfinfo" "install poppler-utils (pdfinfo, pdftotext)")
  (let [{:keys [exit out err timed-out?]} (run-cmd ["pdfinfo" (.getPath ^File f)] timeout-s)]
    (when timed-out? (fail {:extractor-timeout {:tool "pdfinfo" :file (.getPath ^File f)}}))
    (when-not (zero? exit)
      (fail {:extractor-failed {:tool "pdfinfo" :exit exit :stderr (str/trim err)}}))
    (when-some [[_ n] (re-find #"(?m)^Pages:\s+(\d+)\s*$" out)]
      (Long/parseLong n))
    ;; fall through -> nil pages; checked by caller
    ))

(defn- pdftotext-extract [f timeout-s]
  (require-tool! "pdftotext" "install poppler-utils (pdftotext)")
  (let [{:keys [exit out err timed-out?]} (run-cmd ["pdftotext" "-layout" (.getPath ^File f) "-"] timeout-s)]
    (when timed-out? (fail {:extractor-timeout {:tool "pdftotext" :file (.getPath ^File f)}}))
    (when-not (zero? exit)
      (fail {:extractor-failed {:tool "pdftotext" :exit exit :stderr (str/trim err)}}))
    {:text out :extractor {:tool "pdftotext" :version (or (tool-version "pdftotext") "unknown") :mode "layout"}}))

(defn- docling-configured? []
  (boolean (or (not (str/blank? (System/getenv "KB_PDF_DOCLING_PYTHON")))
               (not (str/blank? (System/getenv "KB_PDF_DOCLING_VENV"))))))

(defn- split-marked-pages [text]
  (let [re #"(?s)<!--\s*page:\s*(\d+)\s*-->(.*?)(?=<!--\s*page:\s*\d+\s*-->|\z)"]
    (mapv (fn [[_ n body]] [(Long/parseLong n) body])
          (re-seq re (str text)))))

(defn- marked-text [pages]
  (str/join "" (map-indexed (fn [i p]
                              (str "<!-- page: " (inc i) " -->\n" p "\n"))
                            pages)))

(defn- words-of [s] (count (re-seq #"\S+" (str s))))
(defn- cjk-of [s] (count (re-seq #"[\u3040-\u30ff\u3400-\u4dbf\u4e00-\u9fff\uf900-\ufaff]" (str s))))

(defn- thin-cause [pages norm-pages]
  (let [body (str/join "\n" norm-pages)
        words (words-of body)
        cjk (cjk-of body)
        n (max 1 (count norm-pages))
        wpp (/ words (double n))
        cpp (/ cjk (double n))]
    (when (or (zero? words)
              (and (>= (count norm-pages) thin-min-pages)
                   (< wpp thin-words-per-page)
                   (< cpp thin-cjk-per-page)))
      {:needs-ocr {:pages (count norm-pages)
                   :words words
                   :cjk cjk
                   :words-per-page (/ (Math/round (* 100.0 wpp)) 100.0)
                   :cjk-per-page (/ (Math/round (* 100.0 cpp)) 100.0)
                   :threshold-words-per-page thin-words-per-page
                   :threshold-cjk-per-page thin-cjk-per-page
                   :min-pages thin-min-pages}})))

(defn- normalize-pdf-pages [page-texts]
  (let [norm (mapv normalize-text page-texts)
        cause (thin-cause nil norm)]
    (when cause (fail cause))
    {:pages norm :text (marked-text norm)}))

(defn- extract-pdf [f timeout-s]
  (if (docling-configured?)
    (let [{:keys [markdown pages extractor]} (pdfb/convert! (.getPath ^File f) {:timeout-s timeout-s})
          info-pages (pdfinfo-pages f timeout-s)
          ms (split-marked-pages markdown)]
      (when-not (= (count ms) (or pages 0) info-pages)
        (fail {:page-map-mismatch {:markers (count ms) :converter-pages pages :pdfinfo-pages info-pages}}))
      (when-not (= (mapv first ms) (vec (range 1 (inc info-pages))))
        (fail {:page-map-mismatch {:markers (mapv first ms) :pdfinfo-pages info-pages}}))
      (let [{:keys [text pages]} (normalize-pdf-pages (mapv second ms))]
        {:text text
         :pages (count pages)
         :extractor {:tool (name extractor) :version "unknown"}}))
    (let [info-pages (pdfinfo-pages f timeout-s)
          {:keys [text extractor]} (pdftotext-extract f timeout-s)
          raw-pages (if (str/blank? text)
                      ;; an empty extraction is not a page-map failure: every
                      ;; page is empty, which the substance gate refuses below
                      (vec (repeat info-pages ""))
                      (let [t (-> text (str/replace #"\r\n?" "\n"))
                            ;; pdftotext terminates every page (including the
                            ;; last) with a formfeed. Strip exactly ONE terminal
                            ;; sentinel, never all trailing formfeeds: a real
                            ;; empty last page is "page\f\f" and both formfeeds
                            ;; belong to the page map.
                            t (if (str/ends-with? t "\f")
                                (subs t 0 (dec (count t)))
                                t)]
                        (str/split t #"\f" -1)))]
      (when (not= (count raw-pages) info-pages)
        (fail {:page-map-mismatch {:pages (count raw-pages) :pdfinfo-pages info-pages}}))
      (when-not (and info-pages (pos? info-pages))
        (fail {:page-map-mismatch {:pages 0 :pdfinfo-pages info-pages}}))
      (let [{:keys [text pages]} (normalize-pdf-pages raw-pages)]
        {:text text
         :pages (count pages)
         :extractor extractor}))))

;; --- preparation ---------------------------------------------------------------

(defn- slugify [s]
  (let [n (Normalizer/normalize (str s) Normalizer$Form/NFD)
        ascii (str/replace n #"\p{M}" "")
        slug (-> ascii
                 str/lower-case
                 (str/replace #"[^a-z0-9]+" "-")
                 (str/replace #"^-+|-+$" ""))]
    (when-not (str/blank? slug) slug)))

(defn- stem-of [^File f]
  (let [n (.getName f)
        i (str/last-index-of n ".")]
    (if (and i (pos? i)) (subs n 0 i) n)))

(defn- derive-title [prepared ^File f source-sha]
  (let [doc-title (:title prepared)
        stem (stem-of f)]
    (cond
      (not (str/blank? (str doc-title))) doc-title
      (not (str/blank? stem)) stem
      :else (str "book-" (subs source-sha 0 12)))))

(defn- derive-book [title source-sha]
  (or (slugify title)
      (str "book-" (subs source-sha 0 12))))

(defn- args-hash [format kind]
  (sha256-string
   (pr-str {:format (name format)
            :kind kind
            :chunker {:max-chars max-chunk-chars :overlap chunk-overlap}
            :normalization "nfc-lf-trim-collapse-3nl-v1"})))

(defn- file-bytes [^File f]
  (try (Files/readAllBytes (.toPath f))
       (catch Exception e (fail {:file-unreadable (.getPath f) :detail (.getMessage e)}))))

(defn- prepare-file
  "Read and normalize one file. Returns {:status :ok ...} or {:status :error :cause ...}."
  [^File f format opts]
  (try
    (when-not (.exists f)
      (fail {:file-missing (.getPath f)}))
    (when (.isDirectory f)
      (fail {:file-is-directory (.getPath f)}))
    (let [bytes (file-bytes f)
          source-sha (sha256-hex bytes)
          prepared
          (if (= :pdf format)
            (let [{:keys [text pages extractor]} (extract-pdf f (:timeout-s opts 7200))
                  rd (an/read-document {:text text :format :pdf :scrub? false})]
              (if (not= :ok (:status rd))
                rd
                (let [doc (chunk-document (normalize-document (:document rd)))]
                  {:status :ok :format :pdf :document doc :normalized-text text
                   :pages pages :extractor extractor
                   :title (:title doc)})))
            (let [rd (an/read-document {:bytes bytes :format format :hint (.getName f)})]
              (if (not= :ok (:status rd))
                rd
                (let [doc (normalize-document (:document rd))
                      norm-text (document-text doc)]
                  {:status :ok :format format :document (chunk-document doc)
                   :normalized-text norm-text
                   :extractor {:tool "anagnosis" :version "1"}
                   :title (:title doc)}))))]
      (if (not= :ok (:status prepared))
        prepared
        (let [title (or (:title opts) (derive-title prepared f source-sha))
              book (derive-book title source-sha)
              gen {:tool (or (get-in prepared [:extractor :tool]) "anagnosis")
                   :tool-version (or (get-in prepared [:extractor :version]) "1")
                   :args-hash (args-hash format (:kind opts))
                   :source-sha256 source-sha
                   :normalized-sha256 (sha256-string (:normalized-text prepared))}]
          {:status :ok
           :format format
           :title title
           :book book
           :document (:document prepared)
           :normalized-text (:normalized-text prepared)
           :extractor (:extractor prepared)
           :extractor-pages (:pages prepared)
           :generator gen
           :source-sha256 source-sha
           :kind (:kind opts)})))
    (catch clojure.lang.ExceptionInfo e
      {:status :error :cause (or (:cause (ex-data e)) (ex-data e))})
    (catch Exception e
      {:status :error :cause {:internal (.getMessage e)}})))

;; --- dry-run diff --------------------------------------------------------------

(defn- page-sets
  "Map page number -> set of block topoi. Page numbers come from :page-break
  blocks (the page sentinel is emitted by the PDF adapter before its page's
  blocks); formats without page breaks use page 1."
  [pairs]
  (loop [pairs pairs, page 1, out {}]
    (if-let [[b t] (first pairs)]
      (let [p (if (= :page-break (:kind b)) (or (:page b) page) page)]
        (recur (rest pairs) p (update out p (fnil conj #{}) t)))
      out)))

(defn- block-pair [kosmos b dm prov]
  [b (d/topos-of kosmos (an/block-piece b dm prov))])

(defn- existing-pairs [kosmos seq]
  (mapv (fn [t] [(or (:block (c/hyle-at kosmos t)) {}) t]) seq))

(defn- old-source-generator [kosmos stable]
  (some (fn [t]
          (let [p (c/hyle-at kosmos t)]
            (when (= :source (:kind p))
              (select-keys (:provenance p)
                           [:tool :tool-version :args-hash :source-sha256 :normalized-sha256]))))
        (or (c/links-from kosmos stable) #{})))

(defn- page-diff [kosmos stable old-seq new-pairs]
  (let [old-pages (page-sets (existing-pairs kosmos old-seq))
        new-pages (page-sets new-pairs)
        pages (sort (into (set (keys old-pages)) (set (keys new-pages))))]
    (mapv (fn [p]
            (let [o (get old-pages p #{})
                  n (get new-pages p #{})
                  added (set/difference n o)
                  removed (set/difference o n)
                  status (cond
                           (and (empty? added) (empty? removed)) :unchanged
                           (and (seq added) (seq removed)) :changed
                           (seq added) :added
                           (seq removed) :removed
                           :else :unchanged)]
              {:page p
               :status status
               :added (vec (sort added))
               :removed (vec (sort removed))}))
          pages)))

(defn- diff-map [kosmos prepared dm prov opts]
  (let [stable (sy/syntagma-topos (:title prepared) dm)
        exists? (some? (c/hyle-at kosmos stable))
        old-seq (when exists? (or (sy/sequence-of kosmos stable) []))
        new-pairs (mapv (fn [b] (block-pair kosmos b dm prov)) (:blocks (:document prepared)))
        rows (if exists?
               (page-diff kosmos stable old-seq new-pairs)
               ;; no existing document: every page is new
               (let [new-pages (page-sets new-pairs)
                     pages (sort (keys new-pages))]
                 (mapv (fn [p]
                         {:page p :status :added
                          :added (vec (sort (get new-pages p #{})))
                          :removed []})
                       pages)))
        added (reduce + 0 (map #(count (:added %)) rows))
        removed (reduce + 0 (map #(count (:removed %)) rows))
        seq-changed? (boolean (some #(not= :unchanged (:status %)) rows))
        gen-changed? (when exists?
                       (let [old (old-source-generator kosmos stable)]
                         (and (some? old) (not= old prov))))
        changes? (or (not exists?) seq-changed? (boolean gen-changed?))]
    {:dry-run (boolean (:dry-run? opts))
     :format (:format prepared)
     :title (:title prepared)
     :book (:book prepared)
     :kind (:kind opts)
     :document {:stable stable :exists? exists? :sequence-changed? seq-changed?}
     :source-sha256 (:source-sha256 prepared)
     :normalized-sha256 (get-in prepared [:generator :normalized-sha256])
     :generator (:generator prepared)
     :generator-changed? (boolean gen-changed?)
     :changes? changes?
     :added-total added
     :removed-total removed
     :pages rows}))

;; --- public ingest -------------------------------------------------------------

(defn valid-author?
  "An ingest author is an explicit `<operator>/<agent>` identity (AGENTS.md:
  attribution is per agent; a generic build default is a defect in the trail)."
  [author]
  (let [s (cond
            (string? author) author
            (map? author) (:name author)
            :else nil)
        s (when (string? s) (str/trim s))]
    (boolean (and s (re-matches #"[^/\s]+/[^/\s]+" s)))))

(defn- author-value [opts]
  (or (:demiourgos opts) (:author opts)))

(defn ingest-file
  "Ingest one file into `kosmos`. Returns the an/ingest idiom with a `:diff`
  report; `:dry-run?` computes the diff and writes nothing. Requires an
  explicit `:demiourgos`/`:author` in `<operator>/<agent>` shape."
  ([kosmos ^File f format]
   (ingest-file kosmos f format {}))
  ([kosmos ^File f format opts]
   (let [fmt (or (if (keyword? format) format (format-keyword format)) format)
         author (author-value opts)]
     (cond
       (not (contains? formats fmt))
       {:status :error :cause {:unsupported-format fmt}}

       (not (valid-author? author))
       {:status :error
        :cause (if (or (nil? author) (str/blank? (str author)))
                 {:missing-author "pass :demiourgos / --author <operator>/<agent>"}
                 {:bad-author {:value author :shape "<operator>/<agent>"}})}

       :else
       (let [prepared (prepare-file f fmt opts)]
         (if (not= :ok (:status prepared))
           prepared
           (let [dm (dem/normalize-demiourgos author)
                 prov (:generator prepared)
                 diff (diff-map kosmos prepared dm prov opts)
                 common {:title (:title prepared)
                         :demiourgos dm
                         :document (:document prepared)
                         :format fmt
                         :extractor (:extractor prepared)
                         :provenance prov
                         :book (:book prepared)
                         :kind (:kind opts)
                         :uri (or (:uri opts) (.getName ^File f))
                         :license (:license opts)}]
             (if (:dry-run? opts)
               {:status :ok
                :result (assoc diff :dry-run true)
                :diff diff}
               (let [r (an/ingest kosmos common)]
                 (cond-> (assoc r :diff diff :book (:book prepared) :generator prov)
                   (= :error (:status r)) (assoc :prepared prepared)))))))))))

;; --- directory enumeration -----------------------------------------------------

(defn- glob-pattern [glob]
  (when (not (str/blank? glob))
    (re-pattern
     (str "^"
          (-> (str glob)
              (str/replace #"([.^$+(){}|\\])" "\\\\$1")
              (str/replace "*" ".*")
              (str/replace "?" "."))
          "$"))))

(defn- matches-filter? [glob-re rel]
  (when glob-re
    (or (boolean (re-matches glob-re rel))
        (boolean (re-matches glob-re (last (str/split rel #"[/\\]")))))))

(defn list-files
  "Sorted files under `dir`; `filter-glob` (e.g. `*.pdf`) restricts to matching
  names/relative paths. Hidden files and directories are skipped."
  [^File dir filter-glob]
  (when-not (.isDirectory dir)
    (fail {:not-a-directory (.getPath dir)}))
  (let [root-path (.toPath dir)
        re (glob-pattern filter-glob)]
    (->> (file-seq dir)
         (remove #(.isDirectory ^File %))
         (filter (fn [^File f]
                   (let [rel (str (.relativize root-path (.toPath f)))]
                     (and (not (some #(str/starts-with? % ".") (str/split (str rel) #"[/\\]")))
                          (or (nil? re) (matches-filter? re rel))))))
         (sort-by #(.getPath ^File %))
         vec)))

(defn extension-of [^File f]
  (let [n (str/lower-case (.getName f))
        i (str/last-index-of n ".")]
    (when i (subs n (inc i)))))
