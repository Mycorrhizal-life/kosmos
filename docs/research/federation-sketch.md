# Federation sketch — docuverves of cosmoi

> **Naming note:** the cross-cosmos layer this document discusses is now called
> **Koine** (κοινή) — see [GLOSSARY](../GLOSSARY.md). This file is a dated record
> and keeps its original wording. Every stale spelling below maps onto the renamed
> layer: the namespace `knowledgebase.federation` → `knowledgebase.koine`, the
> adapter path `store/federation.clj` → `store/koine.clj`, and the cosmos side-map
> key `:federation` → `:koine` (migrated at load, `cosmos.clj:63-69`).

Phase 6 forward-look. The framework today is one cosmos per process (plus pure-cosmos
values that can be shipped anywhere). Federation asks: what happens when there are many,
owned by different parties? Nelson designed for exactly this; tumblers and transcopyright
are the two ideas to steal.

## Decisions settled 2026-09-21

- **CosmosId**: SHA-256 over an algorithm-tagged canonical key encoding
  (`alg | len | key`), 64-hex — the same shape as a topos. Refs are
  `kosmos:<key-id>:<topos>`; a bare 64-hex topos stays **local**; spans are
  `<ref>@<off>.<len>`. Domains are discovery aliases, never identity.
- **DNS discovery**: `_kosmosid.<domain>` TXT records in key=value form,
  `v=kosmosid1; id=<64hex>; key=<alg>:<base64url>; rel=<endpoint>; policy=<hash>`;
  multiple records for rotation; DNSSEC recommended (the fingerprint makes a
  spoofed DNS answer a misdirection, not a forgery).
