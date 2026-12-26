import hashlib
import io
import tempfile
import threading
import unittest
from contextlib import closing
from pathlib import Path
from unittest.mock import MagicMock, patch
from urllib.error import HTTPError
from uuid import uuid4

from history_db import Baseline, History
from mycloud_api import SyncError
from scanner import scan_directory
from transfer import Result, send_file, sync_files, sync_one


class SyncTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.path = self.root / "notes.txt"
        self.path.write_text("world")
        self.digest = hashlib.sha256(b"world").hexdigest()
        self.mark = Baseline("file", "a" * 64)
        self.database = self.root / ".state" / "sync.db"
        self.history = History(self.database, "api", "owner")
        self.addCleanup(self.history.close)

    def run_one(self, cloud, mark=None):
        remote = dict(status="READY", id="file", sha256=cloud)
        return sync_one("token", self.path, "folder", remote, mark, self.history.client_id)

    def test_history_survives_reopen_and_scopes_destinations(self):
        self.history.record(self.path, None, self.mark)
        with closing(History(self.database, "api", "owner")) as other:
            self.assertEqual(other.client_id, self.history.client_id)
            self.assertEqual(other.lookup(self.path, None), self.mark)
            self.assertIsNone(other.lookup(self.path, "elsewhere"))
            self.assertIsNone(other.lookup(self.root / "other" / self.path.name, None))
        for url, user in [("api", "other"), ("dev", "owner")]:
            with closing(History(self.database, url, user)) as other:
                self.assertIsNone(other.lookup(self.path, None))

    @patch("transfer.send_file")
    def test_legacy_first_run_and_divergence_do_not_upload(self, send):
        self.assertEqual(self.run_one(None).status, "unverified")
        self.assertEqual(self.run_one("b" * 64).status, "conflict")
        self.assertEqual(self.run_one("b" * 64, self.mark).status, "conflict")
        self.assertEqual(self.run_one("b" * 64, Baseline("file", self.digest)).status, "remote")
        self.assertEqual(self.run_one(self.mark.sha256, Baseline("old-id", self.mark.sha256)).status, "conflict")
        self.assertEqual(self.run_one(self.digest).mark, Baseline("file", self.digest))
        send.assert_not_called()

    @patch("transfer.send_file")
    def test_local_update_includes_matching_id_and_digest(self, send):
        self.run_one(self.mark.sha256, self.mark)
        payload = send.call_args.args[2]
        self.assertEqual(payload["previousSha256"], self.mark.sha256)
        self.assertEqual(payload["previousFileId"], self.mark.file_id)
        self.assertEqual(payload["clientId"], self.history.client_id)
        self.assertEqual(payload["sha256"], self.digest)

    def test_empty_folder_hidden_and_symlink(self):
        (self.root / ".private").write_bytes(b"hidden")
        (self.root / "empty").mkdir()
        (self.root / "cycle").symlink_to(self.root)
        folders, files = scan_directory(self.root)
        self.assertEqual(set(folders), {Path("."), Path("empty")})
        self.assertEqual(files, [Path("notes.txt")])

    @patch("sync.list_files", return_value=[])
    @patch("transfer.sync_one")
    def test_failure_and_conflict_do_not_block_siblings_or_advance_history(self, one, listing):
        def outcome(token, path, *args):
            if path.name == "error":
                raise SyncError("offline")
            if path.name == "conflict":
                return Result("conflict")
            return Result("uploaded", self.mark, 5)

        one.side_effect = outcome
        files = list(map(Path, ["conflict", "error", "ok"]))
        report = sync_files(self.root, "token", {Path("."): None}, files, self.history, 2)
        self.assertEqual(report.conflicts, ["conflict"])
        self.assertEqual(len(report.errors), 1)
        self.assertEqual(self.history.lookup(self.root / "ok", None), self.mark)
        self.assertIsNone(self.history.lookup(self.root / "error", None))
        self.assertIsNone(self.history.lookup(self.root / "conflict", None))
        listing.assert_called_once()

    @patch("sync.list_files", return_value=[])
    @patch("transfer.sync_one", side_effect=SyncError("expired", 401))
    def test_session_expiry_stops_scheduling(self, one, listing):
        report = sync_files(self.root, "token", {Path("."): None},
                            [Path("one"), Path("two")], self.history, 1)
        self.assertEqual(one.call_count, 1)
        self.assertTrue(report.errors)

    @patch("sync.list_files", return_value=[])
    @patch("transfer.sync_one")
    def test_bounded_parallelism(self, one, listing):
        active = peak = 0
        lock = threading.Lock()
        start = threading.Barrier(2, timeout=5)

        def work(*args):
            nonlocal active, peak
            with lock:
                active += 1
                peak = max(active, peak)
            start.wait()
            with lock:
                active -= 1
            return Result("same")

        one.side_effect = work
        files = [Path(str(i)) for i in range(12)]
        report = sync_files(self.root, "token", {Path("."): None}, files, self.history, 2)
        self.assertEqual(peak, 2)
        self.assertEqual(report.counts["same"], 12)

    def test_invalid_worker_count_fails_before_network(self):
        for workers in (0, 33):
            with self.assertRaises(ValueError):
                sync_files(self.root, "token", {}, [], self.history, workers)


