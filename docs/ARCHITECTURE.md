# Architecture

*How KnowledgeBase is built: layers, invariants, data structures, complexity guarantees.*
Terms in [GLOSSARY](GLOSSARY.md); motivation in [WHY](WHY.md); hands-on in [GUIDE](GUIDE.md);
tool reference in [MCP.md](MCP.md). Contributor conventions (build, tests, watch-outs):
[`../AGENTS.md`](../AGENTS.md).
Interactive runtime map of the components below, authored from source with per-node file
evidence: [`diagrams/`](diagrams/README.md).

---

## 1. The shape

```
                    ┌──────────────────────────────────────────┐
   pure core        │            knowledgebase.cosmos           │  immutable value;
   (zero I/O)       │   hyle · syndesmoi · ekdoseis · methexis  │  incremental indexes
                    │        topos ── identity (SHA-256)        │  pagination, batch
                    └──────┬───────────────┬───────────────┬────┘
                           │               │               │
              ┌────────────▼───┐   ┌───────▼───────┐  ┌────▼─────────────┐
   adapters   │ Apeiron stores │   │    facade     │  │ open dispatch    │
   (only I/O) │ memory edn sql │   │ pure handler  │  │ multimethods on  │
              │ apothiki kubo  │   └───┬───────┬───┘  │ (:kind piece)    │
              └────────────────┘       │       │      └──────────────────┘
                              stdio MCP│       │streamable HTTP (SSE)
                              ┌────────▼──┐ ┌──▼──────────┐
                              │    mcp    │ │transport.http│
                              └───────────┘ └─────────────┘
```

One rule governs everything: **the core contains business logic and data linkage only;
all I/O lives behind adapter boundaries.** This is not a convention — `architecture_test.clj`
fails CI if any namespace outside `store/`, `facade/`, `transport/` touches files or
sockets, or if the namespace require-graph grows a cycle, or if Java interop appears.

A newer PURE core module, `knowledgebase.koine` (F2a), sits beside the cosmos as the
cross-cosmos resolver seam — registry, `CosmosHandler` protocol, budgets, policy-as-data and
window projection. F2b wires it locally: a `store/` adapter builds handlers from cosmos EDN
files and the `kb_resolve` tool consumes it (§5.8). Two more
pure layers sit at the EDGES of the core: **Anagnosis** (documents → pieces; §5.9) and
**Dokimasia** (rankings → scores), with **`knowledgebase.embedding`** as the pure contract
for the one non-deterministic component, model inference.

## 2. Identity — knowledgebase.topos

A topos is a SHA-256 hex string over the piece's essence:

```
topos = sha256( kind | provenance | payload )
```

- Plain strings, natively EDN-serializable; no record types to survive serialization.
- Consequences: deduplication is digest comparison; "same content knowably in more than
  one place" becomes exact equality across stores/processes/cosmoi.
- Methexis participation addresses are the one derived exception: deterministic
  over the extent the participation asserts — `sha256("methexis|<source>")` for a
  whole piece, `sha256("methexis|<source>|<off>|<len>")` for an extent
  (RULED 2026-10-16) — so drivers can predict them without asking. The holder is
  never in the identity: the same extent held twice is one relation.

## 3. The core value — knowledgebase.cosmos

The universe state is one immutable map. Actual shape of a live cosmos:

```clojure
{:hyle      {digest {:kind :payload :payload "...", :demiourgos {...}
                     :edition-of <parent-topos>}, ...}  ; sorted-map by digest
 :edition-children {parent #{children}}                  ; DERIVED inverse of :edition-of
 :links-fwd {digest #{digests}}                          ; forward link index
 :links-back {digest #{digests}}                         ; backlink index
 :by-author {name #{digests}}}                           ; provenance index
```

Design decisions, each traceable to WHY:

| Decision | Effect |
|---|---|
| Immutable persistent maps | forks = new values sharing structure; fork cost measured ~flat from 1k→100k pieces (re-measured 2026-09-23: 0.26 ms → **0.09 ms**) |
| `:hyle` is a `sorted-map` | `hyle-page` resumes via O(log n) `subseq`; full-universe crawls stay linear |
| Indexes updated incrementally on admission | backlink lookup ~0.95 µs at 100k pieces (mean of 1,000, re-measured 2026-09-23); author queries are index hits |
| An edition's parent is authored on the CHILD (`:edition-of`); the children index is DERIVED (`:edition-children`) | one authored edge, one mechanical inverse — rebuilt by `normalize-cosmos` and derived on demand when absent, so an edit cannot leave a stale parent-side list |
| Errors for collisions/dangling refs (`demiourgia`) | any cosmos you hold is internally consistent |

