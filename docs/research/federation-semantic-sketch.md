# Federation semantic search — a decision sketch (Revision 2)

> **Naming note:** the cross-cosmos layer this document discusses is now called
> **Koine** (κοινή) — see [GLOSSARY](../GLOSSARY.md). This file is a dated record
> and keeps its original wording. Every stale spelling below maps onto the renamed
> layer: the namespace `knowledgebase.federation` → `knowledgebase.koine`, the
> adapter path `store/federation.clj` → `store/koine.clj`, and the cosmos side-map
> key `:federation` → `:koine` (migrated at load, `cosmos.clj:63-69`).

*Status: design analysis for the maintainer, written after F2a landed. This doc
changes no code and wires nothing; every claim about existing behaviour cites
`file:line`. Anything speculative is labelled **[speculation]**. Nothing here
is implemented.*

**Revision 2 (2026-10-05)** records the maintainer's decisions on the three open
questions of Revision 1 and **updates the affected sections in place** rather
than appending contradictions. The superseded option in §2 (vector exchange) is
retired with its reasoning retained; a new §9 (model identity and the
`EmbeddingBackend` SPI) is a requirement. "Revision 1" is the prior of this file.

---

## Decisions taken (2026-10-05)

These close Revision 1's three open questions and constrain everything below.
The rationale is quoted so the reasoning survives.

### D1 — Disclosing a vector is NOT acceptable

**Framing (maintainer):** see **Shoshanna Cox's work vis-à-vis NIST and the
adversarial-subspace problem** — embeddings are attackable / invertible, so they
are **tainted derived data**; and the governing principle is **"bind
non-deterministic code (LLMs) within deterministic bounds."**

Consequences, which the rest of this doc now assumes:

- **No vector ever crosses a cosmos boundary** — not as an optimisation, not
  under any permission. Revision 1's §2(b) *vector exchange* is **REJECTED**.
  The Rev-1 reasoning still stands (a disclosed vector is an irrevocable copy
  that weakly inverts to content), and the adversarial-subspace argument
  upgrades it from "lossy" to "attackable".
- Semantic federation therefore keeps only:
  **(i)** **local-only ranking over a resolved window** where payload policy
  permits, and
  **(ii)** a **shard-side ranking oracle** that returns `{topos, rank/score}` —
  **never a vector, never payload**.
- The oracle still leaks: a ranking oracle is **probeable** (repeated queries
  recover corpus structure), so it needs a **per-requester query budget** and
  **advisory-only** semantics. The F2 handler budgets alone (depth / fetches /
  bytes / wall / handlers) are **not** enough.
- **Deterministic bounds, stated explicitly:**
  **topos = identity (deterministic)**; **budgets = resource bounds
  (deterministic)**; **policy = access (deterministic)**; **scores are
  non-deterministic derived data** — advisory, never identity, never
  link-creating. The repo already rules this for noema: vectors are derived data
  (`noema.clj:5`) and results are auditable **SUGGESTIONS** (`noema.clj:7`);
  search exists to *find addresses*, then structure is followed
  (`mcp.clj:105`).

### D2 — The model id IS part of the wire contract

A cosmos that cannot serve the required model returns a **typed refusal**,
never a score (mirroring the existing dimension-mismatch `ex-info`,
`noema.clj:101-103`, `hnsw.clj:325-329`). Further direction — a **requirement,
not a question**, developed in §9:

- ship server *and* client with **small embedding models that run on most
  hardware**, ideally through an **ad-hoc inference layer so Ollama is not a
  hard dependency**;
- a server should be able to hold **several models** so it can serve more
  clients (the sidecar is already keyed `model-id → topos → vector`,
  `store/edn.clj:8-10`, so multi-model storage is a natural fit);
- the wire identity must be a **pinned model identity** (name + digest /
  version), and the sidecar key must carry it — otherwise two cosmoi can believe
  they share a model while their vectors are incomparable. Today the id is a
  bare name (`noema_client.clj:33-37`).

