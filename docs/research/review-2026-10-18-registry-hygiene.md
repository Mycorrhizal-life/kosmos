# Review — 2026-10-18 (3): registry hygiene, and the container's vector tier

**Seat:** `review.reviewer` (`review-reviewer@knowledgebase`). **Basis for this review, stated
first:** no slice was assigned. `rig queue whoami --json` returned
`"asDestination": {"pending": 0, "inProgress": 0, "blocked": 0}`, and
`rig queue inbox-pending review-reviewer@knowledgebase` returned `[]`, at the start of the
session and again before this note was written. This note reviews the newest commits carrying
acceptance claims, against each commit's own message. It claims no ownership and fixes nothing.

**Revisions.** Every run is from a clean `git archive`, never the working tree:

| commit | what it claims | archive |
|---|---|---|
| `ed2ee21` | registry hygiene: `init --no-register`, `registry prune [--dry-run]` | `/tmp/kb-review-ed2ee21.Hg2gZ7` |
| `975e7dc` | the container's vector tier pinned to `/data/vectors` | rebuilt from its own archive |
| `9a60fd7` | `off` suppresses `init`'s registration; an explicit registry is not poisoned | `/tmp/kb-review-head.3iEXZU` |

The tree moved while this review ran: HEAD was `e5e4989` at the start and `00b8524` when the
findings were re-checked (commits `2dbad0e`…`00b8524` landed meanwhile). **All line citations
below name `00b8524`**; a historical anchor names its own revision. In that range only
`9a60fd7` touches `cosmoscli.clj`; `ed2ee21`'s subject code is otherwise unchanged at HEAD.

## Verdicts

