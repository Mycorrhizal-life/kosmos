import json, os, re, time, urllib.request, uuid

BASE = os.environ.get("KB_URL", "http://localhost:7983/mcp")
RUN = uuid.uuid4().hex[:8]
REP = {"run": RUN, "base": BASE, "scenarios": [], "metrics": {}}
_OP = [0]

def rpc(method, params=None, rid=None):
    _OP[0] += 1
    payload = json.dumps({"jsonrpc": "2.0", "id": rid or _OP[0], "method": method, "params": params or {}}).encode()
    req = urllib.request.Request(BASE, data=payload, headers={"Content-Type": "application/json"})
    t0 = time.time()
    with urllib.request.urlopen(req, timeout=300) as r:
        body = r.read().decode()
    return json.loads(body), (time.time() - t0) * 1000.0

def call(name, method, params=None):
    resp, dt = rpc(method, params, _OP[0])
    rec = {"op": name, "method": method, "rtt_ms": round(dt, 2)}
    if method == "tools/call":
        res = resp.get("result", {})
        rec["isError"] = res.get("isError", False)
        rec["has_structuredContent"] = "structuredContent" in res
        rec["text_len"] = len(res.get("content", [{}])[0].get("text", "") if res.get("content") else "")
    REP.setdefault("operations", []).append(rec)
    return resp

def txt(r):
    try:
        return r["result"]["content"][0]["text"]
    except Exception:
        return None

HEX = r"[0-9a-f]{64}"
def first_topos(s):
    m = re.search(r':topos "(' + HEX + ')"', s or "")
    if m: return m.group(1)
    m = re.search(r':methexis-topos "(' + HEX + ')"', s or "")
    return m.group(1) if m else None
def topoi(s):
    return re.findall('"(' + HEX + ')"', s or "")

def admit(payload, author, kind="payload", extra=None):
    piece = {"kind": kind, "payload": payload, "demiourgos": {"name": author}}
    if extra: piece.update(extra)
    r = call("admit", "tools/call", {"name": "kb_admit", "arguments": {"piece": piece}})
    return first_topos(txt(r)), r["result"].get("isError", True)

def link(a, b):
    call("link", "tools/call", {"name": "kb_link", "arguments": {"from": a, "to": b}})

def compose(title, author, refs):
    r = call("compose", "tools/call", {"name": "kb_compose", "arguments": {"title": title, "demiourgos": author, "refs": refs}})
    return first_topos(txt(r))

def fork(parent, payload, author):
    r = call("fork", "tools/call", {"name": "kb_fork", "arguments": {"parent": parent, "piece": {"kind": "payload", "payload": payload, "demiourgos": {"name": author}}}})
    m = re.search(r':child "(' + HEX + ')"', txt(r) or "")
    return m.group(1) if m else None

def transclude(src):
    r = call("transclude", "tools/call", {"name": "kb_transclude", "arguments": {"source": src}})
    return first_topos(txt(r))

def resolve(t):
    r = call("resolve", "tools/call", {"name": "kb_methexis_resolve", "arguments": {"topos": t}})
    return txt(r), r["result"].get("isError", None)

def render(t):
    r = call("render", "tools/call", {"name": "kb_syntagma_render", "arguments": {"topos": t}})
    return txt(r)

def search(q, mode, limit=5):
    r = call("search", "tools/call", {"name": "kb_search", "arguments": {"query": q, "mode": mode, "limit": limit}})
    return txt(r), r["result"].get("isError", None)

def by_author(name, limit=50, offset=0):
    r = call("by_author", "tools/call", {"name": "kb_by_author", "arguments": {"name": name, "limit": limit, "offset": offset}})
    return txt(r)

def backlinks(t):
    r = call("backlinks", "tools/call", {"name": "kb_links_backlinks", "arguments": {"topos": t}})
    return topoi(txt(r))

def links_from(t):
    r = call("links_from", "tools/call", {"name": "kb_links_from", "arguments": {"topos": t}})
    return topoi(txt(r))

def stats():
    r = call("stats", "tools/call", {"name": "kb_stats", "arguments": {}})
    return txt(r)

def persist():
    r = call("persist", "tools/call", {"name": "kb_persist", "arguments": {}})
    return txt(r)

def page(n, after=None, headers=True):
    args = {"n": n, "include_payloads": (not headers)}
    if after: args["after"] = after
    r = call("page", "tools/call", {"name": "kb_page", "arguments": args})
    return txt(r)

def check(sc, name, cond):
    sc["checks"].append([name, bool(cond)])
    sc["passed"] = sc["passed"] and bool(cond)

