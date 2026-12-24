# Plan patterns — structured analytic techniques as citable plan schemas

**Date:** 2026-11-19. **Status:** design gate; no implementation. **Source:**
Heuer & Brown, *Structured Analytic Techniques for Intelligence Analysis*
(Calibre epub). **Ingestion:** the converted text is admitted into the research
cosmos `~/KnowledgeBase/target/hartig-sat/cosmos.edn` through the anagnosis
public path (2,134 hyle / 2,487 blocks; provenance = the Calibre path, license
recorded as local research use). Technique statements below are **short quoted
extents** from that store, not paraphrase-copies; the store holds the full
extents and their block links.

> Key Assumptions Check is "a systematic effort to make explicit and question
> the assumptions … that guide an analyst's thinking." (SAT, ch. 8)

> Indicators are "observable or potentially observable actions or events that
> are monitored to detect or evaluate change over time." (SAT, ch. 6)

> Red Team Analysis is "usually conducted by a permanent organizational unit or
> a temporary group … qualified to think like or play the role of an adversary."
> (SAT, ch. 9)

> Delphi is "a structured process for eliciting opinions from a panel of outside
> experts." (SAT, ch. 9)

## 1. The catalog — pattern cards

A pattern card is a plan schema (a piece; versioned/revocable like every
plugin). **Every card is a plugin dual**: a **TOOL** half (deterministic
machinery: fan-out spec, matrix cell scoring via S1, dossier emission, budgets,
result events) and a **SKILL** half (the procedural text loaded into S2 context
when armed — Heuer's method, quoted from the sources). A tool without a skill is
a verb the model uses blind; a skill without a tool is advice with no handles.
Every card also declares its label: **inquiry** (evidence-driven) or
**advocacy** (a perspective is assigned by design).

### ACH — Analysis of Competing Hypotheses

- **Inputs**: study focus, hypothesis set (2+ hypothesis pieces), evidence set
  (cited extents).
- **Graph shape**: evidence×hypothesis cells fan out; the matrix state is shared
  and merged by a reducer; each cell evaluation is isolated.
- **Tools**: `ask`, `search.semantic|lexical|hybrid`, `links.folded`,
  `spans.for`, `cite.for`.
- **S1/S2**: cell consistency scoring is calibrated **S1 Score** with confidence;
  interpreting *why* evidence is consistent/inconsistent is **S2**; the final
  hypothesis ranking is an **ANALYST** interrupt.
- **Output**: dossier syntagma + TS1 `relation-assertion` pieces
  (`supports` / `inconsistent-with`) over hypothesis pieces; a
  `kosmos-render` table view.
- **Label**: **inquiry**.

### Key Assumptions Check

- **Inputs**: a claim/assessment, its stated evidence, and the analyst's
  assumptions.
- **Graph shape**: assumptions fan out to challenge nodes; each challenge sees
  the assumption and its evidence; no shared mutation.
- **Tools**: `ask`, `search.*`, `spans.for`, `cite.for`.
- **S1/S2**: S1 Score flags assumption salience/confidence; S2 challenges each
  assumption; the analyst records which assumptions survive or fail.
- **Output**: assumption pieces + challenge/refutation assertions; a dossier
  section naming what the conclusion depends on.
- **Label**: **inquiry**.

### Scenarios + Indicators

- **Inputs**: focus question, driver set, time horizon.
- **Graph shape**: scenario fan-out (one Send per scenario, isolated state);
  indicators are separate persisted pieces, not part of the scenario branch.
- **Tools**: `ask`, `search.*`, `cite.for`; future indicator runs use the same
  sense registry and emit result events.
- **S1/S2**: scenario likelihood/indicator salience is S1 Score; scenario
  narratives and indicator interpretation are S2; publishing the watch list is
  an analyst interrupt.
- **Output**: scenario pieces + **indicator pieces** (query, threshold,
  cadence, owner) + a dossier section; indicator pieces are the WATCHFUL NET
  (saved attention).
- **Label**: **inquiry**.

### Devil's Advocacy / Red Team

- **Inputs**: the assessment under challenge, the adversary/role brief.
- **Graph shape**: one isolated adversarial branch (no shared keys), distinct
  author from the original assessment; merge only at the dossier.
- **Tools**: `ask`, `search.*`, `links.folded`, `cite.for`.
- **S1/S2**: S1 selects weak points to attack (Score); S2 builds the adversarial
  case; the analyst decides what survives. **Independence is genotype-based**
  (distinct seat authors), so a same-author echo is not a red-team result.
- **Output**: challenge assertions linked to the original claims; a dissent
  section retained even if rejected.
- **Label**: **advocacy** (a perspective is assigned by design).

### Brainstorming / Delphi

- **Inputs**: question, participant/panel definition, round budget.
- **Graph shape**: one Send per participant/idea with **isolated state**; Delphi
  rounds use a reducer merge and never share working keys between panelists.
- **Tools**: `ask`, `search.*`; no direct cross-panelist context.
- **S1/S2**: S1 clusters/scores ideas (Score); S2 synthesizes and explains
  divergence; the analyst approves the synthesis. Delphi convergence is a
  judgment, never an automatic average.
- **Output**: idea pieces, convergence/divergence assertions, a synthesis
  dossier.
- **Label**: **inquiry**.

### Tool/skill halves of the five cards

| pattern | TOOL half | SKILL half (quoted method + local procedure) |
|---|---|---|
| ACH | matrix fan-out, S1 cell scoring, TS1 assertions, dossier table | "technique … developed by Richards Heuer … application … of Karl Popper's theory of science" (SAT, ch. 7); procedure: list hypotheses, evidence, score consistency, do not rank by amount of evidence |
| Key Assumptions | assumption fan-out/challenge nodes, assertion output | "a systematic effort to make explicit and question the assumptions … that guide an analyst's thinking" (SAT, ch. 8) |
| Scenarios+Indicators | scenario Send fan-out, indicator pieces, sense-tool execution | "identify … [scenarios]"; "indicators are observable or potentially observable actions or events that are monitored to detect or evaluate change over time" (SAT, ch. 6) |
| Devil's Advocacy/Red Team | isolated adversarial Send, distinct author, challenge assertions | "a temporary group … qualified to think like or play the role of an adversary" (SAT, ch. 9) |
| Brainstorming/Delphi | isolated Send per participant, reducer merge, idea pieces | "a structured process for eliciting opinions from a panel of outside experts" (SAT, ch. 9) |

## 1b. Cognitive mechanics (second canon) and the new pattern

### The per-hypha law (maintainer, gate 2026-11-20)

> "Psychology of Intelligence Analysis applies to the human. To the fungus, it
> applies PER-HYPHA."

Cognitive mechanics are properties of the **tip**, not the trunk:

- Every S2 hypha receives its **own skill load**; cognitive hygiene travels with
  the tip.
- Reasoning context **does not propagate between hyphae by default**. Only typed
  tool results may be shared inputs.
- Implicit prompt-inheritance between siblings is the **fungal groupthink
  vector** and must fail design/card review.
- Independence is enforced at the tips; aggregation happens only at
  **quorum/reducer boundaries**.

Review rule: a pattern card that passes a parent prompt, shared scratchpad, or
sibling transcript into a fan-out cell is rejected regardless of output quality.

### Structural groupthink law (genome amendment, 2026-11-20)

Isolation at the tips guards against diffusion of opinion, but convergence
through the **substrate** is the deeper vector: tips that exchange nothing think
alike because they share graph shape, index findability, embedding geometry and
model weights. The structure stores genotype as well as knowledge — relation
vocabulary, plan patterns and sense configuration propagate by the same
mechanisms and are citable in the docuverse. Coherence is beneficial; misfiling
structural convergence as independent evidence is pathological.

Three binding clauses:

1. **Organ identity and weighting.** Every result event carries
   `{tool, leg (lexical|semantic|hybrid), config-epoch (embedding policy/model +
   ranking build)}`. All aggregation — ACH reducer, Delphi rounds, quorum density,
   mindset audit — weights by **(source-provenance, organ), never call count**:
   three citations of one weak source through one organ are ONE vote with
   confidence. Dossier tables show the weights honestly.
2. **Structured silence is inspectable.** Every card carries a gap-check step:
   what the substrate CANNOT say (uncited domains, ranking blind spots, corpus
   holes) rendered as named findings. The mindset-audit card's real purpose is
   this organ; persistent expectations are the geometry itself.
3. **Coupling schedules are card parameters below the genome rule.** Delphi's
   shared aggregates must themselves be organ-weighted per clause 1, or round
   two merely converges the substrate's opinion faster. Red-team and
   Devil's-advocacy cards: coupling is locked **strict, forever**, at the schema.

Membrane law unchanged: S1 scores, S2 interprets, the analyst concludes. What
changes is what S2 interprets is protected from: not sibling chatter, but a
single mind's self-flattery counted as consensus.

Source: Heuer, *Psychology of Intelligence Analysis* (CIA/CSI 1999, US
Government work), official copy fetched 2026-11-19 from
`https://www.cia.gov/resources/csi/static/9a5f1162fd0932c29bfed1c030edf4ae/Pyschology-of-Intelligence-Analysis.pdf`,
ingested local-only into the same research store with a `:source` record carrying
that URL and fetch time (2,646 hyle; 510 blocks for this document). The
maintainer did not own the book; this is the acquired official copy.

### Mindset audit (new card)

- **Inputs**: a source/extent, the assessments that interpret it, the analyst's
  current expectation.
- **Graph shape**: one branch per assessment; queries ask each branch how it
  reads the same source; results compared without sharing working keys.
- **Tools**: `ask`, `search.*`, `spans.for`, `cite.for`.
- **S1/S2**: S1 Score similarity/echo; S2 asks the expectation-challenging
  questions ("what would change my mind?"); the analyst decides whether the
  interpretations are genuinely independent.
- **Echo detection** = the genotype doctrine: same author/source = echo, not
  corroboration.
- **Output**: mindset-audit assertions + a review note.
- **Label**: **inquiry**.
- **TOOL half**: fan-out queries + comparison; **SKILL half**: Heuer's
  expectation-challenging questions (quoted extents from PIA, chs. 2–5).

### Bias skill layer (the SKILL half is the mitigation instrument)

| named heuristic/bias | mechanism | honest scope |
|---|---|---|
| mind-sets / persistent expectations | mindset-audit pattern + echo/genotype check | surfaces expectation lock-in; does not remove it |
| availability | sense-tool evidence search + a skill that asks "what evidence did I not request?" | surfaces sampling gaps |
| anchoring | anchoring-check S2 skill; ACH requires independent cell scores | surfaces the anchor; S1 calibration still decides |
| belief perseverance | ACH matrix + Key Assumptions check | surfaces disconfirming evidence |
| engagement / overconfidence | confidence reporting + calibration audit (S1 probabilities) | measures calibration; does not cure bias |
| presumptive causality | counterfactual-flip skill + premortem/what-if | surfaces causal assumptions |
| hindsight | editions/time-stamped provenance + hindsight-check skill | surfaces retrospective rewriting |
| representativeness | **GAP** — no dedicated pattern in this catalog yet | listed, not skipped |

**Honest limit (law):** skills do **not** remove biases; they surface them at
review time. The membrane is analyst review. Claiming "debias" would be a
documentation defect.

### Quality of evidence -> surface honesty flags

The surface's `degraded` / `indexing` / `query-truncated` / `render-omitted`
flags are the organism's source-credibility data. A skill instructs S2 to
**report the flags it saw** alongside any conclusion; the tool half records the
flags in result events. No client invents a credibility score beyond them.

### Analysis of the unexpected -> indicators

Heuer's vigilance/surprise chapter is the theoretical parent of **indicators**:
saved attention is institutionalized vigilance. Indicators v1 cites the relevant
extents by extent in the research store; the indicator is a study decision, not
a session query.


### Hypha model completion (maintainer doctrine, 2026-11-20)

> "Each hypha is determined by its genome (structure) and by its purpose (which
> node it researches). Hyphae can spawn other hyphae that report to them."

