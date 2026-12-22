# EditorCut Desktop

A free, open-source photo, video and audio editor for **Windows, macOS and Linux**.

- **Offline.** Everything runs on your computer, AI included.
- **No account, no ads, no tracking.** Your files never leave your computer.
- **Same look as the EditorCut Android app**, and (from version 0.2) send files and projects
  between your phone and computer over your home Wi-Fi.

> Status: **early development.** Stages 1–10 are done: photo editor, AI tools, the video
> editor (timeline, text, music, transitions, export up to 4K), audio editing and conversion, and
> saved video projects. Version 0.1 is being prepared. See [docs/PLAN.md](docs/PLAN.md) for the plan and
> [docs/PROGRESS.md](docs/PROGRESS.md) for what is done.

## In version 0.1

- Photo: open/save, crop, rotate, resize, convert, filters, curves, text and layers
- AI (on your computer): remove background, upscale
- Video: trim, split, join, text, music, transitions, export MP4 up to 4K
- Audio: trim and convert
- Project files, light and dark theme

## Download

Installers for each system are built automatically on every change
(GitHub **Actions** tab → latest *Build* run → *Artifacts*). Releases will be on the *Releases* page.
The installers are not signed yet, so Windows and macOS show a warning: see [CHANGELOG.md](CHANGELOG.md).
Macs need an Apple Silicon processor.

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
