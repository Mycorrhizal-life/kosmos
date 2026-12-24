# Security Policy

## Reporting a vulnerability

This project uses GitHub private vulnerability reporting. To report a
vulnerability, open the repository's **Security** tab and select
**Report a vulnerability**. That channel is private.

If private vulnerability reporting is unavailable, open a regular issue that
describes the affected area only at a high level and **contains no exploit
details**, then ask a maintainer to move the discussion to a private channel.

Do not include working exploits, proof-of-concept code, or other sensitive
detail in public issues.

## Supported versions

KnowledgeBase is a **pre-1.0 framework**; the current version is `0.1.0`
(see `build.clj`). Only the **default branch** is maintained. There are no
backported releases and no long-term support branches; security fixes land on
the default branch.

## Deployment trust model

Both shipped HTTP adapters — the streamable-HTTP MCP transport
(`knowledgebase.transport.http`) and the facade EDN endpoint
(`knowledgebase.facade/serve!`) — bind **loopback only by default**
(`localhost`). An optional static token, supplied as `KB_AUTH_TOKEN`, gates
every request: a request must carry an exact `Authorization: Bearer <token>`
header or is refused with `401 Unauthorized`. The server **refuses to bind a
non-loopback host** (`KB_HTTP_HOST`, or the `:bind-host` option) unless a
token is configured, so a misconfiguration fails loudly at startup instead
of silently exposing the served cosmos.

Honest limits of this control: it is a **single shared static token** — there
is no per-user identity, no TLS (the token travels in clear text), no rate
limiting, and no token rotation or revocation. It narrows the exposure
surface; it is not a complete access-control system.

Do not rely on it as your only boundary. If you need remote or multi-user
access, terminate TLS and add real authentication, authorization and network
policy in front of it; the framework does not provide those.

### Origin validation (both adapters, before auth)

