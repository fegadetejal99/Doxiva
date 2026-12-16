package com.doxiva.core.model

/**
 * Filter criteria for local document search.
 */
data class SearchFilter(
    val query: String = "",
    val category: String? = null,
    val documentType: String? = null,
    val folderId: String? = null,
    val groupId: String? = null,
    val favoritesOnly: Boolean = false,
    val dateFromMillis: Long? = null,
    val dateToMillis: Long? = null
)

/**
 * Search hit pairing a [Document] with matched snippet and field indicators.
 */
data class DocumentSearchResult(
    val document: Document,
    val matchedSnippet: String? = null,
    val matchedFields: List<String> = emptyList()
)
