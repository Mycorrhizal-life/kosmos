(ns knowledgebase.anagnosis.formats.html
  "HTML adapter built on jsoup (org.jsoup/jsoup) — a real WHATWG-style tree
  parser, chosen by the maintainer over a hand-rolled tolerant extractor.

  What jsoup buys us: recovery from MALFORMED markup (unclosed/overlapping
  tags, implied `<html>/<body>`) because it builds a spec-conformant tree, not
  a tag stream; complete ENTITY decoding (`&amp;`, `&#233;`, named entities) for
  free; and real parent/child structure, so a cell belongs unambiguously to its
  row. Purity is preserved: the adapter calls ONLY the pure string entry point
  `Jsoup/parse` and never a URL-, File- or connection-opening API
  (`Jsoup/connect`, `Jsoup/parse(File…)`, …); parsing a String is computation,
  not I/O, so this namespace stays inside the architecture-test bound.

  Mapping to the vocabulary: `h1`–`h6` -> `:heading` with `:level`, `p` ->
  `:paragraph`, `li` -> `:list-item`, `pre`/`code` -> `:code` (whitespace
  preserved via jsoup `wholeText`), `blockquote` -> `:quote`, each `tr` ->
  `:table-row` with its `td`/`th` cells. `script`/`style`/`noscript` and HTML
  comments are dropped. `:title` is the document `<title>`.

  Deliberately NOT done (documented limits): no CSS-driven layout or
  `display:none` visibility semantics; no readability-style boilerplate/
  navigation stripping (a `<nav>` becomes ordinary paragraph text); no
  nested-list structure (list items are flat — a nested `<ul>` inside an `<li>`
  is absorbed into the parent item's text); no ordered/unordered distinction
  (`:ordered?` is omitted); no inline-formatting semantics (bold/italic/links
  are flattened to text); no `<pre>` language detection (jsoup's `wholeText`
  is kept but `:lang` is omitted when no `language-*` class is present)."
  (:require [clojure.string :as str]
            [knowledgebase.anagnosis.spi :as spi])
  (:import (org.jsoup Jsoup)
           (org.jsoup.nodes Document Element)))

(def ^:private block-tags
  #{"h1" "h2" "h3" "h4" "h5" "h6" "p" "li" "pre" "blockquote" "tr"})

(defn- el-text [^Element el]
  (str/trim (.text el)))

(defn- pre-text [^Element el]
  ;; wholeText keeps the original whitespace of code; trim only the edges.
  (-> (.wholeText el) (str/replace #"^\s*\n" "") (str/replace #"\s+$" "")))

(defn- code-lang [^Element el]
  (let [cls (or (.className el)
                (some-> (.select el "code") first .className))
        [_ lang] (re-find #"language-([A-Za-z0-9_+-]+)" (or cls ""))]
    lang))

(defn- block-of [^Element el]
  (let [tag (str/lower-case (.tagName el))]
    (cond
      (re-matches #"h[1-6]" tag)
      {:kind :heading :level (Long/parseLong (subs tag 1)) :text (el-text el)}

      (= "p" tag)
      {:kind :paragraph :text (el-text el)}

      (= "li" tag)
      {:kind :list-item :text (el-text el)}

      (= "pre" tag)
      (let [t (pre-text el)]
        (when-not (str/blank? t)
          (cond-> {:kind :code :text t}
            (some? (code-lang el)) (assoc :lang (code-lang el)))))

      (= "blockquote" tag)
      {:kind :quote :text (el-text el)}

      (= "tr" tag)
      (let [cells  (mapv el-text (.select el "td,th"))
            non-blank (remove str/blank? cells)]
        (when (seq non-blank)
          {:kind :table-row :cells cells :text (str/join " | " cells)}))

      :else nil)))

(defn- walk [^Element el]
  (let [tag (str/lower-case (.tagName el))]
    (if (contains? block-tags tag)
      [(block-of el)]
      (mapcat walk (.children el)))))

(defn- blocks-of [^Document doc]
  (->> (walk (.body doc))
       (remove nil?)
       (remove (fn [b]
                 (and (contains? b :text) (str/blank? (:text b)))))
       vec))

(defn parse-html
  "HTML text -> normalized document map."
  [text]
  (let [doc    (Jsoup/parse (str text))
        _      (.remove (.select doc "script,style,noscript"))
        blocks (blocks-of doc)
        title  (let [t (str/trim (or (.title doc) ""))]
                 (when-not (str/blank? t) t))]
    {:title title :blocks blocks}))

(defrecord HtmlFormat []
  spi/DocumentFormat
  (extensions [_] #{"html" "htm"})
  (sniff-bytes [_ bytes]
    (let [head (str/lower-case (spi/decode-utf8 bytes))]
      (when (or (str/includes? head "<!doctype") (str/includes? head "<html"))
        :high)))
  (parse-bytes [_ bytes _opts] (parse-html (spi/decode-utf8 bytes)))
  (parse-text [_ text _opts] (parse-html text)))

(spi/register-format! :html (->HtmlFormat))
