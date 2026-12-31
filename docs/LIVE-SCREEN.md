# Canlı Ekran — mimari, araçlar, güvenlik

Canlı ekran bölümünün (ekran paylaşma, sesle yönlendirme, doğal dille cihaz kullanma,
sanal ekran) ürün ve teknik sözleşmesi. Ayrıntılı atölye:
`çevrimdışı_Hafıza/canli-ekran-atolye/`.

## 1. Katmanlar

```
kare kaynağı → değişim kapısı → model hattı → ses → eylem → UI
MediaProjection / Accessibility   ScreenChangeGate   LiveInterventionEngine   LiveAudioIo   LiveActionExecutor
```

| Dosya | Rol |
|---|---|
| `screenuse/LiveScreenSession.kt` | TTL (15–900 sn), onay (`consent_v1`), `user/ai`, geri yükleme |
| `screenuse/live/LiveGate.kt` | **Tek kapı**: consent + `live_screen` + `live_intervention` + pause |
| `screenuse/live/LiveInterventionEngine.kt` | oturum orkestrasyonu, `liveTools()`, `respondToToolCall`, TTL, yeniden bağlanma |
| `screenuse/live/MediaProjectionHold.kt` | sürekli kare kaynağı (ImageReader + VirtualDisplay) |
| `screenuse/live/LiveFrameSources.kt` | kaynak düşüşü: MediaProjection → Accessibility |
| `screenuse/live/LiveFrameContract.kt` | aralık 100–1000 ms · ölçek 0.2–1.0 · JPEG 40–90 · heartbeat 5 sn · 160 KB tavan |
| `screenuse/live/LiveCapabilities.kt` | hat kararı: NATIVE_REALTIME / PIPELINE / TURN_BASED |
| `screenuse/live/ProviderLivePolicy.kt` | `provider_live.json` okuyucu (sağlayıcı başına native/pipeline/frame) |
| `screenuse/live/LiveModelCatalog.kt` | tüm sağlayıcıların canlı model kataloğu |
| `screenuse/live/LiveActionGuard.kt` | eylem sınıfları, onay penceresi (60 sn), hız sınırı (30/dk), yasak eylemler |
| `screenuse/live/LiveActionExecutor.kt` | tap/swipe/text/key/home/launch/apps/hand_to_user yürütücüsü |
| `screenuse/live/LiveCommandParser.kt` | TR doğal dil → niyet (`live_commands_tr.json`) |
| `screenuse/live/LiveTaskLedger.kt` / `LiveTaskRunner.kt` | `delegate_task` görev defteri + ajan döngüsü köprüsü |
| `screenuse/live/LiveSensitiveApps.kt` | hassas uygulama listesi → kare atlama |
| `vscreen/` | sanal ekran (ROOT/SHIZUKU/NATIVE kademe), `hand_to_user` (`HandoffController`) |

## 2. Hat kararı (sağlayıcıdan bağımsız)

`provider_live.json` (tek kaynak: `assets/default_mount/usr/local/share/minis/`) sağlayıcı başına
`native` satırı / `pipelineModel` / `frame` tanımlar; `"*"` bilinmeyen sağlayıcıyı kapsar.

| Koşul | Hat |
|---|---|
| sağlayıcıda `native` satırı var + model canlı ipucu taşır | `NATIVE_REALTIME` |
| `hasImageInput` | `PIPELINE` (görüntülü model + ASR + TTS) |
| yalnız metin | `TURN_BASED` |

Yeni sağlayıcı eklemek = JSON satırı (kod değişikliği yok). `live_intervention action=models`
kataloğu tüm etkin sağlayıcıları döndürür.

## 3. Araç yüzeyi

| Araç | Eylemler |
|---|---|
| `live_screen` | `see`, `read`, `see_read`, `start`, `stop`, `status`, `config` |
| `live_intervention` | `start`, `stop`, `status`, `say`, `pause`, `resume`, `lanes`, `models` |
| `virtual_screen` | `create`, `launch`, `screenshot`, `tap/swipe/text/key`, `hand_to_user`, `list`, `destroy` |

Canlı oturumda modele verilen araçlar: `screen_read`, `tap`, `swipe`, `text`, `key`, `home`,
`launch`, `apps`, `notifications`, `hand_to_user`, `delegate_task`, `stop_live`.

## 4. Doğal dil akışı

```
ses → ASR → LiveCommandParser → LiveIntent
        ├─ SWIPE/HOME/BACK/RECENTS/LAUNCH/TEXT → LiveActionGuard → LiveActionExecutor
        ├─ DELEGATE → pendingGoals → goalWatcher → LiveTaskRunner (tam ajan döngüsü)
        ├─ STOP/PAUSE/RESUME → oturum kontrolü
        └─ CHAT/READ → model yanıtı
```

- Ajan katmanı uygulamanın tüm araçlarına erişir (dosya, kabuk, kod, ekip, miniapp…).
- İlerleme sesli anonsla geri döner ("üzerindeyim: …", "bitti: …").
- `LiveTaskLedger` "ne yapıyordun?" sorusuna tek satır yanıt verir.

## 5. Güvenlik sınırı

| Kural | Nerede |
|---|---|
| İzin duvarı: consent + iki anahtar | `LiveGate.canStart` |
| Oturum üst sınırı 30 dk; TTL 15–900 sn | `LiveInterventionEngine`, `LiveScreenSession` |
| Eylem onayı: NAV 60 sn tek onay; WRITE her seferinde | `LiveActionGuard` |
| Hız sınırı 30 eylem/dk | `LiveActionGuard.MAX_PER_MINUTE` |
| Yasak eylemler (ödeme, ayar, yükleme, parola) | `LiveActionGuard.BANNED_ACTIONS`, `text` parola reddi |
| Hassas uygulama kare atlama (varsayılan açık) | `LiveSensitiveApps` |
| Denetim maskeleme (`key=***`, `Bearer ***`) | `LiveScreenMetrics.maskSecrets` |
| ROOT kademesi kullanıcı onayı (varsayılan kapalı) | `VscreenRootConsent` |
| Sanal ekran arka plan anahtarı (varsayılan açık), pil < %15 kapı | `VscreenBackgroundLifecycle` |

## 6. Ayarlar

Ayarlar → Arka plan → **Canlı ekran**: anahtar, onay, TTL, gelişmiş bölüm (model seçici, ses,
kare aralığı/ölçek, sanal ekran arka plan), son oturum kayıtları.
