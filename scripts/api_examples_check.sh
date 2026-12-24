#!/usr/bin/env bash
# Rot gate for docs/API-REFERENCE.md.
#
# Runs every example category against the live code in fresh temporary
# directories, asserts deterministic fixture topoi/exit codes, starts a
# temporary KB_MUX=1 HTTP server for the F2c path, and checks that every
# advertised MCP tool name and CLI verb still appears in the reference.
#
# Usage: scripts/api_examples_check.sh
set -euo pipefail
REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# Put the Clojure CLI on PATH the same way bin/cosmos does.
# shellcheck source=./clojure-path.sh
. "$REPO/scripts/clojure-path.sh"
kb_resolve_clojure
cd "$REPO"
export API_CHECK_REPO="$REPO"
exec python3 - <<'PY'
import json, os, re, shutil, socket, subprocess, sys, tempfile, time, urllib.request, urllib.error

REPO = os.environ["API_CHECK_REPO"]
DOC = os.path.join(REPO, "docs", "API-REFERENCE.md")
failures = []

def check(cond, msg):
    if not cond:
        failures.append(msg)
        print("FAIL:", msg)

def base_env(**extra):
    env = os.environ.copy()
    for k in ("KB_CAS", "KB_WAL", "KB_PERSIST_MODE", "KB_KOINE_EDN", "KB_PRINCIPALS_EDN",
              "KB_CLI_PROFILE", "KB_BACKEND", "KB_ENFILADE"):
        env.pop(k, None)
    env.update({
        "HOME": env.get("HOME", "/tmp"),
        "KB_EMBED_ONNX": "0",
        "KB_EMBED_INTERVAL_MS": "",
        "KOSMOS_REGISTRY": "off",
    })
    env.update({k: str(v) for k, v in extra.items()})
    return env

def run(cmd, env=None, input_text=None, timeout=120):
    p = subprocess.run(cmd, cwd=REPO, env=env, input=input_text,
                       stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                       text=True, timeout=timeout)
    return p.returncode, p.stdout, p.stderr

def cosmos(args, env):
    return run([os.path.join(REPO, "bin", "cosmos"), *args], env=env)

def rpc_line(p, msg):
    p.stdin.write(json.dumps(msg) + "\n")
    p.stdin.flush()
    line = p.stdout.readline()
    if not line:
        raise RuntimeError("MCP server closed stdout; stderr=" + p.stderr.read()[:2000])
    return json.loads(line)

def tool(p, name, args, id=1):
    r = rpc_line(p, {"jsonrpc": "2.0", "id": id, "method": "tools/call",
                     "params": {"name": name, "arguments": args}})
    res = r.get("result", {})
    text = (res.get("content") or [{}])[0].get("text", "")
    return res, text

def topos_from(text, field="topos"):
    m = re.search(r':' + field + r' "([0-9a-f]{64})"', text)
    return m.group(1) if m else None

def init_cosmos(d, env, no_register=True):
    args = ["init", d, "--edn"] + (["--no-register"] if no_register else [])
    code, out, err = cosmos(args, env)
    check(code == 0, f"init exit {code}: {err[:300]}")
    m = re.search(r':key-id "([0-9a-f]{64})"', out)
    check(bool(m), f"init did not print key-id: {out[:300]}")
    return (m.group(1) if m else None), out

def start_mcp(cosmos_path, env_extra=None):
    env = base_env(KB_COSMOS=cosmos_path, KOSMOS_REGISTRY="off", **(env_extra or {}))
    env["KB_PERSIST_MODE"] = "manual"
    p = subprocess.Popen(["clojure", "-M:mcp"], cwd=REPO, env=env,
                         stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                         stderr=subprocess.PIPE, text=True)
    return p, env

def stop_mcp(p):
    try:
        p.stdin.close()
        p.wait(timeout=20)
    except Exception:
        p.kill()

def free_port():
    s = socket.socket()
    s.bind(("127.0.0.1", 0))
    port = s.getsockname()[1]
    s.close()
    return port

def wait_port(port, proc, timeout=40):
    deadline = time.time() + timeout
    while time.time() < deadline:
        if proc.poll() is not None:
            err = proc.stderr.read()
            raise RuntimeError("server exited early: " + err[:2000])
        try:
            s = socket.create_connection(("127.0.0.1", port), timeout=0.5)
            s.close()
            return
        except OSError:
            time.sleep(0.2)
    raise RuntimeError("server did not start on port %d" % port)

