# MiniApp Platformu (derlemesiz ikinci uygulama ekosistemi)

Bu belge `feat/miniapp-platform` dalında eklenen MiniApp platformunu anlatır.
Önceki katman (`miniapp/MiniAppStore`, `MiniAppBridge`, `uipatch/`) korunur;
platform onun üzerine **manifest + izin + paketleme + JSON→Compose UI + yaşam
döngüsü + test çerçevesi + mağaza/yönetici** ekler.

## 1. MiniApp nedir

Bir MiniApp; `manifest.json` + `main.js` (+ `ui: "web"` ise `index.html`,
`assets/`) ve `data/` altındaki verisinden oluşur ve
`files/miniapps/web/<id>/` altında yaşar. İki UI modu vardır:

| Mod | Arayüz | JS çalışma zamanı |
|---|---|---|
| `layout` | JSON layout → Compose bileşen kütüphanesi | Rhino (headless, senkron `minis.*`) |
| `web` | `index.html` (WebView, güvenli asset kökeni) | WebView JS, Promise `window.minis` + `MinisHost` köprüsü |

`manifest.json` alanları: `id`, `name`, `version`, `versionCode`, `description`,
`author`, `ui`, `entry`, `html`, `icon`, `category`, `permissions`,
`background`, `migrations` (`{"2":"..."}`), `tests` (`[{name, code}]`),
`allowedHosts`, `assets`.

## 2. API (`minis.*`)

Tek kaynak `miniapp/platform/MiniAppApiCatalog.kt`; `minis` aracının
`action=docs` çıktısı bu katalogdan **otomatik üretilir**.

- `info()`, `permissions.granted()`, `permissions.has(key)`
- `storage.get/set/remove/keys/clear` — kota: 500 anahtar, 64 KB/değer, 256 KB toplam
- `files.list/read/write/delete/exists/mkdir/info` — yalnız uygulamanın kendi klasörü
- `net.fetch({url, method, headers, body, timeoutMs, id})` — yalnız `https://`; `allowedHosts` manifest alanıyla sınırlanır; 1–30 sn zaman aşımı; `id` verilirse `net.abort({id})` ile uçuş halindeki istek `Call.cancel()` ile kesilir
- `device.call(op, args)` — `info | battery | network | wifi | clipboard.get | clipboard.set | notification | vibrate | alarm | location | bluetooth | nfc | sound | speak | camera | camera.torch | contacts | calendar` (sistem izni gerektirenlerde izin yoksa anlamlı hata döner)
- `i18n.t({key, fallback})` — manifest `i18n` sözlüğünden cihaz diline göre çeviri; layout'ta `"@anahtar"` metinleri render öncesi çevrilir
- `background.start({minutes})` / `background.stop()` — manifest `background:true` + `background` izniyle AlarmManager periyodik tetikleme; `onBackground()` kancasını headless Rhino'da koşar
- `ui.setLayout(layout)`, `ui.getLayout()`, `ui.patch(...)`, `ui.unpatch(id)`, `ui.toast(text)`, `ui.theme()` — mod (light/dark), renkler, yarıçap, boşluk, tipografi değişkenleri
- `timer.after({id, ms})`, `timer.every({id, ms})` (en az 5 sn), `timer.cancel({id})`, `timer.list()` — ateşlenince `onTimer(id)` kancası (yoksa `timer` konulu olay)
- `events.on/off/poll` — sistem olayları (`system.battery`, `system.screen`, `system.time`, `system.network`) ve `bus` mesajları
- `bus.publish({topic, payload, to})` — diğer MiniApp'lere (`to`) veya ajana (`to:"agent"`) yayın
- `notify.send({id, title, body})`, `widget.set({text, title})`
- `state.save/load` — anlık görüntü (yeniden açılışta kaldığı yer)
- `log({level, message})`, `crash.report({message})`

Her çağrı `{ ok: true, data }` ya da `{ ok: false, error }` döner. Layout modunda
`minis` senkron değer döndürür; web modunda Promise.

## 3. İzin modeli

`MiniAppPermissions.catalog` 30 anahtar içerir (`files.read`, `files.write`,
`storage`, `net.http`, `device.battery/alarm/notification/location/clipboard/info/wifi/sound/camera/bluetooth/nfc/contacts/calendar`,
`ui.patch`, `ui.layout`, `events`, `bus`, `notify`, `widget`, `background`, `agent`).

