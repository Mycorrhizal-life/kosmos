(ns fetch-corpus
  "Grows target/bench/corpus with real en.wikipedia articles, one hop out
  along article links from the existing seed cluster. Deterministic: candidate
  titles are collected from every seed, filtered for encyclopedic prose
  (no list/index/glossary stubs), sorted, capped, then fetched in batches of
  20 via prop=extracts (plaintext). Polite: ~150 ms between requests.

  Run from repo root:
    clojure -M -e \"(load-file \\\"scripts/fetch_corpus.clj\\\") ((resolve 'fetch-corpus/-main)) 500\""
  (:require [cheshire.core :as json]
            [clojure.java.io :as io]
            [clojure.string :as str])
  (:import (java.net HttpURLConnection URL)
           (java.nio.file Files Paths)))

(def ^:private corpus-dir "target/bench/corpus")
(def ^:private api "https://en.wikipedia.org/w/api.php")

(defn- get-json [^String url]
  (loop [attempt 0]
    (let [conn  (doto ^HttpURLConnection (.openConnection (URL. url))
                  (.setRequestMethod "GET")
                  (.setRequestProperty "User-Agent" "knowledgebase-bench/0.1 (local research)"))
          code  (.getResponseCode conn)]
      (if (and (or (>= code 429) (= code 403)) (< attempt 6))
        (do (.disconnect conn)
            (Thread/sleep ^long (* 1000 (long (Math/pow 2 attempt))))
            (recur (inc attempt)))
        (let [parsed (try
                       (json/parse-string (slurp (.getInputStream conn)) true)
                       (finally
                         (.disconnect conn)))]
          (if (and (nil? parsed) (< attempt 6))
            (do (Thread/sleep ^long (* 1000 (long (Math/pow 2 attempt))))
                (recur (inc attempt)))
            parsed))))))

(defn- api-url [params]
  (str api "?" (str/join "&"
                         (map (fn [[k v]] (str (name k) "=" (java.net.URLEncoder/encode (str v) "UTF-8")))
                              params))))

(defn- existing-titles []
  (set (for [^java.io.File f (.listFiles (io/file corpus-dir))
             :when (.endsWith (.getName f) ".txt")]
         (-> (.getName f) (str/replace #"\.txt$" "") (str/replace "_" " ")))))

(defn- links-of
  "All ns-0 article titles linked from `title` (handles continuation)."
 [title]
  (loop [cont nil, acc []]
    (let [resp (get-json (api-url (cond-> {:action "query" :format "json"
                                           :prop "links" :plnamespace 0
                                           :pllimit "max" :titles title :redirects 1}
                                    cont (assoc :plcontinue cont))))
          _    (Thread/sleep 100)
          links (->> (vals (:pages (:query resp)))
                     (mapcat :links)
                     (map :title)
                     (vec))]
      (if-some [next-cont (:plcontinue (-> resp :continue))]
        (recur next-cont (into acc links))
        (into acc links)))))

(def ^:private prose-blocklist
  ;; tables/list-pages extract poorly to prose; skip them
  #"^(List of|Index of|Glossary of|Outline of|Timeline of|Bibliography of)")

(defn- candidate-titles
  "Union of outgoing links from all seeds, minus what we have and non-prose."
  [have]
  (let [seeds (vec have)]
    (->> (mapcat #(do (println "  scanning links of" %) %) (map links-of seeds))
         (distinct)
         (remove #(or (str/includes? % ":") (re-find prose-blocklist %)))
         (remove have)
         (sort)
         (vec))))

(defn- fetch-extracts
  "Plaintext extracts, one title per request (the API lowers exlimit to 1
  for whole-article extracts anyway); returns {title text} plus miss counts."
  [titles]
  (let [acc   (atom {:texts {} :err 0 :empty 0})]
    (doseq [t titles]
      (Thread/sleep 400)
      (try
        (let [resp (get-json (api-url {:action "query" :format "json"
                                       :prop "extracts" :explaintext 1
                                       :exsectionformat "plain" :redirects 1
                                       :titles t}))
              p    (first (vals (:pages (:query resp))))]
          (if-some [x (:extract p)]
            (swap! acc assoc-in [:texts (:title p)] x)
            (do (println "  no extract:" t) (swap! acc update :empty inc))))
        (catch Exception e
          (println "  fetch error:" t (.getMessage e))
          (swap! acc update :err inc))))
    @acc))

(defn- save-article [title text]
  ;; some legit Wikipedia titles start with '.' (ccTLDs like .zm, .zip);
  ;; a literal filename would be invisible to globs and easy to lose
  (let [safe (-> title
                 (str/replace " " "_")
                 (str/replace #"/" "-")
                 (str/replace #"^\." "_"))]
    (spit (io/file corpus-dir (str safe ".txt")) text)))

(defn -main
  [& [target-str]]
  (let [target (or (some-> target-str parse-long) 500)
        _      (println "growing corpus to +" target "articles")
        have   (existing-titles)
        _      (println "existing:" (count have))
        cands  (vec (take target (candidate-titles have)))
        _      (println "candidates:" (count cands))]
    (loop [todo cands, ok 0, fail 0]
      (if (empty? todo)
        (println (format "done: %d fetched (%d failures), corpus now %d articles"
                         ok fail (+ ok (count have))))
        (let [batch   (vec (take 20 todo))
              outcome {:texts (:texts (fetch-extracts batch))}]
          (doseq [[t x] (:texts outcome)] (save-article t x))
          (recur (drop 20 todo)
                 (+ ok (count (:texts outcome)))
                 fail))))))
