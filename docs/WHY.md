# WHY

*Why KnowledgeBase exists — the problem, the ancestry, and the arguments behind each
design commitment.* Written for two readers at once: the human who wants to understand
what makes this thing different before touching it, and the agent that needs the
"why" layer so its edits don't quietly undo it. The "what" lives in [`README.md`](../README.md),
the "how" in [`ARCHITECTURE.md`](ARCHITECTURE.md) and [`GUIDE.md`](GUIDE.md); terms are defined in
[`GLOSSARY.md`](GLOSSARY.md).

---

## 1. The problem nobody solved

Every mainstream system for handling knowledge makes the same four compromises.
They are convenient for software and corrosive for knowledge.

| Compromise | Where you see it | What it costs |
|---|---|---|
| **Quoting is copying** | paste into your wiki, fork of the doc, screenshot | Provenance dies at copy time. Fix the source and a thousand copies rot on silently. |
| **Links are one-way markup** | `<a href>` | You cannot ask "what points here?" without crawling. Links point *forward only*, so half the graph is invisible. |
| **Disagreement overwrites** | edit history flattens debate into a linear diff stream | Alternatives must be resolved before they can be stored. Losing a variant is losing an idea. |
| **Structure is imposed** | database schema, folder tree, wiki hierarchy | Your material bends around somebody else's ontology, or escapes into unstructured blobs. |

None of these are implementation bugs — they are baked into the underlying model.
They were *chosen once*, in 1965–1991, when hypertext forked into two roads.

---

## 2. Two roads taken in 1965

