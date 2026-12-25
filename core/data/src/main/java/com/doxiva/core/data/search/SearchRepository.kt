package com.doxiva.core.data.search

import com.doxiva.core.common.AppError
import com.doxiva.core.common.AppResult
import com.doxiva.core.common.DefaultDispatcherProvider
import com.doxiva.core.common.DispatcherProvider
import com.doxiva.core.data.repository.toDomain
import com.doxiva.core.database.dao.DocumentDao
import com.doxiva.core.database.dao.DocumentGroupDao
import com.doxiva.core.database.dao.DocumentMetadataDao
import com.doxiva.core.database.dao.FolderDao
import com.doxiva.core.database.dao.SearchIndexDao
import com.doxiva.core.model.DocumentSearchResult
import com.doxiva.core.model.SearchFilter
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Lightweight hook used by repositories/services to keep the FTS index synchronized.
 */
interface SearchIndexer {
    suspend fun indexDocument(documentId: String)
    suspend fun removeDocumentFromIndex(documentId: String)
}

interface SearchRepository : SearchIndexer {
    suspend fun rebuildIndex(): AppResult<Int>
    suspend fun search(filter: SearchFilter): AppResult<List<DocumentSearchResult>>
    suspend fun searchMetadataOnly(query: String): AppResult<List<DocumentSearchResult>>
}

object FtsQueryBuilder {
    /**
     * Converts a user search string into a safe SQLite FTS4 prefix query (`term1* term2*`).
     */
    fun toPrefixQuery(rawQuery: String): String {
        val tokens = rawQuery.trim()
            .split(Regex("""\s+"""))
            .map { token -> token.replace(Regex("""[^A-Za-z0-9_-]"""), "") }
            .filter { it.isNotEmpty() }
        return tokens.joinToString(" ") { "$it*" }
    }
}

