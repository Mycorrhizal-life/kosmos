(ns knowledgebase.cosmos-id
  "F1: CosmosId — the identity of a cosmos.

  CosmosId is a public-key fingerprint: SHA-256 over an algorithm-tagged
  canonical key encoding (`alg | len | key`), 64 hex — the same shape as a
  topos. The fingerprint is self-certifying; a DNS domain is only a discovery
  alias that resolves to it.

  DNS discovery uses `_kosmosid.<domain>` TXT records in key=value form:

      v=kosmosid1; id=<64hex>; key=<alg>:<base64url>; rel=<endpoint>; policy=<hash>

  Parsing is pure; DNS/HTTP fetching belongs to an edge adapter."
  (:require [clojure.string :as str]
            [knowledgebase.topos :as topos])
  (:import (java.util Base64)))

(defn- b64url [^bytes b]
  (.encodeToString (Base64/getUrlEncoder) b))

(defn canonical-key-encoding
  "The algorithm-tagged canonical bytes, as a string: `alg | len | base64url`.
  The algorithm is committed by the fingerprint, so key-type changes are
  visible in the id."
  [alg ^bytes key-bytes]
  (str alg "|" (alength key-bytes) "|" (b64url key-bytes)))

(defn key-id
  "The CosmosId fingerprint for a public key: SHA-256 of the algorithm-tagged
  canonical encoding."
  [alg key-bytes]
  (topos/of (canonical-key-encoding alg key-bytes)))

(defn valid-key-id?
  "True for a well-formed 64-hex fingerprint."
  [x]
  (topos/valid? x))

(defn dns-name
  "The TXT lookup label for a domain: `_kosmosid.<domain>`."
  [domain]
  (str "_kosmosid." domain))

(defn- parse-fields
  "Semicolon-separated key=value fields, whitespace-tolerant."
  [s]
  (->> (str/split (str s) #";")
       (map str/trim)
       (remove str/blank?)
       (map (fn [kv]
              (let [[k v] (str/split kv #"=" 2)]
                [(str/trim k) (some-> v str/trim)])))
       (into {})))

(defn parse-txt-record
  "Parses one `_kosmosid` TXT record into
  {:version :id :alg :key-bytes :rel :policy}, or ::invalid when the version
  is unknown, required fields are missing, or the declared id does not match
  the key's fingerprint. Unknown fields are ignored."
  [s]
  (let [f (parse-fields s)]
    (if (not= "kosmosid1" (get f "v"))
      ::invalid
      (let [id       (get f "id")
            key-spec (get f "key")
            [alg b64] (when key-spec (str/split key-spec #":" 2))]
        (cond
          (or (nil? id) (nil? alg) (nil? b64)) ::invalid
          (not (valid-key-id? id))             ::invalid
          :else
          (let [key-bytes (try (.decode (Base64/getUrlDecoder) b64)
                               (catch Exception _ nil))]
            (if (nil? key-bytes)
              ::invalid
              (if (not= (key-id alg key-bytes) id)
                ::invalid
                {:version   "kosmosid1"
                 :id        id
                 :alg       alg
                 :key-bytes (vec key-bytes)
                 :rel       (get f "rel")
                 :policy    (get f "policy")}))))))))

(defn parse-txt-records
  "Parses a seq of TXT strings into {:records [...] :errors [...]}. Multiple
  valid records are how key rotation is expressed."
  [records]
  (reduce (fn [acc r]
            (let [p (parse-txt-record r)]
              (if (= ::invalid p)
                (update acc :errors conj r)
                (update acc :records conj p))))
          {:records [] :errors []}
          records))
