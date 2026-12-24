---
name: kb-mcp
description: Use when calling a KnowledgeBase MCP surface — the kb_* tools over stdio or streamable HTTP — to search, read pieces and links, cite, transclude or write, or when parsing those responses and needing to know which shape a mode returns, how degradation is reported, and what a signature commits to.
---

# Driving the KnowledgeBase MCP surface

## Overview

The surface is **content-addressed**: every piece has an exact address (a SHA-256
topos) and resolves exactly or errors. The tools are therefore **not
interchangeable**. Search *finds addresses*; everything else *reads or writes*
them. An agent that crawls when it could read burns the budget the local agents
share.

The rest of this file is the strategy, the response shapes (where clients break),
the honest-degradation contract, transclusion, the write/identity contract, and
the MUST-NOTs. `references/tools.md` is the catalogue with each tool's arguments —
**checked against the live surface by `test/knowledgebase/skill_surface_test.clj`**
(a tool named here that the server does not serve, or a served tool missing here,
fails a test in this repo). `references/writing.md` is the signing contract in
full. The server's own reference is `docs/MCP.md` in the repo.

## Connecting

Both transports are **transport-identical in semantics**. Ask the server what it
serves with `tools/list` rather than trusting any prose, including this file.

* **stdio** — `clojure -M:mcp`; JSON-RPC 2.0, **one object per line** on stdin/stdout.
  stdout is protocol-only; diagnostics go to stderr.
* **streamable HTTP** — start it with the HTTP ADAPTER, not with `-M:mcp`: the
  stdio entry point never reads `KB_HTTP_PORT`, so `KB_HTTP_PORT=… clojure -M:mcp`
  starts **no listener** (the process just blocks on stdin). The invocation is
  `KB_COSMOS=<store> KB_HTTP_PORT=8080 clojure -M -m knowledgebase.transport.http`,
  which prints its listening URL on startup.
  `KB_HTTP_PORT` defaults to 8080 and `KB_HTTP_HOST` to `localhost`; a
  **non-loopback** host is refused at startup unless `KB_AUTH_TOKEN` is set, and
  when it is set every request needs `Authorization: Bearer <token>`.
  Then `POST` one JSON-RPC message to `/mcp`, and send
  `MCP-Protocol-Version: 2025-06-18` on every method except `initialize` (absent
  is tolerated; an unsupported value is a 400). No `Mcp-Session-Id`, no batch
  arrays, no `Last-Event-ID` — this server implements none of them.
* **Remote install of this skill** — this directory is the source of truth (a
  project-level skill the repo's own agents discover at `.omp/skills/kb-mcp/`).
  To point an agent on another host at it, copy the whole directory to that
  host's skills root (`~/.omp/skills/kb-mcp/`, or your runtime's equivalent,
  e.g. `~/.claude/skills/`, `~/.agents/skills/`) — or add this repo's
  `.omp/skills` to `skills.customDirectories`. Copy the directory, never a
  single file: the references carry the catalogue. A copy can go stale; the
  guard test in this repo is what keeps the original honest.

Every result carries **two channels**: a `pr-str` EDN text channel
(`result.content[0].text`) and a native `structuredContent` JSON. They are the
same data in different encodings, and the JSON one **wraps a top-level array as
`{"result": [...]}`**. Read one channel, consistently.

## Strategy — find, then read

1. **Search finds ADDRESSES, not answers.** `kb_search` returns hits carrying a
   `topos`. Treat that as a pointer and stop treating the snippet as the content.
2. **Exact reads are ~1000× cheaper than crawling.** `kb_hyle_get` by topos, and
   `kb_links_from` / `kb_links_backlinks` (an O(1) index lookup), are the cheap
   primitives. Walk from a hit outward through links; never scan the universe to
   find what one link already names.
3. **`kb_page` with `include_payloads=false` is the headers-only walk** —
   topos/kind/title, roughly 10× cheaper, and the right shape for taking
   inventory. Only ask for payloads when you will read them. **`n` is silently
   capped at 200**: ask for 8600 and you get 200 entries and no error, so the row
   count is the only signal. Crawl with `n: 200` and resume from the last topos
   with `after` — a full headers-only pass over a few-thousand-piece cosmos is
   tens of cheap calls, not a problem to engineer around.
