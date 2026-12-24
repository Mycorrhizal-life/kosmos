# Nelson (1965) — "A File Structure for the Complex, the Changing and the Indeterminate"

> T. H. Nelson, *Proceedings of the 1965 20th National Conference (ACM '65)*, pp. 84–100.
> DOI: [10.1145/800197.806036](https://doi.org/10.1145/800197.806036)
> Full scan: https://andymatuschak.org/files/papers/Nelson1965.pdf

This is the founding document of hypertext and, ultimately, the intellectual ancestor of this
repository.

## The problem

Nelson's starting point: files used by *people* for creative work ("personal files and as an
adjunct to creativity") are nothing like business/scientific batch-processing files. They must
support:

- **Intricate and idiosyncratic arrangements** — structure chosen by the author, not imposed
  by a schema or a hierarchy.
- **Total modifiability** — anything can be changed at any time.
- **Undecided alternatives** — multiple competing versions/continuations can coexist; you
  should not be forced to pick one.
- **Thorough internal documentation** — every piece of the file knows where it came from,
  what it belongs to, and what it is connected to.

His conclusion: the solution "must yet be very simple" — one uniform primitive mechanism,
applied recursively.

## The solution: the Evolutionary List File (ELF)

The ELF is built from a single primitive, the **zippered list**:

- A zippered list is a pair of linked lists joined at a moving point (the "zipper"),
  allowing insertion/deletion at any point in constant local work while preserving stable
  identity of entries.
- Lists can be **cross-linked**: any entry in any list may carry pointers into other lists.
- Because everything is an entry in some list, links, annotations, and even the link
  structures themselves are first-class, documented *inside* the same file — this is what he
  means by internal documentation.

Out of this primitive he derives:

1. **Compound documents / nonsequential writing** — a "document" is just a path through
   entries that may live anywhere in the file. This later becomes *transclusion*: the same
   content knowably present in more than one place, by reference rather than copy.
2. **Versioning as undecided alternatives** — variants of a text coexist as sibling
   structures sharing unchanged parts.
3. **Granularity** — links may point at spans of content, not whole documents (deep linking).

## Why it matters here

Every design goal of KnowledgeBase traces back to this paper:

| Paper concept | What it demands of a framework |
|---|---|
| Idiosyncratic arrangements | No fixed storage model — organization lives in the *link graph*, not the medium |
| Total modifiability | Mutable structure everywhere; nothing baked into a format |
| Undecided alternatives | First-class versioning |
| Internal documentation | Links/edges are data, not metadata bolted on |
| Zippered lists / ELF | One simple core primitive, extended outward |

The paper's own framing — a *file structure* independent of any particular application —
is why KnowledgeBase is a framework, not an app: storage, transport, and presentation were
explicitly left open from day one.

## Follow-ups worth reading

- Nelson, *Literary Machines* (1980/1981) — coins "transclusion", "docuverse", "hypertext".
- Nelson, "The Heart of Connection: Hypermedia Unified by Transclusion", CACM 38(8), 1995.
- Nelson, "Xanalogical Structure, Needed Now More than Ever", ACM Computing Surveys 31(4es), 1999 —
  the clearest mature statement of the model (parallel documents, deep links, deep versioning,
  deep re-use).
