(ns ekdosis-methexis-demo
  "Evidence for docs/research/ekdosis-methexis-semantics.md.

  Question under test: the documentation says a methexis participant 'sees the
  correction' when a source is corrected. A correction of immutable hyle mints
  a NEW topos (an ekdosis fork), so the claim can only hold if something
  follows the fork at render time. This script runs the whole story on a fresh
  in-memory cosmos through the real write surface (knowledgebase.demiourgia)
  and the real read surface (knowledgebase.facade) and prints what actually
  happens, including the out-link / span / nested-syntagma / syntagma-fork
  cases.

  Run:
    clojure -M -e \"(load-file \\\"scripts/ekdosis_methexis_demo.clj\\\") ((resolve 'ekdosis-methexis-demo/-main))\"

  Nothing here mutates the repo or writes to disk: the cosmos is a value."
  (:require [knowledgebase.cosmos :as c]
            [knowledgebase.demiourgia :as dem]
            [knowledgebase.dispatch :as d]
            [knowledgebase.facade :as f]
            [knowledgebase.ref :as ref]
            [knowledgebase.span :as span]
            [knowledgebase.syntagma :as sy]
            [knowledgebase.topos :as topos]))

;; --- tiny printing helpers ----------------------------------------------------

(defn- sec [t] (println (str "\n=== " t " ===")))
(defn- kv  [k v] (println (format "  %-34s %s" (str k ":") (pr-str v))))

(defn- wop
  "Write op through demiourgia; throws on error so a broken story is loud."
  [kosmos op args]
  (let [{:keys [status result kosmos cause]} (dem/handle kosmos {:op op :args args})]
    (when (not= :ok status)
      (throw (ex-info (str "write op failed: " op) cause)))
    [kosmos result]))

(defn- rop
  "Read op through the facade (same code path as the MCP reads)."
  [kosmos op args]
  (let [{:keys [status result cause]} (f/handle kosmos {:op op :args args})]
    (when (not= :ok status)
      (throw (ex-info (str "read op failed: " op) cause)))
    result))

(defn- payload-of [kosmos t] (:payload (c/hyle-at kosmos t)))

(def ^:private source-text
  "A first draft of one paragraph.")

(def ^:private corrected-text
  "The corrected paragraph. Same author, same kind, DIFFERENT bytes.")

;; --- the story ----------------------------------------------------------------

