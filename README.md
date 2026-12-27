# Doxiva

Doxiva is a modern, local-first Android document scanning and management application built with Kotlin, Jetpack Compose, and Clean Architecture.

## Features

- **Document Capture & Import**:
  - CameraX high-resolution multi-page scanning with dedicated **Gallery** (`image/*`) and **PDF** (`application/pdf`) import controls.
  - Accepts shared images and PDFs directly from other apps via the Android Share Sheet (`ACTION_SEND` / `ACTION_SEND_MULTIPLE`).
  - Redesigned **Review** screen with a large cropped/enhanced hero preview, A4 thumbnail strip with **+ Add** menu (Camera, Images, PDF), and uniform **Crop | Rotate | Retake | Copy | Delete** actions.
  - **Scan** uses the open folder. Review all pages together, hold a thumbnail to reorder, or enable **Settings → Scanning → Review every crop**. Choose **Save** or **Save & share**.
- **Crop, Rotate & Image Enhancement**:
  - Multi-stage automatic 4-corner boundary detection and perspective warp (`DocumentQuadDetector`: YCbCr center-seed, local-ring contrast, multi-channel Sobel, bordered header band expansion, trimmed TLS line fitting) with crop-before-downscale HD processing (up to `3000px`, JPEG quality `95`).
  - **Adjust Corners** editor with 4 corner handles, 4 draggable edge midpoint bars, **2.8× centered magnifier loupe** (never clipped at extreme edges), **non-inversion guards** (prevents accidental flipping), and **live Rotate** that keeps your selected crop aligned.
  - 8 flatbed-calibrated enhancement modes (`Original`, `Auto`, `Magic`, `Restore`, `Gray`, `B&W`, `Clean`, `Photo`) — including **Auto** (color-preserving shadow removal), **Clean** (plain-white flatbed scan), **Black & White** (shadow-flattened office copier), and **Restore** (selectively darkens & sharpens faint/faded lines without over-sharpening already-sharp ink) — plus 11 fine-tune adjustment sliders, instant live filter previews, and before/after comparison.
  - Non-destructive original preservation with an **Edit** button inside saved documents to re-crop, rotate, or re-enhance any page at any time.
