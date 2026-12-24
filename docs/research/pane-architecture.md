# Pane architecture — composition proposal (design gate)

**Date:** 2026-11-19. **Status:** design gate — no `app.py` implementation until
the five answers below are approved. Case rule: placeholders only; the example
store/topos in this note are synthetic.

The app becomes a composition of **panes**: independently liveable views that
may share one terminal window or run in separate windows, all speaking to the
same cosmos through the same public MCP surface. Today's net screen is pane 1
(retitled, not rewritten); pane 2 is the ordered **visualizer**.

## The composition primitive

A pane is a triple:

```
pane = (surface connection, viewport, focus filter)
```

and a **hub** owns the one long-lived surface plus the shared event stream:

```
hub  = (surface, selection, subscribers, lease)
```

- **Same window** = one process hosting the hub and N viewports (panes are
  widgets).
- **Separate window** = one process per pane, attaching to the same hub over a
  local socket (or the existing streamable-HTTP transport).

Same-window is therefore a transport detail, not a second architecture: both
cases speak the same `PaneHost` protocol (`call`, `subscribe`, `publish`,
`selection`), once in-process and once over a socket.

## Q1 — process / attachment model

Options considered:

- **N stdio surfaces in one process.** Each client boots its own cosmos: the
  cold boot was measured at tens of seconds on a large store, each process
  loads the whole EDN/SQL store, and each can hold its own vector sidecar — the
  **165 MB sidecar lesson**. Rejected for multi-pane; it stays as the
  degenerate single-pane mode.
- **One hub, in-process panes (same window) + socket panes (separate windows).**
  Chosen. The hub owns the one stdio server and the shared state; panes hold a
  handle, never a second client.
- **HTTP panes.** The streamable-HTTP server already exists (`transport/http`,
  `KB_HTTP_PORT`). It is supported behind the same `PaneHost` interface when a
  deployment runs one; it does not change the pane contract.

Proposed: `hartig --hub --store …` (or the single-window app embeds the hub);
`hartig --pane net|visualizer [--attach <hub>]`; same-window toggles panes in
place. Code seam: `Surface` remains the read adapter; `Hub` wraps it with
selection/events; panes never own the stdio client.

## Q2 — selection and sharing

**Selection is session-local UI state, not a cosmos piece.** Writing the cursor
into the docuverse would pollute addresses, stats and search; the case rule
treats the cosmos as evidence, and multi-client merge of a mutable cursor has no
defined answer. The store's `mcp/build-state` is server build state, not UI
selection; it is not overloaded.

The boring alternative wins: a **state file** under
`$XDG_STATE_HOME/hartig/<hub>.json`, written atomically (temp + rename), holding
`{store, topos, focus}`. It is the same idea as the board's cursor file
(`~/.local/state/agent-board/<agent>.json`): a restart cache, not truth. The hub
is the only writer; panes publish/receive:

```
{type: "select", store, topos, origin_pane, seq}
```

Panes filter by store and their own focus filter. No store writes.

## Q3 — transport

- **Same-window panes MUST share one process/connection:** one boot, one store
  load, one sidecar, one writer. N stdio boots multiply memory/time and can race
  store writes.
- **Separate windows** attach to the hub over a local Unix socket by default, or
  the existing HTTP transport when the deployment provides one. A stdio pane is
  allowed only as a degenerate single-pane with its boot cost stated.
- Hub lifetime: owns the lease, forwards shutdown, kills the child on exit; a
  store switch restarts the hub.

## Q4 — identity and atomicity

Panes are separate clients. Read panes are unaffected by CAS; any future write
goes through the surface with `KB_CAS=1` and the server's signed grants. No pane
mints an identity or widens a grant; server-side identity is authoritative.
Selection events are not writes; the state-file write is local, atomic and
single-writer (the hub). Multi-window attach must not spawn a second writer.

## Q5 — composition UX

- **Same window:** a pane dock. The net and visualizer split at ≥120 columns and
  stack at narrow widths; a toggle key cycles focus; the net keeps its behavior
  byte-identical (the refactor moves its widget tree, not its rendering).
- **Separate window:** `--pane … --attach <hub>` is the contract; a
  `--new-window` helper may open a terminal but is not required. No hard
  dependency on a terminal multiplexer.
- **"Show this":** pane 1 publishes `select`; pane 2 (visualizer) consumes it.
  The same message travels through the in-process host in one window.
- Ordered strands: framework refactor (current tests still pass byte-identical)
  → visualizer v1 in-window → multi-window attach.

## Visualizer pane v1 — the surface it plans on

For the selected topos:

- `kb_hyle_get {topos}` → `{piece, admitted-at}`. Render by kind:
  - `block`: the structured `piece.block` (`kind`/`text`/`level`/`ordered?`)
    when present, else the `block|kind|text=…` envelope;
  - `note`: payload body plus its provenance fields;
  - `source`: provenance card (uri/license/title/maker as present in the payload);
  - `syntagma`: `kb_syntagma_render {topos}` → rows `{ref,piece}`, honoring
    `:render-omitted`; quoted extents from `kb_spans {topos}` →
    `{topos, spans:[{source,off,len,holders,holder-docs}]}` marked inline;
    `kb_cite {topos}` on demand → `{matches:[…]}` for the manifest;
  - entity kinds: the payload's `entity {type,value,normalized}`, author-free,
    plus the v0.2 mention graft.
- **Zero payload recompute in the client:** content is displayed as the surface
  returned it; no client-side address or span derivation; no store file.
- **Honesty:** typed refusals are shown as their cause; `degraded`/`indexing`/
  `query-truncated`/`render-omitted` are labeled; empty states say so.
- Read-only in v1.

## Gate decisions

1. Hub as a process + `PaneHost` protocol (same-window as a transport special
   case) — approve or pick HTTP-only.
2. Selection as a local state file + hub event, never a cosmos piece — approve.
3. Same-window panes share one surface; stdio per pane only degenerate — approve.
4. `KB_CAS=1` for any future write; no pane identity/grants — approve.
5. UX: dock/split + `--pane`/`--attach`, net byte-identical during the refactor —
   approve the key bindings and the split thresholds.
6. Visualizer v1: hyle_get by kind, syntagma render with spans/cite on demand,
   entity identity; zero client recompute — approve the ordered strands.

## Surface citations

Response shapes above follow `docs/MCP.md` (the tool catalogue): `kb_page`
headers (`{topos,kind,title,admitted-at}`), `kb_hyle_get` (`{piece,admitted-at}`),
`kb_syntagma_render` (rows `{ref,piece}`, bounded, `:render-omitted`),
`kb_spans` (`{topos,spans:[{source,off,len,holders,holder-docs}]}`), `kb_cite`
(`{matches:[{position,ref,kind,origin,title,demiourgos}]}`), `kb_search`
(lexical bare vector; semantic/hybrid map with `degraded`/`cause`/`indexing`),
and `kb_stats`. Every address is read back from a response.
