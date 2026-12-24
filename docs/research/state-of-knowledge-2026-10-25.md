# Where we are — a state of knowledge, 2026-10-25

*Ordered by the director as a side task; audience: the maintainer. Ground of record: the
dogfood cosmos (`target/kb-dogfood/cosmos.edn`), read **read-only through the MCP surface**,
plus `missions/workstreams/` and `docs/`. Every corpus claim below cites the topos it was read
at, taken from a response; every document claim cites its file. Nothing was written to any
cosmos: the examination ran against a frozen copy (why, and what it cost, is at the end).*

## How this was read, and what "now" means

The corpus is **13,235 pieces**: 12,921 `:block`, 155 `:syntagma`, 147 `:source`, 10
`:methexis`, 2 `:payload`, joined by **323 syndesmoi**, with **13,235 vectors** and the vector
tier reporting `:ok`. It has **two authors** — `example/kb-dogfood-loop` and, since today,
`example/omp-director` — and it serves two models: Ollama's `nomic-embed-text@unpinned`
and the bundled `bge-small-en-v1.5@512990a6…` (384 dims, 512-token context, a measured
no-confident-match floor of 0.7). `kb_stats` printed this in **6.9 s and 1,450 bytes**; that
cheapness is the point of an inventory that is itself part of the product.

"Now" needs saying carefully, because the store and the tree are not the same moment. The
docs layer last read the tree at **`85414db`, RUN END 2026-10-19T19:23:58** (the cycle-6 run:
six layers exit=0, census 13,233, zero stale documents). Mission records were last written
2026-10-19 23:05; `docs/ROADMAP.md` is v9, 2026-10-18. Since then the repository made **174
commits on 10-18, 60 on 10-19, zero on 10-20…10-24, and 15 today** — so the corpus is a
six-day-old photograph of a system that paused and then moved again this afternoon, by exactly
two hand-authored pieces (below). Anything the corpus says about the last six days is, by
construction, wrong or absent; anything it says about the 10-19 tree is evidence, not memory.

## What the corpus knows

**It knows what it is.** The deepest, most cross-referenced strand is addressing: a block of
`mcp.clj` describes `kb_hyle_get` as *"Fetch one piece of hyle by its topos (deep link /
content address)"* (`9a2c202e35979d7483a603a63b80de0d713f328f7067a7a2b5d5efb61ca1ce0b`), the
identity design doc carries the grants/possession model
(`b59517b3a411821dc3d814e30146f74456334a56fa94c6c9055d797a836445c1`), and `cosmos.clj`
appears beside them (`f8094bc65323f84172b7816a4d948737c5ae234cd747945003bcf06ccf24eb85`). A
question shaped as *"how is a piece addressed in the cosmos"* answered with those three, none
of them a summary document: the corpus retrieves the implementation.

**It knows the federation layer.** *"koine cross-cosmos federation resolve"* returns the
permission-granularity design
(`f909cfae7b0af3872e157b82a26cc20483c9cdf87f2ea50d3e8a34c5dadeedc2`) whose snippet names
traversal and outward answers, and the roadmap's own account of the koine arc
(`52dc75bfbbb7eeb5b8397b990607fc13ec477547e7597f97c81ab476e5168e5d`).

**It knows its own vocabulary.** The glossary entry for `knowledgebase.anagnosis` — *"the
document-INGESTION layer"* — is the single hit for *"anagnosis ingestion formats provenance"*
(`0f9e0976dd52424f9d9834f6bacb5dc022dbae3a78c06561ba707975e7bb1755`). That one hit is flattering
and misleading at once: the corpus holds far more about ingestion, but the query's five terms
are ANDed, and only that block contains all of them.

**It knows the retrieval surface's traps.** This is the most striking find. A query about why
hybrid fuses the legs returns the handoff log
(`a5d5ab72e4740dc481f51e444272a040d0dbc6ed67b0a8644a189f0892f8a5e6`), whose text says it
plainly: *"Hybrid fuses the INTERSECTION, so it can return 0 hits while both legs have hits
(documented so an agent can tell it from a bug)."* The corpus had already written down the
mechanism I re-measured on BEIR on 10-19; what the measurement adds is magnitude — at k=10 on
SciFact, semantic 0.7118 vs hybrid 0.7120 nDCG with 298 of 300 queries identical, and on
NFCorpus 0.3380 vs 0.3269 with 47 better and 60 worse. The corpus knows the shape of the trap;
the tree now knows its size. (Neither the size nor the note carrying it is in the store: the
docs layer read the tree before that commit existed — the F25 class, stated rather than
hidden.)

