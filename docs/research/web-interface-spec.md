# Web interface — the operator dashboard

> **Naming note:** the cross-cosmos layer referenced here (`knowledgebase.federation`)
> is now called **Koine** (κοινή) — `knowledgebase.koine`; see
> [GLOSSARY](../GLOSSARY.md). This file is a dated record and keeps its original
> wording. Every stale spelling below maps onto the renamed layer: the namespace
> `knowledgebase.federation` → `knowledgebase.koine`, the adapter path
> `store/federation.clj` → `store/koine.clj`, and the cosmos side-map key
> `:federation` → `:koine` (migrated at load, `cosmos.clj:63-69`).

*Design discussion input. No code, no tests, no dependency changes; every claim about
existing behaviour carries a `file:line`. Where something does not exist, it says so
plainly. The parallel **security spec** (`docs/research/security-hardening-spec.md`)
landed while this was being written; it treats the dashboard as a bounded disclosure
surface in its §1.3, §4.8 and §8.8, and this document is the one it defers the
adapter-vs-page question to (§8.8). Nothing here restates its analysis.*

**Citation status (read 2026-10-18, HEAD `8655aba`).** The anchors the citation-rot pass
corrected now name **symbols** (`mcp.clj`'s `call-search-tool`, `ensure-vectors!`,
`call-tool`/`kb_stats`, `guard-share!`; `facade.clj`'s `handle`; `transport/auth.clj`'s
`assert-bind-allowed!`), because a line number here rots by insertion and by refactor —
`docs/research/citation-rot-from-the-graph.md` §10.5 records these as exact at birth and
dead at HEAD, and its §10.8 gap 3 says the remaining in-range anchors were **not**
content-verified. So: an unreviewed `file:line` below is a **historical pointer**, not a
place to look; prefer the symbol where one is named, and re-derive the line before relying
on it. The population that needs this treatment is measured, not guessed: §10.4's mechanical
classes and §10.8's declared gaps.

**Revision note (maintainer clarification, 2026-10-06).** Earlier drafts of this document
assumed the web interface was a *client* surface. It is not. The maintainer's words:
*"the web interface can just be something to monitor the server, not the way clients
interact. More like a dashboard."* Everything below is scoped to that: **an ops/monitoring
dashboard, not a client, not a curation UI, not a write surface.**

---

## 1. Purpose

Make the server's real state visible to the person operating it — including, especially,
the parts that are inconvenient. One motivation, one sentence each:

1. **Answer "is it healthy, and what is it actually doing?" without reading EDN by hand.**
   Today that answer is spread across `kb_stats` (a JSON-RPC round trip), the process
   stdout of the running server, files on disk (`<cosmos>.edn.noema.edn`, the `.wal.edn`
   ledger, the enfilade artifact dir), and environment variables that are only knowable
   at boot. There is no single view.
