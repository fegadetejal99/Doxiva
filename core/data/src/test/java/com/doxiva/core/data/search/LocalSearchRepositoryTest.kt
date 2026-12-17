package com.doxiva.core.data.search

import com.doxiva.core.common.AppResult
import com.doxiva.core.database.dao.DocumentDao
import com.doxiva.core.database.dao.DocumentGroupCountTuple
import com.doxiva.core.database.dao.DocumentGroupDao
import com.doxiva.core.database.dao.DocumentMetadataDao
import com.doxiva.core.database.dao.FolderDao
import com.doxiva.core.database.dao.SearchIndexDao
import com.doxiva.core.database.entity.DocumentEntity
import com.doxiva.core.database.entity.DocumentGroupEntity
import com.doxiva.core.database.entity.DocumentGroupMappingEntity
import com.doxiva.core.database.entity.DocumentMetadataEntity
import com.doxiva.core.database.entity.DocumentStructuredMetadataEntity
import com.doxiva.core.database.entity.FolderEntity
import com.doxiva.core.model.SearchFilter
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalSearchRepositoryTest {

    @Test
    fun `ftsQueryBuilder creates safe prefix queries`() {
        assertEquals("inv* 2026*", FtsQueryBuilder.toPrefixQuery("inv 2026"))
        assertEquals("acme*", FtsQueryBuilder.toPrefixQuery("  acme!!! "))
        assertEquals("", FtsQueryBuilder.toPrefixQuery("   "))
    }

    @Test
    fun `search indexes across ocr metadata tags folders groups and filters accurately`() = runTest {
        val docDao = FakeSearchDocDao()
        val metaDao = FakeSearchMetaDao()
        val folderDao = FakeSearchFolderDao()
        val groupDao = FakeSearchGroupDao()
        val indexDao = FakeSearchIndexDao()

        val repo = LocalSearchRepository(indexDao, docDao, metaDao, folderDao, groupDao)

        folderDao.upsert(FolderEntity("f1", "Taxes", null, 1L, 1L))
        groupDao.upsertGroup(DocumentGroupEntity("g1", "Audit 2026", null, 1L))

        docDao.upsert(
            DocumentEntity(
                id = "d1",
                title = "Utility Bill",
                category = "Bill / Invoice",
                folderId = "f1",
                isFavorite = true,
                tags = listOf("electricity"),
                storageReference = "documents/d1/bill_march.pdf",
                createdAt = 100L,
                updatedAt = 200L
            )
        )
        metaDao.upsertStructured(
            DocumentStructuredMetadataEntity(
                documentId = "d1",
                issuer = "Metro Power Co",
                referenceNumber = "REF-7788",
                ocrText = "Account balance due for kilowatt usage",
                updatedAt = 200L
            )
        )
        metaDao.upsertCustomFields(
            listOf(DocumentMetadataEntity("m1", "d1", "meter_id", "MTR-991", "TEXT", 200L))
        )
        groupDao.addDocumentToGroup(DocumentGroupMappingEntity("g1", "d1", 200L))

        repo.indexDocument("d1")

        // Search by OCR text prefix
        val ocrHit = repo.search(SearchFilter(query = "kilow"))
        assertTrue(ocrHit is AppResult.Success)
        assertEquals(1, (ocrHit as AppResult.Success).data.size)

        // Search by group name + folder filter + favoritesOnly
        val groupHit = repo.search(SearchFilter(query = "Audit", folderId = "f1", favoritesOnly = true))
        assertEquals(1, (groupHit as AppResult.Success).data.size)

        // Soft-delete removes from index
        docDao.softDelete("d1", 300L)
        repo.removeDocumentFromIndex("d1")
        val afterDelete = repo.search(SearchFilter(query = "kilow"))
        assertEquals(0, (afterDelete as AppResult.Success).data.size)
    }

    @Test
    fun `searchMetadataOnly matches title issuer category tags custom fields and dates only`() = runTest {
        val docDao = FakeSearchDocDao()
        val metaDao = FakeSearchMetaDao()
        val folderDao = FakeSearchFolderDao()
        val groupDao = FakeSearchGroupDao()
        val indexDao = FakeSearchIndexDao()
        val repo = LocalSearchRepository(indexDao, docDao, metaDao, folderDao, groupDao)

        val dateFmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
        val docDateMs = dateFmt.parse("2026-11-02")!!.time

        docDao.upsert(
            DocumentEntity(
                id = "d_meta",
                title = "Health Insurance Policy",
                category = "Insurance",
                tags = listOf("health", "renewal"),
                documentDate = docDateMs,
                createdAt = docDateMs,
                updatedAt = docDateMs
            )
        )
        metaDao.upsertStructured(
            DocumentStructuredMetadataEntity(
                documentId = "d_meta",
                issuer = "Star Health",
                ocrText = "uniquebodytokenxyz",
                updatedAt = docDateMs
            )
        )
        metaDao.upsertCustomFields(
            listOf(DocumentMetadataEntity("m_meta", "d_meta", "Policy ID", "SH-88421", "TEXT", docDateMs))
        )

        // Blank query returns empty
        assertEquals(0, (repo.searchMetadataOnly("   ") as AppResult.Success).data.size)
        // Zero-result non-empty query returns empty
        assertEquals(0, (repo.searchMetadataOnly("no_such_value_zzz") as AppResult.Success).data.size)
        // Raw OCR body text is NOT matched by metadata-only search
        assertEquals(0, (repo.searchMetadataOnly("uniquebodytokenxyz") as AppResult.Success).data.size)

        // Matches each metadata field
        assertEquals(1, (repo.searchMetadataOnly("Health Insurance") as AppResult.Success).data.size)
        assertEquals(1, (repo.searchMetadataOnly("Star Health") as AppResult.Success).data.size)
        assertEquals(1, (repo.searchMetadataOnly("Insurance") as AppResult.Success).data.size)
        assertEquals(1, (repo.searchMetadataOnly("renewal") as AppResult.Success).data.size)
        assertEquals(1, (repo.searchMetadataOnly("SH-88421") as AppResult.Success).data.size)
        assertEquals(1, (repo.searchMetadataOnly("2026-11-02") as AppResult.Success).data.size)
    }

    @Test
    fun `rebuildIndex handles large document collection efficiently`() = runTest {
        val docDao = FakeSearchDocDao()
        val metaDao = FakeSearchMetaDao()
        val folderDao = FakeSearchFolderDao()
        val groupDao = FakeSearchGroupDao()
        val indexDao = FakeSearchIndexDao()
        val repo = LocalSearchRepository(indexDao, docDao, metaDao, folderDao, groupDao)

        for (i in 1..500) {
            docDao.upsert(
                DocumentEntity(
                    id = "doc-$i",
                    title = "Document Number $i",
                    createdAt = i.toLong(),
                    updatedAt = i.toLong()
                )
            )
        }

        val rebuilt = repo.rebuildIndex()
        assertEquals(AppResult.Success(500), rebuilt)
        val hits = repo.search(SearchFilter(query = "499"))
        assertEquals(1, (hits as AppResult.Success).data.size)
    }
}

