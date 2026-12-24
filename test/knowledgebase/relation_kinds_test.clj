(ns knowledgebase.relation-kinds-test
  "TS1 (row qitem-20261119181703-c5bf5088e8aa7748): the relation kinds are
  BOOT-PATH hyle, not a writer trick.

  What is pinned here, in the order the design note argues it:
    - identity is `relation-assertion|<type>|<from>|<to>`: two AUTHORS reach the
      same address (the dedup property corroboration exists for), and (A,B) is
      not (B,A);
    - a `:relation-type` may have NO domain (open domains are allowed, D5);
    - retraction is MONOTONE (D4): withdrawn if ANY descendant edition says so,
      and a later fork cannot un-withdraw it;
    - the R2 probe: a store carrying relation pieces, admitted in THIS process,
      verifies cleanly under a FRESH stock-boot process. This is the regression
      that must never be removed — a per-process registration makes verification
      disagree with admission (measured in docs/research/hartig-showcase-2026-11-19.md R2)."
  (:require [cheshire.core :as json]
            [clojure.edn :as edn]
            [clojure.java.shell :as sh]
            [clojure.test :refer [deftest is testing]]
            [knowledgebase.cosmos :as c]
            [knowledgebase.mcp :as mcp]
            [knowledgebase.store :as store]
            [knowledgebase.store.edn :as edn-store]
            [knowledgebase.types.relations :as rel])
  (:import [java.nio.file Files]
           [java.nio.file.attribute FileAttribute]))

;; --- harness ------------------------------------------------------------------

(defn- fixture []
  (atom {:cosmos c/empty-cosmos :noema {} :version 0}))

(defn- make-caller [ref]
  (let [id (atom 800)]
    (fn [name args]
      (let [res (json/parse-string
                 (mcp/handle-line ref
                                  (json/generate-string
                                   {"jsonrpc" "2.0" "id" (swap! id inc)
                                    "method" "tools/call"
                                    "params" {"name" name "arguments" args}}))
                 true)]
        {:is-error (-> res :result :isError)
         :body     (edn/read-string (-> res :result :content first :text))}))))

(def ^:private A (apply str (repeat 64 "a")))
(def ^:private B (apply str (repeat 64 "b")))
(def ^:private C (apply str (repeat 64 "c")))

(defn- admit-type!
  ([call author] (admit-type! call author "supersedes" nil))
  ([call author nm domain]
   (call "kb_admit"
         {"piece" (cond-> {"kind" "relation-type"
                           "title" nm
                           "payload" nm
                           "name" nm
                           "demiourgos" {"name" author}}
                    domain (assoc "domain" domain))})))

(defn- admit-assertion!
  ([call type author] (admit-assertion! call type A B author))
  ([call type from to author]
   (call "kb_admit"
         {"piece" {"kind" "relation-assertion"
                   "title" "assertion"
                   "relation" type
                   "from" from
                   "to" to
                   "demiourgos" {"name" author}}})))

(defn- topos-of [r] (get-in r [:body :topos]))

(defn- child-of
  "`kb_fork` answers {:parent :child :alternatives} — the new edition is :child."
  [r] (get-in r [:body :child]))

;; --- §1 identity --------------------------------------------------------------

(deftest two-authors-reach-one-address
  (let [ref  (fixture)
        call (make-caller ref)
        t    (topos-of (admit-type! call "example/ada"))
        a1   (admit-assertion! call t "example/ada")
        a2   (admit-assertion! call t "example/bob")]
    (is (false? (:is-error a1)) (pr-str (:body a1)))
    (is (= (topos-of a1)
           (rel/relation-assertion-topos t A B))
        "the address is the explicit recipe, not the default family's author|payload")
    (is (true? (:is-error a2))
        "the second author is REFUSED as a collision, never given a second address")
    (is (= (topos-of a1) (get-in a2 [:body :cause :collision]))
        "collision-means-present: the refusal names the existing assertion")))

(deftest order-is-part-of-identity
  (let [ref  (fixture)
        call (make-caller ref)
        t    (topos-of (admit-type! call "example/ada"))
        ab   (topos-of (admit-assertion! call t A B "example/ada"))
        ba   (topos-of (admit-assertion! call t B A "example/ada"))]
    (is (not= ab ba) "(A,B) and (B,A) are different statements, so different addresses")))

(deftest a-type-with-an-open-domain-admits-and-dedups
  (let [ref  (fixture)
        call (make-caller ref)
        t1   (admit-type! call "example/ada")
        t2   (admit-type! call "example/bob")]
    (is (false? (:is-error t1)) (pr-str (:body t1)))
    (is (= (topos-of t1) (rel/relation-type-topos "supersedes" nil)))
    (is (true? (:is-error t2)) "the same meaning is one address whoever records it")))

