(ns knowledgebase.zetesis-test
  "Zetesis: pure lexical search over a cosmos — indexing, AND-semantics
  multi-term queries, tf-idf ranking, snippets, edge cases."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [knowledgebase.topos :as topos]
            [knowledgebase.cosmos :as c]
            [knowledgebase.zetesis :as z]))

(def topos #(topos/of %))

(def ^:private kosmos
  (let [alpha (topos "alpha")
        beta  (topos "beta")
        gamma (topos "gamma")]
    (-> c/empty-cosmos
        (c/admit alpha {:kind    :payload
                        :payload "The enfilade links documents across the docuverse."
                        :demiourgos {:name "nelson"}})
        (c/admit beta  {:kind    :payload
                        :title   "Enfilade revisited"
                        :payload "An enfilade indexes the docuverse; enfilades are trees."
                        :demiourgos {:name "nelson"}})
        (c/admit gamma {:kind    :payload
                        :payload "Transclusion means the same content knowably in more than one place."
                        :demiourgos {:name "xanadu"}}))))

(deftest tokenization-splits-and-filters
  (is (= ["enfilade" "links" "documents"] (z/tokenize "Enfilade-links Documents!")))
  (is (not (contains? (set (z/tokenize "a b the x")) "a")))          ;; single chars dropped
  (is (= ["42" "times"] (z/tokenize "42 Times")))                    ;; alphanumerics kept
  (is (empty? (z/tokenize "!!! ..."))))

(deftest index-cosmos-builds-inverted-index
  (let [idx (z/index-cosmos kosmos)]
    (is (pos? (:n-docs idx)))
    (is (= #{(topos "alpha") (topos "beta")} (set (keys (get-in idx [:postings "enfilade"])))))
    ;; term frequency is recorded per document
    (is (< (get-in idx [:postings "enfilade" (topos "alpha")])
           (get-in idx [:postings "enfilade" (topos "beta")])))
    (is (nil? (get-in idx [:postings "zzz"])))))

(deftest single-term-query-ranks-by-tf-idf
  (let [hits (z/search kosmos "transclusion")]
    (is (= [(topos "gamma")] (mapv :topos hits)))
    (is (pos? (:score (first hits))))))

(deftest multi-term-query-is-conjunctive
  (testing "all terms must match"
    (is (= [(topos "beta")] (mapv :topos (z/search kosmos "enfilade trees"))))
    (is (empty? (z/search kosmos "enfilade transclusion"))))          ;; AND excludes alpha
  (testing "repeated terms are deduplicated"
    (is (= (z/search kosmos "enfilade enfilade") (z/search kosmos "enfilade")))))

(deftest ranking-prefers-higher-frequency
  ;; both docs match "enfilade", but beta says it twice (and in the title)
  (let [hits (z/search kosmos "enfilade")]
    (is (= 2 (count hits)))
    (is (= (topos "beta") (:topos (first hits))))
    (is (> (:score (first hits)) (:score (second hits))))
    (is (= [(topos "beta") (topos "alpha")] (mapv :topos hits)))))

(deftest results-carry-snippets-and-fields
  (let [hit (first (z/search kosmos "knowably"))]
    (is (string? (:snippet hit)))
    (is (.contains ^String (:snippet hit) "knowably"))
    (is (= :payload (:kind hit)))))

(deftest empty-and-no-match-queries
  (is (empty? (z/search kosmos "")))
  (is (empty? (z/search kosmos "a x")))                              ;; dropped: below min token length
  (is (empty? (z/search kosmos "nonexistenttoken"))))

(deftest limit-truncates-results
  (is (= 1 (count (z/search kosmos "enfilade" {:limit 1}))))
  (is (= 2 (count (z/search kosmos "enfilade" {:limit 10})))))

(deftest search-accepts-a-prebuilt-index
  (let [idx (z/index-cosmos kosmos)]
    (is (= (mapv :topos (z/search kosmos "docuverse"))
           (mapv :topos (z/search idx "docuverse"))))))

(deftest search-on-empty-cosmos
  (is (empty? (z/search c/empty-cosmos "anything"))))

;; --- F4: the ENVELOPE is not content (docs/DOGFOOD.md) ---------------------------
;;
;; The ingest layer serializes a block as `block|<kind>|text=…|level=2` and a
;; source record as `source|format=:markdown|license=…|uri=…`. Indexing the
;; serialization string made every marker a term of every piece of that kind:
;; `ordered` matched a table row whose visible text never says "ordered" (it
;; matched `|ordered=false`), and snippets opened with `block|paragraph|text=`.
;; The indexed text is the piece's HUMAN-VISIBLE text; the envelope is not
;; content. Consumers: the index, its snippets, `kb_lookup {by "text"}`, the
;; metadata-mode hydration and the embedder's input all read this one function.

(def ^:private envelope-kosmos
  (-> c/empty-cosmos
      (c/admit (topos "b1")
               {:kind :block
                :payload "block|paragraph|text=the enfilade links documents|level=2"
                :block {:kind :paragraph :text "the enfilade links documents"}
                :demiourgos {:name "anagnostes"}})
      (c/admit (topos "b2")
               {:kind :block
                :payload "block|table-row|cells=[\"alfa\" \"beta\"]|kind=table-row"
                :block {:kind :table-row :cells ["alfa" "beta"]}
                :demiourgos {:name "anagnostes"}})
      (c/admit (topos "s1")
               {:kind :source
                :payload (str "source|format=:markdown|license=cc-by-sa"
                              "|retrieved-at=2026-01-01T00:00:00Z|uri=docs/x.md")
                :provenance {:format :markdown :license "cc-by-sa"
                             :retrieved-at "2026-01-01T00:00:00Z" :uri "docs/x.md"}
                :demiourgos {:name "anagnostes"}})))

(deftest piece-text-indexes-a-blocks-visible-text-not-its-envelope
  (let [idx (z/index-cosmos envelope-kosmos)]
    (is (= "the enfilade links documents" (get-in idx [:texts (topos "b1")]))
        "the block's own text, never the payload serialization")
    (is (= "alfa beta" (get-in idx [:texts (topos "b2")]))
        "a table row indexes its cells")
    (testing "the envelope's markers are not terms of the piece"
      (is (empty? (z/search idx "block|paragraph")))
      (is (empty? (z/search idx "level")))
      (is (empty? (z/search idx "cells")))
      (is (empty? (z/search idx "paragraph"))))
    (testing "the content IS findable, with a snippet from the visible text"
      (let [hit (first (z/search idx "enfilade"))]
        (is (= (topos "b1") (:topos hit)))
        (is (not (str/includes? (:snippet hit) "block|")) "no envelope in the snippet")
        (is (str/includes? (:snippet hit) "enfilade links documents"))))))

(deftest piece-text-indexes-a-source-records-provenance-not-its-envelope
  (let [idx (z/index-cosmos envelope-kosmos)]
    (is (= "docs/x.md cc-by-sa" (get-in idx [:texts (topos "s1")]))
        "uri + license: what the record SAYS")
    (testing "machine fields and marker keys are not content"
      (is (empty? (z/search idx "markdown")))
      (is (empty? (z/search idx "retrieved")))
      (is (empty? (z/search idx "source"))))
    (is (= [(topos "s1")] (mapv :topos (z/search idx "docs/x.md"))))))

(deftest piece-text-keeps-the-readable-fields-of-other-kinds
  ;; open datatypes: a kind with no envelope rule keeps its string fields, so
  ;; a new datatype is searchable without touching zetesis.
  (let [p {:kind :url :title "Nelson 1965" :payload "https://xanadu.com/elf" :url "https://xanadu.com"}]
    (is (= "Nelson 1965 https://xanadu.com/elf https://xanadu.com" (z/piece-text p)))))

;; --- a record-payload `:message` (map payload) is CONTENT ----------------------
;;
;; row qitem-20261018130532: a note is a `:message` piece whose payload is either
;; a plain STRING (legacy) or a RECORD `{:body … :at …}`. The open default only
;; gathered STRING payloads, so a record-payload note's body was invisible to the
;; inverted index while its machine `:at` field sat in the same map — the one
;; shape a message must NOT trade for the other. Rule 3 reads the body in BOTH
;; shapes and never the record's metadata.

(def ^:private message-kosmos
  (-> c/empty-cosmos
      (c/admit (topos "m1")
               {:kind :message
                :title "twin notes"
                :payload {:body "identical twins in the record"
                          :at "2026-10-18T13:00Z"}
                :demiourgos {:name "ada/scribe"}})
      (c/admit (topos "m2")
               {:kind :message
                :title "legacy note"
                :payload "admitted text here"
                :demiourgos {:name "ada/scribe"}})
      (c/admit (topos "m3")
               {:kind :message
                :title "attachment note"
                :payload {:at "2026-10-18T13:01Z"}
                :demiourgos {:name "ada/scribe"}})))

(deftest a-record-payload-message-indexes-its-body
  (let [idx (z/index-cosmos message-kosmos)]
    (is (str/includes? (get-in idx [:texts (topos "m1")])
                       "identical twins in the record")
        "the map payload's :body is the note's text")
    (testing "the body is findable, and the snippet comes from it"
      (let [hit (first (z/search idx "identical"))]
        (is (= (topos "m1") (:topos hit)))
        (is (str/includes? (:snippet hit) "identical twins in the record"))))
    (testing "the record's machine fields are not content"
      (is (empty? (z/search idx "2026")) "the :at stamp is an event time, not text")
      (is (empty? (z/search idx "body")))
      (is (empty? (z/search idx "at"))))
    (testing "the note's subject stays searchable (it was, and still is)"
      (is (str/includes? (get-in idx [:texts (topos "m1")]) "twin notes"))
      (is (= [(topos "m1")] (mapv :topos (z/search idx "twin")))))))

(deftest a-legacy-string-payload-message-still-indexes-its-body
  ;; the half a naive `(:body (:payload piece))` rule would DELETE from the index
  (let [idx (z/index-cosmos message-kosmos)]
    (is (= "legacy note admitted text here" (get-in idx [:texts (topos "m2")]))
        "string payload IS the body; the subject rides with it")
    (is (= [(topos "m2")] (mapv :topos (z/search idx "admitted"))))))

(deftest a-message-with-no-body-indexes-only-its-subject
  ;; "nil when neither": a record without a body is not an error and must not
  ;; index its keys. A message kind is human content, so the subject remains.
  (is (= "attachment note" (z/piece-text {:kind :message
                                          :title "attachment note"
                                          :payload {:at "2026-10-18T13:01Z"}})))
  (is (= "legacy note" (z/piece-text {:kind :message :title "legacy note"
                                      :payload nil}))))

(deftest a-persisted-index-from-another-text-rule-is-not-trusted
  ;; the POSTINGS are term sets over the text the rule extracted, so an
  ;; envelope-era index must be discarded (rebuild) rather than seeded: its
  ;; markers would resurrect matches the current text no longer contains.
  (let [idx (z/index-cosmos envelope-kosmos)
        p   (z/persistable idx)]
    (is (pos? (long (or (:text-rule p) 0))) "the rule travels with the index")
    (is (false? (contains? p :texts)))
    (is (some? (z/hydrate envelope-kosmos p)) "same rule: hydrated")
    (is (nil? (z/hydrate envelope-kosmos (dissoc p :text-rule)))
        "envelope-era payload (no rule): refused, so the caller rebuilds")
    (is (nil? (z/hydrate envelope-kosmos (assoc p :text-rule -1)))
        "an older/unknown rule: refused")))
