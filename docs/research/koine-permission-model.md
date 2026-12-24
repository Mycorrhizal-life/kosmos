# Koine permission granularity — verbs, axes and presets

*Status: **design discussion input, not a decided design** — options, trade-offs and open
questions, every existing-behaviour claim citing `file:line`. **§6's slice has since LANDED
(2026-10-15, the P2 slice — see §6.0 below and `identity-model.md` §8/§11); everything else
here is still a proposal.** Reasoned claims are labelled `[INFERENCE]`; things I could not
verify are `[UNVERIFIED]`.*

**Cross-reference (the two documents are deliberately separate).**
[`security-hardening-spec.md`](security-hardening-spec.md) remains the **authn / threat-model**
document: who the actors are, what is missing, and in what order it should be built. **This
document is its authz-granularity companion**: given that a principal will eventually be
identified, *which rights can be expressed*, on which axis, and which of them the current
tree can already enforce. It does not restate that analysis. The relevant anchors there are
§1.3 (dashboard constraints), §8.8 (dashboard as a disclosure surface), §10 (ranked gaps),
§14 (open questions); the earlier brief's `§4.8` no longer exists after that document's
rewrite — the dashboard material now lives in §1.3 / §8.8 / §12.7.

> **Note owed to the other document.** `security-hardening-spec.md` is being touched by the
> concurrent rename pass (it gains a one-line naming note). It should later gain a companion
> pointer to this file; I have not edited it, per the constraint.

The cross-cosmos layer is called **Koine (formerly the federation layer)**; the namespaces
are `knowledgebase.koine`, `knowledgebase.koine.ranking` and `knowledgebase.store.koine` on
disk as of this writing.

---

## 1. The honest enforcement boundary (read this first)

**Today the requester is a self-declared string behind one static bearer token.** Therefore
*every* per-requester rule below is **advisory, not enforced**. This is not a caveat at the
end; it shapes every table.

What is actually enforced today:

| Mechanism | Where | What it actually enforces |
|---|---|---|
| One static Bearer token, constant-time compared, checked before parsing | `transport/auth.clj:27-41`; `transport/http.clj:115-121`; `facade.clj:632-635` | **one bit**: a caller either holds the shared secret or does not. No caller identity follows from it. |
| A blank token disables auth entirely | `transport/auth.clj:27-41` (`nil`/blank ⇒ every request allowed) | nothing, in the default configuration |
| Non-loopback bind refused without a token | `transport/auth.clj:44-58` | a startup misconfiguration guard, not a runtime control |
| The requester string is **taken from the client** | MCP `initialize` params `:requester`, default `:anonymous` (`mcp.clj:1519-1522`; `koine.clj:169-171`; state seeded at `mcp.clj:23` and `mcp.clj:1681-1684`) | **nothing**: a caller may claim any requester string. It is threaded into Koine policy predicates (`koine.clj:253-267`) and recorded in provenance (`koine.clj:283-288`), so policy *is* evaluated — but against an unverified claim. |
| Five resource budgets (depth 16 / fetches 256 / 8 MB / 2 s / 8 handlers) | `koine.clj:161-167`, enforced `:270-280`, `:309-323` | resource exhaustion, **not** disclosure: they bound every caller identically |
| Per-`key-id` handler policy (`:default` denies payload, allows metadata; `:allow-all`) | `koine.clj:85-100`; selected per registry entry in `store/koine.clj:38-42` | a **per-cosmos**, not per-user, posture |
| `kb_share` needs a root or `{"all": true}` | `mcp.clj:1307-1318` (`:share-requires-root-or-all`) | an agent-context guard, not an access decision |

The shipped limits are stated by the maintainer's own doc, and they are the boundary:

> "it is a **single shared static token** — there is no per-user identity, no TLS (the token
> travels in clear text), no rate limiting, and no token rotation or revocation"
> (`SECURITY.md:35-38`); "Do not rely on it as your only boundary" (`SECURITY.md:40`).

