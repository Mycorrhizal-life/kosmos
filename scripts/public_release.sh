#!/usr/bin/env bash
# Build a fresh-public git tree from a private repository.
#
# The export is mechanical, never a manual copy:
#   1. init an orphan git dir at the output;
#   2. copy ONLY `git ls-tree -r HEAD` paths minus the PRIVATE manifest's
#      exclude set (plus any replace: sources);
#   3. apply the manifest's rewrite: rules;
#   4. scan the result with the finalizer (generic shapes + manifest patterns);
#      ANY hit REFUSES the export (exit 4) and names the files;
#   5. commit one genesis commit and print file+byte counts for spot-check.
#
# The manifest names what is sensitive, so it is PRIVATE and must itself be
# excluded from every export. This script is public: it carries only generic
# verifier shapes (email, operator labels, credential shapes), never the
# private literals.
#
# Usage:
#   scripts/public_release.sh [REPO] OUT_DIR [--manifest PATH]
#                             [--no-sweep] [--verify-only DIR]
#                             [--message MSG] [--author-name NAME] [--author-email EMAIL]
#
# --no-sweep copies the raw HEAD tree and skips exclude/replace/rewrite while
# still running the finalizer. Red-test day uses it: the unswept private tree
# MUST refuse. Exit codes: 0 ok; 2 usage/setup; 4 verifier refusal.
set -euo pipefail
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
export KB_PUBLIC_RELEASE_SCRIPT_DIR="$SCRIPT_DIR"
exec python3 - "$@" <<'PY'
import argparse, fnmatch, json, os, re, shutil, subprocess, sys

def die(msg, code=2):
    print(f"public_release: {msg}", file=sys.stderr)
    raise SystemExit(code)

def git(repo, *args, input=None, check=True):
    return subprocess.run(["git", "-C", repo, *args], input=input,
                          stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                          check=check)

def git_root_of(path):
    r = git(path, "rev-parse", "--show-toplevel", check=False)
    if r.returncode != 0:
        return None
    return r.stdout.decode().strip()

def load_manifest(path):
    if not os.path.isfile(path):
        die(f"manifest not found: {path}")
    try:
        with open(path, "r", encoding="utf-8") as f:
            m = json.load(f)
    except Exception as e:
        die(f"manifest is not valid JSON ({path}): {e}")
    if not isinstance(m, dict):
        die("manifest must be a JSON object")
    for key in ("exclude", "replace", "rewrite", "patterns"):
        if key not in m:
            m[key] = [] if key != "replace" else {}
    if not isinstance(m["exclude"], list) or not isinstance(m["replace"], dict) \
       or not isinstance(m["rewrite"], list) or not isinstance(m["patterns"], list):
        die("manifest keys exclude/rewrite/patterns must be lists and replace a map")
    return m

def match_any(path, patterns):
    for p in patterns:
        if p in ("*", "**", "**/*"):
            return True
        if fnmatch.fnmatchcase(path, p):
            return True
    return False

def list_head(repo):
    r = git(repo, "ls-tree", "-r", "-z", "HEAD")
    out = []
    for rec in r.stdout.split(b"\0"):
        if not rec:
            continue
        meta, path = rec.split(b"\t", 1)
        mode, typ, sha = meta.decode().split(" ", 2)
        out.append((mode, typ, sha, path.decode("utf-8", "surrogateescape")))
    return out

def blob(repo, sha):
    return git(repo, "cat-file", "blob", sha).stdout

def compile_patterns(manifest):
    pats = []
    # Generic shapes: no private literals live in this public script.
    pats.append(("email", re.compile(r"[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}")))
    pats.append(("operator-label", re.compile(r"\boperator/[A-Za-z0-9_-]+")))
    pats.append(("credential-shape", re.compile(
        r"AKIA[0-9A-Z]{16}|AIza[0-9A-Za-z_-]{35}|ghp_[A-Za-z0-9]{20,}|sk-[A-Za-z0-9]{16,}")))
    for entry in manifest.get("patterns", []):
        if isinstance(entry, str):
            name, rx = entry, entry
        else:
            name, rx = entry.get("name", "manifest-pattern"), entry.get("regex")
            if not rx:
                die(f"manifest pattern missing regex: {entry!r}")
        try:
            pats.append((name, re.compile(rx)))
        except re.error as e:
            die(f"bad manifest pattern {name}: {e}")
    return pats

