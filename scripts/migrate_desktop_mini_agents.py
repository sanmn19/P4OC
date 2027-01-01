#!/usr/bin/env python3
"""One-time migration of Desktop-local mini-agent ask threads into OpenCode session metadata.

Desktop keeps ask threads in its local SQLite DB (state table, namespace `opencode.asks`). The
mobile app reads migrated threads from a session's `metadata.miniAgentThreads` array, so this
script copies those records onto the session each quote lives in (the side-chat session for
panel quotes, otherwise the parent session) without modifying the desktop DB.

Safety:
  * read-only SQLite access to the provided (backup) desktop DB
  * always prints a plan first unless --apply is given
  * --apply writes a rollback snapshot before any PATCH
  * --rollback SNAPSHOT restores the saved metadata
"""

from __future__ import annotations

import argparse
import base64
import json
import re
import sqlite3
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path

METADATA_KEY = "miniAgentThreads"
SERVICE_FILE = Path.home() / ".config" / "opencode" / "service.json"
BIDI_CHARS = "\u200e\u200f\u202a\u202b\u202c\u202d\u202e\u2066\u2067\u2068\u2069"
SESSION_RE = re.compile(r"ses_[A-Za-z0-9]+")


def normalize_mark(text: str) -> str:
    for ch in BIDI_CHARS:
        text = text.replace(ch, "")
    text = text.replace("\u202f", " ").replace("\u00a0", " ")
    text = re.sub(r"\s+", " ", text).strip()
    # Desktop's renderer pads inline code spans; drop spaces before common punctuation.
    return re.sub(r"\s+([:;,.)])", r"\1", text)


class Server:
    def __init__(self, base_url: str, username: str | None, password: str | None):
        self.base_url = base_url.rstrip("/")
        self.auth = None
        if password:
            token = base64.b64encode(f"{username or 'opencode'}:{password}".encode()).decode()
            self.auth = f"Basic {token}"

    def request(self, method: str, path: str, body: dict | None = None):
        data = json.dumps(body).encode() if body is not None else None
        req = urllib.request.Request(self.base_url + path, data=data, method=method)
        req.add_header("Accept", "application/json")
        if data is not None:
            req.add_header("Content-Type", "application/json")
        if self.auth:
            req.add_header("Authorization", self.auth)
        try:
            with urllib.request.urlopen(req, timeout=30) as resp:
                raw = resp.read()
        except urllib.error.HTTPError as error:
            detail = error.read().decode(errors="replace")[:500]
            raise RuntimeError(f"{method} {path} failed: HTTP {error.code} {detail}") from error
        if not raw:
            return None
        return json.loads(raw.decode())

    def get_session(self, session_id: str) -> dict:
        payload = self.request("GET", f"/api/session/{session_id}")
        return payload.get("data", payload)

    def patch_metadata(self, session_id: str, metadata: dict) -> dict:
        self.request("PATCH", f"/api/session/{session_id}", {"metadata": metadata})
        return self.get_session(session_id)


def load_desktop_ask_rows(db_path: Path) -> list[tuple[str, str]]:
    uri = f"file:{db_path}?mode=ro"
    con = sqlite3.connect(uri, uri=True)
    try:
        return con.execute("SELECT key, value FROM state WHERE name = 'opencode.asks' ORDER BY key").fetchall()
    finally:
        con.close()


def thread_target_session(stored_session: str, thread: dict) -> str:
    anchor = thread.get("anchor") or {}
    if anchor.get("panel"):
        paths = [anchor.get("path", "")] + [m.get("path", "") for m in thread.get("marks", [])]
        for path in paths:
            for sid in SESSION_RE.findall(path):
                if sid != stored_session:
                    return sid
    return stored_session


def build_records(server: Server, rows: list[tuple[str, str]]) -> tuple[dict[str, list[dict]], dict]:
    """Return {target_session: [record]} and {target_session: stored_parent_session}."""
    grouped: dict[str, list[dict]] = {}
    parents: dict[str, str] = {}
    session_cache: dict[str, dict] = {}

    def session(sid: str) -> dict:
        if sid not in session_cache:
            session_cache[sid] = server.get_session(sid)
        return session_cache[sid]

    for key, value in rows:
        if not key.startswith("asks:"):
            continue
        stored_session = key.split(":", 1)[1]
        data = json.loads(value)
        for thread in data.get("threads", []):
            target = thread_target_session(stored_session, thread)
            target_info = session(target)
            if target != stored_session:
                if target_info.get("parentID") != stored_session:
                    raise RuntimeError(
                        f"thread {thread.get('id')}: side-chat {target} is not a child of {stored_session}"
                    )
                if not (target_info.get("metadata") or {}).get("sidechat"):
                    raise RuntimeError(f"thread {thread.get('id')}: {target} is not a sidechat session")
            marks = []
            for mark in thread.get("marks", []):
                cleaned = normalize_mark(mark.get("text", ""))
                if cleaned and cleaned not in marks:
                    marks.append(cleaned)
            if not marks:
                print(f"WARN thread {thread.get('id')} on {stored_session} has no marks; skipping", file=sys.stderr)
                continue
            ask_session = thread.get("session") or None
            if ask_session:
                try:
                    session(ask_session)
                except RuntimeError as error:
                    print(f"WARN thread {thread.get('id')}: ask child {ask_session} unreachable ({error}); storing null")
                    ask_session = None
            created = int(thread.get("created") or 0)
            source_key = f"desktop:{thread.get('id')}:{created}"
            record = {
                "sourceKey": source_key,
                "quote": thread.get("quote", ""),
                "askSessionId": ask_session,
                "createdAt": created,
                "messages": [
                    {"role": m.get("role", "user"), "text": m.get("text", "")}
                    for m in thread.get("messages", [])
                ],
                "marks": marks,
            }
            grouped.setdefault(target, []).append(record)
            parents[target] = stored_session
    return grouped, parents


