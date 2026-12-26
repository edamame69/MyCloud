"""Real MyCloud + PostgreSQL, versioned storage double. Use only a disposable local backend."""

import argparse
import hashlib
import json
import os
import platform
import random
import resource
import secrets
import statistics
import subprocess
import sys
import tempfile
import threading
import time
from collections import Counter, defaultdict
from pathlib import Path
from urllib.parse import urlsplit
from urllib.request import Request, urlopen
from uuid import uuid4

from storage import Store

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import mycloud_api as api
import sync
import transfer
from scanner import scan_directory

api.API_BASE_URL = "http://127.0.0.1:18083/api"
WORKERS = [1, 2, 4, 8, 16, 32]


def local_only(request, **kwargs):
    url = urlsplit(request.full_url if isinstance(request, Request) else request)
    if url.hostname != "127.0.0.1" or url.port not in (18083, 19462):
        raise RuntimeError("Benchmark requires the local storage endpoint")
    return urlopen(request, **kwargs)


def register():
    email = f"bench-{uuid4()}@example.com"
    password = "Bench!9" + secrets.token_hex(12)
    body = dict(email=email, password=password, firstName="Local", lastName="Benchmark")
    with local_only(Request(api.API_BASE_URL + "/auth/register", data=json.dumps(body).encode(),
                            headers={"Content-Type": "application/json"}), timeout=10):
        pass
    token = api.authenticate(email, password)
    if not token:
        raise RuntimeError("Fixture login failed")
    return token


def verify(root, token, folder_map):
    expected = set(scan_directory(root)[1])
    count = 0
    for folder, folder_id in folder_map.items():
        for item in api.list_files(token, folder_id):
            relative = folder / item["name"]
            if relative not in expected:
                raise RuntimeError("Unexpected or duplicate cloud path")
            expected.remove(relative)
            local = (root / relative).read_bytes()
            data = api.sync_request(token, f"/files/{item['id']}/download", method="GET")
            with local_only(data["downloadUrl"], timeout=15) as response:
                if response.read() != local or item["sha256"] != hashlib.sha256(local).hexdigest():
                    raise RuntimeError("Downloaded bytes differ")
            count += 1
    if expected:
        raise RuntimeError("Missing cloud paths")
    return count


def client():
    # Each measurement gets a fresh process so peak RSS is scoped to this CLI run.
    args = json.load(sys.stdin)
    root = Path(args["root"])
    token = args["token"]
    calls = Counter()
    durations = defaultdict(list)
    lock = threading.Lock()

    def measured(request, **kwargs):
        route = urlsplit(request.full_url).path
        label = request.method
        if "sync-request" in route:
            label = "prepare"
        elif "sync-complete" in route:
            label = "complete"
        start = time.perf_counter()
        try:
            return local_only(request, **kwargs)
        finally:
            with lock:
                durations[label].append(time.perf_counter() - start)
                calls[label] += 1

    if args["reuse"]:
        # Answer only the existing project confirmation in this disposable destination.
        from unittest.mock import Mock
        sync.select = Mock()
        sync.select.return_value.ask.return_value = "sync"
    api.urlopen = transfer.urlopen = measured
    cpu = time.process_time()
    start = time.perf_counter()
    dirs, files = scan_directory(root)
    folders = sync.build_folder_map(root, dirs, token, args["destination"])
    report = transfer.transfer(token, root, folders, files, args["workers"], Path(args["database"]))
    elapsed = time.perf_counter() - start
    cpu = time.process_time() - cpu
    rss = resource.getrusage(resource.RUSAGE_SELF).ru_maxrss
    result = dict(seconds=round(elapsed, 6), cpu_seconds=round(cpu, 4),
                  peak_rss_mib=round(rss / (1048576 if sys.platform == "darwin" else 1024), 2),
                  files_s=round(len(files) / elapsed, 2), mib_s=round(report.bytes_uploaded / 1048576 / elapsed, 3),
                  calls=dict(calls), mean_ms={k: round(statistics.mean(v)*1000, 3) for k,v in durations.items()},
                  uploaded=report.counts["uploaded"], same=report.counts["same"], errors=len(report.errors),
                  conflicts=len(report.conflicts), uploaded_bytes=report.bytes_uploaded,
                  folders={str(k): v for k,v in folders.items()})
    if report.errors:
        print(report.errors[:3], file=sys.stderr)
    print(json.dumps(result))


