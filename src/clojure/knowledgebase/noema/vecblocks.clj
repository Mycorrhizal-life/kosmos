(ns knowledgebase.noema.vecblocks
  "E5: the PURE binary layout for embedding vector segments.

   Two levels:
   - a SEGMENT holds vector slots — slot i at byte offset i*dim*8
     (after the 64-byte header);
   - a slot holds dim fp64 VALUES, little-endian, fixed width.

   Bit-fidelity: encode/decode round-trips exact IEEE-754 bits (raw-bits
   equality, sign-of-zero included) — the cosine kernel consumes the same
   doubles, so accuracy is untouched by the binary form. No I/O here: the
   store layer (knowledgebase.store.vecstore) owns files; this ns owns the
   arithmetic and the encoding, deterministically.

   Segment header (64 bytes, self-describing for tooling): magic \"KBVB\",
   version byte, dim, committed-slot count, 8-byte model hash, zero padding.
   The AUTHORITATIVE committed count lives in the store's manifest — the
   header is advisory (belt and braces)."
  (:import (java.nio ByteBuffer ByteOrder)))

(def ^:private magic "KBVB")

(def ^:private version 1)

(defn vectors-digest
  "The ORDER-FREE digest of a `{topos vector}` cache: `{:n count :sum Σ (hash
  [topos vector])}`. One definition shared by the ANN index key, the session
  state and the durable tier, so the three can never disagree about WHAT the
  vectors are. Summed over PER-ENTRY hashes (not coordinates), so two
  coordinates changing by +δ/−δ cannot cancel; `hash` on doubles is stable
  across JVMs."
  [vectors]
  (reduce (fn [acc [t v]] (-> acc (update :n inc) (update :sum + (long (hash [t v])))))
          {:n 0 :sum 0}
          vectors))

(defn header-size [] 64)

(defn bytes-per-value [] 8)

(defn- validate
  "Every value must be a Double (not a Long/nil/string): the binary form is
   fp64-only by contract, and silent widening would hide dimension bugs."
  [v dim]
  (when-not (and (sequential? v)
                 (= dim (count v))
                 (every? #(instance? Double %) v))
    (throw (ex-info "vecblocks: invalid vector"
                    {:cause :invalid-vector
                     :expected-dim dim
                     :got (if (sequential? v) (count v) :not-sequential)}))))

(defn encode
  "fp64 vector (dim Doubles) -> byte array of dim*8 bytes, little-endian."
  ^bytes [v dim]
  (let [v (vec v)]
    (validate v dim)
    (let [arr (double-array v)
          n   (alength arr)
          buf (byte-array (* n (bytes-per-value)))
          bb  (-> (ByteBuffer/wrap buf)
                  (.order ByteOrder/LITTLE_ENDIAN))]
      (dotimes [i n]
        (.putDouble bb (* i (bytes-per-value)) (aget arr i)))
      buf)))

(defn decode
  "dim fp64 values from `buf` starting at byte `off` (little-endian)."
  [^bytes buf off dim]
  (let [bb  (-> (ByteBuffer/wrap buf)
                (.order ByteOrder/LITTLE_ENDIAN))
        out (double-array dim)]
    (dotimes [i dim]
      (aset out i (.getDouble bb (+ off (* i (bytes-per-value))))))
    (vec out)))

(defn decode-value
  "The idx-th fp64 value of an encoded vector."
  ^double [^bytes buf idx]
  (-> (ByteBuffer/wrap buf)
      (.order ByteOrder/LITTLE_ENDIAN)
      (.getDouble (* idx (bytes-per-value)))))

(defn slot-offset
  "Byte offset of vector-slot `i` within a segment's data region."
  ^long [i dim] (* i dim (bytes-per-value)))

(defn segment-data-size
  ^long [count dim] (* count dim (bytes-per-value)))

(defn segment-file-size
  ^long [count dim] (+ (header-size) (segment-data-size count dim)))

(defn committed-count
  "Slots fully committed in a segment file of `file-size` bytes. Bytes
   beyond the last full slot are a torn append — invisible by arithmetic."
  ^long [file-size dim]
  (max 0 (quot (- file-size (header-size))
               (* dim (bytes-per-value)))))

(defn header
  "Advisory segment header map (authoritative count lives in the manifest)."
  [dim committed model]
  {:magic      magic
   :version    version
   :dim        dim
   :committed  committed
   :model-hash (-> (str model) hash Math/abs long)})

(defn encode-header
  ^bytes [hdr]
  (let [b  (byte-array (header-size))
        bb (ByteBuffer/wrap b)
        mg ^bytes (.getBytes ^String (:magic hdr) "ASCII")]
    (.put ^ByteBuffer bb ^bytes mg (int 0) (int 4))
    (.put ^ByteBuffer bb (int 4) (byte (:version hdr)))
    (.putInt ^ByteBuffer bb 5 (int (:dim hdr)))
    (.putInt ^ByteBuffer bb 9 (int (:committed hdr)))
    (.putLong ^ByteBuffer bb 13 (long (:model-hash hdr)))
    b))

(defn decode-header
  [^bytes b]
  (let [bb (ByteBuffer/wrap b)]
    {:magic      (String. b 0 4 "ASCII")
     :version    (.get bb 4)
     :dim        (.getInt bb 5)
     :committed  (.getInt bb 9)
     :model-hash (.getLong bb 13)}))
