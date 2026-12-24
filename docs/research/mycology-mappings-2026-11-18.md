# Mycology → Hartig: five mappings, read against the biology

**Seat:** `research-cosmos-researcher@knowledgebase` · **Date:** 2026-11-18
**Rows:** `qitem-20261118133739-412b20e583b5711f` (live; supersedes the canceled
`qitem-20261118133356-56e3b5e7ac9d6a6c`)
**Feeds:** open design row `3c26755d` — the sclerotium mapping amendment to `docs/research/hartig-design.md`

This note answers one question: **for each row of the design's fungus → Hartig table
(`docs/research/hartig-design.md:27-34`), does the biology support the mapping, is the
mapping ornamental, or does the biology contradict it?** The biology is quoted from
admitted pieces in a dedicated research cosmos; the design rows were read from the file
because the graph does not carry them (finding F5). Every address below was taken from a
response, never computed here.

## 0. Instrument and corpus composition (read this before any number below)

Census line, run first, verbatim:

```
CENSUS base=a3be4c8 pieces=13235 syntagmata=155 sources=147 {:code 60, :epicintel 20, :external 3, :kb-docs 64} grants=0
```

- `base=a3be4c8` is the **tree's** revision, not the store's build revision (`HEAD` at the
  time of writing: `a3be4c8`).
- Store: `target/kb-dogfood/cosmos.edn`, **12,932,965 bytes**, mtime **2026-10-25 17:44:49
  +0100**. The mtime is a week older than this session, so the store was **not** mid-rebuild
  while I read it. No other session was writing it during these reads.
- `grants=0` — no in-force `:grant` piece, so anonymous reads stayed open. (The census
  count is a horizon reading, not a statistic.)
- **Research store:** `target/hartig-mycology/cosmos.edn`, created this session with
  `bin/cosmos init target/hartig-mycology`, **43,439 bytes**, mtime **2026-11-18 14:37:29
  +0100**, `verify` → `{:status :ok, :verified true, :hyle 50}`. Registry entry (read from
  `~/.config/kosmos/cosmoi.edn`):
  `9ced9043e8ebabeaf317923a4cb4952599421b837a48fb73316df5ec024be960 → target/hartig-mycology/cosmos.edn`.
- **Research-store stats** (`bin/cosmos stats`):
  `{:topos 50, :by-kind {:mapping 10, :fact 20, :methexis 19, :syntagma 1}, :link-arcs 19,
  :methexeis 19, :authors 1, :author-sample ["example/research-cosmos-researcher"]}`.
  The mismatch between 10 mappings and the 5 rows of the mapping table is finding F3.

**Finding 0 (instrument):** both stores were stable throughout. Nothing below was taken
in a rebuild window.

## 1. What the surface could and could not answer

The task's premise was that the dogfood and user corpora hold essentially no mycology, so
the biology had to be **gathered and admitted** rather than looked up. That held, with one
correction to the premise: the graph could not supply the biology, and it also could not
supply **the design rows being tested**.

Queries against `target/kb-dogfood/cosmos.edn`, all `--mode lexical` (a semantic read on a
working store fills and persists the vector tier — deliberately avoided; see the 15:39:26
inquiry), each returned **zero hits**:

| query | leg | hits |
|---|---|---|
| `Hartig` | lexical | 0 |
| `mycology` | lexical | 0 |
| `fungus` | lexical | 0 |
| `fungal` | lexical | 0 |
| `hyphae` | lexical | 0 |
| `sclerotize` | lexical | 0 |
| `Hartig operation` | lexical | 0 |

So the census's `:kb-docs 64` layer does **not** contain `docs/research/hartig-design.md` in
a form the lexical leg reaches. I did not page the whole `:kb-docs` layer to find out what it
does contain — that is a gap, recorded in §7.

Against `target/user-cosmos/cosmos.edn` the single mycological hit is the one the row
predicted, and it is not biology:

- `search "truffle"` → one hit, `d10474c7c187149ffd99e17d15e69f18c1656c571b7423546abc53dc7849eb26`,
  snippet: `"… in the case of the truffle, a tree, a fly, and a pig. These combinations are ne…"` —
  Deleuze & Guattari, *A Thousand Plateaus*, `:kind :block`.
- **Window note (the truncated-read rule):** my first `get` of that topos printed only the
  **tail** of a long block (the becoming-animal passage from the same book), and I nearly
  recorded the address as wrong. The lexical snippet is what confirms it holds the
  truffle/tree/fly/pig sentence. A `get` that shows one window is not a statement about the
  whole value.

## 2. Method: the exact calls

All mutations went to the research store only. Reads of the dogfood and user stores were
lexical `search` and `get` (no semantic leg, no materialize).

