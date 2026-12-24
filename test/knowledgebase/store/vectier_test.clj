(ns knowledgebase.store.vectier-test
  "E5-central: the VectorTier seam. Hermetic: temp roots and temp cosmos files
  only. Pins the properties the director named as acceptance criteria — the
  seam is a VALUE, the sidecar shrinks to index metadata, legacy sidecars still
  read, a deleted tier loses nothing durable, and a shared tier never leaks
  another cosmos's topoi into a boot (D1)."
  (:require [cheshire.core :as json]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.test :refer [deftest is testing]]
            [knowledgebase.cosmos :as c]
            [knowledgebase.dispatch :as d]
            [knowledgebase.embedding :as embedding]
            [knowledgebase.mcp :as mcp]
            [knowledgebase.store :as store]
            [knowledgebase.store.edn :as sedn]
            [knowledgebase.store.session :as session]
            [knowledgebase.store.vectier :as vt]
            [knowledgebase.topos :as topos])
  (:import (java.io File)
           (java.nio.file Files)
           (java.nio.file.attribute FileAttribute)))

(defn- temp-dir []
  (str (Files/createTempDirectory "kb-vectier" (make-array FileAttribute 0))))

(defn- piece [s] {:kind :payload :payload s :demiourgos {:name "ada"}})

(defn- cosmos-file!
  "Writes `pieces` to a temp cosmos through the EDN backend; returns the path."
  [& pieces]
  (let [f (File/createTempFile "kb-vectier-cosmos" ".edn")]
    (.deleteOnExit f)
    (store/save! (sedn/edn-store (.getPath f))
                 (reduce (fn [k p] (c/admit k (d/topos-of {} p) p))
                         c/empty-cosmos pieces))
    (.getPath f)))

(defn- model-of [ref] (get-in @ref [:noema :model]))

;; --- root selection -----------------------------------------------------------

(deftest the-tier-root-follows-the-layered-precedence
  (testing "KB_VECTOR_STORE wins over XDG and home"
    (is (= "/explicit"
           (vt/default-root {"KB_VECTOR_STORE" "/explicit"
                             "XDG_CACHE_HOME"  "/xdg"} "/home/u"))))
  (testing "XDG_CACHE_HOME > ~/.cache"
    (is (= "/xdg/kosmos/vectors"
           (vt/default-root {"XDG_CACHE_HOME" "/xdg"} "/home/u"))))
  (testing "home is the last conventional level"
    (is (= "/home/u/.cache/kosmos/vectors"
           (vt/default-root {} "/home/u"))))
  (testing "no home and no override means NO root (the memory tier)"
    (is (nil? (vt/default-root {} nil))))
  (testing "from-env: memory is an explicit spelling; no root is memory too"
    (is (= :memory (vt/kind (vt/from-env {"KB_VECTOR_STORE" "memory"} "/home/u"))))
    (is (= :memory (vt/kind (vt/from-env {} nil))))
    (is (= :file (vt/kind (vt/from-env {"KB_VECTOR_STORE" (temp-dir)} "/home/u"))))))

;; --- the seam itself ----------------------------------------------------------

(deftest a-memory-tier-is-a-real-tier
  (let [t  (vt/memory-tier)
        va [1.0 0.0]
        vb [0.0 1.0]]
    (is (false? (vt/durable? t)))
    (is (= 2 (vt/put-vectors! t "m1" {"a" va "b" vb})))
    (is (zero? (vt/put-vectors! t "m1" {"a" va})) "same bytes = no-op")
    (is (thrown? clojure.lang.ExceptionInfo
                 (vt/put-vectors! t "m1" {"a" [9.0 9.0]}))
        "a CHANGED value is a redefinition: append-only, so it refuses")
    (is (= 2 (vt/vector-count t "m1")))
    (is (= {"a" va} (vt/get-vectors t "m1" ["a" "missing"]))
        "reads are restricted to the requested topoi")
    (is (= {} (vt/get-vectors t "m2" ["a"]))
        "model ids never bleed into one another")))

