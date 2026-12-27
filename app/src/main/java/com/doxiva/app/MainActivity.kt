package com.doxiva.app

import android.content.Intent
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import android.net.Uri
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.doxiva.app.navigation.DoxivaAppShell
import com.doxiva.app.screens.LockScreen
import com.doxiva.core.model.ThemeMode
import com.doxiva.core.ui.theme.DoxivaTheme

class MainActivity : FragmentActivity() {

    internal var reviewFolder by mutableStateOf(false)
    private var pendingShareUris by mutableStateOf<List<Uri>>(emptyList())

    override fun onStart() {
        super.onStart()
        val app = application as DoxivaApplication
        lifecycleScope.launch {
            if (app.container.database.folderSyncDao().active() != null) FolderWorker.enqueue(this@MainActivity)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        reviewFolder = intent.action == FolderWorker.REVIEW

        if (savedInstanceState == null) {
            val shared = IncomingShareHelper.extractSharedUris(intent)
            if (shared.isNotEmpty()) {
                pendingShareUris = shared
            }
        }

        val container = (application as DoxivaApplication).container

        setContent {
            val themeMode by container.userPreferencesRepository.themeMode
                .collectAsStateWithLifecycle(initialValue = ThemeMode.SYSTEM)
            val isLocked by container.pinLockManager.isLocked
                .collectAsStateWithLifecycle()

            val lifecycleOwner = LocalLifecycleOwner.current
            DisposableEffect(lifecycleOwner) {
                val observer = LifecycleEventObserver { _, event ->
                    when (event) {
                        Lifecycle.Event.ON_STOP -> container.pinLockManager.onAppBackgrounded()
                        Lifecycle.Event.ON_START -> container.pinLockManager.onAppForegrounded()
                        else -> Unit
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
            }

            val darkTheme = when (themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }

            val navController = androidx.navigation.compose.rememberNavController()
            val screens = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
            DoxivaTheme(darkTheme = darkTheme) {
                if (isLocked) {
                    LockScreen(pinLockManager = container.pinLockManager)
                } else {
                    screens.SaveableStateProvider("unlocked") {
                        DoxivaAppShell(
                            navController = navController,
                            container = container,
                            incomingShareUris = pendingShareUris,
                            onIncomingShareHandled = { pendingShareUris = emptyList() }
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        reviewFolder = intent.action == FolderWorker.REVIEW
        val shared = IncomingShareHelper.extractSharedUris(intent)
        if (shared.isNotEmpty()) {
            pendingShareUris = shared
        }
    }
}
