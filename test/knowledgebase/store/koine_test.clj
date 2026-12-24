(ns knowledgebase.store.koine-test
  "F2b: the local-file CosmosHandler registry — the network-free way to make
  `kb_resolve` exercisable. Hermetic: temp cosmos EDN files only, no network."
  (:require [clojure.java.io :as io]
            [clojure.test :refer [deftest is testing]]
            [knowledgebase.cosmos :as c]
            [knowledgebase.dispatch :as d]
            [knowledgebase.koine :as koine]
            [knowledgebase.store :as store]
            [knowledgebase.store.edn :as sedn]
            [knowledgebase.store.koine :as koine-store]
            [knowledgebase.topos :as topos])
  (:import (java.io File)))

(def ^:private key-id (topos/of "cosmos-key-a"))

(defn- piece [s] {:kind :payload :payload s :demiourgos {:name "ada"}})

(def ^:private remote-piece (piece "hello remote"))

(def ^:private t
  "The address `remote-piece` ACTUALLY lives at. NOT an invented digest: the
  resolver re-derives every fetched piece with `dispatch/topos-of` before
  admitting it, so a fixture that stubs a piece under a hand-picked address is
  the very lie the check refuses (`:topos-mismatch`)."
  (d/topos-of {} remote-piece))

(def ^:private absent (topos/of "not-there"))

(defn- temp-cosmos!
  "Writes `cosmos` to a fresh temp EDN file through the real EDN backend and
  returns its path."
  [cosmos]
  (let [f (File/createTempFile "kb-fed-" ".edn")]
    (.deleteOnExit f)
    (store/save! (sedn/edn-store (.getPath f)) cosmos)
    (.getPath f)))

(defn- remote-path []
  (temp-cosmos! (c/admit c/empty-cosmos t (piece "hello remote"))))

(defn- gref [k topos] (str "kosmos:" k ":" topos))

(deftest registry-boot-is-lazy-and-serve-command-is-opaque
  (let [bad (java.io.File/createTempFile "kb-koine-bad" ".edn")
        _   (spit bad "{this is not a cosmos")
        reg (koine-store/registry-from-config
              {key-id {:path (.getPath bad) :policy :allow-all
                       :serve ["kosmos-serve" key-id]}})
        h   (get reg key-id)]
    (is (some? h) "registry boot must not parse registered cosmos files")
    (is (= :allow-all (:name (koine/policy h))))
    (is (thrown? clojure.lang.ExceptionInfo
                 (koine/exists? h t)))
    (is (thrown? clojure.lang.ExceptionInfo
                 (koine-store/registry-from-config
                   {key-id {:path (.getPath bad) :serve ["kosmos-serve" ""]}})))))

(deftest handler-from-config-serves-a-cosmos-file
  (let [h (koine-store/handler-from-config key-id {:path (remote-path) :policy :allow-all})]
    (is (koine/exists? h t))
    (is (= (piece "hello remote") (koine/fetch h t)))
    (is (= :allow-all (:name (koine/policy h))))
    (is (false? (koine/exists? h absent)))
    (is (nil? (koine/fetch h absent)))))

(deftest handler-defaults-to-the-default-remote-policy
  (let [h (koine-store/handler-from-config key-id {:path (remote-path)})]
    (is (= :default (:name (koine/policy h))))))

(deftest registry-from-config-resolves-a-global-ref
  (let [reg (koine-store/registry-from-config {key-id {:path (remote-path) :policy :allow-all}})
        res (koine/resolve reg (gref key-id t) {})]
    (is (= :ok (:status res)))
    (is (= (piece "hello remote") (get-in res [:result :pieces t])))
    (is (= key-id (get-in res [:result :provenance t :from])))))

(deftest a-config-without-a-policy-denies-payload
  (let [reg (koine-store/registry-from-config {key-id {:path (remote-path)}})
        res (koine/resolve reg (gref key-id t) {})]
    (is (= :ok (:status res)))
    (is (not (contains? (get-in res [:result :pieces]) t)))
    (is (= :payload (get-in res [:result :refusals (gref key-id t)
                                 :cause :policy-denied :aspect])))))