def measure(store, token, root, db, workers, destination, repeat, mode):
    store.events.clear()
    params = dict(reuse=mode in ("unchanged", "edited"), root=str(root), database=str(db), token=token, destination=destination, workers=workers)
    run = subprocess.run([sys.executable, __file__, "--client"], input=json.dumps(params),
                         capture_output=True, text=True, timeout=900)
    if run.returncode:
        raise RuntimeError(run.stderr[-500:])
    if run.stderr:
        print(run.stderr, file=sys.stderr)
    row = json.loads(run.stdout)
    folders = {Path(k): v for k,v in row.pop("folders").items()}
    row.update(workers=workers, repeat=repeat, mode=mode, storage=dict(Counter(store.events)))
    print(json.dumps(row), flush=True)
    if row["errors"] or row["conflicts"]:
        raise RuntimeError("Incomplete sync")
    return row, folders


def run(store, count, size, repeats, output, levels):
    token = register()
    with tempfile.TemporaryDirectory() as tmp:
        base = Path(tmp)
        root = base / "Project"
        root.mkdir()
        paths = []
        rng = random.Random(5)
        for i in range(count):
            path = root / f"dir-{i % 10:02}" / f"item-{i:06}.bin"
            path.parent.mkdir(exist_ok=True)
            path.write_bytes(rng.randbytes(size))
            paths.append(path)
        (root / "empty").mkdir()
        db = base / "state.sqlite3"
        data = dict(python=platform.python_version(), platform=platform.system(), arch=platform.machine(),
                    cpu_count=os.cpu_count(), files=count, bytes_per_file=size, repeats=repeats,
                    storage="versioned HTTP fixture in memory", runs=[])
        warm = base / "warm"
        warm.mkdir()
        for path in paths[:min(32, count)]:
            (warm / path.name).write_bytes(path.read_bytes())
        measure(store, token, warm, db, 4, None, 0, "warmup")
        for repeat in range(1, repeats + 1):
            order = list(levels)
            random.Random(123 + repeat).shuffle(order)
            for workers in order:
                destination = api.create_folder(token, "bench-" + str(uuid4()), None)
                row, folders = measure(store, token, root, db, workers, destination, repeat, "initial")
                if row["uploaded"] != count or row["storage"].get("PUT") != count:
                    raise RuntimeError("Expected one PUT per file")
                row["verified"] = verify(root, token, folders)
                if row["verified"] != count:
                    raise RuntimeError("Verification count mismatch")
                data["runs"].append(row)
                output.write_text(json.dumps(data, indent=2) + "\n")
                # Each trial uses a unique destination, release simulated object memory.
                if workers != 4 or repeat != repeats:
                    store.versions.clear()
                    store.latest.clear()
                    continue

                for mode in ("unchanged", "edited"):
                    if mode == "edited":
                        for path in paths[::10]:
                            path.write_bytes(rng.randbytes(size))
                    # Reuse the original Project folder without the interactive confirmation.
                    new, existing = measure(store, token, root, db, workers, destination, repeat, mode)
                    if new["uploaded"] != (0 if mode == "unchanged" else len(paths[::10])):
                        raise RuntimeError("Unexpected number of updates")
                    new["verified"] = verify(root, token, existing)
                    if new["verified"] != count:
                        raise RuntimeError("Verification count mismatch")
                    data["runs"].append(new)
                output.write_text(json.dumps(data, indent=2) + "\n")
                # Restore the same dataset for subsequent trials.
                rng = random.Random(5)
                for path in paths:
                    path.write_bytes(rng.randbytes(size))
                store.versions.clear()
                store.latest.clear()


if __name__ == "__main__":
    if sys.argv[1:] == ["--client"]:
        client()
    else:
        parser = argparse.ArgumentParser()
        parser.add_argument("--files", type=int, default=200)
        parser.add_argument("--size", type=int, default=65536)
        parser.add_argument("--repeat", type=int, default=3)
        parser.add_argument("--workers", type=int, nargs="+", default=WORKERS)
        parser.add_argument("--output", type=Path, required=True)
        args = parser.parse_args()
        if args.files < 1 or args.repeat < 1 or args.size < 1 or any(n < 1 or n > 32 for n in args.workers):
            parser.error("Use positive dataset sizes, repeat count and 1-32 workers")
        with Store() as store:
            threading.Thread(target=store.serve_forever, daemon=True).start()
            run(store, args.files, args.size, args.repeat, args.output, args.workers)
