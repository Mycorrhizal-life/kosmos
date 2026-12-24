# Render grammar — block and source envelopes (Stage 1 spec)

**Date:** 2026-11-19. **Status:** Stage 1 spec; Stage 2 package implementation
follows only after this merges. The grammar is derived from the **serializer in
the KnowledgeBase**, not from any client parser.

## 1. Authority

- `src/clojure/knowledgebase/anagnosis.clj:96` — closed block vocabulary:
  `:heading :paragraph :list-item :code :quote :table-row :page-break`.
- `src/clojure/knowledgebase/anagnosis.clj:129-141` — `block-payload` emits the
  deterministic block string in a **fixed key order**.
- `src/clojure/knowledgebase/anagnosis.clj:152-158` — `source-payload` emits
  sorted `key=value` pairs.
- `src/clojure/knowledgebase/dispatch.clj:102` — `visible-text`: a block's own
  `:text` and a table row's `:cells`; the payload envelope is never content.
- `anagnosis.clj:88-108` — adapters are refused for unknown kinds/malformed
  blocks; the serializer is the only writer of these strings.

## 2. The grammar as data

### 2.1 Block envelope

```
block|<kind> [|text=<literal>] [|level=<int>] [|ordered=<bool>]
             [|lang=<token>] [|cells=<pr-str vector>] [|page=<int>]
```

- **Kind**: one of the seven closed kinds, emitted as its name.
- **Order**: exactly `text`, `level`, `ordered`, `lang`, `cells`, `page`.
  Readers accept any order (a known `key=` marker is the only split point) but
  the serializer always emits this order.
- **Escaping**: there is **no escaping**. Values are raw. A value may contain
  `|`, `=`, spaces and newlines (cells are `pr-str`'d vectors). A reader may
  split only on `|` followed by a **known key** and `=`.
- **`text`**: the block's visible text; absent only for `page-break`.
- **`level`**: heading level `1..6` (`heading` only).
- **`ordered`**: `true`/`false` (Clojure boolean spelling) for `list-item`.
- **`lang`**: code language token, optional (`code`).
- **`cells`**: Clojure `pr-str` of a vector of cell values (usually strings);
  the row's `text` is also present. The vector may contain `|`, commas,
  quotes, or `\n` escapes. This is **not JSON**; a JSON parser is wrong.
- **`page`**: page number for `page-break`; no `text`.
- A **structured** `piece.block` map, when present, is authoritative; the
  envelope is the fallback for pieces admitted through the string payload path.
  For a table row the structured `cells` is the cell list and the visible text
  joins them.

### 2.2 Source envelope

`source|<key>=<value>|...` with keys sorted by name. Values raw, no escaping;
keys are provenance fields (`uri`, `license`, `format`, `retrieved-at`, …).

### 2.3 Notes / messages

A note payload is either a **string** (legacy; the string is the body) or a
**record** whose `:body` is a string (`:at` is not text). A reader must handle
both shapes and must not treat the record map as display text.

### 2.4 What is NOT in the grammar

`marker` and `href` are **not** emitted by the serializer. A reader may accept
them only as extension keys, clearly labeled non-authoritative.

## 3. Cosmonaut prior art — what to keep and what was assumed

Reviewed `~/apps/cosmonaut/src/cosmonaut/render.py`.

**Right:**

- Known-key markers are the only split points; text is kept literal and is
  never parsed as Rich markup.
- The structured `piece.block` map wins over the envelope.
- Inline emphasis/strong/code pass is applied only to text after parsing.
- `render-omitted` is surfaced, not hidden.
- `member_renderables` handles titles, bounded identity-only rows, and emits
  Rich `Text` (no markup injection).

**Assumed / needs care in the clean-room package:**

- Its `ENVELOPE_KEYS` includes `marker` and `href`, which the serializer never
  emits; those are extensions and must not be described as grammar.
- It calls table cells “JSON”. The authority emits `pr-str` (Clojure vectors),
  so a JSON parser will mis-handle Clojure quoting/escapes.
- It treats `ordered` truthy for `1`/`yes`; the serializer emits `true`/`false`.
- It has no test for a literal `|level=` inside `text`, or for pipes inside
  cells; the spec must pin them.
- It has no page-break semantics or source-envelope parser.
- It assumes `kind` names outside the closed vocabulary have a `[kind]` label;
  that is a rendering choice, fine, but the parser must not invent semantics.

## 4. Fixture corpus (hostile, minimal)

1. Heading levels 1 and 6.
2. Paragraph containing `**strong**`, `*em*`, `` `code` ``, and Portuguese
   quotes `«…»` / `"…"`.
3. Quote whose text contains pipes that do **not** form a known key marker
   (e.g. `a | b`), plus a **limitation test**: a literal `|level=` is
   indistinguishable from metadata because the serializer does not escape.
   `test_literal_known_key_marker_is_a_documented_limitation` pins the parser's
   behavior (it keeps the pre-marker text and consumes `level`); the spec records
   this as a known limitation, not a parser trick.
4. Unordered and ordered list items (ordered with/without marker extension).
5. Code block with and without `lang`, including leading/trailing blank lines.
6. Table row where a cell contains `|`, a comma, a double quote, and a
   newline escape; cells both structurally and via envelope.
7. Page break with `page=3` and no text.
8. Unknown kind (`fancy`) and malformed `level=x`.
9. Source envelope with URI/license values containing `:` and `|`.
10. Note payload as a string and as a record (`:body`); record without body.
11. Structured `piece.block` overriding an envelope.
12. Missing/empty payload (bounded row) and `render-omitted`.
13. A syntagma whose members mix structured and envelope blocks.

Each fixture must round-trip the **visible text** (dispatch `visible-text`
semantics) and never re-order or escape content.

## 5. Stage 2 package contract (kosmos-render)

- New installable package `~/apps/kosmos-render`, clean-room against this spec
  (not a copy of cosmonaut's module).
- Pipeline: `parse en envelope -> typed block tree -> Rich renderables`.
- Tier-aware: ASCII default, Unicode opt-in; tables degrade honestly
  (`table truncated`) under a width budget, never silently.
- API (proposal):

```python
parse_block(payload: Any) -> Block
parse_source(payload: Any) -> SourceRecord
parse_note_payload(payload: Any) -> NoteBody
render_blocks(blocks, *, unicode=False, width=None) -> list[Renderable]
```

- `Block` is a typed union (`Heading`, `Paragraph`, `ListItem`, `Code`,
  `Quote`, `TableRow`, `PageBreak`); unknown kinds remain `UnknownBlock` with
  literal text, never dropped.
- No client-side address derivation; no store access; pure values in/out.

## 6. Hartig reader mode (first consumer)

- Visualizer gains `(r)` reader mode for `syntagma`/`note`/`source`/`block`
  members: hierarchical syntagma rows, typed blocks, source provenance.
- Existing extents stay marked **and clickable** (wrapped-geometry rule already
  used by chat): quoted extents in the rendered text keep their topos action.
- `(r)` toggles **raw wire view** whose bytes equal the pre-reader rendering
  exactly (byte-equality test).
- Before/after frames recorded (painted-text law).
- Cosmonaut convergence is a separate follow-up note in PROGRESS, not a fork.

## 7. Acceptance

1. This spec merges **before** Stage 2 code.
2. `kosmos-render` suite green on the hostile fixtures above.
3. Hartig reader-mode before/after frames; extents clickable; raw bytes equal.
4. Emphasis/table/Portuguese-quotes fixtures pass.
5. README/glossary mention reader mode (coordinate one writer with the docs
   pass).
