package com.doxiva.core.data.ocr

import com.doxiva.core.model.DocumentCategory
import com.doxiva.core.model.DocumentMetadata
import com.doxiva.core.model.MetadataSource
import java.text.SimpleDateFormat
import java.util.Locale

data class DocumentClassification(
    val category: DocumentCategory,
    val confidence: Float
)

/**
 * Pure-Kotlin, offline rule-based document classifier and metadata extractor.
 * Only populates fields directly supported by extracted OCR text; never invents values.
 */
class RuleBasedDocumentAnalyzer {

    fun classify(ocrText: String): DocumentClassification {
        val text = ocrText.lowercase()
        if (text.isBlank()) {
            return DocumentClassification(DocumentCategory.OTHER, 0f)
        }

        val scores = mutableMapOf<DocumentCategory, Int>()
        fun score(cat: DocumentCategory, vararg keywords: String) {
            val hits = keywords.count { kw -> text.contains(kw) }
            if (hits > 0) scores[cat] = (scores[cat] ?: 0) + hits
        }

        score(DocumentCategory.IDENTITY, "passport", "driver", "license", "national id", "date of birth", "dob", "citizenship")
        score(DocumentCategory.BILL_INVOICE, "invoice", "bill to", "amount due", "due date", "billing", "utility", "subtotal")
        score(DocumentCategory.RECEIPT, "receipt", "subtotal", "total", "paid", "cashier", "thank you for", "change due", "pos")
        score(DocumentCategory.BANK_STATEMENT, "bank statement", "account summary", "opening balance", "closing balance", "iban", "routing")
        score(DocumentCategory.INSURANCE, "insurance", "policy number", "policyholder", "coverage", "premium", "deductible", "insurer")
        score(DocumentCategory.MEDICAL, "patient", "diagnosis", "prescription", "clinic", "hospital", "physician", "rx", "medical")
        score(DocumentCategory.PROPERTY, "deed", "lease", "property", "tenant", "landlord", "mortgage", "parcel", "real estate")
        score(DocumentCategory.AGREEMENT, "agreement", "contract", "hereby", "parties", "witnesseth", "terms and conditions", "signature")
        score(DocumentCategory.CERTIFICATE, "certificate", "certify", "awarded to", "completion", "diploma", "issued by")

        val best = scores.maxByOrNull { it.value } ?: return DocumentClassification(DocumentCategory.OTHER, 0.2f)
        val totalHits = scores.values.sum().coerceAtLeast(1)
        val confidence = (0.45f + (best.value.toFloat() / totalHits.toFloat()) * 0.45f + minOf(best.value, 4) * 0.025f)
            .coerceIn(0f, 0.98f)
        return DocumentClassification(best.key, confidence)
    }

    fun extractMetadata(documentId: String, ocrText: String): DocumentMetadata {
        val now = System.currentTimeMillis()
        val classification = classify(ocrText)
        val lines = ocrText.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("--- Page") }

        val issuer = extractIssuer(lines)
        val recipient = extractLabeledValue(
            ocrText,
            listOf("Bill To", "To", "Patient", "Policyholder", "Account Holder", "Name", "Recipient")
        )
        val referenceNumber = extractLabeledValue(
            ocrText,
            listOf("Invoice No", "Invoice #", "Receipt No", "Receipt #", "Reference No", "Ref No", "Ref #", "Reference", "ID No")
        )
        val accountOrPolicy = extractLabeledValue(
            ocrText,
            listOf("Policy Number", "Policy No", "Policy #", "Account Number", "Account No", "Account #", "Member ID")
        )

        val expiryDate = extractExpiryDate(ocrText)
        val documentDate = extractPrimaryDate(ocrText, excludeDate = expiryDate)

        val suggestedTitle = buildSuggestedTitle(
            category = classification.category,
            issuer = issuer,
            documentDate = documentDate,
            firstLine = lines.firstOrNull()
        )

