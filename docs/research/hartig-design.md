# Hartig — design note for the intelligence client over the cosmos

**Date:** 2026-11-17. **Status:** founding note, pre-spec. **Name origin:** the **Hartig
net** — the intercellular hyphal weave of ectomycorrhizal fungi, named for Robert
Hartig. Chosen over "Ectomycorrhiza" (the whole symbiosis) and "Arbuscula" (the
in-cell interface, which is architecturally wrong for us): the app is the net, not
the organism.

**Case-data rule (maintainer, 2026-11-17): an investigation lives ONLY in its
cosmos. No person name, organization name, amount, topos, path or other
identifying value from any live case may appear in the KB repository — authored
that way or left in place. `scripts/redact_gate.py` is the deterministic gate.
History-level sweep: deferred by the maintainer; commits before this rule
stand until that runs.

## The mythos is the operation — fungi as intelligence analysts

Not anatomy-as-decoration. The product is named for what the organism **does**:
fungal networks are the most distributed intelligence operation in nature —
no central brain, and yet they sense gradients, allocate foraging effort,
corroborate via fusion, remember, and publish only past a threshold. Each of
those is an epistemic act of intelligence analysis, and each is an operation
of this app. The isomorphism is the spec:

| Fungal operation (what it does) | Intelligence act | Hartig operation |
|---|---|---|
| **Extracellular digestion** — secrete enzymes, break complex matter into absorbable units outside the body | Processing: decompose documents into discrete, absorbable evidence | **Ingestion** — the anagnosis ingestors: a PDF/book digested into hyle pieces; the app absorbs only what analysis can use |
| **Foraging** — tips advance into unknown substrate; branch where signal is dense; **pruning is resource starvation and autodigestion**, not a decision (M3 `dda9422e6038…`, M4 `e4202e986130…`) | Collection: follow leads toward the informative; the analyst sets attention, but the biology's pruning agent is starvation + reallocation, not an executive | **Hyphae** — an agent thread launched AT a node; its growth is the transform. "The analyst's economy of attention" is the effect, not the mechanism: the organism kills back what does not connect, by starvation and self-digestion (M3/M4) |
| **Chemotropism / gradient tracking** — no map, no executive; effort flows toward the signal | Direction: the analyst never micromanages a path, only sets what counts as nourishing | **The gradient** — the human supplies intent (what is interesting, what is true); the net allocates growth. Judgment stays on the phosphate side |
| **Anastomosis** — hyphae fuse only after a self/non-self check: compatible genotypes exchange as a heterokaryon; incompatible fusion triggers compartmentation and programmed cell death, and **one `het`-locus difference suffices** (A1–A4) | Corroboration requires **two independent genotypes** passing that check — a same-author double-link is an echo, not a confirmation; an incompatible pair is a **recorded refusal**, never a silent merge | **Fusion** — merge only across independent provenance and record the refusal when the check fails. Today `:collision`-means-present is a **blind union** — exactly the behaviour the biology warns against — so it is a **known gap**, not corroboration semantics (A1–A4) |
| **Network optimization** (Physarum reconstructing transport systems it was never taught) | Analysis: the structure of the answer emerges from the growth of the questions | **The net** — the graph is never drawn; it is grown, and its shape is the assessment |
| **Nutrient memory** — the network remembers substrate locations, habituates to false signals | Memory: cases, leads and dead ends persist as the organism's own body | **The rhizomorph** — an organised cord for long-distance advance: a *plan* stored as a `:syntagma`; the cosmos IS the memory |
| **Quorum & fruiting** — a real, **density-like threshold** triggers coordinated fruiting; the mechanism is largely unknown and gives **no unit for "evidence mass"** (Q1 `e00e363b38c2…`, Q2 `d080d6b890fa…`) | Dissemination: publish past a threshold that is density-like — a judgment, not a measured mass | **Fruiting** — dossiers, exports, essays; the work ends in a visible body past a threshold. No publish-mass metric exists to compute |
| **Sclerotia** — a rind of thickened, pigmented cells over interwoven hyphae (cortex/medulla often visible); dormancy is **reserve-backed** and belongs to the body, not to the organism's memory (S1 `071a2929e881…`, S2 `227cef40efe7…`, S4 `c1b8dd70407c…`, S5 `da624f065978…`) | Case custody: a cold investigation is sealed as a portable body and can be resurrected without loss | **Sclerotize / germinate** — `kb_share` the case subgraph, seal the export as the piece's `:blob`, admit a `:sclerotium` manifest piece (rind = `sha256(blob)`), work from the pruned store; germination replays the blob through `kb_admit` (identical content mints identical topoi) |

