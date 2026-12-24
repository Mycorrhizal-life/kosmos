---
name: cosmos
description: Use when operating a KnowledgeBase cosmos from the shell with the `cosmos` CLI — verifying a store, asking or searching a cosmos, reading a piece or a citation manifest, persisting, serving, or acting as a verified principal through the gate.
---

# The `cosmos` CLI — the owner's surface

## Overview

`cosmos` drives a cosmos on disk from the shell: reads through the facade, **one
boot per invocation** through the shipped path, machine-readable I/O on request —
without an MCP host in the middle and without a REPL incantation. It replaces the
loop's `-e '(load-file …)'` forms.

**Two names, deliberately.** The CODE is `knowledgebase.transport.cosmoscli`
(deps alias `:cosmoscli`); the EXECUTABLE is `cosmos` (`bin/cosmos`, a wrapper
that fixes `PATH`, `cd`s to the repo root and `exec`s the alias). In prose,
`` `cosmos` `` is always the command and *cosmos* the core value
(`knowledgebase.cosmos`). The binary is never abbreviated to `kb`: `kb_` is the
wire prefix of the MCP tool names and the string a client signs as `op`.

**This documents the implementation.** `cosmos --help` is the contract a reader
should trust over this file if they ever disagree: it prints the verb list and the
exit-code table on stdout and exits 0.

## The owner goes THROUGH the gate

Every tool call the CLI makes is issued through `mcp/handle-line` — **the same
entry point the MCP server and the HTTP adapter use** — and is signed with the
profile's key whenever a profile is configured. There is **no operator
short-circuit anywhere**, and one must never be added "for the CLI's
convenience": it would falsify the deny-by-default claim for the most powerful
principal, be invisible in the audit trail, and make revocation require a release
instead of a superseding piece.

A gate refusal is therefore the CLI's own answer, not a bug in it: an ungranted
unsigned read on a store with an in-force grant exits **3**, and the same call
signed as the granted principal exits **0**.

## Identity: the profile and the key file

* **`--profile VALUE`, else `$KB_CLI_PROFILE`** — read through the repo's ONE
  config reader: **inline EDN** when the value starts with `{`, else a **path to an
  EDN file**:
  `{:principal "ada" :on-behalf-of "-" :transport :stdio :key-file "/home/ada/.config/cosmos/ada.ed25519"}`.
  `:on-behalf-of` defaults to `"-"`; `:transport` defaults to `:stdio` and is
  **committed into every signature**, so it must match the channel the server
  serves.
* **`:kind` in the profile is NOT identity.** It defaults to `:operator` and is
  echoed in the human report only — what the gate checks is the server's
  `KB_PRINCIPALS_EDN`. Editing your profile does not make you an operator.
* **`--as PRINCIPAL`** overrides the profile's `:principal`, and needs a profile
  (without one it is a usage error, exit 2).
* **The key file is the CLI's own, never the server's** — `KB_PRINCIPALS_EDN` holds
  **public keys only**. The file is PKCS#8 (raw DER, or PEM-wrapped), Ed25519 or
  Ed448; a key of no accepted algorithm is refused loudly rather than mis-read.
* **A group- or world-readable key file is REFUSED, and the refusal names the mode
  it saw**: `key-file-readable-by-others {:path … :mode "0644"}`. A group/world-
  **writable containing directory** is refused the same way, naming the
  **directory's** mode: `key-directory-writable-by-others {:path … :mode "0775"}`.
  `--allow-loose-key-file` is the explicit escape for a deployment that genuinely
  needs it (a container mounting a secret at `0644`). On a filesystem with no POSIX
  permissions (Windows, some network mounts) the refusal is **skipped rather than
  guessed**.

## Boot discipline — verify at boot, every invocation

Every verb that reads or writes boots **once** through `mcp/build-state` — the
shipped path, never a hand-rolled restore — with `store/verify-cosmos!` on, which
re-derives every piece's address through the single `dispatch/topos-of` oracle and
throws on the first mismatch. `generation`, `config show` and `serve` do not boot a
cosmos at all.

