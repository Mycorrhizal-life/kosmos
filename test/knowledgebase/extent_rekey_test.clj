(ns knowledgebase.extent-rekey-test
  "The migration from ADDRESS-AS-PIECE to ADDRESS-IS-AN-EXTENT.

  A legacy store is built HERE, by hand, at the pre-ruling addresses (a span piece
  and a participation pointing at it), so the migration is exercised on the shape it
  will actually meet. The RED is real and first-class: the legacy value does not pass
  `store/verify-cosmos!` — it cannot boot — and the migration is what makes it boot."
  (:require [clojure.test :refer [deftest is testing]]
            [knowledgebase.cosmos :as c]
            [knowledgebase.dispatch :as d]
            [knowledgebase.span :as span]
            [knowledgebase.store :as store]
            [knowledgebase.store.edn :as edn-store]
            [knowledgebase.store.extent-rekey :as rekey]
            [knowledgebase.mcp :as mcp]
            [knowledgebase.syntagma :as sy]
            [knowledgebase.topos :as topos]))

(defn- legacy-cosmos
  "A cosmos as a pre-ruling writer would have left it: a source, a SPAN PIECE over an
  extent of it, a participation whose `:source` is that span piece, an arrangement
  holding the participation, a link to the span piece, and a whole-piece
  participation that must not move."
  []
  (let [src-piece {:kind :payload :payload "The enfilade is a tree over the istream."
                   :demiourgos {:name "ada"}}
        src   (d/topos-of {} src-piece)
        k0    (c/admit c/empty-cosmos src src-piece)
        st    (rekey/legacy-span-topos k0 {:source src :off 4 :len 8})
        k1    (c/admit k0 st (span/span-piece src 4 8))
        mt-legacy (c/methexis-topos st)
        k2    (c/admit k1 mt-legacy {:kind :methexis :source st})
        whole (c/methexis-topos src)
        k3    (c/admit k2 whole {:kind :methexis :source src})
        doc   (sy/syntagma-topos "Quote" "ada")
        k4    (c/admit k3 doc {:kind :syntagma :title "Quote"
                               :demiourgos {:name "ada"}
                               :sequence [mt-legacy whole]})
        k5    (c/link k4 doc st)]
    {:cosmos k5 :src src :span st :legacy-part mt-legacy :whole whole :doc doc}))

(deftest the-legacy-store-does-not-verify
  ;; the RED, stated as the defect it is: the pre-ruling addresses no longer
  ;; re-derive, so the boot boundary refuses the store
  (let [{:keys [cosmos]} (legacy-cosmos)]
    (is (thrown? Exception (store/verify-cosmos! cosmos)))))

(deftest the-migration-makes-it-boot
  (let [{:keys [cosmos src span legacy-part whole doc]} (legacy-cosmos)
        {:keys [cosmos report]} (rekey/rekey cosmos)
        h (:hyle cosmos)
        extent-rel (c/methexis-topos src 4 8)]
    (testing "the migrated value passes the boot boundary and every reference lands"
      (is (identical? cosmos (store/verify-cosmos! cosmos)))
      (is (identical? cosmos (rekey/check-refs! cosmos))))
    (testing "the address is no longer a piece: the span piece is gone"
      (is (not (contains? h span)))
      (is (not-any? #(= :span (:kind (val %))) h)))
    (testing "what it meant is carried by the relation, which names its extent"
      (is (= {:kind :methexis :source src :off 4 :len 8} (get h extent-rel)))
      (is (not (contains? h legacy-part)) "the legacy participation address is retired"))
    (testing "the arrangement holds the relation, and the link points at it"
      (is (= [extent-rel whole] (get-in h [doc :sequence])))
      (is (= #{extent-rel} (c/links-from cosmos doc))))
    (testing "the index that held span PIECES is emptied — the inverse is derived now"
      (is (= {} (:spans cosmos))))
    (testing "a whole-piece participation does not move"
      (is (= {:kind :methexis :source src} (get h whole))))
    (testing "the report says exactly how much moved"
      (is (= {:pieces 5 :spans-dropped 1 :relations-reshaped 1
              :relations-minted 0 :moved 2}
             report)))
    (testing "and the migrated store BOOTS from disk (mcp/build-state)"
      (let [dir (str (java.nio.file.Files/createTempDirectory
                      "kb-rekey" (make-array java.nio.file.attribute.FileAttribute 0)))
            path (str dir "/cosmos.edn")]
        (store/save! (edn-store/edn-store path) cosmos)
        (is (some? (mcp/build-state {:cosmos-path path})))))))

(deftest a-referenced-span-address-gets-a-relation-minted
  ;; a `:sequence` may hold a span ADDRESS directly. Nothing referenced it before, so
  ;; there is no participation to respell: the relation is minted here.
  (let [src-piece {:kind :payload :payload "Alpha beta gamma"
                   :demiourgos {:name "ada"}}
        src (d/topos-of {} src-piece)
        k0  (c/admit c/empty-cosmos src src-piece)
        st  (rekey/legacy-span-topos k0 {:source src :off 6 :len 4})
        k1  (c/admit k0 st (span/span-piece src 6 4))
        doc (sy/syntagma-topos "Bare" "ada")
        k2  (c/admit k1 doc {:kind :syntagma :title "Bare" :demiourgos {:name "ada"}
                             :sequence [st]})
        {:keys [cosmos report]} (rekey/rekey k2)
        extent-rel (c/methexis-topos src 6 4)]
    (is (identical? cosmos (store/verify-cosmos! cosmos)))
    (is (= {:kind :methexis :source src :off 6 :len 4} (get-in cosmos [:hyle extent-rel])))
    (is (= [extent-rel] (get-in cosmos [:hyle doc :sequence])))
    (is (= 1 (:relations-minted report)))))

(deftest the-migration-is-idempotent
  (let [{:keys [cosmos]} (legacy-cosmos)
        once  (rekey/rekey cosmos)
        twice (rekey/rekey (:cosmos once))]
    (is (= 0 (get-in twice [:report :moved])))
    (is (= (:cosmos once) (:cosmos twice)) "a second run changes nothing")))

(deftest an-extent-that-no-longer-exists-is-refused-not-guessed
  ;; bounds that no longer validate cannot become a relation; the migration must
  ;; refuse rather than fabricate one
  (let [src-piece {:kind :payload :payload "short" :demiourgos {:name "ada"}}
        src (d/topos-of {} src-piece)
        k0  (c/admit c/empty-cosmos src src-piece)
        ;; a span piece whose stored extent is past the source's end
        st  (topos/of "span|legacy|0|999")
        k1  (c/admit k0 st {:kind :span :source src :off 0 :len 999})]
    (is (thrown-with-msg? Exception #"rebuild, do not re-key"
                          (rekey/rekey k1)))))
