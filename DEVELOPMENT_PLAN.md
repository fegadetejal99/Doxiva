# Development Plan (Completed)

All core phases (0 – 13) and CamScanner-grade polish enhancements are implemented and tracked in [IMPLEMENTATION_STATUS.md](IMPLEMENTATION_STATUS.md):

- **Phases 0–2**: Multi-module Clean Architecture, Room `DoxivaDatabase` (`v1 -> v7`), `StorageAdapter` & `LocalStorageAdapter`.
- **Phases 3–5**: CameraX batch scanning + live edge detection/auto-capture, non-destructive 7-preset image enhancement, PDF creation/merge/split/compress/annotate/sign/protect/image-export.
- **Phases 6–9**: Nested folders, Trash + Empty Trash, SHA-256 duplicate detection, logical groups, offline ML Kit OCR + smart naming + tags, SQLite FTS4 search.
- **Phases 10–13**: Google Drive storage adapter, manual sync & `.zip` backup/restore, PIN/Biometric lock & Keystore encryption, WorkManager document reminders, R8 release builds (`dist/Doxiva-v0.1.0-*.apk`).
