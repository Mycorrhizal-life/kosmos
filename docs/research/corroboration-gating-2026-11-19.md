# Corroboration gating in a content-addressed store

**Status:** DESIGN ONLY (row `qitem-20261119123741-f4161ad607e710d1`, directive
`example/omp-director`, 2026-11-19). No code changes; the one place a core hook could be
argued for is marked for the maintainer's gate and is NOT implemented here.
**Anchor revision:** `184ad5a` (line numbers below are read against that blob; a present-tense
claim is re-read, a historical one names its revision).

## 0. The question, and the one structural finding

The design of record (`docs/research/hartig-design.md:30`, amendment 2026-11-18) states plainly
that `:collision`-means-present is a **blind union**: the store fuses by content identity alone,
while the biology's anastomosis gates fusion by a self/non-self check, **one `het`-locus
difference suffices**, and an incompatible pair ends in compartmentation — *a recorded refusal*,
never a silent merge.

The question this note answers: what does compatibility-gated fusion mean **in a
content-addressed store**?

The answer turns on one structural fact, and every design decision below follows from it:

> **Fusion in this store IS content identity. Two byte-identical claims are not two pieces — they
> are one piece at one address. So "corroboration" between identical claims is unobservable by
> construction: there is nothing to gate, because there is nothing to compare. What can be gated
> is a *relation* between two *different* pieces that assert the same proposition, and a
> *refusal* of that relation when their provenances fail the check.**

Two consequences, and the rest of the note is their unpacking:

1. Gating cannot ride identity (the digest sees content, not who said it) — and it should not
   try: an identity recipe that folded provenance in would re-key every address and make the
   same fact land twice (the exact defect entity kinds deliberately avoid, §1b).
2. Therefore the gate lives **at the relation**, not at admit. The one event admit currently
   discards — a `:collision` refusal — is the cheapest place to start recording.

## 1. Where fusion happens today, and which layers are blind

| # | Layer | Code (as of `184ad5a`) | Blind or gated? | Enough information to gate? |
|---|---|---|---|---|
| a | **Identity (default family)** | `dispatch/topos-of :default` — `src/clojure/knowledgebase/dispatch.clj:25-34`: digests `kind|name|payload` (plus `|key` when `:demiourgos` has a `:key`) | **Blind by design**: the digest sees the content and the maker's *name*, never *who verified* it. Identical content from two authors derives the SAME topos. | The `:key` join (F1, same lines) is the one hook that already changes the address; it is NOT a compatibility check and reading it as one would be wrong (see §3). |
| b | **Identity (entity family)** | `types/entity.clj:83-103` (`topos-of-entity`), `types/entity.clj:114-201` (`register-entity-kind!`); docstring at `types/entity.clj:19-35` states the author is excluded | **Blind, and deliberately so**: identity is `(type, normalized value)`; the AUTHOR is not in it, so the same entity is one address whoever records it. | No. Gating on the identity would mean either folding the author in (re-keying, and the same entity at N addresses) or checking after the digest — the wrong shape twice. The other half is correct and should stay: the first `:demiourgos` is the provenance of record. |
| c | **Admit guard** | `demiourgia/admit-hyle` — `src/clojure/knowledgebase/demiourgia.clj:284-324`: identical piece → idempotent `OK` at the same topos; a DIFFERENT piece at an existing topos → `(err {:collision t})` | **Half-gated, and the half it keeps is the wrong half to keep**: it refuses a *different* piece (a real compatibility guard, bluntly) and it *forgets the event*; an *identical* piece from a second author silently succeeds and the store keeps only the first `:demiourgos` — the corroboration is not recorded anywhere. | Yes, enough: the refusal already names the existing topos in `:collision`, so a caller can construct the refusal record from the response alone with **zero new core state**. |
| d | **CAS (store)** | `store/cas.clj` — generation-based optimistic concurrency; a stale writer is refused `:conflict`; the generation advances BEFORE the snapshot (the safe direction) | **Blind**: it compares generations, not content; it refuses a *lost update*, never a *compatible* one. Its refusal is also not recorded in the graph. | Not relevant to compatibility; relevant as a *pattern*: a typed refusal (`:conflict {:expected … :actual …}`) that a caller can act on is what the fusion refusal should look like. |
| e | **Board (app-side)** | board CLI `post` passes `links=`/`transclusions=` to the server after the admit, validates addresses BEFORE it, and reports a refused relation in `failed` with exit 3 (`~/apps/agent-message-board/docs/netiquette-connections.md` §3.1-§3.3, implemented `5f6d567`) | **Gated, but at a different object**: it gates *connectedness*, not compatibility — the cheap structural proxy (§5). | It is the working proof that an app-side gate is expressible with today's surface. |