4. **`kb_lookup` beats a search for a name you already know.** `by=syntagma` is a
   pure O(1) stable-address computation, `by=title` is an exact meta-title match,
   `by=text` is word-boundary containment. Search owns fuzziness; lookup binds
   known names exactly. Using search for this is how you get a plausible
   neighbour instead of the thing you named.
5. **`kb_cite` is the right output when you must CREDIT a DOCUMENT.** It returns an
   ordered provenance manifest for an arrangement — one row per participation,
   each with its resolved `origin`. Reach for `kb_cite` when the question is about
   an arrangement ("what does it consist of / where does each part come from");
   reach for `kb_syntagma_render` when it is "what does this document read as".
   **On anything that is not an arrangement it degrades to a single row naming
   the piece as its own `origin`** — and for a `:block` (the bulk of an ingested
   cosmos) that row carries no `:uri`, no `:role` and no holder, so the block's
   holding document is invisible here. **`kb_ask` is the route to a block's
   holder**; `kb_cite` answers "who says this" for documents.
6. **`kb_ask` does search plus attribution in one call** (`kb_search` + the
   citation for every hit). If your question is "which document says this?", ask
   it once — do not re-implement the crawl.
7. **`kb_stats` before paging.** It is the cheap inventory (counts by kind, link
   arcs, vector coverage, `:models`). `kb_similar` yields **suggestions only** —
   it never creates links.

## The standing search seats

Part of this cosmos is worked by **standing seats whose job is SEARCHING it**, not
building it. They are this skill's first real consumers, so their practice is the
example:

* a **research seat** answers *from the graph* with citations, and **never parses
  the store file**. If it has to read the file to answer, that is a **finding** —
  the surface owed an answer — not a workaround; and a question it cannot answer is
  reported with **the queries it tried**, never as a bare "no results".
* a **prober seat** runs a **re-runnable battery** against the surface and RANKS
  its findings. It does not fix them: a probe that edits what it probes stops being
  repeatable.

Both carry three obligations:

1. **Read-only.** No write tool — and **not `kb_resolve` with
   `"materialize": true`**, which merges a fetched window into the served cosmos
   and is a write wearing a read's name.
2. **Every address is read back from a response**, never derived. A seat that
   hashes its own topos has invented one.
3. **Evidence rides every claim**: the raw call and its raw response, not a
   summary of them. "I searched and got nothing" is not evidence; the transcript is.

A seat names its store with `KB_COSMOS`. The operating loop's own cosmos is a
**derived, gitignored store** under `target/kb-dogfood/` — rebuilt, never hand-edited
— and a seat on a real corpus should expect a **large vector sidecar** beside it
(measured **165 MB** on 2026-10-16, and it grows with the corpus), so budget the JVM
for the sidecar, not just the store.

## The shapes — check, don't assume

The payload shape is decided by the **mode**, never by circumstance. A client
must branch on the mode before it treats the payload as a container:

| Call | Shape |
|---|---|
| `kb_search` `mode=lexical` (the default) | **a bare hit vector** `[{:topos :score :snippet :kind} …]` — in `structuredContent` that array is wrapped as `{"result": [...]}` |
| `kb_search` `mode=semantic` | **always a map**: `{:degraded <bool> :hits [...]}` plus optional `:cause`, `:indexing`, `:query-truncated`, `:vectors-truncated`. Each hit is `{:topos :score :text}` |
| `kb_search` `mode=hybrid` | **always a map**, same flags — and each hit carries **five keys plus `:topos`/`:score`**: `:text` (always present — the readable text, from the indexed text with a fallback to the lexical window), `:snippet` (the lexical matched window; `nil` on a hit the lexical leg did not score), and **`:legs`**, naming the legs that actually scored it (`[:lexical]` \| `[:semantic]` \| `[:lexical :semantic]`), beside `:lexical-score`/`:semantic-score` (each `nil` when its leg did not score the hit) |
| `kb_ask` — every mode | **one uniform map**: `{:query :mode :limit :degraded :hits [...] :attribution {...}}`; `:hits` is always a flat list, and each hit carries that mode's fields **plus `:citations`** |
| `kb_similar` | **a map at every coverage, never a bare vector**: `{:neighbors [{:topos :score} …]}` plus `:indexing {:covered :total :skipped?}` only when coverage is partial. An unreachable backend answers in the same shape with `:degraded true`, `:cause` and `:neighbors []`; an address refusal (unknown topos, unserved model) is the typed `{:status :error :cause {…}}` |

