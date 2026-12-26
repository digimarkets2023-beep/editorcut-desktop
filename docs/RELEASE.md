# Release checklist

Everything here is done by GitHub Actions or by the maintainer; nothing needs a password in the
repository. The version number lives in one place: `appVersion` in `app/build.gradle.kts`.

## Before the first public release

Owner decisions: PLAN.md section 8 (all made, 2026-12-25).

- [x] Name, copyright line, home of the repository, contact address (`debMaintainer`, `SECURITY.md`)
- [x] Code signing: later. Until then Windows and macOS warn users (explained in `CHANGELOG.md`).
- [ ] Installers tried on real computers (step 2 below)
- [ ] The owner says "make it public". Not before. Everything in the git history becomes public too,
      including the name and e-mail address in each commit.
- [ ] Ask the owner first: 23 early commits carry an older name and a personal e-mail address. A corrected
      history is on the owner's computer only (local branch `clean-history`, made 2026-12-26; add later
      commits to it). Pushing it here is not enough, because GitHub keeps the old commits in the update
      requests (`refs/pull/*`): it needs a fresh repository. Never push that branch to this one.

GitHub offers these only for public repositories on a free account (tried 2026-12-25: refused). Do them
right after making the repository public, **before** pushing the tag:

- [ ] Private vulnerability reporting (`SECURITY.md` relies on it; until then the e-mail address works):
      `gh api -X PUT repos/digimarkets2023-beep/editorcut-desktop/private-vulnerability-reporting`
- [ ] Settings > Rules > Rulesets, branch `main`: no deletion, no force push
- [ ] Settings > Rules > Rulesets, tags `v*`: no deletion, no moving

## Every release

1. All checks green on `main` for Windows, macOS and Linux (*Actions > Build*). The packaged app's
   `--self-check` runs there: FFmpeg, the AI engine and all licence texts.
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
6. Check the draft (3 systems, sources, sums), then publish it by hand.

## Never

- Never publish an installer built on your own computer: it does not say where the sources are.

## Updating Java

Change these in `.github/workflows/build.yml` together: `JDK_VERSION`, `JDK_BUILD`, `JDK_SETUP_VERSION`,
`JDK_SOURCES_SHA256` and the three `jdk_sha256` values (each file has a `.sha256.txt` next to it on
Adoptium's `temurin21-binaries` releases page).

## Version numbers

- macOS installers need a version of 1.0.0 or higher, so the `.dmg` says 1.0.0 while the app shows
  its real version. Raise `packageVersion` in the `macOS` block with each release.
- Never change `upgradeUuid`: it lets a new Windows installer replace the old version.
