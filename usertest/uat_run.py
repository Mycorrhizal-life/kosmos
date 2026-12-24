#!/usr/bin/env python3
"""
UAT driver for KnowledgeBase MCP, following docs/UAT_RUNBOOK.md.

Boots the streamable-HTTP MCP server on a fixture cosmos (or copies), drives
the scenario matrix A/E/G (read), B (R2 warmth), C (R3 embedder), D (R4 WAL),
H (enfilade/vecstore), I (ANN engagement), J (spans) and K (editions, drift
and adoption) via JSON-RPC, and records expected-vs-actual for every check.
Findings are emitted as a structured report; the narrative goes to
usertest/SUGGESTIONS.md.

Fixture topoi are content-derived: read them from <cosmos>.topoi.edn (written by
scripts/uat_seed.clj) — never hardcode a digest. Re-seed before a fixture run:
  clojure -J-Xmx2g -M -e '(load-file "scripts/uat_seed.clj")'

Usage:
  python3 usertest/uat_run.py                 # full matrix
  python3 usertest/uat_run.py -s C -s I       # only scenarios C and I
  KB_UAT_REPO=/tmp/kb-uat-989f2b3 python3 usertest/uat_run.py -s L -s M -s N -s Z

Only usertest/ is touched. The live production cosmos is never referenced.
KB_UAT_REPO names the working tree the SERVER UNDER TEST runs from (a pinned
`git worktree`, so the measurement describes one revision); unset = the current
directory. The koine scenarios (L/M/N) need their own fixture:
  clojure -J-Xmx2g -M -e '(load-file "usertest/prep_koine.clj")'
"""
import argparse, json, os, re, time, subprocess, sys, shutil, urllib.request

COSMOS = os.environ.get("KB_COSMOS", "/tmp/kb-uat/cosmos.edn")
CLJ = os.environ.get("CLJ", "clojure")
HEX = r"[0-9a-f]{64}"
PORT = int(os.environ.get("KB_UAT_PORT", "8080"))
OLLAMA = os.environ.get("KB_OLLAMA_URL", "http://localhost:11434")
DEAD = "http://127.0.0.1:9/dead"

# ---------------------------------------------------------------- fixture addresses
# The fixture is CONTENT-ADDRESSED, so its topoi are DERIVED by the seeder and
# written to <cosmos>.topoi.edn (scripts/uat_seed.clj). Read them from there —
# never hardcode a digest that the recipe change can silently invalidate.
TOPOS_EDN = COSMOS + ".topoi.edn"

def load_fixture_topos():
    fx = {}
    try:
        with open(TOPOS_EDN) as f:
            for k, v in re.findall(r':([A-Za-z0-9_.-]+)\s+"(' + HEX + r')"', f.read()):
                fx[k] = v
    except OSError:
        pass
    return fx

FX = load_fixture_topos()

def fxaddr(label):
    """The derived topos of a seeded fixture piece (or a hard stop)."""
    if label not in FX:
        raise SystemExit(
            f"fixture address {label!r} missing from {TOPOS_EDN} — re-seed first:\n"
            f"  clojure -J-Xmx2g -M -e '(load-file \"scripts/uat_seed.clj\")'")
    return FX[label]

RESULTS = []

def rec(scn, check, expected, actual, status, note=""):
    RESULTS.append({"scn": scn, "check": check, "expected": expected,
                    "actual": actual, "status": status, "note": note})
    print(f"[{status}] {scn}/{check}: exp={expected!r} act={actual!r} {note}")

# ---------------------------------------------------------------- transport
def rpc(port, method, params=None, rid=1, timeout=300):
    payload = json.dumps({"jsonrpc": "2.0", "id": rid, "method": method,
                          "params": params or {}}).encode()
    req = urllib.request.Request(f"http://localhost:{port}/mcp", data=payload,
                                 headers={"Content-Type": "application/json"})
    t0 = time.time()
    with urllib.request.urlopen(req, timeout=timeout) as r:
        body = r.read().decode()
    return json.loads(body), (time.time() - t0) * 1000.0

def txt(r):
    try:
        return r["result"]["content"][0]["text"]
    except Exception:
        return None

def is_err(r):
    return bool((r.get("result") or {}).get("isError", False))

def call(port, name, args, rid=1, timeout=300):
    r, dt = rpc(port, "tools/call", {"name": name, "arguments": args}, rid, timeout)
    return r, dt, is_err(r)

# ---------------------------------------------------------------- server mgmt
def boot(extra_env=None, cosmos=None, port=PORT, stderr_path=None, timeout=90):
    env = clj_env()
    env["KB_COSMOS"] = cosmos or COSMOS
    env["KB_HTTP_PORT"] = str(port)
    if extra_env:
        env.update(extra_env)
    cmd = [CLJ, "-J-Xmx2g", "-M", "-e",
           '(require (quote [knowledgebase.transport.http :as h])) (h/-main)']
    stderr = open(stderr_path, "w") if stderr_path else subprocess.DEVNULL
    p = subprocess.Popen(cmd, env=env, cwd=REPO, stdout=subprocess.DEVNULL, stderr=stderr)
    for _ in range(timeout):
        try:
            rpc(port, "tools/list", {}, 0, 2)
            return p
        except Exception:
            if p.poll() is not None:
                raise RuntimeError(f"server died (exit {p.returncode})")
            time.sleep(1)
    raise RuntimeError("server not ready")

def kill(p):
    if p.poll() is None:
        p.terminate()
        try:
            p.wait(timeout=15)
        except Exception:
            p.kill()

# ---------------------------------------------------------------- helpers
def stats(port):
    r, dt, e = call(port, "kb_stats", {})
    sc = (r.get("result") or {}).get("structuredContent")
    return sc, txt(r), dt, e

def admit(port, text, author="uat-tester", kind="payload"):
    r, dt, e = call(port, "kb_admit",
                    {"piece": {"kind": kind, "payload": text,
                               "demiourgos": {"name": author}}},
                    timeout=120)
    return r, dt, e

def search(port, q, mode):
    r, dt, e = call(port, "kb_search", {"query": q, "mode": mode, "limit": 10},
                    timeout=240)
    return r, dt, e

def lookup(port, by, **kw):
    args = {"by": by}
    args.update(kw)
    r, dt, e = call(port, "kb_lookup", args)
    return r, dt, e

def cite(port, topos):
    r, dt, e = call(port, "kb_cite", {"topos": topos})
    return r, dt, e

# ============================================================ SCENARIO A
def scenario_A(port):
    r, dt = rpc(port, "tools/list", {})
    tools = (r.get("result") or {}).get("tools", [])
    names = [t["name"] for t in tools]
    n = len(tools)
    rec("A", "tools/list count", "28 (per MCP.md:1 — grants added no tool, kb_ask made it 28)",
        n, "PASS" if n == 28 else "FAIL", f"actual {n}")
    # every inputSchema has 'required'
    miss_req = [t["name"] for t in tools
                if "required" not in (t.get("inputSchema") or {})]
    rec("A", "every inputSchema has 'required'", "0 missing", len(miss_req),
        "PASS" if not miss_req else "INFO", f"missing={miss_req}")
    # writes advertise defer/if-match
    write_names = {"kb_admit", "kb_link", "kb_compose", "kb_fork",
                   "kb_adopt_latest", "kb_unlink", "kb_transclude", "kb_share"}
    writes = [t for t in tools if t["name"] in write_names]
    no_defer = [t["name"] for t in writes
                if "defer" not in ((t.get("inputSchema") or {}).get("properties") or {})]
    no_ifmatch = [t["name"] for t in writes
                  if "if-match" not in ((t.get("inputSchema") or {}).get("properties") or {})]
    rec("A", "writes advertise defer", "0 missing", len(no_defer),
        "PASS" if not no_defer else "FAIL", f"missing={no_defer}")
    rec("A", "writes advertise if-match", "0 missing", len(no_ifmatch),
        "PASS" if not no_ifmatch else "FAIL", f"missing={no_ifmatch}")
    # kb_stats on fixture
    sc, text, sdt, se = stats(port)
    if isinstance(sc, dict):
        topoi = sc.get("topos")
        authors = sc.get("authors")
        syn = sc.get("syntagmata")
        met = sc.get("methexeis")
        arcs = sc.get("link-arcs")
        ver = sc.get("version")
        rec("A", "kb_stats hyle (=topos count)", "8 (per runbook §3-A)", topoi,
            "PASS" if topoi == 8 else "FAIL", "seeder yields 8 (5 payload+fork+methexis+syntagma)")
        rec("A", "kb_stats authors", 2, authors, "PASS" if authors == 2 else "FAIL")
        rec("A", "kb_stats link-arcs", 3, arcs, "PASS" if arcs == 3 else "FAIL")
        rec("A", "kb_stats syntagmata", 1, syn, "PASS" if syn == 1 else "FAIL")
        rec("A", "kb_stats methexeis", 1, met, "PASS" if met == 1 else "FAIL")
        rec("A", "kb_stats version", 0, ver, "PASS" if ver == 0 else "FAIL")
    else:
        rec("A", "kb_stats structuredContent", "dict", type(sc).__name__, "FAIL",
            f"text={text[:120]!r}")

# ============================================================ SCENARIO E
def scenario_E(port):
    # R5 deterministic name binding
    syn = fxaddr("syntagma")
    p1 = fxaddr("uat-p1")
    r, dt, e = lookup(port, "syntagma", title="UAT Anthology", demiourgos="ada")
    t = txt(r)
    m = re.search(r':topos "(' + HEX + ')"', t or "")
    anth = m.group(1) if m else None
    rec("E", "lookup syntagma UAT Anthology/ada", f"topos {syn[:8]}…",
        (anth or "")[:8] + "…" if anth else None,
        "PASS" if anth == syn else "FAIL",
        f"topos={anth}")
    # text 'cern' -> Concern Note only
    r, dt, e = lookup(port, "text", contains="cern")
    tt = txt(r)
    topos_hits = re.findall('"(' + HEX + ')"', tt or "")
    rec("E", "lookup text 'cern' -> exactly 1 (Concern Note)", 1, len(topos_hits),
        "PASS" if len(topos_hits) == 1 else "FAIL",
        f"hits={len(topos_hits)}; excluded Concerned Fragment? {len(topos_hits)==1}")
    # text 'concern' -> Concern Note only (Concerned Fragment excluded by boundary)
    r, dt, e = lookup(port, "text", contains="concern")
    tt = txt(r)
    hits = re.findall('"(' + HEX + ')"', tt or "")
    rec("E", "lookup text 'concern' -> Concern Note only (1)", 1, len(hits),
        "PASS" if len(hits) == 1 else "FAIL",
        "boundary rule: 'concerned' must not match 'concern'")
    # text 'chained' -> empty
    r, dt, e = lookup(port, "text", contains="chained")
    tt = txt(r)
    hits = re.findall('"(' + HEX + ')"', tt or "")
    rec("E", "lookup text 'chained' -> empty", 0, len(hits),
        "PASS" if len(hits) == 0 else "FAIL", "coverage gaps stay honest")
    # kb_cite on anthology -> 2 rows; methexis row :origin=uat-p1, :demiourgos bob
    if anth:
        r, dt, e = cite(port, anth)
        sc = (r.get("result") or {}).get("structuredContent")
        text = txt(r)
        # count manifest rows
        nrows = text.count("position") if text else 0
        rec("E", "kb_cite anthology -> 2 ordered rows", 2, nrows,
            "PASS" if nrows == 2 else "FAIL", f"structuredContent? {sc is not None}")
        # find methexis row origin == uat-p1 and demiourgos bob
        m_origin = re.search(r':origin "(' + HEX + ')"', text or "")
        m_bob = ':demiourgos "bob"' in (text or "")
        rec("E", "kb_cite methexis row :origin = uat-p1",
            f"{p1[:8]}…", (m_origin.group(1)[:8] + "…") if m_origin else None,
            "PASS" if (m_origin and m_origin.group(1) == p1) else "FAIL")
        rec("E", "kb_cite methexis row :demiourgos bob", True, m_bob,
            "PASS" if m_bob else "FAIL")
    # kb_cite on a plain payload topos -> 1 entry
    r, dt, e = lookup(port, "text", contains="Transclusion")  # uat-p0
    tt = txt(r)
    m = re.search(r':topos "(' + HEX + ')"', tt or "")
    p0 = m.group(1) if m else None
    if p0:
        r, dt, e = cite(port, p0)
        text = txt(r)
        nrows = text.count("position") if text else 0
        rec("E", "kb_cite plain payload -> 1 entry", 1, nrows,
            "PASS" if nrows == 1 else "FAIL")
    # structuredContent mirrors manifest
    r, dt, e = cite(port, anth or "x")
    sc = (r.get("result") or {}).get("structuredContent")
    rec("E", "kb_cite structuredContent present", True, sc is not None,
        "PASS" if sc is not None else "FAIL")

