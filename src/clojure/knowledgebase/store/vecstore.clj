(ns knowledgebase.store.vecstore
  "E5: the binary durable tier for embedding vectors.

   Replaces the EDN-text :vectors in the sidecar with content-addressed
   binary segments (raw little-endian fp64 bytes). Layout per model:

     <dir>/vecstore/<model-hash>/
     ├── manifest.edn            ; {:dim d :segments [{file …}] :index {topos {seg off}}}
     └── seg-0.vbin, seg-1.vbin… ; raw LE fp64 bytes, append-only

   Segments are append-only (torn-tail tolerance: bytes past the committed
   count are invisible). The manifest is the authoritative metadata —
   atomically rewritten (temp+rename) on every append. Model-scoped
   directories provide multi-model isolation. All vectors are fp64 —
   bit-identical to the EDN form, so the cosine kernel is unaffected."
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [knowledgebase.noema.vecblocks :as vb]
            [knowledgebase.store.atomic :as atomic]))

(def ^:private max-per-segment 10000)

(defn segments-dir
  "The segment directory for a model within the vecstore root."
  [dir model]
  (let [mh (format "%016x" (Math/abs (hash (str model))))
        short (subs mh 0 12)]
    (str dir "/vecstore/" short)))

(defn- manifest-path [model-dir] (str model-dir "/manifest.edn"))

(defn- atomic-spit
  [^String path ^String contents]
  (atomic/replace-file! path contents))

(defn load-manifest
  [model-dir]
  (let [mp (manifest-path model-dir)]
    (if (.exists (io/file mp))
      (edn/read-string (slurp mp))
      {:dim nil :segments [] :index {}})))

(defn- save-manifest! [model-dir manifest]
  (atomic-spit (manifest-path model-dir) (pr-str manifest)))

(defn- segment-path [model-dir seg-name] (str model-dir "/" seg-name))

