package com.openminis.app.ui.chat

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.openminis.app.MainActivity
import com.openminis.app.R
import com.openminis.app.ui.theme.m3Icon

/**
 * [T-miniapp-platform] Sohbet ekranından "Uygulamalarım" ve "Masaüstü" girişleri.
 *
 * ChatTopBarSection'a bağımlılık eklemeden iki satırlık kanca: butonlar
 * `minis://apps` / `minis://desktop` derin bağlantısını MainActivity'ye
 * (singleTask → onNewIntent → DeepLinkHandler) gönderir; hedef ekranlar
 * `Routes.MINIAPP_HUB` ve `Routes.DESKTOP`.
 */
object ChatAppsLinks {
    const val APPS = "minis://apps"
    const val DESKTOP = "minis://desktop"

    /** MainActivity'yi minis:// bağlantısıyla öne getirir (onNewIntent → handleDeepLink). */
    fun open(context: Context, link: String) {
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(link)).apply {
                setClass(context, MainActivity::class.java)
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            context.startActivity(intent)
        }
    }
}

/** Geniş ekranlarda üst çubukta duran iki simge düğmesi. */
@Composable
internal fun ChatAppsQuickActions(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    Row(modifier) {
        IconButton(onClick = { ChatAppsLinks.open(context, ChatAppsLinks.APPS) }) {
            Icon(m3Icon(Icons.Filled.Apps), contentDescription = stringResource(R.string.chat_menu_apps))
        }
        IconButton(onClick = { ChatAppsLinks.open(context, ChatAppsLinks.DESKTOP) }) {
            Icon(m3Icon(Icons.Filled.DesktopWindows), contentDescription = stringResource(R.string.chat_menu_desktop))
        }
    }
}

/** Telefonlarda "..." menüsünün hızlı bölümündeki iki satır. */
@Composable
internal fun ChatAppsMenuItems(onDismiss: () -> Unit) {
    val context = LocalContext.current
    DropdownMenuItem(
        text = { Text(stringResource(R.string.chat_menu_apps)) },
        onClick = {
            onDismiss()
            ChatAppsLinks.open(context, ChatAppsLinks.APPS)
        },
        leadingIcon = { Icon(m3Icon(Icons.Filled.Apps), contentDescription = null) },
    )
    DropdownMenuItem(
        text = { Text(stringResource(R.string.chat_menu_desktop)) },
        onClick = {
            onDismiss()
            ChatAppsLinks.open(context, ChatAppsLinks.DESKTOP)
        },
        leadingIcon = { Icon(m3Icon(Icons.Filled.DesktopWindows), contentDescription = null) },
    )
}
