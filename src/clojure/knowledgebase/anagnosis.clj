(ns knowledgebase.anagnosis
  "Ἀνάγνωσις (anagnosis, \"a reading\" — see docs/GLOSSARY.md): the document
  INGESTION layer. It reads a document (raw bytes, or text an external
  extractor produced) into this framework's local representation — a
  normalized document of BLOCKS — then MAPPING each block to a content-
  addressed piece and composing the document as a syntagma over those pieces.

  It is a LAYER with per-format ADAPTERS behind `knowledgebase.anagnosis.spi`
  (a protocol + registry + sniffing): a new format is a new namespace plus one
  registration, never a core edit. The core itself stays PURE per
  `knowledgebase.architecture-test`: bytes/values in, values out — no
  filesystem access, no network, no process spawning, no stream-opening calls.
  Reading files and spawning external extractors belongs to the driver
  (`scripts/anagnosis_ingest.clj`).

  ## The two entry points

    (read-document {:bytes raw-bytes ...})          ; sniff/parse bytes
    (read-document {:text extracted-text :format :pdf ...}) ; pre-extracted text

  both return {:status :ok :format kw :document doc} or
  {:status :error :cause {...}}. `ingest` goes one step further and returns the
  demiourgia idiom — BOTH the result and a NEW cosmos value, nothing mutated in
  place:

    {:status :ok    :result {...} :kosmos kosmos'}
    {:status :error :cause {...}}

  ## Mapping a document into the cosmos

  Each block is admitted at its own `dispatch/topos-of` address as a `:block`
  piece (its payload is a deterministic string built from the block, so equal
  blocks share a topos). The document is then a SYNTAGMA at
  `syntagma/syntagma-topos(title, maker)` whose sequence is the block topoi.
  Composition delegates to `demiourgia/compose-syntagma`, so the write surface's
  rules hold verbatim: composing the sequence the document already holds is
  idempotent (input cosmos returned unchanged, no duplicate), and a CHANGED
  sequence is refused with a `:collision`. There is no `:replace` path.

  ingest deliberately does NOT mint a syntagma EDITION. An edition is admitted
  at its ARRANGEMENT address, which the core's `:syntagma` identity recipe
  (`dispatch/topos-of`) does not reproduce, so a cosmos containing one
  currently fails `store/verify-cosmos!`. This layer guarantees every cosmos it
  RETURNS passes `store/verify-cosmos!`, so a caller passing `:edition-of` gets
  a loud `:edition-of-not-supported-by-ingest` error naming the write surface,
  never an unbootable cosmos. (That edition/verification gap is a pre-existing
  core issue, reported separately.)

  ## Source provenance — a dedicated `:source` record

  Provenance is first-class (the eventual CC BY-SA corpus benchmark makes
  attribution part of the representation). Each ingest admits ONE content-
  addressed `:source` record carrying the caller's `:uri`, `:format`,
  `:license`, `:retrieved-at` and (for externally extracted formats) the
  extractor identity, and LINKS it bidirectionally to the document's stable
  origin — mirroring the `:adoption` record precedent
  (`knowledgebase.types.adoption`): a record piece, auditable, reachable from a
  doc-rooted export, re-admitted idempotently.

  The alternative — baking `:uri`/`:license` into every block's identity — is
  deliberately REJECTED: content-addressing is meant to SHARE, so the same
  passage quoted by two documents should be the SAME piece. Source metadata
  therefore lives BESIDE the blocks (a record linked to the document), never
  inside a block's identity. Blocks carry only the maker in their recipe
  (`kind|maker|payload`), so re-ingesting the same bytes is address-stable.

  ## Block vocabulary (closed; see spi)

    :heading    {:level 1..6 :text}
    :paragraph  {:text}
    :list-item  {:text :ordered? bool?}
    :code       {:text :lang?}
    :quote      {:text}
    :table-row  {:cells [..] :text}
    :page-break {:page n}            ; PDF only"
  (:require [clojure.string :as str]
            [knowledgebase.anagnosis.spi :as spi]
            [knowledgebase.cosmos :as c]
            [knowledgebase.demiourgia :as dem]
            ;; demiourgia is the boot boundary that loads every datatype
            ;; registering an identity recipe; requiring it here keeps that
            ;; contract for this entry point too (anagnosis adds no recipe of
            ;; its own — every piece it writes uses the :default recipe).
            ;; the built-in adapters register themselves at load time
            [knowledgebase.anagnosis.formats.docx]
            [knowledgebase.anagnosis.formats.epub]
            [knowledgebase.anagnosis.formats.html]
            [knowledgebase.anagnosis.formats.markdown]
            [knowledgebase.anagnosis.formats.pdf]
            [knowledgebase.anagnosis.formats.text]))

(defn- ok  [kosmos result] {:status :ok :result result :kosmos kosmos})
(defn- err [cause]         {:status :error :cause cause})

;; --- The closed block vocabulary ------------------------------------------------

(def block-kinds
  "Every block kind the layer understands. An adapter emitting anything else is
  refused with `:unknown-block-kind` rather than stored."
  #{:heading :paragraph :list-item :code :quote :table-row :page-break})

(defn- blocks-cause
  "The cause for a malformed/empty block sequence, or nil."
  [kw blocks]
  (cond
    (not (sequential? blocks))
    {:malformed-document {:format kw :detail "adapter returned no :blocks sequence"}}

    (empty? blocks)
    {:no-blocks {:format kw}}

    :else
    (first (keep-indexed
            (fn [i b]
              (cond
                (not (map? b))
                {:malformed-document {:format kw :detail (str "block " i " is not a map")}}

                (not (contains? block-kinds (:kind b)))
                {:unknown-block-kind {:format kw :index i :kind (:kind b)}}

                (and (not= :page-break (:kind b)) (not (string? (:text b))))
                {:malformed-document {:format kw :detail (str "block " i " has no :text string")}}

                :else nil))
            blocks))))

;; --- Block -> piece -------------------------------------------------------------

(defn block-payload
  "Deterministic payload string for a content block. Reads only the fields the
  vocabulary defines, in a FIXED order, so two adapters (or two parses of the
  same bytes) produce the same address."
  [b]
  (str "block|" (name (:kind b))
       (when-some [t (:text b)]    (str "|text=" t))
       (when-some [l (:level b)]   (str "|level=" l))
       (when (some? (:ordered? b)) (str "|ordered=" (:ordered? b)))
       (when-some [l (:lang b)]    (str "|lang=" l))
       (when (seq (:cells b))      (str "|cells=" (pr-str (vec (:cells b)))))
       (when-some [p (:page b)]    (str "|page=" p))))

(defn block-piece
  "The hyle piece a block is admitted as. `dm` is a normalized demiourgos map;
  `provenance` (when supplied) is carried on the piece as a generator stamp."
  ([b dm] (block-piece b dm nil))
  ([b dm provenance]
   (cond-> {:kind :block
            :payload (block-payload b)
            :block b
            :demiourgos dm}
     (some? provenance) (assoc :provenance provenance))))

;; --- Source record --------------------------------------------------------------

(defn source-payload
  "Deterministic payload for a `:source` record. Keys are sorted by name so the
  address does not depend on map insertion order."
  [m]
  (str "source|"
       (str/join "|" (for [[k v] (sort-by (comp name key) m)]
                       (str (name k) "=" (if (nil? v) "" (str v)))))))

(defn source-piece
  "The `:source` record piece for provenance map `m` and maker `dm`."
  [m dm]
  {:kind :source
   :payload (source-payload m)
   :provenance m
   :demiourgos dm})

;; --- Reading: bytes or pre-extracted text ---------------------------------------

(defn- parse-cause [kw e]
  (let [d (ex-data e)]
    (if (= :unsupported-format (:error d))
      (assoc (dissoc d :error) :unsupported-format (:format d))
      {:malformed-document (merge {:format kw} (select-keys d [:detail]))})))

(defn- run-parse [det bytes text opts]
  (let [kw (:format det)
        a  (spi/adapter-for kw)]
    (if (nil? a)
      (err {:unsupported-format kw})
      (let [r (try
                {:doc (if (some? bytes)
                        (spi/parse-bytes a bytes opts)
                        (spi/parse-text a text opts))}
                (catch Exception e {:cause (parse-cause kw e)}))]
        (if-some [cause (:cause r)]
          (err cause)
          (let [doc    (:doc r)
                blocks (:blocks doc)]
            (if-some [cause (blocks-cause kw blocks)]
              (err cause)
              {:status :ok :format kw :detected-by (:how det) :document doc})))))))

(defn read-document
  "Bytes or pre-extracted text -> {:status :ok :format kw :document doc} |
  {:status :error :cause {...}}.

  Precedence of input: `:bytes` (raw; sniffed by extension hint / magic bytes)
  beats `:text` (already-decoded text, which REQUIRES an explicit `:format`).
  Empty input and a format with no bytes path (PDF) fail LOUDLY — never a
  silent empty ingest."
  [{:keys [bytes text] :as opts}]
  (cond
    (bytes? bytes)
    (if (zero? (alength bytes))
      (err {:empty-input true})
      (let [det (spi/detect-format bytes opts)]
        (if (nil? det)
          (err {:unsupported-format (or (:format opts) (:hint opts) :unknown)
                :hint "no registered adapter claims these bytes"})
          (run-parse det bytes nil opts))))

    (string? text)
    (cond
      (str/blank? text)
      (err {:empty-input true})

      (nil? (:format opts))
      (err {:missing-format "pre-extracted :text needs an explicit :format"})

      (nil? (spi/adapter-for (:format opts)))
      (err {:unsupported-format (:format opts)})

      :else
      (run-parse {:format (:format opts) :how :explicit} nil text opts))

    :else
    (err {:missing-input "pass :bytes (raw) or :text + :format (pre-extracted)"})))

;; --- Ingest: document -> syntagma + source record -------------------------------

(defn- source-map [format uri license retrieved-at extractor]
  (cond-> {:format format}
    (string? uri)       (assoc :uri uri)
    (string? license)   (assoc :license license)
    (some? retrieved-at) (assoc :retrieved-at retrieved-at)
    (some? extractor)   (assoc :extractor extractor)))

(defn ingest
  "Read a document and map it into `kosmos`. Returns the demiourgia idiom:
  {:status :ok :result {...} :kosmos kosmos'} | {:status :error :cause {...}}.

  Options:
    :bytes        raw bytes (sniffed), OR
    :text         already-extracted text (requires :format) — the PDF path
    :format       explicit format keyword (required with :text; wins for bytes)
    :hint         filename/extension hint for sniffing
    :title        document title (falls back to the parsed document's title)
    :demiourgos   maker (name string or the normalized map)
    :uri          source URI, recorded in the :source record
    :license      licence string, recorded in the :source record
    :retrieved-at retrieval timestamp, recorded in the :source record
    :extractor    {:tool .. :version ..} of an external extractor, recorded too

  `:edition-of` is NOT accepted: ingest refuses a changed sequence with the
  write surface's `:collision` (see the namespace docstring) and returns a
  `:edition-of-not-supported-by-ingest` error naming
  `demiourgia/compose-syntagma` — it never mints an unbootable edition.

  The result reports `:document-topos` (the document's stable address),
  `:arrangement`, `:idempotent`, `:edition?`, the admitted `:blocks` (each with
  its `:topos`) and the `:source` record."
  [kosmos {:keys [title demiourgos uri license retrieved-at extractor
                  document provenance book kind] :as opts}]
  (cond
    (or (:edition-of opts) (:edition_of opts))
    (err {:edition-of-not-supported-by-ingest
          "ingest never mints a syntagma edition: an edition lives at its arrangement address, which store/verify-cosmos! does not cover today; use demiourgia/compose-syntagma with :edition-of through the write surface"})

    :else
    (let [rd (if (some? document)
               (let [bad (blocks-cause (or (:format opts) :unknown)
                                       (:blocks document))]
                 (if bad
                   (err bad)
                   {:status :ok :format (or (:format opts) :unknown)
                    :detected-by :normalized :document document}))
               (read-document opts))]
      (if (not= :ok (:status rd))
        rd
        (let [{:keys [format document]} rd
              blocks (:blocks document)
              ttl    (or title (:title document))
              prov   (when (map? provenance) provenance)
              dm     (dem/normalize-demiourgos demiourgos)]
          (if (or (not (string? ttl)) (str/blank? ttl))
            (err {:missing-title
                  "pass :title, or give the document one (markdown/HTML h1, HTML <title>, docx Title style)"})
            (let [adm (reduce
                       (fn [acc b]
                         (let [piece (block-piece b dm prov)
                               r     (dem/admit-hyle (:kosmos acc) {:piece piece})]
                           (if (= :ok (:status r))
                             (-> acc
                                 (assoc :kosmos (:kosmos r))
                                 (update :blocks conj {:block b
                                                       :topos (get-in r [:result :topos])
                                                       :piece (get-in r [:result :piece])}))
                             (reduced {:error r}))))
                       {:kosmos kosmos :blocks []}
                       blocks)]
              (if-some [e (:error adm)]
                e
                (let [k1   (:kosmos adm)
                      refs (mapv :topos (:blocks adm))
                      comp (dem/compose-syntagma k1 {:title ttl :demiourgos dm :refs refs
                                                     :provenance prov})]
                  (if (not= :ok (:status comp))
                    comp
                    (let [stable (get-in comp [:result :stable])
                          arr    (get-in comp [:result :topos])
                          sm     (cond-> (source-map format uri license retrieved-at extractor)
                                   (map? prov) (merge prov)
                                   (some? book) (assoc :book book)
                                   (some? kind) (assoc :kind kind))
                          sp     (source-piece sm dm)
                          sr     (dem/admit-hyle (:kosmos comp) {:piece sp})]
                      (if (not= :ok (:status sr))
                        sr
                        (let [st (get-in sr [:result :topos])
                              k2 (:kosmos sr)
                              k3 (-> k2 (c/link st stable) (c/link stable st))]
                          (ok k3
                              {:format        format
                               :detected-by   (:detected-by rd)
                               :title         ttl
                               :document      document
                               :document-topos stable
                               :arrangement   arr
                               :idempotent    (boolean (get-in comp [:result :idempotent]))
                               :edition?      (boolean (get-in comp [:result :edition]))
                               :blocks        (:blocks adm)
                               :source        {:topos st :piece sp :metadata sm}}))))))))))))))
