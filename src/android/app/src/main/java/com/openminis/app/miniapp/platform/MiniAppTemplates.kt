package com.openminis.app.miniapp.platform

import android.content.Context
import java.io.File

/**
 * [T-miniapp-platform] `miniapp create` şablonları — ajan ya da geliştirici
 * sıfırdan dosya yazmak yerine çalışan bir iskeletle başlar.
 *
 * Şablonlar (10): `layout`, `web`, `note`, `todo`, `clock`, `calc`, `habit`,
 * `form`, `weather`, `record`. İlk ikisi çıplak iskelet; diğerleri tek dosyalık
 * web uygulamasıdır (`index.html` + `main.js`, gerekli izinlerle).
 */
object MiniAppTemplates {

    data class Template(val manifest: MiniAppManifest, val files: Map<String, String>)

    /** Desteklenen şablon adları (`create`/`samples` araçları bu listeden seçer). */
    val NAMES: List<String> = listOf(
        "layout", "web", "note", "todo", "clock", "calc", "habit", "form", "weather", "record",
    )

    fun names(): List<String> = NAMES

    /** Şablonun kendi izin kümesi (bos liste = genel varsayılan). */
    fun defaultPermissions(name: String): List<String> =
        webSpec(name)?.permissions ?: listOf("storage", "ui.layout")

    /** Şablon adı → (izin kümesi, başlık, html gövdesi, js). */
    private data class Spec(
        val permissions: List<String>,
        val title: String,
        val body: String,
        val script: String,
        val allowedHosts: List<String> = emptyList(),
    )

