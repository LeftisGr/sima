"""
Measures SOS delivery between two phones on adb, Bluetooth only, sender's screen on, receiver's screen off.

    python tools/bench.py <sender> <receiver> [trials]

Time runs from the end of the long press to the receiver's notification. Prints each trial and a summary.
"""
import re, statistics, subprocess, sys, time
from drive import adb, find, nodes

a, b = sys.argv[1], sys.argv[2]
trials = int(sys.argv[3]) if len(sys.argv) > 3 else 8


def tags():
    return set(re.findall(r"id=(-?\d+) tag=incident", adb(b, "shell", "dumpsys notification | grep 'tag=incident'")))


adb(b, "shell", "input keyevent 223")
times = []
for n in range(trials):
    _, x, y = find(a, "Ζήτα βοήθεια, SOS")
    before = tags()
    adb(a, "shell", f"input swipe {x} {y} {x} {y} 1500")
    start = time.time()
    got = None
    while time.time() - start < 60:
        if tags() - before:
            got = time.time() - start
            break
        time.sleep(0.2)
    times.append(got)
    print(n + 1, "LOST" if got is None else f"{got:.1f}s", flush=True)
    for words in ("Στάλθηκε κατά λάθος",):
        _, x, y = find(a, words)
        adb(a, "shell", f"input tap {x} {y}")
    time.sleep(3)
good = [t for t in times if t is not None]
print(f"delivered {len(good)}/{trials}" + (f", median {statistics.median(good):.1f}s, worst {max(good):.1f}s" if good else ""))
