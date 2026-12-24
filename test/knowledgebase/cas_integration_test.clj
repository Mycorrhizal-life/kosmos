(ns knowledgebase.cas-integration-test
  "R8 slice 2: the MCP write path uses the store's CAS generation, so two
  server processes over one cosmos cannot both commit a stale snapshot."
  (:require [cheshire.core :as json]
            [clojure.edn :as edn]
            [clojure.test :refer [deftest is testing]]
            [knowledgebase.cosmos :as c]
            [knowledgebase.mcp :as mcp]
            [knowledgebase.store :as store]
            [knowledgebase.store.journal :as jw]
            [knowledgebase.topos :as topos]))

(defn- tmp-path []
  (str (System/getProperty "java.io.tmpdir")
       "/kb-cas-int-" (System/nanoTime) ".edn"))

(defn- call [ref name args]
  (let [res (json/parse-string
             (mcp/handle-line ref (json/generate-string
                                   {"jsonrpc" "2.0" "id" 1 "method" "tools/call"
                                    "params" {"name" name "arguments" args}}))
             true)
        result (:result res)]
    {:is-error (:isError result)
     :body     (edn/read-string (-> result :content first :text))}))

(defn- admit
  ([ref payload] (admit ref payload nil))
  ([ref payload extra]
   (call ref "kb_admit"
         (merge {"piece" {"kind" "payload" "payload" payload
                          "demiourgos" {"name" "writer"}}}
                extra))))

(deftest stale-writer-conflicts-across-server-states
  (let [path (tmp-path)
        s1   (atom (mcp/build-state {:cosmos-path path :cas true}))
        a    (admit s1 "primo")
        ta   (-> a :body :topos)
        _    (is (false? (:is-error a)))
        _    (is (= 1 (:version (:body a))))
        ;; s2 and s3 both boot from generation 1
        s2   (atom (mcp/build-state {:cosmos-path path :cas true}))
        s3   (atom (mcp/build-state {:cosmos-path path :cas true}))
        b    (admit s2 "secondo")
        tb   (-> b :body :topos)
        c    (admit s3 "terzo")
        tc   (-> c :body :topos)]
    (is (false? (:is-error b)))
    (is (= 2 (:version (:body b))))
    (is (true? (:is-error c)) "stale writer refused")
    (is (= {:expected 1 :actual 2} (-> c :body :cause :conflict)))
    (let [k (store/restore (:store @s3))]
      (is (some? (c/hyle-at k ta)))
      (is (some? (c/hyle-at k tb)))
      (is (nil? (c/hyle-at k tc)) "the refused write never landed"))))

(deftest if-match-reflects-the-store-generation
  (let [path (tmp-path)
        s1   (atom (mcp/build-state {:cosmos-path path :cas true}))
        _    (admit s1 "primo")
        s2   (atom (mcp/build-state {:cosmos-path path :cas true}))
        s3   (atom (mcp/build-state {:cosmos-path path :cas true}))
        _    (admit s2 "secondo")
        ;; s3 still thinks version is 1; if-match 1 passes locally, then the
        ;; store generation (2) refuses it
        c    (admit s3 "terzo" {"if-match" 1})]
    (is (true? (:is-error c)))
    (is (= {:expected 1 :actual 2} (-> c :body :cause :conflict)))))

(deftest char-aznable-refuses-a-stale-writer
  ;; CAS + WAL = CharAznable: the journal append is CAS-checked, so a stale
  ;; writer cannot slip a record into the ledger.
  (let [path (tmp-path)
        s1   (atom (mcp/build-state {:cosmos-path path :cas true :wal true}))
        a    (admit s1 "primo")
        ta   (-> a :body :topos)
        _    (is (false? (:is-error a)))
        _    (is (= 1 (:version (:body a))))
        s2   (atom (mcp/build-state {:cosmos-path path :cas true :wal true}))
        s3   (atom (mcp/build-state {:cosmos-path path :cas true :wal true}))
        b    (admit s2 "secondo")
        tb   (-> b :body :topos)
        c    (admit s3 "terzo")
        tc   (-> c :body :topos)]
    (is (false? (:is-error b)))
    (is (= 2 (:version (:body b))))
    (is (true? (:is-error c)) "stale journal writer refused")
    (is (= {:expected 1 :actual 2} (-> c :body :cause :conflict)))
    ;; the ledger holds exactly the two committed records
    (is (= 2 (count (jw/journal-tail (:store @s3)))))
    ;; s3 is stale by construction: it knows A, not the B committed after boot
    (is (some? (c/hyle-at (:cosmos @s3) ta)))
    (is (nil? (c/hyle-at (:cosmos @s3) tb)))
    (is (nil? (c/hyle-at (:cosmos @s3) tc)) "the refused write never landed")
    ;; a fresh boot replays both committed records
    (let [s4 (atom (mcp/build-state {:cosmos-path path :cas true :wal true}))]
      (is (some? (c/hyle-at (:cosmos @s4) ta)))
      (is (some? (c/hyle-at (:cosmos @s4) tb))))))

(deftest a-fresh-state-writes-after-reloading-the-generation
  (let [path (tmp-path)
        s1   (atom (mcp/build-state {:cosmos-path path :cas true}))
        _    (admit s1 "primo")
        s2   (atom (mcp/build-state {:cosmos-path path :cas true}))
        b    (admit s2 "secondo")
        tb   (-> b :body :topos)]
    (is (false? (:is-error b)))
    (is (= 2 (:version (:body b))))
    (is (some? (c/hyle-at (store/restore (:store @s2)) tb)))))

(deftest kb-persist-barrier-keeps-the-sessions-version-current
  ;; Reproduced 2026-12-20 (row 68d786c2): with KB_CAS on, a kb_persist barrier advanced the store generation
  ;; but left the session's :version stale, so the NEXT write in the SAME session was refused
  ;; {:conflict {:expected G :actual G+1}}. A barrier is a CAS write and must adopt the new generation.
  (let [path (tmp-path)
        s1   (atom (mcp/build-state {:cosmos-path path :cas true}))
        a    (admit s1 "primo")
        _    (is (false? (:is-error a)) (pr-str (:body a)))
        v0   (:version @s1)
        p    (call s1 "kb_persist" {})
        _    (is (false? (:is-error p)) (pr-str (:body p)))
        _    (is (> (:version @s1) v0) "the barrier advanced the generation AND the session adopted it")
        b    (admit s1 "secondo")]
    (is (false? (:is-error b)) (pr-str (:body b)))
    (is (some? (-> b :body :topos)) "the next write in the same session succeeds")))