So the rule is **branch per tool, not per habit**. Inside `kb_search` the **mode
alone** fixes the shape — `lexical` is the only mode that hands you a bare hit
vector, and `semantic`/`hybrid` never do — but a bare vector is **not** a
`kb_search`-only shape: `kb_page`, `kb_links_from`, `kb_links_backlinks`,
`kb_syntagma_render` and `kb_ekdosis_alternatives` each return one by their own
contract. **Never index into a payload before checking `vector?`/`map?`**:
the shape used to vary by coverage, and the client that guessed crashed on a
MapEntry.

**`kb_similar` is the read that looks like one of those and is not one of them**: it
answers `{:neighbors [{:topos :score} …]}` at every coverage — a map, never a
vector — and a dead backend answers in that same shape with `:degraded true`,
`:cause` and `:neighbors []`. Branch on the payload, never on the family the
tool's name suggests.

**Hybrid is an INTERSECTION of two COMPLETE legs, and `limit` caps only the fused
output.** The fused score exists for topoi **both** legs scored; when either leg
comes back empty there is nothing to intersect and the other list passes through
unchanged — which is exactly why `:legs` is on every hit, and why a hit may read
`[:semantic]` with a `nil` `:lexical-score`. A small hybrid hit count is therefore
the mode working, not a truncation: **asking for a larger `limit` cannot make
hybrid answer more** — both legs are read whole and `limit` is applied once, to the
fused list, so `hybrid(N)` is always a prefix of `hybrid(M>N)`. Apart from the
empty-leg pass-through, the fused set never exceeds the smaller leg's.

**A bad address is ONE typed refusal — you do not branch per tool for it.** Every
topos-taking read answers the same way: a **malformed** address (a bad string, or a
non-string) gets `{:bad-topos <the value you sent>}`, and a **well-formed but
absent** one gets `{:not-found <topos>}`, always as an `isError` result and never a
raw exception. `isError` is the flag; the cause names which of the two it was. The
ten reads are `kb_hyle_get`, `kb_syntagma_render`, `kb_cite`, `kb_links_from`,
`kb_links_backlinks`, `kb_spans`, `kb_methexis_resolve`, `kb_ekdosis_lineage`,
`kb_ekdosis_alternatives` and `kb_similar`; `kb_methexis_resolve` adds
`:not-methexis` for a piece that exists but is not a relation.

Two things to keep straight:

* **`kb_links_backlinks` is the deliberate exception.** It refuses a malformed ref
  (`:bad-topos`) but **answers** for an absent one, because "who points AT this
  address" is a real question even when nothing is admitted there — a dangling edge
  exists while its target does not. So an **empty vector** from it is an honest
  answer, not a missing piece; only the other nine say `:not-found`.
* **An absent address is never an empty result.** A missing document no longer
  renders as an empty one: `kb_syntagma_render` on an address that does not exist
  refuses with `:not-found` instead of returning `{"result": []}`, so "no such
  document" and "a document with no members" can no longer be confused. Read the
  flags, not the emptiness.

Optional keys are **honest flags, not noise**:

* `:indexing` — vector coverage is partial (`{:covered :total}`), so semantic
  ranking is over the vectors available now. The hits are real; the ranking is
  provisional. (After a fresh fill this flag rides even at `remaining 0` when the
  backend *skipped* payloads it could not embed.)
* `:query-truncated` — the query was **cut** to the model's token budget
  (`{:tokens :chars}`); the tail was never searched. Say so rather than presenting
  a partial search as a complete one.
* `:cause` — present with `:degraded`.

