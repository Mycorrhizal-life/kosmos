# Querying the cosmos for external material — what the ingested sources say that our own documents do not use

**Seat:** `cosmos-researcher` (one of the two standing search seats; my only source of
truth is the KnowledgeBase cosmos, addressed over the `kb_*` surface).

**Theme:** what do the EXTERNAL sources we ingested say that our own design documents do
NOT yet use?

**Store read: three revisions, and the third is mid-rebuild. Every claim below is verified twice,
against revision A and revision B (see "Re-verification" at the end).**

* **A — `2026-10-16 15:55`, 8,505 pieces** (= the `documents.edn` manifest built
  `2026-10-16T13:12:54.790Z`, i.e. `15:12:54+02:00`), loaded by
  `KB_COSMOS=target/kb-dogfood/cosmos.edn KB_HTTP_PORT=7988 clojure -J-Xmx3g -M -m knowledgebase.transport.http`.
  `kb_stats`:
  `{:topos 8505 :by-kind {:block 8327 :syntagma 87 :source 79 :methexis 10 :payload 2} :link-arcs 185 :syntagmata 87 :methexeis 10 :authors 1 :version 0 :vectors-total 8505 :vectors-embeddable 8483 :vectors-covered 8483 :vectors-skipped 0 :models {"nomic-embed-text@unpinned" (ollama), "bge-small-en-v1.5@512990a6…" (onnxruntime)}}`.
* **B — `16:37`, 8,506 pieces** — the revision the owner wrote after my first report. It adds
  exactly **two** pieces to A: the grant `de5566f03aec…` (demiourgos `ada`) and one block
  `82ef3f71ada101eaa0386d17f6a62cfbd2ffd3cd1d2c86e34488f101cd0c4640` whose payload is the literal
  string `dev boot` (demiourgos `dev`) — both look like smoke writes, and `:authors` goes 1 → 3.
  It is **unreadable as-is** (F1), so I read a **de-granted copy**: `cp` of the artifact to
  `/tmp/kbv4/cosmos.edn`, then a single textual excision of the grant's hyle entry
  (`"<grant-topos>" {:kind :grant, :payload {:grantee "ada", :target "local", :verbs ["read" "write"]}, :demiourgos {:name "ada"}}, `),
  verified by `sha256sum` and by `kb_stats` returning `:authors {ada 1, dev 1, example/kb-dogfood-loop 8495}`
  without a refusal. The **real** store was never written to; the copy is throwaway.
  `kb_stats` at B: `{:topos 8506 :by-kind {:block 8328 :syntagma 87 :source 79 :methexis 10 :payload 2} :link-arcs 185 :syntagmata 87 :methexeis 10 :authors 3 :vectors-covered 8483}`.
* **C — `16:53`, 4,853,396 bytes** — the artifact was written **again** while I worked, to a
  *different and smaller* corpus. The grant is gone from its hyle, so **the gate opened** and
  `anonymous` reads again — but C is the docs corpus without the external material, without the
  code namespaces and without EpicIntel: `kb_stats` → `{:topos 4790 :by-kind {:block 4694
  :syntagma 48 :source 48 :methexeis 0} :link-arcs 96 :vectors-covered 0}`. C therefore
  **cannot adjudicate Q1/Q2** (it holds no external sources — verified by walking all 48 source
  records' `uri=`: zero `http` uris) and it **loses the one linked contradiction** (the link's
  target is gone). What C does settle is recorded in the re-verification section: F1, F4 and F8
  are fixed in C, F2/F3 are not reproducible, and the semantic `:indexing` contract holds on a
  cold corpus.

**Code revision matters independently of the corpus.** F9's fix (`6ec6b0f`) is a *code* change, so
it was verified by booting the new code against the corpus that exhibits the bug — **fixed code +
revision B** — rather than against C, which has no participations to render. The three useful
combinations: old code + A/B = the bug; fixed code + B = the fix, byte-for-byte; old code + C =
the method's post-repair ratio. Any claim below says which combination it came from.

**Retraction of my own numbers.** In my first pass I reported revision B as "103 syntagmata /
40 methexeis / 8342 blocks". Those were `grep -o ':kind :[a-z]*'` substring counts **on the
artifact file**, not surface answers, and they were wrong: `kb_stats` on B says **87 / 10 /
8328**. `:kind :x` occurs in nested maps and inside payload *text*, so the artifact is not a
census. The surface is the authority; I have stopped counting the file.

**HEAD lag.** HEAD was `c9578d6` (16:14) when I booted and `acc77cc` (16:36) at first report,
then `271bbee`; the driver itself changed at 16:09 (`scripts/kb_enrich.clj`, `560eb6d`), 16:14
(`split-storage.md`) and 16:35 (`cosmos-surface-probes.md`), all *after* A. Revision B is
A + the two smoke writes above, so **nothing I answered moved** (see the table at the end).

**F1 (the gate) reproduces on B and on C**: one in-force grant piece anywhere in hyle makes
`grant.clj:179`'s gate deny-by-default, so `:requester "anonymous"` is refused on *every* read
(`:needs :read :held #{}`), `kb_stats` included. The refusal is honest; the `:required` repair is
circular (admitting a grant is a write; writes need a grant; `:principals` is empty here so no
signature can verify). Routed to the maintainer and being repaired — as of 16:53 the grant is
still in the artifact.

---

## Q1 — Does the cosmos let you find what Nelson's 1965 paper says about the ELF, and can you connect it to the code that claims to descend from it?

**Answer: yes to "find it", yes-but-indirectly to "connect it" — and the connection the cosmos
does draw is through 13 bytes of column-interleaved noise.** The *code* the connection would
have to reach (`knowledgebase.enfilade`) is not in the cosmos at all.

### Calls

```
kb_search {"query":"ELF","mode":"lexical","limit":25}
kb_ask    {"query":"ELF","mode":"lexical","limit":10}
kb_hyle_get {"topos":"ee9370d08458b60b4f1d20e32ea48c1c40d1763dc271a2020a1f59df4430f600"}
kb_syntagma_render {"topos":"ee9370d08458b60b4f1d20e32ea48c1c40d1763dc271a2020a1f59df4430f600","include_editions":false}
kb_hyle_get {"topos":"8bee02e6a7385ff9aea711eb9972778e5bc52ffca432e6267808ad400f72fd32"}
kb_links_from {"topos":"ee9370d084…"}   kb_links_backlinks {"topos":"ee9370d084…"}
kb_links_from {"topos":"42c886e8b9ff6547c8a005176ddaea1600c638d7e07199c495643d7bd8f98f14"}
kb_ask {"query":"The ELF is built from a single primitive the zippered list","mode":"lexical","limit":5}
kb_page {"n":200,"include_payloads":false} × 43 (full headers-only inventory: 8505 pieces)
```

### Hits, with citations

The paper is in the cosmos as a **document that is a member of an anthology** — not as a
top-level file:

| what | topos | title | uri | origin | role |
|---|---|---|---|---|---|
| the fetched paper | `ee9370d08458b60b4f1d20e32ea48c1c40d1763dc271a2020a1f59df4430f600` | `Nelson (1965) — A File Structure for the Complex, the Changing and the Indeterminate (fetched)` | `https://andymatuschak.org/files/papers/Nelson1965.pdf` | itself | member of `Enrichment — what our documents refer to` |
| its source record | `8bee02e6a7385ff9aea711eb9972778e5bc52ffca432e6267808ad400f72fd32` | — | same uri | — | `:source` piece, mutually linked with the document |
| our own note on it | `62ccbedf848b86ad3a83863eb829afa9bc7219006c8f9b5f98ce89d554f2767a` | `Nelson (1965) — "A File Structure for the Complex, the Changing and the Indeterminate"` | `docs/research/nelson-1965-file-structure.md` | itself | document |
| our lineage doc | `d38e98cda59b96e6ae84798691a1ce877dde298ef4450d54d2831cd0fafc0380` | `The Xanadu lineage — from ELF to a docuverse` | `docs/research/xanadu-lineage.md` | itself | document |

`kb_ask "ELF"` returns the paper's **own paragraphs** with `role: "member"` and
participations 14, 17, 20, 23, 26, 29, 32 — e.g.
`fa372109519a05c2c78b6a0ed7cf161a15bcd72ed0abf7bd64231436949c3e87` (participation 20)
*"The ELF does in fact share some of the problems of the list languages: not
available-storage accounting or garbage collection …, but the problems of checkout for
disposal (what other lists is an entry on?) and list naming."*

The `:source` piece records how it got here, which matters for every quote below:

```
source|extractor={:tool "pdftotext", :mode "layout"}|format=:pdf|
license=copyrighted academic-use reprint: The New Media Reader / ACM 1965 …|
retrieved-at=2026-10-16T13:30:38.240Z|uri=https://andymatuschak.org/files/papers/Nelson1965.pdf
```

### The answer, from the graph

What the 1965 paper says about the ELF, as the cosmos serves it (39 rendered members, of which
12 are `page-break` blocks, 13 are running headers and `146` is a page number — **14 are body
text**):

* **the name and the primitive** (`4722647db55e3aa994e5c03c9719045006ea6081f31619f61758205e94229850`, part. 14):
  *"The resulting file structure I will accordingly call the Evolutionary List File, or ELF,
  since it is an evolutionary file structure constructed with lists."*
* **what an ELF is, operationally** (`60901d36fcceaf52b69c286b3f93eb899d5aa6e4e655e19017798eceae994d76`, part. 17):
  *"An ELF is actually any machine which will, on command, carry out the basic operations on
  entry, list, link and sequence."*
* **its self-documentation** (`5eba0ffa2d3762c827f285a8ac8b0f96394eaed16f33366a81f02e34abad77c5`, part. 23):
  *"This self-documentation feature permits any string of text in the ELF, long or short, to be
  annotated or footnoted for scholarly or other purposes."*
* **its scope** (`03089662d910e41be12f1c04bc32bc8b588a522c9a0f0f373e17ecbea78ab78c`, part. 26):
  *"…that require storage, handling and consideration will fit the ELF; a feature that could
  have applications in plant layout, social psychology, contingency planning, circuit design
  and itineraries."*
* **its known problems** (the `fa372109…` quote above: list naming, checkout for disposal —
  and explicitly *not* storage accounting/garbage collection).

Can the answer be trusted? **Partly, and the cosmos says why**: `:mode "layout"` made
`pdftotext` merge the two printed columns, so a paragraph reads left column → right column →
left column. Every "quote" above is verbatim *as the cosmos holds it*, but a sentence in the
middle of a member is frequently two interleaved sentences (e.g. member 11:
*"If a writer is really to be helped by an automated system, it would permit a writer to
create new drafts … ought to do more than retype and transpose: it should stand by him…"* —
the second clause is the right column). Our own `nelson-1965-file-structure.md` is the reliable
prose; the primary text is searchable and citable but not safely quotable mid-paragraph.

### …connect it to the code that claims to descend from it

The descent has an **edge in the graph**:

* `kb_ask "The ELF is built from a single primitive the zippered list"` → hit
  `42c886e8b9ff6547c8a005176ddaea1600c638d7e07199c495643d7bd8f98f14`, citation
  `{document: 62ccbedf…, origin: 62ccbedf…, uri: "docs/research/nelson-1965-file-structure.md",
  role: "member", participation: 11}` — i.e. our own Nelson note asserts the zippered-list
  lineage.
