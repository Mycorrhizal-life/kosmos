;; Prep helper for the usertest backend matrix.
;; Builds a target Apeiron backend store from a SOURCE EDN cosmos so the
;; scale sweep can be run against edn / sql / apothiki interchangeably.
;;
;; Usage:
;;   clojure -M -e "(load-file \"usertest/prep_store.clj\") (prep-store \"sql\" \"target/bench/cosmos-1.edn\" \"usertest/scratch-cosmos-1.db\")"
;;
;; Backends: "edn"  -> dst is a file path (.edn)
;;           "sql"  -> dst is a SQLite file (.db); JDBC url jdbc:sqlite:<dst>
;;           "apothiki" -> dst is a directory; one content-addressed block per piece
;;
;; NOTE: this only populates the cosmos store. The noema vector sidecar is
;; produced at runtime by the server's kb_embed and lives beside the store; for
;; a warm semantic run, copy the matching <tier>.edn.noema.edn sidecar next to dst.

(require '[knowledgebase.store :as store]
         '[knowledgebase.store.edn :as edn]
         '[knowledgebase.store.sql :as sql]
         '[knowledgebase.store.apothiki :as apo]
         '[clojure.java.io :as io])

(defn prep-store
  [backend src dst]
  (let [src-cosmos (store/restore (edn/edn-store src))]
    (case backend
      "edn"
      (do (io/make-parents dst) (store/save! (edn/edn-store dst) src-cosmos)
          (println "prepped edn store ->" dst))
      "sql"
      (do (io/make-parents dst) (store/save! (sql/sql-store (str "jdbc:sqlite:" dst)) src-cosmos)
          (println "prepped sql store ->" dst))
      "apothiki"
      (do (.mkdirs (io/file dst)) (store/save! (apo/apothiki-store (io/file dst)) src-cosmos)
          (println "prepped apothiki store ->" dst))
      (throw (ex-info (str "unknown backend " backend) {:backend backend})))))
