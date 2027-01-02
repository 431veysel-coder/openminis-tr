"""minis-termux — Termux köprüsü: durum, kurulum yol haritası, bağlantı, kalıcılık.

Termux (com.termux) ayrı bir uygulama ve AYRI bir uid'dir; bizim sandbox onun
$PREFIX'ine doğrudan erişemez. Köprü iki taraflı kurulur:

  1) Termux tarafı (kullanıcı bir kez):  ~/.ssh/authorized_keys + sshd (8022)
  2) Minis tarafı (bu araç):             ssh -p 8022 ile komut çalıştırma

Kalıcılık: yapılandırma `/var/minis/shared/termux/config.json` içinde durur
(sohbet silinse de kalır); Termux:Boot kuruluysa sshd açılışta kendiliğinden
kalkar, biz de `durum`/`bagla` çağrıldığında hazır buluruz.

Kullanım
  minis-termux durum              Termux kurulu mu, sshd açık mı, anahtar var mı
  minis-termux yol-haritasi       adım adım kurulum rehberi (kopyala-çalıştır)
  minis-termux betik              /sdcard/minis-termux-kur.sh dosyasını (yeniden) üretir
  minis-termux bagla [--kur]      sshd'yi dene; kapalıysa Termux'u öne getir + uyar
  minis-termux sh "<komut>"       Termux içinde komut çalıştır (uname, pkg, kotlin…)
  minis-termux kabuk              Termux'ta etkileşimsiz kabuk oturumu (stdin)
  minis-termux kopyala <y> <h>    dosyayı Termux'a kopyala (scp benzeri, base64)
  minis-termux getir <y> <h>      dosyayı Termux'tan al
  minis-termux yetki              Termux:API ile Android'e ek erişim (termux-api)
  minis-termux unut               kayıtlı bağlantıyı sil
"""
from __future__ import annotations

import base64
import json
import os
import socket
import subprocess
import sys
from pathlib import Path

from . import core as C

DEFAULT_PORT = 8022
CFG = Path("/var/minis/shared/termux/config.json")
SDCARD_BOOTSTRAP = Path("/sdcard/minis-termux-kur.sh")
KEY = Path.home() / ".ssh" / "id_ed25519"


# ------------------------------------------------------------------ yardımcı

def _shizuku(cmd: str, timeout: float = 20):
    exe = C.which("android-shizuku-cli")
    if not exe:
        return None
    rc, out, err = C.run([exe, "exec", cmd], timeout=timeout)
    raw = (out or "") + (err or "")
    i = raw.find("{")
    if i < 0:
        return None
    try:
        j = json.loads(raw[i: raw.rfind("}") + 1])
    except Exception:
        return None
    if not j.get("ok"):
        return None
    return (j.get("data") or {}).get("stdout") or ""


def _port_open(port: int, host: str = "127.0.0.1", timeout: float = 1.5) -> bool:
    s = socket.socket()
    s.settimeout(timeout)
    try:
        s.connect((host, port))
        return True
    except Exception:
        return False
    finally:
        s.close()


def _cfg() -> dict:
    d = C.read_json(CFG, {}) or {}
    d.setdefault("host", "127.0.0.1")
    d.setdefault("port", DEFAULT_PORT)
    d.setdefault("user", "u0_a463")
    d.setdefault("key", str(KEY))
    return d


def _save(d: dict) -> None:
    CFG.parent.mkdir(parents=True, exist_ok=True)
    C.write_json(CFG, d, 0o600)


def _termux_installed() -> bool:
    out = _shizuku("pm list packages 2>/dev/null | grep -c '^package:com.termux$'")
    if out is not None:
        try:
            return int(out.strip() or "0") > 0
        except ValueError:
            return False
    return False


def _ssh(host: str, port: int, user: str, key: str, argv_remote: str, timeout: float = 120,
         stdin_text: str | None = None, extra: list[str] | None = None):
    exe = C.which("ssh")
    if not exe:
        return 127, "", C.L("ssh yok — `apt-get install -y openssh-client`",
                            "ssh yok — `apt-get install -y openssh-client`")
    cmd = [exe, "-p", str(port), "-o", "BatchMode=yes", "-o", "StrictHostKeyChecking=no",
           "-o", "UserKnownHostsFile=/dev/null", "-o", "ConnectTimeout=6", "-o", "LogLevel=ERROR",
           "-i", key]
    if extra:
        cmd += extra
    cmd += ["%s@%s" % (user, host), argv_remote]
    return C.run(cmd, timeout=timeout, input_text=stdin_text)


# ------------------------------------------------------------------- durum

