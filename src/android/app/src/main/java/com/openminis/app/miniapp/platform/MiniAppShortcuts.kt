package com.openminis.app.miniapp.platform

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.openminis.app.MainActivity
import com.openminis.app.R

/**
 * [T-miniapp-platform] Ana ekran kısayolu: MiniApp veya Linux uygulaması için
 * `ShortcutManagerCompat.requestPinShortcut` ile launcher'a ikon gönderir.
 *
 * Intent `minis://miniapp/<id>` (DeepLinkHandler → MiniApp görüntüleyici) ya da
 * `minis://linuxapp/<id>` (terminalde çalıştır) hedefine gider.
 */
object MiniAppShortcuts {
    private const val SHORTCUT_PREFIX = "miniapp_"
    private const val LINUX_PREFIX = "linuxapp_"

    fun isSupported(context: Context): Boolean =
        ShortcutManagerCompat.isRequestPinShortcutSupported(context)

    /** MiniApp için kısayol sabitle. */
    fun pinMiniApp(context: Context, appId: String, title: String): Boolean {
        val link = "minis://miniapp/" + Uri.encode(appId)
        return pin(context, SHORTCUT_PREFIX + appId, title, link)
    }

    /** Linux uygulaması için kısayol sabitle. */
    fun pinLinuxApp(context: Context, app: MiniAppProduction.LinuxApp): Boolean {
        val link = "minis://linuxapp/" + Uri.encode(app.id)
        return pin(context, LINUX_PREFIX + app.id, app.name, link)
    }

    private fun pin(context: Context, shortcutId: String, title: String, link: String): Boolean {
        if (!isSupported(context)) return false
        val launch = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = Uri.parse(link)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val icon = IconCompat.createWithResource(context, R.mipmap.ic_launcher)
        val info = ShortcutInfoCompat.Builder(context, shortcutId)
            .setShortLabel(title.take(20))
            .setLongLabel(title.take(40))
            .setIcon(icon)
            .setIntent(launch)
            .build()
        return runCatching { ShortcutManagerCompat.requestPinShortcut(context, info, null) }.getOrDefault(false)
    }
}
