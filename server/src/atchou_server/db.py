import sqlite3
import threading
from pathlib import Path

SCHEMA = """
CREATE TABLE IF NOT EXISTS posts (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    author TEXT NOT NULL DEFAULT '',
    sender TEXT NOT NULL DEFAULT '',
    created_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%SZ','now')),
    show_on TEXT,
    pinned INTEGER NOT NULL DEFAULT 0,
    exclude_from_rotation INTEGER NOT NULL DEFAULT 0,
    show_author INTEGER NOT NULL DEFAULT 0,
    params TEXT NOT NULL DEFAULT '{}',
    shown_at TEXT
);
CREATE TABLE IF NOT EXISTS authors (
    name TEXT PRIMARY KEY,
    last_used TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%SZ','now'))
);
CREATE TABLE IF NOT EXISTS rotation_state (
    id INTEGER PRIMARY KEY CHECK (id = 1),
    data TEXT NOT NULL
);
CREATE TABLE IF NOT EXISTS devices (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    name TEXT NOT NULL,
    token_hash TEXT NOT NULL UNIQUE,
    created_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%SZ','now')),
    current_post_id INTEGER,
    advanced_at TEXT,
    last_seen TEXT,
    battery_pct REAL,
    battery_mv INTEGER,
    expected_wake TEXT
);
"""


class Result:
    """Rows already fetched, so no cursor is left open for another thread's commit to reset."""

    def __init__(self, rows, lastrowid, rowcount):
        self._rows, self.lastrowid, self.rowcount = rows, lastrowid, rowcount

    def fetchone(self):
        return self._rows[0] if self._rows else None

    def fetchall(self):
        return list(self._rows)

    def __iter__(self):
        return iter(self._rows)


class Database:
    """One shared SQLite connection used from the request threads: every statement runs under a lock."""

    def __init__(self, raw: sqlite3.Connection):
        self._raw, self._lock = raw, threading.RLock()

    def execute(self, sql, params=()):
        with self._lock:
            cur = self._raw.execute(sql, params)
            return Result(cur.fetchall() if cur.description else [], cur.lastrowid, cur.rowcount)

    def executescript(self, sql):
        with self._lock:
            self._raw.executescript(sql)

    def commit(self):
        with self._lock:
            self._raw.commit()


def connect(path: Path) -> Database:
    raw = sqlite3.connect(path, check_same_thread=False)
    raw.row_factory = sqlite3.Row
    conn = Database(raw)
    conn.executescript(SCHEMA)
    columns = {r["name"] for r in conn.execute("PRAGMA table_info(posts)")}
    if "overlay" not in columns:
        conn.execute("ALTER TABLE posts ADD COLUMN overlay TEXT NOT NULL DEFAULT '[]'")
        # The sender is now the first name only.
        for r in conn.execute("SELECT id, sender FROM posts WHERE sender LIKE '% %'").fetchall():
            conn.execute("UPDATE posts SET sender = ? WHERE id = ?", (r["sender"].split()[0], r["id"]))
        conn.commit()
    if "shown_at" not in columns:
        conn.execute("ALTER TABLE posts ADD COLUMN shown_at TEXT")
        conn.commit()
    if "expected_wake" not in {r["name"] for r in conn.execute("PRAGMA table_info(devices)")}:
        conn.execute("ALTER TABLE devices ADD COLUMN expected_wake TEXT")
        conn.commit()
    return conn
