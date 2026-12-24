#!/usr/bin/env python3
"""Memory guard for the docling conversion batch: pause at a BOOK BOUNDARY, not mid-book.

Why this exists: a monitor that kills the docling child the moment RAM crosses a threshold throws away
the book in flight. Killing the PARENT is enough to stop new books from starting, and the running book
then finishes and publishes normally (pid-unique .part + os.replace). That is what "pause at the next
book boundary" means; the earlier monitor contradicted the rule it was enforcing.

Two tiers, so the safe action does not require the dangerous one:

  SOFT (default): MemAvailable < --soft on N consecutive samples
      -> SIGTERM the PARENT only. The in-flight book completes and publishes; no new book starts.
  EMERGENCY: MemAvailable < --hard on N consecutive samples
      -> SIGKILL parent AND child. Used only where an OOM is the greater risk: an OOM kills whatever it
         likes (yesterday it took the tmux server and every seat), so stopping our own work first is the
         lesser harm.

Every decision is appended to the batch log so the reason sits beside the work, and `--once` prints the
decision without acting (used to test the thresholds themselves).

Usage:
  memory_guard.py [--log PATH] [--soft 4] [--hard 2] [--samples 2] [--interval 20] [--once]
"""
import argparse
import os
import signal
import subprocess
import sys
import time

PARENT_PATTERN = "convert_needs_ocr_batch.py"
CHILD_PATTERN = "batch_one.py"


def mem_available_gb():
    with open("/proc/meminfo") as fh:
        for line in fh:
            if line.startswith("MemAvailable:"):
                return int(line.split()[1]) / 2**20
    return 0.0


def pids(pattern):
    try:
        out = subprocess.run(["pgrep", "-f", pattern], capture_output=True, text=True).stdout
        return [int(p) for p in out.split()]
    except (OSError, ValueError):
        return []


def orphans():
    """batch_one processes with PPID 1: a converter whose parent is gone ('the book in flight').

    THE CHECK I FAILED TO RUN: after a pause, the absence of the parent is NOT the absence of the work.
    A SIGTERM that reaches the parent may not reach the child (AGENTS.md's own rule), and a process started
    BEFORE a handler fix could not honour it. Reporting the survivors is what makes a pause record honest.
    """
    found = []
    for pid in pids(CHILD_PATTERN):
        try:
            with open(f"/proc/{pid}/status") as fh:
                for line in fh:
                    if line.startswith("PPid:"):
                        if line.split()[1] == "1":
                            found.append(pid)
                        break
        except OSError:
            continue
    return found


def log(path, line):
    with open(path, "a") as fh:
        fh.write(line + "\n")
    print(line, flush=True)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--log", default="target/user-cosmos/books-md/convert.log")
    ap.add_argument("--soft", type=float, default=4.0)
    ap.add_argument("--hard", type=float, default=2.0)
    ap.add_argument("--samples", type=int, default=2)
    ap.add_argument("--interval", type=int, default=20)
    ap.add_argument("--once", action="store_true")
    a = ap.parse_args()

    start_orphans = orphans()
    if start_orphans:
        print(f"note: {start_orphans} converter(s) already orphaned (PPID 1) at guard start; they will "
              f"publish on their own and are judged on the next run", flush=True)
    soft_streak = hard_streak = 0
    while True:
        avail = mem_available_gb()
        par, chi = pids(PARENT_PATTERN), pids(CHILD_PATTERN)
        if a.once:
            print(f"available={avail:.1f}GB soft={a.soft} hard={a.hard} "
                  f"parent={par or 'none'} child={chi or 'none'} -> "
                  + ("EMERGENCY" if avail < a.hard else "SOFT" if avail < a.soft else "OK"))
            return 0
        if not par and not chi:
            print("no batch processes; guard exiting", flush=True)
            return 0

        hard_streak = hard_streak + 1 if avail < a.hard else 0
        soft_streak = soft_streak + 1 if avail < a.soft else 0

        if hard_streak >= a.samples:
            for pid in chi + par:
                try:
                    os.kill(pid, signal.SIGKILL)
                except ProcessLookupError:
                    pass
            log(a.log, f"NOTE {time.strftime('%Y-%m-%dT%H:%M:%SZ', time.gmtime())} batch KILLED by the "
                       f"memory guard's EMERGENCY tier: MemAvailable {avail:.0f}GB < {a.hard:.0f}GB on "
                       f"{a.samples} consecutive samples; an OOM would take more than this batch.")
            return 0
        if soft_streak >= a.samples:
            for pid in par:                      # parent only: the in-flight book finishes and publishes
                try:
                    os.kill(pid, signal.SIGTERM)
                except ProcessLookupError:
                    pass
            time.sleep(2)
            surv = orphans()
            log(a.log, f"NOTE {time.strftime('%Y-%m-%dT%H:%M:%SZ', time.gmtime())} batch PAUSED AT A BOOK "
                       f"BOUNDARY: parent stopped (MemAvailable {avail:.0f}GB < {a.soft:.0f}GB on "
                       f"{a.samples} consecutive samples); the book in flight is allowed to finish and "
                       f"publish, no new book starts. Not a failure."
                       + (f" TREE CHECK: converter still running as an orphan (PPID 1): {surv} - it will "
                          f"publish, and the next run judges it via substance_verdict." if surv
                          else " TREE CHECK: no orphaned converter, the work stopped with the parent."))
            return 0
        time.sleep(a.interval)


if __name__ == "__main__":
    sys.exit(main())
