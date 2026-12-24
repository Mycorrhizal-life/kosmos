(ns knowledgebase.anagnosis.pdf-contract-test
  "The two PDF-specific judgements the format must make, as PURE functions:

  1. THE YIELD GATE — below ~1 KB of text per MB of PDF the document is flagged `needs-ocr` instead of
     being embedded. This is the ledger's original sin reproduced: a slide deck whose 6 KB of titles
     became 6 KB of 'content' in the corpus, indistinguishable from a real document.
  2. THE PAGE-MAP CHECK — the `<!-- page: N -->` markers must equal pdfinfo's page count. NOT because a
     count is nice to have, but because the earlier part-index labelling shifted every label after a page
     with no content, so a marker set that is SHORT is a set of wrong citations. The check refuses loudly
     rather than returning a plausible map."
  (:require [clojure.test :refer [deftest is testing]]
            [clojure.string :as str]
            [knowledgebase.anagnosis.formats.pdf :as pdf]))

(defn- md
  "Markdown with n page markers, a little body text on each page."
  [n]
  (str/join "" (for [i (range 1 (inc n))]
                 (str "<!-- page: " i " -->\np" i " body text\n"))))

(deftest yield-gate-flags-a-slide-deck-as-needs-ocr
  (testing "6 KB of titles in a 50 MB deck is the ledger's original sin -> needs-ocr"
    (let [v (pdf/yield-verdict {:pdf-bytes (* 50 1024 1024) :text (apply str (repeat 6000 "x"))})]
      (is (= :needs-ocr (:verdict v)) "below 1 KB per MB must flag, never embed")
      (is (< (:text-bytes-per-mb v) 1024) "the ratio is reported, so a reader can see why")))
  (testing "a text-rich PDF passes"
    (let [v (pdf/yield-verdict {:pdf-bytes (* 2 1024 1024) :text (apply str (repeat 40000 "x"))})]
      (is (= :ok (:verdict v)) "40 KB from 2 MB is 20 KB/MB")
      (is (>= (:text-bytes-per-mb v) 1024))))
  (testing "the threshold is stated in the result, not implied"
    (is (= 1024 (:floor-bytes-per-mb (pdf/yield-verdict {:pdf-bytes 1024 :text "abc"}))))))

(deftest page-map-passes-when-markers-equal-the-real-page-count
  (let [r (pdf/page-map-check (md 3) 3)]
    (is (= :ok (:verdict r)))
    (is (= 3 (:markers r)))
    (is (= 3 (:pages r)))))

(deftest page-map-refuses-a-short-marker-set-loudly
  ;; the 1579551324164 shape: 244 markers against 262 real pages, because 18 pages had no content to
  ;; mark and the labels were part indices. A SHORT set is not a cosmetic gap - every citation after the
  ;; first gap points at the wrong page.
  (let [e (try (pdf/page-map-check (md 244) 262) nil (catch clojure.lang.ExceptionInfo ex ex))]
    (is (some? e) "must throw, not return a map")
    (is (= :page-map-mismatch (:error (ex-data e))))
    (is (= 244 (:markers (ex-data e))))
    (is (= 262 (:pages (ex-data e))))
    (is (str/includes? (ex-message e) "262") "the message names the real count")))

(deftest page-map-refuses-an-over-long-marker-set-too
  (let [e (try (pdf/page-map-check (md 5) 4) nil (catch clojure.lang.ExceptionInfo ex ex))]
    (is (some? e) "more markers than pages is equally impossible")
    (is (= :page-map-mismatch (:error (ex-data e))))))

(deftest page-markers-reads-the-numbers-in-order
  (is (= [1 2 3] (pdf/page-markers (md 3))))
  (is (= [] (pdf/page-markers "no markers here"))))

(deftest a-document-with-no-markers-is-a-mismatch-not-an-empty-pass
  ;; absence and agreement must not share a rendering: 0 markers against 0 pages is a real answer only
  ;; when the PDF really has no pages, which a caller cannot mean here.
  (let [e (try (pdf/page-map-check "no markers" 0) nil (catch clojure.lang.ExceptionInfo ex ex))]
    (is (some? e) "0 markers vs 0 pages from an unparsed document is refused")
    (is (= :page-map-mismatch (:error (ex-data e))))))
