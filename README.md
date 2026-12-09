# Sophämtning Ale

Android app that reminds you the evening before Ale kommun picks up your bins.

> **Inofficiell app – ej kopplad till Ale kommun.** Unofficial app, not affiliated with Ale kommun.
> Holiday changes are entered by hand and may be missing or wrong. Always check pickup days on ale.se.

## Features

- Search your address; see every bin with its next pickup date.
- One notification the evening before a pickup (default 19:00, adjustable). Tap it to open the app.
- Holiday moves: pickups that Ale moves around red days are shown and reminded on the new date.
  In weeks with a red day but no published move, the app warns and reminds a day early.
- Swedish and English (follows the system, or pick in *Om/About*). Light and dark theme.
- No tracking, no analytics, no accounts, no backup. Only the `INTERNET`, `POST_NOTIFICATIONS` and
  `RECEIVE_BOOT_COMPLETED` (re-arm the reminder after a restart; no prompt) permissions.
  The app talks to edp.ale.se (the public tömningskalender, see [docs/API.md](docs/API.md)) and GitHub.

## Holiday maintenance

Ale's API is not holiday-adjusted (see [docs/HOLIDAYS.md](docs/HOLIDAYS.md)). Ale publishes the
changed days by hand on [ale.se](https://ale.se/bygga-och-bo/avfall-och-atervinning/hamtning-av-avfall.html)
before each holiday. When it does, edit [app/src/main/assets/holidays.json](app/src/main/assets/holidays.json):

```json
{
  "updated": "2026-12-02",
  "source": "https://ale.se/...",
  "moves": { "2026-12-21": "2026-12-20", "2026-12-22": "2026-12-20" }
}
```

- `moves`: ordinary pickup date (as the API returns it) → the new date. For "X eller Y", use X, the first day.
- `updated`: date of Ale's notice. Bump it on every edit; when sources disagree, the newest `updated` wins.
- Run `./gradlew testDebugUnitTest` (it parses the file), then commit to `main`.

The app fetches this file from GitHub raw (`main` branch) and caches it, so a fix reaches users
without a new release. (The fetch only works once the repo is public; until then the bundled copy is used.)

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
"Testa notis nu" runs the check immediately and always posts a notification.

## License

[MIT](LICENSE). Libraries used (AndroidX, Jetpack Compose, WorkManager, Kotlin) are Apache License 2.0;
see *Om/About* in the app.
