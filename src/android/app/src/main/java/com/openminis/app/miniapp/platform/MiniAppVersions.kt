package com.openminis.app.miniapp.platform

import android.content.Context
import com.openminis.app.miniapp.MiniAppStorage
import org.json.JSONObject
import java.io.File

/**
 * [T-miniapp-v2-versions] Sürüm anlık görüntüsü (snapshot) + geri dönüş.
 *
 * v2 sözleşmesi (`atolye/01-plani/02-yasam-dongusu.md` §3):
 *  - her güncellemeden ÖNCE mevcut kod `apps/<id>/versions/<versionCode>/` altına kopyalanır
 *    (veri `data/` ve ayarlar `config/` kopyalanmaz — güncelleme kullanıcı verisini bozmaz);
 *  - en fazla [MiniAppLimits.SNAPSHOTS] snapshot tutulur (en eskisi silinir);
 *  - `rollback` son snapshot'ı geri yükler ve manifesti yeniden okur.
 *
 * Klasör düzeni: `versions/<versionCode>/{manifest.json, code/…, assets/…, _snapshot.json}`.
 */
object MiniAppVersions {
    private const val DIR = "versions"
    private const val META = "_snapshot.json"
    private val SKIP: Set<String> = setOf("data", "versions", "config", "logs", "_snapshot.json")

    data class Snapshot(val versionCode: Int, val version: String, val atMs: Long)

    private fun dir(context: Context, appId: String): File =
        File(MiniAppStorage.ensure(context, appId), DIR)

    /** Mevcut kod + manifesti snapshot olarak saklar. */
    fun snapshot(context: Context, appId: String, manifest: MiniAppManifest): Boolean = runCatching {
        val root = MiniAppStorage.ensure(context, appId)
        val dest = File(dir(context, appId), manifest.versionCode.toString())
        if (dest.exists()) dest.deleteRecursively()
        dest.mkdirs()
        root.listFiles()?.forEach { f ->
            if (f.name in SKIP) return@forEach
            if (f.isDirectory) f.copyRecursively(File(dest, f.name), overwrite = true)
            else f.copyTo(File(dest, f.name), overwrite = true)
        }
        val meta = JSONObject()
            .put("versionCode", manifest.versionCode)
            .put("version", manifest.version)
            .put("atMs", System.currentTimeMillis())
        File(dest, META).writeText(meta.toString())
        prune(context, appId)
        true
    }.getOrDefault(false)

    fun list(context: Context, appId: String): List<Snapshot> {
        val d = dir(context, appId)
        if (!d.isDirectory) return emptyList()
        return d.listFiles()
            ?.filter { it.isDirectory }
            ?.mapNotNull { f ->
                val meta = runCatching { JSONObject(File(f, META).readText()) }.getOrNull()
                val code = meta?.optInt("versionCode", -1)?.takeIf { it >= 0 }
                    ?: f.name.toIntOrNull()
                    ?: return@mapNotNull null
                Snapshot(
                    versionCode = code,
                    version = meta?.optString("version", "") ?: "",
                    atMs = meta?.optLong("atMs", 0L) ?: 0L,
                )
            }
            ?.sortedBy { it.versionCode }
            ?: emptyList()
    }

    /** En yüksek versionCode'lu snapshot (opsiyonel: verilen sürümün altındakiler). */
    fun latest(context: Context, appId: String, belowVersionCode: Int? = null): Snapshot? =
        list(context, appId)
            .filter { belowVersionCode == null || it.versionCode < belowVersionCode }
            .maxByOrNull { it.versionCode }

    /**
     * [versionCode] snapshot'ını geri yükler; geri yüklenen manifesti döner.
     * `data/` ve `config/` dokunulmaz.
     */
    fun restore(context: Context, appId: String, versionCode: Int): MiniAppManifest? = runCatching {
        val root = MiniAppStorage.ensure(context, appId)
        val src = File(dir(context, appId), versionCode.toString())
        if (!src.isDirectory) return null
        // kodu temizle (veri/ayar hariç), sonra snapshot'ı kopyala
        root.listFiles()?.forEach { f ->
            if (f.name in SKIP) return@forEach
            if (f.isDirectory) f.deleteRecursively() else f.delete()
        }
        src.listFiles()?.forEach { f ->
            if (f.name == META) return@forEach
            if (f.isDirectory) f.copyRecursively(File(root, f.name), overwrite = true)
            else f.copyTo(File(root, f.name), overwrite = true)
        }
        val text = File(root, "manifest.json").takeIf { it.isFile }?.readText()
        if (text == null) null else MiniAppManifest.parse(text)
    }.getOrNull()

    /** En fazla [MiniAppLimits.SNAPSHOTS] snapshot bırak (en eskiler silinir). */
    fun prune(context: Context, appId: String) {
        val all = list(context, appId)
        if (all.size <= MiniAppLimits.SNAPSHOTS) return
        all.sortedBy { it.versionCode }
            .dropLast(MiniAppLimits.SNAPSHOTS)
            .forEach { runCatching { File(dir(context, appId), it.versionCode.toString()).deleteRecursively() } }
    }

    internal fun resetForTest(context: Context, appId: String) {
        runCatching { File(MiniAppStorage.appDir(context, appId), DIR).deleteRecursively() }
    }
}
