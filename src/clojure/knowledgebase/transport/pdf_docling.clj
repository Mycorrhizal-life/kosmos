(ns knowledgebase.transport.pdf-docling
  "The docling PDF backend: an ENV-NAMED adapter with a typed refusal.

  It lives under transport/ because it SPAWNS A PROCESS and touches files: the architecture rule
  (test/knowledgebase/architecture_test.clj, goal-a) confines I/O to store/, facade and transport/, and
  the honest fix for this namespace was to move it, not to exempt it.

  The pure format SPI (`anagnosis.formats.pdf`) never reads a file or spawns a process, so the
  converter lives here, behind two environment variables:

    KB_PDF_DOCLING_PYTHON  an explicit interpreter (wins when set)
    KB_PDF_DOCLING_VENV    a venv ROOT; interpreted as <root>/bin/python

  When neither resolves to an executable, this namespace throws
  `{:error :no-pdf-backend :looked-for [...]}` — a TYPED refusal, never a fallback to a bare `python` on
  PATH, because a silent fallback would run whatever happens to be installed and produce a plausible
  wrong document. A configured path that does not exist is the same refusal, echoing the path.

  `convert!` runs the interpreter with a driver script (a temp file, so no shell quoting is involved),
  passing the PDF path and an output path. The driver exports PER PAGE — `<!-- page: N -->` markers then
  that page's markdown — because the earlier part-index labelling shifted every label after a page with
  no content. It prints a JSON summary (pages, chars) on stdout, which is the count the caller checks
  against `pdfinfo`."
  (:require [cheshire.core :as json]
            [clojure.java.io :as io]
            [clojure.string :as str])
  (:import (java.io File)))

(def ^:private python-var "KB_PDF_DOCLING_PYTHON")
(def ^:private venv-var "KB_PDF_DOCLING_VENV")

(defn- executable? [path]
  (let [f (io/file (str path))]
    (and (.isFile f) (.canExecute f))))

(defn resolve-backend
  "Resolve the docling interpreter from an ENV MAP (defaults to the process env).

  Returns {:python path :source :explicit|:venv}. Throws {:error :no-pdf-backend ...} when nothing
  usable is configured — the caller is expected to branch on that cause, not to catch a generic error."
  ([]
   (resolve-backend (System/getenv)))
  ([env]
   (let [looked-for [python-var venv-var]
         py         (get env python-var)
         venv       (get env venv-var)
         venv-python (when (seq venv) (str (io/file venv "bin" "python")))]
     (cond
       (some? py)
       (if (executable? py)
         {:python py :source :explicit}
         (throw (ex-info (str "no PDF backend: " python-var " is set to " py
                              " but that is not an executable file")
                         {:error :no-pdf-backend :looked-for looked-for :python py})))

       (some? venv)
       (if (executable? venv-python)
         {:python venv-python :source :venv}
         (throw (ex-info (str "no PDF backend: " venv-var " is set to " venv
                              " but " venv-python " is not an executable file")
                         {:error :no-pdf-backend :looked-for looked-for :python venv-python
                          :venv venv})))

       :else
       (throw (ex-info (str "no PDF backend configured: set " python-var " (an interpreter) or "
                            venv-var " (a venv root containing bin/python). PDF ingestion refuses "
                            "rather than falling back to whatever `python` is on PATH.")
                       {:error :no-pdf-backend :looked-for looked-for}))))))

(def ^:private driver-script
  "Docling, exported PER PAGE so the page markers are page numbers rather than part indices.
  argv: <pdf> <out-markdown>; prints {\"pages\", \"chars\"} on stdout."
  (str "import sys, json\n"
       "from docling.document_converter import DocumentConverter, PdfFormatOption\n"
       "from docling.datamodel.pipeline_options import PdfPipelineOptions\n"
       "from docling.datamodel.base_models import InputFormat\n"
       "pdf, out = sys.argv[1], sys.argv[2]\n"
       "opts = PdfPipelineOptions(); opts.do_ocr = True; opts.do_table_structure = True\n"
       "conv = DocumentConverter(format_options={InputFormat.PDF: PdfFormatOption(pipeline_options=opts)})\n"
       "doc = conv.convert(pdf).document\n"
       "parts = []\n"
       "for k in sorted(doc.pages):\n"
       "    body = doc.export_to_markdown(page_no=k).rstrip('\\n')\n"
       "    parts.append('<!-- page: %d -->\\n%s\\n' % (k, body))\n"
       "md = ''.join(parts)\n"
       "open(out, 'w', encoding='utf-8').write(md)\n"
       "print(json.dumps({'pages': len(doc.pages), 'chars': len(md)}))\n"))

(defn convert!
  "Run the configured interpreter over `pdf-path`; return
  {:markdown string :pages int :chars int :extractor :docling}.

  The backend is resolved from the environment unless `:backend` is supplied — the seam tests use to
  inject a fake interpreter without touching the process env."
  ([pdf-path] (convert! pdf-path {}))
  ([pdf-path {:keys [backend timeout-s] :or {timeout-s 7200}}]
   (let [{:keys [python]} (or backend (resolve-backend))
         script (File/createTempFile "anagnosis-pdf-driver" ".py")
         out    (File/createTempFile "anagnosis-pdf" ".md")]
     (try
       (spit script driver-script)
       (let [pb (doto (ProcessBuilder. ^java.util.List [python (str script) (str pdf-path) (str out)])
                  (.redirectErrorStream true))
             proc (.start pb)
             done (.waitFor proc timeout-s java.util.concurrent.TimeUnit/SECONDS)
             out-s (slurp (.getInputStream proc))]
         (when-not done
           (.destroyForcibly proc)
           (throw (ex-info (str "PDF conversion timed out after " timeout-s "s: " pdf-path)
                           {:error :pdf-backend-timeout :pdf (str pdf-path)})))
         (when-not (zero? (.exitValue proc))
           (throw (ex-info (str "PDF conversion failed (exit " (.exitValue proc) "): " pdf-path
                                "\n" (subs out-s 0 (min 800 (count out-s))))
                           {:error :pdf-backend-failed :pdf (str pdf-path)
                            :exit (.exitValue proc)})))
         (let [summary (try (json/parse-string (last (remove str/blank? (str/split-lines out-s))) true)
                            (catch Exception _ nil))
               md      (slurp out)]
           {:markdown md
            :pages (or (:pages summary) 0)
            :chars (or (:chars summary) (count md))
            :extractor :docling}))
       (finally
         (.delete script)
         (.delete out))))))
