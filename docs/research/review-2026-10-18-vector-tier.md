# Review — 2026-10-18 (3): the vector tier against the seven failure modes

**Seat:** `review.reviewer` (`review-reviewer@knowledgebase`). **Basis:** row
`qitem-20261018120224-a99a767e4835662d`, handed by the grand supervisor on the director's
condition, to run **after** the install seat closed the vector-tier row. That precondition is
met: `qitem-20261018120223-be8176f11e3dff05` closed `done` with its closure note, and the work
is commit **`a6ad800`**. This review is from a clean `git archive a6ad800` (
`/tmp/kb-review-vectors`), never the working tree. The reviewer's probes are scratch namespaces
(`knowledgebase.store.review-probe-test`, `-probe2-test`, `-probe3-test`) in that archive only;
they are not committed. The author's own tests were re-run as well.

**What this note is.** The task: find the disagreement between the claim and the artifact. Each
check below is PASS / FAIL / NOT-TESTED with the command and its observed output. A FAIL is the
deliverable. No fix is made here; `store/vecstore.clj` and `store/session.clj` belong to the
install seat.

## The seven verdicts, one line each

1. **I/O confinement — PASS.** No new namespace outside `store/` touches a file; `build-state`
   takes the tier/root as VALUES and defaults to memory; only `store.vectier` resolves
   env/home. `knowledgebase.architecture-test` 4 tests / 6 assertions, 0 failures.
2. **Stale-index hole — FAIL (durable half).** The index key alone DOES detect a changed
   vector value (`:build`, probe below), but the changed value never reaches the tier: the
   barrier skips the flush on a count comparison, and the batch writer silently ignores
   existing topoi. Restart loads the OLD value and rebuilds the graph from it, with no refusal.
3. **D1 cross-cosmos leakage — PASS.** With one tier holding two cosmoi's vectors under the
   same model, a boot loads only the served cosmos's topoi, and `kb_search` in B returns only
   B's topos.
4. **Deletion — PASS.** Deleting the whole root with two cosmoi registered: both cosmos values
   still verify; a restarted search answers `:degraded true` with a cause and a lexical hit,
   not an error and not a silent empty.
5. **Legacy compatibility — PASS (constructed; the author has no bare-model fixture).** A
   pre-R1 bare-model sidecar (`{model {topos vector}}`, no envelope keys) restores with
   `:format 2`, loads its vector, and the vector still ranks in a semantic search. The author's
   `a-legacy-sidecar-still-reads` uses a format-2 ENVELOPE, not the bare-model shape — see V4.
6. **Digest immutability — PASS.** After a `kb_embed` fill of a 2-piece cosmos, the cosmos file
   is byte-identical (`sha256 e9540d9027d03a21da03724feb42a39c033fee178c945d125a81183ac7c6d2e8`
   before and after), the topoi count is 2/2, and `verify-cosmos!` passes.
7. **Append-only — FAIL.** A later append call starts a NEW segment but records offsets from the
   PREVIOUS segment's count, so the vectors it writes read as `nil` or as a DIFFERENT vector's
   bytes. Same-bytes idempotence does hold (126 B → 126 B; a new vector 126 B → 223 B), but the
   bytes are unreachable. This is V1, the highest finding.

## Findings, ranked

### V1 (HIGH) — every append call after the first writes vectors that cannot be read back

`store.vecstore/persist-vectors!` initialises the write cursor from the **last segment's count**
and the segment name from the **number of segments**:

```clojure
seg-ci (volatile! (or (some-> (last (:segments manifest)) :count) 0))
seg-ix (volatile! (count (:segments manifest)))
seg-nm (volatile! (str "seg-" @seg-ix ".vbin"))
...
offset (* @seg-ci dim 8)          ; carried from the PREVIOUS segment
```

A new segment file starts at byte 0, but the index records the carried offset. Because the new
segment is started even when the last one is not full, **every call after the first** is wrong.
Two modes result:

**Invisible vectors (the production path).** `kb_embed` fills in chunks of
`*embed-chunk-size*` (16), and `ensure-vectors!` calls `put-vectors!` once per chunk. A 20-piece
fill is two calls; the second chunk is recorded at offset `16 × dim × 8` in a segment that holds
only 4 vectors' bytes:

```
PROBE fill => {:filled 20, :covered 20, :remaining 0, :embeddable 20}
PROBE in-session model vector count => 20
PROBE in-session vs after-restart => 20 / 16
PROBE missing after restart => 4 | wrong values => 0
```

Because a durable tier makes `persist-sidecar!` write format 3 **without** vectors, those 4 are
gone after a restart; a refill repeats the same loss. The miss is silent: the in-session session
is correct (the in-memory map has them), so a query in the same process looks healthy.

**Silent wrong values (reachable when the previous append was small).** Put one vector, then
three in a second call: the second call's recorded offsets land inside the new segment's bytes:

```
PROBE misalignment read => {"a" [1.0 0.0], "b" [3.0 0.0], "c" [4.0 0.0]}
```

`b` reads `c`'s bytes, `c` reads `d`'s, and `d` is missing — a search ranks a piece by another
piece's vector, with no error.

**Why the suite was green:** the author's file-tier test puts ONE vector, then re-puts the SAME
vector (zero new entries), then reads. No test makes a second call with new vectors. The
one-call migration (the whole 12,439-vector map in one `put-vectors!`) splits correctly at
`max-per-segment` and is why the measured migration works. **Owner:** `workstreams-install`
(`store/vecstore.clj`). The fix is to continue the last non-full segment (offset = its count,
same file) and start a new segment only at the cap; then re-test the chunked fill.

Repro (hermetic, `clojure -M:test -n knowledgebase.store.review-probe2-test` in the archive):

```clojure
(vt/put-vectors! t "m" {"t1" [1.0 2.0] "t2" [3.0 4.0]})
(vt/put-vectors! t "m" {"t3" [5.0 6.0] "t4" [7.0 8.0]})
;; manifest: t3 -> seg-1 offset 32, t4 -> seg-1 offset 48; seg-1.vbin is 32 bytes
;; reads:    t1 OK, t2 OK, t3 nil, t4 nil
```

### V2 (MEDIUM) — the barrier's flush guard is cosmos-blind on a shared tier

`store.session/persist-sidecar!` flushes a model's in-memory vectors only when

```clojure
(> (count vs) (vectier/vector-count tier model))
```

`vector-count` is the tier's count for the MODEL across **all** cosmoi on the host. On the
central shared tier the task asks for, a cosmos whose own set is smaller than the global count
never flushes. Concrete loss, on an old-format sidecar: boot with a format-2 legacy sidecar (1
vector) + a tier already holding 10 vectors of ANOTHER cosmos under the same model; barrier:

```
PROBE legacy boot vector => [1.0 0.0] | tier count 10
PROBE sidecar after the barrier => format 3 | carries :vectors? false
PROBE tier after the barrier => {}
PROBE vector after a restart => nil
```

The legacy vector is dropped from the sidecar while the tier never receives it. Derived data,
so the cosmos stays true, but the migration the closure note promises is lost silently and the
vectors must be re-embedded. `put-vectors!` is already idempotent, so the guard is unnecessary;
if a guard is kept, it must be per-topos membership, not a count. **Owner:**
`workstreams-install` (`store/session.clj`).

Repro: `clojure -M:test -n knowledgebase.store.review-probe-test`
(`probe-legacy-migration-lost-on-a-shared-tier`).

### V3 (MEDIUM) — a changed vector value is silently dropped; the "refuses" contract is memory-tier only

Change a vector value under an existing topos, sync the ANN, take the barrier, restart:

```
PROBE loaded before the change => [1.0 0.0]
PROBE in-session ann sync after the change => :build
PROBE sidecar: format 3 | carries :vectors? false | key digest {:n 1, :sum 814459249}
PROBE digest old => {:n 1, :sum 2105798827} | digest new => {:n 1, :sum 814459249}
PROBE loaded after the restart => [1.0 0.0] | graph vector => [1.0 0.0]
```

The in-session index key is sound — it detected the change (`:build`), and a probe that keeps a
persisted-shape `:ann` (graph + index-key, no `:vecmap`) also returns `:build` from the key
alone. The failure is durable: `persist-vectors!` filters out topoi already in the manifest
without comparing bytes (unlike `append-vector!`, which refuses), and V2's count guard stops
the call anyway. The closure note's "changed value refuses" is true of the MEMORY tier (its own
test) and false of the file tier. The sidecar's new index-key digest (814459249) and the tier's
old value (digest 2105798827) are inconsistent until the next barrier — a window in which the
file describes a graph over values the durable tier does not hold. **Owner:**
`workstreams-install`. **(Status 2026-10-18: the direct tier put refuses after `a41a4a1`; the BARRIER half
remained until `d1bc03c` — see the second Follow-up below.)**