### D3 — A NEW cross-shard rank-fusion function is CONFIRMED

Not an extension of `merge-rank` (`noema.clj:130-160`); the reasoning and the
reciprocal-rank-fusion formulation are in §4.

---

## Context — what exists today

- **Content identity is model-agnostic.** A topos is `sha256(kind|provenance|payload)`
  over the piece itself (`demiourgia.clj:222-258`); a piece carries no vector.
  Vectors are explicitly *derived data*, never part of a payload or digest
  (`noema.clj:5`, `store/edn.clj:8-12`).
- **Vectors live in a sidecar, keyed by model id then topos:**
  `{model-id {topos [vector...]}}` (`store/edn.clj:8-10`), persisted in an R1
  envelope `{:format 2 :vectors ... :ann ... :zetesis ...}`
  (`store/edn.clj:56-89`). The live cache mirrors that keying under
  `[:noema :vectors model-id]` (`mcp.clj:15-20`). The model id is
  `$KB_EMBED_MODEL` or `nomic-embed-text` (`noema_client.clj:33-37`).
- **Semantic ranking is pure and local:** `embed-index` folds `{topos → vector}`
  and precomputes norms (`noema.clj:41-59`); `neighbors` is exact cosine
  (`noema.clj:87-113`); HNSW gives approximate candidate discovery with exact
  rescoring (`hnsw.clj:316-344`). Embedding itself is injected at the edge
  (`noema.clj:161-170`), bounded per call (`mcp.clj:393-460`).
- **Fusion already exists for two lists:** `merge-rank` min-max normalizes each
  list *within itself* and takes a weighted sum over the **intersection** of
  topoi (`noema.clj:130-160`); `facade/search-hybrid` exposes raw
  `:lexical-score` / `:semantic-score` per hit for auditability
  (`facade.clj:78-112`).
- **F2a built the cross-cosmos seam:** a `CosmosHandler` protocol
  (`federation.clj:99-113`), a plain `{key-id → handler}` registry, five
  independently enforced budgets (depth 16 / fetches 256 / bytes 8 MB / wall
  2 s / handlers 8, `federation.clj:158-165`), policy **as data**
  (`federation.clj:82-96`), and a window projection that admits fetched remote
  pieces at their **bare topos** with provenance in a `:federation` side map
  (`federation.clj:23-35`, `federation.clj:367-382`).
- **The settled default policy denies payload, allows structural metadata**
  (`docs/research/federation-sketch.md:24-28`, `federation.clj:89-96`), and the
  window admits a remote piece only after a *payload-allowed* fetch
  (`federation.clj:245-289`).

## The tensions (restated under the decisions)

1. **Identity is model-agnostic; vectors are model-bound — and now tainted.**
   Two cosmoi that share a piece agree on its topos for free. Under D1 they may
   **never** compare that piece's vectors, so agreement about vectors is moot:
   the only thing that may cross is a *ranking about a query*, and even that is
   advisory and budgeted (§2).
2. **The settled default policy denies the material semantic search needs.**
   Ranking needs the text (to embed locally, permitted only for public
   universes) or an oracle answer (vector-free, but probeable). F2's default
   grants neither by itself; D1 chooses the oracle as the only crossing.

---

## 1. Where do vectors live, and what is shareable? (D1)

**What exists, grounded.** Vectors are local derived data (`noema.clj:5`),
stored in a per-cosmos sidecar keyed by model id (`store/edn.clj:8-10`), with
the ANN graph and the zetesis index riding the same envelope
(`store/edn.clj:56-89`). They are never part of a piece, so they never affect a
topos.

**Decision (D1).** Vectors are **local-only**. No vector crosses a cosmos
boundary under any permission. Storage stays model-keyed per cosmos; a server
may hold several models (§9).

**What is shareable instead.** Only an oracle answer — `{topos, rank/score}`
about a **query**, never about the corpus and never a vector. This is the sole
semantic artifact federation may exchange, and it is still a disclosure channel
(§2).

