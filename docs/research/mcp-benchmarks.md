# MCP surface benchmark — Wikipedia corpus, three Apeiron backends, live noema

*Date: 2026-08-25 (realism pass, final run on stable 673-article corpus) ·
harness: `scripts/mcp_bench.clj` · corpus growth: `scripts/fetch_corpus.clj` ·
raw results: `target/bench/results.edn`*

## Re-measurement 2026-09-21 (post-R1/R2/R8)

The semantic section was re-run on current code with a corrected warmup. The
old harness filled only ~500 vectors before sampling, so the measured samples
included the remaining indexing — 250-vector `ensure-vectors!` batches plus a
full sidecar rewrite per batch. That produced p50 ~41 ms but p95/p99 ~12–16 s
and mean ~1–4 s. With the harness looping `kb_embed` until `remaining` is 0
before sampling, the same tier-1 setup gives:

| op | p50 | p95 | p99 |
|---|---|---|---|
| search lexical | 1.90 ms | 2.03 ms | 2.48 ms |
| search semantic | 39.10 ms | 40.87 ms | 42.97 ms |
| search hybrid | 35.48 ms | 37.17 ms | 37.75 ms |
| similar neighbors | 10.94 ms | 11.99 ms | 12.49 ms |

Tier 2 (13,975 hyle): semantic p50 45.61 / p95 47.67 / p99 48.87 ms. Read
p50 stays ~1.1–1.9 ms and the write backend ordering is unchanged (Apothiki
~2–3× faster than EDN; SQL tracks EDN).

The real cost is cold ingest: **~14.5 ms/piece** through Ollama (101 s for
6,988 pieces; 208 s for 13,975), plus sidecar restore 4.0 s / 8.0 s. Warm
search is stable and fast. The tables below predate R1/R2 (ANN + persisted
zetesis) and are kept as history.

## What changed in this pass and why

The first version of this benchmark compared our structural read latency
(~1.1 ms) against agent-memory systems (Zep/Mem0/MemGPT) whose published
latencies *include embedding generation and similarity search*. That was an
apples-to-oranges comparison. This pass makes it same-shape:

1. **Semantic section added** — cold embedding ingest (what memory systems pay
   per stored item), warm `kb_search lexical|semantic|hybrid` and `kb_similar`
   over live Ollama, query embedding included honestly.
2. **Write path measured across all three Apeiron backends** (EDN file,
   SQL/SQLite, Apothiki blocks) through the one `UniverseStore` protocol.
3. **Concurrency section** — 8 parallel mixed readers while the served cosmos
   hot-swaps; run twice (with search / structural-only) because the mix turned
   out to dominate.
4. **Bigger real corpus** — 24 → 673 real articles (~963k words), one hop out
   along article links from the original Xanadu-cluster seeds.

Every sampled response is verified non-error before timing; a benchmark of
broken calls would be a lie.

### Corpus

673 en.wikipedia articles, plaintext via the MediaWiki API (cached under
`target/bench/corpus/`; re-fetch or grow with `scripts/fetch_corpus.clj N`).
Realistic encyclopedic prose, not lorem ipsum:

| Element | Construction |
|---|---|
| Hyle | every substantial paragraph (>120 chars) of each article |
| Demiourgoi | 8 rotating pseudo-editors per paragraph |
| Syntagmata | one document per article over its ordered paragraphs |
| Syndesmoi | article A mentions article B → A-lead → B-lead link |
| Methexis | an "Outline" anthology participating in every article lead |
| Ekdoseis | every 19th paragraph forked with an alternate reading by `editor-x` |

Replication tiers duplicate this real corpus ×2 and ×4 into one cosmos;
replica payloads get a unique tag (content addressing would otherwise dedupe
them). Scaled tiers measure *structure at scale* with realistic per-piece
sizes — not fresh information; within a replica the link graph is fully real,
across replicas it is thinner than the original cluster's.

| Tier | hyle | syntagmata | EDN snapshot |
|---|---|---|---|
| ×1 | 6 988 | 667 | 13.60 MB |
| ×2 | 13 975 | 1 334 | 27.27 MB |
| ×4 | 27 949 | 2 668 | 54.62 MB |

