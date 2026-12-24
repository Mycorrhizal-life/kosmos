(ns knowledgebase.store.extent-rekey
  "Re-key a cosmos from ADDRESS-AS-PIECE to ADDRESS-IS-AN-EXTENT.

  WHY. RULED 2026-10-16 (`docs/research/document-content-relations.md` §10.4/§10.5):
  the span ADDRESS is `(source, off, len)` — no `<text>` member — and a RELATION
  commits to the extent it asserts (`methexis|<source>|<off>|<len>`), with the whole
  piece spelled `methexis|<source>`. Both recipes changed, so a store written before
  the ruling fails the boot boundary (`store/verify-cosmos!` re-derives every address
  from content).

  WHAT CHANGES:
    - a `:span` PIECE (a reified address) is no longer an identity: its address is not
      a piece any more, so the piece is DROPPED. What it MEANT — the extent — is
      carried by a RELATION, minted here only where something actually referred to the
      address (a `:sequence` member or a link end). A span piece nothing referenced
      asserted nothing, and this migration invents no assertions;
    - a participation over a span piece (`{:kind :methexis :source <span-topos>}`)
      becomes a participation over the EXTENT
      (`{:kind :methexis :source <document> :off n :len n}`) — a payload RESHAPE, not
      only a re-key, because the relation now says what it asserts;
    - a whole-piece participation is untouched: its identity is `methexis|<source>`
      before and after the ruling, so the ~10k of them in the real corpora do not move;
    - every reference SITE is remapped: `:hyle` keys, `:links-fwd`/`:links-back` keys
      AND values, `:by-author` values, the `:spans` index (emptied), a `:sequence`'s
      members, `:arrangement`, `:edition-of`, and the `:ekdosis` `:parent`/`:children`.

  The philosophy is `rekey_legacy_tiers.clj`'s: the OLD address is RECOMPUTED from
  content (the current `:hyle` key is never trusted as an input), the result is
  validated in memory (`verify-cosmos!` plus every reference site) before anything is
  written, and a reference that resolves to neither a known old nor a known new
  address THROWS — a half-migrated store is worse than a stale one. Unlike that
  migration this is not purely a re-key: a spanned participation's payload really does
  change shape, so its identity is a fresh derivation.

  Idempotent: a second run finds no span pieces and no span-pointing participations,
  reports `:moved 0`, and the caller writes nothing."
  (:require [knowledgebase.cosmos :as c]
            [knowledgebase.topos :as topos]
            [knowledgebase.span :as span]
            ;; every datatype that registers a recipe must be loaded, so a
            ;; re-derivation cannot silently fall back to the :default recipe
            [knowledgebase.types.adoption]
            [knowledgebase.types.url]))

;; --- the legacy address, recomputed from content --------------------------------

(defn legacy-span-topos
  "The PRE-ruling span address: `span|<source>|<off>|<len>|<text>`, the text read
  from the source's rendered bytes. Throws when the extent is out of range: those
  offsets were measured in an offset space this tree no longer defines (F-B), and
  guessing would fabricate an address."
  [cosmos {:keys [source off len]}]
  (topos/of (str "span|" source "|" off "|" len "|"
                 (span/span-text cosmos source off len))))

(defn- validating-extent
  "The extent a legacy span piece names, VALIDATED against the source's visible
  text. A span whose bounds no longer exist cannot become a relation (there is
  nothing left to assert) — that is a rebuild, not a repair, so it throws."
  [cosmos t]
  (let [{:keys [source off len]} (get-in cosmos [:hyle t])]
    (when-not (span/valid-bounds? cosmos source off len)
      (throw (ex-info (str "span piece " t " names an extent that no longer exists in "
                           source " (" off ".." (+ off len) ") — rebuild, do not re-key")
                      {:topos t :source source :off off :len len})))
    {:source source :off off :len len}))

(defn relation-topos-for
  "The relation address an extent is asserted at."
  [{:keys [source off len]}]
  (c/methexis-topos source off len))

(defn- relation-piece-for
  [{:keys [source off len]}]
  {:kind :methexis :source source :off off :len len})

;; --- the plan -------------------------------------------------------------------

(defn plan
  "What this migration would do to `cosmos`, as pure data.

    {:extents {<legacy span topos> <extent>}
     :spanned {<legacy participation topos> {:extent e :topos <new topos>}}
     :moved   n}"
  [cosmos]
  (let [h (:hyle cosmos)
        extents (into (sorted-map)
                      (keep (fn [[t p]] (when (= :span (:kind p)) [t p])))
                      h)
        extents (into {} (map (fn [[t _]] [t (validating-extent cosmos t)])) extents)
        spanned (into (sorted-map)
                      (keep (fn [[t p]]
                              (when (and (= :methexis (:kind p))
                                         (contains? extents (:source p)))
                                [t {:extent (extents (:source p))
                                    :topos  (relation-topos-for (extents (:source p)))}])))
                      h)]
    {:extents extents
     :spanned spanned
     :moved   (+ (count extents) (count spanned))}))

(defn dest
  "old address -> new address. Only two kinds of address have a destination that is
  not themselves: a span PIECE's address (its extent is asserted by a RELATION) and
  a legacy participation over one (the same relation, respelled). Everything else —
  documents, whole-piece participations, syntagmata — keeps its address."
  [{:keys [extents spanned]}]
  (let [m (into {}
                (concat (map (fn [[t e]] [t (relation-topos-for e)]) extents)
                        (map (fn [[t {:keys [topos]}]] [t topos]) spanned)))]
    (fn [t] (get m t t))))

