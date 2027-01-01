package com.openminis.app.miniapp.platform

import android.content.Context
import com.openminis.app.miniapp.MiniAppStorage
import org.mozilla.javascript.BaseFunction
import org.mozilla.javascript.ClassShutter
import org.mozilla.javascript.Context as JsContext
import org.mozilla.javascript.ContextFactory
import org.mozilla.javascript.Function
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject

/**
 * [T-miniapp-platform] Rhino tabanlı headless JS çalışma zamanı.
 *
 * İki yerde kullanılır:
 *  1. `layout` UI'lı MiniApp'ler: Compose renderer etkileşimleri `onAction(id, value)`
 *     ile buraya gelir; main.js senkron `minis.*` API'siyle state/layout günceller.
 *  2. [MiniAppTestRunner]: main.js'i sahte köprüyle koşup testleri doğrular.
 *
 * İzolasyon:
 *  - Her host kendi [ContextFactory]'siyle TAZE bir Rhino Context alır (paylaşılan
 *    thread-local Context'in ClassShutter'ına dokunmaz → "Cannot overwrite existing
 *    ClassShutter" hatası oluşmaz).
 *  - ClassShutter tüm Java sınıflarına erişimi kapatır; köprü bir Java nesnesi
 *    değil saf Rhino [BaseFunction]'dır (`__host(method, argsJson)`), böylece JS
 *    hiçbir Java tipine dokunamaz.
 *  - Sonsuz döngü: instruction observer + süre sınırı ile kesilir.
 */
class MiniAppRhinoHost(
    private val context: Context,
    private val appId: String,
    private val call: (String, String) -> String,
    private val instructionLimit: Int = 40_000_000,
    private val timeLimitMs: Long = 5_000,
) {
    private val cx: JsContext = RhinoFactory().enterContext()
    private val scope: Scriptable = cx.initStandardObjects()
    private var closed = false
    private var instructions = 0
    private var deadlineNanos = 0L

    init {
        cx.setClassShutter(DenyAllShutter)
        cx.setGenerateObserverCount(true)
        cx.setInstructionObserverThreshold(200_000)
        cx.setLanguageVersion(JsContext.VERSION_ES6)
        // Java köprüsü globalleri tamamen kaldır (ClassShutter'a ek savunma).
        for (n in JAVA_GLOBALS) ScriptableObject.deleteProperty(scope, n)
        cx.evaluateString(scope, MiniAppJsShim.RHINO_SHIM, "minis-shim.js", 1, null)
        ScriptableObject.putProperty(scope, "__host", HostFn())
    }

    private companion object {
        val JAVA_GLOBALS = listOf(
            "Packages", "java", "javax", "org", "com", "net", "edu",
            "JavaAdapter", "importClass", "importPackage", "getClass",
        )
    }

    /** JS'ten çağrılan köprü: `__host(method, argsJson) -> string`. */
    private inner class HostFn : BaseFunction() {
        override fun call(cx: JsContext, scope: Scriptable, thisObj: Scriptable, args: Array<Any?>): Any {
            val method = if (args.isNotEmpty() && args[0] != null) JsContext.toString(args[0]) else ""
            val argsJson = if (args.size > 1 && args[1] != null) JsContext.toString(args[1]) else "{}"
            return call.invoke(method, argsJson.ifBlank { "{}" })
        }

        override fun getFunctionName(): String = "__host"
    }

    private object DenyAllShutter : ClassShutter {
        override fun visibleToScripts(fullClassName: String?): Boolean = false
    }

    /**
     * Taze Context üreten fabrika; instruction observer ile CPU sınırı uygular.
     * Her host kendi fabrikasını kullanır (observer durumunu paylaşmamak için).
     */
    private inner class RhinoFactory : ContextFactory() {
        override fun makeContext(): JsContext = super.makeContext().also {
            // [FIX-rhino-interpreted] ART, Rhino'nun ürettiği JVM .class bayt kodunu
            // yükleyemiyor: "can't load this type of class file" → `miniapp test`
            // eylemi ve Rhino tabanlı layout çalışma zamanı her çağrıda düşüyordu.
            // -1 = saf yorumlayıcı kip; hiç sınıf üretilmez. Ölçüm: ContextFactory()'nin
            // varsayılanı 0 (dersel kipte sınıf üretimi yine denenir), -1 değil.
            it.optimizationLevel = -1
            it.setInstructionObserverThreshold(200_000)
        }

        override fun observeInstructionCount(cx: JsContext, instructionCount: Int) {
            instructions += instructionCount
            if (instructions > instructionLimit || System.nanoTime() > deadlineNanos) {
                throw Error("MiniApp zaman sınırı aşıldı (sonsuz döngü olabilir)")
            }
        }
    }

    fun eval(code: String, name: String = "main.js"): String? {
        if (closed) return null
        instructions = 0
        deadlineNanos = System.nanoTime() + timeLimitMs * 1_000_000L
        return runCatching {
            val r = cx.evaluateString(scope, code, name, 1, null)
            JsContext.toString(r)
        }.onFailure { lastError = it.message ?: it.toString() }.getOrNull()
    }

    var lastError: String? = null
        private set

    fun loadEntry(): Boolean {
        val m = MiniAppPlatformStore.manifest(context, appId) ?: return false
        val src = MiniAppStorage.read(context, appId, m.entry) ?: return false
        eval(src, m.entry)
        return lastError == null
    }

    fun hook(name: String, vararg args: Any?): String? {
        val fn = ScriptableObject.getProperty(scope, name)
        if (fn !is Function) return null
        instructions = 0
        deadlineNanos = System.nanoTime() + timeLimitMs * 1_000_000L
        return runCatching {
            val jsArgs = args.map { JsContext.javaToJS(it, scope) }.toTypedArray()
            JsContext.toString(fn.call(cx, scope, scope, jsArgs))
        }.onFailure { lastError = it.message ?: it.toString() }.getOrNull()
    }

    fun hasFunction(name: String): Boolean = ScriptableObject.getProperty(scope, name) is Function

    fun close() {
        if (closed) return
        closed = true
        runCatching { JsContext.exit() }
    }
}

