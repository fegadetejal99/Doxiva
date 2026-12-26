package com.doxiva.app.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.OfflinePin
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.doxiva.core.data.repository.UserPreferencesRepository
import com.doxiva.core.ui.theme.DoxivaSpacing
import kotlinx.coroutines.launch

@Composable
fun OnboardingScreen(
    preferencesRepository: UserPreferencesRepository,
    onContinue: () -> Unit
) {
    val scope = rememberCoroutineScope()

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(DoxivaSpacing.lg),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Spacer(modifier = Modifier.height(DoxivaSpacing.lg))
                Icon(
                    imageVector = Icons.Outlined.DocumentScanner,
                    contentDescription = null,
                    modifier = Modifier.size(48.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.height(DoxivaSpacing.md))
                Text(
                    text = "Welcome to Doxiva",
                    style = MaterialTheme.typography.headlineLarge,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Spacer(modifier = Modifier.height(DoxivaSpacing.sm))
                Text(
                    text = "Scan, organize, and find your documents.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(DoxivaSpacing.xl))

                OnboardingFeatureRow(
                    icon = Icons.Outlined.OfflinePin,
                    title = "Document Storage",
                    description = "Your documents stay on your device and work offline."
                )
                Spacer(modifier = Modifier.height(DoxivaSpacing.md))
                OnboardingFeatureRow(
                    icon = Icons.Outlined.Folder,
                    title = "Structured Organization",
                    description = "Keep documents grouped in nested folders with clean metadata."
                )
                Spacer(modifier = Modifier.height(DoxivaSpacing.md))
                OnboardingFeatureRow(
                    icon = Icons.Outlined.Lock,
                    title = "Private by Design",
                    description = "No account required to get started."
                )
            }

            Column {
                Spacer(modifier = Modifier.height(DoxivaSpacing.lg))
                Button(
                    onClick = {
                        scope.launch {
                            preferencesRepository.setOnboardingCompleted(true)
                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) { onContinue() }
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                ) {
                    Text("Get Started")
                }
            }
        }
    }
}

@Composable
private fun OnboardingFeatureRow(
    icon: ImageVector,
    title: String,
    description: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(24.dp)
        )
        Spacer(modifier = Modifier.width(DoxivaSpacing.md))
        Column {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
