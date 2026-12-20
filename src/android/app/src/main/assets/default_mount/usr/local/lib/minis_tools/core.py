"""minis_tools — ortak yardımcılar (yol, kayıt, süreç, arşiv, dil)."""
from __future__ import annotations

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

TOOLS_VERSION = "1.0.0"
_TR = False


def set_lang(code: str | None) -> None:
    global _TR
    c = (code or "").strip().lower()
    _TR = c in ("tr", "tr-tr", "turkish", "türkçe") or (not c and (os.environ.get("MINIS_LANG") or os.environ.get("LANG") or "en").lower().startswith("tr"))


def L(en: str, tr: str) -> str:
    return tr if _TR else en


_COLOR = None


def _colors() -> dict:
    global _COLOR
    if _COLOR is None:
        _COLOR = bool(sys.stdout.isatty() and not os.environ.get("NO_COLOR") and os.environ.get("TERM") != "dumb")
    if not _COLOR:
        return {k: "" for k in ("reset", "bold", "dim", "red", "green", "yellow", "blue", "cyan", "magenta")}
    return {"reset": "\033[0m", "bold": "\033[1m", "dim": "\033[2m", "red": "\033[31m", "green": "\033[32m",
            "yellow": "\033[33m", "blue": "\033[34m", "cyan": "\033[36m", "magenta": "\033[35m"}


def c(text: str, color: str = "") -> str:
    col = _colors().get(color, "")
    return f"{col}{text}{_colors()['reset']}" if col else text


def run_bytes(argv: list[str], input_bytes: bytes | None = None, timeout: float = 300):
    """İkili çıktı için subprocess (metin çözmeden)."""
    try:
        p = subprocess.run(argv, input=input_bytes, capture_output=True, timeout=timeout)
        return p.returncode, p.stdout or b"", p.stderr or b""
    except subprocess.TimeoutExpired:
        return 124, b"", b"timeout"
    except FileNotFoundError as e:
        return 127, b"", str(e).encode()


def want_json() -> bool:
    return os.environ.get("MINIS_JSON") == "1"


def emit(obj, human: str | None = None) -> None:
    if want_json():
        sys.stdout.write(json.dumps(obj, ensure_ascii=False, indent=2, default=str) + "\n")
    elif human is not None:
        sys.stdout.write(human if human.endswith("\n") else human + "\n")


def root() -> Path:
    raw = os.environ.get("MINIS_TOOLS_ROOT")
    return Path(raw) if raw else Path("/var/minis")


def sub(name: str) -> Path:
    p = root() / name
    p.mkdir(parents=True, exist_ok=True)
    return p


def home() -> Path:
    raw = os.environ.get("MINIS_HOME")
    return Path(raw) if raw else (Path.home() / ".minis")


def subhome(name: str) -> Path:
    p = home() / name
    p.mkdir(parents=True, exist_ok=True)
    return p


def now_ms() -> int:
    return int(time.time() * 1000)


def iso(ts_ms: int | None = None) -> str:
    return time.strftime("%Y-%m-%d %H:%M:%S", time.localtime((ts_ms if ts_ms is not None else now_ms()) / 1000))


def human_bytes(n: float) -> str:
    for u in ("B", "KB", "MB", "GB", "TB"):
        if abs(n) < 1024 or u == "TB":
            return f"{n:.0f}{u}" if u == "B" else f"{n:.1f}{u}"
        n /= 1024
    return f"{n:.1f}TB"


def parse_json_safe(text: str):
    try:
        return json.loads(text)
    except Exception:
        return None


def read_json(path: Path, default=None):
    try:
        return json.loads(path.read_text(encoding="utf-8"))
    except Exception:
        return default


def write_json(path: Path, obj, mode: int = 0o644) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(path.suffix + f".tmp{os.getpid()}")
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(obj, f, ensure_ascii=False, indent=2)
    os.replace(tmp, path)
    with contextlib.suppress(Exception):
        os.chmod(path, mode)


def read_jsonl(path: Path) -> list:
    out = []
    try:
        for line in path.read_text(encoding="utf-8", errors="replace").splitlines():
            line = line.strip()
            if line:
                with contextlib.suppress(Exception):
                    out.append(json.loads(line))
    except FileNotFoundError:
        pass
    return out


def append_jsonl(path: Path, obj) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with open(path, "a", encoding="utf-8") as f:
        f.write(json.dumps(obj, ensure_ascii=False, default=str) + "\n")


@contextlib.contextmanager
def lock(path: Path):
    path.parent.mkdir(parents=True, exist_ok=True)
    fd = os.open(path, os.O_RDWR | os.O_CREAT, 0o600)
    try:
        fcntl.flock(fd, fcntl.LOCK_EX)
        yield
    finally:
        with contextlib.suppress(Exception):
            fcntl.flock(fd, fcntl.LOCK_UN)
        os.close(fd)


def audit_file(kind: str) -> Path:
    """`files/audit/<kind>-YYYY-MM-DD.log` karşılığı: /var/minis/audit/<kind>-YYYY-MM-DD.log."""
    d = sub("audit")
    return d / f"{kind}-{time.strftime('%Y-%m-%d')}.log"


def audit(kind: str, action: str, detail: str = "", **extra) -> None:
    rec = {"ts": iso(), "kind": kind, "action": action, "detail": detail,
           "user": os.environ.get("MINIS_USER") or "owner", "pid": os.getpid()}
    rec.update({k: v for k, v in extra.items() if v is not None})
    line = json.dumps(rec, ensure_ascii=False, default=str)
    with open(audit_file(kind), "a", encoding="utf-8") as f:
        f.write(line + "\n")
    with contextlib.suppress(Exception):
        from minis_cli import audit as A  # type: ignore
        A.record(f"[{kind}] {action} {detail}", int(extra.get("exit", 0)), 0.0, source="minis-tools")