Ted Nelson's founding paper — [*A File Structure for the Complex, the Changing and the
Indeterminate*](https://andymatuschak.org/files/papers/Nelson1965.pdf), ACM '65 — named
four demands for files used by people doing creative work:

1. **Idiosyncratic arrangements** — structure chosen by the author, never imposed by schema;
2. **Total modifiability** — anything changeable at any time;
3. **Undecided alternatives** — competing versions coexist; you are never forced to pick;
4. **Thorough internal documentation** — every piece knows what it came from and what it connects to.

Nelson concluded the solution "must yet be very simple": one uniform primitive applied
recursively (the zippered lists of his Evolutionary List File), with links *inside the
file as data*, not annotations bolted onto it. His later project **Xanadu** generalized
this to the *docuverse* — transclusion ("the same content knowably in more than one
place"), delegated hierarchical addressing (tumblers), and persistent sharing structures
(enfilades). Detail: [`nelson-1965-file-structure.md`](research/nelson-1965-file-structure.md),
[`xanadu-lineage.md`](research/xanadu-lineage.md).

The Web took the other road. Berners-Lee kept what was simple to deploy — one-way links,
whole-document granularity, no versioning, no transclusion — and discarded what made
hypertext *deep*. Xanadu's own verdict ("trivialises our original hypertext model")
names exactly the gaps left open ever since.

So this repository's premise: **the road not taken became buildable**. Three things
changed since 1991:

- **Content addressing** (IPFS, Git) — cryptographic identity of content is now an
  ordinary engineering primitive, which is precisely Xanadu's istream invariance.
- **Persistent data structures** (Clojure et al.) — immutability gives virtual copies,
  cheap forks, and structurally shared versions, which is precisely the enfilade property.
- **LLM agents** — machine consumers of knowledge need stable identity, machine-readable
  link graphs, and provenance more than any human reader ever did. They are the natural
  inhabitants of a docuverse that humans found awkward ([`llmwiki-fitness.md`](research/llmwiki-fitness.md)).

KnowledgeBase is not an attempt to recreate Xanadu software. It takes Nelson's demands
as *requirements* and re-derives them on modern ground.

---

## 3. The Greek commitments

Repo-specific concepts carry Greek names (`docs/GLOSSARY.md` has the complete table).
The naming rule: generic verbs stay English; *concepts* get their old word back.
Each name below is not decoration — it is a compressed argument.

### Topos — identity is place, essence-fixed

ὁ τόπος — *place*. Every content piece has an address computed from its substance:
SHA-256 of `type | provenance | payload`. Equal pieces are *the same piece*, across
processes, stores, and cosmoi — identity is cryptographic, not referential. This one
decision does the most work in the system: merge becomes equality-checking, quoting
becomes addressing, deduplication is free, and "knowably the same content" stops being
a aspiration and becomes a digest comparison.

### Hyle — matter persists across appearances

ἡ ὕλη — Aristotle's *matter*: that which carries form and survives being dressed in many
forms. A hyle is admitted once and referenced forever; documents do not contain payloads,
they *point at* shared hyle. Keeping this distinction explicit is what lets rendering,
versioning, and retrieval all operate on the same substrate without trampling each other.

### Methexis — participation, not possession

ἡ μέθεξις — Plato's term for the relation between particulars and Forms: participation.
A syntagma participates in hyle rather than copying it. Rendered a thousand times, the
bytes exist once. A correction is not an edit but an edition (*ekdosis*): the corrected
source is a NEW topos, forked from the old, and both stand — so a participant keeps
rendering the topos it named, and the correction reaches it when, and only when, someone
re-points the participation. That re-pointing is an explicit, recorded act, never a silent
change. Transparency is mandatory: a render carries the participation's ref and the
origin's topos, so a reader can see exactly which edition it is holding — nothing yet
reports that a newer one exists. A quote that forgets its origin is a forgery; a quote that
silently becomes something else would be worse. This is the anti-copying compromise (#1 above).

### Syndesmos — the bond remembers both ends

ὁ σύνδεσμος — ligature. Links live in the cosmos itself as first-class values, indexed
in both directions (forward map and backlink map, both maintained incrementally).
Backlinks are a lookup, not a crawl. Because the bond is data and bidirectional, "what
points here?" — unanswerable on the Web's model — costs O(1). This resolves compromise
#2. Dangling references are errors at write time; silence is not permitted.

### Ekdosis — editions instead of overwrites

ἡ ἔκδοσις — *edition*, as in scholarly textual transmission. Disagreement forks; forks
coexist; ancestors remain untouched. Because the cosmos is an immutable value on
persistent maps, fork cost is independent of universe size (measured ~0.04 ms at 100k
pieces) — undecided alternatives become nearly free storage-wise. This resolves
compromise #3, and it is why structural versioning is spelled as editions rather than
history logs: there is no privileged "current version", only the set of standing
alternatives.

### Syntagma — arrangement as opinion

τὸ σύνταγμα — *a thing arranged together*. A document is an ordered path over shared
hyle: someone's opinion about order, addressable stably (title + maker), rebuilt through
immutable edits. Combined with idiosyncretic link structure, organization lives in the
graph, not the medium — resolving compromise #4 and satisfying Nelson's demand #1.

### Demiourgos — every piece answers "who?"

ὁ δημιουργός — craftsman-maker, indexed for provenance queries. Attribution is part of
identity's recipe (see `topos` above), not metadata added afterwards.

### Cosmos — the world is a value

ὁ κόσμος — an ordered world. The universe state is one immutable value: admission,
linking, composition, and forking are functions yielding new values, nothing mutated in
place. This is the single enabling decision behind cheap ekdoseis, safe concurrency,
trivial snapshot persistence, and time-travel reads. Collision and dangling-ref errors
at demiourgia (write ops) preserve the invariant that any cosmos value ever handed to
you is internally consistent.

### Apeiron — the boundless reservoir behind a boundary

τὸ ἄπειρον — Anaximander's boundless reservoir. Storage sits behind the Apeiron SPI
(`UniverseStore` protocol): memory, EDN file, SQL/JDBC, Apothiki block store (CID/IPFS
model), Kubo RPC — five backends, one conformance suite. A cosmos being a value means
persistence is snapshot-in/snapshot-out with no dirty tracking or migrations. Elasticity
(constraint **a**) is literally a theorem of the value model plus one narrow SPI.

---

## 4. What this framework refuses to decide

Elastic, extensible, scalable (constraints a/b/c in [`AGENTS.md`](../AGENTS.md)) translate
into deliberate refusals:

- **No storage orthodoxy.** Same cosmos value flows to RAM, human-readable EDN, SQL,
  content-addressed blocks, IPFS. Transport likewise: stdio MCP for local agents,
  streamable HTTP for hosted ones — same handler semantics underneath.
- **No closed visitors.** New datatypes arrive via open multimethods (`render`, `topos-of`
  keyed on `:kind`) from their own namespaces, touching zero core files;
  `knowledgebase.types.url` exists solely to keep this proof honest.
- **No magic about meaning.** Retrieval is layered, never merged secretly: lexical zetesis
  (tf-idf, pure and stateless) stands beside semantic noema (vector similarity, hybrid
  rank fusion). Semantic results are *suggestions only* — they never mutate the graph.
  Embeddings are derived data in a sidecar, outside piece digests, so identity stays
  inviolate ([`retrieval-balance-sketch.md`](research/retrieval-balance-sketch.md)).
- **No silent scale cliffs.** Pagination via sorted-map subseq, batch APIs, budgeted
  embedding fills, indexed search caches — scaling beyond toy universes is planned for,
  documented against real benchmarks ([`mcp-benchmarks.md`](research/mcp-benchmarks.md)).

Federation (many cosmoi, cross-universe methexis, access policy) is the next chapter,
sketched but not yet built: [`federation-sketch.md`](research/federation-sketch.md).

---

## 5. Why tests enforce philosophy

Every claim above has teeth somewhere in CI, because conventions erode and assertions
don't:

- Core purity (zero I/O outside adapters) — `architecture_test.clj`.
- Open extensibility provable — the URL datatype test asserts the proof stays possible.
- Lineage conformance — executable Xanadu-property checks (`xanaduness_test.clj`),
  mapping paper concepts to behaviors ([`knowledgebase-mapping.md`](research/knowledgebase-mapping.md)).
- Store backends — one conformance suite; adding a backend means passing it.
- ANN integrity — clustered-data recall contracts and reachability guarantees, because a
  uniform-random test once hid 70% recall behind green builds.

The philosophical stance of this repository is unusual, so it bears restating plainly:
**the Greeks are the vocabulary, Nelson is the requirements document, and the test suite
is the guardian.** Anything that violates all three simultaneously would have a hard time
getting merged.
