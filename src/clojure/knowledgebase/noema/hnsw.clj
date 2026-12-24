(ns knowledgebase.noema.hnsw
  "Hierarchical Navigable Small World (Malkov & Yashunin 2016) over noema's
   {topos -> vector} cache - roadmap v2 R1.

   Contracts: PURE DATA (EDN round-trip preserves search — the graph value
   NEVER contains primitive arrays; R1b's double[] kernel lives in a
   per-computation memo instead); DETERMINISTIC levels from each topos hash;
   EXACT scores - candidate discovery is approximate, reported :score is
   recomputed true cosine; APPEND-ONLY membership; GRACEFUL smallness.
   Persisted in the noema sidecar envelope next to its vectors.

   R1b: the distance kernel runs on primitive double arrays via a volatile
   memo ({topos -> ^doubles}) created once per build/add/knn computation —
   one conversion per node, then unboxed O(d) math. Same IEEE op sequence
   as the boxed original, so scores are bit-identical.

   Options: build/add {:keys [m ef-construction]} caps links per node on
   upper layers (default 12; layer 0 allows m*2); knn {:keys [k ef
   threshold]}, beam ef defaults to max(64 k), threshold filters first.")

(require '[clojure.set :as set])

(def ^:private default-m 12)

(def ^:private default-efc 96)

(defn member-count "Number of indexed nodes." [g] (count (:vectors g)))

(defn dim "Vector dimension recorded at first insertion." [g] (:dim g))

(defn members "The indexed topoi as a set." [g] (set (keys (:vectors g))))

(defn- dot
  "O(d) dot product over primitive double arrays (R1b kernel: the boxed
   reduce/map version was the ~29 ms/node hotspot). Same IEEE op sequence
   as the old left fold, so scores are bit-identical."
  ^double [^doubles a ^doubles b]
  (let [n (alength a)]
    (loop [i 0 acc 0.0]
      (if (< i n)
        (recur (inc i) (+ acc (* (aget a i) (aget b i))))
        acc))))

(defn- vec-norm
  ^double [v]
  (Math/sqrt (dot (double-array v) (double-array v))))

(defn- node-arr
  "The primitive array of a STORED node, converted once per computation and
   memoized in `arrs` (a volatile {topos -> ^doubles}). The graph itself
   stays pure EDN — arrays never enter the persisted value."
  [g arrs t]
  (or (get @arrs t)
      (let [a (double-array (get-in g [:vectors t]))]
        (vswap! arrs assoc t a)
        a)))

(defn- dist*
  "Cosine DISTANCE 1-sim — O(d) unboxed. Node array resolved by the caller
   via node-arr (keeps the fn within Clojure's 4-arg primitive limit)."
  ^double [^doubles q-arr ^doubles v-arr q-norm v-norm]
  (- 1.0 (/ (dot q-arr v-arr) (* q-norm v-norm))))

(defn- empty-graph [m efc]
  {:m m :efc efc :dim nil :entry nil :max-level -1
   :levels {} :vectors {} :norms {} :adj {}})
(defn- assign-level
  "Deterministic geometric level draw derived from the topos identity."
  ^long [t m]
  (let [h (Math/abs (hash t))]
    (long (/ (- (Math/log (/ (+ h 0.5) 2147483647.5)))
             (Math/log (double m))))))

(defn- search-layer
  "Beam search on ONE layer from entry points `eps`. `q-arr` is a primitive
   array. Returns up to `ef` [{:topos t :d d}] ascending by distance."
  [g arrs q-arr q-norm eps ef layer]
  (letfn [(initial [e]
            [(dist* q-arr (node-arr g arrs e) q-norm (get-in g [:norms e])) e])]
    (loop [visited (set eps)
           cand    (vec (sort-by first (map initial eps)))
           beam    (vec (take ef (sort-by first (map initial eps))))]
      (if-some [[d-c closest] (first cand)]
        (cond
          (and (>= (count beam) ef)
               (> d-c (first (last beam))))
          beam

          :else
          (let [fresh (remove visited (get-in g [:adj layer closest] #{}))]
            (if (empty? fresh)
              (recur visited (rest cand) beam)
              (let [[vi ca be]
                    (reduce
                     (fn [[vi ca be] n]
                       (let [dn (dist* q-arr (node-arr g arrs n) q-norm (get-in g [:norms n]))]
                         [(conj vi n)
                          (conj (sort-by first ca) [dn n])
                          (cond
                            (< (count be) ef)
                            (conj (sort-by first be) [dn n])

                            (< dn (first (last be)))
                            (conj (sort-by first (butlast be)) [dn n])

                            :else be)]))
                     [visited cand beam]
                     fresh)]
                (recur vi (rest ca) be)))))
        beam))))

(defn- greedy-step
  "Ef=1 beam over a layer; falls back to the entry itself."
  [g arrs q-arr q-norm ep layer]
  (or (:topos (first (search-layer g arrs q-arr q-norm [ep] 1 layer)))
      ep))

(defn- pair-dist
  "Cosine distance between two STORED nodes via memoized arrays + norms."
  ^double [g arrs t1 t2]
  (- 1.0 (/ (dot (node-arr g arrs t1) (node-arr g arrs t2))
            (* (get-in g [:norms t1]) (get-in g [:norms t2])))))

(defn- select-diverse
  "HNSW Algorithm 4: keep candidates nearest to `base` unless an
  already-SELECTED node is closer to them than the base is; top up any
  shortfall with pruned-closest (keepPrunedConnections) so bounded M never
  strands a node with zero edges."
  [g arrs base cand-topos cap]
  (let [ranked (sort-by first
                        (map (fn [t] [(pair-dist g arrs base t) t]) cand-topos))]
    (loop [[[d t] & more] ranked, chosen [], pruned []]
      (cond
        (nil? t)
        (set (concat chosen (take (- cap (count chosen)) pruned)))

        (< (count chosen) cap)
        (if (some (fn [sel] (< (pair-dist g arrs t sel) d)) chosen)
          (recur more chosen (conj pruned t))
          (recur more (conj chosen t) pruned))

        :else
        (recur more chosen pruned)))))

(defn- add-edge [g layer a b]
  (assoc-in g [:adj layer a] (conj (get-in g [:adj layer a] #{}) b)))

(defn- cap-for [m layer]
  (if (zero? layer) (* 2 m) m))

(defn- link-bidir
  "BIDIRECTIONAL insert: src->dst directly, dst->src then diverse-pruned ONLY
  when overflowing `cap` - hnswlib semantics."
  [g arrs layer src dst cap]
  (let [g1  (add-edge g layer src dst)
        lst (conj (get-in g1 [:adj layer dst] #{}) src)
        g2  (assoc-in g1 [:adj layer dst] lst)]
    (if (> (count lst) cap)
      (assoc-in g2 [:adj layer dst]
                (select-diverse g2 arrs dst lst cap))
      g2)))

(defn- insert-one
  "Insert one node. Pure: returns the extended graph. The graph carries NO
   arrays — distances resolve through the per-computation memo."
  [g arrs t v]
  (let [{:keys [m efc max-level entry]} g
        lvl  (assign-level t m)
        norm (vec-norm v)
        g*   (-> g
                 (assoc-in [:vectors t] v)
                 (assoc-in [:norms t] norm)
                 (assoc-in [:levels t] lvl))]
    (if (nil? entry)
      (-> g*
          (assoc :entry t)
          (assoc :max-level lvl))
      (let [q-norm norm
            ep-high
            (loop [lc max-level, ep entry]
              (if (> lc lvl)
                (recur (dec lc) (greedy-step g* arrs (node-arr g* arrs t) q-norm ep lc))
                ep))
            [g2 _ne]
            (loop [lc (min lvl max-level), gg g*, ep ep-high]
              (if (< lc 0)
                [gg (:entry gg)]
                (let [beam    (search-layer gg arrs (node-arr gg arrs t) q-norm [ep] efc lc)
                      cap     (cap-for m lc)
                      sel     (select-diverse gg arrs t (mapv second beam) cap)
                      gg'     (reduce (fn [acc s]
                                        (link-bidir acc arrs lc t s cap))
                                      gg sel)
                      next-ep (or (second (first beam)) ep)]
                  (recur (dec lc) gg' next-ep))))]
        (if (> lvl max-level)
          (assoc g2 :entry t :max-level lvl)
          g2)))))

(defn- check-dims!
  "Entries must agree among themselves and with any existing graph dim."
  [existing-dim entries]
  (let [dims   (map #(count (val %)) entries)
        widths (distinct dims)]
    (when (< 1 (count widths))
      (throw (ex-info "inconsistent vector dimensions" {:dimensions widths})))
    (when (and existing-dim
               (some #(and % (not= existing-dim %)) widths))
      (throw (ex-info "vector dimension disagrees with existing index"
                      {:expected existing-dim :got widths})))
    entries))

(defn- reachable-from
  "Layer-0 out-edge BFS closure of `start`."
  [g start]
  (loop [seen #{start} frontier [start]]
    (if-some [x (first frontier)]
      (let [nb (remove seen (get-in g [:adj 0 x] #{}))]
        (recur (into seen nb) (into (rest frontier) nb)))
      seen)))

(defn- repair-reachability
  "Deterministic final pass: graft any node stranded outside the entry's
  layer-0 component to its nearest reachable node, both directions. Bounded
  M can strand rare points on pathological geometry; search correctness
  prefers full reachability over strict degree ceilings here."
  [g]
  (if (nil? (:entry g))
    g
    (loop [g g]
      (let [lost (sort (set/difference (members g)
                                       (reachable-from g (:entry g))))]
        (if (empty? lost)
          g
          (let [seen (reachable-from g (:entry g))
                arrs (volatile! {})
                g2   (reduce (fn [acc t]
                               (let [partner (apply min-key #(pair-dist acc arrs t %)
                                                    seen)]
                                 (-> acc
                                     (add-edge 0 t partner)
                                     (add-edge 0 partner t))))
                             g lost)]
            (recur g2)))))))

(defn build
  "Builds a fresh ANN graph over {topos -> vector}. Insertion happens in
  sorted-key order for reproducibility; ends with the reachability repair
  pass. One array memo for the whole computation (R1b)."
  ([entries] (build entries {}))
  ([entries {:keys [m ef-construction]}]
   (let [m    (or m default-m)
         efc  (or ef-construction default-efc)
         arrs (volatile! {})]
     (check-dims! nil entries)
     (repair-reachability
      (reduce (fn [g t] (insert-one g arrs t (get entries t)))
              (if (seq entries)
                (assoc (empty-graph m efc)
                       :dim (count (val (first entries))))
                (empty-graph m efc))
              (sort (keys entries)))))))

(defn add
  "Incremental insert. Existing topoi with IDENTICAL vector values are
  no-ops; redefinitions throw ex-info - rebuild instead. An EMPTY graph
  adopts the first entry's dimension. Returns a NEW graph value.

  COST (F19): insertion IS the primitive `build` is made of (see `build`:
  a reduce over `insert-one`), so adding N members costs about a build over
  N - 'incremental' describes the graph's MEMBERSHIP, not a cheap append. A
  caller applying a large delta (thousands of members after a boot or after a
  write plus a fill) must expect the minutes a build takes; that is why the
  sync is reported to the reader rather than left to look like a slow query."
  ([g entries] (add g entries {}))
  ([g entries _opts]
   (check-dims! (:dim g) entries)
   (let [g       (if (and (nil? (:dim g)) (seq entries))
                   (assoc g :dim (count (val (first entries))))
                   g)
         changed (some (fn [[t v]]
                         (when-some [old (get (:vectors g) t)]
                           (when-not (= old v)
                             t)))
                       entries)]
     (when changed
       (throw (ex-info "redefinition of indexed topos"
                       {:topos changed
                        :hint  "ANN membership is append-only; rebuild"})))
     (let [arrs (volatile! {})]
       (reduce (fn [acc t]
                 (if (contains? (:vectors acc) t)
                   acc
                   (insert-one acc arrs t (get entries t))))
               g
               (sort (keys entries)))))))

(defn- top-layer-descent
  "Greedy walk from the entry point down TO (not including) layer 0 refinement."
  [g arrs q-arr q-norm stop-layer]
  (loop [lc (:max-level g) ep (:entry g)]
    (if (> lc stop-layer)
      (recur (dec lc) (greedy-step g arrs q-arr q-norm ep lc))
      ep)))

(defn- exact-results
  "Rescores beam candidates exactly like noema ranks: (/ dot |q||v|).
   Uses the raw stored vectors + the boxed kernel — rescoring touches only
   k candidates, and bit-identical scores are the auditability contract."
  [g q q-norm beam k threshold]
  (->> beam
       (mapv (fn [[_ t]]
               (let [v (get-in g [:vectors t])]
                 {:topos t
                  :score (/ (dot (double-array q) (double-array v))
                            (* q-norm (get-in g [:norms t])))})))
       (filter (fn [{s :score}]
                 (or (nil? threshold) (>= s threshold))))
       (sort-by (juxt (comp - :score) :topos))
       (take k)
       vec))

(defn knn
  "Approximate k nearest neighbors of raw numeric seq `q` by cosine.
  Candidate discovery rides the layered graph (primitive-array kernel with
  a per-call memo); scores are recomputed EXACTLY from stored vectors, so
  results remain auditable against brute force."
  ([g q] (knn g q {}))
  ([g q {:keys [k ef threshold] :or {k 10}}]
   (let [ef' (long (or ef (max 64 k)))]
     (when-some [d (:dim g)]
       (when-not (= d (count q))
         (throw (ex-info "query vector dimension mismatch"
                         {:expected d :got (count q)}))))
     (cond
       (or (nil? (:entry g)) (zero? (member-count g)))
       []

       (zero? (vec-norm q))
       (->> (sort (members g))
            (take k)
            (mapv (fn [t] {:topos t :score 0.0})))

       :else
       (let [arrs   (volatile! {})
             q-arr  (double-array q)
             q-norm (vec-norm q)
             ep     (top-layer-descent g arrs q-arr q-norm 1)
             beam   (search-layer g arrs q-arr q-norm [ep] ef' 0)]
         (exact-results g q q-norm beam k threshold))))))
