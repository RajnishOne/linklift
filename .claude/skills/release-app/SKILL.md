---
name: release-app
description: Use when the user says we have to release, ship or publish a new LinkLift version (for example "release v2.32", "let's release the app", "cut a release"). Runs the release process in release.md step by step, from version bump to the published GitHub release.
---

# Release LinkLift

`release.md` in the repo root is the source of truth. Read it in full before starting and follow it step by step. Do not work from memory: the file changes between releases. This skill only adds the decisions and checks around it.

## Before starting

1. Read `release.md`.
2. Work out the version:
   - Current: `grep -E "versionCode|versionName" app/build.gradle.kts`, and `git describe --tags --abbrev=0`.
   - If the user gave a version, use it. If not, propose the next one (`versionCode` + 1, minor bump for features, patch for fixes only) and ask.
3. Check `git status` is clean on an up-to-date `main` (`git pull --ff-only`). Ignore the local IDE file `.idea/vcs.xml`, and never stage it.
4. Check there are no open PRs that should ship first: `gh pr list --state open`. Ask the user if there are.
5. List what ships: `git log <last-tag>..main --oneline` and `gh pr list --state merged --search "merged:>=<last-tag-date>"`.

## Changelog

Write `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt`:

- Short bullets, user-visible changes only, at most 500 characters. Check with `wc -c`.
- Base it on the merged PRs and issues since the last tag. Do not invent changes.

## Follow release.md

Run Steps 1 to 8 in order. Notes from past releases:

- **macOS `sed -i` needs an empty suffix** (`sed -i ''`). Prefer a small Python replace or the Edit tool for version bumps, and check the diff afterwards.
- **Engine submodule:** `git submodule update --init` if `engine/` is empty, or Gradle cannot resolve the engine modules. Use `--offline` once dependencies are cached.
- **Step 3 (in-repo F-Droid yml):** add the new build block and bump `CurrentVersion` and `CurrentVersionCode`. It is only a reference copy.
- **Step 4:** run the full test set, lint and `assembleRelease`, then the clean-clone build. Put the clean clone in the scratchpad directory and delete it afterwards. The upgrade test is only required when storage or the database changed. Say so in the report if it was skipped, and why.
- **Step 5:** merge the release PR only after CI is green (`gh pr checks --watch`), with `gh pr merge --merge`.
- **Step 6 publishes the release and a tag must not be moved.** Before pushing the tag, confirm tag name, commit and version with the user, unless they already said to release without asking. If anything is wrong after pushing, release a new version instead.
- **Step 7:** watch the release workflow and check `gh release view v<versionName>` shows `LinkLift-v<versionName>.apk`. Check the APK is signed: the workflow still succeeds with an unsigned APK when the signing secrets are missing.
- **Step 8 (F-Droid):** nothing to submit for a normal release, the bot picks up the tag. Never copy the in-repo yml over the upstream `fdroiddata` file (upstream pins full commit SHAs and has no `Donate:` block).

## After the release

- Offer to post the closing comment on the issues this release fixed, using the `close-issue-with-thanks` skill. Comments are public, so show them first.
- Report: version, PR link, release URL, which checks ran, which were skipped.
