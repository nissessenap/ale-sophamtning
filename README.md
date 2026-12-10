# Sophämtning Ale

Android app that reminds you the evening before Ale kommun picks up your bins.

> **Not maintained.** I'm not developing this app any further. Use
> [Hämtar Sopor](https://play.google.com/store/apps/details?id=se.flowerberry.hamtarsopor)
> ([App Store](https://apps.apple.com/se/app/id6763775125)) instead: it covers Ale kommun and is on Google Play.
> The repo stays up for reference. Existing installs keep working until Ale changes its service, but holiday moves are no longer updated.

> **Inofficiell app – ej kopplad till Ale kommun.** Unofficial app, not affiliated with Ale kommun.
> Holiday changes are entered by hand and may be missing or wrong. We take no responsibility for missed pickups – check ale.se to be 100% sure.

## Features

- Search your address; see every bin with its next pickup date (a date that has already passed shows "Next date coming soon").
- One notification the evening before a pickup (default 19:00, adjustable in *Inställningar/Settings*). Tap it to open the app.
  The schedule is fetched once a day, a few hours before the reminder, and whenever the app opens.
- Holiday moves: pickups that Ale moves around red days are shown and reminded on the new date.
  In weeks with a red day but no published move, the app warns and reminds a day early.
- Swedish and English (follows the system, or pick in *Inställningar/Settings*). Light and dark theme.
- No tracking, no analytics, no accounts, no backup. Only the `INTERNET`, `POST_NOTIFICATIONS` and
  `RECEIVE_BOOT_COMPLETED` (re-arm the reminder after a restart; no prompt) permissions.
  The app talks to edp.ale.se (the public tömningskalender, see [docs/API.md](docs/API.md)) and GitHub
  (the signed holiday data from this repo's `holidays` release, which redirects to githubusercontent.com).

## Holiday maintenance

Ale's API is not holiday-adjusted (see [docs/HOLIDAYS.md](docs/HOLIDAYS.md)). Ale publishes the
changed days by hand on [ale.se](https://ale.se/bygga-och-bo/avfall-och-atervinning/hamtning-av-avfall.html)
before each holiday. When it does, edit [app/src/main/assets/holidays.json](app/src/main/assets/holidays.json):

```json
{
  "moves": { "2026-12-21": "2026-12-20", "2026-12-22": "2026-12-20" },
  "source": "https://ale.se/...",
  "updated": "2026-12-02"
}
```

Keep keys sorted with 2-space indent and a trailing newline (the scraper writes it that way).

- `moves`: ordinary pickup date (as the API returns it) → the new date. For "X eller Y", use X, the first day.
- `updated`: date of Ale's notice. Bump it on every edit; when sources disagree, the newest `updated` wins.
- Run `./gradlew testDebugUnitTest` (it parses the file), then commit to `main`.

Merging to `main` runs [holidays-publish.yml](.github/workflows/holidays-publish.yml), which signs the file
(ECDSA P-256) and uploads it to the GitHub release
[`holidays`](https://github.com/NissesSenap/ale-sophamtning/releases/tag/holidays) (no approval step). The app
fetches it from there at most once a day, checks the signature against the public key built into the app,
and caches it, so a fix reaches users without a new release. Unsigned, tampered or older files are ignored.
See [docs/RELEASING.md](docs/RELEASING.md#holiday-data-signing). (Until the signing key is set up, only the
bundled copy is used.)

### Automatisk helguppdatering

A nightly GitHub Action ([holidays.yml](.github/workflows/holidays.yml)) runs
[scripts/holidays_scraper.py](scripts/holidays_scraper.py) against ale.se. When Ale has published
new or changed holiday tables, it opens (or updates) a PR from `bot/holidays-update` that adds them to
`holidays.json`. It never deletes old entries, and it fails (GitHub emails you) if the tables are there
but can't be parsed. Most of the year there are no tables and nothing happens.

**The bot PR still needs a human:** compare every date in it with ale.se before merging. Ale edits the
page by hand. The bot pushes through a GitHub App, so the PR gets the normal checks.
Scraper tests: `python3 -I -m unittest discover scripts`.

## Build, test, install

Needs JDK 21 and the Android SDK; `env.sh` sets `JAVA_HOME`, `ANDROID_HOME` and `PATH`.

```sh
source env.sh
echo "sdk.dir=$ANDROID_HOME" > local.properties
./gradlew testDebugUnitTest assembleDebug   # unit tests + app/build/outputs/apk/debug/app-debug.apk
```

On a phone: enable *Developer options → USB debugging*, plug it in, accept the prompt, then:

```sh
adb devices                                  # the phone should be listed as "device"
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

With several devices attached, add `-s <serial>`. On the emulator: `emulator -avd ale_poc &` first.
"Skicka testnotis" (in *Inställningar*) runs the check immediately and always posts a notification.

## Releases and security

Releases are automated with release-please: merging its release PR tags the version and publishes a signed
APK on GitHub Releases, with no approval click. See [docs/RELEASING.md](docs/RELEASING.md) for details and
how to verify one. Repo settings live in
[scripts/harden-repo.sh](scripts/harden-repo.sh). Report vulnerabilities as described in [SECURITY.md](SECURITY.md).

APK signing certificate SHA-256:

```
8F:57:C6:5E:62:0E:1D:27:01:AA:E2:0A:5C:EE:99:DB:45:06:3E:7C:5B:63:97:C6:B4:EF:73:34:9E:7D:C9:BD
```

## License

[MIT](LICENSE). Libraries used (AndroidX, Jetpack Compose, WorkManager, Kotlin) are Apache License 2.0;
see *Inställningar → Öppen källkod-licenser* in the app.