**Retired options, kept for the record.**
- **(b) Vectors cross, keyed by model id — REJECTED (D1).** Reasoning retained:
  a handed-out vector is an **irrevocable copy** (colliding with F2's own
  "revocation is meaningful because no copy exists",
  `docs/research/federation-sketch.md:134`, `:141`) and, per the maintainer's
  Cox/NIST framing, **attackable** in the adversarial-subspace sense. It is
  tainted derived data.
- **(c) Exchange summaries / centroids / ANN routing hints — also ruled out.**
  A centroid is a vector-derived artifact and inherits the same taint; D1 lists
  only (i) local-only and (ii) the ranking oracle as remaining. Consequently
  hierarchical routing (F3) must select cosmoi by **metadata / lexical** signals,
  not by vector summaries (§3).

**Open questions.**
- Does the oracle answer have a minimum quantisation/rounding policy to limit
  information (e.g. rank only, no raw score)? D3 recommends exposing raw scores
  beside fused ranks for auditability — but an oracle returning a *float* is a
  slightly richer probe channel than rank alone.
- Is a bare `topos` in an oracle answer itself sensitive (it reveals that a
  cosmos holds that content)? Under content addressing, a topos is already
  derivable from the content, so it discloses existence, not content —
  consistent with F2's metadata posture (`federation.clj:89-96`).

---

## 2. The policy conflict (D1) — no vector exchange; the oracle's own leak

**Options that remain.**

- **(a) Resolve the window, embed remote payloads locally, kNN locally.**
  Requires payload permission. Under the settled default this is *refused*
  (`federation.clj:245-289`), so it works only for universes that publish an
  explicit public rule. It spends the 8 MB / 2 s budget on payloads just to
  embed them.
- **(b) ~~Exchange vectors while withholding payload~~ — REJECTED (D1).** See
  §1; retained only as the rejected option.
- **(c) Shard-side ranking oracle.** A handler answers *"top-k for this query
  under pinned model M"* with `{topos, rank/score}` — **vector-free and
  payload-free**. This is the chosen crossing (D1 ii). Its cost is the leak
  below.

**The oracle's leak, stated honestly.** A ranking oracle is **probeable**:
repeated, adaptive queries recover corpus structure (which items cluster, which
exist), even though no vector and no payload leaves. So the oracle must be:
- **budgeted per requester** (a **query budget**, distinct from F2's
  depth/fetches/bytes/wall/handlers), and
- **advisory-only** (D1's deterministic bounds: scores never create identity or
  links; `noema.clj:7`, `mcp.clj:105`).

**Policy shape.** Revision 1 proposed a `:vectors` aspect; under D1 it is
**retired**. The aspect that matters now is a **`:query`** (oracle) aspect on
the same data-driven predicate shape F2a already builds —
`{:name :payload :metadata :query}`, each a predicate over
`{:requester :ref :topos :aspect ...}` (`federation.clj:82-96`, `:99-113`).
`default-policy` denies `:query` as it denies `:payload`; a public universe opts
in with a query rate. The F2d "Policy seam" is the natural home.

**Deterministic bounds (restated for review):** topos = identity; budgets =
resource bounds; policy = access; scores = non-deterministic derived data,
advisory only. An LLM/embedder is the non-deterministic component; the framework
binds it with these four.

**Open questions.**
- Unit and size of the query budget: queries per session, per requester, per
  time window? Does it nest **inside** the F2 8-handler / 256-fetch envelope or
  sit **beside** it (D1 says F2 budgets are not enough, so recommend beside)?
- Per-demiourgos granularity for `:query`, as transcopyright's "permission at
  any granularity" suggests (`docs/research/federation-sketch.md:129`)?
- Should the oracle expose raw scores at all, or ranks only (minimising the
  probe channel)? §4 recommends exposing raw per-shard scores beside the fused
  rank; that is a policy-visible trade, not a settled fact.

---

## 3. Query routing / sharding architecture (D1, D2)

**Options.**

