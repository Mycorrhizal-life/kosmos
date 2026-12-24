# ISO/IEC 27002:2022 control assessment — KnowledgeBase

> **Naming note:** the cross-cosmos layer referenced in this assessment
> (`knowledgebase.federation`) is now called **Koine** (κοινή) —
> `knowledgebase.koine`; see [GLOSSARY](../GLOSSARY.md). This file is a dated
> record and keeps its original wording.

**Date:** 2026-10-06 · **Revision:** 5 · **Scope:** initial assessment at commit
`18c00a4`; updated after the first hardening commits `3d34e73` + `996ad03` (revision 2),
the second hardening pass `112fce7` + `bfcdf46` + `c128cd1` + `7bbbc4e` (revision 3:
verified windowed reads, optional static Bearer auth, a gating dependency scan with Jackson
patch pins, and the legacy-tier re-key), the second work day `541833c` + `6cc74fb`
(revision 4), and the ingestion/evaluation arc `91a3349` + `5ce26a4` + `89424f1` + `bbf88fa` +
`d7b0fa0` (revision 5: a new runtime dependency and a new UNTRUSTED-input parser, the
single-file store ceiling quantified, and the first retrieval-quality evidence — which found a
silent correctness bug the test suite had not). **No §2 count changed at revision 5** — the
new labels below stay within their existing PARTIAL rows; what changed is the evidence, the
attack surface and the backlog. · **Method:** static source read with `path:line` evidence;
four independent read-only evidence passes (transport/access, crypto/supply chain, data-at-rest,
secure SDLC) whose load-bearing claims were re-checked first-hand in the assessment session.
Revision 5 re-ran the full suite, read the new namespaces first-hand, and took the scale
arithmetic from [wikipedia-benchmark-sources.md](wikipedia-benchmark-sources.md).

## 1. Scope statement (read this first)

ISO/IEC 27001 specifies an **information security management system** — a
*organizational* object. ISO/IEC 27002:2022 is its implementation guidance: the Annex A
checklist of **93 controls** in four themes:

| Theme | Controls | Assessable in a source repository? |
|---|---|---|
| 5 Organizational | 37 | Partly — only the product-relevant subset |
| 6 People | 8 | No — no personnel dimension exists in code |
| 7 Physical | 14 | No — facilities belong to the operator, not the artifact |
| 8 Technological | 34 | Yes — this is the artifact's own surface |

Consequently **27001 certification is not obtainable from, or assessable against, a
codebase**; that would require the operating organization, its people, its facilities and
its processes. What this document gives is a product-level conformance self-assessment of
the technical surface, plus the software-relevant organizational controls. Themes 6 and 7
are marked N/A en bloc in §4.

### 1.1 Assessed trust model

The repo does not document a threat model, so the assessment uses the one its code
implies:

- single operator, single writer;
- the MCP caller is trusted;
- the network endpoint is loopback-only;
- **confidentiality of stored content is not a goal** (pieces are plaintext; digests are
  deterministic and public by construction).

Under that model many GAP rows are deliberate design, not defects. Each risk in §5 names
the **trigger** that turns it from acceptable to blocking. The relevant trigger for most
of them is the roadmap's own Federation/Consumability arcs: any deployment to a hosted or
multi-tenant agent service.

### 1.2 Legend

`OK` implemented and evidenced · `PARTIAL` partially implemented / partial coverage
· `GAP` absent · `N/A` out of scope for a repository, with the reason given.

## 2. Verdict summary

| Theme | Assessed | OK | PARTIAL | GAP | N/A |
|---|---|---|---|---|---|
| 5 Organizational (subset) | 28 | 1 | 14 | 12 | 1 |
| 6 People | 8 | — | — | — | 8 |
| 7 Physical | 14 | — | — | — | 14 |
| 8 Technological | 34 | 1 | 20 | 6 | 7 |

The theme-5 row is the product-relevant subset of the 37 organizational controls, counted at
control granularity across the §3 table (28 controls: rows 5.19–5.23 and 5.24–5.27 aggregate
five and four controls respectively; 5.17 is N/A *by absence*). Theme 8 is the full 34-control
checklist. Revision 2's numbers did not reconcile with its own §3/§5 tables, so these were
recomputed from them at revision 3.

**Genuine strengths** (useful as ISMS evidence if one is ever built):

- **8.27 Secure architecture & engineering principles** — immutable values, pure core,
  enforced I/O confinement, acyclic namespace graph, no eval/exec, prepared statements.
- **8.28 Secure coding** (largely) — no injection surface found anywhere.
- **8.20 Network security** — both HTTP adapters bind loopback by default and refuse a
  non-loopback bind unless a token is configured.
- **8.31 Separation of dev/test/prod** and **8.34 Protection during audit testing** —
  hermetic tests in temp dirs; the QA harness deliberately ran against scratch copies.
- **5.33 Protection of records** and **5.35 Independent review**.

**No concealed gaps.** The manager-facing overview (`docs/report/`) already declares
authentication/authorization, TLS, encryption at rest, GDPR erasure, multi-tenancy and
compliance evidence as *planned and ticketed, not built*. This assessment independently
confirms that list and adds the integrity/durability findings in §6.

## 3. Theme 5 — Organizational (product-relevant subset)

