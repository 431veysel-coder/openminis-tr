# MiniApp v2 — düzeltme dalgası (dal: `dalga/miniapp-v2-duzeltmeler`)

Tarih: 2027-01-01 · Taban: `main` @ `46567e3` (PR #47 8 dalga)
Yöntem: yerelde gradle testi koşulmaz (CPU/OEM riski) — **statik CI kapıları yerelde**, birim testler bulutta (PR Checks).
Gönderim: her düzeltme ayrı commit → PR → PR Checks yeşil → merge → main'de imzalı APK.

## Durum (main'de ölçüldü)

| # | Bulgu | Kanıt | Durum |
|---|---|---|---|
| 1 | `linuxAppsDir` yanlış yola bakıyor | `MiniAppProduction.kt:48` → `filesDir/shared/linux-apps`; guest bağı `filesDir/minis-global/shared/linux-apps` | **AÇIK** |
| 2 | `buildsDir` yanlış yolda | `MiniAppProduction.kt:45` → `filesDir/shared/builds` | **AÇIK** |
| 3 | `test` eylemi çöküyor | cihazda: `can't load this type of class file` (Rhino sınıf üretimi/ART) | **AÇIK** |
| 4 | Olay yoklaması koşulsuz | `MiniAppRhinoHost.kt:187-198` → 800 ms'de bir `events.poll`, dinleyici yokken de | **AÇIK** |
| 5 | Yetim uygulama kurtarma yok | dosyalar var, kayıt yok → açılamıyor, listede yok | **AÇIK** |
| 6 | read/write asimetrisi | `MiniAppLimits`: READ=WRITE=512KB | ✅ çözülmüş (v2) |
| 7 | `code/` öneki uyuşmazlığı | `MiniAppStorage.codeRel/codeDir` + `MiniAppHtml` v2 kabul | ✅ çözülmüş (v2) |

## Yol haritası

### Dalga 1 — P0 görünürlük (bu dal)
- **D1** `linuxAppsDir` + `buildsDir` → `minis-global/shared/...` (legacy `shared/...` fallback ile).
  *Neden:* masaüstü "Linux uygulamaları" ve "Üretim" listeleri hiç dolu görünmüyor; linux app yalnızca deeplink ile açılıyor.
- Test: `MiniAppPlatformTest.production lists build artifacts and linux apps` güncellenmeli (yol eklendi: iki konumdan da okur).

### Dalga 2 — P0 test altyapısı
- **D2** Rhino'yu yorumlayıcı kipe sabitle (`optimizationLevel = -1`). *Neden:* ART, Rhino'nun ürettiği JVM `.class`'ı yükleyemiyor → `test` eylemi her zaman düşüyor, layout çalışma zamanı da risk altında.
- **D3** Kurulum smoke runner: `install` sonunda 5 adım (index var · main.js parse · onStart · köprü çağrısı · veri yaz-oku) → sonuç kayıt altına.

### Dalga 3 — P1 kaynak disiplini
- **D4** `events.poll`: dinleyici yoksa hiç kurma; varsa backoff (800ms → 2s → 8s → 30s), uygulama arka planda ise durdur.
- **D5** Yetim klasör kurtarma: katalogda "Kurtarılabilir" bölümü + tek dokunuşla kayıt oluşturma.

### Dalga 4 — P2 yapı
- **D6** 4 giriş (`MINI_APPS`, `HUB`, `STORE`, `MANAGER`) → tek hub + 3 sekme.
- **D7** `patches/` + `ext/` yama yükleyicisi (derleme sonrası davranış yaması; sözleşme `MiniAppLimits` gibi tek kaynak).

## Kural: her düzeltmede
1. Yerel statik kapılar: `scripts/ci/check_*.py` (12 kapı) — hepsi OK çıkmalı.
2. Mimari ratchet: dokunulan dosya baseline'da değilse satır tavanı 800.
3. Commit mesajı: `fix(miniapp): …` + gerekçe.
4. PR → PR Checks (gradle testleri bulutta) → yeşilse merge.
