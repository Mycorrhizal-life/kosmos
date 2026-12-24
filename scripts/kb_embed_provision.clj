(ns kb-embed-provision
  "Provision and verify the BUNDLED ONNX embedding model artifacts — the
  repository's answer to \"there is no embedding backend on this machine\".

  This is a FETCH/VERIFY script, deliberately NOT on the classpath (like every
  other `scripts/` driver) and it commits NO weights: it downloads the pinned
  artifacts into a directory OUTSIDE the repo (default
  `~/.cache/kb-embed-models/<model>/`, override with `--root` or
  `KB_EMBED_MODEL_CACHE`), verifies every byte against a recorded sha256, and
  writes the model directory's `embedding.edn` policy VERBATIM — the same bytes
  this repo's documentation records.

  The model decision is the maintainer's (docs/research/embedding-backends.md
  §7.1a/§10, DECIDED 2026-10-07):

    bge-small-en-v1.5 int8   384 dims, CLS pooling,  512-token ceiling  DEFAULT
    mxbai-embed-xsmall-v1 i8 384 dims, mean pooling, 4096-token context  ALTERNATIVE

  The last step of provisioning is a REAL LOAD through
  `knowledgebase.transport.ort`: artifact digests, token budget, graph I/O and
  the ONNX session are all checked exactly as they are at boot, and the pinned
  id the directory advertises is printed. Nothing here is trusted by the
  backend — a wrong artifact is refused at load, naming expected and found.

  Usage (scripts/ is NOT on the classpath):

    clojure -M -e '(load-file \"scripts/kb_embed_provision.clj\") ((resolve (quote kb-embed-provision/-main)))'
    clojure -M -e '(load-file \"scripts/kb_embed_provision.clj\") ((resolve (quote kb-embed-provision/-main)) \"--all\")'
    clojure -M -e '(load-file \"scripts/kb_embed_provision.clj\") ((resolve (quote kb-embed-provision/-main)) \"--verify-only\" \"--all\")'
    clojure -M -e '(load-file \"scripts/kb_embed_provision.clj\") ((resolve (quote kb-embed-provision/-main)) \"--print-policy\")'

  WHAT `--verify-only` ASSERTS (and what it does not):
    * every artifact's BYTE COUNT and sha256 against the recorded values;
    * that `embedding.edn`'s bytes match the recorded TEMPLATE **and that it
      READS** — an EDN round-trip plus the members the backend cannot default
      (`:dim`, `:max-tokens`). Byte-identity alone is not usability: on 2026-10-16
      a policy whose closing `}` sat at the end of a `;` comment line was
      UNREADABLE (the reader skips to end-of-line, so the form was unterminated)
      and this check still reported `byte-identical to the recorded policy` while
      every `build-state` threw `EOF while reading`. The template is checked the
      same way, because the template is what a fresh provision writes;
    * that the whole directory LOADS through `knowledgebase.transport.ort`, which
      is where the explicit token budget's presence, the graph's declared I/O and
      the policy's internal consistency are enforced (a mismatch refuses there).
    NOT asserted here, so an operator should not read a green run as more than it
    is: the declared `:dim` against the graph's actual output width (the backend
    catches that at the first inference, not at load), the `config.json` digest
    (deliberately unpinned), the tokenizer's agreement with the weights beyond
    its digest, and anything about whether this is the RIGHT model for a corpus
    (no quality check — see docs/embedding-provisioning.md).

  Flags:
    --model <name>   bge-small-en-v1.5 (default) | mxbai-embed-xsmall-v1
    --all            both models
    --root <path>    where model directories live (~/.cache/kb-embed-models)
    --dir <path>     an EXPLICIT model directory (single model only)
    --verify-only    hash + policy check, no network
    --print-policy   print the embedding.edn this script writes, and exit
    --force          re-download even when the digest already matches

  Exit code 0 on success, 2 on a usage error, 1 on a download/verify failure."
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [knowledgebase.transport.ort :as ort])
  (:import (java.io File)
           (java.net HttpURLConnection URL)))

