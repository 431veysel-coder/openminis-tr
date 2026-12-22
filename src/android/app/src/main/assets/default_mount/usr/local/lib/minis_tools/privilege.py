"""minis-privilege — kablosuz ADB / Device Owner / Termux:API yedekli yetki otomasyonu.

Tasarım kuralları:
  * Hiçbir kullanıcı verisini silmez. `owner` yalnızca `dpm set-device-owner` çağırır;
    cihaz silme / wipe komutu yoktur.
  * Yıkıcı/yetki yükselten işlemler (Device Owner ataması) açık onay ister:
    `minis-privilege owner --confirm` yazılmadan çalışmaz; önce ne olacağını yazar.
  * Varsayılan backend Device Owner'dır; hata olursa otomatik Termux:API'ye düşer
    (`fallback_backend`). Otomasyon `minis-privilege toggle on|off` ile açılıp kapanır.
  * Kablosuz hata ayıklama eşleştirme kodu, Erişilebilirlik ekran dökümünden okunur
    (Ayarlar → Kablosuz hata ayıklama ekranı açıkken) ve /var/minis/config/privilege.json'a yazılır.
"""
from __future__ import annotations

import json
import re
import time
from pathlib import Path

from . import core as C

STATE_NAME = "privilege.json"

# İstenen runtime izinleri (manifestte tanımlı olanlar). Sıra: en çok işe yarayanlar başta.
DEFAULT_PERMISSIONS = [
    "android.permission.RECEIVE_SMS",
    "android.permission.READ_CALL_LOG",
    "android.permission.WRITE_CALL_LOG",
    "android.permission.PROCESS_OUTGOING_CALLS",
    "android.permission.READ_MEDIA_VIDEO",
    "android.permission.READ_MEDIA_AUDIO",
    "android.permission.ACCESS_BACKGROUND_LOCATION",
    "android.permission.ACTIVITY_RECOGNITION",
    "android.permission.BODY_SENSORS",
    "android.permission.READ_PHONE_STATE",
    "android.permission.NEARBY_WIFI_DEVICES",
    "android.permission.VIBRATE",
    "android.permission.POST_NOTIFICATIONS",
    "android.permission.ACCESS_FINE_LOCATION",
    "android.permission.ACCESS_COARSE_LOCATION",
    "android.permission.CAMERA",
    "android.permission.RECORD_AUDIO",
]

PKG = "com.minispro.app"
OWNER_COMPONENT = f"{PKG}/com.openminis.app.admin.MinisDeviceAdminReceiver"


def state_file() -> Path:
    return C.root() / "config" / STATE_NAME


def load_state() -> dict:
    d = C.read_json(state_file(), None)
    if not isinstance(d, dict):
        d = {}
    d.setdefault("automation_enabled", True)
    d.setdefault("preferred_backend", "device_owner")
    d.setdefault("fallback_backend", "termux_api")
    d.setdefault("permissions", list(DEFAULT_PERMISSIONS))
    d.setdefault("applied", {})
    d.setdefault("wireless", {})
    return d


def save_state(d: dict) -> None:
    C.write_json(state_file(), d, 0o600)


# ---------------------------------------------------------------- backend prob

def _shizuku_exec(cmd: str, timeout: float = 20):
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


def probe() -> dict:
    """Hangi yetki katmanları şu an erişilebilir?"""
    res = {"device_owner": False, "shizuku": False, "termux_api": False, "accessibility": False, "su": False}
    out = _shizuku_exec("id")
    if out and "uid=2000" in out:
        res["shizuku"] = True
    dp = _shizuku_exec("dumpsys device_policy | grep -iE 'Device Owner|\"deviceOwner\"' | head -3")
    if dp and PKG in dp:
        res["device_owner"] = True
    if C.which("termux-api"):
        res["termux_api"] = True
    else:
        pk = _shizuku_exec("pm list packages 2>/dev/null | grep -c com.termux.api")
        if pk and pk.strip() not in ("", "0"):
            res["termux_api"] = True
    a11y = C.which("android-a11y-cli")
    if a11y:
        rc, out, _ = C.run([a11y, "service", "ping"], timeout=10)
        res["accessibility"] = (rc == 0) or ("running" in (out or "").lower())
    su = C.which("android-su")
    if su:
        rc, out, _ = C.run([su, "-c", "id"], timeout=10)
        res["su"] = rc == 0 and "uid=" in (out or "")
    return res


