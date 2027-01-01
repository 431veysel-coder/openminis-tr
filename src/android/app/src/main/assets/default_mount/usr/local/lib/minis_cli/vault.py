"""minis secret — şifreli yerel sır kasası (stream + HMAC-SHA256, stdlib)."""
from __future__ import annotations

import hashlib
import hmac
import json
import os
import re
import stat
import sys
from pathlib import Path

from . import core as C

MAGIC = b"MINISVAULT1\n"
MAGIC2 = b"MINISVAULT2\n"
KDF_ITER = 200_000
NAME_RE = re.compile(r"^[A-Za-z_][A-Za-z0-9_.-]{0,63}$")


def key_path() -> Path:
    return C.subdir("vault") / "vault.key"


def vault_path() -> Path:
    return C.subdir("vault") / "vault.bin"


def _master_key() -> bytes:
    env = os.environ.get("MINIS_VAULT_KEY")
    if env:
        return hashlib.sha256(env.encode("utf-8")).digest()
    kp = key_path()
    if kp.exists():
        try:
            raw = kp.read_bytes()
            if len(raw) >= 32:
                return raw[:32]
        except Exception:
            pass
    key = os.urandom(32)
    kp.parent.mkdir(parents=True, exist_ok=True)
    fd = os.open(kp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
    with os.fdopen(fd, "wb") as f:
        f.write(key)
    os.chmod(kp, 0o600)
    return key


def _keystream(key: bytes, nonce: bytes, length: int) -> bytes:
    out = bytearray()
    counter = 0
    while len(out) < length:
        out += hashlib.sha256(key + nonce + counter.to_bytes(8, "big")).digest()
        counter += 1
    return bytes(out[:length])


def _encrypt(key: bytes, plaintext: bytes) -> bytes:
    nonce = os.urandom(16)
    enc_key = hashlib.sha256(b"enc" + key).digest()
    mac_key = hashlib.sha256(b"mac" + key).digest()
    ct = bytes(a ^ b for a, b in zip(plaintext, _keystream(enc_key, nonce, len(plaintext))))
    tag = hmac.new(mac_key, nonce + ct, hashlib.sha256).digest()
    return MAGIC + nonce + tag + ct


def _decrypt(key: bytes, blob: bytes) -> bytes:
    if not blob.startswith(MAGIC) or len(blob) < len(MAGIC) + 48:
        raise ValueError("vault format")
    body = blob[len(MAGIC):]
    nonce, tag, ct = body[:16], body[16:48], body[48:]
    enc_key = hashlib.sha256(b"enc" + key).digest()
    mac_key = hashlib.sha256(b"mac" + key).digest()
    want = hmac.new(mac_key, nonce + ct, hashlib.sha256).digest()
    if not hmac.compare_digest(tag, want):
        raise ValueError("vault authentication failed (wrong key or tampered file)")
    return bytes(a ^ b for a, b in zip(ct, _keystream(enc_key, nonce, len(ct))))


def _derive_v2(key: bytes, salt: bytes) -> tuple[bytes, bytes]:
    # [T-cli-00-guvenlik] PBKDF2-HMAC-SHA256 ile enc/mac anahtarları (stdlib).
    enc = hashlib.pbkdf2_hmac("sha256", key, salt + b"enc", KDF_ITER, 32)
    mac = hashlib.pbkdf2_hmac("sha256", key, salt + b"mac", KDF_ITER, 32)
    return enc, mac


def encrypt_v2(key: bytes, plaintext: bytes) -> bytes:
    salt = os.urandom(16)
    nonce = os.urandom(16)
    enc_key, mac_key = _derive_v2(key, salt)
    ct = bytes(a ^ b for a, b in zip(plaintext, _keystream(enc_key, nonce, len(plaintext))))
    tag = hmac.new(mac_key, salt + nonce + ct, hashlib.sha256).digest()
    return MAGIC2 + salt + nonce + tag + ct


def decrypt_v2(key: bytes, blob: bytes) -> bytes:
    body = blob[len(MAGIC2):]
    salt, nonce, tag, ct = body[:16], body[16:32], body[32:64], body[64:]
    enc_key, mac_key = _derive_v2(key, salt)
    want = hmac.new(mac_key, salt + nonce + ct, hashlib.sha256).digest()
    if not hmac.compare_digest(tag, want):
        raise ValueError("vault authentication failed (wrong key or tampered file)")
    return bytes(a ^ b for a, b in zip(ct, _keystream(enc_key, nonce, len(ct))))


def _decode(key: bytes, blob: bytes) -> bytes:
    """v2 ya da eski v1 biçimini okur."""
    if blob.startswith(MAGIC2):
        return decrypt_v2(key, blob)
    return _decrypt(key, blob)


def load_secrets() -> dict:
    p = vault_path()
    if not p.exists():
        return {}
    data = _decode(_master_key(), p.read_bytes())
    obj = C.parse_json_output(data.decode("utf-8"))
    return obj if isinstance(obj, dict) else {}


def save_secrets(sec: dict) -> None:
    p = vault_path()
    blob = encrypt_v2(_master_key(), json.dumps(sec, ensure_ascii=False, sort_keys=True).encode("utf-8"))
    p.parent.mkdir(parents=True, exist_ok=True)
    tmp = p.with_suffix(".tmp")
    fd = os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
    with os.fdopen(fd, "wb") as f:
        f.write(blob)
        f.flush()
        os.fsync(f.fileno())
    os.replace(tmp, p)
    os.chmod(p, 0o600)


def get_secret(name: str) -> str | None:
    sec = load_secrets()
    if name in sec:
        return sec[name].get("value")
    # ortam değişkeni yedeği
    v = os.environ.get(name)
    return v


def set_secret(name: str, value: str, note: str | None = None) -> None:
    sec = load_secrets()
    sec[name] = {"value": value, "note": note or "", "updated": C.now_ms()}
    save_secrets(sec)


def delete_secret(name: str) -> bool:
    sec = load_secrets()
    if name in sec:
        del sec[name]
        save_secrets(sec)
        return True
    return False


def redact(text: str) -> str:
    """Bilinen sır değerlerini metinden maskeler."""
    if not text:
        return text
    try:
        sec = load_secrets()
    except Exception:
        return text
    out = text
    for name, rec in sec.items():
        val = rec.get("value") or ""
        if len(val) >= 6 and val in out:
            out = out.replace(val, f"«secret:{name}»")
    return out


def cmd_secret(args: list[str]) -> int:
    sub = args[0] if args else "list"
    if sub in ("-h", "--help", "help"):
        print(C.L(
            "minis secret — encrypted local vault (AES-less stream + HMAC-SHA256, stdlib)\n\n"
            "  minis secret set NAME [--note TXT]      (value from stdin or prompt)\n"
            "  minis secret get NAME [--quiet]         (prints value; use $(minis secret get NAME))\n"
            "  minis secret list [--json]              (names only, never values)\n"
            "  minis secret rm NAME\n"
            "  minis secret import-env FILE            (load KEY=VALUE lines)\n"
            "  minis secret export-env [--out FILE]    (masked preview unless --reveal)\n"
            "  minis secret run --env NAME=NAME -- cmd...   (inject as env vars)\n"
            "Vault key: ~/.minis/vault/vault.key (0600) or $MINIS_VAULT_KEY.\n",
            "minis secret — şifreli yerel kasa (akış şifreleme + HMAC-SHA256, stdlib)\n\n"
            "  minis secret set AD [--note METİN]      (değer stdin veya istemden)\n"
            "  minis secret get AD [--quiet]           (değeri yazdırır; $(minis secret get AD))\n"
            "  minis secret list [--json]              (yalnız adlar, değer asla)\n"
            "  minis secret rm AD\n"
            "  minis secret import-env DOSYA           (KEY=VALUE satırlarını yükler)\n"
            "  minis secret export-env [--out DOSYA]   (--reveal yoksa maskeli önizleme)\n"
            "  minis secret run --env AD=AD -- komut...   (ortam değişkeni olarak enjekte eder)\n"
            "Kasa anahtarı: ~/.minis/vault/vault.key (0600) veya $MINIS_VAULT_KEY.\n"))
        return 0
    if sub == "set":
        name = args[1] if len(args) > 1 else ""
        if not NAME_RE.match(name):
            print(C.L("invalid secret name", "geçersiz sır adı"))
            return 2
        note = C.pop_opt(args, "--note")
        val = C.pop_opt(args, "--value")
        if val is None:
            if not os.isatty(0):
                val = sys.stdin.read().rstrip("\n")
            else:
                import getpass
                val = getpass.getpass(C.L(f"value for {name}: ", f"{name} için değer: "))
        if not val:
            print(C.L("empty value", "boş değer"))
            return 2
        set_secret(name, val, note)
        print(C.L(f"stored {name} (encrypted)", f"{name} saklandı (şifreli)"))
        return 0
    if sub == "get":
        name = args[1] if len(args) > 1 else ""
        val = get_secret(name)
        if val is None:
            print(C.L(f"no such secret: {name}", f"sır bulunamadı: {name}"))
            return 1
        if C.want_json():
            C.emit({"name": name, "value": val})
        else:
            print(val)
        return 0
    if sub == "list":
        sec = load_secrets()
        names = sorted(sec.keys())
        if C.want_json():
            C.emit({"secrets": [{"name": n, "note": sec[n].get("note", ""), "updated": sec[n].get("updated")} for n in names], "count": len(names)})
            return 0
        if not names:
            print(C.L("vault is empty", "kasa boş"))
        for n in names:
            print(f"  {n:<28} {C.c(sec[n].get('note', ''), 'dim')}")
        return 0
    if sub == "rm" or sub == "delete":
        name = args[1] if len(args) > 1 else ""
        ok = delete_secret(name)
        print(C.L(f"removed {name}" if ok else "no such secret", f"{name} silindi" if ok else "sır bulunamadı"))
        return 0 if ok else 1
    if sub == "import-env":
        path = args[1] if len(args) > 1 else ""
        if not path or not Path(path).is_file():
            print(C.L("file not found", "dosya bulunamadı"))
            return 2
        n = 0
        for line in Path(path).read_text(encoding="utf-8").splitlines():
            line = line.strip()
            if not line or line.startswith("#") or "=" not in line:
                continue
            k, v = line.split("=", 1)
            k = k.strip().replace("export ", "").strip()
            v = v.strip().strip('"').strip("'")
            if NAME_RE.match(k) and v:
                set_secret(k, v, "imported from " + Path(path).name)
                n += 1
        print(C.L(f"imported {n} secrets", f"{n} sır içe aktarıldı"))
        return 0
    if sub == "export-env":
        sec = load_secrets()
        reveal = C.pop_flag(args, "--reveal")
        out = C.pop_opt(args, "--out", "-o")
        lines = []
        for n in sorted(sec):
            v = sec[n].get("value") or ""
            shown = v if reveal else "********"
            lines.append(f"{n}={shown}")
        text = "\n".join(lines) + ("\n" if lines else "")
        if out:
            Path(out).write_text(text, encoding="utf-8")
            try:
                os.chmod(out, stat.S_IRUSR | stat.S_IWUSR)
            except Exception:
                pass
            print(C.L(f"wrote {len(lines)} entries → {out}", f"{len(lines)} kayıt yazıldı → {out}"))
        else:
            print(text, end="")
        return 0
    if sub == "run":
        mappings = C.pop_multi(args, "--env")
        if "--" in args:
            args = args[args.index("--") + 1:]
        if not args or not mappings:
            print(C.L("usage: minis secret run --env NAME[=SECRET] -- cmd...", "kullanım: minis secret run --env AD[=SIR] -- komut..."))
            return 2
        extra = {}
        for m in mappings:
            if "=" in m:
                var, name = m.split("=", 1)
            else:
                var = name = m
            val = get_secret(name)
            if val is None:
                print(C.L(f"no such secret: {name}", f"sır bulunamadı: {name}"), file=sys.stderr)
                return 1
            extra[var] = val
        rc, out, err = C.run_capture(args, env=C.child_env(extra))
        sys.stdout.write(out)
        sys.stderr.write(err)
        return rc
    print(C.L(f"unknown secret subcommand: {sub}", f"bilinmeyen secret alt komutu: {sub}"))
    return 2


def erase_secret_value(s: str) -> str:
    """Komut satırındaki `$(minis secret get X)` ifadelerini maskeler (audit için)."""
    return re.sub(r"\$\(\s*minis\s+secret\s+get\s+[^)]+\)", "$(minis secret get ***)", s)