# --- fixture and MCP examples ------------------------------------------------
tmp = tempfile.mkdtemp(prefix="api-examples-")
try:
    demo = os.path.join(tmp, "demo")
    env = base_env()
    kid, init_out = init_cosmos(demo, env)
    cosmos_path = os.path.join(demo, "cosmos.edn")

    p, menv = start_mcp(cosmos_path)
    try:
        init = rpc_line(p, {"jsonrpc": "2.0", "id": 0, "method": "initialize",
                            "params": {"protocolVersion": "2025-06-18"}})
        check(init.get("result", {}).get("protocolVersion") == "2025-06-18",
              "initialize protocolVersion mismatch")
        tl = rpc_line(p, {"jsonrpc": "2.0", "id": 99, "method": "tools/list", "params": {}})
        tool_names = [t["name"] for t in tl["result"]["tools"]]
        check(len(tool_names) == 27, f"tools/list count {len(tool_names)} != 27")
        check("kb_span" not in tool_names, "kb_span must not be advertised (retired)")

        _, t1 = tool(p, "kb_admit", {"piece": {
            "kind": "message", "title": "Photosynthesis",
            "payload": "Photosynthesis converts sunlight into chemical energy inside the chloroplasts of green plants.",
            "demiourgos": {"name": "ada/scribe"}}}, 1)
        _, t2 = tool(p, "kb_admit", {"piece": {
            "kind": "message", "title": "Chlorophyll",
            "payload": "Chlorophyll absorbs light and stores energy as sugar.",
            "demiourgos": {"name": "ada/scribe"}}}, 2)
        A = topos_from(t1); B = topos_from(t2)
        check(A == "7a961fc9806eda80a4dbc019e32de24f3544370dcf7d33021f42da196cd164b2", f"admit A topos drifted: {A}")
        check(B == "4ebbec66554aadb1cfa7e691514aef557558fcf194df2b1e9ebf7dbce68b97ea", f"admit B topos drifted: {B}")
        res, t = tool(p, "kb_link", {"from": A, "to": B}, 3)
        check(not res.get("isError"), "kb_link failed")
        _, t = tool(p, "kb_compose", {"title": "Example document", "demiourgos": "ada/scribe",
                                      "refs": [A, B]}, 4)
        C = topos_from(t)
        check(C == "ba009c397fd32b065f2983dfaba9ce569df635bcb726ca8575210bbccc4a837e", f"compose topos drifted: {C}")
        res, t = tool(p, "kb_persist", {}, 5)
        check(not res.get("isError") and ":persisted true" in t, "kb_persist did not persist")
        res, t = tool(p, "kb_search", {"query": "photosynthesis", "mode": "lexical", "limit": 5}, 6)
        check(not res.get("isError") and A in t and "Photosynthesis" in t, "kb_search lexical missing fixture")
        res, t = tool(p, "kb_ask", {"query": "photosynthesis", "mode": "lexical", "limit": 5}, 7)
        check(not res.get("isError") and ":citations" in t and C in t, "kb_ask missing citations/document")
        res, t = tool(p, "kb_lookup", {"by": "syntagma", "title": "Example document", "demiourgos": "ada/scribe"}, 8)
        check(not res.get("isError") and C in t, "kb_lookup syntagma failed")
        res, t = tool(p, "kb_lookup", {"by": "title", "title": "Photosynthesis"}, 9)
        check(not res.get("isError") and A in t, "kb_lookup title failed")
        res, t = tool(p, "kb_lookup", {"by": "text", "contains": "chlorophyll"}, 10)
        check(not res.get("isError") and B in t, "kb_lookup text failed")
        res, t = tool(p, "kb_hyle_get", {"topos": A}, 11)
        check(not res.get("isError") and ":admitted-at" in t, "kb_hyle_get failed")
        res, t = tool(p, "kb_links_from", {"topos": A}, 12)
        check(not res.get("isError") and B in t, "kb_links_from failed")
        res, t = tool(p, "kb_links_backlinks", {"topos": B}, 13)
        check(not res.get("isError") and A in t, "kb_links_backlinks failed")
        res, t = tool(p, "kb_page", {"n": 2}, 14)
        check(not res.get("isError") and A in t, "kb_page failed")
        res, t = tool(p, "kb_syntagma_render", {"topos": C}, 15)
        check(not res.get("isError") and A in t and B in t, "kb_syntagma_render failed")
        res, t = tool(p, "kb_cite", {"topos": C}, 16)
        check(not res.get("isError") and A in t and B in t, "kb_cite failed")
        res, t = tool(p, "kb_by_author", {"name": "ada/scribe"}, 17)
        check(not res.get("isError") and ":total 3" in t, "kb_by_author failed")
        res, t = tool(p, "kb_stats", {}, 18)
        check(not res.get("isError") and ":by-kind" in t, "kb_stats failed")
        res, t = tool(p, "kb_transclude", {"source": A + "@0.13"}, 19)
        M = topos_from(t, "methexis-topos")
        check(not res.get("isError") and M == "dcd7e48f56ea41068873bb0ffd7c66f4f48e1cfcfc2b7190f8f6bb286fb3aa45",
              f"kb_transclude topos drifted: {M}")
        res, t = tool(p, "kb_spans", {"topos": A}, 20)
        check(not res.get("isError") and ":spans" in t and ":off 0" in t, "kb_spans failed")
        res, t = tool(p, "kb_fork", {"parent": A, "piece": {
            "kind": "message", "title": "Photosynthesis (v2)",
            "payload": "Photosynthesis converts sunlight into chemical energy inside chloroplasts.",
            "demiourgos": {"name": "ada/scribe"}}}, 21)
        F = topos_from(t, "child")
        check(not res.get("isError") and F == "adcd2280dcb2b34cca30aea4277929ae13a55b9e4ff40353fc74662285d50907",
              f"kb_fork child topos drifted: {F}")
        res, t = tool(p, "kb_ekdosis_alternatives", {"topos": A}, 22)
        check(not res.get("isError") and F in t, "kb_ekdosis_alternatives failed")
        res, t = tool(p, "kb_ekdosis_lineage", {"topos": A}, 23)
        check(not res.get("isError") and F in t and ":ambiguous false" in t, "kb_ekdosis_lineage failed")
        res, t = tool(p, "kb_share", {"root": A}, 24)
        check(not res.get("isError") and ":entries" in t, "kb_share failed")
        res, t = tool(p, "kb_persist", {}, 25)
        check(not res.get("isError"), "final kb_persist failed")

        # refusal examples
        res, t = tool(p, "kb_hyle_get", {"topos": "0" * 64}, 30)
        check(res.get("isError") and ":not-found" in t, "not-found refusal missing")
        res, t = tool(p, "kb_hyle_get", {"topos": "not-a-topos"}, 31)
        check(res.get("isError") and ":bad-topos" in t, "bad-topos refusal missing")
        res, t = tool(p, "kb_page", {"n": 0}, 32)
        check(res.get("isError") and ":bad-n" in t, "bad-n refusal missing")
        res, t = tool(p, "kb_search", {"query": "x", "limit": 0}, 33)
        check(res.get("isError") and ":bad-limit" in t, "bad-limit refusal missing")
        res, t = tool(p, "kb_nonesuch", {}, 34)
        check(res.get("isError") and "unknown tool: kb_nonesuch" in t, "unknown tool refusal missing")
        res, t = tool(p, "kb_span", {}, 35)
        check(res.get("isError") and ":retired-tool" in t and "kb_transclude" in t, "retired tool refusal missing")
        res, t = tool(p, "kb_link", {"from": A, "to": "1" * 64}, 36)
        check(res.get("isError") and ":missing-hyle" in t, "missing-hyle refusal missing")
        res, t = tool(p, "kb_transclude", {"source": A + "@9999.5"}, 37)
        check(res.get("isError") and ":bad-span" in t, "bad-span refusal missing")
        res, t = tool(p, "kb_resolve", {"ref": "kosmos:" + "0" * 64 + ":" + A}, 38)
        check(res.get("isError") and ":unresolved-global-ref" in t, "unresolved-global-ref refusal missing")
    finally:
        stop_mcp(p)

    # --- CLI examples ---------------------------------------------------------
    cen = base_env()
    code, out, err = cosmos(["verify", "--cosmos", cosmos_path], cen)
    check(code == 0 and "OK — 5 piece(s) verified" in out, f"CLI verify drifted: exit={code} out={out[:200]} err={err[:200]}")
    code, out, err = cosmos(["generation", "--cosmos", cosmos_path, "--edn"], cen)
    check(code == 0 and ":generation" in out, "CLI generation failed")
    code, out, err = cosmos(["page", "--cosmos", cosmos_path, "--n", "2", "--edn"], cen)
    check(code == 0 and A in out, "CLI page failed")
    code, out, err = cosmos(["get", A, "--cosmos", cosmos_path, "--edn"], cen)
    check(code == 0 and ":admitted-at" in out, "CLI get failed")
    code, out, err = cosmos(["search", "photosynthesis", "--cosmos", cosmos_path, "--edn"], cen)
    check(code == 0 and ":leg :lexical" in out and A in out, "CLI search failed")
    code, out, err = cosmos(["ask", "photosynthesis", "--mode", "lexical", "--cosmos", cosmos_path, "--edn"], cen)
    check(code == 0 and ":citations" in out and C in out, "CLI ask failed")
    code, out, err = cosmos(["cite", C, "--cosmos", cosmos_path, "--edn"], cen)
    check(code == 0 and A in out and B in out, "CLI cite failed")
    code, out, err = cosmos(["render", C, "--cosmos", cosmos_path, "--edn"], cen)
    check(code == 0 and A in out and B in out, "CLI render failed")
    theke_out = os.path.join(tmp, "case.theke.edn")
    code, out, err = cosmos(["theke", "export", "--cosmos", cosmos_path, "--root", A,
                             "--closure", "1", "--out", theke_out, "--edn"], cen)
    check(code == 0 and os.path.exists(theke_out) and ":theka" in out,
          f"CLI theke export failed: exit={code} err={err[:200]}")
    code, out, err = cosmos(["theke", "show", "--in", theke_out, "--edn"], cen)
    check(code == 0 and ":ok? true" in out, f"CLI theke show failed: exit={code} err={err[:200]}")
    code, out, err = cosmos(["theke", "diff", "--cosmos", cosmos_path, "--in", theke_out, "--json"], cen)
    check(code == 0 and '"same"' in out and '"new"' in out, f"CLI theke diff failed: exit={code}")
    code, out, err = cosmos(["theke", "admit", "--cosmos", cosmos_path, "--in", theke_out,
                             "--dry-run", "--edn"], cen)
    check(code == 0 and ":same" in out, f"CLI theke admit dry-run failed: exit={code} err={err[:200]}")

    # error codes
    code, out, err = cosmos(["get", "0" * 64, "--cosmos", cosmos_path, "--edn"], cen)
    check(code == 1 and ":not-found" in out, f"CLI missing-topos exit {code} != 1/not-found")
    code, out, err = cosmos(["stats", "--badflag", "--cosmos", cosmos_path], cen)
    check(code == 2 and "bad-flag" in err, f"CLI bad-flag exit {code} != 2")
    missing = os.path.join(tmp, "missing.edn")
    code, out, err = cosmos(["verify", "--cosmos", missing], cen)
    check(code == 4 and "no-store-at-path" in err, f"CLI verify absent exit {code} != 4")
    code, out, err = cosmos(["stats", "--cosmos", missing, "--edn"], cen)
    check(code == 0 and "NOTE: no store at" in err, f"CLI stats absent exit {code} != 0/NOTE")
    regfile = os.path.join(tmp, "reg.edn")
    open(regfile, "w").write("{}")
    code, out, err = cosmos(["registry", "list", "--edn"], base_env(KOSMOS_REGISTRY=regfile))
    check(code == 0 and out.strip() == "{}", f"CLI registry list drifted: {code} {out!r}")

    # --- F2c HTTP mux + resolve ----------------------------------------------
    src = os.path.join(tmp, "source"); tgt = os.path.join(tmp, "target")
    src_kid, _ = init_cosmos(src, env)
    tgt_kid, _ = init_cosmos(tgt, env)
    src_store = os.path.join(src, "cosmos.edn")
    tgt_store = os.path.join(tgt, "cosmos.edn")
    p, _ = start_mcp(src_store)
    try:
        tool(p, "kb_admit", {"piece": {
            "kind": "message", "title": "Remote note",
            "payload": "A remote note served over HTTP.",
            "demiourgos": {"name": "ada/scribe"}}}, 1)
        remote_top = "dd773752125bdfcafaa59e0a365a686208c5b70596d756bfa88bdb2ee08fab37"
        res, t = tool(p, "kb_hyle_get", {"topos": remote_top}, 2)
        check(not res.get("isError") and "Remote note" in t, "source piece not admitted")
        tool(p, "kb_persist", {}, 3)
    finally:
        stop_mcp(p)

    mux_reg = os.path.join(tmp, "mux-registry.edn")
    open(mux_reg, "w").write(
        '{"%s" {:path "%s" :policy :allow-all :trust :link :name "source" :initialized "2026-12-23T00:00:00Z"}}\n' % (src_kid, src_store))
    port = free_port()
    senv = base_env(KB_MUX="1", KOSMOS_REGISTRY=mux_reg, KB_HTTP_PORT=str(port),
                    KB_HTTP_HOST="127.0.0.1")
    log = open(os.path.join(tmp, "mux.log"), "w+")
    server = subprocess.Popen(["clojure", "-M", "-m", "knowledgebase.transport.http"],
                              cwd=REPO, env=senv, stdout=log, stderr=subprocess.STDOUT)
    try:
        wait_port(port, server)
        url = f"http://127.0.0.1:{port}/kid/{src_kid}/mcp"
        body = json.dumps({"jsonrpc": "2.0", "id": 1, "method": "tools/call",
                           "params": {"name": "kb_hyle_get", "arguments": {"topos": remote_top}}}).encode()
        req = urllib.request.Request(url, data=body, method="POST",
                                     headers={"Content-Type": "application/json",
                                              "Accept": "application/json"})
        with urllib.request.urlopen(req, timeout=15) as r:
            resp = json.loads(r.read().decode())
            status = r.status
        check(status == 200 and not resp.get("result", {}).get("isError"), "mux HTTP call failed")
        check("Remote note" in json.dumps(resp), "mux HTTP response missing remote piece")

        # unsupported protocol version -> 400
        req2 = urllib.request.Request(url, data=body, method="POST",
                                      headers={"Content-Type": "application/json",
                                               "Accept": "application/json",
                                               "MCP-Protocol-Version": "1999-01-01"})
        try:
            urllib.request.urlopen(req2, timeout=15)
            code2 = 200
        except urllib.error.HTTPError as e:
            code2 = e.code
        check(code2 == 400, f"unsupported MCP-Protocol-Version returned {code2}, expected 400")

        koine_env = base_env(KB_KOINE_EDN='{"%s" {:url "%s" :policy :allow-all :trust :link}}' % (src_kid, url))
        ref = f"kosmos:{src_kid}:{remote_top}"
        code, out, err = cosmos(["resolve", ref, "--cosmos", tgt_store, "--edn"], koine_env)
        check(code == 0 and ":mode :report-only" in out and remote_top in out and ":policy :allow-all" in out,
              f"F2c resolve report-only failed: exit={code} err={err[:300]}")
        code, out, err = cosmos(["resolve", ref, "--materialize", "--cosmos", tgt_store, "--edn"], koine_env)
        check(code == 0 and ":mode :materialize" in out and ":admitted 1" in out and ":persisted true" in out,
              f"F2c materialize failed: exit={code} out={out[-300:]} err={err[:300]}")
        code, out, err = cosmos(["verify", "--cosmos", tgt_store], koine_env)
        check(code == 0 and "OK — 1 piece(s) verified" in out, f"F2c target verify failed: {out[:200]} {err[:200]}")
    finally:
        server.terminate()
        try:
            server.wait(timeout=10)
        except Exception:
            server.kill()
        log.close()

    # --- documentation rot checks --------------------------------------------
    doc = open(DOC, encoding="utf-8").read()
    for n in tool_names:
        check(n in doc, f"tool {n} missing from API-REFERENCE.md")
    for verb in ["verify", "stats", "generation", "config", "get", "page", "cite", "render", "ingest", "ingest-dir",
                 "theke", "resolve", "init", "registry", "search", "ask", "persist", "serve"]:
        check(verb in doc, f"CLI verb {verb} missing from API-REFERENCE.md")
    for needle in [A, B, C, "dcd7e48f56ea41068873bb0ffd7c66f4f48e1cfcfc2b7190f8f6bb286fb3aa45",
                   "adcd2280dcb2b34cca30aea4277929ae13a55b9e4ff40353fc74662285d50907",
                   ":bad-topos", ":not-found", ":bad-n", ":bad-limit", ":retired-tool",
                   ":missing-hyle", ":bad-span", ":unresolved-global-ref",
                   "KB_MUX=1", "/kid/<key-id>/mcp", "CosmosHandler",
                   ":links-fwd", ":links-back", ":by-author", ":admitted", ":spans",
                   "scripts/api_examples_check.sh"]:
        check(needle in doc, f"expected reference text missing: {needle!r}")
finally:
    shutil.rmtree(tmp, ignore_errors=True)

if failures:
    print("\nAPI EXAMPLES CHECK FAILED (%d):" % len(failures))
    for f in failures:
        print(" -", f)
    sys.exit(1)
print("API EXAMPLES CHECK OK — MCP 27 tools, CLI examples/exit codes, F2c mux+resolve+materialize, store checks, doc rot gate")
PY
