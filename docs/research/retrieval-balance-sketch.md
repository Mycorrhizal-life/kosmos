# Retrieval strategy sketch — balancing zetesis, noema, and crawling

*Seeded 2026-08-25, mid-benchmark-realism pass. A THINKING NOTE, not a design —
to be worked out after the benchmark/doc pass is exhausted.*

## The observation that started this

Today's apples-to-apples benchmark made the three access paths' cost profiles
concrete (Wikipedia corpus, live Ollama `nomic-embed-text`):

| Path | p50 @ 5.3k hyle | p50 @ 12k hyle | Character |
|---|---|---|---|
| Exact addressing (`kb_hyle_get`, links, methexis) | ~1.1–1.4 ms | ~1.1 ms | flat, hash-map hit |
| Lexical search (`kb_search lexical`) | ~420 ms | ~960 ms | grows with n — **index rebuilt per call** |
| Semantic/hybrid (`kb_search semantic\|hybrid`) | ~1.2 s | ~2.7 s | query embed (~15 ms) + same index rebuild + cosine |
| Full-universe crawl (`kb_page` loop) | ~12 s | ~26 s | linear, dominated by serializing whole pieces |

The dominant cost of BOTH search modes is not ranking — it is `zetesis`
rebuilding its inverted index over all payloads on every call (a documented
purity choice). Cosine over cached vectors is nearly free by comparison at
these scales.

## The idea

An agent (or the facade itself) should not treat lexical, semantic, and
structural traversal as competing modes but as one balanced strategy:

1. **Lexical first when terms are precise** — cheapest fuzzy path once the
   index problem is fixed.
2. **Semantic when meaning outruns vocabulary** — paraphrase, cross-language,
   concept-level questions; also the only path that finds pieces sharing no
   terminology.
3. **Crawl/link-walk from hits outward** — syndesmoi and syntagmata turn one
   good hit into its neighborhood for ~1 ms/hop; this is where Xanadu-style
   structure beats any ranker.
4. **Exact addressing everywhere** — deep links are the currency; every other
   path's job is to mint them.

The balance point likely shifts with universe size and query type — which
suggests the strategy is a *policy*, measurable per tier, not a hardcoded
pipeline order.

## What must change for this to be worth anything

- **Persistent/incremental zetesis index** (kills the ~n ms rebuild tax that
  both search modes pay today) — probably sidecar-shaped like noema's vectors:
  derived data outside digests, rebuilt incrementally on admit/fork.
- Semantic fill economics: cold embedding is ~14 ms/piece sequential; decide
  when filling pays for itself (maybe embed only leads/syntagmata first,
  lazy-fill paragraphs on demand).
- Crawl ergonomics: page responses carry whole payloads; a headers-only page
  mode would make crawls ~10× cheaper and pair well with link-following.
- Agent-facing policy: expose the balance as guidance (MCP tool descriptions)
  rather than forcing one mode.

## Honest caveats

- At ≤100k hyle everything above is *fast enough* already; this is about
  proportion and agent UX, not necessity.
- Any persistent index must respect the architecture rule: derived data lives
  beside the cosmos, never inside piece identity.

## Status

Deferred until the current TODO set (benchmark realism pass, docs refresh,
roadmap housekeeping) is exhausted. Revisit with results.edn in hand.
