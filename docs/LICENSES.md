# Third-party licences

Every library, native program, font and AI model in EditorCut Desktop, with its licence.
Add a row **before** adding anything (rules: [CONTRIBUTING.md](../CONTRIBUTING.md)).
The licence gate (`./gradlew checkLicense`) checks all Maven libraries automatically against
`config/allowed-licenses.json`; the full generated list is in
`app/build/reports/dependency-license/dependency-licenses.md` after a build.

## Libraries shipped in the app

| Library | Used for | Licence | Added |
|---|---|---|---|
| Kotlin standard library, kotlinx.coroutines (+ swing), kotlinx.serialization-core, kotlinx.datetime, atomicfu | Language, background work | Apache-2.0 | Stage 1 |
| Compose Multiplatform 1.13.0 (runtime, ui, foundation, animation, resources) | UI | Apache-2.0 | Stage 1 |
| Compose Material 3 1.13.0, Material icons core 1.7.3 | UI components, icons | Apache-2.0 | Stage 1 |
| AndroidX (JetBrains multiplatform builds): lifecycle, savedstate, navigationevent, collection, annotation, graphics-shapes | Pulled in by Compose | Apache-2.0 | Stage 1 |
| Skiko / Skia | Drawing | Apache-2.0 (Skiko), BSD-3-Clause (Skia) | Stage 1 |
| Inside Skia's native library: FreeType, libjpeg-turbo, ICU (+ icudtl.dat), HarfBuzz, libpng, zlib, Expat, libwebp | Fonts, image codecs, text shaping | FTL, IJG/BSD-3, Unicode-3.0, MIT, libpng-2.0, Zlib, MIT, BSD-3 — credited in NOTICE; FTL and Unicode texts in `third_party/licenses/` | Stage 1 |
| material-kolor 5.0.1 | Builds the colour scheme from the brand colour | MIT | Stage 1 |
| material-color-utilities 5.0.1 (MaterialKolor's port of Google's code) | Colour maths for material-kolor | Apache-2.0 (its POM wrongly says MIT; the code is Google's Apache-2.0 material-color-utilities) | Stage 1 |
| colormath 3.6.1 | Pulled in by material-kolor | MIT | Stage 1 |
| poko-annotations | Pulled in by material-kolor (annotations only) | Apache-2.0 | Stage 1 |
| JetBrains annotations, JSpecify, jbr-api | Annotations / runtime API | Apache-2.0 | Stage 1 |

## Bundled runtime

| Component | Licence | Note |
|---|---|---|
| Java runtime (Eclipse Temurin 21, trimmed by jlink) | GPLv2 with Classpath Exception | The Classpath Exception allows shipping it with apps under any licence |

## Fonts

| Font | Licence | Note |
|---|---|---|
| Inter (variable) | SIL OFL 1.1, Copyright 2016 The Inter Project Authors | Text in `third_party/licenses/OFL-1.1.txt`, credited in NOTICE |

## Build and test tools (not shipped)

| Tool | Licence |
|---|---|
| Gradle 9.7.1 + wrapper | Apache-2.0 |
| Kotlin Gradle plugin, Compose Gradle plugin | Apache-2.0 |
| jk1 dependency-license-report 3.1.6 | Apache-2.0 |
| Foojay toolchain resolver | Apache-2.0 |
| kotlin.test / JUnit | Apache-2.0 / EPL-2.0 (tests only) |
| WiX Toolset (downloaded by Compose to build .msi) | MS-RL (build tool only, not shipped) |

## Shipped with every installer

LICENSE, NOTICE and `third_party/licenses/*` are copied into the installed app's `legal` folder
(`app/build.gradle.kts`, task `collectLegalFiles`); the bundled Java runtime brings its own `legal/` folder.

## Native programs and AI models

None yet. FFmpeg (LGPL build) arrives in stage 2, ONNX Runtime and models in stage 6.
Planned list and rejected items: [PLAN.md, section 1.3](PLAN.md#13-libraries-and-licences).