def scenario(name):
    sc = {"name": name, "checks": [], "passed": True}
    REP["scenarios"].append(sc)
    return sc

print("=== USER STRESS SUITE (run %s) ===" % RUN)

sc = scenario("S1 student research dossier (web + fork + transclude)")
mark = "zmk" + RUN
A = []
for i in range(5):
    t, err = admit("%s hypertext note %d: %s" % (mark, i, "linked documents and transclusion" if i % 2 == 0 else "content addressing"), "stu-%s" % RUN)
    check(sc, "admit%d" % i, not err and t)
    A.append(t)
link(A[0], A[1]); link(A[1], A[2]); link(A[2], A[0]); link(A[3], A[0]); link(A[4], A[1])
st, e = search(mark, "lexical", 10)
found = sum(1 for t in A if t in (st or ""))
check(sc, "search_finds_notes", e is False and found >= 3)
essay = compose("Essay %s" % RUN, "stu-%s" % RUN, A)
rend = render(essay)
check(sc, "render_has_all5", all(a in rend for a in A))
child = fork(essay, "Alternative essay arrangement dropping note 4.", "stu-%s" % RUN)
check(sc, "fork_child", bool(child))
alts = call("alts", "tools/call", {"name": "kb_ekdosis_alternatives", "arguments": {"topos": essay}})
check(sc, "ekdosis_lists_child", child in topoi(txt(alts)))
qm = transclude(A[0])
qres, qe = resolve(qm)
check(sc, "transclude_resolves_source", qe is False and A[0] in qres)

sc = scenario("S2 traveler wiki (chain + 8-ref itinerary + methexis + backlinks)")
D = []; Dp = []
for i in range(8):
    dp = "Destination %d of trip %s: sightseeing and food." % (i, RUN)
    t, err = admit(dp, "trav-%s" % RUN)
    check(sc, "admit%d" % i, not err and t)
    D.append(t); Dp.append(dp)
for i in range(7):
    link(D[i], D[i+1])
itin = compose("Itinerary %s" % RUN, "trav-%s" % RUN, D)
rend = render(itin)
check(sc, "itinerary_has_all8", all(d in rend for d in D))
dm = transclude(D[0])
itin2 = compose("ItineraryM %s" % RUN, "trav-%s" % RUN, [dm] + D[1:])
rend2 = render(itin2)
check(sc, "methexis_in_itinerary", Dp[0] in rend2)
fl = links_from(D[4]); bl = backlinks(D[4])
check(sc, "backlinks_chain", D[3] in bl and D[5] in fl)
st, e = search("sightseeing", "semantic", 5)
check(sc, "semantic_search_ok", e is False and len(topoi(st)) >= 1)

sc = scenario("S3 zettelkasten deep transclusion + fan-out")
cp = "ROOT concept %s for deep transclusion." % RUN
C, e = admit(cp, "zel-%s" % RUN)
check(sc, "root_admit", not e and C)
Cm = transclude(C)
B = compose("NoteB %s" % RUN, "zel-%s" % RUN, [Cm])
rendB = render(B)
check(sc, "deep_lvl1_transparent", cp in rendB)
Bm = transclude(B)
A2 = compose("NoteA %s" % RUN, "zel-%s" % RUN, [Bm])
rendA = render(A2)
check(sc, "deep_lvl2_transparent", cp in rendA)
rB, _ = resolve(Bm)
check(sc, "resolve_lvl2", B in rB)
rC, _ = resolve(Cm)
check(sc, "resolve_lvl1", C in rC)
H, e = admit("HUB concept %s linked by many." % RUN, "zel-%s" % RUN)
leaves = []
for i in range(6):
    l, err = admit("leaf %d about hub %s" % (i, RUN), "zel-%s" % RUN)
    link(l, H)
    leaves.append(l)
bl = backlinks(H)
check(sc, "fanout_backlinks>=6", sum(1 for l in leaves if l in bl) >= 6)

sc = scenario("S4 PM decision journal (forks + cross-links + compose)")
DEC = []
for i in range(4):
    t, err = admit("Decision %d: option under review %s." % (i, RUN), "pm-%s" % RUN)
    check(sc, "dec%d" % i, not err and t)
    DEC.append(t)
children = []
for i in range(4):
    c = fork(DEC[i], "Alternative for decision %d." % i, "pm-%s" % RUN)
    children.append(c)
