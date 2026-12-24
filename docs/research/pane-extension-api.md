# Pane extension API → plugin contract (symbiont design)

**Date:** 2026-11-19. **Status:** design gate; no implementation in this strand.
**Basis:** `harness-modularity-survey.md` (dsh/Cordis, OpenCode facets), the
pane architecture (`pane-architecture.md`), and the harness design
(`agent-harness.md`, corrected: OpenRig is fleet-only).

Hartig is the first app that grows organs on demand. The extension API is one
**plugin contract** with three facets — pane, tool, service — and the attach
path is the sandbox. This note names the public versioned contract, the manifest,
the authoring loop, the security boundary, and the demo organs.

## 1. The public contract (already shaped, now named)

The contract is `hartig.plugin/v1alpha1` and has three parts:

### 1.1 PaneHost protocol

```
call(tool, **arguments) -> surface response | typed refusal
subscribe(callback) -> unsubscribe
publish(event) -> None
select(topos | None) -> None
selection -> str | None
close() -> None
```

A custom pane is an **ordinary client of the hub**. Same-window panes may use the
in-process host; separate windows use the socket host. The pane never owns the
surface lease.

### 1.2 Hub event schema (versioned)

```
{type: "select",   store, topos, origin_pane?, seq}
{type: "store",    store}
{type: "attached" | "disconnected" | "pane_closed" | "closed"}
{type: "run-state", run, step, state, adapter?}      # harness/tool pipeline
{type: "tool-result", tool, run, result, citations?}
```

Events are additive; a facet declares which it consumes. Unknown events are
ignored, never guessed.

### 1.3 Surface-client discipline

Every read/write goes through the gated MCP surface (`kb_*`), every address comes
from a response, refusals are typed, no direct store access, no client address
derivation. A pane is a view; a tool is a pipeline participant; a service is a
declared dependency.

## 2. Plugin manifest (a piece)

A plugin is a manifest admitted through the surface; organs are docuverse
members, citable and versioned:

```clojure
{:kind :hartig-plugin
 :title "lineage-pane"
 :payload                                 ; THE BODY IS THE PAYLOAD (identity)
 {:name "lineage-pane"
  :version "0.1.0"                        ; semantic; ekdosis = new version
  :author {:name "<operator>/<agent>"}    ; mandatory, author-carrying
  :entrypoint "panes/lineage.py"          ; package-relative, out-of-process
  :provides {:pane  {:name "lineage" :run ["python" "-m" "lineage_pane"]}
             :tool  {:name "cross-check-extent"}
             :service {:name "quote-audit"}}
  :injects {:hub-events ["select" "store"]
            :surface-scope ["kb_hyle_get" "kb_ekdosis_lineage" "kb_spans"]
            :services []}
  :surface-calls [{:tool "kb_hyle_get" :params {:topos "declared"}}
                  {:tool "kb_spans"   :params {:topos "declared"}}]
  :keybindings ["L"]
  :tier {:glyphs ["ascii"] :color "any"}
  :trust {:pane "out-of-process" :tool "server-side-review"}}}
 :demiourgos {:name "<operator>/<agent>"}}  ; MUST equal payload.author
```

**Identity law (corrected).** The payload carries the version-bearing fields:
`name`, `version`, `author`, facets, scopes, tier, trust. **Lineage is NOT in
`:payload`**: `fork-ekdosis` writes `:edition-of` at the TOP level
(`assoc piece :edition-of parent`) and `cosmos/parent-of` reads it there; a
payload copy would be a second source of truth, and a literal `<parent topos>`
placeholder would enter the FIRST version's identity. On a first version the
top-level `:edition-of` is simply ABSENT; the machinery writes it on a fork.
A blank top-level payload hits `:empty-identity`; keeping version metadata
outside payload would fork with the DEFAULT recipe onto the parent.

**Author is digested twice.** The default recipe is `kind|author|payload`,
reading TOP-LEVEL `:demiourgos`, while the payload also carries `:author`. They
**must be the same value**, or admission derives `:demiourgos` from
`payload.author` before the digest/receipt. Otherwise the address commits to both
and the piece carries contradictory authorship — exactly what the
required-author ruling prevents. Row 1 pins this equality/derivation.