The intelligence cycle — planning, collection, processing, analysis,
dissemination — is the foraging cycle — gradient, tip growth, digestion,
network reasoning, fruiting — **one operation, two vocabularies**. This is
what "based on what it does, at the level of fungal intelligence analysis"
means for the architecture: there is no fourth thing the app does besides
grow the net.

**Maintainer ruling (2026-11-19), recorded so a future reader does not
re-propose it:** the corroboration gate stays **cooperative**. A
fusion-validator / unbypassability hook is explicitly **not** a row.

### Sclerotium — the structural mapping (amendment 2026-11-18)

The earlier "dormancy = every case is a `:syntagma`; it germinates on reopen"
was persistence, not sclerotization. The corrected mapping keeps the layering:
**the fungus is Hartig vocabulary only — the cosmos is universal and never says
`sclerotium`.** Other clients see an ordinary piece under an app-registered
kind; nothing in the core names the metaphor.

1. **SCLEROTIUM = a piece under Hartig's own kind keyword.** Kinds are open, so
   this is data, not a core change. The DEFAULT identity would digest the
   author, and anyone recording the same sealed body would mint a second
   address — the split-history class the registration API exists to prevent.
   Hartig therefore registers its kind with a **manifest-digest recipe**: the
   rind is `sha256(blob)` and nothing else; the manifest fields are metadata
   **beside** the identity, because a count is derivable from the blob and a
   wrong count must not mint a second address. **Engineering property, not
   biology:** the store's core does not interpret payload kinds (it stays
   fungus-blind); the medulla of a real sclerotium is fungal tissue, so this is
   a fact about the implementation, not about the organ (S1). The location is
   **containment, not reference**:
   the piece carries the export in a `:blob` field beside the rind payload, and
   `rind = sha256(blob)`, so the identity stays author-blind and germination can
   verify the body before replaying it. Cost, stated plainly: **a sealed piece
   is as large as the case it seals**.
   Two registration surfaces the design relies on: `register-entity-kind!` for
   Hartig entity subtypes, and a plain `defmethod` on an app namespace for the
   sclerotium body. Both have **test** customers today and **neither yet has an
   app customer — the first app registration is part of this work**. Together
   they are the extensibility constraint's intended usage (a new kind is
   registered; the core is not edited).
   **Load locality:** registration is **Clojure-side dispatch**. The Python /
   Hartig client cannot register anything; the datatype namespace lives with
   the **server process** that admits and verifies, and must be loaded at boot
   (or through a deps alias the deployment sets). "App-side" never means
   "client-side" here.
2. **SCLEROTIZE = client-side orchestration over the public surface only.**
   `kb_share` the case root as a subgraph, seal the export as the piece's
   `:blob`, admit a manifest piece whose payload is the rind and whose manifest
   carries the counts, root and edition, then work from the pruned store.
   Condensation is policy; every step is a universal operation.
3. **DORMANCY = a CLIENT-SIDE classification of honest refusals, not a store
   response state.** The store truthfully answers `:not-found` for pruned
   pieces. Hartig resolves such an address against its own sclerotium index —
   the same header-index mechanism the crawl uses to classify document vs leaf
   without a payload read — and renders "sealed in `S-…`; germinate to resume".
   **Retraction: there is no core `:dormant` flag** (an earlier sketch suggested
   one; this amendment replaces it).
4. **GERMINATE = merge.** Replay the blob through `kb_admit`: identical content
   mints identical topoi — that is what content addressing *means*, not a
   fungal property — so the regrown dossier is the same individual: same
   addresses, same transclusions into it, same citation history. A rotted seal
   fails the rind verification (`sha256(blob) != payload`) **before** replay; a
   store `:collision` only means the piece is already present (S3 notes
   germination is new tissue of the same genotype, not the old tissue resumed:
   content identity is stronger than biological identity). Germination adds no
   new mechanisms.
