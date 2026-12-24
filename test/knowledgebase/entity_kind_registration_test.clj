(ns knowledgebase.entity-kind-registration-test
  "The registration API for the entity family: `register-entity-kind!` is the
  ONE safe path an app takes to add a custom entity kind, so the identity
  recipe (including the valueless-totality fallback) and the normalizer choice
  are SINGLE-SOURCED in `knowledgebase.types.entity` and never copy-pasted.
  A wrong copy means one entity at two addresses — silently. The safety
  refusals are the product:
    :normalizer-conflict      two normalizers for one kind = two addressings
    :kind-already-dispatched  stealing a primitive's (or person's) identity

  Like the slice-A tests these extend, the kind must work through `kb_admit`:
  a registered kind that the MCP surface cannot reach is not registered."
  (:require [cheshire.core :as json]
            [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [knowledgebase.cosmos :as c]
            [knowledgebase.dispatch :as d]
            [knowledgebase.mcp :as mcp]
            [knowledgebase.topos :as topos]
            [knowledgebase.types.entity :as ent]))

(defn- fixture []
  (atom {:cosmos c/empty-cosmos
         :noema  {}
         :version 0}))

(defn- make-caller [ref]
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
  [call kind value author]
  (call "kb_admit"
        {"piece" {"kind"       kind
                  "title"      value
                  "payload"    value
                  "entity"     {"type"  kind
                                "value" value}
                  "demiourgos" {"name" author}}}))

(defn- topos-of [call kind value author]
  (:topos (:body (admit-entity! call kind value author))))

(def ^:private lower-trim
  "ONE stable normalizer object — re-registration compares by identity, so
   a fresh anonymous `comp` per call is, correctly, a conflict."
  (comp clojure.string/lower-case clojure.string/trim))

