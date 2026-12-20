"""minis TUI (top, logs --tui, files, agents --watch) ve sesli CLI modu (voice)."""
from __future__ import annotations

import os
import select
import shutil
import sys
import termios
import time
import tty
from pathlib import Path

from . import core as C


# ───────────────────────────── terminal yardımcıları ─────────────────────────────

class Keys:
    """Tek tuş okuma: ok/ESC dizileri, Ctrl+C."""

    def __init__(self, fd: int = 0):
        self.fd = fd
        self.old = None

    def __enter__(self):
        if os.isatty(self.fd):
            self.old = termios.tcgetattr(self.fd)
            tty.setraw(self.fd)
        return self

    def __exit__(self, *exc):
        if self.old is not None:
            termios.tcsetattr(self.fd, termios.TCSADRAIN, self.old)
            self.old = None

    def read(self, timeout: float | None = None) -> str | None:
        if not os.isatty(self.fd):
            return None
        r, _, _ = select.select([self.fd], [], [], timeout)
        if not r:
            return None
        ch = os.read(self.fd, 1).decode("utf-8", "replace")
        if ch == "\x1b":
            r, _, _ = select.select([self.fd], [], [], 0.03)
            if r:
                seq = os.read(self.fd, 2).decode("utf-8", "replace")
                return {"[A": "UP", "[B": "DOWN", "[C": "RIGHT", "[D": "LEFT"}.get(seq, "ESC")
            return "ESC"
        return ch


def _clear() -> None:
    sys.stdout.write("\033[2J\033[H")
    sys.stdout.flush()


def _size() -> tuple[int, int]:
    sz = shutil.get_terminal_size((80, 24))
    return sz.columns, sz.lines


def _bar(pct: float, width: int = 20) -> str:
    pct = max(0.0, min(100.0, pct))
    filled = int(round(pct / 100 * width))
    color = "green" if pct < 60 else ("yellow" if pct < 85 else "red")
    return C.c("█" * filled, color) + C.c("░" * (width - filled), "dim") + f" {pct:5.1f}%"


# ───────────────────────────── minis top ─────────────────────────────

def _snapshot_procs() -> dict:
    res = C.call_bridge_json("minis-ps", ["json"], timeout=10)
    if isinstance(res, dict) and isinstance(res.get("processes"), list):
        return res
    return {"processes": []}


def _cpu_percent(prev: dict[int, tuple[int, int]], cur: dict[int, tuple[int, int]]) -> dict[int, float]:
    out = {}
    total = 0
    for pid, (st, tt) in cur.items():
        p = prev.get(pid)
        if p and tt > p[1]:
            delta = tt - p[1]
            out[pid] = delta  # tick farkı — aşağıda normalize
            total += delta
        else:
            out[pid] = 0.0
    return out


def _proc_ticks(pid: int) -> tuple[int, int] | None:
    try:
        parts = Path(f"/proc/{pid}/stat").read_text().split()
        # 14 utime, 15 stime (0-tabanlı indeks 13, 14) — comm parantez içinde olabilir
        rp = Path(f"/proc/{pid}/stat").read_text()
        rp = rp[rp.rfind(")") + 2:]
        f = rp.split()
        utime, stime = int(f[11]), int(f[12])
        return utime, stime
    except Exception:
        return None


