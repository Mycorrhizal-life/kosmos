# GPU offload for the KB pipeline — embeddings on the RX 9070 XT (decision + measured numbers)

**Date:** 2026-10-25. **Author:** `example/install`. **Row:**
`qitem-20261025170033` (maintainer directive: dedicate the GPU to the pipeline, embeddings first,
local LLM second). **Status:** embeddings route installed, running and verified by effect; local
LLM is a stated path, not installed.

## 1. Decision

**Serve embeddings from `ollama` (user-level, no sudo, no `/opt/rocm`) using its bundled ROCm 7.2
libraries, with `bge-m3` as the model — 1024-dim, 8192-token context, multilingual.** The KB
already speaks Ollama's HTTP API (`transport/noema_client.clj`), so this needs **zero code change**
to the transport: the GPU route is a configuration of an adapter that already exists.

Measured on the host, same model, same KB path, 200 corpus-shaped texts: **21.12 embeddings/s on
the GPU vs 2.79 embeddings/s on CPU — 7.6×** (and 0 truncated vs 7.6% truncated under the old
512-token bundled model).

## 2. Why this route, with dated sources

| Question | Answer | Source (date) |
|---|---|---|
| Does ROCm support gfx1201 (RX 9070 XT, RDNA4)? | **Yes, officially**, from ROCm 7.0; the RX 9070 XT / 9070 / 9070 GRE (all gfx1201) are listed ✅ | ROCm "System requirements (Linux)" for 6.4.2, 7.0.0, 7.0.2 and 7.2.1 (all list gfx1201 ✅); "ROCm 10.1.0 compatibility matrix", dated **2026-08-26** |
| Any caveat worth knowing | **Not in ROCm's automatic CI test matrix**, though officially supported — a support statement, not a tested-CI guarantee | ROCm/rocm-libraries issue **#9090**, opened **2026-07-06** |
| Does ollama need a system ROCm install? | **No** — ollama ships its own ROCm libraries as a separate package, extracted alongside the binary | ollama Linux docs, `docs.ollama.com/linux` ("AMD GPU install: also download and extract the additional ROCm package") |
| Bundled ROCm version here | **rocm_v7_2** (`lib/ollama/rocm_v7_2/`) — the release line that lists gfx1201 | measured: `ls /home/example/.local/ollama/lib/ollama/rocm_v7_2/` (2026-10-25) |
| llama.cpp **Vulkan** as the alternative | Real on RADV with no kernel-adjacent install, and `llama-server` can serve embedding models — but the KB has **no OpenAI-compatible embeddings adapter**, so it would cost a new adapter plus a GGUF artifact pipeline. Not chosen while ROCm is officially supported. | llama.cpp/ollama docs; the KB's own `embedding.clj` SPI (in-process ONNX + Ollama HTTP only) |
| Ollama's own Vulkan backend | This build has `OLLAMA_VULKAN=true` and **dropped the integrated GPU's Vulkan device** while serving the discrete card through ROCm — so Vulkan is a fallback here, not the active path | measured: ollama 0.40.11 discovery log, 2026-10-25 |

