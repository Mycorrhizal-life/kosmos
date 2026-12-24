#!/usr/bin/env bash
# KnowledgeBase — one-command install, from a fresh clone to a working MCP surface.
#
#   git clone <url> KnowledgeBase && cd KnowledgeBase && ./install.sh
#
# WHAT IT DOES, IN ORDER (and why):
#   1. checks the toolchain — JDK 17+ and the Clojure CLI — and prints the exact command to get
#      whatever is missing (it does not install system packages behind your back);
#   2. fetches the project's dependencies (`clojure -P`);
#   3. provisions the BUNDLED embedding model through the repository's own provisioner
#      (scripts/kb_embed_provision.clj: pinned artifacts, sha256-verified, into a cache OUTSIDE
#      the repo, then a REAL load through the ONNX backend). Offline, it says so and carries on:
#      the server then degrades to the lexical leg, and it reports that rather than pretending.
#      (Note the two different offline stories: the DEPENDENCIES need the network unless ~/.m2 is
#      already warm, while the MODEL needs it always — nothing here can fetch it for you.)
#   4. SMOKE-TESTS the surface — one `tools/call` (`kb_stats`) over stdio, exactly as an MCP
#      client does — so "installed" means "answers", not "the files are there";
#   5. prints the client configuration (stdio and streamable-HTTP) and the container commands.
#
# Flags:
#   --model <name>    embedding model to provision: bge-small-en-v1.5 (default) | mxbai-embed-xsmall-v1
#   --no-embed        skip step 3 entirely (lexical-only install)
#   --with-dogfood    also build the dogfood cosmos (this repo's own docs + code as a queryable
#                     cosmos under target/kb-dogfood/ — derived, gitignored, ~30 s)
#   --check-only      steps 1-2 only: report the toolchain, fetch deps, change nothing else
#   --install-clojure run the official Clojure CLI installer when the CLI is missing — it does
#                      NOT prompt; it downloads the official script and installs into $HOME/.local
#   -h | --help       this text
#
# Environment:
#   KB_CLOJURE_BIN      the DIRECTORY holding `clojure`, for an install that is neither on PATH
#                       nor in the invoking account's ~/tools/clojure/bin
#   KB_INSTALL_AUTHOR   author recorded by --with-dogfood (default `<whoami>/install`; the
#                       `<operator>/<agent>` shape AGENTS.md requires)
#   KB_COSMOS           the store the smoke test and the printed client config point at
#
# Idempotent: re-running is safe. Outside this checkout it writes only: the Clojure CLI's own
# ~/.m2 (dependencies), the model cache (~/.cache/kb-embed-models, overridable with
# KB_EMBED_MODEL_CACHE), and — only with --install-clojure — the CLI itself under $HOME/.local.
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")"
ROOT="$(pwd)"

MODEL="bge-small-en-v1.5"
DO_EMBED=1
DO_DOGFOOD=0
CHECK_ONLY=0
INSTALL_CLOJURE=0
COSMOS="${KB_COSMOS:-$ROOT/target/kb-dogfood/cosmos.edn}"

say()  { printf '\n\033[1m== %s\033[0m\n' "$*"; }
ok()   { printf '   \033[32mok\033[0m   %s\n' "$*"; }
warn() { printf '   \033[33mwarn\033[0m %s\n' "$*"; }
die()  { printf '   \033[31mfail\033[0m %s\n' "$*" >&2; exit 1; }

# `timeout` is GNU coreutils and macOS ships none, so the smoke test must not assume it:
# use it when present, otherwise run a watchdog that TERMs the child at the same deadline.
run_with_timeout() {
  local secs="$1"; shift
  if command -v timeout >/dev/null 2>&1; then
    timeout "$secs" "$@"
  else
    "$@" & local pid=$!
    ( sleep "$secs"; kill -TERM "$pid" 2>/dev/null || true ) & local watchdog=$!
    local rc=0
    wait "$pid" || rc=$?
    kill "$watchdog" 2>/dev/null || true
    return "$rc"
  fi
}

while [ $# -gt 0 ]; do
  case "$1" in
    --model)
      # a lone --model used to reach `shift 2` and exit 1 under `set -e`, naming nothing
      [ $# -ge 2 ] && [ -n "$2" ] || die "--model needs a value: bge-small-en-v1.5 | mxbai-embed-xsmall-v1"
      MODEL="$2"; shift 2 ;;
    --no-embed) DO_EMBED=0; shift ;;
    --with-dogfood) DO_DOGFOOD=1; shift ;;
    --check-only) CHECK_ONLY=1; shift ;;
    --install-clojure) INSTALL_CLOJURE=1; shift ;;
    # print the header UP TO the `set` directive, keyed on the directive itself rather than a
    # fixed line number, so the help text cannot silently truncate when the header grows
    -h|--help) awk 'NR>1 { if (/^set -euo pipefail/) exit; sub(/^# ?/, ""); print }' "$0"; exit 0 ;;
    *) die "unknown flag: $1 (try --help)" ;;
  esac
done

