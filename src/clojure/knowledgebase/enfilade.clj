(ns knowledgebase.enfilade
  "The enfilade — EnfTheory-D10 structures, pure and immutable.

   A tree over the digest-ordered piece stream. Nodes carry WIDs (width
   summaries summed upward) and DSPs (displacements imposed downward);
   both are associative and reversible, so rebalancing is reader-invisible.
   E1 tracks LENGTHS only — content bytes live in content-addressed blocks
   (E2). Structural mutation is piece-granular; byte precision is a read
   projection (read-span), never an identity operation.

   Sharing: trees con structurally — appending shares the old spine via
   persistent identity (identical?), so editions physically reuse subtrees.
   Subtrees are never reserialized during mutation."
  (:require [clojure.string :as str]))

(def ^:private max-fanout 32)

(def ^:private hex64?
  #(and (string? %) (= 64 (count %)) (re-matches #"[0-9a-f]{64}" %)))

;; ---------- representation ----------
;; leaf {:kind :leaf :dsp int :len int>0 :digest 64hex}
;; node {:kind :node :dsp int :wid int>0 :kids [subtree+]}
;; contiguity: kid_i.dsp == sum of widths of kids_0..i-1  (kid dsp relative
;; to the node's own start; root dsp always 0).

(defn empty-tree [] {:kind :enfilade :root nil})

(defn- leaf? [n] (= :leaf (:kind n)))
(defn- node? [n] (= :node (:kind n)))
(defn- kid-width [k] (if (leaf? k) (:len k) (:wid k)))
(defn- mk-leaf [digest len] {:kind :leaf :dsp 0 :len len :digest digest})

(defn- renode
  "Rebuild a node from kids, recomputing dsp/wid from widths. Every mutation
   funnels through here, so the contiguity invariant cannot drift."
  [kids]
  (loop [acc 0 [k & more] (seq kids) out []]
    (if k
      (recur (+ acc (kid-width k)) more (conj out (assoc k :dsp acc)))
      {:kind :node :dsp 0 :wid acc :kids (vec out)})))

(defn- split-kids
  "Overflow split of a >max-fanout kids vector: two sibling groups."
  [kids]
  (let [cut (int (Math/ceil (/ (count kids) 2)))]
    [(subvec kids 0 cut) (subvec kids cut)]))

(defn- insert-entry
  "Insert one entry (leaf or overflow node) into node's kids at idx; returns
   {:node n :overflow b-or-nil} — overflow appears when fanout is exceeded."
  [node idx entry]
  (let [kids (vec (:kids node))
        kids' (into (conj (subvec kids 0 idx) entry)
                    (subvec kids idx))]
    (if (<= (count kids') max-fanout)
      {:node (renode kids') :overflow nil}
      (let [[a b] (split-kids kids')]
        {:node (renode a) :overflow (renode b)}))))

(defn- append-rec
  "Descend the rightmost path; returns {:node n :overflow b-or-nil}. An
   overflow sibling b is hoisted as a NODE into the parent (never flattened,
   or the tree degrades into an unbalanced ladder)."
  [node digest len]
  (let [kids (:kids node)
        last-k (peek kids)]
    (if (leaf? last-k)
      (insert-entry node (count kids) (mk-leaf digest len))
      (let [{:keys [node overflow]} (append-rec last-k digest len)
            kids' (if overflow
                    (conj (pop kids) node overflow)
                    (conj (pop kids) node))]
        (if (<= (count kids') max-fanout)
          {:node (renode kids') :overflow nil}
          (let [[a b] (split-kids kids')]
            {:node (renode a) :overflow (renode b)}))))))

(defn append
  "One piece to the right edge of the stream. Structural cost is O(log n)
   along the rightmost path; every other subtree conns through unchanged."
  [t digest len]
  {:pre [(hex64? digest) (pos? len)]}
  (if (nil? (:root t))
    (assoc t :root (mk-leaf digest len))
    (let [r (:root t)]
      (if (leaf? r)
        (assoc t :root (renode [r (mk-leaf digest len)]))
        (let [{:keys [node overflow]} (append-rec r digest len)]
          (if overflow
            (assoc t :root (renode [node overflow]))
            (assoc t :root node)))))))

(defn build
  "Bulk constructor from {:digest :length} rows (canonical order preserved)."
  [rows]
  (reduce (fn [t {:keys [digest length]}] (append t digest length))
          (empty-tree) rows))

;; ---------- queries ----------

(defn total-length [t]
  (let [r (:root t)]
    (cond (nil? r) 0
          (leaf? r) (:len r)
          :else (:wid r))))

(defn- count-leaves [n]
  (cond (nil? n) 0
        (leaf? n) 1
        :else (reduce + 0 (map count-leaves (:kids n)))))

(defn count-pieces [t] (count-leaves (:root t)))

(defn height
  "Number of node levels (a lone leaf is height 0; empty 0)."
  [t]
  (loop [n (:root t) h 0]
    (cond (nil? n) h
          (leaf? n) h
          :else (recur (first (:kids n)) (inc h)))))

(defn- out-of-stream [off total]
  (throw (ex-info "enfilade: out of stream"
                  {:cause :out-of-stream :off off :total total})))
(defn leaf-at
  "Owner leaf of byte `off`: {:digest d :offset n} with n relative to the
   leaf's own start. Byte-precise projection; throws :out-of-stream past the
   end (and at total-length, since the stream is half-open)."
  [t off]
  (let [total (total-length t)]
    (when (or (neg? off) (>= off total)) (out-of-stream off total))
    (loop [n (:root t) base 0]
      (if (leaf? n)
        {:digest (:digest n) :offset (- off base)}
        (let [kids (:kids n)
              [idx base'] (loop [i 0 acc base]
                            (let [w (kid-width (nth kids i))]
                              (if (< off (+ acc w))
                                [i acc]
                                (recur (inc i) (+ acc w)))))]
          (recur (nth kids idx) base'))))))

(defn spans
  "Every leaf in canonical order: ({:digest d :start abs :len n} ...)."
  [t]
  (letfn [(walk [n base acc]
            (cond
              (nil? n) acc
              (leaf? n) (conj acc {:digest (:digest n) :start base :len (:len n)})
              :else (reduce (fn [acc k]
                              (walk k (+ base (:dsp k)) acc))
                            acc (:kids n))))]
    (walk (:root t) 0 [])))

(defn read-span
  "Byte projection of `span` onto leaves, canonical order: slices appear
   only for touched pieces, each with :start relative to its own payload."
  [t {:keys [off len] :or {off 0 len nil}}]
  (let [total (total-length t)
        len   (or len (- total off))]
    (when (or (neg? off) (neg? len) (> (+ off len) total))
      (out-of-stream off total))
  (letfn [(walk [n base acc]
            (cond
              (leaf? n)
              (let [kend  (+ base (:len n))
                    s     (max off base)
                    e     (min kend (+ off len))]
                (if (< s e)
                  (conj acc {:digest (:digest n)
                             :start  (- s base)
                             :len    (- e s)})
                  acc))
              :else
              (loop [kids (seq (:kids n)) b base acc acc]
                (if-not kids
                  acc
                  (let [k  (first kids)
                        kb b
                        ke (+ b (kid-width k))]
                    (cond
                      (<= (+ off len) kb) acc
                      (>= off ke)         (recur (next kids) ke acc)
                      :else               (recur (next kids) ke
                                                 (walk k kb acc))))))))]
    (let [r (:root t)]
      (if (nil? r) [] (walk r 0 []))))))

;; ---------- structural mutation ----------

(defn insert
  "A new piece at byte boundary `off` (must equal a piece boundary).
   Boundary-presence is validated against the leaf enumeration; the splice
   itself rebuilds from surviving rows (v1 simplicity — sharing across
   inserts is future work, append remains the O(log n) structural path)."
  [t off digest len]
  {:pre [(hex64? digest) (pos? len)]}
  (let [total (total-length t)]
    (when (or (neg? off) (> off total)) (out-of-stream off total))
    (if (or (nil? (:root t)) (= off total))
      (append t digest len)
      (let [rows (spans t)]
        (when-not (some #(= off (:start %)) rows)
          (throw (ex-info "enfilade: insert offset is not a piece boundary"
                          {:cause :mid-piece :off off})))
        (build (mapcat (fn [s]
                         (if (= (:start s) off)
                           [{:digest digest :length len}
                            {:digest (:digest s) :length (:len s)}]
                           [{:digest (:digest s) :length (:len s)}]))
                       rows))))))

(defn delete-span
  "Structural deletion at PIECE granularity: every leaf intersecting the
   byte span is removed (partial overlaps select whole pieces). Rebuilds
   from the surviving leaves; no-op when nothing intersects."
  [t {:keys [off len]}]
  (let [total (total-length t)
        lo    (max 0 off)
        hi    (+ off len)
        keep  (remove #(and (< (:start %) hi) (< lo (+ (:start %) (:len %))))
                      (spans t))]
    (if (= (count keep) (count (spans t)))
      t
      (build (for [s keep] {:digest (:digest s) :length (:len s)})))))

(defn rotate
  "Model T REARRANGING (not rebalancing): reorders the stream by rotating
   the root's children - the curator's new opinion about order, expressed
   structurally. See rebalance for the meaning-preserving counterpart."
  [t k]
  (let [r (:root t)]
    (if (and (node? r) (>= (count (:kids r)) 2))
      (let [n     (count (:kids r))
            kids  (:kids r)
            kids' (mapv #(nth kids (mod (+ % k) n)) (range n))]
        (assoc t :root (renode kids')))
      (throw (ex-info "enfilade: nothing to rotate"
                      {:cause :unsupported-rotate})))))

(defn rebalance
  "Meaning-preserving restructure (D10): same order, fresh balanced spine.
   Rebuilds from the leaf enumeration; readers observe nothing but height."
  [t]
  (build (for [s (spans t)] {:digest (:digest s) :length (:len s)})))

(defn verify
  "Exhaustive invariant check: hex digests, positive lengths, fanout bound,
   contiguity (kid dsp == sum of prior kid widths), wid == summed widths,
   root dsp == 0."
  [t]
  (let [viol (atom [])
        r    (:root t)]
    (letfn [(walk [n expected-dsp]
              (cond
                (leaf? n)
                (do (when-not (hex64? (:digest n))
                      (swap! viol conj {:leaf-digest (:digest n)}))
                    (when-not (pos? (:len n))
                      (swap! viol conj {:leaf-len (:len n)}))
                    (when-not (= expected-dsp (:dsp n))
                      (swap! viol conj {:dsp-mismatch {:expected expected-dsp
                                                       :got      (:dsp n)}})))
                :else
                (do (when-not (pos? (count (:kids n)))
                      (swap! viol conj {:empty-node true}))
                    (when (> (count (:kids n)) max-fanout)
                      (swap! viol conj {:fanout (count (:kids n))}))
                    (when-not (= (:wid n) (reduce + 0 (map kid-width (:kids n))))
                      (swap! viol conj {:wid-mismatch true}))
                    (loop [acc 0 [k & more] (seq (:kids n))]
                      (when k
                        (walk k acc)
                        (recur (+ acc (kid-width k)) more))))))]
      (when r (walk r 0))
      {:ok (empty? @viol) :violations @viol})))

(defn shared-subtree-count
  "How many spine subtrees t1 and t2 physically reuse (identical? walk).
   THE enfilade sharing metric for editions."
  [t1 t2]
  (letfn [(walk [x y]
            (cond
              (identical? x y) 1
              (and (node? x) (node? y))
              (reduce + 0 (map walk (:kids x) (:kids y)))
              :else 0))]
    (if (or (nil? (:root t1)) (nil? (:root t2)))
      0
      (walk (:root t1) (:root t2)))))
