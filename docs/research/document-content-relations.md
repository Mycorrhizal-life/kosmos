# Document ↔ content relations: authorship, and what the data layer does with it

*Status: **design input and an audit — no code changed by this memo.** It answers the
maintainer's question — "how does the info of connection between documents (syntagmata) and
content (topos-addressed hyle) work in all this?" — by reading the code, not the memos. Every
claim about behaviour carries a `file:line`; reasoned-but-unverified claims are marked
`[INFERENCE]`; measured numbers are marked **[measured]** with the corpus they came from.*

**The rule this memo sorts the system by** (the maintainer, 2026-10-16): *"we should use native
architectural features like syndesmoi, in its original sense of authorship."* Nelson's links are
**asserted, two-ended, published** relations: a linker *makes* them, they are independent of the
pieces they connect, and anyone may make them. A mechanical consequence of how something was
composed is **not** authored. §1 states the rule, §3 audits every relation against it, §4 lists
what the audit and the dogfood consult turned up.

**Verified against** the working tree at `9953f09` + the code documents ingested this round, and
the dogfood cosmos at **51 documents / 4,041 hyle** (41 repository documents + 10 code documents
ingested from the tree; §9 says how, and who authored the extra links). The cosmos is a DERIVED
artifact: a `--rebuild` discards it and the markdown/code in git stays the source of truth.

---

## 0. The answer, first

The connection is **three different relations**, and they are not three ways of saying one thing —
they differ in representation, in inversion, in durability and in what they may do across a Koine
boundary:

| relation | example | native form | inverse | may cross? | cost |
|---|---|---|---|---|---|
| **Membership** | "Doc A holds b1" | **intrinsic**: the arrangement's `:sequence`, inside the arrangement's content address (`syntagma.clj:30-36`) | **derived, deliberately unindexed in content** (`inclusion-design.md` §1); a derived index may serve it (`inclusion.clj:74`) | **no** — a bulk reverse index across a boundary is the disclosure `inclusion-design.md` §4/§5 forbids | forward O(1); reverse O(hyle) once, then O(1) |
| **Authored attachment** | `document ↔ :source` record, user `kb_link`, methexis participation, `:span` of a source, edition parent | **syndesmos** where it is arbitrary and independent (`cosmos/link`); **intrinsic field** where it *is* the piece's composition (`dispatch/topos-of :syntagma`) | O(1) where indexed (`cosmos/backlinks-of`, `cosmos/spans-of`); O(hyle) where not (methexis, §4 F-C) | **yes** — authored relations are the ones that cross (`koine-syndesmoi.md`, status line) | O(1) both ways, or one scan |
| **Derived inverse / compatible fact** | the inclusion index, the `:koine` origin map, the zetesis/ANN/vector caches | **derived data**: server state or a sidecar beside the cosmos, never inside a piece, never in a digest | is itself the inverse | **no** — never, in bulk | one O(hyle) build or a sidecar read, then O(1)/sublinear |

The rest of this memo is why each row is what it is, and where the current split is principled
rather than accidental.

**Read §10 first if you are here for the span/methexis question.** The maintainer's steer of
2026-10-16 — *"a span is address, what it does is methexis"* — settles a distinction this table
blurs: the **`:span`** in the middle row is an **ADDRESS** (an extent of a source: `ref.clj`'s
`<ref>@off.len`, `span/parse-span-address`), while the **participation** is the **RELATION** (the
act of content being knowably in more than one place: `cosmos/methexis`). §10 classifies every
artifact as address, relation or derived, shows that the repo reified the address as a piece (so
that it could be a link end and a sequence member) and expresses the relation in two places, and
draws the consequences for F-B, F-C, adoption and the Koine boundary. The middle row's "inverse"
column is where the blur bites: `:spans` is the **address's** index, keyed by source, not the
relation's.

## 1. The authorship rule, stated

**An authored relation is an assertion someone makes.** It has an author, it can be refused or
withdrawn by that author, it names both ends, and its existence is independent of the pieces'
identities. Its native form here is a **syndesmos** (`cosmos/link`: `link` writes
`[:links-fwd from]` and `[:links-back to]` together, so "what points here?" is O(1) —
`cosmos/backlinks-of`).

**A consequence of composition is not authored.** Nobody *asserts* that a document holds the
pieces its arrangement was built from; that is what composing *did*. The same goes for the
inverse ("who holds this piece"), for the origins a fetch revealed, and for anything a model
derived from the bytes. These have no author to attribute, no claim to refuse, and no both-ends
assertion to check.

**The second half of the rule — two native forms for authored things.** An authored relation can
be:

- a **syndesmos** — arbitrary, between any two independent pieces, assertable by anyone, and
  stored in the cosmos's link indexes; or
- an **intrinsic piece field** — authored, but it *is* the composition, so it lives in the piece
  and (for the two that decide identity) **inside its content address**: the arrangement's
  `:sequence` (`syntagma.clj:30-36`), a methexis's `:source` (`dispatch.clj:35-38`), a span's
  source+off+len+text (`span.clj:93-98`), an edition's `:parent` (`cosmos.clj:226-236`).

**What distinguishes them** is whether the relation is *part of what the piece is* or *a claim
about two things that already are*:

- `:sequence` is intrinsic **and inside the address** — that is exactly what makes an edit mint a
  NEW arrangement instead of mutating the old one (`syntagma.clj:30-36`'s docstring: "an edit lands
  at its own place instead of overwriting the origin"; `sy/compose` locates, admits at the stable
  address, or forks `syntagma.clj:141-186`).
- a `kb_link` between two documents is a syndesmos: neither document's address changes, and the
  link can be dissolved without touching a piece (`demiourgia.clj:349-368`).
- the `document ↔ :source` tie is **authored by the INGEST LAYER**, not by compose: `an/ingest`
  links the source record to the document's stable address (`anagnosis.clj:308-313`
  `(c/link st stable)` + `(c/link stable st)`), so it is a syndesmos with a mechanical author — the
  layer, not the person who wrote the document. [INFERENCE] That is why it survives as a link
  while the membership relation does not: the layer is asserting "this document was read from this
  file", which is a claim about two independent things.

## 2. The three relations in the data layer

### 2.1 Membership — the arrangement's `:sequence`