# --- 1. toolchain ------------------------------------------------------------------------------
say "1/5 toolchain"

command -v java >/dev/null 2>&1 || die "no java on PATH — install JDK 17+ (e.g. 'sudo apt install openjdk-17-jdk') and re-run"
JAVA_MAJOR="$(java -XshowSettings:properties -version 2>&1 | sed -n 's/^ *java\.specification\.version = //p' | head -1)"
case "$JAVA_MAJOR" in 1.*) JAVA_MAJOR="${JAVA_MAJOR#1.}";; esac
[ -n "$JAVA_MAJOR" ] || die "could not read java.specification.version from java -XshowSettings:properties"
if [ "$JAVA_MAJOR" -lt 17 ]; then die "JDK $JAVA_MAJOR found; this project needs 17+"; fi
ok "java $JAVA_MAJOR"

# the Clojure CLI: on PATH, or in the conventional ~/tools/clojure/bin (the layout this repo's own
# scripts assume), else offer the official installer
# `$HOME` is the INVOKING process's home, which a rig seat (a seat's is under
# ~/.openrig/state/omp/<session>), a service account and a container user all redirect — so it is
# NOT where the operator's install lives. Resolution order: KB_CLOJURE_BIN (the directory holding
# `clojure`) -> an existing PATH entry (never shadowed) -> $HOME/tools/clojure/bin -> the invoking
# ACCOUNT's home from the passwd database, via scripts/clojure-path.sh's kb_account_home — the same
# helper the launchers use, so the two cannot drift.
CLJ=""
if [ -n "${KB_CLOJURE_BIN:-}" ] && [ -x "$KB_CLOJURE_BIN/clojure" ]; then
  CLJ="$KB_CLOJURE_BIN/clojure"
elif command -v clojure >/dev/null 2>&1; then CLJ="$(command -v clojure)"
elif [ -x "$HOME/tools/clojure/bin/clojure" ]; then CLJ="$HOME/tools/clojure/bin/clojure"
else
  if [ -f "$ROOT/scripts/clojure-path.sh" ]; then . "$ROOT/scripts/clojure-path.sh"; fi
  ACCOUNT_HOME="$(kb_account_home 2>/dev/null || true)"
  if [ -n "${ACCOUNT_HOME:-}" ] && [ -x "$ACCOUNT_HOME/tools/clojure/bin/clojure" ]; then
    CLJ="$ACCOUNT_HOME/tools/clojure/bin/clojure"
  fi
fi

if [ -z "$CLJ" ]; then
  warn "the Clojure CLI is not installed (JDK is fine)"
  echo "       official installer: https://clojure.org/guides/install_clojure"
  echo "       linux:  curl -L -O https://github.com/clojure/brew-install/releases/latest/download/linux-install.sh && chmod +x linux-install.sh && sudo ./linux-install.sh"
  echo "       macos:  brew install clojure/tools/clojure"
  if [ "$INSTALL_CLOJURE" = "1" ]; then
    command -v curl >/dev/null 2>&1 || die "--install-clojure needs curl"
    say "installing the Clojure CLI into \$HOME/.local (no sudo)"
    # Downloaded OUTSIDE the checkout (a failed run must not litter the tree) and executed only
    # after three checks: curl's own status (`-f` fails on HTTP errors), a non-empty body, and a
    # `#!` first line. There is no cryptographic pin to check: the URL is the release's `latest`
    # alias, so a recorded sha256 would pin a version that no longer exists rather than the bytes.
    INSTALLER="$(mktemp "${TMPDIR:-/tmp}/clojure-install.XXXXXX")"
    trap 'rm -f "$INSTALLER"' EXIT
    curl -fL --output "$INSTALLER" https://github.com/clojure/brew-install/releases/latest/download/linux-install.sh \
      || die "the Clojure CLI installer download failed (network?) — nothing was executed"
    [ -s "$INSTALLER" ] || die "the downloaded Clojure CLI installer is empty — nothing was executed"
    [ "$(head -c 2 "$INSTALLER")" = "#!" ] || die "the downloaded file is not a script — nothing was executed"
    bash "$INSTALLER" -p "$HOME/.local" || die "the Clojure CLI installer failed"
    rm -f "$INSTALLER"
    CLJ="$HOME/.local/bin/clojure"
  else
    die "re-run with --install-clojure to let this script install it, or install it yourself"
  fi
fi
ok "clojure at $CLJ ($("$CLJ" --version 2>&1 | head -1))"
export PATH="$(dirname "$CLJ"):$PATH"

# --- 2. dependencies ---------------------------------------------------------------------------
say "2/5 dependencies (clojure -P — fetched into ~/.m2)"
( cd "$ROOT" && "$CLJ" -P -M:mcp ) || die "dependency resolution failed (offline? check your network or ~/.m2)"
ok "deps resolved"

if [ "$CHECK_ONLY" = "1" ]; then
  say "check-only: toolchain and deps are fine — nothing else was changed"
  echo "   next: ./install.sh            (full install, embedding included)"
  echo "         ./install.sh --no-embed (lexical-only)"
  exit 0
fi

