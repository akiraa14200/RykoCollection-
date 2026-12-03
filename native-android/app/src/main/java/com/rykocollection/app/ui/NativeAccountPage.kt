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

private val AccountMuted = Color(0xFFAAA8B5)

@Composable
fun NativeAccountPage() {
    Column(
        Modifier.fillMaxSize().background(Color(0xFF08080C))
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Column(
            Modifier.fillMaxWidth().rykoGlass(22.dp, Color(0xC51B1925), 0.38f).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Text("YOUR ACCOUNT", color = Color(0xFFA99BFF), fontSize = 10.sp, fontWeight = FontWeight.Bold)
            Text("Connected services", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
            Text(
                "Ryko account sign-in, registration, profile editing and Supabase admin login have been removed. You can connect AniList below.",
                color = AccountMuted, fontSize = 11.sp, lineHeight = 16.sp
            )
        }
        AniListAccountSection()
    }
}
