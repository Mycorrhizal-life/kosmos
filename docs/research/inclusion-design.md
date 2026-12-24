# Inclusion (member → containing arrangements) — a deferred design note

*Status: **deferred by the maintainer 2026-10-07; not built; the measurements
below are what a future attempt must beat.*** This doc changes no code and wires
nothing; every claim about existing behaviour cites `file:line`. Anything
speculative is labelled **[inference]** or **[speculation]**; measured numbers
are labelled **[measured]** with the run that produced them.

> **Naming note:** this note was written before the `:federation` → `:koine` rename
> (the cosmos side-map key, `cosmos.clj:63-69`); §4's "`project-window` writes the
> `:federation` side map" now reads `:koine`. The layer is **Koine** (κοινή) —
> `knowledgebase.koine`; see [GLOSSARY](../GLOSSARY.md).

The relation under discussion is **inclusion**: given a topos, which
arrangements (documents) hold it in their `:sequence`. It is distinct from
**participation** (methexis: a piece references a source) and from **span-of**
(a span is a sub-payload of a source). This note records why the read is not
built, what it would cost, and the shape a future version would take.

The cross-cosmos layer is called **the Koine layer (formerly the federation
layer)** below; the concurrent rename is landing in the same tree (the
namespaces are `knowledgebase.koine` and `knowledgebase.koine.ranking` on disk
as of this writing).

---

## 1. The decision and the rationale

**Decision:** there is no reverse index for inclusion in the cosmos, and the
maintainer has deferred adding one. The absence is deliberate, not an omission.

**Why the cosmos has no such index.** `empty-cosmos` carries exactly five
indexes — `:hyle :links-fwd :links-back :by-author :spans`
(`src/clojure/knowledgebase/cosmos.clj:18-23`). A relation is indexed in reverse
when it is **authored as a two-ended assertion**:

- `c/link` writes BOTH directions at once — `(update-in [:links-fwd from] …)`
  and `(update-in [:links-back to] …)`
  (`src/clojure/knowledgebase/cosmos.clj:164-167`), so `backlinks-of` is an O(1)
  lookup (`cosmos.clj:186-189`).
- admitting a `:span` writes `[:spans (:source piece)]` as a side effect of
  `admit` (`src/clojure/knowledgebase/cosmos.clj:33-38`), so `spans-of` is O(1)
  (`cosmos.clj:92-97`).

Inclusion is not authored that way. `compose`/`compose-syntagma` store the
member topoi in the document's own `:sequence` and create **no** syndesmoi:
the first composition admits one `:syntagma` piece
(`src/clojure/knowledgebase/syntagma.clj:180-186`) and every edit forks a new
arrangement carrying its own `:sequence` (`syntagma.clj:190-194`); the validated
write surface is `compose-syntagma` (`src/clojure/knowledgebase/demiourgia.clj:331`).
The inverse of that relation is a fact about the universe's **history of
arrangement**, so it is *derived*, not authored.

Methexis is the other derived case: a participation's address is a pure function
of its source — `(topos/of (str "methexis|" source-topos))`
(`src/clojure/knowledgebase/cosmos.clj:315-320`) — an **identity recipe**, so it
too is recomputed rather than indexed.

Three consequences follow, and they are the real reasons to keep it derived:

1. **Editorial opinion stays out of invariant content.** The glossary is
   explicit: "A syntagma is opinion about order, not storage of content"
   (`docs/GLOSSARY.md:106-107`). Indexing who includes a piece would freeze one
   curator's arrangement into a queryable fact about the content.
2. **Xanadu's one-way publication is preserved.** The lineage names
   "permission to link granted by publication"
   (`docs/research/xanadu-lineage.md:58`): a target is quotable without being
   able to enumerate or veto its quoters. An inclusion index is exactly such an
   enumeration.
3. **An O(1) inverse is an unbudgeted membership oracle.** Topoi are computable
   from content (`sha256(type|provenance|payload)`), so anyone holding a
   candidate payload can test membership for free; an O(1) index makes that a
   silent, unrate-limited disclosure. A scan is rate-limited by its own cost —
   the disclosure is bounded by the work it takes to ask.

## 2. The measured scale curve

**[measured]** The derivation is a scan: for every `:syntagma` hyle entry, walk
its `:sequence` and record `member-ref → #{containing arrangements}`. Five warm
runs after five JIT warmups, best-of-5 reported, `-J-Xmx6g`, stores read through
`store/restore` + `store.edn/edn-store`.

