# Typed syndesmoi — relation types and relation instances as pieces (Revision 2)

**Status:** DESIGN ONLY (row `qitem-20261119151157-490caa58db132a0c`). **Revision 2 supersedes
Revision 1's edge-attribute framing** (`04d846e`), per the maintainer refinement of 2026-11-19:
connections are **reified PIECES with two ordinary links**, not attributes on an edge. Revision 1's
re-key section is dissolved (nothing moves) and replaced by the **fold view** as the hardest
question; the measurement that section carried is kept as evidence in Appendix A.
**Anchor revision:** `7d6c041`. No wire change, no core edit.
**Lineage:** Nelson's typed trails. The refinement cites "trales-as-documents" to
`docs/research/xanadu-lineage.md`; **that note carries no trail/trales content** — and the
instrument is stated so it reproduces: `grep -wi 'tral'` → 0, `grep -wi 'trail'` → 0, `grep -wi
'trales'` → 0 (word-boundary matches; the file is unchanged from `7d6c041` through the revision
this note was written at). A RAW `grep -c 'tral'` returns **1**, and it is the substring inside
"cen**tral**" at `:41` — which is why the word-boundary form is the one cited: a reader who runs the
plain substring grep sees a hit and would rightly discount a "returns none" claim. What the note
does carry is `:57`: links are "of any data type; every document may contain links of any type
including transclusions" — the plan, not the shipped machinery. Recorded as a gap, not smoothed
over.

---

## 1. Relation-instance pieces — identity, dedup, collision

**Shape.**

```clojure
{:kind :relation-assertion            ; app-registered kind, explicit identity recipe
 :title "supersedes"                  ; display only
 :payload nil                         ; see §6: an assertion is not content
 :relation "<relation-type topos>"    ; the meaning (a :relation-type piece, §8)
 :from "<topos>"                      ; ORDER-AWARE: (A,B) ≠ (B,A)
 :to   "<topos>"
 :demiourgos {:name "example/records"}   ; the FIRST asserter; provenance of record
 :notes "…optional…"}
```

**Identity recipe — explicit, NOT `:default`:**

```
relation-assertion|<relation-type topos>|<from>|<to>
```

Three properties, each with a reason:

- **Author-excluded.** The `:default` recipe digests `kind|name|payload` and therefore the
  `:demiourgos` NAME (`dispatch.clj:25-34`). Using it would make two authors' assertions of the
  same `(type, from, to)` two addresses — which destroys the one thing the piece is for: the
  store would be unable to say "the same statement, asserted twice". Author-exclusion is the same
  choice the entity kinds made (`types/entity.clj:19-35`: an entity is one address whoever
  records it), and the FIRST `:demiourgos` stays as the provenance of record.
- **Order-aware.** `from` before `to` in the digest: "A supersedes B" and "B supersedes A" are
  different statements, and a symmetric digest would silently merge them.
- **The relation field is the TYPE's topos, not its name.** A type's meaning is its piece; a
  string name would let two apps mean different things by "mentions" and collide.

**What digesting gives — exactly, and no more:**

- **Dedup**: the same `(type, from, to)` asserted twice is one piece. Re-admission with a byte-
  identical piece is idempotent (`admit-hyle`, `demiourgia.clj:284-324`: `(= current piece')` →
  `(ok (c/admit …))`).
- **Collision semantics**: a DIFFERENT piece at the same address (e.g. a retry that adds a field)
  is refused `{:collision <topos>}`, and the existing address is the refusal's value — a caller
  can see that the assertion is already present. That is the same blind guard every kind gets;
  nothing special is claimed for assertions.
- **A deterministic retry**: the same inputs mint the same address forever (§5's idempotence).

**What digesting does NOT give**: who corroborated it. Two authors cannot land twice at one
address, so *a second independent assertion must be a different piece* — that is §2's job, and it
is why the identity must exclude the author rather than merely not minding it.

**Verdict:** `:relation-assertion` is a registered app kind with the explicit, author-excluded,
order-aware recipe above; dedup by address, blind `:collision` on a differing piece, retry
deterministic by construction.

**One precision on "registered":** `register-entity-kind!` is NOT the API for this kind — it
installs the `(type, normalized value)` recipe, which is the entity family's shape. The assertion
kind registers a `defmethod d/topos-of :relation-assertion` (and a `:render`) in its own namespace,
which is the dispatch table's existing extension path (`dispatch.clj:5`: an app's kinds live in its
own namespace, no core file touched).