- **(i) Local-only over the resolved window.** Resolve the reachable closure
  (F2a already does, `federation.clj:339-382`) and rank the materialized pieces
  locally with `neighbors` / `hnsw/knn`. Bounded by the settled envelope:
  depth 16, 256 fetches, 8 MB, **2 s**, 8 handlers (`federation.clj:158-165`).
  At the documented ~14 ms/piece cold sequential embed
  (`docs/research/retrieval-balance-sketch.md:48`, `mcp-benchmarks.md:27`), 2 s
  buys roughly **140 pieces** of embedding arithmetic **[derived arithmetic,
  not a measurement]**; 8 MB caps payload volume sooner for text-heavy pieces.
  Fine for one-hop / directly-linked refs; too small for "search the
  federation".
- **(ii) Shard-side ranking oracle.** A handler answers *"top-k for this query
  under pinned model M"* from **its own** index, returning `{topos, rank/score}`
  and **never a vector or payload** (D1). This is an extension of the adapter
  seam (`federation.clj:99-113`): the algorithm stays pure, the network stays in
  F2c. This is the only semantic crossing D1 permits.
- **(iii) Hierarchical routing.** Choose *which* cosmoi to consult, then (ii) or
  (i). **Vector summaries/centroids are ruled out (D1)**, so the routing signal
  must be metadata / lexical (titles, kinds, demiourgos, a lexical summary) —
  a weaker but non-tainted signal.

**Recommendation — a staged path.**
- **F2b:** local-only semantic over the resolved window (facade wiring; no new
  protocol) + the `merge-cosmoi` provenance fix (§6) + `kb_resolve`.
- **F2c:** the shard-side ranking oracle over the transport, model negotiation
  (§9), and the `EmbeddingBackend` / registry work (§9).
- **F2d:** the policy aspect for **query** budgets / oracle abuse (vectors are
  off the table).
- **F3:** signed manifests + hierarchical routing over metadata/lexical signals
  (`docs/research/federation-sketch.md:141`).

