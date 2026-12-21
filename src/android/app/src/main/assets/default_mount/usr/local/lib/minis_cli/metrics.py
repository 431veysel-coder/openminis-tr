"""minis metrics — komut süreleri, başarı oranı, kaynak kullanımı (OTel uyumlu dışa aktarım)."""
from __future__ import annotations

import os
import platform
import socket
import sys
import time
from pathlib import Path

from . import core as C


def metrics_path() -> Path:
    return C.subdir("metrics") / "runs.jsonl"


def record_run(kind: str, command: str, exit_code: int, duration_ms: float) -> None:
    C.append_jsonl(metrics_path(), {
        "ts": C.now_ms(), "kind": kind, "cmd": C.truncate(command, 200),
        "exit": int(exit_code), "ms": round(float(duration_ms), 1),
    })


def load_runs(limit: int = 5000) -> list[dict]:
    return C.read_jsonl(metrics_path())[-limit:]


def summarize(runs: list[dict] | None = None, since_ms: int | None = None) -> dict:
    runs = runs if runs is not None else load_runs()
    if since_ms is not None:
        runs = [r for r in runs if int(r.get("ts", 0)) >= since_ms]
    total = len(runs)
    ok = sum(1 for r in runs if int(r.get("exit", 0)) == 0)
    durations = sorted(float(r.get("ms", 0)) for r in runs)
    avg = sum(durations) / total if total else 0.0
    p95 = durations[int(0.95 * (total - 1))] if total else 0.0
    by_kind: dict[str, dict] = {}
    slowest = []
    for r in runs:
        k = r.get("kind", "exec")
        b = by_kind.setdefault(k, {"count": 0, "ok": 0, "ms": 0.0})
        b["count"] += 1
        b["ok"] += 1 if int(r.get("exit", 0)) == 0 else 0
        b["ms"] += float(r.get("ms", 0))
    for r in sorted(runs, key=lambda x: float(x.get("ms", 0)), reverse=True)[:5]:
        slowest.append({"cmd": r.get("cmd"), "ms": r.get("ms"), "exit": r.get("exit")})
    return {
        "total": total, "success": ok, "failed": total - ok,
        "success_rate": round(ok / total, 4) if total else 1.0,
        "avg_ms": round(avg, 1), "p95_ms": round(p95, 1), "max_ms": round(durations[-1], 1) if total else 0.0,
        "by_kind": by_kind, "slowest": slowest,
    }


def otel_payload(summary: dict) -> dict:
    """OpenTelemetry (OTLP/JSON) metrik gövdesi — kullanıcı isteğiyle dosyaya/stdout'a yazılır."""
    now_ns = time.time_ns()
    start_ns = now_ns - 60_000_000_000
    svc = os.environ.get("OTEL_SERVICE_NAME", "minis-cli")
    instance = os.environ.get("OTEL_RESOURCE_ATTRIBUTES", f"host.name={socket.gethostname()},os.type={platform.system()}")
    attrs = [{"key": "service.name", "value": {"stringValue": svc}}]
    for pair in instance.split(","):
        if "=" in pair:
            k, v = pair.split("=", 1)
            attrs.append({"key": k.strip(), "value": {"stringValue": v.strip()}})
    resource = {"attributes": attrs}

    def metric(name, unit, value, kind="sum", is_int=False):
        val = {"intValue": str(int(value))} if is_int else {"doubleValue": float(value)}
        if kind == "sum":
            return {"name": name, "unit": unit, "sum": {
                "dataPoints": [{"attributes": [], "startTimeUnixNano": str(start_ns),
                                "timeUnixNano": str(now_ns), "asInt": str(int(value)) if is_int else None,
                                "asDouble": None if is_int else float(value)}],
                "aggregationTemporality": 2, "isMonotonic": True}}
        return {"name": name, "unit": unit, "gauge": {
            "dataPoints": [{"attributes": [], "timeUnixNano": str(now_ns),
                            "asInt": str(int(value)) if is_int else None,
                            "asDouble": None if is_int else float(value)}]}}

    metrics = [
        metric("minis.cli.runs.total", "1", summary["total"], is_int=True),
        metric("minis.cli.runs.failed", "1", summary["failed"], is_int=True),
        metric("minis.cli.runs.success_rate", "1", summary["success_rate"], "gauge"),
        metric("minis.cli.run.duration.avg", "ms", summary["avg_ms"], "gauge"),
        metric("minis.cli.run.duration.p95", "ms", summary["p95_ms"], "gauge"),
    ]
    return {"resourceMetrics": [{"resource": resource, "scopeMetrics": [{
        "scope": {"name": "minis-cli", "version": "1.0.0"}, "metrics": metrics}]}]}


