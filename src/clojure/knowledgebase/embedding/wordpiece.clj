(ns knowledgebase.embedding.wordpiece
  "The pure BERT WordPiece tokenizer — strings in, ids out, ZERO dependencies.

  A faithful port of the google-research/bert reference pipeline
  (`tokenization.py`), which is what the BERT-family encoders in this repo's
  scope were trained with (MiniLM, mxbai, bge, e5, gte, arctic, jina, nomic —
  all `BertTokenizer`, `do_lower_case=true`):

      clean_text -> tokenize_chinese_chars -> whitespace split
        -> lowercase -> strip accents -> split on punctuation
        -> greedy longest-match-first WordPiece with `##` continuations

  ## Why a hand-rolled tokenizer (measured)

  `[MEASURED-EXP]` on 200 real production pieces, in a THROWAWAY project (no
  committed harness; no DJL/HuggingFace dependency is added to make it
  reproducible, by design) — see `docs/GLOSSARY.md`: the ~90-line port produced
  token streams IDENTICAL to HuggingFace *fast* on **200/200** pieces and to
  DJL's pure-Java tokenizer on **199/200**, the sole divergence being the CJK
  piece (DJL lacks the `tokenize_chinese_chars` step this port implements), at
  +~3.7 ms/piece — for ZERO tokenizer dependency, so the bundled backend stays
  at one native artifact (ONNX Runtime). This SUPERSEDES the earlier
  prototype's 80/80-vs-DJL and 194/200-vs-HF-fast figures: that prototype
  omitted `tokenize_chinese_chars`, which is exactly why CJK collapsed to
  `[UNK]` there. docs/research/embedding-backends.md §7.1/§8.1.

  ## Known divergences from HuggingFace fast (documented, not hidden)

  * **CJK**: HF's `BertNormalizer` also runs a Chinese-character step; this
    port implements it (`tokenize-chinese-chars`), so CJK no longer collapses
    to `[UNK]` as it did in the experiment's prototype (which omitted it).
  * **Emoji / astral symbols**: HF handles them byte-level; this port treats
    them as ordinary codepoints, so a multi-byte emoji outside the vocab
    becomes one `[UNK]`.
  * **Control/format categories**: `clean_text` drops `Cc` and `Cf` (so
    U+00AD SOFT HYPHEN is removed, exactly like HF). `Co` (private use) and
    `Cn` (unassigned) are KEPT, where HF removes them — the residual gap.
  * No `added_tokens` / `never_split` handling beyond the five specials.

  ## Purity

  No I/O, no globals, no caches: a `vocab` is a plain map the CALLER loads
  (`load-vocab` takes the file's text). The token budget is never defaulted —
  `encode` requires an explicit policy, because a tokenizer honouring a
  model's pinned `tokenizer.json` can silently truncate (mxbai pins
  `max_length=128`; see docs/research/embedding-backends.md §8.3)."
  (:require [clojure.string :as str])
  (:import [java.text Normalizer Normalizer$Form]
           [java.util Locale]))

;; --- vocab -------------------------------------------------------------------