EDN round-trips lose sorted-map-ness; every disk-store restore calls
`normalize-cosmos` to re-sort.

Write operations live separately in **knowledgebase.demiourgia**: validated pure ops
(admit hyle, tie/unlink syndesmoi, compose syntagma, fork ekdosis, export subgraph),
each returning a new cosmos value.

## 4. Open extension — knowledgebase.dispatch

Two multimethods keyed on `(:kind piece)`:

```clojure
(render   kosmos piece)   ; -> renderable form; recursive through :methexis and :syntagma
(topos-of kosmos piece)   ; -> the piece's TOPOS (a digest), not a raw recipe string
```

`:default render` returns the payload; `:syntagma render` maps render over the sequence;
a `:url` proof datatype registers everything from its own file with zero core edits,
and a CI test keeps proving that remains possible (constraint b).

**knowledgebase.syntagma** rides this layer: a document's stable address =
`syntagma-topos(title, maker)` (content-derived from title+maker) names its **ORIGIN**,
never a mutable slot. An edit mints an ARRANGEMENT-addressed edition —
`sha256("arrangement|<parent>|<sequence joined by |>")`, committing to the arrangement it was
edited from (the origin, for a first composition) — and the origin keeps rendering its own
sequence; `insert-at`/`append-to`/
`remove-at`/`replace-at` therefore return `[cosmos arrangement-topos]`, and `compose`
with a changed sequence requires `:edition-of` (the write surface refuses a bare changed
re-compose with a collision). Participation via methexis entries.

## 5. Reading surface — facade, mcp, transport.http

- **facade** — pure request handler for reads, keyed on op keywords
  (`:hyle.page`, `:links.link`, `:methexis.resolve`, `:syntagma.render`,
  `:cosmos.stats`, …), transport-free. Both transports funnel here.
- **mcp** — Model Context Protocol server over stdio JSON-RPC 2.0 (27 tools catalogued
  in [MCP.md](MCP.md)). Server state atom:
  `{:cosmos <value> :noema <vector cache> :store <UniverseStore or nil>
    :transport :stdio|:http :koine {:registry … :trust … :principals … :seen …}}`
  — anyone scripting against `handle-line`/`rpc-handle` must pass this state-map shape.
  `:transport` is which channel the server serves on (committed inside every signature, so
  a request minted for one channel is refused by the other); `:koine` carries the
  verified-principal table and the adapter-owned replay cache.
- **transport.http** — streamable-HTTP endpoint with SSE GET; wires the same env vars
  (`KB_COSMOS`, `KB_OLLAMA_URL`, `KB_EMBED_MODEL`) plus `KB_HTTP_PORT`. Deployments
  should set `-Dsun.net.httpserver.nodelay=true` (JDK Nagle adds ~40 ms flat per
  loopback response otherwise).

## 5.5 Beyond-RAM serving — the enfilade (R7)

`knowledgebase.enfilade` (pure) + `knowledgebase.store.enfilade` (blocks,
`<cosmos>.enfilade/{spine.edn, blocks/<sha256>}`) implement Xu88's WID/DSP
tree over the digest-ordered piece stream. Everything is DERIVED data
(R2/R3 principle): regenerable from any full snapshot, invisible to topos
identity. Gate `KB_ENFILADE=1`:

- boot refreshes artifacts idempotently (unchanged universe writes nothing);
- `se/materialize-window` assembles REAL cosmos values from blocks — the
  pure core runs on windows untouched (link indexes empty by design);
- span addressing `<topos>@off.len` closes the old G2 granularity gap;
- `kb_stats` gains `:enfilade-blocks` when gated;
- GC is reachability-from-spine, default `never` — the istream is additive
  (D10), orphans are harmless litter counted honestly.

Measured at 17,706 hyle: build 1.6 s, idempotent rebuild 1.4 s, windowed
materialization 2.17 ms/piece, disk ≈1.03× base. Full metadata-only boot
(never slurping payloads at all) requires base-store evolution — parked
follow-up, see ROADMAP.
  loopback response otherwise).

Performance-adjacent caches, all invalidation-safe:

- zetesis inverted index cached under `:zetesis` keyed on cosmos *identity*
  (`identical?`): consecutive searches skip the O(n) rebuild (~350× warm at 7k hyle);
  writes invalidate automatically since they mint new cosmos values.
