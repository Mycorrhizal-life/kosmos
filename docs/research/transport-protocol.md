# Is HTTP enough, or do we need our own layer 7? — a design-input memo

*Status: **design input and a set of questions for the maintainer — not a decision.** Nothing
here is implemented and nothing here is proposed as landed: no code, no test, no dependency, no
protocol. The question answered is the maintainer's own — "is the http stack enough, or would we
benefit from our own layer 7 protocol? research well before responding; this is just research
for, in the future, eventually deepening the stack." Every claim about existing behaviour carries
a `file:line`; every external claim carries a URL + section; reasoned-but-unverified claims are
marked `[INFERENCE]`. Written 2026-10-15 against the working tree at `989f2b33` (**note:** a
concurrent workstream is landing the P2 grant slice — `src/clojure/knowledgebase/grant.clj` is
untracked and `mcp.clj`/`cosmos.clj`/`mcp_test.clj` are modified — so `mcp.clj` line numbers may
drift by a few lines).*

*Revision 4 (2026-10-16): **citation hygiene.** §2's R1 row still spelled the wall budget "wall 2 s"
— the pre-`d9aab8a` phrasing; the code, the refusal keyword and the operator knob all say
**`:wall-ms`**, so the prose now does too. Every `koine.clj` citation was re-read against the
current blob rather than trusted, and all eleven had drifted (that commit inserted the comment
explaining the rename, and later ones moved the file again): `:141-165`→`:140-170`,
`:200-206`→`:201-207`, `:214-218`→`:215-218`, the five abort sites `:313/:316/:322/:357/:370`
→`:318/:321/:327/:362/:375`, `:304-330`→`:291-344` (the `visit` fold it describes), `:344-386`
/`:342-386`→`:346-390` (`resolve-closure`), `:203`→`:204`, `:206`→`:207`, `:311-313`→`:313-318`,
`:311-322`→`:313-327`, `:419-434`→`:424-439`. Re-reading the WHOLE document against `ccd8623`
then found the same drift in eight more files — `cosmos.clj` (`merge-cosmoi` `:152-160`→`:202-212`),
`facade.clj` (the Revision-3 refactor moved every anchor: the guard is now `:646-655`, the
statuses `:659,666,669`, the handler `:646-669`), `identity.clj` (`e35a1ec` moved the algorithm
derivation: `:113`→`:136`, `:163`→`:210`, `:284-344`→`:345-391`), `mcp.clj` (heavily rewritten:
`:1562-1568`→`:1927-1933`, `:2024`→`:2462`), `transport/http.clj` (my own Revision-3 refactor:
`:64`→`:65`, `:189-226`→`:154-187`, `:194-199`→`:159-162`, `:228-238`→`:190-199`, `:235`→`:197`,
`:286-289`→`:249-251`), `transport/noema_client.clj` (`:157-158,:210-213`→`:169-170,:222-223`),
`store/apothiki.clj` (`:22-40`→`:30-45`) and `store/kubo.clj` (`:9-12`→`:5-6`,
`:17-33,:44-52`→`:21-37,:39-52`, `:60-75`→`:57-77`) — all re-verified and corrected. The three
`mcp.clj:297` mentions are now explicitly labelled **as of `98c6f1d`'s parent**, because that
line no longer holds the old declaration: a historical anchor must say which tree it describes
rather than be re-anchored to a line that merely happens to be nearby. **No claim changed**, and
one was made more precise (§8 item 1: the wall check sits before the NEXT fetch, so an overrun is
noticed at the target after the one that caused it — nothing is cancelled mid-flight). Every
`file:line` in this document was verified line-by-line against `ccd8623`; re-check before
quoting, since `mcp.clj`, `facade.clj` and `zetesis.clj` are under active edit.*

*Revision 3 (2026-10-15): the `Origin` guard is now the SHARED `transport/auth.clj`
`allowed-origin?` and is applied by BOTH listeners (the facade `/kb` endpoint had the same
loopback+tokenless exposure and no guard at all — measured: a foreign-origin `{:op :cosmos.stats}`
POST was answered 200 with data); the `MCP-Protocol-Version` check moved ABOVE the method switch,
because the spec's MUST is about "a request", not about POST (measured before the fix: a GET with
an unsupported version got a 200 SSE stream). Both are pinned in
`test/knowledgebase/mcp_transport_conformance_test.clj` and `http_auth_test.clj`, and the guard is
recorded in `SECURITY.md` §"Origin validation (both adapters, before auth)". See §1.1, §1.3, §8.5.*

*Revision 2 (2026-10-15): §1.2 (the `Accept` claim was too strong — the MUST is on the client),
§1.1/§3 (the citations were refreshed against the fixed adapter and the new status codes added),
§5.4 and §8 item 5 (the MCP version/`Origin`/`Protocol-Version` conformance gap was FIXED — see
`docs/MCP.md` §"Transport contract" and `test/knowledgebase/mcp_transport_conformance_test.clj`).
The verdict of §0 is unchanged, and in fact strengthened: the defect was three declarations and
two header checks, all fixed inside HTTP.*

**Companion documents (read alongside, not duplicated here).**
`docs/research/federation-sketch.md` (CosmosId, `kosmos:<key-id>:<topos>`, transcopyright),
`federation-semantic-sketch.md` (D1/D2/D3), `koine-syndesmoi.md` (authored relations cross;
derived ones do not), `koine-permission-model.md` (verbs, axes, presets, budgets),
`security-hardening-spec.md` (§12/§13, the phasing), `web-interface-spec.md` (§10 placement),
`wikipedia-benchmark-sources.md` (§2, the scale verdict), `SECURITY.md` (the shipped limits and
the deferred-TLS decision), `docs/ROADMAP.md` (what is actually parked).

---

## 0. The recommendation, first

**Do not build a bespoke layer 7. HTTP is enough for every requirement this repo's own design
actually states — high confidence — and the two requirement classes where a bespoke L7 has real
prior art already have existing protocols (IPFS/libp2p for content-addressed block transfer;
SSE/WebSocket for server push), so the honest answer is "HTTP is enough for everything except X,
and X has an existing protocol."**

Three consequences, in order of importance:

1. **The distinction that decides this memo is "HTTP cannot" vs "we have not used this HTTP
   feature yet."** §1 inventories both. Almost everything on the second list is a feature to
   adopt *when its requirement arrives*, not evidence for a new protocol.
2. **The repo's requirements are payload-level, not transport-level.** Budgets, typed refusals,
   the no-vector-crosses invariant, provenance unioning and pinned model identity are all carried
   *inside* the message by pure code that already exists (`koine.clj`, `koine/ranking.clj`,
   `identity.clj`). A bespoke L7 would not make any of them easier; it would make their
   serialization harder and their debugging worse.
3. **If the day ever comes, adopt, do not invent** — an existing L7 at the adapter seam the repo
   already has. The seam is real and in use: `koine/CosmosHandler` (`koine.clj:140-170`),
   `koine.ranking/RankingShard` (`koine/ranking.clj:103-112`), `store/UniverseStore`
   (adapters under `store/`), and two JDK listener adapters
   (`transport/http.clj:241`, `facade.clj:643`).

