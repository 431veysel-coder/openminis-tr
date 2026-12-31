"""minis komut kayıt defteri: ad → handler, açıklama (en/tr), örnekler, ipuçları."""
from __future__ import annotations

from . import core as C
from . import (
    ai, aliases, audit, automation, cron, executor, history, iac, metrics, ops, policy, remote, ui, uipatch, vault,
)


def _pass_through(cmd_name: str, argv: list[str]) -> int:
    """`minis <subcmd> ...` komut dosyasının argv'sini koruyarak çalıştırır."""
    import sys
    sys.argv = ["minis"] + list(argv)
    try:
        return int(handler(["minis"] + list(argv)) or 0)
    except SystemExit as e:
        return int(e.code or 0)


# SPEC[name] = {"fn": callable(args_without_prog) → int,
#               "en"/"tr": short description,
#               "examples": [...], "mistakes": [...], "group": ...}
SPEC: dict[str, dict] = {
    "help": {
        "fn": lambda a: cmd_help(a),
        "en": "show help; `minis help <command> --examples` lists real usage examples and common mistakes",
        "tr": "yardım; `minis help <komut> --examples` gerçek kullanım örnekleri ve sık hataları listeler",
        "examples": ["minis help", "minis help exec --examples", "minis help --all"],
        "mistakes": ["Trying `minis help exec --examples` without the command name first"],
        "group": "core",
    },
    "version": {
        "fn": lambda a: _cmd_version(a),
        "en": "show CLI version, data dir and detected language",
        "tr": "CLI sürümü, veri dizini ve algılanan dili gösterir",
        "examples": ["minis version", "minis version --json"],
        "mistakes": [],
        "group": "core",
    },
    "completion": {"fn": history.cmd_completion, "en": "print a bash/zsh completion script or candidate list",
                   "tr": "bash/zsh tamamlama betiği ya da aday listesi yazdırır",
                   "examples": ["source <(minis completion bash)", "minis completion --candidates --prefix he"],
                   "mistakes": ["Forgetting `source <(...)` — printing the script alone installs nothing"], "group": "core"},
    "lang": {"fn": lambda a: _cmd_lang(a), "en": "show or switch the CLI language (--lang tr or MINIS_LANG)",
             "tr": "CLI dilini göster/değiştir (--lang tr veya MINIS_LANG)",
             "examples": ["minis --lang tr help", "minis lang tr", "MINIS_LANG=en minis help"],
             "mistakes": ["Passing `--lang` after a subcommand (it is a global flag, put it before the command)"], "group": "core"},
    "exec": {"fn": lambda a: executor.cmd_exec(a[1:] if a and a[0] == "exec" else a), "en": "(also hidden command `run`) run a shell command through policy, audit and metrics",
             "tr": "(gizli komut `run` ile eşanlamlı) kabuk komutunu politika, denetim ve metrik katmanından geçirerek çalıştırır",
             "examples": ["minis exec ls -la", "minis exec --dry-run -- rm -rf /tmp/x", "minis exec --yes -- apt-get update",
                          "minis exec --json -- uname -a"],
             "mistakes": ["Interactive prompts hang — avoid `read`/`vi`; use `--timeout` for long commands",
                          "Commands containing spaces need `--` or quoting: `minis exec -- echo 'a b'`"], "group": "core"},
    "run": {"fn": lambda a: executor.cmd_exec(a[1:] if a and a[0] == "run" else a), "en": "alias of exec for a single command (policy/audit/metrics apply)",
            "tr": "tek komut için exec eşanlamlısı (politika/denetim/metrik uygulanır)",
            "examples": ["minis run -- uname -a", "minis run --dry-run -- rm -rf /tmp/x"],
            "mistakes": ["`minis run` is NOT the distributed queue — that is `minis run-q`; see `minis help run-q`"], "group": "core"},
    "history": {"fn": history.cmd_history, "en": "persistent history, fuzzy search, pin, stats",
                "tr": "kalıcı geçmiş, bulanık arama, sabitleme, istatistik",
                "examples": ["minis history search git", "minis history pin 'minis status'", "minis history list -n 20"],
                "mistakes": ["History only records commands run through minis (`minis exec`/`run`/`do`)"], "group": "smart"},
    "alias": {"fn": aliases.cmd_alias, "en": "user aliases, profiles and shortcuts (expand @name)",
              "tr": "kullanıcı alias'ları, profiller ve kısayollar (@ad açılır)",
              "examples": ["minis alias add gs 'git status --short'", "minis @gs", "minis alias export --to gs.json"],
              "mistakes": ["Alias names cannot contain spaces; use `-` or `_`"], "group": "smart"},
    "palette": {"fn": aliases.cmd_palette, "en": "touch shortcut board: list/add/run shortcuts and render an HTML board",
                "tr": "dokunmatik kısayol panosu: list/add/run ve HTML pano üret",
                "examples": ["minis palette init", "minis palette add disk df -h", "minis palette html"],
                "mistakes": ["`palette run` needs the exact label, not the command"], "group": "smart"},
    "audit": {"fn": audit.cmd_audit, "en": "hash-chained audit trail: list, tail, verify, export",
              "tr": "hash zincirli denetim izi: list, tail, verify, export",
              "examples": ["minis audit verify", "minis audit list --failed --limit 20", "minis audit export -o trail.json"],
              "mistakes": ["Editing trail.jsonl by hand breaks `audit verify` — that is the point"], "group": "security"},
    "doctor": {"fn": __import__("minis_cli.doctor", fromlist=["x"]).cmd_doctor, "en": "environment diagnosis (checks + hints)", "tr": "ortam teşhisi"}, 
    "support": {"fn": __import__("minis_cli.doctor", fromlist=["x"]).cmd_support, "en": "masked support bundle", "tr": "maskeli destek paketi"},
    "policy": {"fn": policy.cmd_policy, "en": "command policy engine and RBAC: show, check, set, reset, violations",
               "tr": "komut politika motoru ve RBAC: show, check, set, reset, violations",
               "examples": ["minis policy check 'rm -rf /'", "minis policy set --deny 'curl.*\\|' --reason pipe-to-shell", "minis policy violations"],
               "mistakes": ["Policy regexes are unanchored `re.search` — anchor with ^/$ to avoid false positives"], "group": "security"},
    "user": {"fn": policy.cmd_user, "en": "RBAC users: add/list/rm/role (admin, operator, viewer)",
             "tr": "RBAC kullanıcıları: add/list/rm/role (admin, operator, viewer)",
             "examples": ["minis user add guest --role viewer", "MINIS_USER=guest minis policy check 'rm -rf /tmp/x'"],
             "mistakes": ["Role applies when MINIS_USER names the user; `owner` is always admin"], "group": "security"},
    "secret": {"fn": vault.cmd_secret, "en": "encrypted local vault: set, get, list, import-env, run",
               "tr": "şifreli yerel kasa: set, get, list, import-env, run",
               "examples": ["echo -n sk-... | minis secret set OPENAI_KEY", "minis secret run --env OPENAI_KEY -- python3 app.py"],
               "mistakes": ["`minis secret get X` prints the value — put it in `$(...)` instead of echoing it",
                            "Values read from stdin keep the trailing newline trimmed only"], "group": "security"},
    "logs": {"fn": ops.cmd_logs, "en": "logs: read/follow/filter, add, prune, --tui explorer",
             "tr": "günlükler: oku/takip et/filtrele, ekle, buda, --tui gezgini",
             "examples": ["minis logs -n 40 --level error", "minis logs -f --grep token", "minis logs --tui"],
             "mistakes": ["`-f` follows the CLI and event logs; Android app logcat is not in the sandbox"], "group": "observability"},
    "metrics": {"fn": metrics.cmd_metrics, "en": "run metrics and OpenTelemetry (OTLP/JSON) export",
                "tr": "çalıştırma metrikleri ve OpenTelemetry (OTLP/JSON) dışa aktarımı",
                "examples": ["minis metrics", "minis metrics export --out otel.json", "minis metrics --since 24h"],
                "mistakes": ["Metrics only cover commands executed through minis"], "group": "observability"},
    "profile": {"fn": ops.cmd_profile, "en": "profile a command: real/user/sys time, peak RSS, --trace per step",
                "tr": "komutu profille: real/user/sys süre, tepe RSS, --trace adım başına",
                "examples": ["minis profile python3 -c 'sum(range(10**6))'", "minis profile --top"],
                "mistakes": ["`maxrss` is the max across child processes of the profiler, not per-process"], "group": "observability"},
    "debug": {"fn": ops.cmd_debug, "en": "trace a command (policy, timing, exit, output, hints), bridges, env",
              "tr": "komutu izle (politika, süre, çıkış, çıktı, ipuçları), köprüler, ortam",
              "examples": ["minis debug 'ls /nope'", "minis debug --bridges", "minis debug --model ask 'disk kullanımı'"],
              "mistakes": ["`minis debug` still obeys policy; use --yes only for confirm-class commands"], "group": "observability"},
    "simulate": {"fn": ops.cmd_simulate, "en": "dry-run a command in a virtual view and list side effects",
                 "tr": "komutu sanal görünümde dene, yan etkileri listele",
                 "examples": ["minis simulate 'rm -rf /var/minis/workspace/tmp && touch ok.txt'"],
                 "mistakes": ["Simulation is static analysis of the shell string; variables are not expanded"], "group": "observability"},
    "ui": {"fn": uipatch.cmd_ui, "en": "runtime UI patches: screen buttons/cards and text overrides (no rebuild)",
           "tr": "çalışma zamanı arayüz yamaları: ekran düğmeleri/kartları ve metin geçersiz kılma (derleme yok)",
           "examples": ["minis ui patch list", "minis ui patch add --screen chat --label 'Özet' --value 'bu oturumu özetle'",
                        "minis ui text set git_panel_changes 'Değişikliklerim'"],
           "mistakes": ["The app reads /var/minis/shared/uipatch/patches.json; a patch added for a screen the app is not showing yet appears when that screen is opened"],
           "group": "smart"},
    "script": {"fn": automation.cmd_script, "en": ".minis script files: run, check, new",
               "tr": ".minis betik dosyaları: run, check, new",
               "examples": ["minis script new demo", "minis script run ~/.minis/scripts/demo.minis --set TARGET=/tmp"],
               "mistakes": ["Scripts stop at the first failing step unless it ends with `|| true`"], "group": "automation"},
    "recipe": {"fn": automation.cmd_recipe, "en": "recipe library: list/show/save/run/export/import/share",
               "tr": "tarif kütüphanesi: list/show/save/run/export/import/share",
               "examples": ["minis recipe import sandbox-health", "minis recipe save deploy --desc 'deploy' -- git pull ;; make"],
               "mistakes": ["Steps are split on `;;` — a single `;` stays inside one shell line"], "group": "automation"},
    "record": {"fn": automation.cmd_record, "en": "record commands into a replayable session",
               "tr": "komutları tekrar oynatılabilir oturuma kaydet",
               "examples": ["minis record start demo", "minis record add demo ls -la", "minis record stop demo"],
               "mistakes": ["`record add` executes the command immediately"], "group": "automation"},
    "replay": {"fn": automation.cmd_replay, "en": "replay a recorded session",
               "tr": "kaydedilmiş oturumu yeniden oynat",
               "examples": ["minis replay demo", "minis replay demo --dry-run", "minis replay list"],
               "mistakes": ["Replay re-executes commands — use --dry-run first"], "group": "automation"},
    "cron": {"fn": cron.cmd_cron, "en": "scheduled CLI jobs; run-due, daemon, sync to app scheduler",
             "tr": "zamanlanmış CLI işleri; run-due, daemon, uygulama zamanlayıcısına sync",
             "examples": ["minis cron add backup --schedule '@daily' -- tar czf /tmp/b.tgz /var/minis/workspace",
                          "minis cron run-due", "minis cron sync"],
             "mistakes": ["A foreground daemon stops when the app is suspended — use `cron sync` for durable jobs"], "group": "automation"},
    "watch": {"fn": cron.cmd_watch, "en": "event triggers: file changes, host events, battery level",
              "tr": "olay tetikleyicileri: dosya değişikliği, host olayları, pil seviyesi",
              "examples": ["minis watch file /tmp/in.txt --run echo changed", "minis watch event network_lost --run minis logs -n 20"],
              "mistakes": ["`watch file` runs in the foreground until Ctrl+C; use --once for a single shot"], "group": "automation"},
    "ask": {"fn": ai.cmd_ask, "en": "natural language → shell command (model or --offline heuristics)",
            "tr": "doğal dil → kabuk komutu (model ya da --offline sezgiler)",
            "examples": ["minis ask 'disk kullanımını göster'", "minis ask --run 'pil durumu'"],
            "mistakes": ["Without a configured model it falls back to keyword heuristics — check the command before --run"], "group": "ai"},
    "do": {"fn": ai.cmd_do, "en": "autonomous goal loop: plan → execute → verify/fix (--auto, --fix)",
           "tr": "otonom hedef döngüsü: plan → uygula → doğrula/düzelt (--auto, --fix)",
           "examples": ["minis do 'geçici dosyaları temizle' --dry-run", "minis do '...' --auto --fix"],
           "mistakes": ["--auto runs confirm-class steps without asking — preview with --dry-run first"], "group": "ai"},
    "explain": {"fn": ai.cmd_explain, "en": "explain a failing command and suggest fixes",
                "tr": "hata veren komutu açıkla ve çözüm öner",
                "examples": ["minis explain 'ls /nope'", "minis explain --last"],
                "mistakes": ["Without --no-run it executes the command first"], "group": "ai"},
    "suggest": {"fn": ai.cmd_suggest, "en": "learn from history and suggest the next command / frequent sequences",
                "tr": "geçmişten öğren, sonraki komutu / sık dizileri öner",
                "examples": ["minis suggest", "minis suggest --json"],
                "mistakes": ["Needs a few recorded commands first"], "group": "ai"},
    "learn": {"fn": ai.cmd_learn, "en": "mine history for repeated sequences and propose recipes",
              "tr": "geçmişte tekrarlanan dizileri bul, tarif öner",
              "examples": ["minis learn", "minis learn --save"],
              "mistakes": ["--save writes recipes for every proposal including noisy ones — review first"], "group": "ai"},
    "synthesize": {"fn": ai.cmd_synthesize, "en": "generate a minis.yaml from a goal or a template",
                   "tr": "hedeften ya da şablondan minis.yaml üret",
                   "examples": ["minis synthesize 'python ve node hazır ortam' -o minis.yaml", "minis synthesize --template devstack"],
                   "mistakes": ["Review the generated YAML before `minis apply`"], "group": "iac"},
    "init": {"fn": lambda a: iac.cmd_iac(["init"] + a[1:] if a and a[0] == "init" else ["init"] + a), "en": "write a starter minis.yaml",
             "tr": "başlangıç minis.yaml yaz",
             "examples": ["minis init", "minis init --template devstack"],
             "mistakes": ["Refuses to overwrite an existing file without --force"], "group": "iac"},
    "plan": {"fn": lambda a: iac.cmd_iac(["plan"] + a[1:] if a and a[0] == "plan" else ["plan"] + a), "en": "show what `apply` would change from minis.yaml",
             "tr": "minis.yaml'dan `apply`ın neyi değiştireceğini göster",
             "examples": ["minis plan", "minis plan -f minis.yaml --set WORKDIR=/tmp"],
             "mistakes": ["Run from the directory holding minis.yaml or pass -f"], "group": "iac"},
    "apply": {"fn": lambda a: iac.cmd_iac(["apply"] + a[1:] if a and a[0] == "apply" else ["apply"] + a), "en": "converge the tarball environment to minis.yaml",
              "tr": "ortamı minis.yaml tanımına yakınsat",
              "examples": ["minis apply --dry-run", "minis apply --yes"],
              "mistakes": ["apt install steps need network; use --dry-run first on a metered connection"], "group": "iac"},
    "drift": {"fn": lambda a: iac.cmd_iac(["drift"] + a[1:] if a and a[0] == "drift" else ["drift"] + a), "en": "report drift between minis.yaml and the live environment (--fix)",
              "tr": "minis.yaml ile canlı ortam arasındaki farkı raporla (--fix)",
              "examples": ["minis drift", "minis drift --fix"],
              "mistakes": ["Exits 1 when drift exists — scripts should branch on it"], "group": "iac"},
    "mcp": {"fn": remote.cmd_mcp, "en": "MCP servers: list, tools, call, status, up/down/restart, logs, add/rm",
            "tr": "MCP sunucuları: list, tools, call, status, up/down/restart, logs, add/rm",
            "examples": ["minis mcp list", "minis mcp tools minis_websearch", "minis mcp call minis_git git_status '{}'"],
            "mistakes": ["JSON args must be quoted for the shell: '{\"x\":1}'"], "group": "ecosystem"},
    "pkg": {"fn": remote.cmd_pkg, "en": "plugin manager: list, search, info, install, rm, upgrade, verify",
            "tr": "eklenti yöneticisi: list, search, info, install, rm, upgrade, verify",
            "examples": ["minis pkg install /path/to/minis-foo", "minis pkg verify minis-foo", "minis pkg list"],
            "mistakes": ["Plugin names must match minis-<slug>; risky scripts need --allow-risky"], "group": "ecosystem"},
    "ci": {"fn": remote.cmd_ci, "en": "GitHub Actions: status, trigger, watch, logs, cancel",
           "tr": "GitHub Actions: status, trigger, watch, logs, cancel",
           "examples": ["minis ci status", "minis ci trigger --workflow android-apk.yml", "minis ci watch 123456"],
           "mistakes": ["Needs GITHUB_TOKEN (env or vault); `trigger` uses workflow_dispatch"], "group": "fork"},
    "release": {"fn": remote.cmd_release, "en": "release channels (stable/beta) and fork release notes",
                "tr": "sürüm kanalları (stable/beta) ve fork sürüm notları",
                "examples": ["minis release show", "minis release notes --limit 2", "minis release channel beta"],
                "mistakes": ["`channel` here records intent for scripts; the in-app updater reads its own setting"], "group": "fork"},
    "sync": {"fn": remote.cmd_sync, "en": "sync with upstream: status, --fetch, --apply, --resolve ours|theirs",
             "tr": "upstream ile senkron: durum, --fetch, --apply, --resolve ours|theirs",
             "examples": ["minis sync upstream", "minis sync upstream --fetch", "minis sync upstream --apply --resolve ours --commit"],
             "mistakes": ["--apply performs a merge --no-commit: inspect conflicts before committing"], "group": "fork"},
    "raw": {"fn": remote.cmd_raw, "en": "RAW cloud control plane via local broker: login, status, deploy, queue, logs, disable",
            "tr": "yerel broker üzerinden RAW bulut düzlemi: login, status, deploy, queue, logs, disable",
            "examples": ["minis raw status", "minis raw queue add deploy '{\"name\":\"x\"}'", "minis raw disable"],
            "mistakes": ["Local limit is 20 req/min; queue items wait until `minis raw queue flush`"], "group": "fork"},
    "ssh": {"fn": remote.cmd_ssh, "en": "remote shell into this sandbox: serve, keygen, config, connect",
            "tr": "bu sandbox'a uzaktan kabuk: serve, keygen, config, connect",
            "examples": ["minis ssh keygen", "MINIS_SSH_TOKEN=... minis ssh serve --port 2222", "minis ssh config"],
            "mistakes": ["Serve binds 127.0.0.1 by default; use adb forward or a tunnel for remote hosts"], "group": "remote"},
    "tunnel": {"fn": remote.cmd_tunnel, "en": "port forwarding relays: add, up, down, list, rm, share",
               "tr": "port yönlendirme aktarıcıları: add, up, down, list, rm, share",
               "examples": ["minis tunnel add web 8080:127.0.0.1:8080", "minis tunnel up web"],
               "mistakes": ["Relay is plain TCP after token auth — wrap it with SSH for encryption"], "group": "remote"},
    "fleet": {"fn": remote.cmd_fleet, "en": "device fleet: add, list, status, rm, exec --all",
              "tr": "cihaz filosu: add, list, status, rm, exec --all",
              "examples": ["minis fleet add phone2 192.168.1.20 --token t", "minis fleet exec --all -- minis status"],
              "mistakes": ["Peers must run `minis ssh serve` with the same token"], "group": "remote"},
    "run-q": {"fn": lambda a: remote.cmd_run(a[1:] if a and a[0] == "run-q" else a), "en": "distributed task queue: --on <device|local> -- <cmd>, list, flush, result, worker",
              "tr": "dağıtık görev kuyruğu: --on <cihaz|local> -- <komut>, list, flush, result, worker",
              "examples": ["minis run-q --on local -- uname -a", "minis run-q --on phone2 -- minis status", "minis run-q list"],
              "mistakes": ["Tasks targeting an unknown device fail with exit 127"], "group": "remote"},
    "sessions": {"fn": remote.cmd_sessions, "en": "past chat sessions (list/search/messages) and CLI session tabs",
                 "tr": "geçmiş sohbet oturumları (list/search/messages) ve CLI oturum sekmeleri",
                 "examples": ["minis sessions list --limit 5", "minis sessions search android", "minis sessions new work"],
                 "mistakes": ["`messages` needs the full session_id from `list`"], "group": "remote"},
    "top": {"fn": ui.cmd_top, "en": "htop-like process/resource view (CPU/RAM/disk), keys c/m/p/q",
            "tr": "htop benzeri süreç/kaynak görünümü (CPU/RAM/disk), tuşlar c/m/p/q",
            "examples": ["minis top", "minis top --once", "minis top --json"],
            "mistakes": ["Interactive mode needs a TTY; use --once in scripts"], "group": "tui"},
    "files": {"fn": ui.cmd_files, "en": "two-pane file manager TUI (mc-lite)",
              "tr": "iki panelli dosya yöneticisi TUI'si (mc benzeri)",
              "examples": ["minis files /var/minis/workspace /tmp"],
              "mistakes": ["Needs a TTY; deletes are policy-checked but not confirmed individually"], "group": "tui"},
    "agents": {"fn": ui.cmd_agents, "en": "agent activity timeline: --watch, list",
               "tr": "ajan etkinlik zaman çizelgesi: --watch, list",
               "examples": ["minis agents --watch", "minis agents list --json"],
               "mistakes": ["Without a TTY it prints a single snapshot"], "group": "tui"},
    "voice": {"fn": ui.cmd_voice, "en": "voice CLI: say, listen, run, session, status (screen-reader friendly)",
              "tr": "sesli CLI: say, listen, run, session, status (ekran okuyucu dostu)",
              "examples": ["minis voice say 'hazır'", "minis voice run --seconds 10"],
              "mistakes": ["Speech recognition needs RECORD_AUDIO permission granted to the app"], "group": "accessibility"},
}

