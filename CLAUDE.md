# CLAUDE.md

Android app (Kotlin, Compose) for Ale kommun pickup reminders. Read [CONTRIBUTING.md](CONTRIBUTING.md) first.

- `source env.sh` before any `./gradlew` or `adb` call.
- Code: `app/src/main/java/io/github/nissessenap/ale_sophamtning/`; tests next door under `app/src/test/`.
- The edp.ale.se API ([docs/API.md](docs/API.md)) ignores holidays. Ale moves pickups earlier by hand, and the app overrides the API dates with `app/src/main/assets/holidays.json`. Read [docs/HOLIDAYS.md](docs/HOLIDAYS.md) before you touch date logic, and the [README](README.md#holiday-maintenance) before you edit that file.
- If you change the UI, always post before and after screenshots in the PR (emulator: `adb exec-out screencap -p > shot.png`).
- Never generate, move or touch signing keys; the maintainer does that.
