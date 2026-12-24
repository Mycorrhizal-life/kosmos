# Architecture diagrams (authored, source-backed)

`docs/diagrams/` holds **three** interactive, standalone architecture maps of THIS repository,
plus one hand-authored navigational index. They are an **AUTHORED representation, not an
automatic extraction**: every component carries `sources` in its typed JSON (repository-relative
path + line range) for a claim that was read from that file, and no map states anything that was
not verified in source. Where a dependency was left out rather than guessed, it is noted under
that map's omissions below.

One idea per artifact: the runtime map is the coarse index of the runtime and keeps exactly ONE
summary node each for Koine and retrieval; the two sub-maps carry the detail and are readable
standing alone; no page repeats another's content.

The runtime and federation maps describe
`b546c1586bc07106f93e7b903f90ec8321372242`; the retrieval map was **re-pinned to
`956e67c92af17da8e24622ba8c4f1cd3b9a1ab18`** on 2026-10-19, because the durable vector tier is
wired since E5. Each spec's own `meta.repository.revision` is that artifact's authority.

## Files

| File | What it is |
|---|---|
| `knowledgebase-architecture.html` | The **runtime map** — the entry point. One self-contained HTML file (no network, no build step, no archify install). |
| `knowledgebase-federation.html` | The **Koine (federation) map** — cross-cosmos resolution, the disclosure and trust axes, and what is only designed. |
| `knowledgebase-retrieval.html` | The **retrieval map** — lexical and semantic seeking, the embedding backends, the derived-data boundary, and the evaluation layer. |
| `knowledgebase-atlas.html` | A **navigational index** over the three maps. Hand-authored, **not** a merged diagram and **not** an archify artifact — see "The roll-up" below. |
| `knowledgebase-*.architecture.json` | The typed sources (archify `Architecture` schema v1: `components` / `connections` / `boundaries` / `cards` + `meta.repository`). These are the files to edit and re-render. |
| `knowledgebase-*.delivery.json` | The `deliver` provenance receipts: SHA-256 + byte counts of each specification and its artifact, and their absolute paths at render time. |
| `README.md` | This note. |

## Provenance

- **Tool**: [archify](https://github.com/tt-a1i/archify) **v3.0.1** (`archify/package.json`
  `"version": "3.0.1"`, MIT), used as its Node CLI `archify/bin/archify.mjs`. The CLI is a single
  self-contained ~267 KB bundle: the clone has **no `node_modules`** and every command below ran
  without an install. Node.js **v25.2.1**; Chrome **154.0.8037.57** (headless, from the local
  puppeteer cache, `~/.cache/puppeteer/chrome/linux-154.0.8037.57/chrome-linux64/chrome`) for the
  browser gate.
- **Tool acquisition**: cloned OUTSIDE this repository (a temporary directory). Archify is
  **not vendored** here and **no Node/JS dependency was added** — no `package.json`, no
  `node_modules`. This repo's build constraint is unchanged: Clojure CLI only.
- **The 2026-10-19 retrieval re-pin** used the same v3.0.1 clone at
  `~/tools/archify-src` (commit `2ab3cae7ac2c2a55d7386ca789d03c4fcd31816c`, tag `v3.0.1`),
  Node.js **v24.22.0** (the bundle ran unchanged; the earlier pass recorded v25.2.1) and the same
  Chrome **154.0.8037.57**. No install, no `node_modules`.
