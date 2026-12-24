# KnowledgeBase — codebase orientation

_Moved out of `AGENTS.md` on 2026-10-18: the harness delivers at most 64 KB of workspace
instructions, so the long sections live here and `AGENTS.md` keeps the rules._

## Codebase orientation

All source lives under `src/clojure/knowledgebase/`:

- `knowledgebase.topos` — content-addressed identity: SHA-256 hex digest of
  `type|provenance|payload`; topoi are plain strings (natively EDN-serializable).
- `knowledgebase.ref` — canonical references: bare 64-hex topos = LOCAL;
  `kosmos:<key-id>:<topos>` = GLOBAL; spans `<ref>@<off>.<len>`. Pure grammar +
  canonicalization (F1).
- `knowledgebase.cosmos-id` — CosmosId = public-key fingerprint (SHA-256 over
  the algorithm-tagged canonical key encoding); `_kosmosid.<domain>` TXT
  record parse/validate (`v=kosmosid1; id; key=alg:base64url; rel; policy`).
  DNS fetch stays an edge adapter. Koine F1; F2 (resolver) next.
- `knowledgebase.cosmos` — pure-functional universe on persistent maps:
  hyle/syndesmoi/ekdoseis/methexis; incremental indexes (topos→hyle, link↔backlink, and the
  ekdosis INVERSE `:edition-children` — DERIVED from each child's authored `:edition-of`, rebuilt
  by `normalize-cosmos` rather than verified, `cosmos.clj:76-132`); pagination; batch admission.
  Fork cost is independent of universe size. `:hyle`
  is a `sorted-map`, so `hyle-page` resumes via O(log n) `subseq` — full-universe
  crawls are linear (docs/research/mcp-benchmarks.md). EDN round-trips lose
  sorted-map-ness; every disk-store restore calls `normalize-cosmos` to re-sort.
- `knowledgebase.syntagma` — native documents as ordered arrangements over shared hyle;
  stable addresses (title+maker); immutable edits; methexis-transparent rendering.
