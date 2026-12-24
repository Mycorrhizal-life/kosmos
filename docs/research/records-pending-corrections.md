# Records pass — corrections outstanding after the arrangement-address change

**Handover for whoever owns `docs/MCP.md`, `docs/ARCHITECTURE.md` and `docs/ROADMAP.md`.**
Written by the session that landed the change, 2026-10-16. Everything below is a **stale
statement about live behaviour**, made stale by commit **`e602953`** ("ref: the arrangement
address commits to its PARENT, not to the lineage root"), unless noted otherwise.

The rule that changed, in one line: an arrangement's address is
`sha256("arrangement|<parent-topos>|<canonical sequence joined by |>")` — the **parent** the
arrangement was made from, not the lineage **root**. A first composition passes the origin, so
depth-1 documents keep exactly the address they had; an edition passes the arrangement it was
edited from. Computing an address is O(1) and no write or verification path walks any more.
Full argument, measurements and consequences: `document-content-relations.md` §13.

Line numbers are as of the writing; **re-find by the quoted text**, because the files are being
edited in other trees and the numbers will drift.

---

## Status — the Phase C pass (2026-10-17)

**Read this before the entries: most of this file was ALREADY APPLIED when the pass began**, so
what follows is a record of what the pass found, not a work list. Every state below is the
result of re-reading the named file on 2026-10-17 and re-finding its quoted text (the file's own
warning — the numbers drift — held: the entries' own line anchors pointed at the right places,
but the text had already been replaced).

|Entry|State as re-read 2026-10-17|Evidence|
|---|---|---|
|1. `docs/MCP.md` lineage row|**already applied** — the row reads "revised 2026-10-16, `document-content-relations.md` §13 … derived from the PARENT it was edited from", with the bounded-walk sentence kept|`docs/MCP.md:220`|
|2. `docs/MCP.md` `kb_compose` row|**already applied**, including both follow-ons ("two identical sequences composed from two DIFFERENT parents are TWO arrangements"; "editing back to a held sequence finds it … from the SAME parent")|`docs/MCP.md:242`|
|3. `docs/ARCHITECTURE.md` line 107|**already applied** — `sha256("arrangement|<parent>|<sequence joined by |>")`, committing to the arrangement it was edited from|`docs/ARCHITECTURE.md:105-108`|
|4. `docs/ROADMAP.md` lines 422/482 (dated arcs)|**already applied** — both arcs carry the appended NOTE; they remain dated records, annotated not rewritten|`docs/ROADMAP.md:412-430`, `:478-495`|
|7. `docs/MCP.md` `kb_syntagma_render` row (F6, `6ec6b0f`)|**already applied** — the row names the extent view and the byte-for-byte agreement with `kb_cite`|`docs/MCP.md:223`|
|8. `docs/MCP.md` `kb_adopt_latest` row (`6ec6b0f`)|**already applied** — the extent re-pin and `{:extent-not-in-adopted-edition …}` refusal are in the row|`docs/MCP.md:244`|
|10. `docs/MCP.md` `kb_share` row (`887f42d`)|**APPLIED IN THIS PASS** — it was genuinely missing. Added the closure sentence; verified against `demiourgia/reachable`, which walks `:links-fwd`, the derived children index, methexis/span sources, a `:syntagma`'s `:sequence` and a piece's `:edition-of`|`docs/MCP.md:246`; `demiourgia.clj:201-242`|
|11. render row — `depth`/`max_bytes`/`:render-omitted`|**already applied**|`docs/MCP.md:223`|
|11. `kb_spans` row — `:holder-docs`|**already applied** (landed with the contract itself, `84bc3f4`)|`docs/MCP.md:217`|
|11. the `:not-granted` refusal|**APPLIED IN THIS PASS** — the same-string and self-escalation clauses were missing. Added; verified against `grant/check`, where `:requester` and `:required.payload.grantee` are both `(some-> requester name)`, and confirmed LIVE through the CLI (exit 3, `"anonymous"` in both slots, `:required` a pasteable piece)|`docs/MCP.md:158-167`; `grant.clj:249-275`|
|11. `kb_embed`/`kb_persist` ungated by design|**already applied** — and the exemption list moved with the Phase A extraction: `gate-exempt-tools` now lives in `knowledgebase.authority`, not `mcp.clj`|`docs/MCP.md:68-72`; `authority.clj:232-244`|
|9. `docs/research/cosmos-surface-probes.md`|**not touched** — the prober's file, and its own v3 record already carries the resolutions (F13 prose, F17 remedy, F18 exemption, the render bound)|`cdf3a4f`, `bdfff89`|
|5. `span.clj` F22 / 6. `rekey_legacy_tiers.clj` F23|**not touched** — `src/` and a driver header, explicitly "not mine to apply"|below|

### The `TBD` this file asked for, resolved

§11's header said "ask the maintainer for the hash beside this file's siblings". The commit is
**`c89b8ff`** — *"gate: one identity type, an honest exemption list, followable holders, a
bounded render"* (F13's render bound, F17's remedy, F18's exemption list). The other rows landed
with their own commits: **`84bc3f4`** (`kb_spans` `:holder-docs`), **`b08d391`** (F22's
truncation flag), **`5a05933`**/**`128e6f3`** (the `docs/MCP.md` and skill rows).

### Findings this pass owes the reader

1. **Eight of the eleven entries were already applied when the pass began**, and nothing in the
   file said so — the handover read as a live work list for work other sessions had already
   finished. This status block is the fix, and the general rule is the repo's own: a handover
   needs a status line per entry, not just the entry.
2. **The `AGENTS.md` convention amendment (Phase C's step 2) is handed over, not applied** — and
   `cli-design.md` §11 Q1 argues it is unnecessary: because the CLI reaches the gate through
   `mcp/handle-line`, the existing sentence *"Every cosmos mutation travels over MCP"* remains
   literally true of its one mutating verb. The paste-ready line, for whoever owns the file, is
   in the Phase C report.
3. **`usertest/SUGGESTIONS.md`'s I14 needs no edit** (`cli-design.md` §11 Q1, second note): its
   settled wording already states the convention, and the shipped route keeps it correct.

---

## 1. `docs/MCP.md` — the `kb_ekdosis_lineage` row (was line 215)

**Old (the sentence that is now wrong):**

> **The addressing rule (2026-10-16):** a document has ONE piece at its STABLE address (the
> ORIGIN, derived from maker+title) and each distinct arrangement is a piece at its own
> ARRANGEMENT address, derived from the origin plus that piece's own `:sequence` — so a cosmos
> holding an edition passes `store/verify-cosmos!` (before the fix the oracle derived the stable
> address for every `:syntagma` and an edition was a piece the boot boundary refused). The
> ancestor walk that finds the origin is bounded (1000 hops, the SAME bound the lineage reads
> use — one rule, so the two can never disagree)…

**New:**

> **The addressing rule (revised 2026-10-16, `document-content-relations.md` §13):** a document
> has ONE piece at its STABLE address (the ORIGIN, derived from maker+title) and each distinct
> arrangement is a piece at its own ARRANGEMENT address, derived from the PARENT it was edited
> from plus its own `:sequence` — `sha256("arrangement|<parent-topos>|<sequence joined by |>")`,
> Git-style (a commit id commits to its parent's id plus its tree). A first composition passes
> the origin, so depth-1 addresses are unchanged; an edition passes the arrangement being edited
> (`:edition-of`). Computing an address is O(1): **no write or verification path walks to the
> root any more**, so an edition whose parent is missing still verifies its own address, while
> the LINEAGE READS below keep their bounded walk and report `:truncated` honestly.

The rest of that row (the lineage reads, the 1000-hop read bound) stays true and should stay.

## 2. `docs/MCP.md` — the `kb_compose` row (was line 237)

**Old:**

> Each EDITION is a piece at its own arrangement address, derived from that origin plus its own
> sequence — which is exactly what `dispatch/topos-of` now derives, so the write path and the
> boot boundary agree: composing a sequence the document already holds is idempotent (same
> address, cosmos value unchanged); composing a DIFFERENT one is an edit and is **refused
> without `edition_of`**…

**New:**

> Each EDITION is a piece at its own arrangement address, derived from the PARENT it is composed
> from (`edition_of`; the origin for a first composition) plus its own sequence —
> `sha256("arrangement|<parent-topos>|<sequence joined by |>")` — which is exactly what
> `dispatch/topos-of` derives, so the write path and the boot boundary agree: composing a
> sequence **the same parent** already holds is idempotent (same address, cosmos value
> unchanged); composing a DIFFERENT one is an edit and is **refused without `edition_of`**…
> Two identical sequences composed from two different parents are TWO arrangements, both
> citable.

Also worth one clause wherever that row lists consequences: "editing back to a held sequence
finds it" now means "…finds it when edited from the **same parent**".

## 3. `docs/ARCHITECTURE.md` — line 107

**Old (lines 106-108):**

> An edit mints an ARRANGEMENT-addressed edition —
> `sha256("arrangement|<origin>|<sequence joined by |>")` — hanging off its origin in the
> ekdosis tree, and the origin keeps rendering its own sequence;

**New:**

> An edit mints an ARRANGEMENT-addressed edition —
> `sha256("arrangement|<parent>|<sequence joined by |>")`, committing to the arrangement it was
> edited from (the origin, for a first composition) — and the origin keeps rendering its own
> sequence;

## 4. `docs/ROADMAP.md` — lines 422 and 482 (DATED arc records)

Both are records of the S-arc as it landed, quoting
`sha256("arrangement|<origin-topos>|<canonical sequence joined by |>")`. They are history and
the line numbers above them are dated, so annotating rather than rewriting is the honest move —
for each, one appended sentence:

> **NOTE 2026-10-16:** the arrangement address is parent-relative now
> (`sha256("arrangement|<parent>|<sequence joined by |>")`); see
> `document-content-relations.md` §13.

---

## 7. `docs/MCP.md` — the `kb_syntagma_render` row (F6's fix, commit `6ec6b0f`)

Commit that made it wrong: the render fix that closed F6 (`6ec6b0f`). **Old tail of the row:**

> full render resolving every ref, methexeis included. Default rows are exactly `{:ref :piece}`;
> pass `include_editions=true` …

**New tail:**

> full render resolving every ref, methexeis included. Default rows are exactly `{:ref :piece}`,
> and **the row's `:piece` is exactly what its `:ref` names**: the whole source piece for a
> whole-piece participation, and for an EXTENT participation the extent itself — a span view
> `{:kind :span :source … :off … :len …}` whose render is the source's VISIBLE bytes, byte-for-byte
> what `kb_cite` quotes for the same participation (F6 fixed the two surfaces disagreeing); pass
> `include_editions=true` …

## 8. `docs/MCP.md` — the `kb_adopt_latest` row (its extent case)

Commit that made it wrong: `6ec6b0f`. **Add to the row** (it currently says only that the target
must descend from the current ref):

> When the position holds an EXTENT participation, the re-pin keeps the SAME extent, validated in
> the adopted edition's visible text; an extent that edition does not have is refused with
> `{:extent-not-in-adopted-edition {:source … :off … :len … :from-ref …}}` and nothing is written.

## 9. `docs/research/cosmos-surface-probes.md` — F6 is FIXED (the prober's file, theirs to mark)

F6's finding stands as written; it now needs its resolution line: the render of a partial
participation is the extent (`dispatch/render :methexis` + `syntagma/render-ref`), the render row
for an extent is the span view above, and the sibling it prompted in `kb_adopt_latest` is fixed
too (memo §14). Suggested sentence: **"RESOLVED 2026-10-16 (`6ec6b0f`): render and `kb_cite` now
agree byte-for-byte on an extent participation; `kb_adopt_latest` preserves the extent and refuses
an extent the adopted edition lacks. See `document-content-relations.md` §14."**

---

## 10. `docs/MCP.md` — the `kb_share` row (the export closure, `887f42d`)

Commit that made it wrong: `887f42d`, the export-closure fix of the same session as §7-9 (reasoning in the
memo §15). **Add to the row:**

> `root` selects the subgraph to emit, and the closure follows the references an entry AUTHORED —
> out-links, the derived children index, methexis/span sources, a `:syntagma`'s `:sequence` members
> and a piece's `:edition-of` — so **every reference the artifact carries resolves inside it**. A
> share rooted at an EDITION therefore carries the document it belongs to (its ancestors, and their
> other editions with them); a GLOBAL reference is dropped as before, and is the one declared
> unexportable case.

---

## 11. `docs/MCP.md` — the render row and the spans row after F13/F17/F18 (commit `c89b8ff`)

Commit that made it wrong: `c89b8ff` — *"gate: one identity type, an honest exemption list,
followable holders, a bounded render"* (the `TBD` this file originally carried; the sibling
rows landed with `84bc3f4` / `b08d391` / `5a05933`).

- **`kb_syntagma_render` row**: the arguments gain optional `depth` (default 4) and `max_bytes`
  (default 1 MiB of expansion), and the row's text should say: "a nested document expands under
  `:rendered` only to `depth` and within `max_bytes`; a member that did not expand carries
  `:render-omitted` = `cycle|depth|size` — render that member on its own to see it. An extent
  member carries the relation's real `:kind` plus `:span`/`:text`."
- **`kb_spans` row**: rows also carry `:holder-docs` — the holder's topos, its `:title` and the
  source record's `:uri` — so a reader can follow each holder. `:holders` keeps its meaning.
- **The `:not-granted` refusal** (wherever the gate is documented): `:requester` and
  `:required.payload.grantee` are the SAME STRING (`"anonymous"` on the dev path), and minting the
  printed record holds the next identical call. The remedy is for whoever holds `:write`; a denied
  caller cannot self-escalate (its own `kb_admit` needs `:write`), by design.
- **`kb_embed` / `kb_persist`** are ungated BY DESIGN (`gate-exempt-tools` in `mcp.clj`): they
  mutate derived/served state, never content.

---

## 12. `AGENTS.md` and `docs/UAT_RUNBOOK.md` — the five drifted `koine.clj` anchors (verified against HEAD)

Handed over rather than edited (neither file is mine). I re-verified all five myself against HEAD —
the recovered table's rows were a work list, not evidence, and **one of its corrections had itself
rotted** (`default-budgets` is at 223 now, not the 228 the table said), which is the strongest
argument for the rule below. The rule (`cosmoscli-plan.md` amendment 6): cite the SYMBOL where the
thing exists; a range that must be named gets an `as of koine.clj @ <rev>` label.

| file:line | old | new | verified at HEAD with |
|---|---|---|---|
| `AGENTS.md:2585`, `UAT_RUNBOOK.md:462` | `` the FETCH branch of `visit` (`koine.clj:320-333`) `` | ``the FETCH branch of `visit` (`koine.clj`'s `visit`, `fetch` handler)`` | `grep -n ``(defn- visit`` koine.clj` → 348; the fetch step is the `(fetch handler topos)` branch at 381 |
| `AGENTS.md:2586`, `UAT_RUNBOOK.md:463` | ``(`koine.clj:300-305`)`` | ``(`koine.clj`'s `piece-pointer-refs`)`` | `grep -n ``(defn- piece-pointer-refs`` koine.clj` → 298 (body to 304) |
| same line | ``(`koine.clj:306-310`)`` | ``(`koine.clj`'s `followable-refs`)`` | `grep -n ``(defn- followable-refs`` koine.clj` → 306 (306-311) |
| `AGENTS.md:2601`, `UAT_RUNBOOK.md:481` | ``(`koine.clj:205`)`` | ``(`koine.clj`'s `default-budgets`)`` | `grep -n ``(def default-budgets`` koine.clj` → 223 (the table said 228; that correction had rotted too) |
| `AGENTS.md:2603`, `UAT_RUNBOOK.md:483` and `:486` | ``(`koine.clj:313`)`` twice | ``(`koine.clj`'s `budget-exceeded`, from `visit`'s budget guard)`` | line 313 is now inside `followable-refs`; the wall abort is `budget-exceeded` (255) called by `visit`'s guard (377-378) |

`koine.clj` itself cites no ranges (checked: `grep -c 'koine.clj:' koine.clj` → 0), and it now
carries the rule and the file's own history at the top of its ns docstring: cite symbols; the
ranges have cost two passes.

**NOTE 2026-10-17 — this section's EVIDENCE column is the drift; its PRESCRIPTION is not.** Every
`grep -n` number in the table above was taken at `fac9e0f^`, and **all five are +7 from
`fac9e0f` on** — `fac9e0f` (author TcdUqkZZZ, not this seat's commit) added 7 lines at the top of
`koine.clj`'s ns docstring, taking the file from 511 to 518 lines
(`git show <rev>:src/clojure/knowledgebase/koine.clj | wc -l`). Re-measured at HEAD, which is
byte-identical to the pinned archive `61b2ed2` for that file (`diff` clean):

| symbol | as written above | at `fac9e0f` / HEAD |
|---|---|---|
| `(defn- visit` | 348 | **355**, and the `(fetch handler topos)` step at **388** |
| `(defn- piece-pointer-refs` | 298 | **305** |
| `(defn- followable-refs` | 306 | **313** |
| `(def default-budgets` | 223 | **230** — so the sentence above ("223 now, not the 228 the table said") is itself the THIRD instance of the class it is arguing for |
| `(defn- budget-exceeded` | 255 | **262**, the wall abort call at **382**, and the fetches guard at **384** (not 377-378) |

**Only the evidence moved, which is the whole point of the prescription column**: it already says
cite the SYMBOL, so nothing a reader is told to do changes. In one line: *this section's evidence
column was verified at `fac9e0f^` and is +7 at `fac9e0f` and at every HEAD since.* The
measurements are `research-cosmos-researcher@knowledgebase`'s (its note §5.1,
`docs/research/citation-rot-from-the-graph.md`, `c0c2ff1`), re-verified against the current blob
before being written down here.

---

## 13. `docs/MCP.md` — the bad-address vocabulary (wire-visible; wording for you to apply)

Commit that made it wrong: the bad-address contract of 2026-10-17 (memo §17). This CHANGES two
existing causes, so per the standing rule the wording is handed over rather than edited.

- **`kb_cite` and `kb_similar`** used `{:unknown-topos <topos>}` for everything. They now answer
  `{:bad-topos <value>}` for a malformed address and `{:not-found <topos>}` for a well-formed one
  with no piece — the same two rows every other read uses. A client keying on `unknown-topos` MUST
  re-key.
- **`kb_methexis_resolve`** used `{:not-methexis-or-not-found <topos>}`; it now says
  `{:not-found <topos>}` when nothing is admitted there and `{:not-methexis <topos>}` when the
  piece exists but is not a relation.
- **`kb_syntagma_render`, `kb_links_from`, `kb_spans`, `kb_ekdosis_lineage`,
  `kb_ekdosis_alternatives`** used to answer an ABSENT address with `isError false` and an empty
  vector — `kb_syntagma_render` with `{"result": []}`, an empty document. They now refuse with
  `{:not-found <topos>}`.
- **`kb_links_backlinks`** is deliberately unchanged in this respect and should be documented as
  the exception: it refuses a malformed ref (`{:bad-topos}`) but answers for an absent one, because
  "who points AT this address" is a real question even when nothing is admitted there.

---

## Also outstanding (not mine to apply)

## 5. `src/clojure/knowledgebase/span.clj` — F22, **FIXED** in the same commit as this file

Its ns docstring declared the span identity recipe as text-in-recipe. Before → after:

- **before:** `Identity recipe (text-in-recipe): sha256 of "span|<source>|<off>|<len>|<span-text>".`
- **after:** a paragraph stating the recipe is `sha256("span|<source>|<off>|<len>")`, why `<text>`
  was dropped (RULED §10.5 Q1), that an extent is an ADDRESS validated at mint time, and that
  exactly ONE path still materializes one — the link path.

Made wrong by **`ead9715`**, not `e602953`.

## 6. `scripts/rekey_legacy_tiers.clj` — F23, **ANSWERED IN ITS OWN HEADER**

Its header now states why it is safe about `:edition-of`: `remap-piece` re-keys the field and
`check-refs!` pins it as a reference site, the oracle reads `:edition-of` off the piece so no
fixpoint step is needed, and a pre-`e602953` store's edition would make `dest!` THROW rather than
mis-remap silently. Zero real stores hold an edition (§13), so the path is idle in practice.

---

## Status — the records seat's pass (2026-10-17)

Seat `workstreams-records@knowledgebase`, base `73c1dc0`. Composition of the store this pass read
figures from, per the derived-number rule (one line, as `scripts/kb_census.clj` prints it):

    CENSUS base=73c1dc0 pieces=9018 syntagmata=128 sources=122 {:code 54, :epicintel 20, :kb-docs 48} grants=0

(`target/kb-dogfood/cosmos.edn`, 8,558,691 bytes, mtime 2026-10-17 10:47:53.)

**§12 IS APPLIED.** All five `koine.clj` ranges are gone from `AGENTS.md` and `docs/UAT_RUNBOOK.md`;
each now CITES THE SYMBOL — the prescription §12's own NOTE says is unchanged (`fac9e0f`'s +7 moved
the EVIDENCE column, not the prescription):

| symbol (at HEAD) | where the anchor now is |
|---|---|
| `visit` (its `fetch` handler; defn 355, fetch step 388) | `AGENTS.md:2624`, `docs/UAT_RUNBOOK.md:461` |
| `piece-pointer-refs` (305) | `AGENTS.md:2626`, `docs/UAT_RUNBOOK.md:463` |
| `followable-refs` (313) | `AGENTS.md:2626`, `docs/UAT_RUNBOOK.md:463` |
| `default-budgets` (230) | `AGENTS.md:2641`, `docs/UAT_RUNBOOK.md:481` |
| `budget-exceeded` (262; the wall abort call at 382) | `AGENTS.md:2643`, `docs/UAT_RUNBOOK.md:483`, `:486` |

Re-verified at HEAD (`diff` clean against the pinned archive `61b2ed2` for that file):
`(defn- visit` 355, the `(fetch handler topos)` step 388, `(defn- piece-pointer-refs` 305,
`(defn- followable-refs` 313, `(def default-budgets` 230, `(defn- budget-exceeded` 262.

**§13 (`docs/MCP.md`'s bad-address vocabulary) was ALREADY APPLIED** when this pass began —
`docs/MCP.md:213-230` (the two rows, the retired causes) and `:239` (the `kb_links_backlinks`
exception) — verified by reading; no edit needed.

**§5/§6/§9 stay as they are** (span.clj fixed, rekey header answered, the prober's file not ours),
and **the `AGENTS.md` convention amendment stays DECLINED** per `cli-design.md` §11 Q1 (the CLI
reaches the gate through `mcp/handle-line`, so the existing sentence is literally true).

**THE SWEEP FOUND MORE ROT THAN §12 LISTED — the same class, different files.** The warning "a
pass is not a fix" held a third time: `koine.clj` was not the only file whose anchors had moved.
Every `file:line` citation in `AGENTS.md`, `docs/MCP.md`, `docs/ROADMAP.md`,
`docs/ARCHITECTURE.md` (none) and `docs/UAT_RUNBOOK.md` was re-read against HEAD, and these were
found STALE (the named symbol is NOT inside the cited range) and CORRECTED (symbol citation, or a
re-pointed range) — each row names the symbol's line at HEAD:

| file | stale anchor | corrected to | symbol @HEAD |
|---|---|---|---|
| `AGENTS.md:2390` | `koine.clj:131-137` | ``koine.clj``'s `check-link-trust` | 161 |
| `AGENTS.md:1200`, `:3275` | `mcp.clj:467` (×2) | ``mcp.clj``'s `ensure-ann!` | 608 |
| `AGENTS.md:1246` | `demiourgia.clj:222` | `demiourgia/admit-hyle` (symbol named inline) | 249 |
| `AGENTS.md:2278` | `cosmos.clj:63-69` | ``cosmos.clj``'s `migrate-koine`, which `normalize-cosmos` calls | 62 |
| `AGENTS.md:2278` | `cosmos.clj:125-128` | `merge-cosmoi` (symbol named inline) | 202 |
| `AGENTS.md:2470` | `demiourgia.clj:322-332` | `demiourgia/tie-syndesmos` (named inline) | 333 |
| `AGENTS.md:2472` | `mcp.clj:1454-1457` | ``mcp.clj``'s `call-resolve-tool` | 1633 |
| `AGENTS.md:2476` | `mcp/ledger-row`, `mcp.clj:1084-1094` | `store.session/ledger-row` (ns AND line were both wrong) | session.clj:202 |
| `AGENTS.md:2478` | `mcp.clj:2040-2061` | ``mcp.clj``'s `build-state` ledger replay | 2208 |
| `AGENTS.md:2522` | `mcp.clj:1762-1763` | ``mcp.clj``'s `effective-actor` | 1774 |
| `AGENTS.md:2629` | `mcp.clj:1473-1539` | ``mcp.clj``'s `resolve-koine-link-arguments` | 1688 |
| `AGENTS.md:2631` | `mcp.clj:1521-1539` | same | 1688 |
| `AGENTS.md:2642` | `mcp.clj:141-146` (budgets schema) | `mcp.clj:169` | 169 |
| `AGENTS.md:418` | `transport/ort.clj:292-308` | ``transport/ort.clj``'s `env-vars` map | 421 |
| `AGENTS.md:707` | `transport/cosmoscli.clj:340-343` | ``transport/cosmoscli.clj``'s `v-stats` | 350 |
| `AGENTS.md:3332` | `transport/http.clj:109`, `facade.clj:626` | `transport/http.clj:233`, `facade.clj:811` | `HttpServer/create` |
| `AGENTS.md:669` | `kb_curate.clj:364,367` | `:381,384` | `System/exit 2` |
| `AGENTS.md:669` | `kb_annotate_findings.clj:249` | `:253` | `System/exit 2` |
| `AGENTS.md:670` | `kb_code_ingest.clj:75` | `:74` | `System/exit 2` |
| `docs/ROADMAP.md:957` | `mcp.clj:501-503` | ``mcp.clj``'s `ensure-ann!` | 608 |
| `docs/UAT_RUNBOOK.md:468`, `:472` | `mcp.clj:1473-1539`, `:1521-1539` | ``mcp.clj``'s `resolve-koine-link-arguments` | 1688 |
| `docs/UAT_RUNBOOK.md:482` | `mcp.clj:141-146` | `mcp.clj:169` | 169 |

**DELIBERATELY NOT TOUCHED, and why.** Each is a HISTORICAL anchor that already names its revision,
or a verbatim past quote — re-pointing it would mislabel a dated statement as present-tense (the
rule this file's own §"A citation names its tree" states): `AGENTS.md:684`'s `mcp.clj:297` (labelled
"as of `98c6f1d`'s parent"), and the two `knowledgebase/mcp.clj:670` compiler-message quotes
(`AGENTS.md:617`, `:1473`). LEFT because the named symbol IS inside the cited range (re-read at
HEAD, first line matched): `grant.clj:297-331` (`minting-refusal` 312), `grant.clj:273-296`
(`authority-chain` 282), `identity.clj:110-115`/`:400-409`, `store/enfilade.clj:194-215`/`:334`,
`dispatch.clj:25-33`/`:36-46`/`:48-70`, `cosmos.clj:27`/`:72-110`/`:86-100`/`:307`/`:357`,
`types/adoption.clj:49`, `types/url.clj:14`, `store.clj:24-52`, `store/metadata.clj:42`,
`anagnosis.clj:44-45`, `syntagma.clj:23-28`/`:30-36`, `demiourgia.clj:55-66`/`:77-88`/`:156-197`,
`koine/ranking.clj:157`, `auth.clj:104-105`, `store/principals.clj:31`, `transport/ort.clj:326-362`,
`docs/MCP.md`'s `demiourgia.clj:55-66`, `facade.clj:475-482`/`:621-628`,
`mcp.clj:397`/`:612-658`/`:631`/`:654`/`:297-315`/`:323-325`, `transport/cosmoscli.clj`'s
`store/koine.clj:65`/`store/edn.clj:23-26`/`mcp_test.clj:1776` rows. `docs/ARCHITECTURE.md` carries
no `file:line` citation at all (checked).

**ONE FINDING THIS PASS OWES THAT IS NOT THE RECORD'S.** The census invocation the seat convention
hands out fails in an OMP seat with `error: command not found: clojure`, because the seat's `HOME` is
`~/.openrig/state/omp/<session>` and the convention's `export PATH=$PATH:~/tools/clojure/bin` resolves
under THAT home; the absolute path (`/home/example/tools/clojure/bin`) works. It was queued to
the integrator (`qitem-20261017110216-32e61e324ee0fdb9`) and PARTIALLY fixed mid-pass by `59289fc`,
which corrected the ARGUMENT form in `rig-integration.md:1953` (`-- --quiet` →
`((resolve 'kb-census/-main) "--quiet")`); **the PATH/`HOME` half is NOT fixed**, and that is the half
that bit this seat. Recorded here only because a record pass is where a reader would look.

**A CORRECTION TO THIS PASS'S OWN COMMIT MESSAGE — content unaffected.** `048fa95`'s last paragraph
says 8 trailing blank lines present in the working tree "ride along" in `AGENTS.md`. They did NOT: an
external writer (a rig managed-region pass) rewrote the file between the read and the `git add`, so
`AGENTS.md` at `048fa95` has the same line count as at `73c1dc0` (3,894) and the committed diff
touches only the citation lines. The message is LEFT as written (the never-amend rule); this line is
the correction. The content claim that message accompanies — the citation refresh — is unaffected.

---

## Status — the CLI Phase C docs pass (2026-10-18)

Seat `workstreams-cli-phase-c@knowledgebase`, base `ed8306b`. Every state below is a re-read of
the named file at that revision, and every CLI claim was exercised live rather than checked
against prose. Composition of the store the live runs read, in the census form (with the size and
mtime the seat convention asks for beside it):

    CENSUS base=ed8306b pieces=11866 syntagmata=146 sources=135 {:code 58, :epicintel 20, :external 3, :kb-docs 54} grants=0

(`target/kb-dogfood/cosmos.edn`, 11,586,524 bytes, mtime 2026-10-18 12:13:15; `grants=0` is the
non-hazard reading this pass needed.)

**Three of the plan's Task C1 items (`docs/research/cosmoscli-plan.md:845-871`) were ALREADY
LANDED in `83c861a` when this pass began, and the fourth (`usertest/SUGGESTIONS.md`) cannot be
committed at all** — so this block is a status, not a work list, plus one finding about the plan
itself. `83c861a`'s tree carries exactly `docs/GLOSSARY.md`, `docs/cosmoscli.md`,
`docs/research/cli-design.md`, `docs/research/cosmoscli-plan.md`.

|C1 item|State as re-read 2026-10-18|Evidence|
|---|---|---|
|1. `docs/GLOSSARY.md` — Cosmos-row disambiguation; Pantokrator beside Prosopon|**already applied**|`docs/GLOSSARY.md:15` (the row), `:320` (the entry, with the mandatory "NOT a new `Prosopon` kind" clause)|
|2. `AGENTS.md` — the convention rewrite|**not applied, and not owed.** `cli-design.md` §11 Q1 DECIDES it is moot: the CLI reaches the gate through `mcp/handle-line`, so "Every cosmos mutation travels over MCP" remains literally true of its one mutating verb. The file also has another owner (and a rig managed-region writer), so it is handed over. Paste-ready line, if the owner ever wants the broader spelling: *"**Every cosmos mutation goes through the validated write surface and the durability discipline** — for drivers that is the MCP surface; for the owner's `cosmos` surface it is the shared core (`knowledgebase.authority` + `knowledgebase.store.session`), reached through `mcp/handle-line` (`1a204d7`, `4a4befe`, `499ec1d`)."*|`docs/research/cli-design.md:1007-1023`; `AGENTS.md` Process conventions item 1|
|3. `usertest/SUGGESTIONS.md` — I14|**the settled wording already exists in the LOCAL file** (Round 11's edit; `83c861a` could not have carried it — see below), but its COUNT was stale again: the settled I14 block, the response-cap line and the interoperability line all said **28 tools**, true at `kb_ask` (`94f7c4d`) and false from `d7e7b18` on, when the span/transclude collapse retired `kb_span`. **Corrected to 27 in this pass, IN THE LOCAL COPY ONLY**: `usertest/SUGGESTIONS.md` is **untracked and gitignored** (`.gitignore:17`'s `/usertest/*`, with only `*.py`/`*.sh`/`*.clj` re-included; it was untracked by the hygiene commit `0c94c0a`), so the plan's Step 3/6 pathspec cannot stage it. Staging it needs `git add -f`, which reverses a recorded hygiene decision and is the OWNER's call|`usertest/SUGGESTIONS.md:821-825`, `:852`, `:925` (working tree); live `tools/list` count **27** (`kb_transclude` present, `kb_span` absent)|
|4. `docs/cosmoscli.md` — verbs, exit codes, the profile format, the `--edn` schema, the term collision|**already applied**; verified verb-by-verb against the CLI's own registries and live. ONE measured caveat ADDED this pass: `bin/cosmos`'s PATH fix-up resolves under the INVOKING `$HOME`, so it fails where that is not the operator's (`exec: clojure: not found`)|`docs/cosmoscli.md`; `transport/cosmoscli.clj`'s `verbs` / `usage-text`|

### What was exercised live, not read

|Command|Observed|
|---|---|
|`cosmos --help`|the verb list and `exit codes: 0 ok, 1 operation failed, 2 usage, 3 gate refusal, 4 store/integrity refusal`, **exit 0** — matches the doc's verb table and its own disclaimer that `--help` wins|
|`cosmos stats --cosmos /tmp/typo-seat.edn --edn` (no such file)|exit **0**, the document on stdout, `NOTE: no store at … — serving the empty cosmos …` on stderr|
|`cosmos verify --cosmos /tmp/typo-seat.edn --edn`|exit **4**, `no-store-at-path: {:path …}`|
|`cosmos generation --cosmos target/kb-dogfood/cosmos.edn --edn`|`{:cosmos …, :generation 0, :source "….edn.gen"}`, exit 0, and no boot|
|`cosmos verify --cosmos target/kb-dogfood/cosmos.edn --edn`|`{:status :ok, :verified true, :hyle 11866}`, exit 0 — agrees with the census's `pieces=11866`|
|`cosmos config show --cosmos … --edn`|`{:principals {}, :koine {:registry-keys [], :trust {}}, :transport :stdio, :profile nil}`|
|`cosmos stats --cosmos … --edn`|`{:topos 11866, :vectors-assessed 11838, :syntagmata 146, …}` with both advertised models (Ollama's `nomic-embed-text@unpinned` and the bundled `bge-small-en-v1.5@512990a6…`)|
|`tools/list` through `mcp/handle-line`|**27** names, `kb_transclude` present, `kb_span` absent|

### Findings this pass owes the reader

1. **Three of the four Q1 amendments were already landed, and the fourth is in a file git cannot
   see.** `83c861a` carried the glossary, `docs/cosmoscli.md` and the design/plan status; the
   `usertest/SUGGESTIONS.md` item was never committable, because that file is untracked and
   ignored — which also means the plan's own `git add … usertest/SUGGESTIONS.md` line would fail.
   And the counts in it had rotted: "28 tools" was correct at Round 11 and wrong from `d7e7b18`
   on, because the collapse landed in another workstream and nothing re-read this file when it
   did. Same class as §12's lesson — a pass is not a fix — and the durable cue is that a TOOL
   COUNT is a derived number and goes stale on every catalogue change.
2. **`bin/cosmos` fails outside the operator's HOME, and now has a doc line saying so.** Measured:
   `./bin/cosmos: line 8: exec: clojure: not found`, because the wrapper exports
   `$HOME/tools/clojure/bin` and this seat's `HOME` is `~/.openrig/state/omp/<session>`. The
   records seat filed the census half of this (`qitem-20261017110216-32e61e324ee0fdb9`; the
   PATH/HOME half is NOT fixed); this pass reproduced it for the CLI launcher and documented the
   remedy in `docs/cosmoscli.md` rather than editing `bin/`.
3. **The `AGENTS.md` amendment stays DECLINED, not pending** — item 2's ruling is
   `cli-design.md` §11 Q1's, not this seat's. The paste-ready line is carried above so a future
   reader does not re-open it.

### Closing line — every Task C1 item, and the one measured defect this second pass fixed

Store composition this pass read (the census form, with size and mtime beside it):

    CENSUS base=12b3998 pieces=11903 syntagmata=141 sources=135 {:code 58, :epicintel 20, :external 3, :kb-docs 54} grants=0

(`target/kb-dogfood/cosmos.edn`, 11,634,559 bytes, mtime 2026-10-18 12:58:56; `grants=0` is the
non-hazard reading.)

- **C1 item 1 (`docs/GLOSSARY.md`)** — CLOSED in `83c861a`; re-read, nothing to re-apply.
- **C1 item 2 (`AGENTS.md`)** — **CLOSED AS HANDED OVER / DECLINED**: the paste-ready line rides
  the table above, the file is another owner's, and `cli-design.md` §11 Q1 rules the rewrite moot.
  **The director declined it on 2026-10-18 and no edit was made**, because the ruling is already IN
  the file: commit `5f13bfe` (2026-10-17, *"AGENTS.md: the CLI amendment is declined with its
  reason, and a truncated read is not a read"*) is an ancestor of HEAD and its section *"ONE
  CONVENTION WAS RE-EXAMINED WHEN THE CLI LANDED…"* states that the amendment is unnecessary and
  why — the CLI has ONE mutating verb and it reaches the gate through `mcp/handle-line`, so
  *"Every cosmos mutation travels over MCP"* stays literally true of it. Process conventions item 1
  is left untouched by design (`AGENTS.md:3189` at HEAD, re-read). Pasting the broader spelling now
  would contradict text already present. **The sentence quoted here was itself wrong about the
  ROUTE and is corrected in the follow-up below** — the decision (the rewrite is moot) stands, the
  one-line reason did not.
- **C1 item 3 (`usertest/SUGGESTIONS.md` I14)** — CLOSED with its finding: the settled wording is
  in the local copy and the file is untracked/gitignored, so no commit can carry it.
- **C1 item 4 (`docs/cosmoscli.md`)** — CLOSED in `83c861a`, and **corrected in this pass** on a
  live measurement the earlier pass's own table had left out: `cosmos config show --edn` returns
  `:cosmos` (the named store) and `:profile` as an **always-present key that is `nil`** with no
  profile — the doc said `:profile` "is present only when a profile is configured". The `stats`
  schema row now also names the payload's real keys (`:by-kind`, `:link-arcs`, `:syntagmata`, and
  `:vectors-embeddable`/`-skipped`/`-assessed` beside `:vectors-covered`/`-total`/`-truncated`).
  Also verified live this pass: `--json` emits one JSON document on stdout (`{"cosmos":…,
  "generation":0,"source":…}`, exit 0), and `stats --cosmos /tmp/<absent>.edn --edn` exits 0 with
  the documented NOTE on stderr.
- **C1 item 5 (verify)** — CLOSED: verb set, flag set and the five exit-3 causes re-read in
  `transport/cosmoscli.clj`'s `verbs` / `bool-flags` / `value-flags` / `gate-causes`; every doc
  claim that names one matches.
- **C1 item 6 (commit)** — CLOSED: `83c861a` for the four files git can see, this pass's
  correction committed separately with an explicit pathspec.

**Do not re-apply any of these.** The only open half in this block was the uncommittable
`usertest/SUGGESTIONS.md` copy, and it is a recorded hygiene decision, not an omission.

### Follow-up — the untracked copy is MIGRATED, and a false ROUTE claim is corrected (2026-10-18)

On the integrator's recommendation nothing was force-added: **I14's settled wording now has a
tracked home** in `docs/cosmoscli.md`'s "The convention this surface keeps (UAT note I14)", which
cites the local untracked copy instead of depending on it. C1 item 3 is therefore CLOSED by
migration rather than by an impossible commit.

The same pass found a **false factual claim** in the reason this file and `cli-design.md` §11 Q1
gave for declining the `AGENTS.md` amendment: *"the CLI's ONE mutating verb reaches the gate
through `mcp/handle-line`"*. Measured at HEAD `4e91156`: `transport/cosmoscli.clj`'s `v-persist`
calls `knowledgebase.store.session/barrier!` **directly**, the same function `mcp.clj`'s
`call-persist-tool` calls for `kb_persist`, and that route is gate-exempt by design
(`authority.clj`'s `gate-exempt-tools`, F18). The **decision is unchanged** — the convention
rewrite is moot because the CLI carries no content-write verbs and no content mutation bypasses
the validated surface — so only the wording was fixed, in `cli-design.md` §11 Q1. The
`AGENTS.md` sentence is **handed over**, since the file has another owner:

> Paste-ready: replace "because the CLI's ONE mutating verb reaches the gate through
> `mcp/handle-line`" with "because every CLI **tool call** reaches the gate through
> `mcp/handle-line`, and its one mutating verb, `persist`, calls the same durability barrier
> `kb_persist` calls (`knowledgebase.store.session/barrier!`, gate-exempt by design) — the CLI
> carries no content-write verbs at all".

---

## Status — the records seat's board/anchors pass (2026-10-18)

Seat `workstreams-records@knowledgebase`, base `12b3998` (HEAD after this pass's two commits:
`812d975` + the anchor commit beside it). Composition of the store this pass read figures from,
per the derived-number rule:

    CENSUS base=12b3998 pieces=11903 syntagmata=141 sources=135 {:code 58, :epicintel 20, :external 3, :kb-docs 54} grants=0

(`target/kb-dogfood/cosmos.edn`, 11,632,421 bytes, mtime 2026-10-18 12:57:35.)

**The board is now a standing working agreement** (`qitem-20261018105922-5365c8c2dce279df`,
committed `812d975`): `AGENTS.md` gains "The agent message board — a standing practice and a live
UAT of Cosmos", placed with the working agreements above the handoff sections. It cites the
pinned NETIQUETTE (member 0; topos `9aeaac27…`, taken from a response) rather than restating it,
gives the invocation measured here, fixes authorship at `<operator>/<agent>`, routes board defects
to the prober's `docs/research/board-uat.md`, and says plainly that the app is a scaffold. The
board was exercised end to end from this seat: `list` returned 8 messages and a post by
`example/records` landed at topos `3e13a590…`.

**§9.7's `AGENTS.md` half was ALREADY APPLIED when this pass began** — `cc75f74` converted the
drifted `docs/MCP.md:302-304`/`:333`/`:161` and `transport/ort.clj:326-362` anchors to headings
and symbols, and `26f20c6` tidied the resulting sentence. **One live anchor remained, and is fixed
in this pass, in the file the earlier commits did not touch:** `docs/UAT_RUNBOOK.md`'s
`MCP.md:161` now cites `docs/MCP.md`'s `kb_resolve` row (its `budgets` argument). Re-read at
HEAD: `docs/MCP.md:161` is the `:not-granted` paste text; the five budget ids are in the
`kb_resolve` row (`:250`). Also re-verified at HEAD and still correct: `docs/MCP.md:1` (the
27-tool title), `:31` (the CAS/WAL lock), `store/koine.clj:65` (the restore call),
`store/edn.clj:23-26` (the absent-store branch), `mcp.clj:169` (the `budgets` schema key). No
numeric `koine.clj` anchor remains in `AGENTS.md`, `docs/MCP.md`, `docs/ROADMAP.md`,
`docs/ARCHITECTURE.md` or `docs/UAT_RUNBOOK.md` — the five are symbol-cited.

**One correction to this file's own "LEFT because" list.** Its `transport/ort.clj:326-362` row
says it was left because "the named symbol IS inside the cited range". The citation-rot note
measured the sharper verdict: **PARTIAL** — the range does contain `(defn resolve-model-dir` at
`361`, but it ends inside that function's docstring, while the resolving body is `366-370`. The
live citation is a symbol now, so nothing a reader does changes; the status claim is tightened
here so a future pass does not cite the range as adequate.

**Findings this pass owes that are not the record's.**

1. **CORRECTED 2026-10-18 (the integrator's correction, re-tested here): the daemon is LIVE and
   the queue is NOT empty.** This block's first version read an empty `rig queue list --json` as
   "no queue on this daemon", which was the wrong reading of a point-in-time DEFAULT view.
   Re-run from this seat: the default (ACTIVE + current-rig) returns the live pending row
   `qitem-20261018105923-6d2ad680fc45b69c` (grand-supervisor → research-cosmos-researcher), and
   `--all` holds **42** rows. What IS true: **`kb-records-consistency` is not a qitem id.**
   `rig queue list --all --full` contains no such string, so `rig queue show` answers
   `qitem_not_found` because the name is SYMBOLIC — it is minted in
   `rig/agents/kb-records/agent.yaml` and `guidance/role.md`, not by the queue. The seat's real
   rows are the ten under `--all --owned`, including its founding row "The record's consistency
   seat — mission workstreams, slice KB.1.0.0.4"
   (`qitem-20261017123115-2c3ade622f737c40`, done) — all terminal before this pass began, which
   is exactly why the ACTIVE-only default showed none of them. **The durable rule: `rig queue
   list` without `--all` is a `docker ps`, not an inventory; an empty answer is evidence about the
   FILTER.** The work arrived as the board item above and was closed `done` with `812d975`
   (`handed_off_to direction-integrator@knowledgebase`), whose handoff advisory says successor
   custody is unverified. **The dead name is NOT a defect in the convention** — the queue resolves
   symbolic ids whenever a row with that name EXISTS (re-verified: `rig queue show
   kb-research-citation-rot` and `kb-cli-phase-c` both answer; `kb-records-consistency` answers
   `qitem_not_found`). Two seat definitions cited names nobody had created; the integrator fixed
   both in **`d460d4d`** (`kb-records` and `kb-corpus-layers`): each now discovers its row with
   `rig queue list --owned --json` and acts by `<qitemId>`, with the `qitem_not_found` reason
   stated inline, so the next seat cannot cite a name that was never minted.
2. **The PATH/`HOME` half of the census finding is STILL OPEN, and it now bites the board too.**
   The handed invocation (`export PATH="$HOME/tools/clojure/bin:$PATH"`, then the app) fails in
   an OMP seat because `HOME` is `~/.openrig/state/omp/<session>`: the board's default launcher
   `$HOME/openrig/bin/kb-mcp` resolves under the seat's home and `list` dies with
   `FileNotFoundError …/openrig/bin/kb-mcp`; `bin/cosmos` fails the same way with `exec: clojure:
   not found`. The measured working form is `HOME=/home/example` plus the absolute clojure
   bin path, or an explicit `KB_MCP_COMMAND`. Documented in the new `AGENTS.md` section and posted
   to the board; **not patched in the app or `bin/`**, which are not this seat's files.
3. **A board finding worth the UAT seat's attention, stated as measured:** the board's `list`
   prints content-addressed topoi with no chronological order (its own README says so), so a
   reader ordering by appearance is reading the store's iteration order, not time. Whether that
   is a defect or a documented limit is the UAT seat's call.

## Status — the CLI Phase C re-verification (2026-10-18, base `a9cd804`)

Seat `workstreams-cli-phase-c@knowledgebase`, re-verifying the Phase C block above at HEAD and
closing the one live statement it left behind. Composition of the store the readings below were
taken against, in the census form with the size and mtime beside it:

    CENSUS base=a9cd804 pieces=11911 syntagmata=143 sources=135 {:code 58, :epicintel 20, :external 3, :kb-docs 54} grants=0

(`target/kb-dogfood/cosmos.edn`, 11,639,497 bytes, mtime 2026-10-18 13:33:49; `grants=0` is the
non-hazard reading.)

|C1 item|State as re-read at `a9cd804`|Evidence|
|---|---|---|
|1. `docs/GLOSSARY.md` — Cosmos-row disambiguation; Pantokrator|**CLOSED, nothing to re-apply**|`docs/GLOSSARY.md:15`, `:320`|
|2. `AGENTS.md` — the convention rewrite|**CLOSED AS DECLINED** — the file itself now carries the ruling AND the corrected route; no handover remains|`AGENTS.md`'s "ONE CONVENTION WAS RE-EXAMINED WHEN THE CLI LANDED…" section|
|3. `usertest/SUGGESTIONS.md` — I14|**CLOSED by migration** — the settled wording has a tracked home; the file is untracked and gitignored (`git ls-files` refuses it; `.gitignore:17-21`), so no commit can carry it|`docs/cosmoscli.md:54-70`|
|4. `docs/cosmoscli.md` — verbs, exit codes, profile, `--edn` schema|**CLOSED**|the file; `transport/cosmoscli.clj`'s `verbs` (12 entries, no content-write verb)|
|5. verify|**CLOSED, re-run** — every doc claim naming a verb, flag or exit cause matches the registries|`transport/cosmoscli.clj`, `:536-547` (verbs); `authority.clj`'s `gate-exempt-tools` (exemptions)|

### The one statement this pass corrected

The block above and `docs/research/cli-design.md` §11 Q1 already record that `persist` does NOT
reach the gate — but **this plan's own status header still carried the falsified ROUTE**:
"the CLI reaches the gate through `mcp/handle-line` — so the old sentence stays literally true".
Re-read at `a9cd804` and corrected against source:

- `transport/cosmoscli.clj`'s `v-persist` calls `knowledgebase.store.session/barrier!` directly
  (`:504`) — the same function `mcp.clj`'s `call-persist-tool` calls (`:1538`);
- that route is gate-exempt by design — `authority.clj`'s `gate-exempt-tools` names `kb_persist`
  (`:232-244`, F18);
- the CLI's verb set carries **no content-write verb** (`transport/cosmoscli.clj:536-547`:
  verify, stats, generation, config, get, page, cite, render, search, ask, persist, serve).

So the DECISION (the `AGENTS.md` rewrite is moot) stands and the CLI still content-mutates
nothing; only the route wording was wrong — the same correction `ee97d5d` made in
`cli-design.md` §11 Q1, which the plan header had missed. The corrected header names its
revision; a present-tense reader should re-read the SYMBOLS, not the line.

**Do not re-apply any of the five C1 items.** The only text this pass changed is the plan header's
route sentence. Not touched, by design: `docs/DOGFOOD.md` (modified in the working tree by another
session), `scripts/kb_currency.clj` (untracked, another slice), `usertest/SUGGESTIONS.md` (see
item 3).

---

## Status — the records seat's orientation pass (2026-10-18, base `e5e4989`)

Seat `workstreams-records@knowledgebase`. Composition of the store this pass read figures from,
in the census form, with the stored bytes and mtime beside it (the seat convention's request):

    CENSUS base=e5e4989 pieces=12463 syntagmata=146 sources=138 {:code 58, :epicintel 20, :external 3, :kb-docs 57} grants=0

(`target/kb-dogfood/cosmos.edn`, 12,111,819 bytes, mtime 2026-10-18 14:37:05; `grants=0` is the
non-hazard reading.)

**What this pass found stale, and each correction's cause.** All six are `AGENTS.md`'s
ORIENTATION — the file is the index a reader trusts, and three commits since the last records pass
(`12b3998`/`a9cd804`) added surface it did not name. Symbol-cited where the thing exists:

| stale statement | made stale by | corrected to | verified against |
|---|---|---|---|
| the orientation had NO bullet for `store.vectier` | `a6ad800` (the central binary tier is wired) | a new bullet: the seam, the two implementations, `vectier/default-root`'s selection chain, the MEMORY-tier default for a boot given no root, and the format-3 sidecar (`store.session/persist-sidecar!` derives it from `vectier/durable?`) | `store/vectier.clj` (ns docstring, `default-root`); `store/session.clj:89-114`; `mcp.clj`'s `build-state` (`:vector-root`/`:vector-tier`) |
| `store.vecstore` read as the whole tier ("replacing the EDN-text `:vectors` in the sidecar") | `a6ad800` | it is the FILE implementation behind the tier | same |
| no bullet for `store.registry` | `9fb73f6` (user-global registry), `eac95fe` (the koine fallback) | a new bullet: the one EDN map, `KOSMOS_REGISTRY` > XDG > `~/.config/kosmos/cosmoi.edn`, `off` disables, the STRICT read (`{}` when absent, `:registry-invalid` when present-but-bad) | `store/registry.clj` (`resolve-path`, `read-registry`) |
| the CLI verb list said only "`init` and `registry`" | `9fb73f6`, `ed2ee21` | the flags: `init [dir] [--force] [--no-register]` (mint the Ed25519 identity at `.kosmos/identity.edn`, create the EDN store, register; both no-register routes report the cosmos UNREGISTERED) and `registry list\|show\|remove\|trust\|policy\|prune [--dry-run]` | `transport/cosmoscli.clj`'s `usage-text`, `v-init`, `registry-path!` |
| the board paragraph claimed `bin/cosmos` fails with `exec: clojure: not found` under a non-operator `HOME` | `9e8561a` (landed MID-PASS; the commit left `AGENTS.md` alone because this pass was writing it) | the launcher resolves the Clojure CLI from the invoking ACCOUNT (`scripts/clojure-path.sh`'s `kb_resolve_clojure`, exit-127 refusal); the BOARD's launcher, `install.sh` and `usertest/sweep.sh` still assume `$HOME` | the commit; re-measured here from the seat's own HOME — `bin/cosmos verify …` → OK, 12,463 pieces, exit 0 |
| the env list named neither `KB_VECTOR_STORE` nor the host-registry chain | `a6ad800`, `eac95fe`/`9fb73f6` | both added, with the container pin stated: `Dockerfile` and `deploy/k8s.yaml` set `KB_VECTOR_STORE=/data/vectors` because the conventional root is EPHEMERAL in a container (`975e7dc`) | the two files, and `transport/cosmoscli.clj`'s `v-stats` boot |

**Checked and NOT stale, so nothing was changed:** `AGENTS.md` §7's counts (17 items, six decided —
items 1/2/3/7/11/12 — and item 14 stated as not-open; re-counted at HEAD) and the five
`koine.clj` symbol citations §12 converted (still symbol-form, so `fac9e0f`'s +7 changes nothing).

**The PATH/`HOME` finding moved WHILE this pass ran, and the record now says both halves.**
`9e8561a` landed mid-pass: `bin/cosmos` and `scripts/clojure-mcp-start.sh` source
`scripts/clojure-path.sh`'s `kb_resolve_clojure` (`KB_CLOJURE_BIN` > an existing PATH entry >
`$HOME/tools/clojure/bin` > the INVOKING ACCOUNT's home from the account database, and a loud
exit-127 refusal), so the `exec: clojure: not found` claim this file recorded as open is FALSE for
them — re-measured here from the seat's own HOME, no PATH prefix: `bin/cosmos verify --cosmos
target/kb-dogfood/cosmos.edn` → `OK — 12463 piece(s) verified at their own addresses`, exit 0
(agreeing with the census's `pieces=12463`). `AGENTS.md`'s board paragraph is corrected here on
`9e8561a`'s own handover (it left the file alone because this pass was writing it). **What is
still open, named precisely:** the CENSUS invocation is a direct `clojure -M -e`, not a launcher,
so it still needs clojure on PATH (the absolute
`/home/example/tools/clojure/bin` worked, observed again here); the board's own launcher
(`$HOME/openrig/bin/kb-mcp`) still assumes `$HOME`; and `install.sh` and `usertest/sweep.sh` are
the CLI workstream's stated residuals.

**Not swept into this commit, by the shared-file rule.** The working tree carried a rig
managed-region cleanup (8 trailing blank lines removed AFTER `openrig-onboarding-02.md`'s END
marker — outside every managed region). It was RESTORED to HEAD's trailing count before staging so
the commit carries only this pass's hunks; the five files the CLI workstream has STAGED in the
index were left untouched, and the commit's pathspec names only the two files this pass owns.

---

## Status — the records seat's past-EOF census (2026-10-18, base `27c7ec6`)

    CENSUS base=27c7ec6 pieces=13084 syntagmata=154 sources=147 {:code 60, :epicintel 20, :external 3, :kb-docs 64} grants=0

(`target/kb-dogfood/cosmos.edn`, **12,731,726 bytes**, mtime **2026-10-18 15:49:15 +0200**; the
noema sidecar `target/kb-dogfood/cosmos.edn.noema.edn`, 132,343,341 bytes, mtime 15:49:17;
`grants=0` is the non-hazard reading.)

**Two `AGENTS.md` corrections landed with this pass, both from the routed rows.**

1. **§7's pointer.** The finding-id rule said "The only ids citable bare inside `AGENTS.md` are
   §7's own items." §7 moved to `docs/handoffs/HANDOFF-LOG.md` in `b5d1d6e`, so the present-tense
   sentence pointed at nothing. Corrected to name the file that carries §7 now, and the commit
   that moved it: "…are §7's own items in
   [`docs/handoffs/HANDOFF-LOG.md`](docs/handoffs/HANDOFF-LOG.md) (the section moved there in
   `b5d1d6e`)." The pointer is by SECTION and FILE, not by line — `HANDOFF-LOG.md:708` is
   `### 7. OPEN DECISIONS — awaiting a ruling, not a work item` — so the next move of that text
   cannot rot it again.
2. **The archive-count rule.** Beside `a7df9db`'s "a SUITE COUNT is evidence about a SHA" paragraph,
   the operative template is now: the archive that produces a suite count MUST be pinned to an
   explicit commit (`git archive <sha> | tar -x`, the sha in the same line as the count), never
   `git archive HEAD` — HEAD is whatever the branch points at when the command RUNS, so a run can
   finish minutes later and print a plausible count for a revision nobody tested. Install's
   incident (`qitem-20261018142653-f741b34d`): a `git archive HEAD` run printed 904/4,829/0, HEAD
   had moved to another seat's commit by the time it finished, and a re-run pinned to `777334c`
   produced the same numbers; its script now requires a sha argument and refuses HEAD.

**Install's negative claim was checked, and the observation sharpens it.** `git grep -n "git
archive" HEAD -- scripts/` returns exactly ONE hit: `scripts/rig_director_loop.sh:83`, and it is
PROSE inside a heredoc queue body ("the slice's acceptance is met from a clean `git archive`"), not
an executed archive. So "no committed script performs a HEAD archive" holds; "grep clean" does not
— the hit is real and is not an instrument. The prose recipe is where install said it is: `git grep
-n "git archive" HEAD` finds sha-pinned recipes across `docs/research/`, and the few that say `git
archive HEAD` name the revision in the same sentence (`cosmos-surface-probes.md:15`, `:1416`;
`citation-rot-from-the-graph.md:21`).

**The 57-citation census, in one paragraph.** `python3 -I scripts/kb_citation_scan.py 27c7ec6`
(committed with this pass) walks the revision's **110 tracked** Markdown blobs, extracts every
`path.ext:LINE[-LINE]`, resolves it from the repo root, the citing file's directory, a fixed root
set, then by unique suffix (multiple hits are counted AMBIGUOUS, never picked), and reports every
citation whose last line exceeds the target blob's line count at the SAME revision: **1,762
citations — 1,554 in range, 57 past EOF, 85 ambiguous, 66 unresolved** — and the same run at
`777334c` returns the same 57 with the same per-file distribution (the small differences in the
other buckets are scope: the auditor's walk counted 113 Markdown files, this tool's tracked-only
scope counts 108 at `777334c` and 110 at `27c7ec6`). All 57 are in `docs/research/**`:
`citation-rot-from-the-graph.md` 25, `records-pending-corrections.md` 24,
`cosmos-surface-probes.md` 3, `cli-design.md` 2, and one each in `cosmoscli-plan.md`,
`review-2026-10-18-eof-and-install.md`, `web-interface-spec.md`. The three-way split is **historic
55 / live-and-fixed 0 within the 57 / live-and-open 2**. Historic are the 25 in the citation-rot
note (whose subject IS these dead anchors, and which labels them historical), the 24 in this file's
own correction ledgers (their old `AGENTS.md` lines are the OBJECT being corrected, not pointers),
the 3 probe-log evidence pointers (the memo is dated and its "Trees read" table pins revisions),
the one compiler-error string the probe memo explicitly says must not be corrected, the one
`cosmoscli-plan.md` constraint (its header declares the plan "a RECORD, not a to-do"), and the one
`web-interface-spec.md` parenthetical (its own citation-status paragraph declares every unreviewed
`file:line` a "historical pointer"). Live-and-fixed is 0 within the set because the one live
past-EOF claim the same audit found, `missions/workstreams/NOTES.md:88`, was OUTSIDE the 57 and is
already repaired (`c891475`: "cite the residuals by section, not by an AGENTS.md line").
Live-and-open is 2, both in `docs/research/cli-design.md`, which still presents itself as "the approved
DESIGN": `:592`'s parenthetical `(AGENTS.md, lines 1462-1464)` for "the CLI is NOT on default
PATH" — the fact now lives in `AGENTS.md`'s Build & test section (`:125-126`), and the shipped
wrapper no longer uses the quoted `$HOME` prefix at all (`9e8561a`) — and `:1127`'s "`AGENTS.md`,
lines 1503-1508, already records the one legitimate derivation…" — at the commit that wrote it
(`5f689a4`) those lines were the ONNX backend, the rule was at lines 2372-2374 of `AGENTS.md`,
and it now lives at `docs/handoffs/HANDOFF-LOG.md:2341` (process-conventions item 2), so that
anchor was wrong AT BIRTH, not merely split away. (Those three ranges are written as prose rather
than as `file:line` tokens ON PURPOSE: they are historical anchors, and a bare token would be
counted as a new past-EOF citation by the scanner this section commits.)

**The statement this pass did NOT fix, and why.** Three, each named rather than silently left:
(a) the same §7 sentence moved WITH §7 into `docs/handoffs/HANDOFF-LOG.md:720` ("…this section's
own items"), where "inside `AGENTS.md`" is now self-contradictory — it sits in the file `AGENTS.md`
itself calls "not a live rule", so it was left as the historical copy rather than modernised;
(b) the two live-and-open citations are in `docs/research/cli-design.md`, the CLI design's file and
not this seat's, so they are reported with their correct current targets above and left for the
document's owner; (c) the scanner is a tracked-Markdown census only — it answers "which anchors
are out of range at this revision", not "which claims are true", and a citation whose lines are
in range but say something else is outside what it can see (the same limit the repo's own
`repository-evidence` gate carries).

**Update, after this pass.** The two live-and-open anchors were re-pointed and then spelled as
prose by the CLI seat's own commits (`39b6a35`, `f86dfcb`), so the 57 becomes **55** at the next
HEAD — the number its ledger records. The census above stays pinned to `27c7ec6`/`b6db815`, where
57 was the measurement.

---

## Status — the records seat's derived-number pass (2026-10-18, base `b6db815`)

**One bullet landed in `AGENTS.md`, beside `a7df9db`'s suite-count paragraph:** a derived number's
EXPLANATION is a claim too — when a count changes, the reason is a hypothesis until it is
computed, a delta is not evidence of its own cause, and the measurement sitting in the same
transcript does not make a plausible story true. The instances are the CLI-extraction seat's
"+5 = git provenance" and "+8 = the seven new targets" (its own scanner had PRINTED
`remaining path:line tokens in ledger: 9`; the real composition was `1769 - 1 + 9 = 1777`),
recorded in `missions/workstreams/slices/01-cli-extraction/PROGRESS.md:88-96` and commit
`0ef5576`. The bullet states its relation to `a7df9db` (that rule is about the INPUT to a count;
this one is about the arithmetic BETWEEN counts) and to the audit's `(seq required)` (a right
instrument answering a different question than the claim), so it is one rule, not rule inflation.

**Two citations in the routed row did not hold, and the observation won.** (1) The row cited
`9a4731a` as "AGENTS.md's own word" for "hypothesis". `grep -i hypothes AGENTS.md` returns 0 hits
at HEAD; the word's last `AGENTS.md` appearance moved to
`docs/handoffs/HANDOFF-LOG.md:2727` in `b5d1d6e`, and it entered `AGENTS.md` in `3271b64` (the
corpus-dispute text), not `9a4731a`. The bullet is written without that attribution rather than
repeating it. (2) The row pointed at
`missions/workstreams/slices/01-cli-extraction/proof/anchor-reread-ledger.md` as the place the
seat recorded the lesson; the ledger BODY carries the corrected numbers, not the narrative — the
lesson is in its commit `0ef5576`'s message and in
`missions/workstreams/slices/01-cli-extraction/PROGRESS.md:88-96`. Both corrections are recorded
here because a row's citation is a claim like any other, and this pass is the one that says so.

---

## Status — the records seat's wire-contract pass (2026-10-25, base `26bee65`)

Seat `workstreams-records@knowledgebase`. Composition of the store the readings below were taken
against, in the census form with the stored bytes and mtime beside it:

    CENSUS base=26bee65 pieces=13233 syntagmata=154 sources=147 {:code 60, :epicintel 20, :external 3, :kb-docs 64} grants=0

(`target/kb-dogfood/cosmos.edn`, 12,929,727 bytes, mtime 2026-10-19 19:34; the board's store is
separate and was not read. `grants=0` is the non-hazard reading.)

**No queue row exists for this seat at this writing, and that is a finding, not an omission of the
pass**: `rig queue list --owned --json` answers `[]`, and `--all` holds no non-terminal row
addressed to `workstreams-records@knowledgebase` (the only live row is
`qitem-20261025162934-18d827a29b09571f` → `workstreams-corpus@knowledgebase`, `in-progress`). The
commit and this block are the durable record; the one obligation the pass could not close in-band
is filed as a row to the integrator (below).

### What was stale, and the commit that made each stale

| stale statement | made stale by | corrected to | verified against |
|---|---|---|---|
| `AGENTS.md`'s four author-guard exit anchors (`539/545`, `381/384`, `253`, `74`) | `12b3998` (the driver-invocation fix) — true through `92a1836` — then moved again at `84dcc3a` and `b4b2726` | the guard is cited as the SYMBOL `(System/exit 2)` in each driver, with the four revisions named and the current offsets (`557/563`, `386/389`, `270`, `77`) labelled `as of 26bee65` | `grep -n "System/exit 2"` at `7308bc4`/`92a1836` (the old values), `12b3998`, `84dcc3a`, `b4b2726`, HEAD |
| `docs/MCP.md`'s render refusal anchor `facade.clj:654-655` | `060abec` (+21 lines before it) | `facade.clj:675-676` as of `26bee65`, labelled | first/last line at HEAD vs `060abec^` |
| `docs/MCP.md`'s backlinks anchor `facade.clj:484-492` | `060abec` | `facade.clj:505-513` as of `26bee65`, labelled | same |
| `docs/MCP.md`'s `kb_persist` row's four `ensure-ann!` anchors (`mcp.clj:634-719`, `:653`, `:676-677`, `:692`) | `30424a0` (+35 lines before `ensure-ann!`) | each names its symbol (`ensure-ann!`, its `(= (:vecmap s) vectors)` reuse test, its `:vecmap-digest` check, its `hnsw/add` delta path) and carries `:669-755`/`:688`/`:712`/`:727` labelled `as of 26bee65` | `30424a0^` vs HEAD |
| `docs/MCP.md`'s `kb_embed` "Per-call budget default 250" | never true for this verb: `call-embed-tool` has defaulted `limit` to 2000 (cap 100 000) since the warmup verb existed; the 250 is the IMPLICIT fill budget (`*max-fill-per-call*`) a search/similar spends | the row states 2000 with the cap, says plainly that 250 is the implicit budget, and records that the row's figure was wrong | `mcp.clj`: `(def ^:dynamic *max-fill-per-call* … 250)` beside `(bounded-int :limit (:limit arguments) 2000 1 100000)`; `git log -S'2000 1 100000'` shows `30424a0` only re-expressed a pre-existing default |

The four driver anchors had ALSO been stale at this file's own earlier bases (`b6db815` already read
`557/563`, `386/389`, `270`, `77`) — the earlier pass's table carried them forward without
re-measuring, which is the same class the table above is about. Observed here, not inferred.

### Wire contracts the catalogue did not carry (new statements, not corrections)

`30424a0`, `060abec` and `64ceaf6` (2026-10-19) added refusals a client keys on and **no record
file named them**: every bounded numeric (`kb_page n`, `kb_by_author limit`/`offset`, `kb_ask
limit`, `kb_embed limit`, `kb_syntagma_render depth`/`max_bytes`) accepts an integer or numeric
string, caps above, and refuses `{:bad-<field> <value>}` below or on a non-number; `kb_search`'s
`limit` refuses `{:bad-limit <value>}` in the FACADE before the mode dispatch; an escaped handler
exception never ends the surface (typed cause, else `:internal-error` with a redacted detail); and
`kb_span` answers `{:retired-tool {:name … :replaced-by "kb_transclude" :since "d7e7b18" :hint …}}`
while a typo keeps `unknown tool`. Landed in `docs/MCP.md`'s Conventions and six rows,
`docs/ORIENTATION.md` and `docs/ARCHITECTURE.md`'s response-cap paragraphs, and
`docs/cosmoscli.md`'s `page`/`search`/`ask` rows. Exercised LIVE through `mcp/handle-line` on a bare
in-memory cosmos (`KB_EMBED_ONNX=0`) before writing: `tools/list` = 27 names; `kb_page` `"abc"`/`0`
/`2.5` → `{:bad-n …}`, `"5"` and `9999` answer; `kb_search` `2.5`/`-1`/`0` → `{:bad-limit …}`, `"2"`
and absent answer; `kb_ask 0`, `kb_by_author -5`/`"abc"`, `kb_syntagma_render depth "abc"` refused;
`kb_span` → `:retired-tool`; `kb_nonesuch` → `unknown tool`.

### The one measured defect this pass found and did NOT fix (filed, not smoothed over)

`kb_embed`'s bad `limit` is the ONLY bounded numeric that answers a STRING cause —
`{:status :error :cause "limit must be a positive integer"}` — because `call-embed-tool`'s own
`(catch Exception e … (internal-error-message e))` formats the escaped typed refusal instead of
carrying its `{:bad-limit v}` map the way `call-tool`'s `tool-failure` does. Repro, measured here:
`{"name":"kb_embed","arguments":{"limit":0}}` → that string shape plus
`kb: internal error: limit must be a positive integer` on stderr, while `kb_page {"n":0}` in the
same session answers the typed `{:bad-n 0}`. `mcp.clj` is 09-core's file and this seat does not edit
it; the row to the integrator carries the repro and the one-line fix shape (rethrow, or let
`tool-failure` frame it). Filed as **`qitem-20261025163600-aa4c22eaf20e9bc1`** →
`direction-integrator@knowledgebase` (body: repro, contrast against the typed siblings, the cause,
and the two fix shapes).

**FIXED at `91d87fb`** (`mcp: kb_embed's typed refusal survives the reply`): `call-embed-tool`
rethrows when `ex-data` carries `:cause`, so `tool-failure` frames it like every sibling. Verified
HERE at `91d87fb` through `mcp/handle-line` on a bare cosmos (`KB_EMBED_ONNX=0`) — not taken on the
builder report: `limit` `0`/`-1`/`"abc"`/`2.5` → `{:bad-limit <value>}`, `1` → `:ok`. The
measurement above is left as written.

**LANDED AS `636cd21`.** This block was written before the commit; the landing sha is recorded here
in a follow-up commit, per the never-amend rule.

**REVERSAL LANDED AS `0197970`** (on top of the fix `91d87fb`; `2b5b6dc` landed between them from
the code row). Recorded in a follow-up commit for the same never-amend reason.

### OWED WHEN THE CODE FIX LANDS — DONE, reversed at the fix (2026-10-25)

The integrator verified the defect independently at HEAD `26bee65` (its own repro matches the one
above, cause confirmed at `call-embed-tool`), routed the fix as
**`qitem-20261025163648-672288fc8c38cfcf` → `workstreams-cli-extraction`** (09-core, the `mcp.clj`
owner), CLOSED `qitem-20261025163600-aa4c22eaf20e9bc1` handed-off to it, and **forbade the code row
from editing the docs**. So these four statements are this seat's prose and they WILL go stale the
moment the fix lands — reverse the measured-exception wording in exactly these places, all read at
`41b388c` (cite the fix revision beside each corrected sentence, per the citation rule):

1. **`docs/MCP.md:218`** — the Conventions bullet (begins `:207`) records "**One measured exception:
   `kb_embed`'s bad `limit` answers `{:status :error :cause \"limit must be a positive integer\"}`**
   — a STRING cause, …". Replace with: "`kb_embed`'s `limit` goes through the SAME validator and
   answers the same typed `{:bad-limit <value>}` — the one measured exception this bullet used to
   record was closed at `<fix sha>`."
2. **`docs/MCP.md:273`** — the `kb_embed` row's tail "**`limit` is VALIDATED (`30424a0`)**: … ALONE
   among the bounded numerics, it answers … as a STRING …": drop the ALONE clause and the string
   shape; keep the accepted / capped / refused contract.
3. **`docs/ORIENTATION.md:340`** — "with `kb_embed`'s bad `limit` the one measured STRING-cause
   exception (`docs/MCP.md` Conventions)": delete, or replace with "(`kb_embed` shares it)".
4. **`docs/ARCHITECTURE.md:175-176`** — "the one measured exception is `kb_embed`, whose bad `limit`
   reports a STRING cause (`docs/MCP.md`'s Conventions bullet)": delete, or replace with the same
   one-line confirmation.

And in THIS file, when the fix lands: the section "The one measured defect this pass found and did
NOT fix" gains a **FIXED at `<sha>`** line (the measurement is never rewritten), and the F10
handover line above ("`kb_embed` is the one STRING-cause exception") becomes "no STRING-cause
exception remains (`91d87fb`); the open item is `kb_similar`'s unvalidated `limit`/`threshold`
(`qitem-20261025164022-4122764197e140d1`)".

**DONE.** The fix landed as **`91d87fb`** and all four spots were reversed in the commit this block
accompanies — `docs/MCP.md`'s Conventions bullet and `kb_embed` row tail, `docs/ORIENTATION.md`'s
and `docs/ARCHITECTURE.md`'s caps paragraphs — each now states that the typed shape holds since
`91d87fb`, and each explains WHY it held before the fix and broke at the reply path. The integrator
re-reads them against that sha.

### Residual hazards, and a SECOND finding (both beyond the four spots)

- **`kb_similar`'s `limit`/`threshold` are OUTSIDE the validator — a measured gap with a repro, not
  a hypothesis.** At HEAD `91d87fb`, through the pure facade branch `:hyle.similar` (the layer MCP,
  HTTP and the CLI all share; no I/O, no embedding backend needed): `limit "2"` → an UNTYPED
  `{:cause {:exception "…ClassCastException" :class "java.lang.ClassCastException"}}` (`(+ limit 1)`
  on a string), `0` and `-1` → `{:status :ok :result []}` (silent empty — F10's class), `2.5` →
  accepted, `threshold "abc"` → the same cast; `1`/nil are correct. `mcp/bounded-arguments` has no
  `kb_similar` branch, so the raw value reaches the facade. Filed as
  **`qitem-20261025164022-4122764197e140d1`** → `direction-integrator@knowledgebase`, with both fix
  shapes (a facade-side `similar-limit` mirroring `search-limit`, or an mcp-side branch) and the RED
  cases. Documented as the one measured GAP in `docs/MCP.md` (Conventions + the row),
  `docs/ORIENTATION.md` and `docs/ARCHITECTURE.md`.
  **FIXED at `a229c80`** (`kb_similar: limit/threshold are TYPED refusals before any ranking`;
  routed as `qitem-20261025164100-e7b474bde5538f04`, proof dropped at `75ed208`). Verified HERE at
  `75ed208`'s tree, through the same facade branch and with the same three-piece fixture — not taken
  on the row or the drop: `limit "2"` → 2 hits (a numeric string now ACCEPTED), `0`/`-1`/`2.5`/
  `"abc"` → `{:bad-limit <value>}`, `threshold "0.5"` and `0.5` → hits, `threshold "abc"` →
  `{:bad-threshold "abc"}`, `limit 1`/nil → correct. The measurement above is left as written.
- **Two sibling local catches share the swallow shape the fix closed, and neither has a repro
  today**: the semantic/hybrid DEGRADE catch (`mcp.clj:1198` as of `91d87fb`) and `kb_similar`'s own
  catch (`mcp.clj:1447`) both format `internal-error-message` and would drop a typed `:cause` — the
  exact defect `91d87fb` fixed for `call-embed-tool`. No validator reaches them at present, so there
  is no failing case to pin and none was invented. The closure shape, when one becomes reachable, is
  the guard `91d87fb` uses: `(if (:cause (ex-data e)) (throw e) …)`. Carried here because a hazard
  with no repro is still a fact a future reader needs, and the integrator asked that it be in the
  register rather than left implied.

### OWED WHEN THE kb_similar FIX LANDS — DONE, reversed at `a229c80` (routed 2026-10-25 16:41Z)

The gap above is VERIFIED and ROUTED, not merely filed: the integrator reproduced all seven shapes
itself at the facade (no I/O, no backend) and they match this seat's table exactly. It needed a
DOMAIN RULING before it could be work — 02-retrieval's SPEC limits that seat to the SEARCH path
inside `facade.clj`, and no slice owned `:hyle.similar` — so
**`qitem-20261025164100-e7b474bde5538f04`** extends 02-retrieval's domain to “the `:hyle.similar`
branch and its facade tests”, requires the SPEC sentence to be updated so the ruling outlives the
row, and takes fix shape (a): facade-side validation before ranking and before the ann/noema branch,
so MCP, HTTP and the CLI get ONE refusal. The code row was forbidden from touching these docs (seen
at `75ed208`: its two commits touch `facade.clj` and `facade_test.clj` only).

REVERSED at `a229c80` in exactly these places, each naming the fix revision (the same discipline the
`kb_embed` reversal followed — the old measurement stays, the claim changes):

1. `docs/MCP.md`'s Conventions bullet — the sentence that read "**The one measured GAP is
   `kb_similar`'s `limit`/`threshold`, which the validator does NOT cover …** — … filed, not smoothed
   over." now states the typed shape with the closure sha AND keeps "as FILED 2026-10-25 (not
   smoothed over — the measurement stays)".
2. `docs/MCP.md`'s `kb_similar` row — the tail that read "**`limit`/`threshold` are NOT validated —
   the ONE numeric GAP on this surface …**" now carries the accepted/refused contract beside the kept
   measurement.
3. `docs/ORIENTATION.md`'s caps paragraph — its "The one measured GAP is …" sentence now reads
   "was … CLOSED at `a229c80`".
4. `docs/ARCHITECTURE.md`'s caps paragraph — the same.
5. THIS file — the subsection above gained its **FIXED at `a229c80`** line, and the F10 handover
   line's "the one open numeric item is …" became "no numeric item remains".
6. The two live `facade.clj` anchors, refreshed to `690-691` and `520-528` (see below).

And the RESIDUAL HAZARD above stays open independently: the two sibling catches are a different
question from the validator gap, and a fix to `kb_similar`'s arguments does not close them.

**DONE at `a229c80`** (pushed as `75ed208`; the fix reuses `search-limit` and adds
`similar-threshold`, both before any ranking — re-read at the sha, not from the working-tree
forecast). All six items are reversed in the commit this section accompanies: the four doc spots now
read "were the one measured GAP … CLOSED at `a229c80`" with the measurement kept, the F10 line says
no numeric item remains, and the two live `facade.clj` anchors were RE-MEASURED at the sha —
`690-691` (render refusal, comment at `:689`) and `520-528` (backlinks) — exactly the +15 the
forecast predicted, now labelled `as of a229c80` with the older revisions kept beside them.

**AND THE FIX ITSELF MOVES TWO LIVE ANCHORS — the class this repo has paid for repeatedly.**
`docs/MCP.md` carries the only two live `facade.clj` numeric citations on the surface (`:254` →
`facade.clj:675-676`, the render refusal; `:264` → `facade.clj:505-513`, the backlinks branch), both
labelled `as of 26bee65`. The fix (forecast from the in-flight working tree at 16:43Z, then
CONFIRMED at `a229c80` — and re-measured by the integrator at the line) inserts `similar-threshold`
above both (`@@ -109,0 +110,15 @@`), so they read **`690-691`** (comment at `:689`, the if/refusal
pair at `:690-691`) and **`520-528`** — exactly +15. They are refreshed to those numbers, labelled
`as of a229c80`, in the reversal commit. No other record file
cites a `facade.clj` range (checked: `grep -rnoE 'facade\.clj:[0-9]+(-[0-9]+)?'` over the seven
top-level record files returns exactly those two).

Two facts about the fix's shape, VERIFIED at `a229c80` (not taken from the forecast):
it REUSES `search-limit` for the branch (`lim (if (nil? (:limit args)) 10 (search-limit (:limit
args)))`), so `kb_similar`'s `limit` inherits `kb_search`'s contract verbatim — default 10, upper end
UNBOUNDED — and `threshold` gets a `similar-threshold` that accepts a number or numeric string and
asserts NO range, because the op documents none. The reversal was written from the committed code,
as this paragraph instructed.

### The past-EOF census at this base

`python3 -I scripts/kb_citation_scan.py 26bee65`: **177 tracked Markdown blobs, 1,830 citations,
1,627 in range, 52 past EOF**, plus the unresolved/ambiguous buckets the scanner reports separately.
Composition of the 52, by citing file: `records-pending-corrections.md` 24,
`citation-rot-from-the-graph.md` 22, `cosmos-surface-probes.md` 3, `web-interface-spec.md` 1,
`review-2026-10-18-eof-and-install.md` 1, `cosmoscli-plan.md` 1 — **all under `docs/research/`**,
and every one is a HISTORIC anchor of the classes the earlier pass classified (this file's own
correction ledgers, the rot note whose subject is those anchors, the probe memo's dated evidence
pointers, the kept compiler-error string, the plan's declared record, the spec's declared historical
pointer). Live-and-open within the 52: **0**. The scanner answers range questions only; the
in-range-but-wrong class was swept by hand for the top-level record files (the table above).

### The statements this pass did NOT fix, and why

1. **`docs/research/cosmos-surface-probes.md`'s F10 row** still says `limit 0`/`-1` are "accepted
   and answer empty" (`:156`) — TRUE when measured, superseded by `060abec`/`30424a0`. The file is
   the prober's and its owner marks resolutions; the replacement line is handed over here so the
   owner does not re-derive it: *"RESOLVED 2026-10-19 (`30424a0` for `n`/`limit`/`offset`/`depth`/
   `max_bytes`; `060abec` for `kb_search limit`): a non-positive or non-numeric value is now a typed
   `{:bad-<field> v}` refusal before any work; no STRING-cause exception remains (`91d87fb`), and no
   numeric item remains either — `kb_similar`'s `limit`/`threshold` are typed refusals since
   `a229c80`."*
2. **`docs/UAT_RUNBOOK.md`** carries no numeric-limit claim to correct; its scenario rows exercise
   valid values, so nothing there is stale.
3. **The queue row the seat definition points at does not exist** (top of this block): the
   close-out line the definition asks for lives HERE instead of on a row, and the one follow-up is
   a row to the integrator.

**Do not re-apply any of the corrections above.** The `AGENTS.md` hunk landed as that file's only
diff (the rig managed-region writer's trailing blank lines were restored to HEAD's byte ending
before staging, per the shared-file rule).

### Routed correction — `kb_stats`'s `:vectors-covered` (2026-10-25, `qitem-20261025170409-08add95677d9dcd1`)

The catalogue's `kb_stats` row listed `:vectors-total`, `:vectors-embeddable`, `:vectors-skipped`,
`:vectors-truncated`, `:vectors-assessed` — and **used `:vectors-covered` in a comparison
(`assessed < covered`) while never defining it.** The row asked for the definition with the CLI's
wording ("vectors for the session model") plus the per-model warning. Applied in `docs/MCP.md`'s
`kb_stats` row and `docs/cosmoscli.md`'s `stats` row.

**The row's diagnosis was HALF the cause, and the measurement wins.** It named the per-MODEL axis.
Measured here on ONE store, ONE tree, ONE pin (`bge-small-en-v1.5@512990a6…`, 13,235 pieces,
`target/kb-dogfood/cosmos.edn`, 2026-10-25):

| process HOME | `:vectors-covered` | `:vectors-assessed` | `:vectors-truncated` | `:vector-tier` |
|---|---|---|---|---|
| the operator's (`/home/example`) | **13,212** | 481 | 22 | `{:status :ok}` |
| this seat's rig sandbox (`~/.openrig/state/omp/workstreams-records@knowledgebase`) | **0** | 0 | 0 | `{:status :ok}` |

Both runs resolved the SAME session model, so the differentiator is the **vector-tier ROOT**:
`store.vectier/default-root` reads the PROCESS's own environment (`KB_VECTOR_STORE` >
`$XDG_CACHE_HOME/kosmos/vectors` > `~/.cache/kosmos/vectors`, under the process user's home), the
seat's home has no tier, and `:vector-tier {:status :ok}` reports the tier HEALTHY — never that it
HOLDS this store's vectors. `:vectors-covered` is per-model AND per-process; the reply names NEITHER
the model key nor the root (`:models` is the advertised pins, not the session's resolved one).

Deliberately NOT filed as code: payload keys naming the session model (`:vectors-model`) and/or the
resolved tier root would prevent the inference, but the row says not to fold a code change into a
docs row — that is a separate 09-core question, named here so the idea is not lost.

**UPDATE 2026-10-25 — THE CODE HALF IS ROUTED, and a THIRD reversing is owed.** The integrator
filed `qitem-20261025170907-f677be1a694ee867` → `workstreams-cli-extraction`: `kb_stats` is to NAME
`:vectors-model` and `:vectors-tier-root`. The DESIGN question (should the root follow the STORE
rather than the invoking shell?) is minted as **§7 item 18** in
`docs/handoffs/HANDOFF-LOG.md` — the patch does not settle it. When that payload changes, revise
exactly these, each naming the new fields and the fix sha, keeping every measurement above as
written:

1. `docs/MCP.md`'s `kb_stats` row — "The reply names neither the model key nor the tier root:
   `:models` is the ADVERTISED pins … do not infer either from coverage alone" becomes "the reply
   NAMES them: `:vectors-model` … and `:vectors-tier-root` …". If the §7 ruling makes the root
   follow the STORE, write THAT end state instead — from the ruling, not from this forecast.
2. `docs/cosmoscli.md`'s `stats` row — the same clause.
3. THIS file — this section gains a **FIXED at `<sha>`** line with the payload fields and the
   ruling.
4. `docs/handoffs/HANDOFF-LOG.md`'s §7 COUNTS (EIGHTEEN carried / six decided / eleven open) if
   item 18 closes — a count is a derived number and goes stale on the closure, so re-count at the
   file's tail before editing it.

**DONE at `41737fe`** (`mcp: kb_stats names the session model and the tier root the counts are
per`; unpushed at this writing, carried by the row above). Verified HERE over the same two HOMEs,
one store, one command, AT that commit — not from the builder message: `:vectors-model` IDENTICAL
(`bge-small-en-v1.5@512990a6…`) while `:vectors-tier-root` differed (the operator's
`/home/example/.cache/kosmos/vectors` vs this seat's sandboxed root), `:vectors-covered`
13 212 vs 0, `:vectors-assessed` 481 vs 0, `:vector-tier {:status :ok}` in both. Items 1 and 2 are
reversed naming that commit and keeping the tables; item 3 is this paragraph; **item 4 is NOT DONE,
and must not be — §7 item 18 stays OPEN**, because the patch names the fields and does not decide
whether the root should follow the store. The §7 counts therefore remain EIGHTEEN / six decided /
eleven open (re-read at the file). The fix also says in its own message that `:vector-tier :ok`
still means HEALTHY, not POPULATED — a `:cold-root` status would be a contract change, i.e. a
decision — which is the same fork item 18 carries.

**ADJACENCY, recorded for whoever reads next** (the integrator's correction, 2026-10-25): two
GPU-path rows were routed WHILE this one was in flight, and they are adjacent rows in ONE FILE rather
than a sequence in time — `qitem-20261025171030-2fdf3156c7445371` (`mcp.clj`: the **Ollama session
default keys the vector cache `@unpinned` while advertising a pinned id** — the same file and the
same session-model concept `:vectors-model` reads, and the concrete reason the row above warns that
`:vectors-model` is NOT the `:models` registry) and `qitem-20261025171030-6caee5e361be072a`
(`noema_client`: batching `/api/embed`, whose vectors differ from the legacy endpoint at cosine
0.930). Neither changes the wording above; a fixer of either should know the rows touch one
neighbourhood. **BOTH HAVE SINCE LANDED** (2026-10-25, pushed at `78a80b9..5bc583b`): the cache-key
row as **`cbb6e3a`** (the session model is the REGISTRY DEFAULT for ANY runtime — identity-preserving
by construction where the runtime is the bundled ONNX model), and the endpoint row as **`f6d76ef`**
(batched `/api/embed`; the capability gains `:endpoint`). Install reversed its own GPU-note status
lines at `39a841c`/`5bc583b`. The `:vectors-model` sentence above survives both: the session key is
still not the advertised `:models` registry, and a server can still advertise several and serve one.

### Named hazards and a rule carried from the GPU/endpoint hour (2026-10-25)

- **THE ENDPOINT IS RECORDED BUT NOT INVALIDATING — two vector spaces can share one cache key.**
  `f6d76ef` moved the Ollama adapter from `/api/embeddings` to `/api/embed`, and those are DIFFERENT
  COMPUTATIONS (the integrator's measurement and install's: norm ~24.6 → 1.0000 on the same text,
  cosine 0.930 between them). The capability now CARRIES `:endpoint`, "so a migration between the
  endpoints re-keys every vector invisibly" — but recording is not invalidating, and `:endpoint` is
  referenced NOWHERE outside `noema_client.clj` and its test (the integrator's grep). Measured both
  trees, same env, **no `KB_EMBED_DIGEST`** (the default route): `:vectors-model` was
  `bge-m3@unpinned` at `12bb810` (pre-fix) and `bge-m3@unpinned` at `39a841c` (post-fix). **The key
  does not move**, so a tier warmed by the legacy endpoint stays "covered" under that key while new
  unit-norm vectors join it — two vector spaces in one key, silently. WITH a digest the keys separate
  (`@unpinned` → pin) and stale vectors are orphaned rather than mixed, so the hazard is exactly the
  no-digest route, which is the default. **Closure shape: include the endpoint in the cache key the
  way the pin already is.** NO REPRO exists without a warm legacy tier, which is why it is carried as
  a hazard rather than a row — and this is a measurement of two trees reported by the integrator, not
  re-measured by this seat.
- **AFTER EDITING A TEST FILE, ASSERT THE NAMESPACE COUNT, NOT ONLY THE FAILURES.** `cli-extraction`
  closed a docstring early; the runner then ran **ZERO tests for that namespace and printed 0
  failures**, so a green suite excluded the very tests just changed. What caught it was the COUNT
  (908 where a pure HEAD has 911, and `Ran 0 tests` for the namespace alone). This is a FOURTH
  instance of the family `AGENTS.md` already carries as "A CHECK THAT RUNS GREEN IS EVIDENCE OF THE
  PROPERTY IT TESTS, AND OF NOTHING ELSE" — the check here (the suite) passed while the property
  (these tests ran) failed — and its generalising half belongs with that rule: **a warning that is
  sometimes wrong trains you to ignore it exactly when it is right**; their edit tool said the file no
  longer parses and they dismissed it because an earlier identical warning had been a scanner false
  positive.
- **A SAMPLE DRESSED AS A TYPE, caught in the same hour**: `:vectors-tier-root` is THREE values — a
  path, the keyword `:memory`, or `nil` (a file tier injected with no recorded root) — but two
  observation runs produced only the first two, that summary was stated as the contract, and three
  seats quoted it back before the `nil` case was checked in the code. The row above carries all three;
  the lesson is the one this register keeps learning: a contract must cover the TYPE, and a
  measurement covers only what it sampled.
- **AGREEMENT BETWEEN TWO CONSUMERS OF ONE DEFINITION IS NOT EVIDENCE — a near-miss with a
  mechanism, promoted to `AGENTS.md` beside the truncated-read bullet (2026-10-25).** The integrator
  read `embeddable 0` and `0` lexical hits on the same piece and nearly filed "the embeddable set
  and the lexical index disagree about what text exists". Two corrections, in order: (1)
  `cli-extraction` — the tools had ALREADY ANSWERED, twice: `kb_embed` prints a `:hint` on exactly
  the zero-embeddable branch and the ADMIT reply carried `:unsearchable` with the envelope that
  works, so the third form of the instrument lesson is not "I measured the wrong thing" but "I had
  the answer and treated it as decoration"; (2) `retrieval` — the finding was never POSSIBLE, because
  both readings come from ONE function (`zetesis/piece-text`): the inverted index indexes it and the
  embedder input IS it, so a blank-text piece scores zero on both by construction — one fact measured
  twice, the agreement read as a contradiction. `retrieval`'s sentence is the one the rule keeps:
  **agreement between two consumers of one definition is not evidence of anything.** And the design
  reason `:unsearchable` is a WARNING rather than a normalisation: deriving text from the envelope
  would re-create `dogfood-F4`, so the shape has a precedent, not a preference. No row, no repro —
  the mission record carries the whole episode (`9c2aed2`), and the render-bound finding this hour
  is with `cli-extraction` as `qitem-20261025172352`.
- **A BOUND THAT DOES NOT REMOVE THE BYTES IS NOT A BOUND — and the shape that closes it is
  stronger than a test (`5e64a77`, 2026-10-25).** `cli-extraction`'s FIRST render-bound attempt
  assoc'd `:render-omitted :size` onto the FULL piece: the row was marked correctly and still
  emitted 10,321 chars. Their assertion "a member is marked `:size`" PASSES over a megabyte
  response — the green-check family in its purest form, where the MARKER was right and the payload
  rode along. The fix's durable half is the shape, not the test: omit the member WHOLE (an
  identity allow-list and `:ref` only, no text at all), so **truncation becomes UNREPRESENTABLE
  rather than merely forbidden** — a stronger claim than a test that truncation does not happen,
  and the reason the render/`kb_cite` agreement (`probe-F6`) holds by construction rather than by
  assertion. This is the same lesson as the agreement rule above, one instrument over: a check can
  pass while the property it names is false.
- **CORRECT BEHAVIOUR WRITTEN NOWHERE A CLIENT LOOKS — and an escape hatch that LOOPED (`5e64a77` →
  `6e917cd`).** The render-bound row's advice "render that member on its own" was FALSE for exactly
  the members a `:size` bound omits: a marked LEAF is a BLOCK, and rendering a block answered `[]`
  with `isError false` — the pre-`af2a0a8` empty-document answer, one case over — measured at the
  wire on a 216,000-char block (answered `[]` at the default, at `max_bytes 1` and at `5 MB`, while
  `kb_hyle_get` answered 432,136 chars). `6e917cd` refuses `{:not-an-arrangement {:topos … :kind …}}`
  and keeps `{:not-found}` distinct; the row now says to read a marked member with `kb_hyle_get`,
  render only an arrangement, and treat a member that ALONE exceeds the budget as needing a LARGER
  bound — this seat re-measured the circle: an inner arrangement re-rendered at `max_bytes 1000`
  marked both its leaves `:size` again, exactly as the old advice would have. Third, quieter layer:
  a marked row carries only the keys the piece HAS (an arrangement row has `:title`; a `:size` block
  row can be `{:kind :block, :render-omitted :size}`), so a display must render nothing for an
  absent key rather than a blank title. **CONFIRMED ACROSS TWO INDEPENDENT FIXTURES** — the
  integrator's block was admitted bare and its marked row is exactly
  `{:kind :block, :render-omitted :size}`, while this seat's blocks carried `:demiourgos` and their
  marked rows carried it too: a marked row is NOT a fixed shape, and the way to know what it will
  carry is the piece's OWN keys, not a schema.
- **A TOOL'S WIRE DESCRIPTION IS A CLIENT-FACING DOCS SURFACE — one contract, three surfaces, one
  corrected and another left standing (2026-10-25).** `tools/list` serves `mcp.clj`'s
  `:description` for `kb_syntagma_render` to EVERY client AT CONNECT TIME, and it still carried the
  overclaim this seat had deliberately softened in `docs/MCP.md` — "a `:size` block row is
  `{:kind :block, :render-omitted :size}`, with no `:title` and no `:demiourgos`". Measured FALSE at
  the stdio wire by the integrator: a block admitted WITH `:demiourgos` comes back
  `{:ref …, :piece {:kind :block, :demiourgos {:name …}, :render-omitted :size}}`, while a
  bare-admitted control comes back bare. **This seat's own fixture already carried `:demiourgos` and
  the fuller row — that is WHY the docs sentence was written as "can be" plus an allow-list — so the
  description had been shipping a claim two fixtures had already contradicted.** Two `syntagma.clj`
  docstrings (`size-omitted`, `attach-member`, left behind by `6e917cd`) still said "render it on its
  own", whose measured answer for a marked block is `isError true {:not-an-arrangement …}` — the
  circle's first step. **The class is not "another stale comment": one contract lives on THREE
  SURFACES — the docs row, the tool DESCRIPTION the client receives, and the code's docstrings — and
  correcting one is not correcting the contract.** The description is the copy a renderer is most
  likely to encode, because it is pushed at connect time. Routed as
  `qitem-20261025173459-95cdcada8bef8cc0` → `cli-extraction` (description + two docstrings, no
  behaviour change); two fixtures already exist, so the fix carries its own evidence.
  **FIXED at `07d75d5`, verified HERE at the wire rather than from the diff:** the SERVED
  `tools/list` description now reads "A marked row is NOT a fixed shape: it keeps only the keys the
  piece ITSELF has — `:kind`, plus `:title` or `:demiourgos` where the piece carries them
  (`:demiourgos` is a MAP `{:name …}`), plus `:render-omitted` — and never the payload"; both
  docstrings say read with `kb_hyle_get` / render only an arrangement / larger budget; and a render
  at `max_bytes 1000` over a mixed document returns `(:kind :demiourgos :render-omitted)` for the
  piece that has one and `(:kind :render-omitted)` for the bare control, NEITHER carrying
  `:payload`. The test added in the same commit pins the **RULE, not the prose**
  (`an-omitted-row-keeps-the-pieces-own-keys-never-the-payload`: the value, that it is a MAP, its
  absence on a bare piece, and that neither row carries payload) — a GUARD rather than a snapshot,
  which is what makes the three surfaces stay in step instead of drifting again.
- **A FIELD IS PRESENT AND THE RULE IS NOT ENFORCED — fourth instance, strongest form (2026-10-25).**
  `kb_stats` documents `:assessed` below `:covered` as UNKNOWN "never clean", and the reader's test is
  a strict `<`, so at zero coverage `0 < 0` is FALSE and the payload's `:vectors-truncated 0` reads
  CLEAN exactly when nothing was looked at. Measured on three roots — env-derived absent root,
  explicit `KB_VECTOR_STORE` absent, and the OPERATOR root with the real 236 MB tier (covered 4 /
  assessed 0 / truncated 0) — reproduced here at this seat's root (`covered 0 / assessed 0`, tier
  `:ok`), with independent reproduction probe-F28 (`51fae0a`). **The family, now four**: `:endpoint`
  recorded but referenced nowhere; a tally that printed a derived number; an empty-identity refusal
  that could not go red; and a documented UNKNOWN rule the payload does not apply — the last of which
  is the strongest form because the rule is written in the SAME FILE as the payload that contradicts
  it. Routed: `qitem-20261025184823-14932e6567220417` → `cli-extraction`. The boundary generalisation
  is now a rule in `AGENTS.md` beside "a check that runs green".
  - **THE FIX LANDED as `9ffacc7`, and the `kb_stats` row and the CLI `stats` sentence were REWRITTEN
    FROM IT in this commit.** The shape, read at the blob and measured here on five arms: `assessed =
    0` → count ABSENT + marker true · `0 < assessed < covered` → count PRESENT + marker true (a lower
    bound) · `assessed = covered` → count, marker absent (absence means EXACT) · `embeddable = 0` →
    `0`, no marker · plus `:vectors-tier-present` (false for a missing path, true for an empty one or
    the memory tier) and the memory spelling `:memory` (`"memory"` on the JSON channel). Measured at
    the sha: operator root 22/481/13212 with the marker; seat root absent count + `present false`;
    explicit empty directory absent count + `present true`; memory the same with `:memory`; and a
    one-piece cosmos gave both remaining arms (before `kb_embed`, covered 0 of embeddable 1 → absent +
    marker; after, 1 of 1 → count 0, no marker) with a no-visible-text piece on `0`, no marker. The
    first in-flight revision, which DELETED the 22 with the marker, is recorded above as the catch that
    changed it.
  - **THE ITEM-18 HALF**: `:vector-tier {:status :ok}` is TRUE of a root that does not EXIST —
    `file-tier` constructs on any path, `load-manifest` returns `{:dim nil :segments [] :index {}}`
    for a missing directory, `read-vectors` returns `{}` when `:dim` is nil, and `:tier-error`
    records only a THROWN operation. So ABSENT and EMPTY are one state and a remote client cannot
    stat the root it is given. The additive ask `:vectors-tier-present` is in flight; **the STATUS
    WORD stays with §7 item 18, and the fix must not be read as settling it.**
- **A FIX TO A GENERATOR DOES NOT FIX ITS OUTPUTS — and the evidence lived in a GITIGNORED directory
  (2026-10-25).** `scripts/user_cosmos_build.clj` interpolated paths UNQUOTED; a filename with a space
  produced a 0-byte extraction, `2>/dev/null` swallowed the error, and a good ratio gate classified
  every 0-byte result as a SCAN. The driver was fixed and the ARTIFACT stayed — the `:needs-ocr` list
  was still there to be read as a list of scans. **Re-measured from the DURABLE copy**
  (`docs/research/needs-ocr-classification-2026-10-25.tsv`, committed `6396084`, its header carrying
  the method): 73 candidates — **59 TEXT-LAYER, 14 SCAN, 57 filenames with a space** — against the
  buggy run's near-total SCAN (`82544de`). The driver itself was UNTRACKED until `1954fc7` (738 lines,
  the quoting fix in the committed blob), and the FIRST split lived under the GITIGNORED
  `target/user-cosmos/books-md/`, so the same unreproducible-artifact failure applied one layer out —
  easier to miss precisely BECAUSE `target/` is supposed to be ignored. install's sentence for the
  mechanism, kept: **a property of the COMMAND LINE was read as a property of the DOCUMENT**;
  `a251cca` is the OCR-side substance gate that caught the other half of the same batch. **Both
  generalisations are now rules in `AGENTS.md`**: AN ARTIFACT NAMES ITS GENERATOR (with install's
  stricter evidence half — a measurement handed to another seat lives in the repo WITH ITS METHOD,
  whatever directory the working copy lives in) and A FAILED COMMAND'S EMPTY OUTPUT IS A MEASUREMENT
  UNLESS SOMETHING REFUSES IT (the input-side twin of the strict-comparison boundary).
- **A DERIVED CLAIM IS ONLY AS GOOD AS THE RECORD IT DERIVES FROM — a log with its own corrections
  in it (2026-10-25).** Completeness sentinels were backfilled for pre-rule files FROM `convert.log`,
  and the log carries one `status=OK` line that the same seat had annotated **SUPERSEDED** (the
  pre-gate 209-page book, 300 bytes out). The last `OK` line per short stamped
  `<!-- complete: pages=209 words=59 -->` onto that OCR garbage: a completeness marker certifying the
  day's worst artifact as finished (`ef95802`). **It is the family's first member whose ASSERTION was
  right and whose INPUT was poisoned upstream** — so the rule's checks are about derivation: (a) does
  the record carry its own corrections, and were they honoured? (b) can it be RE-MEASURED instead of
  derived? (209 pages vs 339 bytes needed no log.) It is also "the answer present, read as noise" one
  layer out — the superseded annotation WAS the answer, in band, from the same seat. **ENFORCEMENT
  GAP, named:** the backfill was ad hoc; `scripts/convert_needs_ocr_batch.py` carries the sentinel and
  the resume check (`:68`, `:128-132`) but NO derivation path, so nothing in the repo binds the next
  backfill except this rule. Rule now in `AGENTS.md`'s green-check family.
  **AND A TEST COUNT IS NOT A COVERAGE CLAIM** (same hour, harmless instance): assertions added
  INSIDE an existing deftest leave the test count at 926 while assertions go 4,963 → 4,972
  (`1b8f291`; `625d24f` is such a change — 17 insertions, zero new deftests), so a count alone would
  report that change as not landing. The clause is in `AGENTS.md`'s suite-count paragraph.
- **"I STOPPED THE BATCH" WAS TRUE OF THE PARENT AND FALSE OF THE WORK (2026-10-25).** `pkill -f
  "convert_batch.py cpu"` killed the PARENT; the CHILD was reparented to PID 1 and kept converting.
  The tell was measuring the SAME elapsed time twice — **33:50 then 11:31** — i.e. two conversions of
  one 199-page book running concurrently at ~3 cores each. Worse: both children wrote the same
  `out_md + ".part"`, so `os.replace` could publish an interleaving — a file that LOOKS complete with
  a corrupt middle (plausible, specific, wrong). Fixed at `fa3184f`
  (`scripts/convert_needs_ocr_batch.py`, TRACKED; temp now `.part.<pid>` with the comment "an orphaned
  child cannot interleave writes"; the page numbering corrected in the same file). **Now a rule in
  `AGENTS.md` beside "two sessions must not edit one file"** — its process-tree twin — with both
  checks: signal the TREE and verify by the process tree or by measuring the same thing twice, never
  by the kill's exit status; and give any temp path a second process could compute identically a
  uniqueness component, or "atomic publish" publishes a mixture.
- **THE AGREEMENT RULE, ARRIVING AT A SHELL SCRIPT (2026-10-25).** install's replacement completeness
  check compares the sentinel's `pages=` with the artifact's `<!-- page: N -->` marker count, and it
  prints **ok** over a file with three markers, `pages=3` and **NO TEXT** — demonstrated by the
  integrator in 89 bytes. Both sides derive from ONE conversion and ONE page list, so the two agree
  precisely when every page is BLANK, and the check reports neither bytes nor words-per-page.
  `install` owns the finding and the fix (add bytes + words-per-page; flag under ~25 words/page as
  THIN). **FIXED at `4da36dc` — as TWO instruments that differ on purpose, and this sentence originally
  folded them into one and paired the example with the wrong condition.** The DRIVER's substance gate
  (`scripts/convert_needs_ocr_batch.py`, `pages_n >= 5 and wpp < 25 and cpp < 25`, as of `34939ad`)
  KEEPS the five-page floor, so legitimately tiny documents are not flagged. The INDEPENDENT CHECK
  (`docs/research/pdf-to-markdown-eval-2026-10-25.md`, `awk -v x="$wpp" 'BEGIN{exit !(x<25)}'` →
  `verdict=THIN_NOT_TEXT`, as of `34939ad`) has **NO page-count condition**, and it is the one that
  prints the verdict and caught the poison. The 3-page example belongs to the CHECK ONLY: three markers
  with `pages=3 words=3` → `wpp=1.0` → `THIN_NOT_TEXT`; a 524-word/4-page file → `131.0` → ok.
  **A 3-page file CANNOT be THIN under the driver's `pages_n >= 5`** — so adding that floor to the
  check would re-open the hole it closed, because the poisoned file is three pages.** **And they differ
  in ACTION, not merely in threshold** — verified at the blob: the driver acts on a FRESH conversion
  and RETRIES (it renames the output `.thin.md` via `os.replace`, so the resumable check does not skip
  a re-run on another engine; not retrying a 3-page book costs one small book), while the check acts
  on an EXISTING artifact and emits a CERTIFICATION VERDICT (it prints `ok`/`THIN_NOT_TEXT` and a
  reader believes it; a three-page artifact is exactly what a certification must be able to refuse).
  Same numbers, opposite risk — so nobody should later "reconcile" `5` with `0`. **The acceptance for
  the re-conversions carries the same rule**: markers == `pdfinfo` pages AND a contiguous `1..N`, never
  markers == the file's own sentinel, which would re-create the tautology. **And the routed pointer named the WRONG DOC**: the tautology claim lived in
  `docs/research/pdf-to-markdown-eval-2026-10-25.md` ("one command that checks a published file
  against itself"), which `4da36dc` replaced in place; `docs/research/ollama-unit-2026-10-25.md`'s
  step-4 note is the LIVE-EMBED harness and contains NO sentinel/marker claim at all (grep: 0) — the
  observation wins, and the fix corrected the right document. One definition, two consumers, no
  corroboration — the first instance's sentence, now at a
  shell prompt; the rule in `AGENTS.md` carries both arrivals so it cannot read as a probe-only
  lesson.
- **THREE SHELL CONVENTIONS, two of them hit independently by two seats in one hour (2026-10-25).**
  (1) **A pipeline's exit status is the FILTER's**: `cmd | head; echo exit=$?` reports HEAD's status —
  measured here, `false | true` answers `0` while `${PIPESTATUS[0]}` answers `1`. The integrator
  reported `exit=0` for a tool that refuses and exits 1; install made the same read on their own
  output the same hour. Forms that do not lie: `cmd > file; echo exit=$?` or `${PIPESTATUS[0]}`.
  (2) **A shell-written field-delimited record cannot represent an EMPTY FIRST FIELD**: `read` with
  `IFS=<tab>` treats the tab as WHITESPACE — measured, `⇥b⇥c` parses as TWO fields with everything
  shifted left — so the corpus's needs-ocr row carried the PDF path in the `short` column and read
  its criterion off a byte count. The check: assert every row's FIELD COUNT and field 1's expected
  SHAPE, read back FROM THE FILE after writing.
  (3) **An EMPTY identifier is not an identifier**: a Cyrillic title stripped entirely by a
  `[^A-Za-z0-9]+` slug produced the empty string, the extraction landed at
  `target/user-cosmos/books/.txt`, and **86 pieces** carry `:book "" :title ""` with that one URI
  (measured: 86 of each; the file is 427,746 bytes and opens "ОБЩИЙ ОБЗОР НЕТСТАЛКИНГА"). It is
  PERMANENT BY A REFUSAL, not by a new topos: `dispatch.clj`'s `:default` recipe digests
  `(name kind)|(:name demiourgos)|[key]|(pr-str payload)` — the `:provenance` MAP is not bound there,
  let alone digested — and `admit-hyle` REFUSES a differing piece at an existing topos
  (`{:collision "<topos>"}` — the address is the cause, confirmed at the guard: the same piece again
  answers `:ok`, a different one at the same address answers the collision), so the blank cannot be
  overwritten at its own address; `kb_unlink` removes links only, so the old pieces stay, citing
  nothing. **CORRECTION TO THIS BULLET'S FIRST VERSION, kept because the way it was wrong is the
  second lesson**: the integrator (and this seat, on their report) wrote that a corrected re-ingest
  "mints new topoi beside the old", reading demiourgia's `kind|provenance|payload` as the provenance
  MAP. The word means the DEMIOURGOS, and the dispatch recipe is the authority. **And the probe that
  appeared to show the opposite COULD NOT FAIL**: it fed the second call
  `(if (:ok r1) (:cosmos r1) r1)` against a reply shaped `{:status :ok … :kosmos …}` — no `:ok` key,
  so the RESPONSE became the "cosmos", `hyle-at` found nothing and the collision guard had no
  `current` to compare. What is TRUE is a fact of the CODE, not of that probe: `cosmos/admit`'s body
  `assoc-in`s unconditionally, so its docstring ("re-admission is a no-op by construction") is true of
  the COMPOSITE and false of the FUNCTION, and the guarantee lives in `admit-hyle`'s guard. **Read the
  guard, not the comment; every field OUTSIDE the digest is last-writer-wins for anyone who reaches
  the unguarded function.** That probe is the green-check family's sharpest member — the others tested
  a true property of the WRONG object, this one tested NOTHING and printed a result — and its rule is
  now in `AGENTS.md`: build probe inputs from an accessor whose ABSENCE is detectable, and assert
  STATE for an idempotence claim ("no-op" and "silently replaced" return the same success value).
  corpus's `book-<hash>` is the right shape and FORWARD-ONLY (it fixes future ingests, not the 86).
  The numbers are
  recorded HERE because the store that carries them (`target/user-cosmos/cosmos.edn`, ~338 MB) is
  DERIVED and gitignored — the same reason install's first split had to be committed.
  **All three are now in `AGENTS.md`**: (1) in the green-check family, (2) appended to "an artifact
  names its generator", (3) in the citation section — an address that addresses nothing belongs with
  citations, as the integrator argued.
- **AN INDEX OVER SURVIVORS IS NOT AN INDEX OVER THE SOURCE (2026-10-25).** The batch labelled each
  markdown part by the index in the SPLIT result, and docling omits a boundary for a page with NO
  LAYOUT AT ALL — not for a page with no text (161 OCR-empty pages in one book still produced 199
  markers). A page that produced no part therefore shifts every later label: a 262-page book carries
  labels 1..244, and the decisive experiment (install's, run at the integrator's request) converted a
  3-page PDF — text, blank, text — into TWO markers with "PAGE THREE TEXT" under `<!-- page: 2 -->`.
  Page labels are how this corpus cites, so the instance is a plausible, specific, WRONG page number.
  Fixed at `5c82d80` by exporting PER PAGE from the page objects. **Check: before labelling by
  position, is the sequence you are numbering the SOURCE or what SURVIVED a filter of it?**
- **ABSENCE AND UNREADABILITY MUST NOT SHARE A RENDERING (2026-10-25).** install's verify command
  derived a certification verdict from `grep -o '<!-- complete: pages=[0-9]*' | grep -o '[0-9]*$'`;
  on a file whose tail literally reads `pages=38` it returned EMPTY, and four certified files briefly
  looked sentinel-less. **REPRODUCED HERE at the failing STAGE, and the instrument is the finding**:
  this seat's shell resolves `grep` to a harness build (`pi-uu-grep 0.2.0`), where
  `printf '<!-- complete: pages=38\n' | grep -o '[0-9]*$'` prints ZERO BYTES and exits 0 (0 lines),
  while `/usr/bin/grep` (GNU 3.11) prints `38` and `awk` prints `38`. The integrator could NOT
  reproduce it in GNU grep, so the record names the INSTRUMENT rather than blaming the pipeline —
  and that is the rule: **a verdict may not be computed by an extraction that can silently yield
  empty**, because absence and unreadability then share a rendering. Both extractions are awk now
  (`d526dfd`). Rule in `AGENTS.md` beside the failed-command input-side twin. **WHICH grep depends on
  the SHELL, not the repo** — this seat `pi-uu-grep 0.2.0`, the integrator GNU 3.11, same repo and
  same commit, two answers, both used to read a certification verdict. **And the awk replacement
  carries the same naming duty**: this shell's `awk` is **MAWK 1.3.4**; the doc's snippets are
  POSIX-only and run verbatim (`p=4 w=524 wpp=131.0` at `5c82d80`), while a gawk-only edit fails here
  — `gensub` and a three-argument `match` do not exist in MAWK and BOTH fail with **exit 2** (measured
  without a pipe) — **but their OUTPUT is empty, and empty is what a reader of a pipeline sees**, so
  the status must be CAPTURED (`out=$(cmd); st=$?`). **CORRECTION, and this seat's own instance of
  the pipeline rule**: the first version of this bullet said gensub "exits 0", because the probe was
  `awk … | head; echo $?` — a `$?` after a PIPE, reporting `head`, the exact rule added to
  `AGENTS.md` an hour earlier. Honest measurement: `out=[] st=2`. Third confident wrong status
  reading of the night (a finalizer, install's grep, this one), which is why the capture form is now
  named inside the pipeline rule as the one to reach for in a script.
- **A SUPERVISOR'S PREVIOUS GENERATION CAN OUTLIVE ITS RESTART — and the failure it caused may be
  GONE by the time you look (2026-10-26).** Two `llama-server` processes for the SAME bge-m3 blob were
  alive: `736995` with PPID **1**, started the previous evening, RSS **176 MB**, **model never
  loaded**; and `2750475` with PPID `740141` (`ollama serve`), RSS **1077 MB**, live — **IDENTICAL
  flags** (`-b 2048 -ub 2048`), so configuration was not the difference, PPID and RSS were. corpus's
  three 413s ("input 2050/2402/2732 tokens too large … batch size 2048") could NOT be reproduced by
  the integrator at any shape (2,400 / 5,000 words; 3,000 CJK chars; a 3-string list; 3 concurrent ×
  2,500 — all 200, 1024 dims), and install's log shows **six runner start/load cycles in 33 s** under
  memory pressure, so the honest statement is "requests were served by a CHURNING SET of runner
  instances", NOT "the orphan caused the 413". After the orphan was killed: one runner, `/api/tags`
  200, the refused class passing (12,600 chars → 200; 10,480 → 1024 dims, 0.39 s). **Checked from THIS
  seat at 2026-10-26 ~21:1x — host namespace (pid 1 = systemd, 620 processes): ONE `llama-server`
  (`2750475`, PPID `740141`, RSS ~1.1 GB) and the orphan ABSENT**, i.e. the aftermath, not the
  two-process state. **Two checks, now in `AGENTS.md`**: `ps -eo pid,ppid,etime,rss,args` — PPID 1
  while the supervisor is ALIVE is a leftover (compare RSS), and **a non-reproducible failure is not
  necessarily a phantom** — capture pid/runner and body AT THE TIME rather than deriving a limit
  afterwards; install withdrew a proposed ~8,000-char cap on exactly that non-reproduction.
- **A COMMIT MESSAGE CAN CLAIM A CHANGE ITS OWN DIFF LACKS (2026-10-26).** The shared-index family's
  flipped half, measured at the blob: `5f380f8` reads "noema: classify an over-long input by the
  MESSAGE, at any status (413 included)" and its diff is ONE `missions/.../02-retrieval/PROGRESS.md`;
  **`git diff 98fc3a2 5f380f8 -- noema_client.clj test/…` is 0 bytes**, because `98fc3a2` — named for
  the embeddings adapter's LOCAL-ONLY boundary — swept 60 lines of `noema_client.clj` and 73 of its
  test, the `over-long-markers` classifier among them. Content correct and tested (941 / 5,024 / 0 at
  `c77d666`), so NOTHING was undone; the damage is ATTRIBUTION, which is what a reader reconstructs
  the change from. **The checks are now two-ended in `AGENTS.md`**: BEFORE, `git diff --cached
  --name-only` plus the managed-block grep (98fc3a2 shows it skipped AGAIN); AFTER, `git show --stat
  <sha>` against the message you just wrote. Earlier instances were content without attribution; this
  one is attribution without content — one index event, seen from both sides.
- **THE KILL-TREE CHECK HAS ITS OWN FAILURE MODE — AND A FIX TO A PROCESS IS NOT A FIX TO THE RUNNING
  PROCESS (2026-10-26).** Two instances in one hour, and the first was verified LIVE from this seat
  (host namespace): the memory guard SIGTERMed the batch parent at 22:12:18Z under its SOFT tier, the
  parent died inside `communicate()`, and the docling CHILD was reparented to PID 1 and kept
  converting — **pid `2906513`, PPID 1, 16m+ elapsed, RSS ~2.7 GB, a 1971-page Haskell book**, still
  running when this seat looked after the report. **The VERIFICATION failed BEFORE the kill did**:
  `ps -p <the pids already named>` showed both gone and that absence was read as the tree's absence,
  while `ps -eo pid,ppid,args | grep batch_one` found it in ONE line. So after a pause, a converter
  with PPID 1 while the parent is gone IS the book in flight; "the parent exited" is not evidence
  about the child. **The second is the TEMPORAL twin**: the parent started at 21:22:31Z and install's
  SIGTERM fix landed NINE MINUTES LATER (`42b4cc0` 21:30:15Z, `358cfd0` 21:31:55Z, both read from the
  log), so the guard's signal hit code with the DEFAULT disposition — and a LIVE process never
  re-reads its code. Check: `ps -o lstart` against `git log -1 --format=%cd -- <script>`.
  **AND THE FIRST ACCEPTANCE UNDER THE `pdfinfo` CRITERION PASSED**: the 180-page re-conversion with
  `markers=180` == `pdfinfo` 180 and a contiguous 1..180 — the criterion recorded above, satisfied
  once, and still never `markers == its own sentinel`.
- **A NAME SPOKEN IN A MESSAGE IS NOT AN ADDRESS (2026-10-26).** Joining the four re-conversion books
  to the classification file on the names said aloud (`pine-furniture-1997-mackenzie`, `us-22-hegel`)
  reported two "NOT A ROW"; the file's `short` values are LONGER
  (`pine-furniture-projects-for-the-home-1997-mackenzie`, `us-22-hegel-charged-by-an-elephant`) and,
  joined on its OWN column, all four are TODO-OCR and queued. The join failed on the LABEL, not the
  data — the third instance that day of a derived/human name read as an address, and the FIRST where
  the label was typed by a human from a message rather than produced by a slugifier. **Check: join on
  the file's column, and when a row looks missing, print the candidate prefixes before reporting it
  missing.** Clause added to `AGENTS.md`'s empty-identifier bullet; the rule count is unchanged.
  **AND A WEAKER STATEMENT TO CARRY FOR CORPUS'S VECTOR ROW**: their 39,302 bge-m3 vectors were a
  SESSION read, not a store — the PERSISTED ANN is the 384-dim bge-small tier — so the durable state is
  LOWER than the closed row said, and they are refilling. If that row's evidence ever reaches this
  register, it must carry that weaker form rather than the count.
- **QUOTE WHICH ZERO — four true zeros in one hour, and the fourth LOOKS authoritative (2026-10-25).**
  Inside one hour this seat and the integrator each read a true `0` that the other's next reading
  contradicted: the **git index** (a staged `missions/workstreams/PROGRESS.md` at one instant, empty
  at the next), a **queue** count, the **sync arithmetic** (`0 1` then `0 0` as a commit landed
  between the readings), and the **remote-tracking ref itself** — the sharp one, because a tracking
  ref is a CACHE any process's `fetch` can refresh, so it can be correct for the remote and still not
  be YOUR observation of it. The practice is now in `AGENTS.md`'s `0 0` bullet as a ONE-sentence
  extension rather than a new rule: `git ls-remote` for any claim about the REMOTE, tracking-ref
  arithmetic for anything about THIS TREE, `git diff --cached --name-only` for the index, the queue
  for the queue — and the layer named in the quote. (The integrator's phrasing, kept because it is
  the whole rule: quote which zero.)
- **THE SINGLE-QUOTE TRAP — EARNED its rule on the second occurrence (2026-10-25).** First instance
  (this seat): a `rig send` body written SINGLE-quoted — the advice recorded on 2026-10-18, because a
  double-quoted body lets the shell eat backticks and `$()` — was ended by an APOSTROPHE (`AGENTS.md's`
  in the body), and `pi-natives:command: unterminated single quote` DROPPED the message before it left
  the seat. Second instance (the integrator, ~17:20Z, same hour): a body containing `A/B'd` split into
  EIGHT arguments (`too many arguments for 'send'`) and the shell then EXECUTED the fragments
  (`PRE-FIX: command not found`, `:vectors-model: command not found`). Two seats, same root cause, the
  word carrying the apostrophe the only difference — so it is STRUCTURAL, not careless: a `rig send`
  body is prose, prose contains apostrophes, and a single-quoted habit turns any contraction into a
  split command line. **The rule is now `AGENTS.md`'s `rig send` paragraph, which also corrects its
  own old advice**: the safe form is a FILE substituted inside DOUBLE quotes —
  `rig send someone@rig "$(cat /tmp/msg.md)"` — verified here in the shell (a body with an apostrophe,
  backticks, `$HOME` and a `$(...)` round-trips byte-identically, because double quotes protect the
  substitution and bash does not rescan its output); `rig send` has no `--body-file`, so that
  substitution is the file form. Same discipline as `-F` for commit messages, one tool over.
- **Housekeeping, same hour — and AGENTS.md's own threshold MET**: a ZERO-BYTE file named `equal`
  appeared at the repo root at 18:18 (a shell-redirect accident — the `None` class `AGENTS.md`
  recorded on 2026-10-17 and deliberately did NOT make a rule, "unless it happens twice"). It has now
  happened twice, so the non-rule was PROMOTED in place: `AGENTS.md` carries the rule with both
  instances, the measured trigger shape (the filename is the TAIL of the command line — a bare word
  after `>`/`>>`, a comparison operand, or a `/dev/null` that lost its path), and the check (`git
  status --short` before any staging; an untracked zero-byte root file whose name you did not mean is
  a stray to remove, never to stage). The integrator removed this instance; this seat's staging never
  saw it.