5. **Complete the vocabulary split — two names, two rows.** *Fruiting* = a
   `:syntagma` plus a render shown as a dossier (F2: an ascoma presents spores;
   a syntagma presents content). *Spore* = **export and re-admit**: identical
   content regrows identical topoi in another cosmos — a new individual of the
   same genotype (F3). *Koine ref* = a **pointer to the same body** in another
   cosmos, **not a propagule**: it creates no new individual, so it is not a
   spore. The life cycle is fully implemented by universal machinery; the
   fungus is the legend on the map, not the terrain.

**Worked round trip (pseudocode over the MCP surface; no code, no store
edit):**

```text
sclerotize(case_root):
    blob   = kb_share(root = case_root)        # portable EDN subgraph (bytes)
    rind   = sha256(blob)                      # identity: digest, author-blind
    sealed = kb_admit(piece = {
                 kind: "sclerotium",           # Hartig-registered kind
                 payload: rind,                # the rind (identity material)
                 blob: blob,                   # containment: the export itself
                 manifest: {digest: rind, pieces: N, links: M,
                            root: case_root, edition: E}})
    return sealed.topos                        # address FROM the response

germinate(sealed_topos):
    piece = kb_hyle_get(sealed_topos)          # payload == rind, blob == export
    assert sha256(piece.blob) == piece.payload # verify the body BEFORE replaying
    regrown = [kb_admit(piece = entry).topos
               for entry in piece.blob.entries]               # idempotent
    for (a, b, rel) in piece.blob.links: kb_link(a, b, rel)   # collision = present
    assert regrown == [e.topos for e in piece.blob.entries]   # identical addresses
    assert root_topos(regrown) == piece.manifest.root         # same individual, not a copy
```

Dormancy is what the UI does when a read refuses: it checks the sclerotium
index and explains the seal instead of inventing a state the store never had.

**Fact topoi cited in this amendment** (abbreviated prefixes; the full 64-hex
addresses are in the note's §3 fact table — §5 is the verdict table that cites
them by id — the evidence note is unchanged, and the prefixes are taken from
that table, never re-hashed):

- foraging / pruning — M3 `dda9422e6038…`, M4 `e4202e986130…`
- anastomosis — A1 `a45ee1bee9af…`, A2 `d094b56e1f8e…`, A3 `78f04a27d7d5…`,
  A4 `58facc02ea63…`
- quorum — Q1 `e00e363b38c2…`, Q2 `d080d6b890fa…`
- sclerotium — S1 `071a2929e881…`, S2 `227cef40efe7…`, S3 `46c0d43dd46e…`,
  S4 `c1b8dd70407c…`, S5 `da624f065978…`
- fruiting / truffle — F2 `ddefa31880d3…`, F3 `800f9ce94b75…`,
  F4 `e5faaec46abd…`

**Reviewer re-verify list** (against §5 of the mycology note):

- `:28` Foraging / Hyphae — pruning is resource starvation + autodigestion
  (M3/M4); the analyst-decision claim is gone.
- `:30` Anastomosis / Fusion — compatibility-gated corroboration between two
  independent genotypes; an incompatible pair is a recorded refusal;
  `:collision`-means-present is named as a blind-union gap, not corroboration.
- `:33` Quorum / Fruiting — a real, density-like threshold; no measurable
  evidence mass (Q1/Q2).
- `:34` Sclerotia — rind/medulla layering (S1), body-owned dormancy
  (S2/S4/S5), truffles excluded as ascomata (F2/F4).
- `:34` point 1 — "the core stays fungus-blind" is labelled an engineering
  property, outside the biology (S1).
- `:34` point 5 — *spore* (export + re-admit; new individual, same genotype,
  F3) and *koine ref* (pointer to the same body) are separate names.
- `:34` point 4 — content identity is stronger than biological identity;
  a rotted seal fails rind verification before replay.


