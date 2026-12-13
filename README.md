# XPLOR — Android File Manager & Integrated ADB Engine

XPLOR is a dark-first Android file manager built with Kotlin, Jetpack Compose, and Material 3, featuring an integrated pure-Kotlin Wireless Debugging ADB engine so users can browse and manage restricted Android directories (`/storage/emulated/0/Android/data/` and `/storage/emulated/0/Android/obb/`) without external companion apps such as LADB or Shizuku.

## Architecture
- `com.example.core.common` — Domain models (`FileEntry`, `DirectoryListing`, `XplorError`), `PathUtils` (boundary enforcement, traversal prevention, POSIX escaping), `Formatters`, `MimeTypes`.
- `com.example.core.storage` — Room persistence (`BookmarkEntity`, `RecentFileEntity`, `SafGrantEntity`, `TransferHistoryEntity`) and DataStore preferences (`XplorPreferences`).
- `com.example.core.adb` — Self-contained Wireless Debugging engine:
  - `AdbKeyManager`: 2048-bit RSA keypair, ADB `RSAPublicKey` binary struct encoding, X.509 v3 client certificate, RSA `AUTH` challenge signing.
  - `Spake2PairingCrypto` & `AdbPairingClient`: Pure-Kotlin Ed25519 SPAKE2 + BouncyCastle TLS 1.3 keying material exporter (`adb-label`) + AES-128-GCM `PeerInfo` exchange.
  - `AdbNsdDiscovery`: Android `NsdManager` discovery for `_adb-tls-connect._tcp` and `_adb-tls-pairing._tcp` with local network interface validation.
  - `AdbProtocolClient`, `AdbSyncClient`, `AdbShellSession`, `AdbEngine`: Multiplexed ADB wire protocol, binary `sync:` (`LIS2`, `STA2`, `RECV`, `SEND`) chunked transfers, persistent `shell_v2`/`shell` session with timeouts, recovery, UID/directory verification, and redacted diagnostics.
- `com.example.core.filesystem` — `FileSystemProvider` interface implemented by `NormalStorageProvider` (direct storage + SAF `DocumentFile`), `AdbStorageProvider`, and `UnifiedStorageProvider` (cross-provider streaming copy/move, folder size calculation, SHA-256 comparison, duplicate detection).
- `com.example.core.archive` — `ArchiveManager` powered by Apache Commons Compress (`7Z`, `TAR`, `TAR.GZ`, `TAR.BZ2`, `GZIP`, `BZIP2`), XZ for Java, and Zip4j (`ZIP` with AES-256 password encryption & integrity verification). `.rar` is explicitly reported as unsupported due to UnRAR licensing restrictions.
- `com.example.core.transfer` & `com.example.core.service` — `TransferManager` queue (pause/resume/cancel, speed, ETA, conflict modal, partial report), `StageCleanupWorker` (WorkManager), and `XplorForegroundService` (`dataSync`).
- `com.example.feature.*` — MVVM ViewModels and Jetpack Compose screens (`HomeScreen`, `BrowserScreen`, `AdbWizardSheet`, `AdbSettingsScreen`, `TransfersScreen`, `BookmarksScreen`).

## Permissions & Setup
- `INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE`, `CHANGE_WIFI_MULTICAST_STATE`: Local loopback/LAN Wireless Debugging sockets & NSD discovery.
- `MANAGE_EXTERNAL_STORAGE` (Android 11+) / `READ_EXTERNAL_STORAGE`, `WRITE_EXTERNAL_STORAGE` (`maxSdkVersion="29"` for Android 8–10): Shared storage management.
- `POST_NOTIFICATIONS`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC`: Live transfer progress & optional persistent ADB bridge status.
- **Restricted Directories (`Android/data`, `Android/obb`)**: XPLOR checks SAF tree access first; when restricted (such as on Android 13 / Realme 8 5G `RMX3241`), the built-in Wireless ADB Setup Wizard guides you through enabling Wireless Debugging in Developer Options, pairing once with the 6-digit code, and verifying shell UID access.

## Build Instructions
```bash
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
```
