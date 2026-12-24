(ns knowledgebase.theke
  "θήκη (thekē): a portable, self-verifying case for a closure of a kosmos.

  Same root as apothiki (ἀπο-θήκη, the storehouse): the thekē is the case you carry.
  The pure core holds no I/O — read and write belong to the CLI verb, which is the
  adapter seam, exactly as knowledgebase.koine does for live resolution.

  Citation rule for this namespace and its docs: SYMBOLS, never line ranges."
  (:require [clojure.edn :as edn]
            [clojure.string :as str]
            [knowledgebase.cosmos :as c]
            [knowledgebase.demiourgia :as dg]
            [knowledgebase.dispatch :as dispatch]
            [knowledgebase.topos :as topos]))

(def format-version "theka/1")

(def ^:private content-keys
  "The region covered by the pinax digest. Deliberately excludes :theka, :origin,
  :made-by, :digest and :pinax-digest so that a re-export at another instant is
  byte-identical (docs/THEKE.md §3.3)."
  [:pinax :hyle :syndesmoi :methexeis :ekdoseis :external :paradosis :root :closure :ekloge])

(defn empty-theke
  ([] (empty-theke {}))
  ([{:keys [origin root closure ekloge] :or {ekloge :closed closure 1}}]
   {:theka     format-version
    :origin    origin
    :made-by   {:tool "cosmos theke export"}
    :ekloge    ekloge
    :closure   closure
    :root      root
    :pinax     []
    :hyle      {}
    :syndesmoi []
    :methexeis []
    :ekdoseis  []
    :external  []
    :paradosis {}}))

(defn content-region [theka] (select-keys theka content-keys))

(defn- canonical
  "Deterministic text for a value: sorted map keys and set members, no reader
  tags, no objects. Must be stable across JVM key insertion order."
  [v]
  (cond
    (map? v) (str "{"
                  (->> v
                       (sort-by (fn [[k _]] (pr-str k)))
                       (map (fn [[k x]] (str (pr-str k) " " (canonical x))))
                       (str/join " "))
                  "}")
    (sequential? v) (str "[" (str/join " " (map canonical v)) "]")
    (set? v) (str "#{" (->> v (map canonical) sort (str/join " ")) "}")
    :else (pr-str v)))

(defn pinax-digest
  "64-hex identity of the case's CONTENT. A thekē is therefore addressable: the digest
  is a valid input to the same identity law that names every piece (docs/THEKE.md §6)."
  [theka]
  (topos/of (canonical (content-region theka))))

