# Koine UAT — K1–K8 against two real stores

**Seat:** `research-cosmos-researcher@knowledgebase`, row
`qitem-20261018114824-abe2a2c779522319` (grand supervisor, on the director's decision).
**Date:** 2026-10-18. **Tree at measurement:** `KnowledgeBase` `509bee2` (moved during the run:
`a9cd804` → `1ea5e84` → `3a41413` → `509bee2`; every response below is from the code at boot time
of its own process, and the semantics exercised did not change).

**What was run:** the designed battery, not a new one — `koine-plan.md` and `koine-evidence.md` in
`~/apps/agent-message-board/docs/`, and the K-list in
`missions/message-board/slices/04-koine-resolve/SPEC.md`. Two disposable stores were built
**through the MCP surface** (`mcp.build-state` + `mcp.handle-line`; the same entry point the stdio
server, the HTTP adapter and the `cosmos` CLI use — no store file was written by hand).
**`target/kb-dogfood/cosmos.edn` was never opened or touched.**

---

## 0. Fixtures — how they were built, and what they contain

Both stores were populated by `kb_admit` / `kb_link` over stdio JSON-RPC
(`clojure -J-Xmx3g -M -m knowledgebase.mcp`, `KB_EMBED_ONNX=0`), one process per store.

**Operator-declared key ids** (64 lowercase hex, chosen for this UAT — they are labels, not
addresses, and nothing here is cryptographically verified):

```
peer  key-id  1ef36b9315328eb5207eb9cacdaeccd327038d1eb716d6f72e14f2fc8f792d55
third key-id  e9dcadb30dc698a3318fc873b65c85b662365c674eeae50e74db93da7f28933f
```

**Peer store** — `target/koine-uat/uat-peer.edn` (1,145 bytes, **3 topos**:
2 blocks + 1 methexis, 1 link arc):

| piece | kind | topos (from the `kb_admit` response) |
|---|---|---|
| peer root | block | `2cdf6d1712c2dff1dd4c4dbf44db7a2bfb34517bafdb778444ca52fe92666102` |
| peer plain | block | `7e70a3a354de0cf31add403ff1752997678e3aa7d8121de58a3374c13ce94230` |
| peer transitive | methexis, `:source "kosmos:<third>:aaaa…"` | `073bd64907c363046d772b9741c070db9426369a03426f632fedf38e096084b1` |

`kb_link` tied peer-root → peer-transitive (`{:from "2cdf…", :to "073b…"}`, `isError false`).

**Served stores** (three, because a grant closes anonymous reads once it lands — see §4.3):

| store | bytes | topos | contents |
|---|---|---|---|
| `uat-served.edn` | 2,700 | **5** (4 `:block` + 1 `:grant`) | 2 built blocks, peer-root materialized in K2, peer-plain materialized by the run whose malformed grant was refused (§4.2 — it resolved before any grant existed), 1 `:grant` |
| `uat-served2.edn` | 444 | **2** | 1 block + 1 `:grant` for `someone-else` (K7b variant B) |
| `uat-served3.edn` | 307 | **1** | 1 block — the clean K8 baseline |

Served root `8452d280626f9b10759741bc17ba0989a7972c222bfb754e25c6e5edb4cf8d5e`; served local
`c051af929b2a6f41f37aba5a309e40efc0068c082a75c7ed0130d9b687f6b3b1`; served3 root
`4d569069157eb42461bf7265e831329c6333dd7dc79616c0c4c45bc6e4b99961`.

## 1. The registry, exactly as used

`KB_KOINE_EDN` (inline EDN; `:path` absolute, as the operator recipe requires):

```clojure
{"1ef36b9315328eb5207eb9cacdaeccd327038d1eb716d6f72e14f2fc8f792d55"
 {:path "/home/example/KnowledgeBase/target/koine-uat/uat-peer.edn"
  :policy :allow-all}}
```

Variants, each requiring a fresh process (the registry is read **once at boot**):
`:policy :default`; `:trust :link`; and `{:path "<…>/does-not-exist.edn" :policy :allow-all}`.

## 2. Verdicts

| # | assertion (the task's numbering) | verdict |
|---|---|---|
| **K1** | report-only resolve: pieces at the bare topos, provenance names the peer, stats present, served cosmos unchanged | **PASS** |
| **K2** | `materialize: true` admits exactly one piece, `kb_hyle_get` finds it, `kb_stats` rises by 1 | **PASS** |
| **K3** | `{"fetches": 0}` → `:budget-exceeded {:budget :fetches :limit 0 :actual 1}`, no partial window | **PASS** |
| **K4** | root failures: bare topos, garbage, unknown key-id, absent topos, absent peer path | **PASS** (5/5) |
| **K5** | transitive refusal: an unknown third key appears in `:refusals` while the root still resolves; a `:policy-denied` variant | **PASS** |
| **K6** | principals split: report-only succeeds unsigned, `materialize` refuses `:unauthenticated` | **PASS** |
| **K7** | trust gate `:insufficient-trust` (**task's K7**) **and** the grant gate `:not-granted` (**the SPEC's K7**) | **PASS** (both) |
| **K8** | report-only mints nothing: no new topos, no new link arc, no `:materialized` key | **PASS** |

**Numbering caveat, recorded rather than papered over.** The task names K7 as the trust gate
(`:link` missing → `:insufficient-trust`); the app SPEC names K7 as the grant gate and K8 as "the
app never mints authority". Both readings are executed below as **K7a** (trust) and **K7b**
(grants); K8 is measured as the served store's topos/arc count before and after a report-only
resolve.

## 3. The calls and the responses

Every address below is quoted from a response. Responses are trimmed to the keys that carry the
assertion.

### K1 — report-only, and the served cosmos does not move — PASS

```
kb_stats                    -> {:topos 2, ...}
kb_resolve {ref: "kosmos:1ef3…:2cdf…"}
   isError false
   :root   "kosmos:1ef3…:2cdf…"
   :pieces {"2cdf…" {:kind "block" :payload "peer root piece — the remote side of the Koine UAT" …}}
   :provenance {"2cdf…" {:from "1ef3…" :ref "kosmos:1ef3…:2cdf…" :policy "allow-all"
                         :requester "anonymous" :fetched-at 1792324275109}}
   :stats  {:fetches 1 :bytes 112 :handlers ["1ef3…"]}
   :refusals {}
kb_stats                    -> {:topos 2, ...}
```

### K2 — materialize is the one write — PASS

```
kb_stats                                       -> {:topos 2}
kb_resolve {ref: …, materialize: true}
   :materialized {:admitted 1, :persisted true}
kb_stats                                       -> {:topos 3}
kb_hyle_get {topos: "2cdf…"} -> {:kind "block"
                                 :payload "peer root piece — the remote side of the Koine UAT"}
```

### K3 — budget refusal, no partial window — PASS

```
kb_resolve {ref: "kosmos:1ef3…:2cdf…", budgets: {"fetches": 0}}
   isError true
   {:status :error
    :cause {:budget-exceeded {:budget :fetches, :limit 0, :actual 1,
                              :ref "kosmos:1ef3…:2cdf…"}}}
```

No `:pieces`, `:metadata` or `:provenance` key is returned on the error path.

### K4 — four root failures plus a dead registry path — PASS

```
{ref: "2cdf…"}                                  -> {:not-a-global-ref {:ref "2cdf…"}}
{ref: "not-a-ref"}                              -> {:invalid-ref {:ref "not-a-ref"}}
{ref: "kosmos:0000…0000:2cdf…"}                 -> {:unresolved-global-ref {:key-id "0000…"
                                                    :topos "2cdf…" :reason :unknown-key-id}}
{ref: "kosmos:1ef3…:bbbb…"}                     -> {:unresolved-global-ref {:key-id "1ef3…"
                                                    :topos "bbbb…" :reason :absent}}
```

**Absent peer path:** with `:path "<…>/does-not-exist.edn"` the server **boots** (no throw) and the
same resolve answers `:unresolved-global-ref … :reason :absent`. This reproduces the evidence
memo's L9 note: a well-formed but dangling `:path` is not a boot failure; it is a peer that holds
nothing.

### K5 — transitive refusals — PASS

Two different transitivity facts, and the first construction **did not work**, which is itself the
semantic to record:

- **A peer-local link is a BARE ref and is not followed.** Resolving peer-root (which links to
  peer-transitive) returned `:refusals {}` — `followable-refs` keeps only global refs, and a link
  between two pieces *inside* the peer is bare. That is the documented rule ("Bare refs stay inside
  the remote universe"), measured.
- **A structural pointer to a global ref IS followed.** Resolving the methexis itself
  (`kosmos:1ef3…:073b…`, whose `:source` is `kosmos:<third>:aaaa…`) returned `isError false` with:

```
:pieces   ["073b…"]
:stats    {:fetches 1 :bytes 198 :handlers ["1ef3…"]}
:refusals {"kosmos:e9dc…:aaaa…"
           {:status :error
            :cause {:unresolved-global-ref {:key-id "e9dc…" :topos "aaaa…"
                                            :reason :unknown-key-id}}}}
```

The root resolved and the third key was refused **inside the report** — exactly K5.

**Policy-denied variant** (`:policy :default`): the root resolves its metadata, the payload is
refused, `isError false`:

```
:metadata ["2cdf…"]   :pieces []   :refusals {"kosmos:1ef3…:2cdf…"
   {:cause {:policy-denied {:key-id "1ef3…" :topos "2cdf…" :aspect "payload"
                            :policy "default"}}}}
```

### K6 — principals split — PASS

`KB_PRINCIPALS_EDN` with one operator principal (a UAT key, generated for this run — not an
operator credential in use):

```clojure
{"op1" {:kind :operator :key "ed25519:MCowBQYDK2VwAyEAI-Zy2sT6Zx5hHnh2K-5pzSMzyiTuwfOg_NVba0PzxqM"}}
```

```
kb_resolve {ref: …}                      -> isError false, :requester "anonymous",
                                            :pieces ["7e70…"]
kb_resolve {ref: …, materialize: true}   -> isError true
                                            {:unauthenticated {:op "kb_resolve"}}
```

The read is ungated; the write is gated. That is the split.

### K7a — the trust gate — PASS

Registry with the default `:trust` (`:untrusted`), `kb_link` whose `to` end is in the peer cosmos:

```
kb_link {from: "c051…", to: "kosmos:1ef3…:2cdf…"}
  isError true
  {:insufficient-trust {:peer "1ef3…", :required :link, :held :untrusted}}
kb_stats -> :topos 3, before and after (nothing landed)
```

**Control:** with `:trust :link` the same call succeeds —
`{:from "c051…", :to "2cdf…", :persisted true, :version 1}`. Disclosure (`:allow-all`) did **not**
imply trust; only the declared `:trust :link` did.

### K7b — the grant gate (the SPEC's K7) — PASS

A grant is a piece whose **record lives under `:payload`** (see §4.2). Grant for `anonymous`,
`["read"]`:

```
kb_resolve {ref: "kosmos:1ef3…:7e70…"}                     -> isError false, :pieces ["7e70…"]
kb_resolve {ref: …, materialize: true}                     -> isError true
  {:not-granted {:op "kb_resolve", :needs :write, :requester "anonymous",
                 :target "local", :held #{:read},
                 :required {:kind :grant
                            :payload {:grantee "anonymous" :target "local" :verbs ["write"]}}}}
```

Grant for `someone-else`, `["read"]` (on `uat-served2.edn`), report-only:

```
kb_resolve {ref: …} -> isError true
  {:not-granted {:op "kb_resolve", :needs :read, :requester "anonymous",
                 :target "local", :held #{},
                 :required {:kind :grant
                            :payload {:grantee "anonymous" :target "local" :verbs ["read"]}}}}
```

And the gate is not limited to `kb_resolve`: on that store even `kb_stats` refuses
`{:not-granted {:op "kb_stats" :needs :read …}}`. Once a grant exists, the read axis is closed for
everyone it does not name — the horizon reading this seat's brief warns about, demonstrated.

### K8 — the app mints nothing — PASS

Clean store (`uat-served3.edn`, one block, built through `kb_admit`):

```
kb_stats                                  -> {:topos 1, :link-arcs 0}
kb_resolve {ref: "kosmos:1ef3…:7e70…"}    -> isError false; :pieces ["7e70…"];
                                             no :materialized key
kb_stats                                  -> {:topos 1, :link-arcs 0}
```

Report-only is pure: no topos, no link arc, no `:materialized`. The resolve path issues no
`kb_admit`, no `_kb_request`, no grant and no registry write — the only write verbs named in this
entire run are the fixture-building `kb_admit`/`kb_link` and the deliberate materialize in K2.

## 4. Caveats the plan did not anticipate

1. **A peer-internal link does not trigger transitivity.** `followable-refs` follows structural
   pointers and *global* links only; a link between two pieces in the same peer is a bare ref and
   is correctly not followed. To exercise K5 the ROOT must be the piece that carries a global
   pointer (here, a `:methexis` whose `:source` is a global ref). A UAT that assumes "linked to"
   implies "followed" would silently measure nothing — this run did, once, before correcting.
2. **The grant record is the piece's `:payload`, not the piece.** The shorthand in `AGENTS.md`
   (`{:grantee … :target "local" :verbs ["read"]}`) is the **payload** map. Admitting
   `{:kind "grant" :grantee … :verbs […]}` at top level is refused
   `{:bad-grant {:got nil :reason :not-a-map}}` — a good refusal (no silent hole), and a shape a
   fixture builder must know.
3. **A refused grant leaves no gate, so a later materialize in the same run still writes.**
   The first K7b attempt admitted a malformed grant (refused, no write), then materialized — and
   with no grant in force that write succeeded, adding a fourth block to `uat-served.edn`. The
   fixture is honest about it (the store's `by-kind` is `{:block 4 :grant 1}`); a fixture builder
   must check the grant's admission response, not assume it landed.
4. **One grant closes the store.** The three served stores exist because a `:read` grant for
   `anonymous` made `uat-served.edn` readable but not writable, and the `someone-else` grant made
   `uat-served2.edn` unreadable even for `kb_stats`. There is no "remove the grant" verb short of a
   superseding fork; disposable stores are the right fixture.
5. **The principal key is the full SPKI DER, base64url.** The raw 32-byte Ed25519 public key is
   refused `:bad-key-encoding`
   (`java.security.InvalidKeyException: DerInputStream.getLength(): lengthTag=102, too big`).
   `openssl pkey -pubout -outform DER | base64` is the working recipe; a `tail -c 32` truncation is
   not.
6. **The registry is boot-time.** Every policy/trust/path variant needed its own process; a changed
   peer file also needs a restart (the shard is restored once at registry build).

## 5. What this does and does not prove

**Proves, against two local stores built through the surface:**

- Report-only resolution returns remote pieces at their bare topoi with per-piece provenance naming
  the peer key-id, and leaves the served cosmos byte-identical in composition.
- `materialize: true` is the one write, admits exactly what it reports, persists, and makes the
  remote piece locally addressable.
- Budget exhaustion is typed, total, and never yields a partial window.
- Root failures are typed and distinguishable: `:not-a-global-ref`, `:invalid-ref`,
  `:unknown-key-id`, `:absent`.
- A transitive unknown peer is a refusal **inside** an otherwise successful report, not a failure
  of the root.
- Principals separate reads from writes: unsigned reads succeed, unsigned materialize refuses
  `:unauthenticated`.
- Trust and disclosure are orthogonal: `:allow-all` alone refuses a cross-cosmos link
  (`:insufficient-trust`); only `:trust :link` permits it.
- A grant in force turns the gate on for *every* call, reads included, and its refusal is
  self-describing (`:not-granted`, not `:insufficient-trust`).

**Does NOT prove:**

- **Nothing about a network peer.** Both cosmoi are local EDN files read by
  `store.koine`'s local-file handler. No `CosmosHandler` over HTTP exists in this tree (F2c is not
  built), so latency, authentication of the peer, transport failure, and remote key-id
  verification are all untested — and the key-id is operator-declared, not cryptographically
  verified.
- **Nothing about a signed write.** The K6 principal was configured but never used to sign; Python's
  stdlib cannot produce the Ed25519 possession proof, which is why the app's materialize is a
  negative test rather than a feature.
- **Nothing about a real grant lifecycle** beyond the dev-path admission used as a fixture: no
  fork/revocation, no `:write` grant exercised successfully.
- **Nothing about the dogfood corpus.** These stores are disposable fixtures under
  `target/koine-uat/`; the 12k-piece store was not read.

## 6. Reproduction

Stores are left in place under `target/koine-uat/` (`uat-served.edn`, `uat-served2.edn`,
`uat-served3.edn`, `uat-peer.edn`). The driver was a throwaway Python script outside the repo
(`/tmp/kuat/`): one `clojure -J-Xmx3g -M -m knowledgebase.mcp` process per session, JSON-RPC lines
on stdin, `KB_COSMOS` + `KB_KOINE_EDN` (+ `KB_PRINCIPALS_EDN` for K6) in the environment. No repo
code was changed and no `src/` file was touched.
