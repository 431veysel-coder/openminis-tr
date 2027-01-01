#!/usr/bin/env python3
"""minis CLI Faz 0 (cli-00-guvenlik) davranış testleri — stdlib unittest.

Çalıştırma:
  python3 scripts/test_minis_cli_faz0.py
"""
import importlib
import os
import sys
import tempfile
import unittest

LIB = os.path.join(
    os.path.dirname(os.path.dirname(os.path.abspath(__file__))),
    "src", "android", "app", "src", "main", "assets", "default_mount", "usr", "local", "lib",
)
sys.path.insert(0, LIB)


class CliFaz0Test(unittest.TestCase):
    def setUp(self):
        self.home = tempfile.mkdtemp(prefix="minis-cli-test-")
        os.environ["MINIS_HOME"] = self.home
        for k in ("MINIS_USER", "MINIS_RBAC_SOURCE", "MINIS_ALLOW_YES", "MINIS_AUDIT_STRICT"):
            os.environ.pop(k, None)
        from minis_cli import core, policy, vault, audit
        self.core = importlib.reload(core)
        self.policy = importlib.reload(policy)
        self.vault = importlib.reload(vault)
        self.audit = importlib.reload(audit)
        self.audit.ROTATE_BYTES = 400
        self.audit.ROTATE_KEEP = 5

    # ---- policy ----

    def test_quoted_root_delete_is_denied(self):
        for cmd in ["rm -rf /", "rm -rf '/'", 'rm -rf "/"', "rm -rf   /   "]:
            v = self.policy.evaluate(cmd)
            self.assertEqual("deny", v["decision"], cmd)

    def test_split_flags_and_meta_command_require_approval(self):
        for cmd in ["rm -r -f /", "$(echo rm) -rf /", "ls && rm -rf .", "echo a | sh"]:
            v = self.policy.evaluate(cmd)
            self.assertIn(v["decision"], ("confirm", "deny"), cmd)

    def test_plain_reads_stay_allowed(self):
        for cmd in ["ls -la", "cat a.txt", "git status"]:
            self.assertEqual("allow", self.policy.evaluate(cmd)["decision"], cmd)

    # ---- rbac identity ----

    def test_session_file_wins_over_env(self):
        self.policy.set_session_user("ali")
        self.assertEqual(("ali", "viewer"), self.policy.current_user())
        os.environ["MINIS_USER"] = "hacker"
        self.assertEqual(("ali", "viewer"), self.policy.current_user())
        os.environ["MINIS_RBAC_SOURCE"] = "env"
        self.assertEqual("hacker", self.policy.current_user()[0])

    # ---- vault v2 ----

    def test_vault_v2_roundtrip_and_magic(self):
        self.vault.set_secret("API_KEY", "secret-value-123")
        self.assertEqual("secret-value-123", self.vault.get_secret("API_KEY"))
        blob = self.vault.vault_path().read_bytes()
        self.assertTrue(blob.startswith(b"MINISVAULT2\n"))

    def test_vault_wrong_key_fails_authentication(self):
        self.vault.set_secret("API_KEY", "s")
        blob = self.vault.vault_path().read_bytes()
        with self.assertRaises(Exception):
            self.vault.decrypt_v2(b"\x00" * 32, blob)

    def test_vault_v1_still_readable(self):
        key = self.vault._master_key()
        legacy = self.vault._encrypt(key, b'{"A": {"value": "v1-deger"}}')
        self.assertIn(b"v1-deger", self.vault._decode(key, legacy))

    # ---- audit rotation ----

    def test_audit_rotation_keeps_chain_and_limit(self):
        for i in range(12):
            self.audit.record("minis status", 0, 1.0, n=i)
        rows = self.audit.read_all()
        archives = sorted(self.audit.trail_path().parent.glob("trail-*.jsonl"))
        self.assertLessEqual(len(archives), self.audit.ROTATE_KEEP)
        self.assertGreaterEqual(rows[-1]["seq"], 12)
        self.assertTrue(self.audit.verify()[0])

    def test_audit_tamper_detected(self):
        for i in range(3):
            self.audit.record("minis status", 0, 1.0, n=i)
        import json
        f = self.audit.trail_path()
        lines = f.read_text().splitlines()
        o = json.loads(lines[0])
        o["command"] = "rm -rf /"
        lines[0] = json.dumps(o)
        f.write_text("\n".join(lines) + "\n")
        ok, n, err = self.audit.verify()
        self.assertFalse(ok)


if __name__ == "__main__":
    unittest.main(verbosity=2)
