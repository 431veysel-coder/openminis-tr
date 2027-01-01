# Uyumluluk Matrisi — Android API 26–36, ABI, Araçlar

> Denetim: `python3 scripts/ci/check_compat_matrix.py` (CI: `PR check` → "Compatibility matrix").
> Kaynak: `src/android/app/build.gradle.kts` + `src/android/app/src/main/java/com/openminis/app/**/*.kt`
> içindeki `Build.VERSION.SDK_INT` dalları. Sayılar elle yazılmadı; `scripts/ci/check_compat_matrix.py --scan`
> taze satır/dosya sayısını üretir.

## 1. Sabitler (build.gradle.kts)

| Sabit | Değer | Satır |
|---|---|---:|
| `minSdk` | 26 (Android 8.0 Oreo) | 145 |
| `targetSdk` | 35 (Android 15) | 146 |
| `compileSdk` | 36 (Android 16) | 133 |
| `ndkVersion` | `29.0.14206865` (r29) | 138 |
| `abiFilters` | yalnız `arm64-v8a` | 176–177 |
| JVM hedefi | Java 17 / `jvmTarget = "17"` | 291–296 |
| R8 | `isMinifyEnabled` + `isShrinkResources` (release) | 270–272 |

Yani destek bandı **26–35**, derleme bandı 36'ya kadar. `SDK_INT < 26` dalları ölü koddur: minSdk 26'nın
altına inen bir dal varsa uyumluluk kapısı uyarı verir (aşağıda §4).

## 2. API seviyesi tablosu (26–36)

Sütunlar: **Seviye** = `SDK_INT` karşılaştırmasındaki eşik; **Dal** = eşiği içeren satır sayısı / dosya
sayısı; **Temsilci dal (dosya:satır)** = ilk üç dosya, gerçek satır numarasıyla; **Ne değişiyor** =
o eşiğin altında ve üstünde ne yapıldığı (davranış farkı yoksa "aynı yol" yazılır).

| Seviye | Android | Dal | Temsilci dal (dosya:satır) | Ne değişiyor |
|---:|---|---|---|---|
| 26 | 8.0 Oreo | 18 / 13 | `ciseat/AutoUpdateRule.kt:194`, `data/UpdateChecker.kt:415`, `miniapp/platform/MiniAppAlarmScheduler.kt:44` | Bildirim kanalı, `setExactAndAllowWhileIdle`, `minSdk` tabanı — eşik minSdk'ya eşit olduğundan `>= 26` ve `< 26` dalları tek yönlüdür (çalışan cihazda `< 26` yolu ölü). |
| 27 | 8.1 | 0 / 0 | — (dal yok) | Bu seviyede dallanan bir API kullanılmıyor; 8.1 cihazlar 26 davranışıyla çalışır. |
| 28 | 9.0 Pie | 11 / 9 | `data/UpdateChecker.kt:510`, `device/AppTools.kt:156`, `device/CommsTools.kt:591` | `longVersionCode` (28+), `isLocationEnabled` (28+), FOREGROUND_SERVICE izni bilgisi. |
| 29 | 10 | 22 / 11 | `crash/CrashFrequencyDetector.kt:834`, `device/SystemTools.kt:664`, `io/VerifiedCopy.kt:296` | Scoped storage yolu (`Q`), `Settings.Panel.ACTION_INTERNET_CONNECTIVITY`, arka planda pano erişimi kısıtı. |
| 30 | 11 | 13 / 10 | `data/MountedFoldersStore.kt:350`, `sandbox/PRootKernel.kt:477`, `sandbox/offload/LocationOffloadHandler.kt:219` | `CancellationSignal`, ekran yakalama/kare kaynağı, `R` üstünde `PRootKernel` dalları. |
| 31 | 12 | 14 / 11 | `automation/RuleMonitorService.kt:106`, `device/CommsTools.kt:450`, `miniapp/platform/MiniAppMediaOps.kt:40` | `SmsManager` (`S`, `getSystemService(SmsManager::class.java)`), `MediaRecorder(context)` (S), Bluetooth/notification izinleri, `WifiInfo.transportInfo`. |
| 32 | 12L | 0 / 0 | — (dal yok) | 12L'e özel dallanan API yok; 31 davranışıyla çalışır. |
| 33 | 13 | 28 / 20 | `MainActivity.kt:704`, `data/PendingUpdateStore.kt:239`, `notification/AskUserNotifier.kt:140` | `POST_NOTIFICATIONS` izni (`TIRAMISU`), `PendingIntent.FLAG_IMMUTABLE` kullanımı, `LocaleWrap` (AppCompat 13+), izin akışları. |
| 34 | 14 | 7 / 6 | `accessibility/RestrictedSettingsManager.kt:142`, `device/NotificationExtrasTools.kt:57`, `vscreen/VirtualDisplayRuntime.kt:69` | Kısıtlı ayar ekranı (`UPSIDE_DOWN_CAKE`), bildirim eki seçenekleri (34), `READ_MEDIA_VISUAL_USER_SELECTED` (34), sanal ekran bayrakları. |
| 35 | 15 | 1 / 1 | `diagnostics/HangDetector.kt:254` | `HangDetector` 35 altında donma izlemesini devre dışı bırakıyor (uygulama seviyesi eşiği, API zorunluluğu değil). |
| 36 | 16 | 2 / 2 | `service/AgentForegroundService.kt:941`, `service/DynamicIslandSupport.kt:49` | `BAKLAVA` eşiği: `compileSdk 36` üstünde derlenen ama `targetSdk 35` ile çalışan yeni API'ler — kapı bu satırların varlığını bilir, davranışı korumaz. |