There is also **no audit**: no persisted timestamps, no caller on the WAL record, no access
log (`iso27002-assessment.md` row 5.28 `GAP`; row 8.15 `PARTIAL` — operational logs only;
row 8.16 `GAP`; risk **R5** "STILL OPEN"). And **no deletion path** (row 8.10 `GAP`; row 5.34
`GAP`; risk **R6** "STILL OPEN").

### What each verb needs before it is real

| Strength | Looks like | Buys |
|---|---|---|
| **token holder** (today) | one shared secret (`transport/auth.clj`) | a door, one bit wide |
| **authenticated principal** | per-actor credential (per-agent token or OIDC), verified server-side | a *name* on the request — enough to enforce per-name policy against honest callers |
| **verified key** | a signature over a canonical request, verified against a known public key (`cosmos-id` is already a public-key fingerprint — `cosmos_id.clj:21-37`) | identity that a caller cannot forge by editing a string |
| **mutual pairing** | both sides hold and verify each other's key | non-repudiation, and a basis for grant reciprocity |

`[INFERENCE]` The middle rung is the cheapest and is what §6's slice needs to move from
"advisory" to "enforced against honest callers". Only the last two defend against a malicious
caller.

---

## 2. The verb vocabulary

Two axes, deliberately orthogonal: **Reads** disclose; **Acts** commit. Each is ordered
explicitly. Every verb names the concrete tool/op that carries it today.

### 2.1 Axis R — Reads (disclosure), ordered by *how much it reveals beyond what the requester already knew*

| # | Verb | Concrete surface | Why it sits here |
|---|---|---|---|
| **R1** | **resolve / deep-link by known address** | `kb_hyle_get` (`mcp.clj:70-71`; op `:hyle.get` at `mcp.clj:255`), `kb_resolve` (`mcp.clj:128-139`; `call-resolve-tool` `mcp.clj:1354-1387`), `kb_spans` (`mcp.clj:79-80`; op `:hyle.spans` `mcp.clj:262`) | the requester must already hold the address, and a topos is a digest of the content — so it discloses "this exists here", not "here is something new". **Lowest prior-knowledge delta.** Note `kb_spans` is a *sub-payload enumeration* of one named source, so it is slightly richer than a point read. |
| **R2** | **existence confirmation** ("does topos T exist here?") | handler `exists?` (`koine.clj:105-106`, `:126`), surfaced with **three distinct typed causes**: `:reason :unknown-key-id` when the cosmos is not in the registry (`koine.clj:318-321`), `:reason :absent` when the cosmos is known but holds no piece at T (`koine.clj:326-329`), and `:policy-denied` when metadata itself is denied (`koine.clj:259-267`) | the point query a link write needs, and **distinct from inclusion** (`inclusion-design.md` §1 separates existence, inclusion and participation). Today the remote default **allows metadata, so existence is disclosed by default** (`koine.clj:92-100`) — a deliberate choice worth re-affirming |
| **R3** | **metadata / title lookup** | `kb_lookup` (`mcp.clj:170-178`), `kb_page include_payloads=false` (`mcp.clj:98-103`; clamp at `mcp.clj:1284-1288`) | titles and kinds are corpus facts; headers-only crawl is the cheap inventory path |
| **R4** | **structural crawl** | `kb_links_from` / `kb_links_backlinks` (`mcp.clj:72-77`), `kb_syntagma_render` (`mcp.clj:104-109`), `kb_ekdosis_lineage` / `kb_ekdosis_alternatives` (`mcp.clj:88-93`), `kb_methexis_resolve` (`mcp.clj:94-96`) | address-driven but reveals **adjacency**: following links yields things the requester did not name |
| **R5** | **provenance / attribution** | `kb_cite` (`mcp.clj:181-182`), `kb_by_author` (`mcp.clj:82-87`; window clamp `mcp.clj:1302-1304`) | **aggregation leak**: `kb_by_author` enumerates a maker's output — a corpus-shape oracle even when payloads are denied |
| **R6** | **aggregate statistics** | `kb_stats` (`mcp.clj:140-143`); the branch also exposes `:models`, vector coverage and `:vectors-skipped` (`mcp.clj:1430-1441`) | **aggregation leak**: counts, kinds, link arcs and coverage describe the corpus's shape without any payload. Small bytes, large information. |
| **R7** | **relevance-oracle answer** | `knowledgebase.koine.ranking` `rank-shard` (`koine/ranking.clj:103-112`); typed refusals `:ranking-denied` (`:153-154`), `:query-budget-exceeded` (`:156-158`); least-disclosure `:scores` gate (`:161-168`) | returns `{topos, rank, score?}` about a **query** — never a vector, never a payload (D1). Still **probeable**, so it needs the per-requester query budget (`federation-semantic-sketch.md` §2). Not wired to MCP (`koine/ranking.clj:62-68`). |
| **R8** | **full-text / semantic search** | `kb_search` (`mcp.clj:111-118`), `kb_similar` (`mcp.clj:120-126`) | the **highest read**: it yields payload-bearing hits over content the requester never named, and it is the natural front door to everything above |

