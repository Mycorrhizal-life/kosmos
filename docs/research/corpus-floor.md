# The corpus floor measured — can a semantic score say "not in this corpus"?

*Measured 2026-10-16 on this repo's retrieval path. A MEASUREMENT for the maintainer's decided
feature ("retrieval needs a not-in-this-corpus signal"), NOT the feature: no floor is implemented
anywhere, no `mcp.clj` / `facade.clj` / `noema.clj` line changed, and no default moved. The
numbers decide where the floor goes; this memo is what the numbers say.*

Driver: `scripts/dokimasia_floor.clj` (re-runnable; a model change re-runs it).
Metric instruments: `knowledgebase.dokimasia` (`quantile`, `score-summary`, `separation`,
`flag-rates`, `floor-sweep`, `min-cost-floor` — pure additions).
Raw per-query rows: `target/bench/dokimasia/floor.edn` (gitignored).

**The pinned identity this calibration belongs to**
`bge-small-en-v1.5@512990a633a04e48824e7d1d7654e2904d178dc3f622091ef2df38d56cf64f62`
(ONNX Runtime, CLS pooling, L2 normalised, 384 dims, 512-token budget, weights
`da55da7b…`, tokenizer `07eced37…`) — see §2.4 for the second model and for why Ollama
`nomic-embed-text` is not in this run.

---

## 0. TL;DR

1. **The signal is real but weak-to-moderate, and it is much weaker for the case that matters
   most.** Pooled AUC of the top-1 cosine as an answerable-vs-unanswerable discriminator:
   **0.841** over 623 answerable queries vs 1,246 out-of-corpus queries. Not 0.5 — there IS
   signal — but not a separator either. Split by the two kinds of "not in this corpus",
   `scifact↔nfcorpus` cross-dataset is **0.724 / 0.779** while the unrelated corpus (this repo's
   own docs) is **0.927 / 0.934**.
2. **The overlap the prober found (F7) is structural, not noise.** In-corpus top-1 sits at
   median **0.7892** (pooled) and out-of-corpus at **0.6727**; the two ranges overlap over
   **0.5715–0.8782**. No absolute floor pays less than a large false-alarm rate. From §5.1: a floor
   at **0.70** flags **15.41 %** of answerable queries and catches **63.32 %** of unanswerable
   ones (flag precision 0.8915); at the F1-optimal **0.78** it flags **45.10 %** to catch
   **93.66 %**.
3. **No relative signal beats the absolute score by a useful margin** (§6). The best of the three
   tried is `top1 − corpus-self-similarity-median` (pooled AUC **0.8476** vs 0.8414 for the raw
   score — statistically indistinguishable); the top-1-to-top-5-mean margin is clearly WORSE
   (0.6944), and `top1 / corpus-ref` is worse still (0.7236). The corpus's own similarity scale
   is however the thing that makes an absolute number readable at all (§3.3): **unrelated pieces
   in all three corpora score ≈0.60 cosine on bge-small**, so the whole usable range is
   ~0.6→0.93, not 0→1.
4. **Recommendation (§7): `:no-confident-match` at a floor of 0.70 for the bundled pin, as a
   FLAG on an unchanged result list — never a truncation.** At 0.70 the surface doubts **15.41 %**
   of answerable queries while flagging **63.32 %** of out-of-corpus ones, and — the number that
   matters for the maintainer's case — **94.67 % / 92.57 %** of the genuinely-unrelated queries
   (U3/U4). It deliberately does NOT try to catch the neighbouring-corpus regime: that needs
   0.78, which doubts 45 % of the surface's own good answers. The flag is a doubt, not a claim
   of absence (§8.1).
5. **A floor must NOT be re-used across models.** §5.3 runs the identical procedure on a second
   present model: the corresponding floor is **0.42** for `mxbai-embed-xsmall-v1@e7b8f69a…`
   against **0.70** for `bge-small-en-v1.5@512990a6…` — **0.28 apart** — with the corpora sitting
   on unrelatedness baselines 0.43–0.51 apart. A floor inherited by a different pin is exactly the
   silent wrongness `knowledgebase.embedding` exists to prevent.

---

## 1. Why a measurement was mandatory

`docs/research/cosmos-surface-probes.md` **F7** recorded, on this repo's own docs as the corpus,
25 corpus-verbatim questions (top-1 0.684–0.980) against 21 BEIR queries the corpus cannot answer
(0.576–0.724), with **7 of 25 in-corpus below the highest out-of-corpus** and **3 of 21
out-of-corpus above the lowest in-corpus**. Two ranges that overlap cannot be split by one
threshold, and a threshold asserted without error rates is an assertion. This run replaces the
25/21 anecdote with 623 measured answerable queries and 1,246 measurements of those same queries
against corpora that do not hold their answers, over three corpora and two models, and reports
every floor with the two error rates it costs.

The precedent is `docs/research/lexical-policy-measurement.md`: the lexical-policy ruling was
decided from a table measured the same way (a control that reproduces a recorded number, the raw
per-query rows kept, a recommendation argued from the table rather than from the mean).

---

## 2. Method

### 2.1 The score measured is the SURFACE's score, verified

The number a user sees in `kb_search mode=semantic` is
`noema/search-semantic` → `noema/neighbors` (the `:hyle.search` / `"semantic"` branch of
`facade/handle`): **cosine similarity** between the query embedding and each indexed PIECE's
embedding, no threshold by default, exact linear scan. The driver reproduces that path exactly:

* the embedded text of a piece is `knowledgebase.zetesis/piece-text` — the ONE rule the inverted
  index, the snippets and the embedder all read through;
* the vectors come from the SAME bundled ONNX backend the surface defaults to
  (`knowledgebase.transport.ort`), under its PINNED id;
* the ranking is `noema/embed-index` + `noema/neighbors` (no ANN, so a score is never an
  approximation artefact).

