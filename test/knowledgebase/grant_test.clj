(ns knowledgebase.grant-test
  "P2: the grant policy core — how a grant record parses, which grants are in
  force, the per-grantee decision, and the delegation chain a granted write
  records. Pure: a grant is a piece and a cosmos value, nothing else."
  (:require [clojure.test :refer [deftest is testing]]
            [knowledgebase.cosmos :as c]
            [knowledgebase.dispatch :as d]
            [knowledgebase.grant :as grant]
            [knowledgebase.topos :as topos]))

(defn- grant-record
  "A grant as it is admitted: an ordinary piece of kind :grant."
  ([grantee verbs] (grant-record grantee verbs "ada"))
  ([grantee verbs maker]
   {:kind       :grant
    :payload    {:grantee grantee :target "local" :verbs (vec verbs)}
    :demiourgos {:name maker}}))

(defn- with-grant
  "The cosmos with one grant admitted at its content address."
  [cosmos piece]
  (let [t (d/topos-of nil piece)]
    [t (c/admit cosmos t piece)]))

(defn- actor
  ([requester] {:requester requester :on-behalf-of nil})
  ([requester obo] {:requester requester :on-behalf-of obo}))

;; --- the record ---------------------------------------------------------------

(deftest a-grant-record-parses-in-both-spellings
  (testing "the wire spelling: JSON delivers strings and arrays"
    (is (= {:status :ok :grant {:grantee "ada/scribe" :target "local"
                                :verbs #{:read :write}}}
           (grant/parse {:kind :grant
                         :payload {:grantee "ada/scribe" :target "local"
                                   :verbs ["read" "write"]}}))))
  (testing "the EDN spelling: keywords and sets"
    (is (= {:status :ok :grant {:grantee "ada" :target "local" :verbs #{:read}}}
           (grant/parse {:kind :grant :payload {:grantee "ada" :verbs #{:read}}}))))
  (testing ":target defaults to the local surface; :verbs [] is the withdrawal case"
    (is (= "local" (get-in (grant/parse {:kind :grant
                                         :payload {:grantee "ada" :verbs []}})
                           [:grant :target])))
    (is (= #{} (get-in (grant/parse {:kind :grant
                                     :payload {:grantee "ada" :verbs []}})
                       [:grant :verbs]))))
  (testing "the piece kind is recognised in both spellings (wire = string)"
    (is (grant/grant? {:kind :grant :payload {:grantee "ada"}}))
    (is (grant/grant? {:kind "grant" :payload {:grantee "ada"}}))
    (is (not (grant/grant? {:kind :block :payload "x"})))
    (is (not (grant/grant? nil)))))

(deftest a-malformed-grant-record-refuses-typed
  (doseq [[payload reason]
          [[nil                                 :not-a-map]
           ["read"                              :not-a-map]
           [{:grantee "" :verbs ["read"]}       :bad-grantee]
           [{:verbs ["read"]}                   :bad-grantee]
           [{:grantee 7 :verbs ["read"]}        :bad-grantee]
           [{:grantee "ada" :target 7 :verbs []} :bad-target]
           [{:grantee "ada" :verbs ["raed"]}    :unknown-verb]
           [{:grantee "ada"}                    :missing-verbs]]
          :let [r (grant/parse {:kind :grant :payload payload})]]
    (is (= :error (:status r)) (pr-str payload))
    (is (= reason (get-in r [:cause :bad-grant :reason])) (pr-str payload))))

(deftest a-grant-is-checked-before-it-is-admitted
  (testing "a malformed grant is refused, and a well-formed one is not"
    (is (= {:bad-grant {:reason :bad-grantee :got nil}}
           (grant/check-admission {:kind :grant :payload {:verbs []}})))
    (is (nil? (grant/check-admission (grant-record "ada" ["read"])))))
  (testing "a non-grant piece is not grant business"
    (is (nil? (grant/check-admission {:kind :block :payload "x"}))))
  (testing "a grant may only be superseded BY a grant"
    (is (= :not-a-grant
           (get-in (grant/check-admission (grant-record "ada" ["read"])
                                          {:kind :block :payload "x"})
                   [:bad-grant :reason])))
    (is (nil? (grant/check-admission (grant-record "ada" ["read"])
                                     (grant-record "ada" ["read"]))))
    (is (nil? (grant/check-admission {:kind :block :payload "x"}
                                     (grant-record "ada" ["read"])))
        "a non-grant parent is not grant business")))

;; --- what is in force ---------------------------------------------------------

(deftest a-superseded-grant-is-no-longer-in-force
  (let [[t k0] (with-grant c/empty-cosmos (grant-record "ada/scribe" ["read" "write"]))
        _      (is (= [{:grantee "ada/scribe" :target "local" :verbs #{:read :write}
                        :topos t}]
                      (grant/in-force k0))
                  "the first edition is the record")
        child  (grant-record "ada/scribe" ["read"])
        ct     (d/topos-of nil child)
        k1     (c/fork k0 t ct child)]
    (testing "a fork supersedes: the ancestor is an alternative, not the record"
      (is (= [ct] (vec (c/alternatives-of k1 t)))
          "the child is the alternative branching from the ancestor")
      (is (= [{:grantee "ada/scribe" :target "local" :verbs #{:read} :topos ct}]
             (grant/in-force k1))))))

(deftest a-grant-that-does-not-parse-grants-nothing
  (let [[_ k] (with-grant c/empty-cosmos {:kind :grant
                                          :payload {:grantee "ada"
                                                    :verbs ["raed"]}})]
    (is (= [] (grant/in-force k))
        "a hand-edited/imported record is skipped, so the posture stays deny-by-default")))

;; --- the decision -------------------------------------------------------------

(deftest an-ungranted-verb-refuses-with-a-typed-cause
  (let [[_ k] (with-grant c/empty-cosmos (grant-record "ada" ["read" "write"]))
        grants (grant/in-force k)
        r      (grant/check grants {:op "kb_admit" :requester "ada/scribe"
                                    :on-behalf-of "ada" :target "local"
                                    :needs :write})
        cause  (get-in r [:cause :not-granted])]
    (is (= :error (:status r)))
    (is (= "kb_admit" (:op cause)) "the verb that was refused")
    (is (= :write (:needs cause)))
    (is (= "ada/scribe" (:requester cause)) "the actor that asked")
    (is (= "ada" (:on-behalf-of cause)))
    (is (= "local" (:target cause)))
    (is (= #{} (:held cause)) "an actor with no grant holds nothing")
    (is (= {:kind :grant
            :payload {:grantee "ada/scribe" :target "local" :verbs ["write"]}}
           (:required cause))
        "the record that would fix it, as a PIECE — the shape kb_admit takes")
    (testing "the cause is NOT the peer-tier link gate's"
      (is (not (contains? (:cause r) :insufficient-trust)))
      (is (= #{:not-granted} (set (keys (:cause r))))))))

(deftest grant-scope-limits-the-verb
  (let [[_ k]  (with-grant c/empty-cosmos (grant-record "ada/scribe" ["read"]))
        grants (grant/in-force k)]
    (testing "the granted verb is permitted"
      (let [r (grant/check grants {:op "kb_hyle_get" :requester "ada/scribe"
                                   :on-behalf-of "ada" :target "local" :needs :read})]
        (is (= :ok (:status r)))
        (is (= "ada/scribe" (get-in r [:grant :grantee])))))
    (testing "the same grant does NOT reach the write verb"
      (let [r (grant/check grants {:op "kb_admit" :requester "ada/scribe"
                                   :on-behalf-of "ada" :target "local" :needs :write})]
        (is (= :error (:status r)))
        (is (= #{:read} (get-in r [:cause :not-granted :held])))))
    (testing "and the held verbs are read per grantee and per target"
      (is (= #{:read} (grant/held-verbs grants "ada/scribe" "local")))
      (is (= #{} (grant/held-verbs grants "nobody" "local")))
      (is (= #{} (grant/held-verbs grants "ada/scribe" "other-surface"))))))

(deftest the-grant-names-the-signing-principal
  ;; Q5: the grant names the principal that SIGNS (the agent); the operator that
  ;; delegated it holds nothing by itself.
  (let [[_ k]  (with-grant c/empty-cosmos (grant-record "ada/scribe" ["write"]))
        grants (grant/in-force k)]
    (is (= :ok (:status (grant/check grants {:op "kb_admit" :requester "ada/scribe"
                                             :on-behalf-of "ada" :target "local"
                                             :needs :write}))))
    (is (= :error (:status (grant/check grants {:op "kb_admit" :requester "ada"
                                                :target "local" :needs :write}))))))

;; --- the delegation chain ------------------------------------------------------

(deftest the-authority-chain-carries-actor-delegator-and-grant
  (let [g "ce116c01efa2ec6e34a9b23cd4e4a6df647a6d71009cbf07d0a3517f9be6cbc6"]
    (testing "an agent's chain names who signed and for whom"
      (is (= {:actor "ada/scribe" :on-behalf-of "ada" :authority g :verb :write}
             (grant/authority-chain (actor "ada/scribe" "ada") g :write))))
    (testing "an operator delegates to nobody, so :on-behalf-of is absent"
      (is (= {:actor "ada" :authority g :verb :read}
             (grant/authority-chain (actor "ada") g :read))))))

(deftest record-authority-files-the-chain-under-the-records-address
  (let [a    (topos/of "piece-a")
        b    (topos/of "piece-b")
        ch   {:actor "ada" :authority "g1" :verb :write}
        k    (grant/record-authority c/empty-cosmos ch #{a b})
        k    (grant/record-authority k {:actor "ada" :authority "g2" :verb :write} #{a})]
    (is (= {a {:actor "ada" :authority "g2" :verb :write}
            b {:actor "ada" :authority "g1" :verb :write}}
           (:authority k))
        "one chain per record address, and a later write to the same address wins")
    (is (nil? (:authority (grant/record-authority c/empty-cosmos ch #{})))
        "a write that produced no record files nothing")))

(deftest grants-are-additive-across-in-force-records
  ;; AUTHORITY IS ADDITIVE. A second grant for the same grantee WIDENS what they
  ;; hold; it never narrows another in-force grant, so a fresh `:verbs []` record
  ;; withdraws NOTHING. The way to withdraw a verb is to SUPERSEDE the grant that
  ;; confers it.
  (let [[t1 k1] (with-grant c/empty-cosmos (grant-record "ada/scribe" ["read"]))
        [_  k2] (with-grant k1 (grant-record "ada/scribe" ["write"]))
        [_  k3] (with-grant k2 {:kind    :grant
                                :payload {:grantee "ada/scribe" :target "local"
                                          :verbs []}})]
    (testing "two in-force grants for one grantee union their verbs"
      (is (= 2 (count (grant/in-force k2))))
      (is (= #{:read :write} (grant/held-verbs (grant/in-force k2) "ada/scribe" "local"))))
    (testing "a fresh EMPTY grant withdraws nothing"
      (is (= 3 (count (grant/in-force k3))))
      (is (= #{:read :write} (grant/held-verbs (grant/in-force k3) "ada/scribe" "local"))))
    (testing "superseding the grant that CONFERS the verb is what withdraws it"
      (let [child (grant-record "ada/scribe" ["write"])
            ct    (d/topos-of nil child)
            k4    (c/fork k3 t1 ct child)]
        (is (= #{:write} (into #{} (mapcat :verbs) (grant/in-force k4)))
            "the superseding write-only grant is in force, the read-only ancestor is not")
        (is (= #{:write} (grant/held-verbs (grant/in-force k4) "ada/scribe" "local")))
        (is (= :error (:status (grant/check (grant/in-force k4)
                                            {:op "kb_hyle_get" :requester "ada/scribe"
                                             :target "local" :needs :read})))
            "so the read is gone")))))

(deftest the-authority-chain-says-what-kind-of-principal-acted
  ;; the audit record's whole point: a chain that says only "ada/scribe" cannot
  ;; tell an operator's own act from an agent's act for it
  (let [g "ce116c01efa2ec6e34a9b23cd4e4a6df647a6d71009cbf07d0a3517f9be6cbc6"]
    (testing "an agent's chain carries its kind AND its self-declared autonomy"
      (is (= {:actor "ada/scribe" :kind :agent :autonomy :interactive
              :on-behalf-of "ada" :authority g :verb :write}
             (grant/authority-chain (assoc (actor "ada/scribe" "ada")
                                           :kind :agent :autonomy :interactive)
                                    g :write))))
    (testing "an operator's chain carries its kind and no autonomy"
      (is (= {:actor "ada" :kind :operator :authority g :verb :write}
             (grant/authority-chain (assoc (actor "ada") :kind :operator) g :write))))
    (testing "an actor that was never verified carries no kind (the dev path)"
      (is (= {:actor :anonymous :authority g :verb :read}
             (grant/authority-chain (actor :anonymous) g :read))))))
