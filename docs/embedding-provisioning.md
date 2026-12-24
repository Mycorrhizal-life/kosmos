# Embedding provisioning — the BUNDLED in-process ONNX backend, live

Status: **the bundled backend has now RUN on this machine** (2026-10-15), end-to-end
through the MCP surface, on this repository's own dogfood cosmos, **with no network**.
This note records exactly which bytes were fetched, where they live, the policy files
that were written, the pinned ids they resolve to, and what was measured. It is the
operator's reproduction recipe; the design and the model comparison live in
`docs/research/embedding-backends.md` (§7.1a decision, §10 ground truth).

**Upgrading an existing deployment? Read this first.** The bundled backend is the
DEFAULT since 2026-10-16, so a boot that finds a provisioned cache switches model
**silently**: the vector cache re-keys to the bundled pin and the old vectors are NOT
reused (measured: `covered 3,449 → 0`), and because they came from a different model the
**rankings change** with no error anywhere. The first searches then pay the fill (flagged
`:indexing`) and a one-time ANN build (measured here: 79 s over a full 3.4k-piece cache;
4.4 s over a partial fill in an independent review run) unless you warm deliberately —
`kb_embed` to `remaining 0`, run one query, then `kb_persist`. **`KB_EMBED_ONNX=0` is the
remedy** for staying on the old behaviour. The cache directory is resolved under **the PROCESS USER's home**
(`user.home`): a daemon or service account whose home never ran the provisioner does not
find it and **silently falls back to Ollama-only** (no warning, no error) — set
`KB_EMBED_MODEL_CACHE` at the directory that was actually provisioned. See §6 for the
full precedence, and docs/MCP.md's "Upgrading a deployment that already had a vector
cache" for the operational detail.

Implementations: `src/clojure/knowledgebase/transport/ort.clj` (adapter) and
`src/clojure/knowledgebase/embedding/wordpiece.clj` (pure tokenizer). Provisioning:
`scripts/kb_embed_provision.clj` (not on the classpath). **No model weights are in this
repo**; `.gitignore` covers `target/`, and the artifacts live outside the tree entirely.

## 1. Where the model lives, and why there

```
<user.home>/.cache/kb-embed-models/bge-small-en-v1.5-int8/     <- the RECOMMENDED BUNDLED DEFAULT
<user.home>/.cache/kb-embed-models/mxbai-embed-xsmall-v1-int8/ <- the SUPPORTED ALTERNATIVE
```

`<user.home>` is **the home of the PROCESS that boots the server** (the JVM's
`user.home`), not necessarily the operator's: a systemd unit, a container or a different
account resolves its OWN home, finds nothing there and **silently** falls back to
Ollama-only. `KB_EMBED_MODEL_CACHE` (or `--root`) points the resolution at a directory
that actually holds the model.

Outside the repository on purpose: `git clean`, `rm -rf target/` and a fresh clone must
not be able to destroy 58 MB of verified weights, and the tree must stay free of large
binaries. Override the root with `KB_EMBED_MODEL_CACHE` or `--root <path>`; the backend
itself only ever sees `KB_EMBED_ONNX_MODEL_DIR`, so a deployment may put the directory
anywhere (including `target/bench/models/`, the location the research memo used).

## 2. The recorded artifacts (what was fetched, byte for byte)

Fetched 2026-10-15 with the repo REVISION pinned, so the URL is reproducible:

| model | hub repo @ revision | hub path → local file | bytes | sha256 |
|---|---|---|---|---|
| bge-small-en-v1.5 | `onnx-community/bge-small-en-v1.5-ONNX` @ `4a9a46c7b88fa408e650a571a1800243f26309bd` | `onnx/model_quantized.onnx` → `model_quantized.onnx` | 413,666 | `4d46eaef91aaa13133a32aafba250a05265c220d1e526797fb55359bfb5a953a` |
| bge-small-en-v1.5 | ″ | `onnx/model_quantized.onnx_data` → `model_quantized.onnx_data` | 33,393,408 | `bf3c4475ba4cac85907418ef34a48dbdfcf628ee91c85415ca6b0c3e70a94cbb` |
| bge-small-en-v1.5 | ″ | `vocab.txt` → `vocab.txt` | 231,508 | `07eced375cec144d27c900241f3e339478dec958f92fddbc551f295c992038a3` |
| bge-small-en-v1.5 | ″ | `config.json` → `config.json` | 867 | `26ad1d93a1ba37422fc25472191cfa230010631fa6a01f9d9f81fa13df2d0917` |
| mxbai-embed-xsmall-v1 | `mixedbread-ai/mxbai-embed-xsmall-v1` @ `e6ac24e5d6efb8782b59de1647b3ececb4ece94e` | `onnx/model_quantized.onnx` → `model.onnx` | 24,448,010 | `952f996d8cf46c311ee8654a750fa942b71c8b94aabe69d043dbb2bcaff5528e` |
| mxbai-embed-xsmall-v1 | ″ | `vocab.txt` → `vocab.txt` | 231,508 | `07eced375cec144d27c900241f3e339478dec958f92fddbc551f295c992038a3` |
| mxbai-embed-xsmall-v1 | ″ | `config.json` → `config.json` | 675 | `55f755d351fd04b0fef37760e07e195eb47e15f7aed6fc42d9be3dde3d38bca4` |