- **Mapped revision**: `b546c1586bc07106f93e7b903f90ec8321372242`
  (`https://github.com/TcdUqkZZZ/kosmos.git`), recorded in each spec's `meta.repository`. The map
  set has been re-pinned SEVEN times and re-CITED each time, never merely re-validated:
  `541833c` (the F2a-era runtime map) → `11a2b35` (the Koine trust axis, the `:federation` →
  `:koine` rename, the bundled embedding backend) → `67476c6` (identity P1) → `9953f09`
  (`kb_ask` + `knowledgebase.inclusion`, the bundled backend becoming the DEFAULT, the ordered
  Origin guard, protocol-revision negotiation) → `a702b3a` (the SPAN/TRANSCLUSION COLLAPSE and the
  DERIVED AUTHOR) → this revision (**the PARENT-COMMITTED ARRANGEMENT ADDRESS**, `e602953`, plus
  the span-TOOL-retirement correction) → this revision (the pre-admission VERIFICATION of fetched
  bytes, the EXTENT-RENDER rule, the export closure, the store SIDE-MAP declaration) →
  **2026-10-19, RETRIEVAL ONLY: `956e67c`** (the durable vector tier is wired since E5; the card
  that said "not wired" is corrected and the tier is DRAWN as a `vector-tier` node). Every move
  re-read every line range against the new blob,
  because each was forced by a change that made a CLAIM false rather than merely moving a line.
- **Citation verification, and its honest limit.** Archify re-verifies every citation against the
  pinned revision before rendering: it checks that `git cat-file -t <rev>:<path>` is a blob and
  that the cited range fits that blob's line count at the revision (`repository-evidence/file-missing`
  and `repository-evidence/line-out-of-range`), and it fails the build otherwise. **It does not
  check that the cited line says what the `label` claims** — a citation whose lines merely drifted
  downward would still pass. So the line ranges here were additionally verified by reading the
  pinned blob itself: `git show <rev>:<path> | sed -n '<a>,<b>p'` for the content, and
  `git rev-parse <rev>:<path>` vs `git hash-object <path>` to confirm the worktree copy of each
  cited file is the pinned one. The PINNED blob is the authority: when the worktree disagrees with
  it (as it did during the previous re-pin, while a concurrent identity workstream was editing
  `mcp.clj` and friends), the worktree is ignored and every citation is taken from the blob.
- **The pin vs HEAD.** The pin is `b546c15`, which WAS HEAD while this pass finished (the tree was
  fully clean for it — no cited file was read from a dirty worktree). Standing rule: after any
  commit touching a cited path, re-read the citations against the new blob — the gate verifies
  existence and range fit, NOT meaning — and start from `git diff <pin>..HEAD -- src/ test/ scripts/`.
  The last two passes are the worked example: `e602953` moved arrangement addresses without changing
  any claim yet moved NINE ranges (two of them to blank lines), and this pass moved ~40 ranges
  across `mcp.clj`, `koine.clj`, `facade.clj`, `demiourgia.clj`, `dispatch.clj`, `dokimasia.clj`,
  `span.clj` and the store namespaces.
- **Why the pin moves at all.** The last two re-pins were each forced by a commit that made a
  CLAIM false, not merely a line number: `67476c6` (identity P1) falsified "landed, no caller",
  and this pass (`kb_ask` + `knowledgebase.inclusion`, the bundled backend becoming the default,
  the ordered Origin guard) falsified "27 tools" and "the bundled backend is opt-in". The standing
  rule that follows: after any commit touching a cited path, re-read the citations against the new
  blob — the gate verifies existence and range fit, NOT meaning — and start from
  `git diff <pin>..HEAD -- src/ test/ scripts/`, which says whether anything could have moved.
- **Per-artifact digests** (specification SHA-256 and byte count, artifact SHA-256 and byte count
  — the same four numbers each `.delivery.json` records):

| Artifact | Spec SHA-256 (bytes) | Artifact SHA-256 (bytes) |
|---|---|---|
| `knowledgebase-architecture` | `86c4642832a9e7d2d6eac892ea877f2a1086b2eb4e2600a7f37d8458e0762246` (30073) | `d531d0c0546daae54e252eb74a12f1cdad917ff9791bc31d3624da0df68d9dc8` (814474) |
| `knowledgebase-federation` | `7e54e0df2e01bad9963c198ad2789b3c058a24c25e85c6cd111ae95219828e44` (24542) | `eaded56cf6e4be9c5d74c98a8189d8708f131eaf5e426da4fe5b452058d74a0e` (800959) |
| `knowledgebase-retrieval` (re-pinned 2026-10-19 at `956e67c`) | `63638cafcce7b63f9e1b124e418dfd92d23397204e173ae931f32a7eb5bef2bf` (23130) | `f8127302d8ac093e6081ee79640990d70b7d07cdbdb2d188092001b7343cd5df` (790531) |
| `knowledgebase-atlas` (hand-authored, **no** receipt) | — | `fb11858edf40a892d2fe79b4eb427838d16c1bc7661d96539ef2b9bbd9abc5c9` (5989) |

