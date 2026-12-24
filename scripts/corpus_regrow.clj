(ns corpus-regrow
  "Deep corpus regrowth driven entirely through the MCP surface.

   Realistic-usecase driver: EVERY cosmos mutation (hyle admission, syndesmoi,
   syntagmata composition, ekdosis forks, methexis transclusions, persistence
   barriers) travels over the streamable-HTTP MCP endpoint exactly as a hosted
   agent would send it. Only content ACQUISITION happens outside the protocol:
   PDF/EPUB extraction output (pdftotext / ebook-convert plaintexts cached in
   target/bench/corpus_books), Wikipedia extracts cached under
   target/bench/corpus, arXiv metadata fetched once and cached idempotently.
   Nothing touches server state directly - content-addressed identity comes
   BACK from the server's admit responses and is never precomputed client-side.

   Sources fused into one interconnected cosmos:
     - target/bench/corpus            en.wikipedia plaintext extracts (existing)
     - target/bench/corpus_books      extracted books/papers plaintexts
     - export.arxiv.org               paper metadata (title/authors/abstract);
                                      cache target/bench/regrow/arxiv-cache.edn
     - curated entity dossiers        people + concepts recurring across sources,
                                      tied bidirectionally to every occurrence

   Persistence discipline: backing store target/bench/regrow/cosmos.edn,
   persist-mode \"manual\" - explicit kb_persist barriers between phases, the
   way a bulk-ingesting client should drive durability instead of paying an
   eager whole-universe snapshot per write.

   Run from repo root (heap headroom for zetesis index + vector sidecar):
     clojure -J-Xmx6g -M -e \"(load-file \\\"scripts/corpus_regrow.clj\\\") ((resolve 'corpus-regrow/-main))\""
  (:require [cheshire.core :as json]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [knowledgebase.cosmos :as c]
            [knowledgebase.mcp :as mcp]
            [knowledgebase.store :as store]
            [knowledgebase.store.edn :as edn-store]
            [knowledgebase.transport.http :as transport]
            [knowledgebase.transport.noema-client :as nc]
            [knowledgebase.types.url])                   ; proof datatype registered OUTSIDE core
  (:import (java.io File)
           (java.net HttpURLConnection URL)
           (java.nio.charset StandardCharsets)
           (java.security MessageDigest)))

;; --- config ---------------------------------------------------------------------

(def ^:private corpus-dir  "target/bench/corpus")
(def ^:private books-dir   "target/bench/corpus_books")
(def ^:private work-dir    "target/bench/regrow")
(def ^:private cosmos-path (str work-dir "/cosmos.edn"))
(def ^:private arxiv-cache (str work-dir "/arxiv-cache.edn"))
(def ^:private report-path (str work-dir "/report.edn"))

(def ^:private persist-every 1500)      ; kb_persist barrier cadence during bulk phases

(def ^:private editors
  ["anna" "bruno" "chiara" "dario" "elena" "fabio" "giulia" "marco"])

;; Books were extracted ONCE (pdftotext / ebook-convert); regrowth re-reads the
;; plaintext so re-running never re-pays extraction nor hits origin servers.
(def ^:private books
  [{:file "On War - Clausewitz (Paret-Howard).txt"
    :short "on-war"
    :title "On War (indexed edition)"
    :maker "clausewitz-1989"}
   {:file "Structured Analytic Techniques - Heuer Pherson.txt"
    :short "sat-heuer"
    :title "Structured Analytic Techniques for Intelligence Analysis"
    :maker "heuer-pherson-2010"}
   {:file "Adversarial Machine Learning - Joseph Nelson.txt"
    :short "advml"
    :title "Adversarial Machine Learning"
    :maker "joseph-nelson-2019"}
   {:file "Generative AI Security - Huang Wang Goertzel.txt"
    :short "genai-sec"
    :title "Generative AI Security: Theories and Practices"
    :maker "huang-et-al-2024"}
   {:file "Visual Threat Intelligence - Thomas Roccia.txt"
    :short "vti-roccia"
    :title "Visual Threat Intelligence: An Illustrated Guide"
    :maker "roccia-2023"}
   {:file "Aether - Overreliance on AI Review.txt"
    :short "aether-review"
    :title "Aether: Overreliance on AI (review)"
    :maker "rsati-review-2022"}
   {:file "804875-rsati-review.txt"
    :short "rsati-review"
    :title "RSATI review resubmission"
    :maker "rsati-review-2017"}
   {:file "informational-psychological-security-basic-provisions.txt"
    :short "ips-security"
    :title "Informatsionno-psikhologicheskaya bezopasnost' (basic provisions)"
    :maker "ipb-doctrine"}])

(def ^:private max-sections-per-book 220)

