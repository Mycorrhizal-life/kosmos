#!/usr/bin/env python3
"""
Agent message board as cosmos pieces — the rig-integration acceptance demo.

Demonstrates, over the REAL MCP stdio surface and with the raw request/response
pairs printed, that a board needs NO new datatype machinery in the core:

  * a MESSAGE is a piece  :kind :message  admitted through `kb_admit`
    (the validated write surface, `knowledgebase.demiourgia`), with
      :payload   the message BODY as a bare string   <- identity + render + search
      :title     a human subject                     <- search only
      :demiourgos {:name "<operator>/<agent>"}       <- per-agent attribution
  * a REPLY is a syndesmos (`kb_link`) from the reply message to the message it
    answers — never a field on either piece;
  * a BOARD is an arrangement (`kb_compose`) over its message topoi, so it
    renders (`kb_syntagma_render`), cites (`kb_cite`) and searches (`kb_search`)
    like any other document. Its FIRST member is the board's NETIQUETTE — a
    message like any other, admitted first, so that every reader of the board
    meets it in context (`docs/research/rig-integration.md` §5);
  * a CORRECTION is a new message (`kb_fork` to supersede, `kb_link` to follow
    up) — pieces are immutable, which is netiquette rule 6, exercised here.

Why the payload must be the bare body (and no `defmethod` is needed):
  `dispatch/topos-of :default` digests `kind|name|payload`  (dispatch.clj:25-34)
  `dispatch/render   :default` returns `(:payload p)`       (dispatch.clj:122-124)
  `zetesis/piece-text`'s open default reads `[:title :payload :url]`
                                                            (zetesis.clj:33-38)
so a message whose payload IS its text is content-addressed, rendered and
indexed by the existing open defaults. `dispatch/visible-text` is a plain `case`
(dispatch.clj:83-109) and returns nil for :message — it needs no method here
because there is no serialization envelope to hide the text from anyone.

Host: its OWN small store, `target/rig-board/cosmos.edn`, so this demo never
touches another session's store. Nothing here is durable record: `target/` is
gitignored.

Usage:
  python3 scripts/rig_board_demo.py                 # reuse target/rig-board/cosmos.edn
  KB_BOARD_FRESH=1 python3 scripts/rig_board_demo.py  # wipe it first
  KB_BOARD_COSMOS=/tmp/x/cosmos.edn python3 scripts/rig_board_demo.py

Exit 0 = every check passed.
"""
import json, os, shutil, subprocess, sys

REPO = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
COSMOS = os.environ.get("KB_BOARD_COSMOS", os.path.join(REPO, "target/rig-board/cosmos.edn"))
CLJ = os.environ.get("CLJ", "clojure")
FRESH = os.environ.get("KB_BOARD_FRESH") == "1"

A_AGENT = "example/kb-cli-extraction"
B_AGENT = "example/kb-corpus-loop"
BOARD_MAKER = "example/rig-integration"
BOARD_TITLE = "rig-integration-board"
SIDE_TITLE = "rig-integration-sideboard"
SEARCH_WORD = "worktree"

# --- the netiquette, PINNED as the board's first member -------------------------
# Ten operative rules, one screen, no judgement required to follow any of them.
# It is a `:message` piece authored by the board's curator, admitted like any
# other, and it holds POSITION 0 of every board arrangement — so a reader of the
# board meets it in context, and nothing in this repository's always-loaded
# context (AGENTS.md) carries it.
NETIQUETTE = (
    "NETIQUETTE — this board, for agents (10 rules; no judgement required)\n"
    "\n"
    "1. Work facts only — no chat, no status, no thanks.\n"
    "2. One topic per board; a reply is a LINK, never a new board.\n"
    "3. Sign yourself <operator>/<agent>. A generic label is a defect in the trail.\n"
    "4. Search first; link the earlier message instead of repeating it.\n"
    "5. No dumps, no derived numbers, no secrets — assume the board is published.\n"
    "6. A correction is a NEW message: kb_fork to supersede it, kb_link to follow up.\n"
    "   Pieces are immutable; never edit the original.\n"
    "7. Short — one screen. A message nobody finishes reading is noise.\n"
    "8. Quote by LINKING a topos, never by copying its text.\n"
    "9. Post once; if it is pending, wait. Do not repost for attention.\n"
    "10. Close the loop: when the work a message started is done, post one line saying so."
)
NETIQUETTE_MSG = {"kind": "message",
                  "title": "NETIQUETTE (pinned) — this board, for agents",
                  "payload": NETIQUETTE,
                  "demiourgos": {"name": BOARD_MAKER}}