- **Genome** = the plan syntagma (shared DNA, plan topos); **epigenetic role** =
  the hypha's position in it.
- **Hypha identity** = `(plan-topos, step, target-topos)` — reportable, citable,
  retractable, not an ephemeral thread.
- **Spawning** = a parent authors a child plan through the gated surface and runs
  a nested interpreter invocation; `spawns` / `reports-to` relation assertions
  record lineage in the docuverse.
- **Budgets are heritable**: a child slice comes from the parent's own, depth
  ceiling default 2; over-allocation is a typed failure. A starved child is
  retracted and its parent receives a typed failure to decide.
- **Information law**: a child reports CONCLUSIONS — cited, organ-weighted pieces
  — never raw reasoning. Uncertainty percolates up to the nearest living node;
  the analyst remains the only terminal membrane.
- **Self-investigation**: spawn lines, reports and retractions are pieces, so
  ACH/evaluation can run on the mycelium itself.

### Inter-hyphal channel species (binding)

1. **Deterministic relay**: typed payloads only; pure data, the only channel into
   a receiver's evidence set.
2. **System-one (Jev-class)**: calibrated judgments about the sibling's WORK —
   consistency, staleness, rerank, discordance — carrying judgment, probability,
   organ and its own weighted result event. It ROUTES; it never becomes evidence
   or a citation. A quorum of sibling S1 opinions is substrate echo.
