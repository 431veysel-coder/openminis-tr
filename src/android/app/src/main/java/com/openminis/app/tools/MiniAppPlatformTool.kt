package com.openminis.app.tools

import android.content.Context
import com.openminis.app.data.model.AgentToolDefinition
import com.openminis.app.data.model.AgentToolParam
import com.openminis.app.miniapp.platform.MiniAppApiCatalog
import com.openminis.app.miniapp.platform.MiniAppBackgroundRuntime
import com.openminis.app.miniapp.platform.MiniAppBackgroundScheduler
import com.openminis.app.miniapp.platform.MiniAppAudit
import com.openminis.app.miniapp.platform.MiniAppEcosystem
import com.openminis.app.miniapp.platform.MiniAppCallGuard
import com.openminis.app.miniapp.platform.CallDecision
import com.openminis.app.miniapp.platform.MiniAppEventBus
import com.openminis.app.miniapp.platform.MiniAppLimits
import com.openminis.app.miniapp.platform.MiniAppSettings
import com.openminis.app.miniapp.platform.MiniAppVersions
import com.openminis.app.miniapp.platform.MiniAppManifest
import com.openminis.app.miniapp.platform.MiniAppPackage
import com.openminis.app.miniapp.platform.MiniAppPermissionStore
import com.openminis.app.miniapp.platform.MiniAppPlatformStore
import com.openminis.app.miniapp.platform.MiniAppProduction
import com.openminis.app.miniapp.platform.MiniAppRuntimeHost
import com.openminis.app.miniapp.platform.MiniAppSamples
import com.openminis.app.miniapp.platform.MiniAppTemplates
import com.openminis.app.miniapp.platform.MiniAppTestRunner
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * [T-miniapp-platform] `miniapp_platform` aracı — ajanın MiniApp platformuyla
 * konuşma yüzeyi.
 *
 * Eylemler: docs (otomatik API dokümanı), create (şablon), list, get, test,
 * export, install (dosya/manifest), uninstall, enable/disable/suspend,
 * permissions (list/grant/revoke), logs, stats, bus_poll, samples.
 * Ajan bir MiniApp yazarken manifest izinlerini açıkça belirtir; kurulumda
 * kullanıcı onayı istenir (izinler kullanıcı onaylamadan grant edilmezse
 * çağrılar reddedilir).
 */
object MiniAppPlatformTool {
    const val NAME = "miniapp_platform"

    /** [T-tool-actions-announced] Tek kaynak: description bu listeden üretilir. */
    val ACTIONS: List<String> = listOf("docs", "capabilities", "create", "list", "get", "test", "export", "install", "install_url", "uninstall", "enable", "disable", "suspend", "permissions", "configure", "logs", "stats", "bus_poll", "samples", "versions", "rollback", "ecosystem", "favorite", "production", "call", "export_data", "import_data", "run_background", "desktop", "open", "close", "minimize", "focus", "move")

