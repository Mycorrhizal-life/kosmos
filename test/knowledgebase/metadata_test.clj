(ns knowledgebase.metadata-test
  "E6: metadata-only boot. The base cosmos is NOT in RAM - reads serve from
  spine metadata + links artifact + materialized windows, and results are
  PARITY-equal to the same reads in full-cosmos mode. Writes are honestly
  refused. The facade stays pure; every window is an ordinary cosmos value."
  (:require [clojure.test :refer [deftest is]]
            [knowledgebase.cosmos :as c]
            [knowledgebase.dispatch :as d]
            [knowledgebase.mcp :as mcp]
            [knowledgebase.store :as store]
            [knowledgebase.store.edn :as stedn]
            [knowledgebase.store.enfilade :as se]
            [knowledgebase.topos :as topos])
  (:import (java.nio.file Files)))

(def ^:private tmpdir
  #(str (Files/createTempDirectory %
                                  (make-array java.nio.file.attribute.FileAttribute 0))))

(def ^:private piece
  {:kind    :note
   :payload "transclusion is the same content knowably in more than one place"
   :demiourgos {:name "ada"}})

(def ^:private fixture
  (fn []
    (let [pa  (assoc piece :payload "alpha payload about enfilades")
          pb  (assoc piece :payload "beta payload about zippers"
                       :demiourgos {:name "bob"})
          a   (d/topos-of {} pa)
          b   (d/topos-of {} pb)
          pd  {:kind :syntagma :payload "doc"
               :demiourgos {:name "ada"}
               :sequence [a b]}
          doc (d/topos-of {} pd)
          k   (-> c/empty-cosmos
                  (c/admit a pa)
                  (c/admit b pb)
                  (c/admit doc pd)
                  (c/link a b)
                  (as-> kk (c/methexis kk a)))]
      {:cosmos k :a a :b b :doc doc :mx (c/methexis-topos a)})))

(defn- fresh-states
  "Builds artifacts (the enfilade gate path), then boots TWO refs over the
  same path: full mode and metadata mode. The BASE EDN is written first, from
  the same cosmos: without it full mode restores an empty universe (and boot
  would rebuild the artifacts from that empty value), so the parity assertions
  would compare two empty reads."
  []
  (let [{:keys [cosmos] :as fx} (fixture)
        path (str (tmpdir "kb-e6") "/cosmos.edn")]
    (store/save! (stedn/edn-store path) cosmos)
    (se/build-from-cosmos! path cosmos)
    {:fx   fx
     :path path
     :full (atom (mcp/build-state {:cosmos-path path :enfilade true}))
     :meta (atom (mcp/build-state {:cosmos-path path :enfilade "metadata"}))}))

