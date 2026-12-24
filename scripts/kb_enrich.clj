(ns kb-enrich
  "Enrich the dogfood cosmos: material our OWN documents refer to, PLACED in the graph.

   The maintainer's instruction (2026-10-16): \"enrich the dogfood cosmos — with things
   we have and with things we can find on the net. Of course, placing links and all the
   works.\" The bar is a LINKED, curated enrichment, not a bigger dump: a document is
   interesting here because one of our own documents refers to it, so this driver
   traces those references and then AUTHORS the links.

   THE SET (5 documents — each one referred to by a specific block of ours):
     1. docs/diagrams/README.md                      (local; the standing F10 item)
     2. docs/report/knowledgebase-overview.html      (local; a generated report our memos quote)
     3. Nelson 1965, the lineage root                (fetched PDF; cited 5x in our docs)
     4. xanadu.com/EnfTheory-D10                     (fetched; the first publication of
                                                      general enfilade theory, cited by
                                                      docs/research/enfilade-design.md:5)
     5. RFC 9421 (HTTP Message Signatures)           (fetched; cited by transport-protocol.md:205)
   NOT fetched, recorded as skipped: the Wikimedia data-dumps FAQ and the model cards our
   memos also cite — the Wikipedia rate-limit lesson applies, and five documents that are
   each referred to beat twenty that are not. See docs/DOGFOOD.md.

   LICENCES, recorded as the documents state them (never assumed):
     * Nelson 1965: the fetched file is the New Media Reader reprint, whose own first page
       says 'Original Publication: Association for Computing Machinery: Proceedings of the
       20th National Conference, 84-100. Ed. Lewis Winner, 1965.' No licence is granted on
       it -> recorded as copyrighted academic-use material, held under target/ (gitignored)
       and NOT redistributed; what is committed is this driver.
     * RFC 9421: 'Copyright (c) 2024 IETF Trust and the persons identified as the document
       authors.' + BCP 78 / the IETF Trust Legal Provisions -> recorded as such.
     * xanadu.com/EnfTheory-D10: no licence statement on the page -> recorded as absent.
     * the two local files: this repository (documentation / generated report).

   WHAT IT AUTHORES per document, over the MCP surface:
     * a syndesmos from the SPECIFIC BLOCK of ours that refers to it, to the new document;
     * where our text genuinely QUOTES a passage, a transclusion of that extent
       (`kb_transclude {source \"<block>@off.len\"}` — the one verb; `kb_span` is gone),
       plus a link from the referring block to that relation;
     * one 'Enrichment' anthology holding the external documents beside the documents of
       ours that refer to them, so `kb_cite` shows an external origin inline.

   CONVENTIONS: every mutation over `handle-line` (`an/ingest` is pure, `kb_persist` is the
   mutation); the surface writes pass `defer: true` with ONE `kb_persist` barrier; `--author`
   is REQUIRED with no default; no address is ever derived here — every topos is read back
   from a response. Fetched material lives under target/ (gitignored): what is committed is
   this driver.

   WRAP THIS INTO THE MCP: as with the other ingest drivers, this exists because the surface
   has no ingest tool (`kb_admit` admits one piece). A `kb_ingest` taking a corpus descriptor
   would let an agent do this without shelling out. Proposed, not built.

   Run from the KB repo root (scripts/ is NOT on the classpath):
     clojure -J-Xmx3g -M -e '(load-file \"scripts/kb_enrich.clj\") ((resolve (quote kb-enrich/-main)) \"--author\" \"<operator>/<agent>\")'

   Flags go INSIDE the evaluated form: `clojure -M -e FORM arg...` treats the
   first trailing argument as a script path, so it never reaches this driver.

   Flags: --author <operator>/<agent>  REQUIRED
          --cosmos <path>              default target/kb-dogfood/cosmos.edn
          --quiet                      summary only"
  (:require [cheshire.core :as json]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.java.shell :as shell]
            [clojure.string :as str]
            [knowledgebase.anagnosis :as an]
            [knowledgebase.mcp :as mcp])
  (:import (java.io File)
           (java.nio.charset StandardCharsets)
           (java.time Instant)))

(def ^:private default-cosmos "target/kb-dogfood/cosmos.edn")

;; --- the enrichment set ---------------------------------------------------------

