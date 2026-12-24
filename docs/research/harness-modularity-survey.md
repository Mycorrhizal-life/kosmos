# Harness modularity survey — plugins, facets, tools

**Date:** 2026-11-19. **Status:** research note; the design in
`pane-extension-api.md` cites it. Details were gathered from the cited projects'
own documentation/announcements; re-verify exact APIs at authoring time.

## 1. DeepSeek Harness (`deepseek-ai/deepseek-harness`) + Cordis

- **"Everything is a plugin."** The harness is composed at runtime from
  plugins; core behavior (tools, services, UI) is not a privileged central
  switchboard but a set of contributions.
- **Cordis service injection.** Plugins declare dependencies (`inject`) and
  provide services; injection scopes make the dependency graph machine-checkable,
  so "least privilege" is a property of the declaration, not reviewer memory.
- **Tools service.** Model-callable tools register into a tools service. The
  harness owns the call path; a plugin contributes a tool, it does not own the
  model loop.
- **Tool pipeline + result events.** Execution passes through a pipeline
  (validation, auth, budgets) and results are emitted as events; the UI observes
  the same pipeline for built-in and contributed tools (tutorial chapter 7,
  "Into the harness").
- **Lesson for Hartig:** the unit is a **plugin with facets**, and tool
  registration is a service contribution; the execution pipeline (not the
  plugin) owns budgets/auth/events.

## 2. OpenCode plugins

- **One plugin package, multiple facets.** A plugin can contribute server, TUI,
  and GUI facets; the host loads the package and routes facet concerns.
- **Distribution.** Published/versioned packages and local plugin directories
  configured by the user.
- **Lesson for Hartig:** a single manifest can declare pane/tool/service facets;
  the host, not the plugin, decides which facet it can load in a given trust
  tier.

## 3. The "everything becomes a plugin" paradigm write-up (Alibaba Cloud
developer community)

- The community write-up describes the same shift: applications become hosts;
  capabilities arrive as plugins; the host's value is the stable contract,
  lifecycle, and safety rails rather than a fixed feature list.
- **Lesson:** a plugin API is a product promise. Versioning, discovery,
  revocation and trust tiers are part of the contract from day one, not an
  afterthought.

## 4. Mapping to Hartig's symbiont strand

| surveyed mechanism | Hartig contract |
|---|---|
| plugin manifest | a `:hartig-plugin` piece admitted through the gated surface (author, version, revocable by ekdosis) |
| provides {services} + `inject` | manifest `:provides` (pane/tool/service facets) and `:injects` (hub events, surface scope, services) |
| tools service registration | harness tools service; tool facet declarations; pipeline owns budgets/auth/events |
| tool pipeline result events | hub `run-state`/tool-result events rendered uniformly by chat/run-console |
| facets (server/TUI/GUI) | pane facet, tool facet, service facet; trust tier per facet |
| plugin distribution/versioning | manifest version + ekdosis; withdrawal is revocation |
| everything is a plugin | the harness section and chat/run-console are themselves panes/tools built on the same API (dogfooding) |

## 5. What the survey does NOT license

- It does not make agent-authored code trusted. Hartig's default is
  **out-of-process panes** and **server-side tools only after analyst diff
  review** with declared surface scopes.
- It does not replace the cosmos as the record: manifests and capability pieces
  live in the docuverse, and the checkpointer (harness run state) is process
  state, not provenance.
- It does not make the OpenRig fleet the product runtime; the fleet authors
  plugins, the product loads them locally (correction 2).

## Sources to re-verify at authoring time

- `github.com/deepseek-ai/deepseek-harness` (plugin/Cordis docs, tools service,
  tool pipeline, tutorial chapter 7).
- `opencode.ai/docs/plugins` (server/TUI/GUI facets, custom tools).
- Alibaba Cloud developer community, the "everything becomes a plugin" write-up.


## 6. dsh in the fungus — each mapping labeled

Label discipline: **ARCHITECTURAL** = the metaphor carries a real requirement;
**ORNAMENTAL** = legibility only. dsh details are to be re-verified against the
live docs at authoring time (tutorial ch. 7 and architecture.md).