def cmd_durum(args: list[str]) -> int:
    """Termux köprüsü durumu: kurulu mu, sshd açık mı, anahtar hazır mı."""
    cfg = _cfg()
    inst = _termux_installed()
    openp = _port_open(cfg["port"], cfg["host"])
    has_key = KEY.is_file()
    boot = Path("/sdcard/minis-termux-kur.sh").is_file()
    api = None
    exe = C.which("termux-api")
    if exe:
        api = True
    res = {
        "termux_kurulu": inst,
        "sshd_port": cfg["port"],
        "sshd_acik": openp,
        "guest_anahtari": has_key,
        "kurulum_betigi_sdcard": boot,
        "termux_api_komutu": bool(api),
        "kayitli_baglanti": cfg,
        "hazir": bool(inst and openp and has_key),
    }
    if C.want_json():
        C.emit(res)
        return 0
    print(C.c("Termux köprüsü", "bold"))
    print("  Termux kurulu        : %s" % ("evet" if inst else "HAYIR"))
    print("  sshd (%d) açık      : %s" % (cfg["port"], "evet" if openp else "hayır"))
    print("  guest anahtarı       : %s (%s)" % ("var" if has_key else "YOK", KEY))
    print("  kurulum betiği       : %s" % ("/sdcard/minis-termux-kur.sh" if boot else "yok (minis-termux betik)"))
    print("  kayıtlı bağlantı     : %s@%s:%s" % (cfg["user"], cfg["host"], cfg["port"]))
    print("  DURUM                : %s" % ("HAZIR" if res["hazir"] else "kurulmadı → minis-termux yol-haritasi"))
    return 0 if res["hazir"] else 1


# -------------------------------------------------------------- yol haritası

ROADMAP = """
Termux köprüsü — kurulum yol haritası
======================================

NEDEN: Termux ayrı bir uygulama, ayrı uid. Bizim sandbox onun $PREFIX'ine
erişemez (root yok). Köprü «Termux'ta sshd + guest'in anahtarı» üzerinden
kurulur; sonra sandıktan `ssh -p 8022` ile Termux içinde komut çalışırız.

ADIM 1 — Termux'ta şunu çalıştır (kopyala-yapıştır):
    bash /sdcard/minis-termux-kur.sh

  Betik ne yapar:
    · openssh kurar
    · guest anahtarını ~/.ssh/authorized_keys'e ekler
    · allow-external-apps = true yazar
    · sshd'yi 8022'de başlatır
    · ~/.termux/boot/minis-sshd.sh koyar (Termux:Boot varsa açılışta sshd kalkar)

  Betik yoksa:  minis-termux betik   → /sdcard/minis-termux-kur.sh yeniden üretilir

ADIM 2 — (isteğe bağlı) araç zinciri, Termux'ta:
    bash /sdcard/minis-termux-kur.sh araclar
    # kotlin rust clang nodejs python git proot-distro

ADIM 3 — Minis tarafı doğrulama:
    minis-termux durum
    minis-termux bagla            # sshd'yi dener, kapalıysa Termux'u öne getirir
    minis-termux sh "uname -a; pkg list-installed | head"

ADIM 4 — kalıcılık:
    · Termux:Boot + ~/.termux/boot/minis-sshd.sh → açılışta sshd
    · yapılandırma /var/minis/shared/termux/config.json (sohbet silinse de kalır)
    · uygulama kapanıp açıldığında: `minis-termux bagla` yeterlidir
"""


def cmd_yol_haritasi(args: list[str]) -> int:
    """Adım adım Termux köprüsü kurulum rehberi."""
    if C.want_json():
        C.emit({"roadmap": ROADMAP.strip(), "bootstrap": str(SDCARD_BOOTSTRAP)})
        return 0
    print(ROADMAP)
    return 0


