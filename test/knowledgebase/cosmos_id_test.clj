(ns knowledgebase.cosmos-id-test
  "F1: CosmosId is a public-key fingerprint (SHA-256 over an algorithm-tagged
  canonical key encoding) plus DNS `_kosmosid.<domain>` TXT discovery."
  (:require [clojure.test :refer [deftest is testing]]
            [knowledgebase.cosmos-id :as cid]))

(def ^:private ed25519-key (byte-array 32))

(defn- b64url [^bytes b]
  (.encodeToString (java.util.Base64/getUrlEncoder) b))

(deftest key-id-is-deterministic-and-algorithm-tagged
  (let [a (cid/key-id "ed25519" ed25519-key)
        b (cid/key-id "ed25519" ed25519-key)
        c (cid/key-id "rsa" ed25519-key)]
    (is (= a b))
    (is (cid/valid-key-id? a))
    (is (not= a c) "the algorithm is part of the fingerprint")))

(deftest parses-a-kosmosid-txt-record
  (let [id  (cid/key-id "ed25519" ed25519-key)
        rec (str "v=kosmosid1; id=" id "; key=ed25519:" (b64url ed25519-key)
                 "; rel=https://kb.example/mcp; policy=" id)
        p   (cid/parse-txt-record rec)]
    (is (= "kosmosid1" (:version p)))
    (is (= id (:id p)))
    (is (= "ed25519" (:alg p)))
    (is (= (seq ed25519-key) (seq (:key-bytes p))))
    (is (= "https://kb.example/mcp" (:rel p)))
    (is (= id (:policy p)))))

(deftest txt-record-parsing-rejects-inconsistency
  (testing "id must match the key fingerprint"
    (let [rec (str "v=kosmosid1; id=" (apply str (repeat 64 "0"))
                   "; key=ed25519:" (b64url ed25519-key))]
      (is (= ::cid/invalid (cid/parse-txt-record rec)))))
  (testing "wrong version"
    (is (= ::cid/invalid (cid/parse-txt-record "v=kb1; id=x; key=ed25519:AA"))))
  (testing "missing key"
    (is (= ::cid/invalid (cid/parse-txt-record "v=kosmosid1; id=x"))))
  (testing "unknown fields are ignored"
    (let [id (cid/key-id "ed25519" ed25519-key)
          rec (str "v=kosmosid1; id=" id "; key=ed25519:" (b64url ed25519-key)
                   "; future=whatever")]
      (is (some? (cid/parse-txt-record rec))))))

(deftest parses-multiple-txt-records
  (let [id (cid/key-id "ed25519" ed25519-key)
        rec (str "v=kosmosid1; id=" id "; key=ed25519:" (b64url ed25519-key))
        out (cid/parse-txt-records [rec "garbage"])]
    (is (= 1 (count (:records out))))
    (is (= 1 (count (:errors out))))))

(deftest dns-name-uses-the-kosmosid-label
  (is (= "_kosmosid.example.com" (cid/dns-name "example.com")))
  (is (= "_kosmosid.sub.example.org" (cid/dns-name "sub.example.org"))))
