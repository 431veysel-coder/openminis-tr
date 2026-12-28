package com.openminis.app.miniapp.platform

import com.openminis.app.miniapp.MiniAppStorage

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * [T-miniapp-platform] MiniApp test çerçevesi.
 *
 * `main.js` sahte (bellek içi) köprüyle Rhino'da koşar; manifest `tests`
 * listesindeki her vaka `test('ad', function(){ ... })` ile kaydedilir.
 * Yardımcılar: `assert(koşul, mesaj?)`, `assertEqual(a, b)`, `minis.state.*`,
 * `minis.storage.*`, `minis.files.*`, `minis.ui.getLayout()`.
 */
object MiniAppTestRunner {

    data class Result(val name: String, val passed: Boolean, val message: String)

    data class Report(val ok: Boolean, val results: List<Result>, val loadError: String?, val logs: List<String>) {
        fun toJson(): JSONObject {
            val a = JSONArray()
            results.forEach { a.put(JSONObject().put("name", it.name).put("passed", it.passed).put("message", it.message)) }
            return JSONObject().put("ok", ok).put("results", a).put("loadError", loadError ?: JSONObject.NULL).put("logs", JSONArray(logs))
        }

        fun summary(): String = buildString {
            if (loadError != null) appendLine("YÜKLEME HATASI: $loadError")
            append("${results.count { it.passed }}/${results.size} test geçti")
            results.filter { !it.passed }.forEach { appendLine(); append("  ✗ ${it.name}: ${it.message}") }
        }
    }

    fun run(context: Context, appId: String): Report {
        val manifest = MiniAppPlatformStore.manifest(context, appId)
            ?: return Report(false, emptyList(), "uygulama bulunamadı: $appId", emptyList())
        return runSource(context, appId, MiniAppStorage.read(context, appId, manifest.entry) ?: "",
            manifest.tests.map { it.name to it.code })
    }

    fun runSource(context: Context, appId: String, mainJs: String, tests: List<Pair<String, String>>): Report {
        val logs = ArrayList<String>()
        val kv = HashMap<String, String>()
        val files = LinkedHashMap<String, String>()
        val mock: (String, String) -> String = { method, argsJson ->
            val args = runCatching { JSONObject(argsJson) }.getOrDefault(JSONObject())
            runCatching {
                val data = when (method) {
                    "info" -> JSONObject().put("id", appId).put("name", appId).put("version", "test").put("ui", "layout")
                    "permissions.granted" -> JSONObject().put("granted", JSONArray())
                    "storage.get" -> JSONObject().put("value", kv[args.optString("key")] ?: JSONObject.NULL)
                    "storage.set" -> { kv[args.optString("key")] = args.opt("value")?.toString() ?: "null"; JSONObject().put("saved", true) }
                    "storage.remove" -> JSONObject().put("removed", kv.remove(args.optString("key")) != null)
                    "storage.keys" -> JSONObject().put("keys", JSONArray(kv.keys.toList()))
                    "storage.clear" -> { kv.clear(); JSONObject().put("cleared", true) }
                    "files.list" -> JSONObject().put("files", JSONArray(files.keys.toList()))
                    "files.read" -> files[args.optString("path")]?.let { JSONObject().put("body", it) }
                        ?: throw IllegalArgumentException("dosya yok")
                    "files.write" -> { files[args.optString("path")] = args.optString("body"); JSONObject().put("written", true) }
                    "files.delete" -> JSONObject().put("deleted", files.remove(args.optString("path")) != null)
                    "files.exists" -> JSONObject().put("exists", files.containsKey(args.optString("path")))
                    "ui.setLayout" -> {
                        val l = args.opt("layout")?.toString() ?: "{}"
                        val (_, err) = MiniAppLayout.parse(l)
                        if (err != null) throw IllegalArgumentException(err)
                        lastLayout = l
                        JSONObject().put("applied", true)
                    }
                    "ui.getLayout" -> JSONObject().put("layout", runCatching { JSONObject(lastLayout) }.getOrDefault(JSONObject()))
                    "ui.toast" -> JSONObject().put("shown", true)
                    "log" -> { logs += "[${args.optString("level")}] ${args.optString("message")}"; JSONObject().put("logged", true) }
                    "state.save" -> { state = args.opt("state")?.toString() ?: "{}"; JSONObject().put("saved", true) }
                    "state.load" -> JSONObject().put("state", runCatching { JSONObject(state) }.getOrNull() ?: JSONObject.NULL)
                    "crash.report" -> { logs += "[crash] ${args.optString("message")}"; JSONObject().put("reported", true) }
                    "events.on", "events.off" -> JSONObject().put("ok", true)
                    "events.poll" -> JSONObject().put("events", JSONArray())
                    "bus.publish" -> JSONObject().put("sent", true)
                    "net.fetch" -> JSONObject().put("status", 200).put("headers", JSONObject())
                        .put("body", """{"current":{"temperature_2m":18.4,"wind_speed_10m":7.2,"weather_code":1}}""")
                    "device.call" -> JSONObject().put("ok", true).put("scheduled", 60000)
                    else -> throw IllegalArgumentException("test köprüsünde desteklenmeyen yöntem: $method")
                }
                JSONObject().put("ok", true).put("data", data).toString()
            }.getOrElse { JSONObject().put("ok", false).put("error", it.message ?: "hata").toString() }
        }
        val host = MiniAppRhinoHost(context, appId, mock)
        try {
            host.eval(HARNESS, "test-harness.js")
            host.eval(mainJs, "main.js")
            val loadErr = host.lastError
            for ((name, code) in tests) {
                val wrapped = "test(${JSONObject.quote(name)}, function(){\n$code\n});"
                host.eval(wrapped, "test-$name.js")
            }
            val out = host.eval("__runTests()", "run") ?: "[]"
            val arr = runCatching { JSONArray(out) }.getOrDefault(JSONArray())
            val results = ArrayList<Result>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                results += Result(o.optString("name"), o.optBoolean("passed"), o.optString("message"))
            }
            return Report(loadErr == null && results.all { it.passed }, results, loadErr, logs.toList())
        } finally {
            host.close()
        }
    }

    @Volatile private var state: String = "{}"
    @Volatile private var lastLayout: String = "{}"

    private val HARNESS = """
var __tests = [];
function test(name, fn){ __tests.push({name:name, fn:fn}); }
function assert(cond, msg){ if (!cond) throw new Error(msg || 'assert başarısız'); }
function assertEqual(a, b, msg){ if (a !== b) throw new Error((msg || 'eşit değil') + ' — beklenen: ' + b + ', gelen: ' + a); }
function __runTests(){
  var out = [];
  for (var i = 0; i < __tests.length; i++){
    var t = __tests[i];
    try { t.fn(); out.push({name: t.name, passed: true, message: ''}); }
    catch (e) { out.push({name: t.name, passed: false, message: String(e && e.message || e)}); }
  }
  return JSON.stringify(out);
}
    """.trimIndent()
}
