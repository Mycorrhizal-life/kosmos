# KnowledgeBase Roadmap

From school-project framework to an elastic, extensible, scalable Xanadu-style core.
Order matters: identity first (everything else depends on it), boundaries second,
performance third, adapters last.

Guiding constraints (see `AGENTS.md`):
**(a) elastic** storage-agnostic · **(b) extensible** datatypes without core edits ·
**(c) scalable** beyond toy docuverves.

---

## Phase 0 — Baseline hygiene (DONE)

- [x] Build system: **Clojure CLI (`deps.edn`) is the only build** (no Gradle/Maven,
      no compiled-Java artifacts).
- [x] Compile target 17; stale Eclipse `.classpath`/`.settings` removed.
- [x] CI: `.github/workflows/ci.yml` runs only `clojure -M:test` on every push.
- [x] Generated javadoc (`doc/`) gitignored.

*Done when: one command builds and tests green in CI.*

## Phase 1 — Identity & the Cosmos boundary *(unblocks everything)*

- [x] Introduce `Address` value type (content-addressed hash by default; tumbler-like
      hierarchical form reserved for future koine).
      **Satisfied (2026-10-15, v7):** content addressing is `knowledgebase.topos` (SHA-256 over
      `type|provenance|payload`) with the koine hierarchical form in `knowledgebase.ref`
      (`kosmos:<key-id>:<topos>`, spans `<ref>@<off>.<len>`).
- [x] Every `Content` gets an immutable `Address`; replace reference-equality uniqueness.
      **Satisfied (2026-10-15, v7):** every piece is admitted at its `dispatch/topos-of`
      address and the cosmos is keyed by topos; Java was retired (P6).
- [x] Replace `RootNode.getInstance()` singleton with a `Cosmos` context object owning
      roots, indexes, and factories. Multiple docuverves per JVM become possible.
      **Satisfied (2026-10-15, v7):** the `RootNode` singleton died with the Java retirement
      (`grep RootNode src/` is empty); a cosmos is a plain immutable value and multiple cosmoi
      coexist (the koine tests run two in one process).
- [x] Freeze behavior with tests before refactoring (suite already exists — extend it to
      pin equality/versioning semantics).
      **Satisfied (2026-10-15, v7):** the suite is 597 tests / 2695 assertions at this revision.

*Done when: two independent docuverves coexist in one test, contents compare equal by
address, no global singletons remain.* → prerequisite for (a).

## Phase 2 — De-god `Content` (split the four axes) — core moves done

Per [content-god-object-analysis.md](research/content-god-object-analysis.md):

- [x] Role interfaces landed: `Identified`, `Payload<T>`, `Provenance`, `Linkable`,
      `Versioned`; `Content` implements all five — the seams for Phases 3–5.
- [x] Killed mutable lazy `version()` init: every content carries its Version from
      construction; reading never mutates.
- [x] Ekdosis forks are divergent (gap G3 closed): `buildFrom` honors explicit payload,
      child versions wrap their own content; identical forks remain knowably-same
      (equal topos).
- [x] Provenance bug fixed: `IntegerContent` no longer silently drops its author.
- [x] Link indexes live at the Cosmos level (`linksFrom`/`linkedFrom`); per-object
      `Linkable.links()` remains as the local view until the Clojure dispatch layer
      replaces it (P3).
- [x] Closed with the Clojure docuverse layer: methexis by Topos resolution (G1,
      `knowledgebase.cosmos`) and span-level addressing groundwork; the tolerated
      `content ⇄ node` package cycle died with the Java retirement (P3/P6).

*Done when: `Content` no longer stores author/version/links state directly; all existing
tests pass with address-based semantics.* — state is now immutable-after-construction;
full interface extraction completes with P3.

## Phase 3 — Open datatype extension (Clojure) — core landed

- [x] `knowledgebase.dispatch` (`src/clojure/`): open multimethod dispatch
      (`render`, `topos-of`) over all hyle; legacy Java datatypes registered,
      closed visitors superseded at the query level.
- [x] `knowledgebase.cosmos`: pure-functional universe on persistent maps —
      admit/link/backlinks, divergent ekdoseis (`fork`/`birth`), methexis by
      topos with identity-transparent addresses and resolution. Enfilade
      properties (untouched ancestors, O(log n) forks) come free from immutability.
- [x] Proof datatype: `knowledgebase.types.url/UrlContent` — defined entirely in
      its own namespace, registers via `defmethod`, participates in every
      operation with zero core edits. Acceptance test for goal (b) passes.
- [x] Remaining work completed by the Java retirement (dispatch multimethods
      supersede all legacy visitors); the tolerated `content ⇄ node` cycle died
      with the legacy packages.

*Done when: a Clojure-only datatype participates in all queries without touching Java code.*
→ core acceptance satisfied; full migration continues in P6.

## Phase 4 — Structural sharing & scale — core landed

- [x] Persistent structures natively (Clojure maps): forks return new cosmos values,
      ancestors untouched — verified by benchmark (`clojure -M:bench`):
      **fork cost ~flat across universe sizes** (0.10 ms @ 1k vs 0.04 ms @ 100k).
- [x] Indexes maintained incrementally on admission: topos→hyle, link↔backlink,
      demiourgos→topoi; ekdosis DAG lookups via the pieces themselves.
      Measured: backlinks lookup **~0.8 µs/op** at 100k pieces; author query is a pure
      index hit.
- [x] Batch admission (`admit-all`) and lazy traversal (`topoi`, `hyle-page`)
      for store-backed pagination.
- [x] Benchmark harness: `knowledgebase.bench` / `clojure -M:bench` (manual, not CI).
- [x] Remaining measurement closed out with the Java Cosmos retirement;
      benchmarks measure the pure cosmos (store adapters remain P5 territory,
      where I/O dominates).

*Done when: benchmark targets met; version copy cost independent of document size.*
→ satisfied by the pure cosmos core.

## Phase 5 — Elasticity adapters (SPIs) — core landed

- [x] The SPI is `knowledgebase.store/UniverseStore` (`save!`/`restore`): because a
      cosmos is an immutable value, storage reduces to snapshot-in/out. A shared
      **conformance suite** (`store/conforms?`) gates every backend.
- [x] Reference backends:
      - in-memory atom store (default, tests, REPL);
      - **EDN file store** (`knowledgebase.store.edn`) — the whole universe as one
        human-readable file; schema-aware codec serializes topoi as hex digests and
        rebuilds them identity-preservingly via `Topos.ofValue`. Atomic-ish write
        (temp+rename). Round-trip equality of a full cosmos verified.
- [x] Agent-facing surface: `knowledgebase.facade/handle` — pure, transport-free request
      handler answering the Xanadu questions (deep-link fetch, two-way links, provenance,
      ekdosis alternatives, methexis resolution, pagination) + `serve!`, a zero-dependency
      JDK-HTTP adapter speaking EDN over loopback. JSON/MCP transports would be further
      adapters over the same function.
- [x] **MCP framing landed** (`knowledgebase.mcp`): JSON-RPC 2.0 over stdio —
      initialize/ping/tools-list/tools-call; seven tools (`kb_hyle_get`,
      `kb_links_from/backlinks`, `kb_by_author`, `kb_ekdosis_alternatives`,
      `kb_methexis_resolve`, `kb_page`). Run with `clojure -M:mcp`; point `KB_COSMOS`
      at an EDN file to serve a persisted universe. Verified live over stdio.
- [x] **Apothiki block store** (`knowledgebase.store.apothiki`): the CID/IPFS model
      proven locally — one immutable digest-addressed block per piece plus a manifest;
      passes the same conformance suite as every backend. Swapping the directory
      layout for real IPFS blocks is transport work, not design work.
- [x] **SQL backend** (`knowledgebase.store.sql`): the same block layout over JDBC
      (tested on SQLite) — `apothiki_block` + `apothiki_struct` tables; four backends
      now share one conformance suite.
- [x] **Streamable-HTTP MCP transport** (`knowledgebase.transport.http`): POST
      JSON-RPC → JSON response, notifications accepted with 202 — hosted agents can
      mount a remote KnowledgeBase universe.
- [ ] Remaining: real IPFS/Kubo transport behind Apothiki's layout;
      SSE server-push for MCP progress notifications (nice-to-have).

*Done when: same core runs unchanged against ≥3 backends.* → satisfied (memory + EDN +
HTTP façade); more backends are now mechanical additions.

## Phase 6 — Ecosystem & evolution — in motion

- [x] Publishable artifact: `clojure -T:build jar` → `target/knowledgebase-0.1.0.jar`
      (pure Clojure core, POM generated via tools.build).
- [x] Legacy node queries ported to open Clojure (`knowledgebase.dispatch`:
      `nodes-under`, `content-list`, `render-document`, `top-node-of`,
      `find-by-demiourgos`, `find-matching`) — the five closed NodeVisitor
      implementations are superseded at the query level; attribution compares
      demiourgos names, consistent with topos identity.
- [x] Koine sketch: `docs/research/federation-sketch.md` — CosmosId +
      delegated addresses, cross-universe methexis, merge-free ekdoseis,
      transcopyright-style policies for agent access.
- [x] **Metabasis** (`knowledgebase.metabasis`): enabled the Java→pure crossing — a
      legacy `Cosmos` became an immutable pure cosmos value, lossless by topos.
      Retired together with the legacy Java code once migration completed.
- [x] **Syntagma** (`knowledgebase.syntagma`): native arrangements — documents as
      ordered paths through shared hyle. Stable addresses (title+maker), immutable
      edits (append/insert/remove yield new cosmoi; elders survive), methexis-
      transparent rendering, nesting supported.
- [x] Facade/MCP extended: `:syntagma.render` op + `kb_syntagma_render` tool
      (8 tools total) — agents can read whole documents in one call.
- [x] **Java retired**: all legacy packages, JUnit suite, lib/assertJ jars, and
      build-java.sh removed; topos is plain string data; cosmos values natively
      EDN-serializable; `architecture_test.clj` enforces java-remains-retired.
- [ ] Remaining: Maven Central release once API stabilizes (needs credentials);
      real IPFS/Kubo transport hardening.

### Phase 6 additions — retrieval & measurement (2026-08)

- [x] **Noema** (`knowledgebase.noema` + `transport.noema-client`): semantic
      retrieval as pure vectors — cosine, hybrid merge-rank with exposed
      component scores, neighbor queries; embeddings are DERIVED DATA in a
      sidecar outside piece digests (Ollama adapter, `KB_OLLAMA_URL` /
      `KB_EMBED_MODEL`); degraded-hybrid always flagged. MCP surface grew to
      15 tools (`kb_search mode=semantic|hybrid`, `kb_similar`).
- [x] **Benchmark realism pass** (`scripts/mcp_bench.clj`, `scripts/fetch_corpus.clj`):
      same-shape apples-to-apples vs agent-memory systems (cold embedding
      ingest + warm semantic/hybrid/similar latencies), write-path comparison
      across all three Apeiron backends (EDN / SQL / Apothiki), concurrency
      tier (8 mixed readers under hot-swap). Found and fixed along the way:
      SQL backend paid a disk sync per row (autocommit inserts) — transactional
      batch writes took a 4 928-piece save! from ~51 s to ~14 ms; noema-client
      now retries transient Ollama failures.
