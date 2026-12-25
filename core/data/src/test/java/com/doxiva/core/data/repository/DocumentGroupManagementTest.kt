package com.doxiva.core.data.repository

import com.doxiva.core.common.AppError
import com.doxiva.core.common.AppResult
import com.doxiva.core.database.dao.DocumentGroupCountTuple
import com.doxiva.core.database.dao.DocumentGroupDao
import com.doxiva.core.database.entity.DocumentEntity
import com.doxiva.core.database.entity.DocumentGroupEntity
import com.doxiva.core.database.entity.DocumentGroupMappingEntity
import com.doxiva.core.model.DocumentGroup
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentGroupManagementTest {

    @Test
    fun `multi-group membership bulk assignment and safe deletion preserve documents`() = runTest {
        val docs = listOf(
            DocumentEntity(id = "d1", title = "Invoice A", createdAt = 1L, updatedAt = 1L),
            DocumentEntity(id = "d2", title = "Invoice B", createdAt = 2L, updatedAt = 2L)
        )
        val dao = FakeGroupDao(docs)
        val repo = LocalDocumentGroupRepository(dao)

        val invalid = repo.saveGroup(DocumentGroup(id = "g0", name = "  ", createdAt = 1L))
        assertTrue(invalid is AppResult.Error && invalid.error is AppError.Validation)

        val g1 = DocumentGroup(id = "g1", name = "Taxes", createdAt = 1L)
        val g2 = DocumentGroup(id = "g2", name = "2026", createdAt = 2L)
        assertTrue(repo.saveGroup(g1) is AppResult.Success)
        assertTrue(repo.saveGroup(g2) is AppResult.Success)

        // Bulk assign both documents to g1, and d1 also to g2
        assertTrue(repo.addDocumentsToGroup("g1", setOf("d1", "d2")) is AppResult.Success)
        assertTrue(repo.addDocumentToGroup("g2", "d1") is AppResult.Success)

        assertEquals(2, repo.observeDocumentsInGroup("g1").first().size)
        assertEquals(2, repo.observeGroupsForDocument("d1").first().size)

        // Rename g1
        assertTrue(repo.renameGroup("g1", "Tax Archive") is AppResult.Success)
        assertEquals("Tax Archive", repo.observeAllGroups().first().first { it.id == "g1" }.name)

        // Remove d2 from g1 -> d2 still exists in docs
        assertTrue(repo.removeDocumentFromGroup("g1", "d2") is AppResult.Success)
        assertEquals(1, repo.observeDocumentsInGroup("g1").first().size)
        assertEquals(2, dao.documents.size)

        // Delete g1 -> documents d1 and d2 remain intact
        assertTrue(repo.deleteGroup("g1") is AppResult.Success)
        assertEquals(1, repo.observeAllGroups().first().size)
        assertEquals(2, dao.documents.size)
        assertEquals(1, repo.observeGroupsForDocument("d1").first().size)
    }
}

private class FakeGroupDao(
    val documents: List<DocumentEntity>
) : DocumentGroupDao {
    private val groups = MutableStateFlow<Map<String, DocumentGroupEntity>>(emptyMap())
    private val mappings = MutableStateFlow<Set<Pair<String, String>>>(emptySet())

    override fun observeAllGroups(): Flow<List<DocumentGroupEntity>> =
        groups.map { it.values.sortedBy { g -> g.name } }

    override fun observeGroupsWithCount(): Flow<List<DocumentGroupCountTuple>> =
        combine(groups, mappings) { gMap, mSet ->
            gMap.values.sortedBy { it.name }.map { grp ->
                val count = mSet.count { (gId, dId) ->
                    gId == grp.id && documents.any { it.id == dId && !it.isDeleted }
                }
                DocumentGroupCountTuple(grp, count)
            }
        }

    override suspend fun getGroupById(id: String): DocumentGroupEntity? = groups.value[id]

    override suspend fun upsertGroup(group: DocumentGroupEntity) {
        groups.value = groups.value + (group.id to group)
    }

    override suspend fun renameGroup(id: String, name: String) {
        groups.value[id]?.let { upsertGroup(it.copy(name = name)) }
    }

    override suspend fun deleteGroup(id: String) {
        groups.value = groups.value - id
        mappings.value = mappings.value.filterNot { it.first == id }.toSet()
    }

    override suspend fun addDocumentToGroup(mapping: DocumentGroupMappingEntity) {
        mappings.value = mappings.value + (mapping.groupId to mapping.documentId)
    }

    override suspend fun addDocumentsToGroup(mappings: List<DocumentGroupMappingEntity>) {
        this.mappings.value = this.mappings.value + mappings.map { it.groupId to it.documentId }
    }

    override suspend fun removeDocumentFromGroup(groupId: String, documentId: String) {
        mappings.value = mappings.value - (groupId to documentId)
    }

    override suspend fun removeAllGroupsForDocument(documentId: String) {
        mappings.value = mappings.value.filterNot { it.second == documentId }.toSet()
    }

    override fun observeDocumentsInGroup(groupId: String): Flow<List<DocumentEntity>> =
        mappings.map { set ->
            val docIds = set.filter { it.first == groupId }.map { it.second }.toSet()
            documents.filter { it.id in docIds && !it.isDeleted }
        }

    override fun observeGroupsForDocument(documentId: String): Flow<List<DocumentGroupEntity>> =
        combine(groups, mappings) { gMap, mSet ->
            val gIds = mSet.filter { it.second == documentId }.map { it.first }.toSet()
            gIds.mapNotNull { gMap[it] }.sortedBy { it.name }
        }

    override suspend fun getGroupsForDocument(documentId: String): List<DocumentGroupEntity> =
        mappings.value.filter { it.second == documentId }.mapNotNull { groups.value[it.first] }

    override suspend fun getDocumentIdsInGroup(groupId: String): List<String> =
        mappings.value.filter { it.first == groupId }.map { it.second }
}
