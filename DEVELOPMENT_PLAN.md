# Development Plan

## Phase 0 – Project Initialization & Architecture Assessment (Current)
- Select and document technology stack.
- Establish multi-module Clean Architecture (`:app`, `:core:*`).
- Set up Material 3 light/dark theme, navigation, and 6 shell screens (Splash, Onboarding, Home, Documents, Folders, Settings) with realistic empty states.
- Establish Room/SQLite database v1 and migration infrastructure (`schemas/` exported).
- Conduct architecture review against all planned capabilities before Phase 1.

## Phase 1 – Foundational Document Management & Migrations
- Add DAOs for `DocumentPage`, `DocumentMetadata`, `DocumentGroup`, `DocumentGroupMapping`, and `SyncStatusRecord`.
- Extend schema via `Migration(1, 2)` for page image metadata (`width`, `height`, `rotationDegrees`, `mimeType`, `fileSizeBytes`) and sync tracking fields (`remoteFileId`, `remoteRevision`, `checksum`).
- Implement full CRUD repositories, folder hierarchy cycle prevention, and `MigrationTestHelper` tests.

## Phase 2 – Provider-Independent Storage Adapter
- Expand `StorageAdapter` with `update`, `list`, folder operations, and collision-safe atomic writes.
- Implement `LocalStorageAdapter` separating original captured images from enhanced/PDF outputs.
- Add failure, missing-file, and orphaned-file cleanup tests.

## Phase 3 – Document Capture & Multi-Page Sessions
- Integrate CameraX and Android Photo Picker behind `DocumentScannerService`.
- Build multi-page scan session management (capture, retake, reorder, remove, persist via `StorageAdapter`).

## Phase 4 – Image Enhancement & PDF Pipeline
- Edge detection, perspective correction, and image filters.
- Multi-page PDF generation, compression, editing, and viewing via `PdfService`.

## Phase 5 – On-Device OCR & Full-Text Search
- Integrate ML Kit Text Recognition behind `OcrService`.
- Add SQLite FTS4/FTS5 table and `SearchRepository` for instant offline search.

## Phase 6 – Google Drive Integration & Manual Sync
- Implement `GoogleDriveStorageAdapter`, auth session abstraction, conflict detection, and manual `SyncService` execution.

## Phase 7 – Security & Polish
- Biometric app lock (`BiometricPrompt`), encrypted local storage options, R8 shrinking, and `NavigationRail` adaptive tablet layout.