(deftest a-file-tier-is-durable-and-model-scoped
  (let [root (temp-dir)
        t    (vt/file-tier root)
        va   [1.0 2.0 3.0]]
    (is (true? (vt/durable? t)))
    (is (= 1 (vt/put-vectors! t "model-a" {"t1" va})))
    (is (= 0 (vt/put-vectors! t "model-a" {"t1" va})) "idempotent")
    (is (= {"t1" va} (vt/get-vectors t "model-a" ["t1" "t2"])))
    (is (= {} (vt/get-vectors t "model-b" ["t1"]))
        "a different model is a different namespace")
    (is (= 1 (vt/vector-count t "model-a")))
    (is (zero? (vt/vector-count t "model-b")))
    (testing "a CHANGED value under an existing topos is refused (append-only)"
      (is (thrown? clojure.lang.ExceptionInfo
                   (vt/put-vectors! t "model-a" {"t1" [9.0 9.0]})))
      (is (= {"t1" va} (vt/get-vectors t "model-a" ["t1"]))
          "the old bytes are untouched"))
    (testing "a second append CONTINUES the active segment"
      (is (= 2 (vt/put-vectors! t "model-a" {"t2" [4.0 5.0 6.0]
                                               "t3" [7.0 8.0 9.0]})))
      (is (= {"t1" va
              "t2" [4.0 5.0 6.0]
              "t3" [7.0 8.0 9.0]}
             (vt/get-vectors t "model-a" ["t1" "t2" "t3"]))
          "every appended vector reads back at its own bytes"))
    (testing "a torn tail is invisible, not repaired by hand"
      (let [segs (vec (.listFiles (io/file root "vecstore")))
            seg  (first (filter #(re-find #"seg-0" (.getName ^File %))
                                (apply concat (map #(.listFiles ^File %)
                                                   (filter #(.isDirectory ^File %) segs)))))]
        (when seg
          (with-open [o (io/output-stream seg :append true)]
            (.write o (byte-array [1 2 3 4 5])))
          (is (= {"t1" va} (vt/get-vectors t "model-a" ["t1"]))
              "the committed count still governs"))))))

;; --- the boot: D1 + legacy sidecars + the deleted tier ------------------------

(deftest a-boot-loads-only-the-served-cosmos-topoi-from-a-shared-tier
  (let [pa   (piece "alpha piece") pb (piece "beta piece")
        ta   (d/topos-of {} pa)      tb (d/topos-of {} pb)
        root (temp-dir)
        tier (vt/file-tier root)
        a    (cosmos-file! pa)]
    ;; learn the session model id from a boot, then seed the tier with TWO
    ;; cosmos's vectors (a shared, central tier)
    (let [m (model-of (atom (mcp/build-state {:cosmos-path a :vector-tier tier})))]
      (vt/put-vectors! tier m {ta [1.0 0.0] tb [0.0 1.0]})
      (let [ref (atom (mcp/build-state {:cosmos-path a :vector-tier tier}))
            vs  (get-in @ref [:noema :vectors m])]
        (is (contains? vs ta) "A's own vector is loaded")
        (is (not (contains? vs tb))
            "D1: B's vector is NOT loaded into A's search — the tier shares storage, never membership")
        (is (= :file (vt/kind (get-in @ref [:noema :tier])))
            "the state holds the tier as a VALUE")))))

(deftest a-legacy-sidecar-still-reads
  (let [a  (cosmos-file! (piece "legacy"))
        m  (model-of (atom (mcp/build-state {:cosmos-path a})))
        ta (d/topos-of {} (piece "legacy"))
        sc (str a ".noema.edn")]
    ;; a format-2 envelope, vectors included (the pre-tier shape)
    (spit sc (pr-str {:format 2 :vectors {m {ta [0.5 0.5]}} :ann nil}))
    (let [ref (atom (mcp/build-state {:cosmos-path a}))]
      (is (= [0.5 0.5] (get-in @ref [:noema :vectors m ta]))
          "legacy vectors still boot and are usable"))))

(deftest a-format-3-sidecar-carries-index-metadata-not-vectors
  (let [root (temp-dir)
        a    (cosmos-file! (piece "alpha"))
        ta   (d/topos-of {} (piece "alpha"))
        tier (vt/file-tier root)
        ref  (atom (mcp/build-state {:cosmos-path a :vector-tier tier}))
        m    (model-of ref)]
    (vt/put-vectors! tier m {ta [1.0 0.0]})
    (swap! ref (fn [st]
                 (-> st
                     (assoc-in [:noema :vectors m] {ta [1.0 0.0]})
                     (assoc-in [:noema :ann] {:graph {:m 12 :efc 96 :dim 2}
                                              :model m}))))
    (session/persist-sidecar! @ref)
    (let [env (edn/read-string (slurp (str a ".noema.edn")))]
      (is (= 3 (:format env)))
      (is (not (contains? env :vectors)) "the vectors live in the TIER, not the file")
      (is (contains? env :models) "the model ids are recorded")
      (is (map? (:ann env)) "the ANN index rides")
      (is (= {ta [1.0 0.0]} (vt/get-vectors tier m [ta])))
      (testing "and it reads back through the storage layer"
        (let [side (sedn/restore-sidecar (str a ".noema.edn"))]
          (is (= 3 (:format side)))
          (is (= {} (:vectors side)))
          (is (map? (:ann side))))))))

(deftest a-bare-model-legacy-sidecar-still-reads
  (let [a  (cosmos-file! (piece "bare"))
        m  (model-of (atom (mcp/build-state {:cosmos-path a})))
        ta (d/topos-of {} (piece "bare"))]
    ;; the PRE-R1 shape: {model-id {topos vector}} with NO envelope keys
    (spit (str a ".noema.edn") (pr-str {m {ta [0.25 0.75]}}))
    (let [ref (atom (mcp/build-state {:cosmos-path a}))]
      (is (= [0.25 0.75] (get-in @ref [:noema :vectors m ta]))
          "a bare-model file still boots its vectors"))))

(deftest a-barrier-flushes-a-cosmos-vector-onto-a-shared-tier
  ;; V2: the flush guard must be per-TOPOS, not a global count — another
  ;; cosmos's vectors under the same model must not make this cosmos's legacy
  ;; vector look "already covered".
  (let [root (temp-dir)
        tier (vt/file-tier root)
        a    (cosmos-file! (piece "alpha"))
        ta   (d/topos-of {} (piece "alpha"))
        ref  (atom (mcp/build-state {:cosmos-path a :vector-tier tier}))
        m    (model-of ref)]
    ;; ten vectors under the SAME model, belonging to some other cosmos
    (vt/put-vectors! tier m
                     (into {} (for [i (range 10)]
                                [(topos/of (str "other-" i)) [1.0 0.0]])))
    ;; A's legacy format-2 sidecar carries its ONE vector
    (spit (str a ".noema.edn") (pr-str {:format 2 :vectors {m {ta [0.0 1.0]}} :ann nil}))
    (let [ref2 (atom (mcp/build-state {:cosmos-path a :vector-tier tier}))]
      (session/persist-sidecar! @ref2)
      (is (= [0.0 1.0] (get-in (vt/get-vectors tier m [ta]) [ta]))
          "the barrier flushed the cosmos's vector although the tier count was larger")
      (let [ref3 (atom (mcp/build-state {:cosmos-path a :vector-tier tier}))]
        (is (= [0.0 1.0] (get-in @ref3 [:noema :vectors m ta]))
            "and a restart still loads it")))))

(deftest a-chunked-fill-survives-a-restart-with-every-vector
  ;; V1 on the PRODUCTION path: ensure-vectors! appends one *embed-chunk-size*
  ;; chunk at a time, and a format-3 sidecar keeps no copy. Twenty pieces cross
  ;; two chunks; before the fix the second chunk started a new segment file at
  ;; byte 0 while recording carried offsets, so a restart loaded 16 of 20.
  (let [root  (temp-dir)
        tier  (vt/file-tier root)
        pieces (mapv #(piece (str "chunk piece " %)) (range 20))
        a     (apply cosmos-file! pieces)
        fake  (fn [texts]
                (mapv (fn [t] [(double (count t)) 1.0]) texts))
        boot  (fn [] (atom (update (mcp/build-state {:cosmos-path a :vector-tier tier})
                                   :noema assoc :embedder fake)))
        ref   (boot)
        _     (mcp/handle-line ref (json/generate-string
                                    {:jsonrpc "2.0" :id 1 :method "tools/call"
                                     :params {:name "kb_embed" :arguments {}}}))
        m     (model-of ref)
        n1    (count (get-in @ref [:noema :vectors m]))]
    (is (= 20 n1) "the fill embedded every piece")
    (session/persist-sidecar! @ref)
    (let [ref2 (boot)
          m2   (model-of ref2)
          vs   (get-in @ref2 [:noema :vectors m2])]
      (is (= 20 (count vs))
          "a restart loads EVERY appended vector, not just the first chunk"))))

(deftest a-barrier-refuses-a-changed-vector-on-a-durable-tier
  ;; V3-barrier: the barrier used to offer the tier only MISSING topoi, so a
  ;; topos present with CHANGED bytes was never offered and the refusal never
  ;; fired: the sidecar recorded the new digest while the tier kept the old
  ;; bytes. The state's tier snapshot is stale here (boot saw no vector), so the
  ;; barrier offers the WHOLE map and `put-vectors!` compares the bytes — throw.
  (let [root (temp-dir)
        tier (vt/file-tier root)
        a    (cosmos-file! (piece "alpha"))
        ta   (d/topos-of {} (piece "alpha"))
        ref  (atom (mcp/build-state {:cosmos-path a :vector-tier tier}))
        m    (model-of ref)]
    (vt/put-vectors! tier m {ta [0.0 1.0]})
    (swap! ref assoc-in [:noema :vectors m] {ta [1.0 0.0]})
    (is (thrown-with-msg? clojure.lang.ExceptionInfo
                          #"append-only|redefinition"
                          (session/persist-sidecar! @ref))
        "the barrier refuses a present-but-changed vector")
    (is (= [0.0 1.0] (get-in (vt/get-vectors tier m [ta]) [ta]))
        "the tier keeps the old bytes")))

(deftest a-barrier-with-an-unchanged-cache-is-silent
  (let [root (temp-dir)
        tier (vt/file-tier root)
        a    (cosmos-file! (piece "alpha"))
        ta   (d/topos-of {} (piece "alpha"))
        ref  (atom (mcp/build-state {:cosmos-path a :vector-tier tier}))
        m    (model-of ref)]
    (vt/put-vectors! tier m {ta [0.0 1.0]})
    ;; a FRESH boot loads the vector and records the snapshot: nothing to flush
    (let [ref2 (atom (mcp/build-state {:cosmos-path a :vector-tier tier}))
          m2   (model-of ref2)]
      (is (= [0.0 1.0] (get-in @ref2 [:noema :vectors m2 ta])))
      (session/persist-sidecar! @ref2)
      (is (= [0.0 1.0] (get-in (vt/get-vectors tier m2 [ta]) [ta]))))))

(deftest a-state-without-a-snapshot-still-detects-a-changed-value
  ;; the safe net for a mutation that bypasses every fill (tests, future code):
  ;; no snapshot => offer the whole map => the bytes decide.
  (let [root (temp-dir)
        tier (vt/file-tier root)
        a    (cosmos-file! (piece "alpha"))
        ta   (d/topos-of {} (piece "alpha"))
        ref  (atom (mcp/build-state {:cosmos-path a :vector-tier tier}))
        m    (model-of ref)]
    (vt/put-vectors! tier m {ta [0.0 1.0]})
    (swap! ref assoc-in [:noema :vectors m] {ta [1.0 0.0]})
    (swap! ref update :noema dissoc :tier-snapshot)
    (is (thrown-with-msg? clojure.lang.ExceptionInfo
                          #"append-only|redefinition"
                          (session/persist-sidecar! @ref)))))

(deftest deleting-the-vector-root-loses-nothing-durable-and-a-refill-restores-it
  (let [root (temp-dir)
        a    (cosmos-file! (piece "alpha"))
        ta   (d/topos-of {} (piece "alpha"))
        tier (vt/file-tier root)
        ref  (atom (mcp/build-state {:cosmos-path a :vector-tier tier}))
        m    (model-of ref)]
    (vt/put-vectors! tier m {ta [1.0 0.0]})
    (let [vs (get-in @(atom (mcp/build-state {:cosmos-path a :vector-tier tier}))
                     [:noema :vectors m])]
      (is (contains? vs ta) "seeded"))
    ;; DELETE the whole derived root: the cosmos is still the record of truth
    (doseq [f (reverse (file-seq (io/file root)))] (.delete ^File f))
    (let [ref2 (atom (mcp/build-state {:cosmos-path a :vector-tier (vt/file-tier root)}))]
      (is (empty? (get-in @ref2 [:noema :vectors (model-of ref2)]))
          "no vectors, no crash — the tier is derived data")
      (is (some? (store/verify-cosmos! (:cosmos @ref2)))
          "the COSMOS still verifies: nothing durable was in the tier"))
    (testing "a refill puts them back"
      (vt/put-vectors! (vt/file-tier root) m {ta [1.0 0.0]})
      (let [ref3 (atom (mcp/build-state {:cosmos-path a :vector-tier (vt/file-tier root)}))]
        (is (= [1.0 0.0] (get-in @ref3 [:noema :vectors m ta])))))))

(deftest the-ann-index-key-commits-to-model-vectors-and-params
  (let [a   (cosmos-file! (piece "alpha"))
        ta  (d/topos-of {} (piece "alpha"))
        ref (atom (mcp/build-state {:cosmos-path a :vector-tier (vt/memory-tier)}))
        m   (model-of ref)]
    (swap! ref assoc-in [:noema :vectors m] {ta [1.0 0.0]})
    (let [r1 (#'mcp/ensure-ann! ref {ta [1.0 0.0]} m)
          s1 (get-in @ref [:noema :ann])]
      (is (= :build (:action (:sync r1))))
      (is (some? (:index-key s1)) "a fresh graph records what it depends on")
      (testing "an unchanged cache reuses it (the fast path is silent: no sync)"
        (let [g (:graph s1)
              r (#'mcp/ensure-ann! ref {ta [1.0 0.0]} m)]
          (is (nil? (:sync r)))
          (is (identical? g (:graph r)))))
      (testing "a CHANGED vector value under the same topos forces a rebuild"
        ;; NO key-clearing: the PERSISTED-SHAPE key must carry the commitment
        (is (some? (:index-key (get-in @ref [:noema :ann]))))
        (let [r2 (#'mcp/ensure-ann! ref {ta [0.0 1.0]} m)]
          (is (contains? #{:build :rebuild} (:action (:sync r2))))
          (is (= [0.0 1.0] (get-in @ref [:noema :ann :graph :vectors ta])))))
      (testing "a params mismatch (a different graph shape) also rebuilds"
        (let [s2  (get-in @ref [:noema :ann])
              bad (assoc-in s2 [:index-key :params :m] 999)]
          (swap! ref assoc-in [:noema :ann] bad)
          (let [r (#'mcp/ensure-ann! ref {ta [0.0 1.0]} m)]
            (is (contains? #{:build :rebuild} (:action (:sync r)))
                "a params mismatch cannot reuse the graph")
            (is (= 12 (get-in @ref [:noema :ann :graph :m]))
                "the rebuilt graph carries the CURRENT params")))))))