**It knows the vector tier's failure modes.** *"what went wrong with the vector tier"* returns
the adversarial probes (`16aee94e0456d4c171c7389d40536de7c31097f03429848c11825953db9a9f89`) and
four blocks of the vector-tier review, the first of which reads: *"The barrier now REFUSES a
changed present vector"* (`60cf99b7f4895cb9e3a1e3d652f064f7beeb17f6b7478fc12e8bf93a75a19b99`).
That is the F25 repair, described at the layer where it lives.

**It knows how it works on itself.** *"how are findings and incidents recorded"* returns the
rule: *"Findings are obligations, each with a repro"*
(`8e9ecd920f4276f2063193b9b493cafad4f2fd739c592cb9eea5cd4143d9b9d1`). This is the corpus
describing the practice that produced it — the loop's own method as a retrievable claim.

**It knows its embedding decision.** The hybrid query *"retrieval quality measurement nDCG"*
answers with the embedding-backends decision input
(`0fc809e767a4772233ff587b02df49ea90b7db6303df2f6cff679eed7b546b8e`), whose snippet says *"The
retrieval-quality comparison §7.1 deferred has now been run"* — a pointer the tree has since
fulfilled with numbers the store does not carry.

**What it knows thinly is structure.** 323 syndesmoi and 10 methexeis over 13,235 pieces is
not a knowledge graph; it is a document store with a curated spine. The Xanadu promise is
about *linkage*, and the corpus is, today, mostly text it can rank.

## What it contradicts

**Four contradictions, each measurable, none of them a crisis.**

**1. The composition is one revision behind its own record.** `docs/DOGFOOD.md` §1 and
`missions/workstreams/SPEC.md` both state **13,233** (12,920 / 154 / 147 / 10 / 2). The store
holds **13,235** (12,921 / 155 / 147 / 10 / 2). The delta is not drift: it is two pieces
admitted at **2026-10-25T16:44:47.999Z** by a second author — the block
`4037a494aee102c9bae0d40890254934113eee945f5e81d720c4de45278c19a6` (the multi-write-safety
note) and its arrangement
`0370b9d0144431e4a0a8984f2e542474538ec12074ca7eb9aee75d0ed0a74856`. So the derived store is
no longer purely the cycle-6 build product; an authored piece lives in it. DOGFOOD §8's F47
rule says exactly what happens next: *anything written into this store has a lifetime of one
rebuild* — and the note's text is safely in git
(`docs/research/multi-write-safety-note.md`), so nothing is at risk, but the next rebuild will
make the corpus disagree with the tree again, in the other direction. The lesson is not "the
numbers are wrong"; it is that **a derived store's composition is an instant, and both the
doc and the store were right about different instants.**

Two riders, so this record is not read as a licence. **First, both pieces landing is not
evidence that concurrent writes are safe.** Nothing in the store says which process wrote at
16:44:47.999Z or whether `KB_CAS=1` was on: decoded from the data, a derived-store write has no
author of record (the F51 class), and CAS is precisely what turns a second concurrent writer's
lost write into a visible `:conflict` rather than a silent success. "Both are present" is a
statement about this one write, not about the next two. **Second, the sidecar's own mtime is
16:46:37 — 1 m 50 s later — and whether that is the same run's persist or a second process is
not established** by anything this examination could read; the timestamps bound the sequence,
they do not name the writers.

**2. "Read-only" is a claim about pieces, not about files.** `kb_ask`'s own tool description in
`mcp.clj` ends *"Read-only; no mutation."* Today's note measures the other half: a semantic
`kb_ask`/`kb_search` warms up to 250 missing vectors per call and **rewrites the derived
sidecar** as a side effect. Both statements are true at their own layer, and the gap between
them is the one an operator needs: a monitor that reads semantically is a **writer of derived
data**, and during a bulk ingest it will fight the writer for the same files. This is why the
examination you are reading ran on a copy.

