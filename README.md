# Doxiva

Doxiva is a modern, local-first Android document scanning and management application.

## Features

- **Document Capture & Import**: CameraX high-resolution multi-page scanning, Android Photo Picker gallery import, page retake, reorder, and delete.
- **Automatic Boundary Detection & Enhancement**: 4-corner boundary detection, perspective warp, rotation, illumination/shadow normalization, and 5 enhancement modes (`Original`, `Auto`, `Color`, `Grayscale`, `B&W`) with non-destructive original preservation.
- **PDF Studio**: Multi-page PDF creation (`A4`, `Letter`, `Legal`, `Fit Image`), preview, merge, split, page reorder/rotate/delete, compression, text annotations, drawn signature pad, password protection, SAF export, and `FileProvider` sharing.
- **Organization**: Unlimited nested folders with cycle prevention and safe deletion, Trash/recovery, Favorites, Grid/List view, sorting, bulk move/delete, and logical Document Groups (many-to-many).
- **Offline OCR & Search**: On-device ML Kit Text Recognition + PDFBox text extraction, confidence-based document classification (10 categories), editable/user-verified metadata, custom metadata fields, and SQLite FTS4 full-text search with multi-criteria filtering.
- **Optional Google Drive & Backup**: Minimal-scope (`drive.file`) OAuth with Android Keystore AES-GCM token storage, resumable uploads, manual `Sync Now` with conflict detection/resolution, sync logs, optional WorkManager background sync (disabled by default), and portable `.zip` backup/restore.
- **Security & Privacy**: PBKDF2-HMAC-SHA256 PIN lock, `BiometricPrompt` unlock, configurable auto-lock timeout, Keystore AES-GCM encrypted storage wrapper, and `allowBackup="false"`.

## Module Structure

- `:app` — Application entry point, Compose UI screens, Material 3 light/dark theme, navigation, and R8 release configuration.
- `:core:common` — `AppResult`, `AppError`, `AppLogger`, and `DispatcherProvider`.
- `:core:model` — Pure Kotlin domain models.
- `:core:database` — Room database v6 (`DoxivaDatabase`), FTS4 search index, DAOs, and backward-compatible migrations (`1 -> 6`).
- `:core:storage` — `StorageAdapter` abstraction, `LocalStorageAdapter`, `EncryptedStorageAdapter`, `GoogleDriveStorageAdapter`, and `ThumbnailGenerator`.
- `:core:data` — Repositories, `ScanSessionManager`, `AndroidDocumentImageProcessor`, `PdfBoxPdfService`, `MlKitOcrService`, `LocalSearchRepository`, `ManualSyncEngine`, `BackupRestoreService`, and `PinLockManager`.
- `:core:ui` — Material 3 theme, typography, spacing tokens, and reusable UI components.

## Prerequisites

- **JDK**: 17+
- **Android SDK**: Compile SDK 36, Min SDK 26 (Android 8.0), Target SDK 36
- **Gradle**: 9.1.0 (via `./gradlew` wrapper)

## Build, Test & Run

```bash
# Run all JVM unit tests
./gradlew :core:model:test testDebugUnitTest

# Run Room instrumented migration & CRUD tests on connected device/emulator
./gradlew :core:database:connectedDebugAndroidTest

# Run Android Lint
./gradlew :app:lintDebug

# Build debug & minified release APKs
./gradlew :app:assembleDebug :app:assembleRelease

# Install and launch debug APK
./gradlew :app:installDebug
adb shell am start -n com.doxiva.app/.MainActivity
```
