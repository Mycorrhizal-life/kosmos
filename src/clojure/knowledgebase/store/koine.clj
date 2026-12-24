(ns knowledgebase.store.koine
  "F2b: the local-file `CosmosHandler` registry — the boring, network-free way
  to make `kb_resolve` exercisable.

  This is an ADAPTER namespace (under `store/`, so I/O confinement holds): it
  reads cosmos EDN files through the existing EDN backend
  (`knowledgebase.store.edn`) and wraps each as an in-memory
  `knowledgebase.koine/CosmosHandler`. Live/network handlers are F2c.

  ## Configuration — `KB_KOINE_EDN`, and the host registry

  An EDN map from key-id (a 64-hex CosmosId) to a handler config:

      {\"<key-id>\" {:path   \"path/to/cosmos.edn\"   ; required
                      :policy :default               ; :default | :allow-all
                      :trust  :untrusted}}           ; :untrusted | :link

  A boot reads the FIRST source that applies, in this order:

      KB_KOINE_EDN (inline EDN or a path)   >   $KOSMOS_REGISTRY (a path)
        >   $XDG_CONFIG_HOME/kosmos/cosmoi.edn
        >   ~/.config/kosmos/cosmoi.edn
        >   {} (empty: every resolve refuses :unknown-key-id)

  `$KOSMOS_REGISTRY=off|false|no|0` DISABLES the conventional fallback (an
  explicit `KB_KOINE_EDN` still wins; a `$KOSMOS_REGISTRY` PATH is read only
  when the off switch is not in effect). The parsing is the shared
  `knowledgebase.store.config/read-config`, the same one the principals config
  uses, and every failure THROWS at boot NAMING THE FILE it came from: a
  malformed registry must never degrade to an empty one.

  A resolved entry whose `:path` does not EXIST is not a boot failure and not
  an empty cosmos: it is registered as a STALE entry that refuses at RESOLVE
  time with `{:stale-registry-entry {:key-id … :path … :missing true}}`, and
  every other entry keeps working. The `:trust` axis is read from the same
  source as the handlers.

  ## Semantics

  The cosmos file is read ONCE, at registry build time: a snapshot. A changed
  file is picked up on the next boot. `:policy` selects the DISCLOSURE policy as
  data (`:default` denies payload but allows structural metadata; `:allow-all`
  is what an open universe publishes) — the same predicate shape F2a defined.
  `:trust` is the SEPARATE, orthogonal axis (what a peer may ASK FOR), and the
  only tier is `:link`, which permits cross-cosmos LINK AUTHORING; the default
  `:untrusted` refuses it (`:insufficient-trust`) no matter how permissive
  `:policy` is."
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [knowledgebase.cosmos-id :as cid]
            [knowledgebase.koine :as koine]
            [knowledgebase.store :as store]
            [knowledgebase.store.config :as config]
            [knowledgebase.store.edn :as sedn]
            [knowledgebase.transport.koine :as transport-koine])
  (:import (java.net URI)))

(def ^:private policies
  "The policy names an EDN config may carry (predicates are functions, so the
  wire spelling is a keyword)."
  {:default   koine/default-policy
   :allow-all koine/allow-all-policy})

