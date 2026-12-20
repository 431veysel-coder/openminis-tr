"""minis-live-screen — canlı ekran akış durumu, ayarları ve telemetrisi (Bölüm 5).

Host tarafındaki `LiveScreenMetrics` / `LiveScreenConfig` verilerini `/run/minis-host-status.json`
içinden okur; ayar değişikliklerini `/var/minis/config/live-screen-request.json` istek dosyasına
yazar (uygulama bir sonraki `HostStatusPublisher.writeOnce` turunda uygular ve dosyayı siler).
"""
from __future__ import annotations

import json
import os
import sys
import time
from pathlib import Path

from . import core as C

PROFILES = {
    "battery": {"fps": 15, "max_size": 720, "bitrate_mbps": 4, "codec": "h264", "fallback_auto": True},
    "balanced": {"fps": 30, "max_size": 1280, "bitrate_mbps": 8, "codec": "h264", "fallback_auto": True},
    "quality": {"fps": 60, "max_size": 1600, "bitrate_mbps": 12, "codec": "h264", "fallback_auto": True},
}
CODECS = ("h264", "h265", "av1")


def host_status() -> dict:
    d = C.read_json(Path("/run/minis-host-status.json"), None)
    return d if isinstance(d, dict) else {}


def request_path() -> Path:
    return C.root() / "config" / "live-screen-request.json"


def metrics_dir() -> Path:
    # Uygulama audit günlükleri rootfs içinde app files dir'de; sandbox'tan görünmüyorsa
    # /var/minis/audit/live-screen-*.log aynasına bakılır.
    return C.root() / "audit"


def _read_audit(lines: int = 20) -> list[dict]:
    rows = []
    files = sorted(metrics_dir().glob("live-screen-*.log"))
    for p in files:
        for line in p.read_text(encoding="utf-8", errors="replace").splitlines()[-lines:]:
            obj = C.parse_json_safe(line)
            if isinstance(obj, dict):
                rows.append(obj)
    return rows[-lines:]