**Open questions.**
- Who owns the query embedding — the requester (then every consulted shard must
  serve the pinned model, D2) or the shard (then the query *text* crosses, which
  is itself disclosure, and the shard's model may differ)? Recommend requester
  side, with model negotiation; a shard that cannot serve the pinned model
  refuses (D2).
- How many shards may one query fan out to, and is that bounded by the query
  budget of §2 or by the F2 8-handler cap?

---

## 4. Score fusion across cosmoi (D3, expanded)

**Why `merge-rank` cannot be reused — data-model facts, not tuning.**
`merge-rank` emits the **intersection** of its two lists and min-max normalizes
**within each list** (`noema.clj:130-160`). Therefore:
- across **disjoint cosmoi** the intersection is usually empty → it returns
  **nothing**;
- even under one model, the per-shard normalization makes each shard's [0,1]
  scale **local to that shard**, so raw-score averaging across shards compares
  incomparable numbers.

**Recommendation: reciprocal rank fusion (RRF).**

```
fused(d) = Σ_shards 1 / (k + rank_shard(d))          ; k ≈ 60
```

Properties that matter here:
- **rank-based** — immune to per-shard scale differences (the `merge-rank`
  problem);
- **handles disjoint sets naturally** — an absent document contributes 0, so
  the union is correct with no intersection requirement;
- **deterministic** — tie-break on topos ascending, matching the zetesis/noema
  convention (`noema.clj:87-113`);
- **vector-free** — it consumes exactly what D1 permits: `topos` + rank (and
  optionally the raw score beside it).

**Caveats to record.**
- RRF **discards magnitude**. Expose the raw per-shard score **beside** the
  fused rank, mirroring the existing `:lexical-score` / `:semantic-score`
  auditability (`facade.clj:105-110`), so a reviewer can see what each shard
  actually said.
- Where payload policy allows, a **fetch-and-rescore** refinement stage over the
  union of candidates can supersede fusion at the head: resolve the top
  candidates, embed locally, rescore exactly. It is bounded by the F2 envelope
  (~140 pieces of embedding at 2 s, §3(i)). When it runs, the response must say
  **which stage decided each hit** (`:decided-by :rrf | :rescore`) and stay
  flagged advisory.
- **Comparability constraint:** cosine scores are comparable only within one
  `(pinned-model, dim)`. RRF sidesteps this because it uses order, but raw
  scores exposed beside it are still per-model.

**Shard unavailable.** RRF shrinks the sum (an unavailable shard contributes 0)
and the response is **flagged** with `:unavailable-shards`; never a silent zero
penalty. See §7.

**Open questions.**
- The constant `k` (60 is the usual default) and whether to expose both fused
  rank and raw per-shard scores (recommend both).
- Whether fetch-and-rescore is one stage or two (candidate fetch, then rescore)
  in the response contract.

---

## 5. ANN across universes (D1)

**Options.**

- **(a) Per-cosmos HNSW + fan-out merge.** Each cosmos keeps its own graph; the
  query fans out and merges candidate sets.
- **(b) One cross-cosmos index.** Under D1 this is **impossible**: it would
  require vectors to leave their cosmos and be centralized. (Rev-1 phrased this
  as a conflict with the vector policy; D1 makes it a hard prohibition.)
- **(c) No ANN; brute cosine over the window.** Exact, and at these scales cheap
  (`retrieval-balance-sketch.md:11-16`), but grows with window size.

**Grounded constraint.** HNSW membership is **append-only**; a redefinition of
an existing topos throws and the hint is "rebuild" (`hnsw.clj:264-290`,
`:282`). A rebuild is what happens when vector values change
(`mcp.clj:468-515`). So a *shared* cross-cosmos index would also pay a full
rebuild on every remote change — unacceptable even before D1.

**Recommendation.** (a): per-cosmos HNSW + fan-out merge. Each cosmos ranks
with its own graph under the negotiated pinned model and returns only
`{topos, rank/score}` (§3(ii)); fusion is RRF (§4). Cost: the merge rescores
`k × shards` candidates exactly (`hnsw.clj:316-344`), cheap at the scales the
retrieval note already calls "fast enough" (`≤100k hyle`,
`retrieval-balance-sketch.md:58`).

**Open questions.**
- Candidate budget per shard (`k` requested vs `ef` beam) — requester or shard?
- Do we ever cache a remote *ranking*? (Recommend no: it is query-dependent and
  re-exposes the probe channel; caching oracle answers widens the leak.)

---

## 6. Provenance and citability

**Grounded facts.** F2a already records where a remote piece came from, in the
`:federation` side map keyed by bare topos: `{:from <key-id> :ref <global-ref>
:fetched-at :policy :requester}` (`federation.clj:23-35`, `:367-382`). Citation
today resolves a ref to its origin and emits `{:position :ref :kind :origin
:title :demiourgos ...}` rows (`facade.clj:244-266`, `:281-289`), and a global
ref that a render/cite would need is detected as `unresolved-global-in`
(`facade.clj:52-62`).

**The citability requirement.** A federated semantic hit must name its source
as a **global ref** `kosmos:<key-id>:<topos>` (`ref.clj:15`, `:24-28`,
`:56-68`) so it can be cited across the boundary, and the requester must know
which cosmos produced the rank.

**The gap, and it is real.** `cosmos/merge-cosmoi` copies only the known
indexes (`cosmos.clj:106-131`), so merging a window **drops** the `:federation`
side map — already called out in the F2a docstring (`federation.clj:32-35`). A
federated hit that has been merged into a local universe would lose its origin.

**Recommendation.**
- Federated result rows carry `:cosmos <key-id>` and `:ref
  kosmos:<key-id>:<topos>` explicitly, so citability does not depend on the
  side map surviving.
- **Fix `merge-cosmoi` to union `:federation`** (a topos reachable from two
  cosmoi is the *same* piece — content addressing guarantees it — so provenance
  becomes a *set of origins* per topos, not a conflict). A source change outside
  this workstream; carries into F2b.

**Open questions.**
- Provenance as a set of origins per topos vs "first writer wins": the former is
  honest (two mirrors), the latter simpler but lossy.
- Should `kb_cite` grow a remote form, or is the existing global-ref path
  (`facade.clj:52-62`) enough once the window is materialized?

---

## 7. Failure and degradation modes

| Failure | Existing convention | Rule for federation |
|---|---|---|
| Remote embedder down | `{:degraded true :cause ... :hits <lexical>}` (`mcp.clj:673-760`, `facade.clj:83-91`) | Degrade to lexical **per shard**, flag `:degraded true` with cause; never drop silently. |
| Model mismatch | dimension mismatch already `ex-info` (`noema.clj:101-103`, `hnsw.clj:325-329`) | **Loud structured refusal** naming the **pinned** model (D2); never compare across models. |
| Budget exhausted mid-fan-out | F2a hard abort naming the budget (`federation.clj:158-165`, `:339-365`) | Hard, loud, names the budget — never a silently truncated window. |
| Partially available shards | `:indexing {:covered :total}` coverage flag (`mcp.clj:725-733`) | RRF **shrinks the sum** (absent shard contributes 0) and the response carries `:unavailable-shards`; partial results flagged, never a silent zero penalty. |
| Unreachable handler | F2a: hard for the root, typed `:refusals` for transitive refs (`federation.clj:245-289`, `:339-365`) | Root unreachable → loud error; a transitive branch → typed refusal, never fatal. |
| Oracle probing | (new — D1) | Per-requester **query budget**; over budget → typed refusal; answers **advisory-only** (`noema.clj:7`). |

**The rule, stated once: no silent partial results.** Every federated search
response is either a complete ranking or a ranking that names what is missing
and why (degraded/cause, coverage, skipped, budget, unavailable-shards).

**Open questions.** Is "some shards timed out" a `:degraded` (results still
useful) or an error (ranking not comparable)? Recommend `:degraded` + explicit
`:unavailable-shards`, since the remaining RRF ranking is still auditable.

---

## 8. Determinism / purity (D1, D2)

**What must stay in core (pure).** The query embedding is supplied by the
caller (`noema.clj:161-170`); ranking and fusion are pure functions of plain
data; resolution stays the pure algorithm of F2a. Under D1 the *only* crossing
is `{topos, rank/score}`.

**Proposed minimal `SemanticHandler` surface (vector-free — D1).** A *separate*
optional protocol, so existing `CosmosHandler`s keep working
(`federation.clj:99-113`):

```
(models       [h])                          -> [{:id <pinned> :dim d} ...]
(dim          [h model])                    -> d | nil
(rank-shard   [h query {:keys [model k]}])  -> {:model <pinned> :dim d
                                                :hits [{:topos t :rank i
                                                        :score s}]   ; NEVER :vector
                                                :degraded ...}
(query-budget [h])                          -> policy data for the :query aspect
```

No method returns a vector, and none returns a payload. `rank-shard` is the
oracle of §3(ii); `models`/`dim` are the capability advertisement of §9; a model
mismatch is a typed refusal at the call site (D2).

**What belongs to transport (F2c).** HTTP, DNS TXT discovery
(`cosmos_id.clj:55-82`), signature verification, model HTTP
(`noema_client.clj:33-37`, `:84-112`), caching, the per-requester query-budget
bookkeeping, and the concrete `EmbeddingBackend`s (§9). None of this enters
core, mirroring F2a's rule that handlers are the only seam.

**Open questions.** Whether `SemanticHandler` extends `CosmosHandler` or remains
independent + composed (recommend independent); whether model negotiation is a
capability probe (`models`/`dim`) or a manifest field (F3).

---

## 9. Model identity, multi-model serving, and the `EmbeddingBackend` SPI (D2)

*New in Revision 2; a requirement from the maintainer, not an open question.*

### What exists, and where the seam already is

Inference is deliberately outside the pure core (`noema.clj:161-170`). The
current seam is a single injected function, `:embedder (fn [texts] -> seq of
vectors)`, held in the MCP state (`mcp.clj:15-20`), implemented by
`transport/noema_client.clj` against Ollama (`default-url`,
`default-model` from env, `noema_client.clj:28-37`; input-sizing and the
context-length recovery ladder, `:51-112`). The model id is a bare name and the
sidecar key is that name (`store/edn.clj:8-10`).

### The SPI

Replace the single injected fn with an explicit backend boundary:

```
EmbeddingBackend
  (models  [b])          -> [{:id <pinned-id> :dim d :labels [...]} ...]   ; capability
  (dim     [b model])    -> d | nil
  (embed   [b model texts]) -> seq of vectors                              ; the one non-deterministic call
  (max-input [b model])  -> chars | nil                                    ; sizing hint (cf. noema_client)
```

- **Ollama HTTP backend** — today's behaviour, wrapped (`noema_client.clj`).
- **Bundled / in-process backend** — no Ollama dependency (the maintainer's
  "ad-hoc inference layer").
- A **model registry** holds the configured backends and their models; a cosmos
  **advertises capabilities** (which pinned models it can serve) via `models`,
  later a signed manifest field (F3).
- **Config**: `KB_EMBED_MODEL` / `KB_OLLAMA_URL` (`noema_client.clj:28-37`) give
  way to an explicit registry config (backends + models + defaults), so a
  server can hold **several models** and route a client to one it serves.

### Bundled runtime — evaluation and recommendation

| Runtime | Shape | Pros | Cons |
|---|---|---|---|
| Ollama HTTP (today) | out-of-process daemon | already shipped; many models | a hard external dependency; not "on most hardware" out of the box |
| **ONNX Runtime (Java)** | native lib + Java API, in-process | small, CPU-friendly, prebuilt natives, no Python/torch at runtime; int8-quantisable | needs a converted model + a tokenizer shipped alongside |
| llama.cpp (GGUF, JNI) | native lib, in-process | can run the **same GGUF weights** Ollama uses → weight parity of model identity | JNI native bundling per platform; more build surface |
| DJL (Deep Java Library) | JVM wrapper over ONNX/PyTorch | most JVM-idiomatic, model-zoo loading | heavy dependency graph; pulls engine artifacts |

**Recommendation.** Ship **ONNX Runtime with a small sentence-transformer**
(e.g. an all-MiniLM-class model, ~384-dim, tens of MB) as the default bundled
backend, because it is in-process, CPU-viable on ordinary hardware, ships
prebuilt natives, and needs neither Python nor torch at runtime — satisfying
"small models that run on most hardware" and removing Ollama as a hard
dependency. Choose **llama.cpp/GGUF** instead of, or in addition to, ONNX when
**weight parity with Ollama's existing GGUF models** is the priority (a
cosmos already running `nomic-embed-text` via Ollama could then run the same
weights in-process). Treat **DJL** as the ergonomic wrapper if the dependency
weight is acceptable. **[speculation]** Concrete throughput/RAM figures are not
measured here; this is a fit argument, not a benchmark.