## Commands used

Run from the repository root; `ARCHIFY_UPDATE_CHECK_DISABLED=1` disables the tool's update
check (it performs network calls and writes reminder state). `<archify>` below is the path to
the out-of-repo clone, e.g. `/tmp/archify-src/archify/bin/archify.mjs`.

```bash
export ARCHIFY_UPDATE_CHECK_DISABLED=1
# the browser gate needs a Chrome/Chromium binary; point ARCHIFY_CHROME at one
export ARCHIFY_CHROME=/path/to/chrome

# the full gate, once per map: schema validation -> delivery -> strict provenance check -> browser check
for m in architecture federation retrieval; do
  node <archify> finalize architecture \
    docs/diagrams/knowledgebase-$m.architecture.json \
    docs/diagrams/knowledgebase-$m.html \
    --repo-root . --quality showcase --json --out-dir /tmp/archify-receipts
done

# focused diagnosis (writes no HTML)
node <archify> validate architecture docs/diagrams/knowledgebase-<map>.architecture.json \
  --repo-root . --quality showcase --json
node <archify> check docs/diagrams/knowledgebase-<map>.html --json --require-provenance

# perceptual evidence: screenshots at 1440x900 and 2048x1320, light + dark
node <archify> visual-check docs/diagrams/knowledgebase-<map>.html \
  --json --require-provenance --out-dir /tmp/archify-visual

# live preview server (stays resident until stopped)
node <archify> preview architecture docs/diagrams/knowledgebase-<map>.architecture.json \
  --no-open --quality showcase

# structural diff of two revisions of a map (base vs head)
node <archify> compare architecture <base.json> <head.json> <out.html> \
  --receipt <out.json> --json --quality showcase --repo-root .
```

`finalize` is the whole gate. Each map's receipt reports `validate`, `deliver`, `check` and
`browser-check` all `pass` with no diagnostics; a non-zero exit is never success. Re-running
`finalize` is idempotent for identical specification bytes (the artifact hashes above are
reproducible). `finalize` also writes the receipt beside the artifact as
`<output-stem>.delivery.json`.

## What the runtime map covers

Components (each with `sources`): agent host; MCP stdio server (composed of **27 tools**, from
`kb_hyle_get` to `kb_share`, of which 19 are reads and 8 are content writes — `kb_span` is
RETIRED and `write-tool->op` is the write set); streamable-HTTP
MCP endpoint; the access gate (`transport.auth`); the facade (pure reads); demiourgia (pure
validated writes); the cosmos value + incremental indexes; identity and addressing (`topos`,
`ref`, `span`); **Koine in summary** (the handler seam, the five budgets, the window projection);
the identity and grant gate (`effective-actor` — a VERIFIED Prosopon on every mutating call, from `KB_PRINCIPALS_EDN` — and, once a grant is in force, `authority-gate` → `knowledgebase.grant`); the derived **inclusion index** (server state only, `identical?`-keyed, never in a digest); the syntagma arrangement layer;
open dispatch (`render` / `topos-of`); **retrieval in summary** (`zetesis`, `noema`, `hnsw`); the
embedding backends (Ollama + the bundled ONNX backend) in summary; the Apeiron `UniverseStore`
SPI; the memory/EDN/Apothiki/SQL/Kubo backends; the durability decorators (`store.atomic`,
`store.journal`, `store.cas`); and derived serving (enfilade, vecstore, metadata).

Known omissions, deliberate and honest:

- Two subsystems are drawn as single summary nodes with `→ knowledgebase-…html` pointers (Koine,
  retrieval) and a third (the two embedding backends) is collapsed into one node. Their detail
  lives in the dedicated maps; the runtime map states their place in the runtime, not their
  internals.
