(ns knowledgebase.store.kubo-test
  "Kubo backend tests.

  Always-on: the EDN roundtrip (pure, deterministic — a cosmos is native EDN).
  Opt-in:     the full RPC roundtrip against a Kubo node — enable with
              KB_KUBO_RPC=1 (endpoint via KB_KUBO_ENDPOINT, default
              http://localhost:5001). No code changes needed for a live node."
  (:require [clojure.edn :as edn]
            [clojure.test :refer [deftest is testing]]
            [knowledgebase.cosmos :as c]
            [knowledgebase.store :as store]
            [knowledgebase.store.kubo :as kubo]
            [knowledgebase.topos :as topos])
  (:import (java.nio.file Files)))

(def ^:private sample-cosmos
  (let [t1 (topos/of "origine")]
    (-> c/empty-cosmos
        (c/admit t1 {:kind :payload :payload "sul blocco"
                     :demiourgos {:name "gabibbo"}})
        (c/link t1 (topos/of "altro")))))

(deftest kubo-edn-roundtrips-deterministically
  ;; the wire format IS the storage format: pr-str/read of the cosmos value
  (is (= sample-cosmos (edn/read-string (pr-str sample-cosmos)))))

(deftest an-absent-pointer-restores-empty-but-an-unreachable-node-does-not
  ;; The two failures a split deployment must be able to tell apart, and the
  ;; reason this backend's comment had to change: an empty cosmos means "nothing
  ;; has been pinned through this pointer", NEVER "I could not reach the store".
  (let [dir     (str (Files/createTempDirectory "kb-kubo-unreachable"
                                                (make-array java.nio.file.attribute.FileAttribute 0)))
        pointer (str dir "/cid.txt")
        store'  (kubo/kubo-store "http://127.0.0.1:9" pointer)]
    (testing "no pointer file yet -> the empty universe (the 'no artifact yet' shape)"
      (is (= c/empty-cosmos (store/restore store'))))
    (testing "pointer file + unreachable node -> a TYPED failure, never an empty cosmos"
      (spit pointer "bafybeifaketestcid")
      (let [e (try (store/restore store')
                   (is false "restore returned instead of failing loudly")
                   nil
                   (catch Exception e e))]
        (is (= "kubo node unreachable" (.getMessage e)))
        (is (re-find #"127\.0\.0\.1:9" (:url (ex-data e))))
        (is (re-find #"/api/v0/block/get" (:url (ex-data e)))
            "the refusal names the OPERATION that failed, not only the host")
        (is (string? (:cause (ex-data e))))
        (is (instance? java.io.IOException (ex-cause e))
            "the transport cause is preserved for the operator")))))

(when (System/getenv "KB_KUBO_RPC")
  (deftest kubo-rpc-roundtrip-against-node
    (let [endpoint (or (System/getenv "KB_KUBO_ENDPOINT") "http://localhost:5001")
          pointer  (str (Files/createTempDirectory "kb-kubo"
                           (make-array java.nio.file.attribute.FileAttribute 0))
                        "/cid.txt")
          store'   (kubo/kubo-store endpoint pointer)]
      (store/save! store' sample-cosmos)
      (is (= sample-cosmos (store/restore store')))
      (is (re-matches #"[A-Za-z0-9]+" (slurp pointer))))))