### Pinned model identity (integrity gap, now a requirement)

The model id is a **name, not a pinned version** (`noema_client.clj:33-37`), so
a re-pull that changes the weights silently invalidates cached vectors while the
sidecar keeps serving the old ones. Under D2 the wire identity must be a
**pinned model identity** — name + digest/version — and the sidecar key must
carry it. Implications:
- the sidecar shape `{model-id {topos vector}}` (`store/edn.clj:8-10`) is
  unchanged **structurally**, but `model-id` becomes a pinned id (e.g.
  `name@digest`), so weights changing yields a **new key** and old vectors are
  simply not found rather than silently wrong;
- the MCP config's `:model` (`mcp.clj:15`) and any `KB_EMBED_MODEL`
  (`noema_client.clj:33-37`) become pinned ids;
- negotiation carries the pinned id; a cosmos that cannot serve it refuses
  loudly (D2);
- tolerant reads must treat legacy name-only keys as a **distinct, unpinned
  model** (not silently compatible with a pinned one) — the `restore-sidecar`
  reader already discriminates on structure (`store/edn.clj:56-89`) and can do
  the same for key form.

**Open questions.**
- What exactly is pinned — the model **weights digest alone**, or
  weights + tokenizer + pooling/normalization config? Dimension is already
  enforced (`noema.clj:52-57`); the rest is not.
