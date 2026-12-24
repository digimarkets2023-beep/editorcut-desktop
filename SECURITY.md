# Security policy

## Reporting a problem

Please **do not** open a public issue for a security problem.
Use one of these private ways instead:

- GitHub's private vulnerability reporting: the repository's **Security** tab >
  **Report a vulnerability** (preferred), or
- e-mail: **digimarkets2023@gmail.com**

Please say which version and system you use and how to repeat the problem. We aim to reply within 7 days and to publish a fix for
confirmed high-severity problems within 30 days.

## In scope

- Opening crafted image, video, audio or project files (crashes, code execution, path traversal)
- The bundled FFmpeg build and how the app starts it
- AI model downloads (integrity checks, download locations)
- Phone link (pairing, encryption, certificate pinning, file transfer) — from version 0.2
- Plugins — from version 0.7
- Installers and update checks

## Design promises

- No account, no telemetry, no analytics, no ads.
- Your files never leave your computer, except when you send them to your own paired phone.
- The only internet use: downloading optional AI models and the OpenH264 encoder from fixed
  HTTPS addresses, each checked with SHA-256 before use.

## Supported versions

Only the latest release gets security fixes until version 1.0.
