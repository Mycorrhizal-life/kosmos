#!/bin/sh
# The director's loop, run through rig.
#
# This is the OPERATIONAL SUBSET: create a work item, assign it to a seat,
# update it, close it, and list what is open. It is not the manual — run
# `rig queue <verb> --help` for the full surface.
#
# One-source-of-truth mapping (docs/research/rig-integration.md):
#   the narrative   -> AGENTS.md handoffs, docs/ROADMAP.md, docs/DOGFOOD.md
#   acceptance state-> missions/workstreams/slices/<slug>/PROGRESS.md  (markdown, in git)
#   the operational book -> rig's queue (a qitem = who owes the next step), THIS script
#   content/record  -> the cosmos board (docs/research/rig-integration.md §5)
# A qitem row never restates the narrative: it names its mission/slice and links out.
#
# Requires: the daemon running (`rig status`), and the `knowledgebase` rig
# materialized (`rig import rig/knowledgebase.rig.yaml --materialize-only`).
# Every create uses a FIXED --id, so re-running retries the same create instead
# of minting new work.
#
# Usage:  sh scripts/rig_director_loop.sh            # the whole loop, raw output
#         sh scripts/rig_director_loop.sh list       # only read the board
set -u

WS="$(cd "$(dirname "$0")/.." && pwd)"
cd "$WS" || exit 1
RIG="${RIG:-rig}"

RIG_NAME=knowledgebase
INTEGRATOR="direction-integrator@$RIG_NAME"
SEAT_CLI="workstreams-cli-extraction@$RIG_NAME"
SEAT_CORPUS="workstreams-corpus@$RIG_NAME"
SEAT_DIRECTOR="director@$RIG_NAME"

say() { printf '\n===== %s =====\n' "$1"; }
# run: print the command, then its output, then its exit status. `$?` is read
# immediately after the command — never after a pipe, which would report the
# pipeline's last stage instead.
run()  { printf '$ %s\n' "$*"; "$@" 2>&1; printf '[exit %s]\n' "$?"; }
# as_seat: the daemon derives the queue actor from OPENRIG_SESSION_NAME, so a
# transition made on a seat's behalf sets it. (`rig queue update --actor` reads
# as "deprecated, ignored" in --help but the command REFUSES to run without
# OPENRIG_SESSION_NAME outside a managed session: run with --actor and it still
# says "--actor is required when OPENRIG_SESSION_NAME is not set".)
as_seat() { seat="$1"; shift; printf '$ OPENRIG_SESSION_NAME=%s %s\n' "$seat" "$*";
            OPENRIG_SESSION_NAME="$seat" "$@" 2>&1; printf '[exit %s]\n' "$?"; }

board() {
  say "THE BOARD — what is open (the human view)"
  run "$RIG" queue list
  say "THE BOARD — the same rows, machine-readable"
  run "$RIG" queue list --json
  say "AND THE FILE ITSELF (no CLI needed, no daemon round-trip)"
  printf 'path : ~/.openrig/openrig.sqlite   (SQLite, WAL; read-only)\n'
  printf 'table: queue_items     (one row per work item)\n'
  printf 'table: queue_transitions (the append-only audit log)\n'
  printf 'read : read ~/.openrig/openrig.sqlite:queue_items\n'
}

if [ "${1:-}" = "list" ]; then board; exit 0; fi

say "0. the seats this loop assigns to (materialized, not launched)"
run "$RIG" ps --nodes --rig "$RIG_NAME" --json

say "0b. the book of work the rows point at (markdown, in git)"
run "$RIG" scope mission ls --workspace "$WS" --json
run "$RIG" scope slice ls --workspace "$WS" --json

say "1. CREATE — one row per live workstream, each with a fixed id"

run "$RIG" queue create \
  --id kb-cli-extraction-phase-b \
  --source "$INTEGRATOR" --destination "$SEAT_CLI" \
  --mission workstreams --slice cli-extraction \
  --summary "CLI extraction, Phase B — in flight in its own git worktree" \
  --body-file - --json <<'EOF'
Workstream: CLI extraction — slice workstreams/01-cli-extraction (KB.1.0.0.1).
Seat that owes it: workstreams-cli-extraction@knowledgebase.
Domain: the CLI surface and its tests, in its own git worktree.

State: Phase B is in flight.

Close it when: the slice's PROGRESS.md acceptance is met from a clean
`git archive`, and the commit lands with an explicit pathspec. Record the
outcome in the slice's PROGRESS.md — not in this row.
EOF

run "$RIG" queue create \
  --id kb-corpus-store-restore \
  --source "$INTEGRATOR" --destination "$SEAT_CORPUS" \
  --mission workstreams --slice corpus \
  --summary "Corpus store restore — in flight; the dogfood store is being rebuilt" \
  --body-file - --json <<'EOF'