(def ^:private doc-set
  [{:id "diagrams-readme"
    :file "docs/diagrams/README.md"
    :uri  "docs/diagrams/README.md"
    :fmt :text
    :title "docs/diagrams/README.md"
    :license "this repository (documentation)"}

   {:id "report-html"
    :file "docs/report/knowledgebase-overview.html"
    :uri  "docs/report/knowledgebase-overview.html"
    :fmt :html
    :title "docs/report/knowledgebase-overview.html"
    :license "this repository (generated report)"}

   {:id "nelson1965"
    :file "target/kb-enrichment/nelson1965.pdf"
    :uri  "https://andymatuschak.org/files/papers/Nelson1965.pdf"
    :fmt :pdf
    :title "Nelson (1965) — A File Structure for the Complex, the Changing and the Indeterminate (fetched)"
    :license (str "copyrighted academic-use reprint: The New Media Reader / ACM 1965 "
                  "(the file's own first page names the original publication); no licence granted; "
                  "held under target/ and not redistributed")}

   {:id "enftheory"
    :file "target/kb-enrichment/enftheory-d10.html"
    :uri  "https://xanadu.com/EnfTheory-D10"
    ;; served as .html, but its BODY is plain text with no block markup at all —
    ;; the html adapter rightly finds no blocks, so the honest format is :text
    ;; (recorded in docs/DOGFOOD.md as an ingest-layer observation)
    :fmt :text
    :title "Enfiladics — Enfilades and General Enfilade Theory (Nelson & Miller, xanadu.com/EnfTheory-D10)"
    :license "no licence stated on the page (xanadu.com)"}

   {:id "rfc9421"
    :file "target/kb-enrichment/rfc9421.txt"
    :uri  "https://www.rfc-editor.org/rfc/rfc9421.txt"
    :fmt :text
    :title "RFC 9421 — HTTP Message Signatures"
    :license "IETF Trust: 'Copyright (c) 2024 IETF Trust and the persons identified as the document authors', subject to BCP 78 / the IETF Trust Legal Provisions"}])

;; The links: a block of OURS that refers to the document -> the document.
;; `:phrase` is a distinctive phrase the driver binds (search -> fetch -> VERIFY) so the
;; link starts at the specific block that does the referring, never at a guess.
(def ^:private referrers
  [{:doc "nelson1965" :phrase "andymatuschak.org/files/papers/Nelson1965.pdf" :why "AGENTS.md names the lineage root by URL"}
   {:doc "nelson1965" :phrase "The ELF is built from a single primitive" :why "our Nelson memo explains the paper's primitive"}
   {:doc "enftheory"  :phrase "xanadu.com/EnfTheory-D10" :why "our enfilade-design memo cites the page"}
   {:doc "rfc9421"    :phrase "9421 signs" :why "our transport memo weighs RFC 9421 against our own signature"}
   {:doc "report-html" :phrase "Self-contained: inline CSS + inline SVG only. No network deps." :why "our web-interface memo quotes the report's own line"}
   {:doc "diagrams-readme" :phrase "One self-contained HTML file (no network, no build step, no archify install)" :why "our web-interface memo quotes the diagrams README (F10)"}
   {:doc "diagrams-readme" :phrase "docs/diagrams/README.md" :why "the loop's own F10 finding names it"}])


