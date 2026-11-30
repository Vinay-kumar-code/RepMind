"""RepMind's opt-in competitions API and public website."""

import argparse
import hashlib
import hmac
import json
import logging
import os
import re
import sqlite3
from contextlib import closing, contextmanager
from datetime import datetime, timezone
from pathlib import Path
from socketserver import ThreadingMixIn
from urllib.parse import parse_qs
from uuid import uuid4
from wsgiref.simple_server import WSGIServer, make_server

METRICS = {
    "walk_steps": "Walking steps",
    "run_meters": "Running distance (m)",
    "pushups": "Push-ups",
    "squats": "Squats",
    "active_minutes": "Workout minutes",
}
ASSETS = {
    "/": ("index.html", "text/html; charset=utf-8"),
    "/admin": ("admin.html", "text/html; charset=utf-8"),
    "/styles.css": ("styles.css", "text/css; charset=utf-8"),
    "/site.js": ("site.js", "text/javascript; charset=utf-8"),
}
SCHEMA = """
CREATE TABLE IF NOT EXISTS profiles (
    id TEXT PRIMARY KEY, token_hash TEXT UNIQUE NOT NULL, name TEXT NOT NULL
);
CREATE TABLE IF NOT EXISTS totals (
    profile_id TEXT REFERENCES profiles(id) ON DELETE CASCADE,
    metric TEXT NOT NULL, value INTEGER NOT NULL CHECK (value >= 0),
    PRIMARY KEY (profile_id, metric)
);
CREATE TABLE IF NOT EXISTS challenges (
    id TEXT PRIMARY KEY, title TEXT NOT NULL, description TEXT NOT NULL,
    metric TEXT NOT NULL, target INTEGER NOT NULL CHECK (target > 0),
    starts INTEGER NOT NULL, ends INTEGER NOT NULL CHECK (ends > starts)
);
CREATE TABLE IF NOT EXISTS entries (
    profile_id TEXT REFERENCES profiles(id) ON DELETE CASCADE,
    challenge_id TEXT REFERENCES challenges(id) ON DELETE CASCADE,
    score INTEGER NOT NULL CHECK (score >= 0),
    PRIMARY KEY (profile_id, challenge_id)
);
CREATE INDEX IF NOT EXISTS totals_rank ON totals(metric, value DESC);
CREATE INDEX IF NOT EXISTS entries_rank ON entries(challenge_id, score DESC);
"""
TOKEN_PATTERN = re.compile(r"[A-Za-z0-9_-]{43,128}")
ID_PATTERN = re.compile(r"[0-9a-f]{32}")
STATUS = {200: "OK", 201: "Created", 400: "Bad Request", 401: "Unauthorized",
          404: "Not Found", 411: "Length Required", 413: "Content Too Large",
          415: "Unsupported Media Type", 500: "Internal Server Error"}


class ApiError(Exception):
    def __init__(self, status, message):
        self.status = status
        super().__init__(message)


def utc(epoch_seconds):
    return datetime.fromtimestamp(epoch_seconds, timezone.utc).isoformat().replace("+00:00", "Z")


def unix(value):
    try:
        moment = datetime.fromisoformat(value.replace("Z", "+00:00"))
        if moment.utcoffset() is None or not 2000 <= moment.year <= 2100:
            raise ValueError
        return int(moment.timestamp())
    except (AttributeError, ValueError, OverflowError):
        raise ApiError(400, "Use a timestamp with a UTC offset.")


def text(value, maximum, *, required=True):
    if not isinstance(value, str) or len(value.strip()) > maximum:
        raise ApiError(400, f"Text must contain at most {maximum} characters.")
    value = value.strip()
    if (required and not value) or any(ord(ch) < 32 or ord(ch) == 127 for ch in value):
        raise ApiError(400, "Enter a valid text value.")
    return value


def count(value, minimum=0):
    if type(value) is not int or not minimum <= value <= 1_000_000_000:
        raise ApiError(400, f"Use a whole number between {minimum} and 1,000,000,000.")
    return value


