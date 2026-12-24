# Ekdosis ↔ methexis semantics: does a participant see a correction?

> **UPDATE (2026-10-16).** **Two identity recipes changed, by ruling**
> ([`document-content-relations.md`](document-content-relations.md) §10.5): the span ADDRESS is
> now `sha256("span|<source>|<off>|<len>")` — the `<text>` member is DROPPED, because an
> immutable content-addressed source already determines the bytes and text in the address made a
> remote extent unnameable without fetching payload — and the RELATION commits to the EXTENT it
> asserts: `sha256("methexis|<source>|<off>|<len>")`, with the whole piece (the maximal extent)
> keeping `sha256("methexis|<source>")`. So the §5.2 recipe lines quoted below (`span|…|<text>`,
> the methexis identity derived from a span *piece*) are superseded, and so is the §"must stay
> byte-compatible" clause "no digest recipe may change": the recipes change and existing span
> pieces (and participations that pointed at them) are RE-KEYED by migration — 0 in production
> data, 5 spans + 4 spanned participations in the dogfood instrument. `:span` is an address, not
> a piece: validation now happens when the relation is minted.
>
> **Also (2026-10-16, same arc):** the ARRANGEMENT address is now PARENT-relative —
> `sha256("arrangement|<parent-topos>|<canonical sequence joined by |>")`, Git-style, instead of
> committing to the lineage ROOT (§13 of `document-content-relations.md`). A first composition
> passes the origin, so depth-1 addresses are unchanged; the write path no longer walks, which is
> what lets a 260-hop chain compose at all.

> **UPDATE (2026-09-23).** This analysis records the PRE-fix state; §0–§7 are left as written.
> The shipped S2 change closed its central findings: participation stays PINNED, but the drift is
> now reported by `kb_ekdosis_lineage` (root/ancestors/leaves/ambiguous) and additive `:edition`
> annotations in `kb_cite` and `kb_syntagma_render` (`include_editions`), and the re-pointing act
> is explicit and recorded by `kb_adopt_latest` (an `:adoption` piece). The compose/fork collision
> defects this audit found are fixed (arrangement addresses + the `edition_of` gate +
> `normalize-demiourgos`). Current contract: `AGENTS.md` ("Known issues / watch-outs") and
> `docs/ROADMAP.md` (Addressing v3).

**Status: analysis + design. Nothing in `src/` or `test/` was changed by this work.**
Evidence: `scripts/ekdosis_methexis_demo.clj` (run output pasted verbatim in §3).
Read against: `knowledgebase.cosmos`, `knowledgebase.dispatch`, `knowledgebase.syntagma`,
`knowledgebase.demiourgia`, `knowledgebase.span`, `knowledgebase.ref`, `knowledgebase.facade`,
`knowledgebase.cosmos-id`.

---

## 0. Verdict in three lines

1. "Rendered a thousand times the bytes exist once" is **true and load-bearing**: a methexis
   stores only `:source`, no payload copy.
2. "Correct the source and every participant sees the correction" is **false as written and
   false as built**. A correction is a *fork* — a new topos; a participation names the **old**
   topos forever, and **no code path in this repository follows an ekdosis lineage at render
   time**. There is no `latest`/`newest`/`lineage`/`descendant` resolution anywhere under
   `src/` (`grep -rn 'latest\|newest\|lineage\|descendant\|supersed\|adopt-latest\|rebind'
   src/clojure/` → 0 hits, 2026-09-23).
3. "Rendering is methexis-transparent: a render shows where each part came from" is **true**
   (`syntagma/render-syntagma` returns `{:ref … :piece …}` and `facade/cite-entry` carries
   `:ref` + `:origin` + maker). The transparency is real; what it transparently shows is the
   **old** edition, and it does not say a newer one exists.

So the documentation is right about *copying* and wrong about *correction*. The gap is not a
bug in a function — it is a missing concept: **there is no edition axis in a reference.**

---

## 1. Claim vs mechanism

| Documented sentence (file:line) | What the code actually does | Verdict |
|---|---|---|
| README.md:59 "A methexis is a reference. Render it a thousand times, the bytes still exist once." | `cosmos/methexis` (cosmos.clj:201-205) admits `{:kind :methexis :source source-topos}` — no payload. `dispatch/render :methexis` (dispatch.clj:55-57) renders the origin. | **supported** |
| README.md:60 "Fix the source, every participant sees the fix." | "Fixing" content-addressable hyle = `demiourgia/fork-ekdosis` (demiourgia.clj:272-300) → `cosmos/fork` (cosmos.clj:170-180), which mints a **new topos**. The methexis piece's `:source` still names the old topos; `syntagma/render-ref` (syntagma.clj:80-104) follows `:source` and stops. Demo §4: render after fork prints the **old** payload. | **unsupported** |
| WHY.md:94-95 "A syntagma participates in hyle rather than copying it. Rendered a thousand times, the bytes exist once. The source is corrected, every participant sees the correction." | Same as above: first two clauses supported; third clause unsupported. | **partly supported / partly unsupported** |
| WHY.md:96-97 "Transparency is mandatory: a render shows where each part came from." | `render-syntagma` (syntagma.clj:106-111) yields `{:ref <participation topos> :piece <origin piece>}`; `facade/cite-entry` (facade.clj:206-223) adds `:origin`, `:title`, `:demiourgos`, span coords. | **supported** (but the origin shown is the pinned edition) |
| GLOSSARY.md:73-75 "…correcting a source is visible to every participant. Rendering is methexis-transparent: provenance stays visible." | Transparency supported; "correcting a source is visible to every participant" unsupported (see §2 Q1). | **needs qualification** |
| GLOSSARY.md (Ekdosis, :81-85) "Forking yields a new ekdosis; alternatives stand side by side; ancestors are never touched." | `cosmos/fork` admits the child with `:ekdosis {:parent … :children #{}}` and adds the child to the parent's `:children`; the parent piece's payload is untouched (demo §3). | **supported** |
| WHY.md:113-115 "there is no privileged 'current version', only the set of standing alternatives." | True today, and it is precisely why "every participant sees the correction" cannot hold without contradicting it. | **supported — and in tension with the methexis sentence** |
| ARCHITECTURE.md:46-47 "Methexis participation addresses are the one derived exception: deterministic `sha256("methexis|" source)`." | `cosmos/methexis-topos` (cosmos.clj:194-198) and `dispatch/topos-of :methexis` (dispatch.clj:31-35) — identical recipe, digest over the **raw source string**. | **supported** |
| ARCHITECTURE.md:92-93 "stable address = `syntagma-topos(title, maker)`, immutable edits via `insert-at`/`append-to`/`remove-at`" | The *cosmos value* is immutable (elders survive) but the syntagma's topos is **not** content-addressed: `syntagma/compose` (syntagma.clj:25-39) and `edit-sequence` (syntagma.clj:41-45) `assoc` the piece at the same topos, and `compose-syntagma` (demiourgia.clj:253-270) does **not** run the collision check that `admit-hyle` runs. Demo §11: re-composing the same title+maker silently replaces the arrangement at the same address in the new cosmos value. | **needs qualification** |
| docs/report/knowledgebase-overview.html:667 "The bytes exist once. All three documents render the correction"; :675 "one correction, N participants, zero copies to chase" | Same failure as README.md:60. This file is owned by another worker; wording proposed in §6. | **unsupported** |
| Span claim (report :505-509 / GLOSSARY Span) "a changed source produces a different address — the divergence is visible by construction" | `span/span-topos` (span.clj:81-86) digests `source|off|len|text`; the source is an exact topos. Demo §8: `S@0.21` ≠ `S'@0.21`. | **supported** |

