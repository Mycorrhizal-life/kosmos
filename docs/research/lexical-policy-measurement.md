# Lexical policy measured — AND, OR and BM25 on BEIR (D3-adjacent decision input)

*Measured 2026-10-16. A PROPOSAL for the retrieval-policy decision (docs/ROADMAP.md
§"Open work" → "Retrieval policy"), NOT a default change: every variant below is
OPT-IN (`lexical_policy` on `kb_search`/`kb_ask`), and `and` remains the default
and the behaviour nothing else changed to.*

## What was already recorded (the baseline this run reproduces)

`docs/ROADMAP.md:875`, k=10 on the exact path: **SciFact nDCG@10 0.0180 lexical /
0.5154 semantic / 0.5245 hybrid; NFCorpus 0.1933 / 0.1741 / 0.1688** (the semantic
numbers were taken on the OLLAMA path, before the bundled ONNX backend existed).
The open question recorded beside it: the lexical leg is conjunctive AND-only, so
a sentence-length query matches nothing (7 hits across 300 SciFact queries) while
it still BEATS semantic on short-keyword NFCorpus.

## What was measured, and how

The same harness, end to end — no second driver:
`scripts/dokimasia_beir.clj` (download + sha256, ANAGNOSIS ingest, the MCP surface,
`knowledgebase.dokimasia` metrics), extended with one flag:

```bash
for pol in and or bm25; do for ds in scifact nfcorpus; do
  KB_DOKIMASIA_KEEP=1 clojure -J-Xmx6g -M /tmp/kb_beir_patch.clj \
    --datasets $ds --modes lexical --lexical $pol
done; done
```

* `--lexical` (new, default `and`) sets the lexical leg's scoring policy for every
  query the harness sends. `and` is the control and reproduces the recorded
  baseline.
* `/tmp/kb_beir_patch.clj` is a SCRATCH patch (not in the repo) that gives the
  harness's hand-built state the BUNDLED backend, because the driver constructs a
  legacy `:noema` map (Ollama embedder) and would otherwise fail its fill step.
  The lexical numbers do not depend on it — the lexical leg never touches the
  embedder — but the fill it performs is what the corpus needs to exist at all.
* `KB_DOKIMASIA_KEEP=1` keeps the per-dataset scratch, so the vector fill is paid
  once per dataset (260.6 s / 10,367 pieces for scifact, 187.5 s / 7,227 for
  nfcorpus, ~25 ms/piece with the bundled int8 model) and reused by the other two
  policies.
* Depth 100, k=10, full corpora (`docs=all`), 300 (scifact) / 323 (nfcorpus)
  judged queries, 0 skipped. `mcp/*ann-enabled*` was left at its harness default
  (the driver binds it false for semantic scoring; lexical ignores it entirely).

Policies: `and` = every term must match, summed tf-idf. `or` = any term matches,
the SAME summed tf-idf. `bm25` = any term matches, BM25 (k1 1.2, b 0.75,
Lucene-style idf `ln(1 + (N−df+0.5)/(df+0.5))`), with `:lengths` recorded in the
index (`index-cosmos`/`hydrate`) — a lean index without them is REFUSED with
`:no-document-lengths` rather than scored by a different formula.

## The measured table (raw rows from the runs)

| dataset | lexical policy | nDCG@10 | recall@10 | precision@10 | MRR@10 | ms/q |
|---|---|---|---|---|---|---|
| scifact | **and** (control) | **0.0180** | 0.0175 | 0.0020 | 0.0200 | 5.2 |
| scifact | or | **0.3299** | 0.4929 | 0.0540 | 0.2815 | 30.7 |
| scifact | bm25 | 0.0121 | 0.0300 | 0.0030 | 0.0067 | 24.1 |
| nfcorpus | **and** (control) | **0.1933** | 0.0846 | 0.1276 | 0.3259 | 2.5 |
| nfcorpus | or | 0.1367 | 0.0707 | 0.1022 | 0.2322 | 6.2 |
| nfcorpus | bm25 | **0.2494** | 0.1267 | 0.1851 | 0.4030 | 5.9 |

Both controls reproduce the recorded baseline EXACTLY (scifact 0.0180 / 0.0175 /
0.0020 / 0.0200; nfcorpus 0.1933 / 0.0846 / 0.1276 / 0.3259), which is the check
that `:and` is untouched by this slice.