- Manifest doğrulaması: bilinmeyen izin → red.
- Kurulumda izinler kullanıcı onayıyla verilir (`approvePermissions`).
- `MiniAppPermissionStore` onayları SharedPreferences'ta tutar; kullanıcı
  **İzinler** ekranından sonradan açar/kapatır.
- Köprü her çağrıda `require(appId, izin)` yapar; yoksa `izin reddedildi: <key>`
  döner ve `MiniAppAudit` günlüğüne `denied` satırı yazılır.

## 4. Paketleme (`.mpkg`)

`MiniAppPackage` ZIP biçimi: `manifest.json`, `main.js`, `index.html`,
`assets/…`, `tests/…` + `PACKAGE.json` (dosya sha256'ları, `contentHash`,
`HmacSHA256` imza — cihaz başına rastgele sır).

- **Dışa aktarma:** yönetici ekranı → "Dışa aktar" (veya `miniapp_platform export`).
  `data/` pakete girmez.
- **Doğrulama:** her dosyanın özeti + `contentHash` yeniden hesaplanır →
  `integrityOk`; imza bu cihaza ait mi → `signatureValid`.
- **Kurulum:** bütünlük hatası reddedilir; imzasız paket ancak kullanıcı
  `allow_unsigned` onayıyla kurulur; imza başka cihaza aitse reddedilir.

## 5. Yaşam döngüsü

`MiniAppRuntimeHost` (layout) ve `MiniAppWebRuntimeScreen` (web) kancaları çağırır:
`onInstall`, `onStart`, `onResume`, `onPause`, `onStop`, `onDispose`,
`onUpdate(oldVersionCode)`, `onUninstall`. `versionCode` artışında
`manifest.migrations` sıradaki `versionCode`'lar için `onStart` öncesi koşar;
`data/` korunur. Çökme (`crash.report`, JS hata yakalayıcı) metriğe + günlüğe yazılır.

## 5b. Kota — "mini değilse"

Uygulama "mini" olmak zorunda değil: manifest `quota` alanıyla kendi ihtiyacını
bildirir, kullanıcı manifesti onaylarken bu değerleri görür.

| Alan | Varsayılan | Üst sınır |
|---|---|---|
| `storageKB` (değer başına ve toplam kv) | 256 | 16384 (16 MB) |
| `fileKB` (tek dosya okuma/yazma) | 512 | 16384 (16 MB) |
| `netKB` (tek ağ yanıtı) | 2048 | 16384 (16 MB) |
| `totalKB` (uygulama klasörünün tümü) | 8192 (8 MB) | 262144 (256 MB) |
| `keys` (anahtar sayısı) | 500 | 5000 |

- Aşımda anlamlı hata döner (`depolama kotası aşıldı (…KB)`, `dosya kotası…`).
  `totalKB` aşımında son yazılan dosya geri alınır.
- Büyük dosyalar için parça API'si: `files.append({path, chunk})`,
  `files.readChunk({path, offset, size})` (çalışma başına en çok 512 KB parça),
  `files.size({path})`.
- `info()` yanıtı `quota` nesnesini de döndürür.
- Ağ yanıt tavanı `netKB`; URL'den `.mpkg` kurulumu 16 MB'a kadar.
- Layout `list` 100 satır çizer, kalanı "+N daha" olarak özetler.

## 5c. Uygulamalarım, Üretim ve Masaüstü

- **Sohbet girişleri:** sohbet üst çubuğunda "Uygulamalarım" ve "Masaüstü"
  düğmeleri (geniş ekran) / "..." menüsü hızlı bölümü (telefon). Her ikisi
  `minis://apps` ve `minis://desktop` derin bağlantısını kullanır
  (`ChatAppsShortcuts.kt`). Ek bağlantılar: `minis://production`,
  `minis://miniapp/<id>`, `minis://linuxapp/<id>`.
- **Uygulamalarım (`Routes.MINIAPP_HUB`):** kurulu uygulamalar + "Uygulama üret"
  (şablonla oluştur → otomatik test → aç), Mağaza, Yönetici, Üretim.
