(ns rekey-extent-identities
  "One-shot, re-runnable, IDEMPOTENT migration from ADDRESS-AS-PIECE to
   ADDRESS-IS-AN-EXTENT.

   WHY (RULED 2026-10-16, `docs/research/document-content-relations.md` §10.4/§10.5):
   the span ADDRESS is `(source, off, len)` — the `<text>` member is gone — and a
   RELATION commits to the extent it asserts, so a store written before the ruling
   fails the boot boundary on BOTH recipes. The pure migration is
   `knowledgebase.store.extent-rekey` (unit-tested in
   `test/knowledgebase/extent_rekey_test.clj`); this script is the file-level driver:
   read, plan, validate in memory, write atomically, and say what moved.

   WHAT IT DOES to one store, in its own words:
     - drops every `:span` PIECE (an address is not a piece any more);
     - respells a participation over a span piece as the relation over the EXTENT
       (`{:kind :methexis :source <doc> :off n :len n}` at `methexis|<doc>|<off>|<len>`);
     - mints a relation for a span address something REFERRED to (`:sequence` member
       or link end) — the reification the ruling retires, kept as the assertion it
       actually was;
     - remaps every reference site: `:hyle` keys, `:links-fwd`/`:links-back` keys AND
       values, `:by-author` values, the `:spans` index (emptied — it held span
       pieces), `:sequence` members, `:arrangement`, `:edition-of`, `:ekdosis`
       `:parent`/`:children`;
     - leaves every whole-piece participation EXACTLY where it was (its identity is
       `methexis|<source>` before and after the ruling), so the ~10k of them in the
       real corpora do not move and a store with no span pieces is a no-op.

   It validates the migrated value in memory (`store/verify-cosmos!` plus every
   reference site) BEFORE writing, and writes through `store/atomic/replace-file!`.
   A second run reports `moved 0` and writes nothing.

   Run from the repo root (scripts/ is NOT on the classpath):
     clojure -M -e \"(load-file \\\"scripts/rekey_extent_identities.clj\\\") ((resolve 'rekey-extent-identities/-main))\"

   Optional args: cosmos paths (default the curated instrument + the bench tiers that
   hold relations). Sidecars are re-keyed with the base when they hold vectors for
   moved addresses."
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [knowledgebase.store :as store]
            [knowledgebase.store.atomic :as atomic]
            [knowledgebase.store.extent-rekey :as rekey]))

(def ^:private default-cosmoi
  ["target/kb-dogfood/cosmos.edn"
   "target/bench/regrow/cosmos.edn"
   "target/bench/cosmos-1.edn"
   "target/bench/cosmos-2.edn"
   "target/bench/cosmos-4.edn"
   "target/bench/cosmos-5.edn"
   "target/bench/cosmos-10.edn"])

(defn- read-edn-file
  "Incremental parse: `slurp` would build the whole file through a StringBuffer and
   die past ~2^29 chars, which the big tiers cross."
  [path]
  (with-open [r (java.io.PushbackReader. (io/reader (io/file path)))]
    (edn/read {:eof ::eof} r)))

(defn- migrate-store!
  [path]
  (println "\n=====" path)
  (let [cosmos (read-edn-file path)
        n      (count (:hyle cosmos))
        before (try (store/verify-cosmos! cosmos) :passes
                    (catch Exception e (str "REFUSES (" (.getMessage e) ")")))
        spans  (count (filter #(= :span (:kind (val %))) (:hyle cosmos)))
        meths  (count (filter #(= :methexis (:kind (val %))) (:hyle cosmos)))]
    (println " pieces:" n " spans:" spans " relations:" meths)
    (println " verify-before:" before)
    (let [plan (rekey/plan cosmos)]
      (println " plan:" (pr-str (select-keys plan [:moved]))
               " extents:" (count (:extents plan)) " spanned:" (count (:spanned plan)))
      (if (zero? (:moved plan))
        (println " nothing to migrate — no write (already at the new identities)")
        (let [{:keys [cosmos report]} (rekey/rekey cosmos)]
          (println " report:" (pr-str report))
          (store/verify-cosmos! cosmos)                      ;; throws if we broke it
          (let [p (atomic/replace-file! path (pr-str cosmos))]
            (println " wrote" p))
          (println " verify-after:" (if (try (store/verify-cosmos! (read-edn-file path))
                                             (catch Exception _ nil))
                                      "passes" "FAILS")))))))

(defn -main
  [& args]
  (let [paths (if (seq args) (vec args) default-cosmoi)]
    (doseq [p paths]
      (if (.exists (io/file p))
        (migrate-store! p)
        (println "\n=====" p "\n absent — skipped")))
    (println "\ndone.")))