| dsh mechanism | mapping | label |
|---|---|---|
| Cordis service injection (`inject: ['tools']`) | declared dependencies are the nutrient membrane: a plugin metabolizes only what it declares; the manifest privilege language formalizes it | **ARCHITECTURAL** |
| Tool pipeline (register -> authorize -> budget -> execute -> result event) | the requirement is real; the name "digestive cascade" is legibility only — code classes say pipeline, never gut | **ARCHITECTURAL** mechanism; **ORNAMENTAL** name |
| Tools-service registry | the enzyme repertoire as enumerable state; capabilities readable through the surface, citable to manifest pieces | **ARCHITECTURAL** |
| Plugin package (manifest + code + injections) | the **spore**: portable, author-carrying, versioned piece; germinates on registration, lands in any cosmos of the species | **ARCHITECTURAL** |
| Scoped contexts in Cordis | compartmentalization: incompatible/untrusted contexts do not fuse effects into shared state; mirrors het-locus rejection (mycology A2); untrusted grown tools get the isolated-process facet tier | **ARCHITECTURAL** with teeth |
| Result events as chemical signals | S1 Score/quorum sensing consumes pipeline events as **proposal density** (still not evidence-mass) | **ARCHITECTURAL** |
| Enable/disable hot-reload | the mechanism is edition reload (spore germination/dormancy); "seasonal" is legibility | **ARCHITECTURAL** mechanism; **ORNAMENTAL** name |
| Revocation | apoptosis: programmed, monotone, un-forgettable; D4 machinery doing security duty | **ARCHITECTURAL** |
| Autoimmunity (hyphae author tools hyphae call) | grafting requires compatibility: analyst interrupt before first registration is the immune system; declared-privilege diff review is self/non-self recognition. **Law: no tool enters the repertoire without crossing the membrane, and the membrane is human review backed by machine-checkable declarations** | **ARCHITECTURAL / core law** |
| Germline/soma split | the germline is the membrane and metabolism (surface protocol, hub, pipeline, authority, budgets) — fixed; every capability is symbiont-acquired. This is the repo's constraint (b) as a biological fact | **CORE LAW** |

## 7. Symmetry of sensing

The design law is: *semantic search is a tool for the LLM as much as for the
human.* Two surveyed signals converge:

- **dsh tool pipeline + tutorial ch. 7:** tools are the harness's public
  interface; the host owns validation, budgets and result events, and the UI
  observes the same pipeline for built-in and contributed tools.
- **Operator's live relay of this week's director/seat activity (no case data
  here):** a transport/channel that fails must degrade loudly with a typed
  cause, not wedge the caller. That lesson applies equally to a human chat call
  and a model tool call.

Therefore chat phase A's reads (search/ask/folded links/spans/lineage/cite)
become **sense tools** in the same pipeline; human and model are two consumers,
not two implementations. The discursive loop (LangGraph thread with checkpointed
chat memory) calls them multi-turn under one budget; fleet control, when enabled,
sits behind a broker with typed verbs, operator principal, analyst interrupts and
audit rows.

## 8. Bias mitigations by mechanism

From Heuer's *Psychology of Intelligence Analysis* (CIA/CSI, official copy
fetched 2026-11-19; ingested local-only with URL provenance). Skills **surface**
biases at review; they do not remove them. Overclaiming debias is a
documentation defect.

| heuristic / bias | mechanism (tool / skill / pattern) | status |
|---|---|---|
| mind-sets, persistent expectations | mindset-audit pattern; echo = genotype-independence check | mapped (design) |
| availability | sense-tool evidence search + skill asking what was not requested | mapped (partial) |
| anchoring | anchoring-check S2 skill; ACH independent cell scores | mapped (design) |
| belief perseverance | ACH matrix + Key Assumptions Check | mapped (design) |
| engagement / overconfidence | confidence reporting + S1 calibration audit | mapped (design) |
| presumptive causality | counterfactual-flip skill + premortem/what-if | mapped (design) |
| hindsight | edition/time provenance + hindsight-check skill | mapped (partial) |
| representativeness | — | **GAP** (listed, not silently skipped) |
| bias blind spot | skills surface at analyst review (membrane), not automatic correction | honest limit |

The plugin dual makes this explicit: the **tool** records flags/events and runs
the machinery; the **skill** asks the bias-specific questions in S2 context.