- **Uygulama Üretim (`Routes.MINIAPP_PRODUCTION`):**
  - `shared/builds/…` derleme paketleri (APK/AAB/zip/…) — boyut, tür, yol kopyala, paylaş
  - `shared/linux-apps/<id>/app.json + run.sh` Linux uygulamaları — terminalde çalıştır, kısayol
  - MiniApp'ler için ana ekran kısayolu (`MiniAppShortcuts` → `requestPinShortcut`)
  - Ajan aracı: `miniapp_platform action=production`
- **Masaüstü (`Routes.DESKTOP`, hibrit):** Compose masaüstü + PRoot terminal
  çalıştırma. Durum şeridi (saat/sayımlar), ikon ızgarası (Sohbet, Uygulamalarım,
  Terminal, Üretim, MiniApp'ler, Linux uygulamaları), "son olaylar" şeridi
  (`DesktopEvents`; MiniApp audit olaylarından yansır).
- **Pencere yöneticisi:** `DesktopWindowStore` (en fazla 6 pencere, aynı tür+hedef tek örnek,
  normalize 0..1 konum + kenar kırpma, z-sırası, küçült/öne al/kapat) ve
  `DesktopWindowRouter` (tür → rota/komut). Masaüstü ikonları pencere açar;
  başlıktan sürüklenir, `DesktopTaskbar` küçültülmüşleri listeler.
  Ajan `miniapp_platform action=desktop op=open|close|minimize|focus|move|list`
  ile pencere açar/kapatır; **değiştiren işlemler yalnız efektif AI kontrolü
  açıkken** (aiView + aiControl + canlı ekran kapısı) çalışır, `list`/`state`
  her zaman okunabilir.
- **Yapay zekâ ekran erişimi (hibrit denetim):** `DesktopAccessController` iki
  yöntemi birleştirir: masaüstü anahtarları (`DesktopPrefs`: aiView, aiControl,
  concurrent, mirror) + uygulama geneli canlı ekran kapısı
  (`LiveInterventionPrefs.enabled`) ve ekran-kapanınca-duraklat.
  Efektif görme = ikisi de açık; efektif kontrol = görme + aiControl.
  Anahtarlar masaüstü ekranında Switch olarak durur; ajan `miniapp_platform
  action=desktop` ile durumu okur.

## 6. Arayüz kütüphanesi

`ui/miniapp/MiniAppLayoutRenderer.kt`: `column, row, text, button, card,
textfield, list, image, badge, switch, slider, progress, chip, tabs, menu,
divider, spacer, dialog, bottomsheet`. Tema MaterialTheme (açık/koyu otomatik).
Dokunma hedefi 48dp, `contentDescription`/etiket metinleri, diyaloglar
ekran okuyucuya başlık verir. Etkileşim `onAction(id, value)` JS fonksiyonuna gider.

## 7. Yönetim ekranları

- **MiniApp Yöneticisi** (`Routes.MINIAPP_MANAGER`): kurulu uygulamalar, izin
  durumu, kullanım/çökme/çağrı/red metrikleri, depolama boyutu; aç, test et,
  dışa aktar, askıya al, devre dışı bırak, veriyi sil, kaldır.
- **MiniApp Mağazası** (`Routes.MINIAPP_STORE`): 6 örnek (Notlar, Sayaç, Hava
  Durumu, Hatırlatıcı, Pomodoro, Görev Listesi) kur/aç/kaldır.
- **İzinler** (`Routes.MINIAPP_PERMS`): tüm katalog için anahtar.
- Her ikisi Feature Hub'a kısayol olarak eklidir.

## 8. Örnekler ve şablonlar

`MiniAppSamples` 6 örneği kaynak + manifest + testleriyle gömülü tutar
(`samples` eylemi veya yönetici "Örnekleri kur"). `MiniAppTemplates` `layout`
ve `web` iskeleti üretir (`create` eylemi, `scaffold`).

## 9. Ajan aracı

`miniapp_platform`: `docs | create | list | get | test | export | install |
uninstall | enable | disable | suspend | permissions | logs | stats | bus_poll | samples`.
Ajan `create` ile manifest izinlerini açıkça bildirir; izin onayı kullanıcı
ekranından ya da kullanıcı istediyse `permissions` eylemiyle verilir.

## 10. Test çerçevesi

Manifest `tests` listesi: `test('ad', function(){ ... })`, `assert`,
`assertEqual`. `MiniAppTestRunner` main.js'i sahte köprüyle (storage/files/net/
device/ui) Rhino'da koşar; `miniapp_platform test` sonuçları ajan'a döner.

