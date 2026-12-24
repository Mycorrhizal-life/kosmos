(ns knowledgebase.span
  "Span: byte-precise sub-payload addressing (G2). A span is a content-
  addressed view into an existing piece, not an annotation on a syndesmos —
  the same uniform model as every other addressable thing in the cosmos.

  Address grammar: <topos>@<off>.<len>, where the offsets are UTF-8 BYTE offsets
  into the source's VISIBLE text — the text a reader would read, which is what
  `dispatch/render` returns for the source and what `dispatch/visible-text`
  DEFINES for the kinds whose payload is a serialization (`:block`, `:source`).
  For a piece whose render is not the payload (an ingested block carries the
  envelope `block|<kind>|text=…`), the span addresses the RENDERED text, never the
  envelope: one citation manifest used to quote the same passage two ways because
  this path rendered the envelope while search rendered the text (docs/DOGFOOD.md
  F15; the definition now lives in one place, `dispatch/visible-text`).

  Identity recipe: sha256 of \"span|<source>|<off>|<len>\". The `<text>` member was
  DROPPED (RULED 2026-10-16, `document-content-relations.md` §10.5 Q1): a source is an
  immutable content-addressed piece, so the extent already determines the bytes — text
  in the address was a second source of truth, and it is what made a REMOTE extent
  unnameable without fetching its payload. An extent is an ADDRESS, not a piece: it
  stays validatable against the source's rendered text at MINT time
  (`span-topos-of`/`valid-bounds?`), and the relation that quotes it commits to the
  extent. One piece KIND still materializes an address, and only one: the LINK path
  (`demiourgia/resolve-ref`, whose `create-spans?` defaults true) mints a `:span`
  piece when a link end is spelled `<topos>@off.len`, which is what keeps the `:spans`
  cosmos index live; a transclusion mints a relation (`:methexis`) instead."
  (:require [knowledgebase.cosmos :as c]
            [knowledgebase.dispatch :as d]
            [knowledgebase.ref :as ref]
            [knowledgebase.topos :as topos])
  (:import (java.nio.charset StandardCharsets)))

(defn parse-span-address
  "Parses `<ref>@<off>.<len>` into {:source <canonical ref> :off :len}, or
  ::invalid. The ref may be local (64-hex) or global (`kosmos:<key-id>:<topos>`);
  length must be positive.

  A source carrying a NON-DEFAULT pinned edition slot (`T:E`, E≠T) or a selector
  (`T:+` / `T:*`) is refused: a span's offsets are measured against ONE edition's
  rendered bytes, and that edition is already the topos itself — anything else
  would silently mis-measure. A default slot (`T:T`) carries no information and
  reads as the bare topos."
  [s]
  (let [p (ref/parse-span s)]
    (if (= ::ref/invalid p)
      ::invalid
      (let [r (:ref p)]
        (if (and (some? (:edition r)) (not= (:edition r) (:topos r)))
          ::invalid
          {:source (ref/canonical r)
           :off    (:off p)
           :len    (:len p)})))))

;; --- Byte-precise source text ------------------------------------------------

(defn- utf8-bytes ^bytes [^String s]
  (.getBytes s StandardCharsets/UTF_8))

(defn- char-boundary?
  "True when byte index `i` starts a UTF-8 character (or is the end)."
  [^bytes b ^long i]
  (or (zero? i)
      (>= i (alength b))
      (not= 0x80 (bit-and (aget b i) 0xC0))))

(defn- source-text
  "The VISIBLE textual content of the source piece — `dispatch/render`, whose
  serialized kinds render the text a reader sees (`dispatch/visible-text`) — or
  nil when the piece is missing or its render is not a string."
  [kosmos source]
  (let [piece (c/hyle-at kosmos source)
        text  (when piece (d/render kosmos piece))]
    (when (string? text) text)))

(defn- bounds-ok? [^bytes b ^long off ^long len]
  (and (>= off 0)
       (pos? len)
       (<= (+ off len) (alength b))
       (char-boundary? b off)
       (char-boundary? b (+ off len))))

(defn valid-bounds?
  "True when [off, off+len) is a valid UTF-8 byte span of the source's VISIBLE
  text (what a reader reads — for a serialized kind, the rendered text and not
  its payload envelope). Missing sources and non-textual sources are false."
  [kosmos source off len]
  (boolean
   (when-some [text (source-text kosmos source)]
     (bounds-ok? (utf8-bytes text) off len))))

(defn span-text
  "The exact UTF-8 text of the span. Throws when the source is missing,
  non-textual, or the bounds are out of range / split a character."
  [kosmos source off len]
  (if (ref/global? source)
    (throw (ex-info "unresolved global ref"
                    {:cause :unresolved-global-ref :ref source}))
    (let [text (or (source-text kosmos source)
                   (throw (ex-info "span source has no textual render"
                                   {:source source})))
          b    (utf8-bytes text)]
      (if (bounds-ok? b off len)
        (String. b (int off) (int len) StandardCharsets/UTF_8)
        (throw (ex-info "span bounds are out of range or split a UTF-8 character"
                        {:source source :off off :len len
                         :byte-length (alength b)}))))))

;; --- Identity and construction ----------------------------------------------

(defn span-topos
  "Content-addressed identity of an EXTENT: `span|<source>|<off>|<len>`.

  There is no `<text>` member (RULED 2026-10-16, `document-content-relations.md`
  §10.5 Q1). A source is an immutable content-addressed piece, so the extent
  already determines the bytes; text in the address was redundant information —
  a second source of truth waiting to disagree — and it is exactly what made a
  REMOTE extent unnameable without fetching its payload, contradicting
  `koine-syndesmoi.md`'s \"never require a payload fetch to author a link\".
  Fidelity is not lost where it was claimed: the quoted bytes belong to the
  RELATION (the holder side — local, attributed, and validated at mint)."
  [source off len]
  (topos/of (str "span|" source "|" off "|" len)))

(defn span-topos-of
  "Convenience: VALIDATE the extent against the source's rendered text, then
  derive the extent's address. The text is no longer an identity input — it is
  the check, which is why this still throws on a missing or out-of-range extent."
  [kosmos source off len]
  (span-text kosmos source off len)
  (span-topos source off len))

(defn span-piece
  "The hyle map for a span. No cached text: the snippet is derived at render
  time, keeping identity stable."
  [source off len]
  {:kind :span :source source :off off :len len})

(defn render-span
  "Renders a span piece as its source snippet."
  [kosmos {:keys [source off len]}]
  (span-text kosmos source off len))

;; --- Open dispatch registration ----------------------------------------------

(defmethod d/topos-of :span
  [kosmos {:keys [source off len]}]
  (span-topos-of kosmos source off len))

(defmethod d/render :span
  [kosmos piece]
  (render-span kosmos piece))
