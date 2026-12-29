"""minis CLI — çekirdek yardımcılar (yol, dil, renk, JSON, kilit, süreç)."""
from __future__ import annotations

import base64
import contextlib
import fcntl
import hashlib
import json
import os
import re
import shlex
import shutil
import subprocess
import sys
import time
from pathlib import Path

CLI_VERSION = "1.0.0"
CLI_NAME = "minis"
VAR_RE = re.compile(r"\$\{([A-Za-z_][A-Za-z0-9_]*)(?::-([^}]*))?\}")

_TR = False
_OUT_JSON = False
_COLOR = None


def set_lang(code: str | None) -> None:
    global _TR
    c = (code or "").strip().lower()
    if c in ("tr", "tr-tr", "turkish", "türkçe"):
        _TR = True


def detect_lang() -> str:
    if _TR:
        return "tr"
    env = (os.environ.get("MINIS_LANG") or os.environ.get("LANG") or "en").lower()
    return "tr" if env.startswith("tr") else "en"


def L(en: str, tr: str) -> str:
    """İki dilli metin seçici (tr etkinse Türkçe)."""
    return tr if _TR else en


def set_json(enabled: bool) -> None:
    global _OUT_JSON
    _OUT_JSON = bool(enabled)


def want_json() -> bool:
    return _OUT_JSON


class Exit:
    """[T-cli-envelope] Çıkış kodu sözlüğü (0..6) — minis help exit-codes listeler."""
    OK = 0
    POLICY_DENIED = 1
    USAGE = 2
    NOT_FOUND = 3
    TIMEOUT = 4
    PERMISSION = 5
    INTERNAL = 6

    LABELS = {
        0: ("success", "başarılı"),
        1: ("policy denied", "politika reddi"),
        2: ("usage error", "kullanım hatası"),
        3: ("not found", "bulunamadı"),
        4: ("timeout", "zaman aşımı"),
        5: ("permission denied", "izin yok"),
        6: ("internal error", "iç hata"),
    }


def emit_envelope(command: str, data=None, error: dict | None = None) -> None:
    """[T-cli-envelope] Standart --json zarfı: ok/command/data/error{code,message,hint}.

    Yeni komutlar bunu kullanır; mevcut emit() davranışı değişmez.
    """
    payload = {
        "ok": error is None,
        "command": command,
        "data": data if error is None else None,
        "error": None if error is None else {
            "code": str(error.get("code", "ERROR")),
            "message": str(error.get("message", "")),
            "hint": str(error.get("hint", "")),
        },
    }
    sys.stdout.write(json.dumps(payload, ensure_ascii=False, indent=2, default=str) + "\n")


def emit(obj, human: str | None = None) -> None:
    """--json modunda JSON, aksi hâlde insan metni yazdırır."""
    if _OUT_JSON:
        sys.stdout.write(json.dumps(obj, ensure_ascii=False, indent=2, default=str) + "\n")
    elif human is not None:
        sys.stdout.write(human if human.endswith("\n") else human + "\n")


def colors() -> dict:
    global _COLOR
    if _COLOR is None:
        enabled = (
            sys.stdout.isatty()
            and not os.environ.get("NO_COLOR")
            and os.environ.get("TERM") != "dumb"
        )
        _COLOR = enabled
    if not _COLOR:
        return {k: "" for k in ("reset", "bold", "dim", "red", "green", "yellow", "blue", "cyan", "magenta")}
    return {
        "reset": "\033[0m", "bold": "\033[1m", "dim": "\033[2m",
        "red": "\033[31m", "green": "\033[32m", "yellow": "\033[33m",
        "blue": "\033[34m", "cyan": "\033[36m", "magenta": "\033[35m",
    }


def c(text: str, color: str) -> str:
    col = colors().get(color, "")
    return f"{col}{text}{colors()['reset']}" if col else text


def home() -> Path:
    raw = os.environ.get("MINIS_HOME")
    if raw:
        return Path(raw).expanduser()
    return Path.home() / ".minis"


def subdir(name: str) -> Path:
    p = home() / name
    p.mkdir(parents=True, exist_ok=True)
    return p


def now_ms() -> int:
    return int(time.time() * 1000)


def iso(ts_ms: int | None = None) -> str:
    t = (ts_ms if ts_ms is not None else now_ms()) / 1000.0
    return time.strftime("%Y-%m-%d %H:%M:%S", time.localtime(t))


def human_ms(ms: float) -> str:
    if ms < 1000:
        return f"{ms:.0f}ms"
    if ms < 60000:
        return f"{ms / 1000:.1f}s"
    return f"{ms / 60000:.1f}dk"


def human_bytes(n: float) -> str:
    for unit in ("B", "KB", "MB", "GB", "TB"):
        if abs(n) < 1024 or unit == "TB":
            return f"{n:.0f}{unit}" if unit == "B" else f"{n:.1f}{unit}"
        n /= 1024
    return f"{n:.1f}TB"


def read_json(path: Path, default=None):
    try:
        with open(path, "r", encoding="utf-8") as f:
            return json.load(f)
    except Exception:
        return default


def write_json(path: Path, obj, mode: int = 0o600) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(path.suffix + f".tmp{os.getpid()}")
    fd = os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, mode)
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as f:
            json.dump(obj, f, ensure_ascii=False, indent=2)
            f.flush()
            os.fsync(f.fileno())
        os.replace(tmp, path)
        os.chmod(path, mode)
    finally:
        with contextlib.suppress(Exception):
            if tmp.exists():
                tmp.unlink()


def append_jsonl(path: Path, obj) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with open(path, "a", encoding="utf-8") as f:
        f.write(json.dumps(obj, ensure_ascii=False, default=str) + "\n")


