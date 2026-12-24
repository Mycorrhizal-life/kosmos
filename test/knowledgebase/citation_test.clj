(ns knowledgebase.citation-test
  "R6: citation manifests - every participation carries its resolved origin,
   order is the arrangement's opinion, fragments are citable directly."
  (:require [clojure.edn :as edn]
            [cheshire.core :as json]
            [clojure.test :refer [deftest is testing]]
            [knowledgebase.cosmos :as c]
            [knowledgebase.dispatch :as dispatch]
            [knowledgebase.syntagma :as sy]
            [knowledgebase.topos :as topos]
            [knowledgebase.mcp :as mcp]
            [knowledgebase.span :as span]))

(defn- make-caller
  [ref]
  (let [id (atom 700)]
    (fn [name args]
      (let [res (json/parse-string
                 (mcp/handle-line ref
                                  (json/generate-string
                                   {"jsonrpc" "2.0" "id" (swap! id inc)
                                    "method" "tools/call"
                                    "params" {"name" name "arguments" args}}))
                 true)]
        {:is-error (-> res :result :isError)
         :body     (edn/read-string (-> res :result :content first :text))}))))

(defn- fixture
  []
  (atom {:cosmos c/empty-cosmos
         :noema  {}
         :version 0}))

(deftest manifest-preserves-order-and-resolves-origins
  ;; The anthology pattern, contractually: participations keep arrangement
  ;; order, quotes resolve to their originating hyle, provenance rides the
  ;; same response (structuredContent mirrors this natively - audit C3).
  (let [ref   (fixture)
        call  (make-caller ref)
        _a    (call "kb_admit"
                    {"piece" {"kind"    "payload"
                              "payload" "paragrafo originale"
                              "demiourgos" {"name" "ada"}}})
        t-a   (-> _a :body :topos)
        _b    (call "kb_admit"
                    {"piece" {"kind"    "payload"
                              "payload" "frammento citato da bob"
                              "demiourgos" {"name" "bob"}}})
        t-b   (-> _b :body :topos)
        _m    (call "kb_transclude" {"source" t-b})
        t-m   (-> _m :body :methexis-topos)
        _c    (call "kb_compose"
                    {"title"      "Antologia Citata"
                     "demiourgos" "ada"
                     "refs"       [t-a t-m]})
        addr  (sy/syntagma-topos "Antologia Citata" "ada")
        cite  (call "kb_cite" {"topos" addr})
        ents  (:matches (:body cite))]
    (is (false? (:is-error cite)))
    (is (= [t-a t-m] (mapv :ref ents)) "order preserved verbatim")
    (is (= [0 1] (mapv :position ents)) "positions are zero-based indexes")
    (is (= :payload (:kind (nth ents 0))))
    (is (= :methexis (:kind (nth ents 1))))
    (is (= t-b (:origin (nth ents 1)))
        "the quote carries its resolved origin inline")
    (is (= ["ada" "bob"] (mapv :demiourgos ents))
        "provenance names the resolved origin's maker")))

(deftest fragment-citing-yields-single-entry
  ;; any topos is citable: a lone hyle or a bare methexis becomes a one-row
  ;; manifest through the exact same data path.
  (let [ref  (fixture)
        call (make-caller ref)
        _a   (call "kb_admit"
                   {"piece" {"kind"    "payload" "title" "Frammento Solo"
                             "payload" "testo isolato"
                             "demiourgos" {"name" "ada"}}})
        t-a  (-> _a :body :topos)]
    (let [{:keys [body]} (call "kb_cite" {"topos" t-a})
          e (first (:matches body))]
      (is (= 0 (:position e)))
      (is (= t-a (:ref e) (:origin e)))
      (is (= "Frammento Solo" (:title e)))))
  (let [ref   (fixture)
        call  (make-caller ref)
        _t    (call "kb_admit"
                    {"piece" {"kind"    "payload"
                              "payload" "origine della partecipazione"
                              "demiourgos" {"name" "bob"}}})
        t-src (-> _t :body :topos)
        _tr   (call "kb_transclude" {"source" t-src})
        t-m   (-> _tr :body :methexis-topos)
        cited (call "kb_cite" {"topos" t-m})
        e     (first (:matches (:body cited)))]
    (is (= 1 (count (:matches (:body cited)))))
    (is (= t-src (:origin e)) "methexis cites its origin directly")))

