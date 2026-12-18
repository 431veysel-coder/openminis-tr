package com.openminis.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.dp
import com.openminis.app.ui.theme.ChatColors

/**
 * ChatScreen'den çıkarıldı (satır tavanı): mesajların Scaffold arka planına
 * yumuşak geçiş yapan üst gradyanı.
 */
@Composable
internal fun BoxScope.ChatTopFadeGradient() {
    Box(
        modifier = Modifier
            .align(Alignment.TopCenter)
            .fillMaxWidth()
            .height(6.dp)
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        ChatColors.background,
                        ChatColors.background.copy(alpha = 0f),
                    ),
                ),
            ),
    )
}
