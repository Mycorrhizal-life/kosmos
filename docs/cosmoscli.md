# The `cosmos` CLI — the owner's surface

`cosmos` drives a cosmos on disk from the shell: reads through the shared surface, one boot
per invocation through the shipped path, machine-readable I/O on request. It exists so the
owner of a cosmos does not need an MCP host or a REPL incantation to verify a store, ask it a
question, or persist it.

Design and rulings: [`research/cli-design.md`](research/cli-design.md) (APPROVED, with §11's
answers DECIDED); the implementation plan and its phase record:
[`research/cosmoscli-plan.md`](research/cosmoscli-plan.md). Every agent tool behind the CLI is
catalogued in [`MCP.md`](MCP.md) — `cosmos` adds no tool of its own.

**This document is a reference, not the contract.** `cosmos --help` prints the verb list and
the exit-code table from the implementation itself and exits 0; where this file and `--help`
disagree, `--help` is right. The operational companion (strategy, MUST-NOTs) is the
`.omp/skills/cosmos/` skill.

## Term collision — command vs value

- `` `cosmos` `` (code form) is always the **command**: `bin/cosmos`, the `:cosmoscli` alias,
  `knowledgebase.transport.cosmoscli`.
- *cosmos* or `knowledgebase.cosmos` is always the **core value**: the immutable universe on
  persistent maps. `docs/GLOSSARY.md` defines it under **Cosmos**; this file means the command.
- The binary is **never abbreviated to `kb`**: `kb_` is the wire prefix of the MCP tool names
  and, more strictly, **the string a client signs as `op`**, so renaming one is a
  signature-contract change rather than a cosmetic one.

## Launching it

```bash
./bin/cosmos stats --cosmos target/kb-dogfood/cosmos.edn   # wrapper: PATH fix-up, cd, exec
clojure -M:cosmoscli stats --cosmos …                      # the same, via the alias
```

`bin/cosmos` fixes `PATH` (the Clojure CLI is not on the default `PATH` on this machine),
changes to the repo root, and executes the `:cosmoscli` alias — `{"-m"
"knowledgebase.transport.cosmoscli"}`, the literal twin of `:mcp`. **Because it `cd`s, a
relative `--cosmos` resolves against the REPO ROOT, not your shell's cwd** — pass an absolute
path if that matters.

**The `PATH` fix-up does not assume `$HOME` is the operator's home** (`scripts/clojure-path.sh`,
sourced by both this launcher and `scripts/clojure-mcp-start.sh`). It resolves, in order:
`KB_CLOJURE_BIN` — the DIRECTORY holding `clojure`, the explicit override; an existing `PATH`
entry, because the caller's own install is never shadowed; `$HOME/tools/clojure/bin`; then the
INVOKING ACCOUNT's home from the passwd database — never `$HOME`, which is exactly the variable
a rig seat redirects. When nothing resolves it refuses loudly with exit 127, naming what it
looked at and the remedy, so a launcher environment failure stays distinguishable from the
CLI's documented `0/1/2/3/4`. **A service account, a container user, or a seat under
`~/.openrig/state/omp/<session>` therefore needs no invocation prefix.**

Verified 2026-10-18 from a seat `HOME` (`~/.openrig/state/omp/workstreams-cli-extraction@…`)
with `clojure` absent from `PATH`:

```bash
bin/cosmos verify --cosmos target/kb-dogfood/cosmos.edn
# OK — 12463 piece(s) verified at their own addresses      (exit 0)
```

The same command through the previous launcher (which prepended `$HOME/tools/clojure/bin`
unconditionally) gave `exec: clojure: not found`, exit 127 — the same process-user-home trap
`transport/ort.clj` documents for the model cache.

**Every tool call goes through `knowledgebase.mcp/handle-line`** — the same entry point the
MCP server and the HTTP adapter use — and is signed with the profile's key whenever a profile
is configured. There is no operator short-circuit: an owner's call is gated exactly like an
agent's, so a refusal the gate hands back is the CLI's own answer.

### The convention this surface keeps (UAT note I14)

