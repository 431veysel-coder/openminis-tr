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
