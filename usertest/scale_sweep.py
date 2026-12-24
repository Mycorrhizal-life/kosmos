import json, os, re, time, urllib.request, uuid, random

BASE = os.environ.get("KB_URL", "http://localhost:7983/mcp")
BACKEND = os.environ.get("BACKEND", "edn")
TIER = os.environ.get("TIER", "x1")
SAMPLES = int(os.environ.get("SAMPLES", "25"))
SKIP_SEMANTIC = os.environ.get("SKIP_SEMANTIC", "") != ""
ANN_ONLY = os.environ.get("ANN_ONLY", "") != ""
QUERY = os.environ.get("QUERY", "history")
_OP = [0]

REP = {
    "backend": BACKEND, "tier": TIER, "base": BASE, "query": QUERY, "samples_per_op": SAMPLES,
    "universe": {}, "ops": {}, "crawl": {}, "write_one_ms": None,
    "semantic_first": {},
}
RUN = uuid.uuid4().hex[:8]

def rpc(method, params=None, rid=None):
    _OP[0] += 1
    payload = json.dumps({"jsonrpc": "2.0", "id": rid or _OP[0], "method": method, "params": params or {}}).encode()
    req = urllib.request.Request(BASE, data=payload, headers={"Content-Type": "application/json"})
    t0 = time.time()
    with urllib.request.urlopen(req, timeout=300) as r:
        body = r.read().decode()
    return json.loads(body), (time.time() - t0) * 1000.0

def txt(r):
    try: return r["result"]["content"][0]["text"]
    except Exception: return None

HEX = r"[0-9a-f]{64}"
def topoi(s): return re.findall('"(' + HEX + ')"', s or "")
def first_topos(s):
    m = re.search(r':topos "(' + HEX + ')"', s or "")
    if m: return m.group(1)
    m = re.search(r':methexis-topos "(' + HEX + ')"', s or "")
    return m.group(1) if m else None

def child_topos(s):
    m = re.search(r':child "(' + HEX + ')"', s or "")
    return m.group(1) if m else None

def tcall(method, params):
    resp, dt = rpc(method, params, _OP[0])
    err = False
    if method == "tools/call":
        err = bool(resp.get("result", {}).get("isError", False))
    return dt, err, resp

def pctl(xs, p):
    if not xs: return None
    if len(xs) == 1: return round(xs[0], 2)
    k = (len(xs) - 1) * p / 100.0
    f = int(k); c = min(f + 1, len(xs) - 1)
    if f == c: return round(xs[f], 2)
    return round(xs[f] + (xs[c] - xs[f]) * (k - f), 2)

def measure(name, fn, scaling, n=SAMPLES, warmup=3):
    for _ in range(warmup):
        try: fn()
        except Exception: pass
    dts = []; errs = 0
    for _ in range(n):
        try:
            dt, err, _ = fn()
            dts.append(dt)
            errs += 1 if err else 0
        except Exception:
            errs += 1
    dts.sort()
    REP["ops"][name] = {
        "samples": len(dts),
        "p50_ms": pctl(dts, 50), "p95_ms": pctl(dts, 95),
        "mean_ms": round(sum(dts) / max(len(dts), 1), 2),
        "errors": errs, "scaling_class": scaling,
    }

print("=== SCALE SWEEP  backend=%s  tier=%s  samples=%d  query=%s ===" % (BACKEND, TIER, SAMPLES, QUERY))

st, _, stresp = tcall("tools/call", {"name": "kb_stats", "arguments": {}})
sc = stresp.get("result", {}).get("structuredContent")
if isinstance(sc, dict):
    REP["universe"] = {k: sc.get(k) for k in ("topos", "syntagmata", "methexeis", "link-arcs", "authors") if k in sc}
author = None
if isinstance(sc, dict) and isinstance(sc.get("author-sample"), list) and sc["author-sample"]:
    author = sc["author-sample"][0]
if not author:
    m = re.search(r':authors (\d+)', txt(stresp) or "")
    author = "editor-1"
pg, _, pgresp = tcall("tools/call", {"name": "kb_page", "arguments": {"n": 200, "include_payloads": False}})
sample_topoi = topoi(txt(pgresp))[:60]
assert sample_topoi, "no topoi sampled from page"
_, _, mresp = tcall("tools/call", {"name": "kb_transclude", "arguments": {"source": sample_topoi[0]}})
M = first_topos(txt(mresp))
_, _, fresp = tcall("tools/call", {"name": "kb_fork", "arguments": {"parent": sample_topoi[1], "piece": {"kind": "payload", "payload": "sweep fork %s" % RUN, "demiourgos": {"name": "sweep"}}}})
F = child_topos(txt(fresp))
W = min(40, len(sample_topoi))
_, _, wresp = tcall("tools/call", {"name": "kb_compose", "arguments": {"title": "SweepWide %s" % RUN, "demiourgos": "sweep", "refs": sample_topoi[:W]}})
WIDE = first_topos(txt(wresp))

