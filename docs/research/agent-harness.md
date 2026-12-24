# Agent harness — design of record

**Date:** 2026-11-19. **Status:** design only; no implementation in this strand.
**Scope:** how Hartig becomes an orchestrator of real OpenRig agents without
turning the viewer into the organism. The substrate is LangGraph 1.2.23 (MIT,
Python-native), with a SQLite checkpointer; the metaprogram lives in the cosmos,
not in runtime graph mutation.

## Sources this note builds on

- `agent-operated-software` skill: agents are part of the backend/control loop;
  Markdown/structured artifacts are the control plane; deterministic mechanics in
  tools, judgment in agents; repair the narrowest authoritative layer.
- `openrig-skills` index: seat/fleet conventions (queue rows, seats, rigs,
  handover, watchdogs).
- `docs/research/hartig-design.md`: `:28` hyphae = agents launched at nodes;
  `:30` anastomosis as **compatibility-gated** corroboration; `:33` quorum/
  fruiting as a **density-like threshold** with no measurable "evidence mass".
- `docs/research/mycology-mappings-2026-11-18.md` verdicts: fusion is not
  verification; `:collision`-means-present is a blind union (known gap); one
  `het` locus suffices for incompatibility; fruiting is real but unquantified.
- `docs/research/corroboration-gating-2026-11-19.md`: the gate is **cooperative**
  by maintainer ruling; a fusion validator is not a row.
- TS1/TS2 (`bde9fb6`, `7aa66b2`): relation kinds on the boot path; reified
  relation assertions; subject-relative fold (`:from`/`:to`); monotone
  withdrawal (D4); `:content-hyle`. The harness output format has a real home.
- Jev/TypeSafe System One (`docs.typesafe.ai/concepts/system-one`), the
  LangChain harness note (`langchain.com/blog/building-a-harness-with-jev`), and
  the Scale Labs caution ("To Jev or Not to Jev"): System-1 decision models are
  fast, calibrated, structured **decisions**, not perception or generation.
- LangGraph docs (`docs.langchain.com` graph API, fetched 2026-11-19;
  Send/Command/Command.PARENT, interrupt/resume, checkpointers): **a compiled
  graph's topology is fixed** — "the topology is fixed when you build the
  graph".
  The design below therefore compiles a working graph **from cosmos data** and
  never mutates a compiled object.

## 1. Hypha lifecycle (with the S1 pre-phase)

A hypha is launched **at a node**, not as a free chat. The lifecycle:

1. **Sense (deterministic):** the daemon reads the node's surface answers —
   piece, fold relations, spans, lineage, cite — and builds a typed state.
2. **S1 decision (calibrated, no generation):** ask an S1 primitive a typed
   question over that state (section 5). The answer fixes the escalation rung:
   deterministic path, proposal, or an S2 seat row.
3. **Dispatch:** if judgment is needed, enqueue an OpenRig queue row to a named
   rig/seat with payload `{node topos, transform, budget, state digest, S1 answer
   + probability}`. The row is the durable unit; the app does not simulate it.
4. **Track:** the daemon reacts to row state (closure/cancel events; a watchdog
   poll is the fallback). A LangGraph run that has launched a row returns
   **interrupt** and is resumed by row closure (durable across restarts).
5. **Cancel:** a cancel request closes/cancels the row and resumes the graph with
   a typed cancel result; no thread is killed, no work is silently lost.
6. **Return:** the agent admits/link/withdraws **through the gated MCP surface
   with its own author** (`<operator>/<agent>`), never the app writing on its
   behalf. The harness reads the result back through the same public surface.

## 2. Transform menu becomes real

Doctrine: tokens only where judgment is needed; mechanical work stays
script-driven.

| menu entry (examples) | class | why |
|---|---|---|
| resolve methexis / open lineage / show spans / cite | **pure surface** | the fold, lineage, spans and cite already answer; no agent |
| crawl members, reconcile counts, render a dossier skeleton, verify a gate | **script** (Clojure/Python driver over MCP) | deterministic mechanics; zero tokens |
| judge a source, phrase a claim, choose what to omit, draft a section | **agent** (OpenRig seat row) | S2 judgment; authored provenance |
| route to a seat, propose/withhold escalation, salience for a crawl | **S1 decision** (choice/score/noul) | calibrated decision, no text |

The menu shows the class and, for agent entries, the target seat and budget
before dispatch. A menu entry never silently degrades an agent operation to a
script or vice versa.

## 3. Corroboration loop (anastomosis)

Two hyphae claiming the same fact produce **editioned relation assertions**
(D4): each claim is an assertion piece plus its two links; a later edition may
withdraw (monotone). The anastomosis gate asks:

> Does the new assertion **corroborate**, **contradict**, or **echo** an existing
> one?

- **Echo** = same author identity (same genotype): recorded, never counted as
  confirmation.
- **Independence** = distinct seat authors = distinct genotypes; the cooperative
  validator checks compatibility before fusion.