| call | target | result |
|---|---|---|
| `bin/cosmos init target/hartig-mycology` | new store | key minted, registry entry written, `:hyle 0` |
| `kb_admit` × 20 (fact) | research store | 20 `:fact` pieces, one per sourced claim |
| `kb_transclude` × 19 | research store | 19 `:methexis` pieces, each `"<topos>@<off>.<len>"` over its source's quoted bytes |
| `kb_admit` × 10 (mapping) | research store | 10 `:mapping` pieces — **two sets of five**, see F3 |
| `kb_compose` | research store | `35a77b0b8e1a29d5646751c0c4f1db39db89cb329fc62741a435dab2c95c828d` |
| `kb_cite` | that document | **30 rows** (positions 0–29) |
| `bin/cosmos verify` | research store | `{:status :ok, :verified true, :hyle 50}` |

The fact payloads carry `claim:`, `quote:`, `source:` (the URI) and `retrieved:`; the
provenance carries `:uri`, `:retrieved-at 2026-11-18T13:40:00Z`, `:work` and
`:retrieved-by`. Quotes are the authors' words, retrieved this session; **the source articles
were not re-read at mapping time** — a claim's fidelity to its source is only as good as the
quote, which is why F1 matters.

## 3. The fact layer: 20 pieces, 19 inside the document

`page --n 60` over the research store returned every piece with its payload. The 19 facts
the document cites, plus one orphan (F3b):

| id | topos | claim (condensed) | work / source |
|---|---|---|---|
| M1 | `5b71d1099e4df94d41212133d1bb1d30ea573d8d47e63d351cc228db92e8b359` | hyphae extend by tip growth via localized polar secretion | Fricker et al. 2017, PMC11687498 |
| M2 | `7e144a2bfb38ce799263e3b8e02e9693fdc458bebcea2fb95005f634375d3249` | foraging spans dense slow fronts ↔ sparse fast systems (phalanx/guerrilla) | same |
| M3 | `dda9422e603851e78741f6b0a903870dae28513bc144b02e1b23fac5354f2a6c` | connecting cords thicken; non-connecting mycelium dies back | same |
| M4 | `e4202e986130eba80044e705e3c443e671deede940903b59c5ff076fb622651a` | to change shape a mycelium auto-digests and reallocates | Fukasawa 2025, jstage 74/2/215 |
| A1 | `a45ee1bee9afe12311da15fdc54bca1171d5eebba09961fc39a1c591e2978eb9` | compatible genotypes → viable heterokaryons, indistinguishable from homokaryon | Daskalov et al. 2016, microbiolspec |
| A2 | `d094b56e1f8e11eeb84c327ea36cdf81222c331921ca2a1a008612481f4526d5` | incompatible fusion → compartmentation + programmed cell death | same |
| A3 | `78f04a27d7d5e5bba4a3fe0953e1d89f3f521958d5e51c4c6a13c32176ed6e54` | ONE `het` locus difference suffices for inhibition, compartmentation, death | Glass & Kaneko 2003, EC 2:1 |
| A4 | `58facc02ea634ecad51e6f1a2e72ec55acacfb268598cb066590eedffd676a81` | vegetative incompatibility is a defence against genome exploitation/mycoparasitism | Daskalov et al. 2016 |
| S1 | `071a2929e88169a335ebb3fb8fbd8a96ca26a6136bfc48fc25b28b44fc917d4d` | sclerotium = rind of thickened pigmented cells over interwoven hyphae; cortex/medulla often discernible | Willetts 1971, Biol. Rev. |
| S2 | `227cef40efe7957fd8461a8f2c45fca150c3640506042ae6fe33654c0c81e4aa` | reserve depletion → loss of resistance (dormancy is reserve-backed) | Willetts 1971 |
| S3 | `46c0d43dd46e78bc6974fc2abc75072ba76d2636846a414da708f71dd64edef9` | germination is carpogenic (apothecia/ascospores) or myceliogenic (hyphae) | Bolton, Thomma & Nelson |
| S4 | `c1b8dd70407c592b225d43eef76c185d32eac00d6fbd579694d1d645bca9c544` | sclerotial longevity is species- and condition-dependent | Bregnard et al. 2026, mSystems |
| S5 | `da624f0659780bf02b60e4c4b3a8c3e941e68bd2392196aa70e90b8f93fb53cb` | ergot sclerotia need 4–8 weeks near 0 °C vernalization | Ergot review, PMC4379517 |
| F1 | `eaa3bf5fc1be6731713f041853c6584695da294757e4835bdd7f8aacc6359beb` | truffles are hypogeous (belowground) relatives of cup fungi | Trappe & Castellano |
| F2 | `ddefa31880d3fbf6d5d14f31819f8d5f3ab1833ec9284d117123302020dc5581` | truffle = ascocarp (ascoma) formed by *Tuber* | TuberID glossary (CNR-IBBR) |
| F3 | `800f9ce94b759afa0db16200c45db359b796367702c8a969c678d4a0fca39d18` | animal passage: flesh digested, spores pass unharmed, defecated, germinate | Trappe & Claridge, Sci. Am. 2010 |
| F4 | `e5faaec46abd15cb248b07e958f00d7ce371af2c2afca265c838dfee786e5918` | *Elaphomyces* ascomata are hypogeous and a large fruiting biomass | Paz et al. 2017, Persoonia |
| Q1 | `e00e363b38c2366ca72abe2d7126991bc68ad6e02956c16c1647b73f6a8cfbf3` | quorum signal accumulates with population; a threshold triggers the response | Albuquerque & Casadevall 2012 |
| Q2 | `d080d6b890fa944f1d4f1f8c476657f471d63fc0ffb79b0db5c1df777a69bae3` | inoculum-size effects on morphology are documented, mechanism mostly unknown | "Talking to Themselves", PMC1459667 |
| F3b | `6e258e99d5adbc068381f1c22d4ed185e01560cb5ce79f2c6f176e364863c5ca` | a ripening truffle emits an odor advertising it to animals | Trappe & Claridge (orphan; not in the document) |

