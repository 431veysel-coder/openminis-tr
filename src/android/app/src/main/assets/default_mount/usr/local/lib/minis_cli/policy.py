"""minis policy — komut bazlı izin politikası, RBAC ve risk sınıflandırması."""
from __future__ import annotations

import os
import re
from pathlib import Path

from . import core as C

ROLES = ("admin", "operator", "viewer")

import json as _json

_RULES_FILE = Path(__file__).with_name("risk_rules.json")
# [cli-01-sozlesme] RBAC rol kuralları da JSON'da yaşar (risk_rules.json'ın
# kardeşi). Dosya yoksa/bozuksa aşağıdaki gömülü varsayılan devreye girer.
_RBAC_FILE = Path(__file__).with_name("rbac_rules.json")


def _load_rbac() -> dict | None:
    try:
        data = _json.loads(_RBAC_FILE.read_text(encoding="utf-8"))
        roles = data.get("roles") if isinstance(data, dict) else None
        if not isinstance(roles, dict) or not roles:
            return None
        out: dict = {}
        for role, spec in roles.items():
            if not isinstance(spec, dict):
                continue
            out[str(role)] = {"allow": list(spec.get("allow") or []),
                              "deny": list(spec.get("deny") or [])}
        return out or None
    except Exception:
        return None


def _load_default_policy() -> dict:
    """Tek veri kaynağı: risk_rules.json (T-risk-rules-single-source).

    Eski sürümlerde bu tablo policy.py içine gömülüydü; artık kurallar
    JSON'da yaşar ve Kotlin SecurityGateImpl ile ayrışma CI'da
    scripts/ci/check_risk_policy_parity.py + RiskRulesParityTest ile denetlenir.
    """
    try:
        data = _json.loads(_RULES_FILE.read_text(encoding="utf-8"))
        base = {"version": data.get("version", 1), "default": "allow",
                "deny": data.get("deny", []), "require_approval": data.get("require_approval", [])}
    except Exception:
        base = {"version": 1, "default": "allow", "deny": [], "require_approval": []}
    base["rbac"] = {
        "admin": {"allow": [".*"], "deny": []},
        "operator": {
            "allow": [".*"],
            "deny": [r"minis\s+(user|policy\s+(set|reset)|audit\s+export)",
                     r"android-shizuku-cli\s+exec", r"minis\s+fleet\s+exec"],
        },
        "viewer": {
            "allow": [r"minis\s+(help|version|status|ps|top|logs|metrics|audit\s+(list|tail|verify)|history\s+(list|search|stats)|recipe\s+(list|show)|pkg\s+list|recipe\s+run\s+.*|suggest|explain|completion|alias\s+list|secret\s+list|mcp\s+list|sessions\s+list|ci\s+status|release\s+show|drift|plan|policy\s+show)\b",
                      r"(ls|cat|echo|pwd|whoami|date|uname|df|free|uptime)\b"],
            "deny": [r".*"],
        },
    }
    # [cli-01-sozlesme] rbac_rules.json varsa gömülü tabloyu geçersiz kılar.
    override = _load_rbac()
    if override:
        base["rbac"] = override
    return base


DEFAULT_POLICY = _load_default_policy()

def policy_path() -> Path:
    return C.subdir("policy") / "policy.json"


def local_policy_path() -> Path:
    """[T-policy-local] Kullanici kendi kurallari: yerlesik kurallara EKLENIR (ezmez)."""
    return C.subdir("policy") / "policy.local.json"


def load_local_policy() -> dict:
    data = C.read_json(local_policy_path(), None)
    if not isinstance(data, dict):
        return {"deny": [], "require_approval": []}
    return {
        "deny": [r for r in (data.get("deny") or []) if isinstance(r, (dict, str))],
        "require_approval": [r for r in (data.get("require_approval") or []) if isinstance(r, (dict, str))],
    }


def save_local_policy(data: dict) -> None:
    C.write_json(local_policy_path(), data)


