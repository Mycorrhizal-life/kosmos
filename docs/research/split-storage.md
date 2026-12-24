# Split storage — payloads here, metadata there?

> **Status: PARKED — not scheduled; nothing here is implemented.**
>
> A ponder, at the maintainer's steer: *"another point to begin pondering for the
> future is split storage. For example, you could think of storing data locally
> and metadata on IPFS."* This memo changes no code and wires nothing. Every claim
> about existing behaviour cites `file:line`; every reasoned-but-unverified claim
> is marked **[INFERENCE]**. It was written against `master` @ `954ac90`; **§12
> records what changed afterwards** and the citations elsewhere were updated in
> place to the tree at `167822c`, so nothing here describes code that no longer
> exists without saying so. `mcp.clj` was concurrently mid-edit by another
> workstream while it was written, so the two `mcp.clj` references below name the
> function rather than a line.

---

## 1. What already exists, cited

Three storage shapes are in the tree, and the interesting fact is that two of them
are **already** per-piece content-addressed block layouts while the one that talks
to IPFS is not.

### 1.1 `store/apothiki.clj` — per-piece blocks + a manifest (74 lines)

- **One block per piece, named by the piece's own address.** `block-path` is
  `<dir>/blocks/<topos-hex>.edn` (`store/apothiki.clj:16-17`). `save!` walks
  `(:hyle kosmos)` and writes `(pr-str piece)` for each entry, **skipping a block
  whose file already exists** (`:32-38`). Write-once by construction, and the
  filename IS the content address.
- **What the manifest enumerates.** `manifest.edn`, atomically replaced
  (`:39-41`), carries every side map `store.side-maps` declares **`:persisted`** —
  `{:links-fwd :links-back :by-author :koine :authority}`, selected from that one
  declaration (`:31-37`) — plus `:hyle-keys`, the vector of piece topoi, which is
  the piece enumeration. **Before §12, this bullet read
  `{:links-fwd :links-back :by-author}` and nothing else: `:koine` provenance and
  `:authority` grant chains were never written and never read, so a round trip
  dropped them in silence.** The DERIVED indexes are not in the manifest at all:
  they are rebuilt from the pieces on restore (`:65-69`), so a stale index can
  never be served.
- **`restore`** reads the manifest, slurps each enumerated block and `edn/read-string`s
  it (`:43-56`), then `normalize-cosmos`. All-or-nothing: there is no API to fetch
  one piece.
- **Where the mutable head lives.** `generation.edn` (`:18-19`), read/written through
  `cas/GenerationSource` (`:57-65`) and serialized cross-process by an OS file lock
  `<generation.edn>.lock` via `cas/Lockable` (`:67-70`). `save!` does not bump it;
  the CAS decorator does (§4).
- **What it does not do.** No re-hash on read (the `iso27002-assessment.md` §6.1
  finding: "no restore path performs that check"; the boot boundary is the fix).
  No verification, no partial fetch, no cross-cosmos dedup. **It used to omit
  `:koine` and `:authority` from the manifest and read exactly three keys back
  (`:53-56`), so any side map outside those three vanished across a round trip —
  the general defect §12 fixes with a declaration and a guard, so a side map
  added to the core later cannot be forgotten in silence.**

### 1.2 `store/enfilade.clj` — the same shape, one level down, for serving

- Blocks live at `<cosmos-path>.enfilade/blocks/<sha256>` and are named by
  **`sha256` of the serialized bytes**, not by the piece's topos (`:101-116`,
  layout documented `:8-12`). The spine carries `:block-digest` and a
  `:meta-slice` (structural keys only: `:kind :demiourgos :source :sequence
  :edition-of`, `:80-99`) per leaf; `links.edn` carries the forward/backward link
  maps (`:26-31`).
- `materialize-window` (`:298-336`) is the **single resolution point** from digests
  to a real cosmos value, and it ends in `store/verify-cosmos!` (`:336`).
- Consequence worth stating early: the repo has **two** block-addressing schemes.
  Apothiki's block name *is* the identity address; the enfilade's is a digest of
  `pr-str` bytes and needs the spine to be resolved. A remote block store should
  choose the former or it cannot answer "give me topos T" without a spine.

### 1.3 `store/kubo.clj` — real Kubo RPC, whole-cosmos granularity (79 lines)

- `save!` serializes the **entire cosmos** with `pr-str` and sends it as **one**
  `block/put`; the returned CID is written to a local pointer file
  (`:86-92`; the multipart body is assembled at `:67-81`).
- `restore` slurps the pointer file, does **one** `block/get`, and
  `edn/read-string`s the whole cosmos (`:93-102`).
