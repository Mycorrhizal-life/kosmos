# Curation — the anthology pattern as a first-class workflow

*How a curation act travels from fuzzy discovery to a persistently cited
arrangement.* Every snippet here runs against the shipped tools; nothing is
aspirational. Companion reading: [`WHY.md`](WHY.md) for the argument,
[`GUIDE.md`](GUIDE.md) for the basics assumed below.

Curation used to live in one driver script's conventions (the grounded-essay
run). R6 promotes it: the citation manifest is a **tool** (`kb_cite`), the
discovery→binding→composition loop has first-class verbs, and every manifest
row carries machine-readable provenance via native `structuredContent`
(audit C3) — no scraping of pr-str text required.

---

## The loop

```
   discovery            binding                composition            durability
┌──────────────┐   ┌───────────────┐   ┌────────────────────┐   ┌──────────────┐
│ kb_search    │──▶│ kb_lookup     │──▶│ kb_transclude      │──▶│ defer +      │
│ kb_page hdrs │   │ (name→topos)  │   │ (participate)      │   │ kb_persist   │
│ kb_by_author │   │ exact only    │   │ kb_compose (order) │   │ (R4 WAL ok)  │
└──────────────┘   └───────────────┘   └────────────────────┘   └──────────────┘
                                                                     │
                                              kb_cite ◀──────────────┘
                                    (ordered provenance manifest)
```

### 0. Naming conventions of the quote

Two distinct verbs with very different costs:

| Verb | What it means | Cost class |
|---|---|---|
| **search** | find what exists *fuzzily* (tf-idf / vectors / hybrid) | ~1000× dearer |
| **lookup** | bind a KNOWN name to its address deterministically | O(1)–O(index scan) |

Curation cadence: search ONCE per phase to surface candidates; lookup/cite
for everything whose name you already hold. Ordering insight from the real
runs: lookup misses are informative too — an honest empty vector says the
title does not exist in THIS cosmos instead of faking a nearest neighbor.

### 1. Discovery

Headers-only pagination keeps crawls cheap (10× less data):

```jsonc
{"name":"kb_page","arguments":{"n":200,"include_payloads":false}}
{"name":"kb_search","arguments":{"query":"enfilade structure","mode":"hybrid"}}
```

Candidate topoi arrive as addresses; titles/kinds ride the header rows.
Cross-layer discovery that search may miss (graph-stranger regions) falls
back to `kb_stats` + author indexes rather than guessing.

### 2. Binding names deterministically

```jsonc
{"name":"kb_lookup",
 "arguments":{"by":"syntagma","title":"Antologia Citata","demiourgos":"ada"}}
{"name":"kb_lookup",
 "arguments":{"by":"text","contains":"proxy chain","demiourgos-filter":"ada"}}
```

`by:syntagma` is a pure computation of the stable address — at 11k topoi it
answers in ~1 ms and never drifts. Ambiguity returns ALL matches whole;
servers refuse to pick favorites on your behalf.

### 3. Participation instead of copying

Quotes are **methexeis**, not copies: the bytes stay where they were born,
provenance stays automatic, and a participant keeps quoting the EXACT edition
it named — correcting a source forks a new edition, it does not reach the
participant.

What a curator must actually do to adopt a correction: `kb_fork` the source
(new ekdosis, old one still standing), then admit a fresh participation in the
new edition and re-point the arrangement at it — two explicit writes, no silent
change. Mechanism and evidence:
[`research/ekdosis-methexis-semantics.md`](research/ekdosis-methexis-semantics.md)
(§0 verdict, §2 trace).

```jsonc
{"name":"kb_transclude","arguments":{"source":"<origin-topos>"}}
{"name":"kb_compose",
 "arguments":{"title":"Essay 2027-01" ,"demiourgos":"ada",
              "refs":["<t-a>","<methexis-topos-of-t-b>"]}}
```

Composition order is the curator's opinion about arrangement — kb_cite will
report exactly this sequence later. Mixing payload references and methexis
addresses inside one syntagma is normal; both survive rendering transparently.

### 4. Durability without stall

Opt-in WAL mode makes bulk curation cheap (see ARCHITECTURE §Incremental):

```bash
KB_COSMOS=curated.edn KB_WAL=1 KB_PERSIST_MODE=manual clojure -M:mcp
```

Bulk recipe: admit/transclude/compose with `"defer": true`, call `kb_persist`
every ~1k ops. Journaled writes cost milliseconds instead of whole-snapshot
seconds; the barrier checkpoints base+ledger atomically and drains the ledger.

---

## The citation manifest (`kb_cite`)

One tool answers "who said what, in which order?":

```jsonc
{"name":"kb_cite","arguments":{"topos":"<arrangement-topos>"}}
```

Response (both EDN text channel and native `structuredContent`):

```clojure
{:matches [{:position   0
            :ref        "<participation-topos>"
            :kind       :payload          ; or :methexis / :span
            :origin     "<resolved-topos>" ; participations resolve once here
            :title      "…"
            :demiourgos "…"}
           ;; span rows add the passage:
           {:position   1
            :ref        "<methexis-of-span-topos>"
            :kind       :methexis
            :origin     "<source-piece-topos>"
            :span       {:source "<source-piece-topos>" :off 4 :len 8}
            :text       "enfilade"        ; capped at 512 chars
            :title      "Enfilade"
            :demiourgos "bob"}]}
```

Contract notes, each deliberate:

- **Order = arrangement order**, zero-based; the curator's opinion is data.
- **Origin inline**: quotes resolve to their source hyle in the same row —
  no follow-up calls, no broken attribution when a participation deep-chains.
- **Spans resolve to their source**: a span or a participation *in* a span
  cites the underlying piece (`:origin`), carries the byte coordinates
  (`:span`) and the quoted `:text` (capped at 512 chars; `:text-truncated`
  when cut). Attribution names the source author, not a placeholder.
- **Fragments are citable**: any non-syntagma topos yields a one-entry
  manifest through identical code paths.
- **Reads never mutate**: like `kb_similar`, citation suggests, it does not
  link; corrections are editions, amendments are ekdoseis (roadmap 11b).

This manifest IS the "llmwiki beats RAG" deliverable made operational: a
render of one curated bundle arrives pre-vetted, with citations agents can
quote directly out of `structuredContent`.

## Honesty rules carried over from production runs

- Zero coverage → zero results, flagged context, never padded ("coverage gap,
  correctly skipped not faked").
- Word-boundary containment everywhere ("cern" ⊁ "concern"); TLD-stub noise
  from older corpora must not re-enter through curation either.
- Errors are honest isError payloads — collisions, dangling refs, unknown
  topoi all refuse loudly.

## Cross-references

- Real-world exemplar scripts: `scripts/corpus_essay.clj`, `scripts/epicintel_map.clj`.
- Open questions on scale/federation of cross-cosmos curation:
  [`research/federation-sketch.md`](research/federation-sketch.md).
