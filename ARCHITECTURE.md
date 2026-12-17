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
| `:app` | Application class (`DoxivaApplication`), `AppContainer` DI wiring, `MainActivity`, `DoxivaAppShell` navigation, Splash, Onboarding, Home, Scan, Enhance, PDF Tools, Documents, Document Detail, Folders, Groups, Search, Lock, and Settings screens. |
| `:core:common` | Cross-cutting utilities: `AppResult<T>`, `AppError`, `AppLogger` (`AndroidAppLogger`), and `DispatcherProvider`. |
| `:core:model` | Pure Kotlin domain models (`Document`, `DocumentPage`, `Folder`, `DocumentMetadata`, `DocumentGroup`, `PdfModels`, `ImageProcessingModels`, `SearchModels`, `SyncModels`, enums). |
| `:core:database` | `DoxivaDatabase` (Room v7, exported schemas `1..7`), SQLite entities, FTS4 `document_search_index`, `document_reminders`, foreign keys, indexes, `DoxivaConverters`, DAOs, and `DatabaseMigrations` (`1 -> 7`). |
| `:core:storage` | `StorageAdapter` contract, `LocalStorageAdapter`, `EncryptedStorageAdapter` (Keystore AES-GCM), `GoogleDriveStorageAdapter`, and `ThumbnailGenerator`. |
| `:core:data` | Repositories, `ScanSessionManager`, `AndroidDocumentImageProcessor`, `PdfBoxPdfService`, `MlKitOcrService`, `RuleBasedDocumentAnalyzer`, `LocalSearchRepository`, `ManualSyncEngine`, `BackupRestoreService`, `DocumentReminderService`, and `PinLockManager`. |
| `:core:ui` | Material 3 `DoxivaTheme` (light/dark/dynamic), `DoxivaTypography`, `DoxivaSpacing`, and reusable components (`SectionHeader`, `EmptyStateCard`). |