def cmd_live_screen(args: list[str]) -> int:
    sub = args[0] if args else "status"
    if sub in ("-h", "--help", "help"):
        print(C.L(
            "minis-live-screen — live_screen stream status, config requests and telemetry (Bölüm 5)\n\n"
            "  minis-live-screen status [--json]         (stream.fps, latency_ms, codec, fallback, drops, config)\n"
            "  minis-live-screen config                  (show the effective config)\n"
            "  minis-live-screen profile <battery|balanced|quality>\n"
            "  minis-live-screen set [--fps 30|60] [--max-size 720|1080|1280|1600] [--bitrate 4|8|12]\n"
            "                         [--codec h264|h265|av1] [--fallback-auto on|off]\n"
            "  minis-live-screen audit [-n 20]           (live-screen session log lines)\n"
            "  minis-live-screen check                   (thresholds: fps<20 → fallback, battery<20 → battery profile)\n"
            "Settings are sent via /var/minis/config/live-screen-request.json; the app applies them on its next\n"
            "status publish (LiveScreenConfig.updateFrom) and deletes the request file.\n",
            "minis-live-screen — live_screen akış durumu, ayar istekleri ve telemetri (Bölüm 5)\n\n"
            "  minis-live-screen status [--json]         (stream.fps, latency_ms, codec, fallback, drops, config)\n"
            "  minis-live-screen config                  (etkin ayarları göster)\n"
            "  minis-live-screen profile <battery|balanced|quality>\n"
            "  minis-live-screen set [--fps 30|60] [--max-size 720|1080|1280|1600] [--bitrate 4|8|12]\n"
            "                         [--codec h264|h265|av1] [--fallback-auto on|off]\n"
            "  minis-live-screen audit [-n 20]           (canlı ekran oturum günlüğü satırları)\n"
            "  minis-live-screen check                   (eşikler: fps<20 → fallback, pil<20 → battery profili)\n"
            "Ayarlar /var/minis/config/live-screen-request.json istek dosyasıyla gönderilir; uygulama bir sonraki\n"
            "durum yayınında uygular (LiveScreenConfig.updateFrom) ve istek dosyasını siler.\n"))
        return 0
    st = host_status()
    stream = st.get("stream") if isinstance(st.get("stream"), dict) else {}
    live = st.get("live_screen") if isinstance(st.get("live_screen"), dict) else {}
    cfg = st.get("live_screen_config") if isinstance(st.get("live_screen_config"), dict) else {}
    if sub == "status":
        payload = {"stream": stream, "live_screen": live, "config": cfg,
                   "host_status_age_s": max(0, int((time.time() * 1000 - float(st.get("timestamp_ms", 0))) / 1000)) if st else None}
        human = (C.L("live_screen ", "live_screen ") + f"active={live.get('active')} · fps={stream.get('fps', 0)} · "
                 f"latency={stream.get('latency_ms', 0)}ms · codec={stream.get('codec', '-')} · "
                 f"fallback={'yes' if stream.get('fallback_active') else 'no'} · drops={stream.get('frame_drops', 0)} · "
                 f"profile={cfg.get('profile', '-')}")
        if not st:
            human = C.L("host status unavailable (/run/minis-host-status.json missing)", "host durumu yok (/run/minis-host-status.json yok)")
        C.emit(payload, human)
        return 0
    if sub == "config":
        C.emit({"config": cfg}, C.json.dumps(cfg, ensure_ascii=False, indent=2) if cfg else C.L("no config published yet", "henüz ayar yayımlanmadı"))
        return 0
    if sub == "set" or sub == "profile":
        req: dict = {}
        if sub == "profile":
            name = args[1].lower() if len(args) > 1 else ""
            if name not in PROFILES:
                print(C.L(f"profile must be one of: {', '.join(PROFILES)}", f"profil şunlardan biri olmalı: {', '.join(PROFILES)}"))
                return 2
            req.update({"profile": name, **PROFILES[name]})
        else:
            rest = args[1:]
            fps = C.safe_int(C.pop_opt(rest, "--fps"), None)
            ms = C.safe_int(C.pop_opt(rest, "--max-size"), None)
            br = C.safe_int(C.pop_opt(rest, "--bitrate"), None)
            codec = C.pop_opt(rest, "--codec")
            fb = C.pop_opt(rest, "--fallback-auto")
            if fps is not None:
                if fps not in (15, 30, 60):
                    print(C.L("fps must be 15, 30 or 60", "fps 15, 30 ya da 60 olmalı"))
                    return 2
                req["fps"] = fps
            if ms is not None:
                if ms not in (720, 1080, 1280, 1600):
                    print(C.L("max-size must be 720, 1080, 1280 or 1600", "max-size 720, 1080, 1280 ya da 1600 olmalı"))
                    return 2
                req["max_size"] = ms
            if br is not None:
                if br not in (4, 8, 12):
                    print(C.L("bitrate must be 4, 8 or 12 (Mbps)", "bitrate 4, 8 ya da 12 (Mbps) olmalı"))
                    return 2
                req["bitrate_mbps"] = br
            if codec is not None:
                if codec not in CODECS:
                    print(C.L(f"codec must be one of: {', '.join(CODECS)}", f"codec şunlardan biri olmalı: {', '.join(CODECS)}"))
                    return 2
                req["codec"] = codec
            if fb is not None:
                req["fallback_auto"] = fb.lower() in ("1", "on", "true", "yes", "evet")
            if not req:
                print(C.L("nothing to set", "ayarlanacak bir şey yok"))
                return 2
        p = request_path()
        p.parent.mkdir(parents=True, exist_ok=True)
        C.write_json(p, req, 0o644)
        C.audit("live-screen", "config-request", C.json.dumps(req, ensure_ascii=False))
        C.emit({"request": req, "path": str(p)},
               C.L(f"live-screen config request queued: {C.json.dumps(req, ensure_ascii=False)} → applied on next host publish",
                   f"canlı ekran ayar isteği kuyruğa alındı: {C.json.dumps(req, ensure_ascii=False)} → sonraki host yayınında uygulanır"))
        return 0
    if sub == "audit":
        n = C.safe_int(C.pop_opt(args, "-n", "--lines"), 20) or 20
        rows = _read_audit(n)
        C.emit({"rows": rows},
               "\n".join(f"  {r.get('action', ''):<16} {C.truncate(str(r.get('detail', '')), 80)}" for r in rows) or C.L("no live-screen audit rows yet (they live in app files/audit; use `live_screen action=config` to record)",
                                                                                                        "henüz canlı ekran denetim satırı yok (uygulama files/audit içinde; kayıt için `live_screen action=config`)"))
        return 0
    if sub == "check":
        fps = float(stream.get("fps") or 0)
        bat = st.get("battery_percent")
        temp = st.get("temperature_celsius")
        issues = []
        if stream and fps and fps < 20:
            issues.append({"kind": "fps", "value": fps, "advice": C.L("fps < 20 → fallback should activate; lower resolution or bitrate (`minis-live-screen profile battery`)",
                                                                     "fps < 20 → fallback etkinleşmeli; çözünürlük/bit hızını düşür (`minis-live-screen profile battery`)")})
        if isinstance(bat, (int, float)) and bat < 20:
            issues.append({"kind": "battery", "value": bat, "advice": C.L("battery < 20% → max-fps 15 (`minis-live-screen profile battery`)",
                                                                          "pil < %20 → max-fps 15 (`minis-live-screen profile battery`)")})
        if isinstance(temp, (int, float)) and temp > 40:
            issues.append({"kind": "temperature", "value": temp, "advice": C.L("temperature > 40°C → max-fps 15", "sıcaklık > 40°C → max-fps 15")})
        C.emit({"issues": issues, "ok": not issues},
               "\n".join("  ⚠ " + i["advice"] for i in issues) or C.L("live-screen thresholds OK", "canlı ekran eşikleri uygun"))
        return 1 if issues else 0
    print(C.L(f"unknown live-screen subcommand: {sub}", f"bilinmeyen live-screen alt komutu: {sub}"))
    return 2