(defn- malformed-tier
  "Every way the SEGMENT BYTES on disk fail to back the MANIFEST that indexes them.
  Empty for a healthy tier; a non-empty value is a tier a reader must REFUSE.

  Derived data is only as trustworthy as its consistency with what names it, and
  bytes alone cannot tell a reader they are the wrong bytes. The measured failure
  this guards (probe-F25): a writer that recorded every offset ONE SLOT AHEAD of the
  bytes it named served a DIFFERENT piece's embedding for 9,999 topoi, with the one
  entry whose slice fell past the file silently dropped — and near-complete coverage
  reported throughout. `dim` and every offset come from an atomically replaced
  manifest, so the check is against the bytes: slot-aligned, no gap at zero, none
  past the file, and a file at least as long as it declares (a torn TAIL past the
  count stays legal — that is the append-only contract)."
  [model-dir manifest]
  (let [dim  (:dim manifest)
        slot (when dim (* (long dim) 8))
        by-seg (group-by (fn [[_ e]] (:segment e)) (:index manifest))]
    (if (nil? slot)
      []
      (let [declared (into #{} (map :file) (:segments manifest))
            causes
            (->> (:segments manifest)
                 (keep (fn [{:keys [file] :as seg}]
                         ;; NB: do NOT destructure `count` — it would shadow
                         ;; clojure.core/count inside this form
                         (let [f     (io/file (segment-path model-dir file))
                               len   (when (.exists f) (.length f))
                               decl  (long (or (:count seg) 0))
                               offs  (sort (keep (comp :offset val) (get by-seg file)))
                               n     (count offs)]
                           (cond
                             (nil? len)
                             {:segment file :reason :missing}

                             (< (long len) (* decl slot))
                             {:segment file :reason :short
                              :declared-bytes (* decl slot) :bytes len}

                             ;; the offsets must BE the slots 0, slot, 2*slot, … in
                             ;; order: a shift has no entry at zero and lands one
                             ;; slot past the value it names
                             (not= (vec offs) (mapv #(* (long %) slot) (range n)))
                             {:segment file :reason :shifted-offsets
                              :first-offset (first offs) :entries n}

                             (not= n decl)
                             {:segment file :reason :count-mismatch
                              :indexed n :declared decl}

                             :else nil))))
                 vec)
            phantom (->> (keys by-seg) (remove nil?) (remove declared) (map str) sort vec)]
        (into causes
              (map (fn [f] {:segment f :reason :segment-not-declared}) phantom))))))

(defn verify-tier!
  "Refuses a model directory whose bytes do not back its manifest. Returns the
  manifest when it can be trusted. A named cause, never a silent shift."
  [model-dir]
  (let [manifest (load-manifest model-dir)]
    (if-some [causes (seq (malformed-tier model-dir manifest))]
      (throw (ex-info "vecstore: the vector tier on disk does not match its manifest"
                      {:cause     :malformed-vector-tier
                       :model-dir model-dir
                       :segments  (vec causes)
                       :hint      "derived data, never the record: delete the model directory and refill (KB_VECTOR_STORE)"}))
      manifest)))

(defn- append-bytes!
  "Appends `data` to the segment file, creating it if needed."
  [^String seg-path ^bytes data]
  (let [f (io/file seg-path)]
    (.mkdirs (.getParentFile f))
    (let [fos (java.io.FileOutputStream. f true)]
      (.write fos data)
      (.close fos))))

(defn- read-slice
  "Reads `len` bytes from `path` starting at byte `off`."
  [^String path ^long off ^long len]
  (let [f (io/file path)]
    (when (.exists f)
      (let [all (some-> f slurp .getBytes)
            end (min (+ off len) (count all))]
        (when (>= (count all) (+ off len))
          (subs (apply str (map char (drop off (take end all)))) 0
                (- end off)))))))

(defn- read-vector-bytes
  [^String seg-path ^long off dim]
  (let [f (io/file seg-path)
        n (* dim 8)]
    (when (.exists f)
      (let [len (.length f)]
        (when (>= len (+ off n))
          (let [raf (java.io.RandomAccessFile. f "r")]
            (try
              (.seek raf off)
              (let [buf (byte-array n)]
                (.readFully raf buf)
                buf)
              (finally (.close raf)))))))))

(defn- vector->bytes
  "fp64 vector -> little-endian byte array (via vecblocks encode)."
  [v dim]
  (vb/encode v dim))

(defn- bytes->vector
  "Little-endian byte array -> fp64 vector (via vecblocks decode)."
  [^bytes buf dim]
  (vb/decode buf 0 dim))

(defn append-vector!
  "Durably appends one vector. If the topos already exists:
   - same bytes = no-op (idempotent)
   - different bytes = ex-info (append-only contract)
   Returns the address {:segment s :offset o}."
  [dir model topos v dim]
  (let [model-dir (segments-dir dir model)
        manifest  (verify-tier! model-dir)
        index     (:index manifest)
        seg-path  (fn [seg-name] (segment-path model-dir seg-name))
        new-bytes (vector->bytes v dim)]
    ;; check existing
    (if-some [existing (get index topos)]
      (let [seg (:segment existing)
            off (:offset existing)
            old (read-vector-bytes (seg-path seg) off dim)]
        (if (and old (= (seq old) (seq new-bytes)))
          {:segment seg :offset off}
          (throw (ex-info "vecstore: redefinition of indexed topos"
                          {:topos topos
                           :hint "ANN membership is append-only; rebuild"}))))
      ;; new: append to active segment (or start one)
      (let [dim'     (or (:dim manifest) dim)
            _        (when (and (:dim manifest) (not= (:dim manifest) dim))
                       (throw (ex-info "vecstore: dimension mismatch"
                                       {:expected (:dim manifest) :got dim})))
            segs     (:segments manifest)
            active   (last segs)
            seg-name (or (when active (:file active))
                         (str "seg-" (count segs) ".vbin"))
            seg-file (seg-path seg-name)
            count    (or (:count active) 0)
            offset   (* count dim 8)
            _        (append-bytes! seg-file new-bytes)
            new-count (inc count)
            ;; decide whether to start a new segment
            [segs' index'] (if (>= new-count max-per-segment)
                             ;; close this segment, start fresh on next append
                             [(conj (if active segs (conj segs {:file seg-name :count new-count :dim dim}))
                                    {:file seg-name :count new-count :dim dim})
                              (assoc index topos {:segment seg-name :offset offset})]
                             ;; extend current
                             [(conj (if active (vec (butlast segs)) []) {:file seg-name :count new-count :dim dim})
                              (assoc index topos {:segment seg-name :offset offset})])
            manifest' {:dim dim :segments segs' :index (assoc (:index manifest) topos {:segment seg-name :offset offset})}]
        (save-manifest! model-dir manifest')
        {:segment seg-name :offset offset}))))

(defn read-vector
  "Reads the fp64 vector for `topos`, or nil when not indexed."
  [dir model topos dim]
  (let [model-dir (segments-dir dir model)
        manifest  (verify-tier! model-dir)
        entry     (get (:index manifest) topos)]
    (when-some [{:keys [segment offset]} entry]
      (let [seg-path (segment-path model-dir segment)]
        (when-some [buf (read-vector-bytes seg-path offset dim)]
          (bytes->vector buf dim))))))

(defn vector-count
  "Number of indexed vectors for a model."
  [dir model]
  (count (:index (verify-tier! (segments-dir dir model)))))

(defn read-vectors
  "Batch read: `{topos vector}` for the REQUESTED topoi present in the
  manifest — one manifest read for the whole batch, which is what makes a
  cosmos-scoped load (and therefore D1 isolation) practical."
  [dir model topoi]
  (let [model-dir (segments-dir dir model)
        manifest  (verify-tier! model-dir)
        dim       (:dim manifest)]
    (if (nil? dim)
      {}
      (into {}
            (keep (fn [t]
                    (when-some [{:keys [segment offset]} (get (:index manifest) t)]
                      (when-some [buf (read-vector-bytes
                                       (segment-path model-dir segment) offset dim)]
                        [t (bytes->vector buf dim)]))))
            topoi))))

(defn persist-vectors!
  "Bulk append: writes all missing topoi from `entries` ({topos vec}) in one
  pass, rewriting the manifest once at the end. Returns the count of newly
  appended vectors.

  TWO CONTRACTS the first wiring got wrong (review V1/V3):
  * CONTINUE the last segment when it is not full — a new segment file starts
    at byte 0, so carrying the old segment's count into a fresh file recorded
    offsets that read the wrong bytes. A new segment is started ONLY at
    `max-per-segment`.
  * An EXISTING topos is compared byte-for-byte: same bytes is a no-op,
    different bytes REFUSES (append-only), exactly as `append-vector!` does."
  [dir model entries dim]
  (let [model-dir (segments-dir dir model)
        manifest  (verify-tier! model-dir)
        index     (:index manifest)
        _         (when (and (:dim manifest) (not= (:dim manifest) dim))
                    (throw (ex-info "vecstore: dimension mismatch"
                                    {:expected (:dim manifest) :got dim})))
        new-entries
        (into (sorted-map)
              (keep (fn [[t v]]
                      (if-some [{:keys [segment offset]} (get index t)]
                        (let [old (read-vector-bytes (segment-path model-dir segment) offset dim)]
                          (when (or (nil? old)
                                    (not= (seq old) (seq (vector->bytes v dim))))
                            (throw (ex-info "vecstore: redefinition of indexed topos"
                                            {:topos t
                                             :hint "ANN membership is append-only; rebuild"})))
                          nil)
                        [t v])))
              entries)]
    (if (seq new-entries)
      (let [segs     (volatile! (vec (:segments manifest)))
            idx      (volatile! index)
            appended (volatile! 0)]
        (doseq [[t v] new-entries]
          ;; continue the active (last) segment unless it is FULL; only then
          ;; does a fresh segment file begin, at byte 0 with count 0
          (when (or (empty? @segs)
                    (>= (long (:count (peek @segs) 0)) max-per-segment))
            (vswap! segs conj {:file (str "seg-" (count @segs) ".vbin")
                               :count 0 :dim dim}))
          (let [seg    (peek @segs)
                ci     (long (:count seg 0))
                offset (* ci dim 8)
                data   (vector->bytes v dim)]
            (append-bytes! (segment-path model-dir (:file seg)) data)
            ;; update the ACTIVE segment's count in place (never append a
            ;; second entry for the same file)
            (vswap! segs (fn [ss] (conj (pop ss) (assoc (peek ss) :count (inc ci)))))
            (vswap! idx assoc t {:segment (:file seg) :offset offset})
            (vswap! appended inc)))
        (save-manifest! model-dir {:dim dim :segments @segs :index @idx})
        @appended)
      0)))

;; --- E7: mmap distance kernel -------------------------------------------------

(defn map-segment
  "Read-only mmap of a segment file, or nil when absent. The mapped buffer
  shares the OS page cache - zero heap copy per vector, zero GC pressure;
  random access across 100k+ vectors without loading them into the heap."
  ^java.nio.ByteBuffer [^String seg-path]
  (let [f (io/file seg-path)]
    (when (.exists f)
      (with-open [ch (java.io.RandomAccessFile. f "r")]
        (.map (.getChannel ch)
              java.nio.channels.FileChannel$MapMode/READ_ONLY
              0 (.length f))))))

(defn mmap-dot
  "O(d) dot product of a heap query array against the fp64 vector at
  BYTE-OFFSET `base` of a mapped segment. Same IEEE op sequence as the R1b
  heap kernel (multiply-add left fold), so scores are bit-identical to
  in-RAM search."
  ^double [^java.nio.ByteBuffer bb ^long base ^doubles q ^long dim]
  (loop [i 0 acc 0.0]
    (if (< i dim)
      (recur (inc i) (+ acc (* (aget q i) (.getDouble bb (+ base (* 8 i))))))
      acc)))

(defn mmap-vector-offset
  "Byte offset of `topos`'s vector within its segment (from the manifest)."
  [dir model topos]
  (let [manifest (load-manifest (segments-dir dir model))]
    (when-some [{:keys [segment offset]} (get (:index manifest) topos)]
      {:segment segment :base offset})))

(defn mmap-norm
  "Euclidean norm of a stored vector, read straight from the map. The
  vector is immutable so the norm is too - cache per segment session."
  ^double [^java.nio.ByteBuffer bb ^long base ^long dim]
  (Math/sqrt (loop [i 0 acc 0.0]
               (if (< i dim)
                 (let [x (.getDouble bb (+ base (* 8 i)))]
                   (recur (inc i) (+ acc (* x x))))
                 acc))))