---

## 2. Verified current behaviour (the trace)

### Q1 — After a fork of S→S′, what does a methexis pointer render, and what does `alternatives-of` return?

- `cosmos/methexis` (cosmos.clj:201-205) stores `{:kind :methexis :source source-topos}`.
  The topos is `sha256("methexis|" source)` (cosmos.clj:194-198) — the source is *inside the
  participation's own address*, so re-pointing is not an edit of the pointer, it is a
  **different piece**.
- `syntagma/render-ref` (syntagma.clj:80-104): `(and (= :methexis (:kind piece)) (not cycle?))
  → (render-ref cosmos (:source piece) (conj seen ref))`. It follows `:source` **once** and
  stops. Nothing consults `:children`.
- `dispatch/render :methexis` (dispatch.clj:55-57) does the same, and `dispatch/render` is the
  only renderer `span/source-text` uses (span.clj:39-45).
- **Observed (demo §3-§4):** after forking S with corrected text, `render(D)` still returns
  `"A first draft of one paragraph."`; `methexis.resolve(M).source` is still `S` (old topos).
- `alternatives-of` (cosmos.clj:182-185) is `(get-in cosmos [:hyle topos :ekdosis :children] #{})`
  — it reads the **queried piece's own** `:children`. From a participation it returns `[]`,
  because `cosmos/methexis` calls `admit`, not `birth` (cosmos.clj:165-168), so the methexis
  piece has **no `:ekdosis` key at all**. To learn that the source has a newer edition you must
  already know the source topos and ask `alternatives-of` about *it* (demo §3:
  `alternatives-of(S) = [S']`, `alternatives-of(M) = []`).

**Answer:** the participant renders the old edition; `alternatives-of` returns the *direct
children of whatever topos you name* — for the participant, nothing; for the origin, `#{S'}`.

### Q2 — Is there any "newest edition of a lineage" resolution? Any ref form that is not an exact topos?

- No. `cosmos` exposes `parent-of` (cosmos.clj:187-190) and `alternatives-of`; both are one-hop
  reads of fields on a named piece. There is no ancestor walk, no descendant walk, no leaf set,
  no ordering. `grep` for `latest|newest|lineage|descendant` under `src/` returns 0 hits;
  `parent-of` is referenced only by tests.
- `knowledgebase.ref` (ref.clj:13-15) has exactly three lexical forms: `hex64` (LOCAL),
  `kosmos:<key-id>:<topos>` (GLOBAL, ref.clj:14/22-25), and `<ref>@<off>.<len>` (SPAN,
  ref.clj:15/50-62). `parse` (ref.clj:27-36) returns `:local`/`:global`/`::invalid`; demo §5
  shows `"Documento"`, `"Documento@bruno"` and a bare span string are all `::invalid`.
- The one name→address binder is `facade/hyle-lookup by=syntagma` (facade.clj:112-130): it
  computes `syntagma-topos(title, maker)` and checks existence. That is a **deterministic
  address computation**, not a lineage resolver — and it resolves to the *same* topos every
  time (demo §5).
- `cosmos/resolve-methexis` (cosmos.clj:214-222) is the only function named "resolve"; it
  follows one methexis hop and throws on a global source. `facade/resolve-citation`
  (facade.clj:169-188) is a bounded-depth (16) walk over methexis/span chains — **not** over
  editions.

**Answer:** no lineage resolution exists; every ref form is an exact address (local topos,
cosmos-qualified topos, or a span of one).

### Q3 — Does a render signal that a newer edition exists? Does anything warn about staleness?

No. `render-syntagma` returns maps with keys `[:ref :piece]` only (demo §4 prints the key sets).
`cite-entry` (facade.clj:206-223) carries `:ref :kind :origin :title :demiourgos` (+ span
coords) — no edition, no alternative count, no staleness flag. `kb_ekdosis_alternatives`
(`:ekdosis.alternatives`, facade.clj:310-315) exists but must be called *by hand, per topos*,
and it answers about that topos only. Demo §4: `staleness field anywhere in render? false`.

### Q4 — What happens to (a) an out-link, (b) a span, (c) a nested syntagma ref when its target is forked?

- **(a) Out-link.** `cosmos/link` (cosmos.clj:133-139) is a plain pair of sets keyed by exact
  topoi. Demo §7: `links-from(D) = [S]`, `backlinks-of(S) = [D]`, `backlinks-of(S') = []`,
  `links-from(S') = []`. There is **no edge from the child back to the parent** in the link
  indexes; the only `S'→S` edge is `parent-of(S')` inside the piece's `:ekdosis` map. So
  "what points at this edition?" is not answerable by `kb_links_backlinks` for the child.
- **(b) Span.** `span/span-topos` (span.clj:81-86) = `sha256("span|<source>|<off>|<len>|<text>")`
  with `source` the exact topos, and the text is read from `(d/render kosmos source-piece)`
  (span.clj:39-45). Demo §8: `T = S@0.21 → "A first draft of one "` and
  `T' = S'@0.21 → "The corrected paragra"`; `T ≠ T'`. The span index `:spans`
  (cosmos.clj:92-97, maintained in `admit`) is keyed by source topos, so `spans-of(S)` and
  `spans-of(S')` are disjoint. **A span of edition 1 is not the span of edition 2 — neither in
  address nor in text, and the old span keeps rendering edition 1's bytes.**
- **(c) Nested syntagma ref.** `render-ref` expands a `:syntagma` origin's `:sequence`
  recursively with a `seen` set (syntagma.clj:80-104); nesting is by exact topos, and the inner
  document's refs are unchanged by a leaf fork. Demo §9: the nested render still shows the old
  payload.

### Q5 — What does a fork of a *syntagma* mean, and can a participant be re-pointed without losing its history?

- **Fork of a syntagma is currently a trap.** `fork-ekdosis` derives the child topos with
  `d/topos-of` (demiourgia.clj:296) and `dispatch/topos-of :syntagma` (dispatch.clj:37-42) is
  `sha256("syntagma|" maker "|" title)`. For a child that keeps the parent's title, the derived
  child topos **equals the parent topos**. Demo §10: `derived child == parent D2? true`,
  `parent-of(D2)` returns `D2` itself (self-loop), and the parent's `:sequence` is rewritten in
  place in the new cosmos value. With an explicit `:child-topos` the fork is well-formed, but
  the child is then only reachable by title+maker if its title differs — i.e. a syntagma fork
  is *not* addressable by the stable-address scheme it was built on. **A hyle fork is sound; a
  syntagma fork has no sound default.**
