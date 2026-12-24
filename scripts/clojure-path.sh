# Puts the Clojure CLI on PATH for a launcher, without assuming $HOME is the
# operator's home. SOURCED by bin/cosmos and scripts/clojure-mcp-start.sh.
#
# WHY THIS EXISTS: both launchers used to prepend "$HOME/tools/clojure/bin"
# unconditionally. $HOME is the INVOKING process's home, and a rig seat's is
# under ~/.openrig/state/omp/<session> (a service account or a container user
# is the same case), so the prepend pointed at nothing and the launcher died
# with `exec: clojure: not found` even though the operator's install is right
# there. Resolution order:
#
#   1. KB_CLOJURE_BIN        explicit override: the DIRECTORY holding `clojure`
#   2. an existing PATH      the caller's own choice is never shadowed
#   3. $HOME/tools/clojure/bin
#   4. the invoking ACCOUNT's home from the passwd database -- never $HOME,
#      because that is exactly the variable a seat redirects
#   5. loud refusal, exit 127 (bash's own "command not found" status, so a
#      launcher environment failure stays distinguishable from the CLI's
#      documented 0/1/2/3/4 contract)
#
# Callers must already have `set -euo pipefail` if they want it; this file
# installs neither.

# The invoking account's home directory, from the account database rather than
# the environment. getent is glibc; dscl is macOS. Empty when neither answers.
kb_account_home() {
  local user home
  user="$(id -un 2>/dev/null)" || return 0
  [ -n "$user" ] || return 0
  if command -v getent >/dev/null 2>&1; then
    home="$(getent passwd "$user" 2>/dev/null | cut -d: -f6)"
  elif command -v dscl >/dev/null 2>&1; then
    home="$(dscl . -read "/Users/$user" NFSHomeDirectory 2>/dev/null | awk '{print $2}')"
  fi
  [ -n "${home:-}" ] && printf '%s\n' "$home"
  return 0
}

kb_resolve_clojure() {
  local cand="${KB_CLOJURE_BIN:-}" acct=""
  if [ -n "$cand" ]; then
    PATH="$cand:$PATH"
  elif command -v clojure >/dev/null 2>&1; then
    : # already reachable; do not shadow the caller's install
  elif [ -x "${HOME:-}/tools/clojure/bin/clojure" ]; then
    PATH="$HOME/tools/clojure/bin:$PATH"
  else
    acct="$(kb_account_home)"
    if [ -n "$acct" ] && [ -x "$acct/tools/clojure/bin/clojure" ]; then
      PATH="$acct/tools/clojure/bin:$PATH"
    fi
  fi
  export PATH

  if ! command -v clojure >/dev/null 2>&1; then
    [ -n "$acct" ] || acct="$(kb_account_home)"
    {
      echo "cannot find the Clojure CLI ('clojure')."
      echo "  looked on the current PATH, in \$KB_CLOJURE_BIN${KB_CLOJURE_BIN:+ (set to $KB_CLOJURE_BIN)},"
      echo "  in \$HOME/tools/clojure/bin (HOME=$HOME),"
      if [ -n "$acct" ]; then
        echo "  and in the account home of $(id -un): $acct/tools/clojure/bin"
        echo "  remedy: put clojure on PATH, or point KB_CLOJURE_BIN at the directory holding it:"
        echo "    KB_CLOJURE_BIN=$acct/tools/clojure/bin $0 ..."
      else
        echo "  and in the account home of $(id -un), which could not be resolved here."
        echo "  remedy: put clojure on PATH, or point KB_CLOJURE_BIN at the directory holding it:"
        echo "    KB_CLOJURE_BIN=<dir-with-clojure> $0 ..."
      fi
    } >&2
    exit 127
  fi
}
