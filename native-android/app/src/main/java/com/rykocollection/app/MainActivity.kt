package com.rykocollection.app

import android.os.Bundle
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.result.contract.ActivityResultContracts
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import com.rykocollection.app.data.LibraryMigration
import com.rykocollection.app.data.SupabaseProvider
import com.rykocollection.app.ui.AniListAuthStore
import com.rykocollection.app.ui.LibraryStore
import com.rykocollection.app.ui.RykoApp
import com.rykocollection.app.ui.theme.RykoTheme
import com.rykocollection.app.ui.theme.RykoAppearance
import io.github.jan.supabase.auth.handleDeeplinks
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var pendingAiringMediaId by mutableStateOf<Int?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val notificationPermissionLauncher = registerForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { granted ->
            Log.i("RykoNotifications", "Notification permission granted: $granted")
        }
        enableEdgeToEdge()
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        pendingAiringMediaId = intent.getIntExtra("airing_media_id", 0).takeIf { it > 0 }
        val isAniListCallback = intent.data?.let { it.scheme == "ryko" && it.host == "anilist-callback" } == true
        val aniListCallbackError = AniListAuthStore.consumeCallback(this, intent)
        if (isAniListCallback && aniListCallbackError != null) {
            Toast.makeText(this, aniListCallbackError, Toast.LENGTH_LONG).show()
        }
        SupabaseProvider.initialize()
        if (com.rykocollection.app.BuildConfig.SUPABASE_PUBLISHABLE_KEY.isNotBlank()) {
            runCatching { SupabaseProvider.client.handleDeeplinks(intent) }
        }

        // Finish the local-only migration and hydrate the Room-backed Library
        // before Compose can read or mutate it. This avoids an empty-library
        // flash and prevents an early user action from overwriting old data.
        lifecycleScope.launch {
            runCatching {
                val copied = LibraryMigration.migrateIfNeeded(applicationContext)
                if (copied > 0) {
                    Log.i("RykoLibrary", "Migrated $copied legacy entries to Room.")
                }
            }.onFailure {
                Log.e("RykoLibrary", "Legacy Library migration failed; legacy preferences were preserved.", it)
            }

            val roomReady = LibraryStore.initialize(applicationContext)
            if (roomReady) com.rykocollection.app.data.AppDataCache.initialize(applicationContext)
            if (!roomReady) {
                Log.w("RykoLibrary", "Room is unavailable. The app is showing the preserved legacy Library for this session.")
            } else {
                runCatching {
                    com.rykocollection.app.ui.AniListSyncScheduler.schedule(applicationContext)
                    // Flush any durable offline edits; the worker makes no API calls when the queue is empty.
                    com.rykocollection.app.ui.AniListSyncScheduler.syncSoon(applicationContext)
                    if (isAniListCallback && aniListCallbackError == null &&
                        !AniListAuthStore.token(this@MainActivity).isNullOrBlank()
                    ) {
                        com.rykocollection.app.ui.AniListSyncScheduler.syncSoon(applicationContext, fullSync = true)
                    }
                }.onFailure { Log.w("RykoAniList", "Could not schedule AniList sync.", it) }
            }

            RykoAppearance.load(applicationContext)

            setContent {
                RykoTheme {
                    RykoApp(
                        initialMediaId = pendingAiringMediaId,
                        onNotificationHandled = { pendingAiringMediaId = null }
                    )
                }
            }

            // Ask once on the first app launch (Android 13+). A denial never blocks app usage.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                window.decorView.post {
                    val permissionPrefs = getSharedPreferences("ryko_notification_permission", MODE_PRIVATE)
                    val alreadyAsked = permissionPrefs.getBoolean("asked_on_first_open", false)
                    val alreadyGranted = checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
                    if (!alreadyAsked && !alreadyGranted) {
                        permissionPrefs.edit().putBoolean("asked_on_first_open", true).apply()
                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingAiringMediaId = intent.getIntExtra("airing_media_id", 0).takeIf { it > 0 }
        val isAniListCallback = intent.data?.let { it.scheme == "ryko" && it.host == "anilist-callback" } == true
        val aniListCallbackError = AniListAuthStore.consumeCallback(this, intent)
        if (isAniListCallback && aniListCallbackError != null) {
            Toast.makeText(this, aniListCallbackError, Toast.LENGTH_LONG).show()
        } else if (isAniListCallback && !AniListAuthStore.token(this).isNullOrBlank()) {
            com.rykocollection.app.ui.AniListSyncScheduler.syncSoon(applicationContext, fullSync = true)
        }
        if (com.rykocollection.app.BuildConfig.SUPABASE_PUBLISHABLE_KEY.isNotBlank()) {
            runCatching { SupabaseProvider.client.handleDeeplinks(intent) }
        }
    }
}
