(ns knowledgebase.atomic-write-test
  "TDD for knowledgebase.store.atomic/replace-file! and its use at every
   atomic-write site.

   Proxy for 'replaced by rename, not rewritten in place': on Linux the
   filesystem inode. The old spit-tmp + io/copy path TRUNCATES AND REWRITES
   the target file, so the target inode is unchanged; a true temp+rename
   installs the temp file's inode at the target path, so the inode CHANGES.
   A fresh temp inode is always allocated while the old target still exists
   (the move happens after the temp is written), so two sequential saves
   cannot collide on one inode number."
  (:require [clojure.java.io :as io]
            [clojure.test :refer [deftest is testing]]
            [knowledgebase.cosmos :as c]
            [knowledgebase.store :as store]
            [knowledgebase.store.apothiki :as apothiki]
            [knowledgebase.store.edn :as edn]
            [knowledgebase.store.enfilade :as enfilade]
            [knowledgebase.topos :as topos])
  (:import (java.nio.file Files LinkOption Paths)
           (java.nio.file.attribute FileAttribute)))

(defn- tmp-dir
  ([] (tmp-dir "kb-atomic"))
  ([prefix]
   (str (Files/createTempDirectory prefix (make-array FileAttribute 0)))))

(defn- inode
  "The Unix inode of `path`. Throws if the sandbox lacks unix:ino."
  [^String path]
  (Files/getAttribute (Paths/get path (make-array String 0))
                      "unix:ino"
                      (make-array LinkOption 0)))

(defn- sample-cosmos
  "A whole cosmos whose every digest depends on `tag`, so two tags produce
   genuinely different files (the Apothiki block store is write-once, so a
   second save must address NEW blocks to be observable)."
  [tag]
  (let [t1 (topos/of (str "origine-" tag))
        t2 (topos/of (str "citazione-" tag))
        tv (topos/of (str "variante-" tag))]
    (-> c/empty-cosmos
        (c/birth t1 {:kind :payload :payload (str "testo " tag)
                     :demiourgos {:name "gabibbo"}})
        (c/fork t1 tv {:kind :payload :payload (str "variato " tag)
                       :demiourgos {:name "ceccherini"}})
        (c/link t1 t2)
        (c/methexis t2))))

(deftest edn-store-rewrite-is-atomic
  (let [dir  (tmp-dir "kb-atomic-edn")
        path (str dir "/cosmos.edn")
        s    (edn/edn-store path)
        k1   (sample-cosmos "uno")
        k2   (sample-cosmos "due")]
    (store/save! s k1)
    (let [ino1 (inode path)]
      (store/save! s k2)
      (let [ino2 (inode path)]
        (is (not= ino1 ino2)
            "atomic install changes the inode; io/copy would rewrite in place")
        (is (= k2 (store/restore s)) "new content round-trips")
        (is (re-find #"testo due" (slurp path)) "target holds new content")
        (is (not (.exists (io/file (str path ".tmp"))))
            "temp file is consumed by the move")))))

(deftest apothiki-manifest-rewrite-is-atomic
  (let [dir  (tmp-dir "kb-atomic-apo")
        s    (apothiki/apothiki-store dir)
        mf   (str dir "/manifest.edn")
        k1   (sample-cosmos "uno")
        k2   (sample-cosmos "due")]
    (store/save! s k1)
    (let [ino1 (inode mf)]
      (store/save! s k2)
      (let [ino2 (inode mf)]
        (is (not= ino1 ino2)
            "manifest replaced by move, not rewritten in place")
        (is (= k2 (store/restore s)) "new manifest+blocks round-trip")
        (is (not (.exists (io/file (str mf ".tmp"))))
            "temp manifest is consumed by the move")))))

(deftest enfilade-spine-rewrite-is-atomic
  (let [dir   (tmp-dir "kb-atomic-enf")
        cp    (str dir "/cosmos.edn")
        spine (str cp ".enfilade/spine.edn")
        t1    {:root {:kind :leaf :digest "a"}}
        t2    {:root {:kind :leaf :digest "b"}}]
    (enfilade/persist! cp t1 {"a" "payload A"})
    (let [ino1 (inode spine)]
      (enfilade/persist! cp t2 {"b" "payload B"})
      (let [ino2 (inode spine)]
        (is (not= ino1 ino2)
            "spine replaced by move, not rewritten in place")
        (is (re-find #"\"b\"" (slurp spine)) "spine holds the new tree")
        (is (not (.exists (io/file (str spine ".tmp"))))
            "temp spine is consumed by the move")))))

(deftest round-trip-still-works
  ;; Guard store semantics: the atomic writer must not regress save/restore.
  (testing "edn"
    (let [dir  (tmp-dir "kb-atomic-rt-edn")
          path (str dir "/cosmos.edn")
          s    (edn/edn-store path)
          k    (sample-cosmos "rt")]
      (store/save! s k)
      (is (= k (store/restore s)))))
  (testing "apothiki"
    (let [dir (tmp-dir "kb-atomic-rt-apo")
          s   (apothiki/apothiki-store dir)
          k   (sample-cosmos "rt")]
      (store/save! s k)
      (is (= k (store/restore s))))))
