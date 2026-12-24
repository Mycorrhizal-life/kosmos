(ns knowledgebase.store.enfilade-test
  "E2: block persistence for the enfilade - content-addressed blocks, spine
   round-trip, idempotent rebuild-from-snapshot, corrupt-spine honesty.
   E6: links.edn artifact + structural metadata on spine leaves."
  (:require [clojure.test :refer [deftest is]]
            [clojure.java.io :as io]
            [knowledgebase.cosmos :as c]
            [knowledgebase.dispatch :as d]
            [knowledgebase.enfilade :as en]
            [knowledgebase.topos :as topos]
            [knowledgebase.store :as store]
            [knowledgebase.store.enfilade :as se])
  (:import (java.io File)
           (java.nio.file Files)))

(def ^:private tmpdir
  #(str (Files/createTempDirectory %
                                  (make-array java.nio.file.attribute.FileAttribute 0))))

(def ^:private rows
  (for [i (range 5)]
    {:digest (topos/of (str "piece-" i)) :length (inc (* (inc i) 3))}))

(def ^:private bytes-of
  (into {} (map (fn [{d :digest} i]
                  [d (str "payload of piece " i " — unicode é ✓")])
                rows (range))))

(defn- file-count
  [^String dir]
  (count (.list (File. (str dir "/blocks")))))

