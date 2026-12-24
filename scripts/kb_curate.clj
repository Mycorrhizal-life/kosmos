(ns kb-curate
  "Curation pass over the DERIVED dogfood cosmos (target/kb-dogfood/cosmos.edn,
  gitignored): author syndesmoi where a person would assert one, compose
  anthologies, and build essays out of SPANNED methexis participations.

  Everything mutating travels over the MCP surface (`handle-line`, the same
  entry point the stdio server and the HTTP adapter use); reads bind names
  deterministically with kb_lookup before anything is written (docs/CURATION.md's
  discovery → binding → composition loop).

  RE-RUN BEHAVIOUR (stated, and measured by running it twice):
    * links      — `kb_link` conj's into the link sets, so re-asserting one is a
                   NO-OP (demiourgia/tie-syndesmos → cosmos/link).
    * spans      — content-addressed (source+off+len+text), so the same span is
                   the same piece: NO-OP.
    * methexeis  — addressed by `methexis|<source>`: NO-OP.
    * prose      — `kb_admit` at the derived topos: NO-OP.
    * anthologies/essays — `kb_compose` LOCATES an arrangement that already holds
                   the sequence and returns it with `:idempotent true`: NO-OP.
    So a second run changes nothing and mints no edition. It would COLLIDE
    (`:collision`, refusing) only if a document with the same title+maker
    already held a DIFFERENT sequence — which is exactly the case the pass
    probes on purpose in the `--edition-probe` step, where the honest answer is
    a refusal and then `:edition-of`.

  Usage (scripts/ is NOT on the classpath):
    clojure -J-Xmx4g -M -e '(load-file \"scripts/kb_curate.clj\") ((resolve (quote kb-curate/-main)) \"--author\" \"<operator>/<agent>\")'
    (flags go INSIDE the evaluated form: `-M -e FORM arg...` treats the first
    trailing argument as a script path, so it never reaches this driver)
    flags: --author <operator>/<agent>   REQUIRED. The author every authored object
           carries (:demiourgos). There is NO default: an assertion with someone
           else's or a generic name on it is worthless as an audit trail, so a
           re-run by a different agent cannot inherit this one's attribution. Use
           the repo's own principal shape (<operator>/<agent>, as in MCP.md's
           `ada/scribe`), which is the same shape the Prosopon model names.
           --cosmos <path> (default $KB_COSMOS or target/kb-dogfood/cosmos.edn)
           --edition-probe   also attempt the changed-arrangement path on purpose
           --quiet           summary only"
  (:require [cheshire.core :as json]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [knowledgebase.mcp :as mcp])
  (:import (java.io File)))

(def default-cosmos "target/kb-dogfood/cosmos.edn")

;; --- the MCP surface ------------------------------------------------------------

(defn- call
  "One tools/call over handle-line. Throws on a tool error — a refusal must
  never be mistaken for a success."
  [ref tool args]
  (let [line (json/generate-string {"jsonrpc" "2.0" "id" 1 "method" "tools/call"
                                    "params" {"name" tool "arguments" args}})
        resp (json/parse-string (mcp/handle-line ref line) true)
        res  (:result resp)]
    (when (or (:error resp) (:isError res))
      (throw (ex-info (str tool " refused") {:tool tool :resp (pr-str resp)})))
    (edn/read-string (get-in res [:content 0 :text]))))

(defn- call-or-cause
  "Like `call`, but returns {:error cause} instead of throwing — for the steps
  whose REFUSAL is the evidence (the edition probe)."
  [ref tool args]
  (let [line (json/generate-string {"jsonrpc" "2.0" "id" 1 "method" "tools/call"
                                    "params" {"name" tool "arguments" args}})
        resp (json/parse-string (mcp/handle-line ref line) true)
        res  (:result resp)]
    (if (or (:error resp) (:isError res))
      {:error (edn/read-string (get-in res [:content 0 :text]))}
      {:ok (edn/read-string (get-in res [:content 0 :text]))})))