def merged_metadata(existing: dict | None, records: list[dict]) -> dict:
    metadata = dict(existing or {})
    current = metadata.get(METADATA_KEY)
    by_key: dict[str, dict] = {}
    if isinstance(current, list):
        for item in current:
            if isinstance(item, dict) and isinstance(item.get("sourceKey"), str):
                by_key[item["sourceKey"]] = item
    for record in records:
        by_key[record["sourceKey"]] = record
    metadata[METADATA_KEY] = list(by_key.values())
    return metadata


def print_plan(server: Server, grouped: dict[str, list[dict]], parents: dict[str, str]) -> None:
    for target, records in grouped.items():
        info = server.get_session(target)
        existing = info.get("metadata") or {}
        print(f"\nTARGET {target}")
        print(f"  title: {info.get('title')}")
        print(f"  parent: {info.get('parentID')} (stored under {parents[target]})")
        print(f"  existing metadata keys: {sorted(existing.keys())}")
        for record in records:
            print(
                f"  + {record['sourceKey']}: quote={record['quote'][:60]!r} "
                f"marks={len(record['marks'])} messages={len(record['messages'])} ask={record['askSessionId']}"
            )


def apply_migration(
    server: Server,
    grouped: dict[str, list[dict]],
    snapshot_path: Path,
) -> None:
    snapshot: dict = {"createdAt": int(time.time() * 1000), "server": server.base_url, "sessions": {}}
    planned: dict[str, dict] = {}
    for target, records in grouped.items():
        info = server.get_session(target)
        before = info.get("metadata")
        after = merged_metadata(before, records)
        snapshot["sessions"][target] = {"beforeMetadata": before, "afterMetadata": after}
        planned[target] = after
    snapshot_path.parent.mkdir(parents=True, exist_ok=True)
    snapshot_path.write_text(json.dumps(snapshot, indent=1))
    print(f"\nRollback snapshot written: {snapshot_path}")

    for target, metadata in planned.items():
        updated = server.patch_metadata(target, metadata)
        actual = updated.get("metadata") or {}
        expected_keys = {r["sourceKey"] for r in grouped[target]}
        stored_keys = {
            t.get("sourceKey") for t in actual.get(METADATA_KEY, []) if isinstance(t, dict)
        }
        missing = expected_keys - stored_keys
        if missing:
            raise RuntimeError(f"{target}: metadata verification failed, missing {missing}")
        for key, value in (snapshot["sessions"][target]["beforeMetadata"] or {}).items():
            if key != METADATA_KEY and actual.get(key) != value:
                raise RuntimeError(f"{target}: existing metadata key {key} changed unexpectedly")
        print(f"OK {target}: added {len(grouped[target])} thread(s); metadata keys={sorted(actual.keys())}")


def rollback(server: Server, snapshot_path: Path) -> None:
    snapshot = json.loads(snapshot_path.read_text())
    for target, entry in snapshot["sessions"].items():
        before = entry.get("beforeMetadata")
        server.patch_metadata(target, before if before is not None else {})
        print(f"ROLLED BACK {target}")


def resolve_server(args) -> Server:
    password = args.password
    if password is None and not args.no_auth and SERVICE_FILE.is_file():
        try:
            password = json.loads(SERVICE_FILE.read_text()).get("password")
        except Exception as error:
            print(f"WARN could not read {SERVICE_FILE}: {error}", file=sys.stderr)
    return Server(args.server_url, args.username, password)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--desktop-db", type=Path, help="Desktop opencode.sqlite (use a backup copy)")
    parser.add_argument("--server-url", default="http://127.0.0.1:49374")
    parser.add_argument("--username", default="opencode")
    parser.add_argument("--password", default=None)
    parser.add_argument("--no-auth", action="store_true")
    parser.add_argument("--apply", action="store_true", help="Write metadata changes to the server")
    parser.add_argument("--snapshot", type=Path, default=None, help="Rollback snapshot path for --apply")
    parser.add_argument("--rollback", type=Path, default=None, help="Restore metadata from a snapshot")
    args = parser.parse_args()

    server = resolve_server(args)
    if args.rollback:
        rollback(server, args.rollback)
        return 0
    if args.desktop_db is None:
        parser.error("--desktop-db is required unless --rollback is used")

    grouped, parents = build_records(server, load_desktop_ask_rows(args.desktop_db))
    print_plan(server, grouped, parents)
    if not args.apply:
        print("\nDRY RUN: no changes written. Re-run with --apply --snapshot <path>.")
        return 0
    if args.snapshot is None:
        parser.error("--snapshot is required with --apply")
    apply_migration(server, grouped, args.snapshot)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