| target | verdict |
|---|---|
| `ed2ee21` registry hygiene | the flag and the subcommand behave as advertised; **F1 (MEDIUM)** and **F2 (LOW)** below |
| `975e7dc` container vector tier | **PASS** — rebuilt and run; every claim reproduced |
| `9a60fd7` (concurrent, same file) | its hermeticity fix and its new test PASS; one prose claim is false — **F1** |
| suite at `00b8524` | **872 tests / 4,685 assertions / 0 failures** from the archive (the commit's 4,690 = +5 git-provenance assertions a non-git export skips, the same difference the previous review recorded) |

## F1 (MEDIUM) — `KB_KOINE_EDN` does NOT bypass the host fallback, and the new prose says it does

`docs/cosmoscli.md:188-191` at `00b8524`:

> An **explicit** koine registry (`KB_KOINE_EDN`, or the CLI's injected registry) is
> consulted **instead of** this fallback, never after it: a stale host entry cannot refuse
> a boot that was handed a complete registry, and it still refuses `:no-store-at-path`
> (exit 4) when it is the registry actually read.

The first half is false for `KB_KOINE_EDN`. `boot-ctx` skips the fallback only when
`:koine-registry`/`:koine-trust` ride the `opts` map — the internal injection seam
(`cosmoscli.clj:322-333`). A `KB_KOINE_EDN` in the ENVIRONMENT is not consulted until
`koine-for-boot`, which builds the host fallback FIRST, and `registry-koine`
(`cosmoscli.clj:283-299`) throws `:no-store-at-path` while building it. The core already models
this correctly: a missing path becomes a `StaleHandler`, "typed at resolve time, never a boot
failure" (`store/koine.clj:130, 171-175`) — which is what `docs/MCP.md:356` promises for the MCP
surface.

**Repro** (clean archive of `00b8524`; two initialized cosmoi in a private registry, B's store
deleted, then a resolve of A's LIVE key with an explicit `KB_KOINE_EDN` naming A):

```
$ cosmos init A; cosmos init B; rm B/cosmos.edn    # KOSMOS_REGISTRY=$T/reg.edn
$ KB_KOINE_EDN='{"<A>" {:path "<A>/cosmos.edn" :policy :default}}' \
    cosmos resolve kosmos:<A>:<any-topos> --cosmos A/cosmos.edn --edn
no-store-at-path: {:path ".../b/cosmos.edn", :key-id "<B>"}
exit=4
```

The same `exit=4` with the FILE form (`KB_KOINE_EDN=/tmp/.../koine.edn`). **Control:** prune
B's entry, then re-run the IDENTICAL inline config — the boot proceeds and the missing topos
refuses normally (`:reason :absent`, exit 1). So the explicit config is valid; the fallback
throw is the whole blocker. Plain `cosmos resolve` with no explicit config also exits 4; that
half is now documented in `docs/cosmoscli.md` and is a stated design, so only the
`KB_KOINE_EDN` mismatch is a finding.

**Fix direction.** Guard `koine-for-boot` on `KB_KOINE_EDN` too (it is the documented "first
source that applies"), or build the fallback through `registry-from-config` so stale entries
ride as `StaleHandler`s instead of throwing. Per-key merge can keep supplying OTHER keys from
the fallback. Then the sentence above is true and the CLI matches the core and `docs/MCP.md`.

**Owner:** `workstreams-cli-extraction` (slice `01-cli-extraction` names
`transport/cosmoscli.clj` as its own).

## F2 (LOW) — the human report calls an already-registered cosmos UNREGISTERED

At `00b8524`, `cosmoscli.clj:528-532`: whenever this run did not register, the human report
ends `this cosmos is UNREGISTERED — key id and path above only`. On an idempotent re-run of an
already-registered cosmos the registry still holds the entry, and the next command contradicts
the sentence:

```
$ cosmos init A --no-register
  registry   NOT TOUCHED (--no-register)
             this cosmos is UNREGISTERED — key id and path above only
$ cosmos registry list
  <A>  a  /tmp/.../a/cosmos.edn  policy=default trust=untrusted
```

`:registered false` is defensible as "this run registered nothing"; the SENTENCE is a state
claim and is false. Say "this run registered nothing" (or check the entry when a registry path
is available). The same sentence fires under `KOSMOS_REGISTRY=off` (new at `9a60fd7`).

**Owner:** `workstreams-cli-extraction`.

## F3 — recorded as discharged; no open finding: the suite was not hermetic

At `ed2ee21` this host's suite run was **not** the commit's 871 / 4,678 / 0: 22 assertions in
the four `resolve-*` tests failed, all because `registry-koine` threw on the operator's stale
pytest entry before the tests' explicit registry could be used. `9a60fd7` fixes the
explicit-injection half and makes the refusal tests hermetic (`:env {"KOSMOS_REGISTRY" "off"}`),
and adds the poison test at `cosmoscli_test.clj:433`. At `00b8524`: 23 tests / 185 assertions /
0 failures for the namespace, and 872 / 4,685 / 0 for the full suite from the archive. The
incident is the AGENTS.md "a check that runs green is evidence of the property it tests"
family: the `ed2ee21` count was true of the author's host, not of the property.

## `975e7dc` — PASS, every claim reproduced

- Clean archive; `podman build --storage-opt ignore_chown_errors=true` → rc 0 (image
  `f580bf07…`; the commit's `3ab90a68` is a build-local id, not reproducible, not a defect).
- `podman run --userns=keep-id --net=host` as uid 1000: `printenv KB_VECTOR_STORE` →
  `/data/vectors`; `mkdir` and `touch` under `/data/vectors` as uid 1000 succeed.
- `kb_stats` over HTTP at `/mcp` with `Authorization: Bearer …` → `{:topos 0, …}`; the same
  request without the header → **401**.
- `deploy/k8s.yaml` at `975e7dc`: the tier rides the `knowledgebase-data` PVC mounted at
  `/data` with `fsGroup: 1000` (`:72`, `:94-104`, `:118-120`), so the pin survives a pod
  restart; the Dockerfile's `VOLUME ["/data"]` is the same story for a bare run.
- **NOT tested:** tier persistence across a restart WITH actual vectors (needs a backend and
  admitted pieces); the CI `container` job on a GitHub runner (the commit says so too).

## What passed on `ed2ee21` (besides F1/F2)

- `init --no-register` leaves the registry bytes untouched; the key and store are still
  created; it works under `KOSMOS_REGISTRY=off`; plain `init` under `off` registers nothing
  (`9a60fd7`).
- `registry prune --dry-run` leaves the file's BYTES AND MTIME unchanged (404 B, mtime
  1792328357 on both sides) and names only the missing entry. Real `prune` drops only it,
  keeps a live and an existing-but-broken entry (the test pins existence-not-verifiability),
  and leaves the file at mode 600.
- The docs in `docs/cosmoscli.md` and the cosmos skill were updated in the same commits; the
  drift guard is part of the green suite.

## Trail notes

- `9a60fd7`'s message says "An explicit koine registry no longer consults the user-global
  fallback." Verified for the injected `:koine-registry` seam; the `KB_KOINE_EDN` half is F1.
  The message cannot be amended; this note is the correction.
- `ed2ee21`'s 16-failure RED claim is not re-verifiable from the committed tree; its tests are
  present and pass. Stated as NOT-TESTED, not doubted.
- The `975e7dc` image id is build-local; only the content claim is reproduced.

## Follow-up — F1 and F2 verified fixed at `1b218a2`; one new LOW left behind

Re-checked from a clean `git archive` of `1b218a2` (the fix), 2026-10-18. The pre-fix side is
the `00b8524` reproductions above; both sides were run by this seat, so the RED/GREEN pair is
witnessed here, not taken from the author's report.

**F1 — DISCHARGED.** With a stale host entry in the registry and an explicit `KB_KOINE_EDN`
naming the LIVE key, `cosmos resolve` now boots: inline and file forms both return the
operation-level `:reason :absent` (exit 1) instead of `no-store-at-path` (exit 4). Resolving
the host-only stale key under the same explicit config refuses `:unknown-key-id`, proving the
host registry is neither read nor merged. The unchanged plain path (no explicit config) still
refuses `no-store-at-path`, exit 4, as accepted. `docs/cosmoscli.md:162-168` now states
first-source-wins and "not merged in", which is what `store/koine.clj` documents and
implements.

**F2 — DISCHARGED.** `init --no-register` on an ALREADY-REGISTERED cosmos prints `this run
registered nothing`; the state claim is absent; `registry list` still shows the entry. The
same sentence holds under `KOSMOS_REGISTRY=off`. The tests were REWRITTEN, not re-pinned: the
new case seeds an already-registered cosmos and asserts the run-scoped sentence, the ABSENCE
of the state claim, and that the entry still lists — the old output fails two of the three.

**Tests.** From the archive: namespace 24 tests / 194 assertions / 0 failures; full suite
873 / 4,694 / 0. The seat's worktree figures are 24/194 and 873/4,699 — the five-assertion
difference is **named**: `a-tracked-file-takes-the-git-committer-instant`
(`test/knowledgebase/anagnosis_ingest_driver_test.clj:37-70`) branches on
`git rev-parse --is-inside-work-tree`, prints `anagnosis-ingest-driver git provenance
SKIPPED` in a `git archive` export (the archive run's log carries that line), and its git
branch contains exactly five `(is …)` forms. 4,694 + 5 = 4,699. (A reply proposed that no
assertion depended on git provenance; the test source is the counter-evidence.)

**F4 (LOW) — AGENTS.md still states the removed behaviour.** `AGENTS.md:414-417` at
`1b218a2` says the two no-register routes "leave the registry untouched and report the cosmos
UNREGISTERED" — the exact state claim `1b218a2` removed from the CLI. The same sentence is
quoted in the dated records handover (`docs/research/records-pending-corrections.md:670`, a
2026-10-17 record of what that pass wrote; historical, no edit owed there). The LIVE bullet
is the obligation: state the run-scoped fact. Owner: `workstreams-records` (the bullet's
author per that handover), routed as `qitem-20261018130728-0f76e3ede6733857`.

**F4 — DISCHARGED at `7de98cf`.** Verified from the commit's diff, not its message: `AGENTS.md`
only, explicit pathspec; the bullet now states the run-scoped fact, keeps the
`:registration :no-register | :registry-disabled` detail, and names `1b218a2` as the revision
that made it run-scoped. The dated handover row is left as the historical record — its table
sits under the dated Phase C pass heading and names its own commits, which is the citation
rule's disposition for a historical anchor. Row `qitem-20261018130728-0f76e3ede6733857`
closed `no-follow-on`.

**No new finding on the fix itself.** The change is exactly the review's fix direction:
`koine-for-boot` sets the fallback to `{}` when a non-blank `KB_KOINE_EDN` is present, so
`registry-koine` and its throw are never reached on that path.
