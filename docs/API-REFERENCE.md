# API Reference — kosmos public surfaces

This is the reference for every surface third-party code can call: the MCP tool
catalog, the `cosmos` CLI, the streamable-HTTP transport (including F2c URL
federation), and the on-disk EDN store format. Examples are executed against a
fresh temporary cosmos by `scripts/api_examples_check.sh`; that script is the
rot gate for this page.

The project's public vocabulary is defined in [GLOSSARY.md](GLOSSARY.md), the
architecture in [ARCHITECTURE.md](ARCHITECTURE.md), and the longer tool notes in
[MCP.md](MCP.md). Where this page and the code disagree, the code is the
authority and the rot-check gate is expected to fail until this page is
updated.

## Conventions

- **Addresses** (*topoi*) are 64 lowercase hexadecimal characters. A piece is
  addressed by its content identity (`kind | provenance | payload` and any
  type-specific fields).
- **Wire framing** is JSON-RPC 2.0. MCP runs over stdio (`clojure -M:mcp`) and
  streamable HTTP (`transport.http`). `tools/call` results carry an EDN text
  channel and, when the payload is ≤ 4 MiB and parses, a JSON
  `structuredContent` with the same data.
- **Refusals are typed.** A tool refusal is `isError: true` with a text channel
  `{:status :error :cause …}`. A malformed call never ends a session.
- **Writes are acknowledged with `:version`**. Writes accept `defer: true`
  (skip the per-write flush; flush later with `kb_persist`) and `if-match: N`
  (optimistic concurrency; stale generations refuse with
  `{:conflict {:expected N :actual M}}`).
- **Identity and grants.** Without `KB_PRINCIPALS_EDN` the loopback dev path is
  anonymous and writes need no signature. With principals configured, writes
  carry a signed `_kb_request`; the signed `op` is the tool name, the `args` is
  the JSON round-trip of the arguments without the envelope, and the transport
  must match the server's channel. Once one `grant` piece is in force the
  surface is deny-by-default. See the identity and grants sections of
  [MCP.md](MCP.md).
- **Environment variables** are shared across surfaces: `KB_COSMOS` (store path
  or backend shape), `KB_BACKEND`, `KB_CAS=1`, `KB_WAL=1`, `KB_PERSIST_MODE`,
  `KB_EMBED_ONNX=0` (disable the bundled ONNX default), `KB_KOINE_EDN`,
  `KOSMOS_REGISTRY`, `KB_PRINCIPALS_EDN`, `KB_HTTP_PORT`, `KB_HTTP_HOST`,
  `KB_AUTH_TOKEN`, `KB_MAX_BODY_BYTES`, `KB_MUX`.

---

## 1. MCP tool surface

Tools are named `kb_*`. The full catalog is 27 tools: 19 reads and 8 writes.
`kb_span` is a **retired** verb and is not in the catalog; calling it answers
`:retired-tool` naming `kb_transclude`.

### 1.1 Framing

JSON-RPC methods: `initialize`, `ping`, `tools/list`, `tools/call`.
Notifications (`notifications/*`) receive no reply. A request without a
supported protocol version is negotiated: `2025-06-18` is the only revision
claimed; other requested versions receive the server's newest supported version.

A successful `tools/call` looks like:

```json
{"jsonrpc":"2.0","id":1,"result":{
  "content":[{"type":"text","text":"{:status :ok, …}"}],
  "isError":false,
  "structuredContent":{"status":"ok","…":"…"}
}}
```

A refusal sets `isError: true` and carries a typed cause:

```json
{"jsonrpc":"2.0","id":2,"result":{
  "content":[{"type":"text","text":"{:status :error, :cause {:not-found \"000…\"}}"}],
  "isError":true
}}
```

`tools/list` returns `{"tools":[{name, description, inputSchema}, …]}`. The
schemas below are the authority for argument types and required fields.

### 1.2 Tool signatures

Required arguments are marked `*`; optional arguments follow. `topos` arguments
accept a 64-hex address, and where documented also pinned/selector/global
spellings.

