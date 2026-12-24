(ns knowledgebase.enfilade-test
  "E1: the PURE enfilade tree - Xu88 structures without any I/O.
   WID/DSP invariants, byte-precise read projection, piece-granular
   structural mutation, and the sharing property that makes editions cheap.
   Content bytes do not exist here; leaves track lengths only."
  (:require [clojure.test :refer [deftest is testing]]
            [knowledgebase.enfilade :as en]))

(def ^:private dig
  (memoize (fn [s] (format "%064x" (hash s)))))

(def ^:private leaf
  (fn [tag len] {:digest (dig tag) :length len}))

(def ^:private L [10 25 7 40 3 18 1 64 9 27])   ; ten distinct piece lengths

(defn- base-tree
  "Ten pieces named p0..p9 with the L lengths above."
  []
  (reduce (fn [t i] (en/append t (dig (str "p" i)) (nth L i)))
          (en/empty-tree)
          (range (count L))))

(deftest empty-tree-carries-the-identity-invariants
  (let [t (en/empty-tree)]
    (is (zero? (en/total-length t)))
    (is (zero? (en/count-pieces t)))
    (is (zero? (en/height t)))
    (is (= {:ok true :violations []} (en/verify t)))))

(deftest append-preserves-invariants-and-keeps-totals-constant-time
  (let [t0 (en/empty-tree)]
    (loop [t t0
           bytes 0
           i 0]
      (if (= i 200)
        (do (is (= {:ok true :violations []} (en/verify t)) "invariants hold at scale")
            (is (= 200 (en/count-pieces t)))
            (is (= bytes (en/total-length t))))
        (let [len (inc (mod (* i 7) 500))
              t'  (en/append t (dig (str "scale" i)) len)]
          (is (= {:ok true :violations []} (en/verify t'))
              (str "invariant check after append " i))
          (recur t' (+ bytes len) (inc i)))))))

(deftest read-span-projects-bytes-without-lying-about-leaves
  ;; 10 pieces, lengths L. Span across the 25-byte and 40-byte pieces must
  ;; slice each precisely and NEVER touch the others.
  (let [t      (base-tree)
        names  (vec (for [i (range (count L))] (dig (str "p" i))))
        start  (+ (nth L 0) 5)                          ; 15: inside p1
        span   {:off start :len (+ 20 (nth L 2) 5)}     ; tail of p1, all p2, head of p3
        slices (en/read-span t span)]
    (testing "touched leaves appear in canonical order with exact offsets"
      (is (= 3 (count slices)))
      (is (= (nth names 1) (:digest (nth slices 0))))
      (is (= 5         (:start (nth slices 0))) "p1 starts at 10; 15-10=5")
      (is (= 20        (:len  (nth slices 0))))
      (is (= (nth names 2) (:digest (nth slices 1))))
      (is (= 0         (:start (nth slices 1))) "p2 fully inside")
      (is (= (nth L 2) (:len  (nth slices 1))))
      (is (= (nth names 3) (:digest (nth slices 2))))
      (is (= 5         (:len  (nth slices 2))))) "head of p3 only"
    (testing "a leaf-aligned span returns the whole leaf, offsets at zero"
      (let [whole (en/read-span t {:off (+ (nth L 0) (nth L 1) (nth L 2)) :len (nth L 3)})]
        (is (= 1 (count whole)))
        (is (zero? (:start (first whole))))
        (is (= (nth L 3) (:len (first whole))))))))

(deftest leaf-at-finds-owners-at-and-around-boundaries
  (let [t (base-tree)]
    (is (zero? (:offset (en/leaf-at t 0))) "first byte lives at offset 0 of p0")
    (is (= (dig "p0") (:digest (en/leaf-at t 9))))
    (is (= (dig "p1") (:digest (en/leaf-at t 10))) "boundary byte belongs to the NEXT leaf")
    (is (= 5 (:offset (en/leaf-at t 15))))
    (is (thrown? clojure.lang.ExceptionInfo (en/leaf-at t (en/total-length t)))
        "one past the end is out of stream, not a wrap-around")))

(deftest insert-lands-on-piece-boundaries-and-shifts-successors
  ;; structural granularity is the PIECE: inserts land between pieces and
  ;; push successors right; byte-precision belongs to read projection only.
  (let [t  (base-tree)
        t' (en/insert t (nth L 0) (dig "inserted") 42)]
    (is (= 11 (en/count-pieces t')))
    (is (= (+ (en/total-length t) 42) (en/total-length t')))
    (is (= (dig "inserted") (:digest (en/leaf-at t' (nth L 0)))))
    ;; the piece that used to start at L0 (p1) is pushed right by 42 bytes:
    (is (= (dig "p1")
           (:digest (en/leaf-at t' (+ (nth L 0) 42)))))
    (is (= {:ok true :violations []} (en/verify t')))))

(deftest delete-span-removes-whole-pieces-only
  ;; structural granularity is the PIECE: partial overlaps select the pieces
  ;; they intersect; byte-precision belongs to read projection, never to
  ;; identity. Deleting every piece returns the empty tree.
  (let [t    (base-tree)
        lo   (+ (nth L 0) (nth L 1) (nth L 2))          ; start of p3
        span {:off lo :len (nth L 3)}]                   ; exactly p3
    (let [t' (en/delete-span t span)]
      (is (= 9 (en/count-pieces t')))
      (is (= (- (en/total-length t) (nth L 3)) (en/total-length t')))
      (is (= {:ok true :violations []} (en/verify t')))))
  (let [whole {:off 0 :len (reduce + 0 L)}]
    (is (zero? (en/count-pieces (en/delete-span (base-tree) whole)))
        "deleting the entire stream empties it")))

(deftest trees-are-immutable-and-structural-sharing-is-real
  ;; THE enfilade property: appending conns a new spine and shares the old
  ;; subtree structure via persistent identity (identical?), while the old
  ;; tree remains untouched and a delete returns an invariant-equal world.
  (let [t1       (base-tree)
        pre-len  (en/total-length t1)
        pre-cnt  (en/count-pieces t1)
        d        (dig "p10")
        t2       (en/append t1 d 77)]
    (is (= pre-len (en/total-length t1)) "old tree bytes unchanged")
    (is (= pre-cnt (en/count-pieces t1)) "old tree piece count unchanged")
    (is (= (+ pre-len 77) (en/total-length t2)) "new tree carries the append")
    (is (pos? (en/shared-subtree-count t1 t2))
        "the new tree physically reuses old subtrees")
    (let [t3 (en/delete-span t2 {:off 0 :len (en/total-length t2)})]
      (is (zero? (en/count-pieces t3)))
      ;; deleting the appended leaf alone restores an invariant-equal world:
      (let [t4 (en/delete-span t2 {:off (en/total-length t1) :len 77})]
        (is (= (en/total-length t1) (en/total-length t4)))
        (is (= (en/count-pieces t1) (en/count-pieces t4)))
        (is (= (en/verify t1) (en/verify t4)))))))


(deftest bounded-fanout-keeps-height-logarithmic
  (let [t (reduce (fn [t i] (en/append t (dig (str "fan" i)) 1))
                  (en/empty-tree)
                  (range 10000))
        height (en/height t)]
    (is (= 10000 (en/count-pieces t)))
    (is (= {:ok true :violations []} (en/verify t)))
    (is (<= height 5) (str "32-way fanout must bound 10k pieces near log; got " height))))

(deftest build-from-rows-equals-sequential-appending
  (let [rows (for [i (range 30)] {:digest (dig (str "b" i)) :length (inc (mod i 11))})
        bulk (en/build rows)
        seq' (reduce (fn [t {:keys [digest length]}] (en/append t digest length))
                     (en/empty-tree) rows)]
    (is (= (en/total-length bulk) (en/total-length seq')))
    (is (= (en/count-pieces bulk) (en/count-pieces seq')))
    (is (= (en/verify bulk) (en/verify seq')))
    (is (= (en/read-span bulk {:off 0 :len (en/total-length bulk)})
           (en/read-span seq' {:off 0 :len (en/total-length seq')})))))

(deftest spans-enumeration-is-stable-and-complete
  (let [t    (base-tree)
        sp   (en/spans t)
        lens (mapv :len sp)]
    (is (= (count L) (count sp)))
    (is (= L lens) "leaf lengths appear in canonical digest order")
    (is (= (en/total-length t) (reduce + 0 lens)))))

(deftest rebalancing-preserves-meaning
  ;; EnfTheory-D10: WIDs sum upward and DSPs impose downward, associatively
  ;; and reversibly - so re-grouping the spine changes NOTHING a reader can
  ;; observe. (Rearranging order is a different op: rotate.)
  (let [t  (base-tree)
        t' (en/rebalance t)]
    (is (= (en/total-length t') (en/total-length t)))
    (is (= (en/count-pieces t') (en/count-pieces t)))
    (is (= (en/spans t') (en/spans t)) "same stream, different spine")
    (is (= {:ok true :violations []} (en/verify t')))))
