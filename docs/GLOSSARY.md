# Nomenclature — Greek glossary

Concepts specific to this repo use Greek or Greek-derived words. Generic engineering verbs
(`register`, `link`, `build`, `show`, `admit`, `fork`) stay English; repo-specific *concepts*
get their old word back. This document is the ontology: for each term — the word, its
philosophical root, what it means here, and where it lives in code. The argument behind
the naming lives in [`WHY.md`](WHY.md).

---

## Lexicon at a glance

| Concept | Name | Root meaning |
|---|---|---|
| Self-contained universe of content | **Cosmos** (κόσμος) | an ordered world; plural *cosmoi* — **not** the `cosmos` command (`knowledgebase.transport.cosmoscli`), the owner surface; in this document *cosmos* unqualified always means the value |
| Content piece / payload-bearer | **Hyle** (ὕλη) | Aristotle's matter |
| Address / locator of a piece | **Topos** (τόπος) | place |
| Link between pieces | **Syndesmos** (σύνδεσμος) | bond, ligature |
| Transclusion | **Methexis** (μέθεξις) | Platonic participation |
| Version / fork | **Ekdosis** (ἔκδοσις) | edition |
| Author | **Demiourgos** (δημιουργός) | craftsman-maker |
| Write operation | **Demiourgia** (δημιουργία) | the act of crafting |
| Composed document | **Syntagma** (σύνταγμα) | a thing arranged together |
| Universe root | **Arkhe** (ἀρχή) | origin, first principle |
| Storage pool / SPI | **Apeiron** (ἄπειρον) | Anaximander's boundless reservoir |
| Block-per-piece storage backend | **Apothiki** (ἀποθήκη) | storehouse |
| Legacy→Clojure conversion | **Metabasis** (μετάβασις) | passage/transition |
| Lexical search | **Zetesis** (ζήτησις) | seeking, inquiry |
| Semantic retrieval layer | **Noema** (νόημα) | that which is thought |
| Document ingestion | **Anagnosis** (ἀνάγνωσις) | a reading |
| Retrieval evaluation | **Dokimasia** (δοκιμασία) | examination, scrutiny; the judging of a reading |
| Serving tree / beyond-RAM | **Enfilade** (Xanadu lineage vocabulary) | from French *en file*, "in a file" |
| Byte-precise sub-payload address | **Span** (Xanadu/Nelson vocabulary) | an interval of a piece's text, `<topos>@off.len` |
| Word-piece tokenizer | **Kermatismos** (κερματισμός) | changing into small pieces / small coin |
| Cross-cosmos addressing / negotiation layer | **Koine** (κοινή) | the common tongue — the shared language of allied cosmoi (the κοινόν) |
| Authenticated principal behind a request | **Prosopon** (πρόσωπον) | the mask, the persona; hence the legal person |
| Portable case of a closure | **Theke** (θήκη) | the case you carry — same root as Apothikē, without the *apo-* ("put away") |
| Manifest of a case | **Pinax** (πίναξ) | Callimachus' *Pinakes*: the Library of Alexandria's catalogue, with locators and an authenticity judgment |
| Choosing the closure | **Ekloge** (ἐκλογή) | a picking out; the walk that decides what the case holds |
| Handing the case over | **Paradosis** (παράδοσις) | the transmission; in textual criticism, the text as handed down through copies |

---

## The terms in depth

### Cosmos (κόσμος)

An ordered world; plural **cosmoi**. Philosophy: for the Pythagoreans and Stoics,
κόσμος meant the world as an ordered adornment — not mere stuff but stuff under arrangement.
Here: the whole universe state as **one immutable value** on persistent maps — hyle,
syndesmoi, ekdoseis, methexeis, incremental indexes. All mutations are functions yielding
new values (`knowledgebase.demiourgia`); nothing mutates in place. Code:
`knowledgebase.cosmos`. Replaces "docuverse"/"universe". A restored cosmos passes through

### Hyle (ὕλη)

Philosophy: Aristotle's *matter* — that which carries form and persists across
appearances (the bronze persists while statues come and go). Here: the typed, addressed
content piece admitted once into the cosmos and referenced forever after. Documents never
contain payloads; they point at shared hyle. Admitted via `knowledgebase.demiourgia`,
stored keyed by topos.

### Topos (τόπος)

