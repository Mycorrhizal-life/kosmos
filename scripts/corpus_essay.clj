(ns corpus-essay
  "Composes 'EpicIntel and the Art of Knowing' - an essay anthologizing the
   fused cosmos - entirely through the MCP surface (read tools for discovery,
   kb_transclude for every borrowed element, kb_admit for connective prose,
   kb_compose for the arrangement, kb_persist as durability barrier).

   Methexis is the load-bearing device: nearly every cited paragraph or
   entity dossier enters the essay as an identity-transparent participation,
   never a copy."
  (:require [cheshire.core :as json]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [knowledgebase.store :as store]
            [knowledgebase.store.edn :as edn-store]
            [knowledgebase.transport.http :as transport]
            [knowledgebase.transport.noema-client :as nc])
  (:import (java.net HttpURLConnection URL)))

(def ^:private cosmos-path "target/bench/regrow/cosmos.edn")

;; --- session ------------------------------------------------------------------

(defonce !srv (volatile! nil))
(defonce !url (volatile! nil))
(defn- log [& xs] (apply println xs))

(defn- boot! []
  (let [store (edn-store/edn-store cosmos-path)
        state {:cosmos  (store/restore store)
               :noema   {:model        (nc/default-model)
                         :url          (nc/default-url)
                         :embedder     #(nc/embed % {})
                         :sidecar-path (edn-store/sidecar-path cosmos-path)
                         :vectors      {}}
               :store   store
               :version 0
               :persist-mode        "manual"
               :persist-debounce-ms 2000}
        srv  (transport/serve-mcp! (atom state) 0 "/mcp")]
    (vreset! !srv srv)
    (vreset! !url (str "http://localhost:"
                       (.getPort (.getAddress ^com.sun.net.httpserver.HttpServer srv))
                       "/mcp"))
    @!url))

(defn- call!
  ([tool args]
   (let [body  (json/generate-string {"jsonrpc" "2.0", "id" 1,
                                      "method" "tools/call",
                                      "params" {"name" tool, "arguments" args}})
         bytes (.getBytes ^String body "UTF-8")
         conn  (doto ^HttpURLConnection (.openConnection (URL. @!url))
                 (.setRequestMethod "POST")
                 (.setDoOutput true)
                 (.setRequestProperty "Content-Type" "application/json"))]
     (.setFixedLengthStreamingMode conn (alength bytes))
     (with-open [os (.getOutputStream conn)] (.write os bytes))
     (let [resp (json/parse-string (slurp (.getInputStream conn)) true)
           res  (:result resp)]
       (when (or (:error resp) (:isError res))
         (throw (ex-info (str tool " failed") {:resp (pr-str resp)})))
       (some-> res :content first :text edn/read-string)))))

;; --- discovery ----------------------------------------------------------------

(defn- dossier-by-name [name]
  (let [{topoi :topoi} (call! "kb_by_author" {"name" "entity-hive" "limit" 200})]
    (some (fn [t]
            (let [p (call! "kb_hyle_get" {"topos" t})]
              (when (= name (first (str/split-lines (str (:payload p))))) t)))
          topoi)))

(defn- code-dossier-by-name [name]
  ;; concept dossiers authored by epicintel-analysis are :code pieces
  (let [{topoi :topoi} (call! "kb_by_author"
                              {"name" "epicintel-analysis" "limit" 100})]
    (some (fn [t]
            (let [p (call! "kb_hyle_get" {"topos" t})]
              (when (= name (first (str/split-lines (str (:payload p))))) t)))
          topoi)))

(defn- best-prose
  "First substantial payload paragraph answering ANY of the queries."
  [& queries]
  (some
   (fn [q]
     (some
      (fn [h]
        (let [p (call! "kb_hyle_get" {"topos" (:topos h)})
              s (str (:payload p))]
          (when (> (count s) 150)
            {:topos (:topos h) :preview s})))
      (take 6 (call! "kb_search" {"query" q}))))
   queries))

(defn- snippet-of [topos]
  (subs (str (:payload (call! "kb_hyle_get" {"topos" topos})))
        0 (min 160 (count (str (:payload (call! "kb_hyle_get" {"topos" topos})))))))

(defn- hex-methexis [src]
  (let [md (java.security.MessageDigest/getInstance "SHA-256")]
    (apply str (map #(format "%02x" %)
                    (.digest md (.getBytes (str "methexis|" src) "UTF-8"))))))


;; --- essay assembly -------------------------------------------------------------

(def ^:private title "EpicIntel and the Art of Knowing - a cosmopolitan essay")

