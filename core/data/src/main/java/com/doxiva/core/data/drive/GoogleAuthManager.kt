package com.doxiva.core.data.drive

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.doxiva.core.common.AppError
import com.doxiva.core.common.AppResult
import com.doxiva.core.storage.DriveTokenProvider
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

sealed interface GoogleDriveConnectionState {
    data object Disconnected : GoogleDriveConnectionState
    data object Connected : GoogleDriveConnectionState
    data class NeedsReauthorization(val reason: String) : GoogleDriveConnectionState
}

sealed interface DriveConnectOutcome {
    data object Connected : DriveConnectOutcome
    data class NeedsUserConsent(val pendingIntent: PendingIntent) : DriveConnectOutcome
}

interface GoogleAuthManager : DriveTokenProvider {
    val connectionState: StateFlow<GoogleDriveConnectionState>
    suspend fun requestDriveAuthorization(): AppResult<DriveConnectOutcome>
    fun handleAuthorizationResult(data: Intent?): AppResult<Unit>
    suspend fun disconnect(): AppResult<Unit>
}

/**
 * Google OAuth manager using Android's supported [Identity.getAuthorizationClient]
 * with minimal `drive.file` scope and encrypted token storage.
 */
class PlayServicesGoogleAuthManager(
    private val context: Context,
    private val tokenStore: SecureTokenStore = SecureTokenStore(context)
) : GoogleAuthManager {

    private val _connectionState = MutableStateFlow(
        if (tokenStore.hasStoredToken()) {
            GoogleDriveConnectionState.Connected
        } else {
            GoogleDriveConnectionState.Disconnected
        }
    )
    override val connectionState: StateFlow<GoogleDriveConnectionState> = _connectionState.asStateFlow()

    private val authClient by lazy { Identity.getAuthorizationClient(context) }

    override suspend fun requestDriveAuthorization(): AppResult<DriveConnectOutcome> {
        val request = AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope(DRIVE_FILE_SCOPE)))
            .build()

        return suspendCancellableCoroutine { cont ->
            authClient.authorize(request)
                .addOnSuccessListener { result ->
                    if (result.hasResolution()) {
                        val pendingIntent = result.pendingIntent
                        if (pendingIntent != null) {
                            cont.resume(AppResult.Success(DriveConnectOutcome.NeedsUserConsent(pendingIntent)))
                        } else {
                            cont.resume(AppResult.Error(AppError.Validation("Authorization resolution missing")))
                        }
                    } else {
                        val token = result.accessToken
                        if (!token.isNullOrBlank()) {
                            tokenStore.saveToken(token, System.currentTimeMillis() + DEFAULT_TOKEN_TTL_MS)
                            _connectionState.value = GoogleDriveConnectionState.Connected
                            cont.resume(AppResult.Success(DriveConnectOutcome.Connected))
                        } else {
                            cont.resume(AppResult.Error(AppError.Validation("No access token returned")))
                        }
                    }
                }
                .addOnFailureListener { exc ->
                    val detail = exc.localizedMessage?.takeIf { it.isNotBlank() } ?: exc::class.java.simpleName
                    cont.resume(AppResult.Error(AppError.Storage("Google authorization failed: $detail", exc)))
                }
        }
    }

    override fun handleAuthorizationResult(data: Intent?): AppResult<Unit> {
        return runCatching {
            val result = authClient.getAuthorizationResultFromIntent(data)
            val token = result.accessToken
            if (token.isNullOrBlank()) {
                return AppResult.Error(AppError.Validation("Google Drive authorization was cancelled"))
            }
            tokenStore.saveToken(token, System.currentTimeMillis() + DEFAULT_TOKEN_TTL_MS)
            _connectionState.value = GoogleDriveConnectionState.Connected
            AppResult.Success(Unit)
        }.getOrElse { exc ->
            AppResult.Error(AppError.Storage("Failed to process Google Drive authorization", exc))
        }
    }

    override suspend fun getValidAccessToken(): AppResult<String> {
        tokenStore.readValidToken()?.let { return AppResult.Success(it) }

        // Attempt silent refresh via Play Services AuthorizationClient
        return when (val refresh = requestDriveAuthorization()) {
            is AppResult.Success -> when (refresh.data) {
                is DriveConnectOutcome.Connected -> {
                    val fresh = tokenStore.readValidToken()
                    if (fresh != null) AppResult.Success(fresh)
                    else AppResult.Error(AppError.Validation("Google Drive session expired. Please reconnect."))
                }
                is DriveConnectOutcome.NeedsUserConsent -> {
                    _connectionState.value = GoogleDriveConnectionState.NeedsReauthorization(
                        "Permissions expired or revoked. Please reconnect Google Drive."
                    )
                    AppResult.Error(AppError.Validation("Google Drive authorization required"))
                }
            }
            is AppResult.Error -> {
                _connectionState.value = GoogleDriveConnectionState.NeedsReauthorization(refresh.error.message)
                refresh
            }
        }
    }

    override fun markTokenExpired() {
        tokenStore.clear()
        _connectionState.value = GoogleDriveConnectionState.NeedsReauthorization(
            "Google Drive token expired or permission revoked."
        )
    }

    override suspend fun disconnect(): AppResult<Unit> {
        tokenStore.clear()
        _connectionState.value = GoogleDriveConnectionState.Disconnected
        return AppResult.Success(Unit)
    }

    companion object {
        const val DRIVE_FILE_SCOPE = "https://www.googleapis.com/auth/drive.file"
        private const val DEFAULT_TOKEN_TTL_MS = 50L * 60L * 1000L
    }
}
