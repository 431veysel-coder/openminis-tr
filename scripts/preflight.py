#!/usr/bin/env python3
"""Yerel on-ucus (L0) — CI'a push etmeden once sik kirilan hata siniflarini yakalar.

Kontroller (hepsi bu oturumda gercekten oldu):
  1. Blok yorum icinde ic ice '/*' — KDoc'u bozar (Unclosed comment)
  2. Suslu parantez dengesizligi (string/char/yorum ayiklanmis)
  3. 'package' satiri dosya diziniyle uyusmuyor (main + test)
  4. m3Icon(Icons.Filled.X) M3Icons.iconPairs tablosunda kayitli degil
  5. 800 satir tavanini asan YENI dosya

Kullanim: python3 scripts/preflight.py [--selftest] [--gates] [--quiet]
Cikis kodu: 0 temiz, 1 bulgu var.
"""
from __future__ import annotations

import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
JAVA = ROOT / "src/android/app/src/main/java/com/openminis/app"
TEST = ROOT / "src/android/app/src/test/java/com/openminis/app"
NEW_FILE_CAP = 800
OPEN = "/" + "*"
CLOSE = "*" + "/"


# ---------------------------------------------------------------- tokenizer

def _skip_line_comment(s: str, i: int, n: int) -> int:
    j = s.find("\n", i)
    return n if j < 0 else j


def _skip_block_comment(s: str, i: int, n: int, nested_out: list | None = None) -> int:
    depth, i = 1, i + 2
    while i < n and depth > 0:
        if s.startswith(OPEN, i):
            depth += 1
            if depth == 2 and nested_out is not None:
                nested_out.append(i)
            i += 2
        elif s.startswith(CLOSE, i):
            depth -= 1
            i += 2
        else:
            i += 1
    return i


def _skip_raw_string(s: str, i: int, n: int) -> int:
    pos = s.find('"""', i + 3)
    if pos < 0:
        return n
    while pos + 3 < n and s[pos + 3] == '"':
        pos += 1
    return min(n, pos + 3)


def _skip_template(s: str, i: int, n: int) -> int:
    """i, '${' sonrasi '{' konumunda. Okunabilir suslu kapanisa kadar atlar."""
    depth, i = 1, i + 1
    while i < n and depth > 0:
        if s.startswith(OPEN, i):
            i = _skip_block_comment(s, i, n)
        elif s.startswith("//", i):
            i = _skip_line_comment(s, i, n)
        elif s.startswith('"""', i):
            i = _skip_raw_string(s, i, n)
        elif s[i] == '"':
            i = _skip_string(s, i, n)
        elif s[i] == "'":
            i = _skip_char(s, i, n)
        elif s[i] == "`":
            j = s.find("`", i + 1)
            i = n if j < 0 else j + 1
        elif s[i] == "{":
            depth += 1
            i += 1
        elif s[i] == "}":
            depth -= 1
            i += 1
        else:
            i += 1
    return i


def _skip_string(s: str, i: int, n: int) -> int:
    """i, '"' konumunda. ${...} sablonlarini (ic ice tirnaklar dahil) atlar."""
    j = i + 1
    while j < n:
        c = s[j]
        if c == "\\":
            j += 2
        elif c == '"':
            return j + 1
        elif c == "$" and j + 1 < n and s[j + 1] == "{":
            j = _skip_template(s, j + 1, n)
        else:
            j += 1
    return n


def _skip_char(s: str, i: int, n: int) -> int:
    j = i + 1
    while j < n and s[j] != "'":
        j += 2 if s[j] == "\\" else 1
    return min(n, j + 1)


def strip_kotlin(src: str) -> tuple[str, list]:
    """(kod, ic_ice_yorum_konumlari) — string/char/yorum yerine bosluk (satirlar korunur)."""
    n = len(src)
    i = 0
    buf = []
    nested: list = []
    while i < n:
        if src.startswith(OPEN, i):
            j = _skip_block_comment(src, i, n, nested)
            buf.append(re.sub(r"[^\n]", " ", src[i:j]))
            i = j
        elif src.startswith("//", i):
            j = _skip_line_comment(src, i, n)
            buf.append(" " * (j - i))
            i = j
        elif src.startswith('"""', i):
            j = _skip_raw_string(src, i, n)
            buf.append('"' + "\n" * src.count("\n", i, j))
            i = j
        elif src[i] == '"':
            j = _skip_string(src, i, n)
            buf.append('""' + "\n" * src.count("\n", i, j))
            i = j
        elif src[i] == "'":
            j = _skip_char(src, i, n)
            buf.append("''")
            i = j
        elif src[i] == "`":
            j = src.find("`", i + 1)
            j = n if j < 0 else j + 1
            buf.append("``" + "\n" * src.count("\n", i, j))
            i = j
        else:
            buf.append(src[i])
            i += 1
    return "".join(buf), nested


# ------------------------------------------------------------------ checks

def check_nested(src: str) -> list:
    code, nested = strip_kotlin(src)
    out = []
    for off in nested[:5]:
        line = code.count("\n", 0, off) + 1
        out.append(f"blok yorum icinde '{OPEN}' (ic ice yorum) — satir {line}")
    return out