## 2. The edition-chain corroboration home

The anastomosis gap (the design of record's `:30`; `docs/research/corroboration-gating-2026-11-19.md`)
finally gets a **data location** — on the assertion piece, app-side and cooperative per the
maintainer ruling:

| act | mechanism | what the graph records |
|---|---|---|
| **independent assertion** | `kb_fork` of the assertion piece: an `ekdosis` child whose payload is the claim note and whose `:demiourgos` is the second asserter (`demiourgia.clj` `fork-ekdosis`) | a second piece at its own address with `:ekdosis :parent` = the original; the parent gains an alternative (`c/alternatives-of`) — "the same statement, asserted independently, by a distinct author" |
| **echo (same author)** | re-admits the identical piece, or forks with the same `:demiourgos` | **no-op / not corroboration**: the identical re-admit is idempotent (nothing new is written); a same-author fork is mechanically allowed but the app-side policy does not COUNT it (distinct `:demiourgos` keys required, the corroboration note's default) |
| **retraction** | a fork whose payload declares itself withdrawn: `{:status :withdrawn :reason "…" :demiourgos …}` | the withdrawal is an EDITION, never a deletion: the assertion and its history survive, and the fold view (§4) reports the assertion as withdrawn with the reason and the withdrawing author |

**Why the fork and not a new piece linked sideways**: `fork` is the repo's existing verb for "a
divergent claim about the same subject, recorded with its own author and left as an alternative"
(`:edition-of`/`:ekdosis` machinery, `demiourgia.clj`; the parent cosmos value is untouched, the
docstring states "alternatives coexist"). Reusing it costs nothing and inherits the adoption and
`alternatives-of` semantics for free.

**What this does NOT do**: it does not make the independence check server-side. The fork is
mechanical; whether the two authors are independent (distinct principal keys, disjoint lineage,
no copy) is the app-side policy the corroboration note already argues. The note's `:refusal`
piece remains the place for a *refused* corroboration; this section supplies the address where a
*recorded* one lives.

**Verdict:** the edition chain of the assertion piece IS the corroboration home — fork to assert
independently, no-op for an echo, withdrawn-edition to retract; the independence gate stays
app-side.

## 3. Multi-typing = N instance pieces per pair

"No relation on an edge" now means: **each `(type, from, to)` is its own piece**, therefore:

- **independently addressed** — §1's recipe;
- **independently versioned** — §2's edition chain per assertion, not per pair;
- **independently removable** — and "removal" has two honest spellings, which must not be
  conflated: (i) **retraction** — a withdrawn edition, the statement is still there and says it
  was withdrawn; (ii) **unlinking** — dissolve the two syndesmoi that reify the motif, after which
  the fold view no longer reports it (the piece remains as history, unreachable from its ends). A
  client that wants "gone" says which it means; the store never deletes.

A pair with N types is N assertions; the fold view (§4) aggregates them at read time. There is no
"the" relation of a pair, and no ordering among the types beyond their addresses.

**Verdict:** N instance pieces per pair, each with its own identity, editions and removal
semantics; the pair holds no relation state of its own.

## 4. The new gate — the FOLD VIEW

**The problem.** Reification turns one edge into two edges through a node. Every consumer that
wanted "who does A point at" now has to: find the assertion pieces whose `from` is A, follow each
to its `to`, and join the assertion's author/editions. If consumers hand-roll that, they diverge —
this repo has the receipts: the board's local body-match union had to be removed as an app-side
invention; the F20 hint exists because a caller reconstructed a shape from a payload; and
`kb_links_from`'s bare-topos contract is documented precisely because scripts came to depend on
it.

**Option (i) — a SURFACE operation.** A read verb (e.g. `kb_relations {topos, direction: out|in|both,
relation?: <type-topos>, include_withdrawn?: false, limit, offset}`) that performs the fold
server-side and returns, per assertion, `{from, to, relation, assertion-topos, author, editions
[{topos, author, status}], withdrawn?}`. Cost: a new tool (wire), a derived index to avoid an O(hyle)
scan, invalidation, bounds, tests. Benefit: one fold, bounded, consistent, and reusable by
`kb_stats` (§6) and the crawl consumers; the repo's precedent is exactly this shape — the
inclusion index and the `:spans` index are derived server-state maps invalidated on write
(`inclusion.clj:74`; `cosmos.clj` `:spans`), and `kb_cite`'s bounded crawl was built rather than
left to clients.

**Option (ii) — a DOCUMENTED CLIENT CONVENTION.** The docs say: search the assertion kind, filter
by `from`, follow `to`. Cost: zero core code, zero wire change — but N implementations, N
divergences, no bounds (a scan over a large cosmos is a client's problem), no shared withdrawal
logic, and no place to put the index. This is the option the repo has repeatedly regretted.

**Recommendation: (i), a surface fold with a derived, write-invalidated index** (server state,
like inclusion; sidecar only if measured to matter). The wire shape is a maintainer decision; the
*requirement* that it exists is not: the fold is the only way the reified form stays usable at the
consumers the refinement names (crawl, backlinks, `kb_stats` by kind, the arc rendering).

**What the fold must do about partials** (§5): report an assertion of a pair only when BOTH of its
links are present; an assertion with one link is invisible to the fold (and findable by kind for
repair). This is what makes the write order safe.

**Verdict:** fold is a SURFACE operation with a derived index; client conventions rejected;
partial motifs are excluded by the fold, not repaired by it.

## 5. Atomicity over `admit` + two links

The write sequence over the existing surface (`kb_admit`, `kb_link`) and the `defer`/`if-match`
flags (`mcp.clj:240-247`; `defer` skips the per-write flush, `mcp.clj:2392` — it batches
persistence, it does not make two calls a transaction).

**Order that cannot leave a half-reified motif READABLE:**

1. `kb_admit` the assertion piece (no links yet).
2. `kb_link {from: assertion, to: B}` — the "inside" half.
3. `kb_link {from: A, to: assertion}` — the publish half.

prefix states, with the fold's rule from §4:

| failure after | state | visible to the fold? | repairable? |
|---|---|---|---|
| step 1 | assertion exists, no links | **no** (no pair) — findable by kind/`kb_search` for repair | yes: run 2-3 |
| step 2 | assertion→B only | **no** (one end missing; the fold requires both) | yes: run 3 |
| step 3 | complete motif | yes | — |

The publish-last rule is the safe direction: the only *incomplete* state a reader can see is
"nothing", never "A points into a hole". (The reverse order — link `A→P` first, then `P→B` —
publishes a dangling motif for one call; that is why it is not the recommended order.)

**Idempotent retry proof.** The identity recipe is deterministic (§1), so re-running step 1
re-admits the SAME piece: identical → idempotent `OK` at the same topos (`admit-hyle`). Links are
set memberships (`cosmos/link`, set `conj`), so re-running 2 and 3 is a no-op. Retrying the whole
sequence from any prefix therefore converges to one motif — **provided the retry supplies a
byte-identical piece**; a retry that adds a field is a DIFFERENT piece and is refused
`{:collision …}` (deliberately: the identity is the claim, and a claim that changed is a new
edition, §2, not a retry).

**`if-match`.** Passing the generation read after step 1 to both links refuses a write against a
stale cosmos: a concurrent writer makes the CAS stale and the client re-reads and retries (§the
CAS semantics in `store/cas.clj`). That is "no silent lost update", NOT multi-call atomicity — and
the ordered prefix table above is the answer to the difference.

**Verdict:** admit → link assertion→B → link A→assertion, publish last; every prefix is invisible
to the fold; retries converge by deterministic identity plus set semantics; `if-match` guards
concurrency, not atomicity.

## 6. Stats and kind classification

Relation hyle must not inflate content metrics, and must not be searchable noise:

- **Search**: the assertion carries **no payload**, and its explicit recipe makes that legal
  (`empty-identity` is scoped to non-explicit recipes, `demiourgia.clj:248-282`). With no visible
  text it is not indexed by zetesis, and the `:unsearchable` WARNING does not fire for it — that
  note only triggers for `:block`/`:source` (`mcp.clj:1662-1692`). A corroborating EDITION that
  carries a claim note HAS text and is searchable — correctly: the note is a statement, the
  assertion is not.
- **Stats**: `kb_stats` already reports `:by-kind` frequencies alongside `:topos`
  (`facade.clj:640-652`). The relation population is therefore ALREADY visible as
  `(:relation-assertion by-kind)` / `(:relation-type by-kind)`; what is missing is one additive
  derived count so readers do not each subtract by hand — the same "fold" argument as §4:
  `:content-hyle` = `:topos` minus the relation kinds (and, optionally, `:link-arcs` gains a
  relation breakdown). One field, one place.
- **`kb_hyle_get` and `kb_cite`**: an assertion is addressable and citable (it has an address and
  a title); its rendering is empty, which is honest — the statement is in its LINKS.

**Verdict:** assertions are payload-less and unsearchable by construction; the population is
legible through `:by-kind` and one added `:content-hyle` field; no relation hyle pollutes content
search or content counts.

## 7. Non-unification with methexis

They are two different questions that share machinery, and the distinction survives:

| | methexis (participation) | relation assertion |
|---|---|---|
| says | **the same content is knowably HERE** (an extent of a source, at a new place) | **a statement ABOUT two things** (A relates to B by a type) |
| identity commits to | the EXTENT `(source, off, len)` — RULED, `document-content-relations.md` §10.5 | the triple `(type, from, to)` — §1 |
| author | no `:demiourgos` of its own; the arrangement supplies it structurally (§10.5 "the authorship gap, named") | the FIRST asserter in the piece; corroborating editions each carry theirs (§2) |
| authored by | the arrangement that holds it | the asserter |
| cross-store | content reference, no payload | a statement; the NAME crosses, the payload does not (rev. 1 §6, retained below) |

Merging them into one "relation" kind would either lose the extent (making "the same content
here" unavailable) or lose the statement (making "A supersedes B" unstateable). The shared
machinery — admit, links, editions — is why they CAN be built from the same primitives; sharing a
mechanism is not sharing a meaning.

**Verdict:** not unified. Participation stays the extent relation with its §10.5 ruling; the
assertion is a new, distinct kind with its own identity and authorship.

## 8. Type pieces vs instance pieces — two kinds, linked

- `:relation-type` — the schema/meaning: `{name, domain, inverse, notes}` (rev. 1 §1, retained).
- `:relation-assertion` — the occurrence: §1.

**And the schema edge is a real edge in the graph**: every assertion carries a third link —
`kb_link {from: assertion, to: relation-type}`. Costs one write per motif; buys
`backlinks_of(type)` = the population, O(1), with no scan. Type supersession is itself an
assertion (a `:supersedes` assertion whose `from`/`to` are TWO `:relation-type` pieces) — so the
schema evolves through the same machinery, and a reader can ask "which type supersedes which"
with the same fold.

**Verdict:** two kinds, linked; the type→instances population is a backlink, not a scan; schema
evolution reuses the assertion machinery.

## 9. Consumers and reconciliation

- **The arc strand** (cited `389bdb67`, **not on this host** — searched `~/apps/*`, `~/EpicIntel`,
  `~/openrig`) gets what it was missing twice over: honest labels (the type pieces) **and real
  addresses to draw** (each assertion is a node with two ends), instead of client conventions over
  bare edges.
- **The board's supersession** (v2 → v1, measured as ONE bare edge today, `9faed050…` →
  `9aeaac27…`, backlinks `c33f37…`, `19b20c…`) becomes a `:supersedes` assertion piece with an
  edition chain if anyone corroborates or retracts it.
- **Reconciliation with `document-content-relations.md`**: the memo's three-way split stands —
  membership intrinsic (`:sequence`), authored attachments (now reifiable as assertions),
  derived inverses never pieces. The reification does not migrate any existing edge: legacy edges
  stay bare and untyped (retained validation posture below), and a consumer that needs a label
  mints an assertion beside the legacy edge. Typing is ADDITIVE at the data level; the one thing
  that changes shape is what `links_from` shows once assertions are used (it shows the assertion,
  not the far end) — the §4 fold is the agent remedying that, and the wire-shape decision belongs
  to the maintainer.

**Verdict:** all three consumers gain addresses and labels; the memo's split stands unchanged;
legacy edges are not migrated and not re-keyed.

---

## Retained from Revision 1 (still valid; not contradicted by the refinement)

- **Domains as pure data** (rev. 1 §2): a type's `:domain` stays a closed predicate vocabulary
  read from stored state, never a validator function (the load-locality hazard,
  `demiourgia.clj:30-34`, `types/entity.clj:155-161`); where a needed predicate needs world
  knowledge, it is a named limit.
- **Validation posture** (rev. 1 §5): when BOTH ends of an assertion are local and visible, the
  domain check is enforceable at assert time with `{:relation-domain-mismatch …}`; legacy untyped
  links stay default-open; requiring anything for legacy edges is a policy call, recommended
  against.
- **Cross-store** (rev. 1 §6): the relation NAME crosses as metadata on the edge/assertion, the
  type PIECE's payload does not (D1 untouched); validation is lazy with an honest
  `:domain-unverified` flag until the type is materialized locally.

## Appendix A — the superseded framing, kept as evidence

Revision 1 proposed the relation as an attribute on the existing edge. It was superseded by the
refinement (reified pieces). Its measurement remains valuable and is why the reified form is
purely additive:

> `:links-fwd` is `{topos #{topos}}` inside the cosmos value (`cosmos.clj:20-21`); `cosmos/link` is
> a set `conj` (`:344-352`); measured read-only on the live board store (2026-11-19): **107 forward
> keys / 120 edges, no edge carrying any attribute**. The edge has NO address and no digest — so
> reification adds hyle and links and moves nothing; there was never an address to re-key. Set
> idempotence verified in memory (`c/link` twice → `identical?` true).

## Decisions waiting at the maintainer's gate

1. **The kind names and their home** (`:relation-type` / `:relation-assertion`): app namespace
   (recommended) vs core built-ins.
2. **The fold view's wire shape** (new `kb_relations` tool vs additive fields on
   `kb_links_from`/`kb_links_backlinks`) and whether the derived index lives in server state or
   the sidecar.
3. **The `:content-hyle` stats field** (additive derived count).
4. **Retraction semantics**: withdrawn if ANY descendant declares it, or only the head of the
   chain? (Recommendation: any descendant; it is monotone and cannot be un-withdrawn by a later
   fork, which matches pieces-are-immutable.)
5. **Whether a domain is required on a type at all** (a type with no domain is "open" — the
   refinement does not say; recommended: allowed, documented as open).

## Evidence

- Code, `7d6c041`: `dispatch.clj:25-34` (`:default` recipe — author in the digest), `:158-160`
  (render); `demiourgia.clj:30-34` (load-locality), `:248-282` (`empty-identity` scope),
  `:284-324` (`admit-hyle`, collision/idempotence), `:371-406` (`tie-syndesmos`),
  `:408-429` (`dissolve-syndesmos`), fork path (`fork-ekdosis` defn: explicit/derived child,
  alternatives); `cosmos.clj:18-21`, `:344-372`; `mcp.clj:240-247` (`kb_link` + `defer`),
  `:1662-1692` (`unsearchable-note`, `:block`/`:source` only), `:1883-1905` (koine end
  resolution); `facade.clj:640-652` (`cosmos.stats` `:by-kind`); `store/cas.clj:1-80`;
  `types/entity.clj:19-35`, `:155-161`; `inclusion.clj:74` (derived-index precedent).
- Docs: `docs/research/document-content-relations.md` §2.1-§2.3, §10.2, §10.5, §10.9;
  `docs/research/corroboration-gating-2026-11-19.md` §1-§3; `docs/research/xanadu-lineage.md:57`.
- Live, read-only (board store): 107 forward keys / 120 edges, no edge attributes; v2
  (`9faed050…`) → v1 (`9aeaac27…`); backlinks `c33f37…`, `19b20c…`.

---

## GATE RESOLVED (2026-11-19)

The six decisions were resolved through the MAINTAINER's own queue rows —
`sourceSession: example/omp-director`, created 18:17:03Z, NOT authored by
`direction-integrator`:
`qitem-20261119181703-c5bf5088e8aa7748` (D1/D4/D5) and
`qitem-20261119181703-572c9025b39aecef` (D2/D2b/D3), whose bodies quote the decisions.
The row bodies are the channel this seat holds; they are named with their `sourceSession`
here so a reader can check the provenance instead of trusting this heading, and so
"the director's rows" is never read as a claim about the integrator's own work. Recorded in substance, with the
consequence each one carries.

- **D1 — kind names and home: resolved.** The relation kinds live in an APP namespace
  (`knowledgebase.types.relations`), **loaded at deployment boot**; the core stays
  relation-blind. This is a DEPLOYMENT obligation, not a code-location preference: a
  writer-side-only registration makes a FRESH stock boot derive a different address and
  REFUSE the store (the show-case's R2 probe). Acceptance is that probe verbatim — admit
  in one process, a fresh process with the stock boot path verifies the store — and it is
  a permanent regression (`test/knowledgebase/relation_kinds_test.clj`).
- **D2 — the fold is additive wire, and the implementation had to make "additive" mean what
  it says.** `kb_links_from` / `kb_links_backlinks` carry the folded relations
  (`{relation-type name, other endpoint, direction, withdrawn?}`) **only when the caller
  asks (`include-relations`)**; the DEFAULT answer is the bare vector, always. Reason,
  measured: a vector→map change is a TYPE change, not an additive field — the showcase
  client (`hartig --once`) exited 1 with `ShapeError: kb_links_from returned dict, expected
  a vector` on the unconditional shape. With the opt-in, TWO measurements, two clients,
  both stated with their tree:
    - the SHIPPED client (`e3bd799`, archive-extracted, no edits): `--once` exits 0 on the
      rebuilt store — the crash face is closed; `--crawl Willetts` returns
      `leaves: [], refusals: []` — the crawl face is NOT fixed by the wire (measured by
      direction-integrator);
    - the researcher's WORKING-TREE client (uncommitted edits that pass
      `include-relations` and use `relation-type`/`direction`): `--crawl Willetts --json`
      exits 0 with leaves (`e5feead…`, "authored-work: Willetts (1971)") at HEAD
      `6a98687` — the crawl face is fixed BY THE CLIENT, not by the wire, and becomes
      shipped when that client lands (measured by research-cosmos-researcher).
  So the honest sentence is: the wire no longer crashes an unchanged client; the graph
  classifies only when a consumer asks for the fold AND uses the classification fields.

  **The sequencing consequence belongs beside D2/D2b for the maintainer:** an OPT-IN fold
  is INERT until a consumer asks. The defect that motivated the decision — assertions
  surfacing as mentions, crawls returning assertion pieces — is **unblocked**, not fixed.
  TS3 must make the client pass `include-relations` and use `relation-type` +
  `direction`, and must not be closed on "the demo runs again".
  **This is a ratification item** alongside D2b: the field is additive in
  the sense that no existing answer changes, not in the sense of a new key inside an
  existing type.
  **`direction` is SUBJECT-RELATIVE** (`:from` / `:to`): it names the role the queried
  piece plays in the assertion, so a consumer holding P learns which end of the relation P
  is without reading any payload — "P is the from end" and "P is the to end" are
  distinguishable, which is the property the decision exists to guarantee.
- **D2b — the fold index lives in SERVER STATE**, built at boot (the `inclusion.clj`
  precedent); rebuild-on-write kept cheap or lazy under a named flag; **no sidecar**.
- **D3 — `kb_stats` gains `:content-hyle`**: hyle excluding relation architecture (types
  and assertions), reported beside the totals so crowding metrics read honestly.
- **D4 — retraction is MONOTONE**: an assertion is withdrawn if ANY descendant edition
  declares withdrawal, and a later fork cannot un-withdraw it; rendering exposes the head
  and the withdrawing edition (`withdrawn-info` names `:at` and `:reason`).
- **D5 — domains are OPTIONAL and may be OPEN** ("the app does not constrain the
  endpoints"), documented by the type itself (`pr-str`-canonical domain, or `"open"`).

**Consequence of D1 that the implementation measured, and this note must not bury:** a
store whose relation pieces were admitted BEFORE the recipe shipped (the show-case's 16
assertions and 2 types, hand-rolled under `:default` with prose payloads) is now REFUSED by
the stock boot — `bin/cosmos verify` exits **4** with
`store-boot: {:kind :relation-assertion}` and a topos/derived mismatch. Pieces are
immutable and there is no delete, so such a store cannot be repaired in place: its relation
hyle must be RE-AUTHORED into a fresh store under the shipped recipe. The show-case store
is a derived, gitignored artifact (`target/hartig-mycology/cosmos.edn`), so the remedy is a
rebuild by its owner, not a migration of history.

**D2b — FLAGGED AS A RATIFICATION ITEM, not silently deviated from.** The shipped fold is
ADJACENCY-LOCAL: the assertions touching a topos are its own forward and backward
neighbours, so the fold is O(degree), not O(hyle), and the specified boot-built
server-state index would be a second structure to invalidate for no read benefit (no
sidecar either way). The deviation is recorded in the TS2 commit and PROGRESS for the
maintainer; if the index is required, it is a FOLLOW-ON ROW on top of the same wire
shape, not a rework of it.

**Re-measurement contract (stated before it happens, so the second number is comparable
to the first rather than merely later).** The real-store number will be produced with the
same instrument as the purpose-built one:
- the SAME 16 assertions and the SAME endpoint: for each from-end `P`, ONE
  `kb_links_from {topos: P}` call, whose `:relations` vector must carry exactly one entry
  per assertion with `:from`-role `P` — type name, other end, `:direction :from`,
  `:withdrawn?` state;
- the same call repeated must return identical bytes (determinism);
- `kb_stats` `:content-hyle` and `:by-kind` quoted beside `:topos` on the same store;
- every quoted number NAMES ITS STORE: "purpose-built fixture (16 motifs)" vs
  "rebuilt showcase". The fixture stays as the unit test after the re-measurement.

**Real-store measurement (rebuilt showcase, 2026-11-19).** Measured by
`research-cosmos-researcher` on `target/hartig-mycology/cosmos.edn` after its rebuild, and
quoted here with the instrument that produced it: `stats` →
`{:topos 113, :content-hyle 95, :link-arcs 99, :syntagmata 10, :by-kind {:fact 31,
:mapping 10, :methexis 31, :person 13, :relation-assertion 16, :relation-type 2,
:syntagma 10}}`; `verify` → `{:status :ok, :verified true, :hyle 113}`, exit 0, fresh
stock process; the 16 motifs answer 16/16 from the from end with `:direction :from` AND
16/16 from the to end with `:direction :to`; types correct (`authored-work` ×15,
`studied-topic` ×1); `:withdrawn? false` throughout (no withdrawal in that store, so D4
rests on the unit test, not on this measurement); two identical calls byte-identical for
all 16; a relation-free 4-piece store answers the bare vector, no `:relations` key. The
fold calls were made over MCP, because **the CLI has no links verb** (my step-3
instruction named `bin/cosmos links-from`, which does not exist — corrected). This number
is the REAL-STORE one; the purpose-built fixture's is in the tests.

**Implementation note on editions (measured while building TS1):** the BASE assertion keeps
the author-excluded `relation-assertion|<type>|<from>|<to>` recipe (D1). An EDITION appends
`|<parent>|<author>|<payload>`, because two measured defects exist without it: a fork
without the parent component derives the PARENT's own address and `c/fork` **overwrites the
parent in place**, and without author+payload two different claims about one parent share an
address, so a later non-withdrawn sibling silently erases a withdrawal. Both are the
repo-wide ekdosis rule (`:edition-of` is inside the child's identity) applied to assertions,
and both are pinned by tests.