BOOTSTRAP = r"""#!/data/data/com.termux/files/usr/bin/bash
# minis-termux-kur.sh — Minis X Ultra <-> Termux köprüsü (OLAY TABANLI sshd).
#
# ZAMANLAYICI YOK: sshd daemon olarak koşmaz. socat 8022'yi dinler ve YALNIZCA
# bir bağlantı geldiğinde `sshd -i` (inetd kipi) başlatır; oturum bitince sshd çıkar.
# Yani "ihtiyaç olduğunda devreye girer", periyodik uyanma yoktur.
set -u
GUEST_PUBKEY='__PUBKEY__'

if [ "${1:-}" = "araclar" ]; then
  echo "== araç zinciri"
  pkg install -y kotlin rust clang nodejs python git proot-distro || echo "  bazı paketler kurulamadı"
  exit 0
fi

echo "== 1/6 openssh + socat (olay dinleyicisi)"
pkg install -y openssh socat || { echo "pkg install başarısız — önce: pkg update"; exit 1; }

echo "== 2/6 yetkili anahtar"
mkdir -p "$HOME/.ssh"; chmod 700 "$HOME/.ssh"
touch "$HOME/.ssh/authorized_keys"; chmod 600 "$HOME/.ssh/authorized_keys"
grep -qF "$GUEST_PUBKEY" "$HOME/.ssh/authorized_keys" 2>/dev/null || echo "$GUEST_PUBKEY" >> "$HOME/.ssh/authorized_keys"
echo "  satır: $(wc -l < "$HOME/.ssh/authorized_keys")"

echo "== 3/6 sshd host anahtarları + inetd yapılandırması"
ssh-keygen -A >/dev/null 2>&1 || true
CFG="$HOME/.ssh/sshd_config_minis"
cat > "$CFG" <<'SSHDEOF'
Port 8022
UseDNS no
PasswordAuthentication no
PubkeyAuthentication yes
AuthorizedKeysFile .ssh/authorized_keys
PermitRootLogin no
PrintMotd no
SSHDEOF
chmod 600 "$CFG"

echo "== 4/6 dinleyiciyi başlat (olay tabanlı; zamanlayıcı YOK)"
grep -q 'allow-external-apps' "$HOME/.termux/termux.properties" 2>/dev/null || {
  mkdir -p "$HOME/.termux"; printf '\nallow-external-apps = true\n' >> "$HOME/.termux/termux.properties";
}
if pgrep -f 'socat TCP-LISTEN:8022' >/dev/null 2>&1; then
  echo "  dinleyici zaten açık"
else
  socat TCP-LISTEN:8022,fork,reuseaddr EXEC:"$PREFIX/bin/sshd -i -f $CFG" >/dev/null 2>&1 &
  sleep 1
  pgrep -f 'socat TCP-LISTEN:8022' >/dev/null 2>&1 && echo "  dinleyici :8022 hazır (sshd yalnızca bağlantıda koşar)" \
    || echo "  dinleyici başlamadı; elle: socat TCP-LISTEN:8022,fork,reuseaddr EXEC:\"$PREFIX/bin/sshd -i -f $CFG\" &"
fi

echo "== 5/6 açılışta otomatik (Termux:Boot)"
mkdir -p "$HOME/.termux/boot"
cat > "$HOME/.termux/boot/minis-sshd.sh" <<'BOOTEOF'
#!/data/data/com.termux/files/usr/bin/sh
# OLAY TABANLI köprü — zamanlayıcı yok; socat bağlantı gelince sshd -i başlatır.
termux-wake-lock 2>/dev/null
CFG="$HOME/.ssh/sshd_config_minis"
pgrep -f 'socat TCP-LISTEN:8022' >/dev/null 2>&1 || \
  socat TCP-LISTEN:8022,fork,reuseaddr EXEC:"$PREFIX/bin/sshd -i -f $CFG" >/dev/null 2>&1 &
BOOTEOF
chmod +x "$HOME/.termux/boot/minis-sshd.sh"
rm -f "$HOME/.termux/boot/minis-bekci.sh" 2>/dev/null   # eski zamanlayıcılı bekçi varsa kaldır
echo "  $HOME/.termux/boot/minis-sshd.sh (eski minis-bekci.sh silindi)"

echo "== 6/6 pil optimizasyonu notu"
echo "  Ayarlar → Pil → Termux → 'Kısıtlama yok' seçili olsun (minis-termux izin --ekle de dener)"

echo
echo "HAZIR. Minis sandbox:  ssh -p 8022 $(whoami)@127.0.0.1"
"""


def cmd_betik(args: list[str]) -> int:
    """Kurulum betiğini /sdcard/minis-termux-kur.sh olarak (yeniden) üretir."""
    pub = ""
    if KEY.with_suffix(".pub").is_file():
        pub = KEY.with_suffix(".pub").read_text().strip()
    if not pub:
        print(C.L("guest anahtarı yok — `ssh-keygen -t ed25519 -N '' -f ~/.ssh/id_ed25519`",
                  "guest anahtarı yok — `ssh-keygen -t ed25519 -N '' -f ~/.ssh/id_ed25519`"))
        return 1
    body = BOOTSTRAP.replace("__PUBKEY__", pub)
    try:
        SDCARD_BOOTSTRAP.write_text(body)
        os.chmod(SDCARD_BOOTSTRAP, 0o644)
    except Exception as e:  # noqa: BLE001
        print("yazılamadı: %s" % e)
        return 1
    if C.want_json():
        C.emit({"yazildi": str(SDCARD_BOOTSTRAP), "bytes": len(body)})
        return 0
    print(C.c("yazıldı", "green") + ": %s" % SDCARD_BOOTSTRAP)
    print("Termux'ta çalıştır:  bash %s" % SDCARD_BOOTSTRAP)
    return 0


