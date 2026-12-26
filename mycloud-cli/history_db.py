"""Per-device synchronization history. Only the coordinator touches SQLite."""

import sqlite3
from pathlib import Path
from typing import NamedTuple
from uuid import uuid4


class Baseline(NamedTuple):
    file_id: str
    sha256: str


class History:
    def __init__(self, database: Path, server: str, account_id: str):
        database.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
        self.db = sqlite3.connect(database, timeout=5)
        self.scope = (server, account_id)
        self.db.execute("""
            CREATE TABLE IF NOT EXISTS baselines (
                server TEXT NOT NULL,
                account_id TEXT NOT NULL,
                local_path TEXT NOT NULL,
                folder_id TEXT NOT NULL,
                file_id TEXT NOT NULL,
                sha256 TEXT NOT NULL,
                PRIMARY KEY (server, account_id, local_path, folder_id)
            ) WITHOUT ROWID
        """)

        with self.db:
            self.db.execute("CREATE TABLE IF NOT EXISTS installation (singleton INTEGER PRIMARY KEY, client_id TEXT NOT NULL)")
            self.db.execute("INSERT OR IGNORE INTO installation VALUES (1, ?)", (str(uuid4()),))
            self.client_id = self.db.execute("SELECT client_id FROM installation WHERE singleton=1").fetchone()[0]

    def key(self, path: Path, folder_id: str | None):
        return (*self.scope, str(path.absolute()), folder_id or "")

    def lookup(self, path: Path, folder_id: str | None) -> Baseline | None:
        row = self.db.execute("""
            SELECT file_id, sha256 FROM baselines
            WHERE server=? AND account_id=? AND local_path=? AND folder_id=?
        """, self.key(path, folder_id)).fetchone()
        return Baseline(*row) if row else None

    def record(self, path: Path, folder_id: str | None, mark: Baseline):
        with self.db:
            self.db.execute("""
                INSERT INTO baselines VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT(server, account_id, local_path, folder_id)
                DO UPDATE SET file_id=excluded.file_id, sha256=excluded.sha256
            """, (*self.key(path, folder_id), *mark))

    def close(self):
        self.db.close()
