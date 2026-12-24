# Deterministic ingest — normalization and byte-coherence contract

`cosmos ingest` turns one document into content-addressed hyle. The promise is narrow and
testable: **the same source bytes plus the same filename/options (or an explicit title)
and the same tool versions produce the same topoi**. (The filename is a title fallback for
formats without an embedded title, so renaming a plain-text file changes its title and
therefore its topoi; supply the same title to make renamed files equivalent.) A re-ingest
computes the proposed sequence before writing and reports exactly what moved by page;
`--dry-run` writes nothing.

This document is the pinned, human-readable form of the rules the driver implements
(`knowledgebase.transport.ingest`, `knowledgebase.anagnosis`). Every rule below traces to
a paid incident in this repository — the unit is the lesson, not preference.

## 1. Supported input and extractors

| CLI format | Adapter | I/O | Notes |
|---|---|---|---|
| `pdf` | `anagnosis.formats.pdf` + external extractor | `pdftotext -layout` + `pdfinfo` (or optional docling) | requires `poppler-utils`; absence is a typed `:tool-missing` |
| `epub` | `anagnosis.formats.epub` | in-memory ZIP + existing jsoup HTML adapter | OPF spine order; percent-encoded hrefs decode UTF-8; missing spine entries are `:malformed-document`, never silently dropped |
| `html` | `anagnosis.formats.html` | jsoup `Jsoup/parse` (pure string parse) | no external tool |
| `md` | `anagnosis.formats.markdown` | pure parser | no external tool |
| `txt` | `anagnosis.formats.text` | pure parser | no external tool |

### Tool versions

`pdftotext` and `pdfinfo` are both required for PDF ingest. They are refused loudly when
absent (`:tool-missing` with the install hint `install poppler-utils`). The exact
`pdftotext -v` string is stored on every derived PDF piece as `:tool-version`
(verified here with `pdftotext version 24.02.0`); an extractor upgrade therefore changes
the generator stamp and is visible in a dry-run diff. No hard version gate is imposed:
any version whose executable answers and emits valid page output is accepted, and its
version is recorded so the claim is auditable.

Optional docling remains available through `KB_PDF_DOCLING_PYTHON` or
`KB_PDF_DOCLING_VENV` (`knowledgebase.transport.pdf-docling`). When configured, its
per-page markdown is validated against `pdfinfo` page count and passed through the same
canonicalizer. Marker and docling are not installed by the core (the runtime dependency
count stays at the three declared in `deps.edn`).

## 2. Canonical normalization (pinned as data)

The normalized text is produced by these exact steps, in this order:

| Step | Rule | What it prevents |
|---|---|---|
| 1. BOM | remove one leading U+FEFF | invisible byte difference |
| 2. Unicode | Unicode **NFC** (`Normalizer.normalize`) | canonically equivalent strings hashing differently |
| 3. Line endings | `\r\n` and lone `\r` → `\n` | checkout/platform-dependent bytes |
| 4. Trailing space | remove trailing spaces/tabs on each line | incidental editor whitespace |
| 5. Blank runs | collapse 3+ consecutive `\n` to two | accidental vertical whitespace (prose only) |
| 6. Edges | trim leading/trailing whitespace of the extracted text | page-edge artefacts |

`:code` blocks apply **steps 1–4 only** (no step-5 blank-run collapse, no step-6 edge
trim), so code indentation and blank lines survive.

**Not collapsed deliberately:** horizontal whitespace inside a line (layout and code
indentation are content), code fences, table cell separators inside a cell value, and
inline markup. Text blocks are normalized individually; code blocks keep their line
layout except steps 1–4.

### Page sentinels

The canonical PDF text is:

```text
<!-- page: 1 -->
<normalized page 1 text>
<!-- page: 2 -->
<normalized page 2 text>
```

Page numbers come from the **page objects**, never from the position of a post-filter
split. For `pdftotext -layout`, pages are split on the extractor's form feeds and the
count must equal `pdfinfo`'s `Pages:` value; a mismatch refuses with
`:page-map-mismatch` before anything is admitted. An empty extraction is represented as
one empty page per real page (so the substance gate below refuses it as `:needs-ocr`
rather than mislabelling a scan as a one-page document). Optional docling exports one
marker per page object; markers must be contiguous `1..N` and match `pdfinfo`.

The adapter also accepts already marked text directly (used by the driver above); marker
numbers are read from the sentinels, never renumbered by position. This is the fix for
the 262/244 shift incident: a page that produced no layout boundary used to shift every
later label.

### Scrub rules

The deterministic ingest path passes `:scrub? false` to the PDF adapter. Therefore:

| Rule | Status |
|---|---|
| Repeated-edge header/footer heuristic (`repeated-edges` with ≥3 pages) | **disabled** — a heuristic may not invent a content difference |
| Explicit header/footer scrub list | **empty in v1** (not silently inferred) |
| Markers themselves (`<!-- page: N -->`) | structural; never treated as body words |
| Blank-line collapse | section 2 steps 5–6 only |

If a future explicit scrub list is introduced it must be a pinned list of exact lines or
explicit patterns in this document; it may not be a heuristic.

### Chunking rule

