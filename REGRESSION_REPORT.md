# Doxiva Regression Report

| Fix Applied | Affected / Dependent Areas Tested | Result |
|---|---|---|
| **BUG-001** (`DocumentSearchIndexEntity` `@Fts4`) | Room schema export (`6.json`), `MIGRATION_1_2`..`MIGRATION_5_6` (`DoxivaDatabaseMigrationTest`), `LocalSearchRepositoryTest`, real SQLite FTS4 `MATCH` (`DoxivaInstrumentedIntegrationTest`) | **PASSED** (0 regressions) |
| **BUG-002** (`SearchRepository` collection `map`) | `LocalSearchRepositoryTest` (500-doc rebuild + multi-filter search), `DoxivaInstrumentedIntegrationTest.phase8_and_phase9_realFts4Search_and_pdfOcr` | **PASSED** (0 regressions) |
| **BUG-003** (`ScanScreen.kt` duplicate blocks removed) | `:app:compileDebugKotlin`, `:app:compileReleaseKotlin`, `:app:lintDebug`, emulator cold launch | **PASSED** (0 regressions) |
| **BUG-004** (`SyncStatus.PENDING` & legacy converter) | `DoxivaConvertersTest`, `DoxivaDatabaseMigrationTest` (`1 -> 6`), `ManualSyncEngineTest` | **PASSED** (0 regressions) |
| **BUG-005** (`:core:data` test fakes updated) | All `:core:data:testDebugUnitTest` suites (`LocalRepositoriesTest`, `DocumentFolderManagementTest`, `DocumentGroupManagementTest`, `ScanSessionManagerTest`, `ScanSessionEnhancementTest`, `BackupRestoreServiceTest`) | **PASSED** (0 regressions) |
| **BUG-006** (`:app` unused `espresso-core` & icon deprecation) | `:app:lintDebug`, `:app:assembleDebug`, `:app:assembleRelease` (R8 minified) | **PASSED** (0 regressions) |
