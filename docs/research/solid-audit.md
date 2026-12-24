# SOLID audit — KnowledgeBase

Status after Phase 0–1. Each principle gets a verdict, code evidence, and what enforces or
will fix it. Executable rules live in `test/knowledgebase/architecture_test.clj` and run in CI.

## S — Single Responsibility

**Verdict: seams established in P2; full separation completes with P3.**

- `Content` now implements five role interfaces (`Identified`, `Payload`, `Provenance`,
  `Linkable`, `Versioned`) — the four axes are named and separable. It remains one class
  for legacy API compatibility; the Clojure layer (P3) consumes the interfaces, not the
  class.
- Version state is immutable after construction (no more lazy mutation on read).
- `IntegerContent`'s dropped-author provenance bug is fixed.
- `Author`, `Version`, `Link`, `Cosmos` each have one job.

## O — Open/Closed

**Verdict: violated; this is goal (b) and the reason Clojure was chosen.**

- Adding a datatype requires editing `ContentVisitor` + every visitor implementation and
  implementing `link()` per class (duplicated 4×). Closed union.
- Resolution: ROADMAP P3 moves dispatch to **Clojure multimethods/protocols**, which are
  open by construction (`defmethod` from anywhere, even another repo). The Java visitors
  stay as the migration-time default.

## L — Liskov Substitution

**Verdict: mostly safe; two quirks fixed in Phase 1.**

- `RootNode.addChild` filters out *the default singleton* instead of *itself* — under an
  independent universe it would have removed nodes equal to a foreign root. Fixed
  (`filter(i -> !i.equals(this))`).
- `RootNode.children()` used to contain the root itself as placeholder;
  `DocumentNode` children used to contain the default root as placeholder. Both now start
  empty; all substituting code sees consistent "no children" semantics.
- Guard test: `cosmos-universes-do-not-share-state`,
  `root-node-has-no-parent-other-than-itself`.

## I — Interface Segregation

**Verdict: acceptable at current size.**

- `Node` is minimal (parent/children/content/addChild/accept) plus one derived default.
- `ContentVisitor` forces implementors to know all three datatypes — that's the closed-union
  problem again, resolved the same way as OCP.
- `Document` exposes write/draw/transclude/current-node navigation; coherent enough until P3
  splits rendering into protocol implementations.

## D — Dependency Inversion

**Verdict: directionally right inside the core, enforced zero-I/O at the boundary.**

- High-level policy depends on abstractions where it matters most: documents traverse
  `Node`, queries accept any `NodeVisitor`. Concrete leakage exists but is contained
  (`DummyDocument` knows `StringContent` builders; `Transcluder` knows `TranscludedContent`).
- Package cycles: the architecture test computes the package graph on every CI run. Exactly
  one cycle is tolerated via explicit allowlist: `content ⇄ node`
  (`TranscludedContent` wraps `node.Node`). Resolving it — transclusion references content
  by `Address` rather than object — is scheduled Phase 2. Any *new* cycle fails CI.
- Elasticity rule: no core source may import `java.io|java.net|java.sql|java.nio.file`.
  Enforced by `java-core-is-io-free`. This is what makes the DB/IPFS/web adapters of
  Phase 5 possible without core surgery.

## Enforcement summary

| Rule | Where | Type |
|---|---|---|
| Core has zero I/O imports | `java-core-is-io-free` | executable, CI |
| No new package cycles | `package-dependencies-are-acyclic` | executable, CI |
| Universe isolation / LSP quirks | interop-test + architecture-test | executable, CI |
| Content SRP decomposition | ROADMAP P2 (role interfaces) | planned |
| OCP open dispatch | ROADMAP P3 (Clojure multimethods) | planned |
