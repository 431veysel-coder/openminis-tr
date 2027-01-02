# Termux köprüsü (minis-termux)

Cihazda **Termux** (com.termux) kuruluysa, Minis sandbox'ı onun içinde komut
çalıştırabilir. Termux ayrı bir uygulama ve ayrı uid'dir; `$PREFIX`
(`/data/data/com.termux/files/usr`) bizim sandbox'tan okunamaz (root yok).
Köprü **sshd + guest anahtarı** üzerinden kurulur:

```
Minis sandbox (guest)                 Termux (ayrı uid)
  ~/.ssh/id_ed25519          ──→      ~/.ssh/authorized_keys
  ssh -p 8022 127.0.0.1      ──→      sshd  (Termux:Boot ile açılışta kalkar)
```

## Komutlar

| Komut | Ne yapar |
|---|---|
| `minis-termux durum` | Termux kurulu mu, sshd açık mı, anahtar var mı (JSON: `--json`) |
| `minis-termux yol-haritasi` | Adım adım kurulum rehberi (kopyala-çalıştır) |
| `minis-termux betik` | `/sdcard/minis-termux-kur.sh` dosyasını (yeniden) üretir |
| `minis-termux bagla [--kur]` | sshd'yi dener; kapalıysa Termux'u öne getirir + ne yapılacağını söyler |
| `minis-termux sh "<komut>"` | Termux içinde komut çalıştırır (`uname -a`, `pkg list-installed`) |
| `minis-termux kabuk` | stdin'deki betiği Termux'ta koşar (`echo '…' \| minis-termux kabuk`) |
| `minis-termux kopyala <y> <h>` | Yerel dosyayı Termux'a kopyalar (base64, scp yok) |
| `minis-termux getir <h> <y>` | Termux'tan dosya alır |
| `minis-termux yetki` | Termux:API ile ek erişim (kamera, sensör, wifi, telefon…) |
| `minis-termux unut` | Kayıtlı bağlantı yapılandırmasını siler |
| `minis-termux izin [--ekle]` | İzin/yetki denetimi; `--ekle` eksik pil muafiyetlerini ekler |
| `minis-termux otomatik [kaldir]` | Termux:Boot kancaları (sshd + bekçi) kurar/kaldırır |
| `minis-termux baglanti` | Bağlantı tanısı: port · ssh · anahtar parmak izi |
| `minis-termux rapor` | Sağlık raporu → `/var/minis/shared/termux/rapor/*.{json,md}` |

## Kurulum (kullanıcı bir kez)

1. Termux'ta: `bash /sdcard/minis-termux-kur.sh`
   · `openssh` kurar · guest anahtarını `authorized_keys`'e ekler
   · `allow-external-apps = true` yazar · `sshd`'yi 8022'de başlatır
   · `~/.termux/boot/minis-sshd.sh` koyar (Termux:Boot kuruluysa açılışta sshd)
   · araç zinciri istersen: `bash /sdcard/minis-termux-kur.sh araclar`
2. Minis tarafı: `minis-termux durum` → `minis-termux bagla`

Betik yoksa/bozulduysa: `minis-termux betik` yeniden üretir (guest açık anahtarını
içine gömer).

## Kalıcılık

| Ne | Nerede |
|---|---|
| Bağlantı yapılandırması | `/var/minis/shared/termux/config.json` (sohbet silinse de kalır) |
| Guest anahtarı | `~/.ssh/id_ed25519` (rootfs içinde kalıcı) |
| Termux tarafı sshd | `~/.termux/boot/minis-sshd.sh` → Termux:Boot |
| Uygulama yeniden açılışı | `minis-termux bagla` (idempotent) — sshd zaten ayaktaysa anında bağlanır |

## Neden "Android kısıtlarından kurtulma" değil, "ek erişim"