(def ^:private default-aspects #{:payload :links :extents :editions})

(defn- bare-ref
  "A local topos from a ref or span spelling. Global refs are reduced to their
  last slot for the local walk; the original spelling remains in :external."
  [r]
  (when (string? r)
    (let [r (first (str/split r #"@" 2))]
      (last (str/split r #":")))))

(defn- piece-refs
  "Refs a piece carries inside its own payload: arrangement members, methexis
  and span sources, edition parentage, and relation endpoints."
  [piece]
  (let [vals (concat (when (= :syntagma (:kind piece)) (:sequence piece))
                     (when (#{:methexis :span} (:kind piece)) [(:source piece)])
                     [(:edition-of piece)
                      (when (= :relation-assertion (:kind piece)) (:from piece))
                      (when (= :relation-assertion (:kind piece)) (:to piece))])]
    (keep bare-ref vals)))

(defn- neighbours [kosmos t]
  (distinct
   (concat (map bare-ref (c/links-from kosmos t))
           (piece-refs (c/hyle-at kosmos t)))))

(defn- edge-kind [kosmos seen from to]
  (or (some (fn [[at p]]
              (when (and (contains? seen at)
                         (= :relation-assertion (:kind p))
                         (= from (:from p))
                         (= to (:to p)))
                (let [tp (c/hyle-at kosmos (:relation p))]
                  (if-some [nm (or (:name tp) (:title tp))]
                    (keyword nm)
                    :relation))))
            (:hyle kosmos))
      :syndesmos))

(defn- external-entries [kosmos seen root]
  (->> seen
       (mapcat #(neighbours kosmos %))
       (remove #(or (nil? %) (contains? seen %)))
       distinct
       sort
       (mapv (fn [t] {:topos t :ref t}))))

(defn- syndesmoi-of [kosmos seen]
  (->> seen
       (mapcat (fn [from]
                 (for [to (sort (c/links-from kosmos from))
                       :when (contains? seen to)]
                   (cond-> {:from from :to to}
                     true (assoc :kind (edge-kind kosmos seen from to))))))
       (sort-by (juxt :from :to))
       vec))

(defn- methexeis-of [kosmos seen hyle]
  (->> seen
       (keep (fn [t]
               (let [p (get hyle t)]
                 (when (#{:methexis :span} (:kind p))
                   (let [src (:source p)
                         sp (if (and src (some? (:off p)) (some? (:len p)))
                              (str src "@" (:off p) "." (:len p))
                              src)]
                     {:span sp :into t})))))
       (sort-by (juxt :span :into))
       vec))

(defn- ekdoseis-of [seen hyle]
  (->> seen
       (keep (fn [t]
               (when-some [parent (:edition-of (get hyle t))]
                 {:topos t :parent parent :truncated (not (contains? seen parent))})))
       (sort-by :topos)
       vec))

(defn- paradosis-of [kosmos seen]
  (let [prov (get-in kosmos [:koine :provenance] {})
        adm  (:admitted kosmos)]
    (into (sorted-map)
          (for [t seen
                :let [origins (get prov t)]
                :when (seq origins)]
            [t (cond-> {:from (first (sort origins)) :ref t}
                 (some? (get adm t)) (assoc :admitted-at (get adm t)))]))))

(defn ekloge
  "The picking-out (ἐκλογή): a breadth-first closure walk over a cosmos VALUE —
  pure, cycle-safe, no I/O. :ekloge :closed carries the sources of every extent
  it names; :open records them in :external instead (docs/THEKE.md §4, law
  'Nothing implicit')."
  [kosmos {:keys [root closure aspects ekloge origin]
           :or {closure 1 aspects default-aspects ekloge :closed}}]
  (let [root-topos (bare-ref root)
        seen (loop [seen #{} frontier (if root-topos [root-topos] []) depth 0]
               (let [seen (into seen frontier)
                     nxt  (when (< depth closure)
                            (->> frontier
                                 (mapcat #(neighbours kosmos %))
                                 (remove #(or (nil? %) (contains? seen %)))
                                 distinct
                                 sort))
                     nxt  (vec nxt)]
                 (if (or (empty? nxt) (>= depth closure))
                   seen
                   (recur seen nxt (inc depth)))))
        hyle (into (sorted-map)
                   (keep (fn [t] (when-some [p (c/hyle-at kosmos t)] [t p]))
                         (sort seen)))
        seen (set (keys hyle))
        pinax (mapv (fn [t]
                      (let [p (get hyle t)]
                        {:topos t
                         :kind (:kind p)
                         :bytes (count (.getBytes (pr-str p) "UTF-8"))}))
                    (sort (keys hyle)))
        base (cond-> (empty-theke {:origin origin :root (or root root-topos)
                                   :closure closure :ekloge ekloge})
               (:payload aspects) (assoc :hyle hyle)
               true (assoc :pinax pinax
                           :syndesmoi (if (:links aspects) (syndesmoi-of kosmos seen) [])
                           :methexeis (if (:extents aspects) (methexeis-of kosmos seen hyle) [])
                           :ekdoseis (if (:editions aspects) (ekdoseis-of seen hyle) [])
                           :external (if (= :open ekloge) (external-entries kosmos seen root-topos) [])
                           :paradosis (paradosis-of kosmos seen)))
        d (pinax-digest base)]
    (assoc base :pinax-digest d :digest d)))

(defn encode [theka] (pr-str theka))

(defn decode [s]
  (let [th (edn/read-string s)]
    (cond
      (not (map? th))
      (throw (ex-info "unsupported thekē format" {:cause {:unsupported-format th}}))

      (not= format-version (:theka th))
      (throw (ex-info "unsupported thekē format" {:cause {:unsupported-format (:theka th)}}))

      :else th)))

(defn verify
  "Integrity, not trust: every carried piece must re-derive its own address through
  dispatch/topos-of — the same oracle koine uses, never a second implementation.
  A thekē that fails is refused as a whole; a partial admit is not a thing."
  [ctx theka]
  (let [theka (or theka {})
        hyle  (or (:hyle theka) {})
        check-ctx (update (or ctx c/empty-cosmos) :hyle
                          #(merge (or % {}) hyle))
        report
        (reduce (fn [acc [topos piece]]
                  (let [derived (try {:ok (dispatch/topos-of check-ctx piece)}
                                     (catch Exception e {:err (or (.getMessage ^Exception e)
                                                                  (str e))}))]
                    (cond
                      (:err derived) (update acc :unverifiable conj {:topos topos :why (:err derived)})
                      (not= topos (:ok derived)) (update acc :mismatched conj
                                                         {:topos topos :derived (:ok derived)})
                      :else acc)))
                {:mismatched [] :unverifiable []}
                (sort-by key hyle))
        expected (pinax-digest theka)
        stored-digest (get theka :digest)
        stored-pinax  (get theka :pinax-digest)
        digest-mismatch? (or (and (some? stored-digest) (not= stored-digest expected))
                             (and (some? stored-pinax) (not= stored-pinax expected)))
        ok? (and (empty? (:mismatched report))
                 (empty? (:unverifiable report))
                 (not digest-mismatch?))]
    (assoc report
           :ok? ok?
           :pinax expected
           :digest-mismatch? digest-mismatch?)))

(defn diff
  "What will this do to my store? Never let a user find out by letting it run."
  [kosmos theka]
  (reduce (fn [acc [topos piece]]
            (let [current (c/hyle-at kosmos topos)]
              (cond
                (nil? current) (update acc :new conj topos)
                (= current piece) (update acc :same conj topos)
                :else (update acc :refused conj {:topos topos :reason :collision}))))
          {:new [] :same [] :refused []}
          (sort-by key (or (:hyle theka) {}))))

(defn- verification-refusals [v]
  (into []
        (concat (map #(assoc % :reason :topos-mismatch) (:mismatched v))
                (map #(assoc % :reason :unverifiable) (:unverifiable v))
                (when (:digest-mismatch? v) [{:reason :digest-mismatch}]))))

(defn germinate
  "Admit a case into a cosmos value through the existing identity guard: same bytes -> same
  address -> no-op; divergent bytes at an existing address -> typed refusal. The store is
  returned, not mutated; the CLI verb persists it, because I/O is the adapter's job."
  [kosmos theka]
  (let [v (verify kosmos theka)]
    (if-not (:ok? v)
      {:kosmos' kosmos :admitted 0 :idempotent 0
       :refused (verification-refusals v) :verification v}
      (let [{:keys [kosmos' admitted idempotent refused]}
            (reduce (fn [st [topos piece]]
                      (let [current (c/hyle-at (:kosmos' st) topos)]
                        (cond
                          (= current piece)
                          (update st :idempotent inc)

                          (some? current)
                          (update st :refused conj {:topos topos :reason :collision})

                          :else
                          (let [r (dg/admit-hyle (:kosmos' st) {:topos topos :piece piece})]
                            (cond
                              (= :ok (:status r))
                              (-> st (assoc :kosmos' (:kosmos r)) (update :admitted inc))

                              :else
                              (update st :refused conj
                                      {:topos topos :reason :admit-refused
                                       :cause (:cause r)}))))))
                    {:kosmos' kosmos :admitted 0 :idempotent 0 :refused []}
                    (sort-by key (or (:hyle theka) {})))
            kosmos' (reduce (fn [k {:keys [from to]}]
                              (if (and (c/hyle-at k from) (c/hyle-at k to))
                                (c/link k from to)
                                k))
                            kosmos'
                            (:syndesmoi theka))]
        {:kosmos' kosmos' :admitted admitted :idempotent idempotent
         :refused refused :verification v}))))
