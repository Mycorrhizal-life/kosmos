# Security hardening for collaborative agentic incident response — a spec discussion

> **Naming note:** the cross-cosmos layer referenced here (`knowledgebase.federation`)
> is now called **Koine** (κοινή) — `knowledgebase.koine`; see
> [GLOSSARY](../GLOSSARY.md). This file is a dated record and keeps its original
> wording. Every stale spelling below maps onto the renamed layer: the namespace
> `knowledgebase.federation` → `knowledgebase.koine`, the adapter path
> `store/federation.clj` → `store/koine.clj`, and the cosmos side-map key
> `:federation` → `:koine` (migrated at load, `cosmos.clj:63-69`).

*Status: **design discussion input, not a decided design.** Options, trade-offs and open
questions for the maintainer to argue with. Nothing here is implemented; no code, tests or
dependencies are proposed as landed. Every claim about existing behaviour cites a
`file:line`; anything not read from the repo is marked **[speculation]**. Written
2026-10-06 against the working tree. Line numbers were read in this session and may drift.*

**Companion documents (read alongside, not duplicated here).**
- `docs/research/iso27002-assessment.md` — the current control assessment, its §1.1 implied
  trust model, and its ranked risks **R1–R8**. It is being revised right now; treat it as
  context. This document *re-scopes* it rather than extending it.
- `SECURITY.md` — the shipped honest limits of the auth control.
- `docs/research/federation-sketch.md` + `docs/research/federation-semantic-sketch.md` —
  decisions **D1–D3**: no vector crosses a cosmos boundary; pinned model identity on the
  wire; cross-shard rank fusion (RRF).
- `docs/research/web-interface-spec.md` — the operator dashboard. It is read-only by
  construction, inherits the existing bind/token gate, and lands as a third route on
  `transport.http` next to `/mcp` (same origin, so no CORS and no cookie/CSRF surface). It
  is **not** the driver of this work; its only security obligation is the §1.3 constraint
  set below, and its own §9 states the same rules. It reached that shape independently and
  already cross-references this document; browser-layer controls stay there.

---

## 0. Thesis

**MCP is the only client surface.** The dashboard (if built) is a read-only monitor, not a
client path. So this document is not a generic hardening list: it is a **permission system
for multi-operator, multi-agent, multi-cosmos collaboration over MCP**, plus the
integrity/audit properties incident response demands.

The assessment's §1.1 trust model is four assumptions, and collaborative IR invalidates all
four at once:

| # | Assumption (§1.1) | What collaborative agentic IR makes it |
|---|---|---|
| 1 | single operator, single writer | N operators, each with one or more agents, writing into their own cosmos, another's cosmos under a grant, or a shared view |
| 2 | the MCP caller is trusted | an agent is a **principal acting for a human**: legitimate credentials, possibly compromised or prompt-injected |
| 3 | loopback-only | remote teammates' agents and remote cosmos peers cross hosts; federation is read-only today but the collaboration graph is not |
| 4 | confidentiality is not a goal | the content **is** the sensitive asset: PII, credentials, attack details, customer data, legal hold |

The correct framing is a **threat-model rewrite and a re-scope of the assessment** — not
another round of cheap wins (§5 keeps what genuinely exists; §10 ranks what is missing;
§15 names the previously-closed rows this re-opens).

**Constraint from the maintainer that shapes every option below:** *do not reinvent the
wheel for security; use tried and tested, maintained libraries.* §5 turns that into a
concrete, verified table — including where a library is **not** needed because the JDK
already has the primitive.

---

## 1. Deployment context

### 1.1 What collaborative agentic IR looks like

- **One or more incidents** open at once, each with its own evidence and disclosure envelope.
- A **small team** of named humans with different roles (incident commander, scribe,
  analyst, comms/legal) who are not all entitled to all evidence.
- Each human runs **one or more agents** calling MCP on their behalf: interactive,
  autonomous, or both — some possibly injected while holding valid credentials.
- **Evidence arrives from many sources**, including third-party documents the ingest layer
  parses (adversarial bytes; `iso27002-assessment.md` §6.4 / R8).
- **Time pressure** means a control that adds an approval step per write gets routed around,
  which is itself a finding.
- **Outside parties to brief** (counsel, regulator, customer, insurer, retainer) get a view,
  frequently not the bytes.
- **Retention schedules** arrive from outside the artifact.

### 1.2 The four assumptions, restated as requirements

| Assumption today | Requirement it becomes |
|---|---|
| single operator | per-actor identity for humans **and** agents, and authorization that distinguishes read / write / share per cosmos and per incident |
| caller trusted | the caller is a principal with a declared role and a delegation ("agent A acts for human H, under grant G, on incident I"); trust is computed |
| loopback-only | transport security for the paths that cross hosts; the local surface is the smaller part |
| confidentiality not a goal | classification, masking and access control on the payload, plus an erasure story that does not fight immutability |

### 1.3 Where the ops dashboard fits — and where it does not

A read-only monitoring view (counts, store/artefact sizes, sidecar coverage, model ids,
persistence mode, WAL depth, degraded flags, federation registry summary). It is **not** a
write surface, **not** a client path, **not** multi-user — so it does **not** require
per-actor identity, sessions or CSRF. Four non-negotiable constraints:

1. **Reuse the existing gate** — same `KB_HTTP_HOST` / `KB_AUTH_TOKEN` bind refusal and
   Bearer check (`transport/auth.clj:27-58`, `transport/http.clj:105-121`).
2. **Reuse the existing error-redaction policy** (`redact/message`, `redact.clj:51`), not a
   second one — a dashboard is a new message-to-caller path.
3. **Never render a secret or token**, backend URL or filesystem path; the startup banner
   sets the precedent (reports `auth: enabled|disabled`, never the token —
   `transport/http.clj:185-188`).
4. **Degrade honestly** when it cannot know something (`unknown`, not `0`), consistent with
   the existing `:degraded` / `:indexing` conventions.

And one forward rule: **it must not quietly become a write path.**

*Placement (per `web-interface-spec.md` §10):* a third route on `transport.http` beside
`/mcp`, behind the same `auth/authorized?` check. Same origin means no CORS headers and no
cookie/session, hence no CSRF surface — which is exactly why the constraints above are
sufficient and no per-actor identity is needed. One thing that spec flags and this one
endorses: today a **blank token disables auth for every route on the adapter**, so
"loopback-only dashboard even when a token is set" is not expressible without new per-route
code.

---

## 2. Collaboration topology (draw this first)

The threat model follows from the graph, not from a generic actor list.

```mermaid
flowchart TB
  subgraph opsA["Operator A (keypair A)"]
    A1["agent A1 (own keypair)"]
    A2["agent A2 (own keypair)"]
  end
  subgraph opsB["Operator B (keypair B)"]
    B1["agent B1 (own keypair)"]
  end
  A1 -- MCP --> CA[("cosmos A — owned by A")]
  A2 -- MCP --> CA
  B1 -- MCP --> CB[("cosmos B — owned by B")]
  CA -- "read (federation F2c)" --> EXT[("external cosmoi / sources")]
  CB -- "read (federation F2c)" --> EXT
  CA -- "grants" --> VIEW[("shared / merged view")]
  CB -- "grants" --> VIEW
  B1 -. "W2: write under grant?" .-> CA
  A1 -. "W3: write to shared?" .-> VIEW
```