if not ANN_ONLY:
    measure("hyle_get", lambda: tcall("tools/call", {"name": "kb_hyle_get", "arguments": {"topos": random.choice(sample_topoi)}}), "flat")
    measure("links_from", lambda: tcall("tools/call", {"name": "kb_links_from", "arguments": {"topos": random.choice(sample_topoi)}}), "flat")
    measure("links_backlinks", lambda: tcall("tools/call", {"name": "kb_links_backlinks", "arguments": {"topos": random.choice(sample_topoi)}}), "flat")
    measure("by_author", lambda: tcall("tools/call", {"name": "kb_by_author", "arguments": {"name": author, "limit": 20, "offset": 0}}), "O(result set)")
    measure("methexis_resolve", lambda: tcall("tools/call", {"name": "kb_methexis_resolve", "arguments": {"topos": M}}), "flat")
    measure("ekdosis_alternatives", lambda: tcall("tools/call", {"name": "kb_ekdosis_alternatives", "arguments": {"topos": F}}), "flat")
    measure("page_headers_n200", lambda: tcall("tools/call", {"name": "kb_page", "arguments": {"n": 200, "include_payloads": False}}), "flat (windowed)")
    measure("syntagma_render_wide", lambda: tcall("tools/call", {"name": "kb_syntagma_render", "arguments": {"topos": WIDE}}), "O(doc breadth), not universe")
if not SKIP_SEMANTIC:
    if not ANN_ONLY:
        measure("search_lexical", lambda: tcall("tools/call", {"name": "kb_search", "arguments": {"query": QUERY, "mode": "lexical", "limit": 10}}), "O(universe) zetesis rebuild")
    measure("search_semantic", lambda: tcall("tools/call", {"name": "kb_search", "arguments": {"query": QUERY, "mode": "semantic", "limit": 10}}), "O(universe) cosine")
    measure("search_hybrid", lambda: tcall("tools/call", {"name": "kb_search", "arguments": {"query": QUERY, "mode": "hybrid", "limit": 10}}), "O(universe) cosine")
    measure("similar", lambda: tcall("tools/call", {"name": "kb_similar", "arguments": {"topos": sample_topoi[0], "limit": 5}}), "O(universe) cosine")

if not ANN_ONLY:
    t0 = time.time(); n = 0; after = None; pages = 0
    while True:
        args = {"n": 200, "include_payloads": False}
        if after: args["after"] = after
        _, _, cres = tcall("tools/call", {"name": "kb_page", "arguments": args})
        ts = topoi(txt(cres))
        n += len(ts); pages += 1
        if not ts or pages > 100000: break
        after = ts[-1]
    REP["crawl"] = {"pieces": n, "pages": pages, "seconds": round(time.time() - t0, 2), "pieces_per_sec": round(n / max(time.time() - t0, 0.001), 1)}

if not ANN_ONLY:
    try:
        wdt, _, _ = tcall("tools/call", {"name": "kb_admit", "arguments": {"piece": {"kind": "payload", "payload": "scale write probe %s %s" % (TIER, RUN), "demiourgos": {"name": "sweep"}}}})
        REP["write_one_ms"] = round(wdt, 2)
    except Exception:
        REP["write_one_ms"] = None

if not SKIP_SEMANTIC:
    _, _, sresp = tcall("tools/call", {"name": "kb_search", "arguments": {"query": QUERY, "mode": "semantic", "limit": 5}})
    stxt = txt(sresp) or ""
    m = re.search(r':covered (\d+).*:total (\d+)', stxt.replace('\n', ' '))
    REP["semantic_first"] = {"indexing": ":indexing" in stxt, "covered": m.group(1) if m else None, "total": m.group(2) if m else None}

out = os.path.join(os.path.dirname(__file__), ("scale_sweep_ann_%s_%s.json" if ANN_ONLY else "scale_sweep_%s_%s.json") % (BACKEND, TIER))
json.dump(REP, open(out, "w"), indent=2, default=str)
print("universe:", REP["universe"])
if not ANN_ONLY:
    print("crawl: %d pieces in %.2fs (%.1f pps)" % (REP["crawl"]["pieces"], REP["crawl"]["seconds"], REP["crawl"]["pieces_per_sec"]))
    print("write_one_ms:", REP["write_one_ms"])
for name, o in REP["ops"].items():
    print("  %-22s p50=%s p95=%s mean=%s err=%d [%s]" % (name, o["p50_ms"], o["p95_ms"], o["mean_ms"], o["errors"], o["scaling_class"]))
