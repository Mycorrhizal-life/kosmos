#!/usr/bin/env bash
# Backend x tier scale-sweep driver for the KnowledgeBase MCP server.
#
# Runs usertest/scale_sweep.py against every ACTIVE Apeiron backend
# (edn, sql, apothiki) at every scale tier (x1=7k, x2=14k, x4=28k) from the
# benchmark corpus. Source tiers are only READ (copied to /tmp/kilo/sweep),
# so the live production cosmos on 7979 is never touched.
#
# Server contract REQUIRED for sql/apothiki to actually serve (currently the
# MCP build-state only wires edn-store -- see usertest/README.md finding B?):
#   KB_COSMOS ends .edn        -> edn-store
#   KB_COSMOS ends .db         -> sql-store (jdbc:sqlite:)
#   KB_COSMOS is a directory   -> apothiki-store
# Until that is wired, the sql/apothiki legs will fail readiness and be
# reported as SKIPPED -- which is itself the audit signal.
set -u
export PATH="$HOME/tools/clojure/bin:$PATH"
cd "$(dirname "$0")/.."

BACKENDS="${BACKENDS:-edn sql apothiki}"
TIERS="${TIERS:-1 2 4}"
SAMPLES="${SAMPLES:-25}"
SCRATCH=/tmp/kilo/sweep
RESULTS=usertest/results
PORT=7990
mkdir -p "$SCRATCH" "$RESULTS"

HEAP_FOR() { case "$1" in 1) echo 4g;; 2) echo 5g;; 4) echo 8g;; *) echo 4g;; esac; }

ready() {
  for i in $(seq 1 90); do
    if python3 - "$1" <<'PY' 2>/dev/null
import sys,urllib.request,json
u=sys.argv[1]
p=json.dumps({"jsonrpc":"2.0","id":1,"method":"tools/list","params":{}}).encode()
try:
    urllib.request.urlopen(urllib.request.Request(u,data=p,headers={"Content-Type":"application/json"}),timeout=5)
    sys.exit(0)
except Exception:
    sys.exit(1)
PY
    then return 0; fi
    sleep 1
  done
  return 1
}

for B in $BACKENDS; do
  for T in $TIERS; do
    SRC="target/bench/cosmos-$T.edn"
    [ -f "$SRC" ] || { echo "SKIP $B/$T (no $SRC)"; continue; }
    case "$B" in
      edn) SC="$SCRATCH/cosmos-edn-$T.edn"; rm -f "$SC"; cp "$SRC" "$SC"
           [ -f "target/bench/cosmos-$T.edn.noema.edn" ] && cp "target/bench/cosmos-$T.edn.noema.edn" "$SC.noema.edn";;
      sql) SC="$SCRATCH/cosmos-sql-$T.db"; rm -f "$SC"
           clojure -M -e "(load-file \"usertest/prep_store.clj\") (prep-store \"sql\" \"$SRC\" \"$SC\")" >/dev/null
           [ -f "target/bench/cosmos-$T.edn.noema.edn" ] && cp "target/bench/cosmos-$T.edn.noema.edn" "$SC.noema.edn";;
      apothiki) SC="$SCRATCH/apo-$T"; rm -rf "$SC"; mkdir -p "$SC"
           clojure -M -e "(load-file \"usertest/prep_store.clj\") (prep-store \"apothiki\" \"$SRC\" \"$SC\")" >/dev/null
           [ -f "target/bench/cosmos-$T.edn.noema.edn" ] && cp "target/bench/cosmos-$T.edn.noema.edn" "$SC.noema.edn";;
    esac

    HEAP="$(HEAP_FOR "$T")"
    PERSIST_ARGS=""
    [ -n "${KB_PERSIST_MODE:-}" ] && PERSIST_ARGS="$PERSIST_ARGS KB_PERSIST_MODE=$KB_PERSIST_MODE"
    [ -n "${KB_PERSIST_DEBOUNCE_MS:-}" ] && PERSIST_ARGS="$PERSIST_ARGS KB_PERSIST_DEBOUNCE_MS=$KB_PERSIST_DEBOUNCE_MS"
    env KB_COSMOS="$SC" KB_HTTP_PORT=$PORT $PERSIST_ARGS clojure -J-Xmx$HEAP -M \
      -e "(require '[knowledgebase.transport.http :as h]) (h/-main)" &
    SRV=$!
    if ready "http://localhost:$PORT/mcp"; then
      BACKEND="$B" TIER="x$T" SAMPLES="$SAMPLES" ANN_ONLY="${ANN_ONLY:-}" KB_URL="http://localhost:$PORT/mcp" \
        python3 usertest/scale_sweep.py
      MODE="${KB_PERSIST_MODE:-eager}"
      mv -f usertest/scale_sweep_${B}_x${T}.json "$RESULTS"/scale_sweep_${B}_${MODE}_x${T}.json 2>/dev/null
      mv -f usertest/scale_sweep_ann_${B}_x${T}.json "$RESULTS"/scale_sweep_ann_${B}_${MODE}_x${T}.json 2>/dev/null
      echo "DONE $B/x$T ($MODE)"
    else
      echo "SKIPPED $B/x$T (server not ready -- backend likely not wired)"
    fi
    kill $SRV 2>/dev/null; wait $SRV 2>/dev/null
    rm -rf "$SC" "$SC.noema.edn"
  done
done
echo "Sweep complete. Reports in $RESULTS/"