2. **Make degradation legible.** The framework already refuses to lie in its tool results:
   `:degraded` and `:indexing` (`mcp.clj`'s `call-search-tool`), `:skipped` /
   `:skipped-count` (`mcp.clj`'s `ensure-vectors!`), `:vectors-skipped` and
   `:models` (`mcp.clj`'s `call-tool`, the `kb_stats` branch). An operator dashboard
   should be the surface where those facts are *ambient* rather than something an agent
   has to be asked about.
3. **Make the cost of "knowing" explicit.** Some metrics are O(1) reads out of the server
   state ref; some are O(n) walks over the universe. The dashboard must not turn a
   monitoring poll into a hidden full-universe traversal (§6).

## 2. Non-purpose

| Not this | Why, and where it is decided today |
|---|---|
| **Not the client path.** Agents keep using MCP; scripts keep using the facade. | The MCP surface is 27 tools over JSON-RPC (`docs/MCP.md`); the facade is a pure `handle` over EDN ops (`facade.clj`'s `handle`). Neither is replaced. |
| **Not a write surface.** No admit/link/compose/fork/transclude/ingest, no `kb_persist` button. | Writes go through `knowledgebase.demiourgia` and are validated there (`docs/ARCHITECTURE.md` §3). The dashboard is read-only by construction. |
| **Not a curation/briefing/handover UI.** No search UI, document reader, citation builder, or upload. | Those are agent jobs with existing tools (`kb_search`, `kb_syntagma_render`, `kb_cite`, `kb_lookup`; `docs/MCP.md`). |
| **Not a second exposure surface.** It does not widen the network posture. | It inherits the existing bind/token gate: loopback default, optional static Bearer token, non-loopback bind refused without one (`transport/auth.clj`'s `assert-bind-allowed!`; `transport/http.clj`'s bind check). |
| **Not a data export.** No whole-universe dump, no payload browsing. | `kb_share` exists for export and is guarded (`mcp.clj`'s `guard-share!`); the dashboard shows counts and identity-free metadata, not payloads. |

Because it is read-only, the dashboard needs **no CSRF machinery and no per-actor
identity**, and therefore does **not** depend on the security spec being finished. That is
the good news of the clarification: the dashboard is cheap and blocks nothing. Its only
security-relevant obligation is that it must not *become* a leak (§9) — a much smaller
question than session authn/authz, and one the existing bind/token gate already bounds.

---

## 3. What exists today

An inventory of the observability surface, so the "what is genuinely new" question is
answerable.

| Exists | Where | Notes |
|---|---|---|
| Universe counts + composition | `facade.clj:405-420` (`:cosmos.stats`): `:topos`, `:by-kind`, `:syntagmata`, `:methexeis`, `:link-arcs`, `:authors`, `:author-sample` | Walks all hyle (`c/all-hyle`, `cosmos.clj:51-54`) and `frequencies` them. No payload reads. |
| Version, models, vector coverage, skips, enfilade blocks | `mcp.clj:1413-1441` (`kb_stats` tool wrapper) | Adds `:version`, `:models`, `:vectors-total`, `:vectors-covered`, `:vectors-skipped`, `:enfilade-blocks`. **Also calls `ensure-index!`** (`mcp.clj:669-702`), which on a cold/foreign cosmos builds the whole lexical index. |
| The server-state ref | `mcp.clj:13-27` (docstring) and `mcp.clj:1675-1726` (`build-state`) | Carries `:cosmos`, `:noema`, `:store`, `:federation`, `:zetesis`, `:version`, `:wal`, `:wal-pending`, `:wal-max-ops`, `:enfilade`, `:persist-mode`, `:persist-debounce-ms`, `:embed-interval-ms`, and (transiently) `:dirty-cosmos`. |
| Degraded/indexing flags in results | `mcp.clj`'s `call-search-tool`; `ensure-vectors!` | Only visible if a tool is called. |
| Bounded request handling | `transport/http.clj:35-37` (caps), `:104-110`; `facade.clj:567-569` (caps), `:622-627` | 8 MiB body cap, 16-thread daemon pool, loopback default. |
| Static-token auth | `transport/auth.clj:14-40` | Opt-in; a blank token disables auth entirely (`auth.clj:33-40`). |
| A GET route | `transport/http.clj:145-152` | The SSE stub: writes `": connected\nretry: 3000\n\n"`, flushes, closes. Not a live push channel (roadmap: "SSE server-push" is parked — `docs/ROADMAP.md:676`). |
| A durable-ish audit trail | `store/journal.clj:50-58` (record shape `{:gen :op :args}`) | **No caller, no timestamp** (`docs/research/iso27002-assessment.md:105`). |
| Precedent: self-contained HTML output | `docs/diagrams/README.md:17` ("One self-contained HTML file (no network, no build step, no archify install)"); `docs/report/knowledgebase-overview.html:9` ("Self-contained: inline CSS + inline SVG only. No network deps.") | Both were *authored* artifacts; the report's HTML→PDF step used Node/Puppeteer **outside** the repo (`docs/report/build/render.mjs`), and archify is not vendored (`docs/diagrams/README.md:23-29`). |
| **Absent:** a health/status tool or endpoint | — | `grep -rn -i 'health\|/status\|uptime' src/` returns nothing. |
| **Absent:** any counters (requests, 401s, 413s, errors) | — | The handlers classify and respond; nothing tallies. |
| **Absent:** any HTML generation in `src/` | — | `grep -rn 'hiccup\|<!DOCTYPE\|str "<' src/` returns nothing. Server-rendered HTML is new code (and, if a template library is wanted, a new dependency — see §7). |
| **Absent:** a store-introspection surface | `store.clj:17-20` | The `UniverseStore` protocol is exactly `save!` / `restore`. There is no `path`, no `kind`, no `describe`. |
| **Absent:** persisted history of any metric | — | No samples, no ring buffer, no trend files. |

---

## 4. Recommended shape: one status value, three surfaces

This codebase's dominant pattern is **pure data + adapters, same semantics on every
transport** (`docs/ARCHITECTURE.md` §1, §5). The dashboard should follow it rather than
invent a second convention:

```
        env + server-state ref
                 │
        [ PURE status fn ]        <- the one source of truth, testable, no I/O
                 │
      ┌──────────┼──────────────────────┐
      ▼          ▼                      ▼
  kb_health   GET /health        GET /dashboard
  (MCP tool)  (JSON)             (server-rendered HTML)
  agents      probes/scripts     humans in a browser
```

### 4.1 The pure status function (new)

One namespace (candidate: `knowledgebase.status` — no I/O, so it may live outside the
`store/`|`facade/`|`transport/` prefixes) that takes the environment-derived config and
the deref'd state map and returns **one shaped value**. Nothing about the three surfaces
should compute anything independently; the HTML page renders the same value the JSON
endpoint serialises.

Design constraints for the status value, drawn from what the code already guarantees:

- It must be **pure** and **testable** without a JVM HTTP server or an Ollama instance.
- It must be **honest about what it could not determine** (§9) — each section carries a
  `:status` of `:ok | :unknown | :degraded` plus a `:why`, rather than inventing a zero.
- It must be **cheap by default**; expensive sections are opt-in (§6).
- It must never include the auth token, the Ollama URL credentials, absolute paths, or
  payloads. It reuses `knowledgebase.redact/message` (`mcp.clj:53`, `store.clj`-adjacent
  pure policy; `docs/ARCHITECTURE.md` §5.6) for anything path- or URL-shaped that must be
  shown.

### 4.2 `kb_health` — the MCP tool (new)

An agent reading the same picture an operator reads. This is the surface that makes the
status value testable end-to-end through the existing tool machinery. `kb_stats` stays as
it is; `kb_health` is additive and returns the whole shaped value (with the expensive
sections omitted unless requested by argument).

Note the honest caveat: a *server that failed to boot* cannot answer `kb_health`, because
there is no process. Boot failure must stay loud on stderr (it already is — `build-state`
throws before serving, `mcp.clj:1648`), and §9 covers what the dashboard can and cannot
say about a universe that will not load.

### 4.3 `GET /health` — machine-readable JSON (new)

Uptime probes, scripts, and the optional polling refresh on the page (§7b). Small enough
to poll: it must **not** call `ensure-index!`, must not walk the universe, and must not
touch the embedding backend. If a caller needs the O(n) sections, that is a query
parameter or a second route, not the default probe.

### 4.4 `GET /dashboard` — the HTML page (new)

Server-rendered HTML, no JS build, no new runtime dependency (§7a). It renders the status
value with the existing repo aesthetic (the manager report and the archify artifact are
the precedents: inline CSS, no network fetches — `docs/report/knowledgebase-overview.html:9`,
`docs/diagrams/README.md:17`).

---

## 5. Metric catalogue

Legend for **Reachable today**: `yes` = obtainable from an existing MCP tool or facade op
(and with which call); `state-only` = present in the state ref but exposed by **no** tool;
`on-disk` = only inferable by reading a file the server owns; `absent` = does not exist in
the system at all.

### 5.1 Universe and composition

| Metric | Truth lives at | Reachable today | What it tells the operator |
|---|---|---|---|
| Total pieces (`:topos`) | `facade.clj:405-420` | **yes** — `kb_stats` | Size, and whether the intended universe actually loaded. |
| Composition by `:kind` | `facade.clj:407` (`frequencies`) | **yes** — `kb_stats` | Which layers exist (payload/code/url/syntagma/methexis/span). |
| Link arcs | `facade.clj:409-410` | **yes** — `kb_stats` | Graph density; a collapse to 0 after a write is a red flag. |
| Authors + sample | `facade.clj:411-419` | **yes** — `kb_stats` (`:author-sample`, default 20) | Provenance breadth. Note: author names are content-adjacent — gate-appropriate (§9). |
| Syntagmata / methexeis counts | `facade.clj:408` | **yes** — `kb_stats` | Document and transclusion volume. |
| `:version` (write counter / CAS generation base) | `mcp.clj:1703` | **yes** — `kb_stats` | Monotonic write count; the number `if-match` concurrency trusts. |
| Spans index size | cosmos `:spans` index | **no dedicated count** — derivable from `by-kind` `:span` | Span granularity in use. |

### 5.2 Derived data (the part most likely to be silently wrong)

| Metric | Truth lives at | Reachable today | What it tells the operator |
|---|---|---|---|
| Lexical index state (present? identity-matched? rebuilt?) | `mcp.clj:669-702` (`ensure-index!`), seeded at `mcp.clj:341-352` | **partially** — the *effect* shows as latency; `:rebuilt?` is internal | Whether the first search after boot was warm (sidecar seed) or paid an O(n) rebuild. |
| Vector coverage `covered / total` | `mcp.clj:1433-1434` (tool wrapper over `noema` cache) | **yes** — `kb_stats` | The single most actionable number for semantic search quality. |
| Vectors skipped + reasons | `mcp.clj`'s `ensure-vectors!`, and `call-tool`'s `kb_stats` branch; skip reasons `:embed-failed` / `:context-length` (`docs/ARCHITECTURE.md` §5.7) | **yes** — `kb_stats` count; **per-topos reasons only via `kb_embed`** (`mcp.clj`'s `call-embed-tool`) | Which payloads are permanently unembeddable, and why. |
| ANN membership and shape | `noema.hnsw` graph in `[:noema :ann]` (`mcp.clj:1684`); `member-count` / `dim` (`noema/hnsw.clj:27,29`) | **state-only** | Whether the graph was engaged (state) or is cold (nil), and how many nodes it holds. |
| ANN engaged vs cold-built | `mcp.clj:492-540` (`ensure-ann!`) | **state-only** | The difference between a 37 ms query and a cold rebuild. |
| Sidecar path | `mcp.clj:1681` (`:sidecar-path`), `store/edn.clj:35-37` | **state-only** | Which file holds derived data. |
| **Sidecar size on disk** | not tracked; the file itself | **on-disk** | The production sidecar is **400,368,182 B** for 10,631 vectors (`AGENTS.md:684-686`) — larger than the universe it serves. Nothing reports this. |
| `:zetesis` cache warmth | `mcp.clj:1700-1702` (state key), `mcp.clj:669-702` | **state-only** (indirectly, as search latency) | Whether the next search is 1 ms or 808 ms (`docs/ROADMAP.md:346`). |

### 5.3 Durability and integrity

| Metric | Truth lives at | Reachable today | What it tells the operator |
|---|---|---|---|
| Persist mode | `mcp.clj:1720-1722` (`eager` \| `debounced` \| `manual`) | **state-only** | Whether a write is durable when it returns. |
| Debounce window | `mcp.clj:1723` (default 2000 ms) | **state-only** | How long a `debounced` write can sit unflushed. |
| Dirty queue (pending snapshot) | `mcp.clj:1215`, `:1338`, `:1350` (`:dirty-cosmos`) | **state-only** | The single most useful liveness signal for a `debounced` server: is a flush stuck? |
| Last flush time / success | not recorded — the flusher just drains (`mcp.clj:934-966`) | **absent** | *When* the last durable write happened; **no timestamps exist anywhere** (`iso27002-assessment.md:105`). |
| WAL enabled / pending ops / checkpoint threshold | `mcp.clj:1705-1707` (`:wal`, `:wal-pending`, `:wal-max-ops`) | **state-only** | How many ops are in the ledger before an auto-checkpoint at the threshold (default 1000). |
| Ledger replay at boot (rows replayed, torn tail?) | `mcp.clj:1642-1643`; torn detection `store/journal.clj:61-84` | **state-only**, and only at boot | Whether recovery was clean; a torn tail is a real, reportable event. |
| CAS generation | `store/cas.clj:85` (`generation`); read into `mcp.clj:1648-1657` | **yes, indirectly** — the `:version` in `kb_stats`; native generation only via `store/cas.clj` | Multi-writer safety; a stale writer refuses with `{:conflict …}` (`docs/MCP.md`). |
| Last snapshot time | not recorded | **absent** | Freshness of the durable artifact; only file mtimes could approximate it. |
| Integrity verification outcome | `store.clj:24-42` (`verify-cosmos!`) | **only as boot success/failure** (`mcp.clj:1648`) | That the served bytes live at their own addresses — a "verified at HH:MM boot" line, currently unrecorded. |
| Enfilade serving state | `mcp.clj:1709-1717` (`:enfilade` `:dir` `:block-count` `:pieces` `:mode`) | **partially** — `:enfilade-blocks` only (`mcp.clj:1438-1440`) | Whether beyond-RAM serving is on, and in which mode (`:full` vs `:metadata`). |

### 5.4 Boot state and cost

| Metric | Truth lives at | Reachable today | What it tells the operator |
|---|---|---|---|
| Restore ms / verify ms | measured in the hardening pass: verify median 341 ms, restore median 222 ms, cold pass 444 ms, full `build-state` 1675 ms (`AGENTS.md:484-486`; `iso27002-assessment.md:319`) | **absent** — never measured at runtime | A one-time boot cost that is now sidecar-dominated |
| Full boot wall time | measured **10,897–12,207 ms** on the production corpus because of the 400 MB sidecar (`AGENTS.md:684-686`) | **absent** | The clearest example of "a number exists in a doc but nowhere in the running system". |
| Artifact refresh (idempotent? wrote anything?) | `mcp.clj:1694-1696` (`build-from-cosmos!`) | **absent** | Whether boot rewrote the enfilade artifact or found it current. |
| Metadata-only boot mode | `mcp.clj:1615-1618`, `mcp.clj:543` (`metadata-mode?`) | **state-only** (`[:enfilade :mode] :metadata`) | Explains why reads materialize windows and writes are refused (`docs/ROADMAP.md:390`). |

### 5.5 Surfaces, bounds and configuration

| Metric | Truth lives at | Reachable today | What it tells the operator |
|---|---|---|---|
| Bind host / port | `transport/http.clj:160-176` | **absent** (stdout only: `http.clj:185-189` prints one line at startup) | What is actually listening. |
| Auth enabled? | `transport/auth.clj:33-40` (blank token = disabled) | **absent** | Whether the endpoint is gated. |
| Body cap / pool size | `transport/http.clj:35-36`, `:104-110` | **absent** | The configured limits. |
| Recent 401 / 413 counts | semantics exist (`http.clj:114-117`, `:81-84`) | **absent** — no counters | A 401 spike means a leaked/misconfigured token; a 413 spike means over-long `kb_share`/admit payloads. |
| Uptime / boot moment | — | **absent** | Trivially computable at start; valuable next to the boot costs in §5.4. |
| JVM heap used / max | `Runtime` | **absent** | Highly relevant: a full-mode boot of a multi-GB snapshot is RAM-bound, and the metadata mode exists precisely to avoid that (`docs/ROADMAP.md:390`). |

### 5.6 Registries this server serves

| Metric | Truth lives at | Reachable today | What it tells the operator |
|---|---|---|---|
| Federation registry: configured key-ids + per-key policy | `store/federation.clj:92-99` (`registry-from-env`), config shape `{"<key-id>" {:path … :policy :default\|:allow-all}}` (`docs/MCP.md`); empty registry = every `kb_resolve` refuses `:unknown-key-id` (`AGENTS.md:79`) | **state-only** (`[:federation :registry]`, `mcp.clj:1675`) | Whether federation is on at all, and which remote universes are reachable. |
| Session requester identity | `mcp.clj:1676` (`fed/default-requester`), threaded from `initialize` (`mcp.clj:1518-1521`) | **partial** — surfaces per `kb_resolve` result only | Who the resolver thinks the caller is (`:anonymous` by default). |
| Embedding registry: advertised pinned ids + capabilities | `mcp.clj`'s `call-tool` (`kb_stats` branch; `embedding/advertised`) | **yes** — `kb_stats :models` | Which model is serving, and whether it is *pinned* (`<name>@<sha256>`) or inert (`<name>@unpinned`, `embedding.clj:105-108`). |
| Per-model dimension, runtime, `:weights-sha256` | `noema_client.clj:228-238` (`OllamaBackend/models`) | **yes, inside `:models`** | That a score cannot be compared across models (`docs/MCP.md`, "Pinned model identity"). |
| Token budget / truncation policy | `embedding.clj:111-121` (`token-budget`, throws `:token-budget-not-pinned`); client cap `noema_client.clj:70-76` (`*max-input-chars*` 6000 → halving to 500) | **state-only** — capability ids advertise `:max-tokens` only when the backend sets it; the client cap is a `def` | The measured truncation trap: a long payload is silently short-changed unless the budget is pinned. |
| Embedding backend URL | `noema_client.clj:29-32` (`KB_OLLAMA_URL`, default `http://localhost:11434`) | **absent** (state carries `[:noema :url]`, `mcp.clj:1677-1679`) | Whether the semantic leg can reach anything. **Must be redacted if displayed** (§9). |
| Background embedder cadence + last cycle | `mcp.clj:1726` (`:embed-interval-ms`); last cycle `[:noema :background-last]` (`mcp.clj:994-1007`) | **state-only**, and its own docstring says "server-internal ops record, **never returned by any tool**" (`mcp.clj:1002-1005`) | The dashboard is the natural first consumer of a record that was deliberately kept internal. |
| Embedding fill budget | `mcp.clj:352-357` (`*max-fill-per-call*`, default 250) | **absent** | Why a cold corpus converges over several calls instead of one. |

### 5.7 Reports and artifacts on disk

| Item | Truth lives at | Reachable today | Decision needed |
|---|---|---|---|
| Dokimasia retrieval-quality baseline | `target/bench/dokimasia/report.edn` (gitignored build output; referenced in `AGENTS.md:889,1210`) | **on-disk**, not from a running server | Surfacing it means the dashboard reads a file that may be absent, and couples a live monitor to a benchmark artifact. **Recommendation: do not surface it in v1.** If wanted later, it belongs behind an explicit "artifacts" section that reports `:absent` honestly, never a fabricated score. |
| Enfilade artifact dir (spine/links/blocks) | `mcp.clj:1710` (`se/dir-path path`); cache fingerprint `store/enfilade.clj` (`docs/ARCHITECTURE.md` §5.7) | `:enfilade-blocks` count only | Sizes/mtimes are cheap and useful; the paths get redacted. |
| WAL ledger file | `store/journal.clj:110-113` | `:wal-pending` (ops), not bytes | Byte size would be a useful addition. |

### 5.8 The notable findings, stated plainly

- **The richest status data is already computed and then thrown away.** `build-state`
  knows the persist mode, the WAL settings, the enfilade serving state, the sidecar path,
  the registry, and the boot verification outcome (`mcp.clj:1675-1726`) — and **none of
  these is reachable through any of the 27 tools.** Only `:version`, `:models`,
  `:vectors-*` and `:enfilade-blocks` leak out (`mcp.clj:1429-1440`). `kb_health` is
  mostly *exposure*, not new computation.
- **Some things genuinely do not exist** and must not be faked: last-flush time, last
  snapshot time, boot timings, request counters, heap, uptime, torn-tail events *after*
  boot. All of these are trivially cheap to add as in-memory counters and none requires
  persistence — which is exactly why they should be added in the server state, not
  computed at render time. (Timestamps-in-the-graph — the incident-response timeline — is
  the security spec's work, `iso27002-assessment.md:105,148`, and is **not** this
  dashboard's job.)
- **`kb_stats` is not free.** It calls `ensure-index!` (`mcp.clj:1413` → `669-702`), which
  builds the entire lexical index when the cache is cold. On the production corpus a
  `kb_stats` call was measured at **867.56 ms** (`docs/report/build/captures.md:22`), and
  on the 11,359-hyle universe the first search after a cold boot was 808 ms
  (`docs/ROADMAP.md:346`). A dashboard polling `kb_stats` every few seconds on a cold
  cache is a self-inflicted O(n) storm. **`/health` must not reuse `kb_stats`'s code path.**

---

## 6. The cost of knowing — cheap counters vs O(n) walks

This is the design's load-bearing distinction. Every metric in §5 falls into one band;
the status function should label its bands rather than pretend they are equal.

| Band | Cost | Examples | Default in `/health`? |
|---|---|---|---|
| **O(1) state reads** | Deref a map, count a map's keys, read an env-derived field | persist mode, dirty queue presence, WAL pending/max, version, models, vector covered/skipped **counts**, sidecar path, enfilade blocks, bind/port/auth-enabled, uptime, heap, counters | **yes** |
| **O(ann)** | Walk the ANN node map | ANN member count, dim, max level (`noema/hnsw.clj:27-31`) | **yes** (10k nodes is a cheap walk, but it is not O(1)) |
| **O(hyle)** | Walk every piece | `:topos`, `:by-kind`, `:link-arcs`, `:authors` (`facade.clj:405-420`) | **opt-in** (`?full=1`), because the operator should choose to pay it |
| **O(hyle) + latency** | Builds the lexical index | `kb_stats` via `ensure-index!`; anything that calls `search` | **never** on a poll |
| **I/O + latency** | Network / disk | Embedding backend health, sidecar/ledger file sizes, artifact mtimes | **opt-in**, with a short result cache |

Consequence: the "universe inventory" block (§5.1) is a *snapshot* section that the
operator requests, not something the page refreshes every 5 s. The fast section (§5.2-5.6,
O(1)/O(ann)) is what a poll can carry.

---

## 7. Form options, re-argued for a dashboard

The client-form debate (SPA vs hypermedia) mostly dissolves: a dashboard has no complex
interaction model, no optimistic writes, and no auth-per-user. What remains is how the
page is produced and how (or whether) it refreshes.

| Option | What it is | Cost | Verdict |
|---|---|---|---|
| **(a) Server-rendered HTML in Clojure** | `GET /dashboard` builds a string of HTML from the status value | **No new dependency** if HTML is plain string building; **one dependency** (e.g. hiccup) if templating is wanted. No JS build, no asset pipeline. Matches the repo's "Clojure CLI only" build (`AGENTS.md`; `deps.edn` has three functional runtime deps: cheshire `deps.edn:4`, sqlite-jdbc `deps.edn:15`, jsoup `deps.edn:21`). | **Recommended — this is probably the whole answer.** |
| **(b) (a) + refresh** | Same page, plus either `<meta http-equiv="refresh" content="5">` or ~15 lines of inline JS polling `/health` and swapping text | Zero dependencies (inline `<script>`, no external fetch, no build). Polling is a fetch against the same origin; **no CORS needed**. | **Recommended for stage 2**; meta-refresh is the honest minimum. |
| **(c) Vendored static JS charting file** | Ship a charting library (or write a tiny inline sparkline) to draw trends | A vendored `.js` is not a Clojure dependency, but it *is* a new artifact to review, hash, and update — and the repo's precedent for "vendor nothing" is explicit (`docs/diagrams/README.md:23-29`). | **Defer.** A table of numbers is honest; a pretty chart is not worth a vendored blob for a five-person ops page. |
| **(d) No web UI at all** | `kb_health` MCP tool + a `clojure -M` CLI that prints the same status value | Zero new server surface. | **Not sufficient as the endpoint.** A dashboard's whole value is glanceability during an incident; requiring an MCP client to read it defeats that. But (d) is a **required sibling**: the same pure status function should be printable from a script, for exactly the "server is up but I'm on a laptop in a terminal" case. |

### Recommended staged path

| Stage | Deliverable | Requires |
|---|---|---|
| **1** | Pure status fn + `kb_health` + `GET /health` (JSON, cheap sections only) + minimal `GET /dashboard` HTML | New route in `transport/http.clj`, new pure namespace. No new dependency. No security work. |
| **2** | Opt-in `O(hyle)` section (`?full=1`) + a refresh (meta-refresh or polling `/health`) + in-memory counters (401/413/flush/boot timings) | Same, plus the counters wired into `build-state`/the handler. |
| **3** | Trends (ring buffer, §8) + optional sparkline | A deliberate decision to keep history; still no dependency if drawn inline. |
| **never** | Any write control, any payload browsing, any per-user view | — |

---

## 8. Trends vs snapshots

A dashboard wants history — coverage climbing, boot drifting, writes backing up — but the
server has none (`grep` finds no samples; nothing persisted). Three options:

| Option | What | Cost / consequence |
|---|---|---|
| **Stateless snapshot** | Show only the current value | Zero cost, zero persistence, and it cannot answer "is this getting worse?" |
| **In-memory ring buffer** | Fixed-size ring of `{at, cheap-metrics}` samples inside the server state; the status fn reads it | No dependency, no persistence — **and it disappears on restart**, which for a boot-cost trend is a real limitation (the most interesting boot number is the one just before the restart). Needs a decision on sampling (a timer vs on-request). |
| **Read the derived artifacts** | Infer history from sidecar/spine/ledger mtimes and sizes | Cheap and persistent, but coarse: filesystem timestamps, not measurements, and they cannot see the dirty queue at all. |

**Recommendation:** a small ring buffer (say 240 samples, capped) sampled on request, not
on a timer — so a server nobody looks at does no work — with the honest label "history
since boot". It answers the questions a five-person team actually asks during an incident
("is coverage moving?", "did boot get slower?") without inventing a persistence layer the
repo does not have and does not want. Pair it with the artifact mtimes (a stage-3
addition) for the one thing the ring buffer cannot do: compare *across* restarts.

---

## 9. Honest limits of the monitor itself

The framework's honesty principle (`docs/WHY.md` §4, "No magic about meaning"; the
`:degraded`/`:indexing` discipline throughout `mcp.clj`) applies double to the monitor. A
monitoring surface that shows a confident zero where it means "I don't know" is worse than
no monitor.

| Hazard | Rule |
|---|---|
| **Secrets in the page** | Never render `KB_AUTH_TOKEN`, an `Authorization` header, or a URL carrying credentials. The Ollama base URL (`noema_client.clj:29-32`) is operator-facing but should still pass through `redact` before display. |
| **Paths and URLs** | Pass every path/URL through the existing redaction policy (`knowledgebase.redact/message`; `docs/ARCHITECTURE.md` §5.6) rather than inventing a second one. |
| **"0 topos" is ambiguous** | A missing cosmos file silently restores an **empty cosmos** (`store/edn.clj:22-25`: `(if (.exists (io/file path)) … c/empty-cosmos)`). The dashboard must distinguish "empty universe" from "path is wrong" — which means it must report **which store/path it bound to** (new: `UniverseStore` has no `path`, `store.clj:17-20`) and whether the file existed at boot. Otherwise a typo'd `KB_COSMOS` renders as a healthy, empty world. |
| **A universe that will not load** | Today this is a **hard boot refusal** (`verify-cosmos!` throws before serving, `mcp.clj:1648`), so there is no process to serve a dashboard. The honest options are (i) accept that and keep the failure on stderr — the server's own refusal is already loud — or (ii) surface a boot-failure artifact some other way. **Recommendation: (i) for v1**, stated in the docstring so nobody expects the dashboard to explain a server that is not running. |
| **Degrade honestly when a section is unknown** | Each section returns `:status :ok \| :unknown \| :degraded` + `:why`. Examples: metadata-only boot (`mcp.clj:543`) → the "in-RAM universe" section says `:unknown (metadata-only boot)`; no `KB_OLLAMA_URL` reachable → the embedding section says `:unknown`, not `covered 0`; a `manual` persist mode → the durability section says "nothing is durable until `kb_persist`", which is the truth, not a warning-free green. |
| **Do not disguise an O(n) rebuild as a probe** | §5.8: never route `/health` through `ensure-index!`. |
| **Same gate as everything else** | The page sits behind the same bind/token check (`transport/auth.clj:14-40`); a blank token disables auth for *every* route on that adapter, so "loopback-only dashboard even when a token is set" is **not** expressible today without new per-route code (§11, open question). |

Security-spec cross-reference (small and bounded). The security spec reached the same
shape independently: its §1.3 defines the dashboard as a read-only monitoring view that
**does not require per-actor identity, sessions, CSRF tokens or a role model**, and lists
the same four non-negotiable constraints — reuse the existing gate
(`transport/auth.clj:27-58`, `transport/http.clj:105-121`), reuse the existing redaction
policy (`redact.clj:51`), never render a secret or token (the startup banner is the
precedent: `auth: enabled|disabled`, never the token, `transport/http.clj:185-188`), and
degrade honestly. This document's §9 implements that constraint set; its §8.8 defers the
"new adapter under `transport/` or a static page served by the existing one" question to
this document, and §10 answers it (extend `transport.http`). Two further points from that
spec that this document adopts as governing rules: the dashboard is a *consequence, not
the driver* of the security work, and it **must not quietly become a write path** — an
"ack"/"retry fill" button would change the security class of the whole artifact and needs
its own design pass.

---

## 10. Transport placement

**Extend `knowledgebase.transport.http`.** It already carries everything a dashboard needs
and everything that must constrain it:

- the auth adapter and the per-request 401 check (`http.clj:113-118`, `transport/auth.clj`);
- the hard body cap (`http.clj:35`) — irrelevant for a GET, but the same server, same pool;
- the bounded daemon pool (`http.clj:36`, `:104-110`) — so a slow client cannot starve
  `/mcp` handlers;
- `assert-bind-allowed!` at startup (`http.clj:108`) — the non-loopback-without-token
  refusal keeps applying.

Concretely this means **a third route next to `/mcp`**: today `serve-mcp!` creates exactly
one context (`http.clj:111`) with one handler that switches on method (`http.clj:125-152`)
and on nothing else. The change is either (i) a method/path switch inside that handler
(`GET /health`, `GET /dashboard`, else the existing behaviour), or (ii) a second
`createContext` for the dashboard path with its own handler that calls the same
`auth/authorized?` check first. **Recommendation: (ii)** — it keeps the MCP handler
untouched and makes the dashboard's own gate explicit in one place, at the cost of one
duplicated auth check (which must not be forgotten; a test should pin that the dashboard
401s exactly when `/mcp` does).

Same-origin consequences: the page and `/health` are on the same host and port, so
**no CORS headers are needed** and a polling `fetch` is same-origin. There is no cookie, no
session, and therefore no CSRF surface (§2). TLS stays out of scope exactly as it is today:
the adapter has none and says so (`SECURITY.md`, "no TLS (the token travels in clear
text)"); a deployment wanting TLS terminates it in a reverse proxy. That is unchanged by
this feature and is not this document's to fix.

---

## 11. First useful slice

**One pure status function + `GET /health` JSON + a minimal `GET /dashboard` page, all
read-only, no new dependency, no security prerequisite.**

| Piece | Scope |
|---|---|
| `knowledgebase.status` (pure) | Assemble the O(1) + O(ann) bands of §6 from an explicit config map + the state map. Every section carries `:status`/`:why`. Unit-testable without a server. |
| `kb_health` (MCP tool) | Returns the same value as `structuredContent`; makes it reachable to agents and testable through the existing tool path. Additive; `kb_stats` untouched. |
| `GET /health` | JSON of the same value; never calls `ensure-index!`; never walks hyle. |
| `GET /dashboard` | Renders that value as one self-contained HTML page (inline CSS, no external assets, no build step — the `docs/report/` + `docs/diagrams/` precedents). |
| In-memory counters (tiny) | Boot moment, boot wall time, uptime, last-flush attempts, 401/413 counts — a handful of `swap!`s into the state ref. Cheap, and they make the page worth opening. |

Explicitly **out** of the first slice: the O(hyle) inventory section (opt-in later), the
ring buffer, trends, sparklines, artifact sizes, the Dokimasia report, TLS, any auth
change.

This slice is genuinely useful on its own — an operator can finally see, without an MCP
client, whether the server is in `metadata` mode, whether the dirty queue is backed up,
how much vector coverage a `debounced`/`manual` deployment actually has, and which pinned
model is serving — and it does not require the security spec to land first.

---

## 12. Open questions for the maintainer

1. **Is `kb_health` + a CLI print enough, or is the HTML page wanted for humans?** The
   staging above assumes the page, because glanceability under time pressure is the stated
   motivation; but (d) alone is the cheapest possible answer and should be considered
   seriously.
2. **Does it need history/trends at all?** If the team's incidents are short and the
   answers are all "current state", the ring buffer (§8) is unnecessary complexity.
3. **Must it work when the universe will not load?** Today that is a boot refusal with no
   process to serve it (`mcp.clj:1648`). Accepting "no dashboard on a dead server" is the
   cheap answer; a boot-failure artifact elsewhere is the expensive one.
4. **Should the page be loopback-only even when `KB_AUTH_TOKEN` is configured?** Not
   expressible today (the token is global to the adapter; `auth.clj:33-40`), and it would
   need new per-route code. Is that code wanted, or is "same gate as `/mcp`" the right
   rule?
5. **Who reads it?** One operator on the same host (then loopback + no token is fine), or a
   small team over a network (then the existing token, and eventually TLS, matter).
6. **Should the O(hyle) inventory and the redacted store path be on the page under a
   `?full=1` flag, or kept out of the web surface entirely and left to `kb_health`?** The
   store path is the one genuinely sensitive-ish item (§9).

---

## 13. What I could not ground in the code

- **The boot wall-clock (~10.9–12.2 s) and the verify/restore costs are documented
  measurements, not runtime numbers.** They exist in `AGENTS.md:484-486,684-686` and
  `iso27002-assessment.md:319,377`, for the production corpus on one machine. Nothing in
  `src/` measures or stores them, so a dashboard cannot show them today. `[INFERENCE]` that
  the intended use is a one-time boot log line.
- **Whether the production deploy actually uses `KB_CAS`/`KB_WAL`/`KB_ENFILADE`** — the
  code paths are opt-in env gates (`mcp.clj:1605-1619`); no config file in the repo pins
  them, so the "interesting" states (WAL pending, CAS generation) may be `absent` in the
  deployment the team runs. The dashboard should render them as `:unknown/off` rather than
  as zeros.
- **"Recent 401/413 counts"**: the code has no counters, and I could not infer whether the
  operator wants them (they require a tiny amount of new state). Listed as new work.
- **Whether a vendored JS file would be acceptable at all**: `docs/diagrams/README.md:23-29`
  documents a strong "vendor nothing, no build step" stance for the diagram, but that is a
  precedent, not a rule, and the maintainer may read it differently for a runtime page.
- **The security spec's full analysis** was not read end-to-end — it landed mid-write in a
  parallel session, and only its dashboard-relevant sections (§1.2-1.3, §4.8, §8.8, and
  the phasing in §9) were consulted to keep this document consistent with it. This
  document deliberately requires nothing from that spec's authentication, authorization or
  audit programme.
- **`.gitignore`'d `target/` artifacts** (the Dokimasia report, the production sidecar's
  exact current size) are build outputs I did not re-measure; the 400,368,182 B figure is
  the recorded one from `AGENTS.md:684-686`.
