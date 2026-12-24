(ns knowledgebase.transport.cosmoscli
  "THE `cosmos` SURFACE — the owner's shell. Reads through the facade, writes
  only through the shared enforcement core, machine-readable I/O on request.

  Four things are deliberate and load-bearing:

  1. **The owner goes THROUGH the gate.** Every tool call is issued through the
     SAME entry point the MCP server and the HTTP adapter use
     (`knowledgebase.mcp/handle-line`), signed with the profile's key when one is
     configured. There is NO operator short-circuit anywhere: a refusal the gate
     hands back (`:unauthenticated`, `:unverified-request`, `:not-granted`,
     `:not-an-operator`, `:demiourgos-mismatch`) is exit 3, not a retry.
  2. **One boot.** Each invocation boots once through `mcp/build-state` — the
     shipped path, never a hand-rolled restore — with `store/verify-cosmos!` on
     unless `--no-verify`, which prints how many pieces it skipped.
  3. **One document.** `--edn`/`--json` put exactly one document on stdout;
     diagnostics go to stderr.
  4. **Degraded is not failed.** An operation that succeeded with a degradation
     flag is exit 0; a refusal is exit 3; a store/integrity refusal is exit 4.

  Exit codes: 0 ok, 1 operation failed, 2 usage, 3 refused by the gate,
  4 store/integrity refusal."
  (:require [cheshire.core :as json]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [knowledgebase.authority :as auth]
            [knowledgebase.cosmos :as c]
            [knowledgebase.cosmos-id :as cid]
            [knowledgebase.embedding :as embedding]
           [knowledgebase.identity :as identity]
           [knowledgebase.mcp :as mcp]
           [knowledgebase.store :as store]
            [knowledgebase.store.atomic :as atomic]
            [knowledgebase.store.cas :as scas]
            [knowledgebase.store.koine :as koine-store]
            [knowledgebase.store.operator-key :as op-key]
            [knowledgebase.store.principals :as principals-store]
           [knowledgebase.store.registry :as registry]
           [knowledgebase.store.session :as session]
           [knowledgebase.store.vectier :as vectier]
            [knowledgebase.theke :as theke]
            [knowledgebase.transport.ingest :as ingest])
  (:import (java.security SecureRandom)
           (java.time Instant)
           (java.time.temporal ChronoUnit)
           (java.util Base64)))

;; --- identity -----------------------------------------------------------------

(def ^:private ^SecureRandom rng (SecureRandom.))

(defn- nonce []
  (let [b (byte-array 18)]
    (.nextBytes rng b)
    (.encodeToString (Base64/getUrlEncoder) b)))

(defn- now-seconds [] (long (/ (System/currentTimeMillis) 1000)))

(defn- wire-round-trip
  "The map the server will actually read: JSON carries keywordized object keys,
  so the signature must commit to the round-tripped spelling, never to the map as
  built in memory (the trap `mcp_test`'s `signed-call` documents)."
  [arguments]
  (json/parse-string (json/generate-string arguments) true))

;; --- the one call -------------------------------------------------------------

(defn- tool-call
  "One tool call over the SHARED surface. Returns `{:is-error :payload :raw}`.
  Signing is applied whenever a profile is configured, so the CLI is gated
  exactly like any other caller; with no profile it is the dev path."
  [ctx tool-name arguments]
  (let [profile (:profile ctx)
        arguments (if profile
                    (assoc arguments "_kb_request"
                           (auth/sign-envelope
                            {:principal    (:principal profile)
                             :on-behalf-of (:on-behalf-of profile)
                             :tool-name    tool-name
                             :arguments    (wire-round-trip arguments)
                             :target       "-"
                             :transport    (:transport ctx)
                             :now          (now-seconds)
                             :nonce        (nonce)}
                            (:private-key profile)))
                    arguments)
        line (json/generate-string {"jsonrpc" "2.0" "id" 1 "method" "tools/call"
                                    "params" {"name" tool-name "arguments" arguments}})
        resp (json/parse-string (mcp/handle-line (:state-ref ctx) line) true)
        res  (:result resp)
        text (get-in res [:content 0 :text])]
    (if (nil? res)
      {:is-error true
       :raw      (pr-str resp)
       :payload  {:status :error :cause {:transport-error (:error resp)}}}
      {:is-error (boolean (:isError res))
       :raw      text
       :payload  (when (some? text)
                   (try (edn/read-string text) (catch Exception _ text)))})))

(def ^:private gate-causes
  #{:unauthenticated :unverified-request :not-granted :not-an-operator
    :demiourgos-mismatch})

