(ns knowledgebase.anagnosis-ingest-driver-test
  "The reference ingest driver's `:retrieved-at` rule (docs/DOGFOOD.md F7).

  `scripts/anagnosis_ingest.clj` lives in scripts/ (NOT on the classpath), so this
  test loads it by path — the same way a caller does — and exercises its pure
  provenance helper, which is what F7 is about:

    * a file git tracks takes the REVISION's committer instant (stable under
      checkout and `touch`), not the file's mtime;
    * a path git cannot answer for (here: a temp file outside the repository)
      takes the documented mtime fallback, and the driver prints which documents
      did — never a silent fallback;
    * the loop's driver (`scripts/kb_dogfood_build.clj`) applies the same rule,
      so the two agree on the same file — F7's whole point was that a bare
      `touch` must not mint a new `:source` record for unchanged content.

  HARNESS NOTE. The git half needs a real checkout. `git archive <commit> | tar
  -x` — this repo's documented way to get a clean-scoped suite figure — exports
  NO `.git`, so `git log` cannot answer and the rule's git branch is not
  exercisable there. That test therefore states its requirement and SKIPS with a
  named line, the same shape as the tree's other gated tests (`^:live` in
  mcp_test.clj); the mtime-fallback assertions below run in BOTH contexts, so the
  rule is pinned either way and the archive run stays green rather than reporting
  five false failures."
  (:require [clojure.java.io :as io]
            [clojure.java.shell :as shell]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]))

(load-file "scripts/anagnosis_ingest.clj")
(load-file "scripts/kb_dogfood_build.clj")

(defn- reference-prov [f] (@#'anagnosis-ingest/provenance-time f))
(defn- loop-prov [f] (@#'kb-dogfood-build/provenance-time f))

(defn- git-checkout?
  "True when this tree has a `.git` that can answer `git log` — false for a
  `git archive` export, which is exactly the context the git assertions must
  not run in."
  []
  (try
    (let [{:keys [out exit]} (shell/sh "git" "rev-parse" "--is-inside-work-tree")]
      (and (zero? exit) (= "true" (str/trim out))))
    (catch Exception _ false)))

(defn- git-committer-instant [f]
  (let [{:keys [out exit]} (shell/sh "git" "log" "-1" "--format=%cI" "--" (.getCanonicalPath f))]
    (when (zero? exit) (str/trim out))))

(defn- same-instant? [a b]
  ;; `git --format=%cI` spells the committer instant with the LOCAL offset while
  ;; the driver stores `Instant/ofEpochSecond` (UTC, `…Z`): same instant, two
  ;; spellings — compare the instants, not the strings.
  (and a b (= (java.time.Instant/parse a) (java.time.Instant/parse b))))

(deftest a-tracked-file-takes-the-git-committer-instant
  (if-not (git-checkout?)
    (println "anagnosis-ingest-driver git provenance SKIPPED: this tree is not a git checkout "
             "(no .git — e.g. a `git archive` export), so the rule's git branch cannot run; "
             "the mtime-fallback tests below still do")
    (let [f      (io/file "docs/CURATION.md")
          expect (git-committer-instant f)
          ref-p  (reference-prov f)
          loop-p (loop-prov f)]
      (is (some? expect) "the fixture file must be tracked for this test to mean anything")
      (testing "the reference driver reads the revision, not the file"
        (is (= :git (:from ref-p)))
        (is (same-instant? expect (:retrieved-at ref-p))))
      (testing "and the loop's driver agrees on the same file (F7: the two now agree)"
        (is (= :git (:from loop-p)))
        (is (= (:retrieved-at ref-p) (:retrieved-at loop-p))
            "byte-for-byte, not merely the same instant: both drivers store the same form")))))

;; --- the fallback half: pinned in EVERY context, git checkout or not ------------

(deftest an-untracked-path-falls-back-to-the-mtime-and-says-which
  (let [f (io/file (System/getProperty "java.io.tmpdir") "kb-f7-untracked-fixture.md")]
    (try
      (spit f "an untracked fixture: git cannot answer for this path\n")
      (let [p (reference-prov f)]
        (is (= :mtime (:from p)) "a path outside the repository must take the documented fallback")
        (is (= (str (java.time.Instant/ofEpochMilli (.lastModified f))) (:retrieved-at p)))
        (testing "and the loop's driver agrees on the fallback too"
          (is (= (:from p) (:from (loop-prov f))))
          (is (= (:retrieved-at p) (:retrieved-at (loop-prov f))))))
      (finally (.delete f)))))

(deftest every-provenance-answer-carries-its-marker
  ;; the helper's contract, independent of which branch fires: a caller (and the
  ;; driver's report) can always say WHICH documents took the fallback. Both
  ;; drivers, both kinds of path — true under `git archive` as well.
  (let [tracked   (io/file "docs/CURATION.md")
        untracked (io/file (System/getProperty "java.io.tmpdir") "kb-f7-fixture-2.md")]
    (try
      (spit untracked "x\n")
      (doseq [f [tracked untracked]]
        (is (#{:git :mtime} (:from (reference-prov f))) (str "reference driver marker for " f))
        (is (#{:git :mtime} (:from (loop-prov f))) (str "loop driver marker for " f)))
      (is (= :mtime (:from (reference-prov untracked))) "an untracked path is never claimed as :git")
      (finally (.delete untracked)))))

;; --- the one-call ANSWER (slice B): counts + topoi, never payloads --------------------------------

(deftest summary-row-carries-counts-and-topoi-and-no-payload
  ;; The contract the maintainer asked for: "one agent-visible act that answers counts + topoi, payloads
  ;; never returned". A row that echoed a block's text would put the whole document back on the wire -
  ;; which is the amplification this whole slice exists to remove.
  (let [row (@#'anagnosis-ingest/summary-row
             "books/a.md"
             {:status :ok
              :result {:document-topos "TOPO-DOC"
                       :source {:topos "TOPO-SOURCE"}
                       :idempotent false
                       :blocks [{:topos "TOPO-B1" :text "A VERY LONG PAYLOAD THAT MUST NOT TRAVEL"}
                                {:topos "TOPO-B2" :text "ANOTHER LONG PAYLOAD"}]}}
             {:extractor {:tool "docling" :pages 2} :yield {:verdict :ok}
              :page-map {:verdict :ok :markers 2}})]
    (is (= "books/a.md" (:uri row)))
    (is (= "TOPO-DOC" (:topos row)))
    (is (= 2 (:blocks row)) "a count, not the blocks")
    (is (= ["TOPO-B1" "TOPO-B2"] (:piece-topoi row)) "topoi only")
    (is (= "TOPO-SOURCE" (:source-topos row)) "the source record's own address travels too")
    (is (= :ok (get-in row [:yield :verdict])))
    (is (= 2 (get-in row [:extractor :pages])))
    (is (not (contains? row :text)) "no payload key")
    (is (not-any? #(clojure.string/includes? (pr-str %) "PAYLOAD") (vals row))
        "no payload VALUE either - pr-str of the whole row must not contain the text")))

(deftest summary-row-reports-a-typed-failure-without-dropping-the-document
  (let [row (@#'anagnosis-ingest/summary-row "books/b.pdf" {:status :error
                                                            :cause {:error :no-pdf-backend}}
                                            {})]
    (is (= "books/b.pdf" (:uri row)))
    (is (= :error (:status row)) "a failure is a row, not a hole in the list")
    (is (= :no-pdf-backend (get-in row [:cause :error])) "the typed cause survives")))