Both adapters validate the `Origin` header (`transport/auth.clj`'s
`allowed-origin?`, called by `transport/http.clj` and `facade.clj`) **before**
the bearer check and before any parsing. The vector is a page on any origin
driving a loopback-bound endpoint — DNS rebinding / localhost CSRF — which needs
no preflight: a CORS-**simple** request (e.g. `Content-Type: text/plain`) is
delivered and acted on, and a token-less loopback server is the default
configuration. **Measured on the parent commit of `98c6f1d`:** a `text/plain`
POST carrying `Origin: https://evil.example` was answered `200` and the
`kb_admit` write it carried *landed in the cosmos*; after the guard the same
request is `403` and the cosmos is untouched. That guard is the MCP transport's
MUST ("Servers MUST validate the `Origin` header on all incoming connections to
prevent DNS rebinding attacks").

**Ordering, and what each adapter answers.** The `Origin` answer comes **before**
the credential answer: with a token configured, a foreign origin is `403` whether
the request carries no credential, a wrong one, or the **valid** token — holding
the shared secret does not buy a foreign origin past the guard (pinned by
`origin-precedes-the-credential`). The refusal **body differs by adapter on
purpose**: `/mcp` answers JSON-RPC `{"code":-32002,"message":"forbidden origin"}`,
`/kb` answers EDN `{:status :error :cause :forbidden-origin}` — each adapter
speaks its own convention, exactly as they already do for `:unauthorized` /
`:request-too-large`. `/kb`'s severity is the smaller of the two, stated
precisely: the endpoint sends no CORS headers, so a cross-origin page cannot
**read** the response — that half is a **blind oracle** (it can still trigger the
endpoint, and a `:hyle.search` op would drive the retrieval oracle) rather than a
readable disclosure. That is why the guard is there anyway: an oracle is a
disclosure channel, just a quieter one.

Honest residuals: **any loopback origin is
allowed regardless of port** (it is still the local host — a page served by any
local process can therefore drive the endpoint, so this is a browser-scope
guard, not a process-scope one), and **`Content-Type` is still not checked** —
a deliberate omission, not an oversight, and the one place this guard is
*thinner* than it could be: the spec puts the `Content-Type` MUST on the
CLIENT, so dispatching a `text/plain` body is conformant, and refusing it is a
cheap second layer that would also reject the preflight-free shape that made
the pre-guard write possible. It is deliberately NOT taken — one guard at the
right layer beats two half-guards — and it stays available if the `Origin` rule
is ever relaxed (e.g. a deployment that must accept foreign origins), at which
point it becomes the cheap part of the mitigation rather than a redundancy.
It is **not** a substitute for TLS: it stops browsers, not on-path
attackers, and `KB_AUTH_TOKEN` still travels in clear text.

## Identity and possession proof (`P1`)

`KB_PRINCIPALS_EDN` names the principals the MCP surface will trust (an EDN
map, inline or a path to an EDN file — the same grammar and the same reader as
`KB_KOINE_EDN`). With principals configured, a **write** must carry a signed
request: the caller proves possession of a configured principal's private key
over a canonical request (Ed25519, JDK-native), and the verified principal —
plus its `:on-behalf-of` delegator — replaces the requester in Koine
provenance. Reads stay unauthenticated on loopback (`security-hardening-spec`
§13.2's floor is "a verified requester replaces `:anonymous` on writes").

What is and is not protected, stated plainly:

- **What the gate covers.** Every content write (`kb_admit`, `kb_span`,
  `kb_link`, `kb_unlink`, `kb_compose`, `kb_fork`, `kb_adopt_latest`,
  `kb_transclude`, `kb_share`) **and `kb_resolve` with `materialize: true`**, which
  merges the resolved window into the served cosmos and is therefore a mutation
  even though the tool reads as a read; report-only `kb_resolve` is genuinely
  read-only and stays ungated. `kb_persist` (a flush of state that was already
  authorized when written) and `kb_embed` (derived vector data) are deliberately
  ungated.
- **The server holds PUBLIC keys only.** The principals config is not a secret
  store: it carries SPKI key specs, and there is no code path that can sign with
  a configured principal's key. Its **integrity** is the boundary — anyone who
  can edit the file or env var can add a principal, so it is a keyring to be
  owned by the service and kept out of group-writable paths.
- **Revocation is an edit plus a restart.** `{:enabled false}` on one record is
  the lever; no operator key rotation is needed. The config is read once at
  boot (the same snapshot discipline as `KB_KOINE_EDN`), so the running process
  keeps its in-memory table until it restarts. It is also **pull-side**: a peer
  that already holds a copied artifact learns nothing; our verifier refuses the
  next request.
- **Replay protection is single-process and window-bounded.** The nonce cache
  lives in the server's own state and is pruned to the acceptance window
  (default 120 s). Two server processes on one cosmos file — or a process
  restart inside the window — are **not** covered by it.
- **The transport is committed inside the signature**, so a request minted for
  `stdio` does not verify against an `http` server (or vice versa).
- **The signer uses the KEY's algorithm, not a hardcoded one.** `sign-request` derives
  `Ed25519`/`Ed448` from the private key (its curve, since this JDK reports only the family
  name `EdDSA` from a key), so an `ed448` principal can actually sign; a key of no accepted
  algorithm is refused with the typed `:unsupported-alg` rather than signed with whatever
  name was hardcoded. Before this, `sign-request` hardcoded `Ed25519` and the JDK refused an
  ed448 key outright (`Parameters must be Ed25519`), while verification had always dispatched
  on the record's `:alg` — the signer and the verifier disagreed about what was supported.
- **There is still no TLS.** A possession proof sent over plaintext is
  replayable on-path within its window and can be stripped or forged, so the
  proof is only meaningful on loopback or behind a TLS terminator. `KB_AUTH_TOKEN`
  continues to gate the HTTP endpoint and still 401s before any parsing; the
  token is the door, the signature is the identity.
- **With NO principals configured the dev path is unchanged**: loopback writes
  need no signature and the caller stays `:anonymous`. That is a deliberate
  default, not an accident — flipping it to deny-by-default would break the UAT
  harness and the runbook, and it is the operator's call.

## Authority and grants (`P2`)

Identity (`P1`) says *who is calling*. Authority (`P2`) says *what they may do*: a
**grant** is an ordinary piece of kind `:grant`, admitted through the validated write
surface (`kb_admit`) and revoked by **superseding** it (`kb_fork`), evaluated per grantee
on the local MCP surface. Once ONE grant is in force the surface is **deny-by-default**:
every call — reads included — must be held by an in-force grant naming the principal that
signed it; an ungranted call refuses with `{:not-granted …}` (a distinct cause from the
peer-tier link gate's `:insufficient-trust`) before any work runs, and the cosmos is
untouched. The two verbs are `:read` and `:write`, and `:write` is the same set of calls
P1 already gates as mutations (every content write, **including `kb_share`**, plus
`kb_resolve` with `materialize: true`).

What this is, and what it is not, stated plainly:

- **The refusal arm has no in-store witness in THIS repository:** every real store here carries
  **zero grants** (the census line prints `grants=0`), and the shipped CLI's ONE mutating verb is
  `persist` — the documented ungated exemption — so **deny-by-default has never been exercised by a
  corpus in practice**. Its five refusal shapes are pinned by the SUITE, and the CLI's exit-3 path
  (`{:not-granted}`) was demonstrated only against a synthetic SCRATCH cosmos holding one grant that
  had to be built by hand. That is a limit of the EVIDENCE and not a defect in the gate — the
  mechanism is test-witnessed and fixture-witnessed — but a reader acting on the paragraph above
  should know that nothing in this tree has ever made it fire for real.
- **A grant is NOT signed, and it is not a credential.** There is no cryptographic grant
  issuance in this tree: `identity/sign-request` signs exactly one thing — the canonical
  request line — and the server holds **no private key at all**, so it cannot issue a grant
  even in principle. A canonical grant encoding plus a signature would have had no
  receiver-side check to make it meaningful (there is no push path — revocation is
  pull-side), so grants are **operator-local records**, the same honesty class as the
  operator-declared peer trust tier. What is cryptographic about them is their
  **admission**: when principals are configured, the admitting request is P1-verified and
  its signature commits (through the args digest) to the grant's bytes.
- **The authority record is not tamper-evident.** A granted write records its delegation
  chain — `{:actor, :on-behalf-of, :authority, :verb}` — in the cosmos's `:authority` side
  map (keyed by the topos of the record it produced) and echoes it on the result. It is
  server-assigned (a caller can never claim an authority by hand) but it is not signed, and
  neither is the grant table: **anyone who can write the cosmos artifact can rewrite either
  one.** Tamper-evidence is P3.
- **Nothing reads the authority map back over MCP.** It is filed on the write, echoed on
  that write's result, and persisted with the cosmos — but no read tool surfaces it
  (`kb_hyle_get` returns the piece, `kb_share` exports entries and links only, `kb_stats`
  counts). A third party asking "under which grant was this written?" today has to read the
  cosmos artifact, and the map is not tamper-evident anyway, so publishing it as *the*
  record would over-promise. A real audit read belongs with P3.
- **Grants are read from what the server SERVES, so metadata mode reads the artifact.** In
  `KB_ENFILADE=metadata` the served `:cosmos` stays empty until the first write promotes it
  (E7) — a gate reading only that value saw no grant and waved the call through. The gate
  therefore reads the in-force grants out of the served ARTIFACT (the spine's leaf metas,
  materialized from the blocks) and stays deny-by-default on the FIRST call of a
  metadata-mode session, for reads as well as writes. That costs one pass over the spine's
  metas per call plus a block read per grant, and it is why a metadata-mode server with
  grants is not free of disk I/O on reads.
- **The artifact is kept CURRENT, and a boot that finds it behind heals it before serving.** The
  gate reads the grants out of the artifact (above), so the artifact must not lag the durable
  store — and it no longer does. Two mechanisms: a session that BOOTED metadata refreshes the
  artifact after every durable write, so any session that wrote leaves it current; and a metadata
  boot that finds it behind anyway (the base EDN or the ledger NEWER than the spine — a crash
  between the two, another process, a hand-edited store) rebuilds it from the durable store — base
  EDN plus ledger replay, exactly what a full boot restores — BEFORE serving. The gate is
  therefore never blind, and E7's promotion takes the DURABLE store as its source rather than the
  artifact (which is a read derivative: empty link indexes, no side maps), so a write can no
  longer persist a stale-artifact view over the base EDN. Measured: a metadata boot with a current
  artifact is unchanged by all of this — 18.2 ms before, 19.3 ms after, at 1500 pieces, against
  100 ms for a full boot — so E6's fast boot survives.
  **What remains true, and what it costs:** (a) a FULL-mode writer does not refresh the artifact
  (full mode leaves that to the next full boot, which rebuilds it), so a metadata boot after a
  full-mode write PAYS THE HEAL — one full pass (84 ms at 1500 pieces) and that boot is not fast;
  (b) the heal WRITES at boot, so a stale artifact on a read-only mount now refuses the boot with
  a typed `:stale-artifact` cause instead of serving a stale view (fail-closed, and stated); (c) a
  metadata-originated session pays one artifact derivation per durable write (~+40 ms per write at
  1500 pieces, on top of the snapshot write it already made).
- **A granted write's chain survives a restart, and a materialize's does not (yet).** The
  WAL row carries the chain, so a replay reproduces it; but `kb_resolve {materialize: true}`
  is not journaled (it is a snapshot/queue write in every mode), so its chain entry — like
  the merged window itself — becomes durable at the next snapshot or `kb_persist` barrier,
  and not before. Losing the process in that window loses that entry with it.
- **Authority records do not travel between cosmoi.** A `:grant` arriving in a materialized
  window, or among a link end's fetched payloads, is refused at the import boundary
  (`{:bad-grant {:reason :imported-grant :topos …}}`) and nothing lands. Without this a peer
  could mint a verb for one of our principals — or close our surface — just by shipping a
  well-formed record whose `:grantee` names someone we know, and the same bytes would have
  been indistinguishable from a local grant on the next boot. The lever is the operator's:
  resolve report-only to inspect such a piece, and admit our own grant locally if the right
  is really wanted. The cost is honest and stated: a peer whose cosmos holds grants cannot
  have its content materialized directly.
- **MINTING authority is reserved for an OPERATOR.** Admitting or forking a `:grant`
  requires the acting principal to be operator-kind (a verified record with `:kind
  :operator`); a verified agent is refused with `{:not-an-operator {:principal :kind :op
  :required {:kind :operator} …}}` and nothing lands. The reason is measured, not
  theoretical: minting is a `:write` like any other, so WITHOUT this rule an agent holding
  `:write` could fork its own operator's grant with `:verbs []`, leaving the operator holding
  nothing — and **there is no in-band recovery**, because admitting the grant that would fix
  it is itself a `:write`. The rule is the enforcement point for "the pantokrator can be
  human". It is strict `:kind :operator` on purpose: an agent's `:autonomy` is
  SELF-DECLARED in the config file, so `:interactive` is the operator's claim about its own
  agent and proves nothing about who is driving; `:kind :operator` is a distinct class,
  because the model forbids `:on-behalf-of` on an operator at all.
  *What is NOT covered:* the rule constrains the ACTOR, not the target — one operator may
  still mint or supersede any grant, including another principal's, and an operating
  operator may narrow or withdraw its OWN authority (that is its own act, and superseding is
  the revocation lever). An operator that narrows itself down to holding nothing has
  **no in-band recovery** — it needs `:write` to admit the grant that would restore it — so
  that is an out-of-band repair of the artifact. And with NO principals configured there is
  no verified kind at all, so the rule is inert: the loopback dev path mints exactly as it
  did before.
  **Revocation is signed by the OPERATOR's own key — plan for that.** The same rule that
  stops an agent from widening its own authority also means a HUMAN DRIVING AN AGENT IDENTITY
  cannot revoke or widen it: an agent's `:write` is not the right to touch a grant, so
  revoking it requires a request signed by the operator's key. Operationally that means the
  operator's **private key must be reachable from whatever tooling performs revocation** —
  the server holds public keys only and cannot mint, sign or revoke anything on the
  operator's behalf (`store/principals.clj:31`), and signing is a client-side obligation
  everywhere in this design. Keep that key where the revocation tooling can use it (and not
  in the server's own environment).
- **`:write` includes the right to administer grants** for an operator. A `:write` holder that
  is an operator may admit and supersede grants for any grantee; the A7 "administer" right is
  still not a separate verb. Grant `:write` narrowly (or only `:read`) where that matters.
- **Authority is additive.** A second grant for the same grantee widens what they hold;
  it never narrows another in-force grant, so a fresh `"verbs": []` record withdraws
  nothing. Withdrawal is superseding the grant that confers the verb.
- **The grant gate covers the MCP surface only.** The EDN facade endpoint
  (`knowledgebase.facade/serve!`) still has no requester concept and is not grant-gated, and
  the HTTP adapters still gate with the shared token alone. `KB_AUTH_TOKEN` is untouched.
- **A grant names a VERIFIED principal id**, so it can never match an unverified caller:
  with a grant in force and no matching principal configured, the loopback dev path is
  closed (deny-by-default) rather than silently waved through. Grants are also evaluated by
  scanning the cosmos on every call (`O(n)`; nothing indexes pieces by kind), and a grant is
  an enumerable, readable piece — grants are not secret.
- **Revocation is a superseding write, effective on the next request** in this process: the
  gate re-derives what is in force per call and caches nothing. A fork of a grant may only
  be a grant (`{:bad-grant {:reason :not-a-grant …}}`); `:verbs []` is the deliberate full
  withdrawal. As with P1, a grant that a *remote* party has already copied cannot be
  recalled.
- **The honest claim is policy discipline, not security.** With P1 a caller cannot forge a
  name; with P2 an operator can state and revoke a verb set — against a boundary whose
  integrity is still the config file, the cosmos artifact, and the absence of TLS.

## TLS — deferred, pluggable at the transport adapter

**Decision (2026-10-15):** TLS is a **transport-adapter concern**, **deferred**, and
expected to become **pluggable** rather than built into the core. The core stays
storage- and transport-agnostic (constraint (a)), so TLS never enters
`knowledgebase.*` business logic.

**The seam.** Both shipped HTTP adapters create their listener through the JDK
server `com.sun.net.httpserver/HttpServer` — `knowledgebase.transport.http/serve-mcp!`
(`src/clojure/knowledgebase/transport/http.clj:109`) and
`knowledgebase.facade/serve!` (`src/clojure/knowledgebase/facade.clj:626`), each
followed by `setExecutor` / `createContext` / `.start`. A pluggable transport is a
wrapper in that same adapter family — `transport.http`, `facade`, and the
access-control adapter they share, `knowledgebase.transport.auth`, which already
owns `KB_AUTH_TOKEN`, `loopback-host?` and `assert-bind-allowed!` and runs
*strictly before* the listener is created (`transport/http.clj:108`,
`facade.clj:625`). Both adapters import `HttpServer` only, never `HttpsServer`. The
JDK **can** host TLS in process (`com.sun.net.httpserver.HttpsServer` plus an
`SSLContext`); the **honest recommendation** is still the one the security spec
gives — **terminate at a fronting reverse proxy**, with the JSSE keystore in
process only if a proxy is impossible
(`docs/research/security-hardening-spec.md` §5).

TLS-independent parts of the adapter, so a wrapper can sit underneath them: the
bearer-token check returns `401` before any parsing (`transport/http.clj:115,118`),
and the request cap (`KB_MAX_BODY_BYTES`, default 8 MiB) and the bounded handler
pool are per-request concerns.

**Not claimed.** There is no TLS today; the single static shared secret is **not** a
substitute for it; and `assert-bind-allowed!` refusing a non-loopback bind without a
token is a guard, not encryption.

**Unchanged.** The core; the P1 possession proof (a signature is orthogonal to
channel encryption — it proves *who signed*, while only the channel protects the
bytes in transit); and the store adapters.

## Standing assessment

The security assessment and its remediation backlog live in
[`docs/research/iso27002-assessment.md`](docs/research/iso27002-assessment.md)
(ISO/IEC 27002:2022). That document records the implied trust model,
evidence-tagged gaps, and ranked risks, and is the authoritative status
reference.
