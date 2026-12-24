(ns knowledgebase.theke-test
  (:require [clojure.test :refer [deftest is testing]]
            [knowledgebase.cosmos :as c]
            [knowledgebase.demiourgia :as dg]
            [knowledgebase.dispatch :as d]
            [knowledgebase.theke :as t]))

(deftest pinax-ignores-header-and-covers-content
  (let [base (assoc (t/empty-theke) :hyle {"a" {:kind :note :payload {:text "x"}}})]
    (testing "content region excludes the header"
      (is (not (contains? (t/content-region base) :theka)))
      (is (not (contains? (t/content-region base) :made-by))))
    (testing "same content, different header instants -> same pinax"
      (is (= (t/pinax-digest base)
             (t/pinax-digest (assoc base :made-by {:tool "cosmos theke export" :at 1}))))))
  (testing "one byte of content changes the pinax"
    (is (not= (t/pinax-digest (assoc (t/empty-theke) :hyle {"a" {:kind :note :payload {:text "x"}}}))
              (t/pinax-digest (assoc (t/empty-theke) :hyle {"a" {:kind :note :payload {:text "y"}}}))))))

(deftest pinax-is-canonical-over-key-order
  (let [one (assoc (t/empty-theke) :hyle {"a" {:kind :note :payload {:text "x"}}
                                          "b" {:kind :note :payload {:text "y"}}})
        two (assoc (t/empty-theke) :hyle {"b" {:kind :note :payload {:text "y"}}
                                          "a" {:kind :note :payload {:text "x"}}})]
    (is (= (t/pinax-digest one) (t/pinax-digest two)))))

(deftest ekloge-carries-the-reachable-closure
  (let [k (-> c/empty-cosmos
              (c/admit "a" {:kind :note :payload {:text "first"} :demiourgos {:name "op/seat"}})
              (c/admit "b" {:kind :note :payload {:text "second"} :demiourgos {:name "op/seat"}})
              (c/link "a" "b"))]
    (testing "closure 1 reaches b; the link between carried pieces is carried"
      (let [th (t/ekloge k {:root "a" :closure 1 :ekloge :closed})]
        (is (= #{"a" "b"} (some-> th :hyle keys set)))
        (is (= [{:from "a" :to "b"}]
               (map #(select-keys % [:from :to]) (:syndesmoi th))))
        (is (empty? (:external th)))
        (is (string? (:pinax-digest th)))
        (is (= (:pinax-digest th) (:digest th)))))
    (testing "closure 0 carries only the root, and names what it left behind"
      (let [th (t/ekloge k {:root "a" :closure 0 :ekloge :open})]
        (is (= #{"a"} (some-> th :hyle keys set)))
        (is (= ["b"] (map :topos (:external th))))))))

(defn- add-piece [k piece]
  (c/admit k (d/topos-of k piece) piece))

(deftest tampering-is-caught-not-ignored
  (let [p  {:kind :note :payload {:text "x"} :demiourgos {:name "op/seat"}}
        k  (add-piece c/empty-cosmos p)
        top (first (keys (:hyle k)))
        th (t/ekloge k {:root top :closure 0 :ekloge :closed})
        bad (update-in th [:hyle top :payload :text] str " TAMPERED")]
    (testing "the case digest stops a casual edit"
      (is (not= (t/pinax-digest th) (t/pinax-digest bad))))
    (testing "even with a recomputed digest, the piece fails its own address"
      (let [worse (assoc bad :digest (t/pinax-digest bad)
                             :pinax-digest (t/pinax-digest bad))
            v     (t/verify c/empty-cosmos worse)]
        (is (false? (:ok? v)))
        (is (= [top] (map :topos (concat (:mismatched v) (:unverifiable v)))))))))

(deftest round-trip-is-lossless
  (let [p  {:kind :note :payload {:text "round"} :demiourgos {:name "op/seat"}}
        k1 (add-piece c/empty-cosmos p)
        top (first (keys (:hyle k1)))
        th (t/ekloge k1 {:root top :closure 0 :ekloge :closed})]
    (is (= th (-> th t/encode t/decode)))))

(deftest a-theka-is-addressable-and-reproducible
  (let [p1 {:kind :note :payload {:text "repro-1"} :demiourgos {:name "op/seat"}}
        p2 {:kind :note :payload {:text "repro-2"} :demiourgos {:name "op/seat"}}
        k  (add-piece (add-piece c/empty-cosmos p1) p2)
        t2 (d/topos-of k p2)
        k  (c/link k (first (keys (:hyle k))) t2)
        root (first (keys (:hyle k)))
        th (t/ekloge k {:root root :closure 1 :ekloge :closed})]
    (testing "the same closure exports with the same pinax under different header stamps"
      (let [a (t/encode th)
            b (-> (t/ekloge k {:root root :closure 1 :ekloge :closed})
                  (assoc :made-by {:tool "later"}) t/encode)]
        (is (= (:pinax-digest (t/decode a)) (:pinax-digest (t/decode b))))))
    (testing "replay restores the typed links among carried pieces"
      (let [g (t/germinate c/empty-cosmos th)]
        (is (contains? (c/links-from (:kosmos' g) root) t2))))
    (testing "admitting the case as hyle gives a stable topos across stores"
      (let [piece {:kind :theka :payload {:pinax (:pinax-digest th)
                                          :origin "086b0000" :count (count (:hyle th))}}
            t1 (d/topos-of c/empty-cosmos piece)
            t2 (d/topos-of (c/admit c/empty-cosmos "x" {:kind :note :payload {:text "other"}})
                           piece)]
        (is (= t1 t2))
        (is (not= t1 (d/topos-of c/empty-cosmos (assoc-in piece [:payload :count] 99))))
        (is (= :ok (:status (dg/admit-hyle c/empty-cosmos {:topos t1 :piece piece}))))))))

(deftest replay-is-idempotent-and-divergence-refuses
  (let [p  {:kind :note :payload {:text "x"} :demiourgos {:name "op/seat"}}
        k  (add-piece c/empty-cosmos p)
        top (first (keys (:hyle k)))
        th (t/ekloge k {:root top :closure 0 :ekloge :closed})
        g1 (t/germinate c/empty-cosmos th)
        g2 (t/germinate (:kosmos' g1) th)]
    (testing "merge by replay: identical content mints identical topoi"
      (is (pos? (:admitted g1)))
      (is (zero? (:admitted g2)))
      (is (= 1 (:idempotent g2)))
      (is (:ok? (:verification g2))))
    (testing "a different piece at an existing address is refused, never stored"
      (let [bad  (update-in th [:hyle top :payload :text] (constantly "different"))
            bad  (assoc bad :digest (t/pinax-digest bad)
                            :pinax-digest (t/pinax-digest bad))
            g3   (t/germinate (:kosmos' g1) bad)]
        (is (seq (:refused g3)))
        (is (= "x" (get-in (:kosmos' g3) [:hyle top :payload :text]))
            "the stored value is untouched — identity is never silently rewritten")))))
