(ns knowledgebase.anagnosis.formats.markdown
  "Markdown adapter: a small, line-based block parser with NO dependencies.

  Supported (deliberately): ATX headings (`#`..`######`), paragraphs (soft
  wraps collapsed to a space), unordered/ordered list items, fenced code
  blocks (``` or ~~~, an info string becomes `:lang`), and blockquotes.

  NOT supported — kept as literal text, honestly:
  - inline formatting (bold/italic/links/code spans) is NOT interpreted;
  - setext headings (`Title` over `===`/`---`) — the underline is dropped;
  - tables (GFM) become paragraphs;
  - nested lists are flattened to a single level;
  - a list item's continuation AFTER A BLANK LINE (a second paragraph of the
    same item) becomes its own paragraph — the item ends at the blank;
  - HTML blocks are not parsed (they land as paragraph text);
  - reference definitions/footnotes are ordinary paragraph text.

  A list item's continuation LINES belong to the item: consecutive non-blank
  lines that do not start another construct (heading, fence, rule, quote, list
  marker) are joined into the ONE `:list-item` block with a single space, the
  same collapsing paragraphs get. Both an indented continuation and a column-0
  one (CommonMark's *lazy* continuation) are accepted. Before this rule a
  wrapped item was emitted as an item PLUS a paragraph, so a multi-term AND
  query spanning the wrap matched nothing — the single most damaging defect the
  dogfood loop found (docs/DOGFOOD.md F3, fixed): the item's content address
  must cover the item's whole text.

  Paragraph soft wraps are joined with a single space, so two files that differ
  only in line wrapping yield the SAME block text (and therefore the same
  content address) — semantic, not byte, identity. An unterminated fence closes
  at end of input. `:title` is the first level-1 heading, when it has one."
  (:require [clojure.string :as str]
            [knowledgebase.anagnosis.spi :as spi]))

(def ^:private heading-re #"^(#{1,6})\s+(.*?)\s*$")
(def ^:private fence-re   #"^\s*(`{3,}|~{3,})\s*(\S*)\s*$")
(def ^:private hr-re      #"^\s*(?:-{3,}|\*{3,}|_{3,})\s*$")
(def ^:private list-re    #"^(\s*)([-*+]|\d+[.)])\s+(.*)$")
(def ^:private quote-re   #"^\s*>\s?(.*)$")

(defn- strip-heading-closers
  "CommonMark allows a closing run of #'s on an ATX heading."
  [t]
  (str/trim (str/replace t #"\s+#+\s*$" "")))

(defn- fence-close? [^String line ^String fence]
  (let [t (str/trim line)]
    (and (>= (count t) (count fence))
         (every? #(= % (first fence)) (seq t)))))

(defn- paragraph
  "A paragraph block from its raw lines, or nil when blank."
  [lines]
  (let [t (str/join " " (remove str/blank? (map str/trim lines)))]
    (when-not (str/blank? t)
      {:kind :paragraph :text t})))

(defn- flush-paragraph [blocks lines]
  (if-some [b (paragraph lines)] (conj blocks b) blocks))

(defn- parse-blocks [s]
  (let [ls (vec (str/split (str/replace s "\r\n" "\n") #"\n" -1))
        n  (count ls)]
    (loop [i 0, blocks [], para []]
      (cond
        (>= i n)
        (flush-paragraph blocks para)

        (str/blank? (nth ls i))
        (recur (inc i) (flush-paragraph blocks para) [])

        :else
        (let [line (nth ls i)]
          (cond
            (re-find fence-re line)
            (let [[_ fence lang] (re-find fence-re line)
                  end (loop [j (inc i)]
                        (cond (>= j n)                    n
                              (fence-close? (nth ls j) fence) j
                              :else                        (recur (inc j))))
                  body (str/join "\n" (subvec ls (inc i) end))
                  b    (cond-> {:kind :code :text body}
                         (not (str/blank? lang)) (assoc :lang lang))]
              (recur (inc end) (conj (flush-paragraph blocks para) b) []))

            (re-find heading-re line)
            (let [[_ hashes t] (re-find heading-re line)
                  b {:kind :heading :level (count hashes) :text (strip-heading-closers t)}]
              (recur (inc i) (conj (flush-paragraph blocks para) b) []))

            (re-find hr-re line)
            (recur (inc i) (flush-paragraph blocks para) [])

            (re-find quote-re line)
            (let [[j qs] (loop [j i, acc []]
                           (if (and (< j n) (re-find quote-re (nth ls j)))
                             (recur (inc j) (conj acc (second (re-find quote-re (nth ls j)))))
                             [j acc]))
                  t      (str/join " " (remove str/blank? (map str/trim qs)))
                  blocks (flush-paragraph blocks para)
                  blocks (if (str/blank? t) blocks (conj blocks {:kind :quote :text t}))]
              (recur j blocks []))

            (re-find list-re line)
            (let [[_ _ marker t] (re-find list-re line)
                  ;; F3 (docs/DOGFOOD.md): the item's continuation lines are
                  ;; PART of the item. Stop at anything that starts its own
                  ;; block (a blank line ends the item; so does another
                  ;; heading/fence/rule/quote/list marker) and join the rest
                  ;; the way paragraphs join soft wraps, so the block's text —
                  ;; and therefore its content address — covers the whole item.
                  [j lines] (loop [j (inc i), acc [(str/trim t)]]
                              (if (>= j n)
                                [j acc]
                                (let [l (nth ls j)]
                                  (if (or (str/blank? l)
                                          (re-find fence-re l)
                                          (re-find heading-re l)
                                          (re-find hr-re l)
                                          (re-find quote-re l)
                                          (re-find list-re l))
                                    [j acc]
                                    (recur (inc j) (conj acc (str/trim l)))))))
                  b {:kind :list-item
                     :text (str/join " " (remove str/blank? lines))
                     :ordered? (Character/isDigit ^char (first marker))}]
              (recur j (conj (flush-paragraph blocks para) b) []))

            :else
            (recur (inc i) blocks (conj para line))))))))

(defn- doc-title [blocks]
  (some (fn [b] (when (and (= :heading (:kind b)) (= 1 (:level b))) (:text b)))
        blocks))

(defn parse-markdown
  "Text -> normalized document map."
  [text]
  (let [blocks (parse-blocks (str text))]
    {:title (doc-title blocks) :blocks blocks}))

(defrecord MarkdownFormat []
  spi/DocumentFormat
  (extensions [_] #{"md" "markdown"})
  ;; no magic bytes: chosen by extension hint or explicit :format
  (sniff-bytes [_ _bytes] nil)
  (parse-bytes [_ bytes opts] (parse-markdown (spi/decode-utf8 bytes)))
  (parse-text [_ text _opts] (parse-markdown text)))

(spi/register-format! :markdown (->MarkdownFormat))