`--no-verify` is the loud opt-out for bulk runs: it prints
`WARNING: --no-verify skipped verification of N pieces (the store was NOT checked)`
on **stderr** while the document still goes to stdout, and `cosmos verify
--no-verify` reports `UNVERIFIED — --no-verify skipped N of M pieces`. A
store-integrity check the operator can silently skip is not an integrity check.

This is not ceremony. A hand-rolled boot that never loads `demiourgia` fails
verification on real data — `:kind :url`'s address recipe lives in
`knowledgebase.types.url`, registered by loading the write layer — and it fails
looking exactly like corruption. **Never boot a cosmos by restoring the store and
serving it.**

## The verbs

|Verb|Use when|
|---|---|
|`cosmos ask "<question>"`|you want an ANSWER with citations. Answers **semantic when the served models advertise a bundled in-process backend, lexical otherwise, and always reports the leg that ran** (`:leg` under `--edn`, `leg` in the human report) — `--mode` overrides the choice and is reported as the leg, `--limit` and `--model` are passed through. A **zero-hit lexical** ask prints a **per-term diagnostic** and suggests `--mode semantic` — an empty or degraded answer is still exit 0|
|`cosmos search <query>`|the raw search with no citation crawl — `--mode`, `--limit`, `--policy` (`and`/`or`/`bm25`), `--model`. Reports the leg too|
|`cosmos stats`|the cosmos report: counts by kind, link arcs, version, vector coverage, served models|
|`cosmos page`|walk the universe — `--n`, `--after` (the server caps `n` at 200), `--order topos\|admitted`. `--order admitted` is NEWEST-first by admission (the core's order, reported unchanged); untimed pieces come last and read `admitted-at unknown`. `--after` is an ADDRESS cursor: no returned row shifts or repeats, but a piece admitted during a crawl lands behind the cursor and is missed — for everything including arrivals walk `--order topos` and sort by `admitted-at`. Both facts print on stderr; a serving mode with no admission record refuses with `:admitted-unavailable` at exit 1|
|`cosmos get <topos>`|one piece by exact address, as the wrapper `{:piece … :admitted-at …}` (`:unknown` when it predates the record)|
|`cosmos cite <topos>`|the citation manifest for an arrangement|
|`cosmos render <topos>`|render an arrangement — `--depth`, `--max-bytes`, `--include-editions`. The render is BOUNDED: a member that did not expand carries `:render-omitted`|
|`cosmos resolve <ref>`|resolve a global ref (`kosmos:<key-id>:<topos>`) through the configured koine registry. **Report-only is a READ** — ungated, exit 0, never touches the served cosmos; **`--materialize` is a WRITE** that admits the window, so it goes through the gate and a refusal is **exit 3**, never exit 0 with a partial window. Prints the resolved **bare topoi**, every `:refusal` with its typed `:reason`, the budget stats, and which mode ran. `budgets` stays MCP-only — there is no flag for it|
|`cosmos init [dir]`|initialize a cosmos: mint a **per-cosmos Ed25519 key** into `.kosmos/identity.edn` (mode 600, the format the profile's `:key-file` reads), create the EDN store, and register key-id → store in the **user-global registry**. Idempotent; `--force` is the only re-initialization and reports what it overwrote; **`--no-register`** mints key and store but leaves the registry UNTOUCHED (`:registered false`) — the ephemeral/test spelling, which needs no registry at all. **`KOSMOS_REGISTRY=off` suppresses registration the same way** (a process told to ignore the registry must not write one; `:registration :registry-disabled`), so `init` under `off` succeeds rather than refusing. Ends by printing the registry path and the entry count|
|`cosmos registry`|the **user-global registry**: one EDN map key-id → `{:path :policy :trust :name :initialized}` at `$KOSMOS_REGISTRY`, else `$XDG_CONFIG_HOME/kosmos/cosmoi.edn`, else `~/.config/kosmos/cosmoi.edn`. **No subcommand lists** (and says how many entries and at which path); `list`, `show <key-id>`, `remove <key-id>` (never the store), `trust <key-id> link\|untrusted`, `policy <key-id> default\|allow-all`, and **`prune [--dry-run]`** — drop entries whose `:path` no longer exists (existence, not verifiability: an existing-but-broken store is a different finding and is KEPT); `--dry-run` lists without writing. Trust and policy are SEPARATE axes — neither implies the other|
|`cosmos verify`|the boot-boundary integrity check, standalone|
|`cosmos ingest <pdf\|epub\|html\|md\|txt> <file>`|ingest one document deterministically (same bytes + filename/options + tool versions = same topoi); `--author <operator>/<agent>` is REQUIRED (no generic default), `--kind K` tags the source record, `--dry-run` prints the per-page added/removed/changed diff and writes nothing. PDF needs `pdftotext`/`pdfinfo`; full contract in `docs/INGEST-NORMALIZATION.md`|
|`cosmos ingest-dir <dir>`|batch form; `--author <operator>/<agent>` is REQUIRED, `--filter GLOB` restricts files (anchored; e.g. `*.pdf`), `--kind K`, `--dry-run`. Emits per-file rows; unsupported extensions are skipped-with-reason (exit 0), refusals exit 1|
|`cosmos persist`|the durability barrier: cosmos **and** the derived sidecar as one act|
|`cosmos theke export\|show\|diff\|admit`|the portable, self-verifying case of a closure (`docs/THEKE.md`). `export` takes `--root REF`, `--closure N`, `--ekloge closed|open`, `--aspects LIST`, `--out FILE`, `--reproducible`; `show --in FILE` prints the pinax and verification verdict; `diff --cosmos PATH --in FILE` is read-only; `admit --cosmos PATH --in FILE [--dry-run]` replays pieces and links through the admission guard (`--dry-run` writes nothing)|
|`cosmos generation`|the store's commit generation (`<cosmos>.gen`)|
|`cosmos config show`|what the server would serve: public principals (kind/key-id, **never key material**), koine registry keys and trust, the transport, and the profile you are acting as|
|`cosmos serve`|run the server. `--http` (or a `--port`/`--host`) selects the streamable-HTTP server, otherwise stdio; `--token` sets `KB_AUTH_TOKEN`|

**Reading and operating, not authoring.** This build ships **no AUTHORING verbs**
(`admit`, `link`, `fork`, and one `transclude` over an extent or the whole piece
arrive with their own arc; `model add` and `compact` are a separate one). Two verbs
mutate, and neither is an authored edit:

* **`resolve --materialize` is a content write.** It ADMITS the resolved window, so
  remote pieces become ordinary local hyle. `authority/mutating-call?` classifies it
  as a WRITE and the gate decides it like any other mutating call — **exit 3 on
  refusal**, never a partial window. Report-only `resolve` is a read and stays
  ungated.
* **`persist`** is a durability barrier and an exception in ROUTE only: it calls
  `knowledgebase.store.session/barrier!` directly — the same function `kb_persist`
  calls — and is **gate-exempt by design** (`authority.clj`'s `gate-exempt-tools`,
  F18), because a flush of already-authorized state must not be gated.

## The user-global registry and `cosmos init`

`cosmos init` mints a **key per cosmos**, not one key for the host: the private
key goes to `<dir>/.kosmos/identity.edn` (0600), its public spec to
`<dir>/.kosmos/identity.pub` (the `ed25519:<base64url>` grammar
`KB_PRINCIPALS_EDN` uses, so the identity can be admitted to a server), and the
binding is registered as `key-id → {path, policy, trust, name, initialized}`.

The registry is the **fallback** source for `resolve`: `cosmos resolve` consults
`KB_KOINE_EDN` first and the registry for keys that file does not name. A
**malformed registry THROWS** (`:registry-invalid`, naming the file) rather than
becoming empty, and a registered store that is **gone** refuses with
`:no-store-at-path` — it is never served as an empty cosmos. `KOSMOS_REGISTRY=off`
disables the fallback (and registry management refuses), and `cosmos init` under
`off` registers **nothing** — the key is minted and the store created, and nothing
is written anywhere, because a process told to ignore the registry must not write
one (`:registration :registry-disabled`).

Disclosure is the operator's call: an entry starts at `:default`, which confirms
existence through metadata but **discloses no payload**; `cosmos registry policy
<key-id> allow-all` opens it. `trust` is the other axis (`link|untrusted`) and
never implies, or is implied by, policy.

**A registry that only grows rots.** `list` marks a gone path `(MISSING)`, and
`cosmos registry prune --dry-run` shows exactly what would be dropped with no
write; `cosmos registry prune` drops those entries (atomic, mode 600) and never a
store. A throwaway cosmos under `/tmp` should be created with `--no-register`
(or under `KOSMOS_REGISTRY=off`): other teams' test suites register one per run,
and their directories do not outlive the run.

Global flags: `--cosmos PATH` (else `KB_COSMOS`; with neither, exit 2),
`--edn`/`--json`, `--no-verify`, `--profile VALUE`, `--as PRINCIPAL`,
`--allow-loose-key-file`, `--help`.

## Exit codes

|Code|Meaning|
|---|---|
|0|ok — **including a degraded or zero-hit answer** (the flags ride the document)|
|1|the operation failed|
|2|usage — a bad or unknown flag, no verb, no cosmos given, a profile or key-file problem, `--as` with no profile, an unknown verb, or a DISABLED registry (`KOSMOS_REGISTRY=off` / no path to read)|
|3|**refused by the gate**: `:unauthenticated`, `:unverified-request`, `:not-granted`, `:not-an-operator`, `:demiourgos-mismatch`|
|4|a store or integrity refusal — a missing store **only where the verb claims soundness (`verify`: `:no-store-at-path`, naming the path)**, a registered peer store that is GONE (`:no-store-at-path`, naming key and path), an unverifiable or malformed store, a corrupted stored address, a derived-data refusal, a MALFORMED registry (`:registry-invalid`, naming the file). A **caller-supplied** bad topos is not this class: it refuses as an operation failure, exit 1|

**A `--cosmos` path that is not there is exit 0 on every other verb**, because the absent
path is the create-state (`stats` then `admit` on a fresh path must work). It is not
silent: the CLI writes `NOTE: no store at <path> — serving the empty cosmos …` to stderr,
and stays quiet whenever the store exists.

**Degraded is not failed, and refused is not failed**: a gate refusal has its own
code so a script can tell "you may not" from "it did not work". A refusal is never
retried.

## Machine-readable I/O

* **`--edn` / `--json`** put **exactly one document** on stdout and nothing else;
  **diagnostics go to stderr** — the `--no-verify` warning, the `cosmos serve:
  replacing this process…` line, and every refusal's text. One channel carries
  data, the other carries the reasons.
* `--help` prints the usage text on stdout and exits 0.
* Refusals are honest: the cause is carried in the document and printed to stderr,
  rather than summarised into a bare "failed".

## MUST NOT

1. **Never call `cosmos/admit` or any core function directly** to dodge the
   surface, and never merge cosmos values by hand. Collisions and dangling refs are
   errors, never overwrites.
2. **Never bypass P1 identity** by writing without a verified envelope once
   principals are configured; that binds the CLI itself.
3. **Never bypass P2 authority** — no mutating act while a grant is in force
   without one naming the actor. A `:not-granted` refusal (exit 3) is not a hint to
   retry differently.
4. **Never accept `:authority`/`:actor` from arguments.** The chain is the gate's
   output, not a request field.
5. **Never put derived data into a piece** — vectors, ANN, zetesis, inclusion stay
   outside every digest. `persist` writes the sidecar because it is derived data on
   purpose, never content.
6. **Never pre-resolve a global ref and link it** while skipping the `:link` trust
   tier, and never read a peer's cosmos file to dodge its `:policy`. `:not-granted`
   and `:insufficient-trust` are different causes on purpose.
7. **Never `(spit path (pr-str kosmos))`**, never serve unverified bytes, never
   append to the ledger without the generation check.
8. **Never write file/socket I/O outside `store/`, `facade/`, `transport/`** — and
   honour the RULE, which is broader than the architecture test's regex.
9. **Never move payloads or vectors across a cosmos boundary** (D1) — no "sync a
   peer's vectors" verb, ever.
10. **Never mint or widen authority from an agent profile.** No verb in this build
    mints grants; if one is ever added it MUST refuse when the active principal is
    an agent — the server answers `:not-an-operator` (exit 3) and that refusal is
    correct, never a workaround. And never add an operator short-circuit inside the
    gate.
