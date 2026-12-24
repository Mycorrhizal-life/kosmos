# Multi-cosmoi architecture — working, genome, foreign

**Status: DESIGN NOTE (multi-cosmoi design gate), maintainer-requested 2026-12-02. Doc-first; no code
until reviewed.** Companion to `identity-model.md` (P1/P2 authority), `caveat-attenuation-design.md`
(capabilities/attenuation), `federation-sketch.md` (koine refs, budgets, merge-free methexis) and
`koine-permission-model.md` (the honest enforcement boundary). This note is downstream of the fleet
gate ("no other machines for now, door open", recorded on `f69df4fb`): it describes what the door
opens onto, so activation does not have to reconstruct it.

## 0. Verdict

A cosmos has three **roles** — working, genome, foreign — and they are **policies over one mechanism**,
not three kinds of store. Four decisions follow, each grounded below:

1. **Roles are declared, not inferred.** One config surface lists cosmos entries with a role; the
   working role is hot-swapped through the existing `switch_store` plumbing with the active cosmos
   named in the status line. No implicit fallback.
2. **The plan compiler reads patterns from the genome, not from the working cosmos or code.** Today it
   reads a plan syntagma from `--store` (the working cosmos) or a demo plan in code; pattern cards are
   code modules plus research hyle nothing consults. That drift is stated and fixed by this design.
3. **Transfer = propose, never merge.** `kb_share` is the vehicle; imports land as an inert
   **quarantine card** (source key-id, original topos, transfer identity, change-set hash) and only an
   operator approval materializes them.
4. **Genome kinds use a provenance-preserving identity recipe — author OUT of the digest.** The
   `:default` recipe digests `demiourgos`, so a re-authored transfer mints a new address every time;
   the entity kinds already prove the alternative. This is the digest-vs-authorship decision the row
   asks for, and it is the difference between idempotent transfer and making the 86-blank-pieces
   permanence class structural.

## 1. What the tree has today (grounded, as of `86876a4`)

| Concern | Today | Where |
|---|---|---|
| Served universe | one cosmos per process; a second `Surface` exists but there is no role concept | `cosmos.clj`; MCP boot |
| Working hot-swap | `switch_store` closes the old lease and adopts a fresh surface; one-shot control call; **no UI affordance and no status naming** | `remote.py:557`; `cli.py --switch-store`; `pane.py` |
| Plan loading | `load_plan(surface, plan_topos)` reads a plan syntagma through the surface opened from `--store`; `--fixture` uses `demo_plan()` in code | `harness/plan.py`; `harness/cli.py` (`--store`/`--plan`/`--fixture`) |
| Pattern cards | five card designs in `plan-patterns.md`; only indicators and ACH have code; the SAT corpus is research hyle in `target/hartig-sat/cosmos.edn`. **No genome role; no plan compiler consult; no "recipe" artifact exists in either repo** (grep) | `harness/patterns/{ach,indicators}.py`; `docs/research/plan-patterns.md` |
| Foreign addressing | global refs `kosmos:<key-id>:<topos>` (optionally pinned) | `ref.clj:5-33` |
| Foreign read | policy denies payload, allows metadata by default; five resource budgets (depth 16 / fetches 256 / 8 MB / 2 s / 8 handlers) | `koine.clj:121-135,228-236` |
| Foreign ingress | `kb_resolve {materialize: true}` projects a resolved window as ordinary local hyle; every fetched piece is re-derived by `d/topos-of` and refused `:topos-mismatch`/`:unverifiable`; this is a **direct merge** today, with no quarantine | `mcp.clj` `kb_resolve`; `koine.clj:89-96,279-293` |
| Export | `kb_share` exports the subgraph reachable from a root as portable EDN, walking authored references (`:sequence`, `:edition-of`) so the artifact is self-contained | `mcp.clj:283`; `demiourgia.clj` `reachable` |
| Merge primitive | `merge-cosmoi` is a deterministic union; the same topos carrying a different piece is a **conflict, never an overwrite**; spans, `:authority` and `:koine` side maps union | `cosmos.clj:299-340` |
| Grants | `:grant {grantee,target,verbs}`; `target` is a free string defaulting to `"local"`; the evaluator matches `target` exactly and the only target ever requested is `"local"` | `grant.clj:54-56,214-231` |
| Imported authority | a grant arriving through an import is refused (`:imported-grant`) | `grant.clj:173` |
| Identity recipes | `:default` = `kind\|demiourgos.name\|payload` (`:key` joins when present); entity kinds = `Entity\|kind\|normalized-value` (author **excluded**); `:syntagma` origin = maker+title; `:methexis` = the extent only | `dispatch.clj:25-33,56-65,67+`; `types/entity.clj:36-70` |