- Maximum chunk size: **4000 Unicode code points**.
- Overlap: **0**.
- Only `:paragraph`, `:quote`, and `:list-item` blocks longer than the limit are split;
  the split point is the last whitespace at or before 4000, falling back to an exact cut
  if a single token exceeds the limit.
- A split preserves the block kind and fields (e.g. `:ordered?`).
- `:page-break` sentinels, headings, code blocks and table rows are never split and never
  crossed by a chunk. A chunk therefore never straddles a page sentinel.

## 3. Generator stamp

Every derived piece's `:provenance` carries the generator map (the syntagma piece gets it
through `compose-syntagma`, blocks through `block-piece`, and the source record merges it
into its provenance):

```clojure
{:tool "pdftotext"                 ; or anagnosis / docling
 :tool-version "pdftotext version 24.02.0"
 :args-hash "<sha256 of pinned options>"
 :source-sha256 "<sha256 of input bytes>"
 :normalized-sha256 "<sha256 of canonical text>"}
```

`args-hash` pins the format, `--kind`, chunker (`4000`, overlap `0`) and normalization
version (`nfc-lf-trim-collapse-3nl-v1`). The source record also carries `:book` and
`:kind`; its provenance is part of its address, so a generator change is a visible
re-ingest change rather than a silent replacement.

## 4. Author and identifiers

**Author (required):** every ingest call requires `--author <operator>/<agent>` (the
driver API's `:demiourgos`/`:author`). A missing or malformed author is a typed
`:missing-author`/`:bad-author` refusal, CLI exit 2; there is no generic build default.
This follows the repository's per-agent attribution rule: a generic label is a defect in
the trail.

- A document title is the parsed document title (HTML `<title>`/`<h1>`, EPUB OPF
  `<dc:title>`, Markdown first `#` heading, docx Title), else the filename stem, else
  `book-<first 12 hex of source-sha256>`.
- `:book` is a lowercase ASCII slug of the title; if the slug is empty (for example a
  Cyrillic-only filename), it becomes `book-<first 12 hex of source-sha256>`. An empty
  `:book` is never emitted; the identifier refuses emptiness with a stable fallback.

## 5. Fail-loud substance gate

- Child process exit status is captured from `ProcessBuilder.waitFor`, never from a shell
  pipeline; stdout and stderr are captured to PID-unique temp files
  (`cosmos-ingest-<pid>-*`), not `/dev/null`.
- A missing tool is `:tool-missing`; a non-zero extractor exit is `:extractor-failed`; a
  timeout kills the process tree and is `:extractor-timeout`.
- EPUB spine entries missing from the archive or manifest are `:malformed-document`
  (naming the missing path/idref), never an empty chapter.
- A PDF is refused as `:needs-ocr` when `words == 0`, or when it has at least 5 pages and
  fewer than 25 words/page **and** fewer than 25 CJK characters/page. The refusal carries
  `:pages`, `:words`, `:cjk`, `:words-per-page`, `:cjk-per-page`, thresholds, and
  `:min-pages` — the measured count, not a silent classification. This is the
  `THIN_NOT_TEXT` lesson: an empty extraction with exit 0 is not content.

## 6. Re-ingest diff and `--dry-run`

Before writing, the driver computes proposed block topoi from the normalized document and
compares them with the existing document's sequence at
`syntagma-topos(title, demiourgos)`. The report contains:

- `:pages` — one row per page: `{:page N :status :unchanged|:added|:changed|:removed
  :added [topos …] :removed [topos …]}`;
- `:changed-pages` / `:added-total` / `:removed-total` and `:changes?`;
- `:generator-changed?` when the existing source provenance differs from the new stamp;
- `:source-sha256`, `:normalized-sha256`, `:generator`.

Same bytes re-ingested: every page is `:unchanged` and `:changes?` is `false`. A single
touched PDF page changes only that page's block topoi; sibling pages retain the same
bit-for-bit addresses. On an actual write, a changed document is refused by the write
surface with `:collision` (the old addresses are not overwritten); `--dry-run` makes the
same report without writing.

## 7. Batch and verification

```sh
./bin/cosmos ingest --cosmos /tmp/cosmos.edn pdf "$PWD"/book.pdf --author ada/scribe --json
./bin/cosmos ingest --cosmos /tmp/cosmos.edn pdf "$PWD"/book.pdf --author ada/scribe --dry-run --json
./bin/cosmos ingest-dir --cosmos /tmp/cosmos.edn ./books --author ada/scribe --filter '*.pdf' --json
./bin/cosmos verify --cosmos /tmp/cosmos.edn
```

`bin/cosmos` chdirs to the repository root; pass absolute file paths (or `"$PWD"/…`)
from another working directory. `--filter` is anchored to the whole basename or relative
path (`*.pdf` does not match `a.pdf.txt`). `--author` is mandatory.

`ingest-dir` emits one row per file; unsupported extensions and filter misses are
`:skipped` with a reason and do **not** make the exit nonzero. A refusal (missing tool,
thin scan, extractor failure, collision) is an error row and exits `1`. Successful rows
are persisted through the session barrier and the resulting cosmos is verified before it
is saved.
