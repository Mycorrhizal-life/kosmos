# KnowledgeBase

**A Xanadu-descended framework for organizing knowledge, written in pure Clojure.**

KnowledgeBase is not a document store, not a wiki, and not a database. It is a *cosmos* —
an ordered world of content-addressed pieces joined by first-class links, arranged into
documents that never copy what they can share, versioned so that no alternative is ever
lost, and addressable by any agent that speaks MCP.

Its intellectual ancestry runs straight through Ted Nelson's 1965 paper *"A File Structure
for the Complex, the Changing and the Indeterminate"* — the founding document of Project
Xanadu: transclusion, bidirectional linking, undecided alternatives, and the docuverse.
Fifty years of hypertext history converged on the web instead; this project goes back to
the road not taken, and rebuilds it with persistent data structures.

---

## Why Greek?

The concepts this framework deals with are old ones — older than hypertext, older than
computing. Aristotle wrote about matter that persists across appearances; Plato about
participation instead of possession; Anaximander about the boundless reservoir from which
all things come. Engineering English ("universe", "address", "link", "fork") flattens
those distinctions. So the repo keeps them distinct, in their own tongue:

The full argument lives in [`docs/WHY.md`](docs/WHY.md) — the problem, the Nelson/Xanadu
lineage, and why each concept carries its name.

| Concept | Name | Meaning |
|---|---|---|
| Self-contained universe | **Cosmos** (κόσμος) | an ordered world; plural *cosmoi*. A cosmos is an immutable value |
| Content piece | **Hyle** (ὕλη) | Aristotle's *matter* — carries form, persists across appearances |
| Content address | **Topos** (τόπος) | *place*. SHA-256 hex digest of `type \| provenance \| payload` |
| Link between pieces | **Syndesmos** (σύνδεσμος) | bond, ligature — always bidirectional, O(1) in both directions |
| Transclusion | **Methexis** (μέθεξις) | Platonic *participation*: a document participates in shared hyle rather than copying it |
| Version / fork | **Ekdosis** (ἔκδοσις) | *edition* — divergent alternatives coexist; ancestors are never touched |
| Author | **Demiourgos** (δημιουργός) | craftsman-maker; indexed for provenance queries |
| Composed document | **Syntagma** (σύνταγμα) | *arrangement* — an ordered path over shared hyle |
| Universe root | **Arkhe** (ἀρχή) | origin, first principle |
| Storage pool | **Apeiron** (ἄπειρον) | Anaximander's boundless reservoir — the storage SPI every backend implements |
| Block store model | **Apothiki** (ἀποθήκη) | *storehouse* — one immutable digest-addressed block per piece (the CID/IPFS layout) |

Generic verbs (`link`, `render`, `admit`, `fork`) stay English. The full glossary,
including the legacy-Java mapping table, lives in [`docs/GLOSSARY.md`](docs/GLOSSARY.md).

---

## The idea in one breath

> Every piece of content has a place (*topos*) fixed by its essence, not its location.
> Documents are opinions about order (*syntagmata*) over that shared matter (*hyle*);
> quoting is participating (*methexis*), not copying; disagreement creates editions
> (*ekdoseis*) instead of overwriting; and every bond (*syndesmos*) remembers both ends.

Concretely, this gives you properties no conventional document system offers:

- **Knowably-same content.** Equal payload + provenance + type ⇒ equal topos, across
  processes, stores, and cosmoi. Identity is cryptographic, not referential.
- **Transclusion without copies.** A methexis is a reference. Render it a thousand times,
  the bytes still exist once. A correction is an *edition*, not an edit: forking the source
  mints a new topos that stands beside the old one, and a participant keeps rendering exactly
  the edition it participated in until it is re-pointed — an explicit, recorded act
  (`kb_fork` + a new participation), never a silent change.
- **Forks that cost nothing and destroy nothing.** Forking a universe of 100k pieces is
  ~0.09 ms — Clojure's structural sharing makes virtual copies free,
  which is precisely the enfilade property Nelson asked for in 1965.
- **Links that cannot dangle silently.** Syndesmoi live in the cosmos itself, indexed
  both ways; backlinks are a map lookup, not a crawl.
- **Agents as first-class readers.** The whole universe answers over MCP — deep-link
  fetches, two-way links, provenance, editions, pagination — via stdio or HTTP.

---

## A small story

