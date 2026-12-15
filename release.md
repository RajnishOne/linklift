# Release Guide for LinkLift (GitHub & F-Droid)

A release is one tag: `v<versionName>`. Pushing it makes GitHub Actions publish a signed APK, and
F-Droid's bot picks the same tag up on its own.

```
release/v<versionName> branch -> PR (CI) -> merge to main -> tag the merge commit -> push tag
```

---

## Prerequisites

- Clean working tree on an up-to-date `main` (`git status`, `git pull --ff-only`).
- Engine submodule checked out (`git submodule update --init`). Engine changes land in
  [linklift-engine](https://github.com/RajnishOne/linklift-engine) first; then bump the pointer here.
- JDK 21, Python 3.13 (Chaquopy), Android SDK.

---

## Step 1: Branch and bump the version

```bash
git checkout -b release/v<versionName>
```

In `app/build.gradle.kts` (`defaultConfig`):

- `versionCode`: previous + 1.
- `versionName`: e.g. `2.30`. The tag must be exactly `v` + this value, or the release workflow fails.

---

## Step 2: Fastlane changelog

Create `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt` (named after the **code**).

- Short bullets about user-visible changes. **At most 500 characters** (F-Droid truncates it).
- Used by the F-Droid client and, unless `CHANGELOG.md` has a section for this version, by the
  GitHub Release notes.

Store listing text and screenshots in `fastlane/metadata/android/en-US/` only need changes when the
listing itself changes (short description max 80 characters, full description max 4000).

---

## Step 3: Update the in-repo F-Droid recipe copy

In `fdroid/com.rjnsdev.linklift.app.yml`, add a build entry and update the current version:

```yaml
  - versionName: '<versionName>'
    versionCode: <versionCode>
    commit: v<versionName>
    subdir: app
    submodules: true
    gradle:
      - yes
...
CurrentVersion: '<versionName>'
CurrentVersionCode: <versionCode>
```

This file is only a **reference copy**. F-Droid builds from `fdroiddata` (Step 8).
`submodules: true` is required since 2.29 (the engine is the `engine/` submodule).

---

## Step 4: Test locally

The release workflow only runs the app's unit tests, so run the full set CI runs, plus a release build:

```bash
./gradlew testDebugUnitTest :engine:engine-core:testDebugUnitTest :engine:engine-download:testDebugUnitTest \
  :engine:engine-python:testDebugUnitTest :engine:engine-instagram:testDebugUnitTest
./gradlew lintDebug
./gradlew assembleRelease
```

F-Droid builds from a clean checkout of the tag, so check that works (catches submodule and
untracked-file problems):

```bash
git clone --recurse-submodules --branch release/v<versionName> . /tmp/linklift-clean
cp local.properties /tmp/linklift-clean/ && (cd /tmp/linklift-clean && ./gradlew assembleRelease)
```

**Upgrade test (always when storage or the database changed):** install the previous release build on
an emulator, create a few downloads, then `adb install -r` the new release build signed with the same
key. Downloads history must survive and one new download must complete.

- Android 9 AVD: `emulator -avd LinkLift_API28 -dns-server 8.8.8.8`. Grant storage through the app's
  prompt (`pm grant` causes false "Permission denied" errors).
- Never uninstall the app on a personal phone to test: that wipes its data.

---

## Step 5: Commit, open the PR, merge

```bash
git add app/build.gradle.kts fastlane/metadata/android/en-US/ fdroid/com.rjnsdev.linklift.app.yml
git add engine   # only if the submodule was bumped
git commit -m "release: v<versionName> (versionCode <versionCode>)"
git push -u origin release/v<versionName>
gh pr create --base main --title "release: v<versionName>"
gh pr checks --watch
gh pr merge --merge
```

---

## Step 6: Tag and push

**This publishes the release.** A published tag shouldn't be moved: F-Droid may already have built it.
Fix mistakes with a new version instead.

```bash
git checkout main && git pull --ff-only
git tag -a v<versionName> -m "Release v<versionName>"
git push origin v<versionName>
```

`.github/workflows/release.yml` then:

1. Checks the tag equals `v` + `versionName` (fails early otherwise).
2. Checks out the tag with submodules, sets up JDK 21 and Python 3.13.
3. Signs with the repository secrets (`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`,
   `KEY_PASSWORD`). Without `KEYSTORE_BASE64` the APK is **unsigned** and the run still succeeds.
4. Runs unit tests, builds the APK.
5. Creates or updates the GitHub Release with the APK, using the `CHANGELOG.md` section or the
   fastlane changelog, plus auto-generated notes.

To re-run for an existing tag: Actions -> Release -> Run workflow, input e.g. `v2.30`.

---

## Step 7: Verify the GitHub release

```bash
gh run watch "$(gh run list --workflow=release.yml --limit 1 --json databaseId -q '.[0].databaseId')"
gh release view v<versionName>          # LinkLift-v<versionName>.apk attached, notes correct
```

---

## Step 8: F-Droid

**Nothing to submit for a normal release.** The recipe in
[fdroiddata](https://gitlab.com/fdroid/fdroiddata) (`metadata/com.rjnsdev.linklift.app.yml`) has
`AutoUpdateMode: Version` and `UpdateCheckMode: Tags`: F-Droid's `checkupdates` bot finds the new tag,
copies the last build block (including `submodules: true`) and builds it. This usually takes a few days.
It only picks the newest tag, so skipped versions in their file are normal.

Check a few days later:

```bash
curl -s https://gitlab.com/fdroid/fdroiddata/-/raw/master/metadata/com.rjnsdev.linklift.app.yml | tail -12
```

**Only if the recipe itself must change** (new build flag, bot not picking the tag up), send an MR
from a branch of your fdroiddata fork, editing only the build block:

- **Never copy the in-repo yml over theirs**: upstream pins full commit SHAs and has no `Donate:` block.

```bash
git fetch origin && git checkout -b linklift-<versionName> origin/master
# edit metadata/com.rjnsdev.linklift.app.yml
git push fork linklift-<versionName> -o merge_request.create \
  -o merge_request.target_project=fdroid/fdroiddata -o merge_request.target=master
```

---

## Checklist

- [ ] `release/v<versionName>` branch, version bumped
- [ ] `changelogs/<versionCode>.txt` (500 characters max)
- [ ] In-repo F-Droid copy updated
- [ ] Tests, lint, release build, clean-clone build
- [ ] Upgrade test from the previous release
- [ ] PR green and merged
- [ ] Tag pushed (publishes)
- [ ] GitHub Release has the signed APK
- [ ] F-Droid shows the new version a few days later
