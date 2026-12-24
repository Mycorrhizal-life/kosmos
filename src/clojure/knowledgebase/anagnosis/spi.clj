(ns knowledgebase.anagnosis.spi
  "The document-format SPI under ANAGNOSIS (ἀνάγνωσις, \"a reading\" — see
  docs/GLOSSARY.md): the open recipe by which a byte string or an already
  decoded text becomes a normalized document, plus the registry that lets a
  caller hand bytes to the layer and let it CHOOSE the adapter.

  Goal (b) made concrete, exactly like `knowledgebase.dispatch`: a new format
  is a NEW namespace plus ONE `register-format!` call at load. No core file is
  touched. The built-ins are ordinary registrants (see
  `knowledgebase.anagnosis.formats.*`); a host may re-register a keyword to
  swap an implementation (the built-in tolerant HTML extractor for a
  jsoup-backed one, say) without editing anything here.

  The registry is an in-process table, like the multimethod table that
  `dispatch` relies on; it holds NO cosmos state. Everything else in this
  namespace is a pure function of its arguments and the table.

  ## The contract

  An adapter returns a NORMALIZED DOCUMENT — plain data, never an exception
  for a merely-empty parse:

    {:title  string-or-nil
     :blocks [ {:kind :heading     :level 1..6 :text \"...\"}
               {:kind :paragraph   :text \"...\"}
               {:kind :list-item   :text \"...\" :ordered? bool?}
               {:kind :code        :text \"...\" :lang \"...\"?}
               {:kind :quote       :text \"...\"}
               {:kind :table-row   :cells [\"...\" ...] :text \"a | b\"}
               {:kind :page-break  :page 2} ]}

  The block vocabulary is deliberately small and closed; a format that needs a
  new kind must add it here and to `knowledgebase.anagnosis`'s validator.
  MALFORMED input is signalled by THROWING an `ex-info` whose `ex-data`
  carries `{:error :malformed-document ...}`; a format that cannot be parsed
  from bytes at all (PDF without an external extractor) throws
  `{:error :unsupported-format ...}`. The core turns both into a structured
  error value — never a silent empty document."
  (:require [clojure.string :as str])
  (:import (java.nio.charset StandardCharsets)))

(defprotocol DocumentFormat
  "One document format: how to recognise it and how to parse it into the
  normalized document map. Implementations MUST be pure — no file, network or
  process access; bytes and text in, a document map out."
  (extensions [this]
    "The lowercase file extensions this adapter claims, e.g. #{\"md\"
    \"markdown\"}. Used when the caller supplies a filename hint.")
  (sniff-bytes [this bytes]
    "Confidence (:high / :medium / :low) that these raw bytes ARE this format,
    or nil. Magic-byte recognition only; a format with no signature (markdown)
    returns nil and is chosen by extension hint or explicit `:format`.")
  (parse-bytes [this bytes opts]
    "Parse raw bytes into a normalized document map. Throws ex-info on
    malformed/unsupported input (see the namespace docstring).")
  (parse-text [this text opts]
    "Parse an ALREADY-DECODED text representation — the PDF path, where an
    external extractor produced the text outside the pure core. Adapters whose
    bytes are a container (docx) throw {:error :unsupported-format}."))

;; --- Registry ------------------------------------------------------------------

(defonce ^:private registry
  ;; format keyword -> adapter value. `defonce` so a reloaded namespace keeps
  ;; the registrations the other adapter namespaces made at load time.
  (atom {}))

(defn register-format!
  "Registers `adapter` under the format keyword `kw` and returns `kw`.
  Idempotent for the same pair; re-registering a keyword REPLACES the adapter
  (that is how a host swaps an implementation). Called at an adapter
  namespace's load time."
  [kw adapter]
  (when-not (keyword? kw)
    (throw (ex-info "anagnosis: a format key must be a keyword" {:key kw})))
  (swap! registry assoc kw adapter)
  kw)

(defn unregister-format!
  "Removes a format. Returns the removed adapter (nil when it was absent)."
  [kw]
  (let [old (get @registry kw)]
    (swap! registry dissoc kw)
    old))

(defn registered-formats
  "Every registered format keyword, sorted for determinism."
  []
  (vec (sort (keys @registry))))

(defn adapter-for
  "The adapter registered under `kw`, or nil."
  [kw]
  (get @registry kw))

;; --- Detection: explicit :format, then extension hint, then magic bytes --------

(def ^:private confidence-rank {:high 3 :medium 2 :low 1})

(defn decode-utf8
  "Bytes -> String as UTF-8. Decoding is not I/O; every text adapter shares
  this one place."
  ^String [^bytes bytes]
  (String. bytes StandardCharsets/UTF_8))

(defn decode-latin1
  "Bytes -> String one char per byte (ISO-8859-1). A lossless byte view, used
  for ASCII magic-byte and container-entry-name searches."
  ^String [^bytes bytes]
  (String. bytes StandardCharsets/ISO_8859_1))

(defn- extension-of
  "The lowercase extension of a filename/path hint, or nil. Strips any
  directory part and query string."
  [hint]
  (when (string? hint)
    (let [h (-> hint
                str/lower-case
                (str/replace #"^.*[/\\]" "")
                (str/replace #"[?#].*$" ""))]
      (when-some [i (str/last-index-of h ".")]
        (subs h (inc i))))))

(defn- format-by-extension [ext]
  (when (and ext (not (str/blank? ext)))
    (some (fn [kw]
            (when (contains? (extensions (adapter-for kw)) ext) kw))
          (registered-formats))))

(defn- sniff-confidence [adapter bytes]
  (try (sniff-bytes adapter bytes)
       (catch Exception _ nil)))

(defn detect-format
  "Choose a registered format for `bytes`, or nil. Precedence:
  explicit `:format` (must be registered), then the `:hint` extension, then
  magic-byte sniffing by the registered adapters (highest confidence first;
  ties broken by format-keyword order so detection is deterministic).

  Returns {:format kw :how :explicit|:extension|:magic :confidence c?}."
  [bytes opts]
  (let [{:keys [format hint]} opts]
    (cond
      ;; an explicit :format is authoritative: when it is registered it wins,
      ;; when it is not the layer must FAIL (never quietly sniff a different
      ;; format the caller did not ask for)
      (some? format)
      (when (adapter-for format) {:format format :how :explicit})

      :else
      (let [by-ext (format-by-extension (extension-of hint))]
        (if by-ext
          {:format by-ext :how :extension}
          (let [hits (for [kw (registered-formats)
                           :let [a (adapter-for kw)
                                 c (when a (sniff-confidence a bytes))]
                           :when c]
                       [kw c])
                ranked (sort-by (fn [[kw c]] [(- (get confidence-rank c 0)) (str kw)])
                                hits)]
            (when-some [[kw c] (first ranked)]
              {:format kw :how :magic :confidence c})))))))