(deftest registry-from-env-parses-an-inline-edn-map
  (let [raw (pr-str {key-id {:path (remote-path) :policy :allow-all}})
        reg (koine-store/registry-from-env raw)]
    (is (contains? reg key-id))
    (is (= :ok (:status (koine/resolve reg (gref key-id t) {}))))))

(deftest registry-from-env-accepts-a-file-path
  (let [cfg-file (File/createTempFile "kb-fed-config-" ".edn")]
    (.deleteOnExit cfg-file)
    (spit (.getPath cfg-file) (pr-str {key-id {:path (remote-path) :policy :allow-all}}))
    (let [reg (koine-store/registry-from-env (.getPath cfg-file))]
      (is (contains? reg key-id))
      (is (= :ok (:status (koine/resolve reg (gref key-id t) {})))))))

(deftest an-absent-env-var-yields-an-empty-registry
  (testing "every resolve then refuses as unknown-key-id"
    (is (= {} (koine-store/registry-from-env nil)))
    (is (= {} (koine-store/registry-from-env "")))
    (is (= {} (koine-store/registry-from-env "   ")))
    (let [res (koine/resolve (koine-store/registry-from-env nil) (gref key-id t) {})]
      (is (= :error (:status res)))
      (is (= :unknown-key-id (get-in res [:cause :unresolved-global-ref :reason]))))))

(deftest malformed-configuration-refuses-loudly
  (is (thrown? clojure.lang.ExceptionInfo (koine-store/registry-from-env "{not edn")))
  (is (thrown? clojure.lang.ExceptionInfo (koine-store/registry-from-env "[:not :a :map]")))
  (is (thrown? clojure.lang.ExceptionInfo
               (koine-store/handler-from-config key-id {:path (remote-path) :policy :bogus})))
  (is (thrown? clojure.lang.ExceptionInfo
               (koine-store/handler-from-config key-id {:policy :allow-all})))
  (is (thrown? clojure.lang.ExceptionInfo
               (koine-store/registry-from-config {"not-a-key-id" {:path (remote-path)}}))))

;; --- the trust axis is config data -------------------------------------------

(deftest trust-from-config-reads-the-per-peer-grant
  (is (= {key-id :untrusted}
         (koine-store/trust-from-config {key-id {:path "/x"}}))
      "the default is untrusted")
  (is (= {key-id :link}
         (koine-store/trust-from-config {key-id {:path "/x" :trust :link}})))
  (is (= {key-id :link}
         (koine-store/trust-from-config {key-id {:trust :link}}))
      "trust is read independently of the handler config")
  (is (thrown? clojure.lang.ExceptionInfo
               (koine-store/trust-from-config {key-id {:path "/x" :trust :bogus}}))
      "an unknown tier refuses loudly")
  (is (thrown? clojure.lang.ExceptionInfo
               (koine-store/trust-from-config {"not-a-key-id" {:trust :link}}))))

(deftest trust-from-env-reads-the-inline-config
  (let [raw (pr-str {key-id {:path (remote-path) :trust :link}})]
    (is (= {key-id :link} (koine-store/trust-from-env raw)))
    (is (= {key-id :untrusted} (koine-store/trust-from-env (pr-str {key-id {:path "x"}})))))
  (is (= {} (koine-store/trust-from-env nil)))
  (is (= {} (koine-store/trust-from-env ""))))

;; --- the host registry: precedence, the off switch, staleness ----------------

(def ^:private other-key-id (topos/of "cosmos-key-b"))

(defn- temp-dir
  "A fresh directory that exists for the life of the test."
  []
  (doto (File/createTempFile "kb-reg-" "")
    (.delete)
    (.mkdirs)
    (.deleteOnExit)))

(defn- write-file!
  [^File f content]
  (io/make-parents f)
  (spit f content)
  f)

(deftest host-registry-is-used-when-kb-koine-edn-is-unset
  (let [home (temp-dir)
        cfg  (write-file! (io/file home "cosmoi.edn")
                          (pr-str {key-id {:path (remote-path) :policy :allow-all}}))
        reg  (koine-store/registry-from-env {"KOSMOS_REGISTRY" (.getPath cfg)} home)]
    (is (contains? reg key-id))
    (is (= :ok (:status (koine/resolve reg (gref key-id t) {}))))))

