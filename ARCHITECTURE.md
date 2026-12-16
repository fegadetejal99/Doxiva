# Architecture

Doxiva follows **Clean Architecture** combined with a **local-first** data flow and a **multi-module Gradle structure**.

## Dependency Rule

```
:app (Presentation / Navigation / Screens)
  ├── :core:ui (Theme, Design Tokens, Reusable Components)
  ├── :core:data (Repositories, Use-case / Service Interfaces)
  │     ├── :core:database (Room DB, Entities, DAOs, Migrations)
  │     ├── :core:storage (StorageAdapter Interface)
  │     └── :core:model (Pure Kotlin Domain Models)
  └── :core:common (AppLogger, AppResult, Dispatchers, Error Types)
```

- `:core:model` has **zero Android framework dependencies**.
- `:core:data` depends on `:core:model`, `:core:database`, `:core:storage`, and `:core:common`, never on `:app` or `:core:ui`.
- `:app` interacts with data exclusively through repository and service interfaces.

## Module Responsibilities

| Module | Responsibility |
|---|---|
| `:app` | Application class (`DoxivaApplication`), `AppContainer` DI wiring, `MainActivity`, `DoxivaAppShell` navigation host, Splash, Onboarding, Home, Documents, Folders, and Settings screens. |
| `:core:common` | Cross-cutting utilities: `AppResult<T>`, `AppError`, `AppLogger` (`AndroidAppLogger`), and `DispatcherProvider`. |
| `:core:model` | Domain models: `Document`, `DocumentPage`, `Folder`, `DocumentMetadata`, `DocumentGroup`, `DocumentGroupMapping`, `StorageProvider`, `SyncStatus`, `OcrStatus`, `ThemeMode`. |
| `:core:database` | `DoxivaDatabase` (Room v1, schema exported), SQLite entities, foreign keys, indexes, `DoxivaConverters`, DAOs (`DocumentDao`, `FolderDao`, `StorageProviderDao`), and `DatabaseMigrations`. |
| `:core:storage` | `StorageAdapter` contract (`StoredObjectInfo`, `StorageUsage`) for provider-independent binary storage. |
| `:core:data` | Repository interfaces and local-first implementations (`LocalDocumentRepository`, `LocalFolderRepository`, `DataStoreUserPreferencesRepository`), plus future-phase service contracts (`DocumentScannerService`, `OcrService`, `PdfService`, `SyncService`). |
| `:core:ui` | Material 3 `DoxivaTheme` (light/dark/optional dynamic), `DoxivaTypography`, `DoxivaSpacing`, and reusable components (`SectionHeader`, `EmptyStateCard`). |

## Phase 0 Architecture Assessment & Planned Extensions

To support all planned capabilities without rewriting the foundation:

1. **Database & Search**:
   - Add DAOs for `DocumentPageEntity`, `DocumentMetadataEntity`, `DocumentGroupEntity`, `DocumentGroupMappingEntity`, and `SyncStatusRecordEntity`.
   - Add page technical fields (`width`, `height`, `rotationDegrees`, `mimeType`, `fileSizeBytes`) and sync remote-tracking fields (`remoteFileId`, `remoteRevision`, `checksum`) via versioned `Migration`s.
   - Add an FTS4/FTS5 virtual table for offline full-text search across document names, tags, metadata, and OCR text.
2. **Storage Adapter**:
   - Extend `StorageAdapter` with `update`, `list`, folder operations, and collision-safe atomic writes.
   - Coordinate Room deletes with `StorageAdapter` file cleanup to prevent orphaned files.
3. **Presentation & State**:
   - Introduce `ViewModel`s + `UiState` `StateFlow`s per screen as interactive features are added.
   - Wire `WindowSizeClass` in `DoxivaAppShell` to switch between `NavigationBar` and `NavigationRail` on tablets/foldables.
4. **Security**:
   - Add an `AppLockService` / `BiometricPrompt` gate and encrypted local file/preference options behind `:core:common` / `:core:storage` abstractions.
