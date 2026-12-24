(ns knowledgebase.store.session
  "The durability discipline as ONE adapter, shared by every surface.

  Extracted from `knowledgebase.mcp` (Phase A/A2 of the `cosmos` CLI plan) so a
  second write surface cannot invent a second durability story. Everything that
  touches the store, the CAS/WAL layer, the serving artifact, the sidecar or the
  background drain lives here; `mcp.clj` keeps only its framing and delegates.

  Plain results, no MCP framing: `apply-write!` answers `{:status :ok :result …
  :version n :persisted bool}` (keys present exactly when the MCP surface used to
  add them) or `{:status :error :cause …}`; `barrier!` answers the barrier's own
  map. The surface wraps them.

  The three tiny helpers at the top are private COPIES, not imports: this adapter
  is required BY `mcp.clj`, so depending back on it would be a cycle. Each is a
  holder swap, a one-line mode predicate, or the error scrubber — none carries a
  decision that could drift."
  (:require [knowledgebase.cosmos :as c]
            [knowledgebase.demiourgia :as dem]
            [knowledgebase.grant :as grant]
            [knowledgebase.redact :as redact]
            [knowledgebase.ref :as ref]
            [knowledgebase.store :as store]
            [knowledgebase.store.cas :as scas]
            [knowledgebase.store.edn :as edn]
            [knowledgebase.store.enfilade :as se]
            [knowledgebase.store.journal :as jw]
            [knowledgebase.store.metadata :as md]
            [knowledgebase.noema.vecblocks :as vecblocks]
            [knowledgebase.store.vectier :as vectier]
            [knowledgebase.topos :as topos]
            [knowledgebase.zetesis :as zetesis]))

;; --- the surface-state helpers this adapter may not import --------------------

(defn- mutate!
  "Swaps the server-state holder via `f`. Atoms are the expected case; volatiles
  and refs are honored so any hot-swappable holder works."
  [ref f]
  (cond
    (instance? clojure.lang.Atom ref)     (swap! ref f)
    (instance? clojure.lang.Volatile ref) (vswap! ref f)
    (instance? clojure.lang.Ref ref)      (dosync (alter ref f))))

(defn- metadata-mode?
  "E6: true when the state boots from artifacts without the base cosmos."
  [state-ref] (= :metadata (get-in @state-ref [:enfilade :mode])))

(defn- as-long
  "Accepts a long or a numeric string (JSON transports differ)."
  [x]
  (cond
    (int? x)    x
    (string? x) (parse-long x)
    :else       nil))

(defn- internal-error-message
  "Caller-facing text for an exception message: internal paths/URLs scrubbed
  (ISO 27002 R7), while the FULL message goes to stderr only so it stays
  debuggable locally. stdout is NEVER touched."
  ^String [^Exception e]
  (let [raw (.getMessage e)]
    (binding [*out* *err*]
      (println "kb: internal error:" raw))
    (redact/message raw)))

;; --- the sidecar and the serving artifact -------------------------------------

