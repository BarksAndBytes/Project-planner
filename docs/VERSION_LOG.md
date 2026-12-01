# Version log

Security checklist item 12. One entry per release; checks refer to spec section 7.

| Version | Date | What changed | Checks |
| --- | --- | --- | --- |
| 0.3.0 (test builds, not released) | 2026-11-30 | Sync from anywhere over Tor: opt-in on computers (onion service, members only), phones start Tor on demand; scanned codes fall back to Tor when the local network can't connect. Tor bundled (Windows: Expert Bundle, signature-checked in CI; Android: Briar tor-android). | 1, 3, 5, 6 (protocol tests incl. remote mode), 7, 9, 11 automated. Rust SOCKS and Tor process tests. Device test pending. |
| 0.2.0 (test builds, not released) | 2026-11-26 | Device sync by QR (encrypted, Noise XX), network check, work summary export (Word, text, CSV, print), voice input, encrypted backup, app lock, kiosk mode, search, Copy for Claude. | 1, 3, 5, 6 (protocol tests), 7, 8, 9, 10, 11 (contrast) automated. Device smoke test pending. |
| 0.1.0 (in progress, not released) | 2026-11-25 | Phase 1 foundation: projects with type fields and stage tracks, tasks, work log, measurements, dashboard, three palettes with light/dark/follow, local storage encrypted at rest (key protected by Windows DPAPI / Android Keystore), Android backup off, offline release signing. | 1, 5, 7, 9, 10, 11 (contrast) automated. Device smoke test pending. |
