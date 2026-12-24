(ns knowledgebase.koine
  "F2a: the PURE core of Koine (κοινή) — cross-cosmos resolution.

  Koine is the shared tongue of allied cosmoi: the addressing and negotiation
  medium — global refs, the handler registry, policies, budgets — that lets
  independent cosmoi resolve each other's refs. (A federation — κοινόν — is many
  cosmoi, each named by a CosmosId (a 64-hex key-id).)
  A global ref `kosmos:<key-id>:<topos>` names a piece in another universe;
  a bare 64-hex topos stays LOCAL. This namespace turns a global ref into a
  WINDOW: a new cosmos value holding the local pieces plus the fetched remote
  pieces. The local value is never mutated — resolution and projection are
  pure functions from values to values (the wall-time budget reads a clock,
  injectable via `:clock`, the only non-deterministic input).

  No I/O lives here: handlers ARE the adapter seam. A network handler
  (`transport.koine`, F2c) implements `CosmosHandler` without this
  algorithm changing; `mem-handler` serves a plain cosmos value, for tests
  and for a local universe.

  ## Citing this file
  Cite SYMBOLS, not line ranges: this file's ranges have been renumbered by every
  edit above them, and its anchors have cost two passes already (`e097832` corrected
  eleven of them, five of which had drifted again by the next reading, one of them a
  correction that itself rotted within the day). A range that must be named gets an
  `as of koine.clj @ <rev>` label; a thing that exists gets its name.

  ## Window rewrite and provenance
  A fetched remote piece enters the window at its BARE TOPOS — never its
  `kosmos:`-prefixed key — because content addressing makes the topos the
  identity and the cosmos slot an origin, not part of the name. Where it came
  from lives in a `:koine` SIDE MAP on the window cosmos:

      {:koine {:root       <canonical global-ref>
               :requester  <identity>
               :on-behalf-of <delegator id | absent>
               :provenance {<bare-topos> {:from <key-id>
                                          :ref <global-ref>
                                          :fetched-at <ms>
                                          :policy <name>
                                          :requester <identity>
                                          :on-behalf-of <delegator id | absent>}}
               :refusals   {<ref> {:status :error :cause {...}}}}}

  The side map is separate on purpose: a piece is content-addressed, so
  writing provenance INTO it would change its identity. (Note: `cosmos/merge-cosmoi`
  UNIONS this side map per topos — an explicit merge of a window keeps its
  origins — while merging a window into a plain cosmos adds the key.)

  ## Requester identity
  Default `:anonymous`. It is threaded into every policy predicate and recorded
  on the result and in each provenance entry. The MCP edge supplies it: at P1 a
  VERIFIED Prosopon (`knowledgebase.identity`) replaces a self-declared string,
  and `:on-behalf-of` rides beside it for an agent. Signed requests/grants are
  the `knowledgebase.identity` slice; the pure core here takes the values as
  `:requester`/`:on-behalf-of` opts and stays I/O-free. (There is no HTTP
  requester header — the EDN facade has no requester concept at all.)

  ## Budgets — all five, each independently enforced
  `:depth` 16, `:fetches` 256, `:bytes` 8 MB, `:wall-ms` 2 s, `:handlers` 8 —
  the refusal names the budget by the SAME keyword the caller configures.
  Exhausting ANY one aborts the whole resolution LOUDLY with
  `{:status :error :cause {:budget-exceeded {:budget <kw> :limit n ...}}}` —
  never a silently truncated window. `:fetches` and `:bytes` bound payload
  materialization; structural metadata is free, but still bounded by depth,
  handlers and wall time.

  ## Transitive resolution
  Within the same budget envelope, resolution follows the GLOBAL refs of
  pieces it actually fetched: their structural pointers (`:source`,
  `:sequence`) and the handler's outward links. It is cycle/visited-guarded.
  A fetched piece's BARE refs name pieces inside its OWN universe and are NOT
  followed (F2a has no per-universe resolution context); they are left as-is.
  A ref that stays unresolved is annotated in the result's `:refusals` and is
  never fatal — EXCEPT the root ref, which must yield at least structural
  metadata and is refused loudly when it cannot.

  ## Policy
  Data-driven predicates on the handler — `{:name <kw> :payload <pred>
  :metadata <pred>}`. Each predicate receives `{:requester ... :ref ...
  :aspect :payload|:metadata ...}`. The settled default (`default-policy`)
  denies payload but allows structural metadata; a local cosmos publishes
  `allow-all-policy` (`local-handler`). A future access-policy layer extends
  the data without touching the algorithm.

  ## Verification — what a handler hands back is checked BEFORE it is admitted

  A handler is an ADAPTER, so a corrupt, hostile or merely older remote cosmos
  can answer at `topos` with bytes that do not derive it. Every fetched piece is
  therefore re-derived with the repo's single identity oracle
  (`dispatch/topos-of` — the same function `store/verify-cosmos!` uses at the boot
  boundary and `materialize-window` uses on a window). Failing verification is a
  TYPED refusal in `:refusals` `{:status :error :cause {<cause> …}}`, and the
  piece is NOT admitted, NOT given provenance and NOT followed:

    :topos-mismatch  derivation succeeded and named a DIFFERENT address
                     (`{:ref :key-id :topos :derived :kind}`)
    :unverifiable    derivation itself threw — a dependency the window does not
                     hold (`{:ref :key-id :topos :kind :why}`)

  The refused bytes still count against `:fetches` and `:bytes`: they crossed the
  wire, and a lying handler must not be able to buy a bigger budget. Only `:span`
  needs anything beyond the piece itself (its address renders the source), and a
  fetched piece's BARE refs are not followed, so a remote span whose source is
  not also in the window is `:unverifiable` rather than admitted on trust.

  ## Deferred
  Remote backlinks are DEFERRED: no remote broadcast or backlink traversal is
  built — a handler answers only a piece's OUTWARD links. `kb_resolve`, the
  read-only MCP diagnostic, is a LATER slice (F2b); nothing here is wired to
  MCP. Network handlers, DNS TXT discovery, signature verification and
  redirect/`:remote-cycle` reporting belong to F2c (they need the transport's own
  integrity checks)."
  (:refer-clojure :exclude [resolve])
  (:require [knowledgebase.cosmos :as c]
            [knowledgebase.dispatch :as d]
            [knowledgebase.ref :as ref])
  (:import (java.nio.charset StandardCharsets)))