The document also carries 19 `:methexis` pieces — one per cited fact, each a byte extent over
its source's `quote:` line. Their addresses are in §4 beside the quotes that matter here;
the full set is in `kb_cite 35a77b0b…` positions 3, 7, 12, 17, 23, 28 and the rest of the
manifest.

## 4. Biology, as quoted extents

Each block is the `:text` a `kb_cite`/`render` response returned for that extent, with the
extent's own address. These are the only biological statements this note treats as
evidence.

**Sclerotium anatomy (S1, extent `071a2929…@164.206`):**

> The majority of sclerotia consist of an outer layer of thickened, close-fitting, often
> pigmented cells that form a rind over a tissue of closely interwoven hyphae. A cortex and
> medulla is often discernible.

**Dormancy is reserve-backed (S2, fact `227cef40…`; quote is the extent):**

> Depletion of food reserves results in loss of resistance to environmental factors.

**Germination is two-mode (S3):**

> Sclerotia of S. sclerotiorum can germinate in two ways: carpogenically to form apothecia
> from which ascospores are liberated, or myceliogenically to produce hyphae

**Ergot's dormancy break (S5, extent `da624f06…@162.88`):**

> The sclerotia need a vernalization period of 4–8 weeks near 0°C to overcome dormancy.

**Incompatible fusion kills the fused cell (A2, extent `d094b56e…@149.206`):**

> heterokaryotic cells resulting from the fusion of incompatible genotypes are rapidly
> compartmentalized and undergo a programmed cell death (PCD) reaction, termed heterokaryon
> (or vegetative) incompatibility

**One locus is enough (A3):**

> A genetic difference at a het locus (either allelic or nonallelic) between two strains is
> sufficient to trigger growth inhibition, hyphal compartmentation, and death.

**Refusal is a defence (A4):**

> This reaction of nonself rejection, which is termed heterokaryon (or vegetative)
> incompatibility, is widespread in the fungal kingdom and acts as a defense mechanism
> against genome exploitation and mycoparasitism

**Truffle is a fruiting body, not a sclerotium (F2, extent `ddefa318…@131.47`):**

> Truffle | The ascocarp formed by Tuber species.

**Dispersal is passage through an animal (F3):**

> most of the flesh is digested, but the spores pass through unharmed and are defecated on
> the ground, where they can germinate if the conditions are right

**Quorum threshold (Q1, extent `e00e363b…@161.156`):**

> The concentration of these molecules increases proportionally to the population and, after
> reaching a critical threshold, a regulatory response is triggered

**Pruning follows connection (M3, extent `dda9422e…@180.180`):**

> When mycelium encounters a new resource, parts of the network connecting the original with
> the new resource aggregate to form mycelial cords, while nonconnecting mycelium dies back

**Tip growth (M1):**

> The mycelial network comprises individual hyphae ranging from about 2 to 20 μm in diameter
> that grow by tip expansion following highly localized polar secretion of wall materials

**Autodigestion and reallocation (M4):**

> If a fungus is to change its shape and behavior, it must auto-digest unnecessary components
> and transfer building blocks to newly important regions

## 5. The mapping table, verdict by verdict

Design rows are quoted by their line in `docs/research/hartig-design.md` (file instrument;
see F5 for why the graph could not supply them). Biology is cited by fact topos.