# ------------------------------------------------------------------- bağlan

def cmd_bagla(args: list[str]) -> int:
    """sshd'yi dener; kapalıysa Termux'u öne getirir ve ne yapılacağını söyler."""
    cfg = _cfg()
    if _port_open(cfg["port"], cfg["host"]):
        rc, out, err = _ssh(cfg["host"], cfg["port"], cfg["user"], cfg["key"], "echo ok", timeout=30)
        ok = rc == 0 and "ok" in (out or "")
        if C.want_json():
            C.emit({"baglandi": ok, "port": cfg["port"], "cikis": (out or err or "").strip()[:200]})
        else:
            print(C.c("bağlandı", "green") if ok else C.c("port açık ama ssh hatası", "yellow"))
            print((out or err or "").strip()[:300])
        C.audit("termux", "connect", "ok=%s port=%s" % (ok, cfg["port"]))
        return 0 if ok else 1
    # kapalı: Termux'u öne getirmeyi dene, kullanıcıya net komut ver
    _shizuku("monkey -p com.termux -c android.intent.category.LAUNCHER 1")
    if C.want_json():
        C.emit({"baglandi": False, "port": cfg["port"], "neden": "sshd kapali",
                "yap": "Termux'ta: sshd   (ya da: bash /sdcard/minis-termux-kur.sh)"})
        return 1
    print(C.c("sshd kapalı", "yellow") + " (%s:%s)" % (cfg["host"], cfg["port"]))
    print("Termux'u öne getirdim. Termux'ta şunu çalıştır:")
    print("    sshd")
    print("bir kez kurulum:  bash /sdcard/minis-termux-kur.sh   (yoksa: minis-termux betik)")
    print("sonra tekrar:     minis-termux bagla")
    return 1


# ---------------------------------------------------------------- komut koş

def cmd_sh(args: list[str]) -> int:
    """Termux içinde komut çalıştır: minis-termux sh \"uname -a\"."""
    if not args:
        print(C.L("kullanım: minis-termux sh \"<komut>\"",
                  "kullanım: minis-termux sh \"<komut>\""))
        return 2
    cfg = _cfg()
    remote = " ".join(args)
    if not _port_open(cfg["port"], cfg["host"]):
        print(C.L("sshd kapalı — `minis-termux bagla` dene",
                  "sshd kapalı — `minis-termux bagla` dene"), file=sys.stderr)
        return 1
    rc, out, err = _ssh(cfg["host"], cfg["port"], cfg["user"], cfg["key"], remote, timeout=600)
    if C.want_json():
        C.emit({"rc": rc, "stdout": out, "stderr": err})
    else:
        sys.stdout.write(out or "")
        sys.stderr.write(err or "")
    C.audit("termux", "sh", "rc=%s cmd=%s" % (rc, remote[:120]))
    return rc


def cmd_kabuk(args: list[str]) -> int:
    """Termux'ta etkileşimsiz kabuk oturumu: stdin'deki betiği koşturur."""
    cfg = _cfg()
    if not _port_open(cfg["port"], cfg["host"]):
        print("sshd kapalı", file=sys.stderr)
        return 1
    data = sys.stdin.read() if not sys.stdin.isatty() else ""
    if not data.strip():
        print(C.L("boru ile betik ver:  echo 'uname -a' | minis-termux kabuk",
                  "boru ile betik ver:  echo 'uname -a' | minis-termux kabuk"))
        return 2
    rc, out, err = _ssh(cfg["host"], cfg["port"], cfg["user"], cfg["key"], "bash -s", timeout=900,
                        stdin_text=data)
    sys.stdout.write(out or "")
    sys.stderr.write(err or "")
    return rc


def cmd_kopyala(args: list[str]) -> int:
    """Yerel dosyayı Termux'a kopyala: minis-termux kopyala <yerel> <uzak-yol>."""
    if len(args) < 2:
        print("kullanım: minis-termux kopyala <yerel> <uzak-yol>")
        return 2
    src, dst = Path(args[0]), args[1]
    if not src.is_file():
        print("dosya yok: %s" % src)
        return 1
    cfg = _cfg()
    b64 = base64.b64encode(src.read_bytes()).decode()
    remote = "mkdir -p \"$(dirname '%s')\" && base64 -d > '%s'" % (dst, dst)
    rc, out, err = _ssh(cfg["host"], cfg["port"], cfg["user"], cfg["key"], remote, timeout=300, stdin_text=b64)
    if rc == 0:
        print(C.c("kopyalandı", "green") + " → %s (%d bayt)" % (dst, src.stat().st_size))
    else:
        print(err or out)
    return rc


