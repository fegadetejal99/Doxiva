package com.doxiva.core.database

import androidx.room.TypeConverter
import com.doxiva.core.model.OcrStatus
import com.doxiva.core.model.StorageProvider
import com.doxiva.core.model.SyncStatus

/**
 * Room type converters for enum and collection types.
 */
class DoxivaConverters {

    @TypeConverter
    fun fromStorageProvider(value: StorageProvider): String = value.name

    @TypeConverter
    fun toStorageProvider(value: String): StorageProvider =
        runCatching { StorageProvider.valueOf(value) }.getOrDefault(StorageProvider.LOCAL)

    @TypeConverter
    fun fromSyncStatus(value: SyncStatus): String = value.name

    @TypeConverter
    fun toSyncStatus(value: String): SyncStatus = when (value) {
        "PENDING_SYNC" -> SyncStatus.PENDING
        "SYNCING" -> SyncStatus.UPLOADING
        "SYNC_FAILED" -> SyncStatus.FAILED
        else -> runCatching { SyncStatus.valueOf(value) }.getOrDefault(SyncStatus.LOCAL_ONLY)
    }

    @TypeConverter
    fun fromOcrStatus(value: OcrStatus): String = value.name

    @TypeConverter
    fun toOcrStatus(value: String): OcrStatus =
        runCatching { OcrStatus.valueOf(value) }.getOrDefault(OcrStatus.NOT_STARTED)

    @TypeConverter
    fun fromStringList(value: List<String>): String =
        value.joinToString(separator = "\u001F")

    @TypeConverter
    fun toStringList(value: String): List<String> =
        if (value.isBlank()) emptyList() else value.split("\u001F")
}