(defn -main []
  (System/setProperty "sun.net.httpserver.nodelay" "true")
  (log "== boot ==" (boot!))

  ;; ---------- DISCOVERY (reads only) ----------
  (log "\n== discovering hubs ==")
  (def ^:dynamic *marks* (atom []))

  (let [;; corpus-layer dossiers (entity-hive)
        osint      (dossier-by-name "Open-Source Intelligence")
        cti        (dossier-by-name "Cyber Threat Intelligence")
        phishing   (dossier-by-name "Phishing")
        soceng     (dossier-by-name "Social Engineering")
        ml         (dossier-by-name "Machine Learning")
        memex      (dossier-by-name "Memex")
        xanadu     (dossier-by-name "Project Xanadu")
        transcl    (dossier-by-name "Transclusion")
        ;; code-layer dossiers (epicintel-analysis)
        maltego    (code-dossier-by-name "Maltego")
        dns-c      (code-dossier-by-name "DNS protocol")
        socks-c    (code-dossier-by-name "SOCKS proxy")

        _ (doseq [[n v] {"OSINT" osint "CTI" cti "Phish" phishing "SocEng" soceng
                         "ML" ml "Memex" memex "Xanadu" xanadu "Transcl" transcl
                         "Maltego" maltego "DNS" dns-c "SOCKS" socks-c}]
            (log "  " n "->" v))

        ;; related PROSE anchors (one paragraph each)
        osint-pick  (best-prose "open-source intelligence analysts sources")
        osint-para  (:topos osint-pick)
        _           (log "  OSINT para preview:"
                         (subs (str (:preview osint-pick)) 0 (min 80 (count (str (:preview osint-pick))))))
        phish-para  (get (best-prose "phishing email lure victim"
                                     "phishing attack credential") :topos)
        war-para    (get (best-prose "information warfare"
                                     "war as continuation of politics") :topos)
        _           (log "  prose anchors:" osint-para phish-para war-para)

        ;; the essay's opening into EpicIntel: its README lives in the cosmos;
        ;; find it through the OSINT dossier's own wires instead of guessing
        readme      (some #(when (= "README.md"
                                   (:path (call! "kb_hyle_get" {"topos" %}))) %)
                          (seq (call! "kb_links_from" {"topos" osint})))
        _           (log "  EpicIntel README via OSINT wire:" readme)]

    ;; ---------- AUTHORING (methexis-first) ----------
    (log "\n== transcluding borrowed elements ==")

    (letfn [(T [label topos]
              (if topos
                (do (call! "kb_transclude" {"source" topos "defer" true})
                    (swap! *marks* conj [label :metex topos])
                    [:m label topos])
                (do (swap! *marks* conj [label :missing])
                    nil)))
            (A [text]
              (let [{t :topos} (call! "kb_admit"
                                      {"piece" {:kind "payload" :payload text
                                                :demiourgos {"name" "essayist"}}
                                       "defer" true})
                    _ (swap! *marks* conj [(subs text 0 24) :fresh t])]
                [:a t]))]

      ;; gather all elements FIRST (ordered), then compute their methexis addrs
      (def ^:dynamic *sequence*
        (vec
         (concat
          [(A "Place a typed dot on a canvas and ask it a question: this is the whole epistemology of EpicIntel, a local-first, Maltego-style intelligence graph. But no tool reasons alone - this essay walks the lattice around it, quoting the cosmos it now inhabits.")

           (T "EpicIntel README (source)" readme)
           (T "«Maltego» dossier" maltego)
           (T "«OSINT» dossier" osint)
           (T "OSINT paragraph" osint-para)]

          [(A "What the canvas asks of DNS lookups and SOCKS proxies, the older literature asks of sources and methods:")

           (T "«Cyber Threat Intelligence» dossier" cti)
           (T "phishing paragraph" phish-para)
           (T "«Phishing» dossier" phishing)
           (T "«Social Engineering» dossier" soceng)]

          [(A "Machine learning enters both sides of this story - automating the analyst and arming the adversary:")

           (T "«Machine Learning» dossier" ml)
           (T "information-warfare paragraph" war-para)]

          [(A "And beneath method lies memory. Vannevar Bush's membrane, Nelson's fold, and this system's participation device - the same content knowably in more than one place:")

           (T "«Memex» dossier" memex)
           (T "«Project Xanadu» dossier" xanadu)
           (T "«Transclusion» dossier" transcl)]

          [(A "This essay itself practices what it preaches: every quotation above is a methexis, not a copy - the dossier keeps one address; the essay merely points at it.")])))

      (log "  sequence planned:" (count *sequence*) "entries")

      ;; transclusions are ALREADY issued inside T; now persist + compose
      (call! "kb_persist" {})

      (let [refs (remove nil?
                         (for [e *sequence*]
                           (cond
                             (and (vector? e) (= :a (first e))) (second e)
                             (and (vector? e) (= :m (first e)))
                             (do (log "   methexis addr for" (nth e 1)
                                      "->" (hex-methexis (nth e 2)))
                                 (hex-methexis (nth e 2)))
                             :else (do (log "   SKIP malformed entry" (pr-str e)) nil))))]

        (log "== composing ==")
        (let [r (call! "kb_compose"
                       {"title" title, "demiourgos" "essayist",
                        "refs" refs, "defer" true})]
          (log "  address:" (:topos r))
          (call! "kb_persist" {})

          ;; ---------- VERIFICATION ----------
          (log "\n== rendered head ==")
          (let [rendered (call! "kb_syntagma_render" {"topos" (:topos r)})]
            (doseq [[i {:keys [ref piece]}] (map-indexed vector (take 6 rendered))]
              (println (format "%2d. %s %s"
                               (inc i)
                               (if (= :methexis (:kind piece)) "(METHEXIS)" "(original)")
                               (cond
                                 (:path piece)      (str "[:code] " (:path piece))
                                 (:title piece)     (str "[doc] " (:title piece))
                                 (:payload piece)   (let [s (str (:payload piece))]
                                                      (subs s 0 (min 110 (count s))))
                                 :else "")))))

          (spit "target/bench/regrow/report-essay.edn"
                (pr-str {:title title :address (:topos r)
                         :elements (mapv #(let [[k a b] %]
                                            {:label k :type a :topos b})
                                         @*marks*)}))
          (log "\nreport: target/bench/regrow/report-essay.edn"))))))

(corpus-essay/-main)
