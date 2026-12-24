(ns knowledgebase.cosmoscli-test
  "The `cosmos` CLI: the I/O contract, the leg rule, the launcher and the
  alias. Boots real (tiny) cosmos files; no server, no network."
  (:require [cheshire.core :as json]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [knowledgebase.cosmos :as c]
            [knowledgebase.dispatch :as d]
            [knowledgebase.identity :as identity]
            [knowledgebase.koine :as koine]
            [knowledgebase.store.enfilade :as senf]
            [knowledgebase.transport.cosmoscli :as cli])
  (:import (java.io File)
           (java.nio.file Files LinkOption)
           (java.nio.file.attribute PosixFilePermission)
           (java.security KeyPairGenerator)
           (java.util Base64)))

(defn- tmp-file [suffix]
  (let [f (File/createTempFile "cosmoscli-test" suffix)]
    (.deleteOnExit f)
    f))

(defn- empty-cosmos-path []
  (let [f (tmp-file ".edn")]
    (spit f (pr-str c/empty-cosmos))
    (.getPath f)))

(defn- corrupt-cosmos-path
  "A cosmos whose stored key is not its own content address."
  []
  (let [f (tmp-file ".edn")]
    (spit f (pr-str {:hyle {"deadbeef" {:kind "block" :payload "x"}}
                     :links {} :syntagmata {}}))
    (.getPath f)))

;; --- the I/O contract ---------------------------------------------------------

