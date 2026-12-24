# Slice B: the one-call ingest path, and what it costs in agent-visible bytes

**Date:** 2026-11-17. **Author:** `example/install`.

## 1. What changed, in the SPI's own terms

The format SPI already did HTML (jsoup), docx, markdown and text, and `anagnosis/formats/pdf.clj` already
normalised externally extracted text (form-feed page splits, de-hyphenation, repeated header/footer
dropping). What did not exist:

| gap | now |
|---|---|
| no docling backend, no env contract | `knowledgebase.transport.pdf-docling`: `KB_PDF_DOCLING_PYTHON` or `KB_PDF_DOCLING_VENV`, under `transport/` because it spawns a process, and a **typed** `{:error :no-pdf-backend :looked-for [...]}` refusal — never a fallback to whatever `python` is on PATH |
| no yield gate | `pdf/yield-verdict`: below **1 KB of extracted text per MB of PDF** the answer says `:needs-ocr` |
| no page-map check | `pdf/page-markers` + `pdf/page-map-check`: markers must be **contiguous 1..N and N == pdfinfo's page count**, else `{:error :page-map-mismatch}` |
| counts only, no addresses | `summary-row`: the one-call answer carries the document topos, its source topos, block count, each block's topos, `:idempotent`, plus `:extractor`/`:yield`/`:page-map` for PDFs — and **no payload** |

## 2. Acceptance, executed

One call over a directory containing an HTML file and a real 6-page scanned PDF, against a scratch store
under `/tmp` with `KOSMOS_REGISTRY=off` (identifying values omitted by the case-data rule):

```
documents: 2 | ingested: 2 | hyle: 89
  <scanned.pdf>   status=ok  topos=<64-hex>  source=<64-hex>  blocks=100
                  extractor=docling  pages=6  yield=ok  page-map=ok
  <note.html>     status=ok  topos=<64-hex>  source=<64-hex>  blocks=4
```

- **The same SPI call shape** handled both formats.
- **`page-map=ok`** on the scanned book: the docling backend exports per page, so the markers are page
  numbers (6 markers, `pdfinfo` 6).
- **The yield gate refuses the ledger's original sin.** With docling absent (the typed refusal fires and
  the driver falls back to `pdftotext`), the same PDF reports
  `{:verdict :needs-ocr :text-bytes 6 :pdf-bytes 2521272 :text-bytes-per-mb 2 :floor-bytes-per-mb 1024}`
  — 6 bytes of text from 2.5 MB, flagged rather than embedded. That is the same shape as any deck
  whose few KB of titles would otherwise become "content".
- With no backend configured at all, the adapter's refusal reads:
  `:no-pdf-backend`, `:looked-for ["KB_PDF_DOCLING_PYTHON" "KB_PDF_DOCLING_VENV"]`, and a message naming
  the contract.

## 3. The measurement the maintainer asked for

Three documents through the one-call path (a scanned PDF of a few MB, an HTML note, a markdown note), one
invocation, one answer:

| | value |
|---|---|
| documents / blocks / piece topoi | 3 / 108 / 108 |
| source bytes on disk | ~2.5 MB |
| **ONE-call answer, agent-visible** | **8,300 bytes (0.003× the source)** |
| baseline: old path's wire, ledger's 10 KB per block × 108 blocks | 1,105,920 bytes |
| **reduction in agent-visible bytes** | **≈133×** |

**Where the baseline comes from, and what it is not.** The ledger measured the old path at *10 KB
round-trip per 1.1 KB block — a ~9× amplification* (`target/user-cosmos/ledger.md:125`), because (a) one
JSON-RPC call per piece and (b) the admit RESPONSE echoes the piece. The 1.1 MB above is that constant
applied to this run's block count; it is a **model from a measured constant, not a re-run of the old
path** — re-running it would mean writing to the corpus lane's store, which this slice is forbidden to
touch. Treat 133× as the right order of magnitude with a stated derivation, not as a fresh measurement of
the old path.

**Most of the 8.3 KB is addresses, and that is the point.** 108 block topoi at 64 hex characters are
≈7 KB of it. Those addresses are what a caller needs to link, cite and transclude without ever holding the
document. A caller that only wants counts can drop `:piece-topoi` and the answer falls to well under 1 KB
for the same three books; the flag that would expose that as an option is not in this slice.

## 4. What is NOT done, stated rather than implied

- No `kb_ingest` MCP verb was added. The row preferred a flag on existing verbs, and the one-call surface
  that exists (`scripts/anagnosis_ingest.clj`) is the driver form of it; moving it onto the MCP surface is
  a separate change with its own skill-catalogue gate.
- The docling backend is invoked **per document**; the batch-style amortisation (model load once, N books)
  lives in the corpus tooling, not here. For 3 books it costs ~22 s wall, dominated by model load.
- No heading inference from PDF structure (docling's markdown headings do come through, but they are the
  extractor's, not the SPI's).