def load_policy() -> dict:
    p = policy_path()
    data = C.read_json(p, None)
    if not isinstance(data, dict):
        data = {k: (v.copy() if isinstance(v, (dict, list)) else v) for k, v in DEFAULT_POLICY.items()}
    for k, v in DEFAULT_POLICY.items():
        data.setdefault(k, v)
    # [T-policy-local] Yerel katman: yerlesik kurallarin ARDINA eklenir; ilk eslesme kazanir.
    local = load_local_policy()
    data["deny"] = list(data.get("deny") or []) + local["deny"]
    data["require_approval"] = list(data.get("require_approval") or []) + local["require_approval"]
    return data


def users_path() -> Path:
    return C.subdir("policy") / "users.json"


def load_users() -> dict:
    data = C.read_json(users_path(), None)
    if isinstance(data, dict) and isinstance(data.get("users"), dict):
        return data
    return {"users": {"owner": {"role": "admin", "created": C.now_ms()}}}


def session_path() -> Path:
    return C.subdir("policy") / "session.json"


def current_user() -> tuple[str, str]:
    """[T-cli-00-guvenlik] Kimlik: oturum dosyası (user use) esas; env yalnız
    MINIS_RBAC_SOURCE=env açıkça belirtilmişse okunur (otomasyon/test)."""
    name = None
    if os.environ.get("MINIS_RBAC_SOURCE") == "env" and os.environ.get("MINIS_USER"):
        name = os.environ.get("MINIS_USER")
    if not name:
        data = C.read_json(session_path(), None)
        if isinstance(data, dict) and isinstance(data.get("user"), str):
            name = data.get("user")
    name = (name or "owner").strip() or "owner"
    users = load_users()["users"]
    role = (users.get(name) or {}).get("role") or ("admin" if name == "owner" else "viewer")
    return name, role


def set_session_user(name: str) -> None:
    p = session_path()
    p.parent.mkdir(parents=True, exist_ok=True)
    C.write_json(p, {"user": name, "ts": C.now_ms()}, mode=0o600)


def tokenize(command: str) -> list[str]:
    """[T-cli-00-guvenlik] Komutu belirteçlere ayırır (tırnak/kaçış farkında).
    Bozuk tırnakta ham metne düşer — politika yine uygulanır."""
    import shlex
    try:
        return shlex.split(command, posix=True)
    except ValueError:
        return command.split()


_META = (";", "&&", "||", "|", "`", "$(", ">", "<")


def has_shell_meta(command: str) -> bool:
    """Kabuk yorumlaması içeren komut: boru, noktalı virgül, komut ikamesi…"""
    return any(m in command for m in _META)


def policy_text(command: str) -> str:
    """[T-cli-00-guvenlik] Politika metni: ham komut + normalleştirilmiş belirteçler.
    `rm -rf "/"` → belirteçler `rm`, `-rf`, `/` → `rm -rf /` olarak da taranır."""
    toks = tokenize(command)
    norm = " ".join(toks)
    if norm and norm != command:
        return command + "\n" + norm
    return command


def _match_any(command: str, rules: list[dict]) -> dict | None:
    for r in rules or []:
        pat = r.get("match") if isinstance(r, dict) else str(r)
        if not pat:
            continue
        try:
            if re.search(pat, command):
                return r if isinstance(r, dict) else {"match": pat}
        except re.error:
            continue
    return None


def classify_risk(command: str, policy: dict | None = None) -> str:
    """safe | confirm | deny"""
    pol = policy or load_policy()
    raw_command = command
    command = policy_text(command)
    if _match_any(command, pol.get("deny", [])):
        return "deny"
    if _match_any(command, pol.get("require_approval", [])):
        return "confirm"
    return "safe"


