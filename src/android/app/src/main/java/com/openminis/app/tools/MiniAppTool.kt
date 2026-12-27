package com.openminis.app.tools

import android.content.Context
import com.openminis.app.data.model.AgentToolDefinition
import com.openminis.app.data.model.AgentToolParam
import com.openminis.app.miniapp.MiniApp
import com.openminis.app.miniapp.MiniAppBridge
import com.openminis.app.miniapp.MiniAppRunner
import com.openminis.app.miniapp.MiniAppStore
import com.openminis.app.uipatch.UiPatchIcons
import org.json.JSONObject

/**
 * [T-mini-apps] `miniapp` aracı — Mini Uygulamalar Çekmecesi'nin AI tarafı.
 *
 * - `list`   : çekmecedeki uygulamaları listeler (salt okunur)
 * - `add`    : yeni mini uygulama ekler (ad, tür, değer, simge, kategori)
 * - `update` : var olanı günceller
 * - `remove` : siler
 * - `enable` / `disable` : açar/kapatır
 * - `run`    : çalıştırır (prompt / route / url / copy / text / miniapp / shell / tool)
 * - `icons`  : seçilebilecek simge adlarını döndürür
 * - `bridge` : JS köprüsünü (window.minis) açar/kapatır [T-miniapp-bridge]
 *
 * Kullanıcının çekmecesi ile aynı depoyu kullanır — ajan eklediği uygulama
 * kullanıcının ızgarasında anında görünür.
 */
object MiniAppTool {
    const val NAME = "miniapp"

    fun definition(): AgentToolDefinition = AgentToolDefinition(
        name = NAME,
        description = "Mini apps drawer: small no-build apps (icon + action) the user taps to run. " +
            "action=list | add | update | remove | enable | disable | run | icons. " +
            "kind: prompt (send text to chat) | route (minis route) | url | copy | text | " +
            "miniapp (chain to another mini app) | shell (sandbox command) | tool (minis/android CLI) | " +
            "web (HTML/JS app opened in a viewer like a real app; value = HTML, minis:// path or file path). " +
            "action=build (prompt → model writes a single-file HTML app, saved to the drawer and returns its id). " +
            "Kullanıcı çekmecesiyle aynı listeyi paylaşır; eklenen uygulama anında ızgarada görünür.",
        parameters = mapOf(
            "tool_title" to AgentToolParam("string", "Kısa durum başlığı, ör. 'Mini uygulama ekle'."),
            "action" to AgentToolParam("string", "list, add, update, remove, enable, disable, run, icons, build, bridge (value=on|off|status: window.minis köprüsü), file_write, file_read, file_list, script_add, script_list, script_remove, script_run. Varsayılan: list."),
            "id" to AgentToolParam("string", "Hedef mini uygulama kimliği (update/remove/enable/disable/run)."),
            "name" to AgentToolParam("string", "add/update: görünen ad."),
            "desc" to AgentToolParam("string", "add/update: kısa açıklama."),
            "icon" to AgentToolParam("string", "Simge adı (icons eylemi listeler; ör. bolt, star, code, chat, search, widgets)."),
            "kind" to AgentToolParam("string", "prompt, route, url, copy, text, miniapp, shell, tool."),
            "value" to AgentToolParam("string", "Eylem gövdesi: istem metni / rota / URL / komut / hedef id."),
            "args" to AgentToolParam("string", "shell veya tool için ek argümanlar."),
            "category" to AgentToolParam("string", "Görünüm kategorisi (ör. Genel, Üretkenlik, Araçlar)."),
            "order" to AgentToolParam("integer", "Sıralama (küçük önce)."),
        ),
        required = listOf("tool_title"),
        propertyOrdering = listOf("tool_title", "action", "id", "name", "desc", "icon", "kind", "value", "args", "category", "order", "session_id"),
    )

