(ns knowledgebase.koine.ranking
  "F2c2: the PURE core of Koine federated ranking — a vector-free shard oracle and
  cross-shard rank fusion.

  Under D1 (see `docs/research/federation-semantic-sketch.md`) **no vector ever
  crosses a cosmos boundary**: the only semantic artifact a shard may return is
  a RANKING about a query — `{topos, rank, score?}` — never a vector and never a
  payload. This namespace is that contract plus the fusion that merges shard
  answers. It is pure data + functions; the HTTP/transport shard and any MCP
  surface are a later slice.

  ## Reuse, not a second vocabulary
  A shard advertises what it can rank under as `{pinned-id capability}`, using
  `knowledgebase.embedding`'s pinned-id / capability vocabulary verbatim
  (`embedding/pinned-id`, `embedding/negotiate`). A model id is ONE notion here.

  ## The protocol (`RankingShard`)
  `(models shard)` -> `{pinned-id capability}`; `(rank-shard shard query-vector
  {:keys [model k requester]})` -> a response:

      {:status :ok
       :result {:model <pinned-id> :dim <d>
                :hits [{:topos <hex> :rank <1-based> :score <double>?}]
                :coverage {:pieces <n> :vectors <m>}
                :degraded false}}
      {:status :error :cause {:model-not-served {…}}}     ; unserved pinned id
      {:status :error :cause {:model-not-pinned {…}}}     ; a bare name
      {:status :error :cause {:dimension-mismatch {…}}}
      {:status :error :cause {:ranking-denied {…}}}       ; policy
      {:status :error :cause {:query-budget-exceeded {…}}} ; F2d slot, if supplied

  A REFUSAL is a loud typed value (the `koine` convention), never an
  exception. A shard that cannot be REACHED at all is a different thing: it is
  an RRF input entry `{:shard id :unavailable true :cause …}` — a flag, not a
  throw (memo §7).

  ## Policy hooks (the shape F2d plugs into)
  A shard carries policy DATA, mirroring `koine`'s predicates:
  `{:name … :rank (fn [ctx] …) :scores (fn [ctx] …) :budget (fn [ctx] …)}` over
  `ctx = {:requester :model :k}`. `:rank` gates WHO may rank; `:scores` gates how
  RICH the answer is (scores vs ranks only — the least-disclosure tier); the
  optional `:budget` predicate is the slot for F2d's per-requester QUERY BUDGET
  — this namespace does NOT count queries, it only honours an explicit predicate.

  ## Cross-shard fusion — reciprocal rank fusion (RRF, D3)
  `merge-rank` cannot be reused: it emits the INTERSECTION of its lists and
  min-max normalises WITHIN each list, so across disjoint cosmoi it returns
  nothing and its per-shard scale is incomparable. RRF is rank-based and
  disjoint-safe:

      fused(d) = Σ_shards 1 / (k + rank_shard(d))          ; k = *rrf-k*, default 60

  An item absent from a shard contributes 0 (no invented 'absent score').
  Deterministic: score descending, then topos ascending. RRF DISCARDS
  magnitude, so each hit keeps its raw per-shard score beside the fused rank
  (`:shards {shard-id {:rank :score}}`), mirroring the local hybrid's
  `:lexical-score`/`:semantic-score`. Each hit carries `:decided-by :rrf` — a
  later local fetch-and-rescore refinement may supersede it at the head (not
  built here). An UNAVAILABLE shard SHRINKS the sum and is listed in
  `:unavailable-shards` — never a silent zero penalty.

  ## Reaching federated ranking today
  Nothing here is wired to MCP. The end-to-end capability already exists through
  F2b: `kb_resolve` with `materialize: true` merges the resolved window into the
  served cosmos, after which the resolved pieces are ordinary local hyle and the
  existing local search (`kb_search`) ranks them. A NETWORK shard (HTTP) and any
  MCP surface belong to the F2c transport slice; the per-requester query budget
  is F2d."
  (:require [clojure.string :as str]
            [knowledgebase.cosmos :as c]
            [knowledgebase.embedding :as embedding]
            [knowledgebase.koine :as koine]
            [knowledgebase.noema :as noema]))

;; --- policy data -------------------------------------------------------------

(def allow-all-ranking-policy
  "Rank any requester, with raw scores — what a LOCAL shard (ours) uses."
  {:name   :allow-all
   :rank   (fn [_ctx] true)
   :scores (fn [_ctx] true)})

(def ranks-only-policy
  "Rank any requester, but return RANKS ONLY (no raw scores) — the least
  disclosure tier, for a shard that will not publish even its score scale."
  {:name   :ranks-only
   :rank   (fn [_ctx] true)
   :scores (fn [_ctx] false)})

(def deny-ranking-policy
  "Refuse every ranking request."
  {:name   :deny
   :rank   (fn [_ctx] false)
   :scores (fn [_ctx] false)})

(def default-ranking-policy
  "A LOCAL shard allows all. A REMOTE shard's default posture is F2d's `:query`
  aspect; this namespace does not decide it."
  allow-all-ranking-policy)

;; --- the protocol ------------------------------------------------------------

