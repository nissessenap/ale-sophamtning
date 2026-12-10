# Contributing

## Setup and checks

Needs JDK 21 and the Android SDK (`source env.sh`). Before a PR, run what CI runs:

```sh
python3 -I -m unittest discover scripts
./gradlew testDebugUnitTest
```

## Rules

- PRs only; `main` is protected. PR titles follow [Conventional Commits](https://www.conventionalcommits.org)
  (`feat:`, `fix:`, `ci:`, `build:`, `docs:`, `chore:`; `!` for breaking). release-please derives the version from them.
- Don't edit `appVersion`, `versionCode` or `CHANGELOG.md`; release-please owns them.
- No new permissions, trackers, analytics or network hosts beyond edp.ale.se and GitHub.
- The app is unofficial: no Ale kommun logo, name or "official" wording (see [docs/STYLE.md](docs/STYLE.md)).
- Pin GitHub Actions to a full commit SHA with a version comment.
- Holiday data: see [README](README.md#holiday-maintenance). Never commit keys or keystores.
