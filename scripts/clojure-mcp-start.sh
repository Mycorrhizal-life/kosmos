#!/usr/bin/env bash
# Launches clojure-mcp (bhauman) attached to this project's nREPL.
#   - :cli-assist profile keeps native edit tools primary; clojure-mcp
#     supplies REPL + paren-safe structural editing as fallback.
#   - :start-nrepl-cmd auto-spawns `clojure -M:nrepl` from THIS project dir
#     and discovers its port (see :nrepl alias in deps.edn).
#   - the PATH fix-up lives in scripts/clojure-path.sh, so a seat whose $HOME
#     is not the operator's still finds the Clojure CLI.
set -euo pipefail
here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=clojure-path.sh
. "$here/clojure-path.sh"
kb_resolve_clojure
cd "$here/.."
exec clojure -Tmcp start :config-profile :cli-assist :start-nrepl-cmd '["clojure" "-M:nrepl"]'