Philosophy: Aristotle's *place* — the innermost boundary of the containing body.
Here: a piece's content address, SHA-256 hex over `type | provenance | payload`, a plain
string (natively EDN-serializable). Identity is cryptographic, not referential: equal
essence ⇒ equal topos across processes, stores, cosmoi. Recipe extension points exist
(open dispatch on kind). Code: `knowledgebase.topos`.

### Syndesmos (σύνδεσμος)

Philosophy/Literature: bond or ligature — what binds a text together.
Here: a first-class bidirectional link between pieces, living **inside** the cosmos as
data. Indexed forward and backward incrementally, so backlink queries are map lookups,
never crawls. Dangling syndesmoi are write-time errors. Created via `demiourgia`; read
via facade/MCP.

### Methexis (μέθεξις)

Philosophy: Plato's term for participation — the relation between particulars and Forms.
Here: transclusion proper. A syntagma participates in shared hyle instead of copying it;
bytes exist once regardless of how many renderings quote them. A participation binds an
EXACT topos: correcting a source forks a new edition (`ekdosis`) instead of editing it, so
a participant keeps rendering the edition it named until it is re-pointed — an explicit
write recorded in the arrangement's own history, never a silent change. Rendering is
methexis-transparent: the render carries the participation's ref and the origin's topos, so
provenance stays visible (a staleness signal for newer editions is specified, not built).
True methexis authoring rides `kb_transclude` over MCP; cross-universe methexis is the
koine direction ([`research/federation-sketch.md`](research/federation-sketch.md)).

### Ekdosis (ἔκδοσις)

Literature: *edition* — as in the textual transmission of ancient works, where divergent
manuscript traditions coexist and none is privileged. Here: structural versioning.
Forking yields a new ekdosis; alternatives stand side by side; ancestors are never
touched. Because the cosmos is immutable, fork cost is independent of universe size
(~0.04 ms measured at 100k hyle). No overwritten disagreement — ever.

### Demiourgos (δημιουργός) / Demiourgia (δημιουργία)

Philosophy: Plato's craftsman in the *Timaeus*, who imposes order on chaos looking to the
Forms. Here: the maker (author), part of identity's recipe and indexed for provenance
queries (kb_by_author). **Demiourgia** is the write-side namespace: validated pure ops —
admit hyle, tie syndesmoi, compose syntagma, fork ekdosis, export subgraph — each returns
a new cosmos value. Collisions are errors, never silent overwrites.

### Syntagma (σύνταγμα)

Literature: *an arranged thing* — a formation, an ordered organization (military order;
a collected body of writings). Here: the composed document — an ordered path over shared
hyle with a stable address (title + maker), edited immutably. A syntagma is opinion about
order, not storage of content.

### Arkhe (ἀρχή)

Philosophy: origin, first principle, sovereignty — Anaximander's asking "what is the
arkhe of all things?" Here: the universe root concept (legacy `RootNode`). Every cosmos
is created whole; there is no global singleton root.

### Apeiron (ἄπειρον)

Philosophy: Anaximander's τὸ ἄπειρον — the boundless, inexhaustible reservoir whence
things arise and perish. Here: the storage SPI every backend implements — the
`UniverseStore` protocol plus conformance suite (`knowledgebase.store`). Memory, EDN
file, SQL/JDBC, Apothiki blocks, Kubo RPC all sit behind this boundary; adding a backend
means implementing save!/restore and passing the suite. Hosts nothing itself — it is the
boundary that keeps the core elastic (constraint a).

### Apothiki (ἀποθήκη)

Greek: storehouse, warehouse. Here: `knowledgebase.store.apothiki` — the content-addressed
block backend, one immutable digest-addressed block per piece with a manifest: the CID/IPFS
layout, proven locally, round-trip tested.

### Metabasis (μετάβασις)

Greek: passage, transition (a change of genus; a logical step across). Here:
`knowledgebase.metabasis` — converts legacy Java universes into pure cosmos values; the
bridge across which the old Eclipse-workspace project became this repository
([`research/knowledgebase-mapping.md`](research/knowledgebase-mapping.md)).

### Zetesis (ζήτησις)

Philosophy: inquiry, seeking — the Socratic activity. Here: `knowledgebase.zetesis` —
lexical search: inverted index over all hyle payloads, multi-term AND, tf-idf ranking
with snippets. Deliberately pure and stateless: index rebuilt per call (cached per-cosmos
in the MCP ref when identity is unchanged).

### Noema (νόημα)