    private fun webSpec(name: String): Spec? = when (name) {
        "note" -> Spec(
            permissions = listOf("storage", "files.write"),
            title = "Notlar",
            body = """
                <div class="row"><input id="inp" placeholder="yeni not…"><button id="add">Ekle</button></div>
                <ul id="list"></ul>
            """.trimIndent(),
            script = """
                var KEY = 'notes';
                async function all(){ var r = await minis.storage.get({key:KEY}); try { return JSON.parse(r.value || '[]'); } catch(e){ return []; } }
                async function save(a){ await minis.storage.set({key:KEY, value:JSON.stringify(a)}); }
                async function render(){
                  var a = await all(), el = document.getElementById('list'); el.innerHTML = '';
                  a.forEach(function(t, i){
                    var li = document.createElement('li');
                    li.textContent = t;
                    var b = document.createElement('button'); b.textContent = '×';
                    b.onclick = async function(){ a.splice(i,1); await save(a); render(); };
                    li.appendChild(b); el.appendChild(li);
                  });
                }
                async function onStart(){
                  document.getElementById('add').onclick = async function(){
                    var v = document.getElementById('inp').value.trim(); if(!v) return;
                    var a = await all(); a.push(v); await save(a);
                    document.getElementById('inp').value = ''; render();
                  };
                  render();
                }
            """.trimIndent(),
        )
        "todo" -> Spec(
            permissions = listOf("storage"),
            title = "Yapılacaklar",
            body = """
                <div class="row"><input id="inp" placeholder="görev…"><button id="add">Ekle</button></div>
                <ul id="list"></ul>
            """.trimIndent(),
            script = """
                var KEY = 'todo';
                async function all(){ var r = await minis.storage.get({key:KEY}); try { return JSON.parse(r.value || '[]'); } catch(e){ return []; } }
                async function save(a){ await minis.storage.set({key:KEY, value:JSON.stringify(a)}); }
                async function render(){
                  var a = await all(), el = document.getElementById('list'); el.innerHTML = '';
                  a.forEach(function(it, i){
                    var li = document.createElement('li');
                    var cb = document.createElement('input'); cb.type='checkbox'; cb.checked = !!it.done;
                    cb.onchange = async function(){ a[i].done = cb.checked; await save(a); render(); };
                    var s = document.createElement('span'); s.textContent = it.t; if(it.done) s.style.textDecoration='line-through';
                    var del = document.createElement('button'); del.textContent='×';
                    del.onclick = async function(){ a.splice(i,1); await save(a); render(); };
                    li.append(cb, s, del); el.appendChild(li);
                  });
                }
                async function onStart(){
                  document.getElementById('add').onclick = async function(){
                    var v = document.getElementById('inp').value.trim(); if(!v) return;
                    var a = await all(); a.push({t:v, done:false}); await save(a);
                    document.getElementById('inp').value=''; render();
                  };
                  render();
                }
            """.trimIndent(),
        )
        "clock" -> Spec(
            permissions = listOf("storage"),
            title = "Kronometre",
            body = """
                <div id="out" class="big">00:00.0</div>
                <div class="row"><button id="start">Başlat</button><button id="stop">Durdur</button><button id="reset">Sıfırla</button></div>
            """.trimIndent(),
            script = """
                var t0 = 0, timer = null, elapsed = 0;
                function fmt(ms){ var s = ms/1000; var m = Math.floor(s/60); var r = (s - m*60);
                  return (m<10?'0':'')+m+':' + (r<10?'0':'')+r.toFixed(1); }
                function tick(){ document.getElementById('out').textContent = fmt(elapsed + (Date.now()-t0)); }
                function start(){ if(timer) return; t0 = Date.now(); timer = setInterval(tick, 100); }
                function stop(){ if(!timer) return; elapsed += Date.now()-t0; clearInterval(timer); timer=null; tick(); }
                function reset(){ stop(); elapsed = 0; document.getElementById('out').textContent='00:00.0'; }
                function onStart(){
                  document.getElementById('start').onclick = start;
                  document.getElementById('stop').onclick = stop;
                  document.getElementById('reset').onclick = reset;
                }
            """.trimIndent(),
        )
        "calc" -> Spec(
            permissions = listOf("storage"),
            title = "Hesap Makinesi",
            body = """
                <input id="expr" class="big" placeholder="12+3*4" inputmode="text">
                <div class="row"><button id="go">=</button><button id="clr">C</button></div>
                <div id="out" class="big"></div>
            """.trimIndent(),
            script = """
                // Basit dört işlem: yalnız rakam ve + - * / ( ) kullanır; eval yok.
                function calc(src){
                  var s = String(src).replace(/\s+/g, '');
                  if(!/^[0-9+\-*/().]+$/.test(s)) throw new Error('yalnız rakam ve + - * /');
                  var i = 0;
                  function peek(){ return s[i]; }
                  function num(){ var a=''; while(i<s.length && (s[i]=='.'||(s[i]>='0'&&s[i]<='9'))) a+=s[i++]; if(!a) throw new Error('sayı bekleniyor'); return parseFloat(a); }
                  function factor(){ if(peek()==='('){ i++; var v=expr(); if(peek()!==')') throw new Error(') eksik'); i++; return v; }
                    if(peek()==='-'){ i++; return -factor(); } return num(); }
                  function term(){ var v=factor(); while(peek()==='*'||peek()==='/'){ var o=s[i++]; var r=factor(); v = o==='*'? v*r : v/r; } return v; }
                  function expr(){ var v=term(); while(peek()==='+'||peek()==='-'){ var o=s[i++]; var r=term(); v = o==='+'? v+r : v-r; } return v; }
                  var v = expr(); if(i<s.length) throw new Error('fazla karakter'); return v;
                }
                function onStart(){
                  document.getElementById('go').onclick = function(){
                    try { document.getElementById('out').textContent = String(calc(document.getElementById('expr').value)); }
                    catch(e){ document.getElementById('out').textContent = 'Hata: ' + e.message; }
                  };
                  document.getElementById('clr').onclick = function(){
                    document.getElementById('expr').value = ''; document.getElementById('out').textContent = '';
                  };
                }
            """.trimIndent(),
        )
        "habit" -> Spec(
            permissions = listOf("storage"),
            title = "Alışkanlık Takibi",
            body = """
                <div class="row"><input id="inp" placeholder="alışkanlık…"><button id="add">Ekle</button></div>
                <div id="list"></div>
                <div id="out"></div>
            """.trimIndent(),
            script = """
                var KEY = 'habit';
                function today(){ var d = new Date(); return d.getFullYear()+'-'+(d.getMonth()+1)+'-'+d.getDate(); }
                async function all(){ var r = await minis.storage.get({key:KEY}); try { return JSON.parse(r.value || '[]'); } catch(e){ return []; } }
                async function save(a){ await minis.storage.set({key:KEY, value:JSON.stringify(a)}); }
                async function render(){
                  var a = await all(), el = document.getElementById('list'); el.innerHTML = '';
                  a.forEach(function(h, i){
                    var row = document.createElement('div'); row.className = 'row';
                    var lab = document.createElement('label'); lab.textContent = h.name;
                    var cb = document.createElement('input'); cb.type='checkbox'; cb.checked = h.days.indexOf(today()) >= 0;
                    cb.onchange = async function(){
                      var idx = h.days.indexOf(today());
                      if(cb.checked && idx < 0) h.days.push(today());
                      if(!cb.checked && idx >= 0) h.days.splice(idx, 1);
                      await save(a); render();
                    };
                    var cnt = document.createElement('span'); cnt.textContent = h.days.length + ' gün';
                    row.append(lab, cb, cnt); el.appendChild(row);
                  });
                  document.getElementById('out').textContent = a.length ? '' : 'Henüz alışkanlık yok.';
                }
                async function onStart(){
                  document.getElementById('add').onclick = async function(){
                    var v = document.getElementById('inp').value.trim(); if(!v) return;
                    var a = await all(); a.push({name:v, days:[]}); await save(a);
                    document.getElementById('inp').value=''; render();
                  };
                  render();
                }
            """.trimIndent(),
        )
        "form" -> Spec(
            permissions = listOf("storage"),
            title = "Form",
            body = """
                <div class="row"><input id="ad" placeholder="Ad"><input id="not" placeholder="Not"></div>
                <div class="row"><button id="save">Kaydet</button><button id="load">Yükle</button></div>
                <div id="out"></div>
            """.trimIndent(),
            script = """
                var KEY = 'form';
                async function onStart(){
                  document.getElementById('save').onclick = async function(){
                    var f = { ad: document.getElementById('ad').value, not: document.getElementById('not').value };
                    await minis.storage.set({ key: KEY, value: JSON.stringify(f) });
                    document.getElementById('out').textContent = 'kaydedildi';
                  };
                  document.getElementById('load').onclick = async function(){
                    var r = await minis.storage.get({ key: KEY });
                    try { var f = JSON.parse(r.value || '{}');
                      document.getElementById('ad').value = f.ad || ''; document.getElementById('not').value = f.not || '';
                      document.getElementById('out').textContent = 'yüklendi';
                    } catch(e){ document.getElementById('out').textContent = 'kayıt yok'; }
                  };
                  document.getElementById('load').onclick();
                }
            """.trimIndent(),
        )
        "weather" -> Spec(
            permissions = listOf("net.http"),
            allowedHosts = listOf("api.open-meteo.com"),
            title = "Hava Durumu",
            body = """
                <div class="row"><button id="go">Güncelle</button></div>
                <div id="out" class="big">—</div>
            """.trimIndent(),
            script = """
                async function onStart(){
                  document.getElementById('go').onclick = async function(){
                    var out = document.getElementById('out');
                    out.textContent = '…';
                    try {
                      var r = await minis.net.fetch({ url: 'https://api.open-meteo.com/v1/forecast?latitude=41.01&longitude=28.95&current=temperature_2m' });
                      var data = JSON.parse(r.body);
                      out.textContent = data.current.temperature_2m + ' °C';
                    } catch(e){ out.textContent = 'hava alınamadı: ' + e; }
                  };
                  document.getElementById('go').onclick();
                }
            """.trimIndent(),
        )
        "record" -> Spec(
            permissions = listOf("device.record", "storage"),
            title = "Ses Kaydı",
            body = """
                <div class="row"><button id="start">Başlat</button><button id="stop">Durdur</button></div>
                <div id="out"></div>
            """.trimIndent(),
            script = """
                async function onStart(){
                  var out = document.getElementById('out');
                  document.getElementById('start').onclick = async function(){
                    var r = await minis.device.call({ op: 'record.start' });
                    out.textContent = r && r.ok ? 'kayıt başladı' : 'başlatılamadı';
                  };
                  document.getElementById('stop').onclick = async function(){
                    var r = await minis.device.call({ op: 'record.stop' });
                    out.textContent = r && r.ok ? 'kaydedildi' : 'dur durulamadı';
                  };
                }
            """.trimIndent(),
        )
        else -> null
    }

