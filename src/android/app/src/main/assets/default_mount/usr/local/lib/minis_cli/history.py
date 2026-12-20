"""minis history / completion — kalıcı geçmiş, bulanık arama, bağlamsal tamamlama."""
from __future__ import annotations

import os
import re
import sys
from collections import Counter
from pathlib import Path

from . import core as C

MAX_HISTORY = 5000


def history_path() -> Path:
    return C.subdir("history") / "history.jsonl"


def record(command: str, exit_code: int = 0, duration_ms: float = 0.0, **extra) -> None:
    cmd = (command or "").strip()
    if not cmd:
        return
    path = history_path()
    rows = C.read_jsonl(path)
    if rows and rows[-1].get("cmd") == cmd and extra.get("source", "cli") == "cli":
        # aynı komutun ardışık tekrarını tekilleştir
        rows[-1]["ts"] = C.now_ms()
        rows[-1]["count"] = int(rows[-1].get("count", 1)) + 1
        rows[-1]["exit"] = int(exit_code)
    else:
        entry = {"ts": C.now_ms(), "cmd": cmd, "exit": int(exit_code),
                 "ms": round(float(duration_ms), 1), "cwd": os.getcwd()}
        entry.update(extra)
        rows.append(entry)
    rows = rows[-MAX_HISTORY:]
    tmp = path.with_suffix(".tmp")
    tmp.write_text("\n".join(C.json.dumps(r, ensure_ascii=False) for r in rows) + "\n", encoding="utf-8")
    os.replace(tmp, path)


def load_history() -> list[dict]:
    return [r for r in C.read_jsonl(history_path()) if isinstance(r, dict) and r.get("cmd")]


def fuzzy_score(query: str, text: str) -> int | None:
    """Alt-dizi bulanıklık puanı; eşleşmezse None. Kısa/başta eşleşme daha yüksek."""
    q = query.lower().strip()
    t = text.lower()
    if not q:
        return 0
    if q in t:
        return 1000 - t.index(q) * 2 + (200 if t.startswith(q) else 0)
    pos = 0
    score = 0
    last = -1
    for ch in q:
        idx = t.find(ch, pos)
        if idx < 0:
            return None
        if last >= 0 and idx == last + 1:
            score += 8
        elif last >= 0:
            score -= min(6, idx - last - 1)
        if idx == 0:
            score += 12
        pos = idx + 1
        last = idx
    return score - len(t) // 10


def search(query: str, rows: list[dict] | None = None, limit: int = 20) -> list[dict]:
    rows = rows if rows is not None else load_history()
    scored = []
    for r in rows:
        s = fuzzy_score(query, r.get("cmd", ""))
        if s is not None:
            scored.append((s, r))
    scored.sort(key=lambda x: (x[0], x[1].get("ts", 0)), reverse=True)
    return [r for _, r in scored[:limit]]


def frequent(rows: list[dict] | None = None, limit: int = 15) -> list[tuple[str, int]]:
    rows = rows if rows is not None else load_history()
    counts = Counter()
    for r in rows:
        counts[r.get("cmd", "")] += int(r.get("count", 1))
    return [(c, n) for c, n in counts.most_common(limit) if c]


def sequences(rows: list[dict] | None = None, min_count: int = 2) -> list[dict]:
    """Geçmişte sık tekrarlanan 2-4 adımlı komut dizilerini çıkarır (learn/suggest)."""
    rows = rows if rows is not None else load_history()
    cmds = [r.get("cmd", "") for r in rows]
    found: dict[tuple, int] = {}
    for n in (2, 3, 4):
        for i in range(len(cmds) - n + 1):
            gram = tuple(cmds[i:i + n])
            if len(set(gram)) == 1:
                continue
            found[gram] = found.get(gram, 0) + 1
    out = []
    for gram, cnt in sorted(found.items(), key=lambda kv: (kv[1], len(kv[0])), reverse=True):
        if cnt < min_count:
            continue
        # daha uzun dizinin içinde geçen kısa diziyi ele
        if any(g != gram and len(g) > len(gram) and cnt <= c and
               any(g[i:i + len(gram)] == gram for i in range(len(g) - len(gram) + 1))
               for g, c in found.items()):
            continue
        out.append({"steps": list(gram), "count": cnt})
        if len(out) >= 20:
            break
    return out


def _mcp_names() -> list[str]:
    for p in (Path("/var/minis/mcp-servers/servers.json"),):
        data = C.read_json(p, None)
        if isinstance(data, dict):
            servers = data.get("mcpServers") or data.get("servers") or {}
            if isinstance(servers, dict):
                return sorted(servers.keys())
    return []


def _skill_names() -> list[str]:
    out = set()
    for base in (Path("/var/minis/skills"), C.home() / "skills"):
        try:
            for d in base.iterdir():
                if d.is_dir():
                    out.add(d.name)
        except Exception:
            pass
    return sorted(out)


def _workspace_files(prefix: str = "/var/minis/workspace") -> list[str]:
    out = []
    try:
        for p in Path(prefix).glob("*"):
            out.append(str(p) + ("/" if p.is_dir() else ""))
    except Exception:
        pass
    return out[:200]