- Where does the capability advertisement live — an unsigned `models` probe now,
  or a signed manifest field in F3?
- Do we support a **negotiation** (client offers a set, server picks) or a
  strict exact-match refusal? D2 says a server "should be able to hold several
  models so it can serve more clients", which points at negotiation over an
  advertised set.

---

## Assumptions

1. **The embedding-fill path is being fixed in another workstream.** Treat
   "coverage converges over the embeddable set" (`mcp.clj:393-460`, `:140`) as
   an **assumption to state, not a measured fact** — semantic federation is only
   as complete as local coverage.
2. The ~14 ms/piece figure is the documented cold-sequential Ollama cost
   (`retrieval-balance-sketch.md:48`, `mcp-benchmarks.md:27`), reused for the
   2 s arithmetic.
3. **Vector disclosure is unacceptable (D1, decided).** The Cox/NIST
   adversarial-subspace framing is treated as the governing rationale; the
   *degree* of invertibility is not measured here and is **not** re-litigated.
4. `nomic-embed-text` is a name, not a pinned version
   (`noema_client.clj:33-37`); D2 makes a pinned identity a requirement, not a
   question.
5. Budgets are the settled F2 numbers (`federation.clj:158-165`); D1 adds a
   per-requester **query budget** beside them (§2), not inside them.