Philosophy: in Stoic and phenomenological usage, *that which is thought* — the content of
thinking. Here: `knowledgebase.noema` — semantic retrieval: embeddings as pure vectors,
cosine similarity, merge-rank fusion of lexical+semantic scores, neighbor queries. Embeddings are derived data in a sidecar (`<cosmos.edn>.noema.edn`) keyed by model id —
outside digests, so identity is never touched by retrieval machinery. Semantic hits are
suggestions only; they never create links. Subnamespace `knowledgebase.noema.hnsw`
provides the deterministic ANN graph (roadmap R1): exact rescoring over candidate
discovery, recall@10 mean 99.6% self-query on the real x1 cache vs 100% brute force.

Embedding inference sits behind the `knowledgebase.embedding` SPI, so the vector
source is pluggable: Ollama over HTTP (`transport.noema-client`) or the BUNDLED
in-process backend (`transport.ort` — ONNX Runtime + Kermatismos, the pure-Clojure
WordPiece tokenizer; the DEFAULT since 2026-10-16 whenever a model is provisioned,
selected explicitly by `KB_EMBED_ONNX_MODEL_DIR` or resolved from the process user's
conventional cache directory, and opted out of with `KB_EMBED_ONNX=0`). A model's identity is PINNED (`<name>@<sha256>` over
weights, tokenizer, pooling/normalisation, token budget, dimension and **runtime**),
and the sidecar keys vectors by that pin — so a changed artifact yields a new key
whose old vectors are not found rather than silently wrong.

### Anagnosis (ἀνάγνωσις)

Greek: *reading* — the act of recognising a text (the noun behind *anagnostes*,
"reader", and *anagnorisis*, "recognition"). Here: `knowledgebase.anagnosis` — the
document-INGESTION layer that reads a document (raw bytes, or text an external tool
already extracted) into the framework's LOCAL representation: a normalized document of
**blocks**, each of which becomes content-addressed hyle, with the document composed as a
syntagma over those pieces. It is a LAYER, not a format. `knowledgebase.anagnosis.spi`
is the open recipe — a `DocumentFormat` protocol, a keyword registry, and sniffing by
extension hint and magic bytes — and each concrete format is a namespace under
`knowledgebase.anagnosis.formats` (`markdown`, `text`, `html` on jsoup, `docx`, `pdf`)
that registers itself at load: a NEW format is a new namespace plus one
`register-format!`, never a core edit (goal b). The normalized block vocabulary is small
and closed (`:heading :paragraph :list-item :code :quote :table-row`, plus `:page-break`
for PDF), and source provenance (`:uri`/`:format`/`:license`/`:retrieved-at`, plus the
extractor identity for externally extracted formats) is recorded as a content-addressed
`:source` piece linked to the document — the `:adoption` record idiom. The layer is
PURE (bytes/strings in, values out): every byte-moving concern — walking a directory,
calling `pdftotext`/`ebook-convert` for PDFs, loading and saving the cosmos — lives in
the driver `scripts/anagnosis_ingest.clj`.

### Dokimasia (δοκιμασία)

Greek: *examination, scrutiny, testing* — in Athenian procedure the δοκιμασία was the
scrutiny that decided whether a claim (to an inheritance, a magistracy, a citizen's
right) actually held. Here: `knowledgebase.dokimasia` — the retrieval-EVALUATION layer,
the natural counterpart to Anagnosis's reading: it judges a reading against ground truth.
It holds standard information-retrieval metrics over plain data — graded-gain
`nDCG@k` (gain `2^rel − 1` over `log2(rank+1)`, normalised by the ideal ranking of the
qrels), `recall@k`, `precision@k` and `MRR@k` — plus an `evaluate` that scores a whole
query set and reports PER-QUERY scores alongside the mean, so one bad query stays visible
instead of hiding inside an average; and pure loaders for the BEIR on-disk triple
(`corpus.jsonl`, `queries.jsonl`, qrels TSV), strings in and plain maps out, a malformed
line raising a loud structured error rather than being silently skipped. The layer is
PURE (no filesystem, no network, no globals) — the driver
`scripts/dokimasia_beir.clj` does every byte-moving thing: download, ingest through
Anagnosis, query the MCP surface, and score. Queries whose qrels carry no positive
judgment are SKIPPED from the mean, never scored 0.

### Enfilade (Xanadu lineage — the one non-Greek name)

