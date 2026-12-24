# ASCII 3D legibility — a render-pass proposal

**Date:** 2026-11-18. **Status:** design-first (UAT 3/3). **Gate:** no render
code changes until this proposal is approved; it lists the decisions the
maintainer must make.

Case rule: this repository carries no case values. The frames and numbers below
come from a **synthetic 21-node graph** (placeholder labels `DOC-1`, `NOTE-1`,
`BLOCK-1`), not from an investigation. The same measurements will be repeated
on a real cosmos after the gate; those numbers stay in the case, not here.

## Verdict being answered

> The 3D ASCII output is not optimized for human eyes.

The current renderer (`src/hartig/app.py::GraphView.render`, `graph.py::place`)
draws a hop-ring layout with one line glyph per relation and a label per node.
Measured on the synthetic graph at 120x30:

| Metric | Current |
|---|---|
| Edge cells drawn inside a node label's rectangle | **70** |
| Node labels with a full cell-gap from their edges | no (edges abut the glyphs) |
| Distinct visual weights for depth (hop) | 0 (all nodes/edges the same weight) |
| Relation glyphs | 3 (`-` link, `:` span, `.` member) |
| Occlusion (edge stops before a node) | none (edges run under labels) |
| Label collision strategy | none (labels are written over whatever is there) |
| Fog/density cue for far rings | none |

The 70 is a **draw-buffer** count: cells the edge pass wrote beneath a label
box, counted before labels overwrite them. It is not recoverable from the
printed ASCII, where the box has already hidden the edge. The frame-level
count is different: **9 glyph→label transitions before, 0 after** (a line
glyph immediately adjacent to a box border). A naive scan of the printed frame
is inflated by the 21 hyphens inside `DOC-1`/`NOTE-1`/`BLOCK-1`, which look
like edge glyphs; the transition count is the clean before→after.

The draw-buffer cells are the mechanical part: an edge that disappears under a
label is an edge the reader cannot follow, and the line stub that re-emerges
makes two unrelated nodes look connected.

## What the field does

Short notes from the scan; the maintainer's reference set (Grow Now! Games) is
folded in at the end, with its mechanisms mapped for a terminal above.