- **Naming split**: code keeps `knowledgebase.cosmos-id` / `CosmosId` (matching
  the repo glossary's "Cosmos"); the wire uses `_kosmosid` and `kosmos:` for
  distinctiveness.
- **Demiourgos**: optional `:key` in the piece **now** (new pieces only; old
  name-only pieces stay valid and keep their topos); the authoritative
  name→key binding is the cosmos's signed manifest (F3).
- **Policy default**: local cosmos allows all; remote/global refs **deny
  payload but allow structural metadata** (existence, title, demiourgos,
  kind, links) so discovery/citation work; open universes publish an explicit
  `public` rule. Materialization is a separate permission; reference-only
  participation is the default so revocation is meaningful.

## F1 — identity and refs (DONE 2026-09-21)

1. `knowledgebase.ref`: grammar, `parse`/`canonical`/`local?`/`global?`/
   `valid?`/`span?`; frozen canonicalization tests. **done**
2. `knowledgebase.cosmos-id`: key-id derivation (algorithm-tagged SHA-256)
   and `_kosmosid.<domain>` TXT parse/validate (pure; DNS fetch is an edge
   adapter). **done**
3. Demiourgos: optional `:key`; the topos recipe is unchanged for pieces
   without it. **done** (`dispatch/topos-of :default`, golden test)
4. Widen methexis/span/ekdosis/syntagma refs to accept global refs; local
   recipes stay byte-identical. **done** (demiourgia link/unlink/transclude/
   compose accept globals; span grammar widened; `resolve-ref` treats a
   global as structurally valid)
5. Resolvers fail loudly on global refs until F2. **done**
   (`:unresolved-global-ref` from facade reads, demiourgia fork/export/span,
   `cosmos/resolve-methexis`, `syntagma/render-ref`, `span/span-text`)

Next: **F2** — the `{key-id → handler}` resolver.

## F2 decisions (settled 2026-09-21)

- **Window projection**: the resolver builds a *window cosmos* by rewriting
  global refs to bare topoi, with provenance in a `:federation` side map
  (`{bare-topos {:from <key-id> :ref <global-ref> :fetched-at ts :policy …}}`).
  `facade/handle` runs unchanged on the window; the original cosmos is never
  mutated. Keeping fetched material is an explicit `merge-cosmoi`.
- **Requester identity**: session-level (MCP `initialize` params / HTTP
  header), default `:anonymous`. Signed requests/grants are F3.
- **Budgets** (configurable): depth 16, 256 remote fetches, 8 MB total,
  2 s wall time, 8 distinct handlers. Exceeding → `:budget-exceeded`.
- **Transitive resolution**: resolve the reachable closure within budget;
  refs that remain unresolved are annotated in the window provenance.
- **Backlinks**: local only in F2. The handler protocol keeps an optional
  `backlinks` seam for F3; no remote broadcast.
- **Diagnostics**: a read-only `kb_resolve {ref}` tool returns
  `{ref, kind, handler, manifest, policy, status, window-summary}`.

Trust rules: ref `key-id` is the authority; DNS TXT is discovery only;
manifests are signed and must prove key possession; every fetched piece must
satisfy `topos-of(piece) == requested-topos`; mirrors are safe because bytes
are content-addressed.

Error taxonomy: `:unresolved-global-ref`, `:remote-error`, `:remote-timeout`,
`:signature-invalid`, `:topos-mismatch`, `:policy-denied`, `:budget-exceeded`,
`:remote-cycle`.

Slices: **F2a** pure `knowledgebase.federation` (registry, handler protocol,
resolution algorithm, window projection, in-memory handlers, tests);
**F2b** facade/MCP optional resolver; **F2c** `transport.federation`
(HTTP handler, DNS TXT discovery, signature verification, caching/budgets);
**F2d** `Policy` seam + default deny-payload/allow-metadata.

## The problem with naive merging

Two cosmoi both contain a piece "the same" quote. Reference equality can't unify them;
string comparison is fragile. **Content addressing already solved this**: identity is
`SHA-256(type|provenance|payload)`. Two cosmoi agree on a piece iff they agree on its
topos — no global registry needed. This is the same trick Git and IPFS use.

## Tumbler-style delegated addresses

Xanadu's tumbler: `server.document.version.span`, hierarchical, transfinite, so new
participants never invalidate old addresses. Our analogue:

```
kosmos:<key-id>:<topos>        e.g.  kosmos:1a2b3c4d…:5e6f7081…
```

Rules:
- A `CosmosId` is minted once by whoever runs a cosmos (a **public key**;
  its fingerprint is SHA-256 over the algorithm-tagged key encoding) and never
  changes — old links stay valid forever. A domain is only a discovery alias
  that resolves to the fingerprint.
- Within a federation, references may be *local* (bare topos = "in my universe") or
  *global* (`kosmos:<key-id>:<topos>`). Same split as relative/absolute URLs.
- Resolution is delegation: ask the named cosmos; it may serve content or redirect.
- Because pieces are content-addressed, mirrors/caches are safe anywhere: same topos =
  byte-identical piece.

## Methexis across boundaries

Today `methexis` stores a bare source topos. In a federation the same field
carries a canonical global ref (`kosmos:<key-id>:<topos>`) — still a plain string,
so no map/reader changes. The local recipe `sha256("methexis|" source)` is
byte-identical for bare topoi; global refs produce a distinct topos by
construction (a `kosmos:` string can never equal a 64-hex digest). Resolution
walks: local index → remote cosmos → mirror. Attribution survives
automatically because the topos digest includes the demiourgos name (and,
for new pieces, the optional demiourgos key).

## Ekdosis across boundaries

Forks of someone else's piece are your editions of their content: child lives in YOUR
cosmos (your topos namespace), parent pointer is global. Divergent alternatives coexist
per-universe without write conflicts — persistent structures make merge-free collaboration
the default state.

## Transcopyright (permissions on access)

Nelson's transcopyright: quoting pre-authorizes payment/permission at any granularity.
Minimal viable version for agents:

- every cosmos publishes an access policy keyed by demiourgos/topos prefix;
- methexis resolution checks policy at the SOURCE cosmos before serving payload;
- since no copy exists in the participating cosmos, revocation is meaningful — kill the
  permission and downstream methexeis go blind, nothing was ever copied to re-fetch.

Settled default (2026-09-21): the local cosmos allows all; remote/global refs deny
payload but allow structural metadata (existence, title, demiourgos, kind, links) so
discovery and citation work; open universes publish an explicit `public` rule.
Materialization is a separate permission, so reference-only participation is the default
and revocation stays meaningful. A signed policy manifest, pointed to by the cosmos's
`policy=` TXT/rel record, is the authority; mirrors must enforce it or be treated as
untrusted caches.

This is the property that makes the model interesting for LLM agent ecosystems: an agent
can weave thousands of references into its knowledge base while every fragment stays under
its author's control.

## Implementation order

1. **F1** `CosmosId` (public-key fingerprint) + canonical global refs
   (`knowledgebase.ref`) in the pure cosmos (pure data, no I/O).
2. **F2** Multi-cosmos resolution map: `{key-id → handler}` handed to facade handlers.
3. **F3** Signed policy manifest + hook on `methexis.resolve` (default: deny
   payload, allow metadata; materialization separate).
4. **F4** Transport: HTTP adapters already exist (`facade/serve!`); federation is routing
   between them. MCP framing slots in here as one more transport.

Nothing above requires breaking changes: all extensions live behind existing SPIs,
and local recipes (topos, methexis, span) stay byte-identical.