;; --- policy as data ----------------------------------------------------------

(def allow-all-policy
  "Policy data allowing payload and metadata for every request — what an open
  universe publishes, and what a LOCAL cosmos uses (`local-handler`)."
  {:name     :allow-all
   :payload  (fn [_ctx] true)
   :metadata (fn [_ctx] true)})

(def default-policy
  "The settled default for a remote/global ref: DENY payload but ALLOW
  structural metadata (existence, kind, demiourgos, links), so discovery and
  citation work. Materialization is a separate permission."
  {:name     :default
   :payload  (fn [_ctx] false)
   :metadata (fn [_ctx] true)})

;; --- the trust axis (orthogonal to disclosure) -------------------------------
;;
;; DISCLOSURE (`:default` / `:allow-all` above) says what a peer may READ.
;; TRUST says what a peer may ASK FOR, and cross-cosmos LINK AUTHORING is an ACT
;; that lives here. The default is `:untrusted`; `:link` permits authoring a
;; syndesmos whose end is in that peer's cosmos. The two axes are ORTHOGONAL:
;; `:allow-all` never implies trusted. The tier is OPERATOR-DECLARED (config,
;; no cryptography); cryptographic verification of a peer's identity waits on
;; signing (F1 deferred it) — a shared bearer token is not identity.

(def link-trust-tiers
  "Ordered trust tiers for cross-cosmos link authoring: `:untrusted` < `:link`."
  [:untrusted :link])