## 11. Ek özellikler (tur 2)

- **Ağ iptali:** `MiniAppNet` uçuş halindeki `Call`'ları tutar; `net.abort(id)`
  gerçekten keser, kesilen istek `"istek iptal edildi"` döner.
- **Cihaz köprüleri:** wifi, bluetooth, nfc, sound (ToneGenerator beep), speak
  (TextToSpeech), camera (bilgi + flaş), contacts (ilk N), calendar (yaklaşanlar).
  Hepsi sistem iznini dener, izin yoksa `SecurityException` mesajıyla döner.
- **Arka plan:** `MiniAppBackgroundScheduler` + `MiniAppBackgroundReceiver`;
  `onBackground()` kancası periyodik AlarmManager ile koşar (WorkManager
  bağımlılığı eklenmedi), izin/kapalılık her tetikte yeniden denetlenir.
- **Widget:** `MiniappWidgetProvider` (2×1) en son `widget.set` gönderen
  MiniApp'in başlık/metnini gösterir; dokununca `minis://miniapp/<id>` açar.
- **Hot reload:** layout ve web ekranları uygulama klasörünü izler (mtime +
  boyut); `main.js`/`index.html` değişince host/WebView yeniden yüklenir.
- **i18n:** manifest `i18n` sözlüğü (en fazla 20 dil), `minis.i18n.t`,
  layout `"@anahtar"` yerelleştirme.
- **Veri taşıma:** `miniapp_platform export_data/import_data` (veya
  `MiniAppBackgroundRuntime`) `data/` klasörünü JSON paketle cihazlar arası
  taşır; kullanıcı onayıyla.
- **Ajan aracı:** `export_data`, `import_data`, `run_background`, `install_url` eklendi.
- **URL'den kurulum:** `MiniAppPackage.installFromUrl` yalnız https, localhost/.local reddi, 2 MB/30 sn sınırı; indirilen paket aynı bütünlük/imza kurallarından geçer.
- **Günlük ekranı:** Yönetici → "Günlük" (`Routes.MINIAPP_LOGS`): ağ/cihaz çağrıları, izin redleri, çökme kayıtları; "Raporu paylaş" metin raporu paylaşım sayfası açar.
- **Animasyon:** layout düğümünde `"animate": "fade" | "slide" | "scale"` giriş animasyonu.
- **Tema değişkenleri:** `minis.ui.theme()` (renkler, radius, spacing, typography) — MiniApp kendi arayüzünü cihaz temasına uyarlar.
- **Olay tabanlı arka plan:** manifest `backgroundTriggers` (`boot`, `screen.on`, `screen.off`, `power.connected`, `power.disconnected`, `time.tick`, `network.change`; en fazla 8); `MiniAppTriggerRegistry` sistem yayınını `onBackground(trigger)` kancasına iletir, `MiniAppTriggerBootReceiver` boot'u süreç ölüyken de işler. İzin/kapalılık her tetikte denetlenir.
- **Medya:** `device.call("record.start"|"record.stop")` (mic kaydı → `data/recordings/<ad>.m4a`, `RECORD_AUDIO` sistem izni gerekir), `audio.play`/`audio.stop` (kendi klasöründeki ses), `photos` (MediaStore son fotoğraflar). Kısayollar: `minis.device.record.start/stop`, `minis.device.audio.play/stop`, `minis.device.photos`.
- **WebView dosya seçimi:** `web` MiniApp'lerinde `<input type="file">` `WebChromeClient.onShowFileChooser` ile sistem dosya seçicisine bağlanır.
- **Süreç ölümü işareti:** açık uygulama `miniapp_platform/<id>.running` yazar; süreç ölünce dosya kalır ve bir sonraki açılışta (`MiniAppPlatformBoot.ensure` / `recoverCrashedSessions`) "önceki oturum düzgün kapanmadan sona erdi" çökmesi olarak raporlanır.
- **Çoklu widget:** `MiniappWidgetConfigActivity` widget başına MiniApp seçtirir (`MiniappWidgetProvider.bind/boundApp`); bağlı değilse "en son gönderen".
- **Cihazlar arası senkron:** `backup_rules.xml` + `data_extraction_rules.xml` içine `miniapps/web` kod+veri, `miniapp_permissions`, `miniapp_widgets` eklendi (Android yedekleme/cihaz aktarımı); paket taşıma `.mpkg`, veri taşıma `export_data/import_data` ile devam eder.
- **Çökme kurtarma:** `MiniAppRuntimeHost.open` bir kez otomatik yeniden dener;
  60 sn içinde 3 çökmede döngü koruması devreye girer ve kullanıcıya anlamlı hata
  (`MiniAppRuntimeHost.lastOpenError`) gösterilir; "Yeniden başlat" düğmesi
  `MiniAppRuntimeHost.restart` çağırır. WebView render süreci ölürse ekran
  yeniden yüklenir (hot reload ile aynı `reloadKey`).

