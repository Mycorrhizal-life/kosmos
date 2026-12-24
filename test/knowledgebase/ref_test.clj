(ns knowledgebase.ref-test
  "F1: canonical reference grammar. A bare 64-hex topos is LOCAL; a
  `kosmos:<key-id>:<topos>` string is GLOBAL; spans extend either form."
  (:require [clojure.test :refer [deftest is testing]]
            [knowledgebase.cosmos :as c]
            [knowledgebase.demiourgia :as dem]
            [knowledgebase.ref :as ref]))

(def ^:private key-id
  "a3b6aefad61794e6304a55471633bb44b39555fc9649ea0d41dc35c2b17ba2ca")

(def ^:private topos
  "6979fd886406aa40192e4afafc438f6007d685c49b330a929f280e9683465200")

(deftest parses-local-refs
  (is (= {:kind :local :topos topos} (ref/parse topos)))
  (is (ref/local? topos))
  (is (not (ref/global? topos)))
  (is (ref/valid? topos)))

(deftest parses-global-refs
  (let [s (str "kosmos:" key-id ":" topos)]
    (is (= {:kind :global :key-id key-id :topos topos} (ref/parse s)))
    (is (ref/global? s))
    (is (not (ref/local? s)))
    (is (ref/valid? s))))

(deftest rejects-malformed-refs
  (testing "not a ref at all"
    (is (= ::ref/invalid (ref/parse "not-a-ref")))
    (is (= ::ref/invalid (ref/parse "")))
    (is (= ::ref/invalid (ref/parse nil))))
  (testing "bad global forms"
    (is (= ::ref/invalid (ref/parse (str "kosmos:" key-id))))          ;; missing topos
    (is (= ::ref/invalid (ref/parse (str "kosmos:" topos))))            ;; missing key-id
    (is (= ::ref/invalid (ref/parse (str "kosmos:short:" topos))))      ;; bad key-id
    (is (= ::ref/invalid (ref/parse (str "kosmos:" key-id ":short"))))) ;; bad topos
  (testing "spans are not plain refs"
    (is (= ::ref/invalid (ref/parse (str topos "@0.4"))))))

(deftest parses-span-refs
  (is (= {:ref {:kind :local :topos topos} :off 4 :len 8}
         (ref/parse-span (str topos "@4.8"))))
  (let [g (str "kosmos:" key-id ":" topos)]
    (is (= {:ref {:kind :global :key-id key-id :topos topos} :off 0 :len 12}
           (ref/parse-span (str g "@0.12")))))
  (is (ref/span? (str topos "@0.12")))
  (testing "malformed spans"
    (is (= ::ref/invalid (ref/parse-span (str topos "@4"))))
    (is (= ::ref/invalid (ref/parse-span (str topos "@4.0"))))
    (is (= ::ref/invalid (ref/parse-span (str topos "@-1.4"))))
    (is (= ::ref/invalid (ref/parse-span "nope@1.2")))))

(deftest canonicalizes-refs-and-spans
  (is (= topos (ref/canonical {:kind :local :topos topos})))
  (is (= (str "kosmos:" key-id ":" topos)
         (ref/canonical {:kind :global :key-id key-id :topos topos})))
  (is (= (str topos "@4.8")
         (ref/canonical-span {:ref {:kind :local :topos topos} :off 4 :len 8})))
  (is (= (str "kosmos:" key-id ":" topos "@0.12")
         (ref/canonical-span {:ref {:kind :global :key-id key-id :topos topos}
                              :off 0 :len 12}))))

;; --- S4: the optional pinned EDITION slot ---------------------------------------

(def ^:private edition
  "b3b6aefad61794e6304a55471633bb44b39555fc9649ea0d41dc35c2b17ba2ca")

(def ^:private global (str "kosmos:" key-id ":" topos))

(deftest legacy-forms-parse-and-canonicalize-unchanged
  ;; the golden set: nothing about a bare topos, a global ref or a span moves,
  ;; and an absent optional slot adds NO key to the parsed map
  (is (= {:kind :local :topos topos} (ref/parse topos)))
  (is (= {:kind :global :key-id key-id :topos topos} (ref/parse global)))
  (is (= {:ref {:kind :local :topos topos} :off 4 :len 8}
         (ref/parse-span (str topos "@4.8"))))
  (is (= {:ref {:kind :global :key-id key-id :topos topos} :off 0 :len 12}
         (ref/parse-span (str global "@0.12"))))
  (is (not (contains? (ref/parse topos) :edition)))
  (is (not (contains? (ref/parse global) :edition)))
  (is (= topos (ref/canonical (ref/parse topos))))
  (is (= global (ref/canonical (ref/parse global))))
  ;; every form that was invalid before is still invalid
  (doseq [bad [nil "" "not-a-ref" "deadbeef" 123
               (str topos "@0.4") (str topos ":") (str topos ":" edition ":")
               (str "kosmos:" key-id) (str "kosmos:" topos)
               (str "kosmos:short:" topos) (str "kosmos:" key-id ":short")
               (str topos ":" "ZZ") (str topos ":" (subs topos 0 63))
               (str topos ":+") (str topos ":*")
               (str topos ":+@0.5") (str topos ":*@0.5")]]
    (is (= ::ref/invalid (ref/parse bad)) (pr-str bad))))

