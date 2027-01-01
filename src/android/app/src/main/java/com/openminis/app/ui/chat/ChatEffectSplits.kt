package com.openminis.app.ui.chat

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect

/**
 * [T-chat-screensplit-effects] LaunchedEffect blocks lifted verbatim out of
 * ChatScreen.kt (sohbet-penceresi-atolye, Faz 1.4, step 3). Same package,
 * same semantics: only the captured values became parameters.
 */

/**
 * Pinned-shortcut deep link: minis://session/<id>/<resource-path> consumes
 * here on first composition iff this screen is showing the matching session;
 * opens the HTML in BrowserSheet. Pending state is left untouched when a
 * different chat is on screen so the right ChatScreen instance still
 * consumes it later.
 */
@Composable
internal fun PinnedHtmlPreviewEffect(sessionId: String, viewModel: ChatViewModel) {
    LaunchedEffect(sessionId) {
        val pending = com.openminis.app.deeplink.DeepLinkCoordinator
            .pendingHtmlPreview.value ?: return@LaunchedEffect
        if (pending.sessionId != sessionId) return@LaunchedEffect
        com.openminis.app.deeplink.DeepLinkCoordinator.consumePendingHtmlPreview()
        val absPath = "/var/minis" + pending.resourcePath
        val file = java.io.File(absPath)
        if (!file.exists()) {
            com.openminis.app.logging.AppLogger.warning(
                "ChatScreen", "pinned HTML preview path missing: $absPath")
            return@LaunchedEffect
        }
        viewModel.openBrowserSheetForUrl("file://${file.absolutePath}")
    }
}

/**
 * App-icon quick action: when the user launched via
 * `minis://action/camera_chat`, auto-open the camera on first compose.
 * Consumed exactly once so re-entering the chat later does NOT re-trigger.
 */
@Composable
internal fun OpenCameraDeepLinkEffect(
    sessionId: String,
    context: Context,
    launchCamera: () -> Unit,
    requestCameraPermission: () -> Unit,
) {
    LaunchedEffect(sessionId) {
        val pending = com.openminis.app.deeplink.DeepLinkCoordinator
            .pendingChatAction.value
        if (pending == com.openminis.app.deeplink.DeepLinkCoordinator
                .ChatAction.OPEN_CAMERA
        ) {
            com.openminis.app.deeplink.DeepLinkCoordinator
                .consumePendingChatAction()
            val granted = androidx.core.content.ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.CAMERA,
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            if (granted) launchCamera()
            else requestCameraPermission()
        }
    }
}

/**
 * Drives the runtime-permission dialog requested by the offload layer
 * (`OffloadPermissionManager.pendingAndroidPermission`).
 *
 * Note: some Android versions report the permissions as denied even after
 * a dialog. Re-query the live permission state via checkSelfPermission to
 * decide success — this is what actually matters to the caller.
 */
@Composable
internal fun AndroidPermissionRequestEffect(
    pending: com.openminis.app.offload.OffloadPermissionManager.AndroidPermissionRequest?,
    context: Context,
    currentPermissionsRef: androidx.compose.runtime.MutableState<Array<String>>,
    launch: (Array<String>) -> Unit,
) {
    LaunchedEffect(pending) {
        val req = pending ?: return@LaunchedEffect
        val perms = req.permissions.toTypedArray()
        // Short-circuit when everything's already granted — some OEM builds
        // launch a no-op dialog that still flashes on screen otherwise.
        val alreadyGranted = perms.isNotEmpty() && perms.any { p ->
            androidx.core.content.ContextCompat.checkSelfPermission(context, p) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
        }
        if (alreadyGranted) {
            com.openminis.app.offload.OffloadPermissionManager.respondToAndroidPermission(true)
            return@LaunchedEffect
        }
        currentPermissionsRef.value = perms
        launch(perms)
    }
}
