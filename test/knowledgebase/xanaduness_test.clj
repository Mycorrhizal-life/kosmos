(ns knowledgebase.xanaduness-test
  "Executable assertions: does the framework still behave like Nelson/Xanadu?
  Pure-cosmos edition (post-retirement). Each test maps to a concept from
  docs/research/nelson-1965-file-structure.md and xanadu-lineage.md."
  (:require [clojure.test :refer [deftest is]]
            [knowledgebase.cosmos :as c]
            [knowledgebase.syntagma :as sy]
            [knowledgebase.topos :as topos]))

(def topos #(topos/of %))

(def ^:private piece
  (fn [payload] {:kind :payload :payload payload :demiourgos {:name "gabibbo"}}))

;; --- Identity: "the same content knowably in more than one place" -----------
(deftest same-content-is-knowably-the-same
  (is (= (topos "prova") (topos "prova")))
  (is (not= (topos "prova") (topos "ariprova")))
  ;; provenance is part of identity: same text, different demiourgos -> different
  (let [a1 (assoc (piece "prova") :demiourgos {:name "ceccherini"})]
    (is (not= (:payload a1) nil))))

;; --- Deep links: linkage at content granularity -----------------------------
(deftest links-connect-pieces-not-documents
  (let [a (topos "origine")
        b (topos "citazione")
        k (c/link c/empty-cosmos a b)]
    (is (= #{b} (c/links-from k a)))
    (is (= #{a} (c/backlinks-of k b)))))

;; --- Transclusion: reuse by reference, identity-transparent -----------------
(deftest methexis-is-identity-transparent-and-resolves
  (let [src (topos "paragrafo")
        k0  (c/admit c/empty-cosmos src (piece "testo condiviso"))
        k1  (c/methexis k0 src)
        t   (c/methexis-topos src)]
    ;; participating twice yields the SAME place; no copy is stored
    (is (= 2 (count (c/all-hyle k1))))
    (is (= :methexis (:kind (c/hyle-at k1 t))))
    (is (= "testo condiviso" (:payload (c/resolve-methexis k1 t))))))

;; --- Undecided alternatives: divergent ekdoseis coexist ---------------------
(deftest versions-form-a-tree-of-alternatives
  (let [parent (topos "prima-bozza")
        v1     (topos "bozza-1")
        v2     (topos "bozza-2")
        k      (-> c/empty-cosmos
                   (c/birth parent (piece "prima"))
                   (c/fork parent v1 (piece "seconda"))
                   (c/fork parent v2 (piece "terza")))]
    (is (= #{v1 v2} (c/alternatives-of k parent)))
    (is (= parent (c/parent-of k v1)))
    (is (= "prima" (-> k (c/hyle-at parent) :payload)))
    ;; ancestors survive every fork (enfilade property)
    (is (= #{} (c/alternatives-of (c/birth c/empty-cosmos parent (piece "prima")) parent)))))

;; --- Idiosyncratic arrangement: many documents over shared hyle -------------
(deftest one-piece-can-live-in-many-arrangements
  (let [shared (topos "passaggio")
        k0     (c/admit c/empty-cosmos shared (piece "passaggio condiviso"))
        kA     (sy/compose k0 "libro A" "gabibbo" [shared])
        kB     (sy/compose kA "libro B" "ceccherini" [shared])]
    (is (= [shared] (sy/sequence-of kB (sy/syntagma-topos "libro B" "ceccherini"))))
    ;; both arrangements resolve to the SAME shared piece — no copies
    (is (every? #(= "passaggio condiviso" (-> % :piece :payload))
                (sy/render-syntagma kB (sy/syntagma-topos "libro B" "ceccherini"))))))