(deftest explicit-kb-koine-edn-wins-over-the-host-registry
  (let [home     (temp-dir)
        host     (write-file! (io/file home "cosmoi.edn")
                              (pr-str {key-id {:path (remote-path)}}))
        explicit (pr-str {other-key-id {:path (remote-path) :policy :allow-all}})
        reg      (koine-store/registry-from-env {"KOSMOS_REGISTRY" (.getPath host)
                                                 "KB_KOINE_EDN" explicit} home)]
    (is (contains? reg other-key-id))
    (is (not (contains? reg key-id)))))

(deftest kosmos-registry-off-skips-the-conventional-file
  (let [home (temp-dir)]
    (write-file! (io/file home ".config/kosmos/cosmoi.edn")
                 (pr-str {key-id {:path (remote-path)}}))
    (doseq [v ["off" "false" "no" "0" "OFF"]]
      (is (= {} (koine-store/registry-from-env {"KOSMOS_REGISTRY" v} home))
          (str "KOSMOS_REGISTRY=" v " disables the conventional fallback")))))

(deftest the-conventional-xdg-registry-is-read
  (let [home (temp-dir)
        xdg  (temp-dir)]
    (write-file! (io/file xdg "kosmos/cosmoi.edn")
                 (pr-str {key-id {:path (remote-path)}}))
    (is (contains? (koine-store/registry-from-env {"XDG_CONFIG_HOME" (.getPath xdg)} home)
                   key-id))))

(deftest the-conventional-home-registry-is-read
  (let [home (temp-dir)]
    (write-file! (io/file home ".config/kosmos/cosmoi.edn")
                 (pr-str {key-id {:path (remote-path)}}))
    (is (contains? (koine-store/registry-from-env {} home) key-id))))

(deftest a-malformed-host-registry-throws-naming-the-file
  (let [home (temp-dir)
        f    (write-file! (io/file home ".config/kosmos/cosmoi.edn") "{not edn")]
    (is (thrown-with-msg? clojure.lang.ExceptionInfo
                          (re-pattern (java.util.regex.Pattern/quote (.getPath f)))
                          (koine-store/registry-from-env {} home)))
    (is (thrown-with-msg? clojure.lang.ExceptionInfo
                          (re-pattern (java.util.regex.Pattern/quote (.getPath f)))
                          (koine-store/registry-from-env
                           {"KOSMOS_REGISTRY" (.getPath f)} home)))))

(deftest a-stale-registry-entry-refuses-typed-and-the-healthy-entry-still-resolves
  (let [missing "/nonexistent/kb-stale-registry.edn"
        reg (koine-store/registry-from-config
             {key-id       {:path (remote-path) :policy :allow-all}
              other-key-id {:path missing}})
        ok  (koine/resolve reg (gref key-id t) {})
        bad (koine/resolve reg (gref other-key-id absent) {})]
    (is (= :ok (:status ok)))
    (is (= :error (:status bad)))
    (is (= {:key-id other-key-id :path missing :missing true}
           (get-in bad [:cause :stale-registry-entry])))
    (is (= other-key-id (get-in (koine-store/stale-entries reg) [other-key-id :key-id])))))

(deftest a-stale-peer-reached-through-a-link-is-typed-in-the-report-refusals
  (let [missing "/nonexistent/kb-stale-registry.edn"
        remote  (-> (c/admit c/empty-cosmos t remote-piece)
                    (c/link t (gref other-key-id absent)))
        reg     (koine-store/registry-from-config
                 {key-id       {:path (temp-cosmos! remote) :policy :allow-all}
                  other-key-id {:path missing}})
        res     (koine/resolve reg (gref key-id t) {})]
    (is (= :ok (:status res)))
    (is (= {:key-id other-key-id :path missing :missing true}
           (get-in res [:result :refusals (gref other-key-id absent)
                        :cause :stale-registry-entry])))))
