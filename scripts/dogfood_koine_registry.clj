(ns dogfood-koine-registry
  "Generate and VALIDATE the repo-versioned Koine registry.

  WHY THIS EXISTS. `KB_KOINE_EDN` is the one source `knowledgebase.store.koine` reads for its
  local-file registry, and it is ENV-ONLY: nothing in version control declares which cosmos is
  reachable from which. This driver makes that declaration reproducible — it merges a committed
  template with per-repo fragments, validates every entry, and prints (or writes) the registry a
  boot would read.

  WHAT IT REFUSES, and why each refusal is earlier than the reader's:
    - a key-id that is not 64 LOWERCASE HEX. store.koine/handler-from-config throws
      `{:bad-key-id …}` AT BOOT, and store/registry.clj:68 enforces the same on the host registry.
    - a `:path` that does not exist. The READER is lenient (it registers a StaleHandler that
      refuses only at resolve), so a typo survives boot and surfaces much later; this refuses now.
    - a duplicate key-id across sources, an empty merged registry, and an unknown `:policy` or
      `:trust`.

  KEY-IDS ARE NAME HASHES HERE, NOT VERIFIED KEYS. A local-file registry verifies no key, and the
  rule is ONE documented derivation so two repos cannot mint different ids for the same project:

      --mint <label>   ==   sha256(\"kosmos-dogfood|<label>\")

  A real CosmosId is SHA-256 over an algorithm-tagged public key (knowledgebase.cosmos-id); say so
  wherever these ids surface. The template carries the same warning.

  USAGE (scripts/ is not on the classpath, so load the file and resolve `-main`):

      clojure -M -e \"(load-file \\\"scripts/dogfood_koine_registry.clj\\\") \\
                   ((resolve 'dogfood-koine-registry/-main) \\\"--validate\\\")\"

      --template PATH     committed template (default docs/koine-registry.template.edn; absent is
                          allowed only when --fragments is given)
      --fragments DIR     a repo's `koine/` directory (repeatable); each file is one map, its
                          relative :paths resolve against THAT repo's root
      --root PATH         root for the TEMPLATE's relative :paths (default: \".\")
      --out PATH          write the merged registry instead of printing it
      --validate          validate only; print `OK <n> entries`
      --mint LABEL        print sha256(\"kosmos-dogfood|<label>\") and exit
      --self-test         run the refusal checks against fixtures

  Exit codes: 0 ok, 2 usage, 3 refusal (the typed cause is printed as EDN on stderr)."
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.pprint :as pprint]
            [clojure.string :as str])
  (:import (java.io File PushbackReader)
           (java.math BigInteger)
           (java.security MessageDigest)))

(def policies
  "The `:policy` names an entry may carry (`:default` denies payload, allows structure)."
  #{:default :allow-all})

(def trusts
  "The `:trust` tiers an entry may carry; `:link` is the only one that permits cross-cosmos linking."
  #{:untrusted :link})

(def key-id-pattern
  "A CosmosId: 64 lowercase hex, the same shape as a topos."
  #"[0-9a-f]{64}")

(def mint-prefix "kosmos-dogfood|")

;; --- hashing -------------------------------------------------------------------------------

(defn- bytes->hex
  [^bytes bs]
  (format "%064x" (BigInteger. 1 bs)))

(defn sha256-hex
  "Lowercase hex SHA-256 of `s` as UTF-8."
  [^String s]
  (bytes->hex (.digest (MessageDigest/getInstance "SHA-256") (.getBytes s "UTF-8"))))

(defn key-id-for
  "The ONE documented placeholder key-id for a project label: sha256(\"kosmos-dogfood|<label>\")."
  [label]
  (sha256-hex (str mint-prefix label)))

;; --- refusals ------------------------------------------------------------------------------

(defn- refuse!
  "Throw a typed refusal. The cause is what `-main` prints; the message is for a human."
  [cause message]
  (throw (ex-info message {:cause cause})))

(defn- usage!
  [message]
  (refuse! {:usage message} message))

;; --- reading -------------------------------------------------------------------------------

(defn- read-map
  "One EDN map from `f`, with the file named in every failure."
  [^File f]
  (with-open [r (PushbackReader. (io/reader f))]
    (let [x (edn/read {:eof ::eof} r)]
      (cond
        (= x ::eof)         (refuse! {:empty-file (.getPath f)} (str "empty EDN file: " (.getPath f)))
        (not (map? x))      (refuse! {:not-a-map {:file (.getPath f) :value (pr-str x)}}
                                     (str "not a map: " (.getPath f)))
        :else               x))))

(defn- repo-root
  "The repo a FRAGMENT belongs to: the parent of its `koine/` directory, else the file's directory."
  [^File fragment]
  (let [parent (.getParentFile fragment)]
    (if (and parent (= "koine" (.getName parent)))
      (.getParentFile parent)
      parent)))

;; --- validation ----------------------------------------------------------------------------

(defn normalize-entry!
  "Validate ONE entry and return it with an absolute `:path`.

  `source` names where it came from (a file path), `root` is the directory a relative `:path` is
  resolved against."
  [source ^String root k cfg]
  (when-not (and (string? k) (re-matches key-id-pattern k))
    (refuse! {:bad-key-id {:key-id k :source source
                           :hint "a CosmosId is 64 lowercase hex; mint one with --mint <label>"}}
             (str "bad key-id in " source ": " (pr-str k))))
  (when-not (map? cfg)
    (refuse! {:bad-entry {:key-id k :source source}}
             (str "entry for " k " is not a map in " source)))
  (let [p (:path cfg)]
    (when-not (and (string? p) (not (str/blank? p)))
      (refuse! {:missing-path {:key-id k :source source}}
               (str "entry for " k " has no :path in " source)))
    (let [file   (let [f (io/file p)] (if (.isAbsolute f) f (io/file root p)))
          abs    (.getCanonicalPath file)
          policy (or (:policy cfg) :default)
          trust  (or (:trust cfg) :untrusted)]
      (when-not (contains? policies policy)
        (refuse! {:bad-policy {:key-id k :policy policy :allowed policies :source source}}
                 (str "unknown :policy " (pr-str policy) " for " k)))
      (when-not (contains? trusts trust)
        (refuse! {:bad-trust {:key-id k :trust trust :allowed trusts :source source}}
                 (str "unknown :trust " (pr-str trust) " for " k)))
      (when-not (.exists file)
        (refuse! {:missing-path {:key-id k :path abs :source source
                                 :hint "build the store first; the reader would register a StaleHandler"}}
                 (str "path does not exist for " k ": " abs)))
      {:path abs :policy policy :trust trust})))

(defn load-source!
  "Every entry of one EDN source, validated, as `{key-id normalized-entry}`."
  [^File f ^String root]
  (let [m (read-map f)]
    (into {} (map (fn [[k v]] [k (normalize-entry! (.getPath f) root k v)])) m)))

(defn merge-all!
  "Merge `[[source normalized-map] …]`, refusing a key-id declared by two sources."
  [sourced]
  (reduce (fn [{:keys [registry sources] :as acc} [source m]]
            (reduce-kv (fn [a k v]
                         (if (contains? (:registry a) k)
                           (refuse! {:duplicate-key-id {:key-id k
                                                        :first  (get (:sources a) k)
                                                        :second source}}
                                    (str "key-id " k " is declared twice: "
                                         (get (:sources a) k) " and " source))
                           (-> a
                               (assoc-in [:registry k] v)
                               (assoc-in [:sources k] source))))
                       acc m))
          {:registry {} :sources {}}
          sourced))

(defn validate!
  "The merged registry must be non-empty; returns it."
  [registry]
  (when (empty? registry)
    (refuse! {:empty-registry true :hint "no template entry and no fragment was read"}
             "the merged registry is empty"))
  registry)

;; --- building ------------------------------------------------------------------------------

(defn- fragment-files
  "Sorted `*.edn` files in a fragments directory, refusing a directory that does not exist."
  [dir]
  (let [d (io/file dir)]
    (when-not (.isDirectory d)
      (refuse! {:missing-fragments-dir (.getPath d)} (str "not a directory: " (.getPath d))))
    (->> (.listFiles d)
         (filter #(and (.isFile ^File %) (str/ends-with? (.getName ^File %) ".edn")))
         (sort-by #(.getName ^File %))
         vec)))

(defn build!
  "Read the template plus every fragment, validate each entry, merge, and validate the result."
  [{:keys [template fragments root]}]
  (let [template-file (io/file template)
        has-frags?    (seq fragments)
        sourced       (concat
                       (if (.exists template-file)
                         [[(.getPath template-file) (load-source! template-file (or root "."))]]
                         (do (when-not has-frags?
                               (refuse! {:missing-template template}
                                        (str "no template at " template " and no --fragments given")))
                             []))
                       (for [dir fragments
                             f   (fragment-files dir)]
                         [(.getPath f) (load-source! f (repo-root f))]))]
    (validate! (:registry (merge-all! (vec sourced))))))

;; --- self-test -----------------------------------------------------------------------------

(defn- expect-refusal
  "Call `f`; PASS when it refuses with a cause carrying `key`."
  [label key f]
  (try
    (f)
    {:label label :ok false :detail (str "did NOT refuse; expected " key)}
    (catch clojure.lang.ExceptionInfo e
      (let [cause (:cause (ex-data e))]
        {:label label :ok (contains? cause key) :detail (pr-str cause)}))))

(defn self-test!
  "The refusals, exercised against fixtures. Returns {:ok? :checks}."
  [existing-path]
  (let [fixture "abababababababababababababababababababababababababababababababab"
        good    (fn [path] {path {:path existing-path :policy :default :trust :untrusted}})]
    {:checks
     [{:label "the mint rule is the documented one"
       :ok    (= "a2911a08136f55888fcdef5f3902f8b9fda9a5201aa33b40b08b1ad0c006c35b"
                 (key-id-for "kb-dogfood"))
       :detail (key-id-for "kb-dogfood")}
      {:label "a valid entry passes"
       :ok    (map? (normalize-entry! "fixture" "." fixture
                                      {:path existing-path}))
       :detail existing-path}
      (expect-refusal "a friendly-name key-id is refused" :bad-key-id
                      #(normalize-entry! "fixture" "." "kb-dogfood" {:path existing-path}))
      (expect-refusal "a missing :path is refused" :missing-path
                      #(normalize-entry! "fixture" "." fixture {}))
      (expect-refusal "a nonexistent path is refused" :missing-path
                      #(normalize-entry! "fixture" "." fixture
                                         {:path "no/such/store.edn"}))
      (expect-refusal "an unknown :policy is refused" :bad-policy
                      #(normalize-entry! "fixture" "." fixture
                                         {:path existing-path :policy :allow-everything}))
      (expect-refusal "an unknown :trust is refused" :bad-trust
                      #(normalize-entry! "fixture" "." fixture
                                         {:path existing-path :trust :trusted}))
      (expect-refusal "a duplicate key-id is refused" :duplicate-key-id
                      #(merge-all! [["a" (good fixture)]
                                    ["b" (good fixture)]]))
      (expect-refusal "an empty registry is refused" :empty-registry
                      #(validate! {}))]}))

;; --- command line --------------------------------------------------------------------------

(defn- parse-args
  [args]
  (loop [acc {:template "docs/koine-registry.template.edn"
              :fragments []
              :root "."
              :validate false
              :out nil
              :mint nil
              :self-test false}
         [a & more] args]
    (cond
      (nil? a) acc
      (= a "--validate")  (recur (assoc acc :validate true) more)
      (= a "--self-test") (recur (assoc acc :self-test true) more)
      (contains? #{"--template" "--fragments" "--root" "--out" "--mint"} a)
      (if-let [v (first more)]
        (recur (case a
                 "--template"  (assoc acc :template v)
                 "--fragments" (update acc :fragments conj v)
                 "--root"      (assoc acc :root v)
                 "--out"       (assoc acc :out v)
                 "--mint"      (assoc acc :mint v))
               (rest more))
        (usage! (str a " needs a value")))
      :else (usage! (str "unknown argument: " a)))))

(defn- run-opts!
  "The work, returning an exit code; never exits itself so the self-test can call it."
  [opts]
  (cond
    (:mint opts)      (do (println (key-id-for (:mint opts))) 0)
    (:self-test opts) (let [{:keys [checks]} (self-test! "docs/koine-registry.template.edn")
                            bad (remove :ok checks)]
                        (doseq [c checks] (println (format "%-46s %s" (:label c) (if (:ok c) "PASS" "FAIL"))))
                        (if (seq bad)
                          (do (binding [*out* *err*] (doseq [c bad] (println "  detail:" (:detail c)))) 3)
                          0))
    :else
    (let [registry (build! opts)]
      (if (:out opts)
        (do (spit (:out opts) (with-out-str (pprint/pprint registry)))
            (println (str "wrote " (:out opts) " (" (count registry) " entries)")))
        (if (:validate opts)
          (println (str "OK " (count registry) " entries"))
          (println (with-out-str (pprint/pprint registry)))))
      0)))

(defn -main
  [& args]
  (let [code (try
               (run-opts! (parse-args args))
               (catch clojure.lang.ExceptionInfo e
                 (let [cause (:cause (ex-data e))]
                   (binding [*out* *err*]
                     (println (pr-str (or cause {:error (.getMessage e)})))
                     (println (str "REFUSED: " (.getMessage e))))
                   (if (:usage cause) 2 3))))]
    (shutdown-agents)
    (System/exit (long code))))