**Ordering rationale, stated as the doc's own rule:** reads are ordered by **prior
knowledge**, not by payload size. `resolve` < `existence` < `metadata` < `crawl` <
`provenance` < `stats` ≈ `oracle` < `search`. That is why `kb_stats` (a few bytes) sits
above `kb_syntagma_render` (which may return a whole document): stats tell the requester
**what the corpus is**, which is the map, while render gives them a page.

### 2.2 Axis A — Acts (trust), ordered by *irreversibility × blast radius*

| # | Verb | Concrete surface | Why it sits here |
|---|---|---|---|
| **A1** | **publish one's own outbound edges to a peer** (the LINKER side of remote backlinks) | **does not exist**; remote backlinks are explicitly deferred — "no remote broadcast or backlink traversal is built" (`koine.clj:71-77`); the handler answers only a piece's OUTWARD links (`koine.clj:108-109`) | low impact and revocable: the publisher controls its own edge |
| **A2** | **enumerate inbound publications** (the TARGET side) | **cannot exist today**: resolution is pure pull (`koine.clj:342-369`) and `project-window` writes provenance locally only (`koine.clj:371-384`); there is no push-back path and no reverse inclusion index (`inclusion-design.md` §1, §4) | higher impact: it discloses **who is talking about you** — and a bulk reverse-index RPC is exactly the bulk disclosure the D1 reasoning forbids (`inclusion-design.md` §4-5) |
| **A3** | **link assent** — author a syndesmos naming another cosmos's content (the maintainer's tier 3) | local: `kb_link` (`mcp.clj:201-208`; op `:links.link` `mcp.clj:269`); the sysdesmos is written **both directions** within one cosmos (`cosmos.clj:164-167`) | first genuinely cross-boundary commitment: locally it is a write in *your* cosmos, but from the target's side it is an inbound publication they have no say over today |
| **A4** | **transclusion** (methexis: reference, never a copy) | `kb_transclude` (`mcp.clj:156-161`; op `:methexis.transclude` `mcp.clj:275`) | creates a participation; the source is still authoritative, so a revoked reference goes blind — this is why reference-only is the default posture (`federation-sketch.md`) |
| **A5** | **materialize / reproduce** — a **RETENTION** right | `kb_resolve materialize: true` (`mcp.clj:128-139`; `mcp.clj:1367-1380`), `kb_share` (`mcp.clj:243-250`) | **irreversible**: the bytes leave and become ordinary local hyle; the repo already *records* a per-source `:license` (`anagnosis.clj:232-237`, `:251`) but does not *enforce* it. Handing over a vector or a payload **is** a copy and breaks revocation (`security-hardening-spec.md` §11.4). |
| **A6** | **contribute** — mutate a cosmos you were granted | `kb_admit` (`mcp.clj:184-191`), `kb_span` (`192-200`), `kb_compose` (`209-218`), `kb_fork` (`219-227`), `kb_adopt_latest` (`228-241`), `kb_unlink` (`147-154`); op map `mcp.clj:267-276`; validated in `demiourgia/handle` (`demiourgia.clj:740-772`) | changes this cosmos's content; needs authorship proof and an audit trail (both absent) |
| **A7** | **administer** — registry membership, policy, keys, deletion, audit | registry `KB_KOINE_EDN` and its per-key-id `:policy` (`store/koine.clj:10-21`, `:38-42`, `:92-95`); deletion **absent** (`iso27002-assessment.md` 8.10 `GAP`); audit **absent** (5.28/8.15/8.16, **R5**) | changes the **rules**; highest blast radius, so it needs the strongest identity |
| **A8** | **resource acts** — consume or commit server resources | `kb_embed` (`mcp.clj:162-167`), `kb_persist` (`mcp.clj:144-146`) | not a disclosure, but it can be abused (warm the whole vector cache on demand) and it commits durability |

