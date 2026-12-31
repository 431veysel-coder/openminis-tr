"""minis audit — hash zinciriyle korunan değiştirilemez denetim izi."""
from __future__ import annotations

import json
import os
import sys
from pathlib import Path

from . import core as C


def trail_path() -> Path:
    return C.subdir("audit") / "trail.jsonl"


def genesis() -> str:
    return "0" * 64


# [T-cli-00-guvenlik] Rotasyon: 10 MB aşılırsa trail-<ts>.jsonl'e taşınır,
# en fazla 5 arşiv tutulur; zincir kafa çapası (trail.head.json) süreklilik
# taşır (son hash + son seq), böylece yeni dosya aynı zinciri sürdürür.
ROTATE_BYTES = 10 * 1024 * 1024
ROTATE_KEEP = 5


def head_path() -> Path:
    return C.subdir("audit") / "trail.head.json"


def _read_head() -> tuple[str, int]:
    data = C.read_json(head_path(), None)
    if isinstance(data, dict) and isinstance(data.get("hash"), str):
        return data["hash"], int(data.get("seq", 0))
    return genesis(), 0


def _write_head(prev_hash: str, seq: int) -> None:
    C.write_json(head_path(), {"hash": prev_hash, "seq": seq, "ts": C.now_ms()}, mode=0o600)


def rotate_if_needed() -> bool:
    """Dosya sınırı aştıysa arşive alır; çağıran kilit altında olmalı."""
    path = trail_path()
    if not path.exists() or path.stat().st_size < ROTATE_BYTES:
        return False
    rows = read_all()
    if rows:
        _write_head(rows[-1]["hash"], int(rows[-1].get("seq", len(rows))))
    arch = path.parent / f"trail-{C.now_ms()}.jsonl"
    os.replace(path, arch)
    try:
        os.chmod(arch, 0o600)
    except Exception:
        pass
    archives = sorted(path.parent.glob("trail-*.jsonl"))
    for old in archives[:-ROTATE_KEEP]:
        try:
            old.unlink()
        except Exception:
            pass
    return True


def _entry_hash(prev: str, body: dict) -> str:
    canon = json.dumps(body, ensure_ascii=False, sort_keys=True, separators=(",", ":"))
    return C.sha256_hex((prev + "\n" + canon).encode("utf-8"))


def record(command: str, exit_code: int, duration_ms: float, **extra) -> dict:
    """Bir CLI etkileşimini zincire ekler. Anahtar/değer yalnızca meta veridir."""
    path = trail_path()
    with C.file_lock(path.with_suffix(".lock")):
        rotate_if_needed()
        last = read_all()[-1] if path.exists() and path.stat().st_size else None
        if last:
            prev = last["hash"]
            seq = int(last.get("seq", 0)) + 1
        else:
            prev, last_seq = _read_head()
            seq = last_seq + 1
        body = {
            "seq": seq,
            "ts": C.now_ms(),
            "user": os.environ.get("MINIS_USER") or "owner",
            "role": os.environ.get("MINIS_ROLE") or "admin",
            "pid": os.getpid(),
            "cwd": os.getcwd(),
            "command": command,
            "exit": int(exit_code),
            "duration_ms": round(float(duration_ms), 1),
        }
        for k, v in extra.items():
            if v is not None:
                body[k] = v
        digest = _entry_hash(prev, body)
        body["prev"] = prev
        body["hash"] = digest
        C.append_jsonl(path, body)
        return body


def read_all() -> list[dict]:
    return [e for e in C.read_jsonl(trail_path()) if isinstance(e, dict) and "hash" in e]


def verify() -> tuple[bool, int, str | None]:
    # [T-cli-00-guvenlik] Rotasyon sonrası zincir kafa çapasından devam eder:
    # aktif dosya boşken/ilk kayıtta prev + beklenen seq çapadan okunur.
    prev, head_seq = _read_head()
    rows = read_all()
    if rows and head_seq:
        first_seq = int(rows[0].get("seq", 0))
        if first_seq > head_seq + 1:
            return False, 1, C.L(
                f"entry 1: chain gap (seq {head_seq} → {first_seq})",
                f"kayıt 1: zincir boşluğu (seq {head_seq} → {first_seq})")
    for i, e in enumerate(rows, 1):
        body = {k: v for k, v in e.items() if k not in ("hash", "prev")}
        if e.get("prev") != prev:
            return False, i, C.L(f"entry {i}: chain break (prev mismatch)", f"kayıt {i}: zincir kopuk (prev uyuşmuyor)")
        if e.get("hash") != _entry_hash(prev, body):
            return False, i, C.L(f"entry {i}: content tampered (hash mismatch)", f"kayıt {i}: içerik oynanmış (hash uyuşmuyor)")
        prev = e["hash"]
    return True, len(rows), None