One demiourgos writes a book; another forks a chapter, quotes the first, links his notes
back. Nothing is overwritten; everything is remembered.

```clojure
(require '[knowledgebase.cosmos :as c]
         '[knowledgebase.syntagma :as sy]
         '[knowledgebase.topos :as topos])

(def gab {:name "gabibbo"})
(def cec {:name "ceccherini"})
(def ch1 (topos/of "capitolo-uno"))

;; authoring: admit hyle into the cosmos
(def k1 (c/birth c/empty-cosmos ch1 {:kind :payload :payload "Il cosmo e un grande archivio." :demiourgos gab}))

;; ekdosis: ceccherini proposes an alternative to chapter one
(def alt (topos/of "capitolo-uno-variante"))
(def k2 (c/fork k1 ch1 alt {:kind :payload :payload "Ogni citazione paga il suo debito." :demiourgos cec}))
(c/alternatives-of k2 ch1)          ;=> #{alt}   — both worlds coexist

;; syndesmos: a bidirectional link
(def k3 (c/link k2 ch1 alt))

;; syntagma: an anthology that PARTICIPATES in chapter one (methexis)
(def m  (c/methexis k3 ch1))
(def anthology (sy/compose m "Antologia" "ceccherini" [(c/methexis-topos ch1)]))
```

The full story — including persistence to three backends and an agent session over
MCP-HTTP — runs as a checked demonstration:

```bash
clojure -M -e '(load-file "scripts/e2e_demo.clj") ((resolve (quote e2e-demo/-main)))'
```

The demo runs **11 checks** (authoring, three Apeiron backends, then an MCP session over
HTTP) and prints its own verdict: a clean run at `63de4b5` prints
`==== 11/11 checks passed ====` and exits 0. Two earlier claims about it in this README
were wrong in different ways, so they are recorded rather than repeated: the quoted
transcript was not what the script printed, and the script's own tally was
`(passes − fails)/passes`, so it understated a clean run as `7/9` (two of its expectations
— 26 tools, the pre-`{topoi total offset}` `kb_by_author` shape — were also stale until
that fix). Count the `[OK]`/`[FAIL]` lines when a summary looks off; the surface's source
of truth remains a `tools/list`/`tools/call` run.

---

## Architecture

```
                    ┌──────────────────────────────────────────┐
   pure core        │            knowledgebase.cosmos           │  immutable value;
   (zero I/O)       │   hyle · syndesmoi · ekdoseis · methexis  │  incremental indexes
                    │        topos ── identity (SHA-256)        │  pagination, batch
                    └──────┬───────────────┬───────────────┬────┘
                           │               │               │
              ┌────────────▼───┐   ┌───────▼───────┐  ┌────▼─────────────┐
   adapters   │ Apeiron stores │   │    facade     │  │ open dispatch    │
   (only I/O) │ memory edn sql │   │ pure handler  │  │ multimethods on  │
              │ apothiki kubo  │   └───┬───────┬───┘  │ (:kind piece)    │
              └────────────────┘       │       │      └──────────────────┘
                              stdio MCP│       │streamable HTTP (SSE)
                              ┌────────▼──┐ ┌──▼──────────┐
                              │    mcp    │ │transport.http│
                              └───────────┘ └─────────────┘
```

The rules are enforced by tests, not conventions:

- **The core contains business logic and data linkage only.** Any namespace outside
  `store/`, `facade/`, `transport/` touching files or sockets fails CI
  (`architecture_test.clj`).
- **No closed visitors.** New datatypes plug in via `defmethod`, from their own
  namespace, touching zero core files. `knowledgebase.types.url` exists purely to prove
  it, and the test suite asserts the proof stays possible.