**Ordering rationale:** acts are ordered by **irreversibility × blast radius**. Publish
(revocable, own edge) < enumerate (discloses the graph) < assent (a cross-boundary claim) <
transclude (revocable reference) < materialize (**a copy**) < contribute (mutates content) <
administer (mutates the rules). `kb_embed`/`kb_persist` are orthogonal resource acts and sit
outside the ordering, gated by budget rather than by trust.

### 2.3 The other tiers the maintainer asked for

Completed vocabulary, beyond the three named themes — each is a proposal, not a finding:

- **R2 existence confirmation** and **R7 oracle** (reads the three themes imply but did not name).
- **R6 stats / R5 attribution** as **shape oracles** — the tiers that leak structure without payloads.
- **A1 publish / A2 enumerate inbound** — the two halves of remote backlinks, which the three themes fold into "link rights".
- **A5 materialize as a distinct RETENTION right** — today's tools conflate "reference" and "copy"; the maintainer's three themes say nothing about copying, which is precisely the right the transcopyright model cares most about.
- **A8 resource acts** (`kb_embed`, `kb_persist`) — abuse surface, not disclosure.
- **A7 administer** — including the currently-impossible **deletion/erasure** right (R6 in the assessment).
- **Indexing consent** `[INFERENCE]` — may a peer's content be folded into *our* search index / vector cache? Materialization (A5) already answers "yes" by construction, so if indexing is to be gated it must be separated from materialization.
- **Notification / handover** `[INFERENCE]` — "tell me when my content is included" is A2 pushed to the target; it does not exist and cannot without a push path.

---

## 3. The modifier axes (orthogonal to every verb)

