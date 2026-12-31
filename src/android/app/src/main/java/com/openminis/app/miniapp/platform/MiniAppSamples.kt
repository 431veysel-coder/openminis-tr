package com.openminis.app.miniapp.platform

import android.content.Context

/**
 * [T-miniapp-platform] Mağaza kataloğu + 6 örnek MiniApp.
 *
 * Hepsi `layout` UI'lıdır (JSON→Compose, Rhino JS): manifest + main.js.
 * Örnekler platformun temel yeteneklerini gösterir: storage, listeler,
 * textfield, switch, ağ (hava durumu), cihaz aracı (alarm) ve testler.
 */
object MiniAppSamples {

    data class Item(
        val id: String,
        val name: String,
        val desc: String,
        val category: String,
        val permissions: List<String>,
    )

    val CATALOG = listOf(
        Item("sample-notes", "Notlar", "Hızlı not ekle/sil; kalıcı depolama örneği.", "Üretkenlik", listOf("storage", "ui.layout")),
        Item("sample-counter", "Sayaç", "Artır/azalt/sıfırla; state saklama.", "Araçlar", listOf("storage", "ui.layout")),
        Item("sample-weather", "Hava Durumu", "Open-Meteo ile anlık hava; ağ izni örneği.", "Yaşam", listOf("storage", "net.http", "ui.layout")),
        Item("sample-reminder", "Hatırlatıcı", "Dakika sonra alarm + bildirim; cihaz aracı örneği.", "Üretkenlik", listOf("storage", "device.alarm", "device.notification", "ui.layout")),
        Item("sample-pomodoro", "Pomodoro", "25/5 dakika odak zamanlayıcısı.", "Üretkenlik", listOf("storage", "ui.layout")),
        Item("sample-tasks", "Görev Listesi", "Yapılacaklar listesi; switch/list örneği.", "Üretkenlik", listOf("storage", "ui.layout")),
    )

    fun item(id: String): Item? = CATALOG.firstOrNull { it.id == id }

    fun manifest(item: Item): MiniAppManifest = MiniAppManifest(
        id = item.id,
        name = item.name,
        version = "1.0.0",
        versionCode = 1,
        description = item.desc,
        author = "Minis X Ultra",
        ui = MiniAppManifest.UI_LAYOUT,
        category = item.category,
        permissions = item.permissions,
        allowedHosts = if (item.id == "sample-weather") listOf("api.open-meteo.com") else emptyList(),
        tests = TESTS[item.id].orEmpty().map { MiniAppTestCase(it.first, it.second) },
        createdAtMs = 1_700_000_000_000L,
    )

    fun source(id: String): String = SOURCES[id] ?: ""

    /**
     * [T-miniapp-04-kalan] Mağaza imza durumu — **gerçek** HMAC doğrulaması.
     * Kurulu örnekte diskteki `main.js` ile kayıttaki `packageHash` (HMAC)
     * karşılaştırılır; dosya değiştirilmişse "GEÇERSİZ" döner.
     */
    fun signatureState(context: Context, id: String): String {
        val rec = MiniAppPlatformStore.get(context, id) ?: return "kurulu değil — kurulumda imzalanır"
        val body = com.openminis.app.miniapp.MiniAppStorage.read(context, id, "main.js") ?: return "kod dosyası yok"
        val ok = MiniAppPackage.verifyFiles(context, mapOf("main.js" to body), rec.packageHash)
        return if (ok) "geçerli (HMAC-SHA256)" else "GEÇERSİZ — dosyalar değişmiş olabilir"
    }

    /** Tek örneği kurar (idempotent) — kurulum kaydı cihaz HMAC'iyle imzalanır. */
    fun install(context: Context, id: String, approvePermissions: Boolean = true): Boolean {
        val it = item(id) ?: return false
        val m = manifest(it)
        if (m.validate().isNotEmpty()) return false
        val files = mapOf("main.js" to source(id))
        val sig = MiniAppPackage.signFiles(context, files)
        val existing = MiniAppPlatformStore.get(context, id)
        if (existing == null) MiniAppPlatformStore.install(context, m, files, "store", sig, approvePermissions)
        else MiniAppPlatformStore.update(context, m, files, approvePermissions, sig)
        return true
    }

    fun installAll(context: Context): Int = CATALOG.count { install(context, it.id) }

