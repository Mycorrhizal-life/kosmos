(ns rekey-legacy-tiers
  "One-shot, re-runnable, IDEMPOTENT repair of the legacy scale tiers.

   WHY (see docs/research/iso27002-assessment.md §9 follow-up 2):
   `target/bench/cosmos-{1,2,4}.edn` were built by `scripts/mcp_bench.clj`
   with the PRE-`pr-str` payload identity recipe — a piece was stored under
   sha256(\"<kind>|<name>|<raw payload>\"), while the open
   `knowledgebase.dispatch/topos-of :default` recipe now derives
   sha256(\"<kind>|<name>|<pr-str payload>\"). 5,656 / 11,310 / 22,618 of
   their pieces therefore fail `knowledgebase.store/verify-cosmos!`, which
   the MCP boot boundary now enforces, so the tiers refuse to boot.

   The recipe change altered only ADDRESSES, never piece content: the same
   pieces under their newly derived topoi describe the same universe, and
   old->new is a bijection. So this migration RE-KEYS rather than rebuilds.
   That matters because the derived sidecars carry embedding vectors whose
   recomputation needs Ollama, which is NOT installed in this environment; a
   rebuild-from-corpus would silently destroy them. Vectors are keyed by topos
   and derived from unchanged payload text, so they re-key with the pieces.

   The old and new addresses are BOTH recomputed from piece content (the
   current :hyle key is never trusted as an input), so the script is safe on a
   partially migrated universe: a reference already spelled with its NEW
   address is left alone. Every reference site is remapped: :links-fwd and
   :links-back keys AND values, :by-author values, :spans keys and values, a
   :methexis piece's :source, a :span piece's :source (its topos depends on
   the source), a :syntagma piece's :sequence and :arrangement, and an
   :ekdosis :parent/:children. A reference that resolves to neither a known
   old nor a known new address throws — a half-migrated universe is worse
   than a stale one.

   The sidecar's vector map and the ANN graph's node keys (:vectors :norms
   :levels, :adj keys and edge targets, :entry) are re-keyed. If the graph is
   not internally consistent afterwards (unmappable nodes, stranded
   reachability) it is DISCARDED (:ann nil) rather than corrupted — vectors
   are expensive, the graph is rebuildable in-process. A stale :zetesis index
   (its :n-docs no longer equals the cosmos size, or it references unmappable
   topoi) is dropped for the same reason: it is inert/rebuilt at boot.

   `:edition-of` (added to the header 2026-10-16 after F23 was reported). The 256-hop
   `:edition-of` question was asked by the dogfood workstream: this script DOES handle it,
   in both places that matter — `remap-piece` re-keys the field itself (`(:edition-of p)`,
   alongside `:arrangement` and the `:ekdosis` `:parent`/`:children`), and `check-refs!`
   pins it as a reference site (`(bad :edition-of (keep :edition-of ...))`), so a dangling
   one throws rather than surviving. Deriving a `:syntagma` address needs no fixpoint step
   for it either: `address-of` calls `(d/topos-of old-cosmos piece)`, and the oracle reads
   `:edition-of` straight off the piece (one hop, since the arrangement recipe became
   parent-relative at `e602953`), so `:old` and `:new` are equal for every `:syntagma` —
   the payload recipe is the only thing this migration moves. And it is safe against a
   store written BEFORE `e602953`: such an edition's stored key is not any address this
   script computes, so `dest!` THROWS on the first reference to it (\"holds neither a known
   old nor a known new address\") — loud, never a silent mis-remap. Measured anyway: every
   real store holds ZERO pieces carrying `:edition-of` (see
   `docs/research/document-content-relations.md` §13), so this path is idle in practice.

   Run from the repo root (scripts/ is NOT on the classpath):
     clojure -J-Xmx14g -M -e \"(load-file \\\"scripts/rekey_legacy_tiers.clj\\\") ((resolve 'rekey-legacy-tiers/-main))\"

   Optional args: cosmos paths (default the three legacy tiers). The
   production `target/bench/regrow/cosmos.edn` is consistent and MUST NOT be
   passed."
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.set :as set]
            [clojure.string :as str]
            [knowledgebase.cosmos :as c]
            [knowledgebase.dispatch :as d]
            [knowledgebase.noema.hnsw :as hnsw]
            [knowledgebase.span :as span]
            [knowledgebase.store :as store]
            [knowledgebase.store.atomic :as atomic]
            [knowledgebase.store.edn :as edn-store]
            [knowledgebase.topos :as topos]
            ;; identity recipes must be registered for EVERY datatype
            [knowledgebase.types.adoption]
            [knowledgebase.types.url]))

(def ^:private default-cosmoi
  ["target/bench/cosmos-1.edn"
   "target/bench/cosmos-2.edn"
   "target/bench/cosmos-4.edn"])

;; --- tolerant EDN reading -----------------------------------------------------
;; `slurp` builds the whole file through a StringBuffer (2x growth) and dies
;; past ~2^29 chars; the 602 MB tier-4 sidecar crosses that line. `edn/read`
;; over a PushbackReader parses incrementally, so it has no such limit.

(defn- read-edn-file
  [path]
  (with-open [r (java.io.PushbackReader. (io/reader (io/file path)))]
    (edn/read {:eof ::eof} r)))

(defn- sidecars-for
  "EVERY sidecar that belongs to `cosmos-path`. Two conventions exist on disk:
   the current `<cosmos>.edn.noema.edn` (what `store.edn/sidecar-path` and the
   boot wire use) and the pre-convention `<cosmos>.noema.edn` (tiers 2 and 4
   were built with it, and `usertest/sweep.sh:54` still copies the legacy
   spelling). Tier 1 has BOTH, so both are migrated — a stale sidecar left at
   the old addresses is exactly the orphaned-vector inconsistency this script
   exists to remove."
  [cosmos-path]
  (->> [(edn-store/sidecar-path cosmos-path)
        (str/replace cosmos-path #"\.edn$" ".noema.edn")]
       distinct
       (filter #(.exists (io/file %)))))

;; --- old and new address functions --------------------------------------------

(defn- default-recipe-kind?
  "True when `kind` rides the open :default recipe (the one that gained
   `pr-str`), false when a datatype registered its own `topos-of`."
  [kind]
  (identical? (get-method d/topos-of kind) (get-method d/topos-of :default)))

(defn- text-span-topos
  [old-cosmos piece source-addr]
  (span/span-topos source-addr (:off piece) (:len piece)
                   (span/span-text old-cosmos (:source piece) (:off piece) (:len piece))))

(defn- address-of
  "A piece's address under the requested recipe. `src` maps a reference to its
   address under the SAME recipe (`:old` or `:new`), or nil while that source
   is not yet resolved. Source-dependent kinds refuse to derive from an
   unresolved source (a nil source would collide every pending piece onto one
   bogus address)."
  [recipe old-cosmos piece src]
  (case (:kind piece)
    :methexis (if-some [s (src (:source piece))]
                (c/methexis-topos s)
                (throw (ex-info "source not yet resolved" {})))
    :span     (if-some [s (src (:source piece))]
                (text-span-topos old-cosmos piece s)
                (throw (ex-info "source not yet resolved" {})))
    (if (default-recipe-kind? (:kind piece))
      (if (= :old recipe)
        (topos/of (str (name (:kind piece)) "|"
                       (:name (:demiourgos piece) "") "|"
                       (:payload piece)))
        (d/topos-of old-cosmos piece))
      ;; custom recipes that did not change (:syntagma, :url, ...)
      (d/topos-of old-cosmos piece))))

(defn- compute-addresses
  "For every piece keyed by its CURRENT topos, {:old <old address> :new <new
   address>}, resolving the source-dependent recipes by fixpoint. Throws on a
   cycle, on a reference-bearing kind whose refs this migration does not
   guess (:adoption — absent from these tiers), and when the renaming is not
   a bijection."
  [kosmos]
  (let [h (:hyle kosmos)]
    (doseq [[t p] h]
      (when (= :adoption (:kind p))
        (throw (ex-info (str "refusing: :adoption piece at " t
                             " has a ref-bearing payload this migration does not guess")
                        {:topos t :kind :adoption}))))
    (loop [acc {}, pass 0]
      (if (= (count acc) (count h))
        (let [news (map :new (vals acc))]
          (when (< (count (distinct news)) (count h))
            (throw (ex-info "address renaming is not a bijection"
                            {:distinct (count (distinct news)) :pieces (count h)})))
          acc)
        (let [acc' (reduce (fn [a [t p]]
                             (if (contains? a t)
                               a
                               (let [src (fn [recipe ref]
                                           (when-some [r (get a ref)]
                                             (get r recipe)))]
                                 (try
                                   (assoc a t {:old (address-of :old kosmos p #(src :old %))
                                               :new (address-of :new kosmos p #(src :new %))})
                                   (catch Exception _ a)))))
                           acc h)]
          (when (= acc' acc)
            (throw (ex-info "unresolvable address dependencies (cycle?)"
                            {:resolved (count acc) :pieces (count h)})))
          (recur acc' (inc pass)))))))

;; --- reference remapping ------------------------------------------------------

(defn- dest-fn
  "old-address -> new-address, tolerating an already-migrated spelling: a
   reference already holding its NEW address maps to itself; anything else is
   nil (an orphan)."
  [addresses]
  (let [old->new (into {} (map (fn [[_ {:keys [old new]}]] [old new])) addresses)
        new-set  (set (map :new (vals addresses)))]
    (fn [t]
      (or (get old->new t)
          (when (contains? new-set t) t)))))

(defn- dest!
  [dest t]
  (or (dest t)
      (throw (ex-info (str "reference site holds neither a known old nor a known new address: "
                           (pr-str t))
                      {:ref t}))))

(defn- remap-set [dest s] (into #{} (map #(dest! dest %)) s))
(defn- remap-coll [dest v] (mapv #(dest! dest %) v))

(defn- remap-piece
  "Every intra-piece reference to another piece's address."
  [p dest]
  (cond-> p
    (#{:methexis :span} (:kind p)) (assoc :source (dest! dest (:source p)))
    (and (= :syntagma (:kind p)) (sequential? (:sequence p)))
    (assoc :sequence (remap-coll dest (:sequence p)))
    (:arrangement p) (assoc :arrangement (dest! dest (:arrangement p)))
    (:edition-of p)  (assoc :edition-of (dest! dest (:edition-of p)))
    (:ekdosis p)     (update :ekdosis
                             (fn [e] (cond-> e
                                       (:parent e)   (assoc :parent (dest! dest (:parent e)))
                                       (:children e) (assoc :children (remap-set dest (:children e))))))))

(defn- remap-cosmos
  "The renamed cosmos value: :hyle keys AND every reference site, keyed by
   each piece's NEW address (its current key is ignored)."
  [kosmos addresses dest]
  (-> kosmos
      (assoc :hyle (into (sorted-map)
                         (map (fn [[t p]] [(:new (addresses t)) (remap-piece p dest)]))
                         (:hyle kosmos)))
      (assoc :links-fwd (into {} (map (fn [[k vs]] [(dest! dest k) (remap-set dest vs)]))
                              (:links-fwd kosmos)))
      (assoc :links-back (into {} (map (fn [[k vs]] [(dest! dest k) (remap-set dest vs)]))
                               (:links-back kosmos)))
      (assoc :by-author (into {} (map (fn [[a vs]] [a (remap-set dest vs)]))
                              (:by-author kosmos)))
      (assoc :spans (into {} (map (fn [[k vs]] [(dest! dest k) (remap-set dest vs)]))
                          (:spans kosmos)))))

;; --- integrity of the migrated value ------------------------------------------

(defn- check-refs!
  "Every reference in the RENAMED cosmos must land on a piece that exists.
   verify-cosmos! only checks :hyle keys; this pins the reference sites."
  [kosmos]
  (let [keys (set (keys (:hyle kosmos)))
        bad  (fn [site ts]
               (let [missing (remove keys ts)]
                 (when (seq missing)
                   (throw (ex-info (str "dangling " site " after migration")
                                   {:site site :missing (vec (take 5 missing))})))))]
    (bad :links-fwd-keys (keys (:links-fwd kosmos)))
    (bad :links-fwd-vals (mapcat identity (vals (:links-fwd kosmos))))
    (bad :links-back-keys (keys (:links-back kosmos)))
    (bad :links-back-vals (mapcat identity (vals (:links-back kosmos))))
    (bad :by-author (mapcat identity (vals (:by-author kosmos))))
    (bad :spans-keys (keys (:spans kosmos)))
    (bad :spans-vals (mapcat identity (vals (:spans kosmos))))
    (bad :sequence (mapcat #(when (sequential? (:sequence %)) (:sequence %)) (vals (:hyle kosmos))))
    (bad :source (keep :source (vals (:hyle kosmos))))
    (bad :arrangement (keep :arrangement (vals (:hyle kosmos))))
    (bad :edition-of (keep :edition-of (vals (:hyle kosmos))))
    (bad :ekdosis-parent (keep #(get-in % [:ekdosis :parent]) (vals (:hyle kosmos))))
    (bad :ekdosis-children (mapcat #(get-in % [:ekdosis :children]) (vals (:hyle kosmos))))
    kosmos))

(defn- count-moved [dest ts] (count (filter #(not= (dest! dest %) %) ts)))

;; --- sidecar re-keying ---------------------------------------------------------

(defn- rekey-tab
  "Re-key a {topos x} map through `dest`, dropping keys with no destination.
   Returns [new-map dropped renamed]."
  [tab dest]
  (let [kept    (keep (fn [[t v]] (when-some [nt (dest t)] [nt [t v]])) tab)
        dropped (- (count tab) (count kept))
        renamed (count (filter (fn [[nt [t _]]] (not= nt t)) kept))]
    [(into {} (map (fn [[nt [_ v]]] [nt v])) kept) dropped renamed]))

(defn- rekey-graph
  "Re-key an HNSW graph value. Returns {:graph g' :dropped n :renamed n} when
   the result is internally consistent (all edges/entry land on members and
   layer-0 reachability from :entry covers every member), or
   {:graph nil :reason <why>} when it is not safe to keep."
  [g dest]
  (let [[v* vo vr] (rekey-tab (:vectors g) dest)
        [n* _ _]   (rekey-tab (:norms g) dest)
        [l* _ _]   (rekey-tab (:levels g) dest)
        adj*       (into {}
                         (map (fn [[layer am]]
                                [layer (into {}
                                             (keep (fn [[t nbrs]]
                                                     (when-some [nt (dest t)]
                                                       [nt (into #{} (keep dest) nbrs)])))
                                             am)]))
                         (:adj g))
        entry      (dest (:entry g))
        g*         (assoc g :vectors v* :norms n* :levels l* :adj adj* :entry entry)
        nodes      (set (keys v*))
        targets    (into #{} (for [[_ am] adj*, [_ nbrs] am, t nbrs] t))]
    (cond
      (nil? (:entry g))            {:graph nil :reason "graph has no :entry"}
      (nil? entry)                 {:graph nil :reason "entry address not in the migrated set"}
      (not (contains? nodes entry)) {:graph nil :reason "entry is not a member after re-key"}
      (not (set/subset? targets nodes)) {:graph nil :reason "edges target non-member nodes"}
      :else
      (let [reached (#'hnsw/reachable-from g* entry)]
        (if (set/subset? nodes reached)
          {:graph g* :dropped vo :renamed vr}
          {:graph nil
           :reason (str (count (set/difference nodes reached))
                        " nodes unreachable from :entry after dropping orphan edges")})))))

(defn- rekey-zetesis
  "Re-key a persisted lexical index, or nil + a reason when it is stale by its
   own contract (its :n-docs no longer equals the cosmos size, or it references
   topoi this renaming cannot place). A dropped index is rebuilt in-process."
  [z dest n-hyle]
  (cond
    (not= (:n-docs z) n-hyle)
    [nil (str "n-docs " (:n-docs z) " != cosmos " n-hyle)]

    (some #(nil? (dest (key %))) (:meta z))
    [nil "references topoi absent from :hyle"]

    (some #(nil? (dest (key %))) (mapcat #(keys (val %)) (:postings z)))
    [nil "postings reference topoi absent from :hyle"]

    :else
    [(-> z
         (update :meta #(into {} (map (fn [[t v]] [(dest t) v])) %))
         (update :postings #(into {}
                                  (map (fn [[tok ts]]
                                         [tok (into {} (map (fn [[t tf]] [(dest t) tf])) ts)]))
                                  %)))
     nil]))

;; --- per-tier migration --------------------------------------------------------

(defn- migrate-sidecar!
  "Re-key one sidecar file in place. Prints what it did (or why it changed
   nothing)."
  [side-path dest n]
  (let [side   (read-edn-file side-path)
        ;; tolerate the damaged/wrapped shape `{:vectors {:vectors {...}}}`
        tables (:vectors side)
        tables (if (and (map? tables) (contains? tables :vectors)) (:vectors tables) tables)
        [vecs* vdrop vren] (reduce-kv
                            (fn [[acc drops rens] model tab]
                              (let [[t* d r] (rekey-tab tab dest)]
                                [(assoc acc model t*) (+ drops d) (+ rens r)]))
                            [{} 0 0]
                            tables)
        graph? (get-in side [:ann :graph])
        grekey (when graph? (rekey-graph graph? dest))
        g*     (:graph grekey)
        gdrop  (:dropped grekey 0)
        gren   (:renamed grekey 0)
        greason (:reason grekey)
        ann*   (cond
                 (not graph?) (:ann side)
                 g*           (assoc (:ann side) :graph g*)
                 :else        nil)
        [z* zreason] (when (:zetesis side) (rekey-zetesis (:zetesis side) dest n))]
    (when greason
      (println " !! ANN graph not safely re-keyable (" greason ") — DISCARDED (:ann nil); vectors kept"))
    (when zreason
      (println " !! dropping stale :zetesis (" zreason ") — rebuilt at boot"))
    (let [new-side (cond-> {:format 2 :vectors vecs* :ann ann*}
                     (and z* (nil? zreason)) (assoc :zetesis z*))
          side-changed? (or (pos? vdrop) (pos? vren)
                            (and graph? (nil? g*)) (and graph? (pos? gdrop))
                            (boolean zreason))]
      (println " sidecar" side-path ":" (count (mapcat vals (vals tables))) "vectors before;"
               "dropped:" vdrop "re-keyed:" vren
               "| graph:" (if graph? (if g* (str "kept (" gren " node keys re-keyed, " gdrop " orphan nodes dropped)")
                                       "DISCARDED")
                              (if (nil? (:ann side)) "absent" "legacy/no-graph"))
               "| zetesis:" (if (:zetesis side) (if zreason "dropped" "re-keyed") "absent"))
      (if side-changed?
        (do (edn-store/save-sidecar! side-path new-side)
            (println "  wrote sidecar"))
        (println "  sidecar unchanged — no write")))))

(defn- migrate-tier
  [path]
  (println "\n=====" path)
  (let [kosmos  (read-edn-file path)
        h       (:hyle kosmos)
        n       (count h)
        before  (try (store/verify-cosmos! kosmos) nil
                     (catch Exception _ :mismatch))
        addresses (compute-addresses kosmos)
        dest    (dest-fn addresses)
        base-moved (count (remove (fn [[t {:keys [new]}]] (= t new)) addresses))
        sites   {:hyle-keys        base-moved
                 :links-fwd-keys   (count-moved dest (keys (:links-fwd kosmos)))
                 :links-fwd-vals   (count-moved dest (mapcat identity (vals (:links-fwd kosmos))))
                 :links-back-keys  (count-moved dest (keys (:links-back kosmos)))
                 :links-back-vals  (count-moved dest (mapcat identity (vals (:links-back kosmos))))
                 :by-author-vals   (count-moved dest (mapcat identity (vals (:by-author kosmos))))
                 :spans-keys       (count-moved dest (keys (:spans kosmos)))
                 :spans-vals       (count-moved dest (mapcat identity (vals (:spans kosmos))))
                 :methexis-source  (count-moved dest (keep #(when (= :methexis (:kind (val %))) (:source (val %))) h))
                 :span-source      (count-moved dest (keep #(when (= :span (:kind (val %))) (:source (val %))) h))
                 :sequence         (count-moved dest (mapcat #(when (sequential? (:sequence (val %))) (:sequence (val %))) h))
                 :arrangement      (count-moved dest (keep #(:arrangement (val %)) h))
                 :edition-of       (count-moved dest (keep #(:edition-of (val %)) h))
                 :ekdosis-parent   (count-moved dest (keep #(get-in (val %) [:ekdosis :parent]) h))
                 :ekdosis-children (count-moved dest (mapcat #(get-in (val %) [:ekdosis :children]) h))}]
    (println " pieces:" n " verify-before:" (if (= :mismatch before) "REFUSES" "passes")
             " addresses-moved:" base-moved)
    (let [kosmos' (check-refs! (remap-cosmos kosmos addresses dest))
          _     (store/verify-cosmos! kosmos')]
      (println " verify-after: passes  (" (count (:hyle kosmos')) "pieces )")
      (println " reference sites remapped:" (pr-str sites))
      (if (pos? base-moved)
        (do (atomic/replace-file! path (pr-str kosmos'))
            (println " wrote base"))
        (println " base already consistent — no write"))
      ;; --- sidecars (both naming conventions) ---
      (let [sides (sidecars-for path)]
        (if (empty? sides)
          (println " sidecars: none (tried" (edn-store/sidecar-path path) "and"
                   (str/replace path #"\.edn$" ".noema.edn") ")")
          (doseq [sp sides] (migrate-sidecar! sp dest n)))))))

(defn -main
  [& args]
  (let [paths (if (seq args) (vec args) default-cosmoi)]
    (doseq [p paths] (migrate-tier p))
    (println "\ndone.")))
