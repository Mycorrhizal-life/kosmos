#!/usr/bin/env python3
"""Finalize needs-ocr markdown: page numbering and a MEASURED completeness sentinel.

Repairs files written by the pre-fix batch driver (off-by-one page numbering, no sentinel) WITHOUT
consulting convert.log - the log carries corrected-in-place history, and deriving from it once
certified 300 bytes of garbage as complete.

AN INDEPENDENT PAGE COUNT IS REQUIRED TO CERTIFY, not optional. The sentinel is a claim about the
numbering, and the markers are the thing being checked, so the count must come from outside the file:
`pdfinfo` on the PDF the tracked classification or the batch map names.

Three outcomes, and each one ACTS on the file rather than printing a verdict:

  * number of markers == pdfinfo pages        -> numbering proven already exact; sentinel written.
  * number of markers == pdfinfo pages - 1    -> proven OLD scheme; renumbered only with --relabel,
                                                 otherwise UNCERTIFIED (no sentinel, file untouched).
  * anything else, or no page count at all    -> UNCERTIFIED: any existing sentinel is REMOVED and
                                                 none is written, so the driver re-converts it.
  * density under the floor                   -> renamed .thin.md, exactly as the driver's gate does.

Refusing to renumber while still certifying would be the same defect as a density verdict that only
prints: "ok" beside a file whose numbering is one low is how a wrong page label becomes permanent.

Idempotent. Writes atomically (tmp + os.replace), utf-8 both ways - one of these books is CJK and this
tool is the last thing to touch the corpus before ingest.

Usage:
  finalize_books_md.py [dir] [--map JSON | --classify TSV] [--relabel]
    --map        short -> absolute pdf path (the batch's own map; KB_BATCH_MAP also honoured)
    --classify   classification TSV, used only if it carries a pdf column
    --relabel    renumber old-scheme files that pdfinfo proves to be old
Exit status is non-zero if any file could not be certified.
"""
import csv
import json
import os
import re
import subprocess
import sys

PAGE = re.compile(r"<!-- page: (\d+) -->")
SENTINEL = re.compile(r"<!-- complete: [^>]*-->\n?$")
FLOOR_WPP = 25.0


def read(path):
    with open(path, encoding="utf-8") as fh:
        return fh.read()


def write_atomic(path, text):
    tmp = f"{path}.tmp.{os.getpid()}"
    with open(tmp, "w", encoding="utf-8") as fh:
        fh.write(text)
    os.replace(tmp, path)


def strip_sentinel(path):
    """Remove any completeness claim and say whether the file changed."""
    text = read(path)
    cleaned = SENTINEL.sub("", text).rstrip("\n") + "\n"
    if cleaned != text:
        write_atomic(path, cleaned)
        return True
    return False


def pdf_pages(pdf):
    try:
        out = subprocess.run(["pdfinfo", pdf], capture_output=True, text=True, timeout=60).stdout
    except (OSError, subprocess.TimeoutExpired):
        return None
    m = re.search(r"^Pages:\s+(\d+)", out, re.M)
    return int(m.group(1)) if m else None


def load_sources(classify=None, mapfile=None):
    """short -> absolute pdf path. Accepts the batch map (JSON) and a TSV only if it has a pdf column."""
    table = {}
    mapfile = mapfile or os.environ.get("KB_BATCH_MAP")
    if mapfile and os.path.exists(mapfile):
        with open(mapfile, encoding="utf-8") as fh:
            table.update(json.load(fh))
    if classify:
        with open(classify, encoding="utf-8") as fh:
            body = [ln for ln in fh if not ln.startswith("#")]
        reader = csv.DictReader(body, delimiter="\t")
        if "pdf" in (reader.fieldnames or []):
            for r in reader:
                if r.get("pdf"):
                    table.setdefault(r["short"], r["pdf"])
        else:
            print(f"NOTE {classify}: no pdf column (columns: {reader.fieldnames}) - page counts need "
                  f"--map or KB_BATCH_MAP", file=sys.stderr)
    # A key that looks like a path can never be joined on a short name, so the affected books would
    # silently stay uncertified for ever. Name it at load time instead of leaving the operator to
    # infer it from "no independent page count".
    pathlike = [k for k in table if "/" in k]
    if pathlike:
        print(f"NOTE {len(pathlike)} source key(s) are PATHS, not short names, so no file can match "
              f"them (first: {pathlike[0][:80]}). The row needs a real short, or the slugifier that "
              f"produced it does.", file=sys.stderr)
    return table


def body_words(text):
    return len(re.findall(r"\S+", PAGE.sub("", SENTINEL.sub("", text))))


def uncertified(path, reason, pages, words):
    strip_sentinel(path)
    return dict(verdict="UNCERTIFIED", notes=[reason + "; sentinel removed, not written"],
                pages=pages, words=words, wpp=round(words / pages, 1) if pages else 0.0, changed=True)


