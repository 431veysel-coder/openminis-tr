# Minis X Ultra (openminis-tr dalı)

**Minis X Ultra** bu depodaki Android uygulamasıdır: Ajan + Ubuntu 24.04 PRoot sandbox,
Linux araç zinciri, host `su` köprüsü ve POSIX paylaşımlı depolama bağları.
Paket adı bağımsızdır; resmi OpenMinis ile **yan yana kurulabilir**.

Başlatıcı adı **Minis X Ultra**, `applicationId` **`com.minispro.app`**
(orijinal `com.openminis.linux` ile aynı cihazda yan yana kurulabilir). Güncel sürüm
`app/build.gradle.kts` içindeki `minisBaseVersionName` / `versionCode` değerindedir.

Rolling APK: GitHub Releases etiketi `android-latest`, dosya adı
`minis-x-ultra-com.minispro.app.apk`. Hakkında / güncelleme kontrolü
`431veysel-coder/openminis-tr` fork'unu kullanır.

Kararlı sürüm paketi: [Releases `1.36.24-linux`](https://github.com/tall-1997/OpenMinis-Linux/releases/tag/1.36.24-linux).

## Sandbox'ı sunucu olarak kullanmak

Guest içinden host doğrudan sürülebilir:

```
minis-toast  yedekleme tamam
minis-clipboard get
minis-clipboard set --text 'merhaba'
minis-open https://example.com            # TTY yoksa da uygulama içi önizleme
minis-open --system https://example.com   # sistem tarayıcısı
minis-firewall status
minis-firewall set wifi-only              # isteğe bağlı --strict (tüm süreç Wi-Fi'ye bağlanır, LLM dahil)
minis-firewall log                        # sandbox http_proxy CONNECT kaydı; VpnService yok
minis-firewall cut                        # sandbox çıkışını tek komutla kes
minis-notify post --title Tamam --body ok --action-label Yeniden --action-command /var/minis/hooks/retry.sh
minis-on-event register battery_low /var/minis/hooks/pause.sh
minis-doze status
minis-doze request
minis-ps
cat /run/minis-host-status.json
cat /run/android-events.jsonl
cat /run/minis-netlog.jsonl
cat /run/minis-proc.json
```

Görev tamamlandı bildirimindeki "Yeniden dene / Yedekle / Temizle" düğmeleri ilgili
oturumun sandbox'ında hazır komutu çalıştırır (son shell, workspace paketleme, `/tmp` temizliği).

## Guest işletim sistemi

Android guest, Canonical **Ubuntu 24.04 (noble) arm64** `ubuntu-base` imajıdır ve
**PRoot** içinde çalışır (KVM değil, çekirdek user namespace ya da chroot da değil).

| | |
|---|---|
| libc | glibc (`aarch64-linux-gnu`) |
| shell | GNU bash (`/bin/bash`; `/bin/sh` dash'tır) |
| paketler | `apt-get` / `apt`. `yum`/`dnf` yalnızca apt sarmalayıcısıdır, RPM değil |
| mimari | arm64. Depo **ports.ubuntu.com**, archive.ubuntu.com değil |
| init | yok. ubuntu-base PRoot altında systemd'siz çalışır |

PRoot guest içinde **sahte** uid 0 gösterir; bu host root değildir. Host root yalnızca
`su` / `android-su` köprüsünden (Magisk / KernelSU, yoksa Shizuku) gelir.

Bu depoda iOS projesi yoktur. Ubuntu guest yalnızca Android içindir.

## Araç zinciri

```
apt-get update && apt-get install -y python3
minis-dev-setup              # bash, gcc, python3, git, ffmpeg, openjdk-21, gradle, golang-go
minis-android-sdk-setup      # aarch64 aapt2 + platforms 36/35 + CMake 3.31.6 (yedek 3.22.1) + NDK r29 (29.0.14206865)
yum install python3          # → apt-get install -y python3
```

`aapt2` / `zipalign` / `adb` APK'ya **aarch64** statik ikili olarak konur (AOSP,
lzhiyong/android-sdk-tools 35.0.2) ve `/opt/android-sdk` altına açılır. `sdkmanager`
(Google cmdline-tools 12.0, Java) da paketlenir — sdkmanager classpath'ine indirgenmiştir (~20 MB; lint/R8/kotlin-compiler yok).

**Yasak:** guest içine Google'ın linux build-tools / cmake / ndk paketlerini kurmak.
Onlar x86_64'dir; aapt2'yi çalışmayan bir ELF ile ezer ya da eksik ikili bırakır.

Guest Android'in `TMPDIR`'ini (uygulama cache dizini) devralırsa dpkg/apt açılımı bozulur.
PRoot başlarken `TMPDIR`/`TMP`/`TEMP` değerlerini `/tmp` olarak sabitler.

İsteğe bağlı: tam SDK'yı `/var/minis/mounts/android-sdk` altına bind-mount edin.

## Çok ajanlı sistem

Ayarlar → Agent Runtime → **Çok ajanlı** (derin bağlantı `minis://settings/multi-agent`):

- Ana oturum modeli **görev koordinatörü**dür: böler, dağıtır, kabul eder, özetler — tüm işi tek başına yapmaz.
- Araç `run_subagent`'tır. Aynı turda birden çok bağımsız çağrı paralel çalışır; üst sınır 1–8 (varsayılan 3) ve "ekip modeli" havuzundan seçilen sayıyla bağlantılıdır.
- Bağımlı aşamalar önceki aşama kabul edilmeden başlamaz.
- Alt ajanlar ana oturumu göremez; prompt kendi kendine yeterli olmalıdır; alt ajanlar yeni alt ajan açamaz.
- Ekip modeli boşsa ana oturum modeli kullanılır; doluysa havuzda sırayla döner, çağrıda tekil model de seçilebilir.
- Oturum menüsü **Plan tartışması**: açıkken her kullanıcı mesajı önce "ana oturum önerisi → ekip modeli bağımsız duruş, tam metin paylaşımı, en fazla 3 tur uzlaşma" akışından geçer.

## Resmi OpenMinis ile birlikte yaşama

| | Resmi | Bu dal |
|---|---|---|
| `applicationId` | `com.openminis.app` | `com.openminis.linux` |
| Başlatıcı adı | Minis | Minis Ultra |
| Soyut soket | `native-offload` | `native-offload-linux-<pid>` (süreç başına ayrı ad) |
| Debug JSON-RPC | `127.0.0.1:5321` | `127.0.0.1:5322` |
| Guest | Alpine musl | Ubuntu 24.04 glibc |
| Rootfs dizini | `files/alpine-rootfs` | `files/ubuntu-rootfs` |

İlk açılışta Ubuntu açılır ve artık kalan `alpine-rootfs` silinir. Varlıkları yeniden üretmek için:

```
./scripts/prepare_android_sandbox.sh
```

## Host `su` (Shizuku ile birlikte çalışır)

Önce Magisk / KernelSU denenir. `su` yoksa ya da Magisk reddederse aynı komut binder
hazır olduğunda Shizuku üzerinden yeniden denenir. Ayarlar → İzinler → Shizuku'yu yetkilendirin.

```
su -c id
android-su status
```

Derin bağlantı: `minis://settings/host-su`.

## Paylaşımlı depolama

SAF dizinleri `/var/minis/mounts/<ad>/` altına bağlanır. "Tüm dosyalara erişim" varsa:
`/sdcard`, `/storage/emulated/0`, `/var/minis/mounts/sdcard`.

Sistem "Dosyalar" uygulamasında ayrıca bir **Minis Ultra** depolama kökü görünür:
`memory/` (genel bellek: SOUL.md, LEARNED.md, kişilik kartları) ve `skills/`.

## İlk derlemede Go / rclone.aar neden eksik olabilir

`src/android/app/libs/rclone.aar` gomobile çıktısıdır (~15 MB), `.gitignore` içindedir ve
APK derlemesinin **zorunlu** bağımlılığı değildir.

- AAR yoksa Gradle `src/rcloneStub` kaynağını derler, APK üretilir; SMB/WebDAV/SFTP/S3/FTP
  uzak yedeklemeleri RPC çağrısında **HTTP 501** ve açıklayıcı bir mesaj döner. Yani bu
  durumda "yedek alındı" **sanılmamalıdır**; Ayarlar → Yedekleme ekranı bunu açıkça yazmalıdır.
- Tam uzak yedekleme için host'ta Go 1.26+ (bulutta sabit 1.26.8) ve gomobile gerekir;
  ardından `./deps/build_rclone_android.sh` çalıştırılıp AAR üretilir.
- Guest içinde `minis-dev-setup` `golang-go` kurar; sandbox'ta bağlamayı yeniden üretmek mümkündür,
  ancak Windows/macOS'tan ilk APK derlemesi için Go şart değildir.

## `minis` CLI

Sandbox'a gömülü akıllı CLI (`/usr/local/bin/minis`, paket `/usr/local/lib/minis_cli`, python3 gerekir):

- Güvenlik: `policy` (deny/confirm + RBAC `user`), hash zincirli `audit`, şifreli `secret` kasası, `simulate`, `exec --dry-run`
- Akıllı: `history`, `alias`, `palette`, `completion`, `lang`, `voice`
- Otomasyon/AI: `script`, `recipe`, `record`/`replay`, `cron` (+ `cron sync` AlarmManager), `watch`, `ask`, `do`, `explain`, `suggest`, `learn`
- IaC: `init`/`plan`/`apply`/`drift`/`synthesize` (`minis.yaml` + `.env` + `--set`)
- Gözlem/TUI: `logs` (+ `--tui`), `metrics` (+ OTLP dışa aktarma), `profile`, `debug`, `top`, `files`, `agents --watch`, `status`
- Uzak/ekosistem: `mcp`, `pkg`, `sessions`, `ssh`, `tunnel`, `fleet`, `run-q`, `ci`, `release`, `sync`, `raw`

Her çalıştırma politika + denetim + metrik katmanlarından geçer; `minis help <komut> --examples`
örnek ve sık yapılan hataları gösterir. Test: `bash scripts/minis_cli_selftest.sh`.

## `minis-*` araç seti

`/usr/local/lib/minis_tools` (**37 araç**, `minis-tools --list`):

- Ortam: `minis-snapshot`, `minis-lock`, `minis-fs-policy`, `minis-netprofile`, `minis-enclave`, `minis-apt-cache`, `minis-health`, `minis-ws`
- Canlı ekran: `minis-live-screen` (+ uygulama tarafı `LiveScreenConfig`/`LiveScreenMetrics`, `live_screen action=config`, `/run/minis-host-status.json`)
- Roller: `minis-role-market`, `minis-team`, `minis-role`, `minis-role-league`, `minis-collab`, `minis-chain`
- Güvenlik: `minis-root`, `minis-audit`, `minis-permissions`, `minis-security`, `minis-cve`, `minis-privacy`, `minis-parental`, `minis-org-policy`, `minis-privilege`
- Uygulama: `minis-skillify`, `minis-screen-rec`, `minis-screens`, `minis-vpn`, `minis-netmon`, `minis-profile-auto`, `minis-macro`, `minis-flow`, `minis-template`, `minis-sensors`, `minis-browser-bridge`, `minis-backup`, `minis-a11y-audit`

Test: `bash scripts/minis_tools_selftest.sh`.

> Not: `assets/default_mount/usr/local/bin/minis-*` altındaki ~600 baytlık dosyalar stub değildir;
> hepsi `minis_tools.cli <araç>` dispatcher'ına yönelen ince sarmalayıcılardır (python3 gerekir).

## Canlı Tuval (`ui/canvas`)

Sohbet ekranındaki **Tuval** düğmesi ya da `minis://canvas[?session=<id>]` derin bağlantısı
tam ekran Canlı Tuval'i açar:

- WebView canlı önizleme (`designer/index.html` ya da `sites/<ad>/index.html`); dosya
  değişince `FileChangeHub` → debounce → otomatik yenileme.
- Çizim katmanı: kalem, fosforlu, ok, dikdörtgen, not, renk paleti, geri al / yinele / temizle.
- Sesli komut (`SpeechRecognitionManager`): kısa komutlar yerelde (`geri al`, `yinele`,
  `temizle`, `yenile`, `kaydet`), uzun talepler ajan istemine gider (işaretlerin yüzde
  koordinatlarıyla birlikte).
- Responsive ön ayar (Sığdır / Telefon / Tablet / Masaüstü), dosya ağacı çekmecesi,
  hazır şablonlar, "Değiştiriliyor…" şeridi, konsol hata sayacı, WebView anlık görüntüsü
  (`.canvas/snapshot.png`), gönderim öncesi `.canvas/checkpoint` geri dönüş noktası.
- Dış ağ istekleri (https) varsayılan **blok**; sarı şeride dokununca o oturum için açılır.
- Güvenlik: yalnız `/var/minis/workspace` altına okuma/yazma (`CanvasPathGuard`).

## Yetki otomasyonu — `minis-privilege`

`minis-privilege` device-wide yetkileri tek çatı altında toplar:

```
minis-privilege status                    # backend'ler: device_owner / shizuku / termux_api / accessibility / su
minis-privilege toggle on|off             # otomasyonu aç/kapat
minis-privilege prefer device_owner|termux_api
minis-privilege grant [--dry-run]         # runtime izinlerini aktif backend ile ver
minis-privilege owner [--confirm]         # Device Owner ataması (dpm set-device-owner) — veri SİLMEZ
minis-privilege wireless read|show        # kablosuz hata ayıklama eşleştirme kodu
minis-privilege boot                      # yeniden başlatma sonrası kayıtlı izinleri yeniden uygula
```

Varsayılan backend Device Owner'dır; erişilemezse Termux:API'ye (veya Shizuku'ya) düşer.
`owner` komutu `--confirm` olmadan hiçbir şey çalıştırmaz ve `wipeData()` çağırmaz.

## Termux köprüsü — `minis-termux`

Termux (com.termux) ayrı bir uygulama ve ayrı uid'dir; `$PREFIX` sandbox'tan okunamaz
(root yok). Köprü **sshd + guest anahtarı** ile kurulur: Termux'ta `sshd` 8022'de açılır,
Minis `ssh -p 8022 127.0.0.1` ile orada komut çalıştırır. Ayrıntı: `docs/TERMUX-BRIDGE.md`.

```
minis-termux durum                 # Termux kurulu mu, sshd açık mı, anahtar var mı (--json)
minis-termux yol-haritasi          # adım adım kurulum rehberi
minis-termux betik                 # /sdcard/minis-termux-kur.sh dosyasını (yeniden) üretir
minis-termux bagla                 # sshd'yi dener; kapalıysa Termux'u öne getirir + ne yapılacağını söyler
minis-termux sh "uname -a"         # Termux içinde komut çalıştır
minis-termux kabuk                 # stdin'deki betiği Termux'ta koşar
minis-termux kopyala <y> <h>       # dosyayı Termux'a kopyala (scp yok → base64)
minis-termux getir <h> <y>         # Termux'tan dosya al
minis-termux yetki                 # Termux:API ile ek erişim (kamera, sensör, wifi…)
minis-termux unut                  # kayıtlı bağlantıyı sil
```

Kullanıcı bir kez Termux'ta `bash /sdcard/minis-termux-kur.sh` çalıştırır (openssh + anahtar +
sshd + `~/.termux/boot/minis-sshd.sh`). Bağlantı yapılandırması
`/var/minis/shared/termux/config.json` içinde kalır → uygulama kapanıp açıldıktan sonra
`minis-termux bagla` yeterlidir.

**Ne kazandırır:** Termux'un paket deposu (kotlin, rust, clang, nodejs, go, ffmpeg,
proot-distro), `Termux:X11` ile GUI, `termux-api` ile kamera/sensör/wifi bilgisi (root gerekmez).
**Sınır:** root yok, `targetSdk 28` → `termux-wake-lock` şart, OEM CPU politikası Termux'u da öldürebilir.