/** [T-miniapp-platform] WebView'da `window.minis` (async, Promise) yapısını kuran shim. */
object MiniAppJsShim {
    const val ANDROID_BRIDGE_NAME = "MinisHost"

    /** WebView: `MinisHost.call(method, argsJson)` senkron; Promise sarmalayıcı + olay döngüsü. */
    val WEB_SHIM: String = """
(function(){
  if (window.minis) return;
  var bridge = window.$ANDROID_BRIDGE_NAME;
  function raw(method, args){ try { return JSON.parse(bridge.call(method, JSON.stringify(args||{}))); } catch(e){ return {ok:false,error:String(e)}; } }
  function wrap(method){ return function(args){
    return new Promise(function(resolve, reject){
      var r = raw(method, args||{});
      if (r && r.ok) resolve(r.data); else reject(new Error((r&&r.error)||'çağrı başarısız'));
    });
  };}
  var listeners = {};
  var timers = [];
  var api = {
    info: wrap('info'),
    permissions: { granted: wrap('permissions.granted'), has: wrap('permissions.has') },
    storage: { get: wrap('storage.get'), set: wrap('storage.set'), remove: wrap('storage.remove'), keys: wrap('storage.keys'), clear: wrap('storage.clear') },
    files: { list: wrap('files.list'), read: wrap('files.read'), write: wrap('files.write'), delete: wrap('files.delete'), exists: wrap('files.exists'), mkdir: wrap('files.mkdir'), info: wrap('files.info'), size: wrap('files.size'), readChunk: wrap('files.readChunk'), append: wrap('files.append') },
    net: { fetch: wrap('net.fetch'), abort: wrap('net.abort') },
    device: {
      call: wrap('device.call'),
      record: { start: function(a){ return wrap('device.call')(Object.assign({op:'record.start'}, a||{})); }, stop: function(){ return wrap('device.call')({op:'record.stop'}); } },
      audio: { play: function(p){ return wrap('device.call')({op:'audio.play', path:p}); }, stop: function(){ return wrap('device.call')({op:'audio.stop'}); } },
      photos: function(a){ return wrap('device.call')(Object.assign({op:'photos'}, a||{})); }
    },
    ui: { setLayout: wrap('ui.setLayout'), getLayout: wrap('ui.getLayout'), patch: wrap('ui.patch'), unpatch: wrap('ui.unpatch'), toast: wrap('ui.toast'), theme: wrap('ui.theme') },
    events: {
      on: function(topic, fn){ listeners[topic] = listeners[topic] || []; listeners[topic].push(fn); ensurePolling(); return wrap('events.on')({topic:topic}); },
      off: function(topic, fn){ if(listeners[topic]){ listeners[topic] = listeners[topic].filter(function(f){return f!==fn}); } return wrap('events.off')({topic:topic}); },
      once: function(topic, fn){ var self=this; var w=function(e){ self.off(topic,w); fn(e); }; return self.on(topic,w); },
      poll: wrap('events.poll')
    },
    bus: { publish: wrap('bus.publish') },
    notify: wrap('notify.send'),
    widget: { set: wrap('widget.set') },
    log: wrap('log'),
    state: { save: wrap('state.save'), load: wrap('state.load') },
    crash: wrap('crash.report'),
    i18n: { t: wrap('i18n.t') },
    background: { start: wrap('background.start'), stop: wrap('background.stop') },
    setTimeout: function(fn, ms){ return setTimeout(fn, ms); },
    setInterval: function(fn, ms){ return setInterval(fn, ms); },
    clearTimeout: function(id){ clearTimeout(id); },
    clearInterval: function(id){ clearInterval(id); }
  };
  window.minis = api;
  window.addEventListener('error', function(ev){ try { api.crash({message:(ev.message||'error')+' @'+(ev.filename||'')+':'+(ev.lineno||0)}); } catch(e){} });
  window.addEventListener('unhandledrejection', function(ev){ try { api.crash({message:'promise: '+String(ev.reason && ev.reason.message || ev.reason)}); } catch(e){} });
  var polling = false, pollTimer = null, pollGap = 800;
  var POLL_MIN = 800, POLL_MAX = 30000;
  function hasListeners(){
    for (var k in listeners) { if (listeners[k] && listeners[k].length) return true; }
    return false;
  }
  function pollOnce(){
    pollTimer = null;
    if (polling || !bridge || !hasListeners()) { pollGap = POLL_MIN; return; }
    polling = true;
    var got = false;
    try {
      var r = raw('events.poll', {});
      if (r && r.ok && r.data && r.data.events) {
        got = r.data.events.length > 0;
        r.data.events.forEach(function(ev){
          var fns = listeners[ev.topic] || [];
          fns.forEach(function(f){ try { f(ev); } catch(e){ api.crash({message:'event handler: '+String(e.message||e)}); } });
        });
      }
    } catch(e){} finally { polling = false; }
    // [FIX-events-poll-backoff] Eskiden kosulsuz setInterval(800): dinleyici yokken de
    // saniyede ~1.25 kopru cagrisi (cihazda olculdu: 2286 cagri birikti). Artik: dinleyici
    // yoksa dongu kurulmaz; olay geldikce 800ms, bos donusde ikiye katlanip 30s'de durur.
    pollGap = got ? POLL_MIN : Math.min(POLL_MAX, pollGap * 2);
    pollTimer = setTimeout(pollOnce, pollGap);
  }
  function ensurePolling(){
    if (pollTimer !== null || polling) return;
    pollGap = POLL_MIN;
    pollTimer = setTimeout(pollOnce, 0);
  }
  // yaşam döngüsü kancalarını köprü çağırabilsin diye global erişim
  window.__minisHook = function(name){
    try { if (typeof window[name] === 'function') { window[name](); } } catch(e){ api.crash({message:'hook '+name+': '+String(e.message||e)}); }
  };
  window.minis.ready = true;
})();
    """.trimIndent()