;; Curated entity layer: people and concepts plausible across the sources above.
;; `match` lists exact trigger phrases (word-boundary, case-insensitive).
(def ^:private entities
  [{:name "Carl von Clausewitz"      :type :person  :match ["Carl von Clausewitz" "Clausewitz"]}
   {:name "Sun Tzu"                  :type :person  :match ["Sun Tzu"]}
   {:name "Richards J. Heuer Jr."    :type :person  :match ["Richards Heuer" "Heuer Jr."]}
   {:name "Randolph H. Pherson"      :type :person  :match ["Randolph Pherson" "Pherson"]}
   {:name "Thomas Roccia"            :type :person  :match ["Thomas Roccia" "Roccia"]}
   {:name "Ken Huang"                :type :person  :match ["Ken Huang"]}
   {:name "Ben Goertzel"             :type :person  :match ["Ben Goertzel" "Goertzel"]}
   {:name "Anthony D. Joseph"        :type :person  :match ["Anthony D. Joseph" "Anthony Joseph"]}
   {:name "Blaine Nelson"            :type :person  :match ["Blaine Nelson"]}
   {:name "Vannevar Bush"            :type :person  :match ["Vannevar Bush"]}
   {:name "Douglas Engelbart"        :type :person  :match ["Douglas Engelbart" "Engelbart"]}
   {:name "Ted Nelson"               :type :person  :match ["Ted Nelson" "Theodor Holm Nelson"]}
   {:name "Tim Berners-Lee"          :type :person  :match ["Tim Berners-Lee" "Berners-Lee"]}
   {:name "Adversarial Machine Learning" :type :concept :match ["adversarial machine learning"]}
   {:name "Data Poisoning"           :type :concept :match ["data poisoning" "poisoning attack"]}
   {:name "Evasion Attack"           :type :concept :match ["evasion attack" "evasive attack"]}
   {:name "Prompt Injection"         :type :concept :match ["prompt injection"]}
   {:name "Large Language Model"     :type :concept :match ["large language model" "large language models"]}
   {:name "Generative Artificial Intelligence" :type :concept :match ["generative artificial intelligence" "generative ai"]}
   {:name "Open-Source Intelligence" :type :concept :match ["open-source intelligence" "osint"]}
   {:name "Structured Analytic Techniques" :type :concept :match ["structured analytic techniques"]}
   {:name "Analysis of Competing Hypotheses" :type :concept :match ["analysis of competing hypotheses" "competing hypotheses"]}
   {:name "Cyber Threat Intelligence" :type :concept :match ["cyber threat intelligence" "threat intelligence"]}
   {:name "MITRE ATT&CK"             :type :concept :match ["MITRE ATT&CK" "MITRE ATT@CK"]}
   {:name "Social Engineering"       :type :concept :match ["social engineering"]}
   {:name "Phishing"                 :type :concept :match ["phishing"]}
   {:name "Ransomware"               :type :concept :match ["ransomware"]}
   {:name "Cyber Deterrence"         :type :concept :match ["cyber deterrence" "deterrence theory"]}
   {:name "Information Warfare"      :type :concept :match ["information warfare"]}
   {:name "Hypertext"                :type :concept :match ["hypertext"]}
   {:name "Transclusion"             :type :concept :match ["transclusion"]}
   {:name "Project Xanadu"           :type :concept :match ["Project Xanadu"]}
   {:name "Memex"                    :type :concept :match ["Memex"]}
   {:name "Machine Learning"         :type :concept :match ["machine learning"]}
   {:name "Cryptography"             :type :concept :match ["cryptography" "cryptographic"]}])

(def ^:private arxiv-queries
  ["adversarial machine learning"
   "data poisoning"
   "prompt injection"
   "large language model hallucination"
   "hypertext systems"
   "threat intelligence"
   "phishing"
   "disinformation detection social media"
   "AI agent safety"
   "software supply chain attacks"])

(def ^:private arxiv-per-query 5)

;; --- generic helpers --------------------------------------------------------------

(def ^:private t0 (System/nanoTime))

(defn- since-start-s ^double []
  (/ (- (System/nanoTime) t0) 1e9))

(defn- log [& xs]
  (apply println (format "[%7.1fs]" (since-start-s)) xs))

(defn- delete-recursively! [^File f]
  (when (.exists f)
    (doseq [^File c (reverse (file-seq f))] (.delete c))))

(defn- author-for ^String [text]
  (nth editors (mod (hash text) (count editors))))

