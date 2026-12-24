#!/usr/bin/env python3
"""Case-data gate — deterministic, structural.

Rule enforced (docs/research/hartig-design.md): an investigation lives ONLY in
its cosmos. Identifying values (names, org names, case figures, case paths)
NEVER enter this repository — not as text, and not as the gate's own pattern
list. So the gate hardcodes only STRUCTURAL patterns (64-hex ids, figure-shaped
strings near filing vocabulary) and loads case-specific values from a
file OUTSIDE the repo: $KB_GATE_PATTERNS (default ~/intel-research/gate/
case-patterns.json). That file is part of the case, which is exactly where the
case data belongs. If the patterns file is absent, structural checks still run.

Exit 1 with every offending site named, so it can run as a pre-commit gate.
"""
import json
import os
import re
import subprocess
import sys

STRUCTURAL_PATTERNS = [
    # A MODEL PIN (`name@<64-hex>`: bge-m3@f0761313…) is a digest but not a topos or case value - it is the
    # advertised identity of an embedding model, and the negative lookbehind keeps it out while any bare
    # 64-hex (topos) is still flagged. Resolved 2026-12-20 after the gate refused mcp_test.clj on a pin.
    (r'(?<!@)\b[0-9a-f]{64}\b', '64-hex id (topos/digest) in authored prose'),
    (r'\b(?:\$|€|£)\d[\d,]{4,}', 'bare currency figure'),
    (r'\b\d{2}-\d{7}\b', 'EIN-shaped identifier'),
]

PATTERNS_FILE = os.environ.get(
    'KB_GATE_PATTERNS',
    os.path.expanduser('~/intel-research/gate/case-patterns.json'))


def case_patterns():
    try:
        with open(PATTERNS_FILE, encoding='utf-8') as f:
            data = json.load(f)
        out = []
        for case in data.get('cases', []):
            for v in case.get('values', []):
                out.append((re.escape(v), f'case value: {case.get("case", "?")}'[:60]))
        return out
    except FileNotFoundError:
        return []
    except (OSError, ValueError) as e:
        print(f'case-data gate: patterns file unreadable ({e}); structural only', file=sys.stderr)
        return []


def changed_text_files():
    if '--all-history' in sys.argv:
        # every blob that ever existed: git rev-list --objects + cat-file batch
        # is the full sweep check; we approximate with the files of every commit.
        out = subprocess.run(['git', 'log', '--pretty=format:', '--name-only'],
                             capture_output=True, text=True).stdout
        return sorted({f for f in out.split()
                       if f.endswith(('.md', '.clj', '.py', '.edn', '.yaml', '.json'))})
    # TRACKED-WITH-CHANGES **AND UNTRACKED**. A new file is the most likely way case data reaches the repo,
    # and `git diff HEAD` cannot see it at all - so a gate built only from that would pass the one case that
    # matters most. Both lists are unioned before the suffix filter.
    tracked = subprocess.run(['git', 'diff', '--name-only', 'HEAD'],
                             capture_output=True, text=True).stdout.split()
    untracked = subprocess.run(['git', 'ls-files', '--others', '--exclude-standard'],
                               capture_output=True, text=True).stdout.split()
    return [f for f in sorted(set(tracked) | set(untracked))
            if f.endswith(('.md', '.clj', '.py', '.edn', '.yaml', '.json'))
            and os.path.exists(f)]


def main():
    allh = '--all-history' in sys.argv
    # History mode sweeps CASE VALUES ONLY: structural patterns (64-hex ids,
    # figures) legitimately predate the case lane — board topoi, EINs in
    # documentation, commit sha references. Rewriting the whole history for
    # generic hex would be collateral damage, not privacy.
    patterns = case_patterns() if allh else STRUCTURAL_PATTERNS + case_patterns()
    hits = []
    for f in changed_text_files():
        if allh:
            # read each file at EVERY commit where it changed, not just HEAD
            shas = subprocess.run(['git', 'log', '--pretty=%H', '--', f],
                                  capture_output=True, text=True).stdout.split()
            blobs = []
            for sha in shas:
                r = subprocess.run(['git', 'show', f'{sha}:{f}'],
                                   capture_output=True, text=True)
                if r.returncode == 0:
                    blobs.append((sha[:8], r.stdout))
            for sha8, text in blobs:
                for i, line in enumerate(text.splitlines(), 1):
                    for pat, why in patterns:
                        if re.search(pat, line):
                            hits.append((f'{f}@{sha8}', i, why, line.strip()[:70]))
            continue
        try:
            text = open(f, encoding='utf-8').read()
        except (OSError, UnicodeDecodeError):
            continue
        for i, line in enumerate(text.splitlines(), 1):
            for pat, why in patterns:
                if re.search(pat, line):
                    hits.append((f, i, why, line.strip()[:70]))
    if hits:
        print('CASE-DATA GATE: refusing — values from the case found in the repo:')
        for f, i, why, snippet in hits:
            print(f'  {f}:{i}  [{why}]  {snippet}')
        print('The case lives in its cosmos and its patterns file, not in git.')
        return 1
    if '--all-history' in sys.argv:
        msgs = subprocess.run(['git', 'log', '--pretty=%H %s%n%b'],
                              capture_output=True, text=True).stdout
        for pat, why in patterns:
            for m in re.finditer(pat, msgs):
                line = msgs[max(0, m.start()-40):m.end()+40].replace('\n', ' ')
                hits.append(('commit-messages', 0, why, line[:70]))
        if hits:
            print('CASE-DATA GATE: refusing — case values in COMMIT MESSAGES:')
            for f, i, why, snippet in hits[:20]:
                print(f'  {why}: ...{snippet}...')
            return 1
    loaded = case_patterns()
    if loaded:
        print(f'case-data gate: clean ({len(loaded)} case values loaded from outside the repo)')
        return 0
    # ABSENCE MUST NOT RENDER AS SUCCESS. Without the patterns file only the STRUCTURAL checks ran, and a
    # bare "clean" would read exactly like a full pass - the shape this repo keeps paying for. The qualifier
    # is printed always; --strict turns it into a refusal for CI, where the file is supposed to exist.
    print('case-data gate: clean [STRUCTURAL ONLY: no case patterns loaded] - '
          f'checked {len(STRUCTURAL_PATTERNS)} structural patterns; the case-specific half did NOT run '
          f'because {PATTERNS_FILE} is absent or empty')
    if '--strict' in sys.argv:
        print('CASE-DATA GATE: refusing in --strict mode - the case patterns file is required here, and a '
              'structural-only pass is not a case-data verdict.', file=sys.stderr)
        return 2
    return 0


if __name__ == '__main__':
    sys.exit(main())
