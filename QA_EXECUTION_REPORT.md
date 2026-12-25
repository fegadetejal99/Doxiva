# Doxiva QA Execution Report

| Phase | Test ID | Result | Evidence / Notes |
|---|---|---|---|
| **Phase 0** | P0-01 | PASSED | `./gradlew :app:assembleDebug :app:assembleRelease` succeeded with 0 errors |
| **Phase 0** | P0-02 | PASSED | `./gradlew :app:lintDebug` passed (`abortOnError = true`, 0 errors) |
| **Phase 0** | P0-03 | PASSED | Cold launch on `emulator-5554` (`Status: ok`, `LaunchState: COLD`, PID `4870`) |
| **Phase 1** | P1-01 | PASSED | `DocumentModelsTest` passed |
| **Phase 1** | P1-02 | PASSED | `DoxivaConvertersTest` passed (including legacy `PENDING_SYNC` mapping) |
| **Phase 1** | P1-03 | PASSED | `DoxivaDatabaseMigrationTest.migrate1To2_preservesExistingDocumentAndFolderData` validated `1 -> 6` (`DatabaseMigrations.ALL`) on `medkeep_api36(AVD) - 16` |
| **Phase 1** | P1-04 | PASSED | `DoxivaDatabaseMigrationTest.crud_nestedFolders_pages_metadata_and_manyToManyGroups` passed on `medkeep_api36(AVD) - 16` |
| **Phase 2** | P2-01 | PASSED | `LocalStorageAdapterTest` save/read/update/delete/exists/list/move/copy passed |
| **Phase 2** | P2-02 | PASSED | `LocalStorageAdapterTest` duplicate collision, path traversal, missing files, interrupted stream cleanup passed |
| **Phase 3** | P3-01 | PASSED | `ScanSessionManagerTest` multi-page add, retake, reorder, remove, save passed |
| **Phase 3** | P3-02 | BLOCKED | Physical camera hardware capture requires a physical Android device with camera hardware |
| **Phase 4** | P4-01 | PASSED | `ImageProcessingSettingsTest` JSON round-trip & identity check passed |
| **Phase 4** | P4-02 | PASSED | `ScanSessionEnhancementTest` boundary detection, Apply to All, original preservation passed |
| **Phase 4** | P4-03 | PASSED | `DoxivaInstrumentedIntegrationTest.phase4_imageProcessor_detectsBounds_warps_and_appliesAllModes` passed on `medkeep_api36(AVD) - 16` |
| **Phase 5** | P5-01 | PASSED | `PdfModelsTest` passed |
| **Phase 5** | P5-02 | PASSED | `DoxivaInstrumentedIntegrationTest.phase5_pdfService_creates_merges_splits_edits_compresses_annotates_and_protects` passed on `medkeep_api36(AVD) - 16` |
| **Phase 6** | P6-01 | PASSED | `DocumentFolderManagementTest` copy, safe folder delete, bulk move, bulk soft-delete passed |
| **Phase 6** | P6-02 | PASSED | `LocalRepositoriesTest` blank validation, soft delete/restore, folder cycle prevention passed |
| **Phase 7** | P7-01 | PASSED | `DocumentGroupManagementTest` M:N groups, rename, bulk assign, safe group delete passed |
| **Phase 8** | P8-01 | PASSED | `RuleBasedDocumentAnalyzerTest` classification, extraction, user-verified preservation passed |
| **Phase 8** | P8-02 | PASSED | `DoxivaInstrumentedIntegrationTest.phase8_and_phase9_realFts4Search_and_pdfOcr` passed on `medkeep_api36(AVD) - 16` |
| **Phase 9** | P9-01 | PASSED | `LocalSearchRepositoryTest` (including 500-doc index rebuild) passed |
| **Phase 9** | P9-02 | PASSED | `DoxivaInstrumentedIntegrationTest.phase8_and_phase9_realFts4Search_and_pdfOcr` real SQLite FTS4 `MATCH` passed |
| **Phase 10** | P10-01 | PASSED | `GoogleDriveStorageAdapterTest` resumable upload, download, list, 401/403/network errors passed |
| **Phase 10** | P10-02 | BLOCKED | Live Google OAuth requires a real Google account and Play Services interactive consent |
| **Phase 11** | P11-01 | PASSED | `ManualSyncEngineTest` idempotent sync, conflict detection, `KEEP_BOTH` resolution passed |
| **Phase 11** | P11-02 | PASSED | `BackupRestoreServiceTest` `.zip` export & restore round-trip passed |
| **Phase 12** | P12-01 | PASSED | `PinHasherTest` PBKDF2-HMAC-SHA256 hashing & constant-time verification passed |
| **Phase 12** | P12-02 | PASSED | `DoxivaInstrumentedIntegrationTest.phase12_keystore_encryptedStorage_and_pinLockManager` passed on `medkeep_api36(AVD) - 16` |
| **Phase 12** | P12-03 | BLOCKED | Physical biometric sensor prompt requires enrolled biometric hardware on device |
| **Phase 13** | P13-01 | PASSED | Full JVM unit tests, 6/6 instrumented tests (`:core:database` + `:core:data`), Lint, Debug & Release APKs all passed |
