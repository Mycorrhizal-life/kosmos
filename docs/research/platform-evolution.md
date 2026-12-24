# Platform evolution: elasticity, extensibility, scalability on the JVM

Input constraints for the roadmap (stated goals):

- **(a) Elastic** — storage/transport agnostic: in-memory, SQL DB, web, IPFS/blockchain;
  usable as a document organization system *or* as a backend for an LLM-agent wiki.
  The framework owns only business logic and data linkage.
- **(b) Extensible** — new concrete classes, especially new content datatypes, without
  modifying the core.
- **(c) Scalable** — beyond toy docuverves.

## What the framework's core must own (and nothing else)

Derived from Nelson: identity, linkage, versioning, transclusion semantics. Everything else
is a pluggable concern:

| Concern | Belongs to | Mechanism |
|---|---|---|
| Content identity | core | value object (hash/CID/tumbler-like path) |
| Link graph | core | `Link` + bidirectional index |
| Version DAG | core | persistent tree/DAG of versions |
| Payload representation | extensions | `Content<T>` subtypes / codecs |
| Persistence | adapters | SPI: `ContentStore`, `NodeStore` |
| Transport/exposure | adapters | HTTP/REST, MCP server for agents, P2P |
| Rendering ("show") | adapters | visitor implementations outside core |

Goal (a) is achieved by making the SPIs the only place I/O exists; goal (b) by keeping
datatype dispatch open (see below); goal (c) mostly by structural sharing + indexes +
batch traversal APIs instead of per-node recursion.

## Extensibility mechanics (goal b)

The current pain point: classic Visitor is a closed union — every new `Content` subtype
forces edits to all visitors. Options, roughly in order of JVM-modernity:

1. **Open dispatch registry.** A registry keyed by content class; visitors become services
   looked up per node at runtime. New datatype = register, never recompile. Works in plain
   Java today, but it's hand-rolled.
2. **Clojure multimethods/protocols** — the open-dispatch solution as a *language feature*.
   Multimethods dispatch on arbitrary functions of the value; protocols extend to existing
   types after the fact from anywhere. Hierarchies (`derive`) give datatype taxonomies for
   free. This is the chosen path (see ROADMAP Phase 3).
3. **Kotlin** — sealed hierarchies + extension functions; incremental in mixed builds, but
   still closed-union thinking for exhaustive dispatch.
4. **Scala 3** — typeclasses give open extension with static checking; heavier toolchain.

Recommendation: **Clojure-first**. New core modules live in `src/clojure/` and consume the
Java core via interop (seam proven by `test/knowledgebase/interop_test.clj`). Java stays as
the legacy core and is progressively wrapped/superseded (ROADMAP Phase 6). Bonus alignment:
Clojure's persistent vectors/maps are exactly the enfilade-style structurally-shared trees
Phase 4 needs, built into the language.

## Elasticity mechanics (goal a)

- **Ports & adapters**: define `store` (CRUD + query on contents/nodes/links), `address`
  (stable IDs), `codec` (serialize payloads). Ship in-memory impl for tests; SQL impl for
  servers; an IPFS impl where `address` = CID gives istream-like invariance almost for free.
- **Content addressing as default identity**: hash-addressed payloads make replication,
  deduplication, and blockchain/IPFS backends trivial, and match Xanadu's invariant-stream
  idea.
- **Agent-facing surface**: an MCP/JSON-RPC façade over the link graph turns the framework
  into the "llmwiki" substrate — agents need stable deep links, provenance (Author), and
  versioning more than humans do.

## Scalability mechanics (goal c)

- **Persistent (immutable, structurally shared) trees**: enfilade/Git-style sharing makes
  virtual copies O(diff) and enables safe concurrent readers. Clojure's built-in vectors,
  maps and sets are exactly this — no library needed.
- **Indexes, not walks**: maintain inverted indexes author→content, link→backlink, span→doc
  instead of recursive `flattened()` per query (the graphify god-node analysis showed queries
  concentrate on `Node`/`Content`).
- **Batch/stream APIs** (return `Stream`/`Flow`, paginate) so a cosmos larger than RAM
  remains traversable through a store adapter.
- **Sharded address space**: tumblers were designed exactly for this — delegated hierarchical
  IDs keep old addresses valid as the universe grows across stores/servers.

## Migration shape (sketch, for the roadmap discussion)

1. Introduce store/address/codec SPIs; move singleton root behind a `Cosmos` context.
2. Split `Content` responsibilities (identity/payload/provenance/linkage) behind interfaces.
3. Move dispatch to Clojure multimethods/protocols (open by default).
4. Rebuild node/version structures on Clojure persistent data structures.
5. Add adapters: SQL store, HTTP API, IPFS store, MCP server.
6. Progressive Java→Clojure migration per subsystem; Java retires last.