;; --- the recorded artifacts --------------------------------------------------
;;
;; Every entry is the DIGEST-AND-SIZE RECORD of a fetch that actually ran
;; (2026-10-15): the URL carries the repo REVISION, and the bytes and sha256
;; are the ones observed on disk. `hf` is the Hub path, so the URL is
;; `<base>/resolve/<revision>/<hf>`. The bge int8 export is a SPLIT model, so
;; the graph and its external tensor data are both listed and BOTH must keep
;; their Hub names (the graph references the data file by that relative name).

(def ^:private models
  {"bge-small-en-v1.5"
   {:dir-name "bge-small-en-v1.5-int8"
    :base     "https://huggingface.co/onnx-community/bge-small-en-v1.5-ONNX"
    :revision "4a9a46c7b88fa408e650a571a1800243f26309bd"
    :files    [{"hf" "onnx/model_quantized.onnx"      "file" "model_quantized.onnx"
                "bytes" 413666   "sha256" "4d46eaef91aaa13133a32aafba250a05265c220d1e526797fb55359bfb5a953a"}
               {"hf" "onnx/model_quantized.onnx_data" "file" "model_quantized.onnx_data"
                "bytes" 33393408 "sha256" "bf3c4475ba4cac85907418ef34a48dbdfcf628ee91c85415ca6b0c3e70a94cbb"}
               {"hf" "vocab.txt" "file" "vocab.txt"
                "bytes" 231508   "sha256" "07eced375cec144d27c900241f3e339478dec958f92fddbc551f295c992038a3"}
               {"hf" "config.json" "file" "config.json"
                "bytes" 867      "sha256" nil}]
    :policy
    "{;; knowledgebase.transport.ort policy — the RECOMMENDED BUNDLED DEFAULT
 ;; (maintainer decision 2026-10-07, docs/research/embedding-backends.md §7.1a/§10).
 ;;
 ;; Graph I/O and pooling are read off the EXPORT, not assumed: the int8
 ;; export is onnx-community's conversion of BAAI's bge-small-en-v1.5, a SPLIT
 ;; model (model_quantized.onnx + model_quantized.onnx_data) whose declared
 ;; inputs are input_ids/attention_mask/token_type_ids and whose token-level
 ;; output is last_hidden_state.
 :name                 \"bge-small-en-v1.5\"
 :dim                  384
 :max-tokens           512                  ; total incl. [CLS]/[SEP]; the model's own ceiling
 :pooling              :cls                 ; CLS pooling (bge), verified against sentence_embedding
 :normalize            :l2
 :input-ids            \"input_ids\"
 :attention-mask       \"attention_mask\"
 :token-type-ids       \"token_type_ids\"     ; the export refuses to run without it
 :output               \"last_hidden_state\"  ; the token-level output this backend pools
 ;; no :prefixes — the SPI's embed has no query/document role, so a prefix
 ;; policy would be a lie (and §10.3 measures prefixes HURTING on this data)
 :weights-file         \"model_quantized.onnx\"
 :weights-sha256       \"4d46eaef91aaa13133a32aafba250a05265c220d1e526797fb55359bfb5a953a\"
 :vocab-sha256         \"07eced375cec144d27c900241f3e339478dec958f92fddbc551f295c992038a3\"
 :external-data-file   \"model_quantized.onnx_data\"
 :external-data-sha256 \"bf3c4475ba4cac85907418ef34a48dbdfcf628ee91c85415ca6b0c3e70a94cbb\"
 :no-confident-match-floor 0.70      ; the measured top-1 floor for the no-confident-match doubt\n                                     ; (docs/research/corpus-floor.md §5, pooled 0.8414 AUC):\n                                     ; 15.41% of ANSWERABLE queries flagged, 63.32% of out-of-corpus caught.\n                                     ; A PROFILE datum: a new pin must declare its own.\n}
"}

   "mxbai-embed-xsmall-v1"
   {:dir-name "mxbai-embed-xsmall-v1-int8"
    :base     "https://huggingface.co/mixedbread-ai/mxbai-embed-xsmall-v1"
    :revision "e6ac24e5d6efb8782b59de1647b3ececb4ece94e"
    :files    [{"hf" "onnx/model_quantized.onnx" "file" "model.onnx"
                "bytes" 24448010 "sha256" "952f996d8cf46c311ee8654a750fa942b71c8b94aabe69d043dbb2bcaff5528e"}
               {"hf" "vocab.txt" "file" "vocab.txt"
                "bytes" 231508   "sha256" "07eced375cec144d27c900241f3e339478dec958f92fddbc551f295c992038a3"}
               {"hf" "config.json" "file" "config.json"
                "bytes" 675      "sha256" nil}]
    :policy
    "{;; knowledgebase.transport.ort policy — the SUPPORTED ALTERNATIVE
 ;; (4096-token context; mean pooling). Graph I/O (input_ids/attention_mask,
 ;; output token_embeddings) and :pooling :mean are this backend's defaults,
 ;; but they are written out explicitly so the directory is self-describing.
 :name           \"mxbai-embed-xsmall-v1\"
 :dim            384
 :max-tokens     512                  ; total incl. [CLS]/[SEP]; policy, not the tokenizer's 128
 :pooling        :mean
 :normalize      :l2
 :input-ids      \"input_ids\"
 :attention-mask \"attention_mask\"
 :output         \"token_embeddings\"   ; the token-level output this backend pools
 :weights-file   \"model.onnx\"
 :weights-sha256 \"952f996d8cf46c311ee8654a750fa942b71c8b94aabe69d043dbb2bcaff5528e\"
 :vocab-sha256   \"07eced375cec144d27c900241f3e339478dec958f92fddbc551f295c992038a3\"
 :no-confident-match-floor 0.42      ; the measured top-1 floor for the no-confident-match doubt\n                                     ; (docs/research/corpus-floor.md §5.3, a DIFFERENT scale and floor than\n                                     ; bge-small: 0.42, pooled AUC 0.8414). A PROFILE datum: a new pin declares its own.\n}
"}})

(defn recorded-policy-text
  "The policy text this script writes for `name` — the TEMPLATE it byte-compares a
  provisioned directory against."
  [name]
  (:policy (get models name)))

(def ^:private policy-required-members
  "The members the BACKEND cannot default: `:dim` (it refuses `:dim-unknown`) and
  `:max-tokens` (it refuses `:token-budget-not-pinned`). Everything else has a
  default in `ort/resolve-policy`, so a policy omitting one of these is what this
  check must catch; the rest are checked by the LOAD step below."
  [:dim :max-tokens])

(defn policy-readable?
  "True when `text` is a single readable EDN form. The 2026-10-16 incident: a
  policy whose closing `}` sat at the end of a `;` comment line was UNTERMINATED
  (the reader skips to end-of-line), every boot then threw `EOF while reading`,
  and `--verify-only` still reported `byte-identical to the recorded policy` —
  because it compared bytes and never read the file."
  [text]
  (try (some? (edn/read-string (str text))) (catch Exception _ false)))

(defn policy-problem
  "nil when `text` is a usable policy, else the reason:
  {:reason :unreadable :error msg} — the EDN reader refuses it;
  {:reason :shape :parsed v :missing [k …]} — readable but not a map carrying the
  required members (the backend's own refusals name these too)."
  [text]
  (let [parsed (try {:ok (edn/read-string (str text))}
                    (catch Exception e {:error (.getMessage e)}))]
    (cond
      (:error parsed) {:reason :unreadable :error (:error parsed)}
      (not (map? (:ok parsed))) {:reason :shape :parsed (:ok parsed) :missing policy-required-members}
      :else (let [missing (vec (remove #(contains? (:ok parsed) %) policy-required-members))]
              (when (seq missing) {:reason :shape :parsed (:ok parsed) :missing missing})))))

(def ^:private default-root
  (or (System/getenv "KB_EMBED_MODEL_CACHE")
      (str (System/getProperty "user.home") "/.cache/kb-embed-models")))

;; --- fetch / verify ----------------------------------------------------------

(defn- url-for [{:keys [base revision]} hf]
  (str base "/resolve/" revision "/" hf))

(defn- observed [^File f]
  (when (.isFile f) {:bytes (.length f) :sha256 (ort/sha256-file f)}))

(defn- matches? [want ^File f]
  (when-let [got (observed f)]
    (and (= (:bytes want) (:bytes got))
         (or (nil? (:sha256 want)) (= (:sha256 want) (:sha256 got))))))

(defn- download!
  "Stream one URL to `dest` (redirects followed — the Hub redirects to its CDN)."
  [url ^File dest]
  (let [conn (doto ^HttpURLConnection (.openConnection (URL. url))
               (.setInstanceFollowRedirects true)
               (.setConnectTimeout 30000)
               (.setReadTimeout 300000)
               (.setRequestProperty "User-Agent" "kb-embed-provision/1"))]
    (with-open [in (.getInputStream conn) out (io/output-stream dest)]
      (io/copy in out))
    (observed dest)))

(defn- fmt-bytes [n] (format "%,d" (long n)))

(defn- provision-one!
  "Returns :ok or :failed."
  [{:keys [name dir verify-only? force?]}]
  (let [spec (get models name)]
    (println (str "\n=== " name "  ->  " dir))
    (.mkdirs (io/file dir))
    (let [results
          (for [entry (:files spec)
                :let [file   (get entry "file")
                      bytes  (get entry "bytes")
                      sha256 (get entry "sha256")
                      url    (url-for spec (get entry "hf"))
                      f      (io/file dir file)]]
            (cond
              (and (matches? {:bytes bytes :sha256 sha256} f) (not force?))
              (let [got (observed f)]
                (println (format "  OK       %-28s %14s B  %s"
                                 file (fmt-bytes bytes) (or sha256 "<unpinned>")))
                true)

              verify-only?
              (let [got (observed f)]
                (println (format "  MISMATCH %-28s %s" file
                                 (if got
                                   (format "bytes %s/%s sha %s/%s"
                                           (:bytes got) bytes (:sha256 got) sha256)
                                   "absent")))
                false)

              :else
              (do
                (println (str "  fetch    " url))
                (let [got (download! url f)
                      ok? (and (= bytes (:bytes got))
                               (or (nil? sha256) (= sha256 (:sha256 got))))]
                  (println (format "  %s %-28s %14s B  %s"
                                   (if ok? "OK      " "MISMATCH") file
                                   (fmt-bytes (:bytes got)) (:sha256 got)))
                  (when-not ok?
                    (println (format "  !! expected %s B / %s, got %s B / %s — removed %s, retry"
                                     bytes sha256 (:bytes got) (:sha256 got) (str f)))
                    (.delete f))
                  ok?))))]
      (let [files-ok? (every? true? results)
            pf       (io/file dir "embedding.edn")
            want     (:policy spec)
            have     (when (.isFile pf) (slurp pf))
            policy-ok? (= want have)
            ;; READ the template and the file, not just their bytes: byte-identity
            ;; is not usability (the 2026-10-16 incident)
            tmpl-problem (policy-problem want)
            file-problem (when have (policy-problem have))]
        (println
         (cond
           file-problem
           (str "  PROBLEM  embedding.edn " (if (= :unreadable (:reason file-problem))
                                              (str "is NOT READABLE (" (:error file-problem) ") — a `}` swallowed "
                                                   "by a `;` comment line leaves the form unterminated; "
                                                   "re-run the provisioner to rewrite it")
                                              (str "does not carry the members the backend needs: missing "
                                                   (pr-str (:missing file-problem)))))

           policy-ok?
           "  OK       embedding.edn (byte-identical to the recorded policy, and readable)"

           verify-only?
           "  MISMATCH embedding.edn differs from the recorded policy"

           :else
           (do (spit pf want)
               "  wrote    embedding.edn (byte-identical to the recorded policy)")))
        (when tmpl-problem
          (println (str "  PROBLEM  the RECORDED TEMPLATE for " name " is not a usable policy: "
                        (pr-str tmpl-problem) " — fix scripts/kb_embed_provision.clj")))
        (if-not (and files-ok? (not file-problem) (not tmpl-problem) (or policy-ok? (not verify-only?)))
          (do (println "  REFUSING: the directory is not provisioned correctly") :failed)
          (try
            (let [b (ort/onnx-backend {:model-dir dir})]
              (println (str "  capability " (pr-str (ort/capability b))))
              (println (str "  pinned-id  " (ort/pinned-id b)))
              :ok)
            (catch Exception e
              (println (str "  REFUSED by knowledgebase.transport.ort: " (ex-message e)))
              (println (str "  " (pr-str (ex-data e))))
              :failed)))))))

(defn- print-policy [names]
  (doseq [n names]
    (println (str "\n;; " n "   ->   " (:dir-name (get models n))))
    (print (:policy (get models n)))))

(defn- exit!
  "Flush *out* before exiting: a buffered println is lost otherwise, which
  silently truncated --print-policy's second model in the first run."
  [code]
  (flush)
  (System/exit code))

(defn- parse-flags [args]
  (loop [args (vec args)
         cfg  {:names [] :root default-root :verify-only? false
               :force? false :print? false :help false}]
    (if (empty? args)
      cfg
      (let [k (first args) more (vec (rest args))]
        (case k
          "--help"         (recur more (assoc cfg :help true))
          "--all"          (recur more (assoc cfg :names (vec (keys models))))
          "--verify-only"  (recur more (assoc cfg :verify-only? true))
          "--force"        (recur more (assoc cfg :force? true))
          "--print-policy" (recur more (assoc cfg :print? true))
          "--model"        (recur (vec (rest more)) (assoc cfg :names (conj (:names cfg) (first more))))
          "--root"         (recur (vec (rest more)) (assoc cfg :root (first more)))
          "--dir"          (recur (vec (rest more)) (assoc cfg :dir (first more)))
          (do (println (str "unknown argument: " k)) (exit! 2)))))))

(defn -main [& args]
  (let [{:keys [names root dir verify-only? force? print? help]} (parse-flags args)
        names (if (seq names) names ["bge-small-en-v1.5"])]
    (when help
      (println "usage: kb_embed_provision [--model NAME] [--all] [--root PATH] [--dir PATH]")
      (println "                         [--verify-only] [--print-policy] [--force]")
      (println "models:" (str/join ", " (keys models)))
      (exit! 0))
    (doseq [n names]
      (when-not (contains? models n)
        (println (str "unknown model: " n " (have: " (str/join ", " (keys models)) ")"))
        (exit! 2)))
    (when (and dir (not= 1 (count names)))
      (println "--dir applies to exactly one model; pass at most one --model")
      (exit! 2))
    (when print?
      (print-policy names)
      (exit! 0))
    (let [outcomes (mapv (fn [n]
                           (provision-one! {:name n
                                            :dir (str (or dir (io/file root (:dir-name (get models n)))))
                                            :verify-only? verify-only?
                                            :force? force?}))
                         names)]
      (println (str "\nKB_EMBED_ONNX_MODEL_DIR="
                    (or dir (io/file root (:dir-name (get models (first names)))))))
      (println "next: export it and boot the MCP server — see docs/embedding-provisioning.md")
      (when (some #(= :failed %) outcomes) (exit! 1))
      (flush))))
