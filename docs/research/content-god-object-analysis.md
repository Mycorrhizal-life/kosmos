# Analysis: is `Content` a god-object risk?

**Verdict: yes — structurally confirmed, currently manageable in size, but its four mixed
responsibilities are exactly what will block goals (a)/(b)/(c) if not separated early.**

## Graph evidence (graphify run)

- `Content` is the #2 god node by degree (**57 edges**, behind only `Node` at 58).
- Highest betweenness centrality of the graph (**0.091**): it is *the* bridge between
  five communities — *Content & Authorship*, *Link Model & IntegerContent*,
  *DocumentNode & Transclusion Core*, *Content Builder*, *Document Rendering & Tests*.
- Every test class references it transitively; nothing renders, versions, links, or
  attributes without touching it.

## Code evidence (`src/content/Content.java`)

`Content<T>` holds one field per responsibility:

| Field/method | Responsibility | Lineage concept |
|---|---|---|
| `T content` / `show()` | payload representation | "parts of any data type" |
| `Author author` / `author()` | provenance/attribution | transcopyright-style accounting |
| `Optional<Version> version` / `version()` | lifecycle/time | "undecided alternatives", deep versioning |
| `Collection<Link<?,?>> links` / `link()`, `addLink()` | linkage | zippered cross-links, deep links |

Plus two cross-cutting obligations:

- `accept(ContentVisitor<W>)` — closed dispatch (blocks extensibility);
- implicit **object identity** — there is *no* identity field at all; uniqueness relies on
  JVM reference equality (`distinct()` in `addLink`, `Author.addPublishedContent`). This is
  the deepest divergence from Xanadu's invariant-stream model: content pieces are not
  knowably the same across processes/stores.

## Entanglement directions (who leans on whom)

1. **Bidirectional cycles**: `Content ⇄ Version` (Version stores `content`, Content lazily
   creates and caches its version — note the *mutable lazy init* inside an accessor,
   `Content.java:39-45`) and `Content ⇄ Author` (Author keeps `publishedContent`,
   concrete classes call `setAuthor`). Cycles complicate serialization/persistence and make
   "who owns whom" ambiguous.
2. **Rendering depends on payload type**: `Node.content()` returns `Content<?>`; documents
   call `show()` whose return type is `T` — the framework leaks datatype into views.
3. **Closed visitor unions**: adding a new datatype means editing `ContentVisitor` and
   every implementation, plus implementing `link()` per class (currently duplicated logic
   in `StringContent`, `IntegerContent`, `TranscludedContent`, `RootNode`).

## Risk assessment against the three goals

- **(a) Elastic**: blocked today. Mutable lazy state, reference-equality identity, and
  cyclic references mean `Content` cannot be serialized to a DB/IPFS/web backend without a
  redesign. Identity must become explicit (hash/address), state immutable.
- **(b) Extensible**: blocked by closed visitors + per-class `link()` boilerplate.
- **(c) Scalable**: the per-object `links` collections with no index mean any
  "what points here?" query is O(universe). Fine now, fatal later.

## Recommended decomposition (feeds the roadmap)

Split along the four axes behind role interfaces, keeping `Content` as a thin composition:

```
Identified     -> stable address (hash/tumbler-like), replaces object identity
Payload<T>     -> show(), codec hooks            (datatype extensions land here)
Provenance     -> author/publication record      (extracted to Author-side registry)
Linkable       -> links()/link()/addLink()       (backed by a link index, not per-object lists)
Versioned      -> version history                (persistent DAG, no lazy mutation)
```

Dispatch moves from closed visitors to an open registry (see
[platform-evolution.md](platform-evolution.md)), so new datatypes register instead of
recompiling the core. This preserves Nelson's insight that these concerns belong together
in one *structure*, while letting each axis evolve independently.
