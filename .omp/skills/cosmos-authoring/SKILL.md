---
name: cosmos-authoring
description: Use when admitting, linking, composing, transcluding or editing pieces in any KnowledgeBase cosmos over MCP or the cosmos CLI — research notes, essays, dossiers, intel passes — before the first write of the session, or whenever quotes, citations or attribution are involved
---

# Cosmos authoring

## Overview

Authoring discipline for KnowledgeBase cosmoi: every piece attributable, every claim
provenanced, every quote a participation, every address read back from a response.
Every violation below was observed in a real run — the skill exists because agents
commit them without it.

## The rules

1. **The surface is the only door.** `kb_admit`/`kb_link`/`kb_compose`/`kb_transclude`/
   `kb_fork` over MCP, or the CLI's own arc. Never open or edit a store file. Never
   merge cosmos values by hand.
2. **Addresses come from responses.** Take every topos from an admit/link/lookup/page
   reply. NEVER complete a truncated address by inventing hex — the surface refuses
   fabricated addresses (`:bad-ref`), and one padded ref poisons the whole composition.
3. **Attribution is per agent.** Author = `<operator>/<agent-name>` on EVERY piece.
   Two sessions never share one author label; if a second writer appears in your store
   under YOUR label, stop writing and reconcile before composing.
4. **Provenance rides every claim.** Source URL + date in the piece (the provenance
   field or the first line). No orphan prose: admit the note, then `kb_compose` an
   arrangement over it plus the pieces it builds on, then link document→topoi (the
   `kb-record` pattern).
5. **Quotes are participations.** Never copy a quoted extent: `kb_transclude` the
   extent (`<topos>@off.len`, UTF-8 bytes into the visible text). Whole-piece holds
   use `kb_compose` refs. Transclusion is the core feature, not decoration.
6. **One writer per store.** Multi-writer stores run `KB_CAS=1`; bulk phases own the
   store; monitors read lexical. A foreign writer in your cosmos stops your
   composition until reconciled.
7. **Refusals are answers.** `:collision` = already present (a behavioral fix, not an
   error); `:conflict` = reload and retry; `:bad-span`/`:bad-ref` = your address is
   wrong — re-read it, never pad it.
8. **Verify by reading back.** `kb_cite` the composition; the manifest rows are the
   proof. A step that wrote nothing is a FAILURE, never an ok.
9. **Bounded reads.** `limit`/`max-bytes` at the call site; huge payloads stay inside
   driver scripts (see the `rpc-discipline` skill).

## The fundamental acts — each has its own discipline

- **Pieces (hyle)**: admit with author + provenance; identity is content-derived, so
  a changed payload or provenance mints a NEW address (a re-run is not an overwrite —
  `:collision` means already present).
- **Syndesmoi (links)**: bidirectional, between pieces that BOTH already exist — create
  the ends before the edge, never a dangling link. Structural correction is `kb_unlink`;
  there is no silent rewrite. Cross-cosmos ends refuse `:insufficient-trust` until the
  peer holds the `:link` tier — a different cause from every other refusal, on purpose.
- **Methexeis (transclusions)**: the extent is validated at mint — `<topos>@off.len`
  in UTF-8 bytes into the VISIBLE text; out of range refuses `:bad-span` with nothing
  written. Identity-transparent: the same content, never a copy. Resolve back with
  `kb_methexis_resolve`; ask what is quoted with `kb_spans`. A methexis is NOT a
  syndesmos — it never appears in the links index; the render is where it resolves.
- **Syntagmata (compositions)**: addressed stably by title+maker; a reused store with a
  changed refs vector needs `edition_of` (a changed composition is a new EDITION, not a
  mutation). `kb_cite` the manifest; the rows are the provenance.
- **Ekdoseis (editions and forks)**: `edition_of` for a revision, `kb_fork` for a
  divergent alternative, `kb_adopt_latest` to re-pin a reader. Lineage answers say
  where a lineage stands; `ambiguous` means two leaves and no newest — resolve it
  before citing an edition.
- **Grants**: minted by an operator only (`kb_admit` of kind grant); an agent NEVER
  widens or withdraws authority — a refusal (`:not-an-operator`) is the design.

## Common mistakes

| Mistake | Consequence |
|---|---|
| Completing a truncated topos by hand | `:bad-ref`, or a poisoned composition |
| Copying quoted text instead of transcluding | The core feature silently lost; unattributable copies |
| Sharing an author label across sessions | An unreadable, colliding trail |
| Composing without `kb_cite` | Gates unmet; claims unverifiable |
| Ignoring a typed refusal | Silent loss or a merge the store never authorized |

## Red flags — STOP

- You are about to write a topos you did not read from a response.
- You are about to paste quoted text as a payload.
- You are about to close a composition step without citing it.
- Another process wrote to your store mid-pass.
