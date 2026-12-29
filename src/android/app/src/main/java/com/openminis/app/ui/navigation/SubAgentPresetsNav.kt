package com.openminis.app.ui.navigation

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.openminis.app.navigation.Routes
import com.openminis.app.ui.settings.MultiAgentSettingsScreen
import com.openminis.app.ui.settings.SubAgentPresetsScreen

/**
 * Çoklu ajan ayarları ve alt ajan ön ayarları ekranlarının navigasyon girişi.
 * AppNavigation'ın satır tavanını aşmaması için ayrı dosyada tutulur.
 */
internal fun NavGraphBuilder.multiAgentEntries(navController: NavHostController) {
    composable(Routes.MULTI_AGENT) {
        MultiAgentSettingsScreen(
            onBack = { navController.safePopBackStack() },
            onOpenToolLimits = { navController.safeNavigate(Routes.TOOL_LIMITS) },
            onOpenSubAgentPresets = { navController.safeNavigate(Routes.SUBAGENT_PRESETS) },
            onOpenFleet = { navController.safeNavigate(Routes.FLEET) },
        )
    }
    composable(Routes.SUBAGENT_PRESETS) {
        SubAgentPresetsScreen(
            onBack = { navController.safePopBackStack() },
        )
    }
    // [T-agent-fleet] Ekip Çalışma Alanı.
    composable(Routes.FLEET) {
        // [T-team-workspace-screen] Ayrı Fleet ekranı yerine Ekip Çalışma Alanı'nın
        // tam ekran hâli — sheet ile aynı gövde (tek kaynak, iki sunum).
        com.openminis.app.ui.chat.TeamWorkspaceScreen(
            sessionId = "",
            onBack = { navController.safePopBackStack() },
        )
    }
    // [T-profiles] Çoklu profil ekranı (SOUL + rol modelleri paketleri).
    composable(Routes.PROFILES) {
        com.openminis.app.ui.settings.ProfilesScreen(
            onBack = { navController.safePopBackStack() },
        )
    }
}