    fun definition(): AgentToolDefinition = AgentToolDefinition(
        name = NAME,
        description = "No-build MiniApp platform: create/test/install/manage small apps (manifest + JS + JSON layout or HTML UI). "
            + "action=" + ACTIONS.joinToString(" | ") + ". "
            + "ecosystem = app-to-app contract summary (exports/contributes/missing); favorite toggles a hub star; "
            + "production/export_data/import_data/run_background manage builds and data; desktop open|close|minimize|focus|list|move manipulates the mobile desktop. "
            + "Manifest permissions are explicit; without user approval permission-guarded calls fail with a clear error.",
        parameters = mapOf(
            "tool_title" to AgentToolParam("string", "Kısa durum başlığı."),
            "action" to AgentToolParam("string", "docs, capabilities, create, list, get, test, export, install, uninstall, enable, disable, suspend, permissions, configure, versions, rollback, logs, stats, bus_poll, samples."),
            "id" to AgentToolParam("string", "MiniApp id'si."),
            "op" to AgentToolParam("string", "desktop: open|close|minimize|focus|list|move."),
            "kind" to AgentToolParam("string", "desktop open: miniapp|linux|terminal|chat|apps|production."),
            "target" to AgentToolParam("string", "desktop open: MiniApp/Linux id'si."),
            "title" to AgentToolParam("string", "desktop open: pencere başlığı."),
            "x" to AgentToolParam("number", "desktop move: normalize x (0..1)."),
            "y" to AgentToolParam("number", "desktop move: normalize y (0..1)."),
            "window_id" to AgentToolParam("string", "desktop: pencere kimliği (kind:target)."),
            "dx" to AgentToolParam("number", "desktop move: yatay kaydırma (normalize)."),
            "dy" to AgentToolParam("number", "desktop move: dikey kaydırma (normalize)."),
            "name" to AgentToolParam("string", "create: uygulama adı."),
            "desc" to AgentToolParam("string", "create: açıklama."),
            "template" to AgentToolParam("string", "create: 'layout' (JSON→Compose) veya 'web' (HTML). Varsayılan layout."),
            "permissions" to AgentToolParam("string", "create: virgülle ayrılmış izin anahtarları (ör. storage,ui.layout,net.http)."),
            "source" to AgentToolParam("string", "create/update: main.js içeriği (Opsiyonel; verilirse şablonun main.js'ini değiştirir)."),
            "html" to AgentToolParam("string", "create: web şablonu için index.html içeriği."),
            "path" to AgentToolParam("string", "install/export: .mpkg dosya yolu."),
            "url" to AgentToolParam("string", "install_url: https:// .mpkg adresi."),
            "perm" to AgentToolParam("string", "permissions: izin anahtarı."),
            "approve" to AgentToolParam("boolean", "permissions/grant veya install: izinleri kullanıcı adına onayla (yalnız kullanıcı istediyse true)."),
            "allow_unsigned" to AgentToolParam("boolean", "install: imzasız pakete izin ver (kullanıcı onayı)."),
            "bundle" to AgentToolParam("string", "import_data: dışa aktarılmış veri JSON'u (veya path kullanın)."),
            "minutes" to AgentToolParam("integer", "create: arka plan aralığı (dakika)."),
            "format" to AgentToolParam("string", "docs: markdown (varsayılan) | json."),
            "key" to AgentToolParam("string", "configure: ayar anahtarı (boşsa etkin şema döner)."),
            "value" to AgentToolParam("string", "configure: ayar değeri."),
            "versionCode" to AgentToolParam("integer", "rollback: dönülecek sürüm kodu (boşsa son snapshot)."),
        ),
        required = listOf("tool_title"),
        propertyOrdering = listOf("tool_title", "action", "id", "name", "desc", "template", "permissions", "source", "html", "path", "format", "key", "value", "versionCode", "perm", "approve", "allow_unsigned"),
    )