| Control | Status | Evidence |
|---|---|---|
| 5.8 Information security in project management | PARTIAL | `test/knowledgebase/architecture_test.clj:12-84` enforces 3 structural invariants; no security requirements or acceptance criteria in the suite |
| 5.9 Inventory of information and other associated assets | PARTIAL | runtime deps enumerated `deps.edn:4-6`; no lockfile, no SBOM |
| 5.12 Classification of information | GAP | no classification of stored hyle; all pieces are equal and plaintext |
| 5.13 Labelling of information | GAP | none |
| 5.14 Information transfer | GAP | `kb_share`/`kb_cite` export inline with no policy enforcement; federation access policy is design-only (`docs/research/federation-sketch.md`); no TLS |
| 5.15 Access control | PARTIAL | an optional static Bearer token (`KB_AUTH_TOKEN`) now gates every HTTP request on both adapters (missing/wrong header → 401; `knowledgebase.transport.auth:14-57`), and a non-loopback bind is refused without one (`assert-bind-allowed!`); the default remains unauthenticated loopback. **Limit:** one shared secret, opt-in, no per-user identity or authorization, no TLS, no rate limiting (`bfcdf46`) |
| 5.16 Identity management | GAP | optional demiourgos `:key` enters provenance only; no verification path wired |
| 5.17 Authentication information | N/A by absence | no credentials exist in the system to protect |
| 5.18 Access rights | PARTIAL | access is now gated by the optional shared token (5.15), so an operator can withhold access by not distributing it; **but** there are no roles, no per-caller provisioning and no revocation — every holder of the shared secret has identical full rights (`bfcdf46`) |
| 5.19–5.23 Supplier relationships / ICT supply chain / cloud | PARTIAL | direct deps version-pinned, git deps tag+SHA pinned (`deps.edn:11-12,24`); CI actions pinned to commit SHAs with least-privilege `permissions: contents: read`, Dependabot for github-actions, and a GATING clj-watson dependency-vulnerability scan in CI (`.github/workflows/ci.yml`, `.github/dependabot.yml`, `996ad03`, `c128cd1`); its first run found transitive Jackson advisories, remediated by patch pins (`c128cd1`); revision 5 added **jsoup** as the third functional runtime dependency (`org.jsoup/jsoup:1.23.2`, MIT, no transitive deps — the ingestion layer's HTML parser), covered automatically by the same scan; **but** still no lockfile, no SBOM, no vendor assessment, and Dependabot **cannot see `deps.edn`** (no ecosystem — the clj-watson CI job is the only automated visibility) |
| 5.24–5.27 Incident management | GAP | no process; the nearest control is loud `:degraded` flagging on embedder outage (`mcp.clj:645`) |
| 5.28 Collection of evidence | GAP | **no persisted timestamps exist anywhere** (no `created-at`/`Instant/now` in `src`); WAL records carry op args but no caller and no time, so who/when is unreconstructable |
| 5.29 Information security during disruption | PARTIAL | snapshot restore + WAL replay + torn-tail tolerance (`store/journal.clj:64-90`) |
| 5.30 ICT readiness for business continuity | PARTIAL | atomic + forced single-file writes (`store.atomic/replace-file!`, `3d34e73`) so a snapshot is never torn; the same writer carries the legacy-tier re-key (`scripts/rekey_legacy_tiers.clj`, `7bbbc4e`), which validated the migrated value in memory before replacing the file; **but** the parent directory is not fsynced (the rename itself can be lost on a reordering filesystem), and there is still no backup, no replication and no restore drill |
| 5.31 Legal, statutory, regulatory and contractual requirements | GAP | no `LICENSE`, no `CHANGELOG`, no `VERSION` file in the repository |
| 5.32 Intellectual property rights | GAP | as 5.31; the generated POM declares no license |
| 5.33 Protection of records | PARTIAL (strong) | content-addressed immutability, no in-place edit, append-only WAL, stale-write refusal under CAS; restore re-derives each piece's address and refuses a mismatch (`store/verify-cosmos!`, `3d34e73`), and windowed reads are now verified at the single choke point `store.enfilade/materialize-window` (`112fce7`); **but** no retention policy |
| 5.34 Privacy and protection of PII | GAP | no PII concept and no erasure path; immutability conflicts with erasure by construction |
| 5.35 Independent review of information security | OK | repeated external audits + UAT rounds 4–9 + standing QA harness: `docs/research/mcp-audit-2026-08.md`, `mcp-tester-round3.md`, `usertest/SUGGESTIONS.md` |
| 5.36 Compliance with policies, rules and standards | PARTIAL | `AGENTS.md`, `docs/UAT_RUNBOOK.md`, `docs/CURATION.md` are written procedures; no security policy |
| 5.37 Documented operating procedures | PARTIAL | config and operating modes are documented (`docs/MCP.md`, `docs/UAT_RUNBOOK.md`); no runbook for security operations |

## 4. Themes 6 and 7 — N/A

**6.x (People, 8 controls):** N/A. Screening, terms of employment, awareness, disciplinary
process, post-termination responsibilities, confidentiality agreements, remote working and
event reporting are organizational controls over personnel. None has a code representation.
The nearest artifact-level proxy is `AGENTS.md` (operating instructions for agents).

**7.x (Physical, 14 controls):** N/A. Physical security perimeters, entry controls,
equipment siting/protection, clear desk, secure disposal and the like belong to whoever
operates the host. The only touchpoint in-repo is that all stores are plaintext files under
the process umask (§6.1) — a *logical* finding, recorded under 8.20/8.24 rather than 7.x.

## 5. Theme 8 — Technological (full checklist)

| Control | Status | Evidence |
|---|---|---|
| 8.1 User endpoint devices | N/A | — |
| 8.2 Privileged access rights | PARTIAL | the whole HTTP surface is now gated by the optional shared token (5.15), and a non-loopback bind is refused without one; **but** any holder of the token has identical full rights, there are no roles or privileged/unprivileged split, and the default loopback configuration is still ungated (`bfcdf46`) |
| 8.3 Information access restriction | PARTIAL | an unauthenticated HTTP caller is refused with 401 before any parsing or state change (`bfcdf46`); on loopback with no token configured, all 26 tools remain reachable by any caller |
| 8.4 Access to source code | PARTIAL | single repo; no in-repo evidence of branch protection or review gates |
| 8.5 Secure authentication | PARTIAL | an optional static Bearer token, compared in constant time (`MessageDigest/isEqual`; `knowledgebase.transport.auth`), gates both HTTP adapters; a non-loopback bind without a token refuses to start; **but** it is one shared secret, opt-in, with no TLS, no rate limiting and no rotation/revocation (`bfcdf46`) |
| 8.6 Capacity management | PARTIAL | response caps (`mcp.clj:1099-1120`), embed fill budget 250, vecstore segment roll 10k (`store/vecstore.clj:24`), WAL checkpoint 1000; request bodies now hard-capped (default 8 MiB; `KB_MAX_BODY_BYTES` overrides it on the MCP HTTP adapter, the facade adapter takes `:max-body-bytes`; 413 over cap) with a bounded daemon handler pool (default 16) on both HTTP adapters (`3d34e73`); revision 5 quantifies the STORE ceiling: `store.edn` whole-file `pr-str`/`slurp` bounds a single file at ~2 GB ≈ ~1.05M hyle ≈ ~100k articles, and `restore` rebuilds the whole cosmos in memory — full Wikipedia (~76M pieces / ~148 GB EDN) is ~70× over ([wikipedia-benchmark-sources.md](wikipedia-benchmark-sources.md)); **no** disk quota or free-space check |
| 8.7 Protection against malware | N/A | no execution surface: no `Runtime.exec`/`ProcessBuilder`/`eval`/`load-file` in `src` |
| 8.8 Management of technical vulnerabilities | PARTIAL (strengthened) | CI actions pinned to commit SHAs, least-privilege `permissions: contents: read`, weekly Dependabot updates for github-actions (`.github/workflows/ci.yml`, `.github/dependabot.yml`, `996ad03`); a separate **gating** `dependency-scan` job now runs clj-watson (`github-advisory` strategy, `GITHUB_TOKEN`, no `continue-on-error`) on every push/PR (`c128cd1`), and its first run found four transitive Jackson advisories, remediated by patch-pinning `jackson-core`/`-smile`/`-cbor` to 2.18.11 (`c128cd1`; post-fix scan: 0 vulnerable); revision 5's new runtime dependency (jsoup, `91a3349`) is covered automatically by the same scan — the only automated visibility, since Dependabot has no `deps.edn` ecosystem; **but** no lockfile/SBOM, and dev/alias dependencies are not scanned |
| 8.9 Configuration management | PARTIAL | env-var configuration, documented (`docs/MCP.md:94`); no hardened baseline or drift check |
| 8.10 Information deletion | GAP | no piece purge in the demiourgia op set; superseded Apothiki blocks are never removed (`store/apothiki.clj:37-41`); SQL deletes are not vacuumed |
| 8.11 Data masking | GAP | none |
| 8.12 Data leakage prevention | N/A | no PII concept |
| 8.13 Information backup | GAP | absent |
| 8.14 Redundancy of information processing facilities | GAP | single store; the Kubo backend is a codec, not replication |
| 8.15 Logging | PARTIAL | operational logs only — startup banner (`transport/http.clj:185-188`, now reporting `auth: enabled|disabled` but never the token), flusher/embedder failures; error detail now goes to stderr with a `kb: internal error:` prefix and the stdio server's stdout is pinned to protocol-only (JSON-RPC) bytes (`3d34e73`); **no** access log and **no** persisted timestamps |
| 8.16 Monitoring activities | GAP | — |
| 8.17 Clock synchronization | N/A | no persisted timestamps exist to skew; their absence is the finding under 5.28 |
| 8.18 Use of privileged utility programs | N/A | — |
| 8.19 Installation of software on operational systems | PARTIAL | CI pins JDK 17 and Clojure CLI 1.12.0.1479 (`ci.yml:12-17`); no runtime installation policy |
| 8.20 Network security | PARTIAL (good) | both HTTP adapters bind loopback by default (`transport/http.clj:108-109`, `facade.clj:621-622`) and refuse a non-loopback bind unless a token is configured (`auth/assert-bind-allowed!`) — the boundary is now enforced at startup rather than only by convention |
| 8.21 Security of network services | PARTIAL | the two HTTP adapters can require an optional static Bearer token (`bfcdf46`); **but** there is still no TLS anywhere (the token travels in clear text), and Ollama (`transport/noema_client.clj:70-76`) and Kubo (`store/kubo.clj:22-28`) remain unauthenticated |
| 8.22 Segregation of networks | PARTIAL | I/O confinement is enforced structurally by `architecture_test.clj`, not at the network layer |
| 8.23 Web filtering | N/A | — |
| 8.24 Use of cryptography | PARTIAL | SHA-256 content addressing and base64url public-key fingerprinting (`topos.clj:17`, `cosmos_id.clj:22-32`); no confidentiality cryptography, no signing/verification built, no key lifecycle |
| 8.25 Secure development life cycle | PARTIAL | TDD discipline, green CI gate, repeated external audits; no security-requirements phase and no threat model |
| 8.26 Application security requirements | GAP | no documented app-sec requirements |
| 8.27 Secure system architecture and engineering principles | OK | immutable values, pure core, enforced I/O confinement, acyclic requires, no eval/exec, prepared statements, content-addressed integrity |
| 8.28 Secure coding | PARTIAL (strong) | no injection surface found: JDBC parameterized only (`store/sql.clj:47-64`), `clojure.edn` (not `read-string`) for untrusted EDN, no SQL string building, no shell. Exception messages no longer reach callers verbatim: the pure `knowledgebase.redact/message` scrubs absolute paths and backend URLs at every `.getMessage`-into-payload site, the full detail goes to stderr, and user content is never scrubbed (`3d34e73`). **But** tool arguments remain coercion-only, not schema-validated (`mcp.clj:1099-1120`) |
| 8.29 Security testing in development and acceptance | PARTIAL | `test/knowledgebase/http_auth_test.clj` exercises the auth surface specifically: unit tests, negative cases (missing/wrong header → 401, non-loopback bind refused), a refused write leaving the cosmos untouched, and the token never appearing in a response or on stdout/stderr (`bfcdf46`); `integrity_test` pins tampered-block refusal; revision 5 adds **retrieval-quality evidence**: `knowledgebase.dokimasia` + `scripts/dokimasia_beir.clj` score a BEIR baseline (scifact/nfcorpus × lexical/semantic/hybrid, k=10), and that QUALITY measurement exposed a silent correctness bug the full suite had not — semantic search capped hits at 10 on the ANN path (`bbf88fa`, now pinned by a real-HNSW regression test); **but** there is still no injection, fuzz or adversary-simulation testing |
| 8.30 Outsourced development | N/A | — |
| 8.31 Separation of development, test and production environments | PARTIAL (good) | tests use `createTempDirectory`/tmpdirs and pass explicit paths instead of reading `KB_COSMOS`; two suites are env-gated hermetically (`real_corpus_test`, `store/kubo_test`) |
| 8.32 Change management | PARTIAL | git history with descriptive commits; CI actions now SHA-pinned (`996ad03`); **no** CHANGELOG, no version in `deps.edn` |
| 8.33 Test information | PARTIAL (good) | generated fixtures in temp dirs; the env-gated real-corpus test is read-only against a copy |
| 8.34 Protection of information systems during audit testing | PARTIAL (good) | the QA harness ran exclusively against scratch copies, leaving the live universe untouched (`usertest/SUGGESTIONS.md`) |

## 6. Findings beyond the control matrix

These three were **doc/implementation drift**, not merely missing controls — the code did
not do what its own docstrings claimed. All three were closed in `3d34e73`; the analyses
below are kept as the evidence that motivated the fixes, each with its resolution appended.

### 6.1 Integrity is trusted, not verified, at rest

Apothiki's namespace docstring says corruption is detectable because a block's name must
equal its digest. No restore path performs that check:

- Apothiki: reads blocks by filename and parses them (`store/apothiki.clj:54-58`).
- EDN: whole-file `edn/read-string` + normalize (`store/edn.clj:28-30`).
- SQL: selects `digest, piece` and trusts both (`store/sql.clj:91-92`).
- Enfilade blocks are read by stored path, not re-hashed (`store/enfilade.clj:154-156`).

Content-addressed identity is the system's central claim; a corrupted or swapped block was
silently served under the wrong name.

**Resolved (`3d34e73`):** `store/verify-cosmos!` re-derives every piece's topos with the open
`dispatch/topos-of` recipe at the boot boundary — after snapshot restore and after WAL replay
— and refuses to boot on a mismatch (ex-data names the topos, derived address and kind). The
store conformance suite asserts the invariant for all four backends; `integrity_test.clj`
pins tampered EDN/Apothiki/SQL blocks refused. Revision 3 extended the same oracle to
windowed reads at `store.enfilade/materialize-window` (`112fce7`; see §9), so the residual is
now only the un-fsynced parent directory on an atomic replace.

### 6.2 Snapshot writes are not atomic and not durable

Every "atomic write" is `spit tmp` → `io/copy` → delete tmp, e.g. `store/edn.clj:22-25`,
`store/apothiki.clj:44-48`, `store/journal.clj:44-52`, `store/vecstore.clj:35-42`. `io/copy`
streams into the destination in place, so a crash mid-copy leaves a partially written
target; and no `fsync`/`FileChannel.force` exists anywhere. This contradicts the ROADMAP's
"temp+rename" description. `store/vecstore.clj:20-22` already imports
`Files`/`StandardCopyOption` but never calls `Files/move` — the intent was there.

**Resolved (`3d34e73`):** `store.atomic/replace-file!` writes `<target>.tmp`,
`FileChannel.force true`, then `Files/move` with `ATOMIC_MOVE` (falling back to
`REPLACE_EXISTING` where the filesystem lacks atomic move), and replaces the `io/copy` idiom
at every snapshot/manifest/spine site; write-once content-addressed blocks keep their plain
guarded spit. Residual: the parent directory is not fsynced, so a rename itself can be lost
on filesystems that reorder directory updates.

### 6.3 Error output discloses internals

`facade.clj:543-545` returns the exception class name and message to the caller; store and
embedder failures surface `.getMessage` (`mcp.clj:645`, `:1031-1033`, `:1069-1071`), which
can embed filesystem paths and backend URLs. Stack traces are never emitted (good), and
malformed JSON returns a generic `parse error` (good).

**Resolved (`3d34e73`):** the pure `knowledgebase.redact/message` scrubs URLs (first) and
absolute POSIX paths from every exception-message-into-payload site, while the full
unredacted detail is logged to stderr; user content is never scrubbed. Residual: redaction is
deliberately conservative — relative paths and single segments such as `/etc` are not
matched, to avoid corrupting ordinary diagnostics.

### 6.4 New attack surface — document ingestion parses UNTRUSTED input (revision 5)

`knowledgebase.anagnosis` + `scripts/anagnosis_ingest.clj` (commit `91a3349`) accept a
document a user supplies — HTML, DOCX (a ZIP of XML), PDF, Markdown, text — and parse it.
That is the repo's first untrusted-data parser, so it is recorded rather than assumed.

**What is actually enforced (read from the code).**
- Malformed input produces LOUD structured errors, never a silent empty ingest:
  `read-document` returns `{:status :error :cause {:malformed-document | :unknown-block-kind |
  :unsupported-format | :empty-input | :missing-title …}}`; the BEIR loaders in Dokimasia
  raise `ex-info` on a malformed JSONL/qrels line rather than skipping it. A rejection is
  never an empty document.
- The external PDF extractor is invoked through a `ProcessBuilder` **argument LIST**
  (`scripts/anagnosis_ingest.clj:63`, `["pdftotext" "-layout" <path> "-"]`) — never a shell
  string — so a hostile FILENAME cannot inject a command. There is no `Runtime.exec`/shell
  path anywhere in `src/` (the existing no-exec posture holds).
- HTML is parsed by jsoup, whose recovery is spec-defined; the adapter calls only the pure
  `Jsoup/parse` on a String — never `Jsoup/connect` or a File-opening API — so parsing stays
  computation, not I/O.
- The DOCX adapter reads `word/document.xml` from in-memory bytes with a NAMESPACE-AWARE JDK
  XML parser (no external entities are resolved by default in the JDK's `DocumentBuilderFactory`).

**What is NOT enforced (honest gaps, now backlog items).**
- **No resource limits on a hostile document.** The driver reads an input file with
  `Files/readAllBytes` (`:123`) and the whole document is materialized in memory; a very large
  or deeply nested document is bounded only by the JVM heap.
- **No decompression-bomb guard.** A DOCX is a ZIP (`ZipInputStream` in `formats/docx.clj`);
  a crafted archive can expand far beyond its download size with no ratio or total-size check.
- **No sandboxing of the external tool.** `pdftotext`/`ebook-convert` run with the process's
  full privileges on the operator's filesystem; the driver trusts whatever they emit.
- No timeout on the external extractor process and no cap on the extracted text before it
  becomes payloads.

Under the assessed trust model this is acceptable for a single trusted operator ingesting
their own documents; it becomes blocking the moment ingestion is exposed to third-party
content or run as a service. See §8 backlog items 11–12.

## 7. Top risks, ranked

| # | Risk | Controls | Status | Trigger that makes it blocking |
|---|---|---|---|---|
| R1 | No authN/authZ; loopback is the only boundary — any local process, or anything with host-network access, gets full read, write and whole-universe export | 5.15, 8.2, 8.3, 8.5 | **PARTIALLY CLOSED (`bfcdf46`)** — an optional static Bearer token gates every request on both HTTP adapters and a non-loopback bind is refused without one, so the endpoint can now be exposed deliberately rather than only by accident. Honest limits: ONE shared static secret, no per-user identity, opt-in (unset = today's unauthenticated loopback behaviour), and no TLS, no rate limiting, no rotation/revocation | any non-single-operator deployment |
| R2 | Integrity trusted, not verified, at rest; writes non-atomic and non-durable | 5.33, 8.24, 5.30 | **CLOSED (`3d34e73`, residual shrunk by `112fce7`)** — digest re-verification at the boot boundary (`store/verify-cosmos!`) + `ATOMIC_MOVE`/`force` writes (`store.atomic/replace-file!`); revision 3 extended the same oracle to windowed reads at the single choke point (`store.enfilade/materialize-window`). The only residual is that the parent directory is not fsynced after the rename (a rename itself can be lost on a reordering filesystem) | closed |
| R3 | No transport hardening: unbounded `slurp` body, no read timeout, no size cap, no TLS | 8.6, 8.20, 8.21 | **PARTIALLY CLOSED (`3d34e73`)** — hard byte cap + bounded daemon handler pool on both HTTP adapters; optional caller authentication now exists (R1), but TLS is still absent, and `com.sun.net.httpserver` exposes no per-request read timeout (slow-drip clients are bounded only by the cap and the pool) | any non-loopback exposure |
| R4 | No supply-chain controls: no lockfile, no dependency scanning, mutable action tags | 8.8, 5.19–5.23 | **PARTIALLY CLOSED (`996ad03`, strengthened by `c128cd1`)** — CI actions SHA-pinned, least-privilege token, Dependabot for github-actions, and a GATING clj-watson `dependency-scan` job on every push/PR (it found four transitive Jackson advisories on its first run; patched by pinning the three Jackson artifacts to 2.18.11). Residual: no lockfile/SBOM and no scanning of the dev/alias deps | CI/publishing trust |
| R5 | No audit trail and no timestamps anywhere — who/when is unreconstructable | 5.28, 8.15, 8.16 | **STILL OPEN** | any incident response or shared deployment |
| R6 | Immutability vs erasure: no delete path; GDPR erasure impossible by construction | 5.34, 8.10 | **STILL OPEN** | handling of personal data |
| R7 | Error output discloses internal paths and backend URLs | 8.28, 5.14 | **CLOSED (`3d34e73`)** — every exception-message-into-payload site scrubbed by the pure `knowledgebase.redact` (`<path>`/`<url>`), full detail logged to stderr; user content pinned byte-identical by test. Residual: redaction is deliberately conservative (relative paths and single segments like `/etc` are not matched, to avoid corrupting ordinary diagnostics) | closed |
| R8 | Ingestion parses untrusted documents with no resource limits: `Files/readAllBytes` materializes the whole input, no decompression-bomb guard on DOCX ZIPs, the external PDF extractor runs unsandboxed with no timeout | 8.6, 8.28, 8.26 | **NEW (revision 5, `91a3349`)** — malformed input fails LOUDLY (structured errors, never a silent empty ingest) and the extractor is invoked via a `ProcessBuilder` argument LIST (no shell injection, §6.4); **but** the size/ratio/timeout/sandbox gaps above are unmitigated | ingesting third-party content, or exposing ingestion as a service |

## 8. Remediation backlog

Ordered by risk reduced per unit of effort. Status is updated as work lands.

| # | Action | Controls | Status |
|---|---|---|---|
| 1 | Re-verify the topos of every piece on restore; refuse loudly | 5.33, 8.24 | **DONE** (`3d34e73`; `test/knowledgebase/integrity_test.clj`) |
| 2 | `Files/move` with `ATOMIC_MOVE` + `fsync` replacing `io/copy` | 5.30, 5.33 | **DONE** (`3d34e73`; `test/knowledgebase/atomic_write_test.clj`) |
| 3 | Bound request body size and set read timeouts on both HTTP adapters | 8.6, 8.20 | **DONE** (`3d34e73`; `test/knowledgebase/http_bounds_test.clj`) — size cap + bounded handler pool; no per-request read timeout is expressible with `com.sun.net.httpserver`, see §9 |
| 4 | Redact exception class/path from responses; log locally | 8.28, 5.14 | **DONE** (`3d34e73`; `test/knowledgebase/redact_test.clj`, `test/knowledgebase/mcp_stdout_test.clj`) |
| 5 | Optional static token (env) and refuse non-loopback bind without it | 5.15, 8.2, 8.5 | **DONE** (`bfcdf46`; `test/knowledgebase/http_auth_test.clj`, `SECURITY.md`, `docs/MCP.md`) — `KB_AUTH_TOKEN` gates both HTTP adapters; a non-loopback `KB_HTTP_HOST` without a token refuses to start |
| 6 | `dependabot.yml`, SHA-pinned CI actions, `SECURITY.md` | 8.8, 8.32 | **DONE** (`996ad03`, `c128cd1`) — actions SHA-pinned, Dependabot for github-actions, `SECURITY.md`, and the gating runtime-dependency scan now runs in CI; residual gaps (no lockfile/SBOM, dev/alias deps unscanned) are tracked under 8.8 / 5.19–5.23 |
| 7 | `LICENSE` + `CHANGELOG` + version in `deps.edn` | 5.31, 5.32, 8.32 | open — **the maintainer deferred the licence choice**: no `LICENSE` file was added in either hardening pass, so this is a pending decision, not an oversight |
| 8 | Persist `:at` on WAL records (or a separate audit ledger) | 5.28, 8.15 | open |
| 9 | Retention/erasure policy for pieces and derived data | 8.10, 5.34 | open — design work |
| 10 | Strict (or warning) write path on the low-level `cosmos/admit` API, so a driver cannot build an unservable universe | 5.33, 8.27 | open — asked by the revision-4 UAT regression lesson; `cosmos.clj:27` accepts any key, while `demiourgia/admit-hyle` refuses a mismatch |
| 11 | Resource limits on ingestion: cap the input file / decoded text size, guard DOCX ZIP expansion (ratio + total), timeout the external extractor | 8.6, 8.28 | open — revision 5's new attack surface (§6.4, R8): `Files/readAllBytes`, unbounded `ZipInputStream`, no extractor timeout |
| 12 | Sandbox/limit the external PDF extractor (separate user, no network, restricted cwd) | 8.28, 8.7 | open — today `pdftotext`/`ebook-convert` run with the operator's full privileges (revision 5, §6.4) |
| 13 | A streaming/block store so capacity is not bound by a Java `String` (~2 GB ≈ ~1M hyle) | 8.6 | open — the full-Wikipedia prerequisite ([wikipedia-benchmark-sources.md](wikipedia-benchmark-sources.md)) |

## 9. Remediation record

Filled in as the hardening set lands; each row links the commit and the test that pins it.

| # | Action | Commit | Test |
|---|---|---|---|
| 1 | Digest re-verification on restore | `3d34e73` | `test/knowledgebase/integrity_test.clj` (unit + tampered EDN/Apothiki/SQL blocks refused at the boot boundary); the store conformance suite in `test/knowledgebase/store_test.clj` asserts the invariant for all four backends |
| 2 | Atomic replace + force | `3d34e73` | `test/knowledgebase/atomic_write_test.clj` |
| 3 | Request bounds (byte cap + bounded handler pool) | `3d34e73` | `test/knowledgebase/http_bounds_test.clj` |
| 4 | Error redaction | `3d34e73` | `test/knowledgebase/redact_test.clj` (+ `test/knowledgebase/mcp_stdout_test.clj` for stdout purity) |
| 5 | Optional static token + non-loopback bind guard | `bfcdf46` | `test/knowledgebase/http_auth_test.clj` (10 tests / 51 assertions); `SECURITY.md` |
| 6 | CI/supply chain hardening | `996ad03` | `.github/workflows/ci.yml`, `.github/dependabot.yml`, `SECURITY.md` (configuration, not a test) |
| 6b | Gating dependency-vulnerability scan + Jackson patch pins | `c128cd1` | `.github/workflows/ci.yml`, `deps.edn` (configuration); first scan found 4 transitive Jackson advisories, post-fix scan 0 |
| 8.24/5.33 | Windowed-read verification at the single choke point | `112fce7` | `test/knowledgebase/integrity_test.clj` (`span-source-outside-window`, `tampered-window-refused`) |
| 5.33/5.30 | Legacy-tier re-key (idempotent) | `7bbbc4e` | `scripts/rekey_legacy_tiers.clj` — all three tiers boot at 0 mismatches; a second run writes nothing |
| 5.33 / 8.6 / 8.29 | Ingestion purity + store ceiling + first retrieval-quality baseline | `91a3349`, `5ce26a4`, `bbf88fa` | `test/knowledgebase/anagnosis_test.clj` (purity, determinism, idempotent re-ingest, `store/verify-cosmos!` on an ingested cosmos, loud structured failures); `test/knowledgebase/dokimasia_test.clj` (metrics + BEIR loaders); the BEIR baseline in `target/bench/dokimasia/report.edn`; the ANN 10-cap pinned by `test/knowledgebase/facade_test.clj` (`semantic-search-honors-limit-on-the-ann-path`) |

### Measurements and honest limits

The figures below come from a measurement run on the real production corpus
(`target/bench/regrow/cosmos.edn`, 11,359 pieces, ~11.06 MB of payload) on an AMD Ryzen 5
9600X, JDK 17, warm JVM. A cold single pass observed in this session was 444 ms for
verification, consistent with the figure recorded here.

- **Digest verification cost:** `verify-cosmos!` median **341 ms** vs `restore` median
  **222 ms** — ≈1.54× the restore it rides on, ≈31 ms/MB, linear in payload bytes. A full
  `build-state` boot (restore + verify + sidecar + zetesis seed) totalled **1675 ms**.
  Verification is a one-time boot cost; metadata-only boot verifies the empty cosmos
  trivially.
- **Writes:** `store.atomic/replace-file!` writes a `.tmp`, `FileChannel.force true`, then
  `Files/move` with `ATOMIC_MOVE` (falling back to `REPLACE_EXISTING` where unsupported).
  Atomicity is pinned by inode-identity tests (a real pre/post discriminator: the old
  `io/copy` idiom left the inode unchanged) in `test/knowledgebase/atomic_write_test.clj`.
  Honest limit: the parent directory is not fsynced, so a rename itself can be lost on
  filesystems that reorder directory updates.
- **Bounds:** `413` for over-cap bodies and for over-cap `Content-Length`; tests in
  `test/knowledgebase/http_bounds_test.clj`. Honest limit: no read timeout is expressible
  with `com.sun.net.httpserver` (not faked).
- **Redaction:** `knowledgebase.redact/message` (URLs first, then absolute POSIX paths with
  ≥2 segments); the full unredacted message goes to stderr; tests in
  `test/knowledgebase/redact_test.clj`; stdout purity pinned in
  `test/knowledgebase/mcp_stdout_test.clj`. Honest limit: redaction is applied only where a
  message enters a payload — it is not a general output filter.
- **Integrity tests:** `test/knowledgebase/integrity_test.clj` (unit + tampered
  EDN/Apothiki/SQL blocks refused at the boot boundary).
- **Window verification:** `store.enfilade/materialize-window` assembles the requested
  window plus the transitive `:source` chain of every requested `:span` (`address-deps`,
  cycle-guarded, render-through kinds `:span`/`:methexis`) and proves the result with the same
  `store/verify-cosmos!` oracle (`112fce7`). Cost now captured (revision 4, warm, 11,359-hyle
  corpus, my re-measurement): materializing a window costs ~57–64 µs per piece (session
  recorded 32–51 µs) — 0.4 ms for 1 piece, 1.6 / 5.1 / 13 ms at 10 / 50 / 200 — so verification
  was never the dominant cost; the pre-existing spine re-parse was (§9 fill/cache below).
  Honest limits: a source absent locally (e.g. a global ref) is simply not pulled; the
  expansion is bounded by the spine's leaf-metas; `:syntagma` is deliberately not expanded
  (its render is a vector); block BODIES are re-read per window, not cached, so tampering stays
  detectable.
- **Enfilade artifact cache (revision 4, `541833c`):** every windowed read used to re-parse
  the 3.7 MB spine (~131 ms warm; session recorded 136.9–144.2 ms) regardless of window size.
  `store/enfilade/artifact-fingerprint` (dir + `(size, mtime-nanos)` of `spine.edn` and
  `links.edn`) keys `load-dir-cached`, a `defonce` atom holding exactly ONE load result;
  `materialize-window` reads through it. Measured before → after (warm; my re-measurement —
  session recorded 0.076 / 0.53 / 2.83 / 11.2 ms): n=1 ~131 → **0.4 ms**, n=10 ~131 → **1.6**,
  n=50 ~131 → **5.1**, n=200 ~132 → **13**; a pure cache hit ~0.02 ms. A rewritten artifact
  changes the fingerprint and reloads; one entry means no cross-corpus sharing.
- **Semantic fill path (revision 4, `541833c`):** on the production corpus the fill had been
  unable to converge (coverage stuck at **581**) because one bad payload rolled back a whole
  250-text batch; semantic/hybrid search reported `{:degraded true :cause "ollama embeddings
  call failed"}`. The fix embeds in bounded chunks (`mcp/*embed-chunk-size*`, 16) with a
  per-text fallback, recovers over-long inputs by halving
  (`noema-client/embed-with-slices`: `*max-input-chars*` 6000 → `min-input-chars` 500, then a
  typed `{:reason :context-length}`), and records a still-unembeddable text under
  `[:noema :skipped]`, surfaced in `kb_embed` (`:skipped`/`:skipped-count`), search/similar
  (`:indexing :skipped`) and `kb_stats` (`:vectors-skipped`). The outage guard skips a
  per-text failure only if a sibling in the same chunk embedded OR the failure is the typed
  context-length error, so a dead backend still degrades loudly. Re-verified on the live
  corpus: coverage **581 → 10,631** (the remaining 728 are blank-text structural pointers —
  727 `:methexis` + 1 `:code`; `zetesis/piece-text` reads `:title`/`:payload`/`:url`), skip
  list empty, 26 payloads over 12,000 chars (largest 171,209) all embedded by the ladder;
  re-probed context thresholds 1500/2500/3000 OK vs 6000/12,000/171,209 → HTTP 500.
- **Regrow sidecar (revision 4, data · gitignored):** the refreshed sidecar
  (400,368,182 B) holds 10,631 vectors and a 10,631-node `:ann` (dim 768); pre-fill backup at
  `target/attic/regrow-cosmos.edn.noema.edn.pre-fill-bak` (8,863,840 B, md5
  `a64aea4c48b3c20101ea9b3808b57fbd`, a legacy bare-model file with 581 vectors). Base corpus
  byte-identical (md5 `c36ccf8ef04bfd22ef3c4f5313ed25a7`). Trade-off: boot `build-state`
  ~11–12 s (measured 12,207 ms; recorded 10,897 ms) vs ~1.7 s before, but first semantic search
  **179–249 ms** (measured 249 ms) instead of the ~42 s pure-Clojure cold HNSW build
  (recorded), steady 58–60 ms; hybrid exposes `:lexical-score`/`:semantic-score`. Honest limit:
  the fill path alone does not persist `:ann` (`ensure-ann!` mutates state only); the graph
  reaches disk only via `kb_persist` or a later fill after a search.
- **Store ceiling / scale (revision 5, `[ARITHMETIC]` from
  [wikipedia-benchmark-sources.md](wikipedia-benchmark-sources.md)):** `store.edn` writes and
  reads the whole cosmos as one Java `String`, which caps near **~2 GB ≈ ~1.05M hyle ≈ ~100k
  articles**, and `restore` rebuilds the entire cosmos in memory. Complete enwiki is
  ≈ **76M pieces / ~148 GB as EDN / ~233 GB of float32 vectors** — roughly **70×** the
  single-file ceiling. This is why the benchmark is staged: a streaming/block store is the
  prerequisite for tier 2 (backlog item 13). No capacity figure here is measured on the repo.
- **Retrieval-quality baseline (revision 5, measured — `5ce26a4`):** the first ground-truth
  scores, from `target/bench/dokimasia/report.edn` over BEIR **scifact** (5,183 docs / 300
  queries) and **nfcorpus** (3,633 docs / 323 queries), k=10, semantic = the EXACT linear path
  (`mcp/*ann-enabled*` bound false):

  | dataset | mode | nDCG@10 | recall@10 | precision@10 | MRR@10 | hits |
  |---|---|---|---|---|---|---|
  | scifact | lexical | 0.0180 | 0.0175 | 0.0020 | 0.0200 | 7 |
  | scifact | semantic | 0.5154 | 0.6474 | 0.0727 | 0.4821 | 30,000 |
  | scifact | hybrid | 0.5245 | 0.6507 | 0.0730 | 0.4940 | 29,407 |
  | nfcorpus | lexical | 0.1933 | 0.0846 | 0.1276 | 0.3259 | 2,053 |
  | nfcorpus | semantic | 0.1741 | 0.0854 | 0.1229 | 0.2600 | 32,300 |
  | nfcorpus | hybrid | 0.1688 | 0.0808 | 0.1074 | 0.2858 | 17,388 |

  Licences: SciFact (S2ORC abstracts ODC-By 1.0; SciFact claims CC BY 4.0) and NFCorpus
  (**academic use only**). Honest limits: the corpus is small and English; the lexical leg is
  conjunctive AND-only, so its SciFact number is a policy artifact as much as a quality one.

- **Auth:** `knowledgebase.transport.auth` compares the exact `Bearer <token>` string with
  `MessageDigest/isEqual` (constant time), refuses a non-loopback bind before `HttpServer/create`,
  and gates each request before parsing/state change (`bfcdf46`); pinned by
  `test/knowledgebase/http_auth_test.clj`. Honest limits are the ones recorded in 5.15/R1:
  one shared static secret, opt-in, no TLS, no rate limiting, no rotation/revocation.
- **Dependency gate:** clj-watson `v6.1.0` on the `github-advisory` strategy, gating (no
  `continue-on-error`), requires `GITHUB_TOKEN` (`c128cd1`). Its first run found four
  advisories against the transitive `jackson-core 2.17.0` pulled by cheshire 5.13.0; pinning
  `jackson-core`/`-smile`/`-cbor` to 2.18.11 cleared them (post-fix scan: 0 vulnerable).
  Honest limit: no lockfile/SBOM and no scanning of dev/alias deps.
- **Legacy tiers:** all three boot at 0 mismatches after the re-key — `target/bench/cosmos-1.edn`
  (6,989 hyle / 6,323 vectors), `cosmos-2.edn` (13,976 / 12,643), `cosmos-4.edn` (27,950 /
  14,000); sidecar vector keys are a subset of hyle keys with 0 orphans. Open: tiers 2/4 keep
  the legacy sidecar name `cosmos-N.noema.edn`, which `build-state` does not look for, so they
  boot with no vectors; and `target/bench/vecstore-x1/**` is still keyed by the old addresses
  (6,340 keys, 5,673 not in the migrated tier-1 hyle). **Resolved at revision 4:** the sidecars
  were renamed to the canonical `<tier>.edn.noema.edn`, so all three now boot WITH vectors
  (6,323 / 12,643 / 14,000); the `vecstore-x1` item remains open.

### Learnings

- **The dependency gate paid for itself immediately.** The first clj-watson run did not come
  back clean: it found four advisories against a **transitive, patch-level** dependency
  (`jackson-core 2.17.0`, pulled in by cheshire) that no review of `deps.edn` would have
  surfaced. The correct remediation was a **patch pin** (2.18.11 on the three Jackson
  artifacts), not a major cheshire bump — cheshire is the JSON codec behind the entire MCP
  transport, so 5.13.0 stays and only the vulnerable transitive moves. A 6.2.0 cheshire bump
  was tried and reverted as unnecessary risk. Lesson: gate on a scanner whose result can fail
  the build, and prefer the smallest change that clears the finding.
- **Re-keying beat rebuilding for the legacy tiers, and the recovery mattered more than the
  migration.** The tiers could not be regenerated (their SEMANTIC section needs a live Ollama,
  absent here, and a rebuild would have destroyed the embedding vectors), so the fix was to
  re-key addresses from piece content. The first script version had an envelope-nesting bug and
  dropped 5,673 tier-1 payload vectors on a re-run; they were recovered by key match from
  `target/bench/vecstore-x1/` (keys matched; one vector was verified byte-for-byte — full value
  equality of all 6,340 was **not** individually proven). The two original ANN graphs were
  discarded and rebuilt deterministically with the same builder parameters rather than re-keyed,
  and the re-key path was afterwards validated on a synthetic 400-node graph, which caught and
  fixed an `:entry` bug. The base `.edn` was never at risk (atomic writer). Lesson: derive
  addresses from content, validate in memory before writing, and never trust a derived artifact
  you did not just recompute.
- **The drift has a source, and it is still live.** `scripts/mcp_bench.clj`'s `piece-topos`
  still carries the pre-`pr-str` payload recipe, so the tiers were built at stale addresses and
  any future tier rebuild from that script would recreate the drift. The script needs its recipe
  fixed, or the tiers must be re-keyed again; this is recorded as an open item rather than left
  implicit. **FIXED at revision 4 (same commit set):** `piece-topos` now delegates to the
  canonical `dispatch/topos-of` (loading the datatype namespaces as `demiourgia` does), so a
  rebuild from the script can no longer recreate the drift.
- **A hardening change broke a DRIVER that built an unverifiable universe (revision 4).** The
  revision-3 unconditional `store/verify-cosmos!` at the boot boundary made the UAT fixture
  un-bootable: `scripts/uat_seed.clj` admitted its payload pieces at **label hashes** through
  the LOW-LEVEL `knowledgebase.cosmos/admit` (`cosmos.clj:27`), which stores a piece under any
  key it is handed and performs NO verification — unlike the validated write surface
  `demiourgia/admit-hyle` (`demiourgia.clj:222`), which refuses a mismatched topos
  (`{:topos-mismatch …}` at `:251`). The whole matrix crashed (`RuntimeError: server died` /
  `digest mismatch`) with **0 checks executed**; the pre-Oct-4 baseline was 82 PASS / 2 FAIL /
  2 INFO. The fix content-addresses the seeder and makes the harness read a printed manifest
  (`fxaddr`) instead of hardcoding digests, so it cannot drift again — matrix now
  **86 rows / 85 PASS / 0 FAIL / 1 INFO** (Ollama is reachable here, so the semantic legs pass).
  **Lesson:** the low-level cosmos API accepts arbitrary topoi, so a driver/fixture can build a
  universe that cannot be served, and the failure surfaces only at boot. The validated write
  path is the one to use; consider having `cosmos/admit` warn, or offering a strict write path,
  so third-party drivers fail at SEED time (backlog item 10). A second, quieter lesson from the
  same day: a single unembeddable payload must not be able to fail a whole batch, so
  per-payload fault isolation with a loud OUTAGE guard (skip only with a sibling success or a
  typed context-length error) is what keeps a degraded backend from being recorded as
  permanently-unembeddable data.
- **A QUALITY measurement found a silent CORRECTNESS bug the test suite had not (revision 5).**
  Building the BEIR baseline (`5ce26a4`) made the repo ask "what does retrieval actually
  return?", and the answer exposed that `noema/search-semantic` capped hits at 10 on the ANN
  path — it passed `:limit` where `hnsw/knn` reads `:k`, and the exact path's correct use of
  `:limit` hid it with ANN off (`bbf88fa`). `clojure -M:test` had been green throughout, and
  the real-HNSW regression test that now pins it (`facade_test`) did not exist. **Lesson:** a
  correctness suite and a quality harness are complementary, not redundant — the suite proves
  the code does what it says, the harness proves what it does is useful; and a metric that is
  measured against ground truth is a class of test that no unit assertion substitutes for.
  The same pass also showed the two retrieval regimes are genuinely different (lexical AND-only
  is unusable for sentence queries but beats semantic on short keywords), which is why the
  retrieval-policy question is now open rather than "fixed".

### Follow-ups surfaced by this pass

- **CLOSED (`112fce7`) — window materialization is now verified.** It was: `store.metadata/window-cosmos`
  (used by the `:hyle.get` and `:hyle.page` read paths) materialized bare digest lists, so a `:span`
  piece whose source piece was outside the window derived a different address and produced a false
  positive. Now `store.enfilade/materialize-window` is the single choke point that pulls each
  requested span's transitive `:source` chain and returns the result of `store/verify-cosmos!`, so
  every caller is covered. `:syntagma` is deliberately not expanded (its render is a vector).
- **CLOSED (`7bbbc4e`) — the stale legacy bench tiers were repaired by RE-KEYING.** `target/bench/cosmos-1.edn`,
  `cosmos-2.edn`, `cosmos-4.edn` (6,989 / 13,976 / 27,950 pieces, of which 5,656 / 11,310 / 22,618
  mismatched) were built with the pre-`pr-str` payload recipe (`payload|<name>|<raw>` vs today's
  `payload|<name>|<pr-str payload>`). Because a rebuild would destroy the embedding vectors
  (Ollama is absent here), addresses were recomputed from piece content and every reference site
  remapped; all three now boot at 0 mismatches. The tiers remain gitignored derived artifacts;
  the production `target/bench/regrow/cosmos.edn` was already consistent and is untouched.
- **A latent defect this pass exposed and fixed.** The server never loaded the `:url`
  datatype, so its identity recipe fell back to `:default` (wrong addresses for `:url` pieces,
  and boot refusal on the production corpus). `demiourgia` now loads it, and
  `test/knowledgebase/architecture_test.clj` gained an order-independent source-scanning
  invariant (`boot-boundary-loads-every-datatype-that-registers-an-identity-recipe`) that
  fails if a datatype namespace registering a `topos-of` recipe is not loaded by the boot
  boundary. It is structural rather than a runtime check on the multimethod table because
  that table is JVM-global state, so an earlier-loading test namespace would satisfy it
  vacuously in CI.
- **CLOSED (`541833c`, revision 4) — tier sidecar naming drift.** Tiers 2 and 4 kept the LEGACY
  sidecar name `cosmos-N.noema.edn`, which `store.edn/sidecar-path` / `build-state` do not look for
  (they want `cosmos-N.edn.noema.edn`), so they booted with **no vectors** even though the vectors
  existed and were orphan-free. The sidecars (and the near-duplicate `cosmos-1.noema.edn`) were
  renamed to the canonical convention and every consumer was normalised (`usertest/sweep.sh`,
  `scripts/ann_scale.clj`, `usertest/prep_store.clj`, `docs/UAT_RUNBOOK.md`); all three tiers now
  boot WITH vectors (6,323 / 12,643 / 14,000).
- **OPEN — `target/bench/vecstore-x1/**` is keyed by the OLD addresses.** The recovery store used to
  restore the dropped vectors is derived, not wired to a live cosmos: its manifest holds 6,340 keys,
  5,673 of which are not in the migrated tier-1 hyle. Candidate for the same re-key (or removal).
- **CLOSED (`541833c`, revision 4) — `scripts/mcp_bench.clj`'s `piece-topos` carried the stale
  recipe.** It lacked `pr-str`, so a future tier rebuild from that script would recreate exactly the
  drift the re-key removed. It now delegates to the canonical `dispatch/topos-of` (loading the
  datatype namespaces as `demiourgia` does); the inlined methexis recipe is likewise gone.

### Open items added by revision 4

- **`:ann` is not persisted by the fill path alone.** `mcp/ensure-ann!` (`mcp.clj:467`) mutates
  state only; the HNSW graph reaches disk via `kb_persist` (cosmos + sidecar as one barrier) or a
  later fill after a search has populated it. `kb_embed` on a cold boot therefore writes a sidecar
  with no `:ann`. Decide whether a rebuilt graph should persist at fill time.
- **Low-level `cosmos/admit` accepts arbitrary topoi** (`cosmos.clj:27`): the UAT regression's root
  cause. Consider a warn or a strict write path so third-party drivers fail at seed time.
- **Regrow boot cost is now sidecar-dominated** (~11–12 s boot with the ~400 MB `:ann` sidecar,
  first semantic search 179–249 ms): a boot-time budget question, not a defect.
- **Parent-directory fsync is still absent** after the atomic rename, and `com.sun.net.httpserver`
  expresses no per-request read timeout (both unchanged from revision 3).
- **Semantic-federation decisions pending confirmation** (design-only,
  `research/federation-semantic-sketch.md`): query-budget shape; how rich an oracle answer may be;
  pinned model-identity scope / negotiation mode; confirmation of the bundled in-process runtime.
  Federation F2a is a pure core module, **not wired to any transport**; remote backlinks and
  `kb_resolve` are deferred (F2b/F2c).

## 10. How to reproduce

```bash
# correctness baseline
clojure -M:test

# the claims in this document are all static reads; the load-bearing ones are
grep -n 'InetSocketAddress' src/clojure/knowledgebase/transport/http.clj src/clojure/knowledgebase/facade.clj
grep -n 'io/copy' src/clojure/knowledgebase/store/*.clj
grep -rn 'getMessage' src/clojure/knowledgebase/facade.clj src/clojure/knowledgebase/mcp.clj
grep -rn 'fsync\|FileChannel.force\|ATOMIC_MOVE' src/
grep -rn 'System/getenv' src/

# the revision-3 claims, each with its own test/probe
clojure -M:test -n knowledgebase.http-auth-test      # optional Bearer auth + bind guard
clojure -M:test -n knowledgebase.integrity-test      # windowed reads verify / tamper refused
grep -n 'dependency-scan' -A 18 .github/workflows/ci.yml
clojure -J-Xmx14g -M -e "(require 'knowledgebase.mcp) (count (:hyle (:cosmos (knowledgebase.mcp/build-state {:cosmos-path \"target/bench/cosmos-1.edn\"}))))"

# the revision-4 claims, each with its own probe
clojure -M:test -n knowledgebase.federation-test    # F2a: budgets, policy, bare-topos projection
clojure -M:test -n knowledgebase.noema-client-test  # context-length ladder + typed refusal
clojure -J-Xmx4g -M -e "(require '[knowledgebase.store.enfilade :as se] 'knowledgebase.demiourgia) (let [p \"target/bench/regrow/cosmos.edn\"] (time (se/load-dir p)) (time (se/load-dir-cached p)))"
grep -n 'embed-chunk-size\|ensure-ann!' src/clojure/knowledgebase/mcp.clj
```