# ---------------------------------------------------------------- komutlar

def cmd_privilege(args: list[str]) -> int:
    sub = args[0] if args else "status"

    if sub in ("-h", "--help", "help"):
        print(C.L(
            "minis-privilege — privilege automation: Device Owner (default) + Termux:API fallback\n\n"
            "  minis-privilege status                 which backends are reachable\n"
            "  minis-privilege toggle on|off          enable/disable the automation (interactive switch)\n"
            "  minis-privilege prefer device_owner|termux_api\n"
            "  minis-privilege grant [--dry-run]      grant the runtime permissions via the active backend\n"
            "  minis-privilege owner [--confirm]      DEVICE OWNER assignment via shell (dpm set-device-owner).\n"
            "                                         Prints exactly what will happen first; does NOT wipe data.\n"
            "                                         Without --confirm it only explains and exits.\n"
            "  minis-privilege wireless read          read the wireless-debugging pairing code from the\n"
            "                                         open Settings screen (accessibility dump) and save it\n"
            "  minis-privilege wireless show          show the saved pairing code/port\n"
            "  minis-privilege boot                   re-apply saved grants (used after reboot)\n"
            "State: /var/minis/config/privilege.json\n",
            "minis-privilege — yetki otomasyonu: Device Owner (varsayılan) + Termux:API yedekli\n\n"
            "  minis-privilege status                 hangi backend'ler erişilebilir\n"
            "  minis-privilege toggle on|off          otomasyonu aç/kapat (etkileşimli anahtar)\n"
            "  minis-privilege prefer device_owner|termux_api\n"
            "  minis-privilege grant [--dry-run]      runtime izinlerini aktif backend ile ver\n"
            "  minis-privilege owner [--confirm]      shell ile DEVICE OWNER ataması (dpm set-device-owner).\n"
            "                                         Önce ne olacağını yazar; veri SİLMEZ.\n"
            "                                         --confirm yoksa sadece açıklar ve çıkar.\n"
            "  minis-privilege wireless read          açık Ayarlar ekranından kablosuz hata ayıklama\n"
            "                                         eşleştirme kodunu okur ve kaydeder\n"
            "  minis-privilege wireless show          kayıtlı kodu/portu gösterir\n"
            "  minis-privilege boot                   kayıtlı grant'ları yeniden uygular (yeniden başlatma sonrası)\n"
            "Durum: /var/minis/config/privilege.json\n"))
        return 0

    if sub == "status":
        st = load_state()
        pb = probe()
        active = _active_backend(st, pb)
        obj = {"state": st, "probe": pb, "active_backend": active}
        C.emit(obj, _status_text(st, pb, active))
        return 0

    if sub == "toggle":
        val = args[1].lower() if len(args) > 1 else ""
        if val not in ("on", "off"):
            print(C.L("usage: minis-privilege toggle on|off", "kullanım: minis-privilege toggle on|off"))
            return 2
        st = load_state()
        st["automation_enabled"] = (val == "on")
        save_state(st)
        C.audit("privilege", "toggle", f"automation_enabled={st['automation_enabled']}")
        C.emit({"automation_enabled": st["automation_enabled"]},
               C.L(f"privilege automation {'ON' if st['automation_enabled'] else 'OFF'}",
                   f"yetki otomasyonu {'AÇIK' if st['automation_enabled'] else 'KAPALI'}"))
        return 0

    if sub == "prefer":
        val = args[1] if len(args) > 1 else ""
        if val not in ("device_owner", "termux_api"):
            print(C.L("usage: minis-privilege prefer device_owner|termux_api",
                      "kullanım: minis-privilege prefer device_owner|termux_api"))
            return 2
        st = load_state()
        st["preferred_backend"] = val
        save_state(st)
        C.emit({"preferred_backend": val}, C.L(f"preferred backend → {val}", f"tercih edilen backend → {val}"))
        return 0

    if sub == "grant":
        return _grant(args[1:])

    if sub == "owner":
        return _owner(args[1:])

    if sub == "wireless":
        return _wireless(args[1:])

    if sub == "boot":
        st = load_state()
        if not st.get("automation_enabled", True):
            C.emit({"skipped": "automation_disabled"}, C.L("automation is OFF — nothing to do",
                                                           "otomasyon KAPALI — yapılacak bir şey yok"))
            return 0
        return _grant([])

    print(C.L(f"unknown subcommand: {sub}", f"bilinmeyen alt komut: {sub}"))
    return 2


