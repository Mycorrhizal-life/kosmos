(ns knowledgebase.store-test
  "Phase 5: every Apeiron backend must pass the same conformance suite.
  Round-trip equality of a whole cosmos value is THE storage guarantee —
  content addressing makes it deterministic."
  (:require [clojure.test :refer [deftest is testing]]
            [knowledgebase.cosmos :as c]
            [knowledgebase.dispatch :as d]
            [knowledgebase.store :as store]
            [knowledgebase.store.apothiki :as apothiki]
            [knowledgebase.store.edn :as edn]
            [knowledgebase.store.sql :as sql]
            [knowledgebase.topos :as topos])
  (:import (java.nio.file Files)))

(defn- tmp-dir
  ([] (tmp-dir "kb-store"))
  ([prefix]
   (str (Files/createTempDirectory prefix (make-array java.nio.file.attribute.FileAttribute 0)))))

(defn- sample-cosmos []
  (let [p1    {:kind :payload :payload "testo originale"
               :demiourgos {:name "gabibbo"}}
        p2    {:kind :payload :payload "testo variato"
               :demiourgos {:name "ceccherini"}}
        t1    (d/topos-of {} p1)
        t2    (topos/of "citazione")
        child (d/topos-of {} p2)]
    (-> c/empty-cosmos
        (c/birth t1 p1)
        (c/fork t1 child p2)
        (c/link t1 t2)
        (c/methexis t2))))

(def ^:private backends
  "Every adapter must pass. Add new ones to this list with their own require."
  {"memory"          (fn [] (store/memory-store))
   "edn-file"        (fn [] (edn/edn-store (str (tmp-dir "kb-edn") "/cosmos.edn")))
   "apothiki-blocks" (fn [] (apothiki/apothiki-store (tmp-dir "kb-apo")))
   "sql-sqlite"      (fn [] (sql/sql-store (str "jdbc:sqlite:" (tmp-dir "kb-sql") "/cosmos.db")))})

(deftest all-backends-conform
  (doseq [[name make] backends]
    (testing (str "backend: " name)
      (is (= ::store/ok (store/conforms? (make) (sample-cosmos)))))))

(deftest edn-roundtrip-preserves-every-index
  (let [k      (sample-cosmos)
        path   (str (tmp-dir "kb-edn2") "/cosmos.edn")
        store' (edn/edn-store path)]
    (store/save! store' k)
    (is (= k (store/restore store')))
    ;; ...and the file is genuinely human-readable EDN
    (is (.contains (slurp path) ":hyle"))))

(deftest apothiki-blocks-are-addressed-and-immutable
  (let [k        (sample-cosmos)
        dir      (tmp-dir "kb-apo2")
        store'   (apothiki/apothiki-store dir)]
    (store/save! store' k)
    (store/save! store' k) ; double-save: blocks immutable, no divergence
    (is (= k (store/restore store')))
    ;; one immutable block per piece: origin + fork + methexis participant
    (let [blocks (.listFiles (java.io.File. dir "blocks"))]
      (is (= 3 (count blocks)))
      (doseq [^java.io.File b blocks]
        (is (re-matches #"[0-9a-f]{64}\.edn" (.getName b))))
      ;; the original payload is recoverable from its block alone
      (is (some #(re-find #"testo originale" (slurp ^java.io.File %)) blocks)))))

(deftest missing-file-restores-empty-cosmos
  (let [s (edn/edn-store "/tmp/kilo/kb-nonexistent/cosmos.edn")]
    (is (= c/empty-cosmos (store/restore s)))))

;; --- W3 wave 2: embedding sidecar beside the cosmos file ------------------------

(deftest noema-sidecar-round-trips-without-touching-pieces
  (let [dir     (tmp-dir "kb-sidecar")
        cosmos  (str dir "/cosmos.edn")
        path    (edn/sidecar-path cosmos)
        vecs    {"m1" {(topos/of "origine") [1 0 0]
                       (topos/of "citazione") [0 1 0]}}]
    (is (.endsWith ^String path ".noema.edn"))
    ;; no sidecar yet -> empty vectors + ann, never nil
    (is (= {:format 2 :vectors {} :ann nil} (edn/restore-sidecar path)))
    ;; envelope round-trip (R1): vectors + ANN graph together
    (edn/save-sidecar! path {:vectors vecs :ann {:graph "g" :model "m1"}})
    (is (= {:format 2 :vectors vecs :ann {:graph "g" :model "m1"}}
           (edn/restore-sidecar path)))
    ;; idempotent rewrite
    (edn/save-sidecar! path {:vectors vecs :ann nil})
    (is (= {:format 2 :vectors vecs :ann nil} (edn/restore-sidecar path)))
    ;; legacy bare-model files still read into the envelope
    (spit path (pr-str vecs))
    (is (= {:format 2 :vectors vecs :ann nil}
           (edn/restore-sidecar path))
        "pre-R1 sidecars upgrade losslessly")))

(deftest sidecar-corrupt-file-is-a-typed-refusal-not-silence
  ;; SUPERSEDED CONTRACT (bcdbceb, index-failure ruling of 2026-12-01): a present-but-unreadable sidecar is a
  ;; TYPED REFUSAL - absent and unreadable must not share a rendering. The absent case stays a legitimate empty.
  (let [dir  (tmp-dir "kb-sidecar-bad")
        path (str dir "/cosmos.edn.noema.edn")]
    (spit path "{not-edn!!")
    (let [r (edn/restore-sidecar path)]
      (is (= 2 (:format r)))
      (is (empty? (:vectors r)))
      (is (nil? (:ann r)))
      (is (map? (:index-unreadable r)) "present-but-unreadable is typed, never silent {}")
      (is (string? (get-in r [:index-unreadable :reason])))
      (is (= path (get-in r [:index-unreadable :attempted]))))
    (is (= {:format 2 :vectors {} :ann nil}
           (edn/restore-sidecar (str dir "/absent.edn")))
        "an absent sidecar is still a legitimate empty")))
