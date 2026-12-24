# Hypha wire — a belief-free message layer

**Status: DESIGN NOTE (hypha wire design gate), maintainer-approved 2026-12-02 after the brainstorm.
Doc-first; dual review (reviewer + security-reviewer) before any stage code.** Revision 2 (2026-12-02)
applies the security review: the organ is out of the quorum dedupe key, law 9 gains its matrix row, and
refusals-as-facts and refutation direction gain named tests. Positioning: internal
communication for the rhizome — the nervous system the multi-cosmoi architecture (`5797bcc`) and the
fleet gate (`f69df4fb`) both wait on. It is explicitly **not shared state**: the wire carries references
and transient coordination; the cosmos keeps only what would be a loss not to exist.

## 0. Verdict — one law, four decisions

**A belief is never a message type.** The only currency between minds is a re-verifiable reference:
topos + quoted span + sender identity + verification state. Hallucination spreads only when claims
travel without their chain; here the chain is the payload's requirement.

1. **Schema (stage 1).** Four message classes (`lead`, `refutation`, `delegation-request`,
   `notification`); every citation carries a verification state and a cost-to-check; the schema is
   CLOSED, so a free-standing belief has no field to live in.
2. **Topology.** Pull-first; direct address or a ledger query; broadcast has no API. Rate limits are
   per identity and charged to the sender's own envelope (spam is self-funded).
3. **Verification.** Lazy for leads, synchronous for anything that would write; quorum is independent
   re-verification deduped by verification-signature — source topos + span + extent bytes, and **never**
   the organ — then weighted by (source-provenance, organ), never call count.
4. **Domiciles.** Transient coordination lives on the wire (state + spine, TTL); permanent claims
   (refutations) and grants live in the cosmos; judgments about behaviour (priors) live **nowhere** —
   they are recomputed from the record.

## 1. What the tree has today (grounded, as of `8a33a5b` hartig / `86876a4` kosmos)

| Concern | Today | Where |
|---|---|---|
| Typed envelopes | species `deterministic` (the only evidence-bearing one), `system-one` (routing only), `reasoning` (blocked by default); `deliver()` validates and refuses loudly; budget charge per envelope | `harness/channels.py` |
| Event spine | append-only JSONL per thread (`ts, thread, kind, …`); replay is a separate reader | `harness/events.py` |
| Hypha topology | registry with `spawn(parent=…)`, `top_level()`, `children(parent)`; per-hypha state file | `src/hartig/hypha.py` |
| Transient state | `~/.local/state/hartig/`: `hyphae.json`, `channels.db`, `hypha-secrets/`; TTL/expiry precedent in caveat span grants | `hypha.py`, `constellation.py`, `caveat.py` |
| Budgets | per-exchange profiles `{exchange:(5,12), research:(8,16), symbiont:(2,4)}` — not per identity | `harness/discourse.py` `BUDGET_PROFILES` |
| Attention grammar | new-message pill (`#chat-new`), status dots from the event file, card walk, typed LED text | `src/hartig/chat.py` |
| Permanent relation claims | `:relation-assertion` — registered app kind, **author-excluded, order-aware** recipe `relation-assertion\|<type topos>\|<from>\|<to>`; dedup by address; corroboration is §2's job | `docs/research/typed-syndesmoi-2026-11-19.md` §1 |
| Capabilities | local macaroon-shape caveat chain, once/span/expiry, fail-closed for the four proposal ops | `src/hartig/caveat.py`, `admission.py`; `docs/research/caveat-attenuation-design.md` |
| Groupthink weighting | organ identity `{tool, leg, config-epoch}`; aggregate by (source-provenance, organ), never call count | `docs/research/plan-patterns.md` "Structural groupthink law" (`9ef5386`) |
| Promotion preflight | dangling quoted source aborts before any write; ambiguous/moved extents stay link-only | `src/hartig/chat.py` promote path (`07359fd`) |

## 2. The schema (stage 1)

One message is a JSON object with a CLOSED field set:

```
{:v 1
 :class "lead" | "refutation" | "delegation-request" | "notification"
 :id "<sha256 of the canonical body>"          ; deterministic dedupe, never a random id
 :sender {:name "<identity leaf>" :key-id "<cosmos id>"?}
 :ts "<iso8601>"  :ttl-s <seconds>              ; transient classes only
 :citations [{:topos "<64-hex>"  :span "<off.len>"?}
             :verification {:state "verified-on-read" | "unverified"
                            :checked-at "<iso>" :organ {:tool … :leg … :config-epoch …}
                            :expires-at "<iso>"}
             :cost-to-check {:bytes <n> :calls <n>}}]
 :rationale "<sender-describing text only>"     ; NEVER evidence, never trusted
 ;; class-specific:
 :against "<topos>"            ; refutation: the claim refuted
 :replies-to "<topos>"?        ; refutation: chain edge
 :authority-needed {...}       ; delegation-request: the capability asked for
 :parent "<hypha id>"          ; delegation-request: the node asked
 :tier "RED" | "AMBER" | "GREEN"  :subject "<topos>"  ; notification
 :who-could-not-answer [ … ]}  ; notification: the escalation ladder
```

Rules, each with a typed refusal:

- `lead` and `refutation` require **at least one citation** (`:no-citations`); a refutation must also
  name `:against`.
- Every citation requires a **verification state** (`:bad-verification-state`), a **span/digest that
  resolves** against the cited piece (`:citation-not-found`, `:span-out-of-range`), and a positive
  **cost-to-check** (`:bad-cost`).
- The object is **closed**: any unknown key is refused (`:unknown-field`). There is deliberately no
  field named `claim`, `assertion`, `fact`, `belief`, `content` or `summary` — so a free-standing
  belief has nowhere to go.
- `rationale` is the only free text and is parsed as `:evidence false`. It cannot satisfy a citation
  requirement and is stripped from anything that becomes evidence or a card citation.
- `:id` is the digest of the canonical body, so a retried send is the same message (`:collision` is not
  an error; it means "already said").

**The adversarial test the reviewer must fail to break:** write "X is true" as a valid message. The only
ways are (a) a `lead` whose citations resolve to the source of X — that is the chain, not the belief;
or (b) text in `rationale`, which is non-evidence and cannot be ingested or cited. A test writes each
attempted belief field and asserts `:unknown-field`; a test writes a citations-empty lead and asserts
`:no-citations`; a test ingests a rationale-only message and asserts it yields no evidence.
**Refusals are facts**: every refusal is recorded against the sender's reliability prior (L5).
Its test is `test_refusal_recorded_against_sender_prior` — a refused message leaves a prior event, not
just a dropped payload.

## 3. Topology — pull-first, no broadcast

- `wire.send(message, to=<hypha id>)` requires exactly one destination; the wire has **no broadcast
  API**, and a message with a fan-out field is refused `:broadcast-forbidden` (epidemic control).
- `wire.publish(message)` inserts a lead into the ledger for pull. `wire.query(task)` returns candidate
  leads matching the task; the consuming mind verifies each before ingest.
- The ledger is SQLite in the transient state dir (`wire.db`), one row per message with `created`,
  `ttl-s`, `state`. Expiry is a wire concept; the cosmos has no TTL.
- **Rate limits per identity**, charged to the sender's own budget envelope: today `BUDGET_PROFILES`
  is per exchange, so stage 2 must bind identity → profile (a config entry or a `:grant` field) and
  count sends/verifications against it. Over budget is `:rate-exceeded`, self-funded: a spammer
  spends its own rounds.

## 4. Trust priors — computed, never stored

`wire.priors(identity, events)` is a PURE function over the spine: verified / re-checked / flagged
counts, plus **good-faith refutations that led to retractions** as positive (reward correction).
The result is attached to messages as a computed annotation at render/delivery time and is visible,
ignorable and recomputable. **It is never a stored reputation** — a stored judgment is a writable lie.
The mutation test: adding a `prior` column to the ledger or a cached prior to the message is RED, and
the recomputed value is unchanged when a fake stored prior is tampered with.

## 5. Verification — lazy for leads, synchronous for decisions

- A **lead** may be ingested unverified, but derived pieces chain provenance THROUGH the lead (strict
  lineage), so a later retraction is tractable: quarantine is re-tractable because the chain is strict.
- A **decision** — any card that would write — requires every citation `verified-on-read` BEFORE
  render. `wire.verify_citation` fetches the piece (`kb_hyle_get`), checks the span bounds and the
  extent digest, and records `{state, checked-at, organ}`. A card with any unverified or expired
  citation refuses to render, and the refusal is a typed event `:unverifiable-at-arrival` — never
  silence. This is the promote preflight (`07359fd`) generalized from one path to the card boundary.