| Tool | Arguments | Returns | Primary refusals |
|---|---|---|---|
| `kb_hyle_get` | `topos*` | `{:piece, :admitted-at}` (`:unknown` when unrecorded) | `:bad-topos`, `:not-found` |
| `kb_links_from` | `topos*`, `include-relations?` | bare vector of outbound topoi; with `include-relations`, `{topos, relations}` | `:bad-topos`, `:not-found` |
| `kb_links_backlinks` | `topos*`, `include-relations?` | bare vector of inbound topoi; same opt-in relations fold | `:bad-topos` (an absent address is answerable, not refused) |
| `kb_spans` | `topos*` | `{topos, spans:[{source, off, len, holders, holder-docs}]}` | `:bad-topos`, `:not-found` |
| `kb_by_author` | `name*`, `limit?`, `offset?` | `{topoi, total, offset}` | `:bad-limit`, `:bad-offset` |
| `kb_ekdosis_alternatives` | `topos*` | vector of descendant edition topoi | `:bad-topos`, `:not-found` |
| `kb_ekdosis_lineage` | `topos*` | `{root, current, ancestors, leaves, count, ambiguous}` | `:bad-topos`, `:not-found` |
| `kb_methexis_resolve` | `topos*` | origin piece (and extent coordinates when applicable) | `:bad-topos`, `:not-found`, `:not-methexis` |
| `kb_page` | `after?`, `n?`, `include_payloads?`, `order?` | vector of header maps, with `:piece` unless `include_payloads=false` | `:bad-n`, `:bad-after`, `:bad-order`, `:admitted-unavailable` |
| `kb_syntagma_render` | `topos*`, `include_editions?`, `depth?`, `max_bytes?` | bounded vector of `{:ref, :piece}` (omitted members carry `:render-omitted`) | `:bad-topos`, `:not-found`, `:bad-depth`, `:bad-max-bytes`, `:not-an-arrangement` |
| `kb_cite` | `topos*`, `members?`, `transitive?`, `latent?`, `backlinks?` | citation manifest `{matches:[{position, ref, kind, origin, title, …}]}` | `:bad-topos`, `:not-found` |
| `kb_search` | `query*`, `mode?`, `warm?`, `limit?`, `model?`, `lexical_policy?` | lexical: vector of hits; semantic/hybrid: `{hits, degraded?, cause?, …}` | `:bad-query`, `:bad-mode`, `:bad-limit`, `:bad-model`, `:unsupported-lexical-policy` |
| `kb_ask` | `query*`, `mode?`, `warm?`, `limit?`, `model?`, `lexical_policy?` | `{query, mode, limit, degraded, hits:[{topos,score,kind,title,snippet,citations}], attribution}` | same as `kb_search` plus `:bad-limit` bounds |
| `kb_similar` | `topos*`, `limit?`, `threshold?`, `model?` | `{neighbors:[{topos,score}], indexing?}`; degraded shape carries `degraded` and empty neighbors | `:bad-topos`, `:bad-limit`, `:bad-threshold`, `:model-not-served`, `:model-not-pinned` |
| `kb_resolve` | `ref*`, `materialize?`, `budgets?` | `{status, result:{pieces, provenance, refusals, stats, materialized?}}` or refusal | `:invalid-ref`, `:unresolved-global-ref` (with `:reason :unknown-key-id` / `:stale-registry-entry` / `:budget-exceeded`), `:bad-ref` |
| `kb_stats` | `author_limit?` | counts by kind, `:content-hyle`, `:syntagmata`, `:methexeis`, `:authors`, `:version`, `:link-arcs`, vector coverage and `:models` | `:bad-author-limit` |
| `kb_persist` | — | `{:status :ok, :persisted true}` | store flush error |
| `kb_embed` | `limit?`, `model?` | fill report `{filled, remaining, embeddable, covered, skipped, …}` | `:bad-limit`, `:model-not-served`, `:model-not-pinned` |
| `kb_lookup` | `by*`, `title?`, `demiourgos?`, `contains?`, `demiourgos-filter?` | `{matches:[{topos, kind, title, …}]}` | `:bad-lookup`, `:bad-title`, `:bad-query`, `:missing-field` |
| `kb_admit` | `piece*`, `topos?`, `defer?`, `if-match?` | `{topos, piece, persisted?, version?}` | `:bad-piece`, `:missing-field`, `:collision`, `:bad-grant`, `:not-an-operator`, `:conflict`, `:unauthenticated`, `:unverified-request` |
| `kb_link` | `from*`, `to*`, `defer?`, `if-match?` | `{from, to, persisted?, version?}` | `:missing-hyle`, `:insufficient-trust`, `:unresolved-global-ref`, `:imported-grant`, `:conflict`, `:bad-topos` |
| `kb_unlink` | `from*`, `to*`, `defer?`, `if-match?` | `{from, to, …}` removal acknowledgement | `:missing-link`, `:bad-topos`, `:conflict` |
| `kb_compose` | `title*`, `refs*`, `demiourgos?`, `edition_of?`, `defer?`, `if-match?` | `{topos, stable, title, edition, idempotent, edition-of, persisted?, version?}` | `:bad-title`, `:bad-refs`, `:missing-hyle`, `:collision`, `:conflict` |
| `kb_fork` | `parent*`, `piece*`, `child-topos?`, `defer?`, `if-match?` | `{parent, child, alternatives, persisted?, version?}` | `:missing-hyle`, `:child-topos-required`, `:bad-grant`, `:not-an-operator`, `:conflict` |
| `kb_adopt_latest` | `doc*`, `position?`, `ref?`, `to?`, `latest?`, `leaf?`, `why?`, `demiourgos?`, `defer?`, `if-match?` | adoption record and new arrangement edition | `:bad-position`, `:no-newer-edition`, `:no-confident-match`, `:not-a-descendant`, `:extent-not-in-adopted-edition`, `:cannot-adopt-across-a-span`, `:selector-not-supported`, `:selector-not-storable`, `:edition-slot-not-storable`, `:conflict` |
| `kb_transclude` | `source*`, `defer?`, `if-match?` | `{source, off?, len?, methexis-topos, persisted?, version?}` | `:missing-hyle`, `:bad-span`, `:conflict` |
| `kb_share` | `root?`, `all?`, `defer?`, `if-match?` | `{edn, …}` portable entries + links (whole-universe requires `all: true`) | `:missing-hyle`, `:bad-topos` |

Notes on argument validation:

- Numeric bounds: `kb_page n`, `kb_by_author limit/offset`, `kb_ask limit`,
  `kb_embed limit`, `kb_syntagma_render depth/max_bytes`, and
  `kb_similar limit/threshold` accept numbers or numeric strings where the
  transport allows; sub-floor, fractional or non-numeric values refuse with the
  corresponding `:bad-*` cause before any work.
- `kb_syntagma_render` bounds both recursion (`depth`, default 4) and rendered
  bytes (`max_bytes`, default 1 MiB); a member that does not fit is reported as
  `:render-omitted`.
- `kb_cite` accepts `<topos>:<edition>`, `<topos>:+` and `<topos>:*` read
  spellings; a diverged lineage is refused with `:no-confident-match`.
- `kb_search` lexical modes default to `and`; `lexical_policy` may be `and`,
  `or`, or `bm25`. Semantic/hybrid modes degrade to lexical with
  `:degraded true` and a `:cause` rather than silently changing meaning.
- `kb_adopt_latest` re-pins one document position to a descendant (explicit
  `to`, or `latest: true`, or a named `leaf`); a diverged lineage requires
  `leaf`. The origin document keeps rendering its old ref and a new arrangement
  edition is minted.

### 1.3 Refusals — full taxonomy

