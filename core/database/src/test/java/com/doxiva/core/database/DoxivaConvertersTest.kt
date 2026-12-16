package com.doxiva.core.database

import com.doxiva.core.model.OcrStatus
import com.doxiva.core.model.StorageProvider
import com.doxiva.core.model.SyncStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class DoxivaConvertersTest {

    private val converters = DoxivaConverters()

    @Test
    fun `enum converters round trip and fallback safely`() {
        assertEquals(
            StorageProvider.GOOGLE_DRIVE,
            converters.toStorageProvider(converters.fromStorageProvider(StorageProvider.GOOGLE_DRIVE))
        )
        assertEquals(StorageProvider.LOCAL, converters.toStorageProvider("UNKNOWN"))

        assertEquals(
            SyncStatus.PENDING,
            converters.toSyncStatus(converters.fromSyncStatus(SyncStatus.PENDING))
        )
        assertEquals(SyncStatus.PENDING, converters.toSyncStatus("PENDING_SYNC"))
        assertEquals(SyncStatus.LOCAL_ONLY, converters.toSyncStatus("UNKNOWN"))

        assertEquals(
            OcrStatus.COMPLETED,
            converters.toOcrStatus(converters.fromOcrStatus(OcrStatus.COMPLETED))
        )
        assertEquals(OcrStatus.NOT_STARTED, converters.toOcrStatus("UNKNOWN"))
    }

    @Test
    fun `string list converter round trips and handles empty`() {
        val tags = listOf("tax", "receipt", "2026")
        assertEquals(tags, converters.toStringList(converters.fromStringList(tags)))
        assertEquals(emptyList<String>(), converters.toStringList(""))
    }
}
