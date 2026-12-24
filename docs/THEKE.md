# Thekē (θήκη) — a portable case of knowledge

**Status: implemented (theke export/show/diff/admit, `:kind :theka`).** Blessed by the
maintainer on 2026-12-24 (names: *thekē* for the artifact, *pinax* for its manifest). The
session in §5 is an executed transcript, and the rot gate
(`scripts/api_examples_check.sh`) re-runs the same surface. Implementation was tracked at
`qitem-20261224000439-d30ad0d535525237` (see §9; the HTTP/kubo items remain separate rows).

## 1. The word, and why it is the right one

**Apos** *thekē* (θήκη) is a case that holds things. **Apothiki** (ἀπο-θήκη, the *put-away*
case) is the storehouse — it already names our block-per-piece backend
(`store/apothiki`). Thekē is the same root without the preposition: **the case you carry**,
as against the storehouse you keep. In Orthodox usage a θήκη is the reliquary that holds a
relic: a sealed, identified container whose contents' authenticity is the whole point. That
is precisely this artifact.

Three companion terms, same dialect:

| term | Greek | role |
|---|---|---|
| **Theke** | θήκη | the bundle itself — the file, the HTTP resource |
| **Pinax** | πίναξ | the manifest inside it: the list of what is carried, by address |
| **Ekloge** | ἐκλογή | the picking-out: the walk that chooses the closure |
| **Paradosis** | παράδοσις | the handing-over: what is transmitted, and (in textual criticism) *the text as handed down through copies* |

*Pinax* is not decorative: Callimachus' **Pinakes** was the catalogue of the Library of
Alexandria, and for each scroll it recorded title, author, **opening line** (a content
locator) and a judgment on authenticity. A content-addressed manifest with verification,
invented 230 years before Christ. Our pinax is that object, with hashes instead of incipits.

**Admit** is not a new word: `kb_admit` / `admit-hyle` is the established write verb, and its
collision guard is already the safety law this format depends on (§4).

## 2. What it is

A thekē is a **self-contained, self-verifying subgraph** cut from one kosmos: the pieces, the
typed links among them, the transcluded extents, the edition chains, and the provenance — in
one EDN file, addressable, mergeable, and **needing no peer online to be believed**.

It fills the gap the two existing mechanisms leave:

| mechanism | shape | needs a live peer? | scope |
|---|---|---|---|
| whole-store copy | the cosmos file itself | no | everything, or nothing |
| **koine** resolution (F2a/F2b/F2c) | a *window* — the local value plus fetched remote pieces, in memory | **yes** | whatever the budgets allow, now |
| **thekē** | a *file* — the same closure, frozen | no | whatever the eklogē chose |

A thekē is therefore **what a koine window becomes when you write it down**, and — the other
direction — `GET /theke` is what a thekē becomes when you ask for it live. One object, two
bindings, same traversal.

## 3. Format

```clojure
;; mycelium.theke.edn — shape (fields emitted by the executed export below)
{:theka     "theka/1"              ; format version  ─┐ header region: NOT covered by the
 ,:origin   "086bda1b…"            ; CosmosId cut from│ pinax digest (so re-export is stable)
 ,:made-by  {:tool "cosmos theke export"             ;
             ,:args-hash "…" ,:kosmos "…" }          ; generator stamp (§5 law, INGEST-NORMALIZATION)
 ,:ekloge   :closed                ; :closed | :open
 ,:closure  2                       ; hops walked from :root
 ,:root     "kosmos:086bda1b…:d41d8cd…"              ; the ref the walk started from
 ,:pinax    [{:topos "…" ,:kind :claim ,:bytes 812}  ; the CONTENT region begins
             {:topos "…" ,:kind :note  ,:bytes 96} …]
 ,:hyle     {"<topos>" {:kind … ,:demiourgos … ,:payload … ,:provenance …} …}
 ,:syndesmoi [{:from "…" ,:to "…" ,:kind :supports ,:why "…"} …]
 ,:methexeis [{:span "<topos>@off.len" ,:into "…"} …]
 ,:ekdoseis  [{:topos "…" ,:parent "…" ,:truncated true} …]
 ,:external  ["kosmos:749a3ed9…:9faed05…" …]         ; named, deliberately NOT carried
 ,:paradosis {"<topos>" {:from "<key-id>" ,:ref "…" ,:admitted-at 1766…}}
 ,:digest    "…"}                  ; digest of the canonical CONTENT region (§6)
```