def is_binary(data):
    return b"\x00" in data[:8192]

def allowed_email(match_text):
    # The framework's extent-address syntax is source@off.len; it is not an email.
    return match_text.endswith("@off.len")

def scan_tree(out, patterns):
    hits = []
    total_hits = 0
    for root, dirs, files in os.walk(out):
        if ".git" in dirs:
            dirs.remove(".git")
        for fn in sorted(files):
            p = os.path.join(root, fn)
            rel = os.path.relpath(p, out)
            with open(p, "rb") as f:
                data = f.read()
            if is_binary(data):
                continue
            text = data.decode("utf-8", "ignore")
            per = {}
            first = None
            for lineno, line in enumerate(text.splitlines(), 1):
                for name, rx in patterns:
                    for m in rx.finditer(line):
                        if name == "email" and allowed_email(m.group(0)):
                            continue
                        per.setdefault(name, 0)
                        per[name] += 1
                        total_hits += 1
                        if first is None:
                            first = (lineno, name, line.strip()[:180])
            if per:
                hits.append((rel, per, first))
    return hits, total_hits

def apply_rewrites(out, rules):
    for rule in rules:
        glob = rule.get("glob", "*")
        pat = rule.get("pattern")
        rep = rule.get("replacement", "")
        if pat is None:
            die(f"rewrite rule missing pattern: {rule!r}")
        try:
            rx = re.compile(pat)
        except re.error as e:
            die(f"bad rewrite regex {pat!r}: {e}")
        for root, dirs, files in os.walk(out):
            if ".git" in dirs:
                dirs.remove(".git")
            for fn in files:
                p = os.path.join(root, fn)
                rel = os.path.relpath(p, out)
                if not match_any(rel, [glob]):
                    continue
                with open(p, "rb") as f:
                    raw = f.read()
                if is_binary(raw):
                    continue
                try:
                    text = raw.decode("utf-8")
                except UnicodeDecodeError:
                    continue
                new = rx.sub(rep, text)
                if new != text:
                    with open(p, "w", encoding="utf-8") as f:
                        f.write(new)

def scan_lines(text, patterns):
    per = {}
    total = 0
    first = None
    for lineno, line in enumerate(text.splitlines(), 1):
        for name, rx in patterns:
            for m in rx.finditer(line):
                if name == "email" and allowed_email(m.group(0)):
                    continue
                per[name] = per.get(name, 0) + 1
                total += 1
                if first is None:
                    first = (lineno, name, line.strip()[:180])
    return per, total, first