# ============================================================ SCENARIO G
def scenario_G(port):
    # unknown/malformed topos -> structured isError, no exception leak
    r, dt, e = call(port, "kb_hyle_get", {"topos": None})
    rec("G", "kb_hyle_get {topos:null} -> isError (no exception)", True, e,
        "PASS" if e else "FAIL", f"isError={e}")
    r, dt, e = call(port, "kb_methexis_resolve", {"topos": "zzz-not-hex"})
    rec("G", "kb_methexis_resolve {topos:bad} -> isError", True, e,
        "PASS" if e else "FAIL")
    r, dt, e = call(port, "kb_search", {"query": "x", "mode": "bogus"})
    rec("G", "kb_search {mode:bogus} -> isError", True, e,
        "PASS" if e else "FAIL")
    # dangling kb_link refused
    r, dt, e = call(port, "kb_link",
                   {"from": "ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff",
                    "to": "eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee"})
    rec("G", "kb_link dangling -> isError", True, e,
        "PASS" if e else "FAIL", "dangling bond refused")
    # if-match stale -> conflict
    r, dt, e = call(port, "kb_stats", {})
    sc = (r.get("result") or {}).get("structuredContent") or {}
    ver = sc.get("version", 0)
    r, dt, e = call(port, "kb_admit",
                   {"piece": {"kind": "payload", "payload": "conflict-probe",
                              "demiourgos": {"name": "uat"}},
                    "if-match": 99999})
    text = txt(r)
    conflict = ":conflict" in (text or "") or (is_err(r) and "conflict" in (text or "").lower())
    rec("G", "kb_admit stale if-match -> conflict", True, conflict,
        "PASS" if conflict else "FAIL",
        f"expected={ver}; sent=99999; isError={e}")
    # empty cosmos answers honest
    empty = "/tmp/kb-uat/empty.edn"
    if not os.path.exists(empty):
        subprocess.run(
            [CLJ, "-M", "-e",
             '(require (quote [knowledgebase.cosmos :as cosmos])) (spit "/tmp/kb-uat/empty.edn" (pr-str cosmos/empty-cosmos))'],
            env={**os.environ, "PATH": os.path.expanduser("~/tools/clojure/bin") + ":" + os.environ.get("PATH", "")},
            check=True)
    p = boot(cosmos=empty, port=PORT + 50)
    try:
        r, dt, e = call(PORT + 50, "kb_stats", {})
        sc = (r.get("result") or {}).get("structuredContent") or {}
        rec("G", "empty cosmos kb_stats hyle=0", 0, sc.get("topos"),
            "PASS" if sc.get("topos") == 0 else "FAIL")
        r, dt, e = call(PORT + 50, "kb_search", {"query": "x", "mode": "lexical"})
        rec("G", "empty cosmos search -> honest (no error)", False, e,
            "PASS" if not e else "FAIL", f"isError={e}")
        r, dt, e = call(PORT + 50, "kb_page", {"n": 10})
        rec("G", "empty cosmos kb_page -> honest", False, e,
            "PASS" if not e else "FAIL")
    finally:
        kill(p)

# ============================================================ SCENARIO B
def scenario_B():
    # R2 restart warmth (lexical). Uses pristine fixture; persists sidecar.
    # Wipe any derived artifacts so the first boot exercises a fresh index build
    # and the second boot exercises loading a persisted index.
    sidecar = COSMOS + ".noema.edn"
    wal = COSMOS + ".wal.edn"
    enfilade = COSMOS + ".enfilade"
    for f in (sidecar, wal):
        if os.path.exists(f):
            os.remove(f)
    if os.path.isdir(enfilade):
        shutil.rmtree(enfilade)
    p = boot(port=PORT + 10)
    try:
        r1, t1, e1 = search(PORT + 10, "transclusion", "lexical")
        topoi1 = sorted(re.findall('"(' + HEX + ')"', txt(r1) or ""))
        # persist sidecar (should carry :zetesis)
        call(PORT + 10, "kb_persist", {})
    finally:
        kill(p)
    # inspect sidecar for :zetesis
    has_z = os.path.exists(sidecar) and (":zetesis" in open(sidecar).read()
                                         if os.path.getsize(sidecar) < 5_000_000 else True)
    rec("B", "kb_persist -> sidecar carries :zetesis", True, has_z,
        "PASS" if has_z else "INFO", f"sidecar={sidecar}")
    # restart, same cosmos
    p = boot(port=PORT + 11)
    try:
        r2, t2, e2 = search(PORT + 11, "transclusion", "lexical")
        topoi2 = sorted(re.findall('"(' + HEX + ')"', txt(r2) or ""))
    finally:
        kill(p)
    rec("B", "restart: identical topoi to call #1", topoi1, topoi2,
        "PASS" if topoi1 == topoi2 else "FAIL",
        f"t1={t1:.1f}ms t2={t2:.1f}ms (warmth unobservable at 8-hyle scale)")
    rec("B", "restart: no rebuild regression (t2<=t1*3)", True, t2 <= t1 * 3 + 5,
        "PASS" if t2 <= t1 * 3 + 5 else "FAIL",
        f"t1={t1:.1f}ms t2={t2:.1f}ms")

# ============================================================ SCENARIO C
def scenario_C():
    # R3 background embedder + the degrade path. Write copy so admits don't touch
    # the fixture. Since 9aa5ad8 the BUNDLED in-process backend is the DEFAULT, so
    # a dead Ollama endpoint is NOT an outage any more: the degrade path still
    # exists but must now be reached by OPTING OUT of the bundled default
    # (KB_EMBED_ONNX=0), which is what C3b exercises.
    work = "/tmp/kb-uat/c_embed.edn"
    shutil.copy(COSMOS, work)
    bk = backend()
    rec("C", "the embedding backend a plain boot resolves", "bundled | ollama | None",
        bk, "PASS" if bk else "FAIL",
        "bundled = KB_EMBED_ONNX_MODEL_DIR or the provisioned ~/.cache/kb-embed-models")
    # --- C1+C2: the background embedder fills vectors, no Ollama needed -------
    p = boot({"KB_EMBED_INTERVAL_MS": "1000"}, cosmos=work, port=PORT + 20)
    try:
        for i in range(10):
            admit(PORT + 20, f"R3 probe note number {i} about transclusion and enfilades",
                  author=f"r3-{i}")
        time.sleep(6)  # ~5-6 embed cycles
        sc, text, dt, e = stats(PORT + 20)
        covered = (sc or {}).get("vectors-covered")
        rec("C", "R3 vectors-covered climbs (the resolved backend fills it)",
            ">0", covered, "PASS" if (covered or 0) > 0 else "FAIL",
            "10 pieces fit one cycle; ~250/cycle is only observable at scale")
        r, dt, e = call(PORT + 20, "kb_stats", {})
        rec("C", "server answers reads during the background embed", False, e,
            "PASS" if not e else "FAIL")
    finally:
        kill(p)
    # --- C3a: bundled default + DEAD Ollama -> NOT an outage ------------------
    if bk == "bundled":
        p = boot({"KB_OLLAMA_URL": DEAD}, cosmos=work, port=PORT + 21)
        try:
            r, dt, e = search(PORT + 21, "transclusion", "semantic")
            text = txt(r) or ""
            hits = len(re.findall('"(' + HEX + ')"', text))
            deg = degraded_flag(r)
            rec("C", "bundled default + DEAD Ollama: semantic RUNS in-process",
                {"degraded": False, "hits>0": True},
                {"degraded": deg, "hits": hits},
                "PASS" if (not e and not deg and hits > 0) else "FAIL",
                "the bundled backend needs no endpoint: a dead Ollama is not an outage")
        finally:
            kill(p)
    else:
        rec("C", "bundled default + DEAD Ollama: semantic RUNS in-process",
            "bundled backend present", "SKIP", "SKIP", f"backend={bk}")
    # --- C3b: OPT OUT of the bundled default + DEAD Ollama -> degrades ---------
    if bk:
        p = boot({"KB_EMBED_INTERVAL_MS": "1000", "KB_OLLAMA_URL": DEAD,
                  "KB_EMBED_ONNX": "0"}, cosmos=work, port=PORT + 22)
        try:
            admit(PORT + 22, "degrade probe note", author="deg")
            time.sleep(2)
            r, dt, e = search(PORT + 22, "transclusion", "semantic")
            text = txt(r) or ""
            degraded = ":degraded true" in text
            rec("C", "KB_EMBED_ONNX=0 + dead Ollama -> :degraded true", True, degraded,
                "PASS" if degraded else "FAIL",
                "the flag is the contract: usable lexical hits, never a crash")
            r, dt, e = call(PORT + 22, "kb_stats", {})
            rec("C", "server keeps answering with the backend dead", False, e,
                "PASS" if not e else "FAIL")
        finally:
            kill(p)
    else:
        rec("C", "KB_EMBED_ONNX=0 + dead Ollama -> :degraded true",
            "a backend to opt out of", "SKIP", "SKIP", "no backend on this host")
    if os.path.exists(work):
        os.remove(work)

# ============================================================ SCENARIO D
def scenario_D():
    # R4 WAL durability. Use a copy so fixture stays pristine.
    work = "/tmp/kb-uat/wal.edn"
    shutil.copy(COSMOS, work)
    wal = work + ".wal.edn"
    if os.path.exists(wal):
        os.remove(wal)
    p = boot({"KB_WAL": "1", "KB_PERSIST_MODE": "manual"}, cosmos=work,
             port=PORT + 30, stderr_path="/tmp/kb-uat/wal_srv.log")
    try:
        persisted_flags = []
        for i in range(3):
            r, dt, e = admit(PORT + 30, f"WAL probe {i}", author=f"wal-{i}")
            text = txt(r)
            pf = ":persisted true" in (text or "") or '"persisted":true' in (text or "")
            persisted_flags.append(pf)
        rec("D", "WAL admit -> :persisted true (ledger durability)", [True, True, True],
            persisted_flags, "PASS" if all(persisted_flags) else "FAIL")
        call(PORT + 30, "kb_persist", {})
    finally:
        kill(p)
    # WAL file has 3 rows
    rows = 0
    if os.path.exists(wal):
        try:
            rows = sum(1 for _ in open(wal))
        except Exception:
            rows = -1
    rec("D", "kb_persist -> .wal.edn drained to 0 rows", 0, rows,
        "PASS" if rows == 0 else "FAIL", f"wal={wal}")
    # restart reproduces all 3
    p = boot({"KB_WAL": "1", "KB_PERSIST_MODE": "manual"}, cosmos=work,
             port=PORT + 31)
    try:
        sc, text, dt, e = stats(PORT + 31)
        hyle = (sc or {}).get("topos")
        rec("D", "restart replays WAL -> 3 admits present", "8+3=11",
            hyle, "PASS" if hyle == 11 else "INFO",
            "fixture base 8 + 3 WAL rows")
    finally:
        kill(p)
    # crash sim: append garbage, restart -> valid prefix replays, torn tail dropped
    with open(wal, "a") as f:
        f.write("\nGARBAGE-TORN-TAIL-NOT-EDN\n")
    p = boot({"KB_WAL": "1", "KB_PERSIST_MODE": "manual"}, cosmos=work,
             port=PORT + 32, stderr_path="/tmp/kb-uat/wal_crash.log")
    try:
        sc, text, dt, e = stats(PORT + 32)
        hyle = (sc or {}).get("topos")
        rec("D", "crash: torn tail dropped, valid prefix (3) survives",
            "11", hyle, "PASS" if hyle == 11 else "FAIL",
            "server must boot despite garbage tail")
    finally:
        kill(p)
    crashed = os.path.exists("/tmp/kb-uat/wal_crash.log") and \
        ("torn" in open("/tmp/kb-uat/wal_crash.log").read().lower()
         or "invalid" in open("/tmp/kb-uat/wal_crash.log").read().lower()
         or "error" in open("/tmp/kb-uat/wal_crash.log").read().lower())
    rec("D", "crash: loud log about torn/invalid tail", True, crashed,
        "PASS" if crashed else "INFO", "observational")
    # threshold KB_WAL_MAX_OPS=2 auto-checkpoint
    work2 = "/tmp/kb-uat/wal2.edn"
    shutil.copy(COSMOS, work2)
    wal2 = work2 + ".wal.edn"
    if os.path.exists(wal2):
        os.remove(wal2)
    p = boot({"KB_WAL": "1", "KB_WAL_MAX_OPS": "2"}, cosmos=work2,
             port=PORT + 33)
    try:
        for i in range(2):
            admit(PORT + 33, f"MAXOPS probe {i}", author="mo")
        time.sleep(1)
        drained = 0
        if os.path.exists(wal2):
            try:
                drained = sum(1 for _ in open(wal2))
            except Exception:
                drained = -1
        # after 2 writes with MAX_OPS=2, ledger should have auto-checkpointed
        rec("D", "KB_WAL_MAX_OPS=2 auto-checkpoints by 2nd write",
            "ledger drained (<=1 row)", drained,
            "PASS" if drained <= 1 else "INFO",
            "best-effort: exact checkpoint signal not spec'd in runbook")
        # restart without explicit persist still keeps the 2 (checkpointed)
        sc, text, dt, e = stats(PORT + 33)
    finally:
        kill(p)
    p = boot({"KB_WAL": "1", "KB_WAL_MAX_OPS": "2"}, cosmos=work2,
             port=PORT + 34)
    try:
        sc, text, dt, e = stats(PORT + 34)
        hyle = (sc or {}).get("topos")
        rec("D", "MAX_OPS=2: 2 admits survive restart w/o kb_persist",
            "8+2=10", hyle, "PASS" if hyle == 10 else "INFO")
    finally:
        kill(p)
    for f in (work, work2, wal, wal2):
        for ext in ("", ".wal.edn", ".noema.edn", ".enfilade"):
            try:
                os.remove(f + ext)
            except Exception:
                pass
