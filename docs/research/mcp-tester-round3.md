# MCP tester report & suggestions — round 3 (post "Tier 2" update)

**Tester:** independent re-exercise of the KnowledgeBase MCP servers.
**Rule followed:** no existing code modified. Servers were started by the tester on
SCRATCH copies of `target/bench/cosmos-1.edn` (`test-cosmos*.edn` under `/tmp/kilo`),
so the benchmark corpus is untouched. All items below are behavioral observations
and proposals for the developer agents — not code changes.

## Implementer commits verified this round
- `138285e` durable writes + `kb_transclude` + index cache + caps
- `00762b5` incremental embedding (C10) + word-boundary mention linking
- `2d41817` `KB_PERSIST_MODE` debounced background persistence (C9)
- `b499039` headers-only `kb_page` crawl + retrieval-strategy guidance

## 1. Regression: what changed since round 2

| Item | Round 2 | Round 3 | |
|---|---|---|---|
| Tool count | 17 | **19** (+`kb_transclude`, +`kb_embed`) | |
| `kb_by_author` | 200-cap, server-only, unpageable | **limit/offset exposed, returns `{topoi,total,offset}`, pageable** | **S1 fixed** |
| `kb_page` | full pieces always | **`include_payloads=false` → headers-only, ~8× smaller** (16.8→2.1 KB) | **C4 refinement** |
| `kb_share` no root | inlined whole universe (10 MB) | **blocked unless `all:true` or `root`** | **C4 residual fixed** |
| Semantic first call | embedded whole corpus / blocked | **bounded 250/call, `:indexing` flag, returns partial results** | **C10 fixed** |
| `kb_embed` warmup | none | **present; reports filled/covered/remaining, resumes from sidecar** | **S4 fixed** |
| `kb_transclude` (methexis authoring) | missing | **present & works; resolve returns source** | **S6 fixed** |
| Writes durability | persisted (eager) | **+ `KB_PERSIST_MODE` eager/debounced/manual + `defer` flag** | **C9 mitigated** |
| Result encoding | pr-str EDN in JSON text | same | C3 **still open** |
| Write surface | monotonic | same | S7 **open** (no unlink/retract) |
| Concurrency | atom swap, no etag | same | S8 **open** |
| Semantic vs hybrid | semantic hard-errors if no embedder | same (hybrid still degrades, semantic still errors) | S9 **open** |

49–53 ops exercised per run; all "errors" are expected/by-design
(topos-mismatch, missing-hyle, bad-ref, unknown-method, share-guard).

## 2. General-user scenarios (all now pass)
- **Student research dossier** — search sources, admit 3 notes, link notes→source,
  compose "Hypertext Essay Brief", render, fork alternative thesis, list ekdosis
  alternatives. Works.
- **Traveler personal wiki** — search "San Marino", admit trip note, link to
  reference article, render reference. Works.
- **Zettelkasten glossary / transclusion** — **now a first-class authoring action**:
  `kb_transclude` a source creates a methexis; `kb_methexis_resolve` returns the
  source content (true "same content knowably in many places"). Two syntagmata can
  share one canonical piece. Gap from round 2 is CLOSED.
- **PM decision journal** — admit decision, fork alternative, list undecided
  alternatives. Works.
- **Casual browse own notes** — `kb_by_author` with `limit` returns a bounded,
  pageable window with a `total`. Works.

## 3. New / remaining criticalities
- **BUG (robustness) — null/missing `topos` crashes read tools.** `kb_hyle_get` and
  `kb_methexis_resolve` (and likely other read tools) with `topos: null`/omitted
  throw an unhandled `ClassCastException: String cannot be cast to Keyword` instead
  of a clean error. The client receives a Java exception string, not a structured
  `:status :error`. A malformed tool call from an agent should never leak a stack
  trace. **Repro:** `kb_methexis_resolve` with `{"topos": null}`.
- **C3/S5 — results still Clojure `pr-str` inside JSON `text`.** No `structuredContent`.
  Agents must parse EDN-in-JSON. (Lower priority now that the surface is richer, but
  still the top interoperability debt.)
- **S7 — write surface is monotonic** (no `kb_unlink` / `kb_retract` / `kb_amend`).
  Agents cannot correct or withdraw content.
- **S8 — no optimistic concurrency.** Writes swap the atom with no version/etag; two
  concurrent agents risk a lost update. A `defer`/`persist` split helps throughput
  but not consistency.
- **S9 — `semantic` mode still hard-errors when embeddings are unreachable**, while
  `hybrid` degrades to lexical. Consider making `semantic` also degrade (flagged).
- **C4 residual — `kb_share {"all":true}` still inlines the whole universe** (~10 MB).
  The guard stops *accidental* dumps; an explicit one is still a giant blob. Prefer
  streaming to a store path / returning a handle.

## 4. Suggestions for the developer agents (prioritized)
**P0**
- **B1 (new bug):** add a nil-guard for `topos`/required string args in the read
  dispatch (and facade ops). On missing/null, return `{:status :error :cause
  :missing-topos}` — never let a `ClassCastException` escape to the client.
- **B2 (C3/S5):** emit JSON (or MCP `structuredContent`) from tool results instead of
  `pr-str`. Highest-leverage interop fix; everything else is usable but this makes
  the whole surface agent-friendly.

**P1**
- **S7:** add `kb_unlink` / `kb_retract` (and/or `kb_amend`) for corrections.
- **S8:** add an `expected-version`/`etag` to write tools; reject with a conflict when
  the cosmos changed underneath (concurrent-agent safety).
- **S9:** let `kb_search` `semantic` degrade to lexical (flagged) like `hybrid`.

**P2**
- **S4 residual:** `kb_embed` is great; also surface a one-shot "warm everything"
  path and reflect coverage in `kb_stats` (e.g., `:vectors-covered`).
- **C4 residual:** `kb_share {"all":true}` → stream to a store path or return a URI.
- **S10:** enrich `kb_stats` (link-arcs per author, top-connected nodes).
- **Doc:** the `kb_page` "10x cheaper" claim measured ~8× here — fine, just note the
  real number; also document that `kb_search` is far costlier than exact link
  following (already in descriptions — good).

## 5. Environment notes
- Started 3 servers (all on scratch copies): **7979** eager (main), **7981**
  debounced (verified auto-flush), **7982** cold (verified `:indexing`). The
  benchmark `target/bench/cosmos-1.edn` was **not modified**. Ollama was reachable
  at the default `localhost:11434`, so semantic retrieval is live.
- Scaffold servers on 7981/7982 were stopped after testing; 7979 remains up on the
  scratch copy if you want to poke at it.
