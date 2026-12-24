# Syndesmoi across the Koine boundary

**Status:** design discussion + the small slice implemented alongside it. Links are the
*authored*, two-ended relation, so they are what should cross a cosmos boundary; the
derived inverse (inclusion) is what should not. **The rule: authored relations cross the
Koine; derived relations do not.** Every claim about existing behaviour carries a
`file:line`; reasoned-but-unverified items are marked `[INFERENCE]`.

---

## 1. Bare ends + provenance (DECIDED)

A link end that names another cosmos is stored as its **BARE topos** (`T`), never as its
`kosmos:<key-id>:<topos>` spelling. The remote origin is recorded in the `:koine`
provenance side map as `{bare-topos #{origin …}}` — the shape `cosmos/merge-koine`
already unions (`cosmos.clj:119`).

**Considered and rejected:** preserving `kosmos:K:T` on the edge. It would force the
`:links-fwd`/`:links-back` indexes (`cosmos.clj:176`,`:184`) to answer for **two spellings
of one identity** — every walk, backlink lookup and merge would need to canonicalise —
while content addressing deliberately makes them the same piece. Rejected: it buys nothing
and taxes every read. (Today a global end is even stored *verbatim and unvalidated*:
`demiourgia.clj:151` returns the ref string as the "topos", so the current code happily
writes `kosmos:K:T` into `:links-fwd` — the bug this slice closes.)

## 2. Resolve-then-link — and why it is sound

Because a topos is `sha256(kind|provenance|payload)` over the piece itself
(`knowledgebase.topos`), the bare `T` **is** the identity; `kosmos:K:T` merely says *where*
`T` also lives. So the write stores `T` and the link indexes keep their exact shape and
byte-stable spellings.

**The ADAPTER resolves; `demiourgia` stays PURE (no I/O).** The adapter (`mcp.clj`) owns
the registry, the session requester and the trust tier, calls the pure
`knowledgebase.koine/resolve` (`koine.clj`), and hands the pure write the bare ends plus
the resolved provenance. `demiourgia` never performs I/O and never sees a `kosmos:` string
it cannot already turn into a topos.

## 3. Never dangling

An unresolvable end refuses **loudly** with `:unresolved-global-ref`, carrying the
resolve report's `:refusals` — and **no edge is written**. "Never dangling" is a property
of the *authoring act*: the link must confirm the far end exists, or it is refused. It is
not a claim that the far bytes are local (§4).

## 4. Existence ≠ payload (the disclosure axis)

Authoring a link needs the target's **existence** only. The `:default` koine policy allows
structural metadata and denies payload (`koine.clj` policy data), and that **must suffice**:
an end is confirmed when the resolve report carries the topos in `:pieces` *or* `:metadata`.
**Never require a payload fetch to author a link.** Consequence: a linked bare end may be
absent from the local `:hyle` (payload denied) yet still be a legitimate, non-dangling
edge — the koine provenance is the proof that it exists elsewhere.

## 5. The trust tier — a separate, orthogonal axis

Two independent axes:

* **Disclosure** — what a peer may READ: `:default` (structural metadata, payload denied)
  vs `:allow-all`. Unchanged.
* **Trust** — what a peer may ASK FOR: cross-cosmos **link authoring** is an ACT and lives
  here. Default **untrusted**; an untrusted peer's link write is REFUSED with a typed
  `:insufficient-trust` naming the peer and the required tier. **` :allow-all` never implies
  trusted** — the axes are orthogonal, and the gate is never inferred from disclosure.

The gate is enforced in the **ADAPTER**, not the pure write: it needs the registry (peer
identity) + the session requester, exactly like a policy check, and the pure write has
neither. The tier vocabulary + the typed refusal are pure data (`koine.clj`), so the gate
is data-driven like every other koine policy.

**Declare now, verify later.** The tier is an **operator-declared** grant (a config field,
no cryptography). Cryptographic *verification* of a peer's identity needs signatures;
`knowledgebase.cosmos-id` gives self-certifying fingerprints (`cosmos_id.clj:28`,`:34`) but
**F1 deferred signing**, so today the tier is declared, not proven. A shared bearer token is
**not** identity (SECURITY.md's honest limits: one static secret, no per-user identity).

**Rationale (a security argument, not timidity).** A cross-cosmos syndesmos is a durable
assertion injected into another trust domain **and** it leaks intent — the pattern of a
cosmos's outbound links reveals what it is investigating. Under the hardening spec's threat
model (agents legitimate but possibly prompt-injected), an ungated link path is an
injection *and* exfiltration channel, and a target's backlink view is where it lands.
Hence: **reads cheap, authoring privileged.**

## 6. The IPFS angle — recorded, not built

A CID/topos is **self-verifying**: if the block is locally available (Apothiki already
stores one digest-addressed block per piece with a manifest; Kubo is the RPC adapter), then
"does the target exist?" is answered **locally, with no Koine round-trip and no trust**.
So existence has **two sources**: local block availability, and the Koine (which tells you
*where* to fetch and *whether* the publisher permits). `never dangling` is therefore FREE
when the bytes are local; the Koine is consulted only when they are not.

Two constraints worth stating, not solving: a **raw block is all-or-nothing**, so IPFS
cannot express "structural metadata without payload" — a permission system over IPFS must
be **encryption + key grants** (a grant *is* the permission), with headers as a separate
small block if structural metadata must be readable without the payload; and IPFS carries
**no authorship** — availability tells you who *has* the bytes, never who *published* them
or under what policy. Attribution and permission stay Koine concerns. **No IPFS-specific
code in this slice.**

## 7. Remote backlinks — limited, permissioned (design only, implementation GATED)

The linker **publishes** (Xanadu: permission to link is granted by publication). A
publication is an explicit, opt-in act naming the peer(s) it is published to — never a
global index, never a broadcast. The **target** may enumerate edges pointing at its pieces
only under **its** policy: per-requester, budgeted, revocable, and only for publications it
has **accepted** — the same shape as the ranking oracle (bounded point answers under a
budget, typed refusals, no bulk disclosure).

**Verifiability is the point:** a published edge must be attributable, or any peer could
inject "X links to your piece". The natural design is a **signed outbound-link publication
verifiable against the publisher's cosmos-id** (`cosmos_id.clj:28`). Signing is not built
(F1 deferred it) — that is the named dependency, not something to fake.

**Explicitly NOT in scope:** a reverse-inclusion index (the bulk disclosure the D1 reasoning
forbids), any push-back path letting a cosmos enumerate its quoters without consent, and any
unbudgeted answering.

## 8. Sequencing

1. **Now (this slice):** local resolve-then-link, never-dangling, idempotence,
   merge-carrying, honest reads of global-spelled ends from merged windows, and the
   **trust-gated** cross-boundary authoring behind the grant check.
2. **Behind signing:** cryptographically *verified* peer identity, then signed publications.
3. **Behind the permission system** (the hardening spec's subject) **and signing:**
   remote-backlink implementation.