(def ^:private off-values
  "The `$KOSMOS_REGISTRY` spellings that DISABLE the conventional fallback."
  #{"off" "false" "no" "0"})

(defn kosmos-registry-off?
  "True when `$KOSMOS_REGISTRY` says `off|false|no|0` (case-insensitive)."
  [env]
  (contains? off-values
             (str/lower-case (str/trim (str (or (get env "KOSMOS_REGISTRY") ""))))))

(defn- present [v]
  (when (and (string? v) (not (str/blank? v))) v))

(defn conventional-registry-paths
  "The conventional host-registry candidates, in precedence order:
  `$XDG_CONFIG_HOME/kosmos/cosmoi.edn` then `~/.config/kosmos/cosmoi.edn`
  (`xdg-config-dir` supplies the XDG default, so an unset XDG collapses the
  two into one candidate)."
  [env home]
  (distinct [(str (config/xdg-config-dir env home) "/kosmos/cosmoi.edn")
             (str home "/.config/kosmos/cosmoi.edn")]))

(defn config-source
  "PURE resolution of the registry config and of WHERE it came from:
  `{:config <map> :source {:kind … :path …}}`. Every level is parsed by
  `store.config/read-config`, so a malformed file THROWS naming the file.
  `exists?` is injected (path -> boolean) so the resolution is testable without
  touching a filesystem (the `transport.ort` precedent).

  The ORDER is `store.config/layered`'s; this function supplies the layers and
  keeps what is specific to this setting: inline-EDN grammar, the
  `KOSMOS_REGISTRY` off switch, and the existence gate on conventional files."
  [env home exists?]
  (let [explicit (present (get env "KB_KOINE_EDN"))
        host     (present (get env "KOSMOS_REGISTRY"))
        off?     (kosmos-registry-off? env)
        {:keys [value source]}
        (config/layered
         (concat
          [{:kind :kb-koine-edn :value explicit}]
          (when-not off?
            [{:kind :kosmos-registry :value host :path host}])
          (when-not off?
            (for [p (conventional-registry-paths env home)]
              {:kind :conventional :value p :path p :accept exists?}))))]
    (case (:kind source)
      :kb-koine-edn
      {:config (config/read-config "KB_KOINE_EDN" value) :source source}

      :kosmos-registry
      {:config (config/read-config (str "KOSMOS_REGISTRY " value) value)
       :source source}

      :conventional
      {:config (config/read-config (str "kosmos registry " value) value)
       :source source}

      {:config {} :source {:kind (if off? :disabled :absent)}})))

(defn config-for-env
  "`config-source` over the real environment and filesystem. 0-arity reads the
  process environment; the 2-arity takes an injected env map and home."
  ([] (config-for-env (System/getenv) (System/getProperty "user.home")))
  ([env home] (config-source env home #(.exists (io/file %)))))

;; A registered entry whose cosmos file does not exist. It carries the typed
;; entry the resolve path reports (`:stale`), and behaves as an empty cosmos if
;; anything ever reads it directly.
(defrecord StaleHandler [stale]
  koine/CosmosHandler
  (exists? [_ _] false)
  (fetch [_ _] nil)
  (links-from [_ _] [])
  (metadata [_ _] nil)
  (policy [_] koine/default-policy))

(defrecord LazyHandler [key-id path policy load]
  koine/CosmosHandler
  (exists? [_ topos]
    (koine/exists? @load topos))
  (fetch [_ topos]
    (koine/fetch @load topos))
  (links-from [_ topos]
    (koine/links-from @load topos))
  (metadata [_ topos]
    (koine/metadata @load topos))
  (policy [_] policy))

(defn validate-serve-command!
  "Optional registry `:serve` command vector is opaque product data: a
  non-empty vector of non-blank strings. It is never interpreted or
  dispatched by this namespace."
  [key-id serve]
  (when (and (some? serve)
             (not (and (vector? serve)
                       (seq serve)
                       (every? #(and (string? %) (not (str/blank? %))) serve))))
    (throw (ex-info "koine registry entry :serve must be a non-empty vector of non-blank strings"
                    {:key-id key-id :serve serve})))
  serve)

(defn stale-entries
  "The `{key-id {:key-id … :path … :missing true}}` map of the registry's stale
  entries (empty when every registered path exists). They ride the registry's
  METADATA, so the registry stays the plain `{key-id -> handler}` map the pure
  core reads."
  [registry]
  (or (::stale (meta registry)) {}))

(defn- load-handler
  "Restore and wrap one cosmos file. Called lazily on first handler use, so a
  registry boot validates configs without loading every registered store into
  the JVM heap at once."
  [key-id path pol]
  (try
    (koine/mem-handler (store/restore (sedn/edn-store path))
                       {:key-id key-id :policy pol})
    (catch Exception e
      (throw (ex-info (str "koine registry entry " path
                           " is not a readable cosmos")
                      {:key-id key-id :path path} e)))))

(defn- loopback-host? [host]
  (contains? #{"127.0.0.1" "::1" "[::1]" "localhost"} (str/lower-case (or host ""))))

(defn validate-url!
  "F2c URL entries are HTTP(S) loopback only by default; a non-loopback host
  requires an explicit non-blank KB_KOINE_ALLOW_URLS escape."
  [key-id url]
  (when-not (and (string? url) (not (str/blank? url)))
    (throw (ex-info "koine handler URL must be a non-blank string"
                    {:key-id key-id :url url})))
  (let [u (try (URI/create url)
               (catch Exception e
                 (throw (ex-info "koine handler URL is not a valid URI"
                                 {:key-id key-id :url url} e))))
        scheme (some-> (.getScheme u) str/lower-case)
        host (.getHost u)]
    (when-not (#{"http" "https"} scheme)
      (throw (ex-info "koine handler URL must be http or https"
                      {:key-id key-id :url url})))
    (when (or (str/blank? host) (some? (.getUserInfo u)))
      (throw (ex-info "koine handler URL needs a host and no userinfo"
                      {:key-id key-id :url url})))
    (when (and (not (loopback-host? host))
               (str/blank? (System/getenv "KB_KOINE_ALLOW_URLS")))
      (throw (ex-info "koine handler URL is not loopback; set KB_KOINE_ALLOW_URLS to allow it"
                      {:key-id key-id :url url :host host})))
    url))

(defn handler-from-config
  "One `key-id -> CosmosHandler`, from a config map `{:path ... :policy ...}`
  or `{:url ... :policy ...}` (path XOR url). A path is loaded LAZILY on first
  handler use; a URL builds a lazy HTTP adapter (F2c)."
  [key-id {:keys [path url policy serve] :as config}]
  (when-not (cid/valid-key-id? key-id)
    (throw (ex-info "koine registry key is not a 64-hex CosmosId"
                    {:key-id key-id})))
  (let [path (cond (instance? java.io.File path) (.getPath ^java.io.File path)
                   (instance? java.nio.file.Path path) (str path)
                   :else path)
        url  (cond (instance? java.net.URI url) (str url) :else url)
        has-path (boolean (and (string? path) (not (str/blank? path))))
        has-url  (boolean (and (string? url) (not (str/blank? url))))]
    (when (= has-path has-url)
      (throw (ex-info "koine handler config needs exactly one of :path or :url"
                      {:key-id key-id :config config}))))
  (validate-serve-command! key-id serve)
  (let [pol (or (get policies (or policy :default))
                (throw (ex-info "unknown koine policy"
                                {:key-id key-id :policy policy
                                 :known (set (keys policies))})))]
    (cond
      (and (string? url) (not (str/blank? url)))
      (transport-koine/http-handler (validate-url! key-id url) {:policy pol :key-id key-id})

      (and (string? path) (not (str/blank? path)))
      (if (.exists (io/file path))
        (->LazyHandler key-id path pol
                       (delay (load-handler key-id path pol)))
        (->StaleHandler {:key-id key-id :path path :missing true}))

      :else
      (throw (ex-info "koine handler config missing :path or :url"
                      {:key-id key-id :config config})))))

(defn registry-from-config
  "Builds the `{key-id -> handler}` registry from a parsed config map. Keys may
  be strings (the EDN spelling) or keywords. A registered `:path` that does not
  exist becomes a `StaleHandler` (typed at resolve time, never a boot failure),
  and its entry rides the registry's metadata — see `stale-entries`."
  [config]
  (let [pairs (map (fn [[k v]]
                     (let [k (name k)]
                       [k (handler-from-config k v)]))
                   config)
        stale (into {}
                    (keep (fn [[k h]]
                            (when-let [s (:stale h)] [k s])))
                    pairs)]
    (with-meta (into {} pairs) {::stale stale})))

(def ^:private trust-tiers #{:untrusted :link})

(defn trust-from-config
  "The `{key-id -> trust-tier}` map from a parsed config map — the per-peer,
  explicit, revocable grant for cross-cosmos LINK AUTHORING. `:trust` is
  `:untrusted` (the default) or `:link`; an unknown tier throws loudly."
  [config]
  (into {}
        (map (fn [[k v]]
               (let [k (name k)
                     t (or (:trust v) :untrusted)]
                 (when-not (cid/valid-key-id? k)
                   (throw (ex-info "koine registry key is not a 64-hex CosmosId" {:key-id k})))
                 (when-not (trust-tiers t)
                   (throw (ex-info "unknown koine trust tier"
                                   {:key-id k :trust t :known trust-tiers})))
                 [k t])))
        config))

(defn- read-config
  "This namespace's view of the shared reader: `KB_KOINE_EDN` names it in the
  failure messages (see `knowledgebase.store.config`)."
  [raw]
  (config/read-config "KB_KOINE_EDN" raw))

(defn registry-from-env
  "The `{key-id -> handler}` registry from the first configured source:
  `KB_KOINE_EDN` > `$KOSMOS_REGISTRY` > the conventional host registry > `{}`.
  Absent/blank everywhere yields `{}` (every resolve refuses
  `:unknown-key-id`). The 1-arity keeps the ORIGINAL meaning — an explicit raw
  value, inline EDN or a path (tests and callers that already resolved one);
  the 2-arity takes an injected env map and home."
  ([] (registry-from-config (:config (config-for-env))))
  ([raw]
   (if (str/blank? (str raw))
     {}
     (registry-from-config (read-config raw))))
  ([env home]
   (registry-from-config (:config (config-for-env env home)))))

(defn trust-from-env
  "The `{key-id -> trust-tier}` map from the SAME source `registry-from-env`
  reads. Blank/absent yields `{}` (every peer untrusted). The 1-arity keeps the
  ORIGINAL explicit-raw meaning; the 2-arity injects env and home."
  ([] (trust-from-config (:config (config-for-env))))
  ([raw]
   (if (str/blank? (str raw))
     {}
     (trust-from-config (read-config raw))))
  ([env home]
   (trust-from-config (:config (config-for-env env home)))))

