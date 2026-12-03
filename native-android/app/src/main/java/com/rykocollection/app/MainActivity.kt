package com.rykocollection.app

import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import com.rykocollection.app.data.LibraryMigration
import com.rykocollection.app.data.SupabaseProvider
import com.rykocollection.app.ui.AniListAuthStore
import io.github.jan.supabase.auth.handleDeeplinks
import com.rykocollection.app.ui.RykoApp
import com.rykocollection.app.ui.theme.RykoTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        AniListAuthStore.consumeCallback(this, intent)
        SupabaseProvider.initialize()
        if (com.rykocollection.app.BuildConfig.SUPABASE_PUBLISHABLE_KEY.isNotBlank()) {
            runCatching { SupabaseProvider.client.handleDeeplinks(intent) }
        }

        // Migrate the existing Library in the background. The legacy store remains
        // active during this compatibility step, so the UI is never blocked.
        lifecycleScope.launch {
            runCatching {
                val copied = withContext(Dispatchers.IO) {
                    LibraryMigration.migrateIfNeeded(applicationContext)
                }
                if (copied > 0) Log.i("RykoLibrary", "Migrated $copied legacy entries to Room.")
            }.onFailure {
                Log.e("RykoLibrary", "Room Library migration will retry on next launch.", it)
            }
        }

        setContent {
            RykoTheme {
                RykoApp()
            }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        AniListAuthStore.consumeCallback(this, intent)
        if (com.rykocollection.app.BuildConfig.SUPABASE_PUBLISHABLE_KEY.isNotBlank()) {
            runCatching { SupabaseProvider.client.handleDeeplinks(intent) }
        }
    }
}