private class FakeSearchIndexDao : SearchIndexDao {
    private val rows = mutableMapOf<String, String>()
    override suspend fun deleteByDocumentId(documentId: String) {
        rows.remove(documentId)
    }
    override suspend fun clearAll() {
        rows.clear()
    }
    override suspend fun insertRaw(
        documentId: String, title: String, filename: String, ocrText: String,
        metadataText: String, category: String, documentType: String, tags: String,
        referenceNumbers: String, issuerRecipient: String, folderName: String, groupNames: String
    ) {
        rows[documentId] = listOf(
            title, filename, ocrText, metadataText, category,
            documentType, tags, referenceNumbers, issuerRecipient, folderName, groupNames
        ).joinToString(" ").lowercase()
    }
    override suspend fun matchDocumentIds(ftsQuery: String): List<String> {
        val prefixes = ftsQuery.split(" ").map { it.removeSuffix("*").lowercase() }.filter { it.isNotEmpty() }
        return rows.entries.filter { (_, blob) ->
            prefixes.all { p -> blob.contains(p) }
        }.map { it.key }
    }
}

private class FakeSearchDocDao : DocumentDao {
    private val items = MutableStateFlow<Map<String, DocumentEntity>>(emptyMap())
    override suspend fun getAllActive(): List<DocumentEntity> = items.value.values.filter { !it.isDeleted }
    override fun observeAll(): Flow<List<DocumentEntity>> = items.map { it.values.toList() }
    override fun observeRecent(limit: Int) = observeAll()
    override fun observeByFolder(folderId: String) = observeAll()
    override fun observeRootDocuments() = observeAll()
    override fun observeDeleted() = observeAll()
    override fun observeFavorites() = observeAll()
    override suspend fun getById(id: String) = items.value[id]
    override fun observeCount() = items.map { it.size }
    override suspend fun upsert(document: DocumentEntity) { items.value = items.value + (document.id to document) }
    override suspend fun setFavorite(id: String, isFavorite: Boolean, updatedAt: Long) {}
    override suspend fun rename(id: String, title: String, updatedAt: Long) {}
    override suspend fun moveToFolder(id: String, folderId: String?, updatedAt: Long) {}
    override suspend fun reassignFolder(oldFolderId: String, newFolderId: String?, updatedAt: Long) {}
    override suspend fun setArchived(id: String, isArchived: Boolean, updatedAt: Long) {}
    override suspend fun softDelete(id: String, deletedAt: Long) {
        items.value[id]?.let { upsert(it.copy(isDeleted = true, deletedAt = deletedAt)) }
    }
    override suspend fun restore(id: String, updatedAt: Long) {}
    override suspend fun hardDelete(id: String) { items.value = items.value - id }
    override suspend fun findByContentHash(contentHash: String): List<DocumentEntity> =
        items.value.values.filter { !it.isDeleted && it.contentHash == contentHash }
}

