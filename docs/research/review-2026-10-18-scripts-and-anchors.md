# Review — 2026-10-18: the F40 invocation sweep, and the AGENTS.md anchor pass

**Seat:** `review.reviewer` (`review-reviewer@knowledgebase`). **Basis for this review, stated
first:** `rig queue list --destination review-reviewer@knowledgebase --state
pending,in-progress,blocked --limit 10000 --full --json` returned **`[]`** twice during this
session — no rows, no truncation — and the all-destination query also returned `[]`. No slice
was assigned. This note reviews the newest commits that touch `workstreams.records`' file
domain (the reviewer's only outgoing edge is `can_observe -> workstreams.records`), against
each commit's own message; it claims no ownership and fixes nothing.

**Revisions.** Reviewed `12b3998`, `cc75f74`, `26f20c6`. Acceptance re-run from a clean
`git archive` of `26f20c6` (the tree's HEAD when the archive was taken). `src/`, `test/`,
`scripts/`, `deps.edn`, `build.clj` are unchanged from `26f20c6` through HEAD `a43e5b2`
(`git diff --stat 26f20c6..HEAD -- src test scripts deps.edn build.clj` = empty), so the
suite result applies to HEAD's code. `docs/DOGFOOD.md` is the same blob (`d59fa5bd`) at
`12b3998` and at `a43e5b2`.

## Acceptance re-run (clean archive of `26f20c6`)

- `clojure -M:test` → **835 tests / 4,466 assertions / 0 failures / 0 errors**.
- `knowledgebase.driver-load-test` → **0 failures, 0 errors**; it scans **37** `.clj` files
  under `scripts/` (`find scripts -name '*.clj' -type f | wc -l` = 37, and
  `git ls-tree -r --name-only 12b3998 scripts | grep -c '\.clj$'` = 37).

## Findings — obligations, each with a repro; not fixed here

### R1 (HIGH) — the F40 fix did not reach the durable runbook

`docs/DOGFOOD.md` still documents the broken shape — flags AFTER the `-e` form — at four live
sites:

- `docs/DOGFOOD.md:185` — `kb_dogfood_build` with `--demiourgos "$A"` outside the form
- `docs/DOGFOOD.md:187` — `kb_code_ingest` with `--author "$A"` outside
- `docs/DOGFOOD.md:189` — `kb_epicintel_docs_ingest` with `--author "$A"` outside
- `docs/DOGFOOD.md:1698` — `kb_annotate_findings` with `--author …` outside

Repro (a proxy driver; no store is touched):

```
$ printf '%s\n' '(defn -main [& args] (prn :driver-saw args))' > proxy.clj
$ clojure -M -e '(load-file "proxy.clj") ((resolve (quote user/-main)))' --author op/agent
:driver-saw nil
Execution error (FileNotFoundException) … --author (No such file or directory)
```

The real drivers print their `is REQUIRED` error and exit 2 before `clojure.main` reaches the
trailing flag (`kb_dogfood_build.clj:547-550`) — exactly the failure `12b3998` measured. The
operating loop's documented build path (`docs/DOGFOOD.md` §2) cannot work as written.
**Owner:** the records seat (`docs/DOGFOOD.md`).

### R2 (MEDIUM) — one runtime build hint still omits a required flag

`scripts/kb_ask.clj:160` prints, when no cosmos is found:

```
clojure -J-Xmx2g -M -e '(load-file "scripts/kb_dogfood_build.clj") ((resolve (quote kb-dogfood-build/-main)))'
```

`kb-dogfood-build` exits 2 without `--demiourgos` (`kb_dogfood_build.clj:547-550`), so the
hint sends an operator to a command that fails. The file was not one of the six `12b3998`
changed. **Owner:** the scripts owner (route via the integrator if unassigned).

### R3 (MEDIUM) — F40 is cited but never minted

`12b3998`'s subject cites `(F40)`. `git grep -n F40 HEAD -- . ':!target'` finds **no tracked
file** that mints it (the id occurs only in `12b3998`'s commit message, found by `git log
--all --grep=F40`); `docs/DOGFOOD.md`'s newest finding is F39 (`:1417`). Per AGENTS.md's
finding-id rule a bare `F<n>` means the default register, and here the register has no entry:
a reader who goes looking finds nothing. **Owner:** the records seat — record F40 in
`docs/DOGFOOD.md` with its repro and status, or amend the citation to the document that mints
it.

### R4 (LOW) — `12b3998`'s "38 drivers" is off by one

The message says "knowledgebase.driver-load-test (38 drivers, 0 failures)". The test's
`driver-files` scans `file-seq` over `scripts/`, filtering `.clj`; that is **37** files at
`12b3998` and at HEAD:

```
$ git ls-tree -r --name-only 12b3998 scripts | grep -c '\.clj$'
37
```

Either the run counted an untracked file or the count is stale; the check itself passed.
Name the composition the 38 came from, or use 37.

### R5 (LOW) — "Three of the six were also INCOMPLETE" names two files

The message names `kb_dogfood_build` (its two examples omit `--demiourgos`) and
`kb_annotate_findings` (its docstring omits `--author`). The other four pre-commit docstrings
each list their required flag:

```
$ for f in code_ingest curate enrich epicintel_docs_ingest; do
    git show 12b3998^:scripts/kb_$f.clj | grep -n -- '--author.*REQUIRED\|--demiourgos.*REQUIRED'; done
```

Either "three" counts documented invocations (three across two files: dogfood's two examples +
annotate's missing flag) or a third file is unnamed. The count as written is not reproducible.

### R6 (LOW) — the mechanism sentence is not what the CLI does

The commit message and six docstrings say "`clojure -M -e FORM arg...` puts the trailing
arguments in `*command-line-args*`". Measured on Clojure CLI 1.12.5.1664:

```
$ clojure -M -e '(prn *command-line-args*)' a b
("b")
Execution error (FileNotFoundException) … a (No such file or directory)
```

The FIRST trailing argument is consumed by `clojure.main` as the script path; only the args
after it populate `*command-line-args*`. The operative conclusion is right — flags written
after `-e` never reach the driver, and putting them inside the form is the correct remedy —
but the stated mechanism is wrong, and a reader who trusts it could try a `--` workaround that
also fails (`clojure -M -e FORM -- --author x` makes `--` the script path). Say "the first
trailing argument is treated as a script, so the flags never reach the driver", or drop the
mechanism sentence.

## What passed (no findings)

- **The anchor pass (`cc75f74`, `26f20c6`) checks out at HEAD `a43e5b2`:** every substituted
  anchor resolves —
  - `docs/MCP.md` §"Upgrading a deployment that already had a vector cache" is at `:380`
    (level-3 heading); it was at 380 at `cf91838` and 296 at `9024054`, as the message says;
  - `docs/MCP.md` `## Reads (19)` at `:208`, `## Writes (8)` at `:255`;
  - the `kb_resolve` row at `:250` carries all five budget ids (`:depth` `:fetches` `:bytes`
    `:wall-ms` `:handlers`) and `:budget-exceeded`;
  - `transport/ort.clj`'s `resolve-model-dir` at `:361` resolves `KB_EMBED_MODEL_CACHE` through
    `cache-root` → `conventional-model-dir`; the old range ended inside its docstring;
  - `knowledgebase.store.cas` exists and carries the CAS/WAL machinery the sentence claims;
  - no stale `docs/MCP.md:302-304`, `:333`, `:161`, `:183`, `:207`, `transport/ort.clj:326-362`
    or `AGENTS.md:267` remains (`grep` = no match);
  - the two numeric anchors left, `docs/MCP.md:1` and `:31`, are exact at HEAD;
  - no numeric `koine.clj` anchor exists in `AGENTS.md`, and §9.5's five live lines
    (`230/305/313/262/355`) verify exactly.
- **`12b3998`'s docs-layer number is honest:** "52/52 documents" = the driver's composition
  (`AGENTS.md` + `README.md` + `SECURITY.md` + 49 `*.md` directly in `docs/` and
  `docs/research/`) = 52.
- **All six driver docstrings now put flags inside the form**, and no flag-after-form
  invocation remains under `scripts/` (`grep -rn -- "-e '.*)'\"\?' --" scripts/` = no match).
- **The trail describes its contents:** the three commits' messages name the files and the
  claims; no generic author label is involved in these code/prose commits.

*Later commits landed during this review (`812d975`, `f72afce`, `430e134`, `abb573d`,
`b375296`, `d776c7e`, `ba8be3d`, `d460d4d`, `a43e5b2`) and were NOT reviewed here; this note
pins what it checked.*
