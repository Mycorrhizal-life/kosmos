(ns knowledgebase.topos
  "Topos (τόπος, 'place'): the content-addressed identity of a piece of hyle.

  After Java retirement (Phase 6 complete) a topos is PLAIN DATA: the SHA-256
  hex digest itself. No wrapper object, no interop — topoi are EDN-native,
  so they serialize for free, work as map keys and set members, and the whole
  universe is printable/readable without a codec layer.

  Identity recipe (unchanged since Phase 1): type | provenance | payload."
  (:import (java.nio.charset StandardCharsets)
           (java.security MessageDigest)))

(defn valid?
  "True when `s` is a well-formed 64-char lowercase hex digest."
  [s]
  (and (string? s) (some? (re-matches #"[0-9a-f]{64}" s))))

(defn- sha256-hex ^String [^String s]
  (let [d (.digest (MessageDigest/getInstance "SHA-256")
                   (.getBytes s StandardCharsets/UTF_8))]
    (apply str (map #(format "%02x" %) d))))

(defn of
  "Digests a canonical string into a topos. Deterministic: equal canonical
  forms always yield equal topoi — this is what makes content knowably
  the same across processes, stores and cosmoi."
  [canonical]
  (sha256-hex canonical))

(defn of-value
  "Identity-preserving pass-through for an ALREADY-DIGESTED value (stores,
  wire formats). Validates; never re-hashes."
  [digest]
  (if (valid? digest)
    digest
    (throw (ex-info "not a valid topos digest" {:got digest}))))