(defn- doc-topos
  "Bind a document by NAME — kb_lookup's syntagma mode is a pure computation of
  the stable address, so this is deterministic, not a search. `dm` is the
  author the document was INGESTED under (the build driver's --demiourgos), and
  it is required: guessing it would silently bind nothing.

  A retitled document is a DRIVER update, not a product problem: the titles below
  are the documents' own H1s, so when one changes (e.g. docs/MCP.md went from
  'the 28 tools' to 'the 27 tools' when the catalogue collapsed) the lookup fails
  here. The failure therefore SEARCHES for the title's own words and prints the
  closest titles it can see, so the fix is one line rather than a hunt."
  [ref title dm]
  (let [m (:matches (call ref "kb_lookup" {"by" "syntagma" "title" title
                                           "demiourgos" dm}))]
    (or (:topos (first m))
        (let [near (try (->> (:hits (call ref "kb_search" {"query" title "mode" "lexical" "limit" 5}))
                             (map (fn [h] (or (:title h) (get-in h [:citations 0 :title]))))
                             (remove nil?)
                             distinct)
                        (catch Exception _ nil))]
          (throw (ex-info (str "no document titled " (pr-str title)
                               (when (seq near) (str " — the corpus has: " (pr-str near))))
                          {:title title :near near}))))))

(defn- block-topos
  "Bind a BLOCK by a distinctive phrase: kb_lookup's text mode is word-boundary
  containment over the identity-keyed index, so it is deterministic too."
  [ref contains]
  (let [m (:matches (call ref "kb_lookup" {"by" "text" "contains" contains}))]
    (or (:topos (first m))
        (throw (ex-info (str "no piece containing " (pr-str contains)) {:contains contains})))))

;; --- 1. syndesmoi a person would assert -----------------------------------------

(def ^:private asserted-links
  "Each pair is an ASSERTION a person makes (see the reason), not a by-product of
  composing anything: [from-title to-title why]."
  [["Curation — the anthology pattern as a first-class workflow"
    "Ekdosis ↔ methexis semantics: does a participant see a correction?"
    "CURATION.md already says 'Mechanism and evidence: ekdosis-methexis-semantics.md' — the cross-reference the prose makes"]
   ["Is HTTP enough, or do we need our own layer 7? — a design-input memo"
    "MCP surface benchmark — Wikipedia corpus, three Apeiron backends, live noema"
    "the memo cites this measurement as the evidence that would change its mind"]
   ["Architecture" "Nomenclature — Greek glossary"
    "the structure doc and the vocabulary that names it, asserted as siblings"]
   ["The `cosmos` CLI — the pantokrator's own surface (design)" "MCP reference — the 27 tools"
    "cli-design.md plans its verb surface against this catalogue (its §7.3 says so)"]
   ["Web interface — the operator dashboard" "MCP reference — the 27 tools"
    "the dashboard's read model is the same surface"]
   ["Mapping the KnowledgeBase code to the Xanadu concepts" "AGENTS.md — KnowledgeBase"
    "AGENTS.md names this mapping as the concept-to-code reading — the prose's own cross-reference"]
   ["llmwiki fitness — can KnowledgeBase host an agent's knowledge base?" "Dogfood — operating on our own documents"
    "the fitness note's claim ↔ the loop that exercises it on this repo"]
   ["Embedding backends — bundled in-process inference (decision input, D2/§9)"
    "Embedding provisioning — the BUNDLED in-process ONNX backend, live"
    "the decision note ↔ the operator recipe that provisions it"]
   ["Identity — Prosopon, possession proof, canonical request (P0 core + P1 wiring + P2 grants)"
    "MCP reference — the 27 tools"
    "the identity memo specifies what the surface's write gate implements"]
   ["Security hardening for collaborative agentic incident response — a spec discussion"
    "Security Policy"
    "the spec ↔ the shipped limits doc it hardens"]
   ["Syndesmoi across the Koine boundary" "Federation sketch — docuverves of cosmoi"
    "the koine memo is the follow-on of the federation sketch's cross-cosmos question"]
   ["Federation semantic search — a decision sketch (Revision 2)" "Syndesmoi across the Koine boundary"
    "D1's no-vector-crosses rule and the authored/derived crossing rule are the same boundary seen twice"]
   ["The Xanadu lineage — from ELF to a docuverse" "WHY"
    "the lineage note is the reading behind WHY's argument"]
   ["Nelson (1965) — \"A File Structure for the Complex, the Changing and the Indeterminate\"" "The Xanadu lineage — from ELF to a docuverse"
    "the root paper ↔ the note that traces its descent"]
   ["Retrieval strategy sketch — balancing zetesis, noema, and crawling" "KnowledgeBase Roadmap"
    "the sketch informs the roadmap's retrieval items"]
   ["MCP tester report & suggestions — round 3 (post \"Tier 2\" update)" "MCP reference — the 27 tools"
    "an audit of the surface, asserted against the surface it audited"]
   ["UAT Runbook — KnowledgeBase QA agent" "Dogfood — operating on our own documents"
    "two operating procedures for the same repo, each the other's sibling"]])