# ============================================================ SCENARIO H
def scenario_H():
    # Enfilade serving + vecstore (runbook §3-H), R7/E5. Pristine fixture.
    p0 = fxaddr("uat-p0")
    syn = fxaddr("syntagma")
    p = boot({"KB_ENFILADE": "1"}, cosmos=COSMOS, port=PORT + 50, timeout=120)
    try:
        sc, text, dt, e = stats(PORT + 50)
        blocks = (sc or {}).get("enfilade-blocks")
        rec("H", "KB_ENFILADE=1 -> kb_stats :enfilade-blocks", 8, blocks,
            "PASS" if blocks == 8 else "FAIL", "one block per hyle")
        # read parity: kb_hyle_get serves payload via enfilade
        r, dt, e = call(PORT + 50, "kb_hyle_get", {"topos": p0})
        t = txt(r)
        rec("H", "kb_hyle_get payload parity (enfilade on)", "Transclusion present",
            ("Transclusion" in (t or "")), "PASS" if "Transclusion" in (t or "") else "FAIL",
            "content-addressable payload served via enfilade")
        # kb_page returns all 8 in canonical digest order. Count the ENTRY
        # topoi structurally (structuredContent), never the hex strings in the
        # text: a piece may carry hex addresses that are not page entries
        # (a syntagma's :sequence, an :arrangement, a methexis :source).
        r, dt, e = call(PORT + 50, "kb_page", {"n": 10})
        t = txt(r)
        scp = (r.get("result") or {}).get("structuredContent")
        if isinstance(scp, list):
            n = len({row[0] for row in scp
                     if isinstance(row, list) and row and isinstance(row[0], str)})
        else:
            n = len(set(re.findall(r'\["(' + HEX + r')"', t or "")))
        rec("H", "kb_page n=10 returns all 8 hyle", 8, n,
            "PASS" if n == 8 else "FAIL", "canonical digest order, entry topoi")
        # kb_lookup stable address unaffected by enfilade
        r, dt, e = call(PORT + 50, "kb_lookup",
                        {"by": "syntagma", "title": "UAT Anthology", "demiourgos": "ada"})
        t = txt(r)
        rec("H", "kb_lookup stable address (enfilade invisible)", f"{syn[:8]}…",
            (syn in (t or "")), "PASS" if syn in (t or "") else "FAIL",
            "deterministic binding holds under enfilade")
    finally:
        kill(p)

# ============================================================ SCENARIO I
def scenario_I():
    # ANN engagement on production-scale corpus (runbook §3-I).
    # Copy production cosmos + sidecar to scratch so the LIVE cosmos is never
    # touched. Sidecar follows the convention KB_COSMOS=<X>.edn ->
    # <X>.edn.noema.edn (the R1b :ann envelope). The stale pre-convention
    # "cosmos-1.noema.edn" bare file was quarantined to target/attic/.
    src_c = "target/bench/cosmos-1.edn"
    src_s = "target/bench/cosmos-1.edn.noema.edn"
    work = "/tmp/kb-uat/scale.edn"
    works = work + ".noema.edn"
    for f in (work, works, work + ".wal.edn", work + ".enfilade"):
        if os.path.isdir(f):
            shutil.rmtree(f)
        elif os.path.exists(f):
            os.remove(f)
    shutil.copy(src_c, work)
    shutil.copy(src_s, works)
    # production sidecar format check (read-only, before boot)
    head = (open(src_s, "rb").read(200).decode("utf-8", "replace")
            if os.path.exists(src_s) else "")
    r1b = head.startswith("{:vectors")  # R1b envelope, not legacy {"nomic-embed-text"
    rec("I", "prod sidecar is R1b :ann envelope", True, r1b,
        "PASS" if r1b else "FAIL", "legacy bare-model => ANN cold-build; runbook §2 naming trap")
    p = boot({"KB_OLLAMA_URL": OLLAMA}, cosmos=work, port=PORT + 40, timeout=240)
    try:
        # 9aa5ad8 NOTE: the bundled backend is the DEFAULT now, and the copied
        # production sidecar's vectors/ANN are keyed by the OLD (Ollama) model id —
        # F2c's pinned identity deliberately does NOT reuse them. A refill
        # in-process is therefore EXPECTED: hits + no `:degraded` is the contract,
        # and the elapsed time is a MEASUREMENT (INFO), not a threshold.
        try:
            r, dt, e = call(PORT + 40, "kb_search",
                            {"query": "transclusion enfilade", "mode": "semantic",
                             "limit": 10}, timeout=600)
            text = txt(r)
            timed_out = False
        except Exception as ex:
            rec("I", "first semantic returns (no cold-build hang)", "returns",
                f"TIMEOUT/ERR: {type(ex).__name__}", "FAIL",
                "the 600s ceiling was exceeded")
            text, timed_out = "", True
        if not timed_out:
            hits = re.findall('"(' + HEX + ')"', text or "")
            degraded = ":degraded true" in (text or "")
            rec("I", "first semantic returns hits IN-PROCESS (no :degraded)",
                "hits>0 & !degraded", (len(hits), degraded),
                "PASS" if (len(hits) > 0 and not degraded) else "FAIL",
                f"dt={dt:.0f}ms")
            rec("I", "the pre-default sidecar is REFILLED, never silently reused",
                "INFO (a measurement)", round(dt), "INFO",
                "vectors are keyed by the pinned model id (F2c D2), so a "
                "different id means a refill — the designed consequence")
            rec("I", "ANN warmth needs a sidecar keyed by the CURRENT default model",
                "INFO (a measurement)", round(dt), "INFO",
                "round-8's 1.9s first search held under the then-default model "
                "id; under a different id the graph is rebuilt")
            # steady-state 2nd call: graph reused, ~48ms (runbook round-8)
            try:
                r2, dt2, e2 = call(PORT + 40, "kb_search",
                                   {"query": "enfilade methexis", "mode": "semantic",
                                    "limit": 10}, timeout=300)
                rec("I", "steady semantic (graph reused)", "<500ms", round(dt2),
                    "PASS" if dt2 < 500 else "INFO",
                    f"dt2={dt2:.0f}ms — round-8's 48ms steady held under the "
                    "then-default model id")
            except Exception as ex:
                rec("I", "steady semantic 2nd call", "returns",
                    f"ERR: {type(ex).__name__}", "INFO", "best-effort")
    finally:
        kill(p)
    for f in (work, works, work + ".wal.edn", work + ".enfilade"):
        try:
            shutil.rmtree(f) if os.path.isdir(f) else os.remove(f)
        except Exception:
            pass

# ============================================================ SCENARIO J
def scenario_J():
    # Span-level link + transclusion (runbook §3-J). Pristine fixture.
    UAT_P0 = fxaddr("uat-p0")
    UAT_P1 = fxaddr("uat-p1")
    p = boot(cosmos=COSMOS, port=PORT + 60, timeout=120)
    try:
        # 1. admit a span of uat-p0: "Transclusion" (off 0, len 12)
        r, dt, e = call(PORT + 60, "kb_span",
                        {"source": UAT_P0, "off": 0, "len": 12})
        text = txt(r) or ""
        m = re.search(r':topos\s+"(' + HEX + ')"', text)
        span0 = m.group(1) if m else None
        rec("J", "kb_span admits a span of uat-p0", "valid topos", span0,
            "PASS" if span0 and re.fullmatch(HEX, span0) else "FAIL",
            "off 0 len 12 = 'Transclusion'")
        # 2. kb_spans lists it
        r, dt, e = call(PORT + 60, "kb_spans", {"topos": UAT_P0})
        listed = set(re.findall('"(' + HEX + ')"', txt(r) or ""))
        rec("J", "kb_spans lists the admitted span", True, span0 in listed,
            "PASS" if span0 in listed else "FAIL", f"listed={len(listed)}")
        # 3. link uat-p0@0.12 -> uat-p1@4.8; span refs materialize
        r, dt, e = call(PORT + 60, "kb_link",
                        {"from": f"{UAT_P0}@0.12", "to": f"{UAT_P1}@4.8"})
        text = txt(r) or ""
        froms = re.findall(r':from\s+"(' + HEX + ')"', text)
        tos = re.findall(r':to\s+"(' + HEX + ')"', text)
        span1 = tos[0] if tos else None
        rec("J", "kb_link resolves the span refs", span0,
            froms[0] if froms else None,
            "PASS" if froms and froms[0] == span0 and span1 else "FAIL",
            "from is the admitted span; to is the uat-p1 span")
        # 4. the span syndesmos is visible from the span topos
        r, dt, e = call(PORT + 60, "kb_links_from", {"topos": span0})
        links = set(re.findall('"(' + HEX + ')"', txt(r) or ""))
        rec("J", "kb_links_from(span) shows the span target", True,
            span1 in links, "PASS" if span1 in links else "FAIL",
            f"links={len(links)}")
        # 5. transclude the span; resolve the participation back to the span
        r, dt, e = call(PORT + 60, "kb_transclude",
                        {"source": f"{UAT_P0}@0.12"})
        text = txt(r) or ""
        mt = re.search(r':methexis-topos\s+"(' + HEX + ')"', text)
        mt = mt.group(1) if mt else None
        rec("J", "kb_transclude accepts a span address", "methexis topos", mt,
            "PASS" if mt else "FAIL", f"source span {span0}")
        if mt:
            r, dt, e = call(PORT + 60, "kb_methexis_resolve", {"topos": mt})
            src = re.search(r':source\s+"(' + HEX + ')"', txt(r) or "")
            src = src.group(1) if src else None
            rec("J", "methexis resolves back to the span", span0, src,
                "PASS" if src == span0 else "FAIL",
                "participation knows its origin")
        # 6. span citation row: compose an arrangement over the span
        #    participation and cite it; the row must name the source piece,
        #    carry the span coordinates and quote the passage.
        if mt:
            call(PORT + 60, "kb_compose",
                 {"title": "Span UAT", "demiourgos": "ada", "refs": [mt]})
            r, dt, e = call(PORT + 60, "kb_lookup",
                            {"by": "syntagma", "title": "Span UAT",
                             "demiourgos": "ada"})
            addr = re.search(HEX, txt(r) or "")
            addr = addr.group(0) if addr else None
            r, dt, e = call(PORT + 60, "kb_cite", {"topos": addr})
            ctext = txt(r) or ""
            origin_ok = f':origin "{UAT_P0}"' in ctext
            text_ok = ':text "Transclusion"' in ctext
            span_ok = ':span {' in ctext and ':off 0' in ctext and ':len 12' in ctext
            rec("J", "kb_cite span row carries origin/span/text", True,
                (origin_ok, span_ok, text_ok),
                "PASS" if (origin_ok and span_ok and text_ok) else "FAIL",
                "quoted passage is citable with source attribution")
        # 7. negatives: out-of-range bounds and malformed span addresses
        r, dt, e = call(PORT + 60, "kb_span",
                        {"source": UAT_P0, "off": 0, "len": 9999})
        rec("J", "kb_span rejects out-of-range bounds", True, e,
            "PASS" if e else "FAIL", "len 9999 exceeds the payload")
        r, dt, e = call(PORT + 60, "kb_link",
                        {"from": "not-a-span", "to": UAT_P1})
        rec("J", "kb_link rejects a malformed span address", True, e,
            "PASS" if e else "FAIL", "from is neither topos nor span address")
    finally:
        kill(p)

