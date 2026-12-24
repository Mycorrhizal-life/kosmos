# UAT Runbook — KnowledgeBase QA agent

*Everything the QA/UAT agent needs to test this repository end to end: setup,
fixtures, scenario matrix, expected behaviors, and honest known gaps.*
Findings go to `usertest/SUGGESTIONS.md` (append, never rewrite). Concepts:
[`GLOSSARY.md`](GLOSSARY.md) · tool surface: [`MCP.md`](MCP.md) · architecture:
[`ARCHITECTURE.md`](ARCHITECTURE.md).

---

## 0. Environment

- JDK 17+; Clojure CLI **may not be on PATH** — `export PATH=$PATH:$HOME/tools/clojure/bin`.
- Work from the repo root (`deps.edn` provides the classpath; `scripts/` is
  NOT on the classpath — use `load-file`).
- Full regression suite: `clojure -M:test` → **718 tests / 3567 assertions, 0
  failures** at `6dbe80e` (nothing asserts this number — RE-DERIVE it before
  quoting). Gated extras:
  - `KB_REAL_CORPUS=<cosmos.edn>` → 3 real-corpus contracts
    (`real_corpus_test.clj`), incl. the R7 enfilade + R5 kb_lookup
    contracts on the production-scale corpus.
  - `KB_KUBO_RPC=1` → Kubo roundtrip tests (needs a running Kubo node).

## 1. Fixture — deterministic UAT cosmos

```bash
clojure -J-Xmx2g -M -e '(load-file "scripts/uat_seed.clj")'
```