**Storage.** A document is addressed stably by maker+title (`syntagma.clj:23-28`), and one
*arrangement* of it is addressed by its PARENT plus the canonical sequence itself (revised
2026-10-16 — see §13; it was the lineage ROOT before that):
`arrangement-topos = topos/of("arrangement|" parent-topos "|" (str/join "|" sequence))`
(`syntagma.clj:30-52`). The piece carries `{:kind :syntagma :title … :sequence […] :arrangement …
:demiourgos …}` (`syntagma.clj:180-186` in `compose`'s admit branch).

**Consequences, and they are the interesting part.**

- **A membership change mints a new arrangement.** `compose` LOCATES, admits at the stable
  address, or FORKS (`syntagma.clj:141-186`); the validated surface refuses a changed sequence
  without `:edition-of` with `:collision` (`demiourgia.clj:392-404`, and `demiourgia.clj:451-453`
  for the refusal itself). Nothing is overwritten, ever.
- **"What is in this document" is a free forward read** — the sequence is in the piece, so one
  `hyle-at` answers it. The arrangement's address *is* the membership, so two documents with the
  same maker+title and the same sequence are the same arrangement by construction.
- **"Which documents hold this piece" is derived, and the absence of an index is a DECISION.**
  `docs/research/inclusion-design.md` §1: the relation is "a fact about the universe's history of
  arrangement, so it is *derived*, not authored", and the three recorded reasons are editorial
  opinion staying out of invariant content (`docs/GLOSSARY.md:106-107`), Xanadu's one-way
  publication, and an O(1) inverse being "an unbudgeted membership oracle". The memo's §6 shape —
  derive the map, memoize it on cosmos identity like the `:zetesis` cache — is what
  `knowledgebase.inclusion` implements (`inclusion.clj:74`), server-state only, invalidated by any
  write (`mcp.clj:854-880`).
- **It must not cross a boundary.** `inclusion-design.md` §4 measures an index entry at 129 B local
  / 273 B global against an 8 MB per-fetch budget, and §5/§7 rule out a reverse-index RPC
  outright; `koine-syndesmoi.md`'s rule (authored crosses, derived does not) is the same statement
  from the other side.

**Write path.** `compose-syntagma` → `sy/compose` → `c/admit` at the stable address (origin) or
`c/fork` at the arrangement address (edition). **Durability.** The sequence rides the piece, so it
is durable with the piece — and it is what the arrangement's address commits to.

**What an addition may not do.** It may not rewrite a sequence in place: the address would become
a lie. It may not put a *read-time* vocabulary item into a sequence — selectors (`T:+`, `T:*`) and
non-default pinned edition slots are refused by `canonical-refs`/`not-storable`
(`syntagma.clj:38-46`, `demiourgia.clj:117-126`, `demiourgia.clj:165-175`), because a sequence
holds addresses, not policies.

### 2.2 Authored attachments — the syndesmoi, and the intrinsic authored fields

**Indexed, both ways, O(1)** — these are the ones whose inverse is legitimate *because the
assertion names both ends*:

| relation | representation | forward | reverse | why the inverse is legitimate |
|---|---|---|---|---|
| user link (`kb_link`) | `:links-fwd` / `:links-back` (`cosmos/link`) | `links-from` O(1) | `backlinks-of` O(1) | the linker asserted *both* ends; either end may ask |
| document ↔ `:source` record | the same two indexes, written by the ingest layer (`anagnosis.clj:308-313`) | O(1) | O(1) | same: the layer asserted the tie, and the source record's identity is its own (uri/format/licence/retrieved-at) |
| `:span` of a source | the span PIECE (`span.clj:105-109`) plus the `:spans` index written as an `admit` side effect (`cosmos.clj:29-40`, read at `cosmos/spans-of`) | `:source`/`off`/`len` O(1) | `spans-of` O(1) | the span's own identity commits to source+offsets+text (`span.clj:93-98`), so the reverse is a fact about the span, not a scan |
| edition parent | intrinsic fields: the child's `[:ekdosis :parent]`, the parent's `[:ekdosis :children]` (`cosmos.clj:226-236`, read at `cosmos.clj:238-246`) | `parent-of` O(1) | `alternatives-of` O(1) | the fork asserted the derivation; both directions are stored in the two pieces |
| methexis participation | the participation PIECE with `:source` (`dispatch.clj:35-38`; written at `demiourgia.clj:793-810`) | `methexis-source` O(1) | **nothing indexes it — O(hyle)** | the assertion names its source… and yet the tree does not index the reverse (§4 F-C) |

**Crossing a boundary.** Authored relations are exactly the ones that may cross, and the crossing
is a real act with a trust tier: a cross-cosmos end is resolved by the ADAPTER, stored BARE with
its origin in the `:koine` provenance map, and authoring it is gated by the orthogonal trust axis
(`demiourgia.clj:312-346`; `koine.clj`'s trust block; `koine-syndesmoi.md` §1/§5). Two rules ride
along: an end must resolve or the edge is refused ("never dangling", `demiourgia.clj:312-346`),
and imported content may never carry AUTHORITY — a `:grant` among fetched pieces is refused
(`demiourgia.clj:328-333`).

### 2.3 Derived inverses and compatible facts

**Where they live, how they are keyed, what invalidates them.** All four are derived from the
cosmos value and none of them is a piece:

| derived thing | home | key / invalidation | durability |
|---|---|---|---|
| inclusion index | **server state** (`mcp.clj:854-880`) | `identical?` against the cosmos value; any write swaps a value in | none — rebuilt per process; the memo says promote it to the sidecar "only at scale" (`inclusion-design.md` §6) |
| zetesis lexical index | server state + **sidecar** (`mcp.clj:713-745`) | `identical?`; the sidecar copy is validated by n-docs AND by the extraction-rule version (`zetesis/text-rule`, `zetesis.clj:38-46`, `zetesis.clj:124-149`) | sidecar `<cosmos>.noema.edn` (`store/edn.clj:34-38`), written by the same barrier as the cosmos (`mcp.clj:361-380`) |
| vectors + ANN graph | server state + sidecar envelope `{:vectors … :ann …}` (`store.edn`'s `save-sidecar!` and `restore-sidecar`) | keyed by PINNED model id; ANN membership is append-only and rebuilt when a vector VALUE changes | same sidecar; `:vectors {}` present-but-empty still counts as present, so an index can ride an empty vector cache [verified by reading `restore-sidecar`'s truthiness gate] |
| `:koine` origins | **inside the cosmos value** as a side map (`demiourgia.clj:299-311`) | unioned on every link/merge | with the cosmos — it is part of the value, not of any piece |

**Why none of them may enter a digest.** A digest is a claim about CONTENT: `topos-of :default`
hashes `kind|name[|key]|pr-str payload` (`dispatch.clj:21-33`), and `:syntagma` hashes
title+maker (`dispatch/topos-of :syntagma`). Derived data is a function of the whole universe, so putting it
in a piece would make every piece's address depend on every other piece — and a cache would change
addresses whenever it was rebuilt. That separation is stated in the sidecar's own docstring
(`store/edn.clj:1-8`: "Vectors are derived data, never part of pieces — content-addressed digests
stay untouched").

## 3. The audit — is the split principled or accidental?

Every relation in the tree, against §1's rule. "Verdict" is my judgement with the reason;
"moving it" is what a change would cost.

| relation | authored? | current form | verdict | cost of moving it |
|---|---|---|---|---|
| arrangement `:sequence` | yes — the composition | intrinsic, **inside the address** (`syntagma.clj:30-36`) | **PRINCIPLED**: this is what makes an edit mint an edition instead of mutating | moving it to a syndesmos would break the address=membership identity that `verify-cosmos!` and every citation rely on |
| `document ↔ :source` | yes — asserted by the ingest layer | syndesmos (`anagnosis.clj:308-313`) | **PRINCIPLED**: two independent pieces, either may be cited alone | — |
| user `kb_link` | yes — anyone may assert | syndesmos | **PRINCIPLED** — this is Nelson's case | — |
| `:span` | yes — a passage is chosen | intrinsic piece + `:spans` index (`cosmos.clj:29-40`) | **PRINCIPLED**: the span's identity IS the passage, and the index is the same assertion read backwards | — |
| methexis participation | yes — an act (`kb_transclude`) | intrinsic piece (`dispatch.clj:35-38`); **no inverse index** | **ACCIDENTAL, flag as F-C**: the participation is the span's twin (both intrinsic authored pointers) yet only the span got an inverse index | a `:participations` index mirroring `:spans` is a one-line side effect in `admit` plus a reader; the alternative (leave it) costs a full scan for "who participates in X" |
| edition parent/children | yes — a derivation is asserted | intrinsic fields, **outside the address** (`cosmos.clj:226-236`) | **PARTLY PRINCIPLED**: an edition's identity is its own sequence+origin, so the parent does not belong in the address — but the tree is then mutable structure no digest covers (F-D) | a syndesmos pair would make it index-visible and export-visible like any other authored relation; the cost is that `parent-of`/`alternatives-of`/the lineage walks (`cosmos.clj:265-339`) all read `:ekdosis` today |
| `:koine` origins | no — a fetch revealed them | side map in the cosmos value | **PRINCIPLED**: nobody asserts an origin; a syndesmos here would let a peer inject provenance | — |
| inclusion index | no — a consequence | derived, server state | **PRINCIPLED** — and Option A is closed on principle, not pending: writing compose-time containment links would make a mechanical by-product of composition indistinguishable from an authored assertion to every existing reader (walks, merges, `kb_share`, the Koine crosser) and would put a DERIVED relation across a boundary. Containment is *performed*, not *asserted*. | — |
| retrieval caches | no — derived from bytes | sidecar/server state | **PRINCIPLED** | — |

**The one asymmetry worth staring at**: `:sequence` is inside the address while `:edition-of` is
not, and both are composition. The reason is defensible — the sequence *is* the arrangement (its
identity), the parent is *provenance of* the arrangement — but it is exactly the asymmetry that
makes the boot boundary fail (§4 F-A).

## 4. Findings — where the code and the docs disagree, and two live defects

### F-A — A cosmos containing an EDITION fails the boot-boundary digest check. **RESOLVED at `167031f`**

> **Status (2026-10-16): FIXED.** The mechanism is the one this memo's §1 authorship rule asks for.
> `:edition-of` is the **authored assertion**; the `:syntagma` oracle now derives what the write
> path stores — the stable address for an origin, and
> `arrangement-topos(edition-root(cosmos, its own :edition-of), its own :sequence)` for an edition.
> The parent-side `:children` set is no longer verified as content: it is a **derived inverse at
> the cosmos level, rebuilt rather than checked** — a mechanical consequence of the authored
> `:edition-of`, which is exactly the split between assertion and derived fact that §1 and §2.3
> state. The defect was also **latent**: a corpus scan found **0 editions and 0 spans in the bench
> corpora and the fitness stores**, so nothing in production data had to be migrated.
> *(Correction, 2026-10-16 evening: that scan does **not** cover the curated dogfood cosmos, which
> did hold spans — 5 span pieces and 8 participations — and therefore needed a rebuild when the F-B
> offset fix landed. See §11.5; the distinction is instrument vs production data.)*
>
> The repro below is kept as the regression test's basis.

*Repro (the exact sequence, nothing hand-computed):*

```clojure
;; through the product's own write surface only
(an/admit-hyle c/empty-cosmos {:piece {:kind :block … "alpha" …}})     ; b1
(an/admit-hyle <that cosmos> {:piece {:kind :block … "beta" …}})        ; b2
(dem/compose-syntagma k {:title "Doc" :demiourgos "t" :refs [b1]})      ; the origin
(dem/compose-syntagma k {:title "Doc" :demiourgos "t" :refs [b1 b2] :edition-of <origin>})
(store/verify-cosmos! <that cosmos>)                                    ; the boot boundary
```

*Raw output* [measured]:

```
origin  stored key : c66e380deff3d3724ca8048b1ad60a18eb1e4d9424ea05ad959b595ef3790d82
origin  d/topos-of : c66e380deff3d3724ca8048b1ad60a18eb1e4d9424ea05ad959b595ef3790d82   equal? true
edition stored key : 2e81e6748b5a809b796fc13e457c5758ae00db38000bffae831c537af64f3dc5
edition d/topos-of : c66e380deff3d3724ca8048b1ad60a18eb1e4d9424ea05ad959b595ef3790d82   equal? false
edition arrangement-topos RECOMPUTED from its own :sequence: 2e81e6748b5a809b… equals the stored key? true
store/verify-cosmos!  -> THREW: digest mismatch at 2e81e6748b5a809b…: stored address does not match
                                 the content address c66e380deff3d3724… {:kind :syntagma}
mcp/build-state {:cosmos-path <a store holding it>} -> THREW: the same mismatch
```

**Whose address is wrong? The EDITION's stored address is CORRECT.** Recomputing
`sy/arrangement-topos` from the edition's OWN `:sequence` reproduces the stored key exactly
(`equals the stored key? true`), and that address is the design: `arrangement-topos`'s docstring
(`syntagma.clj:30-36`) says the stable address names the document and this names which of its
arrangements; `sy/compose` forks editions at it (`syntagma.clj:180-194`). The mismatch is in the
VERIFIER: `d/topos-of :syntagma` derives the STABLE address (`dispatch/topos-of :syntagma`) and
`store/verify-cosmos!` compares every stored key against that single oracle (`store.clj:23-52`).
Origins pass (their stored key IS the stable address); editions cannot.

**Classification: product defect, and a fatal one for durability — now resolved (`167031f`).** The
write that produced it was
the product's own validated surface (`compose-syntagma`, i.e. `kb_compose`'s `edition_of` path or
`kb_fork`) — not a driver computing an address by hand — so the product could mint a piece its own
boot boundary refuses. `anagnosis/ingest` cannot be the source: it refuses `:edition-of` outright
("it never mints an unbootable edition", `anagnosis.clj:257-260`). Consequence: **any persisted
cosmos that contains an edition was one boot away from unloadable**, and the dogfood corpus never
hit it only because ingestion never mints editions — and because, as the scan showed, no real store
contained one at all.

**How it was settled (`167031f`): the STABLE address is an ADDRESS, and the oracle derives what the
write path stores.** "The document" is a piece; the origin sits at the stable address and its
editions sit at `arrangement-topos(edition-root(cosmos, its own :edition-of), its own :sequence)`.
The alternative reading — "the document" is a *name* resolving to an arrangement — was rejected
implicitly by keeping the origin where it is: no reader that treats the stable address as a piece
(`kb_hyle_get`, `kb_cite`, inclusion, exports) changes, and the blast radius stays at the oracle
plus the now-derived `:children` inverse.

### F-B — Spans of ingested blocks slice the payload ENVELOPE, not the visible text. **PRODUCT DEFECT (contract)**

> **Status (2026-10-16 evening): the offset-space fix LANDED at `a5d9cbb`.** Spans now point into
> the text a reader SEES (§10.6 is the same requirement stated as a design rule), verified at the
> checkpoint (a spanned participation's quoted bytes are the visible text). It does **not**
> restructure the span/methexis model — §10's address/relation design may still change whether a
> `:span` *piece* exists at all.
>
> **The RENDER contract is NOT fixed, and that is R5 (§10.9).** `dispatch/render` still returns the
> payload envelope for the kinds ingest serializes (`:block`, `:source`). **Verify R5 before
> acting on it** — a reader must not take "F-B fixed" as "the render is fixed". If §10 lands first,
> the fix is a change to `dispatch/render`'s payload kinds and nothing else.

*Repro* (through the surface, on the live dogfood cosmos):

```
kb_span {source <the block topos of docs/MCP.md's "What the gate covers" item>, off 0, len 20}
  -> {:topos "e12b30361202…", :piece {:kind :span :source "e71910bca8ba…", :off 0, :len 20}}
kb_cite {topos "e12b30361202…"}
  -> :text "block|list-item|text"
```

*Raw comparison* [measured]:

```
payload                    : "block|list-item|text=**What the gate covers** (`mutating-call?`): … |ordered=false"
visible :block :text       : "**What the gate covers** (`mutating-call?`): … deliberately ungated."
d/render of it             : the payload            <- span/source-text is exactly this (span.clj:44-50)
zetesis/piece-text (F4 fix): the VISIBLE text
offsets 0..20 of the ENVELOPE: "block|list-item|text"
offsets 0..20 of the VISIBLE : "**What the gate cove"
```

**Is it the same defect as F4, surviving elsewhere? Yes — one root cause, two consumers.** F4 was
"the payload envelope treated as the text of a piece"; its fix changed `zetesis/piece-text` (the
index, snippets, `kb_lookup`, the embedder's input). The span path reads a DIFFERENT function —
`span/source-text` = `d/render` (`span.clj:44-50`), and `dispatch/render :default` returns
`(:payload p)` (`dispatch.clj:56-58`) — so for the two kinds the ingest layer serializes
(`:block`, `:source`) the "rendered text" a span measures is the serialization. Same defect, path
not yet fixed; `kb_cite`'s span rows inherit it (`:text` above).

**The contract gap.** `docs/MCP.md`'s `kb_span` row and `span.clj:1-8` say "UTF-8 byte offsets into
the source's *rendered* text" — technically true, practically a trap: a caller who computes offsets
over the text they can SEE (a snippet, the document render, the source file) slices different bytes,
and no doc says "for ingested blocks the offset space is `block|<kind>|text=…`". Fix options (a
design decision, not mine): (i) add `render` methods for `:block`/`:source` so render = visible text
— but the span topos commits to the text (`span.clj:93-98`), so EVERY existing span address changes;
(ii) make `span/source-text` prefer the visible text for envelope kinds — same breaking effect, and
render/spans then disagree; (iii) document the envelope contract and leave the code — nothing
breaks, and no new span is usable without knowing the serialization.

### F-C — Methexis has no inverse index while its twin (`:span`) does. *(audit finding, §3)*

> **Restated under the address/relation split (§10.4, §10.7):** the two are not twins. `:spans` is
> the **address's** index (keyed by the source, `cosmos.clj:23`/`:38`), so it answers "which span
> pieces exist for X" — not "which extents of X are quoted, and by whom". An inverse belongs to
> the **relation**, which is why methexis has none. One read can serve both halves once its rows are
> extent rows carrying their holders — **landed** as `kb_spans {topos X}` →
> `{topos, spans [{source, off, len, holders}]}`, derived on read (§10.4 point 4).
>
> **Shape RULED and LANDED, unblocked.** The ruling fixed the shape (§10.4 point 4, §10.9 R4) and
> the address/relation arc implemented it, so this is no longer waiting on a decision or on that
> arc's ratification for the READ: the inverse exists. What remains is the curated instrument's
> re-run under the new model (no bare span pieces), which is the loop's ordinary rebuild.

`empty-cosmos` carries exactly five indexes — `:hyle :links-fwd :links-back :by-author :spans`
(`cosmos.clj:19-23`). A participation's `:source` is intrinsic (`dispatch.clj:35-38`) and its
forward read is O(1) (`methexis-source`), but nothing indexes the reverse: "who participates in X"
is a full scan, while "which spans does X have" is O(1). Both relations are intrinsic authored
pointers; the split looks accidental. Cost to fix: a `:participations` index as an `admit` side
effect plus a reader — mirroring `:spans` (`cosmos.clj:29-40`).

### F-D — `:ekdosis` is mutable structure no digest covers. *(audit finding)*

`fork` rewrites the PARENT piece's map in place (`cosmos.clj:226-236`: `update-in [:hyle parent
:ekdosis] …`), and the identity recipe never reads `:ekdosis` (`dispatch/topos-of :default`,
`dispatch/topos-of :syntagma`). So the edition tree is (a) legal to mutate after admission, (b) invisible to
`verify-cosmos!` (`store.clj:23-52`), and (c) durable only because the whole value is snapshotted.
That is coherent — links are unverified too — but it means "pieces are immutable" is true of the
PAYLOAD, not of the piece map, and the ekdosis tree is the one structural relation with no
verification at all.

### F-E — Two live UAT misses (recorded, not worked around)

1. **A code-adjacent question returned nothing until the code was in the cosmos.** Before this
   round's code ingest, `kb_ask "arrangement topos digest stable address canonical sequence"` →
   **0 hits**; after ingesting `syntagma.clj`, the same query returns the code document with the
   `arrangement-topos` defn as its snippet (topos `f63140501a88`, document
   `src/clojure/knowledgebase/syntagma.clj`, participation #5). The docs never state the address
   recipe; only the code does — so a docs-only corpus cannot answer it.
2. **The docs are silent about F-A's consequence.** `kb_ask "edition cannot boot digest mismatch
   syntagma"` → **0 hits** (before AND after the code ingest). The repo knows
   `verify-cosmos!` "does not cover" editions — the `:edition-of-not-supported-by-ingest` error says
   so (`anagnosis.clj:250-253`, retrievable as a code document at topos `e10bac488e01`,
   participation #44) — but nothing records that a persisted cosmos with an edition cannot boot.

### F-F — "rendered text" means the payload for the kinds ingest serializes. *(wording)*

`docs/MCP.md`'s `kb_span` row, `span.clj:1-8`, and
`docs/research/ekdosis-methexis-semantics.md` ("Offsets are UTF-8 byte offsets into the source's
*rendered* text", retrievable at topos `602ec9f66904`, participation #53) all say "rendered text".
The code's render for `:block`/`:source` is the envelope (§F-B), so the phrase is right about the
mechanism and wrong about the expectation. Either the phrase or the render default has to move.

## 5. What an ADDITION may and may not do

Rules a future slice must keep, derived from the above (each with its cost if broken):

1. **A write may add a syndesmos freely** — between any two existing pieces, in either direction
   — and may dissolve it (`cosmos.clj:197-207`). Cost of breaking: an edge that does not name both
   ends becomes unfalsifiable.
2. **A write may NOT rewrite a sequence, a `:source`, a span's coordinates, or a piece's payload
   in place.** Those are inside an address; rewriting them makes the address a lie and the boot
   boundary will refuse it (`store.clj:23-52`). The sanctioned path is compose-with-`:edition-of`
   (`demiourgia.clj:392-404`).
3. **A write may add intrinsic fields that no address covers** (today: `:ekdosis`) — legal, but
   unverified (§F-D); a new one should say why it is not in the address.
4. **A read may DERIVE anything** (inclusion, caches, rankings) as long as it lives in server state
   or a sidecar keyed on cosmos identity, is invalidated by a write, and never enters a piece or a
   digest (`mcp.clj:713-745`, `mcp.clj:854-880`, `store.edn`'s `save-sidecar!` / `restore-sidecar`).
5. **Nothing derived may cross a Koine boundary in bulk** — a bounded point answer under a budget
   is the only defensible shape (`inclusion-design.md` §5, `koine.clj`'s `local-handler` —
   cited by symbol, not by range: renumbering `koine.clj` has cost this repo two anchor passes).
6. **An authored relation may cross** — and crossing it is an ACT, gated by the trust tier, with
   the bare topos stored and the origin in `:koine` provenance (`demiourgia.clj:312-346`).
7. **A `:sequence` holds addresses, not policies**: selectors and pinned-edition slots are refused
   at write time (`syntagma.clj:38-46`, `demiourgia.clj:117-126`).

## 6. The approved feature menu, against these rules

The menu (scoping → passage mode → `--explain` → batch) was approved in conversation; **it is not
written down in the repo** (I searched the tree: no artifact defines these four). Each item below
says which layer it reads, what it costs under §5, and where it could break a principle.

| feature | reads | cost under §5 | principle risk |
|---|---|---|---|
| **scoping** (restrict an ask to a subtree/document set) | membership (the `:sequence`) + the inclusion index | forward O(1) per document; a scoped ask filters the derived index — no new derivation | **must not become a bulk-disclosure path**: scoping by "documents that include T" is the reverse-inclusion read §5.5 forbids across a boundary; locally it is fine, and the answer must stay local (`inclusion-design.md` §4/§5) |
| **passage mode** (answer with the passage, not the whole block) | spans (`:spans` + `span-text`) | O(1) per span; a new span costs one `admit` | **evidence, not "the answer"**: a passage is quoted evidence with its offsets (§F-B says those offsets are envelope-based today), and a passage must never be presented as the document's claim — the citation must name the document + participation, which `kb_ask`'s `:citations` already does |
| **`--explain`** (why did this rank) | the ranking layers (zetesis postings/tf-idf, noema vectors, hybrid component scores) | O(hits); nothing new derived | **must not imply authority**: `noema`'s own docstring calls semantic results "suggestions only", and the dogfood log's F13 records a case where the semantic leg ranked a heading above the rule. `--explain` must show the SCORES and the mode (and any `:degraded` flag) as evidence, never as a verdict |
| **batch** (many questions, one process) | everything above | N × (one ask); the index is built once per cosmos value | **needs a per-call work cap**: `kb_ask` caps hits at 50 (`mcp.clj`, `max-ask-hits`) and the semantic fill is budgeted per call (`*max-fill-per-call*`); a batch must inherit those caps per call, not raise them, or one batch becomes the unbudgeted oracle §5.5 forbids |

## 7. Open questions for the maintainer

1. ~~**The stable address: address or alias?** (F-A)~~ — **ANSWERED (`167031f`): it is an ADDRESS,
   and the oracle derives what the write path stores** (see §4 F-A). The remaining question is
   only whether the origin's special case should be *stated* in `syntagma.clj`'s docstring rather
   than left implicit in the oracle.
2. **Should spans measure visible text?** (F-B) — accepting a breaking change to existing span
   addresses, or documenting the envelope contract instead.
3. **Is methexis's missing inverse index accidental?** (F-C) — one line in `admit` plus a reader.
4. **Should `:ekdosis` be verified?** (F-D) — e.g. `verify-cosmos!` checking that every child's
   `:parent` names a piece that lists it as a child (cheap, and it would catch a forged tree).
5. **Where does the feature menu live?** (§6) — it is currently only in conversation; a data-layer
   document is the natural home for the caps and the principle risks.

## 8. What I could not ground

- **The Koine crosser's exact treatment of each relation** is read from `koine-syndesmoi.md`'s rule
  and the write path (`demiourgia.clj:312-346`); the network handlers are F2c and not built, so
  "authored crosses" is a design statement, not an observed transfer. `[INFERENCE]` for anything
  beyond the local storage shape.
- ~~**F-A's blast radius** — how many persisted cosmoi contain editions — is not knowable from
  here~~ — **SCANNED (`167031f`): 0 editions and 0 spans in the bench corpora and the fitness
  stores.** So F-A was a **latent** trap (one `compose-syntagma :edition-of` from an unloadable
  cosmos, never triggered), and — the number that decides §10.8's cost — **the span/participation
  identity change has nothing to re-key in production data**. *(Correction, 2026-10-16 evening: the
  curated dogfood cosmos is NOT in that scan and did hold 5 span pieces + 8 participations, so it
  needed a rebuild when F-B landed — §11.5.)* The same scan found **pre-existing `:payload` drift**
  in `target/bench/cosmos-5`/`-10`, the `fitness-*` stores and the `.db` copies (they refuse
  verification, unrelated to the edition fix): recorded so a future reader does not mistake it for
  fallout.
- **The performance of a `:participations` index** (F-C) is unmeasured; the memo's `:spans` index
  is the analogue and costs one `conj` per admit (`cosmos.clj:29-40`).

## 9. The dogfood consult (and how the code got in)

Asked through the product's own surface — `kb_ask`, the tool this round added — against the live
cosmos (51 documents / 4,041 hyle; the code documents were ingested from the working tree with
their true repo path as the `:uri`, one `an/ingest` per file, persisted with `kb_persist`, and then
attached to the docs that describe them with authored `kb_link`s):

| question | verdict | the piece it returned |
|---|---|---|
| "inclusion derived not authored sequence inverse" | **correct** | `docs/research/inclusion-design.md` participation #10, topos `9fa5524d3bb7` ("Inclusion is not authored that way. `compose`/`compose-syntagma`…") |
| "authored relations cross the Koine derived relations do not" | **correct document, right passage** | `docs/research/koine-syndesmoi.md` participation #1, topos `1c447b37679c` (its status line: "Links are the *authored*, two-ended relation…") |
| "byte offsets into the source's rendered text" | **correct** | `docs/research/ekdosis-methexis-semantics.md` participation #53, topos `602ec9f66904` ("**Span bounds become unsound.** Offsets are UTF-8 byte offsets into the source's *rendered* text…") |
| "arrangement topos digest stable address canonical sequence" | **0 hits before the code was ingested; correct after** (F-E.1) | `src/clojure/knowledgebase/syntagma.clj` participation #5, topos `f63140501a88` |
| "edition cannot boot digest mismatch syntagma" | **0 hits — a gap** (F-E.2) | nothing |
| "edition lives at its arrangement address verify-cosmos does not cover" | **correct after the code ingest** | `src/clojure/knowledgebase/anagnosis.clj` participation #44, topos `e10bac488e01` |

**Who authored the ten extra links.** They are mine — an agent asserting, through `kb_link`, that
`syntagma.clj` is described by `docs/ARCHITECTURE.md`, that `inclusion.clj` is described by
`inclusion-design.md`, and so on (nine code↔doc chords plus `anagnosis.clj`). That is a legitimate
demonstration of authorship: the links are claims I made, they are independent of both pieces, and
they can be dissolved without touching either. They also MUTATE a derived corpus — the dogfood
cosmos is a build artifact, `--rebuild` discards the links along with everything else, and the
recipe (not the links) is what is durable. A derived visualization of the document layer
(`target/kb-dogfood/cosmos-graph.html`, generated read-only from the cosmos, gitignored) draws
exactly these three edge kinds and states the membership count it deliberately does not draw.

```mermaid
flowchart TB
  subgraph pieces["pieces (content-addressed; inside a digest)"]
    A["arrangement :sequence — MEMBERSHIP<br/>intrinsic, in the address"]
    B["methexis :source, span source+off+len, edition :parent<br/>intrinsic authored fields"]
    C["payload / kind / demiourgos<br/>what topos-of hashes"]
  end
  subgraph value["cosmos value (durable with the snapshot)"]
    L["links-fwd / links-back — AUTHORED syndesmoi<br/>document↔:source (ingest), kb_link (anyone)"]
    S["spans — the same assertion read backwards"]
    K["koine :provenance — origins a FETCH revealed (derived record)"]
  end
  subgraph derived["derived (server state / sidecar; never in a digest)"]
    I["inclusion index (membership inverted)"]
    Z["zetesis index"]
    N["vectors + ANN"]
  end
  A -->|"derive (inclusion-design §6)"| I
  L -->|"indexed both ways"| S
  A -.->|"NOT asserted as links (Option A closed)"| L
  C -->|"derived from bytes"| Z
  C -->|"derived from bytes"| N
  K -.->|"never a syndesmos"| L
```

---

# 10. The address/relation split — "a span is address, what it does is methexis"

*Maintainer's steer, 2026-10-16 (verbatim): "a span is address, what it does is methexis."
This section restructures the memo around that split: every artifact below is classified as an
ADDRESS, a RELATION, or DERIVED. It answers the six questions put to it, with `file:line` and
measured numbers (§10.10). No code is proposed for this turn: this is the design, and it becomes
its own arc (§10.9).*

## 10.0 The verdict, in seven lines

1. The split is right, and **both halves already exist in the code** — the ADDRESS in
   `ref.clj`'s `<ref>@off.len` grammar plus `span/parse-span-address` (`span.clj:15-27`), the
   RELATION in `cosmos/methexis` (`cosmos.clj:430-436`), whose identity is now **the EXTENT it
   asserts**: `methexis|<source>` for the whole piece (the maximal extent — which is why every
   whole-piece participation in the real corpora, some 10k of them, is unchanged) and
   `methexis|<source>|<off>|<len>` for a sub-extent (`cosmos.clj:457-467`, landed at `ead9715`).
2. The repo's error is **not** two kinds that should merge. It is that an **address has been
   reified as a piece** (the `:kind :span` hyle) so that it can serve as a link end and a
   sequence member, and that the **relation is expressed in two places**: as `:kind :methexis`
   pieces, and as reified `:kind :span` pieces that a `:sequence` may hold directly.
3. The reification is a *device*, not an argued design: its motives are stated in the code
   ("materialized as span hyle first, so a missing end is still an error, never a dangling edge",
   `demiourgia.clj:312`; "validated against their source's text before any state changes",
   `demiourgia.clj:153-155`). No document argues for it; §5.2 of
   `ekdosis-methexis-semantics.md` merely *assumes* it ("the span piece is ordinary hyle with its
   own topos"), while the same document's dialect-1 grammar already lists a `span` among the refs
   "that may live in `:sequence`, `:source`, links" — i.e. the documented grammar is ahead of the
   code, and the split is what closes the gap.
4. **F-B** stops being a special case: the extent space is defined ONCE, on the source's
   *rendered* bytes — that is already the recorded rule (`span.clj:15-27`, §5.2) — so the defect
   is that `dispatch/render` returns payloads for the kinds ingest serializes.
5. **F-C** is the split's direct consequence: the `:spans` index is keyed by the ADDRESS's source
   (`cosmos.clj:23`, `:38`) and answers "which span pieces exist for X", not "which extents of X
   are quoted, and by whom". An inverse belongs to the RELATION.
6. Neither piece needs to exist **as an identity-bearing hyle** — a `:span` piece and a `:methexis`
   piece are both reifications of an address (RULED, §10.9 Q2/Q3). What the pieces bought
   (mint-time validation, a link-end type, an index key) is had from the address itself. The
   migration is small and measured (§10.8), and it must land **after** F-B (§10.6), which is a
   prerequisite rather than a sibling.
7. **Ruled 2026-10-16** (folded through this section as DECIDED): Q1 — drop `<text>` from the
   address recipe; Q2/Q3 — neither piece survives as an identity (a cache only, with a stated
   discipline); Q4 — the relation does not carry the far holder; R6 — **revised**: a relation's
   identity commits to the extent `(source, off, len)`, never the source alone and never the
   holder; **the tool surface is NOT decided** — retiring the pieces likely collapses `kb_span` and
   `kb_transclude` into one verb, and that changes the MCP catalogue, so it needs the maintainer's
   nod and is not implemented (§10.9).

## 10.1 The recorded semantics: what is already written down, and the one assumption questioned

**The split is implicit in the owning document.** `docs/research/ekdosis-methexis-semantics.md` §5.1
is a four-slot grammar table — **Cosmos / Topos / Ekdosis / Span** — i.e. the span is a *slot of
the address*, not a relation. §5.2 sharpens it twice: "`@off.len` stays byte-offset syntax on top
of the 4-level form — offsets are not a slot, they are a projection into the resolved edition's
text"; and "**a span address MUST have a pinned edition slot** … bounds validation
(`span/valid-bounds?`) and the extracted text would both depend on which leaf won."

**The assumption I question** is one clause in the same §5.2: "the edition slot of a span address
qualifies the **source**, never the span piece; **the span piece is ordinary hyle with its own
topos** and (if forked) its own edition." That sentence reifies the address. Nothing in the
document argues for it, and §5.2's own dialect-1 grammar — "stored/canonical refs (**what may live
in `:sequence`, `:source`, links, spans**)" — lists `span = pinned "@" offset "." length` as a
storable form. Today `syntagma/canonical-refs` (`syntagma.clj:38-56`) *refuses* a span address in
a sequence ("a malformed ref"), so the grammar's promise is not met by the code: **a span address
must be materialized before it can be stored, and materialization is what creates the identity.**

**§5.5.5 is the one place that argues against touching the recipes**: "the compatibility rule has
a cost that must be stated … The alternative (re-minting `methexis|`/`span|` identities) would
invalidate stored participations and spans, and is rejected." That rejection is about a *grammar*
change that buys nothing (qualifying refs). The split is the opposite move — it **removes an
identity** rather than re-minting one, and where it must re-key, §10.8 measures exactly how much.
I do not silently overrule §5.5.5; I state what it costs and let the maintainer weigh it (§10.9 Q1).

**The code's own vocabulary already has the split**, in six places:

| Where | Its words | Which half |
|---|---|---|
| `syntagma.clj:38-43` | a selector "names a set, **not an address**" | address (named) |
| `span.clj:15-27` | "Parses `<ref>@<off>.<len>` … The ref may be local (64-hex) **or global** (`kosmos:<key-id>:<topos>`)" | address (grammar, incl. remote) |
| `demiourgia.clj:152-155` | "Resolves a plain topos **or a span address** to a concrete topos, admitting the span piece when `create-spans?` … Spans are validated against their source's text before any state changes" | address → reification |
| `demiourgia.clj:312` | "span refs are **materialized** as span hyle first, so a missing end is still an error, never a dangling edge" | address → reification (motive stated) |
| `cosmos.clj:423-428` | `methexis-topos`: "Identity-transparent address of a participation: participating twice in the same source yields the SAME topos — the same content knowably in more than one place, exactly as Nelson demanded." | **relation** |
| `cosmos.clj:430-436` | `methexis`: "A new piece that **PARTICIPATES** in source-topos instead of copying it. **No payload is stored — only the reference.**" | **relation** |

So we are not inventing a distinction: we are naming the one the grammar, the docstrings and the
prose all reach for, and removing the one artifact that crosses it.

## 10.2 The classification: every artifact, ADDRESS or RELATION

| Artifact | Half | Evidence |
|---|---|---|
| `ref.clj` `<ref>@off.len` grammar | **ADDRESS** | `ref.clj:13-20` (`span-re`), `:50-62` (`parse-span`), `:69-72` (`canonical-span`); `parse` handles local/global |
| `span/parse-span-address` | **ADDRESS** | `span.clj:15-27` — local **or global** ref, pinned edition only, length positive |
| `span/span-topos` (`span\|<source>\|<off>\|<len>\|<text>`) | **ADDRESS recipe** | `span.clj:81-86`; the `<text>` pins the edition implicitly (§5.1) |
| the `:kind :span` **piece** | **ADDRESS, reified** — the suspect | payload is the address's own fields: `{:kind :span :source :off :len}` (`span.clj:88-89`); admitted by `kb_span`; identity from the address recipe (`d/topos-of :span`, `span.clj:~112`); indexed by its **source** (`cosmos.clj:38`) |
| the `:kind :methexis` piece | **RELATION** | payload `{:kind :methexis :source src}` (`cosmos.clj:435`) — no payload, no `:demiourgos`; identity over the source (`cosmos.clj:423-428`) |
| `:sequence` (membership) | **RELATION** (intrinsic) | `syntagma.clj:38-56` requires resolvable refs; `sequence-of` |
| `:edition-of` (derivation) | **RELATION** (intrinsic) | `demiourgia` first-edition path; `:ekdosis :parent/:children` is the same claim at cosmos level (§5.1) |
| `:links-fwd` / `:links-back` | **RELATION** (authored, two-ended) | `cosmos/link`; `koine-syndesmoi.md:1-6` |
| `:spans` index | **DERIVED, keyed by the ADDRESS's source — indexing span PIECES, and no longer on any `kb_spans` read path** | `cosmos.clj:23` (init), `:38` (write), `:135-140` (`spans-of`), `:220` (merge). It indexes span **pieces** — the representation the LINK path still materializes, since addresses-as-refs is R2, a separate change — so it is RETAINED in the cosmos value and merged on merge (the migration does NOT drop it). What changed: `kb_spans`' inverse is **derived from the relation records on read** (`{topos, spans [{source, off, len, holders}]}`), and the metadata-only `:hyle.spans` window now carries the relation pieces of the source plus the arrangements holding them instead of materializing span pieces. §10.4 point 4 states the landed shape |
| `:by-author` | **DERIVED** | `by_demiourgos`; authored relations only |
| `:by-provenance` / `:by-member` (inclusion) | **DERIVED — the inverse of membership** | `inclusion.clj:80` `{:by-member {ref {arrangement-topos #{position …}}}}` — it already serves **both** kinds, because both are members |
| `:arrangement` | **DERIVED** (sequence + links projection) | `syntagma` |

**The relation is expressed twice**, and the curated cosmos shows both spellings side by side in
one citation manifest (§10.3). A `:sequence` may hold (a) a **participation topos** — the relation
made explicit, or (b) a **span topos** — the address reified and then asserted as a member. Both
are "this extent is here"; only (a) can say *which extent of which source* without a second lookup.

## 10.3 Side by side: the `:span` piece and the `:methexis` piece

| | `:kind :span` (ADDRESS, reified) | `:kind :methexis` (RELATION) |
|---|---|---|
| Payload | `{:kind :span :source <topos> :off n :len n}` — the address's own fields (`span.clj:88-89`) | `{:kind :methexis :source <ref>}` — a reference, nothing else (`cosmos.clj:435`) |
| Identity recipe | **was** `sha256("span\|<source>\|<off>\|<len>\|<text>")`; **now** `span\|<source>\|<off>\|<len>` (`span.clj:101-113`, RULED Q1, landed `ead9715`) — the edition is no longer pinned in the address; a source is immutable, so the extent determines the bytes | **was** `sha256("methexis\|" source)`; **now** `methexis\|<source>` for the whole piece and `methexis\|<source>\|<off>\|<len>` for a sub-extent (`cosmos.clj:457-467`, landed `ead9715`) — the relation commits to the extent it asserts |
| What identity commits to | source + extent (the text is now a MINT-TIME CHECK, not an identity input) | the extent: the whole source (maximal) or `source@off.len` |
| Author | none (derived from bytes) | none in the piece; the **arrangement's** `:demiourgos` is the participant |
| Inverse today | retired as a quotation (`kb_span`/`:span.admit` gone; the `:spans` index is read by nothing) | `kb_spans {topos X}` → `{topos, spans [{source, off, len, holders}]}`, derived on read (§10.4 point 4) — F-C closed |
| Offset space | the source's rendered bytes (`span.clj:36-45`, `valid-bounds?`) | inherits the source's, i.e. whatever the address means |
| Crossability | refuses a global source at resolve (`demiourgia.clj:178-179`) though the grammar accepts it | accepts a global source structurally (`demiourgia.clj:163-167`) |
| Citation row (curated) | `#1 :kind :payload :ref = :origin` — the piece *is* the address | `#0 :kind :methexis :ref <participation> :origin <source> :span {:source :off :len} :text <extent>` |

The citation rows are from the live curated cosmos — the essay "the write gate, quoted from the
surface" (`b7e46b741507…`, 4 members) cited through `kb_cite`:

```
#0 kind=methexis  ref=da192a0b19d6  origin=e3a71f3d19ec  span={:source e3a71f3d19ec, :off 20, :len 28}  text="=| relation | example | nati"
#1 kind=payload   ref=9872f70943f7  origin=9872f70943f7  title="An essay assembled as passages: the poin"
#2 kind=methexis  ref=55b00213c8c5  origin=e3a71f3d19ec  span={:source e3a71f3d19ec, :off 41, :len 28}  text=" | native form | inverse | m"
```

Note what the RELATION row already carries: **the relation (`:ref` = the participation topos) and
the address (`:span` = source + off + len) in one row.** The split is not a new shape for
citations; it is the shape citations already have — which is why `kb_cite`'s two row shapes
collapse to one once the address stops being a piece (§10.4).

## 10.4 Do the `:span` and `:methexis` pieces need to exist? — the decision

**What it is for, itemized with its line.** (1) To be a link end or sequence member: a span
*address* is refused by `canonical-refs` (`syntagma.clj:38-56`) and by the link path's
`resolve-ref`, so it is materialized first (`demiourgia.clj:152-195`, `:312`; `dissolve-syndesmos`
uses the existing piece, "never created here", `demiourgia.clj:~344`). (2) Mint-time validation
against the source's text (`demiourgia.clj:153-155`; `span/valid-bounds?`). (3) An index key for
`:spans` (`cosmos.clj:38`).

**What breaks if it stays.** (a) **An identity on an address**: the same extent of the same source
gets a topos and an index row even when nobody relates to it, and the row says nothing about who
quotes it. (b) **A remote extent is unusable**: `parse-span-address` *accepts* a global source
(`span.clj:15-27`), but `resolve-ref` refuses it (`demiourgia.clj:178-179`) and `source-text`
needs a **local** piece whose render is a string (`span.clj:36-45`) — so an address that moves no
payload becomes an operation that *requires* the payload, contradicting `koine-syndesmoi.md:51`
("**Never require a payload fetch to author a link.**"). (c) **F-C**: `:spans` answers about
addresses, so the relation's inverse is missing.

**What breaks if it goes** — every consumer, with the change each needs:

| Consumer | Today | Under the split |
|---|---|---|
| `syntagma/canonical-refs` (`:38-56`) | refuses a span address | accepts `pinned@off.len` (§5.2 dialect 1) |
| `link-end` / `dissolve-end` / `resolve-ref` (`demiourgia.clj:152-195`, `:265-284`, `:300-311`) | materializes a span piece | carries the address through; validation moves to read/mint time |
| `syntagma/render-ref` (`:267-291`) | a span member renders the piece's stored text (`d/render :span`) | resolves source+off+len against the source's render at read time |
| `kb_spans` (`facade.clj:389-397`) | span pieces whose `:source` is X | the extents of X that are **quoted**, with their holders |
| `kb_cite` rows (`facade.clj:244`, `resolve-citation` `:183`) | a `:kind :span` row shape and a `:kind :methexis` row shape | one relation row shape (the methexis row already carries `:span`) |
| `:spans` index (`cosmos.clj:23`,`:38`,`:135-140`,`:220`) | keyed by the address's source | becomes the RELATION's inverse (see §10.5); its merge behaviour carries over |

**RULED (2026-10-16): NO — and not for the relation either.** The maintainer's ruling: a `:span`
piece **and** a `:methexis` piece are **both reifications of an address**, and the two stated
motives for the span piece are preserved by validating **at mint** rather than by minting a piece.
So the model is: **an address names an extent; the relation is an arrangement holding an extent.**
Neither piece exists as an identity. The three motives survive their pieces: (1) a link end /
sequence member is an extent **address** (`canonical-refs` accepts `pinned@off.len`, §5.2 dialect 1);
(2) mint-time validation stays mint-time validation — `resolve-ref`'s discipline moves to the write
path without producing a topos; (3) the index is keyed by source and belongs to the **relation**
(point 4 below).

**The four consequences, argued out before any implementation** (the ruling requires these
answered, not deferred):

1. **What `kb_cite`'s rows are keyed on.** A row is `(arrangement, position)` → the member is an
   extent address → the row carries `:extent {source off len}` (the ADDRESS), `:origin` / `:title` /
   `:demiourgos` (the SOURCE document, attributed) and the quoted bytes. Nothing is lost: the row is
   *derived from the arrangement*, which is content-addressed, so a citation still pins exactly
   (arrangement topos + position + extent — §5.2's "a citation must pin" holds for all three).
   `:ref` stops being a piece topos and becomes the address; `resolve-citation`'s span branch
   (`facade.clj:183-223`) goes away with the piece.
2. **What `kb_methexis_resolve` resolves — a LOCATION, not a concept.** Given an extent address it
   answers *where* the extent is and *what* it says (source document, title, maker, bytes, bounds
   check). "Who transcludes this" is the CONCEPT query and is a different read: the inverse index
   (point 4). Today the tool takes a participation topos only because a participation is a piece;
   under the model there is no such topos to pass in, so the tool's argument becomes the address.
3. **Adoption's re-pin becomes well-defined — conditional on F-B.** Today a spanned participation is
   refused (`{:cause {:cannot-adopt-across-a-span …}}`, `demiourgia.clj:604-605`) because
   `content-origin` walks *pieces* and the extent space was not stable across editions. Under the
   model a position holds an extent address, so re-pinning it is the **same address** validated in
   the adopted edition's visible text: well-defined whenever the extent exists there, refusable with
   a typed cause when it does not (the same discipline as a diverged lineage). The condition is the
   extent space, not the piece — which is why §10.6 is a **prerequisite**.
4. **One inverse read serves BOTH — a vector of extent rows, each carrying its holders.**
   **As implemented** (`ead9715` + the catalogue step, address/relation arc): `kb_spans {topos X}`
   returns `{topos X, spans [{source, off, len, holders [arrangement-topos …]} …]}` — a VECTOR of
   extent rows **derived on read** from the relation records, with no index to keep in step. It
   answers the address's question ("which extents of X are quoted") and the relation's ("by whom")
   in one call. (This is NOT the nested `{source → {extent → #{holders}}}` map this section first
   sketched — the shape that landed is flat and derived, which is cheaper and cannot drift; the
   sketch is corrected here rather than left in the record.) **F-C dissolves exactly there** — it
   was never two indexes; it was one index on the wrong side, and the landed read needs none.

**If a piece survives, it survives as a CACHE with a stated cache discipline, never as an
identity.** My measurements do not argue for one: `spans-of` is 5 O(1) lookups in **0.0641 ms** and
the *inverse* by brute scan is 5 sources × 4,058 hyle in **0.055 ms** (≈0.011 ms per source) —
§10.10. The index is for **scale and expressibility**; at 4k hyle a scan is nothing, so a cached
piece would have to earn its keep against a stated invalidation rule (rebuilt on admit, dropped on
merge like the ANN graph) rather than being an identity by default.

## 10.5 What a relation's identity must commit to

Four candidates, worked against adoption and against repetition.

**RULED (2026-10-16): the EXTENT `(source, off, len)` — not the source alone, not the holder.**
This corrects my R6 ("keep `sha256("methexis|" source)`"), and the reason is decisive: a relation
that commits to the source **alone** cannot distinguish two extents of the same source, and cannot
represent what it asserts. The four candidates, worked:

**(a) The source alone — the recipe as it stood** (`sha256("methexis|" source)`,
`cosmos.clj:423-428` at the time) → **REJECTED by the ruling, and replaced at `ead9715`.** The
spelling survives only as the WHOLE-PIECE (maximal-extent) case, `methexis|<source>`, which is why
the ~10k existing whole-piece participations are unchanged; a sub-extent now commits to
`methexis|<source>|<off>|<len>`. For a whole-piece participation the source *is*
the extent (the degenerate case, `@0.len`), which is why it has looked adequate; for a spanned one
the extent was carried only *transitively* (the span topos sat in `:source`), so the relation's own
identity said nothing about the extent it asserts.

**(b) Address + holder** → **rejected**: two holders become two relations, identity-transparency
fails, and the holder is committed twice — the arrangement's `:sequence` already carries it, with
the participant's `:demiourgos`.

**(c) Address + position** → **rejected**: an edit shifts indices, so every edit re-mints relations;
`adopt-ref` already treats a position as an **edit target**, not identity (`demiourgia.clj:693`).

**(d) The extent `(source, off, len)` — DECIDED.** The same extent held twice is **one** relation
with N holders: exactly Nelson's sentence, and exactly what the arrangement machinery already does.
*Measured now:* 5 participations in the curated cosmos, each held by one arrangement, and 8
arrangements holding the **same ref at two or more positions** (up to ×7) — plus the live
demonstration in §10.11, where one extent transcluded twice yields **one** relation at two
positions. The **holder is not in the identity** because the holder IS the arrangement: attributed
(its `:demiourgos`), immutable, and committed in the arrangement's own `:sequence`.

**The authorship gap, named.** The current `:methexis` payload carries **no `:demiourgos`**
(`cosmos.clj:435`) — an assertion with no attributed author. In practice the arrangement supplies
the attribution (its maker is the participant), but the relation *record* asserts nothing about who
made it, and an assertion with no author is not the authorship rule §1 states. Under the ruling the
gap closes **structurally** rather than by adding a field: the relation **is** the arrangement's
membership, so its author is the arrangement's `:demiourgos`, exactly as for every other intrinsic
authored field (`:sequence`, `:edition-of`). A participation that crossed a Koine boundary would
then need no author of its own either — see §10.7.

**Adoption under the ruling.** `adopt-ref` re-pins a position by minting a participation of the
adopted target — `(c/methexis kosmos tgt)` — swapping it into the arrangement (`sy/replace-at`) and
recording an `:adoption` piece linked to the document, the old ref and the new one
(`demiourgia.clj:693-758`). Under **(d)** the new relation is the **same extent address** validated
in the adopted edition: well-defined whenever the extent exists in that edition's visible text, and
refusable with a typed cause when it does not (the diverged-lineage discipline, applied to an
extent). Under **(b)** the re-pin becomes "a new relation", with the audit record as the only tie;
under **(c)** the adoption's own input is the position, which is circular.

**The measured limit that the split explains.** A **spanned** participation is not adoptable at
all today: `content-origin` refuses to walk across a span — `{:cause {:cannot-adopt-across-a-span
…}}` (`demiourgia.clj:604-605`). So "structural versioning survives a restart" holds for
whole-piece participations only. Under the ruling this is not a mystery: a spanned participation
**is** an extent address, and re-pinning it is well-defined exactly when the extent space is stable
across editions — the condition of §10.6, which is why that section is a prerequisite and not a
sibling.

## 10.6 F-B restated: the extent space is defined once, on the rendered bytes

The rule is already recorded, in the address parser's own docstring (`span.clj:15-27`): "a span's
offsets are measured against ONE edition's **rendered bytes**", and in §5.2: offsets "are a
projection into the resolved edition's text". `span/source-text` (`span.clj:36-45`) implements it
as `d/render` of the source piece, requiring the render to be a **string**.

So the single definition belongs to **`dispatch/render`** (the canonical render), and F-B is not a
span bug at all: for the kinds ingest serializes (`:block`, `:source`), `render` returns the
payload envelope, so the extent space itself is wrong — for spans, for `kb_cite` rows, for
`:spans` bounds, and for adoption's extent stability at once. Fixing the render for those kinds
fixes all four. Note the sharp edge: a raw `:source` record renders as a **map**, so
`source-text` returns nil and a span into it has no text at all (silently `{:bad-span …}`).

**RULED (2026-10-16): this is a PREREQUISITE, not a sibling.** The ruling: "the extent space must
be defined once (the visible text) before any of this is worth re-keying." Two consequences belong
here rather than to the F-B fix itself: (1) **Q1's second reason lives here** — with `<text>` in
the address recipe, an address **cannot be computed for a remote extent without fetching payload**,
which is exactly why the grammar accepts `kosmos:<cid>:<topos>@off.len` while `resolve-ref` refuses
a global source (§10.7); dropping `<text>` is what makes "name an extent without moving payload"
possible at all. (2) Every re-key in §10.8 is only *worth doing* once the space is stable, because
re-keying against an unstable space would have to be repeated — so the F-B fix goes first and this
design follows it.

## 10.7 Crossability: an address moves nothing; the relation crosses if authored

The recorded rule: D1 (no vector, no payload crosses a boundary) plus `koine-syndesmoi.md:1-6`
("**authored relations cross the Koine; derived relations do not**") and `:51` ("Never require a
payload fetch to author a link").

Under the split this is clean, and it is a *feature*:

- **An address naming a remote extent moves nothing.** `kosmos:<cid>:<topos>@off.len` is a string;
  the grammar accepts it (`span.clj:15-27`). Bounds cannot be checked locally — that is what makes
  it cheap, and it mirrors `link-end`'s existing acceptance of a locally-absent end when the
  adapter carries koine provenance ("existence ≠ payload", `demiourgia.clj:265-275`).
- **The relation is what crosses, and only if authored.** `kb_transclude` keeps structural
  acceptance of a global source (`demiourgia.clj:163-167`: "SYNTHESIS ops (methexis/span) keep
  F1's structural acceptance"); `kb_link` requires the adapter's proof (`tie-syndesmos`,
  `demiourgia.clj:~314-330`).
- **The derived inverse does not cross** (`:spans`, `:by-provenance` are local), which is exactly
  the rule's second half.

**RULED (2026-10-16): no — the relation does not carry the far holder.** The relation is **ours**
(the holder is local and attributed); the extent may name a remote source; the far side learns
nothing about our holder unless we publish, because the far inverse is DERIVED and derived
relations do not cross (`koine-syndesmoi.md:1-6`).

**Consistency check against the federation oracle shape** (`federation-semantic-sketch.md`): the
only thing D1 lets cross is a **ranking oracle answer `{topos, rank/score}`** (`:45`, `:186`) — a
**location plus a rank**, with "no vector and no payload" leaving (`:128-145`). Nothing in that
shape can carry a holder: the answer names topoi, not relations, and `koine-syndesmoi.md:97` states
the same limit from the other side ("availability tells you who *has* the bytes, never who
*published* them"). The ruling is therefore consistent with the recorded oracle — and it is why a
participation needs no author of its own (§10.5).

**Today's reification breaks the rule**: to link a *remote extent*, `resolve-ref` demands a local
source and its text (`demiourgia.clj:178-179`, `:184`) — a payload fetch for an authoring act.

## 10.8 The migration, measured

**Counts in the real corpora** (§10.10 for the raw output): the curated dogfood cosmos holds
**5 `:methexis`** and **4 `:span`** pieces (4,197 topos, 57 syntagmata, 121 link arcs); the bench
corpora hold **10,292 `:methexis`** pieces (cosmos-1 666, -2 1,332, -4 2,664, -5 3,330, -10 240,
ekdosis-stress amplified 666 + burst 666, regrow 727, pdfdoc 1) and **1 `:span`** piece; the BEIR
corpora hold 0 of each. *(After the 2026-10-16 evening rebuild + re-annotation the instrument holds
4,331 pieces: block 4,206 · source 52 · syntagma 58 · span **5** · methexis **8** · payload 2, all
authored by `example/kb-dogfood-loop` except the spans and participations, which carry no
author — §11.4.)*

**The scan that decides the cost** (`167031f`, another session): **the bench corpora and the
fitness stores hold 0 editions and 0 spans.** So the answer to "how many exist" is **nothing in
production data**: the span-identity change (§10.4) and even a recipe change (§10.9 Q1) have **no
production corpus to re-key**, and the migration table below is about the dogfood instrument. The
same scan found pre-existing `:payload` drift in `target/bench/cosmos-5`/`-10`, the `fitness-*`
stores and the `.db` copies — unrelated to this design; recorded so it is not mistaken for fallout.

> **Correction (2026-10-16 evening, after `a5d9cbb`):** the scan does **not** cover the curated
> dogfood cosmos. It held **5 span pieces and 8 participations** when this paragraph was written,
> and the F-B offset-space fix made them stop verifying — the store refused to boot until the
> instrument was rebuilt (~10 s, and the rebuild is where the per-agent attribution was re-minted
> too). So the "free migration" claim holds for **production data**; in the **instrument** the cost
> is one rebuild. Measured before/after and the address pairs: §11.4-§11.5.

**What changes identity under each candidate:**

| Candidate | Stored addresses that change |
|---|---|
| Make addresses storable, keep the piece (`:span` becomes optional) | **LANDED as the first half** — a relation now commits to an EXTENT (`methexis\|<source>\|<off>\|<len>`, whole piece keeps `methexis\|<source>`), so an address is storable where a ref may live (`ead9715`) |
| Delete the piece | **LANDED for quotations**: `kb_span`/`:span.admit` are retired and a bare span piece is no longer a quotation (the link path can still materialize one as hyle). Every stored `:span` topos leaves `:sequence`, `:spans` and link ends: 0 in production data, 5 in the curated instrument |
| **Change the address recipe (DROP `<text>` — RULED, §10.9 Q1)** | **LANDED at `ead9715`**: `span\|<source>\|<off>\|<len>` and `methexis\|<source>\|<off>\|<len>`. Production data: 0 to re-key (the scan above). The instrument: one rebuild, which is what happened — twice in one day (F19, F20) |

**The precedent is exact and reusable**: `scripts/rekey_legacy_tiers.clj` — a recipe change that
"altered only ADDRESSES, never piece content … RE-KEYS rather than rebuilds", recomputing both old
and new addresses from content ("the current `:hyle` key is never trusted as an input"), remapping
**"`:links-fwd` and `:links-back` keys AND values, `:by-author` values, `:spans` keys and values, a
`:methexis` piece's `:source`, a `:span` piece's `:source` (its topos depends on the source), a
`:syntagma` piece's `:sequence` and `:arrangement`, and an `:ekdosis` `:parent`/`:children`"**,
re-keying the sidecar's vectors with the pieces, discarding the ANN graph rather than corrupting
it, and **throwing** on a reference that resolves to neither a known old nor a known new address.
That list is precisely the reference-site inventory this migration needs.

## 10.9 Recommendation, and the open questions that need a nod

**RULED 2026-10-16.** R1-R5 accepted as written; R6 revised; Q1-Q4 decided; the tool surface
deliberately left open (it is a contract, and the maintainer owns it).

- **R1 — Name the split** in `GLOSSARY.md` and `ARCHITECTURE.md` (address vs relation). Docs only.
  **ACCEPTED.**
- **R2 — Make an address storable wherever a ref may live** (`:sequence`, `:source`, link ends):
  §5.2 dialect 1. This alone removes the "materialize to link" path and makes remote extents usable.
  **ACCEPTED.**
- **R3 — Move span validation to read/mint time** without minting an identity. **ACCEPTED** — and
  under Q2/Q3 this is what *preserves* the reification's motive ("a missing end is still an error,
  never a dangling edge", `demiourgia.clj:312`) without the piece.
- **R4 — Give the RELATION its inverse.** **ACCEPTED and LANDED** (address/relation arc), with the
  shape the implementation settled on: **a flat vector of extent rows carrying their holders,
  derived on read** — `kb_spans {topos X}` → `{topos, spans [{source, off, len, holders}]}`, no
  index to keep in step (§10.4 point 4 carries the correction to this section's earlier nested-map
  sketch). F-C dissolves there.
- **R5 — Make the extent space explicit and single**: `dispatch/render`'s string for the payload
  kinds. **ACCEPTED — and ruled a PREREQUISITE** (§10.6). **NOT DONE**: the offset-space fix
  (`a5d9cbb`) is the prerequisite's first half; the render contract itself is the second, and it
  must be **verified before anyone acts on it** (a reader must not take F-B's closure for the
  render's — see §4 F-B's status note).
- **R6 — REVISED by the ruling, and LANDED at `ead9715`.** Not "keep `sha256("methexis|" source)`":
  a relation record's identity must commit to **the extent `(source, off, len)`**, never the holder.
  The landed recipes: `methexis|<source>` for the whole piece (the maximal extent — unchanged, so
  the ~10k existing whole-piece participations keep their addresses) and
  `methexis|<source>|<off>|<len>` for a sub-extent. Reasoning and the four candidates: §10.5.

**Q1 — RULED: DROP `<text>` from the address recipe.** Two decisive reasons: (a) a source is an
immutable content-addressed piece, so `(source, off, len)` **already determines the bytes** — text
in the address is redundant information, and redundant information in an identity is a second
source of truth waiting to disagree; (b) with `<text>` in the recipe the address **cannot be
computed for a remote extent without fetching payload**, which is exactly the asymmetry of §10.7
(the grammar accepts `kosmos:<cid>:<topos>@off.len`; `resolve-ref` refuses a global source).
Dropping `<text>` is what makes "name an extent without moving payload" possible at all. **Fidelity
is not lost**: the quoted bytes belong to the RELATION (the holder side — local and attributed), so
a citation still commits to what it quotes; it stops being committed in the *address*. Cost: §10.8's
third row — and **F-B is a prerequisite, not a sibling**.

**Q2/Q3 — RULED: neither piece survives as an identity.** A `:span` piece and a `:methexis` piece
are both reifications of an address; the relation is an arrangement holding an extent. If a piece
survives at all it is a **CACHE with a stated cache discipline** (rebuilt on admit, dropped on merge
like the ANN graph), never an identity — and my measurements do not ask for one (§10.4).

**Q4 — RULED: no, the relation does not carry the far holder.** The relation is ours; the extent may
name a remote source; the far side learns nothing unless we publish, because the far inverse is
derived and derived relations do not cross. Checked against `federation-semantic-sketch.md`'s oracle
shape — consistent (§10.7).

**NOT RULED — the tool surface, which needs the maintainer's nod.** Retiring the pieces almost
certainly **collapses `kb_span` and `kb_transclude` into one verb**: *author a participation over
this extent*, defaulting to the whole piece (`@0.len`). That changes the MCP catalogue (28 tools),
which is treated as a contract, so this memo writes the model and its consequences and **implements
nothing**. Consequences to weigh when it is ruled: `kb_span`'s mint step disappears (no topos to
return) and `kb_spans` becomes the extent read; `kb_transclude`'s argument becomes an extent address;
`kb_methexis_resolve` takes an address instead of a participation topos (§10.4 point 2); and the
annotation recipe in §10.11 loses a step.

**Sequencing.** (1) **F-B first** — the extent space is a prerequisite (R5/Q1), and the separate
session's offset-space fix is already landing; (2) then R2/R3/R4 + the recipe change Q1 rules in,
which together are one arc; (3) the migration is **free in real data** (0 spans/editions in every
real store, §10.8) and exercised only against the dogfood instrument (rebuild + re-pass ≈15 s,
idempotent). The ekdosis / first-edition arc has **landed** (F-A at `167031f`), so the lineage and
participation paths are stable.

**Cross-workstream note (not this file's to fix, routed to that owner):** the F-A/F-D fix left five
prose sites still saying `:ekdosis` where the slice field is now `:edition-of` —
`store/enfilade.clj:89`, `store/metadata.clj:21`, `mcp.clj:2052`, `grant.clj:76`, `cosmos.clj:384`
and `:403`. Docstrings/comments only, no behaviour.

## 10.10 Raw measurements and the dogfood consult

**The curated cosmos (rebuilt this session, then re-curated).** `kb_stats` after the code ingest:
`{:topos 4181, :syntagmata 52, :by-kind {:block 4077, :source 52, :syntagma 52}, :link-arcs 104}`;
after the curation pass: `{:topos 4197, :syntagmata 57, :link-arcs 121}` (pass exit 0, the five
documented non-idempotent steps re-run). Piece census from the parsed cosmos:
`{:block 4077, :source 52, :syntagma 57, :span 4, :methexis 5, :payload 2}`; **4 of the 5
participations are spanned**; 4 distinct span topoi; `:spans` index **2 keys / 4 rows**.

**The two halves' cost, side by side** (measured on the curated cosmos *before* the 2026-10-16
rebuild, when it held 4,058 hyle; the census above is after):

```
FORWARD  (participation -> its source): `methexis-source` is a map read
  5 lookups in 0.120 ms (0.0241 ms each)
INVERSE  (source -> who participates in it): today, a SCAN of :hyle
  5 sources x scan of 4058 hyle: 0.055 ms total (0.011 ms per source)
the :spans TWIN: `spans-of` is an INDEX read, O(1)
  5 spans-of lookups in 0.0641 ms
what the index holds: {"e71910bca8ba" ["e12b30361202"], "3b5cd1504113" ["096f63890f38" "f493b0c6c228"], "1c447b37679c" ["cb39a5363ebc" "0c1acca1989b"]}
```

**The bench corpora** (`:methexis` / `:span` per file): cosmos-1 666/0 · cosmos-2 1,332/0 ·
cosmos-4 2,664/0 · cosmos-5 3,330/0 · cosmos-10 240/0 · ekdosis-stress amplified 666/0 and burst
666/0 · regrow/cosmos.edn 727/0 · pdfdoc/demo-cosmos.edn 1/**1** · dokimasia/{scifact,nfcorpus}
0/0. **Total: 10,292 participations, 1 span.**

**Timings observed this session** (warm instrument): dogfood rebuild **4.48 s**; code ingest ≈1 s;
curation pass ≈10 s; `kb_ask` **2.05-2.18 s** per query including JVM boot; the inclusion index
rebuild on demand **12.5 ms** over 4,125 members; `kb_cite` on the essay 3.0 s (boot included).

**The dogfood consult** (the rebuilt cosmos answering for itself; `--limit 3`, warm):

| Query | Top hit (with citation) |
|---|---|
| "methexis identity transparent address of a participation" | `docs/MCP.md` participation #27 `7bd543c12510` (57.70) |
| "span is address what it does is methexis" | `docs/research/ekdosis-methexis-semantics.md` participation #9 `ab4e9a616cce` (99.68) |
| "span refs are materialized as span hyle first" | `src/clojure/knowledgebase/demiourgia.clj` participation #31 `eb22588f84e0` (32.70) — **the reification's own words, retrievable and citable** |
| "authored relations cross the Koine derived relations do not" | `docs/research/transport-protocol.md` participation #31 `be4bc27bb8d7` (98.07) |
| "who participates in this source inverse" | `docs/research/document-content-relations.md` participation #38 `f0293f36df2f` (33.75) |

The third row was verified end to end: the hit's citation carries
`:document/:origin/:title/:uri` and `:role :member, :participation 31`, and its snippet is the
`tie-syndesmos` docstring ("…ndesmos between two refs; both directions recorded. A ref is a
whole-piece topos…"), which `grep -c "materialized as span hyle first"
src/clojure/knowledgebase/demiourgia.clj` → **1** (line 312) confirms is the source's own text.

**FINDING (retrieval, new this session).** The exact sentence from the address parser —
"offsets measured against the rendered bytes of one edition" — returns **0 hits** semantically,
although its block **is** in the cosmos: the lexical query `mis-measure` retrieves
`src/clojure/knowledgebase/span.clj` participation #3, block `544f2c18dc14`. So the semantic leg
missed a piece containing nearly the query verbatim. Repro: `kb_ask "offsets measured against the
rendered bytes of one edition"` → `hits 0`; `kb_ask --mode lexical "mis-measure"` → the span.clj
block. **Recorded, not worked around.**

## 10.11 Findings annotated in the cosmos itself

Per the maintainer's standing instruction, the findings of this section are **authored into the
dogfood cosmos through the MCP surface** (not written around it), so the next search over this
material can find them: a syntagma whose members are transclusions of the very pieces cited here
(`kb_transclude`), extents of them (`kb_span`), syndesmoi between a finding and its evidence
(`kb_link`), and prose blocks (`kb_admit`) — including **the same extent transcluded twice**, which
is the live demonstration of §10.5(a). The observed authoring pattern (a transclusion alone does
not appear in the relation's inverse unless a forward link is also authored) is recorded in
`usertest/` with the rest of the session's findings.

**Forward link — LANDED.** Under the rulings (§10.9), steps 3 and 4 of that recipe (`kb_span` then
`kb_transclude`) collapsed into **one verb**: *author a participation over this extent*. The
address/relation arc retired `kb_span`/`:span.admit`, made `kb_transclude` take the extent directly
(`{"source": "<topos>@off.len"}`) and validate it at mint, and reshaped `kb_spans` into the
relation's inverse. The driver described above is written against the older surface and was patched
with it — this section stays as the record of the pattern, not as instructions to call `kb_span`.

---

# 11. Proposal: `:demiourgos` should be a DERIVED claim, not a caller-supplied one

> **UPDATED 2026-10-16: LANDED as `a702b3a`.** The rule as implemented: with principals
> configured the author is **derived from the verified principal**; a supplied author naming that
> principal is honoured; a **contradicting** claim refuses `{:demiourgos-mismatch {:op … :claimed …
> :verified …}}` and nothing lands; a supplied `:key` must equal the verified `:key-id`, and the
> piece itself never carries a key (the `:authority` side map records it — the `:default` recipe
> digests `(:key demiourgos)` when present, so a key in a piece would move its address); with no
> principals configured the claim stands exactly as before. There is still no tool-surface change
> (no new tool, no new argument).
>
> **Which document to trust, if the two differ:** the CLI design's **§7.6** is the operational
> statement (DECIDED `a702b3a` — the five-row table, the "why a flag cannot re-enable it" reason,
> and the constraint on the unshipped write verbs). This section is the **argument's record**: the
> finding, the measurement, and the proposal as it was made. Where they disagree, §7.6 is newer
> and cites this one.

**Status: the PROPOSAL below records the state of 2026-10-16 BEFORE the fix. It was implemented at
`a702b3a`; read it as "how the case was made", not as current behaviour.**

## 11.0 The finding

`:demiourgos` **WAS** the **last caller-supplied identity claim** in the write path (landed as a
derived claim at `a702b3a` — see the note above). P1 made the *requester* derived from a verified
Prosopon; P2 made *authority* server-assigned (grants); `:demiourgos` was, until `a702b3a`,
whatever the caller put in the piece. And it is not a note *about* the
piece: it is digested into the topos (`normalize-demiourgos`' docstring, `demiourgia.clj:84-95`:
"Digests are unchanged: the recipes read `(:name dm)`"), so it is part of what the piece **is**.

**Measured this session, before the fix** (direct read of the store; the surface could not boot it,
which is the F-B consequence below): the curated cosmos carried **four generic labels** —
`anagnostes` (the build's silent default: 3,715 blocks + 42 sources + 42 syntagmata),
`code-ingest` (the code ingest's: 362 + 10 + 10), `curator` (the pass's: 5 syntagmata + 2 payloads),
`omp-dogfood` (the annotator's: 2 blocks + 1 syntagma) — and the **spans (5) and participations (8)
carried none at all** (`:NONE`). Not one of those names identifies the agent that made the
assertion, which is precisely what the maintainer's instruction says is worthless as an audit
trail. §11.3 records the fix that was applied (an explicit, required `--author` per driver, in the
repo's own `<operator>/<agent>` shape).

## 11.1 The honest end state

When a **verified principal is present** (principals configured), the author is **derived from it**:
the write path takes the author from the verified Prosopon, and a `:demiourgos` in the piece that
**contradicts** it is refused with a typed cause (e.g. `:demiourgos-mismatch`, the shape
`:imported-grant` already uses). With **no principals configured** (the dev path) the claim stands
as it does today — the field keeps working, it simply stops being *verified*.

This mirrors what P1/P2 already did, in the identity model's own words
(`docs/research/identity-model.md:304`): "the requester is **DERIVED from the verified Prosopon**,
replacing the self-declared string." `:demiourgos` is the same class of field and **now has had
the same treatment** (`a702b3a`; it had not when this was written).

## 11.2 Blast radius

| Surface | Today (before `a702b3a`) | Under the proposal (now TODAY — landed) |
|---|---|---|
| tools taking an author | `kb_admit` (inside `piece`), `kb_compose`, `kb_transclude` (via the piece), and the drivers' `--demiourgos`/`--author` | the field stays accepted on the wire (compatibility) but is **refused when it contradicts** a verified principal |
| the dev path (no principals) | any string | **unchanged** — nothing breaks for local work |
| `kb_by_author` | indexes the claim | indexes the derived author: the index becomes trustworthy instead of decorative |
| `:source` record provenance | the ingest writes the claim | the derived author — a corpus ingested under different principals gets verifiable provenance |
| identity recipes | `(:name dm)` is digested | **unchanged**: the derived author has the same shape, so no topos changes |
| existing stores | — | a corpus minted under a claim stays valid (its topos is what it is); **nothing re-mints** |

**Cost:** `anagnosis/ingest` is pure and takes `:demiourgos` as an argument
(`anagnosis.clj`); the verified path needs the principal threaded into it — the same shape P1 gave
the MCP write path. No read contract changes.

## 11.3 What was done instead (the fix that IS in place)

Because the derivation needs the nod, the drivers were made honest about the claim:
`scripts/kb_dogfood_build.clj`, `scripts/kb_code_ingest.clj`, `scripts/kb_curate.clj` and
`scripts/kb_annotate_findings.clj` now take a **required** author with **no default** — an
`--author <operator>/<agent>` (the build keeps the flag name `--demiourgos`), in the repo's own
principal shape (`docs/MCP.md:65-68`'s `ada/scribe`; the Prosopon model names the same split,
`docs/GLOSSARY.md:282-303`). A re-run by a different agent cannot inherit someone else's
attribution: it must state its own. The rebuilt dogfood cosmos carries
`{:name "example/kb-dogfood-loop"}` on all 4,318 authored pieces, and the four generic
labels occur **0** times in it (read-back in §11.4).

## 11.4 The read-back (before → after)

```
BEFORE (direct read; the surface refused to boot it - the F-B consequence):
  block     {{:name "anagnostes"} 3715, {:name "code-ingest"} 362, {:name "omp-dogfood"} 2}
  source    {{:name "anagnostes"} 42, {:name "code-ingest"} 10}
  syntagma  {{:name "anagnostes"} 42, {:name "curator"} 5, {:name "code-ingest"} 10, {:name "omp-dogfood"} 1}
  payload   {{:name "curator"} 2}          span {:NONE 5}     methexis {:NONE 8}

AFTER (rebuilt, re-ingested, re-curated, re-annotated with --author example/kb-dogfood-loop):
  STORE BOOTED OK (verify-cosmos! passed); pieces: 4331
  block     {{:name "example/kb-dogfood-loop"} 4206}
  source    {{:name "example/kb-dogfood-loop"} 52}
  syntagma  {{:name "example/kb-dogfood-loop"} 58}
  payload   {{:name "example/kb-dogfood-loop"} 2}   span {:NONE 5}   methexis {:NONE 8}
  kb_by_author "example/kb-dogfood-loop" -> total 4318
  old labels present in the rebuilt store: anagnostes 0 · curator 0 · code-ingest 0 · omp-dogfood 0
```

**How many objects changed address:** every kind whose recipe carries the author, plus every span
and participation (the F-B offset change). Proven by pairs I hold both ends of: the demiourgia
docstring block `5c91ace79421…` → `be1fd3b89dc2…`; the annotation's arrangement `44db2e85b89f…` →
`fa087cd56ba7…`; its span `d849267e44c0…` → `7ad10400f3c4…`; its participation `4b6c7dc666f3…` →
`42e603c3f501…`. The old store is **discarded** by the rebuild (not merged), so the generically
attributed objects are **absent**, not sitting beside the new ones — verified by the 0-counts
above. The spans/participations still carry no author, which is the finding §11.0 states; under
§10.5's ruling their author is the holding arrangement's maker, so this is a *design* answer rather
than a missing field.

## 11.5 The correction to the record (F-B made the instrument stale)

The F-B offset-space fix (`a5d9cbb`) changed what a span's offsets **mean**, so the five spans in
`target/kb-dogfood/cosmos.edn` no longer verified and the store refused to boot. The rebuild
re-creates them (~10 s) and the store verifies again (§11.4's first line).

**This corrects a claim I put in this memo's record:** "0 spans in every real store" is true for
`target/bench/*` and the fitness stores — where the free-migration argument actually applies — but
it was **wrong for the curated dogfood cosmos**, which held 5 span pieces (and 8 participations)
when the claim was written. The instrument is not production data: the migration is free in the
corpora, and costs a rebuild in the instrument.

---

## 12. IMPLEMENTED (2026-10-16) — the arc, step by step

*Written by the implementing session. §1–§11 are the design and its argument; this section is the
record of what landed, in the order it landed, with the evidence each step carried. It appends to
the memo and rewrites none of it — the §10.2/§10.8 corrections belong to this file's author.*

Three commits on `master`, one per step, each with its own suite figure from a clean
`git archive`:

| Step | Commit | What landed |
|---|---|---|
| 1 | `ead9715` | The two identities. `span/span-topos` = `span\|<source>\|<off>\|<len>` (no `<text>`); `cosmos/methexis-topos` commits to the EXTENT (`methexis\|<source>\|<off>\|<len>`), whole piece spelled `methexis\|<source>`; `demiourgia/transclude-methexis` validates at MINT and reifies nothing; `dispatch/topos-of :methexis` mirrors the rule (a drift is a boot failure, not a silent one). 737 tests / 3684 assertions, +5 tests / +30 assertions over `af9856b`. |
| 2 | `d7e7b18` | The catalogue collapses: `kb_span` and `:span.admit` are REMOVED, the surface is **27 tools**, and `kb_transclude` is the one write verb over a span or a whole piece. `kb_spans` answers the RELATION'S INVERSE — `{topos, spans:[{source,off,len,holders}]}`, derived on read from the relation records (F-C dissolves: one index, on the right side). `kb_cite`'s relation rows read the extent off the relation. |
| 3 | `3063863` | The migration: `knowledgebase.store.extent-rekey` (pure) + `scripts/rekey_extent_identities.clj` (driver), with a hand-built legacy store in the tests as the RED — the legacy value cannot boot, the migration is what makes it boot. Measured on the real data: **it moves nothing** (see below). Plus the metadata-only `:hyle.spans` window now materializes the relation pieces + holders. |

**The migration, measured on the real stores.** Every plan is `{:moved 0}` and every file is
byte-identical afterwards: no real store holds a span piece or a spanned participation any more,
and a whole-piece relation keeps its address across the ruling.

```
target/kb-dogfood/cosmos.edn    7195 pieces    0 spans    8 relations   verify passes
target/bench/regrow/cosmos.edn 11359           0         727            passes
target/bench/cosmos-1.edn       6989           0         666            passes
target/bench/cosmos-2.edn      13976           0         1332           passes
target/bench/cosmos-4.edn      27950           0         2664           passes
target/bench/cosmos-5.edn      34937           0         3330           REFUSES (:payload)
target/bench/cosmos-10.edn      3962           0         240            REFUSES (:payload)
```

The two refusals are pre-existing `:payload` drift — identical at `af9856b`, the commit before
this arc — and the migration leaves those stores alone rather than half-repairing them. §11.5's
correction is why the curated instrument is clean here: its 5 legacy spans stopped verifying when
F-B moved the offset space, so it was rebuilt rather than re-keyed, and the rebuild mints under
the new identities.

**The one index that stays, and the two paths that must not be confused.** The collapse retired
the `kb_span` TOOL and the `:span.admit` op — it did NOT retire the `:span` KIND. State the end
state plainly, because two workstreams have already asserted the opposite in passing:

- **Link ends keep working, and they mint a span piece.** `demiourgia/resolve-ref`
  (`demiourgia.clj:162-195`) resolves `<topos>@off.len` by validating the extent
  (`span/valid-bounds?`) and, when it passes, ADMITTING a `:span` piece at the extent's address —
  `create-spans?` defaults **true** (`resolve-ref`'s 2-arity), and `cosmos/admit` maintains the
  `:spans` index from it (`cosmos.clj:37-38`). So `kb_link`/`kb_unlink` accept span addresses,
  and `:spans` is LIVE, not vestigial; `dissolve-syndesmos` uses the existing piece and never
  creates one.
- **Transclusion mints a RELATION instead.** `kb_transclude` over the same spelling validates the
  extent at mint and admits a `:methexis` whose payload carries the extent — no span piece, which
  is why §10.11's annotation recipe lost the "mint the address" step.

Both spellings are therefore alive on purpose, and this is the intended end state, not a
half-done retirement: the link path materializes an address because a link END must be a topos,
and retiring that is **R2** (an address storable wherever a ref may live) — still open, named
below. `:spans` is DERIVED and keyed by the ADDRESS's source, indexing span pieces; it is no
longer on any read path of `kb_spans` (the relation's inverse is derived from the relation
records on read, and the metadata-only window materializes relation pieces + holders). The
migration empties it because it drops the pieces it pointed at.

**Still NOT done, named so it is not mistaken for the closure of the ruling:**
- **R2** — an address storable wherever a ref may live (`:sequence`, `:source`, link ends). The
  LINK path still materializes an extent's address into a span piece to serve as a link end, and
  a stored span piece still cites (its row resolves through it to the source). Until R2 lands, a
  span piece is a *representation for link ends*, never an identity: nothing derives a topos from
  one except by recomputing the extent's address.
- **R5's second half** — the render contract. `dispatch/render`'s string for the payload kinds is
  the single extent space; F-B's offset-space fix is its first half and is landed, and the render
  contract itself must still be verified before anyone acts on it (§4 F-B's status note).
- **The diagrams** — `docs/diagrams/**` is keyed to 28 tools and needs a re-pin to 27 (owned by
  another workstream; not touched here).

---

## 13. The arrangement address is PARENT-RELATIVE (2026-10-16)

*Written by the implementing session, appended. §2.1's recipe line is corrected in place because
it is a live statement about the code, not a dated one.*

**What changed.** `arrangement-topos` committed to the lineage ROOT, so naming an edition required
walking to it: bounded, silently saturating past the bound, and O(depth) per piece to verify. It
now commits to the **PARENT** — the topos the arrangement was made FROM — exactly as Git names a
commit (a commit id commits to its parent's id plus its tree; nobody walks to the root to name a
commit):

```
arrangement-topos(parent, sequence) = sha256("arrangement|<parent-topos>|<canonical sequence joined by |>")
```

A **first composition** passes the ORIGIN as its parent, so a depth-1 document keeps **exactly the
address it always had** (measured: `f9114fb1b673f1650b637acc33f66cfe929a48981c67ec8220ff26a723791267`
under both spellings). An **edition** passes the arrangement being edited (`:edition-of`), which
itself commits one hop up. Computing an address is **O(1)**, and no walk happens on any write or
verification path — the reproducing test is `a-chain-past-the-old-write-bound-still-composes`
(260 hops through the write surface, past the 256 bound that used to refuse one).

**Measured, same rig, both trees** (`/tmp/chain_cost.clj`, throwaway; a chain built through the
write surface, one hop per edition):

| | root-relative (before) | parent-relative (after) |
|---|---|---|
| derivation at depth 1 / 50 / 200 | 0.0164 / 0.0387 / 0.1155 ms | 0.0165 / 0.0216 / 0.0334 ms |
| whole-cosmos `verify-cosmos!`, 500 pieces at depth 250 | 0.0681 ms/piece | 0.0221 ms/piece |
| depth 300 chain | REFUSED at hop 258 | builds; 299 hops, 393.6 ms total |

The old recipe's per-piece cost is linear in depth (0.006 ms × depth ≈ 0.177 ms at depth 1000 —
the 177 ms/1,000-chain figure recorded for the F-arc); the new one is flat.

**Four deliberate consequences, stated rather than discovered:**

1. **The root is no longer inside the identity.** "Is B a descendant of A?" is a walk, which the
   `lineage-*` reads already perform — bounded and reporting `:truncated` honestly. Verification
   never needs the root again, so an edition whose parent is MISSING still verifies its own address
   (a shallow clone's commits keep their ids); the lineage reads report the hole.
2. **Identity commits to HOW the edition came to be.** Two identical sequences edited from
   different parents are two arrangements, both citable. The recorded property "editing back to a
   held sequence finds it" is now "…finds it when edited from the SAME parent", and `sy/compose`,
   `sy/locate-arrangement` and `sy/arrangement-of` ask the PARENT for exactly that reason
   (`an-edit-from-an-edition-is-not-the-origins-arrangement` is the reproduction: asking the origin
   instead returns a cosmos with an address that has no piece behind it).
3. **Cap-at-mint withdrawn.** It existed only to bound the write gate's walk. `sy/arrangement-of?`
   is now the O(1) question "does this piece carry THIS document's title and maker" (title+maker
   *is* the stable address), so the 256-hop bound is gone and a legitimate deep chain composes.
   The `lineage-*` read bound (1000) is untouched, truncation and all.
4. **F-A still binds, in the same commit.** The oracle (`dispatch/topos-of :syntagma`) and the write
   path (`sy/compose`/`sy/edit`, `demiourgia`) both derive the parent-relative address; a test pins
   their agreement. Tests that pinned the root-relative recipe were RE-PINNED, named here:
   `arrangement-digest-changes-on-edit-and-is-stable-for-an-identical-sequence`,
   `edits-yield-new-cosmoi-while-elders-survive`,
   `editing-an-edition-chains-and-addresses-from-its-parent` (renamed),
   `editing-back-to-a-held-sequence-finds-it-when-the-parent-is-the-same` (renamed),
   `replace-at-follows-the-same-contract`, `compose-edition-of-an-edition-chains`,
   `adopt-from-an-edition-names-the-origin-in-the-record`,
   `a-tampered-edition-is-still-refused` (its "missing parent" case now verifies — see (1)),
   `compose-edition-of-a-legacy-self-loop-is-accepted-in-constant-time` (renamed: the gate is O(1)
   now, so a same-document loop composes while the reads report it), and the
   `lineage-root-terminates-on-a-legacy-self-loop` test was removed with the function it tested
   (`sy/lineage-root` had no caller left once the address stopped needing the root).

**Migration: FREE, and measured.** No real store holds a piece carrying `:edition-of` — counted in
all seven: `kb-dogfood 7195/0`, `regrow 11359/0`, `cosmos-1 6989/0`, `cosmos-2 13976/0`,
`cosmos-4 27950/0`, `cosmos-5 34937/0`, `cosmos-10 3962/0` (pieces/editions). Zero editions means
zero addresses move beyond the depth-1 case, which is byte-identical.

**Not in this change:** `docs/diagrams/**` (another workstream, already re-pinning: its maps name
the arrangement address), and `docs/MCP.md`'s `kb_ekdosis_lineage`/`kb_compose` rows, which still
spell the rule as origin-derived — they are in another workstream's working tree right now, so the
correction is handed over rather than swept in.

---

## 14. The render consumer, closed — and F6's sibling in adoption (2026-10-16)

*Appended by the session that landed the split. §10.4's consumer table listed
`syntagma/render-ref` as "must change under the split" ("a span member renders the piece's
stored text → resolves source+off+len against the source's render at read time"); this is that
change, forced by a probe.*

**F6** (`cosmos-surface-probes.md`, the standing prober): a document holding an EXTENT
participation rendered the source's WHOLE piece, while `kb_cite` for the same participation
quoted only the extent. Two read surfaces disagreed about what the document contains, and the
render row was only `{:ref :piece}`, so a reader could not tell.

**RULED: a relation renders the EXTENT IT NAMES.** Fixed in both render paths —
`dispatch/render :methexis` (the render of an extent is delegated to the `:span` view, whose own
`render` slices the source's VISIBLE text by UTF-8 bytes) and `syntagma/render-ref` (the row's
`:piece` for an extent participation is `{:kind :span :source s :off n :len n}` — a plain map,
NEVER admitted: an address is not a piece). **One rule, not two shapes:** a row's `:piece` is
exactly what its `:ref` names — the whole source piece for a whole-piece participation (the
maximal extent), the extent's bytes for an extent one. Cost: nothing new is fetched; the slice
comes from the source already in the cosmos, computed per row on demand (the same
`span-text`/`visible-text` path `kb_cite` uses), and the `:span` render method must be loaded
for the slice to exist — every surface that renders requires `knowledgebase.span`.

**The sibling the check found, in `kb_adopt_latest`:** adopting a position that held an extent
participation replaced it with a WHOLE-piece participation in the adopted edition — the document
silently started showing more than it names, the same class as F6, and the reified-span refusal
(`:cannot-adopt-across-a-span`) no longer fires because the participation names the DOCUMENT and
its extent, not a span piece. **RULED: the re-pin is the SAME extent,** validated in the adopted
edition's visible text (`span/valid-bounds?`), which is exactly §10.4 point 3's promise — and an
extent the adopted edition does not have is REFUSED, typed:
`{:extent-not-in-adopted-edition {:source <target> :off … :len … :from-ref … :hint …}}`, with
nothing written. Tests: `render-agrees-with-cite-about-an-extent-participation` (the F6 repro,
asserting byte equality with the citation and the whole-piece case as the maximal extent),
`a-methexis-renders-the-extent-it-names` (the same rule at the `dispatch/render` level) and
`adopting-over-an-extent-participation-preserves-the-extent`.

---

## 15. What a self-contained export owes its reader (2026-10-16)

*Appended by the same session. This examines the export/reachability half of §13's consequence 1
("an edition whose parent is MISSING still verifies its own address") — the sharp edge of taking
the root out of the identity.*

**The question.** `kb_share`'s closure (`demiourgia/reachable`) walks out-links, the DERIVED
children index, methexis sources and span origins. If it does not walk the authored `:edition-of`
edge, a share rooted at an EDITION emits an artifact whose `:edition-of` names a topos the artifact
does not contain: the receiver boots green (§13) and shows a lineage hole.

**Measured, before the fix.** A document `Doc` (origin `[m1]`, edition `[m1 m2]`):

```
kb_share {root: <the EDITION>}  -> count 1   : the edition alone; the parent absent, both members absent
kb_share {root: <the ORIGIN>}   -> count 2   : the origin and the edition; BOTH MEMBERS ABSENT
```

So the hole was not only the parent: the closure did not follow the `:sequence` either, and an
artifact whose entries name members it does not carry is the same defect class (it verifies, and it
is incomplete).

**RULED: the export carries the parents — the closure follows the references a piece AUTHORED.**
`reachable` now also follows a `:syntagma`'s `:sequence` members and a piece's `:edition-of`, on
top of the existing links/children/sources. The rule stated once: **every reference an entry of the
artifact carries must resolve INSIDE the artifact** — the same rule the F-A gate enforces in-cosmos
("a claim the piece carries must resolve where the piece lives"), and the same rule Git's bundle
follows when it includes the ancestors of the refs you asked for. Chosen over "let the read report
the hole" because the hole is not discoverable by a reader of a received artifact: the field names a
topos that is simply absent, and nothing in the artifact says whether that is normal.

**Two consequences, stated.**

1. A share rooted at an EDITION now carries the whole DOCUMENT: the parent arrives, and the parent's
   derived children (its other editions) come with it. That is the intended reading of
   `kb_share {root: <edition>}` — the document that edition belongs to — and it is why the closure
   keeps the derived children expansion it always had.
2. The artifact still refuses to carry what it cannot: a GLOBAL reference is dropped, exactly as
   before (`remove ref/global?`), which is the pre-existing declared-unresolvable class (`the render
   op's `unresolved-global-in` and `kb_resolve`'s report-only window).

**Observation, not a defect to fix here.** An ORIGIN's `:arrangement` field names the arrangement
the document IS (`arrangement-topos(origin, its own sequence)`), and for a depth-1 document there is
no piece at that address — the origin piece itself is the arrangement (F-A). So `:arrangement` is a
self-description on an origin and a real reference on an edition, and it is deliberately NOT part of
the export-honesty check above. Recorded here because it looks like a hole and is not one.

Tests: `a-shared-subgraph-carries-the-claims-its-entries-make` (rooted at an EDITION: the ancestor,
the members, and a walk asserting no entry's reference dangles inside the artifact, on an imported
cosmos that passes `store/verify-cosmos!`).

---

## 16. The authority gate's two defects and two bounds (2026-10-16)

*Appended by the session that owns the gate. Everything here was found by the standing seats and
is fixed in the same slice as this note.*

**F17 — the refusal printed a remedy that could not work.** On a gated store, `:not-granted`
printed a `:required` grant; admitting it did nothing, and the next call was refused with the very
same record. Two causes, one of them a type confusion:

- `grant/check` matched `(when (string? requester) requester)` while the dev-path requester was
  the KEYWORD `:anonymous`, so no grant could ever match a dev-path caller — and there is no
  in-band escalation, because admitting the grant itself needs `:write`.
- the printed record's `:grantee` was that same keyword, so it was not a value any caller could
  satisfy.

**RULED: the requester is ONE type end-to-end, a string.** `koine/default-requester` is now
`"anonymous"`; a verified principal's id already is a string; `grant/check` coerces a stray
keyword (`some-> requester name`) instead of silently matching nothing, and REPORTS the identity it
matched (`:requester`), so the refusal never names a type it could not have matched. The
`:required` record carries that same string, so minting it as printed holds the next identical
call — which the test does. The remedy is for whoever HOLDS `:write` (the operator, provisioning
out of band): a denied caller still cannot self-escalate, and that is the design.

**F18 — two deliberately-ungated tools were gated.** `kb_embed` and `kb_persist` were refused with
`:not-granted` on a gated store although both `mutating-call?`'s note and the teaching documents
call them ungated: they mutate DERIVED/served state, never content (`kb_persist` flushes state
that was already authorized when it was WRITTEN; `kb_embed` fills a vector cache). The code had no
exemption list, so the gate fired on every known tool. **RULED: the exemption is explicit** — a
named `gate-exempt-tools` in `mcp.clj`, with the reason, kept separate from `mutating-call?`
because that classifies CONTENT mutations for the identity gate (P1) while this is the authority
gate's carve-out (P2). The documents and the code now say the same thing.

**F13 — attribution one hop deep: intended, and made followable.** The relation's holder IS the
arrangement that holds it (one hop, by identity: the same extent held twice is ONE relation), so
`kb_spans`' `:holders` lists the direct holders, `kb_cite` cites the direct holder, and
`kb_links_from` is empty for a participation because a transclusion is NOT a syndesmos — all three
are the documented model, not defects (`koine-syndesmoes`' own memo: a transclusion alone does not
appear in the relation's inverse unless a forward link is authored). What was genuinely missing was
FOLLOWABILITY, so `kb_spans` rows now also carry `:holder-docs` — the holder's topos plus its
title and the uri of the source it was ingested from — so a reader asking "who quotes this" can
walk to each holder without a second index.

**The render is bounded (the research seat's 2,482,585-byte anthology).** `kb_syntagma_render`
takes optional `depth` (default 4) and `max_bytes` (default 1 MiB of EXPANSION), threads them
through `sy/render-syntagma`/`render-ref`, and marks every member that did not expand with
`:render-omitted` = `:cycle` (this topos was already expanded), `:depth` (the depth bound) or
`:size` (the byte budget). An unbounded response is the same class of defect as a silent
truncation pointing the other way; a client that wants a marked member renders THAT member as its
own document. `:render-omitted` supersedes the `:cycle true` marker of the previous commit.

---

## 17. Bad addresses: one refusal, two rows (2026-10-17)

*Appended by the session that owns the read surface. The prober's §24 census
(`cosmos-surface-probes.md`) measured six shapes from three mechanisms for the same mistake;
this is the contract that replaces them.*

**The mechanism, and why the guards were decoration.** `facade/parse-topos` delegated a
**string** to `topos/of-value`, which **throws** on a malformed digest, and returned `::invalid`
only for a **non-string** — so every `(= t ::invalid) … (err {:bad-topos …})` guard in the
namespace was **unreachable for exactly the inputs that needed it**. A malformed string came back
out of `handle`'s outer `try` as `{:exception "not a valid topos digest"}` from eight tools while
a non-string got the typed refusal the guards were written for. One input type, two contracts:
`parse-topos` returns the sentinel now (catching the throw), so the guards are live.

**The contract, in two rows and the same vocabulary everywhere:**

| the argument | the answer |
|---|---|
| **malformed** (a bad string, or a non-string at all) | `{:bad-topos <the value>}` |
| **well-formed, absent** (64 hex, no piece) | `{:not-found <the topos>}` |

`kb_similar` — which refuses before dispatch, in its own handler — now applies the same two rows
instead of one `:unknown-topos` for everything; `:unknown-topos` (it used it for all three forms)
and `:not-methexis-or-not-found` (which conflated "absent" with "exists, is not a relation") are
gathered into the two above, `:not-methexis` remaining for the second fact.

**The sharp row is fixed.** `kb_syntagma_render` answered `{"result": []}` for an address that
does not exist — an absent address rendered as an EMPTY DOCUMENT, indistinguishable from a
document that is genuinely empty. `:syntagma.render`, `:links.from`, `:hyle.spans`,
`:ekdosis.alternatives` and `:ekdosis.lineage` now refuse it. This supersedes
`:ekdosis.lineage`'s earlier documented contract ("an unknown topos is not an error: a lone node
summarises as itself"): a missing piece and a piece that is its own lineage root must not look
alike, and the re-pinned test says so.

**One deliberate exception, stated so it is not read as an oversight:** `:links.backlinks` has NO
absent case. "Who points AT this address" is answerable even when nothing is admitted under it — a
dangling edge exists and its target does not — so it refuses only a malformed ref. The census
listed it under the malformed row, not the absent one, and the pin says why.

Tests: `bad_address_test.clj` drives the MCP path and asserts the REFUSAL (not "no crash") for
every tool in the census, across four malformed forms and the absent one. Teeth: restoring the
throwing `parse-topos` fails 48 assertions; disabling the render guard fails 2; removing
`links.from`'s fails 2.
