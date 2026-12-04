package com.rykocollection.app.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings as AndroidSettings
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.imageLoader
import com.rykocollection.app.BuildConfig
import com.rykocollection.app.data.AppDataCache
import com.rykocollection.app.data.CatalogueProvider
import com.rykocollection.app.data.CatalogueProviderStore
import com.rykocollection.app.data.NotificationCenterStore
import com.rykocollection.app.data.AiringReminderScheduler
import kotlinx.coroutines.launch

private val SettingsAccent = Color(0xFFA99BFF)
private val SettingsMuted = Color(0xFFAAA8B5)

@Composable
fun CatalogueSettingsPage(
    onProviderChanged: (CatalogueProvider) -> Unit = {},
    onCatalogueCacheCleared: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selected by remember { mutableStateOf(CatalogueProviderStore.get(context)) }
    var clearingCatalogue by remember { mutableStateOf(false) }
    var clearingImages by remember { mutableStateOf(false) }
    var airingEnabled by remember { mutableStateOf(NotificationCenterStore.airingEnabled(context)) }
    var leadMinutes by remember { mutableStateOf(NotificationCenterStore.leadMinutes(context)) }
    var notificationHistoryCount by remember { mutableStateOf(NotificationCenterStore.all(context).size) }
    var showClearHistoryDialog by remember { mutableStateOf(false) }

    fun openSystemSettings(intent: Intent, failureMessage: String) {
        runCatching {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }.onFailure {
            Toast.makeText(context, failureMessage, Toast.LENGTH_SHORT).show()
        }
    }

    if (showClearHistoryDialog) {
        AlertDialog(
            onDismissRequest = { showClearHistoryDialog = false },
            title = { Text("Clear notification history?") },
            text = { Text("This removes saved notification records from the in-app history. It does not delete your library or change scheduled reminders.") },
            confirmButton = {
                TextButton(onClick = {
                    NotificationCenterStore.clear(context)
                    notificationHistoryCount = 0
                    showClearHistoryDialog = false
                    Toast.makeText(context, "Notification history cleared", Toast.LENGTH_SHORT).show()
                }) { Text("Clear history") }
            },
            dismissButton = {
                TextButton(onClick = { showClearHistoryDialog = false }) { Text("Cancel") }
            }
        )
    }

    Column(
        Modifier.fillMaxSize().background(Color(0xFF08090D))
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("APP CONTROL CENTER", color = SettingsAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.8.sp)
            Text("Settings", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold)
            Text("Manage your catalogue, storage and Android app permissions.", color = SettingsMuted, fontSize = 12.sp, lineHeight = 18.sp)
        }

        SettingsGroup(title = "DISCOVERY") {
            Text("CATALOGUE PROVIDER", color = SettingsAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                CatalogueProvider.entries.forEach { provider ->
                    FilterChip(
                        selected = selected == provider,
                        onClick = {
                            if (selected != provider) {
                                selected = provider
                                CatalogueProviderStore.set(context, provider)
                                onProviderChanged(provider)
                            }
                        },
                        label = { Text(provider.label, fontSize = 11.sp) }
                    )
                }
            }
            Text(
                when (selected) {
                    CatalogueProvider.ANILIST -> "AniList is active. Existing AniList library entries keep their original IDs."
                    CatalogueProvider.JIKAN -> "Jikan is active for new searches. Saved entries retain their original provider."
                    CatalogueProvider.KITSU -> "Kitsu is active for new searches. Saved entries retain their original provider."
                },
                color = SettingsMuted, fontSize = 11.sp, lineHeight = 16.sp
            )
        }

        SettingsGroup(title = "LIBRARY & SYNC") {
            val connectedToAniList = !AniListAuthStore.token(context).isNullOrBlank()
            SettingsAction(
                icon = Icons.Outlined.Sync,
                title = "Sync AniList library now",
                subtitle = if (connectedToAniList) "Queue a two-way sync. It runs when a network connection is available." else "Connect AniList from the Account tab before syncing.",
                enabled = connectedToAniList
            ) {
                runCatching { AniListSyncScheduler.syncSoon(context) }
                    .onSuccess { Toast.makeText(context, "AniList sync queued", Toast.LENGTH_SHORT).show() }
                    .onFailure { Toast.makeText(context, "Could not queue AniList sync", Toast.LENGTH_SHORT).show() }
            }
            Text(
                "Your local library remains available offline. Sync sends AniList-owned changes only; entries from other catalogue providers are not uploaded.",
                color = SettingsMuted, fontSize = 10.sp, lineHeight = 15.sp
            )
        }

        SettingsGroup(title = "STORAGE & CACHE") {
            SettingsAction(
                icon = Icons.Outlined.Storage,
                title = if (clearingCatalogue) "Clearing catalogue cache…" else "Clear catalogue cache",
                subtitle = "Remove saved public discovery, ranking and newsroom responses. Your library is not deleted.",
                enabled = !clearingCatalogue
            ) {
                scope.launch {
                    clearingCatalogue = true
                    runCatching { AppDataCache.clearAll() }
                        .onSuccess {
                            onCatalogueCacheCleared()
                            Toast.makeText(context, "Catalogue cache cleared", Toast.LENGTH_SHORT).show()
                        }
                        .onFailure {
                            Toast.makeText(context, "Could not clear catalogue cache", Toast.LENGTH_SHORT).show()
                        }
                    clearingCatalogue = false
                }
            }
            SettingsAction(
                icon = Icons.Outlined.CleaningServices,
                title = if (clearingImages) "Clearing image cache…" else "Clear image cache",
                subtitle = "Remove cached posters, banners and thumbnails. Images reload when needed.",
                enabled = !clearingImages
            ) {
                scope.launch {
                    clearingImages = true
                    runCatching {
                        val loader = context.imageLoader
                        loader.memoryCache?.clear()
                        loader.diskCache?.clear()
                    }.onSuccess {
                        Toast.makeText(context, "Image cache cleared", Toast.LENGTH_SHORT).show()
                    }.onFailure {
                        Toast.makeText(context, "Could not clear image cache", Toast.LENGTH_SHORT).show()
                    }
                    clearingImages = false
                }
            }
        }

        SettingsGroup(title = "NOTIFICATIONS & REMINDERS") {
            Row(
                Modifier.fillMaxWidth().padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("Anime airing reminders", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        if (airingEnabled) "Reminders are enabled for followed anime." else "Reminders are paused. Existing scheduled reminders are cancelled.",
                        color = SettingsMuted, fontSize = 10.sp, lineHeight = 14.sp
                    )
                }
                Switch(
                    checked = airingEnabled,
                    onCheckedChange = { enabled ->
                        airingEnabled = enabled
                        NotificationCenterStore.setAiringEnabled(context, enabled)
                        if (!enabled) AiringReminderScheduler.cancelAll(context)
                        Toast.makeText(context, if (enabled) "Airing reminders enabled" else "Airing reminders paused", Toast.LENGTH_SHORT).show()
                    }
                )
            }
            Text("REMIND ME BEFORE AIRING", color = SettingsAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                listOf(5, 15, 30, 60).forEach { minutes ->
                    FilterChip(
                        selected = leadMinutes == minutes,
                        onClick = {
                            leadMinutes = minutes
                            NotificationCenterStore.setLeadMinutes(context, minutes)
                        },
                        label = { Text("${minutes}m", fontSize = 11.sp) },
                        enabled = airingEnabled
                    )
                }
            }
            SettingsAction(
                icon = Icons.Outlined.DeleteSweep,
                title = "Clear notification history",
                subtitle = "$notificationHistoryCount saved notification records. This does not change scheduled reminders."
            ) {
                showClearHistoryDialog = true
            }
        }

        SettingsGroup(title = "ANDROID CONTROLS") {
            SettingsAction(
                icon = Icons.Outlined.Language,
                title = "App language",
                subtitle = "Open Android's per-app language settings when supported."
            ) {
                if (Build.VERSION.SDK_INT >= 33) {
                    openSystemSettings(
                        Intent("android.settings.APP_LOCALE_SETTINGS").setData(Uri.parse("package:${context.packageName}")),
                        "Per-app language settings are unavailable"
                    )
                } else {
                    Toast.makeText(context, "Per-app language settings require Android 13 or newer", Toast.LENGTH_SHORT).show()
                }
            }
            SettingsAction(
                icon = Icons.Outlined.Notifications,
                title = "Notification settings",
                subtitle = "Control RykoCollection notification permissions and alerts in Android."
            ) {
                openSystemSettings(
                    Intent(AndroidSettings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(AndroidSettings.EXTRA_APP_PACKAGE, context.packageName),
                    "Notification settings are unavailable on this device"
                )
            }
            SettingsAction(
                icon = Icons.Outlined.Settings,
                title = "App permissions & storage",
                subtitle = "Open Android's app info page to manage permissions and storage."
            ) {
                openSystemSettings(
                    Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")),
                    "Android app settings could not be opened"
                )
            }
        }

        SettingsGroup(title = "ABOUT") {
            Text("RykoCollection", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Text("Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", color = SettingsMuted, fontSize = 11.sp)
            Text("Cache clearing never removes your saved anime/manga library or pending sync operations.", color = SettingsMuted, fontSize = 10.sp, lineHeight = 15.sp)
        }
    }
}

@Composable
private fun SettingsGroup(title: String, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().rykoGlass(20.dp, Color(0xFF17191F), 0.34f).padding(15.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(title, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.2.sp)
        content()
    }
}

@Composable
private fun SettingsAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth()
            .background(Color.White.copy(alpha = if (enabled) 0.035f else 0.015f), RoundedCornerShape(14.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(11.dp)
    ) {
        Icon(icon, contentDescription = null, tint = SettingsAccent, modifier = Modifier.size(21.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = SettingsMuted, fontSize = 10.sp, lineHeight = 14.sp)
        }
        Text("›", color = SettingsAccent, fontSize = 21.sp, fontWeight = FontWeight.Light)
    }
}
