(ns knowledgebase.store.side-maps
  "Every cosmos-level SIDE MAP, and what a durable backend owes each one.

  A cosmos value is `:hyle` — the pieces, each at its own content address — plus
  a handful of side maps. Content addressing covers the pieces: `verify-cosmos!`
  re-derives every address at the boot boundary and refuses to serve bytes that
  do not match the name they sit under. NOTHING covers the side maps. So a
  backend that persists only the ones it happens to remember drops the rest
  SILENTLY: the piece set stays intact and provable while provenance, grant
  chains or an index quietly vanish. That is not hypothetical — `store/apothiki`
  and `store/sql` persisted exactly `{:links-fwd :links-back :by-author}` and
  dropped `:koine`, `:authority` and `:spans` on every round trip before this
  namespace existed (measured; see `test/knowledgebase/store/side_maps_test.clj`).
  The same loss class is already recorded in this repo from a different cause:
  E7's promotion used to rebuild the session cosmos from the enfilade ARTIFACT,
  which carries no side maps, and persisting that over the base EDN \"destroyed
  links and grants\" (`store/enfilade.clj:200-215`, `mcp.clj`'s
  `durable-cosmos` docstring).

  This namespace is the ONE declaration of that obligation, so a side map added
  to the core later cannot be forgotten in silence: backends read
  `persisted-keys` / call `rebuild-derived`, and `undeclared` gives a test teeth.

  Two classes:

    :persisted  the backend MUST write it and read it back. It is not derivable
                from `:hyle`, so dropping it loses information no later read can
                reconstruct.
    :derived    the backend MUST NOT persist it — a stale copy could then be
                served — and instead REBUILDS it from `:hyle` (`:rebuilt-by`
                names the one function that does).

  `:hyle` is not a side map and is not declared here: it is the payload, and it
  is persisted by definition (as blocks/rows, per backend)."
  (:require [knowledgebase.cosmos :as c]))

(def side-maps
  "Every side map a cosmos value may carry, with the obligation it puts on a
  durable backend. See the ns docstring for the three classes."
  (array-map
   :links-fwd
   {:class :persisted
    :why   "the forward syndesmos index; a piece names no outbound edge, so this
            is the only copy of an authored relation"}

   :links-back
   {:class :persisted
    :why   "the backlink index, written as the other end of the same authored
            assertion (`cosmos/link`); not derivable from `:links-fwd` by a
            reader that was not given the whole universe"}

   :by-author
   {:class :persisted
    :why   "demiourgos name -> topoi. In principle derivable from each piece's
            `:demiourgos`, and every backend persists it anyway as the
            O(1) answer `by-demiourgos` promises"}

   :koine
   {:class :persisted
    :why   "per-piece origin provenance + refusals of a resolved/materialized
            window (`koine/project-window`). Server-RECORDED: no digest covers
            it, and a round trip that drops it leaves remote pieces looking
            local — the exact defect `cosmos/merge-koine` exists to prevent"}

   :authority
   {:class :persisted
    :why   "the delegation chain of a GRANTED write, keyed by the record's own
            topos (`grant/record-authority`). Server-ASSIGNED provenance: a
            caller can never re-supply it, so losing it loses the audit of who
            was permitted to write what"}

   :admitted
   {:class :persisted
    :why   "topos -> ISO-8601 instant this universe ACCEPTED the piece
            (`cosmos/mark-admitted`). Server-ASSIGNED and outside every digest, so a
            caller cannot set it, and nothing can recompute it (the clock is gone) —
            a backend that drops it loses history no later read can rebuild, which is
            why it is persisted and NEVER backfilled. An entry that was never recorded
            stays absent and reads :unknown"}

   :spans
   {:class :derived
    :rebuilt-by `derive-spans
    :why   "source topos -> #{span-topos}. Fully derivable from `:hyle` (a span
            piece carries its own `:source`), so it is rebuilt here rather than
            persisted — a stale index can never be served. The index is
            VESTIGIAL BUT STILL LIVE (`70f7f36`): nothing on the transclusion
            path mints a span piece any more, yet a `kb_link` end spelled as a
            span address is still MATERIALIZED into one with `create-spans?`
            defaulting true (`demiourgia.clj:156-197`), and `admit` keeps
            indexing it (`cosmos.clj:37-38`). Rebuilding is therefore not a
            legacy nicety — it is the only way `spans-of` survives a round trip"}

   :ekdosis-children
   {:class :derived
    :rebuilt-by `c/normalize-cosmos
    :why   "the DERIVED inverse of each child's authored `:edition-of`, rebuilt
            by `normalize-cosmos` (which every disk backend already calls after
            restore) — present exactly when some piece has a parent"}))

(defn class-of
  "The obligation class of side map `k`: :persisted, :derived, or nil when the
  declaration does not know it (see `undeclared`)."
  [k]
  (get-in side-maps [k :class]))

(defn persisted-keys
  "The side maps a durable backend MUST save and restore."
  []
  (into #{} (keep (fn [[k {:keys [class]}]] (when (= :persisted class) k)) side-maps)))

(defn derived-keys
  "The side maps a backend must NOT persist and must rebuild from `:hyle`."
  []
  (into #{} (keep (fn [[k {:keys [class]}]] (when (= :derived class) k)) side-maps)))

(defn undeclared
  "The keys of `cosmos` that are neither `:hyle` nor declared in `side-maps` —
  i.e. side maps a backend would drop without anyone having decided that. Empty
  for every shape the core produces today; a NON-empty answer means a side map
  was added to the core and the declaration (and the backends) must be updated."
  [cosmos]
  (into #{} (remove #(or (= :hyle %) (contains? side-maps %))) (keys cosmos)))

(defn lost-side-maps
  "The `:persisted` side maps whose value differs between `before` and `after` —
  the round-trip guard's core, shared by every backend's test. A key present
  before and absent after counts; so does a changed value."
  [before after]
  (into #{}
        (filter (fn [k] (not= (get before k) (get after k))))
        (persisted-keys)))

;; --- rebuilding the derived ones ---------------------------------------------

(defn derive-spans
  "The `:spans` index of `hyle`, exactly as `cosmos/admit` maintains it: a
  `:kind :span` piece with a string `:source` is indexed under that source."
  [hyle]
  (reduce-kv (fn [acc topos piece]
               (if (and (= :span (:kind piece)) (string? (:source piece)))
                 (update acc (:source piece) (fnil conj #{}) topos)
                 acc))
             {}
             hyle))

(defn rebuild-derived
  "Rebuilds the `:derived` side maps THIS namespace owns from `:hyle`
  (today: `:spans`). `:ekdosis-children` is owned by `cosmos/normalize-cosmos`,
  which every disk backend already calls; calling this after `normalize-cosmos`
  is the complete story for both.

  Always writes the key — `normalize-cosmos` guarantees `:spans` is present, and
  a restore that dropped an empty one would make the round trip unequal to the
  value it was saved from."
  [kosmos]
  (assoc kosmos :spans (derive-spans (:hyle kosmos))))