- noema vector cache persisted in sidecar `<cosmos.edn>.noema.edn`. The format is DERIVED
  from the tier: a DURABLE tier (the `store.vecstore` directory) writes **format 3** —
  index metadata only (`:ann`, `:zetesis`, `:truncation`, `:model`) — because the vectors
  live in the tier; the in-memory tier writes **format 2**, which still carries `:vectors`
  (`store/session.clj:117`, `(if durable 3 2)`). Legacy bare-model and format-2 sidecars
  still read.

Response caps (beyond-toy universes don't die by an eager page):
`kb_page` n default 20, capped at 200 (headers-only crawl ≈10× cheaper), `kb_by_author`
window 200 default (capped at 10 000), embedding fills budgeted `mcp/*max-fill-per-call*`
= 250/call with partial coverage flagged `:indexing`. **Every bounded numeric the shared
validator covers is VALIDATED (`30424a0`)** — an integer or numeric string, CAPPED above its
bound, and a non-numeric, zero, negative or fractional value refuses `{:bad-<field> <value>}`
instead of answering an empty page a caller cannot tell from an empty universe; `kb_search`'s
`limit` refuses `{:bad-limit <value>}` in the FACADE (`060abec`), so every caller gets the same
refusal, and `kb_embed` answers the same shape since `91d87fb`. The one measured GAP was
`kb_similar`'s `limit`/`threshold`, **CLOSED at `a229c80`** (the branch reuses `search-limit` for
`:limit` and adds `similar-threshold` for `:threshold` — `docs/MCP.md`'s Conventions bullet).

R1b ANN kernel: distances run on primitive `double[]` arrays memoized per
computation (volatile {topos → arrs}) — build 5.28 ms/node vs ~29 boxed,
scores bit-identical; the graph value never stores arrays, so EDN
round-trips and sidecar persistence stay pure.

Background drain (R3, opt-in via `KB_EMBED_INTERVAL_MS`): `embedder-cycle!`
runs the same bounded fill off the request thread — legal because vectors
are additive content-derived data keyed by immutable topoi, so cycles race
agent writes harmlessly. Off by default; budgeted request-time fills remain
the fallback and the default.

Persistence modes (`KB_PERSIST_MODE`, active when KB_COSMOS set):
eager default · debounced (`KB_PERSIST_DEBOUNCE_MS`, 2000) · manual (`kb_persist`
only). Bulk convention: `"defer": true` writes + a `kb_persist` barrier per ~1–1.5k ops;
every mutation travels over MCP even in driver scripts.


### Incremental writes — the WAL (R4, opt-in)

Content addressing turns an op-log into a complete durability story: pieces
are immutable and demiourgia mutations are deterministic functions on values,
so replaying `{:gen :op :args}` records reproduces the exact cosmos. With
`KB_WAL=1` (`knowledgebase.store.journal`), every write APPENDS one record to
`<cosmos>.wal.edn` instead of rewriting the snapshot; generations share the
`:version` counter that optimistic `if-match` already trusts; `kb_persist`
(or N pending ops under eager) checkpoints the base and truncates the ledger.
Boot restores the last snapshot then replays the ledger through demiourgia;
torn trailing lines are dropped loudly per classic WAL rules. Semantics
per persist-mode collapse into compaction policy: eager = inline threshold,
debounced = cadence, manual = barrier only. Unset keeps whole-snapshot mode
byte-for-byte identical - guarded by the full legacy suite.

## 5.6 Hardening boundaries — integrity, durability, access, bounds, redaction (2026-10-04)

Two hardening passes (`3d34e73`, `996ad03`, `112fce7`, `bfcdf46`, `c128cd1`, `7bbbc4e`)
closed four ISO/IEC 27002:2022 gaps; the reason side and control mapping are in
[research/iso27002-assessment.md](research/iso27002-assessment.md) (revision 3), which is the
authoritative status reference. The function side:

**Integrity boundary.** `knowledgebase.store/verify-cosmos!` (pure) re-derives every piece's
topos with the open `dispatch/topos-of` recipe and throws `ex-info` on a mismatch
(`{:topos :derived :kind}`) or when derivation fails (`:unverifiable`). `mcp/build-state`
calls it at boot after snapshot restore AND after WAL replay, before anything serves the
restored value; the store conformance suite admits its seed at its derived address, so all
four backends pin the invariant. `knowledgebase.store.enfilade/materialize-window` applies the
same oracle to every materialized window, pulling each requested `:span`'s transitive
`:source` chain AND each requested edition's `:edition-of` chain (`address-deps`; cycle-guarded;
`:syntagma` deliberately not expanded), and carrying the DERIVED children inverse for the pieces
it holds, so a tampered or swapped block is refused instead of served. It refuses: a piece stored under a key
that is not its content digest, and a piece whose address cannot be derived at all.

