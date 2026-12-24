(ns knowledgebase.admission-test
  "Admission time: SERVER-ASSIGNED, outside the content digest, and a RECORD rather
  than a derivation.

  Two times live in a cosmos and they are different kinds of fact: a piece's
  `:retrieved-at`/authorship is CONTENT (digested, authored), while WHEN this universe
  first accepted the piece is a LOCAL fact about this store — it cannot be recomputed
  from the piece, so it is recorded once and never backfilled. A piece admitted before
  the record existed reads `:unknown` (the honest state), and a re-admission is
  idempotent and must not move the original instant."
  (:require [clojure.test :refer [deftest is testing]]
            [knowledgebase.cosmos :as c]
            [knowledgebase.store :as store]
            [knowledgebase.store.edn :as edn]
            [knowledgebase.store.session :as session]
            [knowledgebase.topos :as topos])
  (:import (java.io File)
           (java.time Instant)))

(def ^:private a-piece
  {:kind "block" :payload "prima" :demiourgos {:name "ada"}})

(def ^:private t1 (Instant/parse "2026-10-18T12:00:00.000Z"))
(def ^:private t2 (Instant/parse "2026-10-18T13:30:00Z"))

(defn- state
  "A session ref with a controllable clock (the seam: no core reads a clock)."
  [clock]
  (atom {:cosmos c/empty-cosmos :version 0 :persist-mode "manual" :clock clock}))

(deftest a-write-stamps-the-record-and-a-re-admission-does-not-move-it
  (let [clock (atom t1)
        ref   (state #(deref clock))
        r     (session/apply-write! ref {:op :hyle.admit :arguments {:piece a-piece}})
        t     (:topos (:result r))]
    (is (= :ok (:status r)))
    (is (= "2026-10-18T12:00:00.000Z" (c/admitted-at (:cosmos @ref) t))
        "the admission instant is recorded in the cosmos value")
    (testing "a re-admission is idempotent and the clock advancing changes nothing"
      (reset! clock t2)
      (let [again (session/apply-write! ref {:op :hyle.admit :arguments {:piece a-piece}})]
        (is (= :ok (:status again)))
        (is (= "2026-10-18T12:00:00.000Z" (c/admitted-at (:cosmos @ref) t))
            "first write wins: an admission time is not a heartbeat")))))

(deftest a-caller-cannot-set-the-reported-instant
  ;; The record lives OUTSIDE the piece. A piece that CARRIES an :admitted-at key is a
  ;; different piece (its digest commits to it) and says nothing about when THIS cosmos
  ;; accepted it — the reported instant is the server's record.
  (let [ref (state (constantly t1))
        r   (session/apply-write!
             ref {:op :hyle.admit
                  :arguments {:piece (assoc a-piece :admitted-at "1999-01-01T00:00:00.000Z")}})
        t   (:topos (:result r))]
    (is (= :ok (:status r)))
    (is (= "2026-10-18T12:00:00.000Z" (c/admitted-at (:cosmos @ref) t))
        "a caller-authored value never becomes the record")))

(deftest the-ledger-row-carries-the-instant-and-only-when-there-is-one
  (is (= "2026-10-18T12:00:00.000Z"
         (:at (session/ledger-row :hyle.admit {:piece a-piece} nil "2026-10-18T12:00:00.000Z")))
      "the event log carries WHEN the write happened")
  (is (not (contains? (session/ledger-row :hyle.admit {:piece a-piece} nil nil) :at))
      "no instant, no key — an ungranted, untimed row keeps its old exact shape"))

(deftest replay-restores-the-recorded-instant
  (let [row {:op :hyle.admit :args {:piece a-piece} :at "2026-10-18T12:00:00.000Z"}
        k   (session/replay-row c/empty-cosmos row)
        t   (first (keys (:hyle k)))]
    (is (= "2026-10-18T12:00:00.000Z" (c/admitted-at k t))
        "a replayed ledger row re-applies its own instant, not the replay clock"))
  (testing "a legacy row (no :at) leaves no record — never a fabricated one"
    (let [k (session/replay-row c/empty-cosmos {:op :hyle.admit :args {:piece a-piece}})
          t (first (keys (:hyle k)))]
      (is (nil? (c/admitted-at k t))))))

(deftest a-snapshot-round-trip-preserves-the-record
  (let [f   (File/createTempFile "kb-admission" ".edn")
        _   (.delete f)
        _   (.deleteOnExit f)
        st  (edn/edn-store (.getPath f))
        ref (atom {:cosmos c/empty-cosmos :version 0 :store st :persist-mode "manual"
                   :clock (constantly t1)})
        r   (session/apply-write! ref {:op :hyle.admit :arguments {:piece a-piece}})
        t   (:topos (:result r))]
    (is (true? (session/flush-pending! ref)) "the barrier flushes the queued cosmos")
    (let [restored (c/normalize-cosmos (store/restore st))]
      (is (= "2026-10-18T12:00:00.000Z" (c/admitted-at restored t))
          "the record is persisted state, not a cache: it survives the snapshot"))))
