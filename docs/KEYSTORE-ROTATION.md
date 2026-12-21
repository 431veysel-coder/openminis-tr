# İmza anahtarı rotasyonu (release.keystore olayı)

## Ne oldu

- `src/android/release.keystore` (upload keystore) **public depoda izleniyordu** — git
  geçmişine de girdi. Depoyu klonlayan herkes bu özel anahtara sahip oldu; aynı imza
  kimliğiyle APK üretilebilirdi.
- Uygulama içi güncelleme (`UpdateChecker.verifyApkSignature`) kurulu APK'nın
  sertifikasına sabitlenir: aynı anahtarla imzalanmış bir APK'yı **herhangi biri**
  "güncelleme" olarak sunabilirdi.

## Yapılan düzeltme (2026-12-21)

1. `src/android/release.keystore` **git'ten kaldırıldı** (`.gitignore` artık hiçbir
   keystore'u izlemiyor; `scripts/ci/check_no_tracked_keystore.py` PR kapısı izlenen
   keystore/JKS/PKCS12 dosyası olursa işi düşürür).
2. **Anahtar rotasyonu yapıldı:** yeni 2048-bit RSA upload anahtarı üretildi
   (PKCS#12, alias `minis-upload`), yalnızca GitHub repository secret'larında duruyor:
   - `MINIS_UPLOAD_KEYSTORE_BASE64` — yeni keystore'un base64'ü
   - `MINIS_UPLOAD_KEY_ALIAS` — `minis-upload`
   - `MINIS_UPLOAD_STORE_PASSWORD` / `MINIS_UPLOAD_KEY_PASSWORD`
   
   Eski keystore yalnızca yerel yedekte (`/var/minis/shared/config-backup/…`) durur;
   depoda ya da workflow'da kullanılmaz.
3. **Sertifika parmak izi sabitlendi:** `src/android/signing-cert.sha256` yeni
   sertifikanın SHA-256'sını taşır (public bilgi). `android-apk.yml` içindeki
   *Verify signing certificate pin* adımı, paketlenen APK'yı `apksigner verify
   --print-certs` ile kontrol eder; secret değiştirilip pin dosyası güncellenmezse
   **yayın durur**.
4. Workflow `Upload keystore` adımı yalnız `MINIS_UPLOAD_KEYSTORE_BASE64` secret'ını
   kabul eder; depoda keystore yeniden izlenirse hata verir.

## Sonuçları (bilinçli kabul)

- **İmza kimliği değişti** → eski imzayla yüklü Minis X Ultra, yeni APK'yı üzerine
  kuramaz (Android aynı paket adı + farklı imza = güncelleme reddi). Kullanıcıların
  uygulamayı kaldırıp yeniden kurması gerekir. Uygulama içi "güncelleme" bildirimi
  eski kurulumda imza uyuşmazlığı raporlar; bu beklenendir.
- Yeni anahtarın parolası yalnızca yerel yedekte ve GitHub secret'ında; kaybolursa
  yeniden rotasyon gerekir (aynı sonuç: kullanıcılar yeniden kurar).

## Rotasyonu geri alma

Eski keystore yedeği `/var/minis/shared/config-backup/2026-12-21-keystore-rotation/old-release.keystore`
dosyasındadır. Eski imzaya dönmek için: base64'ünü `MINIS_UPLOAD_KEYSTORE_BASE64`'e,
eski parola/alias'ı ilgili secret'lara yaz; `signing-cert.sha256`'ya eski sertifikanın
SHA-256'sını koy. **Not:** eski anahtar hâlâ git geçmişinde olduğundan geri dönmek
güvenlik açığını geri getirir — önerilmez.

## Yeni rotasyon nasıl yapılır

```bash
GITHUB_TOKEN=... GITHUB_REPOSITORY=431veysel-coder/openminis-tr \
  bash scripts/rotate_upload_keystore.sh          # --dry-run ile önce dene
```

Betik openssl ile yeni PKCS#12 keystore üretir (JDK gerekmez), pin dosyasını yazar ve
4 secret'ı `pynacl` ile GitHub API üzerinden günceller. Commit + Android APK workflow
tetiklemek yeterlidir.

## Yerel release derlemesi

`src/android/signing.properties` (git-ignored) veya `MINIS_UPLOAD_*` env değişkenleri
kullanılır; hiçbiri yoksa Gradle **debug** anahtarıyla imzalar (kurulu release
uygulamasının üzerine kurulamaz — sadece yerel deneme içindir).
