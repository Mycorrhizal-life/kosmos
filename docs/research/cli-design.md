# The `cosmos` CLI — the pantokrator's own surface (design)

*Status: **APPROVED by the maintainer (2026-10-16), and now IMPLEMENTED — with the maintainer's
three corrections recorded, plus three more places the shipped code overtook it.** This document
remains the approved DESIGN, not the contract: the contract is **`cosmos --help`** and
`.omp/skills/cosmos/SKILL.md`, both written from the shipped code, and a disagreement between
them and this document resolves in their favour. What landed: **the extraction**
(`knowledgebase.authority` — pure; `knowledgebase.store.session` — the durability adapter;
`499ec1d`) and **the surface** (`knowledgebase.transport.cosmoscli`, `store/operator_key.clj`,
`bin/cosmos`, the `:cosmoscli` alias — `1a204d7`). Corrections recorded where the design was
overtaken: **§10** (the per-command cost is MEASURED: 3.45 s boot+verify+`stats`, 3.21 s
`--no-verify`, on a 9,012-piece store), **§11 Q4** (`serve` replaces the process with a *child*,
not `execve`), **§7.1b** (the shipped verb surface and flags: fifteen verbs — `resolve`, `init`
and `registry` landed 2026-10-18; `resolve` is a read unless `--materialize` — and no AUTHORING verb,
`--policy` on `search` only), **§8 item 3** (the exit codes are FIXED, not proposed, and the guard
asserts them), **§11a and §7.4** (`transclude` is not in this drop), **§12** (the guard gap is
CLOSED by `c94f437` — the skill's verbs, flags and exit codes are now asserted against the CLI's
own registries, 42 assertions, six mutations failing it), and **§7.5 — DECIDED**: every CLI tool
call goes through `mcp/handle-line`, which supersedes the earlier "the CLI does not go over MCP"
ruling, because a surface calling the pure layers directly either re-implements the enforcement
core or bypasses it. **§7.1 is now design intent only**: the verb-to-layer mapping and its
evidence stay, and the flag and exit-code inventory points at `cosmos --help` and the skill,
which the guard keeps true. **§7.6 records the one pre-decided rule the unshipped write verbs
inherit** (`:demiourgos` is derived from the verified principal, `a702b3a`) as a constraint on
that phase, not as an argument to add a flag now. Everything still marked `[INFERENCE]` is still
an inference.*

