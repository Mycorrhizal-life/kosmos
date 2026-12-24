# MCP reference — the 27 tools

*Complete agent-facing catalog of the Model Context Protocol surface.* Grants (`P2`) added **no tool and no argument**: a grant is an ordinary piece, so that count stayed 27; **`kb_ask` (one call, ranked hits with attribution) made it 28**; **the address/relation ruling (2026-10-16) retired `kb_span` and took it back to 27** — an extent is an ADDRESS, not a piece, so there is nothing for a span-minting verb to mint, and `kb_transclude` is the one write verb over a span or a whole piece. Every tool maps
to a facade op; semantics are transport-identical between stdio
(`clojure -M:mcp`) and streamable HTTP (`transport.http`). Concepts in [GLOSSARY](GLOSSARY.md);
architecture behind them in [ARCHITECTURE.md](ARCHITECTURE.md).

---

## Conventions

- Transport is JSON-RPC 2.0 over one-object-per-line stdio, or streamable-HTTP+SSE.
  Methods: `initialize`, `ping`, `tools/list`, `tools/call`.
- Every `tools/call` result carries a pr-str EDN text channel **and** a native JSON
  `structuredContent` (keywords stringified, arrays wrapped `{"result": [...]}`;
  payloads >4 MB skip the derivation).
- All topoi are content addresses (SHA-256 hex); pieces resolve exactly or error.
- **Writes** accept `"defer": true` (skip the per-write flush; durability via `kb_persist`)
  and `"if-match": N` (optimistic concurrency — a stale counter refuses with
  `{conflict {expected N actual M}}`; success returns bumped `version`). Uniformly
  honored by every write tool.
- Persist modes (`KB_PERSIST_MODE`): `eager` (default, sync flush per write,
  `persisted true`) · `debounced` (drain within `KB_PERSIST_DEBOUNCE_MS`, default 2000) ·
  `manual` (`kb_persist` only). Bulk convention: defer + barrier per ~1–1.5k ops.
- Multi-writer (`KB_CAS=1`): wraps the backing store with a generation CAS
  layer; a write whose `if-match`/generation is stale is refused with
  `{conflict {expected N actual M}}` before touching session state. Generation
  is native to SQL (`apothiki_meta`) and Apothiki (`generation.edn`), with a
  sidecar-file fallback for EDN. Non-WAL CAS stores always run `eager` (the
  generation is checked at commit time). With `KB_WAL=1` the ledger append
  itself is CAS-checked (cross-process file lock), so concurrent server
  processes cannot both append a stale record — the CAS+WAL combination is
  nicknamed **CharAznable**.
- **Identity (`P1`)**: `initialize` carries **no** identity — a self-declared
  requester string is not a credential. When principals are configured
  (`KB_PRINCIPALS_EDN`), every **write** must carry a signed request in its
  arguments under `"_kb_request"`: a possession proof over a canonical request
  (Ed25519, JDK-native — `knowledgebase.identity`). The verified principal
  replaces the requester, and `kb_resolve` results and Koine provenance record
  it with `:on-behalf-of` beside it for an agent. An absent credential refuses as
  `{:unauthenticated {:op <tool>}}`; a bad, stale, replayed, disabled-principal or
  wrong-transport one refuses as `{:unverified-request {:op <tool> :cause <cause>}}`
  (`:bad-signature`, `:replay`, `:stale-request`, `:principal-disabled`,
  `:unknown-principal`, `:transport-mismatch`, …). With **no** principals
   configured the loopback dev path is unchanged: reads *and* writes need no
   signature and the requester stays `:anonymous`.
- **The author is DERIVED (2026-10-16, `a702b3a`)**. `:demiourgos` was the last
   caller-supplied identity claim, and the identity recipes digest it — so with
   principals configured a mutating write that supplies **no** author is attributed
   to the verified principal (an unattributed piece is no longer possible), and one
   that supplies a **contradicting** name is refused with
   `{:demiourgos-mismatch {:claimed <name> :verified <id> :op <tool>}}` (the shape
   `{:imported-grant …}` uses), naming both sides; nothing is written and the cosmos
   value is untouched. Both conventions end at the **same address**. With **no**
   principals configured the claim stands exactly as before. The verified **key-id**
   rides the server-assigned `:authority` side map (`:key-id`, omitted when absent)
   and NOT the piece: `normalize-demiourgos` accepts `{:name s}` or `{:name s :key k}`,
   and the `:default` recipe digests `(:key demiourgos)` when present, so putting the
   key inside a piece would move that piece's address (measured: `229fd256…` without
   the key, `b5c46d6c…` with it). On the wire: `kb_compose` and `kb_adopt_latest`
   take a `demiourgos` argument, `kb_admit`/`kb_fork` take it inside the `piece`,
   `kb_lookup` takes it as a filter — and **`kb_transclude` takes only `source`**
   (+ `defer`/`if-match`), because a participation carries no author of its own
   (`cosmos/methexis` builds `{:kind :methexis :source …}`): the author of a relation
   is the HOLDING arrangement's `:demiourgos`. `kb_by_author` indexes the derived
   author.
- **What the gate covers** (`mutating-call?`): every content write
  (`write-tool->op`) **and `kb_resolve` with `"materialize": true`**, which merges
  the resolved window into the served cosmos and is therefore a write wearing a
  read's name. `kb_resolve` **without** `materialize` is genuinely read-only and
  stays ungated. `kb_persist` (a flush of state that was already authorized when
  written) and `kb_embed` (derived vector data) are deliberately ungated.
- **Signing a write** (the client contract): the signed `op` is the **tool name**
  (not the internal facade op), the signed `args` is the **JSON round trip** of
  the arguments *without* the envelope (object keys arrive keywordized, JSON value
  types are preserved), and `target` is `-` today. Sign the map the server will
  read, not the map you built in memory: `{:kind :block}` cannot survive the wire
  and will refuse as `:bad-signature`. The signed `transport` must match the
  server's channel, so a request minted for `stdio` is refused by an `http`
  server. Today only the MCP surface is gated — the EDN facade endpoint has no
  requester concept.

  ```jsonc
  {"jsonrpc":"2.0","id":1,"method":"tools/call",
   "params":{"name":"kb_admit",
             "arguments":{"piece":{"kind":"block","payload":"hello",
                                   "demiourgos":{"name":"ada/scribe"}},
                          "_kb_request":{"principal":"ada/scribe",
                                         "on-behalf-of":"ada","target":"-",
                                         "nonce":"NjFhMzRjNTktY2U0Yy00ZTM0LWE5OWUtYzAxZTliNzFlMmQ3",
                                         "ts":1792087046,"transport":"http",
                                         "signature":"<base64url Ed25519 over the canonical request>"}}}}
  ```

  The canonical request is one UTF-8 line —
  `kb-request|v=1|principal=<id>|on-behalf-of=<id|->|op=<tool>|args=<sha256 hex>|target=<t|->|nonce=<b64url>|ts=<epoch-s>|transport=<stdio|http>` —
  and both the private key and the signing side live with the **client**: the
  server holds public keys only.