GROUPS = {
    "core": ("Core", "Çekirdek"),
    "smart": ("Smart CLI", "Akıllı CLI"),
    "automation": ("Automation", "Otomasyon"),
    "ai": ("AI helpers", "Yapay zekâ"),
    "iac": ("Infrastructure as code", "Bildirimsel altyapı"),
    "observability": ("Observability", "Gözlemlenebilirlik"),
    "security": ("Security & audit", "Güvenlik ve denetim"),
    "ecosystem": ("Ecosystem", "Ekosistem"),
    "fork": ("Fork, CI & cloud", "Fork, CI ve bulut"),
    "remote": ("Sessions, devices & queue", "Oturum, cihaz ve kuyruk"),
    "tui": ("TUI", "TUI"),
    "accessibility": ("Accessibility", "Erişilebilirlik"),
}


def _cmd_version(args: list[str]) -> int:
    info = {"name": "minis", "version": C.CLI_VERSION, "home": str(C.home()), "lang": C.detect_lang(),
            "python": ".".join(map(str, __import__("sys").version_info[:3]))}
    if C.want_json():
        C.emit(info)
    else:
        print(f"minis {C.CLI_VERSION}  ·  {C.L('lang', 'dil')}={info['lang']}  ·  {info['home']}  ·  python {info['python']}")
    return 0


