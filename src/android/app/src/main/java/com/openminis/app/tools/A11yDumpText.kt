package com.openminis.app.tools

/**
 * [T-ui-read-dump] Shared guest script for the accessibility snapshot.
 *
 * The CLI no longer has a `read-screen` subcommand: the a11y tree arrives from
 * `android-a11y-cli ui dump` as a JSON envelope. A tiny python3 filter turns it
 * back into the indented text snapshot the agent expects
 * (`label @x,y [tıkla/yaz/seçili]`). Used by the `ui_read` tool and the MCP
 * `ui_read` handler — one definition, so the two cannot drift apart again.
 */
internal object A11yDumpText {

    fun script(cap: Int): String = """
        if [ -x /usr/local/bin/android-a11y-cli ]; then
          android-a11y-cli ui dump --quiet 2>/dev/null | python3 -c '
import json,sys
try:
    d=json.load(sys.stdin)
except Exception:
    sys.exit(0)
nodes=d.get("nodes") or (d.get("data") or {}).get("nodes") or []
out=[]
for n in nodes:
    t=(n.get("text") or "").strip()
    c=(n.get("contentDesc") or "").strip()
    label=t or c
    if not label:
        continue
    ctr=n.get("center") or {}
    x=ctr.get("x",0)
    y=ctr.get("y",0)
    flags=[]
    if n.get("clickable"):
        flags.append("tıkla")
    if n.get("editable"):
        flags.append("yaz")
    if n.get("checked"):
        flags.append("seçili")
    depth=int(n.get("depth") or 0)
    out.append("  "*depth + label[:100] + " @" + str(x) + "," + str(y) + (" [" + "/".join(flags) + "]" if flags else ""))
print("\n".join(out))
' 2>&1 | head -c $cap
        else
          echo "android-a11y-cli not available in sandbox; use su_exec to reach host tools"
          exit 127
        fi
    """.trimIndent()
}