private class FakeSearchMetaDao : DocumentMetadataDao {
    private val structured = mutableMapOf<String, DocumentStructuredMetadataEntity>()
    private val custom = mutableMapOf<String, List<DocumentMetadataEntity>>()
    override suspend fun getStructured(documentId: String) = structured[documentId]
    override fun observeStructured(documentId: String) = MutableStateFlow(structured[documentId])
    override suspend fun upsertStructured(metadata: DocumentStructuredMetadataEntity) {
        structured[metadata.documentId] = metadata
    }
    override suspend fun getCustomFields(documentId: String) = custom[documentId] ?: emptyList()
    override fun observeCustomFields(documentId: String) = MutableStateFlow(custom[documentId] ?: emptyList())
    override suspend fun upsertCustomFields(fields: List<DocumentMetadataEntity>) {
        fields.groupBy { it.documentId }.forEach { (id, list) -> custom[id] = list }
    }
    override suspend fun deleteCustomField(documentId: String, key: String) {}
}

private class FakeSearchFolderDao : FolderDao {
    private val items = mutableMapOf<String, FolderEntity>()
    override fun observeAll() = MutableStateFlow(items.values.toList())
    override fun observeRootFolders() = observeAll()
    override fun observeChildren(parentId: String) = observeAll()
    override suspend fun getById(id: String) = items[id]
    override fun observeCount() = MutableStateFlow(items.size)
    override suspend fun upsert(folder: FolderEntity) { items[folder.id] = folder }
    override suspend fun rename(id: String, name: String, updatedAt: Long) {}
    override suspend fun reassignParent(oldParentId: String, newParentId: String?, updatedAt: Long) {}
    override suspend fun deleteById(id: String) { items.remove(id) }
}

private class FakeSearchGroupDao : DocumentGroupDao {
    private val groups = mutableMapOf<String, DocumentGroupEntity>()
    private val mappings = mutableSetOf<Pair<String, String>>()
    override fun observeAllGroups() = MutableStateFlow(groups.values.toList())
    override fun observeGroupsWithCount(): Flow<List<DocumentGroupCountTuple>> = MutableStateFlow(emptyList())
    override suspend fun getGroupById(id: String) = groups[id]
    override suspend fun upsertGroup(group: DocumentGroupEntity) { groups[group.id] = group }
    override suspend fun renameGroup(id: String, name: String) {}
    override suspend fun deleteGroup(id: String) { groups.remove(id) }
    override suspend fun addDocumentToGroup(mapping: DocumentGroupMappingEntity) {
        mappings.add(mapping.groupId to mapping.documentId)
    }
    override suspend fun addDocumentsToGroup(mappings: List<DocumentGroupMappingEntity>) {
        mappings.forEach { this.mappings.add(it.groupId to it.documentId) }
    }
    override suspend fun removeDocumentFromGroup(groupId: String, documentId: String) {
        mappings.remove(groupId to documentId)
    }
    override suspend fun removeAllGroupsForDocument(documentId: String) {}
    override fun observeDocumentsInGroup(groupId: String) = MutableStateFlow(emptyList<DocumentEntity>())
    override fun observeGroupsForDocument(documentId: String) = MutableStateFlow(emptyList<DocumentGroupEntity>())
    override suspend fun getGroupsForDocument(documentId: String): List<DocumentGroupEntity> =
        mappings.filter { it.second == documentId }.mapNotNull { groups[it.first] }
    override suspend fun getDocumentIdsInGroup(groupId: String): List<String> =
        mappings.filter { it.first == groupId }.map { it.second }
}
