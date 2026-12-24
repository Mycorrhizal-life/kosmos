import json, os, re, time, urllib.request, uuid

BASE = os.environ.get("KB_URL", "http://localhost:7983/mcp")
DEAD = os.environ.get("DEAD_EMBEDDER", "") != ""
REP = {"base": BASE, "dead_embedder": DEAD, "checks": [], "raw": {}}
RUN = uuid.uuid4().hex[:8]
_OP = [0]

def rpc(method, params=None, rid=None):
    _OP[0] += 1
    payload = json.dumps({"jsonrpc": "2.0", "id": rid or _OP[0], "method": method, "params": params or {}}).encode()
    req = urllib.request.Request(BASE, data=payload, headers={"Content-Type": "application/json"})
    t0 = time.time()
    with urllib.request.urlopen(req, timeout=300) as r:
        body = r.read().decode()
    return json.loads(body), (time.time() - t0) * 1000.0

def call(name, params):
    resp, dt = rpc("tools/call", params, _OP[0])
    res = resp.get("result", {})
    rec = {"op": name, "rtt_ms": round(dt, 2), "isError": res.get("isError", False),
           "has_sc": "structuredContent" in res}
    REP.setdefault("ops", []).append(rec)
    return res

def txt(res):
    try: return res["content"][0]["text"]
    except Exception: return None

def sc_of(res):
    return res.get("structuredContent")

def check(name, cond, detail=""):
    REP["checks"].append({"name": name, "pass": bool(cond), "detail": detail})
    print(("  PASS " if cond else "  FAIL ") + name + (("  -- " + detail) if detail else ""))

def admit_v(payload, author, if_match=None):
    piece = {"kind": "payload", "payload": payload, "demiourgos": {"name": author}}
    args = {"piece": piece}
    if if_match is not None:
        args["if-match"] = if_match
    return call("admit", {"name": "kb_admit", "arguments": args})

def version_of(res):
    m = re.search(r':version (\d+)', txt(res) or "")
    return int(m.group(1)) if m else None

HEX = r"[0-9a-f]{64}"

print("=== ROUND-4 VERIFY  dead_embedder=%s ===" % DEAD)

# ---- S8: optimistic concurrency ----
st = call("stats", {"name": "kb_stats", "arguments": {}})
sc = sc_of(st)
v0 = sc.get("version") if isinstance(sc, dict) and "version" in sc else 0
check("S8 stats_reports_version", isinstance(sc, dict) and "version" in sc, "version=%s" % v0)

r1 = admit_v("r4 note one %s" % RUN, "r4", if_match=v0)
t1 = txt(r1)
v1 = version_of(r1)
check("S8 ifmatch_ok_succeeds", (not r1.get("isError")) and v1 == v0 + 1, "returned version=%s" % v1)

r2 = admit_v("r4 note two %s" % RUN, "r4", if_match=v0)  # stale: already at v1
t2 = txt(r2)
check("S8 stale_ifmatch_conflicts", r2.get("isError") and ":conflict" in (t2 or ""), (t2 or "")[:120])
check("S8 conflict_shows_actual", ":actual %d" % v1 in (t2 or ""), (t2 or "")[:120])

r3 = admit_v("r4 note three %s" % RUN, "r4")  # no if-match always allowed
v3 = version_of(r3)
check("S8 no_ifmatch_succeeds", (not r3.get("isError")) and v3 == v1 + 1, "version=%s" % v3)

st2 = call("stats", {"name": "kb_stats", "arguments": {}})
check("S8 version_advanced", isinstance(sc_of(st2), dict) and sc_of(st2).get("version") == v3, "version=%s" % v3)

# ---- S7: correction surface (kb_unlink) ----
a = call("admitA", {"name": "kb_admit", "arguments": {"piece": {"kind": "payload", "payload": "r4 A %s" % RUN, "demiourgos": {"name": "r4"}}}})
A = re.search(r':topos "(' + HEX + ')"', txt(a) or "")
A = A.group(1) if A else None
b = call("admitB", {"name": "kb_admit", "arguments": {"piece": {"kind": "payload", "payload": "r4 B %s" % RUN, "demiourgos": {"name": "r4"}}}})
B = re.search(r':topos "(' + HEX + ')"', txt(b) or "")
B = B.group(1) if B else None
call("link", {"name": "kb_link", "arguments": {"from": A, "to": B}})
lf = call("links_from", {"name": "kb_links_from", "arguments": {"topos": A}})
check("S7 link_created", B in (txt(lf) or ""))

ul = call("unlink", {"name": "kb_unlink", "arguments": {"from": A, "to": B}})
check("S7 unlink_succeeds", not ul.get("isError"))
lf2 = call("links_from", {"name": "kb_links_from", "arguments": {"topos": A}})
check("S7 link_removed", B not in (txt(lf2) or ""))

ul2 = call("unlink", {"name": "kb_unlink", "arguments": {"from": A, "to": B}})
check("S7 unlink_missing_is_error", ul2.get("isError"))

still = call("getA", {"name": "kb_hyle_get", "arguments": {"topos": A}})
check("S7 pieces_untouched", not still.get("isError"))

# ---- S9: semantic degrade parity ----
se, _ = rpc("tools/call", {"name": "kb_search", "arguments": {"query": "history", "mode": "semantic", "limit": 5}})
setxt = txt(se.get("result", {}))
hy, _ = rpc("tools/call", {"name": "kb_search", "arguments": {"query": "history", "mode": "hybrid", "limit": 5}})
hytxt = txt(hy.get("result", {}))
lx, _ = rpc("tools/call", {"name": "kb_search", "arguments": {"query": "history", "mode": "lexical", "limit": 5}})
lxtxt = txt(lx.get("result", {}))

if DEAD:
    check("S9 semantic_degraded", (not se.get("result", {}).get("isError")) and ":degraded true" in setxt, setxt[:120])
    check("S9 hybrid_degraded", (not hy.get("result", {}).get("isError")) and ":degraded true" in hytxt, hytxt[:120])
    check("S9 lexical_normal", ":degraded" not in lxtxt and len(re.findall('"' + HEX + '"', lxtxt or "")) >= 1)
else:
    check("S9 semantic_works", (not se.get("result", {}).get("isError")) and ":degraded" not in setxt and len(re.findall('"' + HEX + '"', setxt or "")) >= 1, "degraded? %s" % (":degraded" in setxt))
    check("S9 hybrid_works", (not hy.get("result", {}).get("isError")) and len(re.findall('"' + HEX + '"', hytxt or "")) >= 1)
    check("S9 lexical_works", len(re.findall('"' + HEX + '"', lxtxt or "")) >= 1)

passed = sum(1 for c in REP["checks"] if c["pass"])
REP["summary"] = {"total": len(REP["checks"]), "passed": passed}
out = os.path.join(os.path.dirname(__file__), "round4_verify%s.json" % ("_dead" if DEAD else ""))
json.dump(REP, open(out, "w"), indent=2, default=str)
print("ROUND4 %d/%d checks passed" % (passed, len(REP["checks"])))
