(ns knowledgebase.store.vectier
  "E5/central tier: the VectorTier seam — the vector cache the server state
  HOLDS AS A VALUE, never as a host path.

  Two implementations, one protocol:

    * `memory-tier` — an atom of `{model-id {topos vector}}`. It exists so the
      seam is provably a seam (tests, and a boot with no store configured), and
      it is NOT durable: `persist-sidecar!` keeps carrying the vectors for it.
    * `file-tier` — the binary, append-only, model-scoped tier in
      `knowledgebase.store.vecstore` (`<root>/vecstore/<model-hash>/…`). It is
      durable, so the sidecar drops the vectors and keeps only index metadata.

  A topos embedded under one model is never reused under another: the model id
  scopes the directory AND the manifest, so a model pin change fills a new
  directory and the old one is garbage, not corruption.

  ## Root selection (adapter only — the core never resolves a host path)

      KB_VECTOR_STORE (an explicit directory; `memory` selects the in-memory
      tier) > $XDG_CACHE_HOME/kosmos/vectors > ~/.cache/kosmos/vectors.

  Callers that want the conventional root pass `(default-root)` to
  `mcp/build-state` as `:vector-root`; a boot given neither a root nor a tier
  gets the MEMORY tier — that is what keeps a test (and a bare server) from
  writing into an operator's cache."
  (:require [clojure.string :as str]
            [knowledgebase.store.config :as config]
            [knowledgebase.store.vecstore :as vs]))

(defprotocol VectorTier
  "The seam: a state-held value that puts and reads fp64 vectors, scoped by
  model id. Reads are ALWAYS restricted to the requested topoi, so a central
  tier can never leak another cosmos's content into a search (D1)."
  (durable? [tier]
    "True when the sidecar may omit the vectors because this tier holds them.")
  (kind [tier]
    "`:memory` or `:file` — diagnostics, never a decision input.")
  (put-vectors! [tier model vectors]
    "Append every missing `{topos vector}` for `model`. Returns how many were
    newly appended. Idempotent for an existing topos with equal bytes.")
  (get-vectors [tier model topoi]
    "`{topos vector}` for the requested topoi present under `model` — and
    ONLY those topoi.")
  (missing-topoi [tier model topoi]
    "The requested topoi absent under `model`. This is the COSMOS-SAFE flush
    guard: a global count says nothing about whether THIS cosmos's topos is in
    the tier (review V2).")
  (vector-count [tier model]
    "How many vectors `model` has in the tier (metadata only)."))

(defn memory-tier
  "The in-memory tier over a fresh atom (or an injected one, for a shared
  snapshot in tests)."
  ([] (memory-tier (atom {})))
  ([store]
   (reify VectorTier
     (durable? [_] false)
     (kind [_] :memory)
     (put-vectors! [_ model vectors]
       (let [added (volatile! 0)]
         (swap! store update model
                (fn [m]
                  (reduce-kv (fn [acc t v]
                               (if-some [old (get acc t)]
                                 (do (when-not (= old v)
                                       (throw (ex-info
                                               "vectier: redefinition of a topos under one model"
                                               {:model model :topos t
                                                :hint "vectors are append-only; a model change is a new directory"})))
                                     acc)
                                 (do (vswap! added inc)
                                     (assoc acc t v))))
                             (or m {}) vectors)))
         @added))
     (get-vectors [_ model topoi]
       (select-keys (get @store model {}) topoi))
     (missing-topoi [_ model topoi]
       (remove #(contains? (get @store model {}) %) topoi))
     (vector-count [_ model]
       (count (get @store model {}))))))

(defn file-tier
  "The durable tier rooted at `root`. The model id names the directory; the
  binary layout is `store.vecstore`'s, unchanged."
  [root]
  (reify VectorTier
    (durable? [_] true)
    (kind [_] :file)
    (put-vectors! [_ model vectors]
      (if (empty? vectors)
        0
        (let [dim (count (val (first vectors)))]
          (when-not (every? #(= dim (count %)) (vals vectors))
            (throw (ex-info "vectier: a batch mixes vector dimensions"
                            {:root root :model model :dim dim})))
          (vs/persist-vectors! root model vectors dim))))
    (get-vectors [_ model topoi]
      (vs/read-vectors root model topoi))
    (missing-topoi [_ model topoi]
      (let [index (:index (vs/load-manifest (vs/segments-dir root model)))]
        (remove #(contains? index %) topoi)))
    (vector-count [_ model]
      (vs/vector-count root model))))

(defn- present [v]
  (when (and (string? v) (not (str/blank? v))) v))

(defn default-root
  "The conventional tier root, through the ONE layered resolver:
  `KB_VECTOR_STORE` (a path; `memory` is the explicit in-memory spelling) >
  `$XDG_CACHE_HOME/kosmos/vectors` > `~/.cache/kosmos/vectors`. Nil means 'no
  root' — `from-env` then chooses the memory tier."
  ([] (default-root (System/getenv) (System/getProperty "user.home")))
  ([env home]
   (:value
    (config/layered
     [{:kind :kb-vector-store :value (present (get env "KB_VECTOR_STORE"))}
      {:kind :xdg-cache
       :value (when (present (get env "XDG_CACHE_HOME"))
                (str (config/xdg-cache-dir env home) "/kosmos/vectors"))}
      {:kind :home-cache
       :value (when home (str home "/.cache/kosmos/vectors"))}]))))

(defn from-env
  "The tier the environment selects. `KB_VECTOR_STORE=memory` is explicit
  memory; no resolvable root is also memory."
  ([] (from-env (System/getenv) (System/getProperty "user.home")))
  ([env home]
   (let [explicit (present (get env "KB_VECTOR_STORE"))]
     (if (and explicit (= "memory" (str/lower-case explicit)))
       (memory-tier)
       (if-let [root (default-root env home)]
         (file-tier root)
         (memory-tier))))))
