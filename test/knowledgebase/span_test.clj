(ns knowledgebase.span-test
  "Span addressing: byte-precise sub-payload identity and rendering."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [knowledgebase.anagnosis :as an]
            [knowledgebase.topos :as topos]
            [knowledgebase.cosmos :as c]
            [knowledgebase.dispatch :as dispatch]
            [knowledgebase.ref :as ref]
            [knowledgebase.span :as span]
            [knowledgebase.zetesis :as zetesis]))

(def ^:private src (topos/of "source"))

(def ^:private remote-topos
  "A well-formed topos of a source this caller does not hold — a remote piece."
  (topos/of "a-remote-source-nobody-here-holds"))

(deftest parses-span-address
  (is (= {:source src :off 12 :len 45}
         (span/parse-span-address (str src "@12.45"))))
  (testing "malformed addresses are invalid"
    (is (= ::span/invalid (span/parse-span-address "not-an-address")))
    (is (= ::span/invalid (span/parse-span-address (str src "@12"))))
    (is (= ::span/invalid (span/parse-span-address (str src "@12.0"))))
    (is (= ::span/invalid (span/parse-span-address (str src "@-1.5"))))
    (is (= ::span/invalid (span/parse-span-address (str src "@1.2.3"))))))

(deftest pinned-edition-span-source-is-refused
  ;; a span's offsets are measured against ONE edition's rendered bytes, and
  ;; that edition is already the topos itself — a pinned slot would silently
  ;; mis-measure, and a selector would have no single set of bytes to measure
  (let [ed (topos/of "source-edition")]
    (is (= ::span/invalid (span/parse-span-address (str src ":" ed "@0.5"))))
    (is (= ::span/invalid (span/parse-span-address (str src ":+@0.5"))))
    (is (= ::span/invalid (span/parse-span-address (str src ":*@0.5"))))
    ;; the DEFAULT slot carries no information: it reads as the bare topos
    (is (= {:source src :off 0 :len 5}
           (span/parse-span-address (str src ":" src "@0.5"))))
    (is (= {:source src :off 0 :len 5} (span/parse-span-address (str src "@0.5"))))))

(def ^:private text-topos (topos/of "text-piece"))

(def ^:private text-kosmos
  (c/admit c/empty-cosmos text-topos
           {:kind :payload
            :payload "Hello, world!"
            :demiourgos {:name "ada"}}))

(deftest validates-byte-bounds
  (testing "valid spans"
    (is (span/valid-bounds? text-kosmos text-topos 0 5))
    (is (span/valid-bounds? text-kosmos text-topos 7 6)))
  (testing "invalid spans"
    (is (not (span/valid-bounds? text-kosmos text-topos 0 14)))
    (is (not (span/valid-bounds? text-kosmos text-topos 5 0)))
    (is (not (span/valid-bounds? text-kosmos text-topos 20 1)))
    (is (not (span/valid-bounds? text-kosmos (topos/of "missing") 0 1)))))

(deftest validates-utf8-character-boundaries
  (let [t (topos/of "utf8-piece")
        k (c/admit c/empty-cosmos t
                   {:kind :payload :payload "héllo" :demiourgos {:name "ada"}})]
    (is (span/valid-bounds? k t 0 6))
    (is (span/valid-bounds? k t 1 2))
    (is (not (span/valid-bounds? k t 2 1)))))

(deftest extracts-byte-precise-text
  (is (= "Hello" (span/span-text text-kosmos text-topos 0 5)))
  (is (= "world!" (span/span-text text-kosmos text-topos 7 6)))
  (is (thrown? clojure.lang.ExceptionInfo
               (span/span-text text-kosmos text-topos 0 99))))

(def ^:private global-ref
  (str "kosmos:" (apply str (repeat 64 "a")) ":" (apply str (repeat 64 "b"))))

(deftest parses-global-span-addresses
  (is (= {:source global-ref :off 0 :len 5}
         (span/parse-span-address (str global-ref "@0.5")))))

(deftest global-span-sources-fail-loudly
  ;; F1: no resolver yet — bounds are unknowable locally and text must throw
  (is (not (span/valid-bounds? text-kosmos global-ref 0 5)))
  (is (thrown? clojure.lang.ExceptionInfo
               (span/span-text text-kosmos global-ref 0 5))))

(deftest span-identity-is-deterministic
  (let [a (span/span-topos-of text-kosmos text-topos 0 5)
        b (span/span-topos-of text-kosmos text-topos 0 5)]
    (is (= a b))
    (is (topos/valid? a)))
  (testing "the cosmos convenience matches the pure recipe"
    (is (= (span/span-topos text-topos 0 5)
           (span/span-topos-of text-kosmos text-topos 0 5))))
  (testing "different spans have different identities"
    (is (not= (span/span-topos-of text-kosmos text-topos 0 5)
              (span/span-topos-of text-kosmos text-topos 7 6)))))

(deftest the-address-is-an-extent-not-a-bytes-copy
  ;; The recipe is `span|<source>|<off>|<len>` — the `<text>` member is GONE, and
  ;; the reason is that a source is an immutable content-addressed piece: the
  ;; extent determines the bytes, so text in the address is a SECOND source of
  ;; truth waiting to disagree, and it is what made a REMOTE extent unnameable
  ;; without fetching its payload.
  (testing "the recipe is exactly the extent"
    (is (= (topos/of (str "span|" text-topos "|7|6"))
           (span/span-topos text-topos 7 6))))
  (testing "a remote source's extent is nameable with no payload and no holder"
    ;; no cosmos is passed, and the source is not in one — the whole point
    (is (= (topos/of (str "span|" remote-topos "|0|10"))
           (span/span-topos remote-topos 0 10))))
  (testing "identity still means BYTES: the immutable source supplies them"
    (is (= "Hello" (span/span-text text-kosmos text-topos 0 5)))
    (is (= (span/span-topos text-topos 0 5)
           (span/span-topos-of text-kosmos text-topos 0 5)))))

