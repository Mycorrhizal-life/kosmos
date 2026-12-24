(ns knowledgebase.facade-test
  "The agent-facing surface: pure handler semantics + the HTTP transport
  adapter speaking real EDN over loopback."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [knowledgebase.topos :as topos]
            [knowledgebase.cosmos :as c]
            [knowledgebase.dispatch :as d]
            [knowledgebase.facade :as f]
            [knowledgebase.noema.hnsw :as hnsw]
            [knowledgebase.syntagma :as sy]
            [knowledgebase.zetesis :as zetesis]))

(def topos #(topos/of %))

(def ^:private global-ref
  (str "kosmos:" (apply str (repeat 64 "a")) ":" (apply str (repeat 64 "b"))))

(def ^:private kosmos
  (let [src (topos "origine")]
    (-> c/empty-cosmos
        (c/admit src {:kind :payload :payload "testo condiviso"
                      :demiourgos {:name "gabibbo"}})
        (c/methexis src)
        (c/link src (topos "altro")))))

(deftest handler-answers-the-xanadu-questions
  ;; identity: fetch a piece by its deep link — the piece BESIDE its server-assigned
  ;; admission time (this fixture is built without the record, so it reads :unknown)
  (is (= {:status :ok :result {:piece {:kind :payload :payload "testo condiviso"
                                       :demiourgos {:name "gabibbo"}}
                               :admitted-at :unknown}}
         (f/handle kosmos {:op :hyle.get :args {:topos (topos "origine")}})))
  ;; two-way visibility
  (is (= {:status :ok :result [(topos "altro")]}
         (f/handle kosmos {:op :links.from :args {:topos (topos "origine")}})))
  (is (= {:status :ok :result [(topos "origine")]}
         (f/handle kosmos {:op :links.backlinks :args {:topos (topos "altro")}})))
  ;; provenance from the index (bounded listing: topoi + total)
  (let [resp (f/handle kosmos {:op :hyle.by-author :args {:name "gabibbo"}})]
    (is (= 1 (count (:topoi (:result resp)))))
    (is (= 1 (:total (:result resp)))))
  ;; methexis resolution follows the reference, not a copy
  (let [resp (f/handle kosmos {:op :methexis.resolve
                               :args {:topos (c/methexis-topos (topos "origine"))}})]
    (is (= :ok (:status resp)))
    (is (= "testo condiviso" (-> resp :result :piece :payload)))))

(deftest handler-fails-honestly
  (is (= :error (:status (f/handle kosmos {:op :hyle.get :args {:topos "deadbeef"}}))))
  (is (= :error (:status (f/handle kosmos {:op :nonsense}))))
  (is (= :error (:status (f/handle kosmos {:op :hyle.get :args {:topos 123}})))))

(deftest extents-of-a-source-that-are-quoted
  ;; `:hyle.spans` answers the RELATION's inverse (RULED 2026-10-16, §10.4 point
  ;; 4): the extents of this source that are quoted, and by whom. A row is an
  ;; EXTENT with its holders — an address is not a piece, so there is no row topos,
  ;; and a source nobody quotes honestly answers with no rows.
  (let [src  (topos "span-source")
        doc  (topos "quote-doc")
        m1   (c/methexis-topos src 4 8)
        k    (-> c/empty-cosmos
                 (c/admit src {:kind :payload :payload "The enfilade links documents."
                               :demiourgos {:name "ada"}})
                 (c/methexis src 4 8)
                 (c/admit doc {:kind :syntagma :title "Quote"
                               :demiourgos {:name "ada"} :sequence [m1]}))
        resp (f/handle k {:op :hyle.spans :args {:topos src}})]
    (is (= :ok (:status resp)))
    (let [row (first (:spans (:result resp)))]
      (is (= {:source src :off 4 :len 8 :holders [doc]} (dissoc row :holder-docs)))
      (testing "and the holder as a reader can follow it (F13)"
        (is (= [{:topos doc :title "Quote" :uri nil}] (:holder-docs row))
            "the identity plus what a human needs to get there — keys always
             present, null when the holder has no source record"))
      (testing "…with the uri filled when the holder HAS a source record"
        (let [src-rec {:kind :source :provenance {:uri "file:///doc.md"}
                       :demiourgos {:name "ada"}}
              src-t   (d/topos-of nil src-rec)
              k'      (-> k
                          (c/admit src-t src-rec)
                          ;; the ingest layer links the SOURCE record to the document,
                          ;; so it is the source that appears in the doc's backlinks
                          (c/link src-t doc))
              r2      (f/handle k' {:op :hyle.spans :args {:topos src}})
              hd      (-> r2 :result :spans first :holder-docs first)]
          (is (= "file:///doc.md" (:uri hd)))
          (is (contains? hd :title) "the shape does not change with presence")))))
  (testing "an unquoted source has no extents, and a missing one errors"
    (let [k (c/admit c/empty-cosmos (topos "unquoted")
                     {:kind :payload :payload "x" :demiourgos {:name "ada"}})]
      (is (= [] (-> (f/handle k {:op :hyle.spans :args {:topos (topos "unquoted")}})
                    :result :spans))))
    (is (= :error (:status (f/handle c/empty-cosmos
                                     {:op :hyle.spans :args {:topos "nope"}}))))))

;; --- S2: lineage reads and edition annotations ---------------------------------

(defn- lineage-fixture
  "A document quoting one source through a participation, plus the parts the
  lineage tests need to fork that source."
  []
  (let [src (topos "s2-fonte")
        m   (c/methexis-topos src)
        k   (-> c/empty-cosmos
                (c/admit src {:kind :payload :payload "testo originale"
                              :demiourgos {:name "ada"}})
                (c/methexis src)
                (sy/compose "s2-documento" "ada" [m]))]
    {:cosmos k :src src :m m :doc (sy/syntagma-topos "s2-documento" "ada")}))

(defn- fork-source
  "A fork of the fixture's source at `t` — a correction, in the repo's terms."
  [k src t]
  (c/fork k src t (c/hyle-at k src)))

(deftest ekdosis-lineage-summarises-a-diverged-lineage
  (let [{:keys [cosmos src]} (lineage-fixture)
        e1 (topos "s2-lineage-uno")
        e2 (topos "s2-lineage-due")
        k  (-> cosmos
               (fork-source src e1)
               (fork-source src e2))
        resp (f/handle k {:op :ekdosis.lineage :args {:topos src}})]
    (is (= :ok (:status resp)))
    (is (= {:root src :current src :ancestors 0
            :leaves (vec (sort [e1 e2])) :count 2 :ambiguous true}
           (:result resp)))
    ;; an ABSENT topos is a typed refusal, not a lone node: a missing piece and a
    ;; piece that is its own lineage root must not look alike (prober §24; the
    ;; earlier contract — "an unknown topos is not an error" — is superseded)
    (let [lone (f/handle k {:op :ekdosis.lineage :args {:topos (topos "s2-ignoto")}})]
      (is (= :error (:status lone)))
      (is (= (topos "s2-ignoto") (-> lone :cause :not-found))))
    ;; validation mirrors :ekdosis.alternatives
    (is (= global-ref (-> (f/handle k {:op :ekdosis.lineage :args {:topos global-ref}})
                          :cause :unresolved-global-ref)))
    (is (= 123 (-> (f/handle k {:op :ekdosis.lineage :args {:topos 123}})
                   :cause :bad-topos)))
    ;; ...and a malformed hex string fails exactly as its sibling op does
    (is (= (f/handle k {:op :ekdosis.alternatives :args {:topos "deadbeef"}})
           (f/handle k {:op :ekdosis.lineage :args {:topos "deadbeef"}})))))

(deftest cite-rows-flag-an-outdated-edition
  ;; the citation names the edition it quoted (byte-identical ref/origin) and
  ;; additionally says where that origin's lineage now stands
  (let [{:keys [cosmos src doc]} (lineage-fixture)
        before (-> (f/handle cosmos {:op :syntagma.cite :args {:topos doc}})
                   :result :matches first)
        e1     (topos "s2-cite-uno")
        e2     (topos "s2-cite-due")
        k      (-> cosmos (fork-source src e1) (fork-source src e2))
        after  (-> (f/handle k {:op :syntagma.cite :args {:topos doc}})
                   :result :matches first)]
    (is (not (contains? before :edition)) "a lone first edition has nothing to flag")
    (is (= before (dissoc after :edition))
        "the annotation is additive: ref and origin stay byte-identical")
    (is (= {:root src :leaves (vec (sort [e1 e2])) :count 2 :ambiguous true
            :origin-edition src}
           (:edition after)))))

(deftest render-rows-are-identical-with-and-without-annotations
  (let [{:keys [cosmos src doc]} (lineage-fixture)
        k     (fork-source cosmos src (topos "s2-render-edizione"))
        plain (f/handle k {:op :syntagma.render :args {:topos doc}})
        ann   (f/handle k {:op :syntagma.render :args {:topos doc :editions? true}})]
    (is (= :ok (:status plain) (:status ann)))
    (is (some #(contains? % :edition) (:result ann))
        "the annotation is actually attached to the row")
    (is (= (mapv :ref (:result plain)) (mapv :ref (:result ann))))
    (is (= (:result plain) (mapv #(dissoc % :edition) (:result ann)))
        "annotations are additive: strip them and the render is identical")))

(deftest render-annotation-flags-a-single-child-edition
  ;; a first edition with exactly ONE child is precisely the correction case
  ;; this exists for: the annotation must not hide it
  (let [{:keys [cosmos src doc]} (lineage-fixture)
        e     (topos "s2-unico-figlio")
        k     (fork-source cosmos src e)
        row   (-> (f/handle k {:op :syntagma.render :args {:topos doc :editions? true}})
                  :result first)]
    (is (= {:root src :leaves [e] :count 1 :ambiguous false :origin-edition src}
           (:edition row)))))

(deftest cite-of-a-diverged-edition-reports-the-root-leaf-set
  ;; the annotation answers "is a newer edition available?" for the LINEAGE the
  ;; pinned edition belongs to: an edition that is one of two standing
  ;; alternatives must say so, not report its own subtree
  (let [{:keys [cosmos src doc]} (lineage-fixture)
        s2 (topos "s2-edizione-scelta")
        s3 (topos "s2-edizione-altra")
        k1 (-> cosmos
               (fork-source src s2)
               (fork-source src s3)
               (c/methexis s2))
        [k2 edition] (sy/replace-at k1 doc 0 (c/methexis-topos s2))
        row (fn [t] (-> (f/handle k2 {:op :syntagma.cite :args {:topos t}})
                        :result :matches first))]
    (is (= {:root src :leaves (vec (sort [s2 s3])) :count 2 :ambiguous true
            :origin-edition s2}
           (:edition (row edition)))
        "the row pins the edition it quotes AND reports the lineage's leaves")
    (is (= s2 (:origin (row edition))) "the origin is still the quoted edition")
    (is (= {:root src :leaves (vec (sort [s2 s3])) :count 2 :ambiguous true
            :origin-edition src}
           (:edition (row doc)))
        "the origin's own row reads the same set")))

(deftest lone-first-edition-carries-no-edition-annotation
  (let [{:keys [cosmos doc]} (lineage-fixture)
        row (-> (f/handle cosmos {:op :syntagma.render
                                  :args {:topos doc :editions? true}})
                :result first)]
    (is (not (contains? row :edition))
        "a first edition with no parent and no children has nothing to say")
    (is (= :ok (:status (f/handle cosmos {:op :syntagma.render :args {:topos doc}}))))))

;; --- F1 step 4: global refs fail loudly until the F2 resolver exists ----------

(def ^:private fed-kosmos
  (let [a (topos "fed-a")]
    (-> c/empty-cosmos
        (c/admit a {:kind :payload :payload "local" :demiourgos {:name "ada"}})
        (c/link a global-ref)
        (c/methexis global-ref)
        (sy/compose "fed anthology" "ada" [a global-ref]))))

(deftest global-refs-fail-loudly-until-f2
  (let [cause (fn [resp] (:cause resp))]
    (is (= global-ref (-> (f/handle fed-kosmos {:op :hyle.get :args {:topos global-ref}})
                          cause :unresolved-global-ref)))
    (is (= global-ref (-> (f/handle fed-kosmos {:op :links.from :args {:topos global-ref}})
                          cause :unresolved-global-ref)))
    (is (= global-ref (-> (f/handle fed-kosmos {:op :hyle.spans :args {:topos global-ref}})
                          cause :unresolved-global-ref)))
    (is (= global-ref (-> (f/handle fed-kosmos {:op :ekdosis.alternatives :args {:topos global-ref}})
                          cause :unresolved-global-ref)))
    (is (= global-ref (-> (f/handle fed-kosmos {:op :hyle.page :args {:after global-ref :n 5}})
                          cause :unresolved-global-ref)))
    (is (= global-ref (-> (f/handle fed-kosmos {:op :methexis.resolve
                                                :args {:topos (c/methexis-topos global-ref)}})
                          cause :unresolved-global-ref)))
    (is (= global-ref (-> (f/handle fed-kosmos {:op :syntagma.render
                                                :args {:topos (sy/syntagma-topos "fed anthology" "ada")}})
                          cause :unresolved-global-ref)))
    (is (= global-ref (-> (f/handle fed-kosmos {:op :syntagma.cite
                                                :args {:topos (sy/syntagma-topos "fed anthology" "ada")}})
                          cause :unresolved-global-ref)))
    (is (= global-ref (-> (f/handle fed-kosmos {:op :hyle.similar
                                                :args {:topos global-ref :vectors {}}})
                          cause :unresolved-global-ref)))))

(deftest backlinks-on-a-global-ref-work-locally
  ;; local pieces may point at a global ref; that index is local and useful
  (is (= [(topos "fed-a")]
         (-> (f/handle fed-kosmos {:op :links.backlinks :args {:topos global-ref}})
             :result))))

(deftest http-transport-speaks-edn-over-loopback
  (let [ref    (atom kosmos)
        server (f/serve! ref 0)   ; ephemeral port
        port   (.getPort (.getAddress server))
        url    (str "http://localhost:" port "/kb")
        conn   (doto ^java.net.HttpURLConnection (.openConnection (java.net.URL. url))
                 (.setRequestMethod "POST")
                 (.setDoOutput true))]
    (try
      (doto (.getOutputStream conn)
        (.write (.getBytes (pr-str {:op :hyle.by-author :args {:name "gabibbo"}})))
        (.close))
      (let [resp (clojure.edn/read-string (slurp (.getInputStream conn)))]
        (is (= :ok (:status resp)))
        (is (= 1 (count (:topoi (:result resp))))))
      (finally
        (.disconnect conn)
        (.stop server 0)))))

;; --- W3 wave 2: semantic retrieval (pure — vectors and embeddings are args) ----

(def ^:private sema-kosmos
  (let [t1 (topos "enfilade")
        t2 (topos "tumbler")]
    (-> c/empty-cosmos
        (c/admit t1 {:kind :payload :payload "docuverse enfilade structure"
                     :demiourgos {:name "gabibbo"}})
        (c/admit t2 {:kind :payload :payload "docuverse tumbler address"
                     :demiourgos {:name "gabibbo"}}))))

(def ^:private sema-vecs {(topos "enfilade") [1 0 0]
                          (topos "tumbler") [0 1 0]})

(deftest lexical-mode-is-unchanged-default
  ;; no mode at all behaves exactly as before wave 2
  (let [{:keys [status result]} (f/handle sema-kosmos
                                          {:op :hyle.search :args {:query "enfilade"}})]
    (is (= :ok status))
    (is (= [(topos "enfilade")] (mapv :topos result)))
    (is (.contains ^String (:snippet (first result)) "enfilade"))))

(deftest search-rejects-bad-modes-explicitly
  (is (= :error (:status (f/handle sema-kosmos
                                   {:op :hyle.search
                                    :args {:query "x" :mode "psychic"}})))))

(deftest semantic-search-ranks-by-cosine-and-carries-text
  (let [resp (f/handle sema-kosmos
                       {:op :hyle.search
                        :args {:query            "anything enfilade-ish"
                               :mode             "semantic"
                               :vectors          sema-vecs
                               :query-embedding  [1 0 0]}})]
    (is (= :ok (:status resp)))
    (is (= [(topos "enfilade") (topos "tumbler")]
           (mapv :topos (:result resp))))
    (is (= 1.0 (:score (first (:result resp)))))
    (is (= "docuverse enfilade structure" (:text (first (:result resp)))))))

(deftest semantic-search-without-embeddings-fails-honestly
  (is (= :error (:status (f/handle sema-kosmos
                                   {:op :hyle.search
                                    :args {:query "x" :mode "semantic"}})))))

(deftest hybrid-fuses-with-auditable-component-scores
  (let [{:keys [status result]} (f/handle sema-kosmos
                                          {:op :hyle.search
                                           :args {:query           "docuverse"
                                                  :mode            "hybrid"
                                                  :vectors         sema-vecs
                                                  :query-embedding [1 0 0]}})]
    (is (= :ok status))
    (is (false? (:degraded result)))
    (let [hits   (:hits result)
          by-top (into {} (map (juxt :topos identity)) hits)]
      ;; both pieces match lexically AND live in the index, so both survive fusion
      (is (= #{(topos "enfilade") (topos "tumbler")} (set (map :topos hits))))
      ;; auditable: fused score + raw component scores + lexical snippet
      (doseq [[t hit] by-top]
        (is (number? (:score hit)))
        (is (number? (:lexical-score hit)))
        (is (number? (:semantic-score hit)))
        (is (string? (:snippet hit))))
      ;; the enfilade piece wins: perfect cosine on the semantic side
      (is (= (topos "enfilade") (:topos (first hits)))))))

(deftest hybrid-degrades-to-lexical-with-an-explicit-flag
  ;; no embeddings supplied -> honest degradation, never a silent fallback
  (let [{:keys [status result]} (f/handle sema-kosmos
                                          {:op :hyle.search
                                           :args {:query "enfilade" :mode "hybrid"}})]
    (is (= :ok status))
    (is (true? (:degraded result)))
    (is (string? (:cause result)))
    (is (= [(topos "enfilade")]
           (mapv :topos (:hits result))))
    (is (.contains ^String (:snippet (first (:hits result))) "enfilade"))))

;; --- hybrid DEPTH: `limit` caps the fused ranking, never the legs -------------

(def ^:private depth-kosmos
  "Three pieces where the LEGS' HEADS DISAGREE — the ordinary case, not a
  corner: two pieces match `alpha` lexically while the query vector's nearest
  neighbour is the piece the query cannot see. Nothing exotic is asserted; the
  only thing under test is WHICH DEPTH each leg is fetched at."
  (let [a (topos "leg-a")
        b (topos "leg-b")
        z (topos "senior-z")]
    (-> c/empty-cosmos
        (c/admit a {:kind :payload :payload "alpha alpha alpha"
                    :demiourgos {:name "gabibbo"}})
        (c/admit b {:kind :payload :payload "alpha"
                    :demiourgos {:name "gabibbo"}})
        (c/admit z {:kind :payload :payload "unrelated omega"
                    :demiourgos {:name "gabibbo"}}))))

(def ^:private depth-vecs
  {(topos "leg-a")    [0 1 0]
   (topos "leg-b")    [0 0 1]
   (topos "senior-z") [1 0 0]})

(defn- hybrid-hits
  "The fused hits at `limit`, optionally over a real ANN graph."
  [limit & [ann]]
  (:hits (:result (f/handle depth-kosmos
                            {:op :hyle.search
                             :args (cond-> {:query           "alpha"
                                            :mode            "hybrid"
                                            :vectors         depth-vecs
                                            :query-embedding [1 0 0]
                                            :limit           limit}
                                     ann (assoc :ann ann))}))))

(deftest hybrid-caps-the-fused-output-and-never-the-legs-it-fuses
  ;; REGRESSION (`limit=1` -> 0 hits while a match demonstrably exists): each leg
  ;; was fetched AT `limit`, so the fusion intersected two top-`limit` lists and
  ;; answered NOTHING whenever the legs' heads disagreed. Red before the fix:
  ;; 0 hits at limit 1. The legs' SETS here intersect (both lexical matches carry
  ;; vectors), so the fused ranking is non-empty at every limit.
  (is (= [(topos "leg-a") (topos "leg-b")] (mapv :topos (hybrid-hits 10))))
  (is (= [(topos "leg-a")] (mapv :topos (hybrid-hits 1))))
  ;; PREFIX-CLOSURE: the fused answer is a RANKING, so top-N is the top-N of any
  ;; deeper request — exactly the property `limit`-as-leg-depth destroyed.
  (is (= (mapv :topos (hybrid-hits 1))
         (subvec (mapv :topos (hybrid-hits 10)) 0 1)))
  ;; the ANN candidate path answers IDENTICALLY: a leg that must be complete is
  ;; not a sub-linear top-k read, and both component scores survive.
  (let [hits (hybrid-hits 1 (hnsw/build depth-vecs))
        h    (first hits)]
    (is (= [(topos "leg-a")] (mapv :topos hits)))
    (is (number? (:score h)))
    (is (number? (:lexical-score h)))
    (is (number? (:semantic-score h)))))

(deftest hybrid-hits-name-their-legs-and-carry-readable-text
  ;; F2/F5(1): every returned hit must be renderable and must say which leg
  ;; produced it — a blank row with no explanation is the same defect class as a
  ;; hit silently dropped. All five keys on EVERY hit, whatever the fusion did.
  (let [hits (:hits (:result (f/handle depth-kosmos
                                      {:op :hyle.search
                                       :args {:query           "alpha"
                                              :mode            "hybrid"
                                              :vectors         depth-vecs
                                              :query-embedding [1 0 0]
                                              :limit           10}})))]
    (is (= [(topos "leg-a") (topos "leg-b")] (mapv :topos hits)))
    (doseq [h hits]
      (is (= #{:topos :score :lexical-score :semantic-score :legs :text :snippet}
             (set (keys h))))
      (is (= [:lexical :semantic] (:legs h)))
      (is (string? (:text h)))
      (is (not (str/blank? (:text h))) "the hit's own text, never a blank row")
      (is (string? (:snippet h))))))

(deftest a-semantic-only-hybrid-hit-is-still-readable
  ;; F2, the measured case (`{"query":"a","mode":"hybrid","lexical_policy":"or"}`
  ;; whose lexical leg is empty): `merge-rank` passes the semantic list through,
  ;; so there is no lexical row to borrow `:snippet` from — the hit used to come
  ;; back `{:snippet nil}` with NO `:text` at all. It must carry its own text and
  ;; say it was the semantic leg that produced it.
  (let [hits (:hits (:result (f/handle depth-kosmos
                                      {:op :hyle.search
                                       :args {:query           "no-lexical-match-here"
                                              :mode            "hybrid"
                                              :vectors         depth-vecs
                                              :query-embedding [1 0 0]
                                              :limit           3}})))]
    (is (seq hits) "the semantic leg answered")
    (doseq [h hits]
      (is (= [:semantic] (:legs h)))
      (is (nil? (:lexical-score h)))
      (is (number? (:semantic-score h)))
      (is (string? (:text h)))
      (is (not (str/blank? (:text h))))
      (is (nil? (:snippet h)) "no lexical window exists — and :text says what it is"))))

(deftest similar-ranks-neighbors-excluding-self-as-suggestions
  (let [{:keys [status result]} (f/handle sema-kosmos
                                          {:op :hyle.similar
                                           :args {:topos   (topos "enfilade")
                                                  :vectors sema-vecs}})]
    (is (= :ok status))
    ;; self is dropped; the orthogonal neighbor ranks last with an honest 0.0
    (is (= [(topos "tumbler")] (mapv :topos result)))
    (is (every? #(= #{:topos :score} (set (keys %))) result)
        "suggestions carry ranking data only")
    (is (every? number? (map :score result)))))

(deftest similar-honors-limit-threshold-and-fails-on-unknowns
  (let [vecs (assoc sema-vecs (topos "gamma") [1 1 0])
        kos  (c/admit sema-kosmos (topos "gamma")
                      {:kind :payload :payload "gamma content"
                       :demiourgos {:name "gabibbo"}})
        hits (fn [opts] (:result (f/handle kos {:op :hyle.similar
                                                :args (merge {:topos (topos "enfilade")
                                                              :vectors vecs}
                                                             opts)})))]
    ;; threshold applied before limit; limit caps the suggestion list
    (is (= [(topos "gamma")] (mapv :topos (hits {:threshold 0.5}))))
    (is (= 1 (count (hits {:limit 1})))))
  ;; unknown / unembedded / malformed topos all fail honestly
  (is (= :error (:status (f/handle sema-kosmos {:op :hyle.similar
                                                :args {:topos (topos "missing")
                                                       :vectors sema-vecs}}))))
  (is (= :error (:status (f/handle sema-kosmos {:op :hyle.similar
                                                :args {:topos "deadbeef"
                                                       :vectors sema-vecs}}))))
  (is (= :error (:status (f/handle sema-kosmos {:op :hyle.similar
                                                :args {}})))))

(def ^:private ann-kosmos
  "30 pieces so the ANN graph's default cap of 10 is visibly below what an
  explicit limit asks for."
  (reduce (fn [k i]
            (let [t (topos (str "ann" (format "%02d" i)))]
              (c/admit k t {:kind :payload
                            :payload (str "ann document " i)
                            :demiourgos {:name "gabibbo"}})))
          c/empty-cosmos
          (range 30)))

(def ^:private ann-vecs
  (let [r (java.util.Random. 11)]
    (into {} (for [i (range 30)
                   :let [t (topos (str "ann" (format "%02d" i)))]]
               [t (vec (repeatedly 4 #(.nextDouble r)))]))))

(deftest semantic-search-honors-limit-on-the-ann-path
  ;; REGRESSION (the test that would have caught the bug): the ANN-backed
  ;; semantic op threaded `{:limit N}` into hnsw/knn, which reads its own
  ;; `:k` (default 10) — so every explicit limit silently collapsed to 10.
  ;; Red before the fix: 10 hits for limit 25 while the exact path returned 25.
  (let [g    (hnsw/build ann-vecs)
        idx  (zetesis/index-cosmos ann-kosmos)
        q    [0.3 0.4 0.5 0.6]
        hits (fn [ann]
               (:result (f/handle ann-kosmos
                                  {:op :hyle.search
                                   :args (cond-> {:query           "ann"
                                                  :mode            "semantic"
                                                  :vectors         ann-vecs
                                                  :query-embedding q
                                                  :index           idx
                                                  :limit           25}
                                           ann (assoc :ann ann))})))]
    ;; an explicit limit far above knn's default must be honoured on ANN...
    (is (= 25 (count (hits g))))
    ;; ... and agree with the exact path (both capped by available docs)
    (is (= (count (hits nil)) (count (hits g))))
    ;; a caller that passes no limit keeps today's default of 10
    (is (= 10 (count (:result (f/handle ann-kosmos
                                       {:op :hyle.search
                                        :args {:query           "ann"
                                               :mode            "semantic"
                                               :vectors         ann-vecs
                                               :query-embedding q
                                               :index           idx
                                               :ann             g}})))))))

(deftest search-accepts-injected-index
  ;; audit C5: a prebuilt index must yield identical results to a rebuild
  (let [idx   (zetesis/index-cosmos kosmos)
        built (f/handle kosmos {:op :hyle.search :args {:query "testo condiviso" :limit 10}})
        inj   (f/handle kosmos {:op :hyle.search :args {:query "testo condiviso"
                                                        :limit 10 :index idx}})]
    (is (= :ok (:status built) (:status inj)))
    (is (= (mapv :topos (:result built)) (mapv :topos (:result inj))))
    (is (= (mapv :score (:result built)) (mapv :score (:result inj))))))

(deftest page-supports-headers-only-crawl
  ;; retrieval-balance sketch: link-following crawls should not drag payloads
  (let [full    (f/handle kosmos {:op :hyle.page :args {:n 10}})
        headers (f/handle kosmos {:op :hyle.page :args {:n 10 :payloads false}})]
    (is (= :ok (:status full) (:status headers)))
    (is (= (count (:result full)) (count (:result headers))))
    (is (contains? (first (:result full)) :piece))         ; full: a map carrying the piece
    (let [h (first (:result headers))]
      (is (contains? h :topos))
      (is (contains? h :kind))
      (is (not (contains? h :payload))))))

(deftest malformed-topos-yields-bad-topos-not-exception
  ;; audit round 3 B1: null/missing/non-string topos must return structured
  ;; errors — a sorted-map lookup on the ::invalid sentinel threw CCE before
  (doseq [op [:hyle.get :links.from :links.backlinks :ekdosis.alternatives
              :ekdosis.lineage :methexis.resolve :syntagma.render]
          bad [nil {} [] 123]]
    (let [resp (f/handle kosmos {:op op :args {:topos bad}})]
      (is (= :error (:status resp)) (str op " " (pr-str bad)))
      (is (= bad (-> resp :cause :bad-topos)) (str op " " (pr-str bad))))))

(deftest page-rejects-invalid-after-cursor
  (let [resp (f/handle kosmos {:op :hyle.page :args {:after 123}})]
    (is (= :error (:status resp)))
    (is (= 123 (-> resp :cause :bad-after)))))

(defn- cosmos-with-authors
  "A scratch cosmos holding `n` pieces, each by a distinct demiourgos."
  [n]
  (reduce (fn [k i]
            (c/admit k (topos (format "stats-autore-%02d" i))
                     {:kind :payload :payload (str "p" i)
                      :demiourgos {:name (format "author-%02d" i)}}))
          c/empty-cosmos (range n)))

(deftest cosmos-stats-honors-author-limit
  ;; the op docstring advertises :author-limit, but the handler hardcoded
  ;; (take 20): a caller passing 3 silently got 20. The argument is real
  ;; now; absent still means the documented default of 20.
  (let [k       (cosmos-with-authors 5)
        sample  (fn [args] (-> (f/handle k {:op :cosmos.stats :args args})
                               :result :author-sample))
        limited (sample {:author-limit 3})
        default (sample {})]
    (is (= 5 (:authors (:result (f/handle k {:op :cosmos.stats :args {:author-limit 3}})))))
    (is (= 3 (count limited)))
    (is (= ["author-00" "author-01" "author-02"] limited)
        "the sample is the sorted author names, now bounded by :author-limit")
    (is (= 5 (count default)) "fewer authors than the default: all of them")
    (is (= ["author-00" "author-01" "author-02" "author-03" "author-04"] default))))

(deftest cosmos-stats-author-sample-default-caps-at-twenty
  (let [k (cosmos-with-authors 25)]
    (is (= 20 (count (-> (f/handle k {:op :cosmos.stats :args {}})
                         :result :author-sample)))
        "absent :author-limit keeps the historical 20-name window")
    (is (= 25 (-> (f/handle k {:op :cosmos.stats :args {:author-limit 100}})
                  :result :author-sample count)))))

;; --- admission time on the read surface ---------------------------------------

(deftest admission-surfaces-are-honest
  (let [a (topos "primissima")
        b (topos "seconda")
        k (-> c/empty-cosmos
              (c/admit a {:kind :payload :payload "p1"})
              (c/admit b {:kind :payload :payload "p2"})
              (c/mark-admitted "2026-10-18T12:00:00.000Z" [a])
              (c/mark-admitted "2026-10-18T13:00:00.000Z" [b]))]
    (testing "a get reports the recorded instant BESIDE the piece, never inside it"
      (is (= {:status :ok :result {:piece {:kind :payload :payload "p1"}
                                   :admitted-at "2026-10-18T12:00:00.000Z"}}
             (f/handle k {:op :hyle.get :args {:topos a}}))))
    (testing "a piece admitted before the record existed reads :unknown"
      (let [k2 (c/admit c/empty-cosmos (topos "senza") {:kind :payload :payload "x"})]
        (is (= :unknown (-> (f/handle k2 {:op :hyle.get :args {:topos (topos "senza")}})
                            :result :admitted-at)))))
    (testing "page rows are MAPS at both coverages, in the unchanged topos order"
      (let [rows (:result (f/handle k {:op :hyle.page :args {:n 10}}))
            row  (first (filter #(= a (:topos %)) rows))]
        (is (every? map? rows))
        (is (= (mapv first (c/hyle-page k nil 10)) (mapv :topos rows))
            "default order is the :hyle key order (a digest sort), unchanged")
        (is (= "2026-10-18T12:00:00.000Z" (:admitted-at row)))
        (is (= {:kind :payload :payload "p1"} (:piece row))))
      (let [rows (:result (f/handle k {:op :hyle.page :args {:n 10 :payloads false}}))]
        (is (= #{:topos :kind :title :admitted-at} (set (keys (first rows))))
            "headers-only carries no payload body, and the same keys")))
    (testing "order=admitted sorts newest-first with a NO-record piece last"
      (let [k3   (c/admit k (topos "tardiva") {:kind :payload :payload "late"})
            rows (:result (f/handle k3 {:op :hyle.page
                                        :args {:n 10 :payloads false :order "admitted"}}))]
        (is (= [b a (topos "tardiva")] (mapv :topos rows)))
        (is (= :unknown (:admitted-at (last rows)))
            "no recorded instant: visible per row, sorted last, never dropped")))
    (testing "order=admitted and `after` resumes inside THAT order"
      (is (= [a] (mapv :topos (:result (f/handle k {:op :hyle.page
                                                   :args {:n 10 :order "admitted" :after b}}))))
          "resuming after the newest piece leaves the rest of THAT order"))
    (testing "an invalid order is a REFUSAL PAYLOAD, never a silent topos fallback"
      (let [r (f/handle k {:op :hyle.page :args {:order "bogus"}})]
        (is (= :error (:status r)))
        (is (contains? (:cause r) :bad-order))))
    (testing "a cosmos with NO admission record refuses order=admitted loudly"
      (let [bare (-> c/empty-cosmos
                     (c/admit (topos "nudo") {:kind :payload :payload "n"})
                     (dissoc :admitted))]
        (is (false? (c/admission-recorded? bare)))
        (let [r (f/handle bare {:op :hyle.page :args {:order "admitted"}})]
          (is (= :error (:status r)))
          (is (contains? (:cause r) :admitted-unavailable)))))))

;; --- a note's body is reachable through the SEARCH surface -------------------
;; row qitem-20261018130532: `kb_search`'s lexical path IS `:hyle.search`, so a
;; record-payload `:message` whose body the index never saw was unreachable by
;; its own words. Both payload shapes must answer, and one rule (`dispatch/
;; visible-text`) is what makes them.

(def ^:private note-kosmos
  (-> c/empty-cosmos
      (c/admit (topos "nota-record")
               {:kind :message
                :title "twin notes"
                :payload {:body "identical twins in the record"
                          :at "2026-10-18T13:00Z"}
                :demiourgos {:name "ada/scribe"}})
      (c/admit (topos "nota-legacy")
               {:kind :message
                :title "legacy note"
                :payload "admitted text here"
                :demiourgos {:name "ada/scribe"}})))

(deftest search-finds-a-note-by-its-body-in-both-payload-shapes
  (testing "a record-payload note's body"
    (let [{:keys [status result]} (f/handle note-kosmos
                                            {:op :hyle.search :args {:query "identical"}})]
      (is (= :ok status))
      (is (= [(topos "nota-record")] (mapv :topos result)))
      (is (str/includes? (:snippet (first result)) "identical twins in the record"))))
  (testing "a legacy string-payload note's body (the half a naive rule deletes)"
    (is (= [(topos "nota-legacy")]
           (mapv :topos (:result (f/handle note-kosmos
                                           {:op :hyle.search :args {:query "admitted"}}))))))
  (testing "the event stamp is not text"
    (is (empty? (:result (f/handle note-kosmos
                                   {:op :hyle.search :args {:query "2026"}}))))))

;; --- kb_search's limit: a TYPED refusal, never a cast, a truncation or an empty ---
;; Measured 2026-10-19 (row qitem-20261019183325): {"limit":"abc"} raised a
;; ClassCastException out of this branch (wrapped as an UNTYPED internal error),
;; {"limit":2.5} silently truncated to 2 hits, and {"limit":-1} silently answered
;; [] — indistinguishable from an empty universe. The fixture is deliberately
;; NON-EMPTY: on an empty cosmos every one of these answers [] because `take`
;; never runs, which is why the finding disappears there.

(deftest search-limit-refuses-malformed-values-typed
  (testing "a non-numeric string is refused as bad-limit, not thrown"
    (let [r (f/handle sema-kosmos {:op :hyle.search :args {:query "docuverse" :limit "abc"}})]
      (is (= :error (:status r)) (pr-str r))
      (is (= "abc" (get-in r [:cause :bad-limit])) (pr-str r))))
  (testing "fractional, zero and negative limits are refused, not truncated or emptied"
    (doseq [lim [2.5 0 -1]]
      (let [r (f/handle sema-kosmos {:op :hyle.search :args {:query "docuverse" :limit lim}})]
        (is (= :error (:status r)) (str "limit=" lim " -> " (pr-str r)))
        (is (= lim (get-in r [:cause :bad-limit])) (str "limit=" lim " -> " (pr-str r))))))
  (testing "the refusal precedes the MODE: semantic and hybrid refuse it too"
    (doseq [mode ["semantic" "hybrid"]]
      (let [r (f/handle sema-kosmos {:op :hyle.search
                                     :args {:query "docuverse" :limit "abc" :mode mode}})]
        (is (= :error (:status r)) mode)
        (is (= "abc" (get-in r [:cause :bad-limit])) (pr-str r)))))
  (testing "a numeric STRING is accepted (JSON transports differ) and it LIMITS"
    (let [r (f/handle sema-kosmos {:op :hyle.search :args {:query "docuverse" :limit "1"}})]
      (is (= :ok (:status r)) (pr-str r))
      (is (= 1 (count (:result r))))))
  (testing "the default and an ordinary limit are unchanged"
    (is (= 2 (count (:result (f/handle sema-kosmos
                                       {:op :hyle.search :args {:query "docuverse"}})))))
    (is (= 1 (count (:result (f/handle sema-kosmos
                                       {:op :hyle.search :args {:query "docuverse" :limit 1}})))))))

;; --- kb_similar's :limit/:threshold are TYPED, validated before any ranking -----
;; Row qitem-20261025164100. Measured at 2b5b6dc on a two-piece cosmos with
;; :vectors supplied: {:limit "2"} threw ClassCastException out of the branch,
;; {:limit 0}/{:limit -1} answered [] (indistinguishable from "no neighbours"),
;; {:limit 2.5} was accepted, and {:threshold "abc"} threw. The contract is
;; `search-limit`'s for the limit; the threshold is typed, not range-checked.

(deftest similar-limit-and-threshold-refuse-malformed-values-typed
  (letfn [(both
            ([opts kos v] (both opts kos v (topos "enfilade")))
            ([opts kos v t] (f/handle kos {:op :hyle.similar
                                           :args (merge {:topos t :vectors v} opts)})))
          (sim
            ([opts kos v] (sim opts kos v (topos "enfilade")))
            ([opts kos v t] (:result (both opts kos v t))))]
    (testing "a numeric STRING limit is accepted (JSON transports differ)"
      (let [r (both {:limit "2"} sema-kosmos sema-vecs)]
        (is (= :ok (:status r)) (pr-str r))
        (is (= [(topos "tumbler")] (mapv :topos (:result r))))))
    (testing "zero, negative, fractional and non-numeric limits are REFUSED"
      (doseq [lim [0 -1 2.5 "abc"]]
        (let [r (both {:limit lim} sema-kosmos sema-vecs)]
          (is (= :error (:status r)) (str "limit=" (pr-str lim) " -> " (pr-str r)))
          (is (= lim (get-in r [:cause :bad-limit])) (pr-str r)))))
    (testing "a non-numeric threshold is REFUSED, not thrown"
      (let [r (both {:threshold "abc"} sema-kosmos sema-vecs)]
        (is (= :error (:status r)) (pr-str r))
        (is (= "abc" (get-in r [:cause :bad-threshold])) (pr-str r))))
    (testing "a numeric-string threshold is accepted and behaves as the number"
      (let [vecs (assoc sema-vecs (topos "gamma") [1 1 0])
            kos  (c/admit sema-kosmos (topos "gamma")
                          {:kind :payload :payload "gamma content"
                           :demiourgos {:name "gabibbo"}})]
        (is (= [(topos "gamma")] (mapv :topos (sim {:threshold "0.5"} kos vecs))))
        (is (= (sim {:threshold 0.5} kos vecs) (sim {:threshold "0.5"} kos vecs))
            "the string spelling is the number's answer, byte-identical")))
    (testing "the default, limit 1 and a valid threshold are unchanged"
      (is (= 1 (count (sim {} sema-kosmos sema-vecs))))
      (is (= 1 (count (sim {:limit 1} sema-kosmos sema-vecs))))
      (is (= [:ok] (distinct (map (fn [opts] (:status (both opts sema-kosmos sema-vecs)))
                                  [{} {:limit 1} {:threshold 0.0}]))))
    (testing "the ANN path takes the SAME validation (before the leg branch)"
      (let [g (hnsw/build ann-vecs)
            at (topos "ann00")]
        (let [r (both {:ann g :limit "abc"} ann-kosmos ann-vecs at)]
          (is (= :error (:status r)) (pr-str r))
          (is (= "abc" (get-in r [:cause :bad-limit]))))
        (let [r (both {:ann g :threshold "abc"} ann-kosmos ann-vecs at)]
          (is (= :error (:status r)) (pr-str r))
          (is (= "abc" (get-in r [:cause :bad-threshold]))))
        (is (= :ok (:status (both {:ann g :limit 5} ann-kosmos ann-vecs at)))
            "a valid ANN call is untouched"))))))

;; --- render: a PRESENT non-arrangement is a refusal, not an empty document ---------

(deftest render-refuses-a-present-non-arrangement
  ;; af2a0a8 made an ABSENT address refuse {:not-found} because `[]` is an EMPTY
  ;; DOCUMENT — indistinguishable from a genuinely empty one. A PRESENT piece that
  ;; is not a :syntagma still got that old answer (measured at the wire 2026-10-25:
  ;; rendering a 216,000-char BLOCK answered [] with isError false at default AND at
  ;; max_bytes 1 AND at 5 MB, while kb_hyle_get on the same topos answered 432,136
  ;; chars). That is exactly the member most likely to be :size-omitted, so the
  ;; documented escape hatch — "render it on its own" — was false for it.
  (let [blk (topos "enfilade")
        r   (f/handle sema-kosmos {:op :syntagma.render :args {:topos blk}})]
    (testing "a non-arrangement is a TYPED refusal, not an empty document"
      (is (= :error (:status r)) (pr-str r))
      (is (= {:topos blk :kind :payload} (-> r :cause :not-an-arrangement))
          "and it names what the address IS, so a caller can route to kb_hyle_get"))
    (testing "an ABSENT address keeps its OWN cause — the two must not collapse"
      (let [r (f/handle sema-kosmos {:op :syntagma.render :args {:topos (topos "nessuno")}})]
        (is (= :error (:status r)))
        (is (contains? (:cause r) :not-found) (pr-str r))))))