**Window note.** The row cites `f69df4fb` (fleet gate), `0ad0361e` (per-tab context law) and
`07a04e72` (atomicity law) as topoi. None resolves from this seat's stores (`kb-dogfood`,
`agent-board`), so this note cites them as inherited references and does not claim to have read them.

## 2. The three roles as policies

**WORKING — the universe the human is talking to.** One deliberate action switches it; the active
cosmos is named in the status line; the per-tab context law (`0ad0361e`) carries the switch so the
rhizome spans worlds only through explicit eyes. The mechanism exists (`switch_store`, `pane.py`
lease swap); the missing pieces are a UI affordance, a status segment naming the active store and its
role, and a recorded event on switch. A switch is a control act with an audit row, never a silent
replacement.

**GENOME — local, privileged, slow-changing.** Pattern cards (the hypha doctrine/channel species), the
harness recipes, and hartig-work knowledge. **READ:** the plan compiler resolves pattern cards from
the genome, through a `--genome`-equivalent (or a config entry with role `genome`), and says which
source it used. Today it does not: `load_plan` reads the working `--store`, and the pattern modules are
code. **WRITE:** only through the membrane; composition proposals are the native genre. A genome is
not a second working cosmos — it is a declared, read-mostly role, and its writes are deliberate
operator acts.

**FOREIGN — any accessible cosmos.** Addressed by existing koine refs; access governed by `:grant`
records. The record can carry a non-local `target` today (it is a free string), but **enforcement
cannot use it**: the evaluator compares against one string and the only call site asks for
`"local"`. Stage 4 must add a target grammar (`kosmos:<key-id>` or a registry name) and an evaluator
that asks for it; until then a cross-machine grant is a stored intention, not a right.

## 3. Law 1 — transfer = propose, never merge

1. **Export.** `kb_share {root}` emits the self-contained EDN subgraph. An edition root carries its
   document (the `:edition-of` walk), so the artifact is honest without the source store.
2. **Quarantine.** The receiver admits a **transfer card** piece, inert until approved:

   ```
   {:kind :genome-transfer
    :payload {:source-key-id <cosmos id> :original-topos <topos>
              :transfer-identity <principal> :change-set-hash <sha256>
              :manifest [<topos> …] :state :quarantined}}
   ```

   The change-set hash makes the transfer atomic as a SET: a partial import is detectable, and a card
   is approved or rejected whole. Quarantine covers the review period; provenance covers the audit
   forever.
3. **Approve.** An operator act marks the card approved and materializes the pieces. Materialization is
   the existing low-level primitive (`kb_resolve {materialize: true}` or an equivalent admit loop); the
   propose flow is the membrane around it. Approval is recorded on the authority spine with the actor,
   the card topos and the change-set hash.
4. **Never merge implicitly.** Reading a foreign ref stays reference-only (merge-free methexis,
   `federation-sketch.md`). A merge happens only through an approved card. `merge-cosmoi`'s
   conflict-on-same-topos behaviour is the backstop, not the policy.

## 4. The digest-vs-authorship tension — the decision

The row's nuance is real and measurable: the `:default` recipe digests `demiourgos.name` (and `:key`
when present), and the `:syntagma` origin digests maker+title. Re-author a transferred piece under the
importer and its address changes. The entity kinds already decided the other way: `Entity|kind|value`
excludes the author on purpose, and a second admission by a different author **collides** at the
existing address while the first admission's `:demiourgos` is the provenance of record
(`types/entity.clj:36-70`).

**(a) Provenance-preserving recipe for genome kinds — RECOMMENDED.** Register the genome card kinds
(pattern card, recipe, doctrine/species card) with their own `topos-of`, digesting
`kind + canonical payload` only. The author rides `:demiourgos` as provenance, and the transfer card
carries the transferring identity. Consequences:

- the same content is the same topos in every cosmos — Nelson's line is the spec, and cross-cosmos
  transclusion is identity rather than a copied link;
- re-importing the same card is idempotent; a corrected card that changes payload is a new address,
  and the old one remains as an edition-like ancestor, not as a duplicate;