| design row | what the biology says | verdict | what the amendment should say |
|---|---|---|---|
| **Foraging → Hyphae** (`:28`) | M2: outgrowth ranges from slow dense fronts "unlikely to miss new resources" to sparse fast systems. M3: connecting cords thicken, non-connecting mycelium **dies back**. M4: shape change requires **autodigestion** and reallocation. | **SUPPORTED**, with one correction | "Pruning is the analyst's economy of attention" is right in effect but wrong in agent: the organism prunes by **resource starvation and self-digestion**, not by a decision. Say the mechanism (M3, M4), not a metaphor of choice. |
| **Anastomosis → Fusion; "a link is confirmed twice or it is not a fact"** (`:30`) | A1: compatible genotypes fuse into viable heterokaryons indistinguishable from a homokaryon. A2: **incompatible** fusion is followed by compartmentation and programmed cell death. A3: one `het`-locus difference is sufficient to trigger it. A4: the rejection reaction is a **defence** against genome exploitation. | **CONTRADICTED as stated** | Fusion is not verification. It is **compatibility-gated exchange**: the network corroborates only between partners that pass a self/non-self test, and a failed test kills the fused cell rather than merely withholding confirmation. Hartig's `:collision`-means-present is a *union*; the biology's anastomosis is a *gated union with a lethal failure mode*. The row needs the gate, and the "confirmed twice" inference must be dropped or restated as "two independent threads that pass the compatibility test merge; two that do not are evidence of distinctness, not of error." |
| **Quorum & fruiting → Fruiting / publish past threshold** (`:33`) | Q1: signal accumulates in proportion to population; a critical threshold triggers a coordinated response. Q2: inoculum-size/density effects on morphology are documented across species, but the molecules and pathways are mostly unknown. | **SUPPORTED in shape**, unquantified | The threshold is real. But the biology offers **no unit** that maps to "evidence mass": quorum is a concentration of a diffusible molecule, and Q2 says the mechanism is largely unknown. The design should say "a threshold exists and is density-like", not "publish when the evidence mass supports it" as if mass were measurable. |
| **Sclerotia → Sclerotize** (`:34`, first half) | S1: the organ is a **rind** of thickened, pigmented cells over interwoven hyphae, with cortex and medulla often discernible. A sclerotium is condensed **existing** mycelium, not a new organism. | **SUPPORTED** | A content-addressed rind over a core payload follows the organ's layering. The manifest-digest recipe answers a real hazard: default identity digests the author, so one sealed body recorded by two agents would split into two addresses. |
| **"the core stays fungus-blind"** (same row) | S1: the medulla is **fungal tissue** — the inside of a sclerotium is not a foreign body. | **ORNAMENTAL** | Keep it out of the biology column. It is an engineering property of the store (the core does not interpret payload kinds), not a fact about the organ. |
| **Dormancy belongs to the body** (`:34`, second half) | S2: reserve depletion → loss of resistance; dormancy is reserve-backed. S4: longevity is species- and condition-dependent. S5: ergot needs 4–8 weeks near 0 °C to break dormancy. | **SUPPORTED; the design's decision is biologically correct** | Dormancy is a property of the **body** (its reserves, its species, its temperature history), not a state the environment assigns. A store that answers "not found" is truthful; only a holder that can resolve the address against a seal index can say "dormant". No core `:dormant` flag. |
| **Germinate → replay through `kb_admit`; identical content mints identical topoi** (`:34`) | S3: germination is carpogenic (apothecia/ascospores) or myceliogenic (hyphae). Either way the new growth is **new tissue of the same genotype**, not the old tissue resumed. | **SUPPORTED at genotype level; CONTRADICTED if read as "same body"** | Content identity is **stronger** than biological identity: identical payloads mint identical topoi, where the fungus gives only "same genome, new growth". Say that plainly. "A rotted seal surfaces as the collision guard" is ornamental: a dead sclerotium simply fails to germinate; it does not collide. |
| **Fruiting body → syntagma/render** (design row `:33`) | F2: a truffle is an **ascocarp (ascoma)** formed by *Tuber* — an organ for presenting spores. F1/F3/F4/F3b: hypogeous, animal-dispersed, odor-advertised, large fruiting biomass. | **SUPPORTED** | An ascoma is a differentiated organ whose function is to present content; a syntagma is a differentiated arrangement whose function is to present content. The mapping is structural, not metaphorical. |
| **Spores → `kb_share` export + koine refs** (this note's extension of `:34`, not itself a design row) | F3: spores pass through an animal unharmed and germinate elsewhere — a propagule that grows into a **new individual**. A cross-cosmos ref points at the **same** content in another cosmos. | **CONTRADICTED as one row** | Split it. **Export and re-import** (re-admit; identical topoi) is the spore. A **koine ref** is not: it is a pointer to the same body, with no new individual. Merging the two hides the difference the design is trying to name. |
| **Truffle = sclerotium?** (not a design row; a caution to close) | F2: truffle is an ascoma, **not** a sclerotium; F4 shows *Elaphomyces* ascomata likewise. | **CONTRADICTED** | Do not let "truffle" stand as a second sclerotium example. It is the **fruiting-body** case, and it belongs beside Fruiting, not Case custody. |

**Net:** of the design's compound sclerotium row, the biology supports the **rind/medulla
layering**, the **body-owned dormancy**, and **replay-as-germination**; it rejects the
**"core stays fungus-blind"** clause as ornamental and rejects **"same body"** as a reading of
germination. The anastomosis row needs the **compatibility gate and its lethal failure mode**
before it can be cited as corroboration. The spore row must be **split**.

## 6. Findings about the instrument and the store

### F1 — Eleven of twenty fact pieces assert more than their own quote carries

This is the citation-rot class, inside the layer this note was about to trust. A `quote:` is
the evidence; a `claim:` that adds material the quote does not contain is a claim the store
**cannot** support at that address, however true it may be of the source. Counted from the
20 payloads in §3:

| fact | what the claim adds beyond the quote |
|---|---|
| `227cef40…` | "survive adverse conditions **for long periods**"; "reserve-backed, not unconditional" — quote covers only depletion→loss of resistance |
| `5b71d109…` | "**vesicles carried by microtubules and actin**" — absent from the quote |
| `7e144a2b…` | the terms **phalanx/guerrilla** and "biomass allocation as the trade-off" — quote only says the continuum of outgrowth patterns |
| `a45ee1be…` | "**cell fusion occurs both within a colony and between genetically distinct colonies**" — quote covers only the compatible-heterokaryon outcome |
| `c1b8dd70…` | "**from under 12 months to 20 years**" — the quote says only "highly variable" |
| `d080d6b8…` | "**across species**" and "molecules and pathways are mostly unknown" — quote reports one species (*Ceratocystis ulmi*) |
| `da624f06…` | "**overwinter**", "stromata bearing perithecia that release ascospores" — quote covers only the vernalization requirement |
| `dda9422e…` | "**short-range foragers reallocate biomass rapidly and extensively**" — quote covers cords thickening and die-back |
| `e4202e98…` | "**the regulation of that process is unresolved**" — absent from the quote |
| `e5faaec4…` | "**important feeding resource for wild mammals**", "some overwinter and mature the following year" — quote covers hypogeous ascomata and fruiting biomass |
| `eaa3bf5f…` | "**spore dispersal depends on animals**" — quote calls truffles belowground relatives of cup fungi |

Nine facts keep claim ≈ quote: `071a2929`, `46c0d43d`, `58facc02`, `6e258e99`, `78f04a27`,
`800f9ce9`, `d094b56e`, `ddefa318`, `e00e363b`.

"Overreach" is not "false": several added clauses are probably correct for the cited work.
It means **the pieces would not survive the audit this repo ran in `e097832`** — a reader
checking the claim against the admitted extent finds the extent silent. Every mapping verdict
above therefore rests only on the quoted half. The repair (widen the quote, or trim the
claim) is a write to this store, which this seat's posture does not permit; it is handed off
in §8.

### F2 — Two author labels for one seat's work

The live row names the author `example/omp-researcher`. The 50 pieces actually carry
`:demiourgos {:name "example/research-cosmos-researcher"}` — the seat's own label, and
`stats` reports exactly one author, `["example/research-cosmos-researcher"]`. Nothing
was re-attributed, and nothing here should be read as if it had been: the row's label and the
store's label differ, and the store is the authority for what was admitted.

### F3 — The store holds 10 mapping pieces for 5 mapping rows, plus one orphan fact

`stats` says `{:mapping 10, :fact 20}`; the document cites 5 mappings and 19 facts. The
document (`35a77b0b…`) uses:

`a5c53d48…` (SCLEROTIUM), `031a0903…` (SCLEROTIZE), `6404c9ec…` (DORMANCY),
`6a534d5d…` (GERMINATE), `282b33d7…` (FRUITING/SPORES).

Unreferenced by the document: an earlier five-mapping set —
`4ef00ddb04f78dba609bb583c8b4bba848fd7c298a042ad0fcc7ce85b6387eeb`,
`b4891b31ec2650590bbf159d3fda2535acab2927c326c1bb3de2c4ab6e98adb2`,
`7d91ba61b545f89aec4c246c6713ff114c04b082453284606347342c941da995`,
`12dd7076e6a51e8e891a460f0c71659dfe4b5081f6e6f8a336e3756ea1713307`,
`b556646ea71414db6ad376b85ac705639edb0c9c676e68d64dc5f94138e2b2c3` — plus the fact
`6e258e99…` (ripe-truffle odor). The first set's texts are near-duplicates with different
wording; a second composition run admitted the revised set and left the first in place. The
document is not ambiguous — it cites one set — but a reader who pages the store will see ten
mappings and should know five are superseded drafts. No deletion was attempted (read-only
seat).

### F4 — The lexical leg does not stem, and the design's vocabulary is not the store's

- In the research store, `search "hypha"` → **0 hits**; `search "hyphae"` → hits. One letter,
  different answer.
- `search "anastomosis"` → **0 hits**, although the concept is present under A1/A2/A3/A4 as
  "cell fusion" / "heterokaryon". The design's own term is the one the store cannot find.
- `search "mycelium"` → hits (M1/M2/M3); `search "sclerotium"` → hits (S1/mapping pieces).

So a reader searching for the design's words ("anastomosis", "phalanx", "guerrilla") will
conclude the store is empty when it is not. Use the store's words ("cell fusion",
"heterokaryon", "foraging"), or fix the claim layer in F1 so the terms appear.