    fun execute(argsJson: String, context: Context?): ToolExecutionResult {
        val obj = runCatching { JSONObject(argsJson) }.getOrNull()
            ?: return ToolExecutionResult("Geçersiz JSON.", false, errorCode = ToolErrorCode.INVALID_ARGUMENTS)
        val ctx = context ?: return ToolExecutionResult("Uygulama bağlamı gerekli.", false,
            errorCode = ToolErrorCode.EXECUTION_FAILED)
        val title = obj.optString("tool_title", "MiniApp")
        return try {
            when (val action = obj.optString("action", "docs").lowercase()) {
                "docs" -> {
                    val fmt = obj.optString("format", "markdown").lowercase()
                    if (fmt == "json") {
                        ToolExecutionResult(JSONObject()
                            .put("apiVersion", MiniAppLimits.API_VERSION)
                            .put("methods", MiniAppApiCatalog.json())
                            .put("permissions", MiniAppApiCatalog.permissionsJson())
                            .toString(2), true, toolTitle = title)
                    } else {
                        ToolExecutionResult(MiniAppApiCatalog.markdown(), true, toolTitle = title)
                    }
                }
                "create" -> create(ctx, obj, title)
                "list" -> ToolExecutionResult(listJson(ctx).toString(2), true, toolTitle = title)
                "get" -> {
                    val id = obj.optString("id")
                    val rec = MiniAppPlatformStore.get(ctx, id)
                        ?: return ToolExecutionResult("MiniApp yok: $id", false, toolTitle = title)
                    ToolExecutionResult(JSONObject()
                        .put("manifest", rec.manifest.toJson())
                        .put("enabled", rec.enabled).put("suspended", rec.suspended)
                        .put("granted", JSONArray(MiniAppPermissionStore.granted(ctx, id).toList()))
                        .put("metrics", metricsJson(ctx, id)).toString(2), true, toolTitle = title)
                }
                "test" -> {
                    val id = obj.optString("id")
                    val r = MiniAppTestRunner.run(ctx, id)
                    ToolExecutionResult(JSONObject().put("ok", r.ok).put("summary", r.summary())
                        .put("results", r.toJson().opt("results")).put("logs", r.toJson().opt("logs")).toString(2),
                        r.ok, toolTitle = title)
                }
                "export" -> {
                    val out = File(obj.optString("path", "").ifBlank {
                        File(ctx.filesDir, "miniapp_exports/${obj.optString("id")}.mpkg").path
                    })
                    val f = MiniAppPackage.export(ctx, obj.optString("id"), out)
                    ToolExecutionResult("Paket: ${f.absolutePath} (${f.length()} bayt)", true, toolTitle = title)
                }
                "install" -> {
                    val f = File(obj.optString("path"))
                    if (!f.isFile) return ToolExecutionResult("Paket yok: ${f.path}", false, toolTitle = title)
                    val ins = MiniAppPackage.inspect(ctx, f)
                    if (ins.error != null) return ToolExecutionResult("Paket geçersiz: ${ins.error}", false, toolTitle = title)
                    val r = MiniAppPackage.install(ctx, f, "agent", allowUnsigned = obj.optBoolean("allow_unsigned", false),
                        approvePermissions = obj.optBoolean("approve", false))
                    if (r.error != null) ToolExecutionResult("Kurulamadı: ${r.error}", false, toolTitle = title)
                    else ToolExecutionResult("Kuruldu: ${r.record?.manifest?.id} — izinler: ${r.record?.manifest?.permissions}", true, toolTitle = title)
                }
                "install_url" -> {
                    val url = obj.optString("url")
                    if (url.isBlank()) return ToolExecutionResult("url gerekli", false, toolTitle = title)
                    // [T-miniapp-00-guvenlik] indirme/izin için açık kullanıcı onayı şart
                    if (!obj.optBoolean("approve", false)) {
                        return ToolExecutionResult("install_url için approve=true gerekli (kullanıcı onayı).", false,
                            errorCode = ToolErrorCode.PERMISSION_DENIED, toolTitle = title)
                    }
                    val r = MiniAppPackage.installFromUrl(ctx, url, "url",
                        allowUnsigned = obj.optBoolean("allow_unsigned", false),
                        approvePermissions = obj.optBoolean("approve", false))
                    if (r.error != null) ToolExecutionResult("Kurulamadı: ${r.error}", false, toolTitle = title)
                    else ToolExecutionResult("Kuruldu: ${r.record?.manifest?.id} — izinler: ${r.record?.manifest?.permissions}", true, toolTitle = title)
                }
                "uninstall" -> {
                    val id = obj.optString("id"); MiniAppRuntimeHost.uninstallHook(ctx, id); MiniAppPlatformStore.uninstall(ctx, id)
                    ToolExecutionResult("Kaldırıldı: $id", true, toolTitle = title)
                }
                "enable" -> { MiniAppPlatformStore.setEnabled(ctx, obj.optString("id"), true); ToolExecutionResult("Etkinleştirildi", true, toolTitle = title) }
                "disable" -> { MiniAppPlatformStore.setEnabled(ctx, obj.optString("id"), false); ToolExecutionResult("Devre dışı", true, toolTitle = title) }
                "suspend" -> { MiniAppPlatformStore.setSuspended(ctx, obj.optString("id"), true); ToolExecutionResult("Askıya alındı", true, toolTitle = title) }
                "permissions" -> permissions(ctx, obj, title)
                "logs" -> {
                    val id = obj.optString("id")
                    val lines = MiniAppAudit.recent(ctx, id, 30).joinToString("\n") { "${MiniAppAudit.formatTime(it.tsMs)} [${it.kind}] ${it.detail}" }
                    ToolExecutionResult(lines.ifBlank { "Günlük yok." }, true, toolTitle = title)
                }
                "stats" -> ToolExecutionResult(metricsJson(ctx, obj.optString("id")).toString(2), true, toolTitle = title)
                "bus_poll" -> {
                    val arr = MiniAppEventBus.pollAgent()
                    ToolExecutionResult(JSONArray(arr.map { it.toString() }).toString(2), true, toolTitle = title)
                }
                "samples" -> ToolExecutionResult("Kurulan örnek: ${MiniAppSamples.installAll(ctx)}", true, toolTitle = title)
                "favorite" -> {
                    MiniAppPlatformStore.ensureLoaded(ctx)
                    val rec = MiniAppPlatformStore.apps.value.firstOrNull { it.manifest.id == obj.optString("id") }
                        ?: return ToolExecutionResult("Uygulama bulunamadı: ${obj.optString("id")}", false,
                            errorCode = ToolErrorCode.INVALID_ARGUMENTS, toolTitle = title)
                    val fav = obj.optBoolean("favorite", rec.favoriteAtMs <= 0L)
                    MiniAppPlatformStore.setFavorite(ctx, rec.manifest.id, fav)
                    ToolExecutionResult(if (fav) "Favorilere eklendi" else "Favorilerden çıkarıldı", true, toolTitle = title)
                }
                "ecosystem" -> ToolExecutionResult(ecosystemJson(ctx).toString(2), true, toolTitle = title)
                // [T-ecosystem-call] 01.1: ajan çağrı yolu — izin/döngü/derinlik denetimli karar.
                "call" -> {
                    val exportId = obj.optString("export").trim()
                    if (exportId.isEmpty()) return ToolExecutionResult("export alanı zorunlu", false, toolTitle = title)
                    MiniAppPlatformStore.ensureLoaded(ctx)
                    val apps = MiniAppPlatformStore.apps.value
                    val caller = obj.optString("id", "agent")
                    val granted = apps.firstOrNull { r -> r.manifest.ecoExports.any { it.id == exportId } }
                        ?.let { MiniAppPermissionStore.granted(ctx, it.manifest.id) } ?: emptySet()
                    val (decision, export) = MiniAppCallGuard.decide(caller, exportId, apps, granted)
                    val out = JSONObject().put("decision", decision.name).put("export", exportId)
                        .put("title", export?.title ?: "").put("permission", export?.permission ?: "")
                    ToolExecutionResult(out.toString(2), decision == CallDecision.OK, toolTitle = title)
                }
                "production" -> {
                    val builds = org.json.JSONArray()
                    MiniAppProduction.listBuilds(ctx, 50).forEach { b ->
                        builds.put(JSONObject().put("name", b.name).put("path", "shared/builds/${b.relPath}")
                            .put("bytes", b.bytes).put("kind", b.kind))
                    }
                    val linux = org.json.JSONArray()
                    MiniAppProduction.listLinuxApps(ctx).forEach { a ->
                        linux.put(JSONObject().put("id", a.id).put("name", a.name).put("command", a.command).put("desc", a.desc))
                    }
                    ToolExecutionResult(JSONObject().put("builds", builds).put("linuxApps", linux).toString(2),
                        true, toolTitle = title)
                }
                "desktop" -> desktop(ctx, obj, title)
                "export_data" -> {
                    val id = obj.optString("id")
                    val bundle = MiniAppBackgroundRuntime.exportData(ctx, id)
                    val outPath = obj.optString("path")
                    if (outPath.isNotBlank()) {
                        File(outPath).parentFile?.mkdirs()
                        File(outPath).writeText(bundle.toString())
                        ToolExecutionResult("Veri paketi: $outPath (${bundle.optJSONObject("files")?.length() ?: 0} dosya)", true, toolTitle = title)
                    } else {
                        ToolExecutionResult(bundle.toString(2), true, toolTitle = title)
                    }
                }
                "import_data" -> {
                    val id = obj.optString("id")
                    val raw = obj.optString("bundle").ifBlank { obj.optString("path").takeIf { it.isNotBlank() }?.let { File(it).readText() } ?: "" }
                    if (raw.isBlank()) return ToolExecutionResult("bundle veya path gerekli", false, toolTitle = title)
                    val n = MiniAppBackgroundRuntime.importData(ctx, id, JSONObject(raw))
                    ToolExecutionResult("İçe alınan dosya: $n", true, toolTitle = title)
                }
                "run_background" -> {
                    val id = obj.optString("id")
                    MiniAppRuntimeHost.runBackgroundTick(ctx, id)
                    if (obj.has("minutes")) MiniAppBackgroundScheduler.start(ctx, id, obj.optInt("minutes", 15))
                    ToolExecutionResult("onBackground koştu: $id (aralık: ${MiniAppBackgroundScheduler.intervalMinutes(ctx, id)} dk)", true, toolTitle = title)
                }
                // ---- v2 (atolye/05-ajan/02-arac-katalogu.md) ----
                "configure" -> {
                    val id = obj.optString("id")
                    val key = obj.optString("key")
                    val m = MiniAppPlatformStore.manifest(ctx, id)
                        ?: return ToolExecutionResult("Uygulama yok: $id", false, toolTitle = title)
                    if (key.isBlank()) {
                        val sch = MiniAppSettings.effective(ctx, id, m)
                        return ToolExecutionResult(sch.toString(2), true, toolTitle = title)
                    }
                    val err = MiniAppSettings.set(ctx, id, m, key, obj.opt("value"))
                    if (err != null) ToolExecutionResult(err, false, errorCode = ToolErrorCode.INVALID_ARGUMENTS, toolTitle = title)
                    else ToolExecutionResult("Ayar yazıldı: $id.$key = ${obj.opt("value")}", true, toolTitle = title)
                }
                "versions" -> {
                    val id = obj.optString("id")
                    val list = MiniAppVersions.list(ctx, id)
                    val arr = JSONArray()
                    list.forEach { s -> arr.put(JSONObject().put("versionCode", s.versionCode).put("version", s.version).put("atMs", s.atMs)) }
                    ToolExecutionResult(arr.toString(2), true, toolTitle = title)
                }
                "rollback" -> {
                    val id = obj.optString("id")
                    val code = if (obj.has("versionCode")) obj.optInt("versionCode") else null
                    val rec = MiniAppPlatformStore.rollback(ctx, id, code)
                    if (rec == null) ToolExecutionResult("Geri dönülecek snapshot yok: $id", false, toolTitle = title)
                    else ToolExecutionResult("Geri dönüldü: $id → v${rec.manifest.versionCode} (${rec.manifest.version})", true, toolTitle = title)
                }
                "capabilities" -> {
                    val caps = JSONObject()
                        .put("apiVersion", MiniAppLimits.API_VERSION)
                        .put("actions", JSONArray(ACTIONS))
                        .put("templates", JSONArray(MiniAppTemplates.names()))
                        .put("limits", JSONObject()
                            .put("kvKeys", MiniAppLimits.KV_KEYS)
                            .put("readBytes", MiniAppLimits.READ_BYTES)
                            .put("writeBytes", MiniAppLimits.WRITE_BYTES)
                            .put("backgroundMinMinutes", MiniAppLimits.BACKGROUND_MIN_MINUTES)
                            .put("backgroundMaxMinutes", MiniAppLimits.BACKGROUND_MAX_MINUTES)
                            .put("snapshots", MiniAppLimits.SNAPSHOTS))
                    ToolExecutionResult(caps.toString(2), true, toolTitle = title)
                }
                else -> ToolExecutionResult("Bilinmeyen eylem: $action", false, errorCode = ToolErrorCode.INVALID_ARGUMENTS, toolTitle = title)
            }
        } catch (e: Exception) {
            ToolExecutionResult("MiniApp platform hatası: ${e.message}", false, errorCode = ToolErrorCode.EXECUTION_FAILED, toolTitle = title)
        }
    }