- **ASCII is pixels with a density ramp.** kciter's 2024 renderer treats each
  cell as a large pixel, converts shading to a character ramp, and derives
  perspective from lines plus light/shade. Monospace is a hard constraint; the
  ramp (not color alone) carries form. ([ref](#refs))
- **Visibility first, then shading.** asciicker (3D ASCII game concept, MIT,
  2019) and the terminal raycaster projects both rely on per-cell visibility
  (z-buffer / ray hit) and distance-based shading before glyph selection; a
  glyph is only chosen once the cell knows what is in front of it.
- **Glyph + color are paired channels.** Dwarf Fortress' tilesets and character
  table are designed around glyph–color pairs at a fixed cell size; Caves of Qud
  uses foreground/background color pairs and lighting/fog-of-war to separate
  depth and attention. Neither relies on position alone.
- **Terminals are not VGA.** Cell aspect is roughly 2:1, and glyph coverage
  varies by font; ambiguous-width characters (box drawing, some symbols) are
  unsafe. A legible renderer must ship an ASCII-only fallback and stay within a
  palette the terminal actually advertises.

## Digested mechanisms (reference → what Hartig can borrow)

The reference is a GPU/WebGL prototype; the borrowable parts are the ideas, not
the stack. Mapped to a terminal:

1. **Glyph+color as one unit, one write per frame.** The prototype prerenders
   every (char, color) pair into an atlas and uploads one buffer. Terminal
   analogue: build the frame as **style runs** (one string per foreground/
   background pair), paint ANSI per run, and write the frame **once** — never
   cell-by-cell. Budget the grid from terminal metrics: 120x30 (3,600 cells) as
   the default, 180x80 (14,400) only on large terminals, and choose it from the
   terminal size and cell aspect, not from the node count.
2. **Cell aspect is a first-class constant.** Their atlas is tuned to font
   metrics (11 px cells on a 9 px row pitch). Hartig's rings must bake the
   ~1:2 width:height cell aspect into the projection (the current pass separates
   x/y radii, but the constant is implicit); a circular projection on a
   character grid smears depth and is a likely cause of the "not optimized for
   human eyes" verdict. Name the constant and test frames at 80x24 and 120x30.
3. **Kind is world data, not renderer guesswork.** Their worldgen emits tile
   kind/hue/light/window style and the renderer reads it. Hartig: one table maps
   piece kind (and relation) to hue + glyph; the render pass looks it up and
   never invents identity. The table belongs with the model/contract, not in
   ad-hoc branches.
4. **Luminance→glyph ramp with silhouette-aware boundaries.** Raycast
   luminance ranks against a density ramp; for legibility the ramp keeps
   **high-contrast boundary glyphs and low-density interiors**. Terminal: node
   boxes are the high-contrast boundary; interiors/ground stay sparse; edges use
   the ramp's middle; distance fog dims and thins toward the outer hops.
5. **A degradation ladder with one semantics.** Their tiers are WebGL, Canvas2D
   and per-cell fillText. Hartig: **full color + fog → mono ramp → minimal
   (ASCII glyphs, no fog)**, each still legible and each selected from the
   terminal's advertised capability, with the active tier named in help/status
   (the same honest-degradation rule the transform menu already follows).
6. **Keep the engine/renderer seam.** Their world+generation and atlas+buffer
   are separate layers. Hartig's analogue is `graph.py` (the model: nodes,
   hops, layout inputs — render-agnostic) versus the render pass (ramp, atlas
   of glyphs/styles, occlusion). The pass must not move layout policy into the
   renderer or terminal I/O into the model.

## Principles for the pass

1. **Depth is a render channel, not just radius.** The same node at hop 0 and
   hop 3 must differ in weight (and optionally density), so the reader can
   recover structure from any local crop.
2. **Nodes are silhouettes.** A label is a solid box: edges are occluded by it
   and stop at its border with a one-cell gap. A line never enters a box.
3. **Edges are typed and prioritized.** Relation is visible in the glyph and in
   the weight; far/high-density edges recede rather than compete.
4. **Labels are placed, not dumped.** Bounded width per ring, deterministic
   collision search, full title on selection.
5. **Capability-aware and stable.** ASCII fallback; deterministic frames; no
   jitter; a colorblind-safe palette where color is used.

## Proposed pass (concrete)

### `graph.py` — layout

- **Ring radii scale to the canvas** rather than a fixed step: resolve
  `radius_x`/`radius_y` from `(width, height, max_hop)` with a 2:1 aspect
  correction, so a dense ring gets circumference proportional to its node
  count.
- **Per-ring label budget:** `label_width = clamp(W // max(1, ring_size) - 3,
  7, 20)`. Full titles return in the status/selection line; the box keeps a
  stable short title.
- **Collision-aware placement:** for each node in `(hop, topos)` order, try the
  ideal ring slot, then deterministic offsets (`dy = 0,±1,±2…; dx = 0,±2,±4…`),
  accepting the first rectangle with a one-cell margin from every placed
  rectangle. Record the rectangle for the renderer; count unplaced nodes and
  report them rather than silently stacking.
- **Edge order:** links, then spans, then member arcs — background edges first
  so a structural edge wins a shared cell.
- Camera (`pan_x/pan_y/zoom`) applies after layout, as today.

### `app.py` — render pass

Three ordered passes over one character grid:

1. **Background edges.** For every visible pair, walk the cells; skip any cell
   inside a node rectangle **plus a one-cell pad** (occlusion), skip cells
   already claimed by a higher-priority relation, and draw the relation glyph
   (`-` link, `:` span, `.` member, `/` methexis). A crossing cell becomes `+`
   when two edges meet.
2. **Silhouettes.** Write each label as a solid block: `Rich` style with a
   per-depth `bgcolor` (dark, neutral shades) and a foreground that follows the
   depth band. The box is the occlusion proof and the silhouette.
3. **Selection/status overlays.** Reverse video for the selected node; the
   status line carries the depth band legend (`hop0 … hop3+`) and mode/zoom.

**Depth bands** (default, truecolor; 256/16 fallbacks in the table below):

| Hop | Foreground | Background | Weight |
|---|---|---|---|
| 0 | near-white | #1f2937 | bold |
| 1 | light gray | #111827 | normal |
| 2 | mid gray | #0b1220 | dim |
| 3+ | dark gray | #070b14 | dim |

Color is redundant: glyph, position and weight also encode depth, so a
monochrome or colorblind terminal loses no structure.

**Relation glyphs / terminal ramps:**

| Relation | ASCII | Unicode (optional) |
|---|---|---|
| link | `-` | `─` |
| span | `:` | `┄` |
| member | `.` | `·` |
| methexis | `/` | `╱` |
| crossing | `+` | `┼` |

`--ascii` (or `HARTIG_ASCII=1`) forces the ASCII column; Unicode box-drawing is
opt-in because glyph coverage is font-dependent.

**Fog/density (optional, off by default):** for hop ≥ 3, empty cells inside the
ring band receive a sparse `·` at a fixed density derived from the hop (no
randomness; a hash of `(x, y, hop)`), thinning with distance. The toggle is `f`
and the status line reports it. Fog never writes over edges, boxes, or the
selected node. Default off: density is the easiest rendering cue to turn into
noise.

### Performance

- Render into one frame buffer and emit it as **style runs in a single write**
  (never per-cell writes); the reference's atlas idea maps to a cached
  (glyph, style) table here.
- Cache the placed rectangles and the visible set per `(layout, depth, camera)`.
- Per frame: `O(cells + Σ edge_length)`, with the synthetic frame at 215 edge
  cells and 21 labels taking well under a millisecond in Python; target ≤16 ms
  for 200 nodes at 120x30, measured in the implementation pass.
- Re-render only on input/layout change; no timer-driven animation.

## Before / after (same synthetic graph, 120x30)

Frames are plain text; the depth bands (background shades) and the selection
style cannot show here. The measured difference is the occlusion: the current
pass writes 70 edge cells under label rectangles in the draw buffer and the
printed frame shows 9 glyph→label transitions; the proposed pass suppresses
every such edge (79 attempts, one-cell pad) and the frame has 0 transitions.
Labels also gain a cell gap.

**Before — current renderer** — excerpt of the 120x30 frame (17 rows shown)

```text
                                                       [B BLOCK-1]
                                                            -
                                                            -
                              [B BLOCK-8]                   -                   [B BLOCK-2]
                                    --                 [N NOTE-1]                  --
                                      -       [N NOTE-10]   -  [N NOTE-11]        -
                                       -[N NOTE-9]   ---    -    --   [N NOTE-12]-
                                        --       ---------- - ----------       --
                   [B BLOCK-7]       [N NOTE-8]---------[S DOC-1]--------[N NOTE-2]   -----[B BLOCK-3]
                              ----------         ---------- - ---   --[N NOTE-3]------
                                        [N NOTE-7]    --    -    --
                                               [N NOTE-6]   -  [N NOTE-4]
                                        --------       [N NOTE-5]        --------
                              [B BLOCK-6]                   -                   [B BLOCK-4]
                                                            -
                                                            -
                                                       [B BLOCK-5]
```

**After — edges occluded by silhouettes, one-cell padding, collision-spaced
labels** — excerpt of the 120x30 frame (17 rows shown)

```text
                                                       [B BLOCK-1]
                                                            -
                                                            -
                              [B BLOCK-8]                   -                   [B BLOCK-2]
                                    --                 [N NOTE-1]                  --
                                      -       [N NOTE-10]   -  [N NOTE-11]        -
                                        [N NOTE-9]   ---    -    --   [N NOTE-12]
                                        --       ---------- - ----------       --
                   [B BLOCK-7]       [N NOTE-8] ------- [S DOC-1] ------ [N NOTE-2]   ---- [B BLOCK-3]
                              ----------         ---------- - ---   - [N NOTE-3] -----
                                        [N NOTE-7]    --    -    --
                                               [N NOTE-6]   -  [N NOTE-4]
                                        --------       [N NOTE-5]        --------
                              [B BLOCK-6]                   -                   [B BLOCK-4]
                                                            -
                                                            -
                                                       [B BLOCK-5]
```

The visible difference is the gap: `[N NOTE-8] ------- [S DOC-1]` instead of
`[N NOTE-8]---------[S DOC-1]`, and no line begins on a glyph. With the depth
bands applied, the far ring (upper/lower blocks) also recedes instead of
competing with the centre.

## Gate — decisions to approve before implementation

1. **Palette:** truecolor depth bands as tabled, with 256/16 fallbacks; or a
   single-weight, glyph-only depth cue on very limited terminals. The selected
   degradation tier (full color + fog / mono ramp / minimal) is named in
   help/status.
2. **Unicode:** keep ASCII as the default with `--ascii`/env opt-in for
   box-drawing; or invert it.
3. **Label policy:** per-ring width budget + full title in the status line.
4. **Fog/density:** default off, `f` toggle, hash-based (deterministic).
5. **Occlusion padding:** one cell (edges stop before the box); confirm or set 0.
6. **Node silhouette:** background-colored boxes (needs a terminal with
   background color); confirm or fall back to bracketed labels only.

No implementation of this pass is included in this change. A follow-up strand
implements it only after these decisions; its acceptance repeats the metrics
above on a real cosmos and reports the before/after frames there.

## References

- kciter, “Building an ASCII 3D Renderer”, 2024-03-03 —
  <https://kciter.so/posts/ascii-3d-renderer/en/> (ASCII as pixels, shading
  ramps, monospace constraint).