The owner's surface is a **thin client over the existing entry point, not a second backend
contract** (settled 2026-10-16, Round 11). Every **tool call** goes through
`knowledgebase.mcp/handle-line`, the same entry point every driver and agent uses, and mutates
content only through the validated write surface — the CLI's one content write, `resolve
--materialize`, is a tool call through `mcp/handle-line` and is gated like any other — so what an
agent can do the owner can do, and vice versa: one gate, one framing path.

`persist` is the only mutating verb that is GATE-EXEMPT, and the exemption is in ROUTE only: it calls
`knowledgebase.store.session/barrier!` directly — **the same function the MCP adapter's
`kb_persist` calls** (`mcp.clj`'s `call-persist-tool`) — because a flush of state that was
already authorized when it was written must not be gated (`authority.clj`'s
`gate-exempt-tools`, F18). No content mutation bypasses the validated surface.

The QA note's own I14 text lives in the **local, untracked** `usertest/SUGGESTIONS.md`
(`.gitignore:17`); this section is its tracked home, so a reader without that file is not handed
a gap. The convention itself is `AGENTS.md`'s Process conventions item 1.

## The verbs

|Verb|Arguments|What it does|
|---|---|---|
|`verify`|—|boot and re-derive every piece's address through the single `dispatch/topos-of` oracle; the boot-boundary integrity check, standalone|
|`stats`|—|the cosmos report: counts by kind, link arcs, version, vector coverage, served models (`kb_stats`)|
|`generation`|—|the store's commit generation, read from `<cosmos>.gen` — **does not boot a cosmos**|
|`config show`|—|what the server would serve: public principals (kind + key-id, **never key material**), koine registry keys and trust tiers, the transport, and the profile you are acting as — **does not boot a cosmos**|
|`get`|`<topos>`|one piece by exact address (`kb_hyle_get`), answered as the **wrapper** `{:piece … :admitted-at …}` — the admission instant sits beside the piece, never inside it, so a get→modify→admit round trip cannot re-key anything; `:unknown` for a piece predating the record|
|`page`|`--n N`, `--after T`, `--order topos\|admitted`|walk the universe (the server caps `n` at 200, and a non-numeric, zero, negative or fractional `--n` refuses `{:bad-n <value>}` at exit 1 — `30424a0`) (`kb_page`). **Every row is a map** — `topos`, `kind`, `title`, `admitted-at` — at both coverages. `--order admitted` is **NEWEST-first by admission** and reports the core's order **unchanged** (it is not inverted here); untimed pieces come **last**, in topos order, and read `admitted-at unknown`. Two facts ride **stderr**, so stdout stays parseable: `--after` is an **ADDRESS cursor**, so no returned row shifts or repeats, but a piece admitted during a crawl lands behind the cursor and is missed (walk `--order topos` and sort by `admitted-at` for everything including arrivals); and the tail of a run is the legacy block. A serving mode with no admission record refuses `--order admitted` with `{:admitted-unavailable {:order … :hint …}}` at exit 1|
|`cite`|`<topos>`|the citation manifest for an arrangement (`kb_cite`)|
|`render`|`<topos>`, `--depth N`, `--max-bytes N`, `--include-editions`|render an arrangement (`kb_syntagma_render`); the render is bounded, so a member that did not expand carries `:render-omitted`|
|`resolve`|`<ref>`, `--materialize`|resolve a global ref (`kosmos:<key-id>:<topos>`) through the configured koine registry (`kb_resolve`): the resolved pieces at their **bare topoi**, `:provenance`, `:refusals` (each with its typed `:reason`) and the budget `:stats`. **Report-only is a READ** — ungated, never touches the served cosmos. **`--materialize` is a WRITE**: it admits the window, so it goes through the gate and a refusal is exit 3. `budgets` stays an MCP-only refinement — there is no CLI flag for it|
|`init`|`[dir]`, `--force`, `--no-register`|initialize a cosmos in `dir` (default: the current directory): mint a **per-cosmos Ed25519 key** to `.kosmos/identity.edn` (mode 600) with its public spec in `.kosmos/identity.pub`, create the EDN store, and register `key-id → store` in the user-global registry. Idempotent; `--force` is the only re-initialization and reports what it overwrote; `--no-register` mints key and store and leaves the registry **untouched** (`:registered false`) — the ephemeral spelling, which needs no registry at all. `KOSMOS_REGISTRY=off` suppresses registration the same way (`:registration :registry-disabled`): a process told to ignore the registry writes none, so `init` succeeds instead of refusing|
|`registry`|`list` \| `show <key-id>` \| `remove <key-id>` \| `trust <key-id> link\|untrusted` \| `policy <key-id> default\|allow-all` \| `prune [--dry-run]`|the user-global registry. **No subcommand lists** — it states how many entries it found and at which path; an empty registry says `no cosmoi registered`. `remove` deletes the ENTRY and never the store. `prune` drops entries whose store path is **gone** — existence, not verifiability, decides, so an existing-but-broken store is kept; `--dry-run` lists without writing. Trust and policy are SEPARATE axes, neither implied by the other|
|`search`|`<query>`, `--mode M`, `--limit N`, `--policy P`, `--model ID`|the raw search, no citation crawl (`kb_search`); `--policy` is the opt-in lexical scoring policy (`and` default, `or`, `bm25`). A zero, negative, fractional or non-numeric `--limit` refuses `{:bad-limit <value>}` at exit 1, before the mode dispatch (`060abec`, `30424a0` for the shared validator)|
|`ask`|`<question>`, `--mode M`, `--limit N`, `--model ID`|ranked hits **with attribution**, in one call (`kb_ask`); reports which leg answered. `--limit` is validated like `search`'s (above 50 is capped; a zero, negative, fractional or non-numeric value refuses `{:bad-limit <value>}` at exit 1, `30424a0`)|
|`persist`|—|the durability barrier: the cosmos **and** its derived sidecar as one act|
|`ingest`|`<format> <file>`, `--author <operator>/<agent>`, `--kind K`, `--dry-run`|deterministic ingest for `pdf`, `epub`, `html`, `md`, `txt`; same bytes + filename/options + tool versions produce the same topoi; `--author` required; `--dry-run` reports the per-page added/removed/changed diff and writes nothing. See [`INGEST-NORMALIZATION.md`](INGEST-NORMALIZATION.md)|
|`ingest-dir`|`<dir>`, `--author <operator>/<agent>`, `--filter GLOB`, `--kind K`, `--dry-run`|batch form; `--author` required; per-file rows, unsupported extensions are skipped-with-reason (exit 0), refusals exit 1|
|`serve`|`--http`, `--port N`, `--host H`, `--token T`|run the server, replacing this process — **does not boot a cosmos itself**|

Global flags: `--cosmos PATH` (else `$KB_COSMOS`; with neither, exit 2), `--edn`, `--json`,
`--no-verify`, `--profile VALUE`, `--as PRINCIPAL`, `--allow-loose-key-file`, `--help`.

**Reading and operating, not authoring.** This build ships **no AUTHORING verbs** (`admit`,
`link`, `fork`, and one `transclude` over an extent or the whole piece arrive with their own
arc, against the same shared enforcement core). Two verbs mutate, and neither is an authored
edit:

- **`resolve --materialize` is a content write** — it ADMITS the resolved window, so the remote
  pieces become ordinary local hyle. `authority/mutating-call?` classifies it as a WRITE and the
  gate decides it like any other mutating call: **exit 3 on refusal**, never exit 0 with a
  partial window. Report-only `resolve` is a read and stays ungated.
- **`persist`** is the durability barrier, and it is an exception in ROUTE only: it calls
  `knowledgebase.store.session/barrier!` directly — the same function `kb_persist` calls — and
  is gate-exempt by design (`authority.clj`'s `gate-exempt-tools`, F18), because a flush of
  state that was already authorized must not be gated.

### `cosmos ask` — which leg answered

`ask` answers **semantic when the served models advertise a bundled in-process backend, and
lexical otherwise**, and it **always reports the leg that ran** (`:leg` under `--edn`/`--json`,
`leg` in the human report). `--mode` overrides the choice and is reported as the leg. The
choice is made from what the *server* advertises, never from an environment probe: the bundled
backend needs no endpoint, so probing Ollama alone would misreport a server serving it
in-process. A zero-hit **lexical** ask adds a per-term diagnostic and the suggestion to pass
`--mode semantic` — and is still exit 0.

## `cosmos init` and the user-global registry

One registry per HOST, one key per COSMOS (the director's 2026-10-18 decision).
The registry file is resolved in this order — `off` disables it entirely:

```
$KOSMOS_REGISTRY                     # explicit path; `off` disables the fallback
$XDG_CONFIG_HOME/kosmos/cosmoi.edn
~/.config/kosmos/cosmoi.edn
```

```clojure
{"<64-hex key-id>" {:path "/abs/dir/cosmos.edn" :policy :default :trust :untrusted
                    :name "dir-b" :initialized "2026-10-18T12:00:00Z"}}