(defn- author-links! [ref log author]
  (let [rows (for [[a b why] asserted-links]
               (let [ta (doc-topos ref a author) tb (doc-topos ref b author)
                     r  (call ref "kb_link" {"from" ta "to" tb})]
                 {:from a :to b :why why :from-topos ta :to-topos tb
                  :link r}))]
    (log (str "authored " (count rows) " syndesmoi (each is an assertion, reason per row):"))
    (doseq [{:keys [from to why]} rows] (log (str "  • " from "  <->  " to "\n      why: " why)))
    (log "\nboth directions, read back through the surface:")
    ;; ONE assertion, TWO indexes: links_from(FROM) holds TO, and
    ;; backlinks(TO) holds FROM. (The first version of this check read the pair
    ;; backwards and reported `false` for links that were there — a raw read
    ;; settled it; the check is now the directional one.)
    (doseq [{:keys [from-topos to-topos from to]} (take 3 rows)]
      (let [fwd (call ref "kb_links_from" {"topos" from-topos})
            bwd (call ref "kb_links_backlinks" {"topos" to-topos})]
        (log (str "  links_from(" (subs from-topos 0 12) ") contains " (subs to-topos 0 12) "? "
                  (boolean (some #{to-topos} fwd))
                  "  ·  backlinks(" (subs to-topos 0 12) ") contains " (subs from-topos 0 12) "? "
                  (boolean (some #{from-topos} bwd))))))
    rows))

;; --- 2. anthologies -------------------------------------------------------------

(def ^:private arcs
  "Three coherent arrangements over DOCUMENTS (docs/CURATION.md: composition
  order is the curator's opinion, and kb_cite reports exactly that sequence)."
  [["Anthology — identity and authority (P0–P2)"
    ["Identity — Prosopon, possession proof, canonical request (P0 core + P1 wiring + P2 grants)"
     "MCP reference — the 27 tools"
     "Security Policy"
     "Security hardening for collaborative agentic incident response — a spec discussion"]]
   ["Anthology — federation and the Koine boundary (D1/F2)"
    ["Federation sketch — docuverves of cosmoi"
     "Federation semantic search — a decision sketch (Revision 2)"
     "Syndesmoi across the Koine boundary"
     "Koine permission granularity — verbs, axes and presets"
     "Is HTTP enough, or do we need our own layer 7? — a design-input memo"]]
   ["Anthology — retrieval and the ask (zetesis → noema → kb_ask)"
    ["Retrieval strategy sketch — balancing zetesis, noema, and crawling"
     "MCP surface benchmark — Wikipedia corpus, three Apeiron backends, live noema"
     "Embedding backends — bundled in-process inference (decision input, D2/§9)"
     "Dogfood — operating on our own documents"
     "Inclusion (member → containing arrangements) — a deferred design note"]]])

(defn- compose-anthologies! [ref log author]
  (let [rows (for [[title members] arcs]
               (let [refs (mapv #(doc-topos ref % author) members)
                     r    (call ref "kb_compose" {"title" title "demiourgos" author
                                                  "refs" refs "defer" true})]
                 {:title title :members members :refs refs :result r}))]
    (log (str "composed " (count rows) " anthologies:"))
    (doseq [{:keys [title members result]} rows]
      (log (str "  • " title "\n      members: " (count members)
                "  topos " (subs (:topos result) 0 12)
                "  stable " (subs (:stable result) 0 12)
                "  idempotent? " (:idempotent result) "  edition? " (:edition result))))
    rows))

;; --- 3. essays out of SPANNED participations ------------------------------------

(defn- relation-of
  "TRANSCLUDE an extent of a source block's RENDERED text and return the RELATION
  topos. There is no span piece to mint (RULED 2026-10-16: an address is not a
  piece), so the transclusion is the whole step. The offsets are computed against
  `dispatch/render` — for an ingested :block that is the payload envelope, not the
  visible text (docs/DOGFOOD.md F-B); this function says which space it used so the
  caller can report it."
  [ref log source phrase offset-in space]
  (let [r (call ref "kb_transclude" {"source" (str source "@" offset-in "." (count phrase))})]
    (log (str "  extent " (subs source 0 12) " at " offset-in ".." (+ offset-in (count phrase))
              " in the " (name space) " space -> relation " (subs (:methexis-topos r) 0 12)
              "  quoted: " (pr-str phrase)))
    (:methexis-topos r)))

(defn- prose!
  "Fresh connective prose as an ordinary piece (the corpus_essay.clj shape)."
  [ref log author text]
  (let [r (call ref "kb_admit" {"piece" {"kind" "payload" "payload" text
                                         "title" (subs text 0 (min 40 (count text)))
                                         "demiourgos" {"name" author}}
                                "defer" true})]
    (log (str "  prose " (subs (:topos r) 0 12) ": " (pr-str (subs text 0 (min 60 (count text))))))
    (:topos r)))

(defn- participate!
  "Transclude a source (whole piece or span address) and return the
  participation's topos."
  [ref log source]
  (let [r (call ref "kb_transclude" {"source" source "defer" true})]
    (log (str "  participation of " (if (> (count source) 64) (str (subs source 0 12) "@…") (subs source 0 12))
              " -> " (subs (:methexis-topos r) 0 12)))
    (:methexis-topos r)))

(defn- essay!
  "One essay: spanned participations + whole-piece participations + fresh prose,
  composed in order. Returns the row for the report."
  [ref log {:keys [title visible-source envelope-source whole-source author]}]
  (log (str "\nessay: " title))
  (let [;; the passage is taken FROM THE DATA — a substring of the block's own
        ;; visible text — and then spanned in BOTH offset spaces: the VISIBLE
        ;; offsets (what a caller who can see the text would compute) and the
        ;; RENDERED ones (the envelope, which is what `span/source-text` measures
        ;; for an ingested block). The pair is the F-B evidence, byte for byte.
        src   (or visible-source envelope-source)
        ans   (call ref "kb_hyle_get" {"topos" src})
        ;; the piece, wherever the surface puts it: a newer answer carries
        ;; server-assigned metadata beside it (`{:piece … :admitted-at …}`)
        piece (or (:piece ans) ans)
        vis   (str (get-in piece [:block :text]))
        rend  (str (:payload piece))
        off0  20
        len   28
        phrase (subs vis (min off0 (max 0 (- (count vis) len))) (min (count vis) (+ (min off0 (max 0 (- (count vis) len))) len)))
        off-v (str/index-of vis phrase)
        off-r (str/index-of rend phrase)
        span-v (when off-v (relation-of ref log src phrase off-v :visible))
        span-r (when off-r (relation-of ref log src phrase off-r :rendered))
        quoted (fn [st] (:text (first (:matches (call ref "kb_cite" {"topos" st})))))
        ;; the transclusion IS the relation: no second step, and the same extent
        ;; twice is the SAME relation (identity-transparent, by construction)
        part-v span-v
        part-r span-r
        _ (log (str "  BYTE COMPARISON for the same passage " (pr-str phrase) ":"))
        _ (log (str "    span in the VISIBLE space  (off " off-v ") -> quoted " (pr-str (quoted span-v))))
        _ (log (str "    span in the RENDERED space (off " off-r ") -> quoted " (pr-str (quoted span-r))))
        _ (log (str "    equal to the phrase? visible-space " (= phrase (quoted span-v))
                    " · rendered-space " (= phrase (quoted span-r))
                    "   [the payload embeds the visible text, so the rendered offsets are the visible ones shifted by the envelope prefix]"))
        whole (when whole-source (participate! ref log whole-source))
        p1    (prose! ref log author (str "An essay assembled as passages: the point is that the quoted parts "
                                   "stay where they were written, and the connective tissue is new."))
        p2    (prose! ref log author (str "What follows is not a copy of a document; it is a participation in one, "
                                   "at byte-precise offsets — the same content, knowably, in another place."))
        refs  (vec (remove nil? [part-v p1 part-r p2 whole]))
        r     (call ref "kb_compose" {"title" title "demiourgos" author "refs" refs "defer" true})]
    (log (str "  composed " title " -> " (subs (:topos r) 0 12) " (" (count refs) " members, idempotent? "
              (:idempotent r) ")"))
    {:title title :topos (:topos r) :stable (:stable r) :refs refs :idempotent (:idempotent r)
     :spanned [part-v part-r] :offsets {:visible off-v :rendered off-r}
     :texts {:visible (when off-v (subs vis off-v (min (count vis) (+ off-v (count phrase)))))
             :rendered (when off-r (subs rend off-r (min (count rend) (+ off-r (count phrase)))))}}))

;; --- 4. the read side -----------------------------------------------------------

(defn- read-side! [ref log author {:keys [anthologies essays]}]
  (log "\n=== read side ===")
  (let [a      (get-in (first anthologies) [:result :topos])
        e      (:topos (first essays))
        render (fn [t] (call ref "kb_syntagma_render" {"topos" t}))
        cite   (fn [t] (:matches (call ref "kb_cite" {"topos" t})))]
    (log (str "kb_syntagma_render of an ANTHOLOGY (recursive, methexis-transparent): " (subs a 0 12)))
    (let [rows (render a)
          p0   (:piece (first rows))
          kids (:rendered p0)]
      (log (str "  rows: " (count rows) " — one per member document, each {:ref :piece}"))
      (log (str "  row 0 :piece is the member's PIECE map, " (count p0) " keys: "
                (pr-str (sort (map name (keys p0))))))
      (log (str "  its :rendered children: " (count kids) " rows — the member document's OWN members,"
                " resolved recursively (syntagma.clj:267-291, cycle-guarded)"))
      (log (str "  first child: kind " (pr-str (get-in (first kids) [:piece :kind]))
                ", title " (pr-str (get-in (first kids) [:piece :title]))))
      (log "  [a methexis member renders through to its ORIGIN here too — see the essay's cite rows below]"))
    (log "\nkb_cite of the ANTHOLOGY (ordered provenance, positions):")
    (doseq [r (cite a)]
      (log (str "  #" (:position r) " " (name (:kind r)) " origin " (subs (:origin r) 0 12)
                " title " (pr-str (:title r)))))
    (log "\nkb_cite of an ESSAY (spanned participations carry :span + :text):")
    (doseq [r (cite e)]
      (log (str "  #" (:position r) " " (name (:kind r)) " origin " (subs (str (:origin r)) 0 12)
                (when (:span r) (str " span " (pr-str (select-keys (:span r) [:off :len]))))
                (when (:text r) (str " text " (pr-str (:text r)))))))
    (log (str "\nkb_lookup binds the anthology by NAME: "
              (pr-str (call ref "kb_lookup" {"by" "syntagma"
                                             "title" (:title (first anthologies))
                                             "demiourgos" author}))))
    (log "\nkb_ask against the new material:")
    (doseq [[q mode] [["anthology identity authority" "lexical"]
                      ["retrieval ask zetesis noema" "lexical"]
                      ["spanned participation essay passages" "lexical"]
                      ["which documents make up the identity and authority arc" "semantic"]]]
      (let [r (call ref "kb_ask" (cond-> {"query" q "limit" 3} mode (assoc "mode" mode)))]
        (log (str "  [" mode "] " (pr-str q) " -> " (count (:hits r)) " hits"
                  (when (:degraded r) (str " (DEGRADED: " (:cause r) ")"))))
        (doseq [h (:hits r)]
          (log (str "     " (subs (:topos h) 0 12) " " (name (or (:kind h) :piece)) " "
                    (pr-str (:title h)) " score " (format "%.2f" (double (:score h)))
                    " cites " (pr-str (mapv (fn [c] [(:title c) (:uri c) (:participation c)])
                                            (:citations h))))))))
    (log (str "\nkb_stats: "
              (pr-str (select-keys (call ref "kb_stats" {})
                                   [:topos :syntagmata :methexeis :by-kind :link-arcs]))))))

;; --- 5. the edition probe (on purpose) ------------------------------------------

(defn- edition-probe! [ref log author arcs-rows]
  (log "\n=== edition probe (the changed-arrangement path, on purpose) ===")
  (let [title (first (first arcs))
        members (second (first arcs))
        refs (mapv #(doc-topos ref % author) members)
        changed (conj refs (doc-topos ref "Dogfood — operating on our own documents" author))
        arrangement (get-in (first arcs-rows) [:result :topos])
        no-edition (call-or-cause ref "kb_compose" {"title" title "demiourgos" author
                                                    "refs" changed "defer" true})
        with-edition (call-or-cause ref "kb_compose" {"title" title "demiourgos" author
                                                      "refs" changed "defer" true
                                                      "edition_of" arrangement})]
    (log (str "  recomposing " (pr-str title) " with a CHANGED sequence, no :edition-of:"))
    (log (str "    " (pr-str (or (:error no-edition) (:ok no-edition)))))
    (log (str "  the same with :edition-of <an arrangement of this document>:"))
    (log (str "    " (pr-str (or (:error with-edition) (:ok with-edition)))))
    {:collision (:error no-edition) :edition (:ok with-edition)}))

;; --- main -----------------------------------------------------------------------

(defn- parse-flags [args]
  (loop [args (vec args), cfg {:cosmos nil :author nil :edition-probe false :quiet false}]
    (if (empty? args)
      cfg
      (let [k (first args), more (vec (rest args))]
        (case k
          "--cosmos"        (recur (vec (rest more)) (assoc cfg :cosmos (first more)))
          "--author"        (recur (vec (rest more)) (assoc cfg :author (first more)))
          "--edition-probe" (recur more (assoc cfg :edition-probe true))
          "--quiet"         (recur more (assoc cfg :quiet true))
          (throw (ex-info (str "unknown flag: " k) {:flag k})))))))

(defn -main [& args]
  (let [cfg (parse-flags args)
        author (:author cfg)
        path (or (:cosmos cfg) (System/getenv "KB_COSMOS") default-cosmos)]
    (when (str/blank? (str author))
      (println "usage: kb-curate --author <operator>/<agent> [--cosmos <path>] [--edition-probe] [--quiet]")
      (println "  --author is REQUIRED and has no default: every authored object carries it as its")
      (println "  :demiourgos, and an object attributed to a generic name (or to another agent) is")
      (println "  worthless as an audit trail. Use the repo's principal shape, <operator>/<agent>.")
      (System/exit 2))
    (when-not (.exists (io/file path))
      (println (str "no cosmos at " path " — build it first (scripts/kb_dogfood_build.clj)"))
      (System/exit 2))
    (let [log (if (:quiet cfg) (fn [& _] nil) (fn [& xs] (apply println xs)))
          ref (atom (mcp/build-state {:cosmos-path path}))]
      (log (str "cosmos: " path))
      (log (str "author: " author))
      (log (str "stats before: " (pr-str (select-keys (call ref "kb_stats" {}) [:topos :syntagmata :link-arcs]))))
      (let [links (author-links! ref log author)
            anthologies (compose-anthologies! ref log author)
            essays [(essay! ref log {:author author
                                     :title "Essay — what the ask arc knows, in passages"
                                     :visible-source (block-topos ref "same content knowably")
                                     :whole-source (doc-topos ref "Dogfood — operating on our own documents" author)})
                    (essay! ref log {:author author
                                     :title "Essay — the write gate, quoted from the surface"
                                     :envelope-source (block-topos ref "mutating-call")
                                     :visible-source (block-topos ref "authored relations cross")})]
            _ (read-side! ref log author {:anthologies anthologies :essays essays})
            _ (log (str "\nkb_persist: " (pr-str (call ref "kb_persist" {}))))
            _ (log (str "\nstats after: " (pr-str (select-keys (call ref "kb_stats" {}) [:topos :syntagmata :link-arcs]))))]
        (when (:edition-probe cfg)
          (let [probe (edition-probe! ref log author anthologies)]
            (log (str "\nkb_persist after the probe: " (pr-str (call ref "kb_persist" {}))))
            (log (str "cosmos now contains an edition? " (boolean (:edition probe))))
            (log "\n=== boot-boundary check on the cosmos that now holds an edition ===")
            (try
              (let [st (mcp/build-state {:cosmos-path path})]
                (log (str "  BOOTED: " (count (:hyle (:cosmos st))) " hyle — the edition did NOT break the boundary")))
              (catch Exception e
                (log (str "  BOOT REFUSED: " (.getMessage e)))
                (log (str "    ex-data: " (pr-str (select-keys (ex-data e) [:topos :derived :kind]))))))))))))