# ============================================================ SCENARIO K
K_SRC_TEXT = "The enfilade keeps every edition of every piece."
K_FIX_TEXT = "The enfilade keeps every edition of every piece — corrected."
K_FIX2_TEXT = "The enfilade keeps every edition of every piece — corrected differently."

def scenario_K():
    # S4: editions, drift and adoption (runbook §3-K). Write copy so the
    # fixture stays pristine; own port; server always killed.
    work = "/tmp/kb-uat/k_editions.edn"
    shutil.copy(COSMOS, work)
    port = PORT + 70
    p = boot(cosmos=work, port=port, timeout=120)
    try:
        def after(key, t):
            """The quoted hex that follows `key` in an EDN text."""
            m = re.search(r":" + key + r"\s+\"(" + HEX + r")\"", t)
            return m.group(1) if m else None

        # --- 1. a source, its participation, and the document holding it ------
        r, dt, e = admit(port, K_SRC_TEXT, author="uat-curator")
        src = after("topos", txt(r) or "")
        rec("K", "admit the source piece", "valid topos", src,
            "PASS" if src else "FAIL", "author uat-curator")

        r, dt, e = call(port, "kb_transclude", {"source": src})
        mt = after("methexis-topos", txt(r) or "")
        rec("K", "transclude the source into a participation", "methexis topos", mt,
            "PASS" if mt else "FAIL", "the document quotes through the participation")

        call(port, "kb_compose",
             {"title": "Edition UAT", "demiourgos": "ada", "refs": [mt]})
        r, dt, e = call(port, "kb_lookup",
                        {"by": "syntagma", "title": "Edition UAT", "demiourgos": "ada"})
        doc = re.search(HEX, txt(r) or "")
        doc = doc.group(0) if doc else None
        rec("K", "kb_lookup resolves the document address", "stable address", doc,
            "PASS" if doc else "FAIL", "deterministic binder, never a digest guess")

        # --- 2. PINNED CONTRACT: the document renders the edition it NAMED ----
        r, dt, e = call(port, "kb_syntagma_render", {"topos": doc})
        original = f':payload "{K_SRC_TEXT}"' in (txt(r) or "")
        rec("K", "the document renders the ORIGINAL source text", True, original,
            "PASS" if original else "FAIL", "pinned: the participation names its edition")

        r, dt, e = call(port, "kb_fork",
                        {"parent": src,
                         "piece": {"kind": "payload", "payload": K_FIX_TEXT,
                                   "demiourgos": {"name": "uat-curator"}}})
        s2 = after("child", txt(r) or "")
        rec("K", "fork the source (correction 1)", "child topos", s2,
            "PASS" if s2 else "FAIL", "same maker, DIFFERENT bytes")

        r, dt, e = call(port, "kb_syntagma_render", {"topos": doc})
        still = f':payload "{K_SRC_TEXT}"' in (txt(r) or "")
        rec("K", "the SAME document STILL renders the original text", True, still,
            "PASS" if still else "FAIL", "no silent propagation — the headline contract")

        # the participation the correction will be adopted THROUGH
        r, dt, e = call(port, "kb_transclude", {"source": s2})
        m2 = after("methexis-topos", txt(r) or "")

        # --- 3. DIVERGENCE: a second, different correction --------------------
        r, dt, e = call(port, "kb_fork",
                        {"parent": src,
                         "piece": {"kind": "payload", "payload": K_FIX2_TEXT,
                                   "demiourgos": {"name": "uat-curator"}}})
        s3 = after("child", txt(r) or "")
        r, dt, e = call(port, "kb_ekdosis_lineage", {"topos": src})
        text = txt(r) or ""
        lv = re.search(r":leaves \[(.*?)\]", text)
        leaves = re.findall(HEX, lv.group(1)) if lv else []
        rec("K", "kb_ekdosis_lineage reports the divergence as a SET",
            sorted([s2, s3]), leaves,
            "PASS" if leaves == sorted([s2, s3]) else "FAIL", "topos-sorted leaves")
        rec("K", "lineage flags the ambiguity instead of ranking it",
            (2, True), (":count 2" in text, ":ambiguous true" in text),
            "PASS" if ":count 2" in text and ":ambiguous true" in text else "FAIL",
            "two divergent forks have no newest")

        # --- 4. READ VOCABULARY: the selectors --------------------------------
        r, dt, e = call(port, "kb_ekdosis_lineage", {"topos": f"{src}:+"})
        text = txt(r) or ""
        lv = re.search(r":leaves \[(.*?)\]", text)
        plus = re.findall(HEX, lv.group(1)) if lv else []
        rec("K", "'S:+' names the same leaves", sorted([s2, s3]), plus,
            "PASS" if plus == sorted([s2, s3]) else "FAIL", "a selector is policy, not an address")

        r, dt, e = call(port, "kb_ekdosis_lineage", {"topos": f"{src}:*"})
        text = txt(r) or ""
        ch = re.search(r":children \[(.*?)\]", text)
        star = re.findall(HEX, ch.group(1)) if ch else []
        rec("K", "'S:*' names the direct alternatives", sorted([s2, s3]), star,
            "PASS" if star == sorted([s2, s3]) and ":count 2" in text else "FAIL",
            "the 'show me the disagreement' read")

        # --- 5. REFUSAL TO GUESS ---------------------------------------------
        r, dt, e = call(port, "kb_adopt_latest",
                        {"doc": doc, "position": 0, "latest": True})
        text = txt(r) or ""
        refused = e and ":ambiguous-lineage" in text and s2 in text and s3 in text
        rec("K", "kb_adopt_latest refuses to guess on divergence", True, refused,
            "PASS" if refused else "FAIL", "both leaves named, nothing picked")

        # --- 6. RECORDED ADOPTION --------------------------------------------
        r, dt, e = call(port, "kb_adopt_latest",
                        {"doc": doc, "position": 0, "latest": True, "leaf": s2,
                         "why": "curator accepted the correction"})
        text = txt(r) or ""
        edition = after("edition", text)
        record = after("record", text)
        part = after("participation", text)
        rec("K", "adoption mints an arrangement AND a record", "both non-nil",
            (bool(edition), bool(record)),
            "PASS" if edition and record else "FAIL", "leaf S2 chosen explicitly")
        rec("K", "adoption targets the named leaf", s2, after("to", text),
            "PASS" if after("to", text) == s2 else "FAIL", ":to is the resolved EDITION")
        rec("K", "the position holds a NEW participation in that edition", m2, part,
            "PASS" if part and part == m2 else "FAIL",
            "transclusion preserved, nothing copied")

        r, dt, e = call(port, "kb_syntagma_render", {"topos": doc})
        origin_ok = f':payload "{K_SRC_TEXT}"' in (txt(r) or "")
        rec("K", "the ORIGIN document still renders the original text", True, origin_ok,
            "PASS" if origin_ok else "FAIL", "adoption adds, never rewrites")
        r, dt, e = call(port, "kb_syntagma_render", {"topos": edition})
        new_ok = f':payload "{K_FIX_TEXT}"' in (txt(r) or "")
        rec("K", "the NEW arrangement renders the corrected text", True, new_ok,
            "PASS" if new_ok else "FAIL", f"edition {edition}")

        # --- 7. AUDIT TRAIL ---------------------------------------------------
        r, dt, e = call(port, "kb_hyle_get", {"topos": record})
        text = txt(r) or ""
        rec("K", "the record is fetchable hyle of kind :adoption",
            ":kind :adoption", ":kind :adoption" in text,
            "PASS" if ":kind :adoption" in text else "FAIL", f"record {record}")
        rec("K", "the record payload names the position and the reason",
            ("|position=0|", "curator accepted the correction"),
            ("|position=0|" in text, "curator accepted the correction" in text),
            "PASS" if "|position=0|" in text and "curator accepted the correction" in text
            else "FAIL", "auditable text, no payload copy")

        r, dt, e = call(port, "kb_links_backlinks", {"topos": doc})
        back = set(re.findall(HEX, txt(r) or ""))
        rec("K", "the document's backlinks expose its adoption record", True,
            record in back, "PASS" if record in back else "FAIL", f"backlinks={len(back)}")

        sc_before, _, _, _ = stats(port)
        r, dt, e = call(port, "kb_adopt_latest",
                        {"doc": doc, "position": 0, "latest": True, "leaf": s2,
                         "why": "curator accepted the correction"})
        again = after("record", txt(r) or "")
        sc_after, _, _, _ = stats(port)
        rec("K", "repeating the identical adoption is idempotent",
            (record, sc_before.get("topos")), (again, sc_after.get("topos")),
            "PASS" if again == record and sc_after.get("topos") == sc_before.get("topos")
            else "FAIL", "same record, no new hyle")

        # --- 8. DRIFT VISIBLE IN CITATIONS -----------------------------------
        # citing the ADOPTED ARRANGEMENT: the row pins S2 AND reports the whole
        # lineage's leaf set — the divergence is visible from the edition too
        r, dt, e = call(port, "kb_cite", {"topos": edition})
        text = txt(r) or ""
        lv = re.search(r":leaves \[(.*?)\]", text)
        leaves = re.findall(HEX, lv.group(1)) if lv else []
        drift = (f':root "{src}"' in text and f':origin-edition "{s2}"' in text
                 and ":count 2" in text and ":ambiguous true" in text
                 and leaves == sorted([s2, s3]))
        rec("K", "the citation row pins its edition AND reports the drift", True, drift,
            "PASS" if drift else "FAIL",
            f"row pins S2, leaves={len(leaves)} rooted at S")
        # ...and citing the SOURCE itself reads the same set
        r, dt, e = call(port, "kb_cite", {"topos": src})
        text = txt(r) or ""
        src_drift = (":count 2" in text and ":ambiguous true" in text
                     and f':root "{src}"' in text and f':origin-edition "{src}"' in text)
        rec("K", "citing the source reports the same set", True, src_drift,
            "PASS" if src_drift else "FAIL",
            "the annotation describes the LINEAGE the origin belongs to")

        # --- 9. SELECTOR READS ------------------------------------------------
        r, dt, e = call(port, "kb_syntagma_render", {"topos": f"{src}:+"})
        rec("K", "render 'S:+' refuses a diverged lineage", True,
            e and ":ambiguous-lineage" in (txt(r) or ""),
            "PASS" if e and ":ambiguous-lineage" in (txt(r) or "") else "FAIL",
            "a diverged source has no single latest")
        r, dt, e = call(port, "kb_syntagma_render", {"topos": f"{doc}:+"})
        resolved = (not e) and f':payload "{K_FIX_TEXT}"' in (txt(r) or "")
        rec("K", "render '<doc>:+' resolves the document's single leaf", True, resolved,
            "PASS" if resolved else "FAIL", "the leaf is the adopted edition")
        r, dt, e = call(port, "kb_syntagma_render", {"topos": f"{edition}:{doc}"})
        rec("K", "a pinned pair that is not a lineage is refused", True,
            e and ":not-a-descendant" in (txt(r) or ""),
            "PASS" if e and ":not-a-descendant" in (txt(r) or "") else "FAIL",
            f"{edition}:{doc} claims a descendant relation that does not exist")

        # --- 10. WRITE REFUSAL -----------------------------------------------
        r, dt, e = call(port, "kb_link", {"from": f"{src}:+", "to": s2})
        rec("K", "a write op refuses a selector", True,
            e and ":selector-not-storable" in (txt(r) or ""),
            "PASS" if e and ":selector-not-storable" in (txt(r) or "") else "FAIL",
            "writes store exact addresses only")

        # --- 11. LEGACY IDEMPOTENCY on the fixture document -------------------
        # Driven over the SAME write copy (k_editions.edn), which carries the
        # whole fixture; counts are compared against this copy's own baseline.
        r, dt, e = call(port, "kb_lookup",
                        {"by": "syntagma", "title": "UAT Anthology", "demiourgos": "ada"})
        fx = re.search(HEX, txt(r) or "")
        fx = fx.group(0) if fx else None
        r, dt, e = call(port, "kb_syntagma_render", {"topos": fx})
        refs = re.findall(r':ref "(' + HEX + r')"', txt(r) or "")
        before, _, _, _ = stats(port)
        r, dt, e = call(port, "kb_compose",
                        {"title": "UAT Anthology", "demiourgos": "ada", "refs": refs})
        text = txt(r) or ""
        rec("K", "re-composing the fixture's own sequence is idempotent",
            (fx, True), (after("topos", text), ":idempotent true" in text),
            "PASS" if after("topos", text) == fx and ":idempotent true" in text
            and len(refs) == 2 else "FAIL",
            f"fixture refs={len(refs)}; no duplicate minted, nothing backfilled")
        now, _, _, _ = stats(port)
        rec("K", "fixture counts unchanged by the idempotent re-compose",
            (before.get("topos"), before.get("syntagmata")),
            (now.get("topos"), now.get("syntagmata")),
            "PASS" if (before.get("topos"), before.get("syntagmata"))
            == (now.get("topos"), now.get("syntagmata")) else "FAIL",
            "same write copy, baseline taken immediately before the call")
    finally:
        kill(p)

