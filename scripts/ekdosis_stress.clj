(ns ekdosis-stress
  "Component stress suite, ekdosis first (ROADMAP Tier 3 item 12).

   Axes measured against a realistic base (the 7k-hyle Wikipedia bench
   cosmos, target/bench/cosmos-1.edn):
     DEEP     fork-of-fork chains to depth 200: per-fork structural cost,
              alternatives-of read cost at checkpoints
     WIDE     k alternatives fanned out of ONE piece, k in {25 50 100 250}:
              alternatives-of scaling with fan-out
     BURST    100 live kb_fork calls over streamable-HTTP MCP (deferred
              persistence - isolates structural cost from snapshot cost)
     STORAGE  EDN-snapshot bytes per fork vs per base piece (amplification)

   Run from repo root:
     clojure -J-Xmx6g -M -e \"(load-file \\\"scripts/ekdosis_stress.clj\\\") ((resolve 'ekdosis-stress/-main))\""
  (:require [cheshire.core :as json]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [knowledgebase.cosmos :as c]
            [knowledgebase.demiourgia :as dem]
            [knowledgebase.mcp :as mcp]
            [knowledgebase.store :as store]
            [knowledgebase.store.edn :as edn-store]
            [knowledgebase.transport.http :as transport])
  (:import (java.io File)
           (java.net HttpURLConnection URL)))

;; --- helpers -------------------------------------------------------------------

(def ^:private bench-cosmos "target/bench/cosmos-1.edn")
(def ^:private scratch-dir "target/bench/ekdosis-stress")

(defn- timed-ms ^double [f]
  (let [t0 (System/nanoTime)] (f) (/ (- (System/nanoTime) t0) 1e6)))

(defn- percentile ^double [samples p]
  (let [s   (sort samples)
        idx (max 0 (min (dec (count s)) (dec (long (Math/ceil (* (/ p 100) (count s)))))))]
    (/ (nth s idx) 1e6)))

