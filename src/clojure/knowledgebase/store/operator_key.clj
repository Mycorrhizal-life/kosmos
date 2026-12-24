(ns knowledgebase.store.operator-key
  "The CLI's OWN key file: PKCS#8 (raw DER, or PEM-wrapped) → a
  `java.security.PrivateKey`, with the permission refusal the repo's SECURITY.md
  states and nothing enforced until now.

  This is an adapter (it reads a file) and lives under `store/` for that reason
  (architecture_test.clj:20-24). It is the first thing in this tree that reads a
  PRIVATE key: `KB_PRINCIPALS_EDN` holds public keys only, and the server never
  holds a private key. Reusing the server's file as a keyring would be a category
  error and a leak waiting to happen.

  Refusals, all typed and all naming what was seen:
    `:key-file-missing`, `:key-file-unreadable`, `:key-file-bad-format`,
    `:key-file-readable-by-others` (naming the mode), and
    `:key-directory-writable-by-others` (naming the directory and its mode).

  The DIRECTORY check is a different question from the file's: a `0600` key
  inside a group/world-WRITABLE directory is not safe, because another user can
  replace the file and the CLI would then sign with an attacker's key. A `0755`
  directory is fine: reading a `0600` file through a readable directory still
  needs the file's own permission.

  `--allow-loose-key-file` (`:allow-loose?`) is the explicit escape for a
  deployment that genuinely needs it — a container mounting a secret at `0644` —
  because a tool that simply refuses there gets worked around worse than one with
  an auditable flag."
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [knowledgebase.store.atomic :as atomic]
            [knowledgebase.store.config :as config])
  (:import (java.nio.file Files LinkOption)
           (java.nio.file.attribute PosixFilePermission)
           (java.security KeyFactory KeyPairGenerator PrivateKey PublicKey)
           (java.security.interfaces EdECKey EdECPrivateKey)
           (java.security.spec PKCS8EncodedKeySpec)
           (java.util Base64)))