class RetryTests(unittest.TestCase):
    def setUp(self):
        self.plan = {"fileId": str(uuid4()), "attemptId": str(uuid4()),
                     "uploadUrl": "http://127.0.0.1/dummy", "unchanged": False}

    @patch("transfer.time.sleep")
    @patch("transfer.api.sync_request")
    @patch("transfer.upload_file")
    def test_completion_timeout_only_repeats_commit(self, put, api, sleep):
        api.side_effect = [self.plan, SyncError("timeout", 503), None]
        result = send_file("token", io.BytesIO(b"a"), {}, "a"*64, 1, "text/plain")
        self.assertEqual(result.status, "uploaded")
        self.assertEqual(put.call_count, 1)
        self.assertEqual(api.call_args_list[1], api.call_args_list[2])

    @patch("transfer.time.sleep")
    @patch("transfer.api.sync_request")
    @patch("transfer.upload_file")
    def test_upload_timeout_is_bounded(self, put, api, sleep):
        api.return_value = self.plan
        put.side_effect = SyncError("timeout", 503)
        with self.assertRaises(SyncError):
            send_file("token", io.BytesIO(b"a"), {}, "a"*64, 1, "text/plain")
        self.assertEqual(put.call_count, 3)
        self.assertEqual(api.call_count, 3)
        self.assertEqual(sleep.call_count, 2)

    @patch("transfer.time.sleep")
    @patch("transfer.api.sync_request")
    @patch("transfer.urlopen")
    def test_expired_put_refreshes_plan_and_streams_from_zero(self, open_url, api, sleep):
        data = b"test"
        digest = hashlib.sha256(data).hexdigest()
        plan = dict(self.plan, uploadUrl="http://127.0.0.1/fresh")
        api.side_effect = [self.plan, plan, None]
        positions = []

        def endpoint(request, **kwargs):
            self.assertFalse(request.has_header("Authorization"))
            self.assertEqual(request.get_header("Content-length"), "4")
            positions.append(request.data.tell())
            self.assertEqual(request.data.read(), data)
            if len(positions) == 1:
                raise HTTPError(request.full_url, 403, "expired", {}, None)
            self.assertEqual(request.full_url, plan["uploadUrl"])
            reply = MagicMock()
            reply.__enter__.return_value.status = 200
            return reply

        open_url.side_effect = endpoint
        result = send_file("token", io.BytesIO(data), {}, digest, 4, "text/plain")
        self.assertEqual(result.status, "uploaded")
        self.assertEqual(positions, [0, 0])
        self.assertEqual(sleep.call_count, 1)

    @patch("transfer.api.sync_request", side_effect=SyncError("stale", 409))
    def test_conflict_does_not_retry(self, api):
        result = send_file("token", io.BytesIO(), {}, "a"*64, 0, "text/plain")
        self.assertEqual(result.status, "conflict")
        api.assert_called_once()