(defn load-vocab
  "Parses a BERT `vocab.txt` (its TEXT, not a path) into `{token index}`.
  One token per line, zero-based; a trailing newline adds no phantom entry and
  CRLF line endings are tolerated."
  [^String text]
  (let [lines (str/split (str text) #"\n" -1)
        lines (if (and (seq lines) (empty? (peek lines))) (pop lines) lines)]
    (into {} (map-indexed (fn [i line] [(str/trim line) (long i)]) lines))))

;; --- unicode predicates (the reference's `_is_*` helpers) --------------------

(defn- punctuation? [^long cp]
  (or (<= 33 cp 47) (<= 58 cp 64) (<= 91 cp 96) (<= 123 cp 126)
      (contains? #{Character/CONNECTOR_PUNCTUATION
                   Character/DASH_PUNCTUATION
                   Character/START_PUNCTUATION
                   Character/END_PUNCTUATION
                   Character/INITIAL_QUOTE_PUNCTUATION
                   Character/FINAL_QUOTE_PUNCTUATION
                   Character/OTHER_PUNCTUATION}
                 (Character/getType cp))))

(defn- whitespace? [^long cp]
  (or (= cp 32) (= cp 9) (= cp 10) (= cp 13)
      (= Character/SPACE_SEPARATOR (Character/getType cp))))

(defn- control? [^long cp]
  (and (not (contains? #{9 10 13} cp))
       (contains? #{Character/CONTROL Character/FORMAT} (Character/getType cp))))

(defn- chinese-char? [^long cp]
  (or (<= 0x4E00 cp 0x9FFF) (<= 0x3400 cp 0x4DBF)
      (<= 0x20000 cp 0x2A6DF) (<= 0x2A700 cp 0x2B73F)
      (<= 0x2B740 cp 0x2B81F) (<= 0x2B820 cp 0x2CEAF)
      (<= 0xF900 cp 0xFAFF) (<= 0x2F800 cp 0x2FA1F)))

(defn- codepoints
  "The string as a vector of one-codepoint strings (surrogate pairs intact)."
  [^String s]
  (let [n (.length s)]
    (loop [i 0, out []]
      (if (>= i n)
        out
        (let [cp (Character/codePointAt s i)]
          (recur (+ i (Character/charCount cp))
                 (conj out (String. (Character/toChars cp)))))))))

(defn- clean-text
  "Reference `_clean_text`: drop NUL/REPLACEMENT/control, fold whitespace to ' '."
  [^String text]
  (let [n (.length text)
        sb (StringBuilder.)]
    (loop [i 0]
      (when (< i n)
        (let [cp (Character/codePointAt text i)]
          (when-not (or (zero? cp) (= 0xFFFD cp) (control? cp))
            (.appendCodePoint sb (if (whitespace? cp) (int \space) cp)))
          (recur (+ i (Character/charCount cp))))))
    (.toString sb)))

(defn- pad-chinese
  "Reference `_tokenize_chinese_chars`: surround each CJK codepoint with spaces
  so WordPiece sees one character at a time instead of an unsegmentable run."
  [^String s]
  (let [n (.length s)
        sb (StringBuilder.)]
    (loop [i 0]
      (when (< i n)
        (let [cp (Character/codePointAt s i)]
          (when (chinese-char? cp) (.append sb \space))
          (.appendCodePoint sb cp)
          (when (chinese-char? cp) (.append sb \space))
          (recur (+ i (Character/charCount cp))))))
    (.toString sb)))

(defn- strip-accents
  "Reference `_run_strip_accents`: NFD, drop non-spacing marks."
  [^String s]
  (let [nfd (Normalizer/normalize s Normalizer$Form/NFD)
        sb  (StringBuilder.)]
    (dotimes [i (.length nfd)]
      (let [ch (.charAt nfd i)]
        (when-not (= Character/NON_SPACING_MARK (Character/getType ch))
          (.append sb ch))))
    (.toString sb)))

(defn- split-on-punctuation
  "Reference `_run_split_on_punc`: every punctuation codepoint is its own
  token; everything else groups into runs."
  [^String token]
  (let [n (.length token)]
    (loop [i 0, cur (StringBuilder.), out []]
      (if (>= i n)
        (if (pos? (.length cur)) (conj out (.toString cur)) out)
        (let [cp (Character/codePointAt token i)
              w  (Character/charCount cp)
              s  (String. (Character/toChars cp))]
          (if (punctuation? cp)
            (recur (+ i w) (StringBuilder.)
                   (if (pos? (.length cur))
                     (conj out (.toString cur) s)
                     (conj out s)))
            (do (.appendCodePoint cur cp)
                (recur (+ i w) cur out))))))))

;; --- BasicTokenizer ----------------------------------------------------------

(defn basic-tokens
  "The BasicTokenizer: clean, optionally CJK-pad, lowercase, strip accents,
  split on punctuation, collapse whitespace.

  Options: `:lowercase` (default true), `:strip-accents` (default = the
  lowercase flag, as in the reference), `:tokenize-chinese-chars` (default true)."
  ([text] (basic-tokens text {}))
  ([text {:keys [lowercase tokenize-chinese-chars] :as opts
          :or   {lowercase true tokenize-chinese-chars true}}]
   (let [text (clean-text (str text))
         text (if tokenize-chinese-chars (pad-chinese text) text)
         words (remove str/blank? (str/split text #"\s+"))
         strip? (if (contains? opts :strip-accents) (:strip-accents opts) lowercase)]
     (->> words
          (mapcat (fn [^String w]
                    (let [w (if lowercase (.toLowerCase w Locale/ROOT) w)
                          w (if strip? (strip-accents w) w)]
                      (split-on-punctuation w))))
          vec))))

;; --- WordPiece ---------------------------------------------------------------

(defn wordpiece-tokens
  "Greedy longest-match-first WordPiece for ONE whitespace-delimited word.
  Continuation pieces carry the `##` prefix; an unmatchable word (or one longer
  than `:max-input-chars-per-word`, default 200) is the single `:unk` token."
  ([vocab word] (wordpiece-tokens vocab word {}))
  ([vocab word {:keys [unk max-input-chars-per-word]
                :or   {unk "[UNK]" max-input-chars-per-word 200}}]
   (let [chars (codepoints (str word))
         n     (count chars)]
     (if (> n max-input-chars-per-word)
       [unk]
       (loop [start 0, out []]
         (if (>= start n)
           out
           (let [hit (loop [end n]
                       (when (> end start)
                         (let [sub (str (when (pos? start) "##")
                                        (str/join (subvec chars start end)))]
                           (if (contains? vocab sub)
                             [end sub]
                             (recur (dec end))))))]
             (if hit
               (recur (first hit) (conj out (second hit)))
               [unk]))))))))

(defn tokenize
  "The FullTokenizer: BasicTokenizer then WordPiece, as subword STRINGS.
  Options are `basic-tokens`' plus `wordpiece-tokens`' (`:unk`,
  `:max-input-chars-per-word`). No truncation happens here — see `encode`."
  ([vocab text] (tokenize vocab text {}))
  ([vocab text opts]
   (vec (mapcat #(wordpiece-tokens vocab % opts) (basic-tokens text opts)))))

;; --- encoding under an EXPLICIT policy ---------------------------------------

(defn encode
  "Encodes `text` into a model input under an EXPLICIT policy. Returns

      {:ids [..] :tokens [\"[CLS]\" .. \"[SEP]\"] :attention-mask [..]
       :truncated? bool}

  `:max-tokens` is REQUIRED and is the TOTAL sequence length INCLUDING the
  `[CLS]`/`[SEP]` framing (the convention a pinned `tokenizer.json`'s
  `max_length` uses). Content past the budget is dropped from the RIGHT, the
  framing is always kept, and `:truncated?` says so. There is deliberately NO
  default: an absent or non-positive budget throws `:token-budget-required`,
  and a budget too small to hold the framing throws `:token-budget-too-small`.
  A vocab without the specials throws `:vocab-missing-special`."
  [vocab text policy]
  (let [{:keys [max-tokens cls sep unk]
         :or   {cls "[CLS]" sep "[SEP]" unk "[UNK]"}} policy]
    (when-not (and (integer? max-tokens) (pos? (long max-tokens)))
      (throw (ex-info "encode needs an EXPLICIT token budget (:max-tokens); a tokenizer default can silently truncate"
                      {:reason :token-budget-required :policy policy})))
    (when (< (long max-tokens) 2)
      (throw (ex-info "token budget cannot hold the [CLS]/[SEP] framing"
                      {:reason :token-budget-too-small :max-tokens max-tokens})))
    (doseq [t [unk cls sep]]
      (when-not (contains? vocab t)
        (throw (ex-info "vocab is missing a required special token"
                        {:reason :vocab-missing-special :token t :vocab-size (count vocab)}))))
    (let [toks      (tokenize vocab text policy)
          room      (- (long max-tokens) 2)
          kept      (vec (take room toks))
          truncated? (> (count toks) room)
          framed    (conj (into [cls] kept) sep)]
      {:ids            (mapv vocab framed)
       :tokens         framed
       :attention-mask (vec (repeat (count framed) 1))
       :truncated?     truncated?})))