def run(cmd, timeout: float | None = 60, input_text: str | None = None, env: dict | None = None, cwd: str | None = None):
    if isinstance(cmd, str):
        argv = ["bash", "-c", cmd]
    else:
        argv = list(cmd)
    try:
        p = subprocess.run(argv, input=input_text, text=True, capture_output=True, timeout=timeout, env=env or os.environ.copy(), cwd=cwd)
        return p.returncode, p.stdout or "", p.stderr or ""
    except subprocess.TimeoutExpired as e:
        return 124, (e.stdout or "") if isinstance(e.stdout, str) else "", "timeout"
    except FileNotFoundError as e:
        return 127, "", str(e)


def which(name: str) -> str | None:
    return shutil.which(name)


def sha256_file(path: Path, chunk: int = 1 << 20) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as f:
        while True:
            b = f.read(chunk)
            if not b:
                break
            h.update(b)
    return h.hexdigest()


def sha256_bytes(b: bytes) -> str:
    return hashlib.sha256(b).hexdigest()


def pop_flag(args: list[str], *names: str) -> bool:
    for n in names:
        if n in args:
            args.remove(n)
            return True
    return False


def pop_opt(args: list[str], *names: str, default=None):
    for n in names:
        for i, a in enumerate(list(args)):
            if a == n:
                v = args[i + 1] if i + 1 < len(args) else None
                del args[i:i + 2]
                return v
            if a.startswith(n + "="):
                v = a.split("=", 1)[1]
                del args[i]
                return v
    return default


def pop_multi(args: list[str], *names: str) -> list[str]:
    out = []
    for n in names:
        while True:
            v = pop_opt(args, n)
            if v is None:
                break
            out.append(v)
    return out


def safe_int(v, default=None):
    try:
        return int(str(v).strip())
    except Exception:
        return default


def truncate(s, n: int) -> str:
    s = "" if s is None else str(s)
    return s if len(s) <= n else s[: max(0, n - 1)] + "…"


def archive_format() -> str:
    """zstd varsa 'zst', yoksa 'xz' (Ubuntu'da her ikisi yaygın)."""
    if which("zstd"):
        return "zst"
    if which("xz"):
        return "xz"
    return "gz"


def compress_cmd(level: int = 3) -> list[str]:
    if which("zstd"):
        return ["zstd", f"-{level}", "-q", "-c"]
    if which("xz"):
        return ["xz", f"-{min(9, level + 3)}", "-T0", "-c"]
    return ["gzip", "-c"]


def decompress_cmd() -> list[str]:
    if which("zstd"):
        return ["zstd", "-dc", "-q"]
    if which("xz"):
        return ["xz", "-dc"]
    return ["gzip", "-dc"]


def write_tar_archive(src_dir: Path, out_file: Path, include: list[str] | None = None, level: int = 3) -> None:
    """src_dir içeriğini (include listesi verilirse onları) sıkıştırılmış tar olarak yazar."""
    out_file.parent.mkdir(parents=True, exist_ok=True)
    tar_args = ["tar", "-C", str(src_dir), "-cf", "-"]
    if include:
        tar_args += ["--"] + include
    else:
        tar_args += ["."]
    p1 = subprocess.Popen(tar_args, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    p2 = subprocess.Popen(compress_cmd(level), stdin=p1.stdout, stdout=open(out_file, "wb"), stderr=subprocess.PIPE)
    assert p1.stdout is not None
    p1.stdout.close()
    _, err2 = p2.communicate()
    _, err1 = p1.communicate()
    if p1.returncode != 0 or p2.returncode != 0:
        raise RuntimeError(f"archive failed: {err1.decode(errors='replace')[:200]} {err2.decode(errors='replace')[:200]}")


def extract_tar_archive(archive: Path, dest: Path) -> None:
    dest.mkdir(parents=True, exist_ok=True)
    p1 = subprocess.Popen(decompress_cmd(), stdin=open(archive, "rb"), stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    p2 = subprocess.Popen(["tar", "-C", str(dest), "-xf", "-"], stdin=p1.stdout, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    assert p1.stdout is not None
    p1.stdout.close()
    _, err2 = p2.communicate()
    _, err1 = p1.communicate()
    if p1.returncode != 0 or p2.returncode != 0:
        raise RuntimeError(f"extract failed: {err1.decode(errors='replace')[:200]} {err2.decode(errors='replace')[:200]}")


def list_tree(base: Path, limit: int = 20000) -> list[Path]:
    out = []
    if not base.exists():
        return out
    for p in base.rglob("*"):
        if p.is_symlink() or p.is_file():
            out.append(p)
            if len(out) >= limit:
                break
    return out


def bridge_json(name: str, args: list[str], timeout: float = 30):
    exe = which(name)
    if not exe:
        return None
    rc, out, err = run([exe] + args, timeout=timeout)
    out = (out or "").strip()
    for cand in (out, out[out.find("{"): out.rfind("}") + 1] if "{" in out and "}" in out else ""):
        if not cand:
            continue
        with contextlib.suppress(Exception):
            return json.loads(cand)
    return {"_exit": rc, "stdout": out[:500], "stderr": err[:300]}


def notify(title: str, body: str) -> None:
    exe = which("minis-notify") or which("android-notification")
    if exe:
        if exe.endswith("android-notification"):
            run([exe, "send", "--title", title, "--body", body], timeout=15)
        else:
            run([exe, "send", "--title", title, "--body", body], timeout=15)
    with contextlib.suppress(Exception):
        append_jsonl(sub("audit") / "notifications.jsonl", {"ts": now_ms(), "title": title, "body": body})


def shquote(s: str) -> str:
    return shlex.quote(s)