(defn- leaf-metas
  "digest -> structural metadata map, for every leaf of the tree."
  [tree]
  (let [root (get tree :root tree)]
    (->> (tree-seq #(coll? (:kids %)) :kids root)
         (filter #(= :leaf (:kind %)))
         (map (fn [l] [(:digest l) (:meta-slice l)]))
         (into {}))))

(deftest persist-and-load-roundtrip
  (let [cosmos (tmpdir "kb-enf-rt")
        path   (str cosmos "/cosmos.edn")
        built  (en/build rows)]
    (se/persist! path built bytes-of)
    (let [{:keys [tree block-fn block-count]} (se/load-dir path)]
      (is (some? tree) "spine present")
      (is (= {:ok true :violations []} (en/verify tree)))
      (is (= (en/count-pieces tree) (count rows)))
      (is (= (en/total-length tree) (reduce + 0 (map :length rows))))
      (is (pos? block-count))
      (doseq [{d :digest} (en/spans built)]
        (is (= (bytes-of d) (str (block-fn d)))
            (str "block bytes round-trip for " (subs d 0 8))))
      (is (= (en/spans built) (en/spans tree))
          "loaded spine is the same stream"))))

(deftest block-writes-are-idempotent
  (let [cosmos (tmpdir "kb-enf-idem")
        path   (str cosmos "/cosmos.edn")
        tree   (en/build rows)]
    (se/persist! path tree bytes-of)
    (let [n (file-count (se/dir-path path))]
      (se/persist! path tree bytes-of)
      (is (= n (file-count (se/dir-path path)))
          "same bytes = same digest = same single file, no duplicates"))))

(deftest rebuild-from-cosmos-is-derived-and-idempotent
  (let [cosmos (tmpdir "kb-enf-rebuild")
        path   (str cosmos "/cosmos.edn")
        k      (reduce (fn [k i]
                         (c/admit k
                                  (topos/of (str "rebuild-" i))
                                  {:kind    :payload
                                   :payload (str "corpo del frammento " i)
                                   :demiourgos {:name "wal"}}))
                       c/empty-cosmos (range 4))]
    (se/build-from-cosmos! path k)
    (let [{:keys [tree]} (se/load-dir path)]
      (is (= 4 (en/count-pieces tree)))
      (is (= (sort (mapv str (keys (:hyle k))))
             (mapv :digest (en/spans tree)))))
    (let [snapshot (se/load-dir path)]
      (se/build-from-cosmos! path k)
      (is (= (en/spans (:tree snapshot)) (en/spans (:tree (se/load-dir path))))
          "second rebuild is a no-op on an unchanged universe"))))

(deftest corrupt-spine-is-loud-not-silent
  (let [cosmos (tmpdir "kb-enf-corrupt")
        path   (str cosmos "/cosmos.edn")
        tree   (en/build rows)]
    (se/persist! path tree bytes-of)
    (spit (str (se/dir-path path) "/spine.edn") "{:kind :enfilade :root " :append true)
    (is (thrown? clojure.lang.ExceptionInfo (se/load-dir path))
        "a torn spine refuses to load - rebuild-from-snapshot is the recovery")
    (is (pos? (file-count (se/dir-path path))))))

(deftest missing-dir-loads-as-absent
  (is (nil? (se/load-dir (str (tmpdir "kb-enf-absent") "/never.edn")))
      "no enfilade artifact = absent, callers fall back to full mode"))

(deftest dir-path-convention
  (is (= "/x/cosmos.edn.enfilade" (se/dir-path "/x/cosmos.edn"))))

(deftest links-artifact-roundtrip-and-spine-meta
  ;; E6: build-from-cosmos! also derives links.edn (fwd+back adjacency)
  ;; and enriches spine leaves with structural metadata (:kind, author
  ;; name, methexis source, syntagma sequence) so a metadata-only boot
  ;; can serve stats/links/author queries and compute render closures
  ;; WITHOUT any payload blocks.
  (let [cosmos (tmpdir "kb-enf-e6")
        path   (str cosmos "/cosmos.edn")
        a      (topos/of "e6-alpha")
        b      (topos/of "e6-beta")
        doc    (topos/of "e6-doc")
        k      (-> c/empty-cosmos
                   (c/admit a {:kind :note :payload "alpha"
                               :demiourgos {:name "ada"}})
                   (c/admit b {:kind :note :payload "beta"
                               :demiourgos {:name "bob"}})
                   (c/admit doc {:kind :syntagma :payload "doc"
                                 :demiourgos {:name "ada"}
                                 :sequence [a b]})
                   (c/link a b)
                   (as-> kk (c/methexis kk a)))]
    (se/build-from-cosmos! path k)
    (let [{:keys [tree links]} (se/load-dir path)]
      (is (some? links) "links.edn present")
      (is (contains? (get (:fwd links) a) b) "a->b arc survives")
      (is (contains? (get (:back links) b) a) "back arc survives")
      (let [metas (leaf-metas tree)]
        (is (= :syntagma (:kind (get metas doc))) "kind on the spine leaf")
        (is (= {:name "ada"} (get-in metas [doc :demiourgos])) "author on the leaf")
        (is (= [a b] (:sequence (get metas doc))) "syntagma sequence on the leaf")
        (is (= a (:source (get metas (c/methexis-topos a))))
            "methexis source on the leaf"))
      (let [before (slurp (str (se/dir-path path) "/links.edn"))]
        (se/build-from-cosmos! path k)
        (is (= before (slurp (str (se/dir-path path) "/links.edn")))
            "unchanged universe rewrites nothing")))))

;; --- loaded-artifact reuse across windowed reads ----------------------------
;;
;; Every metadata-mode windowed read went through `load-dir`, re-parsing the
;; whole spine (and slurping links.edn) on each call. These pin the fix: the
;; adapter memoizes the last loaded artifact keyed by path + a cheap
;; (size, mtime) fingerprint, so a repeated read does strictly less I/O while a
;; rewritten artifact is never served stale.

(defn- admit-at-address
  "Admits a :note piece at its REAL content address; returns [topos cosmos]."
  [kosmos payload author]
  (let [p {:kind :note :payload payload :demiourgos {:name author}}
        t (d/topos-of {} p)]
    [t (c/admit kosmos t p)]))

(deftest repeated-windowed-read-reuses-the-loaded-artifact
  (let [cosmos (tmpdir "kb-enf-cache-reuse")
        path   (str cosmos "/cosmos.edn")
        [a k]  (admit-at-address c/empty-cosmos "cached" "ada")]
    (se/build-from-cosmos! path k)
    (let [calls (atom 0)
          orig  se/load-dir]
      (with-redefs [se/load-dir (fn [p] (swap! calls inc) (orig p))]
        (let [w1 (se/materialize-window path [a])
              w2 (se/materialize-window path [a])]
          (is (= "cached" (:payload (c/hyle-at w1 a))))
          (is (= (:hyle w1) (:hyle w2)) "both reads reconstruct the same window")
          (is (= 1 @calls)
              "the second windowed read is served from the cache, not a spine re-parse"))))))

(deftest rewritten-artifact-is-not-served-from-cache
  (let [cosmos (tmpdir "kb-enf-cache-inval")
        path   (str cosmos "/cosmos.edn")
        [a k1] (admit-at-address c/empty-cosmos "first" "ada")
        [b k2] (admit-at-address k1 "second" "ada")]
    (se/build-from-cosmos! path k1)
    (is (= "first" (:payload (c/hyle-at (se/materialize-window path [a]) a))))
    ;; rebuild the artifacts with a new piece: the fingerprint must change
    (se/build-from-cosmos! path k2)
    (is (= "second" (:payload (c/hyle-at (se/materialize-window path [b]) b)))
        "a rewritten artifact is re-read, never served stale")))

(deftest distinct-artifacts-do-not-share-the-window-cache
  (let [p1     (str (tmpdir "kb-enf-cache-a") "/cosmos.edn")
        p2     (str (tmpdir "kb-enf-cache-b") "/cosmos.edn")
        [a k1] (admit-at-address c/empty-cosmos "from-a" "ada")
        [b k2] (admit-at-address c/empty-cosmos "from-b" "bob")]
    (se/build-from-cosmos! p1 k1)
    (se/build-from-cosmos! p2 k2)
    ;; p2 was loaded most recently; p1 must not be served from p2's cache entry
    (is (= "from-a" (:payload (c/hyle-at (se/materialize-window p1 [a]) a))))
    (is (= "from-b" (:payload (c/hyle-at (se/materialize-window p2 [b]) b))))))

(deftest windowed-read-verifies-and-refuses-a-tampered-block
  (let [cosmos (tmpdir "kb-enf-cache-integrity")
        path   (str cosmos "/cosmos.edn")
        [a k]  (admit-at-address c/empty-cosmos "integrity" "ada")]
    (se/build-from-cosmos! path k)
    (let [w (se/materialize-window path [a])]
      (is (identical? w (store/verify-cosmos! w))
          "a windowed read returns the verified cosmos value"))
    ;; swap the stored bytes for a different piece: same address, wrong content
    (let [bd (get (:leaf-blocks (se/load-dir path)) a)
          bf (io/file (se/blocks-dir-path path) bd)]
      (spit bf (pr-str {:kind :note :payload "forged"
                        :demiourgos {:name "mallory"}})))
    (is (thrown? clojure.lang.ExceptionInfo (se/materialize-window path [a]))
        "a tampered block is refused even through the cache")))

