"""phone_remind.py against the real Agenda (the Falken copy the app carries), in a fresh HOME.

    python3 -m unittest discover -s tests -p 'test_*.py'
"""
import importlib.util
import os
import sys
import tempfile
import unittest
from datetime import datetime, timedelta

HERE = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
MAIN = os.path.join(HERE, "app", "src", "main")


class PhoneRemind(unittest.TestCase):
    def setUp(self):
        self.home = tempfile.mkdtemp(prefix="osyr-remind-")
        self.env = {k: os.environ.get(k) for k in ("HOME", "FALKEN_LIB", "FALKEN_APPS", "XDG_STATE_HOME",
                                                     "XDG_DATA_HOME", "FALKEN_VIEW_CMD", "FALKEN_RUNTIME")}
        os.environ.update(HOME=self.home, FALKEN_LIB=os.path.join(MAIN, "falken"),
                          FALKEN_APPS=os.path.join(MAIN, "falken", "apps"), FALKEN_VIEW_CMD="none",
                          FALKEN_RUNTIME=os.path.join(self.home, "run"))
        for k in ("XDG_STATE_HOME", "XDG_DATA_HOME"):
            os.environ.pop(k, None)
        if os.path.join(MAIN, "falken") not in sys.path:
            sys.path.insert(0, os.path.join(MAIN, "falken"))
        spec = importlib.util.spec_from_file_location("phone_remind", os.path.join(MAIN, "python", "phone_remind.py"))
        self.pr = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(self.pr)
        from falken import host
        self.host = host

    def tearDown(self):
        for k, v in self.env.items():
            if v is None:
                os.environ.pop(k, None)
            else:
                os.environ[k] = v

    def add(self, title, start, notice):
        r = self.host.as_dict(self.host.call("agenda.add", {"title": title, "when": f"{start:%Y-%m-%d %H:%M}",
                                                              "notice": notice}, views=False))
        self.assertTrue(r["ok"], r)

    def test_nothing(self):
        self.assertEqual(self.pr.run("due"), {"due": [], "next": None})

    def test_next_then_due_once(self):
        start = (datetime.now() + timedelta(days=1)).replace(hour=17, minute=0, second=0, microsecond=0)
        self.add("Dentist", start, "1h")
        at = start - timedelta(hours=1)
        out = self.pr.run("next")
        self.assertEqual(out["next"], int(at.timestamp() * 1000))
        self.assertEqual(out["due"], [])
        # the alarm rings at its minute: told once, then not again
        self.pr.run("due", clock=at - timedelta(minutes=5))  # an earlier wake-up, nothing yet
        told = self.pr.run("due", clock=at)
        self.assertEqual([d["title"] for d in told["due"]], ["Dentist"])
        self.assertFalse(told["due"][0]["missed"])
        self.assertEqual(self.pr.run("due", clock=at + timedelta(minutes=1))["due"], [])

    def test_missed_while_off(self):
        start = (datetime.now() + timedelta(days=1)).replace(hour=17, minute=0, second=0, microsecond=0)
        self.add("Meeting", start, "30m")
        self.pr.run("due", clock=start - timedelta(hours=3))  # last seen before it
        late = self.pr.run("due", clock=start - timedelta(minutes=10))  # the phone was off at 16:30
        self.assertEqual([(d["title"], d["missed"]) for d in late["due"]], [("Meeting", True)])

    def test_long_past_not_told(self):
        start = (datetime.now() + timedelta(days=1)).replace(hour=9, minute=0, second=0, microsecond=0)
        self.add("Breakfast", start, "15m")
        self.pr.run("due", clock=start - timedelta(hours=1))
        self.assertEqual(self.pr.run("due", clock=start + timedelta(hours=13))["due"], [])


if __name__ == "__main__":
    unittest.main()