**Write modes.**
- **W1** — write to a cosmos you own (today's path). Needs actor identity and attribution,
  but no cross-boundary authorization.
- **W2** — write into *another collaborator's* cosmos under a grant.
- **W3** — write into a *shared* cosmos. This one is ambiguous, and resolving it is §3.

**Read modes.** local; external sources via federation resolution; derived/merged views.
The repo's federation seam is **read-only** by construction — `CosmosHandler` exposes
`exists?` / `fetch` / `metadata` / `policy` and nothing else (`federation.clj:99-113`), and
resolution is pure (`federation.clj:339-365`). There is no write transport anywhere.

**Trust domains.** (a) each operator's host and keys; (b) each cosmos's authority — what it
accepts is decided by *its* owner; (c) the shared/derived view and its aggregator; (d)
federation peers; (e) the ingest boundary, which parses untrusted bytes. A compromised
agent A1 must reach cosmos A and whatever A granted it — and must **not** reach cosmos B
except where B granted it; revoking A1 must not require rotating A's key.

---

## 3. The architectural fork: remote writes vs merge/aggregation

This is the decision that determines the rest of the design. "Write to a shared cosmos"
means one of two very different things.

### (A) Remote writes — an operator writes INTO a cosmos they do not own
A new write RPC across cosmoi. Needs: signed writes verified by the receiver; grants
enforced by the receiver against **its own** grant set; replay protection; conflict and
authority semantics; rate limiting; TLS; an error taxonomy. It also makes **every
participating cosmos a write target for others**, which grows the attack surface for all
participants, not just the shared one. Nothing in the repo supports it today: the handler
protocol is read-only (`federation.clj:99-113`) and demiourgia operates on a local cosmos
value only (`demiourgia.clj:740-772`).

### (B) Merge / aggregation — every writer only ever writes to a cosmos they OWN
A "shared cosmos" (or a per-operator *view*) is a **derived artifact**: a merge of the
contributed cosmoi, governed by grants that decide **what is included where**. The repo is
almost ready for this:
- `cosmos/merge-cosmoi` exists — deterministic union, and the **same topos with a different
  piece refuses rather than overwriting** (`cosmos.clj:127-157`);
- merging **preserves `:federation` origins per topos** (`cosmos.clj:106-125`), so a merged
  view keeps provenance: a topos reached through two cosmoi unions its origins as a set;
- CAS/generations already handle concurrent writers (`store/cas.clj:25-118`), and pieces are
  immutable, so disjoint contributions never conflict;
- the write surface already refuses collisions and dangling refs rather than overwriting
  (`demiourgia.clj:222-258`).

### Trade-offs

| | (A) remote writes | (B) merge/aggregation |
|---|---|---|
| New attack surface | every cosmos becomes a write target | none beyond reads the aggregator already performs |
| New mechanisms | write RPC, receiver-side grant verification, replay protection, write error taxonomy | a composition/aggregation policy + an aggregator role |
| Fit with the architecture | orthogonal to the read-only federation seam | native: `merge-cosmoi` + content addressing + CAS already exist |
| Conflict semantics | needs authority rules for links/arrangements; pieces themselves can never be overwritten (content addressing) | conflicts already refuse at the same topos; inclusion is a policy question, not a data question |
| Revocation | must revoke a write grant *and* deal with whatever was already written | **revoking inclusion is a composition-policy change, not a data deletion** |
| Aggregator sees plaintext | not necessarily | yes, unless per-source keys + re-encryption |
| Cost | high; and still needs grants-as-records first | medium; mostly policy + an aggregator job/role |

### Recommendation candidate

**(B) first, with (A) as a later, explicitly-gated capability.** Reasons: it fits the
existing pure-merge + content-addressing architecture instead of bolting a write transport
onto a read-only federation seam; it does not make every collaborator's cosmos a write
target; the properties we need (provenance preservation, no-overwrite, concurrency) already
exist and are tested; and it yields the honest revocation story the transcopyright logic
already promises (`federation-sketch.md:129-141`) — **revoking a collaborator's inclusion is
a composition-policy change, not a data deletion**, which is the only truthful option when
their pieces may already have been copied into a derived view.

**What (A) would require on top of (B):** grants-as-signed-records and receiver-side
verification (prerequisites either way, §4), plus a write RPC, replay protection
(nonce/monotonic generation — the CAS generation is the natural counter, `store/cas.clj`),
TLS, per-writer rate limits, and an authority model for *additive* writes to links and
arrangements. Note the one saving grace: because pieces are immutable and content-addressed,
a remote write can only **add**; it can never overwrite another party's evidence. The hard
part of (A) is authority and transport, not data conflict.

### The "shared cosmos" has an owner-shaped hole
Under (B) a shared view is computed, so "who owns it?" becomes "who runs the aggregator, and
under whose grants?" — an open question (§14). A scribe role, a fan-in job, or each operator
computing their own view are all valid; they have different trust properties.

---

## 4. The permission model (reuse what exists; do not reinvent the wheel)

### 4.1 Reuse vs new

| Concern | Existing primitive | Reuse? | What is genuinely new |
|---|---|---|---|
| Identity of an operator | `cosmos-id/key-id` = SHA-256 over an algorithm-tagged public key encoding (`cosmos_id.clj:21-37`) | **yes** — one keypair per operator; the key-id is already a 64-hex, CosmosId-shaped value | **possession proof**: a signature over a canonical request |
| Identity of an agent | — | — | **a keypair per agent**, its own key-id, so a compromised agent is revoked without touching the operator's key |
| Maker attribution | `:demiourgos` name + optional `:key`, part of the identity recipe (`demiourgia.clj:76-86`) | **yes** — extend to `{:id :name :key :on-behalf-of :grant}` | the delegation chain recorded on every write |
| Policy as data | federation predicates `{:name :payload :metadata}` over `{:requester :ref :key-id :topos :aspect}` (`federation.clj:82-96`, enforced `:250-264`) | **yes** — extend the aspect vocabulary with `:write`, `:grant`, `:admin` and apply it to the **local** MCP write surface (which has no authorization at all today) | local evaluation of the same shape |
| Grants | — | — | **a grant is a signed, content-addressed piece** (below) |
| Revocation | ekdosis/versioning + time bounds | **yes** — supersede the grant, or let `:not-after` expire | grant verification and clock discipline |
| Enforcement point | `demiourgia/handle` (pure; `(cosmos request) → response`) | **yes** — a pure check `(policy, verified-requester, grant-set, op, args)` fits the existing shape | the check itself |
| Concurrency | `store/cas` generations | **no** — say it explicitly | nothing: CAS is a *concurrency* guard, never an authorization one |

### 4.2 Grants as records

```clojure
{:kind      :grant
 :issuer    "<key-id of the cosmos owner>"
 :grantee   "<key-id of the operator or agent>"
 :scope     #{:read :write :link :compose :share :grant}
 :target    {:cosmos "<cosmos-id>"}          ; or {:incident "<id>"}
 :not-before <epoch-seconds> :not-after <epoch-seconds>
 :delegable? false}
```

- It is **its own kind of piece**: content-addressed, citable, auditable, versionable, and
  needs no new storage — the same idiom as `:adoption` (`types/adoption.clj:22-49`) and
  `:source` (`anagnosis.clj:152-167`).
- **Revoked by superseding** (the ekdosis machinery), or by expiry. A grant history is then
  just a lineage, and `kb_ekdosis_lineage` could report it.
- **Enforced by the receiver against ITS OWN grant set.** Never trust the sender's claim —
  the same rule the federation design already states for policy manifests
  (`federation-sketch.md:141`).
- A grant piece is **plaintext and enumerable** if it lives in the served cosmos
  (`kb_page`, `kb_by_author` walk everything) — so the collaboration graph leaks by default.
  That is an open question (§14), and a candidate answer is to keep grants in a separate,
  non-served grant space or encrypt them per recipient.

### 4.3 Delegation and attribution

- Operator → agent, and agent → sub-agent **only** if the grant says `:delegable? true`.
- Every write records the **full chain**: `{:actor <agent-key-id> :on-behalf-of
  <operator-key-id> :grant <grant-topos>}`.
- Today the session requester defaults to **`:anonymous`** (`federation.clj:166-168`;
  `mcp.clj:23,1676`) and is a caller-supplied string (`mcp.clj:1518-1521`). That is exactly
  wrong for IR: for any write it must be a **verified key-id**.
- Extending `:demiourgos` to `{:id :name :key :on-behalf-of :grant}` makes the ledger
  self-describing — and the topos recipe already exists, so the compatibility question is
  only whether the new fields enter identity (they should **not**, or every address changes;
  the delegation belongs in the record, not the digest).

### 4.4 Revocation, and its honest limit

- Superseding records plus `:not-before` / `:not-after`, verified against a clock. A revoked
  agent key is a dead principal; the operator's key is untouched.
- **The limit the repo already measured:** a payload (or a vector) that was **copied** cannot
  be revoked; only a **reference** can (`federation-sketch.md:129-141`;
  `federation-semantic-sketch.md` §1). Under (B) this is bearable because inclusion is
  derived — but if the bytes were exported, they are gone.

### 4.5 Where it plugs in

- `demiourgia` is the pure write choke point (`demiourgia.clj:741`); an authorization check
  in front of it keeps the pure core pure and testable, and mirrors how federation policy is
  evaluated at its own choke point (`federation.clj:250-264`).
- One vocabulary, both directions: `:read`/`:payload`/`:metadata` for reads (what federation
  already has), `:write`/`:link`/`:compose`/`:share`/`:grant` for writes.
- **`store/cas` is not an authorization mechanism.** It looks like one (it refuses stale
  writes with `{:conflict {:expected E :actual A}}`, `mcp.clj:1132`) but it only serializes
  concurrent writers. If the design ever leans on it for access control, that is a bug.

---

## 5. Library policy

Maintainer's instruction: *don't reinvent the wheel for security; use tried and tested,
maintained libraries.* Here is what that means concretely, verified at the time of writing.

| Need | Recommendation | Verified facts | Closure cost |
|---|---|---|---|
| **Signature primitive** | **JDK `java.security.Signature` "Ed25519"** — no dependency | Verified on this machine: JDK 17.0.20.1 (Ubuntu), provider **SunEC**; `Signature/getInstance "Ed25519"` works; sign/verify roundtrip **true**; public key X.509 **44 bytes**, signature **64 bytes**. Ed448 also available. Standard since JDK 15 | **0** |
| JWS/JWT on the wire (only if interop demands it) | `com.nimbusds:nimbus-jose-jwt` **10.3** | Apache-2.0 (POM `<licenses>`); newest `com.nimbusds` release returned by Maven Central search at this time (2025-05-09) | **0 effective**: tink and BouncyCastle are `optional=true`; gson + jcip are **shaded and relocated** into the jar |
| TLS | **Terminate at a reverse proxy** (recommended, boring); JSSE keystore in-process if a proxy is impossible | no TLS exists today (`SECURITY.md`; `transport/auth.clj:8-10` says so itself). **Decided 2026-10-15: deferred and pluggable at the transport adapter** — the listener seam is `HttpServer/create` (`transport/http.clj:109`, `facade.clj:626`), and both adapters import `HttpServer`, never `HttpsServer` | **0** either way |
| Rate limiting / abuse bounds | `com.bucket4j:bucket4j_jdk17-core` **8.14.0** (formerly `bucket4j-core`) — use the `jdk17` artifact on JDK 17 | Apache-2.0; newest release returned by Central (2024-08) | **0**: its POM declares no dependencies |
| Credential hashing (only if passwords ever exist — prefer none) | `at.favre.lib:bcrypt` **0.10.2**, or BouncyCastle Argon2 | Apache-2.0 (parent POM); depends on `at.favre.lib:bytes:1.5.0` (Apache-2.0, no compile deps) | **1** |
| OAuth 2.1 for the human/HTTP layer | Use the **MCP spec's own authorization profile** rather than a bespoke scheme: HTTP-based MCP servers SHOULD act as an OAuth 2.1 **resource server** (Protected Resource Metadata RFC 9728, `WWW-Authenticate` on 401, Resource Indicators RFC 8707, token audience binding). **STDIO servers SHOULD NOT follow it** — they take credentials from the environment | MCP specification, *Authorization* (2025-06-18): authorization is OPTIONAL, HTTP-based SHOULD conform, STDIO SHOULD NOT | deployment (an OAuth AS), not a dep; add nimbus for token validation if self-implemented |
| JSON | existing `cheshire` + pinned Jackson | already in `deps.edn` | 0 |

**TLS is a decided deferral, pluggable at the adapter (2026-10-15).** TLS wraps the listener the
HTTP adapters create (`HttpServer/create` — `transport/http.clj:109`, `facade.clj:626`); it is a
transport-adapter concern and never enters `knowledgebase.*` business logic. The JDK **can** host
it in process (`com.sun.net.httpserver.HttpsServer` plus an `SSLContext`), but the recommended
deployment stays termination at a fronting reverse proxy. The parts a wrapper sits under are
TLS-independent: the bearer-token check returns 401 before any parsing
(`transport/http.clj:115,118`), and the request cap (`KB_MAX_BODY_BYTES`, 8 MiB default) and the
bounded handler pool are per-request concerns. This decides TLS's **shape**, not a date: the
§13.2 **P6** row and the §13.3 minimum bar mention TLS as part of the *remote-exposure* bar, and
nothing here schedules it.

### The counter-principle, stated explicitly
**Never hand-roll** signature primitives, JOSE/JWT parsing, TLS, or password KDFs — use the
JDK or a maintained library. **Do** hand-roll the **domain** security logic: grants, scopes,
aspects, delegation, composition policy, the IR record taxonomy. That logic is ours, it is
pure, and it is the part that must be testable and auditable. Since the JDK already provides
Ed25519, the first hardening phase needs **no new dependency at all** [verified].

Every candidate must pass the existing gating `clj-watson` scan (`.github/workflows/ci.yml`
`dependency-scan`) and be weighed against the repo's norm of three runtime deps. The scan's
own residual (no lockfile/SBOM, dev/alias deps unscanned) still applies
(`iso27002-assessment.md` R4).

---

## 6. Actors

| # | Actor | Today (grounded) | Under collaborative IR |
|---|---|---|---|
| 6.1 | **Operators** (commander, scribe, analyst, legal/comms) | no human identity anywhere in `src/`; only a shared `KB_AUTH_TOKEN` | distinct principals, one keypair each, with roles and per-cosmos/per-incident entitlements |
| 6.2 | **Agents acting for an operator** | the session carries a caller-supplied `:requester` string (`mcp.clj:1518-1521`), used only by federation policy, default `:anonymous` (`federation.clj:166-168`) | principals with their **own** keypair, an on-behalf-of binding, an autonomy level, a scope, and revocation independent of the operator's key (§4.3) |
| 6.3 | **Remote cosmos peers** | F2a seam only; the shipped registry reads local EDN snapshots (`store/federation.clj:31-53`); no signature verification (`federation.clj:72`) | a real remote party whose handler lies or probes; the ranking-oracle probe channel is already documented (`federation-semantic-sketch.md` §2) |
| 6.4 | **Untrusted documents** (ingest) | `read-document` parses bytes (`anagnosis.clj:194`); the driver reads whole files (`scripts/anagnosis_ingest.clj:119`) and runs `pdftotext` unsandboxed (`:59-91`) | third-party evidence is adversarial until proven otherwise |
| 6.5 | **Local non-operator process** | with no token, all 27 tools on loopback; with a token, everything | still relevant: plaintext artefacts are readable by anything with file access, regardless of the HTTP gate |
| 6.6 | **The operator running the server** | has the filesystem, the token, the store | the trust anchor — and the party whose compromise matters most |
| 6.7 | **Dashboard reader** | does not exist | low-privilege local reader; health only, never secrets or evidence (§1.3) |
| 6.8 | **The aggregator** (new, under §3-B) | does not exist | computes a shared/merged view; necessarily sees plaintext unless per-source keys are added (§14) |

---

## 7. Assets

| # | Asset | Where it lives today | Sensitivity |
|---|---|---|---|
| 7.1 | Evidence payloads | plaintext hyle in EDN/SQL/Apothiki (`store/edn.clj:5,21`) | PII, credentials, attack details, customer data, legal hold |
| 7.2 | Provenance / audit records | `:source` (`anagnosis.clj:152-167`), `:adoption` (`types/adoption.clj:22-49`), `:demiourgos` | which evidence came from where, and who asserted what |
| 7.3 | Derived data — vectors, ANN, lexical index | the sidecar envelope `{:format 2 :vectors … :ann … :zetesis …}` (`store/edn.clj:35-89`) | under D1 a vector is a content fingerprint that must never cross a boundary; local vectors of incident text are still invertible derived data |
| 7.4 | The served universe's availability and integrity | store + ledger + generation (`store/cas.clj`, `store/journal.clj`) | tampering with evidence *is* the attack |
| 7.5 | Model registry / artefacts | `EmbeddingBackend` pinned ids (`embedding.clj:24-40,70-95`); Ollama over unauthenticated HTTP (`transport/noema_client.clj:29-32`) | a swapped model silently changes derived data |
| 7.6 | Ledger and snapshots | `store/atomic.clj:39-62` | the record of what happened |
| 7.7 | **Grants and delegation records** (new) | do not exist | the collaboration graph itself: who may do what to whom |
| 7.8 | Enfilade artefacts | spine/links files (`store/enfilade.clj:261-293`) | leaks the shape of an investigation even with payloads protected |

---

## 8. Adversaries and capabilities

Each row: what it reaches **today**, what changes **tomorrow**.

- **8.1 A compromised agent.** Today: the shared token or loopback, and full reach over all
  27 tools — including `kb_share`, which inlines the whole universe
  (`demiourgia.clj:690-714`; the guard at `mcp.clj:1306-1310` is `root` or `all:true`) and
  the mutating writes. Tomorrow: unchanged reach unless §4 lands. This is the highest-leverage
  gap: there is no authorization to compromise.
- **8.2 A prompt-injected agent with legitimate credentials.** Today indistinguishable from a
  legitimate agent: `call-tool` dispatches on tool name only (`mcp.clj:1386-1465`). Tomorrow
  the *expected* case — and the framework's own ingest path can carry an injected
  instruction from a third-party document into an agent's context. Blunted by least
  privilege per agent (read-only by default), a human-gated class for destructive/export
  ops, and an unbroken record.
- **8.3 An over-privileged or curious insider.** Today the token is all-or-nothing
  (row 5.18) and export exposes everything. Tomorrow entitlements ease down per role/cosmos —
  and note that reads are not even logged, so insider access is not reconstructable (§10/G-split).
- **8.4 A remote peer that lies or probes.** Today F2a is read-only and local-file-backed; no
  signature verification (`federation.clj:72`). The ranking-oracle leak is documented but not
  bounded by the five F2 budgets — D1 requires a separate per-requester **query budget**
  (`federation-semantic-sketch.md` §2). Tomorrow a peer is a party to the incident.
- **8.5 A malicious document through Anagnosis.** Today: loud structured failures
  (`anagnosis.clj:101-128`), `ProcessBuilder` **argument list** (no shell injection,
  `scripts/anagnosis_ingest.clj:59-91`), pure jsoup parsing, namespace-aware DOCX XML
  (`formats/docx.clj:48-62`). Missing: file-size cap (`:119`), ZIP decompression-bomb guard
  (`:48-52`), extractor timeout and sandbox (`:81-107`), extracted-text cap.
- **8.6 A local non-operator process.** Today full reach on loopback with no token; otherwise
  whatever the token holder has. Tomorrow: the bytes are readable regardless of the gate.
- **8.7 A network attacker.** Today no TLS anywhere, so on a non-loopback bind the token
  travels in clear text; no per-request read timeout is expressible with
  `com.sun.net.httpserver` (`transport/http.clj:18`). Tomorrow network exposure is structural.
- **8.8 The dashboard.** Aggregates exactly the internals kept off the wire (paths, sizes,
  model ids/pins, coverage, budgets, degraded flags). Mitigation is the four constraints in
  §1.3 — no new auth model needed.
- **8.9 The aggregator (new).** Under §3-B it sees every contributed payload in plaintext. If
  that is unacceptable, it needs per-source keys plus re-encryption, or a trusted-operator
  aggregator role.

---

## 9. What already exists (honest inventory)

Legend: **ENFORCED** · **CONVENTIONAL** (documented, no runtime check) · **ABSENT**.

### 9.1 Integrity and durability

| Mechanism | Where | Status | Honest limit |
|---|---|---|---|
| Content addressing; supplied topos verified against derived digest | `demiourgia.clj:222-258` (`:topos-mismatch` at `:251`) | **ENFORCED** on the validated path | low-level `cosmos/admit` accepts any topos (`cosmos.clj:27`); backlog item 10 |
| Boot-boundary digest re-verification | `store/verify-cosmos!` (`store.clj:24`), called at `mcp.clj:1648` after restore **and** WAL replay | **ENFORCED** | proves consistency, not authenticity |
| Windowed reads verified at one choke point | `store/enfilade.clj:261-293` | **ENFORCED** | `:syntagma` not expanded |
| Atomic + forced single-file writes | `store/atomic.clj:39-62` | **ENFORCED** | parent directory not fsynced |
| CAS generations + cross-process file lock; WAL CAS-checked append | `store/cas.clj:25-118`; `store/journal.clj:39-43,135-146` | **ENFORCED** as concurrency control | **not** an integrity or authorization proof |
| Merge with conflict refusal and per-topos provenance union | `cosmos.clj:106-125,127-157` | **ENFORCED** | the basis of §3-B |

### 9.2 Confidentiality

| Mechanism | Where | Status |
|---|---|---|
| Path/URL scrubbing in error payloads | `redact/message` (`redact.clj:51-62`) | **ENFORCED at those sites only** (its own docstring says so) |
| Everything at rest | plaintext EDN/JSON/blocks | **ABSENT** |
| Transport | no TLS in `src/` | **ABSENT** |

### 9.3 Access control

| Mechanism | Where | Status |
|---|---|---|
| Loopback default + non-loopback bind refusal without a token | `transport/auth.clj:44-58`; wired `transport/http.clj:108`, `facade.clj:625` | **ENFORCED** at startup |
| Optional static Bearer token, constant-time compare, checked before parsing | `transport/auth.clj:27-41`; `transport/http.clj:115-121`; `facade.clj:632-635` | **ENFORCED** when configured |
| Local write authorization / roles / per-actor identity | grep finds none; `call-tool` dispatches on name only (`mcp.clj:1386-1465`) | **ABSENT** |
| Federation policy predicates, enforced per target | `federation.clj:82-96,250-264` | **ENFORCED** for federation — the shape to reuse locally |
| Grants, delegation, possession proof | none | **ABSENT** |
| Oracle query budget; rate limiting | five F2 budgets only (`federation.clj:158-165`) | **ABSENT** |
| Request caps + bounded handler pool (8 MiB, 16 threads) | `transport/http.clj:35-37,105-110`; `facade.clj:567-569,622-628` | **ENFORCED** |

### 9.4 Provenance and audit

| Mechanism | Where | Status |
|---|---|---|
| `:source` records (uri/format/license/retrieved-at/extractor) | `anagnosis.clj:152-167,232-237`; driver fills `:retrieved-at` from mtime or `--retrieved-at` (`scripts/anagnosis_ingest.clj:130-131`) | **ENFORCED** as data; time is caller/mtime-derived |
| `:adoption` records | `types/adoption.clj:22-49` | **ENFORCED** as data |
| `:demiourgos` name (and optional `:key`) in the identity recipe | `demiourgia.clj:76-86,245-248` | **CONVENTIONAL** — no verification path (row 5.16) |
| Pinned model identity `<name>@sha256(canonical string)` committing to runtime/weights/tokenizer/pooling/normalisation/budget/dim/prefixes | `embedding.clj:70-95` | **ENFORCED** as a key; a ready-made place to hang signatures |
| WAL records | `{:op op :args args}` (`mcp.clj:1132,1176`) | **ABSENT**: no caller, no time, no actor |
| Access log / read record | none; startup banner only (`transport/http.clj:185-188`) | **ABSENT** |
| Timestamps in `src/` | federation budget clock (`federation.clj:170`), an in-memory never-persisted `:at` (`mcp.clj:999,1008`), Anagnosis `:retrieved-at` input | **effectively ABSENT** for "who did what, when" |

### 9.5 Sharing and export

| Mechanism | Where | Status |
|---|---|---|
| Transclusion as the model (no copy); global refs `kosmos:<key-id>:<topos>` | methexis; `ref.clj`; `federation-sketch.md` | **ENFORCED** as data |
| Default federation policy: deny payload, allow metadata | `federation.clj:89-96` | **ENFORCED** at the handler seam |
| `kb_share` inlines payload as EDN | `demiourgia.clj:690-714`; guard `mcp.clj:1306-1310` | **ABSENT policy** — the guard is a context-window guard |
| `kb_resolve materialize:true` merges remote payload into the served cosmos | `mcp.clj:1351-1384`; `federation.clj:367-381`; `merge-cosmoi` | **ENFORCED** as an explicit act — and the **counterexample** to revocation |
| Signed manifests / verification | `federation.clj:72` (deferred) | **ABSENT** |
| Third-party-verifiable export | `kb_cite` ordered rows (`docs/CURATION.md`) | **PARTIAL**: readable, unsigned |

### 9.6 Ingestion
Loud malformed-input failures, argument-list `ProcessBuilder`, pure jsoup, namespace-aware
DOCX XML. Resource limits and extractor sandboxing **ABSENT** (§8.5, R8).

---

## 10. Gaps, ranked under the permission-system model

| Rank | Gap | Today | Severity | Note |
|---|---|---|---|---|
| 1 | **Actor identity + possession proof + verified requester** — nothing in the request path verifies who is calling; `:anonymous` is the write default | ABSENT | **Blocking** | nothing else can be enforced without it (§4.1) |
| 2 | **Local write authorization with the scope/aspect vocabulary** — 27 tools all-or-nothing; federation's policy shape is right there to reuse | ABSENT | **Blocking** | an injected agent and the commander have identical power (§8.2) |
| 3 | **Grants as signed records + delegation chain + revocation** — needed by both (A) and (B) | ABSENT | **Blocking** | the grant *is* the collaboration primitive (§4.2) |
| 4 | **Audit: actor, trusted time, and a read record** — WAL has `{:op :args}`; no persisted clock; reads leave no trace | ABSENT | **Blocking** | IR *is* "who did what, when" |
| 5 | **Tamper-evidence** — a local writer can rewrite store, ledger, sidecar and generation file; `verify-cosmos!` proves consistency only; CAS is not an authenticity proof | ABSENT | **Blocking** | the adversary who matters for evidence |
| 6 | **Composition/aggregation policy for shared and granted views** (§3-B) | ABSENT | **High** | the "shared cosmos" question |
| 7 | **Confidentiality at rest, incl. derived data** | ABSENT | **Blocking** if evidence is sensitive | needs per-cosmos keying, which also enables crypto-shredding |
| 8 | **Machine-action attribution and delegation on the wire** — caller-supplied `:requester`; unverified `:demiourgos` | ABSENT | **High** | folded into #1/#3 but visible on its own |
| 9 | **Cross-cosmos signed manifests (F2c)** — design-only | PARTIAL | **High** | becomes required for third-party sharing |
| 10 | **Compartmentalisation** — one served cosmos + registry per process (`mcp.clj:1599-1676`); no per-incident routing/keying | ABSENT | **High** | a cosmos value is already isolated → routing/keying, not new structures |
| 11 | **Denial / abuse** — ingest resource limits, oracle query budget, rate limiting, no read timeout | PARTIAL | **High** | a hostile document or probing peer takes IR down |
| 12 | **Dashboard disclosure surface** | ABSENT | **Medium** | §1.3's four constraints are the mitigation |
| 13 | **Retention vs erasure** — no delete path, no PII concept, immutability by construction | ABSENT | **Blocking** if PII in scope | architecture, not policy (§11.5) |
| 14 | **Transport security** for any non-loopback path | ABSENT | **Blocking** for remote operators | reverse proxy or JSSE (§5) |
| 15 | **Supply chain** — no lockfile/SBOM; dev/alias deps unscanned | PARTIAL | **Medium** | unchanged by IR |

---

## 11. IR-specific requirements derived from the context

Each is *derived* from §1–§3, then checked against the repo.

### 11.1 An unbroken evidentiary chain
**Derived**: for every material statement, an observer must answer who asserted/observed/
derived it, when, under whose authority, from which source, with which machine help — and
which **agent** did it on whose behalf. That means typed records, not one generic piece:

| Record | Meaning | Today |
|---|---|---|
| `observation` | "at 14:02 the EDR saw X" | ABSENT |
| `assertion` | "we believe the initial vector was phishing" | ABSENT |
| `hypothesis` | a revisable proposition with evidence for/against | ABSENT (ekdosis versions *documents*, not belief states) |
| `handover` | shift/role handover | ABSENT |
| `containment-action` | "we isolated host H at 14:10" | ABSENT |
| `decision` | "we will notify the regulator" | ABSENT |

The repo's idiom is the template: `:source` and `:adoption` are content-addressed records
pointing at what they concern, and `kb_cite` already emits ordered provenance rows
(`mcp.clj:180-182`). Missing: **actor, time, authority** and the taxonomy.

### 11.2 Legal hold / immutability mode
**Derived**: from the moment of the hold, the incident universe must be provably
unmodifiable, and the hold is itself a recorded act. **Today**: ABSENT — no mode, no seal.
Content-addressed immutability of individual pieces does not prevent new superseding pieces
or a wiped store.

### 11.3 PII handling without destroying the original
**Derived**: redaction/pseudonymisation is a **view** over a sealed original. **Today: the
mechanism exists.** A span piece is a *pointer plus a commitment*: `span-piece` stores only
`{:kind :span :source :off :len}` with no cached text (`span.clj:102-105`), renders by
deriving text from the source (`span.clj:110-112`), and its identity commits to that
extracted text (`span.clj:90-95`). Two caveats: (i) rendering needs access to the source, so
access control must be **at render time** — exactly the missing authorization (#1/#2);
(ii) a span's digest commits to the redacted text, so publishing a span address is a
confirmation oracle, the same argument D1 makes for vectors.

### 11.4 Sharing with outside parties — transclusion-only, and the measured counterexample
**Derived**: a recipient gets a **reference**, not a copy, so revocation is meaningful.
**Today**: PARTIAL. The model is native and the federation default is right, but the two
shipping sharing acts **are copies**: `kb_share` inlines payload EDN
(`demiourgia.clj:690-714`), and `kb_resolve materialize:true` merges remote payload into the
served cosmos (`mcp.clj:1373`). D1 says the same of vectors
(`federation-semantic-sketch.md` §1). **The repo contains both the right model and two
working counterexamples; which is used must become a policy decision, not a caller's choice.**

### 11.5 Retention vs erasure
**Derived**: evidence survives legal hold; PII may have to be erased; retention schedules
must be enforceable. Immutable append-only data and erasure conflict; only an architecture
resolves it. Candidate answers (argue, do not adopt):
- **A. Sealed originals + redacted derived views** — the original stays immutable, the
  *served* thing is a redacted arrangement over spans/transclusions (§11.3).
- **B. Per-cosmos/per-incident keys + crypto-shredding** — payloads (and the sidecar)
  encrypted under a key; erasure is destroying that key. Legal hold becomes a key-retention
  question. Needs a key store, which does not exist.
- **C. Per-piece keys** — finer erasure, much higher key-management cost; probably wrong under
  content addressing (a piece may be cited elsewhere).
- **D. Retention policy as data + expiry/compaction over the ledger** — not confidentiality,
  but the missing operational half of A–C.

### 11.6 Attribution and delegation
**Derived**: "agent A1 acts for operator A, under grant G, for cosmos/incident X", recorded
on every write and checkable at read time. **Today**: ABSENT (§4.3).

### 11.7 Real-time collaboration
**Derived**: concurrent writers, surfacing conflicts. **Today**: structurally present
(`merge-cosmoi` refuses same-topos-different-piece, `cosmos.clj:127-157`; CAS refuses stale
commits, `store/cas.clj:91-118`; immutable pieces mean disjoint writes never conflict),
operationally absent: a refused CAS write says `{:conflict {:expected E :actual A}}` and
nothing says whose write won; no presence; no session model tying writers to actors.

### 11.8 Incident scoping and isolation
**Derived**: cosmos A's evidence must not leak into cosmos B's view. **Today**: ABSENT as
routing; isolation is currently a *deployment* property (one process serves one cosmos and
one registry, `mcp.clj:1599-1676`). Cheap to fix because a cosmos is already an isolated
value — under §3-B, a per-operator view *is* the isolation boundary.

### 11.9 Third-party-verifiable export
**Derived**: an outsider verifies an export without trusting our server. **Today**: PARTIAL —
content addressing + `kb_cite` give them something to check, but nothing is signed:
`kb_share` emits plain EDN, no manifest signature exists (`federation.clj:72`). The pinned-id
canonical-string construction (`embedding.clj:70-95`) shows the repo already knows how to
commit to a canonical string; a signature hangs in the same place — and with JDK Ed25519 that
needs no dependency [verified].

### 11.10 Requirements that exist nowhere in the repo (summary)
1. actor identity that is not a caller-supplied string; 2. a delegation/on-behalf-of binding
with an autonomy level; 3. per-action records with a trusted time and recorded authority;
4. the IR record taxonomy; 5. legal-hold/seal mode; 6. redacted derived views with
render-time access control; 7. encryption at rest and any key management; 8. crypto-shredding;
9. signed manifests and verification; 10. an oracle query budget; 11. per-incident routing
and keying; 12. a verification procedure an outsider can run; 13. ingest resource limits and
extractor sandboxing; 14. a read-access record; 15. **grants and a grant checker**; 16. **a
composition/aggregation policy for shared views**.

---

## 12. Options per requirement

### 12.1 Identity for callers

| Option | Trade-off |
|---|---|
| **A. Single static token** (`KB_AUTH_TOKEN`) | zero work; cannot express identity, delegation or per-cosmos scope |
| **B. Per-agent keys + possession proof (JDK Ed25519)** | identity, revocation by disabling a key, no new dependency; needs key distribution and a canonical request encoding |
| **C. JWS/JWT-shaped tokens on the wire** | interop with existing tooling; adds nimbus (closure 0 if needed); JWT gives expiry/claims for free |
| **D. mTLS between agents and server** | strong machine identity; CA + per-agent cert issuance/rotation; awkward for ad-hoc human agents |
| **E. OAuth 2.1 per the MCP authorization profile** (HTTP only) | standards-based, boring, and the spec already says STDIO uses env credentials; needs an authorization server (deployment) |

**Recommendation candidate: B for agents on both transports; E for the HTTP/human layer if an
AS is available; C only if JWS interop is actually required; D deferred.**

### 12.2 Authorization on the local surface

| Option | Trade-off |
|---|---|
| **A. Extend the federation policy-predicate shape to the local surface** (`{:name :aspect …}` over a context map, with `:write/:grant/:admin` added) | one vocabulary both directions; already tested and documented; needs a local context (actor, cosmos, op) that does not exist yet |
| **B. A role layer above the facade** (`role → allowed ops`, checked in `call-tool`) | simpler to write; introduces a second access-control convention |
| **C. Capability tokens** — the token encodes the op set | no server-side role table; token contents become a compatibility surface |

**Recommendation candidate: A**, for one convention and a default-deny posture on writes that
mirrors `default-policy`.

### 12.3 Grants (see §4.2)
**Recommendation candidate:** signed, content-addressed `:grant` pieces; receiver-verified
against its own grant set; revoked by superseding; `:not-after` expiry; kept out of any
served payload listing unless the maintainer accepts a public collaboration graph.

### 12.4 Audit, timestamps, attribution
| Option | Trade-off |
|---|---|
| **A. `:at` + `:actor` on WAL records** | cheapest step; additive; only durable in WAL mode; a local writer can still rewrite it |
| **B. A separate append-only audit ledger covering reads and writes** | captures exfiltration; another artefact to protect |
| **C. Actor/on-behalf-of/authority on the IR records** | makes the chain answerable; depends on §4 |
| **D. Monotonic counter + wall clock recorded together** | ordering survives clock skew (CAS generation is the natural counter) |

**Recommendation candidate: A + C + D together, then B.** Timestamps alone do not create an
audit trail if the writer can rewrite the ledger.

### 12.5 Tamper-evidence
| Option | Trade-off |
|---|---|
| **A. Signed append-only ledger** (Ed25519, no dep) | rewriting becomes detectable; a single server key only proves "our server said it" |
| **B. Signed records, reusing the pinned-id canonical-string construction** | verifiable pieces in isolation; signatures must **not** enter the topos recipe |
| **C. External notarisation** (publish the ledger root) | the only option that defeats a malicious operator; external dependency and metadata leakage |
| **D. OS/disk-level immutability** | cheap and real; not portable, not outsider-verifiable |

**Recommendation candidate: B, then A; C only if the maintainer says the adversary includes
the operator (§14).**

### 12.6 Confidentiality at rest and derived data
**Recommendation candidate: per-cosmos/per-incident key covering payloads *and* the vector
/ANN/zetesis sidecar**; host/disk encryption as a baseline, never a substitute; per-piece
keys rejected as the wrong granularity.

### 12.7 The dashboard
No options: reuse the gate, reuse redaction, never render a secret, degrade honestly, stay
read-only (§1.3). The shape is decided in `docs/research/web-interface-spec.md` (third route
on `transport.http`, same gate, same origin, no CSRF surface); this document only supplies
the constraint set and the re-opened R7 caveat (§15).

---

## 13. Phasing

### 13.1 The model-proving experiment (smallest end-to-end)
Two operators, two machines, two cosmoi, one grant, one merged view:
1. A and B each hold a keypair; each runs a cosmos they own; each has one agent with its own
   keypair.
2. A issues grant `G` to B's key-id, scope `#{:read :write :link}`, target incident `I`.
3. B's agent writes pieces **into B's cosmos only** (W1). A's agent writes into A's cosmos.
4. An aggregator merges both under `G` into a view; provenance per topos survives
   (`cosmos.clj:106-125`), conflicts refuse rather than overwrite.
5. B's agent attempts a write against A's cosmos: **refused** (either no write transport at
   all, or the local policy check mirrors §4).
6. A revokes `G` by superseding it; the view is recomputed with B's contributions **out**;
   A's cosmos is byte-unchanged.

That exercise proves identity, possession proof, grant semantics, receiver-side enforcement,
composition, provenance retention and revocation — on existing machinery plus the new pure
check.

### 13.2 Order

| Phase | Work | Why here |
|---|---|---|
| **P0** | Identity + possession proof (Ed25519, no dep); verified requester replaces `:anonymous` on writes; agent keys distinct from operator keys | nothing else is enforceable without it |
| **P1** | Local write authorization using the extended policy/aspect vocabulary (§12.2-A); grants as signed records; delegation chain recorded on every write; `:demiourgos` extension | turns "the caller is trusted" into "the caller is known and scoped" |
| **P2** | Composition/aggregation policy for shared and granted views (§3-B): aggregator role, inclusion rules, revocation by composition change | delivers W2/W3 without new write surface |
| **P3** | Audit: actor + trusted time on records, read record, the IR record taxonomy (§11.1); then tamper-evidence (signed records → signed ledger) | IR's own requirement; depends on P0/P1 identities |
| **P4** | Confidentiality at rest + sidecar, per-cosmos keys; crypto-shredding as the erasure mechanism; retention policy | the data-model decision, ideally before the record taxonomy freezes |
| **P5** | Cross-cosmos signed manifests (F2c) and outsider-verifiable export; oracle query budget | sharing with outside parties |
| **P6** | **(A) remote writes**, explicitly gated: write RPC, receiver-side verification, replay protection, rate limits, TLS, authority model; only if merge/aggregation proves insufficient | largest new attack surface; do it last, deliberately |

**P0 is LANDED** — the design and the delivered surface (config shape, canonical request,
refusal vocabulary, the MCP wire contract, and the P1 wiring that put a verified Prosopon in
place of `:anonymous` on writes) are recorded in
[`identity-model.md`](identity-model.md). Read that document, not this row, for what was
actually built.

### 13.3 Minimum bar before any exposure beyond today's loopback
**P0 + P1 + a retention/erasure decision + ingest resource limits + TLS termination.** Blunt
version: without verified actors and write authorization, none of the rest is a control.

### 13.4 Cheap enough to do while the current arc finishes
- `:at` + `:actor` fields on WAL records (`mcp.clj:1132,1176`) — additive, no protocol change.
- A read-access log line beside the existing error logging.
- Reuse `redact/message` on every new caller-facing string (dashboard included) — a
  convention, free.
- Ingest caps (file size, ZIP ratio/total, extractor timeout) — already backlog items 11–12.
- A `:demiourgos :key` presence warning on the write path — a hook today, policy tomorrow.
- A documented canonical request encoding for signatures (the prerequisite for P0) — pure
  design work, no dependency.

---

## 14. Open questions for the maintainer

1. **Who owns a shared cosmos?** A named scribe/operator, a service account, or each operator
   computing their own derived view? This decides the aggregator's trust.
2. **Are grants public or private?** A grant is a piece; pieces are plaintext and enumerable.
   Public default leaks the collaboration graph; private grants need a separate grant space
   or per-recipient encryption.
3. **Key distribution.** Operators need each other's public keys (the `_kosmosid` DNS TXT
   design covers cosmoi, `cosmos_id.clj:44-83`); agents need distribution from their operator.
   Is there a PKI, or does each operator hand out a key file?
4. **Are remote writes ever needed**, or is merge/aggregation (§3-B) sufficient? This is the
   (A)-vs-(B) decision.
5. **Does the aggregator see plaintext?** If not, per-source keys + re-encryption must be in
   scope from the start.
6. **Adversary for tamper-evidence**: network attacker, compromised agent, or the operator?
   Only external notarisation defeats the operator.
7. **Compliance regime** (GDPR/erasure, HIPAA, PCI-DSS, SOC 2, contractual retention) — or is
   this good practice? Drives retention/erasure from "tension" to "requirement". Must not be
   invented.
8. **Are agents principals or extensions of their human?** Affects revocation, rate limits
   and identity count.
9. **Are the IR record types (§11.1) wanted in the framework**, or downstream?
10. **Deployment shape**: one server per cosmos/incident, or one multi-incident server?
11. **Dashboard scope**: server health only, or per-incident evidence?
12. **Federation now or later?** The new context makes F2c manifests required; pull the arc
    forward or defer sharing?
13. **Timestamps**: merely recorded, or externally attested?
14. **Key custody**: operator-held, KMS/HSM, or customer-held? Crypto-shredding is only real
    if the shredder is not the adversary.

---

## 15. Assessment rows this context re-opens

| Row / risk | Current status | Why the new context re-opens it |
|---|---|---|
| 5.15 / 5.18 / 8.2 / 8.3 / 8.5 (**R1**) | PARTIAL — shared static token | a shared secret cannot express roles, per-cosmos scope, grants or revocation; §4 shows the shape that can |
| 5.16 / 5.17 | 5.16 GAP; **5.17 "N/A by absence — no credentials exist"** | credentials exist now (`KB_AUTH_TOKEN`), so 5.17 is assessable; identity is still a string |
| **R2** (integrity) | **CLOSED** | closed against accidental corruption; a local writer who recomputes digests passes → re-opens as tamper-evidence (#5) |
| **R7** (error disclosure) | **CLOSED** | redaction applies only where a message enters a payload; the dashboard, audit output and export add new message-to-caller paths → re-opens in scope |
| **R3** (transport) | PARTIAL | TLS still absent; remote operators make it blocking |
| **R4** (supply chain) | PARTIAL | unchanged, not closed (no lockfile/SBOM) |
| **R8** (ingestion) | NEW | the named trigger ("ingesting third-party content") is now the normal case |
| 5.28 / 8.15 / 8.16 (**R5**) | GAP | IR is the trigger the assessment names; now split as #4 |
| 5.33 / 5.34 / 8.10 (**R6**) | GAP | PII is present by assumption; legal hold sits on the other side of the same immutability |
| 8.7 (malware) | N/A "no execution surface" | the **driver** executes `pdftotext`/`ebook-convert` (`scripts/anagnosis_ingest.clj:59-91`); N/A in `src/`, live at the ingest boundary |
| 8.11 / 8.12 | GAP / **N/A "no PII concept"** | PII is in scope by assumption; spans make masking concrete (§11.3) |
| 8.14 (redundancy) | GAP | an incident universe has an availability requirement |
| 8.21 (network services) | PARTIAL | Ollama and Kubo remain unauthenticated (`transport/noema_client.clj:29-32`); a reachable model backend can be swapped |
| 8.24 (cryptography) | PARTIAL | signing/verification and key lifecycle are now needed; the JDK supplies the primitive [verified] |

---

## 16. Evidence index (compact)

- Trust model: `iso27002-assessment.md` §1.1; risks R1–R8 (§7 there).
- Auth: `transport/auth.clj:12-58`; `transport/http.clj:35-37,105-121,170-188`;
  `facade.clj:567-569,612-635`; `SECURITY.md`.
- Integrity/merge: `store.clj:24`; `store/enfilade.clj:261-293`; `store/atomic.clj:39-62`;
  `demiourgia.clj:222-258`; `cosmos.clj:27,106-125,127-157`.
- Concurrency: `store/cas.clj:25-118`; `store/journal.clj:29-163`; `mcp.clj:1132,1176`.
- Provenance/identity: `anagnosis.clj:152-167,232-237`; `types/adoption.clj:22-49`;
  `demiourgia.clj:76-86,245-248`; `embedding.clj:44-95`; `cosmos_id.clj:21-37,44-83`;
  `scripts/anagnosis_ingest.clj:121-135`.
- Federation (read-only seam, policy as data, budgets): `federation.clj:82-96,99-113,158-168,250-264,339-381`;
  `store/federation.clj:31-53`; `federation-sketch.md:129-141`;
  `federation-semantic-sketch.md` §1–2.
- Sharing/export: `demiourgia.clj:690-714`; `mcp.clj:1306-1310,1351-1384`.
- Spans: `span.clj:90-112`; `docs/CURATION.md`.
- Ingestion: `anagnosis.clj:101-128,194-231`; `formats/docx.clj:48-62`;
  `scripts/anagnosis_ingest.clj:59-91,119`.
- Tools/state: `mcp.clj:68-250` (27 tools), `:251-275` (op maps), `:1386-1465` (dispatch),
  `:1518-1521` (requester), `:1599-1676` (registry + requester defaults).
- Library facts: JDK check run in this session (JDK 17.0.20.1, SunEC, Ed25519 sign/verify);
  Maven Central POMs for `nimbus-jose-jwt:10.3`, `bucket4j_jdk17-core:8.14.0`,
  `bcrypt:0.10.2` + `bytes:1.5.0`; MCP specification *Authorization* (2025-06-18).

**Not groundable from the repo at the time of writing:** any web-interface design or
implementation; any per-actor identity, grant, role or ACL concept; key management; any
signature path; any compliance regime; any deployment shape or aggregator role. All are open
questions (§14), not findings.