def _cmd_lang(args: list[str]) -> int:
    if not args:
        print(C.detect_lang())
        return 0
    code = args[0].lower()
    C.set_lang(code)
    # kalıcı tercih
    cfg = C.read_json(C.home() / "config.json", {}) or {}
    cfg["lang"] = "tr" if C._TR else "en"
    C.write_json(C.home() / "config.json", cfg, mode=0o644)
    print(C.L("language → English", "dil → Türkçe"))
    return 0


def cmd_help(args: list[str]) -> int:
    if not args or args[0] in ("-h", "--help"):
        if C.want_json():
            from . import envelope as E
            # [cli-01-sozlesme] `minis help --json` — tüm SPEC'in makine okunur dökümü
            C.emit({"commands": {k: E.help_payload(k, v) for k, v in sorted(SPEC.items())},
                    "groups": sorted(GROUPS), "count": len(SPEC)})
            return 0
        return print_overview()
    if args[0] == "--all":
        return print_overview(show_all=True)
    if args[0] == "exit-codes":
        # [T-cli-envelope] çıkış kodu sözlüğü (0..6)
        if C.want_json():
            C.emit({"exit_codes": [{"code": k, "en": v[0], "tr": v[1]} for k, v in C.Exit.LABELS.items()]})
        else:
            for k, v in C.Exit.LABELS.items():
                print(f"{k}  {v[1] if C._TR else v[0]}")
        return 0
    if args[0] == "--search":
        # [T-cli-help-search] komut adı + en/tr açıklama + örneklerde arama
        word = " ".join(args[1:]).strip().lower()
        if not word:
            print(C.L("usage: minis help --search <word>", "kullanim: minis help --search <kelime>"))
            return 2
        hits = []
        for nme, sp in SPEC.items():
            hay = " ".join([nme, sp.get("en", ""), sp.get("tr", ""), " ".join(sp.get("examples") or [])]).lower()
            if word in hay:
                hits.append((nme, (sp.get("tr" if C._TR else "en") or "").splitlines()[0] if (sp.get("tr" if C._TR else "en") or "") else ""))
        if not hits:
            print(C.L(f"no match for: {word}", f"eslesme yok: {word}"))
            return 1
        for nme, desc in sorted(hits):
            print(f"{nme:16} {C.truncate(desc, 90)}")
        print(C.L(f"{len(hits)} match(es)", f"{len(hits)} eslesme"))
        return 0
    name = args[0].lstrip("@")
    examples = "--examples" in args
    if name in ("@", "alias", "list"):
        pass
    spec = SPEC.get(name)
    if not spec:
        from . import envelope as E
        return E.fail("NOT_FOUND", C.L(f"unknown command: {name} — try `minis help`",
                                       f"bilinmeyen komut: {name} — `minis help` deneyin"))
    title = f"minis {name}"
    desc = spec.get("tr" if C._TR else "en") or ""
    if C.want_json() and not examples:
        from . import envelope as E
        # [cli-01-sozlesme] `minis help <cmd> --json`: name, group, en, tr, examples,
        # mistakes, flags, mutating, jsonSchema
        C.emit(E.help_payload(name, spec))
        return 0
    if examples:
        ex = spec.get("examples") or []
        mis = spec.get("mistakes") or []
        payload = {"command": name, "description": desc, "examples": ex, "mistakes": mis}
        if C.want_json():
            C.emit(payload)
            return 0
        print(C.c(title, "bold") + "  " + desc)
        print(C.c(C.L("examples", "örnekler"), "cyan"))
        for e in ex:
            print("  $ " + e)
        if mis:
            print(C.c(C.L("common mistakes", "sık yapılan hatalar"), "yellow"))
            for m in mis:
                print("  ! " + m)
        extra = _recorded_examples(name)
        if extra:
            print(C.c(C.L("from your history", "geçmişinizden"), "cyan"))
            for e, n in extra:
                print(f"  {C.c(f'({n}x)', 'dim')} $ {C.truncate(e, 100)}")
        return 0
    print(C.c(title, "bold") + "  " + desc)
    print(C.c(C.L("see `minis help %s --examples` for examples and common mistakes",
                  "örnekler ve sık hatalar için `minis help %s --examples`"), "dim") % name)
    # komutun kendi -h çıktısını da göster
    sub = SPEC[name]
    try:
        import io
        import contextlib
        buf = io.StringIO()
        old_argv = __import__("sys").argv
        with contextlib.redirect_stdout(buf):
            sub["fn"]([name, "--help"])
        out = buf.getvalue().strip()
        if out:
            print()
            print(out)
        __import__("sys").argv = old_argv
    except Exception:
        pass
    return 0


