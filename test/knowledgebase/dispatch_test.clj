(ns knowledgebase.dispatch-test
  "Open dispatch: kinds are registered via defmethods from their own
  namespaces; the :url proof datatype participates without core edits (goal b)."
  (:require [clojure.test :refer [deftest is testing]]
            [knowledgebase.cosmos :as c]
            [knowledgebase.dispatch :as d]
            [knowledgebase.syntagma :as sy]
            [knowledgebase.topos :as topos]
            [knowledgebase.types.url :as url]
            ;; registers the `:span` render method the extent branch delegates to
            [knowledgebase.span]))

(defn- payload [s name] {:kind :payload :payload s :demiourgos {:name name}})

(deftest payload-kinds-render-and-identify
  (let [p (payload "prova" "gabibbo")]
    (is (= "prova" (d/render c/empty-cosmos p)))
    (is (topos/valid? (d/topos-of c/empty-cosmos p)))))

(deftest a-methexis-renders-the-extent-it-names
  ;; F6: the render of a relation is the EXTENT it names — the same bytes the
  ;; citation quotes — and a whole-piece relation is the maximal extent, so this is
  ;; one rule. The `:span` view's own render owns the slicing (UTF-8 bytes of the
  ;; source's VISIBLE text).
  (let [src-piece (payload "The enfilade is a tree over the istream." "ada")
        src  (d/topos-of nil src-piece)
        k0   (c/admit c/empty-cosmos src src-piece)
        k1   (c/methexis k0 src 4 8)
        mt   (c/methexis-topos src 4 8)]
    (is (= "enfilade" (d/render k1 (c/hyle-at k1 mt)))
        "the extent, not the whole source")
    (is (= {:kind :methexis :source src :off 4 :len 8} (c/hyle-at k1 mt))
        "…and the relation carries the extent it asserts")
    (testing "a whole-piece relation renders the whole piece (the maximal extent)"
      (let [k2 (c/methexis k1 src)
            wt (c/methexis-topos src)]
        (is (= "The enfilade is a tree over the istream." (d/render k2 (c/hyle-at k2 wt))))))))

(deftest methexis-renders-through-to-its-origin
  (let [src (topos/of "origine")
        k0  (c/admit c/empty-cosmos src (payload "libro del gabibbo" "gabibbo"))
        k1  (c/methexis k0 src)]
    (is (= "libro del gabibbo"
           (d/render k1 (c/hyle-at k1 (c/methexis-topos src)))))))

(deftest syntagmata-render-their-sequence
  (let [a   (topos/of "a")
        b   (topos/of "b")
        k   (-> c/empty-cosmos
                (c/admit a (payload "uno" "gabibbo"))
                (c/admit b (payload "due" "gabibbo")))
        book (sy/compose k "Libro" "gabibbo" [a b])]
    (is (= ["uno" "due"]
           (d/render book (c/hyle-at book (sy/syntagma-topos "Libro" "gabibbo")))))))

(deftest proof-datatype-participates-without-core-edits
  (let [u1 (url/url-content "https://xanadu.com" "ted")
        u2 (url/url-content "https://example.org" "ted")
        u1-again (url/url-content "https://xanadu.com" "ted")]
    ;; renders
    (is (= "https://xanadu.com" (d/render c/empty-cosmos u1)))
    ;; identifies itself with the standard recipe
    (is (= (d/topos-of c/empty-cosmos u1) (d/topos-of c/empty-cosmos u1-again))
        "same kind+provenance+payload -> knowably the same content")
    (is (not= (d/topos-of c/empty-cosmos u1) (d/topos-of c/empty-cosmos u2)))))

(deftest unkeyed-identity-recipe-is-unchanged
  (is (= (topos/of (str "payload|gabibbo|" (pr-str "prova")))
         (d/topos-of c/empty-cosmos (payload "prova" "gabibbo")))))

(deftest demiourgos-key-participates-in-identity
  (let [k1 "a3b6aefad61794e6304a55471633bb44b39555fc9649ea0d41dc35c2b17ba2ca"
        k2 "b3b6aefad61794e6304a55471633bb44b39555fc9649ea0d41dc35c2b17ba2ca"
        p1 (payload "prova" "gabibbo")
        p2 (assoc-in p1 [:demiourgos :key] k1)
        p3 (assoc-in p1 [:demiourgos :key] k2)]
    (is (not= (d/topos-of c/empty-cosmos p1) (d/topos-of c/empty-cosmos p2))
        "a key-bound demiourgos is a different provenance claim")
    (is (not= (d/topos-of c/empty-cosmos p2) (d/topos-of c/empty-cosmos p3)))
    (is (= (d/topos-of c/empty-cosmos p2) (d/topos-of c/empty-cosmos p2)))))

(deftest the-relation-recipe-agrees-between-the-store-and-the-derivation
  ;; `topos-of` is the DERIVATION the store re-runs on every verify, and
  ;; `cosmos/methexis-topos` is what a writer mints with. They are two spellings
  ;; of one rule, so they must agree — for the whole piece AND for an extent.
  (let [src (topos/of "recipe-agreement-source")]
    (is (= (c/methexis-topos src) (d/topos-of nil {:kind :methexis :source src})))
    (is (= (c/methexis-topos src 6 4)
           (d/topos-of nil {:kind :methexis :source src :off 6 :len 4})))
    (is (not= (c/methexis-topos src) (c/methexis-topos src 0 4))
        "the whole piece is NOT the extent (0,..): the two arities name different assertions")))