3. **Reasoning-to-reasoning**: blocked by default. A plan assertion may open a
   declared, citable exception; the analyst approves at plan time, never a
   runtime whisper.

## 2. Architectural fits (shipped mechanics)

- **ACH matrix** = TS1 typed assertions (`relation-assertion`, `supports` /
  `inconsistent-with` types) over hypothesis pieces + `kosmos-render`'s table
  renderer (package `~/apps/kosmos-render`, `render_blocks`).
- **Red-team independence** = the corroboration doctrine's genotype/echo rule
  (`docs/research/corroboration-gating-2026-11-19.md`): distinct seat authors are
  distinct genotypes; a same-author second link is an echo.
- **Delphi isolation** = LangGraph `Send` fan-out with per-Send state
  (`harness/graph.py`, `harness/discourse.py`); a reducer merges only the
  declared outputs (no shared keys).
- **Indicators / watchful net** = persisted indicator pieces (query + threshold
  + cadence) executed by the sense tools (`src/hartig/sense.py`), emitting the
  same result events as a chat turn. This is a **new surface concept**: saved
  attention, not a session-only query.
- **Premortem / what-if** = counterfactual search over the study focus object
  (`SessionState.study`; `docs/research/discursive-harness.md` §8), not a new
  graph engine.
- **Pattern cards as data** = manifests/pieces (spore format,
  `docs/research/pane-extension-api.md`), so a pattern is citable, versioned and
  withdrawable; the gate reviews cards before they ship.