- Therefore: **block granularity = the universe.** One block per *save*, each a full
  copy of everything; no manifest, so nothing enumerates the pieces — the CID names
  the snapshot, not the hyle inside it; and the mutable head lives in a **local
  file the protocol never sees** (`:60-62`; the ns docstring admits it at `:16-19`:
  "the returned CID is remembered in a local pointer file — exactly what IPNS or a
  pubsub topic would distribute in a real federation").
- **What it does not do, and what it does on failure.** The ns docstring's claim
  that content addressing makes the snapshot verifiable against "your own topos
  digests" (`:7-9`) is true of the *claim*, not of this path: nothing in
  `kubo.clj` re-derives a topos. Verification is the boot boundary's job
  (`store.clj:23-52`), which does run after restore. On failure, `restore` is
  now explicit (§12): an absent pointer file is the empty universe, and an
  unreachable node or a refused request throws a TYPED error naming the request
  URL and, for a refusal, the status — never an empty cosmos.

**The anti-pattern, named: *snapshot-as-a-block with an out-of-band local head*.**
It fuses three things the rest of the repo keeps separate — identity (`topos`),
placement (a block), currency (the pointer) — so a re-save re-uploads the universe,
a one-address read costs the universe, and the head is a bare file only one machine
knows about.

**What per-piece blocks buy, and cost.**

| Buys | Cost |
|---|---|
| **Dedup** — identical pieces are identical blocks; apothiki already proves the skip-if-exists shape (`apothiki.clj:37`) | N round trips instead of 1 per save; the local `exists?` shortcut has no cheap RPC twin **[INFERENCE]** |
| **Partial fetch** — one address costs one block, not one cosmos | a manifest must be read and trusted on every boot; it is a new failure point |
| **Incremental replication** — replicate the new blocks, not the snapshot | pin/GC becomes a real concern (Kubo's blockstore is GC'd); `enfilade-design.md` §4 already decided GC is a janitor with three policies |
| **Immutability of the unit** — today immutability is of the *snapshot*; the pieces are immutable too but nothing addresses them individually on the wire | the head gets *harder*, not easier: it is now a manifest CID rather than "the CID" (§4) |

---

## 2. Why the core already permits this

A **topos is a content digest and deliberately transport-free**. `topos/of` is
SHA-256 over a canonical string (`topos.clj:11-30`), and the recipe
(`dispatch.clj:21-34`) contains kind, provenance and payload — never a location.
A topos is plain hex data, EDN-native, and it is the *key* a piece sits under
(`cosmos.clj:17-23`).

Placement is already a **separate axis**, and the code says so out loud. A global
ref is `kosmos:<key-id>:<topos>` (`ref.clj:5`, `:15`, `:24-27`): the key-id names a
cosmos, and a domain is only a discovery alias, never identity (`cosmos_id.clj:5-9`;
`federation-sketch.md`'s settled decisions). The Koine window projection states the
consequence in its own docstring: *"A fetched remote piece enters the window at its
BARE TOPOS — never its `kosmos:`-prefixed key — because content addressing makes the
topos the identity and the cosmos slot an origin, not part of the name"*
(`koine.clj:20-24`). And a CID is simply another content address: anyone holding one
can fetch the bytes and re-derive the addresses they claim (`kubo.clj:16-19`).

**Consequence: split storage is an ADAPTER question.** The missing piece is a store
that resolves a piece in more than one place. Today `UniverseStore` is
snapshot-in/snapshot-out — `save!`, `restore`, nothing else (`store.clj:19-20`) —
and the one cross-cosmos handler that exists materializes **another whole cosmos
into RAM** to answer point questions: `(store/restore (sedn/edn-store path))` per
configured peer (`store/koine.clj:50-66`), wrapped as an in-memory handler
(`koine.clj:186-200`). The point-query protocol already exists (`fetch`,
`koine.clj:169-172`); what does not exist is an implementation of it backed by
blocks fetched from elsewhere. That is the whole of the missing machinery.

---

## 3. The three directions, kept distinct

The trap is that "metadata" means two different things:

- **A piece's own metadata** — its structural slice `{:kind :demiourgos :source
  :sequence :edition-of}` (`koine.clj:179-184`; `store.metadata/metas-of`,
  `store/metadata.clj:19-25`).
- **The derived indexes** — the cosmos-level maps `:links-fwd`, `:links-back`,
  `:by-author`, `:spans` (`cosmos.clj:17-23`) and the derived inverse
  `:ekdosis-children` (`:86-97`), which `normalize-cosmos` **rebuilds rather than
  verifies** (`:102-121`) because nothing in any digest covers it.

Keep them apart, because they have different trust properties: the first is
*derivable from bytes*, the second is *a claim about a set of bytes*.

| | Direction | Invariant it stresses |
|---|---|---|
| **(a)** | **payload remote / metadata local** | **Verification before admission** and **availability**. A local index over absent payloads is exactly today's E6 metadata-only boot with the block store moved off-machine: spine + links local, payload windows materialized per query (`store/metadata.clj:1-7`, `:55-70`, `:102-105`). The only new thing is that a block read can fail or lie. |
| **(b)** | **metadata remote / payload local** | **The index cannot be verified.** Publishing it also leaks the graph (§5.5), and a remote index is un-re-derivable by construction — `:ekdosis-children` is the in-tree demonstration of a derived index that "nothing verifies and nothing in any digest covers" (`cosmos.clj:270-280`). It also re-opens the head question: the index must be *current* with respect to a payload set the owner holds. |
| **(c)** | **split across trust domains** (a cooperative shard holds payloads, the owner holds the index) | **Epistemic asymmetry and revocation.** The shard can serve wrong bytes — verification catches that (§5.1). The shard can answer *existence* wrongly — nothing catches that: existence confirmation is a typed answer to any requester today (`koine.clj:121-129` default policy allows metadata; R2 of `koine-permission-model.md`). Revocation is pull-side only: there is no push path and no remote backlink traversal (M4 of the same memo; the F2a docstring's `## Deferred`). **[INFERENCE]** A shard also learns the owner's *read pattern*, a leak the repo's R-axis does not model at all — that axis asks what a requester learns from a cosmos, not what a holder learns from a client. |

---

## 4. The hardest point: IPFS has no mutable head

**This is the part that resists splitting.** An immutable block store gives you a
content-addressable *value*; it gives you nothing to write *next*, and the repo's
write discipline needs to write next under a compare.

### 4.1 What the discipline actually is

The repo's concurrency story is **compare-and-swap over a generation**:
`GenerationSource` (`read-generation` / `write-generation!`), `Lockable`, and
`cas-save!`, which returns `{:status :ok :generation n}` **or**
`{:status :conflict :expected e :actual a}` (`store/cas.clj:19-30`, `:84-113`). A
durable store must be able to answer "persist iff `expected` equals current". An
immutable block store cannot, **by construction** — there is nothing to update.

### 4.2 Where the head lives today

| Backend | Head | Cited |
|---|---|---|
| Apothiki | `generation.edn`, exposed as `GenerationSource`, locked by `<generation.edn>.lock` | `store/apothiki.clj:18-19`, `:57-70` |
| SQL | a `generation` row in the `apothiki_meta` table (`GenerationSource`), but the `Lockable` mutex is a **file lock under `java.io.tmpdir`**, keyed by a hash of the JDBC URL | `store/sql.clj:101-125` |
| EDN | `<path>.gen` sidecar + `.gen.lock`, via `file-generation` | `store/cas.clj:62-79`, `:99-100` |
| Kubo | **a local pointer file the protocol never sees**, and no `GenerationSource` at all | `store/kubo.clj:55-73` |

Two asymmetries matter and are easy to miss.

1. **`KuboStore` implements only `UniverseStore`** (`store/kubo.clj:55-73`), so with
   Kubo the generation comes from whatever local sidecar the boot builds — the
   `file-generation (str path ".gen")` fallback in `build-state` (`mcp.clj`, the
   `gen-source` binding).
2. **The repo's CAS is machine-local mutual exclusion with an in-band token, not a
   distributed compare-and-set.** `cas-save!` reads the generation, compares it, and
   writes the successor **inside `with-lock`** (`store/cas.clj:84-113`), and
   `with-lock` is an **OS file lock on a local path** (`:62-66`) — for SQL, a path
   under this host's `java.io.tmpdir` (`store/sql.clj:119-125`). The generation
   *token* may be shared (an SQL row, a Kubo pointer) while the *mutex* is not.
   **Consequence [INFERENCE, but mechanical]: two processes on two machines pointed
   at the same shared store take two different locks, both read the same expected
   generation, both report `{:status :ok :generation n}` — and one write is
   silently lost.** Splitting storage does not introduce this; it *exposes* it,
   because a single-machine file lock stops being a plausible serialization point
   the moment the payloads live on a shared node.

### 4.3 The candidate heads

| Candidate | Exists in repo? | Head semantics | CAS? |
|---|---|---|---|
| **The local pointer file** (today) | yes, `kubo.clj:60-62` | last write wins, machine-local visibility | **no** (and not even last-write-wins globally) |
| **IPNS** | no | mutable name over an immutable block; resolvable by others | **no** conditional write; TTL/DHT resolution latency **[INFERENCE]** |
| **Pubsub topic** | no | broadcast "the head is now X" | **no** — no ordering, no durability; consumers need a total-order rule, i.e. a chain by another name |
| **A chain / append-only log** | yes, in shape: the R4 WAL is one EDN dem-op per write beside the base artifact, truncated by a snapshot's generation (`store/journal.clj`; `AGENTS.md`'s `store.journal` bullet) | total order + history; CAS becomes "append iff my parent is still the tip" | **yes, if the lease is explicit** — but it costs an authority decision: who may append |
| **A pinning service** | no | **not a head at all** — "keep this block" is durability against GC, the *availability* half, not the *currency* half (`enfilade-design.md` §4 already frames `on-barrier`/`eager` as "IPFS-style pin-GC parity") | n/a |
| **`_kosmosid.<domain>` DNS TXT** | **yes — parsed and validated already** (`cosmos_id.clj:37-53`, `:55-89`): `v=kosmosid1; id=<64hex>; key=<alg>:<base64url>; rel=<endpoint>; policy=<hash>`, unknown fields ignored | a replaceable pointer with a TTL; `rel` is already an endpoint pointer, so a `head=<cid>` field is an **additive** extension of an existing parser and an already-designed discovery path | **no** — you write your zone; DNS gives expiry, not a conditional write **[INFERENCE on whether the zone's own serial could be pressed into service as the token]** |

### 4.4 What preserves CAS, and what abandons it

**Only a head that supports a conditional write preserves the property, and none of
the immutable-block transports do.** The repo's own interface for the property is
already written: `GenerationSource` + `Lockable` + the typed `{:status :conflict
:expected e :actual a}` (`store/cas.clj:19-30`, `:84-96`). A head adapter over a
CAS-capable mutable service — or over a signed, monotonically-numbered head record
published anywhere at all — slots in *there*, and nothing above it changes. The
candidates that **abandon** CAS (IPNS, DNS, pubsub) are acceptable only if the
deployment accepts last-writer-wins plus some operator-visible notion of conflict;
nothing in the repo designs that notice today.

Two framing points worth carrying into any later decision:

1. **The problem is not the manifest block, it is the pointer to it.** A head that
   is itself content-addressed ("the manifest for status S is this block") is fine
   and is exactly the split's win: **all mutability concentrates into one tiny
   object.** One thing needs CAS instead of a whole universe.
2. **Splitting makes the head *harder to avoid* designing.** Today one machine holds
   payloads, head and lock together, so the head's weakness is invisible. Put the
   payloads on a shared node and the head becomes the only cross-machine
   coordination point there is — i.e. the split converts an unnoticed assumption into
   a design requirement.

---

## 5. The invariants the split must not break

### 5.1 Verification before admitting

`store/verify-cosmos!` re-derives every piece's address with the single oracle
`dispatch/topos-of` and throws with `{:topos, :derived, :kind}` on the first
mismatch (`store.clj:23-52`). It is called at the **boot boundary** (after
`restore` and after WAL replay — `build-state` in `mcp.clj`) and at **window
materialization** (`store/enfilade.clj:336`). **A remote holder can lie**, so the
fetch path must verify *before* the piece enters the cosmos. The cheapest form is
the same oracle on the one fetched piece — that is precisely what
`federation-sketch.md`'s trust rules prescribe ("every fetched piece must satisfy
`topos-of(piece) == requested-topos`"). **This was a gap, and §12 closed it**: the
resolver used to defer "topos-mismatch rejection" to the unwritten F2c slice
(`koine.clj:71-77` at the time) and `visit` stored whatever `fetch` returned —
which meant a lying handler could also *replace* a local piece, since
`project-window` admits at bare topoi with an `assoc-in`. The check now runs
before admitting, with the typed refusals `:topos-mismatch` and `:unverifiable`
(`koine.clj`, `unverified-cause`), and the fetch-path section of that ns docstring
states the rule. Everything a split adds must keep this property: a remote block
arriving with the wrong bytes at a verified-name address is *silently served under
the wrong name*, which is the failure `iso27002-assessment.md` §6.1 ranked as
central.

### 5.2 Immutability — safe to cache and pin forever

A piece's address is a function of its bytes (`topos.clj:11-19`), so a block at a
verified address is safe to keep indefinitely, and mirrors are safe by construction
(`federation-sketch.md`: "same topos = byte-identical piece"). One caveat: only
apothiki's block name *is* the address (§1.1); the enfilade's is a digest of
`pr-str` bytes (§1.2), so a cache keyed by the latter needs the spine to be useful
across deployments. **A remote block store should adopt the topos as the block
name**, since that is the only name every party already agrees on.

### 5.3 Atomicity / head

Owned by §4. The residual the repo already records also applies and should be
carried: `store.atomic/replace-file!` does not fsync the parent directory, so a
rename itself can be lost on a reordering filesystem (`iso27002-assessment.md` §6.2,
residual). A network head has an analogous undiscovered residual — the read of the
head is not itself part of the CAS unless the service makes it so.

### 5.4 Availability — a miss needs an honest typed state

A remote read can FAIL, and **"empty" is a lie** about a cosmos you could not read.
The anti-shape is in the tree, cited:

- `store/sql.clj` **used to** catch **any** `java.sql.SQLException` and return
  `c/empty-cosmos` — the comment said "fresh database: no tables yet", but the
  catch was far broader than the comment's claim, and the fresh-database case
  never needed it (`with-conn` runs the schema DDL before the read). §12 removed
  the catch; a fresh database still restores to `c/empty-cosmos` because its
  SELECTs return nothing.
- `store/edn.clj:23-26`: absent file → empty (deliberate: no artifact yet).
- `store/apothiki.clj:52-54`: absent manifest → empty (deliberate: same shape).
- `store/kubo.clj:94-97` **claimed** "Only an unreachable node degrades to empty" —
  **the code did not do that**; §11 has the measurement and §12 the fix.

The shape to copy is the one the repo already uses where it cares: `store.config`
**throws** on all three malformed cases so a misconfiguration "never silently
degrades into an empty config" (`store/config.clj:9-11`), the Koine registry
likewise (`store/koine.clj:24-25`), and the resolver's failures are **typed values,
never throws**: `{:unresolved-global-ref {:reason :unknown-key-id | :absent}}`
(`koine.clj:437-448`), `:policy-denied` (`:353-360`), `:budget-exceeded`
(`:249-252`). A fetch miss must answer one of three distinguishable things:

1. **`:absent`** — the holder answered, the piece is not there (`koine.clj:446-448`);
2. **`:unreachable` / `:timeout`** — the holder could not be asked at all (new; this
   is the state whose absence makes "empty" a lie);
3. **`:policy-denied`** — the holder would not answer (`koine.clj:353-360`).

The distinction is not cosmetic: an ambiguous empty is **itself a disclosure**
(`koine-permission-model.md` M7).

### 5.5 Disclosure and the threat model

Publishing an index leaks the graph. The permission memo's R-axis already measures
exactly this: R3 titles, R4 adjacency, R5 attribution (`kb_by_author` enumerates a
maker's output), R6 stats — "small bytes, large information", and the ordering is by
**prior knowledge, not payload size** (why `kb_stats`, a few bytes, sits above a
whole document render). Two consequences for split storage:

- **A content hash plus a membership answer is a CONFIRMATION ORACLE** — "does this
  known document exist here?" That is R2 verbatim, and today the remote default
  *allows* metadata, so **existence is disclosed by default** (`koine.clj:121-129`;
  `store/koine.clj`'s per-key-id `:policy`). Splitting metadata onto a public place
  turns "I published a hash" into "I published a queryable membership oracle" —
  strictly more than the hash.
- Therefore **metadata publication must be a POLICY with its own threat model, never
  a default.** The repo's settled posture for remote refs — deny payload, allow
  structural metadata — is a *reference-only* posture, and it was chosen so
  revocation stays meaningful (`federation-sketch.md`, 2026-09-21). It says nothing
  about publishing an *index*, which is direction (b) and therefore new policy.

And it must not contradict the deployment posture the assessment records: single
operator, single writer, trusted MCP caller, loopback-only endpoint, and
"confidentiality of stored content is not a goal" (`iso27002-assessment.md` §1.1) —
with the stated trigger that turns each gapped control into a blocking one being
*any hosted or multi-tenant deployment*. Split storage points straight at that
trigger.

---

## 6. The read-path consequence, and its precedent

**An address can be known and citable while its content is absent.** So the read
model needs two positive states and an honest third answer:

- **ADDRESS-KNOWN** — the topos and its structural slice are at hand; a citation is
  well-formed and a link can be authored to it;
- **CONTENT-AVAILABLE** — the bytes are materializable (locally, or by a fetch that
  succeeds);
- **CONTENT-UNAVAILABLE-FOR-A-STATED-REASON** — not `nil`, not empty: one of §5.4's
  three typed causes.

**The repo ratified this reasoning one level down, four days before this memo.**
The extent address deliberately stopped committing to text — `sha256("span|<source>|<off>|<len>")`
— because *"the extent already determines the bytes — text in the address was
redundant information (a second source of truth) and it is what made a remote
extent unnameable without fetching its payload"* (`enfilade-design.md:157-165`;
`document-content-relations.md` §10.5 / §10.9 Q1). And neither the `:span` nor the
`:methexis` piece survives as an identity-bearing hyle: **"If a piece survives, it
survives as a CACHE with a stated cache discipline, never as an identity"**
(`document-content-relations.md:696-700`; §10.0 point 6). That is the same argument
this memo makes one level up: identity commits to what *determines* the bytes, not
to the bytes being *at hand*.

Code already shaped for the third answer: the Koine window carries provenance and
`:refusals` beside the pieces it did fetch (`koine.clj:24-41`, `project-window`
`:490-502`), and the E6 metadata-only boot serves citation and lookup from spine
metadata while materializing payload windows per query (`store/metadata.clj:1-7`,
`:55-70`, `:102-105`). Finally, **a citation must survive a payload it cannot
render**: `kb_cite`'s builder already degrades — "ANY other topos degrades
gracefully into a single-entry manifest so fragments stay citable by the same
contract" (`facade.clj:292-296`). That is the right instinct and the right place to
generalize.

---

## 7. What makes it cheap

**One resolution point already exists.** `materialize-window`
(`store/enfilade.clj:298-336`) is the only function that turns a digest list into a
cosmos value, and every windowed read reaches it through
`store.metadata/window-cosmos` (`store/metadata.clj:102-105`) — whose call sites are
the metadata-mode MCP reads. A remote block fetch is a change *inside* that
function (the `(slurp (io/file bdir bd))` step), not a new read path. Better: the
two guarantees a remote fetch needs are already the documented contract of that
single choke point — the transitive closure that makes a window self-consistent for
address derivation (`address-deps`, `:264-296`) and `verify-cosmos!` at the end
(`:336`). Its loader is already memoized by artifact fingerprint
(`load-dir-cached`, `:223-238`), so a remote variant inherits the cache discipline
for free.

**The budgets and the refusals already exist, and should be REUSED, not
reinvented.** `default-budgets` is `{:depth 16 :fetches 256 :bytes 8 MB :wall-ms
2000 :handlers 8}` (`koine.clj:223-229`); each is enforced independently with a
refusal that names the **same keyword the caller configures** — wall/fetches/bytes
at `:366-380`, depth at `:427-428`, handlers at `:440-442` — and all of them are
shaped by `budget-exceeded` (`:249-252`), under the stated rule that exhaustion
"aborts the whole resolution LOUDLY … never a silently truncated window"
(`:51-58`). A remote block fetch **is** a fetch: it should count against
`:fetches`, `:bytes` and `:wall-ms` and refuse with that same value. Inventing a
second budget vocabulary for the block layer would be the classic way to end up with
a silent partial read.

**Small size evidence.** Apothiki is **74 lines** for the entire block layout
(`wc -l`) and enfilade's block persistence is ~15 lines inside `persist!`
(`store/enfilade.clj:101-116`). Both granularities are already proven in-tree.

---

## 8. Migration: additive, not a move

The maintainer's question is whether a local cosmos can *gain* the capability
without re-storing anything. The answer differs by direction:

- **(b) metadata remote / payload local: YES, genuinely additive.** The index
  already exists as a value — the four cosmos-level maps (`cosmos.clj:17-23`) plus
  the derived child index (`:86-97`) — and is already *written to disk* as artifacts:
  `links.edn` (`store/enfilade.clj:26-31`) and the per-leaf `:meta-slice`
  (`:80-99`). Publishing it is writing **one more artifact to another place**.
  Nothing is re-stored, no address changes, the local store stays authoritative, and
  the artifact is regenerable from any snapshot (`enfilade-design.md` §2). The repo
  has done this move twice already for derived data — the vector sidecar
  (`store/edn.clj:33-45`) and the enfilade artifacts themselves.
- **(c) split across trust domains: additive on the owner's half only.** The owner
  is doing (b) over payloads it keeps. The **shard** half is a real placement
  decision and a new store: a cooperative shard must actually hold the payloads, so
  the payload set has to be put somewhere it was not.
- **(a) payload remote / metadata local: NO, this one is a move.** Making the
  payloads remote means the local copy must not be the copy. Either the cosmos was
  always thin (and then the local metadata index had to come from somewhere — a
  remote read, which is (b) reversed), or you must **delete** local payloads — a
  destructive move, and the local store is the only copy unless the remote is
  already a replica. Deletion does not exist in the repo today (it is named ABSENT:
  `koine-permission-model.md` A7; `iso27002-assessment.md` 8.10 `GAP`), so this is
  the direction that requires new machinery — GC semantics for the local side —
  before it can be attempted at all.

---

## 9. The first cheap experiment (designed, not run)

**Per-piece blocks over Kubo** — the layout apothiki already proves locally — with
the head question *specified but left unanswered* in v0, so the measurement is not
blocked on a decision.

**Design.** A new adapter `store/kubo_blocks.clj`, mirroring `apothiki.clj`'s shape:

- `save!`: for each `[topos piece]` in `:hyle`, `block/put (pr-str piece)`; then
  `block/put` a **manifest block** of apothiki's shape —
  `{:links-fwd :links-back :by-author :hyle-keys}` (`apothiki.clj:22-25`, `:39-41`);
- the head stays exactly where Kubo puts it today — the local pointer file, now
  pointing at the manifest CID (`kubo.clj:60-62`). **v0 changes only the block
  granularity and does not touch §4**, which is the point: the block layer can be
  measured on its own;
- `restore` becomes *lazy*: get the manifest, and add a resolution function that
  fetches the blocks for a requested digest set (the §7 choke point), rather than
  materializing everything;
- **skip-if-exists**: apothiki's `when-not (.exists bp)` (`apothiki.clj:37`) has no
  cheap RPC twin. Kubo's blockstore deduplicates identical blocks server-side
  **[INFERENCE on Kubo internals]**, so the honest v0 is *put unconditionally* and
  measure the re-put cost — that number decides whether a local "already put" index
  earns its keep. `/api/v0/block/stat` can ask at one RPC each **[INFERENCE]**.

**Cost estimate.** Adapter ≈ apothiki's 74 lines; a lazy resolver ≈ 40–60 lines; **no
core change** — the core never learns, the store stays behind `UniverseStore`
(`store.clj:19-20`), and both write granularities are already proven in-tree
(per-piece *rows* with snapshot writes: `sql.clj:72-84`; per-piece *files* write-once:
`apothiki.clj:32-38`). The real cost is N puts at measured latency, and the number
of N is known from real data: 4,331 pieces in the dogfood cosmos
(`document-content-relations.md` §11.4), 3,962–34,937 hyle across the bench tiers
(§12's table).

**What it would measure.**

1. **put p50/p95 per piece** vs one whole-snapshot put (today's path,
   `kubo.clj:39-53`) — the write-side verdict.
2. **Bytes and wall-ms to materialize ONE address** vs today's whole-cosmos get. The
   comparison datum is in the repo: a 7,006-hyle cosmos is a 13.6 MB EDN file
   (`enfilade-design.md` §6), and the average payload there is 827 B — i.e. the
   candidate ratio is ~16,000:1 for a single-piece read.
3. **Dedup ratio across two cosmoi that share content** (the dogfood and bench
   corpora are the candidates) — the space-side verdict.
4. **The failure shape** when the node dies mid-materialization: exactly the input
   §5.4's typed state needs.
5. **Boot cost**: one manifest get + N lazy fetches, versus one whole-cosmos get.

**Evidence that would KILL the direction.** (i) If `p95 put × N` exceeds the
whole-snapshot put at realistic N, the write side is lost and the honest conclusion
is **"block-granular reads, snapshot-granular writes"** — which is precisely what
`sql.clj` already is, so the split would be stating an existing fact rather than a
new capability. (ii) No dedup across cosmoi → immutability buys caching but not
space. (iii) A head answer that requires a mutable service the deployment does not
have → the split still helps reads, but the currency story is unchanged from
today's single pointer, and §4 remains open.

**Evidence that would CONFIRM it.** A single-address read costing ~payload bytes
instead of ~cosmos bytes; a stable dedup ratio on real corpora; and a head
expressible as an **existing** interface — `GenerationSource` + `Lockable`
(`store/cas.clj:19-30`) — so that no consumer learns a new coordination concept.

---

## 10. Open questions

1. **Which head, for which deployment?** Is a last-writer-wins DNS TXT `head=` (an
   additive field in a parser that already exists, `cosmos_id.clj:55-89`) good
   enough for a reference-only publication, with CAS reserved for a deployment that
   actually has a mutable service?
2. **Does the head need to be *signed*, and by what?** The CosmosId is a public-key
   fingerprint, and the authoritative name→key binding is the cosmos's signed
   manifest (F3, unbuilt); can a head be verified without first solving F3?
3. **Is an index publication one artifact or four policies?** `:links-back`
   discloses adjacency, `:by-author` discloses attribution, `:hyle-keys` discloses
   *existence* (R2's confirmation oracle), and a page's titles disclose more. Must
   the split express publication per index, or is one "publish the graph" switch
   honest enough?
4. **What exactly is in the block, and does it change any address?** Apothiki stores
   the whole piece map as the block (`apothiki.clj:34-38`); a *payload-only* block
   would need its own manifest to reconstruct the piece. Which one is a block, and
   does the answer survive the `:meta-slice`-only discipline the enfilade already
   chose (`enfilade.clj:80-99`)?
5. **What is the miss, in the read path?** Does a window with an unavailable payload
   refuse to materialize (honest, but makes citation impossible) or materialize a
   cosmos whose piece is present-but-marked (possible, but then `verify-cosmos!`'s
   "every piece lives at its own address" must be taught the difference)?
6. **Does `:spans`-style latent loss recur?** The manifest lists what is stored; the
   split should say, per index, whether it is *stored*, *rebuilt*, or *derived
   remotely* — and the apothiki/SQL round-trip defaulting `:spans` to `{}`
   (`cosmos.clj:114`, nothing re-deriving it) is the worked example of a manifest
   that got this wrong quietly.
7. **Does the disclosure order change when the *holder* becomes a third party?** The
   R-axis orders what a requester learns; a shard learns a read pattern, and the repo
   has no vocabulary for it yet (§3c).
8. **Is a block cache a cache or a replica?** Immutability makes both safe, but the
   enfilade's GC policy table (`enfilade-design.md` §4) is written for a local
   directory; what is the pin discipline when the store is shared and the GC is
   somebody else's?
9. **Should the fetch path carry an ADDRESS-DEPENDENCY closure?** Implementing §12's
   check surfaced this: a remote `:span` can only be verified if its source is
   already in the window, and F2a deliberately does not follow a fetched piece's
   BARE refs — so an honest remote span whose source is not otherwise reached is
   refused `:unverifiable`. `materialize-window` already solves the same problem
   locally by pulling the transitive `:source`/`:edition-of` chain
   (`store/enfilade.clj:264-296`); should the resolver do the equivalent for the
   peer's own bare pointers, budgeted and policy-checked like any other fetch?
10. **What does a caller DO with a refusal?** `:refusals` is currently advisory
    (`:ok` with entries). Should an unresolvable ROOT with metadata present be an
    error when the reason is `:topos-mismatch` — i.e. is a LYING peer different in
    kind from an ABSENT one?

---

## 11. Correction to a claim in the record

At `954ac90`, `store/kubo.clj:67-68` carried the comment *"Only an unreachable node
degrades to empty; corruption/failure is surfaced honestly."* **Measured, the code
did the opposite of that sentence**, and the empty case was triggered by something
else:

```
--- node unreachable, pointer present:
THREW: java.net.ConnectException | Connection refused
--- pointer file absent:
RETURNED: {:hyle {}, :links-fwd {}, :links-back {}, :by-author {}, :spans {}}
```

(`store/restore` on a `kubo-store` pointed at `http://127.0.0.1:9`, pointer file
holding a fake CID; the `ConnectException` escaped `.getResponseCode` inside
`rpc-post`, nothing caught it in `store/kubo.clj`, and `build-state`'s `kosmos0`
binding calls `(store/restore st)` bare (`mcp.clj`); the empty return was the
`if-not (.exists …)` branch — the pointer-file-absent case, not the unreachable one.)

So the honest statement was: **restore THREW when the node was unreachable, and
returned an empty cosmos when the pointer file was missing** — and a lost pointer
file is a silent, headless, empty universe, a different (and arguably worse) failure
than the one the comment described. §12 records the fix: the comment is gone, the
code's failures are typed, and the empty case is documented for what it is.

---

## 12. Consequences for existing code — what the ponder TURNED UP and what was done

**The status above still holds: split storage is PARKED and not scheduled.** But
writing this memo contradicted the code in three places, and each of those
contradictions was fixed rather than described. A parked memo that was acted on has
to say so, or the next reader cannot tell.

| what | commit |
|---|---|
| the side-map contract + the two failures that looked like emptiness (§12.1, §12.2, §12.4) | `943ecfe` |
| fetch-path verification: a fetched piece is re-derived before it is admitted (§12.3) | `b816ef6` |
| the fixtures that verification exposed: koine_test + store/koine_test (§12.3) | `b816ef6` |
| the same fixture family in `test/knowledgebase/mcp_test.clj` (§12.3) | `167822c` |
| this section, and the corrections above | the commit that carries it |

### 12.1 The backend side-map table (measured, before → after)

A cosmos is `:hyle` plus SIDE MAPS, and content addressing covers only the pieces.
The table was produced by round-tripping ONE cosmos carrying every side map through
every backend (`test/knowledgebase/store/side_maps_test.clj`, whose fixture builds
each map with the core's OWN producer — `c/birth`, `c/fork`, `c/link`,
`grant/record-authority`, `koine/project-window`, `c/admit` of a span piece):

| backend | `:links-fwd` / `:links-back` / `:by-author` | `:koine` | `:authority` | `:spans` | `:ekdosis-children` |
|---|---|---|---|---|---|
| memory | before ✓ / after ✓ | ✓ / ✓ | ✓ / ✓ | ✓ / ✓ | ✓ / ✓ |
| **edn-file** | ✓ / ✓ | ✓ / ✓ | ✓ / ✓ | ✓ / ✓ | ✓ / ✓ (rebuilt by `normalize-cosmos`) |
| **kubo** | ✓ / ✓ | ✓ / ✓ | ✓ / ✓ | ✓ / ✓ | ✓ / ✓ (whole-value `pr-str` codec; needs a node to exercise) |
| **apothiki-blocks** | ✓ / ✓ | **DROPPED** / ✓ | **DROPPED** / ✓ | **DROPPED** (`{}`) / ✓ rebuilt | ✓ / ✓ |
| **sql-sqlite** | ✓ / ✓ | **DROPPED** / ✓ | **DROPPED** / ✓ | **DROPPED** (`{}`) / ✓ rebuilt | ✓ / ✓ |
| metadata/enfilade mode (E6) | served from `links.edn`; `:by-author` and `:spans` DERIVED from leaf metas | absent (projection, not persistence) | absent | derived | derived |

The RED evidence, verbatim from the run before the fix (the fixture cosmos
carried 8 keys — `:hyle` plus all seven side maps — and the two block backends
returned 6):

```
Testing knowledgebase.store.side-maps-test

FAIL in (every-persisted-side-map-survives-every-backend) (side_maps_test.clj:111)
side map(s) dropped by apothiki-blocks: #{:authority :koine} — apothiki-blocks  keys=6  lost=#{:authority :koine}
expected: (empty? lost)
  actual: (not (empty? #{:authority :koine}))

FAIL in (every-persisted-side-map-survives-every-backend) (side_maps_test.clj:111)
side map(s) dropped by sql-sqlite: #{:authority :koine} — sql-sqlite       keys=6  lost=#{:authority :koine}
expected: (empty? lost)
  actual: (not (empty? #{:authority :koine}))

FAIL in (spans-and-editions-are-rebuilt-not-persisted) (side_maps_test.clj:148)
both are rebuilt from the pieces, so the answers survive
expected: (= (c/spans-of k (first (keys (:spans k)))) (c/spans-of back (first (keys (:spans k)))))
  actual: (not (= #{"319a6c73…"} #{}))

Ran 4 tests containing 19 assertions.
5 failures, 0 errors.
```

`memory` and `edn-file` were green throughout (whole-value codecs), which is
what localised the defect to the two BLOCK backends. After the fix:

```
Testing knowledgebase.store.side-maps-test

Ran 4 tests containing 19 assertions.
0 failures, 0 errors.
```

Both block backends also returned `:spans {}` where the source cosmos held a real
span index, so `spans-of` went blind across a round trip.

Rows worth reading twice:

- **`:authority` was dropped, not merely `:koine`.** `grant/record-authority` files
  the delegation chain of every GRANTED write on the cosmos (`grant.clj`), and the
  WAL row re-applies it after a restart *precisely because* the snapshot may
  predate it — but on apothiki/SQL the snapshot never carried it at all, so only
  the rows still in the ledger survived.
- **The metadata/enfilade row is a SERVING projection, not a loss.** It synthesizes
  a cosmos for reads (`store/metadata.clj:55-70`); the durable base keeps the side
  maps, and the E7 promotion deliberately takes its state from the durable store
  (`store/enfilade.clj:200-215`; `mcp.clj`'s `durable-cosmos`) — the same loss class,
  already fixed there once.
- **`:spans` is VESTIGIAL BUT STILL LIVE**, not removed: nothing on the transclusion
  path mints a span piece any more, but a `kb_link` end spelled as a span address is
  still materialized into one (`demiourgia.clj:156-197`; `70f7f36`), and `admit`
  keeps indexing it (`cosmos.clj:37-38`). It is therefore REBUILT, never persisted.

### 12.2 The fix, and the guard that makes it permanent

`knowledgebase.store.side-maps` is the ONE declaration of what a backend owes each
side map: `:persisted` (must be written and read back), `:derived` (must NOT be
persisted; rebuilt from `:hyle`, with `:rebuilt-by` naming the single function that
does it). `apothiki` and `sql` now select `persisted-keys` from that declaration
instead of restating three keywords, and rebuild the derived ones on restore;
`apothiki.clj:31-37,65-69`, `sql.clj:86,102-106` (`943ecfe`).

**The guard has teeth, and they are three deep:**

1. `every-persisted-side-map-survives-every-backend` iterates the DECLARATION (not a
   hand-written list) over all four durable backends, so declaring a side map
   `:persisted` and forgetting it in a backend is RED by construction.
2. `the-declaration-covers-what-empty-cosmos-declares` catches anything added to the
   core's own base shape with no fixture to remember.
3. `the-guard-has-teeth` demonstrates both detectors firing on a simulated new side
   map (`:future-side-map`) and on a CHANGED value (not only a missing key).

The day someone adds a side map to the core, either the automatic checks or the
fixture-recorded one fails until the declaration says what a backend owes it. That
is the part that makes this more than a one-off patch: the defect was "a side map
added later is silently dropped unless someone remembers the manifest" (`943ecfe`).

### 12.3 A lying handler could enter — and REPLACE — the served cosmos

`koine/resolve` re-derives every fetched piece with `dispatch/topos-of` before
admitting it (`unverified-cause`, `koine.clj:256-281`; `b816ef6`). Failing is a TYPED refusal —
`:topos-mismatch` (`{:ref :key-id :topos :derived :kind}`, the same vocabulary as
`store/verify-cosmos!`'s ex-data) or `:unverifiable` (`{:ref :key-id :topos :kind
:why}`) — the piece is not admitted, gets no provenance and is not followed, and the
resolution CONTINUES (a refusal, not a budget abort). The refused bytes still count
against `:fetches`/`:bytes`, so a lying peer cannot buy a bigger budget.

RED, before the check (verbatim):

```
FAIL in (a-fetched-piece-that-does-not-derive-its-address-is-refused) (koine_test.clj:369)
the bytes never enter the window
expected: (not (contains? (get-in res [:result :pieces]) asked))
  actual: (not (not true))

FAIL in (a-lying-handler-cannot-shadow-a-local-piece) (koine_test.clj:390)
the local piece is NOT replaced by the remote answer at its address
expected: (= mine (c/hyle-at window asked))
  actual: (not (= {:kind :text, :payload "il mio contenuto", :demiourgos {:name "ada"}}
                   {:kind :text, :payload "IL SUO contenuto", :demiourgos {:name "ada"}}))
```

So a handler answering at `t1` with a piece that derives something else landed in
`:pieces` unverified — and because `project-window` admits at bare topoi with an
`assoc-in`, a remote answer at a LOCAL address **replaced the local piece**. After
the check, `test/knowledgebase/koine_test.clj` is `30 tests / 119 assertions, 0
failures`.

**Fixture consequences — and a claim in the brief that the code contradicts.**
The brief for this slice said *"`:spans` is now vestigial since the `:span` kind
is gone"*. The index being vestigial is right; the KIND being gone is not: nothing
on the transclusion path mints a span piece any more, but a `kb_link` end spelled
as a span address is still materialized into one (`demiourgia.clj:156-197`,
`create-spans?` defaulting true), which is why §12.1 classifies `:spans` as
REBUILT rather than dead — the repo's own ruling says the same in the same words
("VESTIGIAL BUT STILL LIVE", `70f7f36`, `4f8cbf6`). So the classification this
memo landed is `:derived`, not "drop it".

The check then refuses a piece stubbed at an address it does not derive, which is
exactly what several fixtures did. Fixed in this slice: `test/knowledgebase/koine_test.clj`
(rewritten: every piece now lives at `d/topos-of {}` of itself, and the A→B→C chain
is addressed bottom-up) and `test/knowledgebase/store/koine_test.clj` (`t` is now
`(d/topos-of {} remote-piece)`).

One fixture family was the whole remainder, and it has since been fixed
(`167822c`) — as a FIXTURE CORRECTION, not a weakening of the check. The fixture
stored a piece at an address its own content does not derive, which is exactly
what the check exists to refuse:

```
remote-topos = (topos "koine-remote-piece")  ->  41c43d61…
remote-piece derives                             e1bb9785…
```

The RED was the old stub being REFUSED, and GREEN is the derived address passing
with EVERY ASSERTION UNCHANGED — and still meaningful, which is the part that
matters: `:materialized :admitted` is a real count (0 when refused), the piece
must land at its bare topos carrying its origin, a later `kb_search` over the
served cosmos must FIND it, and in the hermetic two-file test it must survive a
restore from disk. Nothing else in `test/knowledgebase/mcp_test.clj` moved (5
insertions, 1 deletion), and no assertion failed for a different reason once the
address was derived. The three lines are:

```clojure
;; test/knowledgebase/mcp_test.clj — these three lines replace the current three
(def ^:private remote-key (topos "koine-cosmos-b"))
(def ^:private remote-piece
  {:kind :payload :payload "hello remote" :demiourgos {:name "remote-author"}})
;; DERIVED, never invented: the resolver re-derives every fetched piece before
;; admitting it (`dispatch/topos-of`), so a hand-picked digest is refused
;; `:topos-mismatch`.
(def ^:private remote-topos (d/topos-of {} remote-piece))
```

With it the suite is `764 tests / 3946 assertions / 0 failures, 0 errors` on the
working tree (and `3941 assertions` from a clean archive, the difference being
another workstream's in-flight doc edits that a documentation test iterates).
Those `kb-resolve` tests are therefore the regression guard for the new check:
they drive the MCP koine surface end to end, through a real EDN peer store.

### 12.4 The two contradicted comments

- **`store/kubo.clj`** (§11, `943ecfe`): the comment was WRONG about what the code did, and the
  code was wrong about what a failure should be. Both were fixed: the comment now
  says what happens (absent pointer → empty; unreachable/refused → throw), and the
  failures are typed — `{:url :status}` for a refusal, `{:url :cause}` for an
  unreachable node, with the transport cause preserved as the `ex-cause`, and a 200
  without a `Key` no longer writes a bogus generator of the head. Chosen over
  "correct the code to what the comment claimed" (catch and return empty) because
  catching would make an unreachable node indistinguishable from an empty universe
  — the shape §5.4 argues against, and the one the same bug already exhibited
  through the pointer-file branch.
- **`store/sql.clj`** (`943ecfe`): the catch-any-`SQLException` → `empty cosmos` was REMOVED. It
  could not have been serving its stated purpose ("fresh database: no tables yet"):
  `with-conn` runs the schema DDL before the read, and a missing DIRECTORY throws
  outside the guarded form entirely. A fresh database still restores to exactly
  `c/empty-cosmos` — verified: `(= c/empty-cosmos (store/restore (sql-store
  "jdbc:sqlite:<fresh>")))` → `true` — because its SELECTs return nothing, while a
  locked or corrupt database now fails LOUDLY instead of pretending to be empty.

### 12.5 What is still open

The three directions, the head question and the read-path model are untouched: this
section fixed contradictions the ponder exposed, it did not start the split. §4
remains the decision that gates any of it, and §10.9 is the question this slice
raised (a remote `:span` is refused `:unverifiable` unless its source is already in
the window — `materialize-window` solves the same problem locally by pulling the
address-dependency closure, `store/enfilade.clj:264-296`).
