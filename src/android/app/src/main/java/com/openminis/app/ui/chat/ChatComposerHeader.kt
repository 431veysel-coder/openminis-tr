package com.openminis.app.ui.chat

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import com.openminis.app.R
import com.openminis.app.ui.canvas.CanvasLaunchBus
import com.openminis.app.ui.theme.m3Icon
import kotlinx.coroutines.launch

/**
 * Composer-side header cluster: the plan/goal card, its management sheet,
 * and the live supervisor-worker phase bar. Extracted from ChatScreen
 * (T-supervisor-status-bar) so the screen file keeps shrinking; the
 * cluster renders in this exact order directly above the composer.
 *
 * [sessionId] gates the supervisor bar to the foregrounded conversation —
 * a live session never follows the user into another chat.
 */
@Composable
internal fun ChatComposerHeader(
    viewModel: ChatViewModel,
    sessionId: String,
) {
    PlanGoalCard(viewModel)
    GoalSheet(viewModel)
    // [T-supervisor-status-bar] Live supervisor-worker phase bar.
    // Render-side sessionId gating lives inside the bar; the halt button
    // routes to the runner's user-halt path.
    SupervisorStatusBar(
        sessionId = sessionId,
        onHalt = { viewModel.haltSupervisorSession() },
        onResume = { viewModel.viewModelScope.launch { viewModel.resumeSupervisorSession() } },
        onDiscard = { viewModel.viewModelScope.launch { viewModel.discardSupervisorRecovery() } },
    )
    // [T-live-canvas] Canlı Tuval girişi: sohbetin composer'ı üstündeki küçük
    // satır. ChatScreen (satır tavanlı) değiştirilmeden açılır; ekranı
    // ChatSheetsHost içindeki CanvasHost gösterir.
    Row(
        modifier = Modifier.padding(start = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(
            onClick = { CanvasLaunchBus.open(sessionId) },
            shape = RoundedCornerShape(12.dp),
        ) {
            Icon(
                m3Icon(Icons.Default.Brush),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = stringResource(R.string.canvas_open),
                modifier = Modifier.padding(start = 6.dp),
            )
        }
    }
}