def evaluate(command: str, user: str | None = None, role: str | None = None) -> dict:
    """(allowed, decision, reason) sözlüğü döndürür: allow | confirm | deny."""
    pol = load_policy()
    raw_command = command
    command = policy_text(command)
    u, r = current_user()
    u = user or u
    r = role or r
    if u != "owner" and r == "admin" and user is None:
        r = "viewer"
    rbac = (pol.get("rbac") or {}).get(r) or {}
    allow_pats = rbac.get("allow") or []
    deny_pats = rbac.get("deny") or []

    def _re(patterns, cmd):
        for pat in patterns:
            try:
                if re.search(pat, cmd):
                    return pat
            except re.error:
                continue
        return None

    if r != "admin":
        if _re(deny_pats, command) and not _re(allow_pats, command):
            return {"allowed": False, "decision": "deny", "reason": f"role '{r}' cannot run this",
                    "risk": "deny", "user": u, "role": r}
        if allow_pats and not _re(allow_pats, command):
            return {"allowed": False, "decision": "deny", "reason": f"role '{r}' has no allow rule for this",
                    "risk": "deny", "user": u, "role": r}
    deny_rule = _match_any(command, pol.get("deny", []))
    if deny_rule:
        return {"allowed": False, "decision": "deny",
                "reason": deny_rule.get("reason") or deny_rule.get("match"), "risk": "deny",
                "user": u, "role": r}
    # [T-cli-00-guvenlik] Kabuk yorumlaması (boru/;/$( )/yönlendirme) → onay:
    # `$(echo rm) -rf /` gibi dolaylı komutlar ham regex'i atlamasın.
    if has_shell_meta(raw_command):
        return {"allowed": True, "decision": "confirm",
                "reason": "shell metacharacters (pipe/;/$()/>) need approval",
                "risk": "confirm", "user": u, "role": r}
    confirm_rule = _match_any(command, pol.get("require_approval", []))
    if confirm_rule:
        return {"allowed": True, "decision": "confirm",
                "reason": confirm_rule.get("reason") or confirm_rule.get("match"), "risk": "confirm",
                "user": u, "role": r}
    if r != "admin":
        rbac_confirm = _re(deny_pats, command)
        if rbac_confirm:
            return {"allowed": True, "decision": "confirm", "reason": "restricted for role " + r,
                    "risk": "confirm", "user": u, "role": r}
    return {"allowed": True, "decision": "allow", "reason": None, "risk": "safe", "user": u, "role": r}


def log_violation(command: str, verdict: dict, source: str = "exec") -> None:
    path = C.subdir("policy") / "violations.jsonl"
    C.append_jsonl(path, {"ts": C.now_ms(), "source": source, "command": command, **verdict})


def explain(command: str, user: str | None = None, role: str | None = None) -> dict:
    """[T-cli-policy-explain] evaluate() ile aynı karar, ama hangi kuralın
    eşleştiğini (kind + match + reason) da döndürür: deny / rbac / confirm / allow."""
    pol = load_policy()
    u, r = current_user()
    u = user or u
    r = role or r
    if u != "owner" and r == "admin" and user is None:
        r = "viewer"
    rbac = (pol.get("rbac") or {}).get(r) or {}
    allow_pats = rbac.get("allow") or []
    deny_pats = rbac.get("deny") or []

    def _first(patterns, cmd):
        for pat in patterns:
            try:
                if re.search(pat, cmd):
                    return pat
            except re.error:
                continue
        return None

    base = {"command": command, "user": u, "role": r}
    if r != "admin":
        hit = _first(deny_pats, command)
        allow_hit = _first(allow_pats, command)
        if hit and not allow_hit:
            return {**base, "allowed": False, "decision": "deny", "risk": "deny",
                    "reason": f"role '{r}' cannot run this",
                    "rule": {"kind": "rbac.deny", "match": hit, "reason": f"role '{r}'"}}
        if allow_pats and not allow_hit:
            return {**base, "allowed": False, "decision": "deny", "risk": "deny",
                    "reason": f"role '{r}' has no allow rule for this",
                    "rule": {"kind": "rbac.allow", "match": None, "reason": f"role '{r}' allow list"}}
    deny_rule = _match_any(command, pol.get("deny", []))
    if deny_rule:
        return {**base, "allowed": False, "decision": "deny", "risk": "deny",
                "reason": deny_rule.get("reason") or deny_rule.get("match"),
                "rule": {"kind": "deny", "match": deny_rule.get("match"),
                         "reason": deny_rule.get("reason") or ""}}
    confirm_rule = _match_any(command, pol.get("require_approval", []))
    if confirm_rule:
        return {**base, "allowed": True, "decision": "confirm", "risk": "confirm",
                "reason": confirm_rule.get("reason") or confirm_rule.get("match"),
                "rule": {"kind": "require_approval", "match": confirm_rule.get("match"),
                         "reason": confirm_rule.get("reason") or ""}}
    if r != "admin":
        rbac_confirm = _first(deny_pats, command)
        if rbac_confirm:
            return {**base, "allowed": True, "decision": "confirm", "risk": "confirm",
                    "reason": "restricted for role " + r,
                    "rule": {"kind": "rbac.deny", "match": rbac_confirm, "reason": "role " + r}}
    return {**base, "allowed": True, "decision": "allow", "risk": "safe", "reason": None, "rule": None}