    private fun create(ctx: Context, obj: JSONObject, title: String): ToolExecutionResult {
        val id = obj.optString("id").lowercase()
        val name = obj.optString("name", id)
        val template = obj.optString("template", "layout").lowercase()
        val perms = obj.optString("permissions").split(',', ' ').map { it.trim() }.filter { it.isNotEmpty() }
        // Şablonun kendi izin kümesi (boşsa build() varsayılanı uygular).
        val t = MiniAppTemplates.build(id, name, obj.optString("desc"), template, perms)
        if (t.manifest.validate().isNotEmpty()) {
            return ToolExecutionResult("Manifest geçersiz: ${t.manifest.validate().joinToString("; ")}", false, toolTitle = title)
        }
        val files = t.files.toMutableMap()
        if (obj.optString("source").isNotBlank()) files["main.js"] = obj.optString("source")
        if (obj.optString("html").isNotBlank()) files["index.html"] = obj.optString("html")
        MiniAppPlatformStore.ensureLoaded(ctx)
        val prev = MiniAppPlatformStore.get(ctx, id)
        val rec = if (prev == null) MiniAppPlatformStore.install(ctx, t.manifest, files, "agent", approvePermissions = false)
        else MiniAppPlatformStore.update(ctx, t.manifest, files, approvePermissions = false)
        if (prev == null) MiniAppRuntimeHost.installHook(ctx, id)
        return ToolExecutionResult(JSONObject()
            .put("id", rec.manifest.id)
            .put("ui", rec.manifest.ui)
            .put("requestedPermissions", JSONArray(rec.manifest.permissions))
            .put("note", "Kurulum izin onayı bekliyor (permissions action, approve=true ya da kullanıcı izin ekranı). Test: action=test")
            .put("files", JSONArray(files.keys.toList()))
            .toString(2), true, toolTitle = title)
    }

