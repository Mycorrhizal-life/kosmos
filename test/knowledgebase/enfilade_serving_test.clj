(ns knowledgebase.enfilade-serving-test
  "E3: gated serving — enfilade artifacts refresh at boot, windowed
   materialization reconstructs real cosmos values, read parity holds,
   kb_stats surfaces probe keys. Gate OFF = today's behavior byte-for-byte."
  (:require [clojure.edn :as edn]
            [cheshire.core :as json]
            [clojure.test :refer [deftest is]]
            [knowledgebase.cosmos :as c]
            [knowledgebase.demiourgia :as dem]
            [knowledgebase.dispatch :as d]
            [knowledgebase.enfilade :as en]
            [knowledgebase.mcp :as mcp]
            [knowledgebase.store :as store]
            [knowledgebase.store.edn :as edn-store]
            [knowledgebase.store.enfilade :as se]
            [knowledgebase.topos :as topos])
  (:import (java.io File)
           (java.nio.file Files)))

(def ^:private tmpdir
  #(str (Files/createTempDirectory %
                                  (make-array java.nio.file.attribute.FileAttribute 0))))

(def ^:private piece-rows
  (for [i (range 3)]
    (let [piece {:kind      :payload
                 :payload   (str "serving fixture piece " i)
                 :demiourgos {:name (if (even? i) "ada" "bob")}}]
      {:topos (d/topos-of {} piece)
       :piece piece})))

(defn- base-cosmos []
  (reduce (fn [k {:keys [topos piece]}] (c/admit k topos piece))
          c/empty-cosmos
          piece-rows))

(defn- fixture
  [enfilade?]
  (let [dir   (tmpdir "kb-e3")
        cpath (str dir "/cosmos.edn")]
    (store/save! (edn-store/edn-store cpath) (base-cosmos))
    {:ref    (atom (mcp/build-state {:cosmos-path cpath
                                     :enfilade   enfilade?}))
     :cpath  cpath
     :topoi  (mapv :topos piece-rows)}))

(defn- rpc
  [ref id name args]
  (json/parse-string
   (mcp/handle-line ref
                    (json/generate-string
                     {"jsonrpc" "2.0" "id" id "method" "tools/call"
                      "params" {"name" name "arguments" args}}))
   true))

(defn- body-of [res]
  (edn/read-string (-> res :result :content first :text)))

(def ^:private dir-for #(str % ".enfilade"))

(deftest gate-off-creates-no-artifacts
  (let [{:keys [cpath]} (fixture false)]
    (is (false? (.exists (File. (dir-for cpath))))
        "gate off = no derived directory, byte-identical behavior")))

(deftest gate-on-boot-refreshes-artifacts
  (let [{:keys [cpath topoi]} (fixture true)]
    (is (.exists (File. (dir-for cpath))) "artifacts created at boot")
    (let [loaded (se/load-dir cpath)]
      (is (= (count topoi) (en/count-pieces (:tree loaded)))))))

(deftest windowed-materialization-reconstructs-real-pieces
  (let [{:keys [cpath topoi]} (fixture true)
        w (se/materialize-window cpath topoi)]
    (is (= 3 (count (:hyle w))))
    (doseq [{:keys [topos piece]} piece-rows]
      (is (= piece (c/hyle-at w topos))
          "pieces reconstruct deep-equal, provenance included"))
    ;; the window IS an ordinary cosmos: pure core functions work on it
    (is (= (sort (mapv str topoi))
           (sort (mapv str (c/topoi w)))))))

(deftest empty-window-is-an-honest-empty-cosmos
  (let [{:keys [cpath]} (fixture true)]
    (is (zero? (count (:hyle (se/materialize-window cpath [])))))))

(deftest read-parity-between-gate-modes
  (let [{:keys [ref cpath topoi]} (fixture true)
        ref-off (atom (mcp/build-state {:cosmos-path cpath}))
        [t1 _t2 _t3] topoi
        g-on    (rpc ref 1 "kb_hyle_get" {"topos" t1})
        g-off   (rpc ref-off 2 "kb_hyle_get" {"topos" t1})
        p-on    (rpc ref 3 "kb_page" {"n" 10})
        p-off   (rpc ref-off 4 "kb_page" {"n" 10})]
    (is (= (-> g-off :result :content) (-> g-on :result :content))
        "hyle_get parity: bytes identical across gate")
    (is (= (body-of p-off) (body-of p-on)) "page parity")))

(deftest kb-stats-carries-enfilade-probe-keys
  (let [{:keys [ref]} (fixture true)]
    (let [stats (body-of (rpc ref 5 "kb_stats" {}))]
      (is (contains? stats :enfilade-blocks))
      (is (pos? (:enfilade-blocks stats))))))

(deftest the-metadata-only-boot-answers-the-relations-inverse
  ;; The windowed cosmos holds no payloads, so a read that needs structure has to
  ;; name what it must materialize. `kb_spans` answers the transclusion relation's
  ;; inverse (extents + holders), so the window must carry the RELATION pieces of
  ;; the source AND the arrangements holding them — not the old span pieces.
  (let [dir  (tmpdir "kb-e3-spans")
        cpath (str dir "/cosmos.edn")
        src-piece {:kind :payload :payload "The enfilade is a tree."
                   :demiourgos {:name "ada"}}
        src  (d/topos-of {} src-piece)
        m    (-> (base-cosmos)
                 (c/admit src src-piece)
                 (c/methexis src 4 8))
        composed (dem/handle m {:op :syntagma.compose
                                :args {:title "Quote" :demiourgos "ada"
                                       :refs [(c/methexis-topos src 4 8)]}})
        _    (is (= :ok (:status composed)))
        k    (:kosmos composed)
        doc  (-> composed :result :topos)]
    (store/save! (edn-store/edn-store cpath) k)
    (let [ref (atom (mcp/build-state {:cosmos-path cpath :enfilade true}))
          res (rpc ref 1 "kb_spans" {"topos" src})
          body (body-of res)]
      (is (false? (-> res :result :isError)))
      (let [row (first (:spans body))]
        (is (= {:source src :off 4 :len 8 :holders [doc]} (dissoc row :holder-docs))
            "extents and holders survive a metadata-only boot")
        (is (= [{:topos doc :title "Quote" :uri nil}] (:holder-docs row))
            "…and the holder as a reader can follow it (F13)")))))
