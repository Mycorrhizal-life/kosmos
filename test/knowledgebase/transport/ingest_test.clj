(ns knowledgebase.transport.ingest-test
  "Deterministic ingest contract: EPUB container parsing, same bytes -> same
  topoi, generator stamps, dry-run zero diff, and a one-page PDF edit moving
  only that page's chunk topoi. PDF assertions skip when poppler is absent."
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [knowledgebase.anagnosis :as an]
            [knowledgebase.cosmos :as c]
            [knowledgebase.demiourgia :as dem]
            [knowledgebase.store :as store]
           [knowledgebase.syntagma :as sy]
           [knowledgebase.transport.cosmoscli :as cli]
           [knowledgebase.transport.ingest :as ing])
  (:import (java.io ByteArrayOutputStream File)
           (java.nio.charset StandardCharsets)
           (java.nio.file Files)
           (java.nio.file.attribute FileAttribute)
           (java.util.zip ZipEntry ZipOutputStream)))

(defn- b [^String s] (.getBytes s StandardCharsets/UTF_8))

(defn- temp-dir []
  (Files/createTempDirectory "kb-ingest-test"
                             (make-array FileAttribute 0)))

(defn- temp-file [dir name content]
  (let [f (io/file (.toFile ^java.nio.file.Path dir) name)]
    (spit f content)
    f))

(defn- which [tool]
  (some (fn [d] (let [f (io/file d tool)] (when (.canExecute f) (.getPath f))))
        (str/split (or (System/getenv "PATH") "") (re-pattern File/pathSeparator))))

;; --- a minimal EPUB built in memory (never a committed binary) -----------------

(defn- epub-bytes*
  "Minimal EPUB bytes; c1-href/c1-entry let a test exercise a percent-encoded
  href or a spine entry missing from the archive."
  [c1-href c1-entry]
  (let [baos (ByteArrayOutputStream.)
        put (fn [^ZipOutputStream z name content]
              (.putNextEntry z (ZipEntry. name))
              (.write z (b content))
              (.closeEntry z))]
    (with-open [z (ZipOutputStream. baos)]
      (put z "mimetype" "application/epub+zip")
      (put z "META-INF/container.xml"
           (str "<?xml version=\"1.0\"?><container xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\">"
                "<rootfiles><rootfile full-path=\"OEBPS/content.opf\" "
                "media-type=\"application/oebps-package+xml\"/></rootfiles></container>"))
      (put z "OEBPS/content.opf"
           (str "<?xml version=\"1.0\"?><package xmlns=\"http://www.idpf.org/2007/opf\">"
                "<metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\">"
                "<dc:title>EPUB Fixture</dc:title></metadata>"
                "<manifest><item id=\"c1\" href=\"" c1-href "\" media-type=\"application/xhtml+xml\"/>"
                "<item id=\"c2\" href=\"ch2.xhtml\" media-type=\"application/xhtml+xml\"/></manifest>"
                "<spine><itemref idref=\"c1\"/><itemref idref=\"c2\"/></spine></package>"))
      (when c1-entry
        (put z c1-entry "<html><body><h1>One</h1><p>first chapter</p></body></html>"))
      (put z "OEBPS/ch2.xhtml" "<html><body><h1>Two</h1><p>second chapter</p></body></html>"))
    (.toByteArray baos)))

(defn- epub-bytes []
  (epub-bytes* "ch1.xhtml" "OEBPS/ch1.xhtml"))

