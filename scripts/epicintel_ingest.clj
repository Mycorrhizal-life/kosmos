(ns epicintel-ingest
  "Ingests the EpicIntel codebase (/home/example/EpicIntel) into the
   existing regrow cosmos - through the MCP surface only.

   This time we are dealing with CODE: every source file becomes a :code
   piece of hyle (a payload-bearing kind served by the :default identity
   recipe - no core change needed), arranged into documents and nested
   packages, wired by three REAL structural layers:

     - import graph      module A imports module B -> syndesmos A->B
                         (Python `import` / `from` statements parsed per file,
                          relative imports resolved)
     - test mirroring    tests/test_x.py -> the module whose stem is x
     - concept bridges   code-flavored dossiers (Maltego, DNS, SOCKS...)
                         co-linked with each other AND with the pre-existing
                         OSINT/threat-intelligence dossiers whenever their
                         trigger phrases appear in the sources

   Additive discipline: the backing store target/bench/regrow/cosmos.edn is
   NEVER wiped here (KB_INGEST_FRESH=1 forces a wipe); content-addressed
   re-admits are idempotent so re-running converges.

   Run from repo root:
     clojure -J-Xmx6g -M -e \"(load-file \\\"scripts/epicintel_ingest.clj\\\") ((resolve 'epicintel-ingest/-main))\""
  (:require [cheshire.core :as json]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [knowledgebase.mcp :as mcp]
            [knowledgebase.store :as store]
            [knowledgebase.store.edn :as edn-store]
            [knowledgebase.transport.http :as transport]
            [knowledgebase.transport.noema-client :as nc])
  (:import (java.io File)
           (java.net HttpURLConnection URL)
           (java.nio.charset StandardCharsets)
           (java.security MessageDigest)))

;; --- config ---------------------------------------------------------------------

(def ^:private repo-root    "/home/example/EpicIntel")
(def ^:private work-dir     "target/bench/regrow")
(def ^:private cosmos-path  (str work-dir "/cosmos.edn"))
(def ^:private report-path  (str work-dir "/report-epicintel.edn"))
(def ^:private persist-every 400)

(def ^:private max-package-hub 40)

;; Concept layer for CODE artifacts; bridge entries tie code docs into the
;; pre-existing regrow-cosmos entity dossiers when triggers appear in sources.
(def ^:private code-concepts
  [{:name "Maltego"             :match ["maltego"]}
   {:name "Graph visualization" :match ["graph visualization" "canvas" "node-link diagram"]}
   {:name "Qt / PySide6"        :match ["pyside6" "qwidget" "qgraphicsscene"]}
   {:name "DNS protocol"        :match ["dns" "domain name system" "nameserver" "mx record"]}
   {:name "SOCKS proxy"         :match ["socks" "proxy chain"]}
   {:name "Software testing"    :match ["pytest" "unit test"]}])

(def ^:private bridges-to-existing
  ;; phrase -> NAME of a pre-existing dossier admitted by corpus_regrow;
  ;; its server-side address is bound at runtime via MCP reads (never guessed)
  {"open-source intelligence" "Open-Source Intelligence"
   "osint"                    "Open-Source Intelligence"
   "threat intelligence"      "Cyber Threat Intelligence"
   "social engineering"       "Social Engineering"
   "phishing"                 "Phishing"
   "machine learning"         "Machine Learning"})

;; --- generic helpers --------------------------------------------------------------

(def ^:private t0 (System/nanoTime))

(defn- since-start-s ^double []
  (/ (- (System/nanoTime) t0) 1e9))

(defn- log [& xs]
  (apply println (format "[%7.1fs]" (since-start-s)) xs))

