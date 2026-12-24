(ns ann-cliff
  "F19: measure the ANN cost cliffs a shared store imposes on READERS, and print
  the composition every number belongs to.

  The finding: a write (or a fill) moves the vector cache, and the NEXT semantic
  read has to bring the HNSW graph up to date. That sync is silent and can take
  minutes, so an agent's first semantic query after anyone writes looks like a
  hang. This driver separates the shapes:

    cold      the first semantic read of a boot (the graph comes from the sidecar
              if one was persisted, else it is BUILT here)
    warm      a repeat read (the graph is in the session state)
    hybrid    the same store through the fusion (one exact semantic scan, F1)
    admit     a write, timed on its own
    post      the first read after the write

  It also prints, before and after each phase, the two numbers that make the
  cliff legible WITHOUT reading `ensure-ann!`: the vector count and the graph's
  MEMBER count. Members short of vectors is the pending delta the sync must
  apply, and `hnsw/add` inserts member by member — the same primitive `build`
  uses — so a large delta costs about a build.

  Run from the repo root (the bundled in-process model is the one with a
  tokenizer here; without one, semantic reads degrade loudly):

    KB_COSMOS=<store> clojure -J-Xmx4g -M -e \\
      \"(load-file \\\"scripts/ann_cliff.clj\\\") ((resolve 'ann-cliff/-main))\"

  Flags: --cosmos <path> (else KB_COSMOS), --query <text>, --limit <n>,
         --admit <text> (the payload to admit; default a marker block).
  Nothing is written to the cosmos file: the admit lives in the session state
  (and the sidecar only if a fill persists one — which is itself part of F19)."
  (:require [cheshire.core :as json]
            [clojure.edn :as edn]
            [clojure.string :as str]
            [knowledgebase.cosmos :as c]
            [knowledgebase.mcp :as mcp]
            [knowledgebase.noema.hnsw :as hnsw]))

(def ^:private default-query "enfilade theory xanadu")

(defn- parse-flags [args]
  (loop [a (seq args)
         cfg {:query default-query :limit 10
              :admit "block|paragraph|text=ann cliff admit marker zzqcliffprobe|"}]
    (if-not a cfg
            (let [[k v & more] a]
              (case k
                "--cosmos" (recur more (assoc cfg :cosmos v))
                "--query"  (recur more (assoc cfg :query v))
                "--limit"  (recur more (assoc cfg :limit (parse-long v)))
                "--admit"  (recur more (assoc cfg :admit v))
                (throw (ex-info (str "unknown flag: " k) {:flag k})))))))

(defn- ms [label f]
  (let [t0 (System/nanoTime)
        r  (f)
        d  (/ (- (System/nanoTime) t0) 1e6)]
    (println (format "  %-34s %10.1f ms" label d))
    r))

(defn- ann-state
  "The two numbers the sync works between: vectors the model holds, and members
  the session's graph holds. `nil` graph = no graph yet (the sync will build)."
  [ref model]
  (let [st @ref
        vs (count (get (get-in st [:noema :vectors]) model {}))
        g  (get-in st [:noema :ann :graph])]
    {:vectors vs
     :graph   (some? g)
     :members (if g (count (hnsw/members g)) 0)
     :vecmap  (some? (get-in st [:noema :ann :vecmap]))}))

(defn- show [label a]
  (println (format "    %-10s vectors=%d graph=%s members=%d pending=%d vecmap=%s"
                   label (:vectors a) (:graph a) (:members a)
                   (max 0 (- (:vectors a) (:members a))) (:vecmap a))))

(defn- -main [& args]
  (let [{:keys [cosmos query limit admit]} (parse-flags args)
        path (or cosmos (System/getenv "KB_COSMOS"))]
    (when-not path
      (println "no store: pass --cosmos <path> or set KB_COSMOS") (System/exit 2))
    (let [ref   (atom (mcp/build-state {:cosmos-path path}))
          st    @ref
          model (get-in st [:noema :model])
          vecs  (get (get-in st [:noema :vectors]) model {})
          h     (:hyle (:cosmos st))
          call  (fn [tool args] (mcp/handle-line ref (json/generate-string
                                 {"jsonrpc" "2.0" "id" 1 "method" "tools/call"
                                  "params" {"name" tool "arguments" args}})))]
      ;; --- composition (every number below belongs to THIS store) ------------
      (println (str "cosmos: " path))
      (println (str "  pieces=" (count h)
                    " syntagmata=" (count (filter #(= :syntagma (:kind (val %))) h))
                    " blocks=" (count (filter #(= :block (:kind (val %))) h))
                    " sources=" (count (filter #(= :source (:kind (val %))) h))))
      (println (str "  model=" model))
      (println (str "  vectors=" (count vecs)
                    " of " (count h) " pieces · sidecar-graph-at-boot="
                    (some? (get-in st [:noema :ann :graph]))))
      (show "boot" (ann-state ref model))
      ;; --- the cliffs --------------------------------------------------------
      (println "F19 timings:")
      (ms "semantic #1 (cold)" #(call "kb_search" {"query" query "mode" "semantic" "limit" limit}))
      (show "after #1" (ann-state ref model))
      (ms "semantic #2 (warm)" #(call "kb_search" {"query" query "mode" "semantic" "limit" limit}))
      (ms "hybrid #1"          #(call "kb_search" {"query" query "mode" "hybrid" "limit" limit}))
      (ms "admit (a write)"    #(call "kb_admit" {"kind" "block" "payload" admit
                                                  "block" {"kind" "paragraph" "text" admit}}))
      (show "after admit" (ann-state ref model))
      (ms "semantic after admit" #(call "kb_search" {"query" query "mode" "semantic" "limit" limit}))
      (show "after that read" (ann-state ref model))
      (ms "semantic #4 (warm)" #(call "kb_search" {"query" query "mode" "semantic" "limit" limit}))
      (println "  (the graph is NEVER persisted by a read: pair a warm-up with kb_persist,")
      (println "   or the next boot pays this sync again)")
      (flush)
      (System/exit 0))))

(-main)
