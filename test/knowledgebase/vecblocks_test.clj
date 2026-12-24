(ns knowledgebase.vecblocks-test
  "E5 pure layer: the binary segment layout for embedding vectors.
   Two levels: a SEGMENT holds vector SLOTS (each dim*8 bytes); a slot holds
   dim fp64 VALUES. Fixed-width little-endian; no I/O. Bit-fidelity contract:
   encode->decode preserves exact IEEE-754 bits (doubleToRawLongBits equality,
   sign-of-zero included)."
  (:require [clojure.test :refer [deftest is testing]]
            [knowledgebase.noema.vecblocks :as vb]))

(def ^:private dim 768)

(def ^:private sample
  "Awkward values: 0, -0.0, ±1, denormal-ish tiny, huge, negatives — the
   values that expose encoding mistakes."
  (vec (concat [0.0 -0.0 1.0 -1.0 Double/MIN_VALUE Double/MAX_VALUE
                0.1 -2.718281828459045 3.141592653589793 1e-300]
               (repeatedly (- dim 10) #(* 0.001 (Math/random))))))

(deftest encoded-length-is-exactly-dim-times-8
  (let [buf (vb/encode sample dim)]
    (is (= (* dim 8) (alength ^bytes buf))
        "fixed-width: 768 fp64 values = 6144 bytes")
    (is (= 8 (vb/bytes-per-value)) "fp64 = 8 bytes per value")))

(deftest encode-decode-preserves-raw-bits
  ;; Double/doubleToRawLongBits distinguishes -0.0 from 0.0 and NaN payloads;
  ;; raw-bits equality is the STRICTEST round-trip contract.
  (let [buf  (vb/encode sample dim)
        back (vb/decode buf 0 dim)]
    (is (= (mapv #(Double/doubleToRawLongBits %) sample)
           (mapv #(Double/doubleToRawLongBits %) back))
        "every double survives byte-for-byte, sign-of-zero included")))

(deftest value-access-is-oy1-within-a-vector
  (let [buf (vb/encode sample dim)]
    (is (= 1.0 (vb/decode-value buf 2)))
    (is (= -1.0 (vb/decode-value buf 3)))
    (is (zero? (vb/decode-value buf 0)))
    (is (= (Double/doubleToRawLongBits -0.0)
           (Double/doubleToRawLongBits (vb/decode-value buf 1)))
        "sign of zero preserved through the binary form")))

(deftest segment-slot-arithmetic
  ;; A segment slot = one VECTOR: slot i lives at header + i*dim*8.
  (is (= 64 (vb/header-size)) "fixed 64-byte header")
  (is (= 0 (vb/slot-offset 0 dim)) "slot 0 at header end")
  (is (= (* 768 8) (vb/slot-offset 1 dim)) "slot 1 right after slot 0")
  (is (= (* 5 768 8) (vb/slot-offset 5 dim)))
  (is (= (* 10 768 8) (vb/segment-data-size 10 dim)))
  (is (= (+ 64 (* 10 768 8)) (vb/segment-file-size 10 dim))
      "header + data")
  (is (= 10 (vb/committed-count (+ 64 (* 10 768 8)) dim))
      "count derivable from file size — torn-tail tolerance arithmetic")
  (is (= 9 (vb/committed-count (+ 64 (* 10 768 8) -3) dim))
      "3 torn bytes => 9 full slots visible, garbage dropped by math"))

(deftest validates-dim-and-values
  (is (thrown? clojure.lang.ExceptionInfo
               (vb/encode (take (dec dim) sample) dim))
      "wrong dimension rejected")
  (is (thrown? clojure.lang.ExceptionInfo
               (vb/encode (cons "x" (rest sample)) dim))
      "non-double values rejected")
  (is (thrown? clojure.lang.ExceptionInfo (vb/encode nil dim))))

(deftest segment-header-roundtrip
  (let [hdr (vb/header 768 100 "nomic-embed-text")]
    (is (= "KBVB" (:magic hdr)))
    (is (= 1 (:version hdr)))
    (is (= 768 (:dim hdr)))
    (is (= 100 (:committed hdr)))
    (is (pos? (:model-hash hdr))))
  (let [hdr  (vb/header 768 100 "nomic-embed-text")
        back (vb/decode-header (vb/encode-header hdr))]
    (is (= 64 (vb/header-size)))
    (is (= hdr back) "header encodes to exactly 64 bytes and decodes back")))
