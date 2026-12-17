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
| **Database** | Room `2.8.5` over SQLite (KSP `2.3.7`) | Compile-time verified SQL queries, reactive `Flow` observables, foreign-key enforcement, FTS4 full-text search, and explicit schema migrations (`v1 -> v7`, `exportSchema = true`). |
| **File Storage** | App-private scoped storage + optional Keystore AES-GCM behind `StorageAdapter` | Keeps raw scanned pages and generated PDFs offline-first and decoupled from physical file paths or cloud providers. |

## 5. Native & External Integrations (Implemented)

- **Camera & Gallery**: `CameraX` (`ImageCapture` + `ImageAnalysis`) + Android `Photo Picker` (`PickVisualMedia`).
- **Document Scanning & Enhancement**: Custom Android bitmap perspective/illumination/shadow processor (`AndroidDocumentImageProcessor`) with 7 presets and manual sliders.
- **PDF Generation & Manipulation**: Android `PdfRenderer` + `PdfBox-Android` (creation, merge, split, compress, annotate, signature, password protection, image export).
- **OCR**: `Google ML Kit Text Recognition` (on-device, offline-first) + `RuleBasedDocumentAnalyzer`.
- **Cloud Integration, Reminders & Sync**: `Google Drive REST API v3` + Play Services Auth + `WorkManager` behind `StorageAdapter`, `ManualSyncEngine`, and `DocumentReminderService`.
- **Security & Biometrics**: `AndroidX BiometricPrompt` + `Android Keystore` AES-GCM + PBKDF2-HMAC-SHA256 PIN lock.

## 6. Quality, Testing & Static Analysis

| Category | Selection | Status / Notes |
|---|---|---|
| **Unit Testing** | JUnit 4 + Kotlinx Coroutines Test | Active across `:core:model`, `:core:common`, `:core:database`, `:core:storage`, `:core:data`. |
| **Database Migration & Integration Testing** | Room `MigrationTestHelper` + AndroidX Test | Active in `:core:database:connectedDebugAndroidTest` (`1 -> 7`) and `:core:data:connectedDebugAndroidTest`. |
| **Static Analysis** | Android Lint (`abortOnError = true`) | Active in `:app:lintDebug` (0 errors). |
| **Release Shrinking** | R8 (`isMinifyEnabled = true`, `isShrinkResources = true`) | Enabled for `release` builds in `app/build.gradle.kts`; outputs named `Doxiva-v<versionName>-*.apk` in `dist/` via `build-apk.sh`. |
