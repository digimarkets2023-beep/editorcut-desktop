# Security review of version 0.2

Date: 2027-01-02. Reviewed: everything that is new or changed since 0.1.0 (documents, "Tell the AI what you want", new AI models,
fast start, animations and mascot, 48 languages), and again all places where the app uses the network, starts programs, loads native
libraries or unpacks files. The review was done by the developer's AI assistant reading the code and testing; it is not an
independent audit.

## Result

No open problem of high or medium severity is known. Four weak points were found and fixed. Three known limits stay, listed below.

## Found and fixed

| # | Severity | What was wrong | Now |
|---|---|---|---|
| 1 | Medium | On a shared Linux or Mac computer, the private working copies of opened documents (for a file with a password: without it) could be readable by other users, if the home folder was open to them | The working folder is readable by its owner only |
| 2 | Low | A link in a PDF to a script address (`javascript:`) was refused by the app, but stayed in the saved copy, where another program might run it. Actions of form fields without a place on a page stayed too | Only web, mail and in-document links stay in a saved copy; everything else is removed |
| 3 | Low | The question "Open this link?" showed the full address, but tricks such as `https://bank.com@evil.example` or letters of another alphabet could mislead the reader | Such addresses are not offered at all |
| 4 | Low | A document with a password was saved without one, without saying so | The save dialog says it in red |

## Checked

**Network.** There are only two places that connect: AI models (`ModelStore`) and OpenH264 (`OpenH264`). HTTPS only, also after a
redirect; fixed addresses (Hugging Face ones with a fixed revision); size and SHA-256 checked while the file arrives and again on
exactly the bytes that are loaded; nothing starts without a click. Nothing the user types, opens or makes is ever part of an address.
ONNX Runtime's usage reports on Windows are switched off before it loads (`OrtPrivacy`).

**PDF.**
- The user's file is only read. Work happens on private copies, deleted on close and at the next start.
- Scripts, "run when opened" actions, program starts, form posting, embedded files, attached media and XFA forms are removed from the
  copy before it is shown, and again from everything that is saved. The PDFium build has neither a script engine nor XFA.
- Limits: 400 MB, 3,000 pages, 2,000 fields, 50,000 bookmarks, 12 million pixels for a page picture. Endless page trees and bookmarks end.
- Links open only after the user has seen the whole address and agreed.
- Password protection: AES-256, with the user's own password. The signature is kept in memory only.
- 8,000 randomly damaged PDF and Word files were opened, drawn and saved: no crash, no endless wait. A smaller set of 60
  runs with every build (`randomlyDamagedFilesNeverCrash`, more with `-Dfuzz.rounds=8000`).

**Word, text, Markdown.** Only the one XML part with the words is read; no DTD and no outside entities; at most 40 MB unpacked ("zip
bomb"). Macros, links and embedded objects are never touched.

**Tell the AI what you want.** The sentence (at most 500 letters) is matched against a word table on the computer. It can only choose from a
fixed list of 25 photo tools; it is never run as a command and never leaves the computer. Every step is shown first and can be undone.
The models are data files for ONNX Runtime, checked as above; picture sizes and memory are limited.

**Fast start.** The class archive lies in the app's own folder; whoever can change it can change the app itself, so it adds no
new way in. The app only puts the file times of its own jars right.

**Native code and programs.** PDFium, ONNX Runtime, FFmpeg and OpenH264 are loaded by full path only, never by name from somewhere else on the
computer. FFmpeg is started without a shell. New in 0.2: `gsettings` (reads the animation setting on Linux; fixed arguments).

**Languages.** The tables are plain text inside the app. Values such as file names are inserted in one pass and never read as placeholders.

**Supply chain.** Every library is checked against `verification-metadata.xml`; PDFium (chromium/8244, the newest build on the day of this review)
and the FFmpeg sources against fixed SHA-256 sums; GitHub Actions are pinned to commits. GitHub's advisory database lists no problem for
the versions used of PDFBox (3.0.8), ONNX Runtime, JNA, Compose and kotlinx-serialization (looked up on 2027-01-02). The licence gate
passes: no GPL, AGPL or non-commercial parts.

**Secrets.** No keys, passwords, ad IDs or signing files in the repository.

## Known limits

1. **PDFium runs inside the app.** It is written in C++ and has had security holes before. A specially made PDF that uses an unknown hole could
   run code with the user's rights, and a crash in it ends the whole app. Lowered by: no scripts, no XFA, cleaning before showing, newest
   version. **Update PDFium with every release.** Better later: a separate, locked-down helper program (FFmpeg already is a separate program).
   Photos are read by Skia and AI models by ONNX Runtime in the same way.
2. **Working copies are not encrypted.** While a protected document is open, its content lies unprotected in the user's own data folder;
   after a crash until the next start of the app.
3. **Author restrictions.** Some PDFs open without a password but ask programs not to change, print or copy them. The app does not enforce
   such requests, like many other editors.

Also, as in 0.1.0: the installers are not signed yet (planned), so users should compare `SHA256SUMS.txt`.
