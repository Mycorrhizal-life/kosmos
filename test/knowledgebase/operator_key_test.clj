(ns knowledgebase.operator-key-test
  "The CLI's key-file adapter: PKCS#8/PEM reading, and the permission refusal
  the design decided (refuse by default, name the mode, explicit escape)."
  (:require [clojure.java.io :as io]
            [clojure.test :refer [deftest is testing]]
            [knowledgebase.store.operator-key :as op-key])
  (:import (java.io File)
           (java.nio.file Files)
           (java.nio.file.attribute FileAttribute)
           (java.nio.file.attribute PosixFilePermission)
           (java.security KeyPairGenerator PrivateKey)
           (java.security.interfaces EdECPrivateKey)
           (java.util Base64)))

(defn- keypair
  ([] (keypair "Ed25519"))
  ([alg] (.generateKeyPair (KeyPairGenerator/getInstance alg))))

(defn- tmp-dir
  "A private (0700) directory — the only kind a 0600 key may live in. `/tmp`
  itself is 0777, which the directory check rightly refuses."
  []
  (.toFile (Files/createTempDirectory "op-key-test" (make-array FileAttribute 0))))

(defn- write-key [^File f kp]
  (with-open [os (io/output-stream f)]
    (.write os (.getEncoded (.getPrivate ^java.security.KeyPair kp))))
  f)

(defn- key-file
  "A key file inside `dir`."
  ([dir] (key-file dir (keypair)))
  ([dir kp] (write-key (File. ^File dir "ada.ed25519") kp)))

(defn- perms! [f & ps]
  (Files/setPosixFilePermissions (.toPath ^File f) (set ps)))

(def ^:private r PosixFilePermission/OWNER_READ)
(def ^:private w PosixFilePermission/OWNER_WRITE)
(def ^:private x PosixFilePermission/OWNER_EXECUTE)

(defn- refusal [f opts]
  (try (op-key/read-key (.getPath f) opts) nil
       (catch clojure.lang.ExceptionInfo e (:cause (ex-data e)))))

(deftest a-strict-key-file-in-a-private-directory-is-read
  (let [f (key-file (tmp-dir))]
    (perms! f r w)                                       ; 0600
    (let [k (op-key/read-key (.getPath f) {})]
      (is (instance? PrivateKey k))
      (is (= "EdDSA" (.getAlgorithm ^PrivateKey k))
          "an EdDSA key names its family from getAlgorithm and its curve from getParams"))))

(deftest a-loose-key-file-is-refused-and-names-the-mode
  (let [f (key-file (tmp-dir))]
    (perms! f r w PosixFilePermission/GROUP_READ PosixFilePermission/OTHERS_READ)
    (testing "refused by default, naming the mode it saw"
      (let [e (try (op-key/read-key (.getPath f) {}) nil
                   (catch clojure.lang.ExceptionInfo e e))]
        (is (some? e))
        (is (= :key-file-readable-by-others (:cause (ex-data e))))
        (is (= "0644" (:mode (ex-data e))))
        (is (= (.getPath f) (:path (ex-data e))))))
    (testing "and the explicit escape reads it"
      (is (instance? PrivateKey (op-key/read-key (.getPath f) {:allow-loose? true}))))))

(deftest a-directory-writable-by-others-is-refused-too
  (let [dir (tmp-dir)
        f   (key-file dir)]
    (perms! f r w)
    (perms! dir r w x PosixFilePermission/GROUP_WRITE PosixFilePermission/OTHERS_WRITE)
    (let [e (try (op-key/read-key (.getPath f) {}) nil
                 (catch clojure.lang.ExceptionInfo e e))]
      (is (= :key-directory-writable-by-others (:cause (ex-data e))))
      (is (= "0722" (:mode (ex-data e))) "names the directory's mode")
      (is (= (.getAbsolutePath dir) (:path (ex-data e))) "names the directory"))
    (testing "a 0600 file through a READABLE (0755) directory is fine"
      (perms! dir r w x PosixFilePermission/GROUP_READ PosixFilePermission/OTHERS_READ
              PosixFilePermission/GROUP_EXECUTE PosixFilePermission/OTHERS_EXECUTE)
      (is (instance? PrivateKey (op-key/read-key (.getPath f) {}))))))

(deftest pem-wrapped-and-ed448-key-files-are-read
  (let [dir (tmp-dir)]
    (testing "a PEM-wrapped PKCS#8 body"
      (let [f  (File. dir "ada.pem")
            b64 (.encodeToString (Base64/getEncoder)
                                 (.getEncoded (.getPrivate (keypair))))]
        (spit f (str "-----BEGIN PRIVATE KEY-----\n" b64 "\n-----END PRIVATE KEY-----\n"))
        (perms! f r w)
        (is (instance? PrivateKey (op-key/read-key (.getPath f) {})))))
    (testing "an ed448 key (the algorithm is resolved from the key, not assumed)"
      (let [f (write-key (File. dir "ada.ed448") (keypair "Ed448"))]
        (perms! f r w)
        (let [k (op-key/read-key (.getPath f) {})]
          (is (instance? PrivateKey k))
          (is (= "Ed448" (some-> ^EdECPrivateKey k .getParams (.getName)))))))))

(deftest a-key-file-that-is-not-a-key-is-refused-loudly
  (let [dir (tmp-dir)
        f   (File. dir "junk.ed25519")]
    (spit f "this is not a key")
    (perms! f r w)
    (is (= :key-file-bad-format (refusal f {}))))
  (is (= :key-file-missing (refusal (File. "/no/such/key/file") {}))))

(deftest the-profile-comes-through-the-repos-one-config-reader
  (let [f (key-file (tmp-dir))]
    (perms! f r w)
    (testing "inline EDN, exactly as KB_CLI_PROFILE allows"
      (let [p (op-key/load-profile (pr-str {:principal "ada" :key-file (.getPath f)}) {})]
        (is (= "ada" (:principal p)))
        (is (= "-" (:on-behalf-of p)) "an operator delegates to nobody")
        (is (= :stdio (:transport p)) "the default transport is stdio")
        (is (= :operator (:kind p)))
        (is (instance? PrivateKey (:private-key p)))))
    (testing "a path to an EDN file"
      (let [pf (File. (.getParentFile f) "profile.edn")]
        (spit pf (pr-str {:principal "ada/scribe" :on-behalf-of "ada"
                          :key-file (.getPath f) :transport :http}))
        (let [p (op-key/load-profile (.getPath pf) {})]
          (is (= "ada/scribe" (:principal p)))
          (is (= "ada" (:on-behalf-of p)))
          (is (= :http (:transport p))))))
    (testing "--as overrides the profile's principal"
      (let [p (op-key/load-profile (pr-str {:principal "ada" :key-file (.getPath f)})
                                   {:principal "someone-else"})]
        (is (= "someone-else" (:principal p)))))
    (testing "a profile missing its principal or key file is a typed refusal"
      (is (= :profile-missing-principal
             (try (op-key/load-profile "{}" {}) nil
                  (catch clojure.lang.ExceptionInfo e (:cause (ex-data e))))))
      (is (= :profile-missing-key-file
             (try (op-key/load-profile (pr-str {:principal "ada"}) {}) nil
                  (catch clojure.lang.ExceptionInfo e (:cause (ex-data e)))))))))