(def default-link-trust
  "The tier a peer has without an explicit grant."
  :untrusted)

(defn link-trusted?
  "True when `tier` permits link authoring; anything below `:link` — including
  the default and an unknown tier — is refused."
  [tier]
  (>= (.indexOf ^java.util.List link-trust-tiers (or tier default-link-trust))
      (.indexOf ^java.util.List link-trust-tiers :link)))

(defn check-link-trust
  "The typed cause when `held` does not permit link authoring toward `peer`, else
  nil. Naming the peer and the REQUIRED tier keeps the refusal honest."
  [peer held]
  (when-not (link-trusted? held)
    {:insufficient-trust {:peer peer :required :link
                          :held (or held default-link-trust)}}))

;; --- handler protocol — the adapter seam -------------------------------------

(defprotocol CosmosHandler
  "The minimal surface the resolution algorithm needs from a remote cosmos.
  Implementable by a network adapter without the algorithm changing."
  (exists? [handler topos]
    "True when the cosmos holds a piece at `topos`.")
  (fetch [handler topos]
    "The piece at `topos`, or nil when absent.")
  (links-from [handler topos]
    "The refs this piece points at (its OUTWARD links).")
  (metadata [handler topos]
    "The structural slice {:kind :demiourgos :source :sequence :edition-of} of
    the piece at `topos`, or nil.")
  (policy [handler]
    "The access policy as data-driven predicates (see `default-policy`)."))

(defn- meta-slice
  "The structural metadata of a piece — the slots render/cite discovery needs,
  mirroring `store.metadata/metas-of`."
  [piece]
  (when piece
    (select-keys piece [:kind :demiourgos :source :sequence :edition-of])))

(defrecord InMemoryHandler [key-id cosmos access-policy]
  CosmosHandler
  (exists? [_ topos] (some? (c/hyle-at cosmos topos)))
  (fetch [_ topos] (c/hyle-at cosmos topos))
  (links-from [_ topos] (c/links-from cosmos topos))
  (metadata [_ topos] (meta-slice (c/hyle-at cosmos topos)))
  (policy [_] access-policy))

(defn mem-handler
  "An in-memory `CosmosHandler` over a plain cosmos value. `key-id` names the
  universe (optional: the registry key already does); `:policy` defaults to
  `default-policy`."
  ([cosmos] (mem-handler cosmos {}))
  ([cosmos {:keys [key-id policy] :or {policy default-policy}}]
   (->InMemoryHandler key-id cosmos policy)))

(defn local-handler
  "An in-memory handler for a LOCAL cosmos, which allows everything."
  ([cosmos] (mem-handler cosmos {:policy allow-all-policy}))
  ([key-id cosmos]
   (mem-handler cosmos {:key-id key-id :policy allow-all-policy})))

;; --- registry — a plain map --------------------------------------------------

(defn register
  "Adds `key-id -> handler` to the registry and returns it. The registry is a
  plain map; a CosmosId IS a key-id."
  [registry key-id handler]
  (assoc registry key-id handler))

(defn handler-for
  "The handler registered for `key-id`, or nil."
  [registry key-id]
  (get registry key-id))

;; --- budgets -----------------------------------------------------------------

(def default-budgets
  "The settled F2 budget envelope. Every key is independently enforced."
  {:depth    16
   :fetches  256
   :bytes    (* 8 1024 1024)
   :wall-ms  2000
   :handlers 8})

(def default-requester
  "No per-request identity: session-level, `\"anonymous\"` by default.

  A STRING, deliberately. The grant gate matches a grantee and REPORTS it in the
  same `:not-granted` refusal, so the two must be one type: while this was the
  keyword `:anonymous` the gate's `(when (string? requester) …)` never matched a
  dev-path caller, and the `:required` remedy it printed could not be satisfied
  (F17). A verified principal's id is a string too, so the boundary is uniform."
  "anonymous")

(def ^:private default-clock #(System/currentTimeMillis))

(defn piece-bytes
  "The serialized UTF-8 size of a piece — the quantity the bytes budget counts."
  [piece]
  (alength (.getBytes ^String (pr-str piece) StandardCharsets/UTF_8)))

;; --- structured failures -----------------------------------------------------

(defn- refusal [cause] {:status :error :cause cause})

(defn- refuse [state ref cause]
  (assoc-in state [:refusals ref] (refusal cause)))

(defn- budget-exceeded [budget limit actual ref]
  {:status :error
   :cause {:budget-exceeded (cond-> {:budget budget :limit limit :actual actual}
                              ref (assoc :ref ref))}})

;; --- verifying a fetched piece ------------------------------------------------

(defn- unverified-cause
  "The typed cause when `piece` does not live at `topos`, else nil.

  `ctx` is the verification cosmos: the pieces this resolution has already
  ADMITTED, so a `:span` can render its source (the one recipe that needs more
  than the piece itself). The oracle is `dispatch/topos-of`, never a second
  implementation of any recipe — a drift between this check and the boot
  boundary's would be worse than no check at all."
  [ctx ref key-id topos piece]
  (let [res (try
              {:derived (d/topos-of ctx piece)}
              (catch Exception e {:error e}))]
    (cond
      (some? (:error res))
      {:unverifiable {:ref     ref
                      :key-id  key-id
                      :topos   topos
                      :kind    (:kind piece)
                      :why     (.getMessage ^Exception (:error res))}}

      (not= topos (:derived res))
      {:topos-mismatch {:ref     ref
                        :key-id  key-id
                        :topos   topos
                        :derived (:derived res)
                        :kind    (:kind piece)}})))

;; --- discovering the refs a fetched piece points at --------------------------

(defn- global-target
  "The {:key-id :topos :ref} of a well-formed global ref, else nil."
  [r]
  (let [p (ref/parse r)]
    (when (= :global (:kind p))
      {:key-id (:key-id p) :topos (:topos p) :ref (ref/canonical p)})))

(defn- piece-pointer-refs
  "Structural pointers of a piece, mirroring `store.metadata/closure`."
  [piece]
  (case (:kind piece)
    :syntagma         (:sequence piece)
    (:methexis :span) [(:source piece)]
    nil))

(defn- followable-refs
  "The GLOBAL refs a fetched piece points at: its structural pointers plus its
  outward links. Bare refs stay inside the remote universe and are not followed."
  [piece links]
  (->> (concat (piece-pointer-refs piece) links)
       (filter ref/global?)
       (keep global-target)
       distinct))

;; --- the resolution algorithm ------------------------------------------------

(defn- finish
  "The algorithm ran to completion: the result, or a loud root failure when the
  root ref yielded neither a payload nor any structural metadata."
  [root requester on-behalf-of budgets state]
  (let [root-ref   (:ref root)
        root-topos (:topos root)
        resolved?  (or (contains? (:pieces state) root-topos)
                       (some? (get (:metadata state) root-topos)))]
    (if resolved?
      {:status :ok
       :result (cond-> {:root       root-ref
                        :requester  requester
                        :budgets    budgets
                        :pieces     (:pieces state)
                        :metadata   (:metadata state)
                        :links      (:links state)
                        :provenance (:provenance state)
                        :refusals   (:refusals state)
                        :stats      {:fetches  (:fetches state)
                                     :bytes    (:bytes state)
                                     :handlers (:used-handlers state)}}
                 ;; the delegation chain rides BESIDE the requester (Q5): the
                 ;; grant names the principal that signs, the audit wants both
                 (some? on-behalf-of) (assoc :on-behalf-of on-behalf-of))}
      {:status :error
       :cause (or (get-in state [:refusals root-ref :cause])
                  {:unresolved-global-ref {:ref      root-ref
                                           :key-id   (:key-id root)
                                           :topos    root-topos
                                           :reason   :unresolved}})})))

(defn- visit
  "Process one queued target: returns `{:state next-state [:enqueue targets]}`,
  or `{:abort error}` when a budget is exhausted. Metadata is checked before
  payload: without structural metadata the ref cannot even be located."
  [handler key-id topos ref depth requester on-behalf-of budgets clock start state]
  (let [pol   (or (policy handler) default-policy)
        ctx   {:requester requester :ref ref :key-id key-id :topos topos}
        state (-> state
                  (assoc :used-handlers (conj (:used-handlers state) key-id))
                  (update :links assoc topos (links-from handler topos)))]
    (if-not ((:metadata pol) (assoc ctx :aspect :metadata))
      {:state (refuse state ref {:policy-denied {:ref ref :key-id key-id :topos topos
                                                 :aspect :metadata
                                                 :policy (:name pol)}})}
      (let [m     (metadata handler topos)
            state (cond-> state m (assoc-in [:metadata topos] m))]
        (if-not ((:payload pol) (assoc ctx :aspect :payload))
          {:state (refuse state ref {:policy-denied {:ref ref :key-id key-id :topos topos
                                                     :aspect :payload
                                                     :policy (:name pol)}})}
          (let [now (clock)]
            (cond
              (> (- now start) (:wall-ms budgets))
              ;; the abort names the budget the OPERATOR configures — the same
              ;; keyword `default-budgets` and the MCP `budgets` schema use, as
              ;; the other four aborts do. A short alias here (`:wall`) would
              ;; leave a caller unable to map the refusal back to its knob.
              {:abort (budget-exceeded :wall-ms (:wall-ms budgets) (- now start) ref)}

              (> (inc (:fetches state)) (:fetches budgets))
              {:abort (budget-exceeded :fetches (:fetches budgets) (inc (:fetches state)) ref)}

              :else
              (let [piece  (fetch handler topos)
                    nbytes (+ (:bytes state) (if piece (piece-bytes piece) 0))]
                (if (> nbytes (:bytes budgets))
                  {:abort (budget-exceeded :bytes (:bytes budgets) nbytes ref)}
                  ;; the counters move for a REFUSED piece too: its bytes did
                  ;; cross the wire, so a lying handler cannot buy a larger
                  ;; budget by answering with unverifiable content.
                  (let [state (-> state (update :fetches inc) (assoc :bytes nbytes))
                        bad   (when piece
                                (unverified-cause (:context state) ref key-id topos piece))]
                    (if bad
                      {:state (refuse state ref bad)}
                      (let [ctx   (:context state)
                            state (assoc state :context (if piece
                                                          (c/admit ctx topos piece)
                                                          ctx))
                            state (cond-> state
                                    piece (assoc-in [:pieces topos] piece)
                                    piece (assoc-in [:provenance topos]
                                                    (cond-> {:from       key-id
                                                             :ref        ref
                                                             :fetched-at (clock)
                                                             :policy     (:name pol)
                                                             :requester  requester}
                                                      ;; present only for an agent, so a
                                                      ;; plain operator resolve keeps the
                                                      ;; provenance map it always had
                                                      (some? on-behalf-of)
                                                      (assoc :on-behalf-of on-behalf-of))))
                            kids  (when piece
                                    (map #(assoc % :depth (inc depth))
                                         (followable-refs piece (get (:links state) topos))))]
                        {:state state :enqueue kids}))))))))))))

(defn- resolve-closure
  [registry root requester on-behalf-of budgets clock]
  (let [start (clock)]
    (loop [queue [(assoc root :depth 1)]
           i     0
           seen  #{}
           state {:pieces {} :metadata {} :links {} :provenance {}
                  :refusals {} :used-handlers #{} :fetches 0 :bytes 0
                  ;; the verification cosmos: every piece ADMITTED so far, so a
                  ;; `:span` can render its source before we believe it
                  :context c/empty-cosmos}]
      (if (>= i (count queue))
        (finish root requester on-behalf-of budgets state)
        (let [{:keys [key-id topos ref depth]} (nth queue i)]
          (cond
            (contains? seen [key-id topos])
            (recur queue (inc i) seen state)

            (> depth (:depth budgets))
            (budget-exceeded :depth (:depth budgets) depth ref)

            :else
            (let [seen    (conj seen [key-id topos])
                  handler (handler-for registry key-id)]
              (cond
                ;; A registered entry whose source is STALE (an adapter may
                ;; carry `:stale` on a handler) is typed HERE, where causes are
                ;; minted: `store.koine` knows the path, the pure core owns the
                ;; refusal vocabulary. `:refusals` is the only place a custom
                ;; cause can surface without the core learning about files.
                (some? (:stale handler))
                (recur queue (inc i) seen
                       (refuse state ref {:stale-registry-entry (:stale handler)}))

                (nil? handler)
                (recur queue (inc i) seen
                       (refuse state ref {:unresolved-global-ref
                                          {:ref ref :key-id key-id :topos topos
                                           :reason :unknown-key-id}}))

                (> (count (conj (:used-handlers state) key-id)) (:handlers budgets))
                (budget-exceeded :handlers (:handlers budgets)
                                 (count (conj (:used-handlers state) key-id)) ref)

                (not (exists? handler topos))
                (recur queue (inc i) seen
                       (refuse state ref {:unresolved-global-ref
                                          {:ref ref :key-id key-id :topos topos
                                           :reason :absent}}))

                :else
                (let [outcome (visit handler key-id topos ref depth
                                     requester on-behalf-of budgets clock start state)]
                  (if-let [err (:abort outcome)]
                    err
                    (recur (into queue (:enqueue outcome)) (inc i) seen
                           (:state outcome))))))))))))

;; --- public resolution + projection ------------------------------------------

(defn resolve
  "Resolves `ref-string` (a global ref) through `registry` and returns

      {:status :ok    :result {:root :requester :budgets :pieces :metadata
                               :links :provenance :refusals :stats}}
      {:status :error :cause  {...}}

  `opts`: `:requester` (default `:anonymous`), `:on-behalf-of` (the delegator's
  id, when the requester is an agent; omitted from the result and from every
  provenance entry when nil), `:budgets` (shallow-merged over
  `default-budgets`), `:clock` (a 0-arg millisecond fn, default the system
  clock). PURE: the registry and every cosmos value it reads are untouched.
  Budgets and the root ref's own unresolvability are hard errors; unresolved
  transitive refs are annotated in `:refusals`."
  [registry ref-string {:keys [requester on-behalf-of budgets clock]
                        :or   {requester default-requester}}]
  (let [budgets (merge default-budgets budgets)
        clock   (or clock default-clock)
        parsed  (ref/parse ref-string)]
    (cond
      (= ::ref/invalid parsed)
      {:status :error :cause {:invalid-ref {:ref ref-string}}}

      (not= :global (:kind parsed))
      {:status :error :cause {:not-a-global-ref {:ref ref-string}}}

      :else
      (resolve-closure registry (global-target ref-string)
                       requester on-behalf-of budgets clock))))

(defn project-window
  "Projects a resolution onto `local-cosmos`: returns a NEW cosmos value holding
  the local pieces PLUS the remote pieces admitted at their BARE TOPOS, with the
  `:koine` side map (provenance + refusals + requester). PURE — the input
  cosmos is untouched. An errored resolution (a budget abort) cannot be projected
  honestly, so it is returned unchanged."
  [local-cosmos resolution]
  (if (= :error (:status resolution))
    resolution
    (let [{:keys [pieces provenance refusals requester on-behalf-of root]} (:result resolution)]
      (assoc (c/admit-all local-cosmos (sort-by key pieces))
             :koine (cond-> {:root       root
                             :requester  requester
                             :provenance provenance
                             :refusals   refusals}
                      (some? on-behalf-of) (assoc :on-behalf-of on-behalf-of))))))
