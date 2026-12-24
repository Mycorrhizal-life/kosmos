(ns knowledgebase.inclusion-test
  "The INCLUSION relation (docs/research/inclusion-design.md): given a topos,
  which arrangements hold it in their `:sequence`. The memo left it derived and
  deferred; the dogfood loop's ask made the O(n) scan unacceptable per its §7
  trigger, so §6's prescribed shape is built here — derived, identity-keyed,
  never inside a digest.

  kb_cite is used as the ORACLE: its `:position`/`:origin` rows are the same
  fact, computed per document. Any divergence between this index and that
  manifest is a bug in the index."
  (:require [clojure.test :refer [deftest is testing]]
            [knowledgebase.cosmos :as c]
            [knowledgebase.demiourgia :as dem]
            [knowledgebase.facade :as f]
            [knowledgebase.inclusion :as inc]
            [knowledgebase.syntagma :as sy]
            [knowledgebase.topos :as topos]))

(def ^:private t #(topos/of %))

(defn- run!
  "Runs a validated write, asserting it succeeded; returns the WHOLE demiourgia
  result — {:status :ok :result {…} :kosmos cosmos'} — because the fixture needs
  both the new cosmos and the arrangement's addresses."
  [r]
  (is (= :ok (:status r)) (pr-str (:cause r)))
  r)

(defn- ok! [r] (:result (run! r)))

(defn- fixture
  "Two documents over four blocks plus a span, an EDITION of the first, and the
  ingest-shaped source records linked to their documents:

    b1 b2 b3   blocks (b2 is SHARED between the two documents)
    sp         a span of b1
    Doc A      [b1 b2]        (origin, the arrangement IS the stable address)
    Doc A ed.  [b1 b2 b3]     (an EDITION: b3 sits only in this arrangement)
    Doc B      [b2 sp b2]     (b2 twice — the same piece cited twice)"
  []
  (let [b1 (t "b1") b2 (t "b2") b3 (t "b3") sp (t "sp") sa (t "sa") sb (t "sb")
        k0 (-> c/empty-cosmos
               (c/admit b1 {:kind :block :payload "block|paragraph|text=alpha enfilade"
                            :block {:kind :paragraph :text "alpha enfilade"}
                            :demiourgos {:name "anagnostes"}})
               (c/admit b2 {:kind :block :payload "block|paragraph|text=shared enfilade"
                            :block {:kind :paragraph :text "shared enfilade"}
                            :demiourgos {:name "anagnostes"}})
               (c/admit b3 {:kind :block :payload "block|paragraph|text=edition only"
                            :block {:kind :paragraph :text "edition only"}
                            :demiourgos {:name "anagnostes"}})
               (c/admit sp {:kind :span :source b1 :off 0 :len 5
                            :demiourgos {:name "anagnostes"}})
               (c/admit sa {:kind :source :payload "source|uri=docs/a.md"
                            :provenance {:format :markdown :uri "docs/a.md" :license "cc-by"}
                            :demiourgos {:name "anagnostes"}})
               (c/admit sb {:kind :source :payload "source|uri=docs/b.md"
                            :provenance {:format :markdown :uri "docs/b.md" :license "cc-by"}
                            :demiourgos {:name "anagnostes"}}))
        a  (run! (dem/compose-syntagma k0 {:title "Doc A" :demiourgos "anagnostes"
                                           :refs [b1 b2]}))
        b  (run! (dem/compose-syntagma (:kosmos a) {:title "Doc B" :demiourgos "anagnostes"
                                                   :refs [b2 sp b2]}))
        e  (run! (dem/compose-syntagma (:kosmos b) {:title "Doc A" :demiourgos "anagnostes"
                                                   :refs [b1 b2 b3]
                                                   :edition-of (get-in a [:result :topos])}))
        k3 (:kosmos e)
        ;; the ingest layer's shape: the source record is LINKED to its document
        k4 (-> k3 (c/link sa (get-in a [:result :stable]))
                  (c/link (get-in a [:result :stable]) sa))
        k5 (-> k4 (c/link sb (get-in b [:result :stable]))
                  (c/link (get-in b [:result :stable]) sb))]
    {:kosmos k5
     :topoi  {:b1 b1 :b2 b2 :b3 b3 :span sp :sa sa :sb sb}
     :docs   {:a-origin  (get-in a [:result :stable])
              :a-edition (get-in e [:result :topos])
              :a-stable  (get-in a [:result :stable])
              :b         (get-in b [:result :stable])}}))

(deftest derive-maps-a-member-to-every-arrangement-holding-it
  (let [{:keys [kosmos topoi docs]} (fixture)
        idx (inc/derive-index kosmos)]
    (is (= #{(:a-origin docs) (:a-edition docs)}
           (set (keys (get-in idx [:by-member (:b1 topoi)])))
           (set (keys (get-in idx [:by-member (:b1 topoi)]))))
        "b1 is held by the origin arrangement AND by its edition")
    (is (= #{(:a-origin docs) (:a-edition docs) (:b docs)}
           (set (keys (get-in idx [:by-member (:b2 topoi)]))))
        "a SHARED block is held by every arrangement that names it")
    (testing "an edition is indexed as its OWN arrangement, never collapsed onto the origin"
      (is (= #{(:a-edition docs)} (set (keys (get-in idx [:by-member (:b3 topoi)]))))
          "b3 sits only in the edition — collapsing onto the stable origin would lose that"))
    (testing "a spawn is keyed as written, distinctly from its source"
      (is (= #{(:b docs)} (set (keys (get-in idx [:by-member (:span topoi)])))))
      (is (not (contains? (get-in idx [:by-member (:b1 topoi)]) (:b docs)))))))

(deftest citations-carry-document-title-uri-and-participation
  (let [{:keys [kosmos topoi docs]} (fixture)
        idx (inc/derive-index kosmos)
        rows (inc/citations idx (:b2 topoi))]
    (is (= 4 (count rows))
        "Doc A (origin), Doc A (edition), and Doc B TWICE — three documents, four rows")
    (testing "each row names the document, its uri, and WHERE in it the piece sits"
      (let [by-doc (group-by :document rows)]
        (is (= [0 2] (mapv :participation (get by-doc (:b docs))))
            "Doc B's sequence is [b2 sp b2] — the same piece at BOTH positions")
        (is (= [1] (mapv :participation (get by-doc (:a-origin docs))))
            "Doc A is [b1 b2] — second position")
        (is (= "docs/b.md" (:uri (first (get by-doc (:b docs))))))
        (is (= "docs/a.md" (:uri (first (get by-doc (:a-origin docs))))))
        (is (= "Doc B" (:title (first (get by-doc (:b docs))))))))
    (testing "an edition is named by its OWN topos, the document by its origin"
      (let [ed (first (get (group-by :document rows) (:a-edition docs)))]
        (is (= (:a-origin docs) (:origin ed))
            "the edition's row carries the STABLE origin as the document identity")))))

(deftest citations-agree-with-kb_cite-on-every-document
  ;; kb_cite is the oracle: its manifest rows are the same fact computed per
  ;; document. If this ever diverges, the index taught a second convention.
  (let [{:keys [kosmos docs]} (fixture)
        idx (inc/derive-index kosmos)]
    (doseq [[label doc] [["Doc A (origin)" (:a-origin docs)]
                         ["Doc A (edition)" (:a-edition docs)]
                         ["Doc B" (:b docs)]]]
      (let [manifest (:result (f/handle kosmos {:op :syntagma.cite :args {:topos doc}}))
            ;; `:ref` is what the arrangement HOLDS; `:origin` is the row's
            ;; resolved citation target (a span resolves to its source, a
            ;; methexis to its origin) — inclusion is about the former.
            expected (->> (:matches manifest)
                          (map (fn [r] [(long (:position r)) (:ref r)]))
                          set)
            ;; every (position, held-ref) pair this index records for THAT
            ;; arrangement — a SET, because a piece held twice is two pairs
            mine-all (->> (for [[ref by-doc] (:by-member idx)
                                [arr poss]   by-doc
                                :when        (= arr doc)
                                pos          poss]
                            [(long pos) ref])
                          set)]
        (testing label
          (is (seq expected))
          (is (= expected mine-all)
              "this index's (position, held-ref) pairs == the manifest's (position, ref) pairs"))))))

(deftest unreferenced-pieces-and-the-documents-own-topos
  (let [{:keys [kosmos topoi docs]} (fixture)
        idx (inc/derive-index kosmos)]
    (is (empty? (inc/citations idx (t "not-admitted-anywhere")))
        "a topos nobody holds has no citations — honest empty, never a guess")
    (testing "a document's own topos resolves to itself"
      (let [rows (inc/citations idx (:b docs))]
        (is (= 1 (count rows)))
        (is (= :document (:role (first rows))))
        (is (= (:b docs) (:document (first rows))))
        (is (nil? (:participation (first rows))))))
    (testing "a source record resolves to the document it is linked to (authored, via links-back)"
      (let [rows (inc/citations idx (:sb topoi))]
        (is (= [(:b docs)] (mapv :document rows)))
        (is (= :provenance (:role (first rows))))
        (is (= "docs/b.md" (:uri (first rows))))))
    (testing "a block that is in no sequence at all (an orphan) has no citations"
      (is (empty? (remove #(= :document (:role %)) (inc/citations idx (t "orphan-block"))))))))

(deftest a-document-without-a-source-record-is-still-cited
  ;; target/bench/regrow/cosmos.edn has 1,975 documents and ZERO source records:
  ;; composition without an ingest driver is a legitimate corpus, so a citation
  ;; must name the document even when there is no file to point at.
  (let [b (t "b-nosrc")
        k0 (c/admit c/empty-cosmos b {:kind :block :payload "block|paragraph|text=bare"
                                      :block {:kind :paragraph :text "bare"}
                                      :demiourgos {:name "x"}})
        r  (run! (dem/compose-syntagma k0 {:title "Bare Doc" :demiourgos "x" :refs [b]}))
        idx (inc/derive-index (:kosmos r))
        rows (inc/citations idx b)]
    (is (= 1 (count rows)))
    (is (= "Bare Doc" (:title (first rows))))
    (is (nil? (:uri (first rows))) "no source record: uri is nil, never invented")))

(deftest attaching-citations-leaves-the-hit-alone
  (let [{:keys [kosmos topoi docs]} (fixture)
        idx (inc/derive-index kosmos)
        hit {:topos (:b2 topoi) :score 1.5 :snippet "shared enfilade"}
        out (inc/attach idx hit)]
    (is (= hit (dissoc out :citations)) "every search field survives untouched")
    (is (= 4 (count (:citations out))) "three documents, four rows (Doc B cites it twice)")
    (is (= (:b2 topoi) (:topos out)))))

(deftest the-index-is-plain-derived-data
  (let [{:keys [kosmos docs]} (fixture)
        idx (inc/derive-index kosmos)]
    (is (map? idx))
    (is (pos? (:members idx)) "counts Σ|:sequence| over the indexed arrangements")
    (is (= 3 (get-in idx [:documents (:b docs) :members]))
        "Doc B's sequence is [b2 sp b2] — three members")
    (is (not (contains? idx :cosmos)) "the index holds no cosmos — it is a lookup table")))