**Durability of single-file writes.** `knowledgebase.store.atomic/replace-file!` writes
`<target>.tmp`, forces it (`FileChannel.force true`), then renames (`Files/move`,
`ATOMIC_MOVE`, `REPLACE_EXISTING` fallback). Sites: edn `save!`/`save-sidecar!`, apothiki
`atomic-spit!` + manifest, `journal` ledger truncate, vecstore manifest, cas generation,
enfilade spine/links. Write-once content-addressed blocks keep their plain guarded `spit`.
Caveat: the parent directory is **not** fsynced, so on a filesystem that reorders directory
updates the rename itself can be lost (a torn target cannot).

**Adapter-boundary additions.**
- `knowledgebase.store.config` — the ONE env-carried EDN config reader (inline map when the
  value starts with `{`, else a path to an EDN file; three throwing failures: unreadable path,
  invalid EDN, non-map). `KB_KOINE_EDN` and `KB_PRINCIPALS_EDN` share it, so the two config
  maps cannot drift into two grammars.
- `knowledgebase.store.principals` — `KB_PRINCIPALS_EDN` → `{id -> Prosopon}` via the PURE
  `knowledgebase.identity/parse-principals`. Absent/blank ⇒ `{}` (the dev path); anything
  malformed — including a key spec that is not a key of its declared algorithm — throws at
  boot.
- **Identity at the MCP edge (P1).** `knowledgebase.identity` stays pure (no I/O, no clock,
  no new dependency): the caller supplies `:now`, `:seen` and `:principals`, and every refusal
  is typed. `mcp/call-tool` verifies a signed envelope (`"_kb_request"` in the tool arguments)
  before any dispatch, then derives the requester from the verified Prosopon: with principals
  configured an unsigned WRITE refuses `{:unauthenticated {:op …}}` (cosmos untouched) and any
  bad credential refuses `{:unverified-request {:op … :cause …}}`, while reads stay
  unauthenticated; with none configured the loopback dev path is byte-identical. The nonce
  cache lives in the server state and is pruned to the acceptance window.
- `knowledgebase.transport.auth` — shared by BOTH HTTP adapters: `loopback-host?`
  (`localhost`, `127.x.x.x`, `::1`), constant-time `authorized?` (exact `Bearer <token>`),
  `assert-bind-allowed!`. Default bind is `"localhost"`; a non-loopback bind without a token is
  refused before `HttpServer/create`; a missing/wrong header is refused 401 before parsing or
  any state change. Opt-in via `KB_AUTH_TOKEN`; `KB_HTTP_HOST` selects the interface. The
  token is the door; the signature (above) is the identity — the two compose.
- **Request bounds** on both adapters: hard body cap (default 8388608 = 8 MiB,
  `KB_MAX_BODY_BYTES` / `:max-body-bytes`), 413 over cap or over-cap `Content-Length`, checked
  before parsing; bounded daemon-threaded pool (default 16, `:max-handlers`). No per-request
  read timeout is expressible with `com.sun.net.httpserver`, so none is faked.
- `knowledgebase.redact/message` (pure) — URLs (first) and absolute POSIX paths (≥2 segments)
  are collapsed in exception MESSAGES at every site that puts `.getMessage` into an error
  payload; the full message goes to `*err*` with a `kb: internal error:` prefix. The stdio
  server's **stdout is protocol-only** (JSON-RPC), so nothing diagnostic may be printed there;
  user content is never scrubbed.

**New architecture_test invariants.** `boot-boundary-loads-every-datatype-that-registers-an-
identity-recipe` scans source text for namespaces that register a `topos-of` recipe and fails
if `knowledgebase.demiourgia` — the load point shared by facade and mcp — does not require one.
It was added because the server never loaded `knowledgebase.types.url`, so that kind's recipe
fell back to `:default` (wrong addresses; boot refusal on the production corpus). The scan is
order-independent (a runtime check on the JVM-global multimethod table would be satisfied
vacuously by an earlier-loading test namespace). The existing **I/O-confinement** rule (only
the `store/`, `facade/`, `transport/` prefixes may touch files or sockets) and the
**acyclic-require** rule still hold for the new namespaces — `transport.auth` and
`knowledgebase.redact` are covered by them.