* `kb_links_from 42c886e8…` → `["ee9370d084…", "0a5bd3878c…"]` and
  `kb_links_backlinks ee9370d084…` → `["42c886e8…", "8bee02e6…", "9c336d33…"]`. So our note's
  member **points at the paper**, and the paper's backlinks show it.
* `0a5bd3878c6c36c9f07077eef8dfb4020f2e573c92447bd1e0a83df5b5646485` is a **methexis**:
  `{:kind :methexis :source 4722647db5… :off 324 :len 13}` — our note does not merely cite the
  paper, it **transcludes** 13 bytes of it.

Those 13 bytes decode to `'en the entrie'` — a fragment of the interleaved two-column text
(`…two zippered lists. Between the entries│file structure I will…`). And `kb_spans` on that
member returns the extent **with no holder**:

```
kb_spans {"topos":"4722647db55e3aa994e5c03c9719045006ea6081f31619f61758205e94229850"}
→ {"topos":"4722647db5…","spans":[{"source":"4722647db5…","off":324,"len":13,"holders":[]}]}
```

**The code is not in the cosmos.** The headers-only inventory of all 87 syntagmata contains ten
Clojure namespaces — `knowledgebase.koine`, `.ref`, `.demiourgia`, `.inclusion`, `.span`,
`.dispatch`, `.syntagma`, `.anagnosis`, `.cosmos`, `store.edn` — and **not
`src/clojure/knowledgebase/enfilade.clj`**, the namespace the descent would have to land on.
`docs/research/enfilade-design.md` is a document (`15f4e23d6929eb8620e040e2af28bd6209e404ddef069aa260bc878c64ddef50`);
the code it specifies is not.

**Confidence:** high for the retrieval, citation and link structure (all quoted verbatim above);
high that `enfilade.clj` is absent (full inventory, not a search); medium for the *content* of
the paper's ELF passages, because of the two-column extraction.

**Gaps.** (i) No `kb_*` call answers "what does the code do" for a namespace that is not a
document — searching `knowledgebase.enfilade` returns 15 blocks, all of them *documents talking
about* the code (`mcp.clj:1413-1441`, `store/enfilade.clj:334`, …), never the code. (ii) The
one transclusion that binds our note to the paper's words is unreadable as a quote (13 bytes
mid-word, no holder); see F2/F3.

---

## Q2 — The "Enfiladics" page and RFC 9421 were ingested because our docs cite them. Do our docs already use what those sources contain, or is something cited-and-ignored?

**Answer: *Enfiladics* is used deeply — except its central generalization, which appears in the
cosmos exactly once and only in the source. RFC 9421 is cited four times, correctly, by exactly
one document, and none of its mechanism is used — which is a deliberate, argued decision, not an
oversight. The one thing both share is that their warnings *are* used.**

### Calls

```
kb_ask {"query":"WIDative|DSPative|summation|imposition|associative and reversible|
        general enfilade theory|bounding box|special-purpose storage trees|rebalance","mode":"lexical","limit":12}
kb_ask {"query":"RFC 9421|message signature|Signature-Input|signature-params|covered components|
        derived component|keyid|Content-Digest|structured field|canonical request","mode":"lexical","limit":15}
kb_syntagma_render {"topos":"8810859baaeaa5020d8adadd5a6cc014791c39fb66e024821154934e35973e2a"}
kb_syntagma_render {"topos":"39fd9d14465f5247db47b331b8c0e3a7c57236237656e8ab5f9b8be8af44ec73"}
kb_syntagma_render {"topos":"15f4e23d6929eb8620e040e2af28bd6209e404ddef069aa260bc878c64ddef50"}
kb_search {"query":"geometric","mode":"lexical","lexical_policy":"or","limit":8}
kb_links_backlinks {"topos":"8810859baaeaa5020d8adadd5a6cc014791c39fb66e024821154934e35973e2a"}
kb_spans  {"topos":"8810859baaeaa5020d8adadd5a6cc014791c39fb66e024821154934e35973e2a"}
kb_spans  {"topos":"39fd9d14465f5247db47b331b8c0e3a7c57236237656e8ab5f9b8be8af44ec73"}
```

### Hits, with citations

| document | topos | uri | links in / out | provenance |
|---|---|---|---|---|
| `Enfiladics — Enfilades and General Enfilade Theory (Nelson & Miller, xanadu.com/…)` | `8810859baaeaa5020d8adadd5a6cc014791c39fb66e024821154934e35973e2a` | `https://xanadu.com/EnfTheory-D10` | in 2 (`c1f4015292…`, `bb9599ccb4…`) / out 1 | source record `bb9599ccb4…`: `format=:text license=no licence stated on the page (xanadu.com) retrieved-at=2026-10-16T13:30:40.741Z` |
| `RFC 9421 — HTTP Message Signatures` | `39fd9d14465f5247db47b331b8c0e3a7c57236237656e8ab5f9b8be8af44ec73` | `https://www.rfc-editor.org/rfc/rfc9421.txt` | in 2 (`68484fdd2c…`, `aeab9c5ad2…`) / out 1 | source record `68484fdd2c…`: `license=IETF Trust: 'Copyright (c) 2024 IETF Trust …'` |

Both are **members of the same anthology**, `Enrichment — what our documents refer to`
(`78f4405e092e47f37e68faeb8b29c0a2821546963e391e21d4e9656f357d29dd`, an *edition* of
`578b62870890b36a8a12edb8c231847bebc022df21ad993e05dc0341529eab58`) — that is how external
material entered the cosmos: composed whole into a document, not admitted as three stray files.
Every other query for them returns our **documents about** them:

* `"WIDative"` / `"DSPative"` / `"summation"` / `"imposition"` / `"rebalance"` →
  `docs/research/enfilade-design.md`, `docs/research/xanadu-lineage.md`, `docs/GLOSSARY.md`,
  `docs/ROADMAP.md`, `docs/report/knowledgebase-overview.html` **plus** the source.
* `"RFC 9421"` / `"9421"` → the source **plus** `docs/research/transport-protocol.md` only
  (6 hits). `"message signature"`, `"Signature-Input"`, `"signature-params"`,
  `"covered components"`, `"derived component"`, `"keyid"`, `"structured field"` → **the RFC
  and nothing else, 15/15 hits each**.

### The answer

