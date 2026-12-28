# Flank

<p align="center">
  <img src=".github/Images/logo.PNG" width="160" alt="Flank Logo">
</p>

<p align="center">
  Your ultimate companion for Valorant esports coverage, delivering live matches, rankings, and news in a beautifully crafted native app for iPhone and Android.
</p>

<p align="center">
  <img src="https://img.shields.io/badge/iOS-26.0+-blue.svg" alt="iOS 26.0+">
  <img src="https://img.shields.io/badge/swift-%23FA7343.svg?style=flat&logo=swift&logoColor=white" alt="Swift">
  <img src="https://img.shields.io/badge/swiftui-%2302569B.svg?style=flat&logo=swift&logoColor=white" alt="SwiftUI">
  <img src="https://img.shields.io/badge/Android-9+-3DDC84.svg?logo=android&logoColor=white" alt="Android 9+">
  <img src="https://img.shields.io/badge/Jetpack%20Compose-4285F4.svg?logo=jetpackcompose&logoColor=white" alt="Jetpack Compose">
</p>

## Get the app

- **iPhone** (iOS 26 or later): [Flank on the App Store](https://apps.apple.com/app/id6499212658).
- **Android** (9 or later): download
  [`flank.apk`](https://github.com/Chefski/Flank/releases/download/android-dev/flank.apk) on your
  phone and open it. Android asks once whether your browser may install apps. Later builds install
  over it and keep your favourites. This is the latest build of `dev`; those of `main` are on the
  [Releases](https://github.com/Chefski/Flank/releases) page.

## Screenshots

<p align="center">
  <a href="ios/AppStore/screenshots/01-matches.png"><img src=".github/Images/01-matches.png" width="24%" alt="Match scoreboard and maps"></a>
  <a href="ios/AppStore/screenshots/02-round-replay.png"><img src=".github/Images/02-round-replay.png" width="24%" alt="Round replay with player positions"></a>
  <a href="ios/AppStore/screenshots/03-player-stats.png"><img src=".github/Images/03-player-stats.png" width="24%" alt="Player stats for each map"></a>
  <a href="ios/AppStore/screenshots/04-schedule.png"><img src=".github/Images/04-schedule.png" width="24%" alt="VCT match schedule"></a>
  <a href="ios/AppStore/screenshots/05-tournaments.png"><img src=".github/Images/05-tournaments.png" width="24%" alt="Tournament placements"></a>
  <a href="ios/AppStore/screenshots/06-team-maps.png"><img src=".github/Images/06-team-maps.png" width="24%" alt="Team map win rates"></a>
  <a href="ios/AppStore/screenshots/07-reminders.png"><img src=".github/Images/07-reminders.png" width="24%" alt="Match reminders"></a>
  <a href="ios/AppStore/screenshots/08-rankings.png"><img src=".github/Images/08-rankings.png" width="24%" alt="Team rankings by region"></a>
</p>

On an opened Android foldable, a list and its page sit side by side:

<p align="center">
  <img src=".github/Images/09-android-foldable.png" width="60%" alt="Results on the left half of an open foldable, a match on the right half">
</p>

## Features

- 🎮 **Live Matches**: Stay updated with ongoing professional Valorant matches
- 🗺️ **Match Details**: Scoreboards for each map, how every round was won, and a round replay with player positions
- 🗓️ **Events**: Brackets, standings and matches of every tournament
- 👥 **Teams and Players**: Rosters, results, map win rates and player stats
- 🏆 **Global Rankings**: Team standings by region
- 📰 **Latest News**: Keep up with the latest developments in the Valorant esports scene
- 🔎 **Search**: Find teams, players, events and matches
- 🔔 **Match Reminders**: A notification before your favourite teams play
- 📡 **Follow a Match**: Its live score on the Lock Screen and in the Dynamic Island (iPhone), or in a notification (Android)
- 🙈 **Spoiler-Free Mode**: Results stay hidden until you ask for them
- 🧩 **Widgets**: The next match and live scores on your home screen
- 🌙 **Dark Mode Support**: Comfortable viewing experience day and night
- 📱 **Native Experience**: Built with SwiftUI on iOS and Jetpack Compose on Android
- 📖 **Foldables**: The list and the open page side by side on iPhone Duo and Android foldables

## Repository layout

| Path | What it is |
|------|------------|
| `ios/` | The SwiftUI app. Open `ios/Flank.xcodeproj`. |
| `android/` | The Android app, in Kotlin and Jetpack Compose. Open the folder in Android Studio. |
| `ios/AppStore/` | The App Store screenshots with the template that renders them, and the listing's text in every language. |
| `api/` | The VLR.gg data service the app talks to (a fork of [axsddlr/vlrggapi](https://github.com/axsddlr/vlrggapi), MIT). FastAPI, managed with `uv`, deployed to Vercel with `api` as the project root. |
| `push/` | The worker that sends live scores to the Lock Screen while the app is closed (Cloudflare Workers). Deployed by hand; see its [README](push/README.md). |
| `.source/workflows/` | TanStack Source runs the Python 3.11–3.15 matrix, Android tests and lint, test APK builds, live update worker checks and weekly API smoke tests. |
| `.github/workflows/api-*.yml` | GitHub runs live selector checks, issue tracking, CodeQL, dependency review, Docker builds and the full API gate on release branch pushes. |
| `.github/workflows/ios-ci.yml` | CI for the iOS app: runs the unit tests in a simulator and compiles an unsigned Release build. Runs when `ios/**` (or the workflow itself) changes, or when started by hand. |
| `.github/workflows/android-*.yml` | CI for the Android app: tests, lint and the APK. On `dev` and `main`, `android-release.yml` publishes the APK once all of them pass. |

Working on the API:

```sh
cd api
uv sync
uv run pytest -q
uv run python main.py   # serves on http://127.0.0.1:3001
```

Point a Debug build of the app at the local server with the launch argument
`-FLANKAPIHost http://127.0.0.1:3001`.

### Android

| Module | What it is |
|--------|------------|
| `:data` | Models, the API client, stores, settings and everything worked out from them. No interface. |
| `:app` | The interface: `design/` is the design system ([`DESIGN.md`](DESIGN.md)), `nav/` decides what is on screen, and every other package is a part of the app. |
| `:benchmark` | Records the baseline profile and measures start and scrolling. |

```sh
cd android
./gradlew testDebugUnitTest          # unit and screen tests; pictures of the screens end up in app/build/outputs/roborazzi
./gradlew :app:lintDebug
./gradlew :app:installDebug          # installs next to the real app, as com.chefski.flank.debug
./gradlew :app:generateReleaseBaselineProfile   # after bigger changes to the interface, with a phone or emulator attached
```

Point a debug build at another API server, such as one on your computer. `-S` closes the app first,
as it only reads the address when it starts:

```sh
adb reverse tcp:3001 tcp:3001
adb shell am start -S -n com.chefski.flank.debug/com.chefski.flank.MainActivity --es FLANKAPIHost http://127.0.0.1:3001
```

It keeps using that server until it is given another one, or an empty text.

The release APK is signed on GitHub Actions with the key in the GitHub repository secrets `ANDROID_KEYSTORE_BASE64`,
`ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS` and `ANDROID_KEY_PASSWORD`. Without them, as in a
fork, it gets a throwaway key: such a build installs, but not over another one. The version name is
in `android/app/build.gradle.kts`, and the build number is the number of commits. A build from a
pull request can therefore have a higher number than the next one from `dev`, which then only
installs after removing the first.

### API

Upstream politeness settings (environment variables on the API deployment):

| Variable | Default | Effect |
|----------|---------|--------|
| `VLR_USER_AGENT` | a desktop Chrome string | User-Agent sent to vlr.gg. Set it to something identifiable (bot name + contact) so vlr.gg can allowlist or contact us instead of blocking. |
| `VLR_MAX_CONCURRENCY` | `6` | Requests to vlr.gg in flight at once, per instance. |
| `VLR_MIN_REQUEST_INTERVAL` | `0.1` | Minimum seconds between request starts, per instance. |

A 403/429 from vlr.gg is never retried: it pauses all requests to vlr.gg for the instance (Retry-After, or 60 s doubling to 15 min), and the API serves the last good payload (up to 6 h old) in the meantime.

`api/` was squashed in from [Chefski/vlrggapi](https://github.com/Chefski/vlrggapi),
which keeps its earlier history. Because this repo doesn't share that history,
upstream fixes are applied as a diff from the last synced upstream commit:

```sh
# Last synced axsddlr/vlrggapi commit; update it after each sync.
LAST_SYNC=1cb73ceb8123c89e586a3862eaf544021294dd10

git fetch https://github.com/axsddlr/vlrggapi.git master
git diff "$LAST_SYNC" FETCH_HEAD -- . ':!.github' | git apply --3way --directory=api
git rev-parse FETCH_HEAD   # new LAST_SYNC
```

Upstream workflow changes (`.github/`) are left out; port any you want to the
`api-*.yml` workflows by hand.

`api/WORKFLOW.md` and the API README describe the API's earlier single-branch
(`master`) setup; in this repo the API follows the same `dev`/`main` flow as the app.

## Development and releases

Use [TanStack Source](https://source.tanstack.com/@chefski/Flank) as `origin` for feature branches.
GitHub sync follows `dev` and `main`. Open PRs with `src pr create` and check both sets of results
with `src pr checks <number>`. If a PR is only on Source, link it with `src github-sync open <number>`
before merging. Merge synced PRs with `src pr merge <number> --squash`.

Run `src ci plan` to inspect the jobs. For example, `src ci run api-ci test --matrix python=3.13`
runs one cell locally. The live selector suite stays on GitHub because the Source runner follows a
redirect loop on the upstream stats page. GitHub also runs checks on synced branch pushes, which do
not trigger Source push workflows. Xcode jobs need a Mac. Android signing needs the original
keystore. Source test APKs use a temporary key and cannot update a production installation.

- `dev` is the default branch and the integration point for ongoing work.
- `main` is the release branch: Xcode Cloud builds the iOS app from it, and the API's production deploy, the Docker image and the Android releases come from it.
- Every change to `android/` on `dev` also updates the [latest Android build](https://github.com/Chefski/Flank/releases/tag/android-dev).
- To create a new build, update `dev`, then fast-forward `main` to `origin/dev` and push `main`:

  ```sh
  git fetch origin
  git switch main
  git merge --ff-only origin/dev
  git push https://github.com/Chefski/Flank.git main
  git switch dev
  ```

Keeping release-only changes out of `main` ensures every Xcode Cloud build corresponds to a tested `dev` commit.

## Credits

Flank relies on the following amazing resources:

- [VLR.gg](https://vlr.gg) - The premier source for Valorant esports coverage, news, and match data
- [Flank VLR API](https://flank-vlr-api.vercel.app/) - The v2 and v3 APIs in `api/` powering Flank's VLR.gg data, built on [vlrggapi](https://github.com/axsddlr/vlrggapi) by Andre Saddler
