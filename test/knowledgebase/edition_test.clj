(ns knowledgebase.edition-test
  "S3: adoption over the real MCP surface. Adopting is the recorded act of
   re-pinning one position of a document from the ref it holds to a newer
   edition of it: the document gets a new arrangement AND an :adoption record
   that is ordinary hyle, reachable from the document."
  (:require [cheshire.core :as json]
            [clojure.edn :as edn]
            [clojure.test :refer [deftest is testing]]
            [knowledgebase.cosmos :as c]
            [knowledgebase.mcp :as mcp]
            [knowledgebase.store :as store]
            [knowledgebase.store.enfilade :as senf]
            [knowledgebase.store.edn :as edn-store]
            [knowledgebase.syntagma :as sy])
  (:import (java.nio.file Files)))

(defn- r2-dir
  [tag]
  (str (Files/createTempDirectory tag (make-array java.nio.file.attribute.FileAttribute 0))))

(defn- make-caller
  [ref]
  (let [id (atom 900)]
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

(defn- fixture []
  (atom {:cosmos c/empty-cosmos
         :noema  {}
         :version 0}))

(defn- adopted
  "The whole adoption story through the MCP write surface: admit a source,
  correct it (a fork), compose a document over the source, adopt the
  correction. Returns the addresses."
  [call]
  (let [a    (call "kb_admit"
                   {"piece" {"kind" "payload" "payload" "prima stesura"
                             "demiourgos" {"name" "ada"}}})
        src  (-> a :body :topos)
        e    (call "kb_fork"
                   {"parent" src
                    "piece"  {"kind" "payload" "payload" "correzione"
                              "demiourgos" {"name" "ada"}}})
        ed   (-> e :body :child)
        _c   (call "kb_compose" {"title" "S3 Edizione" "demiourgos" "ada"
                                 "refs" [src]})
        doc  (sy/syntagma-topos "S3 Edizione" "ada")
        ad   (call "kb_adopt_latest" {"doc" doc "position" 0 "to" ed
                                      "why" "correzione" "demiourgos" "ada"})]
    (is (false? (:is-error a)))
    (is (false? (:is-error e)))
    (is (false? (:is-error ad)))
    {:src src :ed ed :doc doc :adopt (:body ad)}))

(defn- corrected
  "Admits a source, forks it once, composes a document over the SOURCE and
  adopts the correction — so both a source lineage (src -> ed) and a document
  lineage (doc -> edition) exist. Returns the addresses."
  [call]
  (let [a    (call "kb_admit" {"piece" {"kind" "payload" "payload" "prima stesura"
                                        "demiourgos" {"name" "ada"}}})
        src  (-> a :body :topos)
        e    (call "kb_fork" {"parent" src
                              "piece"  {"kind" "payload" "payload" "correzione"
                                        "demiourgos" {"name" "ada"}}})
        ed   (-> e :body :child)
        _c   (call "kb_compose" {"title" "S4 Documento" "demiourgos" "ada"
                                 "refs" [src]})
        doc  (sy/syntagma-topos "S4 Documento" "ada")
        ad   (call "kb_adopt_latest" {"doc" doc "position" 0 "to" ed
                                      "why" "correzione" "demiourgos" "ada"})]
    (is (false? (:is-error a)))
    (is (false? (:is-error e)))
    (is (false? (:is-error ad)))
    {:src src :ed ed :doc doc :edition (-> ad :body :edition)}))

(defn- payloads
  "The payloads an arrangement render shows (empty when the topos holds no
  arrangement — :syntagma.render is arrangement-only)."
  [call t]
  (mapv (comp :payload :piece) (:body (call "kb_syntagma_render" {"topos" t}))))

(deftest pinned-edition-slot-must-name-a-descendant
  ;; `T:E` claims "the lineage rooted at T, resolved to E" — the only validator
  ;; is the ancestry walk, so a non-descendant is refused, never rendered
  (let [ref  (fixture)
        call (make-caller ref)
        {:keys [src ed doc edition]} (corrected call)
        read (fn [t] (call "kb_ekdosis_lineage" {"topos" t}))]
    ;; the default slot is no information: it reads as the bare topos
    (is (= src (-> (read (str src ":" src)) :body :current)))
    ;; a descendant resolves to that edition
    (is (= ed (-> (read (str src ":" ed)) :body :current)))
    (is (= doc (-> (read (str doc ":" doc)) :body :current)))
    (is (= edition (-> (read (str doc ":" edition)) :body :current)))
    ;; ...and a render follows it
    (is (= ["correzione"] (payloads call (str doc ":" edition))))
    (is (= ["prima stesura"] (payloads call (str doc ":" doc))))
    (is (= ["prima stesura"] (payloads call doc)))
    ;; an unrelated pair is refused by every read that resolves refs
    (doseq [tool ["kb_ekdosis_lineage" "kb_syntagma_render" "kb_cite"]]
      (let [resp (call tool {"topos" (str edition ":" doc)})]
        (is (true? (:is-error resp)) tool)
        (is (= {:from edition :to doc} (-> resp :body :cause :not-a-descendant)) tool)))
    ;; the origin document is untouched by all of it
    (is (= [src] (vec (sy/sequence-of (:cosmos @ref) doc))))))

(deftest selector-refuses-on-divergence-and-resolves-on-a-single-leaf
  (let [ref  (fixture)
        call (make-caller ref)
        {:keys [src ed doc edition]} (corrected call)
        cause (fn [tool t] (-> (call tool {"topos" t}) :body :cause))]
    ;; ONE leaf: the selector resolves to it, in render and in cite alike
    (is (= ["correzione"] (payloads call (str doc ":+"))))
    (is (= ed (-> (call "kb_syntagma_render" {"topos" (str doc ":+")})
                  :body first :ref))
        "the resolved edition renders the ref IT holds")
    (is (= ed (-> (call "kb_cite" {"topos" (str src ":+")})
                  :body :matches first :origin)))
    ;; a ref that is itself a leaf resolves to itself — no error
    (is (= ["correzione"] (payloads call (str edition ":+")))
        "the edition is its own leaf, so :+ reads it")
    ;; TWO leaves: no newest exists, so the read refuses instead of picking one
    (let [other (-> (call "kb_fork" {"parent" src
                                     "piece" {"kind" "payload" "payload" "altra"
                                              "demiourgos" {"name" "ada"}}})
                    :body :child)]
      (doseq [tool ["kb_syntagma_render" "kb_cite" "kb_ekdosis_lineage"]]
        (is (= src (-> (cause tool (str src ":+")) :ambiguous-lineage :root)) tool)
        (is (= (vec (sort [ed other]))
               (-> (cause tool (str src ":+")) :ambiguous-lineage :leaves))
            tool)))))

(deftest lineage-read-accepts-a-selector
  ;; :* is the "show me the disagreement" read — and the ONLY read that takes it
  (let [ref  (fixture)
        call (make-caller ref)
        {:keys [src ed doc edition]} (corrected call)]
    ;; :+ resolves the single leaf of a lineage
    (is (= ed (-> (call "kb_ekdosis_lineage" {"topos" (str src ":+")}) :body :current)))
    (is (= [ed] (-> (call "kb_ekdosis_lineage" {"topos" (str src ":+")}) :body :leaves)))
    (is (= 1 (-> (call "kb_ekdosis_lineage" {"topos" (str src ":+")}) :body :count)))
    (is (= edition (-> (call "kb_ekdosis_lineage" {"topos" (str doc ":+")}) :body :current))
        "the document's single leaf is the edition it adopted")
    ;; :* names the direct alternatives, topos-sorted
    (let [other (-> (call "kb_fork" {"parent" src
                                     "piece" {"kind" "payload" "payload" "altra"
                                              "demiourgos" {"name" "ada"}}})
                    :body :child)]
      (is (= {:root src :children (vec (sort [ed other])) :count 2}
             (:body (call "kb_ekdosis_lineage" {"topos" (str src ":*")}))))
      ;; a diverged lineage makes :+ refuse everywhere
      (is (= src (-> (call "kb_ekdosis_lineage" {"topos" (str src ":+")})
                     :body :cause :ambiguous-lineage :root)))
      ;; and the other reads refuse :* — it names a SET, and a render or a
      ;; citation must name one thing
      (doseq [tool ["kb_syntagma_render" "kb_cite"]]
        (let [t (str src ":*")]
          (is (= t (-> (call tool {"topos" t}) :body :cause :selector-not-supported))
              tool))))))

(deftest adoption-record-is-reachable-from-the-document-by-backlinks
  (let [ref  (fixture)
        call (make-caller ref)
        {:keys [src ed doc adopt]} (adopted call)
        rec  (:record adopt)
        back (fn [t] (set (:body (call "kb_links_backlinks" {"topos" t}))))]
    (is (some? rec))
    (is (contains? (back doc) rec) "the document's backlinks expose its record")
    (is (contains? (back src) rec) "so do the ref it moved away from")
    (is (contains? (back ed) rec) "and the ref it moved to")
    (is (= (:edition adopt) (sy/arrangement-topos doc [ed]))
        "the adopted arrangement is addressed from the document origin")
    (is (contains? (set (:body (call "kb_links_from" {"topos" rec}))) doc)
        "and the record names the document it happened within")))

(deftest adoption-record-is-fetchable-through-the-read-surface
  (let [ref  (fixture)
        call (make-caller ref)
        {:keys [doc adopt]} (adopted call)
        rec   (:record adopt)
        piece (-> (call "kb_hyle_get" {"topos" rec}) :body :piece)]
    (is (= :adoption (:kind piece)))
    (is (= doc (get-in piece [:adopts :doc])))
    (is (= (:edition adopt) (get-in piece [:adopts :arrangement-to])))
    (is (= "correzione" (get-in piece [:adopts :why])))
    (is (= "ada" (get-in piece [:demiourgos :name])))
    ;; the record renders as its own payload — auditable text, no payload copy
    (is (re-find #"^adoption\|doc=" (:payload piece)))
    ;; the document still renders the OLD ref: adoption adds, never rewrites
    (is (= ["prima stesura"]
           (mapv (comp :payload :piece)
                 (sy/render-syntagma (:cosmos @ref) doc))))))

;; --- F-A: a cosmos holding an EDITION must pass the boot boundary --------------
;;
;; The ruling: the stable address is the document's ORIGIN PIECE and editions are
;; pieces at ARRANGEMENT addresses, so the identity ORACLE must agree with the
;; write path. It used to derive the stable address for EVERY `:syntagma` piece,
;; so `compose-syntagma {:edition-of ...}` minted a piece the boot boundary
;; refused — a persisted cosmos holding an edition was one boot from unloadable.

(defn- block
  "One `:block` piece through the product's write surface."
  [call text]
  (-> (call "kb_admit" {"piece" {"kind" "block" "payload" text
                                 "demiourgos" {"name" "ada"}}})
      :body :topos))

(defn- document-with-an-edition
  "The F-A repro, through the write surface only: a two-block document and one
  edition of it. Returns {:call :origin :edition :cosmos}."
  []
  (let [ref    (fixture)
        call   (make-caller ref)
        b1     (block call "alpha")
        b2     (block call "beta")
        origin (-> (call "kb_compose" {"title" "Doc" "demiourgos" "ada"
                                       "refs" [b1]})
                   :body :stable)
        ed     (-> (call "kb_compose" {"title" "Doc" "demiourgos" "ada"
                                       "refs" [b1 b2] "edition_of" origin})
                   :body :topos)]
    {:call ref :origin origin :edition ed :cosmos (:cosmos @ref)}))

(deftest an-edition-is-a-legal-piece-of-the-cosmos
  (let [{:keys [origin edition cosmos]} (document-with-an-edition)]
    (is (not= origin edition) "the edition is a piece of its own")
    (is (= :syntagma (:kind (c/hyle-at cosmos edition))))
    (testing "the boot boundary accepts the cosmos"
      (is (= cosmos (store/verify-cosmos! cosmos))
          "verify-cosmos! returns the cosmos unchanged when every address checks out"))
    (testing "and so does a server booted over it"
      (let [dir (str (r2-dir "kb-fa") "/cosmos.edn")]
        (store/save! (edn-store/edn-store dir) cosmos)
        (let [ref (atom (mcp/build-state {:cosmos-path dir}))]
          (is (= :syntagma (:kind (c/hyle-at (:cosmos @ref) edition))))
          (is (= [edition] (vec (c/lineage-leaves (:cosmos @ref) origin)))
              "and the lineage reads see the edition"))))))

(deftest a-tampered-edition-is-still-refused
  ;; the oracle must not become a rubber stamp: the address is derived from the
  ;; piece's OWN content, so a repointed parent (or a changed sequence) moves the
  ;; derived address and the boundary refuses.
  (let [{:keys [origin edition cosmos]} (document-with-an-edition)
        other (->> (:hyle cosmos)
                   (keep (fn [[t p]] (when (and (= :syntagma (:kind p))
                                                (not= t edition)
                                                (not= t origin))
                                       t)))
                   first)]
    (testing "a repointed :edition-of derives a DIFFERENT address"
      (let [bad (assoc-in cosmos [:hyle edition :edition-of] other)]
        (is (thrown? Exception (store/verify-cosmos! bad)))))
    (testing "a changed :sequence derives a different address too"
      (let [bad (assoc-in cosmos [:hyle edition :sequence] [origin])]
        (is (thrown? Exception (store/verify-cosmos! bad)))))
    (testing "and an edition whose parent is MISSING still verifies ITS OWN address"
      ;; PARENT-relative identity does not need the parent to be present: the
      ;; address commits to the parent the piece DECLARES, exactly as a shallow
      ;; clone's commits keep their ids. The tamper that MOVES an address is a
      ;; changed parent or a changed sequence, above; an absent one is a hole the
      ;; lineage reads report honestly rather than a reason to refuse the bytes.
      (let [bad (:hyle (update cosmos :hyle dissoc origin))]
        (is (= bad (:hyle (store/verify-cosmos! (update cosmos :hyle dissoc origin)))))
        (is (= origin (:root (c/lineage-summary (update cosmos :hyle dissoc origin)
                                                edition)))
            "the lineage still names the parent it cannot reach")))))

(deftest a-legacy-self-looped-origin-still-verifies
  ;; an origin that is its own ancestor (the old fork bug's data) has no
  ;; :edition-of at all, so it derives the stable address it was stored at.
  (let [p   {:kind :syntagma :title "Loop" :sequence []
             :demiourgos {:name "ada"}}
        t   (sy/syntagma-topos "Loop" "ada")
        k   (c/admit c/empty-cosmos t p)]
    (is (= k (store/verify-cosmos! k)))))

(deftest a-metadata-window-still-answers-the-lineage
  ;; the derived children index is what `alternatives-of` reads, and in metadata
  ;; mode the reader is a WINDOW synthesized from the spine — so the window must
  ;; carry the derivation too, or every node would look like a leaf (F-D).
  (let [{:keys [origin edition cosmos]} (document-with-an-edition)
        dir  (str (r2-dir "kb-fa-meta") "/cosmos.edn")]
    (store/save! (edn-store/edn-store dir) cosmos)
    (senf/build-from-cosmos! dir cosmos)
    (let [ref  (atom (mcp/build-state {:cosmos-path dir :enfilade "metadata"}))
          call (make-caller ref)
          line (call "kb_ekdosis_lineage" {"topos" origin})]
      (is (false? (:is-error line)) (pr-str (:body line)))
      (is (= [edition] (vec (sort (:leaves (:body line)))))
          "the window sees the edition the origin branches to")
      (is (false? (:ambiguous (:body line))))
      (testing "and the alternatives read agrees"
        (let [alt (call "kb_ekdosis_alternatives" {"topos" origin})]
          (is (false? (:is-error alt)))
          (is (= [edition] (vec (sort (:body alt))))
              (pr-str (:body alt))))))))