def cmd_getir(args: list[str]) -> int:
    """Termux'tan dosya al: minis-termux getir <uzak-yol> <yerel>."""
    if len(args) < 2:
        print("kullanım: minis-termux getir <uzak-yol> <yerel>")
        return 2
    remote, dst = args[0], Path(args[1])
    cfg = _cfg()
    rc, out, err = _ssh(cfg["host"], cfg["port"], cfg["user"], cfg["key"],
                        "base64 -w0 '%s' 2>/dev/null" % remote, timeout=300)
    if rc != 0 or not out.strip():
        print(err or "okunamadı")
        return 1
    try:
        dst.write_bytes(base64.b64decode(out.strip()))
    except Exception as e:  # noqa: BLE001
        print("çözülemedi: %s" % e)
        return 1
    print(C.c("alındı", "green") + " → %s (%d bayt)" % (dst, dst.stat().st_size))
    return 0


def cmd_yetki(args: list[str]) -> int:
    """Termux:API ile Android'e ek erişim (pil, TTS, pano, bildirim, kamera…)."""
    exe = C.which("termux-api")
    cmds = ["termux-battery-status", "termux-notification", "termux-clipboard-get",
            "termux-tts-speak", "termux-sensor", "termux-camera-photo", "termux-wifi-connectioninfo",
            "termux-telephony-deviceinfo", "termux-toast"]
    res = {"termux_api": bool(exe), "komutlar": cmds}
    if C.want_json():
        C.emit(res)
        return 0
    print(C.c("Termux:API", "bold"), "→", "kurulu" if exe else "komut yok (Termux:API uygulaması + termux-api paketi)")
    print("Bize kattığı ek erişim (root gerekmez):")
    for c in cmds:
        print("  ·", c)
    print("\nNot: pile/pano/bildirim için bizde zaten android-* CLI'ları var;")
    print("     kamera, sensör, wifi/telefon bilgisi Termux:API ile eklenir.")
    return 0


def cmd_unut(args: list[str]) -> int:
    """Kayıtlı bağlantı yapılandırmasını sil."""
    try:
        CFG.unlink()
    except FileNotFoundError:
        pass
    print("kayıtlı bağlantı silindi: %s" % CFG)
    return 0


# ------------------------------------------------------- derin: izin/yetki

def _wl_has(pkg: str) -> bool:
    # `dumpsys deviceidle whitelist` önbellekli/bayat liste dönebiliyor; canlı liste:
    # `cmd deviceidle whitelist`. Satır biçimi: `user,<paket>,<uid>`.
    out = _shizuku("cmd deviceidle whitelist") or ""
    for line in out.splitlines():
        v = line.strip()
        if v == "user,%s" % pkg or v.startswith("user,%s," % pkg):
            return True
    return False


def _wl_add(pkg: str) -> bool:
    """Pil optimizasyonu muafiyetine ekle (shell yetkisi varsa)."""
    out = _shizuku("cmd deviceidle whitelist +%s" % pkg) or ""
    return "Added" in out or _wl_has(pkg)


def _perm_granted(pkg: str, perm: str) -> bool:
    out = _shizuku("pm list permissions -g -d 2>/dev/null | grep -c %s" % perm)
    # asÍl doğrulama: app'in granted izin listesi
    o2 = _shizuku("dumpsys package %s | grep -c '%s: granted=true'" % (pkg, perm))
    try:
        return int((o2 or "0").strip()) > 0
    except ValueError:
        return False