- **Re-pointing works and is explicit.** Demo §6: transclude `S'` (new methexis `M'`), then
  `syntagma/append-to` (syntagma.clj:47-50) at the *same* stable `D` topos. `D`'s topos is
  unchanged, the new cosmos renders both the old and the new participation, and the *old*
  cosmos value still renders the old text. History is not lost — it lives in older cosmos
  values (pinned by `syntagma_test.clj:33-37`) and in every store snapshot/journal record.
  What is lost, silently, is the *old sequence at the same address*: because a syntagma's topos
  is title+maker-derived and `compose`/`edit-sequence` overwrite in place, "the arrangement at
  address D" is not a function of D alone (demo §11). Nothing in the graph records that a
  re-pointing happened; only the diff between two cosmos values does.

---

## 3. Executable proof

`scripts/ekdosis_methexis_demo.clj` — fresh in-memory cosmos, driven through the real write
surface (`knowledgebase.demiourgia`, which is exactly what the MCP write tools call) and the
real read surface (`knowledgebase.facade`, what the MCP read tools call).

```
clojure -M -e "(load-file \"scripts/ekdosis_methexis_demo.clj\") ((resolve 'ekdosis-methexis-demo/-main))"
```

Real output, verbatim (2026-09-23):

```
ekdosis / methexis semantics — observed behaviour, fresh in-memory cosmos

=== 1. admit source S ===
  S topos:                           "e935d0039eec32080258282b165a1d92922207c7542c4e57bdbfc08119ebce23"
  S payload:                         "A first draft of one paragraph."
  S :ekdosis (birth? no):            nil

=== 2. transclude S into document D ===
  methexis M topos:                  "66044ead1e809bdb9fed23167adf164d4e57874a9b68d576004bbbf8858a1b31"
  M piece (no payload, only :source): {:kind :methexis, :source "e935d0039eec32080258282b165a1d92922207c7542c4e57bdbfc08119ebce23"}
  D topos:                           "abcb37a6231a5aebd86c5c8189ebba7f1c9f1fd5179868f27f542c61f50f087a"
  D sequence:                        ["66044ead1e809bdb9fed23167adf164d4e57874a9b68d576004bbbf8858a1b31"]
  render(D) ref:                     ["66044ead1e809bdb9fed23167adf164d4e57874a9b68d576004bbbf8858a1b31"]
  render(D) payload:                 ["A first draft of one paragraph."]
  correction visible? (corrected-text rendered?): nil
  cite(D) row:                       {:matches [{:position 0, :ref "66044ead1e809bdb9fed23167adf164d4e57874a9b68d576004bbbf8858a1b31", :kind :methexis, :origin "e935d0039eec32080258282b165a1d92922207c7542c4e57bdbfc08119ebce23", :title nil, :demiourgos "anna"}]}

=== 3. fork S -> S' with corrected text (the only way to 'correct' hyle) ===
  S' topos:                          "e369cbb503ce67039db1f6ddfe03930be1485dfa6a9f18f08795d1af05135f66"
  S' payload:                        "The corrected paragraph. Same author, same kind, DIFFERENT bytes."
  fork result:                       {:parent "e935d0039eec32080258282b165a1d92922207c7542c4e57bdbfc08119ebce23", :child "e369cbb503ce67039db1f6ddfe03930be1485dfa6a9f18f08795d1af05135f66", :alternatives ["e369cbb503ce67039db1f6ddfe03930be1485dfa6a9f18f08795d1af05135f66"]}
  S payload (untouched):             "A first draft of one paragraph."
  alternatives-of(S):                ["e369cbb503ce67039db1f6ddfe03930be1485dfa6a9f18f08795d1af05135f66"]
  parent-of(S'):                     "e935d0039eec32080258282b165a1d92922207c7542c4e57bdbfc08119ebce23"
  alternatives-of(M) — the participant: []
  alternatives-of(D) — the document: []
  methexis.resolve(M).source (still OLD): "e935d0039eec32080258282b165a1d92922207c7542c4e57bdbfc08119ebce23"

=== 4. re-render D after the correction ===
  render(D) ref:                     ["66044ead1e809bdb9fed23167adf164d4e57874a9b68d576004bbbf8858a1b31"]
  render(D) payload:                 ["A first draft of one paragraph."]
  correction visible?:               nil
  render entry keys:                 [[:ref :piece]]
  cite(D) row after fork:            {:matches [{:position 0, :ref "66044ead1e809bdb9fed23167adf164d4e57874a9b68d576004bbbf8858a1b31", :kind :methexis, :origin "e935d0039eec32080258282b165a1d92922207c7542c4e57bdbfc08119ebce23", :title nil, :demiourgos "anna"}]}
  staleness field anywhere in render?: false

=== 5. ref grammar (knowledgebase.ref) — every ref is an exact address ===
  ref/parse "e935d0039eec32080258282b165a1d92922207c7542c4e57bdbfc08119ebce23": {:kind :local, :topos "e935d0039eec32080258282b165a1d92922207c7542c4e57bdbfc08119ebce23"}
  ref/parse "kosmos:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa:e935d0039eec32080258282b165a1d92922207c7542c4e57bdbfc08119ebce23": {:kind :global, :key-id "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", :topos "e935d0039eec32080258282b165a1d92922207c7542c4e57bdbfc08119ebce23"}
  ref/parse "e935d0039eec32080258282b165a1d92922207c7542c4e57bdbfc08119ebce23@0.5": :knowledgebase.ref/invalid
  ref/parse "Documento":             :knowledgebase.ref/invalid
  ref/parse "Documento@bruno":       :knowledgebase.ref/invalid
  name->address binder :hyle.lookup by=syntagma: {:matches [{:topos "abcb37a6231a5aebd86c5c8189ebba7f1c9f1fd5179868f27f542c61f50f087a", :kind :syntagma, :title "Documento"}]}
  same lookup for a lineage name -> nil?: {:matches []}

=== 6. explicit re-pointing: a new participation in S' ===
  M' = methexis(S') topos:           "6ba8a44050143dd742770beb62af835baef58e90b8dd7db5465918d9bfd5b5e7"
  M' != M:                           true
  D topos after append-to (stable address): "abcb37a6231a5aebd86c5c8189ebba7f1c9f1fd5179868f27f542c61f50f087a"
  D sequence after append-to:        ["66044ead1e809bdb9fed23167adf164d4e57874a9b68d576004bbbf8858a1b31" "6ba8a44050143dd742770beb62af835baef58e90b8dd7db5465918d9bfd5b5e7"]
  render(D) payloads (old ref still there too): ["A first draft of one paragraph." "The corrected paragraph. Same author, same kind, DIFFERENT bytes."]
  correction visible in D?:          true
  render(D2 = [M'] only) payloads:   ["The corrected paragraph. Same author, same kind, DIFFERENT bytes."]
  correction visible in D2?:         true
  render(D) in k4 (old cosmos value) still old: ["A first draft of one paragraph."]

=== 7. out-link D -> S when S is forked ===
  links-from(D):                     ["e935d0039eec32080258282b165a1d92922207c7542c4e57bdbfc08119ebce23"]
  backlinks-of(S):                   ["abcb37a6231a5aebd86c5c8189ebba7f1c9f1fd5179868f27f542c61f50f087a"]
  backlinks-of(S') — no propagation: []
  links-from(S') — no child->parent edge: []
  parent-of(S') is the only S'->S edge: "e935d0039eec32080258282b165a1d92922207c7542c4e57bdbfc08119ebce23"

=== 8. span of S, when S is forked ===
  span T = S@0.21 topos:             "1848a4586e528f8da2c76841a066330fe454744931fac66df0c8ba0bcbddb810"
  render(T) (bytes of EDITION 1):    "A first draft of one "
  span T' = S'@0.21 topos:           "510357679f9fcd9a5855ddbe68246d4bca291fc384cf11cc860e26bab61b8ada"
  T == T'?:                          false
  render(T') (bytes of EDITION 2):   "The corrected paragra"
  spans-of(S) index:                 ["1848a4586e528f8da2c76841a066330fe454744931fac66df0c8ba0bcbddb810"]
  spans-of(S') index:                ["510357679f9fcd9a5855ddbe68246d4bca291fc384cf11cc860e26bab61b8ada"]

=== 9. nested syntagma ref when the leaf is forked ===
  outer render payloads (nested):    ["A first draft of one paragraph."]
  correction visible in nested render?: false

=== 10. fork of a syntagma (as opposed to hyle) ===
  no explicit :child-topos -> derived child: "4f913f26c2618d47ab473c6cf0a133d89db57d0aeb3a8bbac94b59403de754a9"
  derived child == parent D2?:       true
  alternatives-of(D2):               ["4f913f26c2618d47ab473c6cf0a133d89db57d0aeb3a8bbac94b59403de754a9"]
  parent-of(D2) (self-loop?):        "4f913f26c2618d47ab473c6cf0a133d89db57d0aeb3a8bbac94b59403de754a9"
  D2 sequence after 'fork' (overwritten in place): ["6ba8a44050143dd742770beb62af835baef58e90b8dd7db5465918d9bfd5b5e7" "e935d0039eec32080258282b165a1d92922207c7542c4e57bdbfc08119ebce23"]
  explicit child-topos fork: child:  "e3dea2464b3df5d9e83583dc1e4f572e21432a7b561da5fb5d35c4722d32644f"
  alternatives-of(D2):               ["e3dea2464b3df5d9e83583dc1e4f572e21432a7b561da5fb5d35c4722d32644f"]
  parent-of(child):                  "4f913f26c2618d47ab473c6cf0a133d89db57d0aeb3a8bbac94b59403de754a9"
  lookup by title+maker still finds the PARENT: {:matches [{:topos "4f913f26c2618d47ab473c6cf0a133d89db57d0aeb3a8bbac94b59403de754a9", :kind :syntagma, :title "Documento corretto"}]}
  child reachable by title+maker only because title differs: {:matches [{:topos "e3dea2464b3df5d9e83583dc1e4f572e21432a7b561da5fb5d35c4722d32644f", :kind :syntagma, :title "Documento corretto (variante)"}]}

=== 11. re-compose the same title+maker (collision policy) ===
  same topos as before?:             true
  sequence now (silently replaced?): ["66044ead1e809bdb9fed23167adf164d4e57874a9b68d576004bbbf8858a1b31"]
  old cosmos k6b sequence (untouched): ["6ba8a44050143dd742770beb62af835baef58e90b8dd7db5465918d9bfd5b5e7"]

Done. Cosmos values are immutable: every step above is a new value.
```

