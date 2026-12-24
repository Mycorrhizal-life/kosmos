(ns knowledgebase.session-test
  "`knowledgebase.store.session` — the durability discipline, tested over an
  in-memory state and a temp-dir EDN store. Plain results only: MCP framing is
  the surface's job."
  (:require [clojure.test :refer [deftest is testing]]
            [clojure.string :as str]
            [knowledgebase.cosmos :as c]
            [knowledgebase.store.edn :as edn]
            [knowledgebase.store.session :as session])
  (:import (java.io File)))

(def ^:private a-piece
  {:kind "block" :payload "x" :demiourgos {:name "ada"}})

(defn- temp-edn-store
  "An EDN store at a path that does NOT exist yet (restore => empty cosmos)."
  []
  (let [f (File/createTempFile "a2-session" ".edn")]
    (.delete f)
    (.deleteOnExit f)
    (edn/edn-store (.getPath f))))

(deftest a-write-applies-version-and-reports-session-only
  ;; No store configured: the write lands in session memory, version bumps, and
  ;; the response carries NO :persisted key — exactly the shape the MCP surface
  ;; has always produced for a session-only server.
  (let [ref (atom {:cosmos c/empty-cosmos :version 0 :persist-mode "manual"})
        r   (session/apply-write! ref {:op :hyle.admit
                                       :arguments {:piece a-piece}})]
    (is (= :ok (:status r)))
    (is (= 1 (:version @ref)) "the session counter bumps")
    (is (not (contains? r :version)) "but a session-only result has never carried it")
    (is (not (contains? r :persisted)) "session-only has never claimed persistence")
    (is (= 1 (count (:hyle (:cosmos @ref)))))
    (is (= "x" (:payload (c/hyle-at (:cosmos @ref) (get-in r [:result :topos])))))))

(deftest a-stale-if-match-refuses-and-never-lands
  (let [ref    (atom {:cosmos c/empty-cosmos :version 7 :persist-mode "manual"})
        before (:cosmos @ref)
        r      (session/apply-write! ref {:op :hyle.admit
                                          :arguments {:if-match 3 :piece a-piece}})]
    (is (= {:conflict {:expected 3 :actual 7}} (:cause r)))
    (is (= 7 (:version r)))
    (is (= 7 (:version @ref)) "a refused write never bumps the counter")
    (is (identical? before (:cosmos @ref)) "and never lands")
    (is (zero? (count (:hyle (:cosmos @ref)))))))

(deftest manual-mode-queues-and-the-barrier-flushes
  (let [st  (temp-edn-store)
        ref (atom {:cosmos c/empty-cosmos :version 0 :store st
                   :persist-mode "manual"})
        r   (session/apply-write! ref {:op :hyle.admit
                                       :arguments {:piece a-piece}})]
    (testing "manual mode reports :persisted false and queues the dirty cosmos"
      (is (= :ok (:status r)))
      (is (false? (:persisted r)))
      (is (= 1 (:version r)))
      (is (some? (:dirty-cosmos @ref))))
    (testing "the explicit barrier persists and clears the queue"
      (is (true? (session/flush-pending! ref)))
      (is (nil? (:dirty-cosmos @ref)))
      (is (.exists (File. (.path st)))))))

(deftest eager-mode-flushes-inside-the-write
  (let [st  (temp-edn-store)
        ref (atom {:cosmos c/empty-cosmos :version 0 :store st
                   :persist-mode "eager"})
        r   (session/apply-write! ref {:op :hyle.admit
                                       :arguments {:piece a-piece}})]
    (is (= :ok (:status r)))
    (is (true? (:persisted r)))
    (is (= 1 (:version r)))
    (is (.exists (File. (.path st))))
    (is (nil? (:dirty-cosmos @ref)))))

(deftest a-granted-writes-ledger-row-carries-its-chain
  (is (= {:op :hyle.admit :args {:piece a-piece}}
         (session/ledger-row :hyle.admit {:piece a-piece} nil))
      "an ungranted row is unchanged")
  (let [chain {:actor "ada" :authority "tg" :verb :write}]
    (is (= chain (:authority (session/ledger-row :hyle.admit {} chain))))))

(deftest write-subjects-are-the-records-the-op-named
  (let [ref (atom {:cosmos c/empty-cosmos :version 0})
        r   (session/apply-write! ref {:op :hyle.admit
                                       :arguments {:piece a-piece}})
        t   (get-in r [:result :topos])]
    (is (= #{t} (session/write-subjects :hyle.admit (:result r))))
    (is (= #{} (session/write-subjects :hyle.admit {})))
    (is (= #{} (session/write-subjects :cosmos.export {:topos t}))
        "an export produces no record to file under")))

(deftest the-barrier-says-what-it-wrote-and-who-wrote-it
  (testing "F51 (docs/DOGFOOD.md): a barriered write must be ATTRIBUTABLE afterwards.
            An unattributed write of the derived store took six seats 25 minutes to
            exclude themselves from, with artifacts, because nothing recorded the act."
    (let [st  (temp-edn-store)
          ref (atom {:cosmos c/empty-cosmos :version 0 :store st
                     :env {"OPENRIG_SESSION_NAME" "test-seat@rig"}
                     :noema {:model "bge-small-en-v1.5@test"
                             :vectors {"bge-small-en-v1.5@test"
                                       {"a" [0.0 1.0] "b" [1.0 0.0]}}}})
          err (java.io.StringWriter.)
          r   (binding [*err* err] (session/barrier! ref))
          lines (str/split-lines (str err))
          line  (first (filter #(str/includes? % "kb: persist") lines))]
      (is (= {:status :ok :persisted true} r))
      (is (some? line) (str "expected ONE persist line, got: " (pr-str lines)))
      (testing "it names the model, the slot count and the process identity"
        (is (str/includes? line "model=bge-small-en-v1.5@test"))
        (is (str/includes? line "slots=2"))
        (is (str/includes? line "pid="))
        (is (str/includes? line "at=")))
      (testing "the SEAT, not only the pid: a pid is cold by the time anyone reads the log"
        (is (str/includes? line "session=test-seat@rig")))
      (testing "which STORE and whether it CHANGED: a shared tier serves several cosmoi,
                and a no-op barrier must be legible as one"
        (is (str/includes? line "cosmos=none")
            "no sidecar configured in this state")
        (is (str/includes? line "appended=0")
            "a memory tier appends nothing to disk"))
      (testing "ONE line per barrier, not one per piece"
        (is (= 1 (count (filter #(str/includes? % "kb: persist") lines))))))))

(deftest the-barrier-names-no-seat-it-cannot-see
  (testing "an environment with no OPENRIG_SESSION_NAME prints session=unknown — never a guess"
    (let [st  (temp-edn-store)
          ref (atom {:cosmos c/empty-cosmos :version 0 :store st
                     :env {} })
          err (java.io.StringWriter.)]
      (binding [*err* err] (session/barrier! ref))
      (is (str/includes? (str err) "session=unknown")
          (str "got: " (pr-str (str err)))))))

(deftest the-barrier-refuses-when-neither-layer-is-configured
  (let [ref (atom {:cosmos c/empty-cosmos :version 0})]
    (is (= {:status :error
            :cause  :no-store-configured
            :hint   "set KB_COSMOS to back this server with a store"}
           (session/barrier! ref))))
  (testing "a configured store makes the one barrier succeed"
    (let [st  (temp-edn-store)
          ref (atom {:cosmos c/empty-cosmos :version 0 :store st})]
      (is (= {:status :ok :persisted true} (session/barrier! ref)))
      (is (.exists (File. (.path st)))))))
