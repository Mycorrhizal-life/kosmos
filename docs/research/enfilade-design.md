# Enfilade design (R7 + G2) — `knowledgebase.enfilade`

Spec for the true-enfilade subsystem. Grounded in the primary source:
Nelson & Miller, *Enfiladics / General Enfilade Theory* (EnfTheory-D10,
https://xanadu.com/EnfTheory-D10).

## 0. Central tension, resolved

The core is one immutable value; beyond-RAM means not holding it whole.
Naive fixes (lazy payloads inside cosmos maps, blob indirection inside
identity) violate either core purity (`architecture_test`) or identity
sanctity (payload bytes are inside the topos recipe). Resolution: the
enfilade is **derived data** — same principle as noema/zetesis.

```
cosmos value   = logical truth, unchanged; fully loadable (small/medium)
enfilade index = derived artifact (regenerable):
                 immutable WID/DSP tree over the digest-ordered piece stream,
                 leaf blocks persisted once, content-addressed
serving        = transports MATERIALIZATE WINDOWS: pull only the blocks a
                 range/span query needs, assemble a REAL ordinary cosmos
                 value for the window — pure core runs on it untouched
```

The pure core never learns storage exists; adapters never grow a second
mutation path; every existing core function keeps working, some now against
windows.

## 1. Structures (Xu88/D10-faithful)

| Concept | Realization |
|---|---|
| istream | pieces in canonical order = sort by topos hex (content-derived ⇒ rebuild-stable) |
| WID | node width = summed children widths (upward summation, WIDative) |
| DSP | child displacement relative to parent start (downward imposition, DSPative) |
| leaves | `{digest length}` per piece — E1 tracks lengths only; content bytes live in blocks (E2) |
| granularities | **read projection** is byte-precise; **structural mutation** is piece-granular (inserts land on piece boundaries; delete-span removes whole pieces only) |
| rebalance | associative/reversible WID/DSP ⇒ rotations must be reader-invisible (D10: "you can rebalance the tree as you like without affecting its meaning") — pinned by test |

Fanout bounds: internal nodes split at 32 (17/16), keeping 10k pieces ≤5 deep.

## 2. Storage layout

```
<cosmos-path>.enfilade/
├── spine.edn          ; serialized tree (dsp/wid/block-digest per node)
└── blocks/<sha256>    ; payload bytes, write-once, idempotent by digest
```

Spine rewrite = temp+rename; torn artifacts tolerated loudly (R4 WAL tail
rule). Everything regenerable from any full cosmos snapshot — durability of
truth remains with the base stores.

## 3. Serving integration

- Gate `KB_ENFILADE=1` (+ opts key for tests); unset = byte-identical today.
- Boot: spine + metadata only; payloads never hydrate wholesale.
- `kb_page`, `kb_hyle_get`, `kb_syntagma_render`: resolve via spine,
  materialize requested windows through block reads (page caps = window size).
- `kb_stats` adjunct probe keys: RSS/block-cache hit-rate instrumentation
  so capacity numbers are measured, not hoped.

## 4. Block GC (decided)

Content-addressed stores make orphans *harmless* (correctness lives in the
spine) — GC is a janitor, not a hot-path component. Reachability mark from
the live spine under the wrapper's lock; mtime grace window
(`KB_ENFILADE_GC_GRACE_MS`, 60s default) neutralizes crash windows without
extra coordination. Policy knob:

| `KB_ENFILADE_GC` | Behavior |
|---|---|
| `never` (default) | sweep never runs; orphans counted honestly in kb_stats |
| `on-barrier` | sweep synchronously during kb_persist checkpoints |
| `eager` | sweep at every checkpoint incl. threshold-triggered |

Justified by D10: new content was "always appended to a single growing
block in external storage" — the istream is additive and pointers decide
visibility; byte-deletion was never part of the model. A persistent
universe IS the Xanadu way; `on-barrier`/`eager` exist for IPFS-style
pin-GC parity in rebuild-heavy deployments.

## 5. Milestones

| M | Deliverable | Guard rail |
|---|---|---|
| E1 | pure tree: append/insert/delete/read-span/rotate/verify/share-count | property contracts, zero I/O |
| E2 | block persistence + spine roundtrip + rebuild + torn tolerance | idempotency/corruption tests |
| E3 | gated serving + windowed materialization + probe keys | legacy suite untouched when off |
| E4 | scale soak from LOCAL cache (corpus_books + arXiv cache; no Wikipedia hammering), measured numbers into ROADMAP/README | documented measurements |

## 5.5 E5 status: binary vecstore (DONE 2026-08-27)

`knowledgebase.store.vecstore`: binary durable tier for embedding vectors.
Segments of raw little-endian fp64 bytes (append-only, torn-tail tolerant);
manifest = `{dim, segments, index {topos → {segment, offset}}}` atomically
rewritten per append. Model-scoped directories provide multi-model
isolation. `append-vector!` is idempotent (same topos + same bytes = no-op;
different bytes = append-only-contract error). `persist-vectors!` bulk-
appends in one manifest rewrite. Pure layout math in
`knowledgebase.noema.vecblocks` (no I/O). The vecstore is the storage
foundation that E6's metadata-only boot reads vectors from — E7 adds mmap
for sub-µs random access. READ path in E5 v1 = `read-vector` via
RandomAccessFile (adequate for the current scale; mmap is E7).

## 5.6 E6 status: designed, implementation deferred to next session

The metadata-only boot (§2-3) is fully specified but not yet implemented.
The implementation plan:
1. Extend `build-from-cosmos!` to also write a links artifact
   (`<cosmos>.enfilade/links.edn` = `{links-fwd links-back}` EDN map).
2. Add `KB_ENFILADE=metadata` boot gate: skips base EDN restore; loads
   spine + links + zetesis + vectors from artifacts. `:cosmos` starts
   empty; content reads materialize windows via `materialize-window`.
3. `kb_stats`/`kb_links_*`/`kb_by_author`/`kb_lookup` serve from spine
   metadata + artifacts (no window needed). `kb_hyle_get`/`kb_page`/
   `kb_syntagma_render`/`kb_cite` materialize their query-aware closure
   (§2c table). `kb_search` uses the sidecar zetesis (lexical) + vecstore
   vectors (semantic). Writes → read-only error in v1.
4. Central property test: windowed results ≡ full-cosmos results for
   every read op on every fixture.
The vecstore (E5) is the storage foundation — `read-vector` serves the
fp64 data that E7's mmap knn will consume.

## 6. Vector-cache sizing (measured 2026-08-27, cosmos-1: 7,006 hyle / 6,340 vectors × 768)

The sidecar — not the content — is the storage bill. Component shares of the
232 MB sidecar vs a 13.6 MB base file (17.1×):

| Component | Size | Share |
|---|---|---|
| envelope `:vectors` (copy 1) | 92.25 MB | 39.7% |
| graph's own `:vectors` (copy 2) | 92.21 MB | 39.7% |
| `:vecmap` (copy 3 — stripped round 8) | 92.25 MB | was 32% of pre-strip |
| graph structure (adj+levels+norms) | 11.56 MB | 5.0% |
| `:zetesis` index | 36.40 MB | 15.7% |

Per-piece: vector EDN text = 15,257 B vs avg payload 827 B = **18.5× the
content it describes** (binary would be 6,144 B — 2.5× smaller; the ratio
flips to ~1.5× for book-length payloads). Linear projection: 100k hyle →
1.6 GB sidecar / 2.5 min boot parse; 1M → 16.4 GB / ~25 min. Three
follow-ups, in cost/benefit order:

1. **DONE round 8** — `:vecmap` strip (−32%).
2. **Cheap next**: persist the graph WITHOUT its own `:vectors` (same data
   as envelope `:vectors` by construction — rehydrate at load). −40% more.
3. **Structural (R7 follow-up)**: binary vector blocks (2.5× smaller than
   EDN text) + metadata-only boot + mmap for knn — folds into the
   metadata-only-boot follow-up below.

## 7. Span-level identity (DECIDED + implemented; **recipe revised 2026-10-16**)

Span-level `kb_link` and span-methexis landed with an identity recipe; the recipe
no longer carries the text. **The `<text>` member was DROPPED from
`span/span-topos` (RULED 2026-10-16,
[`document-content-relations.md`](document-content-relations.md) §10.5 Q1):**
an extent's address is `sha256("span|<source>|<off>|<len>")`. A source is an
immutable content-addressed piece, so the extent already determines the bytes —
text in the address was redundant information (a second source of truth) and it
is what made a *remote* extent unnameable without fetching its payload. The
bytes are not uncommitted: they are validated against the source's render when
the relation is MINTED (at read/mint time, never by reifying the address into a
piece), and the relation's own identity commits to the extent. `knowledgebase.span`
owns parsing, bounds, extraction, validation, and the address recipe;
`knowledgebase.demiourgia` (`:span.admit`, span-aware link/transclude) owns the
write path; `kb_span` / `kb_spans` expose it over MCP. Bounds must land on UTF-8
character boundaries. **Existing span pieces' identities change** — the migration
re-keys them (`docs/MCP.md`, the arc's migration step).