(defn- hex-digest ^String [^String s]
  (let [md (MessageDigest/getInstance "SHA-256")]
    (apply str (map #(format "%02x" %) (.digest md (.getBytes s StandardCharsets/UTF_8))))))

(defn- methexis-topos'
  "Mirrors knowledgebase.cosmos/methexis-topos: identity-transparent
  participation address = sha256(\"methexis|\" source). Used to compose the
  Outline anthologies once kb_transclude admitted the participations."
  [source-topos]
  (hex-digest (str "methexis|" source-topos)))

;; --- prep: wikipedia ----------------------------------------------------------------

(defn- paragraphs
  "Encyclopedic prose paragraphs (same acceptance criteria as mcp_bench)."
  [text]
  (->> (str/split text #"\n\s*\n")
       (map #(str/replace % #"\s+" " "))
       (mapv str/trim)
       (remove #(str/starts-with? % "=="))
       (remove str/blank?)
       (filter #(>= (count %) 120))))

(defn- load-wiki []
  (into (sorted-map)
        (for [^File f (.listFiles (io/file corpus-dir))
              :when (.endsWith (.getName f) ".txt")
              :let [title (-> (.getName f) (str/replace #"_" " ") (str/replace #".txt" ""))
                    paras (paragraphs (slurp f))]
              :when (seq paras)]
          [title paras])))

;; --- prep: books ----------------------------------------------------------------------

(defn- heading-block?
  "A heading-looking SHORT physical line in extracted plaintext."
  [^String s]
  (and (pos? (count s)) (<= (count s) 90)
       (boolean (re-find #"(?i)^(book\s+[a-z0-9]+|chapter\s+[a-zivxlc0-9]+|part\s+[a-z0-9ivx]+\b|lecture\s+[a-z0-9ivx]+|appendix\b|foreword\b|preface\b|introduction$)" s))))

(defn- page-number-only? [^String s]
  (boolean (re-matches #"\d{1,4}" s)))

(defn- section-tokens
  "Logical paragraphs -> tokens [:h \"Chapter...\"] / [:p \"paragraph\"].

   pdftotext / ebook-convert wrap paragraphs across several physical lines, so
   consecutive non-blank lines JOIN into one candidate; blank lines flush.
   A candidate matching the heading pattern becomes the NEXT section's prefix;
   page-number litter vanishes; sub-120-char candidates are front-matter noise."
  [text]
  (let [blocks     (partition-by str/blank? (str/split-lines text))
        candidates (->> blocks
                        (remove #(every? str/blank? %))
                        (map #(str/replace (str/trim (str/join " " %)) #"\s+" " "))
                        (remove str/blank?)
                        (remove page-number-only?))]
    (into []
          (comp (map (fn [p]
                       (cond
                         (heading-block? p) [:h (str/capitalize p)]
                         (>= (count p) 120) [:p p]
                         :else :drop)))
                (remove #(= % :drop)))
          candidates)))

(defn- flush-group
  "Append accumulated paragraphs as a section unless they are trivial stubs."
  [secs heading paras]
  (let [chars (transduce (map count) + 0 paras)]
    (if (and (seq paras) (>= chars 300))
      (conj secs {:h heading, :texts (vec paras)})
      secs)))

(defn- group-sections
  "Greedy token packing up to `budget` chars per section; an overflowing
  paragraph starts the next section; every new heading does too."
  [tokens budget max-sections]
  (loop [ts (seq tokens), h nil, cur [], size 0, acc []]
    (if (nil? ts)
      (take max-sections (flush-group acc h cur))
      (let [[[k v] & more] ts]
        (case k
          :h (recur more v [] 0 (flush-group acc h cur))
          :p (cond
               (empty? cur)                          ; never lose one oversized para
               (recur more h [v] (count v) acc)

               (<= budget (+ size (count v)))        ; full - this para starts the next section
               (recur ts h [] 0 (flush-group acc h cur))

               :else
               (recur more h (conj cur v) (+ size (count v)) acc)))))))

(defn- book-sections
  "Chunks one extracted book into titled sections."
  [{:keys [file title short]}]
  (assert (.exists (io/file books-dir file)) (str "missing extracted book: " file))
  (let [budget 2400
        groups (group-sections (section-tokens (slurp (io/file books-dir file)))
                               budget max-sections-per-book)]
    (map-indexed (fn [i {:keys [h texts]}]
                   {:si      i
                    :display (if (seq h)
                               (str title ", §" (inc i) " - " h)
                               (str title ", §" (inc i)))
                    :maker   short
                    :paras   texts})
                 groups)))

;; --- prep: arXiv ------------------------------------------------------------------------

(def ^:private arxiv-api "https://export.arxiv.org/api/query")

(defn- tag-text [xml tag]
  (when-some [m (re-find (re-pattern (str "(?s)<" tag ">\\s*(.*?)\\s*</" tag ">")) xml)]
    (-> (second m)
        (str/replace #"\s+" " ")
        str/trim)))

(defn- arxiv-abs-url
  "Normalizes an Atom <id> like http://arxiv.org/abs/2401.12345v2 into the
  canonical abs URL without its version suffix."
  [entry]
  (when-some [seg (second (re-find #"(?s)<id>\s*(?:https?://)?arxiv\.org/(?:abs/)?([^\s<]+?)\s*</id>" entry))]
    (str "https://arxiv.org/abs/" (str/replace seg #"v\d+$" ""))))

(defn- arxiv-fetch-one
  "One throttled API request: arXiv asks for ~3s between calls and answers
  503/429 when hurried - retry with linear backoff, fail honestly after 4."
  [q]
  (let [url (str arxiv-api "?search_query=all:"
                 (java.net.URLEncoder/encode (str "\"" q "\"") "UTF-8")
                 "&start=0&max_results=" arxiv-per-query "&sortBy=relevance")]
    (loop [attempt 0]
      (let [conn (doto ^HttpURLConnection (.openConnection (URL. url))
                   (.setRequestProperty "User-Agent" "knowledgebase-regrow/0.1 (local research)"))
            code (.getResponseCode conn)]
        (if (and (or (= code 503) (= code 429)) (< attempt 4))
          (do (.disconnect conn)
              (Thread/sleep (* 3000 (inc attempt)))
              (recur (inc attempt)))
          (try
            (slurp (.getInputStream conn))
            (finally (.disconnect conn))))))))

(defn- arxiv-parse-entry [e]
  {:title   (tag-text e "title")
   :authors (vec (map second (re-seq #"(?s)<name>\s*(.*?)\s*</name>" e)))
   :summary (tag-text e "summary")
   :abs-url (arxiv-abs-url e)})

(defn- fetch-arxiv
  "Queries export.arxiv.org once per theme and caches parsed entries in EDN,
  so re-running regrowth never re-hits the API."
  []
  (if (.exists (io/file arxiv-cache))
    (do (log "arXiv metadata cache hit:" arxiv-cache)
        (edn/read-string (slurp arxiv-cache)))
    (do
      (log "fetching arXiv metadata for" (count arxiv-queries) "themes...")
      (let [entries (atom [])]
        (doseq [q arxiv-queries]
          (Thread/sleep 3000)                                   ; arXiv API politeness
          (let [xml    (arxiv-fetch-one q)
                parsed (vec (keep (fn [entry-seq]
                                    (let [p (arxiv-parse-entry (second entry-seq))]
                                      (when (seq (:title p)) p)))
                                  (re-seq #"(?s)<entry>(.*?)</entry>" xml)))]
            (log "  theme \"" q "\": " (count parsed) "papers")
            (swap! entries (fn [acc] (into acc parsed)))))
      (let [parsed (vec @entries)]
        (when (empty? parsed) (throw (ex-info "arXiv fetch returned zero entries" {})))
        (io/make-parents (io/file arxiv-cache))
        (spit arxiv-cache (pr-str parsed))
        parsed)))))

;; --- mention matching ------------------------------------------------------------------

(defn- contains-phrase?
  "Word-boundary containment over an ALREADY-lowercased haystack via indexOf +
  boundary probes - regex-free for the miss case, which dominates."
  [^String hay ^String phrase]
  (let [n   (count hay)
        len (.length phrase)]
    (loop [i 0]
      (let [i (.indexOf hay phrase i)]
        (if (neg? i)
          false
          (let [before (if (zero? i) \space (.charAt hay (dec i)))
                j      (+ i len)
                after  (if (>= j n) \space (.charAt hay j))]
            (if (and (not (Character/isLetterOrDigit before))
                     (not (Character/isLetterOrDigit after)))
              true
              (recur (inc i)))))))))

;; --- plan (pure): the op schedule that WILL be sent over MCP ------------------------------

(def ^:private max-title-outlinks 32)     ; per-document cap on mention links
(def ^:private max-ent-cooc 400)          ; dossier<->dossier co-occurrence cap
(def ^:private max-ent-docs 40)           ; per-entity cap of linked leads in its doc
(def ^:private fork-every 25)             ; every Nth book section carries a divergent ekdosis

(defn- payload-piece [payload demiourgos]
  {:kind "payload", :payload payload, :demiourgos {"name" demiourgos}})

(defn- lead-key-of ^String [doc]
  (first (:piece-keys doc)))

(defn- wiki-docs-from [wiki]
  (vec (for [t (keys wiki)]
         (let [paras (get wiki t)]
           {:doc-key    (str "d-w|" t)
            :syntagma   t
            :maker      "wikipedia"
            :piece-keys (vec (map #(str "w|" t "|" %)
                                  (range (count paras))))
            :hay        (str/lower-case (str/join "\n" paras))}))))

(defn- section-docs-from [secs']
  (vec (for [{:keys [si display short paras]} secs']
         {:doc-key    (str "d-s|" short "|" si)
          :syntagma   display
          :maker      short
          :piece-keys (vec (map #(str "b|" short "|" si "|" %)
                                (range (count paras))))
          :hay        (str/lower-case (str/join "\n" paras))})))

(defn- paper-docs-from [papers]
  (vec (for [[n p] (map-indexed vector papers)]
         {:doc-key  (str "d-x|" n)
          :syntagma (:title p)
          :maker    "arxiv"
          ;; the lead of an arXiv document is its abstract payload
          :piece-keys [(str "ax-abs|" n)]
          :abs-key  (str "ax-abs|" n)
          :url-key  (str "ax-url|" n)
          :abs-url  (:abs-url p)
          :authors  (vec (:authors p))
          :summary  (:summary p)
          :hay      (str/lower-case
                     (str (:title p) "\n"
                          (str/join "; " (:authors p)) "\n"
                          (:summary p)))})))

(defn- mention-targets-for [wiki-docs paper-docs]
  (sort-by (fn [t] (- (count (:phrase t))))
           (reduce (fn [acc d]
                     (let [phrase (str/lower-case (:syntagma d))]
                       (if (or (< (count phrase) 4)
                               (some #(= phrase (:phrase %)) acc))
                         acc
                         (conj acc {:phrase phrase :doc-key (:doc-key d)}))))
                   []
                   (concat wiki-docs paper-docs))))

(defn- mention-pairs-for [targets docs cap]
  (apply concat
         (for [src docs]
           (take cap
                 (keep (fn [{p :phrase tk :doc-key}]
                         (when (and (not= (:doc-key src) tk)
                                    (contains-phrase? (:hay src) p))
                           [(:doc-key src) tk]))
                       targets)))))

(defn- link-specs-from [mention-pairs doc-by-key]
  (vec (for [[a b] mention-pairs]
         [(lead-key-of (get doc-by-key a))
          (lead-key-of (get doc-by-key b))])))

(defn- ent-hits-for [ents docs]
  (into {}
        (for [src docs]
          (let [idxs (vec (for [i (range (count ents))
                                :when (some #(contains-phrase?
                                              (:hay src)
                                              (str/lower-case %))
                                            (:match (nth ents i)))]
                            i))]
            [(:doc-key src) idxs]))))

(defn- ent-cooc-for [hits cap]
  (take cap
        (sort
         (distinct
          (apply concat
                 (for [hs (vals hits)]
                   (for [x hs, y hs, :when (< x y)]
                     [(min x y) (max x y)])))))))

(defn- ent-link-specs-for [ents hits doc-by-key cap-docs]
  (vec (for [i (range (count ents))]
         (let [ls (sort (for [[dk hs] hits
                              :when (some #(= i %) hs)]
                          (lead-key-of (get doc-by-key dk))))]
           {:ent-index i
            :leads     (vec (take cap-docs ls))}))))

(defn- fork-specs-for [texts section-docs every-n]
  (vec (for [[m f] (map-indexed vector (take-nth every-n section-docs))]
         (let [parent (lead-key-of f)]
           {:key        (str "ek|" m)
            :parent-key parent
            :piece      (payload-piece
                         (str (or (get texts parent) "(source paragraph)")
                              "\n[divergent reading - editorial gloss by skeptic]")
                         "editor-skeptic")}))))

(defn- vol-groups-for [books section-docs]
  (vec (for [b books]
         (let [ks (vec (sort (mapv :doc-key
                                   (filter (fn [d] (= (:maker d) (:short b)))
                                           section-docs))))]
           {:title            (str (:title b) " - whole volume")
            :maker            (:short b)
            :section-doc-keys ks}))))

(defn- methexis-keys-from [wiki-docs paper-docs]
  (vec (concat (keep lead-key-of wiki-docs)
               (map :abs-key paper-docs))))

(defn- build-plan []
  (log "prep: loading wikipedia corpus from" corpus-dir)
  (let [wiki   (load-wiki)
        _      (log "  wiki articles:" (count wiki))
        secs'  (->> books
                    (mapcat (fn [b]
                              (map #(assoc % :short (:short b))
                                   (book-sections b)))))
        _      (log "  book sections kept:" (count secs'))
        papers (fetch-arxiv)
        _      (log "  arXiv papers:" (count papers))
        entries (atom [])
        texts   (atom {})
        add-payload (fn [key text demiourgos]
                      (swap! texts assoc key text)
                      (swap! entries conj
                             {:key key, :piece (payload-piece text demiourgos)}))]
    (doseq [[title paras] wiki]
      (doseq [[i p] (map-indexed vector paras)]
        (add-payload (str "w|" title "|" i) p (author-for p))))
    (doseq [{:keys [short si paras]} secs']
      (doseq [[i p] (map-indexed vector paras)]
        (add-payload (str "b|" short "|" si "|" i) p (author-for p))))
    (doseq [[n p] (map-indexed vector papers)]
      (add-payload (str "ax-abs|" n)
                   (str (:title p) "\nAuthors: " (str/join "; " (:authors p))
                        "\nSummary: " (:summary p))
                   "arxiv"))
    (doseq [[n p] (map-indexed vector papers)]
      (swap! entries conj
             {:key   (str "ax-url|" n)
              :piece {:kind "url", :url (:abs-url p),
                      :demiourgos {"name" "arxiv"}}}))
    (doseq [[i e] (map-indexed vector entities)]
      (add-payload (str "ent|" i)
                   (str (:name e) "\ntype: " (name (:type e))
                        "\nentity dossier: hub node tying every occurrence of this term across the fused cosmos")
                   "entity-hive"))
    (let [wiki-docs    (wiki-docs-from wiki)
          section-docs (section-docs-from secs')
          paper-docs   (paper-docs-from papers)
          all-src-docs (vec (concat wiki-docs section-docs paper-docs))
          doc-by-key   (zipmap (map :doc-key all-src-docs) all-src-docs)
          targets      (mention-targets-for wiki-docs paper-docs)
          pairs        (mention-pairs-for targets all-src-docs max-title-outlinks)
          link-specs   (link-specs-from pairs doc-by-key)
          hits         (ent-hits-for entities all-src-docs)
          specs-e      (ent-link-specs-for entities hits doc-by-key max-ent-docs)
          forks        (fork-specs-for @texts section-docs fork-every)
          vols         (vol-groups-for books section-docs)
          mks          (methexis-keys-from wiki-docs paper-docs)]
      (log "  planned hyle:" (count @entries)
           "| mention links:" (count link-specs)
           "| forks:" (count forks)
           "| transclusions:" (count mks))
      (hash-map
       :wiki-docs      wiki-docs
       :section-docs   section-docs
       :paper-docs     paper-docs
       :vol-groups     vols
       :link-specs     link-specs
       :ent-link-specs specs-e
       :ent-cooc       (ent-cooc-for hits max-ent-cooc)
       :fork-specs     forks
       :methexis-keys  mks
       :entries        @entries))))


;; --- MCP session ----------------------------------------------------------------------------

(defonce !server-ref (volatile! nil))
(defonce !mcp-url    (volatile! nil))
(defonce !calls      (atom 0))

(defn- bootstrap-server!
  "Fresh EDN-backed MCP endpoint under manual persistence. The state map mirrors
  knowledgebase.mcp/build-state; wiping the target dir keeps runs deterministic."
  []
  (let [keep? (= "1" (System/getenv "KB_REGROW_KEEP"))]
    (if (.exists (io/file cosmos-path))
      (when-not keep?
        (delete-recursively! (io/file work-dir))
        (log "wiped previous regrowth workspace"))
      (io/make-parents (io/file cosmos-path))))
  (let [store-instance (edn-store/edn-store cosmos-path)
        state-map      {:cosmos (store/restore store-instance)
                        :noema  {:model        (nc/default-model)
                                 :url          (nc/default-url)
                                 :embedder     #(nc/embed % {})
                                 :sidecar-path (edn-store/sidecar-path cosmos-path)
                                 :vectors      {}}
                        :store  store-instance
                        :version 0
                        :persist-mode        "manual"
                        :persist-debounce-ms 2000}
        server         (transport/serve-mcp! (atom state-map) 0 "/mcp")]
    (vreset! !server-ref server)
    (vreset! !mcp-url (str "http://localhost:"
                           (.getPort (.getAddress ^com.sun.net.httpserver.HttpServer server))
                           "/mcp"))
    @!mcp-url))

(defn- rpc!
  "One JSON-RPC message POSTed to the loopback endpoint."
  ([method params]
   (let [body  (json/generate-string
                (cond-> {"jsonrpc" "2.0", "id" 1}
                  method (assoc "method" method)
                  params (assoc "params" params)))
         bytes (.getBytes ^String body StandardCharsets/UTF_8)
         conn  (doto ^HttpURLConnection (.openConnection (URL. @!mcp-url))
                 (.setRequestMethod "POST")
                 (.setDoOutput true)
                 (.setRequestProperty "Content-Type" "application/json"))]
     (.setFixedLengthStreamingMode conn (alength bytes))
     (with-open [os (.getOutputStream conn)]
       (.write os bytes))
     (json/parse-string (slurp (.getInputStream conn)) true))))

(defn- call!
  "tools/call through the MCP surface; fails loudly on any error result."
  [tool args]
  (let [resp (rpc! "tools/call" {"name" tool, "arguments" args})
        err  (:error resp)
        res  (:result resp)]
    (when (or err (:isError res))
      (throw (ex-info (str "MCP tools/call failed: " tool)
                      {:tool tool, :args (pr-str args), :response (pr-str resp)})))
    (swap! !calls inc)
    (some-> res :content first :text edn/read-string)))

(defn- barrier! []
  (call! "kb_persist" {}))

(defn- bulk!
  "Runs zero-arg op thunks, forcing a kb_persist barrier every `cadence` ops -
  exactly how a careful bulk client spaces its durability work."
  [label ops cadence]
  (let [ops (vec ops)
        tt0 (System/nanoTime)]
    (doseq [[i op-fn] (map-indexed vector ops)]
      (op-fn)
      (when (zero? (mod (inc i) cadence))
        (barrier!)
        (log label " progress:" (inc i) "/" (count ops))))
    (let [dt (/ (- (System/nanoTime) tt0) 1e9)]
      (log label " done:" (count ops) "ops in" (format "%.1fs" dt)
           "(" (format "%.0f" (/ (max 1 (count ops)) dt)) "ops/s)")))
  (count ops))

;; --- regrowth orchestration --------------------------------------------------------------------

(defn- excerpt ^String [x]
  (let [s (pr-str x)]
    (subs s 0 (min (count s) 700))))

(defn- spot-read!
  "Verification read - failures are reported but never abort the run."
  [label f]
  (try
    (println "-" label "->" (excerpt (f)))
    (catch Throwable e
      (println "-" label "-> FAILED:" (.getMessage e)))))

(defn- regrow! []
  (let [plan       (build-plan)
        url        (bootstrap-server!)
        initr      (rpc! "initialize"
                         ;; Ask for the MCP revision THIS server implements, by
                         ;; citing its own constant: it can no longer drift from
                         ;; the server. The literal "2024-11-05" that used to sit
                         ;; here named an HTTP+SSE transport this endpoint never
                         ;; implemented (the server negotiates and answers its
                         ;; newest supported version for anything else).
                         {"protocolVersion" (first mcp/supported-protocol-versions),
                          "capabilities" {},
                          "clientInfo" {"name" "corpus-regrow"}})
        identities (volatile! {})]

    (println "\n=== BOOTSTRAP: fresh MCP endpoint ===")
    (println "initialize -> server:" (excerpt (get-in initr [:result :serverInfo])))

    (let [resolve-addr
          (fn [k]
            (or (get @identities k)
                (throw (ex-info "unresolved logical key" {:key k, :resolved (count @identities)}))))

          admit!
          (fn [{:keys [key piece]}]
            (let [r (call! "kb_admit" {"piece" piece, "defer" true})]
              (vswap! identities assoc key (:topos r))))

          fork-call!
          (fn [{:keys [key parent-key piece]}]
            (let [r (call! "kb_fork"
                           {"parent" (resolve-addr parent-key),
                            "piece" piece,
                            "defer" true})]
              (vswap! identities assoc key (:child r))))

          link-call!
          (fn [pair]
            (call! "kb_link"
                   {"from" (resolve-addr (first pair)),
                    "to"   (resolve-addr (second pair))}))

          compose!
          (fn [res-key title maker refs]
            (let [r (call! "kb_compose"
                           {"title" title, "demiourgos" maker,
                            "refs" refs, "defer" true})]
              (vswap! identities assoc res-key (:topos r))))

          transclude!
          (fn [k]
            (call! "kb_transclude" {"source" (resolve-addr k), "defer" true}))

          counts (atom {})]

      (letfn [(phase! [label ops]
                (let [start-nano (System/nanoTime)
                      ops        (vec ops)]
                  (doseq [[i op-fn] (map-indexed vector ops)]
                    (op-fn)
                    (when (zero? (mod (inc i) persist-every))
                      (barrier!)
                      (log label " progress:" (inc i) "/" (count ops))))
                  (barrier!)
                  (swap! counts assoc label (count ops))
                  (log label " done:" (count ops) "ops in"
                       (format "%.1fs" (/ (- (System/nanoTime) start-nano) 1e9)))))]

        ;; PHASE 1 - every piece of hyle under its server-derived identity
        (println "\n=== PHASE 1: admit hyle ===")
        (phase! "admits" (for [e (:entries plan)] (fn [] (admit! e))))

        ;; PHASE 2 - divergent ekdoseis off some section leads
        (println "\n=== PHASE 2: divergent ekdoseis ===")
        (phase! "forks" (for [f (:fork-specs plan)] (fn [] (fork-call! f))))

        ;; PHASE 3 - mention-derived syndesmoi between document leads
        (println "\n=== PHASE 3: mention syndesmoi ===")
        (phase! "mention-links" (for [p (:link-specs plan)] (fn [] (link-call! p))))

        ;; PHASE 4 - entity wires: dossier<->occurrence and dossier<->dossier
        (println "\n=== PHASE 4: entity wires ===")
        (phase! "entity-links"
                (into []
                      (concat
                       (for [{i :ent-index, leads :leads} (:ent-link-specs plan),
                             lead leads]
                         (fn [] (link-call! [(str "ent|" i) lead])))
                       (for [[x y] (:ent-cooc plan)]
                         (fn [] (link-call! [(str "ent|" x) (str "ent|" y)]))))))

        ;; PHASE 5 - arrangements: wiki docs, sections, nested volumes, papers, entities
        (println "\n=== PHASE 5: syntagmata (nested arrangements) ===")
        (phase! "wiki-docs"
                (for [d (:wiki-docs plan)]
                  (fn [] (compose! (:doc-key d) (:syntagma d) (:maker d)
                                   (mapv resolve-addr (:piece-keys d))))))
        (phase! "section-docs"
                (for [d (:section-docs plan)]
                  (fn [] (compose! (:doc-key d) (:syntagma d) (:maker d)
                                   (mapv resolve-addr (:piece-keys d))))))
        (phase! "volume-docs"
                (for [vg (:vol-groups plan)]
                  (fn [] (compose! (str "v|" (:title vg)) (:title vg) (:maker vg)
                                   (mapv resolve-addr (:section-doc-keys vg))))))
        (phase! "paper-docs"
                (for [d (:paper-docs plan)]
                  (fn [] (compose! (:doc-key d) (:syntagma d) "arxiv"
                                   [(resolve-addr (:abs-key d)),
                                    (resolve-addr (:url-key d))]))))
        (phase! "entity-docs"
                (for [{i :ent-index, leads :leads} (:ent-link-specs plan)]
                  (fn [] (compose! (str "d-e|" i) (:name (nth entities i)) "entity-hive"
                                   (cons (resolve-addr (str "ent|" i))
                                         (mapv resolve-addr leads))))))

        ;; PHASE 6 - methexis anthologies over wiki leads & abstracts
        (println "\n=== PHASE 6: methexis anthologies ===")
        (phase! "transclusions"
                (for [k (:methexis-keys plan)] (fn [] (transclude! k))))
        (phase! "outline-docs"
                (list
                 (fn []
                   (compose! "d-outline-w" "Outline (Wikipedia leads)" "anthology"
                             (mapv (comp methexis-topos' resolve-addr)
                                   (keep lead-key-of (:wiki-docs plan)))))
                 (fn []
                   (compose! "d-outline-x" "Outline (arXiv abstracts)" "anthology"
                             (mapv (comp methexis-topos' resolve-addr)
                                   (map :abs-key (:paper-docs plan))))))))

      ;; final durability barrier
      (barrier!)
      (log "FINAL barrier flushed; total MCP calls:" @!calls)

      ;; ---- verification reads over the SAME channel -------------------------------------
      (println "\n=== SPOT READS (verification via MCP) ===")
      (spot-read! "kb_stats"               #(call! "kb_stats" {}))
      (spot-read! "clausewitz dossier get" #(call! "kb_hyle_get" {"topos" (resolve-addr "ent|0")}))
      (spot-read! "backlinks of dossier"   #(call! "kb_links_backlinks" {"topos" (resolve-addr "ent|0")}))
      (spot-read! "render whole volume doc"
                  #(call! "kb_syntagma_render"
                          {"topos" (resolve-addr (str "v|" (:title (first (:vol-groups plan)))))}))
      (spot-read! "search lexical war/analysis"
                  #(call! "kb_search" {"query" "clausewitz friction intelligence analysis"}))
      (spot-read! "embed warmup limit 80"  #(call! "kb_embed" {"limit" 80}))
      (spot-read! "search hybrid adversarial ml"
                  #(call! "kb_search" {"query" "machine learning systems attacked through their training data",
                                       "mode" "hybrid"}))
      (spot-read! "similar to clausewitz dossier"
                  #(call! "kb_similar" {"topos" (resolve-addr "ent|0"), "limit" 5}))
      (spot-read! "by-author anna window"
                  #(call! "kb_by_author" {"name" "anna", "limit" 3}))

      ;; ---- durability crosscheck (READ-ONLY store restore outside the protocol) -------
      (let [restored-k    (store/restore (edn-store/edn-store cosmos-path))
            hyle-restored (count (c/all-hyle restored-k))]
        (println "\n=== DURABILITY CROSSCHECK ===")
        (println "- hyle restored from disk:" hyle-restored)
        (hash-map
         :planned
         {:entries     (count (:entries plan)),
          :links       (+ (count (:link-specs plan))
                          (apply + (map #(count (:leads %)) (:ent-link-specs plan)))
                          (count (:ent-cooc plan))),
          :forks       (count (:fork-specs plan)),
          :transcludes (count (:methexis-keys plan))}
         :ops           @counts
         :mcp-calls     @!calls
         :url           url
         :hyle-restored hyle-restored)))))


;; --- entrypoint ---------------------------------------------------------------------------------

(defn -main []
  ;; AGENTS.md deployment note: JDK HttpServer leaves Nagle ON unless told otherwise;
  ;; loopback stall otherwise shows up as ~40 ms per response.
  (System/setProperty "sun.net.httpserver.nodelay" "true")
  (try
    (println "KnowledgeBase deep corpus regrowth — every mutation via the MCP surface")
    (println "=======================================================================")
    (let [report (regrow!)]
      (io/make-parents (io/file report-path))
      (spit report-path (pr-str report))
      (println "\nreport written to" report-path))
    (catch Throwable e
      (println "REGROWTH FAILED:" (.getMessage e))
      (.printStackTrace e))
    (finally
      (when-some [^com.sun.net.httpserver.HttpServer s @!server-ref]
        (.stop s 0)))))