Additional static evidence for Q2 (no lineage resolution anywhere):

```
$ grep -rn "latest\|newest\|lineage\|descendant\|supersed\|adopt-latest\|rebind" src/clojure/
(no output)
```

---

## 4. Design options

### A. Pinned-only (status quo)

- **Mechanism.** A participation names an exact topos (`cosmos/methexis`). A correction is a
  fork; adoption is an explicit act: create a new methexis of the new edition and edit the
  arrangement (`syntagma/append-to` / `insert-at` / `remove-at`).
- **Preserves.** Every current invariant: stable addresses, pure/cacheable renders, auditable
  citations, "no privileged current version", and the existing 11,359-piece universe byte-for-byte.
- **Breaks.** The documented sentence, and the ergonomics: nothing *tells* a participant that a
  correction exists. `alternatives-of` answers only about the topos you already name.
- **Sketch.** No code change. Optionally a doc + one `kb_ekdosis_alternatives` call in the
  curation loop (`docs/CURATION.md`).
- **Cost.** Zero.

### B. Floating refs (lineage-naming refs resolved at render time)

- **Mechanism.** A new ref kind names a lineage (root topos, or a lineage id) and resolves at
  render time to the newest descendant — either a single `latest` selector or a
  `latest-of-branch` selector.
- **Preserves.** The literal promise "every participant sees the correction", with no write.
- **Breaks — and this is the honest list:**
  1. **"Newest" is a SET.** After two divergent forks from the same parent there is no newest:
     `alternatives-of(S) = #{S1 S2}` and both have empty `:children`. So a floating ref must
     resolve to a set, and every consumer of a render (`kb_syntagma_render`, `kb_cite`,
     `kb_similar`, span bounds, the enfilade read path) must handle a multi-edition result.
     Either it silently picks one — a privileged current version, which WHY.md:113-115 forbids —
     or it returns a set, which changes the shape of every read contract.
  2. **Rendering stops being a function of the piece.** The same syntagma topos renders
     different bytes at different times, as the cosmos grows. That collides with: stable
     addresses (a topos is supposed to determine content), cacheability (the zetesis index and
     ANN cache are keyed on cosmos identity — fine — but a *render* cache could no longer key on
     the document topos), auditability (`kb_cite` exists precisely so a citation names what it
     quoted; a floating citation cannot), and the append-only/immutable serving model (E1–E7).
  3. **Span bounds become unsound.** Offsets are UTF-8 byte offsets into the source's *rendered*
     text; a floating source means the same span address may or may not be in bounds, and would
     silently mean different text.
  4. **Cost.** A lineage walk per ref per render (or a new index + invalidation on fork).
- **Sketch.** `cosmos/lineage-leaves` + a resolution step inside `syntagma/render-ref` +
  a new ref kind in `ref/parse` + `demiourgia` accepting floating refs in `:sequence`.
  `dispatch/render` itself would have to become cosmos-state-dependent.
- **Cost.** Medium LOC, high blast radius (every read contract), and it is the option that
  contradicts the repo's stated philosophy. **Recommendation: do not ship.**

### C. Pinned + explicit `adopt-latest` write op