(deftest epub-parses-opf-spine-in-order
  (let [r (an/read-document {:bytes (epub-bytes) :format :epub})]
    (is (= :ok (:status r)))
    (is (= "EPUB Fixture" (get-in r [:document :title])))
    (is (= ["first chapter" "second chapter"]
           (mapv :text (filter #(= :paragraph (:kind %)) (get-in r [:document :blocks]))))
        "spine order is authoritative, not directory order")))

(deftest epub-percent-encoded-href-decodes-utf8-and-missing-spine-refuses
  (testing "caf%C3%A9.xhtml resolves to OEBPS/café.xhtml"
    (let [r (an/read-document {:bytes (epub-bytes* "caf%C3%A9.xhtml" "OEBPS/café.xhtml")
                               :format :epub})]
      (is (= :ok (:status r)))
      (is (= ["first chapter" "second chapter"]
             (mapv :text (filter #(= :paragraph (:kind %)) (get-in r [:document :blocks]))))
          "no chapter is silently dropped")))
  (testing "a spine entry missing from the archive is a typed error"
    (let [r (an/read-document {:bytes (epub-bytes* "missing.xhtml" nil)
                               :format :epub})]
      (is (= :error (:status r)))
      (is (contains? (:cause r) :malformed-document))
      (is (str/includes? (str (get-in r [:cause :malformed-document :detail]))
                         "OEBPS/missing.xhtml")))))

;; --- a minimal 2-page PDF fixture (plain text, valid xref) ----------------------

(defn- minimal-pdf [pages]
  (let [n (count pages)
        kids (str/join " " (for [i (range n)] (str (+ 3 i) " 0 R")))
        font-idx (+ 3 n)
        contents-start (+ 4 n)
        objs (concat
              [(str "<< /Type /Catalog /Pages 2 0 R >>")
               (str "<< /Type /Pages /Kids [" kids "] /Count " n " >>")]
              (for [i (range n)]
                (str "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 300 200] "
                     "/Resources << /Font << /F1 " font-idx " 0 R >> >> "
                     "/Contents " (+ contents-start i) " 0 R >>"))
              ["<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>"]
              (for [text pages]
                (let [stream (str "BT /F1 12 Tf 20 100 Td (" text ") Tj ET")]
                  (str "<< /Length " (count (.getBytes stream StandardCharsets/UTF_8))
                       " >>\nstream\n" stream "\nendstream"))))
        out (atom ["%PDF-1.4"])
        offsets (atom [])
        off-at (fn [] (inc (count (.getBytes ^String (str/join "\n" @out) StandardCharsets/UTF_8))))
        _ (doseq [[i o] (map-indexed vector objs)]
            (swap! offsets conj (off-at))
            (swap! out conj (str (inc i) " 0 obj\n" o "\nendobj")))
        xref (off-at)]
    (str/join "\n" (concat @out
                           [(str "xref\n0 " (inc (count objs)) "\n0000000000 65535 f ")
                            (str/join "" (for [off @offsets] (format "%010d 00000 n \n" off)))
                            (str "trailer\n<< /Size " (inc (count objs)) " /Root 1 0 R >>")
                            (str "startxref\n" xref "\n%%EOF\n")]))))

;; --- same bytes = same topoi, generator stamp, dry-run zero diff ---------------

(deftest same-bytes-same-topoi-and-dry-run-zero-diff
  (let [dir (temp-dir)
        f   (temp-file dir "note.md" "# A Note\n\nFirst paragraph.\n\nSecond paragraph.\n")
        r1  (ing/ingest-file c/empty-cosmos f :markdown {:demiourgos "test/agent"})
        r2  (ing/ingest-file (:kosmos r1) f :markdown {:demiourgos "test/agent"})
        dry (ing/ingest-file (:kosmos r1) f :markdown {:dry-run? true :demiourgos "test/agent"})]
    (try
      (is (= :ok (:status r1)))
      (is (= :ok (:status r2)))
      (is (= (-> r1 :result :document-topos) (-> r2 :result :document-topos)))
      (is (= (mapv :topos (-> r1 :result :blocks))
             (mapv :topos (-> r2 :result :blocks))))
      (is (true? (-> r2 :result :idempotent)))
      (is (= (:kosmos r1) (store/verify-cosmos! (:kosmos r1))))
      (testing "every derived piece carries the generator stamp"
        (let [gen (:generator r1)
              block (first (-> r1 :result :blocks))
              syntagma (get-in (:kosmos r1) [:hyle (-> r1 :result :document-topos)])]
          (doseq [k [:tool :tool-version :args-hash :source-sha256 :normalized-sha256]]
            (is (contains? gen k) (str "generator missing " k))
            (is (contains? (:provenance (:piece block)) k)
                (str "block provenance missing " k))
            (is (contains? (:provenance syntagma) k)
                (str "syntagma provenance missing " k))
            (is (contains? (-> r1 :result :source :metadata) k)
                (str "source metadata missing " k)))))
      (testing "dry-run re-ingest writes nothing and reports zero changes"
        (is (true? (-> dry :result :dry-run)))
        (is (false? (-> dry :result :changes?)))
        (is (not (contains? dry :kosmos)))
        (is (every? #(= :unchanged (:status %)) (-> dry :result :pages))))
      (finally
        (some-> f .delete)
        (some-> (.toFile ^java.nio.file.Path dir) .delete)))))

;; --- touch one PDF page: only that page's topoi move ---------------------------

(deftest touching-one-pdf-page-changes-only-that-pages-topoi
  (if-not (and (which "pdftotext") (which "pdfinfo"))
    (println "ingest PDF page-diff test SKIPPED: poppler-utils absent")
    (let [dir (temp-dir)
          f   (temp-file dir "two.pdf" (minimal-pdf ["PAGE ONE ALPHA" "PAGE TWO BETA"]))
          r1  (ing/ingest-file c/empty-cosmos f :pdf {:timeout-s 30 :demiourgos "test/agent"})]
      (try
        (is (= :ok (:status r1)) (pr-str (:cause r1)))
        (spit f (minimal-pdf ["PAGE ONE ALPHA" "PAGE TWO CHANGED"]))
        (let [dry (ing/ingest-file (:kosmos r1) f :pdf {:dry-run? true :timeout-s 30
                                                         :demiourgos "test/agent"})
              pages (-> dry :result :pages)]
          (is (= :ok (:status dry)))
          (is (true? (-> dry :result :changes?)))
          (is (not (contains? dry :kosmos)) "dry-run writes nothing")
          (is (= :unchanged (:status (first pages)))
              "page 1 is byte-identical")
          (is (empty? (:added (first pages))))
          (is (empty? (:removed (first pages))))
          (is (= :changed (:status (second pages)))
              "page 2's text moved")
          (is (seq (:added (second pages))))
          (is (seq (:removed (second pages))))
          (is (= 2 (count pages))))
        (finally
          (some-> f .delete)
          (some-> (.toFile ^java.nio.file.Path dir) .delete))))))

(deftest empty-pdf-is-refused-needs-ocr-not-silent
  (if-not (and (which "pdftotext") (which "pdfinfo"))
    (println "ingest empty-PDF gate test SKIPPED: poppler-utils absent")
    (let [dir (temp-dir)
          f   (temp-file dir "empty.pdf" (minimal-pdf ["" "" "" "" ""]))]
      (try
        (let [r (ing/ingest-file c/empty-cosmos f :pdf {:timeout-s 30 :demiourgos "test/agent"})]
          (is (= :error (:status r)))
          (is (contains? (:cause r) :needs-ocr))
          (is (= 5 (get-in r [:cause :needs-ocr :pages])))
          (is (= 0 (get-in r [:cause :needs-ocr :words]))))
        (finally
          (some-> f .delete)
          (some-> (.toFile ^java.nio.file.Path dir) .delete))))))

(deftest list-files-filters-and-skips-hidden
  (let [dir (temp-dir)
        d (.toFile ^java.nio.file.Path dir)]
    (try
      (spit (io/file d "a.pdf") "x")
      (spit (io/file d "a.pdf.txt") "x")
      (spit (io/file d "b.md") "x")
      (spit (io/file d ".hidden.pdf") "x")
      (let [files (ing/list-files d "*.pdf")]
        (is (= ["a.pdf"] (mapv #(.getName ^File %) files))
            "glob is anchored: a.pdf.txt must not match *.pdf"))
      (is (= ["a.pdf" "a.pdf.txt" "b.md"] (mapv #(.getName ^File %) (ing/list-files d nil))))
      (finally
        (doseq [f (file-seq d)] (.delete ^File f))))))

(deftest cli-ingest-without-author-is-usage-exit-2
  (let [dir (temp-dir)
        f   (temp-file dir "a.html" "<title>A</title><p>body</p>")
        store (io/file (.toFile ^java.nio.file.Path dir) "cosmos.edn")
        r (cli/run ["ingest" "--cosmos" (.getPath store) "html" (.getPath f) "--json"]
                   {:env {"KOSMOS_REGISTRY" "off"}})]
    (try
      (is (= 2 (:exit r)))
      (is (str/includes? (:err r) "missing-author"))
      (finally
        (some-> f .delete)
        (some-> store .delete)
        (some-> (.toFile ^java.nio.file.Path dir) .delete)))))

(deftest ingest-requires-an-explicit-operator-agent-author
  (let [dir (temp-dir)
        f   (temp-file dir "a.md" "# A\n\nBody.\n")]
    (try
      (let [missing (ing/ingest-file c/empty-cosmos f :markdown {})
            bad     (ing/ingest-file c/empty-cosmos f :markdown {:demiourgos "cosmos-ingest"})]
        (is (= :error (:status missing)))
        (is (contains? (:cause missing) :missing-author))
        (is (= :error (:status bad)))
        (is (contains? (:cause bad) :bad-author)))
      (finally
        (some-> f .delete)
        (some-> (.toFile ^java.nio.file.Path dir) .delete)))))

(deftest code-block-normalization-preserves-blank-runs
  (let [dir (temp-dir)
        f   (temp-file dir "code.md"
                       (str "# Code\n\n```\nline one\n\n\n\nline four\n```\n"))
        r   (ing/ingest-file c/empty-cosmos f :markdown {:demiourgos "test/agent"})
        code (first (filter #(= :code (:kind %)) (map :block (-> r :result :blocks))))]
    (try
      (is (= :ok (:status r)))
      (is (str/includes? (:text code) "line one\n\n\n\nline four")
          "steps 1-4 only; step-5 blank-run collapse must not touch :code")
      (finally
        (some-> f .delete)
        (some-> (.toFile ^java.nio.file.Path dir) .delete)))))

(deftest pdf-empty-last-page-keeps-page-map-and-thin-gate-sees-it
  (if-not (and (which "pdftotext") (which "pdfinfo"))
    (println "ingest empty-last-page test SKIPPED: poppler-utils absent")
    (do
    (let [dir (temp-dir)
          f   (temp-file dir "last-empty.pdf" (minimal-pdf ["PAGE ONE ALPHA" ""]))]
      (try
        (let [r (ing/ingest-file c/empty-cosmos f :pdf {:timeout-s 30 :demiourgos "test/agent"})]
          (is (= :ok (:status r)) (pr-str (:cause r)))
          (is (= 2 (count (-> r :result :blocks)))
              "page 1 paragraph + page 2 page-break"))
        (finally
          (some-> f .delete)
          (some-> (.toFile ^java.nio.file.Path dir) .delete))))
    (let [dir (temp-dir)
          f   (temp-file dir "five-with-empty-last.pdf"
                         (minimal-pdf ["PAGE ONE" "" "" "" ""]))]
      (try
        (let [r (ing/ingest-file c/empty-cosmos f :pdf {:timeout-s 30 :demiourgos "test/agent"})]
          (is (= :error (:status r)))
          (is (contains? (:cause r) :needs-ocr))
          (is (= 5 (get-in r [:cause :needs-ocr :pages]))))
        (finally
          (some-> f .delete)
          (some-> (.toFile ^java.nio.file.Path dir) .delete)))))))
