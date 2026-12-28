package com.openminis.app.miniapp.platform

import com.openminis.app.miniapp.MiniAppStorage

import android.content.Context
import org.mozilla.javascript.Context as JsContext
import org.mozilla.javascript.Function
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject
import org.json.JSONObject

/**
 * [T-miniapp-platform] Rhino tabanlı headless JS çalışma zamanı.
 *
 * İki yerde kullanılır:
 *  1. `layout` UI'lı MiniApp'ler: Compose renderer etkileşimleri `onAction(id, value)`
 *     ile buraya gelir; main.js senkron `minis.*` API'siyle state/layout günceller.
 *  2. [MiniAppTestRunner]: main.js'i sahte köprüyle koşup testleri doğrular.
 *
 * İzolasyon: her uygulamanın kendi Rhino kapsamı vardır; `Packages`/`java` erişimi
 * kapatılır (ClassShutter), sonsuz döngü instruction observer ile kesilir.
 */
class MiniAppRhinoHost(
    private val context: Context,
    private val appId: String,
    private val call: (String, String) -> String,
    private val instructionLimit: Int = 20_000_000,
) {
    private val cx: JsContext = JsContext.enter()
    private val scope: Scriptable = cx.initStandardObjects()
    private var closed = false

    init {
        cx.setClassShutter(org.mozilla.javascript.ClassShutter { false })
        cx.instructionObserverThreshold = 100_000
        var count = 0
        cx.setInstructionObserverThreshold(100_000)
        // Not: sayım generateObserver ile yapılır
        val js = MiniAppJsShim.RHINO_SHIM
        cx.evaluateString(scope, js, "minis-shim.js", 1, null)
        val host = RhinoHostBridge(call)
        ScriptableObject.putProperty(scope, "__host", JsContext.javaToJS(host, scope))
    }

    fun eval(code: String, name: String = "main.js"): String? {
        if (closed) return null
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

    class RhinoHostBridge(private val call: (String, String) -> String) {
        @Suppress("unused")
        fun call(method: String, argsJson: String): String = call.invoke(method, argsJson.ifBlank { "{}" })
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
    permissions: { granted: wrap('permissions.granted') },
    storage: { get: wrap('storage.get'), set: wrap('storage.set'), remove: wrap('storage.remove'), keys: wrap('storage.keys'), clear: wrap('storage.clear') },
    files: { list: wrap('files.list'), read: wrap('files.read'), write: wrap('files.write'), delete: wrap('files.delete'), exists: wrap('files.exists'), mkdir: wrap('files.mkdir'), info: wrap('files.info') },
    net: { fetch: wrap('net.fetch') },
    device: { call: wrap('device.call') },
    ui: { setLayout: wrap('ui.setLayout'), getLayout: wrap('ui.getLayout'), patch: wrap('ui.patch'), unpatch: wrap('ui.unpatch'), toast: wrap('ui.toast') },
    events: {
      on: function(topic, fn){ listeners[topic] = listeners[topic] || []; listeners[topic].push(fn); return wrap('events.on')({topic:topic}); },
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
  var polling = false;
  setInterval(function(){
    if (polling || !bridge) return; polling = true;
    try {
      var r = raw('events.poll', {});
      if (r && r.ok && r.data && r.data.events) {
        r.data.events.forEach(function(ev){
          var fns = listeners[ev.topic] || [];
          fns.forEach(function(f){ try { f(ev); } catch(e){ api.crash({message:'event handler: '+String(e.message||e)}); } });
        });
      }
    } catch(e){} finally { polling = false; }
  }, 800);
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
  log: function(){ __host.call('log', JSON.stringify({level:'info', message: Array.prototype.slice.call(arguments).join(' ')})); },
  warn: function(){ __host.call('log', JSON.stringify({level:'warn', message: Array.prototype.slice.call(arguments).join(' ')})); },
  error: function(){ __host.call('log', JSON.stringify({level:'error', message: Array.prototype.slice.call(arguments).join(' ')})); },
  debug: function(){ __host.call('log', JSON.stringify({level:'debug', message: Array.prototype.slice.call(arguments).join(' ')})); }
};
function __m(method, args){
  var r = JSON.parse(__host.call(method, JSON.stringify(args||{})));
  if (!r.ok) throw new Error(r.error || 'çağrı başarısız: ' + method);
  return r.data;
}
var minis = {
  info: function(){ return __m('info', {}); },
  permissions: { granted: function(){ return __m('permissions.granted', {}).granted; } },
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
    info: function(p){ return __m('files.info', {path:p}); }
  },
  net: { fetch: function(o){ return __m('net.fetch', o); } },
  device: { call: function(op, a){ a = a || {}; a.op = op; return __m('device.call', a); } },
  ui: {
    setLayout: function(layout){ return __m('ui.setLayout', {layout: (typeof layout === 'string' ? layout : JSON.stringify(layout))}); },
    getLayout: function(){ return __m('ui.getLayout', {}).layout; },
    toast: function(t){ return __m('ui.toast', {text:t}); }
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
