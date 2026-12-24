# Embedding backends — bundled in-process inference (decision input, D2/§9)

**Status:** research / decision input. This document
answers the requirement in `federation-semantic-sketch.md` §9 (decision **D2**):
ship server *and* client with small embedding models that run on ordinary
hardware, ideally in-process so Ollama is not a hard dependency; let a server
hold several models; make the model id a **pinned identity** (name + digest).
The pre-registered experiment plan (§8) has since been **executed**; its measured
results (§8.1–§8.4) resolve the runtime questions the survey could only reason
about, §7.1 records the experiment's recommendations, and §7.1a records the
retrieval-quality comparison that followed (§10, a scratch project): it leaves
the 384-dimension COST case standing but **amends the MODEL pick**, which the
maintainer has since **DECIDED** (2026-10-07) — `bge-small-en-v1.5` int8 is the
recommended bundled default and `mxbai-embed-xsmall-v1` int8 the supported
alternative. The two backend preconditions that decision listed are now
**implemented** (`src/clojure/knowledgebase/transport/ort.clj`), so the bundled
adapter is no longer a paper recommendation; which model it serves is still
chosen by configuration, not code (§7.1a).

**Date of research:** 2026-10-05 (experiment executed the same day, in a
throwaway project with this repo read-only). **No code, `deps.edn`, or existing
doc was touched by the research or the experiment.**

## 1. Requirements recap and methodology

### Requirements (from D2 / §9)

| # | Requirement |
|---|---|
| R1 | JVM/Clojure; in-process inference; no Python at runtime; no system install the operator must perform |
| R2 | Small models, CPU-viable on ordinary hardware (not GPU-first) |
| R3 | Multi-model serving: a registry a cosmos can advertise from |
| R4 | Offline-capable after the model artifact is fetched (no per-query external service) |
| R5 | Licence-clear enough to ship — the project's own `LICENSE` is **undecided**, so model licences must be reported factually |
| R6 | Content-addressing ethos: a pinned model identity is naturally a digest of the model artifact |

### Methodology

* Every factual claim carries an inline primary-source link. Maven versions were
  read from `repo1.maven.org/…/maven-metadata.xml` and artifact directory
  listings — `search.maven.org`'s Solr index is **observably stale** (it reports
  `ai.djl:api` 0.33.0, and no results for several real groups), so it was not
  used for versions.
* Model facts come from the HuggingFace API, model cards, `config.json`,
  `tokenizer_config.json`, and raw file listings; sizes are hub-reported bytes
  (MB = 10⁶ B) with the precision named.
* No benchmark number is quoted without naming its provenance
  (**vendor-published**, **paper**, or **leaderboard**). Nothing fancier than the
  model card's own MTEB table is claimed.
* Labels used below: `[ARITHMETIC]` (derived, not measured), `[INFERENCE]`
  (reasoned, not sourced), `[UNVERIFIED]` (could not confirm from a primary
  source).
* Numbers measured **on this repo** are marked `[MEASURED-REPO]` with the path;
  numbers from the executed experiment (§8.1, a throwaway project over 200 real
  pieces) are marked `[MEASURED-EXP]`.

## 2. Embedding model candidates

Dimension is called out because the sidecar and the ANN are keyed per model and
**storage and ANN compare cost scale with dimension**: halving 768→384 roughly
halves sidecar bytes per vector and the O(d) cosine dot product.