- **Authority / grants (`P2`)**: identity says *who*; a grant says *what they may
  do*, per grantee, on **this** surface. A grant is an ordinary **piece** of kind
  `"grant"` — **no new tool and no new argument**, so the catalogue is unchanged
  at 27 — admitted with `kb_admit` and revoked by being **superseded** with
  `kb_fork`:

  ```jsonc
  // kb_admit: grant ada/scribe the read+write verbs on the local surface
  {"piece":{"kind":"grant",
            "payload":{"grantee":"ada/scribe","target":"local","verbs":["read","write"]},
            "demiourgos":{"name":"ada"}}}
  // kb_fork: supersede it with a read-only edition — effective on the NEXT request
  {"parent":"<grant topos>",
   "piece":{"kind":"grant",
            "payload":{"grantee":"ada/scribe","target":"local","verbs":["read"]},
            "demiourgos":{"name":"ada"}}}
  ```

  **In force = a lineage LEAF**, exactly as for any other record, so a superseded
  grant is out of force the moment it is forked (and a fork of a grant may only be
  a grant: `{:bad-grant {:reason :not-a-grant …}}`; `"verbs": []` is the deliberate
  full withdrawal). A malformed grant is refused BEFORE it lands
  (`:not-a-map`, `:bad-grantee`, `:bad-target`, `:missing-verbs`,
  `:unknown-verb`) and the cosmos is untouched.

  **MINTING a grant is reserved for an OPERATOR.** Admitting or forking a `:grant`
  requires the acting principal to be operator-kind; a verified agent is refused with
  `{:not-an-operator {:principal … :kind :agent :autonomy :interactive :op "kb_fork"
  :required {:kind :operator} …}}` and nothing lands. Without the rule an agent holding
  `:write` could fork its own operator's grant with `"verbs": []`, strip the operator of its
  authority and leave it with NO in-band recovery (admitting the fixing grant is itself a
  `:write`). `:kind :operator` and not "operator or an interactive agent": `:autonomy` is
  self-declared in the config file, so it proves nothing about who is driving. With **no**
  principals configured there is no verified kind and the rule is inert (the dev path is
  unchanged). The cause is `:not-an-operator` — distinct from both `:not-granted` and
  `:insufficient-trust`. An OPERATOR may still mint or supersede any grant, including
  narrowing its own: that is the revocation lever, and it is its own act — which means
  revocation and widening must be performed with a request signed by the OPERATOR's key. An
  agent's `:write` cannot do it, so the operator's private key has to be reachable from the
  revocation tooling (the server holds no private key and signs nothing).

  The two verbs are `read` and `write`, defined by the SAME classifier the P1 gate
  uses (`mutating-call?`): `write` is every call that mutates the served cosmos
  (every `write-tool->op` tool, **including `kb_share`**, plus `kb_resolve` with
  `"materialize": true`), `read` is every other call. A grant names the principal
  that **signs** (the agent, not its operator). **Once ONE grant is in force the
  surface is deny-by-default**: every call must be held by an in-force grant, and
  an ungranted one refuses, before any dispatch and before demiourgia runs:

  ```jsonc
  {"status":"error",
   "cause":{"not-granted":{"op":"kb_admit","needs":"write","requester":"ada/scribe",
                           "on-behalf-of":"ada","target":"local","held":["read"],
                           "required":{"kind":"grant",
                                       "payload":{"grantee":"ada/scribe",
                                                  "target":"local",
                                                  "verbs":["write"]}}}}}
  ```

  `:not-granted` is a DIFFERENT cause from the peer-tier link gate's
  `:insufficient-trust` (`kb_link` to an untrusted peer), which carries
  `{peer required held}` and means a different thing; `:required` is the grant
  RECORD in the piece shape `kb_admit` takes, so a refusal can be pasted straight
  in as the `piece` argument — and `:requester` and `:required.payload.grantee`
  are the SAME STRING (`"anonymous"` on the dev path), so the record a refusal
  prints is one `kb_admit` can land and the next identical call is then HELD,
  not refused. **The remedy is for whoever already holds `:write`**: a denied
  caller cannot self-escalate, because its own `kb_admit` needs `:write` too —
  that is by design, not an oversight. With **no** grant in force the gate does not exist
  at all: the P1/dev semantics stand unchanged. Authority is also **additive**: a
  second grant for the same grantee widens what they hold and never narrows
  another in-force grant, so `"verbs": []` on a FRESH record withdraws nothing —
  withdrawal is superseding the grant that confers the verb.

  The gate reads the grants from what the server SERVES, which in
  `KB_ENFILADE=metadata` mode is the ARTIFACT and not the `:cosmos` value (the
  served cosmos stays empty until the first write promotes it, E7): the grant
  records are read out of the spine's leaf metas and materialized from the
  blocks, so the FIRST call of a metadata-mode session is gated too. The artifact is kept CURRENT
  for exactly that reason: a session that booted metadata refreshes it after every durable write,
  and a boot that nonetheless finds it behind the durable store rebuilds it before serving
  (`SECURITY.md`; `identity-model.md` §11.4-15). A
  **granted write** additionally records its delegation chain —
  `{:actor <signer> :kind <operator|agent> :autonomy <an agent's claim>
  :on-behalf-of <delegator> :authority <grant topos> :verb "write"}` — on the cosmos (its
  `:authority` side map, keyed by the topos of the record the write produced) **and** echoes
  the same map on the write's result as `:authority`. The chain says what KIND of principal
  acted, so an operator's act for itself is distinguishable from an agent's act for it: an
  operator's chain carries no `:on-behalf-of` and no `:autonomy`, an agent's carries both.
  `kb_resolve {"materialize": true}` files one entry, under the materialized
  window's root topos. A **delegated write's** chain also rides the WAL row, so a
  restart's replay reproduces the authority instead of quietly dropping it.
  Finally, **authority records do not travel**: a `:grant` arriving from another
  cosmos — in a materialized window, or among a link end's fetched payloads — is
  refused at the import boundary with
  `{:bad-grant {:reason "imported-grant" :topos …}}` and NOTHING is written, so a
  peer can never mint a verb for one of our principals by shipping a record.
  Resolve report-only to see such a piece. Grants are **operator-local records**:
  unsigned, and not a credential — see `SECURITY.md`.
- **Pinned model identity** (`F2c`): a semantic/embed call may pass `"model"` —
  a **pinned id** `<name>@<sha256>` over everything that determines a vector
  (weights, tokenizer, pooling/normalisation, token budget, instruction
  prefixes, **and the runtime**; see `knowledgebase.embedding`). A served id
  runs under it and the vector cache keys by the pinned id; an unserved id
  refuses with `{model-not-served {requested … served […]}}` and a bare
  (unpinned) name with `{model-not-pinned {requested … served […]}}` — a LOUD
  typed refusal, never a silent fallback. Omitting `model` keeps today's
  bare-name behaviour. `kb_stats` advertises `:models` (`{pinned-id capability}`).