**Demonstration, same day, on a live case (all specifics omitted by design):**
the intel lane *was* this cycle. Ingestion = official filings digested into
evidence pieces. Foraging = the hypha that followed a fundraising lead toward
the funding substrate. Chemotropism = the maintainer's re-scoping — the
analyst's gradient, the net re-allocating. Anastomosis = a parallel pass
colliding at the same topoi: corroboration by `:collision`, the trail
repairable because the store is the memory. Fruiting = a versioned dossier
with a full citation manifest. Sclerotize/germinate = the case exported through
`kb_share`, sealed as a manifest piece, and the working store pruned; replaying
the blob reaches the same addresses. **The case itself lives only in its
own cosmos — never in this note, never in git.**

## Anatomy (where it sits — the original four rules)

| Biology | Architecture | The rule it encodes |
|---|---|---|
| Hartig net grows **between** cells, **never breaches the cell wall** | The client reaches the cosmos **only through the MCP surface**; it never opens, parses, or edits a store file | *"The surface is the only door"* — already KB law, now the product principle |
| **Mantle** encloses the root and *increases its reach* | The client wraps an existing cosmos and makes it absorb more (ingestion, linking), not just read it | The app is exchange tissue, not a viewer |
| Bidirectional exchange: sugar for phosphate | The user and the store exchange through the net: the human gives intent and judgment, the cosmos gives evidence and addresses | Nothing is extracted without something admitted back |
| The fungus **fruits visibly** (truffles, boletes — truffles are **ascomata**, i.e. fruiting bodies, not sclerotia; F2 `ddefa31880d3…`, F4 `e5faaec46abd…`) | Deliverables are fruiting bodies: dossiers, exports, essays — the above-ground organ of an underground network | The work ends in a visible body, not a session log |

## What this is

A terminal-first intelligence client: **Cosmonaut's surface discipline + Maltego's
graph-and-transform workflow, over KnowledgeBase backends.** Not an evolution of
either — a new organism that takes from both.

**REVISION 2026-11-17 (same session):** the "a little bit from the other part" turned
out to be an organ transplant, not a borrowing. **`~/EpicIntel` is a working
Maltego-style intelligence app** — Qt canvas, typed entity registry (person,
organization, domain, ipv4, email, url, phone, username, port), directed
labeled edges, a full **transform framework** (registry, executor, script
transforms with parse rules and effect templates, global + selection-scoped
runs), an **effects model** (create/update/delete/openurl/note) with
dedup-on-add and cascade removals, **chronology/events** (the clock gap in
§Next resolved — it already exists), and its own case storage (`.epicintel`).

The graft mapping — EpicIntel concept → Hartig substrate, over the MCP surface:

| EpicIntel | Hartig | Surface mechanism |
|---|---|---|
| entity (type+value, dedup key) | piece with registered kind + normalized value | `kb_admit` (id from response, never computed client-side) |
| edge (directed, labeled) | syndesmos (+ typed relation in the piece) | `kb_link` |
| transform | agent thread at a node (hypha) | `kb_ask`/`kb_search`/`kb_admit`/`kb_link` composed by a seat |
| effects | the same verbs, refusal-typed | `:collision`=already present is EpicIntel's dedup, native |
| `.epicintel` case file | case = syntagma over the pieces it holds | `kb_compose` (+ `kb_cite` as the audit) |
| storage/codecs | REPLACED by the cosmos — this is the point | — |
| Qt canvas | terminal canvas, mouse-drag, ASCII-2.5D | Cosmonaut's `surface.py` client pattern |

Decisive detail: EpicIntel and Cosmonaut are both Python — `model/` and
`transforms/` graft as a library over the existing stdio-MCP client shape; only
the storage backend and the canvas move.

## What this is not (yet)

Hartig is **not** a fork of EpicIntel and **not** an edit of Cosmonaut: a new app
(`~/apps/hartig`) that imports EpicIntel's semantics and speaks the KB's surface.
EpicIntel keeps its own JSON storage; they share the organs, not the body.

Three layers, one organism:

1. **The net** — the interactive graph canvas in the terminal. Nodes are pieces
   (documents/syntagmata, entities, persons, sources); edges are the relations the
   store already knows (`syndesmos`, `methexis`, `ekdosis`, citation). Browse by
   mouse: drag, box-select, collapse/expand a node's neighbourhood. ASCII-first,
   terminal-native, mouse-enabled — no web view.