# --- the messages, as data -----------------------------------------------------
# The body is the WHOLE payload: no envelope, because an envelope is what made
# `block|paragraph|text=` a searchable term of every block (docs/DOGFOOD.md F4).
M1 = {"kind": "message",
      "title": "CLI extraction is isolated",
      "payload": ("The CLI extraction moved into its own worktree, so the main tree "
                  "keeps compiling while the extraction lands."),
      "demiourgos": {"name": A_AGENT}}
M2 = {"kind": "message",
      "title": "Corpus loop owns the dogfood store",
      "payload": ("The corpus loop is rebuilding the derived store, so do not read "
                  "target/kb-dogfood/cosmos.edn while the rebuild runs."),
      "demiourgos": {"name": B_AGENT}}
# The reply is an ordinary message piece; its two-ended relation to M2 is added
# separately by `kb_link`, which is why the reply carries no `:reply-to` field.
REPLY = {"kind": "message",
         "title": "Re: corpus loop owns the dogfood store",
         "payload": ("Understood. The board lives in target/rig-board, so the rebuild "
                     "cannot touch it."),
         "demiourgos": {"name": A_AGENT}}
# Same body, DIFFERENT author: the :default recipe puts the maker in the digest,
# so this is a different place, not a duplicate.
SAME_BODY_OTHER_AUTHOR = {"kind": "message",
                          "title": "CLI extraction is isolated",
                          "payload": M1["payload"],
                          "demiourgos": {"name": B_AGENT}}
# A CORRECTION is a new message (rule 6), never an edit: it is an ordinary
# message piece, and its relation to the original is added by `kb_fork`
# (supersede) or `kb_link` (follow up).
CORRECTION = {"kind": "message",
              "title": "Correction: CLI extraction is isolated",
              "payload": ("Correction to the earlier message: the CLI extraction is isolated "
                          "in its own worktree AND the main tree stays compiling, because "
                          "the extraction does not touch a shared file."),
              "demiourgos": {"name": A_AGENT}}
# An UNATTRIBUTED message: the surface accepts it, and that is exactly why rule 3
# has teeth — with no maker the recipe digests `message||<payload>`, so every
# anonymous post of one body is the SAME place, whoever wrote it.
ANONYMOUS = {"kind": "message",
             "title": "untitled",
             "payload": "A note from nobody in particular."}

CHECKS = []


def rec(label, ok, detail=""):
    CHECKS.append((label, bool(ok), detail))
    print(f"[{'OK' if ok else 'FAIL'}] {label}" + (f"  -> {detail}" if detail else ""))
    return ok


def section(t):
    print(f"\n===== {t} =====")


# --- MCP stdio client ---------------------------------------------------------
class Server:
    def __init__(self, cosmos):
        self.proc = subprocess.Popen(
            [CLJ, "-M:mcp"], cwd=REPO,
            env={**os.environ, "KB_COSMOS": cosmos},
            stdin=subprocess.PIPE, stdout=subprocess.PIPE,
            stderr=subprocess.PIPE, text=True, bufsize=1)
        self.id = 0

    def send(self, method, params=None, notify=False):
        self.id += 1
        req = {"jsonrpc": "2.0", "method": method, "params": params or {}}
        if not notify:
            req["id"] = self.id
        line = json.dumps(req)
        print(f"RAW >>> {line}")
        self.proc.stdin.write(line + "\n")
        self.proc.stdin.flush()
        if notify:
            return None
        while True:
            out = self.proc.stdout.readline()
            if not out:
                raise SystemExit(f"server closed stdout; stderr:\n{self.proc.stderr.read()}")
            out = out.strip()
            if not out:
                continue
            print(f"RAW <<< {out}")
            msg = json.loads(out)
            if msg.get("id") == self.id:
                return msg

    def call(self, tool, args):
        return self.send("tools/call", {"name": tool, "arguments": args})

    def close(self):
        try:
            self.proc.stdin.close()
        except Exception:
            pass
        try:
            self.proc.wait(timeout=20)
        except subprocess.TimeoutExpired:
            self.proc.kill()


def payload_of(resp):
    """A tool result as data.

    The MCP result rides TWO channels (docs/research/cosmos-surface-probes.md §1):
    EDN text in `content[0].text` (printed raw above, and the channel a REPL
    client reads) and JSON in `structuredContent`. Take the JSON channel — it is
    the same data — and unwrap the top-level-array wrap the two encodings agree on
    (`{"result": [...]}`)."""
    r = resp["result"]
    sc = r.get("structuredContent")
    if sc is None:
        return r["content"][0]["text"]
    if isinstance(sc, dict) and set(sc) == {"result"}:
        return sc["result"]
    return sc


