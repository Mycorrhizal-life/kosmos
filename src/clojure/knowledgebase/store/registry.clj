(ns knowledgebase.store.registry
  "The USER-GLOBAL cosmos registry: ONE EDN map from a cosmos's key id (a
  64-hex CosmosId) to the peer entry the owner's host knows about.

      {\"<64-hex key-id>\" {:path \"/abs/dir/cosmos.edn\" :policy :default
                          :trust :untrusted :name \"dir-b\"
                          :initialized \"2026-10-18T12:00:00Z\"}}

  It is the SAME shape `KB_KOINE_EDN` uses (path/policy/trust), so it is the
  FALLBACK source for the koine registry when an explicit `KB_KOINE_EDN` does
  not name a key (explicit configuration always wins per key).

  ## Location

  `KOSMOS_REGISTRY` names the file when set; the value `off` DISABLES the
  registry entirely (no fallback consulted, and registry management refuses).
  Otherwise `$XDG_CONFIG_HOME/kosmos/cosmoi.edn`, else
  `$HOME/.config/kosmos/cosmoi.edn`.

  ## Reading is STRICT

  An ABSENT file is the fresh-host state and reads as `{}`. A PRESENT but
  unreadable/invalid file THROWS `:registry-invalid`, naming the file — a
  misconfiguration must never silently degrade into an empty registry, which is
  exactly the failure this adapter exists to prevent (same discipline as
  `KB_KOINE_EDN`, `knowledgebase.store.config`).

  This is an ADAPTER namespace (I/O), under `store/` for that reason."
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [knowledgebase.cosmos-id :as cid]
            [knowledgebase.store.atomic :as atomic]))

(def policies
  "The disclosure policy names an entry may carry (the koine predicate names)."
  #{:default :allow-all})

(def trust-tiers
  "The trust axis — orthogonal to disclosure, never implied by it."
  #{:untrusted :link})

(defn resolve-path
  "Where the registry lives: `KOSMOS_REGISTRY` (a path, or `off`), else
  `$XDG_CONFIG_HOME/kosmos/cosmoi.edn`, else `$HOME/.config/kosmos/cosmoi.edn`.

  Returns `{:status :ok :path p}`, `{:status :disabled}` (KOSMOS_REGISTRY=off),
  or `{:status :unavailable}` (no path to fall back to)."
  ([] (resolve-path (System/getenv)))
  ([env]
   (let [explicit (get env "KOSMOS_REGISTRY")
         xdg      (get env "XDG_CONFIG_HOME")
         home     (get env "HOME")]
     (cond
       (and explicit (not (str/blank? explicit))
            (= "off" (str/lower-case (str/trim explicit)))) {:status :disabled}
       (and explicit (not (str/blank? explicit)))            {:status :ok :path explicit}
       (and xdg (not (str/blank? xdg)))                      {:status :ok :path (str (io/file xdg "kosmos" "cosmoi.edn"))}
       (and home (not (str/blank? home)))                    {:status :ok :path (str (io/file home ".config" "kosmos" "cosmoi.edn"))}
       :else                                                 {:status :unavailable}))))

(defn- invalid! [path reason data]
  (throw (ex-info (str "cosmos registry " path ": " reason)
                  (merge {:cause :registry-invalid :path path :reason reason} data))))

(defn- validate-entry! [path k v]
  (let [k (str k)]
    (when-not (cid/valid-key-id? k)
      (invalid! path "a key is not a 64-hex CosmosId" {:key-id k}))
    (when-not (map? v)
      (invalid! path "an entry is not a map" {:key-id k :value v}))
    (let [p (:path v)
          u (:url v)
          has-p (boolean (and (string? p) (not (str/blank? p))))
          has-u (boolean (and (string? u) (not (str/blank? u))))]
      (when (= has-p has-u)
        (invalid! path "an entry needs exactly one of :path or :url"
                  {:key-id k :path p :url u}))
      (when has-p
        (when-not (.isAbsolute (io/file p))
          (invalid! path "an entry :path must be an absolute path" {:key-id k :path p})))
      (when has-u
        (let [uri (try (java.net.URI/create u) (catch Exception _ nil))]
          (when-not (and uri (#{"http" "https"} (some-> (.getScheme uri) str/lower-case))
                           (not (str/blank? (.getHost uri))))
            (invalid! path "an entry :url must be an http(s) URL with a host"
                      {:key-id k :url u})))))
    (when-not (contains? policies (:policy v))
      (invalid! path "an entry has an unknown :policy"
                {:key-id k :policy (:policy v) :known policies}))
    (when-not (contains? trust-tiers (:trust v))
      (invalid! path "an entry has an unknown :trust"
                {:key-id k :trust (:trust v) :known trust-tiers}))
    (when-not (string? (:name v))
      (invalid! path "an entry :name must be a string" {:key-id k :name (:name v)}))
    (when-not (string? (:initialized v))
      (invalid! path "an entry :initialized must be a string" {:key-id k :initialized (:initialized v)}))
    (when (and (contains? v :serve)
               (not (and (vector? (:serve v))
                         (seq (:serve v))
                         (every? #(and (string? %) (not (str/blank? %))) (:serve v)))))
      (invalid! path "an entry :serve must be a non-empty vector of non-blank strings"
                {:key-id k :serve (:serve v)}))
    [k v]))

(defn read-registry
  "The registry map (string keys, sorted). An ABSENT file reads as `{}`; a
  PRESENT but unreadable or invalid file THROWS `:registry-invalid` naming the
  file."
  [path]
  (let [f (io/file path)]
    (if-not (.exists f)
      {}
      (let [parsed (try (edn/read-string (slurp f))
                        (catch Exception e
                          (invalid! path "is not readable EDN"
                                    {:detail (or (.getMessage ^Exception e) (str e))})))]
        (when-not (map? parsed)
          (invalid! path "is not an EDN map" {:value parsed}))
        (into (sorted-map) (map (fn [[k v]] (validate-entry! path k v)) parsed))))))

(defn write-registry!
  "Validate and atomically replace the registry (temp → force → ATOMIC_MOVE),
  mode 0600. Returns `path`."
  [path entries]
  (let [entries (into (sorted-map) (map (fn [[k v]] (validate-entry! path k v)) entries))]
    (atomic/replace-secret! path (pr-str entries))
    path))

(defn update-registry!
  "Read → `f` → write. Returns the NEW map. A read-modify-write is not
  concurrency-safe across hosts, but the replace itself is atomic, so a racing
  writer loses its entry rather than corrupting the file."
  [path f]
  (let [next-entries (f (read-registry path))]
    (write-registry! path next-entries)
    next-entries))
