package com.doxiva.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Test

class DocumentModelsTest {

    @Test
    fun `document generates unique uuid and sensible defaults`() {
        val docA = Document(title = "Receipt", createdAt = 100L, updatedAt = 100L)
        val docB = Document(title = "Receipt", createdAt = 100L, updatedAt = 100L)

        assertNotEquals(docA.id, docB.id)
        assertEquals(StorageProvider.LOCAL, docA.storageProvider)
        assertEquals(SyncStatus.LOCAL_ONLY, docA.syncStatus)
        assertEquals(OcrStatus.NOT_STARTED, docA.ocrStatus)
        assertFalse(docA.isFavorite)
        assertFalse(docA.isArchived)
        assertFalse(docA.isDeleted)
    }

    @Test
    fun `folder supports unlimited nested parentId`() {
        val root = Folder(name = "Tax", createdAt = 100L, updatedAt = 100L)
        val child = Folder(name = "2026", parentId = root.id, createdAt = 101L, updatedAt = 101L)
        val grandchild = Folder(name = "Q1", parentId = child.id, createdAt = 102L, updatedAt = 102L)

        assertEquals(root.id, child.parentId)
        assertEquals(child.id, grandchild.parentId)
    }
}