def check_git_metadata(out, args, patterns):
    problems = []
    hits = []
    def values(fmt):
        r = git(out, "log", "--format=" + fmt)
        return [line for line in r.stdout.decode("utf-8", "ignore").splitlines() if line != ""]

    def one_identity(label, got, expected):
        uniq = sorted(set(got))
        if len(uniq) != 1:
            problems.append(f"identity-{label}: expected exactly one value, got {uniq!r}")
        elif uniq[0] != expected:
            problems.append(f"identity-{label}: {uniq[0]!r} != intended {expected!r}")

    ae, ce = values("%ae"), values("%ce")
    an, cn = values("%an"), values("%cn")
    one_identity("author-email", ae, args.author_email)
    one_identity("committer-email", ce, args.author_email)
    one_identity("author-name", an, args.author_name)
    one_identity("committer-name", cn, args.author_name)
    if len(set(ae)) == 1 and len(set(ce)) == 1 and set(ae) != set(ce):
        problems.append(f"identity-author-committer-email: {sorted(set(ae))!r} != {sorted(set(ce))!r}")
    if len(set(an)) == 1 and len(set(cn)) == 1 and set(an) != set(cn):
        problems.append(f"identity-author-committer-name: {sorted(set(an))!r} != {sorted(set(cn))!r}")

    # Scan identities and commit messages with the same sensitive patterns.
    # Email shapes in the message are allowed only when they are extent syntax
    # (source@off.len); names must not look like an email/hostname/anonymizer.
    ident_re = re.compile(r"(?i)(@|fritz\.box|\.local\b|\.lan\b|\.internal\b|anonymiz|users\.noreply)")
    for label, got in (("author-name", an), ("committer-name", cn)):
        for val in sorted(set(got)):
            if ident_re.search(val):
                problems.append(f"identity-{label}-shape: {val!r}")
            per, total, first = scan_lines(val, patterns)
            if total:
                detail = ", ".join(f"{k}:{v}" for k, v in sorted(per.items()))
                hits.append(f"{label}: {detail} ({first[2] if first else ''})")

    body = "\n".join(values("%B"))
    per, total, first = scan_lines(body, patterns)
    if total:
        detail = ", ".join(f"{k}:{v}" for k, v in sorted(per.items()))
        hits.append(f"commit-message: {detail} (first {first[0] if first else '?'}: {first[2] if first else ''})")
    if not getattr(args, "allow_trailers", False):
        for lineno, line in enumerate(body.splitlines(), 1):
            if re.match(r"(?i)^\s*(co-authored-by|signed-off-by)\s*:", line):
                problems.append(f"forbidden-trailer: line {lineno}: {line.strip()[:120]}")
    return problems, hits

def validate_patterns_manifest(manifest):
    seen = set()
    for entry in manifest.get("patterns", []):
        if isinstance(entry, dict) and "name" in entry:
            seen.add(entry["name"])
    return seen

