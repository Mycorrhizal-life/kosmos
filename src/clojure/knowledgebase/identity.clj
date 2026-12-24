(ns knowledgebase.identity
  "P0: the identity core — Prosopon (πρόσωπον, 'mask/persona', hence the legal
  person): the AUTHENTICATED principal behind a request.

  PURE. No I/O, no clock, no state, no new dependency: the possession proof is
  JDK Ed25519 (`java.security.Signature`, standard since JDK 15 — verified on
  this build: JDK 17, provider SunEC). The caller supplies the clock (`:now`)
  and its nonce cache (`:seen`); this namespace never reads either.

  ## What a Prosopon is

  A principal is an OPERATOR (a named human or an account that owns a cosmos) or
  an AGENT acting on an operator's behalf. An agent carries a REQUIRED
  `:on-behalf-of` binding and an `:autonomy` level; an operator must not carry
  one. Agents get their OWN key, so a compromised agent is revoked by disabling
  its record without touching the operator's key. Delegation depth is one at P0
  (an agent may not name another agent); grants widen this at P1.

  ## The canonical request encoding (byte-exact)

  Everything that determines the meaning of a request is committed to one line of
  UTF-8, `|`-separated, in a FIXED field order, with no trailing newline:

      kb-request|v=1|principal=<id>|on-behalf-of=<id|->|op=<op>|args=<64 hex>|target=<target|->|nonce=<base64url>|ts=<epoch seconds>|transport=<stdio|http>

  (on the wire it is ONE line). Every field is REQUIRED and
  its value is validated against a documented alphabet that excludes `|` — that
  invariant, not escaping, is what makes the separator unambiguous. `args` is
  the SHA-256 hex of the canonical argument form (below). `on-behalf-of` is `-`
  for an operator and the delegator's id for an agent. An absent field and a nil
  field are both refused (`:missing-field`), so absence and nil can never be
  conflated in a signature.

  The canonical argument form (`canonical-args-form`) is recursive and
  order-independent: maps print as `{k v, k v}` with entries sorted by the
  printed key, sets as `#{a b}` with members sorted, vectors/lists as `[a b]`,
  scalars via `pr-str`. A nil anywhere inside is REFUSED rather than dropped —
  a deliberate departure from `ref/canonical`'s shortest-form rule, because a
  ref is an address (where the shortest form IS the identity) while a request is
  a signed statement (where nil must never equal absent). `pr-str` of the pinned
  model id in `knowledgebase.embedding` is the precedent for committing to a
  canonical string; this one is stricter about ordering.

  ## Replay protection

  A bounded timestamp window alone is NOT sufficient: an attacker who captures a
  signed request can replay it verbatim inside the window. So the verifier also
  consults a per-principal nonce cache (`:seen`, a set of `[principal nonce]`),
  and it consults it only AFTER the signature verifies — an unauthenticated
  forger must not be able to poison another principal's cache.

  ## Algorithms

  Accepted: `ed25519` (JDK) and `ed448` (JDK). The key is spelled with the SAME
  grammar `knowledgebase.cosmos-id` uses for CosmosId — `<alg>:<base64url>` — and
  the key-id is the SAME fingerprint (`cosmos-id/key-id`). Anything else is
  refused LOUDLY, naming the algorithm (`:unsupported-alg`). The algorithm is
  taken from the PRINCIPAL RECORD, never from the request: a request carries no
  `alg` field, which removes the classic algorithm-confusion footgun by
  construction.

  ## Refusal shape

  Config-time validation THROWS (a bad principals file must fail boot, like the
  Koine registry). Request verification RETURNS a typed value in the repo's
  convention — `{:status :ok :result ...}` or `{:status :error :cause ...}` —
  where the cause is a bare keyword when there is nothing to add
  (`:missing-now`, `:missing-seen`) and a one-entry map carrying the details
  otherwise (`{:bad-signature {:principal id}}`, `{:unsupported-alg {:alg ...}}`,
  `{:replay {:nonce ...}}`, ...).

  ## Honest limit

  There is no TLS today (`SECURITY.md`): a possession proof sent over plaintext
  is replayable on-path and is only safe on loopback or behind a TLS terminator.
  This namespace proves WHO signed; it cannot protect the channel.

  See `docs/research/identity-model.md` for the deployed design and
  `docs/research/security-hardening-spec.md` §12.1/§13.2 for how P0 sits in the
  phasing."
  (:require [clojure.string :as str]
            [knowledgebase.cosmos-id :as cid])
  (:import (java.nio.charset StandardCharsets)
           (java.security KeyFactory MessageDigest Signature)
           (java.security.spec X509EncodedKeySpec)
           (java.security.interfaces EdECPrivateKey)
           (java.util Base64)))

