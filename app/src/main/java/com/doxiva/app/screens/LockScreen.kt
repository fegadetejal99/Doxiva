package com.doxiva.app.screens

import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.doxiva.core.common.AppResult
import com.doxiva.core.data.security.PinLockManager
import com.doxiva.core.ui.theme.DoxivaSpacing

@Composable
fun LockScreen(
    pinLockManager: PinLockManager
) {
    val context = LocalContext.current
    val activity = context as? FragmentActivity
    val securityState by pinLockManager.securityState.collectAsStateWithLifecycle()

    var pinInput by remember { mutableStateOf("") }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var showRecoveryDialog by remember { mutableStateOf(false) }

    val canUseBiometric = remember(context) {
        val manager = BiometricManager.from(context)
        manager.canAuthenticate(
            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL
        ) == BiometricManager.BIOMETRIC_SUCCESS
    }

    val triggerBiometric: (onSuccess: () -> Unit) -> Unit = { onSuccess ->
        if (activity != null && canUseBiometric) {
            val executor = ContextCompat.getMainExecutor(activity)
            val prompt = BiometricPrompt(
                activity,
                executor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        onSuccess()
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                        if (errorCode != BiometricPrompt.ERROR_USER_CANCELED &&
                            errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON
                        ) {
                            errorMessage = errString.toString()
                        }
                    }

                    override fun onAuthenticationFailed() {
                        errorMessage = "Biometric verification failed. Use your PIN."
                    }
                }
            )
            val promptInfo = BiometricPrompt.PromptInfo.Builder()
                .setTitle("Unlock Doxiva")
                .setSubtitle("Verify your identity to access documents")
                .setAllowedAuthenticators(
                    BiometricManager.Authenticators.BIOMETRIC_STRONG or
                        BiometricManager.Authenticators.DEVICE_CREDENTIAL
                )
                .build()
            prompt.authenticate(promptInfo)
        }
    }

    LaunchedEffect(securityState.biometricEnabled) {
        if (securityState.biometricEnabled && canUseBiometric) {
            triggerBiometric { pinLockManager.unlockWithBiometrics() }
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(DoxivaSpacing.lg),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = Icons.Outlined.Lock,
                contentDescription = null,
                modifier = Modifier.size(48.dp),
                tint = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.height(DoxivaSpacing.md))
            Text("Doxiva Locked", style = MaterialTheme.typography.headlineMedium)
            Spacer(modifier = Modifier.height(DoxivaSpacing.xs))
            Text(
                text = "Enter your PIN to access your local documents",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(DoxivaSpacing.lg))

            OutlinedTextField(
                value = pinInput,
                onValueChange = { value ->
                    if (value.length <= 8 && value.all(Char::isDigit)) {
                        pinInput = value
                        errorMessage = null
                    }
                },
                label = { Text("PIN") },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            errorMessage?.let { msg ->
                Spacer(modifier = Modifier.height(DoxivaSpacing.xs))
                Text(
                    text = msg,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium
                )
            }

            Spacer(modifier = Modifier.height(DoxivaSpacing.md))

            Button(
                onClick = {
                    when (val res = pinLockManager.verifyAndUnlock(pinInput)) {
                        is AppResult.Success -> {
                            if (!res.data) {
                                errorMessage = "Incorrect PIN"
                                pinInput = ""
                            }
                        }
                        is AppResult.Error -> {
                            errorMessage = res.error.message
                            pinInput = ""
                        }
                    }
                },
                enabled = pinInput.length >= 4,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Unlock")
            }

            if (securityState.biometricEnabled && canUseBiometric) {
                Spacer(modifier = Modifier.height(DoxivaSpacing.sm))
                OutlinedButton(
                    onClick = { triggerBiometric { pinLockManager.unlockWithBiometrics() } },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Outlined.Fingerprint, contentDescription = null)
                    Spacer(modifier = Modifier.size(8.dp))
                    Text("Use Biometrics")
                }
            }

            Spacer(modifier = Modifier.height(DoxivaSpacing.md))
            TextButton(onClick = { showRecoveryDialog = true }) {
                Text("Forgot PIN?")
            }
        }
    }

    if (showRecoveryDialog) {
        AlertDialog(
            onDismissRequest = { showRecoveryDialog = false },
            title = { Text("PIN Recovery") },
            text = {
                Text(
                    if (canUseBiometric) {
                        "Verify with your device lock screen credentials to reset Doxiva's PIN without losing any documents."
                    } else {
                        "Device credentials are not configured. You can reset the app lock PIN safely without deleting your documents."
                    }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showRecoveryDialog = false
                    if (canUseBiometric) {
                        triggerBiometric { pinLockManager.disableAppLock() }
                    } else {
                        pinLockManager.disableAppLock()
                    }
                }) {
                    Text(if (canUseBiometric) "Verify & Reset PIN" else "Reset App Lock")
                }
            },
            dismissButton = {
                TextButton(onClick = { showRecoveryDialog = false }) { Text("Cancel") }
            }
        )
    }
}
