#!/usr/bin/env python3
"""Writes hermod-node/test-times.txt from the results of the last whole build: how long each test class took.

  ./gradlew build && python3 scripts/test-times.py

The build deals the test classes of hermod-node out by these times when it runs them in several parts
(-Pshards=N -Pshard=K), so that the parts take about equally long. Run it again when they have grown uneven."""
import glob, os, sys, xml.etree.ElementTree as E
root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
found = sorted(glob.glob(os.path.join(root, "hermod-node/build/test-results/test/*.xml")))
if not found:
    sys.exit("no results: run ./gradlew build first")
target = os.path.join(root, "hermod-node/test-times.txt")
head = [l.rstrip("\n") for l in open(target, encoding="utf-8") if l.startswith("#")] if os.path.exists(target) else []
times = sorted((E.parse(x).getroot().get("name").split(".")[-1], max(1, round(float(E.parse(x).getroot().get("time"))))) for x in found)
with open(target, "w", encoding="utf-8") as f:
    f.write("\n".join(head + [f"{n} {t}" for n, t in times]) + "\n")
print(f"{len(times)} classes, {sum(t for _, t in times) / 60:.1f} minutes in all")
