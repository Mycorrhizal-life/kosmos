# Authoring friction — developer notes from a heavy-use session

**Date:** 2026-11-17. **Author:** `example/omp-director`. **Basis:** one session of
real authoring work — a personal book cosmos (39,308 pieces built through the MCP
surface), an external intel/research cosmos, three grounded essays, a multi-writer
collision, and one lost dossier. Every item below names the incident that earned it.
The bones of the framework held — typed refusals, content-addressing and
verify-at-boot caught or made recoverable every hard failure. What follows is about
**defaults**: the framework is harder to use safely than it needs to be.

## 1. Make CAS the default for file-backed stores (highest value)

`KB_CAS=1` is opt-in, so the default posture of a file-backed store is
**silent last-writer-wins across processes**. In this session a second writer (a
client of an interrupted session, still running) flushed a stale snapshot over a
persisted dossier; the loss was discovered only because a reader got `:not-found`
for an address that had verified minutes earlier. The board's own experiment
measured the same failure class two days earlier.

**Ask:** for stores backed by a file, default the generation-CAS gate ON; a stale
writer then refuses with a typed `:conflict {expected, actual}` and reloads. Opt-out
stays for throwaway fixtures. Second ask: at boot, when the HTTP surface binds
without an auth token on a store that has seen writes, print one line saying so —
"any local process can write this store."

## 2. Separate sessions in the author trail

Attribution is per-agent by ruling, but two omp sessions both sign
`example/omp-director` — so a parallel pass's pieces are indistinguishable
from mine in the trail. We reconciled by hand.

**Ask:** stamp a session-unique component into the author identity (or a
`source-session` member beside the demiourgos) so the trail can always answer
"which running session wrote this."

## 3. Surface writer presence in `kb_stats`

I found the collision by noticing duplicate titles while paging. The store knew —
it just didn't say.

**Ask:** `kb_stats` exposes the store generation, the last writer, and a
distinct-writers count for the current epoch. One cheap field that turns a silent
collision into a visible one.

## 4. Machine-readable admit/link/compose replies

Every client hand-regexes the EDN text channel for the returned topos; in this
session two helper scripts broke on that, and one truncated print led me to pad a
topos by hand — the surface refused it (`:bad-ref`, correctly), but the failure was
one `sed` away from poisoning a composition.

**Ask:** `structuredContent` for the WRITE verbs carries the stable fields at top
level (`topos`, `kind`, `title`) — not just the EDN mirror. The skill-surface test
pins shapes anyway; this is a shape improvement, not a churn risk.

## 5. Default WAL persistence for file-backed stores

Whole-snapshot persist is the amplifier of items 1 and 3: slow at scale, and the
mechanism by which a stale writer erases interim work. The WAL already exists
(`KB_WAL=1`, journaled writes 0.5–8 ms vs 0.25–2.2 s whole-snapshot).

**Ask:** WAL on by default for file-backed stores (with the compaction policy
stated), so the snapshot mode becomes the opt-out for fixtures.

## 6. Per-model vector coverage in `kb_stats`

Within one hour, the same store answered "1,935/39,303 vectors" (default pin) and
"39,308/39,303" (bge-m3 pin). Both were true; the operator-visible number was
model-relative without saying so.

**Ask:** `kb_stats` lists coverage per served model (or at least names the pin the
coverage is measured under). The silent re-key on model switch is documented; the
visibility isn't there.

## 7. The boot tax and the render bound (re-raised with today's numbers)

- Boot: 52–65 s cold at 39k pieces, linear in store size; `KB_ENFILADE=metadata`
  exists (~5×, read parity exact, stated limits) but is a mode with edges, not a
  smooth default for read-mostly clients. The lazy/window boot design (slice D)
  is parked behind "only if necessary" — today's numbers make it more necessary.
- Render: a verb that returned 17.5 MB for a 4.5 KB essay (3,900×) exceeds client
  transports. The bounded-render contract finding is already routed; this note
  adds the user-side number.

## 8. Batch authoring verb

Ingest of the library paid ~9× wire amplification (22.7k calls, 772 MB wire for
~180 MB of text). A `kb_admit_many` (with a headers-only response mode) is the
single biggest client-side saving and removes the per-client batching hacks.

## What worked (so it doesn't get "fixed")

- **Typed refusals everywhere.** `:bad-ref` caught two fabricated addresses today;
  `:collision` turned a re-run into a no-op; `:missing-hyle`/`:not-found` made the
  lost-dossier discovery possible at all. Do not soften these into warnings.
- **Content-addressed identity.** Recovery from the collision is re-admission —
  identical pieces recreate identical addresses; the dossier recomposes at its
  stable address. This is why the failure was annoying instead of catastrophic.
- **Verify-at-boot.** It is the tax that makes the store trustworthy; keep it, and
  gate any lazy-boot design behind "corruption must still refuse loudly where it
  is touched."
- **The bounded CLI render** (`--max-bytes`) and the honest `:degraded`/`:cause`
  contract — the client-side guardrails that worked all session.
