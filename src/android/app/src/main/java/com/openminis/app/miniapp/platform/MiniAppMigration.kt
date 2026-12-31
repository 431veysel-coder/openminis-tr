package com.openminis.app.miniapp.platform

import android.content.Context
import com.openminis.app.miniapp.MiniAppStorage
import org.json.JSONObject
import java.io.File

/**
 * [T-miniapp-v2-migration] Depolama şeması göçü (v1 → v2) — idempotent.
 *
 * v2 düzeni aynı kök klasörde ek alt klasörler açar:
 *
 *   files/miniapps/web/<id>/
 *     manifest.json        (kayıt defterindeki manifestin kopyası)
 *     main.js / index.html (uygulama girişi)
 *     assets/ data/ config/ versions/ logs/
 *
 * - `schema.json` (`files/miniapp_platform/schema.json`) sürüm işareti tutar.
 * - Veri (`data/`), ayarlar (`config/`) ve sürümler (`versions/`) **taşınmaz**,
 *   yalnız eksik klasörler ve manifest kopyası tamamlanır.
 * - v1 (`MiniAppStore`) kayıtları platforma **kopyalanmaz** (karar: v1 kaydı
 *   `FeatureRoutes` geri düşüşü olarak yaşamaya devam eder; kullanıcı isterse
 *   "v2'ye dönüştür" ile eklenir).
 *
 * Çağrı: `MiniAppPlatformBoot.ensure` içinden bir kez.
 */
object MiniAppMigration {
    /** 2 = v2 düzeni; 3 = [T-miniapp-04-kalan] kod `code/` altında. */
    const val SCHEMA = 3
    private const val DIR = "miniapp_platform"
    private const val FILE = "schema.json"

    private fun schemaFile(context: Context): File =
        File(File(context.applicationContext.filesDir, DIR).apply { mkdirs() }, FILE)

    fun schema(context: Context): Int =
        runCatching { JSONObject(schemaFile(context).readText()).optInt("schema", 1) }.getOrDefault(1)

    data class Report(
        val from: Int,
        val to: Int,
        val apps: Int = 0,
        val dirsCreated: Int = 0,
        val manifestsHealed: Int = 0,
        val changed: Boolean = false,
    )

    /** Şema ≥ [SCHEMA] ise hiçbir şey yapmaz. */
    fun migrateIfNeeded(context: Context): Report {
        val from = schema(context)
        if (from >= SCHEMA) return Report(from = from, to = from)

        MiniAppPlatformStore.ensureLoaded(context)
        var dirs = 0
        var healed = 0
        val apps = MiniAppPlatformStore.all(context)
        for (rec in apps) {
            val root = MiniAppStorage.ensure(context, rec.manifest.id)
            for (sub in listOf("assets", "data", "config", "versions", "logs")) {
                val d = File(root, sub)
                if (!d.isDirectory && d.mkdirs()) dirs++
            }
            val manifestFile = File(root, "manifest.json")
            if (!manifestFile.isFile) {
                runCatching { manifestFile.writeText(rec.manifest.toJson().toString()) }
                healed++
            }
            // [T-miniapp-04-kalan] şema 3: kökteki kod `code/` altına taşınır
            // (v1 okuma yolu `MiniAppStorage.read` geriye uyumlu kalır).
            dirs += MiniAppStorage.moveCodeToCodeDir(context, rec.manifest.id)
        }
        val out = JSONObject()
            .put("schema", SCHEMA)
            .put("migratedAt", System.currentTimeMillis())
            .put("from", from)
            .put("apps", apps.size)
        runCatching { schemaFile(context).writeText(out.toString()) }
        return Report(
            from = from, to = SCHEMA, apps = apps.size,
            dirsCreated = dirs, manifestsHealed = healed, changed = true,
        )
    }

    internal fun resetForTest(context: Context) {
        runCatching { schemaFile(context).delete() }
    }
}