# ============================================================ SCENARIO L/M/N — KOINE
#
# The F2b/F2c koine surface (kb_resolve, cross-cosmos kb_link/kb_unlink, model
# negotiation) exercised through the MCP edge. The fixture is built by
# usertest/prep_koine.clj: local-file shards (the ONLY handler kind that exists —
# the network shard is F3) + a served local cosmos + a derived-address manifest.
#
#   L  resolution: policy (payload vs structural metadata), transitive refusals,
#      ALL FIVE budgets by name, report-only vs materialize, the mixed
#      local/remote window, provenance origins unioning per topos, dangling
#      shard + malformed config, the visited/cycle guard.
#   M  the TRUST axis: an untrusted peer's global end is refused
#      :insufficient-trust with NO edge written (even on an :allow-all peer —
#      the axes are orthogonal); a trusted peer links and records the origin
#      WITHOUT admitting the payload (existence != payload); kb_unlink maps a
#      global end to its bare topos with NO gate.
#   N  model negotiation on kb_search/kb_similar/kb_embed: :model-not-pinned for
#      a bare name, :model-not-served for an unserved pinned id, and a served
#      pinned id actually running (semantic legs SKIP when the endpoint is down).
#   Z  NEGATIVE CONTROLS — proof that the load-bearing L/M rows CAN go red: each
#      probe feeds the same observation into the same comparison with a
#      deliberately WRONG expectation and passes only when it is unsatisfied.
#
# The SERVER UNDER TEST can be a pinned revision:
#   git worktree add /tmp/kb-uat-989f2b3 989f2b33
#   KB_UAT_REPO=/tmp/kb-uat-989f2b3 python3 usertest/uat_run.py -s L -s M -s N -s Z
# (KB_UAT_REPO is the cwd for every `clojure` the harness starts; unset = inherit
# the current directory. The harness itself always lives where it lives.)

KOINE_DIR = os.environ.get("KB_UAT_KOINE_DIR", "/tmp/kb-uat-koine")
KOINE_TOPOS_EDN = KOINE_DIR + "/koine.topoi.edn"
HARNESS_DIR = os.path.dirname(os.path.abspath(__file__))
REPO = os.environ.get("KB_UAT_REPO") or None      # cwd for the server under test
SEED_KOINE = HARNESS_DIR + "/prep_koine.clj"

def clj_env():
    env = dict(os.environ)
    env["PATH"] = os.path.expanduser("~/tools/clojure/bin") + ":" + env.get("PATH", "")
    return env

def load_topos(path):
    fx = {}
    try:
        with open(path) as f:
            for k, v in re.findall(r':([A-Za-z0-9_.-]+)\s+"(' + HEX + r')"', f.read()):
                fx[k] = v
    except OSError:
        pass
    return fx

def seed_koine(force=False):
    if force or not os.path.exists(KOINE_TOPOS_EDN):
        print(f"-- seeding the koine fixture ({SEED_KOINE}) --")
        subprocess.run([CLJ, "-J-Xmx2g", "-M", "-e", '(load-file "%s")' % SEED_KOINE],
                       cwd=REPO, env=clj_env(), check=True)

KF = load_topos(KOINE_TOPOS_EDN)

def kfx(label):
    if label not in KF:
        raise SystemExit(
            f"koine fixture address {label!r} missing from {KOINE_TOPOS_EDN} — seed it first:\n"
            f"  clojure -J-Xmx2g -M -e '(load-file \"usertest/prep_koine.clj\")'")
    return KF[label]

def shard_path(name):
    return KOINE_DIR + "/" + name

def local_fixture():
    return shard_path("local.edn")

def kgref(key_id, topos):
    return "kosmos:%s:%s" % (key_id, topos)

def koine_registry(trust=None, path_b=None):
    """The inline EDN map KB_KOINE_EDN takes: peer A (:allow-all), peer B, peer E
    and peers C1..C8. `trust` is a {key-id: ":link"|":untrusted"} override."""
    trust = trust or {}
    def entry(k, path, policy):
        return '"%s" {:path "%s" :policy %s :trust %s}' % (
            k, path, policy, trust.get(k, ":untrusted"))
    rows = [entry(kfx("key-a"), shard_path("shard-a.edn"), ":allow-all"),
            entry(kfx("key-b"), path_b or shard_path("shard-b.edn"), ":default"),
            entry(kfx("key-e"), shard_path("shard-e.edn"), ":allow-all")]
    rows += [entry(kfx("key-c%d" % i), shard_path("shard-c%d.edn" % i), ":allow-all")
             for i in range(1, 9)]
    return "{" + " ".join(rows) + "}"

def koine_registry_allow(trust=None):
    """The same peers with peer B also :allow-all (payloads cross, so transitive
    refs are followed and cycles become reachable)."""
    reg = koine_registry(trust=trust)
    return reg.replace(':policy :default', ':policy :allow-all')

def struct(r):
    return (r.get("result") or {}).get("structuredContent") or {}

def budget_cause(sc):
    """The typed budget cause of an errored resolve, or None."""
    cause = sc.get("cause") if isinstance(sc, dict) else None
    return (cause or {}).get("budget-exceeded")

def global_cause(sc):
    return ((sc.get("cause") if isinstance(sc, dict) else None) or {}).get("unresolved-global-ref") or {}

def search_topos(port, q, mode="lexical", limit=10):
    r, dt, e = call(port, "kb_search", {"query": q, "mode": mode, "limit": limit},
                    timeout=240)
    sc = struct(r)
    rows = sc.get("result") if isinstance(sc.get("result"), list) else sc.get("results")
    return [h.get("topos") for h in (rows or []) if isinstance(h, dict)]

def provenance_region(edn_text):
    i = edn_text.find(":koine")
    if i < 0:
        return ""
    p = edn_text.find(":provenance", i)
    if p < 0:
        return ""
    j = edn_text.find(":refusals", p)
    return edn_text[p:j if j > p else len(edn_text)]

def origin_block(edn_text, topos):
    """The raw `#{...}` origin set recorded for `topos`, or '' — read from the
    SERVED COSMOS FILE, since no MCP tool exposes the side map
    (kb_share/cosmos.export emits :entries + :links-fwd only). The origin set is
    `#{...}`, so the matcher counts BOTH `{` (the set opens as `#{`) and `}`;
    the elements are maps, hence the nesting."""
    region = provenance_region(edn_text)
    k = region.find('"%s"' % topos)
    if k < 0:
        return ""
    s = region.find("{", k)
    if s < 0:
        return ""
    depth, i = 0, s
    while i < len(region):
        if region[i] == "{":
            depth += 1
        elif region[i] == "}":
            depth -= 1
            if depth == 0:
                break
        i += 1
    return region[s:i + 1]

def origins_of(edn_text, topos):
    """The `:from` origins recorded for `topos` — the peer a linked/materialized
    end came FROM."""
    return re.findall(r':from\s+"(' + HEX + r')"', origin_block(edn_text, topos))

def fresh_cosmos(src, name):
    """A write copy of the served koine cosmos, with every derived artifact of a
    previous run removed (sidecar, gen, wal, enfilade blocks)."""
    dst = os.path.join(KOINE_DIR, name)
    for sfx in ("", ".noema.edn", ".gen", ".wal.edn"):
        if os.path.exists(dst + sfx):
            os.remove(dst + sfx)
    if os.path.isdir(dst + ".enfilade"):
        shutil.rmtree(dst + ".enfilade")
    shutil.copyfile(src, dst)
    return dst

