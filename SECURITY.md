# Security

Work Dashboard keeps your data only on your own devices. Every release goes through the 12-point checklist in spec section 7. Results are recorded in [docs/VERSION_LOG.md](docs/VERSION_LOG.md).

## How the checklist is enforced

| # | Check | How |
| --- | --- | --- |
| 1 | Output escaping | Compose UI renders text only (no HTML or web views). Exports escape XML (Word) and neutralise spreadsheet formulas (CSV). |
| 2 | No secrets in code | `.gitignore` blocks key files; GitHub secret scanning with push protection (enable in repo settings). |
| 3 | Dependencies locked and audited | Versions pinned in `gradle/libs.versions.toml`; Leash pinned as a submodule commit. Dependabot for Gradle, the submodule and Actions. |
| 4 | Signed builds | Tagged releases are signed in CI from repository secrets by a separate job (build jobs get no secrets) with a certificate fingerprint check ([docs/SIGNING.md](docs/SIGNING.md)). Windows installer unsigned until a free OSS certificate is arranged. |
| 5 | Network lockdown | Connections: sync (TCP 47100-47109 on private addresses only, only while a code is shown), Tor for Sync from anywhere (off by default; the onion service admits only sync group members' keys), and the update check to this repository's GitHub releases. No analytics, no other servers. |
| 6 | Pairing and sync | Leash: Noise XXpsk3 keyed by the QR code plus a 4-word check, signed member list, signed per-field changes; removed devices are locked out. |
| 7 | Incoming data validated | Every record from disk, a backup or another device is re-validated (`normalize*`); invalid ones are dropped. |
| 8 | Export safety | CSV formula cells prefixed; Word XML escaped; Copy for Claude only puts text on the clipboard. |
| 9 | Automated code scan | CodeQL (Kotlin and Actions) on every change. |
| 10 | Data safety | AES-256-GCM files under a data key wrapped by the Android Keystore or Windows DPAPI; tampered or swapped files are refused; a key that can't be unlocked never overwrites data; atomic saves; the earlier app's files are only read, never changed. Updates are installed only if their SHA-256 matches the release (Android also checks the signing key). |
| 11 | Smoke test, contrast | Device checklist in `docs/TESTING.md` per release. |
| 12 | Version log | `docs/VERSION_LOG.md`. |

## Reporting a problem

Open a private security advisory on this repository (Security tab, "Report a vulnerability").