(deftest a-registered-kind-addresses-the-entity-not-the-author
  (ent/register-entity-kind! :reg-researcher)
  (let [call (make-caller (fixture))
        t1   (topos-of call "reg-researcher" "Ada Lovelace" "app/seat-one")
        b2   (admit-entity! call "reg-researcher" "Ada Lovelace" "app/seat-two")]
    (is (:is-error b2) "the author-free identity lands the second author's
                        piece at the EXISTING topos, where the stored piece
                        differs — the typed refusal of slice A's rule")
    (is (= t1 (get-in b2 [:body :cause :collision]))
        "same entity address whatever seat records it — the default recipe
         would have made these two different topoi")))

(deftest the-normalizer-is-chosen-at-registration-and-then-respected
  (ent/register-entity-kind! :reg-handle :normalizer lower-trim)
  (let [call (make-caller (fixture))
        b1   (admit-entity! call "reg-handle" "Jane Doe" "app/a")
        t1   (:topos (:body b1))
        b2   (admit-entity! call "reg-handle" "  jane doe  " "app/b")]
    (is (= t1 (get-in b2 [:body :cause :collision]))
        "case folding dedups only because THIS kind registered
         a folding normalizer — and, like slice A's whitespace spelling, the
         dedup reads as a collision whose value IS the one existing address;
         person/organization would have kept these as two entities")))

(deftest a-conflicting-normalizer-is-refused-not-absorbed
  (ent/register-entity-kind! :reg-handle :normalizer lower-trim)
  (ent/register-entity-kind! :reg-handle :normalizer lower-trim) ; same object = no-op
  (is (thrown? clojure.lang.ExceptionInfo
               (ent/register-entity-kind! :reg-handle))
      "omitting the normalizer asserts TRIM, which contradicts the folding
       entry already registered — the API must refuse, not re-register")
  (is (thrown? clojure.lang.ExceptionInfo
               (ent/register-entity-kind! :reg-handle
                                          :normalizer clojure.string/trim))
      "a different fn for an existing kind is the split-history bug")
  (let [err (try (ent/register-entity-kind! :reg-handle)
                 (catch clojure.lang.ExceptionInfo e (ex-data e)))]
    (is (= :normalizer-conflict (:type err)))))

(deftest identical-re-registration-is-a-no-op
  (ent/register-entity-kind! :reg-researcher)
  (ent/register-entity-kind! :reg-researcher :normalizer clojure.string/trim)
  (is (= (:topos (:body (admit-entity! (make-caller (fixture))
                                       "reg-researcher" "Grace Hopper" "app/x")))
         (:topos (:body (admit-entity! (make-caller (fixture))
                                       "reg-researcher" "Grace Hopper" "app/x"))))
      "seat restarts re-run registration; it must not throw or re-address"))

(deftest valueless-pieces-of-a-registered-kind-stay-distinct
  (ent/register-entity-kind! :reg-researcher)
  (let [call (make-caller (fixture))
        bare (fn [payload]
               (call "kb_admit"
                     {"piece" {"kind"       "reg-researcher"
                               "payload"    payload
                               "demiourgos" {"name" "app/x"}}}))
        a (bare "note one")
        b (bare "note two")]
    (is (false? (:is-error a)) (pr-str (:body a)))
    (is (false? (:is-error b)) (pr-str (:body b)))
    (is (not= (:topos (:body a)) (:topos (:body b)))
        "the registered recipe is TOTAL: with no entity value the fallback
         keeps author|payload inputs — the private helper's guarantee, now
         single-sourced instead of copy-pasted")))

(deftest a-kind-with-an-existing-recipe-is-not-stealable
  (doseq [k ["block" "message" "person"]]
    (let [err (try (ent/register-entity-kind! k)
                   (catch clojure.lang.ExceptionInfo e (ex-data e)))]
      (is (= :kind-already-dispatched (:type err))
          (str k " must answer :kind-already-dispatched — the API cannot
                prove an existing recipe matches, so it refuses instead of
                silently replacing the identity of a live kind")))))

(deftest registration-flows-through-the-real-admit-path
  (ent/register-entity-kind! :reg-researcher)
  (let [call (make-caller (fixture))
        a    (admit-entity! call "reg-researcher" "Ada Lovelace" "app/one")]
    (is (false? (:is-error a)) (pr-str (:body a)))
    (let [look (call "kb_lookup" {"by" "text" "contains" "Ada Lovelace"})]
      (is (some #(= (:topos (:body a)) (:topos %)) (:matches (:body look)))
          "the registered kind is reachable by search through the same
           surface — the slice-A contract, now for an app-defined kind"))))

;; --- R1: a non-fn normalizer must be refused at the REGISTRY, not stored ---------

(defn- register-error
  "The ex-data of a refused registration, or nil when it was ACCEPTED (which is
   the failure these tests are about)."
  [k & opts]
  (try (apply ent/register-entity-kind! k opts) nil
       (catch clojure.lang.ExceptionInfo e (ex-data e))))

(deftest a-non-fn-normalizer-is-refused-at-the-registry
  ;; `:or {normalizer str/trim}` covers an OMITTED option, not an EXPLICIT nil, so a
  ;; nil or a string reached the registry and crashed later, untyped, at admit. The
  ;; refusal belongs where the poisoned value enters.
  (doseq [[k bad] {:fix-nf-nil   nil
                   :fix-nf-str   "not-a-fn"
                   :fix-nf-kw    :shadowed-keyword
                   :fix-nf-map   {:fn str/trim}}]
    (testing (str (pr-str bad) " is not a normalizer")
      (let [err (register-error k :normalizer bad)]
        (is (= :bad-normalizer (:type err)) (pr-str err))
        (is (= bad (:normalizer err)) "the refusal NAMES the value it refused")
        (is (nil? (get ent/normalizers k))
            "and leaves NOTHING registered — otherwise the kind is wedged")))))

(deftest a-refused-registration-cannot-wedge-the-kind
  ;; the second independent hole: a nil prior made the conflict guard's `when-let`
  ;; skip, while `mine?` already blocked the update — so the kind was permanently
  ;; unrepairable and every value of it threw at `normalize-value`.
  (let [k :fix-unwedged]
    (is (= :bad-normalizer (:type (register-error k :normalizer nil))))
    (ent/register-entity-kind! k :normalizer lower-trim)
    (is (identical? lower-trim (get ent/normalizers k))
        "after a refusal the kind still accepts its FIRST real normalizer")
    (is (= "a b" (ent/normalize-value k "  A B  "))
        "and that normalizer is the one in force")
    (is (= :normalizer-conflict (:type (register-error k :normalizer str/trim)))
        "the conflict guard sees the prior through `contains?`, so a real prior
         is never mistaken for an absent one")))

;; --- R2: the two method-table probes had no test of their own --------------------

(deftest a-hand-registered-recipe-is-not-stealable
  ;; the only other `:kind-already-dispatched` assertion sits in the core-kinds
  ;; loop, so dropping the `topos-of` probe would still have passed.
  ;; 2 params, like every other method on these multimethods: a fixture that is
  ;; never INVOCABLE proves dispatch would refuse, not that the call would work.
  (defmethod d/topos-of :fix-hand-minted [_kosmos _piece]
    (topos/of "hand-minted"))
  (let [err (register-error :fix-hand-minted)]
    (is (= :kind-already-dispatched (:type err)) (pr-str err))
    (is (not (:render? err)) "it is the IDENTITY recipe that is unauditable")))

(deftest a-render-only-kind-is-not-stealable
  ;; a kind with its own `render` but the default identity: switching the recipe
  ;; now would split the addresses of pieces already rendered under it.
  (defmethod d/render :fix-render-only [_kosmos piece] (str piece))
  (let [err (register-error :fix-render-only)]
    (is (= :kind-already-dispatched (:type err)) (pr-str err))
    (is (true? (:render? err)) "and the refusal SAYS it is the render method")))