## 3. ABI, araçlar, dil

| Boyut | Durum | Kanıt |
|---|---|---|
| ABI | Yalnız `arm64-v8a` (`abiFilters`) | `app/build.gradle.kts:176-177` |
| NDK | r29 `29.0.14206865` | `app/build.gradle.kts:138` |
| JVM | 17 | `app/build.gradle.kts:291-296` |
| Dil (uygulama) | Kotlin + 5 `.java` | `src/android/app/src/main/java` |
| Dil (betik) | Python 3 + Bash | `scripts/ci/`, `scripts/*.sh` |
| Native | `.cpp` 2, `.hpp` 18, `.so` 2 (`libproot-loader.so`, `libproot-loader32.so`) | `deps/` |
| Swift | **0** (0.5 ile kaldırıldı: `src/shared/bashism/validate_detector.swift`) | `git ls-files '*.swift'` |
| Dil envanteri | `scripts/ci/lang_inventory.py` üretir | `docs/README`/00 §3 tablosu |

## 4. Kapının kuralları

`scripts/ci/check_compat_matrix.py` şunları denetler; herhangi biri bozulursa iş kırmızı:

1. Bu dosya var ve `minSdk`/`targetSdk`/`compileSdk` satırları `app/build.gradle.kts` ile aynı.
2. 26–35 arası her seviye için bir satır var ve **dolu**: en az 1 `dosya:satır` referansı + "Ne değişiyor" alanı boş değil.
3. Tablodaki her `dosya:satır` gerçek bir dosyada `SDK_INT` içeren bir satıra (satır ±3 tolerans) işaret ediyor.
4. Kodda eşiği olan ama tabloda olmayan bir seviye (26–36 dışı ya da eksik seviye) -> hata; tabloda olup kodda eşiği olmayan seviye 27/32 gibi "dal yok" ise `— (dal yok)` ile işaretli olmalı.
5. `< 26` eşikli dallar yalnız uyarı: minSdk 26 altı ölü dal (kırmızı değil).

Kullanım:

```sh
python3 scripts/ci/check_compat_matrix.py            # kapı
python3 scripts/ci/check_compat_matrix.py --scan     # taze sayım (tabloyu elle düzenlemek için)
```
