# Changelog

All notable changes to **DVR Share** will be documented in this file.

## [0.2.0] - 2026-12-25

### Added
- Built-in lightweight video browser (`VideosActivity`) and native player (`PlayerActivity`) using Android's `VideoView` & `MediaController` (no extra dependencies).
- Car head unit safe-zone centering across all screens (`values/dimens.xml` and `values-land/dimens.xml` with `28dp` portrait and `64dp × 32dp` landscape padding).
- Client-side **Snapshot** button in the web player modal to save the current video frame as JPEG.
- Free SD card space indicator in the app storage card and `/api/list` response.
- `POST /zip` endpoint support for downloading large multi-video selections without URL length limits.

### Changed
- Asynchronous SD card rescanning (`VideoRepo.rescanAsync`) so HTTP `/api/list` and `/thumb/` requests no longer stall.
- Bounded thumbnail generation concurrency (`Semaphore(2)`) instead of a global lock.
- Web UI now submits multi-select ZIP downloads via `POST /zip`.
- Synced app version in `app/build.gradle.kts` to `0.2.0` (`versionCode 2`).

### Fixed
- **Security:** Replaced static `SHA-256("dvr-share:" + pin)` cookie token with `SecureRandom` session tokens (24h TTL) cleared automatically when the PIN changes; added cleanup for expired lockout/fail-count maps and clear error messages for invalid/locked `/?k=` QR links.
- **Storage leak:** Automatically prune stale and oversized thumbnail cache entries (capped at 20 MB), and skip thumbnail extraction for actively-recording clips (`<15s`) and raw `.h264`/`.h265` streams.
- **Service reliability:** Acquire a partial `PowerManager.WakeLock` alongside `WifiLock` while sharing, and use an atomic `ACTION_RESTART` intent when changing the server port instead of a delayed stop/start race.

## [0.1.0] - 2026-11-07

### Added
- Initial release of DVR Share for Android car head units (`com.mintess.dvr`).
- Embedded NanoHTTPD server with range-capable video streaming/download, uncompressed ZIP streaming, and thumbnail previews.
- QR code auto-login, 6-digit PIN protection with per-IP lockout, foreground service, and optional auto-start on app open or boot.
- Material 3 dark UI (portrait and landscape) and single-file self-contained web UI (`index.html`).
- GitHub Actions workflow to build and upload the release APK.
