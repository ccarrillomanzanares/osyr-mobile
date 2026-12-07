"""phone_sync.py against the real sync server (OSYR's scripts/sync-server.py, on 127.0.0.1 with a temporary data
folder) and a laptop played by OSYR's own functions (osyr/sync/cli.py: on, add, forget, now), all from the copy the
app carries (app/src/main/osyr-lib; scripts/osyr-sync.sh). The phone is the helper itself, a separate process
spoken to with its line protocol, in its own HOME.

    python3 -m unittest discover -s tests -p 'test_*.py'

OSYR_SYNC=<checkout> chooses where sync-server.py comes from (default ~/osyr-sync, OSYR's branch `sync`).
"""
import fcntl
import importlib.util
import json
import os
import shutil
import subprocess
import sys
import tempfile
import threading
import time
import unittest

HERE = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
MAIN = os.path.join(HERE, "app", "src", "main")
LIB = os.path.join(MAIN, "osyr-lib")
FALKEN = os.path.join(MAIN, "falken")
HELPER = os.path.join(MAIN, "python", "phone_sync.py")
SERVER_PY = os.path.join(os.environ.get("OSYR_SYNC") or os.path.expanduser("~/osyr-sync"), "scripts", "sync-server.py")
HAVE = os.path.isfile(SERVER_PY) and os.path.isdir(os.path.join(LIB, "osyr", "sync"))


def fast_sleep(_):
    time.sleep(0.05)


class Phone:
    """The phone: its HOME, and the helper run with the environment PythonRuntime gives it."""

    def __init__(self, root):
        self.home = os.path.join(root, "phone")
        os.makedirs(os.path.join(self.home, "Notes"), exist_ok=True)
        self.env = {k: v for k, v in os.environ.items()
                    if k not in ("NOTES_DIR", "AGENDA_DIR", "DOCUMENTS_DIR", "XDG_DATA_HOME", "OSYR_FALKEN",
                                 "XDG_STATE_HOME", "XDG_CONFIG_HOME", "OSYR_CHAT_SESSION")}
        self.env.update(HOME=self.home, PYTHONPATH=LIB, FALKEN_LIB=FALKEN, FALKEN_APPS=os.path.join(FALKEN, "apps"),
                        PYTHONUTF8="1", PYTHONDONTWRITEBYTECODE="1")
        self.sync_dir = os.path.join(self.home, ".local", "share", "osyr", "sync")

    def run(self, command, request=None, answers=None, timeout=120):
        """Runs one command; answers(line) gives the answer to a "digits" or "ask" line. Returns (lines, result)."""
        p = subprocess.Popen([sys.executable, "-u", HELPER, command], stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                             stderr=subprocess.PIPE, env=self.env, cwd=self.home, text=True, encoding="utf-8")
        p.stdin.write(json.dumps(request or {}) + "\n")
        p.stdin.flush()
        lines, result = [], None
        end = time.monotonic() + timeout
        for raw in p.stdout:
            line = json.loads(raw)
            lines.append(line)
            if line["t"] in ("digits", "ask"):
                said = answers(line) if answers else "wait"
                p.stdin.write(json.dumps({"answer": said}) + "\n")
                p.stdin.flush()
            elif line["t"] == "result":
                result = line
            if time.monotonic() > end:
                p.kill()
                break
        p.stdin.close()
        err = p.stderr.read()
        p.wait(10)
        p.stdout.close()
        p.stderr.close()
        if result is None:
            raise AssertionError(f"no result from phone_sync.py {command}: {lines} {err[-2000:]}")
        return lines, result

    def write(self, rel, text):
        path = os.path.join(self.home, rel)
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(path, "w", encoding="utf-8") as f:
            f.write(text)

    def read(self, rel):
        try:
            with open(os.path.join(self.home, rel), encoding="utf-8") as f:
                return f.read()
        except OSError:
            return None