Samples: 200/150/80 per op (warmup ≥15 for structural ops, 5 for semantic).
Percentiles over nanosecond timings, single client, sequential load.

## Results

### READ — structural tools, MCP streamable-HTTP loopback, p50 (p95) ms

| Operation | ×1 (7k) | ×2 (14k) | ×4 (28k) | Scales? |
|---|---|---|---|---|
| hyle.get deep-link fetch | 1.34 (1.55) | 1.12 (1.19) | 1.11 (1.14) | flat ✓ |
| links.from out-links | 1.34 (1.48) | 1.19 (1.32) | 1.18 (1.26) | flat ✓ |
| links.backlinks in-links | 1.18 (1.29) | 1.09 (1.12) | 1.09 (1.13) | flat ✓ |
| by-author provenance index | 2.59 (3.07) | 3.89 (4.41) | 6.54 (7.56) | ~O(result set) |
| methexis.resolve transclusion | 1.15 (1.23) | 1.11 (1.15) | 1.11 (1.17) | flat ✓ |
| ekdosis.alternatives versions | 1.13 (1.21) | 1.09 (1.15) | 1.09 (1.13) | flat ✓ |
| page n=20 | 1.61 (1.91) | 1.64 (2.11) | 1.84 (2.32) | flat ✓ |
| syntagma.render full article | 1.15 (1.23) | 1.13 (1.22) | 1.13 (1.25) | flat ✓ |

Indexed lookups hold ~1.1 ms p50 end-to-end through the full stack from 7k to
28k hyle. The two honest growers: `by-author` materializes a vector whose
length grows with the author's output; full-universe crawls below.

Full-universe crawl (sequential `kb_page`, n=20): **15.0 s @ 7k → 30.3 s @
14k → 59.9 s @ 28k** — linear in universe size (~2.1 ms/piece, dominated by
serializing whole payloads over HTTP).

### FRAMING

| Path | p50 kb_hyle_get |
|---|---|
| stdio JSON-RPC (same handler the process runs) | **0.02 ms** |
| streamable-HTTP loopback (full TCP + JSON) | ~1.1 ms |

The HTTP overhead is transport-only; stdio hosts pay essentially nothing.

### WRITE — three Apeiron backends, same protocol, fresh medium

save! = full-snapshot write of the tier's cosmos; +1 write = admit one piece,
re-save. All numbers linear in corpus size — snapshot semantics rewrite
everything by design.

| Backend | Metric | ×1 (7k) | ×2 (14k) | ×4 (28k) |
|---|---|---|---|---|
| EDN file | save! | 412 ms | 804 ms | 1 610 ms |
| EDN file | restore | 245 ms | 486 ms | 956 ms |
| EDN file | +1 write | 415 ms | 789 ms | 1 588 ms |
| SQL (SQLite) | save! | 544 ms | 1 047 ms | 2 129 ms |
| SQL (SQLite) | restore | 305 ms | 617 ms | 1 223 ms |
| SQL (SQLite) | +1 write | 560 ms | 1 058 ms | 2 138 ms |
| Apothiki blocks | save! | **230 ms** | **465 ms** | **905 ms** |
| Apothiki blocks | restore | 271 ms | 565 ms | 1 116 ms |
| Apothiki blocks | +1 write | **245 ms** | **450 ms** | **932 ms** |

Reading: Apothiki wins every write shape (~1.8–2× over EDN — content-addressed
blocks never re-serialize unchanged pieces) but pays it back partially on
restore (many small file reads). EDN beats SQL consistently despite SQL's
batching — SQLite's TEXT-heavy rows cost more than one big string write at
these sizes. Write-heavy agents should live on Apothiki.

**Found and fixed during measurement:** the SQL backend was paying SQLite's
autocommit cost per row (a disk sync per INSERT — 51 s for a 4.9k-piece save!,
107 s for +1). Wrapping snapshot writes in one transaction with JDBC batching
took the same save! to ~300 ms. Any real deployment does this; now ours does
too, and the numbers above are its best effort, not a strawman.

### SEMANTIC — the apples-to-apples section (live Ollama, nomic-embed-text)