;; The quotes: a passage OUR text genuinely quotes -> a transclusion of that extent of the
;; EXTERNAL document (offsets into the source block's VISIBLE text), linked from the block.
(def ^:private quotes
  [{:doc "nelson1965" :phrase "zippered lists" :in-doc "zippered list"
    ;; `:phrase` is the EXTENT (word-boundary verified); `:in-doc` is only the SEARCH phrase that
    ;; binds the referring block. The paper says "two zippered lists", so `:phrase` must be the
    ;; plural — the singular ends mid-word and the rule refuses it by design (F31, F39).
    :referrer-ref "the ELF is built from a single primitive"}
   {:doc "enftheory" :phrase "Calling it an \"enfilade\" was a pun" :in-doc "Calling it an"
    :referrer-ref "xanadu.com/EnfTheory-D10"}])

;; --- the surface ----------------------------------------------------------------

(defn- call [ref name args]
  (let [line (json/generate-string {"jsonrpc" "2.0" "id" 1 "method" "tools/call"
                                    "params" {"name" name "arguments" args}})
        resp (json/parse-string (mcp/handle-line ref line) true)
        res  (:result resp)]
    (when (or (:isError res) (:error resp))
      (throw (ex-info (str name " failed") {:resp (pr-str resp)})))
    (edn/read-string (get-in res [:content 0 :text]))))

(defn- addr [r]
  (cond (string? r) r
        (map? r) (or (:topos r) (:methexis-topos r) (:span-topos r)
                     (throw (ex-info "tool returned no address" {:result r})))
        :else (throw (ex-info "tool returned no address" {:result r}))))

(defn- piece-of
  "The PIECE `kb_hyle_get` answers, wherever the surface puts it — a newer answer
  carries server-assigned metadata beside it (`{:piece … :admitted-at …}`)."
  [ref topos]
  (let [r (call ref "kb_hyle_get" {"topos" topos})]
    (or (:piece r) r)))

(defn- piece-text
  "The VISIBLE text of a piece — which is what `kb_transclude`'s `off.len` are measured in
  ('off/len are UTF-8 bytes into the source's VISIBLE text'). For an ingested block that is the
  block's own `:text`, NOT the `block|kind|text=…` envelope: using the envelope shifts every offset
  by the prefix length and produces a mid-word extent (docs/DOGFOOD.md F31)."
  [ref topos]
  (let [p (piece-of ref topos)]
    (or (when (string? (get-in p [:block :text])) (get-in p [:block :text]))
        (when (string? (:text p)) (:text p))
        (when (string? (:payload p)) (:payload p))
        (throw (ex-info "the piece has no textual payload" {:topos topos})))))

(defn- piece-contains?
  "Case-insensitive: the binding phrase must be FOUND, and a case difference between
  a driver's literal and the document's own text is not a difference in meaning."
  [piece phrase]
  (let [texts (remove nil? [(:payload piece) (get-in piece [:block :text]) (:text piece)])]
    (boolean (some #(and (string? %)
                         (not (neg? (.indexOf (str/lower-case ^String %) (str/lower-case ^String phrase)))))
                   texts))))

(defn- bind-block
  "Search, then FETCH and verify the exact phrase — search is fuzzy, the fetch is the proof.
  A hit whose citation title is `title` is preferred, but the phrase decides."
  [ref phrase title]
  (let [r (call ref "kb_search" {"query" phrase "mode" "lexical" "limit" 8})
        hs (cond (vector? r) r (:hits r) (:hits r) :else [])
        ordered (sort-by (fn [h] (let [t (or (:title h) (get-in h [:citations 0 :title]))]
                                   (if (and title (= title t)) 0 1))) hs)
        tried (for [h ordered
                    :let [p (piece-of ref (:topos h))]
                    :when (piece-contains? p phrase)]
                h)]
    (when (empty? tried)
      (throw (ex-info "no fetched piece contains the phrase" {:phrase phrase :title title})))
    (:topos (first tried))))

(defn- word-boundary?
  "True when index `i` of `text` starts a word (or is the end of the text)."
  [^String text ^long i]
  (or (zero? i) (>= i (count text))
      (not (Character/isLetterOrDigit (.charAt text (dec i))))))

(defn- word-end?
  "True when a match ending exactly at index `j` is followed by a non-word character (or by the end
  of the text).

  The OTHER half of F31's rule, and NOT the question `word-boundary?` answers: that one asks whether
  `i` STARTS a word (it inspects `i-1`), this asks whether `j` ENDS one (it inspects `j`). Handing
  `i+n` to `word-boundary?` tested the match's OWN LAST character — a letter for any ordinary phrase
  — so every phrase ending in a letter or digit was refused and the layer minted NO extent at all
  (docs/DOGFOOD.md F39)."
  [^String text ^long j]
  (or (>= j (count text))
      (not (Character/isLetterOrDigit (.charAt text j)))))

(defn- offsets-of
  "UTF-8 byte [off len] of `phrase` inside `topos`'s VISIBLE text, or nil.

  The search is case-insensitive but WORD-BOUNDARY VERIFIED (docs/DOGFOOD.md F31): a match that
  starts or ends inside a word is not the passage a human would quote, and a quote minted without
  that check is exactly how the misaligned `pered lists. ` extent happened. Every candidate
  occurrence is tested; if none is a clean word span, this returns nil and the driver says so
  instead of minting a fragment."
  [ref topos phrase]
  (let [text (piece-text ref topos)
        lower (str/lower-case text)
        needle (str/lower-case phrase)
        n (count needle)]
    (loop [from 0]
      (let [i (.indexOf lower needle (int from))]
        (cond
          (neg? i) nil
          (and (word-boundary? text i) (word-end? text (+ i n)))
          [(alength (.getBytes (subs text 0 i) "UTF-8")) (alength (.getBytes (subs text i (+ i n)) "UTF-8"))]
          :else (recur (inc i)))))))