def scenario_L():
    seed_koine()
    P = PORT + 80
    work = fresh_cosmos(local_fixture(), "run-l.edn")
    ref_root = kgref(kfx("key-a"), kfx("a-root"))
    ref_b    = kgref(kfx("key-b"), kfx("b-piece"))
    ref_unk  = kgref(kfx("key-unknown"), kfx("t-absent"))
    ref_wide = kgref(kfx("key-a"), kfx("a-wide"))
    ref_hub  = kgref(kfx("key-a"), kfx("a-hub"))
    p = boot(extra_env={"KB_KOINE_EDN": koine_registry()}, cosmos=work, port=P)
    try:
        def resolve(ref, **kw):
            a = {"ref": ref}
            a.update(kw)
            return call(P, "kb_resolve", a)

        # --- L1 policy + refusals, report-only -------------------------------
        r, dt, e = resolve(ref_root)
        sc = struct(r)
        pieces   = sc.get("pieces") or {}
        metas    = sc.get("metadata") or {}
        refusals = sc.get("refusals") or {}
        stt      = sc.get("stats") or {}
        rec("L", "resolve: an :allow-all peer's payload is admitted", True,
            kfx("a-root") in pieces, "PASS" if (not e and kfx("a-root") in pieces) else "FAIL",
            f"isError={e} pieces={len(pieces)}")
        rec("L", "resolve: a :default peer's piece yields structural metadata", True,
            kfx("b-piece") in metas, "PASS" if kfx("b-piece") in metas else "FAIL",
            "metadata is free; payload is the permission")
        pden = ((refusals.get(ref_b) or {}).get("cause") or {}).get("policy-denied") or {}
        rec("L", "resolve: :default payload refusal is TYPED", {"aspect": "payload", "policy": "default"},
            {"aspect": pden.get("aspect"), "policy": pden.get("policy")},
            "PASS" if (pden.get("aspect") == "payload" and pden.get("policy") == "default") else "FAIL")
        ur = global_cause((refusals.get(ref_unk) or {}))
        rec("L", "resolve: a transitive unserved key-id -> :unknown-key-id (non-fatal)",
            "unknown-key-id", ur.get("reason"),
            "PASS" if ur.get("reason") == "unknown-key-id" else "FAIL")
        rec("L", "resolve stats: 1 fetch (payload), 2 handlers (A+B)",
            {"fetches": 1, "handlers": [kfx("key-a"), kfx("key-b")]},
            {"fetches": stt.get("fetches"), "handlers": sorted(stt.get("handlers") or [])},
            "PASS" if (stt.get("fetches") == 1
                       and sorted(stt.get("handlers") or []) == sorted([kfx("key-a"), kfx("key-b")]))
            else "FAIL",
            ":stats :handlers is the SET of key-ids that answered (count = the quantity the budget bounds)")
        sc0, _, _, _ = stats(P)
        rec("L", "report-only resolve leaves the served cosmos untouched", 1,
            sc0.get("topos"), "PASS" if sc0.get("topos") == 1 else "FAIL")
        r, dt, e = call(P, "kb_hyle_get", {"topos": kfx("a-root")})
        c1 = list((struct(r).get("cause") or {}).keys())
        rec("L", "report-only: the remote payload is NOT local hyle", [":not-found"], c1,
            "PASS" if c1 == ["not-found"] else "FAIL",
            "the piece is only in the resolve report, not in :hyle")

        # --- L2 materialize: the mixed local/remote window --------------------
        r, dt, e = resolve(ref_root, materialize=True)
        sc = struct(r)
        mat = sc.get("materialized") or {}
        rec("L", "materialize:true reports the admitted count", 1, mat.get("admitted"),
            "PASS" if (not e and mat.get("admitted") == 1) else "FAIL", str(mat))
        sc1, _, _, _ = stats(P)
        rec("L", "materialize admits the remote piece as ordinary local hyle", 2,
            sc1.get("topos"), "PASS" if sc1.get("topos") == 2 else "FAIL")
        r, dt, e = call(P, "kb_hyle_get", {"topos": kfx("a-root")})
        rec("L", "the admitted piece is readable at its BARE topos", True,
            "koine-alpha-root" in (txt(r) or ""),
            "PASS" if "koine-alpha-root" in (txt(r) or "") else "FAIL")
        hits = search_topos(P, "alpha")
        rec("L", "lexical search ranks the materialized remote piece", True,
            kfx("a-root") in hits, "PASS" if kfx("a-root") in hits else "FAIL",
            f"hits={len(hits)}")
        hits = search_topos(P, "gamma")
        rec("L", "the window keeps the local piece too", True, kfx("l-local") in hits,
            "PASS" if kfx("l-local") in hits else "FAIL")
        sc1b, _, _, _ = stats(P)
        rec("L", "a repeated report-only resolve grows nothing",
            sc1.get("topos"), sc1b.get("topos"),
            "PASS" if sc1b.get("topos") == sc1.get("topos") else "FAIL")

        # --- L3 provenance origins UNION per topos ----------------------------
        def persisted():
            with open(work) as f:
                return f.read()

        call(P, "kb_persist", {})
        r, dt, e = resolve(kgref(kfx("key-a"), kfx("a-shared")), materialize=True)
        o1 = origins_of(persisted(), kfx("a-shared"))
        rec("L", "a materialized origin is recorded per topos", [kfx("key-a")], o1,
            "PASS" if o1 == [kfx("key-a")] else "FAIL")
        call(P, "kb_persist", {})
        r, dt, e = resolve(kgref(kfx("key-e"), kfx("a-shared")), materialize=True)
        o2 = sorted(origins_of(persisted(), kfx("a-shared")))
        want = sorted([kfx("key-a"), kfx("key-e")])
        rec("L", "a second origin for the SAME topos UNIONS (merge-koine)", want, o2,
            "PASS" if o2 == want else "FAIL", "per-topos origin set")
        sc2, _, _, _ = stats(P)
        rec("L", "the union did not duplicate the piece", sc1.get("topos") + 1,
            sc2.get("topos"), "PASS" if sc2.get("topos") == sc1.get("topos") + 1 else "FAIL")

        # --- L4 every budget aborts LOUDLY, BY NAME ---------------------------
        cases = [
            # (knob, budgets arg, ref, extra expectations) — the refusal must name
            # the KNOB the caller set, for every one of the five (the product used
            # to answer `:wall` for `:wall-ms`; fixed, see the runbook)
            ("depth",    {"depth": 1},    ref_root, {"limit": 1, "actual": 2}, "depth"),
            ("fetches",  {"fetches": 0},  ref_root, {"limit": 0, "actual": 1}, "fetches"),
            ("bytes",    {"bytes": 0},    ref_root, {"limit": 0},              "bytes"),
            ("handlers", {"handlers": 0}, ref_root, {"limit": 0, "actual": 1}, "handlers"),
            ("wall-ms",  {"wall-ms": 0},  ref_wide, {"limit": 0},              "wall-ms"),
        ]
        for name, bud, ref, want, reported in cases:
            r, dt, e = resolve(ref, budgets=bud)
            sc = struct(r)
            bc = budget_cause(sc)
            ok = (e and bc and bc.get("budget") == reported
                  and all(bc.get(k) == v for k, v in want.items()))
            if name == "bytes" and ok:
                ok = (bc.get("actual") or 0) > 0
            rec("L", f"budget :{name} aborts BY NAME (no truncated window)",
                {"budget": reported, **want}, bc, "PASS" if ok else "FAIL",
                "aborted before any window" if ok else (txt(r) or "")[:160])
        sc3, _, _, _ = stats(P)
        rec("L", "a budget abort did not touch the served cosmos", sc2.get("topos"),
            sc3.get("topos"), "PASS" if sc3.get("topos") == sc2.get("topos") else "FAIL")

        # --- L5 many shards: the DEFAULT :handlers budget is real -------------
        r, dt, e = resolve(ref_hub)
        bc = budget_cause(struct(r))
        rec("L", "the default :handlers budget (8) refuses a 10-shard fan-out",
            {"budget": "handlers", "limit": 8, "actual": 9}, bc,
            "PASS" if (e and bc and bc.get("budget") == "handlers"
                       and bc.get("limit") == 8 and bc.get("actual") == 9) else "FAIL")
        r, dt, e = resolve(ref_hub, budgets={"handlers": 16})
        stt = (struct(r).get("stats") or {})
        hs = stt.get("handlers") or []
        rec("L", "raising :handlers resolves the 10-shard topology", 10, len(hs),
            "PASS" if (not e and len(hs) == 10) else "FAIL",
            "distinct peers that answered: A + B + C1..C8")

        # --- L6/L7/L8 the root ref's own refusals -----------------------------
        r, dt, e = resolve(kgref(kfx("key-unknown"), kfx("t-absent")))
        ur = global_cause(struct(r))
        rec("L", "an unserved key-id as the ROOT -> :unknown-key-id", "unknown-key-id",
            ur.get("reason"), "PASS" if (e and ur.get("reason") == "unknown-key-id") else "FAIL")
        r, dt, e = resolve(kgref(kfx("key-a"), kfx("t-absent")))
        ur = global_cause(struct(r))
        rec("L", "an ABSENT topos on a known key -> :absent", "absent", ur.get("reason"),
            "PASS" if (e and ur.get("reason") == "absent") else "FAIL")
        r, dt, e = resolve(kfx("a-root"))
        rec("L", "a BARE topos is not a global ref -> :not-a-global-ref", True,
            ":not-a-global-ref" in (txt(r) or ""),
            "PASS" if (e and ":not-a-global-ref" in (txt(r) or "")) else "FAIL")
        r, dt, e = resolve("not-a-ref")
        rec("L", "a malformed ref -> :invalid-ref", True, ":invalid-ref" in (txt(r) or ""),
            "PASS" if (e and ":invalid-ref" in (txt(r) or "")) else "FAIL")
    finally:
        kill(p)

    # --- L9 a dangling shard path, and a config that must fail LOUDLY ---------
    P9 = PORT + 81
    work9 = fresh_cosmos(local_fixture(), "run-l9.edn")
    reg_dangling = koine_registry(path_b=KOINE_DIR + "/does-not-exist.edn")
    p = boot(extra_env={"KB_KOINE_EDN": reg_dangling}, cosmos=work9, port=P9)
    try:
        r, dt, e = call(P9, "kb_resolve", {"ref": ref_b})
        ur = global_cause(struct(r))
        rec("L", "a DANGLING shard path still boots; the shard answers :absent",
            "absent", ur.get("reason"), "PASS" if (e and ur.get("reason") == "absent") else "FAIL",
            "INFO: the registry builds and the shard is silently EMPTY — runbook §4 note")
        sc, _, _, _ = stats(P9)
        rec("L", "…and the server is otherwise healthy", 1, sc.get("topos"),
            "PASS" if sc.get("topos") == 1 else "FAIL")
    finally:
        kill(p)

    try:
        p = boot(extra_env={"KB_KOINE_EDN": "not-an-edn-map-and-not-a-file"},
                 cosmos=work9, port=P9, timeout=60)
        kill(p)
        rec("L", "a malformed KB_KOINE_EDN refuses to boot", "loud boot failure",
            "booted anyway", "FAIL", "misconfiguration must not degrade silently")
    except RuntimeError as ex:
        died = "died" in str(ex)
        rec("L", "a malformed KB_KOINE_EDN refuses to boot", "loud boot failure",
            str(ex), "PASS" if died else "DRIFT",
            "the reader throws; the process exits" if died else "boot did not fail, it hung")

    # --- L10 the visited/cycle guard (needs a peer that serves payloads) ------
    P10 = PORT + 82
    work10 = fresh_cosmos(local_fixture(), "run-l10.edn")
    p = boot(extra_env={"KB_KOINE_EDN": koine_registry_allow()}, cosmos=work10, port=P10)
    try:
        r, dt, e = call(P10, "kb_resolve", {"ref": ref_root})
        sc = struct(r)
        stt = sc.get("stats") or {}
        refusals = sc.get("refusals") or {}
        rec("L", "B's payload is fetched when the peer is :allow-all and its "
                 "cycle back to A's root is VISITED-guarded (no loop, no "
                 "cycle refusal)",
            {"fetches": 2, "refusals": 1},
            {"fetches": stt.get("fetches"), "refusals": len(refusals)},
            "PASS" if (not e and stt.get("fetches") == 2 and len(refusals) == 1) else "FAIL",
            "the single refusal is the unserved key-id; the revisited [key-id topos] "
            "is skipped silently by the visited set")
    finally:
        kill(p)

def scenario_M():
    seed_koine()
    ref_b = kgref(kfx("key-b"), kfx("b-piece"))
    trusted = {kfx("key-a"): ":link", kfx("key-b"): ":link"}

    # --- M1 the gate: an untrusted peer's global end is REFUSED ---------------
    P = PORT + 83
    work1 = fresh_cosmos(local_fixture(), "run-m1.edn")
    p = boot(extra_env={"KB_KOINE_EDN": koine_registry()}, cosmos=work1, port=P)
    try:
        sc_before, _, _, _ = stats(P)
        r, dt, e = call(P, "kb_link", {"from": kfx("l-local"), "to": ref_b})
        sc = struct(r)
        it = (sc.get("cause") or {}).get("insufficient-trust") or {}
        rec("M", "kb_link to an UNTRUSTED peer -> :insufficient-trust", 
            {"peer": kfx("key-b"), "required": "link", "held": "untrusted"}, it,
            "PASS" if (e and it.get("peer") == kfx("key-b") and it.get("required") == "link"
                       and it.get("held") == "untrusted") else "FAIL")
        sc_after, _, _, _ = stats(P)
        rec("M", "the refused link wrote NO edge", sc_before.get("link-arcs"),
            sc_after.get("link-arcs"),
            "PASS" if sc_after.get("link-arcs") == sc_before.get("link-arcs") else "FAIL")
        r, dt, e = call(P, "kb_links_from", {"topos": kfx("l-local")})
        rec("M", "…and the local piece has no outbound link", [], struct(r).get("result"),
            "PASS" if (struct(r).get("result") in ([], None)) else "FAIL")
        # :allow-all never implies trusted (the axes are ORTHOGONAL)
        r, dt, e = call(P, "kb_link", {"from": kfx("l-local"),
                                       "to": kgref(kfx("key-a"), kfx("a-root"))})
        it = (struct(r).get("cause") or {}).get("insufficient-trust") or {}
        rec("M", ":allow-all is NOT trust: an :allow-all untrusted peer is refused too",
            "insufficient-trust", {"cause": list(it.keys()) or None},
            "PASS" if (e and it.get("peer") == kfx("key-a")) else "FAIL")
    finally:
        kill(p)

    # --- M2 the grant: a trusted peer links; existence != payload -------------
    P2 = PORT + 84
    work2 = fresh_cosmos(local_fixture(), "run-m2.edn")
    p = boot(extra_env={"KB_KOINE_EDN": koine_registry(trust=trusted)}, cosmos=work2, port=P2)
    try:
        r, dt, e = call(P2, "kb_link", {"from": kfx("l-local"), "to": ref_b})
        sc = struct(r)
        rec("M", "kb_link to a TRUSTED peer succeeds and stores the BARE topos",
            kfx("b-piece"), sc.get("to"),
            "PASS" if (not e and sc.get("to") == kfx("b-piece")) else "FAIL",
            "the edge is local data; the kosmos: spelling never reaches the cosmos")
        r, dt, e = call(P2, "kb_links_from", {"topos": kfx("l-local")})
        links = struct(r).get("result") or []
        rec("M", "the edge is visible from the local end", [kfx("b-piece")], links,
            "PASS" if links == [kfx("b-piece")] else "FAIL")
        sc2, _, _, _ = stats(P2)
        rec("M", "one syndesmos contributes one forward arc (the reverse rides "
                 ":links-back)", 1, sc2.get("link-arcs"),
            "PASS" if sc2.get("link-arcs") == 1 else "FAIL")
        r, dt, e = call(P2, "kb_hyle_get", {"topos": kfx("b-piece")})
        c2 = list((struct(r).get("cause") or {}).keys())
        rec("M", "existence != payload: a :default peer's piece is linked but "
                 "NOT admitted (no payload crossed)", [":not-found"], c2,
            "PASS" if c2 == ["not-found"] else "FAIL",
            "linked at its bare topos, yet absent from :hyle — the origin is the "
            "existence proof, not a copy")
        call(P2, "kb_persist", {})
        with open(work2) as f:
            persisted_text = f.read()
        org = origins_of(persisted_text, kfx("b-piece"))
        rec("M", "the recorded origin NAMES the peer it came from (:from)",
            [kfx("key-b")], org,
            "PASS" if org == [kfx("key-b")] else "FAIL",
            "existence attribution: the adapter knows the peer and the ref it "
            "resolved, so the origin cannot depend on the payload being admitted. "
            "FIXED (was: an origin of bare {trust}, no :from) — regression test "
            "mcp_test/kb-link-records-an-existence-attributed-origin-for-a-payload-"
            "denied-peer. Observed origin set: %s"
            % origin_block(persisted_text, kfx("b-piece")))
        sc3, _, _, _ = stats(P2)
        rec("M", "the linked piece did NOT enter :hyle", sc2.get("topos"), sc3.get("topos"),
            "PASS" if sc3.get("topos") == sc2.get("topos") else "FAIL")
        r, dt, e = call(P2, "kb_link", {"from": kfx("l-local"),
                                        "to": kgref(kfx("key-a"), kfx("t-absent"))})
        sc = struct(r)
        ur = sc.get("cause") or {}
        rec("M", "a TRUSTED but UNRESOLVABLE end refuses, carrying the resolve refusals",
            True, ":unresolved-global-ref" in (txt(r) or ""),
            "PASS" if (e and ":unresolved-global-ref" in (txt(r) or "")) else "FAIL",
            "no edge written")
        sc4, _, _, _ = stats(P2)
        rec("M", "…and still wrote no edge", sc3.get("link-arcs"), sc4.get("link-arcs"),
            "PASS" if sc4.get("link-arcs") == sc3.get("link-arcs") else "FAIL")
    finally:
        kill(p)

    # --- M3 unlink: a global end maps to its bare topos, with NO gate ---------
    P3 = PORT + 85
    p = boot(extra_env={"KB_KOINE_EDN": koine_registry()}, cosmos=work2, port=P3)
    try:
        sc_before, _, _, _ = stats(P3)
        rec("M", "the M2 edge is on disk for the unlink scenario", 1,
            sc_before.get("link-arcs"), "PASS" if sc_before.get("link-arcs") == 1 else "FAIL")
        r, dt, e = call(P3, "kb_unlink", {"from": kfx("l-local"), "to": ref_b})
        sc = struct(r)
        rec("M", "kb_unlink maps a global end to its bare topos WITHOUT a trust gate",
            kfx("b-piece"), sc.get("to"),
            "PASS" if (not e and sc.get("to") == kfx("b-piece")) else "FAIL",
            "peer B is :untrusted in this boot; the unlink still works")
        r, dt, e = call(P3, "kb_links_from", {"topos": kfx("l-local")})
        links = struct(r).get("result") or []
        rec("M", "the edge is gone", [], links, "PASS" if links == [] else "FAIL")
        sc_after, _, _, _ = stats(P3)
        rec("M", "the arc is gone", 0, sc_after.get("link-arcs"),
            "PASS" if sc_after.get("link-arcs") == 0 else "FAIL")
    finally:
        kill(p)