(deftest span-piece-construction
  (is (= {:kind :span :source text-topos :off 7 :len 6}
         (span/span-piece text-topos 7 6))))

(deftest render-span-returns-the-snippet
  (let [piece (span/span-piece text-topos 7 6)]
    (is (= "world!" (span/render-span text-kosmos piece)))
    (is (= "world!" (dispatch/render text-kosmos piece)))
    (is (= (span/span-topos-of text-kosmos text-topos 7 6)
           (dispatch/topos-of text-kosmos piece)))))

;; --- F-B: the offset space is the text a READER SEES ---------------------------
;;
;; An ingested block's PAYLOAD is a serialization (`block|<kind>|text=…|level=2`)
;; while the visible text is the block's own `:text`/`:cells`. The span path read
;; `dispatch/render :default` = the payload, so a caller's visible-text offsets
;; sliced the envelope: one citation manifest quoted the same passage two
;; different ways (docs/DOGFOOD.md F15). `zetesis/piece-text` was already fixed
;; for the same envelope in F4 — two definitions is one too many, so the visible
;; text now has ONE definition, and the span path renders through it.

(defn- ingested
  "A cosmos holding the blocks of one ingested markdown document, built through
  the real ingest path (never a hand-written payload)."
  [text]
  (:kosmos (an/ingest c/empty-cosmos {:text text :format :markdown
                                      :title "Doc" :demiourgos "ada"})))

(defn- block-with
  "The first `:block` piece whose visible text contains `needle`."
  [kosmos needle]
  (->> (:hyle kosmos)
       vals
       (filter #(= :block (:kind %)))
       (filter #(str/includes? (str (get-in % [:block :text])) needle))
       first))

(deftest the-visible-text-is-one-definition
  (let [k (ingested "# Heading b7\n\nSome prose b7 here.\n")
        p (block-with k "Heading b7")]
    (is (some? p) "the heading block is in the cosmos")
    (is (str/starts-with? (:payload p) "block|")
        "its PAYLOAD is the serialization")
    (testing "and its render is the text a reader sees, not the envelope"
      (is (= "Heading b7" (dispatch/render k p)))
      (is (= (zetesis/piece-text p) (dispatch/render k p))
          "the searchable text and the render agree — ONE definition"))
    (testing "the source record renders its provenance text too"
      (let [s (->> (:hyle k) vals (filter #(= :source (:kind %))) first)]
        (is (some? s))
        (is (= (zetesis/piece-text s) (dispatch/render k s)))
        (is (not (str/starts-with? (str (dispatch/render k s)) "source|")))))))

(deftest a-span-slices-the-text-a-reader-sees
  (let [k (ingested "# Heading b7\n\nSome prose b7 here.\n")
        p (block-with k "Heading b7")
        t (->> (:hyle k) (keep (fn [[t x]] (when (identical? x p) t))) first)
        visible (get-in p [:block :text])]
    (is (= "Heading b7" (span/span-text k t 0 10)))
    (is (= (subs visible 0 10) (span/span-text k t 0 10))
        "the bytes a caller who can SEE the text computes")
    (testing "the envelope is nowhere in the cited bytes"
      (is (not (str/starts-with? (span/span-text k t 0 10) "block|"))))
    (testing "and the span's identity commits to those bytes"
      (is (= (span/span-topos (ref/canonical (ref/parse t)) 0 10)
             (span/span-topos-of k t 0 10))))))

(deftest kinds-whose-render-is-their-payload-are-untouched
  ;; "exactly as today" means byte-for-byte: for a kind the ingest layer does NOT
  ;; serialize, the render IS the payload, so the offset space is unchanged.
  (let [p {:kind :payload :payload "prose with an accent: caffè — and more"}
        t (topos/of "fb-prose")
        k (c/admit c/empty-cosmos t p)
        url {:kind :url :payload "https://example.org/a?b=1" :url "https://example.org/a?b=1"}
        u (topos/of "fb-url")
        k (c/admit k u url)]
    (testing "a prose payload"
      (is (= "prose with an accent: caffè — and more" (dispatch/render k p)))
      (is (= "prose with" (span/span-text k t 0 10)))
      (let [n (alength (.getBytes ^String (:payload p) "UTF-8"))]
        (is (= (:payload p) (span/span-text k t 0 n))
            "a span over the whole BYTE length round-trips the payload exactly")
        (is (not= (count (:payload p)) n)
            "and the offsets are BYTES, not characters (the è and the — are multi-byte)")
        (is (= "more" (span/span-text k t (- n 4) 4))
            "so the last four BYTES are addressable even though they are the last four characters only by luck")))
    (testing "a :url piece"
      (is (= "https://example.org/a?b=1" (dispatch/render k url)))
      (is (= "https://ex" (span/span-text k u 0 10))))))

(deftest a-table-row-renders-as-its-cells
  ;; the other serialized block kind: the visible text is the row's cells joined
  ;; with one space (the rule `zetesis/piece-text` already uses), and a span over
  ;; it addresses THOSE bytes.
  (let [row {:kind :table-row :cells ["alpha" "beta" "gamma"]}
        p   (an/block-piece row {:name "ada"})
        t   (topos/of "fb-row")
        k   (c/admit c/empty-cosmos t p)]
    (is (= "alpha beta gamma" (dispatch/render k p)))
    (is (= "alpha beta" (span/span-text k t 0 10)))))
