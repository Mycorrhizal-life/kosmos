# Project maturity assessment — path to v1.0.0 (2026-12-22)

Director's assessment at the point where the KnowledgeBase core stopped being an
experiment and became a tool in daily use. Written FOR follow-on work: every claim
carries its evidence artifact; every gap carries the row or checklist item that owns it.

Scope of "projects": this repo (the kosmos), hartig (`~/apps/hartig`, the analysis
surface), and the kosmos-service layer (pilot in `~/.local/bin/kosmos*` + systemd
units today, product TBD).

## Verdicts at a glance

| project | declared | honest state | distance to 1.0 |
|---|---|---|---|
| KnowledgeBase | `v0.1.0-cli` | feature-complete core, battle-proven, needs stabilization | **weeks** — 4-item checklist below |
| hartig | `0.1.0` (PyPI) | young on purpose; layers still moving under it | **several iterations** — the science is still writing its requirements |
| kosmos service | (pilot) | concept + perf proven, product = 4 rows | ships inside KB-1.0's story |

## KnowledgeBase — why "close" is earned

Proven, not claimed:

- **Content-addressed core + CAS**: multi-seat concurrent writes across 12 stores;
  the board's two-writer battery passes; a live production race was caught and
  self-healed (the hub-generation conflict, 2026-12-21 — refused typed, never lost).
- **Surface**: MCP (stdio + HTTP) + owner CLI, benchmarked to 28k-piece stores;
  AGENTS.md commands all functional on today's tree.
- **Koine federation (F2b)**: cross-cosmos refs resolve through the registry —
  **measured 5–120 ms via the service** (perf battery 2026-12-22; same-round CLI
  one-shot cost is 2.7 s = JVM boot, which the service exists to amortize).
  Materialization keeps topoi identical across stores (address = content — the
  Nelson invariant holding at federation scale).
- **Used for real, daily**: user library (28k hyle), stalin corpus (7.7k works +
  entity wave + essay quartet with verified methexis), osint pilot, doctrine
  cosmos, travel cosmos with a booked-and-claimed trip. The honesty machinery
  caught the campaign's own fixture bug on camera (v6: six organs unanimously
  reporting `missing: c1..c6` instead of hallucinating) — the property this whole
  project exists to provide.
- **Discipline**: ~930 tests green (count at `773fdc1` lineage; re-pin at release),
  three functional deps, managed-block commit hygiene, evidence-cited docs culture.

### The 1.0 checklist (agreed 2026-12-22 with maintainer)

1. **Apothiki + window materialization promoted to primary for big stores.**
   Motivating case: `target/user-cosmos/cosmos.edn` — 444 MB EDN, ~4–6 G hot RSS.
   Conversion gate is explicit: the two-writer CAS battery must pass on `.db`
   before any store converts (row `qitem-20261222104957` §7 rulings; CPU is the
   accepted resource trade, `si`/swap is the protected axis — measured freeze
   storm 2026-12-22: 284k pages/s in, all three hubs + seats + strata).
2. **Kosmosctl/mux promoted from machine pilot to product**: `:serve` argv in
   registry entries (validated — landed `e73a728`), boot/park/status/request verbs,
   kid-routed single-JVM serving, LRU reaper, memory watermark in `plan`.
   Reference implementation: `~/.local/bin/kosmosctl` + `kosmos@.service` + the
   perf battery at `/tmp/perf-battery.sh` (move into repo at spec time).
   Dependency rule (SOLID, owner ruling): **hartig knows cosmos, cosmos never knows
   hartig** — test-pin: no hartig symbol reachable from `src/clojure/`.
3. **Surface doc coherence pass**: F-series docs (F2b vs pilot reality — e.g.
   `allow_all` is not a kb_resolve parameter; CLI `--allow-all` flag drifted to
   `bad-flag`; ref grammar `kosmos:<kid>:<topos>` vs `koine:<kid>` needs one
   documented form), plus the registry-env semantics line (`KOSMOS_REGISTRY=off`
   DISABLES, `=<path>` ENABLES — tripped us live today).
4. **Version cadence**: single tag today → adopt semver + a CHANGELOG cut at each
   checklist item; `1.0.0` = all four closed, released via the existing
   `clojure -T:build deploy` path.

## hartig — why 0.1.0 is exactly right

Everything works, nothing is settled: net-pane crash classes fixed this week,
tab/hypha UX redesigned twice, hub RPC deadline saga open, harness rhizomorph lane
proven in the bench but not in the UI, persistence UX provisional, and the memory
regime (this doc's §1–2) is being handed DOWN to the KB service layer.

The definition that makes 1.0 meaningful (owner's framing): **"a stranger can run a
greenfield OSINT investigation without the director present."** Gating features:

- grown-tools loop closed at the human gate (rows: tool-growth channel `…203039`
  unit-proven, live demo pending; rhizomorph live-load `…202355` proven in headless
  attach today — citation-by-topos in finals, honest `no-evidence` finals)
- v11+ science landed (v10 k=30 power test RUNNING at assessment time —
  `proc://` runner alive, GPU 94%, checkpoints writing)
- senses-on-GPU embed policy (brief §7b) and the scheduler contract
  (`kosmos request` — lease by phase, renew by observed clients, never evict mid-run)

## Kosmos service — the bridge layer

Pilot validated end-to-end today: 12 stores registered/minted, boot/attach/park by
name, 5-min reaper, watermark refusal live-tested, crash isolation proven (unit
OOM-restart-loops never touched the workstation — the property the whole reboot
saga bought). Its four products ARE checklist items 1–2 plus the F2c socket
(`…104957`) and lifecycle rows. When they land, hartig, rigs, and agents all
interface through one stable contract: `koine:<kid>` refs, socket-per-kid, zero
JVMs touched by consumers.

## Follow-on work, first moves

1. Draft the KB-1.0 release plan as a mission/slice tree (this checklist is the
   spec skeleton) — writing-plans skill, director lane.
2. kb-build: current stack unchanged (v10 → koine/lifecycle rows; brief
   `/tmp/kb-brief-1222.md` §6–7 carry the rulings incl. apothiki-mux as a PAIR).
3. On v10 verdict: freeze v11 protocol (fixture set = owner-dictated questions;
   three plain-language OSINT queries still owed by owner — the one input the
   machine cannot generate without circularity).
4. Move the perf battery + kosmosctl pilot into the repo when item 2 gets specced
   (they are evidence; evidence lives in-tree, not in `target/`).
