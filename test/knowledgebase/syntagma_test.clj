(ns knowledgebase.syntagma-test
  "Σύνταγμα: arrangements — stable document addresses, immutable edits,
  methexis-transparent rendering."
  (:require [clojure.test :refer [deftest is testing]]
            [knowledgebase.topos :as topos]
            [knowledgebase.cosmos :as c]
            [knowledgebase.syntagma :as s]))

(def topos #(topos/of %))

(def ^:private t1 (topos "capitolo-primo"))
(def ^:private t2 (topos "capitolo-secondo"))
(def ^:private t3 (topos "epilogo"))

(def ^:private k0
  (-> c/empty-cosmos
      (c/admit t1 {:kind :payload :payload "primo" :demiourgos {:name "gabibbo"}})
      (c/admit t2 {:kind :payload :payload "secondo" :demiourgos {:name "gabibbo"}})
      (c/admit t3 {:kind :payload :payload "epilogo" :demiourgos {:name "ceccherini"}})))

(deftest compose-addresses-stably-by-title-and-maker
  (let [k (s/compose k0 "libro del gabibbo" "gabibbo" [t1 t2])]
    (is (= (s/syntagma-topos "libro del gabibbo" "gabibbo")
           (s/syntagma-topos "libro del gabibbo" "gabibbo")))
    ;; same title, different demiourgos -> different place
    (is (not= (s/syntagma-topos "libro del gabibbo" "gabibbo")
              (s/syntagma-topos "libro del gabibbo" "ceccherini")))))

(deftest syntagma-topos-reads-a-normalized-maker-map
  ;; demiourgia normalizes makers to {:name s} before addressing; the stable
  ;; address must be the same digest either way
  (is (= (s/syntagma-topos "libro" "gabibbo")
         (s/syntagma-topos "libro" {:name "gabibbo"})))
  (is (= (s/syntagma-topos "libro" "")
         (s/syntagma-topos "libro" nil))))

(deftest arrangement-topos-addresses-one-arrangement-of-a-document
  (let [d (s/syntagma-topos "libro" "gabibbo")]
    (is (= (s/arrangement-topos d [t1 t2]) (s/arrangement-topos d [t1 t2])))
    ;; order and membership are the arrangement: different sequence, different place
    (is (not= (s/arrangement-topos d [t1 t2]) (s/arrangement-topos d [t2 t1])))
    (is (not= (s/arrangement-topos d [t1]) (s/arrangement-topos d [t1 t2])))
    ;; ...and it is never the document's own stable address
    (is (not= d (s/arrangement-topos d [t1 t2])))))

(deftest canonical-refs-canonicalizes-and-refuses-malformed-ones
  (let [g (str "kosmos:" (apply str (repeat 64 "a")) ":" t1)]
    (is (= [t1 g] (s/canonical-refs [t1 g])))
    (is (= [] (s/canonical-refs [])))
    (is (thrown? clojure.lang.ExceptionInfo (s/canonical-refs ["non-un-topos"])))
    (is (= "non-un-topos"
           (try (s/canonical-refs ["non-un-topos"])
                (catch clojure.lang.ExceptionInfo e (:ref (ex-data e))))))))

(deftest locate-arrangement-finds-the-document-its-arrangement-or-nothing
  (let [d  (s/syntagma-topos "libro" "gabibbo")
        k1 (s/compose k0 "libro" "gabibbo" [t1 t2])]
    ;; a document's own sequence IS an arrangement — the stable address locates it
    (is (= d (s/locate-arrangement k1 d [t1 t2])))
    ;; an arrangement living at its own address is located there
    (let [a  (s/arrangement-topos d [t1])
          k2 (c/fork k1 d a {:kind :syntagma :title "libro" :sequence [t1]
                             :arrangement a :demiourgos {:name "gabibbo"}})]
      (is (= a (s/locate-arrangement k2 d [t1])))
      (is (= d (s/locate-arrangement k2 d [t1 t2]))))
    ;; not composed yet
    (is (nil? (s/locate-arrangement k0 d [t1 t2])))
    ;; composed, but not this sequence
    (is (nil? (s/locate-arrangement k1 d [t2])))))

(deftest locate-arrangement-tolerates-malformed-legacy-sequences
  ;; legacy stored data must never throw out of a read: a malformed stored
  ;; sequence simply is not the arrangement we are looking for
  (let [d (s/syntagma-topos "guasto" "gabibbo")
        k (c/admit k0 d {:kind :syntagma :title "guasto"
                         :sequence ["non-un-topos"] :demiourgos {:name "gabibbo"}})]
    (is (nil? (s/locate-arrangement k d [t1])))
    (is (nil? (s/locate-arrangement k d [])))))

(deftest edits-yield-new-cosmoi-while-elders-survive
  ;; an edit no longer writes at the topos it was applied to: it mints an
  ;; edition whose ADDRESS derives from the document's origin, so every elder
  ;; cosmos value (and the origin itself) survives untouched
  (let [stable  (s/syntagma-topos "libro" "gabibbo")
        k1      (s/compose k0 "libro" "gabibbo" [t1])
        [k2 a2] (s/append-to k1 stable t2)
        [k3 a3] (s/insert-at k2 a2 1 t3)]
    ;; newest arrangement sees all three chapters in order
    (is (= [t1 t3 t2] (s/sequence-of k3 a3)))
    ;; ...and its address derives from the topos it was edited FROM
    (is (= (s/arrangement-topos a2 [t1 t3 t2]) a3))
    (is (= (s/arrangement-topos stable [t1 t2]) a2))
    ;; ...while every elder universe is untouched (total modifiability without destruction)
    (is (= [t1] (s/sequence-of k1 stable)))
    (is (= [t1 t2] (s/sequence-of k2 a2)))
    (is (= [t1] (s/sequence-of k3 stable)) "the origin still holds its own arrangement")
    (let [[k4 a4] (s/remove-at k3 a3 0)]
      (is (= [t3 t2] (s/sequence-of k4 a4))))))

(deftest arrangement-digest-changes-on-edit-and-is-stable-for-an-identical-sequence
  (let [stable  (s/syntagma-topos "digest" "gabibbo")
        k1      (s/compose k0 "digest" "gabibbo" [t1])
        a1      (s/arrangement-of k1 stable)
        [k2 a2] (s/append-to k1 stable t2)
        [k3 a3] (s/append-to k2 a2 t3)]
    ;; the first arrangement is the document's own address computation
    (is (= (s/arrangement-topos stable [t1]) a1))
    ;; every edit changes the digest...
    (is (not= a1 a2))
    (is (not= a2 a3))
    (is (= (s/arrangement-topos a2 [t1 t2 t3]) a3))
    ;; ...and the same sequence from the SAME PARENT always digests the same, so a
    ;; repeat of the same edit finds the arrangement that holds it (nothing written)
    (let [[k4 again] (s/append-to k3 a2 t3)]
      (is (= a3 again))
      (is (identical? k3 k4) "a repeat edit writes nothing"))
    ;; a no-op edit (a ref replaced by itself) finds the arrangement it started in
    (let [[k5 same] (s/replace-at k3 a2 0 t1)]
      (is (= a2 same))
      (is (identical? k3 k5) "…and writes nothing"))
    ;; from a DIFFERENT parent the same sequence is a different arrangement: the
    ;; address says how it came to be, so [t1] edited from a2 is NOT the origin
    (let [[k6 back] (s/remove-at k3 a2 1)]
      (is (= (s/arrangement-topos a2 [t1]) back))
      (is (not= a1 back) "not the origin: its parent is a2")
      (is (not (identical? k3 k6)) "a write happened")))
  (testing "the root is NOT in the address: two chains with the same sequence differ"
    (let [stable-a (s/syntagma-topos "radice a" "gabibbo")
          stable-b (s/syntagma-topos "radice b" "gabibbo")
          ka       (s/compose k0 "radice a" "gabibbo" [t1])
          kb       (s/compose k0 "radice b" "gabibbo" [t1])]
      (is (not= stable-a stable-b))
      (is (not= (s/arrangement-of ka stable-a) (s/arrangement-of kb stable-b))
          "different roots, different addresses — as always")
      (is (not= (s/arrangement-topos stable-a [t1])
                (s/arrangement-topos stable-b [t1]))))))

(deftest append-to-mints-an-edition-and-leaves-the-origin-sequence-intact
  (let [stable  (s/syntagma-topos "appeso" "gabibbo")
        k1      (s/compose k0 "appeso" "gabibbo" [t1])
        [k2 a]  (s/append-to k1 stable t2)
        child   (c/hyle-at k2 a)]
    (is (= (s/arrangement-topos stable [t1 t2]) a))
    (is (not= stable a))
    ;; the origin keeps its own arrangement: nothing was overwritten
    (is (= [t1] (s/sequence-of k2 stable)))
    (is (= [t1 t2] (s/sequence-of k2 a)))
    ;; editing the origin yields an edition OF the origin
    (is (= stable (c/parent-of k2 a)))
    (is (contains? (c/alternatives-of k2 stable) a))
    ;; the edition is a syntagma carrying the edited piece's identity
    (is (= :syntagma (:kind child)))
    (is (= "appeso" (:title child)))
    (is (= {:name "gabibbo"} (:demiourgos child)))
    (is (= a (:arrangement child)))))

(deftest arrangement-of-computes-for-legacy-documents-without-the-field
  (let [stable (s/syntagma-topos "legacy" "gabibbo")
        k      (c/admit k0 stable {:kind :syntagma :title "legacy"
                                   :sequence [t1 t2] :demiourgos {:name "gabibbo"}})]
    ;; no :arrangement field — computed from the stored sequence, never backfilled
    (is (= (s/arrangement-topos stable [t1 t2]) (s/arrangement-of k stable)))
    (is (not (contains? (c/hyle-at k stable) :arrangement)))
    ;; a stored sequence that cannot be canonicalized reads as nil, never a throw
    (let [broken (c/admit k (topos "guasto") {:kind :syntagma :title "guasto"
                                              :sequence ["non-un-topos"]
                                              :demiourgos {:name "x"}})]
      (is (nil? (s/arrangement-of broken (topos "guasto")))))
    ;; no piece there at all
    (is (nil? (s/arrangement-of k (topos "assente"))))))

(deftest editing-an-edition-chains-and-addresses-from-its-parent
  (let [stable  (s/syntagma-topos "catena" "gabibbo")
        k1      (s/compose k0 "catena" "gabibbo" [t1])
        [k2 e1] (s/append-to k1 stable t2)
        [k3 e2] (s/append-to k2 e1 t3)]
    ;; the ADDRESS commits to the PARENT the edit was applied to (Git-style):
    ;; no walk to the root happens on any write path
    (is (= (s/arrangement-topos e1 [t1 t2 t3]) e2))
    ;; ...while the PARENT is the arrangement the edit was applied to
    (is (= stable (c/parent-of k3 e1)))
    (is (= e1 (c/parent-of k3 e2)))
    (is (contains? (c/alternatives-of k3 e1) e2))
    (is (not (contains? (c/alternatives-of k3 stable) e2))
        "the chain hangs from the edition, not from the origin")
    (is (= [t1 t2] (s/sequence-of k3 e1)) "the edited edition is untouched")))

(deftest editing-back-to-a-held-sequence-finds-it-when-the-parent-is-the-same
  ;; RULED 2026-10-16: the arrangement's identity commits to its PARENT, so
  ;; \"editing back to a held sequence finds it\" becomes \"…finds it when edited
  ;; from the SAME parent\". From a DIFFERENT parent the same sequence is a
  ;; different arrangement — Git-correct: the address says how it came to be.
  (let [stable  (s/syntagma-topos "ritorno" "gabibbo")
        k1      (s/compose k0 "ritorno" "gabibbo" [t1 t2])
        [k2 e1] (s/remove-at k1 stable 0)]
    (is (= [t2] (s/sequence-of k2 e1)))
    (testing "from the SAME parent with an unchanged sequence: found, nothing written"
      (let [[k3 same-parent] (s/replace-at k2 e1 0 t2)]
        (is (= e1 same-parent) "replacing a ref by itself finds the arrangement it is in")
        (is (identical? k2 k3) "…and writes nothing")))
    (testing "from a DIFFERENT parent: a NEW arrangement, both citable"
      (let [[k3 back] (s/insert-at k2 e1 0 t1)]
        (is (= (s/arrangement-topos e1 [t1 t2]) back))
        (is (not= stable back) "not the origin: the parent differs")
        (is (not (identical? k2 k3)) "a write happened")
        (is (= [t1 t2] (s/sequence-of k3 back)))
        (is (= [t1 t2] (s/sequence-of k3 stable)) "the origin still holds its own arrangement")
        (is (= #{e1} (c/alternatives-of k3 stable))
            "the origin's only child is still the first edition…")
        (is (= #{back} (c/alternatives-of k3 e1))
            "…and the return hangs from the parent it was edited from")))))

(deftest replace-at-follows-the-same-contract
  (let [stable  (s/syntagma-topos "sostituzione" "gabibbo")
        k1      (s/compose k0 "sostituzione" "gabibbo" [t1 t2])
        [k2 a]  (s/replace-at k1 stable 0 t3)]
    (is (= (s/arrangement-topos stable [t3 t2]) a))
    (is (= [t1 t2] (s/sequence-of k2 stable)) "origin untouched")
    (is (= [t3 t2] (s/sequence-of k2 a)))
    (is (= stable (c/parent-of k2 a)))
    ;; replacing a ref with itself is not an edit at all
    (let [[k3 same] (s/replace-at k2 a 0 t3)]
      (is (= a same))
      (is (identical? k2 k3)))
    ;; a replacement that lands on an arrangement the SAME PARENT already holds
    ;; reuses it (the parent here is `a`, whose own sequence is [t3 t2])
    (let [[k4 again] (s/replace-at k2 a 0 t3)]
      (is (= a again))
      (is (identical? k2 k4)))
    ;; …while the same sequence from a different parent is its own arrangement
    (let [[k5 back] (s/replace-at k2 a 0 t1)]
      (is (= (s/arrangement-topos a [t1 t2]) back))
      (is (not= stable back)))))

;; `lineage-root` is GONE with the root-relative scheme: the arrangement's address
;; commits to its PARENT now, so no write path has a root to find. The property the
;; test above it guarded — a legacy self-loop terminating instead of hanging — is
;; still covered where the walk still exists: `cosmos/lineage-*` reads
;; (`the-lineage-root-agrees-between-the-oracle-and-the-reads`, cosmos_test).

(deftest rendering-resolves-methexeis-through-origins
  (let [src (topos "paragrafo-originale")
        k1  (-> k0
                (c/admit src {:kind :payload :payload "testo condiviso"
                              :demiourgos {:name "gabibbo"}})
                (c/methexis src))
        k   (s/compose k1 "antologia" "ceccherini"
                       [t1 (c/methexis-topos src)])]
    (is (= ["primo" "testo condiviso"]
           (mapv (comp :payload :piece) (s/render-syntagma k (s/syntagma-topos "antologia" "ceccherini")))))))

(deftest global-refs-fail-loudly-in-rendering
  ;; F1: no resolver yet, so a global ref must throw, never render nil
  (let [g (str "kosmos:" (apply str (repeat 64 "a")) ":" (apply str (repeat 64 "b")))]
    (is (thrown? clojure.lang.ExceptionInfo (s/render-ref k0 g)))))

(deftest all-syntagmata-filters-the-universe
  (let [k (s/compose k0 "unico" "gabibbo" [t1])]
    (is (= 1 (count (s/all-syntagmata k))))
    (is (= 0 (count (s/all-syntagmata k0))))))

(deftest rendering-is-recursive-through-nested-syntagmata
  ;; audit round 5, L: A transcludes syntagma B, B holds C — rendering A must
  ;; expand transitively (Xanadu transparency at arbitrary depth)
  (let [pc   (topos "contenuto-profondo")
        kc   (c/admit k0 pc {:kind :payload :payload "contenuto profondo"
                             :demiourgos {:name "gabibbo"}})
        kb   (s/compose kc "interno" "gabibbo" [pc])
        bdoc (s/syntagma-topos "interno" "gabibbo")
        ;; create the participation of the INNER document first
        km   (c/methexis kb bdoc)
        ka   (s/compose km "esterno" "gabibbo"
                        [(c/methexis-topos bdoc)])
        adoc (s/syntagma-topos "esterno" "gabibbo")
        rendered (s/render-syntagma ka adoc)
        nested (:piece (first rendered))]
    ;; the transcluded syntagma expands instead of coming back raw
    (is (= :syntagma (:kind nested)))
    (is (= [["contenuto profondo"]]
           (mapv (fn [e] [(get-in e [:piece :payload])]) (:rendered nested))))))

(deftest self-transclusion-does-not-hang
  ;; cycle guard: a document participating in itself terminates. Under the
  ;; locate-or-mint contract the self-participating arrangement is an EDITION
  ;; (the origin keeps its own sequence), so render the edition.
  (let [k1 (s/compose k0 "autoriferito" "gabibbo" [t1])
        d  (s/syntagma-topos "autoriferito" "gabibbo")
        k2 (c/methexis k1 d)
        m  (c/methexis-topos d)
        k3 (s/compose k2 "autoriferito" "gabibbo" [t1 m] {:edition-of d})
        e  (s/arrangement-topos d [t1 m])]
    (is (not= d e))
    (is (= [t1 m] (s/sequence-of k3 e)))
    (let [rendered (s/render-syntagma k3 e)]
      ;; terminates; self-participation comes back raw (cycle guard), not hung
      (is (= ["primo"] (filter some? (mapv (comp :payload :piece) rendered))))
      (is (some #(= :syntagma (:kind %)) (mapv :piece rendered)))
      )))

(deftest a-bounded-render-says-so
  ;; When a member cannot be expanded because the walk already expanded that topos,
  ;; the row says so (`:cycle true`) instead of coming back bare: a reader must be
  ;; able to tell a BOUNDED render from an EMPTY one (the research seat read "payload
  ;; null" as unresolved — F9). The marker lands on the member that recursed.
  (let [doc (topos "ciclo-render")
        m   (c/methexis-topos doc)          ; a participation in the document itself
        k   (-> k0
                (c/admit doc {:kind :syntagma :title "ciclo-render" :sequence [t1 m]
                              :demiourgos {:name "gabibbo"}})
                (c/methexis doc))
        rows (s/render-syntagma k doc)
        row  (second rows)]        ; the sequence is [t1 m]
    (is (= m (:ref row)))
    (is (= :cycle (:render-omitted (:piece row)))
        "the member that points back at the document says why it did not expand")
    (is (= :syntagma (:kind (:piece row))) "…and still names the piece's real kind")))

(deftest a-nested-document-member-renders-its-own-arrangement
  ;; a member that is itself a document resolves: its content lives under
  ;; `:rendered` (the recursive expansion), never under `:payload` — a syntagma has
  ;; no payload by design, which is why "payload null" must not be read as failure.
  (let [inner (s/compose k0 "interno" "gabibbo" [t1])
        inner-t (s/syntagma-topos "interno" "gabibbo")
        outer (s/compose inner "esterno" "gabibbo" [t1 t2 inner-t])
        outer-t (s/locate-arrangement outer (s/syntagma-topos "esterno" "gabibbo")
                                      [t1 t2 inner-t])
        rows (s/render-syntagma outer outer-t)
        ;; the member that is a document sits where the sequence puts it
        row (nth rows 2)]
    (is (= inner-t (:ref row)))
    (is (= :syntagma (:kind (:piece row))) "the member's REAL kind")
    (is (= [t1] (mapv :ref (:rendered (:piece row))))
        "and its own members, expanded")
    (is (= ["primo"] (mapv (comp :payload :piece) (:rendered (:piece row)))))))

;; --- the arrangement commits to its PARENT, not to the root --------------------
;;
;; `arrangement-topos` used to commit to the lineage ROOT, so naming an edition
;; required walking: bounded, silently saturating past the bound, and O(depth) per
;; piece to verify. Git names a commit by its PARENT's id plus its tree and nobody
;; walks to the root to name a commit; the arrangement does the same now. A FIRST
;; composition passes the ORIGIN as its parent, so a depth-1 document keeps exactly
;; the address it always had.

(deftest an-arrangement-commits-to-its-parent-not-the-root
  (let [a (topos "parent-a")
        b (topos "parent-b")]
    (is (= (topos/of (str "arrangement|" a "|" t1 "|" t2))
           (s/arrangement-topos a [t1 t2]))
        "the recipe is arrangement|<parent>|<canonical sequence>, recomputable by anyone")
    (is (not= (s/arrangement-topos a [t1 t2]) (s/arrangement-topos b [t1 t2]))
        "the same sequence edited from two different parents is TWO arrangements")
    (is (= (s/arrangement-topos a [t1 t2]) (s/arrangement-topos a [t1 t2])))
    (is (not= (s/arrangement-topos a [t1 t2]) (s/arrangement-topos a [t2 t1])))
    (is (not= (s/arrangement-topos a [t1]) (s/arrangement-topos a [t1 t2])))
    (is (not= a (s/arrangement-topos a [t1 t2])))))

(deftest the-same-sequence-from-two-parents-is-two-arrangements
  ;; "editing back to a held sequence finds it" becomes "…finds it when edited from
  ;; the SAME parent": identity commits to HOW the edition came to be.
  (let [stable   (s/syntagma-topos "due parenti" "gabibbo")
        k1       (s/compose k0 "due parenti" "gabibbo" [t1])
        [k2 a2]  (s/append-to k1 stable t2)          ; parent = the origin
        [k3 a3]  (s/append-to k2 a2 t3)              ; parent = a2
        [k4 a4]  (s/append-to k2 stable t2)]         ; the SAME edit, the same parent, again
    (is (= (s/arrangement-topos stable [t1 t2]) a2) "an edit from the ORIGIN commits to it")
    (is (= (s/arrangement-topos a2 [t1 t2 t3]) a3) "an edit from a2 commits to a2")
    (is (= a2 a4) "from the SAME parent the same edit finds the arrangement: still idempotent")
    (is (identical? k2 k4) "and therefore writes nothing")
    (is (not= a2 a3)))
  (testing "a DIFFERENT parent on the same sequence mints a different arrangement"
    (let [stable (s/syntagma-topos "due strade" "gabibbo")
          k1     (s/compose k0 "due strade" "gabibbo" [t1])
          [k2 a2] (s/append-to k1 stable t2)
          ;; an independent second document reaching the SAME sequence by its own route
          other  (s/syntagma-topos "altro libro" "gabibbo")
          k3     (s/compose k2 "altro libro" "gabibbo" [t1])
          ;; the parent here is the OTHER document's origin: a first composition
          ;; passes the origin, so its arrangement is `arrangement|<origin>|<seq>`
          [k4 b2] (s/append-to k3 other t2)]
      (is (= (s/sequence-of k2 a2) (s/sequence-of k4 b2))
          "both arrangements hold the same members in the same order")
      (is (not= a2 b2) "…and they are TWO addresses, because the parents differ")
      (is (= (s/arrangement-topos stable [t1 t2]) a2))
      (is (= (s/arrangement-topos other [t1 t2]) b2))
      (testing "both are real, citable pieces in the one cosmos"
        (is (= b2 (:arrangement (c/hyle-at k4 b2))))
        (is (= a2 (:arrangement (c/hyle-at k4 a2))))
        (is (= (s/sequence-of k4 a2) (s/sequence-of k4 b2))
            "same members in the same order — one assertion, two arrangements")))))

(deftest an-edit-from-an-edition-is-not-the-origins-arrangement
  ;; The locate step has to ask the PARENT, not the origin: if the ORIGIN already
  ;; holds the requested sequence, a compose from an EDITION must still mint at its
  ;; own (parent-relative) address. Asking the origin instead silently returns the
  ;; cosmos unchanged with an address that has no piece behind it.
  (let [stable (s/syntagma-topos "due origini" "gabibbo")
        k1     (s/compose k0 "due origini" "gabibbo" [t1])
        ;; an edition of the origin, reached by its own route
        k2     (s/compose k1 "due origini" "gabibbo" [t2] {:edition-of stable})
        ;; the edition's own address (the origin's field names the ORIGIN's arrangement)
        e      (s/locate-arrangement k2 stable [t2])]
    (is (= [t2] (s/sequence-of k2 e)))
    (testing "the origin already holds [t1 t2]…"
      (let [k3 (s/compose k2 "due origini" "gabibbo" [t1 t2] {:edition-of stable})
        ;; the origin gains its second arrangement: [t1 t2]
        stable2 (s/locate-arrangement k3 stable [t1 t2])]
        (is (some? stable2))
        (is (= [t1 t2] (s/sequence-of k3 stable2)))
        (testing "…and an edition composing the SAME sequence gets its own address"
          (let [k4 (s/compose k3 "due origini" "gabibbo" [t1 t2] {:edition-of e})
                from-e (:arrangement (c/hyle-at k4 e))
                ;; the piece the compose put at the parent-relative address
                at (s/locate-arrangement k4 e [t1 t2])]
            (is (= (s/arrangement-topos e [t1 t2]) at)
                "minted at `arrangement|<the edition>|<sequence>`")
            (is (not= stable2 at))
            (is (= [t1 t2] (s/sequence-of k4 at)))
            (is (= [t1 t2] (s/sequence-of k4 stable2))
                "the origin's own arrangement is untouched")
            (is (not= from-e stable) "the edition's field names ITS arrangement")
            (is (= (s/sequence-of k2 e) [t2]) "and the edition it was edited from is untouched")))))))

(defn- nested-docs
  "`n` documents, each holding the previous one: [cosmos outermost-arrangement].
  The outermost is the rendered ROOT, so the members nest n-1 deep."
  [n]
  (loop [i 1, k k0, prev nil]
    (if (> i n)
      [k prev]
      (let [title (str "livello-" i)
            k' (s/compose k title "gabibbo" (if prev [prev] [t1]))
            a  (s/locate-arrangement k' (s/syntagma-topos title "gabibbo")
                                     (if prev [prev] [t1]))]
        (recur (inc i) k' a)))))

(deftest a-render-is-bounded-and-says-why
  ;; F13/F4: the research seat measured a 2,482,585-byte render of an anthology
  ;; whose members are themselves documents, against 263,047 for one paper, with no
  ;; way for a client to bound it. An unbounded response is the same class of defect
  ;; as a silent truncation, pointing the other way — so depth and a byte budget are
  ;; BOUNDED and every member that did not expand says which stopped it.
  (let [;; six documents, each holding the previous one: the rendered root is the
        ;; outermost, so five nesting levels remain and the default depth must stop
        ;; one short
        [k outer] (nested-docs 6)]
    (testing "the default depth stops expanding and marks the member"
      (let [rows (s/render-syntagma k outer)
            row  (first rows)]
        (is (= :syntagma (:kind (:piece row))))
        (is (some? (:rendered (:piece row))) "expanded at least one level")
        (let [deep (atom nil)
              walk (fn walk [ps]
                     (doseq [p ps]
                       (when (:render-omitted p) (reset! deep (:render-omitted p)))
                       (when (sequential? (:rendered p))
                         (walk (map :piece (:rendered p))))))]
          (walk (map :piece rows))
          (is (= :depth @deep) "the deepest expansion names the bound that stopped it"))))
    (testing "a byte budget stops it earlier, and says SIZE"
      (let [rows (s/render-syntagma k outer {:max-bytes 1})]
        (is (some #(= :size (:render-omitted (:piece %))) rows)
            "a one-byte budget leaves the member unexpanded, marked"))
      (testing "and the response is smaller than the unbounded one"
        (let [unbounded (count (pr-str (s/render-syntagma k outer {:max-bytes 100000000
                                                                   :depth 100})))
              bounded   (count (pr-str (s/render-syntagma k outer {:max-bytes 1})))]
          (is (< bounded unbounded)))))))

(deftest a-zero-bound-renders-nothing-deeper-and-says-so
  ;; the bound must never be "silently less": depth 0 and a zero byte budget are
  ;; legal requests, and every member they stop is MARKED.
  (let [[k outer] (nested-docs 3)]
    (testing "depth 0 expands nothing"
      (let [rows (s/render-syntagma k outer {:depth 0})]
        (is (= [:depth] (distinct (map #(get-in % [:piece :render-omitted]) rows)))
            "every member says :depth")
        (is (every? #(nil? (get-in % [:piece :rendered])) rows))))
    (testing "a zero byte budget expands nothing either, marked :size"
      (let [rows (s/render-syntagma k outer {:max-bytes 0})]
        (is (= [:size] (distinct (map #(get-in % [:piece :render-omitted]) rows))))
        (is (every? #(nil? (get-in % [:piece :rendered])) rows))))
    (testing "and a bound the client cannot go under is clamped, not honoured negative"
      (let [rows (s/render-syntagma k outer {:depth -5 :max-bytes -1})]
        (is (every? #(some? (get-in % [:piece :render-omitted])) rows))))))

;; --- the byte budget counts the BYTES, not the envelopes --------------------------

(deftest a-byte-budget-counts-what-a-member-renders
  ;; Measured at the wire 2026-10-25: a document whose members are two ~216 KB
  ;; BLOCKS answered 992,339 chars at `max_bytes 1000` with NO marker, because
  ;; `render-ref` charged only a :syntagma's own ENVELOPE and charged a leaf
  ;; nothing at all — and the weight lives in leaf payloads. `depth` worked; the
  ;; byte bound was inert for every shape.
  (let [big (apply str (repeat 5000 "x"))
        k   (-> c/empty-cosmos
                (c/admit t1 {:kind :payload :payload big :demiourgos {:name "g"}})
                (c/admit t2 {:kind :payload :payload big :demiourgos {:name "h"}}))
        k   (s/compose k "big" "g" [t1 t2])
        doc (s/syntagma-topos "big" "g")
        rows   (s/render-syntagma k doc {:max-bytes 1000})
        emitted (count (pr-str rows))
        marks  (keep #(get-in % [:piece :render-omitted]) rows)]
    (testing "the bound is honoured, not merely declared"
      (is (< emitted 2000) (str "a 1000-byte budget emitted " emitted " chars")))
    (testing "and every member it stopped SAYS why — the row is marked, never cut"
      (is (seq marks) "at least one member names the bound")
      (is (every? #(= :size %) marks)))
    (testing "an omitted member keeps its address, so it can be rendered on its own"
      (is (every? #(string? (:ref %)) rows)))
    (testing "and carries NO content — a marker on a full payload is not a bound"
      ;; The first attempt at this fix marked the row correctly and emitted the
      ;; payload anyway (10,321 chars). An assertion about the MARKER alone passes
      ;; over an unbounded response, so the content assertion sits beside it.
      (is (every? #(nil? (get-in % [:piece :payload])) rows))
      (is (not (clojure.string/includes? (pr-str rows) "xxxx"))
          "none of the payload bytes travel"))))

(deftest a-byte-budget-does-not-render-past-itself
  ;; the guard is also about WORK: once the budget is spent, a member is marked
  ;; WITHOUT being rendered, so a 14-whole-document anthology does not expand 14
  ;; documents to throw 13 away.
  (let [big (apply str (repeat 5000 "x"))
        k   (-> c/empty-cosmos
                (c/admit t1 {:kind :payload :payload big :demiourgos {:name "g"}})
                (c/admit t2 {:kind :payload :payload big :demiourgos {:name "h"}})
                (c/admit t3 {:kind :payload :payload big :demiourgos {:name "i"}}))
        k   (s/compose k "big3" "g" [t1 t2 t3])
        rows (s/render-syntagma k (s/syntagma-topos "big3" "g") {:max-bytes 1000})]
    (is (= 3 (count rows)) "every member is still LISTED")
    (is (every? #(= :size (get-in % [:piece :render-omitted])) rows)
        "all three are marked once the first one spends the budget")))

(deftest an-omitted-row-keeps-the-pieces-own-keys-never-the-payload
  ;; The tool description told clients a marked row was a FIXED shape — "no :title and
  ;; no :demiourgos" — and that is false (measured at the wire 2026-10-25: a block
  ;; admitted WITH :demiourgos comes back carrying it). The rule is the ALLOW-LIST:
  ;; whatever keys the piece has, and never the payload. This pins the BEHAVIOUR the
  ;; prose must describe, rather than snapshotting the prose.
  (let [big (apply str (repeat 5000 "x"))
        mk  (fn [kosmos t maker]
              (c/admit kosmos t {:kind :payload :payload big :demiourgos maker}))
        k   (-> c/empty-cosmos
                (mk t1 {:name "g"})
                (mk t2 nil)
                (s/compose "keys" "g" [t1 t2]))
        doc (s/syntagma-topos "keys" "g")
        by-ref (into {} (map (juxt :ref (comp :piece)))
                     (s/render-syntagma k doc {:max-bytes 1000}))]
    (testing "a piece WITH :demiourgos keeps it, and it is a MAP"
      (is (= {:name "g"} (get-in by-ref [t1 :demiourgos])))
      (is (map? (get-in by-ref [t1 :demiourgos]))
          "a renderer reading it as a string would be misled twice"))
    (testing "a piece WITHOUT it carries nothing extra"
      (is (nil? (get-in by-ref [t2 :demiourgos]))))
    (testing "and NEITHER carries the payload — the bound removes bytes"
      (is (every? #(nil? (:payload (get by-ref %))) [t1 t2])))))
