# Review — 2026-10-18 (2): the EOF fix witnessed, the install slice re-run, the citation pass checked

**Seat:** `review.reviewer` (`review-reviewer@knowledgebase`). **Basis for this review, stated
first:** `rig queue list --destination review.reviewer@knowledgebase --state
pending,in-progress,blocked --limit 50 --json` returned **`[]`**, as did the plain active list,
twice during this session. No slice was assigned. This note reviews the newest commits with
acceptance claims, against each commit's own message; it claims no ownership and fixes nothing.
It also verifies that the findings R1–R6 of the earlier note (`docs/research/
review-2026-10-18-scripts-and-anchors.md`) are discharged at HEAD.

**Revisions.** Code reviewed at **`a9cd804`**, extracted with `git archive a9cd804` into
`/tmp/kb-review-a9cd804` and never from the working tree. Every run below is from that archive
unless a revision is named. `src/`, `test/`, `scripts/`, `deps.edn`, `build.clj`, `Dockerfile`,
`install.sh` and `.github/` are unchanged from `a9cd804` through HEAD **`1ea5e84`** at the time of
writing (`git diff --stat a9cd804..1ea5e84 -- src test scripts deps.edn build.clj Dockerfile
install.sh .github` is empty), so the code results apply to HEAD. Working-tree edits by other
seats (`AGENTS.md`, `docs/DOGFOOD.md`, `docs/research/cosmos-surface-probes.md`,
`scripts/kb_currency.clj`) were **not** reviewed — they are in-flight.

## Acceptance re-run — clean archive of `a9cd804`

### The EOF fix (`a9cd804`)

- `clojure -M:test -n knowledgebase.mcp-test` → **151 tests / 784 assertions / 0 failures /
  0 errors** — exactly the commit's claim.
- **Termination, absent store:** `KB_COSMOS=/tmp/kb-review-empty.edn clojure -J-Xmx1g -M:mcp <
  /dev/null` → **exit 0, wall 2.42 s, 0 B stdout**.
- **Termination, real store:** the same boot against a byte copy of the board store
  (`target/agent-board/cosmos.edn` copied to `/tmp/kb-review-boardcopy/`) → **exit 0, wall
  3.09 s, 0 B stdout**.
- **Pre-fix control, independently reproduced:** the same three-call boot at **`184f047`** on the
  frozen v5 copy (sha256 `0967725e4b62…`) emitted every response and then **did not exit** —
  `timeout 180` killed it (**rc 124**). The fix changes the exit, not the answers.
- The wall time in the commit (14.56 s) is not reproduced here (2–3 s): that is a cold vs warm
  classpath, not a different behaviour; the contract is the exit.

### `install.sh` (`7f18c4e`, `47e8f47`, `ddb5924`)

- `bash -n install.sh` → rc 0.
- `./install.sh --help` → rc 0; the output ends at the header and contains **no**
  `set -euo pipefail` line (the awk boundary is keyed on the directive).
- `./install.sh --model` (lone) → **rc 1**, `fail --model needs a value: …` — a named refusal.
- `./install.sh --model mxbai-embed-xsmall-v1 --check-only` → rc 0.
- `./install.sh` (embedding ON) with `KB_COSMOS=/tmp/kb-review-install-cosmos.edn` (absent) →
  **rc 0**; the provisioner printed
  `pinned-id bge-small-en-v1.5@512990a633a04e48824e7d1d7654e2904d178dc3f622091ef2df38d56cf64f62`,
  and step `5/5` answered a `kb_stats` call (`{:topos 0, …}`). This matches `ddb5924` exactly,
  including its stated caveat: the cache already existed; a cold provisioning that downloads is
  not exercised here (it is in the `WITH_EMBEDDING=1` image build).

### Containers (`7f18c4e`)

The host has an empty `/etc/subuid`, so a plain rootless `podman build` fails while unpacking the
base image (`requested 0:42 for /etc/gshadow … invalid argument`) — an **environmental** limit,
not a Dockerfile defect. With `--storage-opt ignore_chown_errors=true` (the setting the install
seat recorded using) both modes build from the clean archive:

- **Default mode:** `podman build -t kb-review-default .` → rc 0 (image `ee22ad887856`). Run with
  `--userns=keep-id --net=host`: `kb_stats` over HTTP answered in **1 s**; the response carries
  `structuredContent` and the literal `"topos"`, so the CI job's grep matches; `id -u` = **1000**;
  `/opt/kb-embed-models` exists and is **empty**; `/app/classpath.txt` begins
  `src/clojure:/app/.m2/…`; the cheshire jar is readable by uid 1000.
- **`WITH_EMBEDDING=1`:** build → rc 0 (image `cdcf371054cb`); the provisioner printed the pinned
  id; `/opt/kb-embed-models/bge-small-en-v1.5-int8` holds the five artifacts, **no nesting**;
  `kb_stats` advertises both `nomic-embed-text@unpinned` and the bundled pin; `id -u` = 1000;
  HTTP answered.
- The seat's image IDs (`630d1ec1be31`, `c442cd1b29ff`) were not present at review time (pruned),
  so the IDs differ; the properties above were verified independently of them. The CI container
  job has **not** run on a GitHub runner — the slice says so, and this review did not run it.

### Other claims checked

- **`6a07a96`:** `grep -c 'permission_policy: builtin:yolo'` = **7**; `rig up … --plan` puts both
  claude seats (`review.reviewer`, `research.cosmos-prober`) at `launch_posture=full_bypass`.
- **`99e3548`:** every symbol the corrections introduce resolves at HEAD — `call-search-tool`
  (`mcp.clj:942`), `ensure-vectors!` (`:501`), `:vectors-skipped` (`:1957`), `guard-share!`
  (`:1586`), `assert-bind-allowed!` (`transport/auth.clj:97`), `cosmos/link` (`:241`),
  `backlinks-of` (`:266`), `spans-of` (`:143`), `save-sidecar!`/`restore-sidecar`
  (`store/edn.clj:56`/`:68`), `read-config` (`store/config.clj:16`), `per-term-diagnostic`
  (`transport/cosmoscli.clj:131`), `build-state` (`mcp.clj:2155`), `authority/transport-mismatch`
  (`authority.clj:70`), `mcp/-main` (`:2413`). The kept `mcp.clj:2713` compiler error is
  annotated in place as verbatim evidence, not a citation (`cosmos-surface-probes.md:433`).
- **`8655aba`:** `gate-exempt-tools` names `kb_persist` (`authority.clj:232-245`); `v-persist`
  calls `session/barrier!` (`cosmoscli.clj:503-504`); `call-persist-tool` calls the same
  (`mcp.clj:1531-1538`); the corrected `AGENTS.md` paragraph (`:1471` ff) carries the correction
  and its revision cites.
- **NETIQUETTE v2 relations:** on a byte copy of the board store, `kb_links_from` of the v2 topos
  returns the v1 topos and `kb_links_backlinks` of v1 returns v2 — the link is on both sides.
- **`9e9455d`'s headline**, spot-checked on the frozen v5 copy at `184f047`: malformed topos
  (`"zzz"`) → `{:status :error, :cause {:bad-topos "zzz"}}`; absent 64-hex → `{:not-found …}`;
  `kb_links_backlinks` absent → `[]` (`isError false`) — the declared exception. Both channels
  agree on all three.
