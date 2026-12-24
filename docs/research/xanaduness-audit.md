# Xanaduness audit — conformance to the Nelson lineage

How faithfully the framework embodies the concepts from
[nelson-1965-file-structure.md](nelson-1965-file-structure.md) and
[xanaduness lineage](xanadu-lineage.md), after Phases 0–1.
Executable checks: `test/knowledgebase/xanaduness_test.clj` (runs in CI).

## Scorecard

| Lineage concept | Status | Evidence |
|---|---|---|
| Content identity (istream invariance) | ✅ since P1 | SHA-256 `Address` over type+provenance+payload; equality by address (`same-content-is-knowably-the-same`) |
| Deep links (span-level linkage) | 🟡 partial | `Link` joins *contents* (pieces), not documents — right granularity; but links cover whole pieces, not byte/char spans. Nelson's spans need an address refinement (P2+: `Address + [start,end)`) |
| Two-way link traversal (17-rules #7) | ✅ since P1 | `Cosmos.linksFrom` / `.linkedFrom` index, no graph walk |
| Transclusion (reuse by reference) | 🟡 partial | `TranscludedContent` wraps the original `Node` reference (test: transcluding twice yields knowably-same content); but it re-copies author and does not share identity with the source content yet. Fix = reference by `Address` (also resolves the `content ⇄ node` package cycle, see solid-audit) |
| Undecided alternatives (versioning) | ✅ since P2 | divergent ekdoseis: forks carry their own payload as siblings under the parent version (`versions-form-a-tree-of-alternatives`); identical forks stay knowably-same by topos |
| Idiosyncratic arrangement | ✅ | one content can appear in many independent document trees; universes isolated (`one-content-can-live-in-many-documents`, `universes-are-isolated`) |
| Total modifiability | 🟡 | trees are mutable (fine), but mutable lazy `version()` init blocks persistence — Phase 2 |
| Thorough internal documentation | ✅ | links, authors, versions are first-class objects inside the structure, exactly Nelson's "documented from within" |
| Storage agnosticism ("without user knowledge of where it is physically stored", #12) | 🔴 → planned | no store SPI yet; Address makes it possible. Phase 5 |
| Unique secure identification (#10) | 🟡 | addresses unique + tamper-evident (SHA-256), no signing/permissions yet |

## Gaps to close (priority order)

1. ~~**G3 — divergent versions.**~~ **Closed in P2**: forks carry their own payload as
   siblings in the parent's ekdosis tree.
2. **G1 — methexis by address.** `TranscludedContent.from(node)` still holds a `Node`
   reference; it should resolve through the source content's `Topos` via the cosmos index.
   Lands with the Clojure dispatch layer, killing the last tolerated package cycle.
3. **G2 — span links.** Extend `Topos` addressing to ranges so links/transclusions can
   target fragments (Nelson's deep-link requirement).
4. **G4 — permissions/attribution on access** (transcopyright ideas): out of scope until an
   adapter exists to enforce them at a boundary.

## What "done" looks like

A cosmos where: two documents transclude the same paragraph (equal addresses, one
storage instance), each keeps its own arrangement, forks of that paragraph branch as true
alternatives under the same version parent, every quote traces back to origin through
bidirectional link indexes, and none of this knows or cares whether storage is memory,
SQL, IPFS, or an agent's MCP session.
