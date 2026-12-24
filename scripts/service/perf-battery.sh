#!/bin/bash
# kosmos performance battery: CLI one-shot vs hub service, local + cross-store
export PATH="$HOME/.local/bin:$PATH:$HOME/tools/clojure/bin"
K=/home/example/KnowledgeBase/target/genome/cosmos.edn
X=/home/example/evolution-cosmos/cosmos.edn
U="/home/example/KnowledgeBase/target/user-cosmos/cosmos.edn"
S=$(ls /run/user/1000/kosmos/966bbefd*.sock 2>/dev/null | head -1)
T() { local label="$1"; shift; local a=$(date +%s%N); "$@" >/dev/null 2>&1; local b=$(date +%s%N); printf "%-34s %7.0f ms\n" "$label" "$(echo "scale=1;($b-$a)/1000000"|bc)"; }
for i in 1 2; do
echo "=== round $i ==="
T "CLI stats (cold boot+load)"            ./bin/cosmos --cosmos "$K" stats
T "CLI search lexical 'rhizomorph'"       ./bin/cosmos --cosmos "$K" search rhizomorph --limit 5
T "CLI cross-resolve koine (lazy)"        ./bin/cosmos --cosmos "$K" resolve "koine:086bda1be73c402cb06629118053139a1610055b56e297a386e22a73431b8716"
[ -n "$S" ] && {
T "HUB stats"          python3 -c "
import sys;sys.path.insert(0,'$HOME/apps/hartig/src')
from hartig.remote import RemoteHost;RemoteHost('$S').call('kb_stats')"
T "HUB search lexical"  python3 -c "
import sys;sys.path.insert(0,'$HOME/apps/hartig/src')
from hartig.remote import RemoteHost;RemoteHost('$S').call('kb_search',query='rhizomorph',limit=5)"
T "HUB cross-resolve"  python3 -c "
import sys;sys.path.insert(0,'$HOME/apps/hartig/src')
from hartig.remote import RemoteHost;RemoteHost('$S').call('kb_resolve',ref='koine:086bda1be73c402cb06629118053139a1610055b56e297a386e22a73431b8716',allow_all=True)"
T "HUB search (big term, warm)" python3 -c "
import sys;sys.path.insert(0,'$HOME/apps/hartig/src')
from hartig.remote import RemoteHost;RemoteHost('$S').call('kb_search',query='doctrine',limit=20,mode='lexical')"
}
done
echo "=== apothiki probe (does the edn->db path exist for CLI?) ==="
ls -la "$U" 2>/dev/null | awk '{print "user-cosmos.edn:", $5, "bytes"}'
ls /home/example/KnowledgeBase/target/user-cosmos/ 2>/dev/null | grep -E "\.db|noema" | head -3