    /** Ekosistem sözleşmesi özeti: dışa açımlar, katkılar, karşılanmayan bağımlılıklar. */
    private fun ecosystemJson(ctx: Context): JSONObject {
        MiniAppPlatformStore.ensureLoaded(ctx)
        val apps = MiniAppPlatformStore.apps.value
        val exports = JSONArray()
        apps.forEach { r -> r.manifest.ecoExports.forEach { e ->
            exports.put(JSONObject().put("app", r.manifest.id).put("export", e.id).put("title", e.title)
                .put("permission", e.permission).put("async", e.async))
        } }
        val contributes = JSONArray()
        apps.forEach { r -> r.manifest.ecoContributes.forEach { c ->
            contributes.put(JSONObject().put("app", r.manifest.id).put("kind", c.kind).put("id", c.id).put("title", c.title))
        } }
        val missing = JSONArray()
        apps.forEach { r ->
            val m = MiniAppEcosystem.missingRequirements(r, apps)
            if (m.isNotEmpty()) missing.put(JSONObject().put("app", r.manifest.id)
                .put("missing", JSONArray(m.map { it.id + ">=" + it.minVersion })))
        }
        return JSONObject().put("exports", exports).put("contributes", contributes).put("missing", missing)
    }

    private fun permissions(ctx: Context, obj: JSONObject, title: String): ToolExecutionResult {
        val id = obj.optString("id")
        val perm = obj.optString("perm")
        if (perm.isBlank()) {
            val granted = MiniAppPermissionStore.granted(ctx, id)
            return ToolExecutionResult("Onaylı izinler: ${granted.joinToString(", ").ifBlank { "(yok)" }}", true, toolTitle = title)
        }
        val on = obj.optBoolean("approve", false)
        MiniAppPermissionStore.set(ctx, id, perm, on)
        return ToolExecutionResult(if (on) "İzin açıldı: $perm" else "İzin kapatıldı: $perm", true, toolTitle = title)
    }

