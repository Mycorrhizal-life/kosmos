(ns knowledgebase.store
  "The Apeiron SPI (ROADMAP Phase 5): where a cosmos sleeps.

  Goal (a) made concrete — the framework owns business logic and data linkage;
  EVERY byte-moving concern lives behind this protocol, in adapter namespaces
  that require this one. The core never imports I/O (enforced by
  knowledgebase.architecture-test for the Java side and by convention here).

  Because a cosmos is an immutable VALUE, the whole storage problem reduces to
  snapshot-in/snapshot-out: no dirty tracking, no migrations of live state,
  trivial replication (send the value), trivial content-addressing (the topos
  digests ARE the addresses)."
  (:require [knowledgebase.cosmos :as c]
            [knowledgebase.dispatch :as d]
            [knowledgebase.topos :as topos]))

(defprotocol UniverseStore
  "A place a cosmos can sleep and wake up unchanged."
  (save! [store kosmos] "Persist a snapshot of the cosmos.")
  (restore [store] "Return the most recently persisted cosmos."))

;; --- Restore-boundary integrity ----------------------------------------------

(defn verify-cosmos!
  "Proves every piece of `kosmos` lives at its OWN content address.

  A cosmos is content-addressed: the key an entry sits under must be the digest
  of what it contains. Stores trust the stored key, so bytes that come back
  from durable storage are checked here — before any reader serves them.
  Recomputes each piece's topos with the open `knowledgebase.dispatch/topos-of`
  recipe (the single oracle; kosmos is passed because :span reads its source)
  and throws ex-info on the first mismatch, or whenever derivation itself
  fails (a missing/odd :kind becomes :unverifiable, never a raw NPE). The
  offending `:topos`, the derived topos (when derivable) and the `:kind` ride
  the ex-data. PURE: reads the value only, performs no I/O; returns `kosmos`
  unchanged when every address checks out."
  [kosmos]
  (doseq [[t p] (:hyle kosmos)]
    (let [res (try
                {:derived (d/topos-of kosmos p)}
                (catch Exception e {:error e}))]
      (if-some [e (:error res)]
        (throw (ex-info (str "unverifiable piece at " t
                             ": cannot derive its content address ("
                             (.getMessage ^Exception e) ")")
                        {:topos t :kind (:kind p) :unverifiable true :cause e}))
        (let [derived (:derived res)]
          (when (not= t derived)
            (throw (ex-info (str "digest mismatch at " t
                                 ": stored address does not match the content"
                                 " address " derived)
                            {:topos t :derived derived :kind (:kind p)})))))))
  kosmos)

;; --- Conformance suite --------------------------------------------------------
;; Every backend MUST pass these. New adapters: call `conforms?` in their own tests.

(defn conforms?
  "Runs the store conformance checks against `store`. Returns nil when the
  store behaves, throws with details otherwise."
  ([store] (conforms? store c/empty-cosmos))
  ([store seed]
   (let [piece   {:kind :payload :payload "conformita"
                  :demiourgos {:name "verificatore"}}
         ;; the seed must be address-consistent: admit the piece AT its own
         ;; derived topos so the restored value passes verify-cosmos! below
         t       (d/topos-of {} piece)
         k       (-> seed
                     (c/admit t piece)
                     (c/link t (knowledgebase.topos/of "conformance-other")))
         _       (save! store k)
         back    (restore store)]
     (when-not (= k back)
       (throw (ex-info "store round-trip changed the cosmos"
                       {:expected k :actual back})))
     (when-not (= "conformita" (:payload (c/hyle-at back t)))
       (throw (ex-info "payload corrupted across round-trip" {})))
     ;; restored bytes MUST live at their own addresses (all backends pin this)
     (verify-cosmos! back)
     ;; idempotent double-save is safe
     (save! store k)
     (when-not (= k (restore store))
       (throw (ex-info "double-save diverged" {})))
     ::ok)))

;; --- Reference adapter: memory -------------------------------------------------

(defrecord MemoryStore [state]
  UniverseStore
  (save! [_ kosmos]
    (reset! state kosmos)
    kosmos)
  (restore [_]
    @state))

(defn memory-store
  "The default backend: an atom holding the current snapshot. Used by tests
  and REPL sessions."
  ([] (memory-store c/empty-cosmos))
  ([initial] (->MemoryStore (atom initial))))