2. **Hyphae** — agents launched *at a node*. The Maltego transform, made native:
   select a person → *expand* → a KB agent runs `kb_ask`/`kb_search`/`kb_link`/
   `kb_admit` and grows the graph with response-derived addresses. Right-click is
   the transform menu. This is the "spin up agents inside the app" requirement.
3. **The rhizomorph** — persistence. Every view is a *case*: a `:syntagma` in the
   cosmos, so the investigation's shape is stored where its evidence lives —
   close the app, the network remains.

**REQUIRED NAVIGATION (maintainer, 2026-11-17, refined): member enumeration —
`syntagma -> [hyle topos]` as a core feature.** One call takes an arrangement
and returns the flat list of hyle topoi it holds — headers only, no payloads —
so a client can open each piece and see what IT links. The motivating case is
the **latent graph**: syndesmoi that live in the held hyle but are not surfaced
by the syntagma itself. Today a document shows only its own edges; its members'
links are invisible unless the client walks piece by piece. Core shape:

- **Enumeration**: one call (a flag on the cite family preferred over a new
  verb — the 27-tool catalogue is the gate) returning `{topos, kind, title}`
  per held hyle, optionally transitive through nested arrangements.
- **Latent links**: the shadow-link union over the member set answered as ONE
  core concept — a document's implicit links — not an app-side loop each
  client must invent.

Today's pieces: `kb_cite` is the one-hop manifest (rows carry resolved origin
topoi); `kb_syntagma_render --depth` pierces but drags payloads; the gap is the
headers-only flat list plus the shadow-link union as first-class answers.

**Cost analysis (maintainer asked: easy? cheap? scale?) — decided shape:**
- Enumeration ≈ already exists: `kb_cite` rows carry `{origin, kind, title}`
  inline; only transitivity (nested arrangements) is new — recursion over the
  same in-memory data.