Row 1 pins a fork test: a new version has a distinct address, the parent
survives, and a fresh process verifies the store. If a top-level
`:hartig-plugin` recipe is ever preferred, it must be registered at the boot
boundary with the R2 fresh-process verification; that is an explicit core
change, not a manifest convenience.

- **Least privilege is declared**: `surface-scope` and per-call parameter scopes
  are parsed and checked by the hub; a call outside the scope is a typed refusal,
  not a warning.
- **Keybindings** are collision-checked at install and at load; a collision is
  an install-time refusal naming the owning pane.
- **Tier requirements** (ASCII/Unicode/color) are declared; the host may refuse
  a facet that cannot render in the active tier.
- **Versioning/revocation**: a new manifest edition is a `kb_fork` of the plugin
  piece; withdrawal is the monotone D4 retraction. An admitted-but-withdrawn tool
  refuses new calls; existing runs see a typed withdrawal.
- **The spore format is a superset of 15 of the 18 EpicIntel entries, and
  must add three fields for the other three.** Verified at
  `~/EpicIntel/epicintel/transforms/scripts/definitions.json` (548 lines,
  18 entries): 15 carry `input_type`; entries 13/14/17 ("Domains→HTTP status
  tag", "URLs→page title", "URLs→ffuf directory fuzz") are `global: true`
  with `select {type: domain|url}` and `max_concurrency: 4` and **no
  input_type**. The manifest sketch therefore adds `global`, `select`, and
  `max_concurrency` to the tool facet, or records the exclusion: without them
  those three global transforms cannot be ported (a consequence, not a detail).
  The common shape remains `{name, input_type, description, command, timeout,
  requires_network, parse_rules}`; `input_type` is the typed domain (S1 Choice
  routing), `command` the execution scope, `timeout` the budget,
  `requires_network` a **declared privilege** enforced by the pipeline, and
  `parse_rules` the result→hyle adapter.
- **EXISTING behavior:** the transform menu already reads
  `epicintel.transforms.registry.transforms_for` (`transforms.py:63-97`, import
  at `:78`); there is no `definitions.json` copy. The registry stays the source
  the facets project from.

## 3. The three facets and their trust tiers

### Pane facet (default: out-of-process)

- Runs as a separate process attached to the hub (`--pane <name> --attach`); it
  cannot touch the host interpreter, files, or store except through scoped
  surface calls.
- In-process loading is an explicit trust flag, justified per pane in the
  manifest review.
- Per-session budget (calls, wall-ms, bytes) enforced by the hub.

### Tool facet (higher tier: server-side)

- Executes in the harness tools service, server-side, because a model-callable
  tool must be callable inside a run.
- Requires: exact surface calls with **parameter scopes**, per-invocation budget,
  optional process-isolation flag, and a **mandatory analyst interrupt diff
  review before first registration**. Registration is not a manifest-only act.
- Execution goes through the tool pipeline: auth → budget → scope check → call →
  result event. Built-in and grown tools render the same pipeline events in the
  run-console/chat.
- Revocation: withdrawing the manifest edition refuses new calls immediately;
  the retraction machinery is the security revoker.

### Service facet

- Declares a dependency/provider relationship (`injects` / `provides`), mapped
  from Cordis-style scoped injection. A missing provider fails at load with a
  typed error; services cannot widen surface scope on their own.

## 4. Authoring loop

1. **Utterance** (chat): "a pane that shows the lineage of every quote in this
   dossier" / "a tool that cross-checks every quote's extent against its source".
2. **Hypha plan** drafts manifest + code as pieces (author: drafting seat), with
   declared privileges and tier.
3. **Analyst interrupt**: a code-review UI shows the diff and the declared
   privileges/parameter scopes; approval is a decision, not a merge.
4. **Admission**: manifest admitted through the surface; code stored as a
   source/blob piece; manifest linked to its code version.
5. **Discovery**: hub lists admitted plugins (capability query); user runs
   `--pane <name> --attach <hub>` (out-of-process default) or the run-console
   shows the new tool facet.
6. **Failure honesty**: a plan that cannot satisfy requested privileges fails
   typed and loudly; no silent downgrade.

## 5. Security boundary (autoimmunity law)

**No tool enters the repertoire without crossing the membrane**, and the
membrane is human review (analyst interrupt) backed by machine-checkable
declarations. The symbiont loop lets hyphae author tools that hyphae then call —
the organism editing its own genome — so grafting requires the compatibility
check exactly as anastomosis does. The germline (surface protocol, hub,
pipeline, authority, budgets) is fixed; every capability is symbiont-acquired.



- Agent-authored code default-executes **outside** the host (attach sandbox);
  in-process is a reviewed exception.
- **Per-request surface scope**: the hub issues scoped calls; a manifest cannot
  read ambient files/network/environment. No store path is passed.
- **Budgets per pane/tool session**: calls, wall-ms, bytes (S1/Jevons patterns);
  exhaustion is a typed refusal.
- **Monotone revocation**: manifest withdrawal refuses new loads/calls; no
  resurrection by a later fork.
- **Tool registration** is the highest-risk act: diff review + declared scopes +
  optional process isolation; an unregistered tool is never model-callable.
- **Egress**: local tier by default; a plugin cannot send case content off the
  machine; remote endpoints are explicit, per-plan opt-ins.
- **Self-description**: the hub can enumerate registered plugins/facets/tools
  through a read-only capability query; chat answers "what can you do?" with
  citations to the manifest/tool pieces. Capability fruiting is itself visible.

## 6. Relationships and scope revisions

- **Supersedes harness design proposed-row 5.** The harness section is just
  another pane/tool built on this API; it dogfoods the contract.
- **Chat phases B/C** gain "author pane/tool" as a first-class utterance type;
  phase B ("ask the hypha") remains gated on the harness skeleton (already
  delivered as row 1).
- **Demo organs** on the showcase: lineage pane, quote-audit pane, run-console
  pane; demo tools: cross-check-extent and fetch-arxiv-metadata (both
  local-tier), both grown by hyphae end-to-end.
- Existing pane architecture stays: SessionState is the app-owned selection;
  hub/remote are projections; UI panes remain views.

## 7. Decisions for the maintainer gate

1. **Versioning scheme**: manifest semver + ekdosis; capability query by name +
   version; pin/upgrade behavior.
2. **Trust-flag UX**: where in-process trust is requested/confirmed and how the
   diff review records approval.
3. **Privilege language**: exact surface tool names + parameter scopes
   (declarative JSON/EDN); whether read tools may be broad while writes require
   per-parameter scopes.
4. **Sandbox transport**: attach socket only, or also stdio/HTTP; process
   isolation flag semantics.
5. **Tool pipeline budgets**: calls/wall/bytes defaults and refusal shapes.
6. **Revocation**: manifest withdrawal semantics for running panes/tools.

## 8. Ordered implementation rows proposed

1. **Contract freeze (spore format)**: publish `hartig.plugin/v1alpha1`
   (PaneHost, event schema, manifest schema = EpicIntel superset **including
   `global`/`select`/`max_concurrency`** + injections + author + facet tier) +
   compatibility tests, the payload-identity fork test (distinct child address,
   parent survives, fresh-process verify), and a catalog conformance fixture
   covering the 15 typed and 3 global entries. This is the freeze deliverable.
2. **Hub discovery/least privilege**: manifest admission as a piece, capability
   query, scope enforcement, keybinding collision check, revocation refusal.
3. **Out-of-process pane loader**: `--pane <name> --attach`, sandbox process,
   per-session budgets; one demo pane end-to-end.
4. **Authoring hypha plan**: utterance → manifest/code pieces → analyst diff
   interrupt → admission; first pane authored by a hypha on the showcase.
5. **Tool facet**: tools service registration, pipeline events, diff review,
   parameter scopes, first demo tool (cross-check-extent).
6. **Run-console pane**: dogfoods tool/run events; harness section becomes a
   plugin.
7. **Revocation + self-description**: capability query/chat citations; monotone
   withdrawal tests.
8. **EPICINTEL CATALOG PORT**: register the first batch of tools through the
   facet contract (EpicIntel definitions as manifests), with the pipeline
   enforcing `requires_network`/`timeout` and `parse_rules` as admitted-hyle
   adapters; demonstrated end-to-end in the chat phase-B menu. The transform
   menu reads the registry, never a copy.
