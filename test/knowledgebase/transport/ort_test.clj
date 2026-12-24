(ns knowledgebase.transport.ort-test
  "The bundled ONNX Runtime backend. Two tiers, exactly like this repo's other
  adapter suites:

  * HERMETIC — the refusals (missing directory, missing artifacts, digest
    mismatch, absent/oversized token budget, unsupported pooling). No env var,
    no model, no ORT native session.
  * GATED behind a RESOLVABLE model directory — `KB_EMBED_ONNX_MODEL_DIR` when
    set, else the provisioner's conventional cache dir when it exists (the F2c1
    default; see `knowledgebase.transport.ort` and
    docs/embedding-provisioning.md for the fetch recipe) — the real session:
    dimension, unit-norm finite vectors, the pinned id derived from the
    artifacts on disk, the graph-I/O refusal, pooling in the pin, and the
    proof that the token budget comes from POLICY rather than from the pinned
    tokenizer's `max_length=128` default. `KB_EMBED_ONNX_ALT_MODEL_DIR`
    optionally adds a SECOND directory (any other model — e.g. the supported
    mxbai-embed-xsmall-v1 int8 alternative) so two models can be loaded and
    compared side by side.

  These bodies are POLICY-DRIVEN, never filename-driven: the weights file, the
  vocab file, the graph I/O and the pooling all come from the directory's own
  `embedding.edn`, because the backend is model-agnostic (the decided bundled
  default is a SPLIT export whose weights are `model_quantized.onnx` plus its
  external tensor data, not `model.onnx`).

  When the env vars are unset the gated bodies print a SKIPPED line, so CI
  stays hermetic and the test COUNT stays stable."
  (:require [cheshire.core :as json]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [knowledgebase.embedding :as embedding]
            [knowledgebase.embedding.wordpiece :as wordpiece]
            [knowledgebase.transport.noema-client :as nc]
            [knowledgebase.transport.ort :as ort])
  (:import [java.nio.file Files]
           [java.nio.file.attribute FileAttribute]))

(def ^:private model-dir
  "The model directory the backend actually resolves: KB_EMBED_ONNX_MODEL_DIR
  when set, else the provisioner's conventional cache dir when it exists (the
  F2c1 default). nil = nothing provisioned, and the gated bodies skip loudly."
  (ort/default-model-dir))

(def ^:private alt-dir
  "An OPTIONAL second model directory, so the suite can load two models side
  by side (e.g. mxbai-embed-xsmall-v1 int8, the supported long-context
  alternative). Absent, the alternative-model test skips loudly. Its policy is
  READ FROM ITS OWN embedding.edn, so any second directory works."
  (System/getenv "KB_EMBED_ONNX_ALT_MODEL_DIR"))

(defn- gated [label f]
  (if model-dir
    (f)
    (println (str "ort-test " label " SKIPPED: set KB_EMBED_ONNX_MODEL_DIR "
                  "to a local model directory to run it"))))

(def ^:private fixture-vocab "[PAD]\n[UNK]\n[CLS]\n[SEP]\n[MASK]\nthe\nhello\nworld\n")

(defn- tmp-dir []
  (str (Files/createTempDirectory "kb-ort-test" (make-array FileAttribute 0))))

(defn- model-dir! [& {:keys [weights vocab config policy data data-name]}]
  (let [d (tmp-dir)]
    (when weights (spit (str d "/model.onnx") weights))
    (when data (spit (str d "/" (or data-name "model.onnx_data")) data))
    (when vocab (spit (str d "/vocab.txt") vocab))
    (when config (spit (str d "/config.json") (json/generate-string config)))
    (when policy (spit (str d "/embedding.edn") (pr-str policy)))
    d))

(defn- ex [f]
  (try (f) nil (catch clojure.lang.ExceptionInfo e e)))

;; --- hermetic: refusals ------------------------------------------------------