    private val TESTS: Map<String, List<Pair<String, String>>> = mapOf(
        "sample-notes" to listOf(
            "not eklenir" to "onStart(); onAction('draft','merhaba'); onAction('add'); var l=minis.ui.getLayout(); assertEqual(l.body[2].items.length, 1); assertEqual(l.body[2].items[0].title,'merhaba');",
            "not silinir" to "minis.storage.set('notes','[]'); onStart(); onAction('draft','x'); onAction('add'); onAction('del:0'); var l=minis.ui.getLayout(); assertEqual(l.body[2].items.length, 0);",
        ),
        "sample-counter" to listOf(
            "artır/azalt" to "minis.storage.remove('count'); onStart(); onAction('inc'); onAction('inc'); onAction('dec'); var l=minis.ui.getLayout(); assertEqual(l.body[0].text, '1');",
        ),
        "sample-weather" to listOf(
            "hava çizilir" to "onStart(); var l=minis.ui.getLayout(); assert(l.body.length >= 2); assert(l.title.indexOf('Hava') === 0);",
        ),
        "sample-reminder" to listOf(
            "alarm kurulur" to "minis.storage.set('reminders','[]'); onStart(); onAction('label','ilaç'); onAction('minutes','2'); onAction('set'); var l=minis.ui.getLayout(); assertEqual(l.body[3].items.length, 1);",
        ),
        "sample-pomodoro" to listOf(
            "başlat/bitir" to "minis.storage.remove('pomo'); onStart(); onAction('start25'); assert(minis.storage.get('pomo') !== undefined); onAction('stop'); assertEqual(minis.storage.get('pomo'), 'idle');",
        ),
        "sample-tasks" to listOf(
            "görev ekle/tamamla" to "minis.storage.set('tasks','[]'); onStart(); onAction('draft','süt al'); onAction('add'); onAction('t:0'); var t=JSON.parse(minis.storage.get('tasks')); assertEqual(t[0].done, true);",
        ),
    )