## 3. Evaluation (ch. 13, turned on the harness)

Each card carries success criteria that the calibration-audit machinery can
measure:

| pattern | success criterion | measurement plan |
|---|---|---|
| ACH | ranking agrees with later analyst conclusion (and with independent ACH runs) | store the final ranking + later conclusion; agreement rate; S1 cell-confidence calibration (Brier/ECE) where outcomes exist |
| Key Assumptions | rejected assumptions were later falsified; surviving ones held | link assumption pieces to later evidence/withdrawals |
| Scenarios/Indicators | indicators fire before/after the change they name; false-alarm rate | indicator result events vs later analyst-labeled change |
| Red Team | identified weaknesses accepted by the analyst or later confirmed | challenge assertions linked to later corrections |
| Brainstorming/Delphi | synthesis survives analyst review; divergence correctly captured | analyst accept/reject + later reuse |

Where data is thin (a single run, no later conclusion) the card reports
**unquantified**, not a fabricated score. The calibration audit auto-demotes
S1 gates to proposal-only when calibration degrades (agent-harness.md).

## 3b. Bias mitigations by mechanism

The dedicated survey section lives in
`docs/research/harness-modularity-survey.md` §8; it maps each named
heuristic/bias to the tool/skill/pattern addressing it and lists the unmapped
ones (currently representativeness) as gaps.

## 4. Gate decisions

1. **Cards reviewed before any pattern ships**; label (advocacy|inquiry) is
   mandatory and displayed in chat/run-console.
2. **Saved attention lives in pieces**: an indicator is a query+threshold+
   cadence study decision, citable and versioned; last-writer discipline like
   focus. Session-only indicators are rejected.
3. **S1/S2 split is law**: S1 scores cells/ideas; S2 interprets; the analyst
   concludes. Heuer's skill caveat is the membrane law restated — no technique
   output is published without analyst review.
4. **No fleet verbs** in patterns; broker rows 3-4 are unaffected.
5. Approve the evaluation metrics and the "unquantified" reporting rule.

## 5. Proposed implementation rows (after approval)

1. **Indicators v1** (smallest, most net-changing): indicator piece schema,
   add/list via gated surface, execution by sense tools, result events, a
   watch-list pane/dossier section, last-writer/revocation tests.
2. **ACH v1**: hypothesis/evidence pieces, cell fan-out + S1 stub scoring,
   analyst interrupt for ranking, typed assertions + table output on the
   showcase store.
3. Key Assumptions Check.
4. Scenarios + Indicators Validator.
5. Devil's Advocacy / Red Team (independence by author).
6. Brainstorming / Delphi (isolated Send + reducer).

### ACH v1 implementation choice (2026-11-20)

Hypotheses are dedicated `hypothesis` pieces (content), **not** `relation-type`
taxonomy pieces. The matrix cells are TS1 `relation-assertion` pieces with
relations `ach-supports`, `ach-inconsistent-with`, `ach-neutral`, and payload
`{type, hypothesis, evidence, confidence, probability}`. Evidence remains
existing fact pieces cited by topos. This keeps taxonomy registration out of the
critical path while preserving typed arcs.