- **root yok**: Termux da normal uygulama uid'sinde; `su` yok, SELinux kısıtları aynı.
- **Fark**: Termux'un kendi paket deposu (`pkg install kotlin rust clang nodejs go ffmpeg
  proot-distro`), `proot-distro` ile gerçek Ubuntu/Debian, `Termux:X11` ile GUI,
  `termux-api` ile kamera/sensör/wifi/telefon bilgisi (root gerekmez).
- **Kazanç**: sandıkta olmayan derleyiciler (ör. `kotlinc`) ve bağımsız ikinci ortam.
- **Sınır**: `targetSdk 28` → Android 16 arka plan kısıtları; `termux-wake-lock` gerekir;
  OEM `CpuAbnormalPolicy` Termux'u da öldürebilir.

## Ölçüm (Infinix X6873, Android 16, 2027-01-02)

| Test | Sonuç |
|---|---|
| Termux paketleri | 18 paket: `com.termux` 0.119.0-beta.3 (+api, boot, widget, tasker, window, x11, vncviewer) |
| `am startservice …RunCommandService` (RUN_COMMAND) | ❌ `Requires permission com.termux.permission.RUN_COMMAND` |
| Uygulamalar arası loopback | ✅ 127.0.0.1:8790'a bağlandı (guest → başka uygulama portu açık) |
| sshd 8022 | ❌ kapalı (başlatılmadı) — kurulumdan sonra açılır |

## İlgili

- `minis-privilege` aracı Termux:API'yi **yedek yetki backend'i** olarak zaten tanır
  (`fallback_backend = termux_api`).
- MiniApp platformu `android-*` / `minis-*` CLI'ları üzerinden aynı kabukla çalışır.

## Derin: izin · otomatik başlatma · rapor

### İzinler (ölçüldü)

| Kontrol | Durum | Nasıl |
|---|---|---|
| `com.termux` pil muafiyeti | **YOK idi** → `minis-termux izin --ekle` ile eklendi | `cmd deviceidle whitelist +com.termux` → `Added: com.termux`, satır: `user,com.termux,10463` |
| `com.termux.api` / `.boot` / `.widget` / `.window` / `.tasker` / `.gui` / `.styling` muafiyeti | var | önceden kullanıcı eklemiş |
| `com.minispro.app` pil muafiyeti | var | — |
| `com.termux.permission.RUN_COMMAND` (Minis için) | **verilemedi** | `pm grant` RC=0 ama izin listesine girmiyor (sessiz no-op) — çünkü manifestte **bildirilmemiş**. Bu dala `<uses-permission android:name="com.termux.permission.RUN_COMMAND"/>` eklendi; derlenmiş sürümde `pm grant` gerçekten çalışır. |
| Termux:Boot | kurulu (0.8.1, etkin) | `~/.termux/boot/*.sh` açılışta koşar |
| Termux:Widget | 9 provider | ana ekran kısayolu |

**Not:** `dumpsys deviceidle whitelist` **bayat** liste yönetti (eklenen paket görünmedi);
canlı liste `cmd deviceidle whitelist`. Araç bu yüzden `cmd deviceidle whitelist` kullanır.

### Otomatik başlatma — `minis-termux otomatik`

Termux içine iki betik koyar:

| Betik | Ne yapar |
|---|---|
| `~/.termux/boot/minis-sshd.sh` | `termux-wake-lock` + `sshd` (açılışta) |
| `~/.termux/boot/minis-bekci.sh` | 10 dk'da bir `pgrep -f sshd` boşsa `sshd` kaldırır (bekçi) |

Kaldırmak: `minis-termux otomatik kaldir`. Gereken: **Termux:Boot kurulu** (kurulu)
+ pil tasarrufu kısıtlamı açık. Uygulama kapanıp açıldığında `minis-termux bagla` yeterlidir.

### Rapor — `minis-termux rapor`

`/var/minis/shared/termux/rapor/YYYY-MM-DD-HHMM.{json,md}` yazar: Termux kurulu mu,
port açık mı, ssh oluyor mu, `uname`, pil muafiyeti, RUN_COMMAND izni, anahtar, betik.
Örnek (2027-01-02 06:03): `termux_kurulu=True · port_acik=False · ssh_ok=False ·
pil_muafiyeti=True · run_command_izni=False` → kurulum betiği henüz koşulmadı.

### Bağlantı tanısı — `minis-termux baglanti`

port · ssh el sıkışma · anahtar parmak izi (`ssh-keygen -lf`) tek ekranda; `--json` destekli.

## Olay tabanlı tetikleme (zamanlayıcı YOK)

Önceki tasarım `sshd`'yi daemon olarak koşuyordu (+ 10 dakikalık bekçi döngüsü).
Bu, "ihtiyaç yokken de" kaynak tüketen zaman-tabanlı bir yaklaşımdı. Yeni tasarım
**olaya dayalı**:

```
socat TCP-LISTEN:8022,fork,reuseaddr EXEC:"sshd -i -f ~/.ssh/sshd_config_minis"
```

- `sshd` **daemon değil**: yalnızca bir bağlantı geldiğinde `sshd -i` (inetd kipi) başlar,
  oturum bitince çıkar. Boşta **hiçbir sshd süreci yok**.
- Dinleyici `socat` yalnızca 8022'de `accept()` bekler (uyuyan soket, CPU ~0).
- Eski `minis-bekci.sh` (while+döngü) **kaldırıldı** — kurulum betiği siler.
- `termux-wake-lock` yalnızca Termux:Boot betiğinde, uyanıklık için gerekli.

### Tetikleme komutu — `minis-termux tetik`

İhtiyaç anında çağrılır; sırayla dener:

1. `8022` açıksa → `ssh` ile `echo tetiklendi` (socat → sshd -i yolu) → `tetiklendi: true`
2. Kapalıysa → RUN_COMMAND ile `socat …` başlatma isteği (manifest izni tadil edilince çalışır)
3. Yine olmazsa → Termux'u öne getirir, tek komutu söyler:
   `bash /sdcard/minis-termux-kur.sh`

### Ayarlar — `minis-termux ayarlar [--uygula]`

Android + Termux ince ayar envanteri; `--uygula` güvenli olanları uygular:

| Ölçüm | Değer (cihaz) |
|---|---|
| pil muafiyeti (4 paket) | com.termux ✅ · .api ✅ · .boot ✅ · com.minispro.app ✅ |
| Termux paket sayısı | 19 |
| animasyon ölçekleri | animator 0.5 · window 0.5 · transition 0.5 |
| Termux:Boot | kurulu |

`--uygula`: eksik pil muafiyetlerini ekler + `cmd appops set <pkg> RUN_IN_BACKGROUND allow`.
**Denenip çalışmayanlar:** `am set-standby-bucket com.termux 5` →
`Cannot set the standby bucket to 5` (Android 16 kısıtı).