def read_jsonl(path: Path) -> list:
    out = []
    try:
        with open(path, "r", encoding="utf-8", errors="replace") as f:
            for line in f:
                line = line.strip()
                if not line:
                    continue
                try:
                    out.append(json.loads(line))
                except Exception:
                    continue
    except FileNotFoundError:
        pass
    return out


@contextlib.contextmanager
def file_lock(path: Path):
    path.parent.mkdir(parents=True, exist_ok=True)
    fd = os.open(path, os.O_RDWR | os.O_CREAT, 0o600)
    try:
        fcntl.flock(fd, fcntl.LOCK_EX)
        yield
    finally:
        with contextlib.suppress(Exception):
            fcntl.flock(fd, fcntl.LOCK_UN)
        os.close(fd)


def sha256_hex(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def which(name: str) -> str | None:
    return shutil.which(name)


def plugin_path_prefix() -> str:
    return str(subdir("plugins") / "bin")


def child_env(extra: dict | None = None, user: str | None = None, role: str | None = None) -> dict:
    env = dict(os.environ)
    prefix = plugin_path_prefix()
    env["PATH"] = prefix + os.pathsep + env.get("PATH", "")
    env.setdefault("MINIS_HOME", str(home()))
    env["MINIS_CLI"] = CLI_VERSION
    if user:
        env["MINIS_USER"] = user
    if role:
        env["MINIS_ROLE"] = role
    env.setdefault("MINIS_LANG", detect_lang())
    if extra:
        env.update({k: str(v) for k, v in extra.items()})
    return env


def run_capture(cmd, timeout: float | None = None, input_text: str | None = None,
                env: dict | None = None, cwd: str | None = None) -> tuple[int, str, str]:
    """Komutu çalıştırır (argv listesi ya da string → bash -c), çıktıyı yakalar."""
    try:
        if isinstance(cmd, str):
            proc = subprocess.run(["bash", "-c", cmd], input=input_text, text=True,
                                  capture_output=True, timeout=timeout, env=env, cwd=cwd)
        else:
            proc = subprocess.run(cmd, input=input_text, text=True,
                                  capture_output=True, timeout=timeout, env=env, cwd=cwd)
        return proc.returncode, proc.stdout or "", proc.stderr or ""
    except subprocess.TimeoutExpired as e:
        out = e.stdout.decode(errors="replace") if isinstance(e.stdout, bytes) else (e.stdout or "")
        err = e.stderr.decode(errors="replace") if isinstance(e.stderr, bytes) else (e.stderr or "")
        return 124, out, err + f"\n[zaman aşımı: {timeout}s]"
    except FileNotFoundError as e:
        return 127, "", str(e)


def parse_json_output(text: str):
    """Köprü çıktısındaki JSON'u tolere ederek ayrıştırır."""
    t = (text or "").strip()
    if not t:
        return None
    try:
        return json.loads(t)
    except Exception:
        pass
    start = t.find("{")
    end = t.rfind("}")
    if start >= 0 and end > start:
        with contextlib.suppress(Exception):
            return json.loads(t[start:end + 1])
    start = t.find("[")
    end = t.rfind("]")
    if start >= 0 and end > start:
        with contextlib.suppress(Exception):
            return json.loads(t[start:end + 1])
    return None


def bridge(name: str) -> str | None:
    return which(name)


def call_bridge_json(name: str, args: list[str], timeout: float = 45, input_text: str | None = None):
    path = bridge(name)
    if not path:
        return None
    rc, out, err = run_capture([path] + args, timeout=timeout, input_text=input_text,
                               env=child_env())
    parsed = parse_json_output(out)
    if parsed is None:
        return {"exit": rc, "stdout": out, "stderr": err}
    if isinstance(parsed, dict):
        parsed.setdefault("_exit", rc)
    return parsed


def pop_flag(args: list, *names) -> bool:
    for n in names:
        if n in args:
            args.remove(n)
            return True
    return False


def pop_opt(args: list, *names, default=None):
    for n in names:
        for i, a in enumerate(list(args)):
            if a == n:
                val = args[i + 1] if i + 1 < len(args) else None
                del args[i:i + 2]
                return val
            if a.startswith(n + "="):
                val = a.split("=", 1)[1]
                del args[i]
                return val
    return default


def pop_multi(args: list, *names) -> list:
    out = []
    for n in names:
        while True:
            val = pop_opt(args, n)
            if val is None:
                break
            out.append(val)
    return out


def take_all_opts(args: list, names: list) -> list[str]:
    """Bilinen seçenekleri ve değerlerini args'tan ayıklar, kalanları döndürür."""
    rest = []
    i = 0
    while i < len(args):
        a = args[i]
        if a in names:
            i += 2
            continue
        if any(a.startswith(n + "=") for n in names):
            i += 1
            continue
        rest.append(a)
        i += 1
    return rest


def shell_join(argv: list[str]) -> str:
    return " ".join(shlex.quote(a) for a in argv)


def safe_int(v, default=None):
    try:
        return int(str(v).strip())
    except Exception:
        return default


def truncate(s: str, n: int) -> str:
    s = s or ""
    return s if len(s) <= n else s[: max(0, n - 1)] + "…"


def open_editor_hint() -> str:
    return os.environ.get("EDITOR") or "vi"


def b64e(b: bytes) -> str:
    return base64.b64encode(b).decode("ascii")


def b64d(s: str) -> bytes:
    return base64.b64decode(s.encode("ascii"))


def ansi_strip(s: str) -> str:
    return re.sub(r"\x1b\[[0-9;]*[A-Za-z]", "", s)