- The `facade` reads arrangements through `knowledgebase.syntagma` too, but the map draws a
  single writer edge into `syntagma` to keep the connected scene readable; the read-side use is
  carried in the `syntagma` node's sources (`src/clojure/knowledgebase/facade.clj:657`).
- `store.kubo` is named in the `backends` sublabel but is **not wired**: nothing in `src/`
  requires it, and its roundtrip test is gated behind `KB_KUBO_RPC=1`. It is not drawn as a
  runtime path.
- `knowledgebase.transport.ort` and `knowledgebase.embedding.wordpiece` are reachable only
  through the embedding registry (`mcp.clj:2397`), which the summary node records; their own
  detail is in the retrieval map.
- Per-backend wiring differences (`KB_ENFILADE=metadata` boots without the base cosmos in RAM;
  `KB_WAL=1` / `KB_CAS=1` change the write path) are described in cards rather than as extra
  edges.
- The identity and grant gate is drawn on the request path, not beside it: `effective-actor` and
  (conditionally) `authority-gate` run at the tool-call choke point before dispatch, so the map
  draws a solid edge into it. What it gates is stated exactly in its card — every demiourgia
  content write plus `kb_resolve {materialize: true}`, with `kb_persist` and `kb_embed`
  deliberately ungated, and a byte-identical dev path when no principals and no grants exist.
- The transport claims exactly ONE protocol revision, `2025-06-18`; the two neighbours are
  deliberately NOT claimed (one is the older HTTP+SSE framing, the other requires accepting batch
  arrays). That is stated in the MCP node's card rather than drawn.
- `kb_span` is gone and `kb_transclude` is the one extent verb: its `source` is a whole-piece
  topos or an extent `<topos>@off.len`, validated AT MINT, and a spanned participation mints NO
  span piece — the relation names its source and its extent, and its address commits to that
  extent (`methexis|<source>|<off>|<len>`). That is a whole card on the map, not an omission.
- The AUTHOR is derived from the verified principal: with principals configured an unattributed
  write is impossible, and a claim that contradicts the signer refuses {:demiourgos-mismatch}.
- `kb_span` is gone and `kb_transclude` is the one extent verb: its `source` is a whole-piece
  topos or an extent `<topos>@off.len`, validated AT MINT, and a spanned participation mints NO
  span piece — the relation names its source and its extent, and its address commits to that
  extent (`methexis|<source>|<off>|<len>`). That is a whole card on the map, not an omission.
- The AUTHOR is derived from the verified principal: with principals configured an unattributed
  write is impossible, and a claim contradicting the signer refuses {:demiourgos-mismatch}.
- The `cosmos` CLI is DESIGN INPUT only (`docs/research/cli-design.md`): it proposes
  `knowledgebase.store.session` and `knowledgebase.authority`, and NEITHER EXISTS. They are
  deliberately absent from the map and named here so their absence is not read as an oversight.

## What the Koine (federation) map covers

Components: the ref grammar (bare topos LOCAL vs `kosmos:<key-id>:<topos>` GLOBAL); the Koine
config adapter (`KB_KOINE_EDN`, inline-or-file, boot-fatal); the disclosure policy as data; the
**trust axis** (`:untrusted` < `:link`, committed at this revision); the pure Koine core
(`resolve`, `project-window`, the `CosmosHandler` seam); the served cosmos (window + `:koine`
side map + `merge-cosmoi`); the MCP adapter (`kb_resolve`, resolve-then-link, the pre-resolve
trust gate); the identity gate (P1 — a verified actor, which is what the provenance now names); **grants (P2 — an ordinary `:grant` piece, and one gate on the LOCAL surface)**; the shard-ranking oracle (F2c2, exists, unwired);
the pinned model identity (shared with the retrieval map); a peer cosmos (the far side of the
boundary); and three labelled DESIGN-ONLY nodes: the F2d per-requester oracle budget, the absent
network handler (`transport.koine`), and signed publications / remote backlinks. (Grants were a
DESIGN-ONLY node in earlier revisions; P2 landed them, so the node is now BUILT with its scope
stated: the local surface only.)

Known omissions, deliberate and honest:

- Everything crossed by the drawn "Koine boundary" is BUILT at this revision. The three
  DESIGN-ONLY nodes are drawn with dashed edges and a `DESIGN ONLY` tag; they are never wired to
  anything real.
- The budgets, the orthogonal-axes argument, the provenance rules and the full F2c/F2d/F1
  deferral list are carried in cards with `file:line` citations rather than as extra edges.
- The two embedding backends are NOT re-drawn here: the map keeps one "pinned model identity"
  node and points at the retrieval map, so the same subsystem is not documented twice.
- The DNS TXT discovery label exists in `cosmos_id.clj` and is unused; it is recorded in a card,
  not drawn.
- The `:span` KIND and the `:spans` index are LIVE, not vestigial: a `kb_link` end spelled
  `<topos>@off.len` is bounds-checked and MATERIALIZED into a span piece (`resolve-ref`,
  `create-spans?` defaults true), so the kind and the index are reachable through span-address
  links. `kb_spans` no longer READS that index: it answers which extents of a source are quoted,
  and by which holders, from the RELATION RECORDS (`relations-of`/`holders-of`), as its own
  description says ("no index to fall out of step") — so the index is maintained but has no
  tool-surface reader. What the collapse removed is the standalone `kb_span` TOOL
  (its capability folded into `kb_transclude`); nothing on the TRANSCLUSION path mints a span
  piece — the relation names its source and its extent.
- Fetched bytes are VERIFIED before admission, and the map says so: every piece a handler returns
  is re-derived with `dispatch/topos-of`, and a mismatch is a typed `:topos-mismatch` (or
  `:unverifiable` when derivation throws) in `:refusals` — not admitted, not given provenance, not
  followed, with the refused bytes still counted against the budgets. Topos-mismatch rejection has
  therefore LEFT the F2c deferred list (which otherwise still holds DNS TXT discovery, signature
  verification and redirect reporting).
- Two things are deliberately NOT crossed by anything on this map, and the cards say why: a
  `:grant` arriving from another cosmos is REFUSED at the import boundary (`:imported-grant`), and
  the derived inclusion index is server-state only — an authored relation crosses the Koine, a
  derived one does not.

## What the retrieval map covers

Components: the MCP retrieval surface (`kb_search`, `kb_ask`, `kb_similar`, `kb_embed`,
`kb_stats` — the lexical leg now takes an opt-in `lexical_policy`: `and` (default) | `or` |
`bm25`); the **inclusion & attribution** path (`knowledgebase.inclusion` + `kb_ask`, which is
what makes a hit name its document); the
`EmbeddingBackend` SPI; the two backends (Ollama, and the bundled in-process ONNX Runtime +
pure-Clojure WordPiece); zetesis (the lexical inverted index); noema (cosine + `merge-rank`);
HNSW (deterministic levels, Algorithm-4 selection, exact rescoring, append-only membership); the
derived sidecar; **the durable vector tier** (`store.vectier` + `store.vecstore`, drawn as a node
since the 2026-10-19 re-pin); the identity-keyed index cache; and the Dokimasia evaluation layer
with its driver. A boundary marks the **derived data that never enters a piece's digest**.

Known omissions, deliberate and honest:

- `store.vecstore` and `noema.vecblocks` **ARE wired** since E5 — `store/vectier.clj` requires
  the tier, and `mcp/build-state` builds `file-tier` from `KB_VECTOR_STORE` (else
  `vectier/default-root`) and reads/writes vectors through it. **Corrected on 2026-10-19** by an
  archify re-pin of the retrieval map: the card is now "The durable vector tier, WIRED (E5)", the
  tier is drawn as a node inside the derived-data boundary, and the HTML was REGENERATED from the
  typed source (previously the card said the tier was unwired and the map omitted it).
- The retrieval quality NUMBERS are not baked into the map. The committed record is the handoff
  table in `docs/handoffs/HANDOFF-LOG.md` (it was in `AGENTS.md` until the 2026-10-18 split);
  `target/bench/dokimasia/report.edn` is gitignored, so citing it as
  repository evidence would be wrong (and would fail the provenance gate).
