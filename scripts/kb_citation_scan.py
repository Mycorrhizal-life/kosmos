#!/usr/bin/env python3
"""Past-EOF citation census for this repository's Markdown, pinned to a revision.

WHY (records pass, 2026-10-18). docs-maintainer's audit #1 found 57 citations
across the Markdown that point past the end of the file they name, all in
docs/research notes written before the AGENTS.md split `b5d1d6e`. The rule in
AGENTS.md classifies such an anchor: a HISTORICAL anchor names its revision and
stays; a PRESENT-TENSE claim is re-read against the current blob. This tool
produces the set so the classification can be made on data, not memory.

METHOD (the resolution order is the auditor's, so the counts are comparable).
Walks every tracked Markdown file AT THE GIVEN REVISION (`git show` blobs, never
the working tree), extracts `path.ext:LINE` / `path.ext:LINE-LINE`, and resolves
each path: (1) exact from the repo root; (2) relative to the citing file's
directory; (3) under docs/, docs/research/, docs/handoffs/, src/clojure/,
test/knowledgebase/, scripts/, rig/, missions/workstreams/; (4) unique suffix
match. Multiple suffix hits are counted AMBIGUOUS, never silently picked. A
citation is PAST EOF when its last cited line exceeds the target blob's line
count at the same revision.

USAGE
    python3 -I scripts/kb_citation_scan.py [<rev>] > census.json

`-I` keeps the interpreter out of the invoking directory's import path; this
script is read-only and depends only on the standard library. Its output is one
JSON object: the revision, the corpus counts, and every past-EOF row with the
citing line's text so a reader can classify it without a second lookup.

SCOPE, stated so the number is not over-read: tracked Markdown only (untracked
and ignored trees such as target/ are excluded deliberately), and a `file:line`
token is evidence of a citation, not of the claim's truth. The tool answers
"which anchors are out of range at this revision", nothing else.
"""
import json
import os
import re
import subprocess
import sys

REPO = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))

CITE = re.compile(
    r"(?<![\w/.-])"
    r"((?:\.{0,2}/)?[A-Za-z0-9_][A-Za-z0-9_./-]*\.(?:md|clj|cljc|cljs|edn|sh|py|json|yaml|yml|xml|html|txt|toml|cfg|ini|js|ts))"
    r":(\d+)(?:-(\d+))?"
)

ROOTS = ["", "docs/", "docs/research/", "docs/handoffs/", "src/clojure/",
         "test/knowledgebase/", "scripts/", "rig/", "missions/workstreams/"]


def git(*args):
    return subprocess.run(["git", "-C", REPO, *args], capture_output=True,
                          text=True, check=True).stdout


def main():
    rev = sys.argv[1] if len(sys.argv) > 1 else "HEAD"
    all_files = git("ls-tree", "-r", "--name-only", rev).splitlines()
    md_files = [p for p in all_files if p.endswith(".md")]
    file_set = set(all_files)

    blobs = {}

    def blob_lines(path):
        if path not in blobs:
            try:
                blobs[path] = len(git("show", f"{rev}:{path}").splitlines())
            except subprocess.CalledProcessError:
                blobs[path] = None
        return blobs[path]

    out = {
        "revision": git("rev-parse", rev).strip(),
        "markdown_files": len(md_files),
        "citations_total": 0,
        "resolved_in_range": 0,
        "past_eof": [],
        "ambiguous": 0,
        "unresolved": 0,
        "unresolved_paths": [],
    }

    for src in md_files:
        text = git("show", f"{rev}:{src}")
        for m in CITE.finditer(text):
            raw_path, first = m.group(1), int(m.group(2))
            last = int(m.group(3)) if m.group(3) else first
            out["citations_total"] += 1
            p = raw_path.lstrip("./")
            cand = None
            if p in file_set:
                cand = [p]
            else:
                srcdir = src.rsplit("/", 1)[0] + "/" if "/" in src else ""
                if srcdir + p in file_set:
                    cand = [srcdir + p]
            if cand is None:
                for root in ROOTS:
                    if root + p in file_set:
                        cand = [root + p]
                        break
            if cand is None:
                suffix = [q for q in all_files if q.endswith("/" + p)]
                if len(suffix) == 1:
                    cand = suffix
                elif len(suffix) > 1:
                    out["ambiguous"] += 1
                    continue
                else:
                    out["unresolved"] += 1
                    if len(out["unresolved_paths"]) < 200:
                        out["unresolved_paths"].append(f"{src}: {raw_path}")
                    continue
            target = cand[0]
            n = blob_lines(target)
            if n is None:
                out["unresolved"] += 1
                continue
            if last > n:
                line_no = text.count("\n", 0, m.start()) + 1
                lines = text.splitlines()
                ctx = lines[line_no - 1].strip() if line_no <= len(lines) else ""
                out["past_eof"].append({
                    "src": src, "src_line": line_no,
                    "target": target, "cited_first": first, "cited_last": last,
                    "target_lines": n, "raw": m.group(0),
                    "context": ctx[:400],
                })
            else:
                out["resolved_in_range"] += 1

    out["past_eof_count"] = len(out["past_eof"])
    print(json.dumps(out, indent=2))


if __name__ == "__main__":
    main()
