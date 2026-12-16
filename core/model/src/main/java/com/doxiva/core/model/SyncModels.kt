package com.doxiva.core.model

import java.util.UUID

enum class ConflictResolutionChoice {
    KEEP_LOCAL,
    KEEP_REMOTE,
    KEEP_BOTH
}

data class SyncConflict(
    val documentId: String,
    val documentTitle: String,
    val localUpdatedAt: Long,
    val remoteUpdatedAt: Long?,
    val remoteFileId: String?
)

data class SyncLogEntry(
    val id: String = UUID.randomUUID().toString(),
    val timestamp: Long,
    val documentId: String? = null,
    val action: String,
    val status: String,
    val message: String
)

data class SyncSummary(
    val uploadedCount: Int = 0,
    val downloadedCount: Int = 0,
    val deletedCount: Int = 0,
    val conflictCount: Int = 0,
    val failedCount: Int = 0
)
