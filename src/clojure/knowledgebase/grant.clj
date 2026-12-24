(ns knowledgebase.grant
  "P2: GRANTS — who may do what on the local MCP surface.

  A grant is an ordinary PIECE of kind `:grant`, admitted through the validated
  write surface (`kb_admit`, superseded with `kb_fork`). It is therefore
  content-addressed, citable, enumerable and superseded like every other record:
  **revocation is a fork, not a flag flip**. An in-force grant is one that is
  still a LEAF of its lineage — a forked ancestor is an alternative, exactly as
  for every other piece in this cosmos.

      {:kind :grant
       :payload    {:grantee \"ada/scribe\"   ; the principal that SIGNS (Q5)
                    :target  \"local\"        ; the surface
                    :verbs   [\"read\" \"write\"]}
       :demiourgos {:name \"ada\"}}          ; the operator that issued it

  ## Honest scope — this is policy, and its provenance is operator-local

  A grant is NOT signed, and it is not a credential. `identity/sign-request`
  (identity.clj:353-362) signs exactly one thing — the canonical REQUEST line
  (identity.clj:301-344) — and nothing else in the tree can sign arbitrary
  bytes; the server holds no private key at all (`store/principals.clj:31`:
  \"The server never holds a private key: it only verifies\"). A canonical grant
  encoding plus a signature over it plus a receiver-side check would therefore
  be unverifiable by anyone but us today (there is no push path — revocation is
  pull-side, koine-permission-model.md M4), i.e. a half-signature. So grants are
  OPERATOR-LOCAL records, the same honesty pattern as the operator-declared
  peer trust tier (`koine.clj:107-137`): what they buy is that a grant is
  admitted by a call whose actor P1 has already verified, and that the decision
  is explicit, testable and revocable by superseding. What is DID buy
  cryptographically is the ADMISSION: when principals are configured, the
  operator's signature commits (via the args digest) to the grant's bytes —
  named as deferred work in docs/research/identity-model.md §8 P2.

  ## The two verbs

  `:read` and `:write`, and they are defined by ONE classifier the tree already
  owns — `mcp/mutating-call?`: `:write` is every call that mutates the served
  cosmos (the demiourgia content writes plus `kb_resolve {materialize: true}`),
  `:read` is every other call. A `:read`-only grant cannot write, and nothing
  else can either.

  Evaluation is PER GRANTEE and deny-by-default: once a cosmos holds a grant in
  force, every call must be held by a grant naming the actor that signed it, and
  an actor with no grant holds nothing. The gate itself does not exist until a
  grant does, which is what keeps the P1 (and dev) semantics byte-identical."
  (:require [clojure.string :as str]
            [knowledgebase.cosmos :as c]))

(def kind
  "The piece `:kind` a grant carries."
  :grant)

(def local-target
  "The only surface P2 gates: the served cosmos, reached through the local MCP
  tools. A cross-cosmos grant target is a later slice."
  "local")

(def verbs
  "The verb axis. Two verbs, both classified by `mcp/mutating-call?`."
  #{:read :write})

(defn- glyph
  "A wire or EDN spelling of a name, as a string; anything else is nil."
  [x]
  (cond
    (string? x)  x
    (keyword? x) (name x)
    (symbol? x)  (name x)
    :else        nil))

(defn kind?
  "True when a `:kind` VALUE names a grant. Both spellings are recognised — the
  wire (JSON) delivers `\"grant\"` and demiourgia stores the keyword — so this
  predicate answers the same before and after that normalisation, and it can be
  asked of a spine META slice (`{:kind … :demiourgos … :edition-of …}`), which
  carries no payload."
  [k]
  (= "grant" (glyph k)))

(defn grant?
  "True when `piece` is a grant record."
  [piece]
  (and (map? piece) (kind? (:kind piece))))

;; --- parsing a grant record ---------------------------------------------------

(defn- named
  "A glyph that actually names something: a non-blank string, else nil."
  [x]
  (let [g (glyph x)]
    (when-not (str/blank? (str g)) g)))

(defn- verb-of
  "The verb a glyph names, or nil. An unknown glyph is REFUSED by `parse` rather
  than dropped: a typo must not silently widen a grant."
  [x]
  (let [v (some-> (glyph x) str/lower-case keyword)]
    (when (contains? verbs v) v)))

(defn- bad [reason data]
  {:status :error :cause {:bad-grant (assoc data :reason reason)}})

(defn parse
  "The validated grant a `:grant` piece carries.

      {:status :ok    :grant {:grantee <id> :target <s> :verbs #{:read …}}}
      {:status :error :cause {:bad-grant {:reason …}}}

  Both spellings parse — JSON delivers strings and arrays, EDN carries keywords
  and sets — and the stored payload keeps the caller's spelling; the gate
  normalizes on read. `:target` defaults to `local-target`. `:verbs` is
  REQUIRED — an absent one is a stub, not a grant — but may be EMPTY: a
  superseding record that grants nothing is the withdrawal case."
  [piece]
  (let [p (:payload piece)]
    (cond
      (not (map? p))
      (bad :not-a-map {:got p})

      (nil? (named (:grantee p)))
      (bad :bad-grantee {:got (:grantee p)})

      (and (some? (:target p)) (nil? (named (:target p))))
      (bad :bad-target {:got (:target p)})

      (nil? (:verbs p))
      (bad :missing-verbs {:got p})

      :else
      (let [vs      (:verbs p)
            vs      (cond (set? vs)        vs
                          (sequential? vs) vs
                          :else            [vs])
            unknown (remove verb-of vs)]
        (if (seq unknown)
          (bad :unknown-verb {:got (vec unknown) :known (vec (sort verbs))})
          {:status :ok
           :grant  {:grantee (named (:grantee p))
                    :target  (or (named (:target p)) local-target)
                    :verbs   (into #{} (keep verb-of) vs)}})))))

(defn- piece?
  "A wire-supplied PIECE: plain data with a dispatchable `:kind` — the same rule
  demiourgia's `piece-map?` applies, so this namespace only ever speaks about
  something that IS a piece. A missing or malformed `:piece` is demiourgia's to
  report (`:bad-piece`), not this namespace's."
  [x]
  (and (map? x) (let [k (:kind x)] (or (keyword? k) (string? k)))))

(defn check-admission
  "The refusal for a grant about to be admitted, else nil. A malformed grant
  must never land: the gate reads grants back out of the cosmos, so a record it
  cannot parse is a silent hole (skipped) rather than a lever.

  Two shapes are refused: a piece that does not parse (`:bad-grant`), and a
  `:grant` parent forked with a well-formed NON-grant piece — that would withdraw
  a grant by accident, when the deliberate spelling is a superseding grant with
  `:verbs []`."
  ([piece] (check-admission nil piece))
  ([parent piece]
   (cond
     (and (grant? parent) (piece? piece) (not (grant? piece)))
     {:bad-grant {:reason :not-a-grant
                  :got    (:kind piece)
                  :hint   "a grant is superseded by a grant; :verbs [] is the full withdrawal"}}

     (grant? piece)
     (let [r (parse piece)] (when (= :error (:status r)) (:cause r))))))

;; --- the grants in force ------------------------------------------------------

(defn imported-grant
  "The `:bad-grant` cause when an IMPORT would bring a grant into this cosmos, else
  nil. `pieces` is the `{topos piece}` map the adapter spells an import with
  (`:koine-pieces` on a link, the resolved window on a materialize).

  Authority records do NOT travel between cosmoi. A grant is a LOCAL statement
  about OUR callers, and the gate reads grants out of the served cosmos — so if a
  peer's bytes could put one there, that peer could mint a verb for one of our
  principals (or lock us out) simply by shipping a well-formed record whose
  `:grantee` names someone we know. Every import boundary therefore REFUSES the
  import, loudly and before anything lands; the same pieces stay visible through
  a report-only resolve, and a real right is established the intended way — by
  admitting a grant locally through the gate."
  [pieces]
  (when-some [[t _] (first (filter (fn [[_ p]] (grant? p)) pieces))]
    {:bad-grant {:reason :imported-grant
                 :topos  t
                 :hint   "a grant is admitted locally (kb_admit) and never imported; resolve report-only to inspect it"}}))

(defn in-force
  "Every grant currently in force in `cosmos`, topos-sorted.

  In force means a LINEAGE LEAF: a grant that has been superseded (forked) is an
  alternative of its lineage, not the record, so it is out of force on the very
  next call — the same superseding rule every other piece obeys.

  A record whose payload does not parse grants NOTHING and is skipped: skipping
  keeps the posture deny-by-default, while guessing at a hand-edited record
  would be worse. Only the local admission path refuses such a piece loudly
  (`check-admission`); a cosmos that already holds one (imported from a peer,
  hand-edited) must still serve."
  [cosmos]
  (->> (c/topoi cosmos)
       (keep (fn [t]
               (let [p (c/hyle-at cosmos t)]
                 (when (and (grant? p) (empty? (c/alternatives-of cosmos t)))
                   (let [r (parse p)]
                     (when (= :ok (:status r))
                       (assoc (:grant r) :topos t)))))))
       vec))

(defn held-verbs
  "The verbs `grantee` holds on `target` — the union over the grants in force.

  AUTHORITY IS ADDITIVE: a second grant for the same grantee WIDENS what they
  hold and never narrows another in-force grant, so a fresh `:verbs []` record
  withdraws NOTHING. The way to withdraw a verb is to SUPERSEDE the grant that
  confers it (`kb_fork`), which is the same lever every other record has."
  [grants grantee target]
  (into #{}
        (comp (filter #(and (= grantee (:grantee %)) (= target (:target %))))
              (mapcat :verbs))
        grants))

(defn deciding-grant
  "The in-force grant that permits `need` for `grantee` on `target`, or nil."
  [grants grantee target need]
  (some #(when (and (= grantee (:grantee %))
                    (= target (:target %))
                    (contains? (:verbs %) need))
           %)
        grants))

(defn check
  "The authorization decision for ONE call, evaluated per grantee.

      {:status :ok    :grant <the in-force grant that permits it>}
      {:status :error :cause {:not-granted {...}}}

  `call`: `:op` (the tool name), `:requester` (the verified principal P1
  derived), `:on-behalf-of`, `:target`, `:needs` (`:read` or `:write`).

  The refusal is SELF-DESCRIBING and deliberately NOT `:insufficient-trust`,
  which the peer-tier link gate already owns with a different payload
  (`koine.clj:131-137`: `{:peer :required :link :held}`). One keyword, two
  meanings, is an ambiguous cause — a defect — so this gate names its own:
  `:not-granted`, carrying the op, the verb needed, the requester, its delegator,
  the target, what the caller holds, and `:required` — **the grant RECORD that
  would fix it, in the piece shape `kb_admit` takes**, so a refusal can be pasted
  straight in as the `piece` argument."
  [grants {:keys [op requester target needs on-behalf-of]}]
  ;; the grantee the gate MATCHES and the one it REPORTS must be one type (F17): a
  ;; caller's identity is a string at the boundary (`"anonymous"` on the dev path, a
  ;; principal id otherwise), and a stray keyword is coerced rather than silently
  ;; matching nothing.
  (let [grantee (some-> requester name)
        g       (when grantee (deciding-grant grants grantee target needs))]
    (if (some? g)
      {:status :ok :grant g}
      {:status :error
       :cause {:not-granted
               (cond-> {:op        op
                        :needs     needs
                        ;; the identity as the gate MATCHED it (a string), so a
                        ;; refusal never reports a type it could not have matched
                        :requester (or grantee requester)
                        :target    target
                        :held      (or (when grantee (held-verbs grants grantee target)) #{})
                        ;; `:grantee` is the SAME string the gate matches, so the
                        ;; record a refusal prints is one `kb_admit` can land and
                        ;; the next identical call is then HELD, not refused.
                        :required  {:kind    kind
                                    :payload {:grantee grantee
                                              :target  target
                                              :verbs   [(name needs)]}}}
                 (some? on-behalf-of) (assoc :on-behalf-of on-behalf-of))}})))

;; --- the delegation chain a granted call records -------------------------------

(defn authority-chain
  "The delegation chain one GRANTED call records on its write:

      {:actor \"ada/scribe\"        ; the verified principal that signed (P1)
       :kind :agent                ; what KIND of principal acted — see below
       :autonomy :interactive      ; an agent's self-declared autonomy
       :on-behalf-of \"ada\"        ; its delegator — only for an agent, as P1 does
       :authority \"<grant topos>\" ; the grant that permitted this call
       :verb :write}               ; which right was exercised

  `:actor` is the requester P1 DERIVED — never a caller's claim — and `:kind`
  comes from the same verified record, so an audit can tell an operator's act for
  itself from an agent's act for it (`minting-refusal` turns on exactly that
  distinction). `:on-behalf-of`, `:kind`, `:autonomy` and `:key-id` are each
  omitted when nil, so an actor that was never verified (the loopback dev path)
  still records the bare chain, exactly as every P1 provenance entry does it.

  `:key-id` is the VERIFIED key's fingerprint, and it belongs HERE — the
  server-assigned side map — and never in a piece: the `:default` identity recipe
  digests `(:key demiourgos)` when present (`dispatch.clj:28-33`), so a key placed
  in a piece's provenance would move that piece's address."
  [actor grant-topos need]
  (cond-> {:actor     (:requester actor)
           :authority grant-topos
           :verb      need}
    (:on-behalf-of actor) (assoc :on-behalf-of (:on-behalf-of actor))
    (:kind actor)         (assoc :kind (:kind actor))
    (:autonomy actor)     (assoc :autonomy (:autonomy actor))
    (:key-id actor)       (assoc :key-id (:key-id actor))))

(defn minting-refusal
  "The refusal when a VERIFIED non-operator principal would MINT authority —
  `kb_admit` or `kb_fork` of a grant — else nil. `op` is the tool that asked.

  **Why the rule exists.** Minting is a `:write` like any other, so without this
  an agent holding `:write` could fork its own operator's grant with `:verbs []`,
  leaving the operator holding NOTHING — and there is no in-band recovery, because
  admitting the grant that would fix it is itself a `:write`. Measured, not
  hypothesised: `an-agent-cannot-mint-authority` is that repro. The rule is the
  enforcement point for one of the maintainer's own requirements — that we be
  able, if we want, to ensure the pantokrator is human.

  **Why strict `:kind :operator`** and not 'operator, or an agent with
  `:autonomy :interactive`': `:autonomy` is SELF-DECLARED in the config file —
  `:interactive` is the operator's claim about its agent, not a property of the
  cryptography, so it proves nothing about who is driving. `:kind :operator` is a
  distinct CLASS instead: the model forbids `:on-behalf-of` on an operator
  (`identity/parse-principals`' `:on-behalf-of-on-operator`), so an operator
  record is one that cannot have been delegated to.

  An actor with NO `:kind` was never verified (the loopback dev path, where no
  principal is configured and the authority gate is inert anyway): the rule does
  not apply there, exactly as no other principal rule does."
  [op actor]
  (when (and (:kind actor) (not= :operator (:kind actor)))
    {:not-an-operator
     (cond-> {:principal (:requester actor)
              :op        op
              :kind      (:kind actor)
              :required  {:kind :operator}
              :hint      (str "a grant is minted by an OPERATOR; an agent's :write "
                              "is not the right to widen or withdraw the authority "
                              "it was given")}
       (some? (:on-behalf-of actor)) (assoc :on-behalf-of (:on-behalf-of actor))
       (some? (:autonomy actor))     (assoc :autonomy (:autonomy actor)))}))

(defn record-authority
  "Files `chain` under the topos of every record the write produced, in the
  cosmos's `:authority` side map. One record per write, keyed by the record's own
  address; a later write to the same address replaces it.

  The map lives on the COSMOS, never inside a piece: it is server-assigned
  provenance (a caller can never claim an authority by hand), it cannot disturb a
  piece's identity recipe, and `cosmos/merge-cosmoi` unions it like every other
  side map, so a materializing merge does not erase it."
  [cosmos chain topoi]
  (if (empty? topoi)
    cosmos
    (update cosmos :authority
            #(into (or % {}) (map (fn [t] [t chain])) topoi))))