- `knowledgebase.anagnosis` appears only as "the corpus reaches the harness through Anagnosis":
  it is offline ingestion, not part of query-time retrieval.
- Fusion across shards is out of scope here: RRF belongs to the Koine map
  (`koine/ranking.clj`), and this map states only that the local hybrid intersects its two legs.
- The lexical policy is a NAMED axis with an opt-in default, not an accident: the map's card
  states the three policies, the loud `:unsupported-lexical-policy` refusal, and why the default
  was kept (the recorded sentence-length evidence). The BEIR driver gained `--lexical` in step.
- The attribution ratios are COMPUTED here from the numbers `docs/DOGFOOD.md` F5 records (the
  crawl it replaced, the index build, the warm ask and the steady state); the log's own summary
  phrases the last pair differently, and both are shown rather than blended.
- The bundled backend's new DEFAULT behaviour (a conventional provisioned cache directory, with
  `KB_EMBED_ONNX=0` as the opt-out) is stated in a card; the provisioning driver itself is not
  drawn.

## The roll-up: why there is no single merged diagram

The maintainer asked whether the level/module diagrams could be merged into ONE HTML. They
cannot, with this tool, and the evidence is in the CLI itself:

- The complete command list is the usage text (`archify/bin/archify.mjs:2176-2199`): `render |
  compare | deliver | finalize | preview | validate | migrate | inspect | check | visual-check |
  browser-check | guide | brands | examples | doctor | demo`, and the dispatch switch
  (`:6869-6927`) implements exactly those cases. There is no compose, portfolio, index or
  multi-spec command.
- The `Architecture` schema (`archify/schemas/architecture.schema.json`) allows only
  `schema_version, diagram_type, meta, layout, components, boundaries, connections, cards`, and a
  component allows only `id, type, label, sublabel, tag, icon, brand, sources, row, col, pos,
  size` with `additionalProperties: false` — there is no nested/child/subgraph/include member.
- The only "views" concept is `meta.views` → `guidedViews` (`archify/schemas/common.schema.json:115-121`),
  which is at most five focus presets over ONE diagram's node ids, not sub-diagrams.
- `archify compare architecture <base> <head>` is a structural **diff**: the usage line
  (`:2178`) and the guard (`:3584`) require a base AND a head, and `archify/delta/architecture-delta.mjs`
  emits per-id `added`/`removed`/`changed`/`rerouted`/`moved`/`geometry-changed` statuses with a
  summary. It is not a merge.
- `archify demo` (`:6034-6057`) renders exactly one example HTML; it is not a gallery.

**The honest fallback that was built instead**: `knowledgebase-atlas.html` — one standalone page
that lists the three maps with their one-line purpose, their specification and artifact digests,
and links. Its limits are stated on the page itself: it is a navigational index, it is
hand-authored (no archify gate, no delivery receipt, no citation discipline), and it must not be
presented as a merged diagram. Standalone-ness of each map is preserved; nothing is duplicated.
The alternative — one genuinely merged architecture diagram — is rejected on purpose: it would
document the same content twice (two places to repair on every re-pin), and the current 18-node
runtime map already reads at the wide-viewport limit, so a ~43-node union would not be legible.

## How to refine a map

1. Edit the relevant `knowledgebase-<map>.architecture.json` (nodes, edges, boundaries, cards, or
   only `pos`/`size`).
2. Re-run that map's `finalize` command above; read its compact JSON (`status`, `gates`,
   `diagnostics`, `visualReviewRecommendation`) and repair geometry as it reports.
3. If the mapped revision changes, update `meta.repository.revision` in **all three** specs, re-check
   **every** `sources` line range against the new revision by reading the pinned blob (not just by
   letting the gate pass), then re-run each `finalize` and refresh the digest table above and the
   digests printed in `knowledgebase-atlas.html`. Note the schema caps: at most **3** `sources`
   per component and a **48-character** limit on each source label.
4. Re-measure `knowledgebase-atlas.html` (`sha256sum`, `stat -c%s`) if any of its numbers change.

Viewing requires nothing installed: each HTML is standalone.