    private val SOURCES: Map<String, String> = mapOf(
        "sample-notes" to """
var KEY='notes';
function load(){ try { return JSON.parse(minis.storage.get(KEY)||'[]'); } catch(e){ return []; } }
function save(l){ minis.storage.set(KEY, JSON.stringify(l)); }
var draft='';
function render(){
  var notes=load();
  minis.ui.setLayout({title:'Notlar', body:[
    {type:'textfield', id:'draft', label:'Yeni not', placeholder:'Bir şey yaz…'},
    {type:'button', id:'add', label:'Ekle'},
    {type:'list', id:'list', items: notes.map(function(n,i){ return {id:'del:'+i, title:n, subtitle:'Silmek için dokun', trailing:'✕'}; }), empty:'Henüz not yok'}
  ]});
}
function onStart(){ render(); }
function onAction(id, value){
  if (id==='draft'){ draft=String(value||''); return; }
  if (id==='add'){ var t=draft.trim(); if(!t){ minis.ui.toast('Önce bir not yaz'); return; } var n=load(); n.unshift(t); save(n); draft=''; render(); return; }
  if (id.indexOf('del:')===0){ var i=parseInt(id.slice(4),10); var n2=load(); n2.splice(i,1); save(n2); render(); }
}
""".trimIndent(),
        "sample-counter" to """
var KEY='count';
function v(){ var s=minis.storage.get(KEY); return s ? parseInt(s,10) : 0; }
function render(){
  var c=v();
  minis.ui.setLayout({title:'Sayaç', body:[
    {type:'text', text:String(c), size:'title', align:'center'},
    {type:'badge', text: c===0 ? 'sıfır' : (c>0 ? 'pozitif' : 'negatif'), color: c>=0 ? 'success' : 'danger'},
    {type:'row', children:[
      {type:'button', id:'inc', label:'+1'},
      {type:'button', id:'dec', label:'-1'}
    ]},
    {type:'button', id:'reset', label:'Sıfırla'}
  ]});
}
function onStart(){ render(); }
function onAction(id){
  var c=v();
  if (id==='inc') c++; else if (id==='dec') c--; else if (id==='reset') c=0;
  minis.storage.set(KEY, String(c)); render();
}
""".trimIndent(),
        "sample-weather" to """
var URL='https://api.open-meteo.com/v1/forecast?latitude=41.01&longitude=28.98&current=temperature_2m,wind_speed_10m,weather_code';
function refresh(){
  try {
    var d=minis.net.fetch({url:URL, timeoutMs:8000});
    var c=JSON.parse(d.body).current;
    minis.storage.set('weather', JSON.stringify(c));
    draw(c.temperature_2m, c.wind_speed_10m, c.weather_code);
  } catch(e){
    var cached=minis.storage.get('weather');
    if (cached) { var c2=JSON.parse(cached); draw(c2.temperature_2m, c2.wind_speed_10m, c2.weather_code, 'önbellek: '+e.message); }
    else minis.ui.setLayout({title:'Hava Durumu', body:[
      {type:'text', text:'Alınamadı: '+e.message, color:'danger'},
      {type:'button', id:'refresh', label:'Yeniden dene'}
    ]});
  }
}
function draw(t, w, code, note){
  minis.ui.setLayout({title:'Hava Durumu — İstanbul', body:[
    {type:'card', title: t+'°C', text: 'Rüzgar: '+w+' km/s · Kod: '+code},
    {type:'text', text: note || 'Open-Meteo, 41.01N 28.98E', size:'small', color:'muted'},
    {type:'button', id:'refresh', label:'Yenile'}
  ]});
}
function onStart(){ refresh(); }
function onAction(id){ if (id==='refresh') refresh(); }
""".trimIndent(),
        "sample-reminder" to """
var KEY='reminders';
var label='', minutes='1';
function load(){ try { return JSON.parse(minis.storage.get(KEY)||'[]'); } catch(e){ return []; } }
function render(){
  var r=load();
  minis.ui.setLayout({title:'Hatırlatıcı', body:[
    {type:'textfield', id:'label', label:'Ne hatırlatayım?'},
    {type:'textfield', id:'minutes', label:'Kaç dakika sonra', value:minutes},
    {type:'button', id:'set', label:'Alarm kur'},
    {type:'list', items: r.map(function(x,i){ return {id:'del:'+i, title:x.label, subtitle:x.at}; }), empty:'Hatırlatıcı yok'}
  ]});
}
function onStart(){ render(); }
function onAction(id, value){
  if (id==='label'){ label=String(value||''); return; }
  if (id==='minutes'){ minutes=String(value||''); return; }
  if (id==='set'){
    var m=parseFloat(minutes);
    if (!label.trim() || !(m>0)){ minis.ui.toast('Etiket ve dakika gerekli'); return; }
    var ms=Math.round(m*60000);
    minis.device.call('alarm', {label:label, delayMs:ms});
    var r=load(); r.unshift({label:label, at:new Date(Date.now()+ms).toISOString().slice(11,16)});
    minis.storage.set(KEY, JSON.stringify(r)); label=''; render(); minis.ui.toast('Alarm kuruldu'); return;
  }
  if (id.indexOf('del:')===0){ var i=parseInt(id.slice(4),10); var r2=load(); r2.splice(i,1); minis.storage.set(KEY, JSON.stringify(r2)); render(); }
}
""".trimIndent(),
        "sample-pomodoro" to """
function state(){ return minis.storage.get('pomo') || 'idle'; }
function render(){
  var s=state();
  var label = s==='idle' ? 'Hazır' : (s==='focus' ? 'Odak: 25 dk' : 'Mola: 5 dk');
  minis.ui.setLayout({title:'Pomodoro', body:[
    {type:'badge', text: label, color: s==='focus' ? 'danger' : 'success'},
    {type:'text', text: s==='idle' ? 'Bir mod seç ve başla.' : 'Mod: '+s, color:'muted'},
    {type:'progress', value: s==='idle' ? 0 : 0.5, label:'Oturum'},
    {type:'button', id:'start25', label:'Odak 25 dk başlat'},
    {type:'button', id:'start5', label:'Mola 5 dk başlat'},
    {type:'button', id:'stop', label:'Durdur'}
  ]});
}
function onStart(){ render(); }
function onAction(id){
  if (id==='start25') minis.storage.set('pomo', 'focus');
  else if (id==='start5') minis.storage.set('pomo', 'break');
  else if (id==='stop') minis.storage.set('pomo', 'idle');
  render();
}
""".trimIndent(),
        "sample-tasks" to """
var KEY='tasks';
var draft='';
function load(){ try { return JSON.parse(minis.storage.get(KEY)||'[]'); } catch(e){ return []; } }
function save(l){ minis.storage.set(KEY, JSON.stringify(l)); }
function render(){
  var t=load();
  minis.ui.setLayout({title:'Görev Listesi', body:[
    {type:'textfield', id:'draft', label:'Yeni görev'},
    {type:'button', id:'add', label:'Ekle'},
    {type:'list', items: t.map(function(x,i){ return {id:'t:'+i, title:x.text, subtitle: x.done ? 'tamamlandı' : 'açık', trailing: x.done ? '✔' : '○'}; }), empty:'Görev yok'},
    {type:'text', text: t.filter(function(x){return !x.done;}).length + ' açık görev', size:'small', color:'muted'}
  ]});
}
function onStart(){ render(); }
function onAction(id, value){
  if (id==='draft'){ draft=String(value||''); return; }
  if (id==='add'){ var s=draft.trim(); if(!s) return; var t=load(); t.push({text:s, done:false}); save(t); draft=''; render(); return; }
  if (id.indexOf('t:')===0){ var i=parseInt(id.slice(2),10); var t2=load(); t2[i].done=!t2[i].done; save(t2); render(); }
}
""".trimIndent(),
    )
}
