# The host-local Koine registry — one user-global file, a per-cosmos key

**Status:** DECIDED 2026-10-18 by the director ("one user-global registry, a per-cosmos key").
Written by `example/records` (`workstreams-records@knowledgebase`) on
`qitem-20261018115454-4c4729722f78fdd1` as the design of record. **Implementation split, with its
state:** `cosmos resolve` LANDED (`8ae8c48`); the registry READER (`store/koine.clj`'s precedence)
and the WRITER verbs (`cosmos init` / `cosmos registry`) are dispatched to
`workstreams-install@knowledgebase` and `workstreams.cli-phase-c@knowledgebase`. Nothing below is a
measurement; it is the contract those slices implement.

## 1. The boundary it lives inside

`AGENTS.md`'s `knowledgebase.koine` bullet, BOUNDARY (DECIDED 2026-10-18): federation is cosmoi on
THIS host, and a network peer waits on transport security (TLS, per-peer auth, rate limiting). The
registry is that boundary's DIRECTORY: it names LOCAL cosmos files. §9 names the one thing it may
not do.

## 2. The file

```
$XDG_CONFIG_HOME/kosmos/cosmoi.edn      # default: ~/.config/kosmos/cosmoi.edn
```

- `$KOSMOS_REGISTRY` overrides the PATH.
- `KOSMOS_REGISTRY=off` (also `false`/`no`/`0`) disables the CONVENTIONAL file; an explicit
  `KB_KOINE_EDN` / `$KOSMOS_REGISTRY` path may still be set, and still wins.
- Written by the CLI ATOMICALLY (`knowledgebase.store.atomic/replace-file!`: temp → force →
  ATOMIC_MOVE) and at mode 600, because the file holds paths to every local cosmos.
- Read through `knowledgebase.store.config/read-config` — the repo's ONE env/file config reader —
  so the registry does not grow a second grammar.

## 3. The entry schema

```clojure
{ "<64-hex key-id>" {:path "/abs/dir/cosmos.edn" :policy :default :trust :untrusted
                     :name "dir-b" :initialized "2026-10-18T12:00:00Z"} }
```

- **The value grammar is exactly `KB_KOINE_EDN`'s** — there is no second schema.
- `:name` and `:initialized` are COSMETIC: the reader ignores them; they exist so
  `registry list` is readable.
- `:path` is ABSOLUTE and names one cosmos store FILE.

## 4. Precedence (highest first)

```
KB_KOINE_EDN (explicit, inline EDN or a path)   >   $KOSMOS_REGISTRY (a path)
  >   $XDG_CONFIG_HOME/kosmos/cosmoi.edn         >   ~/.config/kosmos/cosmoi.edn
  >   {} (empty: every resolve refuses :unknown-key-id)
```

An explicit `KB_KOINE_EDN` WINS; the registry is the FALLBACK, never a merge.

## 5. The key, and how the CosmosId is derived

`cosmos init [dir]` mints ONE Ed25519 key per cosmos at `.kosmos/identity.edn`, mode 600, in the
format `knowledgebase.store.operator-key/read-key` already reads (PKCS#8 raw or PEM) — reusing that
adapter's refusals (a group/world-readable FILE or a group/world-writable containing DIRECTORY is
refused, naming the mode it saw; `--allow-loose-key-file` is the explicit escape). One permission
policy, not two.

The registry key is the **CosmosId**, derived by `knowledgebase.cosmos-id/key-id`: SHA-256 over
`canonical-key-encoding` = `alg | len | base64url(public-key-bytes)`, rendered as 64 hex by the same
`topos/of` family as a piece. It is **self-certifying**: the algorithm is committed by the
fingerprint, so a key-type change is visible in the id. A DNS domain is only a DISCOVERY ALIAS that
resolves to the fingerprint (`_kosmosid.<domain>` TXT); it is not the identity.

`init` is idempotent: re-running in an initialized directory prints the key id and the path and
changes nothing. `--force` is the only way to re-initialize, and it must say what it overwrote.

## 6. Failure discipline

- **Malformed at any level THROWS at boot, naming the file and what was wrong** — the
  `store.config` discipline applied one level up. A malformed registry must NEVER degrade to `{}`:
  a silently empty registry is the failure this design exists to prevent.
- **A registered `:path` that does not exist is a typed refusal at RESOLVE time**, not a boot
  failure and not an empty cosmos: `{:stale-registry-entry {:key-id … :path … :missing true}}` in
  the report's `:refusals`, beside the existing typed causes. ONE stale entry must not stop the
  other entries from serving. This is `cf37de4`'s rule ("a named store that is not there is no
  longer silent") carried to the registry.
- **No verb creates a store at a path it did not itself initialize.** `registry remove` removes an
  ENTRY and never the store.

## 7. The two axes stay orthogonal

`:policy` is DISCLOSURE — what a peer may READ (`:default` | `:allow-all`). `:trust` is what a peer
may ASK FOR (`:untrusted` | `:link`). Neither is ever inferred from the other, and `:allow-all`
never implies `:link`. `cosmos registry trust <key-id> link|untrusted` and
`cosmos registry policy <key-id> default|allow-all` are separate verbs for that reason.

## 8. The verbs that write it

- `cosmos init [dir]` — create the EDN store (refusing an existing one unless `--force`), mint the
  key, derive the CosmosId, register the absolute path, and print ONE document under `--edn`/
  `--json`: `{:key-id … :path … :registry … :created true|false}`.
- `cosmos registry list | show <key-id> | remove <key-id> | trust <key-id> link|untrusted |
  policy <key-id> default|allow-all` — the operator's surface over the file; `remove` says it did
  not touch the store.
- `cosmos resolve <ref> [--materialize]` — reads THROUGH the registry (`8ae8c48`); report-only is a
  read, `--materialize` is gated as before.

## 9. What is NOT decided

- **A registry entry may NOT name a cosmos outside this host.** There is no `:remote` field and no
  URL scheme; `:path` is a local file. **What would change it:** the transport-security arc (TLS,
  per-peer authentication, rate limiting) landing AND a network `CosmosHandler` existing behind it
  — then an entry may name a remote cosmos and the same `:policy`/`:trust` axes apply over the
  wire. Until then, an entry outside the host is a CONFIG ERROR, not a feature.
- Key rotation/revocation beyond `init --force`; multi-user sharing of one registry (it is a
  USER-global file under one operator's `~/.config`); whether `init` should also write a cosmoi
  manifest. None of these are decided here.

## 10. Citations

- `AGENTS.md`: `knowledgebase.store.koine` (the fallback and `KOSMOS_REGISTRY`),
  `knowledgebase.transport.cosmoscli` (the `init` / `registry` verbs), and the server-state
  env-var list.
- `docs/ROADMAP.md`: one line — host-local federation now has a registry.
- Code: `knowledgebase.cosmos-id/key-id`, `knowledgebase.store.operator-key/read-key`,
  `knowledgebase.store.config/read-config`, `knowledgebase.store.atomic/replace-file!`.