def scenario_N():
    """Model negotiation. Since 9aa5ad8 the registry advertises the BUNDLED pinned
    id as the default AND keeps Ollama as a fallback (its inert `@unpinned` key
    without a digest), so the rows below assert BOTH halfs — and the semantic leg
    RUNS in-process instead of being skipped for want of an endpoint."""
    seed_koine()
    P = PORT + 86
    work = fresh_cosmos(local_fixture(), "run-n.edn")
    ref_root = kgref(kfx("key-a"), kfx("a-root"))
    bk = backend()
    p = boot(cosmos=work, port=P)
    try:
        sc, _, _, _ = stats(P)
        models = sc.get("models") or {}
        ids = list(models)
        unpinned = [m for m in ids if m.endswith("@unpinned")]
        bundled = [m for m in ids
                   if "bundled" in ((models[m] or {}).get("labels") or [])]
        bare_name = unpinned[0][:-len("@unpinned")] if unpinned else None
        rec("N", "the Ollama fallback is advertised as the INERT unpinned key",
            1, len(unpinned), "PASS" if len(unpinned) == 1 else "FAIL",
            f"models={ids}")
        rec("N", "the bundled in-process backend is advertised as the DEFAULT",
            bk == "bundled", {"bundled-ids": bundled, "resolved-backend": bk},
            "PASS" if (bk == "bundled") == bool(bundled) else "FAIL",
            "labels carry [:bundled :onnxruntime]")
        for tool, args in (("kb_search", {"query": "x", "mode": "semantic"}),
                           ("kb_similar", {"topos": kfx("l-local")}),
                           ("kb_embed", {})):
            if bare_name is None:
                break
            a = dict(args)
            a["model"] = bare_name
            r, dt, e = call(P, tool, a, timeout=120)
            np_ = (struct(r).get("cause") or {}).get("model-not-pinned") or {}
            rec("N", f"{tool} with a BARE model name -> :model-not-pinned",
                {"requested": bare_name}, np_,
                "PASS" if (e and np_.get("requested") == bare_name and np_.get("served")) else "FAIL",
                "typed refusal BEFORE any work; never a silent fallback")
        fake = "nomic-embed-text@" + "f" * 64
        for tool, args in (("kb_search", {"query": "x", "mode": "semantic", "model": fake}),
                           ("kb_embed", {"model": fake})):
            r, dt, e = call(P, tool, args, timeout=120)
            ns_ = (struct(r).get("cause") or {}).get("model-not-served") or {}
            rec("N", f"{tool} with an UNSERVED pinned id -> :model-not-served",
                {"requested": fake}, ns_.get("requested"),
                "PASS" if (e and ns_.get("requested") == fake and ns_.get("served")) else "FAIL")
        # the DEFAULT model, actually used (no `model` argument at all)
        if bk:
            r, dt, e = call(P, "kb_search", {"query": "gamma", "mode": "semantic",
                                             "limit": 5}, timeout=300)
            text = txt(r) or ""
            hits = re.findall('"(' + HEX + ')"', text)
            degraded = degraded_flag(r)
            rec("N", "no `model` argument -> the DEFAULT serves the semantic leg",
                {"degraded": False, "hits>0": True}, {"degraded": degraded, "hits": len(hits)},
                "PASS" if (not e and not degraded and hits) else "FAIL",
                f"dt={dt:.0f}ms — backend={bk}")
        else:
            rec("N", "no `model` argument -> the DEFAULT serves the semantic leg",
                "a backend", "SKIP", "SKIP", "no embedding backend on this host")
    finally:
        kill(p)

    # --- a SERVED PINNED id that needs a dead endpoint -------------------------
    P2 = PORT + 87
    work2 = fresh_cosmos(local_fixture(), "run-n2.edn")
    digest = "ab" * 32
    p = boot(extra_env={"KB_EMBED_DIGEST": digest}, cosmos=work2, port=P2)
    try:
        sc, _, _, _ = stats(P2)
        models = list((sc.get("models") or {}).keys())
        ollama_pin = next((m for m in models
                           if m.startswith("nomic-embed-text@")
                           and not m.endswith("@unpinned")), None)
        rec("N", "KB_EMBED_DIGEST pins the Ollama model, which stays SERVED",
            "one pinned Ollama id", ollama_pin,
            "PASS" if ollama_pin else "FAIL", f"models={models}")
        if bk:
            r, dt, e = call(P2, "kb_search", {"query": "gamma", "mode": "semantic",
                                              "model": ollama_pin, "limit": 5},
                            timeout=300)
            degraded = degraded_flag(r)
            rec("N", "an EXPLICIT pin to the Ollama model with the endpoint DOWN "
                     "degrades LOUDLY (never a silent lexical answer)",
                True, degraded, "PASS" if degraded else "FAIL",
                "the pinned backend's outage is visible, not hidden")
        else:
            rec("N", "an EXPLICIT pin to the Ollama model with the endpoint DOWN",
                "a backend", "SKIP", "SKIP", "no embedding backend on this host")
    finally:
        kill(p)

    # --- the koine semantic leg: a materialized remote piece is ranked ---------
    P3 = PORT + 88
    work3 = fresh_cosmos(local_fixture(), "run-n3.edn")
    p = boot(extra_env={"KB_KOINE_EDN": koine_registry()}, cosmos=work3, port=P3)
    try:
        r, dt, e = call(P3, "kb_resolve", {"ref": ref_root, "materialize": True},
                        timeout=300)
        if bk:
            r, dt, e = call(P3, "kb_search", {"query": "koine alpha root",
                                              "mode": "semantic", "limit": 10},
                            timeout=300)
            text = txt(r) or ""
            hits = re.findall('"(' + HEX + ')"', text)
            degraded = degraded_flag(r)
            rec("N", "semantic search ranks a MATERIALIZED remote piece",
                {"hits include the remote topos": True, "degraded": False},
                {"remote-in-hits": kfx("a-root") in hits, "degraded": degraded},
                "PASS" if (kfx("a-root") in hits and not degraded) else "FAIL",
                f"hits={len(hits)} dt={dt:.0f}ms backend={bk}")
        else:
            rec("N", "semantic search ranks a MATERIALIZED remote piece",
                "a backend", "SKIP", "SKIP", "no embedding backend on this host")
    finally:
        kill(p)

def ollama_up():
    try:
        with urllib.request.urlopen(OLLAMA + "/api/tags", timeout=3) as r:
            return r.status == 200
    except Exception:
        return False

# --- which embedding backend a boot resolves -----------------------------------
# Since 9aa5ad8 the BUNDLED in-process backend is the DEFAULT, so a dead Ollama
# endpoint is no longer an outage — the semantic legs must RUN. These helpers
# mirror `transport.ort/resolve-model-dir` (explicit dir > conventional cache dir,
# with KB_EMBED_ONNX=0 as the opt-out) so a SKIP means "no backend at all" and
# never again "no Ollama".
BUNDLED_MODEL_NAME = "bge-small-en-v1.5-int8"
_OPTOUT = ("0", "false", "no", "off")

def bundle_env(extra, key):
    if extra and key in extra:
        return extra[key]
    return os.environ.get(key)

def bundled_model_dir(extra=None):
    """The bundled model dir a boot resolves, or None (mirrors the product)."""
    explicit = (bundle_env(extra, "KB_EMBED_ONNX_MODEL_DIR") or "").strip()
    if explicit:
        return explicit if os.path.isdir(explicit) else None
    if (bundle_env(extra, "KB_EMBED_ONNX") or "").strip().lower() in _OPTOUT:
        return None
    root = (bundle_env(extra, "KB_EMBED_MODEL_CACHE")
            or os.path.expanduser("~/.cache/kb-embed-models"))
    d = os.path.join(root, BUNDLED_MODEL_NAME)
    return d if os.path.isdir(d) else None

def backend(extra=None):
    """'bundled' | 'ollama' | None for the environment a boot would get."""
    if bundled_model_dir(extra):
        return "bundled"
    return "ollama" if ollama_up() else None

def degraded_flag(r):
    """True when a semantic/hybrid reply is the LOUD lexical fallback.

    Reads the TYPED flag, never a substring: a HEALTHY reply carries
    `:degraded false` (`mcp_test`'s probe printed `{:degraded false, :hits [...]}`),
    so `':degraded' in text` calls success a degrade."""
    sc = struct(r)
    if isinstance(sc, dict):
        if sc.get("degraded") is True:
            return True
        res = sc.get("result")
        if isinstance(res, dict) and res.get("degraded") is True:
            return True
    return bool(re.search(r":degraded\s+true", txt(r) or ""))

