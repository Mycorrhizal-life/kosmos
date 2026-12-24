(ns knowledgebase.anagnosis.formats.text
  "Plain-text adapter: paragraphs split on blank lines.

  There is no structure to infer, so every non-blank run of lines is one
  `:paragraph`; the run's lines are joined with a single space (soft wraps
  collapse, matching the markdown adapter). `:title` is always nil — a bare
  text file carries no title, so a caller must pass `:title` to ingest it.
  Sniffing is the weakest signal in the layer (:low, and only for bytes that
  look like text at all), so any signature-bearing format wins over it."
  (:require [clojure.string :as str]
            [knowledgebase.anagnosis.spi :as spi]))

(defn- paragraphs [s]
  (->> (str/split (str s) #"(?:\r?\n)\s*(?:\r?\n)+")
       (map (fn [p] (str/join " " (remove str/blank? (map str/trim (str/split-lines p))))))
       (remove str/blank?)
       (mapv (fn [t] {:kind :paragraph :text t}))))

(defn parse-text-doc
  "Text -> normalized document map (paragraphs only)."
  [text]
  {:title nil :blocks (paragraphs text)})

(defn- text-like?
  "Bytes that decode as ordinary text: no NUL, no control characters beyond
  tab/newline/carriage-return, and no UTF-8 replacement character (which would
  mean invalid UTF-8). Keeps a no-hint caller's prose usable while refusing to
  guess on binary."
  [^bytes bytes]
  (let [s (spi/decode-utf8 bytes)]
    (and (not (str/includes? s "\u0000"))
         (not (str/includes? s "\uFFFD"))
         (not (re-find #"[\u0001-\u0008\u000B\u000C\u000E-\u001F]" s)))))

(defrecord TextFormat []
  spi/DocumentFormat
  (extensions [_] #{"txt" "text"})
  (sniff-bytes [_ bytes] (when (text-like? bytes) :low))
  (parse-bytes [_ bytes opts] (parse-text-doc (spi/decode-utf8 bytes)))
  (parse-text [_ text _opts] (parse-text-doc text)))

(spi/register-format! :text (->TextFormat))
