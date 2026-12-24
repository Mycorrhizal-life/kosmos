# llmwiki fitness — can KnowledgeBase host an agent's knowledge base?

*Date: 2026-08-25 · harness: `scripts/llmwiki_fitness.clj` · companion to
[mcp-benchmarks.md](mcp-benchmarks.md) which measures raw speed; this one measures
fitness for purpose.*

## Verdict up front

**As an agent-hosted knowledge base: yes.** The three ranked gaps of the first round
have all closed: agents can now WRITE through MCP (demiourgia), SEARCH lexically
(zetesis), and crawl full universes in linear time (sorted-map pagination). The fourth
gap — semantic ranking — has also closed: embeddings land as derived data outside the
piece digests (`knowledgebase.noema`, Ollama adapter), fused into search without
touching core code.

## The six scenarios

Each is an executable scenario in `scripts/llmwiki_fitness.clj`, run against the EDN
file backend and the live streamable-HTTP MCP transport over the Wikipedia corpus
(see mcp-benchmarks.md for corpus construction).

### S1 · Authoring (PASS)

An agent session writing 100 notes with a durability barrier after each write — the
worst case for the EDN backend, since every save rewrites the full snapshot:

> 100 admit + save! cycles in ~110 ms → **1.1 ms per durable write**

Even full-snapshot persistence keeps agent note-taking interactive. With Apothiki/SQL
backends the per-write cost stops growing with universe size entirely.

### S2 · Multi-hop navigation (PASS)

The canonical agent traversal turn — fetch a piece, follow its out-links, fetch again,
3 hops deep:

> **~10 ms per traversal turn** end-to-end over HTTP (~3.4 ms/hop including two tool
> calls each hop)

An agent can walk the syndesmos graph conversationally without ever noticing latency.

### S3 · Concurrent readers under hot-swap (PASS)

Eight parallel agent sessions issuing page reads while the served cosmos is atomically
swapped to a larger universe mid-flight:

> **0 errors across 400 operations**, ~3 400 ops/s aggregate

This is the payoff of "a cosmos is an immutable value": readers never observe torn or
partial universes, because no such thing exists. Multi-agent hosting needs no locks.

### S4 · Freshness (PASS)

Write a note → `save!` → swap the live ref → next read must see it:

> **visible on first read after ~120 ms** end-to-end including snapshot persist

No staleness window beyond the write path itself; agents see their own writes
immediately after the store barrier.

### S5 · Scale ceiling (PASS, with numbers)

A ~23k-hyle universe (64 replicas of the corpus + notes):

| Metric | Value |
|---|---|
| Universe size | 22 772 hyle |
| EDN snapshot | 31 MB |
| Full restore from disk | ~570 ms |
| Heap in use (post-GC, whole JVM incl. server) | **~51 MB** |

Memory footprint is ~2.4 KB of heap per hyle including links/indexes — a laptop hosts a
million-piece universe comfortably if a backend better than whole-file EDN handles
persistence. Deep-link reads stay flat at this scale (see mcp-benchmarks.md).

### S6 · Integrity under churn (PASS)

After mixed admit/link/methexis churn: demiourgos index agrees exactly with a full scan
(2 776 = 2 776), every forward link has its backlink counterpart, every methexis piece's
address equals the identity-transparent digest of its source. Indexes never drift from
the truth because they're maintained inside the same immutable update, not beside it.

## Scorecard against llmwiki requirements

