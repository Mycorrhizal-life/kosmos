(ns knowledgebase.dependency-pin-test
  "Owner ruling: KnowledgeBase core must never depend on a consumer (hartig)."
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]))

(defn- source-files []
  (->> (file-seq (io/file "src/clojure"))
       (filter #(and (.isFile ^java.io.File %)
                     (str/ends-with? (.getName ^java.io.File %) ".clj")))))

(defn- consumer-references [text]
  (vec
    (keep
      (fn [line]
        (let [code (-> line
                       (str/split #";" 2)
                       first
                       (str/replace #"\"[^\"]*\"" ""))]
          (when (re-find
                  #"(?i)(?:\bhartig/|\bhartig\.\w|\bcosmonaut/|\bcosmonaut\.\w|\b(?:require|use|import)\b[^\)]*\b(?:hartig|cosmonaut)\b)"
                  code)
            line)))
      (str/split-lines text))))

(deftest core-has-no-consumer-symbols
  (testing "no hartig/cosmonaut symbol is reachable from src/clojure"
    (doseq [f (source-files)]
      (let [bad (consumer-references (slurp f))]
        (is (empty? bad) (str (.getPath ^java.io.File f) ": " bad))))))