- **The boot boundary loads every built-in datatype, and that is a DEPLOYMENT
  obligation.** The stock boot (`demiourgia`'s requires) loads the URL, entity and
  relation kinds; an embedding that requires a subset must load
  `knowledgebase.types.relations` itself wherever a store carries relation pieces.
  A writer-side-only registration makes a fresh process derive a different address and
  REFUSE the store (`hartig-showcase` R2); the regression that pins this is
  `relation-kinds-test`'s fresh-process verify, and it must never be removed.
- **Acyclic requires.** The namespace graph is checked for cycles in CI.

### What agents ask

The facade answers the Xanadu questions over [MCP](https://modelcontextprotocol.io)
(27 tools, catalogued in [`docs/MCP.md`](docs/MCP.md)): *what is at this deep link*, *what
links here and where does this link*, *who made this*, *which editions exist*, *resolve this
transclusion*, *give me the next page*, *search lexically/semantically/hybrid*, *render
this whole arrangement*, *bind any name to its address deterministically* (R5), and —
since R6 — *emit the citation manifest of any arrangement*.

```bash
# serve a file-backed universe to any MCP host (Claude Desktop, agent runtimes):
KB_COSMOS=cosmos.edn clojure -M:mcp
```

### Apeiron backends

A cosmos is an immutable value, so persistence is snapshot-in/snapshot-out — no dirty
tracking, no migrations. Every backend passes the same conformance suite:

| Backend | Layout | Notes |
|---|---|---|
| memory | atom | reference implementation |
| EDN file | one human-readable file | atomic write (temp + `FileChannel.force` + `ATOMIC_MOVE`); your universe is `cat`-able |
| Apothiki | digest-addressed blocks + manifest | the CID/IPFS model, proven locally |
| SQL / SQLite | JDBC tables | any JDBC database |
| Kubo | IPFS RPC codec | roundtrip-tested behind `KB_KUBO_RPC=1` |

Adding a backend means implementing `save!`/`restore` and passing the conformance suite.

---

## Scale

`knowledgebase.bench` (`clojure -M:bench`) at 100,000 pieces of hyle:

| Metric | Result |
|---|---|
| Admit 100k pieces | 876 ms |
| Link 99,999 syndesmoi | 1,381 ms |
| Backlink lookup | ~0.95 µs/op, flat |
| Fork @ 1k vs 100k universe | 0.26 ms vs **0.09 ms** |

Figures re-measured 2026-09-23 with `clojure -M:bench` (raw output in `target/bench/pdfdoc/bench-fresh.txt`, whole run 2.8 s wall); values vary a few percent run to run.

That last line is the point: fork cost is independent of universe size. Virtual copies
are free, ancestors stay intact, and structural sharing is verified in-run — the enfilade
property, delivered by immutability instead of pointer gymnastics.

---

## Lineage

- **T. H. Nelson (1965)** — [*A File Structure for the Complex, the Changing and the
  Indeterminate*](https://andymatuschak.org/files/papers/Nelson1965.pdf). Idiosyncratic
  arrangement, total modifiability, undecided alternatives, thorough internal
  documentation. Our research notes:
  [`nelson-1965-file-structure.md`](docs/research/nelson-1965-file-structure.md).
- **Project Xanadu** — transclusion, tumblers, enfilades, the docuverse, seventeen rules
  that were never quite met by the web. See
  [`xanadu-lineage.md`](docs/research/xanadu-lineage.md).
- **This repo** — the concept-to-code mapping against that lineage:
  [`knowledgebase-mapping.md`](docs/research/knowledgebase-mapping.md), and executable
  lineage-conformance tests (`xanaduness_test.clj`) pinned in CI.

Where Xanadu wanted one cosmic file structure, KnowledgeBase wants many cosmoi that
federate: content addressing already solves merge identity, delegated addresses keep old
links valid forever, cross-universe methexis keeps every fragment under its maker's
control. The direction is sketched in
[`federation-sketch.md`](docs/research/federation-sketch.md).

## History

KnowledgeBase began as a Java school project — an earnest little Eclipse workspace with
`Content`, `Node` and five closed visitors. It was analyzed (a knowledge graph flagged
`Content` as a god-object bridging five communities), audited against SOLID and against
Nelson's paper, then progressively re-founded: role interfaces, content addressing, a
pure-functional core, and finally full retirement of the JVM sources. The crossing from
the legacy world is documented in
[`docs/ROADMAP.md`](docs/ROADMAP.md); the historical reports remain under
[`docs/research/`](docs/research/) as honest archaeology.

---

## Using it

Requires JDK 17+ and the [Clojure CLI](https://clojure.org/guides/install_clojure).

### Install (one command)

```bash
git clone <url> KnowledgeBase && cd KnowledgeBase && ./install.sh
```

`install.sh` checks JDK 17+ and the Clojure CLI (printing the exact command for whatever is
missing), resolves the dependencies, provisions the **bundled embedding model** through
`scripts/kb_embed_provision.clj` (pinned artifacts, sha256-verified, cached outside the repo —
offline it says so and the server reports `:degraded` for semantic modes, answering only from the lexical leg), optionally builds the dogfood cosmos
(`--with-dogfood`), and finally **smoke-tests the MCP surface**: one `tools/call` over stdio, so
"installed" means "answers", not "the files are there". It prints a ready-to-paste client
configuration (stdio and streamable-HTTP) when it finishes. `--check-only` stops after the
toolchain; `--no-embed` is a lexical-only install.

### Ingest a document
```bash
mkdir -p /tmp/kb-ingest && ./bin/cosmos init /tmp/kb-ingest --no-register
# bin/cosmos chdirs to the repo root; pass an absolute file path (or "$PWD"/notes.html).
./bin/cosmos ingest --cosmos /tmp/kb-ingest/cosmos.edn html "$PWD"/notes.html \
  --author ada/scribe --json
./bin/cosmos ingest --cosmos /tmp/kb-ingest/cosmos.edn html "$PWD"/notes.html \
  --author ada/scribe --dry-run --json
./bin/cosmos verify --cosmos /tmp/kb-ingest/cosmos.edn
```
`ingest` accepts `pdf`, `epub`, `html`, `md` and `txt`; PDF needs `pdftotext`/`pdfinfo`
from `poppler-utils` (optional docling via `KB_PDF_DOCLING_PYTHON` or
`KB_PDF_DOCLING_VENV`). `--author <operator>/<agent>` is required (attribution is
per agent; there is no generic default). Same source bytes with the same filename/options
(or an explicit title) and tool versions produce the same block topoi; `--dry-run`
reports per-page added/removed/changed topoi without writing. See
[`docs/INGEST-NORMALIZATION.md`](docs/INGEST-NORMALIZATION.md) for the pinned
normalization, page-sentinel, chunking and fail-loud rules; `ingest-dir --filter '*.pdf'`
handles a tree (it also requires `--author`).

### Containers

```bash
podman build -t knowledgebase .                     # or docker
podman run -p 8080:8080 -e KB_AUTH_TOKEN=$(openssl rand -hex 24) -v kb-data:/data knowledgebase
kubectl apply -f deploy/k8s.yaml                    # edit the Secret first (see the file header)
```

The image carries a JRE, the resolved classpath and the source — no Clojure CLI, no build tooling,
no network at run time. The cosmos is a **volume** (`/data`), because a cosmos is derived state:
with none there the server serves an empty universe, which is a valid start. The embedding model is
not baked in by default (`--build-arg WITH_EMBEDDING=1` bakes the pinned one); without it the server
reports `:degraded` rather than pretending. A non-loopback bind is refused without `KB_AUTH_TOKEN`,
by design — which is why the manifest requires one.

### Documentation set
- [`docs/WHY.md`](docs/WHY.md) — the problem, the lineage, each commitment argued
- [`docs/GUIDE.md`](docs/GUIDE.md) — zero-to-productive, every snippet verified
- [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) — namespaces, invariants, measured guarantees
- [`docs/MCP.md`](docs/MCP.md) — the 27-tool agent reference
- [`docs/API-REFERENCE.md`](docs/API-REFERENCE.md) — executed reference for MCP tools, CLI, HTTP/F2c federation, and the store format
- [`docs/INGEST-NORMALIZATION.md`](docs/INGEST-NORMALIZATION.md) — deterministic ingest contract (normalization, page sentinels, generator stamps, dry-run diff)
- [`docs/GLOSSARY.md`](docs/GLOSSARY.md) — the Greek ontology

clojure -M:test        # 770 tests, 4,002 assertions — architecture, xanaduness, units
                       # (measured 2026-10-16; the suite grows, so treat the count as a floor)
                       # (+ 3 gated live-corpus contracts: KB_REAL_CORPUS=<edn path>)
clojure -M:bench       # scale harness
clojure -M:mcp         # MCP stdio server (KB_COSMOS=<edn path>)
clojure -T:build jar   # publishable jar -> target/
```

Dependency coordinates (after release): `io.github.tcduqkzzz/knowledgebase`.

Design constraints and working agreements for contributors and coding agents:
[`AGENTS.md`](AGENTS.md). The codebase map is [`docs/ORIENTATION.md`](docs/ORIENTATION.md);
the dated handoff history is [`docs/handoffs/HANDOFF-LOG.md`](docs/handoffs/HANDOFF-LOG.md).