- **Mechanism.** Refs stay exact. A new write op (`demiourgia` `:syntagma.adopt-latest`, and/or
  `:syntagma.rebind {:doc :position :to}`) produces a **new** cosmos value in which the chosen
  ref points at the newer target, and records *why* (the lineage root, the leaf chosen, the
  ambiguity if any).
- **Preserves.** Everything in A, plus the correction workflow becomes one call and — crucially
  — it is **diffable and auditable**: the adoption is a write, so it is a journal record, a
  cosmos-value delta, and a candidate for a `:provenance` note.
- **Breaks.** Nothing structural. It does not make corrections automatic; it makes them cheap
  and explicit. It must refuse (not guess) when the leaf set is ambiguous without an explicit
  `:leaf`.
- **Sketch.** `cosmos/lineage-leaves` (pure walk of `:children` from a root; leaves = descendants
  with empty `:children`, root itself if it has none); `demiourgia/adopt-latest` composing
  `syntagma/append-to` + `remove-at`; MCP `kb_adopt_latest` (tool #25).
- **Cost.** ~150 LOC + tests. Independent of any grammar change (works with bare topoi today).

### D. Ekdosis-aware render annotations (staleness signal, no silent change)

- **Mechanism.** Rendering stays exact and pure. The *render* and `kb_cite` annotate each ref
  whose lineage has newer editions: `:edition {:root R :leaves [..] :count n :ambiguous bool
  :origin-edition <topos>}`. A new read op `:ekdosis.lineage {:root R}` returns
  `{:root :ancestors :leaves :count}`.
- **Preserves.** Purity, exactness, cacheability, and the "no privileged version" principle —
  the render names a set and refuses to rank it. This is the honest half of option B: it gives
  the *information* without the *mutation*.
- **Breaks.** Nothing; it is additive. The one design risk is noise (every quote of an old
  edition flagged forever) — mitigate with a flag to suppress annotations in bulk renders.
- **Sketch.** `cosmos/lineage-leaves`; `facade/cite-entry` gains the annotation;
  `syntagma/render-ref` output untouched (annotations are attached by the facade layer, so
  `dispatch/render` stays pure); MCP: `kb_syntagma_render`/`kb_cite` accept
  `include_editions: true` (or annotate always for `kb_cite`).
- **Cost.** ~120 LOC + tests.

### Recommendation

Ship **A + D + C**, in that order, and **reject B**:

1. **D first** — it is pure, additive, changes no stored bytes, and immediately removes the
   dishonesty: a render that is holding an out-of-date edition *says so*. It also gives the
   write side the information it needs.
2. **C second** — `:syntagma.adopt-latest` / `kb_adopt_latest` makes the fix one call and one
   audit record. This is where "every participant sees the correction" becomes *achievable*, at
   the cost of one explicit act.
3. **A always** — the pinned semantics stay the storage semantics. The `Cosmos:Topos:Ekdosis:Span`
   axis (next section) is then a *vocabulary* in which the edition slot is always pinned in
   stored data, plus read-time policy selectors that never enter the graph.

The documentation sentence must then say what the system does: *a correction is a new edition;
a participant renders the edition it named; adopting the correction is an explicit, recorded
act; a render tells you when a newer edition exists.*

---

## 5. Addressing v3 — Cosmos : Topos : Ekdosis : Span

*This section designs the owner's proposed version axis. It is a design, not a feature: nothing
described here is built. Where the proposal is unsound, that is said plainly.*

### 5.1 Where the current grammar stands

`knowledgebase.ref` is the whole grammar (ref.clj, 72 lines, pure):

| Slot | Exists today? | Lexical form | Code |
|---|---|---|---|
| **Cosmos** | yes | `kosmos:<key-id>:` prefix; `<key-id>` is a 64-hex CosmosId fingerprint. Bare (unprefixed) = local universe. | `global-re` ref.clj:14, `global?` :22-25, `parse` :27-36, `canonical` :43-48 |
| **Topos** | yes | 64 lowercase hex. | `hex64` ref.clj:13, `local?` :17-20 |
| **Ekdosis** | **NO — does not exist as a coordinate** | — | see below |
| **Span** | yes | `<ref>@<off>.<len>`, decimal byte offsets, appended to either ref form. | `span-re` ref.clj:15, `parse-span` :50-62, `canonical-span` :69-72; `knowledgebase.span/parse-span-address` span.clj:15-27 |

So three of four slots exist in some form. **The ekdosis slot does not exist at all.** What
exists instead is a *piece-local graph edge*: `cosmos/fork` (cosmos.clj:170-180) admits the child
under **its own topos** and writes `{:parent <parent-topos> :children #{…}}` into the pieces;
`parent-of` (cosmos.clj:187-190) and `alternatives-of` (cosmos.clj:182-185) read those fields.
There is no version number anywhere: grep for `latest|newest|lineage|descendant` over `src/`
returns 0 hits, and `:ekdosis` holds only `:parent`/`:children`.

Two existing places already *embed a ref inside an identity recipe* by string concatenation, and
both must be respected by any grammar change:

- methexis: `sha256("methexis|" source)` — `cosmos/methexis-topos` (cosmos.clj:194-198) and
  `dispatch/topos-of :methexis` (dispatch.clj:31-35). `source` is the raw string stored in
  `:source`, which `demiourgia/transclude-methexis` (demiourgia.clj:333-347) has already
  resolved to a local topos **or** to a canonical global ref `kosmos:<key>:<topos>`
  (demiourgia.clj:80-84) — i.e. the methexis address is *already* cosmos-qualified when the
  source is global, and the two spellings hash differently.
- span: `sha256("span|<source>|<off>|<len>|<text>")` — `span/span-topos` (span.clj:81-86);
  `source` is an exact topos; `<text>` comes from `(d/render kosmos source-piece)`
  (span.clj:39-45), so **the edition is pinned implicitly in the span's own identity**, and the
  offsets are measured *into that edition's rendered text*.

CosmosId (`knowledgebase.cosmos-id`): the fingerprint is `sha256(alg|len|base64url)`
(cosmos_id.clj:30-33); a DNS domain is, in the namespace's own words, "only a discovery alias
that resolves to it" (`_kosmosid.<domain>` TXT, cosmos_id.clj:37-40, :54-77). Nothing in the
core resolves that alias.

### 5.2 The proposal, as a grammar

Two dialects, because the two halves of "the edition slot" have opposite properties.

**Dialect 1 — stored/canonical refs (what may live in `:sequence`, `:source`, links, spans):**

```
ref          = local / global
local        = topos                                   ; 64HEX, universe-implicit
global       = "kosmos:" cosmos-id ":" topos
cosmos-id    = 64HEX                                   ; CosmosId fingerprint ONLY
topos        = 64HEX
pinned       = ref [ ":" topos ]                       ; the edition slot, pinned
span         = pinned "@" offset "." length            ; decimal, UTF-8 byte offsets
```

- **Escaping.** None needed and none permitted: every slot is `[0-9a-f]{64}`, the separators are
  `:` `@` `.`, and none of them can occur inside a slot. The grammar is unambiguous without
  quoting, which is why it can stay a pure regex like today's.
- **Optionality / canonicalization.** Slots are optional from the right, and **absent means
  default, then the default is erased**:
  - cosmos absent → local universe (no literal marker, preserving byte-compat with every stored
    bare topos);
  - edition absent → *the topos itself* (a topos **is** an edition — see the redundancy below);
  - therefore the canonical form of any pinned ref is **exactly today's form**. Canonicalization
    is "drop redundant slots", it is idempotent, and a 2-part, 3-part or 4-part ref denoting the
    same pinned thing canonicalizes to the same string.
- **Cosmos slot: fingerprint only.** A `_kosmosid.<domain>` name is accepted at the *edge*
  (transport/federation resolver) and MUST be resolved to the fingerprint before the ref enters
  core data — otherwise `ref/canonical` is not pure (it would need DNS) and the same logical ref
  would have two canonical forms. This mirrors `cosmos_id.clj`'s own docstring; F2's resolver is
  the right place.
- **Ekdosis slot: a topos, not an ordinal.** A fork child is a piece with its own address
  (`cosmos/fork`), so the edition *is* a topos. `…:3:…` sugar would have to invent a total order
  over a DAG. **An ordinal is dangerous and I recommend against it**, for three reasons:
  1. **Two divergent forks both claim "edition 3".** The DAG has no unique successor count;
     `alternatives-of` returns a set. Any ordinal is either arbitrary (digest order — fine for
     display, useless as identity) or wrong.
  2. It needs a **mutable counter**, which has no home: inside the piece it changes the payload
     → changes the topos → re-mints every existing fork and breaks content addressing; outside
     the piece it is a second index that must survive merge (`cosmos/merge-cosmoi`,
     cosmos.clj:106-131) where two shards can independently mint "3".
  3. It is **ambiguous across cosmoi** (two universes both have an edition 3 of the same root).
  If display sugar is ever wanted, derive "edition 2 of 3" at render time from a deterministic
  ordering of the leaf set (option D) and never store it.
- **The redundancy to state loudly.** If the edition slot is a topos, then for a pinned ref the
  pair `(topos, edition)` is only meaningful when `edition ≠ topos` — i.e. when the ref says "the
  lineage rooted at T, resolved to leaf E". That is a *claim* that needs validating (E must be a
  descendant of T), and the only validator is a `parent-of` walk (O(depth)). So the pinned
  4-level ref buys exactly one thing over today's form: it lets a document record *which lineage
  it is tracking* as well as *which edition it holds*. That is genuinely useful for option D
  (you can flag staleness without walking from an arbitrary root) — and it is the only thing it
  buys.

