# RepMind Community server

The Android app keeps workout history, training goals, route traces, weight, effort and tags in its local Room database. The community service is optional and has its own SQLite database. A participant uses **Settings → Sharing and competitions → Public profile and competitions** to enter an HTTPS server URL, choose a public name and metrics, and confirm publication. They can join or leave each competition there and open the website to see rankings.

## Run locally

From this folder with Python 3.11 or newer:

```sh
python app.py --db data/repmind.sqlite3
python -m unittest -v test_app
```

Open `http://127.0.0.1:8080/` for the community page. Set `REPMIND_ADMIN_TOKEN` in the server environment before starting it to enable publishing at `/admin`. The admin page converts the entered dates and times from the browser's local time zone to UTC. An unset token disables admin writes.

## Deploy later

Run one service instance with a persistent writable volume and terminate TLS in your hosting platform or reverse proxy. The included Dockerfile uses Gunicorn. Supply a randomly generated admin token through your host's secret manager and keep the volume backed up.

```sh
docker build -t repmind-community .
docker run -d --name repmind-community --env REPMIND_ADMIN_TOKEN \
  -p 127.0.0.1:8080:8080 -v repmind-community-data:/data repmind-community
```

Point your HTTPS domain at the service, configure request rate limits and access logs at the reverse proxy, and open `/api/v1/health` to check readiness. On Android, enter the HTTPS site URL or the corresponding URL ending in `/api/v1`. The local development server uses HTTP for browser and API testing. Use a trusted HTTPS endpoint to connect a phone.

## API

| Method and path | Behavior |
| --- | --- |
| `GET /api/v1/health` | Readiness check |
| `GET /api/v1/leaderboard?metric=walk_steps&page=1` | Public rankings with 25 rows per page |
| `GET /api/v1/profiles/{id}` | Public display name, selected totals, and ranks |
| `GET /api/v1/competitions` | Scheduled competitions and server time |
| `GET /api/v1/competitions/{id}?page=1` | Competition and public standings |
| `PUT /api/v1/profile` | Create or replace the public name, selected totals, and competition participation |
| `DELETE /api/v1/profile` | Remove the public profile and its rankings |
| `POST /api/v1/admin/competitions` | Schedule a competition using the admin token |

The two profile write endpoints use a randomly generated participant bearer token stored by the Android app. Keep the app install until the site confirms removal. The server stores a hash of that token. Admin writes use a separate server-side secret. Available metrics are `walk_steps`, `run_meters`, `pushups`, `squats`, and `active_minutes`. The app submits a public display name, chosen aggregate totals, and scores for joined contests. Other fields are rejected.

Public totals include existing saved workouts. Competition scores use saved workouts in the competition window. Automatically tracked workouts have to fit entirely within the window. Publish a final score before the closing time. Finished contests keep the last accepted score, and withdrawing sharing removes the entry. Scores are self-reported by the Android client. Keep that in mind when setting stakes and deciding whether to open the service to untrusted participants. If the phone is offline, local workouts remain available and public updates retry on a later save, when the app resumes, or from **Sync now**. Public removal takes effect when the server accepts it.
