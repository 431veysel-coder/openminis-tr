package com.openminis.app.miniapp.platform

import android.content.Context
import java.io.File

/**
 * [T-miniapp-platform] `miniapp create` şablonları — ajan ya da geliştirici
 * sıfırdan dosya yazmak yerine çalışan bir iskeletle başlar.
 *
 * Şablonlar: `layout` (JSON→Compose, Rhino) ve `web` (HTML+CSS+JS, WebView).
 * Çıktı: uygulama klasörüne `manifest.json` + `main.js` (+ web ise `index.html`).
 */
object MiniAppTemplates {

    data class Template(val manifest: MiniAppManifest, val files: Map<String, String>)

    fun build(
        id: String,
        name: String,
        description: String = "",
        template: String = "layout",
        permissions: List<String> = listOf("storage", "ui.layout"),
        version: String = "1.0.0",
        versionCode: Int = 1,
    ): Template {
        val isWeb = template == "web"
        val manifest = MiniAppManifest(
            id = id, name = name, description = description, version = version, versionCode = versionCode,
            ui = if (isWeb) MiniAppManifest.UI_WEB else MiniAppManifest.UI_LAYOUT,
            permissions = permissions,
            tests = if (isWeb) emptyList() else listOf(
                MiniAppTestCase("başlar ve layout çizer", "onStart(); var l = minis.ui.getLayout(); assert(l && l.body, 'layout yok');"),
            ),
            createdAtMs = System.currentTimeMillis(),
        )
        val files = if (isWeb) mapOf(
            "main.js" to WEB_MAIN,
            "index.html" to WEB_HTML.replace("{{NAME}}", name),
        ) else mapOf("main.js" to LAYOUT_MAIN)
        return Template(manifest, files)
    }

    /** Şablonu doğrudan kurar (izinler onaylanır). */
    fun scaffold(
        context: Context,
        id: String,
        name: String,
        description: String = "",
        template: String = "layout",
        permissions: List<String> = if (template == "web") listOf("storage", "ui.layout") else listOf("storage", "ui.layout"),
    ): MiniAppPlatformStore.Record {
        val t = build(id, name, description, template, permissions)
        val errs = t.manifest.validate()
        require(errs.isEmpty()) { errs.joinToString("; ") }
        return MiniAppPlatformStore.install(context, t.manifest, t.files, "agent", approvePermissions = true)
    }

    /** Geliştirme çıktısı: dışarıdaki bir klasöre yazar (ör. /var/minis/workspace/miniapps/id). */
    fun writeToDir(dir: File, t: Template) {
        dir.mkdirs()
        dir.resolve("manifest.json").writeText(t.manifest.toJson().toString(2))
        t.files.forEach { (rel, body) ->
            val f = File(dir, rel)
            f.parentFile?.mkdirs()
            f.writeText(body)
        }
    }

    private const val LAYOUT_MAIN = """// MiniApp giriş dosyası — Rhino'da koşar, UI JSON layout ile Compose'a çizilir.
var KEY = 'count';

function current() {
  var s = minis.storage.get(KEY);
  return s ? parseInt(s, 10) : 0;
}

function render() {
  var c = current();
  minis.ui.setLayout({
    title: 'Sayaç',
    body: [
      { type: 'text', text: String(c), size: 'title', align: 'center' },
      { type: 'button', id: 'inc', label: '+1' },
      { type: 'button', id: 'reset', label: 'Sıfırla' }
    ]
  });
}

function onStart() { render(); }

function onAction(id) {
  if (id === 'inc') minis.storage.set(KEY, String(current() + 1));
  if (id === 'reset') minis.storage.set(KEY, '0');
  render();
}
"""

    private const val WEB_MAIN = """// MiniApp giriş dosyası — WebView'da window.minis (Promise) ile koşar.
async function onStart() {
  const el = document.getElementById('out');
  const saved = await minis.storage.get({ key: 'count' });
  let c = saved.value ? parseInt(saved.value, 10) : 0;
  el.textContent = c;
  document.getElementById('inc').onclick = async () => {
    c += 1;
    el.textContent = c;
    await minis.storage.set({ key: 'count', value: String(c) });
  };
}
"""

    private const val WEB_HTML = """<!doctype html>
<html lang="tr">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>{{NAME}}</title>
<style>
  :root { color-scheme: light dark; }
  body { font-family: system-ui, sans-serif; margin: 0; padding: 24px; background: Canvas; color: CanvasText; }
  .card { border-radius: 16px; padding: 16px; background: color-mix(in oklab, CanvasText 8%, Canvas); }
  button { min-height: 48px; padding: 0 20px; border-radius: 12px; border: 0; background: #4f7cff; color: #fff; font-size: 16px; }
  #out { font-size: 48px; font-weight: 700; margin: 8px 0 16px; }
</style>
</head>
<body>
  <div class="card">
    <div id="out">0</div>
    <button id="inc">+1</button>
  </div>
  <script src="main.js"></script>
</body>
</html>
"""
}
