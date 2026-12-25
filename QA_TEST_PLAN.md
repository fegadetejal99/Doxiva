# Doxiva QA Test Plan (Phases 0 – 13)

| Phase | Test ID | Test Case | Type |
|---|---|---|---|
| **Phase 0** | P0-01 | Multi-module Gradle build (`assembleDebug`, `assembleRelease`) with zero circular dependencies | Automated |
| **Phase 0** | P0-02 | Android Lint (`lintDebug`) passes with 0 errors | Automated |
| **Phase 0** | P0-03 | App cold launch on Android emulator (`emulator-5554`) | Automated |
| **Phase 1** | P1-01 | `DocumentModelsTest` UUIDs & defaults | Automated (JVM) |
| **Phase 1** | P1-02 | `DoxivaConvertersTest` enum & tag list round-trips | Automated (JVM) |
| **Phase 1** | P1-03 | `DoxivaDatabaseMigrationTest` full `1 -> 6` migration preserving data | Automated (AndroidTest) |
| **Phase 1** | P1-04 | Nested folders, pages, metadata, M:N groups, sync records CRUD & FKs | Automated (AndroidTest) |
| **Phase 2** | P2-01 | `LocalStorageAdapterTest` save/read/update/delete/exists/list/move/copy | Automated (JVM) |
| **Phase 2** | P2-02 | Duplicate filename collision, path traversal rejection, interrupted write cleanup | Automated (JVM) |
| **Phase 3** | P3-01 | `ScanSessionManagerTest` multi-page add, retake, reorder, remove, save | Automated (JVM) |
| **Phase 3** | P3-02 | Live physical camera hardware capture | Manual (Blocked on emulator without physical camera) |
| **Phase 4** | P4-01 | `ImageProcessingSettingsTest` JSON round-trip & identity check | Automated (JVM) |
| **Phase 4** | P4-02 | `ScanSessionEnhancementTest` boundary detection, Apply to All, original preservation | Automated (JVM) |
| **Phase 4** | P4-03 | `AndroidDocumentImageProcessor` real Bitmap 4-corner detection, perspective warp, 5 modes | Automated (AndroidTest) |
| **Phase 5** | P5-01 | `PdfModelsTest` page sizes & quality presets | Automated (JVM) |
| **Phase 5** | P5-02 | `PdfBoxPdfService` real image-to-PDF, merge, split, edit, compress, annotate, sign, password | Automated (AndroidTest) |
| **Phase 6** | P6-01 | `DocumentFolderManagementTest` copy, safe folder delete, bulk move, bulk soft-delete | Automated (JVM) |
| **Phase 6** | P6-02 | `LocalRepositoriesTest` blank validation, soft delete/restore, folder cycle prevention | Automated (JVM) |
| **Phase 7** | P7-01 | `DocumentGroupManagementTest` M:N groups, rename, bulk assign, safe group delete | Automated (JVM) |
| **Phase 8** | P8-01 | `RuleBasedDocumentAnalyzerTest` classification, extraction, user-verified preservation | Automated (JVM) |
| **Phase 8** | P8-02 | `MlKitOcrService` PDF embedded text extraction | Automated (AndroidTest) |
| **Phase 9** | P9-01 | `LocalSearchRepositoryTest` FTS query builder, multi-filter, 500-doc rebuild | Automated (JVM) |
| **Phase 9** | P9-02 | Real SQLite FTS4 `MATCH` query on `DoxivaDatabase` | Automated (AndroidTest) |
| **Phase 10** | P10-01 | `GoogleDriveStorageAdapterTest` resumable upload, download, list, 401/403/IO errors | Automated (JVM) |
| **Phase 10** | P10-02 | Live Google OAuth consent with real Google account | Manual (Blocked: requires real Google account & Play Services) |
| **Phase 11** | P11-01 | `ManualSyncEngineTest` idempotent sync, conflict detection, `KEEP_BOTH` resolution | Automated (JVM) |
| **Phase 11** | P11-02 | `BackupRestoreServiceTest` `.zip` export & restore round-trip | Automated (JVM) |
| **Phase 12** | P12-01 | `PinHasherTest` PBKDF2 hashing & constant-time verification | Automated (JVM) |
| **Phase 12** | P12-02 | `EncryptedStorageAdapter` & `PinLockManager` real Android Keystore round-trip | Automated (AndroidTest) |
| **Phase 12** | P12-03 | Hardware `BiometricPrompt` UI | Manual (Blocked: requires enrolled biometric hardware) |
| **Phase 13** | P13-01 | Full regression suite (JVM + AndroidTest + Lint + Debug/Release APK + Emulator launch) | Automated |