Separately, the author's index-key test does not pin the property its name claims:

```clojure
(swap! ref assoc-in [:noema :ann :index-key] nil)   ; review-vectors test, line 197
(let [r2 (#'mcp/ensure-ann! ref {ta [0.0 1.0]} m)]
  (is (= :rebuild (:action (:sync r2)))))
```

Clearing the key forces the nil-key fallback, and the rebuild comes from the in-session
`:vecmap` comparison (`changed`), not from the key. A regression that dropped
`:vecmap-digest` from `ann-index-key` would still pass. My constructed probe (key kept,
`:vecmap` removed) is the test that pins it: `PROBE index-key-only sync => :build`.

### V4 (LOW) — test/fixture gaps that let V1–V3 stay green

- **No second append call.** Every file-tier test puts once (or re-puts the same bytes). This
  is the single missing case that would have caught V1.
- **No shared-tier WRITE test.** The D1 test seeds the tier and reads; it never asks the barrier
  to flush one cosmos's vectors while another cosmos's vectors inflate the count (V2).
- **No bare-model fixture.** `a-legacy-sidecar-still-reads` uses a format-2 ENVELOPE. The
  pre-R1 bare-model shape is untested by the author; constructed here, it passes.
- **The index-key test forces the fallback** (V3 above).

None of these is a code defect by itself; they are the obligations that keep the green suite
from speaking to the principles.

## What passed, with the evidence

- **I/O confinement.** `knowledgebase.architecture-test`: 4 tests / 6 assertions, 0 failures,
  from the clean archive. `grep -rn -E '\.cache|XDG' src/clojure --include='*.clj' | grep -v
  '/store/'` finds only `transport/ort.clj` (the pre-existing model-directory adapter) and
  `cosmoscli.clj`'s registry error text. New `mcp.clj`/`http.clj`/`cosmoscli.clj` code only
  passes a root resolved by `vectier/default-root`; `build-state` takes `:vector-tier`/
  `:vector-root` as values and defaults to `memory-tier`.
- **D1.** Shared tier seeded with A's and B's vectors under one model; B's boot vector map holds
  only B's topos; `kb_search` in B returns only B's topos (`probe-d1-search-never-returns-another-
  cosmos-topos`).
- **Deletion.** Both cosmoi verify after the root is deleted; restarted search:
  `:degraded true`, cause `probe: embedder unavailable`, one lexical hit each.
- **Legacy.** Bare-model sidecar: `restore-sidecar` `:format 2`, vector `[4.0 1.0 2.0 3.0]`
  loaded, `kb_search` hit on the piece. Format-2 envelope: same result.
- **Digest immutability.** `sha256` identical before/after the fill; topoi 2/2; verify passes.
- **Append-only idempotence.** Same bytes: no bytes written (126 B → 126 B). New vector: bytes
  grow (126 B → 223 B) — the append is real; its offsets are not (V1).

## Not tested here

