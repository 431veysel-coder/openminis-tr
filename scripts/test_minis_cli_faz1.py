#!/usr/bin/env python3
"""minis CLI Faz 1 (cli-01-sozlesme) davranış testleri — stdlib unittest.

Çalıştırma:
  python3 scripts/test_minis_cli_faz1.py
"""
import contextlib
import importlib
import io
import json
import os
import sys
import tempfile
import unittest

LIB = os.path.join(
    os.path.dirname(os.path.dirname(os.path.abspath(__file__))),
    "src", "android", "app", "src", "main", "assets", "default_mount", "usr", "local", "lib",
)
sys.path.insert(0, LIB)

CLI_DIR = os.path.join(LIB, "minis_cli")


def _run(argv):
    """main(argv) çağır; (rc, stdout) döndür."""
    from minis_cli import main as M
    buf = io.StringIO()
    with contextlib.redirect_stdout(buf):
        rc = M.main(argv)
    return rc, buf.getvalue()


class CliFaz1Test(unittest.TestCase):
    def setUp(self):
        self.home = tempfile.mkdtemp(prefix="minis-cli-f1-")
        os.environ["MINIS_HOME"] = self.home
        os.environ.pop("MINIS_JSON_LEGACY", None)
        for k in ("MINIS_USER", "MINIS_RBAC_SOURCE", "MINIS_AUDIT_STRICT", "MINIS_CWD_ROOTS"):
            os.environ.pop(k, None)
        self.core = importlib.reload(importlib.import_module("minis_cli.core"))
        self.envelope = importlib.reload(importlib.import_module("minis_cli.envelope"))
        importlib.reload(importlib.import_module("minis_cli.commands"))
        self.main = importlib.reload(importlib.import_module("minis_cli.main"))
        self.core.set_json(False)
        self.core.set_cmd("")

    # ---- zarf ----

    def test_envelope_shape_and_meta(self):
        rc, out = _run(["capabilities", "--json"])
        self.assertEqual(0, rc)
        d = json.loads(out)
        self.assertEqual(["ok", "data", "error", "code", "meta"], list(d))
        self.assertTrue(d["ok"])
        self.assertIsNone(d["error"])
        self.assertIsNone(d["code"])
        self.assertEqual(2, d["meta"]["schema"])
        self.assertEqual("capabilities", d["meta"]["cmd"])
        self.assertIn("version", d["meta"])
        self.assertIn("ms", d["meta"])

    def test_json_legacy_outputs_flat_json(self):
        rc, out = _run(["--json-legacy", "capabilities"])
        self.assertEqual(0, rc)
        d = json.loads(out)
        self.assertNotIn("ok", d)  # eski düz JSON
        self.assertIn("commands", d)
        os.environ.pop("MINIS_JSON_LEGACY", None)

    def test_json_legacy_env_var(self):
        os.environ["MINIS_JSON_LEGACY"] = "1"
        try:
            rc, out = _run(["capabilities", "--json"])
            d = json.loads(out)
            self.assertNotIn("ok", d)
        finally:
            os.environ.pop("MINIS_JSON_LEGACY", None)

    def test_error_envelope_and_exit_code(self):
        rc, out = _run(["help", "no-such-cmd", "--json"])
        self.assertEqual(5, rc)  # NOT_FOUND
        d = json.loads(out)
        self.assertFalse(d["ok"])
        self.assertEqual("NOT_FOUND", d["code"])
        self.assertIsNone(d["data"])
        self.assertTrue(d["error"])

    # ---- çıkış kodu tablosu ----

    def test_exit_code_table(self):
        E = self.envelope
        self.assertEqual(0, E.EXIT["OK"])
        self.assertEqual(2, E.EXIT["USAGE"])
        self.assertEqual(3, E.EXIT["DENIED"])
        self.assertEqual(4, E.EXIT["APPROVAL"])
        self.assertEqual(5, E.EXIT["NOT_FOUND"])
        self.assertEqual(6, E.EXIT["TIMEOUT"])
        self.assertEqual(7, E.EXIT["RBAC"])
        self.assertEqual(8, E.EXIT["ENV"])
        for code in E.ERROR_CODES:
            self.assertIn(E.exit_for(code), (1, 2, 3, 4, 5, 6, 7, 8), code)

    def test_fail_returns_mapped_exit(self):
        self.core.set_json(True)
        rc = self.envelope.fail("DENIED", "nope")
        self.assertEqual(3, rc)
        rc = self.envelope.fail("RBAC", "nope")
        self.assertEqual(7, rc)
        rc = self.envelope.fail("BOGUS_CODE", "nope")
        self.assertEqual(1, rc)

    # ---- help --json ----

    def test_help_json_contract_fields(self):
        rc, out = _run(["help", "exec", "--json"])
        self.assertEqual(0, rc)
        d = json.loads(out)["data"]
        for k in ("name", "group", "en", "tr", "examples", "mistakes", "flags", "mutating", "jsonSchema"):
            self.assertIn(k, d, k)
        self.assertEqual("exec", d["name"])
        self.assertIn("--cwd", d["flags"])
        self.assertTrue(d["mutating"])
        self.assertEqual("object", d["jsonSchema"]["type"])

    def test_help_all_json_lists_every_command(self):
        rc, out = _run(["help", "--json"])
        self.assertEqual(0, rc)
        d = json.loads(out)["data"]
        self.assertGreaterEqual(d["count"], 50)
        self.assertIn("commands", d)
        self.assertIn("group", d["commands"]["status"])

    # ---- yeni komutlar ----

    def test_capabilities_payload(self):
        rc, out = _run(["capabilities", "--json"])
        d = json.loads(out)["data"]
        for k in ("commands", "groups", "version", "features"):
            self.assertIn(k, d, k)
        self.assertIn("envelope", d["features"])
        self.assertIn("capabilities", d["commands"])
        self.assertIn("exitCodes", d)

    def test_doctor_payload(self):
        rc, out = _run(["doctor", "--json"])
        d = json.loads(out)
        self.assertIn("checks", d["data"])
        self.assertIn("summary", d["data"])
        names = {c["name"] for c in d["data"]["checks"]}
        for n in ("python3", "audit_chain", "policy_rules", "disk_free"):
            self.assertIn(n, names)
        self.assertEqual(rc, 0 if d["data"]["ok"] else 1)

    def test_plugins_payload(self):
        rc, out = _run(["plugins", "--json"])
        d = json.loads(out)["data"]
        self.assertEqual(d["count"], len(d["plugins"]))

    def test_bench_empty_metrics(self):
        rc, out = _run(["bench", "--json"])
        d = json.loads(out)["data"]
        self.assertEqual(0, d["count"])
        self.assertEqual(0.0, d["p50_ms"])

    def test_restore_save_and_restore_roundtrip(self):
        src = os.path.join(self.home, "a.txt")
        with open(src, "w") as f:
            f.write("ilk")
        rc, out = _run(["restore", "save", "snap1", src, "--json"])
        self.assertEqual(0, rc, out)
        self.assertEqual(1, json.loads(out)["data"]["saved"])
        with open(src, "w") as f:
            f.write("bozuk")
        rc, out = _run(["restore", "snap1", "--dry-run", "--json"])
        self.assertEqual(1, json.loads(out)["data"]["restored"])
        with open(src) as f:
            self.assertEqual("bozuk", f.read())  # dry-run dokunmaz
        rc, out = _run(["restore", "snap1", "--json"])
        with open(src) as f:
            self.assertEqual("ilk", f.read())
        rc, out = _run(["restore", "yok", "--json"])
        self.assertEqual(5, rc)  # NOT_FOUND

    # ---- cwd koruması ----

    def test_cwd_outside_roots_is_denied(self):
        rc, out = _run(["exec", "--cwd", "/etc", "--yes", "--", "ls"])
        self.assertEqual(3, rc)  # DENIED
        rc, out = _run(["exec", "--cwd", "/tmp", "--yes", "--", "echo", "ok"])
        self.assertEqual(0, rc)

    def test_cwd_roots_env_override(self):
        from minis_cli import executor as X
        allow = tempfile.mkdtemp(prefix="minis-cwd-ok-")
        os.environ["MINIS_CWD_ROOTS"] = allow
        try:
            self.assertTrue(X.cwd_allowed(allow))
            self.assertFalse(X.cwd_allowed("/etc"))
        finally:
            os.environ.pop("MINIS_CWD_ROOTS", None)

    # ---- rbac json ----

    def test_rbac_rules_come_from_json(self):
        from minis_cli import policy as P
        data = json.load(open(os.path.join(CLI_DIR, "rbac_rules.json")))
        self.assertEqual({"admin", "operator", "viewer"}, set(data["roles"]))
        # JSON'a eklenen bir kural politika tarafından görülür.
        p = json.load(open(os.path.join(CLI_DIR, "rbac_rules.json")))
        saved = json.dumps(p)
        try:
            p["roles"]["viewer"]["allow"] = [".*"]
            p["roles"]["viewer"]["deny"] = []
            open(os.path.join(CLI_DIR, "rbac_rules.json"), "w").write(json.dumps(p))
            reloaded = importlib.reload(P)
            v = reloaded.evaluate("minis user add x", user="ali", role="viewer")
            self.assertEqual("allow", v["decision"])
        finally:
            open(os.path.join(CLI_DIR, "rbac_rules.json"), "w").write(saved)
            importlib.reload(P)


if __name__ == "__main__":
    unittest.main(verbosity=2)