def matches(e: dict, query: str | None, since: str | None, failed_only: bool, user: str | None) -> bool:
    if query and query.lower() not in str(e.get("command", "")).lower():
        return False
    if since:
        try:
            ts = C.iso(e.get("ts")).replace("-", "").replace(":", "").replace(" ", "")
            if ts < since.replace("-", "").replace(":", "").replace(" ", ""):
                return False
        except Exception:
            pass
    if failed_only and int(e.get("exit", 0)) == 0:
        return False
    if user and e.get("user") != user:
        return False
    return True


def cmd_audit(args: list[str]) -> int:
    sub = args[0] if args else "list"
    if sub in ("-h", "--help", "help"):
        print(C.L(
            "minis audit — tamper-evident audit trail\n\n"
            "Usage:\n  minis audit list [--limit N] [--grep Q] [--failed] [--user U] [--since YYYY-MM-DD]\n"
            "  minis audit tail [--limit N]\n  minis audit verify\n  minis audit export --out FILE\n",
            "minis audit — kurcalamaya karşı korumalı denetim izi\n\n"
            "Kullanım:\n  minis audit list [--limit N] [--grep Q] [--failed] [--user U] [--since YYYY-MM-DD]\n"
            "  minis audit tail [--limit N]\n  minis audit verify\n  minis audit export --out FILE\n"))
        return 0
    if sub == "verify":
        ok, n, err = verify()
        if C.want_json():
            C.emit({"ok": ok, "entries": n, "error": err})
        else:
            print(C.c(C.L("OK", "TAMAM"), "green") + C.L(f" · {n} entries chained", f" · {n} kayıt zincirlendi")
                  if ok else C.c(C.L("TAMPERED", "OYNAMİŞ"), "red") + f" · {err}")
        return 0 if ok else 1
    if sub == "export":
        out = C.pop_opt(args, "--out", "-o")
        rows = read_all()
        data = json.dumps(rows, ensure_ascii=False, indent=2)
        if out:
            Path(out).write_text(data + "\n", encoding="utf-8")
            print(C.L(f"exported {len(rows)} entries → {out}", f"{len(rows)} kayıt dışa aktarıldı → {out}"))
        else:
            print(data)
        return 0
    if sub == "tail":
        limit = C.safe_int(C.pop_opt(args, "--limit", "-n"), 20) or 20
        for e in read_all()[-limit:]:
            mark = C.c("✓", "green") if int(e.get("exit", 0)) == 0 else C.c("✗", "red")
            print(f"{mark} {C.c(C.iso(e['ts']), 'dim')} {e.get('user')} #{e['seq']} {C.truncate(e['command'], 90)}")
        return 0
    # list
    limit = C.safe_int(C.pop_opt(args, "--limit", "-n"), 50) or 50
    q = C.pop_opt(args, "--grep", "-g", "--query")
    user = C.pop_opt(args, "--user")
    since = C.pop_opt(args, "--since")
    failed = C.pop_flag(args, "--failed")
    rows = [e for e in read_all() if matches(e, q, since, failed, user)][-limit:]
    if C.want_json():
        C.emit({"entries": rows, "count": len(rows)})
        return 0
    if not rows:
        print(C.L("no matching audit entries", "eşleşen denetim kaydı yok"))
        return 0
    for e in rows:
        mark = C.c("✓", "green") if int(e.get("exit", 0)) == 0 else C.c("✗", "red")
        dry = C.c(" [dry-run]", "yellow") if e.get("dry_run") else ""
        print(f"{mark} {C.c(C.iso(e['ts']), 'dim')} {C.c('#' + str(e['seq']), 'cyan')} "
              f"{C.human_ms(float(e.get('duration_ms', 0))):>6}  {e.get('user')}  "
              f"{C.truncate(str(e.get('command', '')), 100)}{dry}")
    return 0
