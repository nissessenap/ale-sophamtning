# Sophämtning Ale

Minimal Android app (proof of concept) that reminds you the evening before Ale kommun
picks up your bins. Search your address, and the app checks the pickup schedule every
evening (default 19:00) and posts one notification if anything is collected tomorrow.

> **Inofficiell app – ej kopplad till Ale kommun.** Kontrollera alltid hämtningsdagar på ale.se.

No tracking, no analytics. Data comes from the municipality's public tömningskalender
backend (see [docs/API.md](docs/API.md)). The API is not holiday-adjusted; the PoC has a
hard-coded override table for jul/nyår 2026 (see [docs/HOLIDAYS.md](docs/HOLIDAYS.md)).

## Build and run

Needs JDK 21 and the Android SDK; `env.sh` sets `JAVA_HOME`, `ANDROID_HOME` and `PATH`.

```sh
source env.sh
echo "sdk.dir=$ANDROID_HOME" > local.properties
./gradlew assembleDebug testDebugUnitTest
emulator -avd ale_poc -no-snapshot-save &
adb wait-for-device
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n io.github.nissessenap.alesopor/.MainActivity
```

"Testa notis nu" runs the check immediately and always posts a notification.