(deftest a-domain-is-part-of-the-type-address
  (let [ref   (fixture)
        call  (make-caller ref)
        open  (topos-of (admit-type! call "x" "mentions" nil))
        bound (topos-of (admit-type! call "x" "mentions" {"from" [{"kind" "person"}]
                                                          "to" [{"kind" "person"}]}))]
    (is (not= open bound) "a constrained meaning is a different meaning")))

;; --- §2 retraction (D4) -------------------------------------------------------

(defn- fork-withdrawn [call parent author]
  (call "kb_fork"
        {"parent" parent
         "piece" {"kind" "relation-assertion"
                  "title" "withdrawal"
                  "relation" (get-in (call "kb_hyle_get" {"topos" parent}) [:body :piece :relation])
                  "from" (get-in (call "kb_hyle_get" {"topos" parent}) [:body :piece :from])
                  "to" (get-in (call "kb_hyle_get" {"topos" parent}) [:body :piece :to])
                  "status" "withdrawn"
                  "reason" "source retracted"
                  "demiourgos" {"name" author}}}))

(deftest an-edition-is-its-own-address-and-never-overwrites-its-parent
  (let [ref  (fixture)
        call (make-caller ref)
        t    (topos-of (admit-type! call "example/ada"))
        s    (topos-of (admit-assertion! call t A B "example/ada"))
        before (get-in (call "kb_hyle_get" {"topos" s}) [:body :piece])
        w    (fork-withdrawn call s "example/bob")
        e    (child-of w)]
    (is (false? (:is-error w)) (pr-str (:body w)))
    (is (not= s e)
        "a fork of an assertion is its own address — the edition rule puts :edition-of in the identity")
    (is (= before (get-in (call "kb_hyle_get" {"topos" s}) [:body :piece]))
        "the parent assertion is untouched by the fork (no in-place overwrite)")
    (is (= s (get-in (call "kb_hyle_get" {"topos" e}) [:body :piece :edition-of])))))

(deftest retraction-is-monotone
  (let [ref  (fixture)
        call (make-caller ref)
        t    (topos-of (admit-type! call "example/ada"))
        s    (topos-of (admit-assertion! call t A B "example/ada"))]
    (testing "active until a descendant withdraws it"
      (is (= {:withdrawn false} (rel/withdrawn-info (:cosmos @ref) s))))
    (let [w (fork-withdrawn call s "example/bob")
          w-topos (child-of w)]
      (is (false? (:is-error w)) (pr-str (:body w)))
      (is (= {:withdrawn true :at w-topos :reason "source retracted"}
             (rel/withdrawn-info (:cosmos @ref) s))
          "the withdrawing edition is named")
      (testing "a LATER non-withdrawn fork cannot un-withdraw it"
        (let [later (call "kb_fork"
                          {"parent" s
                           "piece" {"kind" "relation-assertion"
                                    "title" "note"
                                    "relation" t
                                    "from" A
                                    "to" B
                                    "note" "still asserted"
                                    "demiourgos" {"name" "example/carol"}}})]
          (is (false? (:is-error later)) (pr-str (:body later)))
          (is (= {:withdrawn true :at w-topos :reason "source retracted"}
                 (rel/withdrawn-info (:cosmos @ref) s)))))
      (testing "a descendant OF the withdrawn edition is still withdrawn"
        (let [deeper (fork-withdrawn call w-topos "example/carol")]
          (is (false? (:is-error deeper)) (pr-str (:body deeper)))
          (is (true? (:withdrawn (rel/withdrawn-info (:cosmos @ref) s)))))))))

;; --- the R2 probe (D1) --------------------------------------------------------

(deftest a-fresh-stock-boot-verifies-a-store-with-relation-pieces
  (let [ref  (fixture)
        call (make-caller ref)
        t    (topos-of (admit-type! call "example/ada"))
        s    (topos-of (admit-assertion! call t A B "example/ada"))
        dir  (str (Files/createTempDirectory "kb-rel-test" (make-array FileAttribute 0)))
        path (str dir "/cosmos.edn")]
    (store/save! (edn-store/edn-store path) (:cosmos @ref))
    (testing "the in-process address is the explicit recipe"
      (is (= s (rel/relation-assertion-topos t A B))))
    (testing "a FRESH process with the stock boot path verifies the store"
      (let [{:keys [exit out err]} (sh/sh "bin/cosmos" "verify" "--cosmos" path)]
        (is (zero? exit) (str "exit " exit "\n" out "\n" err))
        (is (re-find #"verified" (str out)) (str out err))))))