## 12. Kalan eksikler

- Otomatik bulut senkronu yerine Android yedekleme/cihaz aktarımı kullanılır; hesap tabanlı gerçek zamanlı senkron yok.
- Masaüstü pencereleri oturumluk (ekran kapanınca sıfırlanır) ve tek pencere boyutu; pencere içi içerik hedef ekran açılarak görülür (iç içe uygulama render'ı yok).
- AI ekran erişimi anahtarları denetleyici + ekranda anahtar; mevcut vscreen/canlı ekran hattı aynen kullanılır (yeni bir yakalama motoru yok).
- Arka plan: periyodik (en az 15 dk) + olay tetikleyicileri; sürekli (dakikadan sık) arka plan için WorkManager gerekir.
- Foto seçme köprüsü galeri listesi (metadata) verir; fotoğrafın kendisini uygulama klasörüne kopyalama (`device.photo.copy`) henüz yok.
- Kayıt/oynatma yalnız uygulama içi dosyalarla; arka planda kayıt devam etmez (uygulama açıkken çalışır).
- Çökme sonrası tek otomatik yeniden başlatma, 3 çökme/dk döngü koruması, "Yeniden başlat" düğmesi ve WebView `onRenderProcessGone` kurtarması eklendi.

## 13. Faz 0 güvenlik sıkılaştırması (v2 hazırlığı)

`/var/minis/mounts/çevrimdışı_Hafıza/miniapp-atolye/08-yol-haritasi/01-fazlar.md`
planındaki P0 kalemleri uygulandı:

- **Gate kaydı (`WorkToolGatePolicy`):** `miniapp_platform` artık `READ_ACTIONS` içinde
  (`docs, list, get, test, samples, stats, logs, permissions, bus_poll`) ve varsayılan
  eylemi `list` (salt okunur). Önceden `else` dalına düşüp UNKNOWN/IRREVERSIBLE
  sayılıyordu; yazma/etkili eylemler (`install_url`, `install`, `uninstall`, `update`,
  `configure`, `rollback`, `run_background` …) hâlâ onay ister.
- **v1 köprüsü tek kapıya delege:** `MiniAppBridge.dispatch` tüm çağrıları
  `MiniAppBridgeV2.dispatch`'e yollar; köprü bayrağı kapalıysa çağrı reddedilir
  (`köprü kapalı`). `setEnabled(true)` v1 veri kapsamını (`storage`, `files.read`,
  `files.write`) **kullanıcı onayı** olarak kaydeder; `setEnabled(false)` geri alır.
  Eski `data/kv.json` ilk okumada v2 deposuna (`data/.minis-kv.json`) taşınır.
- **Ağ (`MiniAppNet`):** yalnız `https://`; `localhost` / `*.local` / özel ve ayrılmış
  IP aralıkları reddedilir (IPv4 0/8, 10/8, 100.64/10, 127/8, 169.254/16, 172.16/12,
  192.168/16, 198.18/15, 224/4; IPv6 ::1, fc00::/7, fe80::/10); DNS sonucu da denetlenir;
  `allowedHosts` doluysa ona sınırlanır; yönlendirmeler elle izlenir (≤3, her sıçrama
  yeniden doğrulanır); yanıt gövdesi 2 MB'ta kesilir (`truncated`).
- **Arka plan:** `background.start` aralığı 15–1440 dk'ya kırpılır (0/negatif artık
  "şimdi" alarmı kurmaz), uygulama başına günlük 24 tetik bütçesi (`consumeDailyTick`).
