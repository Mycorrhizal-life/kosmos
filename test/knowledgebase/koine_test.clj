(ns knowledgebase.koine-test
  "F2a: the PURE core of cross-cosmos resolution.

  Hermetic: every handler is in-memory over a plain cosmos value; no network,
  no Ollama, no clock beyond the injected one.

  NOTE on fixtures: every piece is admitted at its OWN derived address
  (`place`/`own-topos`). A hand-picked digest would be a piece that does not
  live at its own address — exactly the lie the fetch-path check
  (`:topos-mismatch`) exists to refuse — and these fixtures did invent them
  until that check landed."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [knowledgebase.cosmos :as c]
            [knowledgebase.dispatch :as d]
            [knowledgebase.koine :as koine]
            [knowledgebase.span :as span]))

;; --- fixtures ----------------------------------------------------------------

(defn- hx
  "A 64-hex digest made of one repeating character."
  [ch]
  (apply str (repeat 64 ch)))

(def ka (hx \a))
(def kb (hx \b))
(def kc (hx \c))

(def absent-topos
  "A well-formed address NO handler here serves — for the refs that are refused
  before any piece is fetched (`:unknown-key-id`, `:absent`, a bad grammar)."
  (hx \1))

(defn- gref [key-id topos] (str "kosmos:" key-id ":" topos))

(defn- text [s] {:kind :text :payload s :demiourgos {:name "ada"}})
(defn- methexis-to [r] {:kind :methexis :source r :demiourgos {:name "ada"}})

(defn- own-topos
  "The address `piece` actually lives at."
  [piece]
  (d/topos-of {} piece))

(defn- place
  "A one-piece cosmos holding `piece` at its OWN address. Returns [cosmos topos]."
  [piece]
  (let [t (own-topos piece)]
    [(-> c/empty-cosmos (c/admit t piece)) t]))

(defn- open-handler
  "In-memory handler for a universe that publishes an explicit allow-all rule."
  [key-id cosmos]
  (koine/mem-handler cosmos {:key-id key-id :policy koine/allow-all-policy}))

(defn- closed-handler
  "In-memory handler with the default remote policy (deny payload, allow
  structural metadata)."
  [key-id cosmos]
  (koine/mem-handler cosmos {:key-id key-id}))

;; The A -> B -> C chain, addressed BOTTOM-UP: `chain-c`'s payload first, then
;; the methexis that NAMES its address, and so on. An invented digest here would
;; no longer resolve, which is the point of the check.
(def chain-c-piece (text "gamma"))
(def t3 (own-topos chain-c-piece))
(def chain-b-piece (methexis-to (gref kc t3)))
(def t2 (own-topos chain-b-piece))
(def chain-a-piece (methexis-to (gref kb t2)))
(def t1 (own-topos chain-a-piece))

(def chain-a (-> c/empty-cosmos (c/admit t1 chain-a-piece)))
(def chain-b (-> c/empty-cosmos (c/admit t2 chain-b-piece)))
(def chain-c (-> c/empty-cosmos (c/admit t3 chain-c-piece)))

(def chain-registry
  {ka (open-handler ka chain-a)
   kb (open-handler kb chain-b)
   kc (open-handler kc chain-c)})

;; --- registry ----------------------------------------------------------------

(deftest registry-is-a-plain-map-with-register-and-lookup
  (let [h   (open-handler ka chain-a)
        reg (koine/register {} ka h)]
    (is (= h (koine/handler-for reg ka)))
    (is (nil? (koine/handler-for reg kb)))))

;; --- window rewrite ----------------------------------------------------------