- asciicker, 3D ASCII game concept (MIT), 2019 —
  <https://github.com/msokalski/asciicker> (real-time per-cell visibility;
  covered by Hackaday, 2020-01-01:
  <https://hackaday.com/2020/01/01/explore-this-3d-world-rendered-in-ascii-art/>).
- `justMoritz/3d-game-engine` — ASCII raycaster with looking up/down —
  <https://github.com/justMoritz/3d-game-engine>.
- `bigphu/3d-ascii-renderer` — header-only 3D ASCII renderer —
  <https://github.com/bigphu/3d-ascii-renderer>.
- Dwarf Fortress Wiki, “Tilesets” and “Character table” —
  <https://dwarffortresswiki.org/index.php/Tilesets> (glyph/color pairs at a
  fixed cell size).
- Caves of Qud Wiki, “Visual Style” and “Modding: Colors & Object Rendering” —
  <https://wiki.cavesofqud.com/wiki/Visual_Style>,
  <https://wiki.cavesofqud.com/wiki/Modding:Colors_%26_Object_Rendering>
  (foreground/background pairs, restrained palette, lighting).
- **Grow Now! Games — ASCII City** (the maintainer's reference set; closest
  working precedent for this pass). A solo dev's walkable 3D cyberpunk city
  rendered as character cells: a 283 KB Rust/WASM ray-caster at roughly
  120x56 characters, with per-cell depth and occlusion. Coverage is included
  because the reviews independently converge on the legibility problem this
  proposal addresses ("not the easiest thing on the eyes" at that density).
  - Studio: <https://www.grownowgames.com/> · about:
    <https://www.grownowgames.com/about>
  - Original video, “A walkable ASCII cyberpunk city in one HTML file”:
    <https://www.youtube.com/watch?v=3YtygAx_C6A>
  - Update video, “ASCII City Update 1: Interiors, Elevation & Skyscrapers”:
    <https://www.youtube.com/watch?v=UCKEDWowc0o>
  - Tom's Hardware, 2026-08-22 — “Walk through a 3D cyberpunk city built
    purely from ASCII characters”:
    <https://www.tomshardware.com/tech-industry/ascii-cyberpunk-city-prototype-runs-on-rust-webassembly-engine-and-webgl-shaders>
  - PC Gamer — “Lone game dev builds an explorable cyberpunk city almost
    entirely out of ASCII characters”:
    <https://www.pcgamer.com/hardware/lone-game-dev-builds-an-explorable-cyberpunk-city-almost-entirely-out-of-ascii-characters>
  - Gizmodo — “This 3D ASCII Cyberpunk City Should Absolutely Be Turned Into a
    Full Game”:
    <https://gizmodo.com/this-3d-ascii-cyberpunk-city-should-absolutely-be-turned-into-a-full-game-2000799927>
  - XDA — “Someone built a 3D cyberpunk city entirely from ASCII characters,
    and it's shockingly impressive”:
    <https://www.xda-developers.com/someone-built-3d-cyberpunk-city-entirely-from-ascii-characters-shockingly-impressive>

## APPROVED — 2026-11-19 (maintainer, via director)

The gate is resolved; all six decisions accepted the proposal's own
recommendations:

1. **Palette:** truecolor depth bands with the 256/16 fallback ladder; the
   active tier is named in help/status.
2. **Character set:** ASCII is the default; box-drawing Unicode is behind an
   opt-in flag.
3. **Labels:** a per-ring width budget on canvas, with the full title in the
   status line.
4. **Fog/density:** off by default; the `f` key toggles it; the pattern is
   hash-deterministic.
5. **Occlusion padding:** one cell — edges stop before every box.
6. **Silhouettes:** background-colored boxes, with the bracketed-label
   fallback where background color is unavailable.

**Implementation strand (render-only):** the pass is implemented in
`graph.py` (canvas-scaled rings, per-ring label budget, one-cell-margin
collision placement, orthographic depth) and `app.py` (`render_cells`:
background edges → fog → silhouettes; depth bands; glyph sets; capability
detection). Gesture/camera semantics are a separate lane and unchanged by this
pass. Acceptance re-runs the metrics on a real cosmos, exercises the three
tiers and both glyph sets, and checks fog parity across two renders.
