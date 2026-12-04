package com.rykocollection.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun NativeAccountPage(isActive: Boolean = true, onEntry: (Int, Boolean) -> Unit) {
    Column(
        Modifier.fillMaxSize().background(Color(0xFF10141D))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(
            Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text("YOUR SPACE", color = Color(0xFF9EB4E8), fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.6.sp)
            Text("My Collection.", color = Color.White, fontSize = 27.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.7).sp)
            Text("Your anime journey, all in one place.", color = Color(0xFFB4BDCC), fontSize = 11.sp)
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            AniListAccountDashboard(isActive = isActive, onEntry = onEntry)
        }
    }
}