(deftest one-hop-global-ref-resolves-at-its-bare-topos-with-provenance
  (let [piece  (text "hello")
        [cosmos t] (place piece)
        reg    {ka (open-handler ka cosmos)}
        res    (koine/resolve reg (gref ka t) {})]
    (testing "resolution succeeds and records the requester"
      (is (= :ok (:status res)))
      (is (= "anonymous"(get-in res [:result :requester]))))
    (testing "the piece is keyed by its BARE topos, never a kosmos:-prefixed key"
      (let [pieces (get-in res [:result :pieces])]
        (is (= [t] (keys pieces)))
        (is (every? #(re-matches #"[0-9a-f]{64}" %) (keys pieces)))
        (is (= piece (get pieces t)))))
    (testing "provenance names the origin key-id and the original global ref"
      (let [p (get-in res [:result :provenance t])]
        (is (= ka (:from p)))
        (is (= (gref ka t) (:ref p)))
        (is (= :allow-all (:policy p)))
        (is (= "anonymous"(:requester p)))
        (is (number? (:fetched-at p)))))))

(deftest project-window-admits-remote-pieces-and-records-provenance
  (let [piece  (text "hello")
        [cosmos t] (place piece)
        res    (koine/resolve {ka (open-handler ka cosmos)} (gref ka t) {})
        window (koine/project-window c/empty-cosmos res)]
    (is (= piece (c/hyle-at window t)))
    (is (= ka (get-in window [:koine :provenance t :from])))
    (is (= "anonymous"(get-in window [:koine :requester])))))

;; --- transitive chains -------------------------------------------------------

(deftest a-chain-a-b-c-resolves-transitively-within-budget
  (let [res (koine/resolve chain-registry (gref ka t1) {})]
    (is (= :ok (:status res)))
    (is (= #{t1 t2 t3} (set (keys (get-in res [:result :pieces])))))
    (is (= chain-c-piece (get-in res [:result :pieces t3])))
    (testing "provenance records each hop's origin cosmos"
      (is (= ka (get-in res [:result :provenance t1 :from])))
      (is (= kb (get-in res [:result :provenance t2 :from])))
      (is (= kc (get-in res [:result :provenance t3 :from]))))
    (testing "a window built from the chain holds local and remote pieces"
      (let [[local tl] (place (text "local"))
            window     (koine/project-window local res)]
        (is (= #{t1 t2 t3 tl} (set (keys (:hyle window)))))))))

(deftest outward-links-of-a-fetched-piece-are-followed
  (let [pa (text "alpha")
        ta (own-topos pa)
        pb (text "bee")
        tb (own-topos pb)
        a  (-> c/empty-cosmos
               (c/admit ta pa)
               (c/link ta (gref kb tb)))
        b  (-> c/empty-cosmos (c/admit tb pb))
        res (koine/resolve {ka (open-handler ka a) kb (open-handler kb b)} (gref ka ta) {})]
    (is (= :ok (:status res)))
    (is (= #{ta tb} (set (keys (get-in res [:result :pieces])))))
    (is (= (gref kb tb) (get-in res [:result :provenance tb :ref])))))

;; --- the five budgets, each independently enforced ---------------------------

(deftest settled-budgets-are-the-f2-numbers
  (is (= {:depth 16
          :fetches 256
          :bytes (* 8 1024 1024)
          :wall-ms 2000
          :handlers 8}
         koine/default-budgets)))

(deftest depth-budget-refuses-loudly
  (let [res (koine/resolve chain-registry (gref ka t1) {:budgets {:depth 2}})]
    (is (= :error (:status res)))
    (is (= :depth (get-in res [:cause :budget-exceeded :budget])))
    (is (= 2 (get-in res [:cause :budget-exceeded :limit])))
    (is (= 3 (get-in res [:cause :budget-exceeded :actual])))))

(deftest fetches-budget-refuses-loudly
  (let [res (koine/resolve chain-registry (gref ka t1) {:budgets {:fetches 2}})]
    (is (= :error (:status res)))
    (is (= :fetches (get-in res [:cause :budget-exceeded :budget])))
    (is (= 2 (get-in res [:cause :budget-exceeded :limit])))))

(deftest bytes-budget-refuses-loudly
  (let [[cosmos t] (place (text "a payload well over the byte cap"))
        res        (koine/resolve {ka (open-handler ka cosmos)} (gref ka t)
                                  {:budgets {:bytes 8}})]
    (is (= :error (:status res)))
    (is (= :bytes (get-in res [:cause :budget-exceeded :budget])))
    (is (= 8 (get-in res [:cause :budget-exceeded :limit])))))

(deftest a-metadata-only-resolve-records-no-materialization-provenance
  ;; The side map's :provenance is the MATERIALIZATION ledger: an entry is
  ;; written only where a piece is FETCHED (it carries :fetched-at and the
  ;; policy in force), and `project-window` ships the map into a served cosmos
  ;; on materialize. A peer that DENIES payload is still CONFIRMED by structural
  ;; metadata, and that confirmation reaches the cross-cosmos LINK author as
  ;; `:koine-origins` (the adapter's existence attribution) — never as a
  ;; provenance entry here. Recording one would claim a materialization that
  ;; never happened, and would let the per-topos union (cosmos/merge-koine)
  ;; accumulate origins for pieces the cosmos does not hold.
  (let [[cosmos t] (place (text "alpha"))
        res        (koine/resolve {ka (closed-handler ka cosmos)} (gref ka t) {})]
    (is (= :ok (:status res)) "existence is confirmed by metadata alone")
    (is (contains? (get-in res [:result :metadata]) t))
    (is (= {} (get-in res [:result :pieces])) "no payload crossed the boundary")
    (is (= {} (get-in res [:result :provenance]))
        "nothing was materialized, so there is nothing to attribute here")
    (is (= :payload (get-in res [:result :refusals (gref ka t)
                                 :cause :policy-denied :aspect])))))

(deftest wall-budget-refuses-loudly
  (let [ticks (atom 0)
        clock (fn [] (swap! ticks + 1000))
        res   (koine/resolve chain-registry (gref ka t1)
                             {:budgets {:wall-ms 5} :clock clock})]
    (is (= :error (:status res)))
    (is (= :wall-ms (get-in res [:cause :budget-exceeded :budget]))
        "the abort names the KNOB the operator configures (default-budgets and
the MCP budgets schema both spell it :wall-ms)")
    (is (= 5 (get-in res [:cause :budget-exceeded :limit])))))

(deftest handlers-budget-refuses-loudly
  (let [res (koine/resolve chain-registry (gref ka t1) {:budgets {:handlers 2}})]
    (is (= :error (:status res)))
    (is (= :handlers (get-in res [:cause :budget-exceeded :budget])))
    (is (= 2 (get-in res [:cause :budget-exceeded :limit])))))

(deftest budget-abort-is-not-silent-truncation
  (testing "a window cannot be projected from an aborted resolution"
    (let [res (koine/resolve chain-registry (gref ka t1) {:budgets {:depth 1}})]
      (is (= :error (:status res)))
      (is (= :error (:status (koine/project-window c/empty-cosmos res)))))))

;; --- cycles ------------------------------------------------------------------

(deftest a-cycle-terminates-instead-of-looping
  ;; The cycle runs through the OUTWARD LINKS, not through `:source`: a link is
  ;; not part of any piece's address, so a mutual pair is address-consistent,
  ;; while a mutual `:source` cycle cannot be (each address would commit to the
  ;; other's hash).
  (let [pa (text "alpha")
        ta (own-topos pa)
        pb (text "bee")
        tb (own-topos pb)
        a  (-> c/empty-cosmos
               (c/admit ta pa)
               (c/link ta (gref kb tb)))
        b  (-> c/empty-cosmos
               (c/admit tb pb)
               (c/link tb (gref ka ta)))
        res (koine/resolve {ka (open-handler ka a) kb (open-handler kb b)} (gref ka ta) {})]
    (is (= :ok (:status res)))
    (is (= #{ta tb} (set (keys (get-in res [:result :pieces])))))))

(deftest a-duplicate-deeper-path-does-not-trip-the-depth-budget
  (testing "a piece already reached shallower is skipped, not re-counted as depth"
    (let [sb   {:kind :syntagma :title "sb" :sequence [(gref kb ::leaf)]
                :demiourgos {:name "ada"}}
          tb   (own-topos sb)
          sa   {:kind :syntagma :title "sa" :sequence [(gref ka tb)]
                :demiourgos {:name "ada"}}
          ta   (own-topos sa)
          leaf (text "bee")
          tl   (own-topos leaf)
          a    (-> c/empty-cosmos
                   (c/admit ta sa)
                   (c/admit tb sb)
                   (c/link ta (gref kb tl)))
          b    (-> c/empty-cosmos (c/admit tl leaf))
          res  (koine/resolve {ka (open-handler ka a) kb (open-handler kb b)}
                              (gref ka ta) {:budgets {:depth 2}})]
      (is (= :ok (:status res)))
      (is (= #{ta tl tb} (set (keys (get-in res [:result :pieces]))))))))

;; --- policy ------------------------------------------------------------------

(deftest default-policy-denies-payload-but-allows-structural-metadata
  (let [piece      (text "hello")
        [cosmos t] (place piece)
        res        (koine/resolve {ka (closed-handler ka cosmos)} (gref ka t) {})]
    (is (= :ok (:status res)))
    (testing "structural metadata came back"
      (is (= {:kind :text :demiourgos {:name "ada"}}
             (get-in res [:result :metadata t]))))
    (testing "the payload did not, and the refusal is typed (never silently empty)"
      (is (not (contains? (get-in res [:result :pieces]) t)))
      (is (= :payload (get-in res [:result :refusals (gref ka t)
                                   :cause :policy-denied :aspect])))
      (is (= :default (get-in res [:result :refusals (gref ka t)
                                   :cause :policy-denied :policy]))))))

(deftest a-local-cosmos-allows-everything
  (let [piece      (text "hello")
        [cosmos t] (place piece)
        res        (koine/resolve {ka (koine/local-handler ka cosmos)} (gref ka t) {})]
    (is (= :ok (:status res)))
    (is (= piece (get-in res [:result :pieces t])))
    (is (= :allow-all (get-in res [:result :provenance t :policy])))))

(deftest denied-metadata-is-refused-with-a-typed-cause
  (let [deny-all   {:name :deny-all
                    :payload (constantly false)
                    :metadata (constantly false)}
        [cosmos t] (place (text "hello"))
        res        (koine/resolve {ka (koine/mem-handler cosmos {:key-id ka :policy deny-all})}
                                  (gref ka t) {})]
    (is (= :error (:status res)))
    (is (= :metadata (get-in res [:cause :policy-denied :aspect])))
    (is (= :deny-all (get-in res [:cause :policy-denied :policy])))))

;; --- requester identity ------------------------------------------------------

(deftest requester-identity-defaults-to-anonymous-and-is-recorded
  (let [[cosmos t] (place (text "hello"))
        reg    {ka (open-handler ka cosmos)}
        anon   (koine/resolve reg (gref ka t) {})
        alice  (koine/resolve reg (gref ka t) {:requester "alice"})]
    (is (= "anonymous"(get-in anon [:result :requester])))
    (is (= "alice" (get-in alice [:result :requester])))
    (is (= "alice" (get-in alice [:result :provenance t :requester])))))

(deftest the-delegation-chain-is-recorded-beside-the-requester
  (let [[cosmos t] (place (text "hello"))
        reg    {ka (open-handler ka cosmos)}
        agent  (koine/resolve reg (gref ka t)
                              {:requester "ada/scribe" :on-behalf-of "ada"})
        op     (koine/resolve reg (gref ka t) {:requester "ada"})]
    (testing "an agent's delegator rides on the result AND on every provenance entry"
      (is (= "ada/scribe" (get-in agent [:result :requester])))
      (is (= "ada" (get-in agent [:result :on-behalf-of])))
      (is (= "ada" (get-in agent [:result :provenance t :on-behalf-of]))))
    (testing "and an operator's own resolve carries NO delegation key at all"
      (is (not (contains? (:result op) :on-behalf-of)))
      (is (not (contains? (get-in op [:result :provenance t]) :on-behalf-of))))
    (testing "projection keeps the chain on the side map"
      (let [window (koine/project-window c/empty-cosmos agent)]
        (is (= "ada" (get-in window [:koine :on-behalf-of]))))
      (let [window (koine/project-window c/empty-cosmos op)]
        (is (not (contains? (:koine window) :on-behalf-of)))))))

;; --- purity ------------------------------------------------------------------

(deftest resolution-and-projection-are-pure
  (let [[local tl] (place (text "local"))
        snapshot   local
        res        (koine/resolve chain-registry (gref ka t1) {})
        window     (koine/project-window local res)]
    (testing "the input cosmos value is untouched"
      (is (identical? snapshot local))
      (is (= snapshot local))
      (is (nil? (:koine local))))
    (testing "the returned value contains local + remote pieces and the side map"
      (is (not (identical? local window)))
      (is (= #{t1 t2 t3 tl} (set (keys (:hyle window)))))
      (is (= "anonymous"(get-in window [:koine :requester]))))))

;; --- loud refusals -----------------------------------------------------------

(deftest an-unknown-key-id-is-refused-loudly
  (let [res (koine/resolve {} (gref ka absent-topos) {})]
    (is (= :error (:status res)))
    (is (= :unknown-key-id (get-in res [:cause :unresolved-global-ref :reason])))
    (is (= (gref ka absent-topos) (get-in res [:cause :unresolved-global-ref :ref])))))

(deftest an-absent-piece-is-refused-loudly
  (let [res (koine/resolve {ka (open-handler ka c/empty-cosmos)}
                           (gref ka absent-topos) {})]
    (is (= :error (:status res)))
    (is (= :absent (get-in res [:cause :unresolved-global-ref :reason])))
    (is (= absent-topos (get-in res [:cause :unresolved-global-ref :topos])))))

(deftest an-unresolvable-branch-is-annotated-not-fatal
  (let [pa     (methexis-to (gref kb absent-topos))
        ta     (own-topos pa)
        cosmos (-> c/empty-cosmos (c/admit ta pa))
        res    (koine/resolve {ka (open-handler ka cosmos)} (gref ka ta) {})]
    (is (= :ok (:status res)))
    (is (contains? (get-in res [:result :pieces]) ta))
    (is (= :unknown-key-id
           (get-in res [:result :refusals (gref kb absent-topos)
                        :cause :unresolved-global-ref :reason])))))

(deftest a-local-or-malformed-ref-is-refused
  (is (= :error (:status (koine/resolve {} absent-topos {}))))
  (is (contains? (:cause (koine/resolve {} absent-topos {})) :not-a-global-ref))
  (is (= :error (:status (koine/resolve {} "not-a-ref" {}))))
  (is (contains? (:cause (koine/resolve {} "not-a-ref" {})) :invalid-ref)))

;; --- the trust axis (orthogonal to disclosure) -------------------------------

(deftest the-link-trust-axis-is-ordered-and-refuses-by-default
  (is (false? (koine/link-trusted? :untrusted)))
  (is (false? (koine/link-trusted? nil)) "the default is untrusted")
  (is (false? (koine/link-trusted? :something-else)) "an unknown tier is not trusted")
  (is (true? (koine/link-trusted? :link)))
  (testing "the refusal names the peer and the REQUIRED tier"
    (is (= {:insufficient-trust {:peer "peer-k" :required :link :held :untrusted}}
           (koine/check-link-trust "peer-k" :untrusted)))
    (is (= {:insufficient-trust {:peer "peer-k" :required :link :held :untrusted}}
           (koine/check-link-trust "peer-k" nil))))
  (is (nil? (koine/check-link-trust "peer-k" :link))))

;; --- what a remote handler hands back is VERIFIED before it is admitted -------
;;
;; A handler is an ADAPTER: a corrupt, hostile or merely older remote cosmos can
;; answer at `topos` with bytes that do not derive it. Nothing else in the fetch
;; path re-derives an address — the boot boundary verifies the LOCAL store, and
;; the enfilade window verifies what it MATERIALIZES — so an unverified remote
;; piece would enter the served cosmos, and `project-window` ADMITS at bare
;; topoi (an `assoc-in`), so it would also REPLACE a local piece of the same
;; address. The oracle is the repo's single one: `dispatch/topos-of`, the same
;; function `store/verify-cosmos!` uses.

(defn- lying-handler
  "A handler that answers at `topos` with `piece`, whatever `piece` derives.
  `piece` is also what its metadata slice answers."
  [key-id topos piece]
  (reify koine/CosmosHandler
    (exists? [_ t] (= t topos))
    (fetch [_ _] piece)
    (links-from [_ _] nil)
    (metadata [_ _] piece)
    (policy [_] koine/allow-all-policy)))

(deftest a-fetched-piece-that-does-not-derive-its-address-is-refused
  (let [lie     (text "contenuto che non deriva l'indirizzo che lo nomina")
        asked   (hx \f)
        derived (own-topos lie)
        res     (koine/resolve {ka (lying-handler ka asked lie)} (gref ka asked) {})]
    (is (not= asked derived) "the fixture really is a lie")
    (testing "the bytes never enter the window"
      (is (not (contains? (get-in res [:result :pieces]) asked)))
      (is (not (contains? (get-in res [:result :provenance]) asked))
          "no provenance is recorded for a piece that was not admitted"))
    (testing "the refusal is TYPED and names the address it would have had"
      (let [cause (get-in res [:result :refusals (gref ka asked) :cause])]
        (is (contains? cause :topos-mismatch))
        (is (= asked (get-in cause [:topos-mismatch :topos])))
        (is (= derived (get-in cause [:topos-mismatch :derived])))
        (is (= ka (get-in cause [:topos-mismatch :key-id])))))
    (testing "resolution continues rather than aborting (a refusal, not a budget)"
      (is (= :ok (:status res))))))

(deftest a-lying-handler-cannot-shadow-a-local-piece
  (let [mine      (text "il mio contenuto")
        asked     (own-topos mine)
        local     (-> c/empty-cosmos (c/admit asked mine))
        theirs    (text "IL SUO contenuto")
        their     (-> c/empty-cosmos (c/admit asked theirs))
        res       (koine/resolve {ka (open-handler ka their)} (gref ka asked) {})
        window    (koine/project-window local res)]
    (is (not= mine theirs))
    (testing "the local piece is NOT replaced by the remote answer at its address"
      (is (= mine (c/hyle-at window asked)))
      (is (identical? (c/hyle-at local asked) (c/hyle-at window asked))
          "the very same piece value, not a rebuilt equal one"))))

(deftest a-fetched-piece-that-derives-its-address-is-admitted
  (let [piece      (text "un contenuto onesto")
        [cosmos t] (place piece)
        res        (koine/resolve {ka (open-handler ka cosmos)} (gref ka t) {})]
    (is (= piece (get-in res [:result :pieces t])))
    (is (empty? (get-in res [:result :refusals])))))

(deftest an-underivable-fetched-piece-is-refused-with-the-reason
  ;; A `:span`'s address derivation RENDERS its source (`span/span-topos-of`),
  ;; and F2a does not follow a fetched piece's BARE refs, so a remote span whose
  ;; source is not in the window cannot be verified even when the handler is
  ;; telling the truth. The refusal says so instead of admitting the bytes on
  ;; trust: `:unverifiable`, never a silent admit.
  (let [source     (text "una sorgente che NON e' nella finestra")
        st         (own-topos source)
        asked      (span/span-topos st 0 5)
        span-piece (span/span-piece st 0 5)
        res        (koine/resolve {ka (lying-handler ka asked span-piece)}
                                  (gref ka asked) {})]
    (is (not (contains? (get-in res [:result :pieces]) asked)))
    (let [cause (get-in res [:result :refusals (gref ka asked) :cause])]
      (is (contains? cause :unverifiable))
      (is (= :span (get-in cause [:unverifiable :kind])))
      (is (string? (get-in cause [:unverifiable :why]))))

    (testing "and it IS admitted when its source is already in the window"
      ;; the source must be ADMITTED FIRST — reached in the same resolution
      ;; (here through the source's own outward link), since a bare `:source` is
      ;; never followed and nothing else can bring it into the context.
      (let [src    (text "sorgente nella finestra")
            st2    (own-topos src)
            sp     (span/span-topos st2 0 5)
            piece  (span/span-piece st2 0 5)
            cosmos (-> c/empty-cosmos
                       (c/admit st2 src)
                       (c/admit sp piece)
                       (c/link st2 (gref ka sp)))
            res2   (koine/resolve {ka (open-handler ka cosmos)} (gref ka st2) {})]
        (is (= #{st2 sp} (set (keys (get-in res2 [:result :pieces])))))
        (is (= piece (get-in res2 [:result :pieces sp])))))))