The naming exception, kept deliberately: "enfilade" is Nelson & Miller's own
term (a pun — French *en file*, "in a file", and the military enfilade), and
General Enfilade Theory is the *published* theory this repository implements.
Here: `knowledgebase.enfilade` — an immutable WID/DSP tree over the
digest-ordered piece stream (E1), persisted as content-addressed blocks
beside the cosmos (`knowledgebase.store.enfilade`, E2), serving windowed
materialization of real cosmos values behind `KB_ENFILADE=1` (E3). Span
addressing (`<topos>@off.len`) satisfies Nelson's granularity demand (old
gap G2). See [`research/enfilade-design.md`](research/enfilade-design.md)
and the D10 primary source for the founding constraint: the text "could not
fit in main memory" — the user "saw only a small part of the text."

### Span (Xanadu/Nelson vocabulary — the second non-Greek name)

Nelson's granularity demand: links and quotations attach to *spans* of text, not
only whole documents. The model is now explicit (**RULED 2026-10-16**,
[`research/document-content-relations.md`](research/document-content-relations.md)
§10): an **extent** is an ADDRESS — `<topos>@off.len`, UTF-8 byte offsets into
the source's rendered text, with identity `sha256("span|<source>|<off>|<len>")` —
and a **transclusion** is a RELATION, a participation whose own identity commits
to the extent it asserts (`sha256("methexis|<source>|<off>|<len>")`; a whole-piece
participation keeps the spelling `sha256("methexis|<source>")`). The address
carries no text: a source is an immutable content-addressed piece, so the extent
already determines the bytes, and keeping the text is what made a *remote* extent
unnameable without fetching payload. The quoted bytes belong to the relation (the
holder side), and a missing end is still an authoring-time error. Addresses can be
linked (`kb_link`), transcluded (`kb_transclude` — the ONE write verb over an
extent or the whole piece) and cited; `kb_spans` lists the extents of a source
that are quoted, with their holders. **There is no span-minting verb**: an extent
is an ADDRESS, not a piece, so the standalone `kb_span` tool (and `:span.admit`)
was retired in the same ruling (`d7e7b18`), which took the catalogue from 28 tools
back to 27. See
[`research/enfilade-design.md`](research/enfilade-design.md) §7 for the identity
decision and `knowledgebase.demiourgia` for the write path.

### Kermatismos (κερματισμός)

Greek: *changing into small coin* — κέρμα is a piece or a coin, κερματισμός the act
of breaking something into pieces (as money is changed into small coin). Here:
`knowledgebase.embedding.wordpiece` — the PURE BERT WordPiece tokenizer the bundled
in-process embedding backend cuts text with: clean → isolate CJK codepoints →
lowercase → strip accents → split on punctuation → greedy longest-match-first
WordPiece with `##` continuations, framed `[CLS] … [SEP]`. It is the model's
smallest addressable unit, so it is part of the model's **pinned identity**
(`knowledgebase.embedding`): the vocab's digest rides the pin, and a changed vocab
yields a new key whose old vectors are simply not found.

It carries **zero tokenizer dependency** — a ~90-line port of the google-BERT
reference, measured against the alternatives rather than assumed: identical to
DJL's pure-Java tokenizer on 199/200 real pieces and to HuggingFace *fast* on
200/200 (framed ids 200/200), at +~3.7 ms/piece — so the bundled backend stays at
one native artifact (ONNX Runtime). Its documented divergences from HF fast are
emoji/astral handling and `Co`/`Cn` control/format characters; the CJK
`tokenize_chinese_chars` step is implemented (the experiment's prototype omitted
it, which made CJK collapse to `[UNK]`).

Its **token budget is POLICY, never a tokenizer default**: `encode` refuses to
guess when no `:max-tokens` is given, because a pinned `tokenizer.json` can
silently truncate (mxbai pins `max_length=128`) — which makes a backend look
faster and leaner while retrieving worse
([`research/embedding-backends.md`](research/embedding-backends.md) §8.3). The
runtime that feeds it is `knowledgebase.transport.ort`.

### Koine (κοινή)

Greek: the *common* tongue — the Attic-based lingua franca of the Hellenistic world,
the shared language through which independent communities traded and did business.
Here: the shared **addressing and negotiation medium** that lets independent cosmoi
resolve each other's refs — global refs (`kosmos:<key-id>:<topos>`), the handler
registry, access policies and budgets. Code: `knowledgebase.koine` (pure),
`knowledgebase.koine.ranking` (the vector-free shard-ranking oracle), and the
`knowledgebase.store.koine` adapter (the `KB_KOINE_EDN` local-file registry).

