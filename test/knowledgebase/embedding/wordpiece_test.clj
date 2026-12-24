(ns knowledgebase.embedding.wordpiece-test
  "The pure BERT WordPiece tokenizer: hermetic, fixture-vocab, no I/O.
  Proves the rules that the measured experiment found load-bearing — the
  CJK `tokenize_chinese_chars` step, greedy longest-match-first WordPiece,
  `[CLS]`/`[SEP]` framing, and the EXPLICIT token-budget policy that must
  never fall back to a tokenizer default (the measured truncation trap)."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [knowledgebase.embedding.wordpiece :as wp]))

(def ^:private fixture
  "[PAD]\n[UNK]\n[CLS]\n[SEP]\n[MASK]\nthe\n##s\nhello\nworld\nun\n##aff\n##able\nlow\n##est\nlowest\ncafe\n你\n好\n世\n界\n世界\n.\n,\n!\na\nb\nc\n##a\n")

(defn- ex [f]
  (try (f) nil (catch clojure.lang.ExceptionInfo e e)))

;; --- vocab loading -----------------------------------------------------------

(deftest vocab-loads-lines-to-zero-based-indices
  (let [v (wp/load-vocab fixture)]
    (is (= 28 (count v)))
    (is (= 0 (v "[PAD]")))
    (is (= 1 (v "[UNK]")))
    (is (= 2 (v "[CLS]")))
    (is (= 3 (v "[SEP]")))
    (is (= 20 (v "世界")))))

(deftest vocab-loading-is-insensitive-to-the-trailing-newline
  (is (= {"a" 0 "b" 1} (wp/load-vocab "a\nb")))
  (is (= {"a" 0 "b" 1} (wp/load-vocab "a\nb\n")))
  (testing "a CRLF file (a Windows-downloaded vocab) still indexes cleanly"
    (is (= {"a" 0 "b" 1} (wp/load-vocab "a\r\nb\r\n")))))

;; --- BasicTokenizer ----------------------------------------------------------

(deftest basic-tokenizer-lowercases-splits-punctuation-and-collapses-whitespace
  (is (= ["hello" "," "world" "!"] (wp/basic-tokens "Hello,World!")))
  (is (= ["a" "b" "c"] (wp/basic-tokens "a  b\tc\n")))
  (testing ":lowercase false keeps case (the model's do_lower_case=false path)"
    (is (= ["Hello" "," "World" "!"] (wp/basic-tokens "Hello,World!" {:lowercase false})))))

(deftest basic-tokenizer-strips-accents-and-drops-control-characters
  (is (= ["cafe"] (wp/basic-tokens "Café")))
  (is (= ["hello"] (wp/basic-tokens (str "hel" (char 0) "lo"))))
  ;; U+00AD SOFT HYPHEN is category Cf; the google-BERT clean_text drops it
  ;; (HuggingFace fast does too), so it can never reach the vocab as a token.
  (is (= ["hello"] (wp/basic-tokens (str "hel" \u00AD "lo")))))

;; --- the CJK step (the experiment's measured divergence) ---------------------

(deftest chinese-characters-are-isolated-so-wordpiece-sees-them-per-character
  ;; The google-BERT `tokenize_chinese_chars` step surrounds every CJK
  ;; codepoint with spaces. Without it, CJK runs collapse to [UNK].
  (let [v (wp/load-vocab fixture)]
    (testing "the step's raw effect on the BasicTokenizer"
      (is (= ["你" "好" "世" "界"] (wp/basic-tokens "你好世界")))
      (is (= ["你好世界"] (wp/basic-tokens "你好世界" {:tokenize-chinese-chars false}))))
    (testing "each character is its own word: 世界 IS in the vocab and is still
              never used, because the step split it apart"
      (is (= ["你" "好" "世" "界"] (wp/tokenize v "你好世界"))))
    (testing "without the step the run is ONE word and collapses to [UNK]"
      (is (= ["[UNK]"] (wp/tokenize v "你好世界" {:tokenize-chinese-chars false}))))
    (testing "the step composes with ordinary words"
      (is (= ["hello" "你" "好"] (wp/tokenize v "hello你好"))))))

;; --- WordPiece ---------------------------------------------------------------

(deftest wordpiece-is-greedy-longest-match-first-with-continuations
  (let [v (wp/load-vocab fixture)]
    (is (= ["un" "##aff" "##able"] (wp/wordpiece-tokens v "unaffable")))
    (is (= ["world" "##s"] (wp/wordpiece-tokens v "worlds")))
    (testing "the LONGEST match wins, not the first"
      (is (= ["lowest"] (wp/wordpiece-tokens v "lowest")))
      (is (= ["lowest" "##est"] (wp/wordpiece-tokens v "lowestest"))))))

(deftest unknown-words-collapse-to-unk
  (let [v (wp/load-vocab fixture)]
    (is (= ["[UNK]"] (wp/wordpiece-tokens v "zzz")))
    (is (= ["[UNK]"] (wp/tokenize v "zzz")))))

(deftest a-word-longer-than-the-per-word-cap-collapses-to-unk
  ;; the reference's max_input_chars_per_word guard (200)
  (let [v (wp/load-vocab fixture)]
    (is (= 200 (count (wp/wordpiece-tokens v (apply str (repeat 200 "a"))))))
    (is (= ["[UNK]"] (wp/wordpiece-tokens v (apply str (repeat 201 "a")))))
    (testing "a shorter but unmatchable continuation still collapses the word"
      (is (= ["[UNK]"] (wp/wordpiece-tokens v "az"))))))

;; --- framing + the EXPLICIT token budget -------------------------------------

(deftest encode-frames-with-cls-and-sep
  (let [v (wp/load-vocab fixture)
        r (wp/encode v "hello world" {:max-tokens 8})]
    (is (= [2 7 8 3] (:ids r)))
    (is (= ["[CLS]" "hello" "world" "[SEP]"] (:tokens r)))
    (is (= [1 1 1 1] (:attention-mask r)))
    (is (false? (:truncated? r)))))

(deftest encode-honours-the-explicit-budget-truncating-from-the-right
  (let [v (wp/load-vocab fixture)
        r (wp/encode v (str/join " " (repeat 8 "the")) {:max-tokens 6})]
    (is (= 6 (count (:ids r))) "the budget is the TOTAL sequence length, specials included")
    (is (= [2 5 5 5 5 3] (:ids r)))
    (is (= "[CLS]" (first (:tokens r))))
    (is (= "[SEP]" (last (:tokens r))))
    (is (true? (:truncated? r)))))

(deftest encode-never-truncates-to-a-tokenizer-default
  ;; THE MEASURED TRAP (§8.3): mxbai's pinned tokenizer.json declares
  ;; max_length=128 and padding Fixed 128. A tokenizer that honours those
  ;; defaults silently discards content — it LOOKS faster and leaner while
  ;; retrieving worse. This tokenizer keeps everything the EXPLICIT policy
  ;; allows, and refuses to guess when no policy is given.
  (let [v (wp/load-vocab fixture)
        r (wp/encode v (str/join " " (repeat 200 "the")) {:max-tokens 512})]
    (is (= 202 (count (:ids r))))
    (is (< 128 (count (:ids r))) "well past mxbai's pinned max_length=128")
    (is (false? (:truncated? r)))
    (is (= 200 (count (filter #(= 5 %) (:ids r)))) "no content was dropped")))

(deftest encode-refuses-without-an-explicit-token-budget
  (let [v (wp/load-vocab fixture)
        e (ex #(wp/encode v "hello" {}))]
    (is (some? e) "an absent budget is a loud error, never a guess")
    (is (= :token-budget-required (:reason (ex-data e)))))
  (let [v (wp/load-vocab fixture)
        e (ex #(wp/encode v "hello" {:max-tokens nil}))]
    (is (= :token-budget-required (:reason (ex-data e))))))

(deftest encode-refuses-a-budget-that-cannot-hold-the-framing
  (let [v (wp/load-vocab fixture)
        e (ex #(wp/encode v "hello" {:max-tokens 1}))]
    (is (= :token-budget-too-small (:reason (ex-data e))))))

(deftest encode-refuses-a-vocab-without-its-specials
  (let [e (ex #(wp/encode (wp/load-vocab "a\nb\n") "a" {:max-tokens 4}))]
    (is (some? e))
    (is (= :vocab-missing-special (:reason (ex-data e))))))

(deftest encoding-is-deterministic-and-pure
  (let [v (wp/load-vocab fixture)
        a (wp/encode v "Hello, unaffable worlds!" {:max-tokens 16})
        b (wp/encode v "Hello, unaffable worlds!" {:max-tokens 16})]
    (is (= a b))
    (is (= (wp/load-vocab fixture) v) "loading never mutates or caches")))
