# Benchmark corpus sources (beyond full Wikipedia)

*Research note, 2026-10-05. Every size/count is READ from the cited primary page
(dataset site, paper, HF API, official index) unless labelled `[ARITHMETIC]`
(derived here) or `[INFERENCE]`. Cross-references for the
Wikipedia-specific options (official dumps, Kiwix ZIM, HuggingFace parquet
shards, simplewiki) are in [wikipedia-benchmark-sources.md](wikipedia-benchmark-sources.md);
they are not repeated here.*

## 0. The two axes that matter

**Axis 1 — does ground truth exist?** Retrieval *quality* is only measurable
against relevance judgments (`qrels`) or evidence chains. Latency and storage
can be measured on anything; nDCG/MAP/recall cannot. For each corpus below the
Ground-truth column says whether qrels (or supporting facts / answer spans)
ship with the data and where they live.

**Axis 2 — does the corpus have structure?** This framework's differentiators
— `syndesmoi` (typed links), `sphota`/spans, `ekdosis` (versions),
`methexis` (transclusion) — are only exercised by corpora that *have* links,
citations, edit histories, or threading. Flat retrieval (MS MARCO, BEIR) can
show search quality but cannot show the substrate off; link-rich corpora
(Wikipedia, Stack Exchange, caselaw, email, papers) can.

Current measured baseline for scale arithmetic: the repo makes ~**10.5 hyle per
~730-word article**, i.e. **~1 hyle per ~70 words** of prose
`[ARITHMETIC from mcp-benchmarks.md: 6,988 hyle / 667 articles]`. That
calibration is used for long-form corpora below; corpora that are already
paragraph-sized are counted 1:1.

---

## 1. Corpora with ground truth

### 1.1 MS MARCO

