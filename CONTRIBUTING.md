# Contributing

Thanks for helping! A few rules keep the project safe to use and to ship.

## Build

Requirements: JDK 21 (Eclipse Temurin recommended). Nothing else; Gradle downloads itself.

```
./gradlew build                      # compile + tests (gradlew.bat on Windows)
./gradlew :app:run                   # start the app
./gradlew :app:packageDistributionForCurrentOS   # installer for your OS
./gradlew checkLicense               # fail if a dependency has a forbidden licence
```

## Pull requests

- One feature or fix per pull request, with a short description of what and why.
- Kotlin only (plus FFmpeg build scripts). Follow the existing module layout:
  `core:*` for shared engines and design, `feature:*` for screens.
- Never block the UI thread; use coroutines with `Dispatchers.Default` / `Dispatchers.IO`.
- Add or update tests for logic you change. `./gradlew build` must pass.

## Sign your commits (DCO)

We use the [Developer Certificate of Origin](https://developercertificate.org/) instead of a CLA.
Add `-s` to your commits (`git commit -s`). This adds a `Signed-off-by:` line saying you wrote the
change or have the right to submit it under Apache-2.0.

## Licence rules for new libraries, binaries, fonts and AI models

Before adding anything, check its licence and add it to `docs/LICENSES.md`.

- Allowed: Apache-2.0, MIT, BSD-2/3, ISC, Zlib, MPL-2.0, OFL-1.1 (fonts),
  LGPL only as a separate program or dynamically loaded library.
- Not allowed: GPL, AGPL, non-commercial (e.g. CC-BY-NC), "research only", unknown licence.
- AI models: the licence of the **weights** counts, not only the code.
- Do not copy code from GPL projects (Kdenlive, Shotcut, OpenShot, Olive, Open Video Editor…),
  even small pieces.
- FFmpeg must stay an LGPL build: never `--enable-gpl` or `--enable-nonfree`.

CI runs `checkLicense` on every pull request.

## Privacy rules

No analytics, crash reporters, ad SDKs or accounts. No network calls except fixed, SHA-256-checked
downloads (AI models, OpenH264), whose addresses are listed in the code and in `docs/PLAN.md`;
the phone link (planned for a later version) only talks to the user's own paired phone on the local network.

## Secrets

Never commit signing keys, certificates, passwords or tokens. `.gitignore` blocks the usual
file names. Release signing (added later, together with code signing) will use GitHub encrypted
secrets, only in the release workflow.
