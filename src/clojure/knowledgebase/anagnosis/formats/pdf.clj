(ns knowledgebase.anagnosis.formats.pdf
  "PDF adapter — a DELIBERATE GAP plus the PURE normalisation of text an
  external extractor produced. The pure core never reads a file or spawns a
  process, so PDF support is split at the I/O boundary:

  1. `parse-bytes` (raw `%PDF-` bytes) is a LOUD, TYPED refusal:
     `{:error :unsupported-format :format :pdf :requires :external-extractor
       :tools [\"pdftotext\" \"ebook-convert\" ...]}`. Never a silent empty or
     garbage parse. The caller-supplied driver (`scripts/anagnosis_ingest.clj`)
     must extract the text outside `src/`.
  2. `parse-text` accepts ALREADY-EXTRACTED text plus the extraction method and
     performs the PDF-specific normalisation below. This is pure computation
     over a string.

  Two honest options were the maintainer's to choose; the repo chose the
  external-tool route (`pdftotext`/`ebook-convert`, matching this repository's
  existing corpus scripts) over adding a PDF library, keeping the runtime
  dependency count at three. The alternative — Apache PDFBox — would move the
  same parsing into the core and is noted here for the record.

  Normalisation (from `pdftotext -layout` output, or any extractor's text):
  - form feeds (`\\f`) split pages; each page boundary after the first becomes a
    `:page-break` block carrying `:page`;
  - lines are soft-unwrapped within a paragraph (joined with a space), and a
    line ending in a hyphen followed by a lowercase letter is re-joined without
    the hyphen — the standard de-hyphenation heuristic, which cannot tell a
    genuine compound (\"well-\\nknown\") from a split word and favours the latter;
  - a repeated running header/footer is dropped when a page's first or last
    non-blank line is IDENTICAL on at least half the pages (only when there are
    >= 3 pages, only lines <= 120 chars). This is a heuristic, not layout
    understanding; the count dropped is reported in `:dropped-repeated-lines`.

  Deliberately NOT done: no column detection (`-layout` keeps visual columns but
  this adapter does not reconstruct reading order across them), no heading
  inference (pdftotext carries no structure, so everything is a paragraph), no
  figures/tables/footnotes, no ligature or font-glyph mapping beyond what the
  extractor already decoded."
  (:require [clojure.string :as str]
            [knowledgebase.anagnosis.spi :as spi])
  (:import (java.nio.charset StandardCharsets)))

(def ^:private yield-floor-bytes-per-mb
  "Below this many BYTES OF EXTRACTED TEXT per MB of PDF, a document is flagged `needs-ocr` rather than
  embedded. The number is the corpus build's own gate (`yield-floor-bytes-per-mb` in
  scripts/user_cosmos_build.clj) and it exists because of one measured failure: a slide deck whose 6 KB
  of titles became 6 KB of 'content' in the corpus, indistinguishable from a real document."
  1024)

(defn yield-verdict
  "Is this PDF worth embedding? {:verdict :ok|:needs-ocr :text-bytes :pdf-bytes :text-bytes-per-mb
  :floor-bytes-per-mb}.

  A FLAGGED ANSWER, never a silent embed: the caller can still ingest the text (titles are titles), but
  it knows the document yielded too little to be treated as content."
  [{:keys [pdf-bytes text]}]
  (let [text-bytes (count (.getBytes (str text) StandardCharsets/UTF_8))
        mb         (/ (max 1 (long (or pdf-bytes 1))) 1048576.0)
        per-mb     (/ text-bytes mb)]
    {:verdict (if (< per-mb yield-floor-bytes-per-mb) :needs-ocr :ok)
     :text-bytes text-bytes
     :pdf-bytes (long (or pdf-bytes 0))
     :text-bytes-per-mb (long (Math/round (double per-mb)))
     :floor-bytes-per-mb yield-floor-bytes-per-mb}))