def cmd_izin(args: list[str]) -> int:
    """Termux köprüsü için izin/yetki denetimi (granted · whitelist · boot · widget).
    Kullanım: minis-termux izin [--ekle]  → --ekle: eksik pil muafiyetlerini ekler."""
    ekle = "--ekle" in args
    if ekle:
        for p in ("com.termux", "com.termux.api", "com.termux.boot", "com.minispro.app"):
            if not _wl_has(p):
                _wl_add(p)
    checks = {
        "termux_pil_muafiyeti": _wl_has("com.termux"),
        "termux_api_pil_muafiyeti": _wl_has("com.termux.api"),
        "termux_boot_pil_muafiyeti": _wl_has("com.termux.boot"),
        "minispro_pil_muafiyeti": _wl_has("com.minispro.app"),
        "minispro_run_command_izni": _perm_granted("com.minispro.app", "com.termux.permission.RUN_COMMAND"),
    }
    pkgs = _shizuku("pm list packages | grep -c termux") or "0"
    boot_enabled = _shizuku("dumpsys package com.termux.boot | grep -c 'enabled=0'")
    widget_prov = _shizuku("dumpsys package com.termux.widget | grep -c 'Provider'")
    res = {
        "kontrol": checks,
        "termux_paket_sayisi": int(pkgs.strip() or "0"),
        "termux_boot_kurulu": bool(boot_enabled and boot_enabled.strip() not in ("", "0")),
        "termux_widget_provider": int((widget_prov or "0").strip() or 0),
    }
    if C.want_json():
        C.emit(res)
        return 0
    print(C.c("Termux izin/yetki denetimi", "bold"))
    for k, v in checks.items():
        print("  %-28s %s" % (k, "var" if v else "YOK"))
    print("  termux paket sayısı         %d" % res["termux_paket_sayisi"])
    print("  Termux:Boot kurulu          %s" % ("evet" if res["termux_boot_kurulu"] else "hayır"))
    print("  Termux:Widget provider      %d" % res["termux_widget_provider"])
    print("\nKomutla açık izinler:")
    print("  pil muafiyeti : cmd deviceidle whitelist +com.termux  (veya Ayarlar → Pil)")
    print("  RUN_COMMAND   : pm grant com.minispro.app com.termux.permission.RUN_COMMAND")
    print("                  (izin verilse bile isteği com.minispro.app göndermeli → APK değişikliği)")
    return 0


# ------------------------------------------------- derin: otomatik başlatma

def cmd_otomatik(args: list[str]) -> int:
    """Otomatik başlatma — OLAY TABANLI: Termux:Boot kancası socat dinleyicisini kurar.
    Zamanlayıcı/uyu-döngü YOK: sshd yalnızca bir bağlantı geldiğinde (`sshd -i`) koşar."""
    cfg = _cfg()
    kaldir = "kaldir" in args
    if not kaldir and not _port_open(cfg["port"], cfg["host"]):
        print(C.L("dinleyici kapalı — önce kurulum: bash /sdcard/minis-termux-kur.sh",
                  "dinleyici kapalı — önce kurulum: bash /sdcard/minis-termux-kur.sh"))
        return 1
    if kaldir:
        remote = ("rm -f $HOME/.termux/boot/minis-sshd.sh $HOME/.termux/boot/minis-bekci.sh; "
                  "echo removed")
    else:
        remote = (
            "mkdir -p $HOME/.termux/boot; "
            "rm -f $HOME/.termux/boot/minis-bekci.sh; "
            "cat > $HOME/.termux/boot/minis-sshd.sh <<'EOS'\n"
            "#!/data/data/com.termux/files/usr/bin/sh\n"
            "# OLAY TABANLI: socat 8022'yi dinler, baglanti gelince sshd -i baslatir.\n"
            "termux-wake-lock 2>/dev/null\n"
            "CFG=\"$HOME/.ssh/sshd_config_minis\"\n"
            "pgrep -f 'socat TCP-LISTEN:8022' >/dev/null 2>&1 || \\\n"
            "  socat TCP-LISTEN:8022,fork,reuseaddr EXEC:\"$PREFIX/bin/sshd -i -f $CFG\" >/dev/null 2>&1 &\n"
            "EOS\n"
            "chmod +x $HOME/.termux/boot/minis-sshd.sh; echo ok"
        )
    rc, out, err = _ssh(cfg["host"], cfg["port"], cfg["user"], cfg["key"], remote, timeout=120)
    ok = (rc == 0 and "ok" in (out or "")) or "removed" in (out or "")
    if C.want_json():
        C.emit({"otomatik": ok, "kaldir": kaldir, "out": (out or err or "").strip()[:200]})
    else:
        if ok:
            print(C.c("tamam", "green"), "→", ("otomatik başlatma kaldırıldı" if kaldir
                  else "kuruldu: $HOME/.termux/boot/minis-sshd.sh (olay tabanlı socat dinleyicisi)"))
            print("Termux:Boot kurulu olmalı; pil tasarrufunu kapat (minis-termux izin --ekle)")
        else:
            print("başarısız:", (out or err or "").strip()[:300])
    C.audit("termux", "otomatik", "ok=%s kaldir=%s" % (ok, kaldir))
    return 0 if ok else 1


