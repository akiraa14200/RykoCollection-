package com.rykocollection.app.ui

import com.rykocollection.app.ui.theme.RykoBrand

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.rykocollection.app.data.AiringReminderScheduler
import com.rykocollection.app.data.NotificationCenterStore
import com.rykocollection.app.data.RykoNotificationRecord
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun NotificationCenterPage(onOpenAnime: (Int) -> Unit) {
    val context = LocalContext.current
    var records by remember { mutableStateOf(NotificationCenterStore.all(context)) }
    var airingEnabled by remember { mutableStateOf(NotificationCenterStore.airingEnabled(context)) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        airingEnabled = granted
        NotificationCenterStore.setAiringEnabled(context, granted)
        if (!granted) AiringReminderScheduler.cancelAll(context)
    }
    var leadMinutes by remember { mutableStateOf(NotificationCenterStore.leadMinutes(context)) }
    val upcomingCount = AiringReminderScheduler.scheduledKeys(context).size
    val unreadCount = records.count { !it.isRead }

    Column(
        Modifier.fillMaxSize().background(RykoBrand.BackgroundBrush).padding(horizontal = 18.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("YOUR UPDATES", color = RykoBrand.Primary, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
            Text("Notifications", color = RykoBrand.TextPrimary, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold)
            Text("$unreadCount unread · $upcomingCount scheduled reminders", color = RykoBrand.TextSecondary, fontSize = 12.sp)
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = RykoBrand.Surface, contentColor = RykoBrand.TextPrimary)
        ) {
            Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("Episode reminders", color = RykoBrand.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text("Get an alert before an episode airs", color = RykoBrand.TextSecondary, fontSize = 12.sp)
                    }
                    Switch(
                        checked = airingEnabled,
                        onCheckedChange = { enabled ->
                            if (!enabled) {
                                airingEnabled = false
                                NotificationCenterStore.setAiringEnabled(context, false)
                                AiringReminderScheduler.cancelAll(context)
                            } else if (Build.VERSION.SDK_INT >= 33 &&
                                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                            ) {
                                permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                airingEnabled = true
                                NotificationCenterStore.setAiringEnabled(context, true)
                            }
                        }
                    )
                }
                Text("REMIND ME BEFORE", color = RykoBrand.Primary, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    listOf(5, 15, 30, 60).forEach { minutes ->
                        FilterChip(
                            selected = leadMinutes == minutes,
                            onClick = {
                                leadMinutes = minutes
                                NotificationCenterStore.setLeadMinutes(context, minutes)
                            },
                            label = { Text("$minutes min", fontSize = 12.sp) }
                        )
                    }
                }
                Text("The selected time applies to reminders you schedule from now on.", color = RykoBrand.TextSecondary, fontSize = 12.sp)
            }
        }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Recent activity", color = RykoBrand.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            TextButton(onClick = {
                NotificationCenterStore.markAllRead(context)
                records = NotificationCenterStore.all(context)
            }, enabled = unreadCount > 0) { Text("Mark all read", color = RykoBrand.Primary, fontSize = 12.sp) }
            TextButton(onClick = {
                NotificationCenterStore.clear(context)
                records = emptyList()
            }, enabled = records.isNotEmpty()) { Text("Clear", color = RykoBrand.TextSecondary, fontSize = 12.sp) }
        }

        if (records.isEmpty()) {
            Column(
                Modifier.fillMaxWidth().weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(Icons.Default.Notifications, contentDescription = null, tint = RykoBrand.Primary, modifier = Modifier.size(42.dp))
                Spacer(Modifier.size(10.dp))
                Text("You're all caught up", color = RykoBrand.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text("New airing reminders will appear here.", color = RykoBrand.TextSecondary, fontSize = 12.sp)
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                items(records, key = { it.id }) { record ->
                    NotificationRecordCard(
                        record = record,
                        onOpen = {
                            NotificationCenterStore.markRead(context, record.id)
                            records = NotificationCenterStore.all(context)
                            if (record.mediaId > 0) onOpenAnime(record.mediaId)
                        },
                        onDelete = {
                            NotificationCenterStore.delete(context, record.id)
                            records = NotificationCenterStore.all(context)
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun NotificationRecordCard(
    record: RykoNotificationRecord,
    onOpen: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = if (record.isRead) RykoBrand.Background else RykoBrand.SurfaceRaised)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                if (record.isRead) Icons.Default.Check else Icons.Default.Notifications,
                contentDescription = null,
                tint = RykoBrand.Primary,
                modifier = Modifier.size(21.dp)
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(record.title, color = RykoBrand.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Text(record.message, color = RykoBrand.TextSecondary, fontSize = 12.sp)
                Text(
                    SimpleDateFormat("MMM d · h:mm a", Locale.getDefault()).format(Date(record.createdAt)),
                    color = RykoBrand.TextTertiary, fontSize = 12.sp
                )
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Default.DeleteOutline, contentDescription = "Delete notification", tint = RykoBrand.TextSecondary)
            }
        }
    }
}