A tool-level refusal is `{:status :error :cause C}`. Causes are machine-readable
keys; the value carries structured context.

| Class | Causes |
|---|---|
| Address / lookup | `:bad-topos`, `:not-found`, `:missing-hyle`, `:unknown-topos` (retired shape; use `:not-found`), `:not-methexis`, `:not-an-arrangement`, `:not-an-arrangement-of`, `:no-such-ref`, `:bad-ref`, `:invalid-ref`, `:bad-after` |
| Argument validation | `:bad-piece`, `:bad-field`, `:missing-field`, `:not-a-map`, `:bad-title`, `:bad-refs`, `:bad-query`, `:bad-mode`, `:bad-lookup`, `:bad-n`, `:bad-limit`, `:bad-offset`, `:bad-depth`, `:bad-max-bytes`, `:bad-threshold`, `:bad-order`, `:bad-position`, `:bad-span`, `:bad-grant`, `:bad-grantee`, `:bad-target`, `:missing-verbs`, `:unknown-verb`, `:unsupported-lexical-policy` |
| State / lineage | `:collision`, `:conflict` (`{:expected N :actual M}`), `:missing-link`, `:child-topos-required`, `:no-newer-edition`, `:no-confident-match`, `:not-a-descendant`, `:extent-not-in-adopted-edition`, `:cannot-adopt-across-a-span`, `:selector-not-supported`, `:selector-not-storable`, `:edition-slot-not-storable`, `:bad-span` |
| Federation / resolution | `:unresolved-global-ref` (with `:reason` `:unknown-key-id`, `:stale-registry-entry`, `:not-a-global-ref`, `:budget-exceeded`, `:remote-error`, …), `:stale-registry-entry`, `:budget-exceeded`, `:invalid-ref`, `:missing-embedding` |
| Identity / authority | `:unauthenticated`, `:unverified-request` (`:bad-signature`, `:replay`, `:stale-request`, `:principal-disabled`, `:unknown-principal`, `:transport-mismatch`, …), `:not-granted`, `:not-an-operator`, `:demiourgos-mismatch`, `:insufficient-trust`, `:imported-grant`, `:bad-grant` |
| Embedding / model | `:model-not-served`, `:model-not-pinned`, `:missing-embedding`, `:not-embeddable` (per-piece `skipped` entry) |
| Store / integrity | `:no-store-at-path`, `:registry-invalid`, `:stale-artifact`, `:unverifiable` / unverifiable piece, `:store-boot` (CLI boot wrapper), `:persist-failed` |
| Unknown / retired verb | `unknown tool: <name>` (text channel), `:retired-tool` (e.g. `kb_span` → `kb_transclude`) |
| Internal | `:internal-error` with `:detail` redacted; full message is printed to stderr only |

Transport/JSON-RPC errors are distinct from tool refusals: `-32700` parse error,
`-32600` invalid request (including a batch array), `-32601` method not found,
`-32603` internal error; HTTP status mapping is in §3.

### 1.4 Executed examples (MCP)

These calls were executed against a fresh temporary cosmos using a manual
persist mode and `KB_EMBED_ONNX=0`. The three topoi shown are deterministic for
the fixture payloads and authors.

```jsonc
// initialize
{"jsonrpc":"2.0","id":0,"method":"initialize",
 "params":{"protocolVersion":"2025-06-18"}}
// result (abridged)
{"jsonrpc":"2.0","id":0,"result":{
  "protocolVersion":"2025-06-18",
  "capabilities":{"tools":{}},
  "serverInfo":{"name":"knowledgebase","version":"0.1.0"}}}
```

`tools/list` returned **27** tools.

```jsonc
// admit two notes
{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"kb_admit",
 "arguments":{"piece":{"kind":"message","title":"Photosynthesis",
  "payload":"Photosynthesis converts sunlight into chemical energy inside the chloroplasts of green plants.",
  "demiourgos":{"name":"ada/scribe"}}}}}
// => {:topos "7a961fc9806eda80a4dbc019e32de24f3544370dcf7d33021f42da196cd164b2",
//     :piece {...}, :persisted true, :version 1}

{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"kb_admit",
 "arguments":{"piece":{"kind":"message","title":"Chlorophyll",
  "payload":"Chlorophyll absorbs light and stores energy as sugar.",
  "demiourgos":{"name":"ada/scribe"}}}}}
// => {:topos "4ebbec66554aadb1cfa7e691514aef557558fcf194df2b1e9ebf7dbce68b97ea", ...}

// link the two pieces
{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"kb_link",
 "arguments":{"from":"7a961fc9806eda80a4dbc019e32de24f3544370dcf7d33021f42da196cd164b2",
              "to":"4ebbec66554aadb1cfa7e691514aef557558fcf194df2b1e9ebf7dbce68b97ea"}}}
// => {:from "7a961f…", :to "4ebbec…", :persisted true, :version 3}

// compose a document
{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"kb_compose",
 "arguments":{"title":"Example document","demiourgos":"ada/scribe",
  "refs":["7a961fc9806eda80a4dbc019e32de24f3544370dcf7d33021f42da196cd164b2",
          "4ebbec66554aadb1cfa7e691514aef557558fcf194df2b1e9ebf7dbce68b97ea"]}}}
// => {:topos "ba009c397fd32b065f2983dfaba9ce569df635bcb726ca8575210bbccc4a837e",
//     :stable "ba009c…", :title "Example document", :edition false,
//     :idempotent false, :edition-of nil, :persisted true, :version 4}
```

Search, lookup and attribution:

```jsonc
{"jsonrpc":"2.0","id":6,"method":"tools/call","params":{"name":"kb_search",
 "arguments":{"query":"photosynthesis","mode":"lexical","limit":5}}}
// => [{:kind :message, :title "Photosynthesis",
//      :topos "7a961fc9806eda80a4dbc019e32de24f3544370dcf7d33021f42da196cd164b2",
//      :score 2.772588722239781,
//      :snippet "Photosynthesis Photosynthesis converts sunlight into chemica…"}]

{"jsonrpc":"2.0","id":7,"method":"tools/call","params":{"name":"kb_ask",
 "arguments":{"query":"photosynthesis","mode":"lexical","limit":5}}}
// => {:query "photosynthesis", :mode "lexical", :limit 5, :degraded false,
//     :hits [{:kind :message, :title "Photosynthesis", :topos "7a961f…",
//             :score 2.772588722239781, :snippet "…",
//             :citations [{:document "ba009c…", :origin "ba009c…",
//                          :title "Example document", :uri nil,
//                          :role :member, :participation 0}]}],
//     :attribution {:rebuilt true, :ms 0.81229, :documents 1, :members 2}}

{"jsonrpc":"2.0","id":8,"method":"tools/call","params":{"name":"kb_lookup",
 "arguments":{"by":"syntagma","title":"Example document","demiourgos":"ada/scribe"}}}
// => {:matches [{:topos "ba009c397fd32b065f2983dfaba9ce569df635bcb726ca8575210bbccc4a837e",
//                :kind :syntagma, :title "Example document"}]}
```

Transclusion, editions, and sharing:

```jsonc
{"jsonrpc":"2.0","id":19,"method":"tools/call","params":{"name":"kb_transclude",
 "arguments":{"source":"7a961fc9806eda80a4dbc019e32de24f3544370dcf7d33021f42da196cd164b2@0.13"}}}
// => {:source "7a961f…", :off 0, :len 13,
//     :methexis-topos "dcd7e48f56ea41068873bb0ffd7c66f4f48e1cfcfc2b7190f8f6bb286fb3aa45",
//     :persisted true, :version 6}

{"jsonrpc":"2.0","id":20,"method":"tools/call","params":{"name":"kb_spans",
 "arguments":{"topos":"7a961f…"}}}
// => {:topos "7a961f…", :spans [{:source "7a961f…", :off 0, :len 13,
//      :holders [], :holder-docs []}]}

{"jsonrpc":"2.0","id":21,"method":"tools/call","params":{"name":"kb_fork",
 "arguments":{"parent":"7a961f…",
  "piece":{"kind":"message","title":"Photosynthesis (v2)",
   "payload":"Photosynthesis converts sunlight into chemical energy inside chloroplasts.",
   "demiourgos":{"name":"ada/scribe"}}}}}
// => {:parent "7a961f…", :child "adcd2280dcb2b34cca30aea4277929ae13a55b9e4ff40353fc74662285d50907",
//     :alternatives ["adcd22…"], :persisted true, :version 7}

{"jsonrpc":"2.0","id":23,"method":"tools/call","params":{"name":"kb_ekdosis_lineage",
 "arguments":{"topos":"7a961f…"}}}
// => {:root "7a961f…", :current "7a961f…", :ancestors 0,
//     :leaves ["adcd22…"], :count 1, :ambiguous false}
```

Refusals:

```jsonc
// malformed address
{"jsonrpc":"2.0","id":31,"method":"tools/call","params":{"name":"kb_hyle_get",
 "arguments":{"topos":"not-a-topos"}}}
// isError true; {:status :error, :cause {:bad-topos "not-a-topos"}}

// well-formed but absent address
{"jsonrpc":"2.0","id":30,"method":"tools/call","params":{"name":"kb_hyle_get",
 "arguments":{"topos":"0000000000000000000000000000000000000000000000000000000000000000"}}}
// isError true; {:status :error, :cause {:not-found "0000…"}}

// bad numeric bound
{"jsonrpc":"2.0","id":32,"method":"tools/call","params":{"name":"kb_page","arguments":{"n":0}}}
// isError true; {:status :error, :cause {:bad-n 0}}
{"jsonrpc":"2.0","id":33,"method":"tools/call","params":{"name":"kb_search","arguments":{"query":"x","limit":0}}}
// isError true; {:status :error, :cause {:bad-limit 0}}

// retired verb
{"jsonrpc":"2.0","id":35,"method":"tools/call","params":{"name":"kb_span","arguments":{}}}
// isError true; {:status :error, :cause {:retired-tool {:name "kb_span",
//   :replaced-by "kb_transclude", :since "d7e7b18", :hint "…"}}}

// missing link target
{"jsonrpc":"2.0","id":36,"method":"tools/call","params":{"name":"kb_link",
 "arguments":{"from":"7a961f…","to":"1111…"}}}
// isError true; {:status :error, :cause {:missing-hyle "1111…"}, :version 8}

// out-of-range extent
{"jsonrpc":"2.0","id":37,"method":"tools/call","params":{"name":"kb_transclude",
 "arguments":{"source":"7a961f…@9999.5"}}}
// isError true; {:status :error, :cause {:bad-span {:source "7a961f…", :off 9999, :len 5}}, :version 8}

// unknown tool
{"jsonrpc":"2.0","id":34,"method":"tools/call","params":{"name":"kb_nonesuch","arguments":{}}}
// isError true; text channel: unknown tool: kb_nonesuch
```

---

## 2. `cosmos` CLI

`bin/cosmos` is a thin client over the same `knowledgebase.mcp/handle-line`
entry point; it boots one cosmos per invocation, verifies the store unless
`--no-verify`, and emits one document on stdout when `--edn` or `--json` is
given. Diagnostics go to stderr. It is the owner/operator surface and the
reference is the executable help (`cosmos --help`).

### 2.1 Global flags

`--cosmos PATH` (or `$KB_COSMOS`), `--edn`, `--json`, `--no-verify`,
`--profile VALUE` (or `$KB_CLI_PROFILE`), `--as PRINCIPAL`,
`--allow-loose-key-file`, `--help`. Unknown flags are usage errors.

### 2.2 Verbs

