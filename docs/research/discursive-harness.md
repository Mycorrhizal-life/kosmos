# Discursive harness — sensing as tools, a multi-turn loop, a brokered fleet

**Date:** 2026-11-19. **Status:** design gate; no implementation. **First law**
(verbatim, maintainer; relayed through qitem-20261119213913-bca5ad07b257c788,
sourceSession example/omp-director):

> **SEMANTIC SEARCH IS A TOOL FOR THE LLM AS MUCH AS FOR THE HUMAN.**

(Wording verbatim; capitalisation as in the source row. The note's prose may
use sentence case, the quoted law stays in capitals.)

The chat pane's phase A is the seed: the same surface answers must become
model-callable **sense tools**, so human and hypha use one pipeline with the
same honesty, budgets and result events.

## 1. Symmetric sensing — the tool catalog

Register the reads already used by chat/visualizer as typed tools
(`state -> answer`):

| tool | arguments | answer | notes |
|---|---|---|---|
| `search` | query, mode (`lexical`/`semantic`/`hybrid`), limit | hits + mode/degraded/cause/indexing/query-truncated | branch on shape, never on family |
| `search.lexical` / `search.semantic` / `search.hybrid` | query, limit | same answers, one mode per name | the dotted form the source row names |
| `ask` | question, mode, limit | hits with citations/attribution | one call; leg reported |
| `links.folded` | topos | `{topos/backlinks, relations}` (both shapes accepted) | TS2 fold, `include-relations` |
| `spans.for` | topos | `{source, off, len, holders, holder-docs}` | transclusion inverse |
| `lineage.of` | topos | root/current/ancestors/leaves/ambiguous | editions |
| `cite.for` | topos | ordered citation manifest | provenance rows |

**Chat phase A internals become tool calls.** The human's question and the
model's question enter the same tool pipeline (authorize → budget → execute →
result event). The chat/run-console renders built-in and grown tools uniformly;
neither path invents an answer the surface did not give. Typed refusals and
flags are part of the tool result, not an exception to hide.

## 2. The discursive loop

One chat exchange is a **LangGraph thread**:

- The S2 model may call sense tools **multi-turn** inside one exchange (ask →
  follow up on a citation → check spans → answer).
- The thread is conversation state: durable, resumable, checkpointed
  (SQLite). The checkpointer is **chat memory**, not provenance; promoted
  content goes through the gated surface with its author.
- Tool calls are bounded by the same per-exchange budget (calls, wall-ms,
  bytes) as the human path; exhaustion is a typed result.
- The final answer renders the same `leg`/flags/citations chat phase A shows;
  a model answer without a surface basis is not representable as a tool result.

## 3. Fleet facet — opt-in, brokered, never shell

OpenRig is the development fleet, never the product runtime. A **fleet facet**
may be enabled per plan/exchange to let a hypha inspect or nudge the fleet, but
only through a **BROKER** with typed verbs — never a shell, never ambient
credentials.

**First catalog (read-mostly):**

| verb | class | fields | approval |
|---|---|---|---|
| `queue.list` / `queue.show` | read | filter, id | none (audited) |
| `seat.ps` | read | — | none (audited) |
| `capture` | read | session, lines | none (audited; output may be case-sensitive) |
| `queue.create` | write, non-destructive | destination, summary, body, plan-topos | analyst interrupt |
| `queue.note` | write, non-destructive | id, note | analyst interrupt |
| `seat.nudge` / `seat.send` | write, non-destructive | session, text | analyst interrupt |

**Excluded from the first catalog:** daemon control, seat teardown/restore,
rig down/up, queue deletion, permission changes, and any verb that can widen
authority. Those are maintainer-only surfaces.

**Broker rules:**

- Every command carries the **plan-piece topos** (what authorizes this exchange)
  and the **operator principal**; the broker calls the fleet with the operator's
  authority. An agent never mints or widens a grant.
- Every write requires an **analyst-approval interrupt** before execution; the
  run pauses (LangGraph interrupt) and resumes with the decision.
- Every command (read or write) writes an **audit row** into the case cosmos:
  verb, arguments (redacted as policy requires), principal, plan topos,
  decision, result, timestamp — through the gated surface, authored by the
  broker/operator.
- Outputs (especially `capture`) are local; no egress of case content. The
  broker applies redaction/allow-list policy before returning.
- Failure is typed; a refused fleet verb is a node failure with its cause, never
  a retry loop.

## 4. Survey anchor — symmetry of sensing

Add to `harness-modularity-survey.md`: dsh's tool pipeline/tutorial ch.7 and the
operator's **live relay of this week's director/seat activity** (the transport
lesson: a broken channel/RPC must degrade loudly; no case data here) both point
the same way — the harness owns the pipeline, tools are the interface, and a
failed transport is a typed result. The human chat and the model hypha must be
two consumers of the same sense tools, not two implementations.

