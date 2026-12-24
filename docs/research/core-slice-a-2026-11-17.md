# Core slice A — registered entity kinds, and the one-crawl verb (2026-11-17)

*Landed by `example/retrieval` for `qitem-20261117205726`, from the design of record
`docs/research/hartig-design.md` §REQUIRED NAVIGATION and `target/hartig/goal-core-kinds-cite.md`.
The implementation shape was DECIDED with the maintainer and is not re-decided here: compute-at-read
over the in-memory adjacency, never a persisted shadow index; out-arcs by default; backlinks behind
a flag; cross-cosmos v2.*

## What landed

**1. `:person` and `:organization` are registered kinds** (`knowledgebase.types.entity`), loaded at
the boot boundary (`knowledgebase.demiourgia`'s require list, the registration path
`types.url`/`types.adoption` already use — no other core file changed).

- Identity is EpicIntel's dedup key: **`(type, normalized value)`**, e.g.
  `sha256("Entity|person|Example Person")` (synthetic). The AUTHOR is not part of it, so the same entity is the
  same address whoever records it; a second admission **collides and the refusal names the existing
  topos** — the `:collision`-means-present rule, unchanged.
- Normalization is per type and, for these two, **trim-only with case preserved** (EpicIntel's
  `strip`), pinned by a test so a later case-folding "improvement" cannot merge distinct values.
  `knowledgebase.types.entity/normalizers` is the extension point for a kind that folds case.
- Payload contract (all examples synthetic): `{:kind :person :title "Example Person" :payload "Example Person"
  :entity {:type :person :value "Example Person" :normalized "Example Person"} …}`. The value is stored
  **as the payload text**, so the inverted index, the embedder and `kb_lookup` read it with no new
  rule and no envelope to leak into the index.
- `:event` is deliberately NOT registered: `hartig-design.md`'s own data-type table lists it as
  *"TBD — needs a clock, and time is a core gap — no"*. Registering it would have invented a time
  model; the row said "one more if cheap", and cheap is exactly what it is not.

**2. `kb_cite` grows a CRAWL mode** — flags, not a verb, so the 27-tool catalogue is untouched:

| flag | answer |
|---|---|
| `members: true` | `{:members [{:topos :kind :title} …]}` — the flat header list of held hyle, arrangement order, deduped, **zero payloads**, one call. A non-arrangement is its own single member (fragments stay enumerable). |
| `transitive: true` | also recurses through members whose RESOLVED origin is itself an arrangement (cycle-guarded; cite rows already carry origins, so it is recursion over data in memory). |
| `latent: true` (implies `members`) | adds `{:latent [{:from :to} …]}` — the **shadow-link union**: `syndesmoi` of the held hyle pointing OUTSIDE the member set, i.e. the edges the document does not surface. |
| `backlinks: true` | also unions edges pointing INTO a member from outside (off by default: a hub would explode the answer). |

The crawl answer **replaces** the manifest (nothing quoted), so "one call, headers/edges only" is
literally true. The default `kb_cite` answer is unchanged. Only `facade.clj`'s `:syntagma.cite`
branch computes it; no index, no new state.

## Measured cost on a real probe cosmos

**70 pieces, 22 arrangements** (the row said "500-piece"; that figure is stale, this is what the
store held when measured). The store path and document titles are CASE DATA and are withheld here by
the case-data rule — the numbers are what this note needs and they are reproducible through
`mcp/handle-line` against the case's own cosmos, where the identifying values belong. Every number
below is measured in one process through that same gate a client reaches; bytes are the wire text a
caller receives.

| what | calls | bytes |
|---|---|---|
| crawl, `members` only (22 documents) | **22** | **20,593** |
| crawl, `members + latent` (22 documents, 25 edges) | **22** | **24,521** |
| default one-hop `kb_cite` (the answer before this change) | 22 | 60,001 |
| naive client loop: `kb_cite` + one `kb_links_from` per member (194 members) | **216** | **75,654** |

So the two answers the slice exists for cost **10× fewer calls** (22 vs 216) and **~3× fewer bytes**
(24.5 KB vs 75.7 KB) than the loop a client writes today, and the header list alone is **~3×
smaller** than the citation manifest it replaces (20.6 KB vs 60 KB). The worst document in the
corpus holds **47 members**; its `+latent` answer is **5,461 bytes in one call**. No crawl answer
errored.

`transitive` added nothing in THIS corpus (no nested arrangement is a member here — `trans` bytes
equal `members` bytes for every document), which is a property of the data, not of the flag; the
transitive path is pinned by tests on a fixture that nests.

## Evidence

- RED first: `entity-kinds-test` 3 failures (no dedup — the default recipe rekeys per spelling —
  and no `:entity` handling); `crawl-test` 8 failures (`:members` ignored; the manifest still
  returned). GREEN: `entity-kinds-test` 5 tests / 15 assertions / 0; `crawl-test` 6 / 15 / 0.
- Full suite, clean archive of HEAD plus these files: **952 tests / 5,053 assertions / 0 failures,
  0 errors**. The live tree carried another seat's in-flight anagnosis work, so the archive is the
  measured tree.
- The schema drift matrix (`mcp_test`) was updated with the four new `kb_cite` properties — the
  contract test follows the contract; both handlers and schema were changed together.

## Not done here

- Cross-cosmos shadow links (v2 by decision) and any pagination of the edge answer: the bound is
  structural (`O(#members)` lookups, edges only) and the worst measured document is 5.4 KB.
- A persisted shadow index: refused by decision — invalidation on every link write is the expensive
  version.