```

`init` writes `<dir>/.kosmos/identity.edn` — a PKCS#8 PEM private key at **mode 600**,
the format the profile's `:key-file` already reads — and `<dir>/.kosmos/identity.pub`,
its `ed25519:<base64url>` public spec, which is the grammar `KB_PRINCIPALS_EDN` takes.
The registry key is the **CosmosId**: SHA-256 over the algorithm-tagged key encoding
(`knowledgebase.cosmos-id`), 64 hex — the same id space a topos uses.

Because a PKCS#8 Ed25519 private key does not carry its public key, `.kosmos/identity.pub`
is what makes an initialized directory self-describing: it derives the key id on a re-run
and gives an operator the spec to admit the identity to a server.

Registry reads are **strict**: an absent file is the fresh-host state (`{}`); a present
but malformed file THROWS `:registry-invalid`, naming the file; and a registered store
that is GONE refuses `:no-store-at-path` — it is never served as an empty cosmos under a
peer's key.

`cosmos resolve` uses this registry as the **fallback** koine source, and the precedence
is the one `store.koine` documents for every surface: the FIRST source that applies wins,
so an explicit `KB_KOINE_EDN` IS the koine config (the registry is not read at all, and
its entries are not merged in) and, with none given, the registry supplies every key.
Disclosure is the operator's
call — an entry starts at `:default`, which confirms existence through metadata but
discloses no payload; `cosmos registry policy <key-id> allow-all` opens it. `:trust`
(`link` / `untrusted`) is the independent axis for cross-cosmos link AUTHORING and is
never implied by policy.

**A registry that only grows rots.** `registry list` marks a gone path `(MISSING)`;
`registry prune --dry-run` shows exactly what would be dropped and writes nothing;
`registry prune` drops those entries (atomic, mode 600) and never a store. The test is
**existence**, not verifiability — an existing store that fails to verify is a different
finding and is kept. A throwaway cosmos should be created with `init --no-register`, or
under `KOSMOS_REGISTRY=off`.

That root cause was measured, not hypothesised (2026-10-18): other teams' test suites
initialized a throwaway cosmos per run, and each registered one, so a host registry
accumulated six `/tmp` entries whose directories lasted about as long as the run.
`KOSMOS_REGISTRY=off` therefore now suppresses registration in `init` as well as the
fallback menu: a process told to ignore the registry must not write to it. `init` under
`off` mints the key, creates the store, registers nothing, and reports
`registry NOT TOUCHED (KOSMOS_REGISTRY=off)` — `:registered false`,
`:registration :registry-disabled` under `--edn`/`--json`.

An **explicit** koine registry (`KB_KOINE_EDN`, or the CLI's injected registry) is
consulted **instead of** this fallback, never after it: a stale host entry cannot refuse
a boot that was handed a complete registry, and it still refuses `:no-store-at-path`
(exit 4) when it is the registry actually read.

## Exit codes

|Code|Meaning|
|---|---|
|0|ok — **including a degraded or zero-hit answer** (the flags ride the document)|
|1|the operation failed|
|2|usage: a bad or unknown flag, no verb, no cosmos given, a profile or key-file problem, `--as` with no profile, an unknown verb, a key file of no accepted algorithm, a DISABLED registry for a `registry` verb (`KOSMOS_REGISTRY=off`, or no path to fall back to) — `init` does NOT refuse it: it registers nothing and succeeds|
|3|**refused by the gate** — `:unauthenticated`, `:unverified-request`, `:not-granted`, `:not-an-operator`, `:demiourgos-mismatch`|
|4|a store or integrity refusal: an unverifiable or malformed store, a corrupted stored address, a derived-data refusal, a registered peer store that is GONE (`:no-store-at-path`, naming the key and the path), a MALFORMED registry (`:registry-invalid`, naming the file). A **caller-supplied** bad topos is not this class — it refuses as an operation failure, exit 1|

**Degraded is not failed, and refused is not failed.** A refusal has its own code so a script
can tell "you may not" from "it did not work"; a refusal is never retried.

### A `--cosmos` path that is not there

A path that **does not exist is not an error**, with one verb as the deliberate exception. The
store reads an absent file as the **empty** cosmos — the same state a new store is created from —
so refusing it everywhere would forbid the ordinary `stats`-then-`admit` sequence on a fresh
path. The exit code therefore stays **0**, and the fact is said on **stderr** instead:

```
$ cosmos stats --cosmos /tmp/typo.edn
NOTE: no store at /tmp/typo.edn — serving the empty cosmos (the state a new store is created from)
```

A typo'd path and a fresh path are the same input, so the note is what makes the typo visible;
it is silent whenever the store exists. **`verify` is the exception** and refuses with
`{:cause :no-store-at-path}` at **exit 4** — it answers "is the store at this path sound?", and
"there is no store there" is not a yes.

A **malformed** store (unreadable EDN) or one whose stored key is not its own content address
refuses as **exit 4** — that is the class the table above means by a store refusal.

## Identity: the profile and the key file

```clojure
{:principal "ada" :on-behalf-of "-" :transport :stdio
 :key-file "/home/ada/.config/cosmos/ada.ed25519"}