**Surface-equivalence check, printed by the driver:** for the first query of every
(query-set × corpus) pair, the top-5 was recomputed through `noema/search-semantic` — the exact
function the tool calls — and compared with the driver's own ranking. **All twelve checks (six
pairs × two models): IDENTICAL.** (e.g. `scifact→scifact`, query `1`:
0.7863, 0.7804, 0.7289, 0.7275, 0.7236 from both paths; the same check reproduced the same
numbers on the earlier bundled-only pass.) So the distributions below are the surface's own
numbers, not a look-alike.

### 2.2 Corpora (and what a "piece" is here)

| corpus | docs | pieces embedded | what it is |
|---|---|---|---|
| `scifact` (BEIR) | 5,183 | 10,367 | S2ORC scientific abstracts; claim-shaped queries |
| `nfcorpus` (BEIR) | 3,633 | 7,227 | nutrition/medical studies; keyword-shaped queries |
| `dogfood` | — | 4,790 on the bundled pass (`:block` 4,694 + `:source` 48 + `:syntagma` 48) | **this repo's own documentation** (`target/kb-dogfood/cosmos.edn`, read-only, restored not saved). Another session grew it to 6,499 pieces between the two model passes — see §5.3 |

Pieces, not documents, because the surface ranks pieces (Anagnosis maps each block to its own
piece) — the same ingest the baseline used (`scripts/dokimasia_beir.clj`). The BEIR zips are
verified against the recorded sha256 (`scifact 536e1444…`, `nfcorpus efe5be03…`) before use;
the dogfood store is loaded read-only and its vectors are recomputed in memory, never persisted.

### 2.3 The five conditions, and why each is a fair "not in this corpus"

`ANSWERABLE` = the queries with ≥1 positive judgment in their own qrels. `UNANSWERABLE` = **the
same query strings** run against a corpus that does not hold their answers — so a difference
between conditions is the corpus, never the queries.

| # | condition | n | label | the assumption it rests on |
|---|---|---|---|---|
| A1 | `scifact → scifact` | 300 | answerable | every query has a positive judgment in its own qrels |
| A2 | `nfcorpus → nfcorpus` | 323 | answerable | same |
| U1 | `scifact → nfcorpus` | 300 | cross-dataset | **the answer to a SciFact claim is absent from NFCorpus.** The two are different corpora with disjoint doc-id namespaces, but both are biomedical/nutrition prose, so this is the *weakest* of the four assumptions — see the caveat below |
| U2 | `nfcorpus → scifact` | 323 | cross-dataset | same, mirrored |
| U3 | `scifact → dogfood` | 300 | unrelated | the answer to an oncology/physiology claim is not in a Clojure retrieval framework's documentation. The corpus is source-controlled text from a software repo; the queries are BEIR claims |
| U4 | `nfcorpus → dogfood` | 323 | unrelated | same |

**Cross-dataset fairness, stated plainly.** `scifact` and `nfcorpus` are topically adjacent
(scientific/nutrition abstracts), so a SciFact claim about vitamin D *can* have a near-neighbour
in NFCorpus without that neighbour being its answer. The pair is used as a *conservative* case:
if the queries' answers genuinely are absent, then U1/U2 must read as "unanswerable", and where
they read as "answerable" (their scores sit close to A1/A2, §3) the honest reading is either
topical proximity or a genuine partial answer — the driver cannot tell them apart, and this memo
does not pretend otherwise. The measured outliers name the ambiguity rather than hiding it: the
highest cross-dataset scores are `scifact` claim `1099` **"Statins decrease blood cholesterol."**
(0.8755 against nfcorpus), `36` **"A deficiency of vitamin B12 increases blood levels of
homocysteine."** (0.8487), and on the mirrored side `PLAIN-1262` **"Global Burden of Disease
Study"** (0.8782 against scifact) and `PLAIN-307` **"Vitamin D: Shedding some light on the new
recommendations"** (0.8424). These are exactly the topics both corpora write about: the condition
is conservative, because a genuinely-absent answer is the *best* case for the floor and these
rows are the worst. The cleaner unanswerable case (dogfood, U3/U4) separates much better (§4) —
which localises the difficulty precisely in the corpus whose "absence" is least certain.

