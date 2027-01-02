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
# minis-termux-kur.sh — Minis X Ultra <-> Termux köprüsü (guest anahtarıyla sshd).
set -u
GUEST_PUBKEY='__PUBKEY__'

echo "== 1/5 openssh"
pkg install -y openssh || { echo "pkg install başarısız — önce: pkg update"; exit 1; }

echo "== 2/5 yetkili anahtar"
mkdir -p "$HOME/.ssh"; chmod 700 "$HOME/.ssh"
touch "$HOME/.ssh/authorized_keys"; chmod 600 "$HOME/.ssh/authorized_keys"
grep -qF "$GUEST_PUBKEY" "$HOME/.ssh/authorized_keys" 2>/dev/null || echo "$GUEST_PUBKEY" >> "$HOME/.ssh/authorized_keys"
echo "  satır: $(wc -l < "$HOME/.ssh/authorized_keys")"

echo "== 3/5 sshd"
grep -q 'allow-external-apps' "$HOME/.termux/termux.properties" 2>/dev/null || {
  mkdir -p "$HOME/.termux"; printf '\nallow-external-apps = true\n' >> "$HOME/.termux/termux.properties";
}
sshd 2>/dev/null || true
sleep 1
pgrep -f sshd >/dev/null 2>&1 && echo "  sshd çalışıyor — port 8022" || echo "  sshd başlamadı; elle: sshd"

echo "== 4/5 (opsiyonel) araç zinciri"
if [ "${1:-}" = "araclar" ]; then
  pkg install -y kotlin rust clang nodejs python git proot-distro || echo "  bazı paketler kurulamadı"
fi

echo "== 5/5 açılışta otomatik (Termux:Boot)"
mkdir -p "$HOME/.termux/boot"
cat > "$HOME/.termux/boot/minis-sshd.sh" <<'BOOTEOF'
#!/data/data/com.termux/files/usr/bin/sh
termux-wake-lock
sshd 2>/dev/null
BOOTEOF
chmod +x "$HOME/.termux/boot/minis-sshd.sh"
echo "  $HOME/.termux/boot/minis-sshd.sh"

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