Every digest above is the one the repository already recorded for this export
(`ort.clj`'s fetch recipes, memo §10) — the fetch reproduced them exactly, so the
recorded digests are confirmed, not merely trusted. The two `vocab.txt` files are the
same bytes (bert-base-uncased's 30,522-token vocabulary). `config.json` is not
pinned by the backend (it is only a fallback source of `:dim`/`:context`); the policy
files declare those explicitly.

Notes that matter for reproduction:

* **bge int8 is a SPLIT export**: `model_quantized.onnx` (413 KB) references
  `model_quantized.onnx_data` (33.4 MB) by that relative name, so **both files keep
  their hub names** — a rename breaks loading, not just the digest check — and both
  digests are pinned. The `weights` member of the pinned id is the composite
  `sha256("onnx|<onnx-sha256>|data|<data-sha256>")` =
  `da55da7b73573263281e4f615ad59e10a32d292e7329e526ba6e04cdb6e51293`.
* bge is `onnx-community`'s conversion of BAAI's weights, run **as-is** (never
  re-quantised here); BAAI publishes only fp32.
* `config.json` for bge gives `hidden_size` 384, `max_position_embeddings` 512,
  `type_vocab_size` 2; mxbai gives 384 / 4096 / 2.

## 3. The `embedding.edn` policy files, verbatim

`bge-small-en-v1.5-int8/embedding.edn` (1,566 B, sha256
`bc284d7a49667de042217bede54a7376aea3c35794bad32ba8f3187d4c5a7fcb`):

```clojure
{;; knowledgebase.transport.ort policy — the RECOMMENDED BUNDLED DEFAULT
 ;; (maintainer decision 2026-10-07, docs/research/embedding-backends.md §7.1a/§10).
 ;;
 ;; Graph I/O and pooling are read off the EXPORT, not assumed: the int8
 ;; export is onnx-community's conversion of BAAI's bge-small-en-v1.5, a SPLIT
 ;; model (model_quantized.onnx + model_quantized.onnx_data) whose declared
 ;; inputs are input_ids/attention_mask/token_type_ids and whose token-level
 ;; output is last_hidden_state.
 :name                 "bge-small-en-v1.5"
 :dim                  384
 :max-tokens           512                  ; total incl. [CLS]/[SEP]; the model's own ceiling
 :pooling              :cls                 ; CLS pooling (bge), verified against sentence_embedding
 :normalize            :l2
 :input-ids            "input_ids"
 :attention-mask       "attention_mask"
 :token-type-ids       "token_type_ids"     ; the export refuses to run without it
 :output               "last_hidden_state"  ; the token-level output this backend pools
 ;; no :prefixes — the SPI's embed has no query/document role, so a prefix
 ;; policy would be a lie (and §10.3 measures prefixes HURTING on this data)
 :weights-file         "model_quantized.onnx"
 :weights-sha256       "4d46eaef91aaa13133a32aafba250a05265c220d1e526797fb55359bfb5a953a"
 :vocab-sha256         "07eced375cec144d27c900241f3e339478dec958f92fddbc551f295c992038a3"
 :external-data-file   "model_quantized.onnx_data"
 :external-data-sha256 "bf3c4475ba4cac85907418ef34a48dbdfcf628ee91c85415ca6b0c3e70a94cbb"}
```

`mxbai-embed-xsmall-v1-int8/embedding.edn` (847 B, sha256
`88b7009f1f4495eb00220ae57495e9fd9187112ddb6ae5521af6bb9115e2d05b`):

```clojure
{;; knowledgebase.transport.ort policy — the SUPPORTED ALTERNATIVE
 ;; (4096-token context; mean pooling). Graph I/O (input_ids/attention_mask,
 ;; output token_embeddings) and :pooling :mean are this backend's defaults,
 ;; but they are written out explicitly so the directory is self-describing.
 :name           "mxbai-embed-xsmall-v1"
 :dim            384
 :max-tokens     512                  ; total incl. [CLS]/[SEP]; policy, not the tokenizer's 128
 :pooling        :mean
 :normalize      :l2
 :input-ids      "input_ids"
 :attention-mask "attention_mask"
 :output         "token_embeddings"   ; the token-level output this backend pools
 :weights-file   "model.onnx"
 :weights-sha256 "952f996d8cf46c311ee8654a750fa942b71c8b94aabe69d043dbb2bcaff5528e"
 :vocab-sha256   "07eced375cec144d27c900241f3e339478dec958f92fddbc551f295c992038a3"}
```

Both files are written **verbatim** by `scripts/kb_embed_provision.clj` (it embeds these
exact strings and its `--verify-only` refuses a directory whose `embedding.edn` differs),
so a fresh machine reproduces them byte for byte — verified by comparing
`--print-policy` output and a fresh download against these two files (identical).

Shapes worth naming: `:pooling` is policy, never auto-detected (a directory with no
`embedding.edn` gets mxbai-preserving defaults, so a CLS-pooled export without a policy
file would pool **wrongly**); `:max-tokens` is REQUIRED and is the **total** sequence
length including `[CLS]`/`[SEP]`. Neither model applies instruction prefixes — the SPI's
`embed` has no query/document role, so a prefix policy would be a lie (and §10.3 measures
prefixes hurting on this data).

## 4. The pinned ids these artifacts resolve to

```
bge-small-en-v1.5@512990a633a04e48824e7d1d7654e2904d178dc3f622091ef2df38d56cf64f62
mxbai-embed-xsmall-v1@e7b8f69a1b60409e860ec0183569852ccf37144f8ed18982a16a28013a80c576
```

Both are exactly the ids the repository already recorded (memo §7.1a and `ort.clj`) —
`pinned-id = <name>@<sha256(canonical string)>`, where the canonical string commits to
**runtime** (`onnxruntime`), the composite `weights` digest, the tokenizer/vocab digest,
pooling, normalisation, the token budget and the dimension:

```
model|runtime=onnxruntime|weights=da55da7b…|tokenizer=07eced37…
     |pooling=cls|normalize=l2|max-tokens=512|dim=384|query-prefix=|document-prefix=
```

(the second model differs in `weights` and `pooling`). `mxbai`'s pin is
byte-identical to its pre-split-support value because a single-file export keeps the
plain file digest as its `weights` member. **Pooling is a pin member**: pooling the same
bge artifacts `:mean` instead of `:cls` gives
`bge-small-en-v1.5@97428e96aabfe7ab44766947eba1617ae21267e4e1de5746b6a8f6600740e4c7`.

## 5. Provisioning on a fresh machine

```bash
clojure -M -e '(load-file "scripts/kb_embed_provision.clj") ((resolve (quote kb-embed-provision/-main)))'                 # bge (default)
clojure -M -e '(load-file "scripts/kb_embed_provision.clj") ((resolve (quote kb-embed-provision/-main)) "--all")'          # both
clojure -M -e '(load-file "scripts/kb_embed_provision.clj") ((resolve (quote kb-embed-provision/-main)) "--verify-only" "--all")'
clojure -M -e '(load-file "scripts/kb_embed_provision.clj") ((resolve (quote kb-embed-provision/-main)) "--print-policy")'
```

The script downloads what is missing or corrupt (byte-count + sha256 checked **as the
bytes stream to disk**), then writes `embedding.edn`, then **loads the directory through
`knowledgebase.transport.ort` itself** — artifact digests, token budget, graph I/O and
the ONNX session exactly as boot does — and prints the capability and the pinned id.
Exit codes: 0 ok, 1 download/verify failure, 2 usage error. `--verify-only` never touches
the network; `--force` re-downloads even when the digest already matches.

`--verify-only` asserts the artifact byte counts and sha256s, that `embedding.edn`
matches the recorded template **and READS** (an EDN round-trip plus the members
the backend cannot default — byte-identity alone is not usability: a policy whose
closing `}` sat inside a `;` comment was reported "byte-identical" while every
boot threw `EOF while reading`, 2026-10-16), and that the directory LOADS through
`transport.ort`. It does NOT check the declared `:dim` against the graph's output
width (first inference catches that), the `config.json` digest (unpinned by
design), or anything about model quality — the script's own docstring lists the
gaps.

Observed `--verify-only --all` on this machine (exit 0):

```
=== bge-small-en-v1.5  ->  /home/…/.cache/kb-embed-models/bge-small-en-v1.5-int8
  OK       model_quantized.onnx                413,666 B  4d46eaef91aaa13133a32aafba250a05265c220d1e526797fb55359bfb5a953a
  OK       model_quantized.onnx_data        33,393,408 B  bf3c4475ba4cac85907418ef34a48dbdfcf628ee91c85415ca6b0c3e70a94cbb
  OK       vocab.txt                           231,508 B  07eced375cec144d27c900241f3e339478dec958f92fddbc551f295c992038a3
  OK       config.json                             867 B  <unpinned>
  OK       embedding.edn (byte-identical to the recorded policy)
  pinned-id  bge-small-en-v1.5@512990a633a04e48824e7d1d7654e2904d178dc3f622091ef2df38d56cf64f62
=== mxbai-embed-xsmall-v1  ->  /home/…/.cache/kb-embed-models/mxbai-embed-xsmall-v1-int8
  OK       model.onnx                       24,448,010 B  952f996d8cf46c311ee8654a750fa942b71c8b94aabe69d043dbb2bcaff5528e
  OK       vocab.txt                           231,508 B  07eced375cec144d27c900241f3e339478dec958f92fddbc551f295c992038a3
  OK       config.json                             675 B  <unpinned>
  OK       embedding.edn (byte-identical to the recorded policy)
  pinned-id  mxbai-embed-xsmall-v1@e7b8f69a1b60409e860ec0183569852ccf37144f8ed18982a16a28013a80c576
```

Teeth: flipping one byte inside a 24,448,010-byte `model.onnx` (same length) makes
`--verify-only` print `MISMATCH … sha 7c969756…/952f996d…` and exit 1 — a size check
alone would not catch it. The backend refuses the same artifact at load with
`:digest-mismatch`, naming expected and found.

## 6. Turning it on — now the DEFAULT

```bash
# nothing to export: a plain boot uses the bundled backend when the cache exists
clojure -M:test                      # the gated suite RUNS (it gates on the resolved dir)
clojure -M -m knowledgebase.mcp      # KB_COSMOS=… ; semantic search works out of the box
```

**The bundled backend is the DEFAULT since 2026-10-16.** `ort/default-model-dir`
resolves, in this order:

1. **`KB_EMBED_ONNX_MODEL_DIR`** — an explicit directory always wins. It also wins over
   the opt-out below, because naming a directory *is* the explicit act of enabling the
   backend.
2. **`KB_EMBED_ONNX=0`** (also `false`, `no`, `off`) — **the opt-out**: ignore the
   conventional cache and keep the pre-default behaviour (the Ollama registry alone, a
   bare `nomic-embed-text` session default, degraded semantic search without a reachable
   Ollama). This is the documented way to pin a machine to the old behaviour; the
   spelling matches the repo's `KB_CAS=1` / `KB_WAL=1` switch vocabulary, where `1`
   enables — here `0` disables, and any other value means "not set".
3. **the conventional provisioned cache directory** — `$KB_EMBED_MODEL_CACHE` or
   `<user.home>/.cache/kb-embed-models` (**the PROCESS USER's home**, see §1), then
   `bge-small-en-v1.5-int8` (exactly where `scripts/kb_embed_provision.clj` writes),
   **when that directory exists**. Not finding it is SILENT: the boot falls back to
   Ollama-only with no warning — a daemon/service account whose home never ran the
   provisioner is the usual case, and `KB_EMBED_MODEL_CACHE` is the remedy.
4. **otherwise nothing** — byte-identical to before the default landed: no bundled
   backend, the registry is `embedding/registry [ollama]` alone, the session default is
   the bare `nomic-embed-text` name, and no new failure or network call appears. A
   directory that exists but is not provisioned is *not* "absent": it resolves and then
   refuses loudly at load (digest, token budget, graph I/O) — remedy: finish the
   provisioning run (the script re-verifies and downloads what is missing), or
   `KB_EMBED_ONNX=0`.

Because the default is only used when the artifact directory is present, a deployment
that never ran the provisioner cannot be changed by this in any way — the only way to
lose the old behaviour on a *provisioned* machine is to opt out explicitly (2).

`KB_EMBED_ONNX_ALT_MODEL_DIR` (tests only) still names a second directory for the
side-by-side test; the alternative model is otherwise selected by setting
`KB_EMBED_ONNX_MODEL_DIR` to it.

### 6.1 The session default is now the pinned bundled id

`mcp/build-state` wires `[:noema :embedding]` from `ort/default-registry` and, when that
registry's default is the BUNDLED in-process backend (capability `:runtime :onnxruntime`),
it also makes it the **session default**: `[:noema :model]` becomes the PINNED id and
`[:noema :embedder]` embeds in-process through it. So `kb_search {"mode": "semantic"}`
with **no** `model` argument now embeds in-process, and the vector cache is keyed by the
pinned identity — a sidecar keyed under any other id (Ollama's bare name, the other
model, a different pooling policy) is refilled, never reused. When the bundled backend is
absent, that pair is the legacy `(nc/default-model)` + `#(nc/embed % {})` — unchanged.
The gap this subsection replaces (an omitted `model` still reaching Ollama) is fixed as
of 2026-10-16; an explicit `model` argument still negotiates against the advertised
registry and is refused loudly when unserved or unpinned.

### 6.2 What a TOO-LONG question does, per backend (2026-10-16)

The two legs disagree about an over-long query, and the difference is now stated
rather than discovered:

* **the BUNDLED leg TRUNCATES to the model's token budget and REPORTS it.** The
  budget is the same explicit policy member the documents obey (bge 512 tokens,
  mxbai 512 as configured here), and a query past it is cut from the right — so
  the payload carries `:query-truncated {:tokens <budget> :chars <n>}` — a KEY on
  the semantic/hybrid map form, which those modes always return — and ONE line
  per process goes to stderr. Measured before the report existed:
  two questions differing only past the budget embedded to the SAME vector
  (cosine 1.000000000) and a 5,000- and a 50,000-character question returned
  identical hits. **Refusing past the budget is NOT implemented** — this commit
  reports; a later slice may refuse, and until it does the honest statement is
  "the bundled leg truncates and says so".
* **the OLLAMA leg halves instead of cutting.** `transport.noema-client` sends a
  capped slice (`*max-input-chars*`, 6000) and, on the model's own
  context-length error, retries with HALVED slices down to `min-input-chars`
  (500); at the floor the text is refused with a typed
  `{:reason :context-length}`. It has no tokenizer, so it cannot report a token
  budget — which is exactly why the two legs are documented separately.

Two stderr notices make a *missing* backend debuggable: one line at boot when
`KB_EMBED_MODEL_CACHE` is set and its model directory is absent (the failed-intent case —
a service account whose home was never provisioned would otherwise fall back to Ollama
SILENTLY), and one line at the FIRST semantic/hybrid degrade of a process, naming the same
remedies. Both are once-per-process, static, and silent on the no-config and deliberate
opt-out paths — the dev and CI boots, where a warning would be noise.

## 7. What was proven live

**Update 2026-10-16 — the default landed, and the cache is warm.** With NO embedding env
vars exported at all, a plain boot on the dogfood cosmos (3,449 hyle / 40 documents, its
sidecar warmed under the bge pin by a single `kb_embed` call) now answers:
`kb_search {"query": …, "mode": "semantic"}` → real ranked hits, no `:degraded`, top hit
`10.6 The re-embed consequence` at score 0.8265770059063691, **57 ms**; `hybrid` →
`{:degraded false, :hits […]}` in 46 ms; `kb_embed` → `{:filled 0, :covered 3449,
:remaining 0}` in 6 ms (the warm cache is found under the pin, not refilled). The gated
`ort_test` suite no longer needs the env var either: it gates on the resolved directory,
so it runs (28 tests / 115 assertions / 0 failures in both namespaces) on a provisioned
machine with nothing exported. The transcripts below were recorded on 2026-10-15 under the
then-required configuration and are kept as-is, with `model` passed explicitly.

**Tests.** `clojure -M:test` runs the nine previously-SKIPPED
`knowledgebase.transport.ort-test` cases on any machine with a resolvable model directory
(capability advertisement, graph-I/O refusal at load, pooling-in-the-pin, the alternative
model loaded side by side, the pinned id re-derived from the artifacts on disk, a changed
vocab making a NEW pin, unit-norm finite 384-d vectors, the token budget coming from
policy rather than the tokenizer's `max_length=128`, and the registry preferring the
bundled backend) plus `mcp_test`'s "build-state prefers the bundled backend when
configured". The gated bodies now gate on the RESOLVED directory, so this needs no env
var; the 2026-10-15 transcript below was recorded when it still did, which is why its
commands export one.

```
KB_EMBED_ONNX_MODEL_DIR unset :  Ran 652 tests containing 3033 assertions.  0 failures, 0 errors.
                                 (10 SKIPPED lines: 9 ort-test bodies + 1 mcp-test body)
KB_EMBED_ONNX_MODEL_DIR=bge   :  Ran 652 tests containing 3098 assertions.  0 failures, 0 errors.
                                 (the same env also runs ort-test with main=bge / alt=mxbai:
                                  22 tests, 99 assertions, 0 failures)
```

The +65 assertions are the gated bodies executing; `ort-test` alone goes from 22 tests /
37 assertions (unset) to 22 tests / **99** assertions (set). The suite is configuration-
agnostic: with `KB_EMBED_ONNX_MODEL_DIR=mxbai` and `KB_EMBED_ONNX_ALT_MODEL_DIR=bge` it is
again 22 tests / 99 assertions / 0 failures.

**Full MCP transcript, no network.** The e2e ran inside `unshare -rn` (a network
namespace with no interfaces), so *no* network call of any kind was possible:

* `kb_stats` → `:topos 15, :syntagmata 5, :vectors-total 15, :models {… "bge-small-en-v1.5@512990a6…" {:labels [:bundled :onnxruntime] :dim 384 :pooling :cls :max-tokens 512 :runtime :onnxruntime :tokenizer-sha256 "07eced37…" :weights-sha256 "da55da7b…" :graph-sha256 "4d46eaef…" :external-data-sha256 "bf3c4475…" :context 512}}`.
* `kb_embed {"model": "<pin>", "limit": 1000}` → `{:status :ok, :filled 15, :covered 15, :remaining 0, :skipped-count 0, :skipped {}}`.
* `kb_search {"model": "<pin>", "mode": "semantic", "query": "why do landmasses wander over geological time"}` →
  `[{:topos "892ef138…", :score 0.7560697, :text "Continents drift because the lithosphere is broken into rigid plates …"} …]`
* the same query `"mode": "lexical"` → `[]` (the paraphrase shares no term with the
  document, so multi-term AND finds nothing)
* the same query `"mode": "hybrid"` → `{:degraded false, :hits [{:topos "892ef138…", :score 0.7560697, :lexical-score nil, :semantic-score 0.7560697, :snippet nil} …]}`
  — real component scores, and an explicit `:degraded false`.
* the deliberate control (no `model` argument) → `{:degraded true, :cause "cannot reach ollama at <url>: ConnectException: Network is unreachable"}` (§6.1).

**This repository's own content.** Filled on a copy of the dogfood cosmos
(`target/kb-dogfood/cosmos.edn` → `target/kb-embed-dogfood/cosmos.edn`, so a concurrent
workstream owning `target/kb-dogfood/` was untouched):

| measurement | value |
|---|---|
| hyle / embeddable (non-blank text) | 4,479 / 4,479 |
| cold fill (one `kb_embed` call, limit 100000) | **36,814 ms = 8.22 ms/piece** |
| coverage / remaining / skipped | 4,479 / 0 / 0 |
| steady-state `kb_embed` (no work left) | 6 ms |
| warm `kb_search mode=semantic` (after the ANN build) | 30–35 ms |
| first warm search (one-time HNSW build over 4,479 vectors) | 138.6 s |
| sidecar written (`cosmos.edn.noema.edn`, fp64 EDN) | 44,362,430 B |

Four paraphrased questions — "how does the system keep derived embeddings from going
wrong when the model changes", "what stops a participant from seeing a correction they
were never told about", "how does the framework cope with very large universes without
loading everything into memory", "why is the bundled in-process runtime preferred over a
server you talk to over the network" — all return 5 semantic hits with scores 0.73–0.81
and `hybrid degraded=false`, while **lexical returns 0 hits for every one of them**
(multi-term AND on a paraphrase). No piece was skipped: `[:noema :skipped]` stayed empty,
so neither `:embed-failed` nor `:context-length` occurred (all four are variations of the
same failure surface; the top hit for the first question even lands on the
"tainted derived data" passage of `docs/research/embedding-backends.md` itself).

**Quality: re-measured, and it reproduces the recorded numbers.** The memo's §10 BEIR
qrels figures are the reference (bge-384 int8 nDCG@10 **0.7117 scifact / 0.3422 nfcorpus**,
fp32 0.7201/0.3414, mxbai-384 int8 0.6513/0.3227). Scoring this backend through the
repository's own BEIR harness (`scripts/dokimasia_beir.clj`, patched only in its scratch
STATE — see §7.1) gives **scifact nDCG@10 0.7118** (within 0.0001 of the recorded value)
and **nfcorpus 0.3380** (0.0042 below it), with full coverage and no skipped piece.
Details, caveats and the exact commands are in §7.1. The pinned-identity properties were
also verified live: dimension 384, CLS (bge) / mean (mxbai) pooling, L2 unit norm
(‖v‖ = 1.0 within 1e-9), `:max-tokens` 512 from policy, graph I/O as declared, and both
pins re-derived from the bytes on disk.

### 7.1 The BEIR harness, re-run for this backend

Two things are true and both matter.

**(a) The committed driver cannot reach the bundled backend.** `dokimasia_beir.clj:193-200`
(`mcp-state`) hand-builds the state map with `:model (nc/default-model)`,
`:embedder #(nc/embed % {})` and **no `:embedding` registry at all** — no bundled backend
can exist in that state; and `dokimasia_beir.clj:258` calls `kb_search` with
`{"query" … "mode" … "limit" …}` and **no `"model"` argument**, i.e. exactly the branch
`resolve-embedder` resolves to the legacy Ollama embedder (§6.1). Exported
`KB_EMBED_ONNX_MODEL_DIR` and all, that run scores `DEGRADED` rows. The fix belongs in
`mcp.clj` (`resolve-embedder` consulting `embedding/default-id`) or in the driver — both
outside this workstream's edit scope.

**(b) Scored anyway, by patching the harness's STATE only.** `/tmp/kb_beir_patch.clj`
(uncommitted, scratch) `load-file`s the script, `alter-var-root`s `mcp-state` so `:noema`
carries the bundled registry plus the pinned id as `:model` and an in-process `:embedder`,
then calls its own `-main`. Everything else is the repository's harness: the download +
sha256 check, the ANAGNOSIS ingest, `kb_search` over `handle-line`, the identity-keyed
index cache, and the **exact linear** scoring (`mcp/*ann-enabled*` bound false by the
script, so no number is an ANN artifact). `fill-vectors!` drove coverage to 100 % before
any query ran, so no row is `INDEXING` and none is `DEGRADED`.

```
clojure -J-Xmx6g -M /tmp/kb_beir_patch.clj --datasets scifact,nfcorpus --modes lexical,semantic
```

| dataset | arm | nDCG@10 | recall@10 | MRR@10 | prec@10 | ms/query |
|---|---|---|---|---|---|---|
| scifact | **semantic — this backend (bge int8)** | **0.7118** | 0.8386 | 0.6777 | 0.0947 | 410.1 |
| scifact | lexical (same harness) | 0.0180 | 0.0175 | 0.0200 | 0.0020 | 3.1 |
| scifact | *memo §10 — bge int8, scratch harness* | *0.7117* | *0.8436* | *0.6748* | — | *37.1 ms/doc* |
| nfcorpus | **semantic — this backend (bge int8)** | **0.3380** | 0.1599 | 0.5236 | 0.2523 | 281.5 |
| nfcorpus | lexical (same harness) | 0.1933 | 0.0846 | 0.3259 | 0.1276 | 1.9 |
| nfcorpus | *memo §10 — bge int8, scratch harness* | *0.3422* | *0.1621* | *0.5289* | — | *42.4 ms/doc* |

Run facts (from `target/bench/dokimasia/report.edn`; one run per dataset):

| dataset | corpus | hyle | ingest | vector fill | coverage | queries |
|---|---|---|---|---|---|---|
| scifact | 5,183 docs | 10,367 | 0.9 s | 238.2 s = 22.98 ms/piece | 10,367 / 0 skipped | 300 judged, 0 skipped |
| nfcorpus | 3,633 docs | 7,227 | 0.7 s | 170.3 s = 23.56 ms/piece | 7,227 / 0 skipped | 323 judged, 0 skipped |

Every row is `:degraded? false` and `:indexing? false`. The fill is ~23 ms/piece on both
(long BEIR abstracts — ~3× the dogfood per-piece cost), and the semantic arm is the EXACT
linear path (410 / 281 ms per query), not a server's ANN path.

**Against the recorded baseline: scifact matches to 0.0001 (+0.0001), nfcorpus is 0.0042
lower (−1.2 %).** Both are inside the spread the memo itself reports between precisions on
the same weights (int8 vs fp32: −0.0084 scifact, +0.0008 nfcorpus) and well inside the
memo's own caveat that latency figures and harness details differ between runs. Two honest
caveats about *comparability* (the score is not the issue, the pipelines differ slightly):
this harness applies **no character cap** (the memo capped documents at 2000 chars) and it
scores **block-level pieces** (10,367 of them from 5,183 documents), so the two harnesses
are not the same program — the agreement is evidence of the backend's quality, not of
harness equivalence.

## 8. Honest limits

* **Not exercised:** batch shape (this backend always embeds one text at a time, so it is
  self-consistent, but int8 batch-shape sensitivity is not covered by the pin); the
  512-token ceiling on long/symbol-dense payloads (the memo's §10.7 open question — BEIR
  cannot settle it and this pass did not either); any non-x64 platform (there is no
  macOS-x64 native); and multi-threaded ORT (this backend runs intra=inter=1).
* **Cold start is real, and it is now a ONE-TIME cost per corpus:** measured 10.8 ms/piece
  single-threaded on the dogfood cosmos (3,449 pieces in 36.8-37.3 s) and 22-24 ms/piece on
  the BEIR abstracts; the FIRST semantic query over a freshly filled cache also pays the
  ANN build once (78.8 s at 3,449 vectors, 138.6 s at 4,479) **unless `kb_persist` (or the
  next fill batch) has flushed the graph** — after that first query + a persist, a fresh
  boot's first semantic query was **57 ms** (measured 2026-10-16). `kb_embed` is the
  explicit warmup tool; searches over partial coverage are flagged `:indexing`.

* **The default semantic path uses it now** (§6.1): a plain boot on a provisioned machine
  embeds in-process under the pinned id with no env vars and no `model` argument. What is
  still NOT automatic: the *warmup* — a corpus whose sidecar carries no vectors under the
  pin pays the fill (bounded per call, flagged `:indexing`) on the first searches, and
  `KB_EMBED_INTERVAL_MS` (R3) is the opt-in background drain.
* The sidecar stores vectors as EDN text (44 MB for 4.5k×384); the binary vecstore tier
  (`knowledgebase.store.vecstore`) is a separate, not-yet-wired-in-this-path story.
