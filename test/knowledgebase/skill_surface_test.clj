(ns knowledgebase.skill-surface-test
  "THE DRIFT GUARD: the agent-interface SKILLS are checked against the LIVE
  surface, not against prose.

  Documentation that names tools ROTS — a tool is renamed, removed or given a
  new argument, and the skill an agent is following keeps confidently telling it
  to call something that no longer exists. So the skill is a checked artifact:

    (i)  every `kb_*` name used anywhere under `.omp/skills/kb-mcp/` exists in
         the catalogue the server ACTUALLY serves;
    (ii) every catalogue tool has a row in `references/tools.md` — nothing new
         ships undocumented;
    (iii) every argument named in that table exists in the tool's input schema,
         and every value declared for an argument is one the schema allows.

  The catalogue is read at RUNTIME, from `tools/list` — the same `rpc-handle`
  dispatch a client reaches — so the guard follows the surface automatically:
  the span/transclude collapse (28 tools -> 27, `kb_span` folded into
  `kb_transclude`) needed no edit here.

  It reads FILES (the skill sources) and no network, and it does not shell out
  to git, so it runs identically from a working tree and from a `git archive`
  checkout. The skills are committed under `.omp/skills/` — the repo is their
  source of truth — so an archive carries them too."
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [knowledgebase.mcp :as mcp]
            [knowledgebase.transport.cosmoscli :as cosmoscli]))

;; --- the live catalogue ------------------------------------------------------

(def ^:private skill-relative
  ;; The MCP skill, and the CLI skill that documents NOT-YET-BUILT tooling.
  {:mcp (io/file ".omp" "skills" "kb-mcp")
   :cli (io/file ".omp" "skills" "cosmos")})

(defn- repo-root
  "The directory holding `.omp/skills/kb-mcp/SKILL.md`, found by walking up from
  the process's working directory. Robust to a test runner started in a
  subdirectory; nil when the tree genuinely does not carry the skill (which the
  first deftest reports as a failure, not a skip)."
  []
  (loop [d (.getCanonicalFile (io/file (System/getProperty "user.dir")))]
    (cond
      (nil? d) nil
      (.exists (io/file d ".omp" "skills" "kb-mcp" "SKILL.md")) d
      :else (recur (.getParentFile d)))))

(defn- live-tools
  "The catalogue the surface advertises, via the SAME dispatch a client's
  `tools/list` reaches. `state-ref` is not touched by this method."
  []
  (-> (mcp/rpc-handle (atom {}) {:jsonrpc "2.0" :id 1 :method "tools/list"})
      (get-in [:result :tools])))