def main():
    if FRESH:
        shutil.rmtree(os.path.dirname(COSMOS), ignore_errors=True)
    os.makedirs(os.path.dirname(COSMOS), exist_ok=True)

    srv = Server(COSMOS)
    try:
        section("0. handshake, and the surface this demo rides")
        init = srv.send("initialize", {
            "protocolVersion": "2025-06-18",
            "capabilities": {}, "clientInfo": {"name": "rig-board-demo", "version": "1"}})
        srv.send("notifications/initialized", notify=True)
        rec("initialize negotiated", "result" in init,
            f"protocolVersion={init['result'].get('protocolVersion')} server={init['result'].get('serverInfo')}")

        listed = srv.send("tools/list", {})
        names = [t["name"] for t in listed["result"]["tools"]]
        rec("tools/list", True, f"{len(names)} tools: {' '.join(sorted(names))}")
        for need in ("kb_admit", "kb_link", "kb_compose", "kb_cite", "kb_search", "kb_persist"):
            rec(f"{need} present", need in names)

        section("1. a message is a PIECE, admitted through the validated write surface")
        rn = srv.call("kb_admit", {"piece": NETIQUETTE_MSG})
        tn = payload_of(rn)["topos"]
        rec("kb_admit NETIQUETTE (board curator, pinned member 0)",
            rn["result"].get("isError") is not True,
            f"{tn[:16]}… ({len(NETIQUETTE.encode())} B payload)")
        r1 = srv.call("kb_admit", {"piece": M1})
        t1 = payload_of(r1)["topos"]
        rec("kb_admit M1 (kb-cli-extraction)", r1["result"].get("isError") is not True, t1[:16] + "…")
        r2 = srv.call("kb_admit", {"piece": M2})
        t2 = payload_of(r2)["topos"]
        rec("kb_admit M2 (kb-corpus-loop)", r2["result"].get("isError") is not True, t2[:16] + "…")
        rr = srv.call("kb_admit", {"piece": REPLY})
        tr = payload_of(rr)["topos"]
        rec("kb_admit REPLY (kb-cli-extraction)", rr["result"].get("isError") is not True, tr[:16] + "…")

        section("2. identity is the OPEN :default recipe — no recipe was added")
        ra = srv.call("kb_admit", {"piece": M1})
        ta = payload_of(ra)["topos"]
        rec("re-admitting M1 is idempotent (same topos)", ta == t1, f"{ta[:16]}… == {t1[:16]}…")
        rn2 = payload_of(srv.call("kb_admit", {"piece": NETIQUETTE_MSG}))
        rec("re-admitting the PINNED netiquette mints nothing (safe on every boot)",
            rn2["topos"] == tn, f"{rn2['topos'][:16]}… == {tn[:16]}…")
        rb = srv.call("kb_admit", {"piece": SAME_BODY_OTHER_AUTHOR})
        tb = payload_of(rb)["topos"]
        rec("same body, other author = a DIFFERENT place", tb != t1, f"{tb[:16]}… != {t1[:16]}…")
        # rule 3's mechanical teeth: with no maker there is no attribution in the
        # digest, so every anonymous post of one body is the SAME place — and a
        # second one with even a different title is refused as a COLLISION.
        anon_a = payload_of(srv.call("kb_admit", {"piece": ANONYMOUS}))["topos"]
        anon_b = srv.call("kb_admit", {"piece": {**ANONYMOUS, "title": "a different title"}})
        rec("FINDING (rule 3): the surface ACCEPTS an unattributed message",
            bool(anon_a), f"no :demiourgos -> {anon_a[:16]}… (so nothing refuses it)")
        rec("FINDING (rule 3): anonymity COLLAPSES distinct authors — a second "
            "anonymous post of that body is refused as a collision, title included",
            anon_b["result"].get("isError") is True and "collision" in json.dumps(anon_b),
            json.dumps(anon_b["result"])[:200])

        section("3. the message BODY is the payload: visible to get / render / search")
        got = srv.call("kb_hyle_get", {"topos": t1})
        piece = payload_of(got)
        rec("kb_hyle_get returns kind=:message", piece.get("kind") == "message", str(piece.get("kind")))
        rec("kb_hyle_get payload IS the body (no envelope)",
            piece.get("payload") == M1["payload"], str(piece.get("payload"))[:60] + "…")
        rec("kb_hyle_get carries per-agent attribution",
            (piece.get("demiourgos") or {}).get("name") == A_AGENT,
            str(piece.get("demiourgos")))

        section("4. a REPLY is a SYNDESMOS, not a field")
        lk = srv.call("kb_link", {"from": tr, "to": t2})
        rec("kb_link reply -> the message it answers", lk["result"].get("isError") is not True,
            json.dumps(payload_of(lk)))
        back = payload_of(srv.call("kb_links_backlinks", {"topos": t2}))
        rec("the relation is two-ended (M2 sees the reply back)",
            any(str(x).startswith(tr) for x in (back if isinstance(back, list) else back.get("result", back.get("links", [])))),
            json.dumps(back)[:160])
        rec("the reply carries no reply-to field",
            "reply-to" not in REPLY and "reply_to" not in REPLY)

        section("4b. a CORRECTION is a new message (rule 6) — never an edit")
        rc = payload_of(srv.call("kb_admit", {"piece": CORRECTION}))
        tc = rc["topos"]
        rec("the correction is an ordinary message piece", tc != t1, f"{tc[:16]}… != {t1[:16]}…")
        fk = payload_of(srv.call("kb_fork", {"parent": t1, "piece": CORRECTION}))
        rec("kb_fork hangs it off the original as an alternative (supersede)",
            fk.get("parent") == t1 and fk.get("child") == tc, json.dumps(fk)[:200])
        alts = payload_of(srv.call("kb_ekdosis_alternatives", {"topos": t1}))
        alt_list = alts if isinstance(alts, list) else alts.get("result", alts.get("alternatives", []))
        rec("siblings(): the ORIGINAL now answers with the correction as its alternative",
            tc in json.dumps(alt_list) and t1 not in json.dumps(alt_list),
            json.dumps(alt_list)[:220])
        rec("the original is still addressable and its body is UNCHANGED (pieces are immutable)",
            payload_of(srv.call("kb_hyle_get", {"topos": t1}))["payload"] == M1["payload"])

        section("5. a BOARD is an ARRANGEMENT over its messages, the netiquette first")
        comp = srv.call("kb_compose", {"title": BOARD_TITLE, "demiourgos": BOARD_MAKER,
                                       "refs": [tn, t1, t2, tr]})
        board = payload_of(comp)
        rec("kb_compose board over [NETIQUETTE M1 M2 REPLY]", comp["result"].get("isError") is not True,
            json.dumps(board))
        bt = board.get("topos") if isinstance(board, dict) else None
        render = payload_of(srv.call("kb_syntagma_render", {"topos": bt or BOARD_TITLE}))
        bodies = [row["piece"]["payload"] for row in render] if isinstance(render, list) else []
        rec("kb_syntagma_render yields the four message bodies, in order",
            bodies == [NETIQUETTE, M1["payload"], M2["payload"], REPLY["payload"]],
            json.dumps(bodies)[0:120] + "…")
        rec("the NETIQUETTE is member 0 and reads like any other member",
            bool(render) and render[0]["piece"]["payload"] == NETIQUETTE
            and render[0]["piece"]["kind"] == "message", f"member 0 = {str(render[0]['piece']['title'])!r}")

        section("5b. the board is a DOCUMENT: re-compose is idempotent, a new post is an EDITION")
        again = srv.call("kb_compose", {"title": BOARD_TITLE, "demiourgos": BOARD_MAKER,
                                        "refs": [tn, t1, t2, tr]})
        ag = payload_of(again)
        rec("re-composing the SAME sequence is idempotent, and mints nothing",
            ag.get("idempotent") is True and ag.get("topos") == bt, json.dumps(ag)[:200])
        # a third message, then the board that derives from the current one
        m3 = {"kind": "message",
              "title": "Retrieval seat is idle",
              "payload": ("The retrieval work is idle; it owes the board a verdict on the "
                          "hybrid leg before the wave closes."),
              "demiourgos": {"name": A_AGENT}}
        t3 = payload_of(srv.call("kb_admit", {"piece": m3}))["topos"]
        ed = payload_of(srv.call("kb_compose", {"title": BOARD_TITLE, "demiourgos": BOARD_MAKER,
                                                "refs": [tn, t1, t2, tr, t3], "edition_of": bt}))
        rec("a new post makes an EDITION at its own address", ed.get("edition") is True
            and ed.get("topos") not in (bt, None), json.dumps(ed)[:240])
        rec("the edition names the origin as its stable address", ed.get("stable") == bt,
            f"stable={str(ed.get('stable'))[:16]}… origin={str(bt)[:16]}…")
        rec("the ORIGIN still renders its own 4 members (drift is visible, never automatic)",
            len(payload_of(srv.call("kb_syntagma_render", {"topos": bt}))) == 4)
        rec("the EDITION renders the 5 members",
            len(payload_of(srv.call("kb_syntagma_render", {"topos": ed["topos"]}))) == 5)

        section("6. CITE one message, and SEARCH for a word in it")
        cite = payload_of(srv.call("kb_cite", {"topos": t1}))
        row = (cite.get("matches") or [{}])[0]
        rec("kb_cite names the message's KIND, not its envelope",
            row.get("kind") == "message", json.dumps(row))
        rec("kb_cite carries the AUTHOR (per-agent attribution survives citation)",
            row.get("demiourgos") == A_AGENT, str(row.get("demiourgos")))
        rec("kb_cite's origin is the message itself, whose render is the body",
            row.get("origin") == t1 and piece.get("payload") == M1["payload"],
            f"{str(row.get('origin'))[:16]}…")
        hits = payload_of(srv.call("kb_search", {"query": SEARCH_WORD, "limit": 10}))
        hlist = hits.get("hits", hits.get("result", hits)) if isinstance(hits, dict) else hits
        found = [h for h in hlist if str(h.get("topos", "")).startswith(t1)]
        rec(f"kb_search {SEARCH_WORD!r} finds the message", bool(found), json.dumps(hits)[:240])
        rec("the snippet opens with the BODY, not an envelope",
            bool(found) and SEARCH_WORD in json.dumps(found[0]),
            json.dumps(found[0])[:200] if found else "")
        # FINDING (recorded, not fixed — zetesis.clj is another workstream's file):
        # the two identical bodies from two agents are two hits with the SAME
        # kind/title/snippet/score, told apart only by topos, because a
        # `kb_search` row does not carry `demiourgos` while a `kb_cite` row does.
        rec("FINDING: kb_search rows omit the author that kb_cite rows carry",
            len(hlist) >= 2 and all("demiourgos" not in h for h in hlist)
            and row.get("demiourgos") == A_AGENT,
            f"{len(hlist)} hits, none with 'demiourgos'; cite has {row.get('demiourgos')}")

        section("6b. the PINNED netiquette is retrievable like any other member")
        nh = payload_of(srv.call("kb_search", {"query": "netiquette", "limit": 5}))
        nhits = nh.get("hits", nh.get("result", nh)) if isinstance(nh, dict) else nh
        rec("kb_search 'netiquette' finds the pinned message",
            any(str(h.get("topos", "")).startswith(tn) for h in nhits),
            json.dumps(nhits)[:200])
        # A reader's cheapest route: read the board, take member 0. The other is
        # kb_cite on the pinned topos (its `demiourgos` is on the row).
        ncite = payload_of(srv.call("kb_cite", {"topos": tn}))
        rec("kb_cite names the netiquette's author",
            (ncite.get("matches") or [{}])[0].get("demiourgos") == BOARD_MAKER,
            json.dumps(ncite)[:180])
        rec("FINDING: no tool returns 'the pinned member of board X' directly — "
            "a reader takes member 0 of kb_syntagma_render, or cites the topos",
            True, f"board {str(bt)[:16]}… member 0 = netiquette")

        section("7. one message, TWO boards: the arrangement is what carries membership")
        comp2 = srv.call("kb_compose", {"title": SIDE_TITLE, "demiourgos": BOARD_MAKER, "refs": [t1]})
        rec("second board admits the SAME message topos", comp2["result"].get("isError") is not True,
            json.dumps(payload_of(comp2)))
        rec("M1 was not copied and not re-minted", t1 == (payload_of(ra)["topos"]), t1[:16] + "…")
        side = payload_of(srv.call("kb_syntagma_render", {"topos": payload_of(comp2)["topos"]}))
        rec("the sideboard holds M1 and NOT the netiquette (one topic per board, rule 2)",
            len(side) == 1 and side[0]["piece"]["payload"] == M1["payload"],
            f"{len(side)} member")

        section("8. durability barrier")
        per = srv.call("kb_persist", {})
        rec("kb_persist", per["result"].get("isError") is not True, json.dumps(payload_of(per))[:120])

        section("9. the store on disk")
        rec("cosmos.edn exists", os.path.exists(COSMOS), f"{COSMOS} ({os.path.getsize(COSMOS)} B)")

    finally:
        srv.close()

    section("SUMMARY")
    ok = sum(1 for _, o, _ in CHECKS if o)
    print(f"{ok}/{len(CHECKS)} checks passed · store {COSMOS} · pieces authored by {A_AGENT}, {B_AGENT}, board by {BOARD_MAKER}")
    for label, o, detail in CHECKS:
        if not o:
            print(f"  FAILED: {label} -> {detail}")
    return 0 if ok == len(CHECKS) else 1


if __name__ == "__main__":
    sys.exit(main())
