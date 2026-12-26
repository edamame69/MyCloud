"""Compute reported medians and check request/verification totals from raw JSON."""

import json
import statistics
import sys
from pathlib import Path


def summarize(paths):
    for path in paths:
        data = json.loads(Path(path).read_text())
        runs = data["runs"]
        count = data["files"]
        print(path, count, "files,", data["bytes_per_file"], "bytes/file")
        for r in runs:
            if r["verified"] != count or r["errors"] or r["conflicts"]:
                raise ValueError("Incomplete trial")
            if r["storage"].get("PUT", 0) != r["uploaded"] or r["uploaded"] + r["same"] != count:
                raise ValueError("Unexpected PUT or skip count")
            if r["uploaded_bytes"] != r["uploaded"] * data["bytes_per_file"]:
                raise ValueError("Wrong byte count")
            if r["mode"] != "initial":
                print(r["mode"], r["seconds"], "seconds,", r["uploaded"], "PUTs,", r["uploaded_bytes"], "bytes")
        initial = [r for r in runs if r["mode"] == "initial"]
        rates = {}
        print("workers | seconds | files/s | MiB/s | CPU s | peak RSS MiB | prepare ms | PUT ms | complete ms")
        for n in sorted({r["workers"] for r in initial}):
            rows = [r for r in initial if r["workers"] == n]
            if len(rows) != data["repeats"] or any(r["uploaded"] != count for r in rows):
                raise ValueError("Missing initial trial")
            metrics = [statistics.median(row[key] for row in rows)
                       for key in ("seconds", "files_s", "mib_s", "cpu_seconds", "peak_rss_mib")]
            rates[n] = metrics[1]
            for endpoint in ("prepare", "PUT", "complete"):
                metrics.append(statistics.median(row["mean_ms"][endpoint] for row in rows))
            print(n, *(f"{value:.3f}" for value in metrics), sep=" | ")
        if 1 in rates:
            best = max(rates, key=rates.get)
            print(f"Best median at {best} workers, {rates[best]/rates[1]:.2f}x compared with one worker")
        print(sum(r["verified"] for r in runs), "verified downloads across", len(runs), "trials")


if __name__ == "__main__":
    summarize(sys.argv[1:])
