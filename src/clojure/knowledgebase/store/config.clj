(ns knowledgebase.store.config
  "The ONE reader for the repo's env-carried EDN configuration maps (the
  `KB_KOINE_EDN` idiom): an inline EDN map, or a path to an EDN file.

  It lives under `store/` because reading a file is I/O, and I/O is confined to
  the adapter namespaces (`knowledgebase.architecture-test`) — the pure cores
  take the parsed value, never the env var.

  Three failures, all THROWING at boot: an unreadable path, invalid EDN, and a
  value that parses to a non-map. A misconfiguration must not silently degrade
  into an empty config."
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]))

(defn- present
  "A non-blank string, else nil."
  [v]
  (when (and (string? v) (not (str/blank? v))) v))

(defn xdg-config-dir
  "`$XDG_CONFIG_HOME`, else `~/.config` — the ONE XDG-config convention."
  [env home]
  (or (present (get env "XDG_CONFIG_HOME")) (str home "/.config")))

(defn xdg-cache-dir
  "`$XDG_CACHE_HOME`, else `~/.cache` — the ONE XDG-cache convention."
  [env home]
  (or (present (get env "XDG_CACHE_HOME")) (str home "/.cache")))

(defn layered
  "PURE precedence over ordered layers — the ONE resolution skeleton this repo
  uses for an `explicit > conventional > nothing` setting (the model weights,
  the koine registry, the vector tier).

  Each layer is `{:kind kw :value v :accept (fn [v] …)? :path p?}`. A layer is
  skipped when its `:value` is nil or a blank string, or when its `:accept`
  predicate refuses it (the existence gate a conventional file needs). The
  FIRST surviving layer wins.

  Returns `{:value v :source {:kind kw :path p?}}`, or
  `{:value nil :source {:kind :none}}` when nothing applies. What the layers
  MEAN stays with the caller: this helper fixes only the ORDER and the
  reporting, because the three settings deliberately differ in grammar (a dir,
  an EDN map or a path), opt-out spelling and existence gate — copying the
  ORDER three times is the drift this exists to prevent."
  [layers]
  (reduce (fn [_ {:keys [kind value accept path]}]
            (when (and (some? value)
                       (not (and (string? value) (str/blank? value)))
                       ((or accept (constantly true)) value))
              (reduced {:value value
                        :source (cond-> {:kind kind} path (assoc :path path))})))
          {:value nil :source {:kind :none}}
          layers))

(defn read-config
  "The config map from a raw value: inline EDN when it starts with `{`, else a
  path to an EDN file. `label` names the source in the failure messages."
  ([raw] (read-config "config" raw))
  ([label raw]
   (let [trimmed (str/trim (str raw))
         text    (if (str/starts-with? trimmed "{")
                   trimmed
                   (try
                     (slurp (io/file trimmed))
                     (catch Exception e
                       (throw (ex-info (str label " path is unreadable")
                                       {:path trimmed} e)))))]
     (try
       (let [parsed (edn/read-string text)]
         (if (map? parsed)
           parsed
           (throw (ex-info (str label " must be an EDN map") {:value text}))))
       (catch clojure.lang.ExceptionInfo e (throw e))
       (catch Exception e
         (throw (ex-info (str label " is not valid EDN")
                         {:value text} e)))))))
