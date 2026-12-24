# Guide — zero to a working cosmos

*Everything below was executed against this repo before being written down; copy-paste
and it will run.* Concepts are defined in [`GLOSSARY.md`](GLOSSARY.md); the reasoning lives
in [`WHY.md`](WHY.md); the deep machinery in [`ARCHITECTURE.md`](ARCHITECTURE.md); every agent
tool catalogued in [`MCP.md`](MCP.md).

Requirements: JDK 17+ and the [Clojure CLI](https://clojure.org/guides/install_clojure).
From the repo root (`deps.edn` already puts `src/clojure` on the classpath).

---

## 1. Authoring by hand (REPL)

Start a REPL:

```bash
clojure -M       # a plain REPL on the repo classpath (there is no `repl` namespace to require)
```

The four acts of authorship — admit matter, tie bonds, fork editions, compose arrangements:

```clojure
(require '[knowledgebase.cosmos    :as c]
         '[knowledgebase.syntagma  :as sy]
         '[knowledgebase.topos     :as topos]
         '[knowledgebase.dispatch  :as d])

(def gab {:name "gabibbo"})
(def cec {:name "ceccherini"})

;; 1. Birth: admit a hyle under its content-derived topos.
;;    Identity = SHA-256(type | provenance | payload) — equal essence, equal address.
(def ch1 (topos/of "capitolo-uno"))
(def k1 (c/birth c/empty-cosmos ch1
                 {:kind :payload :payload "Il cosmo è un grande archivio."
                  :demiourgos gab}))

;; 2. Ekdosis: a divergent edition hangs off the same parent. Nothing overwritten.
(def alt (topos/of "capitolo-uno-variante"))
(def k2 (c/fork k1 ch1 alt
                {:kind :payload :payload "Ogni citazione paga il suo debito."
                 :demiourgos cec}))
(c/alternatives-of k2 ch1)
;;=> #{<digest of alt>}          both editions coexist

;; 3. Syndesmos: a bidirectional bond between existing pieces.
(def k3 (c/link k2 ch1 alt))
(c/backlinks-of k3 alt)
;;=> #{<digest of ch1>}          backlinks are map lookups, not crawls

;; 4. Methexis + Syntagma: an anthology that PARTICIPATES in chapter one.
;;    `methexis` mints an identity-transparent address; the syntagma composes
;;    participants, never copies.
(def m        (c/methexis k3 ch1))
(def ant-tpos (sy/syntagma-topos "Antologia" "ceccherini"))   ; stable address: title+maker
(def k4       (sy/compose m "Antologia" "ceccherini"
                          [(c/methexis-topos ch1)]))

;; Rendering is methexis-transparent — participation shows through as the original:
(d/render k4 (c/hyle-at k4 ant-tpos))
;;=> ["Il cosmo è un grande archivio."]
```

Notes on the model, each one load-bearing:

- Every step **returns a new cosmos value** (`k1 … k4`); nothing mutated in place.
  Keeping any earlier value around means keeping that whole world alive — that is what
  makes forks free and time-travel trivial.
- Writing hyle that already exists (same kind/provenance/payload) is a no-op-collision:
  admission errors rather than silently replacing. Dangling references error too.
- The topos of a *methexis* is deterministic over the extent it asserts
  (`sha256("methexis|<source>")` for a whole piece, `sha256("methexis|<source>|<off>|<len>")`
  for an extent), which is why drivers can predict it without asking.

A checked end-to-end demonstration (authoring → three backends → live agent session):

```bash
clojure -M -e '(load-file "scripts/e2e_demo.clj") ((resolve (quote e2e-demo/-main)))'
```

---

## 2. Persistence (snapshot-in / snapshot-out)

Because a cosmos is an immutable value, saving is serializing a snapshot — no dirty
tracking, no migrations. Every backend passes one conformance suite
(`knowledgebase.store/conforms?`).

```clojure
(require '[knowledgebase.store     :as store]
         '[knowledgebase.store.edn :as edn])

(def st    (edn/edn-store "/tmp/guide-cosmos.edn"))
(store/save! st k4)         ; atomic: temp file, FileChannel.force, ATOMIC_MOVE
(= k4 (store/restore st))                 ;=> true   full round-trip equality
```

Backend | When | Backed by
|---|---|---|
| memory | tests, REPL | atom |
| **EDN file** | default when path ends `.edn` | one human-readable file — your universe is `cat`-able |
| **SQL/JDBC** | path ends `.db` (tested on SQLite) | block layout over JDBC tables |
| **Apothiki** | path is a directory | digest-addressed blocks + manifest (CID/IPFS model) |
| Kubo | explicit opt-in | IPFS RPC codec (gated behind `KB_KUBO_RPC=1`) |

Semantic vectors never touch the cosmos file's digests: they live in a sidecar named
`<cosmos.edn>.noema.edn`, regenerable at any time (pure derived data).

---

## 3. Serving agents over MCP

Same store selection rules apply via `KB_COSMOS`; writes persist automatically
(persist-mode eager by default):

```bash
# stdio — plug into Claude Desktop or any MCP host
KB_COSMOS=/tmp/guide-cosmos.edn clojure -M:mcp

# streamable HTTP with SSE — hosted agents
KB_COSMOS=/tmp/guide-cosmos.edn KB_HTTP_PORT=8080 \
  clojure -M -e '(require (quote [knowledgebase.transport.http :as h])) (h/-main)'
```

Hand-shaking with the stdio server directly (JSON-RPC 2.0, one object per line):

```jsonc
{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18"}}
{"jsonrpc":"2.0","id":2,"method":"tools/list"}
{"jsonrpc":"2.0","id":3,"method":"tools/call",
 "params":{"name":"kb_stats","arguments":{}}}
```

Persist modes (`KB_PERSIST_MODE`): `eager` (default — every write flushed synchronously,
`:persisted true`), `debounced` (background drain within `KB_PERSIST_DEBOUNCE_MS`,
default 2000), `manual` (nothing persists until `kb_persist`). Bulk loading convention:
deferred writes (`"defer": true`) plus a `kb_persist` barrier every ~1–1.5k operations —
that is how the ~11.3k-piece production cosmos was built, entirely over MCP.

Embedding-backed search needs no daemon since `9aa5ad8`: the BUNDLED in-process backend
(ONNX Runtime + a WordPiece tokenizer, model `bge-small-en-v1.5` int8) is the DEFAULT
whenever its directory resolves — `KB_EMBED_ONNX_MODEL_DIR` when set, else the
provisioner's cache (`~/.cache/kb-embed-models/bge-small-en-v1.5-int8` for the process
user). Ollama (`KB_OLLAMA_URL`, default `http://localhost:11434`, model
`KB_EMBED_MODEL`, default `nomic-embed-text`) stays SERVED as the fallback.
`KB_EMBED_ONNX=0` opts out of the bundled default; only then does a dead Ollama endpoint
matter, and semantic/hybrid searches degrade loudly to flagged lexical instead of failing.

