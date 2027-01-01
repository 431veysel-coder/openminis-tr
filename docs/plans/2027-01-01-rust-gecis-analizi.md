# Rust geçiş analizi — CPU/RAM dar boğazları (kod yazmadan önce)

Tarih: 2027-01-02 · Cihaz: Infinix X6873 (8 çekirdek, 11,5 GB RAM) · main @ `46567e3`
Yöntem: önce **ölçüm**, sonra dil kararı. Aşağıdaki tüm sayılar bu cihazda alındı.

## 1. Ölçülen dar boğazlar

| Bulgu | Ölçüm | Kaynak |
|---|---|---|
| CPU'yu yakan süreç | **com.minispro.app %64 (boşta ~) – %96 (akış sırasında)**; `libproot.so` **%0** | `top -o %CPU,PID,ARGS` |
| Yani yük nerede | **JVM/Compose süreci**. Guest Linux (PRoot) CPU yakmıyor | aynı ölçüm |
| Kare üretimi | `gfxinfo` **128 846 kare** / ~19 dk ömür ≈ **113 fps kesintisiz**; jank %0.16 | `dumpsys gfxinfo` |
| İş parçacığı payı (akış sırasında) | RenderThread ~%39 · main ~%28 | `top -H` + `/proc/<tid>/comm` |
| `buildFlatChatItems` (sohbet satır modelini kurma, "flatten") | **ortalama 17,2 ms**, maks 63 ms, **tur başına 13–18 tik** → tur başına ~220–300 ms CPU | `Minis.StreamPerf` log |
| Çöp üretimi | tur başına **+7 GC, +141,4 MB** boşaltıldı (13–37 sn'lik tur) | `Minis.StreamPerf` |
| Sandbox taraması | `SandboxWorkload` her **400 ms**'de `/proc` tarıyor; `/proc` glob'u tek başına **8,6 ms**, 1113 pid dizini × 2 dosya okuma denemesi | `SWEEP_MS=400` + ölçüm |
| Olay yoklaması | `WEB_SHIM` koşulsuz `setInterval(…, 800)` → dinleyici yokken de çağrı (cihazda 2286 çağrı birikti) | bu dalda **düzeltildi** (D3) |

## 2. Rust bu bulgulardan hangisini gerçekten çözer?

| Bulgu | Rust çözer mi? | Neden |
|---|---|---|
| GC çalkantısı (141 MB/tur) | **Hayır** | Ayırma Compose satır nesnelerinden geliyor. Satırlar zaten JVM nesnesi olmalı → native'de üretilse bile JNI'da yeniden sarılmak zorunda, ayırma azalmaz. Çözüm: **yeniden kullanılan satır listesi + tick birleştirme** (Kotlin). |
| 113 fps kesintisiz çizim | **Hayır** | Compose → Skia → Mali GPU hattı. Değişen içerik yokken çizim yapmak dil sorusu değil, **politika** sorusu. |
| `buildFlatChatItems` 17 ms | **Kısmen, net kazanç şüpheli** | 81 satır için 1 JNI geçişi + dönüş dönüşümü (String/Int alanlar) maliyeti, kazanılan hesabı yer. Kırılım profili çıkmadan denenmeye değmez. |
| `/proc` taraması | **Hayır (kâr ~1%)** | Syscall'a bağlı iş (`open/read`). Rust belki %20-30 kısaltır, toplam payı ~%5 → net ~%1. Asıl çözüm **400 ms → uyarlanabilir aralık**. |
| JSON (org.json) | **Kısmen** | Veri String olarak sınırı geçiyor → kopyalama; orta kazanç, yüksek bakım maliyeti. |
| Olay yoklaması | Gerek kalmadı | Algoritmik düzeltme yeterli (bu dalda yapıldı). |

**Sonuç:** ölçülen üç ana dar boğazın ikisi (GC, çizim) dil ile ilgisiz; biri (flatten) JNI sınırı
yüzünden şüpheli; biri (tarama) syscall sınırlı. **Rust bu dar boğazların ilacı değil.**

## 3. Rust'ın gerçekten kazandığı yer nerede?

Üç koşul birlikte doğruysa native (Rust) kazanır:
1. **Saf hesap** — I/O, kilit, UI yok.
2. **Çağrı başına tek sınır geçişi** — veri `byte[]`/`ByteBuffer` olarak geçer, nesne nesne değil.
3. **Uzun/parti işi** — 1 ms'lik çağrıda JNI giriş-çıkışı başa baş gelir.

Uygulamada bu profilde **bugün** bir modül yok. En yakın adaylar bile sıcak yolda değil:
yedekleme kripto/zip (670 satır, yalnız yedek alırken), git (zaten `git` CLI çağırıyor), jieba
(Çince bölümleme — **zaten C++/JNI**, 162 satır Kotlin sarmalayıcı).

## 4. Aday modüller — artı/eksi tablosu

| Aday | Artı | Eksi | Karar |
|---|---|---|---|
| `buildFlatChatItems` (satır modeli) | Sıcak (17 ms) | Çıktı Compose nesnesi; JNI dönüşü ayırmayı ikiye katlar | **şimdilik hayır** |
| Markdown ayrıştırma (`ui/markdown`, 3 208 satır) | Saf metin işi, byte sınırı temiz | Ölçülen 17 ms flatten'a dahil değil; önce kırılım profili gerek | **ölçüm sonrası bakılır** |
| JSON katmanı | Her yerde kullanılıyor | Sınırda String kopyası; org.json zaten yeterli hızda | **hayır** |
| `/proc` taraması | Küçük ve izole | Syscall sınırlı, kazanç ~%1 | **hayır** |
| Jieba bölümleme | Zaten native | — | **zaten C++** |
| Yedek kripto/zip | Parti işi, byte arayüzü | Sıcak yol değil (nadir) | **gerek yok** |
| **Guest tarafı işler** (indeksleme, arama, veri işleme) | **APK'ya hiç dokunmaz**, `minis-setup-rust` var, derleme yok | Guest'te ömür uygulama sürecine bağlı | **Rust isteniyorsa ilk yer burası** |

## 5. Rust eklemenin maliyeti (net rakamlar)

| Kalem | Bedel |
|---|---|
| Araç zinciri | `rustup` + `aarch64-linux-android` hedefi + `cargo-ndk`; NDK **r29 (29.0.14206865)** sabit |
| CI | `native-deps.yml`'e yeni iş (+cargo önbelleği); derleme süresi artar |
| APK boyutu | cdylib ~1–5 MB. Bütçe: baseline **115 MB**, uyarı **125 MB**, tavan **136 MB** (`scripts/ci/apk-budget.json`) |
| FFI riski | Rust panic → FFI'de abort; `unsafe` sınırı; bellek sahipliği; hata eşleme |
| Test | 933 Kotlin test dosyası var; her Rust modülü kendi testini + JNI dikiş testini ister |
| Dil sayısı | Kotlin + JS + Python + C/C++ + Go + **Rust** = 6. Ajanların en iyi yazdığı diller Kotlin/JS/Python |

## 6. Rust yerine önce yapılacaklar (kazanç/efor sırasıyla)

| # | İş | Beklenen kazanç | Neden dil değil algoritma |
|---|---|---|---|
| 1 | `buildFlatChatItems`: satır listesini yeniden kullan, kopyalamayı azalt | 17 ms → hedef <8 ms; **GC 141 MB → <50 MB** | Ayırma azalır, hesap aynı kalır |
| 2 | Akış sırasında çizim bütçesi: değişmeyen içerik için kare üretme; dekoratif animasyonları tur boyunca durdur | %90 CPU → belirgin düşüş | Politika; dil bağımsız |
| 3 | `SandboxWorkload`: 400 ms sabit → kök yokken hiç, boşta 2 s | Bir çekirdeğin ~%5'i | Aralık seçimi |
| 4 | `events.poll` backoff | zaten yapıldı (D3) | — |
| 5 | Tur içi GC'yi ölç: en çok ayıran 3 yer (String birleştirme) | GC sayısı | Profil işi |

## 7. Karar önerisi

1. **Şimdi:** APK'ya Rust **girmesin**. Önce 6. maddedeki 3 algoritmik düzeltme yapılsın; CPU'yu
   bunlar düşürür, dil değişimi düşürmez.
2. **Rust isteniyorsa ilk yer:** **guest** (`/var/minis/shared/...`, `minis-setup-rust`).
   APK'ya dokunmaz, bütçe harcamaz, derleme gerektirmez; indeksleme/arama/veri işleme gibi
   parti işleri oraya taşınabilir.
3. **APK içi Rust ancak şu kanıtla:** bir modül profilde **çağrı başına >100 ms** ve saf hesap ise,
   o modül `bytes → bytes` sözleşmesiyle ayrı bir PR'da taşınır; kazanç ölçülür, %30'un altındaysa geri alınır.

## 8. "Geçelim mi?" sorusunun cevabı için ölçüm planı (yapılmadı)

- `buildFlatChatItems` içinde harcanan sürenin kırılımı: satır üretimi / String biçimleme / Compose
  nesnesi. (Simpleperf veya `Debug.startMethodTracing` ile.)
- Aynı fonksiyonun Rust prototipi ile 81 / 800 / 3000 satırda karşılaştırması.
- Karar kuralı: kazanç tik süresinin %30'undan azsa **taşıma yapılmaz**.

## Doğrulanmayanlar
- Markdown ayrıştırmanın tik içindeki payı (StreamPerf yalnız toplam "flatten" veriyor).
- GC'nin tur içindeki en büyük 3 ayırıcısı (heap dump alınmadı).
- 113 fps'in ne kadarının zorunlu içerik güncellemesi, ne kadarının dekoratif olduğu.
