# Release checklist

Everything here is done by GitHub Actions or by the maintainer; nothing needs a password in the
repository. The version number lives in one place: `appVersion` in `app/build.gradle.kts`.

## First public release (0.1.0, 2026-12-27)

Decided by the owner (PLAN.md section 8). Done:

- [x] Name, copyright line, contact address; code signing later (users are told in `CHANGELOG.md`)
- [x] New public repository with a clean history (one name and address in every commit)
- [x] Private vulnerability reporting, Dependabot alerts, secret scanning with push protection
- [x] Rules: `main` cannot be deleted or force-pushed; tags `v*` cannot be deleted or moved
- [x] Tag `v0.1.0`, 9 files checked, release published, topics and README link added
- [ ] Still open: every installer tried by a person on a real computer (step 2 below)

A pushed version tag cannot be changed any more: if something is wrong, raise the version.

## Every release

1. All checks green on `main` for Windows, macOS and Linux (*Actions > Build*). The packaged app's
   `--self-check` runs there: FFmpeg, a real run of the AI "remove background", PDF pages and all licence texts.
2. Install each installer on a real computer: start, open a photo, export a short video,
   save a project, close, double-click the project file, uninstall.
   On Windows also: install over the previous version, then uninstall, and check that
   `%LOCALAPPDATA%\EditorCut Desktop Data` is still there. Run `--self-check` once on a clean Windows
   (Windows Sandbox): the AI engine needs Microsoft's C++ runtime (`msvcp140_1.dll`), which test
   machines always have.
3. Security and licence reviews done, findings fixed; `docs/LICENSES.md`, `NOTICE` and the
   licences screen (`LegalParts.kt`) agree.
4. `CHANGELOG.md`: put the date on the version.
5. Tag it: `git tag v0.1.0`, then push the tag. The *Draft release* job makes a draft with the
   installers, their SHA-256 sums **and the exact sources** of FFmpeg (`ffmpeg-sources-*`, LGPL) and of the
   Java runtime (`OpenJDK21U-jdk-sources_*`, GPL). The licences require those sources next to the
   installers: never delete them from a release.
   The job stops if the tag is not `v` + `appVersion`.
6. Check the draft: download all files, `sha256sum -c SHA256SUMS.txt`, 4 installers, 3 `ffmpeg-sources-*`,
   `OpenJDK21U-jdk-sources_*`; run the app from the `.msi`. Put the changelog text into the release, publish.

## Never

- Never publish an installer built on your own computer: it does not say where the sources are.

## Updating Java

Change these in `.github/workflows/build.yml` together: `JDK_VERSION`, `JDK_BUILD`, `JDK_SETUP_VERSION`,
`JDK_SOURCES_SHA256` and the three `jdk_sha256` values (each file has a `.sha256.txt` next to it on
Adoptium's `temurin21-binaries` releases page).

## Version numbers

- Betas are called `0.2.0-beta.1` (tag `v0.2.0-beta.1`). The draft release then holds only the Windows installer and its sources.
- Windows only replaces a lower number by a higher one, so the installer of beta 1 says 0.1.901, beta 2 says 0.1.902 and the finished
  version 0.2.0 (worked out in `app/build.gradle.kts`).
- macOS installers need a version of 1.0.0 or higher, so the `.dmg` says 1.0.0 while the app shows
  its real version. Raise `packageVersion` in the `macOS` block with each release.
- Never change `upgradeUuid`: it lets a new Windows installer replace the old version.