- **A syndesmos is an AUTHORED relation (the rule, restated 2026-10-16).** `c/link` writes a
  two-ended, published assertion — made by a linker, independent of the pieces it connects, and
  open to anyone, which is Nelson's original sense of it. A MECHANICAL CONSEQUENCE of composition
  is not authored, so it is not a syndesmos: an arrangement's `:sequence` carries containment
  INSIDE the content address precisely so that an edit mints a new edition rather than mutating,
  and containment's INVERSE is derived and deliberately unindexed — `docs/research/inclusion-design.md`
  §1 states the rule the cosmos already follows ("a relation is indexed in reverse when it is
  **authored as a two-ended assertion**"; `compose` stores the sequence and creates no links) and
  §6 gives the shape a derived index takes instead. For federation the consequence is already in
  `docs/research/koine-syndesmoi.md`: AUTHORED relations cross a Koine boundary, DERIVED ones do
  not. **Do not "promote" a derived relation to syndesmoi to make a read cheaper** — see the
  closed ruling in the `kb_ask` handoff entry. The full data-layer sort — the authorship rule, the
  three relations, and the audit with its two classified product defects — is
  `docs/research/document-content-relations.md` (committed `99fc98e`).
- `knowledgebase.inclusion` — the DERIVED inclusion index (PURE, ~157 lines): ONE O(hyle) pass
  producing `{ref {arrangement #{position}}}`, plus `{piece #{arrangement}}` for the authored
  source-record links and each arrangement's title/uri/origin. `identical?`-keyed on the cosmos
  value exactly as `:zetesis` is, invalidated by any write, held in SERVER STATE only — never
  inside a digest and never in the sidecar. It is the SHAPE `docs/research/inclusion-design.md`
  §6 prescribes, NOT a stopgap: the reverse relation is derived precisely because containment is
  not authored (above). Read by `kb_ask`'s citations; refused `:unsupported-mode` in
  `KB_ENFILADE=metadata`, whose spine carries no titles.
- `knowledgebase.dispatch` — open multimethods (`render`, `topos-of`) keyed on
  `(:kind piece)`; new datatypes plug in without touching core (proof datatype:
  `knowledgebase.types.url`; the first-class entity kinds `:person` and
  `:organization` register the same way in `knowledgebase.types.entity`, with
  EpicIntel's (type, normalized value) dedup key).
- `knowledgebase.store` — Apeiron SPI: UniverseStore protocol + conformance suite;
  snapshot/manifest/spine writes are genuinely atomic + forced via
  `knowledgebase.store.atomic/replace-file!` (temp → `FileChannel.force true` →
  `ATOMIC_MOVE`; previously the temp+rename idiom used `io/copy`, which truncated
  the target in place); the store also exposes the pure `verify-cosmos!`, the
  boot-boundary digest re-verifier. Backends: memory, `store.edn` (EDN file), `store.apothiki` (content-addressed blocks,
  CID/IPFS model), `store.sql` (JDBC, tested on SQLite; snapshot writes run in one
  transaction with JDBC batching — autocommit per-row inserts cost a disk sync each
  and were ~350× slower), `store.kubo` (Kubo RPC codec,
  roundtrip gated behind `KB_KUBO_RPC=1`).
- `knowledgebase.store.journal` — R4: the write-ahead ledger wrapped AROUND any
  Apeiron backend. Content addressing makes an op-log a complete durability story
  (pieces are immutable, mutations are deterministic functions on values), so the
  wrapper appends one EDN dem-op record per write beside the base artifact;
  snapshots stay legal whenever they happen and truncate the ledger through their
  generation. It knows nothing about demiourgia semantics — replay composition
  lives in the transport.
- `knowledgebase.store.vecstore` — E5: the FILE implementation behind the vector
  tier — content-addressed binary segments (raw little-endian fp64) under
  model-scoped directories (`<dir>/vecstore/<model-hash>/`); segments are
  append-only with torn-tail tolerance and the manifest is rewritten atomically
  on every append.
- `knowledgebase.store.vectier` — the E5-CENTRAL seam (`a6ad800`): the vector
  cache the server state holds as a VALUE, never a host path. Two
  implementations, one protocol — `memory-tier` (an atom; NOT durable, so
  `persist-sidecar!` keeps carrying the vectors for it) and `file-tier` (the
  `store.vecstore` directory above). Reads are ALWAYS restricted to the
  requested topoi, so a central tier cannot leak another cosmos's content into
  a search (D1). Root selection, adapter-side only: `KB_VECTOR_STORE` (a
  directory; the spelling `memory` selects the in-memory tier) >
  `$XDG_CACHE_HOME/kosmos/vectors` > `~/.cache/kosmos/vectors`, resolved by
  `vectier/default-root`; a boot given neither a root nor a tier gets the
  MEMORY tier, so a test or a bare server never writes into an operator's
  cache. When the tier is DURABLE the per-cosmos sidecar is FORMAT 3 and
  carries index metadata only (ANN graph, zetesis index, `:truncation`,
  `:model`/`:models`) — `store.session/persist-sidecar!` derives the format
  from `vectier/durable?` — while legacy bare-model and format-2 sidecars
  still read. A model pin change fills a new model directory: the old one is
  garbage, not corruption. **The container pins it:** `Dockerfile` and
  `deploy/k8s.yaml` set `KB_VECTOR_STORE=/data/vectors`, because the
  conventional root is EPHEMERAL in a container and a format-3 sidecar would
  otherwise come back from every restart with no vectors and refill (`975e7dc`).
  Its review arc: the append cursor and flush guard (`a41a4a1`), the
  present-but-changed barrier (`d1bc03c`), and the three review notes
  `docs/research/review-2026-10-18-vector-tier.md`.
- `knowledgebase.store.koine` — the F2b local-file koine registry (an ADAPTER namespace, under
  `store/` so I/O confinement holds): reads cosmos EDN files through the EDN backend and wraps each
  as an in-memory `koine/CosmosHandler`. Configured by `KB_KOINE_EDN` (an EDN map
  `{"<key-id>" {:path "cosmos.edn" :policy :default|:allow-all :trust :untrusted|:link}}`, inline
  or a path to an EDN file); malformed config THROWS at boot, and an absent/blank value FALLS BACK
  to the host registry — `$XDG_CONFIG_HOME/kosmos/cosmoi.edn` (else `~/.config/kosmos/cosmoi.edn`),
  `$KOSMOS_REGISTRY` overriding the path and `KOSMOS_REGISTRY=off` disabling it; precedence, schema
  and the stale-entry refusal are `docs/research/local-registry.md`. The two keys are ORTHOGONAL
  axes: `:policy` says what a peer may READ (disclosure), `:trust` says what a peer may ASK FOR —
  `:link` is the operator-declared grant that permits authoring a syndesmos whose end is in that
  peer's cosmos, and it is never implied by `:allow-all`.
  Network handlers are F2c, not built.
- `knowledgebase.store.registry` — the USER-GLOBAL cosmos registry (`9fb73f6`): ONE EDN map
  `{"<64-hex key-id>" {:path … :policy … :trust … :name … :initialized …}}` — the SAME
  path/policy/trust shape `KB_KOINE_EDN` takes, so it is the koine FALLBACK source (explicit
  configuration wins per key) and `cosmos init` writes it. Location: `KOSMOS_REGISTRY` when set
  (a path; the value `off` DISABLES the registry — no fallback consulted and management refuses),
  else `$XDG_CONFIG_HOME/kosmos/cosmoi.edn`, else `$HOME/.config/kosmos/cosmoi.edn`
  (`registry/resolve-path`). Reading is STRICT: an ABSENT file is the fresh-host state and reads
  as `{}`, while a PRESENT but unreadable/invalid file THROWS `:registry-invalid` naming the file —
  a misconfiguration never degrades silently into an empty registry. An ADAPTER namespace (I/O),
  under `store/` for that reason; `docs/research/local-registry.md` is the design of record.
- `knowledgebase.store.config` — the ONE reader for the repo's env-carried EDN
  config maps (the `KB_KOINE_EDN` idiom: inline EDN when the value starts with
  `{`, else a path to an EDN file). Under `store/` because reading a file is I/O.
  Three failures THROW at boot (unreadable path, invalid EDN, a non-map value);
  a misconfiguration never silently degrades into an empty config.
- `knowledgebase.store.principals` — the P1 principals config adapter:
  `KB_PRINCIPALS_EDN` → `{id → Prosopon}` via `store.config/read-config` and the
  PURE `identity/parse-principals` (it adds no rules of its own). Absent/blank
  yields `{}` = no verified principals = the loopback dev path; malformed
  configuration THROWS at boot (a bad key must fail boot, not the first write).
  Only PUBLIC keys belong here; the server only verifies.
- `knowledgebase.koine` — the F2a PURE core of cross-cosmos resolution (no I/O; handlers are the adapter seam): global refs `kosmos:<key-id>:<topos>`, the
  `CosmosHandler` protocol, policy predicates as data, the five budgets, and the window projection admitting fetched pieces at BARE topoi with a `:koine`
  side map (provenance/refusals/requester). It also carries the TRUST axis (`link-trust-tiers` `[:untrusted :link]`, `link-trusted?`/`check-link-trust`),
  orthogonal to disclosure, refusing `{:insufficient-trust {:peer … :required :link :held …}}`. **BOUNDARY (DECIDED 2026-10-18): federation is cosmoi on**
  **THIS host** — `KB_KOINE_EDN` registers them; a NETWORK peer waits on transport security (TLS, per-peer auth, rate limiting — `SECURITY.md`; not a
  slot), so a `CosmosHandler` is local-file or in-memory and transport is loopback-or-tunnel. **What would change it:** those three controls tested in
  this tree; the handler then becomes one more adapter behind this same seam.
  The pure resolver is unchanged by either state.
- `knowledgebase.koine.ranking` — the F2c2 PURE shard-side ranking ORACLE and cross-shard fusion (D1: no vector and no payload ever crosses a boundary; a
  shard returns only `{topos, rank, score?}`). Reuses `embedding`'s pinned-id / negotiation vocabulary; `RankingShard` is separate from `CosmosHandler`;
  fusion is reciprocal rank fusion (`Σ 1/(k+rank)`, k≈60, topos tie-break), not `merge-rank`. Typed refusals `:model-not-served`/`:model-not-pinned`/
  `:dimension-mismatch`/`:ranking-denied`/`:query-budget-exceeded` (the last is the F2d slot, only taken when a policy supplies `:budget`).
  **No surface calls it (as of 2026-10-18): a CORRECT ORACLE AWAITING A SURFACE — a decision, not an omission.** Its correctness is test-witnessed; its reach
  is zero: NOT wired to MCP, not to the CLI, and not to be wired until the BOUNDARY above admits a network peer. **What would change it:** the
  transport-security arc landing AND a transport shard existing behind it — the oracle then serves a `RankingShard` adapter with no change to this core;
  until then a resolved window is searched locally like any other hyle.
- `knowledgebase.facade` — pure agent request handler for READS (transport-free).
- `knowledgebase.demiourgia` — pure, validated WRITE ops (admit hyle, tie syndesmoi,
  compose syntagma, fork ekdosis, export subgraph); each returns the new cosmos value,
  nothing mutated in place; collisions/dangling refs are errors, never overwrites.
- `knowledgebase.zetesis` — lexical search: inverted index over all hyle payloads,
  multi-term AND (or `or`/`bm25` opt-in per call), tf-idf ranking with snippets. The
  namespace is pure and stateless; the INDEX is cached beside the cosmos, keyed on
  cosmos identity (R2) and persisted inside the sidecar envelope, so consecutive
  searches skip the O(n) rebuild and a restart wakes up warm.
- `knowledgebase.noema` — semantic retrieval as pure vectors: cosine similarity,
  merge-rank fusion of lexical+semantic scores, neighbor queries. Embeddings are DERIVED
  DATA outside piece digests: cached in a sidecar file (`<cosmos.edn>.noema.edn`) keyed
  by model id ({topos vector} per model), so digests never change and structure vs
  retrieval stay strictly separated. Semantic results are suggestions only — they NEVER
  create links; hybrid hits expose component scores for auditability; degraded-hybrid is
  always flagged.
- `knowledgebase.noema.hnsw` — deterministic pure-data HNSW over the vector cache
  (roadmap R1): sub-linear candidate discovery with EXACT rescoring (scores equal brute
  force), hash-derived levels (reproducible builds), Algorithm-4 diversity selection +
  keepPrunedConnections + hnswlib-style prune-only-on-overflow linking, and a final BFS
  repair pass guaranteeing layer-0 reachability. APPEND-ONLY membership: changed vector
  values force a full rebuild; additions are incremental. Persisted INSIDE the sidecar
  envelope: a DURABLE vector tier writes **format 3** (index metadata only —
  `:ann`, `:zetesis`, `:truncation`, `:model`) because the vectors live in the tier,
  while the in-memory tier writes **format 2** with `:vectors`; R2 added the lexical
  index, and legacy bare-model files and envelopes without it still read. MCP
  semantic/hybrid/similar use it automatically via `ensure-ann!` (identity-keyed,
  incremental); graph extension NEVER writes the sidecar — durability rides fill batches
  and `kb_persist` (which now flushes cosmos AND sidecar as one barrier, even
  session-only). Bind `mcp/*ann-enabled*` false to A/B against the linear path.
  Measured on real x1 cache (6,337×768): recall@10 mean 99.6% self-query at default
  ef=64 (100% at ef≥256) vs exact brute force; self-query p50 37 ms vs 212 ms linear
  (~5.7x), both gaps widening super-linearly with universe size. History note: the
  first implementation shipped recall ~70-80% on real data — clustered-data and
  reachability contracts exposed missing back-edges/fragmentation before any
  performance claims were trusted.
- `knowledgebase.noema.vecblocks` — E5: the PURE binary layout for embedding
  vector segments (a 64-byte segment header; slot `i` at offset `i*dim*8`, each
  slot `dim` little-endian fp64). Encode/decode round-trips exact IEEE-754 bits;
  no I/O here — `store.vecstore` owns the files, this namespace owns the
  arithmetic and the encoding, deterministically.
- `knowledgebase.embedding` — the F2c1 embedding-backend SPI (PURE contract: no
  I/O, no dependency). `EmbeddingBackend` advertises `{pinned-id capability}` and
  embeds under a pinned id; `pinned-id` = `<name>@<sha256(canonical string)>`
  through the same `topos/of` family as a piece, where the canonical string
  commits to EVERYTHING that determines a vector — **runtime**, weights,
  tokenizer, pooling, normalisation, token budget, dimension, instruction
  prefixes — because the measured cross-runtime gap on identical weights is
  ~0.09 cosine (docs/research/embedding-backends.md §8.1). A bare legacy name
  normalises to an inert `<name>@unpinned`; changing any component yields a NEW
  key, so stale vectors are not found rather than silently wrong. `token-budget`
  refuses an absent explicit budget with `:token-budget-not-pinned` (the
  measured truncation trap). `negotiate` accepts one id or an ordered candidate
  list and refuses `:model-not-served` / `:model-not-pinned`, never a silent
  fallback. Implemented by `transport.noema-client` (Ollama) and `transport.ort`
  (the bundled in-process ONNX backend), and wired into the MCP state as
  `[:noema :embedding]`.
- `knowledgebase.transport.ort` — the BUNDLED in-process embedding backend: ONNX
  Runtime 1.30.0 (a fourth runtime dependency) + a pure-Clojure WordPiece
  tokenizer, selected by `KB_EMBED_ONNX_MODEL_DIR` (a local directory: weights +
  `vocab.txt`, optional `config.json` and an `embedding.edn` policy — no network,
  no download, no system install). Model-agnostic graph I/O and pooling: the
  RECOMMENDED bundled default is `bge-small-en-v1.5` int8 (384 dims, CLS pooling,
  512-token ceiling) and `mxbai-embed-xsmall-v1` int8 stays SUPPORTED (mean
  pooling, 128-token budget); a directory with no `embedding.edn` gets the
  mxbai-preserving defaults, so an existing mxbai directory needs no new members.
  Refuses a missing dir / digest mismatch / absent token budget / undeclared
  graph I/O loudly. Ground truth (BEIR qrels, §10 of the research note):
  bge-384 int8 nDCG@10 0.7117 scifact / 0.3422 nfcorpus vs mxbai-384 int8
  0.6513 / 0.3227 — the maintainer DECIDED bge (2026-10-07); its one regression
  against mxbai is CONTEXT (bge's 512-token ceiling vs mxbai's 4096-token model
  context; the repo's mxbai budget pins 128), which the BEIR queries do not
  exercise. **DEFAULT since 2026-10-16 (`9aa5ad8`):** the model directory resolves
  in the order explicit `KB_EMBED_ONNX_MODEL_DIR` > the provisioner's conventional
  cache (`$KB_EMBED_MODEL_CACHE`, else `<user.home>/.cache/kb-embed-models`, then
  `bge-small-en-v1.5-int8`) WHEN IT EXISTS > nil — so semantic search works with NO
  env vars once the cache is provisioned, and the backend also becomes the SESSION
  default (`[:noema :model]` = the pinned id); `KB_EMBED_ONNX=0` (also
  `false`/`no`/`off`) opts out, and an explicit dir wins over the opt-out. The root
  is resolved under the PROCESS USER's home (the JVM's `user.home`), which need not
  be the operator's — a daemon or service account that never ran the provisioner
  falls back to Ollama-only SILENTLY, and `KB_EMBED_MODEL_CACHE` is the remedy
  (`transport/ort.clj`'s `resolve-model-dir`; `docs/MCP.md` §"Upgrading a
  deployment that already had a vector cache").

  **UPGRADE NOTE (2026-10-16) — the default switch re-keys the vector cache.** On
  any deployment that already has a provisioned cache, the resolved model changes
  SILENTLY: the vector cache re-keys to the bundled pin, the OLD VECTORS ARE NOT
  REUSED (`covered 3,449 → 0`), and because the vectors come from a DIFFERENT model
  the RANKINGS CHANGE with no error anywhere (`9024054`; 79 s measured for the fill
  plus the one-time ANN build over a full 3.4k-piece cache). Warm deliberately:
  `kb_embed` to `remaining 0`, ONE query, then `kb_persist` — the ANN graph is
  persisted only by `kb_persist` or the next fill batch, NEVER by a query, so a
  fresh fill still needs the persist. `KB_EMBED_ONNX=0` restores the Ollama-only
  behaviour. Operator-facing version: `docs/MCP.md` §"Upgrading a deployment that
  already had a vector cache" (`:381`).
- `knowledgebase.embedding.wordpiece` — the PURE WordPiece tokenizer behind the
  bundled backend (BERT-style greedy longest-match + `##` continuations, the
  `tokenizer.json` normalisation/pre-tokenisation scope, and the model's declared
  token budget); matches the reference implementations and pins that a model's
  missing token budget silently truncates.
- Provision the bundled backend OUTSIDE the tree with `scripts/kb_embed_provision.clj`
  (fetch + sha256-verify into `~/.cache/kb-embed-models/`), then point
  `KB_EMBED_ONNX_MODEL_DIR` at it; the recorded URLs/digests/pinned ids and the live
  transcripts are in `docs/embedding-provisioning.md` (`fad0a5d`). No weights are
  committed — nothing but the provisioner and that doc.
- `knowledgebase.identity` — the IDENTITY core (PURE; no I/O, no clock, no
  dependency beyond the JDK): `Prosopon` (an authenticated principal — operator,
  or an agent carrying a required `:on-behalf-of` and `:autonomy`), a byte-exact
  `|`-separated canonical REQUEST encoding, and a JDK Ed25519 (SunEC) possession
  proof (`sign-request`/`verify-request` with typed refusals, replay protection
  via a caller-owned nonce set and window). **P0 landed at `1cbc6c0` (pure core);
  P1 landed at `67476c6` (wired):** the MCP surface gates every MUTATING call on
  a verified Prosopon once principals are configured (`KB_PRINCIPALS_EDN`), the
  `initialize` `"requester"` field is GONE (a declared requester grants nothing),
  and `:on-behalf-of` rides the Koine provenance. With no principals configured
  the loopback dev path is byte-identical. See `docs/research/identity-model.md`.
- `knowledgebase.grant` — the P2 GRANT policy core (PURE; requires only
  `clojure.string` + `knowledgebase.cosmos`): a grant is an ordinary PIECE of kind
  `:grant` (`{:grantee <id> :target "local" :verbs ["read" "write"]}`), parsed in
  both the wire and the EDN spelling and validated BEFORE it lands. An in-force
  grant is a LINEAGE LEAF, so revocation is a superseding `kb_fork` (with
  `"verbs": []` the deliberate full withdrawal), never a flag. Verbs are
  `:read`/`:write`, and the axis is `mcp/mutating-call?` itself. `check` answers
  `:ok` or the self-describing `{:not-granted {:op :needs :requester
  :on-behalf-of :target :held :required}}` — deliberately NOT the peer-tier link
  gate's `:insufficient-trust`. Grants are OPERATOR-LOCAL records, not credentials
  (see the 2026-10-15 handoff).
- `knowledgebase.dokimasia` — the EVALUATION layer (PURE; see docs/GLOSSARY.md):
  standard IR metrics (graded-gain nDCG@k, recall@k, precision@k with the
  trec_eval fixed denominator, MRR@k) plus `evaluate`, which reports PER-QUERY
  scores beside the mean and SKIPS queries with no positive judgment rather than
  scoring them 0; and pure BEIR loaders (`corpus.jsonl`/`queries.jsonl`/qrels
  TSV), strings in and plain maps out, a malformed line raising a structured
  error. `scripts/dokimasia_beir.clj` is the driver (the only I/O): download +
  sha256, ingest through Anagnosis, fill vectors, drive the MCP surface, score.
  This is how retrieval QUALITY is measured now (baseline in the 2026-10-06
  handoff).
- `knowledgebase.anagnosis` — the INGESTION layer (PURE; see docs/GLOSSARY.md):
  `read-document` (sniffed `:bytes` or pre-extracted `:text` + `:format`) into a
  normalized BLOCK document, and `ingest` mapping that into a cosmos — each block
  admitted at its own `dispatch/topos-of` address as a `:block` piece, the
  document composed as a SYNTAGMA at `syntagma/syntagma-topos(title, maker)` via
  `demiourgia/compose-syntagma`, plus one content-addressed `:source` record
  (uri/format/license/retrieved-at/extractor) linked bidirectionally to the
  document's stable origin. Formats are ADAPTERS behind `anagnosis.spi`
  (`DocumentFormat` protocol + keyword registry + extension/magic-byte sniffing);
  built-ins live in `anagnosis.formats.{markdown,text,html,docx,pdf}` and a new
  format is a namespace + one registration. `scripts/anagnosis_ingest.clj` is the
  driver and the ONLY I/O (walking inputs, reading bytes, invoking the PDF
  extractor, loading/saving the store); PDF raw bytes are a typed in-core refusal
  and pre-extracted text is normalized in-core.
- `knowledgebase.mcp` — Model Context Protocol stdio server, **27 tools** (R5 added
  `kb_lookup`, the deterministic name→address binder; R6 added `kb_cite`, the citation-
  manifest emitter; span work added `kb_spans` — and `kb_span`, RETIRED 2026-10-16 by the
  address/relation ruling (`d7e7b18`: an extent is an ADDRESS, not a piece, so `kb_transclude`
  is the one write verb over a span `<topos>@off.len` OR a whole piece); S2 added
  `kb_ekdosis_lineage`, the lineage/drift read, and `kb_adopt_latest`, the recorded re-pin
  write; F2b added `kb_resolve`, the cross-cosmos window resolver; `kb_ask` added the
  attributed ask — 28 at `94f7c4d`, **27 since the collapse**, 19 reads / **8** writes,
  `docs/MCP.md` §"Reads (19)" / §"Writes (8)"): reads include
  `kb_syntagma_render`, `kb_stats` (cheap universe counts), `kb_spans` (the extents of a
  source that are QUOTED, with the arrangements holding them — the relation's derived
  inverse), `kb_ekdosis_lineage` (root/ancestors/leaves/ambiguous for a
  topos), the address/link reads (`kb_hyle_get`, `kb_links_from`/`kb_links_backlinks`,
  `kb_by_author`, `kb_ekdosis_alternatives`, `kb_methexis_resolve`, `kb_page`,
  `kb_lookup` — the deterministic name→address binder, `kb_cite` — citation manifests),
  plus `kb_search`
  (modes `lexical` | `semantic` | `hybrid`; semantic/hybrid need an embedding backend —
  hybrid degrades to flagged lexical without one), `kb_similar` (suggestions only, no link
  mutation); writes route through demiourgia (`kb_admit`, `kb_link`,
  `kb_compose`, `kb_fork`, `kb_unlink` — structural correction, `kb_adopt_latest` — the
  recorded re-pin, `kb_transclude` — true
  methexis authoring over an extent or the whole piece, `kb_share` requires a root or
  explicit `all: true`).
  `kb_link`/`kb_transclude` accept whole-piece topoi or `<topos>@off.len` span
  addresses. Writes accept `"defer": true` to skip the per-write flush (durability via `kb_persist`). `KB_CAS=1` wraps the backing store with a generation CAS layer so concurrent server processes cannot both commit a stale snapshot (stale writes refuse with `{:conflict {:expected N :actual M}}`; generation lives natively in SQL (`apothiki_meta`) and Apothiki (`generation.edn`), with a sidecar file fallback for EDN; non-WAL CAS stores force eager, and with `KB_WAL=1` the ledger append itself is CAS-checked under a cross-process file lock). The server-state ref holds
  `{:cosmos <cosmos> :noema {...} :koine {:registry {...} :requester ...} :store <UniverseStore or nil>}` — anyone scripting
  against `handle-line`/`rpc-handle` must pass this state-map shape, not a bare cosmos.
  The backing store is selected from the KB_COSMOS shape (*.edn -> EDN,
  *.db -> SQL/SQLite, directory -> Apothiki) or forced via KB_BACKEND
  (edn|sql|apothiki) — same store backs both reads and persistence.
  When `:store` is set (KB_COSMOS given) writes persist: KB_PERSIST_MODE selects
  eager (default, sync flush per write, `:persisted true`) | debounced (writes
  return `:persisted false`, background drain flushes within
  KB_PERSIST_DEBOUNCE_MS, default 2000) | manual (kb_persist only).
  Response caps: kb_page n default 20, capped at 200 (pass include_payloads=false for a
  headers-only crawl — topos/kind/title only, ~10x cheaper), kb_by_author default window
  200 (capped at 10 000). Every bounded numeric the shared validator covers is VALIDATED
  (`30424a0`): an integer or numeric string, capped above its bound, and a non-numeric / zero /
  negative / fractional value refuses `{:bad-<field> <value>}` instead of answering an empty
  page; `kb_search`'s `limit` refuses `{:bad-limit}` in the facade (`060abec`), and `kb_embed`'s
  answers the same shape since `91d87fb`. The one measured GAP was `kb_similar`'s
  `limit`/`threshold`, **CLOSED at `a229c80`** (the branch reuses `search-limit` for `:limit` and
  adds `similar-threshold` for `:threshold` — `docs/MCP.md` Conventions).
  The ref also caches the zetesis index under `:zetesis` keyed on cosmos
  identity (`identical?`): consecutive searches skip the O(n) rebuild (~350×
  faster warm at 7k hyle); writes invalidate it automatically, and R2 persists
  the cache inside the sidecar envelope so restarts wake up warm (first search
  after boot 808 ms → 1 ms at 11.3k hyle; an index rides a barrier ONLY when it
  matches the current cosmos, identity-checked; n-docs validation at seed is
  sound because pieces are immutable). Vector fills
  are budgeted (`mcp/*max-fill-per-call*`, default 250) so a cold corpus
  never blocks one request; partial coverage is flagged `:indexing` and
  `kb_embed {limit}` is the explicit warmup. At boot the restored bytes are
  verified against their addresses (`store/verify-cosmos!`), and exception
  messages are scrubbed of absolute paths/backend URLs before they reach a
  caller (full detail on stderr).
- `transport.http/-main` — streamable-HTTP MCP endpoint with SSE GET for hosted agents;
  wires the SAME env vars as stdio (`KB_COSMOS`, `KB_OLLAMA_URL`, `KB_EMBED_MODEL`,
  plus `KB_HTTP_PORT`, default 8080, `KB_MAX_BODY_BYTES`, default 8388608 = 8 MiB
  (over-cap requests get HTTP 413), `KB_HTTP_HOST` (bind interface, default
  `localhost`) and `KB_AUTH_TOKEN` (optional static Bearer token)) via
  `mcp/build-state` — semantic search works over HTTP too.
- `knowledgebase.transport.auth` — the access-control adapter shared by BOTH HTTP
  adapters: `loopback-host?` (localhost / 127.x / `::1`), constant-time `authorized?`
  (`MessageDigest/isEqual`, exact `Bearer <token>`; a nil/blank configured token disables
  auth), and `assert-bind-allowed!`, which refuses a non-loopback bind without a token.
  Wired to `KB_AUTH_TOKEN` / `KB_HTTP_HOST`; a missing/wrong header is refused 401 before
  any parsing or state change. Honest limits of THIS control: one shared static secret with
  no per-user identity of its own (per-principal identity comes from the P1 signed-request
  layer — the token is the door, the signature is the identity), no TLS, no rate limiting, no
  rotation/revocation (see `SECURITY.md`).
- `knowledgebase.authority` — the SURFACE-NEUTRAL enforcement core (NEW, PURE, no I/O;
  `4a4befe`): the signed-request envelope, the nonce window, the verb axis, the actor
  derivation, and the authority/minting/author decisions, all taking grants/actor/seen/window/
  transport as VALUES and returning PLAIN causes. `mcp.clj` keeps only the adapters that read
  what the core cannot (the state-ref, the served grants out of the artifact, the fork parent)
  and wraps a refusal back into MCP framing, so the framed shape is BYTE-IDENTICAL — that is why
  a second surface (the CLI) could be added without a second gate.
- `knowledgebase.store.session` — the durability discipline as ONE adapter (NEW; `499ec1d`):
  `persist-sidecar!`, `refresh-artifact!`, `persist-cosmos!`, `flush-pending!`, the debounced
  flusher, `write-subjects`/`ledger-row`/`materialize-subjects`/`replay-row`, `durable-cosmos`,
  plus the two plain entry points a second surface uses — `apply-write!` (if-match → CAS/WAL/
  snapshot → authority filing → metadata promotion; `:op` is the DEMIOURGIA op, not the tool
  name) and `barrier!` (the cosmos+sidecar one act). `mcp.clj` keeps only `write-response`,
  `plain-response` and the four names `transport.http`/`-main` already call.
- `knowledgebase.transport.cosmoscli` — **THE `cosmos` CLI, SHIPPED** (`1a204d7`, suite
  813/4,241 from a clean archive; launcher `bin/cosmos`, alias `:cosmoscli` in `deps.edn:42`):
  the owner's surface. ONE boot per invocation through `mcp/build-state`; **every tool call goes
  through `mcp/handle-line`** — the same entry point the MCP server and the HTTP adapter use,
  signed with the profile's key whenever one is configured, so the owner goes THROUGH the gate
  with **no operator short-circuit** (the call path is DECIDED, `d0a5fe5`). Verbs: `verify`, `stats`,
  `generation`, `config show`, `get`, `page`, `cite`, `render`, `search`, `ask`, `resolve`, `persist`,
  `init [dir] [--force] [--no-register]` — mint the per-cosmos Ed25519 identity
  (`.kosmos/identity.edn`, mode 600), create the EDN store, and register it in the user-global
  registry (`registration :no-register` or `:registry-disabled`; both leave the registry untouched
  and report that THIS RUN registered nothing — never a claim about the cosmos's state, which an
  earlier run may have set: an idempotent re-run of an already-registered cosmos printed
  "UNREGISTERED" until `1b218a2` made it run-scoped) — `registry list|show|remove|trust|policy|prune [--dry-run]`
  (`prune` drops entries whose store path is GONE; `docs/research/local-registry.md`, `9fb73f6`,
  `ed2ee21`), `serve`. `--edn`/`--json` put ONE document on stdout with diagnostics on stderr.
  **Exit codes 0/1/2/3/4 make a gate refusal distinguishable from a failure** and a degraded
  answer exits 0; the 1-vs-4 boundary is a real distinction, not a label: a caller's BAD TOPOS
  is an operation failure (exit 1, a tool-refusal PAYLOAD), while exit 4 is the STORE class
  (unverifiable/malformed store, corrupted stored address, derived-data refusal) raised from an
  exception — only the five GATE causes make exit 3 (`ef2a260`). `ask` picks semantic iff a
  bundled model is advertised, else lexical, and always reports the leg; on zero lexical hits it
  prints the documented per-term diagnostic plus the semantic suggestion. `serve` REPLACES the
  process (a child, inherited IO, the child's exit status adopted). `--no-verify` skips the boot
  verification and prints the count and the reason on stderr (`mcp/build-state` gained
  `{:verify false}` and records `:verify-skipped`). The `cosmos` skill documents the
  IMPLEMENTATION and is checked against the CLI's own registries (`c94f437`).
- `knowledgebase.store.operator-key` — the CLI's OWN key file adapter (PKCS#8 raw or PEM,
  Ed25519/Ed448): it refuses a group/world-READABLE file and a group/world-WRITABLE containing
  DIRECTORY, NAMING THE MODE IT SAW, and `--allow-loose-key-file` is the explicit escape; the
  profile is read through `store.config/read-config` (`1a204d7`).
- Server-state env vars (read by `mcp/build-state`, shared by stdio and HTTP):
  `KB_KOINE_EDN` (the F2b local-file registry, whose fallback is the HOST registry —
  `$KOSMOS_REGISTRY` (a path; `off` disables) > `$XDG_CONFIG_HOME/kosmos/cosmoi.edn` >
  `~/.config/kosmos/cosmoi.edn` > `{}`, `knowledgebase.store.registry`;
  `docs/research/local-registry.md`), `KB_PRINCIPALS_EDN` (the P1
  principals the MCP surface will trust — an EDN map, inline or a path to an EDN
  file, in the same value grammar as `KB_KOINE_EDN`; absent/blank = no verified
  principals = the loopback dev path), `KB_EMBED_DIGEST` /
  `KB_EMBED_DIM` (pin the Ollama model's manifest digest and dimension for the
  F2c1 embedding registry) — alongside the longer-standing `KB_COSMOS` /
  `KB_BACKEND` / `KB_PERSIST_MODE` / `KB_PERSIST_DEBOUNCE_MS` / `KB_WAL` /
  `KB_WAL_MAX_OPS` / `KB_CAS` / `KB_ENFILADE` / `KB_VECTOR_STORE` (the
  `store.vectier` root; `memory` = the in-memory tier) / `KB_EMBED_INTERVAL_MS` /
  `KB_OLLAMA_URL` / `KB_EMBED_MODEL`. The BUNDLED ONNX backend is the DEFAULT since
  2026-10-16 (`9aa5ad8`): `KB_EMBED_ONNX_MODEL_DIR` names its directory explicitly,
  and when it is UNSET the conventional cache is used IF IT EXISTS
  (`KB_EMBED_MODEL_CACHE`, else the PROCESS USER's `~/.cache/kb-embed-models`, then
  `bge-small-en-v1.5-int8`) — only with nothing provisioned and nothing set does the
  registry stay exactly as before (Ollama alone). `KB_EMBED_ONNX=0` (also
  `false`/`no`/`off`) opts out of the conventional default; an explicit dir wins over
  the opt-out. Its per-model overrides are `KB_EMBED_ONNX_NAME`,
  `KB_EMBED_ONNX_MAX_TOKENS`, `KB_EMBED_ONNX_WEIGHTS_FILE` /
  `KB_EMBED_ONNX_WEIGHTS_SHA256`, `KB_EMBED_ONNX_VOCAB_FILE` /
  `KB_EMBED_ONNX_VOCAB_SHA256`, the graph I/O names
  `KB_EMBED_ONNX_INPUT_IDS`/`_ATTENTION_MASK`/`_TOKEN_TYPE_IDS`/`_OUTPUT`, and
  the external-data pair `KB_EMBED_ONNX_EXTERNAL_DATA_FILE` /
  `KB_EMBED_ONNX_EXTERNAL_DATA_SHA256` (`transport/ort.clj`'s `env-vars` map). Without a
  digest the Ollama backend advertises the inert `<name>@unpinned` key (no
  network at boot); `discover-ollama-backend` pins it explicitly.
- `scripts/rekey_legacy_tiers.clj` (not on the classpath) — one-shot, idempotent
  re-keying of the legacy scale tiers after the payload-recipe change; recomputes old and
  new addresses from piece content and remaps every reference site. See the
  "Handoff — 2026-10-04 (hardening pass)" section for the tier status.
- `knowledgebase.bench` — scale harness.
- `docs/report/` holds the manager-facing overview — `knowledgebase-overview.pdf` with its
  HTML source — and the build evidence behind its figures under `docs/report/build/`
  (`captures.json`/`captures.md`: raw MCP session transcripts with timings; `numbers.md`:
  verified-numbers table and doc-vs-artifact checks).
- `docs/diagrams/` holds the committed source-backed runtime architecture map
  (`knowledgebase-architecture.html`, an interactive standalone file needing no install)
  with its typed source and a provenance note. It is AUTHORED from source — every node
  cites the file that evidences it — and it is the committed diagram artifact; this is
  distinct from **graphify**, which maintains the derived knowledge graph under
  `graphify-out/` via `graphify update .`.
- Tests live in `test/` and run with cognitect test-runner; `architecture_test.clj`
  enforces no-Java, I/O confinement to store/facade/transport prefixes, and acyclic
  namespace requires.
- **Security posture** (ISO/IEC 27002:2022 control assessment: implied trust model,
  evidence-tagged gaps, ranked risks, remediation backlog): 
  `docs/research/iso27002-assessment.md`.
- Koine direction (multi-cosmos addressing, cross-universe methexis, access
  policies): `docs/research/federation-sketch.md`.
- **Nomenclature**: repo-specific concepts use Greek names per `docs/GLOSSARY.md`
  (Cosmos, Topos, Hyle, Syndesmos, Methexis, Ekdosis, Demiourgos, Syntagma, Arkhe,
  Apeiron, Metabasis, Apothiki). Generic verbs stay English; new code adopts the
  glossary immediately.
