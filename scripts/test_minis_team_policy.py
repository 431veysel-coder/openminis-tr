#!/usr/bin/env python3
"""Ekip araç kümeleri (team_policy.json) davranış testleri — stdlib unittest.

  python3 scripts/test_minis_team_policy.py
"""
import json
import os
import sys
import tempfile
import unittest

REPO = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
LIB = os.path.join(REPO, "src/android/app/src/main/assets/default_mount/usr/local/lib")
sys.path.insert(0, LIB)

TOOLS_DIR = os.path.join(LIB, "minis_tools")


class TeamPolicyTest(unittest.TestCase):
    def setUp(self):
        os.environ.setdefault("MINIS_HOME", tempfile.mkdtemp(prefix="minis-team-policy-"))
        for m in [k for k in list(sys.modules) if k.startswith("minis_tools")]:
            del sys.modules[m]
        self.data = json.load(open(os.path.join(TOOLS_DIR, "team_policy.json"), encoding="utf-8"))

    def test_toolsets_come_from_json(self):
        from minis_tools import teamwork as T
        for name in ("T_READONLY", "T_WRITER", "T_BUILDER"):
            self.assertEqual(set(self.data["toolsets"][name]), set(T.TOOLSETS[name]), name)
        self.assertEqual(set(self.data["privileged_tools"]), set(T.PRIVILEGED_TOOLS))
        self.assertEqual(set(self.data["base_tools"]), set(T.BASE_TOOLS))

    def test_rbac_check_uses_policy_sets(self):
        from minis_tools import teamwork as T
        self.assertEqual("allow", T.rbac_check("Mühendis", "file_write")["verdict"])
        self.assertEqual("deny", T.rbac_check("Mühendis", "su")["verdict"])
        self.assertEqual("deny", T.rbac_check("Mühendis", "minis-su-cli")["verdict"])

    def test_missing_json_falls_back_to_embedded_default(self):
        from minis_tools import teamwork as T
        T._TP_FILE = os.path.join(tempfile.mkdtemp(), "yok.json")
        fallback = T._load_team_policy()
        self.assertEqual(set(self.data["toolsets"]["T_WRITER"]),
                         set(fallback["toolsets"]["T_WRITER"]))

    def test_json_override_is_read(self):
        from minis_tools import teamwork as T
        tmp = os.path.join(tempfile.mkdtemp(), "team_policy.json")
        mutated = json.loads(json.dumps(self.data))
        mutated["privileged_tools"].append("custom-su")
        json.dump(mutated, open(tmp, "w"))
        T._TP_FILE = T.Path(tmp)
        got = T._load_team_policy()
        self.assertIn("custom-su", got["privileged_tools"])


if __name__ == "__main__":
    unittest.main(verbosity=2)