- **Rota önceliği:** `FeatureRoutes` artık önce v2 platform kaydına bakar; eski v1
  kaydı yalnız v2 kaydı yoksa açılır.
- **Paket (`.mpkg`):** giriş adı doğrulaması (zip-slip/abs/ters bölü), uzantı allow-list,
  2000 dosya / 20 MB dosya / 100 MB toplam / 100:1 sıkıştırma oranı sınırı; `install_url`
  yalnız https + same host politikası.
- **`install_url` onayı:** `miniapp_platform` `install_url` eylemi `approve=true`
  taşımadan hiçbir şey indirmez (gate onayı + açık kullanıcı onayı).
- **Testler:** `WorkToolGatePolicyTest` (miniapp_platform okuma/yazma sınıfları),
  `MiniAppHardeningTest` (ağ aralıkları, arka plan bandı, paket kuralları).

## 14. Faz 1 sözleşme + kalıcılık (v2)

`atolye/02-sozlesme/` sözleşmesinin uygulanan kısmı:

- **`MiniAppLimits` (yeni):** tüm kota/sınır tek dosyada — KV (500 / 64 KB / 256 KB),
  dosya (512 KB okuma/yazma, önbellek 1 MB, kod 20 MB, veri 50 MB), snapshot 5,
  günlük 2000 satır / 7 gün, manifest (settings 32, allowedHosts 16, izin 64…),
  ağ (2 MB, 3 yönlendirme, 30 sn, 30 çağrı/dk), zamanlayıcı 20, arka plan 15–1440 dk /
  24 tetik, `API_VERSION = "2.0.0"`.
- **Manifest `settings` şeması (yeni):** `MiniAppSettings.validateDefs/parseArray` —
  `int` (min/max), `enum` (values), `bool`, `string` (maxLength); anahtar regex +
  tekrar + toplam 32 sınırı. `allowedHosts` da biçim + ≤16 doğrulamasına girdi.
- **`config/settings.json` (yeni):** `MiniAppSettings.effective/set` — varsayılan +
  kayıtlı değer birleşimi; `set` şemaya göre doğrular (`INVALID_ARGS`), `config.change`
  denetim kaydı yazar (değer `MiniAppSecretMask` ile maskeli).
