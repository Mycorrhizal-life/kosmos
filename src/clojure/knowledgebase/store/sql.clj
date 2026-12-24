(ns knowledgebase.store.sql
  "SQL Apeiron backend: the same block-per-piece layout as Apothiki, sleeping
  in a relational database instead of a directory.

  Two tables only:
    apothiki_block(digest PK, piece)  — one immutable row per piece of hyle;
    apothiki_struct(k PK, v)          — manifest: the side maps
                                        `store.side-maps` declares `:persisted`.

  Snapshot semantics like every backend: save! replaces the whole universe,
  restore reads it back. The DERIVED side maps are rebuilt from the pieces on
  restore, never stored. Any JDBC database works; tested with SQLite."
  (:require [clojure.edn :as edn]
            [knowledgebase.cosmos :as c]
            [knowledgebase.store :as store]
            [knowledgebase.store.cas :as cas]
            [knowledgebase.store.side-maps :as side-maps])
  (:import (java.sql DriverManager)))

(def ^:private schema
  ["CREATE TABLE IF NOT EXISTS apothiki_block (digest TEXT PRIMARY KEY, piece TEXT NOT NULL)"
   "CREATE TABLE IF NOT EXISTS apothiki_struct (k TEXT PRIMARY KEY, v TEXT NOT NULL)"
   ;; R8: CAS generation lives OUTSIDE apothiki_struct because save! replaces
   ;; the struct table wholesale; this table survives snapshots.
   "CREATE TABLE IF NOT EXISTS apothiki_meta (k TEXT PRIMARY KEY, v TEXT NOT NULL)"])

(defn- with-tx
  "Runs `f` inside one transaction: bulk snapshot writes must not pay a disk
  sync per statement (SQLite's default autocommit does exactly that)."
  [^java.sql.Connection conn f]
  (.setAutoCommit conn false)
  (try
    (let [result (f conn)]
      (.commit conn)
      result)
    (catch Exception e
      (.rollback conn)
      (throw e))
    (finally
      (.setAutoCommit conn true))))

(defn- with-conn [url f]
  (with-open [^java.sql.Connection conn (DriverManager/getConnection url)]
    (doseq [ddl schema]
      (with-open [st (.createStatement conn)]
        (.executeUpdate st ddl)))
    (f conn)))

(defn- upsert [conn sql params]
  (with-open [ps (.prepareStatement conn sql)]
    (doseq [[idx p] (map-indexed vector params)]
      (.setObject ps (inc idx) p))
    (.executeUpdate ps)))

(defn- insert-batch!
  "One prepared statement, many parameter sets, executed as a JDBC batch."
  [conn sql rows]
  (with-open [ps (.prepareStatement conn sql)]
    (doseq [row rows]
      (doseq [[idx p] (map-indexed vector row)]
        (.setObject ps (inc idx) p))
      (.addBatch ps))
    (.executeBatch ps)))

(defn- query-pairs [conn sql]
  (with-open [st (.prepareStatement conn sql)
              rs (.executeQuery st)]
    (loop [acc []]
      (if (.next rs)
        (recur (conj acc [(.getString rs 1) (edn/read-string (.getString rs 2))]))
        acc))))

(defrecord SqlStore [url]
  store/UniverseStore
  (save! [_ kosmos]
    (with-conn url
      (fn [conn]
        (with-tx conn
          (fn [tx]
            (with-open [st (.createStatement tx)]
              (.executeUpdate st "DELETE FROM apothiki_block")
              (.executeUpdate st "DELETE FROM apothiki_struct"))
            (insert-batch! tx "INSERT INTO apothiki_block (digest, piece) VALUES (?, ?)"
                           (for [[hex piece] (:hyle kosmos)]
                             [hex (pr-str piece)]))
            (doseq [[k v] (select-keys kosmos (side-maps/persisted-keys))]
              (upsert tx "INSERT INTO apothiki_struct (k, v) VALUES (?, ?)"
                      [(name k) (pr-str v)]))))))
    kosmos)
  (restore [_]
    (with-conn url
      (fn [conn]
        (let [blocks (into {} (query-pairs conn "SELECT digest, piece FROM apothiki_block"))
              struct (update-keys (into {} (query-pairs conn "SELECT k, v FROM apothiki_struct"))
                                  keyword)]
          ;; A fresh database needs no special case: `with-conn` has already run
          ;; the schema DDL, so the SELECTs simply return nothing and the merged
          ;; base shape (`empty-cosmos`) IS the empty universe. Swallowing a
          ;; SQLException here used to turn a locked or corrupt database into a
          ;; silently EMPTY cosmos — the failure shape the side-map contract
          ;; exists to refuse.
          (-> (merge c/empty-cosmos
                     (select-keys struct (side-maps/persisted-keys))
                     {:hyle blocks})
              c/normalize-cosmos
              side-maps/rebuild-derived)))))

  cas/GenerationSource
  (read-generation [_]
    (with-conn url
      (fn [conn]
        (with-open [st (.prepareStatement conn
                                          "SELECT v FROM apothiki_meta WHERE k = 'generation'")]
          (with-open [rs (.executeQuery st)]
            (if (.next rs)
              (try (Long/parseLong (.getString rs 1)) (catch Exception _ 0))
              0))))))
  (write-generation! [_ n]
    (with-conn url
      (fn [conn]
        (upsert conn
                "INSERT INTO apothiki_meta (k, v) VALUES ('generation', ?)
                 ON CONFLICT(k) DO UPDATE SET v = excluded.v"
                [(str n)])))
    n)
  cas/Lockable
  (with-lock [_ f]
    (cas/with-file-lock
      (str (System/getProperty "java.io.tmpdir")
           "/kb-sql-" (Math/abs (.hashCode url)) ".lock")
      f)))

(defn sql-store
  "Apeiron backend over any JDBC URL. Example:
     (sql-store \"jdbc:sqlite:/path/to/cosmos.db\")"
  [url]
  (->SqlStore url))