| Axis | Values | Grounded state |
|---|---|---|
| **M1 identity strength** | anonymous < bearer holder < identified principal < verified cosmos key < mutually paired | today: *anonymous-or-bearer*, and the "identity" is a self-declared string (`mcp.clj:1519-1522`; `koine.clj:169-171`); a cosmos key exists as a *fingerprint* (`cosmos_id.clj:21-37`) with no possession proof |
| **M2 scope** | whole cosmos / syntagma / hyle / kind / subgraph | the policy context already carries `{:requester :ref :key-id :topos :aspect}` (`koine.clj:65-67`, `:254`) so a predicate *can* scope by ref/topos; but the operator-facing config only names a whole-cosmos policy (`:default`/`:allow-all`, `store/koine.clj:38-42`) — so scoping is code-level today |
| **M3 budget** | per verb, per requester: queries, bytes, wall, rate | the five F2 budgets are **global per resolution**, not per requester (`koine.clj:161-167`); the oracle's budget is an **unconsumed predicate slot** (`koine/ranking.clj:42-43`, `:156-158`) — the F2d shape |
| **M4 expiry / revocation** | `:not-before` / `:not-after`, superseding | no grant model exists; and **there is no push-back path**, so revocation must be **pull-side** — the remote learns nothing (`koine.clj:371-384`; `inclusion-design.md` §4) |
| **M5 audit** | who asked, what was answered, when | **absent**: no persisted timestamps, no caller on the WAL record, no access log (`iso27002-assessment.md` 5.28, 8.15, 8.16, **R5**) |
| **M6 deny-by-default** | default posture per target | Koine remote default denies payload and allows metadata (`koine.clj:92-100`); the **local** MCP surface has no policy at all (`security-hardening-spec.md` §9.3, §10) |
| **M7 refusal shape** | loud typed refusal vs empty result | the Koine convention is a **typed value**: `:policy-denied` (`koine.clj:259-267`), `:budget-exceeded` (`koine.clj:187-191`), `:unknown-key-id` (`koine.clj:320`), `:ranking-denied` / `:query-budget-exceeded` (`koine/ranking.clj:153-158`) — never a throw (`koine/ranking.clj:32-35`). An **empty result on a denied read is ambiguous and therefore itself leaks**, so a denial must be distinguishable from "nothing here" |

`[INFERENCE]` **M7 is a permission decision, not a formatting decision.** If a caller cannot
tell "denied" from "absent", a denial leaks nothing and an emptiness leaks everything; if the
caller *can* tell, the denial itself discloses existence. The repo's ethos (typed refusals)
chooses the second. **The resolver already works this way**: absence of a *named* topos in a
known cosmos is `{:unresolved-global-ref {:reason :absent}}` (`koine.clj:326-329`) while an
unknown cosmos is `:reason :unknown-key-id` (`koine.clj:318-321`) — so existence confirmation
for a named topos is already an explicit typed answer. That choice should be re-made per
verb: deny as *absent* for R2 from unpaired peers, deny as *typed* for R8 search where
existence is unimportant.

---

## 4. Presets as sets, not a ladder

A single linear level would be wrong because **reads and acts are different axes**: a
read-heavy peer may legitimately hold **no act rights at all**, and a contributor may hold
**no search rights**. Sets make that expressible; a ladder forces "more of everything".

Ordered by least privilege. Each preset is an explicit set of verb identifiers from §2.

| Preset | Verbs | Rationale |
|---|---|---|
| **`:public`** | R1, R2, R3 | an open universe: fetch a named piece, confirm it exists, read its title/kind. No crawl, no search, no acts. |
| **`:reader`** | `:public` + R4, R5 | a bearer holder inside the cosmos may follow structure and cite. Reading the shape, not querying it. |
| **`:named-reader`** | `:reader` + R6 (bounded), R8 (budgeted) | an *identified* principal gets shape statistics and search — the two things that reveal what is here without naming it. |
| **`:peer`** | R1, R2, R3, R4, R5 + R7 (ranks-only) + A1 | a cosmoi peer: reads plus the right to publish its own outbound edges. **No search, no acts on our content.** |
| **`:trusted-peer`** | `:peer` + R6, R7 (with scores) + A2 (bounded point answers only), A4, A5 (with a licence/consent record) | a peer we trust with shape and copies. Materialization is where the retention risk lives, so it is the last read-side rung added. |
| **`:collaborator`** | `:reader` + A3, A6 (scoped by M2), A8 | writes into a cosmos it was granted. Notably it does **not** imply R8 search — a scribe may need to admit evidence without holding a query right over the whole corpus. |
| **`:admin`** | everything + A7 | registry membership, policy, keys, deletion, audit — the rule-changing rights. |

`[INFERENCE]` Two notes a genuine design must settle: **`:public` must be a deliberate
opt-in** (it is the one preset that grants payload disclosure to an anonymous caller), and
**`:collaborator` ⊉ `:trusted-peer`** in either direction — that is the whole argument
against a ladder.

