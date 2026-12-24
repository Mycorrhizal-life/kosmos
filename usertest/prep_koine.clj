;; Koine UAT fixture seeder (F2b/F2c UAT arc).
;;
;; Builds deterministic LOCAL-FILE koine shards plus a served local cosmos, so
;; the koine scenarios added to usertest/uat_run.py can drive kb_resolve,
;; kb_link/kb_unlink and model negotiation over the MCP surface with NO network
;; shard (none exists yet: the transport handler is F3).
;;
;; What lands in the fixture dir (default /tmp/kb-uat-koine, KB_UAT_KOINE_DIR).
;; It is a SIBLING of the main UAT fixture dir on purpose: scripts/uat_seed.clj
;; wipes /tmp/kb-uat wholesale, so a koine fixture under it would be destroyed by
;; every re-seed of the other fixture.
;;
;;   shard-a.edn   peer A (:allow-all) — the resolution root, a WIDE fan-out
;;                 piece (200 global self-refs, for the wall/fetches/bytes
;;                 budgets) and a HUB piece (10 distinct peer refs, for the
;;                 :handlers budget and the "many shards" topology)
;;   shard-b.edn   peer B (:default in most registries) — the piece a-root and
;;                 a-hub point at; a SHARED piece (same content address as A's
;;                 and E's, for the provenance-union check)
;;   shard-e.edn   peer E (:allow-all) — the second origin of the SHARED topos
;;   shard-c1..c8.edn  peers C1..C8 — one payload each, reached only by a-hub,
;;                 so a resolve through the hub touches 10 distinct handlers
;;   local.edn     the SERVED cosmos (one payload, kind :payload)
;;   koine.topoi.edn   the derived addresses, machine-readable for the harness
;;
;; Identity is CONTENT-ADDRESSED: every piece is defined as a VALUE and admitted
;; at the topos `dispatch/topos-of` derives from it — never at a label hash —
;; and every global ref is spelled with the same derived value. A shard file is
;; restored by `knowledgebase.store.koine/handler-from-config` WITHOUT the boot
;; boundary's `verify-cosmos!`, so a label-addressed shard would be a fixture bug
;; that only shows up as mystery `:absent` refusals.
;;
;; The global refs a shard carries are written with `cosmos/link` (raw link
;; table): a shard's OUTWARD links are exactly what `CosmosHandler/links-from`
;; answers, which is one of the two sources `koine/followable-refs` follows.
;;
;; Usage:
;;   clojure -J-Xmx2g -M -e '(load-file "usertest/prep_koine.clj")'
;;
;; Re-running is idempotent: it wipes the fixture dir and rebuilds byte-identical
;; topoi (content addressing).
(ns koine-fixture)

(require '[clojure.java.io :as io]
         '[knowledgebase.cosmos :as c]
         '[knowledgebase.dispatch :as d]
         '[knowledgebase.store :as store]
         '[knowledgebase.store.edn :as edn-store])

(def dir (or (System/getenv "KB_UAT_KOINE_DIR") "/tmp/kb-uat-koine"))

(when (.exists (io/file dir))
  (doseq [^java.io.File f (reverse (file-seq (io/file dir)))]
    (.delete f)))
(.mkdirs (io/file dir))

(defn- path [nm] (str dir "/" nm))

;; --- the peers -----------------------------------------------------------------
;; CosmosIds are 64-hex fingerprints; these are stable synthetic ids (a real id
;; is SHA-256 over an algorithm-tagged public key — see knowledgebase.cosmos-id).
(def key-a  (apply str (repeat 64 "a")))
(def key-b  (apply str (repeat 64 "b")))
(def key-e  (apply str (repeat 64 "e")))
(def key-unknown (apply str (repeat 64 "9")))
(defn- ckey [i] (apply str (repeat 64 (str i))))       ; 1..8 -> peers C1..C8
(def c-keys (vec (map ckey (range 1 9))))

(defn- gref [key-id topos] (str "kosmos:" key-id ":" topos))

;; --- pieces (VALUES; the topos is derived from the value) -----------------------
(def peer-a {:name "peer-a"})
(def peer-b {:name "peer-b"})
(def peer-shared {:name "koine-shared"})
(def local-author {:name "local-author"})

(def wide-n 200)

(defn- payload [title body author]
  {:kind :payload :title title :payload body :demiourgos author})

(def p-a-root   (payload "Koine Alpha Root"  "koine-alpha-root: the resolution root of peer A." peer-a))
(def p-a-wide   (payload "Koine Wide Hub"    "koine-wide-hub: a 200-way fan-out inside one peer." peer-a))
(def p-a-hub    (payload "Koine Shard Hub"   "koine-shard-hub: one ref per peer." peer-a))
(def p-a-shared (payload "Koine Shared Note" "koine-shared-marker: the same content in two cosmoi." peer-shared))
(def p-b-piece  (payload "Koine Remote Piece" "koine-remote-beta-text: peer B's payload." peer-b))
(def p-e-shared (payload "Koine Shared Note" "koine-shared-marker: the same content in two cosmoi." peer-shared))
(def p-local    (payload "Koine Local Note"  "koine-local-gamma-text: served locally." local-author))

(defn- wide-piece [i]
  (payload (str "Koine Wide " i) (str "koine-wide-" i ": a fan-out leaf.") peer-a))

(defn- c-piece [i]
  (payload (str "Koine Shard " i) (str "koine-shard-c" i ": a shard leaf.") peer-a))

(def ^:private t-root   (d/topos-of {} p-a-root))
(def ^:private t-wide   (d/topos-of {} p-a-wide))
(def ^:private t-hub    (d/topos-of {} p-a-hub))
(def ^:private t-shared (d/topos-of {} p-a-shared))
(def ^:private t-b      (d/topos-of {} p-b-piece))
(def ^:private t-local  (d/topos-of {} p-local))
(def ^:private t-wides  (vec (map #(d/topos-of {} (wide-piece %)) (range wide-n))))
(def ^:private t-cs     (vec (map #(d/topos-of {} (c-piece %)) (range 1 9))))

(when-not (and (= t-shared (d/topos-of {} p-e-shared))
               (= t-shared (d/topos-of {} p-a-shared)))
  (throw (ex-info "the SHARED piece is not the same content address in A and E"
                  {:a t-shared :e (d/topos-of {} p-e-shared)})))

;; an absent-but-well-formed topos: never admitted anywhere
(def t-absent (apply str (repeat 64 "0")))

(println "== seeding the koine UAT fixture into" dir)

;; --- shard A -------------------------------------------------------------------
(def a0 (-> c/empty-cosmos
            (c/admit t-root p-a-root)
            (c/admit t-wide p-a-wide)
            (c/admit t-hub  p-a-hub)
            (c/admit t-shared p-a-shared)))
(def a1 (reduce (fn [k i] (c/admit k (t-wides i) (wide-piece i))) a0 (range wide-n)))
;; the root's OUTWARD links: one peer-B ref (a 2-shard topology) + one ref to a
;; key-id NO registry serves (the transitive :unknown-key-id refusal)
(def a2 (-> a1
            (c/link t-root (gref key-b t-b))
            (c/link t-root (gref key-unknown t-absent))))
;; the wide hub: 200 GLOBAL refs back into the same peer (deep queue, 1 handler)
(def a3 (reduce (fn [k i] (c/link k t-wide (gref key-a (t-wides i)))) a2 (range wide-n)))
;; the shard hub: 9 MORE peers (B + C1..C8) -> 10 distinct handlers from A
(def a4 (reduce (fn [k [kid t]]
                  (c/link k t-hub (gref kid t)))
                (c/link a3 t-hub (gref key-b t-b))
                (map vector c-keys t-cs)))
(store/save! (edn-store/edn-store (path "shard-a.edn")) a4)

;; --- shard B -------------------------------------------------------------------
;; b-piece's outward link returns to A's root: the VISITED/CYCLE guard
(def b2 (-> c/empty-cosmos
            (c/admit t-b p-b-piece)
            (c/admit t-shared p-a-shared)))
(def b3 (c/link b2 t-b (gref key-a t-root)))
(store/save! (edn-store/edn-store (path "shard-b.edn")) b3)

;; --- shard E (the second origin of the SHARED topos) ----------------------------
(store/save! (edn-store/edn-store (path "shard-e.edn"))
             (c/admit c/empty-cosmos t-shared p-e-shared))

;; --- shards C1..C8 -------------------------------------------------------------
(doseq [[i kid] (map-indexed vector c-keys)
        :let [p (c-piece (inc i))]]
  (store/save! (edn-store/edn-store (path (str "shard-c" (inc i) ".edn")))
               (c/admit c/empty-cosmos (nth t-cs i) p)))

;; --- the served local cosmos ---------------------------------------------------
(store/save! (edn-store/edn-store (path "local.edn"))
             (c/admit c/empty-cosmos t-local p-local))

;; --- granted.edn: the same cosmos HOLDING an authority record (P2) --------------
;; A grant is an ordinary piece of kind :grant (knowledgebase.grant), so it is
;; admitted at its derived address like anything else. Its presence is what makes
;; the P2 authority gate EXIST: with no grant in force the gate is inert (the dev
;; path), and with one in force every call must be held by a grant naming the
;; actor that signed it. Verbs are the wire spellings grant/parse accepts.
(def p-grant
  {:kind       :grant
   :payload    {:grantee "anonymous" :target "local" :verbs ["read"]}
   :demiourgos {:name "operator"}})

(def t-grant (d/topos-of {} p-grant))

(store/save! (edn-store/edn-store (path "granted.edn"))
             (-> (c/admit c/empty-cosmos t-local p-local)
                 (c/admit t-grant p-grant)))

;; --- manifest (hex-only values: the harness reads `:label "hex"` pairs) ---------
(def manifest
  (str "{"
       "\n :key-a \"" key-a "\""
       "\n :key-b \"" key-b "\""
       "\n :key-e \"" key-e "\""
       "\n :key-unknown \"" key-unknown "\""
       (apply str (map-indexed (fn [i k] (str "\n :key-c" (inc i) " \"" k "\""))
                               c-keys))
       "\n :a-root \""   t-root "\""
       "\n :a-wide \""   t-wide "\""
       "\n :a-hub \""    t-hub "\""
       "\n :a-shared \"" t-shared "\""
       "\n :a-wide-last \"" (peek t-wides) "\""
       "\n :b-piece \""  t-b "\""
       "\n :e-shared \"" t-shared "\""
       (apply str (map-indexed (fn [i t] (str "\n :c" (inc i) "-piece \"" t "\""))
                               t-cs))
       "\n :t-absent \"" t-absent "\""
       "\n :l-local \""  t-local "\""
       "\n}\n"))
(spit (path "koine.topoi.edn") manifest)

(println "   shard-a.edn   peer A :allow-all  hyle" (count (:hyle a4))
         "(root" (subs t-root 0 8) "| wide hub" (subs t-wide 0 8)
         "| shard hub" (subs t-hub 0 8) ")")
(println "   shard-b.edn   peer B :default    hyle" (count (:hyle b3))
         "(piece" (subs t-b 0 8) "-> cycles back to A's root)")
(println "   shard-e.edn   peer E :allow-all  hyle 1   (SHARED" (subs t-shared 0 8) ")")
(println "   shard-c1..c8  peers C1..C8        hyle 1 each")
(println "   local.edn     served cosmos      hyle 1   (local" (subs t-local 0 8) ")")
(println "   granted.edn   local + ONE GRANT (grantee anonymous, verbs [read],"
         (subs t-grant 0 8) ")")
(println "   absent topos (never admitted):" (subs t-absent 0 8) "…")
(println "   manifest:" (path "koine.topoi.edn"))
(println "== expected behaviors: docs/UAT_RUNBOOK.md §3 L/M/N")
