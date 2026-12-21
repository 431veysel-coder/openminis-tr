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

## KRİTİK DÜZELTME (2026-12-21 akşamı) — köprü sürümü: eski anahtara dönüş

Rotasyon **mevcut kurulumu kırdı**: cihazdaki uygulama eski anahtarla imzalıydı ve
yeni anahtarla imzalı `android-latest` APK'sı üzerine kurulamıyordu
(`INSTALL_FAILED_UPDATE_INCOMPATIBLE` — MIUI/Transsion'da "Paket, mevcut bir paketle
çakıştığından uygulama yüklenemedi"). Veri kaybı olmadan kurulabilirliği geri getirmek için:

- 4 GitHub secret **eski** upload keystore'a geri alındı (alias `openminis-release`, eski parola),
- `src/android/signing-cert.sha256` eski sertifikanın SHA-256'sına (`de463252…e304`) çekildi,
- main'e push → Android APK workflow → `android-latest` **eski anahtarla** yeniden yayınlanır →
  kurulu uygulamanın üzerine sorunsuz günceller (veri korunur).

**Güvenlik notu:** eski anahtar + parolası git geçmişinde açık; bu yüzden yalnızca
**geçiş köprüsüdür**. Yeni (rotate edilmiş) anahtar `MINIS_UPLOAD_KEYSTORE_BASE64` yedeğinde
(`/var/minis/shared/config-backup/2026-12-21-keystore-rotation/upload.p12`, pin `514a3f20…000a`)
duruyor ve kalıcı çözüm için göç planı:

1. Uygulama içinde **Ayarlar → Yedekleme → Dışa aktar** (BackupExporter sohbet veritabanını,
   sağlayıcıları, workspace'i kapsar) — yedek dosyasını güvenli bir yere al.
2. Uygulamayı **kaldır** (eski imza gider).
3. Yeni anahtarla imzalı APK'yı kur (secret'ları yeni keystore'a geri çevirip `signing-cert.sha256`'yı
   `514a3f20…000a` yapıp workflow'u tetikle → `android-latest`).
4. Uygulama içi **Geri yükle** ile yedeği içe al.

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
