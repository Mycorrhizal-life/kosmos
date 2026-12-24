(ns knowledgebase.public-release-test
  (:require [clojure.java.io :as io]
            [clojure.java.shell :as sh]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]))

(def ^:private repo-root (System/getProperty "user.dir"))
(def ^:private script (str repo-root "/scripts/public_release.sh"))
(def ^:private owner-pattern (str "giuseppe" "verdi"))
(def ^:private canonical-email (str "hello" "@" "mycorrhizal.life"))
(def ^:private test-email (str "test" "@" "example.org"))
(def ^:private other-email (str "other" "@" "example.org"))
(def ^:private canonical-name "Kosmos Release")

(defn- shell! [& args]
  (let [r (apply sh/sh args)]
    (when-not (zero? (:exit r))
      (throw (ex-info (str "command failed: " (pr-str args) "\n" (:err r) (:out r))
                      {:exit (:exit r)})))
    r))

(defn- temp-dir []
  (.toFile (java.nio.file.Files/createTempDirectory
            "kb-public-release-test"
            (make-array java.nio.file.attribute.FileAttribute 0))))

(defn- make-repo [root]
  (let [repo (io/file root "repo")
        manifest (io/file root "manifest.json")]
    (.mkdirs repo)
    (shell! "git" "init" "-q" :dir (.getPath repo))
    (shell! "git" "config" "user.name" "Test" :dir (.getPath repo))
    (shell! "git" "config" "user.email" test-email :dir (.getPath repo))
    (spit (io/file repo "README.md") "hello\n")
    (shell! "git" "add" "README.md" :dir (.getPath repo))
    (shell! "git" "-c" "commit.gpgsign=false" "commit" "-qm" "init" :dir (.getPath repo))
    (spit manifest (str "{\"exclude\":[],\"replace\":{},\"rewrite\":[],"
                        "\"patterns\":[{\"name\":\"owner-name\",\"regex\":\""
                        owner-pattern "\"}]}"))
    {:repo (.getPath repo) :manifest (.getPath manifest)}))

(defn- run-release [{:keys [repo manifest]} out & extra]
  (apply sh/sh script repo out "--manifest" manifest extra))

(defn- log-identity [out]
  (let [r (shell! "git" "-C" out "log" "-1" "--format=%an <%ae> | %cn <%ce>")]
    (str/trim (:out r))))

(deftest export-identity-is-canonical-and-metadata-is-verified
  (let [root (temp-dir)
        {:keys [repo manifest] :as fixture} (make-repo root)]
    (try
      (testing "default identity is the canonical reachable author"
        (let [out (str root "/out-ok")
              r (run-release fixture out)]
          (is (zero? (:exit r)))
          (is (= (str canonical-name " <" canonical-email "> | "
                      canonical-name " <" canonical-email ">")
                 (log-identity out)))))

      (testing "a poisoned commit message is refused with a named hit"
        (let [out (str root "/out-poison")
              r (run-release fixture out "--message" (str "poison " owner-pattern))]
          (is (= 4 (:exit r)))
          (is (str/includes? (str (:out r) (:err r)) "owner-name"))
          (is (not (.exists (io/file out ".git"))))))

      (testing "a GIT_* identity override is refused by the post-commit assertion"
        (let [out (str root "/out-env")
              env (assoc (into {} (System/getenv))
                         "GIT_AUTHOR_EMAIL" other-email
                         "GIT_AUTHOR_NAME" "Other")
              r (sh/sh script repo out "--manifest" manifest
                       :env env :dir repo-root)]
          (is (= 4 (:exit r)))
          (is (str/includes? (str (:out r) (:err r)) "identity-author-email"))
          (is (not (.exists (io/file out ".git"))))))

      (testing "an unexpected trailer is refused"
        (let [out (str root "/out-trailer")
              r (run-release fixture out "--message"
                             (str "Initial\nCo-authored-by: Other <" other-email ">"))]
          (is (= 4 (:exit r)))
          (is (str/includes? (str (:out r) (:err r)) "forbidden-trailer"))
          (is (not (.exists (io/file out ".git"))))))
      (finally
        (doseq [f (reverse (file-seq root))]
          (.delete ^java.io.File f))))))