| | |
|---|---|
| Publisher | Microsoft · <https://microsoft.github.io/msmarco/> |
| Format | TSV/JSONL: passage/document collection, queries, qrels |
| Passage task | **8.8M passages**, 1M+ queries ([site](https://microsoft.github.io/msmarco/)) |
| Document task | **3.2M documents**; ORCAS adds ~20M clicks |
| Ground truth | **Yes** — relevance labels derived from QnA passage marks; TREC DL 2019/2020 official judgments at <https://trec.nist.gov/data/deep2019.html> |
| Licence | **Non-commercial research only**, no licence/extended rights granted; MS may not own underlying document rights ([terms](https://microsoft.github.io/msmarco/)) |
| Structure | none (flat passages, no links/versions) |
| Gotcha | The MS MARCO *task* leaderboards were retired 2023; data remains. Non-commercial terms; redistribution is not granted. |
| Pieces | **8.8M** (passages are already paragraph-sized) |

### 1.2 BEIR (heterogeneous IR benchmark)

Source: [beir-cellar/beir README dataset table](https://github.com/beir-cellar/beir#beers-available-datasets)
(18 task/domain combinations; the table lists 19 corpus rows, CQADupstack being
a 12-forum composite). BEIR redistributes the preprocessed corpus + qrels; the
HF mirror tags **everything `cc-by-sa-4.0`** ([BeIR org on HF](https://huggingface.co/BeIR)),
although the upstream source licences differ (e.g. MS MARCO's own terms are
non-commercial) — a redistribution-licence risk to check per set.

| BEIR name | Corpus docs | Queries | Rel D/Q | Public zip | qrels in zip |
|---|---|---|---|---|---|
| msmarco | 8.84M | 6,980 | 1.1 | ✅ | ✅ |
| bioasq | 14.91M | 500 | 4.7 | ❌ | reproduce yourself |
| nq | 2.68M | 3,452 | 1.2 | ✅ | ✅ |
| hotpotqa | 5.23M | 7,405 | 2.0 | ✅ | ✅ |
| fever | 5.42M | 6,666 | 1.2 | ✅ | ✅ |
| climate-fever | 5.42M | 1,535 | 3.0 | ✅ | ✅ |
| dbpedia-entity | 4.63M | 400 | 38.2 | ✅ | ✅ |
| signal1m | 2.86M | 97 | 19.6 | ❌ | reproduce |
| trec-news | 595K | 57 | 19.6 | ❌ | reproduce |
| robust04 | 528K | 249 | 69.9 | ❌ | reproduce |
| quora | 523K | 10,000 | 1.6 | ✅ | ✅ |
| cqadupstack | 457K | 13,145 | 1.4 | ✅ | ✅ |
| webis-touche2020 | 382K | 49 | 19.0 | ✅ | ✅ |
| trec-covid | 171K | 50 | 493.5 | ✅ | ✅ |
| fiqa | 57K | 648 | 2.6 | ✅ | ✅ |
| scidocs | 25K | 1,000 | 4.9 | ✅ | ✅ |
| arguana | 8.67K | 1,406 | 1.0 | ✅ | ✅ |
| scifact | 5K | 300 | 1.1 | ✅ | ✅ |
| nfcorpus | 3.6K | 323 | 38.2 | ✅ | ✅ |

Download URL pattern: `https://public.ukp.informatik.tu-darmstadt.de/thakur/BEIR/datasets/{name}.zip`
(loadable with `pip install beir`). **Ground truth: yes** — qrels ship in the
test split; evaluate nDCG@k/MAP/Recall. Some corpora (TREC-COVID, TREC-NEWS,
Robust04) derive from TREC and carry NIST judgments.

### 1.3 Multi-hop QA

| Dataset | Size | Ground truth | Licence | Structure | Notes |
|---|---|---|---|---|---|
| **HotpotQA** ([site](https://hotpotqa.github.io/), [repo](https://github.com/hotpotqa/hotpot)) | 113k QA pairs; train 535 MB, dev-distractor 44 MB, dev/test-fullwiki 45/46 MB | **Yes** — sentence-level supporting facts; types (bridge/comparison), levels | CC BY-SA 4.0 | multi-doc bridge graph; processed Wikipedia corpus released too | distractor setting = 10 paragraphs/question → ~1.13M pieces; fullwiki uses the whole Wikipedia corpus |
| **2WikiMultiHopQA** ([paper](https://aclanthology.org/2020.coling-main.580/), [repo](https://github.com/Alab-NII/2wikimultihop)) | ≈192k questions (widely cited; **not confirmed on the pages read**), from Wikidata + Wikipedia | **Yes** — evidence/reasoning path per question | repo Apache-2.0 (code); dataset via repo | multi-hop evidence chains | designed to defeat shortcuts |
| **MuSiQue** ([repo](https://github.com/StonyBrookNLP/musique), [TACL paper](https://aclanthology.org/2022.tacl-1.31/)) | 25K 2–4 hop questions (MuSiQue-Ans and -Full) | **Yes** — answer + support; plus group-sufficiency metrics | **CC BY 4.0** | composed from SQuAD/NQ/T-REx/MLQA/ZeroRE; dev/test leakage list published | hardest of the three; good for measuring real multi-hop |

These are small (tens of thousands of questions) but the retrieval corpus they
run against is Wikipedia-scale; they validate *reasoning over retrieved
documents*, which flat qrels do not.

### 1.4 QA datasets (not retrieval-scale — state plainly)

| Dataset | Size | Ground truth | Licence | Verdict |
|---|---|---|---|---|
| **Natural Questions** ([HF](https://huggingface.co/datasets/google-research-datasets/natural_questions)) | 307,373 train / 7,830 val; 45.07 GB download, 99.80 GB generated | answer spans + long answers | CC BY-SA 3.0 | a QA set first; BEIR's `nq` (2.68M-doc corpus + qrels) is the retrieval-shaped version |
| **TriviaQA** ([site](https://nlp.cs.washington.edu/triviaqa/)) | 650K QA-evidence triples; 95K human Q/A; unfiltered 110K; RC 2.5 GB, unfiltered 604 MB | distant supervision (6 evidence docs/question) | UW states it does **not** own copyright of questions/documents | QA/RC, not a retrieval corpus |
| **SQuAD** ([site](https://rajpurkar.github.io/SQuAD-explorer/)) | 100,000+ QA pairs on **500+ articles** (v2.0 adds 50K unanswerable) | span annotations | **CC BY-SA 4.0** | ~500 articles — far too small for retrieval scale |

### 1.5 CORD-19

| | |
|---|---|
| Publisher | Allen Institute for AI (Semantic Scholar) · [repo](https://github.com/allenai/cord19) |
| Final release | **2022-06-02**, `cord-19_2022-06-02.tar.gz` = **18.7 GB** |
| Size | over **1M papers**, full text for nearly **370K** |
| Format | `metadata.csv` + `document_parses/` JSON (PDF and PMC-derived full text) + 768-d SPECTER embeddings (769-col CSV) |
| Licence | per-paper, mixed: `cc0`, `cc-by`, `cc-by-sa`, `cc-by-nc*`, `no-cc`, `arxiv`… (metadata `license` field) — **not all redistributable** |
| Ground truth | **Yes** — TREC-COVID qrels at NIST (<https://ir.nist.gov/covidSubmit/index.html>); BEIR `trec-covid` mirrors it (171K corpus, 50 queries) |
| Structure | sectioned full text; citation graph only via Semantic Scholar IDs |
| Pieces | abstract-only ~1M docs → **~3.6M**; full text 370K papers (assume ~4.5k words) → **~24M** `[ARITHMETIC, word-based]` |
| Gotcha | final; no longer updated; licence varies per paper; some full text is noisy OCR/parse |

---

## 2. Document corpora (scale / structure, mostly no ground truth)

### 2.1 Caselaw Access Project (CAP)

| | |
|---|---|
| Status | CAP **API and search sunset 2024-09-05**; the site states *"Full case data continues to be available for browsing and for bulk download on our site"* ([case.law](https://case.law/), notice). Confirmed successor paths: **CourtListener / Free Law Project** |
| Bulk (CourtListener) | quarterly PostgreSQL `COPY TO` CSV snapshots on S3, browsable at <https://com-courtlistener-storage.s3-us-west-2.amazonaws.com/list.html?prefix=bulk-data/>; includes Courts, Dockets, Opinion Clusters/Opinions, **Citations map** (who cited whom), parentheticals ([help](https://wiki.free.law/c/courtlistener/help/api/bulk-data/bulk-legal-data)) |
| Format | CAP: JSON/HTML/XML per case (historically `static.case.law`); CourtListener: CSV |
| Licence | CourtListener: *"free of known copyright restrictions"* (Public Domain Mark); CAP data also public domain |
| Ground truth | **No** retrieval qrels (some legal-IR sets exist elsewhere) |
| Structure | **Rich** — citing→cited graph, dockets, judges, long opinions |
| Pieces | millions of opinions; a long opinion ≈ hundreds of hyle (no verified count read — see Unknowns) |
| Gotcha | hosts have moved twice; verify current download by checking `case.law/download` and the CourtListener S3 list, and the HF mirror [`common-pile/caselaw_access_project`](https://huggingface.co/datasets/common-pile/caselaw_access_project) |

### 2.2 PubMed / PMC Open Access

| | |
|---|---|
| Publisher | NIH/NLM NCBI |
| Content | PMC OA Subset = **millions** of full-text articles under CC/similar licences; also Author Manuscript and Historical OCR datasets ([PMC Article Datasets](https://pmc.ncbi.nlm.nih.gov/tools/textmining/), [OA Subset](https://pmc.ncbi.nlm.nih.gov/tools/openftlist/)) |
| Format | **JATS XML**, plain text, PDF, media, JSON metadata; continuous updates |
| Access | AWS bucket `s3://pmc-oa-opendata` (us-east-1), `--no-sign-request`; **legacy FTP/cloud files were removed 2026-08-24**; bulk retrieval only via Cloud Service/OAI-PMH/E-utilities/BioC API ([registry](https://registry.opendata.aws/ncbi-pmc/)) |
| Licence | varies: `CC0`, `CC BY`, `CC BY-SA`, `CC BY-ND`, non-commercial variants, some no-CC — **check per article** |
| Ground truth | **No** retrieval qrels in the subset (BioASQ is the QA/IR benchmark; see BEIR `bioasq`, not public) |
| Structure | sectioned papers, citations, MeSH terms |
| Pieces | full text: millions of papers × ~40–70 hyle ⇒ **tens of millions** `[ARITHMETIC, unverified count]` |
| Gotcha | backend changed in 2026; no single published article count on the pages read |

### 2.3 Project Gutenberg

| | |
|---|---|
| Count | **~78,000 items** as of 2026-03-22 ([Wikipedia](https://en.wikipedia.org/wiki/Project_Gutenberg) citing PG); homepage currently shows ~75–79k (site fetch blocked here) |
| Format | plain text (UTF-8/US-ASCII), plus EPUB/HTML/MOBI |
| Licence | mostly **public domain** (US); a few CC-licensed with permission. **Trademark**: "Project Gutenberg" mark may not be used in commercial/modified redistribution |
| Ground truth | **No** (PG-19 is a modelling benchmark, not retrieval) |
| Structure | books/chapters/paragraphs — long-form prose, no links |
| Pieces | 79k books × (assume ~60k words/book) / 70 words ⇒ **~68M** `[ARITHMETIC, assumption]`; the Pile's PG-19 subset alone is 10.88 GiB (see §2.6) |
| Gotcha | no single published total-size figure; per-book download |

### 2.4 Stack Exchange

| | |
|---|---|
| Publisher | Stack Exchange, Inc. / Internet Archive · <https://archive.org/details/stackexchange> |
| Size | whole network item **92.3 GB** (2024-04-02); one `.7z` per site, sizes on the listing (e.g. `academia` 189.4 MB, `ai` 35.3 MB, `3dprinting` 18.9 MB) |
| Format | per-site 7z of **XML** files: Posts, Users, Votes, Comments, Badges, Tags, PostHistory, PostLinks |
| Licence | **CC BY-SA 4.0 with explicit attribution obligations** — must display source, hyperlink the original question, and hyperlink each author's profile (stated verbatim on the item) |
| Ground truth | **No** retrieval qrels (but votes/accepted answers are weak relevance signals) |
| Structure | **Rich** — question↔answer graph, comments, edit history (PostHistory), post links (PostLinks) → exercises syndesmoi/ekdosis |
| Pieces | posts+comments; whole network = tens of millions; a single mid-size site = hundreds of thousands |
| Gotcha | attribution requirements; one archive per site |

### 2.5 arXiv (full text)

| | |
|---|---|
| Publisher | arXiv (Cornell) · <https://info.arxiv.org/help/bulk_data_s3.html> |
| Size | complete set (PDF+source) **~9.2 TB** as of April 2025; PDFs 2.7 TB and source 2.9 TB as of March 2023; ~500 MB tar chunks; ~100 GB/month growth |
| Format | PDF + LaTeX/TeX source tars; manifest XML with md5 and per-chunk counts |
| Access | **requester-pays S3** bucket `arxiv` (us-east-1) |
| Licence | **default arXiv non-exclusive licence**: arXiv may distribute but **cannot grant redistribution rights**; "if you build indexes… you must link back to arXiv" |
| Ground truth | some via S2ORC/CiteSeer; the raw bulk has none |
| Structure | LaTeX sections, citations, cross-refs; no links |
| Pieces | bulk count not verified; papers are long (Pile arXiv mean doc 46.61 KiB) ⇒ ~hundreds of hyle each |

### 2.6 The Pile (components)

<https://pile.eleuther.ai/> · card <https://huggingface.co/datasets/EleutherAI/pile> ·
component sizes from the [replication repo](https://github.com/EleutherAI/the-pile).

Whole Pile: **825 GiB**, 22 components, JSONL + zstd, licence "other" (mixed by
component). Selected components:

| Component | Raw size | Mean doc | Note |
|---|---|---|---|
| Pile-CC | 227.12 GiB | 4.33 KiB | web text |
| Books3 | 100.96 GiB | 538.36 KiB | ⚠️ contentious/pirated — **avoid** |
| **GitHub** | 95.16 GiB | 5.25 KiB | code |
| **PubMed Central** | 90.27 GiB | 30.55 KiB | full-text papers |
| **OpenWebText2** | 62.77 GiB | 3.85 KiB | Reddit-linked web |
| ArXiv | 56.21 GiB | 46.61 KiB | papers |
| FreeLaw | 51.15 GiB | 15.06 KiB | caselaw |
| **StackExchange** | 32.20 GiB | 2.16 KiB | Q&A |
| USPTO | 22.90 GiB | 4.08 KiB | patents |
| **PubMed Abstracts** | 19.26 GiB | 1.30 KiB | abstracts |
| Gutenberg (PG-19) | 10.88 GiB | 398.73 KiB | books |
| Wikipedia (en) | 6.38 GiB | 1.11 KiB | — |
| Enron Emails | 0.88 GiB | 1.78 KiB | email |

Ground truth: **none**. Structure: varies by component (GitHub has repos,
StackExchange has threading). Useful as *bulk* only; the per-component "mean
document size" gives clean piece estimates: e.g. Wikipedia en 6.38 GiB / 1.11
KiB ≈ **6.0M documents** `[ARITHMETIC]`, matching enwiki's order.

### 2.7 C4 / OSCAR (messy-web realism)

| | |
|---|---|
| **C4** ([card](https://huggingface.co/datasets/allenai/c4)) | `en` **305 GB** (download 326.8 GB; 364,868,892 examples); `realnewslike` **15 GB** (13.8M examples); `en.noclean` 2.3 TB; `mC4` 9.7 TB. Licence **ODC-BY** (attribution required). No structure, no ground truth. |
| **OSCAR** ([org](https://oscar-project.org/), HF `oscar-corpus/OSCAR-2301`) | multilingual CC0 web corpus; HF size category `n>1T` (multi-TB). Licence `cc0-1.0`. |
| Slice | use C4 `realnewslike` (15 GB / 13.8M docs ⇒ ~13.8M hyle) or a single C4 shard for realistic, dirty web text |

### 2.8 Enron email

<https://www.cs.cmu.edu/~./enron/> · May 7 2015 version **~1.7 GB** tar.gz,
**~0.5M messages**, ~150 users, folders; **no explicit open licence** (originally
public via FERC; CMU asks sensitivity to privacy). Structure: threads,
recipients, folders → a real graph. Ground truth: none published (but several
email-labelling sets exist, e.g. the linked intent/speech-act datasets).
Pieces: **~0.5M messages** (1:1).

---

## 3. Recommendation by purpose

| Purpose | Corpus | Smallest slice worth ingesting | Expected pieces | Why |
|---|---|---|---|---|
| **Quality scoring** | **BEIR** | `scifact` (5K docs, 300 qrels) → `nfcorpus`/`scidocs` | 5K / 3.6K / 25K | qrels ship; measures nDCG/MAP — now **scored** by `knowledgebase.dokimasia` + `scripts/dokimasia_beir.clj` (first baseline: scifact/nfcorpus lexical/semantic/hybrid at k=10, `target/bench/dokimasia/report.edn`) |
| Quality at realistic scale | **MS MARCO** (passages) or **TREC-COVID** | TREC-COVID 171K; then MS MARCO 8.8M | 171K → 8.8M | standard IR battleground; NIST judgments |
| **Multi-hop** | **HotpotQA** (distractor) + **MuSiQue** | distractor 10 paras/question | ~1.13M | supporting-fact supervision; exercises cross-document link following |
| **Scale / ingest** | **Stack Exchange** (one site) or **CORD-19** | `academia` 189 MB; CORD-19 abstracts | ~0.5M / ~3.6M | volume, real structure, cheap download |
| **Structure / versions** | **Stack Exchange** | one site | ~0.5M | PostHistory (versions) + PostLinks (syndesmoi) + comments |
| **Long-form docs** | **Project Gutenberg** or **CORD-19** | ~1k books | ~1M `[ARITHMETIC]` | tests chunking/sectioning on books |
| **Citations / graph** | **CourtListener caselaw** or **arXiv** | one jurisdiction/quarter | millions | citing→cited graph |
| **Format coverage** | **Enron** (email), **GitHub** (from Pile), **C4** (web) | Enron full 1.7 GB | ~0.5M | email threads / code / dirty HTML |
| **Wikipedia itself** | see [wikipedia-benchmark-sources.md](wikipedia-benchmark-sources.md) | simplewiki / HF shard | 0.23M–3M | already scoped |

---

## 4. Cost arithmetic (embedding is the binding constraint, not disk)

Measured on this box: **~13.5 ms/piece** cold embedding through Ollama
`nomic-embed-text` (≈70 pieces/s), and the benchmark brief's slower regime
**14–47 pieces/s** `[from mcp-benchmarks.md / task brief]`. Storage write is
trivial by comparison: EDN `save!` is **~0.06 ms/piece** (412 ms / 6,988 and
1,610 ms / 27,949) `[ARITHMETIC]`.

| Corpus slice | Pieces | Embed @47/s | Embed @14/s | Vectors (768·f32) | Vectors (384·int8) |
|---|---|---|---|---|---|
| BEIR scifact | 5K | 1.8 min | 6 min | 15 MB | 1.9 MB |
| BEIR nfcorpus | 3.6K | 1.3 min | 4.3 min | 11 MB | 1.4 MB |
| BEIR scidocs | 25K | 8.9 min | 30 min | 77 MB | 9.6 MB |
| TREC-COVID (BEIR) | 171K | 1.0 h | 3.4 h | 525 MB | 66 MB |
| HotpotQA distractor | ~1.13M | 6.7 h | 22 h | 3.5 GB | 434 MB |
| CORD-19 abstracts | ~3.6M | 21 h | 71 h | 11 GB | 1.4 GB |
| NQ (BEIR corpus) | 2.68M | 16 h | 53 h | 8.2 GB | 1.0 GB |
| CORD-19 full text | ~24M | 142 h (5.9 d) | 476 h (19.8 d) | 74 GB | 9.2 GB |
| MS MARCO passages | 8.8M | 52 h (2.2 d) | 175 h (7.3 d) | 27 GB | 3.4 GB |
| Gutenberg (assumed) | ~68M | 402 h (16.8 d) | 1350 h (56 d) | 209 GB | 26 GB |

Vector bytes: 768 × float32 = **3,072 B/piece**; 384 × int8 = **384 B/piece**
(8× smaller) `[ARITHMETIC]`. The mcp-benchmarks sidecar ratio observed
(~35 KB/hyle) is unexplained and would make all vector columns ~11× larger (see
[wikipedia-benchmark-sources.md §6](wikipedia-benchmark-sources.md)).

`[INFERENCE]` A 384-dim int8 model plausibly cuts fill time as well as bytes —
but this repo has measured **no** 384-dim or quantized backend, so the speedup
is unmeasured. Treat "smaller dim / quantized backend" as a *hypothesis to
test*, not a plan.

**Consequence:** every recommendation above is sized to keep embedding in the
hours-to-low-days band. Only Gutenberg/PMC-scale corpora need a GPU or a
reduced-dim model first.

---

## 5. Staged plan

| Tier | Corpus | Timebox | Proves |
|---|---|---|---|
| **T0** | current 667-article corpus | done | latency at trivial scale |
| **T1 — quality** | BEIR `scifact` + `nfcorpus` (qrels shipped) | hours | the framework can be **scored** (nDCG/MAP), not just timed |
| **T2 — multi-hop** | HotpotQA distractor (or MuSiQue) | <1 day | cross-document link following + supporting-fact accuracy |
| **T3 — structure** | one Stack Exchange site | <1 day | PostLinks/PostHistory → syndesmoi/ekdosis measurable |
| **T4 — scale** | CORD-19 (or MS MARCO passages) | ~1–3 days | ingest at millions of pieces; store/ANN behaviour |
| **T2+** | Wikipedia mid-tiers | see Wikipedia doc | — |

**Single smallest end-to-end experiment that validates the biggest unknown:**
ingest **BEIR `scifact`** (5K documents — a 5 MB-ish zip, minutes to ingest) and
compute nDCG@10 / recall@100 against its shipped qrels. The repo's current
benchmark explicitly makes *no* retrieval-quality claim; scoring even one tiny
qrels set turns "fast" into "good", which is the largest unvalidated assumption
in the whole benchmark programme.

---

## 6. Unknowns / needs measuring

1. **Real piece ratios for non-Wikipedia corpora.** The ~70 words/hyle constant
   is calibrated on 667 Wikipedia articles; books, papers and legal opinions
   have different paragraph/heading structures. Every `[ARITHMETIC]` piece count
   above moves with it.
2. **Whether the framework can score retrieval at all** — RESOLVED: `knowledgebase.dokimasia`
   (pure metrics + BEIR loaders) and `scripts/dokimasia_beir.clj` now score a real qrels set,
   and the first baseline (scifact/nfcorpus × lexical/semantic/hybrid, k=10) is recorded in
   `target/bench/dokimasia/report.edn`. What remains open is not a harness but the *policy*
   the numbers expose (the conjunctive AND-only lexical leg).
3. **Reduced-dim / quantized embedder speed** (bytes are 8× smaller, but fill
   time is unmeasured; the sidecar's ~35 KB/hyle anomaly also needs accounting).
4. **Stack Exchange site-level counts** (posts/comments per site) — the listing
   gives bytes, not row counts.
5. **PMC OA article count and bucket size**; Amazon's registry page gives no
   number and the 2026 backend change removed the legacy inventory.
6. **Legal re-use for two candidates**: MS MARCO's non-commercial terms vs.
   BEIR's blanket `cc-by-sa-4.0` tag; and Stack Exchange's per-author
   attribution obligations (fine for a local benchmark, not for redistribution).

### Could not verify

- **2WikiMultiHopQA's exact question count** (≈192k is widely cited; the paper
  abstract and repo pages fetched do not state it).
- **CAP's current bulk-download host and corpus size** — `static.case.law` is
  referenced by mirrors but the live bulk endpoint was not directly confirmed;
  the successor (CourtListener quarterly CSV) and the HF mirror are confirmed.
  Confirm at `case.law/download` and the CourtListener S3 list before relying on it.
- **Project Gutenberg's total byte size** — no single published figure; the
  homepage/About fetch failed here (counts above come from the PG Wikipedia
  article and search-indexed homepage text).
- **arXiv's total document count** in the bulk bucket (only TB totals and
  per-chunk item counts are published).
- **OSCAR 23.01 exact size** (HF reports the size *category* `n>1T`, not bytes).