**Dogfood fairness, checked rather than asserted.** `docs/research/cosmos-surface-probes.md` —
the memo that recorded F7 — is ITSELF part of the dogfood corpus, and so are the repo's other
retrieval memos, so a query phrased in our own vocabulary could match for the wrong reason.
Checked: **no query in either set contains the strings `scifact`, `nfcorpus`, `BEIR`, `cosine` or
`nDCG`** (`re-find` over all 1,109 + 3,237 query texts → 0 hits), so that contamination cannot
have fired. The high outliers are instead **short queries colliding with short markdown
headings**: `PLAIN-3171` **"Convergence of Evidence"** (0.7872 — the corpus's maximum),
`PLAIN-1601` **"memory"** (0.7636), `PLAIN-2880` **"The Answer to the Pritikin Puzzle"** (0.7481),
`PLAIN-2134` **"Splenda"** (0.5776 on mxbai). Nothing approached the in-corpus maxima (0.9224),
and §5's tables price these outliers into the error rates rather than excluding them.

### 2.4 Models: the floor is a property of the model

| model | pinned id | present |
|---|---|---|
| bundled ONNX (bge-small-en-v1.5 int8) | `bge-small-en-v1.5@512990a633a04e48824e7d1d7654e2904d178dc3f622091ef2df38d56cf64f62` (CLS pooling, context 512) | YES — this is the surface default |
| ONNX `mxbai-embed-xsmall-v1` int8 | `mxbai-embed-xsmall-v1@e7b8f69a1b60409e860ec0183569852ccf37144f8ed18982a16a28013a80c576` (mean pooling, context 4096) | YES — the second model (§5.3) |
| Ollama `nomic-embed-text` | — | **NO — not measured** |

Ollama absence, evidenced rather than assumed: `command -v ollama` → **ABSENT**;
`GET http://localhost:11434/api/tags` → **connection failed** (curl code 000, 0 response bytes);
no `ollama.service` unit. `nc/default-backend` therefore produced no backend. The driver treats
this as a skip with a printed reason, not an error: a floor calibrated on one model and silently
applied to a different one is the trap `knowledgebase.embedding`'s pinned identity exists to
prevent, so the per-model obligation is discharged by the two models that ARE present, and
Ollama is reported as an open row.

### 2.5 What is recorded

Per query: the top-1 cosine, the top-5 cosines, `gap = top1 − mean(top1..top5)`,
`scaled = top1 − selfsim-median(target corpus)`, `ref = top1 / corpus-ref(target corpus)`.
Per corpus: the self-similarity baseline (512 deterministic distinct piece pairs) and the
corpus-ref (200 self-text probes: a piece's own text as the query, its own vector EXCLUDED from
its ranking). Neither baseline uses an evaluation query. All of it lands in
`target/bench/dokimasia/floor.edn`.

---

## 3. The distributions (the raw finding)

### 3.1 Top-1 per condition — bundled model

| condition | n | min | q05 | median | mean | q95 | max |
|---|---|---|---|---|---|---|---|
| **A1** scifact→scifact | 300 | 0.6111 | 0.7037 | **0.8215** | 0.8154 | 0.9048 | 0.9224 |
| **A2** nfcorpus→nfcorpus | 323 | 0.5715 | 0.6149 | **0.7516** | 0.7482 | 0.8697 | 0.9129 |
| **U1** scifact→nfcorpus | 300 | 0.5824 | 0.6480 | 0.7338 | 0.7321 | 0.8060 | 0.8755 |
| **U2** nfcorpus→scifact | 323 | 0.5643 | 0.6065 | 0.7098 | 0.7072 | 0.8067 | 0.8782 |
| **U3** scifact→dogfood | 300 | 0.5584 | 0.5943 | 0.6422 | 0.6436 | 0.7002 | 0.7637 |
| **U4** nfcorpus→dogfood | 323 | 0.5290 | 0.5861 | 0.6474 | 0.6469 | 0.7060 | 0.7872 |
| **A pooled** | 623 | 0.5715 | 0.6345 | **0.7892** | 0.7805 | 0.8909 | 0.9224 |
| **U pooled** | 1,246 | 0.5290 | 0.5993 | 0.6727 | 0.6822 | 0.7875 | 0.8782 |

Read as numbers:

* **The pooled medians are 0.116 apart** (0.7892 vs 0.6727) with distributions overlapping over
  **0.5715–0.8782**. Any floor in that band trades one error for the other; §5 prices it.
* **The answerable queries' own floor is high**: 10 % of answerable queries score below
  **0.6345** (pooled q05), i.e. the corpus's own answer-bearing queries routinely score lower
  than a quarter of the out-of-corpus ones (U pool q75 = 0.7270 > A pool q05 = 0.6345). The F7
  overlap was not an artefact of 25 hand-picked questions.
* **Cross-dataset is the hard regime**: U1/U2 medians (0.7338 / 0.7098) sit between the
  in-corpus and the unrelated condition, i.e. a query run against a *neighbouring* corpus scores
  nearly as high as one run against its own. That is the measured form of "topical proximity
  looks like an answer".
* **Unrelated is the easy regime**: U3/U4 medians 0.6422 / 0.6474, with 95 % below 0.7060 and
  maxima as the outliers (0.7637 / 0.7872).
* **Within answerable, the two corpora differ by 0.07 median** (scifact 0.8215 vs nfcorpus
  0.7516) — the corpus changes the scale, not just the queries.

### 3.2 Top-5 (context)

The top-5 mean is what `gap` measures; the recorded raw rows carry all five scores per query
(`floor.edn`). The pooled answerable median `gap` is 0.0246 (i.e. the top-5 mean is ~0.025 below
the top hit) vs 0.0141 out-of-corpus: in-corpus queries have a *steeper* head, but the difference
is small in absolute terms and, per §4, the margin separates WORSE than the raw score.

### 3.3 The corpus's own scale (bundled model) — the reason the band is narrow

Measured on the bundled pass (dogfood: 4,790 pieces — see §5.3's corpus note).

| corpus | self-similarity median (512 random distinct pairs) | corpus-ref (200 self-text probes, self excluded) |
|---|---|---|
| scifact | **0.6187** | 0.9456 |
| nfcorpus | **0.6022** | 0.9536 |
| dogfood | **0.6107** | 0.8271 |

Two facts worth the space:

* **Unrelated pieces inside these corpora score ≈0.60 cosine** on this model, nearly identically
  across three very different corpora (0.6022–0.6187). That is the model's unrelatedness floor,
  and it is why a "low" cosine of 0.576–0.724 (F7) was never reassuring: most of that range is
  what ANY two unrelated texts score. The usable dynamic range above the unrelatedness floor is
  ~0.6→0.93, not 0→1.
* A piece's own text as a query retrieves a near-duplicate at **0.9456** (scifact) / **0.9536**
  (nfcorpus) / **0.8271** (dogfood). [INFERENCE] the dogfood value is lower because that corpus is
  heterogeneous (short markdown blocks, tables, headings) and its own text is not always its
  closest piece — this memo did not test that explanation, it only measured the numbers. This is the corpus's "what a really good
  match scores HERE" reference, and it explains why `ref` (dividing by it) is not a good
  discriminator: the reference differs by 0.13 across corpora while the discriminating signal is
  ~0.1.

---

## 4. Does ANY signal separate? (AUC, floor-free)

`separation` is the AUC / Mann–Whitney statistic: the probability a random answerable query
scores above a random unanswerable one (ties ½). 0.5 = nothing; 1.0 = perfect. Answerable side is
the pooled 623 in every row (so the rows are comparable).

| unanswerable condition | n | **top1** | gap | scaled | ref |
|---|---|---|---|---|---|
| U1 scifact→nfcorpus | 300 | 0.7243 | 0.7048 | **0.7029** | 0.7313 |
| U2 nfcorpus→scifact | 323 | 0.7788 | 0.6663 | **0.8089** | 0.7669 |
| U3 scifact→dogfood | 300 | 0.9338 | 0.7207 | **0.9411** | 0.7073 |
| U4 nfcorpus→dogfood | 323 | 0.9268 | 0.6885 | **0.9340** | 0.6884 |
| **pooled** | 1,246 | 0.8414 | 0.6944 | **0.8476** | 0.7236 |

* **Something separates — it just is not clean.** Pooled 0.841 means the top-1 score beats a coin
  flip decisively and would still produce a large error at ANY single cut.
* **The regime split is the finding.** For the corpus with a genuinely absent answer (U3/U4,
  AUC ≈0.93) the score is a usable discriminator; for a *neighbouring* corpus (U1/U2, AUC
  0.72–0.78) it is a weak one. A user's "different corpus" will look like one of these two, and
  the surface cannot know which — so the honest floor has to be priced on the pessimistic case.
* **The margin signals are worse, not better.** `gap` (top-1 minus top-5 mean) is the WORST of
  the four (0.694 pooled; 0.666–0.721 per condition). The intuition "a confident hit stands out
  from its neighbours" is measurably false here: a strong-but-unsupported hit and a weak one have
  nearly the same head structure.
* **`scaled` edges out the absolute score by 0.006 pooled (0.8476 vs 0.8414)** — well inside
  noise — while beating it clearly in the two cross-dataset conditions (0.8089 vs 0.7788 for U2)
  and roughly tying in the unrelated ones. Subtracting the corpus's unrelatedness floor is
  defensible on principle (it is one subtraction with a documented, query-free reference) even
  though the measured gain is marginal.
* **`ref` (ratio to the corpus's best-case) is worse than the raw score pooled** (0.7236): the
  reference is a corpus constant (0.83–0.95), so dividing by it mostly rescales, and where the
  corpus's best-case is unusually high (this repo's own docs, 0.8271 with several near-duplicate
  memos) it *penalises nothing*.

The same table on the second model (`mxbai-embed-xsmall-v1`, same sets; per-condition detail in
§5.3) reproduces the shape and is a touch better: top1 **0.8576** / gap 0.7152 / scaled
**0.8630** / ref 0.7872 pooled, with U1 0.7628, U2 0.7969, U3 0.9460, U4 0.9243. So the ranking of
the signals is a property of the measurement, not of one model: `scaled ≳ top1 > ref > gap`.

**So: nothing separates well. The measured strength of the signal is AUC 0.84–0.86 pooled, 0.72–0.95
by regime, and no reference-based rescaling materially improves it.**

---

## 5. The candidate-floor table (error rates)

At each floor: a query is FLAGGED iff its **top-1 score < floor** (a score exactly on the floor
cleared it). `FA-rate` = share of ANSWERABLE queries wrongly flagged (the surface doubt cast on a
query the corpus answers); `recall` = share of UNANSWERABLE queries correctly flagged (the flag's
benefit). `precision` = of the flagged, the share truly unanswerable. All rows: answerable =
pooled 623; unanswerable = pooled 1,246; bundled pin.

### 5.1 Pooled (the decision-relevant table)

Floors below 0.54 flag nothing at all (no query in either set scores that low) and are omitted
from the head; nothing above 0.88 changes except that the last answerable query is flagged at
0.94, so the tail is included for completeness.

| floor | answerable flagged | **FA-rate** | unanswerable flagged | **recall** | precision | F1 |
|---|---|---|---|---|---|---|
| 0.54 | 0 | 0.0000 | 1 | 0.0008 | 1.0000 | 0.002 |
| 0.56 | 0 | 0.0000 | 4 | 0.0032 | 1.0000 | 0.006 |
| 0.58 | 2 | 0.0032 | 26 | 0.0209 | 0.9286 | 0.041 |
| 0.60 | 8 | 0.0128 | 65 | 0.0522 | 0.8904 | 0.099 |
| 0.62 | 21 | 0.0337 | 179 | 0.1437 | 0.8950 | 0.248 |
| 0.64 | 35 | 0.0562 | 341 | 0.2737 | 0.9069 | 0.420 |
| 0.66 | 52 | 0.0835 | 526 | 0.4222 | 0.9100 | 0.577 |
| 0.68 | 69 | 0.1108 | 676 | 0.5425 | 0.9074 | 0.679 |
| **0.70** | **96** | **0.1541** | **789** | **0.6332** | **0.8915** | **0.740** |
| 0.72 | 126 | 0.2022 | 899 | 0.7215 | 0.8771 | 0.792 |
| 0.74 | 166 | 0.2665 | 1009 | 0.8098 | 0.8587 | 0.834 |
| 0.76 | 216 | 0.3467 | 1111 | 0.8917 | 0.8372 | 0.864 |
| **0.78** | **281** | **0.4510** | **1167** | **0.9366** | **0.8059** | **0.866** ← max F1 |
| 0.80 | 352 | 0.5650 | 1201 | 0.9639 | 0.7733 | 0.858 |
| 0.82 | 419 | 0.6726 | 1229 | 0.9864 | 0.7458 | 0.849 |
| 0.84 | 478 | 0.7673 | 1240 | 0.9952 | 0.7218 | 0.837 |
| 0.86 | 535 | 0.8587 | 1244 | 0.9984 | 0.6993 | 0.822 |
| 0.88 | 575 | 0.9230 | 1246 | 1.0000 | 0.6842 | 0.813 |
| 0.90 | 602 | 0.9663 | 1246 | 1.0000 | 0.6742 | 0.805 |
| 0.92 | 621 | 0.9968 | 1246 | 1.0000 | 0.6674 | 0.801 |
| 0.94 | 623 | 1.0000 | 1246 | 1.0000 | 0.6667 | 0.800 |

Min-cost floor for `cost(f) = FA-rate(f) + w·(1 − recall(f))`:

| w | floor | FA-rate | recall |
|---|---|---|---|
| 0.25 | 0.68 | 0.1108 | 0.5425 |
| 0.50 | **0.70** | 0.1541 | 0.6332 |
| 1.00 | 0.76 | 0.3467 | 0.8917 |
| 2.00 | 0.76 | 0.3467 | 0.8917 |
| 4.00 | 0.78 | 0.4510 | 0.9366 |

Read as numbers: the pooled table has **no good operating point**. Any floor ≤0.68 leaves most
out-of-corpus queries unflagged (recall below half); any floor that catches ~90 % of them
(0.76–0.78) doubts a third to nearly half of the queries the corpus CAN answer. The precision
column is the one reassuring number and it barely moves (0.89 at 0.70 → 0.81 at 0.78): when this
flag fires it is right about 80–90 % of the time, which is why the recommendation (§7) is a
conservative floor rather than none at all.

### 5.2 Per unanswerable condition (where the errors come from)

Answerable side is pooled (623) in every row; recall is per condition. This is the table that
says WHICH out-of-corpus case the flag is good at.

| floor | FA-rate (pooled A) | U1 scifact→nfcorpus (300) | U2 nfcorpus→scifact (323) | U3 scifact→dogfood (300) | U4 nfcorpus→dogfood (323) |
|---|---|---|---|---|---|
| 0.68 | 0.1108 | 0.1067 | 0.3344 | 0.8833 | 0.8390 |
| **0.70** | **0.1541** | **0.2000** | **0.4520** | **0.9467** | **0.9257** |
| 0.72 | 0.2022 | 0.3600 | 0.5666 | 0.9833 | 0.9690 |
| 0.74 | 0.2665 | 0.5767 | 0.6811 | 0.9933 | 0.9845 |
| 0.76 | 0.3467 | 0.7667 | 0.8080 | 0.9967 | 0.9938 |
| 0.78 | 0.4510 | 0.8600 | 0.8885 | 1.0000 | 0.9969 |
| 0.80 | 0.5650 | 0.9267 | 0.9288 | 1.0000 | 1.0000 |

Per-condition max-F1 floors: U1 **0.76** (F1 0.6166), U2 **0.76** (F1 0.6525), U3 **0.68**
(F1 0.8360), U4 **0.70** (F1 0.8329). Per-condition min-cost at w=1: U1 0.76, U2 0.76, U3 0.70,
U4 0.70.

**The two regimes are not the same problem, and the pooled row averages them.** At a floor of
0.70 the flag catches **94.7 % / 92.6 %** of the genuinely-unrelated cases (U3/U4) but only
**20.0 % / 45.2 %** of the cross-dataset ones (U1/U2). To reach ~85 % on U1/U2 the floor must rise
to 0.78 — where the false-alarm rate is 45.1 %, i.e. the flag would doubt nearly half of the
answerable traffic. **There is no floor that is good at both**, and a deployment cannot know
from the query which regime it is in (§6).

### 5.3 The second model — same corpora, same queries, a different scale and a different floor

`mxbai-embed-xsmall-v1@e7b8f69a…` (mean pooling, 512-token policy, 384 dims, same tokenizer digest
as bge). Same 623 answerable / 1,246 out-of-corpus queries, same driver, same corpora.

Its distributions are on another scale (top-1 median: `scifact→scifact` 0.6059, `nfcorpus→nfcorpus`
0.5085, `scifact→dogfood` 0.2861, `nfcorpus→dogfood` 0.3017), and so is the corpus's
unrelatedness baseline: **self-similarity median 0.1051 / 0.1462 / 0.1752** where bge said
0.6187 / 0.6022 / 0.6107.
Its separation is marginally BETTER than bge's (§4's signals, same sets):

| model | top1 AUC | scaled AUC | pooled min-cost floor at w=0.5 | at w=1 |
|---|---|---|---|---|
| bundled bge-small-en-v1.5 | 0.8414 | 0.8476 | **0.70** (FA 0.1541, recall 0.6332) | 0.76 (FA 0.3467, recall 0.8917) |
| mxbai-embed-xsmall-v1 | 0.8576 | 0.8630 | **0.42** (FA 0.1894, recall 0.7464) | 0.46 (FA 0.2520, recall 0.8379) |

mxbai's per-condition AUCs: U1 0.7628, U2 0.7969, U3 0.9460, U4 0.9243 — the same two-regime
pattern. Its pooled floor table (abridged; full rows in `floor.edn`):

| floor | FA-rate | recall | precision |
|---|---|---|---|
| 0.36 | 0.0947 | 0.5401 | 0.9194 |
| 0.40 | 0.1605 | 0.6830 | 0.8948 |
| **0.42** | **0.1894** | **0.7464** | **0.8874** |
| 0.44 | 0.2295 | 0.8050 | 0.8752 |
| 0.46 | 0.2520 | 0.8379 | 0.8693 |
| 0.50 | 0.3274 | 0.8949 | 0.8453 |
| **0.52** | 0.3788 | 0.9222 | 0.8296 ← max F1 (0.8734) |
| 0.56 | 0.4960 | 0.9510 | 0.7932 |

per-condition max-F1 floors on mxbai: U1 0.50, U2 0.52, U3 0.40, U4 0.42.

**This is the per-model argument, in one number: the same procedure puts the corresponding floor
at 0.70 for bge-small and 0.42 for mxbai — 0.28 apart on a 1.0 scale.** A floor copied from one
to the other would be meaningless: 0.70 sits between mxbai's pooled-answerable q75 (0.6459) and
q95 (0.7631), so on mxbai it flags **86.2 %** of answerable queries, while 0.42 on bge flags
**none at all** (bge's answerable minimum is 0.5715). The two models' corpora also sit on
unrelatedness baselines 0.43–0.51 apart (0.6022–0.6187 vs 0.1051–0.1752). mxbai is also the
*better* discriminator on these sets (AUC 0.8576 vs 0.8414): at ≈80 % recall it doubts **22.95 %**
of answerable queries (floor 0.44) where bge doubts **26.65 %** (floor 0.74) — which is a reason
to calibrate per model, not a reason to switch models: this memo measures the floor, not the
model.

*(Corpus note, honest: the dogfood corpus is being rewritten by another session while these runs
happen — the bundled pass indexed 4,790 pieces, the mxbai pass 6,499. The BEIR conditions are
unaffected (same zips, same sha256, same 623 queries), the U3/U4 rows are not directly
comparable across the two models, and the per-model conclusion above rests on the pooled and
cross-dataset rows.)*

---

## 6. Relative vs absolute

Three query-independent references were tried, all computable without any evaluation query, and
all scored on the SAME 623/1,246 sets as the absolute score:

| signal | definition | pooled AUC | verdict |
|---|---|---|---|
| absolute | top-1 cosine | **0.8414** | the baseline; nothing beat it materially |
| `scaled` | top-1 − corpus self-similarity median (§3.3) | **0.8476** | +0.006 pooled; wins the cross-dataset rows (0.8089 vs 0.7788) |
| `gap` | top-1 − mean(top-1..top-5) | 0.6944 | clearly WORSE — the "confident hit stands out" intuition fails |
| `ref` | top-1 ÷ corpus-ref (200 self-text probes) | 0.7236 | worse: the reference is a corpus constant, and it is not constant ACROSS corpora (0.83–0.95) |

**Answer to the question asked:** a relative signal does NOT separate better than the absolute
floor in any way worth a new interface. The one relative signal worth keeping is the *diagnostic*
one — a corpus's self-similarity scale is what makes an absolute number interpretable at all, and
it is the cheapest thing to record beside the floor. It is also emphatically a model datum:
**0.60 on all three corpora for bge-small (0.6022–0.6187) but 0.11–0.18 for mxbai** (§5.3).

The one genuinely query-independent reference that DID help is not a score transformation but a
*conditioning*: the answerable/out-of-corpus gap is much wider for an unrelated corpus (AUC 0.93)
than for a neighbouring one (0.72–0.78). Nothing in the query or the result list tells the
surface which regime it is in — that is a corpus-level property the surface cannot compute from
one query.

---

## 7. Recommendation, with its justification

**Adopt a floor of 0.70 for the bundled pin, as a FLAG, and state it with its error rates.**

The cost being minimised, stated so it can be argued with: an agent that acts on a
confidently-presented hit from a corpus that cannot answer the question is the failure mode the
maintainer decided to fix (F7 calls it "the highest-frequency silent wrong answer on the
surface"), and it costs more than a doubt. But the flag is a *doubt on hits that are still
returned* (§9), not a deletion, so a wrongly-doubted answer is not as expensive as a missed
absence. Weight accordingly: `cost(f) = FA-rate(f) + w · (1 − recall(f))` with **w = 0.5** — one
missed out-of-corpus query is worth two wrongly-doubted answerable ones.

`min-cost-floor` over §5.1 at w = 0.5 picks **0.70**, which costs exactly:

| | at floor 0.70 |
|---|---|
| answerable queries wrongly flagged | **96 / 623 = 15.41 %** |
| out-of-corpus queries correctly flagged | **789 / 1246 = 63.32 %** |
| of the queries flagged, truly out-of-corpus | **89.15 %** (precision) |
| F1 | 0.740 |
| recall on the *unrelated* corpus (U3/U4) | **94.67 % / 92.57 %** |
| recall on the *neighbouring* corpus (U1/U2) | **20.00 % / 45.20 %** |

The reasoning beyond the single objective:

* **The maintainer's own case is the one this floor is good at.** F7's failure is an agent asking
  out of a corpus that cannot answer — the measured analogue is U3/U4, where 0.70 catches
  92–95 %. The floor is chosen for that case and priced on the pessimistic one.
* **Below ~0.68 the flag is decoration**: recall 54.25 % pooled and, worse, it has nothing to say
  about the unrelated corpus beyond the mid-80s, because everything scores above the model's own
  unrelatedness floor of ~0.60.
* **Above ~0.76 the flag becomes background noise**: at 0.78 (the F1 optimum) it doubts **45.10 %**
  of the queries the corpus CAN answer; a warning that fires on nearly half of all traffic is
  indistinguishable from no warning, which is the same product outcome as having no signal at all.
* **0.70 is a stated trade, not a turning point** — the honest way to read §5.1 is that the curve
  is smooth and the choice is a policy, so it is offered with the price list rather than as a
  discovery. Its neighbours are equally defensible: **0.68** (w = 0.25: FA 11.08 %, recall
  54.25 %), **0.74** (FA 26.65 %, recall 80.98 %), **0.78** (max F1: FA 45.10 %, recall 93.66 %).
  The recommendation is 0.70 for w = 0.5; a maintainer who weighs a missed absence as heavily as
  a doubted answer gets 0.76 (FA 34.67 %, recall 89.17 %) and should take it knowingly.
* **It is a per-model number.** 0.70 belongs to `bge-small-en-v1.5@512990a6…`; the same
  procedure on `mxbai-embed-xsmall-v1@e7b8f69a…` picks **0.42** (§5.3). This measurement supports
  the maintainer's inclination that the floor is a datum of the pinned embedding profile, and
  §8.2 argues it out rather than assuming it.

**What the recommendation is NOT.** It is not a claim that queries below 0.70 have no answer:
the answerable distribution has 5 % of its mass below **0.6345** (pooled) and its minimum at
**0.5715**, and at 0.70 the flag is wrong about a genuine answer 15.41 % of the time. It is not
a truncation order; §9 argues for flag-only. And it is much weaker on a corpus that is a
*neighbour* of the query set's own domain (recall 20–45 % at 0.70) — which is the strongest
argument that the key must be named as a doubt (§8.1) and never read as "the corpus cannot
answer this".

---

## 8. Naming and placement — PROPOSED, not implemented

### 8.1 The name must not overclaim

We measured "**no hit cleared a floor**". We did NOT measure "the corpus does not contain this".
The gap between the two is exactly §4's AUC: **an answerable query is flagged 15.41 % of the time
at 0.70**, and by construction the flag cannot see an answer sitting below the floor. So the
name must describe the evidence, not the conclusion:

* **`:no-confident-match`** — recommended. It names the observation (no confident match), not a
  property of the corpus. `:not-in-corpus`, `:absent`, `:out-of-corpus` all assert absence and
  are unsupported by this measurement.
* The value should not be a bare boolean. Recommended shape — an added key on the
  semantic/hybrid response map, beside the existing honest flags:

```json
"no-confident-match": {"floor": 0.70, "top_score": 0.63, "model": "bge-small-en-v1.5@512990a6…"}
```

  (the EDN key is `:no-confident-match`, hyphenated like `:query-truncated`; cheshire renders a
  keyword's name unchanged, so the JSON spelling matches). The reader gets the floor, the observed
  score and the identity that floor belongs to. A bare `true` would let a client forget which
  scale 0.70 is on; the model id is what makes the number meaningful (D2).
* The flag is `null`/absent when the top-1 clears the floor — consistent with the existing
  flags (`:degraded`, `:query-truncated`, `:indexing`), which are absent unless true.

### 8.2 Where the floor should live — arguing with the maintainer's inclination

**Agree: the floor is a datum of the pinned embedding PROFILE**, i.e. carried with the model
identity (`bge-small-en-v1.5@512990a6…`) rather than as a global constant. Reasons, in order of
weight:

1. The score scale is the model's (`knowledgebase.embedding`'s canonical string commits to
   runtime/weights/tokenizer/pooling/normalisation/budget/dim dimensions). A new pin means new
   scores; a floor that survived that change is a silent wrongness of exactly the kind the pin
   exists to prevent. §5.3 measures a second model and the numbers differ — the trap is real,
   not hypothetical.
2. It makes invalidation automatic: the floor is *not found* for a pin without one, which the
   surface can turn into "no flag" (fail-open, i.e. present the hits and say nothing) rather than
   a guessed threshold. That is the right failure direction for a *doubt* signal.
3. It keeps one artefact per model, not a second configuration axis to keep in sync.

**The counter-argument, stated honestly, and why it still loses:** the floor is really a property
of (model × corpus), because §3 shows the in-corpus scale moves with the corpus (scifact 0.8215
vs nfcorpus 0.7516 median). A per-model floor is therefore an approximation for a NEW corpus —
and the only corpus the surface ever sees is somebody's own. The measured answer is that the
*marginal* gain from a per-corpus floor is small (§6: subtracting the corpus's own scale buys
+0.006 AUC pooled), so per-model is the right place for the DEFAULT and a per-corpus calibration
can remain a future option (the driver here is exactly what a per-corpus calibration would run).

**Placement, concretely, for whoever implements it** (none of it done in this phase):

* the default floor rides the capability/profile data beside the pinned id — one more field in
  the profile record the registry already carries, NOT a new global `def`;
* the flag is computed where the hits are ranked, i.e. in the semantic/hybrid result assembly,
  from the top hit's `:score` — a pure function of (hits, floor), which is a natural addition to
  `knowledgebase.noema` (it already owns `merge-rank`'s ranking rules) if the owner of that file
  agrees;
* an explicit caller-supplied floor (e.g. `no_confident_match_floor` on `kb_search`) may be
  accepted for experimentation, but the DEFAULT must always be the pinned profile's number.

### 8.3 Where the flag appears

An **added key**, never a new shape, per the one-shape-per-mode ruling
(`docs/MCP.md`'s tool table — "ONE SHAPE", the `kb_similar` row):

* `kb_search` `semantic`/`hybrid` (the map shape with `:degraded`/`:cause`/`:indexing`): add
  `:no-confident-match` alongside them;
* `kb_ask` (same map, plus `:members`/`:citations`): add the same key in the same place — a
  question answered from a doubtful list must carry the doubt;
* `kb_similar` **if and only if** the owner wants it: its shape is `{:neighbors [...]}`, and its
  semantics are "suggestions from one piece's neighbourhood", which is a *local* comparison, not
  a query-vs-corpus one. The floor measured here does not transfer to it (a neighbour list's top
  score against a corpus-wide floor has a different meaning). **Recommendation: no flag on
  `kb_similar` in this phase**, and if one is wanted, calibrate it separately.
* `lexical` mode: unaffected — a lexical score has a different scale entirely, and this memo
  measured none of it.

---

## 9. Operational consequence

**A floor makes the surface refuse to present hits it currently presents — so what breaks?**

1. **The recorded baseline is untouched IF the floor only FLAGS.**
   `target/bench/dokimasia/report.edn` records nDCG@10 / recall@10 / precision@10 / MRR@10 over
   ranked lists. An added flag does not reorder or drop anything, so every one of those numbers
   is a function of the same list and cannot move. (Checked: the file is **gitignored scratch**
   (`git check-ignore` → `.gitignore:2:/target/`), and at the time of writing it holds the LAST
   lexical-policy run — `nfcorpus`, `lexical` policy `or`, nDCG@10 0.13668 — not a multi-mode
   baseline; whatever baseline the maintainer means, it is not currently in that file, and
   nothing in this phase rewrote it.)
2. **If the floor TRUNCATES (drops hits below it) instead of flagging, the baseline DOES change**
   — recall@10 and nDCG@10 would fall, because a dropped relevant hit cannot be counted. That is
   a second, unmeasured feature (a *filter*), and this memo recommends against conflating it with
   the flag: flagging is reversible in the client, truncation is not.
3. **Existing consumers do not break on an added key.** Checked:
   * `scripts/dokimasia_beir.clj`'s `hits-of` reads named keys (`:hits`, `:degraded`,
     `:indexing`) and classifies by shape (vector vs map) — an added key is invisible to it;
   * `scripts/kb_ask.clj` destructures `{:keys [hits degraded cause hint indexing attribution]}` —
     an added key is ignored, and printing it is a separate, later choice;
   * `test/knowledgebase/facade_test.clj`, `mcp_ask_test.clj`, `embed_warning_test.clj` assert
     *specific* keys (`(true? (:degraded body))`, `(number? (:score hit))`) — key-additive, so
     they keep passing. Grepped for the residual risk — an exact-map-equality assertion
     (`(= {…} result)`) over a semantic/hybrid search response: the exact-map assertions in the
     suite are either `select-keys`-scoped (`mcp_test.clj` on `{:off :len}`,
     `{:status :filled :covered :remaining}`) or on values of a single key (`(= {:covered 2
     :total 7} (:indexing body))`), never on the whole search response. The implementer should
     still re-run that grep after their own edit, since a new key changes the map's fingerprint
     for any future exact comparison.
   * `docs/MCP.md` and `.omp/skills/kb-mcp/SKILL.md` state the flag list explicitly
     (`:degraded`, `:cause`, `:indexing`, `:query-truncated`) and MUST be updated with the new
     key, or the docs will be the thing that lies. Neither was touched in this phase (the skills
     tree is out of scope for it), so both are the implementer's follow-up.
4. **`kb_ask`'s stubbornness is the real product question.** `kb_ask` exists to produce an
   ANSWER from hits. A floor does not stop it answering (the hits are still there); it adds a
   field the caller may act on. If the maintainer wants `kb_ask` to *refuse to answer* under the
   floor, that is a behaviour change with its own measurement (at 0.70 it would refuse-or-doubt
   **15.41 %** of answerable questions and stay silent on **36.68 %** of the out-of-corpus ones),
   and it belongs in the follow-up, not in the flag.
5. **Cost:** no new work per query — the flag is a comparison on a score already computed. The
   `top_score` in the value is free; the `model` id is already on the session.

---

## 10. Honest limits

* **"Not in this corpus" is an inference from a weak match, never a finding.** Every table above
  measures the score's ability to separate two measured populations. It cannot prove absence,
  and at 0.70 it mislabels **15.41 %** of answerable queries as doubtful while still missing
  **36.68 %** of the out-of-corpus ones. The memo's whole point is that the flag must be named
  and documented as a doubt (§8.1).
* **Cross-dataset "absence" is an assumption, not a checked fact** (§2.3). U1/U2 are the weakest
  rows and also the ones where the score separates worst; the honest reading is that a
  *neighbouring* corpus is where the signal fails, and the numbers cannot distinguish "topically
  close" from "partially answered".
* **Answerable is defined as "≥1 positive judgment exists in this corpus", not "the answer was
  found".** The flag fires on the top-1 score alone, so a query whose relevant document sits at
  rank 4 with a below-floor score counts as a false alarm even though the answer was in the
  corpus. The stricter frame — restrict the answerable set to queries whose OWN top-1 hit is
  judged relevant, i.e. "the flag cost us a hit we would have wanted" — needs a topos→document
  mapping in the scoring loop (the driver currently keeps scores only) and would LOWER the
  false-alarm rate. It is the first refinement to run, and it does not change §4's ranking of the
  signals.
* **The dogfood corpus contains this repo's own retrieval memos** (including the F7 memo). Checked
  rather than assumed: no query in either set mentions `scifact`, `nfcorpus`, `BEIR`, `cosine` or
  `nDCG`, so that contamination cannot have fired, and the high outliers are short queries
  colliding with short markdown headings (§2.3). The floor table prices them in rather than
  excluding them. **The corpus also changed size between the two model passes** (4,790 pieces for
  the bundled pass, 6,499 for mxbai — another session was rewriting it), so the U3/U4 rows are
  not comparable across models; the BEIR rows are (same zips, same sha256).
* **One query-set size per corpus** (300 scifact / 323 nfcorpus judged queries). The BEIR sets
  have no more judged queries; a broader query mix (verbatim in-corpus questions, like F7's 25)
  is not included, and that is where the *answerable* tail below 0.70 might be fatter or thinner.
* **Latency in the driver log is not a ranking**: the machine was running other sessions (12
  cores, ~27/30 GB in use). The scoring rates (170–375 ms/query, exact scan) are upper bounds and
  are not compared in this memo.
* **The SNIPPET of a hit was never inspected.** The flag is score-only; whether a client can tell
  a plausible-looking snippet from an answer is a different question (F7's original complaint) and
  this memo does not answer it.
* **Ollama `nomic-embed-text` unmeasured** (§2.4). Its row is open, not zero: the driver re-runs
  it unchanged when a daemon answers.
* **mxbai measured** (§5.3) as the second model, not because it is a candidate default, but to
  discharge the per-model obligation with a model that is actually present.

---

## 11. Reproduce

```bash
export PATH=$PATH:~/tools/clojure/bin

# bundles + mxbai, both BEIR corpora, the unrelated dogfood corpus (read-only)
clojure -J-Xmx4g -M -e "(load-file \"scripts/dokimasia_floor.clj\") \
  ((resolve 'dokimasia-floor/-main) \"--models\" \"bundled,mxbai\" \
   \"--datasets\" \"scifact,nfcorpus\" --out target/bench/dokimasia/floor.edn)"

# a quick pass (small query cap, coarse floors)
clojure -J-Xmx4g -M -e "(load-file \"scripts/dokimasia_floor.clj\") \
  ((resolve 'dokimasia-floor/-main) \"--models\" \"bundled\" --max-queries 25 \
   --probes 20 --floors 0.6,0.7,0.75 --out /tmp/floor-smoke.edn)"
```

The BEIR zips are fetched + sha256-verified on first use into `target/bench/dokimasia/`
(the same cache `scripts/dokimasia_beir.clj` uses). The driver prints the pinned id, every
corpus size, the two corpus baselines, the surface-equivalence check, the distributions, the AUCs
and the floor tables, and writes the raw per-query rows to `floor.edn`.
