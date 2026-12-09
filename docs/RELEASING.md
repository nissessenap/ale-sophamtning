# Releasing

Releases are cut by [release-please](https://github.com/googleapis/release-please)
([release-please.yml](../.github/workflows/release-please.yml)). On every push to `main` it opens or updates
a release PR from the [Conventional Commits](https://www.conventionalcommits.org/) since the last release:
the next version in `app/build.gradle.kts` (`appVersion`) and `.release-please-manifest.json`, plus a
`CHANGELOG.md` entry. `versionCode` is derived from it (`major*10000 + minor*100 + patch`, so `0.2.0` is
`200`); minor and patch must stay below 100. Merging the PR creates the `v*` tag and GitHub release, whose
tag push runs [release.yml](../.github/workflows/release.yml) (also runnable by hand on a `v*` tag):

1. `build` – no secrets, read-only token: tests + `./gradlew assembleRelease` (unsigned, R8-minified APK).
2. `sign-release` – environment `release` (tags `v*` only, no approval): zipalign + `apksigner` from the
   runner's SDK, build-provenance attestation, then uploads the APK and its `.sha256` to the release
   (creating it if missing) and appends the signing-certificate fingerprint to its notes. It runs no repo
   code, so a malicious Gradle plugin or dependency in `build` never sees the key.

There is no approval click. The `v*` tag ruleset blocks updating and deleting tags (admins excepted) but not
creating them, so release-please can. Trade-off: any workflow with `contents: write` can create a release
tag.

release-please and the [holidays bot](../.github/workflows/holidays.yml) act through a GitHub App, not
`GITHUB_TOKEN`: PRs, pushes and tags made with `GITHUB_TOKEN` trigger no workflows, so the required
`test`/`lint-workflows` checks would never run on their PRs and the tag would not start release.yml.

> **Needs a public repo.** On GitHub Free/Pro/Team, artifact attestations and the free tier of
> `step-security/harden-runner` are public-repo only (Free also lacks environment secrets for private repos). While private the attestation step is skipped, and harden-runner provides no
> protection (it runs in `audit` mode). After the first public release run, check its insights and switch
> `egress-policy` to `block`.

## One-time: bot app

```sh
scripts/create-bot-app.sh
```

It creates the `bot` environment (branch `main` only), then opens your browser on GitHub's "create app from
manifest" page: click **Create GitHub App**. The app gets `contents` and `pull_requests` write, no webhook.
The script stores its private key as `BOT_APP_PRIVATE_KEY` and its client ID as `BOT_APP_CLIENT_ID` in
that environment, without printing or saving the key, then opens the install page: choose **Only select
repositories → ale-sophamtning** and **Install**. Never install it on all repositories.

Nothing to back up: if the key is lost or leaks, generate a new one (and delete the old) in the app's
settings and pipe it into `gh secret set BOT_APP_PRIVATE_KEY --env bot -R NissesSenap/ale-sophamtning`.

## One-time: the upload key

Create a PKCS12 keystore **outside the repo**. PKCS12 has one password for store and key, so you only need
`ANDROID_KEYSTORE_PASSWORD` (the workflow uses it for the key when `ANDROID_KEY_PASSWORD` is unset).

```sh
mkdir -p ~/.android-keys && chmod 700 ~/.android-keys
keytool -genkeypair -v \
  -storetype PKCS12 -keystore ~/.android-keys/ale-sophamtning-upload.p12 \
  -alias upload -keyalg RSA -keysize 4096 -validity 10000 \
  -dname "CN=NissesSenap, O=ale-sophamtning"
```

(10000 days is about 27 years. Google Play requires validity past 2033.)

**Back it up** now: the `.p12` file and its password in your password manager, and one offline copy
(encrypted USB stick). Losing it means users can't update without uninstalling.

Upload it to the environment secrets (only `sign-release` can read them):

```sh
R=NissesSenap/ale-sophamtning
base64 -w0 ~/.android-keys/ale-sophamtning-upload.p12 | gh secret set ANDROID_KEYSTORE_BASE64 --env release -R $R
gh secret set ANDROID_KEYSTORE_PASSWORD --env release -R $R   # prompts, stays out of shell history
gh secret set ANDROID_KEY_ALIAS --env release -R $R --body upload
# ANDROID_KEY_PASSWORD: only for a JKS keystore with a separate key password.
```

Publish the certificate fingerprint (README / release notes) so users can check it:

```sh
keytool -list -v -keystore ~/.android-keys/ale-sophamtning-upload.p12 -alias upload | grep SHA256
```

## Cutting a release

Merge the release-please PR. That's it.

Fallback, without release-please: bump `appVersion` in `app/build.gradle.kts` and
`.release-please-manifest.json` through a PR, then tag and push (admins only):

```sh
git switch main && git pull
git tag -a v0.2.0 -m v0.2.0 && git push origin v0.2.0
```

## Later: Google Play

Play upload will be added to `release.yml` (Gradle Play Publisher, or a SHA-pinned upload action; keep the
Play credentials out of jobs that run Gradle), with store metadata in the fastlane layout
(`fastlane/metadata/android/<locale>/...`), which F-Droid reads too. Not implemented yet.

## Verifying a release

```sh
gh attestation verify ale-sophamtning-v0.2.0.apk -R NissesSenap/ale-sophamtning
sha256sum -c ale-sophamtning-v0.2.0.apk.sha256
apksigner verify --print-certs ale-sophamtning-v0.2.0.apk   # from Android SDK build-tools
```

The `certificate SHA-256 digest` must match the one published in the README/release notes. The attestation
proves the APK was built and signed by this repo's `release.yml` at that tag.

## Holiday data signing

The app fetches holiday moves (at most once a day) from the fixed GitHub release `holidays`:
`https://github.com/NissesSenap/ale-sophamtning/releases/download/holidays/holidays.json` and `holidays.json.sig`.
It verifies the signature over the exact bytes with the public key compiled into the app
([app/src/main/assets/holidays.pub.pem](../app/src/main/assets/holidays.pub.pem)) **before** parsing, and
rejects the download (keeping the old cache) if the signature is invalid, the file is older (`updated`) than
the bundled or cached data, or it doesn't parse. The cache is re-verified on every load. Anyone who can write
to the release (or to GitHub's CDN) can at most stop updates, not inject dates.

Pushing a change to `app/src/main/assets/holidays.json` on `main` (or *Run workflow*) runs
[holidays-publish.yml](../.github/workflows/holidays-publish.yml): environment `holidays` (branch `main` only,
no approval) holds `HOLIDAYS_SIGNING_KEY`. It checks out only `holidays.json` and `holidays.pub.pem`,
signs with `openssl dgst -sha256 -sign` (ECDSA P-256, DER), verifies with the committed public key, shreds the
key and uploads both files to the release `holidays` (created with `--latest=false`, so it never shadows an
app release). This is the only job that writes that release. The `holidays` tag is deliberately outside the
`v*` tag ruleset so the workflow can create it.

Until the real key exists, `holidays.pub.pem` is a **placeholder**: the app rejects every download (only the
bundled `holidays.json` is used) and the workflow fails at *Verify*.

### One-time: the signing key

```sh
mkdir -p ~/.android-keys && chmod 700 ~/.android-keys
openssl genpkey -algorithm EC -pkeyopt ec_paramgen_curve:P-256 -out ~/.android-keys/holidays-signing.pem
chmod 600 ~/.android-keys/holidays-signing.pem

# Public key into the app (replaces the placeholder), from the repo root:
openssl pkey -in ~/.android-keys/holidays-signing.pem -pubout -out app/src/main/assets/holidays.pub.pem
./gradlew testDebugUnitTest   # checks the committed key parses as P-256

# Private key into the environment secret (scripts/harden-repo.sh creates the environment):
gh secret set HOLIDAYS_SIGNING_KEY --env holidays -R NissesSenap/ale-sophamtning < ~/.android-keys/holidays-signing.pem
```

**Back it up**: put `holidays-signing.pem` in your password manager. Then commit `holidays.pub.pem` through a
PR. Users get remote holiday data once they run an app release that contains it. After merging, run
*Actions → Publish signed holidays → Run workflow*.

### Rotation

The public key is compiled into the app, so a new key needs an **app release** with the new
`holidays.pub.pem`. Until users update, their app rejects data signed with the new key and uses its bundled
and cached data. If the key leaked, rotate anyway: an attacker would still need write access to the release.

If the app goes to Play, enroll in Play App Signing: Google holds the app signing key and this key becomes
the **upload key**. A lost or leaked upload key can then be reset through Play Console support. Play installs
are signed with Google's key, so their certificate differs from the GitHub APK's: the two can't update each
other.