---

## 5. Verb × enforceability

"Enforceable today" means: a mechanism exists in the tree that actually stops the verb,
given the current self-declared-requester boundary.

| Verb | Enforceable today? | Needs authentication | Needs signing (verified key) |
|---|---|---|---|
| R1 resolve (payload) | **partly** — per-`key-id` policy `:default` denies payload for remote handlers (`koine.clj:92-100`); the **local** surface has no policy | yes, to make it per-person | for cross-boundary, yes |
| R1 resolve (metadata) | no (allowed by default) | optional | no |
| R2 existence | no (metadata allowed by default) | optional | no |
| R3 metadata/title | no | yes | no |
| R4 crawl | no | yes | no |
| R5 attribution (`kb_by_author`) | no | yes | no |
| R6 stats / shape | no | yes | optional |
| R7 oracle | **slot exists, unconsumed** (`koine/ranking.clj:42-43`) | yes | yes (per-shard) |
| R8 search | no | **yes** | optional |
| A1 publish outbound edges | **does not exist** | yes | yes |
| A2 enumerate inbound | **cannot exist** (no push path) | yes | yes |
| A3 link assent (cross-boundary) | no (locally it is just `kb_link`) | yes | yes |
| A4 transclude | no | yes | optional |
| A5 materialize / share | **partly** — `guard-share!` needs root/`all` (`mcp.clj:1307-1318`), which is a context guard, not a permission | yes | **yes** (a retention right is the one that must not be forgeable) |
| A6 contribute | **no** — dispatch is by tool name only (`mcp.clj:1390-1465`) | yes | yes |
| A7 administer | no | yes | **yes** |
| A8 resource acts | **partly** — `*max-fill-per-call*` bounds `kb_embed` (`mcp.clj` budget vars) | yes | no |

No wishful cells: the two "partly"s are per-cosmos or context guards, not per-caller rights.

---

## 6. Minimum viable enforcement slice

> ### 6.0 What LANDED (2026-10-15, identity P2) — and what did not
>
> Three of §6's four items are in (two of them in a different SHAPE than proposed), and the
> fourth only partially; the design record is [`identity-model.md`](identity-model.md) §8 P2
> and §11, and the code is the pure `knowledgebase.grant` plus one gate in `mcp/call-tool`.
>
> - **Item 1 — per-grantee grants.** LANDED, but **NOT in the registry EDN.** The proposal
>   below put grants in `KB_KOINE_EDN`'s per-key-id maps; the maintainer's P1 config decision
>   (one env var, one grammar: `KB_PRINCIPALS_EDN`, `identity-model.md` §3.1) makes that the
>   wrong home — `trust-from-config` iterates every key and throws on a non-key-id, so a
>   `:grants` slot would need that reader partitioned — and grants are OUR callers, not remote
>   peers. A grant is instead an ordinary **PIECE** of kind `:grant`, admitted through
>   `kb_admit` and superseded with `kb_fork`: content-addressed, citable (`kb_hyle_get`),
>   enumerable (`kb_by_author`), and revocable by SUPERSEDING, which answers M4's "superseding"
>   option with real machinery instead of a flag.
> - **Item 2 — evaluate where policy already is.** LANDED for the **local** surface only: one
>   gate in `call-tool`, reusing `mutating-call?` as the verb axis (`:write` for every mutating
>   call, `:read` otherwise). The cross-cosmos handler seam (`koine.clj:253-267`) is unchanged;
>   §7's Q7 is answered "the tool dispatch, for now".
> - **Item 3 — the typed refusal: THE CAUSE CHANGED.** Not `:insufficient-trust` (that keyword
>   and payload belong to the peer-tier link gate, `koine.clj:131-137`) but **`:not-granted`**,
>   carrying `{:op :needs :requester :on-behalf-of :target :held :required}` — self-describing,
>   and `:required` is the wire spelling of the grant that would fix it. Reasoning:
>   `identity-model.md` §11.2. Two meanings under one keyword is an ambiguous cause.
> - **Item 4 — an audit record.** PARTIAL by design: a granted write records its delegation
>   chain (`:actor` / `:on-behalf-of` / `:authority` / `:verb`) in the cosmos's `:authority`
>   side map and echoes it on the result. There is still **no persisted, tamper-evident log** —
>   that is P3, and `iso27002-assessment.md` R5 stays open.
> - **Authority records do not travel.** A `:grant` arriving from another cosmos — in a
  materialized window, or among a link end's fetched payloads — is REFUSED at the import
  boundary (`:imported-grant`) with nothing written, because a peer's bytes must not be able
  to mint a verb for one of our principals (the bytes would be indistinguishable from a local
  grant on the next boot). The cost is stated: a peer whose cosmos holds grants cannot have
  its content materialized — resolve report-only shows it instead.
