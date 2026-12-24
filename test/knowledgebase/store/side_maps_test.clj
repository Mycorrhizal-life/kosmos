(ns knowledgebase.store.side-maps-test
  "The side-map contract (`knowledgebase.store.side-maps`).

  WHY this file exists: content addressing covers `:hyle` and nothing covers the
  SIDE MAPS, so a backend that persists only the side maps it remembers drops the
  rest in silence — the piece set stays intact and provable while provenance,
  grant chains or an index quietly vanish. `store/apothiki` and `store/sql` did
  exactly that for `:koine`, `:authority` and `:spans` (measured before the fix
  below; the same loss class `store/enfilade.clj:200-215` records from E7's
  promotion).

  Two guards, with the reach each one has:

    1. `undeclared` — AUTOMATIC for anything added to `c/empty-cosmos` (that map's
       keys are a fixture here), and for the side maps the core's own producers
       put on a cosmos (the fixture below). A NEW OPTIONAL side map whose producer
       is not exercised here must be added to BOTH the declaration and this file —
       the test that simulates one is `the-guard-has-teeth`.
    2. `lost-side-maps` — AUTOMATIC for every `:persisted` declaration: the round
       trip below iterates the declaration, not a hand-written list, so declaring
       a side map `:persisted` and forgetting it in a backend is a RED test."
  (:require [clojure.test :refer [deftest is testing]]
            [knowledgebase.cosmos :as c]
            [knowledgebase.dispatch :as d]
            [knowledgebase.grant :as grant]
            [knowledgebase.koine :as koine]
            [knowledgebase.span :as span]
            [knowledgebase.store :as store]
            [knowledgebase.store.apothiki :as apothiki]
            [knowledgebase.store.edn :as edn]
            [knowledgebase.store.side-maps :as sm]
            [knowledgebase.store.sql :as sql])
  (:import (java.nio.file Files)))

(defn- tmp-dir
  ([] (tmp-dir "kb-side-maps"))
  ([prefix]
   (str (Files/createTempDirectory prefix (make-array java.nio.file.attribute.FileAttribute 0)))))

(def ^:private backends
  "Every DURABLE backend, made fresh per test. (Kubo is absent on purpose: it is
  the same whole-value codec as EDN over RPC, and its round trip needs a node —
  `store/kubo.clj` saves and restores `(pr-str kosmos)`, so every side map
  survives by construction.)"
  {"memory"          (fn [] (store/memory-store))
   "edn-file"        (fn [] (edn/edn-store (str (tmp-dir "kb-sm-edn") "/cosmos.edn")))
   "apothiki-blocks" (fn [] (apothiki/apothiki-store (tmp-dir "kb-sm-apo")))
   "sql-sqlite"      (fn [] (sql/sql-store (str "jdbc:sqlite:" (tmp-dir "kb-sm-sql") "/cosmos.db")))})

