(ns knowledgebase.wal-integration-test
  "R4-M2/M3: WAL wiring through the MCP write path, boot-time replay, and
   checkpoint semantics. Opt-in only: every default-path behavior in the
   legacy suite must stay byte-identical."
  (:require [clojure.edn :as edn]
            [knowledgebase.cosmos :as c]
            [cheshire.core :as json]
            [clojure.test :refer [deftest is]]
            [knowledgebase.mcp :as mcp]
            [knowledgebase.store :as store]
            [knowledgebase.store.edn :as edn-store])
  (:import (java.io File)
           (java.nio.file Files)))

(def ^:private tmpdir
  #(str (Files/createTempDirectory %
                                  (make-array java.nio.file.attribute.FileAttribute 0))))

(defn- fixture
  "Eager server backed by a real EDN snapshot file (saved empty once).
   Returns ref plus the two artifact paths."
  [wal?]
  (let [dir   (tmpdir "kb-wal-it")
        cpath (str dir "/cosmos.edn")
        wpath (str dir "/cosmos.edn.wal.edn")]
    (store/save! (edn-store/edn-store cpath) c/empty-cosmos)
    {:ref   (atom (mcp/build-state {:cosmos-path cpath
                                    :wal        wal?
                                    :wal-max-ops 1000}))
     :cpath cpath
     :wpath wpath}))

(defn- admit!
  [ref id payload]
  (json/parse-string
   (mcp/handle-line ref
                    (json/generate-string
                     {"jsonrpc" "2.0" "id" id "method" "tools/call"
                      "params" {"name" "kb_admit"
                                "arguments" {"piece" {"kind"    "payload"
                                                      "payload" payload}}}}))
   true))

(defn- persist! [ref id]
  (json/parse-string
   (mcp/handle-line ref
                    (json/generate-string
                     {"jsonrpc" "2.0" "id" id "method" "tools/call"
                      "params" {"name" "kb_persist" "arguments" {}}}))
   true))

(defn- rows-of
  [wpath]
  (when (.exists ^File (File. wpath))
    (edn/read-string (str "[" (slurp wpath) "]"))))

(deftest wal-off-default-leaves-no-ledger-and-flushes-snapshots
  (let [{:keys [ref cpath wpath]} (fixture false)
        base-size                 (.length (File. cpath))]
    (admit! ref 1 "legacy eager")
    (is (false? (.exists (File. wpath))) "no ledger without opt-in")
    (is (> (.length (File. cpath)) base-size)
        "default path still rewrites the whole snapshot")))

(deftest wal-on-appends-records-instead-of-snapshots
  (let [{:keys [ref cpath wpath]} (fixture true)
        base-size                 (.length (File. cpath))]
    (let [r1 (admit! ref 1 "first journaled")]
      (is (true? (-> r1 :result :content first :text edn/read-string :persisted))
          "durability still honestly reported"))
    (admit! ref 2 "second journaled")
    (let [rows (rows-of wpath)]
      (is (= 2 (count rows)) "two writes = exactly two ledger rows")
      (is (= [1 2] (mapv :gen rows))
          "generations ride the SAME monotonic counter as optimistic if-match")
      (let [piece (get-in (nth rows 0) [:args :piece])]
        (is (= "first journaled"
               (or (:payload piece) (get piece "payload")))
            "nested args survive verbatim whatever key convention the
             transport handed demiourgia - that is what deterministic
             replay consumes")))
    (is (= base-size (.length (File. cpath)))
        "the whole-universe snapshot stays untouched between checkpoints")))

(deftest kb-persist-checkpoints-snapshot-and-truncates-ledger
  (let [{:keys [ref cpath wpath]} (fixture true)]
    (admit! ref 3 "will be checkpointed")
    (persist! ref 30)
    (is (zero? (count (rows-of wpath))) "ledger drains past its generation")
    (let [restored (store/restore (edn-store/edn-store cpath))]
      (is (= 1 (count (:hyle restored)))
          "snapshot now carries the checkpointed piece"))))

(deftest restart-replays-the-ledger-over-a-stale-snapshot
  (let [{:keys [ref cpath wpath]} (fixture true)]
    (admit! ref 4 "replayed piece one")
    (admit! ref 5 "replayed piece two")
    ;; NO checkpoint: simulate crash by building a brand-new state from disk.
    (let [boot2 (mcp/build-state {:cosmos-path cpath :wal true})]
      (is (= 2 (:version boot2)) "version resumes at max replayed generation")
      (is (= 2 (count (:hyle (:cosmos boot2))))
          "both journaled writes materialize after replay"))))

(deftest torn-ledger-tail-does-not-poison-replay
  (let [{:keys [ref cpath wpath]} (fixture true)]
    (admit! ref 6 "good row")
    (spit wpath "\n{:gen 999 :op :hyle.admit\n" :append true)
    (let [boot2 (mcp/build-state {:cosmos-path cpath :wal true})]
      (is (= 1 (:version boot2)) "only the valid prefix replays")
      (is (= 1 (count (:hyle (:cosmos boot2))))))))

(deftest manual-mode-under-wal-holds-checkpoint-back-until-barrier
  (let [dir   (tmpdir "kb-wal-manual")
        cpath (str dir "/cosmos.edn")
        wpath (str dir "/cosmos.edn.wal.edn")]
    (store/save! (edn-store/edn-store cpath) c/empty-cosmos)
    (let [ref (atom (mcp/build-state {:cosmos-path   cpath
                                      :wal           true
                                      :persist-mode  "manual"}))]
      (admit! ref 7 "manual journaled")
      (is (= 1 (count (rows-of wpath)))
          "the ledger holds durability regardless of mode")
      (persist! ref 70)
      (is (zero? (count (rows-of wpath))) "barrier checkpoints on demand")
      (is (= 1 (count (:hyle (store/restore (edn-store/edn-store cpath)))))))))
