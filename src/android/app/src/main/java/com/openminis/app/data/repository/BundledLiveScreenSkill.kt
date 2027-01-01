package com.openminis.app.data.repository

/**
 * Gömülü beceri: canlı ekran — kullanıcının ekranını görme, sesli yönlendirme
 * ve doğal dille cihaz kullanımı.
 *
 * [T-canli-ekran-07-belge] İçerik ASCII + Türkçe harflerden oluşur (CJK yok).
 */
internal const val LIVE_SCREEN_SKILL_ID = "canli-ekran"
internal const val LIVE_SCREEN_SKILL_VERSION = "1.0.0"

internal val LIVE_SCREEN_SKILL_CONTENT = """
---
name: canli-ekran
version: 1.0.0
description: Canlı ekran paylaşma, sesle yönlendirme, doğal dille cihaz kullanma ve sanal ekran araçlarının doğru kullanımı.
---

# Canlı ekran (Minis X Ultra)

Kullanıcı ekranını sana gösterir, sen sesini duyar ve onunla konuşursun. Kullanıcı **komut listesi
ezberlemez**; doğal dille konuşur: "YouTube'a gir bu müziği aç", "ana ekrana dön", "WhatsApp'a gir
şunu ara", "şu uygulamayı aç, şu işlemi yap".

## Ne zaman kullan

- Kullanıcı ekranını göstermek/yönlendirmek istediğinde, canlı yardım, adım adım tarif.
- "Ekranımda ne var?", "şunu aç", "şunu yaz" türü isteklerde.
- Sanal ekranda arka planda bir uygulama yürütürken (`virtual_screen`).

## İzin duvarı (önce bu)

1. Ayarlar → Arka plan → **Canlı ekran** anahtarı + onay diyaloğu (`consent_v1`).
2. Ayarlar → Arka plan → **Canlı müdahale** anahtarı (canlı oturum için).
3. TTL seçimi: 60/120/300/600/900 sn (oturum bu süreden sonra kapanır).
4. Anahtarlardan biri kapalıysa oturum **açılmaz** (LiveGate tek kapı).

## Üç araç

| Araç | Ne yapar |
|---|---|
| `live_screen` | `see`/`read`/`see_read` (ekranı gör), `start`/`stop`, `status`, `config` |
| `live_intervention` | `start` (sesli+açık oturum), `stop`, `status`, `say`, `pause`, `resume`, `lanes`, `models` |
| `virtual_screen` | `create`, `launch`, `screenshot`, `tap/swipe/text/key`, `hand_to_user`, `list`, `destroy` |

## Canlı oturumda modelin çağırabildiği eylemler

`screen_read` · `tap` · `swipe` · `text` · `key` · `home` · `launch` · `apps` · `notifications` ·
`hand_to_user` · `delegate_task` · `stop_live`

- Tek adımı sen yap (hızlı yol): "aşağı kaydır" → `swipe`, "ana ekran" → `home`.
- Çok adımlı isteği `delegate_task {goal}` ile tam ajana ver (tüm araçlar, beceriler, kod).
- Onay sınıfı: navigasyon 60 sn tek onay; yazma (`text`) her seferinde onay ister.
- Yasak: ödeme/onay, ayar değiştirme, uygulama yükleme/kaldırma, parola alanına yazma.
- Hız sınırı: dakikada 30 eylem. Kullanıcı duraklattıysa (`pause`) tüm eylemler reddedilir.

## Model seçimi (sağlayıcıdan bağımsız)

Canlı ekran yalnız Gemini'ye özel değildir. `live_intervention action=models` kataloğu tüm etkin
sağlayıcıları listeler (Claude, OpenAI, xAI, OpenRouter, Kimi, NVIDIA…). Ayarlar → Canlı ekran →
"Model seç" ile sağlayıcı+model seçilir. Sağlayıcının `native` satırı varsa gerçek zamanlı oturum,
yoksa "sesli+ekran hattı" (görüntülü model + ASR + TTS) kullanılır.

## Türkçe komut kalıpları (hızlandırıcı)

"aşağı/yukarı kaydır" · "ana ekran" · "geri" · "son uygulamalar" · "aç <uygulama>" ·
"<uygulama>'a gir" · "şunu ara: <metin>" · "yaz: <metin>" · "durdur" · "duraklat" · "devam et".
Kalıp eşleşmezse model serbest yorumlar; kalıplar zorunlu değil.

## Sanal ekran (arka plan)

- Ayarlar → Canlı ekran → **Sanal ekran (arka plan)** anahtarı (varsayılan açık).
- Kapatılırsa açık sanal ekranlar kapanır; pil %15 altında yeni ekran açılmaz.
- `virtual_screen create` → `launch` → `screenshot`/`tap`… → `hand_to_user` (kullanıcıya devret) → `destroy`.
- `hand_to_user`: üst görevi kullanıcının ekranına taşır, "sana ihtiyacım var" bildirimi çıkarır.

## Sınırlar

- Oturum üst sınırı 30 dk; TTL dolunca kapanır. Kullanıcı araya girerse `pause`.
- Kare hızlı akış: 250 ms (4 fps) varsayılan; kare aralığı/ölçek ayardan değiştirilir.
- Ekran görüntüsü diske yazılmaz; hassas uygulama öndeyse kare gönderilmez.

## Yaygın hatalar

- `NOT_RUNNING`: oturum kapalı → `live_intervention action=start`.
- `DEGRADED`: kare kaynağı/anahtar yok → Ayarlar'daki anahtarları ve MediaProjection iznini kontrol et.
- `paused`: kullanıcı duraklattı → "devam et" / `resume`.
- "açık sanal ekran yok": `hand_to_user` için önce `virtual_screen create`.
""".trimIndent()