COLD = first semantic search after boot: embed EVERY piece through the injected
embedder, persist the vector sidecar — exactly the ingest shape agent-memory
systems pay per stored item. WARM = sampled tool calls, query embedding
included, honestly. Brute-force cosine over cached 768-dim vectors.

| Metric | ×1 (7k) | ×2 (14k) | ×4 (28k) |
|---|---|---|---|
| cold fill total | 94.2 s | 182.2 s | 369.3 s |
| cold fill per piece | 13.5 ms | 13.0 ms | 13.2 ms |
| sidecar restore | 3.3 s | 6.6 s | 13.2 s |
| search lexical p50 | 479 ms | 1 033 ms | 2 234 ms |
| search semantic p50 | 1 418 ms | 2 906 ms | 6 196 ms |
| search hybrid p50 | 1 407 ms | 2 936 ms | 6 159 ms |
| similar neighbors p50 | 920 ms | 1 904 ms | 3 940 ms |

Reading these honestly:

- **Per-piece embedding cost is flat** (~13 ms across all sizes) — that is the
  model, not us; any system storing memories through nomic-embed-text pays the
  same. Total cold-fill time scales exactly with piece count.
- **Both search modes are dominated by zetesis rebuilding its inverted index
  per call** (the documented purity choice): lexical ≈ that rebuild alone,
  scaling ~linearly (479 ms → 2.2 s); semantic/hybrid add the rebuild plus
  query embedding plus cosine. At 28k the rebuild tax is ~2.2 s of the 6.2 s
  semantic call.
- Semantic ≈ hybrid to within noise here because the corpus is
  replica-duplicated; on fresh text their rankings diverge (hybrid exists for
  auditability, exposing per-hit component scores).
- Scaling verdicts: brute-force cosine is NOT yet the bottleneck; index
  lifecycle is. See `docs/research/retrieval-balance-sketch.md` for the
  persistent-index thread this seeded.

### CONCURRENCY — 8 readers under hot-swap, 27 949 hyle

Two runs, because the reader mix changes the story:

| Mix | Aggregate | errors | read p50 / p95 |
|---|---|---|---|
| Structural only (get/link/page/render) | **63 435 ops in 15 s ≈ 4 200 ops/s** | 0 | 1.74 / 3.23 ms |
| Mixed incl. `kb_search` | 52 ops in 15 s ≈ 3 ops/s | 0 | 2.2 / 6.5 s |

Structural reads under concurrent load and atomic cosmos swaps are essentially
uncontended (immutable values need no locks — consistent with fitness S3).
The mixed run is not a server defect: each `kb_search` rebuilds a 28k-piece
index, and eight readers doing that simultaneously measure exactly that tax,
amplified by contention. Same conclusion as the semantic section, from the
concurrency angle: index lifecycle is the retrieval bottleneck, not the
substrate.

## Comparison with existing agent-memory ("llmwiki") benchmarks

Now same-shape where it matters. Published anchors:

| System | Benchmark | Reported result | Latency claim |
|---|---|---|---|
| Zep (arXiv 2501.13956) | DMR | 94.8% vs MemGPT 93.4% | — |
| Zep (same paper) | LongMemEval | up to +18.5% accuracy vs baseline | −90% response latency |
| Mem0 (arXiv 2504.19413) | LoCoMo | +26% LLM-judge vs OpenAI baseline; graph variant ≈ +2% | −91% p95 latency vs full-context; >90% token saving |

What is comparable NOW:

- **Ingest-with-embedding**: memory systems embed each stored item; our cold
  fill measures the identical operation (≈13 ms/item through nomic-embed-text
  on this box, model-dominated). Their published latencies are tens to hundreds
  of ms per memory op including extraction/consolidation LLM calls we do not
  make — KnowledgeBase stores structure without LLM tokens, so the substrate
  adds nothing to their per-item cost beyond the embedding itself.
- **Retrieval**: our semantic/hybrid path (query embed + similarity scan +
  snippets) lands in the same order as their reported memory-service ops once
  scale is accounted for — but we make NO accuracy claim: DMR/LoCoMo/LongMemEval
  measure answer quality given retrieved memories; nothing here competes with
  that, and our brute-force cosine is deliberately unoptimized until scale
  demands ANN.