- **Numeric arguments, escaped exceptions and retired verbs (2026-10-19, `30424a0` / `060abec` /
  `64ceaf6`).** Every bounded numeric wire argument THIS SURFACE VALIDATES — `kb_page n`,
  `kb_by_author limit`/`offset`,
  `kb_ask limit`, `kb_embed limit`, `kb_syntagma_render depth`/`max_bytes` — accepts an INTEGER or
  a numeric STRING (JSON transports differ), is CAPPED above its server bound, and REFUSES below
  its floor or when it is no number at all with `{:bad-<field> <value>}` (`:bad-n`, `:bad-limit`,
  `:bad-offset`, `:bad-depth`, `:bad-max-bytes`) — decided BEFORE any work, never an empty answer a
  caller cannot tell from an empty universe. `kb_search`'s `limit` is validated in the FACADE
  (`facade.clj`'s `search-limit`, `060abec`) so the MCP, HTTP and CLI callers all get the same
  `{:bad-limit <value>}` before the mode dispatch; its upper end stays UNBOUNDED (a large limit is
  a cost, not an ambiguity, and capping it would change a documented value). `kb_embed`'s `limit`
  goes through the SAME validator and answers the same typed `{:bad-limit <value>}` — the one
  measured exception this bullet used to record (`{:cause "limit must be a positive integer"}`, a
  STRING) was closed at `91d87fb`, which rethrows a typed refusal so the boundary frames it like
  every sibling. **`kb_similar`'s `limit`/`threshold` were the one measured GAP and are CLOSED at
  `a229c80`**: as FILED 2026-10-25 (not smoothed over — the measurement stays), `"2"` threw an
  UNTYPED `ClassCastException` (`(+ limit 1)`), `0`/`-1` answered an EMPTY neighbour list, and
  `2.5` was accepted — the exact class `060abec` closed for `kb_search`. The branch now calls
  `search-limit` for `:limit` (so `kb_similar` inherits `kb_search`'s contract verbatim: default
  10, upper end UNBOUNDED, a numeric string accepted, 0 / negative / fractional / non-numeric
  refused `{:bad-limit <value>}`) and `similar-threshold` for `:threshold` (a number or numeric
  string, NO range asserted because the op documents none; a non-number refuses
  `{:bad-threshold <value>}`), both BEFORE any ranking. A
  malformed call NEVER
  ends the session: an exception that escapes a handler answers a TYPED
  `{:status :error :cause <machine-readable>}` when it carries one, else
  `{:status :error :cause :internal-error :detail <redacted>}` with the full text on stderr only
  (`30424a0`). A RETIRED verb names its replacement — `kb_span` answers
  `{:retired-tool {:name "kb_span" :replaced-by "kb_transclude" :since "d7e7b18" :hint …}}` —
  while a genuine typo keeps `unknown tool: <name>` (`64ceaf6`).

## Reads (19)

**A BAD ADDRESS IS ONE REFUSAL, AND IT IS A REFUSAL — never an empty answer (2026-10-17, `af2a0a8`).**
Two rows, the same for every read tool, so a client MUST NOT branch per tool:

- **`{:bad-topos <the value>}` for a MALFORMED address** — a bad string and a non-string alike — from
  ALL TEN tools that take an address (`kb_hyle_get`, `kb_syntagma_render`, `kb_cite`, `kb_links_from`,
  `kb_links_backlinks`, `kb_spans`, `kb_methexis_resolve`, `kb_ekdosis_lineage`,
  `kb_ekdosis_alternatives`, `kb_similar`). The mechanism is worth knowing: the guard was UNREACHABLE
  for string inputs BY CONSTRUCTION (a string went to `topos/of-value`, which THROWS, while only a
  non-string reached the `{:bad-topos …}` branch), so eight tools answered a malformed digest with a
  raw `{:exception "not a valid topos digest"}`. `demiourgia/parse-topos` now NEVER THROWS
  (`demiourgia.clj:55-66`: it catches and returns `::invalid`), which makes every guard LIVE — one
  shape, ten tools.
- **`{:not-found <the topos>}` for a WELL-FORMED but ABSENT address** (64 hex with no piece under it),
  on NINE of them, and it is a REFUSAL rather than an empty success. **`kb_links_backlinks` is the ONE
  DELIBERATE EXCEPTION, by decision and not by accident** (see its row).

Retired by the same change: `:unknown-topos` and `:not-methexis-or-not-found` (gathered into these two
rows — a client keying on `:unknown-topos` MUST re-key) and the five tools that answered an ABSENT
address with `isError false` and an empty vector, `kb_syntagma_render` with `{"result": []}` — an
EMPTY DOCUMENT indistinguishable from a missing piece (`facade.clj:690-691` as of `a229c80`, where
it is a refusal now — `060abec` shifted it from the `654-655` this sentence once named, and
`a229c80` from `675-676`). `:not-methexis` STAYS, because it states a different fact: the piece EXISTS and is not a
relation.

| Tool | Args | Returns / notes |
|---|---|---|
| `kb_cite` | `topos`; optional `members`, `transitive`, `latent`, `backlinks` | **R6**: citation manifest — ordered provenance rows (`position/ref/kind/origin/title/demiourgos`); methexis rows resolve origins inline; **span rows** add `span` coordinates (`{source,off,len}`) and the quoted `text` (capped at 512 chars, `text-truncated` when cut) — quoted from the source's VISIBLE text, the same bytes the offsets are measured in (`dispatch/visible-text`); any fragment topos — a participation, or a stored span piece from the link path — becomes a single-entry manifest; natively structured for agents. **S2**: a row whose resolved origin's lineage has a parent or children additionally carries `:edition` (`{root, leaves, count, ambiguous, origin-edition}`) — the citation still names the exact edition it quoted and now also says where that lineage stands; a lone first edition (no parent, no children) carries none. **CRAWL (2026-11-17, flag-over-verb):** `members: true` REPLACES the manifest with `{members [{topos,kind,title} …]}` — headers only, zero payloads, one call; a non-arrangement is its own single member, so fragments stay enumerable. `transitive: true` recurses through members that are themselves arrangements. `latent: true` (implies `members`) adds `{latent [{from,to} …]}` — the shadow-link union: syndesmoi of the held hyle pointing OUTSIDE the member set, i.e. the edges the document itself does not surface; `backlinks: true` also unions edges pointing INTO a member from outside (off by default: a popular hub would explode the answer). Computed at read over the in-memory adjacency — never a persisted shadow index; cross-cosmos shadow links are v2 |
| `kb_lookup` | `by`=syntagma\|title\|text + mode-specific args (`title`,`demiourgos` / `contains`; `demiourgos-filter` narrows) | **R5**: name→address, deterministic — syntagma is a pure O(1) stable-address computation; title is exact meta-title match through the identity-keyed index; text is word-boundary containment ("chain" never matches "chained"). Ambiguity returns whole (`{:matches [...]}`); zero hits an honest empty vector. Search finds what exists fuzzily; lookup binds KNOWN names exactly |
| `kb_hyle_get` | `topos` | one hyle by deep link. Answers `{:piece …, :admitted-at …}` — the admission instant is **server-assigned** (the moment THIS universe accepted the piece), rides OUTSIDE the content digest so a caller can never set it, and reads `:unknown` for a piece that predates the record (never backfilled). It sits BESIDE the piece, never inside it, so a get→modify→admit round trip cannot re-key anything |
| `kb_links_from` | `topos`, optional `include-relations=true` | topoi this piece points to — **the bare vector by default, ALWAYS** (a vector→map change is a TYPE change, not an additive field; measured: an unchanged client exited 1 with "returned dict, expected a vector"). With `include-relations`, a topos participating in a REIFIED relation (`A → assertion → B`) answers `{topos […], relations [{assertion, relation-type, other, direction, withdrawn?, withdrawn-at}]}`; with no relation pieces the answer is still the bare vector. `direction` is SUBJECT-RELATIVE: `:from` means the queried topos is the assertion's from end, `:to` its to end — so a consumer learns which end it is without reading a payload. A half-written motif (one of the two ordinary links missing) is INVISIBLE to the fold |
| `kb_links_backlinks` | `topos` | topos pointing AT this piece (O(1) index lookup); same OPT-IN `include-relations` fold as `kb_links_from` when a reified relation touches the topos (same subject-relative `direction`). **THE ONE DELIBERATE EXCEPTION to the bad-address contract (2026-10-17, by DECISION):** it refuses a malformed ref (`{:bad-topos}`) but has NO absent case — "who points AT this address" is answerable when nothing is admitted under it (a dangling edge exists, its target does not), so an absent address answers rather than refusing (`facade.clj:520-528` as of `a229c80`; `060abec` shifted it from `484-492`, `a229c80` from `505-513`) |
| `kb_spans` | `topos` | **the transclusion relation's inverse**: the EXTENTS of this source that are QUOTED, with their holders — `{topos, spans:[{source,off,len,holders,holder-docs}]}`, `holders` being the arrangements whose `:sequence` holds the relation (**HELD, not "quoted"**: an empty `holders` means no arrangement holds the extent, never that nobody quotes it — chase a suspected quote through `kb_links_backlinks`), and `holder-docs` the FOLLOWABLE form of the same fact: one entry per holder as `{:topos :title :uri}`, **ONE-HOP attribution by design** (the holder is the arrangement whose sequence carries the relation; the holder's own document is reached by walking backlinks, so a client does not have to resolve each holder itself). The keys are **always present, null rather than omitted** — `:uri` is `nil` when the holder has no source record (a composed arrangement has none), the same `\"uri\": null` a `kb_ask` citation prints for that holder — so a missing key and a null are the same absence to a client. Derived on read from the relation records themselves, so there is no index to fall out of step and an unquoted source answers with no rows. **An address is not a piece** (RULED 2026-10-16): a row has no `topos`, because an extent has none — the old "which span pieces exist for X" answer (`:spans` cosmos index) was the index on the wrong side (F-C). |
| `kb_by_author` | `name`, optional `limit`, `offset` | provenance query over the demiourgos index; window default 200. `limit`/`offset` are VALIDATED (`30424a0`): `limit` defaults to 200 and is CAPPED at 10 000, `offset` defaults to 0 and is capped at 10 000 000; a non-numeric or sub-floor value refuses `{:bad-limit <value>}` / `{:bad-offset <value>}`, and a numeric string is accepted |
| `kb_ekdosis_alternatives` | `topos` | undecided alternatives branching from an edition. The children set is the DERIVED inverse of the authored `:edition-of` on each child (`:ekdosis-children` at the cosmos level, recomputed from the author edge by the metadata path) — it is not stored on the parent piece, so nothing mutable rides an immutable piece (`identity` F-D) |
| `kb_ekdosis_lineage` | `topos` | **S2**: the lineage a topos belongs to — read from each piece's authored `:edition-of` upward and from the derived children index downward. **The addressing rule (revised 2026-10-16, `document-content-relations.md` §13):** a document has ONE piece at its STABLE address (the ORIGIN, derived from maker+title) and each distinct arrangement is a piece at its own ARRANGEMENT address, derived from the PARENT it was edited from plus its own `:sequence` — `sha256("arrangement|<parent-topos>|<sequence joined by \|>")`, Git-style (a commit id commits to its parent's id plus its tree). A first composition passes the origin, so depth-1 addresses are unchanged; an edition passes the arrangement being edited (`:edition-of`). Computing an address is O(1): **no write or verification path walks to the root any more**, so an edition whose parent is missing still verifies its own address — which is also why a cosmos holding an edition passes `store/verify-cosmos!` (before the F-A fix the oracle derived the stable address for every `:syntagma` and an edition was a piece the boot boundary refused). The LINEAGE READS below keep their bounded walk (1000 hops, the same bound for every reader) and report `:truncated` honestly — `{root, current, ancestors, leaves, count, ambiguous}` (`:truncated` added only when a walk hit its bound). A lone node summarises as itself (root = current, 0 ancestors, one leaf); 2+ leaves is a DIVERGENCE (no newest edition exists, so the leaf set is reported rather than one picked) with `:ambiguous true`. The read that tells you a newer edition exists. **SUPERSEDED 2026-10-17 (`af2a0a8`): an UNKNOWN topos is NOT a lone node any more** — a lone node still summarises as itself (root = current), but an ABSENT address REFUSES `{:not-found}`, so a missing piece and a piece that is its own lineage root can no longer look alike (the test is re-pinned on that difference; see the bad-address contract above) |
| `kb_methexis_resolve` | `topos` | participation → origin piece |
| `kb_page` | optional `after`, `n` (default 20, capped at 200), `include_payloads=false`, `order`=`topos`\|`admitted` | universe pagination via sorted-map subseq; **every row is a map** — `{:topos :kind :title :admitted-at}` plus `:piece` unless `include_payloads=false`, so the headers-only crawl is ≈10× cheaper with the SAME row shape. `order=topos` (default) is the content-address order and keeps the O(log n) seek; `order=admitted` is **newest-first by admission time**, placing pieces with no recorded instant LAST (never dropped), and a serving mode with no admission record (`KB_ENFILADE=metadata`) refuses it with `:admitted-unavailable` rather than silently reordering. **`n` is VALIDATED (`30424a0`)**: a positive integer or numeric string is the page size, a value ABOVE 200 is CAPPED, and a non-numeric, zero, negative or fractional value refuses `{:bad-n <value>}` — it used to answer an EMPTY page, which a caller cannot tell from an empty universe |
| `kb_syntagma_render` | `topos`, optional `include_editions`, `depth` (default 4), `max_bytes` (default 1 MiB) | full render resolving every ref, methexeis included. Default rows are exactly `{:ref :piece}`, and **the row's `:piece` is exactly what its `:ref` names**: the whole source piece for a whole-piece participation, and for an EXTENT participation the extent itself — a span view `{:kind :span :source … :off … :len …}` whose render is the source's VISIBLE bytes, byte-for-byte what `kb_cite` quotes for the same participation (the prober's `probe-F6`, fixed by `6ec6b0f`: the two surfaces disagreed). **The response is BOUNDED, and the bound is on the BYTES (`5e64a77`):** `depth` (default 4) bounds RECURSION — a nested document expands under `:rendered` only that deep — while `max_bytes` (default 1 MiB) bounds what the render COSTS, charged for every member's RENDERED size, **leaf payloads included** (where the weight is). A member the budget cannot pay is **omitted WHOLE**: its row keeps `:ref`, and the piece keeps IDENTITY only (`:kind :demiourgos :title :source :off :len`) plus **`:render-omitted` = `size`** — never a truncated text, so the bytes are GONE rather than merely labelled, and an EMITTED extent stays byte-for-byte what `kb_cite` quotes by construction. Once the budget is spent a member is marked WITHOUT being rendered, so the bound covers work as well as bytes. The marker has three values — **`:render-omitted` = `cycle` \| `depth` \| `size`** — and **a marked member is NOT read by rendering it again** (`6e917cd`): read it with **`kb_hyle_get`**, and render it only if it is ITSELF an arrangement — a PRESENT non-arrangement now REFUSES **`{:not-an-arrangement {:topos … :kind …}}`** instead of answering `[]` with `isError false`, while the ABSENT case stays `{:not-found}` (two distinct causes, which is the point). **A member that ALONE exceeds `max_bytes` needs a LARGER bound (or none)**: re-rendering it under the same budget omits it again, so the old advice sent a client in a circle. And a marked row keeps **only the keys the piece HAS** (an allow-list of `:kind :demiourgos :title :source :off :len` plus `:render-omitted`): an arrangement row carries `:title`, and a `:size` block row can be just `{:kind :block, :render-omitted :size}` — **a marked row is NOT a fixed shape; what it carries is the piece's own keys, not a schema** — and a display renders nothing for absent keys rather than a blank title. Measured over MCP at `5e64a77`, two 5,000-char blocks composed into one document: `max_bytes 1000` answered **295 chars**, both rows `:size` with 64-char identity pieces and no payload; the default answered **10,311 chars** with both full payloads. Before the fix the same budget answered 10,275–10,321 chars with NO marker, because a LEAF was charged nothing — *a bound that does not remove the bytes is not a bound*. Pass `include_editions=true` to add the same per-row `:edition` lineage note `kb_cite` carries — additive, so a newer edition becomes visible without changing what is rendered. **An ABSENT address REFUSES (`{:not-found}`, 2026-10-17, `af2a0a8`)**: it used to render as `{"result": []}` — an EMPTY DOCUMENT, indistinguishable from a genuinely empty one, with `isError false`. That is the failure this refusal exists to prevent, so do not re-introduce it by treating an empty render as "nothing there". **The SAME reasoning now covers a PRESENT NON-ARRANGEMENT (`6e917cd`)**: rendering a `:block` used to answer `[]` too, and now refuses `{:not-an-arrangement {:topos … :kind …}}`, naming what the address IS so a caller routed to `kb_hyle_get` instead of reading silence — measured over MCP, a 5,000-char block answered `:not-an-arrangement` while `kb_hyle_get` on the same topos returned its 5,122 chars. **`depth`/`max_bytes` are VALIDATED (`30424a0`)**: an integer or numeric string is accepted (a non-positive value still clamps to 0, as before), and a non-numeric value refuses `{:bad-depth <value>}` / `{:bad-max-bytes <value>}` |
| `kb_search` | `query`, `mode`=lexical\|semantic\|hybrid, `limit`, optional `model` (pinned id), optional `lexical_policy`=`and`\|`or`\|`bm25` | lexical: **AND terms by default** (every term must appear in one piece), tf-idf+snippets. `lexical_policy` is the OPT-IN lexical scoring policy and applies to the lexical leg of every mode: `or` matches ANY term (ranked by the same tf-idf), `bm25` matches any term and ranks with BM25 (tf saturation + document-length normalisation — the same term repeated in a long block counts far less). An unknown value is refused with `:unsupported-lexical-policy`; the DEFAULT is `and` — **RULED 2026-10-17: the alternatives stay OPT-IN per call**, `and` does not move (the measurement is in docs/research/lexical-policy-measurement.md: `or` gains ×18 nDCG@10 on scifact and loses 29 % on nfcorpus, `bm25` gains 29 % / loses 33 %, so neither is defensible as a global default). semantic/hybrid embed through the embedding backend — by default the BUNDLED in-process model when one is provisioned (see `KB_EMBED_ONNX_MODEL_DIR`; no `model` argument needed), else Ollama (`KB_OLLAMA_URL`, default localhost:11434; `KB_EMBED_MODEL`, default nomic-embed-text); hybrid w/o a reachable backend degrades to **flagged** lexical. An explicit `model` (pinned id) is negotiated first and refused loudly when unserved/unpinned. A corpus with NOTHING embeddable (no piece carries searchable text) is a CORPUS state, not a client error: `semantic` and `hybrid` then answer the SAME flagged degrade (`:degraded true`, `:cause "no embeddings available"`, the lexical hits) and the one-per-process stderr line names the real remedy (fill vectors / check the pieces' payloads) instead of blaming the backend. **ONE SHAPE PER MODE (2026-10-16): `lexical` answers with a bare hit vector; `semantic` and `hybrid` ALWAYS answer with the map form `{:degraded <bool> :cause <s>? :hits [hit …]}`, and the coverage/truncation flags are KEYS on that map — never a wrapper, and never a shape that depends on circumstance.** Partial coverage adds `:indexing {:covered <n> :total <n>}` (plus `:skipped` when a payload is unembeddable); a query past the BUNDLED model's token budget adds `:query-truncated {:tokens <budget> :chars <n>}` plus one stderr line per process, and the hits then cover only the FIRST tokens of the question. **A semantic/hybrid read WRITES (F21)**: it fills missing vectors on demand (bounded per call) and persists the sidecar — derived data, never a digest — so a search is not free of side effects; `:indexing` says when coverage is still partial. **The DOCUMENT side has its own key (F22, 2026-10-16): `:vectors-truncated <n>`** — the number of INDEXED payloads whose vector covers only the first `<budget>` tokens of their text, so `semantic` recall over the tail of a long payload is partial. It is the mirror of `:query-truncated` and appears only when it applies (n > 0), since a payload past the budget used to be "covered" (`:vectors-skipped` 0, `covered == embeddable`) while its tail was unreachable semantically; `kb_stats` carries the count and its denominator (`:vectors-assessed` — a payload with no verdict because the sidecar predates the flag reads as UNKNOWN, never as clean). **And one flag is a DOUBT, not a count (2026-10-17): `:no-confident-match {:floor <n> :top_score <n> :model <pinned-id>}`** — present on `semantic`/`hybrid` ONLY (lexical has no cosine) when the top hit did not clear the PINNED MODEL'S measured floor, and **ABSENT** when the score clears it or when the pin declares no floor. The floor is a **PROFILE datum** (`0.70` for `bge-small-en-v1.5@512990a6…`, `0.42` for `mxbai-embed-xsmall-v1`), which is what makes a borrowed threshold impossible: a model whose floor nobody measured is NOT judged — fail-open, no flag, never a guessed number. It is **a doubt, never a verdict and never a filter**: the hits are always returned and nothing is truncated, and the name says no more than was measured — at 0.70 **15.41 %** of *answerable* queries are flagged while **63.32 %** of out-of-corpus ones are caught (pooled AUC 0.8414, `docs/research/corpus-floor.md`), so it is *no hit cleared a floor*, never *the corpus does not contain this*. It compares a semantic **cosine**, so on `hybrid` it reads the hit's **`:semantic-score`**, NEVER the fused `:score` (a min-maxed sum on another scale — applying a cosine floor to it would be a category error), and a **degraded** answer carries nothing (those scores are lexical tf-idf). Read-only on the wire: no per-call override. **Each hybrid hit carries FIVE keys plus `:topos`/`:score`** — the fused `:score`, `:lexical-score` / `:semantic-score` (each `nil` when its leg did not score the hit), **`:legs`** naming the legs that DID (`[:lexical]` \| `[:semantic]` \| `[:lexical :semantic]`), the readable `:text` (always present, from the indexed text with a fallback to the lexical window, so a hit is blank only when the index cannot name it), and the lexical `:snippet` (`nil` when the lexical leg did not match) — one shape on every hit, whatever the fusion did, so a pass-through hit is auditable rather than a blank row. **Hybrid fuses the INTERSECTION of the two legs' COMPLETE result sets** (`noema/merge-rank`) — `limit` caps the fused output and NOTHING else: each leg is read whole (the semantic leg scores every indexed piece, so the fused set is the lexical matches that carry vectors), and only the fused list is truncated to `limit`. So `hybrid(N)` is always a PREFIX of `hybrid(M>N)`, a smaller `limit` can no longer lose a hit, and the old "ask for a larger `limit`" workaround is obsolete (2026-10-16: with the legs truncated at `limit` the mode answered **0 hits while both legs had hits** on 25.7% of NFCorpus's qrels queries). The fused set never exceeds the lexical leg's set. Cost: one exact semantic scan per query, independent of `limit`. Strategy: exact links ~1000× cheaper than search — search to FIND topoi, then crawl outward. **`limit` is VALIDATED before the mode dispatch (2026-10-19, `060abec`)**: a positive integer or numeric string is the limit (default 10); zero, negative, fractional or non-numeric refuses `{:bad-limit <value>}` for ALL THREE modes, so one leg can never truncate while another empties and a third throws. The upper end stays UNBOUNDED on purpose: a large `limit` is a cost, not an ambiguity. The check lives in the FACADE (`facade.clj`'s `search-limit`), which is why the MCP, HTTP and CLI callers all get the same refusal |
| `kb_ask` | `query`, `mode`=lexical\|semantic\|hybrid, `limit` (default 5, max 50), optional `model` (pinned id), optional `lexical_policy`=`and`\|`or`\|`bm25` | **one call, an answered and CITED question.** Every hit carries its topos, its score and its **citations**: the document(s) holding it — `document` (arrangement topos), `origin` (the document's stable address), `title`, `uri` (the file it came from, when a source record exists) and `participation` (the index in that document's sequence), with `role` = `:member` \| `:document` \| `:provenance`. So `"which document says this?"` needs no second call and no walk of the universe: `kb_search` finds pieces, `kb_cite` credits one document, `kb_ask` does both for the hits it returns. Same modes and the same refusal/degradation contract as `kb_search` — a semantic search that cannot reach a backend degrades to lexical with `:degraded true`, `:cause` (and a `:hint` naming an advertised in-process `model` id to pin), never a silent lexical answer. Attribution comes from a DERIVED inclusion index (docs/research/inclusion-design.md): built once per cosmos value, `identical?`-keyed, invalidated by any write, never inside a digest — the response reports it under ``:attribution {rebuilt ms documents members}`. Its OWN reply is ONE shape in every mode — a map with `:query :mode :limit :degraded :hits :attribution` (plus `:indexing` / `:query-truncated` when they apply, and **`:no-confident-match` when the hits are doubtful** — inherited unchanged from `kb_search`'s rule above) — so `kb_ask`'s `:hits` is always a flat list of hits; the per-mode shapes above describe `kb_search`. It carries the hybrid fusion over COMPLETE legs, so a `limit` can no longer drop a hit (see `kb_search`); and note the **echoed `:query` is unbounded** (a 50,000-character question echoes back ~51 KB), so shorten the question when bytes matter. Not available in `KB_ENFILADE=metadata` mode (the spine carries no titles): that refuses with `:unsupported-mode`. **`limit` is VALIDATED (`30424a0`)**: an integer or numeric string is accepted, a value above 50 is CAPPED, and a non-numeric, zero, negative or fractional value refuses `{:bad-limit <value>}` |
| `kb_similar` | `topos`, optional `limit`, `threshold`, optional `model` (pinned id) | nearest neighbors from the noema/HNSW cache — suggestions only, never links. **ONE SHAPE**: a map `{:neighbors [{:topos :score} …]}` at EVERY coverage, with `:indexing {:covered :total :skipped?}` added only when vector coverage is partial; an unreachable embedding backend answers the same shape with `:degraded true`, `:cause` and `:neighbors []` (node: the neighbour list is never a bare vector). **A read that WRITES (F8)**: a neighbour query against an uncovered piece fills its vector on demand (up to 250 per call) and persists the sidecar — a hunch costs the shared embedding budget. An explicit `model` is negotiated/refused as above. **`limit`/`threshold` are VALIDATED since `a229c80`** (the fix routed as `qitem-20261025164100-e7b474bde5538f04`): `:limit` reuses `search-limit`, so it behaves exactly like `kb_search`'s (default 10, upper end unbounded, a numeric string accepted, 0 / negative / fractional / non-numeric refused `{:bad-limit <value>}`), and `:threshold` accepts a number or numeric string and asserts NO range, refusing a non-number with `{:bad-threshold <value>}`; both are decided BEFORE ranking. **The measurement that stood here is kept**: before the fix (2026-10-25, filed `qitem-20261025164022-4122764197e140d1`) a numeric string threw an untyped `ClassCastException`, `0`/`-1` answered an empty list indistinguishable from "no neighbours", and `2.5` was accepted |
| `kb_resolve` | `ref` (`kosmos:<key-id>:<topos>`), optional `materialize`, `budgets` | **F2b**: resolve a global ref through the configured koine registry (`KB_KOINE_EDN`) and return the full report — pieces at their bare topoi, `:koine` provenance, `:refusals`, budget stats. Read-only; `materialize: true` merges the resolved window into the served cosmos (origins union per topos) so the remote pieces become ordinary local hyle for lexical/semantic search, and REFUSES (`:imported-grant`) a window carrying a `grant` piece — authority records never travel. Budgets (`:depth` 16 / `:fetches` 256 / `:bytes` 8 MB / `:wall-ms` 2 s / `:handlers` 8) refuse loudly with `:budget-exceeded` naming the budget by that same keyword — never a truncated window. No vector crosses a cosmos boundary |
| `kb_stats` | — | counts by kind (`:by-kind`), link arcs, author count, and since TS2 (2026-11-19) `:content-hyle` — hyle EXCLUDING the relation architecture (`:relation-type` + `:relation-assertion`), so crowding reads honestly beside `:topos` (+ server version & vector coverage: `:vectors-total`, `:vectors-embeddable` — how many pieces carry searchable text at all, 0 meaning the corpus has nothing to embed — and `:vectors-skipped` for payloads recorded unembeddable). **`:vectors-covered` is the key a reader reaches for first and it is NARROWER than it looks (measured 2026-10-25)**: it counts indexed pieces that have a vector **for the CURRENT session model, in the tier THIS PROCESS resolved** — per-model AND per-process by construction. The tier root comes from the process's own environment (`KB_VECTOR_STORE` > `$XDG_CACHE_HOME/kosmos/vectors` > `~/.cache/kosmos/vectors`, under the PROCESS USER's home — `store.vectier`'s `default-root`), so two processes can read the SAME store and disagree: one store and one pin (`bge-small-en-v1.5@512990a6…`, 13,235 pieces) answered `:vectors-covered 13212` / `:vectors-assessed 481` / `:vectors-truncated 22` under the operator's HOME and **`0 / 0 / 0` under a rig seat's HOME** (measured BEFORE `9ffacc7`; under the three-way below the seat's count is ABSENT, not `0`), with `:vector-tier {:status :ok}` in BOTH — the status says the tier is HEALTHY, never that it HOLDS this store's vectors. **Since `41737fe` the reply NAMES what the counts are per**: `:vectors-model` is the session model key the count is computed against (NOT the advertised `:models` registry — a server can advertise several and serve one), and `:vectors-tier-root` is the root actually opened (`:memory` when the boot fell back to the in-memory tier — `"memory"` on the JSON channel, and the EDN spelling is also accepted as input; `nil` when a file tier was injected without a recorded root), and **`:vectors-tier-present`** (`9ffacc7`) says whether that root EXISTS on the serving filesystem: `false` for a path that is not there, `true` for one that is — INCLUDING an empty directory — and `true` for the memory tier by definition. What `:vector-tier {:status :ok}` cannot say, this can: `:ok` means NO REFUSAL, never that a cache is here. Measured at that commit over the same two HOMEs: `:vectors-model` IDENTICAL (`bge-small-en-v1.5@512990a6…`) while `:vectors-tier-root` differed (the operator's `~/.cache/kosmos/vectors` vs a rig seat's sandboxed root), `:vectors-covered` 13 212 vs 0, `:vector-tier {:status :ok}` in both — so a COLD ROOT is distinguishable from an EMPTY STORE by those two keys, not by the status word (which still means healthy, not populated). **`:vectors-truncated`** counts the indexed payloads whose vector covers only the first tokens of their text (F22: past the model's budget the vector is a PREFIX — `:vectors-skipped` stays 0 and coverage reads full, which is why this key exists), and **since `9ffacc7` its presence is a THREE-WAY with `:vectors-assessed`, never a bare count**: `assessed = 0` → the count is **ABSENT** and **`:vectors-truncation-unknown true`** (nothing was looked at — never a fabricated `0`); `0 < assessed < covered` → the count IS **present WITH** the marker (a LOWER BOUND over the assessed subset, not a total); `assessed = covered` → the count, marker **ABSENT** (absence means EXACT); `embeddable = 0` → `0`, no marker (nothing to truncate). The marker follows the presence precedent of `:indexing`/`:query-truncated`: present only when true, so a client never reads an always-present `false`. Measured at `9ffacc7` on the dogfood store: the operator's real tier → `:vectors-truncated 22` WITH the marker (481 assessed of 13,212 covered — the partial count KEPT, not deleted); a rig seat's absent root → count ABSENT, marker true, `:vectors-tier-present false`; an explicit EMPTY directory → count ABSENT, marker true, `:vectors-tier-present true`; `KB_VECTOR_STORE=memory` → count ABSENT, marker true, `:vectors-tier-root :memory`. On the zero-coverage arms the pair (`:vectors-tier-present`, marker) is what separates a NONEXISTENT root from an EMPTY-BUT-PRESENT one, and `present true` on the memory tier must NOT be read as clean — a memory tier has assessed nothing. A one-piece cosmos measured both remaining arms: before `kb_embed` (covered 0, embeddable 1) → count ABSENT + marker; after it (1 of 1) → `:vectors-truncated 0`, marker ABSENT; and a piece with no searchable text (embeddable 0) → `0`, no marker. Also `:models` — the advertised `{pinned-id capability}` registry (what this server serves): each pin's capability carries `:no-confident-match-floor` when that model's profile declares one, so a reader can see WHICH models are judged and by what number (a model without one is not judged: its searches simply never carry the flag). Cheap inventory probe; use instead of paging |
| `kb_persist` | — | explicit durability barrier through the backing store; flushes cosmos AND noema sidecar as one barrier. The sidecar carries the **ANN graph** as well as the vectors: `ensure-ann!` deliberately never persists on a query, so after a fresh fill the graph reaches disk ONLY through a `kb_persist` (or the next fill batch). **F19 — the sync a reader pays, measured**: `ensure-ann!` (``mcp.clj``'s `ensure-ann!`, `mcp.clj:669-755` as of `26bee65`) reuses the cached graph when the vector cache is value-equal (its `(= (:vecmap s) vectors)` reuse test, `:688`) **and, after a restart, when the persisted `:vecmap-digest` still describes it** (its `:vecmap-digest` drift check, `:712`; the sidecar drops the exact `:vecmap` copy in `store/session.clj`'s `persist-sidecar!` (`:118`), and `cd1c40a` added the digest so the reuse can hold at boot); otherwise it applies the membership delta with `hnsw/add` (its delta path, `:727`), which inserts member by member — the same primitive `build` uses — so a LARGE delta costs about a full build. (These four anchors were read at `b6db815`; `30424a0` shifted them +35, which is why each names its symbol and carries its revision.) Measured on a **7,227-piece / 7,227-vector store** (NFCorpus, 3,633 syntagmata / 3,593 blocks / 1 source, bundled `bge-small-en-v1.5@512990a6…`, no persisted graph): first semantic read of a boot **170.4 s**, warm **52.6 ms**, hybrid **344.8 ms**; an `kb_admit` cost **4.5 ms** and the next read **49.6 ms** (no cliff — that session's graph was already current). A second run of the SAME store on a freshly booted machine read **208.0 s / 75.4 ms / 305.8 ms / 3.5 ms / 72.0 ms**, so treat the sync as a MINUTES-scale cost at this size (~±20 % run to run), not a constant; a 10,367-piece store measured **389.7 s** cold against **93.5 ms** warm. So the minutes belong to the SYNC, not to the query, and they land on the first reader after a boot or after any write-plus-fill. `scripts/ann_cliff.clj` reproduces this and prints the composition every number belongs to. **Warm up, then persist**: a read that fills vectors moves them, and a read never persists the graph, so without a paired `kb_persist` the next boot pays the sync again |
| `kb_embed` | optional `limit`, optional `model` (pinned id) | warm the vector cache: embed up to `limit` missing topoi; repeat until `remaining` = 0. With NO `limit` this call fills up to 2000 missing vectors (capped at 100 000) and binds the shared `*max-fill-per-call*` to that value for the call — **the 250 this row used to call the per-call budget is the IMPLICIT fill budget a semantic/hybrid `kb_search` or `kb_similar` spends, not this verb's absent-`limit` default**, which the code has set at 2000 since the warmup verb existed (re-read 2026-10-25; the row's figure was wrong, the observation wins). Reports `:embeddable` — how many pieces there ARE to embed — so `covered 0 / remaining 0 / embeddable 0` reads as "nothing embeddable" (an envelope-less `:block` indexes nothing, `zetesis/block-text`) rather than "done", with a `:hint` saying so. **Warming ends at the vectors**: pair the last call with `kb_persist` to carry the ANN graph too (see `kb_persist`), otherwise the first semantic query on the next boot rebuilds it. An explicit `model` is negotiated first (loud refusal when unserved/unpinned). Coverage converges over the **embeddable** set: a payload the backend rejects is skipped and reported under `:skipped` (`{topos reason}`, plus `:skipped-count`) instead of blocking the batch, so `remaining` reaches 0 with failures visible — never a silent zero. **A payload past the token budget is embedded from its PREFIX** (F22): the response reports `:truncated-count` and `:assessed` (its denominator) beside `:skipped`, because here `:skipped` stays 0 and coverage reads full while the vector covers only the first tokens — `kb_stats` carries the same count corpus-wide (`:vectors-truncated` / `:vectors-assessed`). **Reads warm too (F8/F21): a semantic/hybrid `kb_search` FILLS missing vectors on demand (bounded per call) and persists the sidecar, and `kb_similar` warms up to 250 vectors per call** — both spend the shared embedding budget and write derived data, so `kb_embed` is the DELIBERATE warm-up, not the only one. **`limit` is VALIDATED (`30424a0`)**: a positive integer or numeric string is accepted; a non-numeric, zero or negative value refuses `{:bad-limit <value>}` — the same typed shape every sibling answers, and it has held through the reply path since `91d87fb` (before that, `call-embed-tool`'s own catch formatted the message into a STRING cause). The report also names what it counted and where the storage lives: `:vectors-model`, `:vectors-tier-root`/`:vectors-tier-present`, and `:sidecar-path`/`:sidecar-present` (the noema sidecar beside the cosmos), so a shared tier's `remaining 0` is not read as a built sidecar |

## Writes (8) — every mutation routes through demiourgia

Errors are honest `isError` results: collisions refuse overwrite, dangling refs refused,
non-existent unlink errors. Nothing silent, nothing overwritten.

| Tool | Args | Semantics |
|---|---|---|
| `kb_admit` | `piece` (`{kind payload ...}`), optional explicit `topos` | admit hyle; returns the content-derived topos. Re-admission of identical essence is idempotent. A `piece` of kind `"grant"` is the **authority record** (`P2`) and is validated before it lands — see Grants above. **F20: an admitted `:block` (or `:source`) with no visible text is accepted and NO search mode can ever find it** — `dispatch/visible-text` is the one definition zetesis indexes by, and it reads `block.text` / a row's `cells` / `source.uri+license`, never the payload envelope (indexing the envelope is the bug F4 fixed). A hand-made `{"kind":"block","payload":"…"}` with no `"block":{"text":…}` is therefore a piece that exists and cannot be retrieved: supply the field, or ingest through Anagnosis (which derives it from the format) |
| `kb_link` | `from`, `to` | bidirectional syndesmos between EXISTING pieces; never dangling. `from`/`to` accept whole-piece topoi or `<topos>@off.len` span addresses (span refs materialized first). A GLOBAL end (`kosmos:<key-id>:<topos>`) is pre-resolved through the served koine registry before the link is written and stored as its BARE topos; the peer must hold the `:link` trust tier or the write refuses `{:insufficient-trust {:peer … :required :link :held …}}` with NO edge written, and an unresolvable end refuses `:unresolved-global-ref`. A fetched payload that is a `grant` REFUSES the write (`:imported-grant`) with no edge written — authority records never travel |
| `kb_unlink` | `from`, `to` (+ advertised `if-match`, `defer`) | structural correction only: pieces/provenance untouched; both directions removed; missing link = error. A global spelling is mapped to its bare topos (a remote-confirmed end is not in `:hyle`) |
| `kb_compose` | `title`, `refs[]`, optional `demiourgos`, `edition_of` | compose an arrangement for the document addressed stably by title+maker. That stable address is the document's **ORIGIN PIECE**, never a mutable slot: the origin is the `:syntagma` piece physically stored there, and every reader (`kb_hyle_get`, `kb_cite`, exports) treats it as one. Each EDITION is a piece at its own arrangement address, derived from the PARENT it is composed from (`edition_of`; the origin for a first composition) plus its own sequence — `sha256("arrangement|<parent-topos>|<sequence joined by \|>")` — which is exactly what `dispatch/topos-of` derives, so the write path and the boot boundary agree: composing a sequence **the same parent** already holds is idempotent (same address, cosmos value unchanged); composing a DIFFERENT one is an edit and is **refused without `edition_of`** with `{:collision {:doc :existing-arrangement :requested-arrangement :hint}}`. Pass `edition_of` (an arrangement of the same document) to mint the new arrangement at its OWN content address `sha256("arrangement|<parent-topos>|<sequence joined by \|>")`, committing to the arrangement it was edited from — the origin keeps rendering its own sequence. Two identical sequences composed from two DIFFERENT parents are TWO arrangements, both citable; "editing back to a held sequence finds it" now means "…finds it when edited from the SAME parent". Returns `topos`/`stable`/`edition`/`idempotent`/`edition-of` |
| `kb_fork` | `parent`, `piece`, optional `child-topos` | divergent ekdosis off parent; returns child topos + sibling alternatives. For an ARRANGEMENT parent the child must itself be an arrangement and its address derives from that arrangement (never the parent's own) — a non-arrangement piece is refused with `:child-topos-required`, so the parent can never self-loop. A **grant** parent may only be forked with a **grant**: that IS revocation (`P2`), and `verbs: []` is the full withdrawal |
| `kb_adopt_latest` | `doc`, `position`\|`ref`, `to`\|`latest`\|`leaf`, optional `why`, `demiourgos` | **S2 adoption**: RE-PIN one position of a document from the ref it holds to a named or latest descendant edition of it, and RECORD the act. The write is `replace-at`, so a NEW arrangement is minted (the origin keeps rendering the old ref, and the previous cosmos value is untouched), and an `:adoption` piece — content-addressed like any other hyle — is admitted and linked to the document origin, the from-ref and the to-ref. When the position holds an EXTENT participation, the re-pin keeps the SAME extent, validated in the adopted edition's visible text; an extent that edition does not have is refused with `{:extent-not-in-adopted-edition {:source … :off … :len … :from-ref …}}` and nothing is written. Target: `to` (explicit; must descend from the current ref) or `latest` (the single leaf of the ref's lineage — a diverged lineage is refused with `:ambiguous-lineage` unless `leaf` names one of its leaves; `:no-newer-edition` when the ref has no descendant). Re-adopting the identical move is idempotent. Returns `doc`/`edition`/`position`/`from`/`to`/`record`/`leaves` |
| `kb_transclude` | `source` | **transclude**: participate in an EXTENT of an existing piece — the same content at a new identity-transparent address (`sha256("methexis|<source>")` for a whole piece, `sha256("methexis|<source>|<off>|<len>")` for an extent), never a copy. `source` is either a whole-piece topos (the maximal extent) or an extent address `<topos>@off.len` (`off`/`len` are UTF-8 bytes into the source's VISIBLE text, the same space `kb_cite` quotes in). **The extent is validated here, at mint**: a missing source or an out-of-range extent refuses (`:missing-hyle` / `:bad-span`) and nothing is written. A spanned transclusion mints no span piece — the relation names its source and its extent, its address commits to that extent, and one extent is ONE relation however many arrangements hold it. The whole-piece path is byte-identical to before the ruling. |
| `kb_share` | optional `root`, `all=true` | export reachable subgraph as portable EDN (entries+links) for cosmoi transfer. Whole-universe export requires `all:true` confirmation — pass a root instead. **The closure follows the references an entry AUTHORED** — out-links, the derived children index, methexis/span sources, a `:syntagma`'s `:sequence` members and a piece's `:edition-of` — so **every reference the artifact carries resolves inside it** (a receiver boots green and is not left with a hole nothing names). A share rooted at an EDITION therefore carries the document it belongs to (its ancestors, and their other editions with them); a GLOBAL reference is dropped as before, and is the one declared unexportable case |

## Transport contract (what a host may rely on)

The HTTP endpoint implements MCP **2025-06-18 Streamable HTTP**
([transports](https://modelcontextprotocol.io/specification/2025-06-18/basic/transports),
[lifecycle](https://modelcontextprotocol.io/specification/2025-06-18/basic/lifecycle)) and
declares exactly that. `mcp/supported-protocol-versions` is the single source of truth;
the adapter enforces the rest:

| Behaviour | Guarantee |
|---|---|
| **Version negotiation** | `initialize` echoes the client's `protocolVersion` **when this server supports it**; otherwise it answers its newest supported version — `2025-06-18`. `2024-11-05` (the HTTP+SSE transport: a GET endpoint that MUST first emit an `endpoint` event) and `2025-03-26` (which requires accepting batch arrays) are **not** claimed, because this endpoint does not implement them |
| **`MCP-Protocol-Version` header** | unsupported value → **400**, carrying `{:supported [...] :requested "..."}` — for **any** method, checked before the method switch; **absent** header → accepted (the spec's backwards-compatibility default) |
| **`Origin`** | an **absent** Origin is allowed (curl, the repo's drivers, non-browser agent SDKs); a present one must be a **loopback** origin or the **same `host:port`** the request addressed; anything else → **403** (the spec's DNS-rebinding MUST). The same predicate guards the facade `/kb` endpoint (`transport/auth.clj`) |
| **Body** | **one** JSON-RPC message per POST; a batch array or any non-object → **400** (`-32600`), malformed JSON → **400** (`-32700`). A batch is never silently accepted |
| **Responses** | request → `200` + `application/json`; notification/response → **202** with no body; `GET` → `text/event-stream`; other methods → **405**; body over `KB_MAX_BODY_BYTES` → **413**; missing/wrong bearer token (when configured) → **401** |

**Not implemented, and not needed by a host:** sessions (`Mcp-Session-Id`), resumability
(`Last-Event-ID`), server-initiated messages on the GET stream, and batching — all optional
in the spec. A client that never receives a session id never sends one. Auth (`KB_AUTH_TOKEN`,
one static shared secret) and the bind guard are unchanged; there is still no TLS
(see [SECURITY.md](../SECURITY.md)).

## Minimal session

```jsonc
{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18"}}
{"jsonrpc":"2.0","id":2,"method":"tools/call",
 "params":{"name":"kb_admit","arguments":{"piece":{"kind":"payload","payload":"...","demiourgos":{"name":"ada"}}}}}
{"jsonrpc":"2.0","id":3,"method":"tools/call",
 "params":{"name":"kb_link","arguments":{"from":"<digest-a>","to":"<digest-b>"}}}
{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"kb_persist","arguments":{}}}
```

## Ask from any MCP client (no Clojure required)

`kb_ask` exists so that a client which knows nothing about this repository's
implementation can ask a question and get **cited** answers in one round trip.
Nothing below needs Clojure: it is JSON-RPC over the streamable-HTTP endpoint
(`KB_HTTP_PORT`, default 8080; loopback binds need no token, and methods other
than `initialize` must declare the protocol revision).

```bash
# start the server however you like; then, from ANY client:
curl -sS http://localhost:8080/mcp \
  -H 'Content-Type: application/json' \
  -H 'Accept: application/json, text/event-stream' \
  -H 'MCP-Protocol-Version: 2025-06-18' \
  -d '{"jsonrpc":"2.0","id":1,"method":"tools/call",
       "params":{"name":"kb_ask",
                 "arguments":{"query":"koine budgets depth fetches","limit":3}}}'
