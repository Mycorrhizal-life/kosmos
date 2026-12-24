(ns knowledgebase.authority-test
  "The surface-neutral enforcement core, tested as a PURE module: no state-ref,
  no I/O. Every refusal is asserted in its PLAIN shape (`{:unauthenticated …}`),
  because wrapping into MCP framing is the surface's job, not the core's."
  (:require [clojure.test :refer [deftest is testing]]
            [knowledgebase.authority :as auth]
            [knowledgebase.identity :as id])
  (:import (java.nio.charset StandardCharsets)
           (java.security KeyPairGenerator)
           (java.util Base64)))

(def ^:private write-tool->op
  "The surface-supplied catalogue→op relation the core is handed as a VALUE."
  {"kb_admit" :hyle.admit "kb_fork" :ekdosis.fork})

(defn- b64url [^bytes b] (.encodeToString (Base64/getUrlEncoder) b))
(defn- kp [] (.generateKeyPair (KeyPairGenerator/getInstance "Ed25519")))
(defn- pub-spec [k] (str "ed25519:" (b64url (.getEncoded (.getPublic k)))))
(defn- fixed-nonce [] (b64url (.getBytes "authority-test-nonce" StandardCharsets/UTF_8)))

(defn- envelope-for
  "The `_kb_request` envelope a client would send: a signed canonical request,
  keyed `:ts` as the wire does."
  [tool-name principal args private-key ts]
  (let [req {:principal    principal
             :on-behalf-of "-"
             :op           tool-name
             :args         args
             :target       "-"
             :nonce        (fixed-nonce)
             :timestamp    ts
             :transport    :stdio}
        signed (id/sign-request req private-key)]
    (assoc signed :ts (:timestamp signed))))

(defn- actor-opts
  "The pure core's actor-derivation inputs, with the surface-supplied values."
  [principals tool-name arguments]
  {:principals     principals
   :requester      :anonymous
   :seen           #{}
   :window         120
   :now            1000
   :transport      :stdio
   :tool-name      tool-name
   :arguments      arguments
   :write-tool->op write-tool->op})

;; --- the verb axis ------------------------------------------------------------

(deftest the-verb-axis-classifies-mutation
  (is (auth/mutating-call? write-tool->op "kb_admit" {}))
  (is (not (auth/mutating-call? write-tool->op "kb_hyle_get" {})))
  (testing "the one read-shaped WRITE: resolve with materialize"
    (is (auth/mutating-call? write-tool->op "kb_resolve" {:materialize true}))
    (is (not (auth/mutating-call? write-tool->op "kb_resolve" {}))))
  (testing "derived/administrative mutations are not content writes"
    (is (not (auth/mutating-call? write-tool->op "kb_persist" {})))
    (is (not (auth/mutating-call? write-tool->op "kb_embed" {})))))

;; --- P1: actor derivation -----------------------------------------------------

(deftest an-unsigned-write-refuses-and-a-signed-one-derives-the-actor
  (let [k          (kp)
        principals (id/parse-principals {"ada" {:kind :operator :key (pub-spec k)}})
        args       {:piece {:kind "block"}}]
    (testing "absent envelope on a mutating call is refused :unauthenticated"
      (let [r (auth/effective-actor (actor-opts principals "kb_admit" args))]
        (is (= {:unauthenticated {:op "kb_admit"}} (:refusal r)))))
    (testing "absent envelope on a READ is carried as the dev-path requester"
      (let [r (auth/effective-actor (actor-opts principals "kb_hyle_get" args))]
        (is (= :anonymous (get-in r [:actor :requester])))
        (is (nil? (get-in r [:actor :kind])))))
    (testing "a signed envelope derives the actor from the VERIFIED record"
      (let [env (envelope-for "kb_admit" "ada" (auth/strip-envelope args)
                              (.getPrivate k) 1000)
            r   (auth/effective-actor
                 (actor-opts principals "kb_admit" (assoc args "_kb_request" env)))]
        (is (= "ada" (get-in r [:actor :requester])))
        (is (= :operator (get-in r [:actor :kind])))
        (is (nil? (get-in r [:actor :on-behalf-of])) "an operator delegates to nobody")
        (is (= (get-in principals ["ada" :key-id]) (get-in r [:actor :key-id]))
            ":key-id rides the actor — the author rule compares against it")
        (is (= ["ada" (:nonce env)] (:nonce r)))))))

(deftest an-envelope-that-does-not-match-the-channel-is-refused
  (let [k          (kp)
        principals (id/parse-principals {"ada" {:kind :operator :key (pub-spec k)}})
        env        (envelope-for "kb_admit" "ada" {} (.getPrivate k) 1000)
        r          (auth/effective-actor
                    (assoc (actor-opts principals "kb_admit" {"_kb_request" env})
                           :transport :http))]
    (is (= {:signed :stdio :local :http}
           (get-in r [:refusal :unverified-request :cause :transport-mismatch])))
    (is (= "kb_admit" (get-in r [:refusal :unverified-request :op])))))