# --- 3. the bundled embedding model ------------------------------------------------------------
if [ "$DO_EMBED" = "1" ]; then
  say "3/5 embedding model ($MODEL — pinned artifacts, sha256-verified, cached outside the repo)"
  if ( cd "$ROOT" && "$CLJ" -M -e "(load-file \"scripts/kb_embed_provision.clj\") ((resolve (quote kb-embed-provision/-main)) \"--model\" \"$MODEL\")" ); then
    ok "model provisioned and loaded through the ONNX backend"
  else
    warn "provisioning failed — continuing WITHOUT the semantic leg"
    echo "       the server degrades to lexical search and reports ':degraded' rather than pretending:"
    echo "       semantic modes will answer :degraded, and only the lexical leg will return hits."
    echo "       retry later with: clojure -M -e '(load-file \"scripts/kb_embed_provision.clj\") ((resolve (quote kb-embed-provision/-main)))'"
  fi
else
  say "3/5 embedding model — skipped (--no-embed): the semantic leg will report ':degraded'"
fi

# --- 4. the dogfood cosmos (optional) -----------------------------------------------------------
if [ "$DO_DOGFOOD" = "1" ]; then
  say "4/5 dogfood cosmos (this repo's own documents + code, under target/ — derived, gitignored)"
  # attribution is `<operator>/<agent>` (AGENTS.md): whoami is the operator, `install` is the
  # agent's role name here; KB_INSTALL_AUTHOR overrides when the seat's name differs.
  AUTHOR="${KB_INSTALL_AUTHOR:-$(whoami)/install}"
  "$CLJ" -J-Xmx2g -M -e "(load-file \"scripts/kb_dogfood_build.clj\") ((resolve (quote kb-dogfood-build/-main)) \"--rebuild\" \"--demiourgos\" \"$AUTHOR\")" \
    || die "the dogfood build failed"
  "$CLJ" -J-Xmx2g -M -e "(load-file \"scripts/kb_code_ingest.clj\") ((resolve (quote kb-code-ingest/-main)) \"--author\" \"$AUTHOR\")" \
    || die "the code ingest failed"
  ok "dogfood cosmos at $COSMOS"
else
  say "4/5 dogfood cosmos — skipped (pass --with-dogfood to build it)"
fi

# --- 5. smoke test: the surface must ANSWER -----------------------------------------------------
say "5/5 smoke test — one tools/call over stdio, exactly as a client does"
if [ ! -f "$COSMOS" ]; then
  warn "no cosmos at $COSMOS — the smoke test will answer an EMPTY universe (that still proves the server runs)"
fi
SMOKE="$(printf '%s\n' '{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"kb_stats","arguments":{}}}' \
         | KB_COSMOS="$COSMOS" run_with_timeout 180 "$CLJ" -M:mcp 2>/dev/null || true)"
case "$SMOKE" in
  *'"result"'*':topos'*) ok "the MCP surface answered: $(printf '%s' "$SMOKE" | cut -c1-160)…" ;;
  *) die "the MCP surface did not answer a kb_stats call — run it by hand:
       echo '{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"kb_stats\",\"arguments\":{}}}' | KB_COSMOS=$COSMOS clojure -M:mcp" ;;
esac

# --- next steps ---------------------------------------------------------------------------------
if [ -f "$COSMOS" ]; then
  ok "the client config below points at a cosmos that EXISTS ($COSMOS)"
else
  warn "no cosmos at $COSMOS — the config below is correct but that file does not exist yet."
  echo "       Build this repo's own with --with-dogfood, or point KB_COSMOS at your own store."
fi

cat <<EOF

$(printf '\033[1m== installed\033[0m')

  Point an MCP client at the stdio server (Claude Desktop, Claude Code, any MCP host):

    {
      "mcpServers": {
        "knowledgebase": {
          "command": "clojure",
          "args": ["-M:mcp"],
          "cwd": "$ROOT",
          "env": { "KB_COSMOS": "$COSMOS" }
        }
      }
    }

  Or serve the streamable-HTTP transport (path /mcp) for remote clients:

    KB_HTTP_HOST=0.0.0.0 KB_HTTP_PORT=8080 KB_AUTH_TOKEN=\$(openssl rand -hex 24) \\
    KB_COSMOS=$COSMOS clojure -M -e '(require (quote knowledgebase.transport.http)) ((resolve (quote knowledgebase.transport.http/-main)))'
    # a non-loopback bind is REFUSED without KB_AUTH_TOKEN, by design

  Containers (see Dockerfile, deploy/k8s.yaml):

    podman build -t knowledgebase . && podman run -p 8080:8080 -e KB_AUTH_TOKEN=\$(openssl rand -hex 24) knowledgebase
    kubectl apply -f deploy/k8s.yaml     # edit the Secret first — the token is not baked into the image

  Tests and the guide:

    clojure -M:test                      # the whole suite
    docs/GUIDE.md                        # zero to a working cosmos
    docs/MCP.md                          # the tool catalogue
    docs/DOGFOOD.md                      # the loop that keeps a real cosmos alive
EOF
