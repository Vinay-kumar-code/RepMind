# RepMind | Track Mate V4

RepMind is an open-source Android workout tracker. Track Mate V4 is the name shown on your device. Use the camera to count reps and time holds, track walks and runs, and plan your training. Camera processing, exercise guides, saved routes, and workout history work offline.

## What you can track

| Feature | What it does |
| --- | --- |
| Camera workouts | Count reps or time holds for 31 exercises using the on-device MediaPipe pose model. Exercises include push-ups, squats, pull-ups, Romanian deadlifts, bent-over rows, burpees, chair sit-to-stands, and wall sits. |
| Exercise guides and pins | Find illustrated setup and movement cues for all 35 built-in activities in **Workouts**. Bookmark an activity to move it to the top of the library. Pinned camera exercises also appear first in the session picker. |
| Outdoor cardio | Track walks and runs with the screen off after starting in the app. Save the GPS route and view its trace from **History**, including offline. |
| Intervals and treadmill | Alternate walking and running with time- or distance-based stages. Indoor mode uses steps to estimate distance and lets you enter the treadmill distance before saving. |
| Manual logging | Log workouts, including cycling and swimming. Add weight in kilograms, effort from 1 to 10, a workout mode, and tags where supported. |
| Training and progress | Set goals in the weekly training plan and see how saved workouts count toward them. Review personal record history, workout trends, streaks, and XP. |

The camera needs a clear view of the joints used for the exercise. The illustrated guides show suggested positions and camera angles. Rep counts and form feedback are estimates based on visible landmarks.

## Settings and privacy

- **Health Connect** lets you grant step, workout import, and workout export access independently on supported devices. Use **Import recent workouts** or **Export pending workouts** to sync on demand. With step access, the app can reconcile yesterday's step total when you reopen it.
- **Backups and integrations** includes JSON import and export and the optional Notion integration.
- **Workouts**, **Goals and reminders**, and **Appearance** contain tracking, target, reminder, and display preferences.

Workout history and route traces are stored locally. Public sharing starts off. If you choose to use a community server, go to **Settings → Sharing and competitions → Public profile and competitions**. Enter the server's HTTPS URL, choose a display name and the totals you want to share, then confirm publication. Available totals are walking steps, running distance, push-ups, squats, and active minutes. Competition participation is opt-in per event. GPS routes, weight, effort, tags, and full workout history are excluded from community uploads.

## Optional community server

The independent Python and SQLite service in [`server/`](server/) serves the community website and versioned API. Participants can compare scores on public leaderboards. Project admins can schedule time-limited competitions from the admin page. Competition scores come from saved workouts and are self-reported by the app.

Set up, test, or deploy the service with the instructions in the [server README](server/README.md). Use a trusted HTTPS endpoint to connect a phone. The Android app can be built and used without running the service.

## Build the Android app

Clone the repository and open it in Android Studio.

```sh
git clone https://github.com/Vinay-kumar-code/RepMind.git
cd RepMind
```


Install JDK 17 and Android SDK Platform 34. The minimum supported device version is Android 8.0 (API 26). Open the repository in Android Studio so it can locate the SDK, or set up the SDK before running the Gradle wrapper. The [pose model](app/src/main/assets/pose_landmarker_full.task) is included in the repository.

**Windows PowerShell**

```powershell
.\gradlew.bat testDebugUnitTest assembleDebug lintDebug
```

**macOS and Linux**

```sh
./gradlew testDebugUnitTest assembleDebug lintDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`. You can also download the `RepMind-debug-apk` artifact from a successful [GitHub Actions build](https://github.com/Vinay-kumar-code/RepMind/actions/workflows/build-apk.yml). An optional `MAPS_API_KEY` supplied through the build environment or `local.properties` enables a Google Maps basemap for live outdoor tracking. Saved route traces can be viewed without an API key.

Run the community server tests from the repository root with Python 3.11 or newer.

```sh
python -m unittest discover -s server
```

## Project layout

| Path | Contents |
| --- | --- |
| [`app/src/main/`](app/src/main/) | Kotlin Android app using Jetpack Compose, CameraX, MediaPipe, and Room |
| [`app/src/test/`](app/src/test/) | Android unit tests |
| [`server/`](server/) | Optional community website, API, tests, and Docker configuration |

## Contributing

Run the checks above before opening a pull request. For bug reports, include the app version, device model, Android version, and steps to reproduce. Add relevant Logcat output if available. [Open a GitHub issue](https://github.com/Vinay-kumar-code/RepMind/issues).

## License

RepMind is licensed under the [GNU General Public License v3.0](LICENSE).

Created by [Vinay Kumar](https://github.com/Vinay-kumar-code).