    /** [T-miniapp-platform] Masaüstü durumu + denetimli pencere kontrolü (AI ekran erişimi). */
    private fun desktop(ctx: Context, obj: JSONObject, title: String): ToolExecutionResult {
        val st = com.openminis.app.desktop.DesktopAccessController.state(ctx)
        val op = obj.optString("op", "state").lowercase()
        val base = JSONObject()
            .put("aiView", st.aiView).put("aiControl", st.aiControl)
            .put("concurrent", st.concurrent).put("mirror", st.mirror).put("liveGate", st.liveGate)
            .put("canAiView", st.canAiView).put("canAiControl", st.canAiControl)
        if (op == "state" || op == "list") {
            base.put("windows", com.openminis.app.desktop.DesktopWindowStore.toJson())
            return ToolExecutionResult(base.toString(2), true, toolTitle = title)
        }
        // Yıkıcı/değiştiren pencil işlemleri yalnız canAiControl açıkken yapılabilir.
        if (!com.openminis.app.desktop.DesktopAccessController.canAiControl(ctx)) {
            return ToolExecutionResult("yapay zekâ ekran kontrolü kapalı — masaüstünde 'Yapay zekâ ekranı kullanabilsin' anahtarını ya da canlı ekran kapısını aç",
                false, toolTitle = title)
        }
        val store = com.openminis.app.desktop.DesktopWindowStore
        val ok: Boolean = when (op) {
            "open" -> {
                val kind = obj.optString("kind")
                val target = obj.optString("target")
                val t = com.openminis.app.desktop.DesktopWindowRouter.resolve(kind, target, obj.optString("title"))
                if (t == null) return ToolExecutionResult("geçersiz pencere: kind=$kind target=$target", false, toolTitle = title)
                store.open(kind, target, t.title) != null
            }
            "close" -> store.close(obj.optString("window_id").ifBlank { store.windowId(obj.optString("kind"), obj.optString("target")) })
            "minimize" -> store.minimize(obj.optString("window_id").ifBlank { store.windowId(obj.optString("kind"), obj.optString("target")) }, true)
            "focus" -> store.focus(obj.optString("window_id").ifBlank { store.windowId(obj.optString("kind"), obj.optString("target")) })
            "move" -> store.move(obj.optString("window_id").ifBlank { store.windowId(obj.optString("kind"), obj.optString("target")) },
                obj.optDouble("dx", 0.0).toFloat(), obj.optDouble("dy", 0.0).toFloat())
            else -> return ToolExecutionResult("bilinmeyen desktop işlemi: $op", false, toolTitle = title)
        }
        base.put("op", op).put("done", ok).put("windows", store.toJson())
        return ToolExecutionResult(base.toString(2), ok, toolTitle = title)
    }

    private fun listJson(ctx: Context): JSONArray {
        val a = JSONArray()
        MiniAppPlatformStore.all(ctx).forEach { rec ->
            a.put(JSONObject()
                .put("id", rec.manifest.id).put("name", rec.manifest.name)
                .put("version", rec.manifest.version).put("ui", rec.manifest.ui)
                .put("enabled", rec.enabled).put("suspended", rec.suspended)
                .put("permissions", JSONArray(rec.manifest.permissions)))
        }
        return a
    }

    private fun metricsJson(ctx: Context, id: String): JSONObject {
        val m = MiniAppAudit.metrics(ctx, id)
        return JSONObject().put("launches", m.launches).put("crashes", m.crashes)
            .put("calls", m.calls).put("denials", m.denials).put("lastStartMs", m.lastStartMs)
            .put("avgStartMs", m.avgStartMs).put("lastCrash", m.lastCrash)
    }
}
