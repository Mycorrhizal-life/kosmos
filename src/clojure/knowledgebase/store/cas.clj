(ns knowledgebase.store.cas
  "R8 slice 1: cross-process optimistic concurrency for any Apeiron store.

  A cosmos is an immutable VALUE, so the only lost-update risk is a writer
  committing a snapshot derived from an older value. The CAS decorator adds
  a monotonically increasing GENERATION to a snapshot store; `cas-save!`
  refuses when the caller's expected generation is stale, so two writers
  that loaded the same snapshot cannot both commit.

  Ordering is deliberate: the generation advances BEFORE the snapshot is
  written. A crash between the two leaves a generation ahead of the stored
  snapshot — the safe direction, because the next writer's stale expectation
  is refused and it must reload. The reverse order could silently overwrite
  a newer snapshot.

  The generation source is pluggable: an atom for in-process/memory stores,
  a sidecar file for EDN, a row/block for SQL/Apothiki."
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [knowledgebase.store :as store]
            [knowledgebase.store.atomic :as atomic]))

;; --- Generation sources -------------------------------------------------------

(defprotocol GenerationSource
  (read-generation [g] "Current generation (long).")
  (write-generation! [g n] "Persist generation `n`; returns n."))

(defprotocol Lockable
  (with-lock [g f]
    "Run `f` with an exclusive lock covering the generation. In-process
     sources use a monitor; file sources take an OS file lock so concurrent
     server PROCESSES serialize their check-and-advance."))

(defrecord AtomGeneration [state lock]
  GenerationSource
  (read-generation [_] @state)
  (write-generation! [_ n] (reset! state n) n)
  Lockable
  (with-lock [_ f] (locking lock (f))))

(defn atom-generation
  "In-process generation source (memory stores, tests)."
  ([] (atom-generation 0))
  ([initial] (->AtomGeneration (atom initial) (Object.))))

(defn with-file-lock
  "Run `f` holding an exclusive OS file lock at `lock-path`. Cross-process:
  two JVMs (or two server processes) serialize on the same file."
  [lock-path f]
  (let [lock-file (io/file lock-path)
        _         (io/make-parents lock-file)
        raf       (java.io.RandomAccessFile. lock-file "rw")
        ch        (.getChannel raf)]
    (try
      (let [lock (.lock ch)]
        (try (f)
             (finally (.release lock))))
      (finally (.close ch)))))

(defrecord FileGeneration [path]
  GenerationSource
  (read-generation [_]
    (let [f (io/file path)]
      (if (.exists f)
        (try (Long/parseLong (str/trim (slurp f)))
             (catch Exception _ 0))
        0)))
  (write-generation! [_ n]
    (atomic/replace-file! path (str n))
    n)
  Lockable
  (with-lock [_ f]
    (with-file-lock (str path ".lock") f)))

(defn file-generation
  "Sidecar-file generation source (EDN store and friends). Cross-process
  safe: with-lock takes an OS file lock on `<path>.lock`."
  [path]
  (->FileGeneration path))

;; --- CAS decorator ------------------------------------------------------------

(defprotocol CasStore
  (generation [s] "Current generation of the decorated store.")
  (cas-save! [s kosmos expected]
    "Persist `kosmos` iff `expected` equals the current generation.
     Returns {:status :ok :generation n} or
             {:status :conflict :expected e :actual a}."))

(defrecord CasStoreImpl [inner gen]
  store/UniverseStore
  (save! [_ kosmos]
    ;; plain save stays last-writer-wins, but it still advances the generation
    ;; so a concurrent CAS writer cannot silently clobber it
    (with-lock gen
      (fn []
        (write-generation! gen (inc (read-generation gen)))
        (store/save! inner kosmos)
        kosmos)))
  (restore [_] (store/restore inner))
  CasStore
  (generation [_] (read-generation gen))
  (cas-save! [_ kosmos expected]
    (with-lock gen
      (fn []
        (let [current (read-generation gen)]
          (if (= expected current)
            (do (write-generation! gen (inc current))
                (store/save! inner kosmos)
                {:status :ok :generation (inc current)})
            {:status :conflict :expected expected :actual current}))))))

(defn cas-store
  "Wraps `inner` (a UniverseStore) with CAS semantics. Defaults to an
  in-process atom generation; pass a file generation for cross-process use."
  ([inner] (cas-store inner (atom-generation 0)))
  ([inner gen] (->CasStoreImpl inner gen)))
