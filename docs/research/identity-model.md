# Identity — Prosopon, possession proof, canonical request (P0 core + P1 wiring + P2 grants)

*Status: **P0, P1 and P2 are LANDED** — implemented, tested, and wired to the MCP
surface. The config-shape question §3.1 left open was settled by the maintainer: **a
principals file, `KB_PRINCIPALS_EDN`, on the `KB_KOINE_EDN` idiom** (§3.1, §6), and
§8's P2 grant slice is in (§8 P2, §11): grants are **operator-local records** —
pieces of kind `:grant` — and the refusal cause is `:not-granted`, not the peer-tier
gate's `:insufficient-trust` (§11.2). Every claim about existing behaviour cites
`file:line`. Reasoned claims are `[INFERENCE]`.*

**Scope.** This is the P0 slice of [`security-hardening-spec.md`](security-hardening-spec.md)
§13.2 — "identity + possession proof (Ed25519, no dep); a verified requester replaces
`:anonymous` on writes; agent keys distinct from operator keys — nothing else is
enforceable without it" — and the enforcement floor its §13.3 names. Its §12.1 chose option
**B** (per-agent keys + possession proof); §12.4-D requires a monotonic counter *beside* a
wall clock because "timestamps alone do not create an audit trail".

**Companion documents.** [`koine-permission-model.md`](research/koine-permission-model.md)
is the authorization-*granularity* companion: its M1 identity ladder
(anonymous < bearer holder < identified principal < verified cosmos key < mutually paired)
is what this document lands the middle rungs of, and its open questions Q3 (grant
scope), Q5 (who is "a user" when the actor is an agent), Q7 (enforcement point), Q9 (budget
unit) and Q11 (is the local surface in scope) are answered or deferred explicitly below.
Q11 is answered in two steps: **P1 gated WRITES only** on the MCP surface; **P2 (landed)
gates both axes** — once a grant is in force the local surface is deny-by-default, so an
ungranted READ refuses too (§11).

> **Both owed cross-references are now written.** (1) `GLOSSARY.md` gained the
> **Prosopon** entry (etymology, the operator-agent split, and the code that implements it).
> (2) `security-hardening-spec.md` §13.2 points here for the identity row it ordered. The
> concurrent rename pass has committed, so no citation in this document is left dangling for
> that reason.

**Name — CONFIRMED.** **Prosopon (πρόσωπον)** — the mask, the persona, hence the legal
person — is the decided term for the authenticated principal. It is used throughout this
document and in the pure core's docstrings. (The design *around* the name remains subject to
this document's status line.)

---

## 1. The principal model

A **Prosopon** is a named principal behind a request. There are exactly two kinds, and the
distinction is load-bearing:

| Kind | Who | Key | `:on-behalf-of` | `:autonomy` |
|---|---|---|---|---|
| **operator** | a named human, or an account that owns a cosmos | its own keypair | **forbidden** (an operator acts for itself) | absent |
| **agent** | software acting for an operator | **its own, distinct** keypair | **required** — the operator's id | `:interactive` (a human is driving) or `:autonomous` (runs unattended) |

