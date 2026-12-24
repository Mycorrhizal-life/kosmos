(ns model-registry
  "The repeatable task that keeps rig/model-registry.edn honest against the LIVE rig.

  The registry holds DECISIONS (which model a seat runs on, and why). The daemon holds
  OBSERVATIONS (what the node is actually running). They drift silently — that is exactly
  what happened on 2026-10-18, when every omp seat had moved off opencode-go onto deepseek
  after the opencode-go credential expired and nothing said so except silent 401s.

  Usage:
    --check                     compare decisions to live state; exit 1 on any drift
    --adopt <seat> --reason R   rewrite one seat's decision from live state, recording
                                the reason, the date and the author

  Reads: rig/model-registry.edn, `rig ps --nodes --rig <rig> --json`
  Writes: rig/model-registry.edn (only under --adopt)

  Environment: OPENRIG_URL (default http://127.0.0.1:7433), OPENRIG_RIG (default
  knowledgebase), OPENRIG_SESSION_NAME (the :by recorded on an adopt)."
  (:require [cheshire.core :as json]
            [clojure.edn :as edn]
            [clojure.java.shell :as shell]
            [clojure.pprint :as pp]
            [clojure.string :as str]))

(defn- registry-path
  "Where the decisions live. Honours MODEL_REGISTRY_PATH so the task runs from any cwd."
  []
  (or (System/getenv "MODEL_REGISTRY_PATH") "rig/model-registry.edn"))

(defn- env
  [k default]
  (or (System/getenv k) default))

(defn- live-nodes
  "The daemon's own view, through the CLI — never the sqlite file, so this task uses the
  same surface an operator does."
  []
  (let [rig (env "OPENRIG_RIG" "knowledgebase")
        out (shell/sh "rig" "ps" "--nodes" "--rig" rig "--json"
                      :env (merge (into {} (System/getenv))
                                  {"OPENRIG_URL" (env "OPENRIG_URL" "http://127.0.0.1:7433")
                                   "OPENRIG_SESSION_NAME" (env "OPENRIG_SESSION_NAME"
                                                               "example/model-registry")}))]
    (when-not (zero? (:exit out))
      (binding [*out* *err*] (println "rig ps failed:" (str/trim (:err out))))
      (System/exit 2))
    (->> (json/parse-string (:out out) true)
         (map (fn [n] [(str (:logicalId n)) {:runtime (:runtime n) :model (:model n)}]))
         (into {}))))

(defn- norm [x] (when (some? x) (str x)))

(defn- classify
  "MATCH when the decision equals the observation. UNPINNED when the decision pins no model
  and none is running either — honest, not a match. Everything else is drift in one of its
  two directions."
  [declared live]
  (let [dm (norm (:model declared)) lm (norm (:model live))]
    (cond
      (nil? live)                              :stale
      (and (nil? dm) (nil? lm))                :unpinned
      (= dm lm)                                :match
      :else                                    :drift)))

(defn- row [seat kind declared live]
  (let [d (or (some-> (:model declared)) "(runtime default)")
        l (or (some-> (:model live)) "(runtime default)")]
    (format "%-9s %-26s %-14s %-34s %s"
            (str/upper-case (name kind)) seat
            (or (:runtime declared) "-")
            d
            (if (= kind :match) d (str "live: " l)))))

(defn- check!
  []
  (let [reg (edn/read-string (slurp (registry-path)))
        seats (:registry/seats reg)
        live (live-nodes)
        results (for [seat (sort (into (set (keys seats)) (keys live)))]
                  (let [d (get seats seat) l (get live seat)]
                    [seat (classify d l) d l]))
        bad (remove (fn [[_ k _ _]] (#{:match :unpinned} k)) results)]
    (println "registry:" (registry-path) "  live rig:" (env "OPENRIG_RIG" "knowledgebase")
             "  nodes:" (count live) "  seats recorded:" (count seats))
    (println)
    (doseq [[seat k d l] results] (println (row seat k d l)))
    (println)
    (if (seq bad)
      (do (println (format "%d seat(s) DRIFT — a decision and an observation disagree." (count bad)))
          (doseq [[seat k _ _] bad :when (= k :drift)]
            (println (format "  adopt: --adopt %s --reason \"why the model changed\"" seat)))
          (System/exit 1))
      (println "ALL SEATS AGREE (unpinned defaults included, reported as UNPINNED)."))))

(defn- adopt!
  [seat reason]
  (let [reg (edn/read-string (slurp (registry-path)))
        live (live-nodes)
        l (get live seat)]
    (when-not l
      (binding [*out* *err*] (println "no live node named" seat)) (System/exit 2))
    (when (str/blank? (str reason))
      (binding [*out* *err*] (println "--reason is required: a decision without a reason is not a record."))
      (System/exit 2))
    (let [updated (-> reg
                      (assoc :registry/updated (str (java.time.LocalDate/now)))
                      (assoc-in [:registry/seats seat]
                                {:runtime (:runtime l) :model (:model l)
                                 :posture (get-in reg [:registry/seats seat :posture] "unrecorded")
                                 :why reason
                                 :decided (str (java.time.LocalDate/now))
                                 :by (env "OPENRIG_SESSION_NAME" "unrecorded/agent")}))]
      (spit (registry-path) (with-out-str (pp/pprint updated)))
      (println "adopted" seat "->" (:runtime l) "/" (or (:model l) "(runtime default)")))))

(defn -main
  [& args]
  (let [args (vec args)
        adopt (when (some #{"--adopt"} args) (second (drop-while #(not= "--adopt" %) args)))
        reason (when (some #{"--reason"} args) (second (drop-while #(not= "--reason" %) args)))]
    (if adopt
      (adopt! adopt reason)
      (check!))))
