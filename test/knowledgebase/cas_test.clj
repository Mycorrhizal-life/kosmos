(ns knowledgebase.cas-test
  "R8 slice 1: a CAS decorator over any Apeiron store. A generation counter
  makes stale writers refuse instead of clobbering a newer snapshot."
  (:require [clojure.test :refer [deftest is testing]]
            [knowledgebase.cosmos :as c]
            [knowledgebase.store :as store]
            [knowledgebase.store.apothiki :as apothiki]
            [knowledgebase.store.cas :as cas]
            [knowledgebase.store.sql :as sql]
            [knowledgebase.topos :as topos]))

(defn- piece [payload]
  {:kind :payload :payload payload :demiourgos {:name "writer"}})

(defn- kosmos [payload]
  (c/admit c/empty-cosmos (topos/of payload) (piece payload)))

(deftest cas-save-succeeds-on-matching-generation
  (let [s (cas/cas-store (store/memory-store))
        k (kosmos "primo")]
    (is (= 0 (cas/generation s)))
    (is (= {:status :ok :generation 1} (cas/cas-save! s k 0)))
    (is (= 1 (cas/generation s)))
    (is (= k (store/restore s)))))

(deftest cas-save-refuses-a-stale-generation
  (let [s (cas/cas-store (store/memory-store))
        k (kosmos "primo")]
    (cas/cas-save! s k 0)
    (let [r (cas/cas-save! s k 0)]
      (is (= :conflict (:status r)))
      (is (= 0 (:expected r)))
      (is (= 1 (:actual r)))
      (is (= 1 (cas/generation s))))))

(deftest only-one-of-two-writers-from-the-same-generation-wins
  (let [s (cas/cas-store (store/memory-store))
        k (kosmos "primo")
        ;; both writers loaded generation 0
        a (cas/cas-save! s k 0)
        b (cas/cas-save! s k 0)]
    (is (= #{:ok :conflict} (set [(:status a) (:status b)])))
    (is (= 1 (cas/generation s)))))

(deftest plain-save-bumps-the-generation-too
  (let [s (cas/cas-store (store/memory-store))
        k (kosmos "primo")]
    (store/save! s k)
    (is (= 1 (cas/generation s)))
    (is (= k (store/restore s)))))

(deftest file-generation-survives-a-new-store-instance
  (let [dir  (str (System/getProperty "java.io.tmpdir") "/kb-cas-test-" (System/nanoTime))
        gen  (str dir "/cosmos.gen")
        s1   (cas/cas-store (store/memory-store) (cas/file-generation gen))
        k    (kosmos "primo")]
    (is (= 0 (cas/generation s1)))
    (cas/cas-save! s1 k 0)
    (let [s2 (cas/cas-store (store/memory-store) (cas/file-generation gen))]
      (is (= 1 (cas/generation s2)))
      (is (= :conflict (:status (cas/cas-save! s2 k 0)))))))

;; --- native generation sources (R8 slice 4) -----------------------------------

(deftest sql-store-provides-native-generation
  (let [path (str (System/getProperty "java.io.tmpdir")
                  "/kb-cas-sql-" (System/nanoTime) ".db")
        s    (sql/sql-store (str "jdbc:sqlite:" path))
        k    (kosmos "primo")]
    (is (= 0 (cas/read-generation s)))
    (cas/write-generation! s 7)
    (is (= 7 (cas/read-generation s)))
    (let [cs (cas/cas-store s s)]
      (is (= 7 (cas/generation cs)))
      (is (= {:status :conflict :expected 0 :actual 7} (cas/cas-save! cs k 0)))
      (is (= {:status :ok :generation 8} (cas/cas-save! cs k 7)))
      (is (= k (store/restore cs))))))

(deftest apothiki-store-provides-native-generation
  (let [dir (str (System/getProperty "java.io.tmpdir")
                 "/kb-cas-apothiki-" (System/nanoTime))
        s   (apothiki/apothiki-store dir)
        k   (kosmos "primo")]
    (is (= 0 (cas/read-generation s)))
    (cas/write-generation! s 3)
    (is (= 3 (cas/read-generation s)))
    (let [cs (cas/cas-store s s)]
      (is (= 3 (cas/generation cs)))
      (is (= {:status :ok :generation 4} (cas/cas-save! cs k 3)))
      (is (= k (store/restore cs))))))