def check_braces(src: str) -> str | None:
    code, _ = strip_kotlin(src)
    depth = 0
    for idx, ch in enumerate(code):
        if ch == "{":
            depth += 1
        elif ch == "}":
            depth -= 1
            if depth < 0:
                return f"fazla '}}' (satir {code.count(chr(10), 0, idx) + 1})"
    if depth > 0:
        return f"{depth} kapanmamis '{{'"
    return None


def check_package(src: str, path: Path, base: Path) -> str | None:
    m = re.search(r"^\s*package\s+([\w.]+)", src, re.M)
    if not m:
        return "package satiri yok"
    pkg = m.group(1)
    rel = path.relative_to(base).parent
    expected = "com.openminis.app" + ("." + ".".join(rel.parts) if rel.parts else "")
    if pkg != expected:
        return f"package {pkg} != dizin {expected}"
    return None


def m3icon_pairs() -> set:
    f = JAVA / "ui/theme/M3Icons.kt"
    if not f.exists():
        return set()
    txt = f.read_text(encoding="utf-8", errors="ignore")
    return set(re.findall(r"Icons\.Filled\.(\w+)\s+to\s+Icons\.Outlined", txt))


def check_m3icons(src: str, pairs: set) -> list:
    errs = []
    for m in re.finditer(r"m3Icon\(Icons\.Filled\.(\w+)\)", src):
        if m.group(1) not in pairs:
            line = src.count("\n", 0, m.start()) + 1
            errs.append(f"m3Icon(Icons.Filled.{m.group(1)}) M3Icons.iconPairs'te yok (satir {line})")
    return errs


def scan_file(path: Path, base: Path, pairs: set) -> list:
    src = path.read_text(encoding="utf-8", errors="ignore")
    rel = str(path.relative_to(ROOT))
    out = []
    for e in check_nested(src):
        out.append((rel, e))
    b = check_braces(src)
    if b:
        out.append((rel, b))
    p = check_package(src, path, base)
    if p:
        out.append((rel, p))
    for e in check_m3icons(src, pairs):
        out.append((rel, e))
    return out


def run_gates() -> int:
    names = [
        "check_architecture_policy", "check_string_refs", "check_cjk_literals",
        "check_thinking_displayname_ui", "check_tool_execution_contract",
        "check_tool_title_and_budget_contract", "check_announced_tools",
        "check_risk_policy_parity", "check_no_tracked_keystore", "check_schema_drift",
    ]
    bad = 0
    for nm in names:
        r = subprocess.run([sys.executable, str(ROOT / "scripts/ci" / f"{nm}.py")],
                           cwd=ROOT, capture_output=True, text=True, timeout=120)
        if r.returncode != 0:
            bad += 1
            print(f"[gate] {nm} FAILED\n{(r.stdout + r.stderr).strip()[:600]}")
    print(f"preflight --gates: {len(names) - bad}/{len(names)} yesil")
    return 1 if bad else 0


def run(quiet: bool = False) -> int:
    pairs = m3icon_pairs()
    findings = []
    for path in sorted(list(JAVA.rglob("*.kt")) + list(TEST.rglob("*.kt"))):
        base = JAVA if JAVA in path.parents else TEST
        findings.extend(scan_file(path, base, pairs))
    try:
        changed = subprocess.run(
            ["git", "diff", "--name-only", "--diff-filter=A", "origin/main...HEAD"],
            cwd=ROOT, capture_output=True, text=True, timeout=20,
        ).stdout.split()
        for rel in changed:
            if rel.endswith(".kt") and ("/main/" in rel or "/test/" in rel):
                n = len((ROOT / rel).read_text(encoding="utf-8", errors="ignore").splitlines())
                if n > NEW_FILE_CAP:
                    findings.append((rel, f"{n} satir > {NEW_FILE_CAP} (yeni dosya tavani)"))
    except Exception:
        pass
    if findings or not quiet:
        for rel, msg in findings:
            print(f"{rel}: {msg}")
        print(f"preflight: {len(findings)} bulgu")
    return 1 if findings else 0


def selftest() -> int:
    checks = []
    checks.append(bool(check_nested('/** bkz. https://user@host -> https://***@host. */\nfun f() {}\n')))
    checks.append(bool(check_braces("fun f() {\n  if (true) {}\n")))
    checks.append(bool(check_braces("fun f() {}\n}\n")))
    checks.append(bool(check_package(" package a.b\nfun f() {}\n",
                                     ROOT / "src/android/app/src/main/java/com/openminis/app/x/y.kt", JAVA)))
    checks.append(bool(check_m3icons("val i = m3Icon(Icons.Filled.PlayCircle)\n", {"PlayCircleFilled"})))
    checks.append(check_braces('fun f() { val s = """{ { {""" }\n') is None)
    checks.append(not check_nested('fun f() { val s = "https://***@" }\n'))
    # sablonlu dize icinde ic ice tirnak (gercek kod deseni)
    checks.append(check_braces('fun f() { val s = "[image ${c.optString("mimeType", "image/*")}]" }\n') is None)
    # geri-tirnakli tanim adinda kesme isareti
    checks.append(check_braces("fun `caller's line`() {\n}\n") is None)
    ok = sum(1 for c in checks if c)
    print(f"selftest: {ok}/{len(checks)} ok")
    return 0 if ok == len(checks) else 1


if __name__ == "__main__":
    if "--selftest" in sys.argv:
        sys.exit(selftest())
    if "--gates" in sys.argv:
        sys.exit(run_gates())
    sys.exit(run(quiet="--quiet" in sys.argv))
