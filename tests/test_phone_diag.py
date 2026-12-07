"""phone_diag.py (the problem report's bundle) against the real Falken applications, in a fresh HOME.

    python3 -m unittest discover -s tests -p 'test_*.py'
"""
import json
import os
import subprocess
import sys
import tarfile
import tempfile
import unittest
from datetime import datetime, timedelta

HERE = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
MAIN = os.path.join(HERE, "app", "src", "main")
SCRIPT = os.path.join(MAIN, "python", "phone_diag.py")

KEY = "sk-live-FAKEKEY-9f8e7d6c5b4a"
NOTE_TITLE = "Zebra-secret-note-title"
NOTE_TEXT = "Pineapple-private-body-text"
EVENT_TITLE = "Quokka-private-appointment"


class PhoneDiag(unittest.TestCase):
    def setUp(self):
        self.home = tempfile.mkdtemp(prefix="osyr-diag-test-")
        self.env = dict(os.environ, HOME=self.home, FALKEN_LIB=os.path.join(MAIN, "falken"),
                        FALKEN_APPS=os.path.join(MAIN, "falken", "apps"), FALKEN_VIEW_CMD="none",
                        FALKEN_RUNTIME=os.path.join(self.home, "run"), PYTHONUTF8="1")
        for k in ("XDG_STATE_HOME", "XDG_DATA_HOME", "XDG_CONFIG_HOME", "NOTES_DIR", "AGENDA_DIR"):
            self.env.pop(k, None)
        self.call("notes.create", {"title": NOTE_TITLE, "text": NOTE_TEXT})
        start = (datetime.now() + timedelta(days=2)).replace(hour=10, minute=0, second=0, microsecond=0)
        self.call("agenda.add", {"title": EVENT_TITLE, "when": f"{start:%Y-%m-%d %H:%M}", "notice": "1h"})

    def call(self, cap, args):
        code = ("import sys, json; sys.path.insert(0, %r); from falken import host; "
                "r = host.as_dict(host.call(%r, %r, views=False)); print(json.dumps(r)); "
                "sys.exit(0 if r.get('ok') else 1)") % (os.path.join(MAIN, "falken"), cap, args)
        r = subprocess.run([sys.executable, "-c", code], env=self.env, capture_output=True, text=True)
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)

    def bundle(self, **extra):
        out = os.path.join(self.home, "report.tar.gz")
        req = {"out": out, "name": "osyr-diag-android-Test-20261207-120000",
               "description": f"It broke. My key is {KEY}.",
               "facts": {"app": "0.1.0-dev9 (12)", "model": "Test Phone", "provider host": "example.org",
                         "key header": "Authorization"},
               "connection": ["PASS name (Android): 1.2.3.4", f"FAIL refused Authorization: Bearer {KEY}"],
               "logcat": f"I/osyr: hello\nW/osyr: x-api-key: {KEY}\n",
               "agent_stderr": "line1\nline2\n", "chat": None, "secrets": [KEY]}
        req.update(extra)
        r = subprocess.run([sys.executable, SCRIPT, "bundle"], input=json.dumps(req), env=self.env,
                           capture_output=True, text=True, timeout=120)
        self.assertEqual(r.returncode, 0, r.stderr)
        listing = json.loads(r.stdout.strip().splitlines()[-1])
        with tarfile.open(out) as tar:
            content = {m.name: tar.extractfile(m).read().decode() for m in tar.getmembers() if m.isfile()}
        return listing, content

    def test_files(self):
        listing, content = self.bundle()
        names = [f["name"] for f in listing["files"]]
        self.assertEqual(names[0], "description.txt")
        for n in ("system.txt", "connection.txt", "logcat.txt", "agent-stderr.txt", "reminders.txt",
                  "apps/summary.txt", "apps/errors.txt"):
            self.assertIn(n, names)
        self.assertNotIn("chat.json", names)
        self.assertEqual(sorted(content), sorted(f"osyr-diag-android-Test-20261207-120000/{n}" for n in names))
        self.assertGreater(listing["size"], 0)

    def test_apps_work_and_reminders_counted(self):
        _, content = self.bundle()
        pre = "osyr-diag-android-Test-20261207-120000/"
        summary = content[pre + "apps/summary.txt"]
        self.assertIn("[notes]", summary)
        self.assertIn("starts: yes", summary)
        self.assertRegex(summary, r"notes: 1\b")
        self.assertRegex(content[pre + "reminders.txt"], r"^1 reminder\(s\)")

    def test_never_the_key_or_the_persons_texts(self):
        _, content = self.bundle()
        everything = "\n".join(content.values())
        for secret in (KEY, NOTE_TITLE, NOTE_TEXT, EVENT_TITLE):
            self.assertNotIn(secret, everything)
        self.assertIn("[key removed]", everything)
        self.assertIn("It broke.", everything)  # the description itself stays

    def test_key_like_text_removed_without_being_told(self):
        _, content = self.bundle(secrets=[], logcat="Authorization: Bearer abcdef0123456789\nsk-ABCDEFGH12345\n")
        text = "\n".join(content.values())
        self.assertNotIn("abcdef0123456789", text)
        self.assertNotIn("sk-ABCDEFGH12345", text)

    def test_conversation_only_when_given(self):
        _, without = self.bundle()
        self.assertFalse(any(n.endswith("chat.json") for n in without))
        _, with_chat = self.bundle(chat=[{"kind": "PERSON", "text": f"hi {KEY}"}, {"kind": "OSYR", "text": "hello"}])
        chat = [v for n, v in with_chat.items() if n.endswith("chat.json")][0]
        self.assertIn("hello", chat)
        self.assertNotIn(KEY, chat)

    def test_ring_limits(self):
        long_log = "\n".join(f"line {i}" for i in range(5000))
        _, content = self.bundle(logcat=long_log, agent_stderr=long_log)
        pre = "osyr-diag-android-Test-20261207-120000/"
        self.assertEqual(len(content[pre + "logcat.txt"].splitlines()), 2000)
        self.assertEqual(len(content[pre + "agent-stderr.txt"].splitlines()), 500)
        self.assertIn("line 4999", content[pre + "agent-stderr.txt"])


if __name__ == "__main__":
    unittest.main()