**CI-side invariants.** Actions are pinned to commit SHAs (with version comments) and the
workflow runs under least-privilege `permissions: contents: read`; a gating `dependency-scan`
job (clj-watson `v6.1.0`, `github-advisory` strategy, `GITHUB_TOKEN`, no `continue-on-error`)
runs on every push/PR, so an advisory fails the build. Its first run found four transitive
Jackson advisories, remediated by patch pins in `deps.edn` (`c128cd1`).

## 5.7 Fill-path fault isolation and the enfilade artifact cache (2026-10-05)

**Semantic fill path.** `mcp/ensure-vectors!` embeds the missing vectors in bounded CHUNKS
(`mcp/*embed-chunk-size*`, default 16) rather than one whole-batch `embedder` call, and a
chunk that throws falls back to PER-TEXT embedding, so one unembeddable payload can no longer
roll back its siblings (the measured production failure: one HTTP-500 payload in a 250 batch
discarded 249 successes). An over-long input is recovered, not failed:
`noema-client/embed-with-slices` sends the capped prefix (`*max-input-chars*`, 6000) and
HALVES the slice on the model's context-length error down to `min-input-chars` (500), then
throws a typed `ex-info {:reason :context-length}`. A text still unembeddable at the floor is
RECORDED under `[:noema :skipped]` (`:embed-failed` | `:context-length`) and surfaced in
`kb_embed` (`:skipped`/`:skipped-count`), search/similar (`:indexing :skipped`) and `kb_stats`
(`:vectors-skipped`); skipped topoi leave `remaining`, so coverage converges over the
EMBEDDABLE set instead of retrying a hopeless payload forever. Two invariants that keep this
honest:

- **Outage guard.** A per-text failure is skipped only when a sibling in the same chunk
  embedded OR the failure is the typed context-length error; otherwise it propagates. A dead
  backend still degrades loudly (the existing flagged-`:degraded` path) rather than being
  recorded as thousands of permanently-unembeddable pieces.
- **Barrier extended, never weakened.** The chunk-abort path persists completed chunks before
  rethrowing, so a mid-pass failure keeps the progress it made; a whole-invocation success
  persists once, as before.

**Enfilade artifact cache.** `store/enfilade.clj` gained `artifact-fingerprint` — the artifact
directory path plus `(size, mtime-nanos)` of `spine.edn` and `links.edn`, mtime at nanosecond
precision so an immediate atomic rewrite is never mistaken for the old bytes — and
`load-dir-cached`, which memoizes `load-dir` in a `defonce` atom holding exactly ONE entry.
`materialize-window` reads through it. So a repeated windowed read stops re-parsing the 3.7 MB
spine (~131 ms warm on the 11,359-hyle corpus); a rewritten artifact changes the fingerprint
and reloads; an absent artifact caches as nil; and because the cache is one entry, distinct
corpora and tests can never share a loaded snapshot. **Block BODIES are deliberately not
cached** — `materialize-window` still slurps each requested block — so a tampered block is
still refused by `store/verify-cosmos!`. Measured warm (my re-measurement; the session
recorded 0.076 / 0.53 / 2.83 / 11.2 ms): a cache hit ~0.02 ms; window materialization n=1
~0.4 ms, n=10 ~1.6 ms, n=50 ~5.1 ms, n=200 ~13 ms, i.e. ~57–64 µs per materialized piece
(32–51 µs recorded). Verification was never the dominant cost; the spine re-parse was.

## 5.8 Koine — the cross-cosmos seam (F2a pure core; F2b wired locally)

`knowledgebase.koine` is a PURE core module (no I/O, no MCP wiring) that resolves a
global ref (`kosmos:<key-id>:<topos>`) across a registry of remote universes:

- **The seam is a protocol.** `CosmosHandler` (`exists?` / `fetch` / `links-from` /
  `metadata` / `policy`) is the minimal surface the algorithm needs; a network adapter can
  implement it without the algorithm changing. `mem-handler` / `local-handler` are the
  in-memory implementations; the registry is a plain `{key-id → handler}` map (a CosmosId IS a
  key-id).
- **Budgets are data, independently enforced.** `default-budgets` — depth 16, fetches 256,
  bytes 8 MB, wall-ms 2000, handlers 8 — abort LOUDLY by name; they never silently truncate.
- **Policy is data.** `allow-all-policy` (a local cosmos) and `default-policy` (deny payload,
  allow structural metadata) are maps of predicates, mirroring the settled F2 decision.
- **Provenance is a side map, never part of a piece.** `resolve` walks the closure and
  `project-window` admits fetched remote pieces at their BARE TOPOI (identity must not change
  under koine) with the `:koine` side map (`:root` / `:requester` / `:provenance` /
  `:refusals`) attached to the returned cosmos value.

