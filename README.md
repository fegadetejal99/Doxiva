# Doxiva

Doxiva is a modern, local-first Android document scanning and management application.

## Features

- **Document Capture & Import**: CameraX high-resolution multi-page batch scanning with live boundary overlay & Auto-Capture toggle, Android Photo Picker gallery import, and pre-save page retake, rotate, duplicate, reorder, and delete.
- **Automatic Boundary Detection & Enhancement**: 4-corner boundary detection, perspective warp, rotation, illumination/shadow normalization, and 7 enhancement modes (`Original`, `Auto`, `Magic Color`, `Color`, `Grayscale`, `B&W`, `Clean Document` / `Photo`) with non-destructive original preservation.
- **PDF Studio**: Multi-page PDF creation (`A4`, `Letter`, `Legal`, `Fit Image`), compression presets (`HIGH`, `MEDIUM`, `COMPACT`), preview, merge, split, page reorder/rotate/delete, PDF-to-JPG export, text/highlight/underline annotations, drawn signature pad, password protection, SAF export, and `FileProvider` sharing.
- **Organization & Reminders**: Unlimited nested folders with cycle prevention, Trash/recovery + Empty Trash, SHA-256 duplicate detection, Favorites, Grid/List view, sorting, bulk move/delete, logical Document Groups (many-to-many), and WorkManager expiry/renewal reminders.
- **Offline OCR & Search**: On-device ML Kit Text Recognition + PDFBox text extraction, smart document naming (`yyyy-MM-dd • Issuer • Category`), confidence-based document classification, editable/user-verified metadata, quick-tap searchable Tags, custom metadata fields, and SQLite FTS4 full-text search.
- **Optional Google Drive & Backup**: Minimal-scope (`drive.file`) OAuth with Android Keystore AES-GCM token storage, resumable uploads, manual `Sync Now` with conflict detection/resolution, sync logs, optional WorkManager background sync (disabled by default), local + Drive storage dashboard, and portable `.zip` backup/restore.
- **Security & Privacy**: PBKDF2-HMAC-SHA256 PIN lock, `BiometricPrompt` unlock, configurable auto-lock timeout, Keystore AES-GCM encrypted storage wrapper, and `allowBackup="false"`.

## Module Structure

- `:app` — Application entry point, Compose UI screens, Material 3 light/dark theme, navigation, and R8 release configuration.
- `:core:common` — `AppResult`, `AppError`, `AppLogger`, and `DispatcherProvider`.
- `:core:model` — Pure Kotlin domain models.
- `:core:database` — Room database v7 (`DoxivaDatabase`), FTS4 search index, DAOs, and backward-compatible migrations (`1 -> 7`).
- `:core:storage` — `StorageAdapter` abstraction, `LocalStorageAdapter`, `EncryptedStorageAdapter`, `GoogleDriveStorageAdapter`, and `ThumbnailGenerator`.
- `:core:data` — Repositories, `ScanSessionManager`, `AndroidDocumentImageProcessor`, `PdfBoxPdfService`, `MlKitOcrService`, `LocalSearchRepository`, `ManualSyncEngine`, `BackupRestoreService`, `DocumentReminderService`, and `PinLockManager`.
- `:core:ui` — Material 3 theme, typography, spacing tokens, and reusable UI components.

## Prerequisites

- **JDK**: 17+
- **Android SDK**: Compile SDK 36, Min SDK 26 (Android 8.0), Target SDK 36
- **Gradle**: 9.1.0 (via `./gradlew` wrapper)

## Build, Test & Run

```bash
# Run all JVM unit tests
./gradlew :core:model:test testDebugUnitTest

# Run Room instrumented migration & data integration tests on connected device/emulator
./gradlew :core:database:connectedDebugAndroidTest :core:data:connectedDebugAndroidTest

# Run Android Lint
./gradlew :app:lintDebug

# Build debug & minified release APKs into dist/
./build-apk.sh all
# Outputs:
#   dist/Doxiva-v0.1.0-debug.apk
#   dist/Doxiva-v0.1.0-release-unsigned.apk

# Install and launch debug APK
./gradlew :app:installDebug
adb shell am start -n com.doxiva.app/.MainActivity
```
