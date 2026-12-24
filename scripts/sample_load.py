#!/usr/bin/env python3
"""Append a LOAD sample to a batch log: memory plus the heaviest competing process.

Why this exists: on 2026-10-26 a pre-launch check said "no JVM above 0.2 GB" and was false within
its own second - a 5.46 GB vector probe started at the same instant as the batch, and RAM peaked at
25/30 GB. The pre-launch sample could not have seen it. The verification therefore belongs AFTER the
launch (or at both instants), and it belongs IN the log beside the alive check rather than in a
message, so the next reader sees the conditions the run actually started under.

Usage: sample_load.py [logfile]   (defaults to the batch convert.log; prints the line too)
"""
import os
import re
import sys
import time

LOG = sys.argv[1] if len(sys.argv) > 1 else "target/user-cosmos/books-md/convert.log"
INTERESTING = ("java", "llama-server", "python")


def meminfo():
    out = {}
    with open("/proc/meminfo") as fh:
        for line in fh:
            k, _, v = line.partition(":")
            out[k] = int(v.strip().split()[0])  # kB
    return out


def _ppid(pid):
    """PPid of the heaviest process: 1 means reparented, i.e. its driver has already exited."""
    try:
        with open(f"/proc/{pid}/status") as fh:
            for line in fh:
                if line.startswith("PPid:"):
                    return line.split()[1]
    except (OSError, IndexError):
        pass
    return "?"

def heaviest():
    """(name, pid, rss_gb) of the biggest process among the classes that contend for memory."""
    best = (None, None, 0.0)
    for pid in os.listdir("/proc"):
        if not pid.isdigit():
            continue
        try:
            with open(f"/proc/{pid}/oom_score_adj", "r"):  # cheap existence probe; keep it cheap
                pass
            rss = 0
            with open(f"/proc/{pid}/statm") as fh:
                rss = int(fh.read().split()[1]) * os.sysconf("SC_PAGE_SIZE")
            if rss < 512 * 2**20:                            # only processes over 512 MB matter here
                continue
            with open(f"/proc/{pid}/cmdline", "rb") as fh:
                cmd = fh.read().replace(b"\0", b" ").decode("utf-8", "ignore")
            if not any(i in cmd for i in INTERESTING):
                continue
            name = re.sub(r"\s+", " ", cmd).strip()[:48]
            if rss / 2**30 > best[2]:
                best = (name, pid, rss / 2**30)
        except (OSError, ValueError, IndexError):
            continue
    return best


m = meminfo()
total, used = m["MemTotal"] / 2**20, (m["MemTotal"] - m["MemAvailable"]) / 2**20
avail = m["MemAvailable"] / 2**20
name, pid, rss = heaviest()
line = (f"# load {time.strftime('%Y-%m-%dT%H:%M:%SZ', time.gmtime())} "
        f"ram_used={used:.0f}GB available={avail:.0f}GB of={total:.0f}GB"
        + (f" heaviest={name} pid={pid} ppid={_ppid(pid)} rss={rss:.1f}GB" if name
           else " heaviest=none>512MB"))
with open(LOG, "a") as fh:
    fh.write(line + "\n")
print(line)
