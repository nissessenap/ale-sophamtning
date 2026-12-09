# Releasing

Releases are cut by [release-please](https://github.com/googleapis/release-please)
([release-please.yml](../.github/workflows/release-please.yml)). On every push to `main` it opens or updates
a release PR from the [Conventional Commits](https://www.conventionalcommits.org/) since the last release:
the next version in `app/build.gradle.kts` (`appVersion`) and `.release-please-manifest.json`, plus a
`CHANGELOG.md` entry. `versionCode` is derived from it (`major*10000 + minor*100 + patch`, so `0.2.0` is
`200`); minor and patch must stay below 100. Merging the PR creates the `v*` tag and GitHub release, whose
tag push runs [release.yml](../.github/workflows/release.yml) (also runnable by hand on a `v*` tag):

1. `build` – no secrets, read-only token: tests + `./gradlew assembleRelease` (unsigned, R8-minified APK).
2. `sign-release` – environment `release` (tags `v*` only, no approval): zipalign + hybrid post-quantum
   signing with `apksigner` from the runner's build-tools 37.0.0, build-provenance attestation, then uploads
   the APK and its `.sha256` to the release (creating it if missing) and appends the fingerprints to its
   notes. It checks out only `signing/` (the public lineage files) and runs no repo code, so a malicious
   Gradle plugin or dependency in `build` never sees the keys.

There is no approval click. The `v*` tag ruleset blocks updating and deleting tags (admins excepted) but not
creating them, so release-please can. Trade-off: any workflow with `contents: write` can create a release
tag.

release-please and the [holidays bot](../.github/workflows/holidays.yml) use a GitHub App token (environment
`bot`), since PRs, pushes and tags made with `GITHUB_TOKEN` trigger no workflows.

> **Needs a public repo.** On GitHub Free/Pro/Team, artifact attestations and the free tier of
> `step-security/harden-runner` are public-repo only (Free also lacks environment secrets for private repos). While private the attestation step is skipped, and harden-runner provides no
> protection (it runs in `audit` mode). After the first public release run, check its insights and switch
> `egress-policy` to `block`.

## One-time: the signing keys (hybrid PQC, APK Signature Scheme v3.2)

The APK carries three signatures
([AOSP: v3.2](https://source.android.com/docs/security/features/apksigning/v3-2)):

| key | algorithm | signs | checked by |
|-----|-----------|-------|------------|
| K0 | RSA 4096 | v2 + v3.0 blocks | Android 16 and older |
| C_K1 | RSA 4096 | v3.2 block, classical half | Android 17+ |
| PQ_K1 | ML-DSA-87 | v3.2 block, post-quantum half | Android 17+ |

Each hybrid key needs a **lineage** from K0 (`K0 -> C_K1`, `K0 -> PQ_K1`), made with `apksigner rotate`.
The lineage files contain only certificates and K0's signatures over them, so they are public and live in
[`signing/`](../signing/). The release workflow fails until both are committed.

Run everything below yourself, on your own machine. No password ever goes on a command line: keytool
prompts, and `apksigner` reads `env:` variables filled with `read -s`. Use a different password per keystore.

### 1. Generate the keys

```sh
mkdir -p ~/.android-keys && chmod 700 ~/.android-keys
cd ~/.android-keys
DN="CN=NissesSenap, O=ale-sophamtning"

# K0 and C_K1: RSA, any JDK 21+ keytool (e.g. ~/.local/jdk-21/bin/keytool or /usr/bin/keytool)
keytool -genkeypair -storetype PKCS12 -keystore ale-k0.p12  -alias k0  \
  -keyalg RSA -keysize 4096 -validity 10000 -dname "$DN"
keytool -genkeypair -storetype PKCS12 -keystore ale-ck1.p12 -alias ck1 \
  -keyalg RSA -keysize 4096 -validity 10000 -dname "$DN"

# PQ_K1: ML-DSA needs keytool from JDK 24 or later (JDK 21 fails: "Cannot derive signature algorithm").
/usr/bin/keytool -version   # must print 24 or higher
/usr/bin/keytool -genkeypair -storetype PKCS12 -keystore ale-pqk1.p12 -alias pqk1 \
  -keyalg ML-DSA-87 -validity 10000 -dname "$DN"
```

PKCS12 uses the store password as the key password, so each key has one password. 10000 days is about 27
years.

### 2. Make the lineages

Needs build-tools 37.0.0 (`sdkmanager "build-tools;37.0.0"`). K0 gets the rollback capability, as the AOSP
doc recommends for the first rotation.

```sh
BT=$ANDROID_HOME/build-tools/37.0.0
read -rs -p 'K0 password: '    K0_PASS;  echo
read -rs -p 'C_K1 password: '  CK1_PASS; echo
read -rs -p 'PQ_K1 password: ' PQ_PASS;  echo
export K0_PASS CK1_PASS PQ_PASS

"$BT/apksigner" rotate --out lineage-classical.bin \
  --old-signer --ks ale-k0.p12  --ks-key-alias k0  --ks-pass env:K0_PASS --set-rollback true \
  --new-signer --ks ale-ck1.p12 --ks-key-alias ck1 --ks-pass env:CK1_PASS
"$BT/apksigner" rotate --out lineage-pqc.bin \
  --old-signer --ks ale-k0.p12  --ks-key-alias k0  --ks-pass env:K0_PASS --set-rollback true \
  --new-signer --ks ale-pqk1.p12 --ks-key-alias pqk1 --ks-pass env:PQ_PASS
"$BT/apksigner" lineage --in lineage-classical.bin --print-certs
"$BT/apksigner" lineage --in lineage-pqc.bin --print-certs
```

### 3. Dry run locally

With the same shell (passwords still exported), sign a local build the way CI does:

```sh
cd ~/projects/oss/ale-sophamtning   # your checkout
./gradlew assembleRelease
K0_KS=~/.android-keys/ale-k0.p12  K0_ALIAS=k0 \
CK1_KS=~/.android-keys/ale-ck1.p12 CK1_ALIAS=ck1 \
PQ_KS=~/.android-keys/ale-pqk1.p12 PQ_ALIAS=pqk1 \
LINEAGE_DIR=~/.android-keys \
  scripts/sign-local.sh app/build/outputs/apk/release/app-release-unsigned.apk /tmp/ale-signed.apk
unset K0_PASS CK1_PASS PQ_PASS
```

It must end with `OK: v2, v3 and v3.2 verified`.

### 4. Commit the lineages

```sh
git switch -c chore/signing-lineages
mkdir -p signing
cp ~/.android-keys/lineage-classical.bin ~/.android-keys/lineage-pqc.bin signing/
git add signing/ && git commit -m "chore: add APK signing lineages"
git push -u origin HEAD && gh pr create --fill
```

### 5. Back up

Put all three `.p12` files, their passwords and both lineage files in your password manager, plus one
offline copy (encrypted USB stick). You need **all three keys forever**:

- Losing **K0** means existing installs on Android 16 and older can never be updated (users must uninstall).
- Losing **C_K1 or PQ_K1** breaks updates on Android 17+: a build signed with only one hybrid key is rejected
  (`INSTALL_FAILED_UPDATE_INCOMPATIBLE`).

### 6. Upload the secrets

Environment secrets: only `sign-release` can read them. Passwords are prompted for (they stay out of shell
history).

```sh
R=NissesSenap/ale-sophamtning
cd ~/.android-keys

# K0
base64 -w0 ale-k0.p12 | gh secret set ANDROID_KEYSTORE_BASE64 --env release -R $R
gh secret set ANDROID_KEYSTORE_PASSWORD --env release -R $R
gh secret set ANDROID_KEY_ALIAS --env release -R $R --body k0

# C_K1
base64 -w0 ale-ck1.p12 | gh secret set ANDROID_HYBRID_CLASSICAL_KEYSTORE_BASE64 --env release -R $R
gh secret set ANDROID_HYBRID_CLASSICAL_KEYSTORE_PASSWORD --env release -R $R
gh secret set ANDROID_HYBRID_CLASSICAL_KEY_ALIAS --env release -R $R --body ck1

# PQ_K1
base64 -w0 ale-pqk1.p12 | gh secret set ANDROID_HYBRID_PQC_KEYSTORE_BASE64 --env release -R $R
gh secret set ANDROID_HYBRID_PQC_KEYSTORE_PASSWORD --env release -R $R
gh secret set ANDROID_HYBRID_PQC_KEY_ALIAS --env release -R $R --body pqk1
```

(`ANDROID_KEY_PASSWORD` is no longer used; delete it if it exists:
`gh secret delete ANDROID_KEY_PASSWORD --env release -R $R`.)

### 7. Publish the fingerprints

Put the three certificate SHA-256 fingerprints in the README (each release's notes list them too):

```sh
for ks in ale-k0 ale-ck1 ale-pqk1; do /usr/bin/keytool -list -v -keystore ~/.android-keys/$ks.p12 | grep SHA256; done
```

### Later: dropping K0's rollback capability

Once hybrid releases are established, clear rollback by rewriting **both** lineages the same way (their
histories must stay identical), then commit them (export `K0_PASS` with `read -s` as in step 2):

```sh
"$BT/apksigner" lineage --in signing/lineage-classical.bin --out lineage-classical.new \
  --signer --ks ~/.android-keys/ale-k0.p12 --ks-pass env:K0_PASS --set-rollback false
# same for lineage-pqc.bin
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
# build-tools 37.0.0 or later; older apksigner does not know v3.2
apksigner verify -v --print-certs ale-sophamtning-v0.2.0.apk | grep -E 'Verified using|SHA-256'
```

Expect `v2`, `v3` and `v3.2` `true`, and three fingerprints matching the ones published in the README and
release notes:

- `V3.0 Signer: certificate SHA-256 digest` = K0 (classical, Android 16 and older)
- `V3.2 Hybrid Classical Signer: ... certificate SHA-256 digest` = C_K1
- `V3.2 Hybrid PQC Signer: ... certificate SHA-256 digest` = PQ_K1 (ML-DSA)

The attestation proves the APK was built and signed by this repo's `release.yml` at that tag.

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

If the app goes to Play, enroll in Play App Signing. Play generates and holds **its own** app signing keys
(new apps get Google-generated hybrid keys: RSA 4096 + ML-DSA-65, plus a classical key for Android 16 and
older), so the three keys above are only for the GitHub APK. Play needs a **separate upload key**, which must
be an RSA key of 2048 bits or more (ML-DSA upload keys are not supported); create it then, the same way as
K0 in step 1. A lost or leaked upload key can be reset through Play Console support. Play installs are signed
with Google's keys, so the Play build and the GitHub APK can't update each other.