- **Deferred, and named (not half-built):** cryptographic grant issuance and peer
>   acceptance (nothing in the tree can sign arbitrary bytes; the server holds no private key —
>   `identity-model.md` §11.1); the R/A verb ladder and its presets (§2/§4 here — this slice
>   has two verbs); per-requester budgets (M3); and any cross-cosmos grant evaluation.
> - **The honest claim is unchanged from the paragraph at the end of this section:** policy
>   discipline, not security. The requester is verified now (P1), but a grant is an unsigned
>   operator-local record, so it is exactly as strong as the cosmos artifact's integrity.

**Candidate, to evaluate — not a recommendation to build** (kept as written; §6.0 records
where the landed slice departs from it):

1. **Per-grantee grants in the existing registry EDN.** Extend the shape already parsed at
   `store/koine.clj:10-21` / `:38-42` from `{"<key-id>" {:path … :policy …}}` to carry a
   grant set per requester, e.g.
   `{"<key-id>" {:path "b.edn" :policy :default :grants {"<requester>" #{:resolve :search}}}}`
   `[INFERENCE]` — new config, no new storage. Malformed config must still throw at boot, as
   it does today (`store/koine.clj:19-23`).
2. **Evaluate it where policy is already evaluated** — the handler-seam context
   `{:requester :ref :key-id :topos :aspect}` (`koine.clj:253-267`) for cross-cosmos verbs,
   and a local check in `call-tool` (`mcp.clj` dispatch) for the local surface.
3. **A typed refusal** in the Koine convention — naming the verb, the requester and the target,
   returned as a value, never thrown (`koine.clj:182-191`,
   `koine/ranking.clj:32-35`).
4. **An audit record.** The cheapest honest form is a stderr line beside the existing error
   logging (`iso27002-assessment.md` 8.15); a *persisted* record depends on the audit work
   that does not exist (5.28, **R5**).

**What it buys, stated plainly:** **policy discipline, not security.** The requester is still
`initialize`-params-supplied (`mcp.clj:1519-1522`), so a caller can claim to be anyone, and
the bearer token is still one shared secret (`SECURITY.md:35-38`). The slice makes intent
explicit and testable, gives the operator a lever and a vocabulary, and produces the shape
that a verified identity can later plug into — nothing more. It must not be described as
access control until §1's middle rung exists.

---

## 7. Open questions for the maintainer (decision-shaped)

1. **Is search ever a public right?** R8 is the highest read; do we ever want an anonymous
   caller to have it, or is it always at least `:named-reader`?
2. **Are grants per-cosmos or per-subgraph?** The policy context can already scope by ref
   and topos (`koine.clj:65-67`), but the config cannot — do we expose subgraph scoping, or
   keep grants whole-cosmos and use *separate cosmoi* as the unit of isolation?
3. **Does materialization require a consent or licence record?** The per-source `:license`
   is recorded (`anagnosis.clj:232-237`) but never enforced. Should A5 check it, and is a
   refusal the right answer or a recorded exception?
