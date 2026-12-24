(ns knowledgebase.embed-provision-verify-test
  "The PROVISIONER's verifier (2026-10-16 incident): a policy written with its
  closing `}` at the end of a `;` comment line is UNREADABLE — the EDN reader
  skips to end-of-line, so the form is unterminated — and every `build-state`
  threw `EOF while reading`. Through all of it `--verify-only` reported
  `byte-identical to the recorded policy`, because it compared BYTES and never
  READ the file. The check existed to answer 'is this provisioned model usable?'
  and was answering a narrower question.

  These tests drive the script's own `provision-one!` (via its var; scripts/ is
  not on the classpath, so the file is loaded here) against a temp model
  directory of SYMLINKS to the real provisioned artifacts, so the digest checks
  pass and only the policy checks decide. Gated on the artifacts being present."
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [knowledgebase.transport.ort :as ort])
  (:import (java.nio.file Files)
           (java.nio.file.attribute FileAttribute)))

(load-file "scripts/kb_embed_provision.clj")

(def ^:private provision-one! (deref (var kb-embed-provision/provision-one!)))
(def ^:private recorded-policy-text (deref (var kb-embed-provision/recorded-policy-text)))
(def ^:private recorded-policy (recorded-policy-text "bge-small-en-v1.5"))
(def ^:private readable? (deref (var kb-embed-provision/policy-readable?)))
(def ^:private policy-problem (deref (var kb-embed-provision/policy-problem)))

(def ^:private cache-dir
  (str (System/getProperty "user.home") "/.cache/kb-embed-models/bge-small-en-v1.5-int8"))

(defn- gated [label f]
  (if (.isDirectory (io/file cache-dir))
    (f)
    (println (str "embed-provision-verify-test " label " SKIPPED: no provisioned bge directory at "
                  cache-dir " — run scripts/kb_embed_provision.clj"))))

(defn- temp-model-dir
  "A model directory of symlinks to the real artifacts, with `policy` as its
  embedding.edn (nil = write nothing)."
  [policy]
  (let [dir (str (Files/createTempDirectory "kb-prov-verify" (make-array FileAttribute 0)))]
    (doseq [f ["model_quantized.onnx" "model_quantized.onnx_data" "vocab.txt" "config.json"]]
      (Files/createSymbolicLink
       (.toPath (io/file dir f))
       (.toPath (io/file cache-dir f))
       (make-array FileAttribute 0)))
    (when policy (spit (str dir "/embedding.edn") policy))
    dir))

(defn- run-verify [policy]
  (let [sw (java.io.StringWriter.)
        outcome (binding [*out* sw]
                  (provision-one! {:name "bge-small-en-v1.5" :dir (temp-model-dir policy)
                                   :verify-only? true :force? false}))]
    {:outcome outcome :out (str sw)}))

;; --- the predicates -----------------------------------------------------------

(deftest a-policy-is-read-not-just-compared
  (testing "the recorded template itself must be READABLE"
    (is (readable? recorded-policy))
    (is (nil? (policy-problem recorded-policy))))
  (testing "a `}` swallowed by a `;` comment is unreadable, and says why"
    (let [bad (str (str/replace recorded-policy #"\}\s*$" "") " ; }\n")]
      (is (false? (readable? bad)))
      (is (= :unreadable (:reason (policy-problem bad))))))
  (testing "a readable policy missing a member the backend needs is a problem too"
    (let [bad (str/replace recorded-policy #":max-tokens\s+512" ":untouched 1")]
      (is (= :shape (:reason (policy-problem bad))))
      (is (seq (:missing (policy-problem bad)))))))

;; --- the check itself ---------------------------------------------------------

(deftest verify-refuses-an-unreadable-policy-instead-of-blessing-its-bytes
  (gated "unreadable-policy"
         (fn []
           (testing "byte-identical to the recorded template, and readable: OK"
             (let [{:keys [outcome out]} (run-verify recorded-policy)]
               (is (= :ok outcome) out)
               (is (str/includes? out "byte-identical to the recorded policy"))))
           (testing "byte-identical to the template, but UNREADABLE: refused, never OK"
             (let [bad (str (str/replace recorded-policy #"\}\s*$" "") " ; }\n")
                   {:keys [outcome out]} (run-verify bad)]
               (is (= :failed outcome) out)
               (is (not (str/includes? out "byte-identical to the recorded policy"))
                   "the verifier must not report byte-identity for a file it cannot read")
               (is (str/includes? (str/lower-case out) "not readable"))))
           (testing "and an unreadable policy with DIFFERENT bytes is refused too (the old path)"
             (let [{:keys [outcome out]} (run-verify (str recorded-policy "\n"))]
               (is (= :failed outcome) out)
               (is (str/includes? out "differs from the recorded policy")))))))