;; --- constants ---------------------------------------------------------------

(def ^:private signature-algs
  "THE SOURCE OF TRUTH for the algorithms this namespace accepts: each accepted
  alg mapped to the JDK `Signature`/`KeyFactory` name, used by the signer, the
  verifier and key parsing.

  It is the only place the set is written down — `supported-algs` is DERIVED from
  its keys. Two hand-kept literals used to agree by inspection, and the failure
  mode of a drift was silent rather than loud: `verify-request` guards on the set
  and then resolves through this map INSIDE a try/catch, so an alg present in one
  and missing from the other became a bare `:bad-signature` (and
  `parse-principals` reported `:bad-key-encoding`) instead of the typed
  `:unsupported-alg`.
  (`EdDSA` is the FAMILY name this JDK reports from a key's `getAlgorithm`; it
  resolves per key, so a concrete curve name is preferred — see
  `private-key-alg`.)"
  {"ed25519" "Ed25519"
   "ed448"   "Ed448"})

(def supported-algs
  "Algorithms accepted for a Prosopon key, DERIVED from `signature-algs` so the
  declared set and the JDK mapping cannot drift apart. Anything else is refused
  loudly. Adding a member here means adding it to the mapping — and
  `every-supported-alg-signs-and-verifies-END-TO-END` then requires it to work
  for real, so the set cannot claim an algorithm the JDK cannot run."
  (set (keys signature-algs)))

(def default-window-seconds
  "Default acceptance window, in seconds, on either side of `:now`."
  120)

(def ^:private version-tag "v=1")