**Enfiladics (EnfTheory-D10) is loaded, and used.** `enfilade-design.md` opens with it
("Grounded in the primary source: Nelson & Miller, *Enfiladics / General Enfilade Theory*
(EnfTheory-D10, https://xanadu.com/EnfTheory-D10)") and its §1 table is the D10 vocabulary
restated as our realization — `WID | node width = summed children widths (upward summation,
WIDative)`, `DSP | child displacement relative to parent start (downward imposition, DSPative)`,
`rebalance | associative/reversible WID/DSP ⇒ rotations must be reader-invisible (D10: "you can
rebalance the tree as you like without affecting its meaning")`; its §4 even quotes D10's origin
story to justify the GC policy ("new content was 'always appended to a single growing block in
external storage'"). Our timeline doc (`c1f4015292…`) links *to* the source, and the source's
backlinks contain it, so the citation is visible in both directions.

**What we cite and do not use:** D10's *generalization*. Miller's half of the note is not about
text at all:

* "The wids are summaries of the information below them in the tree, such as a **bounding box**
  around a bunch of shapes. The dsps displace, alter, transform … such as a **transformation
  matrix** for scaling, rotating, and displacing graphics or shapes below that node."
* "Enfilades can be generalized to any 'spaces' characterized by these mathematical
  relationships, **many of which are not literal geometric spaces**."
* "Enfilades can be generalized into broader capabilities" from the one-dimensional Model T.

In the whole 8505-piece cosmos, `"geometric"` has **exactly one hit** — that sentence, in the
source. `"bounding box"` has one substantive hit — the source. `"special-purpose storage trees"`
— the source only. Our vocabulary for the same structure is text-bound: the glossary blocks read
`Enfilade | A tree of text designed to be shared between versions and to serve a document …` (`86f4f83f06dd5025b44babb3460c3fd3e1246ed5041cf7ff3e14b67fb7f033d8`) and
`Enfilade | A sharing tree over the whole text, able to serve more than fits in memory` (`371c03fb16e4af7acbc0f7b728e6fe46b2c50449a81948aa949534c59acd9284`). So we
took D10's *primitive* and its *algebra* (associativity/reversibility, the append-only istream,
Model T's four operations are all in our docs) and left behind its *claim to generality* — with
no document saying "we restrict R7 to the 1-D case". That is a real cited-and-ignored primitive,
and the graph is the thing that makes it visible: the phrase exists in the cosmos once, next to
fourteen documents that use its neighbours.

**RFC 9421 is cited correctly, and its mechanism is deliberately not adopted.** One document
cites it: `docs/research/transport-protocol.md` (titled in the cosmos `Is HTTP enough, or do we
need our own layer 7? — a design-input memo`, `77b6ed19aeedd7f15f7943cb00de72c9e2fb4d62606ce6480a4046ded0ebb1a3`).
Its citations are accurate — I checked each against the ingested RFC:

* `§7.2.8 Message Content` — *"On its own, this specification does not provide coverage for the
  content of an HTTP message under the signature"* (the memo's exact claim);
* `§7.5.5 Canonicalization Attacks` — *"Any ambiguity in the generation of the signature base
  could provide an attacker with leverage to substitute or break a signature"*;
* `Appendix B.3 TLS-Terminating Proxies` — a whole appendix on the mess the memo names;
* `§1` for "signs *selected components* with a defined signature base".

And the decision is argued, not assumed: *"HTTP Message Signatures (RFC 9421) and Digest Fields
(RFC 9530) — signing is at the application layer by deliberate design (`identity.clj`), not the
HTTP layer"*; the verdict row adds *"`transport=stdio|http` is one committed field. RFC 9421
signs *selected HTTP components* and does **not** cover content without RFC 9530"*. Our actual
canonical request (`references/writing.md`, `identity.clj`) is
`kb-request|v=1|principal=<id>|on-behalf-of=<id|->|op=<tool>|args=<sha256 hex>|target=<t|->|nonce=<b64url>|ts=<epoch-s>|transport=<stdio|http>`
— it commits the args by digest, commits the transport, and uses nonce **plus** a ±120 s
timestamp, which is §7.2.2's own mitigation ("*the signature can use the nonce signature
parameter … the signer can provide a timestamp for when the signature was created and a time at
which the signature expires*"); §7.5.5's ambiguity warning is answered structurally by hashing
`args` instead of inlining it. So the RFC's *warnings* are used; its *mechanism* (Signature-Input
/ Signature structured fields, `@signature-params`, the covered-component list, derived
components, `keyid`) is used nowhere outside the RFC itself — 15/15 hits for each term are the
RFC alone.

**Confidence:** high. The negative half of both findings is a term-by-term probe over the whole
corpus with the citations read back, and the positive half is verbatim text from the two
documents plus our design docs.

**Gaps.** (i) There is no way to ask "which of our documents use source X": `kb_spans` on the
**document** returns `{"spans": []}` for both external sources, because every extent in the store
quotes a *block* (`kb_spans` on members works — see F2). `kb_links_backlinks` is the only route,
and it shows 1–2 holders. (ii) I cannot tell *deliberate* from *forgotten* for the D10
generalization: no document states the restriction, which is exactly why it reads as forgotten.

---

## Q3 — Is there a place where our own documents contradict each other, and does the graph make that visible?

**Answer: there are several; the graph does *not* make them visible, because the contradicting
pieces carry zero links — and the one contradiction that *is* linked is linked to the external
source that refutes it, not to the sibling document.**

### Calls

```
kb_ask {"query":"contradicts","mode":"lexical","limit":12}
kb_ask {"query":"temp+rename","mode":"lexical","lexical_policy":"or","limit":8}
kb_hyle_get {"topos":"109855ee570f44381f0b5da1caec4a214b16b40e068a3dc2b09ac9b1aaa84119"}   # the accusation
kb_hyle_get {"topos":"58f9598d12a541ce7fd95c4e8235bd80ba223157f4a10b8b5783bfcdc06b42d8"}   # the contradicted claim, in the design doc
kb_hyle_get {"topos":"02afee703b20…"}   # the same claim in ARCHITECTURE.md — SEE THE REGISTER: this piece is
                                         # no longer in the store; its successor is 15c6c47c90040c9669b991b232575889c3448feb4e78a3e7bb9e3c3a66a56d0c
kb_links_from / kb_links_backlinks on each
kb_ask + citations, to resolve each to its holder document
```

### The instance

| piece | topos | says | holder (uri, participation) |
|---|---|---|---|
| accusation | `109855ee570f44381f0b5da1caec4a214b16b40e068a3dc2b09ac9b1aaa84119` | *"Every 'atomic write' is `spit tmp` → `io/copy` → delete tmp, e.g. `store/edn.clj:22-25`, … `io/copy` streams into the destination in place, so a crash mid-copy leaves a partially written target; and no `fsync`/`FileChannel.force` exists anywhere. **This contradicts the ROADMAP's "temp+rename" description.** `store/vecstore.clj:20-22` already imports `Files`/`StandardCopyOption` but never calls `Files/move` — the intent was there."* | `ISO/IEC 27002:2022 control assessment — KnowledgeBase`, `docs/research/iso27002-assessment.md`, participation 44 |
| claim A | `58f9598d12a541ce7fd95c4e8235bd80ba223157f4a10b8b5783bfcdc06b42d8` | *"Spine rewrite = temp+rename; torn artifacts tolerated loudly (R4 WAL tail rule)."* | `Enfilade design (R7 + G2) — knowledgebase.enfilade`, `docs/research/enfilade-design.md`, participation 11 |
| claim B | **no full topos — the piece is gone** (successor: `15c6c47c90040c9669b991b232575889c3448feb4e78a3e7bb9e3c3a66a56d0c`); see the register | *"…human-readable file; temp+rename atomic-ish write \| \| SQL/JDBC \| `store.sql` \| te…"* | `Architecture`, `docs/ARCHITECTURE.md`, participation 79 |

And the links: **all three have `kb_links_from → []` and `kb_links_backlinks → []`.** The whole
study is 185 link arcs over 8505 pieces; these three pieces are not in it. The only way the
surface surfaces the pair is full text: `kb_ask "contradicts"` falls entirely inside
`iso27002-assessment.md`, `ekdosis-methexis-semantics.md`, `document-content-relations.md` and
`docs/diagrams/README.md` — a reader must already suspect the word "contradicts" to find that
one document *announces* the contradiction it found. The graph has both sides and joins neither.

The one contradiction the graph *does* join is the lineage date, and it joins it to the
**external source** rather than to a sibling:

| piece | topos | says | holder |
|---|---|---|---|
| our timeline | `c1f4015292f3…` | *"**1988 — General Enfilade Theory (D10)**. Nelson & Miller's note (unpublished until **2021**, now at xanadu.com/EnfTheory-D10) …"* (and, 5 blocks earlier, *"**1980s** — … the **enfilade** data structures (Xu88 "General Enfilade Theory")"*, and *"**1979** — Gregory/Miller/Greene design the **tumbler**"*) | `The Xanadu lineage — from ELF to a docuverse`, `docs/research/xanadu-lineage.md` |
| the source it cites | `8810859baa…` members | *"EnfTheory-D10 === **17.10.19**"*; *"In the summer of **1979** I explained this to the Xanadu team, and they generalized it … Their insights they called General Enfilade Theory, **unpublished until now**, in this note."*; *"The **1979** design (then called xu88, now called Xanadu Green) used this freedom for b-tree-like balancing"* | `Enfiladics…`, `https://xanadu.com/EnfTheory-D10` |

`kb_links_backlinks 8810859baa…` → `["c1f4015292…", "bb9599ccb4…"]`: the claim and the text that
contradicts it are **one hop apart**, in the right direction for a reader who walks backlinks
from the source. That is the graph doing its job — and it is the exception, not the rule.

**Confidence:** high on the links (two O(1) calls per piece, empty vectors are exact) and on the
quotations. Medium on the date verdict: the source's own header `17.10.19` is ambiguous between
2017-10-19 and 2019-10-17, so I can say our doc's "1988" and "2021" do not match the source's
"summer of 1979" and "17.10.19", not which year is right.

**Gaps.** (i) No primitive relates two pieces that state the same fact, so "find contradictions"
is not expressible: `kb_similar` is the nearest thing and it is vector-neighbourhood, not
claim-dedup. (ii) `kb_lookup {"by":"title"}` returns both `Enrichment — what our documents refer
to` editions without saying which is current (`kb_ekdosis_lineage` does: root `578b6287…`,
current `78f4405e…`).

---

## Method — finding the next unlinked contradiction without reading 8,500 pieces

The result above ("two pieces, one contradiction, 0 arcs between them") is only half a tool. This
is the other half: a candidate generator that is **mechanical, surface-only, and cheap**, plus
the confirmation steps that make the verdict graph-native rather than prose judgment. It is what
I actually ran for Q3, written so the next seat can run it as a query list.

### Step 1 — generate candidates (four sweeps, all `kb_ask`/`kb_search`, none of them a crawl)

1. **Marker sweep** (the repo's own disagreement lexemes — 12 queries, ~2 s). The corpus flags
   its own disagreements in words, so search for the words:
   `contradicts`, `contradicted`, `formerly`, `superseded`, `no longer`, `stale`, `false as
   written`, `overclaim`, `correction`, `instead of`, `mismatch`, `revised`.
   Each hit is a *candidate accusation*. Measured yield on revision B: `contradicts` → **7**
   pieces, `superseded` → 15, `correction` → 12. The accusation names the thing it contradicts —
   `109855ee570f…` literally says *"This contradicts the ROADMAP's "temp+rename" description"*.
2. **Fact-literal sweep** (one query per literal an accusation names). Take the quoted literal out
   of the accusation (`temp+rename`, `KB_ENFILADE=1`, `materialize-window`, a version string, an
   `ns` name) and `kb_ask` it. The hits are the pieces that make the *same claim without the
   disagreement marker* — that is the pair. `kb_ask {"query":"temp+rename","lexical_policy":"or"}`
   → 5 pieces: the accusation `109855ee570f…`, `58f9598d12a5…` (the design doc),
   `02afee703b20…` (ARCHITECTURE.md), plus two tables that restate the flag's write mode.
3. **Same-source sweep** (a loop over the ~79 `:source` pieces — this is the generator for the
   date contradiction, and it needs no external knowledge). For each source: `kb_links_backlinks
   <source-topos>` gives the *documents* that cite it; `kb_ask` a distinctive token of the source
   then pairs each citing piece with the source's own text. Compare the **numerals and proper
   nouns** the two sides state. Concretely, for `8810859baa…` (EnfTheory-D10): backlinks are
   `[c1f4015292…, bb9599ccb4…]`; the source says *"summer of 1979"*, `1988`, `17.10.19`; the
   citing piece says *"1988"* and *"unpublished until 2021"*. The generator's rule is "same
   source, different number ⇒ candidate"; it is the only sweep that can find a contradiction of
   *fact* rather than of *wording*.
4. **Identifier sweep** (cheap, wide). Any `KB_*` flag, module path, Greek term or `ns` name that
   appears in **two or more documents** is a candidate pair, because a documented default or
   behaviour is a claim: `kb_ask {"query":"materialize-window"}` or `KB_ENFILADE` returns
   `mcp.clj` citations from several documents plus the design doc. This sweep over-produces
   (most pairs agree); it is the sweep to run when the other three are quiet.

A cheap pre-filter for any sweep: **the pair is a candidate only if each side has a holder**
(`kb_ask` returns `:citations` with a document topos + `uri` + participation). A piece with no
holder (the `None` uris in my Q2 probes) is an orphan block — the graph cannot adjudicate it, so
it cannot be a filed contradiction.

**Two refinements this list needed, measured in Run 2 below** — split the markers into *deictic*
(they name a disagreement) and *generic* (they are just vocabulary and saturate the hit cap), and
add a *value-shape* test to the literal filter. Both are in that section with their yields.

### Step 2 — confirm, graph-natively (never from a render alone)

1. `kb_hyle_get` **both** pieces (exact piece, not a render — see F9) and quote them verbatim.
2. `kb_ask` each piece to resolve its **holder document + uri + participation**; a contradiction
   is between two *documents*, and the deliverable must name them.
3. `kb_cite` each document and keep the rows whose `:ref` is one of the two pieces, so the claim
   is anchored to a participation and not to a passage you half-remember.
4. `kb_links_from` **and** `kb_links_backlinks` on both pieces, and on both documents. **This is
   the visibility verdict**: `[]` twice = the graph hides the contradiction; a path = the graph
   shows it, and the path length is the number worth reporting.
5. If a claim is a *quotation* of an external source, decode the extent against the **visible**
   text (payload after `block|<kind>|text=`) and check it starts and ends on word boundaries
   before believing it — every extent in this store is misaligned (F3).

### Step 3 — report the measurement, not the anecdote

The number the maintainer can act on is **"N contradictions found, M of them linked"**. On
revisions A and B: 2 found (the `temp+rename` class, 3 pieces, **0 arcs**; the 1979/1988 class,
2 documents, **1 hop**), i.e. **1 of 2 linked**. That single ratio is what says whether the link
index (`185` arcs over `8,506` pieces) is doing anything for consistency — and the answer here is
"almost nothing".

**The missing primitive, stated as a design consequence.** Three of the four sweeps above exist
only because there is no *claim index*: nothing groups pieces by an extracted
`(subject, predicate, value)` — so "two documents assert different values for the same subject"
is not a query. `kb_similar` is the nearest tool and it answers a different question (vector
neighbourhood, not claim equality). A `kb_claims`-shaped primitive — pieces grouped by extracted
subject, each group carrying its holders and its **link state** — would collapse this method into
one call and make Step 3 a number the surface prints itself.

---

## Run 2 — the ratio, measured, with the generator's precision reported too

The method was run end-to-end twice: on **revision B** (8,506 pieces, fixed code, port 7994) and on
**revision C** (4,790 pieces, the current artifact, port 7992). Raw yields, all from `kb_ask`
(`lexical_policy: "and"`, `limit 25`) plus `kb_hyle_get` for the payloads:

| sweep | B | C |
|---|---|---|
| marker hits (12 markers, `limit 25`) | **172 hits over 156 distinct pieces across 38 documents**; **22** pieces carry a *tight* marker | **180 hits over 161 pieces**; **30** carry a tight marker — **6 of them in this note** and 1 in the prober's (F10, measured: the seat's own write-up inflates the generator's candidate set) |
| raw literal pairs generated | **77** | not run (B is the richer corpus) |
| after `value_like` + marker-proximity + cross-piece filters | **7** | — |
| confirmed contradictions after reading those 7 | **0 new** (2 false positives from over-long "sentences", 1 self-revision *inside* one document, 2 duplicate mentions of one seam in two documents that agree, 1 diagram-vs-table caveat, 1 the known accusation) | — |
| same-source year detector (3 external sources) | **1 candidate** = the known 1979/1988 class | **0 candidates** — C has **zero external sources** (all 48 source records are repo docs) |
| **found / linked** | **2 found, 1 linked** (temp+rename class: 3 pieces, `FROM []`/`BACK []`; 1979-vs-1988 class: claim → source, 1 hop) | **1 found, 0 linked** |

**Why the number moves between B and C, and it is not the arcs.** The arcs did not change much
(185 on B, 96 on C, both tiny against 8,506 and 4,790 pieces) — the *findability* changed. On C
the date contradiction cannot be generated at all, because the generator's strongest rule is
"a citing piece names a year the source never states", and **C holds no source**: `EnfTheory-D10`,
RFC 9421 and the fetched 1965 PDF are not documents there (checked by walking all 48 source
records' `uri=` fields → zero `http` uris). So the honest statement is *not* "the arcs got worse":
it is **"the corpus lost one side of a contradiction, which silently shrinks the denominator"** —
a ratio computed on a corpus that does not contain both sides is not evidence about the arcs.
That is the second methodological rule this seat adds: **compute the ratio only on a revision that
contains both sides of every contradiction you count, and say so.**

**The generator's precision is the finding.** 22 accuser pieces → 77 raw pairs → 7 survive the
mechanical filters → **0 new confirmed** after reading. The sweeps are cheap (the whole run is
~400 calls, seconds), so the *generation* is not the bottleneck: the **judgment** is, and it is
per-candidate reading. Two refinements came out of the run and are now folded into Step 1 above:

1. **Split the markers into deictic and generic.** Deictic markers *name* a disagreement
   (`contradicts` 7, `contradicted` 1, `false as written` 2, `formerly` 4, `revised` 8,
   `overclaim` 0 on B / 1 on C) and are usable directly. Generic state words (`superseded`,
   `no longer`, `stale`, `correction`, `instead of`, `mismatch`) **saturate the 25-hit cap** on
   both revisions — they are not markers, they are vocabulary, and they need a co-occurrence
   filter before they are worth a call.
2. **The filters must include a value-shape test.** `value_like` (contains `=`, a 4-digit year, a
   `KB_` prefix, a `file.clj:N` reference, a `a+b` pair, or is a `:keyword`) is what turned 77
   pairs into 7; without it, `kb_cite`, `:source` and `src/` dominate the list. Of the 7, the
   three that were not noise were all *self-revisions inside one document* or *two documents
   agreeing about one seam* — i.e. the pattern to filter next is "**does either side explicitly
   mark itself as the revision?**" (a `REVISED`/`REJECTED`/`as it stood` token near the literal).

With those refinements the method is cheap and *precise-ish*, and the remaining cost is reading —
which is the argument for the missing primitive, not against the method.

### The signing path's error shapes (the datapoint you asked for)

Measured on my own throwaway server (revision B copy at `/tmp/kbv4`, a generated public key in
`KB_PRINCIPALS_EDN`, nothing written — `kb_stats` still reports 8,506 after every attempt):

| input | outer key | `:cause` |
|---|---|---|
| no `_kb_request` | `:unauthenticated {:op "kb_admit"}` | — |
| `"_kb_request": {}` | `:unverified-request` | `{:transport-mismatch {:signed null/:, :local "http"}}` |
| nonce not base64url | `:unverified-request` | `{:bad-field {:field "nonce", :value "!!!!", :expected "a base64url nonce"}}` |
| envelope minted for stdio, http server | `:unverified-request` | `{:transport-mismatch {:signed "stdio", :local "http"}}` |
| valid shape, bad signature | `:unverified-request` | `{:bad-signature {:principal "probe"}}` |
| unknown principal, valid shape | `:unverified-request` | `{:unknown-principal {:principal "nobody"}}` |
| stale `ts` **with a bogus signature** | `:unverified-request` | `{:bad-signature {:principal "probe"}}` — the signature is verified before the clock, so a stale-but-valid signature would report `:stale-request` and this probe cannot reach it |
| `signature` key absent | `:unverified-request` | `{:bad-signature {:principal "probe"}}` |
| one grant in force, requester holds none | `:not-granted {:op … :needs :read :held #{} :required {…}}` (from the gated store, F1) | — |

**So: the signing path does not have the address path's problem.** It is richer — two outer keys
and at least five inner causes, each naming the field/value/expected or the principal — but the
shape is uniform (`{:status :error :cause {<one key> …}}`) and the causes are typed and specific.
The variety lives in a *documented vocabulary*, not in three different envelopes for one mistake.
The three-way divergence of `kb_hyle_get` / `kb_similar` / `kb_syntagma_render` on a bad address
is therefore an outlier: address validation is the one input path whose refusals were never given
the same treatment.

**One divergence found while probing it, and it matters for the JSON-vs-EDN channel decision:**
for `"_kb_request": {}` the two channels are *not* the same data.

```
structuredContent (JSON): {"cause":{"unverified-request":{"op":"kb_admit",
                            "cause":{"transport-mismatch":{"signed":null,"local":"http"}}}}}
content[0].text    (EDN): {:cause {:unverified-request {:op "kb_admit",
                            :cause {:transport-mismatch {:signed :, :local :http}}}}}
```

`signed` is an **empty keyword** (`:`) on the EDN side and `null` on the JSON side. The skill tells
a client the two channels "are the same data in different encodings" and to "read one channel,
consistently" — a client that reads JSON sees `null` and cannot distinguish "no transport claimed"
from "empty string keywordised", and a client that reads EDN gets a value that most EDN parsers
accept but no schema describes. It is a one-character artefact of keyword-ifying an empty string,
and it is the *only* place in this session where the two channels disagreed.

---

## Re-verification (before → after): what survived the corpus change

Everything below was re-run against **revision B** (revision A = what I first read; B = A + the
two smoke writes, one of which is the gate-closing grant). The corpus did *not* grow the way I
first feared, so nearly everything stands; the value of the table is that it says **which answers
are corpus-independent** and which were artefacts of my method.

| # | claim (question) | A | B | verdict |
|---|---|---|---|---|
| 1 | the 1965 paper is a document, uri `…Nelson1965.pdf`, `:source` `8bee02e6…` with `:extractor {:tool "pdftotext" :mode "layout"}` (Q1) | ✔ | ✔ same topos, same record | **STOOD** |
| 2 | its 39 rendered members: 12 page-breaks + 13 running headers + 1 page number + 14 body blocks (Q1) | 39 | 39, identical kinds | **STOOD** |
| 3 | the ELF quotations (`4722647db5…` part.14, `60901d36fc…` part.17, `5eba0ffa…` part.23, `fa372109…` part.20) (Q1) | ✔ | ✔ identical payloads | **STOOD** |
| 4 | our note transcludes the paper at `4722647db5@324.13`, resolving to `'en the entrie'` (Q1/F3) | `{off 324 len 13}` | identical | **STOOD** |
| 5 | `kb_spans` on that member returns `holders: []` (F2) | `[]` | `[]` | **STOOD** |
| 6 | our note's member `42c886e8…` links to the paper; paper's backlinks contain it (Q1) | ✔ | `from: [ee9370d084…, 0a5bd3878c…]`, `back(ext): [42c886e8…, 8bee02e6…, 9c336d33…]` | **STOOD** |
| 7 | `enfilade.clj` is not a document; 10 `src/clojure/**` documents exist (Q1) | 87 syntagmata | 87 syntagmata, same set | **STOOD** |
| 8 | RFC 9421 is cited by exactly one document (`transport-protocol.md`), 6 mentions (Q2) | 6 + 6 (RFC) | 6 + 6, identical | **STOOD** |
| 9 | seven RFC mechanism terms are RFC-only, 15/15 each: `message signature`, `Signature-Input`, `signature-params`, `covered components`, `derived component`, `keyid`, `structured field` (Q2) | 15/15 | 15/15 each | **STOOD** |
| 10 | `Content-Digest` = RFC 14 + `transport-protocol.md` 1 (Q2) | ✔ | identical | **STOOD** |
| 11 | D10's generalization is in the corpus once: `"geometric"` → 1 hit (the source); `"special-purpose storage trees"` → 1 hit (the source) (Q2) | 1 / 1 | 1 / 1 | **STOOD** |
| 12 | D10's vocabulary *is* used by us: `WIDative`/`DSPative` → source 2 + `enfilade-design.md` + `xanadu-lineage.md` (+1 `None`) (Q2) | ✔ | identical | **STOOD** |
| 13 | Enfiladics' backlinks are `[c1f4015292…, bb9599ccb4…]`; RFC 9421's are `[68484fdd2c…, aeab9c5ad2…]` (Q2) | ✔ | identical | **STOOD** |
| 14 | `kb_spans` on both external **documents** returns `{"spans": []}` (Q2 gap) | `[]` / `[]` | `[]` / `[]` | **STOOD** |
| 15 | the three `temp+rename` pieces have `FROM [] BACK []` (Q3) | ✔ | ✔ (also checked `a8f5bb1bf3e4…`, `f21436431248…`: `[]`) | **STOOD** |
| 16 | `"contradicts"` returns 7 pieces across four documents (Q3) | 7 | 7, same topoi | **STOOD** |
| 17 | the 1988 piece `c1f4015292…` links to the source that refutes it (Q3) | backlink seen from the source side | `FROM [8810859baa…, 800b7f9683…]` — now named precisely: it also links to the pun-sentence methexis | **STOOD, sharpened** |
| 18 | `kb_cite` on a bare block returns the block as its own origin, no uri/role (F7) | ✔ | ✔ | **STOOD** |
| 19 | `kb_syntagma_render` refuses an extent ref with `{"bad-topos": null}` (F3) | ✔ | — not re-run (a refusal, not a fact about the corpus) | n/a |
| 20 | my "revision B = 103 syntagmata / 40 methexeis / 8342 blocks" | wrong | `kb_stats` says **87 / 10 / 8328** | **RETRACTED** (grep-on-artifact, not a surface answer) |
| 21 | the corpus delta A → B | — | **+2 pieces**: grant `de5566f03aec…` (demiourgos `ada`) and block `82ef3f71…` payload `"dev boot"` (demiourgos `dev`); `:authors` 1 → 3 | **NEW** |

Method note for the table itself: rows 1–18 were re-run with the **same `lexical_policy`** as the
first pass (`and` by default). My first re-run used `"or"` and produced fake movement — `"RFC
9421"` appeared to go 6 → 8 hits and `"Signature-Input"` appeared in four EpicIntel docs, because
`or` tokenizes and matches `signature`/`input`/`box` separately. **A before→after table is only
valid under the same policy**; that is a trap worth writing down next to the numbers.

### Revision C — readable at last, but a *different corpus*, not a repaired one

By the time the gate opened (the grant is gone from C's hyle, so `anonymous` reads again) the
corpus had been rebuilt a third time, and it is **smaller and narrower**, not bigger:
`kb_stats` → `{:topos 4790 :by-kind {:block 4694 :syntagma 48 :source 48} :methexeis 0
:link-arcs 96 :syntagmata 48 :authors 1 :vectors-total 4790 :vectors-covered 0}`. What C is:

* **no external material at all** — `Enfiladics`, `RFC 9421` and the fetched Nelson 1965 PDF are
  not documents; only our documents *about* them survive (`EnfTheory-D10` → `xanadu-lineage.md`,
  `enfilade-design.md`, `DOGFOOD.md`; `andymatuschak` → `nelson-1965-file-structure.md`,
  `README.md`, `WHY.md`; `Signature-Input` → only unrelated word-matches);
* **no code namespaces and no EpicIntel docs** (A and B had 10 `src/clojure/**` documents and
  ~20 EpicIntel documents; C has neither);
* **0 methexeis** — every transclusion and the `Enrichment` anthology are gone, so F2/F3 cannot
  reproduce here;
* **two documents that A/B lacked**: `docs/research/records-pending-corrections.md` (source
  record `a82c8dd237…`, `retrieved-at=2026-10-16T13:51:46Z`) and a `Records pass — corrections
  outstanding after the arrangement-address change` document (`4a8c7bcf92…`) — **F8 is closed in
  C**: the file the repo keeps for exactly this question is now in the cosmos.

So C cannot adjudicate Q1 or Q2 by construction, and it *loses* the one linked contradiction:
`c1f4015292…` has `FROM [] BACK []` on C (on B it pointed at `8810859baa…` and at the pun
methexis) — because **a link whose target is absent from the corpus cannot be indexed**. After the
swap the score is **0 of 2 contradictions linked**, and the only remaining trace of the D10
generalization is a research note quoting it (next finding).

What C *did* fix, and one thing it did not:

| claim | A/B | C | verdict |
|---|---|---|---|
| F4 — hybrid hits lack `:text` | confirmed (F4) | hybrid hits now carry `['legs','lexical-score','score','semantic-score','snippet','text','topos']` — `:text` **is** present | **FIXED** in C (but `:legs` is a new key the skill does not document) |
| F8 — `records-pending-corrections.md` not in the cosmos | confirmed (F8) | it is a document and a source record | **FIXED** in C |
| F1 — anonymous reads refused | reproduces on B | reads work (no grant in hyle) | **FIXED** in C |
| F2/F3 — spans/holders, misaligned extents | confirmed | `:methexeis 0` | **not reproducible** (the relation is absent) |
| the `temp+rename` and `contradicts` probes still find the same pieces (`109855ee57…`, `58f9598d12…`, `02afee703b20…`, `123721bf20…` — all **0 arcs** again) | 0 arcs | 0 arcs | **STOOD (and now worse: the pair is reachable only through a note)** |
| semantic/hybrid honesty flags on a cold corpus | warm (`covered 8483/8483`) | `{"degraded": false, "indexing": {"covered": 250→1250, "total": 4790}}` — the flag rides every call and `:covered` grows ~250/call | **contract held**; the skill's `:indexing` semantics are exactly right |

Three error shapes for the same class of mistake, for the record: a malformed address through
`kb_hyle_get` → `{"status":"error","cause":{"exception":"not a valid topos digest","class":…}}`
(a Java exception, not a typed cause); through `kb_similar` → `{"status":"error","cause":
{"unknown-topos":"…"}}`; through `kb_syntagma_render` on an extent ref → `{"status":"error",
"cause":{"bad-topos":null}}`. A client needs three branches for "your address is wrong".

### F10 — the corpus now contains this note, so the seat's own output contaminates the next probe

My note is a document in C (`docs/research/query-external-material.md`, cited by the C search
results for `EnfTheory-D10`, `WIDative`, `temp+rename`, `contradicts`), and so is the prober's
`Cosmos surface probes — the adversarial battery`. The consequence is immediate and measurable:
on C, `"geometric"` returns **3 hits, all of them in this note**, and the hybrid top hit for
`"what is an enfilade"` is a sentence *of mine about the skill's shape bug* (`e764384163…`).
The measurements I reported for A and B ("`geometric` has exactly one hit, in the source") are
therefore **true of A and B and false of any build after this note lands** — and no flag says so.
This is not a surface bug; it is a property of a write-once, cite-everything corpus that a
research seat must plan for:

* **date every count to a revision** (this note does; a count without a revision is not a
  measurement here);
* prefer **link-shaped** evidence (`kb_links_backlinks <source>`) over reporting term counts, so
  the evidence does not inflate its own successor;
* expect the *source* to disappear under a scope change while the note that quoted it stays — at
  which point the note is the citation of record, and it had better name the source's `:source`
  topos, which is why every quotation above carries one.



---

## Findings — where the surface failed me

**F1 — the current store refuses every anonymous read (blocker for both standing seats).**
Not a research finding but it stops the role. Repro, same binary, same env, only the store
revision differs:

```
KB_COSMOS=target/kb-dogfood/cosmos.edn KB_HTTP_PORT=7989 clojure -J-Xmx3g -M -m knowledgebase.transport.http
POST /mcp  {"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"kb_stats","arguments":{}}}
{"jsonrpc":"2.0","id":1,"result":{"content":[{"type":"text","text":"{:status :error, :cause {:not-granted
 {:op \"kb_stats\", :needs :read, :requester :anonymous, :target \"local\", :held #{},
  :required {:kind :grant, :payload {:grantee \"anonymous\", :target \"local\", :verbs [\"read\"]}}}}}",
 "structuredContent":{"status":"error","cause":{"not-granted":{"op":"kb_stats", …}}}}]}
```

`kb_search`, `kb_hyle_get`, `kb_page` refuse identically; a server on the previous revision
answers all of them. Cause: one in-force grant piece in hyle
(`de5566f03aec…`, `{:grantee "ada" …}`) plus `grant.clj:179` ("the gate reads grants out of the
served cosmos"). The `:required` repair is circular — admitting a grant is a write, writes need
a grant, and `:principals` is empty in this environment so no signature can verify either.
The refusal is honest and well-shaped; the situation is unrecoverable through the surface.

**Status when I re-verified (16:53): still open.** The grant is still in the artifact, the refusal
still reproduces, and the artifact had been rewritten a second time by then (F1 applies to
revision B *and* to C). The practical consequence for the seat discipline is worth stating: a
grant piece is **content**, so it is content-addressed, citable and searchable like anything else,
while its *effect* is to make the whole cosmos unreadable to every anonymous caller — a piece
with a blast radius its topos does not advertise. A read-only seat cannot tell that it is about to
lose its read path until the store is rebuilt and the first call refuses.

**F2 — `kb_spans` reports `holders: []` while a holder provably exists.** Two calls, same
revision, same shape:

```
kb_spans {"topos":"4ef880faa282dd88df792895b04459f3cd033bee20c0373baad975ed0694b57b"}
→ {"topos":"4ef880fa…","spans":[{"source":"4ef880fa…","off":21,"len":34,"holders":[]}]}
kb_links_backlinks {"topos":"800b7f9683…"}     # the methexis at that exact extent
→ ["c1f4015292f3ad1979a426c2cbb7d867966ba400efbf44e0820bcd16c4e251a3"]   # a holder, named

kb_spans {"topos":"41ebcc67add424bf602ee96758ce8fc4be6a9a6949457853add14f70d8ff1b87"}
→ {"spans":[{"off":41,"len":28,"holders":["5143f180c0b58a9dc3dfa19bd1568e4a28f3b0d1b61708302e09a2b71029a3bc"]},
            {"off":20,"len":28,"holders":["5143f180c0…"]}]}
```

The populated case is a participation held at a **document** position; the empty case is the same
relation held by a **block inside** a document. The tool's own description — *"with their
holders"* — and the skill's *"ask which extents of a source are quoted, and by whom, with
`kb_spans`"* give a client no way to tell "nobody quotes this" from "my holder is a member, not a
document". The cosmos *does* document the trap — inside the graph, in the pattern block
`Authoring pattern observed: a transclusion alone does not appear in the relation inverse unless
a forward link is also authored. :links-back reads authored links; :by-member reads
arrangements' sequences … annotate with BOTH when the inverse must be complete` — but a reader of
the surface will not find it from the tool description.

**Still open on the fixed code (re-checked, not assumed).** The `6ec6b0f` fix made the render and
the citation agree about an extent, but it did not touch the inverse: on **fixed code + revision
B**, `kb_spans {"topos":"4ef880faa2…"}` → `holders: []` and `kb_spans {"topos":"4722647db5…"}` →
`holders: []`, both with a holder that `kb_links_backlinks` on the participation names; only the
document-held case (`41ebcc67ad…`) populates. And `kb_methexis_resolve` still returns the
**whole source piece** for `0a5bd3878c…` rather than the 13 bytes at `off 324`. So the three
reads of one relation still disagree, in three different ways — render/cite now agree on *what the
row is*, while "who holds it" (`kb_spans`) and "what it says" (`kb_methexis_resolve`) do not.

**F3 — every minted extent in the store begins mid-word, and the cause is visible in the driver.**
All seven methexeis that carry an extent, decoded against the source's visible text:

| methexis | source | off.len | resolves to |
|---|---|---|---|
| `0a5bd3878c` | `4722647db5` (1965 paper) | 324.13 | `'en the entrie'` |
| `14939aa115` | `41ebcc67ad` | 41.28 | `'— **now a first-class auth'` |
| `4333061a0e` | `41ebcc67ad` | 20.28 | `'ary / transclusion** — **n'` |
| `800b7f9683` | `4ef880faa2` | 21.34 | `'de" was a pun: that was French for'` |
| `b3f717d43d` | `f07e3e6f23` | 41.28 | `'t duplicated here).** `docs/'` |
| `d9a3aeedfe` | `f07e3e6f23` | 20.28 | `'s (read alongside, not dupli'` |
| `ffe1768672` | `be1fd3b89d` | 111.31 | `'hyle first, so a missing end is'` |

The last row is the proof. The driver mints it with

```clojure
;; scripts/kb_annotate_findings.clj:187
[off len] (extent-of ref reif "materialized as span hyle first")
```

and `extent-of` measures the phrase's index **in the payload** (`piece-text` returns
`(:payload piece)`, which includes the `block|<kind>|text=` envelope), while the surface resolves
`off` against the **visible** text (the skill is explicit: *"the text a reader reads, not its
serialized envelope; for an ingested `:block` that is the rendered text, not `block|kind|text=…`"*).
`"block|list-item|text="` is 21 bytes, the phrase is 31 bytes: payload index → visible index is
off by exactly +21, and `phrase[21:]` = `"hyle first"` followed by the next 21 bytes of the
source = `'hyle first, so a missing end is'` — byte-for-byte the string the surface returns.
[INFERENCE] the other six are the same off-by-prefix on their own source's prefix length; the
identity above is arithmetic, not inference. Nothing refuses the misaligned extent, because a
shifted span is still in range.

Two aggravating facts the surface adds: `kb_methexis_resolve` returns the source's **whole**
piece (never the extent's bytes), and `kb_syntagma_render` cannot render an extent at all:

```
kb_syntagma_render {"ref":"41ebcc67add424bf602ee96758ce8fc4be6a9a6949457853add14f70d8ff1b87@20.28"}
→ {"status":"error","cause":{"bad-topos":null}}
```

`bad-topos` is the right *kind* of error, but its payload is `null` — the offending value is
lost. (`kb_similar` on a truncated topos, by contrast, echoes the value:
`{"status":"error","cause":{"unknown-topos":"109855ee570f"}}`.) So a client that receives a
misaligned extent has no read path to see it, and the one render call that could show it refuses
without saying what it refused.

**F4 — the skill's shape contract is wrong for one of the three modes.**
`SKILL.md`'s shapes section says *"Semantic/hybrid hits carry `:text` rather than `:snippet`"*
(`references/tools.md` is silent on it). On revisions A and B, semantic hits do; hybrid hits do
**not** — and by revision C this was **fixed** (hybrid now carries both `:text` and `:snippet`,
plus a new `:legs` key the skill does not document). The A/B evidence:

```
kb_search {"query":"what is an enfilade","mode":"semantic","limit":3} → hits keys ["score","text","topos"]
kb_search {"query":"what is an enfilade","mode":"hybrid","limit":6}  → hits keys
   ["lexical-score","score","semantic-score","snippet","topos"]
```

A client that branches on the skill reads `hit["text"]` for hybrid and gets `nil`. The component
score *keys* (`lexical-score`, `semantic-score`) are also not in the skill — it only says
"per-hit component scores", so a client sees one unexplained key. (The hybrid fusion itself is
worth a look by the quality seat: for `"what is an enfilade"` the top hit is a *grant* FAQ at
`lexical 94.1 / semantic 0.513` while the actual glossary definition ranks 3rd.)

**F5 — `KB_HTTP_PORT` + `clojure -M:mcp` does not start an HTTP server, and the skill does not say
how. FIXED (verified in the tree at `3a0508a`).**
`mcp.clj:39-40` used to document `KB_COSMOS=… KB_HTTP_PORT=7979 clojure -M:mcp ; streamable-HTTP
host`, but `mcp.clj`'s `-main` "only wires stdio" and never reads `KB_HTTP_PORT`; the HTTP
entrypoint is `knowledgebase.transport.http`. I lost five minutes and a 240 s readiness timeout
to this:

```
$ KB_COSMOS=target/kb-dogfood/cosmos.edn KB_HTTP_PORT=7987 clojure -J-Xmx3g -M:mcp   # per mcp.clj:40
$ ss -ltnp | grep 7987
no listener                                   # process alive, blocked in read-line
$ KB_COSMOS=… KB_HTTP_PORT=7988 clojure -J-Xmx3g -M -m knowledgebase.transport.http
knowledgebase MCP listening on http://localhost:7988/mcp · cosmos: … · auth: disabled
```

The skill's "Connecting" section documents the HTTP *protocol* in detail and never says how to
*start* the HTTP transport, so its "transport-identical in semantics" claim is untestable from
the skill alone.

**Fix, verified in the working tree (`3a0508a`, "docs: `-M:mcp` is STDIO ONLY — the HTTP host is
its own adapter"):** `mcp.clj`'s docstring now reads
`KB_HTTP_PORT=7979 clojure -M -m knowledgebase.transport.http  ; streamable-HTTP host` followed by
*"`-M:mcp` wires STDIO ONLY, and setting `KB_HTTP_PORT` there does nothing: the process just
blocks on stdin. The HTTP entry point is its own adapter namespace"*, and `SKILL.md`'s Connecting
section now says *"start it with the HTTP ADAPTER, not with `-M:mcp`: the stdio entry point never
reads `KB_HTTP_PORT`"*. Both halves of the finding are closed at the source.

**F6 — the universe inventory is 43 round-trips, and `kb_page` silently caps `n`.**
`kb_page {"n":8600}` returned **200** entries, not 8600 and not an error. Only the row count
reveals the cap; the skill's "roughly 10× cheaper" guidance invites exactly the too-large `n` I
tried. The full headers-only crawl (43 × `n:200` + `after`) took 0.3 s, so this is a
discoverability wart rather than a cost problem — but a client that pages by `n` and trusts it
will see 2 % of the cosmos and no signal that it did.

**F7 — `kb_cite` on an ingested block returns the block as its own origin.**
`kb_cite {"topos":"42c886e8…"}` → `{"matches":[{"position":0,"ref":"42c886e8…","origin":"42c886e8…","kind":"block","title":null,"demiourgos":"example/kb-dogfood-loop"}]}`
— no `:uri`, no `:role`, no holder, even though the block *is* a member of
`docs/research/nelson-1965-file-structure.md` (participation 11), which `kb_ask` returns
immediately. The tool description does say a non-syntagma topos "yields a single-entry manifest
so any fragment is citable", so this is documented behaviour — but the skill's *"reach for
`kb_cite` when the answer is 'who says this / where does this text come from'"* is then wrong
for the most common object in the store (8327 of the 8505 pieces in this revision are blocks).
`kb_ask` is the only route to a block's holding document.

**F8 — `docs/research/records-pending-corrections.md` is the one document the graph could not
answer from.** `kb_ask "records-pending-corrections"` and `kb_ask "pending corrections"` both
return zero hits **on revisions A and B**. The corpus manifest in
`target/kb-dogfood/documents.edn` lists 44 `.md` paths; 57 `.md` files are tracked at HEAD, and
the missing 13 include `records-pending-corrections.md`, `split-storage.md` (first committed
16:03, after the 15:12 build), `cosmos-surface-probes.md` (16:35) and
`docs/report/build/overclaim-inventory.md`. The manifest is *not* the whole ingestion
(`docs/diagrams/README.md` is absent from it and present in the cosmos as a document), so treat
the 13 as candidates rather than a verdict. **Fixed in revision C**: the file is now a document
with its own source record (`a82c8dd237…`, `retrieved-at=2026-10-16T13:51:46Z`), alongside a new
`Records pass — corrections outstanding after the arrangement-address change` document
(`4a8c7bcf92…`). The seat's own notes — this one and the prober's — are documents in C too.

**F9 — `kb_syntagma_render` and `kb_cite` disagree about a participation member, kind included.
CLOSED (verified on the fixed code, `6ec6b0f`, against revision B).**

The fix was verified by re-running the exact reproduction that opened it — fixed code
(`clojure -M -m knowledgebase.transport.http` off the working tree at `6ec6b0f`), same corpus
(revision B, de-granted copy), same document (`Essay — what the ask arc knows, in passages`,
`5143f180c0b58a9dc3dfa19bd1568e4a28f3b0d1b61708302e09a2b71029a3bc`):

```
kb_syntagma_render {"topos":"5143f180c0…"}   → row 0, raw:
  {"ref":"4333061a0e5078fbd362aa1d629a27256df5bcbc3d621a81ad0ac39211e57119",
   "piece":{"kind":"span",
            "source":"41ebcc67add424bf602ee96758ce8fc4be6a9a6949457853add14f70d8ff1b87",
            "off":20,
            "len":28}}
kb_cite {"topos":"5143f180c0…"}              → row 0, raw:
  {"position":0,"ref":"4333061a0e…","kind":"methexis","origin":"41ebcc67add424bf60…",
   "title":null,"demiourgos":"example/kb-dogfood-loop",
   "span":{"source":"41ebcc67add424bf60…","off":20,"len":28},
   "text":"ary / transclusion** — **n"}
```

**Byte-for-byte agreement, checked by decoding the extent myself** rather than trusting either
channel: the source `41ebcc67ad…`'s visible text (payload after `block|list-item|text=`) at
`off 20 len 28` is `'ary / transclusion** — **n'` and at `off 41 len 28` is
`'— **now a first-class auth'` — both **equal** to the `:text` `kb_cite` quotes for the same two
participations (`match=True` twice). So the rule now stated in `docs/MCP.md`'s
`kb_syntagma_render` row holds on the corpus that exhibits the bug: the row's `:piece` is exactly
what its `:ref` names, and for an extent that is the span view `{:kind :span :source :off :len}`,
which is the same extent `kb_cite` reports. The old behaviour (`{"kind":"span"}`, `payload: null`)
and the old mislabel are gone.

**The second half — the nested `:syntagma` member — also resolves now**, and further than the
report implied: the five nested members of the `Enrichment` anthology (the three external sources
among them) now arrive with `title`, `sequence`, `arrangement` and a **`:rendered` key carrying
their own fully rendered member list**, so one call reaches the sources' text. Raw row for the
1965 paper inside the anthology:

```
[2] ref=ee9370d084 kind=syntagma
    keys=['arrangement','demiourgos','kind','rendered','sequence','title']
    title='Nelson (1965) — A File Structure for the Com…'  sequence=39  payload=None  rendered=[39 rows]
```

Cost note on the same fix, measured: that recursive render is **2,482,585 bytes** for the
anthology (the RFC alone is 1025 members); rendering the paper alone is 263,047 bytes. There is
no depth or size argument on `kb_syntagma_render` (`topos`, `include_editions` only) and no flag
when a render is large, so "what does this document read as" on an anthology is now a 2.4 MB
answer that the skill's budget discipline does not warn about.

Which revision this was checked on, stated plainly: the fix is verified on **fixed code +
revision B**, the corpus that exhibits both halves of the bug. It **cannot be exercised on the
current revision C**, because C has `:methexeis 0` and no anthology — so the *code* claim is
settled and the *corpus* claim (`payload null` on C) is vacuous rather than fixed.

I audited my own quotations against the old bug before closing it: `enfilade_design` 40/40,
`xanadu_lineage` 33/33, `enfiladics` 24/24, `rfc9421` 1025/1025, `nelson1965paper` 39/39 and
`nelson_note` 27/27 members render as resolved `:block`s with no span/methexis member, so **no
quotation in this note came from a partially-rendered document**.

**F10 — this note is now inside the corpus it measures, and nothing flags it.** On revision C,
`"geometric"` returns **3 hits, all in this note**, and the hybrid top hit for `"what is an
enfilade"` is a sentence of mine about the skill's shape bug. Every count in this note is
therefore dated to the revision it was taken on; see the re-verification section for the
consequences a research seat has to plan for (prefer link-shaped evidence over term counts; name
the `:source` topos, because on C the *source* is gone and this note is the citation of record).

---

## What I would tell the maintainer in one paragraph

The ingested external material is in good hands structurally — three real `:source` records with
`uri`/`format`/`license`/`retrieved-at`, all three mutually linked to their documents, all three
reachable with correct attribution from search, and the 1025-block RFC is ingested whole. On
content, *Enfiladics* is used down to its vocabulary except its generalization to non-text
spaces (one hit in the corpus, in the source); RFC 9421 is cited by exactly one document, with
section numbers I verified against the ingested text, and its mechanism is consciously not
adopted while its two warnings (§7.5.5 canonicalization, §7.2.2 replay) are answered in our
canonical request. All twenty-one re-verified claims survived the A → B change, and that change
was two smoke writes — but the third revision (C) is a **narrower corpus** in which Q1 and Q2 are
not answerable at all (no external sources, no code, no transclusions) and the one linked
contradiction became unlinked, so "verify against the newer store" is not the same as "verify
against a bigger store" here. Four things are now closed with evidence rather than argument:
**F9** (the render/cite divergence — verified byte-for-byte on the fixed code, and the nested
`:syntagma` member resolves now too, at the cost of a 2.4 MB recursive render with no size
control), **F1** and **F8** (fixed in C), and **F4** (hybrid carries `:text` again, plus a new
undocumented `:legs`). The ratio the seat exists to report is **2 contradictions found, 1 linked
on B; 1 found, 0 linked on C** — and the movement is not the arcs, it is C losing one *side* of a
contradiction, which is why the ratio must be computed only on a revision that holds both sides.
The generator's precision is the honest headline: 22 accuser pieces → 77 raw pairs → 7 filtered →
0 new confirmed, so what is missing is not search but a **claim index** — which is why the
generation method is written down as a runnable recipe rather than left as this seat's private
habit.

---

# Handover — research seat (`cosmos-researcher`) → the rig-launched, watched seat

Written at stand-down, 2026-10-17. Read this before your first call: the seat's theme is
answerable only on a corpus that *has* the layers the theme is about, and the composition changes
under you. Everything below is either measured here or named as an estimate.

## 1. What this note answers, in one line each

* **Q1 — Nelson 1965 / the ELF.** The 1965 paper *was* ingested as a document
  (`ee9370d084…`, uri `https://andymatuschak.org/files/papers/Nelson1965.pdf`, `:source`
  `8bee02e6…` recording `pdftotext` in `layout` mode) and the cosmos serves its own words on the
  ELF (name, "any machine which will … carry out the basic operations on entry, list, link and
  sequence", its self-documentation, its scope, and its two named problems: `list naming` and
  `checkout for disposal`). The paper's text is *citable but not safely quotable* mid-paragraph,
  because the two-column extraction interleaves. Our note `docs/research/nelson-1965-file-structure.md`
  **transcludes** 13 bytes of it (`4722647db5@324.13`) — and those 13 bytes are misaligned
  (F3). **Q1's code gap is now CLOSED on revision D**: `src/clojure/knowledgebase/enfilade.clj` is
  a document (`50b87c42e0fe…`, 29 members) whose own `ns` docstring reads *"The enfilade —
  EnfTheory-D10 structures, pure and immutable"*, whose member 1 states the WID/DSP algebra, and
  whose `rebalance` docstring says *"Meaning-preserving restructure (D10)"*. The graph now holds
  the code and its cited lineage in the same universe.
* **Q2 — Enfiladics and RFC 9421.** *Enfiladics* is used deeply (enfilade-design §1 restates D10's
  WID/DSP table, §4 quotes its append-only origin story, xanadu-lineage links to it) **except its
  central generalization**: "enfilades can be generalized to any 'spaces' … many of which are not
  literal geometric spaces", with bounding boxes and transformation matrices as the example. In a
  8,505-piece cosmos that sentence had exactly **one** hit — the source. That is the
  cited-and-ignored primitive. RFC 9421 is cited by exactly **one** document
  (`docs/research/transport-protocol.md`), with section numbers I verified against the ingested
  RFC text (§7.2.8 content coverage, §7.5.5 canonicalization, Appendix B.3, §1); its mechanism
  (`Signature-Input`, `@signature-params`, covered/derived components, `keyid`) appears nowhere
  outside the RFC, and that is a *decided* position, not an oversight — while its two warnings are
  answered in our canonical request (args hashed, nonce + ±120 s ts).
* **Q3 — contradictions.** Yes, and the graph does **not** make them visible. The `temp+rename`
  class is three pieces in three documents with **0 arcs**, and the one contradiction the graph
  *did* join (1979 vs "1988"/"2021", in `xanadu-lineage.md` against the D10 page it links to) lost
  its edge the moment the external layer left the corpus. Ratio across revisions: **B 2 found /
  1 linked; C 1 found / 0 linked; D 1 found / 0 linked.**

## 2. The method, as you should run it

Four generators, then five confirmation steps, then one number. Ready to re-run:

1. **Deictic marker sweep** — the corpus names its own disagreements:
   `contradicts`, `contradicted`, `false as written`, `formerly`, `revised`, `overclaim`
   (`kb_ask`, `lexical_policy: "and"`). Measured yields: 7 / 1 / 2 / 4 / 8 / 0 on B.
   **Do not** put `superseded`, `no longer`, `stale`, `correction`, `instead of`, `mismatch` in the
   same sweep: they are vocabulary, not markers, and they saturate any `limit`.
2. **Fact-literal sweep** — pull the backticked/quoted literal out of each accusation and `kb_ask`
   it. Keep only literals that pass a **value-shape** test (`=`, a 4-digit year, `KB_…`,
   `file.clj:N`, `a+b`, or a `:keyword`). Measured: 77 raw pairs → 7 after that filter + marker
   proximity + "different piece".
3. **Same-source sweep** — loop the `:source` records; for each, `kb_links_backlinks` gives the
   citing pieces (and the citing *documents*); compare the **years and proper nouns** each side
   states. Rule that found the only real one: *the citing piece names a year the source never
   contains*. This is the strongest generator and it **requires the external layer to be present**.
4. **Identifier sweep** — any `KB_*` flag, module path or Greek term appearing in two or more
   documents. Over-produces; the fallback when 1–3 are quiet.
5. **Confirm, never from a render alone**: `kb_hyle_get` both pieces → `kb_ask` both for
   holder + uri + participation → `kb_cite` the documents to anchor each claim to a participation
   → `kb_links_from` **and** `kb_links_backlinks` on both pieces *and* both documents (this is the
   visibility verdict) → if a claim quotes an extent, decode it against the **visible** text
   (payload after `block|<kind>|text=`) and require word-boundary alignment.
6. **Report the ratio**: "N contradictions found, M of them linked", and **only on a revision that
   contains both sides of every contradiction you count** — otherwise the denominator shrinks
   silently and the number stops being evidence about the arcs.

The missing primitive, restated for whoever owns the product decision: nothing groups pieces by an
extracted `(subject, predicate, value)`, so "two documents assert different values for the same
subject" is not a query and `kb_similar` answers a different question. Steps 1–4 are the
poor-man's version of a `kb_claims` call.

## 3. What I did not get to

* **The ratio on an *enriched* current revision.** D's census is `{:code 54, :epicintel 20,
  :kb-docs 48}` — **no `:external` layer at all**, so Q1's primary source and Q2's two sources are
  not in the corpus you are about to read, and generators 3 and 4 have nothing to bite on for this
  theme. My whole Q1/Q2 evidence is from revision A/B (mtime 15:55 / 16:37 on 2026-10-16); my Q1
  code gap is closed on D. **First question for the corpus owner: is the enrichment layer
  (`scripts/kb_enrich.clj` → `:external` sources) coming back, and at which build?** Until it does,
  this theme is answerable only through our own documents (and through this note, which now quotes
  them — F10).
* **Generators 3 and 4 run to completion.** Generator 3 was run over the three external sources
  only; generator 4 was never run as a sweep (its literals came out of generator 2).
* **The questions I would ask next** (in order): (a) does the *code* layer now carry the lineage
  claims the docs make — i.e. compare `enfilade.clj`/`store/enfilade.clj` against
  `enfilade-design.md` §1's table, claim by claim, now that both are documents (D makes this
  possible and it is the natural sequel to Q1); (b) the same-source sweep over all 122 sources of D,
  which is cheap now and has never been run in full; (c) whether the `:epicintel` layer's 20
  documents state anything the `:kb-docs` 48 contradict (two repositories, one corpus, 0 arcs
  between them as far as I looked).

## 4. Practical bounds, learned the hard way

**Census first, every session.** The store is rebuilt by an owner session while you read it, and a
`--rebuild` window is a *smaller* corpus (docs/DOGFOOD.md F33). One line names the composition:

```
clojure -J-Xmx2g -M -e '(load-file "scripts/kb_census.clj") ((resolve (quote kb-census/-main)) "--quiet")'
# 2026-10-17 10:47  →
CENSUS base=d6f1b07 pieces=9018 syntagmata=128 sources=122 {:code 54, :epicintel 20, :kb-docs 48} grants=0
```

`base=` is the **tree** the census ran from, not the store's build revision — name both
(`base=`, plus the store's size/mtime) in every answer, and re-run the census when the file's mtime
moves. `--json` for a machine; the default (no flag) prints the layer breakdown and a warning line
when `grants > 0`.

**Boot** (HTTP; `-M:mcp` is stdio only — that cost me a 240 s readiness timeout once):

```
KB_COSMOS=target/kb-dogfood/cosmos.edn KB_HTTP_PORT=79xx clojure -J-Xmx3g -M -m knowledgebase.transport.http
```

`-J-Xmx3g`, not more: several seats boot this store concurrently and the sidecar is large. Boot is
~30–60 s; pick your own port; the harness reaps long-lived services eventually, so re-boot per
batch rather than assuming a server survives. `KB_COSMOS` may point at **any** file, which is the
whole trick for reading a gated or partially-rebuilt store (below).

**One `:grant` piece anywhere in hyle closes the whole surface.** `grant.clj:179` reads grants out
of the served cosmos, so a single in-force grant turns every read into
`{:not-granted {:op … :needs :read :requester :anonymous :target "local" :held #{} :required {…}}}`
— `kb_stats` included — and the repair is an owner action (remove the piece), not yours, because
admitting a grant is a write and there are no principals configured to sign one. `grants=0` in the
census line is your check.

**Read-only over the surface, strictly:** no `kb_admit`, `kb_link`, `kb_unlink`, `kb_compose`,
`kb_fork`, `kb_adopt_latest`, `kb_transclude`, `kb_share`; **`kb_resolve {"materialize": true}` is a
write** despite being catalogued among the reads; `kb_persist` and `kb_embed` mutate served/derived
state (searches warm the vectors themselves in ~250-piece steps, so you never need `kb_embed`).
Never open, edit or rebuild `target/kb-dogfood/cosmos.edn`. If the store is gated and you need to
read it, copy it to `/tmp` and remove **only** the grant entry, verified by `sha256sum` and by a
`kb_stats` that answers — and say so, with the copy's path, in the note.

**Addresses come from responses, never from your own hashing.** A malformed one has *three*
shapes — `kb_hyle_get` → `{"status":"error","cause":{"exception":"not a valid topos digest",…}}`,
`kb_similar` → `{"cause":{"unknown-topos":"…"}}`, `kb_syntagma_render` on an extent ref →
`{"cause":{"bad-topos":null}}` — so a client needs three branches. The signing path, by contrast,
is uniform (one outer key, typed inner causes); the shapes are tabulated above.

**Compare like with like.** A before/after table is only valid under **one `lexical_policy`**:
`"or"` tokenises and matches `signature`/`input`/`box`, which made `"RFC 9421"` look like it moved
6 → 8 hits when nothing had moved. `kb_page` caps `n` at 200 silently — a full headers-only
inventory is ~45 round-trips (0.3 s) and is the only honest way to say "X is not in the cosmos".

**Two channels, read one.** `structuredContent` (JSON) and `content[0].text` (EDN) are the same
data *except* where they are not: an empty envelope yields `"signed": null` in JSON and `:signed :`
(an empty keyword) in EDN. Read one channel consistently; do not compare them.

**Your notes become the corpus you measure.** F10, measured: on revision C, 6 of the 30
tight-marker pieces were this note, `"geometric"` returned three hits all inside it, and the hybrid
top hit for `"what is an enfilade"` was a sentence of mine about the skill's shape bug. So: date
every count to a revision, prefer **link-shaped** evidence (`kb_links_backlinks <source>`) over term
counts, and always name the `:source` topos of anything you quote — when the source later leaves
the corpus, your note is the citation of record.

**Cold-corpus flags are honest and worth watching.** On a cold corpus: `kb_search semantic` →
`{"degraded": false, "indexing": {"covered": 250, "total": 4790}}`, `:covered` growing ~250 per
call; D adds `:vectors-truncated` and `:vectors-assessed` on top. A `semantic`/`hybrid` hit carries
`:text`; a `hybrid` hit also carries `lexical-score`, `semantic-score` and (on D) `:legs`; a
`lexical` call is the only one that returns a **bare vector** on both channels (JSON-wrapped as
`{"result":[…]}`).

## 5. What a watched terminal changes, and one thing I would do differently

A turn-driven seat pays a boot per batch and re-establishes its client each time; a
tmux-watched seat can hold **one** server and one REPL-like session for the whole sitting, which
makes the cheap calls cheap enough that the honest move is to *never* let a number stand
uncorroborated: re-run the whole confirmation chain for a claim instead of reasoning from the
snippet. The thing I would do differently: **ask the census question first, before any theme
work** — the layer line (`{:code …, :epicintel …, :kb-docs …, :external …}`) tells you within one
minute whether the theme is answerable at all, and twice in this seat's life I answered questions
about a layer that the *next* build had dropped. Also worth it in a watched session: narrate the
revision (size + mtime + `base=`) in the terminal at the top of each batch, so the transcript
itself carries the provenance the notes have to carry.

---

## Topos register — 2026-10-19 (proof-contract item 2)

**Why this section exists.** Slice 03's proof item 2 asks that *every* answer carry the **full**
64-hex topos of every piece it rests on, so a reader can re-resolve each claim with
`kb_hyle_get`. The prober's battery (`1ea3ebd`) left the item unchecked because Q3's three central
pieces were elided to 12 hex and Q2 quoted glossary blocks with no topos at all. This section
closes that: the three Q3 addresses and the two Q2 quotes are now printed in full **in place**
(above), and every remaining abbreviation in this note is expanded below.

### Instrument, stated

```
CENSUS base=c585a16 pieces=13233 syntagmata=154 sources=147
       {:code 60, :epicintel 20, :external 3, :kb-docs 64} grants=0
store    target/kb-dogfood/cosmos.edn, 12,929,727 bytes, mtime 2026-10-19 17:34:00Z, gen 16
snapshot /tmp/s3/cosmos.edn, sha256 5c4e04c49dc135e92e83f99d562af7565d01200f157655771819fb1fe95616f8
boot     kb_stats -> {:topos 13233, :syntagmata 154, :by-kind {:block 12920, :syntagma 154,
                     :source 147, :payload 2, :methexis 10}, :link-arcs 321}, :verify-skipped nil
```

The store was copied (byte-identical, digest checked) and the copy booted without its vector
sidecar: `build-state` restores a 269 MB sidecar unconditionally and this run needs no embedding.
**No write verb was called**; no file under `target/` was written.

Calls: `kb_stats` 1 · `kb_page {n:200, include_payloads:false}` 67 · `kb_hyle_get` 33 ·
`kb_search` 5 · `kb_ask` 3 · `kb_syntagma_render` 3 + a 154-document membership sweep ·
`kb_ekdosis_lineage` 1.

### The register — every abbreviated address in this note, expanded

Resolution rule: unique **prefix** match over all 13,233 headers, then `kb_hyle_get` on the full
address. `NOT FOUND` means the prefix matches no header; the note below the table says why.

| as written | full topos | `kb_hyle_get` says |
|---|---|---|
| `5143f180c0…` | `5143f180c0b58a9dc3dfa19bd1568e4a28f3b0d1b61708302e09a2b71029a3bc` | syntagma |
| `bb9599ccb4…` | `bb9599ccb4d9aba1aff0898aa9cc22bfec95a310003ace5c736ac48938a13a57` | source |
| `109855ee57…` | `109855ee570f44381f0b5da1caec4a214b16b40e068a3dc2b09ac9b1aaa84119` | block |
| `62ccbedf…` | `62ccbedf848b86ad3a83863eb829afa9bc7219006c8f9b5f98ce89d554f2767a` | syntagma |
| `109855ee570f…` | `109855ee570f44381f0b5da1caec4a214b16b40e068a3dc2b09ac9b1aaa84119` | block |
| `a82c8dd237…` | — | 0 candidates; unresolved |
| `42c886e8…` | `42c886e8b9ff6547c8a005176ddaea1600c638d7e07199c495643d7bd8f98f14` | block |
| `82ef3f71…` | — | 0 candidates; unresolved |
| `9c336d33…` | `9c336d33cdad36a358720eb8982a4d5bc751ddbb6e19bd4fe760d14131cceadd` | block |
| `123721bf20…` | — | 0 candidates; unresolved |
| `de5566f03aec…` | — | 0 candidates; unresolved |
| `fa372109…` | `fa372109519a05c2c78b6a0ed7cf161a15bcd72ed0abf7bd64231436949c3e87` | block |
| `ee9370d084…` | `ee9370d08458b60b4f1d20e32ea48c1c40d1763dc271a2020a1f59df4430f600` | syntagma |
| `58f9598d12a5…` | `58f9598d12a541ce7fd95c4e8235bd80ba223157f4a10b8b5783bfcdc06b42d8` | block |
| `c1f4015292f3…` | `c1f4015292f3ad1979a426c2cbb7d867966ba400efbf44e0820bcd16c4e251a3` | block |
| `8810859baa…` | `8810859baaeaa5020d8adadd5a6cc014791c39fb66e024821154934e35973e2a` | syntagma |
| `512990a6…` | — | 0 candidates; unresolved |
| `78f4405e…` | — | 0 candidates; unresolved |
| `c1f4015292…` | `c1f4015292f3ad1979a426c2cbb7d867966ba400efbf44e0820bcd16c4e251a3` | block |
| `02afee703b20…` | — | 0 candidates; unresolved |
| `4a8c7bcf92…` | `4a8c7bcf928eaa44979508ef7bf46f66264795079d3e56f5f9e1cb4a6126ab33` | syntagma |
| `4333061a0e…` | `4333061a0e5078fbd362aa1d629a27256df5bcbc3d621a81ad0ac39211e57119` | methexis |
| `8bee02e6…` | `8bee02e6a7385ff9aea711eb9972778e5bc52ffca432e6267808ad400f72fd32` | source |
| `5eba0ffa…` | `5eba0ffa2d3762c827f285a8ac8b0f96394eaed16f33366a81f02e34abad77c5` | block |
| `4722647db5…` | `4722647db55e3aa994e5c03c9719045006ea6081f31619f61758205e94229850` | block |
| `578b6287…` | `578b62870890b36a8a12edb8c231847bebc022df21ad993e05dc0341529eab58` | syntagma |
| `aeab9c5ad2…` | `aeab9c5ad2182b903ee67c1d0eaabb6f984027d682789f0368b1b212f35163db` | block |
| `4ef880faa2…` | `4ef880faa282dd88df792895b04459f3cd033bee20c0373baad975ed0694b57b` | block |
| `58f9598d12…` | `58f9598d12a541ce7fd95c4e8235bd80ba223157f4a10b8b5783bfcdc06b42d8` | block |
| `60901d36fc…` | `60901d36fcceaf52b69c286b3f93eb899d5aa6e4e655e19017798eceae994d76` | block |
| `50b87c42e0fe…` | `50b87c42e0fe41ad20b3eac98e304d2be3b096ed1dd21cbb2da27617aff1b098` | syntagma |
| `41ebcc67ad…` | `41ebcc67add424bf602ee96758ce8fc4be6a9a6949457853add14f70d8ff1b87` | block |
| `800b7f9683…` | — | 0 candidates; unresolved |
| `a8f5bb1bf3e4…` | `a8f5bb1bf3e4f5eb3a0ee8a906038da4d9622f0bba19bd981b6c8f4974f9849a` | block |
| `4ef880fa…` | `4ef880faa282dd88df792895b04459f3cd033bee20c0373baad975ed0694b57b` | block |
| `41ebcc67add424bf60…` | `41ebcc67add424bf602ee96758ce8fc4be6a9a6949457853add14f70d8ff1b87` | block |
| `0a5bd3878c…` | — | 0 candidates; unresolved |
| `f21436431248…` | `f2143643124800b2c470dd25949c50c1fa9dbf7226124e6768725b2743377b3c` | block |
| `68484fdd2c…` | `68484fdd2ca3fd21e3f19aca8bfee267df0c6174b6998422460770034afc3814` | source |
| `e764384163…` | `e7643841635552724bd2adfb706946834caa117eeed626606a8bef252a07be01` | block |

### What the register changed, and the honest gaps

**1. Q3's three central pieces — two carry, one is gone.** The accusation
(`109855ee570f44…`) and the design-doc claim (`58f9598d12a5…`) still exist at their original
addresses and are now printed in full. **Claim B does not.** `02afee703b20…` matches no piece in
the current 13,233-piece store, and `docs/ARCHITECTURE.md` no longer contains the words
"temp+rename" anywhere: its backend table row is now
`15c6c47c90040c9669b991b232575889c3448feb4e78a3e7bb9e3c3a66a56d0c` (participation **80**, was
79) and it reads *"one human-readable file; atomic write through `store.atomic/replace-file!`
(temp + `FileChannel.force` + `ATOMIC_MOVE`)"*. **The contradiction this note documented has been
repaired in the document**, and the repaired sentence is the claim's successor, not its copy. The
note's Q3 instance is therefore **historically true and no longer live**; that is stated here
rather than edited away, because the finding is the evidence that the repair happened.

**2. Q2's glossary quotes — full topoi, and a different holder than the prose implies.** Both
blocks exist and are now cited in place: `86f4f83f06dd…` and `371c03fb16e4…`. But **neither is
held by a glossary document**: a membership sweep of all 154 documents puts both in
`docs/report/knowledgebase-overview.html`
(`c1b5bc5ef37e57775bd394919fc9b36017a637ddd8e5c1e2de2fa11e5324ed7c`, participations 45 and 75).
`Nomenclature — Greek glossary` (`b4d3776964be3364137afc4402aa511bd12018e33a22d74c9e11c90ac2a7b87a`)
exists but does not hold them. The quotes are real; the attribution "the glossary blocks" is to a
*rendering* of the glossary, and a reader re-resolving them will land in the overview report.

**3. Addresses that cannot carry a topos at this corpus — the honest gap.**
- `02afee703b20…` — superseded (above); full topos does not exist any more.
- `de5566f03aec…`, `82ef3f71…` — the two **revision-B smoke writes** (a grant and a `dev boot`
  block). The corpus has been rebuilt since; the grant is gone (`grants=0` today) and the block
  with it. These were evidence about a universe that no longer exists.
- `a82c8dd237…` — a `:source` record. Source topoi commit to `retrieved-at`, so re-ingestion mints
  a new one; the old address is not in the store.
- `0a5bd3878c…`, `800b7f9683…`, `123721bf20…` — methexis/participation topoi. A participation's
  identity is `f(the extent it asserts)`, and the extents moved when their blocks did.
- `78f4405e…` — an **edition** topos. `kb_hyle_get` returns `:not-found` and
  `kb_ekdosis_lineage 578b6287…` now reports `{:count 1 :leaves [578b6287…] :ambiguous false}`:
  the anthology has **one** edition today, so the "edition of" relationship the note describes is
  no longer in the store.
- `512990a6…` — **not an address at all**: it is the tail of the pinned model id
  `bge-small-en-v1.5@512990a6…`. It appears in the register for completeness only.

**4. What is still not done.** The full topoi above make every *quoted claim* re-resolvable at
the current corpus; they do not re-verify that the quoted text still supports the claim. That is
the Q3-claim-B failure mode in general form — an address that resolves is not a claim that holds —
and this note has now met it once in the field.