(def ^:private readable-by-others
  #{PosixFilePermission/GROUP_READ PosixFilePermission/OTHERS_READ})

(def ^:private writable-by-others
  #{PosixFilePermission/GROUP_WRITE PosixFilePermission/OTHERS_WRITE})

(defn- fail! [cause data]
  (throw (ex-info (str "operator key: " (name cause)) (assoc data :cause cause))))

(defn- posix-perms
  "The POSIX permission set of `path`, or nil on a filesystem that has none
  (Windows, some network mounts) — in which case the permission refusal cannot be
  made and is skipped rather than guessed."
  [path]
  (try
    (Files/getPosixFilePermissions (.toPath (io/file path)) (make-array LinkOption 0))
    (catch UnsupportedOperationException _ nil)))

(defn- octal
  "The permission set as the mode string an operator recognises (`0644`)."
  [perms]
  (let [bits (fn [r w x shift]
               (bit-shift-left (+ (if (contains? perms r) 4 0)
                                  (if (contains? perms w) 2 0)
                                  (if (contains? perms x) 1 0))
                               shift))]
    (format "%04o"
            (+ (bits PosixFilePermission/OWNER_READ PosixFilePermission/OWNER_WRITE
                     PosixFilePermission/OWNER_EXECUTE 6)
               (bits PosixFilePermission/GROUP_READ PosixFilePermission/GROUP_WRITE
                     PosixFilePermission/GROUP_EXECUTE 3)
               (bits PosixFilePermission/OTHERS_READ PosixFilePermission/OTHERS_WRITE
                     PosixFilePermission/OTHERS_EXECUTE 0)))))

(defn- pkcs8->key
  "A `PrivateKey` from PKCS#8 DER bytes. The algorithm is resolved from the KEY
  the way `identity/private-key-alg` resolves it for signing: try the accepted
  `KeyFactory` names and confirm the curve the key reports, so an ed448 key is
  read as an ed448 key and a key of no accepted algorithm is refused LOUDLY
  rather than silently mis-read."
  [^bytes der]
  (let [spec (PKCS8EncodedKeySpec. der)
        k    (try
               (-> (KeyFactory/getInstance "Ed25519") (.generatePrivate spec))
               (catch Exception _
                 (try
                   (-> (KeyFactory/getInstance "Ed448") (.generatePrivate spec))
                   (catch Exception e
                     (fail! :key-file-bad-format
                            {:message "not a PKCS#8 Ed25519/Ed448 private key"
                             :detail  (.getMessage ^Exception e)})))))]
    (when-not (instance? EdECPrivateKey k)
      (fail! :key-file-bad-format
             {:message "the key is not an EdDSA (Ed25519/Ed448) private key"
              :algorithm (.getAlgorithm k)}))
    k))

(defn read-key
  "The CLI's private key from `path`. Refuses a group/world-readable FILE and a
  group/world-writable containing DIRECTORY unless `:allow-loose?`, naming the
  mode it saw in both cases."
  [path {:keys [allow-loose?]}]
  (let [f (io/file path)]
    (when-not (.exists f)
      (fail! :key-file-missing {:path path}))
    (when-not (.canRead f)
      (fail! :key-file-unreadable {:path path}))
    (let [perms (posix-perms path)]
      (when-let [loose (and (not allow-loose?) (seq (filter readable-by-others perms)))]
        (fail! :key-file-readable-by-others {:path path :mode (octal perms)}))
      (let [dir   (or (.getParentFile (.getAbsoluteFile f)) (io/file "."))
            dperm (posix-perms dir)]
        (when (and (not allow-loose?)
                   (seq (filter writable-by-others dperm)))
          (fail! :key-directory-writable-by-others
                 {:path (str dir) :mode (octal dperm)}))))
    (let [text (try (slurp f)
                    (catch Exception e
                      (fail! :key-file-unreadable {:path path :message (.getMessage ^Exception e)})))]
      (if (str/includes? text "-----BEGIN")
        (pkcs8->key
         (try (.decode (Base64/getDecoder)
                       (-> text
                           (str/replace #"-----BEGIN [^-]+-----" "")
                           (str/replace #"-----END [^-]+-----" "")
                           (str/replace #"\s" "")))
              (catch Exception e
                (fail! :key-file-bad-format
                       {:message "PEM body is not valid base64"
                        :detail  (.getMessage ^Exception e)}))))
        ;; a bare PKCS#8 file is BINARY: read it back as bytes, never as text
        (pkcs8->key (Files/readAllBytes (.toPath f)))))))

(defn generate-keypair
  "A fresh Ed25519 keypair — the PER-COSMOS identity `cosmos init` mints."
  ^java.security.KeyPair []
  (.generateKeyPair (KeyPairGenerator/getInstance "Ed25519")))

(defn- alg-of
  "`ed25519` / `ed448` from the KEY — the curve when it reports one, else the
  algorithm name. A key of no accepted algorithm is refused loudly."
  ^String [key]
  (let [curve (when (instance? EdECKey key)
                (some-> ^EdECKey key .getParams (.getName)))
        n     (str/lower-case (str (or curve (.getAlgorithm ^java.security.Key key))))]
    (if (#{"ed25519" "ed448"} n)
      n
      (fail! :unsupported-alg {:key-alg n :supported ["ed25519" "ed448"]}))))

(defn public-spec
  "`ed25519:<base64url>` (or ed448) for a PUBLIC key — the SAME grammar
  `KB_PRINCIPALS_EDN` and `knowledgebase.identity` use, so a minted identity can
  be admitted to a server without re-encoding it by hand."
  ^String [^PublicKey public-key]
  (str (alg-of public-key) ":"
       (.encodeToString (Base64/getUrlEncoder) (.getEncoded public-key))))

(defn- pem
  "A single PKCS#8 PEM block. `read-key` strips the armour and whitespace, so a
  one-line body is exact; a SECOND block would be concatenated and refused as
  bad base64."
  ^String [^bytes der]
  (str "-----BEGIN PRIVATE KEY-----\n"
       (.encodeToString (Base64/getEncoder) der)
       "\n-----END PRIVATE KEY-----\n"))

(defn write-key!
  "Write `private-key` to `path` as PEM, mode 0600, atomically (temp → force →
  ATOMIC_MOVE). Refuses to overwrite an existing file unless `:force?`:
  replacing an identity destroys the ability to sign as the old key, so it is
  never implicit."
  [path ^PrivateKey private-key {:keys [force?]}]
  (let [f (io/file path)]
    (when (and (.exists f) (not force?))
      (fail! :key-file-exists {:path (str path)}))
    (atomic/replace-secret! path (pem (.getEncoded private-key)))))

(defn load-profile
  "The CLI's profile from the repo's ONE config reader (`store/config/read-config`):
  `$KB_CLI_PROFILE` is inline EDN when it starts with `{`, else a path to an EDN
  file. Returns the profile map with the resolved `:private-key`, or throws a
  typed usage error.

  `:kind` is NOT part of the identity the gate checks — the server's
  `KB_PRINCIPALS_EDN` is — so it is echoed for the human report only."
  ([raw] (load-profile raw {}))
  ([raw {:keys [principal allow-loose?]}]
   (let [m (config/read-config "KB_CLI_PROFILE" raw)
         p (or principal (:principal m))]
     (when-not (and (string? p) (seq p))
       (fail! :profile-missing-principal {:profile m}))
     (let [key-file (:key-file m)]
       (when-not (and (string? key-file) (seq key-file))
         (fail! :profile-missing-key-file {:principal p}))
       {:principal     p
        :on-behalf-of  (let [o (:on-behalf-of m)] (if (str/blank? (str o)) "-" (str o)))
        :transport     (let [t (:transport m)]
                         (cond (str/blank? (str t)) :stdio
                               (keyword? t)        t
                               :else               (keyword (str t))))
        :kind          (let [k (:kind m)]
                         (cond (str/blank? (str k)) :operator
                               (keyword? k)        k
                               :else               (keyword (str k))))
        :key-file      key-file
        :allow-loose?  (boolean allow-loose?)
        :private-key   (read-key key-file {:allow-loose? allow-loose?})}))))