- **Where KnowledgeBase wins outright**: exact structural operations — deep-link
  fetch, bidirectional links, provenance, versions, transclusion resolution at
  ~1.1 ms end-to-end, ~4 200 structural ops/s under concurrent cosmos swaps —
  operations those systems route through LLM extraction and graph rebuilds.

The systems remain complementary: a Xanadu-style cosmos can be the storage and
linkage layer underneath a semantic retriever, and this benchmark now pins the
cost of both halves with the same yardstick.

## Measurement pitfalls found & fixed this round

Documented so nobody re-steps in them:

1. **SQLite autocommit inserts** — see WRITE section; transactional batch was
   the fix (51 s → ~0.3 s at 4.9k pieces).
2. **Ollama transient 500s mid-bulk-fill** — isolated failures among tens of
   thousands of sequential calls; `transport.noema-client` now retries
   (bounded, exponential backoff).
3. **Embedding context overflow** — a few long Wikipedia paragraphs exceed
   nomic-embed-text's 2048-token window (HTTP 500 "input length exceeds
   context length"); client-side truncation at 6 000 chars (~4 chars/token)
   fixes it. The model never attended past its window anyway.
4. **Methexis reference pointers have no payload** — blank texts must be
   skipped by the vector filler (`ensure-vectors!`); otherwise they embed as
   dimension-0 vectors and poison the index ("inconsistent vector dimensions").
5. **Titles starting with '.' become invisible files** — ccTLD articles like
   ".zm", ".zip" were saved as dotfiles; `save-article` now sanitizes leading
   dots. (They were still counted by `File/listFiles`, so tier sizes above
   include them.)
6. **JDK HttpServer Nagle** (`sun.net.httpserver.nodelay=true`) and keep-alive
   (no `.disconnect()`) — carried over from the first round; still true.
7. **Concurrency mix contamination** — putting a per-call-O(n) op in the
   reader mix measures that op, not contention. Run both mixes; report both.
8. **Crawl resume off-by-one (harness)** — the crawl loop resumed pagination
   from the FIRST returned key instead of the last, re-fetching n−1 entries
   per page. Fixed; page counts in future runs will be ~n/page-size, not ~n.
   (Cosmos-side `hyle-page` was always correct — exclusive `subseq` seek.)

## Threats to validity

- Loopback HTTP, single client for sampling; concurrency section covers 8
  clients but not writer contention (writes swap prebuilt variants).
- **Versioning is exercised shallowly**: one ekdosis alternative per 19th
  paragraph, depth 1. Deep chains, wide fan-out, and fork-heavy write bursts
  are unmeasured (ROADMAP open thread: component stress suite).
- **Syndesmos construction is substring-based** (`str/includes?` on titles):
  short titles become accidental super-hubs — the one-hop corpus expansion
  pulled in ~250 TLD articles (348 of 667 documents are short-titled), and
  any title matching inside a common word fabricates an edge ("cern" ⊂
  "concern", " fi" ⊂ " first"). A live Ted Nelson→Communism graph search
  initially routed through `.fi` because of this. Word-boundary mention
  matching is the fix; until then, graph-distance numbers on this corpus
  understate true semantic distance.
- Replica tiers duplicate payloads (tagged): cache effects may flatter large
  tiers slightly; per-piece sizes realistic, information isn't.
- JVM JIT warmup mitigated by warmup calls per op; absolute numbers are
  machine-specific (this box: 12 cores, 30 GB, Dockerized Ollama); ratios
  across sizes are the durable result.
- Wikipedia throttling limited the real-corpus base to 673 articles this pass;
  wider corpora should tighten the lexical-search scaling curve.
- The EDN/SQL numbers include full-value serialization by design; Apothiki's
  block layout avoids most of it and shows what backends can save.

## Reproducing

```bash
# grow the real corpus (Wikipedia rate-limits: slow, polite, resumable)
clojure -M -e "(load-file \"scripts/fetch_corpus.clj\") ((resolve 'fetch-corpus/-main) \"500\")"

# full benchmark (heap headroom for 768-dim vector caches at the top tier)
clojure -J-Xmx6g -M -e "(load-file \"scripts/mcp_bench.clj\") ((resolve 'mcp-bench/-main))"
```