def _sandbox_commands() -> list[str]:
    """PATH üzerindeki minis-*/android-* ve ortak komutlar."""
    out = set()
    for d in os.environ.get("PATH", "").split(os.pathsep):
        try:
            for name in os.listdir(d):
                if name.startswith(("minis-", "android-")):
                    out.add(name)
        except Exception:
            pass
    return sorted(out)


def complete_context(prefix: str, words: list[str]) -> list[str]:
    """Bağlamsal adaylar: alt komutlar, alias'lar, MCP sunucuları, skill'ler, workspace, PATH."""
    prefix = prefix or ""
    head = words[0] if words else ""
    cands: list[str] = []
    if not words or len(words) == 1:
        from .commands import SPEC  # geç döngü
        cands += [k for k in SPEC.keys()]
        cands += ["help", "version", "completion", "lang", "palette"]
    if head == "mcp" and len(words) == 2:
        cands += _mcp_names() + ["list", "call", "up", "down", "restart", "status"]
    if head in ("skill", "skills") and len(words) == 2:
        cands += _skill_names()
    if head == "alias" and len(words) == 3:
        from .aliases import alias_names
        cands += alias_names()
    if head == "policy" and len(words) == 2:
        cands += ["show", "check", "set", "reset", "violations"]
    if head == "secret" and len(words) == 2:
        cands += ["set", "get", "list", "rm", "import-env", "export-env", "run"]
    if head == "user" and len(words) == 2:
        cands += ["add", "list", "rm", "role"]
    if head == "raw" and len(words) == 2:
        cands += ["login", "logout", "status", "deploy", "queue", "logs", "disable", "enable"]
    if head == "ci" and len(words) == 2:
        cands += ["status", "trigger", "watch", "logs"]
    if head == "release" and len(words) == 2:
        cands += ["show", "notes", "channel"]
    if head == "mcp" and len(words) >= 3 and words[1] == "call":
        pass
    if prefix.startswith("/var/minis") or (prefix.endswith("/")):
        cands += _workspace_files()
    cands += _sandbox_commands()
    uniq = sorted(set(c for c in cands if c))
    if not prefix:
        return uniq
    return [c for c in uniq if c.startswith(prefix) or (fuzzy_score(prefix, c) or -1) > 60][:60]


def cmd_history(args: list[str]) -> int:
    sub = args[0] if args else "list"
    if sub in ("-h", "--help", "help"):
        print(C.L(
            "minis history — persistent command history with fuzzy search\n\n"
            "  minis history list [--limit N]\n"
            "  minis history search <query>       (Ctrl+R style fuzzy match)\n"
            "  minis history pin <#id|query>      (pin a command)\n"
            "  minis history pinned\n"
            "  minis history stats\n"
            "  minis history clear\n",
            "minis history — bulanık aramalı kalıcı komut geçmişi\n\n"
            "  minis history list [--limit N]\n"
            "  minis history search <sorgu>       (Ctrl+R tarzı bulanık eşleşme)\n"
            "  minis history pin <#id|sorgu>      (komutu sabitle)\n"
            "  minis history pinned\n"
            "  minis history stats\n"
            "  minis history clear\n"))
        return 0
    rows = load_history()
    if sub == "list":
        limit = C.safe_int(C.pop_opt(args, "--limit", "-n"), 30) or 30
        for i, r in enumerate(rows[-limit:]):
            idx = len(rows) - min(limit, len(rows)) + i
            mark = C.c("✓", "green") if int(r.get("exit", 0)) == 0 else C.c("✗", "red")
            pin = C.c("★", "yellow") if r.get("pinned") else " "
            print(f"{pin} {C.c('#' + str(idx), 'dim'):>6} {mark} {C.truncate(r.get('cmd', ''), 100)}")
        if not rows:
            print(C.L("history is empty", "geçmiş boş"))
        return 0
    if sub == "search":
        q = " ".join(args[1:]).strip()
        if not q:
            print(C.L("usage: minis history search <query>", "kullanım: minis history search <sorgu>"))
            return 2
        hits = search(q, rows)
        if C.want_json():
            C.emit({"query": q, "hits": hits})
        elif not hits:
            print(C.L("no matches", "eşleşme yok"))
        else:
            for r in hits:
                print(f"  {C.truncate(r.get('cmd', ''), 110)}  {C.c(C.iso(r.get('ts')), 'dim')}")
        return 0
    if sub == "pin":
        q = " ".join(args[1:]).strip()
        if not q:
            print(C.L("usage: minis history pin <query>", "kullanım: minis history pin <sorgu>"))
            return 2
        hits = search(q, rows, limit=1)
        if not hits:
            print(C.L("no match to pin", "sabitlenecek eşleşme yok"))
            return 1
        target = hits[0].get("cmd")
        for r in rows:
            if r.get("cmd") == target:
                r["pinned"] = True
        _save(rows)
        print(C.L(f"pinned: {target}", f"sabitlendi: {target}"))
        return 0
    if sub == "pinned":
        pins = [r for r in rows if r.get("pinned")]
        if C.want_json():
            C.emit({"pinned": pins})
        else:
            for r in pins:
                print(f"  ★ {r.get('cmd')}")
            if not pins:
                print(C.L("no pinned commands", "sabitlenmiş komut yok"))
        return 0
    if sub == "stats":
        ok = sum(1 for r in rows if int(r.get("exit", 0)) == 0)
        total_ms = sum(float(r.get("ms", 0)) for r in rows)
        payload = {"entries": len(rows), "success": ok, "failed": len(rows) - ok,
                   "total_ms": round(total_ms, 1), "unique": len({r.get("cmd") for r in rows})}
        if C.want_json():
            C.emit(payload)
        else:
            print(C.L(
                f"{payload['entries']} entries · {payload['unique']} unique · {ok} ok / {len(rows) - ok} failed · total {C.human_ms(total_ms)}",
                f"{payload['entries']} kayıt · {payload['unique']} tekil · {ok} başarılı / {len(rows) - ok} hatalı · toplam {C.human_ms(total_ms)}"))
        return 0
    if sub == "clear":
        _save([])
        print(C.L("history cleared", "geçmiş temizlendi"))
        return 0
    print(C.L(f"unknown history subcommand: {sub}", f"bilinmeyen history alt komutu: {sub}"))
    return 2


