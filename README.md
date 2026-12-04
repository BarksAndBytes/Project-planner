# Work Dashboard

A personal project dashboard for Android and Windows: projects with type-specific fields and stage tracks, tasks, measurements, a work log of wins, failures, blockers, decisions and recognition, and work summaries for reviews. It works offline and keeps your data encrypted on each device. Devices sync directly with each other through [Leash](https://github.com/BarksAndBytes/Leash): QR pairing, over Wi-Fi, or from anywhere through Tor. There's no server and no account. Free and open source (MIT).

The full design is in the application spec (a Claude doc); section numbers in the code refer to it.

## Download

Every push to `main` replaces the rolling [Test build](https://github.com/BarksAndBytes/Project-planner/releases/tag/test-build) pre-release:

- Android: [WorkDashboard.apk](https://github.com/BarksAndBytes/Project-planner/releases/download/test-build/WorkDashboard.apk), signed with the release key. Installs over earlier builds and over the earlier (Tauri) app, and brings its data along on first start.
- Windows: [WorkDashboard-x64.msi](https://github.com/BarksAndBytes/Project-planner/releases/download/test-build/WorkDashboard-x64.msi), unsigned (More info → Run anyway). Brings over the earlier app's data, or the Kotlin preview's.

The app checks for newer builds itself (Settings → Updates).

## Code

Kotlin, Compose Multiplatform. Build with JDK 17: `./gradlew :shared:desktopTest :sync:test :androidApp:assembleRelease :desktopApp:packageMsi`.

| Module | What |
| --- | --- |
| `shared` | Data model and validation, store, dashboard figures, work summary (text, CSV, Word .docx written in-app), search, and all screens. Plain Kotlin, tested in `commonTest`. |
| `sync` | JVM code both apps share: encrypted storage (`Vault`), Leash pairing and sync (`SyncService`), backups and passcodes, update check, reading the earlier app's data. |
| `appCommon` | Glue compiled into each app against its own build of `shared`. |
| `androidApp` | Android: Keystore, camera scanning, share sheet, speech, Quick log on the lock screen. |
| `desktopApp` | Windows: DPAPI, Downloads, voice typing, MSI. |
| `leash` | Git submodule: [Leash](https://github.com/BarksAndBytes/Leash), built from source. |

Clone with `git clone --recurse-submodules`.

## Third-party programs shipped with the app

- **Tor** (for Sync from anywhere), © The Tor Project, Inc., 3-clause BSD licence. Built by the Briar project ([tor-android](https://code.briarproject.org/briar/tor-android), tor-windows). Tor runs as a separate program; it is not linked into Work Dashboard.
