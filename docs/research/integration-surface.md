# The integration surface — how a non-Clojure application reaches this cosmos

**Seat:** `cosmos-researcher@knowledgebase`, row `qitem-20261018105923-6d2ad680fc45b69c` (the grand
supervisor, on the director's instruction). **Date:** 2026-10-18. **Status:** decided, with the
first three steps named.

**Question.** The core is pure Clojure. Its users are not. What is the way FORWARD for easy
integration from Java, Python, JavaScript/webapps, and the frontend/middleware layers those imply,
given that the shipped surfaces are the MCP server (stdio + streamable HTTP), the `cosmos` CLI, and
the transport-free `facade`?

**Method.** Claims below come from the repo's own source, two live measurements, and one
empirical probe of the HTTP endpoint. Every number names what it was measured on. Outside facts
(cited inline) are limited to browser capability.

---

## 0. First, a correction to the brief — and the two measurements that decide the ranking

**The brief's premise is false, and the code says so.** It states that the Python board *"reaches
it by shelling out to the `cosmos` CLI, which means a JVM boot per call."* The board does not do
that. `agent-message-board/src/agent_board/mcp_client.py` starts a **long-lived stdio MCP
subprocess** (`subprocess.Popen` with piped stdin/stdout, one JSON object per line) and reuses it
for the whole command; `default_client()` points it at `~/openrig/bin/kb-mcp`. Its
`pyproject.toml` declares **`dependencies = []`** — stdlib only. The board is therefore not an
example of the problem; it is an example of the solution, already shipped by the first outside
consumer.

That matters because the ranking turns on the difference between a boot **per call** and a boot
**per session**, and that difference is not a matter of taste:

| path | boot | per call | memory |
|---|---|---|---|
| `bin/cosmos stats --edn` (the CLI) | **11.84 s** (no store, exit 2) / **15.11 s** (1,478-byte, 6-topos store) | — (the boot IS the call) | 370–374 MB RSS |
| persistent stdio MCP (the board's client) | **12.38 s** once | **87 ms** first, **20 ms** second | one JVM, reused |

Measured 2026-10-18 ~11:10Z with `/usr/bin/time -f 'wall=%e ... maxrss=%MKB'` and the board's own
`StdioMCPClient`. The CLI figure is on a **1.4 KB store** — the cost is boot and class-loading,
not data, so it does not improve with a smaller corpus and gets worse with a larger one. A
20-call session costs 20 × ~13 s via the CLI and 12.4 s + 20 × 0.02 s over a held client.

**Consequence for the ranking:** the CLI is a human surface and a one-shot scripting surface. It
is not an application-integration surface, and nothing needs to be built to fix that — the fix is
to hold the MCP connection.

---

## 1. The candidate transports, ranked

Ordered by **what each buys per unit of work**, given what exists today.

### 1.1 MCP over stdio, held open — first for local applications

- **Exists.** `clojure -M:mcp` / `~/openrig/bin/kb-mcp`; JSON-RPC 2.0, one object per line.
- **Measured:** 12.38 s boot, then 87 ms / 20 ms per call (§0).
- **First outside consumer already ships it:** the Python board, in ~180 lines of stdlib.
- **Cost:** one process per client; no network surface; no auth needed (the process inherits the
  user's authority).
- **What is missing:** nothing functional. A second Python client would copy `mcp_client.py`.

### 1.2 MCP over streamable HTTP — first for hosted/remote agents and JS

- **Exists.** `knowledgebase.transport.http`, POST `/mcp` (`application/json`), GET for a
  downstream SSE stream; `KB_HTTP_PORT` (8080), `KB_HTTP_HOST`, `KB_AUTH_TOKEN`,
  `KB_MAX_BODY_BYTES` (8 MiB), `Origin` validation, `MCP-Protocol-Version` refusal with 400.
- **Probed live** on a 6-topos store, 2026-10-18 11:06Z:

| probe | result |
|---|---|
| `POST /mcp` initialize, no Origin | **200** |
| `POST` with `Origin: http://evil.example` | **403** |
| `POST` with `Origin: http://localhost:3000` | **200**, and the response carries **no `Access-Control-Allow-Origin`** |
| `OPTIONS /mcp` (a browser preflight) | **405**, no CORS headers |

- **Cost:** a server process; a static shared bearer token if exposed beyond loopback; no TLS
  (`SECURITY.md`).
- **The one real gap:** the endpoint is *server-correct* for browsers and *unusable* by them. It
  refuses a foreign origin (good) but never answers a preflight and never emits an
  `Access-Control-Allow-Origin` header, so a page on `localhost:3000` calling `localhost:8080`
  is blocked by the **browser**, after the server would have said 200. See §4.2.

### 1.3 The facade over HTTP (`POST /kb`, EDN) — for read-only dashboards

- **Exists as a library entry point,** not as a shipped binary: `knowledgebase.facade/serve!`
  (`facade.clj:777`) starts an HTTP server; `POST /kb` takes an EDN request map
  (`{:op :hyle.get :args {...}}`) and returns EDN. Same guard order as the MCP adapter: Origin
  (403) → bearer (401) → body cap (413) → op.
- **Reads only.** `facade/handle`'s vocabulary is the read ops (`:hyle.get`, `:hyle.page`,
  `:syntagma.render`, `:hyle.search`, …). Writes are not in it, by design.
- **Cost:** EDN on the wire — a Python or JS client must parse EDN (a real dependency, unlike
  JSON). Useful for a Clojure/JVM dashboard; a poor fit for the languages in this brief.
- **What is missing:** a `-main`/launcher for it, so today it is an embedding option rather than a
  transport a non-Clojure client can point at without writing Clojure.

### 1.4 The CLI as a process boundary — humans and one-shots only

- **Measured:** 11.8–15.1 s and ~370 MB per invocation, on a 1.4 KB store (§0).
- The exit-code contract (0/1/2/3/4, with 3 reserved for a gate refusal) is genuinely good for
  scripts: a caller can distinguish "bad input" from "refused by the gate" from "store broken".
- **Verdict:** keep it for humans and cron; do not build an application on it. A Python webapp
  calling `bin/cosmos` per request would spend ~13 s and 370 MB per HTTP request.

### 1.5 The EDN store file — refused, and it is not a close call

The repo's own rule: *nothing parses the store*. Three independent reasons, all present in this
tree:

1. **It bypasses the gate.** Grants, signatures and the Origin/token checks live in the surface;
   a reader of the file sees everything, including pieces a grant would withhold.
2. **It is derived and gitignored**, and `--rebuild` is not atomic (F33). A consumer reading it
   during a rebuild gets a smaller, different universe — the same hazard this seat recorded as
   finding 0 while measuring the citation note.
3. **It has no schema contract.** The file is an implementation detail of the EDN store; its shape
   changed (sidecar, enfilade artifacts) without a version bump.

### 1.6 JNI / embedded JVM — the Java-only shortcut

A Java host can add the published jar (`clojure -T:build jar` → `target/<lib>-<version>.jar`) and
call `knowledgebase.facade/handle` **in-process**: zero IPC, zero boot beyond the host's own JVM.
The friction is the calling convention — `clojure.java.api.Clojure/var` plus Clojure persistent
maps, not a Java-typed API. This is the best option for a Java service and the only one that
removes the boundary entirely; it is useless to Python and JS.

### Ranking, stated plainly

| rank | transport | for | why |
|---|---|---|---|
| 1 | **MCP stdio, held** | local agents, Python, Node | 12.4 s once, 20 ms/call; already proven by the board |
| 2 | **MCP over HTTP** | hosted agents, remote teams, JS (behind a proxy) | the only network surface with the full 27 tools |
| 3 | **embedded jar** | Java/JVM services | no boundary at all |
| 4 | facade `POST /kb` | read-only JVM dashboards | EDN wire, reads only, no launcher |
| 5 | CLI | humans, cron, one-shot scripts | 12–15 s and 370 MB per call |
| — | EDN file | nobody | refuses the gate, derived, unstable |

---

## 2. The data contract — what actually crosses the boundary

### 2.1 Addresses

One grammar, already implemented purely (`knowledgebase.ref`):

| form | meaning |
|---|---|
| 64 lowercase hex | a **local** topos |
| `kosmos:<key-id>:<topos>` | a **global** ref (needs a koine registry entry) |
| `<ref>@<off>.<len>` | a **span**: an extent of a source, in UTF-8 bytes of its visible text |

A client must pass these as **bare strings**. There is no object wrapper, no `{"$ref": ...}`, and
no client-side validation the server will trust — it re-parses every one and refuses a bad topos
as an operation error (exit 1 in the CLI, an error payload in MCP).

### 2.2 Two response channels, and the rule that joins them

Every `tools/call` result carries **both**:

- `content[0].text` — the EDN text of the result (`pr-str`);
- `structuredContent` — real JSON, derived from that text (`mcp.clj`, `structured-content`).

The JSON rule, stated because two clients that guess differently will disagree:

- every **keyword becomes a string without the colon** — so a kind arrives as `"block"`, not
  `":block"`, and a map key `:by-kind` arrives as `"by-kind"`;
- a non-map payload (an array, a string) is wrapped as **`{"result": …}`**, because
  `structuredContent` must be an object.

The Python board's entire unwrap logic is those three lines (`mcp_client.unwrap`), and it is
correct: `{"result": [...]}` → the array, everything else → the dict.

### 2.3 What the first real consumer assumes (the datapoint, not a hypothetical)

From `agent-message-board`:

- **stdlib only** — `dependencies = []`; JSON, subprocess, no MCP SDK, no EDN parser;
- a **held stdio subprocess**, not the CLI (§0);
- `structuredContent` when present, else `json.loads(content[0].text)`;
- **no schema validation** — it reads keys it knows and ignores the rest.

That is the bar a second client has to clear, and it is low: ~180 lines, zero dependencies.

### 2.4 The vocabulary — where two client libraries would invent two spellings

The framework's terms are load-bearing: `topos`, `hyle`, `syndesmos`, `syntagma`, `ekdosis`,
`methexis`, `koine`, `demiourgos`, `demiourgia`, `enfilade`, `zetesis`, `noema`, `dokimasia`,
`anagnosis`. `docs/GLOSSARY.md` defines them **for humans**; nothing defines them **for clients**.
Three concrete collision risks:

1. a client that says `document` where the wire says `syntagma` will build a second, incompatible
   model of the same thing;
2. `kind` values are strings in JSON (`"block"`, `"syntagma"`, `"source"`, `"payload"`,
   `"methexis"`, `"message"`, `"grant"`) and keywords in EDN — a client that treats them as
   enum-by-position will drift;
3. the **27 tools** are the real API, but `docs/MCP.md` is prose. There is no machine-readable
   catalog a client generator can consume — though `tools/list` **already returns one** (name,
   description, JSON Schema for arguments). That is the fix: publish `tools/list`'s output.

### 2.5 Writes: the signature contract, and the `pr-str` trap

Reads are anonymous. Writes are gated once principals are configured (`KB_PRINCIPALS_EDN`), and
the gate is a possession proof over a byte-exact canonical line (`identity.clj`):

```
kb-request|v=1|principal=<id>|on-behalf-of=<id|->|op=<op>|args=<64 hex>|target=<target|->|nonce=<base64url>|ts=<epoch seconds>|transport=<stdio|http>
```

`args` is **SHA-256 of `canonical-args-form`**, and that form is defined by **Clojure's
`pr-str`**: maps print as `{k v, k v}` with entries **sorted by the printed key**, sets sorted,
vectors as `[a b]`, scalars via `pr-str`, and a nil anywhere is **refused**.

This is the hidden cost of write integration, and it is precise: **a Python or JavaScript client
must reproduce Clojure's printer byte-for-byte** — its string escaping, its treatment of floats
and ratios, its keyword syntax — or the signature will not verify. The server recomputes the
canonical line from the request it receives (`verify-request`), so there is no "send your digest"
escape hatch.

Reads do not need any of this. **This trap is on the write path only**, which is why it does not
block the explorer/dashboard case and does block the editor case.

---

## 3. Per-language reality

### 3.1 Java / JVM

- **Available now:** `clojure -T:build jar` builds `target/<lib>-<version>.jar`; the jar depends on
  `org.clojure/clojure`, so a Java service gets a normal classpath dependency.
- **Best shape:** call `knowledgebase.facade/handle` in-process via
  `clojure.java.api.Clojure/var` — no IPC, no boot beyond the host JVM.
- **Missing:** a Java-typed entry point. Today a Java caller builds Clojure persistent maps and
  reads keyword-keyed maps back. A ~100-line adapter class (`KbCosmos.get(String topos)` returning
  `Map<String,Object>`) would remove the friction; nothing else about Java is unsolved.

### 3.2 Python

- **Available now:** a proven, dependency-free stdio client (the board's `mcp_client.py`), and
  measured per-call latency of 20–87 ms.
- **Missing:** nothing for reads. For writes: an implementation of `canonical-args-form` (§2.5),
  which is currently only testable by reading the Clojure. A conformance-vector file would make it
  implementable in an afternoon.

### 3.3 JavaScript / TypeScript

- **Node:** no client exists, but the shape is trivial — `child_process` for stdio, or `fetch` for
  HTTP. `tools/list` gives the schemas.
- **Browser:** blocked today, and not by the protocol — see §4.2.
- **Missing:** a published client, and a same-origin deployment story.

### 3.4 What each language needs that does not exist yet

| language | smallest thing that unlocks it |
|---|---|
| Java | a typed adapter over `facade/handle` (~100 lines) |
| Python | nothing for reads; canonical-form test vectors for writes |
| Node | a ~150-line client (copy the Python one) |
| browser | one same-origin proxy (§4.2) |

---

## 4. Frontend

### 4.1 A read-only explorer has everything it needs — on the protocol side

The tools a document explorer needs already exist and are reads:

| need | tool |
|---|---|
| list the corpus | `kb_page {n, include_payloads:false}` (topos/kind/title only) |
| open a document | `kb_syntagma_render {topos}` |
| show provenance | `kb_cite {topos}` |
| show what quotes what | `kb_spans {topos}` |
| search | `kb_search {query, mode}` |
| one ranked answer with attribution | `kb_ask {query}` |
| counts | `kb_stats` |

Nothing in that list is missing. A viewer is a thin client over an already-complete read API.

### 4.2 The browser constraint, measured

A webapp served from `localhost:3000` cannot call `localhost:8080/mcp`, for two independent
reasons, both observed in §1.2:

1. the browser sends an `OPTIONS` preflight for a JSON `POST`, and the server answers **405**;
2. even for a non-preflighted request, the response carries **no `Access-Control-Allow-Origin`**,
   so the browser withholds the body from the page.

The server's `Origin` check is *stricter* than CORS and runs first — a foreign origin is refused
403 — but strictness is not the problem; the absence of the CORS response headers is.

**Two ways forward, and the recommendation between them:**

- **(a) A same-origin gateway (recommended).** Serve the UI and reverse-proxy `/mcp` from one
  origin (nginx, Caddy, or a ~50-line static+proxy server). No framework change, no widening of
  the endpoint's security posture, and `Origin` becomes the same host:port — already allowed.
- **(b) Add `OPTIONS` + `Access-Control-Allow-Origin` to `transport.http`.** A small, well-scoped
  change, but it is a **security decision**: it chooses which page origins may drive the endpoint,
  and it must not become "allow all" by default. If taken, gate it on an explicit allowlist env
  var, and keep the existing loopback default.

### 4.3 An editor is a different question

Writes need the gate: a signed request, a verified principal, and an in-force grant (grants are
ordinary pieces; revocation is a superseding `kb_fork`). What a browser can and cannot do:

- **Capability:** a browser *can* sign Ed25519 via WebCrypto — Chrome/Edge 137+, Firefox 129+,
  Safari 17+ (caniuse, `SubtleCrypto sign: Ed25519`), so the algorithm is no longer the blocker.
- **Custody:** a signing key held in page JavaScript is exposed to any XSS and to any extension.
  A browser editor therefore needs the key **outside the page** (a native helper, a passkey-style
  keystore, or a same-origin middleware that holds it and signs server-side).
- **Identity:** `KB_AUTH_TOKEN` is one static shared secret with no per-user identity
  (`SECURITY.md`); per-user identity comes from the P1 layer. A middleware tier that maps a
  session to a principal is the missing piece, and it is exactly the "middleware" the brief asks
  about.

**Verdict:** a read-only explorer is a small project. A browser editor is a middleware project,
not a frontend one.

---

## 5. Middleware

What this repo already has, and what a middleware tier would add or duplicate:

| existing layer | what it is | status |
|---|---|---|
| the message board | a consumer that admits `:message` pieces and polls with a cursor — a message layer built ON the cosmos, not beside it | shipped, under UAT |
| koine | cross-cosmos resolution: global refs, policies, budgets, trust tiers | F2b local-file registry shipped; **F2c network handlers not built** |
| the MCP gate | Origin → bearer → signature → grants → verb axis | shipped |

A middleware tier would add exactly three things the above do not:

1. **a same-origin gateway** (§4.2) — TLS termination, CORS resolution, token injection;
2. **session → principal mapping**, so a web user is a Prosopon rather than a shared token;
3. **fan-out/caching** for read-heavy UIs — but only over the surface API, never over the store.

What it must **not** do: read the EDN file (§1.5) or re-implement the gate. A middleware that opens
the store duplicates the authority model in a second place, and the repo's rule against parsing the
store exists precisely to prevent that.

---

## 6. Recommendation, and the first three steps

**Recommendation: standardize on the held MCP connection as THE integration surface. Do not build
per-language SDKs. Build one gateway and publish one contract.**

The reason is measured, not stylistic: the surface is already complete (27 tools, both transports,
a shipped stdio client in 180 dependency-free lines), and the only real costs are (i) a browser
cannot reach it cross-origin and (ii) a non-Clojure writer cannot easily sign. Both are
infrastructure and documentation problems, not protocol problems.

**First three steps, in order:**

1. **Publish the wire contract** — `docs/integration-contract.md`, generated from the live
   `tools/list` plus the §2.2 rules and five golden request/response pairs (one per shape: a
   `kb_page` array wrapped as `{"result": …}`, a rendered syntagma, a citation manifest, a search
   hit with `:degraded`, a `kb_stats`). This kills the two-spellings problem (§2.4) with a file
   the server can regenerate, so it cannot rot the way prose citations do.
2. **Ship the same-origin gateway** — option (a) in §4.2. It is the difference between "a webapp
   is impossible" and "a webapp is a static page plus fetch". Prefer it to loosening the endpoint.
3. **Publish canonical-form conformance vectors** for `canonical-args-form` (§2.5): a small table
   of `args → expected canonical string → expected SHA-256`. That is what makes a Python or JS
   *write* client feasible; without it, writes from those languages are a research project each.

**What would change this recommendation:**

- If the dominant consumer turns out to be a **Java service**, do §3.1's typed adapter first — it
  removes the boundary entirely and is smaller than the gateway.
- If **no browser ever writes**, step 3 can wait indefinitely; steps 1–2 still pay for themselves.
- If koine's **network handlers (F2c) ship**, a cross-cosmos gateway becomes a middleware product
  rather than a proxy, and the ranking above should be revisited.

---

## 7. Gaps — what this note does NOT determine

1. **No JavaScript client was written or benchmarked.** §3.3's "~150 lines" is an inference from
   the Python client's size, not a measurement.
2. **MCP-over-HTTP per-call latency was not measured.** The §0 figures are stdio. The HTTP path
   was probed for status codes only.
3. **The facade `POST /kb` was not run.** It has no launcher; §1.3 comes from source
   (`facade/serve!`, `facade/handle`), not from a live call.
4. **No real browser was used.** §4.2's conclusion rests on the server's measured responses
   (`OPTIONS` → 405, no ACAO) and on standard browser behavior, not on a page I loaded.
5. **The `pr-str` trap is derived from the source, not demonstrated** by a failing Python
   signature. The claim is that `canonical-args-form` is Clojure-specific; the fix (conformance
   vectors) would settle it empirically.
6. **WebCrypto Ed25519 support is cited, not tested** (caniuse, `sign: Ed25519`). The *custody*
   argument in §4.3 does not depend on that number.