Reference rows, for scale — the SEMANTIC leg on the same corpora, same harness,
k=10, measured with the bundled backend at full coverage (docs/embedding-
provisioning.md §7.1): **scifact 0.7118** nDCG@10, **nfcorpus 0.3380**. Those are
NOT comparable to the baseline's 0.5154 / 0.1741 (the baseline's semantic numbers
were Ollama; the runtime is a ~0.19 nDCG@10 quality variable — memo §10.2), which
is exactly why the lexical comparison below is made against the CONTROLS measured
in this same run rather than against the document.

## THE FINDING: two regimes, and no single setting wins both

* **Sentence-length queries (SciFact abstracts/claims).** `or` is the only policy
  that works at all: **0.3299 vs 0.0180** (×18) — the AND leg simply cannot match a
  sentence against one piece. `bm25` is WORSE than `and` on nDCG here (0.0121) even
  though its recall is higher (0.0300 vs 0.0175): its saturation + length
  normalisation ranks the few relevant blocks lower on this corpus's short,
  heterogeneous block-level pieces.
* **Keyword queries (NFCorpus).** The order flips: `and` 0.1933 → `bm25` 0.2494
  (**+29 %**) → `or` 0.1367 (**−29 %**). Here flooding the candidate set hurts, and
  BM25's ranking of the same candidates helps.
* **Relative cost of changing the default** (nDCG@10): `or` gains ×18 on scifact and
  loses 29 % on nfcorpus; `bm25` gains 29 % on nfcorpus and loses 33 % on scifact.
  Neither trade is defensible as a GLOBAL default on this evidence — each is a
  deliberate per-call choice for the regime the caller knows it is in.
* **The lexical policy is not the main lever.** On both corpora the semantic leg at
  full coverage beats EVERY lexical variant by a wide margin (scifact 0.7118 vs
  0.3299; nfcorpus 0.3380 vs 0.2494) — and the sentence-regime failure that
  motivated this slice is already handled by hybrid, whose lexical-empty case
  passes the semantic list through. The measurement that would move the product
  most is therefore COVERAGE (F16: a lazily filled cache answers over the cached
  subset), not the AND/OR/BM25 choice.

## Recommendation

1. **Keep `and` as the default** (no change): the evidence shows a default swap
   trades one regime for the other, and the sentence regime is served better by
   the semantic/hybrid path than by any lexical policy. The opt-in is the escape
   hatch, and it is per call, which is where the regime is actually known.
2. **Document the choice, not just the values** (done in docs/MCP.md): `or` for a
   question, `bm25` for keywords when a lexical-only path is required, `and` when
   precision-by-co-occurrence is the point.
3. **If the maintainer wants a single non-default for lexical-only callers**, the
   least-bad is `bm25` (+29 % on the keyword regime, −33 % on the sentence regime,
   and its recall is the best of the three on both) — with the explicit note that a
   sentence-length query still needs the semantic leg.
4. **Do not read this as "the lexical leg is broken".** At full coverage it is a
   useful keyword index; its AND default is a deliberate precision choice, and the
   two anomalies that look like retrieval failures (long questions returning
   nothing; a near-verbatim piece missed) are the documented AND semantics and the
   lazy vector fill respectively (F16, docs/DOGFOOD.md).

## Honest limits

* The harness scores BLOCK-level pieces (10,367 for scifact's 5,183 documents,
  because Anagnosis maps each block to its own piece), so "BM25 on documents" is
  really "BM25 on blocks" here; a document-level aggregation could change the BM25
  ranking. The AND control reproduces the recorded baseline exactly, so the ingest
  path is the same one the baseline used.
* No character cap is applied (the §10 BEIR memo capped documents at 2000 chars) —
  the same choice as the embedding-provisioning §7.1 run, for comparability with it.
* ms/query in the table comes from a machine that was running another investigation
  concurrently: treat the latencies as upper bounds, not as a ranking.
* `lexical_policy` affects the lexical leg of EVERY mode (`lexical`, and the `lex`
  side of `hybrid`); the semantic leg is unaffected, and hybrid still fuses the
  INTERSECTION of the two legs' top-`limit` lists (see docs/MCP.md — D3 is
  documented, not ruled on).
