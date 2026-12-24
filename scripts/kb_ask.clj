(ns kb-ask
  "One question in, one cited answer out — a THIN CLIENT of the MCP surface.

  Attribution used to live HERE: a headers-only kb_page crawl of the whole
  universe plus one kb_cite/links_from/hyle_get per document to find out which
  DOCUMENT a hit came from — 297–412 ms at 3.3–4.5k hyle and **9,140 ms at
  11,359 hyle** (docs/DOGFOOD.md F5). It is now the `kb_ask` TOOL, so any MCP
  client gets ranked hits with citations in ONE call, not just a Clojure driver;
  this script builds the same server state the stdio server wires, sends one
  `tools/call` over `handle-line`, and prints what came back. There is no crawl,
  no citation bookkeeping and no second implementation of either.

  No backend probe either: the TOOL reports its own state (`:degraded`, `:cause`
  and, when an in-process model is advertised, a `:hint` naming the id to pin) —
  and a probe of the Ollama endpoint alone would MISreport a server that serves
  the bundled backend in-process (the mistake docs/DOGFOOD.md F12 records).

  Usage (scripts/ is NOT on the classpath):

    KB_COSMOS=target/kb-dogfood/cosmos.edn \\
      clojure -M -e '(load-file \\\"scripts/kb_ask.clj\\\") ((resolve (quote kb-ask/-main)) \\\"what are the five koine budgets\\\")'

  Flags:
    --mode lexical|semantic|hybrid   default lexical
    --model <pinned-id>              pin the embedding model (kb_stats :models lists them)
    --limit N                        hits to print (default 5; the tool caps at 50)
    --cosmos <path>                  cosmos to read (default $KB_COSMOS, else
                                     target/kb-dogfood/cosmos.edn)
    --edn                            the tool's payload as EDN, on stdout

  Exit codes: 0 an answer came back (even when the semantic leg degraded),
  1 the tool refused, 2 usage error."
  (:require [cheshire.core :as json]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [knowledgebase.mcp :as mcp])
  (:import (java.io File)))

(def default-cosmos "target/kb-dogfood/cosmos.edn")
(def ^:private preview-width 240)

;; --- the one call --------------------------------------------------------------

(defn- ask
  "ONE tools/call of `kb_ask` over `handle-line` — the same entry point the stdio
  server and the HTTP adapter use. Returns {:payload <decoded> :is-error bool
  :ms double}."
  [ref {:keys [question mode limit model]}]
  (let [args (cond-> {"query" question}
               (some? mode)  (assoc "mode" mode)
               (some? limit) (assoc "limit" limit)
               (some? model) (assoc "model" model))
        line (json/generate-string {"jsonrpc" "2.0" "id" 1 "method" "tools/call"
                                    "params" {"name" "kb_ask" "arguments" args}})
        t0   (System/nanoTime)
        resp (json/parse-string (mcp/handle-line ref line) true)
        res  (:result resp)]
    {:is-error (boolean (:isError res))
     :ms       (/ (- (System/nanoTime) t0) 1e6)
     :payload  (when res (edn/read-string (get-in res [:content 0 :text])))})) 

;; --- the report ----------------------------------------------------------------