(defn persist-sidecar!
  "Writes the derived-data sidecar when the state carries a :sidecar-path.
  Digests stay untouched.

  TWO SHAPES, chosen by the vector tier the state holds:

  * a DURABLE tier ([:noema :tier], `store.vectier`, `durable?` true) — the
    envelope is FORMAT 3: index metadata only (`:ann` without `:vecmap`,
    `:zetesis` when its cache provably matches THIS cosmos, `:truncation`, the
    `:model`/`:models` names). The vectors are flushed into the tier first, so
    dropping them from the file can never lose them.
  * a MEMORY tier (or none: a bare test state) — FORMAT 2, exactly the pre-tier
    envelope, vectors included.

  R1b: the persisted :ann carries NO :vecmap (it duplicated the vectors);
  ensure-ann!'s sync path rebuilds the in-memory vecmap from the vector cache."
  [state]
  (when-some [path (get-in state [:noema :sidecar-path])]
    (let [{:keys [cosmos index]} (:zetesis state)
          fresh?  (and (some? index) (identical? cosmos (:cosmos state)))
          tier    (get-in state [:noema :tier])
          durable (and tier (vectier/durable? tier))
          vectors (get-in state [:noema :vectors])
          ;; HOW MANY the flush actually appended. The tier is SHARED across cosmoi
          ;; and `put-vectors!` is idempotent, so a barrier over an unchanged cache
          ;; appends nothing — `appended=0` is what makes a no-op legible as one
          ;; instead of something a later reader has to reconstruct from a manifest
          ;; (F51: the 15:39:26 write took six seats to attribute).
          appended
          (if durable
            (reduce (fn [n [model vs]]
                      (if (seq vs)
                        (let [want    (vecblocks/vectors-digest vs)
                              was     (get-in state [:noema :tier-snapshot model])
                              missing (vec (vectier/missing-topoi tier model (keys vs)))]
                          (if (or (not= want was) (seq missing))
                            (+ n (or (vectier/put-vectors! tier model vs) 0))
                            n))
                        n))
                    0
                    vectors)
            0)]
      ;; COSMOS-SAFE and BYTE-EXACT (reviews V2/V3-barrier): the flush above offers
      ;; the WHOLE map when the digest differs or a topos is missing, so a present
      ;; topos with DIFFERENT bytes THROWS instead of being silently skipped — and
      ;; an unchanged cache costs one manifest read and no vector I/O.
      (edn/save-sidecar!
       path
       (cond-> {:format  (if durable 3 2)
                :ann     (dissoc (get-in state [:noema :ann]) :vecmap)
                :model   (get-in state [:noema :model])}
         (seq vectors) (assoc :models (vec (sort (keys vectors))))
         (not durable) (assoc :vectors vectors)
         fresh? (assoc :zetesis (zetesis/persistable index))
         ;; F22: the truncation verdict is derived data ABOUT the vectors, so it
         ;; rides with them: an assessed corpus must not be presented as fully
         ;; indexed after a restart
         (seq (get-in state [:noema :truncation]))
         (assoc :truncation (get-in state [:noema :truncation]))))
      appended)))

(defn- refresh-artifact!
  "After a durable write, re-derive the serving artifact from the cosmos that was
  just persisted — but ONLY for a session that BOOTED metadata. That is exactly
  what the guard tests: a `[:enfilade :path]` and `[:enfilade :origin] :metadata`
  (plus a cosmos to write). It does NOT test whether the artifact exists on disk,
  and it deliberately does not: `:origin :metadata` is only ever set together with
  `:enfilade` itself, which `build-state` only builds when it LOADED an artifact
  at boot — so the artifact existed then, and if it has been removed since,
  `se/build-from-cosmos!` recreates it, which is the right answer for a session
  that must leave a current artifact behind. (An existence check would SKIP the
  refresh precisely when the artifact went missing, leaving the next metadata boot
  to heal instead — harmless, but pointless.)

  Why refresh at all: a metadata boot serves reads and the authority GATE from the
  artifact, so a session that writes must leave it current or the next metadata
  session is blind (and used to destroy what it could not see). A full-mode
  session leaves the artifact to the next full boot, which rebuilds it.
  `kosmos` is the value that reached the durable store — so the artifact and the
  store agree, never one ahead of the other."
  [state-ref kosmos]
  (let [{:keys [path origin]} (:enfilade @state-ref)]
    (when (and path (= :metadata origin) (some? kosmos))
      (se/build-from-cosmos! path kosmos))))

