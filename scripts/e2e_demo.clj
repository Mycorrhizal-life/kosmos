(ns e2e-demo
  "Realistic end-to-end exercise of the whole framework, as one story:

    gabibbo writes a small book; ceccherini forks a chapter (divergent
    ekdosis), quotes it (methexis), links his notes back; the universe is
    persisted to EDN, SQLite and Apothiki blocks and restored from each;
    finally an 'agent' connects over MCP-HTTP and reads the documents.

  Run — `scripts/` is NOT on the classpath, so the demo is load-file'd (the same form
  README.md and docs/GUIDE.md give):

    clojure -M -e '(load-file \"scripts/e2e_demo.clj\") ((resolve (quote e2e-demo/-main)))'"
  (:require [cheshire.core :as json]
            [clojure.java.io :as io]
            [clojure.edn :as edn]
            [clojure.string :as str]
            [knowledgebase.cosmos :as c]
            [knowledgebase.syntagma :as sy]
            [knowledgebase.store :as store]
            [knowledgebase.store.apothiki :as apothiki]
            [knowledgebase.store.edn :as edn-store]
            [knowledgebase.store.sql :as sql]
            [knowledgebase.facade :as facade]
            [knowledgebase.topos :as topos]
            [knowledgebase.transport.http :as transport])
  (:import (java.net HttpURLConnection URL)))

(def ^:private ^:dynamic *results* (atom []))

(defn- check! [label ok? & detail]
  (swap! *results* conj [label (boolean ok?) (when-not ok? (apply str detail))])
  (println (str "  [" (if ok? "OK" "FAIL") "] " label))
  (when (and ok? (seq detail))
    (println (str "      -> " (apply str detail))))
  (when-not ok?
    (println (str "      -> " (apply str detail))))
  ok?)

(defn- section [t] (println (str "\n== " t " ==")))

(defn- hex->topos [s] (topos/of s))

(defn- tmp-path [name]
  (let [dir (io/file (System/getProperty "java.io.tmpdir") "kb-e2e")]
    (.mkdirs dir)
    (.getAbsolutePath (io/file dir name))))

;; --- The story -----------------------------------------------------------------