**3. Absence of a hit is not absence from the corpus.** The lexical leg ANDs every term. Asked
*"enfilade structural sharing persistent tree"* it returned **0 hits**, and so did
*"embedding model bundled ONNX quantization"*. Single-term controls show why: `enfilade` hits
three blocks (`f125c7269633fa68237fdab0baf2c0fb349747db26762da3b194f5fcdb4b789c`), `ONNX` hits
three (`e1759f6b11b731fd3afb15ac5ebb381c35db6138577cc93c9c1f8151d8382765`), `structural
sharing` hits three (`c923c9838ec77af0519cb29e06b0f3a38e20189916bc997c308a983d54cf19e3`), and
`persistent tree` hits two
(`92e0da740594f95ca0a757a923d168a0d77943acd4795812eb28fedfbb2eac8d`); only `quantization`
returns nothing at all. The zero-hit answers were the query's shape, not the corpus's
ignorance — the same distinction as the truncated-read rule, one layer up.

**4. A document's copy can predate the fix it describes.** Today's records pass reversed four
doc sentences about a typed refusal (`0197970`, `6e40bed`) and moved two facade anchors
(`16a79e5`). The store's copies were read at `85414db` on 10-19, so they still carry the
pre-reversal wording — *inference from the run's own dates*, not from a query result: I did ask
(`kb_similar limit threshold`) and it returns the code and catalogue blocks, not the records
reversal, but a hit set cannot prove which revision of a sentence a block holds, so the dates
are the evidence here, not the search. State it as what it is: **the corpus is authoritative about its tree, never
about the current one.**

## What it cannot answer yet

**The personal-cosmos work.** *"personal book library reading cosmos"* returns nothing. A
three-term control, *"personal book library"*, returns exactly one hit — and it is Nelson's 1965
paper, block `4dfa44eb264a1cfb528d7e35d26fbf0255e8a3c1806db1da5daadcfbe724ca71`, whose snippet
is *"any given book of his library"*. A lexical coincidence, not knowledge. The corpus was
built before the probe existed; today's book sample, its driver
(`scripts/user_cosmos_probe.clj`, 529 lines) and its multi-write findings are in git and on the
board, not in the dogfood store.

**The six-day gap.** Zero commits on 10-20…10-24. The 15 commits of 10-25 — the `kb_similar`
typed refusals (`a229c80`), the records reversals, the user-cosmos driver, the multi-write note
— are outside the corpus except the two pieces noted above. A question about today's work is
answered by the tree, not by the graph.

**Its own newest measurement.** The BEIR note (`docs/research/retrieval-quality-2026-10-19.md`)
is not in the store; the store's answer to a quality question is the older material: the
benchmark-sources description of the harness
(`9d6395f16ed5e4d7f7361637f4a03f71fcca7df26ec6e70fdc04274293352d6c`) and the handoff log's
*"7 hits across 300 queries (nDCG@10 …)"*
(`0bee6f21d1f2ca093bcc0c48412274e3c11ee89fabef81e772721ffcd355e77e`).

**Queries tried and found nothing:** `enfilade structural sharing persistent tree`, `embedding
model bundled ONNX quantization`, `personal book library reading cosmos`, `retrieval quality
hybrid semantic measured`. The controls that separate "the corpus lacks it" from "the query
ANDed it away" are named in contradiction 3.

## Where the effort stands

From the mission surface (last written 10-19, so this is that day's state plus today's
commits): nine slices; at `a67a13a`-era readiness **01, 03, 04, 05, 06, 08 and 09 are ready**,
**07-bench is not-ready because no run exists** (its run is row-triggered, which is the specified
state), and **02-retrieval is not-ready until its newest contract item is judged** — a drop is
evidence, the verdict is the judge's, and that distinction cost the mission a reversal once
already. 10-dogfood was withdrawn when its directive was superseded to the kernel. The one item
the mission cannot close from inside is an authenticated GitHub runner for the CI container job
(`qitem-20261019171357`).

Open on the roadmap (v9, 10-18): the link path still materializes a `:span` piece for its ends
(R2), the render contract's second half (R5), F2d/F3, the scale work (streaming store, sharded
ANN), and `:demiourgos`'s successor. Today added product-shaped work rather than roadmap work:
one typed-refusal class closed (`kb_similar`), one probe driver, one safety note.

The honest summary of the *system* state: the framework is **ready, measured and quiet**; what
moved today was the **personal-cosmos** front, not the framework's own remaining items.

## What the next building phase should target

