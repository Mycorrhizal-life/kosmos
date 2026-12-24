(ns knowledgebase.store.principals-test
  "P1: `KB_PRINCIPALS_EDN` -> {id -> Prosopon}. Hermetic: temp EDN files only,
  no env mutation, no network.

  The reading is the SHARED `knowledgebase.store.config/read-config` (the same
  grammar `KB_KOINE_EDN` uses), and the validation is the pure
  `knowledgebase.identity/parse-principals` — so these tests also pin that a bad
  principals config fails BOOT rather than degrading into a server that verifies
  nobody."
  (:require [clojure.test :refer [deftest is testing]]
            [knowledgebase.identity :as id]
            [knowledgebase.store.config :as config]
            [knowledgebase.store.principals :as principals])
  (:import (java.io File)
           (java.security KeyPairGenerator)
           (java.util Base64)))

(defn- keypair [] (.generateKeyPair (KeyPairGenerator/getInstance "Ed25519")))

(def ^:private ada-kp    (delay (keypair)))   ; the operator
(def ^:private scribe-kp (delay (keypair)))   ; ada's agent: a DISTINCT key

(defn- b64url ^String [^bytes b]
  (.encodeToString (Base64/getUrlEncoder) b))

(defn- key-spec [^java.security.PublicKey pub]
  (str "ed25519:" (b64url (.getEncoded pub))))

(defn- config-map []
  {"ada"        {:kind :operator :key (key-spec (.getPublic @ada-kp))}
   "ada/scribe" {:kind :agent :key (key-spec (.getPublic @scribe-kp))
                 :on-behalf-of "ada" :autonomy :interactive}})

(defn- edn-file
  "Writes `text` to a fresh temp file and returns its path."
  [text]
  (let [f (File/createTempFile "kb-principals-" ".edn")]
    (.deleteOnExit f)
    (spit f text)
    (.getPath f)))

(deftest principals-from-env-parses-an-inline-edn-map
  (let [ps (principals/principals-from-env (pr-str (config-map)))]
    (is (= #{"ada" "ada/scribe"} (set (keys ps))))
    (is (= :operator (:kind (get ps "ada"))))
    (is (= :agent (:kind (get ps "ada/scribe"))))
    (is (= "ada" (:on-behalf-of (get ps "ada/scribe"))))
    (testing "the parsed records are the pure core's, key-ids included"
      (is (= (:key-id (get (id/parse-principals (config-map)) "ada"))
             (:key-id (get ps "ada")))))
    (testing "the revocations lever defaults to enabled"
      (is (true? (:enabled? (get ps "ada")))))))

(deftest principals-from-env-accepts-a-file-path
  (let [path (edn-file (pr-str (config-map)))]
    (is (= (principals/principals-from-env (pr-str (config-map)))
           (principals/principals-from-env path)))))

(deftest an-absent-env-var-yields-no-principals
  (is (= {} (principals/principals-from-env nil)))
  (is (= {} (principals/principals-from-env "")))
  (is (= {} (principals/principals-from-env "   "))))

(deftest malformed-principals-configuration-refuses-loudly
  (testing "the reader's three failures (shared with KB_KOINE_EDN)"
    (is (thrown? clojure.lang.ExceptionInfo (principals/principals-from-env "{not edn")))
    (is (thrown? clojure.lang.ExceptionInfo
                 (principals/principals-from-env (edn-file "[:not :a :map]"))))
    (is (thrown? clojure.lang.ExceptionInfo
                 (principals/principals-from-env (str "/nonexistent/" (System/nanoTime))))))
  (testing "a declaration failure fails boot with the pure core's typed cause"
    (is (= :missing-key
           (try (principals/principals-from-env "{\"x\" {:kind :operator}}")
                ::no-throw
                (catch Exception e (:cause (ex-data e))))))
    (testing "including key material that is not a key of the declared algorithm"
      (is (= :bad-key-encoding
             (try (principals/principals-from-env
                   "{\"x\" {:kind :operator :key \"ed25519:AAAA\"}}")
                  ::no-throw
                  (catch Exception e (:cause (ex-data e))))))))
  (testing "an agent delegated to a non-operator"
    (is (= :unknown-delegate
           (try (principals/principals-from-env
                 (pr-str {"a1" {:kind :agent
                                :key (key-spec (.getPublic @scribe-kp))
                                :on-behalf-of "ghost"}}))
                ::no-throw
                (catch Exception e (:cause (ex-data e))))))))

;; --- the shared reader: one grammar for both config maps ---------------------

(deftest the-config-reader-keeps-the-inline-or-path-grammar
  (testing "inline EDN when it starts with {"
    (is (= {"a" 1} (config/read-config "KB_X" "{ \"a\" 1 }"))))
  (testing "otherwise it is a path"
    (is (= {"a" 1} (config/read-config "KB_X" (edn-file "{ \"a\" 1 }")))))
  (testing "and every failure names its source, because it fails BOOT"
    (let [msg (try (config/read-config "KB_X" "{not edn") ::no-throw
                   (catch Exception e (.getMessage e)))]
      (is (re-find #"KB_X" (str msg)) (str "source named in: " msg)))
    (is (thrown? clojure.lang.ExceptionInfo
                 (config/read-config "KB_X" (edn-file "{not edn"))))
    (is (thrown? clojure.lang.ExceptionInfo
                 (config/read-config "KB_X" (str "/nonexistent/" (System/nanoTime)))))
    (testing "a file whose content parses to a non-map is refused, not silently empty"
      (is (thrown? clojure.lang.ExceptionInfo
                   (config/read-config "KB_X" (edn-file "[:a 1]"))))
      (is (thrown? clojure.lang.ExceptionInfo
                   (config/read-config "KB_X" (edn-file "nil")))))))
