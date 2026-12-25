# Technology Stack

This document records the technology choices for **Doxiva**, their justification, and findings from the Phase 0 architecture review.

## 1. Core Platform & Language

| Category | Selection | Justification |
|---|---|---|
| **Platform** | Native Android (Min SDK 26, Target/Compile SDK 36) | Provides direct, zero-overhead access to CameraX, ML Kit, BiometricPrompt, Android Keystore, and scoped storage without cross-platform bridge limitations. |
| **Language** | Kotlin 2.3.20 (AGP 9.0.1 built-in Kotlin) | Official Android language with null safety, coroutines, sealed hierarchies, and strong tooling support. |
| **Build System** | Gradle 9.1.0 Kotlin DSL + Version Catalog (`gradle/libs.versions.toml`) | Type-safe build scripts and centralized dependency version management across multi-module builds. |

## 2. UI & Design System

| Category | Selection | Justification |
|---|---|---|
| **UI Toolkit** | Jetpack Compose + Material 3 (Compose BOM `2026.03.01`) | Declarative UI, native light/dark/dynamic theming, adaptive layouts (`material3-window-size-class`), and reduced boilerplate. |
| **Navigation** | Jetpack Navigation Compose `2.9.0` | Integrated back-stack handling and clean separation of screen destinations. |
| **Preferences** | Jetpack DataStore (Preferences `1.1.4`) | Asynchronous, type-safe persistence for onboarding completion and `ThemeMode`. |

## 3. Architecture & Concurrency

| Category | Selection | Justification |
|---|---|---|
| **Architecture** | Clean Architecture + Multi-Module Gradle | Enforces strict dependency direction (`UI -> Data -> Database/Storage`) and isolates platform/external integrations behind interfaces. |
| **Dependency Injection** | Manual `AppContainer` (Phase 0) | Explicit, zero-reflection, fast-compiling DI for Phase 0; can be migrated to Hilt if the module graph grows significantly. |
| **Async / Reactive** | Kotlin Coroutines & `Flow` (`1.10.2`) | Structured concurrency and reactive local-first data streams from SQLite to Compose UI. |

## 4. Local Database & Storage

| Category | Selection | Justification |
|---|---|---|
| **Database** | Room `2.8.5` over SQLite (KSP `2.3.7`) | Compile-time verified SQL queries, reactive `Flow` observables, foreign-key enforcement, FTS support for future search, and explicit schema migrations (`exportSchema = true`). |
| **File Storage** | App-private scoped storage behind `StorageAdapter` | Keeps raw scanned pages and generated PDFs offline-first and decoupled from physical file paths or cloud providers. |

## 5. Planned Native & External Integrations (Future Phases)

- **Camera & Gallery**: `CameraX` + Android `Photo Picker` (`PickVisualMedia`).
- **Document Scanning & Enhancement**: `Google ML Kit Document Scanner` / `OpenCV`.
- **PDF Generation & Manipulation**: Android `PdfDocument` + `PdfBox-Android`.
- **OCR**: `Google ML Kit Text Recognition v2` (on-device, offline-first).
- **Cloud Integration & Sync**: `Google Drive REST API v3` + `Credential Manager` + `WorkManager` behind `StorageAdapter` and `SyncService`.
- **Security & Biometrics**: `AndroidX BiometricPrompt` + `Android Keystore` / `EncryptedFile`.

## 6. Quality, Testing & Static Analysis

| Category | Selection | Status / Notes |
|---|---|---|
| **Unit Testing** | JUnit 4 + Kotlinx Coroutines Test | Active in `:core:model`, `:core:common`, `:core:database`. |
| **Database Migration Testing** | Room Testing (`androidx-room-testing`) | Dependency configured; `MigrationTestHelper` instrumented/Robolectric tests to be added with `Migration(1, 2)` in Phase 1. |
| **UI Testing** | Compose UI Test (`ui-test-junit4`) | Configured in `:app`. |
| **Static Analysis** | Android Lint (`abortOnError = true`) | Configured in `:app`. |
| **Release Shrinking** | R8 (`isMinifyEnabled`) | Currently `false` in `:app/build.gradle.kts`; enable before release to shrink `material-icons-extended`. |