def _active_backend(st: dict, pb: dict) -> str:
    pref = st.get("preferred_backend", "device_owner")
    fb = st.get("fallback_backend", "termux_api")
    if pref == "device_owner" and pb.get("device_owner"):
        return "device_owner"
    if pb.get("shizuku"):
        return "shizuku"
    if fb == "termux_api" and pb.get("termux_api"):
        return "termux_api"
    return "none"


def _status_text(st: dict, pb: dict, active: str) -> str:
    lines = [C.c("minis-privilege status", "bold")]
    lines.append(f"  automation     : {'ON' if st.get('automation_enabled') else 'OFF'}")
    lines.append(f"  preferred      : {st.get('preferred_backend')}  (fallback {st.get('fallback_backend')})")
    lines.append(f"  active backend : {active}")
    lines.append("  probe          : " + ", ".join(f"{k}={'✓' if v else '✗'}" for k, v in pb.items()))
    applied = st.get("applied") or {}
    ok = [p for p, v in applied.items() if v == "ok"]
    lines.append(f"  granted        : {len(ok)}/{len(st.get('permissions', []))}")
    w = st.get("wireless") or {}
    if w.get("pairing_code"):
        lines.append(f"  wireless code  : {w.get('pairing_code')}  port={w.get('port', '?')}")
    return "\n".join(lines)


def _grant(args: list[str]) -> int:
    st = load_state()
    dry = C.pop_flag(args, "--dry-run", "-n")
    pb = probe()
    active = _active_backend(st, pb)
    if not st.get("automation_enabled", True):
        C.emit({"skipped": "automation_disabled"}, C.L("automation is OFF (toggle on to enable)",
                                                       "otomasyon KAPALI (açmak için toggle on)"))
        return 0
    if active == "none":
        C.emit({"error": "no_backend"}, C.L("no privilege backend reachable (shizuku/device owner/termux-api)",
                                            "erişilebilir yetki backend'i yok (shizuku/device owner/termux-api)"))
        return 1
    results = {}
    for perm in st.get("permissions", []):
        if dry:
            results[perm] = "dry-run"
            continue
        out = _shizuku_exec(f"pm grant {PKG} {perm} 2>&1 || appops set {PKG} {perm.split('.')[-1]} allow 2>&1")
        ok = out is not None and "Exception" not in out and "Error" not in out
        results[perm] = "ok" if ok else "failed"
    st["applied"] = results
    st["last_run"] = int(time.time())
    save_state(st)
    C.audit("privilege", "grant", f"backend={active} dry={dry} ok={sum(1 for v in results.values() if v == 'ok')}")
    C.emit({"backend": active, "dry_run": dry, "results": results},
           C.L(f"grant via {active}: {sum(1 for v in results.values() if v == 'ok')}/{len(results)} ok",
               f"{active} ile grant: {sum(1 for v in results.values() if v == 'ok')}/{len(results)} tamam"))
    return 0