def scenario_P():
    """P2 grants over MCP — the bucket-(b) item that was parked on grants not
    being built. A grant is an ORDINARY PIECE in the served cosmos
    (`knowledgebase.grant`), so the authority gate is exercised with NO signing:

      - no grant in force  -> the gate does not exist (the dev path is untouched);
      - one in force       -> every call must be held by a grant naming the actor
                              that SIGNED it, so an unverifiable caller (the dev
                              path's `:anonymous`) holds nothing and BOTH reads and
                              writes refuse typed, before any work.

    What a signed envelope is still needed for is the POSITIVE half (a granted,
    verified actor acting, and the `:not-an-operator` minting rule) — that lives in
    the identity/grant test suites, not here.
    """
    seed_koine()
    granted = shard_path("granted.edn")
    probe = {"kind": "payload", "payload": "ungated probe",
             "demiourgos": {"name": "uat"}}

    # --- P1: no grant in force -> the gate is inert ---------------------------
    P = PORT + 95
    p = boot(cosmos=fresh_cosmos(local_fixture(), "run-p1.edn"), port=P)
    try:
        r, dt, e = call(P, "kb_admit", {"piece": probe}, timeout=120)
        rec("P", "no grant in force: a write is NOT gated (the dev path is intact)",
            False, e, "PASS" if not e else "FAIL",
            "the authority gate does not exist until a grant does")
    finally:
        kill(p)

    # --- P2: one grant in force -> deny-by-default, reads and writes ----------
    # A WRITE COPY, so "nothing was written" is proven on the persisted cosmos:
    # kb_stats is itself refused under a grant, so it cannot be the baseline.
    work_p = fresh_cosmos(granted, "run-p2.edn")
    p = boot(cosmos=work_p, port=P)
    try:
        before_bytes = open(work_p, "rb").read()
        r, dt, e = call(P, "kb_admit", {"piece": probe}, timeout=120)
        w = ((struct(r).get("cause") or {}).get("not-granted") or {})
        rec("P", "grant in force: an unsigned WRITE is refused :not-granted",
            {"op": "kb_admit", "needs": "write", "held": []},
            {"op": w.get("op"), "needs": w.get("needs"), "held": w.get("held")},
            "PASS" if (e and w.get("op") == "kb_admit" and w.get("needs") == "write"
                       and not w.get("held")) else "FAIL",
            "deny-by-default: an actor with no grant holds nothing")
        r, dt, e = call(P, "kb_search", {"query": "gamma", "mode": "lexical"},
                        timeout=120)
        rd = ((struct(r).get("cause") or {}).get("not-granted") or {})
        rec("P", "grant in force: an unsigned READ is refused too",
            {"op": "kb_search", "needs": "read"},
            {"op": rd.get("op"), "needs": rd.get("needs")},
            "PASS" if (e and rd.get("op") == "kb_search" and rd.get("needs") == "read") else "FAIL",
            "the verb axis is real: :read is not :write")
        req = w.get("required") or {}
        rec("P", "the refusal carries the grant RECORD that would fix it",
            {"kind": "grant", "grantee": "anonymous", "verbs": ["write"]},
            {"kind": req.get("kind"),
             "grantee": (req.get("payload") or {}).get("grantee"),
             "verbs": (req.get("payload") or {}).get("verbs")},
            "PASS" if (req.get("kind") == "grant"
                       and (req.get("payload") or {}).get("grantee") == "anonymous"
                       and (req.get("payload") or {}).get("verbs") == ["write"]) else "FAIL",
            "paste-ready: it is the `piece` argument kb_admit takes")
        after_bytes = open(work_p, "rb").read()
        rec("P", "the refusals wrote nothing (the served cosmos is byte-identical)",
            "identical", "identical" if after_bytes == before_bytes else "CHANGED",
            "PASS" if after_bytes == before_bytes else "FAIL",
            f"{len(before_bytes)} bytes, before == after: a refused call never "
            "reaches demiourgia")
    finally:
        kill(p)

    # --- P3: the koine surface is classified by the SAME rule -----------------
    work_p3 = fresh_cosmos(work_p, "run-p3.edn")
    p = boot(extra_env={"KB_KOINE_EDN": koine_registry()}, cosmos=work_p3, port=P)
    try:
        ref_root = kgref(kfx("key-a"), kfx("a-root"))
        r, dt, e = call(P, "kb_resolve", {"ref": ref_root}, timeout=120)
        rr = ((struct(r).get("cause") or {}).get("not-granted") or {})
        rec("P", "kb_resolve REPORT-ONLY is a READ in the gate (the report is not work)",
            {"op": "kb_resolve", "needs": "read"},
            {"op": rr.get("op"), "needs": rr.get("needs")},
            "PASS" if (e and rr.get("op") == "kb_resolve" and rr.get("needs") == "read") else "FAIL")
        before_bytes = open(work_p3, "rb").read()
        r, dt, e = call(P, "kb_resolve", {"ref": ref_root, "materialize": True},
                        timeout=120)
        rw = ((struct(r).get("cause") or {}).get("not-granted") or {})
        after_bytes = open(work_p3, "rb").read()
        rec("P", "kb_resolve {materialize:true} is a WRITE in the gate, and wrote nothing",
            {"needs": "write", "cosmos": "byte-identical"},
            {"needs": rw.get("needs"),
             "cosmos": "identical" if after_bytes == before_bytes else "CHANGED"},
            "PASS" if (e and rw.get("needs") == "write"
                       and after_bytes == before_bytes) else "FAIL",
            "one classification (mutating-call?) drives the gate and the mutation")
    finally:
        kill(p)

def scenario_Z():
    """Negative controls: PROOF that the load-bearing rows of L/M can go RED.

    A green matrix is worthless if its rows cannot fail. Each probe below feeds
    the SAME observation a real row rests on into the SAME comparison, but with a
    deliberately WRONG expectation, and passes only when the wrong expectation is
    observed as UNSATISFIED. Z3 mutates the fixture itself (peer A's handler
    points at a shard that does not hold the root) so the mutation, not the
    expectation, is what changes."""
    seed_koine()
    P = PORT + 90
    work = fresh_cosmos(local_fixture(), "run-z.edn")
    ref_root = kgref(kfx("key-a"), kfx("a-root"))
    ref_unk  = kgref(kfx("key-unknown"), kfx("t-absent"))
    ref_b    = kgref(kfx("key-b"), kfx("b-piece"))
    p = boot(extra_env={"KB_KOINE_EDN": koine_registry()}, cosmos=work, port=P)
    try:
        def probe(name, wrong_expected, observed, note=""):
            rec("Z", "NEG-CONTROL: " + name, wrong_expected, observed,
                "PASS" if observed != wrong_expected else "FAIL",
                (note + " — " if note else "")
                + "a deliberately WRONG expectation, not satisfied: this row "
                  "elides to FAIL by construction")

        # Z1 the budget ABORT is checked by NAME, not "it errored"
        r, dt, e = call(P, "kb_resolve", {"ref": ref_root, "budgets": {"depth": 1}})
        bc = budget_cause(struct(r))
        probe("kb_resolve {depth:1} reported as :wall-ms (a different budget)",
              {"budget": "wall-ms", "limit": 0},
              {"budget": bc.get("budget"), "limit": bc.get("limit")} if bc else None,
              "the refusal names its own knob (:depth) — koine.clj:357")

        # Z2 the failure CAUSE is typed, not "some error"
        r, dt, e = call(P, "kb_resolve", {"ref": ref_unk})
        ur = global_cause(struct(r))
        probe("an unknown key-id reported as :absent (a different cause)",
              "absent", ur.get("reason"), "koine.clj:362-367 reports :unknown-key-id")

        # Z3 the FIXTURE is load-bearing: peer A's handler points at a shard that
        # does NOT hold the root -> the same call observes :absent
        reg_wrong = koine_registry().replace(
            '"%s" {:path "%s"' % (kfx("key-a"), shard_path("shard-a.edn")),
            '"%s" {:path "%s"' % (kfx("key-a"), shard_path("shard-e.edn")), 1)
        p2 = boot(extra_env={"KB_KOINE_EDN": reg_wrong}, cosmos=work, port=P + 1)
        try:
            r, dt, e = call(P + 1, "kb_resolve", {"ref": ref_root})
            ur = global_cause(struct(r))
            probe("a MUTATED registry (peer A -> the wrong shard file) still "
                  "reporting the root as present", None, ur.get("reason"),
                  "the shard file, not the code, decides: :absent")
        finally:
            kill(p2)

        # Z4 the trust gate is checked as a GATE, not as "the call errored":
        # an untrusted kb_link must not look like a successful write
        call(P, "kb_link", {"from": kfx("l-local"), "to": ref_b})
        sc, _, _, _ = stats(P)
        probe("a REFUSED cross-cosmos kb_link observed as a written edge",
              {"link-arcs": 1}, {"link-arcs": sc.get("link-arcs")},
              "the untrusted gate wrote nothing (koine.clj:131-137)")

        # Z5 the origin-union observation can distinguish 1 from 2
        call(P, "kb_resolve", {"ref": kgref(kfx("key-a"), kfx("a-shared")),
                               "materialize": True})
        call(P, "kb_persist", {})
        with open(work) as f:
            one = origins_of(f.read(), kfx("a-shared"))
        probe("ONE provenance origin observed as the two-origin union",
              sorted([kfx("key-a"), kfx("key-e")]), sorted(one),
              "merge-koine unions per topos; one origin is not two")
    finally:
        kill(p)

# ============================================================ MAIN
SHARED_FIXTURE_SCENARIOS = ("A", "E", "G")   # share one boot on the pristine fixture
STANDALONE_SCENARIOS = (
    ("B", "R2 restart warmth", scenario_B),
    ("C", "R3 embedder + degrade", scenario_C),
    ("D", "R4 WAL", scenario_D),
    ("H", "enfilade/vecstore", scenario_H),
    ("I", "ANN engagement", scenario_I),
    ("J", "span link + transclusion", scenario_J),
    ("K", "editions, drift and adoption", scenario_K),
    ("L", "koine: resolution, policy, budgets, materialize", scenario_L),
    ("M", "koine: trust gate, cross-cosmos link, unlink", scenario_M),
    ("N", "embedding model negotiation", scenario_N),
    ("P", "grants over MCP (P2 authority gate)", scenario_P),
    ("Z", "negative controls (the rows CAN go red)", scenario_Z),
)
ALL_SCENARIOS = SHARED_FIXTURE_SCENARIOS + tuple(s for s, _, _ in STANDALONE_SCENARIOS)

def main():
    ap = argparse.ArgumentParser(
        description="KnowledgeBase UAT matrix driver (docs/UAT_RUNBOOK.md)")
    ap.add_argument("-s", "--scenario", action="append", default=None,
                    metavar="X", type=lambda s: s.upper(), choices=ALL_SCENARIOS,
                    help="run only the given scenario(s); repeatable "
                         "(-s C -s I). Default: the full matrix.")
    args = ap.parse_args()
    want = set(args.scenario) if args.scenario else set(ALL_SCENARIOS)
    def active(scn):
        return scn in want

    print("=== UAT RUN (docs/UAT_RUNBOOK.md) ===")
    if want != set(ALL_SCENARIOS):
        print(f"-- narrowed to scenarios: {' '.join(sorted(want))} --")
    # read scenarios on pristine fixture (one shared boot)
    if any(active(s) for s in SHARED_FIXTURE_SCENARIOS):
        p = boot(port=PORT)
        try:
            if active("A"):
                print("-- Scenario A (protocol sanity) --")
                scenario_A(PORT)
            if active("E"):
                print("-- Scenario E (R5 name binding) --")
                scenario_E(PORT)
            if active("G"):
                print("-- Scenario G (hardening) --")
                scenario_G(PORT)
        finally:
            kill(p)
    if active("B"):
        print("-- Scenario B (R2 restart warmth) --")
        scenario_B()
    if active("C"):
        print("-- Scenario C (R3 embedder + degrade) --")
        scenario_C()
    if active("D"):
        print("-- Scenario D (R4 WAL) --")
        scenario_D()
    if active("H"):
        print("-- Scenario H (enfilade/vecstore) --")
        scenario_H()
    if active("I"):
        print("-- Scenario I (ANN engagement) --")
        scenario_I()
    if active("J"):
        print("-- Scenario J (span link + transclusion) --")
        scenario_J()
    if active("K"):
        print("-- Scenario K (editions, drift and adoption) --")
        scenario_K()
    if active("L"):
        print("-- Scenario L (koine: resolution, policy, budgets, materialize) --")
        scenario_L()
    if active("M"):
        print("-- Scenario M (koine: trust gate, cross-cosmos link, unlink) --")
        scenario_M()
    if active("N"):
        print("-- Scenario N (embedding model negotiation) --")
        scenario_N()
    if active("P"):
        print("-- Scenario P (grants over MCP) --")
        scenario_P()
    if active("Z"):
        print("-- Scenario Z (negative controls) --")
        scenario_Z()

    # summary
    from collections import Counter
    c = Counter(r["status"] for r in RESULTS)
    print("\n=== SUMMARY ===")
    print(dict(c))
    fails = [r for r in RESULTS if r["status"] in ("FAIL",)]
    drifts = [r for r in RESULTS if r["status"] in ("DRIFT", "INFO")]
    skips = [r for r in RESULTS if r["status"] in ("SKIP",)]
    print(f"FAIL={len(fails)} DRIFT/INFO={len(drifts)} SKIP={len(skips)}")
    for s in skips:
        print(f"  SKIP {s['scn']}/{s['check']}: {s['note']}")
    # a NARROWED run writes its own artifact, so a partial matrix can never
    # overwrite the full-matrix report of an earlier round.
    name = ("uat_run.json" if want == set(ALL_SCENARIOS)
            else "uat_run_%s.json" % "-".join(sorted(want)))
    out = os.path.join(os.path.dirname(__file__), "results", name)
    os.makedirs(os.path.dirname(out), exist_ok=True)
    json.dump(RESULTS, open(out, "w"), indent=2, default=str)
    print(f"wrote {out}")

if __name__ == "__main__":
    main()
