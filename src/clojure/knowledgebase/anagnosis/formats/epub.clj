(ns knowledgebase.anagnosis.formats.epub
  "EPUB adapter: read the ZIP container from IN-MEMORY bytes with the JDK's
  ZipInputStream, resolve META-INF/container.xml -> OPF package, and walk the
  spine itemref order through the existing HTML adapter (jsoup). No file,
  network or process access; malformed containers are a loud
  `:malformed-document` error.

  The container is a ZIP; only the small XML/XHTML entries needed for reading
  are materialized. The OPF spine order is authoritative (`itemref/@idref` ->
  `manifest/item/@href`), never directory order. Chapter `<title>` elements are
  ignored in favour of the OPF `<dc:title>`; the first level-1 heading is the
  fallback when the OPF has no title. EPUB has no page objects, so this adapter
  emits no `:page-break` blocks; the HTML block vocabulary is reused verbatim."
  (:require [clojure.string :as str]
            [knowledgebase.anagnosis.formats.html :as html]
            [knowledgebase.anagnosis.spi :as spi])
  (:import (java.io ByteArrayInputStream)
           (java.nio.charset StandardCharsets)
           (java.util.zip ZipEntry ZipInputStream)
           (javax.xml.parsers DocumentBuilderFactory)
           (org.w3c.dom Document Element Node NodeList)))

(def ^:private container-entry "META-INF/container.xml")

(defn- read-needed-entries
  "Read the ZIP entries this adapter can use: container/OPF/XML and HTML/XHTML.
  Images, CSS and fonts are skipped without being materialized."
  [^bytes bytes]
  (with-open [z (ZipInputStream. (ByteArrayInputStream. bytes))]
    (loop [entries {}]
      (if-some [^ZipEntry e (.getNextEntry z)]
        (let [name (.getName e)
              lower (str/lower-case name)
              wanted? (or (= name container-entry)
                          (str/ends-with? lower ".opf")
                          (str/ends-with? lower ".xhtml")
                          (str/ends-with? lower ".html")
                          (str/ends-with? lower ".htm")
                          (str/ends-with? lower ".xml")
                          (= lower "mimetype"))]
          (recur (if wanted?
                   (assoc entries name (.readAllBytes z))
                   entries)))
        entries))))

(defn- set-feature! [^DocumentBuilderFactory f k v]
  (try (.setFeature f k v) (catch Exception _ nil)))

(defn- parse-xml ^Document [^bytes bs]
  (let [f (doto (DocumentBuilderFactory/newInstance)
            (.setNamespaceAware true)
            (.setExpandEntityReferences false))]
    (set-feature! f "http://apache.org/xml/features/disallow-doctype-decl" true)
    (set-feature! f "http://xml.org/sax/features/external-general-entities" false)
    (set-feature! f "http://xml.org/sax/features/external-parameter-entities" false)
    (.parse (.newDocumentBuilder f) (ByteArrayInputStream. bs))))

