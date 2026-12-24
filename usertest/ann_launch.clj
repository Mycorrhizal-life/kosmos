;; Scratch ANN A/B launcher (NOT part of the repo classpath).
;; Usage:
;;   KB_COSMOS=/tmp/kilo/annbench/cosmos.edn KB_HTTP_PORT=7991 KB_ANN=1 \
;;     clojure -M -e "(load-file \"usertest/ann_launch.clj\")"
;; KB_ANN=0 forces the linear (regular cosine) path via alter-var-root.
(require '[knowledgebase.mcp :as mcp])
(require '[knowledgebase.transport.http :as h])

(def port (Long/parseLong (or (System/getenv "KB_HTTP_PORT") "8080")))
(def ann-on? (not= "0" (System/getenv "KB_ANN")))

(when (not ann-on?)
  (alter-var-root #'knowledgebase.mcp/*ann-enabled* (constantly false)))

(println (str "ANN mode: " (if ann-on? "ON (HNSW approximate)" "OFF (regular cosine)")))

(def ref (atom (mcp/build-state)))
(def server (h/serve-mcp! ref port "/mcp"))
(mcp/maybe-start-flusher! ref)
(.addShutdownHook (Runtime/getRuntime)
                  (Thread. ^Runnable #(try (mcp/flush-pending! ref)
                                          (catch Exception _ nil))))
(println (str "knowledgebase MCP listening on http://localhost:" port "/mcp"
              " (cosmos: " (System/getenv "KB_COSMOS") ")"))
(flush)
(loop [] (Thread/sleep 60000) (recur))