def cmd_tetik(args: list[str]) -> int:
    """İHTİYAÇ ANINDA tetikleme: bağlantı dene → olay tabanlı dinleyici sshd'yi başlatır.

    Zamanlayıcı yok. Port kapalıysa yapılabilecekler sırayla denenir:
      1) 8022'ye bağlanmayı dene (socat → sshd -i) — olay tabanlı yol
      2) RUN_COMMAND izniyle Termux'a 'socat …' başlatma isteği (izin/uygulama gerekir)
      3) Termux'u öne getir + kullanıcıya tek komut söyle
    """
    cfg = _cfg()
    if _port_open(cfg["port"], cfg["host"]):
        rc, out, err = _ssh(cfg["host"], cfg["port"], cfg["user"], cfg["key"], "echo tetiklendi", timeout=30)
        ok = rc == 0
        if C.want_json():
            C.emit({"tetiklendi": ok, "yol": "loopback-sshd-inetd", "out": (out or err or "").strip()[:120]})
        else:
            print(C.c("tetiklendi", "green") if ok else "port açık, ssh hatası:")
            print((out or err or "").strip()[:200])
        return 0 if ok else 1
    # RUN_COMMAND dene (manifest izni derlenmiş sürümde varsa çalışır; yoksa hata metni döner)
    cmd = ("am startservice --user 0 -n com.termux/com.termux.app.RunCommandService "
           "-a com.termux.RUN_COMMAND --es com.termux.RUN_COMMAND_PATH "
           "/data/data/com.termux/files/usr/bin/socat "
           "--esa com.termux.RUN_COMMAND_ARGUMENTS "
           "'TCP-LISTEN:8022,fork,reuseaddr,EXEC:/data/data/com.termux/files/usr/bin/sshd -i' "
           "--ez com.termux.RUN_COMMAND_BACKGROUND true")
    out = _shizuku(cmd) or ""
    if C.want_json():
        C.emit({"tetiklendi": False, "yol": "run_command", "out": out.strip()[:200],
                "yap": "Termux'ta: bash /sdcard/minis-termux-kur.sh"})
    else:
        print(C.c("dinleyici yok", "yellow") + " (8022 kapalı)")
        if "Requires permission" in out or "Error" in out:
            print("RUN_COMMAND yolu:", out.strip()[:160])
        print("Çözüm (bir kez): Termux'ta → bash /sdcard/minis-termux-kur.sh")
    return 1


def cmd_ayarlar(args: list[str]) -> int:
    """Android + Termux ince ayarlar envanteri; `--uygula` güvenli olanları uygular."""
    uygula = "--uygula" in args
    res = {"uygulandi": [], "onerilen": []}

    def wl(pkg: str):
        return _wl_has(pkg)

    hedefler = ["com.termux", "com.termux.api", "com.termux.boot", "com.minispro.app"]
    if uygula:
        for p in hedefler:
            if not wl(p) and _wl_add(p):
                res["uygulandi"].append("deviceidle-whitelist:" + p)
            o = _shizuku("cmd appops set %s RUN_IN_BACKGROUND allow" % p) or ""
            if "Error" not in o and o.strip() == "":
                res["uygulandi"].append("appops:RUN_IN_BACKGROUND=allow:" + p)

    tablo = {
        "pil_muafiyeti": {p: wl(p) for p in hedefler},
        "termux_paket_sayisi": int((_shizuku("pm list packages | grep -c termux") or "0").strip() or 0),
        "animasyon_olcekleri": {
            "animator": (_shizuku("settings get global animator_duration_scale") or "").strip(),
            "window": (_shizuku("settings get global window_animation_scale") or "").strip(),
            "transition": (_shizuku("settings get global transition_animation_scale") or "").strip(),
        },
        "termux_boot_kurulu": bool(_shizuku("dumpsys package com.termux.boot | grep -c 'enabled=0'") not in (None, "", "0")),
    }
    res["durum"] = tablo
    res["onerilen"] = [
        "Termux: ~/.termux/termux.properties → allow-external-apps=true, extra-keys, bell-character, use-black-ui",
        "Termux: ~/.termux/boot/minis-sshd.sh → socat TCP-LISTEN:8022 EXEC sshd -i (olay tabanlı, zamanlayıcı yok)",
        "Termux: pkg install openssh socat inotify-tools termux-services",
        "Android: pil muafiyeti (deviceidle whitelist) — com.termux + com.minispro.app",
        "Android: appops RUN_IN_BACKGROUND=allow (Termux, Minis)",
    ]
    if C.want_json():
        C.emit(res)
        return 0
    print(C.c("Android + Termux ince ayarlar", "bold"))
    for k, v in tablo.items():
        print("  %-22s %s" % (k, v))
    if uygula:
        print("\nuygulanan:", res["uygulandi"] or "(değişiklik yok)")
    else:
        print("\nuygulamak için: minis-termux ayarlar --uygula")
    return 0



