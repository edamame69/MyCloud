"""Opt-in integration checks. Requires the isolated Spring Boot benchmark instance."""

import tempfile
import threading
import unittest
from pathlib import Path
from unittest.mock import patch

import run as bench
from run import api, transfer
from storage import Store


class LocalSyncTest(unittest.TestCase):
    def setUp(self):
        store = Store()
        self.addCleanup(store.server_close)
        threading.Thread(target=store.serve_forever, daemon=True).start()
        self.addCleanup(store.shutdown)
        self.store = store
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.path = self.root / "Ghi chú.txt"
        self.path.write_bytes(b"first")
        self.token = bench.register()
        self.a = self.root / "a.db"
        self.b = self.root / "b.db"
        self.patch_upload = patch.object(transfer, "urlopen", bench.local_only)
        self.patch_upload.start()
        self.addCleanup(self.patch_upload.stop)

    def run_sync(self, db):
        return transfer.transfer_file(self.token, self.path, None, db)

    def download(self):
        files = api.list_files(self.token, None)
        self.assertEqual(len(files), 1)
        response = api.sync_request(self.token, "/files/" + files[0]["id"] + "/download", method="GET")
        with bench.local_only(response["downloadUrl"], timeout=5) as download:
            return download.read()

    def test_first_run_and_two_devices_with_conflicting_edits(self):
        self.assertEqual(self.run_sync(self.a).counts["uploaded"], 1)
        self.path.write_bytes(b"other")
        self.assertEqual(self.run_sync(self.b).conflicts, [self.path.name])
        self.path.write_bytes(b"first")
        self.assertEqual(self.run_sync(self.b).counts["same"], 1)
        self.path.write_bytes(b"world")
        self.assertEqual(self.run_sync(self.a).counts["uploaded"], 1)
        self.path.write_bytes(b"first")
        self.assertEqual(self.run_sync(self.b).counts["remote"], 1)
        self.path.write_bytes(b"other")
        self.assertEqual(self.run_sync(self.b).conflicts, [self.path.name])
        self.assertEqual(self.download(), b"world")
        self.assertEqual(self.store.events.count("PUT"), 2)

    def test_interrupted_replacement_keeps_old_version_until_original_device_restarts(self):
        self.assertEqual(self.run_sync(self.a).counts["uploaded"], 1)
        self.assertEqual(self.run_sync(self.b).counts["same"], 1)
        self.path.write_bytes(b"stage")
        with patch.object(transfer, "upload_file", side_effect=api.SyncError("interrupted")):
            self.assertEqual(len(self.run_sync(self.a).errors), 1)
        self.assertEqual(self.download(), b"first")
        self.path.write_bytes(b"final")
        self.assertEqual(self.run_sync(self.b).conflicts, [self.path.name])
        self.assertEqual(self.run_sync(self.a).counts["uploaded"], 1)
        self.assertEqual(self.download(), b"final")

    def test_restart_changed_initial_upload_and_lost_commit_response(self):
        with patch.object(transfer, "upload_file", side_effect=api.SyncError("offline")):
            self.assertEqual(len(self.run_sync(self.a).errors), 1)
        self.path.write_bytes(b"new content")
        self.assertEqual(self.run_sync(self.b).conflicts, [self.path.name])
        request = api.sync_request

        def lose_reply(token, route, *args, **kwargs):
            result = request(token, route, *args, **kwargs)
            if "sync-complete" in route:
                raise api.SyncError("dropped", 503)
            return result

        with patch.object(api, "sync_request", side_effect=lose_reply), patch("transfer.time.sleep"):
            self.assertEqual(len(self.run_sync(self.a).errors), 1)
        self.assertEqual(self.run_sync(self.a).counts["same"], 1)
        self.assertEqual(self.store.events.count("PUT"), 1)
        self.assertEqual(self.download(), b"new content")


    def test_empty_file_and_no_deletion_when_source_disappears(self):
        self.path.write_bytes(b"")
        self.assertEqual(self.run_sync(self.a).counts["uploaded"], 1)
        self.path.unlink()
        empty = self.root / "empty"
        empty.mkdir()
        data = transfer.transfer_directory(empty, self.token, None, database=self.a)
        self.assertFalse(data.errors)
        self.assertEqual(self.download(), b"")

    def test_second_account_cannot_access_same_folders_or_objects(self):
        self.assertEqual(self.run_sync(self.a).counts["uploaded"], 1)
        other = bench.register()
        file_id = api.list_files(self.token, None)[0]["id"]
        folder = api.create_folder(self.token, "private", None)
        for route in (f"/files/{file_id}/download", f"/files?folderId={folder}"):
            with self.assertRaises(api.SyncError) as failure:
                api.sync_request(other, route, method="GET")
            self.assertEqual(failure.exception.status, 403)
        with self.assertRaises(api.SyncError) as failure:
            api.sync_request(other, "/files/sync-request", {
                "file": {"name": "other.txt", "folderId": folder, "sizeBytes": 1, "contentType": "text/plain"},
                "sha256": "a" * 64, "clientId": str(bench.uuid4()),
            })
        self.assertEqual(failure.exception.status, 403)
        self.assertEqual(self.store.events.count("PUT"), 1)

    def test_stale_folder_snapshot_cannot_overwrite_newer_remote_content(self):
        self.assertEqual(self.run_sync(self.a).counts["uploaded"], 1)
        self.assertEqual(self.run_sync(self.b).counts["same"], 1)
        old = api.list_files(self.token, None)
        self.path.write_bytes(b"later")
        self.assertEqual(self.run_sync(self.b).counts["uploaded"], 1)
        self.path.write_bytes(b"stale")
        with patch("sync.list_files", return_value=old):
            self.assertEqual(self.run_sync(self.a).conflicts, [self.path.name])
        self.assertEqual(self.download(), b"later")
        self.assertEqual(self.store.events.count("PUT"), 2)


if __name__ == "__main__":
    unittest.main(verbosity=2)