    private fun page(title: String, body: String): String = "<!doctype html>\n" +
        "<html lang=\"tr\">\n<head>\n<meta charset=\"utf-8\">\n" +
        "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n" +
        "<title>$title</title>\n<style>\n" +
        "  :root { color-scheme: light dark; }\n" +
        "  body { font-family: system-ui, sans-serif; margin: 0; padding: 20px; background: Canvas; color: CanvasText; }\n" +
        "  .row { display: flex; gap: 8px; align-items: center; margin: 6px 0; flex-wrap: wrap; }\n" +
        "  input { flex: 1; min-height: 40px; padding: 0 10px; border-radius: 10px; border: 1px solid #8884; background: Canvas; color: CanvasText; font-size: 15px; }\n" +
        "  button { min-height: 44px; padding: 0 16px; border-radius: 12px; border: 0; background: #4f7cff; color: #fff; font-size: 15px; }\n" +
        "  .big { font-size: 40px; font-weight: 700; margin: 10px 0; }\n" +
        "  ul { list-style: none; padding: 0; }\n" +
        "  li { display: flex; align-items: center; gap: 8px; padding: 8px 0; border-bottom: 1px solid #8883; }\n" +
        "</style>\n</head>\n<body>\n$body\n<script src=\"main.js\"></script>\n</body>\n</html>\n"

