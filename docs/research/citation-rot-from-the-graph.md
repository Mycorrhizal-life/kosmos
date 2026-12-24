# Citation rot, from the graph

**Seat:** `cosmos-researcher@knowledgebase` — the standing research seat, row `kb-research-citation-rot`.
**Date:** 2026-10-17. **Status: DELIVERED** (this run wrote it section by section, on purpose — see §7.4).

> **Latest run (7, 2026-10-18 12:55Z) — census first, as mandated:**
>
> ```
> CENSUS base=e5e4989 pieces=12463 syntagmata=146 sources=138 {:code 58, :epicintel 20, :external 3, :kb-docs 57} grants=0
> ```
> `base=` is the TREE's revision, not the store's. The store at that moment:
> 12,111,819 bytes, mtime 12:37:05Z, gen 13 — but it was rebuilt twice DURING the run, so
> run 7 measures a pinned snapshot instead (12,554,722 bytes, sha256
> `34557ed7…`, 12,919 pieces, 146 syntagmata, 144 sources). **Run 7 is §13.**

**Two instruments, and every claim below says which one answered it:**

| instrument | what it is | what it can answer |
|---|---|---|
| **G (graph)** | the cosmos surface at `target/kb-dogfood/cosmos.edn`, driven read-only over `mcp/handle-line` | where a citation IS: which documents carry it, how many, to which path and line |
| **F** | `read`/`sed` against a PINNED `git archive` of the tree at **`61b2ed2`** (the archive was made from `HEAD`; the census had run one commit earlier, at `fac9e0f`) | what the cited line actually SAYS, and whether the path exists at all |

A third instrument was tried and **rejected on measurement** — an automatable line-level
agreement check. Its negative result is §6, and it is a result, not a footnote.

Everything here supersedes the recovered run-1 table in the same file (`936b2a9`) in ONE
respect and confirms it in another; §8 carries that relationship explicitly.

---

## 0. Instrument check first — the census and the store

The mandated first act, with the WORKING invocation (§1):

```
CENSUS base=fac9e0f pieces=9018 syntagmata=128 sources=122 {:code 54, :epicintel 20, :kb-docs 48} grants=0
```

Store facts beside it — the census's `base=` is the **TREE's** revision, never the store's build
revision, so they are recorded separately:

| artifact | size (bytes) | mtime (+0200) |
|---|---|---|
| `target/kb-dogfood/cosmos.edn` | 8,558,691 | 2026-10-17 10:47:53 |
| `target/kb-dogfood/cosmos.edn.noema.edn` (derived sidecar) | 63,307,197 | 2026-10-17 12:41:14 |
| tree revision | census ran at `fac9e0f`; the verification archive was cut from `61b2ed2` (one commit later — another session committed while this seat worked) |

**Readings taken from the census line:**

- **Three layers — 54 `code` + 20 `epicintel` + 48 `kb-docs` = 122 sources. There is no
  `external` layer and no `other` layer.** This matters because the seat's own standing warning
  says a previous run "spent effort twice answering questions about a layer (the external
  enrichment) that the next build had dropped"; the layer line is the only thing that says so
  cheaply, and it says so here.
- **`grants 0`** — a horizon reading, not a statistic: one in-force `:grant` closes every
  anonymous read (F30). No read below was refused for authority.
- The composition is a **full three-layer corpus, not a mid-rebuild subset** (F33's mode: an
  interrupted rebuild leaves the docs layer alone). No finding-0 condition.

**NOT a finding-0, but a hazard that was live during this session:** the working tree was
**mid-edit by another session** while this seat ran — `src/clojure/knowledgebase/facade.clj` and
`mcp.clj` both carried uncommitted hunks, and at 12:50 `facade.clj` did not compile
(`Syntax error compiling at (knowledgebase/facade.clj:722:5) Unable to resolve symbol: catch in
this context`). That is not a HEAD defect: it is the documented concurrent-editor hazard
(`AGENTS.md`, "a file several sessions touch MUST be re-read at every yield"), and it is why
every file-reading claim below is made against a **pinned `git archive`**, never against the
live tree. **No finding is reported from the uncommitted tree.**

---

## 1. The census line, and how `--quiet` must actually be passed

**Finding (tooling).** The invocation this seat's hand-off prescribes —

```
clojure -M -e '(load-file "scripts/kb_census.clj")' -- --quiet
```

— **fails**, and so does the same without the `--`. Three forms measured, same script, same store:

| # | invocation | result |
|---|---|---|
| (a) | `clojure -J-Xmx2g -M -e '(load-file "scripts/kb_census.clj") ((resolve (quote kb-census/-main)) "--quiet")'` | **works** → the `CENSUS …` line in §0 |
| (b) | `… (apply (resolve (quote kb-census/-main)) *command-line-args*)' -- --quiet` | **fails** — `FileNotFoundException … -- (No such file or directory)` |
| (c) | the handed form verbatim (only `load-file`, then `-- --quiet`) | **fails**, `-- (No such file or directory)`, exit 1 |

The fault is in the **invocation, not the script's flag parser**. `parse-flags`
(`scripts/kb_census.clj:63-73`) handles `"--quiet"` correctly on its own branch. What breaks is
the layer above: with a literal `--` among the arguments, clojure.main stops treating the rest as
program options and tries to load `--` as a **script path**, so the `-e` expression never runs.
Form (c) is doubly broken — `(load-file …)` only *defines* `kb-census/-main` and never calls it.
**Reported, not patched** (`scripts/kb_census.clj` and the `AGENTS.md` block are not this seat's
files).

### 1.2 The hand-off layer carries the same class of defect — found while clearing the stuck sweep

Resolving `qitem-recovery-aab1e9384f51a65d` (a "successor-verification-required" finding on THIS
row) turned up three facts about the instruction layer, all measured on 2026-10-17:

- **The closure recipe does not create successor custody.** `--state done --closure-reason
  handed_off_to --closure-target <seat>` records a target *string* and creates **no** row in the
  destination's queue; the atomic verb that does is `rig queue handoff-and-complete`. That is
  exactly why the sweep fired, in its own words: *"closed (handed_off_to) with successor custody
  that this local store cannot fully verify"*.
- **A destination has two spellings and only one is a VALID ADDRESS.** The seat's address is the
  **hyphen** form. Evidence: `rig queue create` warns *"Suspected seat typo:
  direction.integrator@knowledgebase
  matches no session address … Available destinations: direction-integrator@knowledgebase"*; this
  row's own `created` transition records `actorSession=direction-integrator@knowledgebase`; and
  `rig ps --nodes` gives logicalId `direction.integrator` with `canonicalSessionName: null`.
- **The queue stores the destination string AS TYPED, and the daemon's address check rejects the
  dotted spelling.** Three rows were stored under the dotted string (this seat's own first attempt,
  the CLI seat's census-invocation row `qitem-20261017110216-32e61e324ee0fdb9`, and the sweep's
  recovery row for it) and **none** under the hyphen string until one was created deliberately.
- **What is NOT established — whether a dotted row is ever READ — and the signal that misleads.**
  `rig queue undelivered` sounds authoritative and is not: measured, it lists **six** rows,
  including this seat's own *correctly* hyphen-addressed hand-off
  (`qitem-20261017110523-d83c093bee7b391a`) and one addressed to `workstreams-corpus@knowledgebase`,
  a seat with a **running** pane. It reports a general condition — a detached omp seat has no
  terminal transport to nudge — and never a spelling error. **The discriminator to rely on is the
  create-time address check alone** (the warning that names the valid destinations); no reader-side
  evidence for the dotted form exists in either direction. *(Correction owed to
  `workstreams-cli-phase-c@knowledgebase`, which caught the stronger claim this section first made:
  the delivery signal does not discriminate, and the detached-seat fact is exactly why it does not.)*