Rules the format must obey, each inherited from a law the repo already has:

1. **Bare topoi inside.** Content identity is the address; the kosmos slot is an origin, not
   part of the name (`knowledgebase.koine`, *Window rewrite and provenance*).
2. **Provenance never inside a piece.** Writing origin into a content-addressed value would
   change its identity — it lives in `:paradosis`/`:external`, keyed by topos.
3. **Header outside the digest region**, content inside, canonical serialization. Timestamps
   and tool paths belong to the header or the file's own mtime, never to the hashed bytes —
   otherwise two exports of the same closure differ, which is the failure the
   [normalization law](INGEST-NORMALIZATION.md) exists to prevent.
4. **Monotonic romanization** (`theka`, `koine`, `apothiki`), matching the glossary's style.
5. **EDN, gzip-friendly, indexable.** No new binary format. A streaming variant
   (`.theke.jsonl`, one record per block, pinax last) is permitted for large eklogai so a
   reader can skip blocks it already holds — the zip-`central-directory` / git-`pack-idx`
   pattern.

## 4. The laws

| law | mechanism (already in the core) | consequence |
|---|---|---|
| **Verify, don't trust.** Every carried piece is re-derived on admit. | `dispatch/topos-of` is the *only* oracle (koine.clj is explicit: *"never a second implementation of any recipe"*) | a tampered block refuses with `:topos-mismatch`, naming the address |
| **Merge by replay, never overwrite.** | `admit-hyle`'s collision guard (`{:collision "<topos>"}`) | identical content → idempotent no-op; divergent content → typed refusal. Two thekai that disagree cannot silently fight |
| **Disclose what you were shown.** | koine side-map semantics (`:provenance`, `:refusals`) | an admitted thekē still knows and says which universe its pieces came from |
| **Nothing implicit.** An `:open` eklogē names what it did *not* carry. | `:external` refs, resolvable later through the koine registry | a light bundle is honest about being light; it becomes a lockfile, not a lie |
| **Extents are first-class.** | `<topos>@off.len` spans; `store/extent_rekey` | a quote survives the journey, and lands as a real methexis — not a paraphrase |

## 5. Surface (`cosmos theke …`)

Owner-CLI conventions hold: one document on stdout with `--edn`/`--json`, diagnostics on
stderr, exit `0` ok / `1` operation refusal / `2` usage / `3` gate refusal / `4`
store-or-integrity refusal.

```
cosmos theke export --cosmos PATH --root REF [--ekloge closed|open] [--closure N]
                    [--aspects metadata,links,payload,extents] [--out FILE] [--reproducible]
cosmos theke show   --in FILE        # the pinax, the closure shape, and the verification verdict
cosmos theke admit  --cosmos PATH --in FILE [--dry-run]
cosmos theke diff   --in FILE --cosmos PATH   # what would be new / identical / refused
```