4. **How do revocations propagate with no push-back path?** Pull-side means the remote may
   keep serving until it next asks. Is that acceptable, and does it change what A5 may mean?
5. **Who is "a user" when the actor is an agent — the agent, its operator, or both?** The
   grant must name one; the audit will want the other.
6. **Is existence disclosure the deliberate default for remote refs?** It is today
   (`koine.clj:92-100`). Confirm or change.
7. **Where is the single enforcement point — the handler seam, the tool dispatch, or both?**
   Federation policy lives at the seam (`koine.clj:250-267`); the local surface has none.
8. **Are grants themselves public?** A grant is a piece; pieces are enumerable — see
   `security-hardening-spec.md` §14.
9. **What is the unit of a budget — the session, the requester string, or a verified key?**
   (`koine.clj:161-167`; `koine/ranking.clj:42-43`.)
10. **May a denial be distinguishable from an empty result?** (§3/M7.)
11. **Is the local MCP surface in scope for the same vocabulary now, or only the Koine
    boundary?** The rank-1/rank-2 gaps in `security-hardening-spec.md` §10 argue for both.
12. **Who may administer the registry and change a policy** — and is that an operator action
    or an API action (A7)?

**What the P2 slice (landed) answers, and what it does not.** Recorded here rather than by
rewriting the questions, which remain open where they are still open:

| Question | P2's answer |
|---|---|
| Q2 — grant scope | **A verb set per grantee on ONE named surface** (`:target "local"`). Subgraph scoping (by ref/topos/kind) is NOT exposed: grants are surface-scoped, and isolation is the cosmos. A cross-cosmos `:target` is a later slice |
| Q4 — revocation with no push path | Unchanged for REMOTE effects, but the LOCAL lever is now real: superseding a grant takes effect on the next request in this process, because the gate re-derives what is in force per call and caches nothing |
| Q5 — who is "a user" when the actor is an agent | **The agent — the principal that signs.** The chain recorded on the write keeps BOTH (`:actor` and `:on-behalf-of`), which is what the audit wants |
| Q7 — where is the enforcement point | **The tool dispatch** (`call-tool`), for the local surface. The cross-cosmos handler seam still evaluates only its disclosure/trust predicates — a cross-cosmos grant gate is NOT landed |
| Q8 — are grants themselves public? | **Yes, by construction**: a grant is a piece, so it is enumerable (`kb_by_author`, `kb_page`) and readable (`kb_hyle_get`). That is the deliberate price of content-addressing it |
| Q9 — the unit of a budget | Still NOT answered: no per-requester budget exists; grants carry verbs only, never counts |
| Q11 — is the local surface in scope | **Yes**: the local surface is where P2 gates. Once a grant is in force, reads AND writes are deny-by-default |
| Q12 — who may administer | Answered NEGATIVELY and stated as a limit: administering grants is the `:write` verb, not a distinct right. A7 is still a proposal |

---

## 8. Cross-reference, stated once more

`docs/research/security-hardening-spec.md` is and remains the **authn and threat-model**
document — actors, adversaries, the missing-authz backlog and its phasing. This file is the
**authorization-granularity companion**: the verb vocabulary, the axes that modify it, the
presets, and what can be enforced before the authn work lands. Neither substitutes for the
other; §6 here is deliberately the smallest thing that can move one right from advisory to
enforced, and it is explicitly *not* security until `security-hardening-spec.md`'s identity
work does.

Related reading: `docs/research/inclusion-design.md` (existence ≠ inclusion ≠ participation;
why a reverse index must stay derived and bounded), `docs/research/federation-sketch.md`
(transcopyright: reference-only participation keeps revocation meaningful),
`docs/research/federation-semantic-sketch.md` (D1–D3: no vector crosses a boundary; the
oracle is probeable and needs a per-requester query budget), `SECURITY.md` (the shipped
limits), `docs/MCP.md` (the 27 tools these verbs map onto).
