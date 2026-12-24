# Wikipedia as a scale benchmark — source survey

*Research note, 2026-10-05. All sizes/counts below are READ from the cited page
(dump directory listing, dataset API, or project doc) unless marked
`[ARITHMETIC]` (derived here) or `[INFERENCE]`. Download URLs are live as of the
date above; enwiki dump-in-progress files move between runs.*

## 0. TL;DR

There are four independent families of "a downloadable Wikipedia": Wikimedia's
own dumps (wikitext + SQL), Kiwix ZIM (rendered HTML), HuggingFace reshuffles
(clean plaintext, stale), and RDF graphs (DBpedia/Wikidata, no prose). The
official dumps are being **deprecated** and replaced by a new per-wiki export
path; both carry **wikitext markup**, so a parser is mandatory. A complete
enwiki is ~**76M paragraph-sized pieces**, ~**150 GB** serialized as this repo's
EDN, with ~**233 GB** of float32 vectors — it **does not fit the current
single-file store** (a Java `String` caps near 2 GB ≈ ~100k articles). Full
enwiki forces a block/streaming store plus hours-to-days of vector fill. The
recommended path is a **staged benchmark**: keep the 667-article tier 0, add a
bounded tier 1 (~100k–300k articles) that exercises the real
wikitext→plaintext→ingest path, and only attempt complete enwiki after the
streaming store, ANN, and vector backend exist.

---

## 1. The options

### 1.1 Wikimedia official dumps (`dumps.wikimedia.org`)