- Latent links = O(#members) x O(1) adjacency lookups + set-difference against
  edges the document already shows. Sub-ms at real document sizes; response is
  edge-pairs only, bounded and paginated.
- **Compute-at-read, never a derived index.** A stored shadow index would need
  invalidation on every link write — that is the expensive version, refused.
  Same law as the vector cache: derived data stays outside content.
- Scale: it degrades only when the whole store degrades (the RAM ceiling of the
  load-whole-universe model) — no new cliff introduced by this feature.
- Direction: out-arcs default; backlink-union behind a flag (members that are
  popular hubs can explode the answer set).
- Cross-cosmos shadow links: **v2**, explicitly. Koine trust tiers and resolve
  cost stay out of the latent-graph answer until that lane is designed.

## Data types (the first-class members)

| Node type | Backing | Already in KB? |
|---|---|---|
| Document / analysis | `:syntagma` (+ `:source` for file lineage) | yes |
| Person | a kind with `name`, `role`; dossiers exist as convention | convention → registered app-side kind (no core edit) |
| Organization / entity | same, with a `type` discriminator | convention → registered app-side kind (no core edit) |
| Claim / finding | a note piece with provenance URL + date | yes (the intel lane proved the shape) |
| Event | TBD — needs a clock, and time is a core gap | no |

Registering Person/Organization is **app-side data, not a KB core change**:
kinds are open, and the registration is Clojure-side dispatch carried by the
server process (see the load-locality note in the sclerotium amendment). The
Python client cannot register a kind; everything else rides existing verbs.

## Interface sketch — true 3D ASCII

The net is **actual three dimensions**: nodes live in (x, y, z) and the
terminal is the renderer. Depth is not faked by collapsing relations — it is
the **z axis itself**, expressed the way ASCII-only rendering has always
expressed light: a **density ramp** (` .:-=+*#%@`) driven by a z-buffer, the
technique used by the recent wave of 3D-ASCII games — modern engines, live
lighting and shading through character density alone, at interactive rates on
an ordinary terminal. Their existence proves the renderer is not the risk; our
case graph carries far less geometry than any of them render per frame.
Painter's algorithm for correctness, occlusion decided by the buffer, edges
drawn as density-attenuated lines.

```
        ┌─ Hartig ── 3D-ASCII net ─────────────────────┐
        │   [Org:<funder>]      placeholder entities    │
        │        ▒                    (z = depth layer) │
        │   [Org:<subject>]══╤═════[Person:<executive>]  │
        │        ░           │  (right-click ▸ transform)│
        │   [Doc:<dossier>]──┴────[Claim:<threshold>]    │
        │     @ # + · - : .    ← density = distance      │
        │                                                │
        │  drag = rotate the field · scroll = dolly z     │
        │  ⛁ hypha running: "who else funds this node…"   │
        └────────────────────────────────────────────────┘
```

Rendering notes:
- **The z axis carries meaning, not just position**: relation layer or
  time/edition depth, per axis assignment the analyst chooses (default:
  links at z=0, methexeis one plane back, ekdoseis as depth-through-time).
- Density = distance + salience combined: far and weak fades toward `.` and
  space; the node under focus burns to `@`.
- Occlusion is honest — the z-buffer decides what is hidden; nothing is
  collapsed away to fake a 2D view.
- Mouse: drag rotates the field, scroll dollies z, right-click opens the
  transform menu at the node under the cursor. Keyboard equivalents exist
  (terminal-first still survives a missing mouse).
- **Scale is engineered, not assumed**: cost per frame is
  O(frustum nodes + covered cells), so the levers are viewport culling, LOD
  by depth (far nodes collapse to a single density glyph, detail spends
  characters only near the focal plane), dirty-region repaint, and
  level-of-aggregation beyond a node budget (clusters as density blobs —
  Physarum-style: effort flows where the analyst looks). A case graph of
  hundreds of nodes is trivial; thousands stay fluid with culling; past that
  the answer is aggregation, never "render everything".
- Open cost question, named for the implementation slice: how the z-buffer
  and the diff-to-terminal (damage tracking) interact under 120-column
  resize — that is engineering, and it is bounded by the viewport, never by
  cosmos size.

## Ingestion — the other half of the mandate

Hartig is a consumer; **ingestion is its supply side**, and today's work shows the
costs of the current hand-rolled path. Decision recorded here:

- **The core gains first-class ingestors** behind the existing `anagnosis` SPI
  (`src/clojure/knowledgebase/anagnosis/spi.clj`) — one entry per type: HTML
  (exists), PDF, EPUB, plain text, image-with-OCR. Today PDFs are
  script-bespoke (`pdftotext -layout`, docling spikes, ad-hoc yield gates).
- Each ingestor returns **pieces + the document's syntagma + provenance**, in one
  call, so an agent ingests a book the way it files a note: `kb_admit`-shaped,
  not a bespoke Clojure driver per project.
- **Token cost is the metric.** The probe measured the LLM-visible cost of a
  build: ~0 for mechanical ingest (scripted), ~4k per essay, and 3,900×
  amplification on naive renders. The goal: an agent ingests *n* documents with
  cost ~O(1) in tokens, not O(n). `kb_ingest {path, format?}` answers with
  counts and addresses only — the payload never crosses the runner.

## What Hartig is NOT

- Not a new backend, not a new storage format, not a fork of Cosmonaut.
- Not a web app. Terminal is the point: it lives where the work already lives.
- Not an autonomous agent. Hyphae are launched *at* nodes by a human; the judgment
  stays on the phosphate side of the exchange.

## Next (in order, pending maintainer's choice)

1. **Case shape**: `:syntagma` as case file; register the entity kinds app-side
   through the server-side registration API (no core edit; load locality is
   spelled out in the sclerotium amendment).
2. **Ingestor slice**: fold the PDF path into `anagnosis` (docling is the measured
   choice: MIT throughout, 13.4× marker); `kb_ingest` as the agent-facing verb.
3. **The net, v0**: static graph view over one cosmos (Cosmonaut's surface code
   is the starting asset), mouse drag, no agents yet.
4. **Hyphae**: transform menu + agent threads at a node — the moment it stops
   being a viewer.
5. Time. Hartig wants an `event` node; the KB has no clock. That is the core's
   next real gap and it is not trivial.