(defn- dir-bytes [^String path]
  (let [f (io/file path)]
    (if (.isDirectory f)
      (reduce + 0 (keep #(.length ^java.io.File %) (file-seq f)))
      (.length f))))

(defn- delete-recursively! [^File f]
  (when (.exists f)
    (doseq [^java.io.File c (reverse (file-seq f))] (.delete c))))

(defn- fork!
  "One ekdosis fork through the validated write path.
  Returns {:child <topos> :kosmos <new cosmos>}."
  [kosmos parent payload]
  ;; NOTE: {:keys [kosmos']} would look up the key :kosmos' verbatim -
  ;; destructuring symbols map to keywords INCLUDING the apostrophe, so the
  ;; binding silently came back nil. Destructure without the prime.
  (let [{:keys [status result kosmos cause]}
        (dem/handle kosmos {:op :ekdosis.fork
                            :args {:parent parent :piece {:kind :payload
                                                          :payload payload
                                                          :demiourgos {:name "stress"}}}})]
    (if (= :ok status)
      {:child (:child result) :kosmos kosmos}
      (throw (ex-info (str "fork failed: cause=" (pr-str cause) " parent=" parent) {:cause cause :parent parent})))))

;; --- axes -----------------------------------------------------------------------

(defn deep-chain
  "Fork-of-fork to `depth`; each fork's child is the next fork's parent.
  Returns {:per-fork-ms [..] :alt-read-at {depth ms} :final-cosmos k}."
  [kosmos base-topos depth]
  (let [per-fork (transient [])
        alt-at   (transient {})
        parent   (volatile! base-topos)
        k        (volatile! kosmos)]
    (dotimes [i depth]
      (let [t0    (System/nanoTime)
            {:keys [child kosmos]} (fork! @k @parent
                                          (str "deep chain level " (inc i) " - "
                                               (apply str (repeatedly 80 #(char (+ 97 (rand-int 26)))))))
            dt    (/ (- (System/nanoTime) t0) 1e6)]
        (vreset! k kosmos)
        (vreset! parent child)
        (conj! per-fork dt)
        (println (str "    [deep " (inc i) "] child=" (.substring child 0 8)
                      " hyle=" (count (:hyle kosmos))))
        (when (zero? (mod (inc i) 25))
          (println (str "    [deep " (inc i) "/" depth "] last fork "
                        (format "%.3f ms" dt))))
        (when (contains? #{10 50 100 200} (inc i))
          (let [reads (mapv (fn [_] (timed-ms (fn [] (c/alternatives-of @k child) nil)))
                            (range 20))]
            (println (str "    [checkpoint depth " (inc i) "] alternatives-of p95 "
                          (format "%.3f ms" (percentile reads 95))))
            (assoc! alt-at (inc i)
                    (percentile reads 95))))))
    {:per-fork-ms (persistent! per-fork)
     :alt-read-at (into {} (persistent! alt-at))
     :final-cosmos @k}))

(defn wide-fanout
  "k alternatives out of ONE parent, k growing; alternatives-of read cost."
  [kosmos base-topos]
  (let [parent base-topos
        k      (volatile! kosmos)
        out    (transient {})]
    (doseq [k-count [25 50 100 250]]
      (let [already (count (c/alternatives-of @k parent))]
        (dotimes [_ (- k-count already)]
          (vswap! k (fn [kk]
                      (let [payload (str "fanout " (rand) " "
                                         (apply str (repeatedly 60 (fn [] (char (+ 97 (rand-int 26)))))))
                            r       (dem/handle kk {:op :ekdosis.fork
                                                    :args {:parent parent
                                                           :piece {:kind :payload
                                                                   :payload payload
                                                                   :demiourgos {:name "stress"}}}})]
                        (if (= :ok (:status r)) (:kosmos r) kk)))))
        (let [reads (mapv (fn [_] (timed-ms (fn [] (c/alternatives-of @k parent) nil)))
                          (range 30))]
          (assoc! out k-count {:n (count (c/alternatives-of @k parent))
                               :read-p50 (percentile reads 50)
                               :read-p95 (percentile reads 95)}))))
    (persistent! out)))

(defn burst-via-mcp
  "N kb_fork calls over live streamable-HTTP loopback, deferred persistence."
  [kosmos base-topos n]
  (let [scratch (str scratch-dir "/burst.edn")
        _       (delete-recursively! (io/file scratch))
        _       (store/save! (edn-store/edn-store scratch) kosmos)
        ref     (atom {:cosmos kosmos
                       :noema  {}
                       :store  nil
                       :persist-mode "manual"})
        server  (transport/serve-mcp! ref 0 "/mcp")
        port    (.getPort (.getAddress server))
        url     (str "http://localhost:" port "/mcp")]
    (try
      (let [call (fn [tool args]
                   (let [body  (json/generate-string {"jsonrpc" "2.0" "id" 1 "method" "tools/call"
                                                      "params" {"name" tool "arguments" args}})
                         conn  (doto ^HttpURLConnection (.openConnection (URL. url))
                                 (.setRequestMethod "POST") (.setDoOutput true)
                                 (.setRequestProperty "Content-Type" "application/json"))
                         _     (.write (.getOutputStream conn) (.getBytes body "UTF-8"))]
                     (json/parse-string (slurp (.getInputStream conn)) true)))
            t0    (System/nanoTime)
            times (vec
                   (for [i (range n)]
                     (let [tt (System/nanoTime)
                           r  (call "kb_fork" {"parent" base-topos
                                               "defer" true
                                               "piece" {:kind :payload
                                                        :payload (str "mcp burst fork " i)}
                                               :demiourgos {:name "stress"}})]
                       (when (:isError r) (throw (ex-info "burst fork failed" {:r r})))
                       (- (System/nanoTime) tt))))]
        {:calls n
         :mean-ms (/ (reduce + times) n 1e6)
         :p95-ms (percentile times 95)})
      (finally (.stop server 0)))))

;; --- orchestration ---------------------------------------------------------------

(defn -main []
  (println "ekdosis stress suite — deep chains, wide fan-out, MCP burst, storage amplification")
  (println "=====================================================================================")
  (delete-recursively! (io/file scratch-dir))
  (.mkdirs (io/file scratch-dir))
  (let [base-kosmos (store/restore (edn-store/edn-store bench-cosmos))
        base-piece  (first (for [[t {:keys [kind payload]}] (:hyle base-kosmos)
                                 :when (and (= kind :payload) (> (count (str payload)) 200))]
                             t))
        base-edn    (dir-bytes bench-cosmos)
        n-hyle      (count (c/all-hyle base-kosmos))
        _           (println (str "\nbase universe: " n-hyle " hyle, EDN snapshot "
                                  (format "%.2f MB" (/ base-edn 1048576.0))))

        ;; --- DEEP ---
        _           (println "\nDEEP CHAIN (fork-of-fork x200)")
        t-deep0     (System/nanoTime)
        deep        (deep-chain base-kosmos base-piece 200)
        deep-s      (/ (- (System/nanoTime) t-deep0) 1e9)
        per-fork    (:per-fork-ms deep)
        _           (println (format "  total %.2f s | mean fork %.3f ms | max %.3f ms"
                                     deep-s (/ (reduce + per-fork) 200)
                                     (apply max per-fork)))
        _           (doseq [[d v] (sort-by key (:alt-read-at deep))]
                      (println (format "  alternatives-of @depth %-4d p95 %.3f ms" d v)))

        ;; --- WIDE ---
        _           (println "\nWIDE FAN-OUT (one parent, k alternatives)")
        wide        (wide-fanout base-kosmos base-piece)
        _           (doseq [[k v] (sort-by key wide)]
                      (println (format "  k=%-4d alternatives-of p50 %.3f ms  p95 %.3f ms"
                                       k (:read-p50 v) (:read-p95 v))))

        ;; --- BURST ---
        _           (println "\nMCP FORK BURST (100 deferred kb_fork calls, live HTTP)")
        burst       (burst-via-mcp base-kosmos base-piece 100)
        _           (println (format "  mean %.2f ms | p95 %.2f ms (%d calls)"
                                     (:mean-ms burst) (:p95-ms burst) (:calls burst)))

        ;; --- STORAGE ---
        _           (println "\nSTORAGE AMPLIFICATION (EDN snapshots)")
        stress-k    (:final-cosmos deep)
        snap-path   (str scratch-dir "/amplified.edn")
        _           (store/save! (edn-store/edn-store snap-path) stress-k)
        amplified   (dir-bytes snap-path)
        per-base    (/ base-edn n-hyle)
        added       (- amplified base-edn)
        _           (println (format "  base %.2f MB -> +100 forks %.2f MB (delta %.2f MB)"
                                     (/ base-edn 1048576.0) (/ amplified 1048576.0) (/ added 1048576.0)))
        _           (println (format "  bytes/piece(base) %.0f | bytes/fork(added, incl. manifest) %.0f"
                                     (double per-base) (/ (double added) 200.0)))
        _           (println (format "  amplification vs base piece: %.2fx"
                                     (/ (/ (double added) 200.0) (double per-base))))

        results     {:deep {:total-s deep-s
                            :mean-fork-ms (/ (reduce + per-fork) 200)
                            :alt-read-at (into {} (:alt-read-at deep))}
                     :wide wide
                     :burst burst
                     :storage {:base-mb (/ base-edn 1048576.0)
                               :amplified-mb (/ amplified 1048576.0)
                               :added-mb (/ added 1048576.0)}}]
    (spit (str scratch-dir "/results.edn") (pr-str results))
    (println "\nresults written to" (str scratch-dir "/results.edn"))))
