package com.doxiva.core.data.ocr

import com.doxiva.core.common.AppResult
import com.doxiva.core.data.repository.LocalDocumentMetadataRepository
import com.doxiva.core.database.dao.DocumentMetadataDao
import com.doxiva.core.database.entity.DocumentMetadataEntity
import com.doxiva.core.database.entity.DocumentStructuredMetadataEntity
import com.doxiva.core.model.DocumentCategory
import com.doxiva.core.model.DocumentMetadata
import com.doxiva.core.model.MetadataSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RuleBasedDocumentAnalyzerTest {

    private val analyzer = RuleBasedDocumentAnalyzer()

    @Test
    fun `classifies invoice and extracts supported fields without inventing missing ones`() {
        val text = """
            Acme Utility Inc
            Invoice # INV-2026-441
            Bill To: Jane Doe
            Due Date: 2026-04-15
            Amount Due: $120.00
        """.trimIndent()

        val meta = analyzer.extractMetadata("doc-1", text)
        assertEquals(DocumentCategory.BILL_INVOICE.displayName, meta.category)
        assertEquals("Acme Utility Inc", meta.issuer)
        assertEquals("Jane Doe", meta.recipient)
        assertEquals("INV-2026-441", meta.referenceNumber)
        assertNotNull(meta.documentDate)
        assertNull(meta.expiryDate)
        assertNull(meta.accountOrPolicyNumber)
        assertEquals(MetadataSource.AUTO_GENERATED, meta.metadataSource)
    }

    @Test
    fun `classifies insurance document and extracts policy and expiry`() {
        val text = """
            SafeGuard Insurance Corp
            Policyholder: John Smith
            Policy Number: POL-88210
            Valid Until: 2027-12-31
            Coverage Summary
        """.trimIndent()

        val meta = analyzer.extractMetadata("doc-2", text)
        assertEquals(DocumentCategory.INSURANCE.displayName, meta.category)
        assertEquals("POL-88210", meta.accountOrPolicyNumber)
        assertNotNull(meta.expiryDate)
        assertTrue((meta.confidenceScore ?: 0f) > 0.5f)
    }

    @Test
    fun `saveAutoExtractedMetadata preserves user-verified fields`() = runTest {
        val dao = FakeMetaDao()
        val repo = LocalDocumentMetadataRepository(dao)

        val verified = DocumentMetadata(
            documentId = "doc-3",
            title = "My Verified Title",
            category = DocumentCategory.MEDICAL.displayName,
            issuer = "City Clinic",
            isUserVerified = true,
            metadataSource = MetadataSource.USER_VERIFIED,
            updatedAt = 100L
        )
        repo.saveMetadata(verified)

        val autoExtracted = DocumentMetadata(
            documentId = "doc-3",
            title = "Auto Title Should Not Overwrite",
            category = DocumentCategory.RECEIPT.displayName,
            issuer = "Different Issuer",
            referenceNumber = "RX-900",
            ocrText = "Extracted OCR text",
            isUserVerified = false,
            metadataSource = MetadataSource.AUTO_GENERATED,
            updatedAt = 200L
        )

        val mergedRes = repo.saveAutoExtractedMetadata(autoExtracted)
        assertTrue(mergedRes is AppResult.Success)
        val merged = (mergedRes as AppResult.Success).data
        assertEquals("My Verified Title", merged.title)
        assertEquals(DocumentCategory.MEDICAL.displayName, merged.category)
        assertEquals("City Clinic", merged.issuer)
        assertEquals("RX-900", merged.referenceNumber)
        assertEquals("Extracted OCR text", merged.ocrText)
        assertTrue(merged.isUserVerified)
    }
}

private class FakeMetaDao : DocumentMetadataDao {
    private val structured = MutableStateFlow<Map<String, DocumentStructuredMetadataEntity>>(emptyMap())
    private val custom = MutableStateFlow<Map<String, List<DocumentMetadataEntity>>>(emptyMap())

    override suspend fun getStructured(documentId: String) = structured.value[documentId]
    override fun observeStructured(documentId: String): Flow<DocumentStructuredMetadataEntity?> =
        structured.map { it[documentId] }
    override suspend fun upsertStructured(metadata: DocumentStructuredMetadataEntity) {
        structured.value = structured.value + (metadata.documentId to metadata)
    }
    override suspend fun getCustomFields(documentId: String): List<DocumentMetadataEntity> =
        custom.value[documentId] ?: emptyList()
    override fun observeCustomFields(documentId: String): Flow<List<DocumentMetadataEntity>> =
        custom.map { it[documentId] ?: emptyList() }
    override suspend fun upsertCustomFields(fields: List<DocumentMetadataEntity>) {
        fields.groupBy { it.documentId }.forEach { (docId, list) ->
            val existing = (custom.value[docId] ?: emptyList()).associateBy { it.key }.toMutableMap()
            list.forEach { existing[it.key] = it }
            custom.value = custom.value + (docId to existing.values.toList())
        }
    }
    override suspend fun deleteCustomField(documentId: String, key: String) {
        val list = (custom.value[documentId] ?: emptyList()).filterNot { it.key == key }
        custom.value = custom.value + (documentId to list)
    }
}