(deftest extent-citation-row-carries-source-and-text
  ;; ONE row shape (RULED 2026-10-16, §10.4 point 1): an extent is transcluded
  ;; into an arrangement, and the row is that RELATION — the relation topos, the
  ;; extent it asserts, and the quoted bytes resolved from the source.
  (let [ref  (fixture)
        call (make-caller ref)
        _s   (call "kb_admit"
                   {"piece" {"kind" "payload" "title" "Enfilade"
                             "payload" "The enfilade is a tree over the istream."
                             "demiourgos" {"name" "bob"}}})
        src  (-> _s :body :topos)
        _m   (call "kb_transclude" {"source" (str src "@4.8")})
        mt   (-> _m :body :methexis-topos)
        _c   (call "kb_compose" {"title" "Span Anthology" "demiourgos" "ada"
                                 "refs" [mt]})
        addr (sy/syntagma-topos "Span Anthology" "ada")
        cite (call "kb_cite" {"topos" addr})
        e    (first (:matches (:body cite)))]
    (is (false? (:is-error cite)))
    (is (= mt (:ref e)))
    (is (= :methexis (:kind e)))
    (is (= src (:origin e)) "the row resolves through the relation to the content")
    (is (= {:source src :off 4 :len 8} (:span e)))
    (is (= "enfilade" (:text e)))
    (is (= "Enfilade" (:title e)))
    (is (= "bob" (:demiourgos e)))))

(deftest a-stored-span-piece-still-cites-as-a-span-row
  ;; The LINK path still materializes an extent's ADDRESS into a piece (link ends
  ;; are topoi; addresses-as-refs is the memo's R2, a separate change), so a
  ;; stored span piece must still cite and still resolve THROUGH to its source —
  ;; that is the legacy row shape, kept for stores that hold such pieces.
  (let [ref  (fixture)
        call (make-caller ref)
        _s   (call "kb_admit"
                   {"piece" {"kind" "payload" "title" "Enfilade"
                             "payload" "The enfilade is a tree over the istream."
                             "demiourgos" {"name" "bob"}}})
        src  (-> _s :body :topos)
        st   (span/span-topos src 4 8)
        _    (swap! ref assoc :cosmos
                    (c/admit (:cosmos @ref) st (span/span-piece src 4 8)))
        cite (call "kb_cite" {"topos" st})
        e    (first (:matches (:body cite)))]
    (is (false? (:is-error cite)))
    (is (= :span (:kind e)))
    (is (= src (:origin e)) "resolves through the span to the content")
    (is (= {:source src :off 4 :len 8} (:span e)))
    (is (= "enfilade" (:text e)))))

(deftest a-participation-in-an-extent-cites-the-extent
  (let [ref  (fixture)
        call (make-caller ref)
        _s   (call "kb_admit"
                   {"piece" {"kind" "payload" "title" "Enfilade"
                             "payload" "The enfilade is a tree over the istream."
                             "demiourgos" {"name" "bob"}}})
        src  (-> _s :body :topos)
        _m   (call "kb_transclude" {"source" (str src "@4.8")})
        mt   (-> _m :body :methexis-topos)
        _c   (call "kb_compose" {"title" "Span Methexis" "demiourgos" "ada"
                                 "refs" [mt]})
        addr (sy/syntagma-topos "Span Methexis" "ada")
        cite (call "kb_cite" {"topos" addr})
        e    (first (:matches (:body cite)))]
    (is (= mt (:ref e)))
    (is (= :methexis (:kind e)))
    (is (= src (:origin e)) "a participation in an extent cites the source document")
    (is (= {:source src :off 4 :len 8} (:span e)))
    (is (= "enfilade" (:text e)))
    (is (= "Enfilade" (:title e)))
    (is (= "bob" (:demiourgos e)))))

(deftest bare-relation-cite-is-single-entry
  (let [ref  (fixture)
        call (make-caller ref)
        _s   (call "kb_admit"
                   {"piece" {"kind" "payload"
                             "payload" "The enfilade is a tree over the istream."
                             "demiourgos" {"name" "bob"}}})
        src  (-> _s :body :topos)
        _m   (call "kb_transclude" {"source" (str src "@4.8")})
        mt   (-> _m :body :methexis-topos)
        cite (call "kb_cite" {"topos" mt})
        e    (first (:matches (:body cite)))]
    (is (= 1 (count (:matches (:body cite)))))
    (is (= mt (:ref e)))
    (is (= src (:origin e)))
    (is (= "enfilade" (:text e)))))

(deftest citation-text-is-capped
  (let [ref   (fixture)
        call  (make-caller ref)
        long  (apply str (repeat 600 "a"))
        _s    (call "kb_admit"
                    {"piece" {"kind" "payload" "payload" long
                              "demiourgos" {"name" "bob"}}})
        src   (-> _s :body :topos)
        _m    (call "kb_transclude" {"source" (str src "@0.600")})
        mt    (-> _m :body :methexis-topos)
        cite  (call "kb_cite" {"topos" mt})
        e     (first (:matches (:body cite)))]
    (is (= 512 (count (:text e))))
    (is (true? (:text-truncated e)))))

(deftest citation-errors-stay-honest
  (let [ref  (fixture)
        call (make-caller ref)]
    (let [miss (call "kb_cite" {"topos" "not-a-digest"})]
      (is (true? (:is-error miss)) "unknown topos errors, never invented"))
    (let [noargs (call "kb_cite" {})]
      (is (true? (:is-error noargs))))))