**One limitation the code makes explicit, and it matters for §4:** `kb_link` is an **untyped**
syndesmos — `cosmos/link` is `[cosmos from to]` (`src/clojure/knowledgebase/cosmos.clj:344-352`)
and the MCP schema (`src/clojure/knowledgebase/mcp.clj:240-253`) accepts only `from`/`to` (plus
`defer`/`if-match`). There is **no relation kind to validate against**, today. So a "syndesmos
kind + registered validators" is *not* expressible as-is; the relation's *name* must live in a
piece, and the edge only says "these two are related".

## 2. What a refused fusion should look like as data

The het-locus story says the compartmentation **is information**: the incompatible contact
happened, and the colony remembers it. So the refusal must be a first-class piece, not an error
string in a process that ends:

```clojure
{:kind :refusal                       ; app-registered kind; no core change
 :title "fusion refused"
 :payload                            ; the decision, in the piece, quoted by any later reader
 {:check    :provenance-independence
  :verdict  :incompatible             ; the biology's compartmentation
  :at       "<existing topos>"        ; the address both claims would share
  :attempt  "<claimed topos / payload digest>"
  :held     {:demiourgos "<first>"}   ; the provenance of record the store kept
  :claimed  {:demiourgos "<second>"}  ; the provenance that was refused
  :why      :same-principal-key       ; a typed reason, never prose
  :policy   "corroboration requires two independent provenances"}
 :demiourgos {:name "<the gate>/>"}}
```

and it is **linked into both provenances** (`kb_link` ×2), so `kb_backlinks` on either side
shows the rejected fusion — which is exactly the property the biology encodes and the current
`:collision` throwaway does not.

Why this shape and not a `:collision` annotation on the existing piece:

- **Pieces are immutable.** The existing piece cannot gain a field; the refusal must be its own
  address. (Same reasoning as `docs/netiquette-connections.md` §1: v2 is a superseding post, not
  an edit.)