Writes `/tmp/kb-uat/cosmos.edn` (+ enfilade artifacts) and the derived-address
manifest `/tmp/kb-uat/cosmos.edn.topoi.edn`. (The koine scenarios L/M/N use
their OWN fixture, `usertest/prep_koine.clj` → `/tmp/kb-uat-koine`; see §3.)
Deterministic: the same topoi
print on every run. Every address is DERIVED from the piece by the framework's
own `dispatch/topos-of` recipe (identity is content-addressed — the boot
boundary `store/verify-cosmos!` refuses a label-addressed piece), and every
reference in the fixture uses the same derived value. Consumers read the
manifest; never hardcode these digests. The fixture contains 8 hyle: 5 payload
pieces, 1 ekdosis fork, 1 methexis participation, 1 syntagma ("UAT
Anthology" by "ada"), 3 syndesmoi. Printed topoi:

| Piece | topos (prefix identifies it) |
|---|---|
| uat-p0 "Transclusion" (ada) | `fff2bef1…` |
| uat-p1 "Enfilade" (bob) | `cf40d65c…` |
| uat-p2 "Concern Note" (bob) | `fc31cbd7…` |
| uat-p3 "Apeiron Dossier" (ada) | `fd4f6744…` |
| uat-p4 "Concerned Fragment" (bob) | `60bb6bd9…` |
| uat-p0-v2 ekdosis fork (bob) | `1c78cda0…` |
| methexis of uat-p1 | `5b8dc88c…` |
| syntagma "UAT Anthology"/ada | `4ae4887e…` |

## 2. Booting the server under test

```bash
# stdio (pipe an MCP host over it, or drive JSON-RPC by hand):
KB_COSMOS=/tmp/kb-uat/cosmos.edn clojure -M:mcp

# streamable HTTP:
KB_COSMOS=/tmp/kb-uat/cosmos.edn KB_HTTP_PORT=8080 clojure -M -e \
  '(require (quote [knowledgebase.transport.http :as h])) (h/-main)'
```

Gate flags (all opt-in, all default-off):

| Flag | Adds |
|---|---|
| `KB_WAL=1` (+`KB_WAL_MAX_OPS`) | R4 write-ahead ledger (`<cosmos>.wal.edn`), journaled writes ~ms instead of whole-snapshot |
| `KB_ENFILADE=1` | R7 derived block index (`<cosmos>.enfilade/`), windowed materialization, `kb_stats` probe keys |
| `KB_EMBED_INTERVAL_MS` | R3 background embedder. Since `9aa5ad8` the BUNDLED in-process backend is the DEFAULT (provisioned at `~/.cache/kb-embed-models/bge-small-en-v1.5-int8`, or `KB_EMBED_ONNX_MODEL_DIR`); `KB_OLLAMA_URL` (default `http://localhost:11434`, model `nomic-embed-text`) is only the FALLBACK, and `KB_EMBED_ONNX=0` opts out of the bundled default |
| `KB_PERSIST_MODE=eager\|debounced\|manual` | durability strategy (eager default) |
| `KB_REAL_CORPUS`, `KB_KUBO_RPC` | test gates (see §0) |

⚠️ **Sidecar naming convention** (round-8 lesson): for
`KB_COSMOS=<X>.edn` the server loads `<X>.edn.noema.edn`. A stale
pre-convention artifact `cosmos-1.noema.edn` (no `.edn` before
`.noema.edn`) sat beside it for a round and caused a false FAIL + a
127 s cold-build misdiagnosis — always derive the sidecar path via the
convention, never by globbing. Both stale artifacts are quarantined under
`target/attic/`: the original bare-format file as
`cosmos-1.noema.edn.legacy-bare-bak`, and a later near-duplicate as
`cosmos-1.noema.edn.legacy-name-bak`.

Protocol: JSON-RPC 2.0, one object per line (stdio): `initialize`,
`tools/list`, `tools/call`. **27 tools** (`MCP.md:1` is the authoritative
count and scenario A asserts it: F2b added `kb_resolve` → 27, P2 grants added no
tool, `kb_ask` made it 28, and `d7e7b18` retired the standalone `kb_span` tool
→ 27 again; the stale 26- and 27-tool numbers survived in this file for a slice
each). Full
catalog with schemas in [`MCP.md`](MCP.md). An automated runner for this
matrix lives at `usertest/uat_run.py` (round-7 QA contribution); it defaults
to the full matrix and narrows with repeatable `-s X` / `--scenario X`
(e.g. `python3 usertest/uat_run.py -s C -s I`). It reads the fixture topoi
from the seeder's `<cosmos>.topoi.edn` manifest — never hardcode a digest. A
NARROWED run writes `usertest/results/uat_run_<SCENARIOS>.json`, so it can
never overwrite the full-matrix `uat_run.json` of an earlier round.

**The server under test can be a PINNED revision.** `KB_UAT_REPO=<tree>` sets
the working directory of every `clojure` the runner starts (unset = inherit),
so a measurement describes one revision even while the main checkout is being
edited:

```bash
git worktree add /tmp/kb-uat-989f2b3 989f2b33
KB_UAT_REPO=/tmp/kb-uat-989f2b3 python3 usertest/uat_run.py -s L -s M -s N -s Z
```

## 3. Scenario matrix

### A. Protocol sanity
- `tools/list` → 27 tools; EVERY inputSchema carries `:required`, and it is
  non-empty for the 22 tools that have required arguments — the five
  all-optional tools (`kb_page`, `kb_stats`, `kb_persist`, `kb_embed`,
  `kb_share`) carry `:required []`, so a client sees an empty list, never a
  missing key; writes advertise `defer`/`if-match`.
- `kb_stats` on the fixture: hyle 8, authors 2, link-arcs 3, syntagmata 1,
  methexeis 1; `version 0`; `:enfilade-blocks 8` when `KB_ENFILADE=1`.
  (Derive expectations from the fixture's `.topoi.edn` manifest / seeder
  stdout, not hardcoded tables.)

### B. R2 — restart warmth (lexical)
NOTE: the 8-hyle fixture cannot show the warmth win (both calls are ~ms);
measure it on a large corpus (see the scale leg note in §4). The contract
here: identical topoi across restart, and the sidecar carries `:zetesis`.
1. `kb_search {"query":"transclusion"}` — first call pays the O(n) rebuild.
2. `kb_persist` → sidecar carries `:zetesis`.
3. Restart the server, run the SAME search as call #1: it must return
   identical topoi with NO visible rebuild cost (in-process measurement:
   808 ms → 1 ms on the 17.7k corpus).

### C. R3 — background embedder, and the degrade path (re-specified after `9aa5ad8`)
1. Boot with `KB_EMBED_INTERVAL_MS=1000` and NO backend env at all: the boot
   resolves the BUNDLED in-process backend (`KB_EMBED_ONNX_MODEL_DIR` when set —
   an explicit directory WINS — else the provisioner's conventional cache dir).
2. Admit ~10 payload pieces; observe `kb_stats` `vectors-covered` climbing with
   NO request blocking. (The ~250/cycle rate is only observable on a large
   uncovered corpus — at fixture scale one cycle covers the fixture.)
3. **A dead Ollama is NOT an outage any more.** With the bundled default and
   `KB_OLLAMA_URL=http://127.0.0.1:9/dead`, `kb_search semantic` RUNS in-process:
   real hits, NO `:degraded`. The row that used to demand a degrade now demands
   the opposite, because the fallback backend is simply unused.
4. **The degrade path still exists — reach it by opting out:**
   `KB_EMBED_ONNX=0 KB_OLLAMA_URL=http://127.0.0.1:9/dead` → `kb_search semantic`
   degrades LOUDLY (`:degraded true`, usable lexical hits, server still answering
   `kb_stats`) — never a crash. Worker records
   `[:noema :background-last {:error …}]`.

### D. R4 — WAL durability
1. Boot with `KB_WAL=1 KB_PERSIST_MODE=manual`.
2. Admit 3 pieces: each returns `:persisted true` immediately — under WAL
   durability comes from the LEDGER (`<cosmos>.wal.edn` gains one
   `{gen op args}` row per write), not from whole-snapshot rewrites.
3. `kb_persist` checkpoints the base snapshot AND drains the ledger to
   zero rows; restart reproduces all 3 pieces from the checkpoint alone.
4. Crash simulation: append garbage bytes to the `.wal.edn`, restart →
   the longest valid prefix replays and the torn tail is skipped
   (observational: there is no dedicated log line to assert).
5. Threshold: with `KB_PERSIST_MODE=eager` (the default), `KB_WAL_MAX_OPS=2` →
   the write that brings the ledger to 2 pending rows checkpoints the base and
   drains it. The threshold is GATED on eager: in `manual` mode (D1's boot) it
   never fires, and the checkpoint comes only from the explicit `kb_persist`.

### H. Enfilade serving + vecstore (R7/E5, gated)
1. Boot with `KB_ENFILADE=1` on the fixture — `<cosmos>.enfilade/` is
   created with 8 blocks (one per hyle) + `spine.edn`; `kb_stats` carries
   `:enfilade-blocks 8`.
2. `kb_hyle_get` on a known topos returns the same payload as without
   the gate (read parity).
3. `kb_page {"n":10}` returns all 8 pieces in canonical digest order.
4. `kb_lookup {"by":"syntagma","title":"UAT Anthology","demiourgos":"ada"}`
   returns the stable address (the enfilade is invisible to deterministic
   binding — read parity).
5. The sidecar's `:zetesis` index (if persisted via `kb_persist`) seeds
   the search cache at boot: first `kb_search lexical` after restart is
   fast (no O(n) rebuild).

### I. ANN engagement (R1b regression — production sidecar)
1. Boot against the production cosmos (`target/bench/cosmos-1.edn`):
   the sidecar `cosmos-1.edn.noema.edn` carries `:ann` — the graph
   engages at boot (no cold-build hang).
2. First `kb_search semantic` returns hits IN-PROCESS and is NOT degraded.
   **The elapsed time is now a MEASUREMENT, not a threshold** (`9aa5ad8`): the
   production sidecar's vectors and `:ann` graph are keyed by the model id that
   produced them, and F2c's pinned identity means a DIFFERENT id does not reuse
   them (`embedding.clj`'s D2 — "not found rather than silently wrong"). The
   pre-default sidecar is therefore REFILLED in-process on the first semantic
   search; the runbook's old "first search < 5 s" claim holds only for a sidecar
   written under the CURRENT default id.
3. Steady-state warming: the second call continues filling under the new model
   key at fixture-friendly scale; round-8's 48 ms steady state was measured under
   the OLD (Ollama) default and is not comparable.
4. The hang the scenario guards against is still real (an ANN cold build over a
   large corpus); it is now simply expected on the first search under a new
   model id rather than a defect in the sidecar.

### J. Extents — span link ends + transclusion (re-specified after the 2026-10-16 collapse)
Uses the deterministic fixture topoi (uat-p0 `fff2bef1…`, uat-p1
`cf40d65c…`; read them from the fixture's `.topoi.edn` manifest).
`off`/`len` are UTF-8 byte offsets into the source's
rendered text.
1. `kb_transclude {"source":"<uat-p0>@0.12"}` → a `:methexis-topos`. The
   extent is validated AT MINT (an out-of-range one refuses `:bad-span`) and
   NO span piece is created: an address is not a piece, so the relation names
   its source and its extent (`ead9715`/`d7e7b18`; `kb_span` is retired).
2. `kb_spans {"topos":"<uat-p0>"}` → the extent `{:off 0 :len 12}` appears in
   `spans` (rows are the RELATIONS asserting an extent, `cosmos/relations-of`),
   with `holders: []` — an empty holder list means no ARRANGEMENT holds it yet,
   never that nobody quotes it.
3. `kb_link {"from":"<uat-p0>@0.12","to":"<uat-p1>@4.8"}` → both span ends
   MATERIALIZE as span pieces (the LINK path is the one argument form that
   still creates them, `demiourgia/resolve-ref`); response `from`/`to` are the
   bare span topoi (uat-p0's span quotes `"Transclusion"`, uat-p1's `"enfilade"`).
4. `kb_links_from {"topos":"<uat-p0 span>"}` → includes the uat-p1 span.
5. `kb_methexis_resolve` on the step-1 participation → `:source` is uat-p0's
   BARE topos (the relation names the source piece; there is no span piece to
   point at) and `:piece` its payload.
6. Compose an arrangement over that participation (`kb_compose`) and
   `kb_cite` it → the row carries `:origin` = uat-p0, `:span` with
   `{:off 0 :len 12}` and `:text "Transclusion"`, with uat-p0's author as
   `:demiourgos`; `kb_spans` now reports the same extent with that arrangement
   in `holders`.
7. Negative: `kb_transclude` with an out-of-range extent refuses `:bad-span`
   (`{source off len}`); `kb_link` with a malformed span address refuses
   `:invalid-topos`.
NOTE: J **writes to the shared fixture** (it admits a participation, two span
pieces through the link ends, and an arrangement). Re-run §1's seeder before
re-running the matrix, or scenario A/H will see the extra pieces. (Scenarios C,
D, I and K copy the fixture first.)

### E. R5 — deterministic name binding
- `kb_lookup {"by":"syntagma","title":"UAT Anthology","demiourgos":"ada"}`
  → exactly the printed stable address (O(1) computation).
- `kb_lookup {"by":"text","contains":"cern"}` → matches the **Concern
  Note** only ("A concern is not cern…" contains the standalone word).
  The **Concerned Fragment** ("I am concerned about…") must NOT match —
  "cern" occurs there only inside the word "concerned" (boundary rule).
- `{"by":"text","contains":"concern"}` → Concern Note; Concerned Fragment
  still excluded (its token is "concerned", not "concern").
- `{"by":"text","contains":"chained"}` → empty — coverage gaps stay
  honest; ambiguity (two pieces, same title) returns both, whole.
- `kb_cite {"topos":"<UAT Anthology address>"}` → 2 ordered rows
  (`position 0,1`); row for the methexis carries `:origin` = uat-p1's
  topos and `:demiourgos "bob"` (resolved provenance inline).
- `kb_cite` on a plain payload topos → 1-entry manifest (fragments are
  citable by the same contract).
- `structuredContent` mirrors the manifest natively — agents never scrape
  pr-str text.

### G. Honesty & hardening invariants (regression-pinned)
- Unknown topos / malformed args → structured `isError` payloads, never
  exceptions leaked (`{:bad-topos}`, `{:bad-query}`, `{:bad-mode}`…).
- Dangling `kb_link` refused; `kb_unlink` of a missing bond errors; N/A
  never silently overwrites.
- `if-match` stale counter → `{:conflict {expected actual}}`; fresh one
  bumps `:version`.
- Empty cosmos answers every read with empty/honest results.

### K. Editions, drift and adoption (S0–S4)
A curation story over a WRITE COPY of the fixture
(`/tmp/kb-uat/k_editions.edn`), own server on `KB_UAT_PORT+70`. It pins the
whole edition arc: a document renders the edition it NAMED, corrections never
propagate silently, a diverged lineage is a SET, and adopting is an explicit,
recorded act.

1. Admit a source S ("The enfilade keeps every edition of every piece." /
   `uat-curator`), `kb_transclude {source: S}` → participation M, compose
   "Edition UAT"/`ada` over `[M]`, and resolve the document address with
   `kb_lookup {by:"syntagma", …}` (deterministic binder, never a digest guess).
2. **Pinned contract.** `kb_syntagma_render` the document → the ORIGINAL
   source text. Fork S → S2 (corrected text); re-render the SAME document →
   STILL the original. Nothing propagates without an explicit act.
3. **Divergence.** Fork S → S3 (a second correction): `kb_ekdosis_lineage
   {topos: S}` → `:count 2`, `:ambiguous true`, `:leaves` = both, topos-sorted.
4. **Read vocabulary.** `kb_ekdosis_lineage {topos:"S:+"}` → the same two
   leaves; `{topos:"S:*"}` → `:children` = both, `:count 2`.
5. **Refusal to guess.** `kb_adopt_latest {doc, position:0, latest:true}` →
   `isError` `:ambiguous-lineage` naming both leaves.
6. **Recorded adoption.** `kb_adopt_latest {doc, position:0, latest:true,
   leaf:S2, why:"curator accepted the correction"}` → `:edition` (the new
   arrangement), `:record`, `:to` = S2, `:participation` = the participation
   in S2. The ORIGIN document still renders the original text; the new
   arrangement renders the corrected text.
7. **Audit trail.** `kb_hyle_get {topos: <record>}` → `:kind :adoption`, payload
   containing `|position=0|` and the `why`; `kb_links_backlinks {topos: <doc>}`
   includes the record; repeating the identical `kb_adopt_latest` is
   idempotent (same `:record`, `kb_stats` hyle count unchanged).
8. **Drift visible in citations.** `kb_cite {topos: <new arrangement>}` → the
   row pins the edition it quotes (`:origin-edition` = S2) AND reports the
   lineage it belongs to: `:root` = S, `:leaves` = both corrections,
   `:count 2`, `:ambiguous true`. Citing the diverged SOURCE itself reads the
   same set (`:origin-edition` = S). The annotation answers "is a newer edition
   available?" for the whole lineage, so an edition that is one of several
   standing alternatives says so.
9. **Selector reads.** `kb_syntagma_render {topos:"S:+"}` → `isError`
   `:ambiguous-lineage`; `{topos:"<doc>:+"}` → resolves (the document's own
   lineage has exactly one leaf, the adopted edition) and renders the corrected
   text; `{topos:"<edition>:<doc>"}` → `isError` `:not-a-descendant`.
10. **Write refusal.** `kb_link {from:"S:+", to:S2}` → `isError`
    `:selector-not-storable` — selectors are read-time policy, never stored.
11. **Legacy idempotency.** Read the fixture document's refs from its render
    rows and `kb_compose` with the same title/maker/refs → `:topos` = the
    fixture's stable address, `:idempotent true`, `kb_stats` counts unchanged
    (nothing backfilled, no duplicate minted). Driven over the SAME write copy
    (which carries the whole fixture), with the baseline taken immediately
    before the call.

### L/M/N. Koine (F2b/F2c) — resolution, trust, model negotiation

These four scenarios are the koine UAT arc; L is the
bulk of it, M the cross-cosmos write path, N the embedding negotiation, Z the
negative controls that prove L/M rows CAN go red.

**Fixture.** `clojure -J-Xmx2g -M -e '(load-file "usertest/prep_koine.clj")'`
→ `/tmp/kb-uat-koine` (`KB_UAT_KOINE_DIR`): local-file shards for peers
A/E/C1..C8 (`:allow-all`), B (`:default` in most registries), a served local
cosmos (`local.edn`, hyle 1) and a derived-address manifest
(`koine.topoi.edn`, read by the runner — never hardcode a digest). Peer A holds:
`a-root` (→ one B ref + one ref to an UNSERVED key-id), `a-wide` (200 global
self-refs), `a-hub` (→ B + C1..C8 = 10 distinct handlers), `a-shared` (the same
content address as E's copy). The dir is a SIBLING of `/tmp/kb-uat` because
`scripts/uat_seed.clj` wipes that dir wholesale.

The registry is an inline EDN map in `KB_KOINE_EDN`
(`{<key-id> {:path "…" :policy :default|:allow-all :trust :untrusted|:link}}`).
Boots use a WRITE COPY of `local.edn`, so the pristine fixture stays reusable.

### L. Koine resolution — policy, refusals, budgets, materialization (F2b)
1. **Report-only resolve** of `kosmos:A:<a-root>`: `:pieces` holds A's payload
   (`:allow-all`), `:metadata` holds B's piece (structural metadata is FREE),
   `:refusals` carries a typed `:policy-denied {:aspect :payload :policy
   :default}` for the B ref plus `:unresolved-global-ref {:reason
   :unknown-key-id}` for the unserved peer (a transitive refusal is annotated,
   never fatal), `:stats` = 1 fetch / 2 handlers, and the served cosmos is
   UNCHANGED (`kb_stats :topos`). `:stats :handlers` is the SET of key-ids that
   answered — its count is the quantity the budget bounds.
2. **`materialize: true`** → `:materialized {:admitted 1}`; `kb_stats :topos`
   +1; the payload is readable at its BARE topos; a lexical search finds the
   remote piece AND the local one (the mixed local/remote window).
3. **Origins union per topos**: materialize A's `a-shared` then E's copy (same
   content address) → the served cosmos's persisted `:koine :provenance`
   carries TWO `:from` origins for that one topos, and the piece is not
   duplicated. (`kb_share`/`:cosmos.export` does NOT emit the side map, so the
   assertion reads the persisted cosmos FILE.)
4. **All five budgets abort BY NAME**, one at a time, and never return a
   truncated window: `depth` (`:limit 1 :actual 2`), `fetches`, `bytes`
   (`:actual` = the byte count), `handlers`, `wall-ms` — each refuses naming
   the SAME keyword the caller configured (the wall budget answered `:wall` for
   a `:wall-ms` knob before this arc; fixed, see §4).
5. **Many shards**: the DEFAULT `:handlers 8` refuses the 10-peer hub BY NAME
   (`:limit 8 :actual 9`); `{"handlers": 16}` resolves it (10 distinct peers).
6. **The root's own failures**: unserved key-id → `:unknown-key-id`; absent
   topos → `:absent`; a bare topos → `:not-a-global-ref`; garbage →
   `:invalid-ref`.
7. **Configuration**: a registry whose `:path` DANGLING still boots and that
   peer answers `:absent` (a silently empty shard — §4); a malformed
   `KB_KOINE_EDN` REFUSES to boot (exit 1) — misconfiguration never degrades
   into an empty registry.
8. **Visited/cycle guard**: with B `:allow-all`, B's back-link to A's root is
   revisited once and skipped (2 fetches, no cycle refusal, no loop).

### M. Koine trust axis + cross-cosmos links
1. `kb_link` to an UNTRUSTED peer → `:insufficient-trust {:peer :required
   :link :held :untrusted}`, `kb_stats :link-arcs` unchanged and
   `kb_links_from` empty (NO edge written).
2. `:allow-all` is NOT trust: an `:allow-all` peer that is `:untrusted` is
   refused too (the axes are orthogonal).
3. With `:trust :link`: the link succeeds, `:to` is the BARE topos (the
   `kosmos:` spelling never reaches the cosmos), the edge is visible from the
   local end, ONE forward arc per syndesmos (`:links-back` carries the reverse),
   and the B piece is NOT admitted (`kb_hyle_get` errors) — existence ≠ payload.
4. The recorded origin NAMES the peer it came from: a payload-denied peer
   records `#{{:from <key-id> :ref <global-ref> :requester :anonymous
   :trust :link}}` — existence attribution, with no `:fetched-at`/:policy
   invented for a payload that stayed home. (On 989f2b33 this row FAILED —
   the origin was `#{{:trust :link}}`; fixed, see §4.)
5. A TRUSTED but unresolvable end refuses carrying the resolve refusals and
   writes no edge.
6. `kb_unlink` maps a global end to its bare topos with NO trust gate: the edge
   written under a grant is removable while the peer is `:untrusted`.

### N. Embedding model negotiation (F2c1) — two backends after `9aa5ad8`
`kb_stats :models` advertises `{pinned-id capability}`; the bundled in-process
backend is the DEFAULT when it is provisioned, and Ollama stays SERVED as the
fallback (its inert `<name>@unpinned` key until `KB_EMBED_DIGEST` pins it).
1. The Ollama fallback is advertised as the INERT `<name>@unpinned` key, and the
   bundled id carries `:labels [:bundled :onnxruntime]`. Assert the advertised
   set matches the backend the boot actually resolved.
2. A BARE model name on `kb_search` / `kb_similar` / `kb_embed` →
   `:model-not-pinned {:requested :served}` BEFORE any work.
3. An unserved pinned id → `:model-not-served` (never a silent fallback).
4. NO `model` argument → the DEFAULT serves the leg: real hits, no `:degraded`
   (in-process under the bundled backend). SKIP only when NO backend exists.
5. `KB_EMBED_DIGEST` pins the Ollama model, which remains SERVED alongside the
   bundled default; a search EXPLICITLY pinned to it with the endpoint DOWN
   degrades LOUDLY (`:degraded true`) — an explicit pin to a dead backend is
   visible, never a silent lexical answer.
6. Semantic ranking of a materialized remote piece RUNS (it used to be a SKIP for
   want of an endpoint): `kb_resolve {materialize:true}` then
   `kb_search {mode:"semantic"}` must return the remote bare topos.

### P. Grants over MCP (P2 authority gate)
Fixture: `granted.edn` (§1-koine) = the served local cosmos PLUS one grant piece
(`{:kind :grant :payload {:grantee "anonymous" :target "local" :verbs ["read"]}}`).
A grant is an ORDINARY PIECE, so the gate is exercised with NO signing — which is
exactly what makes it testable here; the POSITIVE half (a granted, verified actor
acting, and the `:not-an-operator` minting rule) needs a signed envelope and lives
in the identity/grant test suites.
1. **No grant in force → the gate does not exist**: a write succeeds (the dev path
   is untouched).
2. **One grant in force → deny-by-default**: an unsigned WRITE is refused
   `:not-granted {:op :needs :write :held #{}}`, and an unsigned READ is refused
   too (`:needs :read`) — the verb axis is real.
3. The refusal carries `:required` — the grant RECORD that would fix it, in the
   shape `kb_admit` takes (`{:kind :grant :payload {:grantee "anonymous"
   :verbs ["write"]}}`) — and nothing was written.
4. The koine surface is classified by the SAME rule: `kb_resolve` REPORT-ONLY is a
   READ in the gate, `kb_resolve {materialize:true}` is a WRITE, refused when the
   caller holds no grant and leaving the served cosmos unchanged.

### Z. Negative controls — the L/M rows CAN go red
Each probe feeds the SAME observation a real row rests on into the SAME
comparison with a deliberately WRONG expectation and passes only when it is
observed as UNSATISFIED: the budget id (`:depth` vs `:wall-ms`), the failure cause
(`:unknown-key-id` vs `:absent`), a MUTATED registry (peer A pointed at a shard
that does not hold the root → `:absent`), the trust gate (a refused link
observed as a written edge), and the provenance union (one origin observed as
two). Verification that the suite is not vacuous: mutating any of those three
expectations in a copy of the runner turns the corresponding row red.

## 4. Honest known gaps (do NOT file as bugs — they are the roadmap)

- Enfilade follow-ups: metadata-only base boot (v1 still slurps the base
  snapshot at boot; windows serve reads but do not yet shrink boot RSS). The
  second follow-up this list used to carry — span-level `kb_link`/methexis — is
  LANDED: a span address is a supported link END (the one argument form that
  still materializes a span piece, `demiourgia/resolve-ref`) and the extent verb
  is `kb_transclude` (`ead9715`/`d7e7b18`); what remains open is the wider R2
  (an address storable wherever a ref may live).
- `kb_share` whole-universe export is an inline blob (root-scoped export is
  the advised path); Kubo transport needs a live IPFS node; Maven Central
  release pending credentials.
- Semantic search with NO BACKEND AT ALL degrades to lexical, loudly flagged
  (`:degraded true`) — by contract, not a bug. **Since `9aa5ad8` a dead Ollama
  endpoint is NOT that case**: the bundled in-process backend is the default, so
  `:degraded` there means something is genuinely wrong; the flag is reached only
  by opting out (`KB_EMBED_ONNX=0`) or by pinning an unreachable backend
  explicitly.
- `if-match` conflict values are server version INTEGERS
  (`{:conflict {:expected N :actual M}}`).
- Empty-cosmos fixture: `clojure -M -e '(spit "/tmp/empty.edn" (pr-str
  knowledgebase.cosmos/empty-cosmos))'` — `empty-cosmos` is a VALUE.
- Automated matrix: `usertest/uat_run.py` executes this scenario matrix
  machine-checkably; prefer it over the manual checklist.
- Large-corpus semantic leg: the 8-hyle fixture cannot surface scale
  issues. The production sidecar (`target/bench/cosmos-1.edn.noema.edn`,
  205,056,956 B ≈ 196 MB as measured 2026-10-18, mtime 2026-10-04) now carries
  `:ann` (regenerated 2026-08-27 with the R1b
  kernel; re-persisted without the redundant `:vecmap` — it duplicated
  `:vectors`, doubling the file), so cold-build hangs are fixed at the
  source; keep a scale scenario in the matrix regardless.
  Round-8 measured with the correct pair: boot 7.1 s, first semantic
  search 1.9 s (incremental add), steady 48 ms. **CAVEAT (`9aa5ad8`):** those
  numbers belong to the model id that wrote the sidecar (the Ollama one). Vectors
  and the `:ann` graph are keyed by the pinned model id, so under the bundled
  default the existing sidecar is DEAD WEIGHT: the first semantic search refills
  in-process and rebuilds the graph (measured on the 11.3k production corpus:
  ≈10.7 s first search, hits and no `:degraded`). Re-provision the sidecar under
  the default id to get the warmth back.
- One known test flake class: the R3 async-drain contract is timing-bound
  (15 s tolerance) and can fail only under extreme machine load; rerun
  before triaging.

### Koine UAT findings (found on `989f2b33`; the two defects below are FIXED)

- **PRODUCT DEFECT (FIXED).** A cross-cosmos `kb_link` to a peer whose policy
  DENIES payload (`:default`) recorded an origin that named no cosmos: the
  served cosmos's `:koine :provenance` got `#{{:trust :link}}`, with no `:from`
  and no `:ref`. ROOT CAUSE (traced, not guessed): koine's `:provenance` is the
  MATERIALIZATION ledger — its single writer is the FETCH branch of `visit`,
  and a payload-denied peer is confirmed by METADATA
  (`koine.clj`'s `piece-pointer-refs`) and refused before `fetch` runs (`koine.clj`'s `followable-refs`),
  so the map is `{}` and the adapter's `(assoc (get-in r [:provenance t]) :trust
  …)` degenerated to `(assoc nil …)`. It was NOT partially filled: a fetch
  always writes the whole entry (`:from :ref :fetched-at :policy :requester`).
  AFFECTED: exactly one producer of `:koine-origins` — the link adapter
  (`mcp.clj`'s `resolve-koine-link-arguments`, used by `kb_link` and `kb_unlink`; only the `kb_link`
  branch populates origins).
  FIX: the adapter now attributes the origin from what IT knows — the peer it
  parsed and the ref it resolved — and lets a fetched payload enrich it
  (`mcp.clj`'s `resolve-koine-link-arguments`). The pure ledger is deliberately UNCHANGED: recording
  provenance for a piece the window never admitted would claim a
  materialization that never happened and would let the per-topos union
  accumulate origins for pieces the cosmos does not hold (guarded by
  `koine_test.clj`'s metadata-only test). Regression tests:
  `mcp_test.clj`'s `kb-link-records-an-existence-attributed-origin-for-a-payload-denied-peer`
  (plus the strengthened `kb-link-authors-under-the-default-policy-without-payload`);
  both were red before the fix and green after. Scenario M row 4 flipped to PASS.
- **the wall budget had two names (FIXED).** The knob is `:wall-ms`
  (`koine.clj`'s `default-budgets`; the MCP `budgets` schema at
  `mcp.clj:174-179`; and `mcp_test.clj:1777` enumerates it) while the refusal
  answered `:wall` (`koine.clj`'s `budget-exceeded`). The CODE was wrong: 4 of 5 budgets already
  refuse naming the knob, and the refusal's consumer is a caller choosing a
  budget to raise — a symbolic alias silently no-ops (`{:wall N}` merges into
  the budgets map and nothing reads it). `koine.clj`'s `budget-exceeded` now refuses `:wall-ms`,
  `koine_test.clj` asserts it, and `docs/MCP.md`'s `kb_resolve` row spells all five as the knobs
  (its `budgets` argument). Scenario L's DRIFT row is gone (all five abort rows now assert
  cause == knob).
- **INFO — a dangling shard path is a SILENT EMPTY shard.** A misconfigured
  `:path` does not fail at boot: `store/koine.clj:163` restores through
  `EdnFileStore.restore`, which yields `empty-cosmos` for a missing file
  (`store/edn.clj:23-26`), so the peer answers `:absent` forever. Malformed
  EDN/policy/trust/key-id DO throw at boot, and a malformed `KB_KOINE_EDN`
  refuses to boot loudly — only the missing-file case degrades quietly.
- **GRANTS ARE UNBLOCKED (`5a435a3` + `abc6258` + `d8a5993`) and now tested by
  scenario P**: the P2 authority gate is exercised over MCP with no signing
  (a grant is an ordinary piece — the fixture `granted.edn` holds one), covering
  the inert gate, deny-by-default for an unverifiable caller, the verb axis, the
  paste-ready `:required` grant record, and the koine surface's read/write
  classification. NOT covered here (needs a signed envelope): the positive half —
  a granted verified actor acting, the delegation chain recorded, and the
  `:not-an-operator` minting rule — which the identity/grant suites pin.
- **Still not exercisable (bucket b — the roadmap, not bugs here).** The
  shard-ranking oracle (`koine/ranking.clj`, F2c2) is UNWIRED: no transport
  shard, no MCP surface, no caller outside `test/`. So "shards that rank", RRF
  fusion, F2d's `:query` policy aspect / per-requester oracle budget, and
  genuinely SLOW or remote shards cannot be measured over MCP: the only handler
  kind is the local-file `InMemoryHandler`. Same bucket: signed publications /
  remote backlinks (`koine-syndesmoi.md:101-126`), DNS discovery (`cosmos_id.clj`
  parses TXT records; nothing fetches them), and a cross-cosmos grant TARGET (P2
  gates the local surface only — `grant/local-target`). The wall-ms budget is
  exercised only against a synthetic 200-ref fan-out.
- Stale numbers to re-derive before quoting: the §0 suite count, and the §2
  tool count (now 27 — scenario A asserts it).

## 5. Manual measurement scripts (informational)

| Script | What it measures |
|---|---|
| `scripts/e2e_demo.clj` | 11-check end-to-end demo (authoring → 3 backends → MCP session). `63de4b5` fixed its stale expectations (26 tools → 27; `kb_by_author` now asserts `:total`) AND its tally, which read `(passes − fails)/passes` and so printed `7/9` for 11 checks. Measured 2026-10-18 at `cc53331`: 11 `[OK]`, 0 `[FAIL]`, `==== 11/11 checks passed ====`, exit 0 |
| `scripts/ekdosis_stress.clj` | fork chains/fan-out/amplification on live corpora |
| `scripts/mcp_bench.clj` | MCP surface benchmark on real corpora |
| `scripts/ann_recall_x1.clj` | ANN recall contract on the real x1 cache |
| `scripts/uat_seed.clj` | the §1 fixture seeder |

Report findings to `usertest/SUGGESTIONS.md`. Cite: scenario id, command
used, observed vs expected, and whether a fresh reboot reproduces it.