    fun execute(argsJson: String, sessionId: String? = null, context: Context? = null): ToolExecutionResult {
        val obj = runCatching { JSONObject(argsJson) }.getOrNull()
            ?: return ToolExecutionResult("Geçersiz JSON.", false, errorCode = ToolErrorCode.INVALID_ARGUMENTS)
        val toolTitle = obj.optString("tool_title", "Mini uygulama")
        val ctx = context ?: return ToolExecutionResult(
            "Bu araç uygulama bağlamı gerektirir.", false,
            errorCode = ToolErrorCode.EXECUTION_FAILED, toolTitle = toolTitle,
        )
        MiniAppStore.ensureLoaded(ctx)
        val action = obj.optString("action", "list").lowercase()
        return when (action) {
            "list" -> {
                val apps = MiniAppStore.apps.value
                if (apps.isEmpty()) ToolExecutionResult(
                    "Çekmecede mini uygulama yok. action=add ile ekleyebilirsin.", true, toolTitle = toolTitle,
                ) else ToolExecutionResult(
                    apps.joinToString("\n") { a ->
                        "• ${a.id} · ${a.name} [${a.kind}] ${if (a.enabled) "" else "(kapalı) "}${a.value.take(60)}"
                    }, true, toolTitle = toolTitle,
                )
            }
            "icons" -> ToolExecutionResult(
                "Kullanılabilir simgeler: " + UiPatchIcons.NAMES.joinToString(", "), true, toolTitle = toolTitle,
            )
            "add" -> {
                val name = obj.optString("name", "").trim()
                val kind = obj.optString("kind", "prompt").lowercase()
                val value = obj.optString("value", "").trim()
                if (name.isEmpty() || value.isEmpty() || kind !in MiniApp.KINDS) {
                    ToolExecutionResult(
                        "add için name, value ve geçerli kind (${MiniApp.KINDS.joinToString()}) gerekli.",
                        false, errorCode = ToolErrorCode.INVALID_ARGUMENTS, toolTitle = toolTitle,
                    )
                } else {
                    val app = MiniApp(
                        id = "",
                        name = name,
                        desc = obj.optString("desc", ""),
                        icon = obj.optString("icon", "widgets").let { if (it in UiPatchIcons.MAP) it else "widgets" },
                        kind = kind,
                        value = value,
                        args = obj.optString("args", ""),
                        category = obj.optString("category", "Genel"),
                        order = obj.optInt("order", 100),
                        createdAtMs = System.currentTimeMillis(),
                    )
                    MiniAppStore.add(ctx, app).fold(
                        onSuccess = { ToolExecutionResult("Mini uygulama eklendi: ${it.id} · ${it.name}", true, toolTitle = toolTitle) },
                        onFailure = { ToolExecutionResult("Eklenemedi: ${it.message}", false, toolTitle = toolTitle) },
                    )
                }
            }
            "update" -> {
                val id = obj.optString("id", "").trim()
                val cur = MiniAppStore.find(ctx, id)
                if (cur == null) ToolExecutionResult(
                    "Bulunamadı: $id", false, errorCode = ToolErrorCode.INVALID_ARGUMENTS, toolTitle = toolTitle,
                ) else {
                    val icon = obj.optString("icon", cur.icon).let { if (it in UiPatchIcons.MAP) it else cur.icon }
                    val kind = obj.optString("kind", cur.kind).lowercase().let { if (it in MiniApp.KINDS) it else cur.kind }
                    val next = cur.copy(
                        name = obj.optString("name", cur.name).trim().ifEmpty { cur.name },
                        desc = obj.optString("desc", cur.desc),
                        icon = icon,
                        kind = kind,
                        value = obj.optString("value", cur.value),
                        args = obj.optString("args", cur.args),
                        category = obj.optString("category", cur.category),
                        order = obj.optInt("order", cur.order),
                    )
                    MiniAppStore.add(ctx, next).fold(
                        onSuccess = { ToolExecutionResult("Güncellendi: ${it.id} · ${it.name}", true, toolTitle = toolTitle) },
                        onFailure = { ToolExecutionResult("Güncellenemedi: ${it.message}", false, toolTitle = toolTitle) },
                    )
                }
            }
            "remove" -> {
                val ok = MiniAppStore.remove(ctx, obj.optString("id", ""))
                ToolExecutionResult(if (ok) "Silindi." else "Bulunamadı.", ok, toolTitle = toolTitle)
            }
            "enable", "disable" -> {
                val ok = MiniAppStore.setEnabled(ctx, obj.optString("id", ""), action == "enable")
                ToolExecutionResult(if (ok) "Durum güncellendi." else "Bulunamadı.", ok, toolTitle = toolTitle)
            }
            "run" -> {
                val res = MiniAppRunner.run(ctx, obj.optString("id", ""), sessionId)
                ToolExecutionResult(res, true, toolTitle = toolTitle)
            }
            // [T-miniapp-library] AI ile HTML mini uygulama üret: prompt → model → dosya → çekmece.
            "build" -> {
                val prompt = obj.optString("value", obj.optString("prompt", "")).trim()
                if (prompt.isEmpty()) {
                    ToolExecutionResult(
                        "build için value (ne yapılacağı) gerekli.",
                        false, errorCode = ToolErrorCode.INVALID_ARGUMENTS, toolTitle = toolTitle,
                    )
                } else {
                    val out = kotlinx.coroutines.runBlocking {
                        runCatching {
                            com.openminis.app.miniapp.MiniAppBuilder.generate(
                                ctx, prompt, obj.optString("name", ""), obj.optString("icon", "widgets"),
                            )
                        }
                    }
                    out.fold(
                        onSuccess = { app ->
                            ToolExecutionResult(
                                "Mini uygulama üretildi ve çekmeceye eklendi: ${app.id} · ${app.name} (kind=web, ${app.value})",
                                true, toolTitle = toolTitle,
                            )
                        },
                        onFailure = { e ->
                            ToolExecutionResult("Üretim başarısız: ${e.message}", false, toolTitle = toolTitle)
                        },
                    )
                }
            }
            // [T-miniapp-bridge] JS köprüsü (window.minis): value=on | off | status
            "bridge" -> {
                val id = obj.optString("id", "").trim()
                val app = MiniAppStore.find(ctx, id)
                if (app == null) {
                    ToolExecutionResult("Bulunamadı: $id", false, errorCode = ToolErrorCode.INVALID_ARGUMENTS, toolTitle = toolTitle)
                } else {
                    when (obj.optString("value", "status").lowercase()) {
                        "on", "true", "1", "aç", "ac" -> {
                            MiniAppBridge.setEnabled(ctx, app.id, true)
                            ToolExecutionResult("JS köprüsü açıldı: ${app.name} (window.minis)", true, toolTitle = toolTitle)
                        }
                        "off", "false", "0", "kapat" -> {
                            MiniAppBridge.setEnabled(ctx, app.id, false)
                            ToolExecutionResult("JS köprüsü kapatıldı: ${app.name}", true, toolTitle = toolTitle)
                        }
                        else -> ToolExecutionResult(
                            "JS köprüsü: ${if (MiniAppBridge.enabled(ctx, app.id)) "açık" else "kapalı"} (${app.id})",
                            true, toolTitle = toolTitle,
                        )
                    }
                }
            }
            // [T-miniapp-storage] uygulamanın kalıcı dosyaları (assets/ data/ index.html)
            "file_write" -> {
                val id = obj.optString("id", "").trim()
                val rel = obj.optString("value", "").trim().ifBlank { obj.optString("path", "").trim() }
                val content = obj.optString("args", obj.optString("body", ""))
                if (id.isEmpty() || rel.isEmpty()) ToolExecutionResult(
                    "file_write için id (uygulama) ve value (göreli yol, ör. data/notes.json) gerekli.",
                    false, errorCode = ToolErrorCode.INVALID_ARGUMENTS, toolTitle = toolTitle,
                ) else {
                    val f = com.openminis.app.miniapp.MiniAppStorage.write(ctx, id, rel, content)
                    if (f == null) ToolExecutionResult("Geçersiz yol: $rel", false, toolTitle = toolTitle)
                    else ToolExecutionResult("Yazıldı: ${f.relativeTo(com.openminis.app.miniapp.MiniAppStorage.appDir(ctx, id)).path}", true, toolTitle = toolTitle)
                }
            }
            "file_read" -> {
                val id = obj.optString("id", "").trim()
                val rel = obj.optString("value", "").trim().ifBlank { obj.optString("path", "").trim() }
                val text = com.openminis.app.miniapp.MiniAppStorage.read(ctx, id, rel)
                if (text == null) ToolExecutionResult("Dosya bulunamadı: $id/$rel", false, toolTitle = toolTitle)
                else ToolExecutionResult(text.take(6000), true, toolTitle = toolTitle)
            }
            "file_list" -> {
                val id = obj.optString("id", "").trim()
                val files = com.openminis.app.miniapp.MiniAppStorage.list(ctx, id)
                ToolExecutionResult(
                    if (files.isEmpty()) "Uygulama deposu boş." else files.joinToString("\n"),
                    true, toolTitle = toolTitle,
                )
            }
            // [T-miniapp-scripts] js (görüntüleyiciye enjekte) / shell (sandbox) betikleri
            "script_add" -> {
                val id = obj.optString("id", "").trim()
                val body = obj.optString("args", obj.optString("body", "")).trim()
                    .ifBlank { obj.optString("value", "").trim() }
                if (id.isEmpty() || body.isEmpty()) ToolExecutionResult(
                    "script_add için id ve args (betik gövdesi) gerekli.",
                    false, errorCode = ToolErrorCode.INVALID_ARGUMENTS, toolTitle = toolTitle,
                ) else {
                    com.openminis.app.miniapp.MiniAppScripts.add(
                        ctx, id,
                        com.openminis.app.miniapp.MiniAppScripts.Script(
                            id = "",
                            name = obj.optString("name", "script"),
                            kind = obj.optString("kind", "js").lowercase()
                                .let { if (it in com.openminis.app.miniapp.MiniAppScripts.Script.SCRIPT_KINDS) it else "js" },
                            body = body,
                            onOpen = obj.optBoolean("onOpen", false),
                        ),
                    ).fold(
                        onSuccess = { ToolExecutionResult("Betik eklendi: ${it.id} [${it.kind}]", true, toolTitle = toolTitle) },
                        onFailure = { ToolExecutionResult("Eklenemedi: ${it.message}", false, toolTitle = toolTitle) },
                    )
                }
            }
            "script_list" -> {
                val id = obj.optString("id", "").trim()
                val list = com.openminis.app.miniapp.MiniAppScripts.load(ctx, id)
                ToolExecutionResult(
                    if (list.isEmpty()) "Betik yok." else list.joinToString("\n") { s ->
                        "• ${s.id} · ${s.name} [${s.kind}]${if (s.onOpen) " onOpen" else ""}${if (s.enabled) "" else " (off)"} — ${s.body.take(60)}"
                    }, true, toolTitle = toolTitle,
                )
            }
            "script_remove" -> {
                val ok = com.openminis.app.miniapp.MiniAppScripts.remove(
                    ctx, obj.optString("id", "").trim(), obj.optString("args", obj.optString("value", "")).trim(),
                )
                ToolExecutionResult(if (ok) "Betik silindi." else "Betik bulunamadı.", ok, toolTitle = toolTitle)
            }
            "script_run" -> {
                val id = obj.optString("id", "").trim()
                val scriptId = obj.optString("args", "").trim()
                val script = com.openminis.app.miniapp.MiniAppScripts.load(ctx, id).firstOrNull { it.id == scriptId }
                if (script == null || script.kind != "shell") ToolExecutionResult(
                    "script_run: shell türünde betik bulunamadı ($id/$scriptId).", false,
                    errorCode = ToolErrorCode.INVALID_ARGUMENTS, toolTitle = toolTitle,
                ) else if (sessionId.isNullOrBlank()) ToolExecutionResult(
                    "script_run için açık bir oturum gerekli.", false, toolTitle = toolTitle,
                ) else {
                    val out = kotlinx.coroutines.runBlocking {
                        com.openminis.app.miniapp.MiniAppScripts.runShell(ctx, sessionId, script.body)
                    }
                    ToolExecutionResult(out.take(4000), true, toolTitle = toolTitle)
                }
            }
            // [T-miniapp-live] canlı destek: talimat → modeller uygulamayı düzenler, ekran yenilenir
            "live" -> {
                val id = obj.optString("id", "").trim()
                val instruction = obj.optString("value", obj.optString("args", "")).trim()
                if (id.isEmpty() || instruction.isEmpty()) ToolExecutionResult(
                    "live için id ve value (talimat) gerekli.",
                    false, errorCode = ToolErrorCode.INVALID_ARGUMENTS, toolTitle = toolTitle,
                ) else {
                    val res = kotlinx.coroutines.runBlocking {
                        com.openminis.app.miniapp.MiniAppLiveAssist.edit(ctx, id, instruction)
                    }
                    res.fold(
                        onSuccess = { ToolExecutionResult(it, true, toolTitle = toolTitle) },
                        onFailure = { ToolExecutionResult("Canlı düzenleme başarısız: ${it.message}", false, toolTitle = toolTitle) },
                    )
                }
            }
            else -> ToolExecutionResult(
                "Bilinmeyen action: $action (list/add/update/remove/enable/disable/run/icons/build/file_*/script_*/live).", false,
                errorCode = ToolErrorCode.INVALID_ARGUMENTS, toolTitle = toolTitle,
            )
        }
    }
}