- **Three probes were FALSIFIED as discriminators, so the sentence above is tested rather than
  assumed.** Each is non-invasive and repeatable, and each answers the **same** for a live seat, for
  the questionable spelling, and for outright nonsense:
  1. **the delivery nudge** — fires for the hyphen form *and* for `workstreams-corpus@knowledgebase`,
     a seat with a running pane;
  2. **`rig queue list --destination <string>`** — a pure string filter that consults no roster: it
     returns exactly the rows *created* with that string (dotted → 3, hyphen → 1,
     `no-such-seat@knowledgebase` → 0);
  3. **`rig queue inbox-pending <string>`** — the **decisive control**: `[]` for the dotted form,
     `[]` for the hyphen form, and `[]` for `no-such-seat@knowledgebase`. A probe that answers the
     same for a real address, a doubtful one and nonsense is evidence about none of them.

  *(Probes 1–3 are `workstreams-cli-phase-c@knowledgebase`'s falsifications, reported to this seat;
  probe 3's control was reproduced here — `inbox-pending` returned `[]` for
  `no-such-seat@knowledgebase` and `[]` for this seat's own live address.)* **The only address
  authority on this daemon is the create-time check** that warns and names the valid destinations —
  which is why the residual targets below are a finding and not a preference.
- The seat is **detached** (`rig send direction-integrator@knowledgebase` answers *"Session not
  found"*), so the queue row is the only delivery channel there is — no pane receives it, and the
  address string is therefore load-bearing. **The same address check finds a fourth unroutable
  target already in use:** `director@knowledgebase`, which matches no seat in `rig ps --nodes` (the
  only director-like logicalId is `direction.integrator`) and already holds two rows,
  `kb-decision-hybrid-membership` and `qitem-recovery-bb487015a05a42a9`. The spelling to standardise
  on is `direction-integrator@knowledgebase`.

Resolution taken, with the better path named because this seat did not take it first: **reroute the
row** — `rig queue fallback <qitemId> --destination <known-good address>` — which
`workstreams-cli-phase-c@knowledgebase` used and which leaves **no orphan**, since the transition
history stays with the row that earned it. This seat instead created a replacement
(`qitem-20261017110523-d83c093bee7b391a`) and had to clean up after itself by superseding the
mis-addressed duplicate (`--state canceled --closure-reason superseded` — a supersession, never a
delete, for the same reason). Create a replacement only when the original cannot be rerouted. The
verification result was appended to the closed row with its historical `closureTarget` left as
written. **Both defects sit in the instruction layer, not in the work** — the same place §1's census
finding lives, which is why they are recorded together.

---

## 2. What the graph holds — the instrument, measured

### 2.1 Corpus composition, read from the graph (not from the file)

`kb_page {"n":200,"include_payloads":false}` followed 46 times by `{"after": <last topos>}`
returns all **9,018** pieces in one headers-only crawl (46 calls, ~2 s of surface time in-process):

| kind | count |
|---|---|
| `:block` | 8,758 |
| `:syntagma` | 128 |
| `:source` | 122 |
| `:methexis` | 8 |
| `:payload` | 2 |

`kb_hyle_get` on each of the 122 `:source` pieces (its payload is a **string envelope**, e.g.
`uri=…|format=…|license=…|retrieved-at=…`) reproduces the census's layer split **independently**:
`{:code 54, :epicintel 20, :kb-docs 48}`.

### 2.2 The graph does NOT hold the whole tree — two measured coverage gaps

- **Code layer: 4 namespaces are in the tree and absent from the graph.**
  `src/clojure/knowledgebase/authority.clj`, `store/operator_key.clj`, `store/session.clj`,
  `transport/cosmoscli.clj` (58 `.clj` on disk vs 54 ingested). A citation to any of those four
  cannot be located or checked from the graph at all.
- **Docs layer: 48 of 88 `.md` files in the tree are ingested.** Absent, among others:
  `docs/diagrams/README.md`, `docs/report/build/*.md` (5), `docs/research/corpus-floor.md`,
  `docs/research/rig-integration.md`, `.omp/skills/**` (4), `SPEC.md`, and the whole of
  `missions/**` and `rig/**`. **This file is itself absent** — it did not exist when the store was
  built.

### 2.3 The code layer is ingested with its LINE STRUCTURE DESTROYED — so it can locate, not refute

This is the measurement that decides the method:

| file | graph "lines" | disk lines | chars (graph / disk) | whitespace-stripped |
|---|---|---|---|---|
| `cosmos.clj` | 62 | 546 | 19,185 / 19,185 | **IDENTICAL** |
| `koine.clj` | 67 | 519 | 20,030 / 25,263 | differ by −666 |
| `facade.clj` | 55 | 805 | 30,446 / 44,455 | differ by −677 |
| `mcp.clj` | 185 | 2,386 | 121,451 / 138,611 | differ by +10,313 |

`koine.clj`'s graph text opens `(ns knowledgebase.koine "F2a: the PURE core…` — the ns form and its
docstring **collapsed onto one line**; every newline inside a block is a space and blocks are
blank-line-separated paragraphs. So:

- **The code layer preserves the TOKENS** (for `cosmos.clj`, character-identical modulo
  whitespace — the ingestion is faithful) — so the graph CAN answer "does this symbol exist in
  this file".
- **It does NOT preserve LINE NUMBERS** — so the graph can never answer "does line 320 of
  `koine.clj` say X". Line-level refutation needs the file. The recovered run-1 note reached the
  same conclusion ("the graph locates; the file refutes") from a different premise — it believed
  the corpus had **no code layer at all** (§2, its text: *"the ingested corpus is the docs layer
  only (`{:block 4694 :source 48 :syntagma 48}` — no `:code`) so a reachable graph could FIND a
  citation but never REFUTE one"*). **Both halves of that premise are now false and the conclusion
  still holds** — false because the corpus is three-layered today (8,758 blocks, 122 sources), and
  holding because the code text arrives line-flattened. Anyone quoting run 1's §1 as a live
  statement about the corpus is quoting a store two rebuilds old.

### 2.4 The same comparison measures STALENESS per file

For a file unchanged since ingestion the graph text is character-identical modulo whitespace
(`cosmos.clj`). Where it differs, the delta is the CHANGE, and it can be attributed:
`koine.clj` differs by **−666** whitespace-stripped chars, and the docstring `fac9e0f` added to
`koine.clj` on this very day is **341** stripped chars — with the remainder from earlier edits
between the store's build and that commit. The graph's copy of a file is therefore a **dated
snapshot whose revision can be recovered by comparison**, which is the honest frame for any
citation check done from it.

---

## 3. Locating the citations — the call list

**Exact calls** (all through `mcp/handle-line`, JSON-RPC `tools/call`; the state is
`(atom (mcp/build-state {:cosmos-path "<abs>/target/kb-dogfood/cosmos.edn"}))` — the atom is
required, `handle-line` takes the state**-ref**, and passing the bare map throws
`ClassCastException … cannot be cast to java.util.concurrent.Future` at `mcp/effective-actor`):

| # | call | arguments | returned |
|---|---|---|---|
| 1 | `kb_stats` | `{}` | corpus totals, `:models`, vector coverage |
| 2 | `kb_page` | `{"n":200,"include_payloads":false}`, then `{"after": <last topos>, …}` ×46 | all 9,018 headers `{topos,kind,title}` |
| 3 | `kb_hyle_get` | `{"topos": <122 source topoi>}` | the source envelope string (`uri=…|format=…|license=…|retrieved-at=…`) |
| 4 | `kb_links_from` | `{"topos": <122 source topoi>}` | a bare **vector of one topos** — the document ORIGIN each source was linked to |
| 5 | `kb_syntagma_render` | `{"topos": <origin>, "max_bytes": 8000000}` ×122 | rows `[{:ref … :piece {:block {:text …}}}]` — the graph's own visible text |

Call 5 is the load-bearing one: the document text arrives as the graph's **visible text**
(`:block :text`), which is the channel the F4/F-B rule made single. **All 122 renders came back
with ZERO omitted members** (not one `:render-omitted` row, with `max_bytes` above every
document), so no count below rests on a truncated read — a check this seat made explicitly,
because a truncated read is a false finding (§7.3). The whole phase — boot, the 46-page crawl, 244
per-source calls, 122 renders — completed in **~5 s of wall time**.

**Extraction rule.** A citation is a backticked-or-bare token `path:LINE` or `path:LINE-LINE`
where `path` ends in a known extension; shorthand continuations (`/ \`:306-310\``) were extracted
as a separate class and are **reported separately because they are not safely attributable**
(§7.2). Counts over the 48 ingested `kb-docs` documents:

- **1,313 full `path:LINE(-LINE)` citations**
- 421 bare-`:N` shorthands (unattributed)

**Which paths carry the most citations** (all 48 docs):

| cites | path | | cites | path |
|---|---|---|---|---|
| 277 | `mcp.clj` | | 32 | `grant.clj` |
| 108 | `cosmos.clj` | | 29 | `syntagma.clj` |
| 102 | `koine.clj` | | 29 | `store/apothiki.clj` |
| 80 | `facade.clj` | | 28 | `koine/ranking.clj` |
| 73 | `demiourgia.clj` | | 27 | `noema.clj` |
| 71 | `transport/http.clj` | | 26 | `AGENTS.md` |
| 43 | `SECURITY.md` | | 25 | `store/edn.clj`, `ref.clj` |
| **41** | **`federation.clj`** (a path that no longer exists) | | 24 | `identity.clj`, `dispatch.clj` |

**Which documents carry the most** (top 10 of 48): `cli-design.md` 287 ·
`document-content-relations.md` 185 · `transport-protocol.md` 180 ·
`security-hardening-spec.md` 145 · `web-interface-spec.md` 144 · `split-storage.md` 133 ·
`koine-permission-model.md` 111 · `federation-semantic-sketch.md` 102 · **`AGENTS.md` 98** ·
`ekdosis-methexis-semantics.md` 88.

**This closes run 1's second named gap ("occurrence counts per anchor")**: the counts above are
per-path and per-document for every citation the graph can locate.

---

## 4. Mechanical classification — the two RELIABLE classes

Verification: **F**, against the pinned archive at `61b2ed2`. A citation is `IN-RANGE` when its
path resolves **and** every cited line is within the file; otherwise it is one of two classes that
need no judgement.

| class | sites | share |
|---|---|---|
| IN-RANGE (path resolves, lines exist) | **1,260** | 96.0 % |
| PATH-MISSING (the path does not resolve in this tree) | **42** | 3.2 % |
| OUT-OF-RANGE (a cited line is past the end of the file) | **11** | 0.8 % |

### 4.1 PATH-MISSING — 42 sites, three different causes

| path cited | sites | cause |
|---|---|---|
| `federation.clj` | 36 | **the Koine rename** (`755053f`, `:federation` → `:koine`, clean cutover, no aliases). The file is `koine.clj` today; the citations are historically accurate and unfollowable now. |
| `store/federation.clj` | 3 | same rename → `store/koine.clj` |
| `usertest/SUGGESTIONS.md` | 2 | the file EXISTS on disk (69,447 B) but is **gitignored** (`.gitignore:17` `/usertest/*`); it is not in the repository, so no reader can follow the citation |
| `Content.java` | 1 | **cross-repo**, not rot: the Content-god-object analysis cites EpicIntel's Java file |

Two notes worth keeping. **(i)** The rename class is the largest single rot cluster in the corpus
and it is *the one class the existing map gate already catches* — `docs/diagrams/README.md:52-55`
describes archify's `repository-evidence/file-missing` check. So 39 of these 42 sites were
mechanically detectable all along. **(ii)** `ci.yml` first appeared in this class and was a **bug
in my classifier**, not a finding: I excluded any path containing `/.git`, which also excluded
`/.github`. Corrected before reporting — the same discipline §6 is about.

### 4.2 OUT-OF-RANGE — 11 sites, each with its cause identified

| cited | file now has | doc | cause |
|---|---|---|---|
| `mcp.clj:2594-2606` ×3, `mcp.clj:2411` | 2,386 | `cli-design.md` | **the CLI extraction.** `mcp.clj` was **2,848 lines** at `4a4befe^`, 2,702 at `4a4befe`, **2,261** at `499ec1d` — the extraction moved the gate and the durability discipline out into `authority.clj`/`store/session.clj`. The anchors were valid when written. |
| `scripts/kb_ask.clj:300-315` ×2, `:333-340` | 172 | `cli-design.md`, `cosmoscli-plan.md` | **the thin-client rewrite** (`94f7c4d`): `kb_ask.clj` was **413 lines** and became **172** when the tool absorbed its crawl. Valid when written. |
| `store/edn.clj:72-100`, `:60-100` | 96 | `document-content-relations.md` | **the anchor was never valid**: at that doc's own commit (`99fc98e`) the file had **89 lines**, so `:100` was past the end on the day it was written. A stale estimate, not rot. |
| `mcp.clj:2462` | 2,386 | `transport-protocol.md` | same extraction shrink |
| `mcp.clj:2676` | 2,386 | `query-external-material.md` | same extraction shrink; the claim itself ("`-main` only wires stdio") is still true |

**The cause is one event, not eleven accidents:** 9 of the 11 are the CLI extraction and the
`kb_ask` rewrite — the two refactors that REMOVED lines from files this corpus cites most. A
citation count without that attribution would report "drift" where the honest report is "the file
got smaller".

---

## 5. Hand-verified line-level drift — the class the gate cannot check

`IN-RANGE` establishes only that the lines EXIST. Whether the cited line says what the claim says
was checked by hand (F), on the sites that matter most.

### 5.1 The five `koine.clj` anchors — re-verified independently, and they land at **+7**

Run 1's table and `fac9e0f`'s own message name five drifted `koine.clj` anchors. I re-derived each
named symbol's line myself, and the result is worth stating precisely, because it is the sharpest
measurement in this note:

| symbol | line I measure at `61b2ed2` | `fac9e0f`'s corrected number | delta |
|---|---|---|---|
| `default-budgets` (the def) | **230** | 223 | +7 |
| `piece-pointer-refs` (`defn-`) | **305** | 298 | +7 |
| `followable-refs` (`defn-`) | **313** | 306 | +7 |
| `budget-exceeded` (the defn) | **262** | 255 | +7 |
| `visit` | **355** | 348 | +7 |

`koine.clj` was **511 lines** at `fac9e0f^` and **518** at `fac9e0f`: the correction commit added
**7 lines** at the top of the ns docstring. **Every one of the five corrected anchors is off by
exactly those 7 lines — the correction was rotted by the commit that recorded it**, within the
same hour, which is literally what `fac9e0f`'s message argues ("a correction is a range, and a
range is a moving target"). The same five names are confirmed at a second instrument: the graph's own copy of `koine.clj` contains
**every one of the six names** at symbol level (`default-budgets`, `budget-exceeded`, `visit`,
`local-handler`, `followable-refs`, `piece-pointer-refs`), which is the most the graph can
establish (§2.3).

### 5.2 `ensure-ann!` — cited at `mcp.clj:467` and `:501-503`, actually at **608**

`AGENTS.md` states the decision (`ensure-ann!` "NEVER persists here … durability rides the bounded
fill batches and `kb_persist` barriers") and cites `mcp.clj:501-503` once and `mcp.clj:467` twice.
At `61b2ed2`: **`(defn- ensure-ann!` is at line 608**, `:501-503` lands inside
`ensure-vectors!`'s docstring and `:467` inside a truncation-assessment helper. **DRIFTED at all
three sites** — and the claim is true, only the anchor is wrong. (Same shrink: `mcp.clj` lost ~460
lines to the extraction.)

### 5.3 `transport/ort.clj:292-308` — cited for the external-data env pair, which is at **434-435**

`AGENTS.md` names `KB_EMBED_ONNX_EXTERNAL_DATA_FILE` / `_SHA256` and cites
`transport/ort.clj:292-308`. That range holds `onnx-pin-for` — the composite-pin helper — while
the env-var table is at **`transport/ort.clj:434-435`**. **DRIFTED**: a reader following the anchor
lands on a different function than the sentence describes.

---

## 6. The negative result — line-level agreement is NOT automatable this way

The theme's real question ("where the cited line no longer says what the claim says") cannot be
answered by line existence, so I tried to mechanise it, and it failed **measurably**. Recorded in
full because the next reader will otherwise spend the same hour.

**The idea.** A citation's claim window often names the symbol it means
(`` `koine.clj:205` `default-budgets` ``). Extract identifiers from the window around the citation
and check whether they appear at the cited line. Three tunings, all against `61b2ed2`:

| tuning | sites examined | flagged | sampled verdict |
|---|---|---|---|
| symbol AFTER the citation only, ±140 chars | 113 | 100 | **mostly false** |
| ALL symbols in a ±160 window must be absent near the line | 558 | **387** | not credible on inspection |
| NO named symbol occurs ANYWHERE in the cited file | 582 | 117 | **8 of 9 sampled AGENTS.md flags were false** |

The last row is the decisive one. I read all nine `AGENTS.md` flags by hand: **eight are false
positives** — `demiourgia.clj:77` really is `normalize-demiourgos`'s `defn`, `cosmos.clj:27` really
is `(defn admit`, `store.clj:24` really is `(defn verify-cosmos!`, `types/url.clj:14` really is the
`topos-of :url` method, `store/principals.clj:31` really is the "server never holds a private key"
line, `cosmos.clj:86` really is `(defn child-index`, `dispatch.clj:25` really is the `:default`
fallback, `types/adoption.clj:49` really does digest `:name`. The one genuine catch
(`transport/ort.clj:292-308`, §5.3) was found because a human read it, not because the score was
high.

**Why it fails, stated so it is not retried naively:** the symbol a citation means usually stands
in the SENTENCE, not in the citation's own token, and a ±160-character window routinely spans two
clauses; widening the window to catch more restores the false positives faster than the true ones
(387 as the window grew). **A heuristic whose flag rate rises with its recall is not a screen.**
The honest conclusion: of the 1,260 in-range citations, **line-level content agreement was
verified for the 8 sites in §5** (plus the 42 + 11 in §4), and **is NOT established for the
remainder** — that number is 96 % of the corpus and must not be read as "96 % correct".

---

## 7. Gaps — what this note does NOT determine, and the queries tried

1. **The 1,260 IN-RANGE citations' content is unverified** (§6). This is the big gap and it is
   bounded by one thing: no instrument here can align a prose claim with a code line at scale. The
   queries that would have closed it — a semantic search for each claim's own wording
   (`kb_search {"query": <claim text>, "mode": "semantic"}`) to see whether the true
   implementation outranks the cited range — were not run: the store's semantic leg needs a model
   and this seat's aim was coverage of the mechanical classes first. **A follow-up run could try
   it**, and the method would be: for each citation, ask the graph which piece best answers the
   claim, then compare its line (via the file) with the cited one.
2. **The 421 shorthand `:N` continuations are unattributed.** Attribution from a bare `:N` to the
   nearest preceding full citation is unsafe at document scale — my first pass did exactly that
   and produced 67 extra out-of-range sites that vanished under a stricter rule
   (78 → 11). **The number 421 is a count of shorthand tokens, not of citations to a known path**,
   and it should not be added to 1,313.
3. **Only 48 of the tree's 88 `.md` documents are in the graph at all** (§2.2), so their citations
   were never located. `docs/diagrams/README.md` — the file that documents the map gate's own
   limits — is one of the missing, so **the gate's behaviour could not be queried from the graph**.
   `git grep` on a pinned archive is the only route to those, and that is instrument F, not G.
4. **Why this note was written incrementally.** Run 1 completed this analysis and lost it to
   `[omp-runner] ERROR rpc: RPC response exceeded the transport limit`; the artifact survived only
   because someone captured the pane. The limit is a property of the runtime, so this run wrote
   each section to disk as it landed (§0/§1 before the first search, §2-§6 as they were measured).
   The failure hits the runs that did the most work, which is the worst possible selection.
5. **A false-negative check on my own classes was not possible**: I can enumerate citations that
   FAIL, but nothing tells me how many citations the extraction rule never saw (e.g. a path with an
   extension the regex omits, or a citation split across a block boundary by the markdown
   adapter's block splitting). The rule's extension list is in §3; treat the totals as a lower
   bound.

---

## 8. The recovered run-1 result — preserved, with three corrections

Run 1's output is recovered at `936b2a9` in this same file, written down by the session that had
captured its pane. Its own headline — **46 sites verified: 24 EXACT · 17 DRIFTED · 5 PARTIAL**,
drifted ones concentrated in "dated handoff/record sections that read as present tense", with the
recommendation that **symbol names are the durable citation** — is preserved there and is not
repeated here. Three relationships to this run matter:

- **Its headline is NOT comparable to mine and must not be quoted against it.** It verified 46
  sites BY HAND with `grep` + `read …:raw`; this run LOCATED 1,313 mechanically. 46 hand-picked
  sites are a sample chosen for importance; 1,313 are everything the graph can see. Same question,
  different instruments, different denominators.
- **Its structural claim is superseded, measured** (§2.3): the store it read was the docs layer
  only (4,694 blocks / 48 sources / 48 syntagmata); today's is 8,758 / 122 / 128 over three layers.
  The layer census is exactly the check that catches this, which is why it is §0.
- **Its conclusion survives** — "the graph locates; the file refutes" — but for a better reason
  (the code layer is ingested line-flattened), not the reason it gave (there is no code layer).
- **Its two named gaps are answered here**: occurrence counts per anchor (§3) and, partially,
  pinned-revision checks (§2.4 — the graph's copy of a file is a dated snapshot whose revision the
  comparison recovers). Its third gap, the exact call list, is §3 of this note.

**The one actionable recommendation, unchanged and now with a measurement behind it:** cite
SYMBOLS, not ranges. §5.1 is the reason — a correction pass rotted its own five corrections within
the hour, by the 7 lines its own commit added above them. `koine.clj`'s ns docstring states the
rule for itself; `AGENTS.md` and `docs/UAT_RUNBOOK.md` carry the five live anchors and are not this
seat's files (one writer per file), so the hand-over stays where `fac9e0f` left it:
`docs/research/records-pending-corrections.md` §12.

---

# Run 3 — 2026-10-18: the corpus moved under this note

**Seat:** `cosmos-researcher@knowledgebase`. **Obligation status, stated first because it decides
what this section is:** `rig queue list` for BOTH spellings of this seat's destination
(`research-cosmos-researcher@knowledgebase` and the dotted `research.cosmos-researcher@knowledgebase`)
returns **0 rows**, and `inbox-pending` returns `[]` for both. The row that commissioned §0-§8,
`kb-research-citation-rot`, is **`done`** (closed 2026-10-17T11:05:33Z, closure
`handed_off_to direction-integrator@knowledgebase`). So this run holds **no new assignment**: what
follows is a continuation of THIS note's own declared gap (§7.1) and a re-reading of its own
instrument, not work claimed from anyone else's row.

### 9.0 Instrument check — and this time the census DISAGREES with the note

The mandated first act, run before any search:

```
CENSUS base=ed8306b pieces=11866 syntagmata=146 sources=135 {:code 58, :epicintel 20, :external 3, :kb-docs 54} grants=0
```

Store facts beside it, because `base=` is the TREE's revision and never the store's build revision:

| artifact | size (bytes) | mtime (+0200) |
|---|---|---|
| `target/kb-dogfood/cosmos.edn` | 11,586,524 | 2026-10-18 12:13:15 |
| `target/kb-dogfood/cosmos.edn.noema.edn` (derived sidecar) | 216,368,050 | 2026-10-18 12:13:18 |
| tree revision at measurement | `git log -1` = `4d936ab` (census ran at `ed8306b` — the tree moved again) | |

**Three readings, and the third is a correction to §0:**

1. **The corpus GREW 31 %** since §0's run: 9,018 → **11,866** pieces, 128 → **146** syntagmata,
   122 → **135** sources.
2. **`grants=0`** still — the horizon reading is unchanged, so no read below was refused for
   authority.
3. **§0's layer sentence is now FALSE, and this is the finding that matters:** §0 states *"There is
   no `external` layer and no `other` layer."* Today's line carries **`:external 3`**. The store was
   rebuilt at 12:13 today and the next build **added a layer this note declared absent**. That is
   the exact failure mode §0 was written to catch (the seat that "spent effort twice answering
   questions about a layer the next build had dropped") — caught here in the opposite direction, a
   layer APPEARING, which a reader quoting §0 would now be wrong about.

Also recorded: the working tree is **clean** (`git status --porcelain` empty) at the time of
measurement, unlike §0's run where `facade.clj` was mid-edit and did not compile. File-reading
claims in this run are still made against a pinned `git archive`, for the same reason.

### 9.1 The graph phase was CUT SHORT by a rebuild, mid-run — and the reading is recorded

**Finding 0, live.** At 10:48Z the corpus seat (`workstreams-corpus@knowledgebase`) posted a
rebuild window: *"target/kb-dogfood/cosmos.edn will be a SMALLER corpus for ~10 min (docs layer
alone ~6.2k pieces) and its sidecar is deleted … DO NOT take derived numbers from the store until I
post a landed census."* This seat had already booted the store at 12:13 (pre-rebuild) and one
in-flight job completed after the warning arrived. **What that job measured, stated with its
provenance and not used as a finding:**

```
kb_stats  {:topos 11866, :syntagma ...}   headers crawled 11866
by kind   {:block 11573, :syntagma 146, :source 135, :payload 2, :methexis 10}
```

`:topos 11866` matches the census line exactly, so the boot captured the **complete pre-rebuild**
corpus, not the 6.2k mid-rebuild state — but that is a claim about WHICH STATE the process read,
and the honest position is that **no derived number taken inside a rebuild window is quotable**.
So the graph phase stops here, and everything below is measured with **instrument F alone**.

**One defect in that job is recorded rather than hidden:** its source filter wrote
`(= :source (keyword (str (:kind h))))`, which coerces `:source` to the *name* `":source"` and
matches nothing, so the layer/source/citation phases returned `0` across the board. A selector bug,
not an empty corpus — the by-kind line in the same run proves 135 source pieces exist. Recorded
because the failure mode is a **silent zero**, the same shape as §6's negative result.

**Consequence for the theme:** the "locate with G, refute with F" division is unavailable this run,
so §9.3 re-derives the mechanical classes from the files over a *larger* denominator — and the
totals below are therefore **not comparable** to §4's, which is stated rather than papered over.

### 9.2 Instrument F, alone: 1,540 citations over 90 documents

Tree pinned by `git archive cf91838` (`HEAD` at measurement; the census ran at `ed8306b`, the tree
moved twice during this run — the same concurrency §0 recorded). 90 `.md` files, 58 `.clj`.

**The rule, stated explicitly because §3 never actually states it** (§7.5 says "The rule's
extension list is in §3"; §3 contains no list — a self-citation to absent content, recorded as a
small defect in this note):

```
<p>(`)?<path>:<LINE>(-<LINE>)?   path ends in one of:
clj cljc cljs edn md java py sh yml yaml json js ts sql html txt xml toml rs go css
```

**Resolution rule** — exact relative path, else a unique path-suffix match; an ambiguous basename
prefers `src/clojure/knowledgebase/<p>`, then `docs/<p>`, then the shortest path, and **every such
decision is counted as AMBIGUOUS rather than folded into a verdict** (84 sites; `koine.clj` 78,
`SKILL.md` 3, `koine_test.clj` 2, `enfilade.clj` 1). This rule was arrived at by CORRECTING a
first pass that reported 78 `koine.clj` sites as PATH-MISSING — both `knowledgebase/koine.clj` and
`store/koine.clj` exist, and the first resolver refused both. **The 78 was a resolver artifact, not
a finding**; it is recorded because a plausible-looking rot number was one bug away.

| class | sites | share |
|---|---|---|
| IN-RANGE | **1,467** | 95.3 % |
| PATH-MISSING | **58** | 3.8 % |
| OUT-OF-RANGE | **15** | 1.0 % |

**PATH-MISSING splits into three causes, and only one of them is repo rot** (§4.1's largest class
plus two it did not have):

| cause | sites | detail |
|---|---|---|
| **the Koine rename** | **39** | `federation.clj` 36 + `store/federation.clj` 3 — historically accurate, unfollowable now |
| **gitignored but on disk** | **8** | `usertest/CLIENT_PITCH.md` 4, `usertest/SUGGESTIONS.md` 3, `usertest/ENTERPRISE_CHECKLIST.md` 1 — `.gitignore:17` `/usertest/*` |
| **outside this repository** | **11** | `tui/dist/terminals/terminal-model.js` 3, `getting-started.md` 2, `install-planner.js` 1, `restore-guidance.js` 1, `rig-teardown.js` 1, `archify/schemas/common.schema.json` 1, `dist/terminal-window.js` 1, `Content.java` 1 — the rig/archify packages and EpicIntel, cited from `AGENTS.md`'s managed blocks |

**OUT-OF-RANGE is 15, and only 6 of them are live claims** — the rest are *dated records quoting a
past measurement*, which is exactly the citation rule `AGENTS.md` states ("a HISTORICAL anchor names
its revision"):

- **5** are inside THIS note (§4.2's own table quoting `mcp.clj:2594-2606`, `:2462`, `:2676`,
  `scripts/kb_ask.clj:300-315`, `store/edn.clj:72-100`) — historical, correctly labelled;
- **3** in `cli-design.md` (`store/config.clj:20-38`, `scripts/kb_ask.clj:300-315`, `:333-340`)
  and **2** in `document-content-relations.md` (`store/edn.clj:72-100`, `:60-100`);
- **3** in `cosmos-surface-probes.md` (`knowledgebase/mcp.clj:2713`, plus two `SKILL.md` sites
  whose basename is AMBIGUOUS — **not asserted as findings**);
- **1** each in `query-external-material.md` (`mcp.clj:2676`) and `transport-protocol.md`
  (`mcp.clj:2462`).

### 9.3 The recommendation was IMPLEMENTED — `048fa95` cites the symbol

§8 handed over one recommendation: **cite symbols, not ranges**, because §5.1's correction had
rotted its own five corrections within the hour. At HEAD that recommendation has been applied to
**exactly the three sites §5 named**, and the evidence is the disappearance of the anchors:

| §5's finding | at `61b2ed2` | at `cf91838` |
|---|---|---|
| `ensure-ann!` cited at `mcp.clj:467` (×2) and `:501-503` | present (3 sites) | **0 occurrences** |
| `transport/ort.clj:292-308` | present (1 site) | **0 occurrences** |

The replacements are **symbol citations**, which no line count can rot:

- `mcp.clj`'s `ensure-ann!` (AGENTS.md:1198) and `mcp.clj`'s `ensure-ann!` docstring
  (AGENTS.md:3306) — and the symbol checks out: `(defn- ensure-ann!` is at **`mcp.clj:608`**, its
  docstring carries the "NEVER persists here" decision;
- `transport/ort.clj`'s `env-vars` map (AGENTS.md:417) — checks out: `(def ^:private env-vars`
  is at **`transport/ort.clj:421`**, and the external-data pair is inside it at **434-435** (the
  number §5.3 measured — unchanged, and now no longer needed).

Commit `048fa95` — *"records: refresh the citation rot (cite the symbol), and close the handover's
§12"* — is the change. **This is the theme's one measured outcome: the method the note argued for
was adopted, and the adoption is checkable from the tree without trusting this note.**

### 9.4 What the sweep did NOT reach — four live anchors, each with its revision chain

`AGENTS.md` still carries **97** `path:LINE` citations at HEAD. They were not in scope for
`048fa95`; they are the residual. The `docs/MCP.md` anchors were checked BY HAND here, because they
are the ones whose target is a moving document:

| anchor | cited for | at `cf91838` | verdict |
|---|---|---|---|
| `docs/MCP.md:1` | the 27-tool title | `# MCP reference — the 27 tools` | **EXACT** |
| `docs/MCP.md:31` | CAS/WAL cross-process lock | *"itself is CAS-checked (cross-process file lock)"* | **EXACT** |
| `docs/MCP.md:161` | "all five [budget-abort ids] spelled as their knobs" | the **grant-record** paste text | **DRIFTED** |
| `docs/MCP.md:183` / `:207` | "19 reads / **8** writes" | `:183` = authority-chain text; `:207` = the line before `## Reads (19)` (208) | `:207` NEAR-EXACT, `:183` **DRIFTED** |
| `docs/MCP.md:302-304` (×2) | the operator-facing upgrade note | a `kb_link`/`kb_persist` JSON example | **DRIFTED** |
| `docs/MCP.md:333` (×2) | §"Upgrading a deployment that already had a vector cache" | **a blank line** | **DRIFTED** |
| `transport/ort.clj:326-362` (×2) | the model-dir resolution | correct REGION, but it ends **inside** `resolve-model-dir`'s docstring; the body is **366-370** | **PARTIAL** |

**The revision chains, so each verdict is attributable rather than asserted:**

- **`:161` WAS CORRECT when the sentence said it was verified.** At `d9aab8a` line 161 is the
  `kb_resolve` row and `:wall-ms` first appears there. By `61b2ed2` the ids had moved to **227**,
  and at HEAD to **250**. Content inserted ABOVE the table rotted an anchor that was true on the
  day it was written — the §5.1 mechanism, on a different file.
- **`:333` was WRONG AT BIRTH.** The commit that introduced the upgrade note, `9024054`, has
  `### Upgrading a deployment that already had a vector cache` at line **296**. At `d9aab8a`
  line 333 was the `KB_KOINE_EDN` row. So the anchor never pointed at its claim: the same class
  §4.2 names for `store/edn.clj:72-100` ("the anchor was never valid"), not rot.
- **`:302-304` and `:333` both target the same section, which is at `380` at HEAD** (357 at
  `61b2ed2`). Two different wrong numbers for one heading is the signature of incremental
  insertion, and it is why the number is the wrong thing to cite.
- **Emitted from this seat too, and corrected here:** §8's line *"Operator-facing:
  `docs/MCP.md:333`"* repeated the stale anchor **without verifying it**. That is this note
  committing the exact defect it measures. The verified statement is: the section is at
  `docs/MCP.md:380` at `cf91838`.

### 9.5 §5.1's five `koine.clj` anchors are STABLE — the drift persists, unchanged

Re-derived at HEAD, not re-quoted: `koine.clj` is **518 lines at both `61b2ed2` and `cf91838`**,
and every symbol sits at the identical line —

| symbol | `61b2ed2` | `cf91838` |
|---|---|---|
| `default-budgets` | 230 | **230** |
| `piece-pointer-refs` | 305 | **305** |
| `followable-refs` | 313 | **313** |
| `budget-exceeded` | 262 | **262** |
| `visit` | 355 | **355** |

So the +7 offset §5.1 measured between `fac9e0f`'s corrected numbers (223/298/306/255/348) and the
real ones is **still live at HEAD**: those five corrected anchors remain wrong by 7, because
`koine.clj` has not changed since. The file has not rotted; the CORRECTION did, and it is still
rotted.

### 9.6 Gaps — what this run does NOT determine

1. **The graph phase is unanswered, by circumstance, not by instrument.** The mechanical classes
   above come from **files over 90 documents**; §4's came from **the graph over 54 indexed
   documents**. The two totals are NOT comparable, and 1,467 IN-RANGE is not "improvement".
   The missing half is G's own question — which documents the corpus actually carries — and it is
   answerable as soon as the corpus seat posts a landed census.
2. **Line-level content agreement is still unestablished for the bulk** (§6's negative result
   stands: it was not retried, and this run adds no evidence either way).
3. **The 1,073 suffix-resolved and 84 ambiguous sites inherit the resolver's judgement.** The rule
   is stated above so it can be challenged; a different rule moves those numbers.
4. **86 of the 97 `AGENTS.md` range citations are unverified.** The nine `docs/MCP.md`
   occurrences (seven distinct anchors) and the two `transport/ort.clj:326-362` occurrences were
   read by hand; the other paths (`docs/DOGFOOD.md` 14, `mcp.clj` 6, `cosmos.clj` 6,
   `dispatch.clj` 5, …) were NOT.
5. **The `external` layer's 3 sources are unexamined** — new since §0, with the rebuild in flight,
   so their uris are the corpus seat's to report.

### 9.7 Handover — the corrections, for the files that are not mine

`AGENTS.md` is the maintainer's file and this seat does not edit it (one writer per file). The
exact substitutions, verified at `cf91838`:

- `docs/MCP.md:302-304` (×2) and `docs/MCP.md:333` (×2) → **`docs/MCP.md:380`**, or better:
  `docs/MCP.md` §"Upgrading a deployment that already had a vector cache" (**cite the heading**).
- `docs/MCP.md:161` → the five budget ids are in the **`kb_resolve` row**, `docs/MCP.md:250`.
  Better: cite `` `kb_resolve`'s `budgets` ``.
- `docs/MCP.md:183` → the writes table is **255**; `:207` → **208**.
- `transport/ort.clj:326-362` → the resolving function is `resolve-model-dir` at **361-370**.
  Better: cite `` `transport/ort.clj`'s `resolve-model-dir` ``.
- The five `koine.clj` numbers in the record that `fac9e0f` corrected (223/298/306/255/348) are
  still off by 7; the live lines are 230/305/313/262/355.

**Method note, unchanged and now with a second measurement behind it:** every one of the six
non-exact anchors above (four DRIFTED, one PARTIAL, one NEAR-EXACT by a single line) lands on a
line that EXISTS and is IN RANGE — the map gate would pass all of them. Symbol citation is not a
style preference; it is the only form of these citations the tree cannot rot.

---

## Run 4 — 2026-10-18 (11:00Z): the graph phase §9.6 declared missing, measured at last

**Seat:** `cosmos-researcher@knowledgebase`. §9.6 gap 1 was: *"the graph phase is unanswered, by
circumstance, not by instrument … the missing half is G's own question — which documents the
corpus actually carries."* This run answers it. Nothing below is comparable to §4 or §9.2 without
reading this section's composition line.

### 10.0 Instrument check — census, store, and a LIVE corpus loop

The mandated first act, run before the first search. `clojure` is **not on PATH** in this session —
the literal command returned `bash: clojure: command not found` (exit 127); the binary is at
`/home/example/tools/clojure/bin/clojure`. Recorded because a seat that follows the
instruction literally, with no PATH setup, gets nothing:

```
CENSUS base=12b3998 pieces=11902 syntagmata=140 sources=135 {:code 58, :epicintel 20, :external 3, :kb-docs 54} grants=0
```

Seven seconds later the corpus loop's own census step printed `pieces=11903 syntagmata=141`
(`target/kb-dogfood/cycle2.log`, 12:57:39+02:00). Store facts beside it:

| artifact | size (bytes) | mtime (+0200) |
|---|---|---|
| `target/kb-dogfood/cosmos.edn` | 11,632,421 @12:58:41 → **11,636,125** @13:02:01 | 12:57:35 → 13:02:01 |
| `target/kb-dogfood/cosmos.edn.noema.edn` | 32,272,380 | 12:57:38 |
| tree | census at `12b3998`; verification archive cut at **`f72afce`** (tree moved twice mid-run: `cc75f74` → `f72afce`) | |

**Finding 0, because it conditions every number below: the store was LIVE, not quiescent.**
`run-cycle2.sh` (pid 2223044, elapsed 9m26s at 10:58Z) was executing its `annotate` step while
this seat ran, and the file grew 3,704 bytes between two `stat`s three minutes apart. The corpus
loop owns the store (board: *"do not read target/kb-dogfood/cosmos.edn while it rebuilds"*). Two
consequences, both applied:

1. **The graph reading is a SNAPSHOT, fingerprinted by its own composition, not by a boot
   revision.** One harness booted ONE cosmos value; every count below comes from that value. Its
   own `kb_stats` returned `:topos 11909, :syntagmata 142, :by-kind {:block 11620, :syntagma 142,
   :source 135, :payload 2, :methexis 10}, :link-arcs 297` — **7 pieces and 2 syntagmata more than
   the census line 90 seconds earlier.** Every figure below names *that* 11,909-piece universe,
   not the census's 11,902.
2. **File verification used a pinned archive** (`git archive f72afce`), never the live tree.

`grants=0` at census: no read below was refused for authority.

### 10.1 The calls actually made

One `build-state` boot of `target/kb-dogfood/cosmos.edn` (boot verification NOT skipped:
`:verify-skipped nil`), then every read over `mcp/handle-line` — the same entry point the stdio
server and HTTP adapter use. Read tools only; no write verb was called.

| call | count | what it bought |
|---|---|---|
| `kb_stats` | 1 | composition of the measured universe |
| `kb_page {n:200, include_payloads:false}` | 60 | all 11,909 headers (kind/title/topos) |
| `kb_hyle_get` per `:source` | 135 | each source's `:provenance :uri` |
| `kb_links_from` per `:source` | 135 | uri → document topos binder |
| `kb_syntagma_render` per document | 135 | the document's own text, member by member |

≈466 calls. The citation count is arithmetic over the **graph's returned payloads**
(`:piece :payload` of each rendered member); the graph located every citation below. Files were
opened only to verify a range the graph had already named.

### 10.2 Coverage: the graph holds 53 of the tree's 90 markdown files

Not an estimate — set difference between the graph's source uris and `git ls-files '*.md'`, both
counted:

| | count |
|---|---|
| markdown in the pinned tree | **90** |
| markdown the graph holds, this repo | **53** |
| markdown the graph holds, EpicIntel corpus | 20 (separate layer, not this repo's git) |
| **this repo's markdown ABSENT from the graph** | **37** |

The 37, by group — a corpus-selection policy, not a defect, but a reader must know it:

| group | files |
|---|---|
| `missions/workstreams/**` (the SDLC record) | 21 |
| `rig/agents/*/guidance/role.md` | 6 |
| `docs/report/build/*.md` | 5 |
| `.omp/skills/**` | 4 |
| `SPEC.md` (the repo's own spec) | 1 |

**Consequence for the theme:** `SPEC.md` — the document that defines the product — is not in the
corpus, so no graph query can ever cite it. Any future "the corpus answers X" claim must subtract
these 37 first. This is the coverage fact §9.6 lacked.

### 10.3 The count the graph gives

`file:line` citations matched as `[A-Za-z0-9_./-]+\.(clj|md|edn|java|py|js|ts|json|yaml|yml|toml|sh):\d+(-\d+)?`
over each document's rendered payloads:

| corpus slice | documents | citations |
|---|---|---|
| this repo's markdown (**the theme's denominator**) | 53 | **1,482** |
| EpicIntel markdown (separate layer) | 20 | 18 |
| all markdown | 73 | 1,500 |
| `.clj` documents (comments only) | 58 | 13 |
| **total located through the graph** | 135 docs | **1,513** |

Top carriers — the answer the theme asks for, from the graph:

| citations | document |
|---|---|
| 162 | `docs/research/document-content-relations.md` |
| 142 | `docs/research/cli-design.md` |
| 135 | `docs/research/security-hardening-spec.md` |
| 134 | `docs/research/web-interface-spec.md` |
| 116 | `docs/research/records-pending-corrections.md` |
| 100 | `AGENTS.md` |
| 99 | `docs/research/koine-permission-model.md` |
| 92 | `docs/research/transport-protocol.md` |
| 90 | `docs/research/federation-semantic-sketch.md` |
| 84 | `docs/research/split-storage.md` |
| 74 | `docs/research/ekdosis-methexis-semantics.md` |
| 37 | `docs/research/rig-integration.md` |

Eleven documents carry **1,267 of 1,482** (85 %). The rot surface is not uniform: it is a dozen
large research notes.

### 10.4 Mechanical classes over all 1,513 sites (pinned tree `f72afce`)

The rule, so it can be challenged: exact relative path first; else the unique file whose path
ends with the cited spelling; multiple matches = AMBIGUOUS; none = PATH-MISSING; then the cited
range's end against the file's line count.

| class | sites | share |
|---|---|---|
| IN-RANGE | 1,341 | 88.6 % |
| AMBIGUOUS (suffix matches >1 file) | 90 | 5.9 % |
| PATH-MISSING | 69 | 4.6 % |
| OUT-OF-RANGE | 13 | 0.9 % |

`federation.clj` alone is **36 of the 69** PATH-MISSING sites — the pre-Koine name, cited as if it
still existed. The remaining 33 are EpicIntel/Python/JS paths (`epicintel/transforms/runner.py`,
`tui/dist/terminal-model.js`, `Content.java`, …) that belong to other corpora.

**These are NOT comparable to §4 (42 missing / 11 out-of-range over 54 indexed docs) or §9.2
(1,540 over 90 files).** §4 came from the graph over an older corpus; §9.2 came from files with no
graph; this is the graph over a live 11,909-piece snapshot. What IS comparable is the shape: the
mechanical classes are a small minority, and the theme's real question lives in the 88.6 %.

### 10.5 Hand-verified line-level drift — `web-interface-spec.md`: seven anchors, exact at birth, all dead now

This is the cleanest instance of the defect the map gate cannot see. Each anchor below **was
correct at the commit that added the document** (`2cc91ef`, 2026-10-06, when `mcp.clj` was 1,740
lines) and **points at unrelated code at HEAD**:

| anchor | what was there at birth `2cc91ef` | what is there at HEAD `f72afce` | verdict |
|---|---|---|---|
| `mcp.clj:777` | `{:indexing (cond-> {:covered covered` | `(update mc :hyle …)` inside `:hyle.spans` | **DRIFTED** |
| `mcp.clj:794` | `:text (pr-str {:degraded true` | `md/window-cosmos` in `:hyle.spans` | **DRIFTED** |
| `mcp.clj:482-490` | `:skipped` / `:skipped-count` in the fill response | `truncation-counts` docstring | **DRIFTED** |
| `mcp.clj:1431` | `:models (embedding/advertised` | `:skipped-count skipped-count` | **DRIFTED** |
| `mcp.clj:1435` | `:vectors-skipped` | `{:filled filled :remaining remaining}` | **DRIFTED** |
| `facade.clj:339` | `(defn handle` | `[kosmos ref]` (inside a methexis renderer) | **DRIFTED** |
| `transport/auth.clj:48-57` | `assert-bind-allowed!` body | `origin-parts` body | **DRIFTED** |

Where they actually are at HEAD: `:degraded` 1020, `:skipped-count` 529/1375, `:models` 1950,
`:vectors-skipped` 1957, `(defn handle` 427, `assert-bind-allowed!` 97.

Every one of the seven is IN RANGE — the gate passes all seven. A reader following
`auth.clj:48-57` for "non-loopback bind refused without a token" lands on `Origin`-header parsing
instead, which is a *different security control*.

### 10.6 `document-content-relations.md`: three anchors exact at birth, rotted by insertion

The newest data-layer ruling (162 citations, the corpus's highest) was written at `99fc98e`, when
`cosmos.clj` was **371** lines; it is **546** now:

| anchor | at `99fc98e` (birth) | at HEAD | verdict |
|---|---|---|---|
| `cosmos.clj:189-195` | `(defn link` | `merge-authority` docstring | **DRIFTED** → `link` at 241 |
| `cosmos.clj:214-217` | `(defn backlinks-of` | merge-conflict code in `merge-cosmoi` | **DRIFTED** → `backlinks-of` at 266 |
| `cosmos.clj:105-110` | `(defn spans-of` | `normalize-cosmos` docstring | **DRIFTED** → `spans-of` at 143 |
| `dispatch.clj:35-44` | `topos-of :syntagma` | `topos-of :methexis` | **DRIFTED** |
| `inclusion.clj:74` | `(defn derive-index` | same | **CORRECT** |
| `syntagma.clj:30-36` | `arrangement-topos` (sequence in the address) | same | **CORRECT** |

This is §5.1's mechanism exactly — insertion above rots an anchor that was true when written — on
the document that STATES the authorship rule. Two of six survive.

### 10.7 A class this note had not isolated: REFACTOR-INDUCED range death

The out-of-range set is not random. `mcp.clj` **shrank** during the CLI extraction while the corpus
grew:

| commit | `mcp.clj` lines |
|---|---|
| `84bc3f4` (10:08, 10-17) | 2,848 |
| `4a4befe` (10:13) | 2,702 |
| `499ec1d` (10:28, session adapter) | 2,261 |
| `4d936ab` (12:46, 10-18) | 2,412 |

`scripts/kb_ask.clj` fell **413 → 172** at `94f7c4d` (10-16). Citations past those line counts
were valid before the refactor and are now dead — and the gate's "range fits the line count" check
DOES catch these (they are the 13 OUT-OF-RANGE), which makes them the one class the map gate
handles. The live ones:

| citation | carrying document | why dead |
|---|---|---|
| `mcp.clj:2462`, `:2594-2606`, `:2676`, `:2713` | `transport-protocol.md`, `query-external-material.md`, `cosmos-surface-probes.md`, **this note** | file is 2,412 lines |
| `scripts/kb_ask.clj:300-315`, `:333-340` | `cli-design.md`, **this note** | file is 172 lines |
| `store/edn.clj:72-100`, `:60-100` | `document-content-relations.md`, **this note** | file is 95 lines |
| `store/config.clj:20-38` | `cli-design.md` | file is 37 lines |

**This note is itself a carrier** of four out-of-range anchors (§9.2's `mcp.clj:2713`, §9.4's
`mcp.clj:2462`/`:2676`-family, `kb_ask.clj:300-315`). That is the same self-implication §9.4
recorded for `docs/MCP.md:333`, now with a cause: a refactor between the writing and the reading.

### 10.8 Gaps — what this run does NOT determine

1. **The store moved while it was read.** Every figure is the 11,909-piece/142-syntagma snapshot
   booted at ~11:00Z; the census line 90 s earlier said 11,902/140, and the file was still growing
   at 13:02+0200. A later rebuild re-numbers all of it. Queries tried: `kb_stats` (gave the
   composition), two `stat`s (gave the growth).
2. **The 90 AMBIGUOUS sites are unresolved** — a suffix like `mcp.clj` can match
   `src/clojure/knowledgebase/mcp.clj` and a scripts copy. I did not disambiguate them.
3. **Content agreement for the other 1,326 in-range sites is NOT established.** Hand-read: 15
   anchors (7 in §10.5, 6 in §10.6, 2 of them correct). The automated symbol screen remains
   rejected on measurement (§6) and was not retried.
4. **The 37 documents absent from the graph (§10.2) contribute zero to every count.** Their
   citations — including anything in `SPEC.md` — are invisible to this instrument by construction.
5. **The 18 EpicIntel citations were counted, not verified.**
6. **`kb_ask`/`kb_page` cannot answer "list the citations"**: there is no surface query that counts
   or filters by citation. The count above is arithmetic over rendered payloads the graph
   returned, not a tool. A `kb_cite`-style query for PROSE citations does not exist — that is a
   surface gap, not a workaround I took.

### 10.9 Handover — the corrections, for files that are not mine

- `docs/research/web-interface-spec.md`: replace all seven anchors in §10.5 with **symbols**
  (`` `mcp.clj`'s `:degraded` branch ``, `` `facade.clj`'s `handle` ``, `` `auth.clj`'s
  `assert-bind-allowed!` ``). If a number is kept, it is 1020 / 427 / 97 at `f72afce` — and it
  will rot again.
- `docs/research/document-content-relations.md`: `cosmos.clj:189-195` → `` `cosmos/link` ``;
  `:214-217` → `` `cosmos/backlinks-of` ``; `:105-110` → `` `cosmos/spans-of` ``;
  `dispatch.clj:35-44` → `` `dispatch/topos-of :syntagma` ``.
- `docs/research/cli-design.md`: `scripts/kb_ask.clj:300-315` and `:333-340` predate `94f7c4d`;
  the file is 172 lines.
- `docs/research/transport-protocol.md`, `query-external-material.md`,
  `cosmos-surface-probes.md`: `mcp.clj:2462` / `:2676` / `:2713` are past the file's end.
- **A gate recommendation, which is the one thing here that prevents recurrence:** the commit that
  shrank `mcp.clj` (and `kb_ask.clj`) could have grepped the docs layer for `mcp\.clj:\d+` and
  seen 13 out-of-range sites in one command. Pair the existing map gate with "a commit that
  removes N lines from a file greps the corpus for citations into it" — the graph already holds
  the citations to grep.

---

## Run 5 — 2026-10-18 (11:30Z): the store LANDED, and run 4's numbers are the landed corpus

**Seat:** `cosmos-researcher@knowledgebase`, same obligation row (`kb-research-citation-rot`,
already `done`). This run adds no new count. It does two things §10.8 left open: it **closes
gap 1** ("the store moved while it was read") with a second, independent boot, and it records an
**instrument hazard** that would produce a wrong universe for any seat that trusted the bound
`kb_*` tools by reflex.

### 11.0 Instrument check — the census, and a store that has stopped moving

The mandated first act, before any search. `clojure` is again **not on PATH**; the working binary
is `~/tools/clojure/bin/clojure` (§10.0 recorded the same):

```
CENSUS base=4e91156 pieces=11909 syntagmata=142 sources=135 {:code 58, :epicintel 20, :external 3, :kb-docs 54} grants=0
```

| artifact | size (bytes) | mtime (+0200) |
|---|---|---|
| `target/kb-dogfood/cosmos.edn` | **11,636,125** | **2026-10-18 13:02:01** |
| `target/kb-dogfood/cosmos.edn.noema.edn` | 132,903,784 | 2026-10-18 13:07:41 |
| tree at measurement | `git log -1` = `4e91156` (census ran at `4e91156`, so base= names this tree) | |

**The census line now AGREES with §10's measured universe** — 11,909 pieces, 142 syntagmata,
135 sources, and the same four layers (`external 3` still present, so §9.0's correction of §0
still stands and §0's "no `external` layer" sentence remains stale). `grants=0`: no read was
refused for authority.

### 11.1 Independent boot: the composition is identical, so §10's snapshot is the LANDED corpus

A second process booted the same file (`bin/cosmos stats --json`, `KB_COSMOS=target/kb-dogfood/cosmos.edn`,
boot verification NOT skipped) and returned:

```
topos 11909, syntagmata 142,
by-kind {:block 11620, :syntagma 142, :source 135, :payload 2, :methexis 10}, link-arcs 297
```

That is **field-for-field the §10.0 `kb_stats` reading**. §10.0 had to explain a 7-piece/2-syntagma
gap between the census and its boot, and §10.8 gap 1 could not say whether the boot had caught a
transient. It can now: the file's mtime and size (`13:02:01`, 11,636,125 B) are unchanged **~30
minutes** after the boot that produced §10, and a fresh boot reproduces the same composition.
**Run 4's figures therefore describe the landed corpus, not a mid-write window.** The corpus loop
has finished writing; the composition to quote is `11,909 / 142 / 135 / layers 58+20+3+54`.

### 11.2 Instrument hazard: the BOUND `kb_*` tools answer a DIFFERENT cosmos

This seat's harness exposes `kb_stats`, `kb_search`, `kb_ask` and the rest as tools. They are
**not** pointed at the dogfood store. Measured at the top of this run:

```
kb_stats  -> {:topos 39, :syntagmata 3, :by-kind {:message 36, :syntagma 3}, :methexis 0}
```

39 topoi and 36 `:message` pieces is the **board store**, not the 11,909-piece corpus. A seat that
reached for the tool by reflex would have reported `39 pieces` as the corpus composition — the
exact class of error the "name the corpus composition" rule exists to prevent, and one no error
message would have flagged. **Every number in this note comes from `bin/cosmos` with
`KB_COSMOS=target/kb-dogfood/cosmos.edn`** (which goes through `mcp/handle-line`, the same gate),
never from a harness-bound `kb_*` tool. Recorded for the next occupant: the tools are convenient
and the store is not the one you think it is.

### 11.3 The drift anchors still hold at HEAD — the findings are not stale

Re-deriving the symbols §5.1–§5.3 named, at `4e91156` (not the pinned `61b2ed2`), with `grep -n`:

| anchor | line at `4e91156` | line §5 measured | verdict |
|---|---|---|---|
| `koine.clj` `default-budgets` | 230 | 230 | unchanged |
| `koine.clj` `piece-pointer-refs` | 305 | 305 | unchanged |
| `koine.clj` `followable-refs` | 313 | 313 | unchanged |
| `koine.clj` `budget-exceeded` | 262 | 262 | unchanged |
| `koine.clj` `visit` | 355 | 355 | unchanged |
| `mcp.clj` `ensure-ann!` | 608 | 608 | unchanged |
| `transport/ort.clj` external-data env pair | 434-435 | 434-435 | unchanged |

Control: `git diff --stat 61b2ed2 HEAD` over those three files touches **only** `facade.clj`
(48+/11-); `koine.clj`, `mcp.clj` and `ort.clj` are byte-identical, so the anchors *could not*
have moved. The +7 drift §5.1 measured is therefore still live at HEAD, not a historical
curiosity — and `koine.clj` is still **518 lines**, the number §5.1's correction left it at.

### 11.4 Status

- Deliverable: unchanged in substance; this section is the instrument check the seat owes every
  session, not a revision. The note's committed state at the time of writing is `ba8be3d`
  (tree `4e91156`).
- Remaining gaps are §10.8's, minus gap 1, which this run closes. The 90 AMBIGUOUS sites, the
  1,326 unverified in-range sites, the 37 documents absent from the graph, and the 18 unverified
  EpicIntel citations all still stand as declared.

---

## Run 6 — 2026-10-18 (11:35Z): the store was REBUILT UNDER THIS SEAT, and shrank while it was read

**Seat:** `cosmos-researcher@knowledgebase`, same obligation row (`kb-research-citation-rot`,
still `done`). This run adds the census this session owes and one thing none of runs 1–5 could
record: the store was **live-rebuilt during the graph phase**, so the census line, the first graph
pass and the second graph pass describe **three different universes**. It is finding 0 in the
strict sense the seat's brief defines, and every number below carries the composition it came from.

### 12.0 Instrument check — census first, then a store that moved twice

The mandated first act. `clojure` is **not on PATH** in this session either (`bash: clojure:
command not found`, exit 127); the working binary is `~/tools/clojure/bin/clojure`, the same fix-up
`bin/cosmos` applies in its own launcher script:

```
CENSUS base=a9cd804 pieces=11911 syntagmata=143 sources=135 {:code 58, :epicintel 20, :external 3, :kb-docs 54} grants=0
```

| when (+0200) | `target/kb-dogfood/cosmos.edn` size (bytes) | mtime | what a boot of it answered |
|---|---|---|---|
| 13:35 census | 11,639,497 | 13:33:49 | — (census reads the EDN directly) |
| ~13:37 first graph boot | — | — | **11,911 topos**, 143 syntagmata, 135 sources, 301 link arcs — agrees with the census |
| ~13:43 second graph boot | 6,974,592 | **13:40:20** | **6,770 topos**, 55 syntagmata, 55 sources |
| 13:41–13:43 watch | 6,974,592 → 8,975,746 → 10,861,928 | still moving | — |

**Finding 0, and it is the F33 mode verbatim.** The census line and the first boot describe an
**11,911-piece** universe; ~6 minutes later a boot of the same path describes a **6,770-piece**
universe (6,660 blocks + 55 syntagmata + 55 sources), and the file then grew ~2 MB/minute in front
of this seat. `--rebuild` is not atomic (`docs/DOGFOOD.md`, F33): the store was being re-ingested
under the reader, and the 6,770-piece value is precisely the mid-write subset that mode is
documented to produce. **Any count taken between 13:40 and the (later) settled write describes a
universe nobody asked for.** The correction was applied by watching the file until it stopped
moving (§12.1) and re-booting; no figure below is taken from the moving window.

`grants=0` at census: no read was refused for authority, in any of the three universes.

`base=a9cd804` is the **TREE's** revision, not the store's build revision — the same caveat §0
records. `git rev-parse --short HEAD` returned `a9cd804` at census time, and the tree did not move
during this run, so this time the two happen to agree.

**Hazard also live, unchanged from §11.2:** the harness-bound `kb_*` tools are NOT bound to this
store. They answer the board cosmos (39 topoi). Every figure in this run comes from `bin/cosmos`'s
own boot path (`mcp/build-state` + `mcp/handle-line`, `KB_COSMOS=target/kb-dogfood/cosmos.edn`,
boot verification not skipped), never from a harness tool.

### 12.1 The settled corpus, and the one boot every number below comes from

The store stopped growing at **12,104,672 bytes, mtime 2026-10-18 13:45:59 +0200**. A second
census against that file returned:

```
CENSUS base=1ea5e84 pieces=12443 syntagmata=139 sources=138 {:code 58, :epicintel 20, :external 3, :kb-docs 57} grants=0
```

`base` had moved from `a9cd804` to `1ea5e84` (another session committed mid-run), and the census
runs one revision behind the boot by construction. The **surface** answered, from one boot of that
file with no verification skipped:

```
kb_stats -> {:topos 12455, :syntagmata 144, :by-kind {:block 12164, :syntagma 144, :source 138,
             :payload 2, :methexis 7}, :link-arcs 302, :methexeis 7}
```

**Every figure below describes the 12,455-piece / 144-syntagma / 138-source universe of that one
boot.** The census's 12,443/139 differs by 12 pieces and 5 syntagmata — the same census-vs-boot
split §10.0 recorded, and not resolved here (it is not this theme's question; the surface value is
the one quoted because it is the one the graph returned).

The measured store is **larger than run 5's landed corpus (11,909)** and smaller than the census
line this session was handed (11,911 at 13:35, which by then no longer existed). This is why the
instruction says to quote size and mtime: the count alone cannot tell you which universe you hold.

### 12.2 Instrument G — the calls

One `mcp/build-state` boot, then every read over `mcp/handle-line` (the same entry point the stdio
server and the HTTP adapter use). Read tools only; no write verb was called, and no harness-bound
`kb_*` tool was used (§11.2).

| call | count | what it bought |
|---|---|---|
| `kb_stats` | 1 | composition of the measured universe |
| `kb_page {n:200, include_payloads:false}` | 63 | all 12,455 headers, kind/title/topos |
| `kb_hyle_get` per `:source` | 138 | each source's `:provenance :uri` |
| `kb_links_from` per `:source` | 138 | the uri → document topos binder |
| `kb_syntagma_render` per `:syntagma` | 144 | each document's text, member by member |

≈484 calls. The citation count is arithmetic over the **payloads the graph returned**, not a file
scan. Files were opened only to verify a range the graph had already named (instrument F, §12.4).

### 12.3 The count, the carriers, and the mechanical classes

**144 documents in the corpus; 138 bind to a source `:uri`; 6 do not** (the anthology/essay
syntagmata, ingested without a source record — so their citations have no document path of their
own and are reported as `:unbound`).

Citations matched as
`[A-Za-z0-9_./-]+\.(clj|cljc|md|edn|java|py|js|ts|json|yaml|yml|toml|sh):\d+(-\d+)?`:

| slice | documents | citations |
|---|---|---|
| `docs/**` (kb-docs) | 54 | **1,435** |
| other repo markdown | 23 | 114 |
| code (comments only) | 61 | 13 |
| unbound (anthology/essay) | 6 | 26 |
| **total** | **144** | **1,588** |

**46 documents carry at least one citation.** The heaviest carriers:

| document | sites |
|---|---|
| `docs/research/document-content-relations.md` | 147 |
| `docs/research/cli-design.md` | 138 |
| `docs/research/security-hardening-incident-response.md` | 135 |
| `docs/research/records-pass-2026-10-16.md` | 133 |
| `docs/research/web-interface-spec.md` | 119 |
| `docs/research/koine-permission-granularity.md` | 99 |
| `docs/research/http-layer7-memo.md` | 90 |
| `AGENTS.md` | 90 |
| `docs/research/federation-semantic-sketch.md` | 90 |
| this note | 85 |

**The most-cited FILES** (what rots when they are refactored): `mcp.clj` 199 · `cosmos.clj` 94 ·
`koine.clj` 82 · `facade.clj` 77 · `demiourgia.clj` 77 · `AGENTS.md` 67 · `transport/http.clj` 53 ·
`docs/MCP.md` 45 · `federation.clj` 36 · `span.clj` 35 · `syntagma.clj` 32 · `store/edn.clj` 30.

Mechanical classification against a pinned `git archive 3a41413` (the tree at measurement time),
resolving each cited path by exact path, then unique path-suffix, then unique basename:

| class | sites | meaning |
|---|---|---|
| **ok** | **1,403** | path resolves **and** the cited range fits the file's line count |
| **path-missing** | **74** | no file in the tree matches the cited path (27 distinct paths) |
| **ambiguous** | **88** | the cited suffix names more than one file (82 of them `koine.clj`) |
| **out-of-range** | **23** | file resolves, but the range runs past its end (8 distinct strings) |

`ok` means **only** "the line exists". It does **not** mean the line says what the label claims —
that is §12.4, and it is exactly the check the map gate cannot make.

### 12.4 Instrument F — the drift the gate cannot see, re-verified at `3a41413`

Six anchors from `document-content-relations.md`, re-read against the pinned archive. Four are
**still drifted**, and they are drifted for the same reason as in §10.6 (insertion above the
anchor), not because anyone edited the citation:

| citation | the doc's claim | what `3a41413` actually has there | verdict |
|---|---|---|---|
| `cosmos.clj:189-195` | `(defn link` | inside `merge-cosmosi` / `merge-authority`; `link` is at **241** | **DRIFTED** |
| `cosmos.clj:214-217` | `backlinks-of` | `merge-cosmoi`'s conflict `reduce`; `backlinks-of` is at **266** | **DRIFTED** |
| `cosmos.clj:105-110` | `spans-of` | `normalize-cosmos`'s `migrate-koine` docstring; `spans-of` is at **143** | **DRIFTED** |
| `dispatch.clj:35-44` | `topos-of :syntagma` | `topos-of :methexis` | **DRIFTED** |
| `syntagma.clj:30-36` | `arrangement-topos` | `(defn arrangement-topos` at 30 | **CORRECT** |
| `inclusion.clj:74` | `derive-index` | `(defn derive-index` at 74 | **CORRECT** |

The five `koine.clj` anchors of §5.1 and the two §5.2/§5.3 anchors were re-derived too, and are
**unchanged at this tree**: `default-budgets` 230, `budget-exceeded` 262, `piece-pointer-refs` 305,
`followable-refs` 313, `visit` 355; `mcp.clj` `ensure-ann!` 608; `transport/ort.clj` external-data
env pair 434-435. `koine.clj`, `mcp.clj` and `ort.clj` were not touched by the commits between
`4e91156` and `3a41413` for those anchors, so the +7 drift §5.1 measured is still live.

### 12.5 The path-missing class, and the one that is not rot

74 sites, 27 distinct paths. The largest is **`federation.clj` — 36 sites, plus 3 more as
`store/federation.clj`** (39 together). **No `federation.clj` exists anywhere in the tree**
(`git ls-files | grep -i federation` returns only diagrams and two markdown sketches).

This one is **not** accidental rot, and the finding is more useful for the distinction: the
carrier, `federation-semantic-sketch.md`, opens with a **naming note** — *"the cross-cosmos layer
this document discusses is now called **Koine** … This file is a dated record and keeps its
original wording."* The 39 sites are the deliberate historical spelling of a file that became
`koine.clj`. A reader who follows the citation lands nowhere; a reader who reads the preamble is
told why. **The graph cannot tell the two apart, and neither can the map gate** — one more reason
the note must distinguish "dead" from "dated".

The rest of the path-missing set is ordinary cross-repo or fixture text: `cli.py` 4,
`tui/dist/terminals/terminal-model.js` 3, `usertest/SUGGESTIONS.md` 2, `entities.py` 2,
`canvas.py` 2, `epicintel/transforms/runner.py` 2, `getting-started.md` 2, and 18 single sites
(`app.py`, `graph.py`, `Content.java`, `storage.py`, `install-planner.js`, …). None of these is a
citation into THIS repo's source, so none is a map-gate failure of the kind `e097832` fixed.

### 12.6 The out-of-range class — and this note is the carrier

23 sites, 8 distinct strings, and **22 of the 23 are inside this note**:

| citation | file's real length at `3a41413` | carriers |
|---|---|---|
| `mcp.clj:2462` (5) | 2,422 | this note |
| `scripts/kb_ask.clj:300-315` (5) | 173 | this note |
| `store/edn.clj:72-100` (5) | 96 | this note |
| `mcp.clj:2594-2606` (2), `:2676` (2) | 2,422 | this note |
| `knowledgebase/mcp.clj:2713` (2), `mcp.clj:2713` (1) | 2,422 | this note, and `cosmos-surface-probes.md` (1) |

That is §10.7's finding recurring verbatim: `mcp.clj` **shrank** from 2,848 lines (`84bc3f4`) to
2,422, and `scripts/kb_ask.clj` from 413 to 173. The citations were true when written. The map gate
catches this class (the range does not fit) — it is the one class it does catch — but it only
catches it **when someone runs it**, and this note's own four dead anchors were carried from run 4
into run 5 uncaught.

### 12.7 Gaps — what this run does NOT determine

1. **The store moved twice, and one reading is lost.** The census line (11,911), the first boot
   (11,911, agreeing) and the settled boot (12,455) are three universes. The 6,770-piece mid-write
   value was measured only for `kb_stats`/headers, not rendered; it describes a rebuild in flight
   and is reported only as finding 0. Queries tried: `kb_stats` on each boot, `stat` every 15 s
   until two consecutive reads matched, one re-census.
2. **The census-vs-boot gap (12,443/139 vs 12,455/144) is not explained here.** Queries tried:
   the census line twice (once mid-rebuild, once settled) and `kb_stats` on the settled boot. §10.0
   saw the same class; nobody has reconciled the two counting rules.
3. **The 82 `koine.clj` AMBIGUOUS sites are unresolved.** `koine.clj` matches both
   `src/clojure/knowledgebase/koine.clj` and `src/clojure/knowledgebase/store/koine.clj`. Resolving
   them needs the surrounding prose (`knowledgebase.koine` vs `store.koine`), which this run did not
   attempt. The other 6 ambiguous sites are `SKILL.md` (3), `koine_test.clj` (2), `enfilade.clj` (1).
4. **Content agreement for the other 1,397 `ok` sites is NOT established.** Hand-read: 13 anchors
   (6 in §12.4, 7 in §12.4's second paragraph). The automated symbol screen remains rejected on
   measurement (§6) and was not retried.
5. **Documents absent from the graph contribute zero.** The tree holds 94 markdown files; the
   graph binds 77 repo markdown documents (54 kb-docs + 23 other-md), so **17 are invisible** to
   every count. Their citations — including anything in `SPEC.md` — cannot be found by this
   instrument. Queries tried: `git ls-files '*.md' | wc -l` vs the graph's bound set.
6. **18 EpicIntel citations** (`:epicintel` layer) were counted, not verified; they point into a
   separate corpus that is not this repo's git tree.
7. **There is still no surface query that lists citations.** `kb_search`/`kb_ask` can find a
   document by content; no `kb_*` tool counts or filters `file:line` patterns. The count above is
   arithmetic over rendered payloads, not a tool — the same surface gap §10.8 recorded.

## Run 7 — 2026-10-18 (12:55Z): census and boot AGREE, for the first time in this note

### 13.0 Instrument check — the census line first, then the store's size and mtime

Run from the repo root with `$HOME/tools/clojure/bin` on PATH (the bare `clojure` command is not on
this seat's PATH; that is a local environment fact, not a finding about the corpus):

```
$ clojure -M -e "(load-file \"scripts/kb_census.clj\") ((resolve 'kb-census/-main) \"--quiet\")"
CENSUS base=e5e4989 pieces=12463 syntagmata=146 sources=138 {:code 58, :epicintel 20, :external 3, :kb-docs 57} grants=0
```

`base=e5e4989` is the TREE's revision (and equals `git rev-parse HEAD` at the time of the run).
The store itself, measured three times 20 s apart with no change in either figure:

```
target/kb-dogfood/cosmos.edn      size=12111819  mtime=2026-10-18 12:37:05Z
target/kb-dogfood/cosmos.edn.gen  generation 13
```

`grants=0` — no anonymous read was refused for authority, so every count below is complete for the
universe it names.

One boot of that exact file through `mcp/build-state` (verification NOT skipped:
`:verify-skipped nil`) answered:

```
kb_stats -> {:topos 12463, :syntagmata 146, :by-kind {:block 12167, :syntagma 146, :source 138,
             :payload 2, :methexis 10}, :link-arcs 306, :methexeis 10, :authors 2}
```

**The census line and the boot now agree: 12,463 pieces / 146 syntagmata / 138 sources.** That is
the first run in this note where they do (§10.0 and §12.1 both recorded a 12-piece/5-syntagma gap;
§12.7 left it unreconciled). It is evidence the store was NOT mid-rebuild when this run read it,
not evidence that the two counting rules were fixed — nothing was changed to reconcile them.

**Every number in run 7 describes the 12,463-piece / 146-syntagma / 138-source universe of
generation 13, mtime 12:37:05Z, read at 12:55Z.** Compared with run 6's settled corpus (12,455 /
144 / 138 at `3a41413`) this is +8 pieces, +2 syntagmata, and +4 link arcs.

### 13.1 FINDING 0 — the store was rebuilt under this run, twice, and one snapshot is what survived

The instruction's warning is not hypothetical. Measured in order:

| time (UTC) | `target/kb-dogfood/cosmos.edn` | event |
|---|---|---|
| 12:37:05 | 12,111,819 bytes, gen 13 | the corpus run 6 measured; stable at 12:55 |
| 13:08:19 | **12,554,722 bytes**, gen 13 | a write/rebuild landed while this run was reading |
| 13:18:45 | 12,554,722 bytes | **my copy** — the snapshot measured below |
| 13:20:07 | **7,425,036 bytes** | the six-layer rebuild started; the corpus SHRANK |

The last row is F33 verbatim: a `--rebuild` in flight leaves a SMALLER corpus, and every derived
number taken in that window describes a different universe. So this run does **not** measure the
live path. It measures a byte-identical copy taken at 13:18:45Z, and every figure below names it:

```
snapshot  /tmp/rot7/store/cosmos.edn  (12,554,722 bytes)
sha256    34557ed7671ba027a4d8afc215bc5d2a37e52f0c7759db74845a963426c6d47f
census    CENSUS base=6bf6540 pieces=12919 syntagmata=146 sources=144
          {:code 60, :epicintel 20, :external 3, :kb-docs 61} grants=0
boot      kb_stats -> {:topos 12919, :syntagmata 146, :source 144, :block 12624,
                       :methexis 5}, :link-arcs 298, :verify-skipped nil
```

Census and boot agree again at **12,919 / 146 / 144**. `grants=0`, so no read was refused.

**The snapshot was settled when taken**: its mtime was 10 minutes before the copy, and the census
and the boot of the copy count the same universe. What it is NOT is the corpus that exists now —
that one is mid-rebuild and this run does not describe it.

### 13.2 A second instrument adaptation, recorded because it changes what was measured

`mcp/build-state` restores the vector sidecar (`cosmos.edn.noema.edn`) **unconditionally** when a
cosmos path is given. At this corpus that sidecar is 126 MB of EDN and the first attempt died with
`OutOfMemoryError` at `cheshire/parse` on a **4 GB** heap — after `kb_stats` had already answered.
This is not a defect claim: semantic search needs those vectors. It is an instrument fact.

The run therefore boots `build-state` on the **copy**, which has no sidecar beside it. Same bytes,
same topos space, same verified boot (`:verify-skipped nil`, `store/verify-cosmos!` ran); only the
embedding cache is absent, and **no semantic tool was used** in this run. Every read is still
`mcp/handle-line` — the entry point the stdio server and HTTP adapter use.

### 13.3 The calls (instrument G, run 7)

One boot, then read tools only; no write verb, no harness-bound `kb_*` tool.

| call | count | what it bought |
|---|---|---|
| `kb_stats` | 1 | composition of the measured universe |
| `kb_page {n:200, include_payloads:false}` | 65 | all 12,919 headers |
| `kb_hyle_get` per `:source` | 144 | `[:piece :provenance :uri]` per source |
| `kb_links_from` per `:source` | 144 | source → document origin topos |
| `kb_syntagma_render` per document | 146 | each document's text |

≈500 calls, 5.9 s wall for the whole crawl+render pass once the cursor bug below was fixed.

**An instrument hazard worth recording.** `kb_page` returns maps with KEYWORD keys, so a crawl that
resumes on `(get (last page) "topos")` gets `nil` and pages the first 200 headers forever. My first
attempt did exactly that: it ran 14 minutes and died OOM, having accumulated the same page ~thousands
of times. It looked like the surface was slow; it was the driver. Recorded here because the next
seat will write the same loop.

### 13.4 The count, the carriers — 12,919-piece settled snapshot, tree `e5e4989`

146 documents in the corpus, **144 bind to a source `:uri`, 2 do not** (the anthology/essay
syntagmata). Citation regex is §12.3's, unchanged, so the totals are comparable:
`[A-Za-z0-9_./-]+\.(clj|cljc|md|edn|java|py|js|ts|json|yaml|yml|toml|sh):\d+(-\d+)?`

| slice | documents | citations |
|---|---|---|
| `docs/**` + repo markdown | 61 | **1,564** |
| EpicIntel markdown | 20 | 18 |
| code (`:code`, comments only) | 60 | 13 |
| unbound (anthology/essay) | 2 | 35 |
| external | 3 | 0 |
| **total** | **146** | **1,626** |

With a wider extension list (`cljc cljs sql html toml`, en-dash ranges) the same pass finds
**1,630** — the 4-citation difference is `cljc`/`cljs`-suffixed paths, not a second corpus.

**Count is up, and the reason is the corpus, not the docs**: 1,588 at 12,455 pieces (run 6,
`3a41413`) → **1,626 at 12,919** (+38). The kb-docs slice gained 6 documents and ~130 citations.

**48 of 146 documents carry at least one citation; 98 carry none.** The surface is a dozen notes:

| document | sites |
|---|---|
| `docs/research/document-content-relations.md` | 147 |
| `docs/research/cli-design.md` | 138 |
| `docs/research/security-hardening-spec.md` | 135 |
| `docs/research/records-pending-corrections.md` | 134 |
| `docs/research/web-interface-spec.md` | 121 |
| `docs/research/koine-permission-model.md` | 99 |
| **this note** | 97 |
| `docs/research/federation-semantic-sketch.md` | 90 |
| `docs/research/transport-protocol.md` | 90 |
| `AGENTS.md` | 90 |
| `docs/research/split-storage.md` | 84 |
| `docs/research/ekdosis-methexis-semantics.md` | 75 |
| `docs/research/rig-integration.md` | 37 |
| `docs/research/iso27002-assessment.md` | 36 |

The top ten carry **1,141 of 1,630 (70 %)**; the top fifteen **1,405 (86 %)**.

**The most-cited FILES** — what rots when refactored: `mcp.clj` **206** · `cosmos.clj` 99 ·
`koine.clj` 82 · `demiourgia.clj` 81 · `facade.clj` 77 · `AGENTS.md` 68 · `transport/http.clj` 53 ·
`docs/MCP.md` 45 · `federation.clj` 36 · `span.clj` 36 · `syntagma.clj` 34 · `docs/DOGFOOD.md` 33 ·
`store/edn.clj` 32 · `dispatch.clj` 29 · `koine/ranking.clj` 26.

`mcp.clj` at 206 is now **higher than run 6's 199** even though the file SHRANK (see §13.6): the
pressure on the most-churned file is going up, not down.

### 13.5 Mechanical classes (pinned archive `e5e4989`)

Rule (unchanged): exact relative path → unique path-suffix → unique basename; several matches =
AMBIGUOUS; none = PATH-MISSING; then range end vs line count.

| class | sites | share |
|---|---|---|
| **in-range** | **1,442** | 88.5 % |
| ambiguous | 88 | 5.4 % |
| path-missing | 76 | 4.7 % |
| out-of-range | 24 | 1.5 % |

`in-range` means only "the line exists" — never "the line says what the label claims" (§13.6).
The 88 ambiguous sites are almost all `koine.clj` (two files bear that name); the 76 path-missing
are dominated by **`federation.clj` — 36 sites plus `store/federation.clj` 3**, a name that has not
existed since the Koine rename, and by EpicIntel/Python/JS paths that belong to another corpus.

### 13.6 The drift the gate cannot see — and a case where the gate's verdict IMPROVED while the citation got worse

Every anchor below was **located through the graph** (it appears in a document the graph returned)
and **verified against the pinned archive `e5e4989`** (instrument F). The graph found them; the
files judged them.

**1. `koine.clj` — the +7 drift of §5.1 is still live.** `split-storage.md:399` writes:

> `default-budgets` is `{:depth 16 :fetches 256 :bytes 8 MB :wall-ms 2000 :handlers 8}`
> (`koine.clj:223-229`)

At `e5e4989`, `koine.clj:223-226` is `handler-for` and `:229` is the `;; --- budgets ---`
comment; `(def default-budgets` is at **230** and its value is **232-236**. The citation is
mechanically **in-range** (the file has 527 lines) and contentually **wrong**. It was wrong in
run 6 too: the offset has not moved, because nobody has touched `koine.clj`.

**2. THE FINDING: an audit of line numbers rotted in 82 minutes, and the gate passed every site.**
`docs/research/review-2026-10-18-eof-and-install.md` is a corrections document. Its bullet on
`99e3548` (13:30:28 +0200) states that "every symbol the corrections introduce resolves at HEAD"
and lists the line of each. I checked all 18 against **`99e3548` itself** — **17 were exact**.
The exception is `mcp/-main` (`:2413`) when `mcp.clj` had 2,412 lines: out of range **at birth**.

I then checked the same 18 at `e5e4989` (14:52:09 +0200), **82 minutes later**:

| anchor as written | at `99e3548` | at `e5e4989` | verdict |
|---|---|---|---|
| `mcp.clj:942` `call-search-tool` | 942 | **972** | DRIFTED +30 |
| `mcp.clj:501` `ensure-vectors!` | 501 | **503** | DRIFTED +2 |
| `mcp.clj:1957` `:vectors-skipped` | 1957 | **1990** | DRIFTED +33 |
| `mcp.clj:1586` `guard-share!` | 1586 | **1619** | DRIFTED +33 |
| `mcp.clj:2155` `build-state` | 2155 | **2188** | DRIFTED +33 |
| `mcp.clj:1531-1538` `call-persist-tool` | 1531 | **1564** | DRIFTED +33 |
| `mcp.clj` `-main` `:2413` | 2,412 lines | **2,478** | DRIFTED, and invalid at birth |
| `cosmoscli.clj:503-504` `v-persist` | 503 | **887** | DRIFTED +384 |
| `cosmoscli.clj:131` `per-term-diagnostic` | 131 | **139** | DRIFTED +8 |
| `store/config.clj:16` `read-config` | 16 | **57** | DRIFTED +41 |
| `store/edn.clj:56` `save-sidecar!` | 56 | **54** | DRIFTED −2 |
| `store/edn.clj:68` `restore-sidecar` | 68 | **67** | DRIFTED −1 |
| `cosmos.clj:241` `link` · `:266` `backlinks-of` · `:143` `spans-of` | exact | exact | **OK** |
| `transport/auth.clj:97` `assert-bind-allowed!` | exact | exact | **OK** |
| `authority.clj:70` `transport-mismatch` | exact | exact | **OK** |
| `authority.clj:232` `gate-exempt-tools` | exact | exact | **OK** |

**12 of 18 drifted in 82 minutes; all 12 still classify IN-RANGE.** The map gate would pass every
one of them, because every target line still exists.

The cause is legible in the same window: `mcp.clj` went **2,412 → 2,487 lines** (+75) across
`a9cd804`, `a6ad800`, `d1bc03c`, and `cosmoscli.clj` went **608 → 996** (+388) in the CLI
extraction. Drift is **not** a slow tide: it is a step function applied per refactor, and the
documents nearest the refactor take the full step. `v-persist`'s +384 is the whole extraction;
the +33s in `mcp.clj` are three insertions above the anchor.

**3. A class this note has not previously isolated: GATE-HEALED drift.** §12.6 recorded
`mcp.clj:2462` (6 sites, all in this note) as OUT-OF-RANGE against a 2,422-line file. `mcp.clj`
then grew to 2,487 and **all six now classify IN-RANGE** — while line 2462 is
`;; background drain; request-time budgeted fills stay the fallback`, an env-map comment. The
citation did not get better; the file got longer. A gate that only asks "does the line exist"
can therefore report a citation as FIXED with no edit to the citation at all. **This is the
strongest single argument in this note against trusting a mechanical class as status.**

**4. One out-of-range site is NOT rot.** `review-2026-10-18-eof-and-install.md:81` carries
`mcp.clj:2713`, and the same sentence says it is "annotated in place as verbatim evidence, not a
citation". It is a quoted compiler diagnostic from a past revision, where 2,713 was a real line.
Counting it as rot would be a false positive — the mechanical class cannot tell a quotation from
an anchor, and a reader of the class counts must subtract it.

### 13.7 Gaps — what this run does NOT determine, and the queries tried

1. **The live corpus is NOT what this note measures.** Every number is the 13:18:45Z snapshot
   (sha256 `34557ed7…`, 12,919 pieces). The live store was mid-rebuild from 13:20Z and smaller
   (7,425,036 bytes) when this run ended. Queries tried: `stat` + `.gen` every 20 s (three reads,
   then the shrink), one census of the live path at 12:55Z, one census of the snapshot.
2. **The snapshot was taken during a write window and I cannot prove otherwise.** Its mtime was
   10 minutes old and census/boot agreed, which is the best available evidence — but F33's
   `--rebuild` is not atomic, and "stable for 10 minutes" is not "complete".
3. **Content agreement for the other 1,430 in-range sites is NOT established.** Hand-verified:
   1 `koine.clj` anchor + 18 review-doc anchors + 6 cosmos/auth/authority anchors = 25. The
   automated symbol screen was not attempted (§6 rejected it on measurement).
4. **The 88 ambiguous sites are still unresolved.** Mostly `koine.clj` (two files bear that name:
   `knowledgebase/koine.clj` 527 lines and `store/koine.clj` 238). Resolving them needs the
   surrounding prose, which this run did not attempt.
5. **17-ish markdown files are still invisible to the graph.** The pinned tree holds **97**
   `*.md`; the graph binds 61 kb-docs + 20 EpicIntel. I did not compute the exact set difference
   this run — the number moved (90 → 94 → 97) and a per-file claim would need its own call.
   Queries tried: `git archive e5e4989 | tar -x` then `find … -name '*.md' | wc -l`.
6. **Still no surface query lists citations.** `kb_search`/`kb_ask` find a document by content; no
   `kb_*` tool counts or filters `file:line`. The count is arithmetic over rendered payloads.
7. **The census-vs-boot reconciliation is still unexplained**, though this run saw them agree for
   the first time (12,919/146/144 both ways). One agreement is not a fixed rule.