(deftest a-replayed-nonce-is-refused
  (let [k          (kp)
        principals (id/parse-principals {"ada" {:kind :operator :key (pub-spec k)}})
        env        (envelope-for "kb_admit" "ada" {} (.getPrivate k) 1000)
        r          (auth/effective-actor
                    (assoc (actor-opts principals "kb_admit" {"_kb_request" env})
                           :seen #{["ada" (:nonce env)]}))]
    (is (= "ada" (get-in r [:refusal :unverified-request :cause :replay :principal])))
    (is (= (:nonce env) (get-in r [:refusal :unverified-request :cause :replay :nonce])))))

;; --- the nonce cache is a value transform -------------------------------------

(deftest the-nonce-cache-is-pure-and-window-bounded
  (let [seen {["ada" "old"] 100 ["ada" "fresh"] 900}
        out  (auth/record-nonce seen ["ada" "n"] 1000 120)]
    (is (= {["ada" "fresh"] 900 ["ada" "n"] 1000} out))
    (is (= 2 (count seen)) "the input map is untouched — no swap!")
    (is (= #{["ada" "fresh"] ["ada" "n"]} (auth/fresh-seen out 1000 120)))
    (is (= #{} (auth/fresh-seen {["ada" "stale"] 1} 1000 120)))))

;; --- P2: the authority gate ---------------------------------------------------

(deftest the-gate-decides-on-the-verb-axis-and-asks-the-catalogue-first
  (let [grants [{:grantee "ada" :target "local" :verbs #{:read :write} :topos "tg"}
                {:grantee "bob" :target "local" :verbs #{:read} :topos "tr"}]
        base   {:grants grants :write-tool->op write-tool->op}]
    (testing "no grant in force => the gate does not exist"
      (is (= {} (auth/authority-gate (assoc base :grants [] :actor {:requester "ada"}
                                            :tool-name "kb_admit" :arguments {}
                                            :known-tool? true)))))
    (testing "an unknown tool keeps its honest answer: not an ungranted verb"
      (is (= {} (auth/authority-gate (assoc base :actor {:requester "ada"}
                                            :tool-name "kb_nope" :arguments {}
                                            :known-tool? false)))))
    (testing "the exempt tools do not demand a verb"
      (is (= {} (auth/authority-gate (assoc base :actor {:requester "ada"}
                                            :tool-name "kb_persist" :arguments {}
                                            :known-tool? true))))
      (is (= {} (auth/authority-gate (assoc base :actor {:requester "bob"}
                                            :tool-name "kb_embed" :arguments {}
                                            :known-tool? true)))))
    (testing "a held :write yields the chain the write records"
      (let [r (auth/authority-gate (assoc base :actor {:requester "ada" :kind :operator}
                                          :tool-name "kb_admit" :arguments {}
                                          :known-tool? true))]
        (is (= {:actor "ada" :authority "tg" :verb :write :kind :operator}
               (:authority r)))))
    (testing "a read-shaped call needs only :read"
      (let [r (auth/authority-gate (assoc base :actor {:requester "bob"}
                                          :tool-name "kb_hyle_get" :arguments {}
                                          :known-tool? true))]
        (is (= :read (get-in r [:authority :verb])))
        (is (= "tr" (get-in r [:authority :authority])))))
    (testing "a :read-only grantee is REFUSED a write, with the honest cause"
      (let [r (auth/authority-gate (assoc base :actor {:requester "bob"}
                                          :tool-name "kb_admit" :arguments {}
                                          :known-tool? true))]
        (is (= :not-granted (first (keys (:refusal r)))))
        (is (= :write (get-in r [:refusal :not-granted :needs])))
        (is (= #{:read} (get-in r [:refusal :not-granted :held])))))
    (testing "an ungranted actor holds nothing"
      (let [r (auth/authority-gate (assoc base :actor {:requester "carol"}
                                          :tool-name "kb_admit" :arguments {}
                                          :known-tool? true))]
        (is (= #{} (get-in r [:refusal :not-granted :held])))
        (is (= "carol" (get-in r [:refusal :not-granted :requester])))))))

;; --- P2: the minting rules -----------------------------------------------------

(deftest minting-a-grant-requires-an-operator
  (let [a-grant   {:kind :grant
                   :payload {:grantee "ada/scribe" :target "local"
                             :verbs ["read" "write"]}}
        agent     {:requester "ada/scribe" :kind :agent
                   :on-behalf-of "ada" :autonomy :interactive}
        operator  {:requester "ada" :kind :operator}]
    (testing "an agent admitting a grant is refused :not-an-operator"
      (let [r (auth/grant-admission-refusal {:tool-name "kb_admit"
                                             :arguments {:piece a-grant}
                                             :actor agent :parent nil})]
        (is (= :not-an-operator (first (keys r))))
        (is (= :operator (get-in r [:not-an-operator :required :kind])))))
    (testing "an operator's well-formed grant is admissible"
      (is (nil? (auth/grant-admission-refusal {:tool-name "kb_admit"
                                               :arguments {:piece a-grant}
                                               :actor operator :parent nil}))))
    (testing "a non-grant admit is not this rule's business"
      (is (nil? (auth/grant-admission-refusal
                 {:tool-name "kb_admit"
                  :arguments {:piece {:kind "block" :payload "x"}}
                  :actor agent :parent nil}))))
    (testing "a grant forked with a well-formed NON-grant piece is refused :bad-grant"
      (let [r (auth/grant-admission-refusal
               {:tool-name "kb_fork"
                :arguments {:piece {:kind "block" :payload "x"}}
                :actor operator :parent a-grant})]
        (is (= :not-a-grant (get-in r [:bad-grant :reason])))))
    (testing "a malformed grant is refused before it can land"
      (let [r (auth/grant-admission-refusal
               {:tool-name "kb_admit"
                :arguments {:piece {:kind :grant
                                    :payload {:grantee "x" :verbs ["nonsense"]}}}
                :actor operator :parent nil})]
        (is (= :unknown-verb (get-in r [:bad-grant :reason])))))))

;; --- the author rule (landed `a702b3a`) ---------------------------------------

(deftest the-author-is-derived-or-a-contradiction-is-refused
  (let [k          (kp)
        principals (id/parse-principals {"ada" {:kind :operator :key (pub-spec k)}})
        actor      {:requester "ada" :kind :operator
                    :key-id    (get-in principals ["ada" :key-id])}]
    (testing "no author supplied -> DERIVED from the signer"
      (let [r (auth/attribute-author {:principals principals :actor actor
                                      :tool-name "kb_admit"
                                      :arguments {:piece {:kind "block"}}})]
        (is (= "ada" (get-in r [:arguments :piece :demiourgos])))))
    (testing "an author that CONTRADICTS the signer is refused, naming both"
      (let [r (auth/attribute-author
               {:principals principals :actor actor :tool-name "kb_admit"
                :arguments {:piece {:kind "block"
                                    :demiourgos {:name "someone-else"}}}})]
        (is (= :demiourgos-mismatch (first (keys (:refusal r)))))
        (is (= "someone-else" (get-in r [:refusal :demiourgos-mismatch :claimed])))
        (is (= "ada" (get-in r [:refusal :demiourgos-mismatch :verified])))))
    (testing "a supplied author that NAMES the signer stands"
      (let [r (auth/attribute-author
               {:principals principals :actor actor :tool-name "kb_admit"
                :arguments {:piece {:kind "block" :demiourgos {:name "ada"}}}})]
        (is (nil? (:refusal r)))
        (is (= "ada" (get-in r [:arguments :piece :demiourgos])))))
    (testing "a :key that is not the verified :key-id is refused too"
      (let [r (auth/attribute-author
               {:principals principals :actor actor :tool-name "kb_admit"
                :arguments {:piece {:kind "block"
                                    :demiourgos {:name "ada" :key "deadbeef"}}}})]
        (is (= :demiourgos-mismatch (first (keys (:refusal r)))))
        (is (= "deadbeef" (get-in r [:refusal :demiourgos-mismatch :claimed-key])))
        (is (= (:key-id actor) (get-in r [:refusal :demiourgos-mismatch :verified-key])))))
    (testing "the DEV path (no principals) leaves the claim exactly as it was"
      (let [r (auth/attribute-author {:principals {} :actor {:requester :anonymous}
                                      :tool-name "kb_admit"
                                      :arguments {:piece {:kind "block"
                                                          :demiourgos {:name "anyone"}}}})]
        (is (nil? (:refusal r)))
        (is (= {:name "anyone"} (get-in r [:arguments :piece :demiourgos])))))
    (testing "a tool with no author slot is untouched"
      (is (= {:x 1} (:arguments (auth/attribute-author {:principals principals
                                                        :actor actor
                                                        :tool-name "kb_page"
                                                        :arguments {:x 1}})))))))

;; --- the envelope rebuild ------------------------------------------------------

(deftest the-envelope-rebuilds-the-canonical-request
  (let [r (auth/envelope->request "kb_admit" {:piece {:kind "block"}}
                                  {:principal "ada" :nonce "n" :ts 42
                                   :transport "stdio" :signature "sig"})]
    (is (= "kb_admit" (:op r)))
    (is (= "-" (:on-behalf-of r)) "an operator acts for itself")
    (is (= "-" (:target r)) "the local surface has no target")
    (is (= :stdio (:transport r)) "a wire string becomes the keyword the signature commits to")
    (is (= {:piece {:kind "block"}} (:args r)))
    (is (= 42 (:timestamp r)))
    (is (nil? (auth/transport-mismatch :stdio :stdio)))
    (is (nil? (auth/transport-mismatch :stdio "stdio")) "non-keywords never mismatch")
    (is (= {:transport-mismatch {:signed :stdio :local :http}}
           (auth/transport-mismatch :stdio :http)))))
