package com.openminis.app.uipatch

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * [T-runtime-ui-patch] [T-ui-patch-icon-catalog] Derlemesiz arayüz yaması
 * için ikon kataloğu.
 *
 * Önceden 11 simge vardı (`spark, bolt, star, ...`). Kullanıcı "ekrana şu
 * simgeyi koy" dediğinde seçenek kısıtlıydı. Artık 40+ Material simgesi
 * isimle seçilebilir; `minis ui icon <ad>` ve `ui_patch` aracı aynı listeyi
 * kullanır. Bilinmeyen ad → `AutoAwesome` (güvenli varsayılan).
 */
object UiPatchIcons {
    /** isim → simge. İsimler `UiPatch.ICONS` ile aynıdır. */
    val MAP: Map<String, ImageVector> = linkedMapOf(
        "spark" to Icons.Filled.AutoAwesome,
        "bolt" to Icons.Filled.Bolt,
        "star" to Icons.Filled.Star,
        "code" to Icons.Filled.Code,
        "bug" to Icons.Filled.BugReport,
        "play" to Icons.Filled.PlayArrow,
        "flag" to Icons.Filled.Flag,
        "light" to Icons.Filled.Lightbulb,
        "book" to Icons.AutoMirrored.Filled.MenuBook,
        "chat" to Icons.Filled.Chat,
        "check" to Icons.Filled.Check,
        "close" to Icons.Filled.Close,
        "delete" to Icons.Filled.Delete,
        "edit" to Icons.Filled.Edit,
        "search" to Icons.Filled.Search,
        "settings" to Icons.Filled.Settings,
        "build" to Icons.Filled.Build,
        "widgets" to Icons.Filled.Widgets,
        "extension" to Icons.Filled.Extension,
        "folder" to Icons.Filled.Folder,
        "home" to Icons.Filled.Home,
        "info" to Icons.Filled.Info,
        "warning" to Icons.Filled.Warning,
        "lock" to Icons.Filled.Lock,
        "person" to Icons.Filled.Person,
        "palette" to Icons.Filled.Palette,
        "camera" to Icons.Filled.CameraAlt,
        "photo" to Icons.Filled.PhotoLibrary,
        "share" to Icons.Filled.Share,
        "upload" to Icons.Filled.Upload,
        "refresh" to Icons.Filled.Refresh,
        "timer" to Icons.Filled.Timer,
        "mic" to Icons.Filled.Mic,
        "terminal" to Icons.Filled.Terminal,
        "storage" to Icons.Filled.Storage,
        "party" to Icons.Filled.Favorite,
        "more" to Icons.Filled.MoreHoriz,
        "school" to Icons.Filled.School,
        "bell" to Icons.Filled.Notifications,
        "eye" to Icons.Filled.Visibility,
        "doc" to Icons.Filled.Description,
    )

    val NAMES: List<String> = MAP.keys.toList()

    fun forKey(key: String): ImageVector = MAP[key] ?: Icons.Filled.AutoAwesome
}
