# History sweep — procedure (maintainer-ordered 2026-11-17, execute in quiet window)

**Scope:** remove case values from repository HISTORY (blobs and commit
messages) for commits that predate the case-data rule. Forward-only state is
already clean; this removes the archive. The gate (`scripts/redact_gate.py
--all-history`, case-values-only mode) defines the target set and verifies the
result — this plan names no value, so it stays safe to keep in git.

## Preconditions (ALL must hold — safety, not convenience)

1. **All lanes quiet**: no live queue rows on knowledgebase/kb-app; rigs down
   (`rig ps` shows 0 running; seats hold working trees — a rewrite under a
   running seat is the shared-index incident this repo's rules exist for).
2. `git fetch` → `git rev-list --left-right --count origin/master...HEAD`
   shows **0 0** (nothing unpushed from any lane to be preserved or rebased;
   any lane work is committed and pushed first).
3. Clean tree (`git status --porcelain` empty except untracked non-tracked
   files that are gitignored).
4. Backup clone exists OUTSIDE the repo (`~/intel-research/backup/kosmos-pre-sweep`
   — full mirror, so the pre-state is recoverable even from local refs).
5. Maintainer said go (this order already stands, but confirm at execution).

## Procedure

1. Generate the replacement rules file OUTSIDE git, deterministically from the
   gate's own patterns source (case values file lives in the intel workspace):
   each value → `<REMOVED-CASE-VALUE>`, plus one rule per value-as-shown in
   commit subjects/bodies. Never commit the rules file.
2. Fresh clone → `git filter-repo --replace-text <rules-file>` (rewrites blobs
   AND messages; filter-repo prunes the old refs itself).
3. Local hygiene: `git reflog expire --expire=now --all && git gc --prune=now
   --aggressive` in the rewritten clone.
4. **Hash re-key map**: filter-repo writes `git-filter-repo-references` —
   keep it in the intel workspace (outside git). Docs and the handoff cite
   today's commit hashes; sweep them with the map (old→new substitution) and
   re-commit — citations stay true.
5. Force-push the rewritten master to the private remote (verify `isPrivate`
   first — it is; this is the ONLY force-push permitted, by explicit order,
   with lanes down and backup held).
6. Verify, in the pushed state: `git -C <fresh clone of origin> python3
   scripts/redact_gate.py --all-history` → **clean**. The gate is the proof,
   not the absence of errors.
7. Update `docs/handoffs/HANDOFF-LOG.md`: sweep done, new tip commit, backup
   location, and the GitHub-retention caveat below.
8. Bring rigs up; every seat resumes against the rewritten origin/master
   (their next `git fetch` is a history change — seats holding stale trees
   need `git checkout master && git reset --hard origin/master`, which is
   exactly the kind of operation that must be a FRESH resume, not mid-lane:
   hence preconditions 1–3).

## Honest limits

- **GitHub-side retention**: even after force-push, old objects can remain
  reachable server-side (cached refs, fork networks, support RESTORE windows)
  until GitHub GC or a support request. The repo is private with one owner
  account; risk is low, not zero. Full erasure = contact GitHub support with
  the old commit hashes if the maintainer wants that belt.
- **Daemon-side state**: the queue rows created before the rule carry case
  paths in their bodies inside the OpenRig DB (`~/.openrig/openrig.sqlite`).
  That store is machine-local case territory — like the cosmos, not git — and
  is out of scope for this sweep; note it so nobody mistakes DB residue for a
  git leak.
- The gate's case-values list must be complete before step 2 — values not in
  the patterns file survive the rewrite silently. Add them from the case
  cosmos itself (names, figures, paths, topoi of the entities admitted), and
  run the gate against the FULL text of today's offending blobs (it already
  lists them) to confirm coverage before executing.

## Trigger

Execute when: the three active rows (Hartig net v0, core slice A, core slice
B) close, their deliverables verified, and the next session-start window
opens. The director runs it in that window and reports the new tip.

## EXECUTED 2026-11-17 — outcome and four gotchas earned

Old tip `5821eca` → NEW TIP `cdb1222` (tag `v0.1.0-cli` re-pointed to
`726ad79`). Backup mirror kept at the pre-sweep path named in this document's
prerequisites. Proof before push: case-insensitive `git grep` over every
commit → 0 content hits; `git log --format='%s %b'` over all commits → 0
message hits; HEAD tree byte-identical to the pre-sweep tip; the gate
`--all-history` green. Seats resuming old sessions: this checkout is
already re-pointed; anywhere else, `git fetch && git reset --hard
origin/master` after stashing local work.

1. **`--replace-text` separator is `==>`, not `==`.** A file of `X==Y` lines
   is parsed as the literal `X==Y`, matches nothing, and exits 0 with
   "Completely finished" — a SILENT NO-OP that looked like a completed
   rewrite. The gate's history mode is what caught it.
2. **`--replace-text` does not touch commit messages.** Messages need
   `--replace-message` with the same file — three case phrases lived in
   commit bodies the first pass left untouched.
3. **Case variants are separate values.** The seat's own forward sanitization
   left fully-lowercased name fixtures and a lowercase search-query string in
   the test file — capitalized literals never match them. Discover with
   `git grep -iE '<alternation of every value lowercased>' $(git rev-list
   --all)` and add every observed variant to the patterns file BEFORE the
   rewrite, not after.
4. **"The tool said it finished" is not verification.** Each of the three
   defects above returned exit 0 with confident output. The only evidence is
   the independent scan of the rewritten objects — before the push, when a
   redo is still free.