def _save(rows: list[dict]) -> None:
    path = history_path()
    tmp = path.with_suffix(".tmp")
    tmp.write_text("\n".join(C.json.dumps(r, ensure_ascii=False) for r in rows) + "\n", encoding="utf-8")
    os.replace(tmp, path)


def cmd_completion(args: list[str]) -> int:
    """Kabuk tamamlama: `minis completion bash` betiği yazar; `--candidates` adayları listeler."""
    if not args or args[0] in ("-h", "--help", "help"):
        print(C.L(
            "minis completion — contextual completion for bash/zsh\n\n"
            "  minis completion bash            (prints a bash completion script)\n"
            "  minis completion --candidates [words...] [--prefix P]\n"
            "  source <(minis completion bash)   then type: minis <TAB>\n",
            "minis completion — bash/zsh için bağlamsal tamamlama\n\n"
            "  minis completion bash            (bash tamamlama betiği yazar)\n"
            "  minis completion --candidates [kelimeler...] [--prefix P]\n"
            "  source <(minis completion bash)   sonra: minis <TAB>\n"))
        return 0
    if args[0] == "bash":
        print(_BASH_SCRIPT)
        return 0
    if args[0] == "zsh":
        print(_ZSH_SCRIPT)
        return 0
    if args[0] == "--candidates":
        prefix = C.pop_opt(args, "--prefix", default="") or ""
        words = [a for a in args[1:] if not a.startswith("--")]
        for w in complete_context(prefix, words):
            print(w)
        return 0
    print(C.L(f"unknown completion target: {args[0]}", f"bilinmeyen tamamlama hedefi: {args[0]}"))
    return 2


_BASH_SCRIPT = r'''# minis bash completion — source <(minis completion bash)
_minis_complete() {
  local cur prev words cword
  cur="${COMP_WORDS[COMP_CWORD]}"
  local out
  out=$(minis completion --candidates --prefix "$cur" "${COMP_WORDS[@]:1:COMP_CWORD-1}" 2>/dev/null)
  COMPREPLY=( $(compgen -W "$out" -- "$cur") )
}
complete -o default -F _minis_complete minis
'''

_ZSH_SCRIPT = r'''#compdef minis
# minis zsh completion — source <(minis completion zsh)
_minis_zsh() {
  local -a words
  words=(${(z)BUFFER})
  local out
  out=("${(@f)$(minis completion --candidates --prefix "${words[-1]}" "${words[2,-2]}" 2>/dev/null)}")
  _describe 'minis' out
}
compdef _minis_zsh minis
'''


def interactive_search(rows: list[dict]) -> None:
    """TTY'de basit Ctrl+R benzeri döngü: sorgu yaz, en iyi eşleşme göster, Enter seç."""
    if not os.isatty(0) or not os.isatty(1):
        print(C.L("interactive search needs a TTY; use: minis history search <query>",
                  "etkileşimli arama TTY ister; kullanın: minis history search <sorgu>"))
        return
    q = ""
    while True:
        hits = search(q, rows, limit=8) if q else rows[-8:][::-1]
        sys.stdout.write("\033[2J\033[H" + C.c(C.L("fuzzy history (Enter=run, Ctrl+C=cancel)", "bulanık geçmiş (Enter=çalıştır, Ctrl+C=iptal)"), "dim") + "\n")
        sys.stdout.write("> " + q + "\n\n")
        for i, r in enumerate(hits):
            sys.stdout.write(("[ ] " if i else "[>] ") + r.get("cmd", "") + "\n")
        sys.stdout.flush()
        try:
            ch = sys.stdin.read(1)
        except KeyboardInterrupt:
            return
        if ch in ("\n", "\r"):
            if hits:
                os.execvp("bash", ["bash", "-lc", hits[0]["cmd"]])
            return
        if ch in ("\x7f", "\b"):
            q = q[:-1]
        elif ch == "\x03":
            print()
            return
        elif ch.isprintable():
            q += ch