(def ^:private page-marker
  #"<!--\s*page:\s*(\d+)\s*-->")

(defn page-markers
  "The page numbers a markdown/text body declares, in order. Pure."
  [text]
  (mapv #(Long/parseLong (second %)) (re-seq page-marker (str text))))

(defn page-map-check
  "Verify the page map against the PDF's REAL page count (from `pdfinfo`).

  Passes only when the markers are contiguous 1..N and N equals `pages`. Anything else throws
  {:error :page-map-mismatch}, because a SHORT marker set is not a cosmetic gap: the earlier part-index
  labelling shifted every label after a page with no content, so a document carrying 244 markers against
  262 real pages cites pages up to 18 positions early - plausible, specific and wrong. A caller that
  cannot supply a real count should not claim a page map."
  [text pages]
  (let [ms     (page-markers text)
        n      (count ms)
        pages  (long (or pages 0))
        contiguous? (= ms (vec (range 1 (inc pages))))]
    (if (and (pos? pages) (= n pages) contiguous?)
      {:verdict :ok :markers n :pages pages}
      (throw (ex-info (str "page-map mismatch: " n " marker(s) against " pages " real page(s)"
                           (when (and (pos? n) (not contiguous?))
                             " and the markers are not contiguous 1..N")
                           ". Refusing rather than returning a plausible map: a short marker set makes "
                           "every later citation point at the wrong page.")
                      {:error :page-map-mismatch :markers n :pages pages})))))

(defn- edges
  "The first and last non-blank line of a page."
  [lines]
  (let [nz (remove str/blank? lines)]
    (when (seq nz) [(first nz) (last nz)])))

(defn- repeated-edges
  "The set of running header/footer lines: a page edge repeated on at least
  half the pages (>= 3 pages)."
  [pages]
  (if (< (count pages) 3)
    #{}
    (let [freq (frequencies (filter #(<= (count %) 120)
                                    (mapcat edges (map str/split-lines pages))))
          threshold (int (Math/ceil (/ (count pages) 2.0)))]
      (set (for [[l n] freq :when (>= n threshold)] l)))))

(defn- strip-edge-headers
  "Drop a page's running header/footer. Takes `dropped` first so it composes in
  a `->>` chain whose earlier steps produce the line sequence last-positioned."
  [dropped lines]
  (if (empty? dropped)
    lines
    (let [ls     (vec lines)
          nz-idx (keep-indexed (fn [i l] (when-not (str/blank? l) i)) ls)]
      (if (empty? nz-idx)
        lines
        (let [fi (first nz-idx), li (last nz-idx)]
          (->> (map-indexed (fn [i l]
                              (if (and (or (= i fi) (= i li)) (contains? dropped l))
                                nil l))
                            ls)
               (remove nil?)))))))

(defn- join-lines
  "Soft-unwrap a paragraph's lines; re-join a hyphenated line break."
  [lines]
  (loop [ls (vec lines), out ""]
    (if (empty? ls)
      out
      (let [ln (first ls)]
        (recur (subvec ls 1)
               (cond
                 (empty? out) ln
                 (and (str/ends-with? out "-") (re-matches #"[a-z].*" ln))
                 (str (subs out 0 (dec (count out))) ln)
                 :else (str out " " ln)))))))

(defn- page-paragraphs [page dropped]
  (->> (map str/trim (str/split-lines page))
       (strip-edge-headers dropped)
       (partition-by str/blank?)
       (remove #(str/blank? (first %)))
       (keep (fn [g]
               (let [t (join-lines g)]
                 (when-not (str/blank? t) {:kind :paragraph :text t}))))))

(def ^:private marked-page-re
  #"(?s)<!--\s*page:\s*(\d+)\s*-->(.*?)(?=<!--\s*page:\s*\d+\s*-->|\z)")

(defn- marked-pages
  "Explicit page sentinels -> [[page-number text] …]. Page numbers come FROM the
  markers, never from the position of a post-filter split (the 262/244 shift)."
  [text]
  (mapv (fn [[_ n body]] [(Long/parseLong n) body])
        (re-seq marked-page-re (str text))))

(defn- pages->document
  "Build the document from page texts and their page numbers. `numbers` are the
  real page numbers (1..N for form-feed input, marker numbers for marked input)."
  [pages numbers dropped]
  (loop [i 0, blocks []]
    (if (>= i (count pages))
      {:title nil
       :pages (count pages)
       :dropped-repeated-lines (count dropped)
       :blocks blocks}
      (let [blocks (if (pos? i)
                     (conj blocks {:kind :page-break :page (nth numbers i)})
                     blocks)
            blocks (into blocks (page-paragraphs (nth pages i) dropped))]
        (recur (inc i) blocks)))))

(defn pdf-document
  "Extracted text -> normalized document map (paragraphs + page breaks).
  Accepts form-feed page breaks (pdftotext) or explicit `<!-- page: N -->`
  sentinels; with sentinels the page numbers are taken from the markers.
  `:scrub? false` disables the heuristic repeated-edge scrub (an ingest driver
  with its own explicit scrub rules passes it)."
  ([text] (pdf-document text {}))
  ([text opts]
   (let [marked (marked-pages text)]
     (if (seq marked)
       (let [pages (mapv second marked)
             nums  (mapv first marked)
             dropped (if (false? (:scrub? opts)) #{} (repeated-edges pages))]
         (pages->document pages nums dropped))
       (let [pages (str/split (str/replace (str text) "\r\n" "\n") #"\f")
             dropped (if (false? (:scrub? opts)) #{} (repeated-edges pages))]
         (pages->document pages (vec (range 1 (inc (count pages)))) dropped))))))

(defrecord PdfFormat []
  spi/DocumentFormat
  (extensions [_] #{"pdf"})
  (sniff-bytes [_ bytes]
    (when (and (>= (alength bytes) 5)
               (= "%PDF-" (String. bytes 0 5 java.nio.charset.StandardCharsets/ISO_8859_1)))
      :high))
  (parse-bytes [_ _bytes _opts]
    (throw (ex-info
            "PDF ingestion needs an external text extractor: the pure core does not read files or spawn processes"
            {:error :unsupported-format
             :format :pdf
             :requires :external-extractor
             :tools ["pdftotext -layout <in> -"
                     "ebook-convert <in> <out.txt>"]
             :detail "extract the text in the driver, then ingest with :text and :format :pdf"})))
  (parse-text [_ text opts] (pdf-document text opts)))

(spi/register-format! :pdf (->PdfFormat))