    /** Rhino (senkron, layout/test çalışma zamanı). */
    val RHINO_SHIM: String = """
var console = {
  log: function(){ __host('log', JSON.stringify({level:'info', message: Array.prototype.slice.call(arguments).join(' ')})); },
  warn: function(){ __host('log', JSON.stringify({level:'warn', message: Array.prototype.slice.call(arguments).join(' ')})); },
  error: function(){ __host('log', JSON.stringify({level:'error', message: Array.prototype.slice.call(arguments).join(' ')})); },
  debug: function(){ __host('log', JSON.stringify({level:'debug', message: Array.prototype.slice.call(arguments).join(' ')})); }
};
function __m(method, args){
  var r = JSON.parse(__host(method, JSON.stringify(args||{})));
  if (!r.ok) throw new Error(r.error || 'çağrı başarısız: ' + method);
  return r.data;
}
var minis = {
  info: function(){ return __m('info', {}); },
  permissions: { granted: function(){ return __m('permissions.granted', {}).granted; }, has: function(k){ return __m('permissions.has', {key:k}).granted; } },
  storage: {
    get: function(k){ var v = __m('storage.get', {key:k}).value; return v === null ? undefined : (typeof v === 'string' ? v : String(v)); },
    set: function(k, v){ return __m('storage.set', {key:k, value:v}); },
    remove: function(k){ return __m('storage.remove', {key:k}); },
    keys: function(){ return __m('storage.keys', {}).keys; },
    clear: function(){ return __m('storage.clear', {}); }
  },
  files: {
    list: function(dir){ return __m('files.list', {dir:dir||''}).files; },
    read: function(p){ return __m('files.read', {path:p}).body; },
    write: function(p, b){ return __m('files.write', {path:p, body:b}); },
    delete: function(p){ return __m('files.delete', {path:p}); },
    exists: function(p){ return __m('files.exists', {path:p}).exists; },
    mkdir: function(p){ return __m('files.mkdir', {path:p}); },
    info: function(p){ return __m('files.info', {path:p}); },
    size: function(p){ return __m('files.size', {path:p}).bytes; },
    readChunk: function(p, o, s){ return __m('files.readChunk', {path:p, offset:o||0, size:s||65536}); },
    append: function(p, c){ return __m('files.append', {path:p, chunk:c}); }
  },
  net: { fetch: function(o){ return __m('net.fetch', o); } },
  device: {
    call: function(op, a){ a = a || {}; a.op = op; return __m('device.call', a); },
    record: { start: function(a){ a = a || {}; a.op = 'record.start'; return __m('device.call', a); }, stop: function(){ return __m('device.call', {op:'record.stop'}); } },
    audio: { play: function(p){ return __m('device.call', {op:'audio.play', path:p}); }, stop: function(){ return __m('device.call', {op:'audio.stop'}); } },
    photos: function(a){ a = a || {}; a.op = 'photos'; return __m('device.call', a); }
  },
  ui: {
    setLayout: function(layout){ return __m('ui.setLayout', {layout: (typeof layout === 'string' ? layout : JSON.stringify(layout))}); },
    getLayout: function(){ return __m('ui.getLayout', {}).layout; },
    toast: function(t){ return __m('ui.toast', {text:t}); },
    theme: function(){ return __m('ui.theme', {}); }
  },
  events: {
    on: function(t){ return __m('events.on', {topic:t}); },
    off: function(t){ return __m('events.off', {topic:t||''}); },
    poll: function(){ return __m('events.poll', {}).events; }
  },
  bus: { publish: function(topic, payload, to){ return __m('bus.publish', {topic:topic, payload: JSON.stringify(payload), to: to||''}); } },
  notify: function(o){ return __m('notify.send', o); },
  widget: { set: function(text, title){ return __m('widget.set', {text:text, title:title||''}); } },
  state: { save: function(s){ return __m('state.save', {state:s}); }, load: function(){ var s = __m('state.load', {}).state; return s === null ? undefined : s; } },
  crash: function(m){ return __m('crash.report', {message:String(m)}); },
  i18n: { t: function(key, fallback){ return __m('i18n.t', {key:key, fallback: fallback||''}).text; } },
  background: { start: function(minutes){ return __m('background.start', {minutes: minutes||15}); }, stop: function(){ return __m('background.stop', {}); } },
  log: function(msg, level){ return __m('log', {level: level||'info', message: String(msg)}); }
};
    """.trimIndent()
}
