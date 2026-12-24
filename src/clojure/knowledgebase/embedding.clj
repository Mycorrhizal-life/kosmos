(ns knowledgebase.embedding
  "F2c: the embedding backend SPI — PURE data, protocol and negotiation.

  Model inference lives at the EDGE (`knowledgebase.transport.noema-client`,
  the future ONNX Runtime backend); this namespace owns only the *contract*:
  what a backend advertises, how a model's identity is pinned, and how a
  requested model is negotiated — no I/O, no dependency.

  ## Why a pinned identity (D2)

  A vector is derived data whose value depends on far more than the model
  name: the exact weights, the tokenizer/vocab, the pooling and normalisation,
  the instruction prefixes, the token budget — and the RUNTIME. Identical f16
  weights measured only ~0.85–0.91 cosine across ONNX Runtime vs
  llama.cpp/Ollama, so cross-runtime vector equality is NEVER assumed.
  A change to any component must therefore yield a NEW key, so stale vectors
  are *not found* rather than silently wrong.

  The canonical string (public, auditable, reproducible) is:

      model|runtime=<rt>|weights=<digest>|tokenizer=<digest>
           |pooling=<p>|normalize=<n>|max-tokens=<n>|dim=<n>
           |query-prefix=<s>|document-prefix=<s>

  and the pinned id is `<name>@<sha256(canonical string)>` — the same hash
  family as a piece topos (`knowledgebase.topos/of`), so a model's identity is
  one more content address.

  ## Capability descriptor

  `models` advertises `{pinned-id capability}`; a capability carries the fields
  negotiation and a backend need — at least `:id`, `:name`, `:runtime`,
  `:dim`, `:pooling`, `:normalize`, `:max-tokens` (the EXPLICIT token-budget
  policy — see `token-budget`), optional `:context`, `:prefixes`,
  `:weights-sha256`, `:tokenizer-sha256`, `:max-input-chars`, `:labels`, and
  `:no-confident-match-floor` — the measured top-1 floor below which the surface
  says it has no confident match (docs/research/corpus-floor.md). It is a datum
  of the PROFILE, not a global: a new pin that does not declare one has NO floor
  (the surface then says the floor is unavailable rather than borrowing a number
  calibrated on other weights).

  ## Legacy name-only state

  Today's sidecar key is a bare name (`\"nomic-embed-text\"`) and cannot equal a
  pinned id, so a pinned request never matches old vectors — they are refilled,
  never reused. Tolerant readers should normalise legacy bare keys with
  `normalize-id` to `<name>@unpinned`, an inert key no pinned request can match."
  (:require [clojure.string :as str]
            [knowledgebase.topos :as topos]))

;; --- the protocol ------------------------------------------------------------