**Dialect 2 — query/read refs (accepted by read ops, refused or resolved by write ops):**

```
selector     = "+"    ; latest-of-lineage: the leaf set of the lineage
             | "*"    ; alternatives-set: the direct children of the named edition
query-ref    = pinned ":" selector                     ; e.g. <T>:+ , kosmos:<cid>:<T>:*
```

- The tokens `+`/`*` are not hex, so they cannot collide with a topos; `span-re`'s greedy `(.*)`
  (ref.clj:15) already swallows a selector before `@`, so spans stay parseable.
- **Policy refs are never canonical and never stored.** `demiourgia` must either resolve them
  (pinning a leaf and recording the choice — that is option C) or refuse them. This is the single
  rule that keeps addresses stable.

**The three resolution policies, and what each does under divergence:**

| Policy | Resolves to | 0 leaves | 1 leaf | ≥2 leaves (divergence) |
|---|---|---|---|---|
| **pinned** (dialect 1) | exactly one piece | — | — | divergence is *invisible*; the ref means what it says. Today's behaviour. |
| **latest-of-lineage** (`:+`) | the leaf set of the lineage | the root itself | that leaf | **a SET.** Render must either refuse `{:ambiguous-lineage {:root R :leaves [..]}}` or return all leaves in canonical (topos-sorted) order flagged `:ambiguous true`. Never pick one: that would be a privileged current version. |
| **alternatives-set** (`:*`) | `alternatives-of` of the named edition (direct children) | — | the single child | the set, sorted by topos. This is the "show me the disagreement" query. |

For **citations** (`kb_cite`) the rule is stricter: a citation must pin. A manifest row names
`:ref` (exact) + `:origin` (exact); a policy selector may *add* a lineage note
(`:lineage {:root :leaves :count}`) but may not replace the exact topos. A citation that names a
policy is not a citation.

**Interaction with spans.** A span is measured against the rendered text of one edition, so:

- the edition slot of a span address qualifies the **source**, never the span piece; the span
  piece is ordinary hyle with its own topos and (if forked) its own edition;
- `@off.len` stays byte-offset syntax on top of the 4-level form — offsets are not a slot, they
  are a projection into the resolved edition's text;
- **a span address MUST have a pinned edition slot.** `latest`/`*` on a span is refused, because
  bounds validation (`span/valid-bounds?`, span.clj:54-60) and the extracted text would both
  depend on which leaf won. Today this is already true *by construction* (the source topos is in
  the recipe); the rule just makes it explicit and keeps it true if selectors are ever allowed
  elsewhere.

**Backward compatibility — the honest answer.** An old bare topos and a "fully-qualified" ref
**cannot hash to the same string**, because one contains the cosmos slot and the other does not.
And that matters more here than in most systems, because ref strings are already digested as raw
material (`methexis|…`, `span|…`). The resolution is a canonicalization rule, not a re-hash:

> **Canonicalization drops every slot that carries no information beyond its default**, so the
> canonical form of any pinned ref is today's spelling. Identity recipes MUST digest canonical
> forms. Therefore no stored ref changes meaning, no methexis/span topos is re-minted, and the
> 11,359-piece production universe stays valid.

The cost of this rule is that a fully-qualified ref does not round-trip to itself (it normalizes
shorter), exactly as URLs and IPv6 addresses do. That is a documented, testable property
(`canonical` is idempotent after one application), not a silent surprise. The alternative —
re-minting methexis/span identities from qualified strings — would invalidate every stored
participation and every stored span, and is therefore rejected.

### 5.3 How it closes the gap — mapping onto A–D

| Option | Fit with the 4-level address |
|---|---|
| **A. Pinned-only (status quo)** | The natural reading: the edition slot *is* the topos slot, so the 4-level form collapses to `Cosmos:Topos` for all stored data. Redundant but harmless — and it is what canonicalization must produce. |
| **B. Floating refs** | The only option that *needs* a non-pinned edition slot, and the one the address cannot make sound: `:+` in stored data makes a topos render differently over time, which contradicts stable addresses, cacheability, `kb_cite` auditability, and WHY.md:113-115. **Impossible to ship soundly; do not store selectors.** |
| **C. `adopt-latest` write op** | The address helps here and only here: the pinned 4-level ref lets a document record *which lineage it tracks* (`root`) next to *which edition it holds* (`topos`), so `adopt-latest` can move the pin within a known lineage and refuse when the leaf set is ambiguous. The op is still required — the address alone never moves. |
| **D. Annotations** | Orthogonal, and it is what lets Stage 1 ship *without* any grammar change: staleness is computed by a lineage walk and attached to the render/citation. The `:+`/`:*` selectors are the *read-side* spelling of the same idea; D can ship first and the selectors can then be a thin parser on top. |

