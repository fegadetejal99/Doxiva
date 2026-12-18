package com.doxiva.core.database

import android.content.Context
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.doxiva.core.database.entity.DocumentEntity
import com.doxiva.core.database.entity.DocumentGroupEntity
import com.doxiva.core.database.entity.DocumentGroupMappingEntity
import com.doxiva.core.database.entity.DocumentMetadataEntity
import com.doxiva.core.database.entity.DocumentPageEntity
import com.doxiva.core.database.entity.DocumentStructuredMetadataEntity
import com.doxiva.core.database.entity.FolderEntity
import com.doxiva.core.database.entity.SyncStatusRecordEntity
import com.doxiva.core.model.StorageProvider
import com.doxiva.core.model.SyncStatus
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DoxivaDatabaseMigrationTest {

    private val testDbName = "doxiva-migration-test"

    @get:Rule
    val helper: MigrationTestHelper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        DoxivaDatabase::class.java
    )

    @Test
    fun migrate1To2_preservesExistingDocumentAndFolderData() {
        helper.createDatabase(testDbName, 1).apply {
            execSQL(
                """
                INSERT INTO folders (id, name, parent_id, created_at, updated_at)
                VALUES ('folder-1', 'Receipts', NULL, 1000, 1000)
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO documents (
                    id, name, document_type, created_at, updated_at, folder_id,
                    page_count, tags, ocr_status, storage_provider, sync_status
                ) VALUES (
                    'doc-1', 'Coffee Receipt', 'scan', 1000, 1000, 'folder-1',
                    1, 'coffee', 'NOT_STARTED', 'LOCAL', 'LOCAL_ONLY'
                )
                """.trimIndent()
            )
            close()
        }

        val migratedDb = helper.runMigrationsAndValidate(
            testDbName,
            7,
            true,
            *DatabaseMigrations.ALL
        )

        migratedDb.query("SELECT id, name, is_favorite, is_deleted FROM documents WHERE id = 'doc-1'").use { cursor ->
            assertEquals(true, cursor.moveToFirst())
            assertEquals("Coffee Receipt", cursor.getString(1))
            assertEquals(0, cursor.getInt(2))
            assertEquals(0, cursor.getInt(3))
        }
    }

    @Test
    fun crud_nestedFolders_pages_metadata_and_manyToManyGroups() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, DoxivaDatabase::class.java)
            .allowMainThreadQueries()
            .build()

        try {
            // Nested folders (3 levels)
            db.folderDao().upsert(FolderEntity("f1", "Finance", null, 1L, 1L))
            db.folderDao().upsert(FolderEntity("f2", "Taxes", "f1", 2L, 2L))
            db.folderDao().upsert(FolderEntity("f3", "2026", "f2", 3L, 3L))
            assertEquals("f2", db.folderDao().getById("f3")?.parentId)

            // Documents + pages
            val doc1 = DocumentEntity(id = "d1", title = "W2", folderId = "f3", createdAt = 10L, updatedAt = 10L, pageCount = 2)
            val doc2 = DocumentEntity(id = "d2", title = "1099", folderId = "f3", createdAt = 11L, updatedAt = 11L, pageCount = 1)
            db.documentDao().upsert(doc1)
            db.documentDao().upsert(doc2)

            db.documentPageDao().upsertAll(
                listOf(
                    DocumentPageEntity(
                        id = "p1",
                        documentId = "d1",
                        pageOrder = 1,
                        originalImagePath = "orig/p1.jpg",
                        processedImagePath = "proc/p1.jpg",
                        widthPx = 1200,
                        heightPx = 1600,
                        createdAt = 10L
                    ),
                    DocumentPageEntity(
                        id = "p2",
                        documentId = "d1",
                        pageOrder = 2,
                        originalImagePath = "orig/p2.jpg",
                        createdAt = 10L
                    )
                )
            )
            assertEquals(2, db.documentPageDao().getByDocument("d1").size)

            // Structured + custom metadata
            db.documentMetadataDao().saveFullMetadata(
                structured = DocumentStructuredMetadataEntity(
                    documentId = "d1",
                    title = "2026 W2",
                    issuer = "Acme Corp",
                    referenceNumber = "REF-99",
                    tags = listOf("tax", "2026"),
                    updatedAt = 12L
                ),
                customFields = listOf(
                    DocumentMetadataEntity("m1", "d1", "department", "Engineering", "TEXT", 12L)
                )
            )
            assertEquals("Acme Corp", db.documentMetadataDao().getStructured("d1")?.issuer)
            assertEquals(1, db.documentMetadataDao().getCustomFields("d1").size)

            // Many-to-many groups
            db.documentGroupDao().upsertGroup(DocumentGroupEntity("g1", "Tax Audit", null, 10L))
            db.documentGroupDao().upsertGroup(DocumentGroupEntity("g2", "Important", null, 10L))
            db.documentGroupDao().addDocumentToGroup(DocumentGroupMappingEntity("g1", "d1", 10L))
            db.documentGroupDao().addDocumentToGroup(DocumentGroupMappingEntity("g1", "d2", 10L))
            db.documentGroupDao().addDocumentToGroup(DocumentGroupMappingEntity("g2", "d1", 10L))

            assertEquals(2, db.documentGroupDao().observeDocumentsInGroup("g1").first().size)
            assertEquals(2, db.documentGroupDao().observeGroupsForDocument("d1").first().size)

            // Sync status record
            db.syncStatusDao().upsert(
                SyncStatusRecordEntity(
                    id = "s1",
                    documentId = "d1",
                    providerType = StorageProvider.GOOGLE_DRIVE,
                    status = SyncStatus.PENDING,
                    remoteFileId = "drive-abc"
                )
            )
            assertNotNull(db.syncStatusDao().getByDocument("d1"))

            // Regression: updating a document via upsert must NOT cascade-delete child pages or groups
            db.documentDao().upsert(doc1.copy(title = "W2 Updated", category = "Receipt", updatedAt = 999L))
            assertEquals(2, db.documentPageDao().getByDocument("d1").size)
            assertEquals(2, db.documentGroupDao().observeGroupsForDocument("d1").first().size)
        } finally {
            db.close()
        }
    }
}