**κοινόν vs κοινή, honestly.** The repo names the *medium*, not the league. A
**κοινόν** (τὸ κοινόν, "the common thing") is the **league** — the body of allied
cosmoi that federate: the political fact. **κοινή** is the **tongue** they speak
across it: the addressing / negotiation / policy layer this codebase implements.
The distinction is not decoration — it decides where a name lives. Each cosmos keeps
its own **local dialect** (its bare 64-hex topoi, its hyle, its indexes); it speaks
`kosmos:`-qualified global refs only at the boundary, and those are the words the
koine carries. A `kb_resolve` call is one cosmos speaking koine to another; a bare
topos is always a local word, meaningless abroad without the cosmos slot. So the
layer is *interlingua*, not government: it moves questions and answers, and it does
not own either cosmos.

### Prosopon (πρόσωπον)

Greek: the **mask** worn by a stage actor, and by extension the **persona** or
role a speaker assumes — the sense that gives us the legal *person*. The mask is
what makes a voice attributable to someone.

Here: the **authenticated principal behind a request**. There are exactly two
kinds, and the distinction is load-bearing: an **operator** (a named human, or an
account that owns a cosmos — it acts for itself, and an `:on-behalf-of` binding is
forbidden) and an **agent** (software acting for an operator — its own **distinct**
keypair, a mandatory `:on-behalf-of` naming its operator, and an `:autonomy` level:
`:interactive` when a human is driving, `:autonomous` when it runs unattended). A
compromised agent is revoked by disabling its record (`:enabled false`) without
rotating the operator's key — that separation is why agents get their own keys.

Code: `knowledgebase.identity` (pure — the Prosopon record, the byte-exact
canonical request, and `verify-request`'s possession proof over JDK-native
Ed25519), configured from `KB_PRINCIPALS_EDN` through the
`knowledgebase.store.principals` adapter. A principal's **key-id is the same
CosmosId fingerprint** `knowledgebase.cosmos-id` mints, so an operator that owns a
cosmos shares one identity space with it rather than getting a second naming
system. The verified principal (and its `:on-behalf-of`) is what Koine records in
provenance, replacing the self-declared requester string.

English for it is **principal** — deliberately not "user", because the actor is
often an agent rather than a person. Design record:
[`docs/research/identity-model.md`](research/identity-model.md).

### Pantokrator (παντοκράτωρ)

Greek: *all-ruler*, *almighty* — the epithet of the one who holds everything under
rule. Here: the **owner-operator of a cosmos** — the human role behind the `cosmos`
command (`knowledgebase.transport.cosmoscli`), the surface an owner drives directly
instead of through an MCP host.

**NOT a new `Prosopon` kind.** The identity model has exactly two —
`#{:operator :agent}` (`knowledgebase.identity`) — and this entry renames no third
one into existence: a pantokrator is simply an **operator** who happens to hold the
owner's key, and every act it takes on the `cosmos` surface is signed by that key and
goes **through the same gate** as any agent's (`knowledgebase.authority`), with no
operator short-circuit anywhere. Calling it a distinct kind would silently invent a
principal class the verifier does not know, which is why the clause is mandatory
rather than descriptive. Design record:
[`docs/research/cli-design.md`](research/cli-design.md) §2.2.

## Legacy mapping (Java → target) — historical

Kept as archaeology; most rows are done now.

| Java legacy | Greek target | Status |
|---|---|---|
| `docuverse.Docuverse` | `Cosmos` | done (P1) |
| `content.Address` → `Content.topos()` | `Topos` | done (P1) |
| `RootNode.getInstance()` singleton | per-Cosmos arkhe | done as `Cosmos.create()` |
| `Content` god object | Hyle (+ role split) | done (Clojure re-foundation) |
| `Version` tree | Ekdosis DAG | done (structural versioning) |
| `Author` | Demiourgos | done |
| `TranscludedContent` | Methexis by Topos | done |
| `Link<A,B>` | Syndesmos (+ backlink indexes) | done |
| `Document`/`DummyDocument` | Syntagma views | done (Clojure) |
| visitor closures | open multimethods (`render`, `topos-of`) | done (`knowledgebase.dispatch`) |
| storage SPIs | Apeiron backends | done (5 backends) |

Rule of thumb preserved: new code adopts this vocabulary immediately;
[`GLOSSARY` naming rule](#lexicon-at-a-glance) — verbs English, concepts Greek.