| store | hyle | syntagmata | `Σ\|:sequence\|` | best ms | µs/hyle |
|---|---:|---:|---:|---:|---:|
| `target/bench/cosmos-1.edn` | 6,989 | 667 | 6,321 | 1.4 | 0.207 |
| `target/bench/regrow/cosmos.edn` | 11,359 | 1,975 | 11,238 | 2.2 | 0.193 |
| `target/bench/cosmos-2.edn` | 13,976 | 1,334 | 12,642 | 2.5 | 0.182 |
| `target/bench/cosmos-4.edn` | 27,950 | 2,668 | 25,284 | 5.6 | 0.199 |
| `target/bench/cosmos-5.edn` | 34,937 | 3,335 | 31,605 | 8.0 | 0.229 |

**Fit [measured]:** `ms ≈ 0.2324 µs/hyle × hyle` (R² = 0.986, intercept ≈ 0);
the refs slope (0.2604 µs/ref, R² = 0.985) is indistinguishable because in these
Wikipedia-shaped corpora `Σ|:sequence| ≈ 1.1 × hyle` — hyle and refs are
collinear. The algorithm is `O(hyle + Σ|:sequence|)` with an additive
syntagma-count term.

**The big-repo shape [measured].** A synthetic repo-shaped cosmos built **in
memory through the real composition path** (`demiourgia/compose-syntagma`, one
code ref per module doc, 20 module topoi per package doc, the package topoi in
one repo doc — never `admit` at label hashes):

- 100,000 module documents, 5,000 package documents, 1 repo document;
- **205,014 hyle / 105,013 syntagmata / 205,012 `:sequence` refs**;
- construction wall-clock 8,147 ms;
- **derivation 85.7 ms** (best of five: 89.0, 88.9, 99.1, 85.7, 88.2) =
  **0.418 µs/hyle**. The repo shape keeps `Σ|:sequence|/hyle ≈ 1.0` but raises
  `syntagmata/hyle` to 0.51 (vs ~0.10 for the Wikipedia stores); the per-hyle
  cost roughly doubles, evidencing the syntagma-count term. There is no single
  scalar law — the outer hyle scan is the dominant, unavoidable term.

**Memory of the derived map [measured, coarse].** 205,012 entries:

- `{ref #{arrangements}}` = **25.9 MB marginal = 133 B/entry** (measured as a
  `Runtime` heap delta after `System.gc`, map held vs not held; keys/values are
  strings **shared** with the cosmos, so this is the marginal footprint, not the
  total retained);
- `(sorted-map ref → arrangement)` ≈ **33 MB total** (+7.2 MB);
- sorted pairs `(sorted-set [ref arrangement])` ≈ **53 MB total** (+19.7 MB).

**Incremental cost [measured]:** assoc'ing one composed arrangement's refs into
the map = **0.485 µs/ref** (2,000 refs in 0.97 ms).

**The walk [measured].** A depth-12 chain, walking up one hop at a time:

- with a prebuilt inverse map: **0.003 ms** (best of five; first warm run
  0.0212 ms);
- by full scan per hop (what exists today): **512.4 ms** (best of five:
  520.2, 535.6, 516.6, 512.4, 516.3).

That is **~170,000×** (512.4 / 0.003 = 170,800): "one scan + N lookups" versus
"N scans", confirmed.

**Correction of record.** An earlier single reading of **16.1 ms** for this
derivation was a **cold** run (one JVM, one pass, no warmup). Warm, the same
single-target scan is **~1.3 ms** and the full inverse build is **~2.2 ms** on
`regrow/cosmos.edn`. The 16.1 ms figure must not be used.

## 3. Metadata mode works too

**[measured]** The derivation needs only `:sequence`, and metadata-only serving
already carries it:

- `store/enfilade.clj:80-85` — `structural-keys` is
  `[:kind :demiourgos :source :sequence :ekdosis]`, whose docstring names
  "syntagma sequence";
- `store/enfilade.clj:96-97` — `enrich-leaves` writes
  `:meta-slice (select-keys … structural-keys)` into every spine leaf;
- `store/metadata.clj:11-14` (`metas-of`) and `metadata.clj:41-48`
  (`meta-cosmos`) put those slices straight into a cosmos `:hyle`;
- `store/metadata.clj:60-62` (`closure`) already reads `:syntagma (:sequence m)`
  for forward closure.

Live check on `target/bench/regrow/cosmos.edn.enfilade`: 11,359 leaf-metas;
**1,975 syntagmata, all 1,975 carrying `:sequence`**; the synthesized
`meta-cosmos` syntagma keys are `(:demiourgos :kind :sequence)`.