- [x] Remaining: grow the real-corpus base beyond ~300 articles (Wikipedia
      throttling makes this slow-going); ANN index for noema if universes
      exceed brute-force-cosine comfort (~100k hyle).
      **Satisfied (2026-10-15, v7):** the ANN index landed as `knowledgebase.noema.hnsw`
      (R1, persisted in the sidecar envelope) and the production corpus was regrown to
      11,359 hyle (`target/bench/regrow/cosmos.edn`, plus the deep-regrowth and EpicIntel
      ingest drivers); the staged full-Wikipedia attempt is tracked separately under v7's
      **Scale** item (streaming/block store + sharded ANN).

---

## Open threads, ranked

*Reprioritized 2026-08-25 after TWO external agent audits of the live MCP
server — [mcp-audit-2026-08.md](research/mcp-audit-2026-08.md) (C1–C8)
and a regression/creative pass (`MCP_TESTER_SUGGESTIONS.md`, C9–C10/S1–S10) —
plus our benchmark realism pass.*

**Tier 1 — llmwiki durability & correctness — CLOSED 2026-08-25**
1. ~~Persist agent writes (audit C1)~~ DONE.
2. ~~Correctness wins~~ DONE: topos validation (C6); `kb_stats` (C8);
   response caps (C4).
3. ~~HTTP entrypoint parity + noema wiring (C2)~~ DONE.

**Tier 1.5 — second audit round (2026-08-25, same day)**
3a. ~~`kb_transclude` write tool (S6)~~ DONE: `demiourgia/methexis.transclude`
    + MCP `kb_transclude` — agents can author true transclusions now (the
    Xanadu core feature was previously un-authorable through the API).
3b. ~~Paging on `kb_by_author` (S1/C4b)~~ DONE: limit/offset declared in the
    inputSchema and honored server-side; responses carry `{topoi total offset}`.
3c. ~~`kb_share` whole-universe inline (S2/C4 residual)~~ MITIGATED: root-less
    exports now require explicit `{"all": true}` or a root. A handle/URI-based
    export remains open (Tier 2).
3d. ~~Deferred persistence (S3/C9)~~ PARTIAL: writes accept `"defer": true`
    (skip per-write flush; `kb_persist` is the barrier). NOTE: the audit's
    suggestion to "default to SQL, already faster" is contradicted by our
    measurements — SQL save! is ~30% SLOWER than EDN at every tier; Apothiki
    is ~2× faster than both. A truly incremental store remains open (Tier 2).

**Tier 2 — retrieval at scale**
4. ~~Persistent zetesis index (C5)~~ DONE (identity-keyed cache; ~350× warm).
5. ~~Incremental embedding (C10)~~ DONE 2026-08-25: vector fills are
   budgeted per call (`mcp/*max-fill-per-call*`, default 250) so a cold
   corpus never blocks one request; partial coverage is flagged
   `:indexing {covered total}` on semantic/hybrid/similar responses; new
   `kb_embed {limit}` tool is the explicit warmup, converging to
   `remaining: 0`. Sidecar persists after every batch — interrupted fills
   resume from disk. Verified live: kb_embed filled exactly the 1 missing
   vector; probe piece ranked #1 at 0.79 immediately after warmup.
6. ~~Write-path cost (C9 remainder)~~ DONE 2026-08-25: KB_PERSIST_MODE
   selects eager (default, sync flush — C1 guarantee unchanged) | debounced
   (writes return `:persisted false`, background drain flushes within
   KB_PERSIST_DEBOUNCE_MS, identity-checked dirty queue survives concurrent
   newer writes, shutdown hook flushes) | manual (kb_persist only).
   Live @ ~7k hyle on EDN: mean write RTT 476 ms → **4.4 ms** (~100×) in
   debounced mode. An incremental/segmented store remains available if
   universes outgrow this; Apothiki already skips unchanged blocks.
7. ~~Balanced retrieval policy~~ DONE 2026-08-25: all four sketch
   prerequisites landed — persistent index cache, budgeted semantic fills,
   headers-only `kb_page` (`include_payloads=false`: 0.74 MB vs 7.22 MB for
   a full 7k-universe crawl), and strategy guidance embedded in tool
   descriptions (search finds addresses; exact links and cheap crawls do the
   walking). The balance itself stays agent-side policy — measurable per
   workload rather than a hardcoded pipeline.
8. **Corpus graph quality** — mention-derived linking is substring-based;
   short titles became super-hubs (348/667 docs are TLD stubs; "cern" ⊂
   "concern"). Word-boundary matching landed in the round-v3 regrowth
   (`scripts/corpus_regrow.clj`, `contains-phrase?` boundary probes) —
   the LIVE fused cosmos (`target/bench/regrow/cosmos.edn`) is built with it;
   the OLDER bench universe (`target/bench/cosmos-1.edn`) still carries the
   TLD-stub super-hubs until its next regeneration.

**Tier 3 — surface & ecosystem** *(reprioritized 2026-08-26 after audits
rounds 3-5 — `docs/research/mcp-tester-round3.md` plus the standing QA
harness in `usertest/`, whose SUGGESTIONS.md is the live findings file)*

9a. ~~Backend-agnostic MCP server (round-5 B3, P0)~~ DONE 2026-08-26:
    `build-state` selects the Apeiron backend from the KB_COSMOS shape
    (*.edn -> EDN file, *.db -> SQL/SQLite, directory -> Apothiki blocks)
    with a KB_BACKEND override — restore and persistence share one store
    instance. Live-verified per backend: boot, persisted write, and
    restart-survival all pass on SQL and Apothiki scratch media. The
    Elastic constraint now holds at the agent surface.
9b. ~~Recursive methexis transparency (round-5 L)~~ DONE 2026-08-26:
    `render-ref` follows participations AND expands syntagma origins
    recursively, cycle-guarded by a seen-set (`:rendered` carries nested
    children). Xanadu transparency holds at arbitrary depth; self-
    transclusion terminates.
9c-2. ~~kb_similar fails on uncovered/structural topoi (round-6 F)~~ DONE
    2026-08-26: at scale, a neighbor query against a topos outside partial
    vector coverage (or a methexis pointer) returned a deterministic
    unknown-topos error. kb_similar now follows methexis pointers
    transparently before ranking (parity with render) and performs a
    TARGETED single-vector fill (~13 ms) when the queried topos lacks
    coverage - neighbor queries never depend on bulk-fill scheduling;
    genuinely non-embeddable topoi get an explicit {:not-embeddable}
    error.
9c. ~~Malformed-argument robustness (round-3 B1)~~ DONE 2026-08-26: null/
   missing/non-string `topos` leaked a ClassCastException from sorted-map
   lookups (invisible against an empty cosmos, immediate on any real one).
   All facade topos-taking branches now return `{:bad-topos}` / `{:bad-after}`
   structured errors; the exception catch reports the class name too.
10. ~~structuredContent JSON (C3/S5)~~ DONE 2026-08-26: every tools/call
    result now carries a `structuredContent` object (real JSON) derived at
    the protocol boundary from the emitted text — parity guaranteed by
    construction, single point of implementation (`with-structured-content`
    in rpc-handle). Keyword keys/values become strings; bare arrays wrap as
    `{"result": [...]}` per MCP's object requirement; oversized payloads
    (>4 MB, e.g. whole-universe kb_share) skip derivation rather than pay a
    duplicate parse; errors are structured too ({"status": "error"}).
    Verified live: stats as native dict, headers-only page entries as
    objects, malformed-call errors machine-readable.
11. ~~Concurrency semantics (C7/S8)~~ DONE 2026-08-26: server state carries
    a monotonic :version; writes accept `{"if-match": N}` — stale counters
    refuse with {:conflict {expected actual}} before anything happens;
    successful writes return the bumped :version. Verified live.
11b.~~Correction surface (S7)~~ PARTIAL DONE: `kb_unlink` (demiourgia
    links.unlink) removes a syndesmos bidirectionally with full validation —
    structural correction without touching content history. Content
    retraction remains declined-by-design: amendments are ekdoseis.
12. ~~Component stress suite: ekdosis~~ DONE 2026-08-26
    (`scripts/ekdosis_stress.clj`, live numbers on the 7k-hyle corpus):
    deep chains x200 cost a flat **0.16 ms/fork** with `alternatives-of`
    reads ~0.000 ms at depths 10-200 (O(1) map lookup, zero depth penalty);
    wide fan-out to k=250 on one piece likewise flat; 100 deferred
    `kb_fork` MCP calls at 42 ms mean (HTTP+JSON dominates; structural
    cost is the 0.16 ms); storage amplification **0.23x** per fork
    (~466 bytes vs ~2 KB/base piece). The Xanadu undecided-alternatives
    claim holds with no hidden O(depth). Syndesmos-density and
    syntagma-nesting extensions remain open if ever needed.
13. **Kubo/IPFS transport** behind Apothiki's block layout (`KB_KUBO_RPC=1`
    tests exist; needs a running Kubo container).
14. **Small finishers**: kb_stats enrichment + vector coverage (S4r/S10);
    `kb_share all:true` streaming-to-handle instead of inline blob (C4r);
    SSE server-push; Maven Central.

**Reversed after round-4 audit**
- *S9* was declined in round 3 ("hybrid IS the degrade path"); two
  independent audits pushed back and the flagged-degrade contract won:
  semantic now degrades to lexical with `:degraded true` + cause, identical
  to hybrid. The flag preserves honesty; uniform ergonomics won. Verified
  live against a dead embedder URL.

---

## Roadmap revision v2 — 2026-08-26 (post round-6 audit + full-cosmos fitness week)

*Inputs: the standing QA findings file (`usertest/SUGGESTIONS.md`, all findings
CLOSED & verified through round 6), and one week of *real-use* evidence: deep
corpus regrowth over MCP (13 907 calls), codebase ingestion (EpicIntel,
637 calls, `:code` hyle via the open default recipe — no core edits), ASCII
cartography, and a grounded essay composed of **11 methexeis + 6 fresh
pieces** used as an agent-side reasoning cache.*

**What real use proved**
- The MCP surface sustains bulk authoring (724 ops/s admit, barrier-cadenced
  manual persistence) and cross-layer binding done purely by reads
  (`kb_by_author` → payload matching) worked but deserves a tool.
- Methexis-grounded curation materializes relevance across graph-stranger
  regions (OSINT dossier ↔ SOCKS proxy file share no syndesmos; only the
  essay co-contains them). One render = pre-vetted bundle with citations.
  This is the "llmwiki beats RAG" claim made operational.
- Honest gaps found in use: no name→address lookup beyond provenance listing
  (binding needed bespoke code); prose-anchor search sometimes finds nothing
  ≥ threshold (coverage gap, correctly skipped not faked).

**Reprioritized open work (R-numbers supersede old ranks)**

| # | Item | Why now |
|---|---|---|
| ~~R1~~ | **ANN index for noema — DONE 2026-08-26** (`knowledgebase.noema.hnsw`: pure deterministic HNSW, exact rescoring, sidecar-persisted `{:format 2 :vectors … :ann …}`, incremental via `ensure-ann!`, A/B switch `mcp/*ann-enabled*`) | measured on the fused cosmos: mean recall@10 96% (perturbed real embeddings), self-query p50 11.7 ms vs 17.7 ms linear + facade norm-rebuild skipped; both factors grow super-linearly with universe size |