(deftest a-missing-model-directory-refuses-loudly
  (let [e (ex #(ort/onnx-backend {:model-dir "/nonexistent/kb-ort-model-dir"}))]
    (is (some? e))
    (is (= :model-dir-missing (:reason (ex-data e))))
    (is (str/includes? (ex-message e) "does not exist"))))

(deftest a-directory-without-the-artifacts-refuses-loudly
  (let [d (model-dir! {:policy {:max-tokens 8 :dim 4}})
        e (ex #(ort/onnx-backend {:model-dir d}))]
    (is (= :artifact-missing (:reason (ex-data e))))
    (is (str/includes? (ex-message e) "model.onnx"))))

(deftest a-digest-mismatch-refuses-naming-expected-and-found
  (let [d (model-dir! {:weights "not-a-real-onnx"
                       :vocab fixture-vocab
                       :policy {:max-tokens 8 :dim 4
                                :weights-sha256 (str (apply str (repeat 64 "0")))}})
        e (ex #(ort/onnx-backend {:model-dir d}))]
    (is (= :digest-mismatch (:reason (ex-data e))))
    (is (= :weights (:artifact (ex-data e))))
    (is (= (apply str (repeat 64 "0")) (:expected (ex-data e))))
    (is (re-matches #"[0-9a-f]{64}" (:found (ex-data e))))
    (testing "the message names BOTH, so an operator can see what changed"
      (is (str/includes? (ex-message e) (:expected (ex-data e))))
      (is (str/includes? (ex-message e) (:found (ex-data e)))))))

(deftest a-vocab-digest-mismatch-is-refused-too
  (let [d (model-dir! {:weights "not-a-real-onnx" :vocab fixture-vocab})]
    (spit (str d "/embedding.edn")
          (pr-str {:max-tokens 8 :dim 4
                   :weights-sha256 (ort/sha256-file (str d "/model.onnx"))
                   :vocab-sha256 (apply str (repeat 64 "b"))}))
    (let [e (ex #(ort/onnx-backend {:model-dir d}))]
      (is (= :digest-mismatch (:reason (ex-data e))))
      (is (= :vocab (:artifact (ex-data e))))
      (is (str/includes? (ex-message e) "vocab.txt")))))

(deftest an-absent-token-budget-refuses-loudly
  ;; THE TRAP: without an explicit policy a tokenizer can silently truncate.
  ;; There is no default budget — the backend refuses to guess.
  (let [d (model-dir! {:weights "x" :vocab fixture-vocab
                       :config {:hidden_size 384 :max_position_embeddings 4096}})
        e (ex #(ort/onnx-backend {:model-dir d}))]
    (is (some? e))
    (is (= :token-budget-not-pinned (:reason (ex-data e))))
    (is (str/includes? (ex-message e) ":max-tokens"))))

(deftest a-budget-beyond-the-model-context-refuses-loudly
  (let [d (model-dir! {:weights "x" :vocab fixture-vocab
                       :policy {:max-tokens 8192 :dim 384 :context 4096}})
        e (ex #(ort/onnx-backend {:model-dir d}))]
    (is (= :max-tokens-exceeds-context (:reason (ex-data e))))
    (is (= 8192 (:max-tokens (ex-data e))))))

(deftest a-budget-that-cannot-hold-the-framing-refuses-loudly
  (let [d (model-dir! {:weights "x" :vocab fixture-vocab
                       :policy {:max-tokens 1 :dim 384}})
        e (ex #(ort/onnx-backend {:model-dir d}))]
    (is (= :token-budget-too-small (:reason (ex-data e))))))

(deftest an-unsupported-pooling-policy-refuses-loudly
  (let [d (model-dir! {:weights "x" :vocab fixture-vocab
                       :policy {:max-tokens 8 :dim 384 :pooling :max}})
        e (ex #(ort/onnx-backend {:model-dir d}))]
    (is (= :unsupported-pooling (:reason (ex-data e))))
    (is (str/includes? (ex-message e) ":cls"))))

(deftest weights-identity-composes-a-split-export-and-leaves-a-single-file-alone
  ;; the `weights` member of the pin. A single-file export keeps the plain file
  ;; digest — so mxbai's committed pinned id is unchanged — while a SPLIT
  ;; export commits to BOTH files, because both ARE the weights.
  (let [a (apply str (repeat 64 "a"))
        b (apply str (repeat 64 "b"))]
    (is (= a (ort/weights-identity a nil)) "single file: the digest itself")
    (is (= (ort/weights-identity a b) (ort/weights-identity a b)) "deterministic")
    (is (re-matches #"[0-9a-f]{64}" (ort/weights-identity a b)))
    (is (not= a (ort/weights-identity a b)) "the composite is not either raw digest")
    (is (not= b (ort/weights-identity a b)))
    (is (not= (ort/weights-identity a b) (ort/weights-identity b a))
        "order matters, so the composite names which file is which")))

(deftest an-external-data-digest-mismatch-is-refused-too
  ;; a split export must verify BOTH files: checking only the small `.onnx`
  ;; would leave 33 MB of tensors unpinned.
  (let [d (model-dir! {:weights "small-onnx" :data "big-tensor-data" :vocab fixture-vocab})]
    (spit (str d "/embedding.edn")
          (pr-str {:max-tokens 8 :dim 4
                   :weights-sha256 (ort/sha256-file (str d "/model.onnx"))
                   :external-data-sha256 (apply str (repeat 64 "0"))}))
    (let [e (ex #(ort/onnx-backend {:model-dir d}))]
      (is (= :digest-mismatch (:reason (ex-data e))))
      (is (= :external-data (:artifact (ex-data e))))
      (is (str/includes? (ex-message e) "model.onnx_data")))))

(deftest a-declared-external-data-file-that-is-missing-refuses-loudly
  (let [d (model-dir! {:weights "x" :vocab fixture-vocab
                       :policy {:max-tokens 8 :dim 4
                                :external-data-file "model.onnx_data"}})
        e (ex #(ort/onnx-backend {:model-dir d}))]
    (is (= :artifact-missing (:reason (ex-data e))))
    (is (str/includes? (ex-message e) "external tensor data"))))

(deftest an-unknown-dimension-refuses-loudly
  (let [d (model-dir! {:weights "x" :vocab fixture-vocab
                       :policy {:max-tokens 8}})
        e (ex #(ort/onnx-backend {:model-dir d}))]
    (is (= :dim-unknown (:reason (ex-data e))))))

(deftest env-configuration-is-required-to-enable-the-backend
  ;; RENAMED MEANING (2026-10-16, F2c1 default landed): the bundled backend is
  ;; no longer opt-in by environment — a PROVISIONED cache is the default, the
  ;; explicit var wins over it, and `KB_EMBED_ONNX=0` opts back out. Both the
  ;; opt-out and the no-cache machine are PURE to test.
  (let [home  "/home/u"
        cache (str home "/.cache/kb-embed-models/" ort/default-model-dir-name)]
    (testing "the provisioned cache dir is the default when nothing is set"
      (is (= cache (ort/resolve-model-dir {} home (constantly true)))))
    (testing "the provisioner's cache-root override moves it, as the provisioner does"
      (is (= "/data/models/bge-small-en-v1.5-int8"
             (ort/resolve-model-dir {"KB_EMBED_MODEL_CACHE" "/data/models"}
                                    home (constantly true)))))
    (testing "an explicit dir wins — including over the opt-out, because naming a
              dir is itself the explicit act"
      (is (= "/explicit/dir"
             (ort/resolve-model-dir {"KB_EMBED_ONNX_MODEL_DIR" "/explicit/dir"}
                                    home (constantly true))))
      (is (= "/explicit/dir"
             (ort/resolve-model-dir {"KB_EMBED_ONNX_MODEL_DIR" "/explicit/dir"
                                     "KB_EMBED_ONNX" "0"}
                                    home (constantly true)))))
    (testing "KB_EMBED_ONNX=0 opts out of the default"
      (is (nil? (ort/resolve-model-dir {"KB_EMBED_ONNX" "0"} home (constantly true)))))
    (testing "no cache on disk and no env var == today's behaviour exactly"
      (is (nil? (ort/resolve-model-dir {} home (constantly false)))))))

(deftest an-absent-bundled-backend-leaves-the-registry-exactly-as-before
  ;; "exactly" is a code path, not a claim: default-backend is nil, so
  ;; default-registry is embedding/registry over [ollama] ALONE, defaulting to
  ;; the inert nomic-embed-text@unpinned key — the same registry this repo built
  ;; before the bundled backend existed. No new failure, no new network call.
  (let [ollama (nc/ollama-backend {:model "nomic-embed-text"})
        reg    (ort/default-registry ollama nil)]
    (is (nil? (ort/default-backend nil)))
    (is (= ["nomic-embed-text@unpinned"] (embedding/served-ids reg)))
    (is (= "nomic-embed-text@unpinned" (embedding/default-id reg)))
    (is (embedding/unpinned? (embedding/default-id reg)))
    (is (= :ollama (:runtime (embedding/capability-for reg "nomic-embed-text@unpinned"))))))

(deftest a-provisioned-cache-makes-the-bundled-backend-the-registry-default
  (if-not (.isDirectory (io/file (ort/conventional-model-dir)))
    (println "ort-test conventional-cache SKIPPED: no provisioned model directory at"
             (ort/conventional-model-dir))
    (let [b   (ort/onnx-backend {:model-dir (ort/conventional-model-dir)})
          reg (ort/default-registry (nc/ollama-backend {:model "nomic-embed-text"}) b)]
      (is (= (ort/pinned-id b) (embedding/default-id reg))
          "with NO env var the bundled backend is the registry default")
      (is (embedding/pinned? (embedding/default-id reg))
          "never a bare/unpinned key")
      (is (= 2 (count (embedding/served-ids reg))) "Ollama stays served as a fallback")
      (is (= :onnxruntime (:runtime (embedding/capability-for reg (embedding/default-id reg))))))))

;; --- gated: the real session -------------------------------------------------

(deftest the-capability-advertises-the-policy-that-was-resolved
  (gated "capability"
         (fn []
           (let [b (ort/default-backend)
                 c (ort/capability b)]
             (is (= 384 (:dim c)))
             (is (contains? #{:mean :cls} (:pooling c)))
             (is (true? (:normalize c)))
             (is (= :onnxruntime (:runtime c)))
             (is (pos-int? (:max-tokens c)))
             (is (pos-int? (:context c)))
             (testing "the graph I/O the backend feeds is advertised, not implied"
               (is (string? (:input-ids c)))
               (is (string? (:attention-mask c)))
               (is (string? (:output c)))
               (is (not= (:input-ids c) (:attention-mask c))))
             (testing "the advertised budget is the tokenizer's budget, one policy"
               (is (= (:max-tokens c)
                      (get-in (embedding/models b) [(ort/pinned-id b) :max-tokens]))))
             (is (re-matches #"[0-9a-f]{64}" (:weights-sha256 c)))
             (is (re-matches #"[0-9a-f]{64}" (:tokenizer-sha256 c)))))))

(deftest a-graph-io-mismatch-refuses-at-load
  ;; the session opens AT LOAD, so a policy that names a tensor the graph does
  ;; not have refuses at boot rather than degrading every later search to
  ;; lexical — which is what the MCP layer does with a throwing embedder.
  (gated "graph-io"
         (fn []
           (testing "an output the graph does not expose"
             (let [e (ex #(ort/onnx-backend {:model-dir model-dir
                                             :output "no_such_output"}))]
               (is (= :graph-io-mismatch (:reason (ex-data e))))
               (is (= "no_such_output" (get-in (ex-data e) [:expected-output])))
               (is (seq (get-in (ex-data e) [:graph-outputs])))
               (is (str/includes? (ex-message e) "no_such_output"))))
           (testing "a fed input the graph does not declare"
             (let [e (ex #(ort/onnx-backend {:model-dir model-dir
                                             :token-type-ids "not_a_graph_input"}))]
               (is (= :graph-io-mismatch (:reason (ex-data e))))
               (is (= ["not_a_graph_input"] (get-in (ex-data e) [:missing-inputs])))))
           (testing "a graph input this policy does not feed"
             (let [c (ort/capability (ort/default-backend))
                   e (ex #(ort/onnx-backend {:model-dir model-dir
                                             :input-ids (:attention-mask c)
                                             :attention-mask (:attention-mask c)}))]
               (is (= :graph-io-mismatch (:reason (ex-data e))))
               (is (true? (get-in (ex-data e) [:duplicate-roles]))))))))

(deftest pooling-is-part-of-the-pinned-id
  ;; :mean and :cls on the SAME artifacts are different pins, so a pooling
  ;; change can never reuse vectors computed the other way.
  (gated "pooling-pin"
         (fn []
           (let [base (ort/default-backend)
                 c    (ort/capability base)
                 alt  (ort/onnx-backend
                       {:model-dir model-dir
                        :pooling (if (= :mean (:pooling c)) :cls :mean)})]
             (is (not= (:pooling c) (:pooling (ort/capability alt))))
             (is (= (:weights-sha256 c) (:weights-sha256 (ort/capability alt)))
                 "same artifacts")
             (is (not= (ort/pinned-id base) (ort/pinned-id alt))
                 "a pooling change is a NEW pin")))))

(deftest the-validated-alternative-model-loads-with-its-own-policy
  ;; KB_EMBED_ONNX_ALT_MODEL_DIR: a SECOND directory loaded side by side.
  ;; Model-agnostic means its graph I/O, pooling and budget come from ITS
  ;; policy file, not from this backend's defaults — so the assertions read
  ;; the alt directory's OWN embedding.edn and check the capability against
  ;; it, rather than hardcoding one particular export's names.
  (if-not alt-dir
    (println "ort-test alternative-model SKIPPED: set KB_EMBED_ONNX_ALT_MODEL_DIR "
             "to a second model directory to run it")
    (let [declared (edn/read-string (slurp (str alt-dir "/embedding.edn")))
          alt      (ort/onnx-backend {:model-dir alt-dir})
          c        (ort/capability alt)
          dim      (:dim c)]
      (is (= (:name declared) (:name c)))
      (is (= (:dim declared) dim))
      (is (= (:pooling declared) (:pooling c)) "pooling comes from ITS policy")
      (is (= (:output declared) (:output c)) "so does the pooled graph output")
      (is (= (:max-tokens declared) (:max-tokens c)))
      (testing "the alternative embeds unit-norm, finite, non-degenerate vectors"
        (let [vs (embedding/embed alt (ort/pinned-id alt)
                                  ["hello world" "a different sentence entirely"])]
          (doseq [v vs]
            (is (= dim (count v)))
            (is (every? #(Double/isFinite (double %)) v))
            (is (< (Math/abs (- 1.0 (Math/sqrt (reduce + (map #(* (double %) (double %)) v)))))
                   1.0e-9)))
          (is (not= (first vs) (second vs)))
          (is (< (Math/abs (reduce + (map * (first vs) (second vs)))) 0.999)
              "different texts are not the same vector")))
      (testing "the declared pooling really is applied, not silently the other one"
        (let [other  (if (= :mean (:pooling c)) :cls :mean)
              as-other (ort/onnx-backend {:model-dir alt-dir :pooling other})
              a (first (embedding/embed alt (ort/pinned-id alt) ["hello world"]))
              m (first (embedding/embed as-other (ort/pinned-id as-other) ["hello world"]))]
          (is (not= (ort/pinned-id alt) (ort/pinned-id as-other))
              "pooling is part of the pin")
          (is (not= a m) "and the pooled vectors really differ")))
      (when (ort/default-model-dir)
        (let [main (ort/default-backend)]
          (is (not= (ort/pinned-id main) (ort/pinned-id alt))
              "the two models are different pins"))))))

(deftest the-pinned-id-is-derived-from-the-artifacts-on-disk
  ;; self-verifying: re-hash the files the backend ACTUALLY used (names from the
  ;; directory's own policy — a split export's weights are not `model.onnx`) and
  ;; recompute the identity; a changed file yields a different id and cached
  ;; vectors are simply NOT FOUND.
  (gated "pinned-id"
         (fn []
           (let [b  (ort/default-backend)
                 c  (ort/capability b)
                 policy (:policy b)
                 data-name (or (:external-data-file policy)
                               (str (:weights-file policy) "_data"))
                 data (java.io.File. ^String (str model-dir "/" data-name))
                 w  (ort/weights-identity (ort/sha256-file (str model-dir "/" (:weights-file policy)))
                                          (when (.isFile data) (ort/sha256-file data)))
                 v  (ort/sha256-file (str model-dir "/" (:vocab-file policy)))
                 id (embedding/pinned-id {:name       (:name c)
                                          :runtime    :onnxruntime
                                          :weights    w
                                          :tokenizer  v
                                          :pooling    (:pooling c)
                                          :normalize  :l2
                                          :max-tokens (:max-tokens c)
                                          :dim        (:dim c)})]
             (is (= w (:weights-sha256 c)))
             (is (= v (:tokenizer-sha256 c)))
             (is (= id (ort/pinned-id b)))
             (is (= [id] (embedding/served-ids (embedding/registry [b]))))
             (testing "negotiation serves it"
               (is (= :ok (:status (embedding/negotiate (embedding/registry [b]) id)))))))))

(deftest changing-the-vocab-changes-the-pinned-id
  (gated "vocab-digest"
         (fn []
           (let [real (ort/default-backend)
                 p    (:policy real)
                 d    (tmp-dir)
                 link! (fn [nm]
                         (Files/createSymbolicLink
                          (java.nio.file.Paths/get (str d "/" nm) (make-array String 0))
                          (java.nio.file.Paths/get (str model-dir "/" nm) (make-array String 0))
                          (make-array FileAttribute 0)))
                 ;; the WEIGHTS are symlinked under their own policy names (a
                 ;; split export needs its external tensor data beside it too);
                 ;; only the vocab is changed
                 _    (link! (:weights-file p))
                 data-name (or (:external-data-file p) (str (:weights-file p) "_data"))
                 _    (when (.isFile (java.io.File. (str model-dir "/" data-name)))
                        (link! data-name))
                 _    (spit (str d "/vocab.txt") (str (slurp (str model-dir "/" (:vocab-file p)))
                                                      "[an-extra-token]\n"))
                 ;; the graph I/O and pooling come from the REAL policy, so the
                 ;; ONLY difference between the two directories is the vocab
                 other (ort/onnx-backend
                        (merge (select-keys p [:name :max-tokens :dim :context :pooling
                                               :normalize :input-ids :attention-mask :output
                                               :token-type-ids :weights-file :external-data-file])
                               {:model-dir d}))]
             (is (= (:weights-sha256 (ort/capability real))
                    (:weights-sha256 (ort/capability other)))
                 "same weights")
             (is (not= (:tokenizer-sha256 (ort/capability real))
                       (:tokenizer-sha256 (ort/capability other)))
                 "different vocab")
             (is (not= (ort/pinned-id real) (ort/pinned-id other))
                 "a changed vocab is a NEW pin, so stale vectors are not found")))))

(deftest the-bundled-backend-embeds-unit-norm-finite-vectors
  (gated "embed"
         (fn []
           (let [b  (ort/default-backend)
                 id (ort/pinned-id b)
                 vs (embedding/embed b id ["hello world, this is a test"
                                           "a second, completely different sentence"])]
             (is (= 2 (count vs)))
             (doseq [v vs]
               (is (= 384 (count v)))
               (is (every? #(Double/isFinite (double %)) v))
               (let [n (Math/sqrt (reduce + (map #(* (double %) (double %)) v)))]
                 (is (< (Math/abs (- 1.0 n)) 1.0e-9) "L2-normalised")))
             (is (not= (first vs) (second vs)))
             (testing "deterministic across calls"
               (is (= (first vs) (first (embedding/embed b id ["hello world, this is a test"])))))))))

(deftest the-token-budget-comes-from-policy-not-from-the-tokenizer-default
  ;; THE MEASURED TRAP (§8.3). mxbai's pinned tokenizer.json declares
  ;; max_length=128. If this backend honoured it, a 300-token document and its
  ;; 126-token prefix would embed IDENTICALLY — content silently discarded.
  (gated "no-default-truncation"
         (fn []
           (let [b     (ort/default-backend)
                 id    (ort/pinned-id b)
                 vocab (wordpiece/load-vocab (slurp (str model-dir "/vocab.txt")))
                 budget (:max-tokens (ort/capability b))
                 long  (str/join " " (repeat 300 "the"))
                 short (str/join " " (repeat 126 "the"))
                 enc   (wordpiece/encode vocab long {:max-tokens budget})]
             (is (< 128 (count (:ids enc)))
                 "the policy keeps more than the tokenizer.json default")
             (is (false? (:truncated? enc)))
             (when (> budget 300)
               (let [vl (first (embedding/embed b id [long]))
                     vs (first (embedding/embed b id [short]))
                     cos (reduce + (map * vl vs))]
                 (is (not= vl vs) "a long document is NOT silently cut to 128 tokens")
                 (is (< cos 0.999) "and the vectors really differ")))))))

(deftest the-registry-prefers-the-bundled-backend-when-configured
  (gated "registry"
         (fn []
           (let [reg (ort/default-registry (nc/ollama-backend {:model "nomic-embed-text"}))
                 b   (ort/default-backend)]
             (is (= 2 (count (embedding/served-ids reg))))
             (is (= (ort/pinned-id b) (embedding/default-id reg))
                 "the bundled backend is the DEFAULT when configured")
             (is (contains? (set (embedding/served-ids reg)) "nomic-embed-text@unpinned")
                 "Ollama stays served as a fallback")
             (is (= :ok (:status (embedding/negotiate reg (ort/pinned-id b)))))))))