- two operators importing identical content share one address; that is deduplication, not lost
  attribution — the first `:demiourgos` plus the transfer card preserve both trails.

**(b) Re-mint under the importer — available only as an explicit act.** A user may deliberately fork a
genome card under their own authorship; that mints a new address and carries the original as an
`:imported-from` link. It is never implicit, because making it the default repeats the 86-blank-pieces
class structurally: those 86 pieces carry `:book "" :title ""` from a quoting bug, and a fixed
re-ingest produces new payloads and therefore new topoi, leaving the old blanks permanent under the
never-delete rule (`docs/research/records-pending-corrections.md:1344`;
`needs-ocr-classification-user-cosmos-2026-10-25.tsv`). Idempotent identity is how transfer avoids
minting a permanent artifact per attempt.

**The `:key` wrinkle.** The `:default` recipe joins `demiourgos :key` when present, so a signed
author would change the address too. The genome recipe excludes `demiourgos` entirely (name and key);
signing is evidence about the transfer card, not an identity input.

## 5. Law 2 — foreign DNA runs the host's membrane

An imported pattern executes under the **receiving** cosmos's grants, caveats and budgets. A capability
chain never widens across universes: the receiver verifies the capability against a root grant it
already holds locally (evidence travels, authority stays — `caveat-attenuation-design.md` §4), and a
grant arriving in an import is still refused (`:imported-grant`). Quarantine is the review period;
provenance is the permanent audit. A genome is data with consequences: approving a card authorizes its
**content**, never the origin cosmos's rights, budgets or reach.

## 6. Stages

0. **Inventory** (this note, §1): pattern storage reality, plan-loader drift, grant target scope.
1. **Working hot-swap UI**: affordance, active-cosmos status naming, switch event.
2. **Genome as a declared role**: a cosmos registry with one role per entry; the plan compiler's
   genome read path; status says which source produced a plan.
3. **Transfer as a propose flow, single machine**: `kb_share` → quarantine card → approve → materialize
   between `user-cosmos` and the genome. This needs no fleet and proves the machinery early.
4. **Cross-koine transfer**: the same flow over TLS with pinned federation (`f69df4fb` substrate),
   plus the cross-machine grant target grammar.
5. **Genome lineage**: an imported card's descendants as a provenance tree — heredity for the
   org-chart introspection.

## 7. Non-goals

- No fleet activation, no remote store format, no new transport in this gate.
- No PKI (keys and signatures belong to `identity-model.md` / hartig's identity doc).
- No Datalog caveat engine (`caveat-attenuation-design.md` §3 adopts the shape, not the engine).
- No code until this note is reviewed.

## 8. Open questions (decision-shaped)

1. **Genome read path**: in-process second cosmos value (fast, one process) or an MCP call to a served
   genome (isolation, one authority gate)? The hot-swap lease points at in-process; a genome read is
   read-mostly, so either is viable.
2. **Grant target grammar**: `kosmos:<key-id>` (identity) vs a registry name (discovery alias). The
   ref grammar already distinguishes these; the grant should name the same thing the ref does, never a
   domain.
3. **Card kind**: one `:genome-transfer` for every genre, or one per genre (pattern/recipe/knowledge)?
   The change-set manifest argues for one shape with a `:genre` field.
4. **Working-switch semantics**: a switch is a control act; does it also snapshot the per-tab context
   (0ad0361e) as part of the event, or does each tab carry its own cosmos? The per-tab law says the
   latter; the status line should show the active one.
5. **Quarantine review surface**: the board (a linked note per card) or the app's config pane? The
   board already has the link/transclude vocabulary for review notes.

## 9. Acceptance mapping

| Row clause | Answered in |
|---|---|
| three roles, policies not kinds | §2 |
| working hot-swap + status naming + per-tab law | §2, §6 stage 1 |
| genome read (compiler source) / write (membrane) | §1 table, §2, §6 stage 2 |
| foreign koine refs + grant cross-machine scope | §1 table, §2 |
| transfer = propose, never merge; quarantine card | §3 |
| digest-vs-authorship tension, decided | §4 |
| foreign DNA runs the host's membrane | §5 |
| staged plan | §6 |

Cross-links: `docs/ROADMAP.md` ("Still open" list, multi-cosmoi entry), `identity-model.md` §11,
`caveat-attenuation-design.md`, `federation-sketch.md`, `koine-permission-model.md`.