**The measurement that would change my mind is named in §7 and §8, not argued around.** The
strongest evidence against the "we need a better protocol" hypothesis is already in the tree:
the *entire* HTTP transport costs **~1.1 ms per call on loopback** against **0.02 ms** for the
same handler over stdio in-process, and the canonical agent traversal turn measures **~10 ms
end-to-end over HTTP (~3.4 ms/hop)** (`docs/research/mcp-benchmarks.md:110-111`,
`docs/research/llmwiki-fitness.md:37`). Latency at this scale is dominated by search, embedding
and store barriers — never by the wire.

---

## 1. What the current stack actually carries (the honest inventory)

Two listeners, both `com.sun.net.httpserver/HttpServer` — `transport/http.clj:241` (streamable-HTTP
MCP on `/mcp`) and `facade.clj:643` (EDN request/response on `/kb`). Both import `HttpServer`
only, never `HttpsServer` (`SECURITY.md`, "TLS — deferred, pluggable at the transport adapter");
both share one access-control adapter (`transport/auth.clj`).

### 1.1 Genuinely used

| HTTP feature | Where it is used |
|---|---|
| **POST** carrying JSON-RPC 2.0 (MCP) / EDN (facade) | `transport/http.clj:154-187` (`post-message!`) and `:236-270` (the dispatch and its guards); `facade.clj:646-669` |
| **GET → SSE** (`Content-Type: text/event-stream`, one `: connected` + `retry: 3000` keep-alive event, then close) | `transport/http.clj:190-199` (`sse-stream!`) |
| **Status codes** 200, **202** (notification, no body), **401**, **403** (a foreign `Origin`), **405**, **413**, plus **400** for an unsupported `MCP-Protocol-Version` and for a body that is not one JSON-RPC message (Revision 2) | `transport/http.clj:236-270` (the guards + dispatch), `:104-105` (413); `facade.clj:659,666,669` |
| **Chunked response framing** (`sendResponseHeaders … 0`) for the SSE response | `transport/http.clj:197` |
| **Content-Length** for bounded request reading *and* as a pre-check for a 413 | `transport/http.clj:159-162`; `facade.clj:662-664` |
| **A hard request-body cap** (default 8 MiB, `KB_MAX_BODY_BYTES`) — the one HTTP-shaped bound that is real | `transport/http.clj:65,:154-187` |
| **A bounded handler pool** (fixed daemon pool, default 16, `:max-handlers`) | `transport/http.clj:66,:69-77,:234`; `facade.clj:644` |
| **`Authorization: Bearer`**, constant-time compared, checked *before parsing* | `transport/auth.clj:27-41`; `transport/http.clj:249-251`; `facade.clj:658-659` |
| **Loopback bind by default**, with a loud refusal to bind non-loopback without a token | `transport/auth.clj:44-58`; `transport/http.clj:270`; `facade.clj:642` |
| **`Origin` validation** and **`MCP-Protocol-Version`** validation (Revisions 2–3) | `transport/auth.clj:33-73` (the shared `allowed-origin?`, called by BOTH adapters), enforced `transport/http.clj:236-270`; the facade's guard is `facade.clj:646-655` |
| As a **client**: `java.net.http.HttpClient` → Ollama (pinned to **HTTP/1.1**) | `transport/noema_client.clj:169-170,:222-223` |
| As a **client**: `HttpURLConnection` + hand-rolled multipart → Kubo RPC | `store/kubo.clj:21-37,:39-52` |

### 1.2 Not used — "we have not used this feature yet" (the default case)

