(ns knowledgebase.driver-load-test
  "Every driver under `scripts/` must at least LOAD.

   WHY (docs/DOGFOOD.md F37): `scripts/` is NOT on the classpath, so `clojure -M:test` never loads a
   driver — and a driver that cannot compile is therefore invisible to the suite. `scripts/kb_enrich.clj`
   carried a docstring with an unescaped nested double quote from 2026-10-16 (`3252827`) to 2026-10-17:
   the string closed early and `off/len` landed where `defn-`'s parameter vector goes, so the whole
   enrichment layer could not run while the suite stayed green —

     Syntax error macroexpanding clojure.core/defn- at (scripts/kb_enrich.clj:153:1).
     off/len - failed: vector? at: [:fn-tail :arity-1 :params] spec: :clojure.core.specs.alpha/param-list

   — and the layer was consequently absent from the derived cosmos while the log claimed it was
   idempotent (F38). A green suite is evidence about the suite.

   This checks the FORM — read, then MACROEXPAND — and never evaluates, so it is fast, has no side
   effect, and cannot run a driver's `-main` (several of these drivers boot a store and pack a
   journal). It catches the class that bit here and nothing narrower."
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]))

(defn- driver-files []
  (->> (file-seq (io/file "scripts"))
       (filter #(.isFile ^java.io.File %))
       (filter #(str/ends-with? (.getName ^java.io.File %) ".clj"))
       (sort-by #(.getName ^java.io.File %))))

(defn- forms [f]
  (with-open [r (java.io.PushbackReader. (io/reader f))]
    (loop [acc []]
      (let [x (read {:eof ::eof :read-cond :allow} r)]
        (if (= x ::eof) acc (recur (conj acc x)))))))

(defn- bad-forms
  "Every form of `f` that cannot be read or macroexpanded, as `{:index :msg :form}`."
  [f]
  (try
    (into []
          (keep-indexed
           (fn [i form]
             (try (macroexpand form) nil
                  (catch Throwable e {:index (inc i)
                                      :msg   (str (class e) ": " (.getMessage e))
                                      :form  (let [s (pr-str form)] (subs s 0 (min 120 (count s))))}))))
          (forms f))
    (catch Throwable e
      [{:index nil :msg (str "READ " (class e) ": " (.getMessage e)) :form nil}])))

(deftest the-corpus-ingests-the-handoff-log
  (testing "F49: AGENTS.md was split so the 64 KB harness payload keeps the rules; the log is
            institutional memory and must stay in the CORPUS, which is a different reader"
    (load-file "scripts/kb_dogfood_build.clj")
    (let [dirs   @(resolve 'kb-dogfood-build/default-corpus-dirs)
          corpus (mapv #(.getCanonicalPath ^java.io.File %) ((resolve 'kb-dogfood-build/default-corpus)))
          log    (io/file "docs/handoffs/HANDOFF-LOG.md")]
      (is (some #{"docs/handoffs"} dirs)
          (str "the ingest dirs must name docs/handoffs explicitly: " (pr-str dirs)))
      (if (.exists log)
        (do (is (some #(= (.getCanonicalPath log) %) corpus)
                "docs/handoffs/HANDOFF-LOG.md must be in the ingest corpus")
            (testing "the pin: a string only the handoff log carries, so a later split that
                      drops the file from the corpus fails HERE and not in a silent census"
              (is (str/includes? (slurp log) "CharAznable"))
              (is (not (str/includes? (slurp (io/file "AGENTS.md")) "CharAznable")))
              (is (not (str/includes? (slurp (io/file "docs/ORIENTATION.md")) "CharAznable")))))
        (is true "the log is absent on this tree (a fresh checkout before the split) — nothing to pin")))))

(deftest every-driver-loads
  (let [fs  (driver-files)
        bad (into {} (for [f fs
                           :let [b (bad-forms f)]
                           :when (seq b)]
                       [(.getName ^java.io.File f) b]))]
    (testing "scripts/ is not on the classpath, so nothing else loads these files"
      (is (pos? (count fs)) "expected to find drivers under scripts/"))
    (testing "no driver has a form that fails to read or macroexpand"
      (is (empty? bad)
          (str "driver form(s) that cannot load:\n"
               (str/join "\n"
                         (for [[file bs] (sort-by key bad)
                               b bs]
                           (str "  " file (when (:index b) (str " form#" (:index b)))
                                " :: " (:msg b) (when (:form b) (str "\n      " (:form b)))))))))))