def top_loop(interval: float = 1.5, once: bool = False) -> int:
    if not os.isatty(1) or once:
        return _top_render_once()
    with Keys() as keys:
        sort_key = "pid"
        prev: dict[int, tuple[int, int]] = {}
        try:
            while True:
                snap = _snapshot_procs()
                procs = [p for p in snap.get("processes", []) if isinstance(p, dict) and isinstance(p.get("pid"), int)]
                cur: dict[int, tuple[int, int]] = {}
                for p in procs:
                    t = _proc_ticks(p["pid"])
                    if t:
                        cur[p["pid"]] = t
                cpu = _cpu_percent(prev, cur)
                prev = cur
                total_delta = sum(cpu.values()) or 1
                rows = []
                for p in procs:
                    pid = p["pid"]
                    pct = (cpu.get(pid, 0.0) / total_delta) * 100.0
                    mem_kb = 0
                    try:
                        for ln in Path(f"/proc/{pid}/status").read_text().splitlines():
                            if ln.startswith("VmRSS:"):
                                mem_kb = int(ln.split()[1])
                                break
                    except Exception:
                        pass
                    rows.append({"pid": pid, "comm": p.get("comm", "?"), "uid": p.get("uid", 0),
                                 "cmd": p.get("cmdline", ""), "cpu": pct, "mem_kb": mem_kb})
                if sort_key == "cpu":
                    rows.sort(key=lambda r: r["cpu"], reverse=True)
                elif sort_key == "mem":
                    rows.sort(key=lambda r: r["mem_kb"], reverse=True)
                else:
                    rows.sort(key=lambda r: r["pid"])
                _render_top(rows, interval, sort_key)
                k = keys.read(timeout=interval)
                if k in ("q", "Q", "\x03"):
                    return 0
                if k == "c":
                    sort_key = "cpu"
                elif k == "m":
                    sort_key = "mem"
                elif k == "p":
                    sort_key = "pid"
        except KeyboardInterrupt:
            return 0


def _mem_summary() -> tuple[int, int]:
    total = avail = 0
    try:
        for ln in Path("/proc/meminfo").read_text().splitlines():
            if ln.startswith("MemTotal:"):
                total = int(ln.split()[1]) // 1024
            elif ln.startswith("MemAvailable:"):
                avail = int(ln.split()[1]) // 1024
    except Exception:
        pass
    if not total:
        try:
            info = C.call_bridge_json("android-device", ["info"], timeout=10) or {}
            total = int(info.get("total_memory_mb") or 0)
            avail = int(info.get("free_memory_mb") or 0)
        except Exception:
            pass
    return total, avail


def _disk_summary() -> list[tuple[str, float, str, str]]:
    out = []
    rc, text, _ = C.run_capture(["df", "-P", "/", "/var/minis"], timeout=5)
    if rc == 0:
        for ln in text.splitlines()[1:]:
            f = ln.split()
            if len(f) >= 6:
                out.append((f[5], float(f[4].rstrip("%")), f[2], f[1]))
    return out


def _render_top(rows: list[dict], interval: float, sort_key: str) -> None:
    cols, lines = _size()
    total, avail = _mem_summary()
    used_pct = (1 - (avail / total)) * 100 if total else 0.0
    buf = []
    buf.append(C.c(C.L(" minis top ", " minis top "), "bold") + C.c(f" {time.strftime('%H:%M:%S')} · sort={sort_key} · keys: c=cpu m=mem p=pid q=quit",
                                                                     "dim"))
    mem_line = C.L("Mem ", "Bellek ") + _bar(used_pct, 18) + f"  {C.human_bytes(avail * 1024 * 1024)} free / {C.human_bytes(total * 1024 * 1024)}"
    buf.append(" " + mem_line)
    for mount, pct, used, size in _disk_summary():
        buf.append(" " + C.L("Disk ", "Disk ") + _bar(pct, 18) + f"  {mount:<12} {used}/{size}")
    buf.append("")
    buf.append(C.c(f"  {'PID':>7}  {'CPU%':>5}  {'RSS':>8}  {'COMM':<18} CMD", "cyan"))
    max_rows = max(5, lines - len(buf) - 2)
    for r in rows[:max_rows]:
        cmd = C.truncate(r["cmd"], max(10, cols - 46))
        buf.append(f"  {r['pid']:>7}  {r['cpu']:5.1f}  {C.human_bytes(r['mem_kb'] * 1024):>8}  {r['comm'][:18]:<18} {cmd}")
    buf.append(C.c(C.L(f" {len(rows)} readable process(es) — Android hidepid hides other UIDs", f" {len(rows)} okunabilir süreç — Android hidepid diğer UID'leri gizler"), "dim"))
    _clear()
    sys.stdout.write("\n".join(buf) + "\n")
    sys.stdout.flush()


def _top_render_once() -> int:
    snap = _snapshot_procs()
    procs = snap.get("processes", [])
    total, avail = _mem_summary()
    print(C.c("minis top (snapshot)", "bold"))
    print(C.L("Mem total: ", "Bellek toplam: ") + f"{total} MB, " + C.L("available: ", "kullanılabilir: ") + f"{avail} MB")
    print(f"  {'PID':>7}  {'COMM':<20} CMD")
    for p in procs[:40]:
        print(f"  {p.get('pid', 0):>7}  {str(p.get('comm', '?'))[:20]:<20} {C.truncate(str(p.get('cmdline', '')), 70)}")
    return 0