So in metadata mode the inclusion derivation is **computable** as an O(n) scan.
What is missing is an index and an op — **not the data**.

## 4. The federated arithmetic — why it cannot be an index across a boundary

**[measured arithmetic, from the written sizes]** An index entry as written is a
member ref plus a containing-arrangement ref:

- local hex: 64 + 1 + 64 = **129 B**;
- both ends global (`kosmos:<64hex>:<64hex>`, 136 chars each) = **273 B**.

| entries | local (129 B) | global (273 B) | 8 MB pages |
|---:|---:|---:|---:|
| 100,000 | 12.3 MB | 26.0 MB | 1.5 / 3.3 |
| 1,000,000 | 123.0 MB | 260.4 MB | 15.4 / 32.5 |

That is **over the 8 MB resolver budget by 1.5–3.3× at 100k and 15–33× at 1M**.
The budget is real and per-fetch: `piece-bytes` counts the serialized UTF-8 of
every fetched piece against `:bytes`
(`src/clojure/knowledgebase/koine.clj:159-166`). Paged it fits (~2–16 pages),
but the 2 s wall budget plus per-fetch byte accounting make that fragile, and
**no paging convention or endpoint exists**.

**No push-back path exists at all.** Resolution is pure and pull: `resolve` is
a read (`koine.clj:322-360`), and `project-window` writes the `:federation`
side map — root, requester, provenance, refusals — **locally only**
(`koine.clj:370-383`). The per-topos provenance records the **fetch**, not an
inclusion: `{:from key-id :ref ref :fetched-at (clock) :policy (:name pol)
:requester requester}` (`koine.clj:283-285`). A remote cosmos therefore
**never learns that another cosmos includes its piece**.

## 5. The shape a future version would take

**[inference]** A bounded **point-answer** protocol member: *"does your cosmos
include T?"* → `{included, arrangement}`, under a per-requester query budget.
This is the shape `knowledgebase.koine.ranking` already has: a capability
advertisement (`(models shard)`) and a bounded answer
(`(rank-shard shard query-vector opts)`,
`src/clojure/knowledgebase/koine/ranking.clj:103-110`), typed refusals, and a
`:budget` predicate slot over `{:requester :model :k}` with
`:query-budget-exceeded` (`koine/ranking.clj:39-42,156-157`).

Two hard constraints on that shape:

- **D1 presently permits only *rank* answers across a boundary** — "No vector
  ever crosses a cosmos boundary", and semantic federation keeps only local
  ranking and a shard-side ranking oracle returning `{topos, rank/score}`
  (`docs/research/federation-semantic-sketch.md:30-42`). A structural
  inclusion answer would be an **amendment to D1**, not a reuse of it.
- **A reverse-index RPC must never be added.** Returning "who includes T" in
  bulk is precisely the bulk disclosure the D1 reasoning forbids; only a
  bounded point answer under a budget is defensible.

## 6. Locally, what a future slice would do

**[inference]** Do not build it now. If a slice is ever warranted:

- Derive the map `member-ref → #{arrangement}` and **memoize it on cosmos
  identity**, exactly as the `:zetesis` index cache does (`identical?` on the
  cosmos value; writes swap in a new value and invalidate automatically). The
  precedent is warm-start at scale: the lexical index went **808 ms → 1 ms at
  11.3k hyle** (AGENTS.md, `knowledgebase.mcp`).
- Promote it to the **sidecar only at scale** (the same envelope discipline the
  vector/ANN/zetesis caches use), not before.
- Extend it at **admit** time (0.485 µs/ref **[measured]**), never by a rebuild.
- Key by the **ref as written** — so spans (`<ref>@off.len`), global refs
  (`kosmos:…`) and participation topoi stay distinct. **Inclusion ≠
  participation ≠ span-of.**

Two things a naive index gets wrong:

- **Arrangements/editions.** A member may sit only in an *older* arrangement,
  not the newest; the map must index each arrangement topos, not just the
  stable origin, or that history is silently collapsed.
- **Nesting.** Module docs are members of package docs, which are members of
  the repo doc. The same map serves file → dir → repo; the walk is repeated
  lookups, no per-hop scan.

## 7. The open trigger

Build it only when a concrete requirement makes the O(n) scan unacceptable —
for example an **interactive up-walk** ("show me every document containing this
piece" on every click) or a **federation handoff** where a remote needs the
answer within a budget. Until then the absence is the deliberate default
described in §1, not an omission; the cost of the scan is the price of keeping
editorial opinion derived and publication one-way.