(defn- rich-cosmos
  "A cosmos carrying EVERY side map, each built by the core's OWN producer —
  never by a hand-written `assoc`, or the fixture would test the declaration
  against itself:

    :by-author        <- `c/birth` (admit's demiourgos index)
    :ekdosis-children <- `c/fork` (the derived inverse of `:edition-of`)
    :links-fwd/back   <- `c/link` (one authored assertion, both ends)
    :authority        <- `grant/record-authority` (P2's write provenance)
    :koine            <- `koine/project-window` (F2b's fetch provenance)
    :spans            <- `c/admit` of a span piece (the link path's materialization)"
  []
  (let [p1 {:kind :payload :payload "testo originale" :demiourgos {:name "gabibbo"}}
        p2 {:kind :payload :payload "testo variato" :demiourgos {:name "ceccherini"}}
        ;; a piece that is NOT local: the koine window admits it at its bare
        ;; topos. It must be distinct from p2 — admitting a DIFFERENT piece at a
        ;; topos that already exists overwrites it silently (`c/admit` is an
        ;; assoc-in), which is how this fixture first clobbered its own edition.
        p3 {:kind :payload :payload "remoto" :demiourgos {:name "maker-remoto"}}
        t1 (d/topos-of {} p1)
        t2 (d/topos-of {} p2)
        t3 (d/topos-of {} p3)
        base (-> c/empty-cosmos
                 (c/birth t1 p1)
                 (c/fork t1 t2 p2)
                 (c/link t1 t2)
                 (grant/record-authority ["grant-topos"] #{t1})
                 (koine/project-window
                  {:status :ok
                   :result {:root "kosmos:aaaa:bbbb"
                            :requester :anonymous
                            :pieces    {t3 p3}
                            :metadata  {}
                            :links     {}
                            :provenance {t3 {:from "aaaa"}}
                            :refusals  {}
                            :stats     {}}}))
        st (span/span-topos-of base t1 0 5)]
    (c/admit base st (span/span-piece t1 0 5))))

(defn- report
  "A one-line, paste-ready statement of what each backend lost."
  [label before after]
  (let [lost (sm/lost-side-maps before after)]
    (format "%-16s keys=%-2d lost=%s"
            label
            (count (keys after))
            (if (empty? lost) "none" (pr-str lost)))))

(deftest every-persisted-side-map-survives-every-backend
  (let [k (rich-cosmos)]
    (testing "the fixture really carries every declared side map"
      (is (empty? (sm/undeclared k)) (pr-str (sm/undeclared k)))
      (is (= (sm/persisted-keys) (into #{} (filter #(contains? k %)) (sm/persisted-keys)))
          "every :persisted side map is present in the fixture"))
    (doseq [[label make] backends]
      (testing (str "backend: " label)
        (let [store' (make)]
          (store/save! store' k)
          (let [back (store/restore store')
                lost (sm/lost-side-maps k back)]
            (is (empty? lost)
                (str "side map(s) dropped by " label ": " (pr-str lost)
                     " — " (report label k back)))
            (testing "and the whole value round-trips"
              (is (= k back)))))))))

(deftest the-declaration-covers-what-empty-cosmos-declares
  ;; `empty-cosmos` is the core's own statement of the BASE shape: a side map
  ;; added there is caught here with no fixture to remember.
  (is (= #{} (sm/undeclared c/empty-cosmos))
      (str "c/empty-cosmos carries undeclared side map(s): "
           (pr-str (sm/undeclared c/empty-cosmos)))))

(deftest the-guard-has-teeth
  ;; Teeth 1: a side map the declaration does not know is REPORTED — i.e. the
  ;; day someone `(assoc kosmos :future-map …)` in the core, this fails until the
  ;; declaration says what a backend owes it.
  (testing "an undeclared side map is caught"
    (is (= #{:future-side-map}
           (sm/undeclared (assoc (rich-cosmos) :future-side-map {})))))
  ;; Teeth 2: declaring a side map `:persisted` (or classing a live one wrong)
  ;; and NOT persisting it is caught — the detector works on any pair, not only
  ;; on the backends above.
  (testing "a declared side map that a write path dropped is caught"
    (let [k (rich-cosmos)
          forgetful (dissoc k :koine)]
      (is (= #{:koine} (sm/lost-side-maps k forgetful)))
      (is (= #{:authority} (sm/lost-side-maps k (dissoc k :authority))))
      (testing "and a CHANGED value counts, not only a missing key"
        (is (= #{:by-author}
               (sm/lost-side-maps k (assoc k :by-author {"nessuno" #{}}))))))))

(deftest spans-and-editions-are-rebuilt-not-persisted
  (let [k (rich-cosmos)
        dir (tmp-dir "kb-sm-rebuild")
        store' (apothiki/apothiki-store dir)]
    (store/save! store' k)
    (testing "the manifest does NOT carry a derived index"
      (let [manifest (slurp (str dir "/manifest.edn"))]
        (is (not (.contains manifest ":spans")))
        (is (not (.contains manifest ":ekdosis-children")))))
    (testing "both are rebuilt from the pieces, so the answers survive"
      (let [back (store/restore store')]
        (is (= (c/spans-of k (first (keys (:spans k)))) (c/spans-of back (first (keys (:spans k))))))
        (is (= (c/alternatives-of k (first (keys (:ekdosis-children k))))
               (c/alternatives-of back (first (keys (:ekdosis-children k))))))))))
