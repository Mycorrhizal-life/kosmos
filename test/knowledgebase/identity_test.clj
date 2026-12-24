(ns knowledgebase.identity-test
  "The P0 pure core: canonical request encoding, Prosopon record validation,
  Ed25519 possession proof and replay protection. Every test here is hermetic —
  no I/O, no clock, no network; the verifier takes `:now` and `:seen` as inputs.

  Expected values are assembled in the test from JDK primitives (MessageDigest,
  Base64, plain string concatenation), never from the implementation's own
  helpers, so a drift in the encoder is caught by an INDEPENDENT recomputation."
  (:require [clojure.test :refer [deftest is testing]]
            [knowledgebase.identity :as id]
            [knowledgebase.cosmos-id :as cid])
  (:import (java.nio.charset StandardCharsets)
           (java.security KeyPairGenerator MessageDigest)
           (java.util Base64)))

;; --- helpers (deliberately independent of knowledgebase.identity) -------------

(defn- keypair []
  (.generateKeyPair (KeyPairGenerator/getInstance "Ed25519")))

(defn- b64url ^String [^bytes b]
  (.encodeToString (Base64/getUrlEncoder) b))

(defn- sha256-hex ^String [^String s]
  (apply str (map #(format "%02x" %)
                  (.digest (MessageDigest/getInstance "SHA-256")
                           (.getBytes s StandardCharsets/UTF_8)))))

(defn- key-spec [^java.security.PublicKey pub]
  (str "ed25519:" (b64url (.getEncoded pub))))

(defn- thrown
  "Calls `f`; returns the ex-data `:cause` it threw, or `::no-throw`."
  [f]
  (try (f) ::no-throw (catch Exception e (or (:cause (ex-data e)) ::untyped-throw))))

(defn- thrown-data
  "Calls `f`; returns the ex-data it threw, or nil."
  [f]
  (try (f) nil (catch Exception e (ex-data e))))

(def ada-kp      (delay (keypair)))  ; operator
(def ada2-kp     (delay (keypair)))  ; a second operator, to prove key separation
(def scribe-kp   (delay (keypair)))  ; ada's agent
(def scribe2-kp  (delay (keypair)))  ; ada's OTHER agent: same delegator, other key
(def rogue-kp    (delay (keypair)))  ; an attacker holding a key nobody configured

(defn- principals
  "The operator-provisioned principals file, in the repo's EDN config idiom."
  []
  {"ada"         {:kind :operator :key (key-spec (.getPublic @ada-kp))}
   "bob"         {:kind :operator :key (key-spec (.getPublic @ada2-kp))}
   "ada/scribe"  {:kind :agent :key (key-spec (.getPublic @scribe-kp))
                  :on-behalf-of "ada" :autonomy :interactive}
   "ada/scribe2" {:kind :agent :key (key-spec (.getPublic @scribe2-kp))
                  :on-behalf-of "ada" :autonomy :autonomous}})

(def ^:private base-request
  {:principal    "ada/scribe"
   :on-behalf-of "ada"
   :op           :hyle.admit
   :args         {:piece {:kind :block :payload "x"} :defer true}
   :target       "local"
   :nonce        (b64url (.getBytes "aaaaaaaaaaaaaaaa" StandardCharsets/UTF_8))
   :timestamp    1700000000
   :transport    :stdio})

(defn- sign [request priv]
  (id/sign-request request priv))

(defn- prosopons
  "The PARSED principal records — what a booted server would hold."
  []
  (id/parse-principals (principals)))