```

- `--profile VALUE`, else `$KB_CLI_PROFILE` — read through the repo's ONE config reader:
  **inline EDN** when the value starts with `{`, otherwise a **path to an EDN file**.
  `:on-behalf-of` defaults to `"-"`; `:transport` defaults to `:stdio` and is **committed into
  every signature**, so it must match the channel the server serves.
- `:kind` is **not** part of the identity the gate checks — the server's `KB_PRINCIPALS_EDN`
  is — and it never enters the signature. The loaded profile defaults it to `:operator`, but
  nothing on the reference path reads that default: `cosmos config show` prints the kind the
  **server** declares for the principal you are acting as (`unknown` when the server does not
  know it). Editing your profile does not make you an operator.
- `--as PRINCIPAL` overrides the profile's `:principal`, and needs a profile (without one it is
  exit 2).
- The key file is the **CLI's own** — the server holds public keys only. PKCS#8 (raw DER or
  PEM-wrapped), Ed25519 or Ed448.
- A group- or world-**readable** key file is refused, naming the mode it saw
  (`key-file-readable-by-others {:path … :mode "0644"}`); so is a group/world-**writable**
  containing **directory**, naming the directory's mode
  (`key-directory-writable-by-others`). `--allow-loose-key-file` is the explicit escape, and on
  a filesystem with no POSIX permissions the check is skipped rather than guessed.
- **`--no-verify`** prints
  `WARNING: --no-verify skipped verification of N pieces (the store was NOT checked)` on
  **stderr** while the document still goes to stdout. A store-integrity check the operator can
  silently skip is not an integrity check.

## Machine-readable I/O — the `--edn` / `--json` schema

`--edn` (or `--json`) puts **exactly one document on stdout and nothing else**; every
diagnostic — the `--no-verify` warning, the `cosmos serve: replacing this process…` line, a
refusal's text — goes to **stderr**. Without either flag the output is the human report.
`--help` prints the usage text on stdout and exits 0.

|Verb|Document (one of these)|
|---|---|
|`verify`|`{:status :ok :verified true :hyle N}`, or `{:status :ok :verified false :skipped K :hyle N}` under `--no-verify`|
|`stats`|the `kb_stats` payload, unchanged (`:topos`, `:syntagmata`, `:by-kind`, `:link-arcs`, `:version`, `:vectors-covered`/`-total`/`-embeddable`/`-skipped`/`-truncated`/`-assessed`, `:models`, …). `:vectors-covered` counts vectors for the session model **in the tier THIS process resolved** — per-model and per-process, so a sandboxed HOME can read 0 where the operator reads thousands (`docs/MCP.md`'s `kb_stats` row carries the measurement). Since `41737fe` the payload NAMES both: `:vectors-model` and `:vectors-tier-root`; since `9ffacc7` it also carries **`:vectors-tier-present`** (whether that root EXISTS here — `false` for a missing path, `true` for an empty one or the memory tier; `:vector-tier :ok` means no refusal, not a cache) and, for truncation, the **THREE-WAY** of `docs/MCP.md`'s `kb_stats` row — count ABSENT + `:vectors-truncation-unknown true` at zero assessed, count + marker at a PARTIAL verdict (a lower bound), count alone when EXACT. Measured at `9ffacc7`: operator root 22/481/13 212 with the marker; seat root count absent, `:vectors-tier-present false`; an empty directory `true`; `KB_VECTOR_STORE=memory` → `:vectors-tier-root :memory` (`"memory"` on the JSON channel). A `:vectors-assessed` below `:vectors-covered` means a PARTIAL verdict, never clean (F22)|
|`generation`|`{:cosmos "<path>" :generation N :source "<path>.gen"}`|
|`config show`|`{:cosmos … :principals {id {:kind … :key-id …}} :koine {:registry-keys […] :trust {…}} :transport … :profile <nil or {…}>}` — `:profile` is **always** a key; it is `nil` unless a profile is configured, and when it is, `{:principal :kind :on-behalf-of :key-file}` with `:kind` the **server's** declaration. Measured with no profile: `{:cosmos "…", :principals {}, :koine {:registry-keys [], :trust {}}, :transport :stdio, :profile nil}`|
|`get`|the `kb_hyle_get` payload|
|`page`|the `kb_page` payload|
|`cite`|the `kb_cite` payload|
|`render`|the `kb_syntagma_render` payload|
|`resolve`|the `kb_resolve` report, unchanged (`:root`, `:requester`, `:budgets`, `:pieces` at their bare topoi, `:metadata`, `:links`, `:provenance`, `:refusals`, `:stats`), plus `:ref` and `:mode` (`:report-only` or `:materialize`); under `--materialize` also `:materialized {:admitted N :persisted …}`|
|`init`|`{:key-id "<64-hex>" :path "<abs>/cosmos.edn" :registry "<path> or nil" :registered true\|false :created true\|false :public-key "ed25519:<base64url>"}`, plus `:overwrote [<paths>]` only when `--force` reset something. `--no-register` gives `:registry nil`, `:registered false`, `:registration :no-register`; `KOSMOS_REGISTRY=off` gives the same shape with `:registration :registry-disabled`|
|`registry list` (or bare `registry`)|the registry map verbatim: `{"<64-hex key-id>" {:path … :policy … :trust … :name … :initialized …}}`|
|`registry show`|the entry, plus `:exists` — whether the registered store is actually there|
|`registry remove`|`{:key-id … :entry {…} :store-kept true}` — the store is never deleted|
|`registry prune`|`{:registry … :dry-run true\|false :removed [{:key-id … :path …}] :count N}`; with `--dry-run` nothing is written|
|`registry trust`/`policy`|the updated entry|
|`search`|`{:query … :leg :lexical\|:semantic\|:hybrid :hits […]}`, with the `kb_search` payload's other keys (`:degraded`, `:cause`, `:indexing`, …) passed through|
|`ask`|`{:query … :leg … :mode … :hits […] :degraded … :citations […]}`, plus, when they apply, `:limit`, `:cause`, `:indexing`, `:per-term`, `:suggestion`|
|`persist`|the barrier result — `{:status :ok …}` on success|
|`serve`|no document: one stderr line, then the server replaces the process|

A refusal is a document too: the tool's own payload is emitted unchanged (`{:status :error
:cause {…}}`), and its text is repeated on stderr, rather than being summarised into a bare
"failed".

## `cosmos serve`

`serve` starts a **replacing child** — `ProcessBuilder` + `inheritIO` + `System/exit
(.waitFor p)` — after one stderr line naming what it is about to run. The decision the design
recorded was "the CLI replaces itself"; the word `execve` was wrong and is corrected in
[`research/cli-design.md`](research/cli-design.md) §11 Q4. What the mechanism gives is the
contract that was asked for: the child inherits stdin/stdout/stderr, the CLI's exit status **is**
the server's, and the CLI's own process does not outlive it. `--http` (or a `--port`/`--host`)
selects the streamable-HTTP server, otherwise stdio; `--port` defaults to `8080` and `--token`
sets `KB_AUTH_TOKEN`.

## See also

- [`MCP.md`](MCP.md) — the tool catalogue, the response shapes, the gate's refusal causes.
- [`GLOSSARY.md`](GLOSSARY.md) — **Cosmos** and **Pantokrator**.
- [`ARCHITECTURE.md`](ARCHITECTURE.md) — where `transport.cosmoscli` sits.
- [`research/cli-design.md`](research/cli-design.md) — why the pieces are shaped this way.
