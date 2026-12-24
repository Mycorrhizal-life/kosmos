(ns knowledgebase.transport.ort
  "The BUNDLED in-process embedding backend: ONNX Runtime + the pure-Clojure
  WordPiece tokenizer. ADAPTER — this namespace owns the file and native I/O;
  `knowledgebase.embedding` (the SPI) and `knowledgebase.embedding.wordpiece`
  (the tokenizer) stay pure.

  Decision record: docs/research/embedding-backends.md §7/§7.1a/§10 (ONNX
  Runtime 1.30.0, MIT, one artifact carrying its own CPU natives for linux-x64 /
  linux-aarch64 / osx-aarch64 / win-x64 — **there is NO macOS-x64 native**, and
  no win-arm64; no system install, offline after `clojure -P`).

  ## The model decision — DECIDED 2026-10-07

  `bge-small-en-v1.5` int8 (384 dims, CLS pooling, 512-token ceiling) is the
  RECOMMENDED BUNDLED DEFAULT. `mxbai-embed-xsmall-v1` int8 stays SUPPORTED and
  is the documented ALTERNATIVE for long / symbol-dense payloads (4096-token
  context). Both are selected by the same directory, so a deployment may declare
  either or both; the pick is POLICY, not code.

  **THE DEFAULT IS NOW CODE (2026-10-16).** The maintainer decided that the
  bundled backend must not be opt-in by environment: `default-model-dir`
  resolves `KB_EMBED_ONNX_MODEL_DIR` when set, else the PROVISIONER'S
  CONVENTIONAL CACHE DIRECTORY (`$KB_EMBED_MODEL_CACHE` or
  `~/.cache/kb-embed-models`, then `bge-small-en-v1.5-int8`) WHEN THAT DIRECTORY
  EXISTS, else nil — so a plain boot on a provisioned machine embeds in-process
  with no env vars and no network, and a machine with nothing provisioned
  behaves EXACTLY as before (Ollama alone, no new failure). `KB_EMBED_ONNX=0`
  opts out of the conventional default; an explicit model dir always wins over
  the opt-out because naming a dir is itself the explicit act. Both the constant
  (`default-model-dir-name`) and the resolution are documented next to it;
  `scripts/kb_embed_provision.clj` writes exactly that directory.

  The backend is MODEL-AGNOSTIC: the graph's tensor names, the pooling rule and
  the token budget are all POLICY members resolved from the model directory, so
  a new or different BERT-family export needs a directory and an
  `embedding.edn`, never a code change.

  ## The model directory

  `KB_EMBED_ONNX_MODEL_DIR` points at a directory holding the weights and the
  tokenizer vocabulary; nothing is downloaded and nothing is probed on the
  network at boot (and when it is unset, the conventional cache directory is
  used if it exists — see the default note above):

      <dir>/model.onnx          the ONNX weights (`:weights-file`)
      <dir>/model.onnx_data     optional EXTERNAL TENSOR DATA (split exports)
      <dir>/vocab.txt           the BERT WordPiece vocabulary (`:vocab-file`)
      <dir>/config.json         optional: `:dim`/`:context` fall back to it
      <dir>/embedding.edn       optional: the EXPLICIT policy (below)

  ## The policy — graph I/O included

  (The values shown are the mxbai-preserving DEFAULTS, so an existing mxbai
  directory needs no new members; a bge directory overrides `:pooling`,
  `:output`, `:token-type-ids` and `:weights-file` — see its recipe below.)

      {:name                 \"mxbai-embed-xsmall-v1\"
       :max-tokens           512              ; REQUIRED, total incl. [CLS]/[SEP]
       :pooling              :mean            ; :mean | :cls
       :normalize            :l2
       :input-ids            \"input_ids\"      ; the graph's INPUT tensor names
       :attention-mask       \"attention_mask\"
       :token-type-ids       nil              ; e.g. \"token_type_ids\" -> fed zeros
       :output               \"token_embeddings\" ; the token-level hidden states
       :weights-file         \"model.onnx\"
       :vocab-file           \"vocab.txt\"
       :weights-sha256       \"952f996d…\"
       :vocab-sha256         \"07eced37…\"
       :external-data-file   nil              ; defaults to <weights-file>_data
       :external-data-sha256 nil}

  Precedence is `opts` > environment (`KB_EMBED_ONNX_NAME`, `_MAX_TOKENS`,
  `_WEIGHTS_SHA256`, `_VOCAB_SHA256`, `_INPUT_IDS`, `_ATTENTION_MASK`,
  `_OUTPUT`, `_TOKEN_TYPE_IDS`, `_EXTERNAL_DATA_FILE`,
  `_EXTERNAL_DATA_SHA256`) > `<dir>/embedding.edn` > derived from
  `config.json`. Every member is resolved ONCE, so the capability, the pin and
  the tensors actually fed can never disagree about what was loaded.

  The graph's declared I/O is VERIFIED against those names when the backend
  LOADS — the ORT session is opened there and then, so a declared name the
  graph does not have, an `:output` the graph does not expose, a graph input
  this policy does not feed, or two roles sharing one name all refuse AT BOOT
  with `:graph-io-mismatch`, naming expected vs found and listing the session's
  own input/output names. ORT-optional (initializer-backed) inputs are NOT
  distinguished, so such an export is refused rather than half-fed. This is
  deliberately load-time: the MCP layer DEGRADES a semantic search to flagged
  lexical when an embedding call throws, so a deferred graph-I/O error would
  look like a backend outage on every query instead of a wrong policy at boot.

  ## Split exports: the external tensor data IS part of the weights

  An export may keep its tensors in `<weights-file>_data` (auto-detected, or
  named by `:external-data-file`). The graph will not load without it, so it is
  verified like any artifact (`:digest-mismatch`, `:artifact :external-data`)
  and it rides the PIN: for a split export the `weights` member is the
  composite `sha256(\"onnx|<onnx-sha256>|data|<data-sha256>\")` (see
  `weights-identity`). A single-file export keeps the plain file sha256 as its
  `weights` member, so mxbai's pinned id is BYTE-IDENTICAL to what it was
  before split support existed.

  ## Pooling and normalisation

  `:mean` — masked mean over the token axis; `:cls` — the first token of the
  first sequence (the `[CLS]` position). Both are L2-normalised afterwards, and
  both are VERIFIED against the export's own `sentence_embedding` output:
  mxbai's equals our mean pooling (cosine 1.0000000000000002; the export does
  NOT normalise it, norm 5.98) and bge's equals our CLS pooling (cosine
  1.0000000000000004, already normalised). `:pooling` is a member of the pinned
  id, so `:mean` and `:cls` on the same artifacts are different pins. Pooling
  is POLICY, never auto-detected from `1_Pooling/config.json`: a directory
  without an `embedding.edn` gets the mxbai-preserving default (`:mean`), so a
  CLS-pooled export pointed at the env var without a policy file would pool
  WRONGLY — always ship an `embedding.edn`.

  ## The token budget comes from policy, never from the tokenizer

  `:max-tokens` is REQUIRED (policy file, env or opts) and is the TOTAL
  sequence length including `[CLS]`/`[SEP]`. **There is no default,
  deliberately**: mxbai's pinned `tokenizer.json` declares `max_length=128`
  and `padding Fixed 128`, and a tokenizer honouring those silently truncates a
  long document — which made the backend look faster and leaner (p95 33.3 →
  7.7 ms, RSS 959 → 650 MB) precisely by discarding content it should have
  embedded (docs/research/embedding-backends.md §8.3).
  `embedding/token-budget` enforces the same discipline on the capability side.

  For bge the 512 budget is its model's own ceiling (verified: the graph runs
  sequences 1…512 and fails at 513, `position_embeddings/Gather` bound), and it
  is POLICY with provenance, not a measured optimum: on BEIR the observed
  content length never makes it bind (scifact's longest query is 1937 tokens,
  and raising the character cap 2000 → 8000 → none moves scores — mxbai
  0.6513 → 0.6521 → 0.6522, bge-fp32 0.7201 → 0.7200 — even though bge's
  512-token truncation jumps 148 → 455 of 5183 documents).

  ## What this backend does NOT do (honest limits)

  * **Batch shape is not in the pin.** This backend always embeds ONE text at a
    time, so it is self-consistent, but int8 inference is batch-shape sensitive
    in general (measured elsewhere: batched vs single-item int8 drift ≈0.006–
    0.018 cosine).
  * **Graph tensor names are not in the pin** either (the SPI's canonical
    string has no field for them). The graph validation makes a WRONG name
    refuse rather than silently read a different tensor; a model exposing two
    token-level outputs (say both `last_hidden_state` and `token_embeddings`)
    could still be re-pointed by policy without re-pinning.
  * Instruction prefixes are NOT applied: the SPI's `embed` has no
    query/document role, so a prefix policy would be a lie. Deliberately
    deferred (needs an SPI + policy change).
  * Single-threaded ORT (intra=inter=1), matching the measured experiment;
    thread count is not a member of the canonical string.
  * Cross-runtime vector identity is NEVER assumed (the measured
    ONNX-vs-Ollama gap is ~0.09 cosine on identical weights), which is why
    `:runtime :onnxruntime` rides the pin.

  ## Fetch recipe — the RECOMMENDED BUNDLED DEFAULT: bge-small-en-v1.5 int8

  Ground-truth BEIR qrels (§10) put bge-384 int8 at **0.7117 / 0.3422** and fp32
  at 0.7201 / 0.3414 (nDCG@10, scifact / nfcorpus), against mxbai-384 int8
  **0.6513 / 0.3227** and 768-dim nomic int8 0.6893 / 0.3360 — at 384 dims the
  decided default is bge. Its one regression against mxbai is CONTEXT (512
  tokens vs 4096), and BEIR could not settle that for this repo's payload mix:
  a measurement over the repo's own pieces is IN FLIGHT, not answered (§10.7).

  **The int8 export is onnx-community's conversion, not BAAI's** (BAAI's repo
  publishes only fp32, `onnx/model.onnx`, 133,093,490 B, sha256
  `828e1496d7fabb79cfa4dcd84fa38625c0d3d21da474a00f08db0f559940cf35`). It is a
  SPLIT model: `model_quantized.onnx` references `model_quantized.onnx_data` by
  that relative name, so BOTH files must keep their hub names — a rename breaks
  loading, not merely the digest check — and BOTH digests must be pinned. It is
  run AS-IS, never re-quantised here.

      D=target/bench/models/bge-small-en-v1.5-int8 && mkdir -p $D && cd $D
      B=https://huggingface.co/onnx-community/bge-small-en-v1.5-ONNX/resolve/main
      curl -sL -o model_quantized.onnx      $B/onnx/model_quantized.onnx
      curl -sL -o model_quantized.onnx_data $B/onnx/model_quantized.onnx_data
      curl -sL -o vocab.txt \\
        https://huggingface.co/BAAI/bge-small-en-v1.5/resolve/main/vocab.txt
      curl -sL -o config.json $B/config.json
      sha256sum model_quantized.onnx model_quantized.onnx_data vocab.txt
      # 4d46eaef91aaa13133a32aafba250a05265c220d1e526797fb55359bfb5a953a  model_quantized.onnx       (413,666 B)
      # bf3c4475ba4cac85907418ef34a48dbdfcf628ee91c85415ca6b0c3e70a94cbb  model_quantized.onnx_data  (33,393,408 B)
      # 07eced375cec144d27c900241f3e339478dec958f92fddbc551f295c992038a3  vocab.txt                  (231,508 B)
      # total on disk 33,807,074 B ≈ 33.8 MB; vocab.txt is byte-identical to
      # mxbai's (both are bert-base-uncased's 30,522-token vocabulary)

  and its `embedding.edn` — these are the names the export ACTUALLY declares,
  read off the graph, not assumed:

      {:name                 \"bge-small-en-v1.5\"
       :dim                  384
       :max-tokens           512
       :pooling              :cls
       :token-type-ids       \"token_type_ids\"
       :output               \"last_hidden_state\"
       :weights-file         \"model_quantized.onnx\"
       :weights-sha256       \"4d46eaef…\"
       :vocab-sha256         \"07eced37…\"
       :external-data-file   \"model_quantized.onnx_data\"
       :external-data-sha256 \"bf3c4475…\"}

  (`config.json` gives `hidden_size` 384 and `max_position_embeddings` 512, and
  the graph enforces exactly that — see the budget section; `type_vocab_size` 2
  is why the export needs `token_type_ids` fed zeros — it refuses to run without
  it. The export's outputs are `last_hidden_state` and `sentence_embedding`; the
  single-file `Xenova/bge-small-en-v1.5` int8 (34,014,426 B) is UNMEASURED and
  is NOT this path.)

  The SPLIT pin: the two files are pinned as ONE composite `weights` member —
  `sha256(\"onnx|4d46eaef…|data|bf3c4475…\")` =
  `da55da7b73573263281e4f615ad59e10a32d292e7329e526ba6e04cdb6e51293` — because
  33.4 of the 33.8 MB is the external data, so pinning only the 413 KB graph
  would let the weights drift unpinned. Both raw digests ride beside it in the
  capability (`:graph-sha256`, `:external-data-sha256`), and putting them in
  `:weights-sha256` / `:external-data-sha256` (or the matching env vars) makes
  the digest the FETCH CHECK: a different artifact is refused, naming expected
  and found. bge's pinned id under this policy is
  `bge-small-en-v1.5@512990a633a04e48824e7d1d7654e2904d178dc3f622091ef2df38d56cf64f62`;
  pooling the SAME artifacts `:mean` instead gives
  `bge-small-en-v1.5@97428e96aabfe7ab44766947eba1617ae21267e4e1de5746b6a8f6600740e4c7`.

  ## Fetch recipe — the DOCUMENTED ALTERNATIVE: mxbai-embed-xsmall-v1 int8

  Supported and unchanged — the same 24,448,010 B artifact and the same digests
  this backend shipped with. It is the 384-dim sibling with a **4096-token
  context**, i.e. the pick for long or symbol-dense payloads, where bge's
  512-token ceiling is the one axis still open (§10.7).

      D=target/bench/models/mxbai-embed-xsmall-v1 && mkdir -p $D && cd $D
      curl -sL -o model.onnx \\
        https://huggingface.co/mixedbread-ai/mxbai-embed-xsmall-v1/resolve/main/onnx/model_quantized.onnx
      curl -sL -o vocab.txt \\
        https://huggingface.co/mixedbread-ai/mxbai-embed-xsmall-v1/resolve/main/vocab.txt
      sha256sum model.onnx vocab.txt
      # 952f996d8cf46c311ee8654a750fa942b71c8b94aabe69d043dbb2bcaff5528e  model.onnx  (24,448,010 B)
      # 07eced375cec144d27c900241f3e339478dec958f92fddbc551f295c992038a3  vocab.txt   (231,508 B)

  with `{:name \"mxbai-embed-xsmall-v1\" :max-tokens 512 :weights-sha256 …
  :vocab-sha256 …}` in `embedding.edn` — `:pooling :mean`, `:output
  \"token_embeddings\"` and the `input_ids`/`attention_mask` names are the
  defaults, so nothing else is needed. Its pinned id is UNCHANGED:
  `mxbai-embed-xsmall-v1@e7b8f69a1b60409e860ec0183569852ccf37144f8ed18982a16a28013a80c576`
  — a single-file export keeps the plain file digest as its `weights` member, so
  split-export support did not move it and cached vectors under that pin stay
  valid. `onnx/model_int8.onnx` is the same bytes / same digest in that repo —
  either URL works.

  ## Re-embedding is the DESIGNED consequence, not a surprise

  Runtime and pooling are members of the pinned identity, so moving off the
  deployed Ollama/nomic path to this backend yields a NEW pin: existing cached
  vectors are simply NOT FOUND and are refilled, never silently reused. The
  corpus's current vectors came from Ollama (llama.cpp), which is exactly the
  cross-runtime case the pin exists to catch — identical weights on the two
  runtimes measure ~0.90 cosine on the same text (§8.1/§10.2), and the runtime
  swap alone is worth ~0.19 nDCG@10 (§10.2). Switching between bge and mxbai is
  a re-embed too."
  (:require [cheshire.core :as json]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [knowledgebase.embedding :as embedding]
            [knowledgebase.embedding.wordpiece :as wordpiece]
            [knowledgebase.store.config :as config]
            [knowledgebase.topos :as topos])
  (:import [ai.onnxruntime OnnxTensor OrtEnvironment OrtSession OrtSession$SessionOptions]
           [java.io File InputStream]
           [java.nio LongBuffer]
           [java.security MessageDigest]
           [java.util Collections]))