class LocalSearchRepository(
    private val searchIndexDao: SearchIndexDao,
    private val documentDao: DocumentDao,
    private val metadataDao: DocumentMetadataDao,
    private val folderDao: FolderDao,
    private val groupDao: DocumentGroupDao,
    private val dispatchers: DispatcherProvider = DefaultDispatcherProvider()
) : SearchRepository {

    override suspend fun indexDocument(documentId: String) {
        withContext(dispatchers.io) {
            val doc = documentDao.getById(documentId)
            if (doc == null || doc.isDeleted) {
                searchIndexDao.deleteByDocumentId(documentId)
                return@withContext
            }

            val structured = metadataDao.getStructured(documentId)
            val customFields = metadataDao.getCustomFields(documentId)
            val folderName = doc.folderId?.let { folderDao.getById(it)?.name }.orEmpty()
            val groupNames = groupDao.getGroupsForDocument(documentId).joinToString(" ") { it.name }

            val filename = doc.storageReference?.substringAfterLast('/').orEmpty()
            val metadataText = buildString {
                structured?.title?.let { append(it).append(' ') }
                customFields.forEach { append(it.key).append(' ').append(it.value).append(' ') }
            }.trim()

            val tagsText = (doc.tags + (structured?.tags ?: emptyList())).distinct().joinToString(" ")
            val refsText = listOfNotNull(structured?.referenceNumber, structured?.accountOrPolicyNumber)
                .joinToString(" ")
            val issuerRecipient = listOfNotNull(structured?.issuer, structured?.recipient)
                .joinToString(" ")

            searchIndexDao.upsertIndexEntry(
                documentId = doc.id,
                title = doc.title,
                filename = filename,
                ocrText = structured?.ocrText.orEmpty(),
                metadataText = metadataText,
                category = structured?.category ?: doc.category.orEmpty(),
                documentType = doc.documentType,
                tags = tagsText,
                referenceNumbers = refsText,
                issuerRecipient = issuerRecipient,
                folderName = folderName,
                groupNames = groupNames
            )
        }
    }

    override suspend fun removeDocumentFromIndex(documentId: String) {
        withContext(dispatchers.io) {
            searchIndexDao.deleteByDocumentId(documentId)
        }
    }

    override suspend fun rebuildIndex(): AppResult<Int> = withContext(dispatchers.io) {
        runCatching {
            searchIndexDao.clearAll()
            val activeDocs = documentDao.getAllActive()
            activeDocs.forEach { indexDocument(it.id) }
            activeDocs.size
        }.fold(
            onSuccess = { AppResult.Success(it) },
            onFailure = { AppResult.Error(AppError.Database("Failed to rebuild search index", it)) }
        )
    }

    override suspend fun search(filter: SearchFilter): AppResult<List<DocumentSearchResult>> =
        withContext(dispatchers.io) {
            runCatching {
                val ftsQuery = FtsQueryBuilder.toPrefixQuery(filter.query)
                val matchedIdSet = if (ftsQuery.isNotEmpty()) {
                    searchIndexDao.matchDocumentIds(ftsQuery).toSet()
                } else {
                    null
                }

                val groupDocIds = filter.groupId?.let { groupDao.getDocumentIdsInGroup(it).toSet() }
                val activeDocs = documentDao.getAllActive()
                val queryTokens = filter.query.trim().lowercase()
                    .split(Regex("""\s+"""))
                    .filter { it.isNotBlank() }

                activeDocs
                    .filter { doc -> matchedIdSet == null || doc.id in matchedIdSet }
                    .filter { doc -> !filter.favoritesOnly || doc.isFavorite }
                    .filter { doc -> filter.folderId == null || doc.folderId == filter.folderId }
                    .filter { doc -> filter.documentType == null || doc.documentType.equals(filter.documentType, ignoreCase = true) }
                    .filter { doc -> filter.category == null || doc.category.equals(filter.category, ignoreCase = true) }
                    .filter { doc -> groupDocIds == null || doc.id in groupDocIds }
                    .filter { doc ->
                        val from = filter.dateFromMillis
                        val to = filter.dateToMillis
                        (from == null || doc.updatedAt >= from) && (to == null || doc.updatedAt <= to)
                    }
                    .map { entity ->
                        val domain = entity.toDomain()
                        val structured = metadataDao.getStructured(entity.id)
                        val snippet = buildSnippet(structured?.ocrText, queryTokens)
                        val matchedFields = detectMatchedFields(
                            title = entity.title,
                            category = structured?.category ?: entity.category,
                            tags = entity.tags,
                            ocrText = structured?.ocrText,
                            issuer = structured?.issuer,
                            ref = structured?.referenceNumber,
                            tokens = queryTokens
                        )
                        DocumentSearchResult(
                            document = domain,
                            matchedSnippet = snippet,
                            matchedFields = matchedFields
                        )
                    }
                    .toList()
            }.fold(
                onSuccess = { AppResult.Success(it) },
                onFailure = { AppResult.Error(AppError.Database("Search failed", it)) }
            )
        }

    override suspend fun searchMetadataOnly(query: String): AppResult<List<DocumentSearchResult>> =
        withContext(dispatchers.io) {
            val tokens = query.trim().lowercase()
                .split(Regex("""\s+"""))
                .filter { it.isNotBlank() }
            if (tokens.isEmpty()) {
                return@withContext AppResult.Success(emptyList())
            }
            runCatching {
                val dateFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
                val activeDocs = documentDao.getAllActive()
                activeDocs.mapNotNull { entity ->
                    val structured = metadataDao.getStructured(entity.id)
                    val customFields = metadataDao.getCustomFields(entity.id)
                    val category = structured?.category ?: entity.category
                    val issuer = structured?.issuer
                    val recipient = structured?.recipient
                    val refNumbers = listOfNotNull(structured?.referenceNumber, structured?.accountOrPolicyNumber)
                        .joinToString(" ")
                    val tags = (entity.tags + (structured?.tags ?: emptyList())).distinct()
                    val customText = customFields.joinToString(" ") { "${it.key} ${it.value}" }
                    val folderName = entity.folderId?.let { folderDao.getById(it)?.name }
                    val groupNames = groupDao.getGroupsForDocument(entity.id).joinToString(" ") { it.name }
                    val datesText = listOfNotNull(entity.documentDate, entity.createdAt, entity.updatedAt)
                        .joinToString(" ") { dateFmt.format(Date(it)) }

                    val haystack = listOfNotNull(
                        entity.title,
                        issuer,
                        recipient,
                        refNumbers.takeIf { it.isNotBlank() },
                        category,
                        tags.joinToString(" "),
                        customText,
                        folderName,
                        groupNames,
                        datesText
                    ).joinToString(" ").lowercase()

                    if (!tokens.all { token -> haystack.contains(token) }) {
                        return@mapNotNull null
                    }

                    val matchedFields = buildList {
                        if (tokens.any { entity.title.contains(it, ignoreCase = true) }) add("Title")
                        if (issuer != null && tokens.any { issuer.contains(it, ignoreCase = true) }) add("Issuer")
                        if (category != null && tokens.any { category.contains(it, ignoreCase = true) }) add("Category")
                        if (tags.any { tag -> tokens.any { tag.contains(it, ignoreCase = true) } }) add("Tags")
                        if (customText.isNotBlank() && tokens.any { customText.contains(it, ignoreCase = true) }) add("Custom")
                        if (folderName != null && tokens.any { folderName.contains(it, ignoreCase = true) }) add("Folder")
                        if (groupNames.isNotBlank() && tokens.any { groupNames.contains(it, ignoreCase = true) }) add("Group")
                        if (tokens.any { datesText.contains(it, ignoreCase = true) }) add("Date")
                    }

                    DocumentSearchResult(
                        document = entity.toDomain(),
                        matchedSnippet = null,
                        matchedFields = matchedFields
                    )
                }.sortedByDescending { it.document.updatedAt }
            }.fold(
                onSuccess = { AppResult.Success(it) },
                onFailure = { AppResult.Error(AppError.Database("Metadata search failed", it)) }
            )
        }

    private fun buildSnippet(ocrText: String?, tokens: List<String>): String? {
        if (ocrText.isNullOrBlank() || tokens.isEmpty()) return null
        val lower = ocrText.lowercase()
        val firstHit = tokens.mapNotNull { t ->
            lower.indexOf(t).takeIf { it >= 0 }
        }.minOrNull() ?: return null

        val start = (firstHit - 40).coerceAtLeast(0)
        val end = (firstHit + 100).coerceAtMost(ocrText.length)
        return buildString {
            if (start > 0) append("...")
            append(ocrText.substring(start, end).replace('\n', ' ').trim())
            if (end < ocrText.length) append("...")
        }
    }

    private fun detectMatchedFields(
        title: String,
        category: String?,
        tags: List<String>,
        ocrText: String?,
        issuer: String?,
        ref: String?,
        tokens: List<String>
    ): List<String> {
        if (tokens.isEmpty()) return emptyList()
        val fields = mutableListOf<String>()
        if (tokens.any { title.contains(it, ignoreCase = true) }) fields.add("Title")
        if (category != null && tokens.any { category.contains(it, ignoreCase = true) }) fields.add("Category")
        if (tags.any { tag -> tokens.any { tag.contains(it, ignoreCase = true) } }) fields.add("Tags")
        if (issuer != null && tokens.any { issuer.contains(it, ignoreCase = true) }) fields.add("Issuer")
        if (ref != null && tokens.any { ref.contains(it, ignoreCase = true) }) fields.add("Ref #")
        if (ocrText != null && tokens.any { ocrText.contains(it, ignoreCase = true) }) fields.add("OCR")
        return fields
    }
}