(def ^:private id-pattern
  "A principal or delegator id: printable, no `|` and no `=`."
  #"[A-Za-z0-9._@/-]{1,128}")

(def ^:private op-pattern #"[A-Za-z][A-Za-z0-9._-]{0,63}")

(def ^:private target-pattern
  "A target id: a cosmos key-id, a local address, a ref, or `-`. Committed
  VERBATIM — this encoder does not canonicalize the target (caller's job)."
  #"[A-Za-z0-9._:@/-]{1,256}")

(def ^:private nonce-pattern #"[A-Za-z0-9_-]{16,126}={0,2}")

(def ^:private transports #{"stdio" "http"})

;; --- small internals ---------------------------------------------------------

(defn- b64url-encode ^String [^bytes b]
  (.encodeToString (Base64/getUrlEncoder) b))

(defn- b64url-decode ^bytes [^String s]
  (.decode (Base64/getUrlDecoder) s))

(defn- sha256-hex ^String [^String s]
  (apply str (map #(format "%02x" %)
                  (.digest (MessageDigest/getInstance "SHA-256")
                           (.getBytes s StandardCharsets/UTF_8)))))

(defn- fail! [cause data]
  (throw (ex-info (str "identity: " (name cause)) (assoc data :cause cause))))

(defn- signature-alg
  "The JDK algorithm name for an accepted alg; anything else is refused LOUDLY
  rather than silently mapped to another algorithm."
  ^String [alg]
  (or (get signature-algs alg)
      (fail! :unsupported-alg {:alg alg :supported (vec (sort supported-algs))})))

(defn- private-key-alg
  "The JDK `Signature` algorithm a PRIVATE key needs, taken from the KEY itself.

  An EdDSA key names its CURVE in `EdECPrivateKey.getParams()` (`Ed25519` /
  `Ed448`), while `getAlgorithm()` reports only the family (`EdDSA`) on this JDK;
  a provider that reports the concrete name is honoured too. A key of no accepted
  algorithm is refused LOUDLY — the hardcoded `Ed25519` this replaces signed an
  ed448 request with the wrong algorithm, so the JDK threw `Parameters must be
  Ed25519` and an ed448 principal could not sign AT ALL."
  ^String [key]
  (let [curve (when (instance? EdECPrivateKey key)
                (some-> ^EdECPrivateKey key .getParams (.getName)))
        name  (str (or curve (.getAlgorithm key)))]
    (or (get signature-algs (str/lower-case name))
        (fail! :unsupported-alg {:key-alg name
                                 :supported (vec (sort supported-algs))}))))

(defn- require-field [request k]
  (let [v (get request k)]
    (when (nil? v) (fail! :missing-field {:field k}))
    v))

(defn- require-string [request k pattern describe]
  (let [v (require-field request k)]
    (when-not (string? v) (fail! :bad-field {:field k :value v :expected describe}))
    (when (str/blank? v) (fail! :bad-field {:field k :value v :expected describe}))
    (when-not (re-matches pattern v)
      (fail! :bad-field {:field k :value v :expected describe}))
    v))

;; --- keys --------------------------------------------------------------------

(defn parse-key-spec
  "Splits `<alg>:<base64url>` (the `knowledgebase.cosmos-id` grammar, reused
  verbatim rather than re-invented) into `{:alg \"ed25519\" :key-bytes \"<b64url>\"}`.

  Throws ex-info `:unsupported-alg` (naming the algorithm) or `:bad-key-encoding`."
  [spec]
  (when-not (and (string? spec) (str/includes? spec ":"))
    (fail! :bad-key-encoding {:spec spec}))
  (let [[alg b64] (str/split spec #":" 2)]
    (when-not (contains? supported-algs alg)
      (fail! :unsupported-alg {:alg alg :supported (vec (sort supported-algs))}))
    (when (str/blank? b64) (fail! :bad-key-encoding {:spec spec}))
    (try (b64url-decode b64)
         (catch Exception e
           (fail! :bad-key-encoding {:spec spec :message (.getMessage e)})))
    {:alg alg :key-bytes b64}))

(defn key-id-of
  "The CosmosId fingerprint of a key: SHA-256 over the algorithm-tagged canonical
  key encoding, 64 hex — the SAME id `knowledgebase.cosmos-id` mints, so an
  operator that owns a cosmos shares one identity space with it."
  [alg ^String key-bytes-b64]
  (cid/key-id alg (b64url-decode key-bytes-b64)))

(defn public-key
  "Reconstructs the `java.security.PublicKey` from a key spec. Throws
  `:bad-key-encoding` when the bytes are not a key of that algorithm."
  [spec]
  (let [{:keys [alg key-bytes]} (parse-key-spec spec)]
    (try
      (-> (KeyFactory/getInstance (signature-alg alg))
          (.generatePublic (X509EncodedKeySpec. (b64url-decode key-bytes))))
      (catch Exception e
        (fail! :bad-key-encoding {:spec spec :message (.getMessage e)})))))

;; --- the Prosopon record -----------------------------------------------------

(defn- validate-declaration
  "Structural validation of one entry, BEFORE any key material is touched, so a
  malformed declaration reports the malformed declaration."
  [id config]
  (when-not (and (string? id) (re-matches id-pattern id))
    (fail! :bad-principal-id {:id id}))
  ;; a record with no key spec at all says so, rather than surfacing later as an
  ;; encoding error about `nil` (which names the wrong problem)
  (when (nil? (:key config))
    (fail! :missing-key {:id id}))
  (let [kind (or (:kind config) :operator)]
    (when-not (contains? #{:operator :agent} kind)
      (fail! :bad-principal-kind {:id id :kind kind}))
    (let [obo (:on-behalf-of config)]
      (cond
        (and (= :operator kind) (some? obo))
        (fail! :on-behalf-of-on-operator {:id id :on-behalf-of obo})

        (and (= :agent kind) (nil? obo))
        (fail! :missing-on-behalf-of {:id id})

        (and (= :agent kind) (not (and (string? obo) (re-matches id-pattern obo))))
        (fail! :bad-on-behalf-of {:id id :on-behalf-of obo})

        :else nil))
    (let [autonomy (or (:autonomy config) :interactive)]
      (when-not (contains? #{:interactive :autonomous} autonomy)
        (fail! :bad-autonomy {:id id :autonomy autonomy})))
    kind))

(defn parse-principals
  "Builds `{id -> Prosopon}` from an operator-provisioned config map — the repo's
  EDN config idiom (string or keyword keys and values, like
  `knowledgebase.store.koine/registry-from-config`):

      {\"ada\"        {:kind :operator :key \"ed25519:<base64url>\"}
       \"ada/scribe\" {:kind :agent    :key \"ed25519:<base64url>\"
                      :on-behalf-of \"ada\" :autonomy :interactive}}

  THROWS on any malformed entry (a bad principals file must fail boot):
  `:not-a-map`, `:missing-key` (a record with no key spec),
  `:bad-principal-id`, `:bad-principal-kind`,
  `:on-behalf-of-on-operator`, `:missing-on-behalf-of`, `:bad-on-behalf-of`,
  `:bad-autonomy`, `:unknown-delegate` (an agent bound to a non-operator),
  `:unsupported-alg`, `:bad-key-encoding` (including key BYTES that are not a
  key of the declared algorithm — a bogus key must fail boot, not the first
  write).

  `:enabled` (default true) is the revocation lever: disabling a record is how a
  compromised agent's key is withdrawn."
  [config]
  (when-not (map? config)
    (fail! :not-a-map {:config config}))
  (let [entries (reduce-kv (fn [acc k v]
                             ;; a non-named key (a number, nil) would make `name`
                             ;; throw a raw ClassCastException/NPE; it is a bad id
                             (when-not (or (string? k) (keyword? k))
                               (fail! :bad-principal-id {:id k}))
                             (assoc acc (name k) v))
                           {} config)]
    (doseq [[id cfg] entries]
      (validate-declaration id cfg))
    (doseq [[id cfg] entries
            :when (= :agent (:kind cfg))]
      (let [delegate (get entries (:on-behalf-of cfg))]
        (when-not (and (some? delegate) (= :operator (:kind delegate)))
          (fail! :unknown-delegate {:id id :on-behalf-of (:on-behalf-of cfg)}))))
    (reduce-kv
     (fn [acc id cfg]
       (let [kind (or (:kind cfg) :operator)
             spec (:key cfg)
             {:keys [alg key-bytes]} (parse-key-spec spec)
             ;; boot-time proof the bytes ARE a key of that algorithm: without
             ;; this the record boots with a bogus key-id and only fails at first
             ;; use, as an indistinguishable `:bad-signature`
             _    (public-key spec)]
         (assoc acc id
                {:id          id
                 :kind        kind
                 :on-behalf-of (when (= :agent kind) (:on-behalf-of cfg))
                 :autonomy    (when (= :agent kind) (or (:autonomy cfg) :interactive))
                 :enabled?    (not (false? (:enabled cfg)))
                 :alg         alg
                 :key         spec
                 :key-id      (key-id-of alg key-bytes)})))
     {}
     entries)))

;; --- canonical argument form -------------------------------------------------

(declare form)

(defn- form [x]
  (cond
    (nil? x)      (fail! :nil-in-args {:value nil})
    (map? x)      (str "{" (str/join ", " (sort (map (fn [[k v]] (str (form k) " " (form v))) x))) "}")
    (set? x)      (str "#{" (str/join " " (sort (map form x))) "}")
    (or (vector? x) (seq? x)) (str "[" (str/join " " (map form x)) "]")
    (or (string? x) (keyword? x) (symbol? x) (number? x) (boolean? x) (char? x)) (pr-str x)
    :else         (fail! :unsupported-args-value {:value x})))

(defn canonical-args-form
  "The canonical, order-independent string form of a request's arguments. See the
  namespace docstring. Throws `:nil-in-args` / `:unsupported-args-value`."
  [args]
  (form args))

(defn args-digest
  "SHA-256 hex of `canonical-args-form` — the quantity the canonical request
  commits to in place of the arguments themselves."
  [args]
  (sha256-hex (canonical-args-form args)))

;; --- the canonical request ---------------------------------------------------

(defn ^String canonical-request
  "The exact string whose UTF-8 bytes are signed. Deterministic and reproducible
  by an independent implementer from the design document alone.

  Throws `:missing-field` (absent or nil) / `:bad-field` (out of alphabet) —
  never emits a partial line."
  [request]
  (when-not (map? request) (fail! :not-a-map {:request request}))
  (let [principal   (require-string request :principal id-pattern "a principal id")
        obo         (require-string request :on-behalf-of
                                    (re-pattern (str "(?:-|" id-pattern ")"))
                                    "an id or -")
        op          (let [o (require-field request :op)]
                      (when-not (or (keyword? o) (string? o))
                        (fail! :bad-field {:field :op :value o :expected "a keyword or string"}))
                      (let [n (name o)]
                        (when-not (re-matches op-pattern n)
                          (fail! :bad-field {:field :op :value o :expected "an op name"}))
                        n))
        args        (let [a (require-field request :args)]
                      (when-not (map? a)
                        (fail! :bad-field {:field :args :value a :expected "a map"}))
                      a)
        target      (require-string request :target
                                    (re-pattern (str "(?:-|" target-pattern ")"))
                                    "a target id or -")
        nonce       (require-string request :nonce nonce-pattern "a base64url nonce")
        ts          (let [t (require-field request :timestamp)]
                      (when-not (and (integer? t) (not (neg? t)))
                        (fail! :bad-field {:field :timestamp :value t :expected "epoch seconds"}))
                      (str t))
        transport   (let [t (require-field request :transport)]
                      (when-not (keyword? t)
                        (fail! :bad-field {:field :transport :value t :expected "a keyword"}))
                      (when-not (contains? transports (name t))
                        (fail! :bad-field {:field :transport :value t
                                           :expected (vec (sort transports))}))
                      (name t))]
    (str "kb-request|" version-tag
         "|principal=" principal
         "|on-behalf-of=" obo
         "|op=" op
         "|args=" (args-digest args)
         "|target=" target
         "|nonce=" nonce
         "|ts=" ts
         "|transport=" transport)))

(defn canonical-request-bytes
  "The exact bytes signed: UTF-8 of `canonical-request`."
  ^bytes [request]
  (.getBytes (canonical-request request) StandardCharsets/UTF_8))

;; --- signing and verifying ---------------------------------------------------

(defn sign-request
  "Attaches `:signature` (base64url) to `request`, made with `private-key` over
  the canonical bytes. Pure computation; throws the same typed errors as
  `canonical-request` when the request cannot be committed to."
  [request private-key]
  (let [bytes  (canonical-request-bytes request)
        signer (Signature/getInstance (private-key-alg private-key))]
    (.initSign signer private-key)
    (.update signer bytes)
    (assoc request :signature (b64url-encode (.sign signer)))))

(defn- refusal [cause] {:status :error :cause cause})

(defn- malformed->refusal [e]
  (let [d (ex-data e)]
    (if (and (map? d) (:cause d))
      (refusal {(:cause d) (dissoc d :cause)})
      (refusal :malformed-request))))

(defn verify-request
  "Verifies a signed request against `principals`. Returns

      {:status :ok    :result {:principal <Prosopon> :on-behalf-of <id|nil>
                               :op <kw> :target <s> :nonce <s> :timestamp <n>
                               :transport <kw> :bytes <canonical string>}}
      {:status :error :cause  <keyword | one-entry map>}

  Refusals, in check order: `:missing-now`, `:missing-seen`, `:unknown-principal`,
  `:principal-disabled`, `:unsupported-alg`, `:on-behalf-of-mismatch`,
  `:bad-signature`, `:stale-request`, `:replay`. A malformed request becomes a
  one-entry cause map rather than a throw.

  `opts`: `:principals` (id -> Prosopon), `:now` (epoch SECONDS, required),
  `:seen` (a set of `[principal nonce]`, required), `:window` (seconds, default
  `default-window-seconds`). PURE: the clock and the nonce cache are inputs, so
  there is no hidden state and no silent no-op replay check.

  The signature is verified BEFORE the nonce cache is consulted, so a forger
  cannot poison another principal's cache."
  [request {:keys [principals now window seen]
            :or   {window default-window-seconds}}]
  (let [canon (try (canonical-request request) (catch Exception e (malformed->refusal e)))]
    (if (map? canon)
      canon
      (let [pid (:principal request)
            rec (get principals pid)]
        (cond
          (nil? now)   (refusal :missing-now)
          (nil? seen)  (refusal :missing-seen)
          (nil? rec)   (refusal {:unknown-principal {:principal pid}})
          (false? (:enabled? rec)) (refusal {:principal-disabled {:principal pid}})

          (not (contains? supported-algs (:alg rec)))
          (refusal {:unsupported-alg {:principal pid :alg (:alg rec)
                                      :supported (vec (sort supported-algs))}})

          ;; A signed delegation claim must still match the CURRENT binding: an
          ;; operator sends `-`; an agent sends its delegator's id.
          (not= (or (:on-behalf-of rec) "-") (:on-behalf-of request))
          (refusal {:on-behalf-of-mismatch {:principal pid
                                            :claimed (:on-behalf-of request)
                                            :bound (:on-behalf-of rec)}})

          (not (try
                 (let [verifier (Signature/getInstance
                                 (signature-alg (:alg rec)))]
                   (.initVerify verifier (public-key (:key rec)))
                   (.update verifier (.getBytes ^String canon StandardCharsets/UTF_8))
                   (.verify verifier (b64url-decode (:signature request))))
                 (catch Exception _ false)))
          (refusal {:bad-signature {:principal pid}})

          (> (Math/abs (long (- now (:timestamp request)))) window)
          (refusal {:stale-request {:timestamp (:timestamp request) :now now
                                    :window window}})

          (contains? seen [pid (:nonce request)])
          (refusal {:replay {:principal pid :nonce (:nonce request)}})

          :else
          {:status :ok
           :result {:principal   rec
                    :on-behalf-of (:on-behalf-of rec)
                    :op           (:op request)
                    :target       (:target request)
                    :nonce        (:nonce request)
                    :timestamp    (:timestamp request)
                    :transport    (:transport request)
                    :bytes        canon}})))))