| Verb | Arguments | What it does |
|---|---|---|
| `verify` | — | Boot and re-derive every piece's address; exits 4 if the store is absent/invalid |
| `stats` | — | Cosmos report (`kb_stats`) |
| `generation` | — | Store commit generation (does not boot a cosmos) |
| `config show` | — | Public principals, koine registry keys/trust tiers, transport, and active profile (no key material) |
| `get <topos>` | positional address | One piece and its `:admitted-at` wrapper (`kb_hyle_get`) |
| `page` | `--n N`, `--after T`, `--order topos\|admitted` | Paginate (`kb_page`) |
| `cite <topos>` | positional address | Citation manifest (`kb_cite`) |
| `render <topos>` | `--depth N`, `--max-bytes N`, `--include-editions` | Bounded render (`kb_syntagma_render`) |
| `resolve <ref>` | `--materialize` | Resolve `kosmos:<key-id>:<topos>` through the koine registry (`kb_resolve`); report-only is a read, `--materialize` is a write |
| `init [dir]` | `--force`, `--no-register` | Mint a per-cosmos Ed25519 identity (`.kosmos/identity.edn`, mode 0600), create `cosmos.edn`, and register it in the user-global registry |
| `registry [list\|show\|remove\|set-url\|trust\|policy\|prune]` | see below | Manage the user-global registry (`KOSMOS_REGISTRY`, else `$XDG_CONFIG_HOME/kosmos/cosmoi.edn`, else `~/.config/kosmos/cosmoi.edn`) |
| `search <query>` | `--mode M`, `--limit N`, `--policy P`, `--model ID` | Raw search (`kb_search`) |
| `ask <question>` | `--mode M`, `--limit N`, `--model ID` | Ranked hits with attribution and the answering leg (`kb_ask`) |
| `persist` | — | Flush cosmos and derived sidecar as one barrier |
| `ingest` | `<format> <file>`, `--author <operator>/<agent>`, `--kind K`, `--dry-run` | Deterministic ingest for `pdf`, `epub`, `html`, `md`, `txt`; same bytes + filename/options + tool versions = same topoi; `--author` is required; `--dry-run` reports per-page added/removed/changed topoi and writes nothing; see [INGEST-NORMALIZATION.md](INGEST-NORMALIZATION.md) |
 | `ingest-dir` | `<dir>`, `--author <operator>/<agent>`, `--filter GLOB`, `--kind K`, `--dry-run` | Batch ingest; per-file rows, unsupported extensions are skipped-with-reason (exit 0), refusals exit 1; `--author` is required |
 | `theke export\|show\|diff\|admit` | see below | Portable self-verifying case of a closure; see [THEKE.md](THEKE.md). `export` reads a closure, `show` prints the pinax+verdict, `diff` is read-only, `admit` replays pieces and links through the admission guard (`--dry-run` writes nothing) |
 | `serve` | `--http`, `--port N`, `--host H`, `--token T` | Start the stdio or streamable-HTTP server |

Registry subcommands:

- no subcommand / `list` — list entries and mark missing paths;
- `show <key-id>` — one entry;
- `remove <key-id>` — drop the entry, never the store;
- `set-url <key-id> <url>` — convert a local entry to an F2c HTTP endpoint;
- `trust <key-id> link|untrusted` — cross-cosmos link-authoring trust tier;
- `policy <key-id> default|allow-all` — disclosure policy;
- `prune [--dry-run]` — remove entries whose store path is gone (existence, not
  verifiability).

### 2.3 Exit codes

| Code | Meaning |
|---|---|
| 0 | ok, including a degraded or zero-hit answer (flags ride the document) |
| 1 | operation failure/refusal that is not a gate or store failure (including a bad caller-supplied topos) |
| 2 | usage: bad/unknown flag, no verb, no cosmos, profile/key-file problem, `--as` without a profile, unknown verb, registry disabled for a registry verb |
| 3 | gate refusal: `:unauthenticated`, `:unverified-request`, `:not-granted`, `:not-an-operator`, `:demiourgos-mismatch` |
| 4 | store or integrity refusal: unverifiable/malformed store, corrupted address, missing registered store (`:no-store-at-path`), malformed registry (`:registry-invalid`), derived-data refusal |

A missing `--cosmos` path is **not** an error for most verbs: it is an empty
cosmos with exit 0 and a `NOTE: no store at …` on stderr. `verify` is the
exception and exits 4.

### 2.4 Executed examples (CLI)

Set up a fresh temporary cosmos:

```bash
export KOSMOS_REGISTRY=off KB_EMBED_ONNX=0
./bin/cosmos init "$DEMO" --no-register --edn
# {:key-id "<ed25519-cosmos-id>", :path "$DEMO/cosmos.edn", :registry nil,
#  :registered false, :created true, :public-key "ed25519:…",
#  :registration :no-register}
```

With the MCP fixture from §1.4 persisted (five pieces: two messages, one
syntagma, one methexis, one forked edition), the following were executed:

```text
$ ./bin/cosmos verify --cosmos "$DEMO/cosmos.edn"
OK — 5 piece(s) verified at their own addresses
# exit 0

$ ./bin/cosmos generation --cosmos "$DEMO/cosmos.edn" --edn
{:cosmos "$DEMO/cosmos.edn", :generation 8, :source "$DEMO/cosmos.edn.gen"}
# exit 0

$ ./bin/cosmos get 7a961fc9806eda80a4dbc019e32de24f3544370dcf7d33021f42da196cd164b2 --cosmos "$DEMO/cosmos.edn" --edn
{:piece {:kind :message, :title "Photosynthesis", :payload "Photosynthesis converts sunlight into chemical energy inside the chloroplasts of green plants.", :demiourgos {:name "ada/scribe"}}, :admitted-at "2026-12-23T13:02:21.780Z"}
# exit 0

$ ./bin/cosmos search photosynthesis --cosmos "$DEMO/cosmos.edn" --edn
{:query "photosynthesis", :leg :lexical, :hits [{:kind :message, :title "Photosynthesis", :topos "7a961fc9806eda80a4dbc019e32de24f3544370dcf7d33021f42da196cd164b2", :score 2.505525936990736, :snippet "Photosynthesis Photosynthesis converts sunlight into chemica…"} {:kind :message, :title "Photosynthesis (v2)", :topos "adcd2280dcb2b34cca30aea4277929ae13a55b9e4ff40353fc74662285d50907", :score 2.505525936990736, :snippet "Photosynthesis (v2) Photosynthesis converts sunlight into ch…"}]}
# exit 0

$ ./bin/cosmos ask photosynthesis --mode lexical --cosmos "$DEMO/cosmos.edn" --edn
{:query "photosynthesis", :leg :lexical, :mode "lexical", :hits [ … :citations [{:document "ba009c397fd32b065f2983dfaba9ce569df635bcb726ca8575210bbccc4a837e", …}] … ]}
# exit 0

$ ./bin/cosmos ingest --cosmos "$DEMO/cosmos.edn" html note.html --author ada/scribe --json
{"format":"html","title":"Note","book":"note","document-topos":"<64-hex>","block-count":2,"idempotent":false,…}
# exit 0

$ ./bin/cosmos ingest --cosmos "$DEMO/cosmos.edn" html note.html --author ada/scribe --dry-run --json
{"format":"html","changes?":false,"added-total":0,"removed-total":0,"pages":[{"page":1,"status":"unchanged",…}],…}
# exit 0

$ ./bin/cosmos theke export --cosmos "$DEMO/cosmos.edn" --root "<64-hex>" --closure 1 --out "$DEMO/case.theke.edn" --edn
{:theka "theka/1", :ekloge :closed, :closure 1, :pinax [{:topos "<64-hex>", :kind :message, :bytes 74}, …], :syndesmoi [], …}
# exit 0

$ ./bin/cosmos theke show --in "$DEMO/case.theke.edn" --edn
{:verification {:mismatched [], :unverifiable [], :ok? true, :digest-mismatch? false}, :count 1, …}
# exit 0

$ ./bin/cosmos theke diff --cosmos "$DEMO/cosmos.edn" --in "$DEMO/case.theke.edn" --json
{"new":[],"same":["<64-hex>"],"refused":[]}
# exit 0

$ ./bin/cosmos theke admit --cosmos "$DEMO/cosmos.edn" --in "$DEMO/case.theke.edn" --dry-run --edn
{:new [], :same ["<64-hex>"], :refused []}
# exit 0

$ ./bin/cosmos cite ba009c397fd32b065f2983dfaba9ce569df635bcb726ca8575210bbccc4a837e --cosmos "$DEMO/cosmos.edn" --edn
{:matches [{:position 0, :ref "7a961f…", :kind :message, :origin "7a961f…", :title "Photosynthesis", :demiourgos "ada/scribe", :edition {…}} {:position 1, :ref "4ebbec…", :kind :message, :origin "4ebbec…", :title "Chlorophyll", :demiourgos "ada/scribe"}]}
# exit 0
```

Error examples (executed):

```text
$ ./bin/cosmos get 0000000000000000000000000000000000000000000000000000000000000000 --cosmos "$DEMO/cosmos.edn" --edn
{:status :error, :cause {:not-found "0000000000000000000000000000000000000000000000000000000000000000"}}
kb_hyle_get refused: {:status :error, :cause {:not-found "000…"}}
# exit 1

$ ./bin/cosmos stats --badflag --cosmos "$DEMO/cosmos.edn"
bad-flag: {:flag "--badflag"}
# exit 2

$ ./bin/cosmos verify --cosmos /tmp/does-not-exist.edn
no-store-at-path: {:path "/tmp/does-not-exist.edn"}
# exit 4

$ ./bin/cosmos stats --cosmos /tmp/does-not-exist.edn --edn
NOTE: no store at /tmp/does-not-exist.edn — serving the empty cosmos (the state a new store is created from)
{…}
# exit 0
```

---

## 3. HTTP transport and F2c federation

### 3.1 Streamable HTTP MCP endpoint

`clojure -M -m knowledgebase.transport.http` (or `cosmos serve --http`) starts
the server. Without `KB_MUX=1` it serves one cosmos at **`/mcp`**; with
`KB_MUX=1` it serves one route per registry entry that has a `:path`, at
**`/kid/<key-id>/mcp`**. In mux mode the registry is read at startup and each
route builds its cosmos lazily on first request.

| Setting | Behavior |
|---|---|
| `KB_HTTP_HOST` | Bind interface; default `localhost`. A non-loopback bind is refused unless `KB_AUTH_TOKEN` is set |
| `KB_HTTP_PORT` | Port; default 8080 |
| `KB_AUTH_TOKEN` | Optional exact shared bearer token; every request must carry `Authorization: Bearer <token>`, otherwise 401. Never logged; no rotation or per-user identity |
| `KB_MAX_BODY_BYTES` | Request body cap; default 8 MiB; over-cap returns 413 |
| `KB_MUX=1` | Kid-routed endpoints at `/kid/<kid>/mcp` from the registry |

Conformance rules (MCP 2025-06-18 streamable HTTP):

| Behavior | Result |
|---|---|
| `initialize` | Negotiates protocol version; supported set is `2025-06-18` |
| `MCP-Protocol-Version` header | Unsupported value → 400, for any method; absent is accepted |
| `Origin` header | Absent allowed (curl/non-browser clients); present must be loopback or the addressed host:port, else 403 |
| POST body | Exactly one JSON-RPC message; batch array or non-object → 400 `-32600`; malformed JSON → 400 `-32700` |
| Responses | Request → 200 `application/json`; notification/response → 202 with no body; GET → `text/event-stream`; other methods → 405 |
| Oversize body | 413 with JSON-RPC `-32600` |
| Auth failure | 401 with JSON-RPC `-32001` |

