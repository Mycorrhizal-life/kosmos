# AGENTS.md — kosmos

kosmos is a framework for organizing knowledge as a universe (a *cosmos*) of typed,
content-addressed pieces (*hyle*) joined by first-class links (*syndesmoi*), arranged
into documents (*syntagmata*) through explicit transclusion (*methexis*), with
structural versioning (*ekdoseis*). The core is pure Clojure; storage, transport,
parsing and embedding belong behind adapter SPIs.

## Laws of the world

1. **Address.** A piece's identity is its content address (*topos*): a hash of its
   kind, provenance and payload. Equal content is equal everywhere; a change mints a
   new address or an edition, never a silent overwrite.
2. **Relation.** Links are data, live in the cosmos, and are indexed in both
   directions. A link remembers both ends and its author.
3. **Authoring.** Pieces are immutable. Correct by forking, not editing. Every
   admitted piece names its author.
4. **Citation names its tree.** A citation identified by a revision or a path names
   the revision it was read against; a present-tense claim is checked against the
   current source.
5. **Identifiers refuse empty.** An identifier function returns a stable, non-empty
   key or refuses; a blank identifier addresses nothing.
6. **Quotes are extents, not paraphrase.** Quote by participating in an exact
   source extent (source topos plus offset and length) or by linking its address;
   never replace a quote with a copy or paraphrase.

## Surfaces

- **MCP tools (`kb_*`):** `kb_admit`, `kb_hyle_get`, `kb_lookup`, `kb_search`,
  `kb_ask`, `kb_similar`, `kb_link`, `kb_unlink`, `kb_links_from`,
  `kb_links_backlinks`, `kb_fork`, `kb_adopt_latest`, `kb_compose`,
  `kb_transclude`, `kb_methexis_resolve`, `kb_syntagma_render`, `kb_resolve`,
  `kb_share`, `kb_page`, `kb_spans`, `kb_cite`, `kb_by_author`,
  `kb_ekdosis_lineage`, `kb_ekdosis_alternatives`, `kb_stats`, `kb_embed`,
  `kb_persist`. The public reference is [`docs/API-REFERENCE.md`](docs/API-REFERENCE.md).
- **CLI (`bin/cosmos`, alias `cosmos`):** `verify`, `stats`, `generation`,
  `config`, `get`, `page`, `cite`, `render`, `resolve`, `init`, `registry`,
  `search`, `ask`, `persist`, `serve`. Every call goes through the same gate as
  MCP; `--edn` / `--json` emit one document on stdout and diagnostics on stderr.
  The full verb and exit-code reference is [`docs/API-REFERENCE.md`](docs/API-REFERENCE.md).

## Getting started

Run `./install.sh` from a clone to check the toolchain, fetch dependencies,
provision the embedding model, and smoke-test the MCP surface. The executed
surface reference is [`docs/API-REFERENCE.md`](docs/API-REFERENCE.md); the
architecture notes live in `docs/`.
