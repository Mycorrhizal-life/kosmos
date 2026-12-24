(ns knowledgebase.journal-test
  "R4-M1: the WAL decorator over any Apeiron backend. Ledger invariants,
   crash-tail tolerance, checkpoint truncation, and pass-through purity."
  (:require [clojure.test :refer [deftest is testing]]
            [knowledgebase.cosmos :as c]
            [knowledgebase.store :as store]
            [knowledgebase.store.edn :as edn-store]
            [knowledgebase.store.journal :as jw]
            [knowledgebase.topos :as topos])
  (:import (java.nio.file Files)))

(def ^:private tmpdir
  #(str (Files/createTempDirectory %
                                  (make-array java.nio.file.attribute.FileAttribute 0))))

(def ^:private rec
  (fn [gen payload] {:gen gen :op :demo/poke :args {:payload payload}}))

(def ^:private piece
  (fn [s] {:kind :payload :payload s :demiourgos {:name "wal"}}))

(deftest append-and-tail-roundtrip
  (let [path (str (tmpdir "kb-wal-roundtrip") "/cosmos.wal.edn")
        w    (jw/wrap (edn-store/edn-store (str path ".base")) path)]
    (jw/journal-append! w (rec 1 "alpha"))
    (jw/journal-append! w (rec 2 "beta"))
    (is (= [(rec 1 "alpha") (rec 2 "beta")]
           (jw/journal-tail w))
        "the ledger is an ordered, value-faithful sequence")))

(deftest missing-or-empty-ledger-is-an-empty-history
  (let [dir   (tmpdir "kb-wal-empty")
        w     (jw/wrap (edn-store/edn-store (str dir "/base.edn"))
                       (str dir "/cosmos.wal.edn"))]
    (is (= [] (jw/journal-tail w)) "missing file reads as no history"))
  (let [path (str (tmpdir "kb-wal-blank") "/cosmos.wal.edn")]
    (spit path "")
    (is (= [] (jw/journal-tail (jw/wrap nil path))) "blank file likewise")))

(deftest torn-trailing-line-is-dropped-not-poisonous
  ;; classic WAL rule: a crashed final append may be half-written; replay
  (let [path (str (tmpdir "kb-wal-torn") "/cosmos.wal.edn")]
    (spit path "{:gen 1 :op :a/x :args {}}\n{:gen 2 :op :b/y\nnot-edn-at-all\u0000")
    (is (= [{:gen 1 :op :a/x :args {}}]
           (jw/journal-tail (jw/wrap nil path)))
        "everything from the first unparsable line onward is discarded")))

(deftest checkpoint-truncates-through-generation
  (let [path (str (tmpdir "kb-wal-truncate") "/cosmos.wal.edn")
        w    (jw/wrap (edn-store/edn-store (str path ".base")) path)]
    (doseq [i [1 2 3 4]]
      (jw/journal-append! w (rec i (str "r" i))))
    (jw/journal-truncate-through! w 3)
    (testing "rows at or below the snapshot generation are gone"
      (is (= [(rec 4 "r4")] (jw/journal-tail w))))
    (jw/journal-append! w (rec 5 "r5"))
    (is (= [(rec 4 "r4") (rec 5 "r5")] (jw/journal-tail w))
        "appends continue cleanly past a checkpoint")
    (jw/journal-truncate-through! w 100)
    (is (= [] (jw/journal-tail w)) "truncating past everything empties it")))

(deftest wrapper-is-a-transparent-universestore
  ;; persistence semantics unchanged: save!/restore stay snapshot-in/out;
  ;; the ledger never leaks into what a restore returns - replay is the
  ;; transport's orchestration, not storage magic.
  (let [dir     (tmpdir "kb-wal-passthrough")
        bpath   (str dir "/cosmos.edn")
        base    (edn-store/edn-store bpath)
        wrapped (jw/wrap base (str dir "/cosmos.wal.edn"))
        k       (c/admit c/empty-cosmos
                         (topos/of "passthrough probe")
                         (piece "passthrough probe"))]
    (store/save! wrapped k)
    ;; assert via a BRAND-NEW store around the same artifact, mirroring
    ;; what any restart sees:
    (is (= k (store/restore (jw/wrap (edn-store/edn-store bpath)
                                     (str dir "/other.wal")))))
    (is (pos? (.length (java.io.File. bpath)))
        "the delegated snapshot landed on disk")))

(deftest concurrent-appends-serialize-under-the-lock
  (let [path (str (tmpdir "kb-wal-race") "/cosmos.wal.edn")
        w    (jw/wrap nil path)]
    (->> (range 40)
         (mapv #(future (jw/journal-append! w (rec (+ 1000 %) (str "r" %)))))
         (mapv deref))
    (let [gens (mapv :gen (jw/journal-tail w))]
      (is (= 40 (count gens)) "no record lost under contention")
      (is (= 40 (count (set gens))) "no duplication either"))))

(deftest apply-records-replays-in-order-without-knowing-semantics
  ;; replay composition stays OUT of the adapter (no demiourgia dependency);
  ;; transports inject their executor. Order faithfulness is what we pin.
  (let [log  [(rec 1 "a") (rec 2 "b") (rec 3 "c")]
        exec (fn [acc r] (conj acc [:applied (:gen r)]))]
    (is (= [[:applied 1] [:applied 2] [:applied 3]]
           (jw/replay [] log exec)))))