(defn- clip [s n]
  (let [s (str/replace (str s) #"\s+" " ")]
    (if (> (count s) n) (str (subs s 0 n) " …") s)))

(defn- preview
  "The hit's readable text. The three modes return three shapes (lexical and
  hybrid carry a `:snippet` window, semantic carries the whole `:text` and no
  meta), so one reader handles all of them."
  [h]
  (clip (or (:snippet h) (:text h) "") (if (:snippet h) preview-width (* 4 preview-width))))

(defn- brief [topos] (subs (str topos) 0 12))

(defn- print-citations [h]
  (doseq [c (:citations h)]
    (println (str "     cite: " (or (:uri c) "<no source record>")
                  (when (:title c) (str " — " (:title c)))
                  (when (= :document (:role c)) " (the document itself)")
                  (when (= :provenance (:role c)) " (its source record)")
                  (when (:participation c) (str " — participation #" (:participation c)))
                  " [" (brief (:document c)) "]"))))

(defn- print-report [{:keys [payload is-error ms]} question]
  (if is-error
    (do (println (str "kb_ask refused: " (pr-str (:cause payload))))
        (System/exit 1))
    (let [{:keys [hits degraded cause hint indexing attribution]} payload]
      (println (str "kb_ask — " (pr-str question)))
      (println (str "  mode      " (:mode payload) " · limit " (:limit payload)
                    (when (:model payload) (str " · model " (:model payload)))))
      (when degraded
        (println (str "  DEGRADED  the product degraded this search to lexical: " (pr-str cause))))
      (when hint (println (str "  HINT      " hint)))
      (when indexing (println (str "  INDEXING  partial vector coverage: " (pr-str indexing))))
      (println (str "  attribution " (if (:rebuilt attribution) "built" "cached")
                    " in " (format "%.1f ms" (double (or (:ms attribution) 0.0)))
                    " · " (:documents attribution) " documents · "
                    (:members attribution) " participations · one MCP call in "
                    (format "%.0f ms" ms)))
      (println (str "  hits      " (count hits)))
      (println)
      (if (empty? hits)
        (println "  no hits")
        (doseq [[i h] (map-indexed vector hits)]
          (println (str "  " (inc i) ". " (format "%.4f" (double (or (:score h) 0.0)))
                        "  " (brief (:topos h)) "  " (name (or (:kind h) :piece))))
          (println (str "     " (preview h)))
          (print-citations h)
          (println)))
      (println (str "  " (count hits) " hit(s); attribution in the same call")))))

;; --- CLI -----------------------------------------------------------------------

(defn- parse-flags
  "Returns {:question s :mode s? :limit n? :model s? :cosmos path :edn? bool :help bool}."
  [args]
  (loop [args (vec args)
         cfg  {:question nil :mode nil :limit nil :model nil :edn? false :help false}]
    (if (empty? args)
      cfg
      (let [k (first args), more (vec (rest args)), value (first more)]
        (case k
          "--help"   (recur (vec more) (assoc cfg :help true))
          "--edn"    (recur (vec more) (assoc cfg :edn? true))
          "--mode"   (recur (vec (rest more)) (assoc cfg :mode value))
          "--model"  (recur (vec (rest more)) (assoc cfg :model value))
          "--limit"  (recur (vec (rest more)) (assoc cfg :limit (or (parse-long value) 5)))
          "--cosmos" (recur (vec (rest more)) (assoc cfg :cosmos value))
          (if (str/starts-with? k "--")
            (throw (ex-info (str "unknown flag: " k) {:flag k}))
            (recur (vec more) (assoc cfg :question k))))))))

(defn- cosmos-path [flag]
  (or flag (System/getenv "KB_COSMOS") default-cosmos))

(defn- print-usage []
  (println (str "usage: kb-ask \"<question>\" [--mode lexical|semantic|hybrid] [--model <pinned-id>]"
                " [--limit N] [--cosmos <path>] [--edn]"))
  (println "  a thin client of the kb_ask MCP tool: one call, ranked hits with citations"))

(defn -main [& args]
  (let [cfg (try (parse-flags args)
                 (catch Exception e
                   (println (str "error: " (.getMessage e)))
                   (print-usage)
                   (System/exit 2)))]
    (cond
      (:help cfg) (print-usage)

      (str/blank? (:question cfg))
      (do (println "error: no question given") (print-usage) (System/exit 2))

      (not (.exists (io/file (cosmos-path (:cosmos cfg)))))
      (do (println (str "error: no cosmos at " (cosmos-path (:cosmos cfg))))
          (println "build one first:")
          (println "  clojure -J-Xmx2g -M -e '(load-file \"scripts/kb_dogfood_build.clj\") ((resolve (quote kb-dogfood-build/-main)) \"--demiourgos\" \"<operator>/<agent>\")'")
          (System/exit 2))

      :else
      (try
        (let [ref (atom (mcp/build-state {:cosmos-path (cosmos-path (:cosmos cfg))}))
              r   (ask ref cfg)]
          (if (:edn? cfg)
            (println (pr-str (:payload r)))
            (print-report r (:question cfg))))
        (catch Exception e
          (println (str "error: " (or (ex-data e) (.getMessage e))))
          (System/exit 1))))))
