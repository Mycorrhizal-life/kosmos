(ns knowledgebase.cosmos-test
  "The pure-functional cosmos: persistent structures, bidirectional links,
  divergent ekdoseis, methexis by topos. Enfilade properties come free from
  immutability — the 'old' cosmos survives every operation."
  (:require [clojure.test :refer [deftest is testing]]
            [knowledgebase.topos :as topos]
            [knowledgebase.cosmos :as c]))

(def topos #(topos/of %))

(def ^:private piece
  (fn [payload] {:kind :payload :payload payload :demiourgos {:name "gabibbo"}}))

(deftest admission-is-idempotent-by-topos
  (let [t  (topos "prova")
        k1 (c/admit c/empty-cosmos t (piece "prova"))
        k2 (c/admit k1 t (piece "prova"))]
    (is (= (:hyle k1) (:hyle k2)))
    (is (= "prova" (:payload (c/hyle-at k2 t))))))

(deftest syndesmosi-are-traversable-in-both-directions
  (let [a (topos "origine")
        b (topos "citazione")
        k (c/link c/empty-cosmos a b)]
    (is (= #{b} (c/links-from k a)))
    (is (= #{a} (c/backlinks-of k b)))
    ;; and the empty cosmos never knew about any of it
    (is (= #{} (c/backlinks-of c/empty-cosmos b)))))

(deftest ekdoseis-are-divergent-and-coexist
  (let [parent (topos "bozza-prima")
        kid1   (topos "bozza-seconda")
        kid2   (topos "bozza-terza")
        k0     (c/birth c/empty-cosmos parent (piece "prima bozza"))
        k1     (c/fork k0 parent kid1 (piece "seconda bozza"))
        k2     (c/fork k1 parent kid2 (piece "terza bozza"))]
    ;; siblings under one parent, each with its own payload
    (is (= #{kid1 kid2} (c/alternatives-of k2 parent)))
    (testing "the inverse is DERIVED state at the cosmos level, not on the piece"
      (is (= #{kid1 kid2} (get (c/child-index k2) parent)))
      (is (not (contains? (c/hyle-at k2 parent) :edition-of))
          "the parent piece is not touched at all")
      (is (= parent (:edition-of (c/hyle-at k2 kid1)))
          "the child carries the AUTHORED assertion, which its address depends on"))
    (is (nil? (c/parent-of k2 parent)))
    (is (= parent (c/parent-of k2 kid1)))
    ;; structural sharing: earlier universes are untouched (enfilade property)
    (is (= #{} (c/alternatives-of k0 parent)))
    (is (= #{kid1} (c/alternatives-of k1 parent)))))

(deftest methexis-is-identity-transparent
  (let [src (topos "paragrafo-originale")
        k0  (c/admit c/empty-cosmos src (piece "testo condiviso"))
        k1  (c/methexis k0 src)
        k2  (c/methexis k1 src)]
    ;; participating twice in the same source yields the SAME place
    (is (= (c/methexis-topos src) (c/methexis-topos src)))
    ;; exactly two pieces exist: the origin + ONE participation. No copy of
    ;; the payload was stored — only the reference.
    (is (= 2 (count (c/all-hyle k2))))
    (is (= :methexis (:kind (c/hyle-at k2 (c/methexis-topos src)))))
    (is (nil? (:payload (c/hyle-at k2 (c/methexis-topos src)))))
    ;; resolution follows the reference back to the origin
    (is (= src (c/methexis-source k2 (c/methexis-topos src))))
    (is (= "testo condiviso" (:payload (c/resolve-methexis k2 (c/methexis-topos src)))))))

(deftest global-methexis-sources-fail-loudly
  ;; a global source needs the F2 resolver: throw, never return nil silently
  (let [g (str "kosmos:" (apply str (repeat 64 "a")) ":" (apply str (repeat 64 "b")))
        k (c/methexis c/empty-cosmos g)]
    (is (thrown? clojure.lang.ExceptionInfo
                 (c/resolve-methexis k (c/methexis-topos g))))))

;; --- Scale surface (Phase 4): indexes, batch, lazy traversal, pagination -----

(deftest demiourgos-index-answers-without-scanning
  (let [gabibbo {:name "gabibbo"}
        cecchi  {:name "ceccherini"}
        t1      (topos "uno")
        t2      (topos "due")
        t3      (topos "tre")
        k0      (c/admit c/empty-cosmos t1 (assoc (piece "uno") :demiourgos gabibbo))
        k1      (c/admit k0 t2 (assoc (piece "due") :demiourgos gabibbo))
        k       (c/admit k1 t3 (assoc (piece "tre") :demiourgos cecchi))]
    (is (= #{t1 t2} (c/by-demiourgos k "gabibbo")))
    (is (= #{t3} (c/by-demiourgos k "ceccherini")))
    (is (= #{} (c/by-demiourgos k "sconosciuto")))))

(deftest forks-index-their-authors-too
  (let [parent (topos "capo")
        kid    (topos "variante")
        k0     (c/birth c/empty-cosmos parent (assoc (piece "originale") :demiourgos {:name "ted"}))
        k      (c/fork k0 parent kid (assoc (piece "variante") :demiourgos {:name "roger"}))]
    (is (= #{kid} (c/by-demiourgos k "roger")))
    (is (= #{parent} (c/by-demiourgos k "ted")))))

(deftest spans-index-answers-without-scanning
  (let [source (topos "testo")
        k0     (c/admit c/empty-cosmos source (piece "The enfilade links documents."))
        s1     {:kind :span :source source :off 4 :len 8}
        s2     {:kind :span :source source :off 0 :len 3}
        t1     (topos "span-uno")
        t2     (topos "span-due")
        k      (-> k0 (c/admit t1 s1) (c/admit t2 s2))]
    (is (= #{t1 t2} (c/spans-of k source)))
    (is (= #{} (c/spans-of k (topos "altro"))))))

(deftest spans-index-ignores-non-span-pieces
  (let [source (topos "testo")
        k0     (c/admit c/empty-cosmos source (piece "The enfilade links documents."))
        k      (c/admit k0 (topos "ordinario") (piece "not a span"))]
    (is (= #{} (c/spans-of k source)))))

;; --- Lineage reads: the shape of "is there a newer edition?" --------------------

(deftest lineage-leaves-under-divergence
  ;; two divergent forks: there is no newest, so the LEAF SET is the honest
  ;; answer — sorted, with the ambiguity named rather than ranked away
  (let [root (topos "lin-root")
        kid1 (topos "lin-kid-uno")
        kid2 (topos "lin-kid-due")
        k0   (c/birth c/empty-cosmos root (piece "prima"))
        k1   (c/fork k0 root kid1 (piece "seconda"))
        k    (c/fork k1 root kid2 (piece "terza"))
        s    (c/lineage-summary k root)]
    (is (= (vec (sort [kid1 kid2])) (:leaves s)))
    (is (= (:leaves s) (vec (sort (:leaves s)))) "topos-sorted")
    (is (= 2 (:count s)))
    (is (true? (:ambiguous s)))
    (is (= root (:root s)))
    (is (= root (:current s)))
    (is (= 0 (:ancestors s)) "nothing stands above the root")
    ;; from one leaf: its own branch, one node above, still rooted at the origin
    (let [from-kid (c/lineage-summary k kid1)]
      (is (= root (:root from-kid)))
      (is (= kid1 (:current from-kid)))
      (is (= 1 (:ancestors from-kid)))
      (is (= [kid1] (:leaves from-kid)))
      (is (= 1 (:count from-kid)))
      (is (false? (:ambiguous from-kid))))))

(deftest lineage-of-a-single-chain
  (let [root (topos "chain-root")
        mid  (topos "chain-mid")
        tip  (topos "chain-tip")
        k0   (c/birth c/empty-cosmos root (piece "prima"))
        k1   (c/fork k0 root mid (piece "seconda"))
        k    (c/fork k1 mid tip (piece "terza"))
        s    (c/lineage-summary k tip)]
    (is (= [root mid] (c/lineage-ancestors k tip)) "root-first")
    (is (= [root mid tip] (conj (c/lineage-ancestors k tip) tip)))
    (is (= (vec (sort [mid tip])) (c/lineage-descendants k root)) "topos-sorted")
    (is (= [tip] (c/lineage-descendants k mid)))
    (is (= [] (c/lineage-descendants k tip)))
    (is (= root (:root s)))
    (is (= 2 (:ancestors s)))
    (is (= [tip] (:leaves s)))
    (is (= 1 (:count s)))
    (is (false? (:ambiguous s)))
    ;; a node the cosmos has never seen summarises as itself, not as an error
    (let [lone (topos "chain-ignoto")]
      (is (= [] (c/lineage-ancestors k lone)))
      (is (= [lone] (c/lineage-leaves k lone)))
      (is (= {:root lone :current lone :ancestors 0 :leaves [lone]
              :count 1 :ambiguous false}
             (c/lineage-summary k lone))))))

(deftest lineage-walks-terminate-on-a-legacy-self-loop
  ;; the old fork bug left self-looped ekdoseis in stored data: a read must
  ;; terminate, and such a node is its own root
  (let [x (topos "loop-x")
        y (topos "loop-y")
        k (-> c/empty-cosmos
              (c/admit x (assoc (piece "x") :edition-of x))
              (c/admit y (assoc (piece "y") :edition-of x)))]
    (is (= [] (c/lineage-ancestors k x)) "a self-parented node has no ancestor above it")
    (is (= x (:root (c/lineage-summary k x))))
    (is (= [x] (c/lineage-ancestors k y)))
    (is (= x (:root (c/lineage-summary k y))))
    ;; a two-node cycle terminates too, at the node where it closes
    (let [a  (topos "loop-a")
          b  (topos "loop-b")
          kc (-> k
                 (c/admit a (assoc (piece "a") :edition-of b))
                 (c/admit b (assoc (piece "b") :edition-of a)))]
      (is (= [b] (c/lineage-ancestors kc a)))
      (is (= b (:root (c/lineage-summary kc a)))))))

;; --- R8 sharding primitive: deterministic cosmos merge ------------------------

(deftest merging-disjoint-shards-unions-hyle-links-and-indexes
  (let [a (topos "shard-a")
        b (topos "shard-b")
        shard1 (-> c/empty-cosmos
                   (c/admit a (piece "alpha"))
                   (c/link a b))
        shard2 (c/admit c/empty-cosmos b (piece "beta"))
        merged (c/merge-cosmoi shard1 shard2)]
    (is (= #{a b} (set (keys (:hyle merged)))))
    (is (= #{b} (c/links-from merged a)))
    (is (= #{a} (c/backlinks-of merged b)))
    (is (= #{a b} (c/by-demiourgos merged "gabibbo")))))

(deftest merging-identical-cosmoi-is-idempotent
  (let [k (c/admit c/empty-cosmos (topos "solo") (piece "uno"))]
    (is (= k (c/merge-cosmoi k)))
    (is (= k (c/merge-cosmoi k k)))))

(deftest merging-conflicting-pieces-at-the-same-topos-refuses
  (let [t (topos "collide")
        k1 (c/admit c/empty-cosmos t (piece "prima"))
        k2 (c/admit c/empty-cosmos t (piece "seconda"))]
    (is (thrown? clojure.lang.ExceptionInfo (c/merge-cosmoi k1 k2)))))

;; --- F2b: the koine side map survives a merge --------------------------------

(defn- window
  "A cosmos carrying a `:koine` side map with one origin for `t`."
  [t origin]
  (assoc (c/admit c/empty-cosmos t (piece "stesso contenuto"))
         :koine {:root      (:ref origin)
                 :requester (:requester origin)
                 :provenance {t origin}
                 :refusals  {}}))

(deftest merging-windows-unions-koine-origins-per-topos
  ;; the SAME topos reached through two cosmoi is the SAME content-addressed
  ;; piece: origins UNION (a set), they never conflict.
  (let [t  (topos "shared-remote-piece")
        ka (topos "cosmos-a")
        kb (topos "cosmos-b")
        oa {:from ka :ref (str "kosmos:" ka ":" t)
            :fetched-at 1 :policy :allow-all :requester :anonymous}
        ob {:from kb :ref (str "kosmos:" kb ":" t)
            :fetched-at 2 :policy :allow-all :requester "alice"}
        m  (c/merge-cosmoi (window t oa) (window t ob))]
    (is (= #{oa ob} (get-in m [:koine :provenance t])))
    (is (= "stesso contenuto" (:payload (c/hyle-at m t))))))

(deftest merging-a-window-normalizes-its-origins-to-a-set
  (let [t (topos "one-origin")
        k (topos "cosmos-a")
        o {:from k :ref (str "kosmos:" k ":" t)
           :fetched-at 1 :policy :default :requester :anonymous}
        m (c/merge-cosmoi (window t o))]
    (is (= #{o} (get-in m [:koine :provenance t])))))

(deftest merging-plain-cosmoi-adds-no-koine-side-map
  ;; the existing merge contract is untouched when no input carries provenance
  (let [a (c/admit c/empty-cosmos (topos "plain-a") (piece "alpha"))
        b (c/admit c/empty-cosmos (topos "plain-b") (piece "beta"))
        m (c/merge-cosmoi a b)]
    (is (not (contains? m :koine)))
    (is (= #{(topos "plain-a") (topos "plain-b")} (set (keys (:hyle m)))))
    (is (= a (c/merge-cosmoi a)))))

(deftest merging-a-window-with-a-plain-cosmos-keeps-the-provenance
  (let [t (topos "remote-plus-local")
        k (topos "cosmos-a")
        o {:from k :ref (str "kosmos:" k ":" t)
           :fetched-at 1 :policy :allow-all :requester :anonymous}
        w (window t o)
        plain (c/admit c/empty-cosmos (topos "local-only") (piece "locale"))
        m (c/merge-cosmoi w plain)]
    (is (= #{o} (get-in m [:koine :provenance t])))
    (is (contains? (:hyle m) (topos "local-only")))))

(deftest merge-cosmoi-keeps-links-and-koine-provenance
  (let [a      (topos "merge-link-a")
        b      (topos "merge-link-b")
        kb     (topos "merge-cosmos-b")
        origin {:from kb :ref (str "kosmos:" kb ":" b) :fetched-at 1
                :policy :allow-all :requester :anonymous :trust :link}
        k      (-> c/empty-cosmos
                   (c/admit a (piece "uno"))
                   (c/link a b)
                   (assoc :koine {:provenance {b #{origin}} :refusals {}
                                  :requester :anonymous}))
        merged (c/merge-cosmoi k c/empty-cosmos)]
    (is (= #{b} (c/links-from merged a)))
    (is (= #{a} (c/backlinks-of merged b)))
    (is (= #{origin} (get-in merged [:koine :provenance b])))))

(deftest a-merged-window-tolerates-a-global-spelled-link-end
  ;; a legacy/hand-built cosmos may carry a global spelling in its link index
  ;; (the pre-slice write stored one verbatim); a merged window must report it
  ;; HONESTLY — the exact string, no nil, no throw. Followability on demand is
  ;; `koine/followable-refs`, which already filters global link ends (see
  ;; koine_test/outward-links-of-a-fetched-piece-are-followed).
  (let [a      (topos "legacy-local")
        g      (str "kosmos:" (topos "legacy-kb") ":" (topos "legacy-t"))
        legacy (-> c/empty-cosmos (c/admit a (piece "uno")) (c/link a g))
        merged (c/merge-cosmoi legacy c/empty-cosmos)]
    (is (= #{g} (c/links-from merged a)))
    (is (contains? (c/links-from merged a) g))))

(deftest normalize-cosmos-migrates-a-legacy-federation-side-map
  ;; pre-rename cosmos values carried the koine side map under `:federation`;
  ;; every disk-store restore calls normalize-cosmos, so it must land on `:koine`.
  (let [t (topos "legacy-window")
        k (topos "cosmos-a")
        o {:from k :ref (str "kosmos:" k ":" t)
           :fetched-at 1 :policy :allow-all :requester :anonymous}
        legacy   (assoc (c/admit c/empty-cosmos t (piece "stesso contenuto"))
                        :federation {:root t :requester :anonymous
                                     :provenance {t o} :refusals {}})
        migrated (c/normalize-cosmos legacy)]
    (is (not (contains? migrated :federation)) "the legacy key is gone")
    (is (= o (get-in migrated [:koine :provenance t])))
    (is (= :anonymous (get-in migrated [:koine :requester])))
    (testing "idempotent, and the pieces survive"
      (is (= migrated (c/normalize-cosmos migrated)))
      (is (= (piece "stesso contenuto") (c/hyle-at migrated t))))
    (testing "when both keys are present :koine wins and the legacy key is dropped"
      (is (= {:koine :new}
             (select-keys (c/normalize-cosmos {:hyle {} :federation :old :koine :new})
                          [:koine :federation]))))))

(deftest batch-admission-matches-single-admissions
  (let [entries (mapv (fn [i] [(topos (str "b-" i)) (piece (str "batch " i))]) (range 50))
        k1      (c/admit-all c/empty-cosmos entries)
        k2      (reduce (fn [k [t p]] (c/admit k t p)) c/empty-cosmos entries)]
    (is (= (:hyle k1) (:hyle k2)))
    (is (= 50 (count (c/all-hyle k1))))))

(deftest lazy-traversal-and-pagination
  (let [entries (mapv (fn [i] [(topos (str "p-" i)) (piece (str "pagina " i))]) (range 100))
        k       (c/admit-all c/empty-cosmos entries)
        all-ts  (doall (take 100 (c/topoi k)))
        [t0 p0] (first (c/hyle-page k nil 1))]
    (is (= 100 (count all-ts)))
    (is (= 5 (count (c/hyle-page k nil 5))))
    ;; paging from a known topos skips everything before it
    (is (not-any? #(= t0 %) (map first (c/hyle-page k t0 10))))
    (is (= p0 (c/hyle-at k t0)))))

(deftest hyle-page-resumes-in-sorted-order
  (let [entries (mapv (fn [i] [(topos (str "s-" (format "%03d" i))) (piece (str "scheda " i))]) (range 20))
        k       (c/admit-all c/empty-cosmos entries)
        sorted  (sort (keys (:hyle k)))
        page1   (c/hyle-page k nil 7)
        page2   (c/hyle-page k (first (last page1)) 7)
        page3   (c/hyle-page k (first (last page2)) 7)]
    ;; each page picks up exactly where the previous one stopped, in sorted order
    (is (= (vec (take 7 sorted)) (mapv first page1)))
    (is (= (vec (take 7 (drop 7 sorted))) (mapv first page2)))
    (is (= (vec (drop 14 sorted)) (mapv first page3)))))

(deftest hyle-is-sorted-and-normalizable
  (let [entries (mapv (fn [i] [(topos (str "n-" i)) (piece (str "norma " i))]) (range 10))
        k       (c/admit-all c/empty-cosmos entries)]
    ;; empty-cosmos hyle is a sorted map and stays sorted through admission
    (is (sorted? (:hyle k)))
    (is (= (sort (keys (:hyle k))) (keys (:hyle k))))
    ;; a plain-map :hyle (e.g. after an EDN round-trip) is restored to sorted
    (let [plain  (assoc k :hyle (into {} (:hyle k)))
          normal (c/normalize-cosmos plain)]
      (is (not (sorted? (:hyle plain))))
      (is (sorted? (:hyle normal)))
      (is (= (:hyle k) (:hyle normal))))))

(deftest merging-cosmoi-unions-authority-records
  ;; the :authority side map (P2: which grant authorized which record) is a
  ;; side map like :spans, so a MERGING write — `kb_resolve {materialize: true}`
  ;; merges a remote window INTO the served cosmos — must not erase it
  (let [t     (topos "authority-keyed")
        chain {:actor "ada" :authority "grant-1" :verb :write}
        k     (assoc c/empty-cosmos :authority {t chain})
        k2    (c/merge-cosmoi k c/empty-cosmos)]
    (is (= {t chain} (:authority k2)) "a merge keeps the record")
    (is (= {t chain} (:authority (c/merge-cosmoi c/empty-cosmos k)))
        "in either order")
    (is (nil? (:authority (c/merge-cosmoi c/empty-cosmos c/empty-cosmos)))
        "and plain merges add no key, as the koine contract does")))

;; --- the lineage walk has ONE bound, and an address is never derived past it ---
;;
;; `edition-root` (the oracle's ancestor walk) used to bound at 256 while the
;; lineage READS bound at 1000, and it sat silently: past 256 the derived
;; arrangement address stopped deriving from the origin while `lineage-summary`
;; still reported the true root — two public reads disagreeing, with no error.
;; Measured at depths 257 / 299 / 400. Reachable: a document edited ~300 times.

(defn- chain-of
  "A chain of `n` hand-built `:edition-of` links, oldest first: piece 0 is the
  ROOT (it names no parent) and each later piece names the previous one."
  [n]
  (let [ts (mapv #(topos (str "chain-" %)) (range n))]
    [ts (reduce (fn [k [prev t]]
                  (c/admit k t (cond-> (piece (str "link " t))
                                 (some? prev) (assoc :edition-of prev))))
                c/empty-cosmos
                (map vector (cons nil ts) ts))]))

(deftest the-lineage-root-agrees-between-the-oracle-and-the-reads
  (let [n 300
        [ts k] (chain-of n)]
    (testing "just UNDER the old oracle bound (256) both agree"
      (is (= (first ts) (#'knowledgebase.cosmos/edition-root k (nth ts 200)))))
    (testing "and past it they still agree — the walk and its bound are ONE rule"
      (is (= (first ts) (c/edition-root k (nth ts 299))) "the oracle's root")
      (is (= (first ts) (:root (c/lineage-summary k (nth ts 299))))
          "and the read's root is the same node"))))

(deftest a-walk-that-hits-its-bound-refuses-to-derive-an-address
  ;; silently returning the node it reached is what let the two reads disagree:
  ;; past the shared bound the oracle must SAY so, not derive a wrong address
  (let [[ts k] (chain-of 1001)]            ;; 1000 hops: exactly the shared bound
    (is (= (first ts) (c/edition-root k (last ts)))
        "at the bound the derivation still holds"))
  (let [[ts k] (chain-of 1002)]            ;; 1001 hops: one past it
    (testing "past it, the oracle refuses and the read flags the truncation"
      (is (= :lineage-too-deep
             (try (c/edition-root k (last ts)) nil
                  (catch Exception e (:cause (ex-data e))))))
      (is (true? (:truncated (c/lineage-summary k (last ts))))))))

(deftest a-missing-children-index-is-derived-not-assumed-empty
  ;; the index is DERIVED state: its absence must not read as "no children",
  ;; because that flips an authorization decision (a superseded grant would look
  ;; in force and re-grant a revoked verb).
  (let [parent (topos "idx-parent")
        kid1   (topos "idx-kid-1")
        kid2   (topos "idx-kid-2")
        k      (-> c/empty-cosmos
                   (c/admit parent (piece "p"))
                   (c/fork parent kid1 (piece "k1"))
                   (c/fork parent kid2 (piece "k2")))
        populated (c/child-index k)]
    (is (= #{kid1 kid2} (c/alternatives-of k parent)))
    (testing "dropping the derived key does not change the answer"
      (let [dropped (dissoc k :ekdosis-children)]
        (is (nil? (:ekdosis-children dropped)))
        (is (= #{kid1 kid2} (c/alternatives-of dropped parent)))
        (is (= populated (c/child-index dropped)))
        (is (= [kid1 kid2] (vec (sort (c/lineage-leaves dropped parent)))))))))

;; --- The relation commits to the EXTENT, never to the holder -------------------
;;
;; RULED 2026-10-16 (document-content-relations.md §10.5): a relation's identity is
;; the extent `(source, off, len)` — never the source alone (which cannot tell two
;; extents of one source apart) and never the holder (the holder IS the
;; arrangement: attributed, immutable, and already committed in its `:sequence`).
;; The WHOLE piece is the maximal extent and keeps its spelling `methexis|<source>`,
;; so ~10k whole-piece participations in the real corpora are unchanged.

(deftest a-relation-commits-to-the-extent-it-asserts
  (let [src (topos "relation-source")]
    (testing "two extents of one source are TWO relations"
      (is (not= (c/methexis-topos src 0 5) (c/methexis-topos src 6 7))))
    (testing "and the identity is the extent, recomputable by anyone"
      (is (= (topos/of (str "methexis|" src "|6|7")) (c/methexis-topos src 6 7))))
    (testing "the same extent asserted twice is ONE relation, however often held"
      (is (= (c/methexis-topos src 0 5) (c/methexis-topos src 0 5))))
    (testing "the whole piece is the maximal extent, spelled by the source alone"
      (is (= (topos/of (str "methexis|" src)) (c/methexis-topos src)))
      (is (not= (c/methexis-topos src) (c/methexis-topos src 0 5))))))

(deftest an-extent-carrying-relation-records-its-extent-and-not-the-holder
  (let [src (topos "relation-extent-source")
        k   (c/admit c/empty-cosmos src (piece "Alpha beta gamma"))
        k'  (c/methexis k src 6 4)
        mt  (c/methexis-topos src 6 4)]
    (testing "the relation names its source and its extent"
      (is (= {:kind :methexis :source src :off 6 :len 4}
             (c/hyle-at k' mt)))
      (is (= src (c/methexis-source k' mt))))
    (testing "the holder is NOT in the identity: two holders are one relation"
      (is (= mt (c/methexis-topos src 6 4)))
      (is (= 1 (count (filter (fn [[_ p]] (= :methexis (:kind p)))
                              (:hyle k'))))))
    (testing "the whole-piece arity stays byte-identical to today"
      (let [k2 (c/methexis k src)]
        (is (= {:kind :methexis :source src} (c/hyle-at k2 (c/methexis-topos src))))))))

;; --- admission time: a RECORD, not a derivation -------------------------------

(deftest admission-times-are-recorded-once-and-never-moved
  (let [t  (topos "entrata")
        k1 (-> c/empty-cosmos
               (c/admit t (piece "entrata"))
               (c/mark-admitted "2026-10-18T12:00:00Z" [t]))
        k2 (c/mark-admitted k1 "2026-10-18T13:30:00Z" [t])]
    (is (= "2026-10-18T12:00:00Z" (c/admitted-at k1 t)))
    (is (= "2026-10-18T12:00:00Z" (c/admitted-at k2 t))
        "FIRST write wins: an admission time answers 'when did this enter', not 'when was it touched'")
    (is (nil? (c/admitted-at k1 (topos "mai-vista")))
        "an absent record reads nil — the surface says :unknown, and nothing is invented")))

(deftest an-old-store-loads-with-an-EMPTY-admission-record
  (let [k (c/normalize-cosmos
           {:hyle (into (sorted-map) {(topos "antico") (piece "antico")})})]
    (is (= {} (:admitted k)) "defaulted like :spans — not an error, and NOT a backfill")
    (is (nil? (c/admitted-at k (topos "antico"))))
    (is (true? (c/admission-recorded? k))
        "the KEY says this cosmos CAN carry admission times; a missing entry says this piece predates them")))

(deftest admission-ordering-is-newest-first-with-untimed-pieces-last
  (let [a (topos "antica")
        b (topos "seconda")
        d (topos "terza")
        k (-> c/empty-cosmos
              (c/admit a (piece "antica"))
              (c/admit b (piece "seconda"))
              (c/admit d (piece "terza"))
              (c/mark-admitted "2026-10-18T12:00:00Z" [b])
              (c/mark-admitted "2026-10-18T13:00:00Z" [d]))]
    (is (= [d b a] (mapv first (c/hyle-page-by-admission k nil 10)))
        "newest first, and a piece with NO record goes last rather than being dropped")
    (is (= [b a] (mapv first (c/hyle-page-by-admission k d 10)))
        "`after` resumes INSIDE this order, not in topos order")
    (is (= [d] (mapv first (c/hyle-page-by-admission k nil 1)))
        "n bounds the page")))

(deftest merging-cosmoi-keeps-each-side-map-record
  (let [t (topos "condiviso")
        k1 (-> c/empty-cosmos (c/admit t (piece "condiviso"))
               (c/mark-admitted "2026-10-18T12:00:00Z" [t]))
        k2 (-> c/empty-cosmos (c/admit (topos "solo-due") (piece "solo-due"))
               (c/mark-admitted "2026-10-18T14:00:00Z" [(topos "solo-due")]))
        m  (c/merge-cosmoi k1 k2)]
    (is (= "2026-10-18T12:00:00Z" (c/admitted-at m t)))
    (is (= "2026-10-18T14:00:00Z" (c/admitted-at m (topos "solo-due")))
        "a materializing merge must not erase the local admission record")))