def cmd_baglanti(args: list[str]) -> int:
    """Bağlantı tanı: port · ssh el sıkışma · anahtar parmak izi."""
    cfg = _cfg()
    port_ok = _port_open(cfg["port"], cfg["host"])
    rc, out, err = (0, "", "") if not port_ok else _ssh(
        cfg["host"], cfg["port"], cfg["user"], cfg["key"], "echo ok", timeout=30)
    fp = ""
    if KEY.with_suffix(".pub").is_file():
        rc2, o2, _ = C.run(["ssh-keygen", "-lf", str(KEY.with_suffix(".pub"))], timeout=30)
        fp = (o2 or "").strip()
    res = {"host": cfg["host"], "port": cfg["port"], "user": cfg["user"],
           "port_acik": port_ok, "ssh_ok": rc == 0 and "ok" in (out or ""),
           "anahtar": fp, "hata": (err or "").strip()[:200]}
    if C.want_json():
        C.emit(res)
        return 0 if res["ssh_ok"] else 1
    print("host: %s:%s  user: %s" % (cfg["host"], cfg["port"], cfg["user"]))
    print("port açık: %s · ssh: %s" % (port_ok, res["ssh_ok"]))
    print("anahtar  : %s" % (fp or "(yok)"))
    if res["hata"]:
        print("hata     :%s" % res["hata"])
    return 0 if res["ssh_ok"] else 1


def cmd_rapor(args: list[str]) -> int:
    """Termux köprüsü sağlık raporu (JSON + Markdown) — kalıcı klasöre yazar."""
    import datetime, subprocess as _sp
    cfg = _cfg()
    port = _port_open(cfg["port"], cfg["host"])
    ssh_ok = False
    uname = ""
    if port:
        rc, o, _ = _ssh(cfg["host"], cfg["port"], cfg["user"], cfg["key"], "uname -a", timeout=30)
        ssh_ok = rc == 0
        uname = (o or "").strip()
    data = {
        "ts": datetime.datetime.now().isoformat(timespec="seconds"),
        "termux_kurulu": _termux_installed(),
        "port_acik": port,
        "ssh_ok": ssh_ok,
        "uname": uname,
        "pil_muafiyeti": _wl_has("com.termux"),
        "run_command_izni": _perm_granted("com.minispro.app", "com.termux.permission.RUN_COMMAND"),
        "anahtar_var": KEY.is_file(),
        "betik_sdcard": SDCARD_BOOTSTRAP.is_file(),
    }
    rapdir = Path("/var/minis/shared/termux/rapor")
    rapdir.mkdir(parents=True, exist_ok=True)
    ts = datetime.datetime.now().strftime("%Y-%m-%d-%H%M")
    (rapdir / (ts + ".json")).write_text(json.dumps(data, ensure_ascii=False, indent=2))
    md = "\n".join(["# Termux köprüsü raporu — %s" % data["ts"], "",
                     "| ölçüm | değer |", "|---|---|"] +
                    ["| %s | %s |" % (k, v) for k, v in data.items() if k != "ts"])
    (rapdir / (ts + ".md")).write_text(md)
    if C.want_json():
        C.emit(data)
    else:
        print(md)
        print("\nyazdı: %s/%s.{json,md}" % (rapdir, ts))
    C.audit("termux", "rapor", "ssh_ok=%s" % ssh_ok)
    return 0


COMMANDS = {
    "durum": cmd_durum,
    "yol-haritasi": cmd_yol_haritasi,
    "betik": cmd_betik,
    "bagla": cmd_bagla,
    "sh": cmd_sh,
    "kabuk": cmd_kabuk,
    "kopyala": cmd_kopyala,
    "getir": cmd_getir,
    "yetki": cmd_yetki,
    "unut": cmd_unut,
    "izin": cmd_izin,
    "otomatik": cmd_otomatik,
    "tetik": cmd_tetik,
    "ayarlar": cmd_ayarlar,
    "baglanti": cmd_baglanti,
    "rapor": cmd_rapor,
}


def cmd_termux(args: list[str]) -> int:
    """Termux köprüsü: durum · yol-haritasi · betik · bagla · sh · kabuk · kopyala · getir · yetki."""
    if not args or args[0] in ("-h", "--help"):
        print(cmd_termux.__doc__)
        print("\nkomutlar: " + ", ".join(COMMANDS))
        return 0
    fn = COMMANDS.get(args[0])
    if fn is None:
        print("bilinmeyen komut: %s" % args[0])
        print("komutlar: " + ", ".join(COMMANDS))
        return 2
    return int(fn(args[1:]) or 0)
