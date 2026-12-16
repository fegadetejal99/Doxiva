package com.doxiva.app.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.doxiva.core.model.DocumentCategory
import com.doxiva.core.model.DocumentMetadata
import com.doxiva.core.model.MetadataSource
import com.doxiva.core.ui.theme.DoxivaSpacing

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MetadataReviewDialog(
    documentId: String,
    initialTitle: String,
    existingMetadata: DocumentMetadata?,
    onSave: (DocumentMetadata) -> Unit,
    onDismiss: () -> Unit
) {
    var title by remember { mutableStateOf(existingMetadata?.title ?: initialTitle) }
    var category by remember { mutableStateOf(existingMetadata?.category ?: DocumentCategory.OTHER.displayName) }
    var issuer by remember { mutableStateOf(existingMetadata?.issuer.orEmpty()) }
    var recipient by remember { mutableStateOf(existingMetadata?.recipient.orEmpty()) }
    var referenceNumber by remember { mutableStateOf(existingMetadata?.referenceNumber.orEmpty()) }
    var accountNumber by remember { mutableStateOf(existingMetadata?.accountOrPolicyNumber.orEmpty()) }
    var tagsText by remember { mutableStateOf(existingMetadata?.tags?.joinToString(", ").orEmpty()) }
    var ocrText by remember { mutableStateOf(existingMetadata?.ocrText.orEmpty()) }
    var showAdvanced by remember { mutableStateOf(false) }

    val customFields = remember {
        mutableStateMapOf<String, String>().apply {
            existingMetadata?.customFields?.let { putAll(it) }
        }
    }
    var newFieldKey by remember { mutableStateOf("") }
    var newFieldValue by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Review & Edit Metadata") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(DoxivaSpacing.xs)
            ) {
                if (existingMetadata?.confidenceScore != null) {
                    val pct = (existingMetadata.confidenceScore!! * 100).toInt()
                    Text(
                        text = if (existingMetadata.isUserVerified) {
                            "Status: User Verified"
                        } else {
                            "Auto-classified ($pct% confidence)"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Document Title") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Text("Category", style = MaterialTheme.typography.labelLarge)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(DoxivaSpacing.xs),
                    verticalArrangement = Arrangement.spacedBy(DoxivaSpacing.xs)
                ) {
                    DocumentCategory.entries.forEach { cat ->
                        FilterChip(
                            selected = category == cat.displayName,
                            onClick = { category = cat.displayName },
                            label = { Text(cat.displayName) }
                        )
                    }
                }

                OutlinedTextField(
                    value = tagsText,
                    onValueChange = { tagsText = it },
                    label = { Text("Tags (comma-separated)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                TextButton(
                    onClick = { showAdvanced = !showAdvanced },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("More details (Issuer, Ref #, OCR, Custom)")
                        Icon(
                            imageVector = if (showAdvanced) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                            contentDescription = null
                        )
                    }
                }

                AnimatedVisibility(visible = showAdvanced) {
                    Column(verticalArrangement = Arrangement.spacedBy(DoxivaSpacing.xs)) {
                        OutlinedTextField(
                            value = issuer,
                            onValueChange = { issuer = it },
                            label = { Text("Issuer") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = recipient,
                            onValueChange = { recipient = it },
                            label = { Text("Recipient") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = referenceNumber,
                            onValueChange = { referenceNumber = it },
                            label = { Text("Reference Number") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = accountNumber,
                            onValueChange = { accountNumber = it },
                            label = { Text("Account / Policy Number") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = ocrText,
                            onValueChange = { ocrText = it },
                            label = { Text("OCR Text") },
                            maxLines = 5,
                            modifier = Modifier.fillMaxWidth()
                        )

                        Spacer(modifier = Modifier.height(DoxivaSpacing.xs))
                        Text("Custom Metadata Fields", style = MaterialTheme.typography.labelLarge)

                        customFields.forEach { (k, v) ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("$k: $v", modifier = Modifier.weight(1f))
                                IconButton(onClick = { customFields.remove(k) }) {
                                    Icon(Icons.Outlined.Delete, contentDescription = "Remove field")
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(DoxivaSpacing.xs)
                        ) {
                            OutlinedTextField(
                                value = newFieldKey,
                                onValueChange = { newFieldKey = it },
                                label = { Text("Key") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = newFieldValue,
                                onValueChange = { newFieldValue = it },
                                label = { Text("Value") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(onClick = {
                                if (newFieldKey.isNotBlank()) {
                                    customFields[newFieldKey.trim()] = newFieldValue.trim()
                                    newFieldKey = ""
                                    newFieldValue = ""
                                }
                            }) {
                                Icon(Icons.Outlined.Add, contentDescription = "Add custom field")
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val parsedTags = tagsText.split(",").map { it.trim() }.filter { it.isNotEmpty() }.distinct()
                onSave(
                    DocumentMetadata(
                        documentId = documentId,
                        title = title.trim().ifEmpty { null },
                        category = category.trim().ifEmpty { null },
                        documentDate = existingMetadata?.documentDate,
                        issuer = issuer.trim().ifEmpty { null },
                        recipient = recipient.trim().ifEmpty { null },
                        referenceNumber = referenceNumber.trim().ifEmpty { null },
                        accountOrPolicyNumber = accountNumber.trim().ifEmpty { null },
                        expiryDate = existingMetadata?.expiryDate,
                        tags = parsedTags,
                        ocrText = ocrText.trim().ifEmpty { null },
                        customFields = customFields.toMap(),
                        confidenceScore = existingMetadata?.confidenceScore,
                        metadataSource = MetadataSource.USER_VERIFIED,
                        isUserVerified = true,
                        updatedAt = System.currentTimeMillis()
                    )
                )
            }) {
                Text("Confirm & Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
