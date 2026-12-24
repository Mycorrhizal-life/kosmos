# The personal book cosmos — full build, measured (2026-10-25)

**What this is.** The committed record of the full build behind `target/user-cosmos/` (derived,
gitignored): two libraries, one store, every mutation over the HTTP MCP surface, INGEST-ONLY until
the GPU/embedding decision. The run-time ledger (`target/user-cosmos/ledger.md`) carries the process
notes; this note carries the numbers and the corrections that must survive a `git clean`.

**Driver:** `scripts/user_cosmos_build.clj` (committed `1954fc7`). **Pages of measurement:**
`target/user-cosmos/build-4k.log`, `embed-4k.log`, `report-build.edn`, `build-state.edn`.

## The corpus, as built

| | |
|---|---|
| candidates | **251** files from two roots (228 pdf + 20 epub + 3 txt), 2.00 GB |
| ingested | **178** books before the re-extraction (see the defect below), +60 recovered |
| genuine scans | **13** of the original 73 `needs-ocr` (0-word text layer; one has 100 words) |
| blocks | **22,078** at 4,000-char chunks (median block 5,258 chars, p90 7,181) |
| pieces | **22,422** = 22,066 distinct blocks + 178 documents + 178 source records |
| store | 257,563,734 B; sidecar 163,944,960 B (the zetesis text index) |
| verification | `bin/cosmos verify` → `{:status :ok, :verified true, :hyle 22422}` |

**Ingest cost:** 22,703 MCP calls, 255,228,906 B request / 516,607,545 B response, **1,569,930 ms
(26.2 min)**. Bookkeeping dropped 3,996 chunks of 26,074 (15.3%): `:index` 1,894,
`:front-matter-copyright` 1,344, `:bibliography` 442, `:too-short` 271, `:toc` 45.

**Embed cost (bge-m3, 1024 dims, GPU):** 22,422 vectors in 23 fills, **8.8 vectors/s at the median
block size** (113.4-141.2 s per 1,000), tier 236 MB at 8,192 B/vector. The install seat's 31.5/s is
for 1,150-char texts; block size, not the model, sets throughput.

## The three defects this build found, with before/after

**1. An UNQUOTED path misclassified 57 books as scans.** `extract-book!` concatenated the file path
into a shell command without quoting it. Any filename containing a space (57 of the 73 candidates)
became several arguments, `pdftotext` wrote nothing, `2>/dev/null` swallowed the error, and the
yield gate — a RATIO, correctly — saw 0 bytes and said "scan". Before/after on the same book:
`marques-guerrila-warfare-and-tactics-in-urban-environments` → **0 B** (unquoted) vs **18,894 words**
(quoted). Cost: a corpus that looked complete at 22,422 pieces was missing 57 books, **including
SICP (1,398,954 B of text), the Rust book (1,488,944 B), Living Clojure (379,696 B), the Go book
(1,168,873 B) and Deleuze/Guattari (1,941,940 B)**. Fixed with a `shq` wrapper; the repair is
purely ADDITIVE because the `needs-ocr` path admits nothing.

**2. The `needs-ocr` classification, published with its two criteria.** A later reader must be able
to reproduce the number, so the criteria are stated rather than the count:

- **quoting-bug victims (57):** recorded 0 B AND ≥2,000 B on a quoted re-read.
- **thin-but-real (4 added):** ≥894 words (`us-22-tobener-harm-reduction-a-framework` 1,769,
  `us-22-benyo-leveraging-the-apple-esf` 1,044, `us-22-ayrey-bug-hunters-dump-user-data` 894) plus
  `01-networking-lab` (2,986 B, ≈450 words) — the one book where my byte criterion and the install
  seat's 500-word criterion disagree, named so the difference is a DEFINITION and not a rounding.
- **genuine scans (13):** 0 words of text layer, plus `us-22-hegel-charged-by-an-elephant` at 100.

Re-ingest set (60 shorts) archived at `target/user-cosmos/attic/reingest-60.edn`; the method is the
two criteria above, so the list is reconstructible from `build-state.edn` + `report-build.edn` + a
quoted `pdftotext` re-read.

**3. An OOM killed the process and the recovery exposed two more.** At 20:00 the tmux server died in
an OOM (concurrent phases: embed + docling batch + ollama + desktop on a 30 GB box). The fills had
completed (183.7 MB of vectors on disk) and the ANN build was lost. Recovery facts worth keeping:
killing a build with SIGTERM skips its `finally`, so the spawned HTTP server SURVIVED and the next run
talked to the OLD store (ported `assert-port-free!` + a shutdown hook); and the install seat's
read-only `kb_stats` reported `:vector-tier {:status :ok}`, `:vectors-truncated 0`, `:vectors-covered
0` while resolving a tier root that **did not exist** — a fabricated zero, filed as its own row.
**Standing rule from the incident: stagger heavy phases.**

## What the missing third would cost (if OCR is chosen)

`pdfinfo` reports **20,806 pages for 72 of the 73** original `needs-ocr` files (the 73rd returns no
page count — a data-quality entry). At the install seat's measured rates: **~41.8 h with docling (CPU,
8.3 pages/min, MIT)**; marker is 0.62 pages/min and ~559 h. On ROCm torch docling is **2.8× slower**
(3.0 pages/min) with **byte-identical text** (sha256 match on the same 10 pages), so CPU is the batch
engine and 41.8 h is a CPU number, not an install artefact. Neither converter drops page furniture.
A density gate on the OUTPUT (5+ pages and <25 words/page → `THIN`, never ingested) is now the
producer's contract: 161 of 209 pages of one book returned "RapidOCR returned empty" and the file
held 300 bytes of garbage while the tool exited 0.

## The levers this run measured

1. **Batch admit.** One call per piece gave 255 MB out + 517 MB back for ~162 MB of accepted text
   (~4.8× amplification). 22,703 calls for 22,078 blocks.
2. **Chunk size is a throughput decision.** 4,000-char blocks cut pieces ~1.4× vs 1,200 (paragraph
   granularity caps the win) and dropped the embed rate from 31.5/s to 8.8/s — both cost and quality
   move with it.
3. **Persist cadence must scale with store size.** 250-block barriers rewrote a 257 MB store ~88
   times; per-block cost rose 52 → 85 ms. Cadence should be a function of size (blocks OR seconds).
4. **ANN first-build is the memory/time cliff**: 105 s at 5,229 × 384 in the probe; measured at
   22,422 × 1024 it did not finish inside a 60-minute query budget under load (recorded as a
   failure, not a success), and the rebuild is paid per process.
5. **Classification must name its criterion** (this note's §"needs-ocr"): two seats, two criteria,
   one book of difference — a definition, not a disagreement.