```

The result's text channel is EDN and its `structuredContent` is the same data as
JSON; each `hits[]` entry looks like

```jsonc
{"topos":"5c9a96b74746…","score":28.19,"kind":"block","snippet":"…",
 "citations":[{"document":"be4bc27bb8d7…","origin":"be4bc27bb8d7…",
               "title":"Is HTTP enough, or do we need our own layer 7?",
               "uri":"docs/research/transport-protocol.md",
               "role":"member","participation":31}]}
```

`uri` is the file the document was ingested from, `participation` is the position
inside that document, and a hit held by two documents carries two citations.
Semantic and hybrid modes answer the same shape; if no embedding backend is
reachable the response says so (`"degraded": true` plus `"cause"`) and the hits
are the lexical ones — an agent can always tell what it actually got.

## Server configuration

| Env var | Effect |
|---|---|
| `KB_COSMOS` | path selects backing store by shape: `.edn` → EDN, `.db` → SQL/SQLite, directory → Apothiki; set = writes persist |
| `KB_BACKEND` | force store type regardless of shape (`edn` \| `sql` \| `apothiki`) |
| `KB_PERSIST_MODE` / `KB_PERSIST_DEBOUNCE_MS` | durability strategy / debounce window (2000) |
| `KB_OLLAMA_URL` / `KB_EMBED_MODEL` | embedding backend for semantic modes (http://localhost:11434 / nomic-embed-text) |
| `KB_EMBED_DIGEST` / `KB_EMBED_DIM` | **F2c, optional**: pin the Ollama model — its `/api/tags` manifest digest (the weights identity) and dimension. The server then advertises/serves the pinned id `<name>@<sha256>`; without a digest it advertises the inert `<name>@unpinned` key (no pinned request matches it) and never probes the network at boot |
| `KB_EMBED_ONNX_MODEL_DIR` | **F2c1 — the DEFAULT since 2026-10-16**: the BUNDLED in-process embedding backend (ONNX Runtime 1.30.0 + a pure-Clojure WordPiece tokenizer) — a local directory holding the weights + `vocab.txt`, optionally `config.json` and an `embedding.edn` policy. **Semantic search works out of the box:** when this var is unset the provisioner's conventional cache directory (`$KB_EMBED_MODEL_CACHE`, else `<user.home>/.cache/kb-embed-models` — **the PROCESS USER's home**, see the warning after this table — then `bge-small-en-v1.5-int8`) is used **if it exists** — it becomes the registry default AND the session default, so `kb_search {mode semantic}` embeds in-process under that PINNED id with no `model` argument — and Ollama stays served as a fallback. Precedence: an explicit `KB_EMBED_ONNX_MODEL_DIR` wins over everything, including the opt-out (`KB_EMBED_ONNX=0`, since naming a directory is itself the explicit act) > `KB_EMBED_ONNX=0` > the conventional cache dir > nothing. With nothing provisioned and nothing set the behaviour is byte-identical to before the default: no bundled backend, the registry is Ollama alone, the session default stays the bare `nomic-embed-text` name. A directory that exists but is not provisioned is not "absent" — it resolves and then refuses loudly at load (remedy: finish provisioning, or `KB_EMBED_ONNX=0`). **A cache under another user's home is not found at all, and that failure is SILENT**: the boot falls back to Ollama-only with no warning and no error (a daemon/service account whose home never ran the provisioner is the usual case — set `KB_EMBED_MODEL_CACHE`). The model lives on disk: **no network at boot, no download, no system install** (the ORT artifact carries its own CPU natives for linux-x64 / linux-aarch64 / osx-aarch64 / win-x64 — there is none for macOS-x64), and the backend is model-agnostic (graph tensor names, pooling, budget and digests come from the policy, so another BERT-family export needs a directory, not a code change). Fetch/verify recipe: `scripts/kb_embed_provision.clj`. See docs/embedding-provisioning.md |
| `KB_EMBED_ONNX` | **F2c1, opt-out**: `0` (also `false` / `no` / `off`) ignores the conventional cache directory and keeps the pre-default behaviour — the Ollama registry alone, the bare `nomic-embed-text` session default, degraded semantic search without a reachable Ollama. The spelling matches `KB_CAS=1` / `KB_WAL=1` (there `1` enables; here `0` disables, any other value means "not set"). An explicit `KB_EMBED_ONNX_MODEL_DIR` still wins over it |
| `KB_EMBED_MODEL_CACHE` | **F2c1, optional**: the cache ROOT the conventional default is resolved under (default `<user.home>/.cache/kb-embed-models` — the PROCESS USER's home) — the same root `scripts/kb_embed_provision.clj --root` writes to. This is the fix for a service account that cannot see the operator's home |
| `KB_EMBED_ONNX_MAX_TOKENS` | **F2c1, optional**: the bundled model's EXPLICIT token budget (total sequence length, `[CLS]`/`[SEP]` included). Also settable as `:max-tokens` in `<dir>/embedding.edn`. There is deliberately no default — a tokenizer honouring a pinned `tokenizer.json` can silently truncate (mxbai pins `max_length=128`), so an absent budget is a loud refusal, never a guess |
| `KB_EMBED_ONNX_NAME` / `KB_EMBED_ONNX_WEIGHTS_SHA256` / `KB_EMBED_ONNX_VOCAB_SHA256` | **F2c1, optional**: override the bundled model's advertised name and the expected weights/vocab digests. The digest IS the fetch check: a different artifact is refused, naming expected and found. A SPLIT export (an `.onnx` plus external tensor data) verifies **both** files and pins the pair as one composite weights digest, so neither can drift unnoticed |
| `KB_EMBED_ONNX_INPUT_IDS` / `KB_EMBED_ONNX_ATTENTION_MASK` / `KB_EMBED_ONNX_OUTPUT` / `KB_EMBED_ONNX_TOKEN_TYPE_IDS` | **F2c1, optional**: the graph's tensor names, defaulting to mxbai's (`input_ids` / `attention_mask` / `token_embeddings`; no token-type ids). A bge-style BERT export declares `token_type_ids` as an input and refuses to run without it — set it and the backend feeds an all-zeros tensor of the sequence length. The names are verified against the graph when the model loads |
| `KB_EMBED_ONNX_EXTERNAL_DATA_FILE` / `KB_EMBED_ONNX_EXTERNAL_DATA_SHA256` | **F2c1, optional**: the external tensor-data file of a split ONNX export (defaults to `<weights-file>_data`) and its expected digest |
| `KB_KOINE_EDN` | **F2b**: the koine registry — an EDN map `{"<key-id>" {:path "cosmos.edn" :policy :default \| :allow-all :trust :untrusted \| :link}}` (inline EDN, or a path to an EDN file). **A boot reads the first source that applies**: `KB_KOINE_EDN` > `$KOSMOS_REGISTRY` (a path) > `$XDG_CONFIG_HOME/kosmos/cosmoi.edn` > `~/.config/kosmos/cosmoi.edn` > `{}` (empty: every `kb_resolve` refuses `:unknown-key-id`). `$KOSMOS_REGISTRY=off\|false\|no\|0` disables the conventional fallback (an explicit `KB_KOINE_EDN` still wins). A malformed file at any level THROWS at boot naming the file. A registered `:path` that does not exist is NOT a boot failure and NOT an empty cosmos: it refuses at resolve time with `{:stale-registry-entry {:key-id … :path … :missing true}}`, while the other entries keep working. Cosmos files are read once at boot (a snapshot). The two keys are ORTHOGONAL axes: `:policy` says what a peer may READ (disclosure), `:trust` — default `:untrusted` — is the operator-declared grant that permits cross-cosmos LINK AUTHORING (`:link`); `:allow-all` never implies trusted, an unknown tier throws at boot, and an untrusted peer's `kb_link` refuses `{:insufficient-trust {:peer … :required :link :held …}}` before any resolve runs |
| `KB_VECTOR_STORE` | **E5-central**: the embedding-vector TIER the server state holds as a VALUE (`store.vectier`), not a path. Selection: this variable (an explicit directory; the spelling `memory` selects the in-memory tier) > `$XDG_CACHE_HOME/kosmos/vectors` > `~/.cache/kosmos/vectors`. The tier is binary, append-only and MODEL-scoped (`<root>/vecstore/<model-hash>/`, raw fp64 via `store.vecstore`); a model pin change fills a new model directory and the old one is garbage. When the tier is durable the per-cosmos sidecar is FORMAT 3 and carries **index metadata only** (ANN graph, zetesis index, `:truncation`, `:model`/`:models`) — the vectors live in the tier. Legacy sidecars (bare-model and format-2 with `:vectors`) still read: their vectors are loaded and flushed into the tier on the next barrier. A boot with neither this variable nor a resolvable home gets the IN-MEMORY tier (tests, bare servers); the stdio/HTTP/CLI entrypoints pass the conventional root. The shipped image and `deploy/k8s.yaml` pin it to `/data/vectors` — the volume — because a format-3 sidecar keeps index metadata only and an ephemeral tier would refill after every restart. Derived data only — deleting the tier leaves every cosmos verifying; semantic search degrades (flagged) without a backend and a refill restores it |
| `KB_PRINCIPALS_EDN` | **P1**: the principals the MCP surface trusts — an EDN map `{"<id>" {:kind :operator \| :agent :key "ed25519:<base64url SPKI>" :on-behalf-of "<operator id>" :autonomy :interactive \| :autonomous :enabled true}}` (inline EDN, or a path to an EDN file; the **same grammar and reader** as `KB_KOINE_EDN`). Absent/blank = **no** principal configured, so the loopback dev path is unchanged (writes need no signature). Malformed config **throws at boot**, key material included: a spec that is not a key of the declared algorithm is refused there, not at the first write. Public keys only — the server never holds a private key. Revocation is `:enabled false` plus a restart (the table is read once at boot). The `:kind` is load-bearing for GRANTS: only an `:operator` record may mint or supersede a grant (`:not-an-operator`), so an agent must be declared `:kind :agent` — a declaration with no `:kind` is an operator. See §Identity/SECURITY.md. **Grants (`P2`) name verified principal ids**, so a grant can never match an unverified caller: with a grant in force and no principals configured (or none matching), the unverified dev path is CLOSED rather than waved through |
| `KB_WAL` / `KB_WAL_MAX_OPS` | **R4, opt-in**: write-ahead op-log beside the base artifact — every write appends one `{gen op args}` record instead of rewriting the whole snapshot; auto-checkpoint after N pending ops (default 1000). Persist modes become compaction policy |
| `KB_HTTP_PORT` | HTTP transport port (default 8080) |
| `KB_HTTP_HOST` | HTTP transport bind interface (default `localhost`). A non-loopback host is refused at startup with a loud error unless `KB_AUTH_TOKEN` is set |
| `KB_AUTH_TOKEN` | optional static shared token: when set, both HTTP adapters require an exact `Authorization: Bearer <token>` header on every request (missing/wrong → HTTP 401). Never logged; a single shared secret with no rotation or per-user identity |
| `KB_MAX_BODY_BYTES` | request-body cap for the HTTP transports (bytes; default 8388608 = 8 MiB). Over-cap requests are refused with HTTP 413 |
| `KB_EMBED_INTERVAL_MS` | **R3, opt-in**: start the background embedder, draining missing vectors every N ms off the request thread; unset keeps request-time budgeted fills as the only fill path. Failures surface in `kb_stats`-adjacent `[:noema :background-last]`, never crash the worker |
| `KB_KUBO_RPC=1` | enable Kubo/IPFS roundtrip tests-pathway |

A practical bulk-loading cadence with the worker on: let it drain while
admitting (`defer:true` writes + `kb_persist` barriers), and skip explicit
`kb_embed` loops entirely — coverage converges without blocking any read.

Knobs for scripts: `mcp/*max-fill-per-call*` (embed budget per call AND per
worker cycle, default 250), `mcp/*embed-chunk-size*` (texts per injected
embedder call, default 16 — a chunk failure falls back to per-text embedding
so one bad payload cannot roll back its siblings),
`mcp/*ann-enabled* false` (A/B the ANN against linear scan).
`noema-client/*max-input-chars*` (default 6000) caps each text before the
transport; on the model's context-length error the slice is halved down to
`noema-client/min-input-chars` (500), and a payload still rejected at the
floor is recorded as skipped.

### Upgrading a deployment that already had a vector cache

**A provisioned cache CHANGES THE MODEL SILENTLY on the next boot** — that is the
consequence of making the bundled backend the default, and it is worth knowing before
an upgrade, not after:

* the vector cache **re-keys** to the bundled pin (measured on the dogfood cosmos:
  `covered 3,449 → 0`); the old vectors are **not reused** — by design, since the pin
  commits to runtime/weights/tokenizer/pooling/budget/dimension and a different pin
  means a different model;
* vectors from a DIFFERENT model mean **rankings change** — same query, different order
  and different scores, with no error anywhere;
* the first searches pay the fill (bounded per call, flagged `:indexing`) and the
  **one-time ANN build** — measured 79 s here once the whole 3.4k-piece cache was full
  (4.4 s over a partial fill in an independent review run) — unless you warm
  deliberately: `kb_embed` to `remaining 0`, one query, then `kb_persist` (see the two
  rows above);
* **the remedy for an operator who wants the old behaviour is `KB_EMBED_ONNX=0`**
  (unset `KB_EMBED_ONNX_MODEL_DIR` too — an explicit directory that does not exist is
  refused LOUDLY, it is not a way to opt out), which restores the Ollama registry and the
  bare `nomic-embed-text` session default exactly as before.

The conventional cache directory is resolved under **the PROCESS USER's home**
(`user.home`), not a repository or system path: a daemon, systemd unit or container
whose account never ran `scripts/kb_embed_provision.clj` will not find it and **silently
falls back to Ollama-only** (no warning, no error — see the note under
`KB_EMBED_ONNX_MODEL_DIR`). `KB_EMBED_MODEL_CACHE` is the remedy: point it at the
directory that was actually provisioned.

A directory that exists but is **not fully provisioned** is worse than an absent one on
purpose: it resolves and then **refuses loudly at boot** (artifact digest, token budget,
graph I/O) instead of serving wrong vectors. Remedy: finish the provisioning run
(`scripts/kb_embed_provision.clj` re-verifies and downloads what is missing), or
`KB_EMBED_ONNX=0`.

Two **stderr** notices exist to make this debuggable without becoming noise (stdout is the
JSON-RPC channel; both are one line and the response shape never changes):

* a boot with `KB_EMBED_MODEL_CACHE` set whose conventional model directory is absent prints
  one line naming that directory and the remedies — the failed-intent case (a daemon whose
  home was never provisioned), which is otherwise a SILENT fallback to Ollama-only. A boot
  with no cache root configured prints nothing, and neither does one where the opt-out is
  deliberate;
* the FIRST semantic/hybrid search that degrades in a process prints one line with the same
  remedies (once per process, never per request) — a warning that fired on every backendless
  boot would be noise on the dev and CI paths, which is exactly where it must stay quiet.

State-shape note for drivers: `handle-line`/`rpc-handle` expect
`{:cosmos … :noema … :store …}`, not a bare cosmos.