@unittest.skipUnless(HAVE, "needs OSYR's sync-server.py (OSYR_SYNC) and the sync package in osyr-lib")
class PhoneSync(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.mkdtemp(prefix="osyr-phone-sync-")
        cls.saved = {k: os.environ.get(k) for k in ("OSYR_FALKEN", "FALKEN_APPS", "HOME")}
        os.environ["OSYR_FALKEN"] = FALKEN  # the laptop's sources find the Falken apps the app carries
        os.environ["FALKEN_APPS"] = os.path.join(FALKEN, "apps")
        os.environ["HOME"] = os.path.join(cls.tmp, "nobody")  # nothing of this machine's own home is touched
        sys.path.insert(0, LIB)
        from osyr.sync import cli
        cls.cli = cli
        spec = importlib.util.spec_from_file_location("sync_server", SERVER_PY)
        server = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(server)
        cls.app = server.App(os.path.join(cls.tmp, "server"))
        cls.srv = server.make_server(cls.app, 0)
        threading.Thread(target=cls.srv.serve_forever, daemon=True).start()
        cls.url = f"http://127.0.0.1:{cls.srv.server_address[1]}"
        cls.setup_code = cls.app.add_space("carlos", server.parse_quota("2G"))

    @classmethod
    def tearDownClass(cls):
        cls.srv.shutdown()
        sys.path.remove(LIB)
        for k, v in cls.saved.items():
            if v is None:
                os.environ.pop(k, None)
            else:
                os.environ[k] = v
        shutil.rmtree(cls.tmp, ignore_errors=True)

    # --- The laptop (and a tablet), played by OSYR's functions ----------------------------------------

    def device(self, label):
        home = os.path.join(self.tmp, label)
        for d in ("Notes", "Calendar", ".local/share/osyr/chats"):
            os.makedirs(os.path.join(home, d), exist_ok=True)
        return home

    def acc(self, home):
        return self.cli.Account(os.path.join(home, ".local", "share", "osyr", "sync"), home)

    def add_from_laptop(self, laptop, joiner, yes="y"):
        """`osyr sync add` on the laptop while joiner(code) joins; returns (laptop's digits, add's error)."""
        said, code, errors = [], [], []

        def out(text):
            said.append(str(text))
            if "osyr sync join" in str(text) and not code:
                code.append(str(text).split("osyr sync join")[1].split()[1])

        def inviter():
            try:
                self.cli.add(self.acc(laptop), out=out, ask=lambda q: yes, sleep=fast_sleep, wait=60, show_qr=False)
            except Exception as e:  # noqa: BLE001
                errors.append(e)
        t = threading.Thread(target=inviter)
        t.start()
        end = time.monotonic() + 20
        while not code and time.monotonic() < end:
            time.sleep(0.02)
        got = joiner(code[0])
        t.join(90)
        digits = next((s.split("Check digits:")[1].split()[0] + s.split("Check digits:")[1].split()[1]
                       for s in said if "Check digits:" in s), None)
        return digits, errors, got

    # --- The cases (one story, in order) ---------------------------------------------------------------

    def test_story(self):
        cli = self.cli
        phone = Phone(self.tmp)
        laptop = self.device("laptop")
        with open(os.path.join(laptop, "Notes", "shopping.md"), "w", encoding="utf-8") as f:
            f.write("# Shopping\n\nmilk\n")
        cli.on(self.url, self.setup_code, "laptop", self.acc(laptop), out=lambda *_: None)

        # Crypto and status before joining
        _, r = phone.run("crypto")
        self.assertEqual(r["crypto"], "ok", r)
        _, r = phone.run("status")
        self.assertFalse(r["joined"], r)

        # A "no" to the digits on the phone: nothing taken, the phone is not in
        _, errors, (lines, r) = self.add_from_laptop(laptop, lambda code: phone.run(
            "join", {"server": self.url, "code": code, "name": "phone"}, answers=lambda _l: "no"), yes="n")
        self.assertFalse(r["ok"], r)
        self.assertEqual(r["code"], "SYNC_PAIR_DECLINED", r)
        self.assertFalse(os.path.exists(os.path.join(phone.sync_dir, "keys.json")))
        self.assertFalse(phone.run("status")[1]["joined"])

        # Join: the digits the phone shows are the laptop's, the yes goes back, the laptop's note arrives
        shown = []

        def yes_if_digits(line):
            shown.append(line.get("digits"))
            return "yes"
        digits, errors, (lines, r) = self.add_from_laptop(laptop, lambda code: phone.run(
            "join", {"server": self.url, "code": code, "name": "phone"}, answers=yes_if_digits))
        self.assertTrue(r["ok"], (r, lines, errors))
        self.assertFalse(errors, errors)
        self.assertEqual(shown, [digits])
        self.assertEqual(len(digits), 6)
        self.assertEqual(phone.read("Notes/shopping.md"), "# Shopping\n\nmilk\n")

        # The keys: 0700 folder, 0600 files, in the phone's HOME
        self.assertEqual(os.stat(phone.sync_dir).st_mode & 0o777, 0o700)
        for f in ("keys.json", "state.json"):
            self.assertEqual(os.stat(os.path.join(phone.sync_dir, f)).st_mode & 0o777, 0o600, f)

        _, r = phone.run("status")
        self.assertTrue(r["joined"], r)
        self.assertEqual(r["name"], "phone")
        self.assertEqual(sorted(r["devices"]), ["laptop", "phone"])
        self.assertEqual(r["server"], self.url)

        # A note made on each side arrives on the other (with an agenda on the phone)
        phone.write("Notes/from-phone.md", "# From the phone\n\nwritten on the phone\n")
        _, r = phone.run("now")
        self.assertTrue(r["ok"], r)
        self.assertGreaterEqual(r["sent"], 1, r)
        cli.now(self.acc(laptop), out=lambda *_: None, ask=lambda q: "n")
        with open(os.path.join(laptop, "Notes", "from-phone.md"), encoding="utf-8") as f:
            self.assertEqual(f.read(), "# From the phone\n\nwritten on the phone\n")
        with open(os.path.join(laptop, "Notes", "ideas.md"), "w", encoding="utf-8") as f:
            f.write("# Ideas\n")
        cli.now(self.acc(laptop), out=lambda *_: None, ask=lambda q: "n")
        _, r = phone.run("now")
        self.assertTrue(r["ok"], r)
        self.assertGreaterEqual(r["received"], 1, r)
        self.assertEqual(phone.read("Notes/ideas.md"), "# Ideas\n")
        self.assertEqual(phone.run("status")[1]["last"]["received"], r["received"])

        # Devices (from the server)
        _, r = phone.run("devices")
        self.assertTrue(r["ok"], r)
        self.assertTrue(any("(this one)" in x and x.startswith("phone") for x in r["lines"]), r)

        # One sync at a time
        fd = os.open(os.path.join(phone.sync_dir, ".lock"), os.O_RDWR)
        fcntl.flock(fd, fcntl.LOCK_EX)
        try:
            _, r = phone.run("now")
            self.assertEqual(r["code"], "SYNC_BUSY", r)
        finally:
            os.close(fd)

        # A tablet joins, then the laptop forgets it: the phone is asked, and only a yes takes the new key
        tablet = self.device("tablet")
        _, errors, _ = self.add_from_laptop(laptop, lambda code: cli.join(
            self.url, code, "tablet", self.acc(tablet), out=lambda *_: None, sleep=fast_sleep, wait=60, settle=20))
        self.assertFalse(errors, errors)
        phone.run("now")  # (the phone's list now has the tablet)
        cli.forget("tablet", self.acc(laptop), out=lambda *_: None, ask=lambda q: "y")

        lines, r = phone.run("now", answers=lambda _l: "wait")  # as the timer: nobody to ask
        asks = [x["question"] for x in lines if x["t"] == "ask"]
        self.assertEqual(asks, ["'laptop' forgot 'tablet' and sends a new key. Accept it?"], lines)
        self.assertEqual(r.get("key_question"), asks[0], r)
        self.assertNotIn("rotated", r)
        self.assertFalse(any("terminal" in w for w in r["warnings"]), r)

        lines, r = phone.run("now", answers=lambda _l: "no")
        self.assertEqual(r.get("key_question"), asks[0], r)
        self.assertNotIn("rotated", r)

        lines, r = phone.run("now", answers=lambda _l: "yes")
        self.assertTrue(r["ok"], r)
        self.assertIn("rotated", r)
        self.assertNotIn("key_question", r)
        with open(os.path.join(laptop, "Notes", "after.md"), "w", encoding="utf-8") as f:
            f.write("# After the new key\n")
        cli.now(self.acc(laptop), out=lambda *_: None, ask=lambda q: "n")
        lines, r = phone.run("now")
        self.assertEqual([x for x in lines if x["t"] == "ask"], [])
        self.assertEqual(phone.read("Notes/after.md"), "# After the new key\n")

        # Leave: needs the yes; the files stay, the keys go
        _, r = phone.run("off", {"confirm": "no"})
        self.assertEqual(r["code"], "SYNC_DECLINED", r)
        _, r = phone.run("off", {"confirm": "yes"})
        self.assertTrue(r["ok"], r)
        self.assertFalse(os.path.exists(os.path.join(phone.sync_dir, "keys.json")))
        self.assertEqual(phone.read("Notes/ideas.md"), "# Ideas\n")
        self.assertFalse(phone.run("status")[1]["joined"])
        _, r = phone.run("now")
        self.assertEqual(r["code"], "SYNC_OFF", r)

    def test_bad_requests(self):
        phone = Phone(os.path.join(self.tmp, "other"))
        _, r = phone.run("join", {"server": "", "code": ""})
        self.assertEqual(r["code"], "SYNC_BAD_REQUEST", r)
        _, r = phone.run("join", {"server": self.url, "code": "WRONGCODE"})
        self.assertFalse(r["ok"], r)
        self.assertFalse(os.path.exists(os.path.join(phone.sync_dir, "keys.json")))
        _, r = phone.run("nonsense")
        self.assertEqual(r["code"], "SYNC_USAGE", r)


if __name__ == "__main__":
    unittest.main()