(defn persist-cosmos!
  "Flushes the CURRENT cosmos through the configured backing store, and keeps the
  serving ARTIFACT in step with it (`refresh-artifact!`) so the artifact is never
  behind the durable store — a metadata boot reads the grants it serves from that
  artifact. Returns nil when no store is configured (session-only mode).

  Public because the surface's materialize-with-write read path persists through
  it; every OTHER write goes through `apply-write!`."
  [state-ref]
  (when-some [s (:store @state-ref)]
    ;; A CAS STORE MAKES THE BARRIER A WRITE LIKE ANY OTHER. Plain save! advanced the generation and told
    ;; nobody: after kb_persist the session's :version was stale, and the NEXT write in the same session was
    ;; refused {:conflict {:expected G :actual G+1}} (reproduced 2026-12-20, row 68d786c2). Commit against the
    ;; session's :version and adopt the new generation; a conflict here is surfaced, never ignored.
    (if (satisfies? scas/CasStore s)
      (let [v  (or (:version @state-ref) 0)
            cr (scas/cas-save! s (:cosmos @state-ref) v)]
        (if (= :ok (:status cr))
          (do (mutate! state-ref #(assoc % :version (:generation cr)))
              (refresh-artifact! state-ref (:cosmos @state-ref)))
          (throw (ex-info "kb_persist refused: the store generation moved"
                          {:conflict {:expected (:expected cr) :actual (:actual cr)}}))))
      (do (store/save! s (:cosmos @state-ref))
          (refresh-artifact! state-ref (:cosmos @state-ref))))))

;; --- the flusher ---------------------------------------------------------------

(defn flush-pending!
  "Persists a queued dirty cosmos and clears the queue — but only if nothing
  NEWER arrived while saving (identity check against `expected`, which
  defaults to the queue's current head): a write landing mid-flush stays
  dirty for the next cycle. Returns true when a flush happened."
  ([state-ref]
   (when-some [pending (:dirty-cosmos @state-ref)]
     (flush-pending! state-ref pending)))
  ([state-ref expected]
   (store/save! (:store @state-ref) expected)
   ;; the artifact follows the value that actually reached the store, so the two
   ;; agree — never one ahead of the other
   (refresh-artifact! state-ref expected)
   (mutate! state-ref #(if (identical? (:dirty-cosmos %) expected)
                         (dissoc % :dirty-cosmos)
                         %))
   true))

(defn- start-flusher!
  "Debounced mode's background drain (audit C9): every debounce interval,
  persist whatever writes are queued. Failures log loudly and retry next
  cycle — the dirty queue IS the durability ledger."
  [state-ref {:keys [persist-debounce-ms]}]
  (future
    (try
      (loop []
        (Thread/sleep (long persist-debounce-ms))
        (when-some [_ (:dirty-cosmos @state-ref)]
          (try
            (flush-pending! state-ref)
            (catch Exception e
              (binding [*out* *err*]
                (println "kb auto-flush failed (will retry):" (.getMessage e)))
              (flush))))
        (recur))
      (catch InterruptedException _ nil))))

(defn start-workers!
  "Starts the debounced drain when the deployment asked for it. Idempotent: the
  running flusher is recorded in state. (The background EMBEDDER is not started
  here: its cycle drives the read path's `ensure-index!`/`ensure-vectors!`, which
  stay in the surface, so `mcp/maybe-start-embedder!` remains its entry point.)"
  [state-ref]
  (let [{:keys [persist-mode]} @state-ref]
    (when (= "debounced" persist-mode)
      (when-not (:flusher @state-ref)
        (let [fut (start-flusher! state-ref @state-ref)]
          (mutate! state-ref #(assoc % :flusher fut)))))))

;; --- which record a write produced ---------------------------------------------

(defn write-subjects
  "The topoi a demiourgia write names as the record(s) it produced — the
  addresses its delegation chain is filed under. An op that moves an edge files
  under the local end it leaves from; an op that produces no record (an export)
  files nothing."
  [op result]
  (let [ks (case op
             :hyle.admit          [:topos]
             :ekdosis.fork        [:child]
             :syntagma.compose    [:topos :stable]
             :syntagma.adopt      [:record :edition]
             :methexis.transclude [:methexis-topos]
             :links.link          [:from]
             :links.unlink        [:from]
             nil)]
    (into #{} (filter topos/valid?) (keep #(get result %) ks))))

(defn ledger-row
  "One WAL row for a demiourgia write: `{:op :args}`, plus the delegation chain of
  a GRANTED write and the instant the write happened.

  `:at` (when present) is WHEN this event entered this universe. It is read back by
  replay so the admission RECORD in the cosmos index can be rebuilt from the log —
  a replayed row re-applies its OWN instant, never the replay's clock. A row without
  `:at` (a legacy ledger) keeps its old exact shape and stamps nothing: a fabricated
  history is worse than a missing one.

  `record-authority` runs in this adapter AFTER the op, so a row of `{:op :args}` alone
  re-runs the op and NOT the stamp — the record came back from a restart with no
  authority, in the one mode chosen for durability. The row carries the chain and
  replay re-applies it; the record ADDRESSES are re-derived from the replayed result
  (`write-subjects`), so nothing is duplicated."
  ([op arguments authority] (ledger-row op arguments authority nil))
  ([op arguments authority at]
   (cond-> {:op op :args arguments}
     authority (assoc :authority authority)
     at        (assoc :at at))))

(def ^:private ^java.time.format.DateTimeFormatter admission-format
  "FIXED-WIDTH UTC, because the ordering is a string sort: `Instant/toString` varies
  its precision (`.5Z` sorts BELOW `Z`), which would silently misorder admissions."
  (-> (java.time.format.DateTimeFormatter/ofPattern "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'")
      (.withZone java.time.ZoneOffset/UTC)))

(defn- admission-instant
  "The ISO-8601 instant a write is admitted at — the ONE place this adapter reads a
  clock. `:at` (a test/replay seam) wins; else the state's `:clock` fn; else the wall
  clock. Tests inject a clock so no assertion depends on the machine's time."
  [state-ref spec]
  (if-some [at (:at spec)]
    at
    (let [clock (or (:clock spec) (:clock @state-ref) #(java.time.Instant/now))
          now   (clock)]
      (if (string? now) now (.format admission-format ^java.time.Instant now)))))

(defn materialize-subjects
  "The record a materializing resolve produces: the WINDOW ROOT's bare topos —
  one entry per materialize, not one per merged remote piece (P1's koine
  provenance already records the per-piece fetch and who asked for it)."
  [res]
  (let [t (:topos (ref/parse (:root (:result res))))]
    (if (topos/valid? t) #{t} #{})))

(defn replay-row
  "One ledger row replayed onto `k`: the op, the admission RECORD of the pieces it
  produced, and — when the row carries it — the delegation chain of the granted write
  (`ledger-row`). `record-authority` runs in this adapter AFTER the op in the LIVE
  path, so replaying `{:op :args}` alone would bring the record back WITHOUT its
  authority; the record addresses come from the replayed result, the same derivation
  the live path uses. `:at` re-applies the instant the write ACTUALLY happened, so a
  recovered store keeps its history instead of claiming everything arrived at boot."
  [k r]
  (let [{:keys [status kosmos result]} (dem/handle k {:op (:op r) :args (:args r)})]
    (if (= status :ok)
      (let [subjects (write-subjects (:op r) result)]
        (cond-> kosmos
          (and (:at r) (seq subjects)) (c/mark-admitted (:at r) subjects)
          (:authority r)               (grant/record-authority (:authority r) subjects)))
      k)))

(defn durable-cosmos
  "The DURABLE truth of this server's cosmos: the backing store's snapshot plus
  the ledger rows replayed over it — exactly what a full-mode boot restores, and
  the source a WRITE must start from. nil when no store is configured (then the
  serving artifact is the only truth there is).

  E7's promotion used to rebuild the session cosmos from the enfilade ARTIFACT,
  which is a READ derivative: its link indexes are empty by design, it carries no
  side maps (`:koine` provenance, `:authority` chains) and it can be older than
  the durable store. Persisting such a cosmos over the base EDN is what destroyed
  links and grants; taking the durable truth fixes it at the root."
  [s]
  (when (some? s)
    (let [base (store/restore s)
          rows (when (satisfies? jw/WriteAhead s) (jw/journal-tail s))]
      (jw/replay base rows replay-row))))

;; --- the write -----------------------------------------------------------------

(defn- ok
  "The plain success result. `:persisted`/`:version` are added ONLY when the
  durable branch produced them — a session-only or export write has neither,
  exactly as the MCP response never claimed them there."
  ([result authority]
   (cond-> {:status :ok :result result}
     authority (assoc :authority authority)))
  ([result authority persisted version]
   (cond-> {:status :ok :result result :persisted persisted :version version}
     authority (assoc :authority authority))))

(defn apply-write!
  "Apply ONE demiourgia write and run the whole durability discipline.

  `spec`: `:op` (the DEMIOURGIA op — `:hyle.admit`, `:links.link`, … — NOT the
  surface's tool name), `:arguments` (the demiourgia args, with `:defer`/
  `:if-match` still on them), `:authority` (the delegation chain of a GRANTED
  call, else nil).

  demiourgia validates against the CURRENT cosmos and returns a new one; we swap
  it into the ref so the write persists for the session. Durability then depends
  on KB_PERSIST_MODE (audit C9):
    eager     synchronous flush here; :persisted true on success
    manual    never flushed here; :persisted false until the barrier
    debounced queued via :dirty-cosmos; the background drain flushes within
              the debounce window
  A failed EAGER flush is an honest error. \"defer\": true forces the queued path
  in any mode. \"if-match\": N enables optimistic concurrency (audit S8): a stale
  counter refuses the write with a `:conflict` cause; successful writes return
  the bumped `:version`.

  Returns a PLAIN map: `{:status :ok :result r}` plus `:persisted`/`:version`
  exactly when the durable branch produced them, and `:authority` when the call
  was granted; or `{:status :error :cause …}` plus `:version`/`:note` where the
  surface has always carried them. `:persisted` means `true` flushed here,
  `false` queued for the barrier or the drain."
  [state-ref {:keys [op arguments authority] :as spec}]
  ;; E7 write promotion: metadata mode is read-only ONLY until the first
  ;; write. That write materializes the whole universe from the durable
  ;; blocks (~one block-read pass; the base EDN is never consulted), swaps
  ;; the session to full mode, and the normal write path takes over. The
  ;; window cosmos can therefore never be snapshot-flushed - promotion
  ;; happens BEFORE any demiourgia runs.
  (when (metadata-mode? state-ref)
    (let [{:keys [path metas]} (get @state-ref :enfilade)
          ;; E7: the session stops being read-only here, so it starts from the
          ;; DURABLE truth — the base EDN plus the ledger, exactly what a full
          ;; boot restores. Materializing from the serving ARTIFACT instead (the
          ;; old behaviour) rebuilt the cosmos from a read derivative: empty link
          ;; indexes, no `:koine`/`:authority` side maps, and whatever the
          ;; artifact had not caught up on — and the next persist wrote that over
          ;; the base EDN, destroying links and grants. The artifact remains the
          ;; READ path; it is never the write path's source.
          kosmos  (or (durable-cosmos (:store @state-ref))
                      (let [digests (vec (sort (keys metas)))]
                        (binding [*out* *err*]
                          (println "metadata mode: write promotion - materializing"
                                   (count digests) "pieces from blocks"
                                   "(no store configured: the artifact is the only truth)"))
                        (md/window-cosmos path digests)))
          _       (binding [*out* *err*]
                    (println "metadata mode: write promotion -"
                             (if (:store @state-ref)
                               "from the durable store (base EDN + ledger)"
                               "as above")))]
      (mutate! state-ref #(-> %
                              (assoc :cosmos kosmos)
                              (assoc-in [:enfilade :mode] :full)
                              ;; index now rebuildable from the live cosmos:
                              ;; drop the artifact-seeded cache so the next
                              ;; search re-derives with correct identity
                              (dissoc :zetesis)))))
  (let [if-match  (as-long (:if-match arguments))
        defer?    (true? (:defer arguments))
        arguments (dissoc arguments :defer :if-match)
        current-version (or (:version @state-ref) 0)
        conflict? (and (some? if-match) (not= if-match current-version))
        outcome   (when-not conflict?
                    (dem/handle (:cosmos @state-ref) {:op op :args arguments}))]
    (cond
      conflict?
      {:status :error
       :cause  {:conflict {:expected if-match
                           :actual   current-version}}
       :version current-version}

      (not (= :ok (:status outcome)))
      {:status :error
       :cause  (:cause outcome)
       :version current-version}

      :else
      (let [{:keys [result kosmos]} outcome
            at       (admission-instant state-ref spec)
            subjects (write-subjects op result)
            ;; ADMISSION TIME: recorded ONCE per piece the write produced, outside
            ;; every digest (a side map in the cosmos VALUE, never in a piece), and
            ;; first-write-wins so a re-admission does not move it. It rides the same
            ;; subject derivation as the authority chain below — one definition of
            ;; "the records this op produced".
            kosmos   (cond-> kosmos
                       (seq subjects) (c/mark-admitted at subjects))
            ;; P2: the delegation chain is filed ON the record the write
            ;; produced, before anything is persisted — so the snapshot, the CAS
            ;; value and the response all describe the same write.
            kosmos   (if authority
                       (grant/record-authority kosmos authority subjects)
                       kosmos)
            s             (:store @state-ref)
            wal?          (:wal @state-ref)
            cas-journal?  (and wal? (some? s) (satisfies? jw/CasWriteAhead s))
            cas-snapshot? (and (not wal?) (some? s) (satisfies? scas/CasStore s))
            export?       (= op :cosmos.export)]
        (cond
          ;; R8: CAS store — commit against the store generation BEFORE
          ;; touching session state, so a refused write never lands locally.
          (and cas-snapshot? (not export?))
          (let [cr (scas/cas-save! s kosmos current-version)]
            (if (= :ok (:status cr))
              (do (mutate! state-ref #(-> %
                                          (assoc :cosmos kosmos)
                                          (assoc :version (:generation cr))))
                  ;; the CAS snapshot is durable: the artifact follows it
                  (refresh-artifact! state-ref kosmos)
                  (ok result authority true (:generation cr)))
              {:status :error
               :cause  {:conflict {:expected (:expected cr)
                                   :actual   (:actual cr)}}
               :version current-version}))

          (and cas-snapshot? export?)
          (ok result authority)

          ;; R8: CAS journal — the append is the write; the generation check
          ;; happens before any session state changes.
          (and cas-journal? (not export?))
          (let [cr (jw/cas-journal-append! s current-version
                                           (ledger-row op arguments authority at))]
            (if (= :ok (:status cr))
              (do (mutate! state-ref #(-> %
                                          (assoc :cosmos kosmos)
                                          (assoc :version (:generation cr))
                                          (update :wal-pending (fnil inc 0))))
                  ;; the LEDGER row is the durable record here, and the artifact
                  ;; follows the cosmos that row describes
                  (refresh-artifact! state-ref kosmos)
                  (let [checkpoint-now?
                        (and (= "eager" (get @state-ref :persist-mode "eager"))
                             (>= (or (:wal-pending @state-ref) 0)
                                 (or (:wal-max-ops @state-ref) 1000)))]
                    (when checkpoint-now?
                      (persist-cosmos! state-ref)
                      (jw/journal-truncate-through! s (:version @state-ref))
                      (mutate! state-ref #(assoc % :wal-pending 0))))
                  (ok result authority true (:version @state-ref)))
              {:status :error
               :cause  {:conflict {:expected (:expected cr)
                                   :actual   (:actual cr)}}
               :version current-version}))

          (and cas-journal? export?)
          (ok result authority)

          :else
          (do
            (mutate! state-ref #(-> %
                                    (assoc :cosmos kosmos)
                                    (update :version (fnil inc 0))))
            (cond
              ;; no backing store: session-only, response shape unchanged
              (nil? (:store @state-ref))
              (ok result authority)

              ;; R4-WAL: append one ledger row instead of rewriting a snapshot;
              ;; checkpoints happen on policy (eager thresholds, barriers).
              (:wal @state-ref)
              (do (when-not export?
                    (jw/journal-append! (:store @state-ref)
                                        (merge {:gen (:version @state-ref)}
                                               (ledger-row op arguments authority at)))
                    (mutate! state-ref #(update % :wal-pending (fnil inc 0)))
                    (refresh-artifact! state-ref kosmos))
                  (let [checkpoint-now?
                        (and (not export?)
                             (= "eager" (get @state-ref :persist-mode "eager"))
                             (>= (or (:wal-pending @state-ref) 0)
                                 (or (:wal-max-ops @state-ref) 1000)))]
                    (when checkpoint-now?
                      (persist-cosmos! state-ref)
                      (jw/journal-truncate-through! (:store @state-ref)
                                                    (:version @state-ref))
                      (mutate! state-ref #(assoc % :wal-pending 0))))
                  (ok result authority true (:version @state-ref)))

              ;; eager mode + no per-call defer + no WAL: whole-snapshot C1 path
              (and (not defer?) (= "eager" (get @state-ref :persist-mode "eager")))
              (try
                (persist-cosmos! state-ref)
                (ok result authority true (:version @state-ref))
                (catch Exception e
                  {:status :error
                   :cause  {:persist-failed (internal-error-message e)}
                   :note   "write applied in session memory only"}))

              ;; debounced/manual/defer: queue for the drain or the barrier
              :else
              (do (mutate! state-ref #(assoc % :dirty-cosmos kosmos))
                  (ok result authority false (:version @state-ref))))))))))

;; --- the barrier ---------------------------------------------------------------

(defn- process-id
  "Best-effort process identity for the durability line (`pid@host`), or nil when
  the platform cannot answer."
  []
  (try (.getName (java.lang.management.ManagementFactory/getRuntimeMXBean))
       (catch Throwable _ nil)))

(defn- session-name
  "The SEAT that made the write, when the environment says so.

  `OPENRIG_SESSION_NAME` is present in every rig seat's environment and is
  exactly what a forensics pass needs: a pid is COLD by the time anyone reads the
  log (pid 2879576 says nothing about which seat booted it). An absent value
  prints `unknown` — never a guess, and never another process's identity. A state
  may carry `:env` (build-state's documented test seam), which is how this is
  testable without mutating the JVM's environment."
  [state]
  (let [env (or (:env state) (System/getenv))
        n   (not-empty (str (get env "OPENRIG_SESSION_NAME")))]
    (or n "unknown")))

(defn- note-persist!
  "ONE stderr line per barrier — the durability ACT, not each fill chunk.

  F51 (docs/DOGFOOD.md): an unattributed write of the derived store took six
  seats 25 minutes to exclude themselves from, with artifacts, because nothing
  recorded the act. The writer was never the defect; the OBSERVER was. This names
  the model, the slot count, how many vectors the flush APPENDED (0 = a no-op),
  which store the sidecar belongs to (the tier is shared across cosmoi), which
  tier holds the bytes, the process and the SEAT, so the next such write is
  attributable from the log alone. Stderr only: no response shape changes and
  nothing here can carry payload text."
  [state scope appended]
  (let [{:keys [model vectors tier]} (:noema state)
        slots   (reduce + 0 (map count (vals vectors)))
        durable (boolean (and tier (vectier/durable? tier)))]
    (binding [*out* *err*]
      (println (str "kb: persist " (name scope)
                    " model=" (or model "none")
                    " slots=" slots
                    " appended=" (or appended 0)
                    " tier=" (if durable "durable" "memory")
                    " cosmos=" (or (get-in state [:noema :sidecar-path]) "none")
                    " pid=" (or (process-id) "unknown")
                    " session=" (session-name state)
                    " at=" (java.time.Instant/now))))))

(defn barrier!
  "The explicit durability barrier in every mode: flush the CURRENT cosmos
  through its store when configured, and persist the derived-data sidecar
  (vectors + ANN graph) beside the cosmos when a :sidecar-path is set — one
  barrier covers both layers. Errors only when NEITHER layer is configured.

  Plain result (the surface wraps it): `{:status :ok :persisted true}`, or
  `{:status :ok :persisted true :scope :sidecar-only}` in metadata mode, or
  `{:status :error :cause …}`."
  [state-ref]
  ;; E6: metadata mode persists the DERIVED sidecar only (vectors/zetesis/
  ;; ANN) - the :cosmos in the ref is a per-query window; snapshot-flushing
  ;; it would overwrite the base artifact with an empty universe.
  (if (metadata-mode? state-ref)
    (if (nil? (get-in @state-ref [:noema :sidecar-path]))
      {:status :error
       :cause  :no-sidecar-configured}
      (try
        (let [appended (persist-sidecar! @state-ref)]
          (note-persist! @state-ref :sidecar-only appended))
        {:status :ok :persisted true
         :scope  :sidecar-only}
        (catch Exception e
          {:status :error
           :cause (internal-error-message e)})))
    (if (and (nil? (:store @state-ref))
             (nil? (get-in @state-ref [:noema :sidecar-path])))
      {:status :error
       :cause :no-store-configured
       :hint "set KB_COSMOS to back this server with a store"}
      (try
        (persist-cosmos! state-ref)
        ;; R4-WAL: a successful snapshot checkpoints the ledger through the
        ;; generation it covers - journal and base can never disagree here.
        (when (:wal @state-ref)
          (jw/journal-truncate-through! (:store @state-ref)
                                        (or (:version @state-ref) 0))
          (mutate! state-ref #(assoc % :wal-pending 0)))
        (mutate! state-ref #(if (identical? (:dirty-cosmos %) (:cosmos %))
                              (dissoc % :dirty-cosmos)
                              %))
        (let [appended (persist-sidecar! @state-ref)]
          (note-persist! @state-ref :barrier appended))
        {:status :ok :persisted true}
        (catch Exception e
          {:status :error
           :cause (internal-error-message e)})))))