        val tags = buildList {
            when (classification.category) {
                DocumentCategory.BILL_INVOICE -> add("Bills")
                DocumentCategory.RECEIPT -> add("Receipts")
                DocumentCategory.MEDICAL -> add("Medical")
                DocumentCategory.PROPERTY -> add("Property")
                DocumentCategory.IDENTITY -> add("Personal")
                DocumentCategory.INSURANCE -> add("Insurance")
                DocumentCategory.BANK_STATEMENT -> add("Finance")
                else -> if (classification.category != DocumentCategory.OTHER) {
                    add(classification.category.displayName)
                }
            }
            if (issuer != null) add(issuer.take(24))
        }.distinct()

        return DocumentMetadata(
            documentId = documentId,
            title = suggestedTitle,
            category = classification.category.displayName,
            documentDate = documentDate,
            issuer = issuer,
            recipient = recipient,
            referenceNumber = referenceNumber,
            accountOrPolicyNumber = accountOrPolicy,
            expiryDate = expiryDate,
            tags = tags,
            ocrText = ocrText.trim().ifEmpty { null },
            confidenceScore = classification.confidence,
            metadataSource = MetadataSource.AUTO_GENERATED,
            isUserVerified = false,
            updatedAt = now
        )
    }

    private fun extractIssuer(lines: List<String>): String? {
        val orgRegex = Regex("""(?i)\b(inc|llc|ltd|corp|bank|hospital|clinic|insurance|university|pharmacy|co\.)\b""")
        val orgLine = lines.take(6).firstOrNull { orgRegex.containsMatchIn(it) && it.length in 3..64 }
        if (orgLine != null) return orgLine
        return lines.firstOrNull { it.length in 3..48 && it.any(Char::isLetter) }
    }

    private fun extractLabeledValue(text: String, labels: List<String>): String? {
        val joined = labels.joinToString("|") { Regex.escape(it) }
        val regex = Regex("""(?im)^(?:$joined)\s*[:#-]?\s*([A-Za-z0-9][A-Za-z0-9 .,'&/-]{1,48})$""")
        return regex.find(text)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotBlank() }
    }

    private fun extractExpiryDate(text: String): Long? {
        val regex = Regex(
            """(?i)(?:exp(?:iry|ires|iration)?|valid\s*(?:thru|until|to))\s*[:#-]?\s*(\d{4}-\d{2}-\d{2}|\d{1,2}[/-]\d{1,2}[/-]\d{2,4})"""
        )
        val raw = regex.find(text)?.groupValues?.get(1) ?: return null
        return parseDateMillis(raw)
    }

    private fun extractPrimaryDate(text: String, excludeDate: Long?): Long? {
        val regex = Regex("""\b(\d{4}-\d{2}-\d{2}|\d{1,2}[/-]\d{1,2}[/-]\d{2,4})\b""")
        for (match in regex.findAll(text)) {
            val parsed = parseDateMillis(match.groupValues[1]) ?: continue
            if (excludeDate == null || parsed != excludeDate) {
                return parsed
            }
        }
        return null
    }

    private fun parseDateMillis(raw: String): Long? {
        val formats = listOf("yyyy-MM-dd", "MM/dd/yyyy", "dd/MM/yyyy", "MM-dd-yyyy", "dd-MM-yyyy")
        for (fmt in formats) {
            runCatching {
                val sdf = SimpleDateFormat(fmt, Locale.US).apply { isLenient = false }
                return sdf.parse(raw)?.time
            }
        }
        return null
    }

    private fun buildSuggestedTitle(
        category: DocumentCategory,
        issuer: String?,
        documentDate: Long?,
        firstLine: String?
    ): String? {
        val datePrefix = documentDate?.let {
            SimpleDateFormat("yyyy-MM-dd", Locale.US).format(java.util.Date(it))
        }
        val base = when {
            issuer != null && category != DocumentCategory.OTHER ->
                "${issuer.take(26)} • ${category.displayName}"
            issuer != null -> issuer.take(36)
            else -> firstLine?.take(36)
        } ?: return null
        return if (datePrefix != null) "$datePrefix • $base" else base
    }
}