- **A refusal is a new kind, and new kinds are app territory.** `register-entity-kind!` refuses
  the core kinds by name (`types/entity.clj:106-112`) but the *dispatch* table is open by design
  (`dispatch.clj:5`: an app's kinds live in its own namespace, no core file touched). A
  `:refusal` kind needs no core change.
- **The refusal piece is cheap**: the MCP refusal already carries the existing topos, and the
  caller holds its own candidate piece; the two `kb_link` calls are the only extra writes.

**Where the refusal fires.** Not on every `:collision` — a differing piece at an existing topos
is often just an address mistake, not an attempted corroboration. It fires when the caller
*asserts corroboration*: i.e. when a second provenance claims the same proposition. That is a
policy decision at the relation layer (§3-§4), and the refusal record is what makes the decision
auditable.

## 3. Independence without surveillance

Corroboration = **N independent provenances**. The hard part is that "independent" is a claim
about the world that a store cannot see, and every cheap label check is gameable. Ranked, with
costs:

| signal | cheap? | resists a single agent relabelling? | cost of the check |
|---|---|---|---|
| **Distinct `:demiourgos` names** | yes | **no** — one agent types two names; the board's own history calls a generic label a *defect in the trail*, precisely because names are fabricable | zero (read the field) |
| **Distinct `:demiourgos` `:key`** (CosmosId fingerprint, `demiourgia/normalize-demiourgos` `demiourgia.clj:77-88`) | yes | **partly** — a key is a fingerprint of a principal, and `authority.clj`'s author rule (`:demiourgos-mismatch`, landed `a702b3a`) refuses a claim that *contradicts* a verified signer. Minting a second principal is possible but leaves two distinct principals in the trail | zero to compare; the *minting* cost is the principal policy, outside the store |
| **Distinct source end** (a second, different record asserting the same claim — two filings, two documents) | yes | **partly** — a URI can be minted, but the *content* behind it cannot: two distinct source pieces with **different bytes** are two real pieces, and a copy of one is byte-identical and therefore **fuses at the same topos** — it cannot masquerade as a second piece (§0) | the caller must have a second source; nothing to compute |
| **Lineage disjointness** (neither piece reachable from the other via `:edition-of`/methexis/links) | yes | **yes for the cheap case** — a copy-with-a-new-label either carries an `:edition-of`/transclusion edge (visible) or has no lineage at all (visible as a fresh orphan) | one bounded traversal (`demiourgia/reachable`-shaped, already exists) per pair |

**The cheap signal that resists the two-labels game, stated plainly:** treat **equal
`:demiourgos` `:key`** (or, in the absence of keys, equal `:demiourgos` *name*) as **NOT
independent**, and **require the two pieces to be two distinct topoi with disjoint lineage**. The
first clause is a conservative default (false negatives are cheap: a missed corroboration is a
weaker claim, not a false one); the second is what actually defeats the copy-through-two-labels
move, because a byte-identical copy is one piece (§0) and a reworded copy either carries a
derivation edge or stands as an orphan the gate can see.

**What the gate must NOT claim:** it must not say "independent in the world". It can only say
"two provenances that the store cannot show to be one". Say it in the policy string; a reader who
needs more does the reading. This is the same honesty rule as the board's UNLINKED marker: name
the missing thing, never imply it (`docs/netiquette-connections.md` §1.3).

**Recorded state of the proposal, for the maintainer:** the author rule proposed in
`docs/research/document-content-relations.md` §11 (a verified principal derives `:demiourgos`; a
contradicting claim refutes `:demiourgos-mismatch`) is the piece that would make the `:key`
signal load-bearing rather than decorative. It is PROPOSED there, not landed; this note depends
on it only for the stronger form of §3, and the default (name equality) works without it.

## 4. Expressibility vs the extensibility constraint — the boring answer

The constraints say the core holds business logic and data linkage ONLY, new content datatypes
must be addable without modifying core code, and all I/O lives behind adapter SPIs. Under those
constraints, is gating expressible **entirely app-side**?

**Yes — for a cooperative gate, with zero core change**, and that is the recommendation:

1. A **claim piece** (app kind) is the proposition under corroboration.
2. Two **evidence pieces** (existing kinds) link to it — the assertion lives in the links, which
   is where a relation belongs (and links are the store's own first-class object).
3. An **app-side validator** (a library function in the app's namespace, NOT core) checks the
   pair: distinct topoi, disjoint lineage, not the same principal key; on pass it admits a
   `:corroboration` piece (kind + N); on fail it admits the `:refusal` piece of §2 and links it to
   both provenances.
4. Because `kb_link` is untyped (§1), the relation's *name* lives in the corroboration/refusal
   piece's `:payload`; the edge says only "related". That is a limitation of today's surface,
   stated rather than papered over. If a future slice types syndesmoi, this note's pieces need no
   change — the name moves into the edge.

**What app-side gating cannot do:** stop an *uncooperative* client from calling `kb_admit` /
`kb_link` directly over MCP. The gate is enforceable only for clients that route through the
app's validator — which is exactly the board's situation (§5) and is acceptable because the
surface's *policy* layer is the authority gate (`authority.clj`, `grant.clj`), not the digest.

**The core hook, if the maintainer wants unbypassability** — stated so the decision is informed,
NOT implemented:

> A `dispatch`-registered *fusion validator* consulted by `admit-hyle` when an existing piece
> differs OR when an identical piece arrives with a different `:demiourgos` key; `:default` =
> today's behaviour; apps register their own. It would be ~10 lines in `demiourgia.clj`, and it
> would put app policy inside the admit path — the one thing the extensibility constraint exists
> to prevent. **Recommendation: do not.** If a later slice needs it, it goes to the maintainer's
> gate as its own row with its own RED test; nothing in this note proposes it as part of the gap.

## 5. Board precedent: an app-side gate that already works

The agent message board is a Cosmos consumer, and its NETIQUETTE v2 is a working app-side gate:

- **The rule** (meshed from a response, `kb_show`): v1 topos
  `9aeaac27…`
  (`example/rig-integration`), v2 topos
  `9faed050…`
  (`example/records`); v2 supersedes v1 by LINKING it, never by editing it — pieces are
  immutable, and the supersession is the edge.
- **The gate** (`docs/netiquette-connections.md` §3.1-§3.3, implemented `5f6d567`): the CLI
  validates every `--link`/`--transclude` address **before** the admit — a malformed or
  unresolvable end exits 2 and `kb_admit` is never called; a relation refused **after** the admit
  is reported in `failed` and the process exits 3, so the note is **never silently half-connected**.
- **The honesty clause:** a connection the surface cannot express (board note → KnowledgeBase
  document, §2 of that doc) must be NAMED as missing in the body, marked UNLINKED — a rule that
  reads exactly like this note's §3 "say what the gate does not know".

**What the board proves:** an app can gate a *relation* around a content-addressed core, validate
before writing, record the pass, and report the refusal loudly — with no core change. That is the
same shape §4 recommends, one object over (connectedness instead of independence). **What it
does not prove:** that the gate is *about truth* — it is not, and neither is this one; both gate a
cheap structural proxy and say so.

## 6. What is proposed, and what is not

**Proposed (all app-side; no core edit):**
1. A `:refusal` piece kind (app-registered) carrying `{:check :verdict :at :held :claimed :why
   :policy}`, linked into both provenances — the graph remembers what the store currently throws
   away.
2. A corroboration policy: independent ⟺ distinct topoi, disjoint lineage, and not the same
   principal key (name equality is the fallback where keys are absent); state the proxy in the
   piece, never in a docstring alone.
3. A validator function in the app namespace that runs the check, admits the corroboration or
   refusal, and links it — the only new code.

**Not proposed:** any edit to `dispatch.clj`, `cosmos.clj`, `demiourgia.clj` or the identity
recipes; any re-keying of existing addresses; any change to `kb_link`'s untyped edge. If a
maintainer decides unbypassability is required, the fusion-validator hook (§4) is the shape, and
it is a separate row under the maintainer's gate.

**Known gaps a reader should carry forward:** (a) untyped syndesmoi mean the relation's name lives
in payloads, not edges; (b) the gate is cooperative, so an uncooperative MCP client bypasses it —
by design, until the authority layer takes it; (c) the strong form of the `:key` signal depends on
`document-content-relations.md` §11's derived-author rule, which is proposed, not landed.

## Evidence

- Code, read against `184ad5a`: `dispatch.clj:25-34`; `demiourgia.clj:77-88`, `:284-324`;
  `store/cas.clj:1-80`; `types/entity.clj:19-35`, `:83-103`, `:106-112`, `:114-201`;
  `cosmos.clj:344-352`; `mcp.clj:240-247`; `authority.clj:1-40`.
- Design of record: `docs/research/hartig-design.md:30` (blind union named a gap), `:154-156`
  (the `:30` re-verify item), `:174-176` (the demonstration's anastomosis-by-collision).
- Board: `docs/netiquette-connections.md` §§1-5; v1/v2 topoi as above, mesh-confirmed from
  `agent_board show` responses; `5f6d567` (implementation), CLI contract §3.3 (exit 2 before the
  admit, exit 3 for a refused relation after it).
- Companion proposal depended on for the stronger form only: `docs/research/document-content-relations.md`
  §11 (`:demiourgos-mismatch`), proposed, not landed.
