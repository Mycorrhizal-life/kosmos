(ns knowledgebase.store.journal
  "R4: the write-ahead ledger, wrapped AROUND any Apeiron backend.

   Rationale — the cosmos is an immutable value, so durability used to mean
   snapshot-in/snapshot-out: every durable write rewrote the WHOLE universe
   file (0.25–2.2 s at 11k+ hyle). But content addressing makes an op-log a
   complete durability story by itself: pieces are immutable and every
   mutation is a deterministic function on values, so replaying dem-op
   records reproduces the exact cosmos. This wrapper appends one EDN record
   per write next to the base artifact; snapshots (= base save!) stay legal
   whenever they happen, and truncate the ledger through their generation.

   Layering stays honest: this ns knows nothing about demiourgia semantics.
   Records are opaque values; replay composition happens in the transport
   via `replay`, with the executor injected. Torn trailing lines are
   tolerated per classic WAL rules and dropped loudly at replay time.

   R8: with a generation source the APPEND itself is CAS-checked
   (`CasWriteAhead`), so concurrent server processes cannot both journal a
   stale record. The CAS+WAL combination is nicknamed **CharAznable** —
   three times faster than a normal writer, and it never fights fair."
  (:require [clojure.java.io :as io]
            [clojure.edn :as edn]
            [clojure.string :as str]
            [knowledgebase.store :as store]
            [knowledgebase.store.atomic :as atomic]
            [knowledgebase.store.cas :as cas]))

(defprotocol WriteAhead
  "Durability ledger behind `wrap`. All methods serialize on the wrapper's
   own lock; callers need no external synchronization."
  (journal-append! [this record] "Persist one op record durably.")
  (journal-tail    [this]        "The longest VALID prefix of records, oldest first.")
  (journal-truncate-through!
    [this gen]
    "Checkpoint bookkeeping: drop records whose :gen is <= gen. Call AFTER
     the base snapshot containing gen has been successfully saved."))

(defprotocol CasWriteAhead
  "R8: CAS-checked append. `expected` is the caller's generation; the append
   is refused when the ledger generation moved on. Returns
   {:status :ok :generation n} or {:status :conflict :expected e :actual a}."
  (cas-journal-append! [this expected record]))

(defn- atomic-spit
  "Temp file + rename, mirroring the EDN store's crash-safety idiom."
  [^String path ^String contents]
  (atomic/replace-file! path contents))

(defn- ledger-record?
  "Only well-formed op records may enter or survive a ledger read - the
   classic 'not-edn-at-all' case plus any stray junk that happens to parse
   as a symbol/string counts as a torn tail, exactly like a partial line."
  [x]
  (and (map? x)
       (int? (:gen x))
       (keyword? (:op x))
       (map? (:args x))))

(defn parse-valid-prefix
  "EDN lines until the first unparsable-or-invalid line. Returns records of
   the longest valid prefix plus whether anything was torn off."
  [^String body]
  (loop [lines  (str/split-lines body)
         out    []
         torn?  false]
    (if-some [line (first lines)]
      (let [trimmed (str/trim line)]
        (if (= "" trimmed)
          (recur (rest lines) out torn?)
          (let [rec (try (edn/read-string trimmed)
                         (catch Exception _ ::torn))]
            (cond
              torn?
              (recur (rest lines) out true)

              (ledger-record? rec)
              (recur (rest lines) (conj out rec) false)

              :else
              ;; first invalid record = tail is garbage from here on;
              ;; keep what we have, report honestly.
              (recur [] out true)))))
      {:records out :torn? torn?})))

(defrecord JournaledStore [base wal-path lock gen]
  store/UniverseStore
  (save! [_ kosmos] (store/save! base kosmos))
  (restore [_]      (store/restore base))

  cas/GenerationSource
  (read-generation [_] (cas/read-generation gen))
  (write-generation! [_ n] (cas/write-generation! gen n))

  cas/CasStore
  (generation [_] (cas/read-generation gen))
  (cas-save! [_ kosmos expected]
    (cas/with-lock gen
      (fn []
        (let [cur (cas/read-generation gen)]
          (if (= expected cur)
            (do (cas/write-generation! gen (inc cur))
                (store/save! base kosmos)
                {:status :ok :generation (inc cur)})
            {:status :conflict :expected expected :actual cur})))))

  WriteAhead
  (journal-append! [_ record]
    (locking lock
      ;; OS append semantics make one prn line ~atomic for the sizes we
      ;; emit; even if it tears, the boot-time tail rule simply drops it.
      (io/make-parents (io/file wal-path))
      (spit wal-path (with-out-str (prn record)) :append true)))

  (journal-tail [_]
    (locking lock
      (let [f (io/file wal-path)]
        (if-not (.exists f)
          []
          (:records (parse-valid-prefix (slurp f)))))))

  (journal-truncate-through! [_ gen']
    (locking lock
      (let [f (io/file wal-path)]
        (when (.exists f)
          (let [{:keys [records]} (parse-valid-prefix (slurp f))]
            (atomic-spit wal-path
                         (with-out-str
                           (doseq [r records
                                   :when (> (:gen r) gen')]
                             (prn r))))
            records)))))

  CasWriteAhead
  (cas-journal-append! [_ expected record]
    (cas/with-lock gen
      (fn []
        (let [cur (cas/read-generation gen)]
          (if (= expected cur)
            (let [next (inc cur)]
              (cas/write-generation! gen next)
              (locking lock
                (io/make-parents (io/file wal-path))
                (spit wal-path (with-out-str (prn (assoc record :gen next)))
                      :append true))
              {:status :ok :generation next})
            {:status :conflict :expected expected :actual cur}))))))

(defn wrap
  "Decorate `base` (any UniverseStore) with a WAL ledger serialized to EDN
   lines at `wal-path` - conventionally `<cosmos-path>.wal.edn`. save!/restore
   delegate untouched, so existing conformance suites keep testing the BASE;
   journal behavior lives in its own protocol and tests here. Pass a
   generation source for CAS-checked appends (R8); the default is in-process."
  ([base wal-path] (wrap base wal-path (cas/atom-generation 0)))
  ([base wal-path gen] (->JournaledStore base wal-path (Object.) gen)))

(defn replay
  "Compose records onto `initial` in order via injected executor. Deliberately
   semantics-free - the transport supplies `(fn [kosmos record] ...)` (normally
   a demiourgia dispatch); crash-tail filtering already happened in tail reads."
  [initial records exec]
  (reduce exec initial records))