Executed session (two linked note pieces; root is the first note's topos):

```text
$ cosmos theke export --cosmos src.edn \
  --root 619a0335004cf31e90f8932c6551574132eab5eafc74d0f8cb57790289447734 \
  --closure 1 --out case.theke.edn --edn
{:theka "theka/1", :ekloge :closed, :closure 1,
 :pinax [{:topos "50535523b6b182beda932f325e08d3532ba4bd9770f41c079c545a620db75368", :kind :note, :bytes 74}
         {:topos "619a0335004cf31e90f8932c6551574132eab5eafc74d0f8cb57790289447734", :kind :note, :bytes 73}],
 :syndesmoi [{:from "619a0335…", :to "50535523…", :kind :syndesmos}],
 :external [], :digest "fd26fc6c631815702f48fe5b2f26f95ec78e08b7a5157f82a2c177709fc9e2ee", …}
# exit 0

$ cosmos theke show --in case.theke.edn --edn
{:verification {:mismatched [], :unverifiable [], :ok? true,
                :pinax "fd26fc6c631815702f48fe5b2f26f95ec78e08b7a5157f82a2c177709fc9e2ee",
                :digest-mismatch? false}, :count 2, …}
# exit 0

$ cosmos theke diff --cosmos dst.edn --in case.theke.edn --edn
{:new ["50535523b6b182beda932f325e08d3532ba4bd9770f41c079c545a620db75368"
       "619a0335004cf31e90f8932c6551574132eab5eafc74d0f8cb57790289447734"],
 :same [], :refused []}
# exit 0

$ cosmos theke admit --cosmos dst.edn --in case.theke.edn --dry-run --edn
{:new ["50535523…" "619a0335…"], :same [], :refused []}
# exit 0

$ cosmos theke admit --cosmos dst.edn --in case.theke.edn --edn
{:admitted 2, :idempotent 0, :refused [], :persisted true, …}
# exit 0

$ cosmos verify --cosmos dst.edn
OK — 2 piece(s) verified at their own addresses
# exit 0
```

`--dry-run` prints the tri-partition — *would-admit / already-here / would-refuse-with-
:collision* — and writes nothing. It exists because the honest question before a merge is
never "does it work" but "**what will this do to my store**". A tampered payload exits 4
with a named `:topos-mismatch` refusal and leaves the destination store byte-unchanged.

## 6. Addressing a thekē: the pinax as a topos

The pinax digest is a hash over a canonical serialization of the content region, so it is a
valid digest input: **a bundle can be admitted as a piece** (`:kind :theka`, payload = pinax +
`:origin` + counts). That gives:

* a **permanent, citable name for a slice of a corpus** — link a claim to "*that* dossier as
  of *that* cut", the way one cites a dataset version, without copying it into the claim;
* **dedupe and 304s over the wire** — ask for `/theke/<pinax>`, be told `304` if you hold it;
* **distribution by content** — `store/kubo` can pin the bundle and hand back a CID, since a
  thekē is exactly one immutable block (that backend already does this for a whole universe).

Adding the kind is a **new datatype, not a core change** — the extensibility constraint
(`AGENTS.md`, design constraint 2) exercised on the fabric's own vocabulary.

## 7. The wire: native HTTP koine

Koine's *algorithm* is the protocol and stays put: `koine/CosmosHandler` (`exists?`,
`fetch`, `links-from`, `metadata`, `policy`) with `mem` / file (F2b) / HTTP-MCP (F2c)
bindings. The proposal is a **fourth binding on the same SPI**: native HTTP, using HTTP's own
semantics instead of hiding them behind `POST /mcp`. The mapping is not a stretch — it is
nearly one-to-one:

| koine concept | HTTP native |
|---|---|
| a piece | `GET /piece/<topos>` |
| does it exist | `HEAD /piece/<topos>` → `200` / `404` |
| refused by policy | `403`, body carrying the typed `:cause` |
| **methexis extent** | `GET /piece/<topos>` + **`Range: bytes=off-(off+len-1)`** — the expressiveness hole in F2c, filled by a standard header |
| outward links | `GET /piece/<topos>/links`, or **`Link:`** headers (RFC 8288) on the piece itself: typed hypermedia |
| **the batch the resolver needs** | `GET /koine?root=REF&depth=N&aspects=…` → one frontier per round trip instead of 2–3 per node |
| **a bundle, live** | `GET /theke?root=REF&ekloge=closed` |
| immutability | `ETag: "<topos>"`, `Cache-Control: public, max-age=31536000, immutable` — **not a claim, a theorem**: content addressing means a 200 cannot go stale, and a lying cache is caught by re-derivation |
| currency | `If-None-Match` → `304`; for the generation counter, `If-Match` → `412` (our CAS `if-match:` is conditional requests, reinvented) |
| writing across | `POST /piece/<topos>` + `If-Match: "<gen>"`, under the `:link` trust tier |
| budgets | `Retry-After` / `429`, with the abort naming the budget keyword, as F2a already does |

