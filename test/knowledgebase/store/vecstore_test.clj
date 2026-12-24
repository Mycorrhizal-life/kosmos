(ns knowledgebase.store.vecstore-test
  "E5: the binary durable tier for embedding vectors. Content-addressed
   segments, torn-tail tolerance, multi-model isolation, idempotent writes."
  (:require [clojure.edn :as edn]
            [clojure.test :refer [deftest is]]
            [knowledgebase.store.vecstore :as vs])
  (:import (java.io File)
           (java.nio.file Files)))

(def ^:private tmpdir
  #(str (Files/createTempDirectory %
                                  (make-array java.nio.file.attribute.FileAttribute 0))))

(def ^:private model "nomic-embed-text")
(def ^:private dim 4)

(defn- vec-for [i]
  (vec (map #(* i 0.5 (+ % 1)) (range dim))))

(deftest append-and-read-roundtrip
  (let [dir (tmpdir "kb-vs-rt")]
    (vs/append-vector! dir model "topos-a" (vec-for 1) dim)
    (vs/append-vector! dir model "topos-b" (vec-for 2) dim)
    (let [va (vs/read-vector dir model "topos-a" dim)
          vb (vs/read-vector dir model "topos-b" dim)]
      (is (= (vec-for 1) va) "vector A round-trips")
      (is (= (vec-for 2) vb) "vector B round-trips")
      ;; bit-fidelity: raw bits, not just =
      (is (= (mapv #(Double/doubleToRawLongBits %) (vec-for 1))
             (mapv #(Double/doubleToRawLongBits %) va))
          "bit-identical through the binary form"))))

(deftest idempotent-append-same-vector
  (let [dir (tmpdir "kb-vs-idem")]
    (vs/append-vector! dir model "topos-a" (vec-for 1) dim)
    (let [files-before (count (.list (File. (vs/segments-dir dir model))))]
      (vs/append-vector! dir model "topos-a" (vec-for 1) dim)
      (is (= files-before (count (.list (File. (vs/segments-dir dir model)))))
          "same topos + same vector = no new segment data")))
  ;; different value under the same topos = honest error (append-only)
  (let [dir (tmpdir "kb-vs-conflict")]
    (vs/append-vector! dir model "topos-a" (vec-for 1) dim)
    (is (thrown? clojure.lang.ExceptionInfo
                 (vs/append-vector! dir model "topos-a" (vec-for 2) dim))
        "redefinition of an indexed topos is rejected")))

(deftest multi-model-isolation
  (let [dir (tmpdir "kb-vs-models")]
    (vs/append-vector! dir "model-a" "t1" (vec-for 1) dim)
    (vs/append-vector! dir "model-b" "t1" (vec-for 2) dim)
    (is (= (vec-for 1) (vs/read-vector dir "model-a" "t1" dim)))
    (is (= (vec-for 2) (vs/read-vector dir "model-b" "t1" dim))
        "different models are isolated namespaces")))

(deftest torn-tail-is-invisible
  ;; a crashed append leaves partial bytes — the reader ignores them
  (let [dir (tmpdir "kb-vs-torn")]
    (vs/append-vector! dir model "t1" (vec-for 1) dim)
    (vs/append-vector! dir model "t2" (vec-for 2) dim)
    ;; simulate a torn append: append 3 garbage bytes to the active segment
    (let [seg-dir (vs/segments-dir dir model)
          seg-file (first (.list (File. seg-dir)))
          ^java.io.File f (java.io.File. (str seg-dir "/" seg-file))]
      (let [fos (java.io.FileOutputStream. f true)]
        (.write fos (byte-array [1 2 3]))
        (.close fos)))
    (is (= (vec-for 1) (vs/read-vector dir model "t1" dim))
        "committed vectors unaffected by torn tail")
    (is (nil? (vs/read-vector dir model "unknown-topos" dim))
        "unknown topos returns nil, never garbage")))

(deftest bulk-persist-and-count
  (let [dir (tmpdir "kb-vs-bulk")
        entries {"t1" (vec-for 1) "t2" (vec-for 2) "t3" (vec-for 3)}]
    (vs/persist-vectors! dir model entries dim)
    (is (= 3 (vs/vector-count dir model)))
    (doseq [[t v] entries]
      (is (= v (vs/read-vector dir model t dim))))))

(deftest dimension-mismatch-rejected
  (let [dir (tmpdir "kb-vs-dim")]
    (vs/append-vector! dir model "t1" (vec-for 1) dim)
    (is (thrown? clojure.lang.ExceptionInfo
                 (vs/append-vector! dir model "t2" [1.0 2.0] 2))
        "dimension must match the segment's recorded dim")))

(deftest mmap-kernel-bit-identical-and-fast-enough
  ;; E7: the mmap distance kernel reads doubles straight from the mapped
  ;; segment - zero heap copy. Contract: same IEEE op sequence as the R1b
  ;; heap kernel, so scores are bit-identical to in-RAM search.
  (let [dir  (tmpdir "kb-vs-mmap")
        m    "mmap-model"
        vs   (into {} (map (fn [i] [(str "t" i) (vec-for (mod i 8))])) (range 8))]
    (vs/persist-vectors! dir m vs dim)
    ;; The segment must be named EXPLICITLY: the model directory also holds
    ;; `manifest.edn`, and `listFiles` order is filesystem-dependent — on some
    ;; filesystems the manifest sorts first, and mmapping EDN text as doubles
    ;; reads garbage (reproduced: heap 0.0 vs mmap 1.37e286 / +Inf). The
    ;; manifest is metadata, not a segment. persist-vectors! writes `seg-0.vbin`
    ;; for a fresh directory; take it by name so the pick cannot drift.
    (let [seg (java.io.File. (str (vs/segments-dir dir m) "/seg-0.vbin"))
          _   (is (.isFile seg) "the seg-0.vbin segment exists")
          bb  (vs/map-segment (.getPath seg))
          _   (is (some? bb) "segment maps")
          q   (double-array (vec-for 7))
          v0  (double-array (vec-for 0))
          heap-dot (fn [^doubles a ^doubles b]
                     (loop [i 0 acc 0.0]
                       (if (< i (alength a))
                         (recur (inc i) (+ acc (* (aget a i) (aget b i))))
                         acc)))
          mmap-d (vs/mmap-dot bb 0 q dim)
          heap-d (heap-dot q v0)]
    (is (= (Double/doubleToLongBits mmap-d)
           (Double/doubleToLongBits heap-d))
        "mmap dot is bit-identical to the heap kernel")
    (is (= (Double/doubleToLongBits (vs/mmap-norm bb 0 dim))
           (Double/doubleToLongBits (Math/sqrt (heap-dot v0 v0))))
        "mmap norm bit-identical")
    ;; 100 distance evals: must complete quickly enough to be a viable
    ;; serving path (page cache does the heavy lifting)
    (let [t0 (System/nanoTime)
          _  (dotimes [r 100] (vs/mmap-dot bb (long (mod r 64)) q dim))
          dt-ms (/ (- (System/nanoTime) t0) 1e6)]
      (is (< dt-ms 2000) (str "100 mmap distances in " dt-ms " ms"))))))

;; --- probe-F25/F27: a tier the reader cannot trust must REFUSE, never serve -----
;;
;; The production tier carried the V1 writer's shape (every recorded offset one slot
;; ahead of the bytes it names, no entry at offset 0) while seg-1's file still held
;; real vectors — so `read-vector-bytes` returned a DIFFERENT piece's embedding for
;; 9,999 topoi, and the one entry whose slice fell past the file was silently DROPPED.
;; Both are the same failure: bytes nobody verified, presented as a vector.

(def ^:private slot (* dim 8))

(defn- segment-file [dir] (str (vs/segments-dir dir model) "/seg-0.vbin"))
(defn- manifest-file [dir] (str (vs/segments-dir dir model) "/manifest.edn"))

(defn- cause-of [f]
  (try (f) nil
       (catch clojure.lang.ExceptionInfo e (:cause (ex-data e)))))

(deftest a-segment-shorter-than-its-manifest-declares-refuses
  (let [dir (tmpdir "kb-vs-short")]
    (vs/persist-vectors! dir model {"a" (vec-for 1) "b" (vec-for 2)} dim)
    (with-open [raf (java.io.RandomAccessFile. (File. (segment-file dir)) "rw")]
      (.setLength raf (- (.length raf) slot)))   ; one slot of bytes gone
    (is (= :malformed-vector-tier
           (cause-of #(vs/read-vectors dir model ["a" "b"])))
        "a short segment is refused, not read past")
    (is (= :malformed-vector-tier
           (cause-of #(vs/append-vector! dir model "c" (vec-for 3) dim)))
        "and a WRITE refuses too — extending a broken tier would inherit its offsets")))

(deftest a-shifted-offset-table-refuses-instead-of-serving-another-pieces-vector
  ;; The EXACT V1 shape measured on the production tier: every offset one slot ahead,
  ;; no entry at 0. Before the guard this answered a DIFFERENT topos's vector silently.
  (let [dir  (tmpdir "kb-vs-shift")
        _    (vs/persist-vectors! dir model {"a" (vec-for 1) "b" (vec-for 2)} dim)
        m    (edn/read-string (slurp (manifest-file dir)))
        m'   (update m :index
                     (fn [idx] (into {} (map (fn [[t e]] [t (update e :offset + slot)])) idx)))]
    (spit (manifest-file dir) (pr-str m'))
    (is (= :malformed-vector-tier (cause-of #(vs/read-vector dir model "a" dim)))
        "a shifted table is refused before any byte is interpreted")
    (is (= :malformed-vector-tier (cause-of #(vs/read-vectors dir model ["a" "b"])))
        "the batch read refuses as well")))

(deftest a-missing-segment-file-refuses
  (let [dir (tmpdir "kb-vs-missing")]
    (vs/persist-vectors! dir model {"a" (vec-for 1)} dim)
    (.delete (File. (segment-file dir)))
    (is (= :malformed-vector-tier (cause-of #(vs/read-vectors dir model ["a"])))
        "an indexed segment whose file is gone is a refusal, not an empty answer")))

(deftest an-index-entry-under-an-undeclared-segment-is-never-dropped
  ;; probe-F27: `read-vectors` used to `keep` only what it could read, so an entry it
  ;; could not read simply vanished. An index naming a segment the manifest does not
  ;; declare is exactly that case.
  (let [dir (tmpdir "kb-vs-phantom")
        _   (vs/persist-vectors! dir model {"a" (vec-for 1)} dim)
        m   (edn/read-string (slurp (manifest-file dir)))
        m'  (update m :index assoc "fantasma" {:segment "seg-9.vbin" :offset 0})]
    (spit (manifest-file dir) (pr-str m'))
    (is (= :malformed-vector-tier (cause-of #(vs/read-vectors dir model ["a" "fantasma"])))
        "an index entry with no declared segment behind it refuses the read")))

(deftest a-healthy-tier-still-reads-after-the-guard
  (let [dir (tmpdir "kb-vs-healthy")]
    (vs/persist-vectors! dir model {"a" (vec-for 1) "b" (vec-for 2)} dim)
    (is (= {"a" (vec-for 1) "b" (vec-for 2)}
           (vs/read-vectors dir model ["a" "b"]))
        "the guard refuses only what it cannot trust")
    (is (nil? (vs/read-vector dir model "mai-visto" dim))
        "a topos the tier never indexed is still an honest nil, not a refusal")))
