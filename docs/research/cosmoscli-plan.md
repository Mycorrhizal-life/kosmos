# `cosmos` CLI — Implementation Plan

> **Status: ALL THREE PHASES HAVE SHIPPED — the plan is now a RECORD, not a to-do.** Phase A landed at
> `499ec1d` (`knowledgebase.authority` 389 lines, `knowledgebase.store.session` 502; `mcp.clj`
> 2,844 → 2,356) and Phase B at `1a204d7` (`transport/cosmoscli.clj`, `store/operator_key.clj`,
> `bin/cosmos`, the `:cosmoscli` alias, twelve verbs at the landing — fifteen since
> `resolve`, `init` and `registry` landed 2026-10-18; `resolve` is a read unless
> `--materialize`). The nine amendments below were all applied
> before execution — the headline being the author rule joining the extraction, which shipped in
> `authority.clj`'s `author-slot`/`claimed-name`/`attribute-author`. **Phase C (the docs
> amendments) landed 2026-10-17**: `docs/cosmoscli.md` (verbs, exit codes, profile, the
> `--edn`/`--json` schema, the term-collision note) and `docs/GLOSSARY.md`'s Cosmos-row
> disambiguation + **Pantokrator** entry; the `AGENTS.md` convention rewrite is **DECLINED, not
> pending** — the ruling and its reason are already IN that file, and the design's §11 Q1 argues
> the rewrite is moot because every CLI **tool call** reaches the gate through `mcp/handle-line`
> and the CLI carries **no content-write verbs at all**, so the old sentence stays literally true
> of everything the surface can content-mutate. Its one mutating verb, `persist`, is a ROUTE
> exception only: it is gate-exempt by design (`authority.clj`'s `gate-exempt-tools`) and calls
> the same durability barrier `kb_persist` calls (`knowledgebase.store.session/barrier!`;
> `transport/cosmoscli.clj`'s `v-persist`, `mcp.clj`'s `call-persist-tool`). **Corrected
> 2026-10-18:** this line first said the CLI "reaches the gate through `mcp/handle-line`" full
> stop, which is true of its tool calls and FALSE of `persist`; the decision is unchanged. The
> `usertest/SUGGESTIONS.md` I14 settled wording is migrated to `docs/cosmoscli.md`'s "The
> convention this surface keeps", because that file is untracked and gitignored. Read
> the plan for *why* the shape is what it is; read `cosmos --help` and the skill for what it *is*.

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development
> (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use
> checkbox (`- [ ]`) syntax for tracking.

**Goal:** give the owner of a cosmos a shell surface — `cosmos` — that reads through
`knowledgebase.facade` and writes only through the *shared* enforcement core, with
machine-readable I/O, so that "the pantokrator can do everything that doesn't break the system"
is true by construction rather than by convention.

**Architecture:** three ordered phases. **(A) extract** the surface-neutral enforcement core out
of `mcp.clj` into a pure `knowledgebase.authority` plus an adapter `knowledgebase.store.session`
— behaviour-identical, with a shape-preserving wrapper — so a second surface shares the gate and
the durability discipline instead of copying them. **(B) build** `knowledgebase.transport.cosmoscli`
(the surface, the profile and key file, the verbs) on top of that core. **(C) amend the docs**
that the design's rulings change. Phase A is a **gate**: the CLI's write verbs must not exist
before it.

**Tech Stack:** Clojure (Clojure CLI only — no Gradle/Maven, `AGENTS.md:350`), JDK 17+
(`AGENTS.md:430-431`), cognitect test-runner (`deps.edn:30-34`), cheshire (already a dependency,
`deps.edn:4`), the existing `knowledgebase.facade` / `knowledgebase.demiourgia` / `store` SPI /
`knowledgebase.identity`.

**Spec:** `docs/research/cli-design.md` (APPROVED). The plan argues from the spec — read §0, §3,
§4, §5, §7 and §11/§11a of it before starting. Every decision the plan implements is marked
DECIDED there; nothing in this plan re-opens one.

## Change log — what the adversarial review changed, and why (2026-10-16)

The plan was reviewed adversarially before execution; this is what moved.

| # | Amendment | Why it mattered |
|---|---|---|
| 1 | **The author rule joined the extraction** (`author-slot`, `claimed-name`, `attribute-author` → `knowledgebase.authority`; the `:principals` state-ref read stays in the wrapper) | `a702b3a` landed *after* the design was drafted. As originally written the CLI would share the gate but **bypass the last identity rule the repo added** — the exact class of second-implementation hole the extraction exists to prevent. The review's headline finding. |
| 2 | **The "no behaviour change" acceptance is now runnable**: the failing-test **SET** at a named revision (the suite is red and moving — 777 tests/4,038 assertions/17 failures measured here vs 764/3,941/20 at `7ff4d86`), plus a **golden before/after capture** of one read and one write response | A pass/fail *count* proves nothing on a moving, red tree, and "shape-preserving" was an implementer's assertion. Now a reader can re-run the check. |
| 3 | **`:key-id` added to the `effective-actor` contract** | `attribute-author` compares a claimed `:key` against it; without it the `:key` half of the author rule silently disappears under the extraction. |
| 4 | **`:known-tool?`/`:tool-names` added to `authority-gate`'s opts** | the gate asks the catalogue FIRST so an unknown tool keeps its honest `unknown tool` answer instead of being reported as an ungranted verb. The pure core cannot know the catalogue unless it is handed it. |
| 5 | **A2's move list gained `refresh-artifact!`, `durable-cosmos`, `replay-row`, `materialize-subjects`**, and a new **Step 3a** decides `kb_resolve {materialize: true}` (v1 = report-only; `--materialize` goes through `apply-write!` when the write arc lands) | each omission was a real durability hole: a stale serving artifact, a write that commits the wrong cosmos, and the ledger/replay pair whose absence resurrects a granted write with no authority chain — the bug `ledger-row`'s own comment records. |
| 6 | **Three wrong citations fixed and every line anchor re-derived** (`transport/http.clj:175-188` → `:291-300` in the change log's own words; the `kb_ask.clj` refs → `mcp/normalize-hits`/`call-ask-tool`, since that script is 172 lines; the 935 ms figure → `cli-design.md:83-84`); the design doc's `mcp.clj` ranges were converted to **symbol names** | `mcp.clj` grew 2,606 → 2,844 lines between drafting and review, so numeric ranges were roting daily. Symbol names are the durable citation; the few line anchors left are labelled `as of mcp.clj @ 2,844`. |
| 7 | **A new interlock section** (below) naming the files other workstreams hold and requiring a re-read of the four moving surfaces before A1 | the actor map, the gate, the write branches and the retrieval reply shapes are all being edited *right now*; B3's leg rule cannot be written against a reply shape that is mid-change. |
| 8 | **`:op` disambiguated** in `apply-write!` (it is the DEMIOURGIA op, not the MCP tool name), and the `mcp.clj`-is-purely-framing-vs-`http.clj`-calls-`mcp/` contradiction resolved: the four entry points **stay** as `mcp/` wrappers, `http.clj` is not edited | an ambiguity that would surface as a signature committing to a string the write path never sees, and a contradiction that would have had an implementer edit a third surface for no reason. |
| 9 | **Minor:** the diagrams already read "27 tools" (three are modified in the tree), so the re-pin note is half-obsolete — corrected in the design; the key-file refusal now also checks the containing **directory**'s writability | a `0600` key in a world-writable directory can be swapped by another user; reading a readable directory still needs the file's own permission, so `0755` stays fine. |

## Global Constraints

Copied verbatim from the spec and the repo's own agreements. Every task's requirements
implicitly include this section.

- **Build:** Clojure CLI only, no Gradle/Maven (`AGENTS.md:350`); the CLI is at
  `~/tools/clojure/bin`, NOT on default PATH (`AGENTS.md:1462-1464`) — prefix
  `export PATH=$PATH:~/tools/clojure/bin`.
- **Tests:** `clojure -M:test` (the `:test` alias, `deps.edn:30-34`).
- **I/O confinement:** only namespaces under `store/`, `facade`, `transport/` may touch files or
  sockets (`test/knowledgebase/architecture_test.clj:20-24`, enforced `:30-44`). The new
  namespace is `knowledgebase.transport.cosmoscli`; the key-file reader is an adapter too.
- **Boot boundary:** every namespace registering a `topos-of` recipe must be required by
  `knowledgebase.demiourgia` (`architecture_test.clj:92-127`). Never boot a cosmos without it —
  measured: `store/verify-cosmos!` then FAILS on a `:url` piece (design §4.3).
- **Names:** namespace `knowledgebase.transport.cosmoscli`; deps alias `:cosmoscli`; the
  executable is `cosmos` (`bin/cosmos`). Never write the binary as `kb`; `kb_` stays the wire
  prefix of the tool names and is **the string the client signs as `op`**
  (`mcp/envelope->request`, which sets `:op tool-name`) — renaming one is a
  signature-contract change.
- **Catalogue:** written against the **collapsed** catalogue — **27 tools**, `kb_span` folded
  into `kb_transclude` (design §11a). Do not mention `kb_span` in any new code, help text or
  example. If the collapse has not landed when you start, say so rather than adapting to 28.
- **Never** `--amend`, `--rebase` or `reset --hard` while another workstream may have committed
  (`AGENTS.md` §Process rulings) — always a NEW commit, with explicit paths staged.
- **Attribution:** a write's `:demiourgos` is **never a generic default and never a caller's
  choice in a configured deployment** — the server **derives it from the verified principal**
  (landed `a702b3a`; `authority/attribute-author`), refuses a contradicting claim as
  `:demiourgos-mismatch`, and leaves the dev path (no principals) exactly as it was
  (`AGENTS.md` §"Attribution is PER AGENT"; the design's §7.6 states the rule and the reason —
  the author is digested into the topos, so a claim would let a caller pick an address). **The
  drivers' own rule is that they EXIT 2 on a missing `--author`; that is a DRIVER rule, not the
  CLI's: a CLI write verb must NOT require or default an author in a configured deployment — it
  sends none and lets the gate derive it (§7.6).**
- **No behaviour change in Phase A.** The extraction's acceptance test is the *existing* test
  suite passing unchanged — the task must not edit a single existing test file.
- **Marked uncertainty stays marked:** anything the spec lists as `[INFERENCE]` (the exit-code
  table's exact values, the extraction's line counts) is a starting proposal that the task's own
  test pins, not a fact inherited from the doc.

## File structure

| File | Phase | Responsibility |
|---|---|---|
| `src/clojure/knowledgebase/authority.clj` | A1 | **NEW, PURE.** The surface-neutral enforcement core: the envelope (strip → canonical request), the nonce window, `mutating-call?`, the actor derivation, the authority/minting **decisions**. Takes grants/actor/seen/window as values; performs no I/O. |
| `src/clojure/knowledgebase/mcp.clj` | A1, A2 | Keeps framing, the catalogue, the read projections, `served-grants` (the artifact read) and `-main`; delegates the decisions to `authority`; wraps plain results back into MCP shapes. |
| `src/clojure/knowledgebase/store/session.clj` | A2 | **NEW, ADAPTER.** The durability discipline: `apply-write!` (if-match → CAS/WAL/snapshot → authority filing), the barrier, the flusher/workers, the ledger row. |
| `src/clojure/knowledgebase/store/operator_key.clj` | B2 | **NEW, ADAPTER.** Reads the operator's private key file: PKCS#8/PEM → `java.security.PrivateKey`, and refuses a group/world-readable file. |
| `src/clojure/knowledgebase/transport/cosmoscli.clj` | B1-B4 | **NEW, ADAPTER.** The surface: arg parsing, the profile, the verbs, the human report, `--edn`/`--json`, exit codes, `serve` (exec). |
| `bin/cosmos` | B1 | **NEW.** The launcher (PATH fix-up + `cd` + `exec clojure -M:cosmoscli "$@"`), modelled on `scripts/clojure-mcp-start.sh`. |
| `deps.edn` | B1 | The `:cosmoscli` alias. |
| `test/knowledgebase/authority_test.clj` | A1 | The pure core's own tests (no state-ref, no I/O). |
| `test/knowledgebase/session_test.clj` | A2 | `apply-write!`'s durability/branch behaviour, over an in-memory or temp-dir store. |
| `test/knowledgebase/operator_key_test.clj` | B2 | Key-file parsing + the permissions refusal. |
| `test/knowledgebase/cosmoscli_test.clj` | B1-B4 | The CLI: exit codes, `--edn` shape, leg reporting, verb wiring. |
| `docs/research/cosmoscli-plan.md` | — | This file. |
| `docs/GLOSSARY.md`, `AGENTS.md`, `usertest/SUGGESTIONS.md`, `docs/research/cli-design.md` | C | The amendments the rulings require (Task C1). |

**Boundary discipline for Phase A:** a function belongs in `knowledgebase.authority` if and only
if it is **pure** — no `state-ref`, no file, no socket. `served-grants` reads the enfilade
artifact in metadata mode, so it stays in the surface (design §4.2's refinement). Anything that
calls `store/` stays in `store.session`.

---

# PHASE A — the shared enforcement core (a gate, not a nicety)

Nothing in Phase B's write path may start before A1 and A2 are committed.

## Task A1: extract `knowledgebase.authority` (pure), shape-preserving

**Files:**
- Create: `src/clojure/knowledgebase/authority.clj`
- Modify: `src/clojure/knowledgebase/mcp.clj` (the gate block; `call-tool`)
- Test: `test/knowledgebase/authority_test.clj`

**Interfaces:**
- Consumes: `knowledgebase.identity` (`canonical-request`, `verify-request`,
  `default-window-seconds`), `knowledgebase.grant` (`check`, `check-admission`, `minting-refusal`,
  `authority-chain`, `grant?`).
- Produces (exact names later tasks and the wrapper rely on):
  - `envelope-key` → `"_kb_request"`
  - `(strip-envelope arguments)` → the arguments without the envelope key (both spellings)
  - `(envelope->request tool-name arguments envelope)` → the canonical request map
  - `(transport-mismatch signed local)` → cause map or nil
  - `(fresh-seen seen now window)` → the pruned `#{[principal nonce]}`
  - `(record-nonce seen nonce-pair now window)` → the NEW seen map (pure; no `swap!`)
  - `(mutating-call? write-tool->op tool-name arguments)` → boolean
  - `(effective-actor opts)` where `opts` is
    `{:principals :requester :seen :window :now :transport :tool-name :arguments}` →
    `{:actor {:requester … :on-behalf-of … :kind … :autonomy … :key-id …} :nonce [p n] :now … :window …}`
    or `{:refusal cause}` (a **plain cause**, not an MCP response).
    **`:key-id` is part of the contract** — the verified key's fingerprint rides the actor
    (`mcp.clj`'s `effective-actor` supplies it today, as of 2,844 lines) and **`attribute-author`
    compares against it**; dropping it silently re-opens the `:key` half of the author rule.
  - `(authority-gate opts)` where `opts` is
    `{:grants :tool-name :arguments :actor :write-tool->op :known-tool?}` →
    `{:authority chain}` | `{:refusal cause}` | `{}`.
    **`:known-tool?` (or `:tool-names`) is part of the contract**: the gate asks the catalogue
    FIRST so an unknown tool keeps its honest `unknown tool` answer instead of being reported as
    an ungranted verb. Without the catalogue as an input the pure core cannot make that
    distinction, and `mcp.clj`'s `authority-gate` does it today.
  - `(minting-refusal tool-name arguments actor)` → cause map or nil
  - **`(author-slot tool-name)`** → the path into the arguments where a tool carries the author
    (`kb_admit`/`kb_fork` → `[:piece :demiourgos]`, `kb_compose`/`kb_adopt_latest` →
    `[:demiourgos]`, nil for a tool that takes none)
  - **`(claimed-name dm)`** → the name a caller claimed, from the accepted
    `normalize-demiourgos` shapes
  - **`(attribute-author {:principals :actor :tool-name :arguments})`** →
    `{:arguments a'}` or `{:refusal cause}`. **The rule (landed `a702b3a`):** with no principals
    configured the claim stands (the dev path); with a verified principal, **no author supplied
    ⇒ derived from the signer** (`(:requester actor)`), a supplied author **must name** the
    signer, and a supplied `:key` must equal `(:key-id actor)` — a mismatch refuses
    `{:demiourgos-mismatch {:reason :demiourgos-mismatch :op … :claimed … :verified …}}`.
    The wrapper keeps only the `(get-in @state-ref [:koine :principals])` read.
  - `(unauthenticated-cause tool-name)` → `{:unauthenticated {:op tool-name}}`
  - `(unverified-cause tool-name cause)` → `{:unverified-request {:op tool-name :cause cause}}`

- [ ] **Step 1: capture the baseline that actually proves something (two captures, one recorded set)**

The suite is **RED and moving**, so a count proves nothing. The review round measured
**777 tests / 4,038 assertions / 17 failures** here, against **764 / 3,941 / 20 failures** at
`7ff4d86` earlier the same day — several surfaces are mid-edit in `src/`. Do all three of these,
**before touching code**, and keep the artifacts under `/tmp/a1-baseline/`:

```bash
export PATH=$PATH:~/tools/clojure/bin
mkdir -p /tmp/a1-baseline
# (1) the FAILING-TEST SET, pinned to a revision you name
git rev-parse HEAD > /tmp/a1-baseline/revision.txt
clojure -M:test > /tmp/a1-baseline/before.txt 2>&1; echo "exit=$?" >> /tmp/a1-baseline/before.txt
grep -iE "^(FAIL|ERROR) in" /tmp/a1-baseline/before.txt | sort -u > /tmp/a1-baseline/before-failures.txt
wc -l /tmp/a1-baseline/before-failures.txt
```

```bash
# (2) the GOLDEN capture: one READ and one WRITE, response strings byte-for-byte.
#     This is the direct check that the framed shape is preserved, and it is what makes
#     "behaviour-identical" falsifiable by a reader rather than asserted by an implementer.
KB_COSMOS=/tmp/a1-baseline/cosmos.edn clojure -M -e '
;; boot the shipped path: (mcp/build-state {:cosmos-path …}) — never a hand-rolled restore
;; READ: kb_stats, and a kb_search whose reply shape the review says is moving
(let [ref (atom (knowledgebase.mcp/build-state {:cosmos-path "/tmp/a1-baseline/cosmos.edn"}))]
  (spit "/tmp/a1-baseline/read.txt"
        (pr-str [(knowledgebase.mcp/handle-line ref (cheshire.core/generate-string
                    {:jsonrpc "2.0" :id 1 :method "tools/call"
                     :params {:name "kb_stats" :arguments {}}}))
                 (knowledgebase.mcp/handle-line ref (cheshire.core/generate-string
                    {:jsonrpc "2.0" :id 2 :method "tools/call"
                     :params {:name "kb_search" :arguments {:query "the" :mode "lexical"}}}))])))'
# WRITE: kb_admit through a SIGNED envelope (the identity path the extraction moves)
#   — use the same helper the test file defines, on a temp cosmos; capture the response text.
```

Expected: `before-failures.txt` exists and is non-empty or empty — **either way it is the
baseline**, and `read.txt`/`write.txt` hold the exact response strings.

- [ ] **Step 2: write the failing test for the pure core**

```clojure
(ns knowledgebase.authority-test
  "The surface-neutral enforcement core, tested as a PURE module: no state-ref, no I/O."
  (:require [clojure.test :refer [deftest is testing]]
            [knowledgebase.authority :as auth]
            [knowledgebase.grant :as grant]
            [knowledgebase.identity :as id])
  (:import (java.security KeyPairGenerator)
           (java.util Base64)))

(defn- b64url [^bytes b] (.encodeToString (Base64/getUrlEncoder) b))
(defn- kp [] (.generateKeyPair (KeyPairGenerator/getInstance "Ed25519")))
(defn- spec [k] (str "ed25519:" (b64url (.getEncoded (.getPublic k)))))

(deftest mutating-call-is-the-verb-axis
  (let [w {"kb_admit" :hyle.admit}]
    (is (auth/mutating-call? w "kb_admit" {}))
    (is (not (auth/mutating-call? w "kb_hyle_get" {})))
    ;; the one read-shaped WRITE: resolve with materialize
    (is (auth/mutating-call? w "kb_resolve" {"materialize" true}))))

(deftest an-unsigned-write-refuses-and-a-signed-one-derives-the-actor
  (let [k (kp)
        principals (id/parse-principals {"ada" {:kind :operator :key (spec k)}})
        args {"piece" {"kind" "block"}}]
    (testing "absent envelope on a mutating call"
      (let [r (auth/effective-actor {:principals principals :requester :anonymous
                                     :seen #{} :window 120 :now 1000 :transport :stdio
                                     :tool-name "kb_admit" :arguments args})]
        (is (= {:unauthenticated {:op "kb_admit"}} (:refusal r)))))
    (testing "present envelope derives :kind from the verified record"
      (let [req {:principal "ada" :on-behalf-of "-" :op "kb_admit" :args (auth/strip-envelope args)
                 :target "-" :nonce (apply str (repeat 16 "A")) :timestamp 1000 :transport :stdio}
            signed (id/sign-request req (.getPrivate k))
            r (auth/effective-actor {:principals principals :requester :anonymous :seen #{}
                                     :window 120 :now 1000 :transport :stdio
                                     :tool-name "kb_admit"
                                     :arguments (assoc args "_kb_request"
                                                       (assoc signed :ts 1000))})]
        (is (= :operator (get-in r [:actor :kind])))
        (is (= ["ada" (apply str (repeat 16 "A"))] (:nonce r)))))))

(deftest an-agent-may-not-mint-authority
  (let [r (auth/minting-refusal "kb_admit" {} {:requester "ada/scribe" :kind :agent
                                               :on-behalf-of "ada" :autonomy :interactive})]
    (is (= :not-an-operator (first (keys r))))
    (is (= :operator (get-in r [:not-an-operator :required :kind])))))

(deftest the-author-is-derived-or-a-contradiction-is-refused
  (let [k (kp) principals (id/parse-principals {"ada" {:kind :operator :key (spec k)}})
        actor {:requester "ada" :kind :operator :key-id (id/key-id-of "ed25519" (spec k))}]
    (testing "no author supplied -> DERIVED from the signer"
      (let [r (auth/attribute-author {:principals principals :actor actor :tool-name "kb_admit"
                                      :arguments {"piece" {"kind" "block"}}})]
        (is (= "ada" (get-in r [:arguments "piece" "demiourgos"])))))
    (testing "an author that CONTRADICTS the signer is refused, naming both"
      (let [r (auth/attribute-author {:principals principals :actor actor :tool-name "kb_admit"
                                      :arguments {"piece" {"kind" "block"
                                                           "demiourgos" {"name" "someone-else"}}}})]
        (is (= :demiourgos-mismatch (first (keys (:refusal r)))))
        (is (= "someone-else" (get-in r [:refusal :demiourgos-mismatch :claimed])))
        (is (= "ada" (get-in r [:refusal :demiourgos-mismatch :verified])))))
    (testing "a :key that is not the verified key-id is refused too"
      (let [r (auth/attribute-author {:principals principals :actor actor :tool-name "kb_admit"
                                      :arguments {"piece" {"kind" "block"
                                                           "demiourgos" {"name" "ada" :key "deadbeef"}}}})]
        (is (= :demiourgos-mismatch (first (keys (:refusal r)))))))
    (testing "the DEV path (no principals) leaves the claim exactly as it was"
      (let [r (auth/attribute-author {:principals {} :actor {:requester :anonymous}
                                      :tool-name "kb_admit"
                                      :arguments {"piece" {"kind" "block"
                                                           "demiourgos" {"name" "anyone"}}}})]
        (is (= "anyone" (get-in r [:arguments "piece" "demiourgos"])))))
    (testing "a tool with no author slot is untouched"
      (is (= {"x" 1} (:arguments (auth/attribute-author {:principals principals :actor actor
                                                         :tool-name "kb_page"
                                                         :arguments {"x" 1}})))))))
```

- [ ] **Step 3: run it and see it fail**

Run: `clojure -M:test -n knowledgebase.authority-test`

Expected: FAIL — `No such namespace: knowledgebase.authority`.

- [ ] **Step 4: create `knowledgebase.authority` by MOVING the code**

Move these from `mcp.clj` **verbatim**, changing only the two things marked below. Line anchors
are **as of `mcp.clj` @ 2,844 lines** — re-read them first (see the interlock at the end of this
plan):

`envelope-key`, `strip-envelope`, `fresh-seen`, `record-nonce!`, `transport-mismatch`,
`envelope->request`, `mutating-call?`, `effective-actor` (all in the P1 block, `:2046-2176`),
`authority-gate` (`:2230`), `grant-admission-refusal` (`:2256`), and **`author-slot` (`:2278`),
`claimed-name` (`:2291`), `attribute-author` (`:2300-2353`)** — the author rule, which is the
whole reason the review sent this back: a second surface that skipped it would reopen the
identity hole `a702b3a` closed.

The two changes:

```clojure
;; 1. record-nonce! becomes PURE — it returned nothing and swapped the ref; now it RETURNS
;;    the new map, so both surfaces can apply it their own way.
(defn record-nonce
  "The seen-map with `nonce-pair` recorded at `now`, pruned to the window. Pure: the caller
  installs the result (the MCP surface into its state-ref; the CLI into its own session)."
  [seen [principal nonce] now window]
  (-> (into {} (filter (fn [[_ ts]] (<= (- now ts) window)) seen))
      (assoc [principal nonce] now)))
```

```clojure
;; 2. the gate's return values become PLAIN causes; `tool-response` wrapping happens in mcp.clj.
;;    Before: {:refusal (tool-response {:status :error :cause {:unauthenticated {:op …}}})}
;;    After:  {:refusal {:unauthenticated {:op tool-name}}}
;;    Same for :unverified-request, authority-gate's refusal, and attribute-author's
;;    :demiourgos-mismatch.
```

Three signature changes that are NOT cosmetic — each is a value the pure core must receive
because it cannot read it:

```clojure
;; (a) effective-actor carries :key-id (attribute-author compares against it)
:actor {:requester … :on-behalf-of … :kind … :autonomy … :key-id (get-in res [:result :principal :key-id])}

;; (b) authority-gate takes the catalogue, so "unknown tool" is not "ungranted verb"
(defn authority-gate [{:keys [grants tool-name arguments actor write-tool->op known-tool?]}]
  (let [grants (if (and (known-tool? tool-name) …) … )]))

;; (c) attribute-author takes the principals as a VALUE, not a state-ref
(defn attribute-author [{:keys [principals actor tool-name arguments]}] …)
```

**It must NOT do:** change any decision, ordering, message or keyword. `:unauthenticated`,
`:unverified-request`, `:not-granted`, `:not-an-operator` and `:demiourgos-mismatch` keep their
exact shapes — `mcp_test.clj` names all five.

- [ ] **Step 5: add the shape-preserving wrapper in `mcp.clj`**

Keep the private helpers' names and call sites; only their bodies change:

```clojure
(defn- tool-response [cause-or-result] …)          ; unchanged

;; the gate block in mcp.clj becomes thin: read what the pure core cannot,
;; call the core, and wrap.
(defn- effective-actor
  "Adapter half of P1: reads principals/seen/window/transport off the state-ref, calls
  `auth/effective-actor`, and wraps a refusal BACK into the MCP response shape so every
  existing test and every client sees byte-identical output."
  [state-ref tool-name arguments]
  (let [kstate (:koine @state-ref)
        now    (long (/ (System/currentTimeMillis) 1000))
        window (or (:window kstate) id/default-window-seconds)
        r (auth/effective-actor {:principals (:principals kstate)
                                 :requester  (or (:requester kstate) koine/default-requester)
                                 :seen       (fresh-seen (:seen kstate) now window)
                                 :window     window
                                 :now        now
                                 :transport  (or (:transport @state-ref) :stdio)
                                 :tool-name  tool-name
                                 :arguments  arguments})]
    (if-some [cause (:refusal r)]
      {:refusal (tool-response {:status :error :cause cause})}
      r)))

;; P2 + the author rule: same shape — read the two values the core cannot, call, wrap.
(defn- authority-gate [state-ref tool-name arguments actor]
  (let [r (auth/authority-gate {:grants      (served-grants state-ref)   ; the artifact read STAYS here
                                :tool-name   tool-name
                                :arguments   arguments
                                :actor       actor
                                :write-tool->op write-tool->op
                                :known-tool? (contains? tool-names tool-name)})]
    (if-some [cause (:refusal r)] {:refusal (tool-response {:status :error :cause cause})} r)))

(defn- attribute-author [state-ref tool-name arguments actor]
  (let [r (auth/attribute-author {:principals (get-in @state-ref [:koine :principals])
                                  :actor actor :tool-name tool-name :arguments arguments})]
    (if-some [cause (:refusal r)] {:refusal (tool-response {:status :error :cause cause})} r)))
```

`served-grants` **stays in `mcp.clj`** — it reads the enfilade artifact (`md/window-cosmos`) in
metadata mode and is therefore I/O (design §4.2a).

- [ ] **Step 6: run the new test, then the whole suite, then DIFF THE CAPTURES**

Run: `clojure -M:test -n knowledgebase.authority-test` → Expected: PASS.

```bash
# the failing-test SET must be identical to the baseline: not a count, a set
clojure -M:test > /tmp/a1-baseline/after.txt 2>&1; echo "exit=$?" >> /tmp/a1-baseline/after.txt
grep -iE "^(FAIL|ERROR) in" /tmp/a1-baseline/after.txt | sort -u > /tmp/a1-baseline/after-failures.txt
diff /tmp/a1-baseline/before-failures.txt /tmp/a1-baseline/after-failures.txt && echo "SAME FAILING SET"
```

Expected: `SAME FAILING SET` and no new lines. **A new failure means the extraction changed
behaviour — fix the extraction, not the test.**

```bash
# the framed shape must be byte-identical: re-run the SAME read+write capture from Step 1
# into /tmp/a1-baseline/read-after.txt and /tmp/a1-baseline/write-after.txt, then
diff /tmp/a1-baseline/read.txt  /tmp/a1-baseline/read-after.txt  && echo "READ SHAPE IDENTICAL"
diff /tmp/a1-baseline/write.txt /tmp/a1-baseline/write-after.txt && echo "WRITE SHAPE IDENTICAL"
```

Expected: both diffs empty. This is the check that makes "shape-preserving wrapper" a fact a
reader can re-run rather than a claim in a pull request.

- [ ] **Step 7: prove no existing test file changed**

Run: `git status --short test/` and `git diff --stat`

Expected: `test/knowledgebase/authority_test.clj` untracked (new); **no other test file
modified**. If any existing test needed an edit, the extraction changed observable behaviour —
fix the extraction, not the test.

- [ ] **Step 8: commit**

```bash
git add src/clojure/knowledgebase/authority.clj \
        src/clojure/knowledgebase/mcp.clj \
        test/knowledgebase/authority_test.clj
git commit -m "authority: the surface-neutral gate is a pure core, and mcp keeps only the wrapping"
```

## Task A2: extract `knowledgebase.store.session` (adapter), shape-preserving

**Files:**
- Create: `src/clojure/knowledgebase/store/session.clj`
- Modify: `src/clojure/knowledgebase/mcp.clj` (durability `:377-388`, `:1244-1302`, `:1442-1707`)
- Test: `test/knowledgebase/session_test.clj`

**Interfaces:**
- Consumes: `knowledgebase.demiourgia` (`handle`), `knowledgebase.grant`
  (`record-authority`), `knowledgebase.store` (`save!`), `store.journal`, `store.cas`,
  `knowledgebase.store.edn` (`sidecar-path`). (`knowledgebase.authority` is NOT a dependency
  here: the authority chain arrives as a value in `apply-write!`'s arguments.)
- Produces:
  - `(apply-write! state-ref {:op <demiourgia op> :arguments :authority})` → **plain**.
    **`:op` is the DEMIOURGIA op** (`:hyle.admit`, `:links.link`, …) — the same vocabulary
    `demiourgia/handle` takes (`demiourgia.clj:819-854`), NOT the MCP tool name. The tool name
    is what the signed envelope carries; the surface maps one to the other through
    `tool->op`/`write-tool->op` **before** calling this. Conflating them is how a signature
    ends up committing to a string the write path never sees.
    `{:status :ok :result … :version n :persisted bool :authority chain? :queued bool?}` or
    `{:status :error :cause {:conflict …}|{:persist-failed …}|…}` — no MCP framing.
    `:persisted` keeps the product's existing meaning: `true` flushed here, `false` queued for
    the barrier or the drain.
  - `(barrier! state-ref)` → flushes the cosmos AND the sidecar as one act, returning
    `{:status :ok :flushed …}` (this is `call-persist-tool`'s behaviour without its response).
  - `(start-workers! state-ref)` / `(flush-pending! state-ref)` — the flusher and embedder
    hooks `transport/http.clj:291-300` already calls (`build-state`, `maybe-start-flusher!`,
    `maybe-start-embedder!`, `flush-pending!` — **these four stay `mcp/`-namespaced entry
    points**, which is how the http adapter keeps working; see amendment 8 in the change log).
  - `(write-subjects op result)` / `(ledger-row op arguments authority)` — moved from
    `mcp/write-subjects` (`:1373`) and `mcp/ledger-row` (`:1391`), because they describe the
    WRITE pipeline (the authority-filing addresses and the WAL row), not the gate.

- [ ] **Step 1: write the failing test**

```clojure
(ns knowledgebase.session-test
  (:require [clojure.test :refer [deftest is]]
            [knowledgebase.cosmos :as c]
            [knowledgebase.store.session :as session]))

(def ^:private a-piece
  {:kind "block" :payload "x" :demiourgos {:name "ada"}})

(deftest a-write-applies-version-and-reports-persistence
  (let [ref (atom {:cosmos (c/empty-cosmos) :version 0 :persist-mode "manual"})
        r (session/apply-write! ref {:op :tool "kb_admit"
                                     :arguments {:piece a-piece}})]
    (is (= :ok (:status r)))
    (is (= 1 (:version r)))
    (is (false? (:persisted r)))                       ; manual mode: queued for the barrier
    (is (= 1 (count (:hyle (:cosmos @ref)))))))

(deftest a-stale-if-match-refuses-with-the-conflict-cause
  (let [ref (atom {:cosmos (c/empty-cosmos) :version 7 :persist-mode "manual"})
        r (session/apply-write! ref {:op :tool "kb_admit"
                                     :arguments {:if-match 3 :piece a-piece}})]
    (is (= {:conflict {:expected 3 :actual 7}} (:cause r)))
    (is (= 7 (:version @ref)))))                       ; a refused write never lands
```

- [ ] **Step 2: run it and see it fail** — `clojure -M:test -n knowledgebase.session-test` →
  FAIL, `No such namespace`.

- [ ] **Step 3: move the code.** Line anchors **as of `mcp.clj` @ 2,844** — re-read them first:
`persist-sidecar!` (`:375`), `refresh-artifact!` (`:1325`), `persist-cosmos!` (`:1349`),
`flush-pending!` (`:1359`), `start-flusher!` (`:1377`), `maybe-start-flusher!` (`:1396`),
`maybe-start-embedder!` (`:1459`), `write-subjects` (`:1481`), `ledger-row` (`:1498`),
`materialize-subjects` (`:1510`), `replay-row` (`:1518`), `durable-cosmos` (`:1532`),
`call-write-tool` (`:1549`), `call-persist-tool` (`:1761`). Convert
`call-write-tool`/`call-persist-tool` from returning `{:content [{:type "text" :text (pr-str …)}]
:isError …}` to returning the plain map described above, and move the `tool-response` wrapping
to the `mcp.clj` call sites (`call-tool`'s `cond`).

**The four movers the first draft of this plan omitted, and why each is load-bearing:**
`refresh-artifact!` (`:1325`) is what keeps the SERVING artifact in step with a durable write —
leave it behind and metadata mode's authority read goes stale, which is the shape of the E7 bug
the repo already fixed once; `durable-cosmos` (`:1532`) decides *which* cosmos a write commits;
`replay-row` (`:1518`) and `materialize-subjects` (`:1510`) are the ledger/replay pair whose
omission resurrects a granted write with no authority chain (the bug `ledger-row`'s own comment
records). A "durability discipline" that drops any of them is not the discipline.

- [ ] **Step 3a: decide the one write-shaped read, and write the decision down**

`kb_resolve` with `"materialize": true` MERGES the resolved window into the served cosmos: it is
classified as a WRITE by `mutating-call?` and it runs through `materialize-window!` and
`materialize-subjects`. **Decision for this plan: v1's `cosmos resolve` is REPORT-ONLY, and the
`--materialize` flag arrives with the write arc** (ruling 8 keeps v1 to glue). State it in the
verb's help text, and when the write arc lands, `--materialize` MUST go through `apply-write!`
like every other write — not through `materialize-window!` directly, or it skips the CAS/WAL
branch, the authority filing and the journal. `[INFERENCE]` the write arc's exact shape; the
classification is not an inference (`mutating-call?` says write).

**It must NOT do:** reorder the `cond` branches, drop the `:authority` filing-before-persist
ordering (`grant/record-authority` is called inside `call-write-tool`, before anything is
persisted), change `ledger-row`'s shape (the `:authority` key is load-bearing for replay — see
its own comment: *"would bring the record back WITHOUT its authority"*), or split the
cosmos+sidecar barrier into two acts.

- [ ] **Step 4: wrap in `mcp.clj`** so `call-tool`'s output is byte-identical, then re-run
  Task A1 Step 6's three checks: the failing-test **SET** identical, and both golden captures
  (`read`/`write`) diffing clean.

- [ ] **Step 5: verify the CAS/WAL pins still hold** — `clojure -M:test -n knowledgebase.wal-integration-test`
  and `-n knowledgebase.cas-test`. Expected: same failing set as the baseline (these tests
  exercise the moved branches, so a NEW failure here is a real regression, not flakiness).

- [ ] **Step 6: commit**

```bash
git add src/clojure/knowledgebase/store/session.clj \
        src/clojure/knowledgebase/mcp.clj \
        test/knowledgebase/session_test.clj
git commit -m "store.session: the durability discipline is one adapter, and mcp keeps only its framing"
```

**Phase A done when:** both new namespaces exist; the failing-test **SET** is identical to the
baseline and both golden captures diff clean; `transport/http.clj` still runs **unchanged** (it
calls `mcp/build-state`, `mcp/maybe-start-flusher!`, `mcp/maybe-start-embedder!`,
`mcp/flush-pending!` at `:291-300`) — so **those four stay as `mcp/`-namespaced wrappers that
delegate to `store.session`**, which is the resolution of the "purely-framing file" phrase: after
Phase A `mcp.clj` contains framing, the catalogue, `served-grants`, the four delegating entry
points and `-main`, and **no durability logic of its own**. Editing `http.clj` to call
`store.session` directly is explicitly **not** part of this plan (it would touch a third
surface for no behaviour change; do it in a later arc if the indirection ever costs something).

---

# PHASE B — the `cosmos` surface

## Task B1: the skeleton — alias, launcher, I/O contract, and the read-only verbs

**Files:**
- Create: `src/clojure/knowledgebase/transport/cosmoscli.clj`, `bin/cosmos`
- Modify: `deps.edn` (add the `:cosmoscli` alias next to `:mcp`)
- Test: `test/knowledgebase/cosmoscli_test.clj`

**Interfaces:**
- Consumes: `knowledgebase.mcp` (the boot: `build-state`, `store-for-path` semantics),
  `knowledgebase.store` (`verify-cosmos!`), `store.cas` (`read-generation`/`file-generation`),
  `store.koine`, `store.principals`, `knowledgebase.facade` (reads).
- Produces: `(cosmoscli/-main & args)`; `(cosmoscli/run args opts)` → `{:exit n :out s :err s}`
  (testable without spawning a JVM); the exit-code table (§8) as a function
  `(exit-code-for result)`.

- [ ] **Step 1: write the failing test for the contract**

```clojure
(deftest the-io-contract
  (testing "--edn puts ONE document on stdout and nothing else"
    (let [{:keys [exit out]} (cosmoscli/run ["stats" "--edn"] {:cosmos-path …})]
      (is (zero? exit))
      (is (map? (edn/read-string out)))))
  (testing "exit codes: 0 ok, 1 failed, 2 usage, 3 gate refusal, 4 integrity refusal"
    (is (= 2 (:exit (cosmoscli/run ["nonsense-verb"] {}))))
    (is (= 4 (:exit (cosmoscli/run ["verify"] {:cosmos-path "/nonexistent.edn"}))))
    (is (= 1 (:exit (cosmoscli/run ["get" "not-a-topos"] {:cosmos-path …})))))
  (testing "a human report goes to stdout, diagnostics to stderr"
    (let [{:keys [out err]} (cosmoscli/run ["generation"] {:cosmos-path …})]
      (is (re-find #"[0-9]" out)) (is (not (re-find #"warning|WARN" out))))))
```

- [ ] **Step 2: run it → FAIL** (`No such namespace`).

- [ ] **Step 3: write the surface's spine** — `-main` dispatches on the first argument, `run`
  is the testable core, and every verb returns a plain map that `exit-code-for` and the two
  printers (`print-human`, `print-edn`) consume. **Boot once per invocation** through
  `mcp/build-state` (never a hand-rolled restore — design §4.3), with `verify-cosmos!` on
  unless `--no-verify`, and a `--no-verify` that PRINTS what it skipped.

- [ ] **Step 4: the read-only verbs** — `verify`, `generation`, `config show`, `stats`,
  `page`, `get`, `cite`, `render`, each fronting the facade op or store function named in
  design §7.1. No identity needed: these are reads.

- [ ] **Step 5: the launcher + alias**

```edn
:cosmoscli {:main-opts ["-m" "knowledgebase.transport.cosmoscli"]}
```

```bash
#!/usr/bin/env bash
set -euo pipefail
export PATH="$HOME/tools/clojure/bin:$PATH"
cd "$(dirname "${BASH_SOURCE[0]}")/.."
exec clojure -M:cosmoscli "$@"
```

`chmod +x bin/cosmos`.

- [ ] **Step 6: run everything**

Run: `clojure -M:test -n knowledgebase.cosmoscli-test` → PASS.
Run: `./bin/cosmos verify --cosmos target/kb-dogfood/cosmos.edn --edn` → a document, exit 0.
Run: `clojure -M:test 2>&1 | tail -5` → PASS (the architecture test now also covers the new
namespaces — a file/socket use outside `transport/` fails it).

- [ ] **Step 7: confirm the architecture test is satisfied, not bypassed**

Run: `clojure -M:test -n knowledgebase.architecture-test` → PASS. Expected: the new namespace
matches the `transport/` prefix; if you added a helper under another path, it must not use
`clojure.java.io`/`(slurp `/`(spit `/`java.net.`.

- [ ] **Step 7a: close the design's OPEN MEASUREMENT with a real number**

The design's §10 flags the composite per-command cost as unmeasured (the figure it had was taken
while five workstreams shared the box: `user` time 37-53 s on a 12 s wall). Measure it now, on an
otherwise idle machine, and record it in `docs/research/cli-design.md` §10 replacing the open
measurement with the observation (and its date/revision):

```bash
time ./bin/cosmos stats --cosmos target/bench/regrow/cosmos.edn --edn > /dev/null
time ./bin/cosmos verify --cosmos target/bench/regrow/cosmos.edn --no-verify --edn > /dev/null
```

Expected: two wall times. The first is the honest "boot + verify + one read" cost; the second
isolates boot+read without `verify-cosmos!`. If the first is materially worse than the script it
replaces (935 ms whole run on the 4,369-hyle corpus, `docs/research/cli-design.md:83-84`, quoted there
from `docs/DOGFOOD.md`), say so in the doc
and let the maintainer decide about `--no-verify` for bulk use — do not quietly change the default.

- [ ] **Step 8: commit**

```bash
git add src/clojure/knowledgebase/transport/cosmoscli.clj bin/cosmos deps.edn \
        test/knowledgebase/cosmoscli_test.clj
git commit -m "cosmoscli: the surface boots the shipped path, and its I/O contract is pinned"
```

## Task B2: the operator's identity — profile, key file, one signing helper

**Files:**
- Create: `src/clojure/knowledgebase/store/operator_key.clj`
- Modify: `knowledgebase/store/session.clj`? **No** — the signing helper belongs with the
  *client-side* core: add `(sign-envelope …)` to `knowledgebase.authority` (it mints the
  envelope the surface verifies with; one implementation, both users).
- Modify: `src/clojure/knowledgebase/transport/cosmoscli.clj` (profile loading, `--as`)
- Test: `test/knowledgebase/operator_key_test.clj`

**Interfaces:**
- Produces:
  - `(authority/sign-envelope {:principal :on-behalf-of :tool-name :arguments :target
    :transport :now :nonce} private-key)` → the `_kb_request` envelope map **keyed `:ts`**,
    built from the same canonical request `verify-request` will rebuild.
  - `(operator-key/read-key path opts)` → `java.security.PrivateKey`, THROWING
    `{:key-file-readable-by-others {:path :mode}}` unless `:allow-loose?`.
  - `(operator-key/load-profile env)` → `{:principal :on-behalf-of :key-file :transport}` from
    `$KB_CLI_PROFILE` via `store.config/read-config`.

- [ ] **Step 1: write the failing tests**

```clojure
(deftest the-envelope-it-mints-verifies
  (let [k (kp) principals (id/parse-principals {"ada" {:kind :operator :key (spec k)}})
        args {"piece" {"kind" "block"}}
        env (auth/sign-envelope {:principal "ada" :on-behalf-of "-" :tool-name "kb_admit"
                                 :arguments args :target "-" :transport :stdio
                                 :now 1000 :nonce "AAAAAAAAAAAAAAAA"} (.getPrivate k))
        ;; the server rebuilds the request from the ENVELOPE and verifies it
        req (auth/envelope->request "kb_admit" args env)
        res (id/verify-request req {:principals principals :now 1000 :seen #{} :window 120})]
    (is (= :ok (:status res)))
    (is (= :operator (get-in res [:result :principal :kind])))
    ;; the trap this helper exists to own: the envelope carries :ts, the signed line :timestamp
    (is (contains? env :ts))
    (is (string? (:signature env)))))

(deftest a-loose-key-file-is-refused
  (let [k (kp)
        f (doto (java.io.File/createTempFile "ada" ".ed25519") (.deleteOnExit))]
    (spit f (.getEncoded (.getPrivate k)))                       ; PKCS#8, no PEM header
    (.setReadable f true false) (.setReadable f true true)        ; group/other readable
    (is (= :key-file-readable-by-others
           (try (op-key/read-key (.getPath f) {}) nil
                (catch clojure.lang.ExceptionInfo e (:cause (ex-data e))))))
    (is (some? (op-key/read-key (.getPath f) {:allow-loose? true})))))
```

- [ ] **Step 2: run → FAIL.**

- [ ] **Step 3: write `sign-envelope`** in `knowledgebase.authority`, so the `:ts`-vs-`:timestamp`
  mapping, the nonce and the clock live in ONE place (design §0 row 5). Reuse
  `identity/sign-request`, which already picks its algorithm from the key (`identity.clj:400-409`).

- [ ] **Step 4: write `operator_key/read-key`** — PKCS#8 (`KeyFactory/getInstance "Ed25519"`
  `.generatePrivate (PKCS8EncodedKeySpec. bytes)`, PEM header optional), and the POSIX-mode
  check via `java.nio.file.Files/getPosixFilePermissions`, REFUSING `GROUP_READ`/`OTHERS_READ`
  unless `:allow-loose?`, naming the observed mode. **Check the CONTAINING DIRECTORY too, but for
  the other reason:** a `0600` file inside a **group/world-WRITABLE** directory is not safe — a
  different user can replace the file and the CLI would then sign with an attacker's key — so a
  writable-by-others parent refuses with its own cause (`:key-directory-writable-by-others`)
  naming the directory and its mode. A `0755` parent is fine: reading a `0600` file through a
  readable directory still requires the file's own permission. The reader lives in an adapter
  because reading a file is I/O (`architecture_test.clj:20-24`).

- [ ] **Step 5: wire the profile into the CLI** — `--as <principal>` overrides the profile's
  `:principal`; a missing/invalid profile is exit 2 (usage) when a verb needs identity, exit 0
  when it does not. **`--as` is an ASSERTION, never an author**: under Fork B the gate derives
  `:demiourgos` from the verified principal (`attribute-author`, landed `a702b3a`), so the CLI
  must not send a `:demiourgos` that contradicts the profile — and when a write verb lands
  (later arc), sending none is the correct default. Print the acting principal's `:kind` in the
  human report (so an operator can see they are an agent, and therefore cannot mint).

- [ ] **Step 6: run** — `clojure -M:test -n knowledgebase.operator-key-test` and the suite; then
  a live smoke: `KB_CLI_PROFILE=… ./bin/cosmos ask "…"` against the dogfood cosmos with a
  scratch `KB_PRINCIPALS_EDN`, expecting a signed call to succeed.

- [ ] **Step 7: commit**

```bash
git add src/clojure/knowledgebase/authority.clj src/clojure/knowledgebase/store/operator_key.clj \
        src/clojure/knowledgebase/transport/cosmoscli.clj test/knowledgebase/operator_key_test.clj
git commit -m "cosmoscli: the owner's identity — one envelope minter, one key reader, a refused loose file"
```

## Task B3: `cosmos ask` / `cosmos search` — the leg rule, and the zero-hit diagnostic

**Files:**
- Modify: `src/clojure/knowledgebase/transport/cosmoscli.clj`
- Test: `test/knowledgebase/cosmoscli_test.clj` (extend)

**Interfaces:**
- Consumes: `kb_stats`'s `:models` (via `facade/handle {:op :cosmos.stats}` on the boot state,
  or `mcp/build-state`'s `[:noema :embedding]` advertisement), `facade/handle {:op :hyle.search}`.
- Produces: `(pick-leg state opts)` → `:semantic` | `:lexical`; the report always carries the leg.

- [ ] **Step 1: write the failing test**

```clojure
(deftest semantic-is-chosen-when-a-bundled-model-resolves
  (is (= :semantic (cosmoscli/pick-leg {:models {"bge-small-en-v1.5@abc" {:labels [:bundled :onnxruntime]}}}
                                       {})))
  (is (= :lexical (cosmoscli/pick-leg {:models {}} {})))
  (is (= :lexical (cosmoscli/pick-leg {:models {"nomic-embed-text@unpinned" {:runtime :ollama}}}
                                      {})))            ; an Ollama-only deployment has no in-process model
  (testing "an explicit --mode always wins and is reported as the leg that ran"
    (is (= :lexical (cosmoscli/pick-leg {:models {"bge@x" {:labels [:bundled]}}} {:mode "lexical"})))))

(deftest an-empty-lexical-result-reports-the-per-term-diagnostic-and-the-leg
  (let [{:keys [out]} (cosmoscli/run ["ask" "a sentence length question here" "--cosmos" path])]
    (is (re-find #"(?i)leg\s+lexical" out))
    (is (re-find #"(?i)per-term" out))
    (is (re-find #"(?i)semantic" out))))                  ; the suggestion
```

- [ ] **Step 2: run → FAIL.**

- [ ] **Step 3: implement `pick-leg`** — bundled-label detection only, NO env var and NO network
  probe (design §7.1a); `--mode` overrides; `--policy` (`and`|`or`|`bm25`) passes through as
  `lexical_policy` and changes no default.

- [ ] **Step 4: implement `ask`** — search, then the attribution crawl `mcp/normalize-hits`
  (`mcp.clj`, as of 2,844) already does in-process, i.e. the same work `kb_ask` performs
  (`kb_page` headers-only + `kb_cite`), and always print the leg plus, on zero hits, the
  per-term diagnostic. Reuse the reply SHAPE `mcp/normalize-hits` + `mcp/call-ask-tool`
  produce (they exist so one reply shape serves every mode) so `--edn`
  consumers keep one schema.

- [ ] **Step 5: run the tests + a live dogfood run**

Run: `./bin/cosmos ask "grant superseded revoked fork authority" --cosmos target/kb-dogfood/cosmos.edn`
Expected: hits with citations and a `leg` line. Then the same with `--mode lexical` and a
4-word sentence query → the per-term diagnostic appears (design §13 finding F5).

- [ ] **Step 6: commit**

```bash
git add src/clojure/knowledgebase/transport/cosmoscli.clj test/knowledgebase/cosmoscli_test.clj
git commit -m "cosmos ask: semantic when a bundled model resolves, and the leg that answered is always named"
```

## Task B4: `cosmos serve` (execs) and `cosmos persist`

**Files:**
- Modify: `src/clojure/knowledgebase/transport/cosmoscli.clj`
- Test: `test/knowledgebase/cosmoscli_test.clj` (extend)

- [ ] **Step 1: write the failing test** — assert the *decision*, not a spawned process:
  `(cosmoscli/serve-plan {:port 8080})` → `{:exec ["clojure" "-M" "-e" …] :env {"KB_HTTP_PORT" "8080"}}`,
  and that `serve` is wired to `exec` rather than `spawn` (a pure function is testable; the exec
  itself is not).

- [ ] **Step 2: run → FAIL.**
- [ ] **Step 3: implement `serve`** as `(exec …)` replacing the process (design §11 Q4), passing
  `KB_COSMOS`/`KB_HTTP_PORT`/`KB_HTTP_HOST`/`KB_AUTH_TOKEN` through unchanged.
- [ ] **Step 4: implement `persist`** on `store.session/barrier!` — the cosmos AND the sidecar as
  one act, printing what was flushed (and `:persisted false` semantics per `KB_PERSIST_MODE`).
- [ ] **Step 5: run** — the tests, plus `./bin/cosmos persist --cosmos <scratch> --edn` twice
  (idempotent, exit 0).
- [ ] **Step 6: commit**

```bash
git add src/clojure/knowledgebase/transport/cosmoscli.clj test/knowledgebase/cosmoscli_test.clj
git commit -m "cosmos serve execs, and persist is the one barrier over cosmos and sidecar"
```

---

# PHASE C — the docs the rulings change

## Task C1: one docs commit for the four amendments

**Files:**
- Modify: `docs/GLOSSARY.md` (the Cosmos row's disambiguation; the **Pantokrator** entry beside
  `### Prosopon`), `AGENTS.md` (the convention rewrite), `usertest/SUGGESTIONS.md` (I14),
  `docs/research/cli-design.md` (the "Term collision" note's home), and a new short
  `docs/cosmoscli.md` (the CLI's own reference: verbs, exit codes, profile, `--edn` schema)

- [ ] **Step 1: `docs/GLOSSARY.md`** — append to the Cosmos row: *"not the `cosmos` command
  (`knowledgebase.transport.cosmoscli`), the owner surface; in this document *cosmos*
  unqualified always means the value."* Add beside `### Prosopon`: **Pantokrator (παντοκράτωρ)** —
  *all-ruler*; the owner-operator of a cosmos, the human role behind the `cosmos` command; **NOT a
  new `Prosopon` kind** (the model has exactly `:operator`/`:agent`).
- [ ] **Step 2: `AGENTS.md`** — "Every cosmos mutation travels over MCP" becomes "**Every cosmos
  mutation goes through the validated write surface and the durability discipline** — for drivers
  that is the MCP surface, for the owner's `cosmos` surface it is the shared core
  (`knowledgebase.authority` + `knowledgebase.store.session`)". Name the ruling and the commit.
- [ ] **Step 3: `usertest/SUGGESTIONS.md:816-818`** — annotate I14: the owner CLI is a deliberate
  exception to "adds no new backend contract", with the reason (the owner is not a remote caller,
  so the served-caller gate is not the right scope for their surface) and the pointer to the design.
- [ ] **Step 4: `docs/cosmoscli.md`** — verbs, exit codes, the profile format, the `--edn` schema,
  and the term-collision note.
- [ ] **Step 5: verify** — `grep -rn "cosmoscli" docs/ AGENTS.md` shows every claim matches the
  shipped verbs; `clojure -M:test` still green (docs-only, but the suite is cheap).
- [ ] **Step 6: commit**

```bash
git add docs/GLOSSARY.md AGENTS.md usertest/SUGGESTIONS.md docs/cosmoscli.md \
        docs/research/cli-design.md
git commit -m "docs: the cosmos CLI's rulings land — the convention, the name, the entry, I14"
```

---

# Sequencing, dependencies and what this plan does NOT do

**Interlock — read this before A1.** Several workstreams hold files this plan edits, and the tree
was dirty at the moment this plan was amended:

| File | State at amendment time | Why it matters here |
|---|---|---|
| `src/clojure/knowledgebase/mcp.clj` | **modified in the working tree** | every line anchor in A1/A2 is against the 2,844-line blob; re-read the four moving surfaces listed below before moving anything |
| `src/clojure/knowledgebase/grant.clj` | **modified in the working tree** | `minting-refusal`/`authority-chain` are inputs to the extraction, and their shapes are `knowledgebase.authority`'s contract |
| `src/clojure/knowledgebase/facade.clj` | **modified in the working tree** | B1/B3 front its ops; the op line numbers move |
| `src/clojure/knowledgebase/cosmos.clj`, `demiourgia.clj`, `test/knowledgebase/mcp_test.clj`, `docs/DOGFOOD.md`, `scripts/kb_cosmos_graph.clj`, `docs/diagrams/` | **modified in the working tree** | the boot boundary, the write ops, the gate tests and the loop's docs; the diagrams already say "27 tools" |

**The four moving surfaces to re-read immediately before A1** (a stale read here is how the
review found stale citations):

1. **the actor map** (`effective-actor`) — what it carries (`:requester`, `:on-behalf-of`,
   `:kind`, `:autonomy`, `:key-id`) is the pure core's contract;
2. **the gate** (`authority-gate`, `grant-admission-refusal`, `attribute-author`, and their order
   in `call-tool`) — the ORDER included: authority is decided, then the minting rule, then the
   author rule;
3. **the write branches** (`call-write-tool`'s `cond`, `durable-cosmos`, `replay-row`,
   `refresh-artifact!`) — the durability discipline A2 extracts;
4. **the retrieval reply shapes** — `kb_similar`'s one-shape-per-mode ruling and the hybrid
   `:legs`/`:text` decision are invisible to B3 as written, and B3's leg report must not invent a
   second shape alongside them.

If a re-read shows a surface has changed materially, amend the affected task **before** starting
it and record the amendment in the change log above — do not adapt silently mid-move.

**Binding order:** A1 → A2 → B1 → B2 → B3 → B4 → C1. A1/A2 are the gate: **no write verb may be
committed before both**, because without them the CLI would silently drop P1, the author rule,
P2, `if-match`/CAS/WAL, the `:authority` chain, sidecar pairing and metadata promotion (design
§4.3).

**External dependency, stated rather than assumed:** the **span/transclude collapse** (design
§11a) is owned by another workstream and includes a re-key of existing participations. **No step
in this plan depends on it**, and no step may mention `kb_span`: this plan is written against the
**27-tool** collapsed catalogue. If it has not landed when Phase B starts, the CLI is unaffected
(it never enumerates tools) — but any help text or example that lists transclusion verbs must
describe ONE verb whose extent defaults to the whole piece.

**Flagged, not fixable here:** the committed architecture maps (`docs/diagrams/`, keyed to the
28-tool catalogue at `0f3f693`) and `AGENTS.md`'s tool-count statements need a re-pin after the
collapse lands. Both are another workstream's files.

**Not in this plan (deliberately):** the write verbs beyond `persist` (they are ruling 8's "later
arc" — `cosmos admit|link|fork|compose|transclude` land after the collapse re-key, against the
same shared core), `cosmos model add` and `cosmos compact` (their own specs), any authoring
ergonomics (ruling (c)), TLS, and the GLOSSARY/diagram re-pins owned elsewhere. **The write
verbs' ONE pre-decided constraint travels with the deferral: the author is derived from the
verified principal (`a702b3a`), so that phase adds no `--author` requirement in a configured
deployment — the design's §7.6 states the rule, the reason and the dev-path exception, and it is
a constraint on that phase rather than an argument to build anything now.**

**Verification habits for the executor.** (1) Re-read any `file:line` in the design before relying
on it — the repo's own agreement is that a present-tense citation is re-read, not trusted, and
`mcp.clj` moved ~260 lines during the drafting of this plan alone. (2) Phase A's safety property is
the *existing* suite passing unchanged: if you find yourself editing an existing test to make the
extraction work, stop — that is the bug. (3) Phase B's tasks each end with a live `./bin/cosmos`
invocation; a CLI that passes unit tests but cannot boot the shipped path has not been tested.