Sessions (`Mcp-Session-Id`), resumability (`Last-Event-ID`), server-initiated
GET pushes, and batching are deliberately not implemented; all are optional in
the specification. There is no TLS in the adapter; put a reverse proxy or
tunnel in front of a non-loopback deployment.

**Auth posture**: the default bind is loopback and the default posture is
loopback-trust local (no token, no per-caller identity). A non-loopback bind is
refused unless `KB_AUTH_TOKEN` is configured. Identity for writes is the
separate principal/grant gate described in [MCP.md](MCP.md); `KB_AUTH_TOKEN` is
only a static transport gate, not a principal credential.

### 3.2 F2c URL federation entries

A koine registry maps a 64-hex CosmosId (`key-id`) to either a local store or a
remote MCP endpoint:

```clojure
{"<64-hex-key-id>" {:url "http://127.0.0.1:8080"      ; one of :path or :url
                    :policy :default                  ; :default | :allow-all
                    :trust :untrusted                 ; :untrusted | :link
                    :name "peer name"
                    :initialized "2026-12-23T00:00:00Z"}}
```

- **One of `:path` or `:url`** per entry; neither/both is invalid.
- `:url` must be `http`/`https`, have a host and no userinfo, and be loopback
  by default. A non-loopback URL requires a non-blank `KB_KOINE_ALLOW_URLS`
  environment value. The HTTP adapter appends `/mcp` to a base URL with an empty
  or `/` path; for a mux endpoint use the full `/kid/<key-id>/mcp` URL.
- `:policy` is disclosure: `:default` confirms existence and structure but
  withholds payloads; `:allow-all` fetches payloads.
- `:trust` is the separate link-authoring axis: `:link` permits cross-cosmos
  link authoring (`kb_link` with a global end); `:untrusted` refuses with
  `:insufficient-trust` regardless of policy.
- Registry resolution order is `KB_KOINE_EDN` > `$KOSMOS_REGISTRY` >
  `$XDG_CONFIG_HOME/kosmos/cosmoi.edn` > `~/.config/kosmos/cosmoi.edn` >
  empty. `KOSMOS_REGISTRY=off|false|no|0` disables the conventional fallback;
  an explicit `KB_KOINE_EDN` still wins.
- Global references use the full three-part form
  `kosmos:<key-id>:<topos>`, resolved through `kb_resolve` / `cosmos resolve`.
  Report-only is a read; `materialize: true` / `--materialize` is a write.

**Handler contract.** `knowledgebase.transport.koine/http-handler` implements
the same `CosmosHandler` protocol as the local-file handler over the MCP HTTP
endpoint: it calls `kb_hyle_get` for `exists?`/`fetch`, `kb_links_from` for
`links-from`, and derives `metadata` from the fetched piece (`:kind`,
`:demiourgos`, `:source`, `:sequence`, `:edition-of`). Remote tool errors keep
their typed `:cause`; a remote `:not-found` is treated as absence; HTTP
non-2xx and JSON-RPC errors surface as typed remote causes. The per-call timeout
is 15 seconds. `kb_resolve` enforces default budgets (`depth` 16, `fetches`
256, `bytes` 8 MiB, `wall-ms` 2 s, `handlers` 8); exhaustion refuses with
`:budget-exceeded` naming the budget and never truncates silently. Materializing
a window containing a `grant` piece is refused with `:imported-grant`.

### 3.3 Executed examples (HTTP + F2c)

Start a mux server over a registry entry for the source cosmos (the source
cosmos must be initialized and contain at least one piece; key IDs are random
per `init`, so the variables below are taken from the setup output):

```bash
KB_MUX=1 KOSMOS_REGISTRY="$SRC_REGISTRY" \
  KB_HTTP_PORT="$PORT" KB_HTTP_HOST=127.0.0.1 \
  clojure -M -m knowledgebase.transport.http
# knowledgebase MCP listening on http://127.0.0.1:18125 (mux: /kid/<kid>/mcp) · auth: disabled
```

```text
$ curl -sS -X POST "http://127.0.0.1:$PORT/kid/$SRC_KID/mcp" \
  -H 'Content-Type: application/json' -H 'Accept: application/json' \
  -d '{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"kb_hyle_get","arguments":{"topos":"<remote-topos>"}}}'
{"jsonrpc":"2.0","id":1,"result":{"content":[{"type":"text","text":"{:piece {:kind :message, :title \"Remote note\", :payload \"A remote note served over HTTP.\", :demiourgos {:name \"ada/scribe\"}}, :admitted-at \"…\"}"}],"isError":false,"structuredContent":{"piece":{"kind":"message",…}}},"}
# HTTP 200
```

Resolve and materialize through the same endpoint (target cosmos has
`KB_CAS=0`/no CAS layer so materialization persists eagerly; with `KB_CAS=1` or
`KB_WAL=1` it queues and requires a `kb_persist`/`cosmos persist` barrier):

```text
$ KB_KOINE_EDN='{"<src-kid>" {:url "http://127.0.0.1:$PORT/kid/<src-kid>/mcp" :policy :allow-all :trust :link}}' \
  ./bin/cosmos resolve "kosmos:<src-kid>:<remote-topos>" --cosmos "$TARGET/cosmos.edn" --edn
{:budgets {:depth 16, :fetches 256, :bytes 8388608, :wall-ms 2000, :handlers 8}, :ref "kosmos:<src-kid>:<remote-topos>", :mode :report-only, :requester "anonymous", :root "…", :refusals {}, :provenance {"<remote-topos>" {:from "<src-kid>", :policy :allow-all, :requester "anonymous", …}}, :pieces {"<remote-topos>" {:kind :message, :title "Remote note", :payload "A remote note served over HTTP.", :demiourgos {:name "ada/scribe"}}}, :stats {:fetches 1, :bytes 116, :handlers #{"<src-kid>"}}}
# exit 0

$ ./bin/cosmos resolve "kosmos:<src-kid>:<remote-topos>" --materialize --cosmos "$TARGET/cosmos.edn" --edn
# ... :mode :materialize ... :materialized {:admitted 1, :persisted true}
# exit 0

$ ./bin/cosmos verify --cosmos "$TARGET/cosmos.edn"
OK — 1 piece(s) verified at their own addresses
```

