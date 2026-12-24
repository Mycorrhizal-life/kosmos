(ns knowledgebase.entity-kinds-test
  "Core slice A, deliverable 1: Person and Organization are REGISTERED kinds
  under `knowledgebase.types.*`, not a corpus dossier CONVENTION.

  The dedup semantics are EpicIntel's (`epicintel/model/entities.py`,
  `normalization.py`, `registry.py`): the canonical key is (type, normalized
  value), and normalization is PER TYPE — person and organization trim only and
  KEEP case. So the same entity lands on the same topos whatever spelling of
  whitespace or author it arrives with, and a case-different spelling is a
  different value (pinned here so a later 'improvement' cannot silently merge
  distinct entities).

  The test drives the MCP surface, not the constructors: a kind that is
  registered but unreachable through `kb_admit` is not a registered kind."
  (:require [cheshire.core :as json]
            [clojure.edn :as edn]
            [clojure.test :refer [deftest is testing]]
            [knowledgebase.cosmos :as c]
            [knowledgebase.mcp :as mcp]))

(defn- fixture []
  (atom {:cosmos c/empty-cosmos
         :noema  {}
         :version 0}))

(defn- make-caller
  "One MCP caller over the pure state, like citation_test's."
  [ref]
  (let [id (atom 900)]
    (fn [name args]
      (let [res (json/parse-string
                 (mcp/handle-line ref
                                  (json/generate-string
                                   {"jsonrpc" "2.0" "id" (swap! id inc)
                                    "method" "tools/call"
                                    "params" {"name" name "arguments" args}}))
                 true)]
        {:is-error (-> res :result :isError)
         :body     (edn/read-string (-> res :result :content first :text))}))))

(defn- admit-entity!
  "Admit an entity of `kind` whose display value is `value`; `spelling` is what
  goes into the payload/title (so the caller can vary whitespace)."
  [call kind value author & [spelling]]
  (call "kb_admit"
        {"piece" {"kind"       kind
                  "title"      (or spelling value)
                  "payload"    (or spelling value)
                  "entity"     {"type"  kind
                                "value" value}
                  "demiourgos" {"name" author}}}))

(deftest a-person-is-addressed-by-its-normalized-value-not-by-its-spelling
  (let [ref  (fixture)
        call (make-caller ref)
        a    (admit-entity! call "person" "Example Person" "example/hartig")
        t    (-> a :body :topos)
        again (admit-entity! call "person" "  Example Person  " "example/hartig"
                             "  Example Person  ")]
    (is (false? (:is-error a)) (pr-str (:body a)))
    (is (string? t) "admission answers an address")
    (testing "the same entity under different whitespace is a COLLISION carrying its address"
      (is (true? (:is-error again)) (pr-str (:body again)))
      (is (= t (get-in again [:body :cause :collision]))
          (str "the refusal NAMES the address the entity already has — the same "
               ":collision-means-present rule every kind obeys")))))

(deftest an-organization-dedups-the-same-way
  (let [ref  (fixture)
        call (make-caller ref)
        a    (admit-entity! call "organization" "Example Org" "example/hartig")
        t    (-> a :body :topos)
        again (admit-entity! call "organization" " Example Org " "example/hartig" " Example Org ")]
    (is (false? (:is-error a)) (pr-str (:body a)))
    (is (= t (get-in again [:body :cause :collision])))))

(deftest normalization-is-per-type-and-case-preserving
  ;; EpicIntel's `strip` for person/organization: trim, KEEP case. Pinned so a
  ;; later case-folding "improvement" cannot merge two distinct values without
  ;; a decision.
  (let [ref  (fixture)
        call (make-caller ref)
        upper (-> (admit-entity! call "person" "Example Person" "example/hartig")
                  :body :topos)
        lower (-> (admit-entity! call "person" "example person" "example/hartig")
                  :body :topos)]
    (is (not= upper lower)
        "case is NOT folded: 'example person' is a different value from 'Example Person'")
    (is (false? (:is-error (admit-entity! call "person" "example person"
                                          "example/hartig"))))))

(deftest kb-lookup-finds-an-entity-by-name-deterministically
  (let [ref  (fixture)
        call (make-caller ref)
        t    (-> (admit-entity! call "person" "Example Person" "example/hartig")
                 :body :topos)
        by-title (call "kb_lookup" {"by" "title" "title" "Example Person"})
        by-text  (call "kb_lookup" {"by" "text" "contains" "Person"})]
    (is (false? (:is-error by-title)) (pr-str (:body by-title)))
    (is (= [t] (mapv :topos (:matches (:body by-title))))
        "exact title match, deterministically")
    (is (= :person (:kind (first (:matches (:body by-title))))))
    (is (some #(= t (:topos %)) (:matches (:body by-text)))
        "whole-word containment reaches it")
    (testing "a fuzzy-ish near miss is EMPTY, never ranked"
      (is (empty? (:matches (:body (call "kb_lookup" {"by" "title"
                                                      "title" "Example"}))))))))

(deftest an-entity-is-searchable-content-with-no-envelope
  (let [ref  (fixture)
        call (make-caller ref)
        a    (admit-entity! call "person" "Example Person" "example/hartig"
                            "Example Person")
        t    (-> a :body :topos)]
    (is (not (contains? (:body a) :unsearchable))
        "an entity carries its value as text, so no search mode is blind to it")
    (let [s (call "kb_search" {"query" "person" "mode" "lexical"})]
      (is (= [t] (mapv :topos (:body s))) "the name is a term of the entity"))))