(defn- tool-names-of [tools] (into #{} (map :name) tools))

;; --- parsing the skill -------------------------------------------------------

(defn- md-files
  "Every markdown file under a skill directory, references included — the
  catalogue lives in `references/tools.md`, and prose in SKILL.md names tools
  too, so both must be checked."
  [dir]
  (->> (file-seq dir)
       (filter #(.isFile %))
       (filter #(str/ends-with? (.getName %) ".md"))
       (sort-by #(.getPath %))))

(def ^:private tool-token
  ;; At least one character after `kb_`, so the bare wire prefix (`kb_`) and the
  ;; glob spelling (`kb_*`) are not mistaken for tool names; and nothing word-ish
  ;; immediately before it, so the signed-request envelope key (`_kb_request`),
  ;; which is an argument, is not mistaken for a tool.
  #"(?<![A-Za-z0-9_])kb_[a-z][a-z_]*")

(defn- named-tools
  "Every tool-shaped token in the skill's markdown. Script filenames
  (`kb_*.clj`) are blanked first: a script is not a tool."
  [dir]
  (into #{}
        (comp (map slurp)
              (map #(str/replace % #"\bkb_[a-z_]+\.clj" "SCRIPT"))
              (mapcat #(re-seq tool-token %)))
        (md-files dir)))

(def ^:private row-split #"\|")
(def ^:private cell-token #"`([^`]+)`")

(defn- parse-row
  "One markdown table row -> {:tool :kind :args}, or nil when it is a header,
  a separator, or prose. Grammar is documented in references/tools.md: cell 1 is
  the tool in backticks, cell 2 is the kind, cell 3 is `;`-separated argument
  items, each `` `arg` `` or `` `arg`: `v1`,`v2` ``."
  [line]
  (when (str/starts-with? (str/trim line) "|")
    (let [cells (mapv str/trim (str/split (str/trim line) row-split))]
      (when (>= (count cells) 4)
        (when-let [t (second (first (re-seq cell-token (nth cells 1))))]
          (let [args (->> (str/split (nth cells 3) #";")
                          (map str/trim)
                          (remove str/blank?)
                          (keep (fn [item]
                                  (let [toks (mapv second (re-seq cell-token item))]
                                    (when (seq toks)
                                      {:arg    (first toks)
                                       :values (when (str/includes? item ":")
                                                 (vec (rest toks)))}))))
                          vec)]
            {:tool t :kind (nth cells 2) :args args}))))))

(defn- catalogue-table
  "The declared rows of references/tools.md, keyed by tool."
  [dir]
  (->> (io/file dir "references" "tools.md")
       (slurp)
       (str/split-lines)
       (keep parse-row)
       (into {} (map (juxt :tool identity)))))

;; --- the guard ---------------------------------------------------------------

(defn- guard-inputs []
  (let [root (repo-root)]
    (when-not root
      (throw (ex-info "no .omp/skills/kb-mcp/SKILL.md found from the working directory"
                      {:cwd (System/getProperty "user.dir")})))
    (let [dir  (io/file root (:mcp skill-relative))
          live (live-tools)]
      {:root      root
       :dir       dir
       :live      live
       :live-names (tool-names-of live)
       :named     (named-tools dir)
       :table     (catalogue-table dir)})))

(deftest every-tool-named-in-the-skill-exists-in-the-catalogue
  (testing "(i) no rot: the skill names only tools the server serves"
    (let [{:keys [named live-names dir]} (guard-inputs)
          unknown (sort (remove live-names named))]
      (is (seq named) "the skill must name at least one tool (a parse failure is a failure)")
      (is (empty? unknown)
          (str "the skill names tools the catalogue does not serve: " (pr-str unknown)
               " — fix " (.getPath dir) " or the catalogue, not this test")))))

(deftest every-catalogue-tool-is-covered-by-the-skill
  (testing "(ii) nothing new ships undocumented"
    (let [{:keys [live-names table]} (guard-inputs)
          declared (set (keys table))
          missing  (sort (remove declared live-names))
          extra    (sort (remove live-names declared))]
      (is (empty? missing)
          (str "the catalogue serves tools the skill does not document: " (pr-str missing)))
      (is (empty? extra)
          (str "the skill documents tools the catalogue does not serve: " (pr-str extra)))
      (is (<= 20 (count declared))
          "the table must actually be bigger than a stub"))))

(deftest skill-arguments-and-values-match-the-catalogue
  (testing "(iii) declared arguments exist, and declared values are allowed"
    (let [{:keys [live table]} (guard-inputs)
          by-name (into {} (map (juxt :name identity)) live)]
      (doseq [[tool {:keys [kind args]}] (sort-by key table)]
        (let [declared (by-name tool)
              props    (get-in declared [:inputSchema :properties] {})]
          (is (contains? #{"read" "write" "none"} kind)
              (str tool " has an unknown kind: " (pr-str kind)))
          (doseq [{:keys [arg values]} args]
            (is (contains? props arg)
                (str tool " declares argument " (pr-str arg)
                     " which is not in its schema; it has "
                     (pr-str (vec (sort (keys props))))))
            (when (and (seq values) (contains? props arg))
              (let [enum (get-in props [arg :enum])]
                (is (seq enum)
                    (str tool "'s " arg " declares values " (pr-str values)
                         " but the schema declares no :enum — state only what the "
                         "schema allows"))
                (is (every? (set enum) values)
                    (str tool "'s " arg " declares values the schema forbids: "
                         (pr-str (remove (set enum) values))
                         " (allowed: " (pr-str enum) ")"))))))))))

;; --- the CLI skill -----------------------------------------------------------

(def ^:private cli-artifact
  "The namespace the plan creates for the CLI. Its existence is the fact that
  flips the CLI skill from PENDING to real."
  "src/clojure/knowledgebase/transport/cosmoscli.clj")

(def ^:private pending-marker
  "**PENDING — the `cosmos` CLI is NOT BUILT.**")

(deftest cli-skill-pending-notice-tracks-the-tool
  (testing "a skill documenting commands nobody can run must say so — and stop saying so once they exist"
    (let [{:keys [root]} (guard-inputs)
          cli   (io/file root (:cli skill-relative))
          text  (slurp (io/file cli "SKILL.md"))
          built (.exists (io/file root cli-artifact))]
      (is (.exists cli) "the CLI skill must exist alongside the MCP skill")
      (if built
        (is (not (str/includes? text pending-marker))
            "the CLI exists now: drop the PENDING notice and document the real verbs")
        (is (str/includes? text pending-marker)
            "the CLI is not built: the skill MUST lead with the PENDING notice")))))

;; --- the CLI skill, checked against the CLI ITSELF ----------------------------
;;
;; The MCP skill is checked against the runtime catalogue; the CLI skill is
;; checked against the CLI's OWN registries, `require`d in-process — never by
;; shelling out to `--help` and parsing a rendered string:
;;
;;   * the VERB SET is `@#'cosmoscli/verbs` — the map `run` dispatches on, so a
;;     renamed verb cannot hide;
;;   * the FLAGS PER VERB come from `usage-text()`, because that is the only
;;     place the code associates a flag with a verb (the three flag maps are
;;     global vocabularies, not per-verb), and the flag VOCABULARY comes from
;;     `bool-flags`/`value-flags` — so a new flag cannot ship undocumented;
;;   * the EXIT CODES come from the two mappers, asked directly, which pins the
;;     1-vs-4 boundary the skill's row states.
;;
;; Private vars are read with `#'`, the standard way to reach a registry from a
;; test: it needs NO change to the landed CLI surface, and a public accessor
;; would edit an implementation for no behavioural gain.

(def ^:private cli-verbs (delay (set (keys @#'cosmoscli/verbs))))

(def ^:private cli-flag-vocabulary
  (delay (into #{} (concat (keys @#'cosmoscli/bool-flags)
                          (keys @#'cosmoscli/value-flags)))))

(defn- cli-skill-text []
  (slurp (io/file (repo-root) ".omp" "skills" "cosmos" "SKILL.md")))

(defn- usage-verbs
  "The `verbs:` block of `usage-text()` as {verb #{flags}} — a verb line starts
  with EXACTLY two spaces (a continuation line is indented further and folds into
  the verb above it)."
  []
  (let [lines (->> (str/split-lines (cosmoscli/usage-text))
                   (drop-while #(not= "verbs:" (str/trim %)))
                   rest
                   (take-while #(not (str/blank? %))))]
    (loop [ls lines cur nil acc {}]
      (if (empty? ls)
        acc
        (let [line (first ls)]
          (if-let [[_ v] (re-matches #"  (\S+).*" line)]
            (recur (rest ls) v
                   (assoc acc v (set (re-seq #"--[a-z][a-z-]*" line))))
            (recur (rest ls) cur
                   (if cur (update acc cur into (re-seq #"--[a-z][a-z-]*" line)) acc))))))))

(defn- skill-verb-rows
  "The verb table of the cosmos skill as {verb #{flags}}: a row's first cell reads
  `cosmos <verb> …`, and its flags are every `--flag` anywhere in the row."
  []
  (->> (str/split-lines (cli-skill-text))
       (keep (fn [line]
               (when (str/starts-with? (str/trim line) "|")
                 (let [cells (mapv str/trim (str/split (str/trim line) #"\|"))]
                   (when-let [[_ v] (re-find #"^`cosmos ([a-z][a-z-]*)" (nth cells 1 ""))]
                     [v (set (re-seq #"--[a-z][a-z-]*" (str/join " " cells)))])))))
       (into {})))

(defn- skill-global-flags
  "The flags named in the skill's `Global flags:` paragraph, up to the next heading."
  []
  (let [text (cli-skill-text)]
    (when-let [i (str/index-of text "Global flags:")]
      (let [end (or (str/index-of text "\n## " (+ i 10)) (count text))]
        (set (re-seq #"--[a-z][a-z-]*" (subs text i end)))))))

(defn- skill-exit-codes []
  (->> (str/split-lines (cli-skill-text))
       (keep (fn [line]
               (let [c (mapv str/trim (str/split (str/trim line) #"\|"))]
                 (when (re-matches #"\d" (nth c 1 ""))
                   (Long/parseLong (nth c 1))))))
       set))

(defn- skill-gate-causes
  "The `:cause` keywords the skill's exit-3 row enumerates."
  []
  (let [text (cli-skill-text)]
    (when-let [i (str/index-of text "\n|3|")]
      (when-let [end (str/index-of text "\n" (inc i))]
        (set (map #(keyword (subs % 1)) (re-seq #":[a-z-]+" (subs text i end))))))))

(deftest cli-skill-verbs-match-the-cli-registry
  (testing "no verb rot, and nothing new ships undocumented"
    (let [code @cli-verbs
          sk   (set (keys (skill-verb-rows)))]
      (is (seq code) "the CLI's verb registry must be readable")
      (is (empty? (remove code sk))
          (str "the skill names verbs the CLI does not have: "
               (pr-str (sort (remove code sk)))))
      (is (empty? (remove sk code))
          (str "the CLI has verbs the skill does not document: "
               (pr-str (sort (remove sk code))))))))

(deftest cli-skill-flags-match-the-code-per-verb
  (testing "each verb's flags: the code's are documented, and the skill invents none"
    (let [usage (usage-verbs)
          rows  (skill-verb-rows)
          glob  (skill-global-flags)]
      (is (seq usage) "the usage block must be parseable")
      (doseq [[v flags] (sort-by key usage)]
        (let [documented (into glob (get rows v))]
          (is (empty? (remove documented flags))
              (str "verb " v " takes " (pr-str (sort (remove documented flags)))
                   " which the skill does not document for it"))))
      (doseq [[v flags] (sort-by key rows)]
        (let [code-here (into glob (get usage v))]
          (is (empty? (remove code-here flags))
              (str "the skill gives verb " v " the flag(s) "
                   (pr-str (sort (remove code-here flags)))
                   " which the CLI does not accept there")))))))

(deftest cli-skill-flag-vocabulary-is-complete
  (testing "every flag the CLI accepts is mentioned, and the skill invents none"
    (let [glob       (skill-global-flags)
          documented (into glob (mapcat val (skill-verb-rows)))
          code       @cli-flag-vocabulary]
      (is (seq code) "the CLI's flag tables must be readable")
      (is (empty? (remove code glob))
          (str "the skill lists global flags the CLI does not accept: "
               (pr-str (sort (remove code glob)))))
      (is (empty? (remove documented code))
          (str "the CLI accepts flags the skill never mentions: "
               (pr-str (sort (remove documented code))))))))

(deftest cli-skill-exit-codes-match-the-mappers
  (testing "the documented codes, the gate causes, and the 1-vs-4 boundary"
    (let [documented (skill-exit-codes)
          gate-causes @#'cosmoscli/gate-causes
          payload   @#'cosmoscli/exit-for-payload
          exception @#'cosmoscli/exit-for-exception]
      (is (= #{0 1 2 3 4} documented)
          "the skill must document exactly the codes the CLI can return")
      (is (= gate-causes (skill-gate-causes))
          "the exit-3 row must name exactly the code's gate causes")
      (is (= 3 (payload {:not-granted {:op "kb_stats"}})))
      (is (= 1 (payload {:status :error :cause {:bad-topos "not-a-topos"}}))
          "a CALLER's bad topos is an operation failure, not a store refusal")
      (is (= 2 (exception (ex-info "bad flag" {:cause :bad-flag}))))
      (is (= 4 (exception (ex-info "corrupt" {:topos "abc"}))))
      (is (= 4 (exception (ex-info "unverifiable" {:unverifiable :store}))))
      (is (= 4 (exception (ex-info "derived" {:derived :x}))))
      (is (= 4 (exception (ex-info "boot" {:cause :store-boot}))))
      (is (= 1 (exception (ex-info "anything else" {:cause :whatever}))))
      (is (every? documented (map #(payload {%1 {}}) gate-causes))
          "every gate cause must map to a code the skill documents"))))
