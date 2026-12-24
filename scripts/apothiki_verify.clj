(ns apothiki-verify
  (:require [knowledgebase.store.sql :as sql]
            [knowledgebase.store :as st]))

(defn -main []
  (let [k (st/restore (sql/sql-store "jdbc:sqlite:/home/example/KnowledgeBase/target/apothiki-rehearsal/user.db"))]
    (println :hyle-total (count (:hyle k)))
    (println :cas-pieces (count (filter (fn [[_ v]] (re-find #"cas writer" (pr-str v))) (:hyle k))))
    (println :probe-note (count (filter (fn [[_ v]] (re-find #"rehearsal write probe" (pr-str v))) (:hyle k))))
    (println :generation (:generation k))))
