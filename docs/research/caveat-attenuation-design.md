# Caveat & attenuation surface — a design note for the KnowledgeBase ontology

**Status: DESIGN NOTE (framework fork (b)), maintainer-approved 2026-12-01.** Doc-first; no code until
reviewed. Companion to `identity-model.md` (P1/P2) in this repo, and to hartig's
`docs/identity-as-hyle-design.md` stage (c) (the app-side half of one law).

## 0. Verdict

A caveat/attenuation surface should be a **new first-class hyle kind, `:capability`**, carrying a
**Biscuit/macaroon-shaped attenuation chain rooted in an operator-local `:grant`**. It is **not** a grant
edition and **not** a reified methexis edge. The distinction is the whole point: a **grant is authority**
(operator-local, unsigned, additive, never imported); a **capability is evidence of delegated authority**
(signed client-side, narrowing-only, expiring) — and the one authority artifact allowed to cross a cosmos
boundary, because the receiver verifies it against a root grant **it already holds locally**. That resolves
the standing tension between "authority records do not travel" (`grant/imported-grant`) and "the fleet gate
depends on authority being portable."

## 1. What the tree has today (grounded, not assumed)

| Concept | Today | Where |
|---|---|---|
| Authority root | `:grant` piece `{grantee,target,verbs}`; operator-local; **not signed**; authority **additive**; revocation by **superseding** (fork); in force = **lineage leaf** | `grant.clj` `parse`/`in-force`/`held-verbs`; `identity-model.md` §11.1–11.4 |
| Delegation record | `authority-chain` on each write: actor/kind/autonomy/on-behalf-of/authority/verb/key-id — a provenance **record**, not a verifiable chain | `grant.clj:282`; `:authority` side map |
| Editions | fork mints a new topos; ancestors untouched; **no "newest"**; methexis pins the old topos | `ekdosis-methexis-semantics.md` §0 |
| Cross-cosmos | grants are **refused at import**; peer trust is operator-declared | `grant/imported-grant`; `koine.clj:107-137` |
| Caveat / attenuation / TTL | **none** (grep `macaroon` = 0, `persist:once/span` = 0) | — |

Narrowing-by-supersede is therefore *almost* expressible today (supersede a grant with a narrower one), but
there is no expiry, no signature, no delegation, and no portability.

## 2. Three candidate placements, evaluated

**(A) Grant editions (fork/supersede).** Rejected as *the* caveat surface. It expresses narrowing
(supersede with `:verbs` ⊆ parent, `in-force` picks the leaf) but conflates revision with delegation, has no
TTL, is unsigned, and is operator-local only — so it cannot express "subject H holds a capability delegated
from G, expires at T, and H may pass a narrower one to I".

**(B) Reified methexis-like edge.** Rejected as *sufficient*. A relation is an authored, two-ended fact; it
carries no constraint set. To carry "narrower verbs/target/expiry" it must grow a constraint payload — at
which point it is a capability piece, i.e. (C) with extra steps.

**(C) New kind `:capability` (recommended).** A capability is hyle:

```
{:kind :capability
 :payload {:root   <grant topos | digest>       ; the LOCAL authority it attenuates
           :issuer <identity>  :subject <identity>
           :parent <capability topos | null>     ; delegation parent
           :blocks [ {:verbs ⊆ parent
                      :target ⊆ parent
                      :expiry <ts>} … ]          ; append-only, narrowing-only
           :signature <issuer key over canonical blocks>}}
```

- **Chain** = parent pointers; **verification** = walk issuer→root, **intersect** every block (never union),
  require `expiry > now`, and require the root to be an **in-force local** grant.
- A delegate may only **append a narrower block**; widening is refused structurally (intersection cannot add).
- **Rotation/retraction** of a capability is an **edition** (supersede; in-force leaf), reusing ekdosis; the
  delegation edge is a **syndesmos**, reusing the graph.
- A capability is **never** an authority record, so it never trips `imported-grant` (see §4).

## 3. Named standards (the no-reinvention directive applies to this doc too)

- **Macaroons** (Google) — the origin shape: attenuation by *appending caveats*; verify by replaying the
  chain. Cite for the attenuation law.
- **Biscuit** (Rust family; the better named standard for a framework version) — public-key signed token,
  **attenuation blocks**, Datalog caveats, block **expiry**, sealed tokens, revocation identifiers. Map:
  root grant → authority block; delegated narrowing → appended block; caveat predicates → block constraints;
  TTL → block expiry; retraction → supersede edition. We adopt the *shape*; this note does not mandate a
  Datalog engine.

## 4. Koine / fleet — why portability is the payoff, and the boundary

A capability is the **only** authority artifact that may cross a cosmos boundary. The receiver does **not**
import the issuer's authority; it verifies the capability against a root `:grant` **it already holds locally**
(operator-admitted). So portability = **evidence travels, authority stays**. "Who held what authority when"
becomes queryable hyle (capability pieces + root-grant lineage + the `authority-chain` side map) — exactly
what the fleet gate needs — while the imported-grant refusal is preserved, because a capability is not a grant.

## 5. Mapping onto identity stage (c) (app side, adjacent half)

hartig implements the *shape* now (the once/span card + `proposal.py` grammar; currently local and unwired).
When this surface exists, the app's local grant becomes a `:capability` admitted through the operator-author
handler, and "who held what when" is queryable in the cosmos. Until then the app's gate is **client-side** and
must not be described as server enforcement.

## 6. Non-goals (from the ruling)

- Do **not** block the Python handler row on this.
- Do **not** design a PKI — `identity-model.md` / hartig's identity doc own keys and signatures.
- **No code** here; this is a gate artifact for review.

## 7. Open questions for review

1. Signature: reuse identity's Ed25519 request key client-side to sign canonical capability bytes? (§11.1 says
   the *server* cannot sign arbitrary bytes; the client already signs the request grammar — the capability
   extends that, client-side.)
2. Expiry: enforced server-side at each gated call, and annotated at render time (single source of truth)?
3. Revocation: supersede edition vs a signed retraction / Biscuit revocation id — which is the leaf rule?
4. Scale: capabilities need an index by subject/root before fleet volume (the same P3 work grants defer,
   `identity-model.md` §11.4-5).