(deftest catalogue-advertises-kb-cite
  (let [ref  (fixture)
        raw  (mcp/handle-line ref
               (json/generate-string
                {"jsonrpc" "2.0" "id" 9 "method" "tools/list"}))]
    (let [tool (some #(when (= "kb_cite" (:name %)) %)
                     (:tools (:result (json/parse-string raw true))))]
      (is (some? tool) "advertised")
      (is (= ["topos"] (:required (:inputSchema tool)))))))

(deftest lineage-tool-is-advertised
  ;; the read that tells an agent a newer edition exists, plus the opt-in
  ;; annotation on the render
  (let [ref   (fixture)
        raw   (mcp/handle-line ref
                (json/generate-string
                 {"jsonrpc" "2.0" "id" 10 "method" "tools/list"}))
        tools (:tools (:result (json/parse-string raw true)))
        line  (some #(when (= "kb_ekdosis_lineage" (:name %)) %) tools)
        rend  (some #(when (= "kb_syntagma_render" (:name %)) %) tools)]
    (is (some? line) "kb_ekdosis_lineage is advertised")
    (is (= ["topos"] (:required (:inputSchema line))))
    (is (= ["topos"] (:required (:inputSchema rend))))
    (is (contains? (:properties (:inputSchema rend)) :include_editions))
    (is (not (some #(= :include_editions %)
                   (:required (:inputSchema rend))))
        "the annotation is opt-in")))


(deftest render-agrees-with-cite-about-an-extent-participation
  ;; F6 (docs/research/cosmos-surface-probes.md): a document holding an EXTENT
  ;; participation rendered the source's WHOLE piece, while `kb_cite` quoted only the
  ;; extent — two read surfaces disagreeing about what the document contains, on the
  ;; same participation. RULED 2026-10-16: a relation renders the EXTENT IT NAMES;
  ;; the whole-piece case is the maximal extent, so it is ONE rule and not two — a
  ;; render row's `:piece` is exactly what its `:ref` names.
  (let [ref  (fixture)
        call (make-caller ref)
        _s   (call "kb_admit"
                   {"piece" {:kind :payload
                             :payload "The enfilade is a tree over the istream."
                             :demiourgos {:name "bob"}}})
        src  (-> _s :body :topos)
        _m   (call "kb_transclude" {"source" (str src "@4.8")})
        mt   (-> _m :body :methexis-topos)
        _c   (call "kb_compose" {"title" "Extent Render" "demiourgos" "ada" "refs" [mt]})
        addr (sy/syntagma-topos "Extent Render" "ada")
        cite (call "kb_cite" {"topos" addr})
        rend (call "kb_syntagma_render" {"topos" addr})
        crow (first (:matches (:body cite)))
        rrow (first (:body rend))]
    (is (false? (:is-error rend)))
    (is (= mt (:ref rrow)) "the render row names the participation the citation names")
    (testing "the citation answers with the EXTENT's bytes…"
      (is (= {:source src :off 4 :len 8} (:span crow)))
      (is (= "enfilade" (:text crow))))
    (testing "…and the render agrees, byte for byte: the row names the extent"
      ;; F9 (the research seat, `query-external-material.md`): the row must carry the
      ;; piece's REAL kind — an address-shaped `:span` view mislabelled a relation —
      ;; and must show the quoted bytes, in the CITATION's own vocabulary
      (is (= {:kind :methexis :source src :off 4 :len 8} (:piece rrow))
          "the row's :piece is the piece the :ref names, its real kind included")
      (is (= {:source src :off 4 :len 8} (:span rrow)) "…with the extent, as kb_cite does")
      (is (= "enfilade" (:text rrow)) "…and the quoted bytes")
      (is (= (c/hyle-at (:cosmos @ref) mt) (:piece rrow))
          "byte-identical to what kb_hyle_get says the topos holds")
      (is (= "enfilade" (dispatch/render (:cosmos @ref) (:piece rrow)))
          "and it renders the extent, never the whole source piece")
      (is (not= (:piece rrow) (c/hyle-at (:cosmos @ref) src))
          "and never the source piece itself"))
    (testing "a WHOLE-piece participation renders the whole piece — the maximal extent"
      (let [_w  (call "kb_transclude" {"source" src})
            wt  (-> _w :body :methexis-topos)
            _c2 (call "kb_compose" {"title" "Whole Render" "demiourgos" "ada"
                                    "refs" [wt]})
            addr2 (sy/syntagma-topos "Whole Render" "ada")
            row (first (:body (call "kb_syntagma_render" {"topos" addr2})))]
        (is (= (c/hyle-at (:cosmos @ref) src) (:piece row))
            "the row is the piece it names, unchanged")
        (is (= "The enfilade is a tree over the istream."
               (dispatch/render (:cosmos @ref) (:piece row))))))))
