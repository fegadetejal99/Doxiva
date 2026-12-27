package com.doxiva.core.model

/**
 * Supported storage backends for document content.
 */
enum class StorageProvider {
    LOCAL,
    GOOGLE_DRIVE
}

/**
 * Synchronization lifecycle state for a document.
 */
enum class SyncStatus {
    LOCAL_ONLY,
    PENDING,
    UPLOADING,
    DOWNLOADING,
    SYNCED,
    FAILED,
    CONFLICT
}

/**
 * On-device OCR processing status for a document.
 */
enum class OcrStatus {
    NOT_STARTED,
    PENDING,
    PROCESSING,
    COMPLETED,
    FAILED
}

/**
 * Application appearance preference.
 */
enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK
}

/**
 * Supported document classification categories.
 */
enum class DocumentCategory(val displayName: String) {
    IDENTITY("Identity Document"),
    BILL_INVOICE("Bill / Invoice"),
    RECEIPT("Receipt"),
    BANK_STATEMENT("Bank Statement"),
    INSURANCE("Insurance Document"),
    MEDICAL("Medical Document"),
    PROPERTY("Property Document"),
    AGREEMENT("Agreement"),
    CERTIFICATE("Certificate"),
    OTHER("Other")
}

/**
 * Tracks whether metadata was auto-extracted or confirmed by the user.
 */
enum class MetadataSource {
    AUTO_GENERATED,
    USER_VERIFIED
}

/**
 * Configurable automatic app-lock timeout after backgrounding.
 */
enum class AutoLockTimeout(val durationMillis: Long, val label: String) {
    IMMEDIATE(0L, "Immediately"),
    ONE_MINUTE(60_000L, "After 1 minute"),
    FIVE_MINUTES(300_000L, "After 5 minutes"),
    NEVER(-1L, "Never (Manual only)")
}

/**
 * Persisted document list/grid display density preference.
 */
enum class ViewDensity(val label: String, val columns: Int? = null) {
    COMPACT_LIST("List"),
    GRID_AUTO("Automatic grid"),
    GRID_2COL("2 columns", 2),
    GRID_3COL("3 columns", 3),
    GRID_4COL("4 columns", 4)
}

/**
 * User-controlled document list grouping mode. Defaults to [NONE].
 */
enum class DocumentGroupingMode(val label: String) {
    NONE("None"),
    BY_GROUP("By Group"),
    BY_FOLDER("By Folder")
}