- **Contradiction** = a recorded refusal, not a silent merge.
- The **S1 NOUL** answer is the pre-gate: it returns a typed decision plus
  probability (section 5); the conditional edge routes to corroborate / refuse /
  escalate to an S2 seat row. It never writes a piece.
- The **S2** seat row (when the gate says judgment) admits the assertion/refusal
  through the gated surface with its author; the harness only orchestrates.

Data shape on paper:

```text
assertion piece :relation-assertion  (address from admit)
  link from  -> A
  link assertion -> B
  :relation-type -> authored-work   (relation-type piece)
  edition/withdraw fields per D4    (monotone)
fold view of A: {relations: [{assertion, relation-type, other, direction, withdrawn?}]}
app view: CONNECTIONS section grouped by type; legend glyph/hue per type
```

## 4. Fruiting threshold

Quorum is **density-like**, not a measured mass (Q1/Q2). The design says only:
a threshold exists, it is density-like, and the **analyst approves** fruiting.
A proposal names the evidence set, the unresolved contradictions, and the
independence count; it is a decision (human interrupt), not a publish unit.
Growth (assertions) is continuous; fruiting is a gate.

## 5. S1 layer — typed decisions, not perception

Jev/System One returns **Choice / Score / Noul / Box** with probabilities over
surface-built state. Mapping to the biology-corrected lines:

| design line | S1 primitive | answer | use |
|---|---|---|---|
| anastomosis compatibility (corroborate / contradict / echo) | **Noul** | typed class + probability | pre-gate before any S2 row |
| hypha routing (which seat/transform) | **Choice** | one option + probability | dispatch payload |
| salience / quorum density | **Score** | score + confidence | crawl? dossier proposal? |
| escalation | thresholds on the answers | high → deterministic; mid → **proposal** (legend/queue); low → **S2 seat row** | attention economy, quantified as probability, not mass |

**State construction.** S1 state is assembled **only from surface answers**
(piece, fold, spans, lineage, cite); the zero-client-derivation rule applies to
the sensing layer too.

**Attribution dissolves at S1.** System-1 models generate nothing; they decide.
S1 answers are routing/proposal signals inside queue payloads and render hints;
they are never pieces and need no author. Authorship reappears only where an S2
seat turns a decision into content; that seat is the author, and the model is
named in provenance.

**Elasticity (S1 SPI).** Interface: `(state, primitive_spec) ->
(typed_answer, probability, confidence)`. At least two implementations:

1. `typesafe/jev-latest` over `POST /v1/systemone` (external API). This is the
   fleet's first **external inference transport**: state per-call price and an
   egress stance. **Case content is never sent to an external S1**; case lanes
   are local-only.
2. A local stand-in tier: embedding-similarity scorers and small structured-
   output models (e.g. Ollama) behind the same SPI. The architecture never
   depends on the vendor; the class is first-class, the vendor swappable.

**Economics and calibration guard.** Jevons discipline: per-strand S1 call
budgets enforced by the hub (the wall-ms precedent, spent on decisions). A
calibration audit periodically samples S1 answers against S2 judgment on the
same questions (the Scale Labs caution), reported as a findings artifact; if
calibration degrades, the rung **auto-demotes to proposal-only**.

**Failure modes.** Uncalibrated-by-aggregation caveat stated; API failure →
deterministic fallback path; an unavailable S1 never blocks the hypha lifecycle
and degrades loudly, not by wedging.

## 6. LangGraph substrate — the mushroom is data

Verified constraint: a compiled graph's topology is fixed. Therefore:

| biology / design | LangGraph mechanism |
|---|---|
| **host graph** = stable interpreter, compiled once | reads a **plan syntagma** from the cosmos at run time and builds a fresh `StateGraph` from its typed assertions (`this-node-routes-to`, `this-step-needs-agent`, `this-branch-waiting`) |
| **growth** | admit new plan assertions; the next compile includes them |
| **withering / starvation** | monotone withdrawn editions (D4); the interpreter recompiles and pruned edges get **no Send**. M3/M4 starvation and autodigestion are represented as data too, not as runtime mutation |
| **hypha** (one worker per item; count known at runtime — the foraging line made literal) | `Send` fan-out to worker nodes |
| **S2 judgment** | a worker enqueues a seat row (node/task/budget) and returns **interrupt**; row closure resumes with `Command(resume=...)` |
| **durability** | SQLite checkpointer: the run survives process/machine death (the rhizomorph) |
| **anastomosis** | `Command(goto=..., graph=Command.PARENT)` merges concurrent branches; reducers fuse writes |
| **compatibility / corroboration** | the S1 NOUL gate is the **conditional-edge function**; no text generation at routing |
| **fruiting** | compiled-and-run plan + emitted dossier syntagma; analyst approval is a first-class `interrupt` |
| **state plane split** | checkpointer = **process state** (volatile run truth); cosmos = **provenance** (what was asserted, by whom, withdrawn when). The checkpointer is never the memory of record |
| **process boundary** | a companion **hypha daemon** launches rows and reads/writes only through the gated MCP surface; Hartig stays the viewer, panes untouched |
| **dependency** | `langgraph==1.2.23` (PyPI, MIT, Python 3.10+) + one checkpointer backend (SQLite) — no new server |