def _owner(args: list[str]) -> int:
    confirm = C.pop_flag(args, "--confirm", "--yes")
    st = load_state()
    pb = probe()
    if pb.get("device_owner"):
        C.emit({"already": True}, C.L("this app is already Device Owner", "bu uygulama zaten Device Owner"))
        return 0

    warning = C.L(
        "DEVICE OWNER ASSIGNMENT — read before confirming:\n"
        f"  • command: dpm set-device-owner {OWNER_COMPONENT}  (run through the shell backend, uid 2000)\n"
        "  • it does NOT wipe or delete any data. No factory reset, no account removal.\n"
        "  • it requires that no other device owner exists and the device has no accounts set up\n"
        "    (Android may refuse with 'Not allowed to set the device owner' — nothing changes then).\n"
        "  • afterwards the app can apply device-wide policies (lock, camera off, password rules).\n"
        "  • remove it any time with: dpm remove-active-admin (same shell backend).\n"
        "  • this tool never runs wipeData().",
        "DEVICE OWNER ATAMASI — onaylamadan önce okuyun:\n"
        f"  • komut: dpm set-device-owner {OWNER_COMPONENT}  (shell backend, uid 2000)\n"
        "  • hiçbir veriyi SİLMEZ. Fabrika ayarlarına sıfırlama, hesap kaldırma yok.\n"
        "  • başka bir device owner olmaması ve cihazda hesap bulunmaması gerekir\n"
        "    (Android 'Not allowed to set the device owner' derse hiçbir şey değişmez).\n"
        "  • sonrasında uygulama cihaz geneli politikalar uygulayabilir (kilit, kamera kapatma, şifre).\n"
        "  • her zaman geri alınabilir: dpm remove-active-admin (aynı shell backend).\n"
        "  • bu araç wipeData() çağırmaz.")
    print(warning)
    if not confirm:
        C.emit({"confirmed": False, "would_run": f"dpm set-device-owner {OWNER_COMPONENT}"},
               C.L("not confirmed — nothing was executed. Re-run with --confirm to assign Device Owner.",
                   "onaylanmadı — hiçbir şey çalıştırılmadı. Atamak için --confirm ile tekrar çalıştırın."))
        return 0

    if not pb.get("shizuku"):
        C.emit({"error": "no_shell_backend"},
               C.L("no shell backend (shizuku) available — cannot run dpm. Enable wireless debugging + Shizuku first.",
                   "shell backend (shizuku) yok — dpm çalıştırılamaz. Önce kablosuz hata ayıklama + Shizuku'yu açın."))
        return 1

    out = _shizuku_exec(f"dpm set-device-owner {OWNER_COMPONENT}")
    ok = out is not None and "Success" in (out or "")
    C.audit("privilege", "owner", f"ok={ok} out={(out or '')[:120]}")
    st["device_owner_at"] = int(time.time()) if ok else st.get("device_owner_at")
    save_state(st)
    C.emit({"ok": ok, "output": (out or "").strip()[:400]},
           C.L("Device Owner assigned" if ok else f"Device Owner assignment failed: {(out or '').strip()[:200]}",
               "Device Owner atandı" if ok else f"Device Owner atanamadı: {(out or '').strip()[:200]}"))
    return 0 if ok else 1


def _wireless(args: list[str]) -> int:
    sub = args[0] if args else "show"
    st = load_state()
    if sub == "show":
        w = st.get("wireless") or {}
        C.emit(w or {"empty": True}, json.dumps(w, ensure_ascii=False) if w else
               C.L("no wireless pairing code saved", "kayıtlı kablosuz eşleştirme kodu yok"))
        return 0
    if sub == "read":
        exe = C.which("android-a11y-cli")
        if not exe:
            C.emit({"error": "no_a11y"}, C.L("android-a11y-cli not found", "android-a11y-cli bulunamadı"))
            return 1
        rc, out, err = C.run([exe, "extract", "text"], timeout=25)
        txt = (out or "") + "\n" + (err or "")
        code = re.search(r"\b(\d{6})\b", txt)
        port = re.search(r"(\d{4,5})\s*(?:port|bağlantı noktası)", txt, re.I) or re.search(r":(\d{4,5})\b", txt)
        if not code:
            C.emit({"found": False, "note": "no 6-digit pairing code on the current screen"},
                   C.L("pairing code not visible — open Settings → Wireless debugging first",
                       "eşleştirme kodu görünmüyor — önce Ayarlar → Kablosuz hata ayıklama ekranını açın"))
            return 1
        pair = {"pairing_code": code.group(1), "port": port.group(1) if port else None,
                "read_at": int(time.time())}
        st["wireless"] = pair
        save_state(st)
        C.audit("privilege", "wireless_read", f"code=****** port={pair['port']}")
        C.emit(pair, C.L(f"pairing code saved (port {pair['port']})", f"eşleştirme kodu kaydedildi (port {pair['port']})"))
        return 0
    print(C.L("usage: minis-privilege wireless read|show", "kullanım: minis-privilege wireless read|show"))
    return 2