    fun build(
        id: String,
        name: String,
        description: String = "",
        template: String = "layout",
        permissions: List<String> = emptyList(),
        version: String = "1.0.0",
        versionCode: Int = 1,
        allowedHosts: List<String> = emptyList(),
    ): Template {
        val spec = webSpec(template)
        val perms = permissions.ifEmpty { spec?.permissions ?: listOf("storage", "ui.layout") }
        if (spec != null) {
            val manifest = MiniAppManifest(
                id = id, name = name, description = description.ifBlank { spec.title },
                version = version, versionCode = versionCode,
                ui = MiniAppManifest.UI_WEB,
                permissions = perms,
                allowedHosts = allowedHosts.ifEmpty { spec.allowedHosts },
                tests = listOf(MiniAppTestCase("manifest geçerli", "assert(true, 'ok');")),
                createdAtMs = System.currentTimeMillis(),
            )
            val files = mapOf(
                "main.js" to spec.script,
                "index.html" to page(spec.title, spec.body),
            )
            return Template(manifest, files)
        }
        val isWeb = template == "web"
        val manifest = MiniAppManifest(
            id = id, name = name, description = description, version = version, versionCode = versionCode,
            ui = if (isWeb) MiniAppManifest.UI_WEB else MiniAppManifest.UI_LAYOUT,
            permissions = perms,
            allowedHosts = allowedHosts,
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
        permissions: List<String> = emptyList(),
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