**Model facts** (the row's criteria: multilingual, 8192 context, pinned):

| Model | dim | context | multilingual | source |
|---|---|---|---|---|
| **bge-m3** (chosen) | **1024** | **8192** | **100+ languages** (dense + sparse + ColBERT) | `huggingface.co/BAAI/bge-m3` model card |
| nomic-embed-text (v1.5) | 768 | 8192 | **English-optimised** | `docs.nomic.ai` / `ollama.com/library/nomic-embed-text` |
| nomic-embed-text-v2-moe | 768 | — | ~100 languages (305M params) | `ollama.com/library/nomic-embed-text-v2-moe` |

`bge-m3` wins on the stated criteria. `nomic-embed-text-v2-moe` is the only multilingual
alternative worth naming; v1.5 is out on the language axis.

## 3. What was installed (user-level, no sudo)

Both official tarballs, extracted into **an absolute operator path**, not `~`:

```sh
mkdir -p /home/example/.local/ollama
curl -fL -o ollama-linux-amd64.tar.zst      https://ollama.com/download/ollama-linux-amd64.tar.zst
curl -fL -o ollama-linux-amd64-rocm.tar.zst https://ollama.com/download/ollama-linux-amd64-rocm.tar.zst
tar --zstd -xf ollama-linux-amd64.tar.zst      -C /home/example/.local/ollama
tar --zstd -xf ollama-linux-amd64-rocm.tar.zst -C /home/example/.local/ollama
```

**Why absolute paths:** a rig seat's `$HOME` is redirected (`~/.openrig/state/omp/<session>`), so
`~/.local/ollama` in a seat is a *different* directory from the operator's. A backend the pipeline
depends on must not live in a seat's redirectable home — the same trap the repo recorded for
launchers (`scripts/clojure-path.sh`).

Sizes and versions, measured: main package **1,508,659,610 B**, ROCm package **1,052,144,765 B**,
installed tree **4.9 GB**, ollama **0.40.11**, model **1,157,672,605 B** (566.7M params), digest
`7907646426070047a77226ac3e684fbbe8410524f7b4a74d02837e43f2146bab`.

Server, as a plain user process (no systemd unit), with a modest footprint for the shared host:

```sh
OLLAMA_MODELS=/home/example/.local/share/ollama-models \
OLLAMA_HOST=127.0.0.1:11434 OLLAMA_MAX_LOADED_MODELS=1 OLLAMA_NUM_PARALLEL=1 \
OLLAMA_KEEP_ALIVE=30m /home/example/.local/ollama/bin/ollama serve
```

## 4. Verification by effect (the row's requirement 4)

**The GPU is selected, in ollama's own words** (discovery log, 2026-10-25):

```
inference compute id=0 library=ROCm compute=gfx1201 name=ROCm0
  description="AMD Radeon RX 9070 XT" libdirs=ollama,rocm_v7_2 type=discrete
  total="15.9 GiB" available="15.8 GiB"
```

| Measurement | Value |
|---|---|
| Embedding call, Italian + English sample | 2 vectors, **dim 1024**, unit norm |
| VRAM, idle → loaded (`card1/device/mem_info_vram_used`) | 2.07 GiB → **3.05 GiB (+988 MiB)** |
| `gpu_busy_percent` during a 64-text batch | **mean 91.2, max 97** (sampled at 20 Hz) |
| **Through the KB surface**, 200 pieces × ~1,150 chars, `kb_embed` | filled 200, covered 200, remaining 0, **truncated 0**, wall 9,470 ms → **21.12 embeddings/s**. The vectors landed under the cache key `bge-m3@unpinned` (§6a) — quote that key with the number, or it will look unreproducible to anyone who reads `kb_stats` and sees the advertised pin instead. |
| **CPU-only baseline**, same model, same path, same 200 pieces (`OLLAMA_LLM_LIBRARY=cpu`) | wall 71,703 ms → **2.79 embeddings/s** |
| **GPU speedup** | **7.57×** |
| Batched `/api/embed`, 64 × ~1,200 chars | 2.393 s → **26.7 embeddings/s** (this is the transport's ceiling, not the KB's path) |

**Projection for the corpus build** (the corpus seat's estimate: ~170k pieces, 1,200-char chunks):
GPU through the adapter as measured here **≈ 2.2 h**; the same on CPU **≈ 17 h**.

**→ SUPERSEDED, in the honest direction: see §9 for the post-fix re-measure.** The adapter now
batches through `/api/embed` (`f6d76ef`), so the "a batched transport is not available today" caveat
above no longer holds: retrieval measured **31.52 emb/s** batched (≈1.5 h at 170k pieces), 28.95 on
the same endpoint one text per request, and 23.34 on the legacy endpoint — all at the revision in
§9, with the cache keyed by the PIN. The absolute rates differ from this table's because the model
and load state were not identical between the two runs; the RATIOS are the comparable part, and
§9's figure is the one to re-plan on.

**Quality, not only speed:** `:vectors-truncated 0` on a shape that the old bundled model
truncated at **7.6%** (395/5,229 per the user-cosmos ledger), and the model is multilingual for
the Italian share that ledger flags as a silent quality loss.

## 5. Configuration the pipeline uses

The bundled in-process model is the DEFAULT **by design** (`ort/default-registry`: "when the
bundled backend is available it is the DEFAULT and Ollama stays served as a fallback"), so
selecting the GPU model is an explicit opt-out of the bundled one, then a pin:

```sh
KB_EMBED_ONNX=0                 # documented opt-out; without it the bundled bge-small is the default
KB_OLLAMA_URL=http://127.0.0.1:11434
KB_EMBED_MODEL=bge-m3
KB_EMBED_DIM=1024
KB_EMBED_DIGEST=7907646426070047a77226ac3e684fbbe8410524f7b4a74d02837e43f2146bab
```

**`KB_EMBED_MODEL` is NOT optional once the ONNX default is opted out.** `nc/default-model` still
answers `nomic-embed-text`, which is not installed here, so a caller that sets `KB_EMBED_ONNX=0` and
nothing else reaches Ollama with a model name that does not exist and gets
`HTTP 404 {"error":"model \"nomic-embed-text\" not found, try pulling it first"}` — measured, and
visible six times in the ollama log on 2026-10-25 (18:09:45–18:10:01) from a caller that had not set
it. The failure is a 404 per text (three retries each), not a silent fallback, which is the good
half; the bad half is that it looks like a broken backend rather than a missing variable.

**What the caller SEES, measured** (reproduced on a scratch cosmos, 2026-10-25): every semantic
call still answers, and answers LOUDLY —
`kb_search {mode: semantic}` → `{:degraded true, :cause "ollama embeddings call failed", :hits […]}`
with the LEXICAL hits beside the cause, plus a stderr line. So a caller in this state is not
silently wrong; it is running lexical while believing it is semantic, and the flag is in the
response. Two semantic calls produced the six 404s seen in the log (one query embed × three
retries each) — so a wrong model name costs **three round trips per query before anything is
reported**: a latency cost on the caller's path, not only noise in a server log.

With these, `kb_stats` advertises exactly one model —
`bge-m3@f0761313d1271068b0ca8b61301459767aee0e95e2f21d3c1dd9789ef079336b`, `runtime :ollama`,
`dim 1024` — and that is the registry default, so `kb_embed` fills with it.

**This does not disturb the bundled default for anyone else:** runtime *and* weights ride the pin
(`embedding.clj`: cross-runtime vectors measured 0.85–0.91 cosine and are never assumed equal), so
an Ollama fill can never be mistaken for an in-process one, and the repo's shipped default
(bge-small, CPU, no service) stays exactly as decided on 2026-10-07.

**Cost of the switch, stated:** 1024 dims is 2.67× the bytes of 384 (≈1.4 GB of raw fp64 at 170k
pieces instead of ≈0.5 GB), plus a larger ANN and a slower first build — the corpus seat's
numbers, and the price of the multilingual + no-truncation gain.

## 6. Three defects found while verifying — each now fixed, with its revision

The row scoped my changes to configuring the backend/registry, so these were reported with their
mechanism rather than patched; all three have since been fixed by their file owners, each named at
its entry:

**(a) The vector cache key cannot equal the advertised pin for a non-ONNX default.**
`mcp.clj` derives the state's model as `(embedding/normalize-id (or (:id bundle) (nc/default-model)))`,
and `bundle` carries `:id` only when the capability's runtime is `:onnxruntime`. With an Ollama
default the cache is therefore keyed **`bge-m3@unpinned`** while the registry advertises
**`bge-m3@f0761313…`**. Measured: `noema model (cache key): bge-m3@unpinned` / `registry default
(pin): `bge-m3@f0761313…`.

**Consequence, measured — worse in cost than "the request fails".** A/B on the same three-piece
scratch cosmos, both sides from a clean `git archive` (`78a80b9` before the fix, `cbb6e3a` after):

| step | `78a80b9` (defect present) | `cbb6e3a` (fix) |
|---|---|---|
| registry advertises | `bge-m3@f0761313…` | `bge-m3@f0761313…` |
| session model = cache key written | **`bge-m3@unpinned`** | **`bge-m3@f0761313…`** |
| fill | 3 vectors under the unpinned key | 3 vectors under the pin |
| semantic ask **naming the pin** | `:degraded false`, **3 hits — and afterwards the cache holds `[bge-m3@unpinned (3), bge-m3@f0761313… (3)]`: the ask RE-EMBEDDED all three documents under a second key** | `:degraded false`, 3 hits, `filled 0`, cache keys unchanged |

A pinned caller therefore does not miss and refuse: it misses, **re-embeds the whole corpus under a
second key**, and then answers. At ~170k pieces that is the entire corpus embedded twice (≈1.4 GB of
duplicate vectors) for one differently-spelled request. Internal coverage still counts correctly,
because `kb_stats` reads the key the fill wrote.

**Status: FIXED at `cbb6e3a`** — "mcp: the session model is the registry default, for ANY runtime";
the derivation now uses `embedding/default-id` instead of `(:id bundle)` (which is set only for
`:onnxruntime`). Row `qitem-20261025171030`; this A/B is its acceptance evidence. Both columns are
**clean-archive measurements at named revisions**, which matters: an earlier version of this table
compared HEAD against a teammate's *working tree*, and the same probe read "fixed" or "broken"
depending on which tree it read — a measurement that cannot be quoted as a revision's behaviour.

**A scratch cosmos does NOT isolate the backend log — how six 404s became a four-seat puzzle.**
Every caller on this host shares one ollama server, so a deliberate probe of the missing-model shape
lands in the same log as a genuinely misconfigured caller: the window tells you WHEN, never WHO.
Attribute from a caller's own response (the `:degraded` flag, the cache key it wrote) or from
another seat's host-side observation — never from the server log alone.

**RECORDING THE ENDPOINT IS NOT INVALIDATING IT — the caveat that outranks this section.**
`f6d76ef` puts `:endpoint "/api/embed"` in the capability, but the field is referenced **nowhere
outside `noema_client.clj` and its test**, and the pinned-identity canonical string has no endpoint
component — so the endpoint is *recorded*, not part of the key. Measured consequence (integrator,
2026-10-25, two clean archives): **with `KB_EMBED_DIGEST` set** the keys separate (`bge-m3@unpinned`
vs `bge-m3@f0761313…`) and a migration is safe, leaving the old vectors orphaned; **WITHOUT a digest,
both endpoints produce the SAME key** (`bge-m3@unpinned`) at both revisions, so a tier warmed by the
legacy endpoint keeps its norm-24.6 vectors and new unit-norm ones join them under one key. That is
the digest-less default route, and it is why the digest in §5 is REQUIRED rather than recommended:
it is the only thing that separates two computations under one runtime name.

**(b) The adapter uses the legacy `/api/embeddings` endpoint, one HTTP request per text.**
`noema_client.clj`: `{"model" m, "prompt" text}` → `/api/embeddings`. That is why the KB path
reaches 21.1 embeddings/s where a batched `/api/embed` call does 26.7, and it is also why the two
endpoints are not interchangeable for comparison: for the *same* text and model, `/api/embed`
returned a unit-norm vector while the KB's `/api/embeddings` vector had norm 25.9 and **cosine
0.930** with it — a different computation, not a scale factor. Anyone comparing stored vectors
against a hand-run `curl` must use the endpoint the adapter uses.

**(c) A fill does not report the address it wrote.** `kb_embed`'s response carries `filled`,
`covered`, `remaining`, `skipped`, `skipped-count`, `embeddable` — and nothing naming the model or
cache key the vectors landed under, while `kb_stats` has named the session model and the tier root
since `41737fe`. So the one field an operator needs to confirm that 170k paid-for vectors are
addressable by the pin they intend to query with is the one the write omits; the corpus seat had to
copy the store, boot it and read the session model, and now asserts it before every fill. **FIXED at `be2d07f`** (cli-extraction): the write now reports `:vectors-model` — the key the
vectors ACTUALLY landed under, not the advertised default, which is the distinction that made
`@unpinned` invisible — plus `:vectors-tier-root` (`:memory` when the tier has no root). Both come
from ONE helper (`session-vector-identity`) that `kb_stats` was refactored onto in the same commit,
so the write and the read cannot drift into two spellings of one fact; the six existing keys keep
their names. The field is `:vectors-model` rather than a bare `:model` deliberately: `kb_stats`
already named it that, and one fact spelled once is worth more than the shorter key. Filed as
`qitem-20261025171753`; RED was three nils (session model, advertised pin, tier root), GREEN is
mcp-test 162/842/0 and the full suite 919/4,922/0 measured in a worktree, since the main tree
carried another seat's in-flight edit.

## 7. Local LLM second (not installed; the path and the budget)

VRAM measured: **15.9 GiB** total, ~3.0 GiB currently used by desktop + the embedding model, so
~12 GiB is free. A 7–8B model at q4_K_M (≈4.5–5.5 GB) plus a modest context fits **alongside**
bge-m3; a 14B q4 (≈8–9 GB) also fits if the embedding model is unloaded between phases
(`OLLAMA_MAX_LOADED_MODELS=1` already evicts). No new install is needed for that step: it is
`ollama pull <model>` on the same ROCm route, and the token-saving use (summarise/extract before
sending to a paid model) is a caller-side change in the pipeline, not a transport one.

**Not done here on purpose:** the row says embeddings first; and RAM is shared with the corpus
build (12.9 GiB available while it runs), which is the resource a local LLM competes for.

## 8. Limits of this note / not measured

- The corpus build itself was not run with the new model: the corpus seat owns
  `target/user-cosmos` and confirmed its store holds **zero vectors** at this phase, so switching
  costs nothing. All my measurements used a scratch cosmos I started (`/tmp/gpu-*`).
- No ANN build was measured on the GPU route (the cold-build cost belongs to the first semantic
  query after a fill, and the corpus seat owns that phase).
- The two defects in §6 were findings when this note was written; both have since moved — (b) is
  fixed at `f6d76ef` (batched `/api/embed`, `:endpoint` in the capability) and (a) is fixed at
  `cbb6e3a` (session model = registry default, any runtime). Nothing in §6's mechanism is
  retracted.
- The install is a user process, not a systemd unit (deliberate: no sudo, and the row prefers
  it). It does not survive a reboot; a unit is the maintainer's call.

## 9. Addendum — `/api/embed` batching landed, and the re-measure (2026-10-25, workstreams-retrieval)

*Appended by `example/retrieval` at the row's request (`qitem-20261025171030`), in the form
the finder authorized: a dated, attributed section at the end. **Nothing above this heading was
edited by THIS seat** — §4's numbers, §5's config, §6's two defects and §8's limits were written
by the finder and keep their dates and measurements. **A later status correction by the finder
does touch two of them, deliberately and without changing a figure:** `39a841c` added the forward
pointer from §4 and updated §8's defect status (§6's batching defect is fixed at `f6d76ef`); no
measurement or date above was changed. The commit history is the authority on that sentence.*

- **REVISION:** `f6d76ef` — the adapter now batches through `/api/embed`
  (`{"model" m, "input" [texts]}`), 64 texts per request; the legacy
  `/api/embeddings` single-prompt path is gone. Recovery is preserved, not widened: per-text cap at
  `*max-input-chars*`, a context-length-failing chunk is bisected to a singleton, and that
  singleton falls back to the halving ladder. The `OllamaBackend` capability now carries
  `:endpoint "/api/embed"`, so §6's first defect (the two endpoints disagree) is recorded beside
  the pin instead of being re-discovered.
- **RECORDING IS NOT INVALIDATING (install's half, verified at source).** Nothing reads
  `:endpoint` outside `noema_client.clj` and its test, and the pinned-identity canonical string
  has no endpoint component — so the endpoint cannot move a cache key. What actually separates the
  two computations is the **DIGEST**: with `KB_EMBED_DIGEST` set the keys separate
  (`@unpinned` vs the pin) and a migration orphans the old vectors instead of mixing them;
  **without** a digest BOTH endpoints are `<name>@unpinned`, so a tier warmed by the legacy path
  keeps its norm-24.6 vectors and new unit-norm ones join them under ONE key. That is the
  digest-less route, i.e. the common one. The fix, if anyone takes it, is to include the endpoint
  in the cache key exactly as the digest does — not to trust this bullet.
- **TRANSPORT MEASURED, all on the same live `bge-m3` (dim 1024), same 200 texts of ~1,150 chars,
  one warm-up call before timing:**

| transport | wall (200 texts) | rate |
|---|---|---|
| batched `/api/embed`, 64/request | 6,344.5 ms | **31.52 emb/s** |
| `/api/embed`, one text per request | 6,908.6 ms | 28.95 emb/s |
| legacy `/api/embeddings`, one text per request | 8,568.9 ms | 23.34 emb/s (norm 24.60) |

  So the batch's own gain over its endpoint at one text a call is ~9% here, while the endpoint
  change carries the larger share; the legacy path is ~26% slower than the batched one. These
  differ from the finder's 21.12 / 26.7 on the same host because the model and the load state were
  not identical — the ratio is the comparable part, and the absolute rate is this revision's.
- **CACHE KEY:** with `KB_EMBED_DIGEST=7907646426070047a77226ac3e684fbbe8410524f7b4a74d02837e43f2146bab`
  a fill under these options keys under
  `bge-m3@f0761313d1271068b0ca8b61301459767aee0e95e2f21d3c1dd9789ef079336b`
  (`ollama-pinned-id` = `<name>@sha256(name|runtime=ollama|weights=<manifest digest>)`). The
  finder's 21.1/s number was taken through the KB path with vectors under the **unpinned** key;
  this one is the post-fix shape and is the number the corpus fill plan should be re-planned on.
- **NOT MEASURED HERE:** a corpus embed pass or an ANN build on the GPU route (§8's limits stand),
  and no store was written — the numbers above are the transport only, with no cache involved.