- **Köprü v2 yeni metotları:** `app.version`, `app.settings.get/set` (`config` izni),
  `app.share` (`share` izni), `files.append/move/stat`, `cache.get/set/clear`
  (1 MB sınırlı, KV'den ayrı `data/.minis-cache.json`), `timer.cancelAll`,
  `events.once` (EventBus'a tek seferlik abonelik), `power.wakeLock` (≤60 sn).
- **İzin kataloğu:** `config`, `share` eklendi (toplam 31).
- **`MiniAppApiCatalog.json()` / `permissionsJson()`:** makine okunur katalog
  (`docs --format json` için).
- **Sürüm snapshot + rollback (yeni):** `MiniAppVersions` — `versions/<versionCode>/`
  altında kod + manifest kopyası (veri/ayar hariç), en fazla 5 snapshot;
  `MiniAppPlatformStore.update` öncesi otomatik snapshot; `rollback(appId, versionCode?)`
  kod+manifesti geri yükler, `data/` ve `config/` korunur, `rollback` denetim kaydı.
- **Ajan aracı yeni eylemleri:** `miniapp_platform` → `configure` (ayar oku/yaz),
  `versions` (snapshot listesi), `rollback`, `capabilities` (eylem/limit/şablon keşfi).
  Gate: `capabilities` ve `versions` okuma; `configure`/`rollback` onaylı.
- **`MiniAppSecretMask` (yeni):** `sk-…`, `sk-ant-…`, `ghp_/gho_/github_pat_`,
  `AKIA…`, `password=/token:/api_key:`, PEM özel anahtar blokları → `••••`.
- **Test:** `MiniAppV2ContractTest` — settings şeması/akışı, izin, snapshot/rollback,
  kırpma, secret mask, yeni köprü metotları, katalog kapsamı.

### Sonraki faz (Faz 2 — ajan + kalıcılık dizini)

- `apps/<id>/{code,assets,data,config,versions,logs}` taşıma (v1→v2 göç) ve `MiniAppMigration`.
- `miniapp_platform` eylemleri için yetenek kartı güncellemesi (`docs --format json`).
- `context`-benzeri bağlam entegrasyonu değil — MiniApp tarafı: çalışma zamanı günlük rotasyonu,
  `MiniAppAudit` 2000 satır + 7 gün.

## 15. Faz 1 devamı: depolama şeması ve günlük rotasyonu

- **`MiniAppMigration` (yeni):** v1→v2 depolama şeması göçü, idempotent.
  `files/miniapp_platform/schema.json` sürüm işaretini tutar; şema < 2 ise her uygulama için
  `assets/ data/ config/ versions/ logs/` klasörlerini tamamlar, eksik `manifest.json`
  kopyasını yazar. `data/` `config/` `versions/` taşınmaz. `MiniAppPlatformBoot.ensure`
  içinden bir kez çağrılır.
- **`MiniAppStorage.ensure`:** `config/` klasörünü de oluşturur (ayar dosyası yolu hazır).
- **`MiniAppAudit`:** satır sınırı 200 → **2000** (`MiniAppLimits.LOG_LINES`); taşan satırlar
  `miniapp_logs/<id>-<YYYYMMDD>.jsonl` günlük arşivine taşınır, 7 günden eski arşivler
  silinir (`MiniAppLimits.LOG_RETENTION_DAYS`).
- **Test:** `MiniAppV2ContractTest` — göç idempotentliği + manifest kurtarma, audit kırpma
  ve arşivleme.

## 16. Faz 3: detay ekranı + şablonlar (v2)

- **`MiniAppDetailScreen` (yeni):** `miniapp_detail/{appId}` rotası; sekmeler
  **Genel · Ayarlar · Sürümler · Günlük**.
  - Genel: ad/sürüm/kaynak/durum, kullanım (açılış/çökme/çağrı/red), dosya sayısı,
    izin listesi (risk + onay işareti), ağ hostları, "Aç / İzinler / Günlük" düğmeleri.
  - Ayarlar: manifest `settings` şemasından otomatik form (int / enum / bool / string);
    kaydet `MiniAppSettings.set` üzerinden (şema doğrulamalı).
  - Sürümler: `MiniAppVersions.list` snapshot listesi + "Geri dön" (`rollback`).
  - Günlük: son 100 `MiniAppAudit` satırı (`MiniAppSecretMask` ile maskeli).
  - Yönetici ekranına **Ayrıntı** düğmesi eklendi (`onOpenDetail`).
- **Şablonlar 10'a çıktı:** `layout`, `web`, `note`, `todo`, `clock`, `calc`, `habit`,
  `form`, `weather`, `record`. Web şablonları `index.html` + `main.js` üretir; kendi
  izin kümelerini ve (hava için) `allowedHosts` listesini dayatır.
  `MiniAppTemplates.defaultPermissions(name)`; `build()` verilmiş izin yoksa şablonun
  kendi izinlerini kullanır. `create` aracı da bu yolu izler.
- **`docs --format json`:** `miniapp_platform` `docs` eylemi artık makine okunur
  `{ apiVersion, methods, permissions }` dönebilir.
- **Test:** `MiniAppTemplatesV2Test` — 10 şablon kaydı, geçerli manifest + dosyalar,
  şablona özgü izin/host, açık izin geçersiz kılma, `eval` yasağı, ortak HTML iskeleti.

### 16.1 Çekmece ve mağaza bağlantıları

- **Çekmeceden şablon:** `MiniAppDrawerScreen` → "Şablondan oluştur · 10 şablon" düğmesi
  → `MiniAppTemplateDialog` (10 şablon ızgarası, ad alanı) → `MiniAppTemplates.scaffold`
  → oluşan kayıt `onOpenPlatformApp(id)` ile **detay ekranında** açılır.
  `Routes.MINI_APPS` rotası `onOpenPlatformApp` geri çağrısını `miniAppDetail(id)`'ye bağlar.
- **Mağaza kartı:** kurulum öncesi her izin `key (risk)` olarak listelenir
  (`MiniAppPermissions.catalog` risk seviyesi), kaynak + imza notu ("HMAC ile doğrulanır") gösterilir.