def json_body(request):
    if request.get("CONTENT_TYPE", "").split(";", 1)[0] != "application/json":
        raise ApiError(415, "Send application/json.")
    try:
        size = int(request.get("CONTENT_LENGTH") or "0")
    except ValueError:
        raise ApiError(400, "Invalid content length.")
    if size <= 0:
        raise ApiError(411, "A JSON body is required.")
    if size > 48_000:
        raise ApiError(413, "The request was larger than 48 KB.")
    try:
        value = json.loads(request["wsgi.input"].read(size))
    except (ValueError, RecursionError):
        raise ApiError(400, "Invalid JSON.")
    if not isinstance(value, dict):
        raise ApiError(400, "Send a JSON object.")
    return value


def bearer(request):
    header = request.get("HTTP_AUTHORIZATION", "")
    return header[7:] if header.startswith("Bearer ") else ""


def challenge_json(row, now):
    return {
        "id": row["id"], "title": row["title"], "description": row["description"],
        "metric": row["metric"], "target": row["target"],
        "starts_at": utc(row["starts"]), "ends_at": utc(row["ends"]),
        "status": "upcoming" if now < row["starts"] else "open" if now < row["ends"] else "closed",
    }


def create_app(db_path, admin_token="", clock=None):
    db_path = Path(db_path)
    db_path.parent.mkdir(parents=True, exist_ok=True)
    assets = Path(__file__).with_name("web")
    clock = clock or (lambda: datetime.now(timezone.utc).timestamp())

    @contextmanager
    def connect():
        with closing(sqlite3.connect(db_path, timeout=10)) as db:
            db.row_factory = sqlite3.Row
            db.execute("PRAGMA foreign_keys = ON")
            with db:
                yield db

    with connect() as db:
        db.execute("PRAGMA journal_mode = WAL")
        db.executescript(SCHEMA)

    def page(request):
        try:
            return max(1, min(10_000, int(parse_qs(request.get("QUERY_STRING", "")).get("page", ["1"])[0])))
        except ValueError:
            raise ApiError(400, "Use a whole page number.")

    def rankings(db, request, key, *, challenge=False):
        current = page(request)
        source = ("entries", "challenge_id", "score") if challenge else ("totals", "metric", "value")
        table, column, value = source
        total = db.execute(f"SELECT COUNT(*) FROM {table} WHERE {column} = ? AND {value} > 0", (key,)).fetchone()[0]
        rows = db.execute(f"""
            SELECT profiles.id, profiles.name, {value} AS score,
                   RANK() OVER (ORDER BY {value} DESC) AS rank
            FROM {table} JOIN profiles ON profiles.id = {table}.profile_id
            WHERE {column} = ? AND {value} > 0
            ORDER BY rank, profiles.id LIMIT 25 OFFSET ?
        """, (key, (current - 1) * 25)).fetchall()
        return {"page": current, "total": total, "results": [dict(row) for row in rows]}

    def publish(db, request, token_hash):
        payload = json_body(request)
        if payload.keys() - {"name", "metrics", "competitions", "scores"}:
            raise ApiError(400, "This endpoint accepts only public display name and aggregate scores.")
        name = text(payload.get("name"), 30)
        metrics = payload.get("metrics")
        competitions = payload.get("competitions", [])
        scores = payload.get("scores", {})
        if not isinstance(metrics, dict) or not metrics or metrics.keys() - METRICS.keys():
            raise ApiError(400, "Choose at least one supported public metric.")
        if not isinstance(competitions, list) or len(competitions) > 150 or any(
            not isinstance(item, str) or not ID_PATTERN.fullmatch(item) for item in competitions
        ):
            raise ApiError(400, "Invalid competition list.")
        selected = set(competitions)
        if not isinstance(scores, dict) or scores.keys() - selected:
            raise ApiError(400, "Only scores for joined competitions may be sent.")
        metrics = {key: count(value) for key, value in metrics.items()}
        scores = {key: count(value) for key, value in scores.items()}

        db.execute("BEGIN IMMEDIATE")
        now = int(clock())
        row = db.execute("SELECT id FROM profiles WHERE token_hash = ?", (token_hash,)).fetchone()
        profile_id = row["id"] if row else uuid4().hex
        if row:
            db.execute("UPDATE profiles SET name = ? WHERE id = ?", (name, profile_id))
        else:
            db.execute("INSERT INTO profiles VALUES (?, ?, ?)", (profile_id, token_hash, name))
        db.execute("DELETE FROM totals WHERE profile_id = ?", (profile_id,))
        db.executemany("INSERT INTO totals VALUES (?, ?, ?)",
                       [(profile_id, metric, score) for metric, score in metrics.items()])

        existing = db.execute("""
            SELECT entries.challenge_id, challenges.metric FROM entries
            JOIN challenges ON challenges.id = entries.challenge_id WHERE profile_id = ?
        """, (profile_id,))
        removals = [(profile_id, row["challenge_id"]) for row in existing
                    if row["challenge_id"] not in selected or row["metric"] not in metrics]
        db.executemany("DELETE FROM entries WHERE profile_id = ? AND challenge_id = ?", removals)
        for challenge_id in selected:
            challenge = db.execute("SELECT * FROM challenges WHERE id = ?", (challenge_id,)).fetchone()
            if not challenge or challenge["metric"] not in metrics or now >= challenge["ends"]:
                continue
            if now < challenge["starts"] or challenge_id not in scores:
                db.execute("INSERT OR IGNORE INTO entries VALUES (?, ?, 0)", (profile_id, challenge_id))
            else:
                db.execute("""
                    INSERT INTO entries VALUES (?, ?, ?)
                    ON CONFLICT(profile_id, challenge_id) DO UPDATE SET score = excluded.score
                """, (profile_id, challenge_id, scores[challenge_id]))
        return 200, {"id": profile_id, "profile_path": f"/?profile={profile_id}"}

    def dispatch(request, method, path):
        if method == "GET" and path in ASSETS:
            filename, mime = ASSETS[path]
            return 200, mime, (assets / filename).read_bytes()
        now = int(clock())
        with connect() as db:
            if method == "GET":
                db.execute("BEGIN")
            if method == "GET" and path == "/api/v1/health":
                return 200, {"ok": db.execute("SELECT 1").fetchone()[0] == 1, "version": 1}
            if method == "GET" and path == "/api/v1/competitions":
                rows = db.execute("SELECT * FROM challenges ORDER BY ends DESC").fetchall()
                return 200, {"competitions": [challenge_json(row, now) for row in rows], "server_time": utc(now)}
            if method == "GET" and path.startswith("/api/v1/competitions/"):
                challenge_id = path.rsplit("/", 1)[1]
                row = db.execute("SELECT * FROM challenges WHERE id = ?", (challenge_id,)).fetchone()
                if not row:
                    raise ApiError(404, "Competition not found.")
                return 200, {"competition": challenge_json(row, now),
                             **rankings(db, request, challenge_id, challenge=True)}
            if method == "GET" and path == "/api/v1/leaderboard":
                metric = parse_qs(request.get("QUERY_STRING", "")).get("metric", ["walk_steps"])[0]
                if metric not in METRICS:
                    raise ApiError(400, "Unknown metric.")
                return 200, {"metric": metric, **rankings(db, request, metric)}
            if method == "GET" and path.startswith("/api/v1/profiles/"):
                profile_id = path.rsplit("/", 1)[1]
                row = db.execute("SELECT id, name FROM profiles WHERE id = ?", (profile_id,)).fetchone()
                if not row:
                    raise ApiError(404, "Public profile not found.")
                totals = db.execute("""
                    SELECT t.metric, t.value,
                           CASE WHEN t.value > 0 THEN 1 + (SELECT COUNT(*) FROM totals h
                               WHERE h.metric = t.metric AND h.value > t.value) END AS rank
                    FROM totals t WHERE t.profile_id = ?
                """, (profile_id,)).fetchall()
                competitions = db.execute("""
                    SELECT c.id, c.title, c.metric, e.score,
                           CASE WHEN e.score > 0 THEN 1 + (SELECT COUNT(*) FROM entries h
                               WHERE h.challenge_id = e.challenge_id AND h.score > e.score) END AS rank
                    FROM entries e JOIN challenges c ON c.id = e.challenge_id
                    WHERE e.profile_id = ? ORDER BY c.ends DESC
                """, (profile_id,)).fetchall()
                return 200, {
                    **dict(row), "metrics": {entry["metric"]: entry["value"] for entry in totals},
                    "ranks": {entry["metric"]: entry["rank"] for entry in totals},
                    "competitions": [dict(entry) for entry in competitions],
                }
            if path == "/api/v1/profile" and method in ("PUT", "DELETE"):
                secret = bearer(request)
                if not TOKEN_PATTERN.fullmatch(secret):
                    raise ApiError(401, "A profile token is required.")
                token_hash = hashlib.sha256(secret.encode()).hexdigest()
                if method == "DELETE":
                    db.execute("DELETE FROM profiles WHERE token_hash = ?", (token_hash,))
                    return 200, {"removed": True}
                return publish(db, request, token_hash)
            if method == "POST" and path == "/api/v1/admin/competitions":
                token = bearer(request)
                if not admin_token or not hmac.compare_digest(token.encode(), admin_token.encode()):
                    raise ApiError(401, "Enter a valid competition admin token.")
                payload = json_body(request)
                title = text(payload.get("title"), 80)
                description = text(payload.get("description", ""), 350, required=False)
                metric = payload.get("metric")
                if not isinstance(metric, str) or metric not in METRICS:
                    raise ApiError(400, "Choose a supported metric.")
                target = count(payload.get("target"), 1)
                starts, ends = unix(payload.get("starts_at")), unix(payload.get("ends_at"))
                if ends <= max(now, starts):
                    raise ApiError(400, "The end must be in the future and after the start.")
                challenge_id = uuid4().hex
                db.execute("INSERT INTO challenges VALUES (?, ?, ?, ?, ?, ?, ?)",
                           (challenge_id, title, description, metric, target, starts, ends))
                row = db.execute("SELECT * FROM challenges WHERE id = ?", (challenge_id,)).fetchone()
                return 201, challenge_json(row, now)
        raise ApiError(404, "Page or endpoint not found.")

    def app(request, start_response):
        try:
            result = dispatch(request, request["REQUEST_METHOD"], request["PATH_INFO"])
            if len(result) == 3:
                status, mime, body = result
            else:
                status, data = result
                mime, body = "application/json", json.dumps(data, ensure_ascii=False).encode()
        except ApiError as error:
            status, mime, body = error.status, "application/json", json.dumps({"error": str(error)}).encode()
        except Exception:
            logging.exception("RepMind request failed")
            status, mime, body = 500, "application/json", b'{"error":"Server error. Please try again."}'
        start_response(f"{status} {STATUS[status]}", [
            ("Content-Type", mime), ("Content-Length", str(len(body))), ("Cache-Control", "no-store"),
            ("X-Content-Type-Options", "nosniff"), ("Referrer-Policy", "no-referrer"),
            ("Content-Security-Policy", "default-src 'self'; object-src 'none'; base-uri 'none'; frame-ancestors 'none'"),
        ])
        return [body]

    return app


class LocalServer(ThreadingMixIn, WSGIServer):
    daemon_threads = True


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--host", default=os.environ.get("REPMIND_HOST", "127.0.0.1"))
    parser.add_argument("--port", type=int, default=int(os.environ.get("PORT", "8080")))
    parser.add_argument("--db", default=os.environ.get("REPMIND_DB", "data/repmind.sqlite3"))
    args = parser.parse_args()
    application = create_app(args.db, os.environ.get("REPMIND_ADMIN_TOKEN", ""))
    with make_server(args.host, args.port, application, server_class=LocalServer) as httpd:
        print(f"Local: http://{args.host}:{httpd.server_port}", flush=True)
        httpd.serve_forever()