## 5. Trust-tier summary

| tier | examples | execution | approval | audit |
|---|---|---|---|---|
| sense (read) | search/ask/links/spans/lineage/cite | in-process, surface only | none | result events |
| fleet read | queue.list/show, ps, capture | broker (operator principal) | none | yes |
| fleet write (non-destructive) | queue.create/note, seat nudge/send | broker | analyst interrupt | yes |
| fleet destructive | down/up/restore/daemon/permissions | **not in first catalog** | maintainer only | yes |
| grown tool | plugin tool facet | server-side pipeline | diff review before registration | result events + capability piece |

## 6. Gate decisions

1. **Tool catalog**: BOTH forms are shown, not silently merged —
   - one `search` with a `mode` argument (6 entries: search/ask/links.folded/
     spans.for/lineage.of/cite.for), and
   - the row's dotted names as separate entries (8 names: `search.semantic`,
     `search.lexical`, `search.hybrid`, `ask`, `links.folded`, `spans.for`,
     `lineage.of`, `cite.for`).
   Decide whether `ask` is one entry or mode-split; do not let the six-entry form
   look like an override of the eight-name row.
2. **Budgets**: per-exchange call/wall/byte defaults; refusal shape.
3. **Multi-turn policy**: max tool rounds per exchange; citation-following
   limits; when the model must stop and ask the human.
4. **Broker transport**: typed local interface (socket/stdio) and its trust
   boundary; principal propagation and audit schema.
5. **Approval UX**: where the analyst interrupt renders fleet-write diffs and
   how a decision is recorded.
6. **Capture/redaction**: policy for terminal captures (case-sensitive output)
   before any model sees them.

## 7. Ordered implementation rows

1. **Sense-tool registration refactor**: wrap the six reads as pipeline tools;
   chat phase A calls them (one pipeline for human/model); honesty/budget/
   result events pinned.
2. **Multi-turn loop**: LangGraph thread per exchange, checkpointed chat
   memory, tool-call budget, citation-following; resumable after restart.
3. **Broker contract**: typed fleet verbs, operator principal, plan-topos
   requirement, audit rows, read verbs first; no destructive catalog.
4. **Fleet facet (opt-in)**: menu/chat invocation with analyst interrupts for
   writes; capture redaction; demonstrated read-mostly only.
5. **Grown sense tools**: once the plugin tool facet exists, sense tools are
   just the first registry entries; capability self-description cites them.
   (Fleet facet is row 4; grown sense tools is row 5 — "fleet last" would be
   off by one.)

Phase D is design only; no implementation in this strand.

## 8. Study focus (V2 hook)

The study-focus object (V1 shipped: `{query, topos-set, mode, source, origin}` in
`SessionState`; modes pin/auto/study; answer re-centers the net; `x`/shift-root
returns to the global root) is also the **co-attention grounding** for the
discursive loop:

- The focus object is part of the **state fed to S1/S2**: the model knows what
  the analyst is looking at, which citations are on screen, and which study mode
  is active.
- `set_focus(query, topois, mode, origin)` becomes a **model-callable sense
  tool** (same pipeline as search/ask); the model can demonstrate a finding by
  pointing at its evidence.
- Two writers, one object: human gesture and model tool write the same session
  focus. **Last writer wins**, and the status names who steered last
  (`origin: human|model`) — no hidden second focus.
- Focus remains session state, never store-side; V2 implementation is gated on
  the Phase D sense-tool registry (first row) and the plugin tool facet.

## GATE APPROVED (2026-11-19, Phase D row 1)

Approved by the maintainer via the director's gate form (row qitem-20261119221809-6780cbb20c10c4ed; source example/omp-director):

1. **Eight named sense tools are canonical** (`search.semantic`,
   `search.lexical`, `search.hybrid`, `ask`, `links.folded`, `spans.for`,
   `lineage.of`, `cite.for`). The merged one-`search(mode)`/six-entry form is a
   documented equivalent projection, not an override.
2. **Lane budget defaults**: 8 sense calls per exchange (`DEFAULT_MAX_CALLS`),
   wall/bytes as the harness budget; plan annotations may raise visibly.
3. **Multi-turn policy**: bounded tool rounds per exchange; citation-following
   limited; exhausted budgets/rounds refuse with a typed shape.
4. **Broker**: typed local socket, operator principal, plan-topos required,
   surface-audited rows.
5. **Approval card**: rendered in the chat pane for brokered writes.
6. **Capture redaction**: reuse `scripts/redact_gate.py` pattern machinery.

Rows 3-4 return to this gate with read-verb evidence.
