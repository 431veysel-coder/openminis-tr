package com.openminis.app.admin

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.openminis.app.logging.AppLogger
import com.openminis.app.offload.ShizukuManager

/**
 * [T-privilege-automation] Yeniden başlatma sonrası izinleri geri uygular.
 *
 * BOOT_COMPLETED gelince (kullanıcı oturum açtıktan sonra — ACTION_BOOT_COMPLETED
 * manifest'te kayıtlı) `security.privilegeAutomation` açıksa manifest'te
 * tanımlı runtime izinlerini `pm grant` ile yeniden verir (Shizuku, uid 2000).
 * Hiçbir veriyi silmez; izin zaten verilmişse `pm grant` sessiz geçer.
 *
 * Ayarlar: `minis-config set security.privilegeAutomation false` ile kapatılabilir.
 * Guest tarafındaki `minis-privilege boot` komutu aynı işi yapar (daha geniş izin
 * listesi ile); bu alıcı cihaz açılır açılmaz çalışan en yalın yoldur.
 */
class PrivilegeBootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) return
        val prefs = context.getSharedPreferences("minis_settings", Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_AUTOMATION, true)) {
            AppLogger.info(TAG, "privilege automation is off; skipping re-grant")
            return
        }
        if (!ShizukuManager.isReady()) {
            AppLogger.info(TAG, "Shizuku not ready after boot; skipping re-grant")
            return
        }
        val pkg = context.packageName
        var ok = 0
        for (perm in PERMISSIONS) {
            val r = ShizukuManager.runProcess(arrayOf("pm", "grant", pkg, perm), timeoutMs = 10_000L)
            if (r.exitCode == 0) ok++
        }
        AppLogger.info(TAG, "re-granted $ok/${PERMISSIONS.size} permissions after boot")
    }

    companion object {
        const val TAG = "PrivilegeBoot"
        /** Prefs key mirrored by the config field `security.privilegeAutomation`. */
        const val KEY_AUTOMATION = "privilege_automation_enabled"

        /**
         * Manifest'te tanımlı runtime izinleri (bkz. AndroidManifest.xml).
         * `pm grant` izin manifest'te yoksa etkisizdir; liste bilerek kısa ve sabittir.
         */
        val PERMISSIONS = listOf(
            "android.permission.RECEIVE_SMS",
            "android.permission.READ_CALL_LOG",
            "android.permission.READ_MEDIA_VIDEO",
            "android.permission.READ_MEDIA_AUDIO",
            "android.permission.ACCESS_BACKGROUND_LOCATION",
            "android.permission.ACTIVITY_RECOGNITION",
            "android.permission.BODY_SENSORS",
            "android.permission.READ_PHONE_STATE",
            "android.permission.NEARBY_WIFI_DEVICES",
            "android.permission.VIBRATE",
            "android.permission.POST_NOTIFICATIONS",
            "android.permission.ACCESS_FINE_LOCATION",
            "android.permission.ACCESS_COARSE_LOCATION",
            "android.permission.CAMERA",
            "android.permission.RECORD_AUDIO",
            "android.permission.READ_CONTACTS",
            "android.permission.WRITE_CONTACTS",
            "android.permission.READ_CALENDAR",
            "android.permission.WRITE_CALENDAR",
        )
    }
}
