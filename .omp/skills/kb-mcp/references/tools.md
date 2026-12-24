# The tool catalogue, as checked

This file is machine-read. `test/knowledgebase/skill_surface_test.clj` parses the
table below and asserts, against the **live** catalogue read from the running
surface (`tools/list`):

1. every `kb_*` name used anywhere in this skill directory is a tool the server
   serves (no rot — a renamed or removed tool fails);
2. every tool the server serves has a row here (nothing new ships undocumented);
3. every argument named in a row exists in that tool's input schema, and every
   value declared for an argument is one the schema allows.

**Grammar the parser reads** (do not change it without changing the test): one row
per tool; cell 1 is the tool in backticks; cell 2 is `read`, `write` or `none`
(see "Kind" below); cell 3 is
`;`-separated items, each item being `` `arg` `` or `` `arg`: `v1`,`v2` ``; a
trailing 4th cell is human prose and is ignored. Values are declared only for
arguments whose schema carries an `:enum`.

| Tool | Kind | Arguments | Notes |
| --- | --- | --- | --- |
| `kb_hyle_get` | read | `topos` | one piece by deep link; the cheap exact read. Answers `{:piece … :admitted-at …}` — `:admitted-at` is the SERVER-assigned admission instant (outside the digest, `:unknown` when the piece predates the record) |
| `kb_links_from` | read | `topos` | topoi this piece points to |
| `kb_links_backlinks` | read | `topos` | O(1) reverse index |
| `kb_spans` | read | `topos` | the EXTENTS of a source that are quoted, with their holders — the transclusion relation's inverse, derived from the relation records; each row also carries `:holder-docs` (`[{:topos :title :uri}]`), the followable form; `:holders` empty is an honest empty vector, and it does not mean "nobody quotes it" (see SKILL.md) |
| `kb_by_author` | read | `name`; `limit`; `offset` | provenance index over a demiourgos |
| `kb_ekdosis_alternatives` | read | `topos` | undecided alternatives off an edition (derived inverse of the authored `:edition-of`) |
| `kb_ekdosis_lineage` | read | `topos` | the lineage a topos belongs to; also accepts `<topos>:+`, `<topos>:*`, `<topos>:<edition>` |
| `kb_methexis_resolve` | read | `topos` | a participation → its origin piece |
| `kb_page` | read | `after`; `n`; `include_payloads`; `order`: `topos`,`admitted` | universe pagination; `include_payloads=false` is the headers-only crawl with the SAME row shape (every row is a map: `:topos :kind :title :admitted-at`, plus `:piece`); `order=admitted` walks newest-first by admission time, untimed pieces last |
| `kb_syntagma_render` | read | `topos`; `include_editions`; `depth`; `max_bytes` | full render resolving every ref, methexeis included. BOUNDED: a nested document expands under `:rendered` only to `depth` (default 4) and within `max_bytes` of expansion (default 1 MiB, per response) — a member that did not expand carries `:render-omitted` = `:cycle`, `:depth` or `:size`, so render it on its own to see it. An extent member carries the relation's real `:kind` plus `:span`/`:text` |
| `kb_search` | read | `query`; `mode`: `lexical`,`semantic`,`hybrid`; `limit`; `model`; `lexical_policy`: `and`,`or`,`bm25` | finds ADDRESSES; lexical is the default and answers with a bare hit vector |
| `kb_ask` | read | `query`; `mode`: `lexical`,`semantic`,`hybrid`; `limit`; `model`; `lexical_policy`: `and`,`or`,`bm25` | search plus attribution in one call; uniform response shape across modes |
| `kb_similar` | read | `topos`; `limit`; `threshold`; `model` | nearest neighbours from the vector cache — suggestions only, never links |
| `kb_resolve` | read | `ref`; `materialize`; `budgets` | cross-cosmos window resolve; `materialize=true` makes it a WRITE and it is gated as one |
| `kb_stats` | read | `author_limit` | cheap inventory: counts by kind, link arcs, vector coverage, `:models` |
| `kb_persist` | none | *(no arguments)* | the durability barrier for cosmos AND the derived sidecar (vectors + ANN); deliberately ungated |
| `kb_embed` | none | `limit`; `model` | warm the vector cache until `remaining` is 0; deliberately ungated |
| `kb_lookup` | read | `by`: `syntagma`,`title`,`text`; `title`; `demiourgos`; `contains`; `demiourgos-filter` | name → address, deterministic |
| `kb_cite` | read | `topos`; `members`; `transitive`; `latent`; `backlinks` | citation manifest: ordered provenance rows; any fragment is citable. **CRAWL** (`members`: true) replaces it with the flat `{topos,kind,title}` list of held hyle — zero payloads, one call; `transitive` recurses through nested arrangements; `latent` adds `{from,to}` shadow links (held hyle → outside), out-arcs only unless `backlinks` |
| `kb_admit` | write | `piece`; `topos`; `defer`; `if-match` | admit hyle; returns the content-derived topos; a `grant` piece is the authority record |
| `kb_link` | write | `from`; `to`; `defer`; `if-match` | bidirectional syndesmos between EXISTING pieces; never dangling |
| `kb_unlink` | write | `from`; `to`; `if-match`; `defer` | structural correction only; both directions removed |
| `kb_compose` | write | `title`; `demiourgos`; `refs`; `edition_of`; `defer`; `if-match` | compose an arrangement; editing requires `edition_of` |
| `kb_fork` | write | `parent`; `child-topos`; `piece`; `defer`; `if-match` | divergence; a grant parent forks only into a grant (= revocation) |
| `kb_adopt_latest` | write | `doc`; `position`; `ref`; `to`; `latest`; `leaf`; `why`; `demiourgos`; `defer`; `if-match` | re-pin one position and RECORD the act |
| `kb_transclude` | write | `source`; `defer`; `if-match` | the ONE transclusion verb: `source` is a whole-piece topos or an extent `<topos>@off.len` |
| `kb_share` | write | `root`; `all`; `defer`; `if-match` | export a reachable subgraph; whole-universe export needs `all: true` |

## Uniform write arguments

Every **write** tool also honours `defer` (skip the per-write flush; durability
via `kb_persist`) and `if-match` (optimistic concurrency — a stale counter
refuses `{conflict {expected N actual M}}`; success returns a bumped `version`).
They are listed per row above, because they are in each tool's schema — check
them there rather than assuming. `kb_persist` and `kb_embed` are the two tools
that mutate derived/served state and are **not** in the write set: the gate does
not cover them.

## Kind, and what the kind column means

`read` = every call that does not mutate the served cosmos. `write` = the content
writes through the validated write surface, **plus `kb_resolve` with
`materialize: true`**. `none` marks the two deliberately ungated tools. The same
classification is the verb axis a grant's `read`/`write` names — see
`docs/MCP.md` §"What the gate covers".