### F5 — The design rows are not in the dogfood graph

Seven lexical queries against `target/kb-dogfood/cosmos.edn` (§1) returned zero hits, so
`hartig-design.md:27-34` was read **from the file**, not cited from the graph. That is the
one place this note's instrument is the filesystem; every biological statement is a graph
extent. The census's `:kb-docs 64` layer is therefore not (or not lexically) the docs corpus
a reader would expect.

### F6 — The only user-cosmos "truffle" hit is Deleuze, and my first read of it was a tail

`d10474c7…` is a `:block` of *A Thousand Plateaus* ("the truffle, a tree, a fly, and a pig").
Additional lexical queries against the user store — `mycorrhiza` 0, `sclerotium` 0, `fungi`
incidental hits only (a biography, a novel: "with the poisonous fungi", "mutate into a
mushroom") — confirm the row's premise: **there is no mycology in the user library.** My
first `get` of `d10474c7…` printed only the block's tail (the becoming-animal passage) and
would have supported a false "wrong address" finding; the lexical snippet corrected it. The
window a read went through is part of the evidence (§4's rule, applied to myself).

## 7. Gaps — what I could not determine, and the queries I tried

1. **Fidelity of each claim to its source article.** I have the quotes and their URIs; I did
   not re-fetch the articles at mapping time. `get`/`cite` on the store can show what was
   admitted (`quote:`), never whether the admission was faithful. Queries: the 20 `get`
   calls in §3; no fetch call was made.
2. **What the `:kb-docs 64` layer actually contains.** Zero lexical hits for `Hartig`,
   `mycology`, `fungus`, `fungal`, `hyphae`, `sclerotize`; I did not page all 64 pieces to
   enumerate them.
3. **The `network optimization` (Physarum) row** of the design table: no fact was admitted
   for it. I did not research slime-mould transport optimisation; the row is outside the
   four requested areas.
4. **The `extracellular digestion` row**: no fact admitted; not researched.
5. **The `nutrient memory` / habituation row**: no fact admitted; M3/M4 cover reallocation,
   not memory or habituation. Searched `mycelium` (hits M1–M3), `sclerotium` (S1); no
   memory-specific term was searched because no such fact exists to find.
6. **Whether "phalanx/guerrilla" is the cited paper's own vocabulary**: the quote does not
   contain the words (F1), so I cannot say the source uses them.
7. **Whether the note itself should be admitted as a piece.** The standing seat posture is
   read-only over the cosmos surface, so I did **not** call `kb_admit`/`kb_compose` for this
   note; the fact layer was already in the store from the admission pass. The deliverable is
   the repo file below, and the store's document is the one cited in §2.

## 8. Handoff

- **Design row `3c26755d`** (sclerotium mapping amendment) may cite: S1 for rind/medulla;
  S2/S4/S5 for body-owned dormancy; S3 for two-mode germination with the "same genotype, new
  growth" wording; F2 for truffle-as-ascoma; F3 for spore-as-passage. It must **not** cite
  the anastomosis row as "confirmed twice" without the compatibility gate (A1–A4).
- **Repair of F1** belongs to a seat allowed to write the research store: widen each quote to
  the sentence that carries the added clause, or trim the claim. Until then, treat the
  `claim:` line as a pointer, and the `quote:` line as the evidence.
- **Store layout:** the superseded five-mapping draft (F3) should be marked or removed by a
  writing seat; the document itself is unambiguous.
- The research cosmos is on disk at `target/hartig-mycology/cosmos.edn` with its registry
  entry, `verify` clean, 50 hyle.

## 9. Correction pass — 2026-11-19 (row `qitem-20261119115711-67f66bcc14e3c56c`)

The director ordered the store repaired to match §6. Pieces are immutable, so the repair is
**supersession**: each overclaiming fact keeps its address, and a corrected piece carries the
same quote with a claim the quote actually entails. Everything below was read back from the
surface; no address was computed here.

**Posture note.** This seat's standing text says read-only over the cosmos surface. The row
explicitly ordered the repair, so I performed it **confined to `target/hartig-mycology`**
(admit, link, transclude, compose, persist). I made **no write** to
`target/kb-dogfood/cosmos.edn` or `target/user-cosmos/cosmos.edn`; their reads stayed lexical
and non-materializing. If that exception is wrong, the store is additive and rebuildable from
this note's tables.

### 9.1 Corrected facts (before → after)

Each new piece keeps its predecessor's `quote:`, `source:` and `work:` byte-identical, and
adds `supersedes:`, `corrected:` and `omitted:` lines. `kb_link old → new` records the edge.

| id | old topos | corrected topos | corrected claim (now entailed by the quote) | dropped from the claim |
|---|---|---|---|---|
| S2 | `227cef40efe7957fd8461a8f2c45fca150c3640506042ae6fe33654c0c81e4aa` | `1cd6de26a9078a570103fc16c70657997d8813a685d819f825c11e30a55c1f3d` | Depletion of food reserves results in loss of resistance to environmental factors. | "survive for long periods"; "reserve-backed, not unconditional" |
| M1 | `5b71d1099e4df94d41212133d1bb1d30ea573d8d47e63d351cc228db92e8b359` | `51b66e01f71da6c07ee7b1a09a085a771b5ab1cde26a2cfbe87325538a6516b6` | Hyphae of the mycelial network are about 2-20 um in diameter and grow by tip expansion following highly localized polar secretion of wall materials. | vesicles, microtubules, actin |
| M2 | `7e144a2bfb38ce799263e3b8e02e9693fdc458bebcea2fb95005f634375d3249` | `df95e89747948c3face8e8818443d88d1e67527a19b5edb0d8ef3ca72216106b` | Mycelial outgrowth patterns range from slowly extending search fronts densely populated by hyphae, which are unlikely to miss new resources, to other patterns the admitted extent does not name. | phalanx/guerrilla; biomass allocation trade-off |
| A1 | `a45ee1bee9afe12311da15fdc54bca1171d5eebba09961fc39a1c591e2978eb9` | `b45655721e77726f79bbd957244de821197b50b443db513b09dfede625e308b7` | Compatible genotypes lead to viable heterokaryons indistinguishable from a homokaryotic colony. | fusion within and between colonies |
| S4 | `c1b8dd70407c592b225d43eef76c185d32eac00d6fbd579694d1d645bca9c544` | `4619d9183164969a07719ef34acc7584146fb9825528c8185c4ce696d3c6d346` | Sclerotial viability is highly variable, depending on the species and environmental parameters. | "under 12 months to 20 years" |
| Q2 | `d080d6b890fa944f1d4f1f8c476657f471d63fc0ffb79b0db5c1df777a69bae3` | `a5ae615c098206fee144dc0a603c0bd251e3a594e037a9b571b778c0322dccff` | Similar inoculum-size effects on morphology were observed in cultures of Ceratocystis (Ophiostoma) ulmi. | "across species"; "molecules and pathways mostly unknown" |
| S5 | `da624f0659780bf02b60e4c4b3a8c3e941e68bd2392196aa70e90b8f93fb53cb` | `784048cfedd3f2625619da2b2df849fa9e3c62e0ba943e6d7a0761d19650e371` | Sclerotia need a vernalization period of 4-8 weeks near 0 degrees C to overcome dormancy. | overwintering; stromata/perithecia/ascospore release |
| M3 | `dda9422e603851e78741f6b0a903870dae28513bc144b02e1b23fac5354f2a6c` | `c829c8b83e50539eef9bf74380ab1b2bb02c43dd2b42b9f2d13781d865dd888e` | On encountering a new resource, parts of the network connecting the original with it aggregate into mycelial cords, while non-connecting mycelium dies back. | short-range forager reallocation |
| M4 | `e4202e986130eba80044e705e3c443e671deede940903b59c5ff076fb622651a` | `5ab8b281e47b9d3cb13dfdbe325c2fe737dc9cce22f1094fb5dc2c9b0b0bf96e` | To change shape and behavior a fungus must auto-digest unnecessary components and transfer building blocks to newly important regions. | "the regulation of that process is unresolved" |
| F4 | `e5faaec46abd15cb248b07e958f00d7ce371af2c2afca265c838dfee786e5918` | `98ea30a78adf745954b845c81ecacc0201da180bfa098f60beb28769f7311075` | Ascomata of Elaphomyces are hypogeous; some species form voluminous cleistothecia and represent a considerable fruiting biomass in mountain and old-growth coniferous forests. | "important feeding resource for wild mammals"; overwintering |
| F1 | `eaa3bf5fc1be6731713f041853c6584695da294757e4835bdd7f8aacc6359beb` | `6e2d3906038e55e8988dc825a7e629d826a0665a9dcd54edd5b7fd82006c53f7` | Truffles are belowground (hypogeous) relatives of the cup fungi. | "spore dispersal depends on animals" |

Nine facts were already entailed and were not superseded; their quotes were re-transcluded
(identical extents, hence identical methexis addresses).

### 9.2 The document, re-pinned to a corrected edition

`kb_compose` with the **original title** and `edition_of = 35a77b0b…` returned:

```
{:topos  aa8860c0863491bb17a2cde9a90a8d6f1bb62dfa2ce0c0ef1330cbff6766c923
 :stable 35a77b0b8e1a29d5646751c0c4f1db39db89cb329fc62741a435dab2c95c828d
 :edition true :edition-of "35a77b0b…" :persisted true}
```

`kb_ekdosis_lineage` on the edition: `{:root 35a77b0b…, :ancestors 1, :leaves [aa8860c0…],
:ambiguous false}`; `kb_cite` → **30 rows**, the same shape as the original, now with the
corrected facts and fresh methexis pieces.

**Instrument gotcha, recorded because it cost a call:** the first attempt passed a *changed
title* alongside `edition_of`, and the surface minted a **new document**
(`54c90269f72114815f8a5a4131f8f00954ea410d89acad817de9b53a18f27a69`) instead of an edition —
the stable address is maker+title, so a new title is a different document and the
`edition_of` argument has no document to attach to. The true edition was then composed with
the original title. The stray draft is linked to the edition (`54c90269… → aa8860c0…`) and
recorded here rather than hidden; `compose` is not atomic across two calls and this is what
that looks like.

### 9.3 Verdicts: no flip, three justifications narrow

The §5 verdicts stand. What changes is how much of each rests on a *quoted* extent:

- **Quorum row (Q2).** Withdraw "Q2 says the mechanism is largely unknown". Q2's admitted
  extent reports one species (*C. ulmi*) and nothing about molecular mechanism. The "no
  quantitative unit for evidence mass" caveat now rests on Q1 + reasoning, not on Q2.
- **Fruiting/truffle row (F1, F4).** "Animal-dispersed" no longer follows from F1 or F4 —
  neither corrected extent mentions animals. Dispersal now rests on **F3** (spore passage)
  and **F3b** (odor advertisement). The ascoma and biomass claims stand.
- **Foraging row (M2).** Drop the phalanx/guerrilla vocabulary and the biomass trade-off as
  *quoted* support; the continuum claim survives on M2's own "ranging between", plus M3/M4.
- **Anastomosis row.** Unchanged: A1's corrected claim still carries compatible fusion, and
  A2/A3/A4 were never overclaiming. The compatibility gate and lethal rejection stand.

So the amendment-v2 lane may consume the §5 verdicts **unchanged**, with the three narrowed
justifications above. It must not quote the pre-correction claims.

### 9.4 F3 consolidated; orphan linked

Each design row now has exactly **one holding arrangement** over its current mapping piece:

| row | current mapping | holding arrangement |
|---|---|---|
| SCLEROTIUM | `a5c53d48…` | `29ac54e4a12867b79937f8d6e9fe4d7c06269d26e3253c2b8d924e2993b969e7` |
| SCLEROTIZE | `031a0903…` | `e237f0c0f14d3f2e8c419296a111ee42c43a5ab455e711c09bc6ed99a174de95` |
| DORMANCY | `6404c9ec…` | `b3499b612a794cc73b2bebf9f1c8a0bee0c29c3a253772ddde8eb050984b23b1` |
| GERMINATE | `6a534d5d…` | `96d4de77e193f70074c6526ce3da011a5f1881440d0c0bcc9e55b631fa8a0562` |
| FRUITING | `282b33d7…` | `3f9a57916ec4591d23e45fde4e9d859d6f9285214c5e1a02b8b66d22b656cead` |

The five superseded drafts are linked to their replacements, not deleted:
`4ef00ddb…→a5c53d48…`, `b4891b31…→031a0903…`, `7d91ba61…→6404c9ec…`,
`12dd7076…→6a534d5d…`, `b556646e…→282b33d7…`.

The orphan fact `6e258e99…` (a ripening truffle emits an odor advertising it to animals) is
now linked to the FRUITING mapping `282b33d7…`: it is the mechanism behind animal
advertisement, so it supports the dispersal half rather than standing alone.

### 9.5 F2 and F4

- **F2 — one label, named:** `example/research-cosmos-researcher` for every new piece
  from here on (`kb_stats` shows one author). Superseded pieces keep their provenance
  untouched; attribution is evidence and was not rewritten.
- **F4 — accepted as by-design.** The lexical leg does not stem; no repair owed. The example
  that pins it: `search "hypha"` → 0 hits while `search "hyphae"` → hits, and
  `search "anastomosis"` → 0 although the concept is present as "cell fusion" /
  "heterokaryon". A reader must search the store's words, or the claim layer must carry the
  design's.

### 9.6 Store state after the repair

`verify` → `{:status :ok, :verified true, :hyle 80}`; `stats` →
`{:topos 80, :by-kind {:mapping 10, :fact 31, :methexis 31, :syntagma 8}, :link-arcs 38,
:methexeis 31, :authors 1}`; store 75,495 bytes, mtime 2026-11-19 12:59 +0100.

(§1's phrase "the 15:39:26 inquiry" refers to the 2026-10-18 question about the vector tier;
it is historical shorthand, not a finding in this note.)