(deftest machine-output-is-exactly-one-document
  (let [path (empty-cosmos-path)]
    (testing "--edn puts ONE EDN document on stdout and nothing else"
      (let [{:keys [exit out err]} (cli/run ["stats" "--edn"] {:cosmos path})]
        (is (zero? exit))
        (is (= 1 (count (remove str/blank? (str/split-lines out)))))
        (is (map? (edn/read-string out)))
        (is (contains? (edn/read-string out) :topos) "the stats payload itself")
        (is (not (re-find #"WARNING|refused" out)) "diagnostics never ride stdout")))
    (testing "and diagnostics stay on stderr"
      (let [{:keys [out err]} (cli/run ["verify" "--no-verify" "--edn"] {:cosmos path})]
        (is (map? (edn/read-string out)))
        (is (re-find #"skipped" err))))
    (testing "--json puts ONE JSON document on stdout"
      (let [{:keys [exit out]} (cli/run ["stats" "--json"] {:cosmos path})]
        (is (zero? exit))
        (is (= 1 (count (remove str/blank? (str/split-lines out)))))
        (is (map? (json/parse-string out true)))))
    (testing "a human report goes to stdout with no machine flag"
      (let [{:keys [exit out]} (cli/run ["stats"] {:cosmos path})]
        (is (zero? exit))
        (is (re-find #"hyle" out))))))

(deftest exit-codes-are-the-table
  (let [path (empty-cosmos-path)]
    (testing "2 — usage"
      (is (= 2 (:exit (cli/run ["nonsense-verb"] {:cosmos path}))))
      (is (= 2 (:exit (cli/run [] {:cosmos path}))))
      (is (= 2 (:exit (cli/run ["stats" "--bogus"] {:cosmos path})))) )
    (testing "0 — an operation that succeeds"
      (is (zero? (:exit (cli/run ["verify"] {:cosmos path})))))
    (testing "1 — an operation that fails"
      (is (= 1 (:exit (cli/run ["get" "not-a-topos-anywhere"] {:cosmos path})))))
    (testing "4 — a store/integrity refusal"
      (is (= 4 (:exit (cli/run ["verify"] {:cosmos (corrupt-cosmos-path)}))))
      (let [bad (tmp-file ".edn")]
        (spit bad "this is not EDN at all")
        (is (= 4 (:exit (cli/run ["stats"] {:cosmos (.getPath bad)})))
            "a malformed store is a store refusal, not an unexplained 1")))))

(deftest verify-refuses-a-missing-store
  ;; `verify` answers "is the store at this path sound?" — "there is no store
  ;; there" is not a yes. It is a STORE refusal (exit 4), not a usage typo and
  ;; not a silent success a script would read as "the store is fine".
  (let [f    (tmp-file ".edn")
        _    (.delete f)
        path (.getPath f)
        {:keys [exit err]} (cli/run ["verify"] {:cosmos path})]
    (is (= 4 exit) "a missing store must not exit 0")
    (is (re-find #"no-store-at-path" (str err)))
    (is (str/includes? (str err) path) "the refusal names the path")))

(deftest a-named-store-that-is-absent-is-the-create-state-and-SAYS-so
  ;; An absent path is deliberate — it is the state a new store is created from
  ;; (docs/cosmoscli.md), so the exit code stays 0: refusing would forbid the
  ;; `stats`-then-`admit` pattern on a fresh path. But the fact must not be
  ;; SILENT: a typo'd path and a fresh path are the same input, and the verb
  ;; answers from the empty cosmos with nothing on stderr.
  (let [f    (tmp-file ".edn")
        _    (.delete f)
        path (.getPath f)]
    (testing "absent: exit 0, one document on stdout, a note naming the path on stderr"
      (let [{:keys [exit out err]} (cli/run ["stats" "--edn"] {:cosmos path})]
        (is (zero? exit) "the create-state stays legal")
        (is (seq out) "stdout is still exactly the one document")
        (is (str/includes? err "no store at")
            "the operator named a store and it is not there")
        (is (str/includes? err path) "the note names the path")))
    (testing "present: silent — a note that always fires is a note nobody reads"
      (let [{:keys [exit err]} (cli/run ["stats" "--edn"] {:cosmos (empty-cosmos-path)})]
        (is (zero? exit))
        (is (= "" err))))))

(deftest no-verify-boots-loudly-and-says-what-it-skipped
  (let [path (empty-cosmos-path)
        {:keys [exit out err]} (cli/run ["verify" "--no-verify"] {:cosmos path})]
    (is (zero? exit))
    (is (re-find #"UNVERIFIED|not verified" (str out)))
    (is (re-find #"skipped" (str err)))
    (is (re-find #"pieces" (str err))))
  (testing "the opt-out actually SKIPS the check (a corrupt store boots)"
    (let [{:keys [exit err]} (cli/run ["verify" "--no-verify"]
                                      {:cosmos (corrupt-cosmos-path)})]
      (is (zero? exit) "with --no-verify the mismatch is not raised")
      (is (re-find #"skipped verification of 1 pieces" err)))))

;; --- the leg rule -------------------------------------------------------------

(deftest semantic-is-chosen-when-a-bundled-model-resolves
  (is (= :semantic (cli/pick-leg {:models {"bge-small-en-v1.5@abc"
                                           {:labels [:bundled :onnxruntime]}}} {})))
  (is (= :lexical (cli/pick-leg {:models {}} {})))
  (is (= :lexical (cli/pick-leg {:models {"nomic-embed-text@unpinned"
                                          {:runtime :ollama}}} {}))
      "an Ollama-only deployment has no in-process model")
  (testing "an explicit --mode always wins and is reported as the leg that ran"
    (is (= :lexical (cli/pick-leg {:models {"bge@x" {:labels [:bundled]}}}
                                  {:mode "lexical"})))
    (is (= :semantic (cli/pick-leg {:models {}} {:mode "semantic"})))))

;; --- resolve (koine) — the two modes are not the same class of call --------------

;; a key-id is a CosmosId — a 64-hex fingerprint, not a label (the grammar refuses
;; anything else as `:invalid-ref`). Derived, so no literal digest is invented here.
(def ^:private remote-key (d/topos-of {} {:kind :block :payload "peerA identity"}))
(def ^:private remote-piece {:kind :block :payload "a remote koine piece"
                             :demiourgos {:name "peer/key"}})
(def ^:private remote-topos (d/topos-of {} remote-piece))

(defn- koine-registry
  "One local peer store — an in-memory handler, so no file and no network."
  []
  {remote-key (koine/mem-handler (c/admit c/empty-cosmos remote-topos remote-piece)
                                 {:key-id remote-key :policy koine/allow-all-policy})})

(defn- gref [topos] (str "kosmos:" remote-key ":" topos))

(defn- principal-table
  "A configured principal — what turns an unsigned WRITE into a typed refusal."
  []
  (let [k    (.generateKeyPair (KeyPairGenerator/getInstance "Ed25519"))
        spec (str "ed25519:"
                  (.encodeToString (Base64/getUrlEncoder) (.getEncoded (.getPublic k))))]
    (identity/parse-principals {"ada" {:kind :operator :key spec}})))

(deftest resolve-report-only-is-a-read
  (let [path   (empty-cosmos-path)
        before (slurp path)
        {:keys [exit out err]} (cli/run ["resolve" (gref remote-topos) "--edn"]
                                        {:cosmos path :koine-registry (koine-registry)})
        doc    (edn/read-string out)]
    (is (zero? exit) (str "a report-only resolve succeeds: " err))
    (is (= :report-only (:mode doc)) "the machine document says which mode ran")
    (is (contains? (:pieces doc) remote-topos) "the resolved piece, at its bare topos")
    (is (= remote-key (get-in doc [:provenance remote-topos :from])))
    (is (= 1 (get-in doc [:stats :fetches])))
    (is (not (contains? doc :materialized)))
    (is (= before (slurp path)) "report-only never writes the served store"))
  (testing "the human report names the mode, the topos and the stats"
    (let [{:keys [exit out]} (cli/run ["resolve" (gref remote-topos)]
                                      {:cosmos (empty-cosmos-path)
                                       :koine-registry (koine-registry)})]
      (is (zero? exit))
      (is (re-find #"report-only" out))
      (is (str/includes? out remote-topos))
      (is (re-find #"fetches" out)))))

(deftest resolve-refusals-are-typed-and-visible
  (testing "an unknown key id is the serve-side typed refusal, exit 1"
    (let [{:keys [exit out err]} (cli/run ["resolve" (gref remote-topos) "--edn"]
                                          ;; `off` = an EMPTY registry. The host's
                                          ;; user-global registry is another
                                          ;; process's state and must not decide
                                          ;; this test.
                                          {:cosmos (empty-cosmos-path)
                                           :env {"KOSMOS_REGISTRY" "off"}})
          doc (edn/read-string out)]
      (is (= 1 exit) "not a gate cause: the operation failed")
      ;; the CAUSE is `:unresolved-global-ref` and its `:reason` carries the
      ;; typed distinction (`koine.clj`'s queue: `:unknown-key-id` | `:absent`)
      (is (= :unknown-key-id (get-in doc [:cause :unresolved-global-ref :reason])))
      (is (re-find #"kb_resolve refused" (str err)) "a refusal is never a blank line")
      (is (re-find #"unknown-key-id" (str err)))))
  (testing "a malformed ref refuses rather than resolving nothing"
    (let [{:keys [exit out]} (cli/run ["resolve" "not-a-global-ref" "--edn"]
                                      {:cosmos (empty-cosmos-path)
                                       :env {"KOSMOS_REGISTRY" "off"}})]
      (is (= 1 exit))
      (is (contains? (:cause (edn/read-string out)) :invalid-ref))))
  (testing "a missing argument is usage, exit 2"
    (is (= 2 (:exit (cli/run ["resolve"]
                             {:cosmos (empty-cosmos-path)
                              :env {"KOSMOS_REGISTRY" "off"}}))))))

(deftest resolve-materialize-is-the-write-path
  (let [path (empty-cosmos-path)
        {:keys [exit out err]} (cli/run ["resolve" (gref remote-topos) "--materialize" "--edn"]
                                        {:cosmos path :koine-registry (koine-registry)})
        doc  (edn/read-string out)
        kept (edn/read-string (slurp path))]
    (is (zero? exit) (str "the dev path (no principals) materializes: " err))
    (is (= :materialize (:mode doc)))
    (is (= 1 (get-in doc [:materialized :admitted])))
    (is (some? (get-in kept [:hyle remote-topos]))
        "the admitted piece reached the STORE, not just the session")))

(deftest resolve-materialize-goes-through-the-gate
  ;; Report-only is a read; --materialize is a WRITE, so with a principal
  ;; configured an unsigned one is `:unauthenticated` — exit 3, never a partial
  ;; window and never exit 0.
  (let [path (empty-cosmos-path)
        {:keys [exit out err]} (cli/run ["resolve" (gref remote-topos) "--materialize" "--edn"]
                                        {:cosmos path
                                         :koine-registry (koine-registry)
                                         :principals (principal-table)})]
    (is (= 3 exit) "a gate refusal has its own exit code")
    (is (re-find #"unauthenticated" (str out (str err))))))

;; --- init / the user-global registry ------------------------------------------

(defn- temp-dir []
  (let [d (Files/createTempDirectory "cosmos-init" (make-array java.nio.file.attribute.FileAttribute 0))]
    (.deleteOnExit (.toFile d))
    (str d)))

(defn- perm-set [path]
  (Files/getPosixFilePermissions (.toPath (io/file path)) (make-array LinkOption 0)))

(defn- entry-of [reg-path key-id]
  (get (edn/read-string (slurp reg-path)) (str key-id)))

(defn- init! [dir reg-path & extra]
  (cli/run (into ["init" dir "--edn"] extra)
           {:env {"KOSMOS_REGISTRY" reg-path}}))

(deftest init-mints-a-per-cosmos-key-and-registers-it
  (let [dir      (temp-dir)
        reg-path (str (temp-dir) "/cosmoi.edn")
        {:keys [exit out err]} (init! dir reg-path)
        doc      (edn/read-string out)
        store    (str dir "/cosmos.edn")
        identity (str dir "/.kosmos/identity.edn")
        pub      (str dir "/.kosmos/identity.pub")]
    (is (zero? exit) (str "init succeeds: " err))
    (is (= store (:path doc)))
    (is (= reg-path (:registry doc)))
    (is (true? (:created doc)))
    (is (re-matches #"[0-9a-f]{64}" (:key-id doc)))
    (testing "the store is an EDN cosmos"
      (is (.exists (io/file store)))
      (is (map? (edn/read-string (slurp store)))))
    (testing "the identity is a 0600 key in the format operator-key reads, and the
              public spec derives the SAME CosmosId"
      (is (.exists (io/file identity)))
      (is (= #{PosixFilePermission/OWNER_READ PosixFilePermission/OWNER_WRITE}
             (perm-set identity)))
      (let [spec (str/trim (slurp pub))]
        (is (str/starts-with? spec "ed25519:"))
        (is (= (:key-id doc) (identity/key-id-of "ed25519" (subs spec (count "ed25519:")))))))
    (testing "the HUMAN report ends with the registry path and the entry count"
      (let [{:keys [out]} (cli/run ["init" dir] {:env {"KOSMOS_REGISTRY" reg-path}})]
        (is (str/includes? out reg-path))
        (is (re-find #"1 entr" out))))
    (testing "the registry is a 0600 EDN map with the decided entry shape"
      (is (= #{PosixFilePermission/OWNER_READ PosixFilePermission/OWNER_WRITE}
             (perm-set reg-path)))
      (let [e (entry-of reg-path (:key-id doc))]
        (is (= (.getAbsolutePath (io/file dir)) (.getParent (.getAbsoluteFile (io/file (:path e))))))
        (is (= :default (:policy e)))
        (is (= :untrusted (:trust e)))
        (is (= (.getName (io/file dir)) (:name e)))
        (is (string? (:initialized e)))))))

(deftest init-is-idempotent-and-force-is-the-only-re-initialization
  (let [dir      (temp-dir)
        reg-path (str (temp-dir) "/cosmoi.edn")
        first-   (edn/read-string (:out (init! dir reg-path)))
        before   (slurp reg-path)
        second-  (edn/read-string (:out (init! dir reg-path)))]
    (testing "a second run prints the same key and path, created false, and changes nothing"
      (is (= (:key-id first-) (:key-id second-)))
      (is (= (:path first-) (:path second-)))
      (is (false? (:created second-)))
      (is (= before (slurp reg-path))))
    (testing "--force re-initializes: a NEW key, and the report says what it overwrote"
      (let [forced (edn/read-string (:out (init! dir reg-path "--force")))]
        (is (true? (:created forced)))
        (is (not= (:key-id first-) (:key-id forced)))
        (is (some #{(:path forced)} (:overwrote forced))
            "the report names the store it reset")
        (is (nil? (entry-of reg-path (:key-id first-)))
            "the stale entry for the old key is gone")
        (is (some? (entry-of reg-path (:key-id forced)))))))
  (testing "a store that exists in an uninitialized directory is refused without --force"
    (let [dir (temp-dir)
          _   (spit (str dir "/cosmos.edn") (pr-str c/empty-cosmos))
          r   (init! dir (str (temp-dir) "/cosmoi.edn"))]
      (is (= 1 (:exit r)))
      (is (re-find #"store-exists" (str (:err r)))))))

(deftest registry-list-show-remove
  (let [dir      (temp-dir)
        reg-path (str (temp-dir) "/cosmoi.edn")
        {:keys [out]} (init! dir reg-path)
        kid      (:key-id (edn/read-string out))
        env      {:env {"KOSMOS_REGISTRY" reg-path}}]
    (testing "list returns the map verbatim"
      (let [{:keys [exit out]} (cli/run ["registry" "list" "--edn"] env)
            m (edn/read-string out)]
        (is (zero? exit))
        (is (= #{kid} (set (keys m))))))
    (testing "bare `registry` lists too — count, path, and the row"
      (let [{:keys [exit out]} (cli/run ["registry"] env)]
        (is (zero? exit))
        (is (re-find #"1 entr" out) "the count is stated, not left to be counted")
        (is (str/includes? out reg-path) "the path the registry was read from")
        (is (str/includes? out kid))))
    (testing "an EMPTY registry says so rather than printing a blank screen"
      (let [fresh (str (temp-dir) "/cosmoi.edn")
            {:keys [exit out]} (cli/run ["registry"] {:env {"KOSMOS_REGISTRY" fresh}})]
        (is (zero? exit))
        (is (re-find #"no cosmoi registered" out))
        (is (str/includes? out fresh))))
    (testing "show returns the entry, with existence made explicit"
      (let [{:keys [exit out]} (cli/run ["registry" "show" kid "--edn"] env)]
        (is (zero? exit))
        (is (= (str dir "/cosmos.edn") (:path (edn/read-string out))))
        (is (true? (:exists (edn/read-string out))))))
    (testing "an unknown key is a typed refusal"
      (let [{:keys [exit out]} (cli/run ["registry" "show" (apply str (repeat 64 "b")) "--edn"] env)]
        (is (= 1 exit))
        (is (= :unknown-key-id (first (keys (:cause (edn/read-string out))))))))
    (testing "remove deletes the ENTRY and never the store"
      (let [{:keys [exit out]} (cli/run ["registry" "remove" kid "--edn"] env)
            doc (edn/read-string out)]
        (is (zero? exit))
        (is (= (str dir "/cosmos.edn") (get-in doc [:entry :path])))
        (is (.exists (io/file dir "cosmos.edn")) "the store was NOT touched")
        (is (empty? (edn/read-string (slurp reg-path))))))))

(deftest registry-trust-and-policy-are-separate-axes
  (let [dir      (temp-dir)
        reg-path (str (temp-dir) "/cosmoi.edn")
        kid      (:key-id (edn/read-string (:out (init! dir reg-path))))
        env      {:env {"KOSMOS_REGISTRY" reg-path}}]
    (is (zero? (:exit (cli/run ["registry" "trust" kid "link" "--edn"] env))))
    (is (= :link (:trust (entry-of reg-path kid))))
    (is (= :default (:policy (entry-of reg-path kid))) "trust did not imply disclosure")
    (is (zero? (:exit (cli/run ["registry" "policy" kid "allow-all" "--edn"] env))))
    (is (= :allow-all (:policy (entry-of reg-path kid))))
    (is (= :link (:trust (entry-of reg-path kid))) "policy did not imply trust")
    (testing "an unknown value is usage, exit 2"
      (is (= 2 (:exit (cli/run ["registry" "trust" kid "maybe"] env))))
      (is (= 2 (:exit (cli/run ["registry" "policy" kid "everything"] env)))))))

(deftest a-malformed-registry-throws-naming-the-file
  (let [reg-path (str (temp-dir) "/cosmoi.edn")
        _        (spit reg-path "this is not { edn")
        env      {:env {"KOSMOS_REGISTRY" reg-path}}
        {:keys [exit err]} (cli/run ["registry" "list" "--edn"] env)]
    (is (= 4 exit) "a malformed registry is a store-class refusal, not a silent empty map")
    (is (re-find #"registry-invalid" (str err)))
    (is (str/includes? (str err) reg-path) "the refusal names the file")))

(deftest kosmos-registry-off-disables-the-fallback
  (let [env {:env {"KOSMOS_REGISTRY" "off"}}]
    (testing "registry management refuses — there is no registry to manage"
      (let [{:keys [exit err]} (cli/run ["registry" "list"] env)]
        (is (= 2 exit))
        (is (re-find #"registry-disabled" (str err)))))
    (testing "resolve still runs on KB_KOINE_EDN alone (no fallback consulted)"
      (let [{:keys [exit out]} (cli/run ["resolve" (gref remote-topos) "--edn"]
                                        (assoc env :cosmos (empty-cosmos-path)))]
        (is (= 1 exit) "no registry and no KB_KOINE_EDN: the key is unknown")
        (is (= :unknown-key-id
               (get-in (edn/read-string out) [:cause :unresolved-global-ref :reason])))))))

(deftest resolve-across-two-initialized-cosmoses-never-fakes-a-missing-store
  (let [dir-a    (temp-dir)
        dir-b    (temp-dir)
        reg-path (str (temp-dir) "/cosmoi.edn")
        a        (edn/read-string (:out (init! dir-a reg-path)))
        b        (edn/read-string (:out (init! dir-b reg-path)))
        piece    {:kind :block :payload "b's own piece" :demiourgos {:name "b/owner"}}
        topos    (d/topos-of {} piece)
        env      {:env {"KOSMOS_REGISTRY" reg-path}}]
    ;; B's store gets one piece, written through the same low-level path the
    ;; fixtures use (a served CLI write verb does not exist yet).
    (spit (str dir-b "/cosmos.edn")
          (pr-str (c/admit c/empty-cosmos topos piece)))
    (testing "disclosure is the operator's call: :default confirms existence, no payload"
      (let [{:keys [exit out]} (cli/run ["resolve" (str "kosmos:" (:key-id b) ":" topos) "--edn"]
                                        (assoc env :cosmos (:path a)))
            doc (edn/read-string out)]
        (is (zero? exit))
        (is (= {} (:pieces doc)))
        (is (contains? (:metadata doc) topos) "existence is confirmed by metadata")))
    (testing "A resolves B through the USER-GLOBAL registry — no KB_KOINE_EDN needed"
      (is (zero? (:exit (cli/run ["registry" "policy" (:key-id b) "allow-all"] env))))
      (let [{:keys [exit out err]} (cli/run ["resolve" (str "kosmos:" (:key-id b) ":" topos) "--edn"]
                                            (assoc env :cosmos (:path a)))]
        (is (zero? exit) (str "cross-cosmos resolve works: " err))
        (is (= piece (get-in (edn/read-string out) [:pieces topos])))))
    (testing "a registered store that is GONE is a typed refusal, never an empty cosmos"
      (.delete (io/file dir-b "cosmos.edn"))
      (let [{:keys [exit err]} (cli/run ["resolve" (str "kosmos:" (:key-id b) ":" topos) "--edn"]
                                        (assoc env :cosmos (:path a)))]
        (is (= 4 exit))
        (is (re-find #"no-store-at-path" (str err)))
        (is (str/includes? (str err) (:key-id b)))))))

;; --- registry hygiene: --no-register and prune ---------------------------------

(deftest an-explicit-koine-registry-is-not-poisoned-by-the-global-fallback
  ;; The host registry accumulates throwaway cosmoi whose directories are gone.
  ;; A stale entry must refuse THE BOOT THAT CONSULTS IT — never a boot that was
  ;; handed a complete registry, which is why this test seeds one.
  (let [reg-path (str (temp-dir) "/cosmoi.edn")
        stale    (str (temp-dir) "/gone/cosmos.edn")]
    (spit reg-path (pr-str {(d/topos-of {} {:kind :block :payload "stale identity"})
                            {:path stale :policy :default :trust :untrusted
                             :name "gone" :initialized "2026-10-18T00:00:00Z"}}))
    (testing "an explicit :koine-registry wins WHOLE — the stale entry is not read"
      (let [{:keys [exit out err]} (cli/run ["resolve" (gref remote-topos) "--edn"]
                                            {:cosmos (empty-cosmos-path)
                                             :koine-registry (koine-registry)
                                             :env {"KOSMOS_REGISTRY" reg-path}})]
        (is (zero? exit) (str err))
        (is (contains? (:pieces (edn/read-string out)) remote-topos))))
    (testing "and without one the stale entry is the typed refusal"
      (let [{:keys [exit err]} (cli/run ["resolve" (gref remote-topos) "--edn"]
                                        {:cosmos (empty-cosmos-path)
                                         :env {"KOSMOS_REGISTRY" reg-path}})]
        (is (= 4 exit))
        (is (re-find #"no-store-at-path" (str err)))))))

(deftest an-explicit-kb-koine-edn-is-not-poisoned-by-the-global-fallback
  ;; The user-global registry is the FALLBACK, not a co-tenant: `store.koine`'s
  ;; documented order is KB_KOINE_EDN > $KOSMOS_REGISTRY > conventional, the
  ;; FIRST source that applies. So a stale host entry must not refuse a boot
  ;; handed a complete registry IN THE ENVIRONMENT — the injected
  ;; `:koine-registry` seam beside this one already behaves that way.
  (let [reg-path  (str (temp-dir) "/cosmoi.edn")
        stale     (str (temp-dir) "/gone/cosmos.edn")
        peer      (str (temp-dir) "/peer.edn")
        host-key  (d/topos-of {} {:kind :block :payload "host-only identity"})
        host-peer (str (temp-dir) "/host-peer.edn")]
    (spit peer (pr-str (c/admit c/empty-cosmos remote-topos remote-piece)))
    (spit host-peer (pr-str (c/admit c/empty-cosmos remote-topos remote-piece)))
    (spit reg-path (pr-str {host-key {:path host-peer :policy :allow-all}
                            (d/topos-of {} {:kind :block :payload "stale identity"})
                            {:path stale :policy :default}}))
    (let [explicit (pr-str {remote-key {:path peer :policy :allow-all}})
          env      {"KOSMOS_REGISTRY" reg-path "KB_KOINE_EDN" explicit}]
      (testing "the explicit registry is read and the stale host entry is never consulted"
        (let [{:keys [exit out err]} (cli/run ["resolve" (gref remote-topos) "--edn"]
                                              {:cosmos (empty-cosmos-path) :env env})]
          (is (zero? exit) (str "an explicit registry must not be poisoned: " err))
          (is (= remote-piece (get-in (edn/read-string out) [:pieces remote-topos])))))
      (testing "an explicit registry is the WHOLE config — a host-only key is not merged in"
        (let [{:keys [exit out]} (cli/run ["resolve" (str "kosmos:" host-key ":" remote-topos) "--edn"]
                                          {:cosmos (empty-cosmos-path) :env env})]
          (is (= 1 exit))
          (is (= :unknown-key-id
                 (get-in (edn/read-string out) [:cause :unresolved-global-ref :reason]))))))))

(deftest init-no-register-mints-but-touches-no-registry
  (let [reg-path (str (temp-dir) "/cosmoi.edn")
        _        (init! (temp-dir) reg-path)       ; seed one entry
        before   (slurp reg-path)
        dir      (temp-dir)
        {:keys [exit out err]} (cli/run ["init" dir "--no-register" "--edn"]
                                        {:env {"KOSMOS_REGISTRY" reg-path}})
        doc      (edn/read-string out)]
    (is (zero? exit) (str err))
    (is (false? (:registered doc)))
    (is (nil? (:registry doc)))
    (is (.exists (io/file dir "cosmos.edn")) "the store is still created")
    (is (.exists (io/file dir ".kosmos/identity.edn")) "the key is still minted")
    (is (= before (slurp reg-path)) "the registry bytes are UNTOUCHED"))
  (testing "the human report claims what THIS RUN did, never the cosmos's state"
    ;; The old sentence said "this cosmos is UNREGISTERED", which is false the
    ;; moment the cosmos already has a registry entry — as it does below.
    (let [reg-path (str (temp-dir) "/cosmoi.edn")
          dir      (temp-dir)
          _        (init! dir reg-path)              ; A is REGISTERED
          {:keys [out]} (cli/run ["init" dir "--no-register"]
                                 {:env {"KOSMOS_REGISTRY" reg-path}})
          listed   (:out (cli/run ["registry" "list"]
                                  {:env {"KOSMOS_REGISTRY" reg-path}}))]
      (is (re-find #"this run registered nothing" out))
      (is (not (re-find #"UNREGISTERED|unregistered" out))
          "a run-scoped fact is not a state claim")
      (is (re-find #"cosmos\.edn" listed) "and the entry is still registered")))
  (testing "the same sentence holds when nothing was created to be unregistered"
    (let [{:keys [out]} (cli/run ["init" (temp-dir) "--no-register"]
                                 {:env {"KOSMOS_REGISTRY" (str (temp-dir) "/r.edn")}})]
      (is (re-find #"this run registered nothing" out))
      (is (not (re-find #"UNREGISTERED|unregistered" out)))))
  (testing "no registry is NEEDED: KOSMOS_REGISTRY=off still initializes"
    (let [r (cli/run ["init" (temp-dir) "--no-register" "--edn"]
                     {:env {"KOSMOS_REGISTRY" "off"}})]
      (is (zero? (:exit r)))
      (is (false? (:registered (edn/read-string (:out r)))))))
  (testing "without --no-register, off still INITIALIZES and writes no registry"
    ;; A process told to IGNORE the registry must not write to one, so `off`
    ;; suppresses registration exactly as the flag does — and refuses nothing.
    (let [reg-path (str (temp-dir) "/cosmoi.edn")
          _        (init! (temp-dir) reg-path)          ; seed one entry
          before   (slurp reg-path)
          dir      (temp-dir)
          r        (cli/run ["init" dir "--edn"] {:env {"KOSMOS_REGISTRY" "off"}})
          doc      (edn/read-string (:out r))]
      (is (zero? (:exit r)) (str (:err r)))
      (is (false? (:registered doc)))
      (is (nil? (:registry doc)))
      (is (= :registry-disabled (:registration doc)))
      (is (.exists (io/file dir "cosmos.edn")) "the store is still created")
      (is (.exists (io/file dir ".kosmos/identity.edn")) "the key is still minted")
      (is (= before (slurp reg-path)) "the real registry file is UNTOUCHED"))
    (testing "the human report names the reason it wrote none"
      (let [{:keys [out]} (cli/run ["init" (temp-dir)] {:env {"KOSMOS_REGISTRY" "off"}})]
        (is (re-find #"KOSMOS_REGISTRY=off" out))
        (is (re-find #"this run registered nothing" out))
        (is (not (re-find #"UNREGISTERED|unregistered" out)))))))

(deftest registry-prune-removes-only-missing-paths
  (let [live-dir   (temp-dir)
        gone-dir   (temp-dir)
        broken-dir (temp-dir)
        reg-path   (str (temp-dir) "/cosmoi.edn")
        live       (edn/read-string (:out (init! live-dir reg-path)))
        gone       (edn/read-string (:out (init! gone-dir reg-path)))
        broken     (edn/read-string (:out (init! broken-dir reg-path)))
        env        {:env {"KOSMOS_REGISTRY" reg-path}}]
    (.delete (io/file gone-dir "cosmos.edn"))         ; stale: the path is GONE
    (spit (str broken-dir "/cosmos.edn") "not a cosmos at all") ; EXISTS, unverifiable
    (testing "--dry-run lists the missing entry and writes NOTHING"
      (let [before (slurp reg-path)
            {:keys [exit out]} (cli/run ["registry" "prune" "--dry-run" "--edn"] env)
            doc (edn/read-string out)]
        (is (zero? exit))
        (is (true? (:dry-run doc)))
        (is (= [(:key-id gone)] (mapv :key-id (:removed doc))))
        (is (= 1 (:count doc)))
        (is (= before (slurp reg-path)) "nothing written")))
    (testing "prune drops only the missing path — existence, not verifiability, decides"
      (let [{:keys [exit out]} (cli/run ["registry" "prune" "--edn"] env)
            doc (edn/read-string out)
            m   (edn/read-string (slurp reg-path))]
        (is (zero? exit))
        (is (= 1 (:count doc)))
        (is (nil? (get m (:key-id gone))))
        (is (some? (get m (:key-id live))))
        (is (some? (get m (:key-id broken))) "a broken store is NOT a stale entry")
        (is (.exists (io/file live-dir "cosmos.edn")) "prune never touches a store")))
    (testing "an all-live registry says so"
      (let [{:keys [exit out]} (cli/run ["registry" "prune"] env)]
        (is (zero? exit))
        (is (re-find #"no stale entries" out))))))

;; --- serve ---------------------------------------------------------------------

(deftest serve-replaces-the-process-per-the-design
  (testing "no --http/--port: the stdio server"
    (let [{:keys [exec env]} (cli/serve-plan {:cosmos "/tmp/x.edn"})]
      (is (= "clojure" (first exec)))
      (is (= "knowledgebase.mcp" (last exec)))
      (is (= "/tmp/x.edn" (get env "KB_COSMOS")))
      (is (not (contains? env "KB_HTTP_PORT")))))
  (testing "a port selects the HTTP server and passes it through"
    (let [{:keys [exec env]} (cli/serve-plan {:cosmos "/tmp/x.edn" :port 8080})]
      (is (= "knowledgebase.transport.http" (last exec)))
      (is (= "8080" (get env "KB_HTTP_PORT")))))
  (testing "host and token pass through unchanged"
    (let [{:keys [env]} (cli/serve-plan {:cosmos "/tmp/x.edn" :port 9 :host "0.0.0.0"
                                         :token "secret"})]
      (is (= "0.0.0.0" (get env "KB_HTTP_HOST")))
      (is (= "secret" (get env "KB_AUTH_TOKEN"))))))

;; --- identity ------------------------------------------------------------------

(defn- keypair [] (.generateKeyPair (KeyPairGenerator/getInstance "Ed25519")))

(deftest a-loose-key-file-is-refused-by-the-cli-both-ways
  (let [path (empty-cosmos-path)
        kf   (tmp-file ".ed25519")]
    (with-open [os (io/output-stream kf)]
      (.write os (.getEncoded (.getPrivate (keypair)))))
    (.setReadable kf true false)                       ; group
    (.setReadable kf true true)                        ; and others
    (let [profile (pr-str {:principal "ada" :key-file (.getPath kf)})
          r       (cli/run ["stats"] {:cosmos path :profile profile})]
      (is (= 2 (:exit r)) "a loose key file is a usage-level refusal")
      (is (re-find #"key-file-readable-by-others" (str (:err r))))
      (is (re-find #"\"0[0-7]{3}\"" (str (:err r))) "the refusal names the mode"))
    (testing "and the explicit escape lets it through"
      (let [r (cli/run ["stats" "--allow-loose-key-file"]
                       {:cosmos path
                        :profile (pr-str {:principal "ada" :key-file (.getPath kf)})})]
        (is (zero? (:exit r)) "with no principals configured the signature is the dev path's")))))

(deftest the-launcher-and-the-alias-exist
  (testing "bin/cosmos is an executable launcher"
    (let [f (io/file "bin/cosmos")]
      (is (.exists f))
      (is (.canExecute f))))
  (testing "the :cosmoscli alias resolves to this namespace"
    (let [deps (edn/read-string (slurp "deps.edn"))]
      (is (= ["-m" "knowledgebase.transport.cosmoscli"]
             (get-in deps [:aliases :cosmoscli :main-opts]))))))

;; --- admission time: `page --order admitted` and `get`'s wrapper ---------------

(defn- admitted-store
  "A cosmos with two RECORDED admissions and one piece that predates the record.
  Instants are chosen, not clocked, so the order is a fact of the fixture."
  []
  (let [old     {:kind :block :payload "the older piece"}
        new     {:kind :block :payload "the newer piece"}
        untimed {:kind :block :payload "no record at all"}
        t-old   (d/topos-of {} old)
        t-new   (d/topos-of {} new)
        t-unt   (d/topos-of {} untimed)
        kosmos  (-> c/empty-cosmos
                    (c/admit t-old old)
                    (c/admit t-new new)
                    (c/admit t-unt untimed)
                    (c/mark-admitted "2026-01-01T00:00:00.000Z" [t-old])
                    (c/mark-admitted "2026-06-01T00:00:00.000Z" [t-new]))
        f       (tmp-file ".edn")]
    (spit f (pr-str kosmos))
    {:path (.getPath f) :cosmos kosmos
     :old t-old :new t-new :untimed t-unt}))

(deftest page-order-admitted-surfaces-the-core-order-unchanged
  (let [{:keys [path old new untimed]} (admitted-store)
        rows    (fn [flags]
                  (edn/read-string (:out (cli/run (into ["page" "--edn"] flags) {:cosmos path}))))
        topos   #(mapv :topos %)]
    (testing "newest-first, untimed LAST — the core's order, reported not inverted"
      (is (= [new old untimed] (topos (rows ["--order" "admitted" "--n" "10"])))))
    (testing "EVERY row is a map carrying admitted-at, at both orders (one shape)"
      (is (every? map? (rows ["--order" "admitted"])))
      (is (every? map? (rows [])))
      (is (= "2026-06-01T00:00:00.000Z"
             (:admitted-at (first (rows ["--order" "admitted"])))))
      (is (= :unknown (:admitted-at (last (rows ["--order" "admitted"])))))
      (is (= :unknown (:admitted-at (first (filter #(= untimed (:topos %)) (rows [])))))
          "the default order carries the same field; the untimed piece reads :unknown")
    (testing "the default stays the content-address order"
      (is (= (sort [new old untimed]) (topos (rows [])))))
    (testing "the human view names the instant and keeps stdout free of diagnostics"
      (let [{:keys [exit out err]} (cli/run ["page" "--order" "admitted" "--n" "10"]
                                            {:cosmos path})]
        (is (zero? exit))
        (is (str/includes? out "2026-06-01T00:00:00.000Z") "the instant is printed")
        (is (str/includes? out "unknown") "an untimed row says so rather than inventing a time")
        (is (not (re-find #"cursor|admitted while|behind" out))
            "the caveat never rides stdout, where a caller parses rows")
        (is (re-find #"order=topos" err)
            "the cursor caveat is on stderr, where the caller is told how to get arrivals"))))))

(deftest page-refuses-an-order-it-does-not-serve
  (let [{:keys [path]} (admitted-store)]
    (testing "an enumerated value the tool does not serve is a REFUSAL PAYLOAD, exit 1"
      (let [{:keys [exit out]} (cli/run ["page" "--order" "bogus" "--edn"] {:cosmos path})]
        (is (= 1 exit) "an operation refusal, not a store refusal (4)")
        (is (= "bogus" (get-in (edn/read-string out) [:cause :bad-order])))))))

(deftest page-refuses-an-admission-order-a-spine-cannot-answer
  ;; The refusal belongs to the SERVING MODE, not to a cosmos value: a spine
  ;; carries no admission timestamps, and every window materialized from it
  ;; still carries the (empty) :admitted map, so a value-based check can never
  ;; fire (measured: every row :unknown at exit 0 before the core moved the
  ;; refusal to the mode). Driven through `:enfilade "metadata"` — build-state's
  ;; documented opt — so this leg is a REAL metadata session, not a stub.
  (let [{:keys [path cosmos]} (admitted-store)
        _   (senf/build-from-cosmos! path cosmos)
        env {:cosmos path :enfilade "metadata"}]
    (testing "order=admitted is a REFUSAL PAYLOAD at exit 1, naming the mode"
      (let [{:keys [exit out]} (cli/run ["page" "--order" "admitted" "--edn"] env)
            doc (edn/read-string out)]
        (is (= 1 exit) "an operation refusal, not a store refusal (4)")
        (is (= "admitted" (get-in doc [:cause :admitted-unavailable :order])))
        (is (= :metadata (get-in doc [:cause :admitted-unavailable :mode])))))
    (testing "and the default order still pages, with :unknown per row"
      (let [{:keys [exit out]} (cli/run ["page" "--edn"] env)
            rows (edn/read-string out)]
        (is (zero? exit))
        (is (= 3 (count rows)))
        (is (every? #(= :unknown (:admitted-at %)) rows)
            "a spine has no timestamps to report, and says so per row")))))

(deftest get-reports-the-admission-instant-beside-the-piece
  (let [{:keys [path old untimed]} (admitted-store)]
    (testing "the wire document is the WRAPPER, so a get->modify->admit cannot re-key"
      (let [{:keys [exit out]} (cli/run ["get" old "--edn"] {:cosmos path})
            doc (edn/read-string out)]
        (is (zero? exit))
        (is (= #{:piece :admitted-at} (set (keys doc))))
        (is (= "2026-01-01T00:00:00.000Z" (:admitted-at doc)))
        (is (= :block (get-in doc [:piece :kind])))))
    (testing "a piece predating the record answers :unknown, never a guessed time"
      (let [{:keys [out]} (cli/run ["get" untimed "--edn"] {:cosmos path})]
        (is (= :unknown (:admitted-at (edn/read-string out))))))
    (testing "the human line still leads with the piece and adds the instant"
      (let [{:keys [exit out]} (cli/run ["get" old] {:cosmos path})]
        (is (zero? exit))
        (is (str/starts-with? (str/triml out) ":block") "the piece still leads the line")
        (is (str/includes? out "2026-01-01T00:00:00.000Z"))))))

;; --- theke: the portable case on the owner surface ---------------------------

(defn- theke-source-store []
  (let [p1 {:kind :note :payload {:text "alpha"} :demiourgos {:name "op/seat"}}
        p2 {:kind :note :payload {:text "beta"} :demiourgos {:name "op/seat"}}
        t1 (d/topos-of c/empty-cosmos p1)
        t2 (d/topos-of c/empty-cosmos p2)
        k  (-> c/empty-cosmos
               (c/admit t1 p1)
               (c/admit t2 p2)
               (c/link t1 t2))
        f  (tmp-file ".edn")]
    (spit f (pr-str k))
    {:path (.getPath f) :root t1 :other t2}))

(deftest theke-verbs-follow-the-io-contract
  (let [{:keys [path root]} (theke-source-store)
        dst-path (empty-cosmos-path)
        out (tmp-file ".theke.edn")]
    (.delete out)
    (testing "export writes one file, prints one document, exits 0"
      (let [r (cli/run ["theke" "export" "--cosmos" path "--root" root
                        "--closure" "1" "--out" (.getPath out) "--edn"] {})]
        (is (zero? (:exit r)))
        (is (.exists out))
        (is (map? (edn/read-string (:out r))))
        (is (some? (get-in (edn/read-string (:out r)) [:hyle root :demiourgos :name])))))
    (testing "diff before write, and the store is untouched by diff"
      (let [before (slurp dst-path)
            r (cli/run ["theke" "diff" "--cosmos" dst-path "--in" (.getPath out) "--json"] {})
            doc (json/parse-string (:out r) true)]
        (is (zero? (:exit r)))
        (is (every? #(contains? #{"new" "same" "refused"} (name %)) (keys doc)))
        (is (= before (slurp dst-path)) "diff never writes")))
    (testing "a tampered case is exit 4 (store-or-integrity), and says which topos"
      (let [bad (-> (slurp out) edn/read-string
                    (update-in [:hyle root :payload :text] str "-tampered") pr-str)]
        (spit out bad)
        (let [r (cli/run ["theke" "admit" "--cosmos" dst-path "--in" (.getPath out)] {})]
          (is (= 4 (:exit r)))
          (is (re-find #"topos-mismatch|unverifiable" (:err r))))))))