def cmd_metrics(args: list[str]) -> int:
    sub = args[0] if args else "summary"
    if sub in ("-h", "--help", "help"):
        print(C.L(
            "minis metrics — command duration, success-rate and resource reports\n\n"
            "  minis metrics [summary] [--since 24h|7d|YYYY-MM-DD] [--json]\n"
            "  minis metrics export --format otel --out FILE   (OTLP/JSON payload)\n"
            "  minis metrics reset\n",
            "minis metrics — komut süresi, başarı oranı ve kaynak raporları\n\n"
            "  minis metrics [summary] [--since 24h|7d|YYYY-MM-DD] [--json]\n"
            "  minis metrics export --format otel --out DOSYA  (OTLP/JSON gövdesi)\n"
            "  minis metrics reset\n"))
        return 0
    if sub == "reset":
        metrics_path().unlink(missing_ok=True)
        print(C.L("metrics cleared", "metrikler temizlendi"))
        return 0
    since_ms = None
    since = C.pop_opt(args, "--since")
    if since:
        since_ms = _parse_since(since)
    s = summarize(load_runs(), since_ms)
    if sub == "export":
        fmt = C.pop_opt(args, "--format", "-f", default="otel") or "otel"
        out = C.pop_opt(args, "--out", "-o")
        if fmt not in ("otel", "otlp", "json"):
            print(C.L("supported formats: otel (OTLP/JSON)", "desteklenen biçimler: otel (OTLP/JSON)"))
            return 2
        payload = otel_payload(s)
        text = C.json.dumps(payload, ensure_ascii=False, indent=2)
        if out:
            Path(out).parent.mkdir(parents=True, exist_ok=True)
            Path(out).write_text(text + "\n", encoding="utf-8")
            print(C.L(f"wrote OTLP/JSON → {out}", f"OTLP/JSON yazıldı → {out}"))
        else:
            print(text)
        return 0
    if sub not in ("summary", "show"):
        print(C.L(f"unknown metrics subcommand: {sub}", f"bilinmeyen metrics alt komutu: {sub}"))
        return 2
    if C.want_json():
        C.emit(s)
        return 0
    print(C.c(C.L("minis metrics", "minis metrikleri"), "bold") + f"  ({s['total']} runs)")
    print(f"  success rate : {C.c('%.1f%%' % (s['success_rate'] * 100), 'green' if s['success_rate'] >= 0.9 else 'yellow')}  ({s['success']} ok / {s['failed']} failed)")
    print(f"  duration     : avg {C.human_ms(s['avg_ms'])} · p95 {C.human_ms(s['p95_ms'])} · max {C.human_ms(s['max_ms'])}")
    for kind, b in s["by_kind"].items():
        print(f"  {kind:<12} : {b['count']} runs · {b['ok']}/{b['count']} ok · total {C.human_ms(b['ms'])}")
    if s["slowest"]:
        print(C.c(C.L("  slowest:", "  en yavaşlar:"), "cyan"))
        for r in s["slowest"]:
            print(f"    {C.human_ms(float(r['ms'])):>8}  exit={r['exit']}  {C.truncate(str(r['cmd']), 80)}")
    return 0


def _parse_since(text: str) -> int:
    t = text.strip().lower()
    now = C.now_ms()
    try:
        if t.endswith("h"):
            return now - int(float(t[:-1]) * 3600_000)
        if t.endswith("d"):
            return now - int(float(t[:-1]) * 86_400_000)
        if t.endswith("m"):
            return now - int(float(t[:-1]) * 60_000)
        # YYYY-MM-DD
        parts = [int(x) for x in t.split("-")]
        tm = time.strptime(f"{parts[0]}-{parts[1]}-{parts[2]}", "%Y-%m-%d")
        return int(time.mktime(tm) * 1000)
    except Exception:
        return now - 86_400_000
