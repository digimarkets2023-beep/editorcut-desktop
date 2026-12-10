# CLAUDE.md — EditorCut Desktop

Open-source (Apache-2.0) desktop photo/video/audio editor: Kotlin + Compose Multiplatform Desktop,
FFmpeg (LGPL build, separate binaries), ONNX Runtime. Plan: `docs/PLAN.md`. Progress: `docs/PROGRESS.md`.

The owner (Sarthak Agiwal) is not a programmer: write, build, test and fix everything yourself, explain in
plain short English, ask only for decisions only the owner can make (PLAN.md section 8).

## Rules (never break)

1. Licences: only Apache-2.0, MIT, BSD, ISC, Zlib, MPL-2.0, OFL (fonts), LGPL as separate binary or
   dynamic library. No GPL/AGPL/non-commercial code, binaries or model weights. Record everything in
   `docs/LICENSES.md`; `./gradlew checkLicense` must pass. FFmpeg: never `--enable-gpl`/`--enable-nonfree`.
2. Do not copy code from GPL editors (Kdenlive, Shotcut, OpenShot, Olive, Open Video Editor).
3. This repo is public. Never copy anything from `D:\VedioEditor` without the owner's OK
   (PLAN.md decision 3), and never: admob.properties, keystore files, ad IDs, anything from its
   `release` folder, its `core:ads` module. No ads in the desktop app.
4. No account, no telemetry/analytics/crash SDKs. Network only for fixed, SHA-256-checked downloads
   (AI models, OpenH264) and, from 0.2, the local-Wi-Fi phone link.
5. Never commit secrets. Never weaken security (no trust-all TLS, no listening on non-local interfaces).
6. Never block the UI thread.

## Each session

Read PLAN.md and PROGRESS.md, do the next stage, `gradlew.bat build checkLicense`, update
PROGRESS.md, commit. At the end of each stage run the `security-reviewer` and `license-auditor`
agents (adapted to desktop) and fix findings.

## Commands (Windows)

```
gradlew.bat build                                   # compile + tests (+ screenshots in app/build/screenshots)
gradlew.bat checkLicense                            # licence gate
gradlew.bat :app:run                                # run the app
gradlew.bat :app:packageDistributionForCurrentOS    # .msi installer
```
