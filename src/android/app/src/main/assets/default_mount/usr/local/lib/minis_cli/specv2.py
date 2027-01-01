"""minis CLI — SPEC v2 alanları: `flags`, `mutating`, `jsonSchema`.

[cli-01-sozlesme] Sözleşme: cli-araci-atolye/02-sozlesme/01-komut-katalogu-v2.md §2.
Tek kayıt SPEC'tir; bu modül yalnız türetilmiş alanları sağlar (SPEC'te açık
değer varsa o kazanır — `envelope.help_payload` öyle bakar).
"""
from __future__ import annotations

# Her komutun kabul ettiği ortak bayraklar (global olanlar dahil).
COMMON_FLAGS = ["--json", "--lang", "--quiet", "--color"]

# Grup → ek bayraklar.
GROUP_FLAGS: dict[str, list[str]] = {
    "core": ["--json-legacy", "--yes", "--timeout", "--cwd", "--dry-run"],
    "automation": ["--dry-run", "--yes", "--timeout"],
    "observability": ["--since", "--limit"],
    "ai": ["--model"],
    "iac": ["--dry-run", "--yes", "--cwd"],
    "remote": ["--timeout", "--cwd"],
    "smart": ["--timeout"],
    "security": ["--yes", "--json-legacy"],
    "fork": ["--dry-run", "--yes"],
    "tui": [],
    "ecosystem": [],
    "accessibility": [],
}

# Adı bilinen komutlar için özel bayraklar (grup varsayılanını geçersiz kılar).
COMMAND_FLAGS: dict[str, list[str]] = {
    "exec": ["--dry-run", "--yes", "--timeout", "--cwd", "--no-audit", "--json"],
    "run": ["--timeout", "--cwd", "--json"],
    "doctor": ["--json", "--fix"],
    "restore": ["--dry-run", "--yes", "--json"],
    "bench": ["--json", "--runs", "--command"],
    "capabilities": ["--json"],
    "plugins": ["--json"],
}

# Değiştirici komutlar: `--dry-run` zorunlu destekli olmalı (sözleşme §2).
MUTATING: set[str] = {
    "apply", "init", "restore", "sync", "release", "exec", "run", "cron", "watch",
    "record", "replay", "script", "secret", "policy", "user", "alias", "pkg",
    "fleet", "tunnel", "push", "pull", "install", "uninstall", "mcp",
}

# `--json` dönen `data` şeması (hafif; tam JSON Schema değil, alan adları).
JSON_SCHEMA: dict[str, dict] = {
    "status": {"type": "object", "keys": [
        "cli", "version", "lang", "home", "host", "bridges", "metrics", "audit", "user",
        "sandbox", "plugins", "cron", "disk", "policy", "commands"]},
    "capabilities": {"type": "object", "keys": ["commands", "groups", "version", "features"]},
    "doctor": {"type": "object", "keys": ["ok", "checks", "summary"]},
    "plugins": {"type": "object", "keys": ["plugins", "count"]},
    "bench": {"type": "object", "keys": ["runs", "p50_ms", "p95_ms", "count"]},
    "restore": {"type": "object", "keys": ["restored", "from", "target"]},
    "help": {"type": "object", "keys": [
        "name", "group", "en", "tr", "examples", "mistakes", "flags", "mutating", "jsonSchema"]},
}


def default_flags(name: str) -> list[str]:
    if name in COMMAND_FLAGS:
        return list(COMMAND_FLAGS[name])
    return list(COMMON_FLAGS)


def is_mutating(name: str) -> bool:
    return name in MUTATING


def json_schema(name: str) -> dict:
    return JSON_SCHEMA.get(name, {"type": "object"})
