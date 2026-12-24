(ns knowledgebase.authority
  "The surface-neutral enforcement core: WHO a call is, and WHAT they may do.

  Extracted from `knowledgebase.mcp` (Phase A of the `cosmos` CLI plan) so a
  second surface — the owner's `cosmos` command — shares the gate instead of
  copying it. This namespace is **PURE**: it takes grants, the actor, the
  seen-set, the window and the transport as VALUES and performs no I/O and no
  state mutation. The surface supplies what the core cannot read (the served
  grants out of the artifact, the principals table, the fork parent) and wraps
  the plain `{:refusal <cause>}` results back into its own framing.

  What lives here, and why each is surface-neutral:

    - **P1, identity** — `strip-envelope`, `fresh-seen`, `record-nonce`,
      `transport-mismatch`, `envelope->request`, `effective-actor`: the envelope
      → canonical request rebuild and the actor derivation. `record-nonce` is the
      PURE half of the replay cache: it returns the new seen-map so the caller
      installs it (the MCP surface into its state-ref, the CLI into its session).
    - **the verb axis** — `mutating-call?`: it *is* the `:read`/`:write`
      classification the authority gate asks for, so the gate and the mutation it
      permits cannot drift apart.
    - **P2, authority** — `authority-gate`, `grant-admission-refusal`: the
      decisions. They decide; they do not read the artifact.
    - **the author rule (landed `a702b3a`)** — `author-slot`, `claimed-name`,
      `attribute-author`: with a verified principal, `:demiourgos` is DERIVED
      from the signer, or a claim that contradicts it is refused
      `:demiourgos-mismatch`. A second surface that re-implemented the gate
      WITHOUT this would re-open the hole the rule closes — which is why it is
      part of the extraction rather than left behind in the wrapper.

  Every refusal is a PLAIN cause map, never MCP framing: `{:unauthenticated …}`,
  `{:unverified-request …}`, `{:demiourgos-mismatch …}`, a `grant/check` cause
  or `grant/minting-refusal`'s `{:not-an-operator …}`. The surface wraps them."
  (:require [clojure.string :as str]
            [knowledgebase.grant :as grant]
            [knowledgebase.identity :as id]))

;; --- P1: identity — a VERIFIED Prosopon replaces the declared requester -------

(def envelope-key
  "The reserved tool-argument key carrying a signed request. Both spellings are
  recognised (cheshire keywordizes JSON object keys on the way in)."
  "_kb_request")

(defn strip-envelope
  "The tool arguments without the signed-request envelope — the exact map the
  caller signed as `args`. Stripping happens BEFORE any normalisation
  (`bounded-arguments`) or rewriting (`resolve-koine-link-arguments`), or the
  args digest could never match."
  [arguments]
  (dissoc arguments envelope-key :_kb_request))