(deftest pinned-edition-slot-parses-without-a-cosmos
  ;; the grammar is PURE: a pinned slot is a lexical fact, never a lineage claim
  (is (= {:kind :local :topos topos :edition edition}
         (ref/parse (str topos ":" edition))))
  (is (= {:kind :local :topos topos :edition topos}
         (ref/parse (str topos ":" topos))))
  (is (= {:kind :global :key-id key-id :topos topos :edition edition}
         (ref/parse (str global ":" edition))))
  ;; the cosmos slot is still what local?/global? report
  (is (ref/local? (str topos ":" edition)))
  (is (ref/global? (str global ":" edition)))
  (is (ref/valid? (str topos ":" edition)))
  (is (not (ref/local? global)))
  ;; a pinned span parses; the ref inside carries the slot
  (is (= {:ref {:kind :local :topos topos :edition edition} :off 0 :len 5}
         (ref/parse-span (str topos ":" edition "@0.5")))))

(deftest canonicalization-is-idempotent-and-prefers-the-shortest-form
  (is (= topos (ref/canonical (ref/parse (str topos ":" topos))))
      "a slot equal to its default is dropped")
  (is (= global (ref/canonical (ref/parse (str global ":" topos)))))
  (is (= (str topos ":" edition) (ref/canonical (ref/parse (str topos ":" edition)))))
  (is (= (str global ":" edition) (ref/canonical (ref/parse (str global ":" edition)))))
  (doseq [s [topos global (str topos ":" topos) (str global ":" topos)
             (str topos ":" edition) (str global ":" edition)]]
    (let [c (ref/canonical (ref/parse s))]
      (is (= c (ref/canonical (ref/parse c))) (str s " canonicalizes to a fixed point"))
      (is (ref/valid? c)))
    (is (= (ref/parse (str s "")) (ref/parse s)))))

(deftest selectors-are-read-only-policy-vocabulary
  (is (= {:ref {:kind :local :topos topos} :selector :latest}
         (ref/parse-selector (str topos ":+"))))
  (is (= {:ref {:kind :local :topos topos} :selector :alternatives}
         (ref/parse-selector (str topos ":*"))))
  (is (= {:ref {:kind :local :topos topos :edition edition} :selector :latest}
         (ref/parse-selector (str topos ":" edition ":+"))))
  (is (= {:ref {:kind :global :key-id key-id :topos topos} :selector :alternatives}
         (ref/parse-selector (str global ":*"))))
  (doseq [bad [nil topos global (str topos ":") (str topos ":-") "nope:+"
               (str topos ":+:+") (str topos ":++")]]
    (is (= ::ref/invalid (ref/parse-selector bad)) (pr-str bad))))

(deftest selectors-are-not-canonical-and-are-refused-by-every-write-op
  ;; canonical NEVER emits a selector — a selector is policy, not an address
  (doseq [s [topos global (str topos ":" edition)]]
    (is (not (re-find #"[+*]" (ref/canonical (ref/parse s))))))
  ;; ...and no write op stores one, whatever the argument position
  (let [sel   (str topos ":+")
        kos   (c/admit c/empty-cosmos topos {:kind :payload :payload "x"
                                            :demiourgos {:name "ada"}})
        cause (fn [op args] (:cause (dem/handle kos {:op op :args args})))
        storable (fn [op args] (= sel (:selector-not-storable (cause op args))))]
    (is (storable :hyle.admit {:topos sel :piece {:kind :payload :payload "y"}}))
    (is (storable :links.link {:from sel :to topos}))
    (is (storable :links.link {:from topos :to sel}))
    (is (storable :links.unlink {:from sel :to topos}))
    (is (storable :links.unlink {:from topos :to sel}))
    ;; the extent path is the same rule: a selector is refused with or without
    ;; an extent attached to it
    (is (storable :methexis.transclude {:source (str sel "@0.1")}))
    (is (storable :syntagma.compose {:title "t" :refs [sel]}))
    (is (storable :syntagma.compose {:title "t" :refs [topos] :edition-of sel}))
    (is (storable :ekdosis.fork {:parent sel :piece {:kind :payload :payload "z"}}))
    (is (storable :ekdosis.fork {:parent topos :child-topos sel
                                 :piece {:kind :payload :payload "z"}}))
    (is (storable :methexis.transclude {:source sel}))
    (is (storable :syntagma.adopt {:doc sel}))
    (is (storable :syntagma.adopt {:doc topos :ref sel}))
    (is (storable :syntagma.adopt {:doc topos :position 0 :to sel}))
    (is (storable :syntagma.adopt {:doc topos :position 0 :latest true :leaf sel}))))
