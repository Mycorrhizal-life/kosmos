(ns knowledgebase.anagnosis.formats.docx
  "DOCX adapter: a `.docx` is a ZIP container; read `word/document.xml` from the
  IN-MEMORY bytes with the JDK's XML parser and walk the WordprocessingML tree.

  Namespace handling: OOXML elements live in the main WordprocessingML
  namespace (http://schemas.openxmlformats.org/wordprocessingml/2006/main),
  conventionally bound to the `w:` prefix — but the prefix is arbitrary, so the
  DOM is parsed NAMESPACE-AWARE and every lookup goes through
  `getElementsByTagNameNS`/`getAttributeNS` against that URI rather than
  matching the literal `w:` string. A document that binds the main namespace to
  a different prefix still parses. Runs are extracted in document order:
  `w:t` contributes its text, `w:br` a newline, `w:tab` a tab, `w:noBreakHyphen`
  a hyphen; any other element is descended into transparently.

  Mapping: `w:p` with a `w:pPr/w:numPr` becomes `:list-item` (list ORDER is not
  resolved — OOXML numbering lives in a separate part, so `:ordered?` is
  omitted); a `w:pStyle` of `Heading1`..`Heading6` (or `h1`..`h6`) becomes
  `:heading` with that level; `Title` becomes a level-1 heading; anything else
  is a `:paragraph`. `w:tbl` rows become `:table-row` blocks with one cell per
  `w:tc`. `w:sdt` (content controls) are descended into. Empty paragraphs are
  dropped. `:title` is the first level-1 heading.

  Deliberately NOT done: no style/numbering-part resolution beyond the two
  cases above (themes, custom styles and ordered lists are not interpreted), no
  images, no footnotes/endnotes/headers/footers (only `word/document.xml` is
  read), no hyperlink targets (link text is kept), no tracked-change
  resolution, no nested-table disambiguation (a nested table's cells are
  collected with the outer row). Malformed or non-DOCX input (no
  `word/document.xml`, unparsable XML) is a loud `:malformed-document` error."
  (:require [clojure.string :as str]
            [knowledgebase.anagnosis.spi :as spi])
  (:import (java.io ByteArrayInputStream)
           (java.util.zip ZipInputStream)
           (javax.xml.parsers DocumentBuilderFactory)
           (org.w3c.dom Document Element Node NodeList)))

(def ^:private w-ns
  "The WordprocessingML main namespace URI (the `w:` prefix's target)."
  "http://schemas.openxmlformats.org/wordprocessingml/2006/main")

(def ^:private document-entry "word/document.xml")

;; --- container -----------------------------------------------------------------

(defn- document-xml
  "The bytes of word/document.xml inside the zip, or nil when absent."
  ^bytes [^bytes bytes]
  (with-open [z (ZipInputStream. (ByteArrayInputStream. bytes))]
    (loop []
      (when-some [^java.util.zip.ZipEntry e (.getNextEntry z)]
        (if (= document-entry (.getName e))
          (.readAllBytes z)
          (recur))))))

;; --- XML -----------------------------------------------------------------------

(defn- set-feature! [^DocumentBuilderFactory f k v]
  ;; not every JDK parser knows every feature name: best-effort hardening
  (try (.setFeature f k v) (catch Exception _ nil)))

(defn- parse-xml ^Document [^bytes bs]
  (let [f (doto (DocumentBuilderFactory/newInstance)
            (.setNamespaceAware true)
            (.setExpandEntityReferences false))]
    (set-feature! f "http://apache.org/xml/features/disallow-doctype-decl" true)
    (set-feature! f "http://xml.org/sax/features/external-general-entities" false)
    (set-feature! f "http://xml.org/sax/features/external-parameter-entities" false)
    (.parse (.newDocumentBuilder f) (ByteArrayInputStream. bs))))

(defn- child-elements [^Node n]
  (let [^NodeList nl (.getChildNodes n)]
    (->> (range (.getLength nl))
         (map #(.item nl %))
         (filter #(= Node/ELEMENT_NODE (.getNodeType ^Node %))))))

(defn- els-ns [^Node n local]
  (let [^NodeList nl (.getElementsByTagNameNS n w-ns local)]
    (->> (range (.getLength nl)) (map #(.item nl %)))))

(defn- first-els-ns [n local] (first (els-ns n local)))

(defn- append-text [^StringBuilder sb ^Node n]
  (doseq [^Node c (child-elements n)]
    (let [ln (.getLocalName c)]
      (cond
        (= "t" ln)              (.append sb (.getTextContent c))
        (= "br" ln)             (.append sb "\n")
        (= "tab" ln)            (.append sb "\t")
        (= "noBreakHyphen" ln)  (.append sb "-")
        (nil? ln)               nil
        :else                   (append-text sb c)))))

(defn- text-of [n]
  (let [sb (StringBuilder.)]
    (append-text sb n)
    (str sb)))

;; --- WordprocessingML -> blocks ------------------------------------------------

(defn- heading-level [style]
  (when (and style (not (str/blank? style)))
    (when-some [[_ n] (or (re-matches #"(?i)heading\s*([1-6])" style)
                          (re-matches #"(?i)h([1-6])" style))]
      (Long/parseLong n))))

(defn- p-block [^Element p]
  (let [pPr   (first-els-ns p "pPr")
        style (when-some [ps (and pPr (first-els-ns pPr "pStyle"))]
                (.getAttributeNS ps w-ns "val"))
        nump  (and pPr (first-els-ns pPr "numPr"))
        text  (str/trim (text-of p))]
    (cond
      (str/blank? text)      nil
      nump                   {:kind :list-item :text text}
      (and style (re-matches #"(?i)title" style)) {:kind :heading :level 1 :text text}
      :else                  (if-some [lvl (heading-level style)]
                               {:kind :heading :level lvl :text text}
                               {:kind :paragraph :text text}))))

(defn- table-blocks [^Element tbl]
  (keep (fn [^Element tr]
          (let [cells (mapv #(str/trim (text-of %)) (els-ns tr "tc"))]
            (when (some #(not (str/blank? %)) cells)
              {:kind :table-row :cells cells :text (str/join " | " cells)})))
        (els-ns tbl "tr")))

(defn- walk-blocks [^Node n]
  (mapcat (fn [^Node c]
            (case (.getLocalName c)
              "p"          (if-some [b (p-block c)] [b] [])
              "tbl"        (table-blocks c)
              "sdt"        (walk-blocks (or (first-els-ns c "sdtContent") c))
              "sdtContent" (walk-blocks c)
              (walk-blocks c)))
          (child-elements n)))

;; --- adapter -------------------------------------------------------------------

(defn parse-docx
  "DOCX bytes -> normalized document map. Throws ex-info on any container or
  XML problem."
  [^bytes bytes]
  (let [xml (document-xml bytes)]
    (when (nil? xml)
      (throw (ex-info "not a DOCX: word/document.xml not found"
                      {:error :malformed-document :format :docx
                       :detail "the zip has no word/document.xml entry"})))
    (let [doc (try (parse-xml xml)
                   (catch Exception e
                     (throw (ex-info "DOCX: word/document.xml is not parsable XML"
                                     {:error :malformed-document :format :docx
                                      :detail (.getMessage e)}))))
          body    (or (first-els-ns doc "body") (.getDocumentElement doc))
          blocks  (vec (remove nil? (walk-blocks body)))
          title   (some (fn [b] (when (and (= :heading (:kind b)) (= 1 (:level b)))
                                  (:text b)))
                        blocks)]
      {:title title :blocks blocks})))

(defrecord DocxFormat []
  spi/DocumentFormat
  (extensions [_] #{"docx"})
  (sniff-bytes [_ bytes]
    (when (and (>= (alength bytes) 4)
               (= (aget bytes 0) (byte 0x50))   ;; P
               (= (aget bytes 1) (byte 0x4b))   ;; K
               (= (aget bytes 2) (byte 0x03))
               (= (aget bytes 3) (byte 0x04))
               (str/includes? (spi/decode-latin1 bytes) document-entry))
      :high))
  (parse-bytes [_ bytes _opts] (parse-docx bytes))
  (parse-text [_ _text _opts]
    (throw (ex-info "DOCX cannot be parsed from extracted text: it is a binary container"
                    {:error :unsupported-format :format :docx}))))

(spi/register-format! :docx (->DocxFormat))
