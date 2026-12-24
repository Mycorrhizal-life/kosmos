# Mapping the KnowledgeBase code to the Xanadu concepts

How the existing (school-project) codebase realizes the ideas from the two research docs,
and where the seams are.

## Entity map

| Code | Role | Xanadu/paper analogue |
|---|---|---|
| `content.Content<T>` | typed payload + links + author + version | an istream entry: invariant, knowable content |
| `content.StringContent`, `IntegerContent` | concrete datatypes | "parts of any data type" (17-rules #5) |
| `content.TranscludedContent` | content included by reference | transclusion proper |
| `content.Link<A,B>` | pair of contents joined by reference | zippered cross-list link; deep link (span-level) |
| `content.Author` | attribution of published content | 17-rules #3; also feeds royalty-style accounting (#9) |
| `content.version.Version` | parent/children version tree sharing one content | undecided alternatives; deep versioning |
| `node.Node`, `DocumentNode`, `RootNode` | tree structure over contents, singleton root | enfilade skeleton / document tree |
| `document.Document`, `DummyDocument` | traversal/rendering over a node path ("show") | virtual document = a view/path through shared content |
| `node.visitor.*` (`Flattener`, `Transcluder`, `AuthorVisitor`, `MatchingVisitor`, `TopNodeFindVisitor`) | graph queries | cosmos queries: flatten, find transclusions, find by author |

## What the code already gets right

- **Content identity is separate from document structure.** Documents are trees of nodes;
  content is referenced into them — a step toward the virtual/invariant address split.
- **Links are first-class objects** (`Link` with first/second), not hidden in markup.
- **Transclusion is explicit** as its own content type, and there is already a
  `Transcluder` visitor.
- **Versioning is structural** (parent/child `Version` tree), matching "undecided
  alternatives".
- **Visitor pattern everywhere** means new queries can be added without touching the core.

## Where it falls short of the lineage (and of goals a/b/c)

- **(a) Elasticity / storage agnosticism.** Everything is in-memory object graphs with a
  process-wide `RootNode.getInstance()` singleton; no persistence interface exists. The
  framework has no boundary where "a database", "the web", or "IPFS" could be plugged in.
- **(b) Extensibility at the datatype level.** `Content<T>` helps, but visitors are closed:
  `ContentVisitor`/`NodeVisitor` must know every concrete type; adding a datatype means
  editing every visitor. The inverse of what goal (b) needs.
- **(c) Scalability.** `flattened()` walks whole trees per query; no indexing, no
  persistent/sharable subtrees (no enfilade-like sharing), no batching. Fine for a demo
  cosmos of dozens of nodes.
- **God-object pressure on `Content`.** Per the graphify run: `Content` (57 edges) bridges
  authorship, linking, versioning, transclusion and rendering. It currently mixes *identity*,
  *payload*, *provenance*, *linkage*, and *lifecycle* — the exact axes the roadmap will need
  to pull apart.
- Minor: `RootNode` singleton couples every document to one global universe; tumblers suggest
  hierarchical delegated addressing instead.

## Open questions for the roadmap

1. Can we split `Content` into identity / payload / provenance / linkage roles behind
   interfaces without breaking the visitor API?
2. Should the node tree become immutable & structurally shared (persistent data structure),
   giving enfilade-style cheap versions for free?
3. What is the minimal SPI surface for storage backends (in-memory, SQL, HTTP, IPFS)?
4. Which JVM language(s) let datatypes be extended without recompiling visitors
   (e.g. Kotlin sealed interfaces + exhaustive when vs. open extension points, Scala typeclasses,
   Java sealed interfaces + pattern matching since 21)?