- **ID Card Dual-Side Scan**:
  - Guided Front → Back capture with guide-box-locked initial cropping (with a small safety margin outside the ISO ID-1 frame) and edge snapping scoped strictly *inside* the box so background clutter can't pull corners out — while keeping the full original photo underneath for non-destructive adjustment.
  - Per-side crop/enhance and a post-scan **ID Card Layout** dialog supporting **Top / Bottom** (portrait A4), **Side by Side** (landscape A4), **2 Pages**, **Swap** (preserving each card's rotation), and **tap-on-card 90° rotation**.
- **Organization & Inline Search**:
  - **Doxiva** home screen with nested **Folders** directly inside `Docs`, edge-to-edge A4-style thumbnails, Grid/List toggle, Trash/recovery + Empty Trash, Favorites, and SHA-256 duplicate detection.
  - Choose a destination from the nested folder list, search larger collections, or create a folder. Choose **Docs** to save at the root.
  - Long-press documents to delete, share, move, copy or merge. Review the selection count across folders. Drag to reorder in Merge and tap thumbnails to inspect pages. Originals stay in place unless you choose Trash.
  - Scroll vertically through saved pages or choose Horizontal paging from the menu. Use **Pages → Select** to rotate, extract or remove several pages.
  - Tap **+** for scans, imports and new folders. Use Recent, Favorites and the sort menu for quick access.
  - Inline **Docs** filter bar searching live across folder names, title, category, document type, custom tags, custom metadata fields, issuer, recipient, and reference numbers.
  - Expiry/renewal reminders via WorkManager.
- **Flexible Export, Compression & Watermark**:
  - **Share** exports all pages or selected ranges as PDF, or one page as JPG, PNG or PDF. Preview the result and file size before saving.
  - Adjustable **Compression level** slider (`10%–90%`, Light / Medium / Strong) with live quality guidance for compressed PDF exports.
  - **Quick Watermark on Share**: diagonal privacy watermark toggle + editable default text under **Settings → Security & Privacy**, synced into a per-share switch inside the Export sheet.
  - Save to Device (SAF) and Share (`FileProvider`).
- **PDF Studio**:
  - **Tools** opens external PDF files. **Save** writes the PDF, while **Save a copy to Docs** imports its pages as images.
  - Full-screen preview with floating page pager, filename derived automatically from the saved document name, and a streamlined **Sign | Note | Split | Lock** toolbar.
  - Drawn signature pad with live drag/resize placement on the page, text annotations, page splitting, password protection, page rotate/delete, merge PDFs, PDF-to-JPG export, and local/SAF saving.
- **Backup, Cloud Sync & Help**:
  - Redesigned **Settings** with grouped cards: compact `System | Light | Dark` theme selector, unified **Backup & Restore**, combined **Security & Privacy**, and a searchable, expandable **Help & Feature Guide** explaining every feature in-app.
  - **Device Backup (`.zip`)**: export/restore portable `.zip` backups anytime.
  - **Backup Folder (SAF, zero setup)**: pick a dedicated subfolder (e.g. `Doxiva Backups`) once and tap **Back Up Now** to write timestamped `.zip` backups without Google login.
  - **Cloud Backup (Google Drive OAuth, free)**: toggleable direct sync using the minimal `drive.file` scope with Keystore AES-GCM token storage, manual `Sync Now` with conflict resolution, **Recent Sync Logs** with **Clear Logs**, optional background sync, and an in-app OAuth setup guide. Works even if the Google Drive app is not installed.
- **Security & Privacy**:
  - Turning off app lock requires your PIN. PIN recovery requires successful device authentication.
  - PBKDF2-HMAC-SHA256 PIN lock, `BiometricPrompt` unlock, configurable auto-lock timeout, Keystore AES-GCM encrypted storage wrapper, and `allowBackup="false"`.

## Module Structure

- `:app` — Application entry point, Compose UI screens, Material 3 light/dark theme, navigation, incoming share handling, and release signing configuration.
- `:core:common` — `AppResult`, `AppError`, `AppLogger`, and `DispatcherProvider`.
- `:core:model` — Pure Kotlin domain models (zero Android dependencies).
- `:core:database` — Room database v7 (`DoxivaDatabase`), DAOs, FTS4 search index, and backward-compatible migrations (`1 -> 7`).
- `:core:storage` — `StorageAdapter` abstraction, `LocalStorageAdapter`, `EncryptedStorageAdapter`, `GoogleDriveStorageAdapter`, and `ThumbnailGenerator`.
- `:core:data` — Repositories, `ScanSessionManager`, `AndroidPdfPageImporter`, `AndroidDocumentImageProcessor`, `DocumentQuadDetector`, `DocumentImageEnhancer`, `PdfBoxPdfService`, `DocumentExportService`, `LocalSearchRepository`, `ManualSyncEngine`, `BackupRestoreService`, `DocumentReminderService`, and `PinLockManager`.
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

# Build APK(s) into dist/ (debug, release, or all)
./scripts/build.sh debug
./scripts/build.sh release
./scripts/build.sh all
# Outputs:
#   dist/Doxiva-v0.1.0-debug.apk
#   dist/Doxiva-v0.1.0-release.apk

# Start emulator (and optionally install/launch or rebuild first)
./scripts/emulator.sh
./scripts/emulator.sh --install
./scripts/emulator.sh --install --build
```

## Google Drive Sync Setup (Developer One-Time Setup)

Normal users **do not** perform these steps—they only tap **Connect Google Drive → Allow** inside **Settings**. As the developer/publisher, register the app once in Google Cloud Console:

1. Open [Google Cloud Console](https://console.cloud.google.com/) and create or select a project.
2. Go to **APIs & Services → Library** and enable **Google Drive API**.
3. Go to **APIs & Services → OAuth consent screen**:
   - Select **External**, enter app name (`Doxiva`) and support email.
   - Add the minimal scope: `https://www.googleapis.com/auth/drive.file`.
   - While in *Testing* mode, add test Google accounts under **Test users**.
4. Go to **APIs & Services → Credentials → Create Credentials → OAuth client ID → Android**:
   - **Package name**: `com.doxiva.app`
   - **SHA-1 certificate fingerprint**: get your local debug SHA-1 with:
     ```bash
     keytool -list -v -keystore ~/.android/debug.keystore -alias androiddebugkey -storepass android -keypass android | grep SHA1
     ```
   - For release builds, also add your release keystore SHA-1 (and Play App Signing SHA-1 if distributed on Google Play).
5. Save, wait 2–5 minutes, and tap **Connect Google Drive** in Doxiva **Settings**.

*(If Google Cloud OAuth is not configured yet, users can still use **Settings → Backup & Restore → Choose Folder / Export Backup** with zero setup.)*

## Release Signing

If `keystore.properties` is present in the project root, release builds are signed with your configured keystore; otherwise `app/build.gradle.kts` falls back to the local debug keystore so local release APKs install cleanly for testing.
