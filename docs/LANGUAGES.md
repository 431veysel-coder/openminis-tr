# Dil Envanteri

> Üretici: `python3 scripts/ci/lang_inventory.py --update docs/LANGUAGES.md`
> Denetim: `python3 scripts/ci/lang_inventory.py --check docs/LANGUAGES.md`
> (CI: `PR check` → "Language inventory"; tablo bayatsa iş kırmızı.)

## Kapsam

- Kaynak: `git ls-files src scripts docs release-notes` — **izlenen** dosyalar;
  çalışma ağacındaki izlenmeyen dosyalar ve `.git/` sayılmaz.
- Satır sayısı: dosyadaki `\n` adedi (+ son satırda yeni satır yoksa 1); ikili
  dosyalar (`.so`, `.png`, `.ttf`, `.gz`, …) yalnız dosya olarak sayılır, satırı yoktur.
- Kod dışı uzantılar (`svg`, `png`, `ttf`, `xx`, …) tek satırda "diğer" olarak toplanır.

## Sütunlar

- **Dosya**: o uzantıdaki izlenen dosya adedi.
- **Satır**: o uzantıdaki izlenen dosyaların toplam satır adedi (ikili uzantılarda —).
- **toplam**: kapsamdaki tüm izlenen dosyalar; satır toplamı verilmez (ikili dosyalar dahil).

## Notlar

- Bu tablo atölye dokümanlarındaki 00 §3 "Dil envanteri" satırının kaynağıdır;
  elle düzenlenmez — `--update` ile yeniden üretilir.
- `docs/COMPATIBILITY.md` §3 aynı sayıların özet satırını taşır (Swift 0 dahil:
  Swift koşucusu `src/shared/bashism/validate_detector.swift` Faz 0.5 ile kaldırıldı).
- Yeni bir dil/uzantı eklendiğinde `CODE_EXT` listesine yazılmadıkça "diğer"
  satırında sayılır; tabloya çıkması için listeye eklenmeli.

## Nasıl yorumlanır

- `.kt` sayısı uygulamanın tamamıdır: `src/android/app/src/main` (üretim kodu) +
  `src/android/app/src/test` (birim testleri) + `core`, `provider`, `benchmark` modülleri.
- `.py` sayısı `scripts/ci/` kapıları + kök betikleri içerir; CI'da koşan kapılar
  `scripts/ci/check_*.py` adındadır.
- `.so` iki tanedir: PRoot yükleyicileri (`libproot-loader.so`, `libproot-loader32.so`)
  APK'nın `jniLibs/arm64-v8a` klasörüne girer, derlenmez — hazır ikilidir.
- `.swift` satırı yoktur: 0.5 temizliğinden sonra `git ls-files '*.swift'` boştur.

## Bilinen sınırlar

- Satır sayımı yorum ve boş satırları da içerir (dil başına "kod satırı" değildir).
- Üretilen dosyalar (`build/`, `.gradle/`, `dist/`) kapsam dışıdır: izlenmedikleri için
  sayıma girmezler.
- Kapsam `deps/` dizinini içermez (yalnız `src`, `scripts`, `docs`, `release-notes`).

## Tablo

<!-- LANG-INVENTORY:BEGIN -->
| Uzantı | Dil | Dosya | Satır |
|---|---|---:|---:|
| `.kt` | Kotlin | 2875 | 565451 |
| `.kts` | Kotlin DSL (Gradle) | 8 | 987 |
| `.java` | Java | 5 | 657 |
| `.py` | Python | 127 | 37425 |
| `.sh` | Bash | 14 | 2003 |
| `.js` | JavaScript | 2 | 2 |
| `.html` | HTML | 2 | 355 |
| `.cpp` | C++ | 2 | 599 |
| `.hpp` | C++ başlık | 18 | 2640 |
| `.so` | Paylaşımlı nesne (ikili) | 2 | 0 |
| `.xml` | XML | 110 | 63706 |
| `.json` | JSON | 46 | 32450 |
| `.md` | Markdown | 90 | 10542 |
| diğer (18 uzantı) | varlık/ikon/arşiv | 580 | — |
| **toplam** | | **3955** | |
<!-- LANG-INVENTORY:END -->
