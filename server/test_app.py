import io
import json
import tempfile
import unittest
from datetime import datetime, timezone
from pathlib import Path

from app import create_app


class CompetitionApiTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.db = Path(directory.name) / "test.sqlite3"
        self.clock = datetime(2026, 11, 30, 12, tzinfo=timezone.utc).timestamp()
        self.admin = "test-admin"
        self.first = "a" * 43
        self.second = "b" * 43
        self.app = create_app(self.db, self.admin, lambda: self.clock)

    def call(self, method, url, payload=None, token=None):
        path, _, query = url.partition("?")
        body = json.dumps(payload).encode() if payload is not None else b""
        response = {}
        def start(status, headers):
            response.update(status=int(status.split()[0]), headers=dict(headers))
        output = b"".join(self.app({
            "REQUEST_METHOD": method, "PATH_INFO": path, "QUERY_STRING": query,
            "CONTENT_TYPE": "application/json", "CONTENT_LENGTH": str(len(body)),
            "wsgi.input": io.BytesIO(body), "HTTP_AUTHORIZATION": f"Bearer {token}" if token else "",
        }, start))
        if response["headers"]["Content-Type"] == "application/json":
            output = json.loads(output)
        return response["status"], output

    def event(self, **changes):
        payload = {"title": "November walking challenge", "description": "Log your walking steps.",
                   "metric": "walk_steps", "target": 5_000, "starts_at": "2026-11-30T00:00:00Z",
                   "ends_at": "2026-12-01T00:00:00Z"} | changes
        result, event = self.call("POST", "/api/v1/admin/competitions", payload, self.admin)
        self.assertEqual(result, 201)
        return event["id"]

    def put(self, token, name, metrics, *, event=None, score=None):
        return self.call("PUT", "/api/v1/profile", {
            "name": name,
            "metrics": metrics,
            "competitions": [event] if event else [],
            "scores": {event: score} if event and score is not None else {},
        }, token)

    def test_scope_and_removal(self):
        event = self.event()
        status, created = self.put(self.first, "<Runner>", {"walk_steps": 7_500, "pushups": 20}, event=event, score=5_100)
        self.assertEqual(status, 200)
        profile_url = f"/api/v1/profiles/{created['id']}"
        self.assertEqual(self.call("GET", profile_url)[1]["metrics"], {"walk_steps": 7500, "pushups": 20})

        status, _ = self.put(self.second, "Other runner", {"walk_steps": 9_000}, event=event, score=5_300)
        self.assertEqual(status, 200)
        challenge_url = f"/api/v1/competitions/{event}"
        results = self.call("GET", challenge_url)[1]["results"]
        self.assertEqual([(row["rank"], row["name"]) for row in results], [(1, "Other runner"), (2, "<Runner>")])
        published = self.call("GET", profile_url)[1]
        self.assertEqual(published["ranks"]["walk_steps"], 2)
        self.assertEqual(published["competitions"][0]["rank"], 2)

        _, updated = self.put(self.first, "New name", {"pushups": 21}, event=event)
        self.assertEqual(updated["id"], created["id"])
        self.assertEqual(self.call("GET", "/api/v1/leaderboard?metric=walk_steps")[1]["total"], 1)
        self.assertEqual(self.call("GET", challenge_url)[1]["total"], 1)
        self.assertEqual(self.call("GET", profile_url)[1]["metrics"], {"pushups": 21})

        self.assertEqual(self.call("DELETE", "/api/v1/profile", token=self.first)[0], 200)
        self.assertEqual(self.call("GET", profile_url)[0], 404)
        self.assertEqual(self.call("GET", "/api/v1/leaderboard?metric=pushups")[1]["total"], 0)
        self.assertEqual(self.call("DELETE", "/api/v1/profile", token=self.first)[0], 200)

    def test_server_controls_open_and_finished_events(self):
        event = self.event(starts_at="2026-11-30T13:00:00Z", ends_at="2026-11-30T14:00:00Z")
        url = f"/api/v1/competitions/{event}"
        self.put(self.first, "Runner", {"walk_steps": 9000}, event=event, score=4000)
        self.assertEqual(self.call("GET", url)[1]["total"], 0)
        self.clock += 3_600
        self.put(self.first, "Runner", {"walk_steps": 9000}, event=event, score=4000)
        self.assertEqual(self.call("GET", url)[1]["results"][0]["score"], 4000)
        self.clock += 3_600
        self.put(self.first, "Runner", {"walk_steps": 12_000}, event=event, score=9000)
        self.assertEqual(self.call("GET", url)[1]["results"][0]["score"], 4000)
        self.app = create_app(self.db, self.admin, lambda: self.clock)
        self.assertEqual(self.call("GET", url)[1]["competition"]["status"], "closed")
        self.assertEqual(self.call("GET", url)[1]["total"], 1)
        self.put(self.first, "Runner", {"walk_steps": 12_000})
        self.assertEqual(self.call("GET", url)[1]["total"], 0)

    def test_validation_and_web_pages(self):
        self.assertEqual(self.call("POST", "/api/v1/admin/competitions", {}, self.second)[0], 401)
        self.assertEqual(self.call("PUT", "/api/v1/profile", {"name": "Runner", "metrics": {"pushups": 1}}, "bad")[0], 401)
        self.assertEqual(self.call("PUT", "/api/v1/profile", {
            "name": "Runner", "metrics": {"pushups": 1}, "route": [[10, 20]]
        }, self.first)[0], 400)
        self.assertEqual(self.put(self.first, "Runner", {"load": 10})[0], 400)
        self.assertEqual(self.put(self.first, "Runner", {"pushups": True})[0], 400)
        self.assertEqual(self.call("GET", "/api/v1/health"), (200, {"ok": True, "version": 1}))
        self.assertIn(b"<title>RepMind Community", self.call("GET", "/")[1])
        self.assertIn(b'id="competition-form"', self.call("GET", "/admin")[1])
        self.assertEqual(self.call("GET", "/../app.py")[0], 404)


if __name__ == "__main__":
    unittest.main()
