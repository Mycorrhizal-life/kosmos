# Embeddings adapter: batched, local-only, with the seam a cloud adapter will ride

**Date:** 2026-10-26. **Author:** `example/install`. **Row:** `qitem-20261026212251-03dfbb9b9a73b9d2`
(APPROVED quick win: batched ollama embeddings adapter, local-only).

## 1. What was already there, and what was actually missing

Most of the quick win had **already landed** at `f6d76ef` (2026-10-25, row `qitem-20261025171030`), and
the honest report is that the row was ~90% done before it was raised:

| scope item | state before this change |
|---|---|
| `/api/embed` instead of legacy `/api/embeddings` | **done** — `embed-url` builds `/api/embed`; the docstring names the legacy endpoint as unused |
| `{"model", "input": [...]}` batch body | **done** — `embed-request-body`, `input` an array, one request per chunk |
| 64 texts per call, configurable | **done** — `*embed-chunk-size*` = 64, `partition-all` in `embed` |
| the fill loop batches | **done** — `mapcat` over chunks, order preserved |
| the `26.7 vs 21.12 emb/s` measurement | **already recorded** in the docstring from the finder's run |
| the re-keying consequence | **already recorded** — "unit-norm vs norm 25.9, cosine 0.930 on the finder's measurement" |
| **local-only** | **MISSING** — `KB_OLLAMA_URL` was honoured verbatim with no check that it stayed on the box |

So the change below is the missing half, not a rewrite. Recorded this way because "we implemented it" would
be false.

## 2. The ruling this implements

- **Embeddings stay local for the standing pipeline** (maintainer ruling, 2026-10-26): a build never sends
  text off the box.
- **Remote vectorization must remain possible later, as an opt-in per build.** So the policy cannot live in
  the SPI — it belongs to this adapter.

## 3. The guard, and why it sits where it does

`local-url?` (pure) and `assert-local!` (typed refusal) are called at the **outbound boundary only** —
`http-send` (the real transport) and `list-tags` (the discovery call):

```
(assert-local! base)   ; LOCAL-ONLY: no embedding request leaves the box
```

Consequences of that placement, each deliberate:

- **`embed-url` / `tags-url` stay pure** and still build any URL a test hands them. The builders are not
  the boundary; refusing there would forbid a remote adapter from reusing them.
- **The injected-fake seam (`:send`) never trips the guard**, because no request is made. Every existing
  test that exercises batching through a fake still reaches no network.
- **A non-loopback backend fails CLOSED**: `local-url?` returns false for a URL it cannot parse, so an
  unreadable address is not silently treated as local. Accepted spellings: `localhost`, `127.0.0.1`,
  `::1`, `[::1]`, case-insensitive.
- The refusal is typed: `{:reason :non-local-endpoint :url "…"}` and the message says LOCAL-ONLY and names
  the address, so a caller can act on it rather than guess.

**The SPI (`knowledgebase.embedding`) is untouched.** A future cloud adapter implements the same protocol
and opts in per build — it will use the same transport module shape, the same pinned-id derivation
(`<name>@<sha256(model|runtime|weights=manifest-digest)>`), the same `dim`, and the same digest discovery.
Local-only is therefore a property of *this* adapter, not of the framework.

## 4. Verification by EFFECT (not by reading the code)

200 **real** texts — consecutive ~1,150-char blocks lifted from the corpus's own converted book
`1555790324348-1.md`, marker comments stripped — embedded through the adapter against the live local
ollama with `bge-m3`:

```
n=200  dims=1024  count_match=true  dims_all_same=true  wall=9343ms  rate=21.4 emb/s
```

**Batching is proven by request count, not by the rate:** ollama logged **4** `POST /api/embed` requests
for those 200 texts (`22:24:08`, `22:24:10`, `22:24:14`, `22:24:14`) — exactly `ceil(200/64)`. Ollama logs
one task per *text* even inside a batch, so a rate alone could not have shown this.

**The 21.4 emb/s is NOT the engine ceiling and should not be quoted as one.** The box was heavily loaded
during the measurement (a docling conversion at ~400 % CPU plus other seats' JVMs), against the finder's
26.7 emb/s on an idle box. The comparable numbers are the finder's pair (26.7 batched vs 21.12
one-per-text, same model, same texts); this run's value confirms the path works under load, not the
ceiling.

`0 truncation` in the sense that matters: the reply count matched the sent count exactly
(`count_match=true`), so no text could be silently misaligned with its vector. (Texts are also capped at
`*max-input-chars*` before sending; these 1,150-char blocks were under it.)

## 5. The consequence to state plainly

**The switch re-keys the vector cache.** `/api/embed` and the legacy endpoint return *different vectors
for the same text* (unit-norm vs norm 25.9, cosine 0.930 — the finder's measurement, already in the
docstring). A store filled through one endpoint cannot be compared with vectors from the other, so the
endpoint is recorded in the model capability (`:endpoint`) and a fill produced by a different endpoint is
a different fill. The corpus seat accordingly runs **one final full fill** through this path after this
lands (~40 min) rather than treating the existing vectors as equivalent.

## 6. Tests

Failing first (`clojure -M:test -n knowledgebase.transport.noema-client-test`):

- **RED:** `Syntax error compiling … No such var: nc/assert-local!` — the test existed before the guard did.
- **GREEN:** `Ran 17 tests containing 58 assertions. 0 failures, 0 errors.`

`embeddings-are-local-only` asserts four loopback spellings are accepted and three non-loopback ones are
refused with `:reason :non-local-endpoint`, the address echoed in `ex-data`, and `LOCAL-ONLY` in the
message — the negative cases matter as much as the positive, or a guard that refuses everything would pass.

## 7. Provenance: this commit carried TWO slices, and its message names one

`98fc3a2` contains my local-only work **and** retrieval's classifier widening in the same file. The true
split, so a reader of either message is not misled:

| content | landed in | whose row |
|---|---|---|
| `local-url?` / `assert-local!`, their two call sites, the `embeddings-are-local-only` test, this memo | **`98fc3a2`** | install (`qitem-20261026212251`) |
| `over-long-markers`, "Classified by the MESSAGE, at any status", the widened `context-length-error?` | **`98fc3a2`** (swept in) | retrieval (`qitem-20261026211529`) |
| retrieval's progress note | `5f380f8` | retrieval |

**It was not a decision to take both — it was a sweep**, and the mechanism is the one this repo already
documents: I staged by PATH (`git add … noema_client.clj`) into a tree where another seat had **uncommitted
hunks in the same file**, so the add took theirs with mine. Nothing is lost and nothing needs rewriting
(never amend); the correction is this written record.

**The cue I ran was too weak, and that is the transferable part.** I checked `git diff --cached --stat`
(file names and line counts) and grepped the staged diff for managed blocks. Neither can show that four
hunks inside a file belong to another author — `--stat` says "noema_client.clj, +60/−7" whether the lines
are mine or theirs. The check that would have caught it is the CONTENT:

```sh
git diff --cached                      # read the hunks, not the summary
git show --stat <sha>                  # after committing, compare with the message you wrote
```

Because the sweep happens between a read and an add, the pre-commit content read is the only cheap place
to see it.