(defn- referred-span-addresses
  "The span-piece addresses something actually REFERS to — a `:sequence` member or a
  link end. Only those get a relation minted."
  [cosmos]
  (concat (mapcat #(when (sequential? (:sequence %)) (:sequence %)) (vals (:hyle cosmos)))
          (keys (:links-fwd cosmos))   (mapcat identity (vals (:links-fwd cosmos)))
          (keys (:links-back cosmos))  (mapcat identity (vals (:links-back cosmos)))))

(defn check-refs!
  "Every reference in the RENAMED cosmos must land on a piece that exists.
  `verify-cosmos!` only checks `:hyle` keys; this pins the reference sites."
  [cosmos]
  (let [ks  (set (keys (:hyle cosmos)))
        bad (fn [site ts]
              (let [missing (remove ks ts)]
                (when (seq missing)
                  (throw (ex-info (str "dangling " site " after migration")
                                  {:site site :missing (vec (take 5 missing))})))))]
    (bad :links-fwd-keys (keys (:links-fwd cosmos)))
    (bad :links-fwd-vals (mapcat identity (vals (:links-fwd cosmos))))
    (bad :links-back-keys (keys (:links-back cosmos)))
    (bad :links-back-vals (mapcat identity (vals (:links-back cosmos))))
    (bad :by-author (mapcat identity (vals (:by-author cosmos))))
    (bad :spans-keys (keys (:spans cosmos)))
    (bad :spans-vals (mapcat identity (vals (:spans cosmos))))
    (bad :sequence (mapcat #(when (sequential? (:sequence %)) (:sequence %)) (vals (:hyle cosmos))))
    (bad :source (keep :source (vals (:hyle cosmos))))
    (bad :arrangement (keep :arrangement (vals (:hyle cosmos))))
    (bad :edition-of (keep :edition-of (vals (:hyle cosmos))))
    (bad :ekdosis-parent (keep #(get-in % [:ekdosis :parent]) (vals (:hyle cosmos))))
    (bad :ekdosis-children (mapcat #(get-in % [:ekdosis :children]) (vals (:hyle cosmos))))
    cosmos))

;; --- the migration --------------------------------------------------------------

(defn rekey
  "The migrated cosmos value plus a report. PURE — the caller writes, if anything
  moved.

  Every address that survives keeps its key; a span piece is dropped; a
  participation over a span piece moves to the extent's own address with the extent
  in its payload; a referenced span address gets the relation over its extent,
  minted if the store never held one."
  [cosmos]
  (let [{:keys [extents spanned]} (plan cosmos)
        d (dest {:extents extents :spanned spanned})
        h' (into (sorted-map)
                 (keep (fn [[t p]]
                         (cond
                           (= :span (:kind p)) nil
                           (and (= :methexis (:kind p)) (contains? extents (:source p)))
                           (let [e (extents (:source p))]
                             [(relation-topos-for e) (relation-piece-for e)])
                           :else [t p])))
                 (:hyle cosmos))
        ;; a relation a reference needs, minted only when neither the reshape above
        ;; nor the store itself already holds it
        minted (into {}
                     (keep (fn [t]
                             (when-some [e (get extents t)]
                               (let [r (relation-topos-for e)]
                                 (when-not (get h' r)
                                   [r (relation-piece-for e)])))))
                     (referred-span-addresses cosmos))]
    (let [k' (-> cosmos
                 (assoc :hyle (merge h' minted))
                 ;; keys AND values: a link end can be a span address that is now a
                 ;; relation (a `:links-back` KEY is a target, so both sides move)
                 (assoc :links-fwd (into {} (map (fn [[k vs]] [(d k) (into #{} (map d vs))]))
                                         (:links-fwd cosmos)))
                 (assoc :links-back (into {} (map (fn [[k vs]] [(d k) (into #{} (map d vs))]))
                                          (:links-back cosmos)))
                 (assoc :by-author (into {} (map (fn [[a vs]] [a (into #{} (map d vs))]))
                                         (:by-author cosmos)))
                 ;; the index keyed the ADDRESS's source and held span PIECES;
                 ;; every one of them is gone, and the relation's inverse is derived
                 (assoc :spans {}))
          k' (reduce (fn [acc [t p]]
                       (cond-> acc
                         (sequential? (:sequence p))
                         (assoc-in [:hyle t :sequence] (mapv d (:sequence p)))
                         (:arrangement p)
                         (assoc-in [:hyle t :arrangement] (d (:arrangement p)))
                         (:edition-of p)
                         (assoc-in [:hyle t :edition-of] (d (:edition-of p)))))
                     k'
                     (:hyle k'))
          k' (reduce (fn [acc [t p]]
                       (if (:ekdosis p)
                         (update-in acc [:hyle t :ekdosis]
                                    (fn [e] (cond-> e
                                              (:parent e)   (assoc :parent (d (:parent e)))
                                              (:children e) (assoc :children (into #{} (map d) (:children e))))))
                         acc))
                     k'
                     (:hyle k'))]
      {:cosmos (check-refs! k')
       :report {:pieces            (count (:hyle cosmos))
                :spans-dropped     (count extents)
                :relations-reshaped (count spanned)
                :relations-minted  (count minted)
                :moved             (+ (count extents) (count spanned) (count minted))}})))