;; --- provenance (the F7 rule, for a file that may be in git or merely fetched) ---

(defn- git-committed-at [^File f]
  (try
    (let [pb (doto (ProcessBuilder. ^java.util.List
                                    ["git" "log" "-1" "--format=%ct" "--" (.getCanonicalPath f)])
               (.directory (io/file ".")) (.redirectErrorStream true))
          p (.start pb) out (slurp (.getInputStream p)) code (.waitFor p)
          secs (when (zero? code) (parse-long (str/trim out)))]
      (when secs (str (Instant/ofEpochSecond secs))))
    (catch Exception _ nil)))

(defn- provenance-time [^File f]
  (if-some [t (git-committed-at f)]
    {:retrieved-at t :from :git}
    ;; a FETCHED file is not in git: its mtime IS when we retrieved it, which is the
    ;; honest value (the F7 rule's documented fallback), and the run prints it
    {:retrieved-at (str (Instant/ofEpochMilli (.lastModified f))) :from :mtime}))

(defn- extract-pdf
  "pdftotext -layout (the ingest layer's preferred extractor), returning the text and the
  extractor identity the `:source` record carries."
  [^File f]
  (let [{:keys [exit out]} (shell/sh "pdftotext" "-layout" (.getPath f) "-")]
    (when-not (zero? exit)
      (throw (ex-info "pdftotext failed" {:file (.getPath f)})))
    {:text out :extractor {:tool "pdftotext" :mode "layout"}}))

;; --- main -----------------------------------------------------------------------

(defn- parse-flags [args]
  (loop [a (seq args) cfg {:cosmos default-cosmos :author nil :quiet false}]
    (if (empty? a) cfg
            (let [[k v & more] a]
              (case k
                "--cosmos" (recur more (assoc cfg :cosmos v))
                "--author" (recur more (assoc cfg :author v))
                "--quiet"  (recur (rest a) (assoc cfg :quiet true))
                (throw (ex-info (str "unknown flag: " k) {:flag k})))))))

(defn -main [& args]
  (let [{:keys [cosmos author quiet]} (parse-flags args)]
    (when (str/blank? (str author))
      (println "usage: kb-enrich --author <operator>/<agent> [--cosmos <path>] [--quiet]")
      (println "  --author is REQUIRED and has no default: it is inside every topos.")
      (System/exit 2))
    (let [log (if quiet (fn [& _] nil) (fn [& xs] (apply println xs)))
          ref (atom (mcp/build-state {:cosmos-path cosmos}))
          k0  (:cosmos @ref)
          t0  (System/nanoTime)]
      (log (str "before: " (pr-str (select-keys (call ref "kb_stats" {}) [:topos :syntagmata :link-arcs]))))

      ;; 1. admit the documents (pure ingest; one persist barrier at the end)
      (let [docs (reduce
                  (fn [m {:keys [id file uri fmt title license] :as e}]
                    (let [f (io/file file)]
                      (when-not (.exists f) (throw (ex-info "missing enrichment file" {:file file})))
                      (let [prov (provenance-time f)
                            base {:uri uri :format fmt :title title :license license
                                  :retrieved-at (:retrieved-at prov) :demiourgos author}
                            r    (if (= :pdf fmt)
                                   (let [{:keys [text extractor]} (extract-pdf f)]
                                     (an/ingest (:kosmos m) (merge base {:text text :extractor extractor})))
                                   (an/ingest (:kosmos m) (merge base {:text (slurp f)})))]
                        (if (= :ok (:status r))
                          (let [t (get-in r [:result :document-topos])]
                            (log (format "  admitted %-58s -> %s (%d blocks, %s)"
                                         uri (subs t 0 12) (count (get-in r [:result :blocks])) (name (:from prov))))
                            (assoc m :kosmos (:kosmos r) :docs (assoc (:docs m) id t)))
                          ;; A CHANGED document collides by design: the store keeps the
                          ;; revision it already holds and the driver says so, rather than
                          ;; aborting the whole pass (the loop's policy is the sanctioned
                          ;; rebuild; an enrichment pass that carries on and reports is
                          ;; the same honesty at a smaller scale).
                          (if-let [stored (get-in r [:cause :collision :doc])]
                            (do (log (format "  REFUSED %-56s changed since the stored revision — keeping %s"
                                             uri (subs (str stored) 0 12)))
                                (assoc m :docs (assoc (:docs m) id stored)))
                            (throw (ex-info "ingest refused" {:doc id :cause (:cause r)})))))))
                  {:kosmos k0 :docs {}}
                  doc-set)]

        ;; the pure ingest produced a NEW cosmos VALUE; the surface (which every
        ;; link/transclude/compose below goes through) only sees what is in its state,
        ;; so hand it over and PERSIST before authoring anything — the loop's barrier.
        (swap! ref assoc :cosmos (:kosmos docs) :zetesis nil)
        (log (str "  persist (barrier 1): " (pr-str (call ref "kb_persist" {}))))

        ;; 2. links: the specific block of ours -> the new document
        (let [linked (reduce
                      (fn [acc {:keys [doc phrase why]}]
                        (let [target (get-in docs [:docs doc])
                              from   (bind-block ref phrase (get-in (first (filter #(= doc (:id %)) doc-set)) [:title]))]
                          (call ref "kb_link" {"from" from "to" target "defer" true})
                          (log (format "  link  %s -> %s  (%s)" (subs from 0 12) (subs target 0 12) why))
                          (conj acc [from target])))
                      [] referrers)]

          ;; 3. transclusions with an EXTENT where our text genuinely quotes the source
          (let [trans (reduce
                       (fn [acc {:keys [doc phrase in-doc referrer-ref]}]
                         (let [src (bind-block ref in-doc nil)
                               off (offsets-of ref src phrase)]
                           (if off
                             (let [[o l] off
                                   r (call ref "kb_transclude" {"source" (str src "@" o "." l) "defer" true})
                                   rel (addr r)
                                   from (bind-block ref referrer-ref nil)]
                               (call ref "kb_link" {"from" from "to" rel "defer" true})
                               (log (format "  extent %s@%d.%d -> relation %s (linked from %s)"
                                            (subs src 0 12) o l (subs rel 0 12) (subs from 0 12)))
                               (conj acc rel))
                             (do (log (format "  no extent: %s not found in %s" (pr-str phrase) (subs src 0 12)))
                                 acc))))
                       [] quotes)]

            ;; 4. the enrichment anthology: the external documents BESIDE the blocks of ours
            ;; that refer to them. `ours` must be the referring BLOCKS (`(map first linked)`);
            ;; the first mint passed `(map second linked)` — the link TARGETS, which are the
            ;; same five documents again — so its :sequence held five refs twice (F28).
            ;; The document already exists at its stable address, so this is an EDIT: an
            ;; EDITION is minted at its own address and the first arrangement stays held as
            ;; the document's origin (never deleted silently).
            (let [ours    (vec (distinct (map first linked)))
                  theirs  (vec (distinct (vals (:docs docs))))
                  refs    (vec (distinct (concat theirs ours)))
                  title   "Enrichment — what our documents refer to"
                  origin  (:topos (first (:matches (call ref "kb_lookup" {"by" "syntagma"
                                                                          "title" title
                                                                          "demiourgos" author}))))
                  arr     (call ref "kb_compose" (cond-> {"title" title "demiourgos" author
                                                          "refs" refs "defer" true}
                                                   origin (assoc "edition_of" origin)))]
              (log (format "  anthology %s with %d members (%d external + %d referring blocks)%s"
                           (subs (addr arr) 0 12) (count refs) (count theirs) (count ours)
                           (if origin (str " — EDITION of " (subs origin 0 12) ", the first mint stays held") "")))
              (log (str "kb_persist: " (pr-str (call ref "kb_persist" {}))))
              (log (str "after:  " (pr-str (select-keys (call ref "kb_stats" {}) [:topos :syntagmata :link-arcs]))))
              {:author author
               :documents (:docs docs)
               :links (count linked)
               :extent-relations trans
               :anthology (addr arr)
               :anthology-edition-of origin
               :ms (/ (- (System/nanoTime) t0) 1e6)})))))))