(defn -main []
  (println "ekdosis / methexis semantics — observed behaviour, fresh in-memory cosmos")

  ;; ---- 1. admit a source piece ----------------------------------------------
  (sec "1. admit source S")
  (let [[k1 {:keys [topos]}] (wop c/empty-cosmos
                                  :hyle.admit
                                  {:piece {:kind :payload
                                           :payload source-text
                                           :demiourgos {:name "anna"}}})
        S topos]
    (kv "S topos" S)
    (kv "S payload" (payload-of k1 S))
    (kv "S :ekdosis (birth? no)" (:ekdosis (c/hyle-at k1 S)))

    ;; ---- 2. transclude S into a document ------------------------------------
    (sec "2. transclude S into document D")
    (let [[k2 {:keys [methexis-topos]}] (wop k1 :methexis.transclude {:source S})
          M methexis-topos
          [k3 {:keys [topos]}] (wop k2 :syntagma.compose
                                    {:title "Documento" :demiourgos "bruno" :refs [M]})
          D topos
          render0 (rop k3 :syntagma.render {:topos D})]
      (kv "methexis M topos" M)
      (kv "M piece (no payload, only :source)" (c/hyle-at k3 M))
      (kv "D topos" D)
      (kv "D sequence" (sy/sequence-of k3 D))
      (kv "render(D) ref" (mapv :ref render0))
      (kv "render(D) payload" (mapv #(get-in % [:piece :payload]) render0))
      (kv "correction visible? (corrected-text rendered?)"
          (some #(= corrected-text (get-in % [:piece :payload])) render0))
      (kv "cite(D) row" (rop k3 :syntagma.cite {:topos D}))

      ;; ---- 3. correct the source: fork S -> S' ------------------------------
      (sec "3. fork S -> S' with corrected text (the only way to 'correct' hyle)")
      (let [[k4 fk] (wop k3 :ekdosis.fork
                         {:parent S
                          :piece {:kind :payload
                                  :payload corrected-text
                                  :demiourgos {:name "anna"}}})
            S' (:child fk)]
        (kv "S' topos" S')
        (kv "S' payload" (payload-of k4 S'))
        (kv "fork result" fk)
        (kv "S payload (untouched)" (payload-of k4 S))
        (kv "alternatives-of(S)" (rop k4 :ekdosis.alternatives {:topos S}))
        (kv "parent-of(S')" (c/parent-of k4 S'))
        (kv "alternatives-of(M) — the participant" (rop k4 :ekdosis.alternatives {:topos M}))
        (kv "alternatives-of(D) — the document" (rop k4 :ekdosis.alternatives {:topos D}))
        (kv "methexis.resolve(M).source (still OLD)" (:source (rop k4 :methexis.resolve {:topos M})))

        ;; ---- 4. re-render the document ---------------------------------------
        (sec "4. re-render D after the correction")
        (let [render1 (rop k4 :syntagma.render {:topos D})]
          (kv "render(D) ref" (mapv :ref render1))
          (kv "render(D) payload" (mapv #(get-in % [:piece :payload]) render1))
          (kv "correction visible?" (some #(= corrected-text (get-in % [:piece :payload])) render1))
          (kv "render entry keys" (mapv #(vec (keys %)) render1))
          (kv "cite(D) row after fork" (rop k4 :syntagma.cite {:topos D}))
          (kv "staleness field anywhere in render?"
              (boolean (re-find #"stale|newer|latest|alternativ" (pr-str render1)))))

        ;; ---- 5. is there a ref form that is not an exact topos? ---------------
        (sec "5. ref grammar (knowledgebase.ref) — every ref is an exact address")
        (doseq [r [S (str "kosmos:" (apply str (repeat 64 "a")) ":" S) (str S "@0.5") "Documento" "Documento@bruno"]]
          (kv (str "ref/parse " (pr-str r)) (ref/parse r)))
        (kv "name->address binder :hyle.lookup by=syntagma"
            (rop k4 :hyle.lookup {:by "syntagma" :title "Documento" :demiourgos "bruno"}))
        (kv "same lookup for a lineage name -> nil?"
            (rop k4 :hyle.lookup {:by "syntagma" :title "Documento (latest)" :demiourgos "bruno"}))

        ;; ---- 6. re-pointing: a NEW participation in S' ------------------------
        (sec "6. explicit re-pointing: a new participation in S'")
        (let [[k5 {:keys [methexis-topos]}] (wop k4 :methexis.transclude {:source S'})
              M' methexis-topos
              ;; re-point by EDITING D: the edit mints an EDITION at its own
              ;; address (derived from D) — D keeps its own arrangement
              [k6 e1] (sy/append-to k5 D M')
              render2 (rop k6 :syntagma.render {:topos e1})
              ;; ...and a clean document that only ever held the new ref
              [k6b {:keys [topos]}] (wop k6 :syntagma.compose
                                        {:title "Documento corretto" :demiourgos "bruno"
                                         :refs [M']})
              D2 topos
              render3 (rop k6b :syntagma.render {:topos D2})
              render-old (rop k4 :syntagma.render {:topos D})]
          (kv "M' = methexis(S') topos" M')
          (kv "M' != M" (not= M' M))
          (kv "D topos (stable address = the origin)" D)
          (kv "edited arrangement topos (edition of D)" e1)
          (kv "edited arrangement == D?" (= e1 D))
          (kv "edited arrangement sequence" (sy/sequence-of k6 e1))
          (kv "D sequence after the edit (origin, untouched)" (sy/sequence-of k6 D))
          (kv "render(edition) payloads (old ref still there too)"
              (mapv #(get-in % [:piece :payload]) render2))
          (kv "correction visible in the edition?" (some #(= corrected-text (get-in % [:piece :payload])) render2))
          (kv "render(D2 = [M'] only) payloads" (mapv #(get-in % [:piece :payload]) render3))
          (kv "correction visible in D2?" (some #(= corrected-text (get-in % [:piece :payload])) render3))
          (kv "render(D) in k4 (old cosmos value) still old"
              (mapv #(get-in % [:piece :payload]) render-old))

          ;; ---- 7. out-link when its target is forked --------------------------
          (sec "7. out-link D -> S when S is forked")
          (let [[k7 _] (wop k6 :links.link {:from D :to S})]
            (kv "links-from(D)" (vec (c/links-from k7 D)))
            (kv "backlinks-of(S)" (vec (c/backlinks-of k7 S)))
            (kv "backlinks-of(S') — no propagation" (vec (c/backlinks-of k7 S')))
            (kv "links-from(S') — no child->parent edge" (vec (c/links-from k7 S')))
            (kv "parent-of(S') is the only S'->S edge" (c/parent-of k7 S')))

          ;; ---- 8. an EXTENT of a source that is then forked --------------------
          ;; An address is not a piece (RULED 2026-10-16): the relation names its
          ;; source and its extent, and the extent's bytes are read from the source.
          (sec "8. an extent of S, when S is forked")
          (let [[k8 r8] (wop k6 :methexis.transclude {:source (str S "@0.21")})
                T (:methexis-topos r8)
                [k9 r9] (wop k8 :methexis.transclude {:source (str S' "@0.21")})
                T' (:methexis-topos r9)]
            (kv "relation T = relation(S@0.21) topos" T)
            (kv "the extent's bytes (EDITION 1)" (span/span-text k9 S 0 21))
            (kv "relation T' = relation(S'@0.21) topos" T')
            (kv "T == T'?" (= T T'))
            (kv "the extent's bytes (EDITION 2)" (span/span-text k9 S' 0 21))
            (kv "the relation is ONE piece per extent, held where it is used"
                (vec (c/relations-of k9 S)))
            (kv "holders of the extent of S" (vec (c/holders-of k9 T))))

          ;; ---- 9. nested syntagma ref ----------------------------------------
          (sec "9. nested syntagma ref when the leaf is forked")
          (let [[k10 {:keys [topos]}] (wop k6 :syntagma.compose
                                            {:title "Interno" :demiourgos "bruno" :refs [M]})
                inner topos
                [k11 {:keys [topos]}] (wop k10 :syntagma.compose
                                             {:title "Esterno" :demiourgos "bruno" :refs [inner]})
                outer topos
                render3 (rop k11 :syntagma.render {:topos outer})]
            (kv "outer render payloads (nested)"
                (mapv #(get-in % [:piece :rendered 0 :piece :payload]) render3))
            (kv "correction visible in nested render?"
                (boolean (re-find (re-pattern (java.util.regex.Pattern/quote corrected-text))
                                  (pr-str render3)))))

          ;; ---- 10. fork of a SYNTAGMA ----------------------------------------
          (sec "10. fork of a syntagma (as opposed to hyle)")
          (let [doc-piece (c/hyle-at k6b D2)
                ;; :arrangement names the place a piece LIVES, so a forked
                ;; child must not inherit its parent's — the derived child
                ;; topos below is its own arrangement
                edited (-> doc-piece
                           (assoc :sequence (conj (vec (:sequence doc-piece)) S))
                           (dissoc :arrangement))
                [k12 fk2] (wop k6b :ekdosis.fork {:parent D2 :piece edited})]
            (kv "no explicit :child-topos -> derived child" (:child fk2))
            (kv "derived child == parent D2?" (= D2 (:child fk2)))
            (kv "derived child = arrangement|D2|sequence?"
                (= (:child fk2) (sy/arrangement-topos D2 (:sequence edited))))
            (kv "alternatives-of(D2)" (:alternatives fk2))
            (kv "parent-of(child)" (c/parent-of k12 (:child fk2)))
            (kv "D2 sequence after the fork (untouched)" (sy/sequence-of k12 D2)))
          ;; a child that is not an arrangement at all cannot be derived: the old
          ;; recipe digested title+maker and landed on the parent's own address
          (kv "fork with a non-arrangement child"
              (:cause (dem/handle k6b {:op :ekdosis.fork
                                       :args {:parent D2
                                              :piece {:kind :payload :payload "variante"}}})))
          (let [explicit (topos/of "syntagma|bruno|Documento corretto (variante)")
                [k13 fk3] (wop k6b :ekdosis.fork
                               {:parent D2
                                :child-topos explicit
                                :piece (assoc (c/hyle-at k6b D2) :title "Documento corretto (variante)")})]
            (kv "explicit child-topos fork: child" (:child fk3))
            (kv "alternatives-of(D2)" (:alternatives fk3))
            (kv "parent-of(child)" (c/parent-of k13 explicit))
            (kv "lookup by title+maker still finds the PARENT"
                (rop k13 :hyle.lookup {:by "syntagma" :title "Documento corretto" :demiourgos "bruno"}))
            (kv "child reachable by title+maker only because title differs"
                (rop k13 :hyle.lookup {:by "syntagma" :title "Documento corretto (variante)"
                                       :demiourgos "bruno"})))

          ;; ---- 11. re-compose same title: refusal, not silent replacement ------
          (sec "11. re-compose the same title+maker (collision policy)")
          (let [resp (dem/handle k6b {:op :syntagma.compose
                                      :args {:title "Documento corretto" :demiourgos "bruno"
                                             :refs [M]}})]
            (kv "changed sequence, no :edition-of -> status" (:status resp))
            (kv "changed sequence, no :edition-of -> cause" (:cause resp))
            (kv "D2 sequence (untouched)" (sy/sequence-of k6b D2)))
          ;; the same sequence is idempotent: same address, same cosmos value
          (let [[k15 {:keys [topos idempotent]}] (wop k6b :syntagma.compose
                                                      {:title "Documento corretto" :demiourgos "bruno"
                                                       :refs [M']})]
            (kv "same sequence -> topos" topos)
            (kv "same sequence -> D2?" (= topos D2))
            (kv "idempotent?" idempotent)
            (kv "cosmos value unchanged (identical?)" (identical? k6b k15)))
          ;; an edit is explicit: :edition-of mints an edition at its own address
          (let [[k16 {:keys [topos edition-of]}] (wop k6b :syntagma.compose
                                                      {:title "Documento corretto" :demiourgos "bruno"
                                                       :refs [M] :edition-of D2})]
            (kv "edition topos (derived from D2, not D2)" topos)
            (kv "topos == D2?" (= topos D2))
            (kv "edition-of" edition-of)
            (kv "alternatives-of(D2)" (rop k16 :ekdosis.alternatives {:topos D2}))
            (kv "D2 sequence (origin, untouched)" (sy/sequence-of k16 D2))

            ;; ---- 12. lineage reads: a diverged source has two leaves ----------
            (sec "12. lineage reads: a source forked twice (divergence)")
            (let [[kA {:keys [topos]}] (wop k16 :hyle.admit
                                          {:piece {:kind :payload
                                                   :payload "A source with two divergent corrections."
                                                   :demiourgos {:name "anna"}}})
                  S  topos
                  [kB f2] (wop kA :ekdosis.fork
                               {:parent S
                                :piece {:kind :payload :payload "Correction A."
                                        :demiourgos {:name "anna"}}})
                  S2 (:child f2)
                  [kC f3] (wop kB :ekdosis.fork
                               {:parent S
                                :piece {:kind :payload :payload "Correction B."
                                        :demiourgos {:name "anna"}}})
                  S3 (:child f3)]
              (kv "S topos (fresh source, exactly two children)" S)
              (kv "S2 topos" S2)
              (kv "S3 topos" S3)
              (kv "lineage-leaves(S) (topos-sorted, TWO)" (c/lineage-leaves kC S))
              (kv "lineage-summary(S)" (c/lineage-summary kC S))
              (kv ":ekdosis.lineage read (facade)" (rop kC :ekdosis.lineage {:topos S}))
              (kv "lineage-leaves(S2) (non-divergent: ONE leaf)" (c/lineage-leaves kC S2))

              ;; ---- 13. adopting without naming a leaf is refused -------------
              (sec "13. adopt without a leaf -> ambiguous-lineage")
              (let [[kD {:keys [methexis-topos]}] (wop kC :methexis.transclude {:source S})
                    M methexis-topos
                    [kD2 {:keys [topos]}] (wop kD :syntagma.compose
                                               {:title "Adozione (divergenza)"
                                                :demiourgos "bruno" :refs [M]})
                    D topos
                    refuse (dem/handle kD2 {:op :syntagma.adopt
                                            :args {:doc D :position 0 :latest true
                                                   :why "adopt the newest correction"}})]
                (kv "M = methexis(S) topos" M)
                (kv "D sequence (holds the OLD participation M)" (sy/sequence-of kD2 D))
                (kv "adopt :latest refusal status" (:status refuse))
                (kv "adopt :latest refusal cause" (:cause refuse))

                ;; ---- 14. the recorded adoption -----------------------------
                (sec "14. adopt WITH :leaf S3 -> a recorded, explicit re-pin")
                (let [resp (dem/handle kD2 {:op :syntagma.adopt
                                            :args {:doc D :position 0 :latest true :leaf S3
                                                   :why "adopt correction B"
                                                   :demiourgos "bruno"}})
                      r (:result resp)
                      kAd (:kosmos resp)
                      rec (:record r)
                      edited (:edition r)]
                  (kv "adopt status" (:status resp))
                  (kv "adopt result (full)" r)
                  (kv "edition arrangement topos" edited)
                  (kv "edition renders payloads (corrected bytes)"
                      (mapv #(get-in % [:piece :payload])
                            (rop kAd :syntagma.render {:topos edited})))
                  (kv "position 0 of the edition now holds (the NEW participation)"
                      (first (sy/sequence-of kAd edited)))
                  (kv "expected methexis-topos(S3)" (c/methexis-topos S3))
                  (kv "participation == methexis-topos(S3)?"
                      (= (first (sy/sequence-of kAd edited)) (c/methexis-topos S3)))
                  (kv "ORIGIN D still renders the OLD bytes"
                      (mapv #(get-in % [:piece :payload])
                            (rop kAd :syntagma.render {:topos D})))

                  ;; ---- 15. the record is reachable; history is intact --------
                  (sec "15. the :adoption record is reachable and history is intact")
                  (kv "backlinks-of(D) contains the record?"
                      (contains? (set (c/backlinks-of kAd D)) rec))
                  (let [rec-piece (c/hyle-at kAd rec)]
                    (kv "record topos" rec)
                    (kv "record :kind" (:kind rec-piece))
                    (kv "record rendered (d/render -> payload)" (d/render kAd rec-piece))
                    (kv "record :adopts map" (:adopts rec-piece)))
                  (kv "render(D) in the PRE-fork cosmos value (old bytes)"
                      (mapv #(get-in % [:piece :payload])
                            (rop kD2 :syntagma.render {:topos D})))
                  (let [exp (second (wop kAd :cosmos.export {:root D}))]
                    (kv "kb_share/export count from D" (:count exp))
                    (kv "record rides the document's subgraph?"
                        (boolean (re-find (re-pattern (java.util.regex.Pattern/quote rec))
                                          (str (:edn exp))))))))))
            )

        (println "\nDone. Cosmos values are immutable: every step above is a new value."))))

  (shutdown-agents))