(defprotocol EmbeddingBackend
  "The adapter seam for embedding inference. Implementable in-process (ONNX
  Runtime) or out-of-process (Ollama HTTP) without the callers changing."
  (models [backend]
    "The backend's advertised models: a map of pinned id -> capability
    descriptor (see the namespace docstring).")
  (embed [backend pinned-id texts]
    "Embeds `texts` under the PINNED id, returning vectors in input order.
    The caller has already negotiated `pinned-id` against `models`."))

;; --- pinned identity ---------------------------------------------------------

(defn canonical-string
  "The auditable canonical string a pinned id digests. Fixed field order, so
  equal components always produce equal strings (and ids)."
  [{:keys [runtime weights tokenizer pooling normalize max-tokens dim prefixes]}]
  (str "model"
       "|runtime=" (or (some-> runtime name) "")
       "|weights=" (or weights "")
       "|tokenizer=" (or tokenizer "")
       "|pooling=" (or (some-> pooling name) "")
       "|normalize=" (or (some-> normalize name) "")
       "|max-tokens=" (if (some? max-tokens) (str max-tokens) "")
       "|dim=" (if (some? dim) (str dim) "")
       "|query-prefix=" (or (:query prefixes) "")
       "|document-prefix=" (or (:document prefixes) "")))

(defn pinned-id
  "The pinned identity of a model: `<name>@<sha256(canonical-string)>`.
  Deterministic and reproducible; the digest commits to every component that
  determines a vector, INCLUDING the runtime."
  [{:keys [name] :as components}]
  (when-not (and (string? name) (not (str/blank? name)))
    (throw (ex-info "pinned id needs a non-blank :name" {:components components})))
  (str name "@" (topos/of (canonical-string components))))

(defn unpinned-id
  "The inert key a legacy bare name normalises to — no pinned request matches it."
  [name]
  (str name "@unpinned"))

(defn normalize-id
  "A pinned id passes through; a legacy bare name gains the inert `@unpinned`
  suffix. Use this for tolerant reads of pre-F2c sidecar keys."
  [s]
  (let [s (str s)]
    (if (str/includes? s "@") s (unpinned-id s))))

(defn pinned?
  "True for a pinned id (`<name>@<digest>`), false for a bare name or the
  inert `@unpinned` key."
  [s]
  (boolean (and (string? s)
                (str/includes? s "@")
                (not (str/ends-with? s "@unpinned")))))

(defn unpinned?
  "True for the inert legacy key `<name>@unpinned` (or a bare name)."
  [s]
  (not (pinned? s)))

;; --- capability descriptor ---------------------------------------------------

(defn token-budget
  "The EXPLICIT token budget from a capability descriptor. Never falls back to
  a tokenizer default: a tokenizer honouring a pinned `tokenizer.json` can
  silently truncate (mxbai pins `max_length=128`), so an absent policy is a
  loud error, not a guess."
  [capability]
  (or (:max-tokens capability)
      (throw (ex-info "capability has no explicit token-budget policy"
                      {:id (:id capability) :reason :token-budget-not-pinned}))))

(defn- validate-capability
  [id capability]
  (when (and (some? (:id capability)) (not= id (:id capability)))
    (throw (ex-info "capability :id disagrees with its advertised key"
                    {:key id :capability-id (:id capability)})))
  (when-some [d (:dim capability)]
    (when-not (and (int? d) (pos? d))
      (throw (ex-info "capability :dim must be a positive int" {:id id :dim d}))))
  (when-some [m (:max-tokens capability)]
    (when-not (and (int? m) (pos? m))
      (throw (ex-info "capability :max-tokens must be a positive int"
                      {:id id :max-tokens m}))))
  (when-some [f (:no-confident-match-floor capability)]
    (when-not (and (number? f) (<= 0.0 (double f) 1.0))
      (throw (ex-info "capability :no-confident-match-floor must be a number in [0,1]"
                      {:id id :no-confident-match-floor f}))))
  capability)

(defn no-confident-match-floor
  "The profile's measured top-1 floor for the `no confident match` doubt, or nil
  when this model declares none. Nil means the surface does not judge at all
  (fail-open: the reply carries NO `:no-confident-match` key) — never a borrowed
  threshold measured on other weights."
  [capability]
  (:no-confident-match-floor capability))

;; --- registry ----------------------------------------------------------------

(defn registry
  "Flattens backends' advertisements into

      {:models  {pinned-id {:backend <backend> :capability <descriptor>}}
       :default <pinned-id>}

  `backends` is a seq of `EmbeddingBackend`s; `default` names the default id
  (the lexicographically-first advertised id when omitted, which is
  deterministic). Validates each capability so a bad advertisement fails loudly
  at build time."
  ([backends] (registry backends nil))
  ([backends default]
   (let [m (reduce (fn [acc b]
                     (reduce-kv (fn [a id cap]
                                  (assoc a id {:backend b
                                               :capability (validate-capability id cap)}))
                                acc
                                (models b)))
                   {}
                   backends)]
     (when (empty? m)
       (throw (ex-info "embedding registry has no advertised models" {})))
     {:models  m
      :default (or default (first (sort (keys m))))})))

(defn served-ids
  "Every pinned id this registry serves, sorted."
  [reg]
  (vec (sort (keys (:models reg)))))

(defn advertised
  "`{pinned-id capability}` — the wire-safe advertisement (no backends)."
  [reg]
  (into {} (map (fn [[id e]] [id (:capability e)])) (:models reg)))

(defn backend-for
  "The backend serving `id`, or nil."
  [reg id]
  (get-in reg [:models id :backend]))

(defn capability-for
  "The capability descriptor for `id`, or nil."
  [reg id]
  (get-in reg [:models id :capability]))

(defn default-id
  "The registry's default pinned id."
  [reg]
  (:default reg))

;; --- negotiation -------------------------------------------------------------

(defn negotiate
  "Resolves `want` (a pinned id, or an ordered seq of acceptable ids) to a
  served model. Returns

      {:status :ok    :result {:id :backend :capability}}
      {:status :error :cause  {:model-not-pinned {:requested … :served […]}}
                              {:model-not-served {:requested … :served […]}}}

  A served id wins; if none is served and any candidate is unpinned, the
  refusal is `:model-not-pinned` (the caller should send a pinned id), else
  `:model-not-served`. Never a silent fallback — mirroring the dimension
  mismatch convention."
  [reg want]
  (let [wants    (cond (nil? want)       []
                       (string? want)    [want]
                       :else             (vec want))
        served   (some #(when (contains? (:models reg) %) %) wants)
        unpinned (some #(when (not (pinned? %)) %) wants)]
    (cond
      served
      {:status :ok
       :result (assoc (get-in reg [:models served]) :id served)}

      unpinned
      {:status :error
       :cause {:model-not-pinned {:requested unpinned :served (served-ids reg)}}}

      :else
      {:status :error
       :cause {:model-not-served {:requested want :served (served-ids reg)}}})))