(defn- verify [request opts]
  (id/verify-request request (merge {:principals (prosopons)
                                     :now 1700000000
                                     :seen #{}}
                                    opts)))

(defn- cause-key
  "The refusal cause's keyword, whether the cause is a bare keyword or a
  one-entry map."
  [resp]
  (let [c (:cause resp)]
    (if (map? c) (first (keys c)) c)))

;; --- config-time validation (LOUD: throws, so a bad boot fails) ---------------

(deftest principals-parse-and-derive-key-ids
  (let [ps (id/parse-principals (principals))]
    (is (= #{"ada" "bob" "ada/scribe" "ada/scribe2"} (set (keys ps))))
    (testing "an agent is bound to its operator and carries an autonomy level"
      (is (= :agent (:kind (get ps "ada/scribe"))))
      (is (= "ada" (:on-behalf-of (get ps "ada/scribe"))))
      (is (= :interactive (:autonomy (get ps "ada/scribe")))))
    (testing "the key-id is the SAME fingerprint cosmos-id computes, not a second grammar"
      (is (= (cid/key-id "ed25519" (.getEncoded (.getPublic @ada-kp)))
             (:key-id (get ps "ada"))))
      (is (cid/valid-key-id? (:key-id (get ps "ada")))))
    (testing "and the DEDICATED agent key differs from the operator's"
      (is (not= (:key-id (get ps "ada")) (:key-id (get ps "ada/scribe")))))))

(deftest malformed-principal-config-throws-loudly
  (testing "an unknown algorithm is named"
    (let [d (thrown-data #(id/parse-principals {"x" {:kind :operator :key "rsa:AAAA"}}))]
      (is (= :unsupported-alg (:cause d)))
      (is (= "rsa" (:alg d)))))
  (testing "an operator may not carry an on-behalf-of binding"
    (is (= :on-behalf-of-on-operator
           (thrown #(id/parse-principals
                     {"ada" {:kind :operator :key "ed25519:AAAA" :on-behalf-of "bob"}})))))
  (testing "an agent must have one"
    (is (= :missing-on-behalf-of
           (thrown #(id/parse-principals {"a1" {:kind :agent :key "ed25519:AAAA"}})))))
  (testing "an agent may not be bound to a non-operator"
    (is (= :unknown-delegate
           (thrown #(id/parse-principals
                     {"a1" {:kind :agent :key "ed25519:AAAA" :on-behalf-of "ghost"}})))))
  (testing "key material is validated at BOOT, not at the first write"
    (testing "bytes that are not an SPKI of the declared algorithm refuse loudly"
      (let [d (thrown-data #(id/parse-principals {"x" {:kind :operator :key "ed25519:AAAA"}}))]
        (is (= :bad-key-encoding (:cause d))))
      (is (= :bad-key-encoding
             (thrown #(id/parse-principals
                       {"x" {:kind :operator :key "ed25519:notbase64!"}}))))
      (is (= :bad-key-encoding
             (thrown #(id/parse-principals
                       {"x" {:kind :operator :key "ed25519:"}})))))
    (testing "a real key still parses (the positive control)"
      (is (= :operator (:kind (get (id/parse-principals (principals)) "ada"))))))
  (testing "a record with no key spec says so, rather than blaming the encoding"
    (let [d (thrown-data #(id/parse-principals {"x" {:kind :operator}}))]
      (is (= :missing-key (:cause d)))
      (is (= "x" (:id d)))))
  (testing "a non-named principal key is a typed bad id, never a raw crash"
    (is (= :bad-principal-id
           (thrown #(id/parse-principals {1 {:kind :operator :key "ed25519:AAAA"}}))))
    (is (= :bad-principal-id
           (thrown #(id/parse-principals {nil {:kind :operator :key "ed25519:AAAA"}}))))))

;; --- the canonical argument form ---------------------------------------------

(deftest canonical-args-form-is-order-independent
  (testing "map insertion order does not change the form"
    (is (= (id/canonical-args-form (array-map :b 2 :a 1))
           (id/canonical-args-form (array-map :a 1 :b 2)))))
  (testing "set construction order does not change the form"
    (is (= (id/canonical-args-form (conj #{} :x :y :z))
           (id/canonical-args-form (conj #{} :z :y :x)))))
  (testing "nesting keeps the same discipline"
    (is (= (id/canonical-args-form {:a {:d 1 :c #{:p :q}}})
           (id/canonical-args-form {:a {:c #{:q :p} :d 1}}))))
  (testing "a nil value is REFUSED, never dropped: nil is not absence in a signature"
    (is (= :nil-in-args (thrown #(id/canonical-args-form {:a nil})))))
  (testing "an unencodable value is refused"
    (is (= :unsupported-args-value (thrown #(id/canonical-args-form {:a (Object.)}))))))

(deftest args-digest-matches-an-independent-sha256
  (let [args   {:piece {:kind :block :payload "x"} :defer true}
        form   "{:defer true, :piece {:kind :block, :payload \"x\"}}"]
    (is (= form (id/canonical-args-form args)))
    (is (= (sha256-hex form) (id/args-digest args)))
    (is (re-matches #"[0-9a-f]{64}" (id/args-digest args)))))

;; --- the canonical request (byte-exact, independently recomputable) ----------

(deftest canonical-request-is-byte-exact
  (let [form   "{:defer true, :piece {:kind :block, :payload \"x\"}}"
        digest (sha256-hex form)
        expect (str "kb-request|v=1"
                    "|principal=ada/scribe"
                    "|on-behalf-of=ada"
                    "|op=hyle.admit"
                    "|args=" digest
                    "|target=local"
                    "|nonce=" (:nonce base-request)
                    "|ts=1700000000"
                    "|transport=stdio")]
    (is (= expect (id/canonical-request base-request)))
    (is (= (seq (.getBytes expect StandardCharsets/UTF_8))
           (seq (id/canonical-request-bytes base-request))))
    (testing "recomputable from a re-built request map (determinism)"
      (is (= expect (id/canonical-request
                     (into {} (reverse (seq base-request)))))))))

(deftest canonical-request-refuses-incomplete-requests
  (doseq [field [:principal :on-behalf-of :op :args :target :nonce :timestamp :transport]]
    (is (= :missing-field (thrown #(id/canonical-request (dissoc base-request field))))
        (str "missing " field)))
  (testing "an out-of-alphabet value is refused, which is what keeps the separator unambiguous"
    (is (= :bad-field
           (thrown #(id/canonical-request (assoc base-request :principal "ada|scribe=1"))))))
  (testing "an unknown transport is refused"
    (is (= :bad-field
           (thrown #(id/canonical-request (assoc base-request :transport :smoke-signal)))))
    (is (= :bad-field
           (thrown #(id/canonical-request (assoc base-request :target "local|else")))))))

;; --- possession proof --------------------------------------------------------

(deftest round-trip-sign-verify-succeeds
  (let [signed (sign base-request (.getPrivate @scribe-kp))
        res    (verify signed {})]
    (is (= :ok (:status res)))
    (is (= "ada/scribe" (get-in res [:result :principal :id])))
    (is (= "ada" (get-in res [:result :on-behalf-of])))
    (is (= "ada" (get-in res [:result :principal :on-behalf-of])))
    (is (= :bad-signature
           (cause-key (verify (assoc signed :signature "AAAA") {}))))))

(deftest a-forged-principal-claim-is-refused
  (testing "an agent's key cannot claim the operator's id"
    (let [signed (sign (assoc base-request :principal "ada" :on-behalf-of "-")
                       (.getPrivate @scribe-kp))
          resp   (verify signed {})]
      (is (= :bad-signature (cause-key resp)))
      (is (= "ada" (get-in resp [:cause :bad-signature :principal])))))
  (testing "nor can an unconfigured key claim a configured principal"
    (let [signed (sign (assoc base-request :principal "ada" :on-behalf-of "-")
                       (.getPrivate @rogue-kp))]
      (is (= :bad-signature (cause-key (verify signed {})))))))

(deftest any-single-byte-change-refuses
  (let [signed (sign base-request (.getPrivate @scribe-kp))
        other-nonce (b64url (.getBytes "bbbbbbbbbbbbbbbb" StandardCharsets/UTF_8))
        rows [["principal"    #(assoc % :principal "ada/scribe2")   :bad-signature]
              ["op"           #(assoc % :op :hyle.export)           :bad-signature]
              ["args"         #(assoc % :args {:a 1})               :bad-signature]
              ["target"       #(assoc % :target "deadbeef")         :bad-signature]
              ["nonce"        #(assoc % :nonce other-nonce)         :bad-signature]
              ["timestamp"    #(assoc % :timestamp 1700000001)      :bad-signature]
              ["transport"    #(assoc % :transport :http)           :bad-signature]
              ["on-behalf-of" #(assoc % :on-behalf-of "bob")        :on-behalf-of-mismatch]]]
    (doseq [[label mutation expect] rows]
      (testing label
        (is (= expect (cause-key (verify (mutation signed) {}))))))))

(deftest replay-protection
  (let [signed (sign base-request (.getPrivate @scribe-kp))
        nonce  (:nonce signed)]
    (testing "a stale timestamp is refused, and explains the window"
      (let [resp (verify signed {:now 1700000100 :window 10 :seen #{}})]
        (is (= :stale-request (cause-key resp)))
        (is (= {:timestamp 1700000000 :now 1700000100 :window 10}
               (get-in resp [:cause :stale-request])))))
    (testing "a timestamp alone is not enough: the same request inside the window replays"
      (let [resp (verify signed {:now 1700000000
                                 :seen #{["ada/scribe" nonce]}})]
        (is (= :replay (cause-key resp)))
        (is (= nonce (get-in resp [:cause :replay :nonce])))))
    (testing "a nonce burnt by one principal does not block another"
      (is (= :ok (:status (verify signed {:now 1700000000
                                          :seen #{["someone-else" nonce]}})))))
    (testing "the verifier requires an explicit clock and an explicit seen-set"
      (is (= :missing-now (:cause (verify signed {:now nil}))))
      (is (= :missing-seen (:cause (verify signed {:seen nil})))))))

;; --- typed, loud refusals ----------------------------------------------------

(deftest unknown-and-disabled-principals-refuse-typed
  (let [signed (sign base-request (.getPrivate @scribe-kp))]
    (is (= :unknown-principal (cause-key (verify signed {:principals {}}))))
    (testing "disabling a record in the config is the revocation lever"
      (is (= :principal-disabled
             (cause-key (verify signed
                                {:principals (update (prosopons) "ada/scribe"
                                                     assoc :enabled? false)})))))))

(deftest unsupported-alg-refuses-at-verify-time-too
  (let [signed (sign base-request (.getPrivate @scribe-kp))
        resp   (verify signed
                       {:principals (assoc-in (prosopons) ["ada/scribe" :alg] "rsa")})]
    (is (= :unsupported-alg (cause-key resp)))
    (testing "the refusal NAMES the algorithm"
      (is (= "rsa" (get-in resp [:cause :unsupported-alg :alg])))
      (is (= ["ed25519" "ed448"] (get-in resp [:cause :unsupported-alg :supported]))))))

(deftest sign-request-refuses-what-it-cannot-commit-to
  (is (= :missing-field
         (thrown #(id/sign-request (dissoc base-request :nonce) (.getPrivate @scribe-kp)))))
  (testing "a blank nonce is not a nonce"
    (is (= :bad-field
           (thrown #(id/sign-request (assoc base-request :nonce "") (.getPrivate @scribe-kp)))))))

;; --- P3-x: the signer must use the KEY's algorithm, not a hardcoded name ------

(defn- ed448-kp []
  (.generateKeyPair (KeyPairGenerator/getInstance "Ed448")))

(defn- ed448-spec [^java.security.PublicKey pub]
  (str "ed448:" (b64url (.getEncoded pub))))

(deftest ed448-signs-and-verifies-end-to-end
  ;; `supported-algs` has always said `ed448`, and the verifier dispatches on the
  ;; RECORD's alg — but the signer hardcoded "Ed25519", so an ed448 principal
  ;; could not sign AT ALL (the JDK refuses: "Parameters must be Ed25519").
  (let [kp     (ed448-kp)
        ps     (id/parse-principals {"eve448" {:kind :operator
                                              :key (ed448-spec (.getPublic kp))}})
        req    (assoc base-request :principal "eve448" :on-behalf-of "-")
        signed (sign req (.getPrivate kp))]
    (is (string? (:signature signed)) "an ed448 request is SIGNED, not thrown at")
    (testing "and it verifies against the principal's ed448 key"
      (let [resp (id/verify-request signed {:principals ps :now 1700000000 :seen #{}})]
        (is (= :ok (:status resp)) (pr-str resp))
        (is (= "eve448" (get-in resp [:result :principal :id])))
        (is (= "ed448" (get-in resp [:result :principal :alg])))
        (testing "and a mangled signature still refuses"
          ;; flip the first character to a DIFFERENT one: replacing it with a
          ;; constant made this test flaky (a signature whose first base64url
          ;; character already WAS that constant verified unchanged), which is a
          ;; defect in the test, not a tolerance
          (let [sig (:signature signed)
                bad (assoc signed :signature
                           (str (if (= \A (first sig)) \B \A) (subs sig 1)))]
            (is (not= sig (:signature bad)) "the mangling really changed the bytes")
            (is (= {:bad-signature {:principal "eve448"}}
                   (:cause (id/verify-request bad {:principals ps :now 1700000000
                                                   :seen #{}}))))))))))

(deftest sign-request-refuses-a-key-it-is-not-an-eddsa-key
  ;; the algorithm comes from the KEY; a key of no accepted algorithm is refused
  ;; loudly rather than signed with whatever name was hardcoded
  (let [rsa (.generateKeyPair (KeyPairGenerator/getInstance "RSA"))]
    (is (= :unsupported-alg
           (thrown #(sign base-request (.getPrivate rsa))))
        "an RSA key is refused with the typed cause")))

;; --- the alg mapping and the accepted set cannot drift apart ------------------

(deftest every-supported-alg-signs-and-verifies-END-TO-END
  ;; The accepted set and the JDK algorithm mapping used to be two separate
  ;; literals that agreed by hand. The relation that must hold is not "the set has
  ;; these members" but "EVERY declared alg really works end to end": a future alg
  ;; added to one literal and not the other would have degraded silently —
  ;; `verify-request` guards on one and resolves through the other inside a
  ;; try/catch, so the typed `:unsupported-alg` became a bare `:bad-signature`
  ;; (measured, before this test existed). This test is green today BY DESIGN and
  ;; its teeth are the mutation: add an alg to the declared set without making it
  ;; work and it fails.
  (testing "the accepted set IS the mapping's key set — one source, not two literals"
    (is (= id/supported-algs (set (keys (var-get #'id/signature-algs))))
        "a re-literalised `supported-algs` fails here"))
  (doseq [alg (sort id/supported-algs)]
    (testing (str alg " works end to end")
      (let [kp     (.generateKeyPair (KeyPairGenerator/getInstance
                                      (get (var-get #'id/signature-algs) alg)))
            pub    (.getPublic kp)
            spec   (str alg ":" (b64url (.getEncoded pub)))
            ps     (id/parse-principals {"p" {:kind :operator :key spec}})
            req    (assoc base-request :principal "p" :on-behalf-of "-")
            signed (sign req (.getPrivate kp))
            resp   (id/verify-request signed {:principals ps :now 1700000000 :seen #{}})]
        (is (= :ok (:status resp)) (pr-str resp))
        (is (= alg (get-in resp [:result :principal :alg])))
        (is (= "p" (get-in resp [:result :principal :id])))))))