Warm coverage deliberately, per call budget: `kb_embed {limit}` until
`remaining` is 0. **Warming ends at the vectors** — the ANN graph reaches disk
only through `kb_persist` (or the next fill batch), never through a query. Pair
the last `kb_embed` with `kb_persist`.

**Reads warm too — a cold read is slow, and it writes.** Every semantic or hybrid
`kb_search` (and so `kb_ask`), and every `kb_similar`, fills up to **250 missing
vectors per call** on demand and **rewrites the derived sidecar** as a side
effect (`kb_similar` also embeds the piece you asked about when it fell outside
that budget). So `kb_similar` and semantic search are not read-only on disk, and
their first calls on a cold corpus pay a bounded fill plus, once, the ANN build
(documented at ~79 s for a 3.4k-vector cache) — against the ~320-340 ms of fusion
measured *after* the vectors exist. `:indexing {:covered :total}` is the flag
that says the ranking you are reading is over partial coverage. Warm with
`kb_embed` before anything latency-sensitive, and read a slow `kb_similar` as a
fill in progress, not as a hang.

## Honest degradation — never relabel the hits

`semantic` and `hybrid` **degrade to lexical loudly**: the map arrives with
`:degraded true` and a `:cause` (an unreachable backend, or "no embeddings
available"). `kb_ask` reports the same flags.

* **`degraded: true` means those hits are LEXICAL.** Presenting them as semantic —
  or as "the best match" — is a lie the response told you not to tell.
* Read `:cause` and act on it: it distinguishes "the model is unreachable" from
  "nothing in this corpus is embeddable", which are different repairs.
* A degraded `kb_ask` may carry a `:hint` naming an in-process model you can pass
  as `model` to run the semantic leg locally.
* The **stderr notice is for the operator, not for you.** One line, at the first
  degrade of the process, and one per-process line at the first truncated query
  — stdout stays protocol-only. Do not scrape stderr as a signal; the response
  is the signal. The per-call `kb: internal error:` line is likewise not the
  contract — `:degraded` and `:cause` are.

## Transclusion — one verb

**`kb_transclude {source}` is the ONE transclusion verb.** Its `source` is either

* a whole-piece topos — the maximal extent, the **default**; or
* an **extent address** `<topos>@<off>.<len>` — `off`/`len` are **UTF-8 bytes into
  the source's VISIBLE text** (the text a reader reads, not its serialized
  envelope; for an ingested `:block` that is the rendered text, not
  `block|kind|text=…`).

An extent is validated **at mint**: an out-of-range or missing end refuses with
`{:bad-span {…}}` and **nothing is written**. The result gives you the
participation: `{:source :off :len :methexis-topos :version}` (`:off`/`:len` only
for an extent). Resolve a participation back to its origin with
`kb_methexis_resolve`; ask which extents of a source are quoted with `kb_spans`
(the **inverse** relation — zero extents is an honest empty vector, not an error).

**`kb_spans` reports what is HELD, which is not the same as what QUOTES.** A row is
`{:source :off :len :holders :holder-docs}`. `:holders` names the arrangements that
hold an extent as a *member*, and it can be **empty while a holder exists**: an
extent that is *linked from* a referring block inside a document shows
`holders: []` even though `kb_links_backlinks` on the holder names it. So an empty
`:holders` means "no arrangement holds this extent", **not** "nobody quotes it" —
a suspected quote is chased through the backlinks, or you will read a gap that is
not there.

**`:holder-docs` is the FOLLOWABLE form of the same fact**, one entry per holder as
`{:topos :title :uri}` — the topos is the identity, the title and uri are how a
reader gets there, and one-hop attribution is the intended model, so you do not
resolve each holder yourself. `:uri` is `nil` when the holder has no source record
(a composed arrangement has none); the keys are meant to be **always present, null
rather than omitted**, i.e. the same `"uri": null` a `kb_ask` citation prints for
that holder. Read it defensively all the same: a missing key and a `null` are the
same absence, and a client that needs the holder's document walks
`kb_links_backlinks` rather than trusting the omission.