Honest scope: **F2b has since wired the seam to MCP** — `knowledgebase.store.koine`
(an adapter) builds a local-file handler registry from `KB_KOINE_EDN`, and the
`kb_resolve` read tool resolves a global ref (report-only by default, `materialize: true`
projecting and merging the window). The requester is no longer session-level: **P1
derives it from a verified Prosopon** (`knowledgebase.identity` +
`knowledgebase.store.principals`), which also lands `:on-behalf-of` beside it in
provenance. Remote backlinks, network
handlers and the shard-side ranking oracle remain deferred (F2c/F2d). The
semantic-koine design that builds on this seam is analysed, design-only, in
[research/federation-semantic-sketch.md](research/federation-semantic-sketch.md) — including the
decision that **no vector ever crosses a cosmos boundary**.

## 5.9 Ingestion, evaluation, and the embedding contract (2026-10-06)

Three pure layers added at the edges, each with its I/O in a driver:

- **Anagnosis — documents IN.** `knowledgebase.anagnosis` reads a document (sniffed `:bytes`,
  or pre-extracted `:text` + `:format`) into a normalized BLOCK document, then maps it into a
  cosmos: each block is admitted at its own `dispatch/topos-of` address as a `:block` piece,
  the document is composed as a SYNTAGMA at `syntagma-topos(title, maker)` through
  `demiourgia/compose-syntagma`, and ONE content-addressed `:source` record (uri/format/
  license/retrieved-at/extractor) is linked bidirectionally to the document's origin. Source
  metadata lives BESIDE the blocks, never inside a block's identity, so the same passage quoted
  by two documents stays the SAME piece — and two documents with identical provenance share ONE
  source record. Formats are ADAPTERS behind `anagnosis.spi` (`DocumentFormat` protocol + a
  keyword registry + extension/magic sniffing); `anagnosis.formats.{markdown,text,html,docx,pdf}`
  are the built-ins and a new format is a namespace plus one registration. The layer is PURE:
  `scripts/anagnosis_ingest.clj` is the ONLY I/O (walking inputs, reading bytes, invoking the
  external PDF extractor, loading/saving an Apeiron store). PDF raw bytes are a typed in-core
  refusal; pre-extracted text is normalized in-core. See `docs/GLOSSARY.md`.
- **Dokimasia — rankings OUT (judged).** `knowledgebase.dokimasia` scores a ranked run against
  ground truth: nDCG@k (graded gain `2^rel−1`, discount `1/log2(rank+1)`, normalised by the
  ideal ranking), recall@k, precision@k (fixed `k`, the trec_eval rule) and MRR@k, with an
  `evaluate` that reports PER-QUERY scores beside the mean and SKIPS queries with no positive
  judgment rather than scoring them 0; plus pure BEIR loaders (strings in, plain maps out,
  loud structured errors). `scripts/dokimasia_beir.clj` is the driver and the only I/O. This is
  how retrieval QUALITY is measured; the baseline is in the 2026-10-06 handoff
  (`docs/handoffs/HANDOFF-LOG.md`).
- **`knowledgebase.embedding` — the contract for the non-deterministic component.** The
  `EmbeddingBackend` protocol advertises `{pinned-id capability}` and embeds under a pinned id;
  `pinned-id = <name>@<sha256(canonical string)>` over **runtime** + weights + tokenizer +
  pooling + normalisation + token budget + dimension + prefixes. The runtime is part of the
  identity because the measured cross-runtime gap on identical weights is ~0.09 cosine
  ([research/embedding-backends.md](research/embedding-backends.md) §8.1). `token-budget`
  refuses an absent explicit policy (`:token-budget-not-pinned`) rather than trusting a
  tokenizer default; `negotiate` refuses `:model-not-served` / `:model-not-pinned` rather than
  falling back. `transport.noema-client` is the Ollama implementation; the MCP state carries
  the registry under `[:noema :embedding]`.

## 6. Elasticity — the Apeiron SPI (knowledgebase.store)


Storage reduces to snapshot-in/snapshot-out because the core is a value:

```clojure
(defprotocol UniverseStore
  (save!    [store cosmos])
  (restore  [store]))
```

Every backend passes one conformance suite (`store/conforms?`) before it counts:

| Backend | Namespace | Layout / notes |
|---|---|---|
| memory | `store.memory` | atom; reference implementation |
| EDN | `store.edn` | one human-readable file; atomic write through `store.atomic/replace-file!` (temp + `FileChannel.force` + `ATOMIC_MOVE`) |
| SQL/JDBC | `store.sql` | tested on SQLite; snapshot writes run in ONE transaction with JDBC batching (per-row autocommit cost a disk sync each — ~350× slower) |
| Apothiki | `store.apothiki` | one immutable digest-addressed block per piece + manifest; the CID/IPFS layout, swap-ready for real IPFS |
| Kubo | `store.kubo` | IPFS RPC codec; roundtrip gated behind `KB_KUBO_RPC=1` |

Backend chosen from `KB_COSMOS` shape (`*.edn` / `*.db` / directory) or forced via
`KB_BACKEND=edn|sql|apothiki`. Adding a backend = implement save!/restore + pass the suite.

## 7. Retrieval — zetesis, noema, noema.hnsw

Strict separation: **retrieval never mutates the graph**, and derived data never enters
identity.

- **zetesis** (lexical) — inverted index over all hyle payloads, multi-term AND, tf-idf
  ranking with snippets. Pure/stateless by documented choice; cache sits beside the
  cosmos in the MCP ref.
- **noema** (semantic) — embeddings cached by model id ({topos → vector}); sidecar key
  format `{topos vector}` per model. Semantic hits are suggestions only (kb_similar never
  links). Hybrid search fuses lexical+semantic ranks and exposes component scores;
  degraded-hybrid is always flagged.
- **noema.hnsw** (ANN, roadmap R1) — deterministic pure-data HNSW over the vector cache:
  hash-derived levels (reproducible builds), Algorithm-4 diversity selection +
  keepPrunedConnections + prune-only-on-overflow linking, final BFS repair pass
  guaranteeing layer-0 reachability. APPEND-ONLY membership: changed vectors force full
  rebuild; additions are incremental. Graph extension NEVER writes the sidecar —
  durability rides fill batches and `kb_persist` (cosmos+sidecar flush as one barrier).
  Measured on the real x1 cache (6,337×768): recall@10 mean **99.6%** self-query at
  ef=64 vs brute force; self-query p50 **37 ms** vs **212 ms** linear (~5.7×).
  History that shapes current contracts: the first implementation shipped recall
  ~70–80% while uniform-random tests stayed green — clustered-data recall ≥0.9 and
  full-reachability contracts now guard against exactly that class of failure.

## 8. Scale numbers (measured, not hoped)

From `clojure -M:bench`, MCP benchmarks ([research/mcp-benchmarks.md](research/mcp-benchmarks.md)),
and ANN benches on real corpora:

| Operation | Result |
|---|---|
| Admit 100k hyle | 876 ms |
| Link 99,999 syndesmoi | 1,381 ms |
| Backlink lookup @100k | ~0.95 µs/op, flat |
| Fork @1k vs @100k universe | 0.26 ms vs 0.09 ms |
| Warm lexical search | ~350× faster than cold rebuild (7k hyle) |
| Similarity query (HNSW vs linear, 6.3k×768) | p50 37 ms vs 212 ms |
| HNSW build | pure-Clojure ~28 ms/node; rely on the persisted sidecar envelope |

The admit/link/backlink/fork rows were re-measured 2026-09-23 with `clojure -M:bench`
(raw output `target/bench/pdfdoc/bench-fresh.txt`; whole run 2.8 s wall, values vary a few
percent run to run). The previous admit-100k figure (`~210 ms`) and link-99,999 figure
(`~160 ms`) were not merely dated — they understated real cost by roughly 4× and 9×, so
they are corrected rather than annotated; the backlink and fork rows moved by ~2× and are
likewise replaced with the measured values. The ANN/similarity rows above date from the
`scripts/ann_recall_x1.clj` runs on the real 6,337×768 cache and have no artifact under
`target/bench` (they print to stdout), so they are quoted as reported, not re-verified.

Ekdosis stress results land in `target/bench/ekdosis-stress/results.edn`
(`scripts/ekdosis_stress.clj`). LLM-agent fitness scenarios:
[research/llmwiki-fitness.md](research/llmwiki-fitness.md).

## 9. Enforcement inventory

What keeps claims true without goodwill:

| Claim | Guard |
|---|---|
| Core purity, acyclic requires, no Java | `test/knowledgebase/architecture_test.clj` (CI) |
| Xanadu properties hold | executable lineage tests (`xanaduness_test.clj`) |
| Datatypes extensible without core edits | URL-proof datatype acceptance test |
| Backend correctness | shared conformance suite all stores must pass |
| ANN integrity | clustered-data recall ≥0.9 test + 200-node reachability + edit-staleness refresh test |
| Round-trips | store conformance + `normalize-cosmos` |
| Boot-boundary integrity | `store/verify-cosmos!` in `mcp/build-state` (after restore and after WAL replay) + conformance suite + `test/knowledgebase/integrity_test.clj` |
| Window integrity | `store.enfilade/materialize-window` (the single choke point) + `integrity_test.clj` (`span-source-outside-window`, `tampered-window-refused`) |
| Durable single-file writes | `store.atomic/replace-file!` + `test/knowledgebase/atomic_write_test.clj` (inode identity) |
| Access gate + bind rule | `knowledgebase.transport.auth` + `test/knowledgebase/http_auth_test.clj` (401 before state change; non-loopback bind refused without a token) |
| Request bounds | byte cap + bounded handler pool in both HTTP adapters + `test/knowledgebase/http_bounds_test.clj` (413) |
| Error redaction / stdout purity | `knowledgebase.redact` + `test/knowledgebase/redact_test.clj`, `test/knowledgebase/mcp_stdout_test.clj` |
| Datatype boot loading | `architecture_test.clj` boot-boundary `topos-of` registry scan |
| Supply chain | SHA-pinned actions, `permissions: contents: read`, gating clj-watson `dependency-scan` in `.github/workflows/ci.yml` |
| Fill-path fault isolation | `mcp/ensure-vectors!` bounded chunks + per-text fallback; the outage guard skips a failure only when a sibling in the chunk embedded OR the failure is the typed context-length error (tests in the mcp/noema suites) |
| Over-long-input recovery | `noema-client/embed-with-slices` halving ladder + typed `{:reason :context-length}` ex-info, exercised with a fake transport and no network |
| Enfilade cache freshness | `store/enfilade/artifact-fingerprint` (size + mtime-nanos of spine/links) + `load-dir-cached` (one entry); block BODIES stay uncached so `verify-cosmos!` still refuses a tampered block |
| Koine (F2a) budgets, policy, provenance | `test/knowledgebase/koine_test.clj` — the five budgets abort loudly by name, policy is data, and remote pieces are admitted at their bare topoi with a `:koine` side map |
| Koine F2b: merge provenance, local-file registry, `kb_resolve` | `cosmos_test` (origins union per topos; plain merge stays a no-op), `store/koine_test.clj` (malformed `KB_KOINE_EDN` throws; policy names), `mcp_test` (report-only leaves the served cosmos `identical?`; `materialize` admits at the bare topos; budget/unknown-key-id refuse loudly) |
| Ingestion purity + format extensibility | `knowledgebase.anagnosis`/`anagnosis.spi` stay pure (I/O confined to `scripts/anagnosis_ingest.clj`); `anagnosis_test` pins determinism, idempotent re-ingest, `store/verify-cosmos!` on an ingested cosmos, loud structured failures, and a "new format = namespace + one registration" demonstration |
| Retrieval quality | `knowledgebase.dokimasia` (pure metrics + BEIR loaders) + `scripts/dokimasia_beir.clj`; the scifact/nfcorpus × lexical/semantic/hybrid baseline in the 2026-10-06 handoff (`docs/handoffs/HANDOFF-LOG.md`) |
| Pinned model identity + negotiation | `knowledgebase.embedding`: the canonical string commits to runtime + weights + tokenizer + pooling + normalisation + token budget + dimension + prefixes; `token-budget` refuses an unpinned policy (`:token-budget-not-pinned`); `negotiate` refuses `:model-not-served` / `:model-not-pinned` — pinned by `embedding_test` + the `mcp_test` negotiation tests (no network) |
| ANN result cap | `facade_test/semantic-search-honors-limit-on-the-ann-path` builds a REAL HNSW graph and pins both the honoured explicit limit and the default of 10 (the silent 10-cap regression) |
| Runtime dependency surface | `jsoup` is the only dependency added by Anagnosis (MIT, no transitive deps); the CI `dependency-scan` covers it automatically (Dependabot cannot see `deps.edn`) — see the ISO 27002 assessment |

The R1–R8 chain this section used to name as "where the work goes next" is DELIVERED:
R1 ANN (`noema.hnsw`) → R2 persisted zetesis index → R3 background embedder → R4 WAL →
R5 `kb_lookup` → R6 `kb_cite` → R7 enfilade serving → R8 multi-writer CAS (`KB_CAS=1`).
What remains open is in [`ROADMAP.md`](ROADMAP.md) (revision v9 re-reads v8's list; the
address/relation remainder is the one live item there).