**Line anchors in this document are HISTORICAL (note added 2026-10-18).** It was written against
`5f689a4`, and `AGENTS.md` has since been SPLIT under the prompt cap (`b5d1d6e`, "verified as a
pure move"), which sent whole sections to `docs/ORIENTATION.md` and
`docs/handoffs/HANDOFF-LOG.md`. So a bare `AGENTS.md:<line>` below means "where the evidence was at
`5f689a4`", not where it is now: a present-tense claim is re-read against the current blob, while a
historical anchor names its revision — the rule `AGENTS.md` states under "A CITATION NAMES ITS
TREE". A 2026-10-18 census found two anchors pointing PAST the current file's end; both are
re-pointed in place and marked. The rest are left as the record of their revision rather than
silently modernised, because several now point at a moved-section stub rather than the text they
were written for — re-reading them is a separate pass, not a number swap.

*The maintainer issued nine numbered rulings, plus the Fork-B trust model decided in the same
round as the scope correction that made the nine possible; §0 records them. §11a records one
further ratified change (the span/transclude collapse) that lands on the verb surface.
Everything not marked DECIDED is design input.*

*Citations: this document cites **symbol names** for the moving files — `mcp.clj` went
2,342 → 2,606 → 2,844 lines while this design was being reviewed, so a numeric range there is a
claim that rots within a day. Where a line number is genuinely useful it is given as
`(as of mcp.clj@2,844)` and must be re-read before it is trusted — the working agreement at
`AGENTS.md` §"A CITATION NAMES ITS TREE" (`b9d17c9`). `docs/research/cosmoscli-plan.md` carries
the small set of line numbers an implementer needs to move code, measured at its own commit.
A present-tense claim whose file has since moved is a bug in this document, not a fact.*

**Companion documents (read alongside, not duplicated here).**
`docs/research/cosmoscli-plan.md` (**the implementation plan for this design**),
`docs/MCP.md` (the tool catalogue — **27 after the §11a collapse**),
`docs/research/identity-model.md` (§6.1 the wire contract, §7 the honest limits, §11.3-11.4
grants), `SECURITY.md` (the shipped trust model and its limits), `docs/ARCHITECTURE.md` (§1 the
shape, §4 the adapter boundary), `docs/GLOSSARY.md` (naming),
`docs/research/document-content-relations.md` (§10 the address/relation split, §11
`:demiourgos` as a derived claim — the argument behind §11a),
`docs/research/transport-protocol.md` (the adapter seam and why HTTP is enough),
`docs/research/web-interface-spec.md` (§10 transport placement — the closest sibling surface
and the precedent this document follows), `AGENTS.md` (§Process conventions, §Process rulings),
`docs/DOGFOOD.md` (the operating loop this design was consulted through).

---

## 0. The decisions, first

| # | Decision | Status |
|---|---|---|
| 1 | The CODE is `cosmoscli` (`knowledgebase.transport.cosmoscli`, alias `:cosmoscli`); the EXECUTABLE is `cosmos` (`bin/cosmos`) | DECIDED (ruling 1) |
| 2 | The owner's identity is an `:operator` principal and goes **through the gate** (Fork B) | DECIDED (ruling, second correction) |
| 3 | The human predicate is **strict `:kind :operator`** | DECIDED (ruling 2) — **and LANDED** (`grant/minting-refusal`) |
| 4 | Identity on disk: `$KB_CLI_PROFILE` + a key-file adapter + a refusal on group/world-readable keys | DECIDED (ruling 3; the escape flag at §11 Q3) |
| 5 | One shared signing helper owns the `:ts`-vs-`:timestamp` mapping, the nonce and the clock | DECIDED (ruling 4) |
| 6 | Packaging: the `:cosmoscli` alias + a `bin/cosmos` wrapper; always verify at boot | DECIDED (ruling 5) |
| 7 | The shared enforcement core is a **GATE**, not a nicety: `knowledgebase.authority` + `knowledgebase.store.session` must precede the CLI's write verbs | DECIDED (ruling 6) **and confirmed as the sequencing** (§11 Q6) |
| 8 | "Every mutation travels over MCP" becomes "through the validated write surface + the durability discipline" | DECIDED (ruling 7) |
| 9 | v1 ships glue verbs only; `model add` and `compact` are a separate arc | DECIDED (ruling 8) |
| 10 | No new principal kind: the pantokrator IS the existing `:operator` | DECIDED (ruling 9) |
| 11 | A group/world-readable key file is REFUSED by default; `--allow-loose-key-file` is the explicit escape and the refusal names the mode it saw | DECIDED (§11 Q3) |
| 12 | `cosmos serve` **execs** — no child supervisor | DECIDED (§11 Q4) |
| 13 | `cosmos ask` is **semantic when a bundled model resolves, lexical otherwise, and always reports which leg answered** | DECIDED (§11 Q5) — **supersedes this design's original "lexical by default"** |
| 14 | One transclusion verb: extent `<ref>@off.len` or the whole piece as the default; `kb_span` folds into `kb_transclude` | DECIDED (§11a) |

**Scope of the tool.** (a) operate the cosmos from the shell + (b) operator administration,
with (d) machine-readable I/O as a non-negotiable property. Explicitly **not** (c) an authoring
ergonomics tool (ruling, first correction).

**The capability rule, verbatim:** *"He can do everything that doesn't break the system or
violate key principles."* §9 is its transcription into a MUST-NOT list, derived from the repo's
own invariants rather than invented.

---

## 1. Purpose

Make the thing the framework already is — a cosmos on disk with one validated write surface and
one durability discipline — drivable by the person who owns it, without an MCP host in the
middle and without a REPL incantation.

The measured need is already documented, not hypothesised. Today the operator's three routine
acts are these, quoted verbatim from the loop's own documentation:

```
clojure -J-Xmx2g -M -e '(load-file "scripts/kb_dogfood_build.clj") ((resolve (quote kb-dogfood-build/-main)))'   docs/DOGFOOD.md:51-64
KB_COSMOS=target/kb-dogfood/cosmos.edn \
  clojure -M -e '(load-file "scripts/kb_ask.clj") ((resolve (quote kb-ask/-main)) "<question>" …)'                 docs/DOGFOOD.md:132-135
clojure -M -e '(load-file "scripts/e2e_demo.clj") ((resolve (quote e2e-demo/-main)))'                              AGENTS.md:115-116
```

`docs/DOGFOOD.md:51` calls the first one "one command"; it is a load-file form with a quoted
`resolve`, and it is the *style* the CLI replaces (`cosmos ask "<question>"`). The loop's own
measured cost for the second is **935 ms whole run** for the 4,369-hyle dogfood cosmos
(`docs/DOGFOOD.md:143-150`) — so that 935 ms is the bar, and whether a one-shot CLI clears it is
**exactly the open measurement in §10**: the pieces are measured (restore 307 ms, verify
0.8-0.96 s) but the composite was taken under contention and is not used here.

**Why an owner surface is not scope creep.** `AGENTS.md:8-9` says the repo "is a framework, not
an application — it owns only business logic and data linkage". That sentence constrains the
*core*, and the core stays untouched here. Three sibling surfaces already live in this tree —
`knowledgebase.mcp`, `knowledgebase.transport.http`, `knowledgebase.facade/serve!` — and
`docs/ARCHITECTURE.md:24-30` draws them inside the boundary. `cosmoscli` is the fourth, and it
is the only one whose user is the owner rather than a remote caller. The constraint that DOES
apply is `docs/ARCHITECTURE.md:32-35`: **all I/O lives behind adapter boundaries**, which is
what decides its namespace (§2.3).

---

## 2. Naming: `cosmoscli` in the code, `cosmos` on the command line

### 2.1 The split (DECIDED — ruling 1)

- **Namespace:** `knowledgebase.transport.cosmoscli`
- **deps alias:** `:cosmoscli` — `{:main-opts ["-m" "knowledgebase.transport.cosmoscli"]}`, the
  literal twin of `:mcp` (`deps.edn:38`)
- **Executable:** `cosmos` — a `bin/cosmos` wrapper over the alias (§6)

The maintainer's reason, recorded: **the code must be unambiguous — never confusable with the
core `knowledgebase.cosmos` value/namespace — while the user-facing command is `cosmos`.** The
two names have different audiences and different failure modes: a confusing namespace is a
maintenance hazard for everyone who reads the tree; a long executable name is a tax on every
invocation. Splitting them pays neither.

The collision is real, not theoretical: `docs/GLOSSARY.md:14` opens the lexicon with
*"Self-contained universe of content | **Cosmos** (κόσμος) | an ordered world; plural
*cosmoi*"*, and `knowledgebase.cosmos` is the pure value the whole framework is built on
(`docs/ORIENTATION.md`, the codebase-orientation section the split moved there). Names this document deliberately does **not** use: `knowledgebase.cli`
(underspecified — which surface?), `knowledgebase.cosmos.cli` (reads as "the CLI half of the
cosmos core", which is exactly the confusion being avoided).

### 2.2 Where the name is written, and how the collision is handled

The glossary disambiguation is kept, not dropped because the code name got longer:

1. The **Cosmos** row in `docs/GLOSSARY.md:14` gains: *"not the `cosmos` command, which is the
   owner surface `knowledgebase.transport.cosmoscli`; in this document *cosmos* unqualified
   always means the value."*
2. The CLI's own doc gets a **"Term collision"** note: the command is always written
   `` `cosmos` `` in code form, the value is written *cosmos* or `knowledgebase.cosmos`.
3. The binary is **never abbreviated to `kb` in prose**. `kb_` stays what it has always been —
   the *wire* prefix of the tool names (`docs/MCP.md:1-5`), and specifically **the string
   the client signs as `op`** (`mcp/envelope->request`, the line that sets
   `:op tool-name`). Renaming a tool name is a signature-contract change, not a cosmetic one.
4. The pantokrator glossary entry goes beside **`### Prosopon`** (`docs/GLOSSARY.md:280-304`),
   because it names the role the identity model calls an **operator** (`:286-288`): **Pantokrator
   (παντοκράτωρ)** — *all-ruler*; here, *the owner-operator of a cosmos, the human role behind
   the `cosmos` command; **NOT** a new `Prosopon` kind.* The last clause is mandatory: the
   identity core has exactly `#{:operator :agent}` (`identity.clj:230-250`), and ruling 9 keeps it
   that way. This is a follow-up docs commit, not part of this one (§11 Q1).

### 2.3 The namespace home, and why it satisfies the architecture test

`test/knowledgebase/architecture_test.clj:20-24` allows file/network I/O only under three path
prefixes:

```clojure
(def adapter-namespaces
  #{"store/" "facade" "transport/"})
```

and `:30-44` fails the build when a namespace outside them contains `clojure.java.io`,
`com.sun.net.httpserver`, `java.net.`, `(spit ` or `(slurp `. `knowledgebase.transport.cosmoscli`
sits under `transport/`, so **the rule is satisfied with no change to the test** — which
matters, because the CLI reads a key file (§3.7) and a config file. Its relative path
(`knowledgebase/transport/cosmoscli.clj`) matches the `"transport/"` prefix by the substring
`re-find` at `architecture_test.clj:35-36`.

Two honest notes about that rule:

- **Console I/O is outside the detector's scope.** `println`/`read-line` match none of the five
  patterns, so `knowledgebase.mcp` — whose path matches none of the three prefixes — already
  reads stdin and writes stdout (`mcp/-main`) legally. A CLI *could* therefore live
  outside `transport/` if it delegated every file read to an adapter. We are not doing that: the
  key file makes file I/O intrinsic, so the honest home is the adapter prefix.
- **`docs/ARCHITECTURE.md:32-35` states the rule more broadly than the test enforces** ("touches
  files **or sockets**"), so `java.nio.file`, `java.io.File` and `ProcessBuilder` are detector
  blind spots. §9 item 8 records that the CLI must honour the *rule*, not the regex.

---

## 3. The trust model: the owner goes through the gate

### 3.1 The decision and its reason (DECIDED)

**Fork B: the CLI authenticates as a principal and passes the same P1/P2 gate every other caller
passes.** The maintainer's reason, verbatim: *"Owner still goes to the gate as in b: we need to
be able, if we want, to ensure that the pantokrator is human."*

The rejected alternative is worth recording because it was nearly taken. **Fork A
(owner-by-possession)** — authority by filesystem possession of the store, the way `sqlite3` on
the file is the superuser — needs no new mechanism, but it **cannot express the property the
maintainer wants**: any process able to read the store could act as the owner, so the system
could never tell a human operator from an autonomous agent. Possession is a fact about a
*process*, and the requirement is a fact about a *person*.

Fork B is expressible only because the identity model already carries the vocabulary —
`:kind :operator` vs `:kind :agent` with a mandatory `:on-behalf-of`, plus `:autonomy`:

- `identity.clj:230-250` validates exactly `#{:operator :agent}`, and an operator with an
  `:on-behalf-of` is refused (`:on-behalf-of-on-operator`);
- `docs/GLOSSARY.md:286-288`: *"an **operator** (a named human, or an account that owns a cosmos
  — it acts for itself, and an `:on-behalf-of` binding is forbidden) and an **agent** (software
  acting for an operator …)"*.

### 3.2 What the repo already says about local trust (the evidence base)

Fork B does not invent a trust posture; it *uses* the one already documented:

1. **The dev path is an explicit, deliberate choice.** `SECURITY.md:87-90`: *"With NO principals
   configured the dev path is unchanged: loopback writes need no signature and the caller stays
   `:anonymous`. That is a deliberate default, not an accident … and it is the operator's
   call."* Same at `store/principals.clj:20-22`, `identity-model.md:426-429` (§7.3),
   `mcp/effective-actor`'s empty-principals branch (`(if (empty? principals) {:actor …})`).
2. **The config's integrity is the boundary.** `SECURITY.md:67-69`: *"Its **integrity** is the
   boundary — anyone who can edit the file or env var can add a principal, so it is a keyring to
   be owned by the service and kept out of group-writable paths."* `store/principals.clj:36-37`
   repeats it. **File permissions are named as a requirement and enforced nowhere** — which
   §3.7 fixes for the CLI's own key file.
3. **The artifact is already inside the boundary.** `SECURITY.md:169-171`: *"a boundary whose
   integrity is still the config file, **the cosmos artifact**, and the absence of TLS"*; and
   `:118-120`: *"anyone who can write the cosmos artifact can rewrite either one."*
4. **A second surface that bypasses P1/P2 already exists, as a documented limit.**
   `knowledgebase.facade/serve!` (`facade.clj:634-698`) serves EDN and calls `facade/handle`
   directly (`:694`), gated only by the static token (`:667`, `:684`).
   `SECURITY.md:155-157`: *"The grant gate covers the MCP surface only. The EDN facade endpoint
   (`knowledgebase.facade/serve!`) still has no requester concept and is not grant-gated"*
   (also `identity-model.md:427`). **So Fork A would have been a documented precedent — and it
   is still the wrong choice, because it cannot say "human".** The lesson recorded here: the
   new surface should NOT repeat that gap.
5. **No implicit operator exemption exists in the gate.** `mcp/effective-actor`
   branches only on *envelope absent/present* and *principals empty/non-empty*;
   `authority-gate` (`:1837-1861`) returns `{}` (gate inert) iff there are no grants in force,
   else it asks `grant/check` with `:requester` = the verified actor and nothing about its role;
   `grant/deciding-grant` (`grant.clj:227-234`) matches by string equality on the signer's id.
   The owner's authority is therefore an ordinary grant, and **ruling 10 keeps it that way**.

### 3.3 The bootstrap — VERIFIED, not assumed

The first act on a fresh cosmos has to create the authority that will gate every act after it.
The path is: configure `KB_PRINCIPALS_EDN` (P1 on) → the operator signs the `kb_admit` of its
**own** grant → from the next call the surface is deny-by-default.

Measured this session, on a scratch cosmos in `/tmp` with JDK-generated Ed25519 keys (one
operator `ada`, one agent `ada/scribe`):

| Step | Observed |
|---|---|
| `grant/check-admission` on the operator self-grant | `nil` — admissible; `grant/parse` → `{:grantee "ada" :target "local" :verbs #{:read :write}}` |
| signed `kb_admit` of the self-grant, no grant in force | OK — `{:topos "de5566f0…" :version 1 :persisted true}`; in force after: `({:grantee "ada" :verbs #{:read :write}})` |
| operator's next write (deny-by-default active) | OK, with the chain recorded: `:authority {:actor "ada" :authority "de5566f0…" :verb :write :kind :operator}` |
| agent with no grant attempts a write | refused `{:not-granted {:op "kb_admit" :needs :write :requester "ada/scribe" :held #{} :required {…} :on-behalf-of "ada"}}` |
| operator grants the agent `read+write` | OK; chain `{:actor "ada" :authority "de5566f0…" :verb :write :kind :operator}` |

**"Everything" is expressible and needs no new verb.** The verb axis is `#{:read :write}`
(`grant.clj:59-62`) and the verb is `mutating-call?`'s own classification
(`mcp/mutating-call?`), so one grant with `:verbs ["read" "write"]` covers every classified call.
`:write` already includes administering grants (`SECURITY.md:150-152`,
`identity-model.md:743-745` §11.4-2) — which is precisely why the minting rule of §3.4 had to
exist.

**The one honest wrinkle.** The *first* `cosmos grant` is ungated while every later one is
gated, because the gate does not exist until a grant does (`mcp/authority-gate`: `{}` when no
grant is in force; `identity-model.md:730-731`). That is not a hole — it is the same dev-path
regime the repo already accepts deliberately (evidence item 1 above), and the self-grant is
what turns it off. It should be *stated in the CLI's own help*, so nobody mistakes it for a
reassuring green light.

### 3.4 The human predicate: strict `:kind :operator` (DECIDED — ruling 2 — **and LANDED**)

**The rule:** admitting or forking a `:grant` requires the acting principal to be
`:kind :operator`. An agent holding `:write` may not mint authority.

**The reason, recorded as the maintainer gave it:** *only `:kind` is a class the model forbids
`:on-behalf-of` on*, so an operator record is one that cannot have been delegated to; whereas
`:autonomy` is **self-declared in the config file** — `:interactive` is the operator's claim
about its agent, not a property of the cryptography, so it proves nothing about who is driving.

The predicate is not a proposal: **the P2 slice landed it**, and I verified the closure by
re-running the exact repro that provoked the ruling.

| Evidence | Where |
|---|---|
| The rule, with the rationale and the counter-argument already written down | `grant/minting-refusal` `grant.clj:297-331` |
| The refusal it returns | `{:not-an-operator {:principal … :op … :kind :agent :required {:kind :operator} :hint "a grant is minted by an OPERATOR; an agent's :write is not the right to widen or withdraw the authority it was given" :on-behalf-of … :autonomy …}}` (`grant.clj:320-331`) |
| Wired at the choke point, before demiourgia | `mcp/grant-admission-refusal`, called from `mcp/call-tool` |
| The data it needs now reaches the gate | `effective-actor` carries `:kind` and `:autonomy` from the verified Prosopon (the `:kind`/`:autonomy` slots of its actor map), which it previously dropped |
| The audit chain records it | `grant/authority-chain` `grant.clj:283-295` (`:kind`, `:autonomy`, omitted when nil) |
| The repro is a named test | `an-agent-cannot-mint-authority` `test/knowledgebase/mcp_test.clj:2838` |
| The design record | `docs/research/identity-model.md:732` ("Who may MINT authority?") |

**Measured before and after** (same probe, two trees), which is why this is recorded as closed
rather than assumed closed:

- **Before** the rule: the agent (holding `:write`) forked the operator's own grant with
  `:verbs []`, the call **succeeded** (`:child "721956fb…"`, `:version 4`, chain
  `{:actor "ada/scribe" :on-behalf-of "ada" :verb :write}`), the operator's in-force set became
  empty, and the operator's recovery `kb_admit` was **refused** `{:not-granted … :held #{}}` —
  a permanent lockout until the artifact was edited out of band.
- **After** the rule: the same call returns `{:status :error :cause {:not-an-operator {…}}}`,
  the in-force set is unchanged (`ada` and `ada/scribe` both still `#{:read :write}`), and the
  operator recovered normally (`:version 4`, chain `{… :kind :operator}`).

**Why this belongs at the top of a CLI design.** The CLI is the surface where "the owner can do
everything" gets its sharpest reading, and this rule is what makes the owner's authority
distinguishable from an agent's. A CLI that minted grants on behalf of an agent identity would
reopen exactly the hole this slice closed — so **the CLI's grant-minting verb must refuse when the
active profile is an agent**, and the refusal it will get (`:not-an-operator`) is the correct
one.

### 3.5 The cost of strictness (stated, not hidden)

Strict `:kind :operator` has **one behavioural cost, and the P2 record states it**:
*"a human driving an agent identity cannot revoke"* — if a human operates through an agent
principal (the natural thing for an agent-paired workflow), that identity can write but cannot
mint, fork or withdraw a grant. `docs/research/identity-model.md:732` records the cost in the
same row as the rule.

The **operational consequence**, which this design must carry: **the operator's own key must be
reachable from the revocation tooling.** If the operator's private key is only usable from some
other machine or gone entirely, no one can revoke anything in-band. The CLI's profile therefore
has to make it trivial to act *as the operator* (not merely as an agent) — that is a requirement
on §3.7, not a nicety.

Two further limits the design inherits and must not paper over (both `identity-model.md:774-790`,
§11.4):

- **Any operator may mint or supersede ANY grant**, and **an operator that narrows itself to
  nothing has no in-band recovery** (§11.4-12: restoring it needs `:write`, i.e. the very
  admission it can no longer make). The CLI should therefore refuse a self-narrowing mint
  without an explicit confirmation flag — `[INFERENCE]` a safety rail, not a security control.
- **A declaration with no `:kind` is an OPERATOR** (`parse-principals` default;
  `identity-model.md:788-790` §11.4-14), so the profile must declare `:kind` explicitly rather
  than relying on a default.

### 3.6 No privileged path inside the gate (DECIDED — and a standing rule)

The owner's "everything" is an explicit, citable, revocable grant, uniform with every other
principal. **No `if operator, skip` branch is added, anywhere** — not in `effective-actor`, not
in `authority-gate`. The reasons, which are the repo's own: it would falsify the
deny-by-default claim (`SECURITY.md:105-110`) for the most powerful principal; it would be
invisible in the audit trail; and its revocation would require a release rather than a
superseding piece (`SECURITY.md:75-78`). The privileged path is also *unnecessary*: granting the
operator `["read" "write"]` already confers everything (§3.3).

**One exemption exists, and it is not a privileged path — precision matters here.** The shipped
core has `authority/gate-exempt-tools` = `#{kb_embed kb_persist}`, with the rationale the repo
already recorded (*both* mutate **derived or served** state, never content: a flush of state that
was already authorized when it was written, and a vector-cache fill). Three things keep it out of
the class this section forbids: it is keyed on the **TOOL**, never on the caller — so no caller
can reach it *by being* the operator; it is a **named list with a written rationale**, not a
branch that reads an identity; and it exempts from the **grant** gate only, leaving P1 and the
author rule untouched. A tool-keyed exemption that widens to "exempt when the caller is X" is the
thing to refuse.

### 3.7 The CLI's identity on disk (DECIDED — ruling 3)

`$KB_CLI_PROFILE` → an EDN map, read through the **existing** config reader
`knowledgebase.store.config/read-config`, which already implements
the repo idiom *inline EDN when the value starts with `{`, otherwise a path to an EDN file*, and
already throws loudly on an unreadable path, invalid EDN, or a non-map. Reusing it means the CLI
inherits the repo's one config grammar instead of inventing a second.

```clojure
;; $KB_CLI_PROFILE — the CLI's own file, NOT the server's principals file
{:principal     "ada"                 ; a configured principal id
 :on-behalf-of  "-"                   ; "-" for an operator; the operator id for an agent
 :key-file      "/home/ada/.config/cosmos/ada.ed25519"
 :transport     :stdio}               ; committed into the signature (`mcp/transport-mismatch`, checked in `mcp/effective-actor`)
```

Three things this must get right, each grounded:

1. **The key file is a NEW adapter.** **Nothing in this tree reads a private key today** — a
   search for `PrivateKey`/`PKCS8`/`private-key` over `src/ docs/ scripts/ usertest/` finds only
   the parameter name in `identity.clj:400-409` and one doc row
   (`docs/research/identity-model.md:572`). `public-key` (`identity.clj:217-232`) reconstructs a
   *public* key from SPKI; there is no counterpart. The reader belongs in a small adapter (e.g.
   `knowledgebase.store.operator-key`) so that `transport/cosmoscli.clj` stays inside the
   architecture rule (§2.3), and so that key loading is testable without a CLI.
2. **The server's file must not be reused as a keyring.** `KB_PRINCIPALS_EDN` holds **public keys
   only** — `store/principals.clj:31-35`: *"Only PUBLIC keys belong here … The server never holds
   a private key: it only verifies."* A CLI that read its private key out of the server's
   principals file would be a category error and a leak waiting to happen.
3. **A group/world-readable key file is REFUSED by default, and `--allow-loose-key-file` is the
   explicit escape** (DECIDED, §11 Q3). `SECURITY.md:67-69` already states the requirement
   ("kept out of group-writable paths") and nothing enforces it; the CLI is the first place it
   *can* be enforced, so it is. Read the POSIX mode, refuse `g+r`/`o+r` with a typed cause
   **naming the mode it saw**, and let the flag through where the deployment genuinely needs it
   (a container mounting a secret at `0644`) — because a tool that simply refuses there gets
   worked around worse than one that has an explicit, auditable escape.

**The signer's algorithm is no longer a gap — it landed in `d8a5993`.** An earlier revision of
this section recorded that `identity/sign-request` hardcoded `(Signature/getInstance "Ed25519")`
and could not sign for an `ed448` principal. That is fixed: `sign-request`
(`identity.clj:400-409`) now resolves the algorithm from the KEY itself
(`(Signature/getInstance (private-key-alg private-key))`), `private-key-alg` (`:161-179`) reads
the curve from `EdECPrivateKey.getParams()` (because this JDK reports only the family `EdDSA`
from `getAlgorithm`), and `supported-algs` (`:109-115`) is now **DERIVED from** the single
`signature-algs` mapping (`:91-107`) rather than hand-kept beside it — the drift the docstring
names was a real silent failure (`:bad-signature` instead of `:unsupported-alg`). Consequence
for §3: **the CLI can act as any configured principal, `ed25519` or `ed448`, and refuses an
unaccepted key loudly.** The key-file adapter of item 1 should reuse `private-key-alg`'s
`getAlgorithm`-vs-curve handling rather than re-deriving it `[INFERENCE]` — it is private
(`defn-`), so either it is made public or the adapter repeats two lines.

---

## 4. The shared enforcement core (DECIDED — ruling 6: a GATE, not a nicety)

The "new surface" ruling only stays honest if the new surface does not become a second
implementation of the gate. This section is that argument, with the measured consequence.

### 4.1 Surface-neutral vs surface-specific in `mcp.clj`

Symbol names, not ranges (see the citation note; `mcp.clj` is 2,844 lines now).

**Surface-NEUTRAL — a second surface must SHARE these, never copy:**

| Concern | Symbols in `mcp.clj` | Why neutral |
|---|---|---|
| Envelope + actor derivation (P1) | `strip-envelope`, `fresh-seen`, `record-nonce!`, `transport-mismatch`, `envelope->request`, `effective-actor` | pure functions of `(state-ref, tool-name, arguments)`; only the nonce write mutates state |
| The verb axis | `mutating-call?` | it *is* the `:read`/`:write` classification (`SECURITY.md:148-153`) |
| The authority decisions (P2) | `authority-gate`, `grant-admission-refusal` | they decide; they do not read the artifact (see §4.2) |
| **The author rule (P1, landed `a702b3a`)** | **`author-slot`, `claimed-name`, `attribute-author`** | **the last identity rule this repo added: with a verified principal, `:demiourgos` is DERIVED or a contradiction is refused `:demiourgos-mismatch`. A second surface that reimplemented the gate WITHOUT this would re-open the hole the rule closes** |
| The write→op relation + authority-filing addresses | `write-tool->op`, `write-subjects`, `ledger-row` | the relation and the record addresses |
| Durability/session discipline | `persist-sidecar!`, `persist-cosmos!`, `flush-pending!`, `start-flusher!`, `maybe-start-flusher!`, `maybe-start-embedder!`, `refresh-artifact!`, `materialize-subjects`, `replay-row`, `durable-cosmos`, `call-write-tool`, `call-persist-tool` | §5 |
| Response caps | `bounded-arguments`, `*max-fill-per-call*` (250) | product policy, not framing |
| Rich read paths (index, vectors, ANN, koine resolve, metadata windows, koine link pre-resolution, share guard, the composed `kb_ask`) | `ensure-vectors!`, `ensure-ann!`, `ensure-index!`, `metadata-mode?`, `call-search-tool`, `normalize-hits`, `call-ask-tool`, `call-similar-tool`, `call-embed-tool`, `call-resolve-tool`, `materialize-window!`, `resolve-koine-link-arguments`, `guard-share!` | the CLI needs search/lookup/similar/ask/resolve too (and B3's leg rule depends on the reply shapes these produce) |
| Boot wiring | `store-for-path`, `build-state` | both surfaces boot identically except `:transport` |

**Surface-SPECIFIC — stays in each adapter:** the JSON-RPC framing (`protocol-version`,
`rpc-error`, `rpc-result`, `rpc-handle`, `handle-line`); the MCP response shape (`tool-response`,
`structured-content`); the tool catalogue and its schemas (**`tools`, `tool-names` — 28 names in
the tree today, 27 under the §11a collapse**); the stdio plumbing (`-main`). `served-grants` is
specific too, for the reason §4.2 gives.

### 4.2 The extraction

Two refinements to §4.1's table, both found while scoping the plan.

**(a) `served-grants` is NOT neutral and must stay in the adapter.** It reads what the server
serves — and in `KB_ENFILADE=metadata` that means materializing the spine's metas through
`store.metadata` (`md/window-cosmos`/`md/leaf-meta`), which is I/O, so it cannot live in a pure
core namespace. The split is: **the DECISIONS are pure; the ARTIFACT READ stays in the surface**
(and later in the session adapter for the CLI). Concretely, `knowledgebase.authority` takes the
grants (and the actor, the seen-set, the window, the transport, the known-tool set) as
**values**; the surface supplies them. That also makes the core testable without a state-ref.

**(b) The author rule is part of the extraction — this is a security property, not tidiness.**
`attribute-author` (`mcp.clj:2300` as of 2,844) landed in `a702b3a`, *after* this design was
drafted: with principals configured, an author claim that contradicts the verified principal is
refused `:demiourgos-mismatch`, and a write with no author supplied is **derived** from the
principal that signed. A CLI that went through a re-implemented gate without this rule would be
a second surface **bypassing the last identity rule this repo added** — exactly the duplication
the extraction exists to prevent. So `author-slot`, `claimed-name` and `attribute-author` move
into `knowledgebase.authority` (pure: `{:principals :actor :tool-name :arguments}` in, plain
`{:arguments a'}` or `{:refusal cause}` out), and only the state-ref read of `:principals` stays
in the wrapper. This also settles the design's own §9 row 12: the CLI needs no `--as` guesswork —
under Fork B the author is **derived**, and `--as` at most asserts what the signature already says.

The obstacle is not the functions — it is the **return shape**: every refusal in the neutral
range returns a `tool-response` map, i.e. MCP framing is currently baked into
the enforcement core. The extraction is therefore:

- **`knowledgebase.authority`** — NEW, **PURE** (`identity`, `grant`, `koine`, `topos` only, no
  I/O): the P1 block (`strip-envelope`, `fresh-seen`, `record-nonce!`, `transport-mismatch`,
  `envelope->request`, `effective-actor`), `mutating-call?`, the P2 decisions (`authority-gate`,
  `grant-admission-refusal`) and the author rule (`author-slot`, `claimed-name`,
  `attribute-author`), plus `write-tool->op`. The nonce `seen` handling becomes a value transform
  rather than a `swap!`; every return becomes **plain** `{:status :ok/:error :cause …}` or a bare
  cause map. It belongs in the **core**, not an adapter, because `docs/ARCHITECTURE.md:32-35`
  wants business logic there and this is business logic (who may do what). ≈250 lines
  `[INFERENCE]`.
- **`knowledgebase.store.session`** — NEW, an **adapter** (it owns the store, WAL/CAS, sidecar and
  the background flusher): `persist-sidecar!`, `refresh-artifact!`, `persist-cosmos!`,
  `flush-pending!`, `start-flusher!`, `maybe-start-flusher!`, `maybe-start-embedder!`,
  `write-subjects`, `ledger-row`, `materialize-subjects`, `replay-row`, `durable-cosmos`,
  `call-write-tool`, `call-persist-tool`. Exposes `apply-write!` / `barrier!` / `start-workers!` /
  `flush-pending!`. ≈420 lines `[INFERENCE]`.
- **Stays in `mcp.clj`:** framing, the catalogue, the read-tool projections, `served-grants`,
  `-main`.
- **The wrapper preserves the framed shape**, so the gate-touching tests of
  `test/knowledgebase/mcp_test.clj` (`_kb_request`, `sign-request`, `:unauthenticated`,
  `:not-granted`, `transport-mismatch`, `:not-an-operator`, `:demiourgos-mismatch`) stay
  meaningful unchanged. That is the cheap, reviewable way to do this move — and the plan makes it
  **falsifiable** rather than asserted: a golden before/after capture of one read and one write
  response (§A of the plan).

The precedent that this is enough: **`transport/http.clj` (308 lines)** invokes exactly four
shared functions from `mcp.clj` — `build-state {:transport :http}` (`transport/http.clj:291`),
`maybe-start-flusher!` (`:295`), `maybe-start-embedder!` (`:296`), `flush-pending!` (`:299`) —
and inherits the full gate, the durability discipline and the read paths for free. **That is why
those four stay as `mcp/`-namespaced entry points even after the extraction** (see the plan,
amendment 8).

### 4.3 What breaks if the CLI calls `demiourgia` on its own (the reason this is a gate)

A CLI wiring `demiourgia/handle` + `store/save!` directly — the obvious first implementation —
silently loses, in this order: **P1 identity** (`effective-actor`), **P2 authority**
(`authority-gate`), **the author rule** (`attribute-author`), the `if-match`/version check and the
**CAS/WAL/snapshot branch order** (`call-write-tool`), the **`:authority` chain** filing
(`grant/record-authority`, `grant.clj:333-345`), the **cosmos+sidecar one barrier**
(`call-persist-tool`), the **metadata-mode promotion** (in `call-write-tool`), the **koine
link pre-resolution and trust gate** (`resolve-koine-link-arguments`), the **share guard**
(`guard-share!`), and the **response caps** (`bounded-arguments`). And, worse than any of those,
it fails at the *first* boot:

**Measured.** Restoring the production cosmos with only `store` + `store.edn` + `dispatch`
loaded and then calling `store/verify-cosmos!` **throws**:

```
digest mismatch at 04997eec…: stored address does not match the content address 35f8dba1…
```

The piece is `:kind :url`, whose `topos-of` recipe lives in `knowledgebase.types.url`; a process
that never loads `knowledgebase.demiourgia` never registers it. Requiring `demiourgia` first
makes the same call pass (955 ms). This is exactly the executable form of the BOOT rule at
`architecture_test.clj:92-127`, and it means **a hand-rolled boot does not merely skip a
convention — it fails verification on real data, looking exactly like corruption.**

### 4.4 Sequencing (binding)

1. The P2 grant slice has landed, including the minting rule (`d8a5993`, "identity: minting a
   grant requires an OPERATOR — and the signer uses the key's algorithm"); verified in §3.4.
   **The author rule (`a702b3a`) landed after this design was drafted and is part of the
   extraction (§4.2b).**
2. Extract `knowledgebase.authority` — behaviour-identical, shape-preserving wrapper, mcp tests
   untouched. **"Behaviour-identical" is falsifiable, not asserted:** the plan requires the
   failing-test SET at a named commit plus a golden before/after capture of one read and one
   write response, because the suite is red and moving (several surfaces are mid-edit) and a
   count would prove nothing.
3. Extract `knowledgebase.store.session`, same discipline.
4. **Only then** the CLI's write verbs. Read-only verbs could precede the extraction, but the
   sequencing above is cheaper than doing the cutover twice, and the CLI's *first* useful verb
   set (§7.1) is mostly read/admin. **The plan carries an interlock for this**: the four moving
   surfaces (the actor map, the gate, the write branches, the retrieval reply shapes) must be
   re-read immediately before A1, because another workstream holds them right now.

---

## 5. Durability

A second surface must not invent a second durability story. What exists, and where:

| Piece | Where |
|---|---|
| Store selection from the `KB_COSMOS` shape (+ `KB_BACKEND`) | `store-for-path` |
| WAL/CAS wrapping, generation source and adoption | inside `build-state`: `wal?`, `cas?`, `metadata?`, `gen-source`, the store wrapper, and the boot-integrity call `store/verify-cosmos!` |
| Per-write discipline (if-match → CAS → WAL → eager → defer) | `call-write-tool` |
| The explicit barrier (cosmos **and** sidecar, one act) | `call-persist-tool`, `persist-sidecar!` |
| Flusher / debounce / shutdown hook | `flush-pending!`, `start-flusher!`, `maybe-start-flusher!`, `maybe-start-embedder!`; hooks in `mcp/-main` and `transport/http.clj:295-300` |
| Store primitives, already public | `store.clj` (`save!`/`restore`, `verify-cosmos!`), `store/journal.clj`, `store/cas.clj`, `store/atomic` (`replace-file!`) |
| The serving artifact kept in step | `refresh-artifact!` |

**Seven things the CLI must share or silently lose** (all §4.3 items, restated where a second
surface is most likely to diverge): the `if-match`/`:version` check; the CAS/WAL/snapshot branch
order; the `:authority` filing *before* persistence; the `ledger-row` shape **including** the
chain (its own comment records that omitting it was a real bug — a
granted write came back from a restart with no chain); the cosmos+sidecar **one barrier**; the
debounced-flusher contract (`:persisted false` + a background drain + a shutdown hook); and
metadata-mode promotion.

**The decision (ruling 5): always verify at boot, with `--no-verify` as a loud opt-out for bulk
runs only.** Verify is `store/verify-cosmos!` (`store.clj:24-55`) — it re-derives every piece's
address from the single `dispatch/topos-of` oracle and throws on the first mismatch, and its
docstring states the principle: *"bytes that come back from durable storage are checked here —
before any reader serves them."* Cost is real (§10), but a store-integrity check that the
operator can silently skip is not an integrity check. `--no-verify` prints the count of pieces
NOT verified and the reason, so the output says what it is.

---

## 6. Packaging and entry point (DECIDED — ruling 5)

**`bin/cosmos` + the `:cosmoscli` alias.** The wrapper is the only shell code, modelled on the
one existing precedent, `scripts/clojure-mcp-start.sh` — PATH fix-up, `cd` to the repo root,
`exec clojure`:

```bash
#!/usr/bin/env bash
set -euo pipefail
export PATH="$HOME/tools/clojure/bin:$PATH"   # the CLI is NOT on default PATH (AGENTS.md:125-126)
cd "$(dirname "${BASH_SOURCE[0]}")/.."
exec clojure -M:cosmoscli "$@"
```

**HISTORICAL — do not copy this snippet.** It is the launcher AS PROPOSED (`5f689a4`). The shipped
wrappers (`bin/cosmos`, `scripts/clojure-mcp-start.sh`) no longer prepend `$HOME/tools/clojure/bin`
at all: they source `scripts/clojure-path.sh`, which resolves `KB_CLOJURE_BIN` → an existing `PATH`
entry → `$HOME/tools/clojure/bin` → the **invoking account's** home read from the passwd database,
because a rig seat's `$HOME` is not the operator's (`9e8561a`; `docs/cosmoscli.md`). Copy the
shipped file, never this text.

Why not the alternatives:

- **A wrapper over the jar is not viable as built.** `clojure -T:build jar` (`build.clj:22-38`)
  copies `src/clojure` into a staging dir, writes a POM and jars it: **no AOT, no `:main`, no
  uberjar, no `Main-Class`** — and `deps.edn` has no top-level `:main` (only `:main-opts` inside
  aliases, `deps.edn:33,36,38,42`). `java -jar` cannot start it; a jar-based launcher would need
  `clojure -Sdeps` plus network resolution, strictly worse than the alias.
- **Graal/native is a separate project.** No `native-image` config, no reflection config, no
  mention anywhere in the tree; and the runtime pulls ONNX Runtime natives (`deps.edn:24-30`)
  plus `com.sun.net.httpserver`. Startup would drop from ~1.5 s to tens of ms — a real win —
  but it is not this slice. `[INFERENCE]` a spike would price it.
- **`scripts/` is not on the classpath** and is deliberately so — stated verbatim in
  `scripts/anagnosis_ingest.clj:1`, `scripts/dokimasia_beir.clj:2`, `scripts/kb_ask.clj:19-20`
  and `AGENTS.md:115-116`. Only the launcher may live there.

`command -v cosmos` and `command -v kb` both returned nothing on this machine, so the name is
free locally. `[INFERENCE]` not checked against other machines or packaging channels.

---

## 7. The verb surface

### 7.1 v1 — glue only (DECIDED — ruling 8)

Each v1 verb fronts something that already exists. This is deliberate: the CLI's first release is
a *different way to reach the product*, not a new product.

> **The verb surface SHIPPED, and this table is the design's intent — not the contract.** The
> authoritative list of verbs, their flags and their exit codes is `cosmos --help` and the
> `cosmos` skill (`.omp/skills/cosmos/SKILL.md`); both are asserted against the code by
> `test/knowledgebase/skill_surface_test.clj` (verbs from the CLI's own registry, flags per verb
> from `usage-text()`, exit codes from its mappers — mutations of either side fail it). This table
> is kept for the design's *reasoning* (which v1 verb fronts which layer, and the evidence for
> it); a second copy of the flag-and-code facts rots, and this one already lagged the
> implementation once.

**Which layer each verb fronts** — design content no test can assert, and the reason to read this
section. (`<q>`, `<topos>`: the verb takes one argument in that position.)

| Verb | Fronts (as shipped) | Evidence |
|---|---|---|
| `cosmos ask <q>` | **the `kb_ask` TOOL** — ranked hits WITH attribution in one call, plus the leg report (§7.1a). *(The design originally said "`kb_search` + the citation crawl"; the shipped verb is better and simpler — see §7.1b.)* | `mcp/call-ask-tool`, `mcp/normalize-hits`; the leg rule at `docs/research/lexical-policy-measurement.md:91-92` |
| `cosmos search <q>` | the raw `kb_search` with no attribution crawl — the verb that exposes the lexical policy of §7.1a | `mcp/call-search-tool`; `facade.clj:492` |
| `cosmos stats` | `kb_stats` — the `:cosmos.stats` op plus the surface augmentation | `facade.clj:405`; `mcp/call-tool`'s `kb_stats` branch |
| `cosmos page` | `kb_page`; the server caps `n` at 200 | `facade.clj:453`; `mcp/bounded-arguments` |
| `cosmos get <topos>` | `kb_hyle_get` | `facade.clj:371` |
| `cosmos cite <topos>` | `kb_cite` | `facade.clj:566` |
| `cosmos render <topos>` | `kb_syntagma_render`; the render is **bounded** and a member that did not expand carries `:render-omitted`. Bounds and their defaults: the skill | `facade.clj:476` |
| `cosmos resolve <ref>` | **the `kb_resolve` TOOL** — the koine report at bare topoi, plus `--materialize`, the one content write (a WRITE for `authority/mutating-call?`, so the gate decides it). Added 2026-10-18; `budgets` stays MCP-only | `mcp/call-resolve-tool`; `authority/mutating-call?`; `koine/resolve` |
| `cosmos verify` | the boot-boundary integrity check, standalone (`store/verify-cosmos!`) | `store.clj:24-55` |
| `cosmos persist` | **the only GATE-EXEMPT mutating verb**: the barrier over cosmos AND the derived sidecar | `store.session/barrier!`, `store.clj:19-21` |
| `cosmos generation` | the store's commit generation | `store/cas.clj:25-27`, `:76` |
| `cosmos config show` | what the server would serve: public principals (kind/key-id, never key material), koine registry keys and trust, the transport, and the acting profile | `store/koine.clj:101`, `:110`; `store/principals.clj:39-45` |
| `cosmos serve` | the server — **a replacing CHILD, not an `exec`** (DECIDED, §11 Q4 — read the wording there) | `transport/http.clj`; `mcp/-main` |

**What the flags in this table used to say, and why they are gone:** the cells named each verb's
flags and the prose below restated the global ones. Those are exactly the facts
`skill_surface_test.clj` now asserts in both directions (a flag the code accepts that the skill
does not document, and a flag the skill invents), so a third copy in the design could only rot —
and did: the guard's first run caught the skill's `ask` row missing `--limit`/`--model`, which a
copy here would have missed too. **Two flag facts stay, because they are design-level rather than
inventory:** `search` is where the lexical policy is exposed (§7.1a), and the exit-code *classes*
exist so that "degraded" and "refused" are distinguishable from "failed" (§8 item 3).

**A design constraint discovered by the dogfood consult (§13, finding F5):** `cosmos ask` must
report *why* a lexical query found nothing — shipped: a zero-hit lexical ask prints a **per-term
diagnostic** (one `kb_search {limit 1}` probe per word) and suggests `--mode semantic`, and an
empty or degraded answer is still **exit 0** because degraded is not failed.

### 7.1a Which leg answers `cosmos ask` (DECIDED — §11 Q5)

**Semantic when a bundled model resolves; lexical otherwise; and the leg that answered is always
printed.** The decision and its reason are §11 Q5; what matters for the implementation:

- **Detection is a probe, not a guess.** Ask the state what it serves (`kb_stats` `:models`,
  `mcp/call-tool`'s `kb_stats` branch, whose entries carry `:labels [:bundled :onnxruntime]` for an in-process
  model) and pick semantic when such an entry resolves. **No env var, no network probe**: the
  bundled backend needs neither (`9aa5ad8`), and the ONNX default is `KB_EMBED_ONNX_MODEL_DIR`-free.
- **Degradation is reported, never silent** — the product already flags `:degraded`
  (`docs/DOGFOOD.md:273`), and the CLI's human report and `--edn` output both carry the leg
  (`lexical` / `semantic` / `hybrid` / `degraded`) so a script can branch on it.
- **The lexical policy stays opt-in** (`lexical_policy` = `and` (default) | `or` | `bm25`) and is
  *not* the lever this decision pulls: on both corpora semantic beats every lexical variant
  (§11 Q5's numbers). The CLI exposes it **on `search`** for the reader who knows their regime,
  without changing any default — the flag spelling and `ask`'s flag set are the skill's (§7.1's
  note).
- **When semantic is selected and the model cannot be resolved at all**, the CLI says which
  substitution it made and exits per §8's table (degraded ≠ failure).

### 7.1b What the shipped drop changed in this design's expectations

Corrections of *this document*, not decisions — the inventory facts (each verb's flags, the
global flag set, the exit-code table) are the skill's and the guard's (§7.1's note), so they are
**pointed at rather than copied**:

- **Thirteen verbs; NO AUTHORING verbs — the scope claim, not an inventory.** One content write
  exists and it is a GATED one: `resolve --materialize` ADMITS a resolved window through
  `kb_resolve` — a tool call through `mcp/handle-line`, refused at exit 3 when the gate says no —
  while report-only `resolve` stays a read. `persist` is the durability barrier, gate-exempt in
  ROUTE only (it flushes state that was already authorized when it was written).
  `admit`/`link`/`fork`/`transclude` are **not in this drop** (the shared core landed; the verbs
  did not), and `model add`/`compact` remain a separate arc (§7.2). Consequently **§11a's
  `transclude` is not in this drop** — the collapse still governs the shape of the verb when it
  arrives (one verb, extent or whole piece), which is exactly why the design fixes the *shape*
  now.
- **`ask` reaches the `kb_ask` TOOL, not a composition of `kb_search` + a citation crawl** — a
  layer-mapping correction (§7.1), because the design had drawn that verb's plumbing itself. The
  practical difference: one call, attribution included, and the mode it is given is the leg that
  answers (§7.1a).
- **The identity selection is `--profile VALUE` or `$KB_CLI_PROFILE`, and `--as PRINCIPAL`
  overrides only `:principal` and REQUIRES a profile** (without one: usage error, exit 2). Point
  at source for the mechanics; what belongs here is the **security** sentence: *a profile's
  `:kind` is echoed in the report but is NOT identity* — the gate checks the server's
  `KB_PRINCIPALS_EDN`, so editing your own profile cannot make you an operator. Under Fork B the
  author is **derived from the verified principal** (§9 row 12), which is why `--as` is an
  assertion rather than a way to invent one.
- **The cosmos selection is `--cosmos PATH` or `$KB_COSMOS`, the flag wins, and neither is a
  usage error (exit 2)** — recorded here only because "which store did that write?" is a
  durability question when a shell has both set `[INFERENCE]`; the flag/vocabulary contract is
  the skill's.
- **The exit codes are fixed at 0/1/2/3/4** — asserted by the guard, and the *classes* are the
  design's (§8 item 3).

### 7.2 A separate arc (DECIDED — ruling 8)

Two needs are genuinely new features, not glue, and must not be smuggled into v1:

- **`cosmos model add <uri>`** — provisioning/pinning an embedding model: fetch, digest, write
  the policy file, update config. Nothing exists: the ONNX backend *assumes* the model directory
  and merely *verifies* it (`KB_EMBED_ONNX_MODEL_DIR` and the digest env vars, `docs/MCP.md:180-190`;
  `knowledgebase.transport.ort`). A network-fetching verb with a digest policy is a feature with
  its own spec.
- **`cosmos compact`** — checkpoint + ledger truncate as one crash-safe act. Primitives exist
  (`journal-truncate-through!` `store/journal.clj:33-36`, `journal-tail` `:30`), and today the
  only caller is the WAL auto-checkpoint policy (in `mcp/call-write-tool`). The *operation* does not
  exist.

### 7.3 Verb → layer mapping (the reference the CLI plans against)

**Written against the COLLAPSED catalogue (§11a): 27 tools, with `kb_span` folded into
`kb_transclude`.** In the tree at the time of writing the names number 28 (`kb_ask` has landed;
`kb_span` has not yet been removed), so a reader wiring the plan before that workstream lands is
reading a catalogue that no longer matches this table.

Catalogue `mcp/tools`; `mcp/tool->op`; `mcp/write-tool->op`.

**Pure facade reads (11):** `kb_hyle_get`→`:hyle.get` `facade.clj:371`;
`kb_links_from`→`:379`; `kb_links_backlinks`→`:385`; `kb_spans`→`:389`;
`kb_by_author`→`:398`; `kb_ekdosis_alternatives`→`:423`; `kb_ekdosis_lineage`→`:432`;
`kb_methexis_resolve`→`:442`; `kb_page`→`:453`; `kb_syntagma_render`→`:476`;
`kb_cite`→`:syntagma.cite` `facade.clj:566`.

**Hybrid reads, facade scoring + surface-supplied derived data (3):** `kb_search` (`mcp/call-search-tool` + `ensure-index!`, `ensure-vectors!`, `ensure-ann!`) → `:hyle.search`
`facade.clj:492`; `kb_similar` (`mcp/call-similar-tool`) → `:hyle.similar` `facade.clj:541`;
`kb_lookup` (`mcp/call-tool`) → `:hyle.lookup` `facade.clj:565`.

**Facade op + heavy augmentation (1):** `kb_stats` (`mcp/call-tool`) → `:cosmos.stats`
`facade.clj:405`, adding `:version`, `:models`, vector coverage and enfilade counters.

**Surface-local, no facade/demiourgia equivalent (4):** `kb_persist` (`call-persist-tool`), `kb_embed`
(`call-embed-tool`), `kb_resolve` (`call-resolve-tool`), and **`kb_ask`** (`call-ask-tool`)
— `kb_search` plus document attribution in one call (`AGENTS.md`, the 28th-tool note), which is
the MCP-side twin of this CLI's `cosmos ask`.

**Pure demiourgia writes (8 after the collapse):** `kb_admit`→`admit-hyle`
`demiourgia.clj:225`; `kb_link`→`tie-syndesmos` `:309` (+ koine pre-resolution
`resolve-koine-link-arguments`); `kb_unlink`→`dissolve-syndesmos` `:346`; `kb_compose`→`compose-syntagma`
`:402`; `kb_fork`→`fork-ekdosis` `:492`; `kb_adopt_latest`→`adopt-ref` `:673`;
**`kb_transclude`→`transclude-methexis` `:800` — the ONE transclusion write, whose `source` is
either a bare topos (the whole piece, the default) or an extent `<ref>@off.len`** (§11a);
`kb_share`→`export-cosmos` `:769`. (`kb_span`→`admit-span` `:368` is the ninth row today and the
one §11a removes — the function stays as an internal address-minting path if anything still needs
it; the *tool* goes.)

**Consequence for the CLI:** the write verbs are the ones that need §4's shared core; the read
verbs need only `facade` + the boot boundary. That is why §4.4's sequencing is affordable — and
why a CLI shipped against `demiourgia` alone would be a *silently* behaviour-poor subset rather
than an obviously broken one. **They also inherit the author rule, which is a constraint on their
design rather than a flag to add — §7.6.**

### 7.4 Naming shape of the command tree

The repo's convention is `docs/GLOSSARY.md:3-6`: *"Concepts specific to this repo use Greek or
Greek-derived words. Generic engineering verbs (`register`, `link`, `build`, `show`, `admit`,
`fork`) stay English; repo-specific *concepts* get their old word back"*; restated `:326-327`
and `docs/ORIENTATION.md:462`. **The tool catalogue already embodies it** — bare English verbs
(`kb_admit`, `kb_link`, `kb_compose`, `kb_fork`, `kb_transclude`, `kb_unlink`, `kb_share`) with
the Greek noun *only* where the bare verb would be ambiguous (`kb_methexis_resolve`,
`kb_syntagma_render`, `kb_ekdosis_lineage`, `kb_hyle_get`).

So: **flat and verb-first**, `cosmos <verb> [<greek-noun>]`. The shipped surface is fifteen
verbs: `ask`, `search`, `stats`, `page`, `get`, `cite`, `render`, `resolve`, `init`, `registry`,
`verify`, `persist`, `generation`, `config show`, `serve`. `resolve`, `init` and `registry`
landed 2026-10-18; `resolve` is a READ unless `--materialize`, which ADMITS the resolved window —
the one content write in the surface, and a gated one (see §7.1b); `persist` is the durability
barrier, gate-exempt in route only. The shape
was chosen so the write verbs do not have to be renamed later — `cosmos admit`, `cosmos link`,
`cosmos fork`, `cosmos transclude` are the spellings §7.3's write rows will take. **They are not
in this drop, and the reason is not the extraction: the shared core LANDED (`499ec1d`) while the
verbs did not** — so do not read "the extraction has landed" as "the write verbs are imminent".
**Rejected: a typed tree (`cosmos hyle admit`)** — it invents a second taxonomy that
the code, the docs table and the tool names all avoid, and it would file `fork` under `ekdosis`
while `compose` sits under `syntagma`, a distinction that belongs to authoring ergonomics, which
ruling (c) put out of scope.

---

### 7.5 The call path — every CLI tool call goes through `mcp/handle-line` (DECIDED)

**DECIDED, in favour of what shipped.** Every tool call the CLI makes is issued through
**`mcp/handle-line`** — the same entry point the stdio server, the HTTP adapter and every driver
use — with the profile's signature attached when a profile is configured
(`transport/cosmoscli.clj`'s `tool-call`), the boot through `mcp/build-state`, and the one
mutating verb through `store.session/barrier!`.

**The earlier scope correction is SUPERSEDED.** It read *"the CLI does NOT go over MCP — it is a
NEW SURFACE … calling the pure layers directly (`knowledgebase.facade` for reads,
`knowledgebase.demiourgia` for writes, plus the `UniverseStore` SPI for durability)"*. That is no
longer the decision, and the reason is the one the plan's own adversarial review put first: **a
second surface that calls the pure layers directly either re-implements the enforcement core or
bypasses it** — precisely the second-implementation hole the extraction existed to prevent. The
review's headline finding was that the author rule (`a702b3a`) had to join the extraction for
exactly this reason; going through `handle-line` goes one step further and removes the
opportunity by construction.

**What the decision buys, stated as the property rather than the mechanism:** the CLI shares the
gate, the response framing **and the author rule** with every other caller, because it *is* a
caller. There is no second wiring to keep in step, and nothing to police when the core changes —
the span/transclude collapse (28 → 27 tools) needed no edit here.

**Its cost, stated honestly:** JSON-RPC framing per call, plus a dependency —
`transport.cosmoscli` now depends on `mcp`. Both are accepted:

| | Cost | Measured / grounded |
|---|---|---|
| Framing | a JSON round trip per tool call | ~0.02 ms for the stdio handler path (`docs/research/mcp-benchmarks.md:114-116`) — immaterial beside a ~3 s boot |
| Boot | the per-command cost is the whole story, and it is the price of machine-readable I/O without a resident server | **3.45 s** boot+verify+`stats` and **3.21 s** with `--no-verify` on a 9,012-piece store, of which only **~0.25 s is verification** (§10) |
| Dependency | `cosmoscli → mcp` is now a real edge in the require graph | named here so it is not implicit; the architecture docs should carry it |

**Consequence for §7.1's older rows:** they said each read "fronts `facade/handle {:op …}`". That
is still the *op* a read resolves to — but it is reached **through `handle-line`**, not by calling
the facade directly, and §7.1's table now says "Fronts (as shipped)" for that reason. The design's
§9 MUST-NOT list is unaffected: nothing about this path creates a privileged route, and §3.6's
"no operator short-circuit" stands unchanged.

---

### 7.6 The write verbs that are NOT in this drop — and the author rule they must obey (DECIDED `a702b3a`)

v1 ships no AUTHORING verb (§7.1b — `resolve --materialize` writes content but carries no author
claim), so **the CLI has no `--author` flag today and nothing to fold operationally**. This paragraph exists because the write verbs *will* arrive, and one rule
about them is already decided — it must not be re-litigated by whoever writes that phase.

**The rule.** `:demiourgos` is **derived from the verified principal**:

| Situation | What happens |
|---|---|
| Principals configured, the write supplies **no** author | it is **attributed to the verified principal** — an unattributed piece stops being possible |
| Principals configured, the write supplies an author **naming** that principal | honoured |
| Principals configured, the write supplies a **contradicting** author | refused `{:demiourgos-mismatch {:op … :claimed … :verified …}}` — naming the claim AND the truth — and nothing lands |
| Principals configured, the write supplies a `:key` | it must equal the verified `:key-id`; the piece must never carry a key (the authority side map records it) |
| **No principals configured** (the dev path) | the claim stands exactly as it did before the rule existed |

**The reason (which is why a flag cannot simply re-enable it).** `:demiourgos` is **not a note
about the piece**: the recipes **digest it** (`normalize-demiourgos`' docstring; the derivation
reads `(:name dm)`), so it is part of what the piece **is**. A caller-supplied author is therefore
a caller choosing **an address** — a piece could be re-minted at a different topos simply by
claiming a different author, and the audit trail the rule exists to protect (`document-content-
relations.md` §11: the four generic labels and the unattributed spans/participations that
motivated it) would be a claim rather than a record. The mechanism is `authority/author-slot` +
`claimed-name` + `attribute-author`, wired at the one choke point (`mcp.clj`'s `attribute-author`
wrapper, called in `call-tool` after the authority gate) — so the CLI gets it **by construction**
for the same reason it gets the rest of the gate: it goes through `handle-line` (§7.5).

**What this means for the write-verb phase — a constraint, not an argument for a flag now:**

- **In a configured deployment the author is the PROFILE's principal.** A write verb must not
  require `--author`, must not default it, and must not invent one: send no author and let the
  gate derive it.
- **If a flag exists, it names an author only where no principals are configured** (the dev
  path) and is refused when it contradicts the profile — which is what
  `:demiourgos-mismatch` already does, so the flag needs no new logic and no new cause.
- **`--as` is not that flag.** It overrides which *principal* the CLI signs as (§7.1b); the
  author follows from the signature, never from the verb's arguments.
- **The piece's shape is unchanged, so no address moves** — this is a rule about *where the name
  comes from*, not a change to the identity recipe. A store written before the rule still
  verifies, and a CLI write is not a migration.

**Note for whoever picks this up: nothing here is `[INFERENCE]`** — the rule is shipped
(`a702b3a`) and asserted (the plan's extraction task carries its own test, including the dev-path
and no-author-slot branches). The only judgement in this paragraph is the *naming* advice for a
flag that does not exist yet.

---

## 8. Machine-readable I/O (the non-negotiable property)

Human by default, machine on request — the shape `scripts/kb_ask.clj` already ships and
`docs/DOGFOOD.md` already relies on:

1. **`--edn` / `--json`** emit one document on stdout, nothing else. The exemplar is
   `scripts/kb_ask.clj`'s `--edn` output (`--edn` prints `{:question :cosmos :stats :mode :hits
   [{:topos :score :kind :title :snippet :citations}]}`), and `docs/DOGFOOD.md:28-29` shows the
   flag being used for exactly this purpose.
2. **A human report on stdout, diagnostics on stderr.** The repo already has the rule for the
   stdio server — *"The stdio server's **stdout is protocol-only** (JSON-RPC), so nothing
   diagnostic may be printed there"* (`docs/ARCHITECTURE.md:252-253`) — and the CLI inherits it
   in spirit: with `--edn`, stdout is data.
3. **Meaningful exit codes — FIXED (no longer a proposal).** The precedent was `kb_ask`'s
   contract (*"0 answer produced (even when the semantic leg is degraded), 1 the question could
   not be answered, 2 usage error"*, `scripts/kb_ask.clj`'s usage docstring); the shipped `cosmos` fixes the
   generalised table and documents it in `cosmos --help`:
   **0** ok — **including a degraded or zero-hit answer** (the flags ride the document);
   **1** the operation failed; **2** usage — a bad or unknown flag, no verb, no cosmos given,
   **every profile or key-file cause**, `--as` with no profile, an unknown verb;
   **3** refused by the gate (`:unauthenticated`, `:unverified-request`, `:not-granted`,
   `:not-an-operator`, `:demiourgos-mismatch`); **4** a store or integrity refusal — an
   **unverifiable or malformed store, a corrupted stored address, a `:derived`-data refusal, a
   `:store-boot` failure**. **The boundary is between two code paths, not between two kinds of
   bad input**: `exit-for-payload` maps a tool-refusal *payload* to 1 (only the five gate causes
   make 3), so **a caller-supplied bad topos refuses as an operation failure, exit 1**;
   `exit-for-exception` raises **4** for an exception carrying `:topos` / `:unverifiable` /
   `:derived` or the `:store-boot` cause — the store/integrity class, which is the opposite of a
   caller typo. **Both halves are asserted against the code by the guard**
   (`cli-skill-exit-codes-match-the-mappers`: the documented set is exactly `#{0 1 2 3 4}`, the
   exit-3 row names exactly the code's gate causes, and the 1-vs-4 boundary is probed by calling
   the mappers) — so this paragraph and the skill cannot drift apart, and **the code wins if they
   ever do**. This wording was corrected twice, once here and once in the skill (`ef2a260`),
   after the first version would have told a script author the wrong code for
   `cosmos get <typo>`.
   The rule the design argued for is what shipped: **degraded is not failed and refused is not
   failed**, so a script can tell "you may not" from "it did not work" — and a refusal is never
   retried.
4. **Degradation is never silent.** The product already flags `:degraded`/`:indexing`/
   `:skipped`; the CLI must surface them (`docs/DOGFOOD.md:273` records the shipped
   `:degraded` behaviour, and §13 shows the same flag in action when the embedding backend is
   down). Shipped: the flags are reported, and a **zero-hit lexical `ask`** additionally prints
   the per-term diagnostic.

---

## 9. The MUST-NOT list — *"everything that doesn't break the system or violate key principles"*

Derived from the repo's invariants, not invented. Each row names where the principle is stated
or enforced, and what the CLI would have to do to violate it.

| # | Principle | Violated by |
|---|---|---|
| 1 | Writes go through the validated write surface; collisions and dangling refs are errors, never overwrites (`demiourgia.clj:819-854`, `docs/ORIENTATION.md:149`) | calling `cosmos/admit` (`cosmos.clj:27`) directly — it accepts a caller-supplied topos and verifies nothing — or merging cosmos values by hand. `grant/imported-grant` (`grant.clj:173-191`) refuses imported grants for exactly this reason: a peer's bytes must not mint a verb for our principals |
| 2 | P1 identity is not bypassed (`mcp/effective-actor`) | writing without a verified envelope once principals are configured. Under Fork B this binds the CLI itself: the observed refusal is `{:unauthenticated {:op …}}` |
| 3 | P2 authority is not bypassed (`mcp/authority-gate`) | any mutating act while a grant is in force without a grant naming the actor; the classification is one function (`mutating-call?` `:1989-2005`), evaluated per call and never cached |
| 4 | Authority records are never caller-forgeable (`grant/check-admission` `grant.clj:151-172`; `record-authority` `:333-345`) | accepting `:authority`/`:actor` from arguments. Today `authority` is a parameter of the *gate* (`call-tool` `mcp/call-tool` → `call-write-tool` `[state-ref name op arguments authority]` at `:1459`), never of a request |
| 5 | Content addressing holds; derived data stays out of digests (`AGENTS.md:140-160`) | putting vectors/ANN/zetesis into a piece, or adding a `:kind` whose recipe includes derived fields (`topos.clj:19`; `dispatch/topos-of` is the single oracle) |
| 6 | Disclosure and trust axes hold (`koine.clj:117-140`; `store/koine.clj:30-36`) | pre-resolving a global ref itself and linking it, skipping the `:link` tier; or reading a peer's cosmos file to dodge `:policy`. `:not-granted` ≠ `:insufficient-trust` by design (`docs/MCP.md:64`) |
| 7 | Store integrity at the boundaries (`store.clj:24-55`; `store/atomic/replace-file!`; `store/cas.clj:25-33`) | `(spit path (pr-str kosmos))`; serving without `verify-cosmos!` (the measured §4.3 failure); appending to the ledger without the generation check |
| 8 | Architecture rules (`architecture_test.clj:20-44`, `:46-85`, `:92-127`) | file/socket I/O outside `store/`, `facade/`, `transport/`; a require cycle; a `:kind` recipe not loaded by `demiourgia`. Note the *rule* is broader than the detector (§2.3) |
| 9 | **D1 — no vector and no payload crosses a cosmos boundary** (`koine/ranking.clj:5-8`; `docs/ORIENTATION.md:140`; `docs/MCP.md:157`) | an operator verb like "sync a peer's vectors" or "rebuild a peer's ANN from ours" |
| 10 | Authority-minting is operator-only (`grant/minting-refusal` `grant.clj:297-331`) | a CLI that mints or forks a grant while its active profile is an agent; the correct answer is the `:not-an-operator` refusal, never a workaround |
| 11 | **No privileged path inside the gate** (§3.6) | adding an operator short-circuit to `effective-actor`/`authority-gate` "for the CLI's convenience" |
| 12 | **Attribution is per agent, and with a verified principal the author is DERIVED** (`AGENTS.md` §"Attribution is PER AGENT, and the author is REQUIRED"; the rule LANDED `a702b3a` as `mcp/attribute-author`) | a write verb that defaults `:demiourgos` to a generic label, or that lets a caller claim an author contradicting the verified principal. The rule: with principals configured, **no author supplied ⇒ derived from the signer**; an author supplied **must name** that principal, else `:demiourgos-mismatch` (and a supplied `:key` must match the verified `:key-id`). The drivers' own rule is that a generic label is *"a DEFECT in the trail"* and they **EXIT 2** on a missing author. **Consequence for the CLI: it does not need `--as` to invent an author — under Fork B the signature already answers, so `--as` is at most an assertion the gate will check. The full consequence for the write verbs that have not shipped is §7.6.** |

---

## 10. Costs and measurements

Measured on this workstation (5 concurrent agent workstreams; contention is visible in the
`user` ≫ `real` columns and is called out where it matters):

| Measurement | Result |
|---|---|
| Bare Clojure start (`clojure -M -e '(println :ok)'`) | 0.28 s wall |
| `(require 'knowledgebase.mcp)` | 1.56 s wall |
| EDN `store/restore`, 11,359 hyle (13.3 MB) | 307 ms |
| `store/verify-cosmos!`, same cosmos, boot boundary loaded | 955 ms cold / 800 ms warm |
| `store/verify-cosmos!` **without** `demiourgia` loaded | **throws** digest mismatch on a `:url` piece (§4.3) |
| Marginal per-call after boot, via `handle-line` | `kb_page` 4.0 ms; `kb_stats` 29 ms (O(n)); `kb_search` 5 ms warm |
| Documented: stdio handler / HTTP loopback per call | 0.02 ms / ~1.1 ms (`docs/research/mcp-benchmarks.md:114-116`) |
| Documented: EDN restore at 7k/14k/28k | 245 / 486 / 956 ms (`mcp-benchmarks.md:124`) |
| `scripts/kb_ask.clj` end-to-end, 3,449-hyle dogfood cosmos (contended, see below) | 2.8-3.2 s this session (index warm from the sidecar) |
| Documented: same loop on the 4,369-hyle corpus | 935 ms whole run (`docs/DOGFOOD.md:143-150`) |

**The composite per-command cost — MEASURED (this was the open measurement; it is closed).**
Taken on a **9,012-piece store** whose composition is named by `scripts/kb_census.clj`
(**code 54 · epicintel 20 · kb-docs 48 · grants 0**), on a **contended** machine (`user` ≫
`real`):

| Invocation | Wall |
|---|---|
| **boot + verify + `stats`** | **3.45 s** |
| **boot + `stats` with `--no-verify`** | **3.21 s** |

Two things follow, and they are the reason this is now recorded as numbers plus composition
rather than as a constant:

- **Verification costs about a quarter of a second at 9k pieces** (3.45 − 3.21), and it is on by
  default. That is the honest price of "checked at boot": cheap enough that **`--no-verify` is
  not a performance decision at this scale — it is a deliberate act**, which is exactly how §5
  treats it.
- **The rest (~3.2 s) is boot**: JVM start, namespace load, restore, index warm-up. So the
  per-command cost is **~3 s on a contended 9k-piece store**, and the figure must be read with
  its composition and its machine, never as a constant.

**What this means for the design.** A per-invocation CLI pays ~3 s before its first byte of
output here — more than the 935 ms the `kb_ask` script costs on a much smaller (4,369-hyle,
`docs/DOGFOOD.md:143-150`) corpus, on an idle box. So **"boot fresh and verify" (ruling 5) is
defensible because the alternative is untrustworthy data, not because it is cheap**; a
shell-scripting cadence over a large store should expect seconds per command, and a resident path
(option (d)) is the only answer if that ever becomes the bottleneck — which would reopen the
surface question, so it is not taken here. My own earlier contended figures (12.3 s / 13.1 s
`build-state`) were ~4× worse than this measurement and are superseded by it.

---

## 11. The review answers (DECIDED)

The maintainer approved the design and answered all four remaining questions verbatim
("your recommendations are right", 2026-10-16). Recorded as decisions with their reasons.

**Q1 — Where the four `docs/` amendments land. DECIDED: one docs commit, sequenced after the
surface exists. LANDED (2026-10-17) — and one of the four turned out to be unnecessary.** What
shipped first is the **operational** document: `.omp/skills/cosmos/SKILL.md`, written from the
code, plus the term-collision note inside it. The rest landed in the Phase C docs commit:
`docs/GLOSSARY.md`'s Cosmos-row disambiguation and the Pantokrator entry beside **Prosopon**
(§2.2), and **`docs/cosmoscli.md`** — the CLI's own reference, carrying the term-collision note
(command vs value vs `kb_`) beside the verb table, the exit-code table, the profile format and
the `--edn`/`--json` document per verb. What remains unapplied is the `AGENTS.md` convention
rewrite, **handed over rather than applied** (the file has another owner), and the paragraph
below is why nothing is owed there. Two notes on that, so the gap is not mistaken for drift:
- **The convention needs no rewrite — settled by §7.5.** `AGENTS.md`'s Process conventions still
  say *"Every cosmos mutation travels over MCP"* (at line 2931 as of 2026-10-17; the number has
  drifted before — find it by the sentence), and ruling 7 asked for it to become "through the
  validated
  write surface + the durability discipline". Since every CLI **tool call** reaches the gate
  **through `mcp/handle-line`** (§7.5, DECIDED) and the CLI's one content write (`resolve
  --materialize`) is itself such a tool call, the old sentence stays true of everything the
  surface can CONTENT-mutate, and the
  amendment ruling 7 asked for is **moot**: "there is one gate and one framing path" is already
  what the convention says. This is why the two questions resolved together, and why §7.5
  decides it once.
  **Corrected 2026-10-18:** this bullet first said the CLI's "one mutating verb reaches the gate
  through `mcp/handle-line`". It does not — `persist` calls
  `knowledgebase.store.session/barrier!` directly (`transport/cosmoscli.clj`'s `v-persist`),
  which is the SAME function `kb_persist` calls (`mcp.clj`'s `call-persist-tool`) and is
  gate-exempt by design (`authority.clj`'s `gate-exempt-tools`, F18). The decision is unchanged;
  the ROUTE was misdescribed, and the tracked statement of the convention now lives in
  `docs/cosmoscli.md`'s "The convention this surface keeps".
- `usertest/SUGGESTIONS.md`'s I14 was updated (its "22 tools" corrected, and its entry-point
  wording settled *toward* the convention) — and because §7.5 keeps the shipped route, that
  settled wording is **correct as it stands**; no further edit is owed. Phase C checked it
  against the file and confirmed that: its "I14 — settled" block says exactly this.

**Q2 — `sign-request` and `ed448`. SETTLED, no decision needed.** The signer's algorithm was
fixed at `d8a5993` and is derived from the key itself (§3.7). The profile therefore carries no
`:alg` and needs none.

**Q3 — the key-file permission refusal: refuse, with an explicit escape. DECIDED.**
Refuse a group- or world-readable key file **by default**, with `--allow-loose-key-file` as the
explicit way through, and the refusal **names the mode it saw**. The reasons: this is the posture
`SECURITY.md:67-69` already states ("kept out of group-writable paths") and nothing enforces; a
container mounting a secret at mode `0644` is a real deployment, so a tool that simply refuses
there gets worked around *worse* than an explicit flag does; and naming the observed mode means
the operator learns the actual fact rather than a rule.

**Q4 — `cosmos serve` replaces the CLI process. DECIDED (the decision stands); its WORD was
wrong and is corrected here.** The shipped implementation is **not `execve`**: it starts a
**replacing child** — `ProcessBuilder` + `inheritIO` + `System/exit (.waitFor p)`, preceded by
one stderr line (`cosmos serve: replacing this process with …`). **Why the decision still holds:**
the user-visible contract the ruling asked for is exactly what a replacing child gives — the
child **inherits stdin/stdout/stderr** so a pipeline and a Ctrl-C reach the server directly, the
CLI's exit status IS the server's, and the CLI's own process does not outlive it (no orphan, no
double-Ctrl-C). **Why the word matters:** `execve` is not what runs, so a reader who greps the
code for `exec` and finds `ProcessBuilder` should not conclude the decision was ignored — the
mechanism is written down here precisely so that grep has an answer. The honest cost of the
difference: the parent JVM stays alive for the child's lifetime (a few hundred MB held while the
server runs), which `execve` would not pay — `[INFERENCE]` that was accepted as the price of not
forking the JVM's already-loaded state into a broken server image. A child that also *supervises*
(reporting readiness, restarting) is still **not needed yet**.

**Q5 — `cosmos ask` is SEMANTIC when a bundled model resolves, LEXICAL otherwise, and it always
reports which leg answered. DECIDED.** This **supersedes §7.1/§8's original "lexical by
default"** — that recommendation is now stale, and the reason it is stale is exactly the
condition it rested on: it assumed semantic needed a pinned `--model` argument and a reachable
backend, and `9aa5ad8` ("embedding: the bundled ONNX backend is the DEFAULT, and semantic search
works with no env vars") removed both — the model is in-process and needs no env var. The
quality evidence, measured on the same harness at full coverage
(`docs/research/lexical-policy-measurement.md:69-70`, `:91-92`; rows at
`docs/embedding-provisioning.md:412-415`): **the semantic leg beats every lexical variant on both
corpora — scifact nDCG@10 0.7118 vs 0.3299, nfcorpus 0.3380 vs 0.2494.** With a bundled model
resolvable, answering lexically by default would be choosing the worse leg for no benefit.
The **always-report-the-leg** half is not decoration: the dogfood consult (§13) is itself a case
where the lexical leg returned 0 hits on three of five questions while semantic answered the
same intent, so an operator who cannot see which leg ran cannot tell "no such content" from
"the wrong leg".

**Q6 — the extraction comes FIRST, as designed. DECIDED (confirms §0 row 7).** A read path built
straight against the facade would be discarded the moment the write verbs need the shared gate;
doing it in that order pays for the same cutover twice. §4.4's sequencing stands.

---

## 11a. The span/transclude collapse (DECIDED — ratified 2026-10-16)

The maintainer: **"collapse span and transclude. Just, transclude over a span or the whole
piece."** This lands on this design's verb surface directly, and it rides the ratified
address/relation rulings. Recorded here as decisions; the argument is
`docs/research/document-content-relations.md` §10 and §11, and is **cited rather than restated**
there (the address/relation split, the classification of every artifact as ADDRESS or RELATION,
and the `:demiourgos`-as-derived-claim proposal are all in that document).

1. **One transclusion verb, not two.** `kb_span` is removed from the catalogue and its capability
   folds into `kb_transclude`, whose `source` is either a bare topos (**the WHOLE piece — the
   default**) or an extent address `<ref>@off.len`. So the catalogue is **27 tools** (the 28 in
   the tree at the time of writing minus `kb_span`) — and the CLI's own surface follows: **one
   transclusion verb** (`cosmos transclude`), whose extent argument defaults to the whole piece,
   with no `cosmos span` counterpart. Any help text or example that named two verbs names one.
2. **An extent is an ADDRESS.** The grammar for `<ref>@off.len` already exists; what changes is
   that it is a first-class address rather than something a separate tool mints a piece for
   (`document-content-relations.md` §10.2).
   **In the shipped drop this governs a verb that does not exist yet:** `cosmos transclude` is
   **not** in v1 (§7.1b — the shipped surface contains no AUTHORING verb; its one content
   write, `resolve --materialize`, ADMITS a resolved window and authors nothing). The collapse still
   fixes the SHAPE the verb will take when it arrives, which is why it is decided now.
3. **The span piece and the methexis piece become caches at best, with validation moved to MINT
   time** (`§10.4`) — the decision this design must respect because it removes a *record* the CLI
   would otherwise have to reason about.
4. **A relation's identity must commit to the EXTENT, not to the source alone.** Today the
   participation address is `sha256("methexis|" source)` (`demiourgia.clj:800`
   `transclude-methexis`, `AGENTS.md:161-166`); under the ratification it must commit to the
   extent (`document-content-relations.md` §10.5). **The CLI must not hard-code the current
   formula anywhere** — it takes addresses from responses, never derives them, and
   `docs/handoffs/HANDOFF-LOG.md:2339-2341` records the one legitimate derivation (a methexis
   participation) as a driver-side mirror. (This sentence cited AGENTS.md lines 1503–1508; at
   `5f689a4` that range was the **ONNX-backend** section, so the anchor was a miscitation AT
   BIRTH, not a line shift — and `AGENTS.md` was split afterwards anyway, which is why the target
   is a handoff file today.) That mirror is exactly what this change invalidates, so the CLI
   inherits the rule as "never derive, always read back".
5. **A crossing relation carries no far holder** (`§10.7`) — an address moves nothing, so a
   transclusion across a cosmos boundary has no remote bookkeeping to expose, and no CLI verb
   may invent one.

**Sequencing dependency, stated rather than assumed:** the collapse is being implemented by
**another workstream** (it includes a re-key of existing participations — 727 in the regrow
cosmos, ~10k in the bench store, 8+5 in the curated one — plus the tool-surface change). **This
design and its plan are written against the COLLAPSED catalogue**, so the plan's steps take
`source: <ref>@off.len | <topos>` as given and never mention `kb_span`. If a step is executed
before that workstream lands, it is executing against a catalogue that no longer matches the
plan — the plan says so where it matters instead of silently depending on it.

**Flagged, not ours to fix:** the committed architecture maps read "27 tools" already (three of
them are modified in the working tree at the moment of writing), so the re-pin is **half-done and
in another workstream's hands** — what remains is that the *count* only stays true after the
collapse lands, and `AGENTS.md`'s tool-count statements carry the same obligation. Neither file is
touched by this design's commit.

---

## 12. What I could not ground — and the gaps since closed

**KNOWN GAP — CLOSED by `c94f437` (was: the CLI skill's verb/flag table is unverified prose).**
The gap, stated as it stood: the drift guard (`test/knowledgebase/skill_surface_test.clj`) checked
the **MCP** skill mechanically — every `kb_*` name against the catalogue read at runtime from
`tools/list`, every catalogue tool having a row in `references/tools.md`, every argument and enum
value in that table against the tool's input schema — while for the **CLI** skill it asserted
exactly one thing (`cli-skill-pending-notice-tracks-the-tool`: the `**PENDING**` marker tracks
whether `transport/cosmoscli.clj` exists). So the CLI's verbs, flags and exit codes were prose
nothing verified, and this design's §7.1 was a second unverified copy of the same facts.

**What closed it — four new checks, all in-process (one `require` of
`transport.cosmoscli`, never a `--help` subprocess or a parsed rendered string):**

| Check | Read from |
|---|---|
| `cli-skill-verbs-match-the-cli-registry` — every verb the skill names exists, and every verb the CLI has is documented | `@#'cosmoscli/verbs` (the map `run` dispatches on, so a rename cannot hide) |
| `cli-skill-flags-match-the-code-per-verb` — each verb's code-declared flags are documented for it, and no row invents a flag the CLI does not accept there | `usage-text()` (the only place the code associates a flag with a verb) plus the global vocabulary |
| `cli-skill-flag-vocabulary-is-complete` — every flag the CLI accepts is mentioned, and the skill invents none | the bool-flag and value-flag maps |
| `cli-skill-exit-codes-match-the-mappers` — the documented set is exactly `#{0 1 2 3 4}`, the exit-3 row names exactly the code's gate causes, and the 1-vs-4 boundary holds | `@#'cosmoscli/gate-causes`, `exit-for-payload`, `exit-for-exception` called directly |

**42 new assertions (127 → 169, eight tests), and six mutations of a scratch tree each failed it**
— on the code side, a renamed verb (`ask` → `inquiry`, 4 failures), a renamed flag (`--policy` →
`--lexical-policy`, 3), a flipped `:topos` boundary (1), a new undocumented flag (`--verbose`, 1);
on the **skill** side, the same two renames done to the prose instead of the code (4 and 3). That
last pair is the point: **either half of the pair can rot and the guard notices.**

**It caught a real gap on its first run** — the skill's `ask` row documented `--mode` but not
`--limit`/`--model`, which the CLI does accept; the row was fixed rather than the check weakened.
That is also why §7.1 no longer copies the flags: the guard owns that vocabulary in both
directions, and a design copy would have missed the same drift.

- ~~The composite per-command cost~~ — **CLOSED, §10**: 3.45 s boot+verify+`stats` and 3.21 s
  with `--no-verify` on a 9,012-piece store (composition in §10), contended.
- ~~The extraction's diff size~~ — **CLOSED by the shipped code**: `authority.clj` is **389
  lines**, `store/session.clj` is **502**, and `mcp.clj` went **2,844 → 2,356** (the design's
  ≈250 + ≈420 estimates landed in the right place, and the shape-preserving wrapper held). The
  plan's `[INFERENCE]` marks on those sizes are now measured.
- **Graal/native viability** — asserted from the absence of any native-image configuration, not
  attempted.
- **Binary-name availability beyond this machine** — `command -v cosmos` is a local fact.
  `[INFERENCE]` a name collision on another host is still unhandled.
- **`kb_stats`' scaling curve.** Measured at 29 ms/call on 11,359 hyle; it is O(n) by
  construction (`facade.clj:405`, `c/all-hyle`), so it will grow, and the curve is unmeasured.
  **It now matters more than it did**: `cosmos stats` is one of the fifteen shipped verbs.
- **Whether the operator's key is expected to live on the same host as the store.** The design
  assumes yes (§3.5's "reachable from revocation tooling"); nothing in the repo states a
  deployment shape for operator keys, because none exists yet.
- **The `--no-verify` count's precision.** The shipped warning names how many pieces were
  skipped, but *not* which — `[INFERENCE]` that is the right trade (a list would be megabytes on
  a real store); the design never asked for one.

---

## 13. Appendix — the dogfood consult

Run against the loop's own cosmos (maintainer instruction: *"remember to ask the dogfood
cosmos"*): `target/kb-dogfood/cosmos.edn`, built 2026-10-16 11:13, reported by the tool as
**3,449 hyle · 40 documents · 40 sources · 80 link arcs**. Every query below went through
`scripts/kb_ask.clj`, i.e. through `mcp/handle-line` and `mcp/build-state` — the shipped read
path, not a shortcut into a cosmos value.

**State of the legs at run time.** `--mode lexical` throughout (the default), and the semantic
leg exercised separately. The embedding probe reported the *default* path
`http://localhost:11434/api/tags` **DOWN** (`java.net.ConnectException`) while `kb_stats`
advertised two models: `nomic-embed-text@unpinned` (`:runtime :ollama`) and
`bge-small-en-v1.5@512990a633a04e48824e7d1d7654e2904d178dc3f622091ef2df38d56cf64f62`
(`:labels [:bundled :onnxruntime]`). **So semantic search works while Ollama is down** — by
pinning the bundled model (§Q6). This is exactly the state the concurrent ONNX workstream is
producing.

| # | Query | Hits | Top hit (topos · document) | Verdict |
|---|---|---|---|---|
| Q1 | `grant superseded revoked fork authority` | 2 | `39cc58faf8b5…` · `docs/research/identity-model.md`; then `46b82e5825bc…` · `docs/MCP.md` | **CORRECT.** identity-model.md:718 is the §11.3 "What is a grant?" row verbatim; MCP.md:79 is "Authority / grants (`P2`)". This is the answer that grounds §3.1-§3.4. |
| Q2 | `transport adapter boundary seam` (4 terms) | **0** | — | **FINDING F5** (below). Per-term diagnostic showed every term present individually; no single piece holds all four. |
| Q2b | `transport seam` | 8 | `095747d655500d0e…` · `docs/research/transport-protocol.md` (score 40.16); then SECURITY.md, AGENTS.md | **CORRECT.** transport-protocol.md:58-60 is the adapter-seam inventory (`koine/CosmosHandler`, `koine.ranking/RankingShard`, `store/UniverseStore`) — the evidence §2.3/§4 cite. |
| Q2c | `adapter boundary` | 8 | `15ef087874f19a29…` · `docs/research/transport-protocol.md`; then DOGFOOD.md, iso27002, ARCHITECTURE.md | **CORRECT**, and notable: the same document is recovered by two different term pairs. |
| Q3 | `identity gate covers writes loopback` (4 terms) | 2 | `c02873c7c307fc77…` · `docs/ARCHITECTURE.md` | **PARTIALLY CORRECT — FINDING F6.** ARCHITECTURE.md has no "gate covers" phrase; the definitive statements are `docs/MCP.md:47` and `SECURITY.md:78`. Ranking put a plausible document first, not the right one. |
| Q4 | `Greek nouns English verbs naming convention` (5 terms) | **0** | — | **FINDING F5** again. |
| Q4b | `Greek nouns` (2 terms) | **0** | — | **FINDING F7**: the corpus contains no occurrence of "nouns" at all (`grep -rn -i nouns docs/*.md docs/research/*.md AGENTS.md README.md` → nothing). The zero is *correct on the terms* and useless on the *intent*. |
| Q4c | `verbs English` | 8 | `4bf3873c3d4af0de…` · `AGENTS.md`; then README.md, `docs/GLOSSARY.md` ×2 | **CORRECT.** GLOSSARY.md:4 ("…`stay English`") and :327 ("verbs English, concepts Greek"), `docs/ORIENTATION.md:462`, README.md:43 — the four sources §7.4 cites. |
| Q5 | `IO confinement adapter namespaces` (4 terms) | **0** | — | **FINDING F5** again (three of five multi-term queries emptied). |
| Q5b | `I/O confinement` | 8 | `be2a4f0bdec449a9…` · `docs/research/iso27002-assessment.md`; then AGENTS.md ×2, identity-model.md | **CORRECT.** iso27002-assessment.md:82/158/163 ("enforced I/O confinement", "I/O confinement is enforced structurally by `architecture_test.clj`") and AGENTS.md:343 — the evidence §2.3 cites. |
| Q6 | `adapter boundary`, `--mode semantic --model bge-small-en-v1.5@512990a6…` | 3 | `ea913c653219…` · `docs/ARCHITECTURE.md` score 0.9042; then `docs/research/security-hardening-spec.md` §4.5; then `docs/embedding-provisioning.md` §6.1 | **CORRECT, and better than lexical.** It surfaced the section titled **"Adapter-boundary additions."** (the heading whose words differ from the query), i.e. it found the concept, not the strings. |
| Q7 | `loopback dev path` | 8 | `8ca312d10cc8fd35…` · `docs/MCP.md` (score 35.58); then iso27002 ×2, identity-model.md | **CORRECT.** MCP.md:45 is "the loopback dev path is unchanged"; identity-model.md §7.3 states the same for the pure core — the evidence §3.2 item 1 cites. |

### Findings (live UAT — recorded, not worked around)

- **F5 — multi-term AND empties natural-language queries, and the *loop's* entry point invites
  them.** Three of five question-shaped queries returned **0 hits** while every individual term
  was present; 2-term versions of the same questions returned 8 hits each. The cause is
  documented behaviour, not a bug: `kb_search` lexical mode "requires every query term"
  (`docs/MCP.md:120`) within **one piece**, and the ingestion layer admits one piece per
  markdown block (`scripts/kb_dogfood_build.clj:12-16`), so a 4-5 word concept only matches if
  one block happens to carry all of them. **The product handled it honestly**: it printed the
  per-term availability diagnostic and "0 hit(s); 40 document(s) indexed"
  (`scripts/kb_ask.clj` before `94f7c4d`; `cosmos ask` carries the same per-term diagnostic today —
  `transport/cosmoscli.clj`'s `per-term-diagnostic`, used by `v-ask`), so no wrong answer was given. **Design input:** `cosmos ask`
  must inherit that diagnostic (§7.1) and should suggest `--mode semantic` when lexical empties,
  because §Q6 shows semantic answers the same intent.
- **F6 — lexical ranking can put a plausible document above the right one.** Q3's question
  ("what does the gate cover") is answered by `docs/MCP.md:47` ("**What the gate covers**
  (`mutating-call?`)") and `SECURITY.md:78`, both of which use the phrase verbatim; the hit list
  returned ARCHITECTURE.md first and neither of them. tf-idf over blocks does not know that the
  phrase matters. **Design input:** when a CLI answers a question *about the gate*, the useful
  output is the refusal taxonomy (§9's rows), not a ranked block list — i.e. this is an argument
  for the CLI's typed verbs over a generic `search` front-end.
- **F7 — a *correct* zero-hit answer that is useless.** `Greek nouns` → 0 hits is right (the
  corpus contains no "nouns") but the intent — the naming convention — is fully documented
  (`docs/GLOSSARY.md:3-6`). The tool cannot distinguish "we do not discuss this" from "we discuss
  it in other words". **Design input:** zero-hit output should name the *closest* documented
  concept when the operator asks a question (a `kb_lookup`-style fallback, or the semantic leg),
  rather than only reporting absence.
- **Positive finding — the consult is load-bearing, not decorative.** Q1, Q2b/Q2c, Q4c, Q5b and
  Q7 each returned the exact sentence this document cites for a decision (§3.1's operator-agent
  vocabulary, §2.3's adapter boundary, §7.4's naming rule, §2.3's I/O confinement, §3.2's dev
  path), and **every citation was verified against the source file on disk** before being used.
  The cosmos was built the same morning and its ingested text matches the current files, so the
  answers were current — not a stale snapshot.
- **Positive finding — the semantic leg works with Ollama down.** Q6 answered a concept query
  correctly with `--mode semantic` and `--model bge-small-en-v1.5@512990a6…` while the default
  Ollama path reported DOWN, because the bundled ONNX backend is served in-process. That is a
  fact the CLI's own help should exploit (`--model` documented, not hidden), and it is the
  strongest argument for §11 Q5's "lexical default, semantic suggested".