(defn- elements [^Node n]
  (let [^NodeList nl (.getChildNodes n)]
    (->> (range (.getLength nl))
         (map #(.item nl %))
         (filter #(= Node/ELEMENT_NODE (.getNodeType ^Node %))))))

(defn- by-local [^Node n local]
  (->> (elements n)
       (filter #(= local (.getLocalName ^Element %)))))

(defn- first-by-local [^Node n local]
  (first (by-local n local)))

(defn- descendants-by-local [^Node n local]
  (let [^NodeList nl (.getElementsByTagNameNS n "*" local)]
    (->> (range (.getLength nl)) (map #(.item nl %)))))

(defn- attr [^Element e name]
  (when-some [v (.getAttribute e name)]
    (when-not (str/blank? v) v)))

(defn- text-of [^Node n]
  (str/trim (or (.getTextContent n) "")))

(defn- decode-href
  "Decode percent-escapes in an EPUB href without java.net (the adapter layer
  must stay free of network namespaces; hrefs are local archive paths).
  Contiguous %XX runs are decoded together as UTF-8 bytes, so a UTF-8
  multi-byte sequence (caf%C3%A9.xhtml) is not corrupted into replacement
  characters."
  [href]
  (str/replace (str href)
               #"(?:%[0-9A-Fa-f]{2})+"
               (fn [m]
                 (let [bs (byte-array (map (fn [[_ hex]]
                                             (unchecked-byte (Integer/parseInt hex 16)))
                                           (re-seq #"%([0-9A-Fa-f]{2})" m)))]
                   (String. bs StandardCharsets/UTF_8)))))

(defn- normalize-path [p]
  (let [parts (->> (str/split (str p) #"/")
                   (remove #(= "" %))
                   (reduce (fn [acc x]
                             (case x
                               "." acc
                               ".." (if (seq acc) (pop acc) acc)
                               (conj acc x)))
                           []))]
    (str/join "/" parts)))

(defn- resolve-href [base-dir href]
  (let [h (first (str/split (decode-href href) #"#" 2))]
    (normalize-path (if (str/blank? base-dir) h (str base-dir "/" h)))))

(defn- dir-of [path]
  (let [i (str/last-index-of path "/")]
    (when (and i (pos? i)) (subs path 0 i))))

(defn- opf-path [entries]
  (let [xml (get entries container-entry)]
    (when-not xml
      (throw (ex-info "not an EPUB: META-INF/container.xml not found"
                      {:error :malformed-document :format :epub
                       :detail "the zip has no META-INF/container.xml entry"})))
    (let [doc (parse-xml xml)
          root (first (descendants-by-local doc "rootfile"))]
      (or (some-> root (attr "full-path") normalize-path)
          (throw (ex-info "EPUB container has no rootfile full-path"
                          {:error :malformed-document :format :epub
                           :detail "META-INF/container.xml carries no rootfile/@full-path"}))))))

(defn- parse-opf [entries opf-path]
  (let [xml (get entries opf-path)]
    (when-not xml
      (throw (ex-info "EPUB OPF missing from archive"
                      {:error :malformed-document :format :epub :detail opf-path})))
    (let [doc (parse-xml xml)
          base (dir-of opf-path)
          manifest (first (descendants-by-local doc "manifest"))
          spine (first (descendants-by-local doc "spine"))
          items (when manifest
                  (into {}
                        (for [^Element it (elements manifest)
                              :when (= "item" (.getLocalName it))
                              :let [id (attr it "id")
                                    href (attr it "href")]
                              :when (and id href)]
                          [id {:href (resolve-href base href)
                               :media-type (attr it "media-type")}])))
          itemrefs (if spine
                     (vec (keep #(when (= "itemref" (.getLocalName ^Element %))
                                    (attr ^Element % "idref"))
                                (elements spine)))
                     [])
          title (some-> (first (descendants-by-local doc "title")) text-of str)]
      {:title (when-not (str/blank? title) title)
       :items items
       :spine itemrefs})))

(defn- chapter-blocks
  "Parse one spine XHTML/HTML entry through the existing HTML adapter.
  A spine entry missing from the archive is a typed error: silently dropping a
  chapter would produce a valid-looking document with missing content."
  [entries href]
  (if-some [bs (get entries href)]
    (let [parsed (html/parse-html (String. ^bytes bs StandardCharsets/UTF_8))]
      (:blocks parsed))
    (throw (ex-info "EPUB spine entry missing from archive"
                    {:error :malformed-document :format :epub :detail href}))))

(defn parse-epub
  "EPUB bytes -> normalized document map. Throws ex-info on a malformed or
  non-EPUB container."
  [^bytes bytes]
  (let [entries (read-needed-entries bytes)]
    (when-not (or (get entries container-entry)
                  (some #(str/ends-with? (str/lower-case %) ".opf") (keys entries)))
      (throw (ex-info "not an EPUB: no container.xml or OPF entry"
                      {:error :malformed-document :format :epub
                       :detail "zip has neither META-INF/container.xml nor an .opf entry"})))
    (let [opf (opf-path entries)
          {:keys [title items spine]} (parse-opf entries opf)
          blocks (vec (mapcat (fn [idref]
                                (let [it (get items idref)]
                                  (when-not it
                                    (throw (ex-info "EPUB spine references a missing manifest item"
                                                    {:error :malformed-document :format :epub
                                                     :detail (str "idref " idref)})))
                                  (let [href (:href it)]
                                    (when-not href
                                      (throw (ex-info "EPUB manifest item has no href"
                                                      {:error :malformed-document :format :epub
                                                       :detail (str "idref " idref)})))
                                    (chapter-blocks entries href))))
                              spine))
          blocks (vec (remove (fn [b] (and (string? (:text b)) (str/blank? (:text b)))) blocks))
          title (or title
                    (some (fn [b] (when (and (= :heading (:kind b)) (= 1 (:level b)))
                                    (:text b))) blocks))]
      (when (empty? blocks)
        (throw (ex-info "EPUB parsed to no blocks"
                        {:error :malformed-document :format :epub
                         :detail "no readable spine content"})))
      {:title title :blocks blocks})))

(defrecord EpubFormat []
  spi/DocumentFormat
  (extensions [_] #{"epub"})
  (sniff-bytes [_ bytes]
    (when (and (>= (alength bytes) 4)
               (= (aget bytes 0) (byte 0x50))
               (= (aget bytes 1) (byte 0x4B))
               (= (aget bytes 2) (byte 0x03))
               (= (aget bytes 3) (byte 0x04))
               (str/includes? (spi/decode-latin1 bytes) "application/epub+zip"))
      :high))
  (parse-bytes [_ bytes _opts] (parse-epub bytes))
  (parse-text [_ _text _opts]
    (throw (ex-info "EPUB cannot be parsed from extracted text: it is a ZIP container"
                    {:error :unsupported-format :format :epub}))))

(spi/register-format! :epub (->EpubFormat))
