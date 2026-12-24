# External MCP agent audit — 2026-08-25

*A fresh third-party agent was pointed at the live streamable-HTTP MCP server
(`:7979`, serving `target/bench/cosmos-1.edn`) with no briefing. Raw
machine-readable results: [mcp-audit-2026-08.json](mcp-audit-2026-08.json).
36 tool calls incl. a full authoring use case (admit → link → compose → fork
→ verify → share) and adversarial validation. Verdict: read/write/transclusion
core solid; deployment gaps ranked below.*

## What the audit confirmed works

- Write surface behaves correctly end-to-end: admit, bidirectional link,
  compose, fork all <1 s; backlinks, provenance index, render, and search
  reflected every write immediately.
- Validation is honest: content collision → `:collision`; dangling link →
  `:missing-hyle`; bad ref in compose → `:bad-ref`; unknown method → JSON-RPC
  -32601; wrong protocol version → parse error.

## Criticalities (verified against code where claimed)

| # | Finding | Status on verification |
|---|---|---|
| C1 | **Agent writes are ephemeral** — write tools swap the in-memory atom; nothing ever calls `save!`. Restart loses everything; no flush tool. | CONFIRMED (`mcp.clj` has no cosmos persistence; sidecar covers vectors only) |
| C2 | Semantic/hybrid unavailable over HTTP (no embedder wired); hybrid degrades flagged but buried in pr-str text. | PARTIALLY deployment artifact — stdio `-main` wires KB_OLLAMA_URL/sidecar properly; the real gap is that `transport.http/serve-mcp!` takes a bare state ref and has no equivalent all-wiring entrypoint |
| C3 | Tool results are Clojure `pr-str` blobs inside JSON strings; MCP `structuredContent` unused. | CONFIRMED |
| C4 | Unbounded response sizes: `kb_by_author`, links lists, root-less `kb_share` (11 MB inline), `kb_page` without sane caps. | CONFIRMED |
| C5 | Lexical index rebuilt per call (~0.47 s @ 7k hyle, O(n)). | KNOWN — same conclusion as our benchmark; prerequisite of the retrieval-balance thread |
| C6 | `admit-hyle` accepts an explicit topos without verifying it equals the piece's derived digest. | CONFIRMED (`demiourgia.clj` admit-hyle) |
| C7 | No optimistic-concurrency guard; no retract/unlink/amend surface. | CONFIRMED as described; NOTE: full retraction conflicts with the never-overwrite Xanadu ethos — corrections belong in ekdoseis; `kb_unlink` is the safe subset worth designing first |
| C8 | No stats/count tool; discovering corpus size costs a 7 MB crawl. | CONFIRMED |

## Suggested tool changes from the audit (adopted into ROADMAP)

Modifications: pagination/limits + server-side caps (C4); kb_search default
limit + top-level degraded flag via structured content (C2/C3); kb_admit
topos==digest validation (C6); structuredContent everywhere (C3).

New tools: kb_persist/kb_commit (+ optional checkpoint URI) (C1); kb_stats
(C8); kb_unlink then maybe kb_retract/kb_amend (C7); kb_share returns a
handle instead of inline EDN when root omitted (C4); HTTP entrypoint wiring
KB_OLLAMA_URL/KB_EMBED_MODEL/sidecar (C2).
