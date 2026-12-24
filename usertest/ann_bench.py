#!/usr/bin/env python3
"""ANN vs regular-cosine A/B benchmark over the MCP HTTP surface.

Measures p50/p95/mean latency for kb_similar, kb_search(semantic), and
kb_search(hybrid) against a running server. A warmup call (excluded from
timing) lets the ANN server build its HNSW graph before measurement.

Usage:
  python3 usertest/ann_bench.py BASE_URL SAMPLES
  e.g. python3 usertest/ann_bench.py http://localhost:7991 20
"""
import json, sys, time, requests, statistics

BASE = sys.argv[1] if len(sys.argv) > 1 else "http://localhost:7991"
SAMPLES = int(sys.argv[2]) if len(sys.argv) > 2 else 20
MCP = BASE + "/mcp"
HEADERS = {"Content-Type": "application/json"}

def rpc(method, name, args, _id=1):
    body = {"jsonrpc": "2.0", "id": _id, "method": method,
            "params": {"name": name, "arguments": args}}
    r = requests.post(MCP, json=body, headers=HEADERS, timeout=600)
    r.raise_for_status()
    return r.json()

def timing(name, args, samples, warmup=1):
    # warmup (build ANN graph / fill cache) -- excluded from stats
    wdts = []
    for _ in range(warmup):
        t0 = time.perf_counter()
        rpc("tools/call", name, args)
        wdts.append((time.perf_counter() - t0) * 1000.0)
    print("  [warmup %s: %d call(s), %.1f ms total -- one-time build+persist]"
          % (name, warmup, sum(wdts)), file=sys.stderr)
    dts = []
    for _ in range(samples):
        t0 = time.perf_counter()
        rpc("tools/call", name, args)
        dts.append((time.perf_counter() - t0) * 1000.0)
    dts.sort()
    return {
        "samples": samples,
        "p50_ms": round(statistics.median(dts), 1),
        "p95_ms": round(dts[min(len(dts)-1, int(len(dts)*0.95))], 1),
        "mean_ms": round(statistics.mean(dts), 1),
        "min_ms": round(min(dts), 1),
        "max_ms": round(max(dts), 1),
    }

# --- vector-covered topos for kb_similar -----------------------------------
# Pass a guaranteed-covered topos (key in the warm sidecar) as argv[3]; the
# fragile kb_page/eval discovery below is only a fallback.
similar_topos = sys.argv[3] if len(sys.argv) > 3 else None
if not similar_topos:
    topos = []
    page = rpc("tools/call", "kb_page", {"n": 200, "include_payloads": False})
    try:
        txt = page["result"]["content"][0]["text"]
        data = eval(txt)
        if isinstance(data, list):
            topos = [h.get("topos") for h in data if isinstance(h, dict) and h.get("topos")]
        elif isinstance(data, dict):
            topos = [h.get("topos") for h in data.get("hyle", data.get("result", []))
                     if isinstance(h, dict) and h.get("topos")]
    except Exception as e:
        print("page parse warn:", e, file=sys.stderr)
    for tp in topos[:60]:
        res = rpc("tools/call", "kb_similar", {"topos": tp, "limit": 5})
        txt = res.get("result", {}).get("content", [{}])[0].get("text", "")
        if "not-embeddable" not in txt and ":error" not in txt:
            similar_topos = tp
            break

print("similar topos:", similar_topos)
out = {}
if similar_topos:
    out["similar"] = timing("kb_similar", {"topos": similar_topos, "limit": 10}, SAMPLES)
else:
    print("WARN: no vector-covered topos found for kb_similar", file=sys.stderr)

out["search_semantic"] = timing("kb_search",
    {"mode": "semantic", "query": "quantum computing and knowledge representation", "limit": 10}, SAMPLES)
out["search_hybrid"] = timing("kb_search",
    {"mode": "hybrid", "query": "transclusion and versioning in hypertext", "limit": 10}, SAMPLES)

print(json.dumps({"base": BASE, "samples": SAMPLES, "ops": out}, indent=2))