def cmd_policy(args: list[str]) -> int:
    sub = args[0] if args else "show"
    if sub in ("-h", "--help", "help"):
        print(C.L(
            "minis policy — command policy engine\n\n"
            "  minis policy show\n  minis policy check <command...>\n"
            "  minis policy explain <command...>   (which rule matched, and why)\n"
            "  minis policy local ls|add|rm        (user rules layered AFTER built-ins)\n"
            "  minis policy set --deny REGEX --reason TXT | --confirm REGEX --reason TXT\n"
            "  minis policy reset      (restore built-in rules)\n"
            "  minis policy violations [--limit N]\n"
            "  minis user add <name> --role admin|operator|viewer  ·  minis user list|rm|role\n",
            "minis policy — komut politika motoru\n\n"
            "  minis policy show\n  minis policy check <komut...>\n"
            "  minis policy explain <komut...>   (hangi kural eşleşti, neden)\n"
            "  minis policy set --deny REGEX --reason METİN | --confirm REGEX --reason METİN\n"
            "  minis policy reset      (yerleşik kurallara dön)\n"
            "  minis policy violations [--limit N]\n"
            "  minis user add <ad> --role admin|operator|viewer  ·  minis user list|rm|role\n"))
        return 0
    if sub == "show":
        pol = load_policy()
        if C.want_json():
            C.emit({"policy": pol, "user": current_user()})
        else:
            print(C.c(C.L("policy", "politika"), "bold") + f"  {policy_path()}")
            for kind in ("deny", "require_approval"):
                print(C.c(f"  {kind}:", "cyan"))
                for r in pol.get(kind, []):
                    print(f"    - {r.get('match')}  (# {r.get('reason', '')})")
            print(C.c("  rbac:", "cyan"))
            for role, rules in (pol.get("rbac") or {}).items():
                print(f"    - {role}: allow={len(rules.get('allow', []))} deny={len(rules.get('deny', []))}")
            u, role = current_user()
            print(f"  {C.L('current user', 'geçerli kullanıcı')}: {u} ({role})")
        return 0
    if sub == "check":
        cmd = " ".join(args[1:])
        if not cmd:
            print(C.L("usage: minis policy check <command>", "kullanım: minis policy check <komut>"))
            return 2
        v = evaluate(cmd)
        if C.want_json():
            C.emit({"command": cmd, **v})
        else:
            label = {"allow": ("ALLOW", "İZİN", "green"), "confirm": ("CONFIRM", "ONAY GEREK", "yellow"),
                     "deny": ("DENY", "RED", "red")}[v["decision"]]
            print(f"{C.c(label[0] if not C._TR else label[1], label[2])}  {C.truncate(cmd, 100)}"
                  + (f"  — {v['reason']}" if v.get("reason") else ""))
        return 0 if v["allowed"] else 1
    if sub == "local":
        action = args[1] if len(args) > 1 else "ls"
        data = load_local_policy()
        if action in ("ls", "list", "show"):
            if C.want_json():
                C.emit({"local": data, "path": str(local_policy_path())})
            else:
                print(C.c("local policy", "yerel politika") + f"  {local_policy_path()}")
                for kind in ("deny", "require_approval"):
                    for r in data.get(kind, []):
                        pat = r.get("match") if isinstance(r, dict) else str(r)
                        reason = r.get("reason", "") if isinstance(r, dict) else ""
                        print(f"  [{kind}] {pat}" + (f"  (# {reason})" if reason else ""))
                if not data["deny"] and not data["require_approval"]:
                    print(C.L("  (empty)", "  (bos)"))
            return 0
        if action == "add":
            kind = None
            val = None
            rest = []
            i = 2
            while i < len(args):
                a = args[i]
                if a in ("--deny", "--confirm") and i + 1 < len(args):
                    kind = "deny" if a == "--deny" else "require_approval"
                    val = args[i + 1]
                    i += 2
                elif a.startswith("--deny=") or a.startswith("--confirm="):
                    kind = "deny" if a.startswith("--deny") else "require_approval"
                    val = a.split("=", 1)[1]
                    i += 1
                else:
                    rest.append(a)
                    i += 1
            if kind is None or not val:
                print(C.L("usage: minis policy local add --deny|--confirm REGEX --reason TXT",
                          "kullanim: minis policy local add --deny|--confirm REGEX --reason METIN"))
                return 2
            try:
                re.compile(val)
            except re.error as e:
                print(f"invalid regex: {e}")
                return 2
            reason = ""
            if "--reason" in rest:
                ri = rest.index("--reason")
                reason = rest[ri + 1] if ri + 1 < len(rest) else ""
            data.setdefault(kind, []).append({"match": val, "reason": reason})
            save_local_policy(data)
            print(C.L(f"added local {kind} rule: {val}", f"yerel {kind} kurali eklendi: {val}"))
            return 0
        if action in ("rm", "remove", "del"):
            if len(args) < 3:
                print(C.L("usage: minis policy local rm REGEX", "kullanim: minis policy local rm REGEX"))
                return 2
            target = args[2]
            removed = 0
            for kind in ("deny", "require_approval"):
                keep = []
                for r in data.get(kind, []):
                    pat = r.get("match") if isinstance(r, dict) else str(r)
                    if pat == target:
                        removed += 1
                    else:
                        keep.append(r)
                data[kind] = keep
            save_local_policy(data)
            if removed == 0:
                print(C.L(f"no local rule matched: {target}", f"yerel kural bulunamadi: {target}"))
                return 3
            print(C.L(f"removed {removed} local rule(s): {target}", f"{removed} yerel kural silindi: {target}"))
            return 0
        print(C.L("usage: minis policy local ls|add|rm", "kullanim: minis policy local ls|add|rm"))
        return 2
    if sub == "explain":
        cmd = " ".join(args[1:])
        if not cmd:
            print(C.L("usage: minis policy explain <command>", "kullanım: minis policy explain <komut>"))
            return 2
        info = explain(cmd)
        if C.want_json():
            C.emit(info)
        else:
            print(f"{C.L('command', 'komut')}: {C.truncate(cmd, 100)}")
            print(f"{C.L('decision', 'karar')}: {info['decision']}  ({info['risk']})")
            print(f"{C.L('user / role', 'kullanıcı / rol')}: {info['user']} / {info['role']}")
            rule = info.get("rule")
            if rule:
                print(f"{C.L('matched rule', 'eşleşen kural')}: [{rule['kind']}] {rule['match']}")
                if rule.get("reason"):
                    print(f"{C.L('reason', 'neden')}: {rule['reason']}")
            else:
                print(C.L("no rule matched - default policy", "kural eşleşmedi - varsayılan politika"))
        return 0 if info["allowed"] else 1
    if sub == "set":
        pol = load_policy()
        added = 0
        rest = []
        i = 0
        while i < len(args):
            a = args[i]
            kind = None
            val = None
            if a in ("--deny", "--confirm") and i + 1 < len(args):
                kind = "deny" if a == "--deny" else "require_approval"
                val = args[i + 1]
                i += 2
            elif a.startswith("--deny=") or a.startswith("--confirm="):
                kind = "deny" if a.startswith("--deny") else "require_approval"
                val = a.split("=", 1)[1]
                i += 1
            else:
                rest.append(a)
                i += 1
                continue
            if val is None:
                continue
            try:
                re.compile(val)
            except re.error as e:
                print(f"invalid regex: {e}")
                return 2
            reason = ""
            if "--reason" in rest:
                ri = rest.index("--reason")
                reason = rest[ri + 1] if ri + 1 < len(rest) else ""
                del rest[ri:ri + 2]
            pol.setdefault(kind, []).append({"match": val, "reason": reason})
            print(C.L(f"added {kind} rule: {val}", f"{kind} kuralı eklendi: {val}"))
            added += 1
        if not added:
            print(C.L("nothing to change (use --deny/--confirm REGEX)", "değişiklik yok (--deny/--confirm REGEX kullanın)"))
            return 2
        C.write_json(policy_path(), pol)
        return 0
    if sub == "reset":
        C.write_json(policy_path(), DEFAULT_POLICY)
        print(C.L("policy reset to built-in rules", "politika yerleşik kurallara döndürüldü"))
        return 0
    if sub == "violations":
        limit = C.safe_int(C.pop_opt(args, "--limit", "-n"), 30) or 30
        rows = C.read_jsonl(C.subdir("policy") / "violations.jsonl")[-limit:]
        if C.want_json():
            C.emit({"violations": rows, "count": len(rows)})
            return 0
        for v in rows:
            print(f"{C.c(C.iso(v.get('ts', 0)), 'dim')} {C.c(v.get('decision', 'deny'), 'red')} "
                  f"{truncate_safe(v.get('reason') or '')} :: {C.truncate(str(v.get('command', '')), 80)}")
        if not rows:
            print(C.L("no violations logged", "kayıtlı ihlal yok"))
        return 0
    print(C.L(f"unknown policy subcommand: {sub}", f"bilinmeyen policy alt komutu: {sub}"))
    return 2


