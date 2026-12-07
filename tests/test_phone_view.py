"""phone_view.py against the Falken copy, in a fresh HOME and runtime folder."""
import json
import os
import subprocess
import sys
import tempfile
import time
import unittest

HERE = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
MAIN = os.path.join(HERE, "app", "src", "main")
SCRIPT = os.path.join(MAIN, "python", "phone_view.py")


class PhoneViewTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.home = os.path.join(self.tmp.name, "home")
        self.run_dir = os.path.join(self.tmp.name, "run")
        os.makedirs(self.home)
        os.makedirs(self.run_dir, mode=0o700)
        self.env = {k: v for k, v in os.environ.items() if not k.startswith(("XDG_", "FALKEN_"))}
        self.env.update(HOME=self.home, FALKEN_RUNTIME=self.run_dir, FALKEN_LIB=os.path.join(MAIN, "falken"),
                        FALKEN_APPS=os.path.join(MAIN, "falken", "apps"), FALKEN_VIEW_CMD="none",
                        PYTHONPATH=os.path.join(MAIN, "falken"))
        self.saved = {k: os.environ.get(k) for k in self.env}
        os.environ.update(self.env)
        sys.path.insert(0, os.path.join(MAIN, "falken"))
        from falken import host
        self.host = host
        self.holders = []

    def tearDown(self):
        for p in self.holders:
            p.kill()
            p.wait()
        self.tmp.cleanup()

    def script(self, *args):
        r = subprocess.run([sys.executable, SCRIPT, *args], env=self.env, capture_output=True, text=True, timeout=60)
        self.assertEqual(r.returncode, 0, r.stderr)
        return r.stdout

    def line(self, *args):
        out = self.script(*args).strip().splitlines()
        self.assertEqual(len(out), 1, out)
        return json.loads(out[0])

    def start_hold(self, app):
        p = subprocess.Popen([sys.executable, SCRIPT, "hold", app], env=self.env, stdin=subprocess.DEVNULL,
                             stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        self.holders.append(p)
        return p

    def wait_for(self, cond, seconds=10):
        end = time.monotonic() + seconds
        while time.monotonic() < end:
            if cond():
                return True
            time.sleep(0.05)
        return False

    def make_notes(self):
        for title, text in (("First", "# Heading\n\n- one\n- two\n\nplain text"), ("Second", "> quoted\n\n```\ncode\n```")):
            r = self.host.call("notes.create", {"title": title, "text": text})
            self.assertTrue(r.ok, r)

    def test_hold_makes_view_alive_and_exits_on_close(self):
        self.host.write_view_request("notes", {"call": "browse", "args": {}})
        p = self.start_hold("notes")
        self.assertTrue(self.wait_for(lambda: self.host.view_alive("notes")))
        second = subprocess.run([sys.executable, SCRIPT, "hold", "notes"], env=self.env, timeout=10)
        self.assertEqual(second.returncode, 0)  # a second holder ends at once
        self.assertIsNone(p.poll())
        self.script("close", "notes")
        self.assertTrue(self.wait_for(lambda: p.poll() is not None))
        self.assertFalse(self.host.view_alive("notes"))

    def test_hold_exits_when_lock_file_disappears(self):
        self.host.write_view_request("notes", {"call": "browse", "args": {}})
        p = self.start_hold("notes")
        self.assertTrue(self.wait_for(lambda: self.host.view_alive("notes")))
        os.unlink(self.host.view_lock_path("notes"))
        self.assertTrue(self.wait_for(lambda: p.poll() is not None))

    def test_host_hide_closes_holder(self):
        self.host.write_view_request("notes", {"call": "browse", "args": {}})
        p = self.start_hold("notes")
        self.assertTrue(self.wait_for(lambda: self.host.view_alive("notes")))
        self.host.hide("notes")
        self.assertTrue(self.wait_for(lambda: p.poll() is not None))

    def test_fetch_document_with_numbered_parts_and_blocks(self):
        self.make_notes()
        self.host.write_view_request("notes", {"call": "show", "args": {"note": "First"}})
        got = self.line("fetch", "notes")
        view = got["view"]
        self.assertEqual(view["kind"], "document")
        self.assertEqual(got["request"]["call"], "show")
        self.assertEqual([p["ref"] for p in view["parts"]], [str(i) for i in range(1, len(view["parts"]) + 1)])
        kinds = [b["k"] for p in view["parts"] for b in p["blocks"]]
        self.assertIn("heading", kinds)
        self.assertIn("item", kinds)
        self.assertIn("para", kinds)

    def test_fetch_other_block_kinds(self):
        self.make_notes()
        self.host.write_view_request("notes", {"call": "show", "args": {"note": "Second"}})
        view = self.line("fetch", "notes")["view"]
        kinds = {b["k"] for p in view["parts"] for b in p["blocks"]}
        self.assertTrue({"quote", "code"} <= kinds, kinds)

    def test_fetch_without_request_or_after_close(self):
        self.assertEqual(self.line("fetch", "notes"), {"app": "notes", "close": True})
        self.host.write_view_request("notes", {"close": True})
        self.assertEqual(self.line("fetch", "notes"), {"app": "notes", "close": True})

    def test_fetch_cannot_show_a_write(self):
        self.host.write_view_request("notes", {"call": "create", "args": {"title": "x"}})
        got = self.line("fetch", "notes")
        self.assertIn("message", got)
        self.assertNotIn("view", got)

    def test_choose_on_a_list_then_goto_back(self):
        self.make_notes()
        self.host.write_view_request("notes", {"call": "browse", "args": {}})
        listing = self.line("fetch", "notes")
        self.assertEqual(listing["view"]["kind"], "list")
        items = listing["view"]["items"]
        self.assertEqual(len(items), 2)
        ref = items[0]["ref"]
        got = self.line("choose", "notes", ref)
        self.assertEqual(got["view"]["kind"], "document")
        self.assertEqual(got["request"]["call"], "show")
        # the request file now holds the new request
        self.assertEqual(self.host.read_view_request("notes")["call"], "show")
        back = self.line("goto", "notes", json.dumps(listing["request"]))
        self.assertEqual(back["view"]["kind"], "list")

    def test_choose_unknown_ref_changes_nothing(self):
        self.make_notes()
        self.host.write_view_request("notes", {"call": "browse", "args": {}})
        got = self.line("choose", "notes", "99")
        self.assertEqual(got["view"]["kind"], "list")

    def test_unknown_app(self):
        self.assertIn("message", self.line("fetch", "nothing"))


if __name__ == "__main__":
    unittest.main()