(defn author-the-universe []
  (section "1. Authoring")
  (println "  gabibbo scrive 'Principia'; ceccherini cita e variamenta.")
  (let [gab  {:name "gabibbo"}
        cec  {:name "ceccherini"}
        ch1  (hex->topos "capitolo-uno")
        ch2  (hex->topos "capitolo-due")
        ch3  (hex->topos "capitolo-tre")

        k1   (c/birth c/empty-cosmos ch1
                      {:kind :payload :payload "Il cosmo e un grande archivio."
                       :demiourgos gab})
        k2   (c/admit k1 ch2 {:kind :payload :payload "Ogni citazione ricorda la sua origine."
                              :demiourgos gab})
        k3   (c/admit k2 ch3 {:kind :payload :payload "Il documento e un percorso, non una copia."
                              :demiourgos gab})

        ;; ceccherini forks chapter two: undecided alternatives coexist
        alt  (hex->topos "capitolo-due-variante")
        k4   (c/fork k3 ch2 alt
                     {:kind :payload :payload "Ogni citazione paga il suo debito."
                      :demiourgos cec})

        ;; cross-links: chapter one <-> its variant's origin
        k5   (c/link k4 ch1 ch2)

        ;; the book itself
        k6   (sy/compose k5 "Principia" "gabibbo" [ch1 ch2 ch3])

        ;; anthology: ceccherini PARTICIPATES in chapter one instead of copying
        m1    (c/methexis k6 ch1)
        ant   (sy/compose m1 "Antologia" "ceccherini"
                          [(c/methexis-topos ch1) ch3])
        rendered (mapv (comp :payload :piece)
                       (sy/render-syntagma ant
                                           (sy/syntagma-topos "Antologia" "ceccherini")))
        expected ["Il cosmo e un grande archivio."
                  "Il documento e un percorso, non una copia."]]
    (check! "universe holds 5 pieces (3 chapters + variant + methexis)"
            (= 5 (count (c/all-hyle k6))))
    (check! "two alternatives under chapter-two"
            (= #{alt} (c/alternatives-of k6 ch2)))
    (check! "anthology renders through methexis to origins"
            (= expected rendered)
            "expected " (pr-str expected) " got " (pr-str rendered))
    k6))

(defn persist-and-verify [kosmos]
  (section "2. Persistence across three Apeiron backends")
  (let [edn-s   (edn-store/edn-store (tmp-path "cosmos.edn"))
        sql-s   (sql/sql-store (str "jdbc:sqlite:" (tmp-path "cosmos.db")))
        apo-s   (apothiki/apothiki-store (tmp-path "blocks"))
        stores  {"EDN file" edn-s "SQLite" sql-s "Apothiki blocks" apo-s}]
    (doseq [[nm s] stores]
      (store/save! s kosmos))
    (doseq [[nm s] stores]
      (check! (str nm ": restores byte-equal universe")
              (= kosmos (store/restore s))))
    (check! "EDN snapshot is human-readable"
            (.contains (slurp (tmp-path "cosmos.edn")) ":hyle"))
    kosmos))

(defn agent-session [kosmos]
  (section "3. Agent session over MCP-HTTP")
  (let [server (transport/serve-mcp! (atom {:cosmos kosmos :noema {}}) 0 "/mcp")
        port   (.getPort (.getAddress server))
        url    (str "http://localhost:" port "/mcp")
        post   (fn [msg]
                 (let [conn (doto ^HttpURLConnection (.openConnection (URL. url))
                              (.setRequestMethod "POST") (.setDoOutput true))]
                   (try
                     (doto (.getOutputStream conn)
                       (.write (.getBytes (json/generate-string msg)))
                       (.close))
                     {:status (.getResponseCode conn)
                      :body   (when (pos? (.getContentLength conn))
                                (json/parse-string ^String (slurp (.getInputStream conn)) true))}
                     (finally (.disconnect conn)))))
        ch1    (hex->topos "capitolo-uno")]
    (try
      ;; handshake
      (let [{:keys [body]} (post {"jsonrpc" "2.0" "id" 1 "method" "initialize"})]
        (check! "agent handshake accepted"
                (= "knowledgebase" (-> body :result :serverInfo :name))))
      ;; tool catalogue
      (let [{:keys [body]} (post {"jsonrpc" "2.0" "id" 2 "method" "tools/list"})
            n     (count (-> body :result :tools))]
        ;; The count is the catalogue in `knowledgebase.mcp` — 27 since the
        ;; address/relation collapse (d7e7b18 retired `kb_span`, folding it into
        ;; `kb_transclude`). Kept as a LITERAL on purpose: comparing the advertised
        ;; list to that same vector would be a tautology and could never go red, and
        ;; the whole point is to catch a tool disappearing by accident.
        (check! "27 tools advertised" (= 27 n) (str "advertised: " n)))
      ;; read a whole document in one call
      (let [{:keys [body]} (post {"jsonrpc" "2.0" "id" 3 "method" "tools/call"
                                  "params" {"name"    "kb_syntagma_render"
                                            "arguments" {"topos" (sy/syntagma-topos "Principia" "gabibbo")}}})
            text  (-> body :result :content first :text)
            refs  (mapv #(-> % :piece :payload) (edn/read-string text))]
        (check! "agent reads Principia in one call"
                (= ["Il cosmo e un grande archivio."
                    "Ogni citazione ricorda la sua origine."
                    "Il documento e un percorso, non una copia."]
                   refs)))
      ;; provenance query
      (let [{:keys [body]} (post {"jsonrpc" "2.0" "id" 4 "method" "tools/call"
                                  "params" {"name"    "kb_by_author"
                                            "arguments" {"name" "gabibbo"}}})]
        (let [ans (-> body :result :content first :text edn/read-string)]
          ;; `kb_by_author` answers a WINDOW, not a bare vector: {:topoi :total
          ;; :offset}. The claim this check makes is that the INDEX answers with the
          ;; fixture's four pieces by `gabibbo`, so it reads `:total` — the index's
          ;; count for that author. Counting `:topoi` would also be 4 here only
          ;; because the default window (200) exceeds the fixture, which makes it a
          ;; check about the window that happens to pass.
          (check! "provenance index answers agents"
                  (= 4 (:total ans))
                  (str "total: " (:total ans) " topoi in window: " (count (:topoi ans))))))
      (finally
        (.stop server 0)))))

(defn -main []
  (reset! *results* [])
  (println "\nKnowledgeBase end-to-end demonstration\n======================================")
  (let [k (author-the-universe)]
    (persist-and-verify k)
    (agent-session k))
  ;; THE TALLY ITSELF USED TO LIE: it counted PASSES as `total` and printed
  ;; `(- passes fails) "/" passes`, so nine passing checks with two failures read
  ;; "7/9" — a numerator and a denominator both wrong, and the number the README and
  ;; the UAT runbook were quoting. A run now reports passes over CHECKS.
  (let [results @*results*
        checks  (count results)
        passes  (count (filter second results))
        fails   (- checks passes)]
    (println (str "\n==== " passes "/" checks " checks passed ====\n"))
    (when (pos? fails)
      (System/exit 1))))

(comment)