**Why agents get their own keys.** A compromised agent must be revoked *without rotating the
operator's key*. Revocation is therefore "disable one record" — the honest, cheap lever —
rather than a key-rotation event that touches every peer's trust. The tests pin the
separation (`principals-parse-and-derive-key-ids`: the agent's key-id differs from the
operator's).

**Why the binding is mandatory and checked twice.** An agent's authority is *derived* from
its operator, so the binding is (a) validated at config time
(`:missing-on-behalf-of`, `:unknown-delegate`) and (b) re-checked at verify time against the
*current* record (`:on-behalf-of-mismatch`). The second check is not redundant: a config
change that re-points an agent to a different operator must not silently validate requests
signed under the old delegation.

**Delegation depth.** At P0 depth is exactly one: an agent may not name another agent, and an
`:on-behalf-of` target must resolve to an operator **in the same principals file**
(`parse-principals` resolves the whole map before accepting any agent). Sub-delegation is a
P1 concern, where it belongs with grants and an explicit `:delegable?` flag
(`koine-permission-model.md` §4.3). This is a deliberate narrowing, not an oversight.

**On-behalf-of on the wire.** A request always carries `on-behalf-of`: the operator's id for
an agent, or the literal `-` for an operator. It is committed inside the signature, so the
delegation claim is non-repudiable in the artifact rather than a server-side inference.

**Who answers permission question Q5** (`koine-permission-model.md` §7): the grant names the
**agent** (the principal that signs), while the audit records **both** — `:principal` and
`:on-behalf-of`. The wire carries both, and the P0 result echoes both
(`{:principal <Prosopon> :on-behalf-of <id|nil>}`), exactly as that document requires.

**What a Prosopon record holds** (EDN-printable, no embedded key objects):

```clojure
{:id "ada/scribe"            ; stable principal id
 :kind :agent
 :on-behalf-of "ada"         ; nil for an operator
 :autonomy :interactive      ; :interactive | :autonomous; nil for an operator
 :enabled? true              ; the revocation lever
 :alg "ed25519"              ; from the key spec, never from the request
 :key "ed25519:<base64url>"  ; the cosmos-id key grammar, reused verbatim
 :key-id "<64 hex>"}         ; = cosmos-id/key-id of those bytes
```

The `:key-id` is **the same fingerprint `knowledgebase.cosmos-id` mints**
(`cosmos_id.clj:28-32`), so an operator that owns a cosmos shares one identity space with it
— a principal id and a CosmosId are comparable values rather than two naming systems.

---

## 2. The canonical request encoding (byte-exact)

**This is the load-bearing artifact.** It is ONE line of UTF-8 with a fixed field order and
no trailing newline:

```
kb-request|v=1|principal=<id>|on-behalf-of=<id|->|op=<op>|args=<64-hex>|target=<target|->|nonce=<base64url>|ts=<epoch-seconds>|transport=<stdio|http>
```

A worked example (the exact string the tests recompute independently):

```
kb-request|v=1|principal=ada/scribe|on-behalf-of=ada|op=hyle.admit|args=<sha256 hex of the canonical args form>|target=local|nonce=YWFhYWFhYWFhYWFhYWFhYQ==|ts=1700000000|transport=stdio
```

`canonical-request-bytes` is defined as exactly `(.getBytes <that string> UTF-8)`. **The
bytes signed are the UTF-8 encoding of the string above and nothing else** — no length
prefix, no header, no JSON wrapper.

### 2.1 Fields, alphabets and requiredness

| # | Field | Required | Alphabet / rule |
|---|---|---|---|
| 0 | literal `kb-request` | yes | fixed |
| 1 | `v=1` | yes | format version, fixed |
| 2 | `principal=<id>` | yes | `[A-Za-z0-9._@/-]{1,128}` |
| 3 | `on-behalf-of=<id|->` | yes | the id alphabet, or the literal `-` |
| 4 | `op=<op>` | yes | `[A-Za-z][A-Za-z0-9._-]{0,63}` (the keyword's `name`) |
| 5 | `args=<64 hex>` | yes | lowercase SHA-256 hex of the canonical args form (§2.2) |
| 6 | `target=<target|->` | yes | `[A-Za-z0-9._:@/-]{1,256}`, or the literal `-` |
| 7 | `nonce=<base64url>` | yes | `[A-Za-z0-9_-]{16,126}={0,2}` |
| 8 | `ts=<epoch-seconds>` | yes | non-negative integer, ≤12 digits |
| 9 | `transport=<stdio|http>` | yes | exactly `stdio` or `http` |

**Every field is required.** An absent field and a nil field are both refused with
`:missing-field`; a present-but-out-of-alphabet value with `:bad-field`. That is what makes
*absent* and *nil* — and *empty string* — impossible to conflate inside a signature.

### 2.2 The byte-level decisions, and why

| Decision | Choice | Why |
|---|---|---|
| **Encoding** | UTF-8 | the repo's only string encoding (`topos.clj:17-21`, `store/atomic.clj:51`) |
| **Separator** | `\|`, `key=value` in a FIXED documented order (not sorted) | the precedent is `knowledgebase.embedding`'s pinned-id canonical string: "Fixed field order, so equal components always produce equal strings" (`embedding.clj:61-63`) |
| **Ambiguity of `\|`** | **never escaped** — removed by *validation*: every alphabet excludes `\|` and the field names come from a closed set | escaping would add a state machine an independent implementer could get wrong; a closed alphabet is checkable and is asserted by `canonical-request-refuses-incomplete-requests` (`"ada\|scribe=1"` → `:bad-field`) |
| **`args`** | a SHA-256 digest of the canonical args form, not the args inline | keeps the signed line short and commit-free of transport encoding; the digest is the same construction `topos/of` uses for content (`topos.clj:23-29`), so an implementer reuses it |
| **Absent vs nil** | both refused (`:missing-field`); **no optional field** | mirrors `ref/canonical`'s shortest-form discipline where it applies (an absent slot adds no key — `ref.clj:56-64`) by ensuring the canonical line is *total*: there is never a slot whose absence must be inferred |
| **Version** | `v=1` is the second token | a future field must bump it; a verifier can refuse an unknown version rather than mis-parse |
| **Algorithm** | **absent from the request** | the alg comes from the Prosopon record (§3). A message-supplied `alg` is the classic JOSE algorithm-confusion footgun; removing the field removes the class |
| **`target`** | committed **verbatim**, not canonicalized | the caller supplies the canonical form. Stated as an honest limit: two spellings of the same target produce two signatures; the encoder refuses to guess |

### 2.3 The canonical argument form

`canonical-args-form` is recursive and order-independent:

| Value | Form |
|---|---|
| map | `{k v, k v}` — entries **sorted by the printed key**, joined `", "` |
| set | `#{a b}` — members **sorted**, joined `" "` |
| vector / list | `[a b]` |
| string / keyword / symbol / number / boolean / char | `pr-str` |
| **nil, anywhere** | **refused** — `:nil-in-args` |
| anything else | refused — `:unsupported-args-value` |

Worked example (asserted verbatim by `args-digest-matches-an-independent-sha256`):

```
{:defer true, :piece {:kind :block, :payload "x"}}
```

`args-digest` is the lowercase SHA-256 hex of that string's UTF-8 bytes.

**Deliberate departure from `ref/canonical`.** A nil *inside* args is refused rather than
dropped, and sets are sorted rather than left in hash order. A ref is an address, where the
shortest form **is** the identity; a request is a signed statement, where "`{:a nil}`" and
"`{}`" collapsing to one digest would let a signature over one verify the other. The
inspection test is `canonical-args-form-is-order-independent`.

### 2.4 Nonce and the bounded timestamp window

`verify-request` takes `:now` (epoch seconds, **required**) and `:window`
(default `120`), and refuses a request whose `|now − ts| > window` with
`:stale-request`.

**A timestamp alone is not sufficient**, and the design says so explicitly rather than
implying it: inside the window an attacker who captures a signed request can replay it
*verbatim* — the signature still verifies, the timestamp is still fresh. So the verifier
also consults a nonce cache, `:seen` (a set of `[principal nonce]`), and refuses a repeat
with `:replay`. The test is `replay-protection`.

Two consequences, both deliberate:

- **`:seen` is an input, not hidden state.** The namespace is pure: the caller supplies the
  cache, so there is no silent no-op and no ambient mutation. Omitting it is
  `:missing-seen`, never "replay checking disabled".
- **The signature is verified BEFORE `:seen` is consulted.** Otherwise an unauthenticated
  forger could poison another principal's cache by sending unsigned requests carrying that
  principal's id and a fresh nonce. The check order (§4) makes this structural.
- The cache is keyed by `[principal nonce]`, so a nonce burnt by one principal does not block
  another (pinned by the third case of `replay-protection`).

`[INFERENCE]` `security-hardening-spec.md` §12.4-D asked for a monotonic counter beside the
wall clock. At P0 the monotonic element is supplied by the transport/session layer when it
maintains the seen-set; the CAS generation (`store/cas.clj`) remains the natural durable
counter when audit lands (P3).

---

## 3. The key model

| Concern | Decision |
|---|---|
| **Primitive** | **JDK `java.security.Signature` "Ed25519"** — **no new dependency** (standard since JDK 15; verified on this build: JDK 17, provider **SunEC**, sign/verify roundtrip true, X.509 public key 44 bytes, signature 64 bytes) |
| **Accepted algorithms** | `ed25519` and `ed448` (both JDK-native). See `supported-algs` |
| **Refused algorithms** | everything else, **loudly**, naming the algorithm: config time `ex-info {:cause :unsupported-alg :alg "rsa" :supported [...]}`; verify time `{:status :error :cause {:unsupported-alg {:alg "rsa" :supported [...]}}}` |
| **Key spelling** | `<alg>:<base64url>` — **the `knowledgebase.cosmos-id` grammar, reused verbatim**, never a second one (`cosmos_id.clj:21-26`, and the same spelling in the `_kosmosid` TXT record `cosmos_id.clj:55-83`) |
| **Key id** | `cosmos-id/key-id` over those bytes (`cosmos_id.clj:28-32`) |
| **Key material** | only the PUBLIC key is stored, as the spec string; the record carries no key object, so it stays EDN-printable and diffable |
| **Algorithm source (verify)** | the **record**, never the request (§2.2) |
| **Algorithm source (sign)** | the **KEY** — `sign-request` takes `Ed25519`/`Ed448` from the private key's curve (`EdECPrivateKey.getParams`), because this JDK reports only the family name `EdDSA` from a key. Until the P2-x fix it hardcoded `Ed25519` while the verifier dispatched on the record's alg, so an `ed448` principal could not sign AT ALL (the JDK refuses: `Parameters must be Ed25519`); a key of no accepted algorithm is now refused with the typed `:unsupported-alg`. Pinned end-to-end by `ed448-signs-and-verifies-end-to-end`. The accepted set is DERIVED from this mapping (`supported-algs` = its keys), so the two cannot drift, and `every-supported-alg-signs-and-verifies-END-TO-END` requires every declared alg to work for real — a key reporting only the family name `EdDSA` (an exotic hardware-backed key with no curve name in `getParams`) is refused `:unsupported-alg`, which is the fail-closed direction: loud, never silently signed with another curve |

### 3.1 Key distribution — operator-provisioned, boot-validated (DECIDED, LANDED)

**Distribution is a principals file, addressed by `KB_PRINCIPALS_EDN`**: the env value is
the map itself **or a path to an EDN file**, the exact grammar and the exact reader
`KB_KOINE_EDN` already uses — the shared `knowledgebase.store.config/read-config`
(`store/config.clj`), so the two config maps cannot drift into two grammars. The value is a
map `id → declaration` in the repo's EDN config idiom, validated by the pure
`identity/parse-principals` with **loud, throwing validation**, exactly as
`knowledgebase.store.koine/registry-from-config` treats a malformed Koine registry
(`store/koine.clj:20-22` — "a misconfiguration must not silently degrade"):

```clojure
{"ada"         {:kind :operator :key "ed25519:<base64url SPKI>"}
 "ada/scribe"  {:kind :agent    :key "ed25519:<base64url SPKI>"
                :on-behalf-of "ada" :autonomy :interactive}}
```

The file is read by `knowledgebase.store.principals/principals-from-env`
(`store/principals.clj`) — under `store/`, because reading a file is I/O and I/O is
confined to the adapter prefixes (`test/knowledgebase/architecture_test.clj:20-24`).
Absent or blank yields `{}`: **no** principal configured, which is the dev path (§7.3).

Config-time refusals (all throw): `:not-a-map`, `:missing-key`, `:bad-principal-id`,
`:bad-principal-kind`, `:on-behalf-of-on-operator`, `:missing-on-behalf-of`,
`:bad-on-behalf-of`, `:bad-autonomy`, `:unknown-delegate`, `:unsupported-alg`,
`:bad-key-encoding` — and the last one now covers **key material**: `parse-principals`
calls `public-key` on every spec (identity.clj:249-255), so a spec whose bytes are not a key
of the declared algorithm fails **boot** instead of booting with a bogus key-id and failing
at the first write as an indistinguishable `:bad-signature`. Tests:
`malformed-principal-config-throws-loudly` (identity_test.clj), and the reader's own
`malformed-principals-configuration-refuses-loudly` (store/principals_test.clj). A
non-named config key (`{1 …}`) is a typed `:bad-principal-id` rather than a raw cast.

**Why a file and not a slot in `KB_KOINE_EDN`.** `registry-from-config` and
`trust-from-config` (`store/koine.clj:67-73`, `:77-92`) iterate *every* top-level key and
throw on a non-key-id, so a reserved `:principals` key would break both readers unless both
partitioned — and the registry names *remote peers* while principals name *our own callers*.
One env var, one namespace of concern; one grammar, one reader.

**The `_kosmosid` DNS path is later discovery, not a dependency.** `cosmos_id.clj:5-15`
already describes `_kosmosid.<domain>` TXT records for cosmoi, with "multiple records for
rotation"; a principal's key MAY later be discovered that way. P0/P1 deliberately do not
fetch anything — the file is the source of truth, and no network is on the boot path.

**Rotation and revocation are edits to that file, and they are pull-side.** "Pull-side"
means: a peer that has already cached a request or a decision learns nothing when we disable
a record; our own verifier refuses the *next* request. There is no push channel, and
`koine-permission-model.md` M4 records the same limitation for grants. `[INFERENCE]` The
first request after a rotation fails loudly (`:bad-signature` under the old key, or
`:principal-disabled`), which is the honest failure mode. **The table is read once, at
boot** (the `KB_KOINE_EDN` snapshot discipline), so a revocation takes effect on the next
restart — see §7.8.

---

## 4. Verification order (the security-relevant part)

`verify-request`, in order, with its typed refusal:

| # | Check | Refusal |
|---|---|---|
| 1 | request is a map and canonically encodable | `{:missing-field ...}` / `{:bad-field ...}` (never a throw) |
| 2 | `:now` supplied | `:missing-now` |
| 3 | `:seen` supplied | `:missing-seen` |
| 4 | the principal is configured | `{:unknown-principal {:principal id}}` |
| 5 | the record is enabled | `{:principal-disabled {:principal id}}` |
| 6 | the record's algorithm is supported | `{:unsupported-alg {:principal id :alg ... :supported [...]}}` |
| 7 | the delegation claim matches the **current** binding | `{:on-behalf-of-mismatch {:principal :claimed :bound}}` |
| 8 | **the signature verifies** over the canonical bytes | `{:bad-signature {:principal id}}` |
| 9 | the timestamp is inside the window | `{:stale-request {:timestamp :now :window}}` |
| 10 | the nonce has not been seen for this principal | `{:replay {:principal :nonce}}` |

Steps 1–7 are cheap and leak only what the caller already sent. **Step 8 precedes 9–10 so the
nonce cache cannot be poisoned unauthenticated** (§2.4). Steps 4–7 also mean a caller can
probe *which principal ids exist* — the same disclosure the current surface has, and a
candidate for the `koine-permission-model.md` M7 deny-as-absent policy if that matters.

---

## 5. What P0 makes enforceable — and what it does not

### 5.1 Enforceable now that the wiring landed (the P0 slice)

| Capability | How |
|---|---|
| **Know who is calling** | the requester is **DERIVED from the verified Prosopon**, replacing the self-declared string |
| **Distinguish an agent from its operator** | `on-behalf-of` + `:autonomy` are in the signed bytes and in the result |
| **Refuse a forged or replayed request** | `:bad-signature`, `:stale-request`, `:replay` |
| **Revoke a principal** | disable its record (`:principal-disabled`) |
| **Attribute machine actions** | `{:actor :on-behalf-of}` becomes recordable, which
`security-hardening-spec.md` §11.6 and `koine-permission-model.md` Q5 both require |

### 5.2 What P0 did NOT make enforceable — and what P2 (landed) now does

P0 answers **"who is this?"**. It does **not** answer **"may they do this?"** — and neither
did P1, which only fixed *who the requester is*. §8's P2 slice was the answer and it is
LANDED (§11): `knowledgebase.grant` plus one gate in `call-tool`, a typed `:not-granted`
refusal, and the delegation chain recorded on the granted write. The
`koine-permission-model.md` §6 slice is thereby in, minus the parts named as deferred there.

`[INFERENCE]` One thing P0 bought immediately even before grants: a write can no longer
be attributed to `:anonymous`, so the grant refusal has something to key on.

---

## 6. The contract change: `"requester"` is removed (LANDED)

The requester **was** a caller-supplied string: MCP `initialize` params `:requester`,
default `"anonymous"` (state seeded in `build-state`, default from `koine.clj`'s
`default-requester`; a STRING since `c89b8ff`/F17, when the gate's matching and its reporting were
made one type), threaded into every Koine policy predicate (`koine.clj`'s `check-link-trust`/
`local-handler`) and recorded in provenance (`koine.clj`'s `visit`). **That field was the hole**,
and P1 closed it:

1. **REMOVED the client-supplied `"requester"` from `initialize`** — no shim, no
   "prefer the signature but fall back to the parameter". `rpc-handle`'s initialize branch
   (`mcp.clj:1710-1716`) no longer reads it; the session key `[:koine :requester]` survives
   **only** as the dev-path default.
2. **The requester is DERIVED** from `verify-request`'s result: `(:principal result)` and
   `(:on-behalf-of result)`, computed per call by `effective-actor` (`mcp.clj:1502-1562`).
   Identity is therefore *per call*, not session state.
3. **Unsigned writes are refused when principals are configured** — the gate runs at
   `call-tool`'s entry (`mcp.clj:1502-1567`), *before* dispatch, so a refused write cannot
   touch the cosmos. With none configured, §7.3's dev path applies.

### 6.1 The wire contract (what a caller sends)

The signed request rides **inside the tool arguments** under the reserved key
`"_kb_request"` (cheshire keywordizes it to `:_kb_request`), because the MCP transport
carries no headers and a stdio line is JSON:

```jsonc
{"jsonrpc":"2.0","id":1,"method":"tools/call",
 "params":{"name":"kb_admit",
           "arguments":{"piece":{...},
                        "_kb_request":{"principal":"ada/scribe",
                                       "on-behalf-of":"ada","target":"-",
                                       "nonce":"<base64url>","ts":1700000000,
                                       "transport":"http",
                                       "signature":"<base64url Ed25519>"}}}}
```

Decisions settled while wiring it (each was a real fork):

- **`op` is the MCP TOOL NAME** (`kb_admit`, `kb_link`, `kb_resolve`), not the internal
  facade op (`:hyle.admit`): it is what both sides already hold, and it keeps the internal
  op vocabulary off the wire. §2's worked example value is illustrative only.
- **`target` is `-`** on the local surface; it is the future cross-cosmos destination
  key-id.
- **The signed `args` is the JSON ROUND TRIP of the arguments *without* the envelope.**
  The transport keywordizes JSON object keys and preserves JSON value types, so the server
  reconstructs `{:piece {:kind "block"}}` from `{"piece":{"kind":"block"}}` — a client must
  sign *that* map, not the map it built in memory (`{:kind :block}` cannot survive the wire).
  Signing the in-memory spelling refuses as `:bad-signature`, never as a silent mismatch.
  Pinned by `the-signed-arguments-are-the-json-round-trip` (mcp_test.clj).
- **`transport` is threaded and cross-checked.** `build-state` records the channel
  (default `:stdio`; `transport/http.clj` passes `:http`), and a signature minted for one
  channel is refused by the other with `{:transport-mismatch {:signed … :local …}}` — the
  field is committed, not decorative. Pinned by
  `a-signature-minted-for-another-transport-is-refused`.
- **Refusals are distinct**, so a caller can tell *which* problem it has:
  `{:unauthenticated {:op <tool>}}` when no credential is presented; else
  `{:unverified-request {:op <tool> :cause <verify cause>}}`. Both are deliberately NOT
  `:insufficient-trust`, which is the Koine link-trust refusal (`koine.clj:131-137`) — and
  when P2 landed it did **not** inherit that name either: the grant gate refuses
  `{:not-granted …}` (§11.2), because one keyword carrying two different payloads is an
  ambiguous cause.
- **A presented credential is always verified** — a bad signature is never silently
  downgraded to `:anonymous`. Only an *absent* credential is tolerated, and only on a read.
- **The nonce cache is adapter-owned and window-bounded**: `[:koine :seen]` is a map
  `{[principal nonce] epoch-seconds}`, pruned to the acceptance window on every verified
  request (so the bound can never be tighter than the window, §7.5), and a nonce is recorded
  **only after** the signature verifies — mirroring the pure core's ordering so an
  unauthenticated forger cannot fill the cache.

### 6.2 The decisive acceptance tests (LANDED)

- `the-initialize-requester-is-not-a-credential` — initialize cannot set the session
  requester, and the resolve provenance stays `:anonymous`.
- `declaring-a-requester-in-initialize-gains-nothing` — the impersonation test: after
  `initialize` claims `"ada"`, an UNSIGNED write is refused `:unauthenticated` **and the
  cosmos is untouched** (`identical?`).
- `an-unsigned-write-is-refused-when-principals-are-configured` — the default-deny write
  test, with the `identical?` check.
- `a-verified-write-is-authorised-by-its-signature-not-by-a-claim`,
  `verified-requester-lands-in-koine-provenance` (a signed read *and* a signed
  `kb_link`, whose provenance carries the signer and its delegator),
  `an-operator-signs-for-itself-with-no-delegation`,
  `a-replayed-signed-request-is-refused`, `a-key-nobody-configured-gains-nothing`,
  `a-disabled-principal-is-refused`, `the-nonce-cache-is-bounded-and-window-safe`
  (all in `mcp_test.clj`).
- `http-bearer-token-still-gates-endpoint` — `KB_AUTH_TOKEN` is **untouched** by P1: the
  token still 401s before parsing (`transport/http.clj:113-121`, `facade.clj:632-637`); the
  token is the door, the signature is the identity. Existing pins:
  `mcp-http-token-gates-requests`, `mcp-http-401-does-not-mutate-state` (http_auth_test.clj).

No fake `effective-requester` helper was invented for the tests: the effective actor is
observable where it should be — in the Koine result/provenance, and in the `:seen` cache.

---

## 7. Honest limits

1. **There is no TLS.** A possession proof sent over plaintext is **replayable on-path**
   within its window, and an on-path attacker can also strip or forge at will. As `SECURITY.md`
   says of the current control: "no TLS (the token travels in clear text)" (`SECURITY.md:36`).
   The possession proof is therefore only safe **on loopback** or **behind a TLS
   terminator**. This namespace proves *who signed*; it cannot protect the channel.
2. **Wired to the MCP surface only (P1).** `knowledgebase.identity` is pure and
   `mcp/call-tool` now derives the actor from a verified request; the HTTP adapters keep
   their static-token gate untouched, and the **EDN facade endpoint
   (`facade.clj`) has no requester concept at all**, so its ops are not identity-gated.
   `KB_AUTH_TOKEN` is unchanged and still 401s before parsing.
3. **The dev path stays as it is, deliberately.** With **no principals configured** the
   server keeps the old behaviour: loopback-only (`transport/auth.clj:44-58`), one implicit
   `:anonymous` principal, writes unauthenticated. That remains a *choice*, stated here so it
   is not an accident: flipping the default to deny-by-default would break the UAT harness,
   `usertest/*` and the runbook (`KB_AUTH_TOKEN` is deployed there), and that break is the
   maintainer's call.
4. **The `target` is not canonicalized** (§2.2) and **the nonce cache is caller-owned**
   (§2.4): two spellings of one target sign differently, and a caller that forgets to pass
   `:seen` gets a loud `:missing-seen` rather than silent replay tolerance.
5. **The seen-set is UNBOUNDED in the pure core, bounded by the adapter.** The adapter keeps
   `{[principal nonce] epoch-seconds}` and prunes to the acceptance window on every verified
   request, so the bound is exactly "verified requests inside one window" — never tighter
   than the window, because a tighter bound would make replays possible again. Pinned by
   `the-nonce-cache-is-bounded-and-window-safe`.
6. **`ed448` is accepted but untested against a second implementation.** The JDK provides it
   and `supported-algs` allows it; no test exercises an Ed448 keypair.
   `[UNVERIFIED]` interop beyond the JDK.
7. **The principal id alphabet is permissive** (`[A-Za-z0-9._@/-]`): `/`, `@` and `.` are
   allowed so ids can look like `ada/scribe` or an address. The alphabet excludes `|` and `=`,
   which is what the encoding needs; it is not a claim about id hygiene.
8. **Revocation needs a restart, and replay protection is single-process.** The principals
   table is parsed once at `build-state`, so `:enabled false` takes effect on the next boot
   (the `KB_KOINE_EDN` snapshot discipline); and the nonce cache lives in one process's
   state, so two servers sharing a cosmos file — or a restart inside the window — are not
   covered by it.
9. **The signed `args` must be JSON-round-trippable** (§6.1). A client signs the JSON round
   trip of its arguments; a value that cannot survive the wire (a keyword, a `nil` anywhere —
   §2.3) cannot be committed to and refuses `:bad-signature` / `:malformed-request` rather
   than being guessed at. `[INFERENCE]` A non-Clojure client must implement §2.3's form,
   including the transport's key keywordization, to sign correctly.
10. **A grant carries no signature, and the authority record is not tamper-evident.** §11.1
    states the reasoning: nothing in the tree can sign arbitrary bytes and the server holds no
    private key, so grants are operator-local records in the same honesty class as the
    operator-declared peer trust tier. The one cryptographic thing about them is their
    ADMISSION (the P1 signature commits, via the args digest, to the bytes of the admitting
    request); the STORED record has no portable attestation, and neither the grant table nor
    the `:authority` side map survives an attacker who can write the cosmos artifact. Anything that READS
    the `:authority` map (P3) must also treat the chain's shape as optional rather than fixed:
    `:kind` and `:autonomy` are omitted when nil, and older chains predate them (§11.4-8).
11. **A grant's scan is O(n) per call.** Grants are found by walking the cosmos's topoi
    (`grant/in-force`), because nothing indexes pieces by kind; budgets and an index are
    deferred with the rest of the audit work (P3).
12. **Grants name a VERIFIED principal id, so an unverified caller holds nothing.** Once one
    grant is in force the unverified dev path is closed (deny-by-default) rather than waved
    through — pinned by `grants-close-an-unverified-callers-surface`.
13. **`:write` is a coarse verb, and granting is one of the writes.** A `:write` holder may
    admit and supersede grants (the A7 "administer" right is not a separate verb), and
    `kb_share` — a disclosure — is classified with the writes because it runs through the
    demiourgia write path (`mutating-call?`). Both are stated in §11.3.
14. **The gate is honest about where it reads authority, and that has a price.** In metadata
    mode it reads the served ARTIFACT, not the served cosmos (§11.3), because the cosmos is
    empty until the first write; a metadata-mode server with grants therefore pays a spine
    scan per call. Authority records are refused at every import boundary (§11.3), so a peer
    holding grants cannot have its content materialized. And no MCP read surfaces the
    `:authority` map yet. All three limits are stated in `SECURITY.md`, and the reader is P3's
    audit work.
15. **The signer's algorithm mapping is fail-closed, and that has a fringe.** `private-key-alg`
    accepts a concrete curve name (`EdECPrivateKey.getParams` → `Ed25519`/`Ed448`), or a
    provider that reports the concrete name from `getAlgorithm`, and REFUSES anything else with
    `:unsupported-alg`. An exotic hardware-backed EdDSA key that reports only the FAMILY name
    `EdDSA` — no curve name, which is what this JDK itself reports for its own keys, so the
    curve lookup is what saves us here — would therefore be refused rather than signed with the
    wrong curve. That is the safe direction (loud, never silent), but it means such a key
    cannot sign until the mapping learns its shape; stated so an HSM user is not the one to
    discover it (§3's algorithm-source row).

---

## 8. The increment plan

### P0 — LANDED (this commit): the pure core

| Deliverable | Path | Acceptance | Tests |
|---|---|---|---|
| Identity core | `src/clojure/knowledgebase/identity.clj` | pure, no I/O, no dependency; every refusal typed | all 13 tests below |

Tests (all green, hermetic — no I/O, no clock, no network):

| Test | What it pins |
|---|---|
| `canonical-request-is-byte-exact` | the exact signed string, recomputed in the test from JDK primitives + hand-written args form |
| `canonical-args-form-is-order-independent` | map insertion order, set construction order, nesting; nil and unencodable values refused |
| `args-digest-matches-an-independent-sha256` | the digest equals an independent `MessageDigest` over the hand-written form |
| `canonical-request-refuses-incomplete-requests` | every field missing → `:missing-field`; out-of-alphabet → `:bad-field` |
| `principals-parse-and-derive-key-ids` | the record model; the key-id equals `cosmos-id/key-id`; agent key ≠ operator key |
| `malformed-principal-config-throws-loudly` | the boot-fatal config errors, loudly — now including key material that is not a key of the declared algorithm (`:bad-key-encoding`), a keyless record (`:missing-key`) and a non-named config key (`:bad-principal-id`) |
| `round-trip-sign-verify-succeeds` | the happy path; a mangled signature refuses |
| `a-forged-principal-claim-is-refused` | an agent's key cannot claim the operator's id; an unconfigured key cannot claim a configured principal |
| `any-single-byte-change-refuses` | 8 single-field mutations, each refused (7 by signature, 1 by delegation consistency) |
| `replay-protection` | stale → `:stale-request`; repeat inside the window → `:replay`; another principal's nonce does not block; `:missing-now`/`:missing-seen` |
| `unknown-and-disabled-principals-refuse-typed` | `:unknown-principal`; disabling a record is the revocation lever |
| `unsupported-alg-refuses-at-verify-time-too` | the refusal names the algorithm and lists the supported set |
| `sign-request-refuses-what-it-cannot-commit-to` | signing a request it cannot encode throws rather than signing something partial |

### P1 — the wiring (LANDED)

| Step | Acceptance | Tests (landed names) |
|---|---|---|
| 1. `initialize` no longer reads `"requester"`; the requester comes from a verified request | the parameter is ignored; unsigned calls carry no principal | `the-initialize-requester-is-not-a-credential`, `declaring-a-requester-in-initialize-gains-nothing` |
| 2. Write ops require a verified Prosopon when principals are configured | every write op refuses unsigned with a typed cause; cosmos untouched | `an-unsigned-write-is-refused-when-principals-are-configured`, `a-verified-write-is-authorised-by-its-signature-not-by-a-claim`, `a-key-nobody-configured-gains-nothing`, `a-disabled-principal-is-refused` |
| 3. Read ops keep working unauthenticated on loopback when no principals are configured | dev path byte-identical | `the-dev-path-is-unchanged-without-principals` |
| 4. `KB_AUTH_TOKEN` unchanged; token and signature compose | the token still 401s before parsing | `http-bearer-token-still-gates-endpoint` (planned name; the existing pins `mcp-http-token-gates-requests` / `mcp-http-401-does-not-mutate-state` already cover it — no new test was needed) |
| 5. The verified principal lands in Koine provenance | `:requester` in provenance is derived, with `:on-behalf-of` beside it | `verified-requester-lands-in-koine-provenance`, `an-operator-signs-for-itself-with-no-delegation`, `the-delegation-chain-is-recorded-beside-the-requester` (koine_test.clj) |
| 6. The seen-set lives in the adapter, bounded below the window | replay refused across two requests; cache bounded | `a-replayed-signed-request-is-refused`, `the-nonce-cache-is-bounded-and-window-safe` |
| 7. *(added while wiring)* the config reader and boot wiring | `KB_PRINCIPALS_EDN` parses inline or from a path; bad config throws at boot | `principal`-side tests in store/principals_test.clj, `the-config-reader-keeps-the-inline-or-path-grammar` |
| 8. *(added while wiring)* the transport is threaded and cross-checked | a signature minted for one channel is refused by the other | `a-signature-minted-for-another-transport-is-refused` |
| 9. *(added while wiring)* the signed-args contract is stated and pinned | the JSON round trip verifies; a non-round-trippable spelling refuses | `the-signed-arguments-are-the-json-round-trip` |

**Delivered alongside the six steps**: the P0-core fixes §5 of this document's P1 review
identified — boot-time key validation (`parse-principals` calls `public-key`), the
`:missing-key` cause, the typed `:bad-principal-id` for a non-named config key, and the
distinct `:unauthenticated` / `:unverified-request` causes that avoid colliding with Koine's
existing `:insufficient-trust`.

### P2 — grants: LANDED (the `koine-permission-model.md` §6 slice)

Grants are **operator-local records** — ordinary pieces of kind `:grant`, admitted through
`kb_admit` and superseded with `kb_fork` — evaluated **per grantee** on the local surface by
one gate in `call-tool`, and revoked by SUPERSEDING rather than by a flag. The reasoning for
the two decisions the docs left open (no cryptographic issuance; a distinct refusal cause) is
in §11, and the delivered pure core is `knowledgebase.grant` (§9).

| Step | Acceptance | Delivered tests |
|---|---|---|
| Grants as content-addressed `:grant` pieces, admitted and superseded like any record | a grant is a piece; a superseded grant is out of force | `a-grant-record-parses-in-both-spellings`, `a-superseded-grant-is-no-longer-in-force`, `a-grant-that-does-not-parse-grants-nothing` (grant_test.clj) |
| Per-grantee evaluation at the local surface | an ungranted verb refuses with a typed cause naming verb/requester/target, cosmos untouched | `an-ungranted-verb-refuses-with-a-typed-cause` (grant_test.clj), `an-ungranted-write-refuses-with-not-granted-and-touches-nothing` (mcp_test.clj) |
| Scope limits the verb | a `:read`-only grant cannot write | `grant-scope-limits-the-verb` (grant_test.clj), `a-read-only-grant-cannot-write` (mcp_test.clj) |
| Revocation by superseding | a superseded grant loses effect on the next request | `a-superseded-grant-loses-effect-on-the-next-request` (mcp_test.clj) |
| The delegation chain is recorded | a granted write carries `:actor` / `:on-behalf-of` / `:authority` | `the-authority-chain-carries-actor-delegator-and-grant`, `record-authority-files-the-chain-under-the-records-address` (grant_test.clj), `a-granted-write-succeeds-and-files-its-delegation-chain` (mcp_test.clj) |

**The proposed name in this document's earlier revision (`grant-not-granted-refuses-with-insufficient-trust`)
was dropped**: the cause is `:not-granted` (§11.2). Tests added while implementing, beyond the
table: `a-grant-is-checked-before-it-is-admitted`, `the-grant-names-the-signing-principal` and
`grants-are-additive-across-in-force-records` (grant_test.clj); `a-malformed-grant-never-lands`,
`the-grant-gate-does-not-exist-until-a-grant-does` (which pins the TRANSITION — the same calls,
gated the moment a grant lands — so a missing or blind gate fails it),
`an-unknown-tool-is-not-an-ungranted-verb`, `grants-close-an-unverified-callers-surface`,
`a-refusals-required-grant-is-pasteable`, `a-fork-of-a-grant-without-a-piece-reports-the-piece-error`
(mcp_test.clj); `merging-cosmoi-unions-authority-records` (cosmos_test.clj).

**The independent review round added four more, each with a defect behind it:**
`a-grant-is-enforced-by-the-first-call-of-a-metadata-session` (the metadata-mode gate was BLIND:
`KB_ENFILADE=metadata` serves an empty `:cosmos` until the first write, so the session's first
write — or a `:read`-only grantee forking its own grant wider — went ungated),
`a-peers-grant-does-not-confer-local-authority` and `a-peers-grant-does-not-arrive-through-a-link`
(a peer's `:grant` conferred local authority through `materialize` and through a link end's
fetched payloads), `the-delegation-chain-survives-a-wal-replay` (replay brought the record back
without its authority) and `an-ungranted-writes-ledger-row-is-unchanged` (the no-regression
MUST, at the row level), `a-materialize-is-gated-per-grantee-and-files-its-chain` (the one
read-shaped write the suite had not covered), and `a-refusals-required-grant-is-pasteable`
(`:required` was a flattened sketch that `kb_admit` refused).

`[INFERENCE]` P2 is where `koine-permission-model.md`'s presets (§4 there) become
expressible: a preset is a verb set, and a verb set is what a grant carries. The presets
themselves are NOT landed — the vocabulary here is two verbs, not the R/A ladder.

---

## 9. Pure core reference

`src/clojure/knowledgebase/identity.clj` — **no I/O, no state, no new dependency**; it
requires only `clojure.string` and `knowledgebase.cosmos-id` (both pure), so
`architecture_test`'s I/O-confinement and acyclicity invariants hold unchanged.

| Arity | Returns |
|---|---|
| `(supported-algs)` — a `def` set | `#{"ed25519" "ed448"}` |
| `(default-window-seconds)` — a `def` | `120` |
| `(parse-key-spec spec)` | `{:alg "ed25519" :key-bytes "<base64url>"}`; throws `:unsupported-alg` / `:bad-key-encoding` |
| `(key-id-of alg key-bytes-b64)` | the 64-hex CosmosId fingerprint |
| `(public-key spec)` | the reconstructed `java.security.PublicKey`; throws `:bad-key-encoding` |
| `(parse-principals config)` | `{id → Prosopon}`; throws the config-time causes (§3.1) — and validates KEY MATERIAL (it calls `public-key` per spec), so a bogus key fails boot |
| `(canonical-args-form args)` | the canonical string; throws `:nil-in-args` / `:unsupported-args-value` |
| `(args-digest args)` | 64-hex SHA-256 |
| `(canonical-request request)` | the exact signed string; throws `:missing-field` / `:bad-field` / `:nil-in-args` / `:unsupported-args-value` |
| `(canonical-request-bytes request)` | `byte[]` = UTF-8 of the above |
| `(sign-request request private-key)` | the request with `:signature` (base64url); throws as `canonical-request` |
| `(verify-request request opts)` | `{:status :ok :result {:principal :on-behalf-of :op :target :nonce :timestamp :transport :bytes}}` or `{:status :error :cause …}` (§4) |

**Typed refusal causes.** Config-time (thrown): `:not-a-map`, `:missing-key`,
`:bad-principal-id`, `:bad-principal-kind`, `:on-behalf-of-on-operator`,
`:missing-on-behalf-of`, `:bad-on-behalf-of`, `:bad-autonomy`, `:unknown-delegate`,
`:unsupported-alg`, `:bad-key-encoding`. Verify-time (returned): `:missing-field`,
`:bad-field`, `:not-a-map`, `:nil-in-args`, `:unsupported-args-value`, `:malformed-request`,
`:missing-now`, `:missing-seen`, `:unknown-principal`, `:principal-disabled`,
`:unsupported-alg`, `:on-behalf-of-mismatch`, `:bad-signature`, `:stale-request`, `:replay`.

**Transport-level causes** (MCP only, `mcp.clj` — not the pure core):
`:unauthenticated` (no envelope, write), `:unverified-request` (envelope present, refused;
its `:cause` is one of the verify-time causes above or `:transport-mismatch` from the
adapter's channel check), `:not-granted` (§11.2, the grant gate's authorization refusal) and
`:not-an-operator` (§11.3, the MINTING rule: a verified agent may not admit or fork a grant). `:insufficient-trust` remains the peer-tier link gate's
(`koine.clj:131-137`) and means something else.

### `src/clojure/knowledgebase/grant.clj` — the grant policy core (P2)

Pure as well — it requires only `clojure.string` and `knowledgebase.cosmos`, and it
read/writes nothing: the clock, the cosmos and the caller's identity are inputs.

| Arity | Returns |
|---|---|
| `kind` / `local-target` / `verbs` — defs | `:grant`; `"local"`; `#{:read :write}` |
| `(grant? piece)` | true for a `:grant` piece, in EITHER kind spelling (wire string or keyword) |
| `(parse piece)` | `{:status :ok :grant {:grantee :target :verbs}}` or `{:status :error :cause {:bad-grant {:reason …}}}` (reasons: `:not-a-map`, `:bad-grantee`, `:bad-target`, `:missing-verbs`, `:unknown-verb`) |
| `(check-admission parent piece)` | the `:bad-grant` cause for a grant about to be admitted, else nil (`:not-a-grant` when a grant is forked with a non-grant child) |
| `(in-force cosmos)` | the grants in force — the LINEAGE LEAVES — as `[{:grantee :target :verbs :topos} …]`, topos-sorted |
| `(held-verbs grants grantee target)` | the union of the verbs that grantee holds |
| `(deciding-grant grants grantee target need)` | the one grant that permits it, or nil |
| `(check grants call)` | `{:status :ok :grant …}` or `{:status :error :cause {:not-granted …}}` |
| `(authority-chain actor grant-topos need)` | `{:actor :on-behalf-of :authority :verb}` — `:on-behalf-of` only for an agent |
| `(record-authority cosmos chain topoi)` | the cosmos with the chain filed under each record address in `:authority` |

## 10. What P1 adds to Koine

`koine/resolve` takes `:requester` and `:on-behalf-of` and records **both** on the result
and on every provenance entry (`:on-behalf-of` is added only when non-nil, so an operator's
resolve keeps the provenance map it always had); `project-window` carries `:on-behalf-of`
onto the `:koine` side map the same way. That is what answers
`koine-permission-model.md` Q5: the grant names the principal that signs (the agent), the
audit records both.

---

## 11. What P2 landed — the authority model

§8's P2 row is in. `knowledgebase.grant` (pure) plus one gate in `mcp/call-tool` turn the
verified actor into a scoped one: **a grant is an ordinary piece**, per-grantee evaluation is
deny-by-default once one is in force, and revocation is a superseding act rather than a flag
flip. This section records the two design decisions the earlier drafts left open, the record
model, and the limits that follow.

### 11.1 Decision — grants are OPERATOR-LOCAL records, not signed ones

**Cryptographic grant issuance is NOT buildable today, so it was not faked.** The evidence:

| Claim | Where |
|---|---|
| The only signer covers the REQUEST grammar, not arbitrary bytes | `identity/sign-request` (`identity.clj:353-362`) signs `canonical-request-bytes` — the UTF-8 of the canonical request LINE (`identity.clj:301-344`) — and nothing else; the byte helpers are private (`identity.clj:117-130`) and no other namespace signs anything (`Signature/getInstance` appears exactly twice in `src/`, both in `identity.clj:359`) |
| The server cannot issue a grant AT ALL | "The server never holds a private key: it only verifies" (`store/principals.clj:31`); the config carries SPKI specs only |
| A canonical grant encoding would be unverifiable by anyone but us | there is no push path: "a peer that has already cached a request or a decision learns nothing when we disable a record" (§3.1), and `koine-permission-model.md` M4 records the same for grants — a signature with no receiver-side check is a half-signature |

So the honest landing is the one the tree already uses for the peer trust axis
(`koine.clj:107-137`, "the tier is OPERATOR-DECLARED (config, no cryptography)"): a grant is
an operator-local record. What it buys, stated plainly: a grant is admitted through the write
surface whose actor P1 verified (and whose request signature commits, through the args digest,
to the grant's bytes), the decision is explicit and testable, and the lever is revocable.

**Deferred, and named** (not half-built): (1) a canonical GRANT statement + a signature over
it by the issuing operator's key; (2) receiver-side acceptance of a grant across a cosmos
boundary (which needs a push path that does not exist); (3) any tamper-evidence for the grant
table or the `:authority` side map (§7.10). Until then a grant is exactly as strong as the
cosmos artifact's integrity — policy discipline, not security.

### 11.2 Decision — the refusal cause is `:not-granted`

The P2 table proposed `:insufficient-trust` "naming verb/requester/target". **That keyword was
already taken**, by the cross-cosmos link gate, with a different payload and a different
meaning: `{:insufficient-trust {:peer <key-id> :required :link :held <tier>}}`
(`koine.clj:131-137`). Reusing it would have meant one keyword carrying two ontologies —
`{:peer :required :held}` in one case, `{:op :requester :target …}` in the other — so a client
must discriminate on payload SHAPE to know what it is being told, and a reader grepping the
cause cannot tell which gate refused. An ambiguous cause is a defect, so the grant gate names
its own:

```clojure
{:not-granted {:op        "kb_admit"       ; the tool that was refused
               :needs     :write           ; the verb it carries (mcp/mutating-call?)
               :requester "ada/scribe"     ; the verified actor (P1's derivation)
               :on-behalf-of "ada"         ; its delegator — absent for an operator
               :target    "local"          ; the surface
               :held       #{:read}        ; what its in-force grants give it
               :required   {:kind    :grant              ; the RECORD that would
                            :payload {:grantee "ada/scribe"  ; fix it, in the PIECE
                                      :target  "local"       ; shape kb_admit takes
                                      :verbs   ["write"]}}}}}
```

`:required` is a real grant RECORD — the piece shape `kb_admit` takes, not a flattened sketch
of one — so a refusal can be pasted straight in as the `piece` argument and it IS admitted
(pinned by `a-refusals-required-grant-is-pasteable`, which pastes the refusal's own answer and
then performs the call that was refused). `:not-granted` follows the tree's existing shape for a per-call authorization
refusal (`{:unauthenticated {:op …}}`, `{:unverified-request {:op … :cause …}}`) rather than
inventing a second one, and the peer gate keeps its keyword and payload untouched.

### 11.3 The record model

| Question | Answer | Where |
|---|---|---|
| **What is a grant?** | a piece: `{:kind :grant :payload {:grantee <id> :target "local" :verbs ["read" "write"]} :demiourgos {:name <operator>}}` — content-addressed by the ordinary `:default` recipe (`dispatch.clj:38-50`), so an identical grant is idempotent and a changed one gets a NEW address | `grant/parse` |
| **Who admits it?** | `kb_admit`; a malformed one is refused BEFORE demiourgia with `{:bad-grant {:reason …}}` and never lands (`:not-a-map`, `:bad-grantee`, `:bad-target`, `:missing-verbs`, `:unknown-verb`) | `mcp/grant-admission-refusal` |
| **How is it revoked?** | `kb_fork` — superseding, the same lever every record has. A grant is IN FORCE only while it is a LEAF of its lineage, so the next call sees the new edition. `:verbs []` is the deliberate full withdrawal; forking a grant with a NON-grant child is refused (`:not-a-grant`) so a withdrawal cannot be accidental | `grant/in-force`, `grant/check-admission` |
| **What can a grant name?** | `:read` and `:write` ONLY, and the axis is `mcp/mutating-call?` — ONE classifier, so the gate and the mutation it permits cannot drift. `:read` is every call that does not mutate the served cosmos, `:write` is every call that does (the demiourgia writes plus `kb_resolve {materialize: true}`) | `grant/deciding-grant` |
| **Whose grant counts?** | the grant names the principal that SIGNS (the agent), answering Q5 as §1 promised: the audit records both, the right names the signer | `grant/check` |
| **Where is it evaluated?** | in `call-tool`, after identity and AFTER the nonce is spent (P1's rule: a verified call has burned its nonce), and before any dispatch — so a refused call never reaches demiourgia and the cosmos is untouched. Never cached, so a revocation is in effect on the very next request | `mcp/authority-gate` |
| **When does the gate EXIST?** | only while at least one grant is in force. With none, the gate is absent: P1's semantics stand exactly (pinned by `the-grant-gate-does-not-exist-until-a-grant-does`) | `mcp/authority-gate` |
| **The delegation chain** | a granted write records `{:actor :on-behalf-of :authority :verb}` — `:actor` is P1's derived requester, `:authority` is the topos of the grant that permitted it, `:verb` is the right exercised — filed on the cosmos's `:authority` side map under the topos of each record the op produced (`mcp/write-subjects`), and echoed on the same write's result. ONE record per write; `:on-behalf-of` is omitted when nil, as every P1 provenance entry does | `grant/authority-chain`, `grant/record-authority` |
| **Why a side map?** | it is server-assigned, so a caller can never claim an authority by hand; it cannot disturb any piece's identity recipe; and it is unioned by `merge-cosmoi` like `:spans`, so a materializing merge does not erase it | `cosmos.clj` (`merge-authority`) |
| **A materialize** | files one entry, under the WINDOW ROOT's bare topos — the per-piece fetch and its asker are already P1's koine provenance, so nothing is recorded twice | `mcp/materialize-subjects` |
| **Where is the authority READ from?** | from what the server SERVES — and in `KB_ENFILADE=metadata` mode that is the ARTIFACT, not the `:cosmos` value: the served cosmos stays empty until the first write promotes it (E7, inside `call-write-tool`), so a gate reading only the cosmos saw NO grant and waved the call through, exactly where deny-by-default matters most (the session's first write, and every read). Grants are read from the spine's leaf metas — `:kind` says which digests are grants, `:ekdosis` which are superseded — and only those pieces are materialized from the blocks. The artifact is kept CURRENT so that reading it is safe: a metadata-originated session refreshes it after every durable write (`mcp/refresh-artifact!`) and a boot that finds it behind the durable store (or absent) REBUILDS it before serving (`mcp/build-state`, `se/artifact-behind?`) — so the gate cannot read a stale authority source. `kb_resolve {materialize: true}`/E7's promotion takes the DURABLE store (base EDN + ledger), never the artifact: it is a read derivative with empty link indexes and no side maps | `mcp/served-grants` |
| **Can authority be imported?** | No. A `:grant` arriving from another cosmos — in a materialized window, or among a link end's fetched payloads — is refused at the import boundary (`{:bad-grant {:reason :imported-grant :topos …}}`) and nothing lands. A peer's bytes must not be able to mint a verb for one of OUR principals (or close our surface), and a foreign grant would be indistinguishable from a local one on the next boot | `grant/imported-grant`, `demiourgia/tie-syndesmos`, `mcp/call-resolve-tool` |
| **Does the chain survive a restart?** | Yes for a demiourgia write: the WAL row carries the chain (`mcp/ledger-row`) and replay re-applies it, re-deriving the record addresses from the replayed result exactly as the live path does. A materialize is not journaled at all (it is a snapshot/queue write), so its entry lands with the next snapshot or `kb_persist` barrier | `mcp/ledger-row`, `mcp/build-state` (`exec`) |
| **Is a second grant narrowing?** | No — authority is ADDITIVE: a second grant for the same grantee widens what they hold, and `:verbs []` on a FRESH record withdraws nothing. Withdrawal is SUPERSEDING the grant that confers the verb | `grant/held-verbs` |
| **Who may MINT authority?** | an OPERATOR-kind principal only. Admitting or forking a `:grant` as a verified agent refuses `{:not-an-operator {:principal :op :kind :autonomy :required {:kind :operator}}}`, checked at the same choke point as the malformed-grant rule (`mcp/grant-admission-refusal`), so nothing lands. The rule exists because minting is a `:write`: without it an agent holding `:write` forks its operator's grant with `:verbs []` and the operator is left with nothing, with no in-band recovery (the fixing admission is itself a `:write`). STRICT `:kind :operator` on purpose — `:autonomy :interactive` is self-declared in the config file and proves nothing; `:kind :operator` is the class the model forbids `:on-behalf-of` on. The stated COST, spelled out: a human driving an AGENT identity can no longer revoke or widen that agent's authority — revocation and widening must be signed by the OPERATOR's own key, so the operator's private key has to be reachable from the tooling that performs them (the server holds no private key; signing is client-side throughout §6.1) | `grant/minting-refusal` |
| **What does the chain say about the actor?** | `:kind` (`:operator`/`:agent`) and, for an agent, `:autonomy` — taken from the SAME verified record `verify-request` returns (`identity.clj:434`), which `effective-actor` now carries instead of dropping. Both are omitted when the actor was never verified, so the dev path's chain is unchanged | `mcp/effective-actor`, `grant/authority-chain` |

**No tool and no argument was added.** A grant is admitted with `kb_admit`, superseded with
`kb_fork`, read with `kb_hyle_get` / `kb_ekdosis_lineage`; the catalogue therefore stays at
**27 tools** (`docs/MCP.md`), and the runtime map keyed to that count is unchanged.

### 11.4 Honest limits (also §7 and `SECURITY.md`)

1. **Not signed, not tamper-evident** (§11.1, §7.10) — the strongest honest statement.
2. **`:write` includes the right to grant.** A `:write` holder may admit and supersede grants;
   the A7 "administer" right is NOT a separate verb in this slice
   (`koine-permission-model.md` §2.3's tier remains a proposal).
3. **`kb_share` needs `:write`** because it runs through the demiourgia write path, even
   though it DISCLOSES rather than mutates. The verb axis is the mutation axis, and the
   disclosure axis of `koine-permission-model.md` §2.1 is not implemented.
4. **MCP surface only.** The EDN facade endpoint has no requester concept at all (§7.2), so it
   is not grant-gated; the same is true of the HTTP adapters, which still just carry the token.
5. **O(n) per call** while grants are in force (`grant/in-force` walks the topoi; nothing
   indexes by kind) — an index and per-verb budgets are P3's audit work.
6. **An unverified caller holds nothing** (§7.12) — with a grant in force the dev path closes.
7. **The record is keyed by ADDRESS and a later write to the same address replaces it.** One
   chain per record address, not a history; an append-only ledger is P3.
8. **Nothing reads the authority map back.** It is filed on the write, echoed on that write's
   result and persisted with the cosmos, but no MCP read surfaces it (`kb_hyle_get` returns
   the piece; `kb_share` exports entries and links only). A third-party "under which grant was
   this written?" read belongs with P3, and publishing a non-tamper-evident map as *the*
   record would over-promise (§11.4-1). **A P3 reader must not assume the chain's shape is
   uniform**: `:kind` and `:autonomy` were added when minting became operator-only
   (`d8a5993`), and they are OMITTED when nil — so a chain recorded before that commit, and a
   dev-path (never-verified) actor's chain, carry neither. Read them as optional
   (`(get chain :kind)`), never as present; a record's age is not recoverable from the chain
   itself, which is the same reason the tamper-evidence work (§7.10) is P3's.
9. **Metadata mode pays for the authority.** With grants in force, a metadata-mode server
   reads the spine's metas on every call and a block per grant — the price of not being blind
   in the mode whose served cosmos is empty. An ungranted or refused call does NOT promote the
   session (pinned), so refusal stays free of side effects.
10. **A materialize's chain is snapshot-durable only** (no journal row exists for it, §11.3).
11. **A peer whose cosmos holds grants cannot have its content materialized** (the import is
    refused rather than partially sanitized, so nothing lands half-imported). Resolve
    report-only still shows the window, and the operator admits our own grant locally if the
    right is wanted.
12. **The minting rule constrains the ACTOR, not the target.** Any operator may mint or
    supersede ANY grant — one operator can narrow another's principal's holds — and an
    operator may narrow or withdraw its OWN authority, which is the revocation lever and its
    own act. An operator that narrows itself down to holding nothing has **no in-band
    recovery** (it needs `:write` to admit the grant that would restore it): that is an
    out-of-band repair of the artifact, and it is stated rather than papered over.
13. **With no principals configured there is no verified kind**, so the minting rule is inert
    and the loopback dev path mints exactly as it did before (pinned by
    `minting-in-the-dev-path-is-unchanged`). The rule is about a VERIFIED class, and there is
    no verified class on the dev path — the same reason the authority gate itself does not
    exist there.
14. **A declaration with no `:kind` is an OPERATOR** (`parse-principals`), so an agent that
    omits `:kind` in the principals file holds operator rights, minting included. The config
    file's integrity is already the boundary (§7.3), and this is one more reason to declare
    agents explicitly.
15. **The artifact generation is MAINTAINED, not assumed.** §11.3 (and `SECURITY.md`) says the
    gate reads the in-force grants from what the server SERVES, and in metadata mode that is the
    artifact — which is only safe while the artifact is current. It is, by two mechanisms: a
    metadata-originated session refreshes the artifact after every durable write
    (`mcp/refresh-artifact!`, hooked at every durable-save site: snapshot, CAS, ledger append,
    debounced flush), and a boot that finds it behind the durable store — base EDN or ledger
    NEWER than the spine, or no artifact at all — REBUILDS it from the durable store (base EDN
    plus ledger replay) before serving (`se/artifact-behind?`, and a typed `:stale-artifact`
    refusal if that rebuild cannot be written). E7's promotion takes the DURABLE store as its
    source rather than the artifact, which is a read derivative: its link indexes are empty by
    design and it carries no side maps, so persisting it over the base EDN was what destroyed
    links, `:koine` provenance and `:authority` chains — and, before that, whatever the artifact
    had not caught up on. All three are pinned
    (`a-later-metadata-session-still-sees-a-previously-admitted-grant`,
    `a-metadata-promotion-preserves-what-the-artifact-cannot-see`,
    `a-metadata-boot-heals-an-artifact-that-is-behind-the-durable-store`,
    `a-metadata-boot-with-no-artifact-at-all-serves-the-durable-store`).
    **What remains true, and what it costs — with the raw numbers, so they are checkable.**
    Measured on ONE 1500-piece corpus, `min` of the runs, JDK 17.0.20.1, `mcp/build-state` for a
    boot and one `kb_admit` for a write (the box is shared, so read these as ratios rather than
    absolutes):

    | scenario | before `dc61a0e` | after |
    |---|---|---|
    | metadata boot, artifact current (E6's fast path) | 18.2 ms | 19.3 ms |
    | full boot (base EDN restore + artifact rebuild) | 100.6 ms | 100.6 ms |
    | metadata boot with the artifact BEHIND | 14.9 ms — and BLIND | 84.1 ms — and correct |
    | metadata boot + one write (promotion + persist + refresh) | 61.7 ms | 101.5 ms |

    So: (a) a FULL-mode writer does not refresh the artifact — full mode leaves that to the next
    full boot — so a metadata boot after a full-mode write pays the heal (84.1 ms, one full pass,
    against 19.3 ms for a fast boot) and that boot is not fast; (b) the heal writes at boot, so a
    stale artifact on a read-only mount refuses to boot loudly instead of serving a stale view;
    (c) a metadata-originated session pays one artifact derivation per durable write (61.7 → 101.5
    ms, i.e. ~+40 ms per write at that size, on top of the snapshot write it already made — the
    promotion also changed SHAPE here: it restores the durable store instead of reading 1500 block
    files). E6's fast boot is untouched while the artifact is current. The suite at the fix,
    measured from a clean `git archive dc61a0e` copy: **664 tests / 3095 assertions / 0 failures**
    (parent `660/3069`), and the four metadata tests added by it are named above.