link(DEC[0], DEC[1]); link(DEC[1], DEC[2]); link(DEC[2], DEC[3]); link(DEC[3], DEC[0])
board = compose("Q3 Decisions %s" % RUN, "pm-%s" % RUN, DEC)
rend = render(board)
check(sc, "board_has_all4", all(d in rend for d in DEC))
alts = call("alts", "tools/call", {"name": "kb_ekdosis_alternatives", "arguments": {"topos": DEC[1]}})
check(sc, "dec1_alternative_listed", children[1] in topoi(txt(alts)))

sc = scenario("S5 casual browse + pagination stress")
stt = stats()
m = re.search(r':topos (\d+)', stt or "")
total = int(m.group(1)) if m else None
check(sc, "stats_total", total is not None)
pg = page(200, headers=True)
ts = topoi(pg)
check(sc, "page_headers_capped", len(ts) == min(total, 200))
p1 = page(20, headers=True)
t1 = topoi(p1)
last = t1[-1] if t1 else None
p2 = page(20, after=last, headers=True)
t2 = topoi(p2)
check(sc, "page_resume_disjoint", bool(t1) and bool(t2) and len(set(t1) & set(t2)) == 0)
for i in range(12):
    admit("browse note %d by bob %s" % (i, RUN), "bob-%s" % RUN)
ba = by_author("bob-%s" % RUN, limit=50, offset=0)
check(sc, "by_author_total12", ":total 12" in (ba or ""))
empty = by_author("ghost-%s" % RUN, limit=10, offset=0)
check(sc, "empty_author_no_crash", ":total 0" in (empty or "") and not topoi(empty))
lx, _ = search("browse", "lexical", 5)
se, _ = search("browse", "semantic", 5)
hy, _ = search("browse", "hybrid", 5)
check(sc, "three_modes_run", len(topoi(lx)) >= 1 and len(topoi(se)) >= 1 and len(topoi(hy)) >= 1)

sc = scenario("S6 edge + boundary + bulk stress")
r = call("badpiece", "tools/call", {"name": "kb_admit", "arguments": {"piece": "not-a-map"}})
check(sc, "invalid_piece_rejected", r["result"].get("isError") and ":bad-piece" in (txt(r) or ""))
r = call("missing", "tools/call", {"name": "kb_hyle_get", "arguments": {"topos": "deadbeef" * 8}})
check(sc, "missing_topos_structured_error", r["result"].get("isError") and (":status :error" in (txt(r) or "")))
r = call("nulltopos", "tools/call", {"name": "kb_hyle_get", "arguments": {"topos": None}})
check(sc, "null_topos_structured_error", r["result"].get("isError") and "at clojure" not in (txt(r) or ""))
big = "Z" * 4_200_000
BL, e = admit("big doc %s" % big, "big-%s" % RUN)
check(sc, "big_admit_ok", not e and BL)
bigdoc = compose("BigDoc %s" % RUN, "big-%s" % RUN, [BL])
r = call("bigrender", "tools/call", {"name": "kb_syntagma_render", "arguments": {"topos": bigdoc}})
res = r["result"]
bigtext = res.get("content",[{}])[0].get("text","")
check(sc, "big_render_text_present", not res.get("isError") and len(bigtext) > 4_000_000)
check(sc, "big_render_no_structuredContent", "structuredContent" not in res)
share = call("share", "tools/call", {"name": "kb_share", "arguments": {"all": True}})
check(sc, "share_all_ok", not share["result"].get("isError") and ":entries" in (txt(share) or ""))
N = 50
t0 = time.time()
for i in range(N):
    admit("bulk note %d carol %s" % (i, RUN), "carol-%s" % RUN)
dt = time.time() - t0
persist()
ba = by_author("carol-%s" % RUN, limit=100, offset=0)
check(sc, "bulk_admit_count", ":total %d" % N in (ba or ""))
REP["metrics"]["bulk50_seconds"] = round(dt, 2)
sm, e = search("carol", "semantic", 5)
check(sc, "semantic_indexing_flag", e is False and ":indexing" in (sm or ""))

passed = sum(1 for s in REP["scenarios"] if s["passed"])
REP["metrics"]["scenarios_total"] = len(REP["scenarios"])
REP["metrics"]["scenarios_passed"] = passed
json.dump(REP, open(os.path.join(os.path.dirname(__file__), "report_user_stress.json"), "w"), indent=2, default=str)
print("SCENARIOS %d/%d passed" % (passed, len(REP["scenarios"])))
for s in REP["scenarios"]:
    fails = [c[0] for c in s["checks"] if not c[1]]
    print(("  PASS " if s["passed"] else "  FAIL ") + s["name"] + ("" if not fails else "  -> " + str(fails)))