- **Content negotiation.** `Accept` is never read (the handler switches on method only,
  `transport/http.clj:236-270`). **Corrected in Revision 2:** that is conformant, and the claim
  this memo originally made was too strong. The spec's `Accept` requirement is on the **client**
  ("the client **MUST** include an `Accept` header, listing both `application/json` and
  `text/event-stream`", [MCP 2025-06-18 §Sending Messages to the Server](https://modelcontextprotocol.io/specification/2025-06-18/basic/transports#sending-messages-to-the-server));
  a server must merely return **one** of those two content types for a request, and every client
  MUST support both. This endpoint always answers `application/json` on the POST path (and 202 /
  `text/event-stream` on GET), so ignoring the header is a legitimate choice, not a gap.
- **Sessions and resumability.** No `Mcp-Session-Id`, no SSE `id:`/`Last-Event-ID` replay. The
  surface **declared `protocolVersion "2024-11-05"`** (`mcp.clj:297` as of `98c6f1d`'s parent — the
  pre-fix tree) while
  implementing the *streamable-HTTP* framing — a version whose transport (HTTP+SSE: a GET
  endpoint that MUST first emit an `endpoint` event) this endpoint never implemented. **Fixed in
  Revision 2** — see the note at the end of §8 item 5 and `docs/MCP.md` §"Transport contract".
- **Caching** (`ETag`, `Cache-Control`, `If-None-Match`), **conditional requests**, **range
  requests**, **redirects**, **429 + Retry-After**, **503 + backoff**, **CORS**, **compression
  negotiation**, **HTTP trailers**, **cookies**.
- **HTTP Message Signatures** (RFC 9421) and **Digest Fields** (RFC 9530) — signing is at the
  application layer by deliberate design (`identity.clj`), not the HTTP layer.
- **mTLS / client certificates** — never considered; see §5 on Matrix for the standard reason.
- **HTTP/2 or HTTP/3 multiplexing.** No adapter configures either; the client *pins* HTTP/1.1
  (`transport/noema_client.clj:170`). The JDK's `com.sun.net.httpserver` is an HTTP/1.1 server —
  there is no HTTP/2 API in it `[INFERENCE — from the implementation choice; nothing in the
  adapter or the JDK class configures a version]`.

### 1.3 Genuinely "this server / this stack cannot"

These are the only items that are *not* simply "unused feature", and each is narrower than it
sounds:

1. **No per-request read timeout.** `com.sun.net.httpserver` exposes none, so slowloris is bounded
   only by the byte cap and the pool — stated honestly in both adapters
   (`transport/http.clj:20-22`, `facade.clj:619-621`) and again as an open follow-up in
   `AGENTS.md`. A different HTTP server (Jetty/Undertow/netty) fixes this without any new
   protocol.
2. **No request cancellation.** With HTTP/1.1 the client's only lever is closing the connection,
   and the server has no way to notice that a peer's work should stop. HTTP/2 `RST_STREAM` and
   HTTP/3 express this. Today nothing needs it (see §2 R5).
3. **The facade listener does not check the method at all** (`facade.clj:646-669`): every method
   with a body is parsed as an EDN request. A method-not-allowed response is not missing from
   HTTP, only from that adapter. (It DOES now validate `Origin` — Revision 3 — with the same
   shared predicate as the MCP adapter, before its bearer check.)

**Nothing in the current requirement set is in the "HTTP cannot express it" class.** §2 is the
test of that claim.

---

## 2. Requirements derived from this repo's own design

Each is a design fact with a citation, followed by what it demands of a transport. The demand
column is the whole point: it separates payload-level bookkeeping from transport-level work.

| # | Requirement (source) | What it demands of a transport |
|---|---|---|
| **R1** | **Cross-cosmos resolution under five budgets** — `:depth` 16 / `:fetches` 256 / `:bytes` 8 MB / **`:wall-ms`** 2 s / `:handlers` 8, each independently enforced; exhaustion is a loud typed abort naming that same keyword, never a truncated window (`koine.clj:201-207`; the five aborts at `:318`, `:321`, `:327`, `:362`, `:375`) | A **bounded fan-out with byte-accurate accounting and an abort path**. Note the byte unit is the *payload*: `piece-bytes` is the UTF-8 length of `(pr-str piece)` (`koine.clj:215-218`). |
| **R2** | **Per-requester query budgets over the ranking oracle (F2d)** — a per-requester counter distinct from the five resource budgets (`federation-semantic-sketch.md` §2; the slot is `{:budget <pred>}` at `koine/ranking.clj:156-158`, unconsumed per `koine-permission-model.md` §5) | Per-**requester** accounting and a typed refusal. Not per-connection: the same requester may arrive on many connections, and two requester ids can share one connection. |
| **R3** | **No vector crosses a cosmos boundary (D1, decided)** — a shard returns only `{topos, rank, score?}`, never a vector and never a payload (`koine/ranking.clj:27-35,:103-112`; `federation-semantic-sketch.md` §1) | A **response-shape contract enforced at the serializer**, plus a policy gate on richness (`:scores` predicate, `koine/ranking.clj:161-168`). |
| **R4** | **The shard oracle is bounded, point-answer, advisory-only** — top-k per query under a pinned model; unavailable shards are an RRF input *flag*, never a throw (`koine/ranking.clj:32-35,:214-257`) | Small, independent, cancellable point queries; a **failure vocabulary distinct from a transport fault**. |
| **R5** | **Partial failure and typed refusals mid-fan-out** — `:unresolved-global-ref`, `:remote-error`, `:remote-timeout`, `:policy-denied`, `:budget-exceeded`, `:topos-mismatch`, `:remote-cycle` (`federation-sketch.md` "Error taxonomy"); "no silent partial results" (`federation-semantic-sketch.md` §7) | A **typed, in-band refusal** that survives round-tripping. Rendered as an HTTP status line, all of these collapse into one or two codes — which is exactly why they live in the body (`{:status :error :cause {...}}`, the repo's convention everywhere). |
| **R6** | **Requester identity = an Ed25519 possession proof over a byte-exact canonical request** — `kb-request\|v=1\|…\|target=…\|nonce=…\|ts=…\|transport=<stdio\|http>` (`identity.clj:345-391`); the transport is **committed inside the signature** (`identity.clj:136`) and a request minted for one channel is refused on the other (`mcp.clj:1927-1933`; `identity-model.md` §8 step 8) | The verifier must reproduce the signed bytes exactly. **The signature is transport-bound by value, and the transport vocabulary is a two-element set** — adding a third channel is a vocabulary extension plus a refusal, not a redesign. |
| **R7** | **Authored links cross; derived relations do not; published edges must be attributable** — "a published edge must be attributable, or any peer could inject 'X links to your piece'"; the named dependency is **signing**, not transport (`koine-syndesmoi.md` §7, §5) | A **signed publication**, verifiable against a cosmos-id (`identity.clj:210`, `key-id-of`). A transport cannot supply attribution; only a signature can. |
| **R8** | **Pinned model identity and negotiation on the wire** — a bare name is refused (`:model-not-pinned`), an unserved id is refused (`:model-not-served`), never a silent fallback (`embedding` + `koine/ranking.clj:186-189`; `federation-semantic-sketch.md` §9) | Capability advertisement + typed refusal. Pure payload data: `{pinned-id capability}`. |
| **R9** | **Provenance unioning across resolved windows** — a fetched piece enters at its **bare topos** with a `:koine` side map (`koine.clj:424-439`); `merge-cosmoi` unions origins per topos (`cosmos.clj:202-212`; `koine-syndesmoi.md` §1) | A merge rule on **values**, not frames. Transport contributes nothing. |
| **R10** | **CID/block storage and its IPFS/Kubo adapter** — Apothiki: one immutable digest-named block per piece plus a manifest (`store/apothiki.clj:30-45`); Kubo: **the whole universe snapshot as ONE block**, CID in a pointer file (`store/kubo.clj:5-6,:57-77`) | Block transfer. Today nothing partial is even expressible: the adapter transfers one whole-snapshot blob. |
| **R11** | **Scale** — complete enwiki is ~**76M pieces** / ~**148 GB** EDN / ~**233 GB** float32 vectors; the memo's own verdict is that the blocker is **ingest, storage shape, and whole-cosmos-in-memory restore** (`wikipedia-benchmark-sources.md` §2) | Streaming/incremental storage and sharded ANN. **The scale memo does not name transport as a constraint at any tier.** |
| **R12** | **The core is deliberately storage- AND transport-agnostic** (`AGENTS.md` constraint 1; enforced by `test/knowledgebase/architecture_test.clj:20-24,:30-42` — I/O only under `store/`, `facade`, `transport/`, and the namespace graph must be acyclic) | Any protocol decision lives at the adapter. A bespoke L7 that changes what the core must know violates constraint (a) by construction. |

---

## 3. Requirement-by-requirement verdict

| # | Verdict | Why |
|---|---|---|
| R1 budgets | **Payload bookkeeping — not a transport concern.** HTTP suffices trivially; a bespoke L7 adds nothing and would have to *re-implement* byte accounting. | The accounting is already a pure fold over a state map (`koine.clj:291-344`, `visit`). Note the one honest gap: `:wall-ms`/`:bytes` abort **our** materialization; nothing cancels the remote's work. |
| R2 query budget | **Payload bookkeeping + a rate concern.** HTTP sufficed-in-principle (429/Retry-After, or an L7 proxy) but the *deciding context* is the policy predicate over `{:requester :model :k}` (`koine/ranking.clj:39-43`). | Keeping it in the pure layer is what makes it testable; moving it to a transport would put a policy decision in the wrong place. |
| R3 no vector crosses | **A policy/shape property, not a protocol property.** The contract is enforced by a protocol that *has no method returning a vector* (`koine/ranking.clj:103-112`). | A transport can only *violate* it (a session log, an observability middleware that records bodies, a cache). Binary/framed protocols make accidental disclosure easier, not harder. |
| R4 bounded point oracle | **HTTP suffices.** Many small independent requests is HTTP's home turf. | The oracle's freshness/size profile (`k=10`; tiny answers) is exactly what a simple GET/POST is good at. |
| R5 typed refusals | **HTTP carries them; it does not express them.** The repo already puts them in the body — a JSON-RPC *method* error rides a **200**, while input the transport cannot accept at all is an HTTP 4xx with a JSON-RPC error body (Revision 2: `transport/http.clj:154-187`) | A bespoke protocol could make refusals first-class *frames*; that is a real (small) design improvement with a real cost: every client must learn a private refusal registry. The repo's existing convention — a `{:status :error :cause …}` value, never a throw (`koine/ranking.clj:32-35`) — already achieves the property that matters. |
| R6 possession proof | **HTTP is fine; the signature is app-level by deliberate choice.** `transport=stdio\|http` is one committed field. | RFC 9421 signs *selected HTTP components* and does **not** cover content without RFC 9530 ([RFC 9421 §1, §7.2.8](https://www.rfc-editor.org/rfc/rfc9421.html#section-7.2.8)), and an HTTP-layer signature is exactly what a TLS-terminating proxy complicates ([RFC 9421 Appendix B.3](https://www.rfc-editor.org/rfc/rfc9421.html#appendix-B.3)) — which is the deployment `SECURITY.md` recommends. The repo's canonical request commits to `op`, `args-digest`, `target` and `on-behalf-of`, none of which exist at the HTTP layer. **RFC 9421 would duplicate, not replace, `identity.clj`; it is at most an *additional* hop-integrity mechanism, not an alternative identity system.** |
| R7 attributable publication | **A transport cannot supply attribution.** This is a **signing** gap, named as such (`koine-syndesmoi.md` §7: "that is the named dependency, not something to fake"). | Waiting on signing, unchanged by any transport decision. |
| R8 pinned model | **Pure payload.** | A capability advertisement over any channel. |
| R9 provenance unioning | **Pure value semantics.** | `merge-cosmoi` already unions the side map. |
| R10 block store | **HTTP suffices today; this is the one place a bespoke L7 has real prior art — and it is already built by someone else.** | The Kubo adapter moves one whole-snapshot block (`store/kubo.clj:57-77`): no partial fetch exists to optimise. If partial, multi-source, ledger-aware block transfer ever becomes a requirement, that is Bitswap/GraphSync/CAR + Trustless Gateway (§5), not a new protocol. |
| R11 scale | **Not a transport question.** | The scale memo's own verdict is storage/ingest/restore (`wikipedia-benchmark-sources.md` §2). |
| R12 agnostic core | **Satisfied by the current seam.** | `CosmosHandler` is the adapter seam; a network handler is F2c and touches no core code (`koine.clj:140-170`, and `koine.clj`'s docstring: "handlers ARE the adapter seam"). |

### The one place multiplexing would actually help — and the reason it doesn't yet

Fan-out to **distinct cosmoi** is HTTP's easy case: independent requests, independent
connections, no shared framing problem. Multiplexing only pays when **one peer** must serve
**many concurrent** sub-requests on one connection — the Bitswap case, where a single peer serves
hundreds of blocks and per-request connection setup and head-of-line blocking dominate. Today:

- the resolver is **sequential** — a single `loop` over a queue visiting one target at a time
  (`koine.clj:346-390`), so *our own dispatch* is the latency floor, not the wire;
- the handler cap is **8 distinct handlers** (`koine.clj:207`), and the fetch budget 256
  (`koine.clj:204`) — so a fan-out is tens of requests, not thousands;
- the measured cost of one full HTTP call on loopback is **~1.1 ms** against **0.02 ms** for the
  same handler over stdio (`docs/research/mcp-benchmarks.md:110-111`).

`[INFERENCE]` Therefore the first latency lever, if fan-out ever measures badly, is **client-side
concurrency plus HTTP/2** — both available today — not a new protocol. The measurement that would
settle it is named in §7 (T1).

---

## 4. Three candidate directions, and what YAGNI strips from each

Presented in my order of preference, and deliberately **only three** — a survey of every protocol
ever built would be protocol astronomy.

### A. Stay on HTTP; adopt individual features as their requirement arrives — **RECOMMENDED**

Build nothing now. The candidate features, each tied to a requirement, not to fashion:

| Feature | Requirement it serves | Trigger |
|---|---|---|
| HTTP/2 in the **client** (`HttpClient$Version/HTTP_2`, a one-line change from the current pinned HTTP/1.1 at `transport/noema_client.clj:170`) | R1 fan-out latency to one peer | T1 in §7 measures per-request setup dominating |
| Correct MCP conformance: `Accept`, `MCP-Protocol-Version`, `Mcp-Session-Id` if sessions are wanted | R5/R4 — interop with real clients | a client that actually enforces the spec |
| `429` + `Retry-After`, `503` + backoff, per-request read timeouts | R2 abuse bounds; slowloris | R2/exposure beyond loopback |
| RFC 9530 `Content-Digest` (+ RFC 9421 if a proxy terminates TLS) | R6 hop integrity only | a mandatory TLS-terminating proxy in a hostile network |
| Conditional/range `GET` for snapshot and block mirroring | R10 mirror-fetch (not resolve) | a mirror deployment |
| SSE/WebSocket | *nothing today* — see §7 T4 | push becomes a requirement |

**Stripped (and why).** No new framing, no new serialization, no new addressing, no new discovery,
no new signing, no new session layer, no multiplexing until T1, no push until T4. Each of those
is either an unused existing HTTP feature (the whole of §1.2) or something the repo already got
right in the payload.

**Honest cost of A.** It is not free: it means accepting (i) the slowloris gap until a different
HTTP server is chosen, (ii) HTTP/1.1's lack of cancellation until HTTP/2 is turned on, and (iii)
the conformance drift in §1.2. All three are *bounded, nameable, and fixable inside HTTP*.

### B. Adopt an existing non-HTTP L7, at the seam, only where it fits

Not "a protocol" — one of three specific adoptions, each with a named owner upstream:

| Fit | Existing protocol | What it would buy | Verdict today |
|---|---|---|---|
| Block transfer between cosmoi | IPFS Bitswap / GraphSync / CAR + Trustless Gateway (§5) | multi-source parallel block fetch, partial DAG selection, per-peer accounting | **not a requirement**: Kubo stores one whole-snapshot block (`store/kubo.clj:5-6`) |
| Server → client push (backlinks, notification, presence) | SSE (already half-built, `transport/http.clj:190-199`) or WebSocket | resumable push without a second trust model | **not a requirement**: `koine` is pull-only (`koine.clj:346-390`); remote backlinks explicitly deferred |
| Typed streaming RPC if the tool surface ever needs it | gRPC over HTTP/2 | streaming + typed errors in the status channel | **not a requirement**: the surface is request/response JSON-RPC with 27 tools |

**Stripped (and why).** Adopting IPFS *as the federation transport* would import libp2p's
multiaddr/multistream-select/noise/yamux/Kademlia/hole-punching stack (§5) to solve discovery,
NAT traversal and peer identity that this repo **already solves differently and deliberately**:
addressing (`ref.clj:13-52`), discovery (`_kosmosid.<domain>` DNS TXT, `federation-sketch.md`
"DNS discovery"), and identity (`identity.clj`, `cosmos-id/key-id`). The koine is not an ad-hoc
peer swarm; it is an operator-declared registry read once at boot (`store/koine.clj:29-31`). So
the only part of IPFS that could ever be relevant is *block transfer*, and only if partial
multi-source fetch becomes a requirement.

**Honest cost of B.** Every adoption imports an upstream's operational surface (relays for
libp2p NAT traversal; a signalling path for WebSocket; an L7 proxy for gRPC — see §5). It buys
capability the repo does not need yet, in exchange for a dependency whose release cadence the
repo does not control. That is a bad trade *now* and a good trade *if and only if* T3/T5/T6 fire.

### C. Invent a bespoke L7 — **NOT RECOMMENDED**

**Stripped, and this is the whole argument.** Take the list of things a bespoke L7 would have to
carry and remove every item that either already exists off the shelf or is already carried in the
payload:

| Candidate feature | After stripping |
|---|---|
| Framing + serialization | HTTP/1.1 framing + chunked, or EDN/JSON — **exists** |
| Multiplexing, flow control, backpressure | HTTP/2/3 (or yamux if you must) — **exists** |
| TLS, congestion control, retransmission | TLS 1.3 + TCP/QUIC — **exists** (and `SECURITY.md` just decided TLS is a pluggable *adapter* concern; a bespoke L7 multiplies that decision) |
| Identity, discovery, addressing | `identity.clj`, DNS TXT, `ref.clj` — **already in the repo** |
| Typed refusals, budgets, pinned models, provenance | **already carried in the payload** by pure code (§2) — moving them *into* the framing buys a private registry every client must learn |
| Rate limiting, observability, caching, proxies, middleboxes, load balancing | **given free by HTTP** today; a bespoke L7 forfeits all of it |

**The stripped remainder is empty.** That is the finding of this memo: there is no feature the
repo needs that HTTP cannot carry, and no feature a bespoke L7 would carry that the repo does not
already have somewhere else.

---

## 5. Prior art, and what it cost whom

### 5.1 Xanadu's own protocol — the lineage this repo claims

**They did build one, and it is documented.** Xu88.1's **FeBe** (Front End / Back End protocol) is
a bespoke, stateful, line-oriented 8-bit ASCII RPC protocol with numeric command codes, its own
in-band negotiation (`\n P0~` ⇄ `\n P0~`), and terminators that "do not reserve any escape codes
within data transmissions" ([FeBe Protocol](http://open.xanadu.com/green/febe/protocol.html);
[FeBe Example](http://open.xanadu.com/green/febe/example.html);
[Fe vs. Be](http://open.xanadu.com/green/febe/fe-vs-be.html)). It existed because the *semantics*
did not exist anywhere: tumbler addresses
([Addressing](http://open.xanadu.com/green/febe/addressing.html)), three-ended links
([Links](http://open.xanadu.com/green/febe/links.html)), edit-surviving links, structural version
comparison. A pre-FeBe 1984 XOC design document contains an explicit protocol grammar and treats
the backend as an "Ethernet-based resource"
([facsimile](https://sentido-labs.com/en/library/201904240732/Xanadu%20Hypertext%20Documents.html)).
Nelson 1965, by contrast, specifies **no** network protocol at all — it defers I/O outright
("These are problems of housekeeping, I/O and display, for which many solutions are possible",
[PDF p.4](https://andymatuschak.org/files/papers/Nelson1965.pdf)).

**What it cost.** The team also built the persistence and distribution runtime ("persistent
object systems, distributed object-message systems… All this we built ourselves",
[Udanax Gold](http://udanax.xanadu.com/gold/index.html)); the client side was raw enough that
"just the code to get a piece of text out of the Xanadu back end was something like 20 lines of
very, very hairy C++" (Rob Jellinghaus, quoted in [The Curse of Xanadu, Wired 1995](https://www.wired.com/1995/06/xanadu/));
and the protocol has **no TLS, no auth beyond an `x-account` login command, no rate limiting, no
caching layer** — front ends negotiated and parsed it themselves. Two incompatible codebases
(Green 1988, Gold 92.1) shipped nothing
([xanadu.com/tech](https://xanadu.com/tech/)).

**The lesson for this memo, stated narrowly.** Xanadu's protocol was not absurd — it existed to
expose semantics HTTP-likes had none of. But *this* repo already carries its Xanadu-specific
semantics **inside the payload** (`kosmos:` refs, topoi, spans, provenance, `:status/:cause`
values) over an off-the-shelf L7. It therefore has the benefit Xanadu paid for, without the
cost — provided it does not now invent a protocol to carry what the payload already carries.
Note also that rule 2q of the Xanadu requirement set was "the client-server communication
protocol is an openly published standard"
([archived FAQ §2](https://web.archive.org/web/20240128063850/https://www.xanadu.com.au/general/faq.html)) —
a standard is best obtained by *adopting* one.

### 5.2 HTTP-shaped federation at scale (they chose HTTP, and paid for everything else)

- **ActivityPub** is explicitly an HTTP profile: content negotiation is the wire contract,
  delivery is `POST` to an inbox, collections are `GET`
  ([AP §3.2](https://www.w3.org/TR/activitypub/#retrieving-objects), [§7](https://www.w3.org/TR/activitypub/#server-to-server-interactions)).
  It defines **no** streaming, push, framing or session — real-time is bolted on outside the spec
  (Mastodon runs a separate streaming tier so it can bypass nginx,
  [Mastodon scaling](https://docs.joinmastodon.org/admin/scaling#streaming)). Auth is an
  unstandardised bolt-on: the REC says "no particular mechanism for verification is
  authoritatively specified" ([AP §3](https://www.w3.org/TR/activitypub/#obj)), and the de-facto
  HTTP-Signature binding to `(request-target) host date digest` breaks when intermediaries rewrite
  headers. **Paid:** nginx + Puma + a streaming tier + Sidekiq fleets + PgBouncer in transaction
  mode ([Mastodon scaling](https://docs.joinmastodon.org/admin/scaling)); a long dual-stack
  period speaking both draft-cavage and RFC 9421 ([Mastodon FEDERATION.md](https://github.com/mastodon/mastodon/blob/main/FEDERATION.md));
  an invented relay tier plus a *second* signature scheme inside payloads for relayed objects
  ([Fedify relay](https://fedify.dev/manual/relay)); and the sharpest trade on record — enabling
  `AUTHORIZED_FETCH` means "no caching is possible" ([Mastodon config](https://docs.joinmastodon.org/admin/config/#authorized_fetch)),
  i.e. **an HTTP-layer auth choice destroyed HTTP-layer caching.**
- **Solid** is a *specialisation* of LDP-over-HTTP ([Solid Protocol §Relationship to LDP](https://solidproject.org/TR/protocol#relationship-to-ldp))
  and gets HTTP caching/resource semantics free — then must define authorization as first-class
  HTTP payloads (WAC via `rel="acl"`, [§Auxiliary Resources](https://solidproject.org/TR/protocol#auxiliary-resources)),
  OIDC identity (because HTTP has no cross-pod identity), and an **out-of-band notification
  layer** precisely because request/response cannot express "tell me when this changes"
  ([Solid Notifications Protocol](https://solid.github.io/notifications/protocol),
  [WebSocketChannel2023](https://solid.github.io/notifications/websocket-channel-2023)).
  **Paid:** strict origin checking forced significant reimplementation in NSS
  ([W3C Solid CG wiki](https://www.w3.org/community/solid/wiki/Supporting_material:_Applications_and_access_control_with_strict_origin_checking)),
  and the LDP document-centric interface is now itself criticised from inside the project as a
  performance and policy-granularity straitjacket
  ([*What's in a Pod?*, CEUR Vol-3279](https://ceur-ws.org/Vol-3279/paper6.pdf);
  [Verborgh, "Let's talk about pods"](https://ruben.verborgh.org/blog/2022/12/30/lets-talk-about-pods/)).
  *A critique attributed to Mark Nottingham could not be located and should not be cited
  [INFERENCE/unverified].*
- **Matrix** states the choice outright: "The mandatory baseline for server-server communication
  in Matrix is exchanging JSON objects over HTTPS APIs. **More efficient transports may be
  specified in future as optional extensions**"
  ([S2S §API standards](https://spec.matrix.org/latest/server-server-api/#api-standards)).
  It gets TLS/X.509, `.well-known` discovery (RFC 8615) and header auth free. It explicitly
  **rejected TLS-layer client auth for HTTP-layer signing** because "HTTP services like Matrix are
  often deployed behind load balancers that handle the TLS and these load balancers make it
  difficult to check TLS client certificates"
  ([S2S §Client TLS Certificates](https://spec.matrix.org/latest/server-server-api/#client-tls-certificates)) —
  the same reasoning as this repo's application-level envelope, and it cascades into a custom
  notary key-distribution layer ([S2S §Retrieving server keys](https://spec.matrix.org/latest/server-server-api/#retrieving-server-keys)).
  **Paid:** state resolution had to be rewritten (room version 4, "Hotel California"), and is
  *still* listed as open work in Matrix 2.0 ([Matrix 1.0](https://matrix.org/blog/2019/06/11/introducing-matrix-1-0-and-the-matrix-org-foundation/),
  [Matrix 2.0](https://matrix.org/blog/2024/10/29/matrix-2.0-is-here/)); one 20-user homeserver
  reached **274.9M rows / 51 GB** in `state_groups_state`
  ([synapse#7472](https://github.com/matrix-org/synapse/issues/7472)); horizontal scaling required
  a **custom replication protocol**, Redis pub/sub and vector clocks in the sync token
  ([How we fixed Synapse's scalability](https://matrix.org/blog/2020/11/03/how-we-fixed-synapse-s-scalability/)).
  And the fix for `/sync` bandwidth was an **HTTP-level** fix — sliding sync — shipped first as a
  separate proxy and then native ([Sunsetting the Sliding Sync Proxy](https://matrix.org/blog/2024/11/14/moving-to-native-sliding-sync/)).

### 5.3 Bespoke L7 for content-addressed transfer (IPFS) — and its HTTP-shaped alternative

- **Bitswap** is "a message-based protocol, as opposed to request-response": every message
  carries a wantlist and/or blocks, entries carry priority, a peer can answer `Have`/`DontHave`
  and advertise pending bytes, and wants can be cancelled
  ([Bitswap spec §1, §4.1, §6.1–6.2](https://specs.ipfs.tech/bitswap-protocol/)). That is
  genuinely beyond HTTP: **no wantlist, no priority, no cancel, no push, no per-peer ledger.**
- **GraphSync** transfers arbitrary selector-shaped DAG subsets "with a minimal number of
  independent requests", and its status codes include `11 Additional Peers` and
  `12 Not enough vespene gas ($)` — explicit hooks for peer discovery and **incremental payment**
  ([GraphSync spec](https://ipld.io/specs/transport/graphsync/)).
- **The cost is the whole stack.** Bitswap presumes a libp2p host, negotiated streams, a block
  store, a connection manager and content routing; libp2p adds multiaddr
  ([README](https://github.com/multiformats/multiaddr)), multistream-select, noise/TLS, a muxer
  with per-stream flow control ([yamux spec](https://github.com/hashicorp/yamux/blob/master/spec.md)),
  Kademlia DHT ([kad-dht spec](https://github.com/libp2p/specs/blob/master/kad-dht/README.md))
  and NAT traversal needing standing relays, AutoNAT and STUN servers, with browsers unable to
  dial directly ([hole punching](https://github.com/libp2p/specs/blob/master/connections/hole-punching.md)).
  GraphSync additionally requires an IPLD traversal engine on both sides and admits its own spec
  is "far from complete"
  ([GraphSync meta notes](https://ipld.io/specs/transport/graphsync/)).
- **The ecosystem's own answer converged on HTTP.** CAR files stream blocks but "have no internal
  index" ([CARv1](https://ipld.io/specs/transport/car/carv1/)); the **Trustless Gateway** adds
  `?format=raw|car`, `dag-scope` and `entity-bytes`, described as "a trustless equivalent of an
  HTTP Range Request", with `Etag` and CDN caching
  ([Trustless Gateway §2.2](https://specs.ipfs.tech/http-gateways/trustless-gateway/)); and
  libp2p is now pushing HTTP *over* libp2p streams and an HTTP `libp2p-PeerID` auth scheme,
  explicitly so implementations can use "HTTP caching, and layer 7 proxying and load balancing"
  ([libp2p HTTP spec](https://github.com/libp2p/specs/blob/master/http/README.md),
  [peer-id-auth](https://github.com/libp2p/specs/blob/master/http/peer-id-auth.md)).

**Read across these three:** the projects that invented bespoke L7s did so for capabilities that
plain HTTP genuinely lacked, and then spent years rebuilding the operational layer HTTP would have
given them. The repo has none of those missing capabilities in its requirement set (§2).

### 5.4 MCP's own transport choices, and why

stdio uses newline-delimited JSON-RPC with `stdout` reserved for the protocol
([MCP 2025-06-18, stdio](https://modelcontextprotocol.io/specification/2025-06-18/basic/transports#stdio)).
The HTTP transport **evolved**: 2024-11-05's HTTP+SSE (a separate SSE endpoint emitting an
`endpoint` event plus a POST endpoint,
[2024-11-05](https://modelcontextprotocol.io/specification/2024-11-05/basic/transports#http-with-sse))
was replaced by **Streamable HTTP** — one endpoint, POST + optional SSE, session ids via
`Mcp-Session-Id`, resumability via SSE `id` + `Last-Event-ID`
([2025-06-18](https://modelcontextprotocol.io/specification/2025-06-18/basic/transports#streamable-http),
[§Session Management](https://modelcontextprotocol.io/specification/2025-06-18/basic/transports#session-management)).
The stated reason for the change is exactly the memo's thesis: one URL that traverses firewalls
and proxies, with streaming as an *option*. The spec also carries an explicit security warning —
validate `Origin` against DNS rebinding, prefer binding `127.0.0.1`, authenticate. **Paid:**
long-lived SSE connections, stateful session storage with expiry, and dual-hosting during the
transition ([§Backwards Compatibility](https://modelcontextprotocol.io/specification/2025-06-18/basic/transports#backwards-compatibility)).
This repo's transport implemented the 2025-03-26 shape while advertising the 2024-11-05 version
string (`mcp.clj:297` as of `98c6f1d`'s parent) — a gap **closed in Revision 2 inside the existing protocol** (the surface
now declares 2025-06-18 and negotiates/handles it; see §8 item 5), which is itself the point:
the fix was a version declaration and two header checks, not a new protocol.

### 5.5 Signing at the HTTP layer vs signing the payload

RFC 9421 (Standards Track) signs *selected components* with a defined signature base so
verification survives permitted transformations
([RFC 9421 §1](https://www.rfc-editor.org/rfc/rfc9421.html#section-1)); it does not cover content
without a digest ([§7.2.8](https://www.rfc-editor.org/rfc/rfc9421.html#section-7.2.8)), it
documents canonicalization attacks ([§7.5.5](https://www.rfc-editor.org/rfc/rfc9421.html#section-7.5.5)),
and it devotes an appendix to the mess of signing through TLS-terminating proxies
([Appendix B.3](https://www.rfc-editor.org/rfc/rfc9421.html#appendix-B.3)). RFC 9530 supplies the
missing piece — `Content-Digest`/`Repr-Digest`, explicitly useful for content "reconstructed from
parts retrieved using multiple requests", and explicitly combinable with signatures
([RFC 9530 §1, §6.3](https://www.rfc-editor.org/rfc/rfc9530.html#section-6.3)). Its predecessor
draft-cavage — still what the fediverse runs — was explicitly "inappropriate to use… as reference
material", expired in 2020, and let the `algorithm` parameter be attacker-influenced
([draft-cavage §2.1.3](https://datatracker.ietf.org/doc/html/draft-cavage-http-signatures-12#section-2.1.3)).
**Verdict:** the repo's application-level envelope is the right layer for *this* repo's
statements (they contain `op`, `args`, `target`, `on-behalf-of` — none of them HTTP concepts), and
an HTTP-layer signature would be an addition for hop integrity, never a replacement.

### 5.6 gRPC/HTTP2, HTTP/3, WebSocket, SSE — what they solve, at what cost

- **gRPC over HTTP/2** puts call status in HTTP/2 **trailers** and uses `TE: trailers` "to detect
  incompatible proxies" ([gRPC over HTTP2](https://github.com/grpc/grpc/blob/master/doc/PROTOCOL-HTTP2.md));
  its cost is that load balancers must understand HTTP/2 trailers and that gRPC balances *per
  call, not per connection* ([gRPC load balancing](https://github.com/grpc/grpc/blob/master/doc/load-balancing.md)).
  **gRPC-Web exists only because browsers will not expose HTTP/2 framing** and requires a
  translating proxy (Envoy by default), supporting only unary + server streaming
  ([PROTOCOL-WEB](https://github.com/grpc/grpc/blob/master/doc/PROTOCOL-WEB.md),
  [grpc-web README](https://github.com/grpc/web#readme)) — the canonical example of a protocol
  whose reachability depends on a mandatory proxy.
- **HTTP/3/QUIC** removes cross-stream head-of-line blocking that HTTP/2 inherits from TCP
  ([RFC 9114 §1.2](https://www.rfc-editor.org/rfc/rfc9114.html#section-1.2)), at the cost of UDP
  reachability, Alt-Svc discovery ([§3.1](https://www.rfc-editor.org/rfc/rfc9114.html#section-3.1)),
  new DoS/amplification considerations ([§10.5](https://www.rfc-editor.org/rfc/rfc9114.html#section-10.5))
  and thinner observability because transport headers are encrypted
  ([RFC 9000 §21.14](https://www.rfc-editor.org/rfc/rfc9000.html#section-21.14), `[INFERENCE]`).
- **WebSocket** is the pragmatic "bespoke L7 on an HTTP port": an HTTP `Upgrade` handshake on
  port 80/443, "designed to work over HTTP ports 80 and 443 as well as to support HTTP proxies and
  intermediaries" ([RFC 6455 §1.1, §1.5](https://www.rfc-editor.org/rfc/rfc6455.html#section-1.1)) —
  and the cost is that intermediaries must pass the Upgrade correctly and the app defines its own
  semantics on raw frames.
- **SSE** gives one-way push with automatic reconnection and `Last-Event-ID` resumption, inside
  plain HTTP infrastructure ([WHATWG SSE §9.2.1](https://html.spec.whatwg.org/multipage/server-sent-events.html#server-sent-events)),
  and is exactly what MCP builds on. **It is already half-built here** — the GET route sends
  `Content-Type: text/event-stream` and a keep-alive then closes (`transport/http.clj:190-199`).

**Read across 5.6:** every "escape hatch" that preserves HTTP reachability (WebSocket, SSE,
gRPC-Web, HTTP/3 discovery) exists because HTTP's ports, caches, proxies and tooling are worth
more than the framing gains. That is the same trade this memo recommends staying on.

---

## 6. The honest cost column for a bespoke L7

What the repo would have to build **and keep working**, versus what it gets free today:

| Concern | Free today (JDK/HTTP) | Cost if bespoke |
|---|---|---|
| Framing, message boundaries, chunking | HTTP/1.1 + `Content-Length`/chunked | design + two implementations + a fuzzer |
| Versioning / negotiation | `MCP-Protocol-Version`, `Accept`, `MCP-Session-Id` ([spec](https://modelcontextprotocol.io/specification/2025-06-18/basic/transports#session-management)) | a private version handshake, plus the "anything else aborts" style failure mode FeBe had |
| Multiplexing, flow control, backpressure | HTTP/2 or /3 if switched on | yamux-class muxer *or* living on one stream |
| Connection lifecycle, pooling | `HttpClient` + `HttpServer` | hand-rolled, plus timeouts, keep-alive, GOAWAY equivalents |
| Retries / idempotency | client-side, plus `Idempotency-Key` conventions | a new idempotency ruleset for every op |
| Congestion control, retransmission | TCP/QUIC | **do not build** (FeBe did not have it either) |
| TLS integration | fronting proxy or `HttpsServer`, and `SECURITY.md` just made TLS a **pluggable adapter concern** | the pluggable seam is multiplied: one adapter family per transport × TLS variant |
| Auth integration | `Authorization` header, checked before parsing (`transport/http.clj:249-251`) | every hop must re-express the identity envelope; the signed `transport=` field (`identity.clj:136`) becomes a growing enum, and every existing signature is channel-specific |
| Observability, proxies, middleboxes, load balancers, caches, `curl` | **all of it, today, for free** | all of it, rebuilt, or unavailable |
| Client ecosystem (MCP hosts, HTTP tooling) | existing clients work (`transport/http.clj` serves hosted agents) | every client is new code |
| Debuggability | `curl`, JSON, logs | a private protocol needs its own capture tooling |

**The asymmetry, stated once:** the free column is *operational* — things that are invisible until
they are missing. The cost column is *inventory you then own forever*. A protocol decision is
cheap to research and expensive to reverse, which is why §7 is phrased as trigger conditions
rather than as a design.

---

## 7. What would have to become true (trigger conditions)

Each trigger names the measurement or decision that fires it. None of these are true today.

- **T1 — fan-out latency is dominated by per-request overhead to one peer.** *Measurement:* a
  two-cosmos resolve with a stubbed `CosmosHandler` and a wall-clock decomposition (connect /
  serialize / server handler / response). **Fires** if per-request setup+serialization exceeds
  ~50% of wall time *and* one peer is contacted tens of times per request. **Fix, in order:**
  parallel dispatch (the resolver is sequential today, `koine.clj:346-390`) → client HTTP/2 →
  only then consider a stream protocol. *Current evidence says this is far away:* ~1.1 ms per
  full HTTP call on loopback (`docs/research/mcp-benchmarks.md:110-111`).
- **T2 — a budget must cancel remote work, not just our own.** *Measurement:* does `:wall-ms`
  need to stop a peer's handler, or only stop *us* accumulating (`koine.clj:313-318` aborts after
  the fetch returns)? **Fires** when a remote handler can be measured doing wasted work after our
  abort. **Fix:** HTTP/2 `RST_STREAM` (or HTTP/3) — not a new protocol.
- **T3 — bytes cannot be accounted because payloads stream.** **Fires** if a piece can exceed
  memory, which is already a *store* problem (`wikipedia-benchmark-sources.md` §2). **Fix:** a
  streaming store/API (constraint (c)), not an L7.
- **T4 — push becomes a requirement.** Remote backlinks, notifications, presence, real-time
  collaboration (`security-hardening-spec.md` §11.7; `koine-syndesmoi.md` §7). **Fires** when a
  pull-only koine is demonstrably insufficient. **Fix:** finish the SSE route
  (`transport/http.clj:190-199`) or add WebSocket — both stay on the existing port, proxy and
  auth surface.
- **T5 — per-byte royalty accounting becomes real.** Transcendence of transcopyright from a
  policy statement into an accounting system (`federation-sketch.md` "Transcopyright").
  **Fires** when real money or real settlement depends on per-byte attribution. **Fix:** study
  Bitswap's score ledger and GraphSync's payment hooks
  ([GraphSync status codes](https://ipld.io/specs/transport/graphsync/)); do not invent a ledger.
- **T6 — one block set must be fetched from many mirrors in parallel with partial selection.**
  **Fires** when the IPFS/Kubo transport work parked in `docs/ROADMAP.md` (Kubo/IPFS transport
  hardening, T3-parked) is actually scheduled *and* whole-snapshot transfer proves insufficient
  (`store/kubo.clj:5-6`; it transfers one whole-snapshot block). **Fix:** Trustless Gateway / CAR first, Bitswap or
  GraphSync only if multi-source and cancellation are genuinely needed.

**What I would NOT build now, explicitly:** no bespoke framing or serialization; no new addressing,
discovery or identity scheme (all three exist); no session layer (no requirement); no push channel
(no requirement, and SSE is half-built); no multiplexer (T1 has not fired); no payment/ledger layer
(T5 has not fired); no transport-level signing to replace the envelope (R6 explains why it would
duplicate rather than replace). And no *negotiation of the wire protocol itself* — a pluggable
transport seam is not the same thing as a pluggable protocol, and the seam already exists.

---

## 8. Open questions for the maintainer, each with the evidence that would settle it

1. **Does `:wall-ms`/`:bytes` bound the *remote* or only *us*?** Evidence: read the abort site
   (`koine.clj:313-327` — the check sits before the NEXT fetch, so an overrun is noticed at the target after the one that caused it; nothing is cancelled mid-flight) and decide
   what the budget's promise is. This is the only question in this memo whose answer could make a
   transport feature (cancellation) a requirement, so it is worth settling first.
2. **Does TLS terminate in a fronting proxy or in-process (`HttpsServer`)?** Evidence: the
   deployment shape. `SECURITY.md` recommends the proxy and defers TLS as a pluggable adapter
   concern; the answer decides whether hop-integrity headers (RFC 9421/9530) ever matter and
   whether `X-Forwarded-*` may be trusted.
3. **Is the koine permanently a small, operator-declared registry?** Evidence: `KB_KOINE_EDN` is
   read once at boot as a snapshot (`store/koine.clj:29-31`). If peers are declared by an operator
   forever, discovery/NAT/peer-identity problems never arise; if ad-hoc peers are ever wanted,
   that decision — not a transport — is the one that changes the architecture.
4. **Is remote push ever in scope?** Evidence: whether remote backlinks (`koine-syndesmoi.md` §7)
   and real-time collaboration (`security-hardening-spec.md` §11.7) move from *deferred* to
   *required*. If yes, the answer is SSE/WebSocket; if no, this question closes.
5. **Does the MCP surface migrate to 2025-06-18 conformance?** ~~Evidence: a client that enforces
   `Accept`/`MCP-Protocol-Version`/session ids. Today the transport declares `"2024-11-05"`
   (`mcp.clj:297`) while implementing the streamable shape and ignoring `Accept` — settle by
   running an official conformance check, not by prose.~~
   **SETTLED (Revision 2, 2026-10-15):** the version was the defect, not the framing. The surface
   now declares **2025-06-18** — the revision whose Streamable-HTTP framing it actually
   implements — and negotiates it (`initialize` echoes a supported client version, else answers
   its newest supported one), while the two MUSTs it had been violating are enforced: **Origin
   validation** (403 on a foreign origin; this closed a live DNS-rebinding hole — an
   unauthenticated cross-origin write over a preflight-free `text/plain` POST used to land) and
   **`MCP-Protocol-Version`** (400 on an unsupported value, absent accepted). A batch array, which
   used to be answered 202 while discarding every message in it, is now refused 400. Sessions,
   resumability, server push on GET and batching stay **unimplemented and unclaimed**, with the
   contract written down in `docs/MCP.md` §"Transport contract" and pinned by
   `test/knowledgebase/mcp_transport_conformance_test.clj`. The `Accept` half of the original
   question was answered by reading the spec: the MUST is on the client, so ignoring the header is
   conformant (see §1.2). **Revision 3 completed the two MUSTs:** the version check now covers
   **any method** (it lives above the method switch; before, only POST was checked — a GET with an
   unsupported version got a 200 SSE stream); and the `Origin` guard moved into the SHARED
   `transport/auth.clj` and is applied by the **facade `/kb`** endpoint too, which had the same
   loopback+tokenless exposure with no guard at all.
6. **What is the unit of the F2d query budget — session, requester string, or verified key?**
   Evidence: `koine/ranking.clj:156-158` takes an opaque predicate; the answer is the same decision
   as `koine-permission-model.md` §7 Q9, and it must be a *verified* unit once signing exists, or
   the budget is bypassable by renaming.
7. **Will the resolver ever fan out concurrently?** Evidence: if yes, the pure budget fold
   (`koine.clj:291-344`) needs atomic accounting under concurrency — a *code* question with a
   transport consequence (this is also the only path by which T1 could plausibly fire).
8. **What would make fan-out latency the binding constraint?** Evidence: T1's measurement. Until
   it runs, any claim about needing a faster protocol is unfalsifiable — and the two numbers we do
   have (1.1 ms per call; ~3.4 ms per traversal hop) both say it will not be soon.

---

## 9. What this would touch if it were ever built

Recorded for completeness, and to show why the decision should stay reversible. Verified against
the I/O-confinement rule (`test/knowledgebase/architecture_test.clj:20-24`: only `store/`,
`facade`, `transport/` may touch I/O, and the namespace graph must stay acyclic).

- **One new adapter namespace under `transport/`** implementing `koine/CosmosHandler`
  (`koine.clj:140-170`) and/or `koine.ranking/RankingShard` (`koine/ranking.clj:103-112`). **No
  core change** — that is the F2c plan already written (`koine.clj` docstring: "A network handler
  (`transport.koine`, F2c) implements `CosmosHandler` without this algorithm changing").
- **The transport vocabulary.** `identity.clj:136` (`#{"stdio" "http"}`) gains a third value, plus
  the `:transport` field in `mcp/build-state` (`mcp/build-state`'s `:transport` key). **Migration cost, already
  pinned by a test:** a signature minted for one channel is refused by another
  (`authority/transport-mismatch`, applied where the envelope is verified; `identity-model.md` §8 step 8), so existing clients must re-mint.
- **A listener wrapper** in the same adapter family `SECURITY.md` names for TLS — that seam is
  shared (`transport/http.clj:270`, `facade.clj:642`).
- **If a bespoke L7 were ever chosen**, it would additionally touch: the refusal vocabulary
  (a private registry of causes replacing `{:status :error :cause …}`), the serialization layer
  (EDN/JSON would no longer be the wire form), the debug story (no `curl`), and every client —
  MCP hosts included. That is the shape of the decision, stated so it is not made by accident.

**What it would NOT touch:** `cosmos.clj`, `demiourgia.clj`, `koine.clj` (the pure resolution
algorithm), `koine/ranking.clj` (the pure oracle and RRF), `identity.clj` beyond the transport
enumeration, and every store adapter. If a proposed protocol change reaches into those, it is not
a transport change — it is an architecture change wearing a transport costume.
