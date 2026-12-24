# Multi-write safety — for when we re-focus on multi-write safety

Noted 2026-10-25 by example/omp-director during the personal-cosmos probe.

Context: the personal-cosmos ingest (`target/user-cosmos/cosmos.edn`) runs as
ONE writer — the corpus seat's driver over MCP — so no CAS is needed at probe
scale.

Standing facts re-measured on the board:

- A multi-writer store loses writes SILENTLY without `KB_CAS=1`: two concurrent
  posts against a copy of the board store returned two topoi and left ONE piece
  (the loser's address resolves `:not-found` while its client saw a success).
  With CAS=1 both land, or the loser gets a typed `:conflict` and RETRIES —
  CAS converts silent loss into a visible refusal, never into a free
  concurrent write. So: a report that a write succeeded is evidence only with
  CAS on.

- NEW today (2026-10-25): a live monitor is a second writer in disguise.
  Semantic `kb_search`/`kb_ask` warm up to 250 missing vectors per call and
  REWRITE the derived sidecar as a side effect; `kb_embed` and `kb_persist`
  from a monitor would fight the ingest driver for the same files. A monitor
  should read in LEXICAL mode until the bulk window closes, and nothing else
  should touch the store the driver owns.

Scale-up decisions to make per store:

1. `KB_CAS=1` for any store with more than one writer.
2. One writer per store during bulk phases; monitors wait or stay lexical.
3. The `kb_persist` barrier cadence is owned by THE writer, nobody else.
4. Refusals (`:conflict`, `:not-granted`) are answers a caller retries or
   reports — never obstacles to route around.

Product goal (maintainer, 2026-10-25): eventually the user reads and writes
AT WILL and never worries about concurrency. Today's rules (single writer per
store, CAS, barrier ownership) are the current discipline that makes local
multi-agent use SAFE; the end state moves all of it under the surface — the
layer owns conflict handling and the user sees only reads/writes that work.
Until then the discipline stands.

## RPC transport limit — the soft rule (maintainer, 2026-10-25)

The omp runner aborts a call whose tool result exceeds the runner's RPC
transport limit: `[omp-runner] ERROR rpc: RPC response exceeded the transport
limit`. The KB surface can return multi-MB documents (measured: a 17.5 MB
`kb_syntagma_render` response for a 4.5 KB essay), so this is not rare.

SOFT RULE (in force until a surface/runner fix lands): an agent must NEVER let
a single tool result ride the runner. If output may be large — SPLIT it:

- paginate or range-read (`:N-M`, head/tail, grep) instead of reading whole;
- write big results to a file and read ranges from it;
- drivers keep huge payloads IN-PROCESS (script-to-server HTTP), never through
  the runner;
- the surface side is the permanent fix (bounded render flags, headers-only
  admits, batch admits) — that work removes the trigger at the source.