(defn- gate-refusal?
  "A tool refusal nests the cause under `:cause` (`{:status :error :cause {…}}`);
  the gate's five causes may sit at either level, so both are asked."
  [payload]
  (let [keys-of (fn [m] (if (map? m) (set (keys m)) #{}))]
    (some gate-causes (into (keys-of payload) (keys-of (:cause payload))))))

(defn- exit-for-payload [payload]
  (cond (gate-refusal? payload) 3
        :else 1))

;; --- `ask`'s leg rule ---------------------------------------------------------

(defn pick-leg
  "Which leg answers `cosmos ask`: `:semantic` when the served models advertise a
  BUNDLED in-process backend, else `:lexical`. An explicit `--mode` always wins
  and is reported as the leg that ran. No env var and no network probe: the
  bundled backend needs neither, and a probe of Ollama alone would MISreport a
  server that serves the bundled model in-process."
  [{:keys [models]} {:keys [mode]}]
  (or (when mode (keyword mode))
      (if (some (fn [[_ m]] (or (= :onnxruntime (:runtime m))
                                (some #{:bundled} (:labels m))))
                models)
        :semantic
        :lexical)))

(defn- models-of [ctx]
  (embedding/advertised (get-in @(:state-ref ctx) [:noema :embedding])))

(defn- hits-of [payload]
  (cond
    (vector? payload) payload
    (map? payload)    (vec (:hits payload))
    :else             []))

(defn- per-term-diagnostic
  "One `kb_search {limit 1}` probe per word — the product's documented diagnostic
  (docs/DOGFOOD.md §3), so a zero-hit lexical query says WHICH term is missing
  instead of leaving the operator to guess."
  [ctx q]
  (let [words (->> (str/split (str/trim (str q)) #"\s+")
                   (remove str/blank?)
                   distinct)]
    (mapv (fn [w]
            (let [{:keys [payload]} (tool-call ctx "kb_search"
                                               {:query w :mode "lexical" :limit 1})]
              {:term w :hits (count (hits-of payload))}))
          words)))

;; --- flag parsing -------------------------------------------------------------

(def ^:private bool-flags
  {"--edn" :edn? "--json" :json? "--no-verify" :no-verify?
   "--allow-loose-key-file" :allow-loose? "--include-editions" :include-editions?
   "--materialize" :materialize? "--force" :force?
   "--no-register" :no-register? "--dry-run" :dry-run?
   "--reproducible" :reproducible?
   "--help" :help? "--http" :http?})

(def ^:private value-flags
  {"--cosmos" :cosmos "--as" :as "--profile" :profile "--mode" :mode
   "--limit" :limit "--policy" :policy "--model" :model "--n" :n
   "--after" :after "--order" :order "--depth" :depth "--max-bytes" :max-bytes
   "--port" :port "--host" :host "--token" :token
   "--kind" :kind "--filter" :filter "--author" :author
   "--root" :root "--in" :in "--out" :out "--ekloge" :ekloge
   "--closure" :closure "--aspects" :aspects})

(def ^:private long-flags #{"--limit" "--n" "--depth" "--max-bytes" "--port" "--closure"})

(defn- parse-flags [args]
  (loop [xs (vec args) positional [] flags {}]
    (if (empty? xs)
      {:positional positional :flags flags}
      (let [x (first xs) r (vec (rest xs))]
        (cond
          (contains? bool-flags x)  (recur r positional (assoc flags (bool-flags x) true))
          (contains? value-flags x) (if (empty? r)
                                      (throw (ex-info (str x " needs a value")
                                                      {:cause :bad-flag :flag x}))
                                      (let [v (first r) k (value-flags x)]
                                        (recur (vec (rest r)) positional
                                               (assoc flags k
                                                      (if (contains? long-flags x)
                                                        (try (Long/parseLong (str v))
                                                             (catch Exception _
                                                               (throw (ex-info (str x " needs an integer")
                                                                               {:cause :bad-flag :flag x}))))
                                                        v)))))
          (str/starts-with? x "--") (throw (ex-info (str "unknown flag: " x)
                                                    {:cause :bad-flag :flag x}))
          :else                     (recur r (conj positional x) flags))))))

;; --- usage and rendering ------------------------------------------------------

(defn usage-text []
  (str
   "cosmos - the owner's surface for a KnowledgeBase cosmos\n"
   "\n"
   "usage: cosmos <verb> [args] [--cosmos PATH] [--edn|--json] [--no-verify]\n"
   "                 [--profile VALUE] [--as PRINCIPAL] [--allow-loose-key-file]\n"
   "\n"
   "verbs:\n"
   "  verify                      boot and verify every piece at its own address\n"
   "  stats                       the cosmos report (version, models, coverage)\n"
   "  generation                  the store's commit generation\n"
   "  config show                 the config the server would serve\n"
   "  get <topos>                 fetch one piece\n"
   "  page [--n N] [--after T] [--order topos|admitted]\n"
   "                              paginate the universe (admitted = newest first)\n"
   "  cite <topos>                the citation manifest for an arrangement\n"
   "  render <topos> [--depth N] [--max-bytes N] [--include-editions]\n"
   "                              render an arrangement\n"
   "  resolve <ref> [--materialize]\n"
   "                              resolve a global ref through the koine registry;\n"
   "                              report-only is a READ, --materialize is a WRITE\n"
   "  ingest <pdf|epub|html|md|txt> <file> --author <operator>/<agent> [--kind K] [--dry-run]\n"
   "                              deterministic ingest of one document (same bytes =\n"
   "                              same topoi); --dry-run reports the page diff and\n"
   "                              writes nothing; --author is REQUIRED\n"
   "  ingest-dir <dir> --author <operator>/<agent> [--filter GLOB] [--kind K] [--dry-run]\n"
   "                              batch form; per-file rows, skips are not failures\n"
   "  init [dir] [--force] [--no-register]\n"
   "                              mint a per-cosmos Ed25519 key (.kosmos/identity.edn,\n"
   "                              mode 600), create the store, and register it;\n"
   "                              --no-register leaves the registry untouched, and so\n"
   "                              does KOSMOS_REGISTRY=off (a process told to ignore\n"
   "                              the registry writes no registry)\n"
   "  registry [list|show|remove|trust|policy|prune [--dry-run]]\n"
   "                              the user-global registry (KOSMOS_REGISTRY, else\n"
   "                              ~/.config/kosmos/cosmoi.edn); no subcommand lists;\n"
   "                              prune drops entries whose store path is GONE\n"
   "  search <query> [--mode M] [--limit N] [--policy P] [--model ID]\n"
   "                              raw search\n"
   "  ask <question> [--mode M] [--limit N] [--model ID]\n"
   "                              ranked hits WITH attribution; reports the leg\n"
   "  persist                     flush the cosmos and its sidecar as one act\n"
   "  theke export --cosmos PATH --root REF [--ekloge closed|open] [--closure N] [--aspects LIST] [--out FILE] [--reproducible]\n"
   "    show --in FILE | diff --cosmos PATH --in FILE | admit --cosmos PATH --in FILE [--dry-run]\n"
   "  serve [--http] [--port N] [--host H] [--token T]\n"
   "                              replace this process with the server\n"
   "\n"
   "exit codes: 0 ok, 1 operation failed, 2 usage, 3 gate refusal, 4 store/integrity refusal\n"))

(defn- render [doc human {:keys [edn? json?]}]
  (cond json? (str (json/generate-string doc) "\n")
        edn?  (str (pr-str doc) "\n")
        :else (or human (str (pr-str doc) "\n"))))

;; --- boot and identity --------------------------------------------------------

(defn- resolve-base
  "Resolve the base invocation context: the cosmos path, the profile (loaded
  through the repo's ONE config reader, with the key-file refusal), and the
  transport committed into every signature. Throws typed causes the exit-code
  mapper understands."
  [flags opts cosmos-required?]
  (let [;; `:env` is build-state's documented test seam and this surface's
        ;; injection point: an explicit map snapshots the environment, so a test
        ;; never reads the operator's real KB_* / KOSMOS_REGISTRY state.
        env    (or (:env opts) (System/getenv))
        cosmos (or (:cosmos flags) (:cosmos opts) (get env "KB_COSMOS"))]
    (when (and (not= false cosmos-required?)
               (not (and (string? cosmos) (seq (str/trim cosmos)))))
      (throw (ex-info "no cosmos given: pass --cosmos or set KB_COSMOS"
                      {:cause :no-cosmos})))
    (let [raw    (or (:profile flags) (:profile opts) (get env "KB_CLI_PROFILE"))
          as     (:as flags)
          loose? (boolean (:allow-loose? flags))]
      (when (and as (not (and (string? raw) (seq (str/trim raw)))))
        (throw (ex-info "--as needs a profile: set KB_CLI_PROFILE or pass --profile"
                        {:cause :identity-without-profile})))
      (let [profile (when (and (string? raw) (seq (str/trim raw)))
                      (try
                        (op-key/load-profile raw {:principal as :allow-loose? loose?})
                        (catch clojure.lang.ExceptionInfo e
                          (if (:cause (ex-data e))
                            (throw e)
                            (throw (ex-info (.getMessage e)
                                            {:cause :profile-invalid :detail (ex-data e)}
                                            e))))))]
        {:cosmos     cosmos
         :profile    profile
         :transport  (or (:transport profile) :stdio)
         :no-verify? (boolean (:no-verify? flags))
         :kind       (when-let [p (:principal profile)]
                       (:kind (get (try (principals-store/principals-from-env)
                                        (catch Exception _ {}))
                                   p)))
         :opts       opts
         :env        env}))))

(defn- registry-koine
  "The USER-GLOBAL registry as koine config entries, or `{}` when it is
  disabled (`KOSMOS_REGISTRY=off`) or has no path. A MALFORMED registry throws
  `:registry-invalid` naming the file, and a registered store that is GONE
  throws `:no-store-at-path`: the EDN backend would otherwise serve an EMPTY
  cosmos under that peer's key, which is the silent failure this registry
  exists to prevent."
  [env]
  (let [{:keys [status path]} (registry/resolve-path env)]
    (if (= :ok status)
      (let [m (registry/read-registry path)]
        (doseq [[k e] m]
          (when-let [p (:path e)]
            (when-not (.exists (io/file p))
              (throw (ex-info (str "registered store is missing: " p)
                              {:cause :no-store-at-path :path p :key-id k})))))
        m)
      {})))

(defn- koine-for-boot
  "The koine registry and trust for a koine-consuming verb.

  The user-global registry is the FALLBACK, never a co-tenant: an explicit
  `KB_KOINE_EDN` is the WHOLE koine config, which is the order `store.koine`
  documents and implements (`KB_KOINE_EDN` > `$KOSMOS_REGISTRY` > conventional
  — the FIRST source that applies). So the host registry is not READ at all
  when one is given, and its stale entries cannot refuse a boot that was handed
  a complete registry. The `:koine-registry`/`:koine-trust` opts seam
  (`boot-ctx`) behaves the same way, for the same reason."
  [env]
  (let [raw      (get env "KB_KOINE_EDN")
        explicit (when (and (string? raw) (not (str/blank? raw))) raw)
        fallback (if explicit {} (registry-koine env))]
    {:registry (merge (koine-store/registry-from-config fallback)
                      (koine-store/registry-from-env explicit))
     :trust    (merge (koine-store/trust-from-config fallback)
                      (koine-store/trust-from-env explicit))}))

(defn- boot-ctx
  "Boot the shipped path once. `store/verify-cosmos!` runs inside `build-state`
  unless `--no-verify`; any boot failure — integrity, a malformed store, a
  missing datatype — is a STORE refusal (exit 4), never an unexplained 1.

  `:missing-store?` records whether the NAMED path is not there. That is the
  create-state, not an error — refusing it here would forbid `stats` then
  `admit` on a fresh path — but it is recorded at the ONE boot so every verb can
  SAY it instead of answering from the empty cosmos in silence."
  [base]
  (try
    (let [opts     (:opts base)
          ;; An explicit `:koine-registry`/`:koine-trust` is the WHOLE koine
          ;; config (build-state's documented seam): the user-global registry is
          ;; a FALLBACK, so it is not consulted — and cannot poison the boot
          ;; with its stale entries — when the caller supplied one.
          merged   (when (and (:koine? base)
                              (nil? (:koine-registry opts))
                              (nil? (:koine-trust opts)))
                     (koine-for-boot (:env base)))
          kreg     (or (:koine-registry opts) (:registry merged))
          ktrust   (or (:koine-trust opts) (:trust merged))]
      (assoc base
             :missing-store? (not (.exists (io/file (:cosmos base))))
             :state-ref
             (atom (mcp/build-state
                    ;; `:koine-registry`/`:principals` are build-state's documented
                    ;; test seams (it reads the same config from env otherwise);
                    ;; threading them keeps a caller from having to mutate env vars.
                    (cond-> {:cosmos-path (:cosmos base)
                             :transport  (:transport base)
                             :verify     (not (:no-verify? base))
                             ;; the vector tier's root, resolved by the ADAPTER
                             ;; from this surface's env (HOME included); no HOME
                             ;; means the memory tier, which is what keeps a
                             ;; test's injected env hermetic
                             :vector-root (vectier/default-root
                                           (:env base) (get (:env base) "HOME"))}
                      (some? kreg)   (assoc :koine-registry kreg)
                      (some? ktrust) (assoc :koine-trust ktrust)
                      ;; build-state's own opt (`{:enfilade "metadata"}`), the
                      ;; same kind of seam as `:koine-registry`: it lets a caller
                      ;; drive a REAL spine session without mutating env vars, and
                      ;; it is how this surface's metadata leg is testable at all.
                      (some? (:enfilade opts)) (assoc :enfilade (:enfilade opts))
                      (some? (:principals opts))
                      (assoc :principals (:principals opts)))))))
    (catch clojure.lang.ExceptionInfo e
      (if (:cause (ex-data e))
        (throw e)
        (throw (ex-info (.getMessage e)
                        (assoc (ex-data e) :cause :store-boot) e))))
    (catch Exception e
      (throw (ex-info (or (.getMessage e) (str e)) {:cause :store-boot} e)))))

(defn- boot-warning [ctx]
  (when (and ctx (:no-verify? ctx))
    (let [n (:verify-skipped @(:state-ref ctx))]
      (str "WARNING: --no-verify skipped verification of " (or n 0)
           " pieces (the store was NOT checked)\n"))))

(defn- missing-store-note
  "The note for a NAMED store that is not there, else nil. A typo'd path and a
  fresh path are the same input, and a read against the empty cosmos answers
  with an empty document — staying quiet would make the typo invisible. Silent
  when the store exists: a note that always fires is a note nobody reads."
  [ctx]
  (when (:missing-store? ctx)
    (str "NOTE: no store at " (:cosmos ctx)
         " — serving the empty cosmos (the state a new store is created from)\n")))

;; --- the verbs ----------------------------------------------------------------

(defn- v-verify [ctx _ _ _]
  ;; `verify` answers "is the store at this path sound?" — "there is no store
  ;; there" is not a yes. `build-state` would invent an empty cosmos for a
  ;; nonexistent path and verify it trivially; a script author would read that
  ;; exit 0 as "the store is fine". Refuse the missing store as a STORE
  ;; refusal, like an unverifiable one.
  (let [path (:cosmos ctx)]
    (when-not (.exists (io/file path))
      (throw (ex-info (str "no store at " path ": the path does not exist")
                      {:cause :no-store-at-path :path path})))
    (let [st      @(:state-ref ctx)
          skipped (:verify-skipped st)
          n       (count (:hyle (:cosmos st)))]
      (if (some? skipped)
        {:exit  0
         :doc   {:status :ok :verified false :skipped skipped :hyle n}
         :human (str "UNVERIFIED — --no-verify skipped " skipped " of " n " pieces\n")}
        {:exit  0
         :doc   {:status :ok :verified true :hyle n}
         :human (str "OK — " n " piece(s) verified at their own addresses\n")}))))

(defn- v-generation [ctx _ _ _]
  (let [g (scas/file-generation (str (:cosmos ctx) ".gen"))
        n (scas/read-generation g)]
    {:exit  0
     :doc   {:cosmos (:cosmos ctx) :generation n :source (str (:cosmos ctx) ".gen")}
     :human (str "generation " n "\n")}))

(defn- v-config [ctx more _ _]
  (when-not (= "show" (first more))
    (throw (ex-info "usage: cosmos config show" {:cause :bad-flag})))
  (let [principals (try (principals-store/principals-from-env) (catch Exception _ {}))
        registry   (try (koine-store/registry-from-env) (catch Exception _ {}))
        trust      (try (koine-store/trust-from-env) (catch Exception _ {}))
        doc        {:cosmos     (:cosmos ctx)
                    ;; PUBLIC identity only — never key material
                    :principals (into (sorted-map)
                                      (map (fn [[id p]]
                                             [id (cond-> {:kind (:kind p)
                                                          :key-id (:key-id p)}
                                                   (:on-behalf-of p) (assoc :on-behalf-of (:on-behalf-of p))
                                                   (false? (:enabled? p)) (assoc :enabled? false))]))
                                      principals)
                    :koine      {:registry-keys (vec (sort (keys registry)))
                                 :trust         trust}
                    :transport  (:transport ctx)
                    :profile    (when-let [p (:profile ctx)]
                                  {:principal (:principal p)
                                   :kind      (:kind ctx)
                                   :on-behalf-of (:on-behalf-of p)
                                   :key-file  (:key-file p)})}]
    {:exit  0
     :doc   doc
     :human (str "cosmos      " (:cosmos ctx) "\n"
                 "transport   " (name (:transport ctx)) "\n"
                 "principals  " (if (seq principals) (str/join ", " (sort (keys principals))) "(none — dev path)") "\n"
                 "koine keys  " (if (seq registry) (str/join ", " (sort (keys registry))) "(none)") "\n"
                 (when-let [p (:profile ctx)]
                   (str "acting as   " (:principal p) " (" (name (or (:kind ctx) :unknown)) ")\n")))}))

;; --- `init` and the user-global registry --------------------------------------

(defn- abs-path ^String [f] (.getAbsolutePath (io/file f)))

(defn- iso-now ^String []
  (str (.truncatedTo (Instant/now) ChronoUnit/SECONDS)))

(defn- registry-path!
  "The registry file this invocation may read/write, or a typed refusal:
  `KOSMOS_REGISTRY=off` is a DELIBERATE configuration, not an empty registry."
  [ctx]
  (let [{:keys [status path]} (registry/resolve-path (:env ctx))]
    (case status
      :ok path
      :disabled (throw (ex-info "the cosmos registry is disabled (KOSMOS_REGISTRY=off)"
                                {:cause :registry-disabled}))
      :unavailable (throw (ex-info "no registry path: set KOSMOS_REGISTRY, XDG_CONFIG_HOME or HOME"
                                   {:cause :registry-unavailable})))))

(defn- init-registry-path
  "The registry file `init` may write, or nil when `KOSMOS_REGISTRY=off`.

  `off` is the operator telling this PROCESS to ignore the registry, and a
  process told to ignore it MUST NOT write to it — so `init` still mints the
  key and creates the store, and registers nothing. A MISSING path is still a
  refusal: there is nowhere to register and nothing said to skip it."
  [ctx]
  (let [{:keys [status path]} (registry/resolve-path (:env ctx))]
    (case status
      :ok path
      :disabled nil
      :unavailable (throw (ex-info "no registry path: set KOSMOS_REGISTRY, XDG_CONFIG_HOME or HOME"
                                   {:cause :registry-unavailable})))))

(defn- key-id-from-spec
  "The CosmosId an `ed25519:<base64url>` public spec names — the same grammar
  `KB_PRINCIPALS_EDN` uses, so the minted identity can be admitted to a server."
  [spec]
  (let [[alg b64] (str/split (str/trim spec) #":" 2)]
    (when-not (and alg b64)
      (throw (ex-info "the identity public spec is unreadable"
                      {:cause :identity-unpaired :spec spec})))
    (try (identity/key-id-of alg b64)
         (catch clojure.lang.ExceptionInfo e
           (throw (ex-info "the identity public spec is unreadable"
                           {:cause :identity-unpaired :spec spec} e))))))

(defn- entry-for
  "The decided entry shape: absolute path, `:default` disclosure, `:untrusted`
  trust (the two axes never imply one another), the directory's basename, and an
  ISO-8601 instant."
  [dir store]
  {:path        (abs-path store)
   :policy      :default
   :trust       :untrusted
   :name        (.getName (io/file dir))
   :initialized (iso-now)})

(defn- other-keys-for-path
  "Key ids OTHER than `kid` registering this store path — a stale identity's
  leftover, dropped on (re)initialization so one store never answers to two keys."
  [reg store kid]
  (let [p (abs-path store)]
    (vec (keep (fn [[k e]] (when (and (not= k kid) (= p (abs-path (:path e)))) k))
               reg))))

(defn- entry-count-word [n]
  (if (= 1 (long n)) "entry" "entries"))

(defn- init-doc
  [kid store reg-path spec created overwrote registration]
  (cond-> {:key-id kid :path (abs-path store) :registry reg-path
           :registered (some? reg-path)
           :created (boolean created) :public-key spec}
    (some? registration) (assoc :registration registration)
    (seq overwrote) (assoc :overwrote overwrote)))

(defn- init-human
  [{:keys [key-id path registry public-key created overwrote registration]} n]
  (str "cosmos init — " path "\n"
       "  key-id     " key-id "\n"
       "  store      " (if created "created" "already initialized") "\n"
       "  public     " public-key "\n"
       (when (seq overwrote)
         (str "  overwrote  " (str/join ", " overwrote) "\n"))
       (if registry
         (str "  registry   " registry "\n"
              "             " n " " (entry-count-word n) " — run `cosmos registry list`\n")
         (str "  registry   NOT TOUCHED ("
              (case registration :registry-disabled "KOSMOS_REGISTRY=off" "--no-register")
              ")\n"
              "             this run registered nothing — key id and path above only\n"))))

(defn- v-init
  "`cosmos init [dir]`: mint a PER-COSMOS Ed25519 identity, create the EDN store,
  and register key-id → store in the USER-GLOBAL registry. Idempotent by
  default; `--force` is the only re-initialization and reports what it
  overwrote. `--no-register` and `KOSMOS_REGISTRY=off` both leave the registry
  untouched (the latter because a process told to ignore the registry must not
  write to one); the report says which, and that THIS RUN registered nothing —
  never a claim about the cosmos's state, which an earlier run may have set."
  [ctx more flags _]
  (let [dir       (io/file (or (first more) "."))
        store     (io/file dir "cosmos.edn")
        identity  (io/file dir ".kosmos" "identity.edn")
        pub       (io/file dir ".kosmos" "identity.pub")
        force?    (boolean (:force? flags))
        register? (not (:no-register? flags))
        ;; `--no-register` ASKS for no registration and `KOSMOS_REGISTRY=off`
        ;; FORBIDS it: a process told to ignore the registry must not write to
        ;; one, so both mint the key and create the store and register nothing.
        reg-path    (when register? (init-registry-path ctx))
        registration (cond (:no-register? flags) :no-register
                           (nil? reg-path)       :registry-disabled)
        reg       (if reg-path (registry/read-registry reg-path) {})]
    (if (and (.exists pub) (not force?))
      ;; Idempotent: the directory's identity governs; the REGISTRY is repaired
      ;; if it lost the binding, and stale keys for this path are dropped.
      (let [spec (str/trim (slurp pub))
            kid  (key-id-from-spec spec)]
        (when-not (.exists store)
          (throw (ex-info (str "the identity exists but its store is missing: "
                               (abs-path store))
                          {:cause :no-store-at-path :path (abs-path store) :key-id kid})))
        (if-not reg-path
          (let [doc (init-doc kid store nil spec false [] registration)]
            {:exit 0 :doc doc :human (init-human doc 0)})
          (do
            (when-let [e (get reg kid)]
              (when-not (= (abs-path (:path e)) (abs-path store))
                (throw (ex-info "this key id is registered to a DIFFERENT store"
                                {:cause :key-id-conflict :key-id kid
                                 :registered (:path e) :requested (abs-path store)}))))
            (let [stale (other-keys-for-path reg store kid)
                  entry (or (get reg kid) (entry-for dir store))
                  reg'  (-> (apply dissoc reg stale) (assoc kid entry))]
              (when (or (nil? (get reg kid)) (seq stale))
                (registry/write-registry! reg-path reg'))
              (let [doc (init-doc kid store reg-path spec false [] registration)]
                {:exit 0 :doc doc :human (init-human doc (count reg'))})))))
      ;; Mint, or FORCE re-initialize (store reset, NEW key).
      (do
        (when (and (.exists identity) (not force?))
          (throw (ex-info "the identity file exists but its public key is missing"
                          {:cause :identity-unpaired :path (abs-path identity)})))
        (when (and (.exists store) (not force?))
          (throw (ex-info (str "a store already exists: " (abs-path store)
                               " (pass --force to re-initialize)")
                          {:cause :store-exists :path (abs-path store)})))
        (let [overwrote (cond-> []
                          (.exists store)    (conj (abs-path store))
                          (.exists identity) (conj (abs-path identity))
                          (.exists pub)      (conj (abs-path pub)))
              kp    (op-key/generate-keypair)
              kid   (cid/key-id "ed25519" (.getEncoded (.getPublic kp)))
              spec  (op-key/public-spec (.getPublic kp))
              stale (if reg-path (other-keys-for-path reg store kid) [])]
          (io/make-parents identity)
          (atomic/replace-file! store (pr-str c/empty-cosmos))
          (op-key/write-key! identity (.getPrivate kp) {:force? true})
          (atomic/replace-file! pub (str spec "\n"))
          (if-not reg-path
            (let [doc (init-doc kid store nil spec true overwrote registration)]
              {:exit 0 :doc doc :human (init-human doc 0)})
            (let [entry (entry-for dir store)
                  reg'  (-> (apply dissoc reg stale) (assoc kid entry))]
              (registry/write-registry! reg-path reg')
              (let [doc (init-doc kid store reg-path spec true overwrote registration)]
                {:exit 0 :doc doc :human (init-human doc (count reg'))}))))))))

(defn- registry-human
  "The human registry report. It ALWAYS states the file it read and how many
  entries it found; an empty registry says `no cosmoi registered` rather than
  printing nothing."
  [reg-path m]
  (let [n (count m)]
    (str "registry " reg-path " — "
         (if (zero? n) "no cosmoi registered"
             (str n " " (entry-count-word n)))
         "\n"
         (str/join ""
                   (for [[k e] (sort-by key m)]
                     (str "  " k "  " (:name e) "  "
                          (if-let [u (:url e)]
                            (str u "  (LIVE)")
                            (str (:path e)
                                 (when-not (.exists (io/file (:path e))) "  (MISSING)")))
                          "  policy=" (name (:policy e))
                          " trust=" (name (:trust e))
                          "\n"))))))

(defn- unknown-key
  [reg-path k]
  {:status :error :cause {:unknown-key-id {:key-id (str k) :registry reg-path}}})

(defn- v-registry
  "`cosmos registry [list|show|remove|trust|policy|prune]` over the user-global
  registry. A BARE invocation lists — the human should not have to guess the
  subcommand. `prune [--dry-run]` drops entries whose store path is GONE and
  never one whose path exists (a broken store is a different finding)."
  [ctx more flags _]
  (let [sub      (first more)
        args     (vec (rest more))
        reg-path (registry-path! ctx)
        reg      (registry/read-registry reg-path)]
    (cond
      (or (nil? sub) (= "list" sub))
      {:exit 0 :doc reg :human (registry-human reg-path reg)}

      (= "show" sub)
      (let [k (first args)]
        (when-not k
          (throw (ex-info "usage: cosmos registry show <key-id>" {:cause :bad-flag})))
        (if-let [e (get reg (str k))]
          (let [url? (:url e)
                exists? (if url? true (.exists (io/file (:path e))))]
            {:exit 0
             :doc (assoc e :exists exists?)
             :human (str k "  " (:name e) "  " (or url? (:path e))
                         (when url? "  (LIVE)")
                         "  policy=" (name (:policy e))
                         " trust=" (name (:trust e))
                         (when-not exists? "  (MISSING)")
                         "\n")})
          {:exit 1 :doc (unknown-key reg-path k) :err (str "unknown key id: " k "\n")}))

      (= "remove" sub)
      (let [k (first args)]
        (when-not k
          (throw (ex-info "usage: cosmos registry remove <key-id>" {:cause :bad-flag})))
        (if-let [e (get reg (str k))]
          (do (registry/write-registry! reg-path (dissoc reg (str k)))
              {:exit 0
               :doc   {:key-id (str k) :entry e :store-kept true}
               :human (str "removed " k " — the store at " (:path e)
                           " was NOT touched\n")})
          {:exit 1 :doc (unknown-key reg-path k) :err (str "unknown key id: " k "\n")}))

      (= "prune" sub)
      ;; Hygiene, decided by EXISTENCE only: an entry whose :path is gone is
      ;; stale. A store that exists but fails to verify is a DIFFERENT finding —
      ;; pruning it would delete the record of a broken cosmos.
      (let [dry?    (boolean (:dry-run? flags))
            removed (vec (for [[k e] (sort-by key reg)
                               :when (and (:path e)
                                          (not (.exists (io/file (:path e)))))]
                           {:key-id k :path (:path e)}))
            n       (count removed)]
        (when (and (pos? n) (not dry?))
          (registry/write-registry! reg-path (apply dissoc reg (map :key-id removed))))
        {:exit 0
         :doc   {:registry reg-path :dry-run dry? :removed removed :count n}
         :human (str (str/join "" (for [{:keys [key-id path]} removed]
                                    (str "  " key-id "  " path "\n")))
                     (if (zero? n)
                       "no stale entries\n"
                       (str (if dry? "would prune " "pruned ") n " stale "
                            (entry-count-word n)
                            (when dry? " (dry run — nothing written)")
                            "\n")))})

      (= "set-url" sub)
      (let [[k url] args]
        (when-not (and k url)
          (throw (ex-info "usage: cosmos registry set-url <key-id> <http://127.0.0.1:port>"
                          {:cause :bad-flag})))
        (if-let [e (get reg (str k))]
          (do
            ;; Validate loopback policy through the same handler constructor.
            (koine-store/handler-from-config (str k)
              (assoc (dissoc e :path) :url url))
            (let [e' (-> e (dissoc :path) (assoc :url url))]
              (registry/write-registry! reg-path (assoc reg (str k) e'))
              {:exit 0 :doc e'
               :human (str k "  url=" url "  (LIVE)\n")}))
          {:exit 1 :doc (unknown-key reg-path k) :err (str "unknown key id: " k "\n")}))

      (contains? #{"trust" "policy"} sub)
      (let [[k v] args
            trust? (= "trust" sub)
            value  (if trust?
                     (case (str v) "link" :link "untrusted" :untrusted nil)
                     (case (str v) "default" :default "allow-all" :allow-all nil))]
        (when-not (and k value)
          (throw (ex-info (if trust?
                            "usage: cosmos registry trust <key-id> link|untrusted"
                            "usage: cosmos registry policy <key-id> default|allow-all")
                          {:cause :bad-flag})))
        (if-let [e (get reg (str k))]
          (let [e' (assoc e (if trust? :trust :policy) value)]
            (registry/write-registry! reg-path (assoc reg (str k) e'))
            {:exit 0 :doc e'
             :human (str k "  " (name (if trust? :trust :policy)) "=" (name value) "\n")})
          {:exit 1 :doc (unknown-key reg-path k) :err (str "unknown key id: " k "\n")}))

      :else
      (throw (ex-info "usage: cosmos registry list|show|remove|set-url|trust|policy|prune"
                      {:cause :bad-flag})))))

(defn- read-verb
  "The shared shape of the tool-shaped reads: call, wrap, map the refusal."
  [ctx tool-name arguments human-fn]
  (let [{:keys [payload is-error raw]} (tool-call ctx tool-name arguments)]
    (if is-error
      {:exit (exit-for-payload payload)
       :doc  payload
       :err  (str tool-name " refused: " (pr-str payload) "\n")}
      {:exit  0 :doc payload :human (human-fn payload)})))

(defn- v-stats [ctx _ _ _]
  (read-verb ctx "kb_stats" {}
             (fn [p]
               (str "hyle        " (:topos p) "\n"
                    "version     " (:version p) "\n"
                    "vectors     " (:vectors-covered p) "/" (:vectors-total p)
                    (when (pos? (long (or (:vectors-truncated p) 0)))
                      (str " (" (:vectors-truncated p) " truncated)")) "\n"
                    "models      " (str/join ", " (sort (keys (:models p)))) "\n"))))

(defn- v-get [ctx more _ _]
  (let [t (first more)]
    (when-not t (throw (ex-info "usage: cosmos get <topos>" {:cause :bad-flag})))
    (read-verb ctx "kb_hyle_get" {:topos t}
               (fn [p]
                 ;; kb_hyle_get answers the WRAPPER `{:piece … :admitted-at …}`:
                 ;; the instant sits BESIDE the piece, never inside it, so a
                 ;; get -> modify -> admit round trip cannot re-key anything.
                 (let [piece (or (:piece p) p)
                       at    (:admitted-at p)]
                   (str (or (:kind piece) :piece) "  "
                        (str (or (:title piece) (:payload piece) "")) "\n"
                        (when at
                          (str "  admitted-at "
                               (if (or (= :unknown at) (= "unknown" at))
                                 "unknown (predates the admission record)"
                                 at)
                               "\n"))))))))

(defn- page-diagnostics
  "The facts a caller must have and cannot read off the rows, on STDERR so stdout
  stays parseable. Both are consequences of the shipped order, not defects: an
  address cursor cannot shift, and untimed pieces sort last."
  [order payload]
  (let [rows    (if (vector? payload) payload [])
        unknown (count (filter #(let [a (:admitted-at %)]
                                  (or (= :unknown a) (= "unknown" a)))
                               rows))]
    (str
     (when (= "admitted" order)
       (str "page --order admitted is NEWEST-first. --after is an ADDRESS cursor, so no "
            "returned row shifts or repeats; a piece admitted WHILE a crawl runs lands "
            "behind the cursor and is not seen. For everything including arrivals, page "
            "with order=topos and sort by admitted-at yourself.\n"))
     (when (pos? unknown)
       (str "page: " unknown " of " (count rows) " row(s) predate the admission record "
            "(admitted-at unknown) and sort last.\n")))))

(defn- v-page [ctx _ flags _]
  (let [order (:order flags)
        r     (read-verb ctx "kb_page"
                         (cond-> {}
                           (:n flags)     (assoc :n (:n flags))
                           (:after flags) (assoc :after (:after flags))
                           order          (assoc :order order))
                         (fn [p]
                           ;; EVERY row is a map, headers-only or with :piece (the
                           ;; core's one-row-shape rule), so there is no pair branch.
                           (let [rows (if (vector? p) p [])
                                 at   (fn [row]
                                        (let [a (:admitted-at row)]
                                          (if (or (nil? a) (= :unknown a) (= "unknown" a))
                                            "unknown"
                                            (str a))))]
                             (str (when (map? p) (str "total " (:total p) "\n"))
                                  (str/join "\n"
                                            (map (fn [row]
                                                   (str "  " (:topos row) "  "
                                                        (name (or (:kind row) :piece)) "  "
                                                        (at row)))
                                                 rows))
                                  (when (seq rows) "\n")))))]
    (if (:human r)
      (assoc r :err (str (:err r) (page-diagnostics order (:doc r))))
      r)))

(defn- v-cite [ctx more _ _]
  (let [t (first more)]
    (when-not t (throw (ex-info "usage: cosmos cite <topos>" {:cause :bad-flag})))
    (read-verb ctx "kb_cite" {:topos t}
               (fn [p]
                 (str/join "\n"
                           (map (fn [r] (str "  " (or (:ref r) (:topos r) (:origin r)) "  "
                                             (name (or (:kind r) :piece))
                                             (when-let [d (:demiourgos r)] (str "  — " d))))
                                (or (:matches p) (:rows p) (:citations p) [])))))))

(defn- v-render [ctx more flags _]
  (let [t (first more)]
    (when-not t (throw (ex-info "usage: cosmos render <topos>" {:cause :bad-flag})))
    (read-verb ctx "kb_syntagma_render"
               (cond-> {:topos t}
                 (:depth flags)            (assoc :depth (:depth flags))
                 (:max-bytes flags)        (assoc :max_bytes (:max-bytes flags))
                 (:include-editions? flags) (assoc :include_editions true))
               (fn [p]
                 (cond
                   (string? (:text p))    (str (:text p) "\n")
                   (string? (:rendered p)) (str (:rendered p) "\n")
                   (sequential? p)
                   (str/join "\n"
                             (map (fn [row]
                                    (let [piece (:piece row)
                                          text  (or (get-in piece [:block :text])
                                                    (:payload piece)
                                                    (get-in piece [:payload :text]))]
                                      (str "  " (:ref row) "  "
                                           (name (or (:kind piece) :piece)) "  "
                                           (let [s (str text)] (if (> (count s) 120)
                                                                 (str (subs s 0 120) " …") s)))))
                                  p))
                   :else (str (pr-str p) "\n"))))))

(defn- resolve-report
  "The human view of a `kb_resolve` report: the mode that ran, the resolved
  pieces at their BARE topoi, every refusal WITH its typed cause, and the budget
  stats. A refusal is printed, never reduced to a blank line."
  [{:keys [mode ref pieces metadata refusals stats materialized]}]
  (let [pieces   (or pieces {})
        metadata (or metadata {})
        refusals (or refusals {})
        stats    (or stats {})]
    (str "cosmos resolve — " ref "\n"
         "  mode      " (name mode) "\n"
         "  resolved  " (count pieces) " payload, " (count metadata) " metadata\n"
         (when (and (empty? pieces) (seq metadata))
           (str "            policy :default confirms existence without disclosing payload;\n"
                "            `cosmos registry policy <key-id> allow-all` fetches it\n"))
         (str/join "" (for [[t p] (sort-by key pieces)]
                        (str "  " t "  " (name (or (:kind p) :piece)) "\n")))
         (when (seq refusals)
           (str "  refusals  " (count refusals) "\n"
                (str/join "" (for [[rf v] (sort-by key refusals)
                                   :let [c     (:cause v)
                                         cause (when (map? c) (first (keys c)))]]
                              (str "    " rf "  " (or (some-> cause name) "error") "\n")))))
         (when materialized
           (str "  admitted  " (or (:admitted materialized) 0)
                (if (:persisted materialized)
                  " (persisted)"
                  (str " (" (or (:note materialized) "session only") ")"))
                "\n"))
         "  stats     fetches " (:fetches stats)
         ", bytes " (:bytes stats)
         ", handlers " (count (:handlers stats)) "\n")))

(defn- v-resolve
  "`kb_resolve` over the registry: report-only is a READ (ungated, never touches
  the served cosmos); `--materialize` is a WRITE that admits the window, so it
  goes through the gate like any mutating call and a refusal is exit 3.

  `budgets` stays an MCP-only refinement: the CLI does not invent a flag grammar
  for it, and the usage text says so."
  [ctx more flags _]
  (let [r (first more)]
    (when-not r
      (throw (ex-info "usage: cosmos resolve <ref> [--materialize]" {:cause :bad-flag})))
    (let [materialize? (boolean (:materialize? flags))
          {:keys [payload is-error]} (tool-call ctx "kb_resolve"
                                                (cond-> {:ref r}
                                                  materialize? (assoc :materialize true)))]
      (if is-error
        {:exit (exit-for-payload payload)
         :doc  payload
         :err  (str "kb_resolve refused: " (pr-str payload) "\n")}
        (let [mode (if materialize? :materialize :report-only)
              doc  (assoc payload :ref r :mode mode)]
          {:exit 0 :doc doc :human (resolve-report doc)})))))

(defn- v-search [ctx more flags _]
  (let [q (first more)]
    (when-not q (throw (ex-info "usage: cosmos search <query>" {:cause :bad-flag})))
    (let [{:keys [payload is-error]} (tool-call ctx "kb_search"
                                                (cond-> {:query q}
                                                  (:mode flags)   (assoc :mode (:mode flags))
                                                  (:limit flags)  (assoc :limit (:limit flags))
                                                  (:model flags)  (assoc :model (:model flags))
                                                  (:policy flags) (assoc :lexical_policy (:policy flags))))]
      (if is-error
        {:exit (exit-for-payload payload) :doc payload
         :err (str "kb_search refused: " (pr-str payload) "\n")}
        (let [hits (hits-of payload)
              leg  (or (:mode flags) (if (map? payload) "semantic" "lexical"))]
          {:exit  0
           :doc   (cond-> {:query q :leg (keyword leg) :hits hits}
                    (map? payload) (merge (dissoc payload :hits)))
           :human (str "leg       " leg "\n"
                       "hits      " (count hits) "\n"
                       (str/join "\n" (map (fn [h] (str "  " (:topos h) "  " (:score h))) hits))
                       (when (seq hits) "\n"))})))))

(defn- v-ask [ctx more flags _]
  (let [q (first more)]
    (when-not q (throw (ex-info "usage: cosmos ask <question>" {:cause :bad-flag})))
    (let [leg (pick-leg {:models (models-of ctx)} flags)
          {:keys [payload is-error]} (tool-call ctx "kb_ask"
                                                (cond-> {:query q :mode (name leg)}
                                                  (:limit flags) (assoc :limit (:limit flags))
                                                  (:model flags) (assoc :model (:model flags))))
          hits (hits-of payload)]
      (if is-error
        {:exit (exit-for-payload payload) :doc payload
         :err  (str "kb_ask refused: " (pr-str payload) "\n")}
        (let [per-term (when (zero? (count hits)) (per-term-diagnostic ctx q))]
          {:exit  0
           :doc   (cond-> {:query q :leg leg :mode (name leg)
                           :hits hits :degraded (boolean (:degraded payload))
                           :citations (mapv (fn [h] {:topos (:topos h) :score (:score h)
                                                     :citations (:citations h)}) hits)}
                    (:limit flags)      (assoc :limit (:limit flags))
                    (:cause payload)    (assoc :cause (:cause payload))
                    (:indexing payload) (assoc :indexing (:indexing payload))
                    (seq per-term)      (assoc :per-term per-term)
                    (and (seq per-term) (= :lexical leg))
                    (assoc :suggestion "lexical found nothing; the semantic leg may answer this — pass --mode semantic"))
           :human (str "cosmos ask — " (pr-str q) "\n"
                       "  leg       " (name leg) "\n"
                       (when (:degraded payload)
                         (str "  DEGRADED  " (pr-str (:cause payload)) "\n"))
                       (when-let [hint (:hint payload)] (str "  HINT      " hint "\n"))
                       "  hits      " (count hits) "\n"
                       (str/join "\n" (map (fn [h] (str "  " (:topos h) "  " (:score h)
                                                        (when (seq (:citations h))
                                                          (str "  (" (count (:citations h)) " citation(s))"))))
                                           hits))
                       (when (seq hits) "\n")
                       (when (seq per-term)
                         (str "  per-term  "
                              (str/join "  " (map (fn [{:keys [term hits]}]
                                                    (str term "=" (if (pos? hits) hits 0)))
                                                  per-term))
                              "\n"
                              "  hint      the semantic leg may answer this; pass --mode semantic\n")))})))))

(defn- require-ingest-author!
  "Ingest drivers REQUIRE an explicit `<operator>/<agent>` author (AGENTS.md:
  no silent generic build default). Absent/invalid is a usage refusal (exit 2)."
  [flags]
  (let [a (:author flags)]
    (when-not (ingest/valid-author? a)
      (throw (ex-info (if (or (nil? a) (str/blank? (str a)))
                        "ingest requires --author <operator>/<agent>"
                        "ingest --author must have the shape <operator>/<agent>")
                      {:cause (if (or (nil? a) (str/blank? (str a)))
                                :missing-author :bad-author)})))))

(defn- ingest-persist!
  "Persist a successful ingest through the one session durability path after
  verifying the new cosmos. Returns nil."
   [ctx r]
   (when (= :ok (:status r))
     (let [state-ref (:state-ref ctx)
           k (:kosmos r)]
       (when k
         (store/verify-cosmos! k)
         (swap! state-ref assoc :cosmos k)
         (session/persist-cosmos! state-ref))))
   nil)

(defn- ingest-summary
   "Agent-facing summary: topoi and counts, never the full block payloads."
   [r]
   (if (= :ok (:status r))
     (let [res (:result r)]
       (if (:dry-run res)
         (assoc res :status :ok)
         (-> res
             (dissoc :document)
             (assoc :status :ok
                    :block-count (count (:blocks res)))
             (update :blocks #(mapv (fn [b] (select-keys b [:topos])) %))
             (update :source #(when % (select-keys % [:topos :metadata])))
             (assoc :diff (:diff r)
                    :book (:book r)
                    :generator (:generator r)))))
     (-> r
         (dissoc :prepared)
         (assoc :status :error
                :cause (:cause r)
                :diff (:diff r)))))

(defn- ingest-human [doc]
   (let [pages (:pages doc)]
     (str (when (:dry-run doc) "DRY RUN (nothing written)\n")
          "format      " (name (or (:format doc) :unknown)) "\n"
          "title       " (:title doc) "\n"
          "book        " (:book doc) "\n"
          (when (:document-topos doc) (str "document    " (:document-topos doc) "\n"))
          (when (:block-count doc) (str "blocks      " (:block-count doc) "\n"))
          (when (:idempotent doc) (str "idempotent  " (:idempotent doc) "\n"))
          (when pages
            (str "diff        pages " (count pages)
                 " added " (:added-total doc) " removed " (:removed-total doc)
                 " changes? " (:changes? doc) "\n"
                 (str/join "" (map (fn [p]
                                     (str "  page " (:page p) "  " (name (:status p))
                                          (when (seq (:added p)) (str "  +" (count (:added p))))
                                          (when (seq (:removed p)) (str "  -" (count (:removed p))))
                                          "\n"))
                                   pages)))))))

(defn- v-ingest [ctx more flags _]
   (let [[fmt-s file] more
         fmt (ingest/format-keyword fmt-s)]
     (when-not (and fmt file)
       (throw (ex-info "usage: cosmos ingest <pdf|epub|html|md|txt> <file> --author <operator>/<agent> [--kind K] [--dry-run]"
                       {:cause :bad-flag})))
     (require-ingest-author! flags)
     (let [f (io/file file)
           kosmos (:cosmos @(:state-ref ctx))
           r (ingest/ingest-file kosmos f fmt
                                 (cond-> {:dry-run? (:dry-run? flags)
                                          :kind (:kind flags)
                                          :demiourgos (:author flags)}
                                   (:kind flags) (assoc :kind (:kind flags))))]
       (if (not= :ok (:status r))
         {:exit 1 :doc (ingest-summary r)
          :err (str "ingest refused: " (pr-str (:cause r)) "\n")}
         (do (when-not (:dry-run? flags) (ingest-persist! ctx r))
             (let [doc (ingest-summary r)]
               {:exit 0 :doc doc :human (ingest-human doc)}))))))

(defn- v-ingest-dir [ctx more flags _]
   (let [[a b] more
         [fmt dir-s] (if (and (ingest/format-keyword a) b)
                       [(ingest/format-keyword a) b]
                       [nil a])
         dir (io/file (or dir-s "."))]
     (when-not dir-s
       (throw (ex-info "usage: cosmos ingest-dir <dir> --author <operator>/<agent> [--filter GLOB] [--kind K] [--dry-run]"
                       {:cause :bad-flag})))
     (require-ingest-author! flags)
     (let [files (ingest/list-files dir (:filter flags))
           opts (cond-> {:dry-run? (:dry-run? flags)
                         :demiourgos (:author flags)}
                  (:kind flags) (assoc :kind (:kind flags)))
           state-ref (:state-ref ctx)
           loop-result
           (loop [fs files, k (:cosmos @state-ref), rows [], ok 0, skipped 0, errors 0]
             (if (empty? fs)
               {:k k :rows rows :ok ok :skipped skipped :errors errors}
               (let [f (first fs)
                     ffmt (or fmt (ingest/extension-format f))]
                 (if-not ffmt
                   (recur (rest fs) k
                          (conj rows {:file (.getPath f) :status :skipped
                                      :reason :unsupported-extension})
                          ok (inc skipped) errors)
                   (let [r (ingest/ingest-file k f ffmt opts)]
                     (if (= :ok (:status r))
                       (do
                         (when-not (:dry-run? flags)
                           (ingest-persist! ctx r))
                         (recur (rest fs)
                                (or (:kosmos r) k)
                                (conj rows (assoc (ingest-summary r) :file (.getPath f)))
                                (inc ok) skipped errors))
                       (recur (rest fs) k
                              (conj rows (assoc (ingest-summary r) :file (.getPath f)))
                              ok skipped (inc errors))))))))]
       {:exit (if (pos? (:errors loop-result)) 1 0)
        :doc {:directory (.getPath dir)
              :files (count files)
              :ok (:ok loop-result)
              :skipped (:skipped loop-result)
              :errors (:errors loop-result)
              :rows (:rows loop-result)}
        :human (str "ingest-dir " (.getPath dir) ": " (count files) " file(s), "
                    (:ok loop-result) " ok, " (:skipped loop-result) " skipped, "
                    (:errors loop-result) " error(s)\n"
                    (str/join "" (map (fn [r]
                                        (str "  " (:file r) "  " (name (:status r))
                                             (when-let [c (:cause r)] (str "  " (pr-str c)))
                                             "\n"))
                                      (:rows loop-result))))})))

(defn- v-persist [ctx _ _ _]
  (let [{:keys [status] :as r} (session/barrier! (:state-ref ctx))]
    (if (= :ok status)
      {:exit  0 :doc r
       :human (str "persisted" (when (:scope r) (str " (" (name (:scope r)) ")")) "\n")}
      {:exit  1 :doc r :err (str "persist failed: " (pr-str r) "\n")})))

(defn serve-plan
  "The decision `cosmos serve` makes — a PURE function so it is
  MEASURED LIMIT (2026-12-01, kb-lead finding): `v-serve` SPAWNS this command and waits on it; it does NOT
  replace the launcher's process image, and a JVM cannot do that (ProcessBuilder always forks; `sh -c exec`
  only replaces the intermediate shell, leaving the server as a child - measured: launcher pid 328861 killed,
  server pid 328917 still bound to the port). Consequences, stated so no reader believes otherwise: one extra
  idle JVM per serve, signals do not forward, and killing the launcher ORPHANS the server still holding its
  port. The in-process fix is to run the ns's -main in THIS JVM and pass the plan's env through arguments the
  server reads, not through getenv; that is a design change, not a one-line edit.
  The decision `cosmos serve` makes — a PURE function so it is testable: the
  argv and env to hand to `exec`, which REPLACES this process (design §11 Q4: no
  child supervisor, signals and exit status are the server's). `--http` (or a
  `--port`/`--host`) selects the streamable-HTTP server; otherwise the stdio
  server."
  [{:keys [cosmos http? port host token]}]
  (let [http (or http? (some? port) (some? host))]
    {:exec (if http
             ["clojure" "-M" "-m" "knowledgebase.transport.http"]
             ["clojure" "-M" "-m" "knowledgebase.mcp"])
     :env  (cond-> {"KB_COSMOS" (str cosmos)}
             http        (assoc "KB_HTTP_PORT" (str (or port 8080)))
             host        (assoc "KB_HTTP_HOST" (str host))
             token       (assoc "KB_AUTH_TOKEN" (str token)))}))

(defn- v-serve [ctx _ flags _]
  (let [{:keys [exec env]} (serve-plan (assoc flags :cosmos (:cosmos ctx)))]
    (binding [*out* *err*]
      (println "cosmos serve: replacing this process with" (str/join " " exec)))
    (let [pb (java.lang.ProcessBuilder. ^java.util.List (vec exec))]
      (.putAll (.environment pb) ^java.util.Map env)
      (.inheritIO pb)
      (let [p (.start pb)]
        (System/exit (.waitFor p))))))

(defn- theke-required! [flags k usage]
  (let [v (get flags k)]
    (when-not (and (string? v) (seq (str/trim v)))
      (throw (ex-info usage {:cause :bad-flag})))))

(defn- theke-boot [ctx]
  (when-not (and (string? (:cosmos ctx)) (seq (str/trim (:cosmos ctx))))
    (throw (ex-info "no cosmos given: pass --cosmos or set KB_COSMOS"
                    {:cause :no-cosmos})))
  (if (:state-ref ctx)
    ctx
    (boot-ctx (assoc ctx :koine? false))))

(defn- theke-read [flags]
  (theke-required! flags :in
                   "cosmos theke requires --in FILE")
  (let [f (io/file (:in flags))]
    (try
      {:file f :theka (theke/decode (slurp f))}
      (catch Exception e
        (throw (ex-info (.getMessage e) {:cause :bad-theke :path (.getPath f)} e))))))

(defn- theke-export! [ctx flags]
  (let [ctx    (theke-boot ctx)
        kosmos (:cosmos @(:state-ref ctx))
        aspects (when (:aspects flags)
                  (->> (str/split (:aspects flags) #",")
                       (map str/trim)
                       (remove str/blank?)
                       (map keyword)
                       set))
        th (theke/ekloge kosmos
                         (cond-> {:root (:root flags)
                                  :closure (or (:closure flags) 1)
                                  :ekloge (keyword (or (:ekloge flags) "closed"))}
                           (seq aspects) (assoc :aspects aspects)))
        th (if (:reproducible? flags) (dissoc th :made-by) th)
        out (:out flags)]
    (when (and out (not (str/blank? out)))
      (atomic/replace-file! out (theke/encode th)))
    {:exit  0
     :doc   th
     :human (str "theke exported: " (count (:hyle th)) " piece(s), "
                 "closure " (:closure th) " (" (name (:ekloge th)) ")\n"
                 "pinax " (or (:digest th) (:pinax-digest th)) "\n"
                 (when out (str "out " (abs-path out) "\n")))}))

(defn- theke-show! [flags]
  (let [{:keys [file theka]} (theke-read flags)
        v (theke/verify c/empty-cosmos theka)
        doc {:theke (.getPath file)
             :theka (:theka theka)
             :origin (:origin theka)
             :ekloge (:ekloge theka)
             :closure (:closure theka)
             :root (:root theka)
             :count (count (:hyle theka))
             :pinax (:pinax theka)
             :digest (or (:digest theka) (:pinax-digest theka))
             :verification v}]
    {:exit 0 :doc doc
     :human (str "theke " (.getPath file) "\n"
                 "  pieces " (:count doc) "\n"
                 "  pinax  " (:digest doc) "\n"
                 "  verify " (if (:ok? v) "OK" "REFUSED") "\n")}))

(defn- theke-diff! [ctx flags]
  (let [ctx (theke-boot ctx)
        {:keys [theka]} (theke-read flags)
        d (theke/diff (:cosmos @(:state-ref ctx)) theka)]
    {:exit 0 :doc d
     :human (str "new " (count (:new d)) "  same " (count (:same d))
                 "  refused " (count (:refused d)) "\n")}))

(defn- theke-admit! [ctx flags]
  (let [ctx (theke-boot ctx)
        {:keys [theka file]} (theke-read flags)]
    (if (:dry-run? flags)
      (let [d (theke/diff (:cosmos @(:state-ref ctx)) theka)]
        {:exit 0 :doc d
         :human (str "DRY RUN (nothing written)\n"
                     "new " (count (:new d)) "  same " (count (:same d))
                     "  refused " (count (:refused d)) "\n")})
      (let [g (theke/germinate (:cosmos @(:state-ref ctx)) theka)
            v (:verification g)]
        (cond
          (not (:ok? v))
          {:exit 4 :doc g
           :err (str "theke admit refused: " (pr-str (:refused g)) "\n")}

          (seq (:refused g))
          {:exit 4 :doc g
           :err (str "theke admit refused: " (pr-str (:refused g)) "\n")}

          :else
          (let [admitted (:admitted g)]
            (when (pos? admitted)
              (store/verify-cosmos! (:kosmos' g))
              (swap! (:state-ref ctx) assoc :cosmos (:kosmos' g))
              (session/persist-cosmos! (:state-ref ctx)))
            {:exit 0 :doc (assoc g :file (.getPath file) :persisted (pos? admitted))
             :human (str "theke admit: " admitted " admitted, "
                         (:idempotent g) " already here, 0 refused\n")}))))))

(defn- v-theke
  "θήκη: cut a case out of one kosmos, or replay one into another."
  [ctx more flags _]
  (case (first more)
    "export" (theke-export! ctx flags)
    "show"   (theke-show! flags)
    "diff"   (theke-diff! ctx flags)
    "admit"  (theke-admit! ctx flags)
    (throw (ex-info "usage: cosmos theke export|show|diff|admit …" {:cause :bad-flag}))))

(def ^:private verbs
  {"verify"     {:fn v-verify     :boot? true}
   "stats"      {:fn v-stats      :boot? true}
   "generation" {:fn v-generation :boot? false}
   "config"     {:fn v-config     :boot? false}
   "get"        {:fn v-get        :boot? true}
   "page"       {:fn v-page       :boot? true}
   "cite"       {:fn v-cite       :boot? true}
   "render"     {:fn v-render     :boot? true}
   "resolve"    {:fn v-resolve    :boot? true :koine? true}
   "init"       {:fn v-init       :boot? false :cosmos? false}
   "registry"   {:fn v-registry   :boot? false :cosmos? false}
   "search"     {:fn v-search     :boot? true}
   "ask"        {:fn v-ask        :boot? true}
   "persist"    {:fn v-persist    :boot? true}
   "theke"      {:fn v-theke      :boot? false :cosmos? false}
   "ingest"     {:fn v-ingest     :boot? true}
   "ingest-dir" {:fn v-ingest-dir :boot? true}
   "serve"      {:fn v-serve      :boot? false}})

;; --- the entry points ---------------------------------------------------------

(defn- exit-for-exception [e]
  (let [d (ex-data e) c (:cause d)]
    (cond
      (#{:bad-flag :no-cosmos :identity-without-profile :key-file-missing
         :key-file-unreadable :key-file-bad-format :key-file-readable-by-others
         :key-directory-writable-by-others :profile-invalid
         :profile-missing-principal :profile-missing-key-file
         :registry-disabled :registry-unavailable
         :missing-author :bad-author} c) 2
      (or (:topos d) (:unverifiable d) (:derived d) (= :store-boot c)
          (= :no-store-at-path c) (= :registry-invalid c) (= :bad-theke c)) 4
      (#{:not-a-map :unsupported-alg :bad-key-encoding} c)           2
      :else                                                          1)))

(defn- exception-result [e]
  (let [exit (exit-for-exception e)
        d    (ex-data e)
        cause (:cause d)]
    {:exit exit :out ""
     :err  (str (if cause
                  (str (name cause) ": " (pr-str (dissoc d :cause)))
                  (or (.getMessage ^Exception e) (str e)))
                "\n")}))

(defn run
  "The testable core of the CLI: no `System/exit`, no direct stdout. Returns
  `{:exit n :out s :err s}`."
  [args opts]
  (try
    (let [{:keys [positional flags]} (parse-flags args)]
      (cond
        (:help? flags)
        {:exit 0 :out (usage-text) :err ""}

        (empty? positional)
        {:exit 2 :out "" :err (str "no verb given\n" (usage-text))}

        :else
        (let [verb (first positional) more (vec (rest positional))]
          (if-some [{:keys [fn boot? cosmos? koine?]} (get verbs verb)]
            (let [base (resolve-base flags opts (not= false cosmos?))
                  ctx  (if boot? (boot-ctx (assoc base :koine? koine?)) base)
                  r    (fn ctx more flags base)]
              {:exit (:exit r)
               :out  (render (:doc r) (:human r) flags)
               :err  (str (missing-store-note ctx) (boot-warning ctx) (:err r))})
            {:exit 2 :out ""
             :err  (str "unknown verb: " verb "\n" (usage-text))}))))
    (catch clojure.lang.ExceptionInfo e (exception-result e))
    (catch Exception e (exception-result e))))

(defn -main
  "Wire the CLI: run, print, exit."
  [& args]
  (let [{:keys [exit out err]} (run (vec args) {})]
    (when (seq out) (print out) (flush))
    (when (seq err) (binding [*out* *err*] (print err) (flush)))
    (flush)
    (System/exit (int exit))))
