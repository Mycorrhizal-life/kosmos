(ns knowledgebase.anagnosis-test
  "Hermetic tests for the ANAGNOSIS ingestion layer: per-format block
  extraction, sniffing, the document->syntagma mapping and its source record,
  determinism, idempotence, loud structured failures, and the \"new format
  without touching core\" SPI demonstration.

  No external tool is required: the DOCX fixture is built in memory with
  ZipOutputStream (never a committed binary), and the PDF path is tested with
  a synthetic EXTRACTED-TEXT fixture plus the raw-bytes refusal. The one
  `pdftotext`/`ebook-convert` end-to-end run is a manual observation reported
  outside the suite."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [knowledgebase.anagnosis :as an]
            [knowledgebase.anagnosis.spi :as spi]
            [knowledgebase.cosmos :as c]
            [knowledgebase.demiourgia :as dem]
            [knowledgebase.store :as store]
            [knowledgebase.syntagma :as sy])
  (:import (java.io ByteArrayOutputStream)
           (java.nio.charset StandardCharsets)
           (java.util.zip ZipEntry ZipOutputStream)))

(defn- b ^bytes [s] (.getBytes ^String s StandardCharsets/UTF_8))

(defn- blocks-of [r]
  (mapv :block (-> r :result :blocks)))

(defn- texts [blocks kind]
  (mapv :text (filter #(= kind (:kind %)) blocks)))

;; --- adapters: block extraction -------------------------------------------------

(deftest markdown-extracts-the-documented-block-vocabulary
  (let [md (str "# Titolo\n\n"
                "Un paragrafo\ncon soft wrap.\n\n"
                "## Sezione\n\n"
                "- alfa\n1. beta\n\n"
                "> una citazione\n\n"
                "```clj\n(+ 1 2)\n```\n")
        r  (an/ingest c/empty-cosmos {:bytes (b md) :format :markdown :demiourgos "ada"})]
    (is (= :ok (:status r)))
    (is (= "Titolo" (-> r :result :title)))
    (let [bs (blocks-of r)]
      (is (= [:heading :paragraph :heading :list-item :list-item :quote :code]
             (mapv :kind bs)))
      (is (= [1 2] (mapv :level (filter #(= :heading (:kind %)) bs))))
      (is (= "Un paragrafo con soft wrap." (:text (nth bs 1))))
      (is (= [false true] (mapv :ordered? (filter #(= :list-item (:kind %)) bs))))
      (is (= "una citazione" (:text (nth bs 5))))
      (is (= {:kind :code :text "(+ 1 2)" :lang "clj"} (nth bs 6))))))

(deftest markdown-wrapped-list-items-are-one-block
  ;; F3 (docs/DOGFOOD.md): a list item's continuation lines belong to the ITEM,
  ;; not to a following paragraph. Before this fix AGENTS.md's TDD bullet was
  ;; TWO pieces (participation #114 `:list-item` + #115 `:paragraph`), so a
  ;; multi-term AND query spanning the wrap matched NOTHING.
  (let [md (str "- Before writing implementation code — features, bugfixes,\n"
                "  refactors → **`test-driven-development`** and its Iron Law:\n"
                "  no production code without a failing test first.\n"
                "\n"
                "1. primo\n"
                "   continuazione del primo\n"
                "2. secondo\n"
                "\n"
                "- lazy item\n"
                "continues at column zero\n")
        r  (an/ingest c/empty-cosmos {:bytes (b md) :format :markdown
                                      :demiourgos "ada" :title "T"})]
    (is (= :ok (:status r)))
    (let [bs (blocks-of r)]
      (is (= [:list-item :list-item :list-item :list-item] (mapv :kind bs))
          "a wrapped item is ONE :list-item — never item + paragraph")
      (is (= (str "Before writing implementation code — features, bugfixes, "
                  "refactors → **`test-driven-development`** and its Iron Law: "
                  "no production code without a failing test first.")
             (:text (nth bs 0))))
      (is (= "primo continuazione del primo" (:text (nth bs 1))))
      (is (= "secondo" (:text (nth bs 2))) "the next item starts a new block")
      (is (= "lazy item continues at column zero" (:text (nth bs 3)))
          "a column-0 continuation is the item's too (CommonMark lazy continuation)")
      (is (= [false true true false] (mapv :ordered? bs))))))

(deftest text-splits-paragraphs-on-blank-lines
  (let [r (an/ingest c/empty-cosmos {:bytes (b "Primo paragrafo.\n\nSecondo\nparagrafo.")
                                     :hint "doc.txt" :title "T"})]
    (is (= :ok (:status r)))
    (is (= ["Primo paragrafo." "Secondo paragrafo."]
           (texts (blocks-of r) :paragraph)))))

(deftest html-uses-jsoup-and-recovers-malformed-markup
  ;; unclosed <p>, an implicit <li> list, an entity and a numeric entity
  (let [html (str "<title>Il &amp; Titolo</title>"
                  "<h1>Capo</h1>"
                  "<p>Testo <b>grasso</b> &amp; entit&#224;"
                  "<p>secondo paragrafo"
                  "<ul><li>alfa</li><li>beta</li></ul>"
                  "<pre>def f():\n    return 1</pre>"
                  "<blockquote>citazione</blockquote>"
                  "<table><tr><td>a</td><th>b</th></tr></table>"
                  "<script>bad()</script>")
        r    (an/ingest c/empty-cosmos {:bytes (b html) :hint "x.html" :demiourgos "ada"})]
    (is (= :ok (:status r)))
    (is (= "Il & Titolo" (-> r :result :title)))
    (let [bs (blocks-of r)]
      (is (= ["Capo"] (texts bs :heading)))
      (is (= [1] (mapv :level (filter #(= :heading (:kind %)) bs))))
      (is (some #{"Testo grasso & entità"} (texts bs :paragraph))
          "entities decoded, inline tags flattened")
      (is (some #(str/starts-with? % "secondo paragrafo") (texts bs :paragraph))
          "malformed/unclosed <p> recovered")
      (is (= ["alfa" "beta"] (texts bs :list-item)))
      (is (some #(str/includes? % "def f():") (texts bs :code)))
      (is (= ["citazione"] (texts bs :quote)))
      (is (= [["a" "b"]] (mapv :cells (filter #(= :table-row (:kind %)) bs))))
      (is (not-any? #(str/includes? (str (:text %)) "bad()") bs)
          "script content dropped"))))

(def ^:private docx-xml
  (str "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
       "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">"
       "<w:body>"
       "<w:p><w:pPr><w:pStyle w:val=\"Title\"/></w:pPr><w:r><w:t>Relazione</w:t></w:r></w:p>"
       "<w:p><w:r><w:t xml:space=\"preserve\">Primo </w:t></w:r><w:r><w:t>paragrafo</w:t></w:r></w:p>"
       "<w:p><w:pPr><w:pStyle w:val=\"Heading2\"/></w:pPr><w:r><w:t>Sezione</w:t></w:r></w:p>"
       "<w:p><w:pPr><w:numPr><w:ilvl w:val=\"0\"/></w:numPr></w:pPr><w:r><w:t>Punto elenco</w:t></w:r></w:p>"
       "<w:p><w:r><w:t>riga1</w:t></w:r><w:r><w:br/></w:r><w:r><w:t>riga2</w:t></w:r></w:p>"
       "<w:tbl><w:tr><w:tc><w:p><w:r><w:t>cella A</w:t></w:r></w:p></w:tc>"
       "<w:tc><w:p><w:r><w:t>cella B</w:t></w:r></w:p></w:tc></w:tr></w:tbl>"
       "</w:body></w:document>"))

(defn- docx-bytes
  "A minimal DOCX built in memory: the zip container with one
  word/document.xml entry. Never a committed binary blob."
  ^bytes [^String xml]
  (let [baos (ByteArrayOutputStream.)]
    (with-open [z (ZipOutputStream. baos)]
      (.putNextEntry z (ZipEntry. "word/document.xml"))
      (.write z (b xml))
      (.closeEntry z))
    (.toByteArray baos)))

(deftest docx-reads-wordprocessingml-namespace-aware
  (let [r (an/ingest c/empty-cosmos {:bytes (docx-bytes docx-xml) :hint "x.docx" :demiourgos "ada"})]
    (is (= :ok (:status r)))
    (is (= "Relazione" (-> r :result :title)))
    (let [bs (blocks-of r)]
      (is (= [:heading :paragraph :heading :list-item :paragraph :table-row]
             (mapv :kind bs)))
      (is (= [1 2] (mapv :level (filter #(= :heading (:kind %)) bs))))
      (is (= "Primo paragrafo" (:text (nth bs 1))))
      (is (= "Punto elenco" (:text (nth bs 3))))
      (is (= "riga1\nriga2" (:text (nth bs 4))) "w:br becomes a newline")
      (is (= ["cella A" "cella B"] (:cells (nth bs 5)))))))

;; --- PDF: typed refusal + pure extracted-text normalisation ---------------------

(def ^:private pdf-text
  (str "Running Header\n\n"
       "Alpha para one\nsoft-\ncontinued here.\n"
       "\fRunning Header\n\n"
       "Beta page text.\n"
       "\fRunning Header\n\n"
       "Gamma page text."))

(deftest pdf-raw-bytes-are-a-typed-refusal
  (let [r (an/read-document {:bytes (b "%PDF-1.7\n%âãÏÓ trash") :hint "x.pdf"})]
    (is (= :error (:status r)))
    (is (= :pdf (-> r :cause :unsupported-format)))
    (is (= :external-extractor (-> r :cause :requires)))
    (is (seq (-> r :cause :tools)))
    (is (str/includes? (str/join " " (-> r :cause :tools)) "pdftotext"))))

(deftest pdf-normalises-extracted-text
  (let [r (an/ingest c/empty-cosmos {:text pdf-text :format :pdf :title "PDF Doc"
                                     :uri "x.pdf" :license "CC-BY-SA-4.0"
                                     :extractor {:tool "pdftotext" :version "24.02.0"}})]
    (is (= :ok (:status r)))
    (let [doc (-> r :result :document)
          bs  (:blocks doc)]
      (is (= 3 (:pages doc)))
      (is (= 1 (:dropped-repeated-lines doc)) "running header dropped on every page")
      (is (= [:paragraph :page-break :paragraph :page-break :paragraph]
             (mapv :kind bs)))
      (is (= [2 3] (mapv :page (filter #(= :page-break (:kind %)) bs))))
      (is (= "Alpha para one softcontinued here." (:text (nth bs 0)))
          "soft wraps joined; hyphenated break re-joined")
      (is (not-any? #(= "Running Header" (:text %)) bs)))
    ;; provenance records the container format AND the extractor identity
    (is (= {:format :pdf :uri "x.pdf" :license "CC-BY-SA-4.0"
            :extractor {:tool "pdftotext" :version "24.02.0"}}
           (-> r :result :source :metadata)))
    (is (= (:kosmos r) (store/verify-cosmos! (:kosmos r))))))

;; --- sniffing -------------------------------------------------------------------

(deftest detection-uses-explicit-hint-then-magic
  (is (= {:format :markdown :how :extension}
         (spi/detect-format (b "hello") {:hint "notes.md"})))
  (is (= {:format :text :how :extension}
         (spi/detect-format (b "hello") {:hint "notes.txt"})))
  (is (= :explicit (:how (spi/detect-format (b "hello") {:format :markdown}))))
  (is (= :html (:format (spi/detect-format (b "<!DOCTYPE html><p>x") {}))))
  (is (= :html (:format (spi/detect-format (b "<HTML><body>y") {}))))
  (is (= :pdf (:format (spi/detect-format (b "%PDF-1.4 xx") {}))))
  (is (= :docx (:format (spi/detect-format (docx-bytes docx-xml) {})))
      "zip magic + word/document.xml entry names DOCX")
  (is (= :text (:format (spi/detect-format (b "just prose, no hint") {})))
      "weakly text-like bytes fall through to text")
  (is (nil? (spi/detect-format (byte-array [(byte 0) (byte 1) (byte -1)]) {:hint "x.bin"}))
      "binary with no signature is undetected"))

;; --- document -> syntagma + source record ---------------------------------------

(deftest ingest-maps-blocks-to-pieces-and-composes-a-syntagma
  (let [r (an/ingest c/empty-cosmos {:bytes (b "# Doc\n\nPara uno.")
                                     :format :markdown
                                     :uri "doc.md" :license "CC0" :retrieved-at "2026-10-05"
                                     :demiourgos "ada"})
        k (-> r :kosmos)]
    (is (= :ok (:status r)))
    (is (= (sy/syntagma-topos "Doc" {:name "ada"}) (-> r :result :document-topos)))
    (is (= (mapv :topos (-> r :result :blocks))
           (sy/sequence-of k (-> r :result :document-topos)))
        "the document's sequence IS the block topoi")
    (is (every? #(= :block (:kind (:piece %))) (-> r :result :blocks)))
    (is (= :source (:kind (-> r :result :source :piece))))
    (let [stable (-> r :result :document-topos)
          st     (-> r :result :source :topos)]
      (is (contains? (c/links-from k stable) st)
          "forward link reaches the source record")
      (is (contains? (c/backlinks-of k stable) st)
          "backlink makes the record visible FROM the document")
      (is (some? (c/hyle-at k st)) "the record is admitted"))
    (is (= k (store/verify-cosmos! k))
        "an ingested cosmos boots")))

;; --- determinism + idempotence --------------------------------------------------

(deftest same-bytes-produce-the-same-topoi
  (let [opts {:bytes (b "# Doc\n\nPara uno.\n\n- a\n- b") :format :markdown :demiourgos "ada"}
        r1   (an/ingest c/empty-cosmos opts)
        r2   (an/ingest c/empty-cosmos opts)]
    (is (= (-> r1 :result :document-topos) (-> r2 :result :document-topos)))
    (is (= (mapv :topos (-> r1 :result :blocks))
           (mapv :topos (-> r2 :result :blocks))))
    (is (= (:document (:result r1)) (:document (:result r2))))))

(deftest re-ingesting-the-same-document-is-idempotent
  (let [opts {:bytes (b "# Doc\n\nPara uno.") :format :markdown :uri "doc.md" :demiourgos "ada"}
        r1   (an/ingest c/empty-cosmos opts)
        r2   (an/ingest (-> r1 :kosmos) opts)]
    (is (= :ok (:status r2)))
    (is (true? (-> r2 :result :idempotent)) "second call reports idempotence")
    (is (false? (-> r2 :result :edition?)))
    (is (= (-> r1 :kosmos) (-> r2 :kosmos)) "no new arrangement minted")
    (is (= (count (c/all-hyle (:kosmos r1))) (count (c/all-hyle (:kosmos r2))))
        "no duplicate pieces")
    (is (= (-> r2 :kosmos) (store/verify-cosmos! (-> r2 :kosmos))))))

(deftest a-changed-document-is-refused-never-silently-overwritten
  (let [r1 (an/ingest c/empty-cosmos {:bytes (b "# Stesso\n\nprima versione")
                                      :format :markdown :demiourgos "ada"})
        k1 (-> r1 :kosmos)
        r2 (an/ingest k1 {:bytes (b "# Stesso\n\nseconda versione")
                          :format :markdown :demiourgos "ada"})]
    (is (= :error (:status r2)))
    (is (contains? (:cause r2) :collision))
    (is (= k1 (-> r1 :kosmos)) "the origin cosmos value is untouched")))

(deftest ingest-refuses-to-mint-an-unbootable-edition
  (let [r1 (an/ingest c/empty-cosmos {:bytes (b "# Stesso\n\nprima") :format :markdown})
        r2 (an/ingest (-> r1 :kosmos) {:bytes (b "# Stesso\n\ndopo") :format :markdown
                                       :edition-of (-> r1 :result :document-topos)})]
    (is (= :error (:status r2)))
    (is (contains? (:cause r2) :edition-of-not-supported-by-ingest))))

;; --- loud structured failures ---------------------------------------------------

(deftest malformed-and-unsupported-inputs-fail-loudly
  (testing "empty bytes"
    (is (= {:empty-input true} (-> (an/read-document {:bytes (byte-array 0)}) :cause))))
  (testing "blank bytes parse to no blocks (never a silent empty ingest)"
    (is (= {:no-blocks {:format :markdown}}
           (-> (an/read-document {:bytes (b "   \n\n") :hint "a.md"}) :cause))))
  (testing "blank pre-extracted text is empty input"
    (is (= {:empty-input true}
           (-> (an/read-document {:text "   " :format :text}) :cause))))
  (testing "malformed docx container"
    (let [r (an/read-document {:bytes (byte-array (map byte [0x50 0x4b 0x03 0x04 9 9 9]))
                               :hint "broken.docx"})]
      (is (= :error (:status r)))
      (is (contains? (:cause r) :malformed-document))
      (is (= :docx (-> r :cause :malformed-document :format)))))
  (testing "explicit unregistered format is refused, not sniffed around"
    (let [r (an/read-document {:bytes (b "# Doc") :format :nosuch :hint "a.md"})]
      (is (= :error (:status r)))
      (is (= :nosuch (-> r :cause :unsupported-format)))))
  (testing "unsupported binary"
    (let [r (an/read-document {:bytes (byte-array [(byte 0) (byte 7) (byte -1)])
                               :hint "x.bin"})]
      (is (= :error (:status r)))
      (is (contains? (:cause r) :unsupported-format))))
  (testing "a document with no title is refused"
    (let [r (an/ingest c/empty-cosmos {:bytes (b "solo testo senza titolo") :hint "a.txt"})]
      (is (= :error (:status r)))
      (is (contains? (:cause r) :missing-title))))
  (testing "missing input"
    (is (contains? (-> (an/read-document {}) :cause) :missing-input))))

;; --- the SPI: a new format, no core edits ---------------------------------------

(defn- upper-doc [text]
  (let [body (str/replace-first (str text) #"^UPPER:" "")]
    {:title nil
     :blocks (->> (str/split body #"\n\s*\n")
                  (map str/trim)
                  (remove str/blank?)
                  (mapv (fn [t] {:kind :paragraph :text (str/upper-case t)})))}))

(defrecord UpperFormat []
  spi/DocumentFormat
  (extensions [_] #{"upper"})
  (sniff-bytes [_ bytes]
    (when (and (>= (alength bytes) 6)
               (= "UPPER:" (String. bytes 0 6 StandardCharsets/ISO_8859_1)))
      :high))
  (parse-bytes [_ bytes _opts] (upper-doc (spi/decode-utf8 bytes)))
  (parse-text [_ text _opts] (upper-doc text)))

(deftest a-new-format-is-a-namespace-plus-one-registration
  (spi/register-format! :upper (->UpperFormat))
  (try
    (is (= {:format :upper :how :magic :confidence :high}
           (spi/detect-format (b "UPPER:ciao") {})))
    (let [r (an/ingest c/empty-cosmos {:bytes (b "UPPER:ciao\n\nmondo") :title "Finto"
                                       :demiourgos "ada"})]
      (is (= :ok (:status r)))
      (is (= ["CIAO" "MONDO"] (texts (blocks-of r) :paragraph)))
      (is (= (:kosmos r) (store/verify-cosmos! (:kosmos r)))))
    (finally (spi/unregister-format! :upper)))
  (is (nil? (spi/adapter-for :upper)) "unregistered again"))
