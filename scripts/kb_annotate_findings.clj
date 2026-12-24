(ns kb-annotate-findings
  "Annotate a FINDING in the dogfood cosmos itself, using the product's own features.

   WHY. The maintainer's standing instruction (2026-10-16): findings about the tooling must be
   authored INTO the cosmos through the MCP surface, not written around it, so that later
   searches over this material can find them and improve incrementally. This driver is the
   pattern, kept runnable.

   WHAT IT DOES (all over `handle-line`, the same entry point the stdio and HTTP adapters use):
     1. `kb_admit`      two prose blocks: the finding and its counter-evidence.
     2. `kb_lookup`     binds the EXACT evidence pieces by text (deterministic, no fuzziness):
                        the `tie-syndesmos` docstring (demiourgia.clj) and the `methexis-topos`
                        docstring (cosmos.clj).
     3. `kb_transclude` transcludes an EXTENT of the demiourgia block covering the sentence that
                        states the reification ('materialized as span hyle first') - offsets
                        computed against the source's rendered text - and transcludes the evidence
                        as whole-piece PARTICIPATIONS. There is no separate 'mint the address'
                        step (RULED 2026-10-16: an address is not a piece), and the SAME extent is
                        transcluded TWICE - the live demonstration that one extent is ONE relation,
                        however many times it is held.
     4. `kb_compose`    composes the finding as an arrangement whose members are those blocks and
                        participations (including the repeated one).
     5. `kb_link`       authors a syndesmos finding -> evidence. NOTE THE PATTERN: a transclusion
                        alone does NOT appear in the relation's inverse (`:links-back`) unless a
                        forward link is also authored - the `:by-member` inclusion index reads
                        sequences, `:links-back` reads links, and they are different indexes.
     6. `kb_persist`    persists.
   Then it verifies itself in the same run: `kb_cite` on the composed arrangement (the manifest
   rows), `kb_links_backlinks` on the evidence (the authored inverse), `kb_spans` on the source
   (the RELATION's inverse: the extents of it that are quoted, with their holders), and one
   `kb_ask` for a phrase that exists ONLY in the annotation.

   Idempotent: pieces are content-addressed, `kb_compose` is addressed by title+maker, a repeated
   transclusion re-derives the same participation topos, and re-linking the same edge is a no-op.
   Run from the repo root (scripts/ is NOT on the classpath):

     clojure -M -e '(load-file \"scripts/kb_annotate_findings.clj\") ((resolve (quote kb-annotate-findings/-main)) \"--author\" \"<operator>/<agent>\")'

   Flags go INSIDE the evaluated form: `clojure -M -e FORM arg...` treats the
   first trailing argument as a script path, so it never reaches this driver.

   Options: --author <operator>/<agent> REQUIRED (the finding's :demiourgos is
   part of its topos), --cosmos <path> (default target/kb-dogfood/cosmos.edn),
   --quiet."
  (:require [knowledgebase.mcp :as mcp]
            [cheshire.core :as json]
            [clojure.edn :as edn]
            [clojure.string :as str]))

(def ^:private default-cosmos "target/kb-dogfood/cosmos.edn")

;; --- the surface ---------------------------------------------------------------

(defn- call
  "ONE tools/call over handle-line. Returns {:payload <decoded> :is-error bool}."
  [ref tool args]
  (let [line (json/generate-string {"jsonrpc" "2.0" "id" 1 "method" "tools/call"
                                    "params" {"name" tool "arguments" args}})
        resp (json/parse-string (mcp/handle-line ref line) true)
        res  (:result resp)]
    {:is-error (boolean (:isError res))
     :payload  (when res (edn/read-string (get-in res [:content 0 :text])))})) 

(defn- ok!
  "A call that must succeed; throws with the tool's own error payload otherwise."
  [ref tool args]
  (let [{:keys [is-error payload]} (call ref tool args)]
    (when is-error
      (throw (ex-info (str tool " refused") {:tool tool :args args :payload payload})))
    payload))

;; --- evidence binding (deterministic) ------------------------------------------

(defn- hits
  "Search hits for a query (lexical by default): [{:topos :title} …]. `kb_search` returns a
   VECTOR of hits (kb_ask wraps them under :hits), so accept both shapes."
  ([ref query] (hits ref query "lexical"))
  ([ref query mode]
   (let [r (ok! ref "kb_search" {"query" query "mode" mode "limit" 8})
         hs (cond (vector? r) r
                  (:hits r) (:hits r)
                  (:matches r) (:matches r)
                  :else [])]
     (mapv (fn [h] {:topos (:topos h)
                    :title (or (:title h) (get-in h [:citations 0 :title]))})
           hs))))

(defn- addr
  "A tool result that is an address: a bare string, or a map carrying it under the key the tool
   uses (:topos, :methexis-topos, :span-topos, :address)."
  [r]
  (cond (string? r) r
        (map? r) (or (:topos r) (:methexis-topos r) (:span-topos r) (:address r)
                     (throw (ex-info "tool returned no address" {:result r})))
        :else (throw (ex-info "tool returned no address" {:result r}))))

(defn- piece-of
  "The PIECE `kb_hyle_get` answers, wherever the surface puts it.

   The tool's answer carries server-assigned metadata BESIDE the piece where a newer
   surface adds one — `{:piece <piece> :admitted-at <instant|:unknown>}` — and this driver
   reads the piece, never the envelope. Coupling to 'the answer IS the piece' is what broke
   this driver once (F45): a surface change that put the piece one key deeper turned every
   evidence candidate into a miss, and the failure read as 'no fetched piece contains the
   phrase', not as a shape mismatch."
  [ref topos]
  (let [r (ok! ref "kb_hyle_get" {"topos" topos})]
    (or (:piece r) r)))

(defn- piece-contains? [piece phrase]
  (let [texts (remove nil? [(:payload piece) (get-in piece [:block :text]) (:text piece)])]
    (boolean (some #(and (string? %) (not (neg? (.indexOf ^String % phrase)))) texts))))

(defn- evidence-block
  "Binds ONE evidence block: search, then FETCH and verify the exact phrase is in the piece -
   search is fuzzy by design, the fetch is the proof. A hit whose citation title equals `title`
   is preferred (a quoting block elsewhere must not win), but the phrase check decides. Throws
   naming every candidate it rejected, so a miss is never silent."
  [ref phrase title]
  (let [cands (hits ref phrase)
        ordered (sort-by (fn [h] (if (and title (= title (:title h))) 0 1)) cands)
        tried (for [h ordered
                    :let [p (piece-of ref (:topos h))]
                    :when (piece-contains? p phrase)]
                h)]
    (when (empty? tried)
      (throw (ex-info "no fetched piece contains the phrase" {:phrase phrase :title title
                                                             :candidates (mapv :topos cands)})))
    (:topos (first tried))))

(defn- piece-text
  "The source's rendered text as the cosmos holds it - what span offsets are measured against.
   `piece-of` reads the piece out of `kb_hyle_get`'s answer, so a surface that carries extra
   metadata beside it cannot change what this function sees."
  [ref topos]
  (let [piece (piece-of ref topos)]
    (or (when (string? (:payload piece)) (:payload piece))
        (throw (ex-info "the source's payload is not a string; offsets are undefined" {:topos topos})))))

(defn- extent-of
  "UTF-8 byte [off len] of `phrase` inside the source's rendered text, or throws."
  [ref topos phrase]
  (let [text (piece-text ref topos)
        i    (.indexOf text phrase)]
    (when (neg? i) (throw (ex-info "phrase not in the source's text" {:topos topos :phrase phrase})))
    (let [b (.getBytes (subs text 0 i) "UTF-8")]
      [(alength b) (alength (.getBytes phrase "UTF-8"))])))

;; --- the annotation ------------------------------------------------------------

(defn- finding-block
  "The finding as an ordinary prose piece. `author` is REQUIRED: the piece's
   :demiourgos is part of its provenance, so the agent that made the assertion is
   the one that must be on it."
  [author]
  {:kind :block
   :payload (str "block|prose|text=Finding (address/relation split, 2026-10-16): a span is an "
                 "ADDRESS of an extent, the methexis is the RELATION that uses it. The repo "
                 "reified the address as a piece so it could be a link end and a sequence "
                 "member; the relation is expressed in two places (methexis pieces, and reified "
                 "span pieces held directly). Consequences: F-B is the extent space (rendered "
                 "bytes), F-C is the missing relation inverse, and a remote extent is refused at "
                 "resolve although the address grammar accepts it.")
   :block   {:kind :prose
             :text (str "Finding (address/relation split, 2026-10-16): a span is an ADDRESS of an "
                        "extent, the methexis is the RELATION that uses it. The repo reified the "
                        "address as a piece so it could be a link end and a sequence member; the "
                        "relation is expressed in two places (methexis pieces, and reified span "
                        "pieces held directly). Consequences: F-B is the extent space (rendered "
                        "bytes), F-C is the missing relation inverse, and a remote extent is "
                        "refused at resolve although the address grammar accepts it.")}
   :demiourgos {:name author}})

(defn- pattern-block
  [author]
  {:kind :block
   :payload (str "block|prose|text=Authoring pattern observed: a transclusion alone does not "
                 "appear in the relation inverse unless a forward link is also authored. "
                 ":links-back reads authored links; :by-member reads the arrangements' "
                 "sequences. They are different indexes over the same relation, so annotate with "
                 "BOTH when the inverse must be complete.")
   :block   {:kind :prose
             :text (str "Authoring pattern observed: a transclusion alone does not appear in the "
                        "relation inverse unless a forward link is also authored. :links-back "
                        "reads authored links; :by-member reads the arrangements' sequences. "
                        "They are different indexes over the same relation, so annotate with "
                        "BOTH when the inverse must be complete.")}
   :demiourgos {:name author}})

(defn- annotate!
  [ref author]
  (let [;; 1. the finding's own prose (the topos comes back from the admit - never guessed)
        f-topos (addr (ok! ref "kb_admit" {"piece" (finding-block author)}))
        pat-topos (addr (ok! ref "kb_admit" {"piece" (pattern-block author)}))

        ;; 2. bind the evidence: search, then fetch and verify the exact phrase
        reif (evidence-block ref "materialized as span hyle first" "src/clojure/knowledgebase/demiourgia.clj")
        meth (evidence-block ref "participating twice in the same source yields the SAME topos"
                             "src/clojure/knowledgebase/cosmos.clj")

        ;; 3. the relation half: an EXTENT of the evidence, transcluded TWICE, plus the
        ;;    whole-piece participations. An address is not a piece, so there is no
        ;;    span to mint first - and one extent is ONE relation, however often held.
        [off len] (extent-of ref reif "materialized as span hyle first")
        extent-addr (str reif "@" off "." len)
        p-extent  (addr (ok! ref "kb_transclude" {"source" extent-addr}))
        p-extent2 (addr (ok! ref "kb_transclude" {"source" extent-addr}))
        p-reif (addr (ok! ref "kb_transclude" {"source" reif}))
        p-meth (addr (ok! ref "kb_transclude" {"source" meth}))

        ;; 5. the arrangement: prose + evidence participations, the extent twice
        composed (ok! ref "kb_compose" {"title" "Finding — a span is address, the methexis is the relation (2026-10-16)"
                                        "demiourgos" author
                                        "refs" [f-topos p-reif p-extent p-extent2 p-meth pat-topos]})

        ;; 6. the authored relation finding -> evidence
        _ (ok! ref "kb_link" {"from" (str f-topos) "to" reif})
        persisted (ok! ref "kb_persist" {})]
    {:finding f-topos
     :reification-block reif
     :methexis-block meth
     :extent-relation p-extent
     :participations {:reification p-reif
                      :extent p-extent :extent-again p-extent2 :methexis p-meth}
     :same-extent-twice? (= p-extent p-extent2)
     :arrangement (:topos composed)
     :persisted (:persisted persisted)}))

;; --- verification --------------------------------------------------------------

(defn- verify!
  [ref {:keys [arrangement reification-block extent-relation]}]
  (let [rows (ok! ref "kb_cite" {"topos" arrangement})
        back (ok! ref "kb_links_backlinks" {"topos" reification-block})
        spans (ok! ref "kb_spans" {"topos" reification-block})
        ask (ok! ref "kb_ask" {"query" "reified the address as a piece so it could be a link end"
                               "mode" "lexical" "limit" 3})]
    {:cite-rows (count (:matches rows))
     :cite (mapv (fn [r] {:position (:position r) :kind (:kind r)
                          :ref (subs (str (:ref r)) 0 12)
                          :origin (subs (str (:origin r)) 0 12)
                          :span (:span r)})
                 (:matches rows))
     :links-back (mapv #(subs (str %) 0 12) (or (when (vector? back) back) (:topoi back) []))
     :spans-index (mapv (fn [s] {:off (:off s) :len (:len s)
                                 :holders (mapv #(subs (str %) 0 12) (:holders s))})
                        (:spans spans))
     :ask-hits (mapv (fn [h] {:topos (subs (str (:topos h)) 0 12)
                              :snippet (subs (str (:snippet h)) 0 60)})
                     (:hits ask))}))

(defn- parse-args [args]
  (loop [a (seq args) cfg {:cosmos default-cosmos :author nil :quiet false}]
    (if (empty? a)
      cfg
      (let [[k v & more] a]
        (case k
          "--cosmos" (recur more (assoc cfg :cosmos v))
          "--author" (recur more (assoc cfg :author v))
          "--quiet"  (recur (rest a) (assoc cfg :quiet true))
          (throw (ex-info (str "unknown flag: " k) {:flag k})))))))

(defn -main [& args]
  (let [{:keys [cosmos author quiet]} (parse-args args)]
    (when (str/blank? (str author))
      (println "usage: kb-annotate-findings --author <operator>/<agent> [--cosmos <path>] [--quiet]")
      (println "  --author is REQUIRED and has no default: the finding's :demiourgos is part of its")
      (println "  provenance (inside the topos), so the agent that made the assertion must be on it.")
      (println "  Use the repo's principal shape, <operator>/<agent> (see docs/MCP.md's `ada/scribe`).")
      (System/exit 2))
    (let [ref (atom (mcp/build-state {:cosmos-path cosmos}))
          ann (annotate! ref author)
          ver (verify! ref ann)]
      (when-not quiet
        (println "cosmos:      " cosmos)
        (println "author:      " author)
        (println "finding block:" (:finding ann))
        (println "evidence:    " (:reification-block ann) "(demiourgia docstring)")
        (println "             " (:methexis-block ann) "(methexis-topos docstring)")
        (println "extent relation:" (:extent-relation ann) "(the relation over the extent)")
        (println "same extent transcluded twice -> the SAME participation topos?" (:same-extent-twice? ann))
        (println "arrangement: " (:arrangement ann) "persisted:" (:persisted ann))
        (println "cite rows:   " (:cite-rows ver))
        (doseq [r (:cite ver)]
          (println (format "  #%-2s %-9s ref=%s origin=%s span=%s"
                           (:position r) (name (:kind r)) (:ref r) (:origin r) (pr-str (:span r)))))
        (println "links-back on the evidence:" (:links-back ver) "(the authored inverse)")
        (println "kb_spans on the evidence:  " (:spans-index ver) "(the relation's inverse: extents + holders)")
        (println "kb_ask for a phrase only the annotation has:")
        (doseq [h (:ask-hits ver)] (println "  " (:topos h) (:snippet h))))
      {:arrangement (:arrangement ann)
       :same-extent-twice (:same-extent-twice? ann)
       :verification ver})))
