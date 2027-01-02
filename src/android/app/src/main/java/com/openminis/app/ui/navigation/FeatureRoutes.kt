package com.openminis.app.ui.navigation

import androidx.compose.runtime.Composable
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import com.openminis.app.data.repository.ProviderRepository
import com.openminis.app.navigation.Routes

/**
 * [T-feature-routes] Git panel + git chat, feature hub, design mode and the
 * mini app drawer/viewer destinations. Extracted from AppNavigation.kt so that
 * file stays inside its architecture line ceiling.
 */
fun NavGraphBuilder.featureRoutes(navController: NavController, providerRepository: ProviderRepository) {
    // [P2-git-panel] Session workspace Git panel: changes / commit with
    // AI-generated message / history / diff viewer.
    composable(
        Routes.GIT_PANEL,
        arguments = listOf(
            androidx.navigation.navArgument("sessionId") {
                type = androidx.navigation.NavType.StringType
            },
        ),
    ) { backStackEntry ->
        val gitSessionId = backStackEntry.arguments?.getString("sessionId")
            ?: return@composable
        com.openminis.app.ui.git.GitPanelRoute(
            sessionId = gitSessionId,
            providerRepository = providerRepository,
            onBack = { navController.safePopBackStack() },
            onOpenChat = {
                navController.safeNavigate("git_chat/" + android.net.Uri.encode(gitSessionId))
            },
        )
    }

    // [T-git-chat-panel] Git panelinin ayrı sohbet penceresi (kendi modeliyle).
    composable(
        Routes.GIT_CHAT,
        arguments = listOf(
            androidx.navigation.navArgument("sessionId") {
                type = androidx.navigation.NavType.StringType
            },
        ),
    ) { backStackEntry ->
        val chatSessionId = backStackEntry.arguments?.getString("sessionId") ?: return@composable
        com.openminis.app.ui.git.GitChatScreen(
            sessionId = chatSessionId,
            onBack = { navController.safePopBackStack() },
        )
    }

    // [T-feature-hub] Minis X Ultra Özellikler: tüm özellikler tek listede.
    composable(Routes.FEATURES) {
        com.openminis.app.ui.settings.FeatureHubScreen(
            onBack = { navController.safePopBackStack() },
            onOpenRoute = { route ->
                navController.safeNavigate(route)
            },
        )
    }

    // [T-design-mode] Düzenleme / tasarım modu.
    composable(Routes.DESIGN_MODE) {
        com.openminis.app.ui.settings.DesignModeScreen(
            onBack = { navController.safePopBackStack() },
        )
    }

    // [T-mini-apps] Mini Uygulamalar Çekmecesi.
    // [FIX-miniapp-single-entry] Çekmece ayrı bir ekran olarak kalmıyor: "Uygulamalar"
    // tek giriş (Hub = Kurulu / Üret / Ayarlar). Eski rota geldiğinde Hub içeriği açılır,
    // böylece kayıtlı kısayollar ve deeplinkler kırılmaz.
    composable(Routes.MINI_APPS) {
        com.openminis.app.ui.miniapp.MiniAppHubScreen(
            onBack = { navController.safePopBackStack() },
            onOpenApp = { id -> navController.safeNavigate(Routes.miniAppViewer(id)) },
            onOpenManager = { navController.safeNavigate(Routes.MINIAPP_MANAGER) },
            onOpenStore = { navController.safeNavigate(Routes.MINIAPP_STORE) },
            onOpenCreate = { navController.safeNavigate(Routes.MINIAPP_CREATE) },
            onOpenProduction = { navController.safeNavigate(Routes.MINIAPP_PRODUCTION) },
            onOpenPerms = { id -> navController.safeNavigate(Routes.miniAppPerms(id)) },
        )
    }

    // [T-miniapp-library] Mini uygulama görüntüleyici (web/HTML uygulama gibi).
    composable(
        Routes.MINI_APP_WEB,
        arguments = listOf(
            androidx.navigation.navArgument("appId") { type = androidx.navigation.NavType.StringType },
        ),
    ) { backStackEntry ->
        val viewerId = backStackEntry.arguments?.getString("appId") ?: return@composable
        val decodedId = android.net.Uri.decode(viewerId)
        val appCtx = androidx.compose.ui.platform.LocalContext.current
        val legacy = com.openminis.app.miniapp.MiniAppStore.find(appCtx, decodedId)
        val platformRec = com.openminis.app.miniapp.platform.MiniAppPlatformStore.get(appCtx, decodedId)
        // [T-miniapp-v2-priority] A legacy (v1) record with the same id used
        // to win over the v2 platform record, so a released platform app with
        // a colliding id silently opened the old viewer. The platform record
        // is now authoritative; `legacy` is only the fallback when no v2
        // record exists.
        when {
            platformRec?.manifest?.ui == com.openminis.app.miniapp.platform.MiniAppManifest.UI_LAYOUT ->
                com.openminis.app.ui.miniapp.MiniAppLayoutScreen(
                    appId = decodedId,
                    onBack = { navController.safePopBackStack() },
                )
            platformRec != null -> com.openminis.app.ui.miniapp.MiniAppWebRuntimeScreen(
                appId = decodedId,
                onBack = { navController.safePopBackStack() },
            )
            legacy != null -> com.openminis.app.ui.miniapp.MiniAppViewerScreen(
                appId = decodedId,
                onBack = { navController.safePopBackStack() },
            )
            else -> com.openminis.app.ui.miniapp.MiniAppViewerScreen(
                appId = decodedId,
                onBack = { navController.safePopBackStack() },
            )
        }
    }

    // [T-miniapp-platform] MiniApp günlük + çökme raporu ekranı.
    composable(
        Routes.MINIAPP_LOGS,
        arguments = listOf(
            androidx.navigation.navArgument("appId") { type = androidx.navigation.NavType.StringType },
        ),
    ) { backStackEntry ->
        val logsId = android.net.Uri.decode(backStackEntry.arguments?.getString("appId") ?: return@composable)
        com.openminis.app.ui.miniapp.MiniAppLogsScreen(
            appId = logsId,
            onBack = { navController.safePopBackStack() },
        )
    }

    // [T-miniapp-v2-detail] Uygulama detayı: sekmeler (Genel/Ayarlar/Sürümler/Günlük).
    composable(
        Routes.MINIAPP_DETAIL,
        arguments = listOf(
            androidx.navigation.navArgument("appId") { type = androidx.navigation.NavType.StringType },
        ),
    ) { backStackEntry ->
        val detailId = android.net.Uri.decode(backStackEntry.arguments?.getString("appId") ?: return@composable)
        com.openminis.app.ui.miniapp.MiniAppDetailScreen(
            appId = detailId,
            onBack = { navController.safePopBackStack() },
            onOpenApp = { id -> navController.safeNavigate(Routes.miniAppViewer(id)) },
            onOpenLogs = { id -> navController.safeNavigate(Routes.miniAppLogs(id)) },
            onOpenPerms = { id -> navController.safeNavigate(Routes.miniAppPerms(id)) },
        )
    }

    // [T-miniapp-platform] MiniApp yöneticisi, mağaza, izinler, layout çalıştırıcı.
    composable(Routes.MINIAPP_MANAGER) {
        com.openminis.app.ui.miniapp.MiniAppManagerScreen(
            onBack = { navController.safePopBackStack() },
            onOpenApp = { id -> navController.safeNavigate(Routes.miniAppViewer(id)) },
            onOpenLogs = { id -> navController.safeNavigate(Routes.miniAppLogs(id)) },
            onOpenDetail = { id -> navController.safeNavigate(Routes.miniAppDetail(id)) },
        )
    }
    composable(Routes.MINIAPP_STORE) {
        com.openminis.app.ui.miniapp.MiniAppStoreScreen(
            onBack = { navController.safePopBackStack() },
            onOpenApp = { id -> navController.safeNavigate(Routes.miniAppViewer(id)) },
        )
    }
    composable(
        Routes.MINIAPP_PERMS,
        arguments = listOf(
            androidx.navigation.navArgument("appId") { type = androidx.navigation.NavType.StringType },
        ),
    ) { backStackEntry ->
        val permId = android.net.Uri.decode(backStackEntry.arguments?.getString("appId") ?: return@composable)
        com.openminis.app.ui.miniapp.MiniAppPermissionScreen(
            appId = permId,
            onBack = { navController.safePopBackStack() },
        )
    }
    composable(
        Routes.MINIAPP_LAYOUT,
        arguments = listOf(
            androidx.navigation.navArgument("appId") { type = androidx.navigation.NavType.StringType },
        ),
    ) { backStackEntry ->
        val layoutId = android.net.Uri.decode(backStackEntry.arguments?.getString("appId") ?: return@composable)
        com.openminis.app.ui.miniapp.MiniAppLayoutScreen(
            appId = layoutId,
            onBack = { navController.safePopBackStack() },
        )
    }

    // [T-miniapp-platform] Uygulamalarım merkezi (sohbet üst çubuğu + minis://apps).
    composable(Routes.MINIAPP_HUB) {
        com.openminis.app.ui.miniapp.MiniAppHubScreen(
            onBack = { navController.safePopBackStack() },
            onOpenApp = { id -> navController.safeNavigate(Routes.miniAppViewer(id)) },
            onOpenManager = { navController.safeNavigate(Routes.MINIAPP_MANAGER) },
            onOpenStore = { navController.safeNavigate(Routes.MINIAPP_STORE) },
            onOpenCreate = { navController.safeNavigate(Routes.MINIAPP_CREATE) },
            onOpenProduction = { navController.safeNavigate(Routes.MINIAPP_PRODUCTION) },
            onOpenPerms = { id -> navController.safeNavigate(Routes.miniAppPerms(id)) },
        )
    }
    composable(Routes.MINIAPP_CREATE) {
        com.openminis.app.ui.miniapp.MiniAppCreateScreen(
            onBack = { navController.safePopBackStack() },
            onOpenApp = { id -> navController.safeNavigate(Routes.miniAppViewer(id)) },
        )
    }
    composable(Routes.MINIAPP_PRODUCTION) {
        com.openminis.app.ui.miniapp.MiniAppProductionScreen(
            onBack = { navController.safePopBackStack() },
            onRunCommand = { cmd -> navController.safeNavigate(Routes.terminal(initCommand = cmd)) },
            onOpenApp = { id -> navController.safeNavigate(Routes.miniAppViewer(id)) },
        )
    }
    // [T-miniapp-platform] Mobil masaüstü (hibrit) — sohbet üst çubuğu + minis://desktop.
    composable(Routes.DESKTOP) {
        com.openminis.app.ui.desktop.DesktopScreen(
            onBack = { navController.safePopBackStack() },
            onOpenChat = { navController.safeNavigate(Routes.chat("__new__" + java.util.UUID.randomUUID())) },
            onOpenApps = { navController.safeNavigate(Routes.MINIAPP_HUB) },
            onOpenTerminal = { navController.safeNavigate(Routes.terminal()) },
            onOpenProduction = { navController.safeNavigate(Routes.MINIAPP_PRODUCTION) },
            onOpenApp = { id -> navController.safeNavigate(Routes.miniAppViewer(id)) },
            onRunCommand = { cmd -> navController.safeNavigate(Routes.terminal(initCommand = cmd)) },
        )
    }

    // [T-tmux-lanes-screen] tmux benzeri terminal lane'leri ekranı.
    composable(
        Routes.TERMINAL_LANES_SESSION,
        arguments = listOf(
            androidx.navigation.navArgument("sessionId") {
                type = androidx.navigation.NavType.StringType
                nullable = true
                defaultValue = null
            },
        ),
    ) { backStackEntry ->
        com.openminis.app.ui.sandbox.TerminalLanesScreen(
            sessionId = backStackEntry.arguments?.getString("sessionId"),
            onBack = { navController.safePopBackStack() },
        )
    }
}