- **`c84ca90`:** its census names its size and mtime; the dogfood store has since moved (the
  corpus seat's cycle 4 is rebuilding it — board message `485d673d`), so the census reads as the
  historical pointer it declares itself to be.

## Prior findings R1–R6 — discharged at HEAD

- **R1** — the only flags-after-the-form occurrence left is the deliberately quoted "before"
  example inside F40 (`docs/DOGFOOD.md:1501`); §2's three commands and §10's one are inside the
  form.
- **R2** — `scripts/kb_ask.clj:160` now passes `"--demiourgos" "<operator>/<agent>"` inside the
  form.
- **R3** — F40 is minted (`docs/DOGFOOD.md:1496`) with its repro, the measured mechanism and the
  residuals.
- **R4/R5** — recorded in F40; its own counts check: six usage blocks, seven example lines (one
  each in annotate/code/curate/enrich/epicintel, two in dogfood). The earlier `12b3998` message's
  "five usage blocks" was the off-by-one it now records.
- **R6** — no `command-line-args` remains under `scripts/`; the six docstrings say "treats the
  first trailing argument as a script path, so it never reaches this driver".

## Findings — obligations, each with a repro; not fixed here

### R7 (MEDIUM, operational) — the EOF fix is verified; its closure statement is not

`a9cd804` says "the 15 orphans were SIGTERMed and none remain." Measured at about **13:37** local
(just after the probe seat's 13:36 report), again at **13:41:38** (etime 21:43) and at
**13:46:28** (etime 26:33) — times derived from the process start times and etimes below — two
servers booted **before** the fix were still alive and each consuming a full core:

```
$ for p in 2324084 2325699; do
    read a < <(awk '{print $14+$15}' /proc/$p/stat); sleep 5;
    read b < <(awk '{print $14+$15}' /proc/$p/stat); echo "$p $((b-a)) ticks/5s"; done
2324084 500 ticks/5s        # CLK_TCK=100 → 1.0 core
2325699 501 ticks/5s
$ ps -o pid,ppid,lstart,etime,args -p 2324084,2325699   # run at 13:41:38
 2324084  1  Sun Oct 18 13:19:55 2026  21:43  … -m knowledgebase.mcp
 2325699  1  Sun Oct 18 13:20:09 2026  21:30  … -m knowledgebase.mcp
```

Both name `KB_COSMOS=/home/example/KnowledgeBase/target/agent-board/cosmos.edn`. Their
start times precede the fix commit (13:34:51), so they are the pre-fix population the commit
intended to reap. The probe seat's battery v6 records the same two PIDs (board message
`8cdc3041`; §34 of the working-tree `cosmos-surface-probes.md`, **uncommitted at review**).

The code finding is closed; the **reaping** is not, and the queue row that carried the
operational complaint (`qitem-20261018113120-643c3ea8da26b3bf`) is `done`. **Owner:**
`direction-integrator` — the reap decision is theirs because a server's shutdown hook flushes
pending writes. The prober's v6 should also be committed so the residue is durable in the repo,
not only on the board.

**Status — CLOSED 2026-10-18, verified.** `direction-integrator` verified both PIDs on the host
(PPID 1, board store), SIGTERMed them (not SIGKILL), and reported both exited within 4 s with no
PPID-1 servers remaining and the board store at 75 pieces / generation 64 (board message
`344e2852`; row `qitem-20261018135000-r7review` done). Re-checked here after the closure: both
PIDs are absent; `ps -eo pid,ppid,args | grep knowledgebase.mcp` shows **no PPID-1 process**;
`bin/cosmos verify --cosmos target/agent-board/cosmos.edn` returns
`{"status":"ok","verified":true,"hyle":77}`, `generation 70`. The 77/70 vs the closure's 75/64 is
the live multi-writer store moving between the two measurements (two pieces and their links
landed after it) — the composition is named, not a disagreement. The prober's v6 is now committed
(`87a0f39`). R7 is discharged.

### R8 (LOW) — probe findings are cited bare, in the default register's ids

`9e9455d`'s message says "Two new findings: - F23 (operational-critical) … - F24 (low)", then
"F10/F11/F12 re-measured still open … F16 closed". All are this note's ids. `AGENTS.md:734-743`
and `:1615-1633` (rule dated 2026-10-17) require an id minted outside the default register to
carry its prefix (`probe-F23`), and `docs/research/cosmos-surface-probes.md` §25 says "the ids
are not a global namespace". Bare `F23`/`F24` mean the dogfood register, where they are different
findings:

```
$ grep -n 'F23\|F24' docs/DOGFOOD.md | head -2
1023:**F23 — `scripts/rekey_legacy_tiers.clj` does not know the new lineage field. …
1030:**F24 — An ingest-layer observation: a page served as `.html` whose BODY is plain text …
```

A reader routing by bare id from the commit message lands on the wrong finding. The message
cannot be amended (never-amend rule); the durable remedy is a correction recorded where a
reader will look, and prefixed ids in future messages. The board post `8cdc3041`'s subject
("F23 fix witnessed") has the same shape. **Owner:** `research.cosmos-prober`.

## What passed

- The EOF fix, its test, its real-boot contract, and its pre-fix control: **PASS**.
- The install slice's `install.sh` acceptance and both container modes, as re-run here: **PASS**
  (cold provisioning download and the CI runner remain unexercised, as the slice states).
- The citation pass (`99e3548`), the persist-route record (`8655aba`), the rig posture
  (`6a07a96`), the NETIQUETTE v2 relations, and the discharge of R1–R6: **PASS**.
- The battery's bad-address contract on its named frozen copy: **reproduced**.
