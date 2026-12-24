(ns knowledgebase.crawl-test
  "Core slice A, deliverable 2: ONE call lands on a document's hyle leaves and,
  on request, on the LATENT graph over them.

  Shape decided with the maintainer (2026-11-17), not re-decided here:
  compute-at-read over the in-memory adjacency, never a persisted shadow index;
  enumeration is the citation rows plus a transitive flag through nested
  arrangements; the latent answer is the syndesmoi of the held hyle that the
  document itself does not surface — out-arcs by default, the backlink union
  behind a flag; cross-cosmos is v2.

  The fixture is a small docuverse where each expected answer is derivable by
  hand:

    Doc  holds [A B Inner]           (Inner holds [C])
    links:  A -> X        (X outside the member set: latent)
            B -> A        (both members: already surfaced, NOT latent)
            C -> Y        (C is a member only TRANSITIVELY; Y outside: latent)
            Z -> A        (incoming; appears only with :backlinks)"
  (:require [cheshire.core :as json]
            [clojure.edn :as edn]
            [clojure.test :refer [deftest is testing]]
            [knowledgebase.cosmos :as c]
            [knowledgebase.mcp :as mcp]
            [knowledgebase.syntagma :as sy]))

(defn- fixture []
  (atom {:cosmos c/empty-cosmos
         :noema  {}
         :version 0}))

(defn- make-caller [ref]
  (let [id (atom 500)]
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

(defn- universe!
  "Admit the six hyle pieces, compose Inner and Doc, wire the four links.
  Returns the topos map the tests index by NAME."
  [call]
  (let [admit (fn [text]
                (-> (call "kb_admit" {"piece" {"kind" "payload"
                                               "payload" text
                                               "demiourgos" {"name" "ada"}}})
                    :body :topos))
        t-a (admit "member alpha about enfilades")
        t-b (admit "member beta about tumblers")
        t-c (admit "member gamma, nested one level")
        t-x (admit "outside the document, linked from alpha")
        t-y (admit "outside too, linked from gamma")
        t-z (admit "the backlink source")]
    (call "kb_compose" {"title" "Inner" "demiourgos" "ada" "refs" [t-c]})
    (call "kb_compose" {"title" "Doc" "demiourgos" "ada" "refs" [t-a t-b
                                                                (sy/syntagma-topos "Inner" "ada")]})
    (call "kb_link" {"from" t-a "to" t-x})
    (call "kb_link" {"from" t-b "to" t-a})
    (call "kb_link" {"from" t-c "to" t-y})
    (call "kb_link" {"from" t-z "to" t-a})
    {:a t-a :b t-b :c t-c :x t-x :y t-y :z t-z
     :inner (sy/syntagma-topos "Inner" "ada")
     :doc   (sy/syntagma-topos "Doc" "ada")}))

(defn- edges-of [body] (into #{} (map (juxt :from :to) (:latent body))))

(deftest one-call-enumerates-the-hyle-leaves-headers-only
  (let [ref  (fixture)
        call (make-caller ref)
        {:keys [doc a b inner]} (universe! call)
        r    (call "kb_cite" {"topos" doc "members" true})
        body (:body r)]
    (is (false? (:is-error r)) (pr-str body))
    (is (= [a b inner] (mapv :topos (:members body)))
        "arrangement order; a nested arrangement is its own member")
    (is (every? #(= #{:topos :kind :title} (set (keys %))) (:members body))
        "headers only: no payload, no piece, no citation text")
    (is (= [:payload :payload :syntagma] (mapv :kind (:members body))))
    (is (not (contains? body :matches))
        "the crawl answer REPLACES the manifest, so nothing drags quoted text")))

(deftest transitive-pierces-nested-arrangements
  (let [ref  (fixture)
        call (make-caller ref)
        {:keys [doc a b inner c]} (universe! call)
        body (:body (call "kb_cite" {"topos" doc "members" true "transitive" true}))]
    (is (= [a b inner c] (mapv :topos (:members body)))
        "the nested arrangement is still named, and its own leaf follows it")))

(deftest latent-out-arcs-exclude-edges-between-members
  ;; B -> A is already visible from the document (both are members), so it is
  ;; NOT latent; A -> X and C -> Y point outside the member set.
  (let [ref  (fixture)
        call (make-caller ref)
        {:keys [doc a x c y b]} (universe! call)
        body (:body (call "kb_cite" {"topos" doc "members" true
                                     "transitive" true "latent" true}))]
    (is (= #{[a x] [c y]} (edges-of body)))
    (is (not (contains? (edges-of body) [b a]))
        "an edge whose TARGET is a member is already surfaced by the document")
    (is (every? #(= #{:from :to} (set (keys %))) (:latent body))
        "edges only: no payloads, no titles, no third field")))

(deftest the-backlink-union-is-behind-its-flag
  (let [ref  (fixture)
        call (make-caller ref)
        {:keys [doc z a]} (universe! call)
        without (edges-of (:body (call "kb_cite" {"topos" doc "members" true
                                                  "transitive" true "latent" true})))
        with    (edges-of (:body (call "kb_cite" {"topos" doc "members" true
                                                 "transitive" true "latent" true
                                                 "backlinks" true})))]
    (is (not (contains? without [z a])) "incoming edges are opt-in")
    (is (contains? with [z a]) "and the flag adds them, still as pairs only")))

(deftest the-default-citation-manifest-is-unchanged
  (let [ref  (fixture)
        call (make-caller ref)
        {:keys [doc]} (universe! call)
        body (:body (call "kb_cite" {"topos" doc}))]
    (is (vector? (:matches body)) "no flag: the one-hop manifest, as before")
    (is (= 3 (count (:matches body))))))

(deftest any-topos-is-enumerable
  ;; a fragment degrades to a one-entry manifest; the crawl flag does the same
  (let [ref  (fixture)
        call (make-caller ref)
        {:keys [a]} (universe! call)
        body (:body (call "kb_cite" {"topos" a "members" true}))]
    (is (= [a] (mapv :topos (:members body))))
    (is (= [:payload] (mapv :kind (:members body))))))