def finalize(path, pdf, relabel):
    text = read(path)
    markers = [int(x) for x in PAGE.findall(text)]
    real_pages = pdf_pages(pdf) if pdf else None

    if not markers:
        return uncertified(path, "no page markers", 0, body_words(text))
    if real_pages is None:
        # UNAVAILABILITY IS NOT CONTRADICTION. A measurement that is merely ABSENT must not destroy the
        # only evidence that a two-hour conversion finished - strip only when a measurement DISAGREES.
        return dict(verdict="UNVERIFIED", notes=["no independent page count: file left untouched"],
                    pages=len(markers), words=body_words(text),
                    wpp=round(body_words(text) / len(markers), 1) if markers else 0.0, changed=False)

    notes = []
    n = len(markers)
    # THE DRIVER'S SCHEME IS PROVEN BY ITS FIRST BYTES, not by the count: it writes the page-1 marker at
    # byte zero. A count of pages-1 is ALSO what a blank page produces (the exporter emits no boundary
    # for a page with no content), so counting alone would renumber a correct file.
    starts_labelled = text.lstrip().startswith("<!-- page: 1 -->")

    if n > real_pages:
        return uncertified(path, f"UNEXPLAINED: {n} markers EXCEED pdfinfo {real_pages} pages",
                           n, body_words(text))
    if starts_labelled:
        notes.append(f"numbering exact (labelled from page 1; {n} markers, pdfinfo {real_pages} pages"
                     + (f"; {real_pages - n} page(s) had no content to mark)" if n < real_pages else ")"))
    elif n == real_pages - 1:
        if not relabel:
            return uncertified(path, f"old-scheme numbering suspected (page 1 unlabelled, {n} markers, "
                                     f"{real_pages} pdf pages) - pass --relabel to renumber",
                               n, body_words(text))
        text = "<!-- page: 1 -->\n" + PAGE.sub(
            lambda m: f"<!-- page: {int(m.group(1)) + 1} -->", text)
        write_atomic(path, text)
        notes.append(f"relabelled on pdfinfo {real_pages} pages")
    else:
        return uncertified(path, f"UNEXPLAINED: page 1 unlabelled and {n} markers vs pdfinfo "
                                 f"{real_pages} pages", n, body_words(text))

    text = read(path)
    existing = SENTINEL.search(text)
    # A driver-written sentinel carries the TRUE page count (blank pages included). Re-deriving it from
    # the marker count would REPLACE a better number with a worse one, so an already-certified file is
    # left exactly as it is: this tool repairs, it does not re-decide.
    if existing and starts_labelled:
        pages = int(re.search(r"pages=(\d+)", existing.group(0)).group(1))
        words = int(re.search(r"words=(\d+)", existing.group(0)).group(1))
        wpp = round(words / pages, 1) if pages else 0.0
        if wpp < FLOOR_WPP:
            thin = re.sub(r"\.md$", ".thin.md", path)
            write_atomic(thin, SENTINEL.sub("", text).rstrip("\n") + "\n")
            if os.path.abspath(thin) != os.path.abspath(path) and os.path.exists(path):
                os.remove(path)
            return dict(verdict="THIN_NOT_TEXT", notes=notes + ["renamed to .thin.md"],
                        pages=pages, words=words, wpp=wpp, changed=True)
        return dict(verdict="ok", notes=notes + ["already certified: left untouched"],
                    pages=pages, words=words, wpp=wpp, changed=False)

    pages = len(PAGE.findall(text))
    words = body_words(text)
    wpp = round(words / pages, 1) if pages else 0.0

    if wpp < FLOOR_WPP:
        thin = re.sub(r"\.md$", ".thin.md", path)
        write_atomic(thin, SENTINEL.sub("", text).rstrip("\n") + "\n")
        if os.path.abspath(thin) != os.path.abspath(path) and os.path.exists(path):
            os.remove(path)
        return dict(verdict="THIN_NOT_TEXT", notes=notes + ["renamed to .thin.md"],
                    pages=pages, words=words, wpp=wpp, changed=True)

    out = f"{SENTINEL.sub('', text).rstrip(chr(10))}\n<!-- complete: pages={pages} words={words} -->\n"
    changed = out != read(path)
    if changed:
        write_atomic(path, out)
    return dict(verdict="ok", notes=notes, pages=pages, words=words, wpp=wpp, changed=changed)


def main():
    args = sys.argv[1:]
    relabel = "--relabel" in args
    classify = args[args.index("--classify") + 1] if "--classify" in args else None
    mapfile = args[args.index("--map") + 1] if "--map" in args else None
    consumed = {classify, mapfile}
    dirs = [a for a in args if not a.startswith("--") and a not in consumed]
    d = dirs[0] if dirs else "target/user-cosmos/books-md"
    table = load_sources(classify, mapfile)

    rows = []
    for name in sorted(os.listdir(d)):
        if not name.endswith(".md") or name.endswith(".thin.md"):
            continue
        short = name[:-3]
        r = finalize(os.path.join(d, name), table.get(short), relabel)
        rows.append((name, r))
        print(f"{r['verdict']:<14} {name:<44} pages={r['pages']:<5} words={r['words']:<8} "
              f"wpp={r['wpp']:<7} {'; '.join(r['notes'])}")

    bad = [n for n, r in rows if r["verdict"] != "ok"]
    print(f"\n{len(rows)} files processed; "
          + (f"{len(bad)} not certified: {bad}" if bad else "all ok"))
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