| Model (HF repo) | Dim | Params | Weights on disk (precision) | Ctx | Licence | ONNX export | GGUF build | Quality evidence |
|---|---|---|---|---|---|---|---|---|
| [all-MiniLM-L6-v2](https://huggingface.co/sentence-transformers/all-MiniLM-L6-v2) | 384 | 22.7M | fp32 ONNX 90.4 MB; **int8 ONNX 23.0 MB**; GGUF Q4_K_M 21.0 MB, f16 45.9 MB | 512 pos; ST `max_seq_length` 256 | Apache-2.0 (card tag; **no LICENSE file**) | [in-repo `onnx/`](https://huggingface.co/sentence-transformers/all-MiniLM-L6-v2/tree/main/onnx) incl. `qint8` | [third-party `leliuga/…-GGUF`](https://huggingface.co/leliuga/all-MiniLM-L6-v2-GGUF) | MTEB avg **56.26** (paper, [arXiv:2310.19923](https://arxiv.org/abs/2310.19923) Tbl 3) |
| [mxbai-embed-xsmall-v1](https://huggingface.co/mixedbread-ai/mxbai-embed-xsmall-v1) | 384 | 24.1M | fp32 ONNX 96.0 MB; **int8 ONNX 24.4 MB**; GGUF q8_0 30.8 MB, f16/bf16 51.7 MB | **4096** (`config.json` `max_position_embeddings`) | Apache-2.0 | [in-repo `onnx/`](https://huggingface.co/mixedbread-ai/mxbai-embed-xsmall-v1/tree/main/onnx) | [in-repo `gguf/`](https://huggingface.co/mixedbread-ai/mxbai-embed-xsmall-v1/tree/main/gguf) | retrieval nDCG@10 **42.80** (vendor blog; MiniLM baseline 41.56) |
| [bge-small-en-v1.5](https://huggingface.co/BAAI/bge-small-en-v1.5) | 384 | 33.4M | fp32 ONNX 133.1 MB; int8 ONNX 33.4 MB (onnx-community) | 512 | MIT | [in-repo `onnx/`](https://huggingface.co/BAAI/bge-small-en-v1.5/tree/main/onnx) | [CompendiumLabs](https://huggingface.co/CompendiumLabs/bge-small-en-v1.5-gguf) | MTEB avg **62.17**, retrieval 51.68 (vendor card table) |
| [e5-small-v2](https://huggingface.co/intfloat/e5-small-v2) | 384 | 33.4M | fp32 ONNX 133.1 MB; int8 34.1 MB; GGUF q4_k_m 29.2 MB | 512 | MIT | [in-repo `onnx/`](https://huggingface.co/intfloat/e5-small-v2/tree/main/onnx) | third-party | MTEB avg **59.93** (vendor tables; paper [arXiv:2212.03533](https://arxiv.org/abs/2212.03533)) |
| [gte-small](https://huggingface.co/thenlper/gte-small) | 384 | 33.4M | fp32 ONNX 133.1 MB; int8 34.1 MB; GGUF q4_k_m 29.2 MB | 512 | MIT | [in-repo `onnx/`](https://huggingface.co/thenlper/gte-small/tree/main/onnx) | third-party | MTEB avg **61.36** (vendor card table; paper [arXiv:2308.03281](https://arxiv.org/abs/2308.03281)) |
| [snowflake-arctic-embed-s](https://huggingface.co/Snowflake/snowflake-arctic-embed-s) | 384 | 33.2M | fp32 ONNX 133.1 MB; int8 34.0 MB; GGUF Q8_0 36.7 MB (thin) | 512 | Apache-2.0 | [in-repo `onnx/`](https://huggingface.co/Snowflake/snowflake-arctic-embed-s/tree/main/onnx) | weak/thin ([UNVERIFIED] maintained set) | MTEB retrieval nDCG@10 **51.98** (vendor card; paper [arXiv:2405.05374](https://arxiv.org/abs/2405.05374)) |
| [jina-embeddings-v2-small-en](https://huggingface.co/jinaai/jina-embeddings-v2-small-en) | 512 | 32.7M | fp32 ONNX 129.8 MB (in-repo); int8 32.6 MB (Xenova); GGUF Q5_K_M 25.4 MB (third-party) | **8192** (ALiBi) | Apache-2.0 | [in-repo `model.onnx`](https://huggingface.co/jinaai/jina-embeddings-v2-small-en/blob/main/model.onnx) | third-party | MTEB avg **58.0**, retrieval 45.14 (paper Tbl 3; card itself says "TODO") |
| [nomic-embed-text-v1.5](https://huggingface.co/nomic-ai/nomic-embed-text-v1.5) | 768 | 136.7M | ONNX int8 137.3 MB, fp16 273.9 MB, q4f16 111.1 MB; GGUF Q4_K_M 84.1 MB, Q8_0 146.1 MB, f16 274.3 MB | 2048 native; 8192 via dynamic NTK RoPE | Apache-2.0 | [in-repo `onnx/`](https://huggingface.co/nomic-ai/nomic-embed-text-v1.5/tree/main/onnx) | [official `…-GGUF`](https://huggingface.co/nomic-ai/nomic-embed-text-v1.5-GGUF) | MTEB **62.28** @768d (vendor card table) |
| [mxbai-embed-large-v1](https://huggingface.co/mixedbread-ai/mxbai-embed-large-v1) | 1024 | 335.1M | fp16 ONNX 668.8 MB; int8 337.0 MB; GGUF f16 669.6 MB | 512 | Apache-2.0 (real LICENSE file) | [in-repo `onnx/`](https://huggingface.co/mixedbread-ai/mxbai-embed-large-v1/tree/main/onnx) | [in-repo `gguf/`](https://huggingface.co/mixedbread-ai/mxbai-embed-large-v1/tree/main/gguf) | MTEB avg **64.68** (vendor card table) |
| [bge-base-en-v1.5](https://huggingface.co/BAAI/bge-base-en-v1.5) | 768 | 109.5M | fp32 ONNX 435.8 MB; GGUF q4_k_m 68.3 MB | 512 | MIT | [in-repo `onnx/`](https://huggingface.co/BAAI/bge-base-en-v1.5/tree/main/onnx) | third-party | MTEB avg **63.55** (vendor) |
| [multilingual-e5-small](https://huggingface.co/intfloat/multilingual-e5-small) | 384 | 117.7M | fp32 ONNX 470.3 MB; int8 118.3 MB; GGUF q4_k 121 MB | 512 | MIT | [in-repo `onnx/`](https://huggingface.co/intfloat/multilingual-e5-small/tree/main/onnx) | third-party | Mr.TyDi MRR@10 **64.4** (vendor; report [arXiv:2402.05672](https://arxiv.org/abs/2402.05672)) |
| [bge-m3](https://huggingface.co/BAAI/bge-m3) | 1024 | 568M | ONNX int8 568.5 MB; GGUF Q4_K_M 437.8 MB | 8192 | MIT | [in-repo `onnx/`](https://huggingface.co/BAAI/bge-m3/tree/main/onnx) | third-party | MIRACL nDCG@10 **67.8** dense (paper [arXiv:2402.03216](https://arxiv.org/abs/2402.03216)) |

### 2.1 Dimension is the storage knob (measured on this repo)

`[MEASURED-REPO]` `target/bench/regrow/cosmos.edn.noema.edn` is **400,368,182 B**
total, keyed today by the bare name `"nomic-embed-text"`; its `:vectors` section
holds **10,631** topos→vector entries of 768 dims before `:ann` begins at byte
162,189,655. That is ≈ **15.2 KB per vector for the whole envelope** — vector
text plus the `:ann` graph and the `:zetesis` payloads — `[MEASURED-REPO]`
(re-confirmed by the experiment, §8.1). In RAM the repo keeps plain Clojure
vectors of boxed `Double`s ⇒ ~24 B/dim ⇒ ~**18.4 KB/vector at 768**, ~9.2 KB at
384 `[ARITHMETIC]`. The experiment measured the vector payload directly
`[MEASURED-EXP]` (§8.1): a single vector costs **4.65 KB as EDN text at 384 dims
and 9.33 KB at 768** (2.00×), 1.50/3.00 KB as fp32 and 3.00/6.00 KB as fp64 — so
the whole-envelope 15.2 KB above and the per-vector figures are consistent.
The dimension a default model pins is therefore a first-order storage/ANN
decision, not a detail.

### 2.2 Licence findings (the project's own LICENSE is undecided)

* **Every candidate above is permissive**: MIT (bge-small/base/m3, e5-small-v2,
  gte-small, multilingual-e5-small) or Apache-2.0 (MiniLM, arctic-embed-s,
  mxbai-large, mxbai-xsmall, jina-v2-small, nomic v1/v1.5). No CC-BY-NC,
  research-only, Gemma, or OpenAI-tainted terms were found on these cards.
* **Trap (documentation, not licence):** most HF repos ship **no LICENSE file**;
  the licence exists only as card frontmatter (`…/raw/main/LICENSE` returns 404
  for MiniLM, bge-small, e5-small-v2, gte-small, nomic). Only
  `mxbai-embed-large-v1` carries a real `LICENSE` file. Get an explicit
  statement before shipping if that matters; a card tag is the only evidence
  today.
* **Trap (different library):** `com.github.haifengl:smile-core` is **GPL-3.0**
  ([POM](https://repo1.maven.org/maven2/com/github/haifengl/smile-core/maven-metadata.xml)),
  a poor fit if the project's LICENSE turns out permissive. It has no encoder
  anyway (§3).
* Licence of the *runtime* is separate and fine: ONNX Runtime MIT, DJL Apache-2.0,
  llama.cpp MIT, TensorFlow-Java Apache-2.0.

### 2.3 Instruction prefixes are part of the model's behaviour

These change the vector for the same weights, so they belong in the pinned
identity (§5):

| Model | Prefix policy (source) |
|---|---|
| nomic-embed-text-v1.5 | `search_query: ` / `search_document: ` ([card](https://huggingface.co/nomic-ai/nomic-embed-text-v1.5), [GGUF card](https://huggingface.co/nomic-ai/nomic-embed-text-v1.5-GGUF)) |
| e5-small-v2 | `query: ` / `passage: ` ([card](https://huggingface.co/intfloat/e5-small-v2)) |
| mxbai-* / arctic-* | query instruction `Represent this sentence for searching relevant passages: ` ([mxbai card](https://huggingface.co/mixedbread-ai/mxbai-embed-large-v1)) |
| bge-small-en-v1.5 | none required (v1.5 "enhance retrieval without instruction", [card](https://huggingface.co/BAAI/bge-small-en-v1.5)) |
| MiniLM / gte-small / jina-v2-small | none |

### 2.4 `nomic-embed-text` weight parity — VERIFIED, with a caveat

The parity claim (Ollama's `nomic-embed-text` ≡ the public GGUF) was **checked,
not assumed**. Primary inspection of the actual blobs:

* Ollama `nomic-embed-text:137m-v1.5-fp16` model layer digest is
  `sha256:970aa74c0a90ef7482477cf803618e776e173c007bf957f635f1015bfcfef0e6`,
  274,290,656 B ([registry manifest](https://registry.ollama.ai/v2/library/nomic-embed-text/manifests/137m-v1.5-fp16)).
* HF `nomic-ai/nomic-embed-text-v1.5-GGUF/nomic-embed-text-v1.5.f16.gguf` is
  274,290,560 B.
* Parsing both GGUF v3 headers: both have **112 tensors, identical names, shapes
  and data types, alignment 32**, and the tensor-data region hashes **identical**:
  `sha256:10ce03832d62d7c26ba1982e9163ef1c6021374f2d89fe0e0bf801bd62928fac`
  (273,533,952 B each). The only difference is **two extra metadata keys** in
  Ollama's blob (`tokenizer.ggml.cls_token_id`, `tokenizer.ggml.mask_token_id`),
  which account for the 96-byte size delta.
* **Caveat:** parity is of the *weights*, not of context or runtime. llama.cpp
  defaults to **2048 tokens** for these GGUF files; the full 8192 needs
  `--rope-scaling yarn` (vendor [GGUF card](https://huggingface.co/nomic-ai/nomic-embed-text-v1.5-GGUF)).
  Also, nomic's ONNX export (fp16/q4/int8) is a *different artifact* from the
  GGUF — same semantics approximately, not the same bytes (§5).
* **Rule (measured, §8.1): cross-runtime vector identity must never be assumed.**
  Identical f16 weights on ONNX Runtime vs llama.cpp/Ollama differ by a residual
  doc-vector cosine gap of **~0.09** that is **UNEXPLAINED**; nomic fp16 ONNX vs
  Ollama measured **0.907**, while nomic's own int8-vs-fp16 ONNX pair measured
  **0.962**. Same weights on two runtimes is a *tested* claim, never a given —
  which is exactly why §5 pins per artifact, not per model name.

## 3. Inference runtime candidates

| Runtime (Maven Central) | Latest | Licence | Native story | Prebuilt platforms | System install | Formats | Clojure ergonomics | Status |
|---|---|---|---|---|---|---|---|---|
| [`com.microsoft.onnxruntime:onnxruntime`](https://repo1.maven.org/maven2/com/microsoft/onnxruntime/onnxruntime/maven-metadata.xml) | **1.30.0** | MIT | JNI; both ORT and the JNI glue bundled **inside one jar** (55,572,031 B), loaded from classpath | **linux-x64, linux-aarch64, osx-aarch64, win-x64** — all four in that jar; **no macOS-x64**, no win-arm | **none** | `.onnx` (incl. int8) | raw `OrtEnvironment`/`OrtSession`/`OnnxTensor`; all `Closeable` | active (metadata 2026-09-14) |
| [`…:onnxruntime_gpu`](https://repo1.maven.org/maven2/com/microsoft/onnxruntime/onnxruntime_gpu/maven-metadata.xml) | 1.30.0 | MIT | JNI; 670,034,917 B jar with CUDA/TensorRT providers | linux-x64, win-x64 only | **yes** (matching CUDA/cuDNN) | `.onnx` | same API | active; ~670 MB download |
| [`ai.djl:api`](https://repo1.maven.org/maven2/ai/djl/api/maven-metadata.xml) | **0.38.0** | Apache-2.0 | **pure Java** (1,004,505 B; contains `BertFullTokenizer`/`WordpieceTokenizer`/`DefaultVocabulary`) | n/a | none | engine-dependent | `Criteria`/`Predictor`/`Translator` (reify) | active (0.39.0 referenced in repo, **not on Central**) |
| [`ai.djl.onnxruntime:onnxruntime-engine`](https://repo1.maven.org/maven2/ai/djl/onnxruntime/onnxruntime-engine/maven-metadata.xml) | 0.38.0 | Apache-2.0 | JNI via **hard POM dependency on `com.microsoft.onnxruntime:onnxruntime:1.21.1`** | ORT 1.21.1's set (incl. macOS-x64, which 1.30.0 dropped) | none | `.onnx` | DJL API + Translator | active |
| [`ai.djl.huggingface:tokenizers`](https://repo1.maven.org/maven2/ai/djl/huggingface/tokenizers/maven-metadata.xml) | 0.38.0 | Apache-2.0 | JNI over Rust HF tokenizers; natives bundled (18,128,284 B jar) | linux-x86_64, linux-aarch64, osx-aarch64, win-x86_64 (no macOS-x64) | none | `tokenizer.json` (fast) / vocab+merges | static factory + `Closeable` | active |
| [`ai.djl.pytorch:pytorch-engine`](https://repo1.maven.org/maven2/ai/djl/pytorch/pytorch-engine/maven-metadata.xml) | 0.38.0 | Apache-2.0 | JNI; **natives downloaded at runtime from DJL's CDN** on first use | platform-native jars exist but are not pulled by the POM | none for Maven, network at first run | TorchScript | DJL API | active |
| `ai.djl.llama:llama` | 0.28.0 | Apache-2.0 | JNI, DJL runtime download | not published in-artifact `[UNVERIFIED]` | network at first run | GGUF | DJL API | **stale** (last 2024-05-15) |
| [`de.kherud:llama`](https://repo1.maven.org/maven2/de/kherud/llama/maven-metadata.xml) | 4.2.0 | MIT | JNI; 12,207,002 B jar **bundles** CPU natives | linux-x64/aarch64, mac x86_64/aarch64, win x86/x64, Android-aarch64 | none (CPU) | GGUF | best-in-survey: `model.embed("text") -> float[]`, `AutoCloseable` | **unmaintained** (last release 2025-06-20; [issue #125](https://github.com/kherud/java-llama.cpp/issues/125) names a successor) |
| [`net.ladenthin:llama`](https://repo1.maven.org/maven2/net/ladenthin/llama/maven-metadata.xml) | **5.1.0** | MIT | JNI; 76,362,680 B jar with CPU natives | linux-x64/aarch64/s390x, mac-arm64, win x86/x64/arm64, Android | none (CPU) | GGUF (llama.cpp b11320) | same shape as kherud + quantizer | **maintained** (metadata 2026-08-29). Its documented `net.ladenthin:llama-platform:5.2.0` **is not on Central** ([404](https://repo1.maven.org/maven2/net/ladenthin/llama-platform/)) |
| `io.gravitee.llama.cpp:llamaj.cpp` | 2.8.1 | Apache-2.0 | Panama FFM (not JNI); **jar ships no natives** | linux-x86_64, macOS-arm64 bindings only | **yes**: supply `libllama` yourself + `LD_LIBRARY_PATH`; needs JDK 25 | GGUF | low-level `Arena`, manual lifetimes | active, but unusable from a plain `deps.edn` without a native install |
| OpenVINO official Java | — | Apache-2.0 | contrib module (`openvino_contrib`), JNI | **none published** | **yes**: build OpenVINO + Gradle yourself ([issue #33004](https://github.com/openvinotoolkit/openvino/issues/33004)) | OpenVINO IR | n/a | no supported artifact |
| [`org.bytedeco:openvino`](https://repo1.maven.org/maven2/org/bytedeco/openvino/maven-metadata.xml) | 2026.2.1-1.5.14 | Apache-2.0 | JavaCPP JNI; classifier jars on Central | linux-x86_64, macosx-arm64, windows-x86_64 | none | OpenVINO IR (convert first) | Pointer-heavy | active |
| [`org.tensorflow:tensorflow-core-api`](https://repo1.maven.org/maven2/org/tensorflow/tensorflow-core-api/maven-metadata.xml) | 1.2.0 | Apache-2.0 | JNI; natives as classifier jars | linux-x86_64, linux-arm64, macosx-arm64 (+gpu); **Windows dropped in 1.2.0, Intel-macOS in 1.1.0** | none | TF SavedModel | verbose `EagerSession`/`ConcreteFunction` | alive (SIG JVM) |
| [`org.deeplearning4j:deeplearning4j-core`](https://repo1.maven.org/maven2/org/deeplearning4j/deeplearning4j-core/maven-metadata.xml) | 1.0.0-M2.1 | Apache-2.0 | ND4J/JNI (JavaCPP); huge BLAS/MKL tree | desktop set `[UNVERIFIED]` per-platform list | none for Maven | Keras/ONNX import | legacy ND4J | **no new artifacts since 2022-08** |
| [`org.tribuo:tribuo-onnx`](https://repo1.maven.org/maven2/org/tribuo/tribuo-onnx/maven-metadata.xml) | 4.3.2 | Apache-2.0 | pure JVM core; ONNX bridge just depends on ORT | via ORT | none | Tribuo's own ONNX models | clean typed API | active, but **no transformer encoder** |
| `com.github.haifengl:smile-core` | 6.3.0 | **GPL-3.0** | `smile-core` pure JVM; `smile-deep`/`smile.onnx` need libtorch / a system ORT lib | none published | yes for neural parts | `.onnx` via FFM | pleasant, but wrong licence + no encoder | active |
| Pure-JVM transformer encoder | — | — | **none found** | — | — | — | — | No maintained Maven-Central pure-Java BERT forward pass exists ([UNVERIFIED] only candidate, SKaiNET-transformers, has no Central coordinates) |

### 3.1 Corrections to the memo's §9 framing

* **No per-platform classifier jars.** The §9 runtime table implies
  `onnxruntime-<platform>` classifier artifacts. They do not exist for the JVM: the group
  listing contains only `onnxruntime`, `onnxruntime_gpu`, and the Android AAR
  family; `onnxruntime-1.30.0-linux-x64.jar` is a 404. "Which artifact drags
  which natives" has one answer: **`onnxruntime` drags all four CPU platform
  trees inside itself**.
* **The ORT docs table is stale.** [with-java.html](https://onnxruntime.ai/docs/get-started/with-java.html)
  lists "Windows x64, Linux x64, macOS x64", but 1.30.0's jar contains
  **`osx-aarch64`, not `osx-x64`**. Intel-mac operators are unsupported on
  1.30.0 (DJL's pinned 1.21.1 still has `osx-x64`).
* **The jar carries debug symbols.** The `osx-aarch64` tree includes a 73 MB
  `.dSYM` payload, which is why the artifact is 55 MB compressed; this is bloat
  to be aware of when bundling.
* **DJL does not avoid ONNX Runtime.** `onnxruntime-engine` hard-depends on ORT
  (currently an older 1.21.1). DJL's PyTorch and llama engines download natives
  from DJL's CDN at first use — not offline by default.
* **llama.cpp's JVM story changed.** `de.kherud:llama` is unmaintained; the live
  fork is `net.ladenthin:llama` (`5.1.0`), whose aggregator artifact is not yet
  published. `llamaj.cpp` is active but ships no natives and needs JDK 25.
* **`embed(String) -> float[]`** exists (kherud / ladenthin): llama.cpp itself
  implements `LLM_ARCH_BERT`, `JINA_BERT_V2`, `NOMIC_BERT`, `MODERN_BERT`,
  `EUROBERT` (`src/llama-arch.cpp`), so GGUF encoders are usable — with a
  one-line API.

### 3.2 Measured dependency closure — how many natives, and how big

The "exactly one native dependency" claim (§7) was **resolved and weighed** in a
throwaway project with the repo read-only `[MEASURED-EXP]` (`clojure -P` only,
no system install):

| Stack | Classpath entries | Total | Native-shipping artifacts |
|---|---|---|---|
| `org.clojure/clojure` + `com.microsoft.onnxruntime:onnxruntime:1.30.0` + `cheshire` | **10** | **~58 MB** | **exactly 1** — the ORT jar, 55,572,031 B, **11 native entries** (linux-x64, linux-aarch64, osx-aarch64, win-x64; still no macOS-x64, no win-arm64) |
| + `ai.djl:api:0.38.0` | — | **~63 MB** | **2** — DJL drags `net.java.dev.jna:jna:5.17.0` (24 native entries) plus gson/commons-* |
| + `ai.djl.huggingface:tokenizers:0.38.0` | — | **~80 MB** | **3** — 18 MB of bundled Rust HF-tokenizer natives (no macOS-x64) |

**Verified exception:** with `:exclusions [net.java.dev.jna/jna]`, DJL's
`BertFullTokenizer` still tokenizes correctly and JNA leaves the classpath, so
the stack returns to **one** native-shipping artifact. So the survey's claim is
**true only for the minimal stack** — and the DJL tokenizer can be had without a
second native if it is ever wanted (though §7.1 measures a better option).

## 4. Tokenizer story — where "no Python" is won or lost

| Option | Coordinates / version | Licence | Native | Data | Python? | Coverage |
|---|---|---|---|---|---|---|
| **DJL pure-Java BERT tokenizer** | `ai.djl:api` 0.38.0 | Apache-2.0 | **none** | you bundle `vocab.txt` (MiniLM's is 231,508 B, 30,522 lines) | **none** | WordPiece only (BERT family) |
| DJL HF-tokenizers binding | `ai.djl.huggingface:tokenizers` 0.38.0 | Apache-2.0 | JNI, natives bundled (4 platforms, 18 MB jar) | `tokenizer.json` from the model repo (MiniLM's is 466,247 B); identifier path downloads from HF at runtime | none at runtime | full HF fast parity: WordPiece/BPE/Unigram |
| `com.robrua.nlp:easy-bert` | 1.0.3 | MIT | pure Java (exclude its TF dep) | vocab.txt | none | WordPiece only; **archived** (2019 release, 2022 archive) |
| `com.knuddels:jtokkit` | 1.1.0 | MIT | pure Java | tiktoken data in-jar | none | **tiktoken BPE, not BERT** — not a drop-in |
| `com.microsoft.onnxruntime:onnxruntime-extensions` | 0.13.0 | MIT | JNI, no tokenize() API in Java | — | **yes**, to bake the tokenizer op into a graph | unusable as a Java tokenizer |
| HuggingFace `tokenizers` (upstream) | not on Maven Central | Apache-2.0 | — | — | — | **no first-party Java binding**; DJL's is the de-facto one |

**Verdict.** For the English BERT-family candidates (MiniLM, bge, e5, gte,
arctic, mxbai, jina, nomic — all `BertTokenizer`, `do_lower_case=true`, verified
in each repo's `tokenizer_config.json`), **"no Python" is won by the pure-Java
WordPiece in `ai.djl:api` + a bundled `vocab.txt`**: zero natives beyond the
inference engine, zero Python, no network. Using the DJL `tokenizers` jar instead
is a *second* native dependency but buys exact HuggingFace fast-tokenizer parity
and covers BPE/Unigram. **It is lost for `multilingual-e5-small`**, which is
`XLMRobertaTokenizer` (SentencePiece/Unigram): either add the 18 MB native
tokenizers binding or a pure-Java SentencePiece (none identified).

`[INFERENCE]` The pure-Java WordPiece is a re-implementation (a port of
`google-research/bert/tokenization.py`), not the same code path as HF's fast
tokenizer; no vendor guarantees token-id equality on edge cases (CJK, exotic
Unicode). Validate against the reference tokenizer before trusting it (§8).

## 5. Pinned model identity — a `model-topos`

### 5.1 Scheme

What determines a vector is not the weights alone. Propose a digest over the
**three function-defining members**, using the repo's existing hash family
(`knowledgebase.topos` = `SHA-256("type|provenance|payload")`, plain hex):

```
W = SHA-256(weights artifact bytes)      ; the exact shipped file: *.onnx or *.gguf
T = SHA-256(tokenizer bytes)             ; tokenizer.json, or vocab.txt (+ special_tokens_map)
C = SHA-256(canonical config string)     ; "pooling=mean|cls;normalize=l2;max_tokens=N;
                                         ;  query_prefix=…;document_prefix=…;dim=D"

model-topos = SHA-256("model|" + W + "|" + T + "|" + C)
pinned-id   = <name>@<model-topos>       ; e.g. mxbai-embed-xsmall-v1@9f3c…                
```

* Hash the **member digests**, not the 274 MB blob twice — W is computed once at
  packaging/import.
* Include **pooling + normalisation + instruction prefixes**: same weights with a
  different `search_query:` policy produce incomparable vectors (§2.3).
* This is deliberately the *same recipe shape* as a piece topos, so the sidecar
  key, the wire id, and the model's provenance are one identity family — the
  content-addressing ethos applied to a model. Provenance (hub repo + revision,
  or the Ollama tag + blob digest) can ride as the `provenance` field.
* Per-artifact, not per-semantics: nomic's ONNX fp16 and its GGUF f16 are
  different bytes ⇒ different pins. That is correct — it forbids assuming
  cross-backend vector equality while permitting it as a *tested* claim.

### 5.2 Migration consequence (the sidecar)

Today's key is verified to be the bare name `"nomic-embed-text"`
`[MEASURED-REPO]` (`target/bench/regrow/cosmos.edn.noema.edn`, and
`noema_client.clj:33-37` defaults the same). Under the scheme a pinned id can
never equal a bare name, so **old vectors are simply not found and are refilled —
never silently reused**. To make that intent visible, tolerant reads should
normalise legacy bare keys to `<name>@unpinned` (an inert key no pinned request
can match). `restore-sidecar` already discriminates on structure
(`store/edn.clj:40-89`); extending the same discipline to key *form* is a pure
rename inside the envelope and does not touch digests. Structurally
`{:vectors {model-id {topos vec}} :ann …}` is unchanged, which is exactly the
"natural fit" §9 assumed.

For the Ollama path today a pin is already computable without new work: the
Ollama tag + blob digest (`nomic-embed-text:v1.5@sha256:970aa74c…`).

### 5.3 Machine-checked artifact digests (the scheme made concrete)

`[MEASURED-EXP]` — the experiment downloaded and hashed the candidates, so the
`W`/`T` members above are no longer hypothetical. These are the bytes a `model-topos`
would be computed over:

| Artifact | Bytes | `sha256` |
|---|---|---|
| `mxbai-embed-xsmall-v1` int8 ONNX | 24,448,010 | `952f996d8cf46c311ee8654a750fa942b71c8b94aabe69d043dbb2bcaff5528e` |
| `nomic-embed-text-v1.5` int8 ONNX | 137,296,292 | `b4342336debaea79de872370664b0aaeb67dea4605513d00ee236ea871a81f27` |
| `nomic-embed-text-v1.5` fp16 ONNX | 273,859,028 | `cf5b5a86edb00f895561803cfc04729090a958340b8ca2ad76c143f565f6bb04` |
| `vocab.txt` (byte-identical for both models) | 231,508 | `07eced375cec144d27c900241f3e339478dec958f92fddbc551f295c992038a3` |
| mxbai `tokenizer.json` | — | `da0e7993…` |
| nomic `tokenizer.json` | — | `d241a60d…` |

The two ONNX files are **different artifacts** (different `W`), which §5.1
already says must be different pins; the shared `vocab.txt` digest is *not*
sufficient for tokenizer identity where a `tokenizer.json` exists.

## 6. Multi-model serving shape

### 6.1 Registry, load policy, arithmetic

```
{:backends [{:id :onnx :impl …} {:id :ollama :impl …} {:id :llama :impl …}]
 :models   [{:id "mxbai-embed-xsmall-v1@9f3c…" :dim 384 :backend :onnx
             :artifact <resource|path> :tokenizer <resource|path>
             :pooling :mean :normalize :l2 :prefixes {:query "…"}}
            …]
 :default  "mxbai-embed-xsmall-v1@9f3c…"
 :max-resident 2}
```

* **Lazy load, bounded residency.** Load a session/GGUF handle on first use;
  evict LRU beyond `max-resident` (default **2**). A session for a 384-dim int8
  model is small, but an unbounded number of resident sessions is unbounded RAM.
* **Memory arithmetic** `[ARITHMETIC]`, per model: vector cache
  `n × d × ~24 B` (repo stores boxed `Double`s) + weights from §2's table.

| dim | per 10k vectors (boxed) | + int8 weights (MiniLM/xsmall class) | three resident models @10k |
|---|---|---|---|
| 384 | ≈ 92 MB | ≈ 24–34 MB each | ≈ 3×(92+30) ≈ **370 MB** |
| 512 | ≈ 123 MB | — | — |
| 768 | ≈ 184 MB | ≈ 137 MB (nomic int8) | ≈ 3×(184+137) ≈ **960 MB** |
| 1024 | ≈ 246 MB | ≈ 337 MB | ≈ 3×(246+337) ≈ **1.75 GB** |

This is the argument for 384-dim defaults and a resident cap: 768-dim triples
approach 1 GB before ANN overhead.

* **Advertise.** `(models b)` from the §9 SPI returns
  `[{:id <pinned> :dim d :labels […]} …]`; today an unsigned probe, in F3 a signed
  manifest field.
* **Negotiate.** Client sends an ordered `want: [pinned-id …]`; the server picks
  the first it serves; none served ⇒ **typed refusal** (D2), never a score.
  Dimension mismatches already throw (`noema.clj:101-103`) and stay loud. `[INFERENCE]`
  an optional `accept-any` + filter can come later; don't design it now.

## 7. Recommendation

**Default bundled backend (one native dependency, no system install):**
`com.microsoft.onnxruntime:onnxruntime:1.30.0` (MIT, 55.6 MB, natives for
linux-x64/linux-aarch64/macOS-arm64/win-x64) **+ `mixedbread-ai/mxbai-embed-xsmall-v1`
int8 ONNX** (384-dim, 4096-token context, 24.4 MB weights, Apache-2.0, official
ONNX *and* GGUF in-repo), tokenized by the **pure-Java WordPiece in `ai.djl:api`
0.38.0** with MiniLM-style `vocab.txt` bundled as a resource, mean-pooled and
L2-normalised in Clojure.

Why this model rather than the memo's "an all-MiniLM-class model": MiniLM and the
other 384-dim leaders are **512-token** models, while this repo's data is
symbol-dense JSON/code and the current client already caps inputs at 6000 chars
with a halving recovery ladder (`noema_client.clj:71-112`) because inputs are
long. `mxbai-embed-xsmall-v1` is the same 384-dim/24M class and **2× the current
nomic native context (4096)**, halving storage/ANN cost, with vendor retrieval
quality above MiniLM on the same benchmark (42.80 vs 41.56 nDCG@10).

Measured on this repo's data, this default is **confirmed** (§7.1, §8.1): p50
**6.47 ms/piece** single-threaded, **+65 MB** cold RSS, dimension 384, and
offline after `clojure -P`.

**Fallbacks, and when to prefer each:**

| Situation | Prefer |
|---|---|
| Must not change today's semantics or dimension (768) | **`nomic-embed-text-v1.5` int8 ONNX** on the same ORT backend (official ONNX, 137.3 MB, Apache-2.0). Keeps 768 dims ⇒ no ANN/sidecar dimension migration |
| Exact weight parity with an existing Ollama deployment | **`net.ladenthin:llama:5.1.0`** + the **verified** nomic GGUF (§2.4). Same bytes in-process; note llama.cpp's 2048 default context |
| Best quality at 384-dim on short text | **`bge-small-en-v1.5`** (MTEB 62.17 ≈ nomic's 62.28, MIT), accepting the 512-token cap |
| Multilingual corpus | `multilingual-e5-small` (MIT) — but it needs the native `ai.djl.huggingface:tokenizers` (Unigram), i.e. a second native |
| Prefer ergonomics over minimal deps | **DJL ONNX engine** (it still resolves ORT) + DJL `tokenizers` for exact tokenizer parity |

**Reconciliation with §9.**

* **Confirms** ONNX Runtime as the bundled default (in-process, CPU-viable,
  prebuilt natives, no Python/torch, one dependency, no system install) and
  **llama.cpp/GGUF when weight parity matters** — now with a *verified* parity
  case and a maintained fork.
* **Amends** the default model: not MiniLM (512-token) but a long-context
  384-dim sibling, for this repo's payload shapes (§7 rationale).
* **Amends** the runtime detail: no classifier jars; the fat jar covers four
  platforms and drops macOS-x64; the docs table is stale.
* **Amends** the tier-3 "DJL if dependency weight is acceptable": DJL's value
  here is really its **tokenizer** (pure-Java WordPiece, or the HF binding);
  its engines either duplicate ORT or download natives at runtime.
* **Supersedes** the §9 `[speculation]` disclaimer: the artifact sizes above
  stay verified (§3.2), and the throughput/RAM/offline questions the disclaimer
  flagged as unmeasured are now **measured** (§8.1) rather than reasoned.

### 7.1 The experiment's verdict on this recommendation (2026-10-05) — maintainer CONFIRMED, subject to the retrieval-quality comparison

**Resolved (2026-10-07):** this section is historical. The retrieval-quality comparison it was
subject to has run (§10), and §7.1a records the **DECIDED** model pick — the COST case below
stands, and the mxbai model bullet at the end of this section is amended there.

Measured on 200 real production pieces (§8.1), the maintainer has **confirmed
these recommendations subject to the retrieval-quality comparison then running**
(the Dokimasia §8.4 gap — 384 vs 768 is to be settled on qrels before any
re-embed):

* **384 dimensions.** 2× storage, 2× dot cost, **6.7× lower p50 latency**
  (6.47 ms for mxbai int8 vs 43.22 ms for nomic int8) and 4× lower RSS Δ. The
  384-dim candidate's drift from today's Ollama (doc cosine 0.847) sits just
  below the runtime-swap control (0.907), so there is **no measured case for
  paying 768-dim prices**; take 768 only for zero-migration.
* **A pure-Clojure WordPiece + bundled `vocab.txt`**, not the DJL tokenizer, as
  the default: token streams **identical to HuggingFace *fast* on 200/200** real
  production pieces and to DJL on **199/200** (the sole divergence the CJK piece,
  where DJL lacks the `tokenize_chinese_chars` step), at **+~3.7 ms/piece** and
  **zero tokenizer dependency** (the minimal stack stays at one native). Use the
  native `ai.djl.huggingface:tokenizers` binding only when *exact* HF parity or
  full Unicode coverage (CJK/emoji) is required. (The 80/80-vs-DJL and
  194/200-vs-HF figures quoted in this section's first draft were the earlier
  PROTOTYPE's, which omitted the CJK step; the 200/200 pair is the re-measurement
  `[MEASURED-EXP]` recorded in `docs/GLOSSARY.md` — see §8.1.)
* **A residency cap** (§6.1): the sequential A+C run grew the JVM by **1.36 GB**;
  the per-model RSS Δ (C's +271 MB) is the correct budget figure.
* **The default backend/model** stands as recommended: `onnxruntime:1.30.0` +
  `mxbai-embed-xsmall-v1` int8, mean-pooled, L2-normalised. **Amended and DECIDED
  by §7.1a** (2026-10-07): the bundled default is now `bge-small-en-v1.5` int8
  (CLS pooling), with mxbai int8 supported as the long-context alternative.

### 7.1a Amendment (2026-10-06; DECIDED 2026-10-07) — the quality comparison has run; the MODEL pick changes

The retrieval-quality comparison §7.1 deferred has now been run (§10). Its outcome
**supersedes the mxbai model pick above while the COST case that chose 384 dims stands.**
§10 (a scratch project, `/tmp/kbqrels/`, repo read-only, scored with the repo's own
`knowledgebase.dokimasia`) shows `mxbai-embed-xsmall-v1` int8 is **≈7 % behind properly-run
nomic-768** on BEIR nDCG@10 — and **≈+10.6 % / +5.8 % behind `bge-small-en-v1.5` (384)** —
whereas **`bge-small-en-v1.5` (384, int8)** matches or beats properly-run nomic-768 at half
the storage/dot cost — and that bge figure is now a **measurement of the exact artifact to be
shipped** (the int8 export: 0.7117 / 0.3422 nDCG@10, within −0.0084 / +0.0008 of fp32, 33.8 MB
on disk), **not an extrapolation from fp32**.

**DECIDED by the maintainer, 2026-10-07 — the amended recommendation is ADOPTED:**

* **`bge-small-en-v1.5` int8 (384 dims, CLS pooling, 512-token ceiling) is the
  recommended bundled default.**
* **`mxbai-embed-xsmall-v1` int8 remains SUPPORTED** and is the **documented
  alternative for long / symbol-dense payloads** (4096-token context).
* Both are selected by the same `KB_EMBED_ONNX_MODEL_DIR`, so a deployment may
  declare either or both — **the pick is configuration, not code**.
* **NO code default changed.** There is no hardcoded model directory and no model
  name baked into the default selection: the bundled model is whatever the env
  var points at (the model directories live in gitignored
  `target/bench/models/`).

The two PRECONDITIONS this amendment listed are **MET** — implemented in
`src/clojure/knowledgebase/transport/ort.clj`, not by this docs pass:

1. **CLS pooling support.** `pooling` now accepts `:cls` beside `:mean` (the first token of
   the first sequence, then L2), still refusing unknown values with `:unsupported-pooling`.
   `:pooling` is a member of the pinned id, so `:mean` and `:cls` over the SAME artifacts are
   different pins — measured `bge-small-en-v1.5@512990a6…` (`:cls`) vs
   `bge-small-en-v1.5@97428e96…` (`:mean`).
2. **No mxbai-hardcoded graph names.** The graph's input/output names are policy members
   (`:input-ids`, `:attention-mask`, `:output`, `:token-type-ids`), defaulting to mxbai's; a
   name the graph does not declare — or a graph input the policy does not feed — refuses
   `:graph-io-mismatch` at LOAD, naming expected vs found and listing the session's own I/O
   names. mxbai's defaults are preserved, so **mxbai's pinned id is byte-identical
   (`mxbai-embed-xsmall-v1@e7b8f69a…`) and cached vectors under it stay valid.**

The re-embed consequence is unchanged and intended (§10.6): runtime and pooling ride the
pinned identity, so moving off the deployed Ollama/nomic path yields a new pin and the old
vectors are **not found** — never silently reused.

Everything else in §7.1 is untouched: the 384-vs-768 cost/throughput case,
the pure-Clojure tokenizer choice, and the residency cap stand — and the RUNTIME is now a
QUALITY variable as well (§10). One axis BEIR could not settle stays **open and marked as
such**: whether bge's 512-token ceiling costs retrieval quality on THIS repo's payload mix
(§10.7) — a payload-mix measurement over the repo's own pieces is **RUNNING**, not answered.

**Pointer (2026-10-15):** the bundled backend has since been PROVISIONED and RUN live on
this machine — fetch/verify script, recorded digests, both `embedding.edn` policies, the
resulting pinned ids, the MCP transcripts and the dogfood fill/latency numbers are in
`docs/embedding-provisioning.md`.

## 8. Experiment plan — the smallest falsifying measurement

*EXECUTED 2026-10-05 (59 min, repo read-only). The pre-registered plan below is
kept verbatim as the record of what we set out to measure; its measured results
and verdicts follow in §8.1–§8.4.*

On **this repo's data**, `target/bench/regrow/cosmos.edn` (10,631 embedded hyle,
`[MEASURED-REPO]`):

1. **Sample.** N=200 hyle chosen deterministically (first 200 by sorted topos)
   plus a fixed 20-query set drawn from piece titles.
2. **Backends.** (A) bundled candidate (ORT + `mxbai-embed-xsmall-v1` int8);
   (B) current Ollama `nomic-embed-text` (`KB_OLLAMA_URL`); optionally
   (C) nomic int8 ONNX on ORT (dimension control) and (D) nomic GGUF via
   `net.ladenthin:llama` (parity control).
3. **Measure**, per backend:
   * (a) **per-piece CPU latency single-threaded** — p50/p95 ms/piece with ORT
     `intra_op_num_threads=1`; baseline from `mcp-benchmarks.md`: Ollama cold
     fill ≈ **14.5 ms/piece** `[MEASURED-REPO]`;
   * (b) **resident RAM** before/after loading the model + 200 vectors (RSS);
   * (c) **cold start** — JVM start → first vector, and ORT session creation;
   * (d) **storage/ANN cost** — observed sidecar bytes per vector and the ANN
     build time at 384 vs 768 dims (expect ≈½ the bytes and the dot-product cost);
   * (e) **retrieval proxy** — mean top-10 neighbour **overlap/Jaccard** of each
     backend against (B) over the 20 queries. A crude agreement number, **not** a
     leaderboard score.
4. **Reject the candidate if** (pre-registered):
   * (e) agreement@10 vs current nomic falls below **0.6** mean overlap — too
     different to be a drop-in;
   * (a) p50 latency is worse than **2×** the Ollama baseline;
   * (b) RSS exceeds a fixed budget (e.g. 1 GB for default + one lazy model);
   * (d) the dimension is not actually 384 as declared;
   * or the "one native dep" claim breaks: after `clojure -P`, embedding must
     work with the network off.

### 8.1 Experiment results — measured 2026-10-05

`[MEASURED-EXP]` marks numbers from this run (the methodology's `[ARITHMETIC]`/
`[INFERENCE]` labels are unchanged for everything still derived).

**Setup.** AMD Ryzen 5 9600X (6c/12t), 30 GiB RAM, OpenJDK 17.0.20.1, default
`-Xmx`; a throwaway project, the repo read-only; total run 59 min. Sample: 200
REAL pieces from `target/bench/regrow/cosmos.edn` — the first 200 **non-blank-text**
pieces by sorted topos (the plan said "first 200 by sorted topos"; blank-text
pieces carry no embeddable text) — and 20 queries drawn from their titles;
document cap 2000 chars; ORT `intra_op_num_threads = inter_op_num_threads = 1`
(single-threaded). **Caveat: the machine was shared with another JVM for part of
the run, so these latencies are an upper bound, not a quiet-machine figure.**

**Dependency closure.** Measured and tabulated in §3.2: the minimal stack is
**10 classpath entries / ~58 MB / exactly one native-shipping artifact**, rising
to 2 and 3 native artifacts as DJL modules are added.

**Latency, memory, cold start (single-threaded).**

| Backend | p50 | p95 | mean | session create | JVM→first vector | RSS Δ (cold) | top-1 vs Ollama | Jaccard@10 |
|---|---|---|---|---|---|---|---|---|
| **A** ORT + mxbai int8 (384) | **6.47 ms** | 33.29 | 9.49 | 37 ms | 5.13 s | **+65 MB** | 0.55 | 0.21 |
| **C** ORT + nomic int8 (768) | **43.22 ms** | 197.1 | 64.4 | 159 ms | — | +271 MB | 0.75 | 0.27 |
| **B** live Ollama nomic fp16 | 18.14 ms | — | — | — | — | — | (control) | (control) |
| minimal stack + **pure-Clojure tokenizer** | 10.22 ms | — | — | 135 ms | **1.82 s** | — | — | — |

For the pure-Clojure-tokenizer run: vocab load 36 ms, session create 135 ms,
first embed 286 ms, JVM→first vector 1.82 s. Note the plan's `[MEASURED-REPO]`
baseline of ≈14.5 ms/piece (item 3a) is a **cold-fill** figure from
`mcp-benchmarks.md`, whereas B's 18.14 ms here is a **p50 over the 200-document
sample**; the two are different measurements and both stand. **The sequential
A+C run grew the JVM by +1.36 GB**, so a residency cap is needed (§6.1) — C's
per-model RSS Δ (+271 MB) is the right budget number, not the accumulated
process total. C's doc-vector cosine against B is **0.847**.

**Storage and dot cost (exactly 2.00× at 384 vs 768).**

| Metric | 384 dims | 768 dims | Ratio |
|---|---|---|---|
| EDN text per vector | 4.65 KB | 9.33 KB | 2.00× |
| fp32 per vector | 1.50 KB | 3.00 KB | 2.00× |
| fp64 per vector | 3.00 KB | 6.00 KB | 2.00× |
| cosine dot product | 192.5 ns/op | 379.4 ns/op | 2.02× |

Cross-check against §2.1: the real sidecar
(`target/bench/regrow/cosmos.edn.noema.edn`, `[MEASURED-REPO]`) is 400,368,182 B
for 10,631 vectors = **15.2 KB/vector including the ANN and lexical payloads**;
the per-vector figures above are vector text only, so both hold.

**Cross-backend controls (the honesty section).**

* nomic int8 ONNX vs nomic fp16 ONNX, doc-vector cosine **0.962**;
* nomic fp16 ONNX vs Ollama, doc-vector cosine **0.907**;
* mean-pooling **0.907** vs CLS-pooling **0.814** ⇒ **mean pooling is correct**
  for these models.
* **A residual ~0.09 gap between ONNX Runtime and llama.cpp/Ollama on identical
  f16 weights is UNEXPLAINED.** Rule (§2.4): **cross-runtime vector identity must
  never be assumed.**

**Tokenizer port (measured).** A ~90-line pure-Clojure BasicTokenizer+WordPiece
(mirroring DJL's) produced **identical token streams to DJL on 80/80 texts** and
**194/200 (97.0%) identical to HF fast** on the real sample — the PROTOTYPE's
figures, taken before the CJK step was implemented. Its 6 divergences were CJK
(the google-BERT `tokenize_chinese_chars` step absent), emoji (byte-level), and a
soft hyphen U+00AD (DJL keeps it; HF removes Cf/Cc/Cn/Co). **Re-measured later
(`[MEASURED-EXP]`, `docs/GLOSSARY.md`): 199/200 vs DJL and 200/200 vs HF fast**,
now that the CJK step is implemented — the sole divergence being the CJK piece,
where DJL lacks that step (§7.1a). Emoji/`Co`/`Cn` remain documented capability
gaps that this 200-piece sample does not exercise. Cost of the port: **+~3.7 ms/piece** vs the native tokenizer, no native init, no
network. The native binding's one-time HF tokenizer init was **4.06 s when a
network was present** (13 ms second load) — an operational wart.

### 8.2 Verdicts against the pre-registered rejection tests

| Pre-registered test (§8, item 4) | Verdict |
|---|---|
| (e) agreement@10 vs current nomic ≥ **0.6** | **FAILED as written** — A 0.210, C 0.270. **But the same-model control** (nomic int8 ONNX vs nomic fp16 Ollama) also scores **0.270**, so the metric's ceiling on this harness is a runtime+precision swap, not 1.0; the 1%-perturbation noise floor is **0.991**, i.e. not tie noise. **The metric was wrong, not the candidate**; the correct control is doc-vector cosine (0.847 / 0.907 / 0.962 above). |
| (a) p50 latency ≤ **2×** the Ollama baseline | **A PASS** (6.47 ms — 2.8× *faster* than B's 18.14 ms); **C FAIL** (43.22 ms — 2.4× slower, worse than the 2× bound). |
| (b) RSS within budget (1 GB) | **A PASS** (+65 MB); C passes cold (+271 MB), but the sequential run's **+1.36 GB** needs a residency cap. |
| (d) dimension is actually 384 as declared | **PASS** (A 384, C 768). |
| "one native dep" holds; embedding works offline after `clojure -P` | **PASS** for A, C and the minimal stack — with a dead network namespace (curl and HF Hub unreachable) the run was indistinguishable from the networked one (9.97 vs 10.22 ms p50); no Python, no network. |

### 8.3 THE TRAP — the token budget comes from policy, not tokenizer defaults

`mxbai-embed-xsmall-v1/tokenizer.json` pins truncation `max_length=128` **and**
`padding Fixed 128`. A tokenizer that honours the pinned config **silently
truncates a 2000-character document to 128 tokens** unless `maxLength` is passed
explicitly — and that made the backend look *faster and leaner* (p95 33.3 → 7.7 ms;
absolute process RSS 959 → 650 MB, a different figure from the **Δ** +65 MB in
§8.1) precisely by discarding content it should have embedded.
**Rule: the token budget must come from an explicit policy derived from the
pinned config, never from the tokenizer's own defaults.** (`max_tokens` is
already a member of the §5 config digest, so a policy change is a new pin.)

### 8.4 Could not measure — recorded gaps

* **Retrieval quality against ground truth** — the sample carries no labels, so
  only latency, throughput and agreement were measurable. The Dokimasia qrels
  harness now in flight is exactly what fixes this; **the 384-vs-768 choice
  should be settled on qrels before committing to a re-embed.** **DONE at the
  MODEL level (§10):** the candidate models are now scored against BEIR qrels
  (scifact/nfcorpus) with `knowledgebase.dokimasia`; what remains unmeasured is
  the repo's own end-to-end serving path (MCP/cosmos/ingest/ANN).
* The **llama.cpp JVM binding** (skipped to avoid a 76 MB artifact), so §7's
  "weight parity" fallback remains unmeasured here.
* The **repo's HNSW build time** (dot ns/op and brute-force kNN were used as the
  O(d) proxy).
* **Simultaneous multi-model residency** (only the sequential A+C accumulation
  was observed).
* The **root cause** of the ONNX-vs-llama.cpp ~0.09 gap.
* **int8's effect on retrieval *quality*** (only int8-vs-fp16 doc cosine 0.962
  was measured).

## 9. Open questions, risks, and unverified claims

**Licence.**
* The project's own `LICENSE` is undecided; every surveyed model is MIT or
  Apache-2.0, so no non-commercial trap exists *among these candidates* — but
  most repos ship no LICENSE file, only a card tag (§2.2). Get an explicit
  statement before shipping. `smile-core` is GPL-3.0 if that library is ever
  reconsidered.
* Fetch-and-verify: bundling (or fetching) a 24–137 MB artifact raises its own
  provenance question; the pin (§5) is the answer, but who hosts it is open.

**Tokenizer / native gotchas.**
* Pure-Java WordPiece parity with HF fast tokenizers is **not vendor-guaranteed**
  `[INFERENCE]` — and the experiment **measured** the residual: the prototype
  80/80 identical to DJL and 194/200 (97.0%) identical to HF fast on the real
  sample (six divergences in CJK/emoji/soft-hyphen territory), **re-measured
  later at 199/200 vs DJL and 200/200 vs HF fast** once the CJK step landed
  (§7.1a, §8.1). Validate token ids for any Unicode-heavy corpus.
* **Tokenizer config can silently truncate** — the mxbai pinned config's
  `max_length=128` is a trap that masquerades as a speed win (§8.3). Never take
  the token budget from tokenizer defaults.
* `multilingual-e5-small` needs a second native (Unigram); pure-Java does not
  cover it.
* ORT 1.30.0 has no macOS-x64 native; llama.cpp's maintained core covers it but
  its aggregator artifact (5.2.0) is not yet on Central.
* DJL ONNX engine pins ORT 1.21.1 (older) unless you override it. DJL's
  tokenizer needs no second native once `net.java.dev.jna:jna` is excluded
  (§3.2).

**Model quality.**
* No published MTEB-style number compares `mxbai-embed-xsmall-v1` or
  `bge-small-en-v1.5` to nomic on *this repo's* payload mix; the experiment's
  agreement proxy (§8.1) is not a quality score, and the qrels comparison (§10)
  now supplies the ground-truth scores — still on BEIR English short text, not on
  this repo's code/JSON/books mix (§10.5).
* ONNX **int8** quality is now quantified twice: int8-vs-fp16 doc cosine **0.962**
  (nomic ONNX pair, `[MEASURED-EXP]`) and, on retrieval, **≈−0.011 nDCG@10**
  (§10.3). The GGUF card's per-quant MSE does not cover the ONNX int8 file.
* Prefix policy can dominate model choice; getting it wrong silently degrades
  retrieval without changing the pin unless prefixes are in the digest.

**Version rot (likely to change).**
* First-order search indices are stale; pin versions by `repo1.maven.org`
  metadata.
* ORT jar size/platform set moves between releases (1.22.0 was 139 MB, 1.30.0 is
  55.6 MB and dropped `osx-x64`).
* `de.kherud:llama` unmaintained; `net.ladenthin:llama` is the live fork but its
  layout is mid-migration (5.1.0 single jar → 5.2.0 platform aggregator, not yet
  released).
* LLM/encoder JVM tooling churns fastest; re-check this doc before committing.

**Explicitly unverified.**
1. Per-platform native classifier list of `nd4j-native` 1.0.0-M2.1 (POM uses
   `${nd4j.backend}` expansion).
2. DJL's PyTorch/llama native downloader URL scheme (only the behaviour is
   documented).
3. Maven Central coordinates for SKaiNET-transformers (all probes 404).
4. Any pretrained-BERT sentence-embedding capability inside DL4J or Tribuo
   (none found).
5. `llamaj.cpp`'s native resolution beyond `LLAMA_CPP_LIB_PATH` and its empty
   classpath fallback.
6. A maintained GGUF set for `snowflake-arctic-embed-s` (only a thin
   third-party Q8_0 was found).
7. `mxbai-embed-xsmall-v1`'s effective 4096-token context under llama.cpp/ORT
   (config says 4096; `tokenizer_config.json` still defaults to 512).

## 10. Ground-truth retrieval quality — the model comparison (BEIR qrels)

`[MEASURED-EXP]` — a SEPARATE session scored the candidate MODELS against real relevance
judgments, in a throwaway scratch project under `/tmp/kbqrels/` with the repo
**read-only** (its only repo dependency is the pure metrics namespace
`knowledgebase.dokimasia`; no repo file was written). It measures the MODELS, not the repo's
serving path. Method: exact brute-force cosine kNN top-100 per model over its own vectors,
scored by `dk/evaluate` (nDCG@10, recall@10, MRR@10, precision@10); 0 queries skipped on both
sets. Documents are capped at 2000 chars (the earlier experiment's policy, NOT a repo
constant) and each model is given an EXPLICIT token budget (mxbai 4096, bge 512, nomic 2048).

| Arm | Runtime · precision | Dim | scifact nDCG@10 | scifact recall@10 | scifact MRR@10 | nfcorpus nDCG@10 | nfcorpus recall@10 | nfcorpus MRR@10 |
|---|---|---|---|---|---|---|---|---|
| **A** `mxbai-embed-xsmall-v1` int8 ONNX | ORT int8 | 384 | 0.6513 | 0.7866 | 0.6108 | 0.3227 | 0.1601 | 0.5133 |
| **C** `bge-small-en-v1.5` fp32 ONNX (CLS) | ORT fp32 | 384 | **0.7201** | 0.8452 | 0.6850 | 0.3414 | 0.1622 | 0.5302 |
| **C8** `bge-small-en-v1.5` int8 ONNX (CLS) | ORT int8 | 384 | 0.7117 | 0.8436 | 0.6748 | 0.3422 | 0.1621 | 0.5289 |
| **D2** `nomic-embed-text-v1.5` fp16 ONNX | ORT fp16 | 768 | 0.7006 | 0.8402 | 0.6639 | **0.3474** | 0.1715 | 0.5319 |
| **D** `nomic-embed-text-v1.5` int8 ONNX | ORT int8 | 768 | 0.6893 | 0.8262 | 0.6538 | 0.3360 | 0.1659 | 0.5279 |
| **B** `nomic-embed-text` via Ollama (as deployed) | Ollama/llama.cpp fp16 | 768 | 0.5236 | 0.6507 | 0.4923 | 0.1825 | 0.0901 | 0.2737 |
| **B2** B + nomic's card `search_*:` prefixes | Ollama fp16 | 768 | 0.4966 | 0.6249 | 0.4624 | 0.1830 | 0.0886 | 0.2796 |
| **Aq** A + mxbai's query instruction | ORT int8 | 384 | 0.6361 | 0.7716 | 0.5995 | — | — | — |
| **Cq** C + bge's query instruction | ORT fp32 | 384 | 0.7127 | 0.8329 | 0.6833 | — | — | — |

The `bge-small-en-v1.5` **int8** ONNX export was measured **subsequently** (the fp32 figures
above were the first run's): **scifact 0.7117 / 0.8436 / 0.6748**, **nfcorpus 0.3422 / 0.1621 /
0.5289**, at 37.1 ms/doc + 2.4 ms/query (scifact) and 42.4 ms/doc + 0.9 ms/query (nfcorpus).
int8-vs-fp32 deltas are **−0.0084** (scifact) and **+0.0008** (nfcorpus) — int8 gives up
nothing measurable, at **33.8 MB instead of 133.1 MB**. **Provenance, because it affects
reproducibility:** BAAI publishes **ONLY fp32** (`onnx/model.onnx`, 133,093,490 B, sha256
`828e1496…`); the int8 used is the **onnx-community** conversion, run **as-is** (not
re-quantized by us), and it is a **SPLIT model** — `onnx/model_quantized.onnx` (413,666 B,
sha256 `4d46eaef91aaa13133a32aafba250a05265c220d1e526797fb55359bfb5a953a`) **requires**
`onnx/model_quantized.onnx_data` (33,393,408 B, sha256
`bf3c4475ba4cac85907418ef34a48dbdfcf628ee91c85415ca6b0c3e70a94cbb`) beside it or the graph
will not load; **33,807,074 B ≈ 33.8 MB** is the true footprint. A single-file alternative
exists (`Xenova/bge-small-en-v1.5`, 34,014,426 B) but is **unmeasured** — not equivalent to
the above. mxbai fp32 was likewise not measured. Datasets: scifact (5,183 docs / 300 judged
queries; ODC-By 1.0 + CC BY 4.0) and nfcorpus (3,633 / 323; academic-use), the same BEIR zips
Dokimasia fetches by sha256.

### 10.1 Verdict

On ground truth, the **384 dimension is fine but `mxbai` is the wrong 384 model.** 768-`nomic`
on the reference ONNX runtime scores nDCG@10 **0.7006 / 0.3474** (fp16; int8 0.6893 / 0.3360),
while 384-`mxbai` int8 scores **0.6513 / 0.3227** — **≈7 % worse than a properly-run 768
nomic on both datasets**, so mxbai does **not** hold up against 768-nomic on quality. It does,
however, beat the incumbent **as actually deployed** (nomic through Ollama, 0.5236 / 0.1825).
And **`bge-small-en-v1.5` at 384 dims** scores **0.7201 / 0.3414** — it **matches or beats
768-nomic on both datasets at half the storage and dot cost** (its 512-token cap is its only
regression vs mxbai's 4096). Derived ratios (nDCG@10):

| comparison | scifact | nfcorpus |
|---|---|---|
| mxbai-384 ÷ nomic fp16 ONNX | 0.930 (**−7.0 %**) | 0.929 (**−7.1 %**) |
| mxbai-384 ÷ nomic int8 ONNX | 0.945 (−5.5 %) | 0.960 (−4.0 %) |
| bge-384 vs nomic fp16 ONNX | **+2.8 %** | −1.7 % |
| bge-384 vs nomic int8 ONNX | +4.5 % | +1.6 % |
| bge-384 vs mxbai-384 | **+10.6 %** | **+5.8 %** |
| bge-384 **int8** vs mxbai-384 **int8** | **+9.3 %** | **+6.0 %** |
| bge-384 **int8** vs nomic fp16 ONNX | **+1.6 %** | −1.5 % (parity at half the dims) |
| mxbai-384 vs incumbent (Ollama raw) | **+24.4 %** | **+76.8 %** |
| nomic ONNX fp16 vs Ollama fp16 (same weights) | 0.7006 vs 0.5236 (**+34 %**) | 0.3474 vs 0.1825 (**+90 %**) |
| int8 ONNX vs fp16 ONNX (precision cost) | −0.0113 | −0.0114 |

### 10.2 The runtime is a first-class QUALITY variable

Identical nomic weights, two runtimes: **Ollama 0.5236 / 0.1825** vs **ONNX fp16
0.7006 / 0.3474** — a ≈0.19 nDCG@10 deficit on scifact. Made exact: scifact
0.7006 − 0.5236 = **0.177**, nfcorpus 0.3474 − 0.1825 = **0.165**. And **int8 ONNX BEATS fp16
Ollama**, which proves **precision is not the driver**: the defect is the runtime. On identical
text, Ollama-fp16 vs ONNX-int8 doc vectors sit at cosine ≈0.89 (n=10: min 0.806, median 0.900,
max 0.944), consistent with §8.1's unexplained ~0.907 residual.

**Consequence, stated plainly: the repo's current serving path (Ollama) is the WEAKEST option
measured.** That retroactively justifies the pinned-identity-includes-runtime rule (§5.1, §8.1,
D2) — a model id that ignored the runtime would have let a `0.52` deployment look like a
`0.70` one.

### 10.3 Precision costs a little; prefixes cost more

- **int8 vs fp16/fp32 costs ≤ 0.011 nDCG@10 and effectively nothing for bge.** nomic-768:
  int8 0.6893 vs fp16 0.7006 scifact (**−0.0113**), 0.3360 vs 0.3474 nfcorpus (**−0.0114**).
  bge-384: int8 0.7117 vs fp32 0.7201 scifact (**−0.0084**), 0.3422 vs 0.3414 nfcorpus
  (**+0.0008**). So int8 costs ≤0.011 in the worst case measured and effectively nothing for
  bge — a defensible default, **not a free one**.
- **Prefixes HURT here.** mxbai with its query instruction 0.6513 → **0.6361**; Ollama nomic
  with the card's `search_*:` prefixes 0.5236 → **0.4966** (nfcorpus ~flat, 0.1825 → 0.1830).
  The report cannot explain the Ollama direction and reports it rather than glossing it. The
  repo's ORT adapter applies **no** prefixes, which this evidence supports; "prefix policy
  deferred" (§7, §9) stands.

### 10.4 Batch shape is not in the identity

An independent validation (HF `tokenizers` 0.23.2 with the exact `tokenizer.json` — pinned
`max_length=128` overridden — + Python `onnxruntime` 1.30.0 + numpy 2.5.1, identical pooling;
`/tmp/kbqrels/validate.py` over `dumpvecs.clj`'s output, 20 scifact docs) reproduces the
Clojure vectors at **cosine 1.0000 for ALL FOUR artifacts** (mxbai int8, nomic int8, bge fp32,
bge int8) when the Python side runs **batched** (as the Clojure side does). Run **single-item**,
the int8 models drift: cos **0.9942–0.9974** (mxbai int8), **0.9819–0.9910** (nomic int8),
**0.9979–0.9987** (bge int8); bge fp32 is **1.0000** either way. That is the shape of a
**quantized-GEMM batch-shape kernel effect, not a pipeline error** — tokenisation, padding/
attention, pooling and the graph are all pinned by the batched 1.0000. The repo's
backend embeds **one text at a time**, so it is self-consistent and its vectors are the
single-item ones; but batch shape is **not** a member of the pinned identity (§5.1) and must
not be assumed to be one.

### 10.5 Caveats (what this does NOT settle)

1. **English short-text only.** BEIR abstracts/queries do not exercise a 4096-token context,
   nor the repo's payload mix (code/JSON/books), nor its graph/transclusion advantage. bge's
   **512-token cap is therefore unmeasured for this repo** — though on BEIR the no-cap arm
   shows the cap does not move scores (mxbai 0.6513 → 0.6522; bge 0.7201 → 0.7200, while bge
   truncates 455/5183 docs).
2. Latency figures in the report are p50 ms/piece, batch-1, ORT single-threaded, upper bounds
   (the machine was shared with peer JVMs); the fp16-ONNX and no-cap arms used 12 threads, so
   their LATENCY is not comparable (their quality is).
3. No repo serving path was exercised; this is model-level evidence only.

### 10.6 The re-embed consequence

Because **runtime AND pooling ride the pinned identity** (§5.1), switching the bundled backend
off the Ollama path invalidates the existing vectors **even at 768 dims** — the pin changes, so
old vectors are not found and are refilled. A re-embed is therefore **unavoidable**, which means
the model choice is **unconstrained by migration cost**: the decision can be made on quality and
cost alone. That is what §7.1a amends — and the maintainer **DECIDED** it on 2026-10-07
(`bge-small-en-v1.5` int8 as the bundled default, mxbai int8 as the supported long-context
alternative), the two backend preconditions having since been met in
`src/clojure/knowledgebase/transport/ort.clj`.

### 10.7 The 512-token ceiling is unmeasured, and BEIR cannot measure it

This is the decision's live risk, and it is worth its own subsection because the numbers above
quietly cannot see it.

**Document lengths (chars of `title "\n" text`, the same doc-text policy the harness used):**

| dataset | n | min | p50 | p90 | p99 | max | >2000 | >8000 |
|---|---|---|---|---|---|---|---|---|
| scifact | 5,183 | 221 | 1,426 | 2,124 | 3,163 | 10,127 | 743 | 2 |
| nfcorpus | 3,633 | 123 | 1,615 | 2,123 | 2,959 | 10,090 | 546 | 2 |

**Maximum content tokens observed over the whole scifact corpus (no-cap arm) is 1,937** — BELOW
nomic's 2048 window and mxbai's 4096 — so **only bge's 512-token ceiling ever binds** on these
datasets. Relaxing the char cap 2000 → 8000 → none does not move any score: mxbai 0.6513 →
**0.6521** (cap 8000) → **0.6522** (no cap), bge fp32 0.7201 → **0.7200** (no cap) — even though
bge's own 512-token truncation jumps **148 → 455 of 5,183** docs. (Honest scope: the 8000-char
arm completed ONLY for mxbai; the bge/nomic 8000-char arms were interrupted and are marked NOT
RUN in the report — so the evidence is the 2000-vs-none pair plus mxbai's 8000 point.)

**Consequence: BEIR cannot settle the cap risk for this repo.** Both sets are abstract-shaped
and English, and the axis where mxbai's 4096-token context could beat bge's 512 is exactly the
axis they do not exercise. That axis is live here: the production corpus contains payloads far
beyond every ceiling — §8.1 records **26 payloads over 12,000 chars, the largest 171,209 chars**
(a `:code` payload) — so long, symbol-dense pieces are the case BEIR does not represent.

**The experiment that would settle it is RUNNING, not answered:** a **graded query set over the
repo's own real pieces** (per-piece qrels, or a defensible proxy), scored per model with
**per-model truncation counts** and the char/token policy recorded — enough to answer "does
bge's 512-token ceiling cost more than ≈0.01–0.02 nDCG@10 relative to mxbai-4096 (or
nomic-768)?" Until it reports, the long-context question stays **open** and no result is
claimed here — the 2026-10-07 decision (§7.1a) therefore keeps mxbai supported as the
long-context alternative rather than retiring it.

**And it need not be either/or.** A multi-model registry serves several pinned ids at once: the
SPI keys every vector per pinned id (§5.2, §6.1) and `kb_stats` advertises `:models`
(`docs/MCP.md`), so the DEFAULT model and the model chosen for long/symbol-dense payloads can
differ without a change to the identity scheme.
