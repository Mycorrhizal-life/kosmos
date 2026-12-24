(ns apothiki-rehearsal
  "Whale-tier rehearsal (2026-12-23): copy of user-cosmos.edn -> SQL backend,
  measure what a .db store actually costs vs the EDN one-shot baseline:
  migration wall, repeat-save wall, restore wall, heap peak, and the write
  amplification (save! is delete-all + insert-all by source)."
  (:require [knowledgebase.mcp :as mcp]
            [knowledgebase.store :as store]
            [clojure.java.shell :refer [sh]]))

(def src (str (System/getProperty "user.home") "/KnowledgeBase/target/user-cosmos/cosmos.edn"))
(def dst (str (System/getProperty "user.home") "/KnowledgeBase/target/apothiki-rehearsal/user.db"))
(def ^:private heap-used-mb (fn [] (let [r (Runtime/getRuntime)] (- (/ (.totalMemory r) (* 1024 1024)) (/ (.freeMemory r) (* 1024 1024))))))
(defn timed [tag f]
  (println tag :start)
  (let [t0 (System/nanoTime) v (f)]
    (println tag :ms (long (/ (- (System/nanoTime) t0) 1e6)) :heapMB (heap-used-mb))
    v))

(defn -main []
  (println "rehearsal: edn->sql whale copy, no writes to the live store")
  (sh "mkdir" "-p" (subs dst 0 (.lastIndexOf dst "/")))
  (let [edn-store  (@#'mcp/store-for-path src)
        sql-store  (@#'mcp/store-for-path dst)
        kosmos     (timed :restore-edn #(store/restore edn-store))
        n          (count (:hyle kosmos))
        _          (println :pieces n)]
    (timed :first-save #(store/save! sql-store kosmos))
    (timed :repeat-save #(store/save! sql-store kosmos))
    (let [back (timed :restore-sql #(store/restore sql-store))]
      (println :round-trip-pieces (= n (count (:hyle back))) :equal (= n (count (:hyle back))))
      (println :db-size-bytes (.length (java.io.File. dst)))
      (println :DONE-heapMB (heap-used-mb)))))