6. The bundled-runtime recommendation (§9) is a fit argument; its
   throughput/RAM are **not** benchmarked here **[speculation]**.

## Proposed slice order (vector-free world)

- **F2b** — local-only semantic over the resolved window; fix `merge-cosmoi` to
  **preserve `:federation` origins** (§6); `kb_resolve` diagnostic.
- **F2c** — the shard-side **ranking oracle** (`{topos, rank/score}`, never a
  vector) + model negotiation (pinned id, D2) + the `EmbeddingBackend` / model
  registry work (§9).
- **F2d** — the policy aspect for **query** budgets / oracle abuse (vectors are
  off the table).
- **F3** — signed manifests + hierarchical routing over metadata/lexical signals.

## Smallest experiment that would validate the top recommendation

A **hermetic, two-cosmos prototype** (no network, no Ollama), extending the
F2a in-memory handler style, proving the **vector-free contract**:

1. Two in-memory cosmoi, A and B, each holding a piece and its own local
   vectors (never exported).
2. A fake **shard-side ranking handler** for B answering `rank-shard` with only
   `{topos, score}` under a pinned model; A ranks locally.
3. A fake embedder supplies the query vector; fuse the two **disjoint** shards
   with **RRF**, asserting the **topos tie-break**.
4. Assert **no vector appears in any shard response** (the vector-free contract,
   D1); a **model mismatch refuses loudly** (D2); `default-policy` **denies
   payload** while metadata still resolves; and the 2 s / 8-handler envelope
   holds at k=10 × 8 shards.

This validates §3(ii) + §4(RRF) + the D1/D2 posture with zero transport risk.

## Remaining open questions for the maintainer

The Revision-1 three are **decided** (D1/D2/D3). The open questions that remain,
collected from the sections above:

1. **Query-budget shape** (§2): unit, size, and whether it nests inside the F2
   envelope or sits beside it.
2. **Oracle answer richness** (§1/§4): ranks only (minimal probe channel) vs
   ranks + raw per-shard scores (better auditability, richer leak).
3. **Pinned-identity scope** (§9): weights digest alone, or weights + tokenizer
   + pooling/normalization; and strict exact-match vs advertised-set
   negotiation.
4. **Bundled runtime** (§9): confirm ONNX Runtime as the default in-process
   backend, or prefer llama.cpp for GGUF weight parity with Ollama.
