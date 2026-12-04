package com.rykocollection.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rykocollection.app.data.CatalogueProvider
import com.rykocollection.app.data.CatalogueProviderStore

@Composable
fun CatalogueSettingsPage(onProviderChanged: (CatalogueProvider) -> Unit = {}) {
    val context = LocalContext.current
    var selected by remember {
        mutableStateOf(CatalogueProviderStore.get(context))
    }
    Column(
        Modifier.fillMaxSize().background(Color.Black).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("PREFERENCES", color = Color(0xFFA99BFF), fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
            Text("Settings", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold)
            Text("Choose the catalogue used for discovering anime and manga.", color = Color(0xFFAAA8B5), fontSize = 13.sp, lineHeight = 19.sp)
        }
        Column(
            Modifier.fillMaxWidth().rykoGlass(22.dp).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(13.dp)
        ) {
            Text("CATALOGUE PROVIDER", color = Color(0xFFA99BFF), fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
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
                        label = { Text(provider.label, fontSize = 12.sp) }
                    )
                }
            }
            Text(
                when (selected) {
                    CatalogueProvider.ANILIST -> "AniList is active. Your existing AniList library entries continue to use AniList IDs."
                    CatalogueProvider.JIKAN -> "Jikan is active. New searches and opened entries use MyAnimeList IDs."
                    CatalogueProvider.KITSU -> "Kitsu is active. New searches and opened entries use Kitsu IDs."
                },
                color = Color(0xFFAAA8B5), fontSize = 11.sp, lineHeight = 16.sp
            )
            Text("Saved entries keep the provider and ID they were originally saved with. Changing this setting does not convert or overwrite them.", color = Color(0xFFAAA8B5), fontSize = 11.sp, lineHeight = 16.sp)
        }
        Text("Other preferences remain unchanged.", color = Color(0xFF777681), fontSize = 10.sp)
    }
}
