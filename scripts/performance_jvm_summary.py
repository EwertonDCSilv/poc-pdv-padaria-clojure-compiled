#!/usr/bin/env python3
"""Summarize captured profiles without treating static or sampled costs as gains."""
import argparse
from collections import Counter
import json
from pathlib import Path
import re
import subprocess


def summarize(root, name):
    report = subprocess.run(["perf", "report", "--stdio", "--symfs", str(root / "symfs"),
        "--no-children", "-g", "none", "--percent-limit", "0", "--sort", "dso,symbol",
        "--field-separator", "|", "-i", str(root / (name + ".perf.data"))],
        capture_output=True, text=True, check=True).stdout
    (root / (name + ".symbols.txt")).write_text(report)
    native = Counter()
    for line in report.splitlines():
        parts = line.split("|")
        if len(parts) < 3 or parts[1].strip() != "bakery":
            continue
        try:
            percent = float(parts[0].strip().rstrip("%"))
        except ValueError:
            continue
        native[parts[2].strip().removeprefix("[.] ")] += percent
    jfr = subprocess.run(["jfr", "print", "--json", "--events",
        "jdk.ExecutionSample,jdk.ObjectAllocationSample,jdk.GarbageCollection",
        str(root / (name + ".jfr"))], capture_output=True, text=True, check=True)
    events = json.loads(jfr.stdout)["recording"]["events"]
    allocations, java_cpu = Counter(), Counter()
    method_bytes = gc_count = 0
    for event in events:
        values = event["values"]
        frames = (values.get("stackTrace") or {}).get("frames") or []
        names = [f["method"]["type"]["name"] + "." + f["method"]["name"] for f in frames]
        if event["type"] == "jdk.ObjectAllocationSample":
            weight = values["weight"]
            allocations[values["objectClass"]["name"]] += weight
            if any("getMethods" in n or "copyMethods" in n for n in names):
                method_bytes += weight
        elif event["type"] == "jdk.GarbageCollection":
            gc_count += 1
        else:
            java_cpu.update(names[:1])
    metrics = []
    for text in root.glob(name + "*profile.txt"):
        match = re.search(r"^MEDICAO (.+)$", text.read_text(), re.M)
        if match:
            metrics.append(json.loads(match[1]))
    return {"native_self_cycles_percent": dict(native.most_common(12)),
        "string_conversion_self_percent": native["jb_string"] + native["jb_text"],
        "java_gc_events": gc_count, "allocation_sample_estimated_bytes": dict(allocations.most_common(8)),
        "getMethods_sample_estimated_bytes": method_bytes,
        "jfr_execution_leaf_counts": dict(java_cpu.most_common(8)), "http_diagnostic_only": metrics,
        "limits": "cycles:u self samples; JIT symbols unresolved; JFR weights estimate allocation, not RSS; profiler enabled"}


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--output", default="target/performance-jvm")
    root = Path(p.parse_args().output).resolve()
    result = {n: summarize(root, n) for n in ["catalog_cache", "health", "catalog_no_cache", "sales"]}
    (root / "analysis.json").write_text(json.dumps(result, indent=2))
    print(root / "analysis.json")


if __name__ == "__main__":
    main()
