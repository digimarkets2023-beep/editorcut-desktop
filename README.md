# EditorCut Desktop

A free, open-source photo, video and audio editor for **Windows, macOS and Linux**.

- **Offline.** Everything runs on your computer, AI included.
- **No account, no ads, no tracking.** Your files never leave your computer.
- **Same look as the EditorCut Android app**, and (planned for a later version) send files and projects
  between your phone and computer over your home Wi-Fi.

**[Download the latest release](https://github.com/digimarkets2023-beep/editorcut-desktop/releases/latest)** (Windows, macOS, Linux)

> Status: **[0.2 beta for Windows](https://github.com/digimarkets2023-beep/editorcut-desktop/releases/tag/v0.2.0-beta.1).** Please report what does not work under
> [Issues](https://github.com/digimarkets2023-beep/editorcut-desktop/issues). [docs/PLAN.md](docs/PLAN.md) has the plan,
> [docs/PROGRESS.md](docs/PROGRESS.md) what is done.

## In version 0.1

- Photo: open/save, crop, rotate, resize, convert, filters, curves, text and layers
- AI (on your computer): remove background, upscale
- Video: trim, split, join, text, music, transitions, export MP4 up to 4K
- Audio: trim and convert
- Project files, light and dark theme

## Download

From the [latest release](https://github.com/digimarkets2023-beep/editorcut-desktop/releases/latest):

| System | File |
|---|---|
| Windows 10/11, 64-bit | `.msi` |
| macOS 14 or later, Apple Silicon (M1 or newer) | `.dmg` |
| Ubuntu 22.04 or later, Debian 12 or later | `.deb` |
| Fedora and similar (current versions) | `.rpm` |

Android: [EditorCut on Google Play](https://play.google.com/store/apps/details?id=app.editorcut.android)

The installers are not signed yet, so Windows and macOS show a warning: [CHANGELOG.md](CHANGELOG.md) says
what to do and how to check a file with `SHA256SUMS.txt`.

## Build it yourself

You need JDK 21 ([Eclipse Temurin](https://adoptium.net/)). Then:

```
./gradlew :app:run                                 # start the app (gradlew.bat on Windows)
./gradlew build                                    # compile and run the tests
./gradlew :app:packageDistributionForCurrentOS     # make an installer for your system
```

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md). Please read the licence rules there before adding a library
or AI model. Security problems: see [SECURITY.md](SECURITY.md).

## Licence

Apache License 2.0 — see [LICENSE](LICENSE) and [NOTICE](NOTICE).
Third-party parts and their licences: [docs/LICENSES.md](docs/LICENSES.md).
The name and logo are not covered by the licence: see [TRADEMARKS.md](TRADEMARKS.md).