---

## 4. Store format

### 4.1 EDN cosmos file (`cosmos.edn`)

The EDN backend persists the whole cosmos value as one human-readable EDN map.
It is written atomically (temp file, `force`, `ATOMIC_MOVE`) and verified at
boot by recomputing every piece's content address (`verify-cosmos!`).

Top-level keys:

| Key | Meaning |
|---|---|
| `:hyle` | `{topos -> piece}` map; the content pieces |
| `:links-fwd` | `{topos -> #{outbound-topos}}` forward syndesmos index |
| `:links-back` | `{topos -> #{inbound-topos}}` backlink index (persisted; not derived) |
| `:by-author` | `{demiourgos-name -> [topos …]}` provenance index |
| `:koine` | per-piece remote origin provenance/refusals for materialized windows |
| `:authority` | delegation chain of granted writes, keyed by produced topos |
| `:admitted` | `{topos -> ISO-8601 instant}` server-assigned admission time (outside every digest; never backfilled) |
| `:spans` | derived `{source-topos -> #{span-topos}}` index, rebuilt from `:hyle` after restore (not persisted) |
| `:ekdosis-children` | derived inverse of each child's authored `:edition-of`, rebuilt by `normalize-cosmos` |

A piece is an EDN map with at least `:kind` (a keyword or registered string);
type-specific fields follow. Common fields:

```clojure
{:kind :message
 :title "Photosynthesis"
 :payload "Photosynthesis converts sunlight into chemical energy inside the chloroplasts of green plants."
 :demiourgos {:name "ada/scribe"}}
```

Other piece shapes include `:syntagma` (with `:sequence`), `:methexis`
(participation; whole-piece or extent `:source`/`:off`/`:len`), `:span`,
`:source` (provenance record), `:url`, `:adoption`, `:grant`, and relation
pieces (`:relation-type`, `:relation-assertion`). Pieces are immutable; a
correction is `kb_fork`/`kb_compose :edition_of`, never an overwrite.

The store directory also holds:

- `.kosmos/identity.edn` — per-cosmos Ed25519 private key, mode 0600;
- `.kosmos/identity.pub` — public key spec (`ed25519:<base64url>`);
- `cosmos.edn.gen` — commit generation counter (used by CAS/optimistic writes);
- `cosmos.edn.gen.lock` — lock for generation updates;
- optional `cosmos.edn.wal.edn` — write-ahead op log when `KB_WAL=1`;
- `cosmos.edn.noema.edn` — derived embedding/ANN sidecar (§4.2), never part
  of piece identity.

### 4.2 Sidecar (`<cosmos>.noema.edn`)

Derived data only; safe to delete (it will be rebuilt). Three shapes are read:

- **bare model map** (pre-envelope): `{model-id {topos [vector …]}}`;
- **format 2** envelope: `{:format 2 :vectors {model-id {topos vector}} :ann …}`;
- **format 3** envelope: `{:format 3 :ann … :model … :models …}` — vectors live
  in the durable vector tier (`KB_VECTOR_STORE` / default
  `~/.cache/kosmos/vectors`), so the sidecar carries only index metadata.

A present but unreadable sidecar is a typed refusal (`:index-unreadable`), not
a silent empty cache. Vectors and ANN graphs are derived; they are keyed by
pinned model identity and do not enter piece digests.

### 4.3 User-global registry (`~/.config/kosmos/cosmoi.edn`)

The registry is one EDN map from 64-hex CosmosId to an entry with exactly one
of `:path` or `:url`, plus `:policy` (`:default` or `:allow-all`), `:trust`
(`:untrusted` or `:link`), `:name`, `:initialized`, and optional `:serve`.

```clojure
{"<64-hex-key-id>"
 {:path "/abs/dir/cosmos.edn" :policy :default :trust :untrusted
  :name "example" :initialized "2026-12-23T00:00:00Z"}}
```

Registry reads are strict: an absent file reads as `{}`; a malformed file
throws `:registry-invalid` naming the path; a registered local `:path` that is
missing throws `:no-store-at-path` where a peer is actually consulted.

### 4.4 Executed example (store inspection)

After the fixture in §1.4, `cosmos verify` reported `OK — 5 piece(s) verified
at their own addresses`, and reading the EDN file yielded the top-level keys
`:hyle :links-fwd :links-back :by-author :spans :admitted :ekdosis-children`
(the fixture has 5 `:hyle` pieces and 1 link arc). The sidecar was a format-3
envelope when the durable vector tier was active; with no vector tier it is a
format-2 or bare-model file as described above.

---

## 5. Rot-check gate

Run after changing code, docs, or examples:

```bash
scripts/api_examples_check.sh
```

The script:

1. creates a fresh temporary cosmos with `cosmos init --no-register`;
2. drives the live MCP stdio server through initialize, `tools/list` (asserts
   27 tools), writes, reads, transclusion, editions, sharing and the refusal
   examples above, asserting the deterministic fixture topoi and response
   shapes;
3. runs the CLI examples and asserts their exit codes (0/1/2/4) and outputs;
4. starts a temporary `KB_MUX=1` HTTP server, calls a kid-routed endpoint over
   loopback, resolves and materializes a remote piece through F2c, and verifies
   the target store;
5. checks that every advertised MCP tool name, every CLI verb, and the key
   example outputs are present in this document.

It makes no changes to repository stores or the user-global registry; all
fixtures live under a temporary directory and are removed on exit.
