import unittest
from pathlib import Path
from unittest.mock import patch

from sync import both_changed, index_files


class ConflictTests(unittest.TestCase):
    def test_only_divergent_edits_on_both_sides_conflict(self):
        self.assertTrue(both_changed("original", "local", "cloud"))
        self.assertFalse(both_changed("original", "same", "same"))
        self.assertFalse(both_changed("original", "original", "cloud"))
        self.assertFalse(both_changed("original", "local", "original"))


class DirectoryIndexTests(unittest.TestCase):
    @patch("sync.list_files")
    def test_same_name_in_different_folders_and_empty_listing(self, listing):
        listing.side_effect = [
            [{"name": "main.py", "sha256": None}],
            [{"name": "main.py", "sha256": "b" * 64}],
            [],
        ]
        folders = {
            Path("src"): "source",
            Path("test"): "tests",
            Path("new"): "new",
            Path("empty"): "empty",
        }
        paths = [Path(name) for name in ("src/main.py", "test/main.py", "new/a", "new/b")]
        index = index_files("token", folders, paths)

        self.assertEqual(listing.call_count, 3)
        self.assertIsNone(index["source"]["main.py"]["sha256"])
        self.assertEqual(index["tests"]["main.py"]["sha256"], "b" * 64)
        self.assertEqual(index["new"], {})
        self.assertNotIn("empty", index)