def truncate_safe(s: str) -> str:
    return C.truncate(s, 28) if s else "-"


def cmd_user(args: list[str]) -> int:
    sub = args[0] if args else "list"
    data = load_users()
    users = data["users"]
    if sub in ("-h", "--help", "help") or sub == "list":
        if sub == "list" or not args:
            out = [{"name": n, **v} for n, v in users.items()]
            if C.want_json():
                C.emit({"users": out, "current": current_user()})
            else:
                for n, v in users.items():
                    print(f"  {n:<16} {v.get('role', 'viewer')}")
            return 0
        print(C.L("minis user add <name> --role admin|operator|viewer | list | rm <name> | role <name> <role>",
                  "minis user add <ad> --role admin|operator|viewer | list | rm <ad> | role <ad> <rol>"))
        return 0
    if sub == "use":
        # [T-cli-00-guvenlik] Oturum kullanıcısı: kimlik dosyaya yazılır.
        name = args[1] if len(args) > 1 else ""
        if not name or name not in users:
            print(C.L(f"unknown user: {name}", f"bilinmeyen kullanıcı: {name}"))
            return 2
        set_session_user(name)
        print(C.L(f"session user: {name} ({users[name].get('role')})",
                  f"oturum kullanıcısı: {name} ({users[name].get('role')})"))
        return 0
    if sub == "add":
        name = args[1] if len(args) > 1 else ""
        role = C.pop_opt(args, "--role", default="viewer") or "viewer"
        if not name or not re.match(r"^[a-zA-Z0-9_.-]{1,32}$", name):
            print(C.L("invalid user name", "geçersiz kullanıcı adı"))
            return 2
        if role not in ROLES:
            print(C.L(f"role must be one of {', '.join(ROLES)}", f"rol şunlardan biri olmalı: {', '.join(ROLES)}"))
            return 2
        users[name] = {"role": role, "created": C.now_ms()}
        C.write_json(users_path(), data)
        print(C.L(f"user {name} added with role {role}", f"{name} kullanıcısı {role} rolüyle eklendi"))
        return 0
    if sub == "rm" or sub == "remove":
        name = args[1] if len(args) > 1 else ""
        if name == "owner":
            print(C.L("owner cannot be removed", "owner kaldırılamaz"))
            return 2
        if name in users:
            del users[name]
            C.write_json(users_path(), data)
            print(C.L(f"user {name} removed", f"{name} kullanıcısı silindi"))
            return 0
        print(C.L("no such user", "böyle bir kullanıcı yok"))
        return 1
    if sub == "role":
        name = args[1] if len(args) > 1 else ""
        role = args[2] if len(args) > 2 else ""
        if name in users and role in ROLES:
            users[name]["role"] = role
            C.write_json(users_path(), data)
            print(C.L(f"{name} → {role}", f"{name} → {role}"))
            return 0
        print(C.L("usage: minis user role <name> <admin|operator|viewer>", "kullanım: minis user role <ad> <admin|operator|viewer>"))
        return 2
    print(C.L(f"unknown user subcommand: {sub}", f"bilinmeyen user alt komutu: {sub}"))
    return 2