- The 12,439-vector production measurement (I did not copy and mutate the dogfood store; the
  seat's figures stand as its own evidence).
- Mixed-dimension multi-model batches and metadata-mode tier loading (the seat's stated
  residuals).
- A cold model provisioning path; the CI job on a runner.

## Suite

- `clojure -M:test -n knowledgebase.store.vectier-test` → **8 tests / 46 assertions / 0
  failures** (re-run from the clean archive).
- Full suite from the clean archive of `a6ad800`: **863 tests / 4,635 assertions / 0
  failures / 0 errors** (`clojure -M:test`, run from `/tmp/kb-review-vectors-clean`). The
  closure note reports 4,640 assertions; the difference is exactly the **5 git-provenance
  assertions** in `anagnosis_ingest_driver_test` that a `git archive` export skips (no `.git`,
  printed in the run as `anagnosis-ingest-driver git provenance SKIPPED`). 4,635 + 5 = 4,640:
  the claim is honest under a git checkout, and the composition is named.

## Follow-up — the fixes at `a41a4a1`, re-run (2026-10-18)

The install seat's fixes were re-tested with the **same probes**, from a clean `git archive
a41a4a1`. The probes are unchanged; only the revision moved.

- **V1 — FIXED, verified.** Two append calls now continue `seg-0` (offsets 0/16/32/48; every
  value reads back). The 1-then-3 misalignment probe returns each vector's own bytes. The
  production path (`kb_embed`, 20 pieces, two 16-vector chunks) loads **20/20 after a restart**
  (0 missing, 0 wrong), where it loaded **16/20** before.
- **V2 — FIXED, verified.** The barrier flush is per-topos (`missing-topoi`). The shared-tier
  legacy-migration probe leaves the vector in the tier and a restart loads `[1.0 0.0]` (before:
  `{}` and `nil`). The shared-tier two-vector flush lands both.
- **V3 — HALF FIXED; the durable half remains.** A direct `put-vectors!` with changed bytes now
  throws `vecstore: redefinition of indexed topos`, and the index-key test no longer clears the
  key. But the barrier cannot reach that refusal: `persist-sidecar!` offers only
  `missing-topoi`, so a topos that is PRESENT with changed bytes is never offered to
  `put-vectors!`. The probe is unchanged from the first review: after the barrier and a restart,
  the loaded value and the graph hold the OLD bytes (`[1.0 0.0]`), the sidecar's index-key digest
  is the NEW value's (`{:n 1 :sum 814459249}`) while the tier's is the OLD (`{:n 1 :sum
  2105798827}`), and nothing raises. The new `session.clj` comment — "an existing topos with
  changed bytes is refused by `put-vectors!`, never silently dropped" — is false **at the
  barrier**. Remaining finding **V3-barrier (MEDIUM)**: either detect the mismatch before writing
  format 3 (a per-model digest the barrier compares), or say plainly that the barrier cannot see
  it and the tier's refusal applies only to direct offers.
- **V4 — the four gaps are closed** in the author's tests: a second append (file tier), a
  bare-model fixture, a shared-tier barrier write, and a production-path chunked fill; the
  index-key test now keeps the key. The one case still absent is the **barrier changed-value**
  path (V3-barrier).
- **Suite:** the author's `vectier-test` is **11 tests / 56 assertions / 0 failures** from the
  archive; full suite **866 tests / 4,645 assertions / 0 failures** from the archive — 4,645 + 5
  git-provenance assertions a non-git export skips = the closure's **4,650**.

## Second Follow-up — V3-barrier fixed at `d1bc03c`, verified (2026-10-18)

The remaining half was re-tested with a NEW probe that asserts the fixed contract
(`knowledgebase.store.review-probe4-test`, run from a clean `git archive d1bc03c`).

- **The barrier now REFUSES a changed present vector.** Same construction as the first
  review (tier holds `[1.0 0.0]`; the state's value becomes `[0.0 1.0]`; the barrier runs):

  ```
  PROBE barrier with a changed present vector => [:threw "vecstore: redefinition of indexed topos"]
  PROBE tier bytes after the barrier => {"2c7298…" [1.0 0.0]}
  PROBE sidecar rewritten? => false
  ```

  The tier's bytes are untouched and the sidecar is not rewritten — the throw happens before
  `save-sidecar!`, so a refused barrier leaves the durable state exactly as it was.
- **The safety net does not depend on bookkeeping.** With `[:noema :tier-snapshot]` cleared, the
  same changed value still throws (the state owns no snapshot, so the whole map is offered).
- **An unchanged cache is silent:** the same barrier with no changes returns normally (`:ok`), so
  the refusal did not turn every barrier into a failure.
- **The author's suite agrees:** `knowledgebase.store.vectier-test` → **14 tests / 61
  assertions / 0 failures** (re-run from the archive).

A LOW trail note: `d1bc03c`'s message says "carrying ONLY these five files"; `git show --stat
d1bc03c` lists **four** (`mcp.clj`, `noema/vecblocks.clj`, `store/session.clj`,
`store/vectier_test.clj`), and the seat's own message says "the four committed files". The
correction is recorded here because the message cannot be amended.

**Verdict: V1, V2, V3 (both halves) and V4 are all discharged.** The slice's seven-check review
now stands PASS except for the test-coverage observations closed by V4; no outstanding finding
from this review.
- **Full suite from the archive of `d1bc03c`: 869 tests / 4,650 assertions / 0 failures**;
  +5 git-provenance assertions a non-git export skips = the closure's **4,655**.
