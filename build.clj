(ns build
  "Publishing (ROADMAP P6): builds a single deployable jar of the pure
  Clojure core.

  Usage: clojure -T:build jar
         clojure -T:build deploy"
  (:require [clojure.tools.build.api :as b]))

(def lib 'io.github.tcduqkzzz/knowledgebase)
(def version "0.1.0")
(def staging "target/stage")
(def basis (b/create-basis {:project "deps.edn"}))
(def jar-file (format "target/%s-%s.jar" (name lib) version))
(def pom-file (str staging "/META-INF/maven/" (or (namespace lib) (name lib))
                   "/" (name lib) "/pom.xml"))

(defn clean
  [_]
  (b/delete {:path "target"}))

(defn- do-jar
  []
  (b/delete {:path staging})
  ;; Copy Clojure sources into the staging dir.
  (b/copy-dir {:src-dirs   ["src/clojure"]
               :target-dir staging})
  (b/write-pom {:class-dir staging
                :lib       lib
                :version   version
                :basis     basis
                :src-dirs  ["src/clojure"]
                :scm       {:tag (str "v" version)}})
  (b/jar {:class-dir staging :jar-file jar-file})
  (println "Built" jar-file))

(defn jar
  [_]
  (do-jar))

(defn deploy
  "Deploy to Maven Central Portal (scaffolding; ROADMAP P6).

  Requires env vars CENTRAL_USERNAME and CENTRAL_PASSWORD (Sonatype Central
  Portal tokens), and GPG_PASSPHRASE if signing is enabled.

  TODO: verify the Central Portal publisher endpoint / auth flow per
  https://central.sonatype.org/publish/publish-portal-api/ once credentials
  exist."
  [_]
  (when-not (and (System/getenv "CENTRAL_USERNAME")
                 (System/getenv "CENTRAL_PASSWORD"))
    (throw (ex-info "Set CENTRAL_USERNAME/CENTRAL_PASSWORD to deploy" {})))
  (do-jar)
  ((requiring-resolve 'deps-deploy.deps-deploy/deploy)
   {:installer       :remote
    :artifact        jar-file
    :pom-file        pom-file
    :sign-releases?  false
    ;; deps-deploy expects a repo map {id {:url :username :password}}.
    ;; The Central Portal API endpoint replaces the classic Nexus deploy URL.
    :repository      {"central" {:url      "https://central.sonatype.com/api/v1/publisher"
                                 :username (System/getenv "CENTRAL_USERNAME")
                                 :password (System/getenv "CENTRAL_PASSWORD")}}}))