A citation row (`kb_cite`, and each `kb_ask` hit's `:citations`) carries
`{:position :ref :kind :origin :title :demiourgos}`, and

* `:uri` — the file a document was ingested from, when a source record exists;
* `:role` — `:member` (held at a `:participation` index in that document) \|
  `:document` \| `:provenance`;
* for a span row, `:span {:source :off :len}` and the quoted `:text`
  (`:text-truncated true` when cut at 512 chars);
* `:edition {:root :leaves :count :ambiguous :origin-edition}` when the resolved
  origin's **lineage is multi-node** — the row still names the exact edition it
  quoted and now also says where that lineage stands (`ambiguous` means two
  divergent leaves and no newest).

One hit can honestly be held by **two documents** — citations are a vector, never
a single winner.

## Writes and identity

**What an unsigned caller may do.** With no principals configured, the loopback
dev path is open: reads *and* writes need no signature and you are `:anonymous`.
Once principals are configured (`KB_PRINCIPALS_EDN`), **every mutating call must
carry a signed request** under `"_kb_request"`, and **once one grant is in force
the surface is deny-by-default**: every call must be held by an in-force grant
(`:read`/`:write`), and an ungranted one refuses **before any dispatch**. The
mutating set is every write tool **plus `kb_resolve` with `"materialize": true`**
(merging a resolved window is a write wearing a read's name); `kb_persist` and
`kb_embed` are deliberately ungated.

Refusals are typed and worth reading: `{:unauthenticated {:op …}}`,
`{:unverified-request {:op … :cause …}}` (`:bad-signature`, `:replay`,
`:stale-request`, `:transport-mismatch`, …), and `{:not-granted {… :required …}}`
— whose `:required` is the grant RECORD in the piece shape `kb_admit` takes, so
an operator can paste it straight in.

**If you hold no credential, you do not improvise one.** You may read (if
granted), and you report the refusal's `:required` to whoever can mint it.
**A grant is minted only by an OPERATOR** — admitting or forking a `:grant` from
an agent identity refuses with `{:not-an-operator …}`, by design.

**Signing a write** — the whole contract is `references/writing.md`; the parts
that break clients:

* the signed **`op` is the tool name** (`kb_admit`), not any internal op name;
* the signed **`args` is the JSON ROUND TRIP** of the arguments *without* the
  envelope — sign the map the server will read, not the one you built in memory
  (`{:kind :block}` cannot survive the wire and will refuse as `:bad-signature`);
* **`transport`** is committed into the signature and must match the server's
  channel: a request minted for `stdio` is refused by an `http` server;
* **replay** is defended by a nonce (unique per request) *and* a timestamp inside
  a ±120 s window — a replayed pair refuses `:replay`, a stale one `:stale-request`;
* the private key never leaves the client; the server holds public keys only.

**Never hash your own addresses.** Addresses are derived from the content and the
relation (`kind|provenance|payload` for a piece; the extent for a crossing
relation), and that recipe is the server's, not yours. **Read the topos back from
the response** — `kb_admit` returns `:topos`, `kb_transclude` returns
`:methexis-topos`, `kb_compose` returns the document's stable address. A
hand-computed digest is a fabricated address, and a fabricated address is a
pointer to nothing.

## MUST NOT

* **No fabricated topoi.** Never invent, guess, or truncate a digest; a topos
  resolves exactly or refuses with `:bad-topos`/`:not-found` (never a raw
  exception). Take every address from a response.
* **Never bypass the validated write surface.** Do not open the store file, edit
  a cosmos artifact, or merge cosmos values yourself. Every mutation goes through
  these tools, which refuse collisions and dangling refs instead of overwriting.
* **Derived data is not content.** Vectors, the ANN graph, the lexical index and
  the inclusion index are caches outside every digest; never address, link, cite
  or transclude them as if they were pieces, and never expect them to be
  round-tripped by a write.
* **Never mint or widen your own authority.** A grant is an operator act; an
  agent's `:write` is not the right to widen or withdraw the authority it was
  given. Report the refusal instead.
* **Never present degraded hits as semantic**, never present an `:indexing`
  ranking as final, and never present a `:query-truncated` search as complete.