| ~~R1b~~ | **ANN build speed + recall tuning — DONE 2026-08-27** (`knowledgebase.noema.hnsw` kernel: primitive `double[]` arrays memoized per computation (`volatile {topos -> arrs}`) — the graph value NEVER stores arrays, so EDN purity and sidecar round-trips are untouched; the boxed reduce/map `dot` was the ~29 ms/node hotspot; formula unchanged, scores bit-identical; rescoring still uses raw vectors + boxed math for auditability) | measured on the fused-cosmos vector cache (581×768): build **5.28 ms/node vs ~29** (5.5×), self-query recall@10 **100%** at default ef=64 (floor ≥93%) — the tempting "90%" reading was a bench artifact (k=10 includes self); suite 217/983 green |
| ~~R1c~~ | **ANN correctness hardening — DONE 2026-08-26** (Algorithm-4 diversity + keepPrunedConnections, prune-only-on-overflow linking, BFS reachability repair pass in build; two mcp_test contracts pin clustered-recall ≥0.9 and full reachability; edit-staleness guard in ensure-ann!; kb_persist = unified cosmos+sidecar barrier) | fixed silent fragmentation that shipped first (real x1: unreachable 1,128/6,337 → 0; recall@10 70% → 99.6% mean at ef=64; own-node misses 20/100 → 1/100; similar p50 42→14 ms on live fused run, 212→37 ms in-process at 7k) |
| ~~R2~~ | **Persisted zetesis index — DONE 2026-08-27** (`zetesis/persistable` drops the bulky `:texts` duplication — rebuilt from the restored cosmos by plain joins; index rides the sidecar envelope as `:zetesis`; `kb_persist` records it ONLY when the cache provably matches THIS cosmos via identity check, so a stale index never sits beside a fresh snapshot; boot seeds via n-docs validation — sound because pieces are immutable, so any hyle mutation changes the count) | live verified on the fused cosmos (11 359 hyle): first search after restart **808 ms → 1 ms**, identical topoi; rebuild-on-mismatch correctness preserved |
| ~~R3~~ | **Background embedder — DONE 2026-08-27** (`mcp/embedder-cycle!`: one bounded fill off the request thread over the CURRENT cosmos — vectors are additive content-derived data so a cycle racing writes can only merge what is still missing; opt-in via `KB_EMBED_INTERVAL_MS`, default stays request-time budgeted fills; worker idempotent like the flusher, wired into BOTH entrypoints; failure recorded under `[:noema :background-last]` instead of crashing; sidecar progress per batch) | 4 new mcp_test contracts: batched drain converges to remaining=0, opt-out/idempotency, async drain persists durability, broken embedder keeps the server answering kb_stats normally |
| ~~R4~~ | **Incremental write path — DONE 2026-08-27** (`knowledgebase.store.journal`: a WAL decorator around ANY Apeiron backend — content addressing makes an op-log a complete durability story since pieces are immutable and demiourgia mutations deterministic; opt-in via `KB_WAL=1` (+`KB_WAL_MAX_OPS` auto-checkpoint threshold, default 1000); `KB_PERSIST_MODE` meanings collapse into compaction policy: eager=threshold inline, debounced=cadence, manual=`kb_persist`; record = `{gen version, op dem-op, args}` so replay is literally re-running demiourgia; torn-tail rule drops garbage lines loudly at boot; generation == `:version`, which if-match concurrency already trusts) | suite x3 stable green incl. 7 integration contracts; live on the fused cosmos: journaled write **0.5–8 ms vs 0.25–2.2 s** whole-snapshot, checkpoint ~420 ms, boot+replay of pending ledger +229 ms over plain reload |
| ~~R5~~ | **Name/address discovery tool (`kb_lookup`) — DONE 2026-08-27** (facade op `:hyle.lookup`, deterministic by design: `by:syntagma` = pure O(1) stable-address computation `syntagma-topos(title, maker)` + existence check; `by:title` = exact meta-title matches through the identity-keyed zetesis index with optional author narrowing via the provenance index; `by:text` = whole-word-boundary containment over indexed texts — the anti-"cern"-in-"concern" contract. Zero hits honest-empty; ambiguity returns whole; no server-side guessing) | 5 new mcp_test contracts incl. empty-cosmos robustness; R2's persisted index makes lookups free after restarts; end-to-end binding of a known name is now ONE call instead of hand-rolled kb_by_author+payload scans |
| ~~R6~~ | **Curation as first-class workflow — DONE 2026-08-27** (`kb_cite` tool #22: facade op `:syntagma.cite` emits ordered provenance manifests — `{position ref kind origin title demiourgos}` with methexis origins resolved inline and bounded-depth for self-transclusion; ANY topos degrades to a single-entry manifest so fragments are citable by the same contract; provenance natively structured via C3's structuredContent, zero extra derivation) + `docs/CURATION.md` codifying the anthology loop (discovery→bind→participate→compose→WAL-backed durability) that previously lived in one script's conventions | 5 unit contracts + live probe on the fused cosmos citing a real regrow-era anthology (3 ordered rows, maker attribution honest); suite x2 green |
| ~~R7~~ | **Beyond-RAM serving (the enfilade) — DONE 2026-08-27 (E1–E4, spec: [enfilade-design.md](research/enfilade-design.md))** (`knowledgebase.enfilade` E1: pure WID/DSP tree — byte-precise read projection, piece-granular structure, D10 rebalance-invariance pinned, sharing via `identical?` subtrees, 10k appends height ≤5; `knowledgebase.store.enfilade` E2: content-addressed blocks + spine roundtrip, idempotent rebuild, torn-spine :corrupt-spine honesty; E3: `KB_ENFILADE=1` gate — boot refreshes artifacts, `se/materialize-window` assembles REAL cosmos values from blocks, kb_stats probe keys, read parity gate-on/off) + G2 span addressing (`<topos>@off.len`, byte-precise) | live soak at 17,706 hyle (6,347 grown from local corpus_books cache): build 1.6 s, idempotent rebuild 1.4 s, windowed materialization 2.17 ms/piece, disk ≈1.03× base. FOLLOW-UP (parked): metadata-only base boot + span-level kb_link/methexis need their own specs |
| R8 | Multi-writer concurrency (sharding/CAS layers over if-match) | team-wiki shape, not single-agent second brain (#6) |

*Execution order agreed 2026-08-27: **R2 → R3 → R5 → R4** — ALL DONE 2026-08-27
(with R6/R7 delivered same day; R1b remains open, R8 parked). The human+LLM documentation
set (WHY/GUIDE/ARCHITECTURE/MCP, expanded GLOSSARY, CURATION, llms.txt) landed 2026-08-27,
covering part of R6's guide half.*

Still parked from Tier 3: Kubo/IPFS transport hardening (13),
SSE server-push, Maven Central release, `kb_share` streaming export (14).
Corpus quality leftovers fold into any regrowth run: purge TLD-stub hub links
from the old bench universe; alias/disambiguation pass for entity dossiers.

Dev-ergonomics note: bhauman's clojure-mcp (v0.5.1, `:cli-assist`) installed
for REPL-integrated Clojure development; wrapper `.kilo/clojure-mcp-start.sh`
+ `kilo.json` mcp entry; project nREPL alias `:nrepl` in deps.edn.

---

## Roadmap revision v3 — 2026-08-28 (post UAT rounds 7-8 + enfilade week)

*State: every R-item of revision v2 is DONE (R1–R7 incl. R1b/R1c). The enfilade
serving path (R7/E1–E4) and the binary vecstore (E5) landed; the documentation
set (WHY/GUIDE/ARCHITECTURE/MCP + GLOSSARY/CURATION + llms.txt) is live. UAT
round 9 pending with updated runbook scenarios H (enfilade/vecstore) and I
(ANN engagement).*

### Delivered since v2 (2026-08-27/28)
- R2 persisted zetesis (808 ms → 1 ms restart), R3 background embedder,
  R4 WAL, R5 kb_lookup, R6 kb_cite + CURATION.md, R7 enfilade E1–E4,
  R1b ANN kernel (5.5× build, recall 100%), E5 binary vecstore (fp64
  segments, model-scoped, torn-tail tolerant).
- Production sidecar regenerated with `:ann` (the round-7 "hang" was a
  deployment gap, not code).

### Open work, ranked

| # | Item | Status / trigger |
|---|---|---|
| ~~E6~~ | **Metadata-only boot (read-only v1) — DONE 2026-08-28** (`KB_ENFILADE=metadata`: spine+links+zetesis+vectors from artifacts, base cosmos never restored; `knowledgebase.store.metadata` synthesizes meta-cosmos for stats/by-author/lookup, materializes render/cite closures + page windows from blocks; lexical search ranks from postings then hydrates hit snippets; block-derived index fallback when the sidecar lacks a seed; kb_persist = sidecar-only (window-cosmos clobber guard); writes honestly refused) | live on the fused cosmos (11,359 hyle): boot **2,060 ms → 421 ms (~5×)**, first search derives the index from blocks in 152 ms, search parity (topoi+snippets) exact vs full mode |
| ~~E7~~ | **mmap knn + metadata-only writes — DONE 2026-08-28** (vecstore mmap kernel, scores bit-identical to heap by contract; live x1 bench: heap ~1.0 µs vs mmap ~2.0 µs per 768-dim distance but zero materialization/heap footprint — heap kernel stays <100k vectors, mmap is the beyond-RAM path; metadata WRITE PROMOTION: first write materializes the universe from blocks + promotes the session to full mode, durability through the normal store path, restart-survival pinned by contract) | closes the beyond-RAM serving arc: lean boot + full read parity + durable writes |
| ~~SPAN~~ | **Span-level kb_link/methexis — DONE 2026-09-20** (`knowledgebase.span`: `<topos>@off.len` parsing, UTF-8 bounds, byte-precise extraction, text-in-recipe identity `sha256("span|source|off|len|text")`; spans are first-class hyle with a `:spans` cosmos index; `:span.admit` + span-aware link/unlink/transclude; `kb_span`/`kb_spans` over MCP; metadata-only boot carries the spans index and closure follows span origins) | 4 commits: f4f2db2 (4.1), 70c0328 (4.2), abfd7fe (4.3), c93468e (4.6). **SUPERSEDED IN PART (2026-10-16, v8):** the address/relation ruling dropped the `<text>` member (`span|<source>|<off>|<len>`, `ead9715`), RETIRED `kb_span` and `:span.admit` (the catalogue 28 → 27, `d7e7b18`), and made `kb_spans` answer the relation's DERIVED inverse — the `:spans` index remains, derived, indexing span PIECES only |
| R8 | Multi-writer concurrency (sharding/CAS over if-match) | **DONE (core)**: CAS decorator + MCP `KB_CAS=1` (store generation seeds `:version`; stale writers refuse with `{:conflict {:expected N :actual M}}`); CAS+WAL unification under a cross-process file lock (**CharAznable**); native generation sources (SQL `apothiki_meta`, Apothiki `generation.edn`); pure `cosmos/merge-cosmoi` sharding primitive (conflicting pieces at the same topos refuse). Routing/policy stays agent-side |
| T3 | Kubo/IPFS transport hardening; SSE push; Maven Central release; kb_share streaming export | parked — infrastructure/credential gated |
| CORPUS | Purge TLD-stub hub links from old bench universe; alias/disambiguation pass for entity dossiers | folds into any regrowth run |

### Ekdosis adoption (2026-09-23, DONE)

The document-level half of Addressing v3 shipped — the arrangement-addressed
edition tree, the lineage/drift reads, the recorded adoption write, and the
pinned-slot/selector grammar. `clojure -M:test` **354 tests / 1735 assertions /
0 failures**; MCP surface **26 tools**.

Binding rulings for this arc:
- **Non-destructive tree versioning wins for documents too.** A syntagma's
  stable address (`sy/syntagma-topos(title, maker)`) is its ORIGIN, never a
  mutable slot; every distinct arrangement is addressed
  `sha256("arrangement|<origin-topos>|<canonical sequence joined by |>")`.
  **NOTE 2026-10-16:** the arrangement address is parent-relative now
  (`sha256("arrangement|<parent>|<sequence joined by |>")`); see
  `document-content-relations.md` §13.
  `compose` locates an existing arrangement first (idempotent, same cosmos
  value); a changed sequence without `:edition-of` is REFUSED
  `{:collision {:doc :existing-arrangement :requested-arrangement :hint}}`; with
  `:edition-of` it mints an edition at its own address with parent `:edition-of`.
  `append-to`/`insert-at`/`remove-at`/`replace-at` return `[cosmos
  arrangement-topos]` and never rewrite the origin. `fork-ekdosis` derives an
  arrangement child address (never the parent's own) or refuses
  `:child-topos-required`.
- **Participation stays PINNED.** Nothing auto-follows a fork at render time;
  `dispatch/render` and `render-syntagma` stay edition-blind.
- **Drift is visible via lineage annotations.** `lineage-ancestors`/
  `lineage-leaves`/`lineage-descendants`/`lineage-summary`; MCP read
  `kb_ekdosis_lineage`; `kb_cite` rows carry `:edition {:root :leaves :count
  :ambiguous :origin-edition}` when the pinned origin's lineage is multi-node —
  leaves/count/ambiguous are the ROOT's leaf set, so a citation pinning one
  diverged edition reports `:count 2 :ambiguous true`; `kb_syntagma_render` adds
  the same behind `include_editions: true`.
- **Adopting a newer edition is ONE explicit, recorded write.**
  `:syntagma.adopt` / `kb_adopt_latest` re-pins one position, mints a new
  arrangement, and admits an `:adoption` piece (payload
  `adoption|doc=…|arrangement-from=…|arrangement-to=…|position=…|from-ref=…|to-ref=…|why=…`)
  linked to the document and both refs. A participation position is re-pinned to
  a NEW participation in the adopted edition; a span position is refused
  `:cannot-adopt-across-a-span`.
- **Selectors are read-time policy and are never stored.**
  `ref/parse-selector` handles `T:+`/`T:*` outside `parse`; `kb_ekdosis_lineage`
  accepts both, `kb_syntagma_render`/`kb_cite` accept `:+`; every write op
  refuses a selector `{:selector-not-storable}` and a non-default pinned slot
  `{:edition-slot-not-storable}`. The pinned slot `T:E` is byte-compatible (a
  default slot is dropped, so stored bare topoi keep their exact spelling across
  the 6,989 / 11,359 / 13,976 / 3,962-piece universes).
- **Divergence is never auto-resolved; there is no privileged current version.**
  A document with two arrangements denotes a SET of leaves (`:ambiguous true`);
  `latest` refuses it unless `leaf` names one. `KB_ENFILADE=metadata` reaches
  read parity on link/backlink/alternatives (0 diffs across a 56-call facade
  audit). Demo: `scripts/ekdosis_methexis_demo.clj` §12–§15.

### Addressing v3 — Cosmos : Topos : Ekdosis : Span (document-level half DONE 2026-09-23 — see the entry above; the cosmos/koine slot remains parked)

*Design: [research/ekdosis-methexis-semantics.md](research/ekdosis-methexis-semantics.md) §5.*

Found while auditing the methexis claim: a reference today carries cosmos
(`kosmos:<key-id>:<topos>`), topos and span (`<ref>@off.len`) — three of four slots — and the
**ekdosis slot does not exist at all**, so a participation names one exact topos and a
corrected source (a fork, i.e. a NEW topos) reaches no participant until someone re-points the
ref by hand. Scope, staged and additive: **(1)** pure lineage reads
(`lineage-ancestors`/`lineage-leaves`) + staleness annotations on render/`kb_cite` — no grammar
change, no stored byte touched; **(2)** `:syntagma.adopt-latest`/`:rebind` write op, so adoption
is one call and one audit record; **(3)** the grammar — an optional **pinned** edition slot that
canonicalizes away when redundant (keeping every stored ref and every `methexis|`/`span|` digest
byte-identical), with `:+`/`:*` selectors admissible only in READ refs, never stored: a floating
ref would make a topos render differently over time and break `kb_cite`'s auditability and the
"no privileged current version" principle. Also found in the same audit (separate, smaller), both since **FIXED**: forking a syntagma
without an explicit `:child-topos` derived the parent's own topos (self-loop + in-place
overwrite) — `kb_fork` now derives the child address from the arrangement itself (never the
parent's own) or refuses with `:child-topos-required`; and re-composing a title silently
replaced the arrangement at that address — `kb_compose` now **refuses** a changed `refs`
vector without `edition_of` (`{:collision {:doc :existing-arrangement
:requested-arrangement :hint}}`), minting instead an arrangement-addressed edition
(`sha256("arrangement|<origin>|<sequence joined by |>")`) while the departure's origin
(`title+maker`) keeps rendering its own sequence. No stage invalidates the 11,359-piece
production universe.
**NOTE 2026-10-16:** the arrangement address is parent-relative now
(`sha256("arrangement|<parent>|<sequence joined by |>")`); see
`document-content-relations.md` §13.

**Implementation items, in dependency order** (design:
[research/ekdosis-methexis-semantics.md](research/ekdosis-methexis-semantics.md) §4):

1. **D — ekdosis-aware render + citation annotations (FIRST).** Reads only: no stored byte
   changes, no grammar change. `render`/`kb_cite` flag each ref whose lineage has newer editions
   (`:edition {:root :leaves :count :ambiguous :origin-edition}`), backed by pure
   `lineage-ancestors`/`lineage-leaves` reads plus a `:ekdosis.lineage` read op. This is what
   removes the dishonesty today: a render that is holding an out-of-date edition says so.
2. **C — `:syntagma.adopt-latest` / `kb_adopt_latest` (SECOND).** A write op that re-points a
   participation at the newer target in a NEW cosmos value and records why (lineage root, leaf
   chosen, ambiguity) — adoption becomes one call and one audit record. MUST refuse rather than
   guess when the leaf set is ambiguous (divergent forks ⇒ "latest" is a set) unless an explicit
   `:leaf` is given.

**Option B (floating refs resolved at render time) is REJECTED**, recorded here so it is not
re-proposed: "latest" is a SET under divergence (two forks of one parent have no newest), and a
floating ref makes a topos render differently over time, contradicting stable addresses,
cacheability and the no-privileged-current-version principle the ekdosis model rests on.

### Candidate arcs for the next session(s)

**A. Scale arc (E6→E7)** — finish beyond-RAM serving. The system stops
requiring the whole universe in RAM. Biggest remaining architectural bet;
E5's vecstore is the foundation. Measurable win: boot time and RAM become
O(metadata), not O(payloads); 28k-tier universes serve from disk.

**B. Consumability arc** — Maven Central release + versioned API surface +
hosted-demo (SSE/HTTP). The framework becomes `git dep`-able by outsiders.
Low risk, high ergonomic value; the doc set makes it viable now.

**C. Koine arc** — multi-cosmos addressing, cross-universe methexis,
access policies (federation-sketch.md). The Xanadu transclusion endgame:
"the same content knowably in more than one place" across universes. Largest
scope; benefits from E6's windowed reads as a foundation. **Decisions settled
2026-09-21**: CosmosId = public-key fingerprint (SHA-256 over the
algorithm-tagged key encoding); refs `kosmos:<key-id>:<topos>` (bare topos =
local); DNS `_kosmosid.<domain>` TXT `v=kosmosid1; id; key=alg:base64url;
rel; policy`; code keeps `CosmosId`/`knowledgebase.cosmos-id`, wire uses
`kosmos`; demiourgos gains optional `:key` now with the signed manifest as
authority; default policy denies payload but allows structural metadata
(local allows all). **F1 DONE 2026-09-21** (`knowledgebase.ref` +
`knowledgebase.cosmos-id`; demiourgos `:key` in identity; global refs
accepted structurally with `:unresolved-global-ref` until the resolver).
**F2 decisions settled 2026-09-21**: window rewrite to bare topoi +
`:koine` provenance; session-level requester identity (default
`:anonymous`); budgets depth 16 / 256 fetches / 8 MB / 2 s; transitive within
budget; remote backlinks deferred; `kb_resolve` diagnostic. Next: F2a
(`knowledgebase.koine`).

**D. Hardening arc** — R8 CAS layers, k8s-style restart drills, tier-3
benchmarks (28k vectors), long-soak stability. Preparation for real
deployment rather than new surface.

**DECIDED 2026-08-28: Arc A (E6→E7)** — the scale arc is the chosen next
session's work. Rationale: it is the last major architectural bet; E5's
vecstore already laid the storage foundation; the design is fully
specified (enfilade-design.md §2–3, §5.6) and ready for mechanical
implementation. Consumability (B) and koine (C) both benefit from
E6's windowed reads and remain strong candidates afterwards.

---

## Roadmap revision v4 — 2026-10-04 (hardening arc: two passes on the ISO 27002 assessment)

*Inputs: the ISO/IEC 27002:2022 control assessment
([research/iso27002-assessment.md](research/iso27002-assessment.md), revision 3) and the
follow-up work it ticketed. Two passes closed four control gaps — integrity (5.33/8.24),
durability (5.30), request bounds (8.6/8.20) and error disclosure (8.28/5.14) — plus
supply-chain and dependency fixes and one benchmark-fixture repair. Suite after both passes:
**394 tests / 1897 assertions / 0 failures**; MCP surface **26 tools** (all new code is
adapter/library-level, no new tool). Everything below is committed. This revision records the
WHY (which risk/backlog item) and the FUNCTION (what it does, where it lives); the reason side
in full is in the assessment.*

### `3d34e73` — restore-boundary integrity, atomic writes, request bounds, error redaction

- **WHY** — closes risks R2 (integrity trusted, not verified; snapshot writes non-atomic and
  non-durable; controls 5.33/8.24/5.30) and R7 (error output discloses internals; 8.28/5.14),
  and R3's size half (unbounded request body; 8.6/8.20). The three findings had been doc/impl
  drift: Apothiki's namespace docstring promised digest-checkable blocks that no restore path
  checked, and the "temp+rename" writes actually truncated the target in place.
- **FUNCTION**
  - **Integrity.** `knowledgebase.store/verify-cosmos!` (pure) re-derives every piece's topos
    with the open `knowledgebase.dispatch/topos-of` recipe; `ex-info` on a mismatch
    (`{:topos :derived :kind}`) or when derivation itself fails (`:unverifiable`, never a raw
    NPE). `mcp/build-state` calls it at boot after snapshot restore AND after WAL replay
    (with no WAL, the one post-replay value IS the restored value), before anything serves it.
    The store conformance suite (`store/conforms?`) admits its seed at its derived address and
    asserts the invariant, so all four backends (memory/EDN/Apothiki/SQL) pin it by
    construction.
  - **Durability.** `knowledgebase.store.atomic/replace-file!` writes `<target>.tmp`,
    `FileChannel.force true`, then `Files/move` with `ATOMIC_MOVE` (fallback
    `REPLACE_EXISTING`). It replaced the old `spit`-tmp + `io/copy` idiom at every
    snapshot/manifest/spine site: edn `save!`/`save-sidecar!`, apothiki `atomic-spit!` +
    manifest, journal truncate, vecstore manifest, cas generation, enfilade spine/links.
    Write-once content-addressed blocks intentionally keep their plain guarded `spit`.
    Pinned by inode-identity tests.
  - **Request bounds** on BOTH HTTP adapters (`knowledgebase.transport.http`,
    `knowledgebase.facade/serve!`): hard byte cap (default 8388608 = 8 MiB,
    `KB_MAX_BODY_BYTES` for `-main`, `:max-body-bytes` opt), 413 for an over-cap body *or* an
    over-cap `Content-Length`, checked before parsing; bounded daemon-threaded fixed pool
    (default 16, `:max-handlers`).
  - **Redaction.** `knowledgebase.redact/message` (pure) scrubs URLs (first) and absolute
    POSIX paths (≥2 segments) from exception MESSAGES at every site that puts `.getMessage`
    into an error payload (facade catch-all, the mcp search/similar/embed/persist/background-
    error paths, demiourgia's catch-all); the full unredacted text goes to `*err*` prefixed
    `kb: internal error:` — never stdout, which carries the JSON-RPC protocol in the stdio
    server. User CONTENT is never scrubbed (pinned byte-identical). Deliberately conservative:
    relative paths and single segments like `/etc` are untouched.
  - **Latent defect exposed and fixed.** The server never loaded the `:url` datatype, so its
    identity recipe fell back to `:default` (wrong addresses for `:url` pieces; boot refusal on
    the production corpus). `demiourgia` now loads it, and
    `test/knowledgebase/architecture_test.clj` gained the ORDER-INDEPENDENT source-scanning
    invariant `boot-boundary-loads-every-datatype-that-registers-an-identity-recipe`.
  - **Honest limit.** The parent directory is not fsynced, so the rename itself can be lost on
    a reordering filesystem; `com.sun.net.httpserver` exposes no per-request read timeout, so a
    slow-drip client is bounded only by the cap and the pool (not faked).

### `996ad03` — CI / supply chain

- **WHY** — R4 (no supply-chain controls; 8.8, 5.19–5.23): mutable action tags, no
  least-privilege token, no update automation.
- **FUNCTION** — top-level `permissions: contents: read`; the three actions pinned to commit
  SHAs with version comments; a `github-actions`-only Dependabot config; `SECURITY.md`
  (private vulnerability reporting + the honest limits of the auth control).

### `112fce7` — windowed reads verified at the choke point

- **WHY** — closes the §6.1 residual for the enfilade serving path (5.33/8.24): integrity was
  checked at the boot boundary but a window materialized from blocks could still be served
  unchecked.
- **FUNCTION** — `knowledgebase.store.enfilade/materialize-window` is the single choke point: it
  pulls the transitive `:source` chain of every REQUESTED `:span` (`address-deps`:
  cycle-guarded, render-through kinds `:span`/`:methexis`, bounded by the spine's leaf-metas,
  requested order untouched, a source absent locally simply not pulled) and returns the
  assembled window through `store/verify-cosmos!`. `:syntagma` is deliberately NOT expanded
  (its render is a vector, so a span can never have been admitted over it). Covers every
  windowed caller via `store.metadata/window-cosmos`: `:hyle.get`, `:hyle.page`, `:hyle.spans`,
  resolve, render/cite, index derivation, write promotion. `store.metadata`/`mcp` needed no
  change. **Honest gap:** no per-window cost was measured.

### `bfcdf46` — optional static Bearer auth

- **WHY** — R1 / 5.15 / 8.2 / 8.3 / 8.5: loopback was the only boundary; any local process
  (or anything with host-network access) got full read, write and whole-universe export.
- **FUNCTION** — new `knowledgebase.transport.auth` (`loopback-host?`, constant-time
  `authorized?` using `MessageDigest/isEqual` over the exact `"Bearer <token>"` string,
  `assert-bind-allowed!`); opts `:auth-token`/`:bind-host` (default `"localhost"`) with old
  arities preserved; a non-loopback bind without a token refuses BEFORE `HttpServer/create`;
  the per-request gate answers 401 before parsing or any state change (JSON-RPC `-32001` /
  EDN `:unauthorized`), closes the body and leaves the cosmos untouched. Env `KB_AUTH_TOKEN`
  (opt-in; unset = the previous unauthenticated loopback behaviour) and `KB_HTTP_HOST`; the
  banner prints only `auth: enabled|disabled`. **Honest limits** (in `SECURITY.md`): one shared
  static secret, no per-user identity, no TLS, no rate limiting, no rotation/revocation.

### `c128cd1` — gating dependency scan + Jackson patch pins

- **WHY** — R4's runtime-dependency half (8.8): Dependabot has no `deps.edn` ecosystem, so
  nothing scanned the actual runtime graph.
- **FUNCTION** — a gating `dependency-scan` CI job (clj-watson pinned `v6.1.0` /
  `be98e4db74fb8927db4825cc73bbe2606e44e5e3`, `scan -p deps.edn -t github-advisory -f`, needs
  `secrets.GITHUB_TOKEN`, no `continue-on-error`). Its first run found 4 advisories against the
  TRANSITIVE `jackson-core 2.17.0` pulled by cheshire 5.13.0; fixed by pinning `jackson-core`,
  `jackson-dataformat-smile`, `jackson-dataformat-cbor` at `2.18.11` in lockstep, with cheshire
  STAYING at 5.13.0 (a 6.2.0 major bump was tried and reverted as unnecessary risk). Post-fix
  scan: 0 vulnerable, exit 0.

### `7bbbc4e` — legacy-tier re-key

- **WHY** — the new boot boundary (`3d34e73`) exposed a benchmark-FIXTURE drift, not a product
  defect: `scripts/mcp_bench.clj`'s `piece-topos` still carries the pre-`pr-str` payload
  recipe, so `target/bench/cosmos-{1,2,4}.edn` were stored at old addresses and refused to boot
  (5,656 / 11,310 / 22,618 mismatches).
- **FUNCTION** — `scripts/rekey_legacy_tiers.clj` (idempotent): recomputes both old and new
  addresses from piece CONTENT, remaps every reference site, validates in memory
  (`verify-cosmos!` + a ref-level `check-refs!`) before writing, writes via
  `store.atomic/replace-file!`, and re-keys sidecar vectors and ANN node keys with a safety
  gate that discards rather than corrupts. Result: 6,989 / 13,976 / 27,950 pieces, 0
  mismatches, all boot; vectors re-keyed, 0 orphans. A rebuild was rejected because the tiers'
  SEMANTIC section needs a live Ollama (absent here) and would have destroyed the vectors.

### Open work — new, surfaced by this arc

1. `scripts/mcp_bench.clj`'s `piece-topos` (around line 71) still carries the pre-`pr-str`
   recipe, so a future tier rebuild from that script would recreate the drift — fix the
   recipe, or re-key again.
2. Tiers 2/4 keep the LEGACY sidecar name `cosmos-N.noema.edn`, which `build-state` does not
   look for (it wants `cosmos-N.edn.noema.edn`), so they boot without vectors even though the
   vectors exist on disk.
3. `target/bench/vecstore-x1/**` is still keyed by the OLD addresses (derived, not wired to a
   live cosmos) — candidate for the same re-key.
4. No parent-directory fsync after the atomic rename (the residual durability window above).
5. No lockfile and no SBOM; the dependency scan covers runtime deps only (dev/alias deps
   unscanned).
6. No per-window verification cost figure.

### Open work — pre-existing, still open

- **F2a koine** — pure `knowledgebase.koine` (registry, `CosmosHandler` protocol,
  resolution algorithm, window projection, in-memory handlers, tests); F2 decisions settled.
- **Tier-4 bench re-run** — the full ~28k tier has not been re-run since the harness fix.
- **Corpus quality** — purge the TLD-stub hub links from the old bench universe; alias/
  disambiguation pass for entity dossiers.
- **Kubo/IPFS transport** behind Apothiki's block layout.
- **SSE server-push** for MCP progress notifications.
- **`kb_share` streaming** export-to-handle instead of an inline blob.
- **Retention/erasure** policy for pieces and derived data (8.10/5.34) — immutability vs
  erasure is a design problem.
- **Persisted write timestamps** / audit trail (5.28/8.15) — no `created-at` exists anywhere,
  so who/when is unreconstructable.

### Deferred by the maintainer: LICENSE / CHANGELOG / version

The **`LICENSE` choice — and with it a `CHANGELOG` and any version bump — is deferred by the
maintainer**: no `LICENSE` file was added in either hardening pass and no version was changed.
This is a pending decision, not an oversight (assessment backlog item 7, controls
5.31/5.32/8.32), and it **blocks the "Maven Central release" roadmap item** in Phase 6 — the
generated POM declares no license, and publishing without one is not viable.

---

## Roadmap revision v5 — 2026-10-05 (semantic fill, artifact cache, koine F2a, semantic-koine decisions)

*Inputs: the day's work on the fused production corpus (semantic fill) and the next koine
slice. Source slices committed as `541833c` (fill path + enfilade artifact cache +
`knowledgebase.koine` F2a) and `6cc74fb` (the architecture diagram re-pinned to `541833c`);
fixture/tooling/doc changes in the same commit set. Suite: **430 tests / 2024 assertions /
0 failures**; MCP surface **26 tools** (unchanged — everything new is library/adapter-level).
This revision records the WHY (which risk/open item) and the FUNCTION (what it does, where it
lives); the semantic-koine reason side is in
[research/federation-semantic-sketch.md](research/federation-semantic-sketch.md) (revision 2).*

### `541833c` — the semantic fill path converged (embedding fault isolation + recovery ladder)

- **WHY** — closes a real availability/robustness defect (assessment-adjacent: 8.6 capacity,
  plus the derived-data integrity posture): on the production 11,359-hyle corpus, semantic and
  hybrid search returned `{:degraded true}` and `kb_embed` never converged (coverage stuck at
  581). One HTTP-500 payload in a 250-text batch rolled back 249 successes, and the client's
  6000-char cap was not context-safe for symbol-dense JSON.
- **FUNCTION** — `mcp/ensure-vectors!` now embeds in bounded chunks
  (`mcp/*embed-chunk-size*`, default 16) and, on a chunk failure, falls back to PER-TEXT
  embedding so a bad payload cannot roll back its siblings.
  `noema-client/embed-with-slices` makes an over-long input RECOVERABLE: it sends the capped
  prefix (`*max-input-chars*`, 6000) and halves on the model's context-length error down to
  `min-input-chars` (500), then throws a typed `ex-info {:reason :context-length}`. A text still
  unembeddable is recorded under `[:noema :skipped]` (`:embed-failed` | `:context-length`) and
  surfaced in `kb_embed` (`:skipped` / `:skipped-count`), search/similar (`:indexing :skipped`)
  and `kb_stats` (`:vectors-skipped`); skipped topoi leave `remaining`, so coverage converges
  over the embeddable set. **Outage guard:** a per-text failure is skipped only if a sibling in
  the same chunk embedded OR the failure is the typed context-length error — otherwise it
  propagates, so a dead backend degrades loudly instead of becoming thousands of permanent
  skips. The chunk-abort path persists completed chunks before rethrowing (the barrier is
  extended, never weakened).
- **Numbers** — coverage 581 → **10,631** in 3 calls / ~214 s (~47 pieces/s), skip list empty
  (26 payloads over 12,000 chars, up to 171,209, all embedded by the ladder); remaining 728 are
  blank-text structural pointers (727 `:methexis` + 1 `:code`). End state re-verified: the
  sidecar holds 10,631 = 11,359 − 728 vectors.

### `541833c` — enfilade artifact cache

- **WHY** — every windowed read re-parsed the 3.7 MB spine (~131 ms warm) regardless of window
  size; verification was never the dominant cost.
- **FUNCTION** — `store/enfilade.clj` gains `artifact-fingerprint`
  (`[dir, (size, mtime-nanos) of spine.edn and links.edn]`) and `load-dir-cached` (a `defonce`
  atom holding exactly ONE load result); `materialize-window` reads through it. Cheap
  fingerprint identity means a rewritten artifact is never served stale, and a single entry
  keeps distinct corpora/tests from sharing a snapshot. Block BODIES are deliberately NOT
  cached, so a tampered block is still refused by `store/verify-cosmos!`.
- **Numbers** (warm, 11,359-hyle corpus; my re-measurement — the session recorded
  0.076 / 0.53 / 2.83 / 11.2 ms): n=1 ~131 → **0.4** ms, n=10 ~131 → **1.6** ms, n=50 ~131 →
  **5.1** ms, n=200 ~132 → **13** ms; a pure cache hit ~0.02 ms. Per materialized piece
  (read + verify) ~57–64 µs (32–51 µs recorded).

### `541833c` — koine F2a (pure core)

- **WHY** — the next koine slice after F1: a PURE cross-cosmos resolver, so the network
  stays at the edge.
- **FUNCTION** — `knowledgebase.koine`: the `CosmosHandler` protocol (the adapter seam),
  a plain `{key-id → handler}` registry, `mem-handler`/`local-handler`, `default-budgets`
  (depth 16 / fetches 256 / bytes 8 MB / wall-ms 2000 / handlers 8 — each independently
  enforced, aborting loudly by name), policy as data (`allow-all-policy`; `default-policy` =
  deny payload / allow structural metadata), `:anonymous` requester default, and
  `resolve`/`project-window` admitting fetched remote pieces at their BARE TOPOI with a
  `:koine` provenance SIDE MAP (never inside a piece — provenance must not alter
  identity). Deferred: remote backlinks and `kb_resolve` (F2b/F2c). Nothing is wired to MCP.

### Fixture/tooling normalisation (same commit set)

- **UAT fixture content-addressed** (`scripts/uat_seed.clj`, `usertest/uat_run.py`,
  `docs/UAT_RUNBOOK.md`) — the Oct-4 boot-boundary verification made the fixture un-bootable
  because it was admitted at LABEL hashes through the low-level `cosmos/admit`, which performs
  no verification (unlike `demiourgia/admit-hyle`). The seeder now derives every address with
  `dispatch/topos-of` and writes a machine-readable `<cosmos>.topoi.edn` manifest; the harness
  reads it (`fxaddr`) instead of hardcoding digests, and gained a repeatable `-s/--scenario`.
  Matrix: **86 rows / 85 PASS / 0 FAIL / 1 INFO**.
- **Tier sidecar names** normalised to `<tier>.edn.noema.edn` (`usertest/sweep.sh`,
  `scripts/ann_scale.clj`, `usertest/prep_store.clj`, runbook): all tiers now boot WITH
  vectors (6,323 / 12,643 / 14,000), where tiers 2 and 4 booted with none.
- **Bench-fixture recipe** (`scripts/mcp_bench.clj`): `piece-topos` delegates to the canonical
  `dispatch/topos-of` (loading the datatype namespaces as `demiourgia` does), removing the ROOT
  CAUSE of the earlier tier drift; the inlined methexis recipe is gone.

### Semantic-koine decisions (design-only, `docs/research/federation-semantic-sketch.md` rev 2)

- **D1 — no vector ever crosses a cosmos boundary.** Embeddings are attackable/invertible
  (Cox/NIST adversarial-subspace framing) and therefore tainted derived data; the governing
  principle is "bind non-deterministic code (LLMs) within deterministic bounds". Semantic
  koine keeps only (i) local-only ranking over a resolved window and (ii) a shard-side
  ranking ORACLE returning `{topos, rank/score}` — never a vector, never payload. The oracle is
  probeable, so it needs a per-requester query budget and advisory-only semantics.
- **D2 — the model id is part of the wire contract** (typed refusal on mismatch). New §9
  requirement: an in-process embedding runtime so Ollama is not a hard dependency (recommends
  ONNX Runtime + MiniLM-class; llama.cpp/GGUF for weight parity; DJL if dependency weight is
  acceptable), a model registry with capability advertisement, and PINNED model identity
  (name + digest) in the sidecar key.
- **D3 — a NEW cross-shard rank fusion** (reciprocal rank fusion, `Σ 1/(k+rank)`, k≈60, topos
  tie-break), not an extension of `merge-rank` (whose intersection + per-list min-max scaling
  cannot work across disjoint cosmoi). Caveats: RRF discards magnitude (expose raw per-shard
  scores); optional fetch-and-rescore stage where payload policy allows, naming which stage
  decided each hit.

### Open work — new, surfaced by this arc

1. **`:ann` is not persisted by the fill path alone** — `ensure-ann!` mutates state only;
   the graph reaches disk via `kb_persist` or a later fill after a search. Decide whether a
   rebuilt graph should persist at fill time.
2. **Low-level `cosmos/admit` accepts arbitrary topoi** — consider a warn or a strict write
   path so third-party drivers fail at seed time (the UAT regression's lesson).
3. **`target/bench/vecstore-x1/**`** is still keyed by the OLD addresses (6,340 keys, 5,673
   not in the migrated tier-1 hyle) — candidate for the same re-key (or removal).
4. **`store.atomic/replace-file!` does not fsync the parent directory**; no per-request read
   timeout is expressible with `com.sun.net.httpserver`.
5. **Regrow boot cost** is now sidecar-dominated (~11–12 s boot, ~400 MB sidecar) — a boot-time
   budget question, not a defect (first semantic search is 179–249 ms).
6. **Semantic-koine open questions** (from the sketch): query-budget shape; how rich an
   oracle answer may be; pinned-identity scope / negotiation mode; confirmation of the bundled
   in-process runtime.

### New arc — embedding-backend SPI and model registry (D2)

Deliberately **separate** from the koine work, though D2 motivates it. Replace the single
injected `:embedder` fn with an explicit `EmbeddingBackend` boundary (`models` / `dim` / `embed`
/ `max-input`), a registry holding configured backends and their models, capability
advertisement per cosmos, and PINNED model identity in the sidecar key. Goal: a server can hold
several models, and small models run in-process on ordinary hardware with Ollama optional.
Slice order, per the sketch: F2c carries model negotiation + the registry alongside the ranking
oracle; the bundled backend (ONNX Runtime + MiniLM-class) is the recommended default.

### New arc — koine UAT / stress testing (queued at v5; LANDED at v7 — see v7/v8 and 2026-10-18)

The maintainer wants a dedicated UAT/stress-testing effort for koine under various
conditions and topologies (many shards, slow/absent shards, budget aborts, policy refusals,
model mismatch, mixed local/remote windows). **This arc MUST NOT start until koine
implementation is done — F2b (resolver wired, `kb_resolve`) and F2c (ranking oracle + model
negotiation)** — i.e. it follows koine implementation, it does not run beside it.

---

## Roadmap revision v6 — 2026-10-06 (ingestion, evaluation, koine F2b/F2c1)

*Inputs: an arc that turns the corpus into something measurable — a pure ingestion layer, a
retrieval-quality baseline, and a pinned embedding contract — plus three research notes.
Suite after the arc: **507 tests / 2349 assertions / 0 failures**; MCP surface **27 tools**.
Commits: `91a3349`, `5ce26a4`, `89424f1`, `bbf88fa`, `d7b0fa0`, and the docs `486a281` /
`3cd7b9e` / `8f7d56c` / `8f423d3`. WHY and FUNCTION per item.*

### `91a3349` — Anagnosis: a pure document-ingestion layer

- **WHY** — a corpus arrives as FILES, and every piece must enter the docuverse as
  content-addressed hyle; this is the prerequisite for the staged Wikipedia benchmark. Formats
  are adapters so a new one needs no core edit. (`docs/GLOSSARY.md`)
- **FUNCTION** — `knowledgebase.anagnosis` + `anagnosis.spi` (protocol, keyword registry,
  extension/magic sniffing) with `anagnosis.formats.{markdown,text,html,docx,pdf}`; a closed
  block vocabulary; `ingest` maps a document to `:block` pieces plus a syntagma at
  `syntagma-topos(title, maker)` and ONE content-addressed `:source` record linked to the
  origin (attribution survives; identical provenance collapses to one shared source piece).
  All I/O lives in `scripts/anagnosis_ingest.clj`; the `src/` layer is pure. New runtime dep:
  jsoup 1.23.2 (MIT) — the third.

### `5ce26a4` — Dokimasia: pure IR metrics + the first retrieval-quality baseline

- **WHY** — the corpus survey found the repo could not score retrieval QUALITY at all — only
  latency, throughput and ANN-vs-brute-force recall. Without qrels, no retrieval change can be
  called an improvement.
- **FUNCTION** — `knowledgebase.dokimasia` (pure): nDCG@k (graded gain, ideal normalisation),
  recall@k, precision@k (fixed `k`, trec_eval), MRR@k, an `evaluate` that reports per-query
  scores and SKIPS unscoreable queries, and pure BEIR loaders with loud structured errors.
  `scripts/dokimasia_beir.clj` downloads + sha256-verifies, ingests through Anagnosis, fills
  vectors, drives the MCP surface and scores.
- **Baseline** (k=10, exact path): SciFact nDCG@10 0.0180 lexical / 0.5154 semantic / 0.5245
  hybrid; NFCorpus 0.1933 / 0.1741 / 0.1688. The full table is in the AGENTS 2026-10-06
  handoff and `target/bench/dokimasia/report.edn`.

### `89424f1` — Koine F2b: local-file handlers, `kb_resolve`, provenance-preserving merges

- **WHY** — a resolvable, network-free koine seam so the pure resolver is exercisable end
  to end, and the `:koine` provenance survives a merge.
- **FUNCTION** — `cosmos/merge-cosmoi` unions `:koine` PER TOPOS (origins become a set);
  `knowledgebase.store.koine` builds a local-file registry from `KB_KOINE_EDN`;
  `kb_resolve` (27th tool) is report-only by default with `materialize: true` projecting and
  merging the window; the requester is session-level. Details in AGENTS' own F2b section.

### `bbf88fa` — Fix semantic search silently capping hits at 10 on the ANN path

- **WHY** — a silent CORRECTNESS bug the quality work exposed: `search-semantic` passed
  `:limit` where `hnsw/knn` reads `:k`, so every explicit limit collapsed to 10 with ANN on;
  the exact path read `:limit`, hiding it. The full suite had been green throughout.
- **FUNCTION** — translate at the composition layer (`:k` for ANN, `:limit` for exact); a
  regression test on a REAL HNSW graph pins the honoured limit and the default of 10.

### `d7b0fa0` — F2c1: the embedding SPI, pinned identity and negotiation

- **WHY** — D2 requires the model id on the wire to be a PINNED identity, and the measured
  cross-runtime gap means identity must include the RUNTIME, not just the weights.
- **FUNCTION** — `knowledgebase.embedding` (pure): `EmbeddingBackend`, a validated registry,
  capability advertisement, and `pinned-id = <name>@<sha256(canonical string)>` over runtime +
  weights + tokenizer + pooling + normalisation + token budget + dimension + prefixes. The
  token budget is a LOUD error when unpinned; negotiation refuses `:model-not-served` /
  `:model-not-pinned`. The Ollama backend pins from the manifest digest; the MCP handlers
  accept an optional `model`; `kb_stats` advertises `:models`.

### Research notes added (each settles a direction, not code)

- `docs/research/embedding-backends.md` — runtime/model candidates + the EXECUTED experiment
  (one native artifact minimal stack; mxbai int8 p50 6.47 ms vs nomic int8 43.22 ms; 2.00×
  storage/dot at 384 vs 768; the truncation trap; a pure-Clojure tokenizer; offline PASS).
  Recommendations confirmed by the maintainer, subject to the qrels comparison.
- `docs/research/wikipedia-benchmark-sources.md` — the scale verdict: complete enwiki ≈ 76M
  pieces / ~150 GB EDN / ~233 GB float32 vectors, ~70× over the current single-file store
  ceiling (~2 GB ≈ ~1.05M hyle ≈ ~100k articles); a staged benchmark 0/1/1.5/2.
- `docs/research/benchmark-corpus-sources.md` — corpora by purpose, cost arithmetic at
  measured throughput, and the qrels gap Dokimasia now fills.

### Open work (grouped)

- **Retrieval policy.** The lexical leg is conjunctive AND-only: 7 hits across 300 SciFact
  queries (nDCG@10 0.0180) yet it BEATS semantic on short-keyword NFCorpus. Decide whether to
  add BM25 / OR semantics (or a documented keyword mode); hybrid currently degenerates to
  semantic on sentence-length queries. *Still open (v7).* **MEASURED (v8, `21c1076`):** the
  alternatives are OPT-IN and scored (`lexical_policy` = `"and"` | `"or"` | `"bm25"`; `:and`
  keeps its exact arithmetic, `:bm25` needs document lengths), the comparison is
  `docs/research/lexical-policy-measurement.md`, and NO default changed — the decision is the
  maintainer's.
- **Bundled ONNX backend.** In-process, 384-dim, pure-Clojure tokenizer (one native artifact),
  pending the retrieval-quality comparison on qrels before committing to a re-embed.
  **DONE (v7): `4ee50b0`/`bc4042f` built it and `8d13e61` DECIDED `bge-small-en-v1.5` int8
  as the bundled default (mxbai int8 supported). MADE THE DEFAULT 2026-10-16: a plain boot
  resolves the provisioner's conventional cache directory when nothing is set (this is now
  CODE, not only configuration — `KB_EMBED_ONNX=0` opts out); see
  docs/embedding-provisioning.md.**
- **Koine, remainder.** F2c2: the shard-side ranking ORACLE (`{topos, rank/score}`, never
  a vector) and model negotiation over the wire. F2d: the `:query` policy aspect and the
  per-requester query budget (oracle abuse). Then signed manifests / routing (F3).
  **F2c2 DONE (v7, `25c6283`): the pure oracle + cross-shard RRF land in
  `knowledgebase.koine.ranking`, unwired to MCP; F2d (the `:query` aspect / a policy that
  supplies the `:budget` hook) remains open, then F3.**
- **Scale.** A streaming/block store (the single-file ceiling is ~1.05M hyle) and a sharded
  ANN before any full-Wikipedia tier 2; a mid-size ingest run (tier 1, ~100k–300k articles)
  using the Anagnosis pipeline. *Still open (v7).*
- **Koine UAT/stress effort** — **LANDED (v7, `8a99ab3` + `d9aab8a`, scenarios L/M/N/Z)**, and a
  fresh run LANDED (2026-10-18, `8f7dd4c`): K1–K8 against two LOCAL stores, all eight pass
  (`docs/research/koine-uat.md`). The NETWORK handler stays deferred behind the transport-security
  gate (TLS, per-peer auth, rate limiting — `AGENTS.md`'s BOUNDARY).
- **Deferred follow-ups** carried from earlier revisions: legacy sidecar-key normalisation for
  pinned ids (**DONE 2026-10-18, `777922d`**); `kb_resolve`'s read/write taxonomy; parent-directory fsync; the `:ann`
  fill-path persistence question (**CLOSED BY DECISION in v7 — `ensure-ann!` documents that it
  never persists, `mcp.clj`'s `ensure-ann!`**); `target/bench/vecstore-x1` re-key; `cosmos/admit`
  strict path.

---

## Roadmap revision v7 — 2026-10-15 (Koine F2c2, bundled ONNX backend, the Koine rename, cross-cosmos syndesmoi + TRUST, identity P0)

*Inputs: the 2026-10-07 arc (the vector-free shard oracle, the bundled in-process embedding
backend, the `:federation`→`:koine` rename, cross-cosmos syndesmoi and the identity P0 core)
plus the TRUST slice that lands in this commit. Suite after the arc: **597 tests / 2695
assertions / 0 failures, 0 errors** (11 bodies legitimately SKIPPED — see the AGENTS 2026-10-15
handoff); MCP surface **27 tools** (unchanged). Commits: `25c6283`, `4ee50b0`, `bc4042f`,
`8d13e61`, `755053f`, `d0da843`, `f47d2a7`, `094bfb4`, `1cbc6c0`, `2cc91ef`, `d8b999c`,
`770648a`, `b7d88d1`, and the trust slice (this commit). WHY and FUNCTION per item.*

### `25c6283` — Koine F2c2: the vector-free shard-ranking ORACLE + cross-shard RRF

- **WHY** — D1 forbids a vector crossing a cosmos boundary; D3 decided a NEW cross-shard
  fusion because `merge-rank`'s intersection semantics cannot work across disjoint cosmoi.
- **FUNCTION** — `knowledgebase.koine.ranking` (PURE): `RankingShard` (`models`/`rank-shard`),
  pinned-model negotiation reusing `embedding/negotiate`, policy as data with a `:budget` hook
  (`:query-budget-exceeded`), and reciprocal rank fusion (`Σ 1/(k+rank)`, k≈60, topos
  tie-break). NOT wired to MCP (no transport shard; F3 territory).
- **Remainder.** F2d: the `:query` policy aspect / per-requester query budget. Then F3:
  signed manifests + hierarchical routing.

### `4ee50b0` / `bc4042f` / `8d13e61` — the bundled in-process ONNX backend + the model DECISION

- **WHY** — D2 requires an in-process runtime (Ollama optional) and a pinned identity that
  commits to the RUNTIME, not only the weights.
- **FUNCTION** — `knowledgebase.transport.ort` (onnxruntime **1.30.0**, a fourth runtime dep,
  one artifact with its own CPU natives) + `knowledgebase.embedding.wordpiece` (pure BERT
  WordPiece); model-agnostic graph I/O, `:mean`/`:cls` pooling, external-data pairs, loud
  refusals on dir/digest/budget/graph-IO errors. Selected by `KB_EMBED_ONNX_MODEL_DIR`,
  else by the provisioner's conventional cache directory when it exists (the DEFAULT since
  2026-10-16), else absent — `KB_EMBED_ONNX=0` opts out of the default.
- **Decision (`8d13e61`).** `bge-small-en-v1.5` int8 (384 dims, CLS, 512-token ceiling) is
  the recommended bundled default; `mxbai-embed-xsmall-v1` int8 stays supported. Ground truth
  (BEIR qrels, §10): bge-384 int8 0.7117 / 0.3422 nDCG@10 (scifact/nfcorpus) vs mxbai-384
  int8 0.6513 / 0.3227; bge's one regression is CONTEXT (512 vs 4096 tokens). **No code
  default changed** — the model is whatever the env var points at.

### `755053f` / `d0da843` — the Koine rename (`:federation` → `:koine`)

- **WHY** — the layer is the shared tongue of allied cosmoi (the κοινόν), not the league.
- **FUNCTION** — clean cutover, no aliases: `knowledgebase.federation` → `.koine`,
  `.federation.ranking` → `.koine.ranking`, `store.federation` → `store.koine`,
  `KB_FEDERATION_EDN` → `KB_KOINE_EDN`, server-state `:federation` → `:koine`. The cosmos
  side-map key is migrated at LOAD (`cosmos.clj:66-74`, pinned by
  `cosmos_test/normalize-cosmos-migrates-a-legacy-federation-side-map`), and
  `merge-cosmoi` reads both spellings. Dated research records keep their bodies + a naming note.

### `094bfb4` + this commit — cross-cosmos syndesmoi: resolve-then-link and the TRUST axis

- **WHY** — authored links are the two-ended relation that should cross a boundary; the derived
  inverse should not. Cross-boundary authoring is an ACT, so it needs a gate.
- **FUNCTION** — link ends are stored as BARE topoi (a global spelling is refused at the link
  op); existence ≠ payload (a bare end is accepted when the adapter vouches it under
  `:koine-origins`); `kb_link` pre-resolves GLOBAL ends through the served registry and refuses
  loudly with NO edge written; provenance is `{topos #{origin}}`. The TRUST axis
  (`:untrusted` < `:link`, operator-declared, `KB_KOINE_EDN` per-peer `:trust`, orthogonal to
  disclosure) gates `kb_link` BEFORE any resolve, refusing
  `{:insufficient-trust {:peer … :required :link :held …}}`.

### `1cbc6c0` — identity P0 (the pure core)

- **WHY** — nothing is enforceable without a verified actor; the Koine requester is still a
  caller-supplied string defaulting to `:anonymous`.
- **FUNCTION** — `knowledgebase.identity` (PURE, JDK-only): `Prosopon`, a byte-exact canonical
  request encoding, and a JDK Ed25519 possession proof with typed refusals and replay
  protection. **No transport wiring; no caller uses it** — P1 (verified requester replacing
  `:anonymous` on writes) is blocked on the config-shape decision (`identity-model.md` §8).
- **Follow-on.** P1 wiring → P2 grants → the spec's P3 audit / P4 confidentiality / P5 signed
  manifests + oracle budget / P6 remote writes (the last, deliberately: `security-hardening-spec.md`
  §13.2).

### Research docs added (each settles a direction, not code)

- `docs/research/identity-model.md` — the P0 identity design + the landed core, and the P1/P2
  proposal with the acceptance tests it must pass.
- `docs/research/koine-syndesmoi.md` — bare ends + provenance, and the §8 sequencing (local
  slice now; verified identity and signed publications behind signing).
- `docs/research/koine-permission-model.md` — verbs, axes and presets (design discussion); the
  trust axis here is its first landing.
- `docs/research/security-hardening-spec.md` (authn/threat model, phased P0–P6) and
  `web-interface-spec.md` (operator dashboard, design-only) — `2cc91ef`.
- `docs/research/inclusion-design.md` — the deferred inclusion relation + its measurements
  (`d8b999c`).
- `docs/research/embedding-backends.md` §7.1a/§10 — the executed experiment and the qrels
  model comparison (`8f423d3`, `8d13e61`).
- `b7d88d1` — the MCP surface advertises the negotiated model and `:author-limit` is real.

### Open work (grouped)

- **Identity P1 wiring.** The pure core is landed and unused; blocked on the maintainer's
  config-shape decision. Until then the requester stays caller-supplied.
  **LANDED (v8):** P1 (`67476c6`), P2 grants (`5a435a3`) with its fix round (`abc6258`,
  `dc61a0e`), operator-only minting (`d8a5993`) and the DERIVED author (`a702b3a`).
- **F2d**, then **F3** — see the F2c2 item above.
- **Retrieval policy** — the lexical leg is still conjunctive AND-only. **MEASURED (v8,
  `21c1076`):** opt-in `and`/`or`/`bm25`, no default change; see v8.
- **Scale** — a streaming/block store and a sharded ANN; the tier-1 Anagnosis ingest run.
- **Koine UAT/stress effort** — **LANDED (v8):** `8a99ab3` + `d9aab8a` (scenarios L/M/N/Z,
  findings fixed); fresh local-store run LANDED (2026-10-18, `8f7dd4c`, K1–K8 all pass).
- **Host-local registry** — federation on this host now has one
  (`docs/research/local-registry.md`): one user-global file, a per-cosmos key; the network peer
  remains behind the security gate.
- **Deferred follow-ups** — as listed at the end of v6, minus the `:ann` fill-path question
  (CLOSED BY DECISION).

---

## Roadmap revision v8 — 2026-10-16 (the address/relation arc, the derived author, the agent skills, the CLI approved)

*Inputs: one day that closed four long-open questions — the span/transclusion split, the
caller-supplied author, the agent interface, and the CLI design review — and landed the
identity/authority arc, the bundled embedding default and the attributed ask. WHY and FUNCTION
per item; every claim names its commit.*

### The identity/authority arc (morning → evening)

- **`5a435a3`** — P2 grants: the authority model on the local surface (a grant is a piece,
  revoked by SUPERSEDING; ONE gate; the `:not-granted` cause; the delegation chain in the
  `:authority` side map; no new tool).
- **`abc6258`** — the review's CRITICAL escape, fixed: in `KB_ENFILADE=metadata` the served
  `:cosmos` is empty until the first write, so the gate was blind on the session's first write;
  `served-grants` now reads the artifact, authority never travels, the chain rides the WAL row,
  and `:required` is the pasteable grant record.
- **`d8a5993`** — operator-only minting (the measured lockout: an agent with `:write` could fork
  the owner's grant to `[]` with NO in-band recovery) + the signer derives its algorithm from the
  key, so **ed448 signs and verifies**.
- **`dc61a0e`** — the metadata-mode DURABILITY fix: E7 promoted a cosmos rebuilt from the READ
  derivative (empty link indexes, no side maps) over the base EDN, destroying links and grants;
  promotion now sources the DURABLE store, a metadata-originated session refreshes the artifact
  after every write, and a boot that finds it behind heals before serving. The
  "do not admit grants in metadata mode" mitigation is RETIRED.
- **`a702b3a`** — **the author is DERIVED from the verified principal**: an authorless mutating
  write is attributed to the signer; a contradicting claim refuses `:demiourgos-mismatch`
  (naming claim and truth, the `:imported-grant` shape); the dev path unchanged. The
  load-bearing claim that `:key` is NOT digested was FALSE (`:default` digests
  `(:key demiourgos)`), so the verified key-id rides the `:authority` side map and NO recipe was
  touched.

### The address/relation arc — the catalogue collapses to 27

- **`ead9715`** — an address is an EXTENT: `span|<source>|<off>|<len>` (no `<text>`), and a
  relation commits to the extent it asserts (`methexis|<source>|<off>|<len>`, whole piece =
  `methexis|<source>`, so ~10k existing participations are unchanged); validation at MINT; the
  holder is never in the identity.
- **`d7e7b18`** — the catalogue collapses: **`kb_span` RETIRED, 28 → 27 tools**, `kb_transclude`
  the one write verb over an extent or a whole piece; `kb_spans` answers the relation's DERIVED
  inverse; F-C dissolves (one index on the wrong side, not two indexes).
- **`3063863`** — the migration proven on real data: every plan `{:moved 0}`, files
  byte-identical (0 span pieces in production); the curated instrument's 5 spans + 4 spanned
  participations re-created.
- **`7eff5a7`** — the arc's record (`document-content-relations.md` §12), naming **what is still
  not done: R2, R5's second half, and the diagram re-pin (28 → 27)**.

### The embedding default and the retrieval payload (morning)

- **`9aa5ad8`** — the bundled in-process ONNX backend is the DEFAULT (explicit dir > the
  provisioner's conventional cache when it exists > nil; the session default becomes the pinned
  id; `KB_EMBED_ONNX=0` opts out; nothing provisioned + nothing set is byte-identical). **F12
  fixed.** **`fad0a5d`/`f35ba74`** — provisioned outside the tree, the gated tests now run, and
  the BEIR re-run reproduces scifact 0.7118 vs the memo's 0.7117. **`9024054`** — the upgrade
  trap (a silent re-model and re-key on a provisioned deployment) and the process-user cache
  root. **`4ecc457`** — two stderr notices (degrade site + failed explicit intent) with the
  negatives proved; the blanket boot warning REJECTED.
- **`1abdbd2`** — the `kb_ask` crash on a partially covered corpus and the silent QUERY
  truncation (with the backend asymmetry: the bundled leg truncates and reports, the Ollama leg
  halves and refuses `:context-length`). **`65a082d`** — ONE SHAPE PER MODE (the ruling), and
  **`21c1076`** — the lexical policies measured, OPT-IN (`docs/research/lexical-policy-measurement.md`).

### The transport, the skills, the corpus, the CLI

- **`98c6f1d`/`93e0847`/`b6f3c04`/`ce5bc97`/`6dbe80e`** — the protocol-version conformance
  (2025-06-18 claimed; 2024-11-05 and 2025-03-26 deliberately not), the Origin guard over BOTH
  listeners with the ordering pinned, and the stale protocol literals swept.
- **`db15f71`/`7217dde`** — `.omp/skills/kb-mcp/` and `.omp/skills/cosmos/` (PENDING), with
  `test/knowledgebase/skill_surface_test.clj` reading the LIVE catalogue from `tools/list` and
  failing bidirectionally.
- **`954ac90`** — the dogfood corpus is TWO repositories (EpicIntel's documentation ingested:
  73 `:source` records / 2,062,768 B; the store at 7,195 pieces, verifying), with provenance
  that cannot merge the two corpora and F20/F21 recorded.
- **`5f689a4`** — the CLI design APPROVED (its four review answers DECIDED) + the implementation
  plan `docs/research/cosmoscli-plan.md`, whose first step is the §4 extraction. **No code yet.**

### Open work (grouped)

- **The address/relation arc's remainder** — R2 (an address storable wherever a ref may live),
  R5's second half (the render contract), and the diagram re-pin (28 → 27).
- **The parent-relative arrangement recipe** — dispatched; it rewrites statements of
  `arrangement-topos` and removes the root walk (and cap-at-mint with it).
- **The retrieval policy** — the alternatives are measured and opt-in; the DEFAULT is undecided.
- **The CLI** — the plan exists; the extraction is its first step; no code.
- **Carried**: F2d/F3, the scale work (streaming store, sharded ANN), the koine UAT arc
  (landed), `:demiourgos`'s successor work, and the deferred follow-ups from v6/v7.

---

## Roadmap revision v9 — 2026-10-18 (v8's open list re-read; no new direction)

*This revision adds no new arc. Every item is a v8 "Open work" line that the tree has since
settled, and each names the commit or blob that settles it. The day's own work — the corpus
cycles, the install posture, the vector-tier rebuild — is recorded in `docs/handoffs/HANDOFF-LOG.md`
and `docs/DOGFOOD.md`, not restated here.*

- **The CLI — SHIPPED** (`1a204d7`, 2026-10-17). v8 said "no code"; the owner's surface now
  exists as `knowledgebase.transport.cosmoscli` + `bin/cosmos`: one boot per call, every tool
  call through `mcp/handle-line`, `--edn`/`--json` machine I/O, and the 0/1/2/3/4 exit-code
  split. Reference: `docs/cosmoscli.md`, `.omp/skills/cosmos/`; the codebase map is
  `docs/ORIENTATION.md`.
- **The parent-relative arrangement recipe — LANDED** (`e602953`, 2026-10-16): an arrangement's
  address commits to its PARENT plus its own sequence, not to the lineage root
  (`syntagma.clj:49`); v8 listed it as "dispatched".
- **The retrieval policy — the DEFAULT is RULED, not open.** `and` stays the default; `or`/`bm25`
  stay opt-in per call (`5db5c20`), measured in
  `docs/research/lexical-policy-measurement.md`. The ruling text moved with the AGENTS.md split
  (`b5d1d6e`) to `docs/handoffs/HANDOFF-LOG.md:769`.
- **The diagram re-pin (28 → 27) — DONE** (`413f9fe`, 2026-10-16): the committed runtime map
  carries "27 tools" (`docs/diagrams/knowledgebase-architecture.html`).
- **Still open, re-read rather than assumed:** R2 (an address storable wherever a ref may live —
  the LINK path still materializes a `:span` piece for its ends) and R5's second half (the render
  contract), both still recorded as NOT done in the ruling register
  (`docs/handoffs/HANDOFF-LOG.md:797-798`); F2d/F3; the scale work (streaming store, sharded ANN);
  `:demiourgos`'s successor work; the deferred v6/v7 follow-ups.
- **Multi-cosmoi (LATER — door closed until the fleet gate `f69df4fb` opens):** working / genome /
  foreign roles as policies over one mechanism; transfer = propose-never-merge with quarantine cards;
  genome kinds use a provenance-preserving identity recipe (author out of the digest). Design note:
  [`docs/research/multi-cosmoi-architecture.md`](research/multi-cosmoi-architecture.md) (design gate
  `qitem-20261202085434-1d591bdcc699ab5e`). Nothing here activates a fleet.
- **Hypha wire (design gate — internal communication, not shared state):** belief-free message schema
  (re-verifiable references only), pull-first with no broadcast, quorum by verification-signature,
  escalation chain, attention ledger with a human rate cap, habitation-by-lifespan domiciles. Design
  note: [`docs/research/hypha-wire-design.md`](research/hypha-wire-design.md) (design gate
  `qitem-20261202094518-52be2a2f39f9ab2f`). Stage 6 is blocked behind the fleet gate.

---

## Dependency graph

```
P0 ──► P1 ──► P2 ──► P3
              │
              └──► P4 ──► P5 ──► P6
(P5 SPI design can start after P1; implementations need P4's indexes)
```

Each phase ends with: green CI, updated AGENTS.md notes, graphify re-run
(`graphify update .`) to watch `Content`'s god-metrics fall.