No runtime mutation of compiled objects; no pretending the substrate is more
alive than it is.

## 7. Safety and identity

- **Authors are mandatory**: every piece an S2 seat writes has
  `<operator>/<agent>` provenance. S1 answers are not pieces (no author).
- **Gate refusals are answers**: exit-3 class (authority/validation) passes
  through as a visible node/row failure with its typed cause; never retry
  blindly, never edit the store to unblock.
- **CAS**: any store the harness writes uses `KB_CAS=1`; the surface decides
  collisions; the harness does not widen or mint authority/profiles.
- **Case egress**: external S1 is **never** given case content; local tier or
  no S1. Proposals and findings artifacts follow the redaction gate.
- **The app is a viewer**: it does not write on an agent's behalf and does not
  own the row's content.

## 8. MVP cut (one provable loop)

On the showcase cosmos: one **plan syntagma** with ~6 typed assertions; the
interpreter compiles it; one **local S1 gate** (no external API); one **seat-row
node** that interrupts and resumes on row closure; one deliberate **withdrawal
mid-run** showing the branch disappears on recompile; the run's assertions and
withdrawals readable in the visualizer's CONNECTIONS section. That single loop
— data grows a graph, the graph acts, acts write data, withdrawal withers it —
is the mushroom, end to end.

## GATE AMENDMENT — CORRECTION 2 (2026-11-19)

The director's gate form said "one real OpenRig queue row per S2 step". The
maintainer corrected that on 2026-11-19: **OpenRig is the development fleet,
never the product runtime.** Decisions amended as follows; all other decisions
stand.

- **Decision 4 (hypha lifecycle), revised:** S2 = an **in-product model node by
  default**, called in-process through the LangGraph node against the configured
  local tier (Ollama; loopback-only; case content never leaves the machine; API
  tiers opt-in per plan). An **OpenRig queue row is an optional external
  adapter**, opted in per plan step, annotated with its trust/egress posture.
  Interrupt/resume/checkpoint machinery is unchanged; only who runs the step
  changes.
- **Decision 6 (boundary), refined:** the harness is a **module inside the
  Hartig repository/process**, not a product "companion daemon"; UI panes are
  views over it. OpenRig is named explicitly as fleet-only.
- **Attribution:** the director's gate spec erred; the maintainer corrected it
  (2026-11-19). Code evidence: `harness/queue.py` (`ModelQueue` default,
  `HybridQueue` per-step rig opt-in), `harness/README.md`, harness PROGRESS.

## Decisions for the maintainer gate

1. Approve LangGraph 1.2.23 + SQLite checkpointer as the harness substrate, with
   the **data-as-metaprogram** interpreter (no runtime topology mutation).
2. Approve the S1 SPI and the two named tiers; **case egress ban** to external
   S1; local tier default.
3. Approve the S1 escalation ladder (high deterministic / mid proposal / low S2)
   and the calibration-audit auto-demotion.
4. Approve hypha lifecycle: queue row payload, interrupt/resume on closure,
   cancel semantics, results only through the gated surface with the agent's
   author.
5. Approve the fruiting gate as a human interrupt with a density-like,
   unquantified threshold.
6. Approve the companion-daemon boundary (Hartig stays the viewer).


## GATE APPROVED (2026-11-19)

All six decisions above were **approved as proposed** by the maintainer via the
director's gate form (channel: maintainer → director form, 2026-11-19). Proposed
row 1 is **IN FLIGHT** (companion daemon skeleton: LangGraph 1.2.23 + SQLite,
plan-as-data, stubbed S1 SPI, one real seat row, withering test). Rows 2-5 remain
proposed and gate on row 1's evidence.

## Implementation rows proposed (design-first, after approval)

1. Harness skeleton: daemon + LangGraph interpreter + SQLite checkpointer; one
   plan syntagma, one local S1 gate, one seat row, withdrawal/recompile test.
2. S1 SPI: Jev adapter (external, egress-guarded) + local stand-in; typed
   primitives (Choice/Score/Noul); budget and calibration-report plumbing.
3. Corroboration loop: assertion editions + NOUL pre-gate + S2 row; data shape
   pinned on a purpose-built store, then the rebuild.
4. Fruiting proposal: evidence set + independence count + analyst interrupt;
   dossier syntagma emission through the gated surface.
5. Viewer integration: a read-only harness section (run state, rows, S1
   decisions) beside CONNECTIONS; no pane writes.

## Open items / honest gaps

- LangGraph checkpointer choice (SQLite) is design-level; the exact serialization
  schema and migration story are implementation rows.
- Jev's pricing, rate limits and data-retention terms must be read at integration
  time; this note fixes the **stance** (case content never leaves the machine).
- The density-like fruiting threshold remains unquantified by the biology; the
  calibration audit measures S1 decisions, not "evidence mass".