(defn- hex-digest ^String [^String s]
  (let [md (MessageDigest/getInstance "SHA-256")]
    (apply str (map #(format "%02x" %) (.digest md (.getBytes s StandardCharsets/UTF_8))))))

(defn- contains-phrase?
  "Word-boundary containment over a lowercased haystack."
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

(defn- methexis-topos' [source-topos]
  (hex-digest (str "methexis|" source-topos)))

;; --- collection -------------------------------------------------------------------

(def ^:private skip-dirs
  #{".venv" ".git" "graphify-out" ".pytest_cache" "__pycache__"
    ".kilo" ".superpowers" ".worktrees" "reports"})

(def ^:private ext-lang
  {".py" "python", ".md" "markdown", ".toml" "toml",
   ".epicintel" "epicintel-project-json"})

(defn- lang-for ^String [^String fname]
  (some (fn [[ext lang]]
          (when (.endsWith fname ext) lang))
        (seq ext-lang)))

(defn- collect-files []
  (letfn [(walk [^File d prefix acc]
            (reduce
             (fn [acc' ^File f]
               (cond
                 (.isDirectory f)
                 (if (contains? skip-dirs (.getName f))
                   acc'
                   (walk f
                         (if (str/blank? prefix)
                           (.getName f)
                           (str prefix "/" (.getName f)))
                         acc'))

                 (some? (lang-for (.getName f)))
                 (conj acc'
                       {:rel  (if (str/blank? prefix)
                                (.getName f)
                                (str prefix "/" (.getName f)))
                        :lang (lang-for (.getName f))})

                 :else acc'))
             acc
             (.listFiles d)))]
    (vec (sort-by :rel (walk (io/file repo-root) "" [])))))

;; --- python import parsing -----------------------------------------------------------

(defn- module-name-of ^String [rel]
  (-> rel
      (str/replace #"\.py$" "")
      (str/replace #"/__init__$" "")
      (str/replace #"/" ".")))

(defn- python-imports
  "Dotted module names imported by one source file: absolute imports handled
  directly, relative `.x` ones resolved against the file's own package."
  [rel text]
  (let [[_ dirpart] (re-find #"^(.*)/[^/]+$" rel)
        pkg-prefix  (or dirpart "")
        pkg-dotted  (when pkg-prefix (str/replace pkg-prefix "/" "."))
        abs?        #(and (str/starts-with? % "epicintel")
                          (not (str/includes? % "..")))
        resolve-one (fn [tok]
                      (cond
                        (abs? tok) tok
                        (or (= tok "tests")
                            (str/starts-with? tok "tests.")) tok
                        (str/starts-with? tok "..") nil
                        (and (str/starts-with? tok ".") pkg-dotted)
                        (str pkg-dotted (subs tok 1))
                        :else nil))]
    (set
     (concat
      ;; `from X.Y import z` candidates: X.Y and X.Y.z both plausible modules
      (for [[_ mod]  (re-seq #"(?m)^[\t ]*from[\t ]+([.\w]+)[\t ]+import" text)
            resolved [(resolve-one mod)] :when resolved]
        resolved)
      ;; plain statements: `import epicintel.x` / `import tests.x`
      (for [[_ nms]  (re-seq #"(?m)^[\t ]*import[\t ]+([\w\.]+(?:\s*,\s*[\w\.]+)*)" text)
            nm       (map str/trim (str/split nms #","))
            resolved [(when (re-find #"^(epicintel|tests)" nm) nm)] :when resolved]
        resolved)))))

;; --- plan (pure) -----------------------------------------------------------------------

(defn- payload-piece
  ([payload] (payload-piece payload "epicintel-git"))
  ([payload demiourgos]
   {:kind "code", :payload payload, :demiourgos {"name" demiourgos}}))

(defn- package-group-of
  "Structural grouping of files: epicintel/<pkg>/... -> 'epicintel.<pkg>',
  other dirs keep their first path component, top-level files -> '(root)'."
  [rel]
  (let [segs (str/split rel #"/")]
    (cond
      (= 1 (count segs)) "(root)"
      (= "epicintel" (first segs)) (str/join "." (take 2 segs))
      :else (first segs))))

(defn- build-plan []
  (log "collecting EpicIntel sources under" repo-root)
  (let [files (vec (sort-by :rel (collect-files)))
        _     (log "  files:" (count files)
                   "| langs:" (frequencies (map :lang files)))

        ;; ---- hyle admission schedule -------------------------------------------------
        text-by-rel
        (into {} (for [{r :rel} files] [r (slurp (io/file repo-root r))]))

        entries
        (vec (concat
              (for [{r :rel, l :lang} files]
                {:key   (str "ci|" r),
                 :piece (-> (payload-piece (get text-by-rel r))
                            (assoc :path r :lang l))})
              (for [[i c] (map-indexed vector code-concepts)]
                {:key   (str "cent|" i),
                 :piece (payload-piece
                         (str (:name c)
                              "\ntype: concept (code layer)"
                              "\nentity dossier: hub node for this recurring term across EpicIntel sources")
                         "epicintel-analysis")})))

        ;; ---- link layers ---------------------------------------------------------------
        mod->key
        (zipmap (map #(module-name-of (:rel %))
                     (filter #(= "python" (:lang %)) files))
                (map #(str "ci|" (:rel %))
                     (filter #(= "python" (:lang %)) files)))

        import-links
        (vec
         (distinct
          (for [{r :rel, l :lang} files
                :when (= "python" l)
                m (seq (python-imports r (get text-by-rel r)))
                tk (keep identity [(get mod->key m)])
                :when (not= tk (str "ci|" r))]
            [(str "ci|" r) tk])))

        test-links
        (vec
         (distinct
          (for [{r :rel} files
                :let [stem (second (re-find #"tests/test_(.+)\.py$" r))]
                :when stem
                mk (filter #(str/ends-with? % (str "." stem)) (keys mod->key))]
            [(str "ci|" r) (get mod->key mk)])))

        lower-text
        (zipmap (keys text-by-rel) (map str/lower-case (vals text-by-rel)))

        concept-links
        (vec
         (for [{r :rel} files
               idx (range (count code-concepts))
               :let [c (nth code-concepts idx)]
               :when (some #(contains-phrase? (get lower-text r) (str/lower-case %))
                           (:match c))]
           [(str "cent|" idx) (str "ci|" r)]))

        bridge-links
        (vec
         (distinct
          (for [{r :rel} files
                [p nm] bridges-to-existing
                :when (contains-phrase? (get lower-text r) p)]
            [(str "e-dossier|" nm) (str "ci|" r)])))

        concept-cooc
        (vec
         (distinct
          (for [{r :rel} files
                x (range (count code-concepts))
                y (range (count code-concepts))
                :when (< x y)
                :when (every? #(some (fn [m]
                                       (contains-phrase? (get lower-text r)
                                                         (str/lower-case m)))
                                     (:match (nth code-concepts %)))
                             [x y])]
            [x y])))

        ;; ---- arrangements ------------------------------------------------------------------
        module-docs
        (vec (for [{r :rel} files]
               {:doc-key    (str "cd|" r),
                :syntagma   r,
                :maker      "epicintel",
                :piece-keys [(str "ci|" r)]}))

        grouped
        (group-by #(package-group-of (:rel %)) files)

        package-docs
        (vec
         (for [g (keys grouped)]
           {:doc-key    (str "cpkg|" g),
            :syntagma   g,
            :maker      "epicintel",
            :file-keys  (vec (sort (map :rel (get grouped g))))}))

        repo-volume
        {:doc-key   "crepo",
         :syntagma  "EpicIntel - whole repository",
         :maker     "epicintel",
         :package-keys (vec (sort (map :doc-key package-docs)))}

        transclude-keys
        (vec (concat
              (for [{r :rel} files
                    :when (#{"README.md" "pyproject.toml"} r)]
                (str "ci|" r))
              (for [{r :rel} files
                    :when (str/ends-with? r ".epicintel")]
                (str "ci|" r))))]

    (log "planned: hyle" (count entries)
         "| import links" (count import-links)
         "| test links" (count test-links)
         "| concept wires" (count concept-links)
         "| cross-cosmos bridges" (count bridge-links)
         "| transclusions" (count transclude-keys))
    (hash-map
     :files files,
     :text-by-rel text-by-rel,
     :entries entries,
     :mod->key mod->key,
     :import-links import-links,
     :test-links test-links,
     :concept-links concept-links,
     :bridge-links bridge-links,
     :concept-cooc concept-cooc,
     :module-docs module-docs,
     :package-docs package-docs,
     :repo-volume repo-volume,
     :transclude-keys transclude-keys)))

;; --- MCP session ----------------------------------------------------------------------------

(defonce !server-ref (volatile! nil))
(defonce !mcp-url    (volatile! nil))
(defonce !calls      (atom 0))

(defn- bootstrap-server!
  "MCP endpoint over the EXISTING cosmos store. Wipes only on explicit
  KB_INGEST_FRESH=1; the additive default keeps prior corpus work intact."
  []
  (let [fresh? (= "1" (System/getenv "KB_INGEST_FRESH"))]
    (if (and fresh? (.exists (io/file cosmos-path)))
      (do
        (.delete (io/file cosmos-path))
        (log "KB_INGEST_FRESH=1: wiped previous cosmos")))
    (when-not (.exists (io/file cosmos-path))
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
    (vreset! !mcp-url
             (str "http://localhost:"
                  (.getPort (.getAddress ^com.sun.net.httpserver.HttpServer server))
                  "/mcp"))
    @!mcp-url))

(defn- rpc! [method params]
  (let [body  (json/generate-string
               {"jsonrpc" "2.0", "id" 1, "method" method, "params" params})
        bytes (.getBytes ^String body StandardCharsets/UTF_8)
        conn  (doto ^HttpURLConnection (.openConnection (URL. @!mcp-url))
                (.setRequestMethod "POST")
                (.setDoOutput true)
                (.setRequestProperty "Content-Type" "application/json"))]
    (.setFixedLengthStreamingMode conn (alength bytes))
    (with-open [os (.getOutputStream conn)]
      (.write os bytes))
    (json/parse-string (slurp (.getInputStream conn)) true)))

(defn- call! [tool args]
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

(defn- bulk! [label ops cadence]
  (let [ops (vec ops)
        tt0 (System/nanoTime)]
    (doseq [[i op-fn] (map-indexed vector ops)]
      (op-fn)
      (when (zero? (mod (inc i) cadence))
        (barrier!)
        (log label " progress:" (inc i) "/" (count ops))))
    (barrier!)
    (log label " done:" (count ops) "ops in"
         (format "%.1fs" (/ (- (System/nanoTime) tt0) 1e9))))
  (count ops))

;; --- orchestration -------------------------------------------------------------------------------

(defn- excerpt ^String [x]
  (let [s (pr-str x)]
    (subs s 0 (min (count s) 700))))

(defn- spot-read! [label f]
  (try
    (println "-" label "->" (excerpt (f)))
    (catch Throwable e
      (println "-" label "-> FAILED:" (.getMessage e)))))

(defn- ingest! []
  (let [plan    (build-plan)
        url     (bootstrap-server!)
        initr   (rpc! "initialize"
                      ;; Cite the server's own constant for the MCP revision it
                      ;; implements, so this driver cannot drift from it: the
                      ;; literal "2024-11-05" that used to sit here named an
                      ;; HTTP+SSE transport this endpoint never implemented.
                      {"protocolVersion" (first mcp/supported-protocol-versions),
                       "capabilities" {},
                       "clientInfo" {"name" "epicintel-ingest"}})
        idents  (volatile! {})]

    (println "\n=== BOOTSTRAP: MCP endpoint over EXISTING cosmos ===")
    (println "initialize -> server:" (excerpt (get-in initr [:result :serverInfo])))

    (let [resolve
          (fn [k]
            (or (get @idents k)
                (throw (ex-info "unresolved logical key"
                                {:key k, :resolved (count @idents)}))))

          admit!
          (fn [{k :key, p :piece}]
            (let [r (call! "kb_admit" {"piece" p, "defer" true})]
              (vswap! idents assoc k (:topos r))))

          link-call!
          (fn [[fk tk]]
            (call! "kb_link" {"from" (resolve fk), "to" (resolve tk)}))

          compose!
          (fn [rk title maker refs]
            (let [r (call! "kb_compose"
                           {"title" title, "demiourgos" maker,
                            "refs" refs, "defer" true})]
              (vswap! idents assoc rk (:topos r))))

          transclude!
          (fn [k]
            (call! "kb_transclude" {"source" (resolve k), "defer" true}))

          counts (atom {})]

      ;; PHASE 1 - admit all EpicIntel hyle (idempotent on re-run)
      (println "\n=== PHASE 1: admit code hyle ===")
      (swap! counts assoc :admits
             (bulk! "admit" (map #(fn [] (admit! %)) (:entries plan)) persist-every))

      ;; PHASE 1.5 - bind EXISTING dossier addresses through MCP reads only:
      ;; list entity-hive provenance, fetch each piece, match dossier names
      (when-some [wanted (seq (set (map #(second (str/split % #"\|"))
                                        (map first (:bridge-links plan)))))]
        (println "\n=== PHASE 1.5: bind existing dossiers ===")
        (let [{topoi :topoi, total :total}
              (call! "kb_by_author" {"name" "entity-hive", "limit" 200})
              wanted? (set wanted)]
          (log "entity-hive authored pieces:" total)
          (doseq [t topoi]
            (let [piece (call! "kb_hyle_get" {"topos" t})
                  name' (first (str/split (str (:payload piece)) #"\n"))]
              (when (contains? wanted? name')
                (vswap! idents assoc (str "e-dossier|" name') t))))
          (let [bound (count @idents)]
            (doseq [w wanted]
              (when-not (get @idents (str "e-dossier|" w))
                (throw (ex-info "wanted dossier not found among entity-hive pieces"
                                {:name w}))))
            (log "bound" bound "existing dossier addresses via MCP reads"))))

      ;; PHASE 2 - structural wires: imports, test mirrors, concepts, bridges
      (println "\n=== PHASE 2: syndesmoi (imports / tests / concepts) ===")
      (let [pairs (vec (concat (:import-links plan)
                               (:test-links plan)
                               (:concept-links plan)
                               (map (fn [[x y]]
                                      [(str "cent|" x) (str "cent|" y)])
                                    (:concept-cooc plan))
                               (:bridge-links plan)))]
        (swap! counts assoc :links
               (bulk! "link" (map #(fn [] (link-call! %)) pairs) persist-every)))

      ;; PHASE 3 - one syntagma per source file
      (println "\n=== PHASE 3: module documents ===")
      (swap! counts assoc :module-docs
             (bulk! "compose-modules"
                    (map (fn [d]
                           (fn [] (compose! (:doc-key d) (:syntagma d) (:maker d)
                                            [(resolve (first (:piece-keys d)))])))
                         (:module-docs plan))
                    persist-every))

      ;; PHASE 4 - nested packages over module docs, then the repo volume,
      ;; then entity-hub documents for the code concepts
      (println "\n=== PHASE 4: packages + repository volume + entity hubs ===")
      (swap! counts assoc :package-docs
             (bulk! "compose-packages"
                    (map (fn [pd]
                           (fn [] (compose! (:doc-key pd) (:syntagma pd) (:maker pd)
                                            (mapv resolve
                                                  (map #(str "cd|" %)
                                                       (:file-keys pd))))))
                         (:package-docs plan))
                    persist-every))

      (let [rv  (:repo-volume plan)
            rvd (:doc-key rv)]
        (swap! counts assoc :repo-docs
               (bulk! "compose-repo"
                      [(fn []
                         (compose! rvd (:syntagma rv) (:maker rv)
                                   (mapv resolve (:package-keys rv))))]
                      persist-every)))

      (let [entity-hub-ops
            (vec
             (for [idx (range (count code-concepts))]
               (let [ck    (str "cent|" idx)
                     nm    (:name (nth code-concepts idx))
                     leads (vec (take max-package-hub
                                      (sort (map second
                                                 (filter #(= ck (first %))
                                                         (concat (:concept-links plan)
                                                                 (:bridge-links plan)))))))]
                 (fn []
                   (compose! (str "cd-e|" idx) nm "epicintel-analysis"
                             (cons (resolve ck) (mapv resolve leads)))))))]
        (swap! counts assoc :entity-docs
               (bulk! "compose-entity-hubs" entity-hub-ops persist-every)))

      ;; PHASE 5 - methexis: true transclusions of root artifacts + studies,
      ;; then a Code Atlas anthology over their participation addresses
      (println "\n=== PHASE 5: methexis - Code Atlas ===")
      (swap! counts assoc :transclusions
             (bulk! "transclude"
                    (map #(fn [] (transclude! %)) (:transclude-keys plan))
                    persist-every))
      (swap! counts assoc :outline-docs
             (bulk! "compose-atlas"
                    [(fn []
                       (compose! "c-outline"
                                 "Code Atlas (EpicIntel roots)"
                                 "anthology"
                                 (mapv (comp methexis-topos' resolve)
                                       (:transclude-keys plan))))]
                    persist-every))

      ;; final durability barrier
      (barrier!)
      (log "FINAL barrier flushed; total MCP calls:" @!calls)

      ;; verification reads over the SAME MCP channel
      (println "\n=== SPOT READS ===")
      (spot-read! "kb_stats" #(call! "kb_stats" {}))
      (spot-read! "search transforms"
                  #(call! "kb_search" {"query" "transform selection registry dns proxy"}))
      (spot-read! "embed warmup limit 100" #(call! "kb_embed" {"limit" 100}))
      (spot-read! "hybrid maltego-style graph search"
                  #(call! "kb_search"
                          {"query" "maltego style transform graph canvas",
                           "mode" "hybrid"}))
      (spot-read! "by-author epicintel-analysis window"
                  #(call! "kb_by_author" {"name" "epicintel-analysis", "limit" 8}))

      ;; durability crosscheck - READ-ONLY restore outside the protocol
      (let [restored-k    (store/restore (edn-store/edn-store cosmos-path))
            hyle-restored (count (:hyle restored-k))]
        (println "\n=== DURABILITY CROSSCHECK ===")
        (println "- hyle restored from disk:" hyle-restored)
        {:ops @counts, :mcp-calls @!calls, :url url,
         :hyle-restored hyle-restored}))))


;; --- entrypoint ---------------------------------------------------------------------------------

(defn -main []
  (System/setProperty "sun.net.httpserver.nodelay" "true")
  (try
    (println "EpicIntel ingestion — every mutation via the MCP surface")
    (println "=====================================================")
    (let [report (ingest!)]
      (io/make-parents (io/file report-path))
      (spit report-path (pr-str report))
      (println "\nreport written to" report-path))
    (catch Throwable e
      (println "INGEST FAILED:" (.getMessage e))
      (.printStackTrace e))
    (finally
      (when-some [^com.sun.net.httpserver.HttpServer s @!server-ref]
        (.stop s 0)))))