| Property | Value |
|---|---|
| Publisher | Wikimedia Foundation (`dumps.wikimedia.org`) |
| Index | <https://dumps.wikimedia.org/enwiki/latest/> · per-wiki: `https://dumps.wikimedia.org/{wiki}/latest/` |
| Format (content) | XML wrapping **raw wikitext** (`<text xml:space="preserve">`), bz2 (or 7z for full history) |
| Format (metadata) | MySQL `mysqldump` `.sql.gz` table dumps — **no page text** |
| enwiki `pages-articles.xml.bz2` | **25.78 GB** compressed (single bz2 stream), ~"5–10×" unpacked |
| enwiki `pages-articles-multistream.xml.bz2` | **26.90 GB** compressed, concatenated bz2 streams of **100 pages each** |
| enwiki `pages-articles-multistream-index.txt.bz2` | **272 MB** — maps `byte-offset → page id → title` for random access |
| enwiki `pages-meta-current.xml.bz2` | **46.65 GB** (all namespaces) |
| enwiki SQL (examples) | `page.sql.gz` 2.42 GB, `pagelinks.sql.gz` 7.16 GB, `categorylinks.sql.gz` 2.55 GB |
| Article count | **7,248,449** content pages; **5,295,381,684** words ([en.wikipedia Special:Statistics](https://en.wikipedia.org/wiki/Special:Statistics), read 2026-10-05) |
| Cadence | **Monthly** as of 2026 ([Meta: Data dumps](https://meta.wikimedia.org/wiki/Data_dumps)); enwiki runs in 27 pieces ([FAQ](https://meta.wikimedia.org/wiki/Data_dumps/FAQ)) |
| Licence | Text **GFDL + CC BY-SA 4.0** ([dumps.wikimedia.org/legal.html](https://dumps.wikimedia.org/legal.html)); images separate |
| Checksums | `md5sums.txt`, `sha1sums.txt` alongside each dump |
| Consumers | `wikiextractor`, XOWA, WikiTaxi, mwparserfromhell/wikitextparser pipelines, Hadoop/Spark |

**Formats.** The XML wrapper is the same one `Special:Export` produces for a
single page ([Meta: Dump format](https://meta.wikimedia.org/wiki/Data_dumps/Dump_format)).
`-articles-` = main namespace only; `-meta-` = every namespace; `-current-` =
latest revision only; `-history-` = every revision. Multistream adds an index
so you can `dd` a byte range out of the compressed archive instead of
unpacking 26.9 GB — the officially recommended option
([Wikipedia:Database download](https://en.wikipedia.org/wiki/Wikipedia:Database_download):
*"GET THE MULTISTREAM VERSION!"*). The SQL dumps are table metadata
(`page`, `pagelinks`, `categorylinks`, …) and do **not** contain prose
([Data dumps/FAQ](https://meta.wikimedia.org/wiki/Data_dumps/FAQ)).

**Deprecation — read this before designing around XML.** The dumps portal now
says the XML backup dumps **are deprecated**, replaced by *MediaWiki Content
File Exports*: per-wiki, monthly, on the 1st, split by `page_id` range, XML
compatible with `Special:Export`, with a **SHA256SUMS** manifest
([dumps.wikimedia.org](https://dumps.wikimedia.org/),
[wikitech: MediaWiki Content File Exports](https://wikitech.wikimedia.org/wiki/MediaWiki_Content_File_Exports)).
Example manifest path:
`https://dumps.wikimedia.org/other/mediawiki_content_current/enwiki/2026-10-01/xml/bzip2/SHA256SUMS`.
Files there are ~300–900 MB bz2 each (e.g. `enwiki-2026-10-01-p10p354.xml.bz2`
680 MB). The legacy `.../enwiki/latest/` tree is still populated (October 2026
run observed) but should not be assumed to last.

**What the API/`Special:Export` offer by contrast.** `Special:Export/<Title>`
returns the *same* XML for one page; the REST/API route is explicitly
discouraged for bulk ("Please do not use a web crawler… Aggressive crawling can
cause a dramatic slow-down"; dynamic live mirrors are prohibited)
([Wikipedia:Database download](https://en.wikipedia.org/wiki/Wikipedia:Database_download)).
Fine for incremental top-ups (this repo's `scripts/fetch_corpus.clj`), wrong
for millions of pages.

### 1.2 Kiwix ZIM (OpenZIM)

| Property | Value |
|---|---|
| Publisher | Kiwix / openZIM (`download.kiwix.org`, `library.kiwix.org`) |
| Format | **ZIM** (binary): LZMA2/zstd clusters (~1 MB), path+title indexes, namespaces `C/M/W/X` ([ZIM file format](https://wiki.openzim.org/wiki/ZIM_file_format)) |
| Payload | **Rendered HTML** (wikitext already parsed), not prose, not wikitext |
| enwiki `all_maxi` | **119 GB** (2026-08) — full articles w/ images |
| enwiki `all_nopic` | **49 GB** (2026-06) — full articles, no images |
| enwiki `all_mini` | **13 GB** (2026-09) — lead sections only |
| Topic packs (examples) | `en_top_maxi` 6.5 GB, `en_top_nopic` 2.1 GB, `en_top1m_nopic` 16 GB, `en_astronomy_maxi` 1.6 GB |
| Other languages | full per-language ZIMs, e.g. `ar_all_maxi` 18 GB, `ca_all_maxi` 15 GB, `fr/pl/ja/zh` etc., plus topic × language packs |
| Cadence | per-locale, roughly quarterly; BitTorrent encouraged |
| Licence | mirrors source (Wikipedia text CC BY-SA) |
| Readers/tools | Kiwix (desktop/mobile/server), **libzim** (C++ lib), **`zimdump`/`zimcheck`/`zimsplit`** ([openzim/zim-tools](https://github.com/openzim/zim-tools)), `zimit` (site→ZIM via Browsertrix + warc2zim, [openzim/zimit](https://github.com/openzim/zimit)) |

Listing: <https://download.kiwix.org/zim/wikipedia/> (all figures above read
from that index). ZIM gives you *offline-readable HTML with indexes already
built* — the markup problem is gone, but you still parse HTML→text if the
ingest layer wants prose, and the data is opaque/binary unless you go through
libzim/`zimdump`.

### 1.3 HuggingFace reshuffled datasets (`wikimedia/wikipedia`)

| Property | Value |
|---|---|
| Publisher | Wikimedia Foundation account on HuggingFace |
| Card/API | <https://huggingface.co/datasets/wikimedia/wikipedia> |
| Format | **Parquet**, one subset per language, single `train` split |
| en config `20231101.en` | **41 shards**, **11.63 GB** on disk, **149.04 GB** decoded in memory, **6,407,814 rows**, 4 columns (`id, url, title, text`) ([datasets-server /size](https://datasets-server.huggingface.co/size?dataset=wikimedia%2Fwikipedia&config=20231101.en)) |
| Cleaning | built from the dumps; strips markup and unwanted sections (references etc.) — **plaintext, no wikitext** |
| Cadence | **pinned snapshot 2023-11-01** per config name; not monthly |
| Licence (as tagged) | `cc-by-sa-3.0, gfdl` (note: older tags than current CC BY-SA 4.0) |
| Consumers | `datasets`, `polars`, `dask`, DuckDB — trivial to stream shard-by-shard |

This is the **least-work** option: text is already extracted, files are
row-oriented Parquet you can page through without a 26 GB download. Trade-off:
stale (2023) and no structure (no links, no revisions).

### 1.4 DBpedia (RDF)

| Property | Value |
|---|---|
| Publisher | DBpedia Association |
| Latest Core ("Tiny Diamond") | <https://www.dbpedia.org/resources/latest-core/> · Databus collection <https://databus.dbpedia.org/dbpedia/collections/latest-core> |
| Content | infobox facts, mappings, labels/abstracts; **~900M triples** (Jan 2021), English-language edition |
| Format | RDF: Turtle / N-Triples / JSON; also "Text" group with `long_abstracts`/`short_abstracts` |
| Cadence | monthly (MARVIN bot; Wikimedia 1st → DBpedia ~15th) |
| Licence | CC BY-SA |
| Legacy | `downloads.dbpedia.org/2016-10/core/` is **broken**: `long_abstracts_en.ttl.bz2` 404s (the "91-byte" entries are placeholders). Use Databus. |

DBpedia is **not a prose dump** — it is a graph plus short/long abstracts.
Useful if the benchmark wants entity/link structure; insufficient as a
Wikipedia text corpus.

### 1.5 Wikidata (RDF/JSON)

| File (`dumps.wikimedia.org/other/wikibase/wikidatawiki/`) | Size |
|---|---|
| `latest-all.json.bz2` | **~103 GB** |
| `latest-all.nt.bz2` | **~196 GB** |
| `latest-truthy.nt.bz2` | **~43.5 GB** |
| `latest-lexemes.json.bz2` | ~480 MB |

Dated dirs (`2026MMDD/`) appear roughly twice a month. Structured data in main
namespaces is **CC0**; other namespaces CC BY-SA 4.0
([legal.html](https://dumps.wikimedia.org/legal.html)). No article prose.

### 1.6 wikiextractor and the wikitext→plaintext step

The official dumps carry markup; a parser is the real work. Options:

- **`wikiextractor`** — [attardi/wikiextractor](https://github.com/attardi/wikiextractor)
  (AGPLv3, ~4k★). Templates expanded, tables/refs dropped, outputs `<doc>`
  files or one JSON object per line (`{"id","revid","url","title","text"}`).
  Multiprocessing; `--no-templates` speeds it up; has a separate
  `cirrus-extract.py` for CirrusSearch dumps (templates pre-expanded).
- **`mwparserfromhell`** — [earwig/mwparserfromhell](https://github.com/earwig/mwparserfromhell)
  (MIT). Fast C tokenizer. A *parser*, not an extractor: you still write the
  text-rendering pass, and it explicitly cannot resolve template-transcluded
  syntax.
- **`wikitextparser`** — [5j9/wikitextparser](https://github.com/5j9/wikitextparser)
  (GPLv3). Similar scope; convenience APIs for templates/tables/sections.

**Which option needs the least markup handling?**

| Option | Carries markup? | Text is… |
|---|---|---|
| Wikimedia XML (old or new export) | **Yes, raw wikitext** | needs a parser |
| Wikimedia SQL | n/a (metadata) | no prose |
| Kiwix ZIM | No (pre-rendered) | HTML — needs HTML→text |
| HF `wikimedia/wikipedia` | **No** (pre-stripped) | plaintext, ready |
| DBpedia / Wikidata | n/a | RDF triples / abstracts |

---

## 2. Scale arithmetic for *this* repo

Inputs (read/given):

- Production corpus: **11,359 hyle**, **~11 MB** payload, single EDN file,
  **~400 MB** vector sidecar (maintainer brief).
- Benchmark tier ×1: **667 articles → 6,988 hyle → 13.60 MB EDN**; ×2:
  13,975 hyle → 27.27 MB EDN ([mcp-benchmarks.md](mcp-benchmarks.md)).
- enwiki: **7,248,449** articles, **5,295,381,684** words (§1.1).
- Cold embedding: **~13.5 ms/piece** through Ollama `nomic-embed-text`
  ([mcp-benchmarks.md](mcp-benchmarks.md)).

| Quantity | Derivation | Result |
|---|---|---|
| hyle per article | 6,988 / 667 | **10.48** `[ARITHMETIC]` |
| full-enwiki pieces | 7,248,449 × 10.48 | **76.0M** `[ARITHMETIC]` |
| (cross-check, paragraph model) | 5.295B words / 731 words/art. / ~55 words/para | **~96M** `[ARITHMETIC]` |
| extracted plaintext | 5.295B words × ~6 B | **~32 GB** `[ARITHMETIC]` |
| EDN size | 76.0M × (13.60 MB / 6,988) = 1.95 KB/hyle | **~148 GB** `[ARITHMETIC]` |
| vector sidecar (float32, 768-d) | 76M × 768 × 4 B | **~233 GB** `[ARITHMETIC]` |
| vector sidecar (observed ratio) | 76M × (400 MB / 11,359)=35.2 KB/hyle | **~2.7 TB** (upper bound, see unknowns) `[ARITHMETIC]` |
| cold vector fill | 76M × 13.5 ms | **~11.9 days** (up to ~63 days at 14/s) `[ARITHMETIC]` |
| brute-force cosine scan | 233 GB @ ~10 GB/s | **~23 s/query** `[INFERENCE, bandwidth assumption]` |
| total disk | 26.9 GB compressed + 32 GB text + 148 GB EDN + 0.23–2.7 TB vectors | **~0.4–2.9 TB** `[ARITHMETIC]` |

**Verdict: a complete enwiki is not representable in the current single-file
store.**

- `EdnFileStore` serializes the whole cosmos with one `pr-str` and reads it
  back with one `slurp` ([`src/clojure/knowledgebase/store/edn.clj`](../../src/clojure/knowledgebase/store/edn.clj)).
  A Java `String`/`char[]` cannot exceed **~2³¹−1 ≈ 2.1 GB**, so the store
  tops out around **2 GB of EDN ≈ 1.05M hyle ≈ ~100k articles**
  `[ARITHMETIC]`. Full enwiki (~148 GB EDN) is **~70× over** that ceiling.
- The sidecar is already segmented (`store/vecstore.clj`) and an HNSW
  implementation exists (`noema/hnsw.clj`), so *query* algorithm is not the
  blocker; **ingest, storage shape, and whole-cosmos-in-memory restore are.**
- The block stores (`store/apothiki.clj`: one block per hyle;
  `store/enfilade.clj`: spine + per-piece blocks) already avoid the single
  `String`, but `restore` still rebuilds the entire cosmos in memory
  (`c/empty-cosmos` + admit-all). At 76M pieces that is an
  out-of-memory problem independent of file format `[INFERENCE from code]`.

**Mid-size staging options (for tier 1/1.5):**

| Candidate | Compressed download | Articles | Est. pieces | Est. EDN |
|---|---|---|---|---|
| simplewiki `pages-articles-multistream` | 388 MB (+5 MB index) | 285,554 ([stats](https://simple.wikipedia.org/wiki/Special:Statistics)) | ~3.0M `[ARITHMETIC]` | ~5.8 GB |
| enwiki multistream slice (~100k articles) | ~0.4–0.6 GB | 100k | ~1.05M | ~2.0 GB |
| HF `20231101.en` shard 0 | 420 MB | ~231k rows `[ARITHMETIC]` | ~2.4M | ~4.7 GB |
| Kiwix `en_top_nopic` | 2.1 GB | top-article subset | n/a (HTML) | n/a |
| Kiwix `en_all_mini` | 13 GB | all leads | n/a (HTML) | n/a |

---

## 3. Staged benchmark proposal

| Tier | Corpus | Proves | Cost | Prerequisites |
|---|---|---|---|---|
| **0** | current 667-art. / 6,988 hyle | read/search latency at trivial scale (done) | — | none |
| **1** | ~100k–300k articles: enwiki multistream slice **or** HF shard(s) | real ingest throughput, parser correctness, piece-ratio estimate, store switching (EDN→block), ANN build/query at 1–3M vectors | ~0.5–2 GB download, ~4–10 h vector fill, ~10–30 GB disk | parser (`wikiextractor`) + a store that survives >2 GB |
| **1.5** | simplewiki (285k) or Kiwix topic pack | whole-wiki-per-language shape; markup-free path (ZIM/HF) vs parser path | 0.4–13 GB | as above |
| **2** | complete enwiki | streaming/incremental ingest, ~76M-vector ANN, multi-TB storage, search under load | ≥0.4–2.9 TB disk, ~12–63 days vector fill at current rate | streaming store, sharded ANN, GPU/quantized embedder or reduced dim, retrieval-only subsetting |

**Vector-fill feasibility.** At the measured ~13.5 ms/piece, filling a complete
enwiki at **14–47 pieces/s** takes **~12–63 days** single-threaded `[ARITHMETIC]`.
That is a benchmark-planning fact, not a bug: it implies tier 2 should either
(a) embed on a **GPU backend**, (b) use a **smaller dimension / quantized**
model, or (c) **benchmark retrieval on a subset** (build the store from the
text, fill vectors only for the queried shard). Tier 1 (~1M pieces) stays
tractable at **~4 hours**.

---

## 4. Download mechanics and politeness

- **Mirror/wget.** `wget -r -np -nd -c -A 7z https://dumps.wikimedia.org/{wiki}/latest/`
  (from [Meta: Download tools](https://meta.wikimedia.org/wiki/Data_dumps/Download_tools));
  resume with `-c`/`--continue`, retries built in. `axel -n 3` for more
  connections. Prefer a **mirror** when possible; `dumps.wikimedia.org`
  enforces strict limits.
- **Rate limits (read from the source).** `https://dumps.wikimedia.org/` says:
  *"Downloads are also rate limited and capped at **3 connections per-IP**…
  Clients that do not respect the user-agent policy or who try to evade these
  limits may be blocked."* `backup-index.html` repeats the 3-connection cap.
- **User-Agent.** Descriptive UA with contact required; generic agents
  (`python-requests`, `curl`, `Python-urllib`) may be blocked; include "bot"
  ([WMF User-Agent policy](https://foundation.wikimedia.org/wiki/Policy:User-Agent_policy)).
  Example: `KnowledgeBase/0.1 (benchmarks; <contact>)`.
- **Checksums.** Old tree: `md5sums.txt` / `sha1sums.txt`. New exports:
  **`SHA256SUMS`** manifest; download only after it appears, then
  `sha256sum --check` ([wikitech](https://wikitech.wikimedia.org/wiki/MediaWiki_Content_File_Exports)).
- **Content-Length / resumability.** Dumps advertise `Accept-Ranges: bytes`
  (verified for `pages-articles-multistream.xml.bz2` and its index), so `wget -c`
  resumes cleanly. Directory listings give byte sizes for planning before you
  commit bandwidth.
- **Tooling.** WikiTeam's `wikipediadownloader.py`, `kwnlp-dump-downloader`,
  `wikidump-download-tools`, QUAC's `wp-get-dumps` (rsync) — all noted on
  [Meta: Download tools](https://meta.wikimedia.org/wiki/Data_dumps/Download_tools).
- **Kiwix.** Use BitTorrent where possible (`library.kiwix.org` /
  `download.kiwix.org/zim/wikipedia/`); files are large but single-artifact.

---

## 5. Recommendation

**Use the real Wikimedia text, staged, with `wikiextractor` as the parser —
not a full dump up front.**

1. **Keep tier 0** (667-article corpus) exactly as the smoke tier.
2. **Tier 1a (markup-free baseline):** pull **shard 0 of HF
   `wikimedia/wikipedia` `20231101.en`** (420 MB, ~231k clean articles, Parquet).
   This isolates *store + ingest + ANN scaling* from parsing. Fastest honest
   scaling signal.
3. **Tier 1b (the real pipeline):** download the enwiki
   `pages-articles-multistream-index` (272 MB) plus the first multistream
   streams (~100k articles), run **`wikiextractor`**, ingest end-to-end. This
   is the tier that proves the repo's own ingestion layer.
4. **Tier 1.5:** one whole small-language wiki (**simplewiki**, 285k articles)
   or a **Kiwix topic pack** — proves whole-wiki shape and, for ZIM, the
   HTML→text path.
5. **Tier 2 (complete enwiki):** only after (a) a store whose `restore` is
   streaming/incremental, (b) sharded ANN, and (c) a GPU or reduced-dim
   embedder. Otherwise the benchmark measures 12–63 days of Ollama, not the
   framework.

**Single smallest experiment that validates the biggest unknown:** download
`enwiki-latest-pages-articles-multistream1.xml-p1p41242.bz2` (**300 MB,
41,242 pages** — observed in the `latest/` listing), run `wikiextractor`, and
ingest the result through the framework end to end, measuring pieces/article,
EDN bytes/piece, sidecar bytes/piece, fill time, and search latency. One file,
a few hours, and it settles the parser + scale model for every larger tier.

---

## 6. Unknowns / needs measuring

1. **Real hyle/article on real enwiki text.** 10.48 is derived from a
   667-article, link-following sample (with a known `.zm`/TLD bias,
   per mcp-benchmarks "Threats to validity"). Extracted enwiki may differ;
   the 76M figure moves with it.
2. **Sidecar composition.** Observed ~400 MB / 11,359 hyle = **35.2 KB/hyle**
   vs theoretical 768×float32 = **3 KB/hyle** (~11× gap). The 2.7 TB vector
   estimate is only as good as this; needs per-file accounting (segments +
   HNSW graph + metadata?) before trusting it.
3. **In-memory ceiling and store shape.** At what piece count does
   `restore`/admit blow the heap, and which existing store (Apothiki/enfilade/
   SQL) scales past it? The 2 GB `String` limit caps *files* at ~100k articles;
   the *memory* limit may bite earlier.
4. **Parser throughput.** `wikiextractor` articles/s and peak RSS on a 300 MB
   multistream file — unmeasured here.
5. **ANN build/query at 1M+ vectors** with the existing HNSW/zetesis paths
   (current published numbers are ≤28k pieces).
6. **ZIM text extraction.** Does `zimdump` yield clean prose or HTML needing a
   second pass? Affects whether Kiwix is a shortcut or just another parser.

### Could not verify

- Current **uncompressed** size of enwiki `pages-articles` (Wikimedia stopped
  mailing monthly size updates; only the **2016** figure of 57 GB for current
  main-namespace pages is published, [FAQ](https://meta.wikimedia.org/wiki/Data_dumps/FAQ)).
  My ~32 GB plaintext and "~5–10×" unpack are `[ARITHMETIC]`/documented ranges.
- **Kiwix simplewiki ZIM** size (the directory index is thousands of entries;
  the `en_top*` packs and per-language figures above were read directly).
- **DBpedia latest-core exact byte sizes** (Databus requires a SPARQL query /
  client; only the ~900M-triple count is published).
- Whether the HF `wikimedia/wikipedia` reshuffle is still refreshed (config is
  pinned to `20231101`).
