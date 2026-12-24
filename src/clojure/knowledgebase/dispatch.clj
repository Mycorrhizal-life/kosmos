(ns knowledgebase.dispatch
  "Open dispatch over hyle. With the Java core retired, hyle is plain data:
  every piece is a map carrying a :kind key, and dispatch happens on that key
  via multimethods — open by construction. A new datatype means writing
  `defmethod`s in its OWN namespace; no core file is touched.

  See docs/GLOSSARY.md for nomenclature."
  (:require [clojure.string :as str]
            [knowledgebase.cosmos :as c]
            ;; the `:syntagma` recipe shares the ADDRESS DERIVATION with the write
            ;; path (`syntagma.clj`) instead of restating it — one source of truth,
            ;; so the oracle and the writer cannot drift (F-A)
            [knowledgebase.syntagma :as sy]
            [knowledgebase.topos :as topos]))

;; --- Identity ----------------------------------------------------------------
;;
;; Identity recipes per kind. The default recipe covers any payload-bearing
;; kind: digest over (kind | provenance | payload).

(defmulti topos-of
  "The topos (place) of a piece, by kind."
  (fn [_cosmos piece] (:kind piece)))

(defmethod topos-of :default
  [_cosmos {:keys [kind payload demiourgos] :or {demiourgos {}}}]
  ;; F1: an optional demiourgos :key (CosmosId fingerprint) joins the
  ;; provenance part of the recipe. Pieces WITHOUT a key keep the original
  ;; `kind|name|payload` bytes, so existing topoi are unchanged.
  (let [nm  (:name demiourgos "")
        key (:key demiourgos)]
    (topos/of (if (some? key)
                (str (name kind) "|" nm "|" key "|" (pr-str payload))
                (str (name kind) "|" nm "|" (pr-str payload))))))

(defn explicit-recipe?
  "True when `kind` has its OWN identity method rather than inheriting `:default` —
  i.e. its recipe digests fields of its own (a :syntagma's title+maker, a :methexis's
  source, a :url, a :span, an :adoption). The `:default` family digests
  kind|provenance|payload, so for THOSE kinds an absent payload means the piece has no
  identity input at all (`demiourgia/empty-identity` refuses it rather than minting an
  address every such piece shares).

  `:default` appears in the table as an explicit key; it is excluded here because it IS
  the fallback, and a caller asking about a real kind never means it."
  [kind]
  ;; a REDEFINED `topos-of` (a test forcing a crash) must not turn into a cast error
  ;; from the introspection: if the table cannot be read, assume the kind HAS its own
  ;; recipe, i.e. never invent a refusal out of a broken instrument
  (try
    (let [tbl (.getMethodTable ^clojure.lang.MultiFn topos-of)]
      (and (not= :default kind) (contains? tbl kind)))
    (catch Exception _ true)))