**What the address cannot do, in one sentence:** it can *name* an edition and *point at* a
lineage, but only a write op can *move* a participation, and only an annotation can tell you that
one is available.

### 5.4 Migration sketch + test spec

**Namespaces that change (staged, additive):**

| Stage | Namespace | Change |
|---|---|---|
| 1 (D) | `knowledgebase.cosmos` | new pure reads: `lineage-ancestors`, `lineage-leaves` (walk `:children`; leaves = descendants with empty `:children`, or the root if it has none). No new index in v1 — the walk is bounded by the lineage (measured flat at depth 200 by `scripts/ekdosis_stress.clj`). |
| 1 (D) | `knowledgebase.facade` | `:ekdosis.lineage` op; `:edition {…}` annotation in `cite-entry` (facade.clj:206-223) and an opt-in `include_editions` for `:syntagma.render`; `:methexis.resolve` reports the resolved origin's edition status. |
| 1 (D) | `knowledgebase.mcp` | `kb_ekdosis_lineage` (tool #25); `include_editions` argument on `kb_syntagma_render` / `kb_cite`. |
| 2 (C) | `knowledgebase.demiourgia` | `:syntagma.adopt-latest {:doc :position \| :ref :leaf? :why?}` and `:syntagma.rebind {:doc :position :to}`; both refuse an ambiguous leaf set without `:leaf`. |
| 2 (C) | `knowledgebase.mcp` | `kb_adopt_latest` (tool #26); AGENTS.md/MCP.md tool count updated. |
| 3 (grammar) | `knowledgebase.ref` | `parse`/`canonical` accept the optional pinned edition slot; a separate `parse-selector` for `:+`/`:*` (kept out of `parse`, so dialect 1 stays a pure regex). Golden-set test pins that every legacy string parses to today's map. |
| 3 (grammar) | `knowledgebase.span` | `parse-span-address` (span.clj:15-27) refuses a non-pinned edition slot; `span-topos` recipe unchanged. |
| 3 (grammar) | `knowledgebase.cosmos-id` | unchanged — the domain alias is resolved by the F2 edge resolver, never by core `ref`. |
| 3 (grammar) | `knowledgebase.demiourgia` | all write ops canonicalize incoming refs; any surviving selector is refused with a structured error (`{:selector-not-storable …}`) or resolved via Stage 2's op. |
| 3 (grammar) | `knowledgebase.facade`, `knowledgebase.mcp` | read ops accept selector refs and route them through the Stage 1 resolver; render/cite output shape unchanged (annotations only). |
| never | `knowledgebase.dispatch` | `render`/`topos-of` stay pure and edition-blind. Policy resolution is a *facade-layer* concern, so `render` keeps its exactness. |

**What must stay byte-compatible on disk:** every `:hyle` key (topos), every `:sequence` ref,
every methexis `:source` string, every span `:source` + `:off` + `:len`, the EDN store, the SQL
`apothiki_struct` rows, the Apothiki blocks, the WAL/journal records (`{gen version, op, args}`),
and the sidecar envelope. Concretely: **no digest recipe may change** — `methexis|`, `span|`,
`syntagma|`, `kind|provenance|payload` all keep their current byte inputs.

**Tests a future implementer MUST write (named, not implemented here):**

- `ref_test/legacy-forms-parse-and-canonicalize-unchanged` — golden set of every stored-form
  string → identical parsed map and canonical string as today.
- `ref_test/canonicalization-is-idempotent-and-prefers-the-shortest-form`.
- `ref_test/selectors-are-not-canonical-and-are-refused-by-every-write-op`.
- `ref_test/domain-alias-never-enters-core-refs` — a `_kosmosid.<domain>` string is `::invalid`
  to `ref/parse`; only the fingerprint is accepted.
- `ref_test/pinned-edition-slot-must-name-a-descendant` — a (topos, edition) pair that is not a
  lineage relationship is refused rather than silently rendered.
- `edition_test/leaves-are-a-set-under-divergence` — two forks of one parent ⇒ two leaves, and
  `:+` never returns one of them as "the" answer.
- `edition_test/latest-with-one-leaf-is-that-leaf` — the non-divergent case stays ergonomic.
- `edition_test/ambiguous-latest-refuses-without-explicit-leaf`.
- `edition_test/render-stays-exact-policy-lives-in-the-annotation` — `render-ref` output is
  byte-identical with and without the annotation layer.
- `edition_test/lineage-walk-is-bounded-by-the-lineage` — deep chain and wide fan-out terminate
  and touch only descendants.
- `span_test/span-address-requires-a-pinned-edition`.
- `span_test/spans-of-edition-1-and-edition-2-are-disjoint` — pins today's demo §8 behaviour.
- `demiourgia_test/adopt-latest-yields-a-new-cosmos-and-leaves-the-old-value-alone`.
- `demiourgia_test/adopt-latest-records-why` — the adoption is auditable in the returned result.
- `xanaduness_test/no-privileged-current-version` — nothing on any read path picks a winner
  implicitly.

**Cost / risk.**

- LOC: Stage 1 ≈ 120 + tests; Stage 2 ≈ 150 + tests; Stage 3 ≈ 200 (grammar + canonicalization +
  write-side refusal) + tests. MCP wiring ≈ 60.
- Risk 1 — **selectors leaking into stored data**: an unpinned ref in `:sequence` makes a topos
  render differently over time. Mitigation: `demiourgia` canonicalizes on the way in and refuses
  selectors; the `ref_test` above is the guard.
- Risk 2 — **lineage walk cost**: `alternatives-of` is O(1), but leaves require a descendant walk.
  Fan-out k=250 exists in the stress suite; measure before annotating every ref of a large
  document (a 50-ref render = 50 walks). Mitigation: annotate on request, or cache per render.
- Risk 3 — **the pinned edition slot's redundancy** confusing users ("why do I have two topoi?").
  Mitigation: canonicalization erases it; documentation must show the short form as the norm.
- Risk 4 — **spans across editions** are the classic trap. Mitigation: the pinned-edition rule
  plus the existing text-in-recipe identity (which already makes the trap loud).
- Nothing in Stages 1–2 touches the grammar, so the production universe is untouched; Stage 3 is
  a parser extension whose compatibility is pinned by the golden-set test.

### 5.5 Where I disagree with the proposal (pressure test)

1. **A stored 4-level coordinate is either redundant or unsound.** Pinned ⇒ the edition slot is
   the topos itself (redundant); unpinned ⇒ render becomes a function of cosmos state, which
   contradicts stable addresses, cacheability, citation auditability, and WHY.md:113-115. Hence
   the two-dialect design: selectors are a *query* vocabulary, never an identity vocabulary.
2. **`Cosmos:Topos:Ekdosis` does not fix the propagation gap by itself.** The gap is a missing
   *write op* (adopt/rebind) plus a missing *signal* (annotations), not a missing coordinate. The
   coordinate is what makes those two implementable cleanly — which is worth building, but it is
   not the fix.
3. **Ordinals should not exist.** They need a total order the DAG lacks and a mutable counter
   with no home; two divergent forks both claiming "edition 3" is the failure mode. If UI sugar
   is wanted, derive it from the leaf set at render time.
4. **The cosmos slot cannot carry a DNS name in canonical form.** Names must be resolved by the
   edge (F2) to the fingerprint before entering core refs, or `canonical` stops being pure and
   the same logical ref gets two spellings.
5. **The compatibility rule has a cost that must be stated**: a qualified ref normalizes to the
   short form, so it does not round-trip. The alternative (re-minting `methexis|`/`span|`
   identities) would invalidate stored participations and spans, and is rejected.

---

## 6. Consequences for the docs

### Xanadu lineage (one line)

Xanadu's own model as documented here also has no "latest version" notion: the tumbler *addresses*
a version (`server.document.version.span`, `docs/research/xanadu-lineage.md:39-43`) and versions
are **undecided alternatives** that coexist (`docs/research/nelson-1965-file-structure.md:18-20`,
`:44-45`) — neither doc describes a current-version pointer, so "every participant follows the
newest edition" is not a Xanadu property being restored, it is a new behaviour being proposed.
*(Beyond those two documents' explicit statements, the absence of a resolver in Xanadu is
`[INFERENCE]`.)*

### README.md — replace lines 59-60

Current:

```
- **Transclusion without copies.** A methexis is a reference. Render it a thousand times,
  the bytes still exist once. Fix the source, every participant sees the fix.
```

Proposed:

```
- **Transclusion without copies.** A methexis is a reference. Render it a thousand times,
  the bytes still exist once. A correction is an *edition*, not an edit: forking the source
  mints a new topos that stands beside the old one, and a participant keeps rendering exactly
  the edition it participated in until it is re-pointed — an explicit, recorded act
  (`kb_fork` + a new participation), never a silent change.
```

*(Add "`kb_cite` reports when a newer edition exists." to this bullet only once option D —
staleness annotations — has shipped; until then it would be a second unsupported sentence.)*

### docs/WHY.md — replace lines 93-97 (the Methexis entry)

Current:

```
ἡ μέθεξις — Plato's term for the relation between particulars and Forms: participation.
A syntagma participates in hyle rather than copying it. Rendered a thousand times, the
bytes exist once. The source is corrected, every participant sees the correction.
Transparency is mandatory: a render shows where each part came from, because a quote
that forgets its origin is a forgery. This is the anti-copying compromise (#1 above).
```

Proposed:

```
ἡ μέθεξις — Plato's term for the relation between particulars and Forms: participation.
A syntagma participates in hyle rather than copying it. Rendered a thousand times, the
bytes exist once. A correction is not an edit but an edition (*ekdosis*): the corrected
source is a NEW topos, forked from the old, and both stand — so a participant keeps
rendering the topos it named, and the correction reaches it when, and only when, someone
re-points the participation. That re-pointing is an explicit, recorded act, never a silent
change. Transparency is mandatory: a render carries the participation's ref and the
origin's topos, so a reader can see exactly which edition it is holding — and can be told
that a newer one exists. A quote that forgets its origin is a forgery; a quote that
silently becomes something else would be worse. This is the anti-copying compromise (#1 above).
```

### docs/GLOSSARY.md — replace lines 72-77 (Methexis entry)

Current:

```
Philosophy: Plato's term for participation — the relation between particulars and Forms.
Here: transclusion proper. A syntagma participates in shared hyle instead of copying it;
bytes exist once regardless of how many renderings quote them; correcting a source is
visible to every participant. Rendering is methexis-transparent: provenance stays visible.
True methexis authoring rides `kb_transclude` over MCP; cross-universe methexis is the
federation direction ([`research/federation-sketch.md`](research/federation-sketch.md)).
```

Proposed:

```
Philosophy: Plato's term for participation — the relation between particulars and Forms.
Here: transclusion proper. A syntagma participates in shared hyle instead of copying it;
bytes exist once regardless of how many renderings quote them. A participation binds an
EXACT topos: correcting a source forks a new edition (`ekdosis`) instead of editing it, so
a participant keeps rendering the edition it named until it is re-pointed — an explicit
write recorded in the arrangement's own history, never a silent change. Rendering is
methexis-transparent: the render carries the participation's ref and the origin's topos, so
provenance stays visible (and, once option D ships, a render/citation can report that a
newer edition exists).
True methexis authoring rides `kb_transclude` over MCP; cross-universe methexis is the
federation direction ([`research/federation-sketch.md`](research/federation-sketch.md)).
```

### docs/ARCHITECTURE.md — two qualifications (not edits here)

- §6 (`:92-93`): "immutable edits via `insert-at`/`append-to`/`remove-at`" should say that the
  *cosmos value* is immutable while a syntagma's topos is **stable, not content-addressed** —
  edits replace the piece at the same address in the new value, and history lives in older
  values (and in `compose`'s collision policy, which today silently replaces: see §2 Q5).
- §3/§4 could carry one line: rendering is exact and edition-blind; editions are surfaced by the
  facade's annotations, never by `render`.

### docs/report/knowledgebase-overview.html — for the worker who owns it

- Line 667 ("The bytes exist once. All three documents render the correction —") and line 675
  ("one correction, N participants, zero copies to chase") are the same unsupported claim and
  must change. Suggested wording for the figure: *"The bytes exist once. All three documents
  render the edition they participated in — and the render shows where each part came from.
  Adopting a correction is one explicit, recorded act."*
- Line 454's copy-model critique ("nothing tells you which of them is stale") is fair, but the
  right-hand column must not imply the fix is automatic today: the honest phrasing is
  *"participation removes the copies; a correction is a new edition, and adopting it is an
  explicit act that the graph records."*

---

## 7. What is NOT built (blunt list)

- No lineage resolution of any kind: no `latest`, no `newest`, no descendants walk, no leaf set.
- No edition axis in a reference: `knowledgebase.ref` has cosmos/topos/span only.
- No staleness signal in any read: `render` and `kb_cite` return `[:ref :piece]` / provenance
  fields with no edition information.
- No adoption/rebinding write op: propagation today is a manual `kb_transclude` + edit sequence,
  with no record that it happened.
- No backlink from a fork child to its parent in the link indexes (only `:ekdosis :parent`).
- Forking a syntagma without an explicit `:child-topos` is **broken by construction** (derived
  child topos == parent topos; self-loop; in-place overwrite) — a real defect found by this
  analysis, not a design choice.
- Re-composing a syntagma at the same title+maker silently replaces the arrangement at that
  address, without the collision check `admit-hyle` applies to hyle.
- `dispatch/render :syntagma` (dispatch.clj:59-61) recurses without a cycle guard (the guarded
  path is `syntagma/render-ref`); any future caller of the multimethod on a self-referential
  syntagma would not terminate.