(defn fresh-seen
  "The nonces still inside the acceptance window, as the set
  `identity/verify-request` takes. The cache is a map so it can be PRUNED, and
  the window is its only bound — a tighter bound would make replays possible
  again."
  [seen now window]
  (into #{} (comp (filter (fn [[_ ts]] (<= (- now ts) window))) (map key)) seen))

(defn record-nonce
  "The seen-map with `nonce-pair` recorded at `now`, pruned to the window. Pure:
  the caller installs the result (the MCP surface into its state-ref; the CLI
  into its own session). Only a request that already verified is recorded, so an
  unauthenticated forger can never fill the cache."
  [seen [principal nonce] now window]
  (-> (into {} (filter (fn [[_ ts]] (<= (- now ts) window)) seen))
      (assoc [principal nonce] now)))

(defn transport-mismatch
  "The typed cause when a signed request was minted for a different transport
  than this server is serving on. The transport is committed inside the
  signature, so a request minted for one channel must never verify on the other."
  [signed local]
  (when (and (keyword? signed) (keyword? local) (not= signed local))
    {:transport-mismatch {:signed signed :local local}}))

(defn envelope->request
  "The canonical request map a caller signed, rebuilt from the transport
  envelope. The signed `op` is the MCP TOOL NAME, so the internal Koine op
  vocabulary never crosses the wire; the signed `args` are the remaining tool
  arguments. `target` defaults to `-` (the local surface has none yet) and
  `on-behalf-of` to `-` (an operator acts for itself)."
  [tool-name arguments envelope]
  (let [e       (if (map? envelope) envelope {})
        text-of (fn [v fallback] (if (str/blank? (str v)) fallback (str v)))]
    {:principal    (:principal e)
     :on-behalf-of (text-of (:on-behalf-of e) "-")
     :op           tool-name
     :args         arguments
     :target       (text-of (:target e) "-")
     :nonce        (:nonce e)
     :timestamp    (:ts e)
     :transport    (let [t (:transport e)] (if (keyword? t) t (keyword (str t))))
     :signature    (:signature e)}))

(defn sign-envelope
  "The CLIENT-side twin of `envelope->request`: mint the `_kb_request` envelope a
  surface sends, so the `:ts`-vs-`:timestamp` mapping, the nonce and the clock
  live in ONE place (design §0 row 5). `private-key` signs the canonical request
  `verify-request` will rebuild; `arguments` must already be the exact tool
  arguments the transport will deliver (`:args`), because the signature commits
  to them — the transport owns the round trip, this owns the envelope.

  The envelope is keyed `:ts` (the wire spelling) and carries the concrete
  transport the signature commits to. `:on-behalf-of` defaults to `-` (an
  operator acts for itself) and `:target` to `-` (no local target)."
  [{:keys [principal on-behalf-of tool-name arguments target transport now nonce]}
   private-key]
  (let [req    {:principal    principal
                :on-behalf-of (or on-behalf-of "-")
                :op           tool-name
                :args         arguments
                :target       (or target "-")
                :nonce        nonce
                :timestamp    now
                :transport    transport}
        signed (id/sign-request req private-key)]
    {:principal    principal
     :on-behalf-of (or on-behalf-of "-")
     :target       (or target "-")
     :nonce        nonce
     :ts           (:timestamp signed)
     :transport    transport
     :signature    (:signature signed)}))

(defn materialize?
  "True when a `kb_resolve` call asks to MERGE the resolved window into the
  served cosmos — i.e. when it is really a WRITE. ONE definition, used both by
  `mutating-call?` (the identity gate) and by the surface's resolve tool (the
  mutation), so the classification and the mutation cannot drift apart."
  [arguments]
  (true? (:materialize arguments)))

(defn mutating-call?
  "True when a tool call MUTATES the served cosmos, i.e. when it must carry a
  verified principal once principals are configured. Two ways to mutate:

    - every `write-tool->op` tool (the demiourgia content writes), and
    - `kb_resolve` with `materialize: true`, which MERGES the resolved window
      into the served cosmos (`materialize-window!`) — a read-shaped tool with a
      write-shaped request. Report-only `kb_resolve` never touches the served
      cosmos and stays ungated.

  Deliberately NOT here: `kb_persist` (a flush of state that was already
  authorized when it was written) and `kb_embed` (derived vector data).

  `write-tool->op` is a VALUE (the surface owns the catalogue→op relation).
  `tool-name` is the signed op (a STRING — the MCP tool name / the CLI's wire
  op), so it is looked up in that same string-keyed map."
  [write-tool->op tool-name arguments]
  (boolean
   (or (some? (write-tool->op tool-name))
       (and (= tool-name "kb_resolve") (materialize? arguments)))))

(defn unauthenticated-cause
  "The plain cause for a MUTATING call that carried no signed envelope while
  principals are configured."
  [tool-name]
  {:unauthenticated {:op tool-name}})

(defn unverified-cause
  "The plain cause for a call whose envelope did not verify: the refusal names
  the op and carries the verifier's own typed `cause`."
  [tool-name cause]
  {:unverified-request {:op tool-name :cause cause}})

(defn effective-actor
  "Derives the actor for one tool call, and refuses a call it cannot attribute.
  Returns `{:actor {:requester … :on-behalf-of … :kind … :autonomy … :key-id …}
  :nonce [principal nonce] :now <sec> :window <sec>}` or `{:refusal <plain cause>}`.

  `opts`: `:principals` (id -> Prosopon), `:requester` (the DEV-PATH default),
  `:seen` (the ALREADY-PRUNED nonce set `verify-request` takes), `:window`,
  `:now` (epoch seconds), `:transport`, `:tool-name`, `:arguments`.

  With NO principals configured the session requester is returned unchanged (the
  dev path). With principals configured an ABSENT envelope is refused on a
  MUTATING call (`mutating-call?` — the content writes, plus
  `kb_resolve {materialize: true}`) and carried as `\"anonymous\"` on a genuinely
  read-only one, while a PRESENT envelope is always verified and a failure is
  ALWAYS refused — never silently downgraded.

  `:key-id` rides the actor: `attribute-author` compares a claimed `:key` against
  it, so dropping it would silently re-open the `:key` half of the author rule."
  [{:keys [principals requester seen window now transport tool-name arguments
           write-tool->op]}]
  (if (empty? principals)
    {:actor {:requester requester :on-behalf-of nil}}
    (let [envelope (or (get arguments envelope-key) (get arguments :_kb_request))]
      (if (nil? envelope)
        (if (mutating-call? write-tool->op tool-name arguments)
          {:refusal (unauthenticated-cause tool-name)}
          {:actor {:requester requester :on-behalf-of nil}})
        (let [req (envelope->request tool-name (strip-envelope arguments) envelope)
              bad (transport-mismatch (:transport req) transport)]
          (if bad
            {:refusal (unverified-cause tool-name bad)}
            (let [res (id/verify-request req
                                         {:principals principals
                                          :now        now
                                          :seen       seen
                                          :window     window})]
              (if (= :ok (:status res))
                {:actor {:requester    (get-in res [:result :principal :id])
                         :on-behalf-of (get-in res [:result :on-behalf-of])
                         ;; the KIND of principal that signed rides along: the
                         ;; audit chain records it, and minting authority is
                         ;; reserved for an operator (`grant/minting-refusal`)
                         :kind         (get-in res [:result :principal :kind])
                         :autonomy     (get-in res [:result :principal :autonomy])
                         ;; the VERIFIED key's fingerprint (the CosmosId key-id).
                         ;; It rides the ACTOR, never a piece: the `:default`
                         ;; recipe digests `(:key demiourgos)` when present
                         ;; (dispatch.clj:28-33), so a key in a piece's
                         ;; provenance would MOVE its address.
                         :key-id       (get-in res [:result :principal :key-id])}
                 :nonce [(:principal req) (:nonce req)]
                 :now   now
                 :window window}
                {:refusal (unverified-cause tool-name (:cause res))}))))))))

;; --- P2: grants — the authority model on any surface -------------------------
;;
;; P1 answers "who is this?". This answers "may they do this?" — per grantee,
;; against grants that are ordinary pieces (see `knowledgebase.grant`). The gate
;; is CONDITIONAL by construction: with no grant in force it does not exist, so
;; the P1 semantics (and the whole dev path) are untouched. Evaluated per call,
;; never cached, so a revocation by superseding is in effect on the very next
;; request.

(def gate-exempt-tools
  "Tools the GRANT gate must not demand a verb for, by design (F18).

    - `kb_persist` — a flush of state that was already authorized when it was
      WRITTEN (`mutating-call?`'s own note); gating the flush would make a
      durable write impossible to complete for the very caller who made it.
    - `kb_embed` — fills the derived vector cache; it mutates no content and
      reads no content a caller could not read with `:read` anyway.

  Both mutate DERIVED or served state, never content, which is exactly the
  distinction the gate exists to draw. Named here rather than folded into
  `mutating-call?` because that function classifies CONTENT mutations for the
  identity gate (P1); this is the AUTHORITY gate's exemption list (P2)."
  #{"kb_embed" "kb_persist"})

(defn- known-tool?
  "Whether the catalogue advertises `tool-name`. The surface may hand either a
  ready predicate (`:known-tool?`) or the catalogue itself (`:tool-names`); the
  core cannot know the catalogue, so it must be told."
  [{:keys [known-tool? tool-names]} tool-name]
  (cond
    (some? known-tool?) (boolean known-tool?)
    (some? tool-names)  (contains? tool-names tool-name)
    :else               false))

(defn authority-gate
  "The grant decision for ONE call: `{:authority <chain>}` when a grant in force
  permits it (the chain is what the write then records), `{:refusal <plain
  cause>}` when none does, `{}` when the cosmos holds no grant in force at all.

  `opts`: `:grants` (the grants IN FORCE, a VALUE the surface reads out of what it
  serves), `:tool-name`, `:arguments`, `:actor`, `:write-tool->op`, and either
  `:known-tool?` (a boolean) or `:tool-names` (the catalogue).

  The verb is `mutating-call?`'s classification — `:write` for every call that
  mutates the served cosmos, `:read` for every other call — so the gate and the
  mutation it permits cannot drift apart. The catalogue is asked FIRST
  (`:known-tool?`) so an unknown tool keeps its honest `unknown tool` answer
  instead of being reported as an ungranted verb; `gate-exempt-tools` let a
  derived-state mutation through without a verb."
  [{:keys [grants tool-name arguments actor write-tool->op] :as opts}]
  (let [grants (if (and (known-tool? opts tool-name)
                        (not (contains? gate-exempt-tools tool-name)))
                 grants
                 [])]
    (if (empty? grants)
      {}
      (let [needs (if (mutating-call? write-tool->op tool-name arguments) :write :read)
            res   (grant/check grants {:op           tool-name
                                       :requester    (:requester actor)
                                       :on-behalf-of (:on-behalf-of actor)
                                       :target       grant/local-target
                                       :needs        needs})]
        (if (= :ok (:status res))
          {:authority (grant/authority-chain actor (:topos (:grant res)) needs)}
          {:refusal (:cause res)})))))

(defn grant-admission-refusal
  "The plain cause for a `:grant` piece this call would MINT, else nil. Grants
  enter through the validated write surface (`kb_admit`) and are superseded with
  `kb_fork`; both checks run BEFORE demiourgia, so a refused call never touches
  the cosmos.

  `opts`: `:tool-name`, `:arguments`, `:actor`, and `:parent` — the piece a
  `kb_fork` supersedes, a VALUE the surface resolves out of the served cosmos
  (the pure core cannot read it; the design's P2 decisions decide, they do not
  read).

  Two rules, both about the AUTHORITY record rather than the content:

    - MINTING is reserved for an operator-kind principal (`grant/minting-refusal`).
      An agent holding `:write` could otherwise fork its own operator's grant with
      `:verbs []` and leave the operator with nothing, unrecoverable in-band.
    - the piece itself must be a grant that parses (`grant/check-admission`), and a
      grant forked with a well-formed NON-grant piece is refused: that would
      withdraw a grant by accident."
  [{:keys [tool-name arguments actor parent]}]
  (let [piece (:piece arguments)]
    (when (contains? #{"kb_admit" "kb_fork"} tool-name)
      (or (when (grant/grant? piece) (grant/minting-refusal tool-name actor))
          (grant/check-admission parent piece)))))

;; --- the author rule (P1, landed `a702b3a`) -----------------------------------

(defn author-slot
  "Where a tool carries the AUTHOR, as a path into its arguments, or nil when the
  tool takes no author at all. The author is a piece field (`:demiourgos` on the
  piece for the admits, a top-level argument for compose/adopt), and a tool that
  takes none is untouched: a relation's author is the HOLDING arrangement (the
  address/relation ruling, `document-content-relations.md` §10.5), so a
  transclusion has nothing to attribute here."
  [tool-name]
  (get {"kb_admit"         [:piece :demiourgos]
        "kb_fork"          [:piece :demiourgos]
        "kb_compose"       [:demiourgos]
        "kb_adopt_latest"  [:demiourgos]}
       tool-name))

(defn claimed-name
  "The NAME a caller claimed as the author, from the accepted
  `normalize-demiourgos` shapes (a bare string, `{:name s}`, `{:name s :key k}`)."
  [dm]
  (cond
    (map? dm) (let [n (:name dm)] (when (some? n) n))
    (some? dm) dm))

(defn attribute-author
  "Derives the author from the VERIFIED principal, or refuses a claim that
  contradicts it. Returns `{:arguments a'}` or `{:refusal <plain cause>}`.

  `opts`: `:principals` (a VALUE), `:actor`, `:tool-name`, `:arguments`.

  With no principals configured (the dev path) the claim stands exactly as it did
  before this rule existed. With a verified principal the two accepted conventions
  are both honoured:

    - NO author supplied: it is DERIVED — the write is attributed to the principal
      that signed, so an unattributed piece stops being possible;
    - an author supplied: it must NAME that principal. A contradiction is refused
      with `:demiourgos-mismatch`, which names the claim AND the truth (the shape
      `:imported-grant` uses), because `:demiourgos` is not a note about the piece —
      the recipes digest `(:name dm)`, so the claim is part of what the piece IS.

  A supplied `:key` is compared too when the caller sends one: the verified key-id
  is the only key the server vouches for, and the piece itself must never carry it
  (see `effective-actor`)."
  [{:keys [principals actor tool-name arguments]}]
  (if-some [slot (author-slot tool-name)]
    (if (empty? principals)
      {:arguments arguments}
      (let [dm          (get-in arguments slot)
            claimed     (claimed-name dm)
            verified    (:requester actor)
            claimed-key (when (map? dm) (:key dm))]
        (cond
          (and (some? claimed) (not= claimed verified))
          {:refusal
           {:demiourgos-mismatch
            {:reason   :demiourgos-mismatch
             :op       tool-name
             :claimed  claimed
             :verified verified
             :hint     (str "the author is DERIVED from the verified "
                            "principal; sign as " verified
                            " or send no :demiourgos at all")}}}

          (and (some? claimed-key) (not= claimed-key (:key-id actor)))
          {:refusal
           {:demiourgos-mismatch
            {:reason       :demiourgos-mismatch
             :op           tool-name
             :claimed-key  claimed-key
             :verified-key (:key-id actor)
             :hint         (str "the verified key-id is recorded in the "
                                "authority side map, not in the piece")}}}

          :else {:arguments (assoc-in arguments slot (or claimed verified))})))
    {:arguments arguments}))