;; --- hashing -----------------------------------------------------------------

(defn sha256-file
  "The hex SHA-256 of a file's bytes, streamed (a 33 MB weight file is never
  held whole). This is the identity member, so it is computed at LOAD time."
  [path]
  (let [md  (MessageDigest/getInstance "SHA-256")
        buf (byte-array 65536)]
    (with-open [^InputStream in (io/input-stream path)]
      (loop []
        (let [n (.read in buf)]
          (when (pos? n)
            (.update md buf 0 n)
            (recur)))))
    (apply str (map #(format "%02x" %) (.digest md)))))

(defn weights-identity
  "The `weights` member of the pinned id. For a SINGLE-FILE export this is the
  file's sha256 — exactly the value it has always been. For a SPLIT export (an
  `.onnx` plus its external tensor data) it is the composite
  `sha256(\"onnx|<onnx-sha256>|data|<data-sha256>\")`, because BOTH files ARE
  the weights: a change to either must yield a NEW pin, so stale vectors are
  not found rather than silently wrong."
  [onnx-sha256 external-data-sha256]
  (if external-data-sha256
    (topos/of (str "onnx|" onnx-sha256 "|data|" external-data-sha256))
    onnx-sha256))

;; --- config surface ----------------------------------------------------------

;; --- which model a boot uses: the conventional provisioned cache -------------
;;
;; F2c1 DEFAULT (2026-10-16, maintainer decision): the bundled backend is the
;; DEFAULT when the provisioner's cache holds a model, so a plain boot embeds
;; in-process with no env vars and no network. Precedence, in full:
;;
;;   KB_EMBED_ONNX_MODEL_DIR      an EXPLICIT dir always wins — including over
;;                                the opt-out, because naming a dir IS the
;;                                explicit act of enabling the backend
;;   KB_EMBED_ONNX=0|false|no|off opts OUT of the conventional default (the
;;                                documented way to keep the pre-default
;;                                Ollama-only behaviour on a provisioned machine)
;;   <cache-root>/<name>          used when that directory EXISTS
;;   otherwise                    nil — today's behaviour exactly: no bundled
;;                                backend, the Ollama registry alone, no new
;;                                failure and no new network call
;;
;; `<cache-root>` is `KB_EMBED_MODEL_CACHE` or `~/.cache/kb-embed-models` — the
;; same root `scripts/kb_embed_provision.clj` writes to, and `<name>` is its
;; `:dir-name` for the RECOMMENDED BUNDLED DEFAULT (bge-small-en-v1.5 int8).
;; That single constant is the only coupling between the two namespaces.
;;
;; A directory that EXISTS but is not provisioned is NOT "absent": it resolves
;; and then refuses loudly at load (artifact digest, token budget, graph I/O),
;; which is what the pinned digests are for.

(def cache-root-name
  "The conventional cache root: `KB_EMBED_MODEL_CACHE`, else
  `~/.cache/kb-embed-models` (the provisioner's own default)."
  "~/.cache/kb-embed-models")

(def default-model-dir-name
  "The conventional model DIRECTORY name under the cache root — the provisioner's
  `:dir-name` for the decided bundled default (`bge-small-en-v1.5` int8, 384
  dims, CLS pooling, 512-token ceiling; docs/research/embedding-backends.md
  §7.1a). Change this only together with scripts/kb_embed_provision.clj."
  "bge-small-en-v1.5-int8")

(defn cache-root
  "The provisioner's cache root. 0-arity reads the environment."
  ([] (cache-root (System/getenv) (System/getProperty "user.home")))
  ([env home]
   (let [override (get env "KB_EMBED_MODEL_CACHE")]
     (if (and (string? override) (not (str/blank? override)))
       override
       (str home "/.cache/kb-embed-models")))))

(defn conventional-model-dir
  "The conventional provisioned model directory, whether or not it exists.
  0-arity reads the environment."
  ([] (conventional-model-dir (System/getenv) (System/getProperty "user.home")))
  ([env home] (str (cache-root env home) "/" default-model-dir-name)))

(defn bundled-opt-out?
  "True for `KB_EMBED_ONNX=0|false|no|off`: keep the pre-default behaviour (the
  Ollama registry alone) even when a model is provisioned under the cache root.
  An explicit `KB_EMBED_ONNX_MODEL_DIR` still wins over this — see
  `resolve-model-dir`."
  [env]
  (contains? #{"0" "false" "no" "off"}
             (str/lower-case (str/trim (str (or (get env "KB_EMBED_ONNX") ""))))))

(defn resolve-model-dir
  "PURE resolution of the model directory a boot uses, in the precedence order
  documented above the constant block. `exists?` is injected (path -> boolean)
  so the resolution is testable without touching a filesystem.

  The ORDER is `store.config/layered`'s, the same skeleton the koine registry
  and the vector tier use; what stays specific here is the opt-out spelling
  (`KB_EMBED_ONNX=0`) and the existence gate on the conventional directory."
  [env home exists?]
  (:value
   (config/layered
    [{:kind :kb-embed-onnx-model-dir :value (get env "KB_EMBED_ONNX_MODEL_DIR")}
     (when-not (bundled-opt-out? env)
       {:kind :conventional-cache
        :value (conventional-model-dir env home)
        :accept exists?})])))

(defn cache-root-miss
  "PURE. The failed EXPLICIT intent a boot should report: `KB_EMBED_MODEL_CACHE`
  is set and its conventional model directory is absent. nil = nothing to
  report — no cache root configured, the opt-out is deliberate, an explicit
  `KB_EMBED_ONNX_MODEL_DIR` wins anyway, or the configured root RESOLVED."
  [env home exists?]
  (let [override (get env "KB_EMBED_MODEL_CACHE")
        explicit (get env "KB_EMBED_ONNX_MODEL_DIR")]
    (when (and (string? override) (not (str/blank? override)))
      (let [d (conventional-model-dir env home)]
        (when-not (or (exists? d)
                      (and (string? explicit) (not (str/blank? explicit)))
                      (bundled-opt-out? env))
          d)))))

(def ^:private cache-root-advice
  "One line, and ONLY when an explicit intent failed — this is the remedy for a
  daemon/service account whose home never ran the provisioner (the conventional
  default resolves under the PROCESS USER's home, and not finding it is
  otherwise silent)."
  (str "kb: KB_EMBED_MODEL_CACHE is set but holds no provisioned model — semantic "
       "search falls back to the Ollama backend; run scripts/kb_embed_provision.clj "
       "(or point KB_EMBED_MODEL_CACHE at the directory that was provisioned), or set "
       "KB_EMBED_ONNX=0 to silence this deliberately"))

(defn- warn-cache-root-miss!
  [env home exists?]
  (when-let [d (cache-root-miss env home exists?)]
    (binding [*out* *err*]
      (println (str cache-root-advice " [" d "]")))))

(defn default-model-dir
  "The model directory a plain boot uses: `KB_EMBED_ONNX_MODEL_DIR` when set,
  else the conventional provisioned cache directory when it exists, else nil
  (the bundled backend is simply not available — Ollama only, exactly as
  before the default landed).

  The 3-arity takes the environment, the home and the existence test explicitly
  (the same seam `resolve-model-dir` uses) so the resolution AND the one-warning
  behaviour are testable without touching a process environment. It prints ONE
  stderr line when an explicit `KB_EMBED_MODEL_CACHE` failed to resolve; the
  no-config dev/CI boot and the deliberate opt-out stay silent."
  ([] (default-model-dir (System/getenv) (System/getProperty "user.home")
                         (fn [d] (.isDirectory (io/file d)))))
  ([env home exists?]
   (let [d (resolve-model-dir env home exists?)]
     (warn-cache-root-miss! env home exists?)
     d)))

(def ^:private env-vars
  "Environment overrides, one per policy member. Graph I/O included, so a new
  export can be wired without writing a policy file."
  {"KB_EMBED_ONNX_NAME"                 :name
   "KB_EMBED_ONNX_MAX_TOKENS"           :max-tokens
   "KB_EMBED_ONNX_WEIGHTS_SHA256"       :weights-sha256
   "KB_EMBED_ONNX_VOCAB_SHA256"         :vocab-sha256
   "KB_EMBED_ONNX_WEIGHTS_FILE"         :weights-file
   "KB_EMBED_ONNX_VOCAB_FILE"           :vocab-file
   "KB_EMBED_ONNX_INPUT_IDS"            :input-ids
   "KB_EMBED_ONNX_ATTENTION_MASK"       :attention-mask
   "KB_EMBED_ONNX_OUTPUT"               :output
   "KB_EMBED_ONNX_TOKEN_TYPE_IDS"       :token-type-ids
   "KB_EMBED_ONNX_EXTERNAL_DATA_FILE"   :external-data-file
   "KB_EMBED_ONNX_EXTERNAL_DATA_SHA256" :external-data-sha256})

(defn- env-policy []
  (reduce-kv (fn [m env k]
               (if-some [v (System/getenv env)]
                 (assoc m k (if (= k :max-tokens) (parse-long v) v))
                 m))
             {}
             env-vars))

(defn- policy-file [dir]
  (let [f (io/file dir "embedding.edn")]
    (when (.isFile f)
      (let [p (edn/read-string (slurp f))]
        (when-not (map? p)
          (throw (ex-info "embedding.edn must hold a map" {:path (str f) :read p})))
        p))))

(defn- model-config [dir]
  (let [f (io/file dir "config.json")]
    (when (.isFile f)
      (try (json/parse-string (slurp f) true)
           (catch Exception e
             (throw (ex-info "config.json is not valid JSON"
                             {:path (str f)} e)))))))

;; --- refusals ----------------------------------------------------------------

(defn- refuse [msg data]
  (throw (ex-info msg data)))

(defn- file-in [dir name]
  (let [f (io/file dir name)]
    (when-not (.isFile f)
      (refuse (str "model artifact is missing from the model directory: " (str f))
              {:reason :artifact-missing :path (str f) :model-dir (str dir)}))
    f))

(defn- check-digest [what ^File f expected]
  (let [found (sha256-file f)]
    (when (and expected (not= expected found))
      (refuse (str "model artifact digest mismatch (" (name what) " " (str f) "): expected "
                   expected " but found " found)
              {:reason :digest-mismatch
               :artifact what
               :path (str f)
               :expected expected
               :found found}))
    found))

;; --- policy resolution -------------------------------------------------------

(def ^:private policy-keys
  [:name :max-tokens :dim :context :weights-sha256 :vocab-sha256
   :weights-file :vocab-file :pooling :normalize
   :input-ids :attention-mask :output :token-type-ids
   :external-data-file :external-data-sha256
   ;; the measured top-1 floor for the `no confident match` doubt, declared by
   ;; THIS model's policy file (docs/research/corpus-floor.md) — file-only on
   ;; purpose: a floor is a datum of the pin, not a knob to keep in sync
   :no-confident-match-floor])

(defn- resolve-policy
  "Precedence: explicit `opts` > environment > `<dir>/embedding.edn` >
  derived from `config.json`. Every member is resolved here ONCE, so the
  capability, the pin and the tensors actually fed can never disagree about
  what was loaded. The defaults are mxbai's (a mean-pooled BERT export whose
  token-level output is `token_embeddings`), so an existing directory behaves
  exactly as before."
  [dir opts]
  (let [file (or (policy-file dir) {})
        env  (env-policy)
        cfg  (or (model-config dir) {})
        p    (merge (select-keys cfg {:dim :context})
                    (select-keys file policy-keys)
                    (select-keys env policy-keys)
                    (select-keys opts policy-keys))
        p    (cond-> p
               (nil? (:dim p))     (assoc :dim (:hidden_size cfg))
               (nil? (:context p)) (assoc :context (:max_position_embeddings cfg)))
        p    (merge {:weights-file    "model.onnx"
                     :vocab-file      "vocab.txt"
                     :pooling         :mean
                     :normalize       :l2
                     :input-ids       "input_ids"
                     :attention-mask  "attention_mask"
                     :output          "token_embeddings"
                     :name            (some-> dir io/file .getName)}
                    p)]
    (when-not (and (integer? (:max-tokens p)) (pos? (long (:max-tokens p))))
      (refuse "no EXPLICIT token budget: set :max-tokens in embedding.edn, KB_EMBED_ONNX_MAX_TOKENS, or the :max-tokens opt (a tokenizer default can silently truncate)"
              {:reason :token-budget-not-pinned
               :model-dir (str dir)
               :hint "mxbai's pinned tokenizer.json says max_length=128 — policy, not that"}))
    (when (< (long (:max-tokens p)) 2)
      (refuse "token budget cannot hold the [CLS]/[SEP] framing"
              {:reason :token-budget-too-small :max-tokens (:max-tokens p)}))
    (when-not (and (integer? (:dim p)) (pos? (long (:dim p))))
      (refuse "cannot determine the embedding dimension: give :dim in embedding.edn or a config.json with hidden_size"
              {:reason :dim-unknown :model-dir (str dir)}))
    (when (and (:context p) (> (long (:max-tokens p)) (long (:context p))))
      (refuse "token budget exceeds the model's positional context"
              {:reason :max-tokens-exceeds-context
               :max-tokens (:max-tokens p) :context (:context p)}))
    (when-not (contains? #{:mean :cls} (:pooling p))
      (refuse "only :mean and :cls pooling are implemented (:mean = masked mean over the token axis; :cls = the first token, i.e. the [CLS] position)"
              {:reason :unsupported-pooling :pooling (:pooling p)}))
    (when-not (= :l2 (:normalize p))
      (refuse "only :l2 normalisation is implemented"
              {:reason :unsupported-normalize :normalize (:normalize p)}))
    p))

;; --- pooling / normalisation -------------------------------------------------

(defn- mean-pool
  "Mean over the token axis, masked. `hidden` is the token-level output for
  batch 1: float[seq][dim]."
  ^doubles [^"[[F" hidden ^longs mask]
  (let [seq (alength hidden)
        d   (alength ^floats (aget hidden 0))
        acc (double-array d)
        n   (loop [i 0, n 0]
              (if (>= i seq)
                n
                (if (pos? (aget mask i))
                  (let [row ^floats (aget hidden i)]
                    (dotimes [j d] (aset acc j (+ (aget acc j) (double (aget row j)))))
                    (recur (inc i) (inc n)))
                  (recur (inc i) n))))]
    (dotimes [j d] (aset acc j (/ (aget acc j) (double (max 1 n)))))
    acc))

(defn- cls-pool
  "The first token of the first sequence — the `[CLS]` position, which the
  tokenizer always frames. `hidden` is the token-level output for batch 1:
  float[seq][dim], so token 0 is simply row 0."
  ^doubles [^"[[F" hidden]
  (let [row ^floats (aget hidden 0)
        d   (alength row)
        out (double-array d)]
    (dotimes [j d] (aset out j (double (aget row j))))
    out))

(defn- pool ^doubles [pooling ^"[[F" hidden ^longs mask]
  (case pooling
    :mean (mean-pool hidden mask)
    :cls  (cls-pool hidden)))

(defn- l2-normalize
  "L2 normalisation into a plain vector of Doubles (the repo's vector
  convention; a zero vector is returned unchanged rather than NaN)."
  [^doubles v]
  (let [norm (Math/sqrt (areduce v i acc 0.0 (+ acc (* (aget v i) (aget v i)))))]
    (if (zero? norm)
      (vec v)
      (mapv #(/ % norm) v))))

;; --- the session, and the graph's own I/O names ------------------------------

(defn- fed-inputs
  "The graph input names this policy FEEDS, in a fixed order."
  [policy]
  (cond-> [(:input-ids policy) (:attention-mask policy)]
    (:token-type-ids policy) (conj (:token-type-ids policy))))

(defn- open-session
  "Opens the ORT session and VERIFIES the graph's declared I/O against the
  policy: every fed name must exist, every graph input must be fed, and the
  `:output` must be exposed. A mismatch refuses `:graph-io-mismatch` naming
  expected vs found — never an opaque ORT error halfway through a run."
  [^File weights-file policy]
  (let [env     (OrtEnvironment/getEnvironment)
        opts    (doto (OrtSession$SessionOptions.)
                  (.setIntraOpNumThreads 1)
                  (.setInterOpNumThreads 1))
        session (.createSession env (.getAbsolutePath weights-file) opts)
        fed     (fed-inputs policy)
        inputs  (set (keys (.getInputInfo session)))
        outputs (set (keys (.getOutputInfo session)))
        missing (vec (remove inputs fed))
        unfed   (vec (remove (set fed) inputs))
        dup?    (not= (count fed) (count (set fed)))]
    (if (and (empty? missing) (empty? unfed) (not dup?)
             (contains? outputs (:output policy)))
      {:env env :session session :inputs inputs :outputs outputs}
      (do (.close session)
          (refuse (str "graph I/O does not match the model policy: expected inputs "
                       (pr-str fed) " and output " (pr-str (:output policy))
                       " but the graph declares inputs " (pr-str (vec (sort inputs)))
                       " and outputs " (pr-str (vec (sort outputs))))
                  {:reason :graph-io-mismatch
                   :expected-inputs fed
                   :expected-output (:output policy)
                   :graph-inputs (vec (sort inputs))
                   :graph-outputs (vec (sort outputs))
                   :missing-inputs missing
                   :unfed-graph-inputs unfed
                   :duplicate-roles dup?})))))

(defn- embed-one [backend text]
  (let [{:keys [^OrtEnvironment env ^OrtSession session]} (:session backend)
        policy    (:policy backend)
        {:keys [ids attention-mask]} (wordpiece/encode (:vocab backend) text
                                                       {:max-tokens (embedding/token-budget policy)})
        n         (count ids)
        shape     (long-array [1 n])
        feed      (cond-> {(:input-ids policy)    (long-array ids)
                           (:attention-mask policy) (long-array attention-mask)}
                    (:token-type-ids policy)
                    (assoc (:token-type-ids policy) (long-array (repeat n 0))))
        tensors   (mapv (fn [[nm arr]]
                          [nm (OnnxTensor/createTensor env (LongBuffer/wrap ^longs arr) shape)])
                        feed)]
    (try
      (with-open [res (.run session
                            (into {} tensors)
                            (Collections/singleton (:output policy)))]
        (let [tensor ^OnnxTensor (-> (.get res (:output policy)) (.get))
              hidden ^"[[[F"   (.getValue tensor)
              vec    (l2-normalize (pool (:pooling policy)
                                         (aget hidden 0)
                                         (long-array attention-mask)))
              dim    (:dim (:capability backend))]
          (when (not= (count vec) dim)
            (refuse "model output dimension disagrees with the advertised dimension"
                    {:reason :dim-mismatch :advertised dim :actual (count vec)}))
          vec))
      (finally
        (doseq [[_ ^OnnxTensor t] tensors] (.close t))))))

(defrecord OnnxBackend [name dir policy capability pinned-id vocab session]
  embedding/EmbeddingBackend
  (models [_] {pinned-id capability})
  (embed [this _pinned-id texts] (mapv (fn [t] (embed-one this t)) texts)))

(defn bundled?
  "True for THIS adapter's backend (the in-process ONNX one). Callers use it to
  ask model-specific questions — `token-report` needs the tokenizer this
  record holds, so a non-ONNX backend must never be asked (its capability may
  even claim `:runtime :onnxruntime`)."
  [b]
  (instance? OnnxBackend b))

(defn token-report
  "The TOKENIZER's verdict on one TEXT (a QUERY or a DOCUMENT payload) under
  this backend's policy: `{:tokens <budget> :budget <budget> :chars <n>
  :truncated? bool}` — the same explicit budget the embedder hands
  `wordpiece/encode`, computed WITHOUT opening a session.

  Why this exists (2026-10-16): `embed-one` necessarily drops the tokenizer's
  `:truncated?` (it returns a vector), so a text past the model's ceiling was
  cut silently — two queries differing only past the budget embedded to the
  SAME vector (cosine 1.0), and a long DOCUMENT was indexed from a prefix that
  nothing on the surface mentioned (F22). The surface asks here and reports it.
  `:tokens` is the budget the text was cut to (equal to the token count when
  `:truncated?` is true, which is the only time this is reported on).

  Cost is ~1.4 ms per text (measured, 7.2k payloads / 5.8 MB: 5.8 s for the
  whole corpus), so a caller must NOT run this over a corpus on a read path:
  the fill path calls it per payload it is about to embed anyway."
  [^OnnxBackend backend text]
  (let [budget (embedding/token-budget (:capability backend))
        enc    (wordpiece/encode (:vocab backend) text {:max-tokens budget})]
    {:tokens     budget
     :budget     budget
     :chars      (count (str text))
     :truncated? (:truncated? enc)}))

(defn pinned-id
  "The backend's advertised pinned id (`<name>@<sha256>` over everything that
  determines a vector, including `:runtime :onnxruntime`)."
  [^OnnxBackend b]
  (:pinned-id b))

(defn capability
  "The backend's advertised capability descriptor."
  [^OnnxBackend b]
  (:capability b))

(defn- build-backend [{:keys [model-dir] :as opts}]
  (let [dir (or model-dir (default-model-dir))]
    (when-not dir
      (refuse "no ONNX model directory configured"
              {:reason :model-dir-missing :env "KB_EMBED_ONNX_MODEL_DIR"}))
    (let [d (io/file dir)]
      (when-not (.isDirectory d)
        (refuse "the configured ONNX model directory does not exist"
                {:reason :model-dir-missing :model-dir (str dir)}))
      (let [policy    (resolve-policy d opts)
            wfile     (file-in d (:weights-file policy))
            vfile     (file-in d (:vocab-file policy))
            ;; SPLIT EXPORTS: the external tensor data is part of the weights,
            ;; so it is verified and it rides the pin. Explicitly named, or the
            ;; ONNX convention <weights-file>_data.
            data-name (:external-data-file policy)
            data-name (or data-name (str (:weights-file policy) "_data"))
            data-file (io/file d data-name)
            data?     (.isFile data-file)
            _         (when (and (not data?) (or (:external-data-file policy)
                                                (:external-data-sha256 policy)))
                        (refuse (str "external tensor data is declared but missing: " (str data-file))
                                {:reason :artifact-missing :path (str data-file)
                                 :model-dir (str dir)}))
            onnx-sha  (check-digest :weights wfile (:weights-sha256 policy))
            data-sha  (when data? (check-digest :external-data data-file
                                                (:external-data-sha256 policy)))
            vocab-sha (check-digest :vocab vfile (:vocab-sha256 policy))
            weights   (weights-identity onnx-sha data-sha)
            vocab     (wordpiece/load-vocab (slurp vfile))
            ;; the token budget the capability advertises is exactly the one
            ;; the tokenizer is handed — one resolved policy, no second default
            budget    (embedding/token-budget policy)
            components {:name       (:name policy)
                        :runtime    :onnxruntime
                        :weights    weights
                        :tokenizer  vocab-sha
                        :pooling    (:pooling policy)
                        :normalize  (:normalize policy)
                        :max-tokens budget
                        :dim        (:dim policy)}
            id        (embedding/pinned-id components)
            cap       (cond-> {:id id
                               :name (:name policy)
                               :runtime :onnxruntime
                               :dim (:dim policy)
                               :max-tokens budget
                               :pooling (:pooling policy)
                               :normalize true
                               :input-ids (:input-ids policy)
                               :attention-mask (:attention-mask policy)
                               :output (:output policy)
                               :weights-sha256 weights
                               :tokenizer-sha256 vocab-sha
                               :labels [:bundled :onnxruntime]}
                        (:context policy) (assoc :context (:context policy))
                        (:token-type-ids policy) (assoc :token-type-ids (:token-type-ids policy))
                        (:no-confident-match-floor policy)
                        (assoc :no-confident-match-floor (:no-confident-match-floor policy))
                        (not= weights onnx-sha) (assoc :graph-sha256 onnx-sha)
                        data? (assoc :external-data-file data-name
                                     :external-data-sha256 data-sha))]
        (->OnnxBackend (:name policy) (str dir) policy cap id vocab
                       (open-session wfile policy))))))

(def ^:private backend-cache
  "One backend per resolved configuration per PROCESS: hashing tens of MB on
  every `build-state` would otherwise make the test suite crawl, and an ORT
  session should be created once, not per request. Keyed by the config map
  (value equality), so the same directory always yields the same pinned id."
  (memoize build-backend))

(defn onnx-backend
  "Builds the bundled backend, or refuses loudly. Options (all optional except
  a resolvable model directory): `:model-dir` (default
  `KB_EMBED_ONNX_MODEL_DIR`), `:name`, `:max-tokens`, `:dim`, `:context`,
  `:weights-sha256`, `:vocab-sha256`, `:weights-file`, `:vocab-file`,
  `:pooling`, `:normalize`, `:input-ids`, `:attention-mask`, `:output`,
  `:token-type-ids`, `:external-data-file`, `:external-data-sha256`.

  Refusal reasons: `:model-dir-missing`, `:artifact-missing`,
  `:digest-mismatch`, `:token-budget-not-pinned`, `:token-budget-too-small`,
  `:dim-unknown`, `:max-tokens-exceeds-context`, `:unsupported-pooling`,
  `:unsupported-normalize`, `:graph-io-mismatch` (the graph's declared inputs
  or output do not match the policy — raised at load, when the session opens)."
  [opts]
  (backend-cache opts))

(defn default-backend
  "The bundled backend a boot resolves: `KB_EMBED_ONNX_MODEL_DIR` when set, else
  the provisioned cache directory when it exists (the F2c1 default). nil when
  neither resolves — in which case the Ollama backend stays the default and
  nothing about this namespace touches the disk.

  The 1-arity takes the directory explicitly (nil = none), which is the seam the
  tests drive the default/absent behaviour through."
  ([] (default-backend (default-model-dir)))
  ([model-dir] (when model-dir (onnx-backend {:model-dir model-dir}))))

(defn default-registry
  "The server's embedding registry. When the bundled backend is available it is
  the DEFAULT and Ollama stays served as a fallback; otherwise the registry is
  exactly the Ollama backend as before. Never probes the network.

  The 2-arity takes the bundled backend explicitly (nil = none) — the same seam,
  so `(default-registry ollama nil)` is provably today's registry."
  ([ollama-backend] (default-registry ollama-backend (default-backend)))
  ([ollama-backend bundled-backend]
   (embedding/registry (cond-> [ollama-backend] bundled-backend (conj bundled-backend))
                       (when bundled-backend (pinned-id bundled-backend)))))