(require '[clojure.string :as cstr]
         '[cheshire.core :as json])

(defn- call
  "kb_* tool invocation through the shared handler entry."
  [ref name args]
  (let [resp (json/parse-string
              (mcp/handle-line ref (json/generate-string
                                    {"jsonrpc" "2.0" "id" 1
                                     "method"  "tools/call"
                                     "params"  {"name" name "arguments" args}}))
              true)]
    resp))

(require '[clojure.edn :as cedn])

(defn- payload
  "The EDN payload of a tools/call response."
  [resp]
  (cedn/read-string (get-in resp [:result :content 0 :text])))

(deftest metadata-boot-serves-parity-reads
  (let [{:keys [fx full meta]} (fresh-states)
        _     (is (= :metadata (get-in @meta [:enfilade :mode]))
                    "metadata mode engaged")
        _     (is (= c/empty-cosmos (:cosmos @meta)))]
    ;; hyle.get parity
    (is (= (call full "kb_hyle_get" {"topos" (:a fx)})
           (call meta "kb_hyle_get" {"topos" (:a fx)}))
        "windowed hyle.get equals full-cosmos hyle.get")
    ;; render parity (transitive syntagma + methexis)
    (is (= (call full "kb_syntagma_render" {"topos" (:doc fx)})
           (call meta "kb_syntagma_render" {"topos" (:doc fx)}))
        "render closure over window equals full render")
    (is (= (call full "kb_syntagma_render" {"topos" (:mx fx)})
           (call meta "kb_syntagma_render" {"topos" (:mx fx)}))
        "methexis renders through its origin in both modes")
    ;; links parity
    (is (= (call full "kb_links_from" {"topos" (:a fx)})
           (call meta "kb_links_from" {"topos" (:a fx)}))
        "links-from from artifact equals full")
    ;; stats parity (counts, kinds, arcs)
    (is (= (call full "kb_stats" {})
           (call meta "kb_stats" {}))
        "stats from spine + links artifact equals full")
    ;; by-author parity
    (is (= (call full "kb_by_author" {"name" "ada"})
           (call meta "kb_by_author" {"name" "ada"}))
        "by-author from spine metadata equals full")
    ;; lookup parity
    (is (= (call full "kb_lookup" {"by" "syntagma" "title" "e6-doc" "demiourgos" "ada"})
           (call meta "kb_lookup" {"by" "syntagma" "title" "e6-doc" "demiourgos" "ada"}))
        "deterministic binding identical in both modes")
    ;; page parity
    (is (= (call full "kb_page" {"n" 10})
           (call meta "kb_page" {"n" 10}))
        "page window equals full page")))

(deftest metadata-boot-serves-link-parity
  ;; ADJACENCY is structural metadata: the links artifact carries it, so a
  ;; metadata-only boot must answer with the real neighbourhood. This pinned
  ;; a bug where the ops were served from a single-piece window (no link
  ;; index) and returned [] for a piece that HAS links.
  (let [{:keys [fx full meta]} (fresh-states)
        a (:a fx)
        b (:b fx)]
    (is (seq (payload (call meta "kb_links_from" {"topos" a})))
        "metadata mode reports the real adjacency, not an empty window")
    (is (= (call full "kb_links_from" {"topos" a})
           (call meta "kb_links_from" {"topos" a}))
        "links-from parity (a is linked to b)")
    (is (= (call full "kb_links_backlinks" {"topos" b})
           (call meta "kb_links_backlinks" {"topos" b}))
        "backlinks parity (b is pointed at by a)")
    (is (= [b] (payload (call meta "kb_links_from" {"topos" a})))
        "and the target is exactly the linked piece")
    (is (= [a] (payload (call meta "kb_links_backlinks" {"topos" b}))))))

(deftest metadata-search-hydrates-snippets
  (let [{:keys [fx full meta]} (fresh-states)]
    (is (= (call full "kb_search" {"query" "zippers"})
           (call meta "kb_search" {"query" "zippers"}))
        "lexical search with block-hydrated snippets equals full")))

(deftest metadata-write-promotes-to-full-mode
  ;; E7: the FIRST write materializes the universe from blocks and the
  ;; session becomes a normal full-cosmos session. No window cosmos is ever
  ;; snapshot-flushed; the write lands durably through the store.
  (let [{:keys [fx meta path]} (fresh-states)]
    (let [resp (call meta "kb_admit" {"piece" {:kind :note :payload "promotion probe"}
                                      "demiourgos" "eve"})
          text (-> resp :result :content first :text)]
      (is (false? (get-in resp [:result :isError])) "promotion write succeeds")
      (is (= :full (get-in @meta [:enfilade :mode])) "session promoted to full mode")
      (is (some? (:cosmos @meta)) "cosmos now materialized in RAM")
      ;; the new piece is immediately discoverable through the normal path
      (let [found (payload (call meta "kb_search" {"query" "promotion probe" "limit" 5}))
            hits  (if (map? found) (:hits found) found)]
        (is (pos? (count hits)) "written piece is searchable after promotion"))
      ;; durability: the write reached the store (restart sees it)
      (let [full' (atom (mcp/build-state {:cosmos-path path}))]
        (let [found2 (payload (call full' "kb_search" {"query" "promotion probe" "limit" 5}))
              hits2  (if (map? found2) (:hits found2) found2)]
          (is (pos? (count hits2)) "promoted write survives restart"))))))
