(ns knowledgebase.relation-fold-test
  "TS2 (row qitem-20261119181703-572c9025b39aecef): the fold is an ADDITIVE read
  capability on kb_links_from / kb_links_backlinks, and kb_stats reports relation
  hyle apart from content.

  Acceptance pinned here:
    - one call per endpoint answers every motif it participates in (the showcase's
      16-motif shape), with the type NAME, the other end, the direction and the
      withdrawal state;
    - a store with no relation pieces answers EXACTLY as before (a plain vector,
      no new keys) — the additive-wire rule;
    - a half-written motif is INVISIBLE (both ordinary links required), which is
      what makes publish-last safe;
    - :content-hyle = total minus relation architecture;
    - determinism: same store, same call, same bytes."
  (:require [cheshire.core :as json]
            [clojure.edn :as edn]
            [clojure.test :refer [deftest is testing]]
            [knowledgebase.cosmos :as c]
            [knowledgebase.mcp :as mcp]))

(defn- fixture [] (atom {:cosmos c/empty-cosmos :noema {} :version 0}))

(defn- make-caller [ref]
  (let [id (atom 1200)]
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

(defn- hex [ch] (apply str (repeat 64 ch)))

(defn- admit! [call kind extra]
  (call "kb_admit" {"piece" (merge {"kind" kind "demiourgos" {"name" "example/ada"}}
                                   extra)}))

(defn- topos-of [r] (get-in r [:body :topos]))

(defn- block!
  "A real admitted piece, so `kb_links_from` answers (an absent address is a
  refusal by design)."
  [call text]
  (topos-of (admit! call "block"
                    {"title" text
                     "payload" (str "block|paragraph|text=" text)
                     "block" {"kind" "paragraph" "text" text}})))

(defn- link! [call from to]
  (let [r (call "kb_link" {"from" from "to" to})]
    (is (false? (:is-error r)) (pr-str (:body r)))
    r))

(defn- motif!
  "Admits type T and assertion A --type-> B by `author`, links the motif
  (A->assertion, assertion->B, assertion->type) and returns
  {:type t :from a :to b :assertion p}. `link-ends?` false leaves the far link out."
  ([ref call t a b] (motif! ref call t a b "example/ada" true))
  ([ref call t a b author link-ends?]
   (let [p (topos-of (admit! call "relation-assertion"
                             {"title" "assertion"
                              "relation" t "from" a "to" b
                              "demiourgos" {"name" author}}))]
     (is (string? p) (pr-str p))
     (link! call a p)
     (link! call p t)
     (when link-ends? (link! call p b))
     {:type t :from a :to b :assertion p})))

(defn- by-assertion [relations] (into {} (map (juxt :assertion identity)) relations))

(deftest one-call-answers-every-motif-an-endpoint-participates-in
  (let [ref  (fixture)
        call (make-caller ref)
        t    (topos-of (admit! call "relation-type" {"name" "supersedes"}))
        a    (block! call "A") b (block! call "B")
        m    (motif! ref call t a b)
        from (call "kb_links_from" {"topos" a "include-relations" true})
        back (call "kb_links_backlinks" {"topos" b "include-relations" true})]
    (testing "links_from(a) is ONE call and carries the fold"
      (is (false? (:is-error from)) (pr-str (:body from)))
      (is (map? (:body from)) "the additive shape appears only with relations")
      (is (some #{(:assertion m)} (get-in from [:body :topos])))
      (let [e (get (by-assertion (get-in from [:body :relations])) (:assertion m))]
        (is (= {:assertion (:assertion m) :relation-type "supersedes"
                :domain-unverified false :other b :direction :from
                :withdrawn? false :withdrawn-at nil}
               e))))
    (testing "links_backlinks(b) is ONE call and says the direction"
      (is (map? (:body back)))
      (let [e (get (by-assertion (get-in back [:body :relations])) (:assertion m))]
        (is (= :to (:direction e)))
        (is (= a (:other e)))))))

(deftest sixteen-motifs-answer-in-one-call-each
  (let [ref  (fixture)
        call (make-caller ref)
        t    (topos-of (admit! call "relation-type" {"name" "mentions"}))
        hub  (block! call "hub")
        ms   (doall (for [i (range 16)]
                      (motif! ref call t hub (block! call (str "T" i)))))
        r    (call "kb_links_from" {"topos" hub "include-relations" true})]
    (is (= 16 (count (get-in r [:body :relations])))
        "16 motifs, ONE call — the acceptance shape")
    (is (= 16 (count (set (map :assertion (get-in r [:body :relations]))))))))

(deftest the-fold-is-opt-in-so-existing-clients-keep-the-vector
  (let [ref  (fixture)
        call (make-caller ref)
        t    (topos-of (admit! call "relation-type" {"name" "supersedes"}))
        a    (block! call "A") b (block! call "B")
        _    (motif! ref call t a b)
        plain (call "kb_links_from" {"topos" a})
        plain-back (call "kb_links_backlinks" {"topos" b})]
    (is (vector? (:body plain))
        "a client that does not ask for relations still receives the bare vector — the type never changes under it")
    (is (vector? (:body plain-back)))))

(deftest a-store-without-relation-pieces-answers-byte-identically
  (let [ref  (fixture)
        call (make-caller ref)
        x    (block! call "X") y (block! call "Y")]
    (link! call x y)
    (let [r (call "kb_links_from" {"topos" x})]
      (is (vector? (:body r)) "no new keys: the old answer shape, unchanged")
      (is (= [y] (:body r))))
    (let [r (call "kb_links_backlinks" {"topos" y})]
      (is (vector? (:body r)))
      (is (= [x] (:body r))))))

(deftest a-half-written-motif-is-invisible
  (let [ref  (fixture)
        call (make-caller ref)
        t    (topos-of (admit! call "relation-type" {"name" "supersedes"}))
        a    (block! call "A") b (block! call "B")
        _    (motif! ref call t a b "example/ada" false)
        r    (call "kb_links_from" {"topos" a "include-relations" true})]
    (is (vector? (:body r))
        "the assertion->to link is missing, so the fold reports nothing")
    (is (= 1 (count (:body r))) "the raw adjacency still shows the half motif")))

(deftest withdrawal-is-in-the-fold
  (let [ref  (fixture)
        call (make-caller ref)
        t    (topos-of (admit! call "relation-type" {"name" "supersedes"}))
        a    (block! call "A") b (block! call "B")
        m    (motif! ref call t a b)
        w    (call "kb_fork"
                   {"parent" (:assertion m)
                    "piece" {"kind" "relation-assertion" "title" "withdrawal"
                             "relation" t "from" a "to" b
                             "status" "withdrawn" "reason" "source retracted"
                             "demiourgos" {"name" "example/bob"}}})
        w-topos (get-in w [:body :child])
        e    (get (by-assertion (get-in (call "kb_links_from" {"topos" a "include-relations" true}) [:body :relations]))
                  (:assertion m))]
    (is (false? (:is-error w)) (pr-str (:body w)))
    (is (true? (:withdrawn? e)))
    (is (= w-topos (:withdrawn-at e)))))

(deftest stats-report-content-apart-from-relation-architecture
  (let [ref  (fixture)
        call (make-caller ref)
        t    (topos-of (admit! call "relation-type" {"name" "supersedes"}))
        a    (block! call "A") b (block! call "B")
        _    (motif! ref call t a b)
        s    (:body (call "kb_stats" {}))]
    (is (= 4 (:topos s)) "two blocks + the type + the assertion are all hyle")
    (is (= 2 (:content-hyle s))
        "the two blocks are content; the type and the assertion are architecture")
    (is (= {:relation-type 1 :relation-assertion 1}
           (select-keys (:by-kind s) [:relation-type :relation-assertion])))))

(deftest the-fold-is-deterministic
  (let [ref  (fixture)
        call (make-caller ref)
        t    (topos-of (admit! call "relation-type" {"name" "supersedes"}))
        a    (block! call "A") b (block! call "B")
        _    (motif! ref call t a b)
        r1   (call "kb_links_from" {"topos" a "include-relations" true})
        r2   (call "kb_links_from" {"topos" a "include-relations" true})]
    (is (= (:body r1) (:body r2)))))