def _recorded_examples(name: str) -> list[tuple[str, int]]:
    from . import history as H
    counts: dict[str, int] = {}
    for r in H.load_history():
        cmd = r.get("cmd", "")
        if cmd.startswith(f"minis {name} ") or cmd.startswith(f"minis exec minis {name}"):
            counts[cmd] = counts.get(cmd, 0) + int(r.get("count", 1))
    return sorted(counts.items(), key=lambda kv: -kv[1])[:3]


def print_overview(show_all: bool = False) -> int:
    if C.want_json():
        payload = {k: {"description": v.get("tr" if C._TR else "en"), "group": v.get("group"),
                       "examples": v.get("examples", [])} for k, v in SPEC.items()}
        C.emit({"version": C.CLI_VERSION, "commands": payload, "groups": list(GROUPS.keys())})
        return 0
    print(C.c(f"minis {C.CLI_VERSION}", "bold") + " — " + C.L("smart CLI for the Minis X Ultra sandbox", "Minis X Ultra sandbox için akıllı CLI"))
    print(C.L("Usage: minis [--lang tr|en] [--json] <command> [args]  ·  @alias expands your alias  ·  minis help <cmd> --examples",
              "Kullanım: minis [--lang tr|en] [--json] <komut> [argümanlar]  ·  @alias sizin takma adınızı açar  ·  minis help <komut> --examples"))
    print()
    by_group: dict[str, list[str]] = {}
    for nm, sp in SPEC.items():
        by_group.setdefault(sp.get("group", "core"), []).append(nm)
    for g, members in by_group.items():
        en, tr = GROUPS.get(g, (g, g))
        print(C.c((tr if C._TR else en), "cyan"))
        for nm in members:
            sp = SPEC[nm]
            desc = sp.get("tr" if C._TR else "en") or ""
            if not show_all:
                desc = C.truncate(desc, 72)
            print(f"  {C.c(nm, 'bold'):<12} {desc}")
        print()
    print(C.L("Global flags: --json (machine-readable), --lang tr|en, --version, --help",
              "Genel bayraklar: --json (makine okunur), --lang tr|en, --version, --help"))
    print(C.L("Every execution goes through the policy engine + hash-chained audit trail (`minis audit verify`).",
              "Her çalıştırma politika motoru + hash zincirli denetim izinden geçer (`minis audit verify`)."))
    return 0


def PQ(name: str):
    return SPEC[name]["fn"]


# [cli-01-sozlesme] v2 komutları (capabilities, doctor, plugins, restore, bench).
from .cmdv2 import register as _register_v2  # noqa: E402
_register_v2(SPEC)
