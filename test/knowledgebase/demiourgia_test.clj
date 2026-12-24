(ns knowledgebase.demiourgia-test
  "The write surface: validated, pure mutations returning a new cosmos.
  Every op gets a happy path and an honest failure; export must round-trip."
  (:require [clojure.edn :as edn]
            [clojure.test :refer [deftest is testing]]
            [knowledgebase.topos :as topos]
            [knowledgebase.cosmos :as c]
            [knowledgebase.dispatch :as d]
            [knowledgebase.demiourgia :as dem]
            [knowledgebase.facade :as f]
            [knowledgebase.span :as span]
            [knowledgebase.store :as store]
            [knowledgebase.syntagma :as sy]
            [knowledgebase.types.adoption :as adopt]))

(def topos #(topos/of %))

(def ^:private global-ref
  "A well-formed global ref: kosmos:<key-id>:<topos>."
  (str "kosmos:" (apply str (repeat 64 "a")) ":" (apply str (repeat 64 "b"))))

(def ^:private piece
  (fn [payload] {:kind :payload :payload payload :demiourgos {:name "gabibbo"}}))

(defn- ok-topos
  "The topos a successful admit/fork/compose response reports."
  [resp]
  (-> resp :result :topos))

;; --- kb_admit / :hyle.admit -----------------------------------------------------

(deftest admit-derives-content-address-and-persists-in-cosmos
  (let [p    (piece "testo nuovo")
        resp (dem/handle c/empty-cosmos {:op :hyle.admit :args {:piece p}})
        t    (ok-topos resp)]
    (is (= :ok (:status resp)))
    ;; identity follows the open dispatch recipe
    (is (= (d/topos-of nil p) t))
    ;; and the returned cosmos actually holds it
    (is (= p (c/hyle-at (:kosmos resp) t)))))

(deftest admit-with-explicit-digest-honors-it
  ;; explicit digest must EQUAL the derived identity, not just be well-formed
  (let [p    (piece "testo")
        t    (d/topos-of nil p)
        resp (dem/handle c/empty-cosmos {:op :hyle.admit
                                         :args {:topos t :piece p}})]
    (is (= :ok (:status resp)))
    (is (= t (ok-topos resp)))))

(deftest admit-refuses-topos-digest-mismatch
  ;; audit C6: a well-formed digest that is NOT the piece's identity is an error
  (let [wrong "a3b6aefad61794e6304a55471633bb44b39555fc9649ea0d41dc35c2b17ba2ca"
        resp  (dem/handle c/empty-cosmos {:op :hyle.admit
                                          :args {:topos wrong :piece (piece "testo")}})]
    (is (= :error (:status resp)))
    (is (= wrong (-> resp :cause :topos-mismatch :supplied)))
    (is (= (d/topos-of nil (piece "testo")) (-> resp :cause :topos-mismatch :derived)))))

(deftest re-admitting-same-piece-is-idempotent-but-collisions-refuse
  (let [p     (piece "testo condiviso")
        k1    (:kosmos (dem/handle c/empty-cosmos {:op :hyle.admit :args {:piece p}}))
        again (dem/handle k1 {:op :hyle.admit :args {:piece p}})]
    (is (= :ok (:status again)))
    (is (= k1 (:kosmos again)))
    ;; same topos, DIFFERENT piece — identity must never be silently rewritten.
    ;; Content addressing means a different piece derives a DIFFERENT digest,
    ;; so pointing it at the occupied topos is refused as a mismatch before
    ;; anything is stored; the collision guard remains as defense-in-depth
    ;; for direct cosmos-level admission.
    (let [t      (ok-topos again)
          clash  (dem/handle k1 {:op :hyle.admit
                                 :args {:topos t :piece (piece "altro testo")}})]
      (is (= :error (:status clash)))
      (is (= t (-> clash :cause :topos-mismatch :supplied))))))

(deftest admit-rejects-bad-inputs
  (is (= :error (:status (dem/handle c/empty-cosmos
                                     {:op :hyle.admit :args {:piece "non una mappa"}}))))
  (is (= :error (:status (dem/handle c/empty-cosmos
                                     {:op :hyle.admit :args {:piece {:payload "no kind"}}}))))
  (is (= :error (:status (dem/handle c/empty-cosmos
                                     {:op :hyle.admit :args {:topos "deadbeef"
                                                             :piece (piece "x")}})))))

;; --- kb_link / :links.link ------------------------------------------------------

(deftest link-ties-two-existing-pieces-both-ways
  (let [a (topos "origine")
        b (topos "citazione")
        k (-> c/empty-cosmos
              (c/admit a (piece "uno"))
              (c/admit b (piece "due")))
        resp (dem/handle k {:op :links.link :args {:from a :to b}})]
    (is (= :ok (:status resp)))
    (is (= #{b} (c/links-from (:kosmos resp) a)))
    (is (= #{a} (c/backlinks-of (:kosmos resp) b)))))

(deftest link-refuses-dangling-edges
  (let [a (topos "esiste")
        k (c/admit c/empty-cosmos a (piece "uno"))]
    ;; target missing
    (let [resp (dem/handle k {:op :links.link :args {:from a :to (topos "fantasma")}})]
      (is (= :error (:status resp)))
      (is (= (topos "fantasma") (:missing-hyle (:cause resp)))))
    ;; malformed digest
    (is (= :error (:status (dem/handle k {:op :links.link :args {:from a :to "xyz"}}))))))

(deftest link-refuses-a-global-spelling-at-the-pure-layer
  ;; the pure write NEVER stores a `kosmos:` spelling (the old behaviour stored it
  ;; verbatim — the two-spellings bug). The ADAPTER resolves a global end and
  ;; passes the BARE topos plus its koine provenance.
  (let [a    (topos "locale")
        k    (c/admit c/empty-cosmos a (piece "uno"))
        resp (dem/handle k {:op :links.link :args {:from a :to global-ref}})]
    (is (= :error (:status resp)))
    (is (= global-ref (:unresolved-global-ref (:cause resp))))
    (is (= #{} (c/links-from k a)) "no edge was written")))

(deftest link-accepts-a-remote-confirmed-bare-end-with-provenance
  ;; existence != payload: the adapter confirmed the far end exists (structural
  ;; metadata) and vouches it with its koine origin, so the edge is authored
  ;; WITHOUT the payload being local, and stored BARE.
  (let [a      (topos "locale")
        r      (topos "remoto")
        kb     (topos "cosmos-b")
        k      (c/admit c/empty-cosmos a (piece "uno"))
        origin {:from kb :ref (str "kosmos:" kb ":" r) :fetched-at 1
                :policy :default :requester :anonymous :trust :link}
        resp   (dem/handle k {:op :links.link
                              :args {:from a :to r :koine-origins {r origin}}})
        k'     (:kosmos resp)]
    (is (= :ok (:status resp)))
    (is (= #{r} (c/links-from k' a)) "the edge is stored BARE")
    (is (= #{a} (c/backlinks-of k' r)))
    (is (nil? (c/hyle-at k' r)) "no payload was materialized")
    (is (= #{origin} (get-in k' [:koine :provenance r]))
        "the remote origin rides the koine provenance")))

(deftest link-admits-resolved-pieces-when-policy-allowed-payload
  (let [a      (topos "locale")
        r      (topos "remoto")
        rp     (piece "remoto payload")
        k      (c/admit c/empty-cosmos a (piece "uno"))
        origin {:from (topos "cosmos-b") :ref "kosmos:x:y" :fetched-at 1
                :policy :allow-all :requester :anonymous :trust :link}
        resp   (dem/handle k {:op :links.link
                              :args {:from a :to r
                                     :koine-pieces {r rp}
                                     :koine-origins {r origin}}})
        k'     (:kosmos resp)]
    (is (= :ok (:status resp)))
    (is (= rp (c/hyle-at k' r)))
    (is (= #{r} (c/links-from k' a)))))

(deftest linking-the-same-relation-twice-is-one-edge
  (let [a  (topos "a")
        b  (topos "b")
        k  (-> c/empty-cosmos (c/admit a (piece "uno")) (c/admit b (piece "due")))
        k1 (:kosmos (dem/handle k  {:op :links.link :args {:from a :to b}}))
        k2 (:kosmos (dem/handle k1 {:op :links.link :args {:from a :to b}}))]
    (is (= (c/links-from k1 a) (c/links-from k2 a)) "idempotent: one edge")
    (is (= #{b} (c/links-from k2 a)))
    (is (= #{a} (c/backlinks-of k2 b)))))

(deftest link-refuses-a-bare-end-that-is-neither-local-nor-vouched
  (let [a (topos "a")
        k (c/admit c/empty-cosmos a (piece "uno"))]
    ;; no koine-origins: an absent bare end is still a dangling edge
    (let [resp (dem/handle k {:op :links.link
                              :args {:from a :to (topos "assente")}})]
      (is (= :error (:status resp)))
      (is (= (topos "assente") (:missing-hyle (:cause resp)))))))

;; --- span admission and span links --------------------------------------------


;; `:span.admit` is RETIRED with the `kb_span` tool (RULED 2026-10-16: an address
;; is not a piece, so there is no span to mint). Its two behaviours — derive the
;; content address, and refuse a missing source or out-of-range bounds — are the
;; MINT-TIME discipline of `:methexis.transclude` now, tested there:
;; `a-transclusion-validates-its-extent-at-mint-and-leaves-nothing-behind`.

(deftest link-accepts-span-addresses
  (let [a    (topos "source-a")
        b    (topos "source-b")
        k    (-> c/empty-cosmos
                 (c/admit a (piece "Alpha beta gamma"))
                 (c/admit b (piece "Delta epsilon zeta")))
        resp (dem/handle k {:op :links.link
                            :args {:from (str a "@0.5") :to (str b "@6.7")}})
        k'   (:kosmos resp)
        sa   (span/span-topos-of k a 0 5)
        sb   (span/span-topos-of k b 6 7)]
    (is (= :ok (:status resp)))
    (is (= #{sb} (c/links-from k' sa)))
    (is (= #{sa} (c/backlinks-of k' sb)))
    (is (= #{sa} (c/spans-of k' a)))
    (is (= #{sb} (c/spans-of k' b)))))

(deftest link-accepts-mixed-plain-and-span-refs
  (let [a    (topos "plain-a")
        b    (topos "span-b")
        k    (-> c/empty-cosmos
                 (c/admit a (piece "Alpha"))
                 (c/admit b (piece "Delta epsilon zeta")))
        resp (dem/handle k {:op :links.link :args {:from a :to (str b "@6.7")}})
        k'   (:kosmos resp)
        sb   (span/span-topos-of k b 6 7)]
    (is (= :ok (:status resp)))
    (is (= #{sb} (c/links-from k' a)))
    (is (= #{a} (c/backlinks-of k' sb)))))

(deftest link-refuses-invalid-span-address
  (let [a (topos "source-a")
        k (c/admit c/empty-cosmos a (piece "Alpha"))]
    (is (= :error (:status (dem/handle k {:op :links.link
                                          :args {:from (str a "@0.99") :to a}}))))
    (is (= :error (:status (dem/handle k {:op :links.link
                                          :args {:from (str a "@0.0") :to a}}))))))

(deftest unlink-accepts-span-addresses
  (let [a      (topos "unlink-a")
        b      (topos "unlink-b")
        k      (-> c/empty-cosmos
                   (c/admit a (piece "Alpha beta"))
                   (c/admit b (piece "Gamma delta")))
        linked (:kosmos (dem/handle k {:op :links.link
                                       :args {:from (str a "@0.5")
                                              :to   (str b "@0.5")}}))
        resp   (dem/handle linked {:op :links.unlink
                                   :args {:from (str a "@0.5")
                                          :to   (str b "@0.5")}})
        k'     (:kosmos resp)
        sa     (span/span-topos-of k a 0 5)
        sb     (span/span-topos-of k b 0 5)]
    (is (= :ok (:status resp)))
    (is (= #{} (c/links-from k' sa)))
    (is (= #{} (c/backlinks-of k' sb)))))

(deftest transclude-accepts-span-addresses
  ;; An extent is not a piece: the relation names the SOURCE and the EXTENT, so
  ;; there is no span topos to mint and nothing to dereference to read it back.
  (let [src  (topos "transclude-span-source")
        k    (c/admit c/empty-cosmos src (piece "The enfilade links documents."))
        resp (dem/handle k {:op :methexis.transclude :args {:source (str src "@4.8")}})
        k'   (:kosmos resp)
        mt   (c/methexis-topos src 4 8)]
    (is (= :ok (:status resp)))
    (is (= src (-> resp :result :source)))
    (is (= 4 (-> resp :result :off)))
    (is (= 8 (-> resp :result :len)))
    (is (= mt (-> resp :result :methexis-topos)))
    (is (= src (c/methexis-source k' mt)))
    (is (= {:kind :methexis :source src :off 4 :len 8} (c/hyle-at k' mt)))))

(deftest a-transclusion-validates-its-extent-at-mint-and-leaves-nothing-behind
  ;; The reification's only stated motive was "a missing end is an error at admit,
  ;; never a dangling edge". Under the ruling that motive is preserved by
  ;; validating the EXTENT when the relation is minted — no piece is produced.
  (let [src (topos "transclude-bounds-source")
        k   (c/admit c/empty-cosmos src (piece "short"))]
    (testing "an out-of-range extent refuses, and the cosmos is untouched"
      (let [resp (dem/handle k {:op :methexis.transclude
                                :args {:source (str src "@0.99")}})]
        (is (= :error (:status resp)))
        (is (= {:bad-span {:source src :off 0 :len 99}} (:cause resp)))
        (is (nil? (:kosmos resp)) "an authoring error changes nothing")
        (is (identical? k k) "and the caller's cosmos is the one it always was")))
    (testing "a missing source refuses the same way"
      (let [resp (dem/handle k {:op :methexis.transclude
                                :args {:source (str (topos "nope") "@0.2")}})]
        (is (= :error (:status resp)))))
    (testing "an in-range extent mints exactly one piece: the relation"
      (let [resp (dem/handle k {:op :methexis.transclude
                                :args {:source (str src "@0.5")}})
            k'   (:kosmos resp)]
        (is (= :ok (:status resp)))
        (is (= 1 (count (filter (fn [[_ p]] (= :methexis (:kind p))) (:hyle k')))))
        (is (not-any? (fn [[_ p]] (= :span (:kind p))) (:hyle k'))
            "the address is not reified into a piece")))))

(deftest transclude-accepts-a-global-source
  ;; cross-cosmos participation: the piece stores the global ref, no copy
  (let [resp (dem/handle c/empty-cosmos
                         {:op :methexis.transclude :args {:source global-ref}})
        k    (:kosmos resp)
        mt   (c/methexis-topos global-ref)]
    (is (= :ok (:status resp)))
    (is (= global-ref (-> resp :result :source)))
    (is (= global-ref (c/methexis-source k mt)))
    (is (= :methexis (:kind (c/hyle-at k mt))))))

;; --- kb_compose / :syntagma.compose ---------------------------------------------

(deftest compose-builds-an-addressed-arrangement-over-existing-hyle
  (let [r1 (topos "capo-uno")
        r2 (topos "capo-due")
        k  (-> c/empty-cosmos
               (c/admit r1 (piece "uno"))
               (c/admit r2 (piece "due")))
        resp (dem/handle k {:op :syntagma.compose
                            :args {:title "libretto" :demiourgos "gabibbo" :refs [r1 r2]}})]
    (is (= :ok (:status resp)))
    (is (= (topos/of "syntagma|gabibbo|libretto") (ok-topos resp)))
    (let [doc (c/hyle-at (:kosmos resp) (ok-topos resp))]
      (is (= :syntagma (:kind doc)))
      (is (= [r1 r2] (vec (:sequence doc)))))))

(deftest compose-refuses-an-empty-arrangement-with-a-typed-cause
  ;; Both directions of the travel-georgia incident (2026-12-17): a client bug sent refs=[] and the MCP server
  ;; ACCEPTED it, minting a title-only edition (the driver guard 86876a4 was the only barrier). The server must
  ;; refuse with a TYPED cause and write NOTHING; the non-empty direction is the deftest above (still composes).
  (let [r1   (topos "capo-uno")
        k    (-> c/empty-cosmos (c/admit r1 (piece "uno")))
        resp (dem/handle k {:op :syntagma.compose
                            :args {:title "vuoto" :demiourgos "gabibbo" :refs []}})]
    (is (= :error (:status resp)))
    (is (contains? (:cause resp) :empty-arrangement))
    (is (nil? (c/hyle-at (:kosmos resp) (topos/of "syntagma|gabibbo|vuoto"))))
    ;; and a non-empty ref set still composes on the same cosmos - the pair, not just the refusal
    (let [ok (dem/handle k {:op :syntagma.compose
                            :args {:title "pieno" :demiourgos "gabibbo" :refs [r1]}})]
      (is (= :ok (:status ok)))
      (is (= [r1] (vec (:sequence (c/hyle-at (:kosmos ok) (ok-topos ok)))))))))

(deftest compose-accepts-a-global-ref
  (let [a    (topos "locale")
        k    (c/admit c/empty-cosmos a (piece "uno"))
        resp (dem/handle k {:op :syntagma.compose
                            :args {:title "global anthology" :demiourgos "ada"
                                   :refs [a global-ref]}})
        doc  (c/hyle-at (:kosmos resp) (sy/syntagma-topos "global anthology" "ada"))]
    (is (= :ok (:status resp)))
    (is (= [a global-ref] (vec (:sequence doc))))))

(deftest compose-rejects-blank-titles-and-missing-refs
  (let [k (c/admit c/empty-cosmos (topos "qualche") (piece "x"))]
    (is (= :error (:status (dem/handle k {:op :syntagma.compose
                                          :args {:title "" :refs []}}))))
    (is (= :error (:status (dem/handle k {:op :syntagma.compose
                                          :args {:title "titolo" :refs "not-a-seq"}}))))
    (let [resp (dem/handle k {:op :syntagma.compose
                              :args {:title "t" :refs [(topos "manca")]}})]
      (is (= :error (:status resp)))
      (is (= (topos "manca") (:bad-ref (:cause resp)))))))

;; --- S0.2: compose locates or mints an arrangement — never overwrites -----------
;;
;; A document's stable address (title+maker) is its ORIGIN, not its content.
;; Composing a sequence that is already there is idempotent; composing a
;; DIFFERENT one is an edit, and an edit is an explicit edition derived from an
;; arrangement of the same document — never a silent replacement at the origin.

(defn- compose-args
  [title dm refs]
  {:title title :demiourgos dm :refs refs})

(deftest compose-of-a-new-title-lands-at-the-stable-address
  (let [r1     (topos "s0-nuovo-uno")
        k      (c/admit c/empty-cosmos r1 (piece "uno"))
        resp   (dem/handle k {:op :syntagma.compose
                              :args (compose-args "s0-nuovo" "anna" [r1])})
        stable (sy/syntagma-topos "s0-nuovo" "anna")
        doc    (c/hyle-at (:kosmos resp) stable)]
    (is (= :ok (:status resp)))
    (is (= stable (ok-topos resp)))
    (is (= stable (-> resp :result :stable)))
    (is (false? (-> resp :result :edition)))
    (is (false? (-> resp :result :idempotent)))
    (is (nil? (-> resp :result :edition-of)))
    (is (= [r1] (vec (:sequence doc))))
    ;; the arrangement knows its own address, and a first edition names no parent
    (is (= (sy/arrangement-topos stable [r1]) (:arrangement doc)))
    (is (not (contains? doc :edition-of)))))

(deftest compose-refuses-a-changed-sequence-without-edition-of
  (let [r1     (topos "s0-scontro-uno")
        r2     (topos "s0-scontro-due")
        k      (-> c/empty-cosmos
                   (c/admit r1 (piece "uno"))
                   (c/admit r2 (piece "due")))
        k1     (:kosmos (dem/handle k {:op :syntagma.compose
                                       :args (compose-args "s0-scontro" "anna" [r1 r2])}))
        stable (sy/syntagma-topos "s0-scontro" "anna")
        resp   (dem/handle k1 {:op :syntagma.compose
                               :args (compose-args "s0-scontro" "anna" [r1])})
        cause  (-> resp :cause :collision)]
    (is (= :error (:status resp)))
    (is (= stable (:doc cause)))
    (is (= (sy/arrangement-topos stable [r1 r2]) (:existing-arrangement cause)))
    (is (= (sy/arrangement-topos stable [r1]) (:requested-arrangement cause)))
    (is (= "pass :edition-of <topos> to create an edition" (:hint cause)))
    ;; refused means refused: the origin still holds exactly what it held
    (is (= [r1 r2] (vec (sy/sequence-of k1 stable))))))

(deftest compose-with-edition-of-mints-an-edition-and-leaves-the-origin-alone
  (let [r1      (topos "s0-edizione-uno")
        r2      (topos "s0-edizione-due")
        k       (-> c/empty-cosmos
                    (c/admit r1 (piece "uno"))
                    (c/admit r2 (piece "due")))
        k1      (:kosmos (dem/handle k {:op :syntagma.compose
                                        :args (compose-args "s0-edizione" "anna" [r1 r2])}))
        stable  (sy/syntagma-topos "s0-edizione" "anna")
        edition (sy/arrangement-topos stable [r1])
        resp    (dem/handle k1 {:op :syntagma.compose
                                :args (assoc (compose-args "s0-edizione" "anna" [r1])
                                             :edition-of stable)})
        k2      (:kosmos resp)]
    (is (= :ok (:status resp)))
    (is (= edition (ok-topos resp)))
    (is (true? (-> resp :result :edition)))
    (is (false? (-> resp :result :idempotent)))
    (is (= stable (-> resp :result :edition-of)))
    ;; the origin keeps its own arrangement — nothing was replaced
    (is (= [r1 r2] (vec (sy/sequence-of k2 stable))))
    (is (= (sy/arrangement-topos stable [r1 r2]) (:arrangement (c/hyle-at k2 stable))))
    ;; the edition hangs from the origin as an undecided alternative
    (is (contains? (c/alternatives-of k2 stable) edition))
    (is (= stable (c/parent-of k2 edition)))
    (is (= [r1] (vec (sy/sequence-of k2 edition))))
    (is (= edition (:arrangement (c/hyle-at k2 edition))))))

(deftest compose-accepts-the-mcp-wire-spelling-of-edition-of
  ;; kb_compose's schema names the property "edition_of" (snake_case, like
  ;; include_payloads); the op reads it alongside :edition-of
  (let [r1     (topos "s0-wire-uno")
        r2     (topos "s0-wire-due")
        k      (-> c/empty-cosmos
                   (c/admit r1 (piece "uno"))
                   (c/admit r2 (piece "due")))
        k1     (:kosmos (dem/handle k {:op :syntagma.compose
                                       :args (compose-args "s0-wire" "anna" [r1 r2])}))
        stable (sy/syntagma-topos "s0-wire" "anna")
        resp   (dem/handle k1 {:op :syntagma.compose
                               :args (assoc (compose-args "s0-wire" "anna" [r1])
                                            :edition_of stable)})]
    (is (= :ok (:status resp)))
    (is (= (sy/arrangement-topos stable [r1]) (ok-topos resp)))))

(deftest compose-edition-of-must-name-an-arrangement-of-the-same-document
  (let [r1     (topos "s0-estraneo-uno")
        r2     (topos "s0-estraneo-due")
        k      (-> c/empty-cosmos
                   (c/admit r1 (piece "uno"))
                   (c/admit r2 (piece "due")))
        k1     (:kosmos (dem/handle k {:op :syntagma.compose
                                       :args (compose-args "s0-estraneo" "anna" [r1 r2])}))
        other  (sy/syntagma-topos "s0-estraneo" "anna")
        k2     (:kosmos (dem/handle k1 {:op :syntagma.compose
                                        :args (compose-args "s0-secondo" "anna" [r1])}))
        stable (sy/syntagma-topos "s0-secondo" "anna")
        resp   (dem/handle k2 {:op :syntagma.compose
                               :args (assoc (compose-args "s0-secondo" "anna" [r2])
                                            :edition-of other)})]
    (is (= :error (:status resp)))
    (is (= other (-> resp :cause :not-an-arrangement-of :edition-of)))
    (is (= stable (-> resp :cause :not-an-arrangement-of :stable)))
    ;; a topos this cosmos has never seen is an honest miss, not a bad lineage
    (let [ghost (dem/handle k2 {:op :syntagma.compose
                                :args (assoc (compose-args "s0-secondo" "anna" [r2])
                                             :edition-of (topos "s0-fantasma"))})]
      (is (= :error (:status ghost)))
      (is (= (topos "s0-fantasma") (:missing-hyle (:cause ghost)))))))

(deftest compose-edition-of-a-legacy-self-loop-is-accepted-in-constant-time
  ;; the old fork bug stored self-looped ekdoseis. The composing gate used to be an
  ;; ancestry WALK (bounded at 256), which is why this test existed: the walk had to
  ;; terminate on a loop and answer \"not an arrangement of this document\". The gate
  ;; now asks the O(1) question — does the piece carry this document's title and
  ;; maker — so a same-document loop is ACCEPTED (its address no longer needs the
  ;; root, and the new arrangement commits to the looped piece as its declared
  ;; parent), while the lineage READS report the loop honestly.
  (let [r1     (topos "s0-ciclo-uno")
        k0'    (c/admit c/empty-cosmos r1 (piece "uno"))
        stable (sy/syntagma-topos "s0-ciclo" "anna")
        k1     (c/admit k0' stable {:kind :syntagma :title "s0-ciclo"
                                    :sequence [r1] :demiourgos {:name "anna"}})
        x      (topos "s0-ciclo-x")
        k2     (c/admit k1 x {:kind :syntagma :title "s0-ciclo" :sequence [r1]
                              :demiourgos {:name "anna"}
                              :edition-of x})
        resp   (dem/handle k2 {:op :syntagma.compose
                               :args (assoc (compose-args "s0-ciclo" "anna" [r1 r1])
                                            :edition-of x)})]
    (is (= :ok (:status resp)))
    (is (= x (-> resp :result :edition-of)) "the piece it declares as its parent")
    (is (= (sy/arrangement-topos x [r1 r1]) (ok-topos resp))
        "and the address commits to that parent, one hop, no walk")
    (let [k3 (:kosmos resp)]
      (is (= [] (vec (c/lineage-ancestors k3 stable))) "the document's own origin has no ancestor")
      (let [s (c/lineage-summary k3 (ok-topos resp))]
        (is (= x (:root s)) "the loop is the root the walk finds, reported honestly")))))

(deftest compose-edition-of-an-edition-chains
  (let [r1     (topos "s0-catena-uno")
        r2     (topos "s0-catena-due")
        r3     (topos "s0-catena-tre")
        k      (-> c/empty-cosmos
                   (c/admit r1 (piece "uno"))
                   (c/admit r2 (piece "due"))
                   (c/admit r3 (piece "tre")))
        k1     (:kosmos (dem/handle k {:op :syntagma.compose
                                       :args (compose-args "s0-catena" "anna" [r1])}))
        stable (sy/syntagma-topos "s0-catena" "anna")
        e1     (sy/arrangement-topos stable [r1 r2])
        k2     (:kosmos (dem/handle k1 {:op :syntagma.compose
                                        :args (assoc (compose-args "s0-catena" "anna" [r1 r2])
                                                     :edition-of stable)}))
        ;; the next hop commits to the PARENT it is composed from (e1), not the root
        e2     (sy/arrangement-topos e1 [r1 r2 r3])
        resp   (dem/handle k2 {:op :syntagma.compose
                               :args (assoc (compose-args "s0-catena" "anna" [r1 r2 r3])
                                            :edition-of e1)})
        k3     (:kosmos resp)]
    (is (= :ok (:status resp)))
    (is (= e1 (sy/arrangement-topos stable [r1 r2])) "first hop minted its own address")
    (is (= e2 (ok-topos resp)))
    (is (= e1 (-> resp :result :edition-of)))
    (is (= e1 (c/parent-of k3 e2)))
    (is (contains? (c/alternatives-of k3 e1) e2))
    ;; the chain still belongs to the same document, which never moved
    (is (= [r1] (vec (sy/sequence-of k3 stable))))
    (is (contains? (c/alternatives-of k3 stable) e1))))

(deftest compose-is-idempotent-for-an-identical-sequence
  (let [r1    (topos "s0-idem-uno")
        k     (c/admit c/empty-cosmos r1 (piece "uno"))
        args  (compose-args "s0-idem" "anna" [r1])
        resp1 (dem/handle k {:op :syntagma.compose :args args})
        k1    (:kosmos resp1)
        resp2 (dem/handle k1 {:op :syntagma.compose :args args})]
    (is (= :ok (:status resp1)))
    (is (= :ok (:status resp2)))
    (is (false? (-> resp1 :result :idempotent)))
    (is (= (ok-topos resp1) (ok-topos resp2)))
    (is (true? (-> resp2 :result :idempotent)))
    (is (identical? k1 (:kosmos resp2))
        "the idempotent path returns the input cosmos unchanged")))

(deftest compose-is-idempotent-for-a-legacy-document-without-an-arrangement-field
  ;; every document stored before arrangements were addressed: the stable
  ;; address IS the arrangement, and no field is ever backfilled
  (let [r1     (topos "s0-legacy-uno")
        k      (c/admit c/empty-cosmos r1 (piece "uno"))
        stable (sy/syntagma-topos "s0-legacy" "anna")
        legacy (c/admit k stable {:kind :syntagma :title "s0-legacy"
                                  :sequence [r1] :demiourgos {:name "anna"}})
        resp   (dem/handle legacy {:op :syntagma.compose
                                   :args (compose-args "s0-legacy" "anna" [r1])})]
    (is (= :ok (:status resp)))
    (is (= stable (ok-topos resp)))
    (is (true? (-> resp :result :idempotent)))
    (is (identical? legacy (:kosmos resp)))
    (is (not (contains? (c/hyle-at (:kosmos resp) stable) :arrangement)))))

;; --- S0.3: maker provenance is scalars, never a nested map ----------------------

(deftest compose-keeps-a-key-bound-maker-claim
  ;; F1: the optional demiourgos :key is part of the provenance claim. The
  ;; stable address reads only (:name dm), so a key never moves an address —
  ;; but it must survive the write.
  (let [r1     (topos "s2-chiave-uno")
        k      (c/admit c/empty-cosmos r1 (piece "uno"))
        key-id "a3b6aefad61794e6304a55471633bb44b39555fc9649ea0d41dc35c2b17ba2ca"
        resp   (dem/handle k {:op :syntagma.compose
                              :args (compose-args "s2-chiave"
                                                  {:name "ada" :key key-id} [r1])})
        stable (sy/syntagma-topos "s2-chiave" "ada")]
    (is (= :ok (:status resp)))
    (is (= stable (ok-topos resp)) "the address still reads (:name dm) only")
    (is (= {:name "ada" :key key-id}
           (:demiourgos (c/hyle-at (:kosmos resp) stable))))))

(deftest compose-with-a-map-demiourgos-does-not-poison-the-author-index
  ;; durable corruption found 2026-09-23: a map demiourgos was stored AS the
  ;; maker, so :by-author gained a map key and kb_stats threw
  ;; ClassCastException: PersistentArrayMap cannot be cast to Comparable
  (let [r1     (topos "s0-maker-uno")
        k      (c/admit c/empty-cosmos r1 (piece "uno"))
        resp   (dem/handle k {:op :syntagma.compose
                              :args (compose-args "s0-maker" {:name "anna"} [r1])})
        k'     (:kosmos resp)
        stable (sy/syntagma-topos "s0-maker" "anna")]
    (is (= :ok (:status resp)))
    (is (= stable (ok-topos resp)))
    (is (= {:name "anna"} (:demiourgos (c/hyle-at k' stable))))
    (is (every? string? (keys (:by-author k'))))
    (is (contains? (c/by-demiourgos k' "anna") stable))
    (is (= :ok (:status (f/handle k' {:op :cosmos.stats :args {}}))))))

;; --- kb_fork / :ekdosis.fork -----------------------------------------------------

(deftest fork-hangs-a-divergent-edition-off-an-existing-parent
  (let [parent (topos "bozza-prima")
        k0     (c/birth c/empty-cosmos parent (piece "prima bozza"))
        resp   (dem/handle k0 {:op :ekdosis.fork
                               :args {:parent parent :piece (piece "seconda bozza")}})
        kid    (-> resp :result :child)]
    (is (= :ok (:status resp)))
    (is (= parent (-> resp :result :parent)))
    (is (= #{kid} (c/alternatives-of (:kosmos resp) parent)))
    (is (= "seconda bozza" (get-in (c/hyle-at (:kosmos resp) kid) [:payload])))
    (is (= parent (c/parent-of (:kosmos resp) kid)))
    ;; siblings accumulate as undecided alternatives
    (let [resp2 (dem/handle (:kosmos resp)
                            {:op :ekdosis.fork
                             :args {:parent parent :piece (piece "terza bozza")}})]
      (is (= 2 (count (-> resp2 :result :alternatives)))))))

(deftest fork-rejects-missing-parents-and-bad-pieces
  (let [resp (dem/handle c/empty-cosmos {:op :ekdosis.fork
                                         :args {:parent (topos "nulla")
                                                :piece (piece "x")}})]
    (is (= :error (:status resp)))
    (is (= (topos "nulla") (:missing-hyle (:cause resp)))))
  (is (= :error (:status (dem/handle c/empty-cosmos
                                     {:op :ekdosis.fork
                                      :args {:parent (topos "p") :piece {}}})))))

(deftest fork-refuses-a-global-parent-for-now
  ;; cross-cosmos ekdosis needs the F2 resolver; refuse loudly, never phantom
  (let [resp (dem/handle c/empty-cosmos
                         {:op :ekdosis.fork
                          :args {:parent global-ref :piece (piece "x")}})]
    (is (= :error (:status resp)))
    (is (= global-ref (-> resp :cause :unresolved-global-ref)))))

;; --- S0.1: forking an arrangement derives its own address ----------------------
;;
;; An arrangement's child cannot be derived from title+maker: a child keeping
;; the parent's title would derive the PARENT's address and self-loop the
;; ekdosis (forking in place, overwriting the parent). A syntagma parent
;; therefore requires a syntagma child, and the child's address comes from the
;; arrangement itself.

(deftest forking-a-syntagma-derives-a-distinct-child-topos
  (let [r1     (topos "s0-fork-uno")
        r2     (topos "s0-fork-due")
        k      (-> c/empty-cosmos
                   (c/admit r1 (piece "uno"))
                   (c/admit r2 (piece "due")))
        k1     (:kosmos (dem/handle k {:op :syntagma.compose
                                       :args (compose-args "s0-fork" "gabibbo" [r1 r2])}))
        parent (sy/syntagma-topos "s0-fork" "gabibbo")
        resp   (dem/handle k1 {:op :ekdosis.fork
                               :args {:parent parent
                                      :piece {:kind :syntagma :title "s0-fork"
                                              :demiourgos {:name "gabibbo"}
                                              :sequence [r1]}}})
        kid    (-> resp :result :child)
        k2     (:kosmos resp)]
    (is (= :ok (:status resp)))
    (is (not= parent kid) "a child that keeps the title must NOT land on the parent")
    (is (= (sy/arrangement-topos parent [r1]) kid))
    ;; the parent piece is untouched: its own arrangement survives the fork
    (is (= [r1 r2] (vec (sy/sequence-of k2 parent))))
    (is (= (sy/arrangement-topos parent [r1 r2]) (:arrangement (c/hyle-at k2 parent))))
    (is (contains? (c/alternatives-of k2 parent) kid))
    (is (= parent (c/parent-of k2 kid)))
    (is (= [r1] (vec (sy/sequence-of k2 kid))))))

(deftest forking-a-syntagma-without-title-sequence-is-refused
  (let [r1     (topos "s0-fork-rifiuto")
        k      (c/admit c/empty-cosmos r1 (piece "uno"))
        k1     (:kosmos (dem/handle k {:op :syntagma.compose
                                       :args (compose-args "s0-rifiuto" "gabibbo" [r1])}))
        parent (sy/syntagma-topos "s0-rifiuto" "gabibbo")]
    ;; a payload child: nothing says which arrangement it is
    (let [resp (dem/handle k1 {:op :ekdosis.fork
                               :args {:parent parent :piece (piece "variante")}})]
      (is (= :error (:status resp)))
      (is (= parent (-> resp :cause :child-topos-required :parent))))
    ;; a syntagma child missing its sequence: same refusal
    (let [resp (dem/handle k1 {:op :ekdosis.fork
                               :args {:parent parent
                                      :piece {:kind :syntagma :title "s0-rifiuto"
                                              :demiourgos {:name "gabibbo"}}}})]
      (is (= :error (:status resp)))
      (is (= parent (-> resp :cause :child-topos-required :parent))))))

(deftest forking-a-syntagma-addresses-the-child-arrangement
  ;; :arrangement names the arrangement a piece IS: a fork child must carry its
  ;; OWN place — never the parent's, never a caller-supplied stale value
  (let [r1     (topos "s2-fork-uno")
        r2     (topos "s2-fork-due")
        k      (-> c/empty-cosmos
                   (c/admit r1 (piece "uno"))
                   (c/admit r2 (piece "due")))
        k1     (:kosmos (dem/handle k {:op :syntagma.compose
                                       :args (compose-args "s2-fork" "gabibbo" [r1 r2])}))
        parent (sy/syntagma-topos "s2-fork" "gabibbo")
        stale  (topos "s2-stantio")
        resp   (dem/handle k1 {:op :ekdosis.fork
                               :args {:parent parent
                                      :piece {:kind :syntagma :title "s2-fork"
                                              :demiourgos {:name "gabibbo"}
                                              :sequence [r1]
                                              :arrangement stale}}})
        kid    (-> resp :result :child)
        k2     (:kosmos resp)]
    (is (= :ok (:status resp)))
    (is (= kid (:arrangement (c/hyle-at k2 kid))) "the child names its own place")
    (is (= kid (sy/arrangement-of k2 kid)))
    (is (not= stale (:arrangement (c/hyle-at k2 kid))) "a stale value never survives")
    ;; the explicit-child-topos case obeys the same rule
    (let [explicit (topos "s2-figlio-esplicito")
          resp2    (dem/handle k2 {:op :ekdosis.fork
                                   :args {:parent parent
                                          :child-topos explicit
                                          :piece {:kind :syntagma :title "s2-fork"
                                                  :demiourgos {:name "gabibbo"}
                                                  :sequence [r1 r2]}}})
          k3       (:kosmos resp2)]
      (is (= :ok (:status resp2)))
      (is (= explicit (:arrangement (c/hyle-at k3 explicit))))
      (is (= explicit (sy/arrangement-of k3 explicit))))))

(deftest forking-a-syntagma-with-a-malformed-sequence-is-refused
  ;; a wire-supplied child sequence that cannot be resolved is an honest
  ;; {:bad-ref ...}, never a leaked exception
  (let [r1     (topos "s0-fork-guasto")
        k      (c/admit c/empty-cosmos r1 (piece "uno"))
        k1     (:kosmos (dem/handle k {:op :syntagma.compose
                                       :args (compose-args "s0-guasto" "gabibbo" [r1])}))
        parent (sy/syntagma-topos "s0-guasto" "gabibbo")
        resp   (dem/handle k1 {:op :ekdosis.fork
                               :args {:parent parent
                                      :piece {:kind :syntagma :title "s0-guasto"
                                              :demiourgos {:name "gabibbo"}
                                              :sequence ["non-un-topos"]}}})]
    (is (= :error (:status resp)))
    (is (= "non-un-topos" (-> resp :cause :bad-ref)))))

(deftest forking-a-syntagma-with-an-explicit-child-topos-honors-it
  ;; the escape hatch stays: an explicit address is authoritative, whatever
  ;; the parent's kind
  (let [r1     (topos "s0-fork-esplicito")
        k      (c/admit c/empty-cosmos r1 (piece "uno"))
        k1     (:kosmos (dem/handle k {:op :syntagma.compose
                                       :args (compose-args "s0-esplicito" "gabibbo" [r1])}))
        parent (sy/syntagma-topos "s0-esplicito" "gabibbo")
        resp   (dem/handle k1 {:op :ekdosis.fork
                               :args {:parent parent
                                      :child-topos (topos "s0-figlio-esplicito")
                                      :piece {:kind :syntagma :title "s0-esplicito"
                                              :demiourgos {:name "gabibbo"}
                                              :sequence [r1]}}})]
    (is (= :ok (:status resp)))
    (is (= (topos "s0-figlio-esplicito") (-> resp :result :child)))
    (is (= parent (c/parent-of (:kosmos resp) (topos "s0-figlio-esplicito"))))))

;; --- kb_share / :cosmos.export ---------------------------------------------------

(defn- rebuild
  "Imports an exported snapshot through plain cosmos ops — the round-trip
  contract of :cosmos.export."
  [{:keys [entries links-fwd]}]
  (reduce (fn [k [from ls]] (reduce #(c/link %1 from %2) k ls))
          (c/admit-all c/empty-cosmos entries)
          links-fwd))

(deftest export-whole-universe-round-trips-through-plain-admission
  (let [a (topos "origine")
        b (topos "altro")
        k (-> c/empty-cosmos
              (c/admit a {:kind :payload :payload "testo condiviso"
                          :demiourgos {:name "gabibbo"}})
              (c/admit b (piece "altro"))
              (c/link a b)
              (c/methexis a))
        resp (dem/handle k {:op :cosmos.export :args {}})]
    (is (= :ok (:status resp)))
    (is (= 3 (-> resp :result :count)))
    (let [snap    (edn/read-string (-> resp :result :edn))
          imported (rebuild snap)]
      (is (= (:hyle k) (:hyle imported)))
      (is (= (:links-fwd k) (:links-fwd imported))))))

(deftest export-from-a-root-carries-only-the-reachable-subgraph
  (let [a (topos "radice")
        b (topos "raggiunto")
        far (topos "irraggiungibile")
        k (-> c/empty-cosmos
              (c/admit a (piece "uno"))
              (c/admit b (piece "due"))
              (c/admit far (piece "lontano"))
              (c/link a b))
        resp (dem/handle k {:op :cosmos.export :args {:root a}})]
    (is (= :ok (:status resp)))
    (is (= 2 (-> resp :result :count)))
    (let [snap (edn/read-string (-> resp :result :edn))]
      (is (= #{a b} (into #{} (map first) (:entries snap))))
      (is (not-any? #(= far %) (map first (:entries snap)))))))

(deftest export-rejects-invalid-or-missing-roots
  (is (= :error (:status (dem/handle c/empty-cosmos {:op :cosmos.export :args {:root "zz"}}))))
  (is (= :error (:status (dem/handle c/empty-cosmos
                                     {:op :cosmos.export :args {:root (topos "nulla")}})))))

(deftest export-refuses-a-global-root
  (let [resp (dem/handle c/empty-cosmos {:op :cosmos.export :args {:root global-ref}})]
    (is (= :error (:status resp)))
    (is (= global-ref (-> resp :cause :unresolved-global-ref)))))

;; --- handler surface --------------------------------------------------------------

(deftest unknown-op-fails-honestly
  (is (= :error (:status (dem/handle c/empty-cosmos {:op :nonsense})))))

(deftest transclude-creates-participation-not-copy
  ;; audit round 2, S6: agents must be able to author true transclusions
  (let [k1   (:kosmos (dem/handle c/empty-cosmos {:op :hyle.admit :args {:piece (piece "canone condiviso")}}))
        src  (first (c/topoi k1))
        resp (dem/handle k1 {:op :methexis.transclude :args {:source src}})]
    (is (= :ok (:status resp)))
    (let [k2 (:kosmos resp)
          m  (:methexis-topos (:result resp))]
      ;; participation resolves back to its origin
      (is (= src (c/methexis-source k2 m)))
      ;; identity-transparent: resolving renders the SAME content
      (is (= "canone condiviso" (:payload (c/hyle-at k2 src)))))))

(deftest transclude-rejects-missing-or-invalid-source
  (is (= :error (:status (dem/handle c/empty-cosmos
                                     {:op :methexis.transclude :args {:source "zz"}}))))
  (let [resp (dem/handle c/empty-cosmos
                         {:op :methexis.transclude :args {:source (topos "inesistente")}})]
    (is (= :error (:status resp)))
    (is (contains? (:cause resp) :missing-hyle))))

(deftest unlink-removes-syndesmos-symmetrically
  ;; audit S7: structural correction without touching content history
  (let [k0   (:kosmos (dem/handle c/empty-cosmos {:op :hyle.admit :args {:piece (piece "uno")}}))
        k1   (:kosmos (dem/handle k0 {:op :hyle.admit :args {:piece (piece "due")}}))
        a    (ok-topos (dem/handle k1 {:op :hyle.admit :args {:piece (piece "uno")}}))
        b    (ok-topos (dem/handle k1 {:op :hyle.admit :args {:piece (piece "due")}}))
        kl   (:kosmos (dem/handle k1 {:op :links.link :args {:from a :to b}}))
        resp (dem/handle kl {:op :links.unlink :args {:from a :to b}})]
    (is (= :ok (:status resp)))
    (let [k2 (:kosmos resp)]
      (is (empty? (c/links-from k2 a)))
      (is (empty? (c/backlinks-of k2 b)))
      ;; pieces untouched
      (is (= "uno" (:payload (c/hyle-at k2 a))))
      (is (= "due" (:payload (c/hyle-at k2 b)))))))

(deftest unlink-missing-link-is-an-error-not-a-no-op
  (let [k0   (:kosmos (dem/handle c/empty-cosmos {:op :hyle.admit :args {:piece (piece "uno")}}))
        k1   (:kosmos (dem/handle k0 {:op :hyle.admit :args {:piece (piece "due")}}))
        a    (ok-topos (dem/handle k1 {:op :hyle.admit :args {:piece (piece "uno")}}))
        b    (ok-topos (dem/handle k1 {:op :hyle.admit :args {:piece (piece "due")}}))]
    (is (= :error (:status (dem/handle k1 {:op :links.unlink :args {:from a :to b}}))))
    (is (= :error (:status (dem/handle k1 {:op :links.unlink :args {:from a :to "zz"}}))))
    (is (= :error (:status (dem/handle k1 {:op :links.unlink :args {:from nil :to b}}))))))

;; --- S3: adoption — the explicit, recorded re-pinning ----------------------------
;;
;; Adopting is how a document moves one position from the ref it holds to a
;; newer edition of it. It is a WRITE, so it is auditable: the new arrangement
;; plus an :adoption record linked to the document, the old ref and the new one.

(defn- adoption-fixture
  "A document holding one source directly, plus the parts an adoption needs."
  []
  (let [src (topos "s3-fonte")
        k   (-> c/empty-cosmos
                (c/admit src (piece "prima stesura"))
                (sy/compose "s3-documento" "ada" [src]))]
    {:cosmos k :src src :doc (sy/syntagma-topos "s3-documento" "ada")}))

(defn- correct
  "A correction of the piece at `t`, forked at `child` (explicit topos keeps
  the tests deterministic): same kind and maker, DIFFERENT bytes."
  [k t child]
  (c/fork k t child (assoc (c/hyle-at k t) :payload "correzione")))

(deftest adopt-moves-the-pin-and-mints-a-record
  (let [{:keys [cosmos src doc]} (adoption-fixture)
        ed   (topos "s3-edizione")
        k1   (correct cosmos src ed)
        resp (dem/handle k1 {:op :syntagma.adopt
                             :args {:doc doc :position 0 :to ed
                                    :why "correzione" :demiourgos "ada"}})
        res  (-> resp :result)
        k2   (:kosmos resp)
        rec  (:record res)]
    (is (= :ok (:status resp)))
    (is (= doc (:doc res)) "the document origin")
    (is (= 0 (:position res)))
    (is (= src (:from res)))
    (is (= ed (:to res)))
    (is (= 1 (:leaves res)) "one leaf at decision time")
    (is (= (sy/arrangement-topos doc [ed]) (:edition res)))
    ;; the new arrangement renders the NEW ref, the origin still renders the OLD one
    (is (= ["correzione"]
           (mapv (comp :payload :piece) (sy/render-syntagma k2 (:edition res)))))
    (is (= ["prima stesura"]
           (mapv (comp :payload :piece) (sy/render-syntagma k2 doc))))
    ;; the record is ordinary hyle, content-addressed by its own payload
    (let [p (c/hyle-at k2 rec)]
      (is (= :adoption (:kind p)))
      (is (= {:doc doc :arrangement-from doc :arrangement-to (:edition res)
              :position 0 :from-ref src :to-ref ed :why "correzione"}
             (:adopts p)))
      (is (= rec (adopt/adoption-topos "ada" (:adopts p))))
      (is (= "ada" (get-in p [:demiourgos :name]))))
    ;; and it is linked to the document, the old ref and the new one
    (is (contains? (c/backlinks-of k2 doc) rec))
    (is (contains? (c/links-from k2 doc) rec) "a doc-rooted export reaches it")
    (is (contains? (c/backlinks-of k2 src) rec))
    (is (contains? (c/backlinks-of k2 ed) rec))
    (is (contains? (c/links-from k2 rec) doc))
    ;; adopting the same thing twice writes nothing new
    (let [again (dem/handle k2 {:op :syntagma.adopt
                                :args {:doc doc :position 0 :to ed
                                       :why "correzione" :demiourgos "ada"}})]
      (is (= :ok (:status again)))
      (is (= rec (-> again :result :record)))
      (is (= k2 (:kosmos again)) "idempotent: same arrangement, same record"))))

(deftest adopt-refuses-ambiguous-lineage-without-leaf
  (let [{:keys [cosmos src doc]} (adoption-fixture)
        e1 (topos "s3-div-uno")
        e2 (topos "s3-div-due")
        k1 (-> cosmos (correct src e1) (correct src e2))
        resp (dem/handle k1 {:op :syntagma.adopt
                             :args {:doc doc :position 0 :latest true}})]
    (is (= :error (:status resp)))
    (is (= src (-> resp :cause :ambiguous-lineage :root)))
    (is (= (vec (sort [e1 e2])) (-> resp :cause :ambiguous-lineage :leaves))
        "both leaves, so the caller can choose — never a silent pick")))

(deftest adopt-with-explicit-leaf-under-divergence
  (let [{:keys [cosmos src doc]} (adoption-fixture)
        e1 (topos "s3-scelta-uno")
        e2 (topos "s3-scelta-due")
        k1 (-> cosmos (correct src e1) (correct src e2))
        resp (dem/handle k1 {:op :syntagma.adopt
                             :args {:doc doc :ref src :latest true :leaf e2}})]
    (is (= :ok (:status resp)))
    (is (= e2 (-> resp :result :to)))
    (is (= 2 (-> resp :result :leaves)))
    (is (= (sy/arrangement-topos doc [e2]) (-> resp :result :edition)))
    ;; a leaf that is not in the lineage is not a choice, it is a refusal
    (let [stray (dem/handle k1 {:op :syntagma.adopt
                                :args {:doc doc :position 0 :latest true
                                       :leaf (topos "s3-estraneo")}})]
      (is (= :error (:status stray)))
      (is (= (vec (sort [e1 e2])) (-> stray :cause :ambiguous-lineage :leaves))))))

(deftest adopt-refuses-a-non-descendant
  (let [{:keys [cosmos src doc]} (adoption-fixture)
        other (topos "s3-estraneo")
        ed    (topos "s3-edizione")
        k1    (-> cosmos (c/admit other (piece "altro")) (correct src ed))]
    ;; an unrelated piece is not a newer edition of what the position holds
    (is (= {:from src :to other}
           (-> (dem/handle k1 {:op :syntagma.adopt
                               :args {:doc doc :position 0 :to other}})
               :cause :not-a-descendant)))
    ;; and a topos the cosmos has never seen is an honest miss
    (is (= (topos "s3-fantasma")
           (-> (dem/handle k1 {:op :syntagma.adopt
                               :args {:doc doc :position 0 :to (topos "s3-fantasma")}})
               :cause :missing-hyle)))
    ;; the document is untouched by either refusal
    (is (= [src] (vec (sy/sequence-of k1 doc))))))

(deftest adopt-leaves-the-previous-cosmos-value-rendering-the-old-ref
  (let [{:keys [cosmos src doc]} (adoption-fixture)
        ed      (topos "s3-edizione")
        k1      (correct cosmos src ed)
        res     (dem/handle k1 {:op :syntagma.adopt
                                :args {:doc doc :position 0 :to ed}})
        k2      (:kosmos res)
        new-arr (-> res :result :edition)
        rec     (-> res :result :record)]
    (is (= :ok (:status res)))
    ;; the previous cosmos value knows nothing of the adoption
    (is (= ["prima stesura"] (mapv (comp :payload :piece) (sy/render-syntagma k1 doc))))
    (is (nil? (c/hyle-at k1 new-arr)))
    (is (nil? (c/hyle-at k1 rec)))
    ;; the new value carries both readings side by side
    (is (= ["prima stesura"] (mapv (comp :payload :piece) (sy/render-syntagma k2 doc))))
    (is (= ["correzione"] (mapv (comp :payload :piece) (sy/render-syntagma k2 new-arr))))))

(deftest adopt-from-an-edition-names-the-origin-in-the-record
  ;; adopting inside an EDITION still records the document's ORIGIN, so the act
  ;; is findable from the document itself
  (let [{:keys [cosmos src doc]} (adoption-fixture)
        ed1  (topos "s3-edit-uno")
        ed2  (topos "s3-edit-due")
        k1   (correct cosmos src ed1)
        k2   (:kosmos (dem/handle k1 {:op :syntagma.adopt
                                      :args {:doc doc :position 0 :to ed1}}))
        arr  (sy/arrangement-topos doc [ed1])
        k3   (correct k2 ed1 ed2)
        resp (dem/handle k3 {:op :syntagma.adopt
                             :args {:doc arr :position 0 :to ed2}})
        rec  (-> resp :result :record)
        m    (:adopts (c/hyle-at (:kosmos resp) rec))]
    (is (= :ok (:status resp)))
    (is (= doc (-> resp :result :doc)) "the record names the ORIGIN")
    (is (= (sy/arrangement-topos arr [ed2]) (-> resp :result :edition))
        "the adopted edition commits to the arrangement it was edited from")
    (is (= doc (:doc m)))
    (is (= arr (:arrangement-from m)) "the arrangement the edit derived from")
    (is (= ed1 (:from-ref m)))
    (is (= ed2 (:to-ref m)))
    (is (contains? (c/backlinks-of (:kosmos resp) doc) rec))))

;; --- S3.4: adoption through a participation -------------------------------------
;;
;; The documented citation pattern is document -> methexis -> source, so the
;; ref a position holds is usually a PARTICIPATION. The lineage decisions are
;; made on the content it names; the position is re-pinned to a NEW
;; participation in the adopted edition — transclusion preserved, nothing copied.

(defn- participation-fixture
  "A document holding a participation in a source, plus the parts an adoption
  needs."
  []
  (let [src (topos "s34-fonte")
        m   (c/methexis-topos src)
        k   (-> c/empty-cosmos
                (c/admit src (piece "prima stesura"))
                (c/methexis src)
                (sy/compose "s34-documento" "ada" [m]))]
    {:cosmos k :src src :m m :doc (sy/syntagma-topos "s34-documento" "ada")}))

(deftest adopt-through-a-participation-re-pins-the-participation
  (let [{:keys [cosmos src m doc]} (participation-fixture)
        s2   (topos "s34-edizione")
        k1   (correct cosmos src s2)
        resp (dem/handle k1 {:op :syntagma.adopt
                             :args {:doc doc :position 0 :latest true
                                    :why "correzione" :demiourgos "ada"}})
        res  (-> resp :result)
        k2   (:kosmos resp)
        m2   (c/methexis-topos s2)
        m'   (:adopts (c/hyle-at k2 (:record res)))]
    (is (= :ok (:status resp)))
    ;; the lineage decision is made on the CONTENT the participation names
    (is (= s2 (:to res)))
    (is (= m (:from res)) "the stored ref is the participation")
    (is (= m2 (:ref res)) "a NEW participation is what the position holds now")
    (is (= m2 (:participation res)))
    (is (= m (:from-ref m')))
    (is (= m2 (:to-ref m')))
    ;; transclusion, not a copy: the arrangement holds the participation
    (is (= [m2] (vec (sy/sequence-of k2 (:edition res)))))
    (is (= ["correzione"]
           (mapv (comp :payload :piece) (sy/render-syntagma k2 (:edition res)))))
    ;; ...and the origin document still renders the OLD payload
    (is (= ["prima stesura"] (mapv (comp :payload :piece) (sy/render-syntagma k2 doc))))
    ;; the participation is ordinary hyle: nothing was copied into it
    (is (= s2 (c/methexis-source k2 m2)))
    (is (nil? (:payload (c/hyle-at k2 m2))))))

(deftest adopt-through-a-participation-refuses-a-non-descendant-of-the-source
  (let [{:keys [cosmos src doc]} (participation-fixture)
        other (topos "s34-estraneo")
        k1    (-> cosmos (c/admit other (piece "altro")) (correct src (topos "s34-edizione")))]
    (is (= {:from src :to other}
           (-> (dem/handle k1 {:op :syntagma.adopt
                               :args {:doc doc :position 0 :to other}})
               :cause :not-a-descendant))
        "the descendant check is against the SOURCE the participation names")
    ;; and a participation in a source with nothing newer is refused honestly
    (is (= src (-> (dem/handle cosmos {:op :syntagma.adopt
                                       :args {:doc doc :position 0 :latest true}})
                   :cause :no-newer-edition :ref)))))

(deftest adopt-refuses-a-position-that-holds-a-span
  ;; a span is measured against ONE edition's bytes, so re-pinning it is not
  ;; sound — neither directly nor through a participation
  (let [{:keys [cosmos src]} (participation-fixture)
        st   (topos "s34-span")
        k1   (-> cosmos
                 (c/admit st {:kind :span :source src :off 0 :len 5})
                 (sy/compose "s34-span-doc" "ada" [st]))
        doc  (sy/syntagma-topos "s34-span-doc" "ada")
        mst  (c/methexis-topos st)
        k2   (-> k1
                 (c/methexis st)
                 (sy/compose "s34-span-part" "ada" [mst]))
        doc2 (sy/syntagma-topos "s34-span-part" "ada")]
    (is (= st (-> (dem/handle k1 {:op :syntagma.adopt
                                  :args {:doc doc :position 0 :latest true}})
                  :cause :cannot-adopt-across-a-span :ref)))
    (is (= mst (-> (dem/handle k2 {:op :syntagma.adopt
                                   :args {:doc doc2 :position 0 :latest true}})
                   :cause :cannot-adopt-across-a-span :ref))
        "reached through a participation, the stored ref is what is named")))

(deftest write-ops-refuse-a-pinned-edition-slot
  ;; writes store EXACT addresses: "the lineage rooted at T, resolved to E" is a
  ;; read-time claim, and a write may not store one
  (let [t1    (topos "s4-slot-uno")
        t2    (topos "s4-slot-due")
        pinned (str t1 ":" t2)
        kos   (c/admit c/empty-cosmos t1 (piece "x"))
        cause (fn [op args] (:cause (dem/handle kos {:op op :args args})))
        refused? (fn [op args] (= pinned (:edition-slot-not-storable (cause op args))))]
    (is (refused? :hyle.admit {:topos pinned :piece {:kind :payload :payload "y"}}))
    (is (refused? :links.link {:from pinned :to t1}))
    (is (refused? :links.link {:from t1 :to pinned}))
    (is (refused? :methexis.transclude {:source pinned}))
    (is (refused? :syntagma.compose {:title "t" :refs [pinned]}))
    (is (refused? :syntagma.compose {:title "t" :refs [t1] :edition-of pinned}))
    (is (refused? :ekdosis.fork {:parent pinned :piece {:kind :payload :payload "z"}}))
    (is (refused? :ekdosis.fork {:parent t1 :child-topos pinned
                                 :piece {:kind :payload :payload "z"}}))
    (is (refused? :methexis.transclude {:source pinned}))
    (is (refused? :syntagma.adopt {:doc pinned}))
    (is (refused? :syntagma.adopt {:doc t1 :position 0 :to pinned}))
    ;; the DEFAULT slot is no information: the write canonicalizes it away
    (let [same (str t1 ":" t1)]
      (is (= t1 (-> (dem/handle kos {:op :methexis.transclude :args {:source same}})
                    :result :source))))))

(deftest adopt-rejects-bad-documents-targets-and-positions
  (let [{:keys [cosmos src doc]} (adoption-fixture)
        ed    (topos "s3-edizione")
        k1    (correct cosmos src ed)
        cause (fn [k args] (:cause (dem/handle k {:op :syntagma.adopt :args args})))]
    ;; the document must be a real arrangement
    (is (= "deadbeef" (:invalid-topos (cause k1 {:doc "deadbeef" :position 0 :to ed}))))
    (is (= (topos "s3-fantasma")
           (:missing-hyle (cause k1 {:doc (topos "s3-fantasma") :position 0 :to ed}))))
    (is (= src (:not-a-syntagma (cause k1 {:doc src :position 0 :to ed}))))
    ;; the position must resolve to a stored ref
    (is (= "x" (:bad-position (cause k1 {:doc doc :position "x" :to ed}))))
    (is (= 5 (:bad-position (cause k1 {:doc doc :position 5 :to ed}))))
    (is (= (topos "s3-assente")
           (:no-such-ref (cause k1 {:doc doc :ref (topos "s3-assente") :to ed}))))
    (is (= "pass :position or :ref" (:missing-target (cause k1 {:doc doc :to ed}))))
    (is (= "pass :to or :latest" (:missing-target (cause k1 {:doc doc :position 0}))))
    ;; nothing newer exists yet: the only leaf IS the ref itself
    (is (= src (-> (cause cosmos {:doc doc :position 0 :latest true})
                   :no-newer-edition :ref)))))

(deftest a-chain-past-the-old-write-bound-still-composes
  ;; The composing gate used to be an ancestry WALK bounded at 256 hops, so the
  ;; write surface refused a legitimate chain at hop 257 — the cap-at-mint that
  ;; existed only because an address needed the root. With the arrangement's
  ;; address committing to its PARENT there is nothing for a walk to decide in the
  ;; gate, and this chain (260 hops, past the old bound) goes through the surface.
  ;; Depth is MINIMAL on purpose: big enough to have been refused, small enough to
  ;; keep the suite fast.
  (let [n    260
        refl (mapv (fn [i] (let [p (piece (str "cap " i))]
                             [(d/topos-of nil p) p]))
                   (range n))
        k0   (reduce (fn [k [t p]] (c/admit k t p)) c/empty-cosmos refl)
        refs (mapv first refl)
        [k-top top hops]
        (loop [i 1, k k0, parent nil, m 0]
          (if (>= i n)
            [k parent m]
            (let [args (cond-> (compose-args "catena-lunga" "anna" (subvec refs 0 (inc i)))
                         parent (assoc :edition-of parent))
                  resp (dem/handle k {:op :syntagma.compose :args args})]
              (if (= :ok (:status resp))
                (recur (inc i) (:kosmos resp) (:topos (:result resp)) (inc m))
                [(:kosmos resp) nil (str "REFUSED at hop " i ": " (pr-str (:cause resp)))]))))]
    ;; the first composition IS the origin, so a chain of `n` nodes is `n-1` edits
    (is (= (dec n) hops) (str "every hop composed; " hops))
    (is (store/verify-cosmos! k-top) "and the whole chain verifies")
    (is (= (- n 2) (:ancestors (c/lineage-summary k-top top)))
        "the lineage reads still count it, bound and all")
    (is (= (sy/syntagma-topos "catena-lunga" "anna")
           (:root (c/lineage-summary k-top top)))
        "…and still name the root the address no longer needs")))

(deftest adopting-over-an-extent-participation-preserves-the-extent
  ;; F6's sibling, found while checking the neighbouring consumers: the position
  ;; quotes a PASSAGE of the source (an extent participation), and re-pinning it to a
  ;; corrected edition used to replace it with a WHOLE-piece participation — the
  ;; document silently started showing more than it names, the same class as F6.
  ;; RULED: the re-pin is the SAME extent, validated in the adopted edition's visible
  ;; text, and refused with a typed cause when that edition does not have it.
  (let [src (topos "adopt-extent-fonte")
        k0  (c/admit c/empty-cosmos src (piece "prima stesura"))
        k1  (:kosmos (dem/handle k0 {:op :methexis.transclude
                                     :args {:source (str src "@0.5")}}))
        mt  (c/methexis-topos src 0 5)
        k2  (:kosmos (dem/handle k1 {:op :syntagma.compose
                                     :args {:title "Estratto" :demiourgos "ada"
                                            :refs [mt]}}))
        doc (sy/syntagma-topos "Estratto" "ada")]
    (testing "the extent survives the adoption"
      (let [ed   (topos "adopt-extent-edizione")
            k3   (c/fork k2 src ed (assoc (c/hyle-at k2 src) :payload "seconda stesura"))
            resp (dem/handle k3 {:op :syntagma.adopt
                                 :args {:doc doc :position 0 :to ed}})
            k4   (:kosmos resp)
            arr  (:edition (:result resp))
            ref  (first (sy/sequence-of k4 arr))]
        (is (= :ok (:status resp)))
        (is (= (c/methexis-topos ed 0 5) ref)
            "the SAME extent, over the adopted edition")
        (is (= {:kind :methexis :source ed :off 0 :len 5} (c/hyle-at k4 ref)))
        (is (= (-> resp :result :ref) ref) "and the record names it")))
    (testing "an extent the adopted edition does NOT have is refused, typed"
      (let [short (topos "adopt-extent-breve")
            ;; an edition whose visible text is SHORTER than the extent (3 bytes
            ;; against off 0 len 5): the passage does not exist there
            k3    (c/fork k2 src short (assoc (c/hyle-at k2 src) :payload "bre"))
            resp  (dem/handle k3 {:op :syntagma.adopt
                                  :args {:doc doc :position 0 :to short}})]
        (is (= :error (:status resp)))
        (is (= {:source short :off 0 :len 5 :from-ref mt}
               (select-keys (:extent-not-in-adopted-edition (:cause resp))
                            [:source :off :len :from-ref])))
        (is (nil? (:kosmos resp)) "an error carries no cosmos: nothing was written")))))

(deftest a-shared-subgraph-carries-the-claims-its-entries-make
  ;; RULED 2026-10-16: an export owes its reader a SELF-CONTAINED graph — every
  ;; authored reference an entry carries must resolve INSIDE the artifact. Otherwise
  ;; the receiver boots green (an edition whose parent is missing still verifies its
  ;; own address, by design) and shows a HOLE nothing else names: the same class as
  ;; F6, one file over. The closure follows the AUTHORED references too — a
  ;; syntagma's `:sequence` and an edition's `:edition-of` — not only the derived
  ;; children index and the out-links.
  (let [;; derived addresses, not hand-made ones: the receiver's boot boundary is
        ;; asserted below, so the fixture has to be content-addressed to begin with
        m1 (d/topos-of nil (piece "uno"))
        m2 (d/topos-of nil (piece "due"))
        k0 (-> c/empty-cosmos
               (c/admit m1 (piece "uno"))
               (c/admit m2 (piece "due")))
        origin (sy/syntagma-topos "Condiviso" "ada")
        k1 (sy/compose k0 "Condiviso" "ada" [m1])
        k2 (sy/compose k1 "Condiviso" "ada" [m1 m2] {:edition-of origin})
        ed (sy/locate-arrangement k2 origin [m1 m2])]
    (testing "rooted at the EDITION, the artifact carries its ancestor"
      (let [resp (dem/handle k2 {:op :cosmos.export :args {:root ed}})
            snap (edn/read-string (-> resp :result :edn))
            ts   (set (map first (:entries snap)))]
        (is (= :ok (:status resp)))
        (is (contains? ts ed))
        (is (contains? ts origin)
            "the edition's authored :edition-of is INSIDE the artifact")
        (is (contains? ts m1) "and the members both arrangements name")
        (is (contains? ts m2))))
    (testing "and EVERY reference in the artifact resolves inside it"
      (let [resp  (dem/handle k2 {:op :cosmos.export :args {:root ed}})
            snap  (edn/read-string (-> resp :result :edn))
            imp   (rebuild snap)
            ts    (set (keys (:hyle imp)))
            ;; `:arrangement` is deliberately NOT here: for an ORIGIN it names the
            ;; arrangement the document IS (a pre-existing self-description that can
            ;; have no piece behind it at depth 1), not a reference to a peer. The
            ;; export's business is the references an entry makes to OTHER pieces.
            refs  (fn [p]
                    (concat (:sequence p)
                            (when (:edition-of p) [(:edition-of p)])
                            (when (:source p) [(:source p)])
                            (when (:ekdosis p) (concat [(:parent (:ekdosis p))]
                                                       (:children (:ekdosis p))))))
            dangle (for [[t p] (:hyle imp)
                         r (refs p)
                         :when (and r (not (contains? ts r)))]
                     [t r])]
        (is (identical? imp (store/verify-cosmos! imp)) "the receiver's boot boundary passes")
        (is (empty? dangle) (str "dangling references inside the artifact: " (pr-str (vec dangle))))))))

;; --- empty identity: a piece with nothing to address is REFUSED -------------------
;;
;; Measured (2026-10-18): kb_admit {"kind":"block","text":"alpha"} landed at 85c04844…,
;; and {"kind":"block","text":"beta"} returned {:collision "85c04844…"} — every such
;; piece has the SAME identity, because the recipe digests kind|provenance|payload and
;; this piece carries no payload at all. The refusals were loud, but the admitted piece
;; was unsearchable AND unaddressable-by-distinctness. Two pieces of one kind with no
;; identity input are one piece; that is a defect of the ACCEPT, not of the second write.

(deftest a-piece-with-no-identity-input-is-refused-at-admit
  (testing "a payload-less block names the kind and shows the working shape"
    (let [r  (dem/admit-hyle c/empty-cosmos {:piece {:kind :block :text "alpha zippered lists"}})
          ez (get-in r [:cause :empty-identity])]
      (is (= :error (:status r)))
      (is (= :block (:kind ez)))
      (is (string? (:hint ez)))
      (is (re-find #"payload" (:hint ez)) "the hint names the field that carries identity")
      (is (re-find #"block\|paragraph\|text=" (:hint ez))
          "and the exact JSON shape a caller can send, not a dotted path")))
  (testing "a BLANK payload is the same defect"
    (is (= :error (:status (dem/admit-hyle c/empty-cosmos
                                          {:piece {:kind :block :payload "   "}})))))
  (testing "a payload-bearing block still admits (F20's accept-and-warn shape)"
    (is (= :ok (:status (dem/admit-hyle
                         c/empty-cosmos
                         {:piece {:kind :block
                                  :payload "block|paragraph|text=ciao"
                                  :block {:kind :paragraph :text "ciao"}}})))))
  (testing "kinds whose recipe digests its OWN fields are untouched — no payload is normal"
    (is (= :ok (:status (dem/admit-hyle
                         c/empty-cosmos
                         {:piece {:kind :methexis :source (topos "sorgente")}})))))
  )