- An unverifiable arrival is recorded as a fact against the sender's prior, not dropped.

## 6. Quorum — independent re-verification

`wire.quorum(messages)` groups by **verification-signature**: `sha256(source topos ‖ span ‖ extent
bytes)`. The organ is **not** in the key. The same bytes from the same source span are **ONE vote**
regardless of how many speakers repeat it, through how many organs, or after how many config epochs;
repetition manufactures zero votes by construction, and a re-read after a config change is the same
vote, not a new one. Organ diversity belongs to the **weight**, never to the identity: aggregation
weights by **(source-provenance, organ)**, never call count — the structural-groupthink law
(`plan-patterns.md`, `9ef5386`) is this doctrine's first consumer. Tests: the same citation from three
speakers through a second organ at a new config epoch is ONE vote (`test_same_span_is_one_vote`,
`test_organ_never_creates_a_vote`); three distinct sources yield three votes, weighted by organ
(`test_organ_weight_not_call_count`).

## 7. Delegation and escalation — authority up, responsibility down

- A hypha needing a write beyond its caveats sends a `delegation-request` to its **parent** (the
  `hypha.py` parent chain). A parent may answer ONLY within its own grants: a node cannot grant what it
  lacks (macaroon attenuation; verification of the ask includes the granting node's own chain).
  Otherwise the answer is `:insufficient-authority`.
- Unanswered requests escalate parent by parent until a **human**; each hop records the ladder
  (`who-could-not-answer`) and the chain is visible on the notification.
- Delegation of a SUB-QUESTION is allowed between minds ONLY as a lead: the receiving mind picks up
  work through its own plan compiler, never through an instruction. **Task-passing is authority, and
  authority is identity's domain, not the wire's** — the one-line boundary; the schema has no
  instruction field, so an imperative delegation cannot be expressed.
- The fleet broker, when it opens, consumes this chain unchanged across machines.

## 8. Attention ledger — the human is a supervised system too

Notifications are tiered by **reversibility**:

| Tier | What | Delivery |
|---|---|---|
| RED | irreversible/authority acts (unlink, grants, foreign imports), refutations against my work, full escalation chains | interrupt + card + the WHO-COULD-NOT-ANSWER ladder |
| AMBER | compositions/transclusions/leads worth a look | batched queue + pill |
| GREEN | FYI | digest only, never a ping |

A **hard rate cap** on human-directed notifications (daily allowance + an emergency override that must
be flagged and is audited) is mandatory: approval fatigue launders hallucination better than no
membrane. Over the cap, a RED is **demoted to the queue with a typed `rate-capped` notice** — visible,
not lost, not pinging. The test floods REDs and asserts the demotion and the notice; a single flagged
override passes and writes an audit row. UI reuses the shipped grammar: `#chat-new` pill, status dots,
card walk.

## 9. Domiciles — habitation follows lifespan

| Content | Domicile | Why |
|---|---|---|
| leads in flight, delegation requests, notifications | WIRE (`wire.db` + spine events), TTL | transient coordination; expiry is a wire concept |
| refutations | COSMOS: `:relation-assertion` with relation-type topos `refutation` (author-excluded, order-aware recipe), `from` = refuting claim, `to` = refuted claim, and `:against` maps to the **`to`** side — never read the gate's `against->` as the `from` side; `replies-to` as a syndesmos | permanent claim; a retraction must survive the wire |
| grants | COSMOS: `:grant` records (existing operator-minted machinery) | "what was hypha-7 allowed yesterday" must be a query |
| judgments about behaviour (priors) | NOWHERE — recomputed from the record | a stored judgment is a writable lie |

**Refutation shape, decided.** Reuse `:relation-assertion` (typed-syndesmoi §1): its recipe excludes the
author (`relation-assertion|<type topos>|<from>|<to>`), is order-aware, and dedups by address — exactly
the properties a refutation needs, and consistent with the multi-cosmoi digest decision (`5797bcc`).
Its relation type is a `:relation-type` piece named `refutation` (each assertion links to its type, so
the population is a backlink, not a scan); `against` is the `:to` side, and a `replies-to` chain is a
syndesmos between assertions. A dedicated `:refutation` kind is warranted
only if it must carry extra fields (e.g. a quoted refuting-extent) — then it takes the SAME
author-excluded recipe; the trade is stated so the choice is not accidental.

## 10. Short quarantine

Unverified leads expire TTL-bounded (`wire.db` `ttl-s`, swept by the ledger; expiry is a wire concept,
the cosmos has no TTL). A re-verification event **extends** the prior (the lead stays ingestible); an
expired lead cannot be ingested without re-verification — typed `:ttl-expired`, chain preserved.
Tests: `test_ttl_zero_refuses_ingest` (TTL 0 refuses ingest); `test_reverify_extends_ttl`
(verify-then-ingest succeeds); `test_chain_survives_ttl_refusal` (the chain — citations, verification
rows — survives the refusal).

## 11. Stages

1. **Schema + wire-in-the-refusal** (hartig state, single machine): parse/validate, closed fields,
   typed refusals, refusal-as-fact. This is the gate for every law below.
2. **Ledger query + pull model + per-identity rate limits.**
3. **Refutation + grant hyle** (KB side; coordinate the identity digest decision from `5797bcc`).
4. **Attention ledger + escalation chain in the UI** (cards/LED/pills reuse shipped grammar).
5. **Quorum-signature for pattern validators** (the groupthink consumer).
6. **Cross-machine via koine/grants** — BLOCKED behind the fleet gate (`f69df4fb`); door-positioned only.

## 12. Acceptance and test matrix

Every law names its mechanism and its test:

| Law | Mechanism | Named test |
|---|---|---|
| belief-free schema | `wire.schema.parse` closed fields; rationale non-evidence | `test_unknown_belief_field_refused`, `test_lead_requires_citation`, `test_rationale_yields_no_evidence` |
| refusals are facts | refusal event recorded against the sender's prior | `test_refusal_recorded_against_sender_prior` |
| pull-first / no broadcast | `wire.publish`, `wire.query`, `wire.send(to=…)` | `test_broadcast_refused`, `test_query_returns_unverified_leads` |
| self-funded spam | per-identity counters over `BUDGET_PROFILES` | `test_rate_exceeded_charges_sender` |
| computed priors | `wire.priors(identity, events)` pure | `test_prior_recomputed_not_stored` (stored-prior shortcut = RED) |
| lazy leads / synchronous decisions | lineage chain; card render gate | `test_lead_ingest_chains_provenance`, `test_card_refuses_unverified_citation` |
| quorum dedupe | `wire.quorum` signature = source + span + extent bytes, organ excluded | `test_same_span_is_one_vote`, `test_organ_never_creates_a_vote`, `test_organ_weight_not_call_count` |
| escalation | `wire.escalate` over `hypha` parent chain | `test_delegation_cannot_grant_what_it_lacks`, `test_unanswered_escalates_to_human` |
| attention cap | `attention.notify` daily allowance | `test_red_flood_demoted_with_typed_notice`, `test_emergency_override_audited` |
| short quarantine | `wire.db` TTL sweep; typed `:ttl-expired`; re-verification extends | `test_ttl_zero_refuses_ingest`, `test_reverify_extends_ttl`, `test_chain_survives_ttl_refusal` |
| domiciles | wire.db vs `kb_admit` | `test_expired_lead_not_ingestible`, `test_refutation_round_trips_as_card_walk`, `test_refutation_direction` (`:against` = `to`) |

Stage-1 acceptance (later, maintainer-run): spawn two hyphae; one finds a lead, the other consumes it
and its transcript shows the VERIFICATION STATE, not the sentence; a refutation round-trips as a card
walk.

## 13. Non-goals and open questions

- No belief/reputation store; no broadcast; no cross-machine wire in this gate; no second cosmos role
  (that is `multi-cosmoi-architecture.md`).
- Open: identity→budget binding (config vs grant field); whether `refutation` is a relation type or its
  own kind (recommended: relation type unless extra fields are required); where the daily allowance
  lives (config surface, one reader) and how "emergency" is proven; whether the ledger keeps refused
  messages or only the refusal event (recommended: the event, for the prior, not the payload); how
  organ diversity composes into the WEIGHT of a single vote (max, or the set of organs — stage 5, never
  into the count); and the refutation sign (`:against` = `to`), pinned by `test_refutation_direction`
  against the relation-assertion recipe's order semantics before stage 3.

Cross-links: `docs/ROADMAP.md` ("Still open" list), `plan-patterns.md` structural groupthink law,
`typed-syndesmoi-2026-11-19.md`, `caveat-attenuation-design.md`, `multi-cosmoi-architecture.md`.
