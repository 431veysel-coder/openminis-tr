"""minis_tools — `minis-<tool>` komutlarının tek giriş noktası.

Kullanım: python3 -m minis_tools.cli <tool> [args...]
"""
from __future__ import annotations

import os
import sys

from . import core as C
from . import workspace as W
from . import roles as R
from . import security as S
from . import apps as A
from . import live as LV
from . import privilege as PR
from . import termux as TX

TOOLS = {
    # Bölüm 3 — sandbox ortamı
    "snapshot": ("minis-snapshot", W.cmd_snapshot),
    "lock": ("minis-lock", W.cmd_lock),
    "fs-policy": ("minis-fs-policy", W.cmd_fs_policy),
    "netprofile": ("minis-netprofile", W.cmd_firewall_ws),
    "enclave": ("minis-enclave", W.cmd_enclave),
    "apt-cache": ("minis-apt-cache", W.cmd_apt_cache),
    "health": ("minis-health", W.cmd_health),
    "ws": ("minis-ws", W.cmd_ws),
    # Bölüm 7 — rol ekosistemi
    "role-market": ("minis-role-market", R.cmd_role_market),
    "team": ("minis-team", R.cmd_team),
    "role": ("minis-role", R.cmd_role),
    "collab": ("minis-collab", R.cmd_collab),
    "chain": ("minis-chain", R.cmd_chain),
    # Bölüm 8 — güvenlik ve uygulama araçları
    "root": ("minis-root", S.cmd_root),
    "audit": ("minis-audit", S.cmd_audit_panel),
    "permissions": ("minis-permissions", S.cmd_permissions),
    "security": ("minis-security", S.cmd_security),
    "cve": ("minis-cve", S.cmd_cve),
    "privacy": ("minis-privacy", S.cmd_privacy),
    "parental": ("minis-parental", S.cmd_parental),
    "org-policy": ("minis-org-policy", S.cmd_org_policy),
    # Uygulama araçları
    "skillify": ("minis-skillify", A.cmd_skillify),
    "screen-rec": ("minis-screen-rec", A.cmd_screen_rec),
    "screens": ("minis-screens", A.cmd_screens),
    "role-league": ("minis-role-league", A.cmd_role_league),
    "vpn": ("minis-vpn", A.cmd_vpn),
    "netmon": ("minis-netmon", A.cmd_netmon),
    "profile-auto": ("minis-profile-auto", A.cmd_profile_auto),
    "macro": ("minis-macro", A.cmd_macro),
    "flow": ("minis-flow", A.cmd_flow),
    "template": ("minis-template", A.cmd_template),
    "sensors": ("minis-sensors", A.cmd_sensors),
    "browser-bridge": ("minis-browser-bridge", A.cmd_browser_bridge),
    "backup": ("minis-backup", A.cmd_backup),
    "a11y-audit": ("minis-a11y-audit", A.cmd_a11y_audit),
    "live-screen": ("minis-live-screen", LV.cmd_live_screen),
    # Bölüm 9 — yetki otomasyonu (Device Owner + Termux:API yedekli)
    "privilege": ("minis-privilege", PR.cmd_privilege),
    # Bölüm 10 — Termux köprüsü (ayrı uygulama/uid; sshd 8022 üzerinden)
    "termux": ("minis-termux", TX.cmd_termux),
}

VERSION = "1.0.0"


def _overview() -> int:
    if C.want_json():
        C.emit({"version": VERSION, "tools": {k: v[0] for k, v in TOOLS.items()}})
        return 0
    print(C.c(f"minis-tools {VERSION}", "bold") + " — Minis X Ultra araç seti")
    print(C.L("usage: minis-<tool> [args]   ·   minis-tools <tool> [args]   ·   minis-tools --list",
              "kullanım: minis-<araç> [argüman]   ·   minis-tools <araç> [argüman]   ·   minis-tools --list"))
    for k, (name, fn) in sorted(TOOLS.items()):
        doc = (fn.__doc__ or "").strip().splitlines()[0] if fn.__doc__ else ""
        print(f"  {C.c(name, 'bold'):<24} {C.truncate(doc, 80)}")
    print(C.L("Every tool has --help; --json switches to machine-readable output.", "Her aracın --help'i var; --json makine okunur çıktı verir."))
    return 0


def main(argv: list[str] | None = None) -> int:
    argv = list(sys.argv[1:] if argv is None else argv)
    C.set_lang(os.environ.get("MINIS_LANG"))
    if "--json" in argv:
        os.environ["MINIS_JSON"] = "1"
        argv = [a for a in argv if a != "--json"]
    if not argv or argv[0] in ("-h", "--help", "--list", "list"):
        return _overview()
    if argv[0] in ("--version", "-V", "version"):
        print(f"minis-tools {VERSION}")
        return 0
    tool = argv[0]
    fn = TOOLS.get(tool)
    if fn is None:
        sys.stderr.write(C.L(f"minis-tools: unknown tool '{tool}' (see `minis-tools --list`)",
                             f"minis-tools: bilinmeyen araç '{tool}' (`minis-tools --list`)") + "\n")
        return 2
    try:
        return int(fn[1](argv[1:]) or 0)
    except BrokenPipeError:
        return 0
    except KeyboardInterrupt:
        return 130
    except SystemExit as e:
        if isinstance(e.code, str) and e.code:
            sys.stderr.write(e.code + "\n")
            return 1
        return int(e.code or 0) if isinstance(e.code, int) else 1
    except Exception as e:  # noqa: BLE001
        import traceback
        if os.environ.get("MINIS_DEBUG"):
            traceback.print_exc()
        sys.stderr.write(C.L(f"{fn[0]}: internal error: {type(e).__name__}: {e}",
                             f"{fn[0]}: iç hata: {type(e).__name__}: {e}") + "\n")
        return 1


if __name__ == "__main__":
    sys.exit(main())