Two fixes ride along, both found reading the F2c source: the handler's `timeout-seconds 15`
**exceeds** the resolution `:wall-ms 2000`, so a slow remote can never time out — it aborts
the whole resolve and the operator sees `budget-exceeded :wall-ms`; the transport must derive
its deadline from the remaining budget. And refusal classification currently recovers types by
substring-matching `"not-found"` in prose — native HTTP returns `404`, no sniffing needed.

MCP is **not displaced**: it remains the agent-facing facade (how every MCP host, including
our own seats, reaches a cosmos as callable tools). Native HTTP becomes the machine-facing
canonical wire. Same core, same verification, two dialects.

## 8. Extension by consumers (and what must never happen)

The format reserves a header key for application layers (`:extends`), and a thekē root may be
any kind. **Hartig's extension is the spore** — see `hartig/docs/SPORE.md`. The direction is
one-way and permanent: kosmos names theke, pinax, ekloge, paradosis, and knows nothing of
fungi; hartig may name spores, hyphae and sclerotia, and may depend on theke. A fabric doc
that borrows an application's vocabulary would invert the dependency the whole stack is built
on.

Non-goals: no new crypto (integrity is re-derivation; authorship is `prosopon`/macaroon
territory, not this format's), no second content-address law, no per-store aliasing inside a
bundle, no schema that requires a core release to extend.

## 9. Acceptance — the red tests, pre-written

Implementation is not done until each of these has been **run and shown red-then-green**,
with the refusal strings quoted into the row's closure note:

1. **Replay is idempotent.** Admit the same thekē twice: second admits 0 new pieces, and the
   store verifies clean.
2. **Divergence refuses, never wins.** Hand-edit one block's payload → `:topos-mismatch` on
   admit, naming that topos, and the store byte-unchanged.
3. **Reproducible export.** Two `--reproducible` exports of the same closure at different
   instants → **byte-identical files** (the header rule in §3.3 is what makes this true, so
   this test is really the test of that rule).
4. **The offline case — the reason it exists.** Empty store + one thekē + no peer → `search`
   answers, `cite` answers, an extent renders in context. If this needs a live registry, the
   `:closed` eklogē is broken.
5. **Open eklogē is honest.** `:open` bundle → the piece resolves, the un-carried ref
   refuses with `:unknown-key-id`/`:stale-registry-entry` *by name*, and adding the registry
   entry later resolves it with no re-admit.
6. **Pinax-as-address.** `:kind :theka` hyle: its topos stable across stores; two peers citing
   it arrive at the same address; a different closure gives a different one.
7. **Range = methexis.** `GET /piece/<topos>` with a `Range` returns exactly the extent whose
   `<topos>@off.len` a real methexis carries — and the returned slice re-derives the parent.
8. **Budget-derived timeout.** Against a peer stubbed to stall 6 s, the caller reports a
   *transport* deadline inside the wall budget, not `:wall-ms` — the F2c inversion is gone.
9. **Kubo pinning.** Export → pin → CID → fetch by CID from a clean node → re-derives the same
   pinax. (Proves §6's claim that a thekē is one immutable block.)

## 10. Ownership

| lane | row | blocked by |
|---|---|---|
| kosmos: `theke export/show/admit/diff` verbs + `:kind :theka` + tests | `qitem-20261224000359-178414fce2973a2f` (workstreams-corpus) | — |
| kosmos: native HTTP koine binding (batch, `Range` extents, caps, budget-derived timeouts) | `qitem-20261224000415-fee31db56f75ecfe` (kb-build) | the F2c row's acceptance |
| hartig: **spore** — theke extension, germination into hypha tabs, cross-machine genome transfer | `qitem-20261224000439-d30ad0d535525237` (kb-build) | theke verbs |
| docs: API-REFERENCE §5 + GLOSSARY rows + rot-gate coverage | folded into the above | — |

**Citation discipline for this file:** cite **symbols**, not line ranges — the koine
namespace's own header records two passes of range-rot and forbids it. A range that must
appear carries its revision.