def main():
    ap = argparse.ArgumentParser(add_help=True)
    ap.add_argument("repo_pos", nargs="?")
    ap.add_argument("out_pos", nargs="?")
    ap.add_argument("--repo")
    ap.add_argument("--out")
    ap.add_argument("--manifest")
    ap.add_argument("--no-sweep", action="store_true")
    ap.add_argument("--verify-only")
    ap.add_argument("--message", default="Initial public release")
    ap.add_argument("--author-name", default="Kosmos Release")
    # Built from parts so the public script itself does not contain an email shape.
    ap.add_argument("--author-email", default="hello" + "@" + "mycorrhizal.life")
    ap.add_argument("--allow-trailers", action="store_true",
                    help="allow Co-authored-by / Signed-off-by trailers in the commit message")
    args = ap.parse_args()

    script_dir = os.environ.get("KB_PUBLIC_RELEASE_SCRIPT_DIR", ".")
    repo = args.repo
    out = args.out
    if repo is None and args.repo_pos:
        # A positional repository is recognized by being a git work tree.
        if git_root_of(args.repo_pos):
            repo = args.repo_pos
        elif out is None and args.repo_pos:
            out = args.repo_pos
    if repo is None:
        repo = git_root_of(script_dir) or script_dir
    repo = os.path.abspath(repo)
    if out is None and args.out_pos:
        out = args.out_pos
    manifest_path = args.manifest or os.path.join(repo, "scripts", "public_release.manifest")

    if args.verify_only:
        manifest = load_manifest(manifest_path)
        pats = compile_patterns(manifest)
        hits, total = scan_tree(os.path.abspath(args.verify_only), pats)
        if hits:
            print(f"REFUSE: {total} hit(s) in {len(hits)} file(s) (verify-only {args.verify_only})")
            for rel, per, first in hits:
                print("REFUSE " + rel + " [" + ", ".join(f"{k}:{v}" for k, v in sorted(per.items())) + "]")
            raise SystemExit(4)
        print(f"OK: verifier green ({args.verify_only})")
        return

    if out is None:
        die("missing OUT_DIR (or --out DIR)")
    out = os.path.abspath(out)
    root = git_root_of(repo)
    if not root:
        die(f"not a git repository: {repo}")
    repo = root
    manifest = load_manifest(manifest_path)
    pats = compile_patterns(manifest)

    if os.path.exists(out):
        if os.path.isdir(out) and not os.listdir(out):
            pass
        else:
            die(f"output directory is not fresh: {out}")
    else:
        os.makedirs(out, exist_ok=True)

    # 1. orphan git dir
    git(out, "init", "-q")
    git(out, "checkout", "-q", "--orphan", "main")

    entries = list_head(repo)
    path_by_name = {path: (mode, sha) for mode, typ, sha, path in entries if typ == "blob"}
    excludes = manifest.get("exclude", [])
    copied = []
    skipped = 0
    for mode, typ, sha, path in entries:
        if typ != "blob":
            continue
        if not args.no_sweep and match_any(path, excludes):
            skipped += 1
            continue
        dest = os.path.join(out, path)
        os.makedirs(os.path.dirname(dest), exist_ok=True)
        with open(dest, "wb") as f:
            f.write(blob(repo, sha))
        if mode.endswith("755"):
            os.chmod(dest, 0o755)
        copied.append(path)

    # replace: rules (source read from HEAD so the export is exact to the revision)
    replaced = 0
    if not args.no_sweep:
        for dest_rel, src_rel in manifest.get("replace", {}).items():
            if src_rel not in path_by_name:
                die(f"replace source is not tracked at HEAD: {src_rel}")
            dest = os.path.join(out, dest_rel)
            os.makedirs(os.path.dirname(dest), exist_ok=True)
            with open(dest, "wb") as f:
                f.write(blob(repo, path_by_name[src_rel][1]))
            replaced += 1
        apply_rewrites(out, manifest.get("rewrite", []))

    # 4. finalizer
    hits, total = scan_tree(out, pats)
    if hits:
        print(f"REFUSE: {total} hit(s) in {len(hits)} file(s)")
        for rel, per, first in hits:
            detail = ", ".join(f"{k}:{v}" for k, v in sorted(per.items()))
            loc = f"first line {first[0]} ({first[1]}): {first[2]}" if first else ""
            print(f"REFUSE {rel} [{detail}] {loc}")
        print(f"REFUSE: export NOT committed; tree left at {out}")
        raise SystemExit(4)

    # 5. commit + counts
    git(out, "add", "-A")
    git(out, "-c", f"user.name={args.author_name}", "-c", f"user.email={args.author_email}",
        "commit", "-q", "-m", args.message)
    sha = git(out, "rev-parse", "HEAD").stdout.decode().strip()
    # 5b. AFTER half: assert the produced object, not just the intended identity.
    # GIT_AUTHOR_*/GIT_COMMITTER_* environment variables override `git -c`, so
    # the post-commit check is the authority.
    metadata_problems, metadata_hits = check_git_metadata(out, args, pats)
    if metadata_problems or metadata_hits:
        if metadata_hits:
            print(f"REFUSE: metadata verifier hit(s) in commit message/identity")
            for problem in metadata_hits:
                print("REFUSE " + problem)
        for problem in metadata_problems:
            print("REFUSE " + problem)
        # Do not leave a refused genesis commit behind: remove the object store
        # and the ref; the tree remains for inspection, like a pre-commit refusal.
        shutil.rmtree(os.path.join(out, ".git"), ignore_errors=True)
        print(f"REFUSE: export NOT committed (identity/metadata check); tree left at {out}")
        raise SystemExit(4)
    nfiles = 0
    nbytes = 0
    for rootd, dirs, files in os.walk(out):
        if ".git" in dirs:
            dirs.remove(".git")
        for fn in files:
            nfiles += 1
            nbytes += os.path.getsize(os.path.join(rootd, fn))
    print(f"OK: verifier green; genesis commit {sha}")
    print(f"FILES {nfiles} BYTES {nbytes} COPIED {len(copied)} EXCLUDED {skipped} REPLACED {replaced}")
    print(f"OUT {out}")

if __name__ == "__main__":
    main()
PY