| Requirement | Status | Evidence |
|---|---|---|
| Stable deep links agents can cite | ✅ | content-addressed topoi; S2/S4 |
| Two-way link visibility | ✅ | O(1) backlinks; S6 symmetry check |
| Provenance ("who wrote this") | ✅ | indexed demiourgos; S6 consistency |
| Versioned knowledge, nothing overwritten | ✅ | ekdoseis; xanaduness tests |
| Shared content without copying | ✅ | methexis; identity-transparent; S6 |
| Concurrent multi-agent reads | ✅ | S3, zero errors under swaps |
| Freshness after updates | ✅ | S4, first-read visibility |
| Interactive authoring cost | ✅ | S1, ~1.1 ms/durable write |
| **Agent-writable MCP surface** | ✅ closed (was W1) | `kb_admit`/`kb_link`/`kb_compose`/`kb_fork`/`kb_share` via `knowledgebase.demiourgia`; validated pure ops + atom swap |
| **Retrieval beyond exact addressing** | ✅ closed (was W2) | `kb_search`: lexical tf-idf over all hyle via `knowledgebase.zetesis`, index rebuilt per call |
| **Linear full-universe crawl** | ✅ closed (was W3) | `cosmos/hyle` is now a `sorted-map`; `hyle-page` resumes via O(log n) `subseq`; `normalize-cosmos` re-sorts on every store restore |
| **Semantic / embedding ranking** | ✅ closed (was W4) | `kb_search mode=semantic|hybrid` + `kb_similar` via `knowledgebase.noema`; Ollama adapter; vector sidecar |

## The gaps, ranked — round two: all three closed

**W1 — MCP write tools: CLOSED.** `knowledgebase.demiourgia` holds the pure, validated
write surface (`hyle.admit`, `links.link`, `syntagma.compose`, `ekdosis.fork`,
`cosmos.export`); five MCP tools (`kb_admit`, `kb_link`, `kb_compose`, `kb_fork`,
`kb_share`) route through it over an atom-held cosmos. Bad digests, dangling links and
content-address collisions come back as errors, never silent overwrites. The MCP surface
is now 15 tools: 8 read + kb_search + kb_similar + 5 write.

**W2 — Retrieval beyond exact addressing: CLOSED (lexically).** `knowledgebase.zetesis`
tokenizes every piece's payload into an inverted index; facade op `:hyle.search` and MCP
tool `kb_search` answer multi-term AND queries with tf-idf ranking and text snippets.
The index is rebuilt per call — a documented choice that keeps zetesis pure and stateless;
at benchmark scales it costs single-digit milliseconds.

**W3 — Pagination resume: CLOSED.** `cosmos/:hyle` is now a `sorted-map`, so
`hyle-page` resumes after a known topos with an O(log n) `subseq` seek instead of an
O(n) `drop-while` scan; `normalize-cosmos` restores sortedness after every disk-store
restore (EDN round-trips lose it). Full-universe crawls measured linear across tiers —
see [mcp-benchmarks.md](mcp-benchmarks.md), post-W3 section.

**W4 — Semantic / embedding ranking: CLOSED.** `knowledgebase.noema` provides pure,
transport-free vectors: cosine similarity, merge-rank fusion of lexical tf-idf and
semantic scores, neighbor queries. `facade :hyle.search` grew `mode=lexical|semantic|hybrid`
and a new `:hyle.similar` op; MCP exposes them as `kb_search(mode)` and `kb_similar`
(surface now 15 tools). Embeddings come from `transport.noema-client` against Ollama
(`KB_OLLAMA_URL`, `KB_EMBED_MODEL`) and persist in a sidecar file beside the cosmos EDN
(`<cosmos.edn>.noema.edn`), keyed by model id — derived data strictly OUTSIDE piece
digests, so structure vs retrieval stay separated and digests never change. Design
honesty rules: hybrid hits expose their `:lexical-score`/`:semantic-score` components
for auditability; when the embedding backend is unreachable, hybrid DEGRADES to lexical
results under an explicit `:degraded true` flag while semantic fails honestly; and
`kb_similar` results are SUGGESTIONS ONLY — they never create links, by construction.

Remaining limitations, stated plainly: similarity is brute-force cosine over all cached
vectors — fine to roughly 100k hyle, HNSW or similar ANN comes later if needed; and
semantic quality is exactly the quality of the chosen embedding model.

Reproduce offline (no Ollama): inject any deterministic embedder fn into the state atom's
`:noema :embedder` — the whole path through `mcp/handle-line` exercises identically.

## Reproducing

```bash
clojure -M -e "(load-file \"scripts/llmwiki_fitness.clj\") ((resolve 'llmwiki-fitness/-main))"
```
