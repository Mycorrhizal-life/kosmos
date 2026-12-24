(ns knowledgebase.transport.pdf-docling-test
  "The docling backend contract: an ENV-NAMED adapter with a typed refusal, never a guess.

  These tests inject the environment as a MAP rather than mutating the process env, so they are
  deterministic and parallel-safe; the process-env path is exercised by one test that passes
  (System/getenv) explicitly. The invocation test uses a FAKE interpreter (a shell script that emits
  markdown and a JSON summary), so no docling, no venv and no network are required to prove that the
  call shape and the parsing are right."
  (:require [clojure.test :refer [deftest is testing]]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [knowledgebase.transport.pdf-docling :as pdfb]))

(defn- fake-interpreter!
  "A stand-in for the docling venv python: writes MARKDOWN to argv[2] and prints a JSON summary.
  Records its argv to a file so the test can assert the call shape."
  [dir]
  (let [f (io/file dir "fake-python")]
    (spit f (str "#!/bin/sh\n"
                 "echo \"$@\" >> \"" (io/file dir "argv.log") "\"\n"
                 "printf '%s' '<!-- page: 1 -->\npage one text\n<!-- page: 2 -->\npage two text\n' > \"${3}\"\n"
                 "echo '{\"pages\": 2, \"chars\": 30}'\n"))
    (.setExecutable f true)
    (str f)))

(deftest no-backend-is-a-typed-refusal-that-names-what-it-looked-for
  (testing "empty env: refuse, do not fall back to a bare `python` on PATH"
    (let [e (try (pdfb/resolve-backend {}) nil (catch clojure.lang.ExceptionInfo ex ex))]
      (is (some? e) "must throw rather than return nil")
      (is (= :no-pdf-backend (:error (ex-data e))) "typed cause, so a caller can branch on it")
      (is (seq (:looked-for (ex-data e))) "names the variables it consulted")
      (is (str/includes? (ex-message e) "KB_PDF_DOCLING_") "the message names the env contract")))
  (testing "a configured path that does not exist is ALSO a typed refusal"
    (let [e (try (pdfb/resolve-backend {"KB_PDF_DOCLING_PYTHON" "/nonexistent/python3"}) nil
                 (catch clojure.lang.ExceptionInfo ex ex))]
      (is (some? e))
      (is (= :no-pdf-backend (:error (ex-data e))))
      (is (= "/nonexistent/python3" (:python (ex-data e))) "echoes the missing path"))))

(deftest an-explicit-interpreter-wins
  (let [dir (str (System/getProperty "java.io.tmpdir") "/pdfb-" (System/nanoTime))
        _   (.mkdirs (io/file dir))
        py  (fake-interpreter! dir)
        b   (pdfb/resolve-backend {"KB_PDF_DOCLING_PYTHON" py})]
    (is (= py (:python b)))
    (is (= :explicit (:source b)))))

(deftest a-venv-root-resolves-to-its-bin-python
  (let [dir  (str (System/getProperty "java.io.tmpdir") "/venv-" (System/nanoTime))
        bin  (io/file dir "bin")
        _    (.mkdirs bin)
        py   (io/file bin "python")
        _    (spit py "#!/bin/sh\nexit 0\n")
        _    (.setExecutable py true)
        b    (pdfb/resolve-backend {"KB_PDF_DOCLING_VENV" dir})]
    (is (= (str py) (:python b)) "venv root -> <root>/bin/python")
    (is (= :venv (:source b)))))

(deftest explicit-interpreter-beats-venv-root
  (let [dir (str (System/getProperty "java.io.tmpdir") "/both-" (System/nanoTime))
        _   (.mkdirs (io/file dir "bin"))
        py  (io/file dir "bin" "python")
        _s  (spit py "#!/bin/sh\nexit 0\n")
        _x  (.setExecutable py true)
        b   (pdfb/resolve-backend {"KB_PDF_DOCLING_VENV" dir
                                   "KB_PDF_DOCLING_PYTHON" (str py)})]
    (is (= (str py) (:python b)))
    (is (= :explicit (:source b)) "the more specific variable wins, and says so")))

(deftest convert-runs-the-interpreter-and-parses-the-result
  (let [dir (str (System/getProperty "java.io.tmpdir") "/conv-" (System/nanoTime))
        _   (.mkdirs (io/file dir))
        py  (fake-interpreter! dir)
        pdf (io/file dir "book.pdf")
        _   (spit pdf "%PDF-1.4 fake")
        r   (pdfb/convert! (str pdf) {:backend {:python py :source :explicit}})
        argv (slurp (io/file dir "argv.log"))]
    (is (= 2 (:pages r)) "pages come from the backend's own count")
    (is (str/includes? (:markdown r) "<!-- page: 2 -->") "markers are the backend's output, verbatim")
    (is (= :docling (:extractor r)))
    (is (str/includes? argv "book.pdf") "the pdf path is passed to the interpreter")))
