;; UAT/QA fixture seeder: builds a deterministic, small, feature-complete
;; cosmos for the usertest/QA agent. Re-running wipes /tmp/kb-uat and yields
;; byte-identical topoi (content addressing).
;;
;; Identity is CONTENT-ADDRESSED: every piece is admitted at the topos derived
;; from its own kind|provenance|payload by the open `dispatch/topos-of` recipe
;; — never at a label hash. The boot boundary (`store/verify-cosmos!`, called
;; from `mcp/build-state`) re-derives every address and refuses a mismatch, so
;; label-addressed seed data is a fixture bug, not a framework bug. Every
;; reference (links, fork parent/child, methexis, syntagma sequence) is written
;; with the SAME derived value, so the whole fixture passes verification.
;;
;; Usage:
;;   clojure -J-Xmx2g -M -e '(load-file "scripts/uat_seed.clj")'
;;
;; Besides printing the addresses, the seeder writes them as EDN to
;; <cosmos>.topoi.edn so consumers (usertest/uat_run.py) READ the fixture's
;; addresses instead of hardcoding hashes that can drift.
(ns uat-seed)

(require '[clojure.java.io :as io]
         '[clojure.string :as str]
         '[knowledgebase.cosmos :as c]
         '[knowledgebase.dispatch :as d]
         '[knowledgebase.syntagma :as sy]
         '[knowledgebase.store :as store]
         '[knowledgebase.store.edn :as edn-store]
         '[knowledgebase.store.enfilade :as se]
         ;; the boot boundary loads EVERY built-in datatype (demiourgia does
         ;; the same): the identity recipe is registered by the datatype's own
         ;; defmethod, so an unloaded datatype would fall back to :default.
         '[knowledgebase.span]
         '[knowledgebase.types.url]
         '[knowledgebase.types.adoption])

(def dir "/tmp/kb-uat")
(def cpath (str dir "/cosmos.edn"))

(when (.exists (io/file dir))
  (doseq [^java.io.File f (reverse (file-seq (io/file dir)))]
    (.delete f)))
(.mkdirs (io/file dir))

(def ^:private ada {:name "ada"})
(def ^:private bob {:name "bob"})

(println "== seeding deterministic UAT cosmos")

;; Every piece is defined as a VALUE; its topos is derived from that value by
;; the framework's own recipe (the single identity oracle). The `pieces` map is
;; keyed by a stable label used only for printing / the manifest.
(def ^:private payloads
  {:uat-p0 {:kind :payload :title "Transclusion"
            :payload "Transclusion is the same content knowably in more than one place."
            :demiourgos ada}
   :uat-p1 {:kind :payload :title "Enfilade"
            :payload "The enfilade is a tree over the istream; cutting text rearranges pointers."
            :demiourgos bob}
   :uat-p2 {:kind :payload :title "Concern Note"
            :payload "A concern is not cern; boundaries matter for containment."
            :demiourgos bob}
   :uat-p3 {:kind :payload :title "Apeiron Dossier"
            :payload "Anaximander called the boundless reservoir the apeiron."
            :demiourgos ada}
   ;; boundary negative-control: 'cern' occurs only INSIDE the word 'concerned':
   :uat-p4 {:kind :payload :title "Concerned Fragment"
            :payload "I am concerned about boundaries, substring traps included."
            :demiourgos bob}
   ;; divergent edition of uat-p0 (same title, different payload/author)
   :uat-p0-v2 {:kind :payload :title "Transclusion"
               :payload "Transclusion, reconsidered: participation beats possession."
               :demiourgos bob}})

(def ^:private t (into {} (map (fn [[label piece]] [label (d/topos-of {} piece)]))
                       payloads))

;; 1. payload hyle, each admitted at its OWN content address
(def k1 (c/admit c/empty-cosmos (t :uat-p0) (payloads :uat-p0)))
(def k2 (c/admit k1 (t :uat-p1) (payloads :uat-p1)))
(def k3 (c/admit k2 (t :uat-p2) (payloads :uat-p2)))
(def k4 (c/admit k3 (t :uat-p3) (payloads :uat-p3)))
(def k4b (c/admit k4 (t :uat-p4) (payloads :uat-p4)))
(def k4c (c/link k4b (t :uat-p1) (t :uat-p4)))

;; 2. syndesmoi: bidirectional bonds
(def k5 (c/link k4c (t :uat-p0) (t :uat-p1)))
(def k6 (c/link k5 (t :uat-p0) (t :uat-p3)))

;; 3. ekdosis: divergent edition of uat-p0 (child at its own derived address)
(def k7 (c/fork k6 (t :uat-p0) (t :uat-p0-v2) (payloads :uat-p0-v2)))

;; 4. methexis: participation of uat-p1 (identity-transparent)
(def t-methexis (c/methexis-topos (t :uat-p1)))
(def k8 (c/methexis k7 (t :uat-p1)))

;; 5. syntagma: curated anthology (title+maker stable address)
(def t-anthology (sy/syntagma-topos "UAT Anthology" "ada"))
(def k9 (sy/compose k8 "UAT Anthology" "ada"
                    [t-methexis (t :uat-p3)]))

;; 6. persist base + derived enfilade artifacts
(store/save! (edn-store/edn-store cpath) k9)
(se/build-from-cosmos! cpath k9)

;; 7. manifest: the derived addresses, machine-readable for the harness
(def ^:private manifest
  (str "{" (str/join "\n "
                      (for [[label piece] payloads]
                        (str ":" (name label) " \"" (t label) "\"")))
       "\n :methexis-uat-p1 \"" t-methexis "\""
       "\n :syntagma \"" t-anthology "\""
       ;; uat-p0-v2 is a label under which the fork child was admitted
       "\n}"))
(spit (str cpath ".topoi.edn") manifest)

(println "== fixture written to" dir)
(println "   uat-p0 (Transclusion, ada):    " (t :uat-p0))
(println "   uat-p1 (Enfilade, bob):        " (t :uat-p1))
(println "   uat-p2 (Concern Note, bob):    " (t :uat-p2))
(println "   uat-p3 (Apeiron Dossier, ada): " (t :uat-p3))
(println "   uat-p4 (Concerned Fragment, bob):" (t :uat-p4))
(println "   uat-p0-v2 (fork child, bob):   " (t :uat-p0-v2))
(println "   methexis of uat-p1:            " t-methexis)
(println "   syntagma UAT Anthology / ada:  " t-anthology)
(println "   topoi manifest:                " (str cpath ".topoi.edn"))
(println "   hyle count (5 payloads + fork + methexis + syntagma):" (count (:hyle k9)))
(println "   enfilade blocks:"
           (count (.list (io/file (str dir "/cosmos.edn.enfilade/blocks")))))
(println "== expected behaviors: see usertest/UAT_RUNBOOK.md")