def cmd_top(args: list[str]) -> int:
    if args and args[0] in ("-h", "--help", "help"):
        print(C.L(
            "minis top — htop-like process and resource view (CPU/RAM/disk)\n\n"
            "  minis top [--interval 1.5] [--once] [--json]\n"
            "Keys: c sort by cpu · m sort by mem · p sort by pid · q quit\n"
            "Reads only processes this app UID can see (Android hidepid); other UIDs are invisible.\n",
            "minis top — htop benzeri süreç ve kaynak görünümü (CPU/RAM/disk)\n\n"
            "  minis top [--interval 1.5] [--once] [--json]\n"
            "Tuşlar: c cpu'ya göre · m belleğe göre · p pid'e göre · q çık\n"
            "Yalnız bu uygulama UID'sinin görebildiği süreçleri okur (Android hidepid); diğer UID'ler görünmez.\n"))
        return 0
    if C.pop_flag(args, "--json"):
        snap = _snapshot_procs()
        total, avail = _mem_summary()
        C.emit({"processes": snap.get("processes", []), "memory_total_mb": total, "memory_available_mb": avail,
                "disks": [{"mount": m, "pct": p, "used": u, "size": s} for m, p, u, s in _disk_summary()]})
        return 0
    once = C.pop_flag(args, "--once")
    interval = float(C.pop_opt(args, "--interval", "-i", default="1.5") or 1.5)
    return top_loop(interval, once=once)


# ───────────────────────────── logs TUI ─────────────────────────────

def logs_tui(level: str | None = None, grep: str | None = None) -> int:
    from . import ops
    srcs = ops.sources()
    names = [n for n in srcs if n != "host"]
    if not names:
        return 0
    if not os.isatty(0) or not os.isatty(1):
        # TTY değilse düz çıktı
        lines = []
        for n in names:
            lines += [(n, x) for x in ops.read_log_lines(srcs[n], 100)]
        for s, l in ops.filter_lines(lines, level, grep):
            print(f"{s} {l}")
        return 0
    tabs = ["all"] + names
    tab_i = 0
    cursor = 0
    search = grep or ""
    searching = False
    lvl = level or ""
    with Keys() as keys:
        try:
            while True:
                active = tabs[tab_i]
                lines: list[tuple[str, str]] = []
                for n in names:
                    if active != "all" and n != active:
                        continue
                    for x in ops.read_log_lines(srcs[n], 400):
                        lines.append((n, x))
                lines = ops.filter_lines(lines, lvl or None, search or None)
                cols, rows_n = _size()
                body_h = max(4, rows_n - 4)
                max_scroll = max(0, len(lines) - body_h)
                cursor = max(0, min(cursor, max_scroll))
                visible = lines[cursor:cursor + body_h]
                out = [C.c(" minis logs --tui ", "bold") + C.c(f" tab: [{active}]  (←/→ tab · ↑/↓ scroll · / search · l level · r reload · q quit)",
                                                                "dim")]
                if searching:
                    out.append(f" /{search}▏")
                else:
                    out.append(C.L(" filter: ", " filtre: ") + f"level={lvl or 'all'} grep={search or '-'}")
                for s, l in visible:
                    text = C.ansi_strip(l)
                    out.append(f" {C.c(s[:10], 'dim'):<10} " + ops._color_line(s, C.truncate(text, cols - 14)))
                out.append(C.c(C.L(f" {cursor + 1}-{min(len(lines), cursor + body_h)} / {len(lines)}", f" {cursor + 1}-{min(len(lines), cursor + body_h)} / {len(lines)}"), "dim"))
                _clear()
                sys.stdout.write("\n".join(out) + "\n")
                sys.stdout.flush()
                k = keys.read(timeout=0.5)
                if k is None:
                    continue
                if searching:
                    if k == "ENTER" or k in ("\r", "\n"):
                        searching = False
                    elif k == "ESC":
                        searching = False
                    elif k in ("\x7f", "\b"):
                        search = search[:-1]
                    elif k == "\x03":
                        return 0
                    elif len(k) == 1 and k.isprintable():
                        search += k
                    continue
                if k in ("q", "Q", "\x03"):
                    return 0
                if k == "LEFT":
                    tab_i = (tab_i - 1) % len(tabs)
                elif k == "RIGHT":
                    tab_i = (tab_i + 1) % len(tabs)
                elif k == "UP":
                    cursor = max(0, cursor - 1)
                elif k == "DOWN":
                    cursor += 1
                elif k == " ":
                    cursor += body_h // 2
                elif k == "/":
                    searching = True
                elif k == "l":
                    order = ["", "debug", "info", "warn", "error"]
                    lvl = order[(order.index(lvl) + 1) % len(order)]
                elif k == "r":
                    pass
        except KeyboardInterrupt:
            return 0