(defprotocol RankingShard
  "A shard that can RANK for a query vector under a pinned model id. Separate
  from `koine/CosmosHandler` so existing handlers keep working."
  (models [shard]
    "The pinned model ids this shard can rank under: `{pinned-id capability}`,
    the `knowledgebase.embedding` vocabulary.")
  (rank-shard [shard query-vector opts]
    "Top-k for `query-vector` under the pinned `opts` `:model`. Returns a
    `{:status :ok :result …}` / `{:status :error :cause …}` response (see the
    namespace docstring). NEVER returns a vector or a payload."))

(defn served-models
  "The pinned ids a shard can rank under, sorted."
  [shard]
  (vec (sort (keys (models shard)))))

(defn- as-registry
  "A shard's advertisement reshaped into the `embedding` registry form, so
  negotiation reuses `embedding/negotiate` verbatim."
  [advertised]
  {:models  (into {} (map (fn [[id cap]] [id {:capability cap}])) advertised)
   :default (first (sort (keys advertised)))})

(defn- capability-of
  [model dim name max-tokens]
  (cond-> {:id      model
           :name    (or name (first (str/split model #"@")))
           :runtime :local
           :dim     dim}
    (some? max-tokens) (assoc :max-tokens max-tokens)))

;; --- the local shard ---------------------------------------------------------

(defrecord LocalRankingShard [cosmos vectors advertised policy]
  RankingShard
  (models [_] advertised)
  (rank-shard [_ query-vector {:keys [model k requester]
                               :or   {k 10 requester koine/default-requester}}]
    (let [neg (embedding/negotiate (as-registry advertised) model)]
      (if (not= :ok (:status neg))
        neg
        (let [cap (:capability (:result neg))
              d   (:dim cap)
              ctx {:requester requester :model model :k k}]
          (cond
            (and (some? d) (not= d (count query-vector)))
            {:status :error
             :cause  {:dimension-mismatch {:model model :expected d
                                           :got (count query-vector)}}}

            (not ((:rank policy) ctx))
            {:status :error :cause {:ranking-denied {:requester requester :model model}}}

            (and (some? (:budget policy)) (not ((:budget policy) ctx)))
            {:status :error :cause {:query-budget-exceeded {:requester requester
                                                            :model model}}}

            :else
            (let [scores? ((:scores policy) ctx)
                  ranked  (if (empty? vectors)
                            []
                            (noema/neighbors (noema/embed-index vectors)
                                             query-vector {:limit k}))
                  hits    (mapv (fn [i {:keys [topos score]}]
                                  (cond-> {:topos topos :rank (inc i)}
                                    scores? (assoc :score score)))
                                (range) ranked)]
              {:status :ok
               :result {:model    model
                        :dim      d
                        :hits     hits
                        :coverage {:pieces  (count (:hyle cosmos))
                                   :vectors (count vectors)}
                        :degraded false}})))))))

(defn mem-ranking-shard
  "A `RankingShard` over a cosmos value and its `{topos -> vector}` map,
  ranking with `noema`'s cosine (mirroring `koine/mem-handler` and
  `store.koine`). `:model` is a PINNED id (required); `:dim`, `:name`,
  `:max-tokens` build the capability; `:policy` defaults to
  `default-ranking-policy`."
  [cosmos vectors {:keys [model dim name max-tokens policy]
                   :or   {policy default-ranking-policy}}]
  (when-not (embedding/pinned? model)
    (throw (ex-info "ranking shard needs a PINNED model id"
                    {:model model :reason :model-not-pinned})))
  (->LocalRankingShard cosmos vectors
                       {model (capability-of model dim name max-tokens)}
                       policy))

;; --- cross-shard fusion (RRF) ------------------------------------------------

(def ^:dynamic *rrf-k*
  "The RRF rank constant (Cormack et al. suggest ≈60). A VAR so it is tunable
  and testable, never a literal baked into the arithmetic."
  60)

(defn- shard-ranks
  "`{topos {:rank i :score s}}` for one shard's hits. Positional rank (1-based)
  when a hit omits `:rank`; a duplicate topos keeps its best (lowest) rank."
  [hits]
  (reduce (fn [m [i hit]]
            (let [t (:topos hit)
                  r (or (:rank hit) (inc i))
                  e {:rank r :score (:score hit)}]
              (if (and (contains? m t) (<= (:rank (get m t)) r))
                m
                (assoc m t e))))
          {}
          (map-indexed vector hits)))

(defn rrf
  "Fuses per-shard ranking answers with reciprocal rank fusion.

  `shard-answers` is a seq of either
    `{:shard <id> :hits [{:topos t :rank i? :score s?} …]}`  (a shard that answered)
    `{:shard <id> :unavailable true :cause c}`                (a shard that did not)
  An unavailable shard contributes nothing (shrinks the sum) and is listed in
  `:unavailable-shards`; it is never a silent zero penalty. Returns

      {:hits [{:topos t :rank n :score <fused> :decided-by :rrf
               :shards {<shard-id> {:rank i :score <raw>}}} …]
       :unavailable-shards [<id> …]
       :shards [<id> …]}                       ; the shards that answered

  Order: fused score descending, then topos ascending (deterministic)."
  ([shard-answers] (rrf shard-answers {}))
  ([shard-answers {:keys [k] :or {k *rrf-k*}}]
   (let [answered    (vec (remove :unavailable shard-answers))
         unavailable (vec (keep (fn [a] (when (:unavailable a) (:shard a))) shard-answers))
         by-topos    (reduce (fn [m {:keys [shard hits]}]
                               (reduce-kv (fn [a t e]
                                            (assoc-in a [t :shards shard] e))
                                          m
                                          (shard-ranks hits)))
                             {}
                             answered)
         fused       (reduce-kv
                      (fn [m t {:keys [shards]}]
                        (assoc m t (reduce (fn [s [_ e]] (+ s (/ 1.0 (+ k (:rank e)))))
                                           0.0
                                           shards)))
                      {}
                      by-topos)
         ordered     (sort-by (juxt (comp - fused) identity) (keys fused))
         hits        (mapv (fn [i t]
                             {:topos      t
                              :rank       (inc i)
                              :score      (get fused t)
                              :decided-by :rrf
                              :shards     (get-in by-topos [t :shards])})
                           (range) ordered)]
     {:hits               hits
      :unavailable-shards unavailable
      :shards             (vec (distinct (map :shard answered)))})))