**1. Make freshness a budgeted step, not an accident.** The corpus is six days behind and one
rebuild away from erasing today's two pieces. A rebuild is cheap (the cycle-6 record: layers in
~2 minutes, `--rebuild` ≈ 4 s, warm through the durable tier) and the machinery is now honest
about itself (F50's tier-boot, F51's barrier line). The missing piece is policy: state, at each
landing, whether the store is current, and re-run the loop after any identity/ingest change —
otherwise every "state of knowledge" essay has to open with a date caveat like this one's.

**2. Settle the retrieval default with the numbers now in hand.** For questions, `semantic` is
the answer (0.7118 SciFact / 0.3380 NFCorpus), `hybrid` is semantic's set reordered and
measurably no better (−0.0112 NFCorpus), and `lexical` is a precision tool that ANDs itself to
zero on natural language (7 hits across 300 SciFact queries). The corpus itself already warns
that hybrid intersects. Two decisions follow: make the *question* path default to semantic, and
if hybrid is to earn its latency, change the fusion's **domain** to a weighted union and re-run
the same harness — weights alone cannot lift a ceiling set by an intersection.

**3. Close the catalogue's ingestion gap — `kb_ingest`.** DOGFOOD §8 names it: *"the ingest
steps are the exception, and they are a gap in the catalogue… the honest end state is a
`kb_ingest` tool taking a corpus descriptor (root, glob, uri prefix, licence, author)."* Today's
personal-cosmos work needed a **529-line driver** to admit a sample of eight books. For a user
who wants their library in a cosmos, that is the difference between a product and a build
script, and it is the single highest-leverage item on this list.

**4. Own multi-writer safety under the surface.** Today's note states the current discipline
(one writer per store, `KB_CAS=1` for multi-writer, barrier cadence owned by the writer, a
monitor is a second writer) and the product goal (the user reads and writes at will, the layer
handles conflict). The measured asymmetry is stark: without CAS a concurrent post loses a write
**silently**; with CAS it lands or refuses with `:conflict`. The next phase should move that
from a rule people follow to a property the surface enforces.

**5. Give scale a number before it is a problem.** The first semantic query after a cold boot
cost **562 s** at 13k nodes (F19), 50 ms afterwards; 13,235 vectors is already at the edge of
what one process should hold without streaming or sharding. The roadmap has both; what is
missing is a threshold — the corpus size or latency at which the simple path stops being honest.

## Cost of this examination

Measured, not estimated, except where marked.

| What | Calls | Wall | Bytes returned / read |
|---|---|---|---|
| `kb_stats` (one CLI boot) | 1 | 6.9 s | 1,450 B |
| `kb_ask` ×10 (6 lexical, 3 semantic, 1 hybrid; limit 5), one stdio boot | 10 | **505.8 s** (first semantic paid ANN work) | 41,899 B |
| `kb_ask` ×6 lexical controls, one boot | 6 | 6.9 s | 15,853 B |
| `kb_ask` ×3 lexical (defect + measurement checks), one boot | 3 | 6.6 s | 7,177 B |
| `kb_by_author` ×1, one boot | 1 | 6.9 s | 124 B |
| `kb_hyle_get` ×2, one boot | 2 | 7.3 s | ≈2.4 KB (one piece read in full, one header) |
| **Surface total** | **23** | **≈541 s** (9.0 min) across 5 stdio boots + 1 CLI boot | **≈70 KB** |

Documents read (whole or in ranges): `target/essay-goal.md` 2,092 B; `missions/workstreams/NOTES.md`
17,042; mission `SPEC.md` 6,669; mission `PROGRESS.md` 32,363; `docs/research/multi-write-safety-note.md`
2,039; `docs/DOGFOOD.md` ranges 18,576; `docs/ROADMAP.md` range 2,285; commit logs and probes
≈6,000 → **≈87 KB**. Total read ≈ **157 KB ≈ 39k tokens at 4 B/token (estimate; the tokenizer
was not measured)**. Writing this essay is a further ~9 KB.

Non-token costs worth naming: copying the store and sidecar to a frozen snapshot is **176.9 MB**
of I/O, and it is the price of reading safely. Wasted work, recorded rather than hidden: one
stdio batch ran as a REPL because the shell was left in `/tmp` (3 s, no data), and two CLI
probes exited 2 on `--query` before the positional form was read (3.2 s). Both were caught by
their output, not by assumption.

Wall time, measured: **13 minutes** from the queue claim (`2026-10-25T16:48:52Z`) to this
document's first draft (`17:02:07Z`) — reads, five surface sessions and analysis together, of
which the semantic batch alone is 8.4 minutes. The commit follows the draft.
