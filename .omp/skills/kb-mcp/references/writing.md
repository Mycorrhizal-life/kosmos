# Signing a write

A write is signed **by the client**. The server holds public keys only and signs
nothing. This is the contract the server verifies (`knowledgebase.identity`);
read it beside `docs/MCP.md` §"Identity (P1)" in the repo.

## When a signature is required

* **No principals configured** (`KB_PRINCIPALS_EDN` absent/blank): nothing is
  required. Reads and writes both go through and the requester stays
  `:anonymous`. This is the loopback dev path, a deliberate default.
* **Principals configured**: every **mutating** call needs a signed request in its
  arguments under `"_kb_request"`. An absent credential refuses
  `{:unauthenticated {:op <tool>}}`; a bad, stale, replayed, disabled-principal or
  wrong-transport one refuses `{:unverified-request {:op <tool> :cause <cause>}}`.
* The mutating set is every `write` tool in the catalogue **plus `kb_resolve`
  with `"materialize": true`**. `kb_persist` and `kb_embed` are ungated — whether
  or not a grant is in force.

Once **one grant is in force** the surface is deny-by-default: identity says
*who*, the grant says *what they may do*, and an ungranted call refuses
`{:not-granted {:op … :needs … :requester … :held […] :required {…}}}` before any
dispatch.

## The request you sign

```jsonc
"arguments": {
  "piece": {"kind": "block", "payload": "hello",
            "demiourgos": {"name": "ada/scribe"}},
  "_kb_request": {
    "principal":     "ada/scribe",      // a configured principal id
    "on-behalf-of":  "ada",             // the delegator; "-" for an operator
    "target":        "-",               // "-" today
    "nonce":         "NjFhMzRjNTktY2U0Yy00ZTM0LWE5OWUtYzAxZTliNzFlMmQ3",
    "ts":            1792087046,        // epoch SECONDS
    "transport":     "http",            // "stdio" or "http" — committed in the signature
    "signature":     "<base64url Ed25519|Ed448 over the canonical request>"
  }
}
```

The canonical string, one UTF-8 line, is what the signature covers:

```
kb-request|v=1|principal=<id>|on-behalf-of=<id|->|op=<tool>|args=<sha256 hex>|target=<t|->|nonce=<b64url>|ts=<epoch-s>|transport=<stdio|http>
```

**The five obligations, in the order clients get them wrong:**

1. **`op` is the TOOL NAME** (`kb_admit`), not any internal op name.
2. **`args` digests the JSON ROUND TRIP** of the arguments *without* the envelope:
   object keys arrive keywordized, JSON value types are preserved. Sign the map
   the server will read, not the map you built in memory — `{:kind :block}`
   cannot survive the wire and will refuse as `:bad-signature`.
3. **`transport` must match the server's channel.** A request minted for `stdio`
   is refused by an `http` server (`:transport-mismatch`).
4. **`nonce` must be unique per request**, and **`ts`** must be inside the
   acceptance window — **±120 s** by default, on either side of the server's
   clock. Replaying a captured pair refuses `:replay`; a stale `ts` refuses
   `:stale-request`. A bounded timestamp alone is not enough, which is why both
   exist.
5. **The signer's algorithm comes from the key**, not from the profile: Ed25519
   and Ed448 keys both sign, and an unaccepted key refuses loudly rather than
   silently signing nothing.

Reuse the library's canonical form rather than reimplementing it:
`knowledgebase.identity/canonical-request`, `/canonical-request-bytes`,
`/args-digest`, `/sign-request`, `/verify-request`. The canonical form is
order-independent for maps and refuses `nil` and unsupported values
(`:nil-in-args`, `:unsupported-args-value`) instead of emitting a partial line.

## What a granted write records

A granted write files its delegation chain on the cosmos (under the produced
topos) and echoes it on the result as `:authority`:

```clojure
{:actor <signer> :kind :operator|:agent :autonomy <an agent's claim>
 :on-behalf-of <delegator> :authority <grant topos> :verb "write"}
```

An operator's chain carries **no** `:on-behalf-of` and no `:autonomy`; an agent's
carries both. So "who did this, for whom" is answerable from the data, and an
operator's own act is distinguishable from an agent's act for it. A delegated
write's chain also rides the write-ahead ledger, so a restart reproduces it.

Granted writes are the only place `:authority` appears — it is never a
caller-supplied argument. **Never accept, forge or forward one.**

## The address rule that follows

The response is the only source of an address. `kb_admit` → `:topos`,
`kb_transclude` → `:methexis-topos`, `kb_compose` → the document's stable
address, `kb_fork` → the child topos. Deriving one yourself means committing to a
recipe (`kind|provenance|payload`; the extent a relation asserts) that only the
server owns — and a mismatch is indistinguishable from corruption at the boot
boundary. Read it back.
