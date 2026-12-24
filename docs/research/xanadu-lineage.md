# The Xanadu lineage — from ELF to a docuverse

KnowledgeBase descends from Nelson 1965 through **Project Xanadu** (founded 1960, first
hypertext project). This doc summarizes the parts of that lineage that constrain or inspire
this framework.

## Timeline in brief

- **1960** — Nelson conceives a machine for storing/editing/intercomparing documents.
- **1965** — the ELF paper (see [nelson-1965-file-structure.md](nelson-1965-file-structure.md)):
  zippered lists, compound documents.
- **1974–1981** — *Computer Lib/Dream Machines*, *Literary Machines*; the "docuverse"
  concept: one worldwide web of interlinked documents and granular content.
- **1979** — Gregory/Miller/Greene design the **tumbler**: an addressing scheme based on
  transfinite numbers able to point at any server, document, version, byte-span, or link.
- **1980s** — Autodesk-funded implementations; the **enfilade** data structures (Xu88
  "General Enfilade Theory").
- **1988 — General Enfilade Theory (D10)**. Nelson & Miller's note (unpublished until
2021, now at [xanadu.com/EnfTheory-D10](https://xanadu.com/EnfTheory-D10)): WIDative
summation and DSPative imposition are associative and reversible — trees rebalance
freely without affecting meaning. Crucially for R7, the *origin story*: the 1970
Model T enfilade existed precisely because the text could not fit in main memory —
"the user saw only a small part of the text, found and presented as needed" — and
new content was "always appended to a single growing block in external storage."
The istream is additive; pointers decide visibility. Persistence is not an
optimization of the enfilade, it is its founding constraint.
- **1998/1999** — source released as Udanax (Green = 1988 C version, Gold = Smalltalk ent).
- **2014** — OpenXanadu demo.

## Core Xanadu concepts

### Transclusion
> "The same content knowably in more than one place."

Content is stored once (in an invariant pool) and *referenced* into many documents. A quote
is never a copy: it stays connected to its origin, so attribution, updates, and royalty-style
accounting are automatic. Contrast with substitution/copying, which breaks provenance.

### Tumblers
Hierarchical addresses (`server.document.version.span`) built on transfinite numbers, so any
part of any document anywhere can be addressed without central coordination. The key insight:
*address space is infinite and delegated* — new servers/documents never invalidate old
addresses.

### Enfilades
B-tree-like trees whose nodes carry **dsps** (relative displacements imposed top-down) and
**wids** (width summaries propagated bottom-up). Properties:

- log-like edit/search cost;
- subtrees are *sharable*, giving fully persistent (immutable-by-construction) structures;
- virtual copying/versioning costs proportional to the change, not the document;
- bidirectional mapping between "virtual" document positions and the shared invariant
  content stream (istream) — this is what makes transclusion cheap.

### The 17 rules (abridged)
Every server/user/document uniquely and securely identified; every document may contain parts
of any data type; every document may contain links of any type including transclusions;
permission to link granted by publication; documents searchable/retrievable without knowing
physical location; redundant storage; open client-server protocol. Full list on the
[Project Xanadu page](https://en.wikipedia.org/wiki/Project_Xanadu).

## Why the Web is not this

Berners-Lee's Web kept one-way, breakable links, whole-document granularity, no versioning,
no transclusion. Xanadu's critique ("trivialises our original hypertext model") identifies
exactly the gaps KnowledgeBase's design goals try to close: content-addressed identity,
two-way/bidirectional linkage, deep versioning, storage-agnosticism.

## Modern descendants / adjacent systems

- **IPFS / content-addressed storage** — content identity by hash ≈ istream invariance;
  tumblers find a modern analogue in CID-based addressing. Relevant because KnowledgeBase
  should be storable on IPFS without core changes.
- **Git's object model** — persistent trees + content addressing + cheap branching =
  enfilade properties rediscovered.
- **MediaWiki templates, Angular ng-transclude** — pragmatic partial transclusion.
- **Roam/Obsidian backlinks, federated wikis** — bidirectional linking renaissance.
- **LLM agent knowledge bases ("llmwikis")** — machine consumers of a docuverse need exactly
  the machine-readable link graph + stable identity + provenance this framework models.