---

## 4. Search in three modes

Ask the server what it serves before blaming search: `kb_stats` carries `:models`, the
advertised `{pinned-id capability}` registry (the bundled pin appears when its directory
resolved at boot). No daemon is needed for the bundled backend — `curl
http://localhost:11434/api/tags` is only relevant when Ollama is the backend you mean to use.

Then over MCP: `kb_search` with mode `lexical` (multi-term AND, tf-idf + snippets),
`semantic` (embedding similarity), or `hybrid` (rank fusion; per-hit component scores,
always auditable). Hybrid without a backend returns lexical hits wrapped in an explicit
`:degraded true`. Cold corpi fill embeddings budgeted (`mcp/*max-fill-per-call*`,
default 250/call) and flag partial coverage `:indexing`; run `kb_embed {limit}` until
`remaining` hits zero for a warm cache. On real caches the ANN index (`noema.hnsw`)
answers similarity queries in ~37 ms p50 where linear scanning takes ~212 ms — see
[`ARCHITECTURE.md`](ARCHITECTURE.md).

Working habits that pay off at scale: exact links beat search (~1000× cheaper) — search
to *find* addresses, then follow syndesmoi outward; paginate headers-only
(`include_payloads=false`, ~10× cheaper per page, up to 200 headers/page).

---

## 5. Extending: your own datatype in ten lines

Open multimethods dispatch on `(:kind piece)`; new kinds register from their own
namespace and touch zero core files — this is enforced by test:

```clojure
(ns my.project.types.geo)

(require '[knowledgebase.dispatch :as d]
         '[knowledgebase.topos    :as topos])

;; ONE required method. Both dispatch fns are (fn [cosmos piece]) — TWO arguments.
(defmethod d/render :geo [_ {:keys [payload]}] [(:lat payload) (:lon payload)])

;; OPTIONAL: only when the kind needs a recipe other than the default
;; (kind|maker|payload, which already covers any kind). It MUST return a TOPOS —
;; a raw string is not an address, and the boot verifier will refuse it.
(defmethod d/topos-of :geo-utm [_ {:keys [payload demiourgos]}]
  (topos/of (str "GeoUTM|" (:name demiourgos "") "|" (:zone payload) "|" (:e payload))))
```

Admit the piece at its derived address — `(d/topos-of nil piece)` is the same recipe the
boot verifier uses, so the round trip is green:

```clojure
(def piece {:kind :geo :payload {:lat 41.9 :lon 12.5} :demiourgos {:name "ada"}})
(c/admit c/empty-cosmos (d/topos-of nil piece) piece)
```

Such pieces participate in identity, linking, pagination, search and rendering like any
native kind. Proof-of-concept lives in `src/clojure/knowledgebase/types/url.clj`.

## Where next

- [`WHY.md`](WHY.md) — the problem, the Nelson/Xanadu lineage, each commitment argued.
- [`ARCHITECTURE.md`](ARCHITECTURE.md) — namespaces, invariants, complexity guarantees.
- [`MCP.md`](MCP.md) — all 27 agent-facing tools with schemas and semantics.
- [`CURATION.md`](CURATION.md) — the anthology pattern: discovery → bind →
  transclude → compose → persist, with citation manifests.
- [`../AGENTS.md`](../AGENTS.md) — contributor/agent conventions; current state and priorities
  in [`ROADMAP.md`](ROADMAP.md), the dated history in [`handoffs/HANDOFF-LOG.md`](handoffs/HANDOFF-LOG.md).