Workstream: Corpus — slice workstreams/06-corpus (KB.1.0.0.6).
Seat that owes it: workstreams-corpus@knowledgebase.
Domain: the derived dogfood store and its builders.

State: the store is being rebuilt, so target/kb-dogfood/cosmos.edn must not be
read by another session while the rebuild runs.

Close it when: the sanctioned sequence has finished and the census line names
the corpus composition it counted (`scripts/kb_census.clj`, the F33 rule).
EOF

run "$RIG" queue create \
  --id kb-rig-integration \
  --source "$INTEGRATOR" --destination "$INTEGRATOR" \
  --mission workstreams \
  --summary "Integrate rig with the repository and with the cosmos (this work)" \
  --body-file - --json <<'EOF'
Workstream: the rig integration itself — this session's own work.
Seat that owes it: direction-integrator@knowledgebase.

Deliverable: docs/research/rig-integration.md (recon, one-source-of-truth
decision and its drift risk, the board as piece/syndesmos/arrangement, the
demonstrated acceptance), plus scripts/rig_board_demo.py and this loop.
EOF

say "2. ASSIGN — the destination IS the assignment; read the row back"
run "$RIG" queue show kb-rig-integration --full --json

say "3. UPDATE — claim, then append a note (a note without --state never moves the row)"
as_seat "$INTEGRATOR" "$RIG" queue claim kb-rig-integration
as_seat "$INTEGRATOR" "$RIG" queue update kb-rig-integration \
  --note "board demo green: 37/37 checks on target/rig-board/cosmos.edn" --json

say "3b. the in-flight rows are claimed at their own seats"
as_seat "$SEAT_CLI"    "$RIG" queue claim kb-cli-extraction-phase-b
as_seat "$SEAT_CORPUS" "$RIG" queue claim kb-corpus-store-restore

say "4. THE DIRECTOR'S TWO DECISIONS — parked on the human gate, not answered here"
run "$RIG" queue create \
  --id kb-decision-corpus-floor \
  --source "$INTEGRATOR" --destination "$SEAT_DIRECTOR" \
  --mission workstreams --slice retrieval --gate human --priority urgent \
  --evidence-ref docs/research/corpus-floor.md \
  --summary "Decision: implement the not-in-this-corpus floor, and at what value?" \
  --body-file - --json <<'EOF'
Decision owed by: the director.
Evidence: docs/research/corpus-floor.md (measured 2026-10-16; the feature was
decided, no floor is implemented anywhere).
The measurement: pooled AUC of the top-1 cosine as an answerable-vs-unanswerable
discriminator 0.841 (623 answerable vs 1,246 out-of-corpus); split, the
cross-dataset pairs score 0.724 / 0.779 while the unrelated corpus scores
0.927 / 0.934; in-corpus top-1 median 0.7892 vs out-of-corpus 0.6727, with the
two ranges overlapping.
The question: is a floor implemented at all, at which value, and where — a flag
on the response, or a default that changes ranking? The memo says the numbers
decide where the floor goes; they do not decide whether to pay for it.
EOF

run "$RIG" queue create \
  --id kb-decision-hybrid-membership \
  --source "$INTEGRATOR" --destination "$SEAT_DIRECTOR" \
  --mission workstreams --slice retrieval --gate human --priority urgent \
  --evidence-ref docs/research/cosmos-surface-probes.md \
  --summary "Decision: is hybrid-vs-lexical membership divergence acceptable residual?" \
  --body-file - --json <<'EOF'
Decision owed by: the director.
Evidence: docs/research/cosmos-surface-probes.md §2 (F1/F2/F4).
What was found: hybrid(N) was not a prefix of hybrid(M>N) and could answer 0
where a match existed in both legs; the fusion is an intersection over topoi
present in BOTH lists, with a pass-through when one leg is empty. The owner's
uncommitted fix fetches both legs complete. Residual after it: with
lexical_policy=or|bm25 at limit 10 the hybrid hits drop 3-6 of the lexical
top-10, and the MEMBERSHIP still silently differs from the lexical leg.
The question: is that residual acceptable (counts match, membership diverges),
or must membership divergence be flagged or removed? Nothing was changed by the
probe — this is a call, not a bug report.
EOF

say "5. CLOSE — a terminal state, with the reason the loop needs"
as_seat "$INTEGRATOR" "$RIG" queue update kb-rig-integration \
  --state done --closure-reason no-follow-on \
  --note "recon, design, board demo and the director's loop delivered; findings recorded" --json

say "6. THE AUDIT LOG for the item just closed"
run "$RIG" queue transitions kb-rig-integration --json

board