(defmethod topos-of :methexis
  [_ {:keys [source off len]}]
  ;; participation identity = f(the EXTENT it asserts), never the holder:
  ;; two extents of one source are two relations, and the same extent held twice
  ;; is the SAME place (Nelson's "same content knowably in more than one spot").
  ;; No `:off`/`:len` means the WHOLE piece — the maximal extent — whose spelling
  ;; is unchanged, so pre-existing whole-piece participations keep their topoi.
  ;; MUST stay in step with `cosmos/methexis-topos` (the store re-derives every
  ;; hyle identity on verify, so a drift is a boot failure, not a silent one).
  (topos/of (str "methexis|" source
                 (when (and off len) (str "|" off "|" len)))))

(defmethod topos-of :syntagma
  [cosmos {:keys [title demiourgos sequence edition-of]}]
  ;; A document has TWO kinds of piece (F-A ruling, 2026-10-16):
  ;;
  ;;   - its ORIGIN sits at the STABLE address, derived from maker+title, so deep
  ;;     links into "the document" survive edits. Every reader treats the origin as
  ;;     a piece (`kb_hyle_get`, `kb_cite`, the inclusion index, exports), so that
  ;;     is where it must live;
  ;;   - an EDITION sits at its own ARRANGEMENT address, derived from its OWN
  ;;     `:sequence` and from the ORIGIN reached through the authored `:edition-of`
  ;;     it carries — the same derivation `syntagma.clj`'s compose/edit path uses.
  ;;
  ;; The oracle used to derive the STABLE address for every `:syntagma`, so an
  ;; edition was a piece the boot boundary refused: a cosmos holding one was one
  ;; boot away from unloadable. It must not become a rubber stamp either: the
  ;; address is derived from the piece's OWN content, so a repointed `:edition-of`
  ;; (or a changed `:sequence`) derives a different address and is refused, and an
  ;; edition whose parentage cannot be resolved throws rather than guessing.
  (if (nil? edition-of)
    (sy/syntagma-topos title demiourgos)
    ;; PARENT-relative, like the write path: `:edition-of` IS the parent the
    ;; arrangement derives from, so the oracle derives it in one hop and never
    ;; walks to the root (a depth-1 edition declares the origin, which is why its
    ;; address is unchanged). A repointed `:edition-of` derives a different
    ;; address and is still refused — the gate is unchanged, only cheaper.
    (sy/arrangement-topos edition-of sequence)))

;; --- Rendering ----------------------------------------------------------------

(defn- join-text
  "Non-blank string parts joined with a single space — the one separator every
  text path uses (paragraph soft wraps do the same)."
  [xs]
  (str/join " " (remove str/blank? xs)))

(defn visible-text
  "The text a READER SEES for a piece whose payload is a SERIALIZATION, or nil
  for a piece that is not one of those kinds:

    :block   the block's own `:text`, and a table row's `:cells`
    :source  the provenance's `:uri` and `:license`
    :message the note's body, in BOTH payload shapes: a legacy STRING payload
             IS the body, and a record payload's `:body` when that is a string
             (`:at` is the event time the identity digests, never text). nil
             when neither

  The payload envelope (`block|<kind>|text=…|level=2`) is NOT content. Indexing it
  made `block`, `text`, `level`, `cells` and `ordered` terms of every piece of that
  kind (docs/DOGFOOD.md F4), and citing it made a SPAN slice bytes no reader can
  see: one citation manifest quoted the same passage two different ways (F15),
  because the span path rendered the envelope while the search path rendered the
  text. This is the ONE definition of the visible text for those kinds — `render`
  serves every reader through it (`kb_cite`, `kb_syntagma_render`, `span`) and
  `zetesis/piece-text` delegates to it — so the two paths cannot disagree again.

  `:message` earns a rule because its payload is either a plain STRING (legacy
  notes) or a RECORD `{:body … :at …}` (current notes): the open default gathered
  STRING payloads only, so a record-payload note's body was invisible to the
  inverted index. A body-only rule written as `(:body (:payload piece))` would
  have DELETED the legacy notes instead — hence the two shapes here, in one place,
  and `zetesis` adds the note's subject on top (`message-text`)."
  [piece]
  (case (:kind piece)
    :block
    (when-some [b (:block piece)]
      (join-text (cons (when (string? (:text b)) (:text b))
                       (when (seq (:cells b)) (mapv str (:cells b))))))

    :source
    (when-some [pr (:provenance piece)]
      (join-text [(when (string? (:uri pr)) (:uri pr))
                  (when (string? (:license pr)) (:license pr))]))

    :message
    (let [payload (:payload piece)]
      (cond
        (string? payload) payload
        (and (map? payload) (string? (:body payload))) (:body payload)))

    nil))

(defmulti render
  "Human/machine-readable rendering of a piece within a cosmos.
  Methexis renders through to its origin (never an anonymous copy);
  arrangements render as vectors of their resolved members.

  For the SERIALIZED kinds (`:block`, `:source`) the render is the VISIBLE text
  and falls back to the payload only when the piece carries no structured text
  at all (a hand-made block) — never the envelope."
  (fn [_cosmos piece] (:kind piece)))

(defmethod render :default
  [_ p]
  (:payload p))

(defmethod render :methexis
  [kosmos {:keys [source off len]}]
  ;; A relation renders the EXTENT IT NAMES, never more and never less — the same
  ;; bytes `kb_cite` quotes for the same participation (F6: the two surfaces used to
  ;; disagree, the citation quoting the extent while the render showed the whole
  ;; source block). A whole-piece participation IS the maximal extent, so there is
  ;; ONE rule here and not two branches of meaning: with coordinates the render is
  ;; the extent (the `:span` view below, whose own `render` slices the source's
  ;; VISIBLE text by UTF-8 bytes), without them it renders the piece it names. The
  ;; `:span` method is registered by `knowledgebase.span`; where that namespace is
  ;; not loaded the view falls back to the `:default` recipe, which is why the
  ;; surfaces that render always require it.
  (if (and (some? off) (some? len))
    (render kosmos {:kind :span :source source :off off :len len})
    (render kosmos (c/hyle-at kosmos source))))

(defmethod render :block
  [kosmos piece]
  (or (visible-text piece) (:payload piece)))

(defmethod render :source
  [kosmos piece]
  (or (visible-text piece) (:payload piece)))

(defmethod render :syntagma
  [kosmos {:keys [sequence]}]
  (mapv #(render kosmos (c/hyle-at kosmos %)) sequence))