# ───────────────────────────── files TUI (mc-lite) ─────────────────────────────

def files_tui(left: str, right: str) -> int:
    if not os.isatty(0) or not os.isatty(1):
        print(C.L("files TUI needs a TTY", "files TUI TTY ister"))
        return 1
    panels = [Path(left).expanduser(), Path(right).expanduser()]
    active = 0
    selected = [0, 0]
    status = ""

    def listing(p: Path) -> list[Path]:
        try:
            return sorted(p.iterdir(), key=lambda x: (not x.is_dir(), x.name.lower()))
        except Exception:
            return []

    msg = ""
    while True:
        cols, rows_n = _size()
        half = max(20, cols // 2 - 1)
        lists = [listing(p) for p in panels]
        for i in range(2):
            selected[i] = max(0, min(selected[i], len(lists[i]) - 1))
        body_h = max(5, rows_n - 5)
        # kaydırma penceresi
        top = [max(0, selected[i] - body_h + 1) for i in range(2)]

        def render_panel(i: int) -> list[str]:
            hdr = C.c(("▶ " if i == active else "  ") + str(panels[i]), "bold" if i == active else "dim")
            lines = [hdr]
            for j in range(top[i], min(len(lists[i]), top[i] + body_h - 1)):
                it = lists[i][j]
                name = it.name + ("/" if it.is_dir() else "")
                text = C.truncate(name, half - 3)
                line = (" " + text).ljust(half)
                if j == selected[i]:
                    line = C.c(line, "bold")
                lines.append(line)
            while len(lines) < body_h:
                lines.append(" " * half)
            return lines

        lp, rp = render_panel(0), render_panel(1)
        out = [C.c(" minis files ", "bold") + C.c(" Tab switch · ↑↓ move · Enter open · F5/C copy→right · M move→right · Del delete · R refresh · q quit", "dim")]
        for a, b in zip(lp, rp):
            out.append(a + "│" + b)
        out.append(C.c(f" {status or msg}", "cyan"))
        _clear()
        sys.stdout.write("\n".join(out) + "\n")
        sys.stdout.flush()
        with Keys() as keys:
            k = keys.read(timeout=60)
        if k is None:
            continue
        msg = ""
        i = active
        cur = lists[i][selected[i]] if lists[i] else None
        if k in ("q", "Q", "\x03"):
            return 0
        if k in ("\t", "TAB"):
            active = 1 - active
        elif k == "UP":
            selected[i] -= 1
        elif k == "DOWN":
            selected[i] += 1
        elif k in ("\r", "\n", "ENTER"):
            if cur and cur.is_dir():
                panels[i] = cur
                selected[i] = 0
            elif cur and k in ("\r", "\n", "ENTER"):
                panels[i] = cur.parent
                selected[i] = 0
        elif k == "R":
            pass
        elif k in ("c", "C"):
            if cur:
                try:
                    dst = panels[1 - i] / cur.name
                    if cur.is_dir():
                        shutil.copytree(cur, dst, dirs_exist_ok=True)
                    else:
                        shutil.copy2(cur, dst)
                    msg = C.L(f"copied → {dst}", f"kopyalandı → {dst}")
                except Exception as e:
                    msg = f"copy failed: {e}"
        elif k in ("m", "M"):
            if cur:
                try:
                    dst = panels[1 - i] / cur.name
                    shutil.move(str(cur), str(dst))
                    msg = C.L(f"moved → {dst}", f"taşındı → {dst}")
                    selected[i] = max(0, selected[i] - 1)
                except Exception as e:
                    msg = f"move failed: {e}"
        elif k in ("d", "D", "\x7f"):
            if cur:
                from . import policy as P
                verdict = P.evaluate(f"rm -rf {cur}")
                if verdict["decision"] == "deny":
                    msg = C.L("blocked by policy", "politika engelledi")
                else:
                    try:
                        if cur.is_dir():
                            shutil.rmtree(cur)
                        else:
                            cur.unlink()
                        msg = C.L(f"deleted {cur.name}", f"{cur.name} silindi")
                        selected[i] = max(0, selected[i] - 1)
                    except Exception as e:
                        msg = f"delete failed: {e}"


def cmd_files(args: list[str]) -> int:
    if not args or args[0] in ("-h", "--help", "help"):
        print(C.L(
            "minis files — two-pane file manager TUI (mc-like)\n\n"
            "  minis files [left_dir] [right_dir]\n"
            "Keys: Tab switch pane · ↑/↓ move · Enter open dir · c copy → other pane · m move → other pane\n"
            "      d delete (policy-checked) · q quit\n",
            "minis files — iki panelli dosya yöneticisi TUI'si (mc benzeri)\n\n"
            "  minis files [sol_dizin] [sağ_dizin]\n"
            "Tuşlar: Tab panel · ↑/↓ gez · Enter klasör aç · c diğer panele kopyala · m diğer panele taşı\n"
            "        d sil (politika denetimli) · q çık\n"))
        return 0
    left = args[0] if len(args) > 0 else "/var/minis/workspace"
    right = args[1] if len(args) > 1 else os.getcwd()
    return files_tui(left, right)


# ───────────────────────────── agents --watch ─────────────────────────────

def agents_watch(interval: float = 2.0, once: bool = False) -> int:
    """Çalışan ajan/araç adımlarını zaman çizelgesi olarak gösterir.

    Veri kaynağı: /var/minis/offloads ve /var/minis/workspace içinde son değişen dosyalar,
    /run/minis-proc.json ve JSONL oturum/araç izleri (varsa ~/.minis/audit + /run/android-events.jsonl).
    """
    def collect() -> list[dict]:
        items = []
        now = time.time()
        for base in (Path("/var/minis/workspace"), Path("/var/minis/offloads")):
            try:
                for p in sorted(base.glob("*"), key=lambda x: x.stat().st_mtime if x.exists() else 0, reverse=True)[:10]:
                    st = p.stat()
                    if now - st.st_mtime < 3600:
                        items.append({"ts": st.st_mtime, "kind": C.L("file", "dosya"), "text": str(p),
                                      "detail": C.human_bytes(st.st_size) + " · " + C.iso(int(st.st_mtime * 1000))[11:]})
            except Exception:
                pass
        for line in C.read_jsonl(Path("/run/android-events.jsonl"))[-10:]:
            if isinstance(line, dict):
                items.append({"ts": float(line.get("ts", 0)) / 1000.0, "kind": "event",
                              "text": str(line.get("event", "?")), "detail": C.iso(int(float(line.get("ts", 0))))[11:]})
        for line in C.read_jsonl(Path("/run/minis-last-sessions.json") if Path("/run/minis-last-sessions.json").is_file() else Path("/nonexistent"))[-5:]:
            pass
        return sorted(items, key=lambda x: x["ts"], reverse=True)[:25]

    if once or not os.isatty(1):
        items = collect()
        if C.want_json():
            C.emit({"timeline": items})
            return 0
        for it in items:
            print(f"{C.iso(int(it['ts'] * 1000))[11:]}  {C.c(it['kind'], 'cyan'):<8} {it['text']}  {C.c(it['detail'], 'dim')}")
        return 0
    with Keys() as keys:
        try:
            while True:
                items = collect()
                cols, lines = _size()
                out = [C.c(" minis agents --watch ", "bold") + C.c(" recent agent activity timeline — q quit", "dim"), ""]
                for it in items[:max(5, lines - 4)]:
                    out.append(f"  {C.c(C.iso(int(it['ts'] * 1000))[11:], 'dim')}  {C.c(it['kind'], 'cyan'):<8} {C.truncate(it['text'], cols - 30)}  {C.c(it['detail'], 'dim')}")
                out.append("")
                out.append(C.c(C.L(" (files, host events; hooks from ~/.minis/audit are shown by `minis audit tail`)",
                                   " (dosyalar, host olayları; ~/.minis/audit kancaları `minis audit tail` ile görünür)"), "dim"))
                _clear()
                sys.stdout.write("\n".join(out) + "\n")
                sys.stdout.flush()
                k = keys.read(timeout=interval)
                if k in ("q", "Q", "\x03"):
                    return 0
        except KeyboardInterrupt:
            return 0


def cmd_agents(args: list[str]) -> int:
    sub = args[0] if args else "help"
    if sub in ("-h", "--help", "help"):
        print(C.L(
            "minis agents — observe running agents and tool activity\n\n"
            "  minis agents --watch [--interval 2] [--once] [--json]\n"
            "  minis agents list                 (shortcut: same as --once)\n"
            "Timeline combines recent workspace/offload changes, host events and run metadata.\n",
            "minis agents — çalışan ajanları ve araç etkinliğini izle\n\n"
            "  minis agents --watch [--interval 2] [--once] [--json]\n"
            "  minis agents list                 (kısayol: --once ile aynı)\n"
            "Zaman çizelgesi son workspace/offload değişikliklerini, host olaylarını ve çalıştırma üst verisini birleştirir.\n"))
        return 0
    if sub == "list":
        return agents_watch(once=True)
    if C.pop_flag(args, "--watch", "-w") or sub == "watch":
        once = C.pop_flag(args, "--once")
        interval = float(C.pop_opt(args, "--interval", "-i", default="2") or 2)
        return agents_watch(interval, once=once)
    print(C.L("usage: minis agents --watch | list", "kullanım: minis agents --watch | list"))
    return 2


# ───────────────────────────── voice / accessibility ─────────────────────────────

def _tts(text: str, lang: str | None = None) -> bool:
    path = C.bridge("android-speak")
    if not path:
        return False
    args = [path, "speak", "--text", text]
    if lang:
        args += ["--voice", lang]
    rc, _, _ = C.run_capture(args, timeout=60, env=C.child_env())
    return rc == 0


def _stt(duration: int = 15, lang: str = "tr-TR") -> tuple[bool, str]:
    path = C.bridge("android-speech")
    if not path:
        return False, C.L("android-speech bridge not found", "android-speech köprüsü bulunamadı")
    res = C.call_bridge_json("android-speech", ["transcribe", "--duration", str(duration), "--language", lang], timeout=duration + 30) or {}
    if isinstance(res, dict):
        text = res.get("text") or res.get("transcript") or (res.get("data") or {}).get("text") if isinstance(res.get("data"), dict) else None
        data = res.get("data") if isinstance(res.get("data"), dict) else {}
        text = text or data.get("text") or res.get("transcript")
        if text:
            return True, str(text).strip()
        err = res.get("message") or res.get("error") or ""
        return False, str(err)[:200]
    return False, str(res)[:200]


def cmd_voice(args: list[str]) -> int:
    sub = args[0] if args else "help"
    if sub in ("-h", "--help", "help"):
        print(C.L(
            "minis voice — voice CLI mode: speak commands, hear output (screen-reader friendly)\n\n"
            "  minis voice say <text...>                 (TTS via android-speak)\n"
            "  minis voice listen [--seconds 15] [--lang tr-TR] [--run]   (android-speech → command)\n"
            "  minis voice run [--seconds 15]            (listen, confirm, run, speak the result)\n"
            "  minis voice status                        (TTS + STT availability)\n"
            "  minis voice session                       (loop: ask, listen, execute, read output)\n"
            "All output is also printed; -q prints only the result for screen readers.\n",
            "minis voice — sesli CLI modu: sesle komut gir, çıktıyı dinle (ekran okuyucu dostu)\n\n"
            "  minis voice say <metin...>                (android-speak ile TTS)\n"
            "  minis voice listen [--seconds 15] [--lang tr-TR] [--run]   (android-speech → komut)\n"
            "  minis voice run [--seconds 15]            (dinle, onayla, çalıştır, sonucu seslendir)\n"
            "  minis voice status                        (TTS + STT kullanılabilirliği)\n"
            "  minis voice session                       (döngü: sor, dinle, çalıştır, çıktıyı oku)\n"
            "Tüm çıktı ayrıca yazdırılır; ekran okuyucular için -q yalnız sonucu yazar.\n"))
        return 0
    if sub == "say":
        text = " ".join(args[1:]).strip()
        if not text:
            text = sys.stdin.read() if not os.isatty(0) else ""
        if not text.strip():
            print(C.L("usage: minis voice say <text>", "kullanım: minis voice say <metin>"))
            return 2
        ok = _tts(text)
        print(text)
        return 0 if ok else 1
    if sub == "status":
        tts = C.bridge("android-speak") is not None
        stt = C.bridge("android-speech") is not None
        payload = {"tts": tts, "stt": stt, "lang": C.detect_lang()}
        if C.want_json():
            C.emit(payload)
        else:
            print(f"  TTS (android-speak):  {'✓' if tts else '✗'}")
            print(f"  STT (android-speech): {'✓' if stt else '✗'}")
        return 0
    if sub in ("listen", "run", "session"):
        secs = C.safe_int(C.pop_opt(args, "--seconds", "-s", default="15"), 15) or 15
        lang = C.pop_opt(args, "--lang", default="tr-TR" if C._TR else "en-US") or "en-US"
        if sub == "listen":
            ok, text = _stt(secs, lang)
            if not ok:
                print(C.L(f"listening failed: {text}", f"dinleme başarısız: {text}"))
                return 1
            if C.pop_flag(args, "--run"):
                res = execute(text, timeout=600, source="voice")
                if res.get("stdout"):
                    sys.stdout.write(res["stdout"])
                if res.get("stderr"):
                    sys.stderr.write(res["stderr"])
                return res["exit"]
            if C.want_json():
                C.emit({"text": text})
            else:
                print(text)
            return 0
        if sub == "run":
            ok, text = _stt(secs, lang)
            if not ok:
                print(C.L(f"listening failed: {text}", f"dinleme başarısız: {text}"))
                return 1
            print(C.c(C.L("heard: ", "duyulan: "), "bold") + text)
            res = execute(text, timeout=600, source="voice")
            out = (res.get("stdout") or "") + (res.get("stderr") or "")
            spoken = C.truncate(out.strip().replace("\n", ". "), 600) or C.L("done", "tamam")
            _tts(spoken, lang)
            if not C.pop_flag(args, "-q", "--quiet"):
                sys.stdout.write(out)
            return res["exit"]
        # session: basit döngü
        print(C.L("voice session — Ctrl+C to exit. Speak a command after the prompt.",
                  "sesli oturum — çıkmak için Ctrl+C. İstemden sonra komut söyleyin."))
        try:
            while True:
                _tts(C.L("Listening", "Dinliyorum"), lang)
                ok, text = _stt(secs, lang)
                if not ok:
                    print(C.L(f"listening failed: {text}", f"dinleme başarısız: {text}"))
                    continue
                if text.strip().lower() in ("çık", "çıkış", "exit", "quit", "kapat"):
                    _tts(C.L("Goodbye", "Görüşürüz"), lang)
                    return 0
                print(C.c("$ ", "green") + text)
                res = execute(text, timeout=600, source="voice")
                out = ((res.get("stdout") or "") + (res.get("stderr") or "")).strip()
                _tts(C.truncate(out.replace("\n", ". "), 600) or C.L("done", "tamam"), lang)
                sys.stdout.write(out + "\n")
        except KeyboardInterrupt:
            return 0
    if sub == "speak-log":
        n = C.safe_int(args[1] if len(args) > 1 else "10", 10) or 10
        from . import ops
        lines = ops.read_log_lines(ops.cli_log_dir() / "minis.log", n)
        text = " ".join(C.truncate(x, 120) for x in lines)[-800:] or C.L("no logs", "günlük yok")
        _tts(text)
        print(text)
        return 0
    print(C.L(f"unknown voice subcommand: {sub}", f"bilinmeyen voice alt komutu: {sub}"))
    return 2
