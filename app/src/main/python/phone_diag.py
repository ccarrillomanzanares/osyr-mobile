"""The problem report on the phone: builds the .tar.gz the person is shown and then sends (the laptop's
`osyr-diag`, usr/bin/osyr-diag in OSYR, is the model: same closed list, same receiver).

    phone_diag.py bundle        reads one JSON object on standard input, writes the .tar.gz, prints
                                {"files": [{"name", "bytes"}], "size": <bytes of the .tar.gz>}
    phone_diag.py --describe APP  (internal) starts one Falken application and lists its capabilities,
                                run apart with a time limit by the apps check, as OSYR's helper does

Input: {"out": path of the .tar.gz, "name": the folder name inside it, "description": text,
        "facts": {label: value}, "connection": [lines], "logcat": text, "agent_stderr": text,
        "chat": null or [{"kind", "text"}] (only when the person ticked the box), "secrets": [strings]}.

What is collected: facts about the phone and the app, the connection test's lines, the app's own log lines,
the assistant's stderr, how many reminders there are, and how the Falken applications work (osyr/appsdiag.py:
counts and yes/no checks, never a note, an event, a title or a name).
What is NEVER collected: the API key (the app does not even hand it over; whatever is listed in "secrets",
or looks like a key header, is removed from every text anyway), the text of reminders, notes, events, mail,
the browser's history, and the conversation unless "chat" is given.
"""
import importlib.util
import io
import json
import os
import re
import shutil
import subprocess
import sys
import tarfile
import tempfile
import time

HERE = os.path.dirname(os.path.abspath(__file__))
LOGCAT_LINES = 2000
STDERR_LINES = 500
CHAT_MAX = 1 << 20          # bytes of the conversation
TEXT_MAX = 1 << 20          # any other text part
KEY_LIKE = [
    re.compile(r"(?i)(authorization|x-api-key|api[-_ ]?key|apikey|x-auth-token|token)([ \t]*[:=][ \t]*)(bearer[ \t]+)?[^\s\"',;]+"),
    re.compile(r"(?i)\bbearer[ \t]+[A-Za-z0-9._~+/=-]{8,}"),
    re.compile(r"\bsk-[A-Za-z0-9_-]{8,}"),
]


def add_paths():
    """The osyr package (osyr-lib) next to the app's python folder, as on the phone and in the tree."""
    lib = os.path.join(os.path.dirname(HERE), "osyr-lib")
    if os.path.isdir(lib) and lib not in sys.path:
        sys.path.insert(0, lib)


def scrub(text, secrets):
    """The text without any of the secrets and without anything that looks like a key being sent."""
    for s in sorted({s for s in secrets if isinstance(s, str) and len(s) >= 3}, key=len, reverse=True):
        text = text.replace(s, "[key removed]")
    text = KEY_LIKE[0].sub(lambda m: f"{m.group(1)}{m.group(2)}[key removed]", text)
    for rx in KEY_LIKE[1:]:
        text = rx.sub("[key removed]", text)
    return text


def last_lines(text, n):
    return "\n".join(text.splitlines()[-n:]) + ("\n" if text.strip() else "")


def clip(text, limit):
    b = text.encode("utf-8", "replace")
    return text if len(b) <= limit else b[-limit:].decode("utf-8", "ignore")


def reminders_count():
    """How many reminders fall in the next 30 days. Only the number: their text belongs to the person."""
    try:
        spec = importlib.util.spec_from_file_location("phone_remind", os.path.join(HERE, "phone_remind.py"))
        mod = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(mod)
        app = mod.agenda_app()
        if app is None:
            return "the Agenda is not installed"
        now = mod.datetime.now().replace(second=0, microsecond=0)
        return f"{len(app.notices(now, now + mod.LOOK_AHEAD))} reminder(s) in the next 30 days"
    except Exception as e:  # what kind of failure, not its message
        return f"not counted ({type(e).__name__})"


def runtime_facts():
    """What this Python and the code it runs are: versions only."""
    facts = {"python": f"{sys.version.split()[0]} {sys.platform} {os.uname().machine}"}
    lib = os.environ.get("FALKEN_LIB") or ""
    for label, path in (("falken", os.path.join(lib, "VERSION")),
                        ("osyr library", os.path.join(os.path.dirname(HERE), "osyr-lib", "VERSION"))):
        try:
            with open(path) as f:
                facts[label] = f.readline().strip()[:120]
        except OSError:
            facts[label] = "not there"
    return facts


def apps_summary(outdir):
    """appsdiag.collect, with the start of each application run the way this phone runs Python
    (no -I: it would ignore PYTHONHOME)."""
    add_paths()
    try:
        from osyr import appsdiag
    except Exception as e:
        return f"the apps check is not there ({type(e).__name__})\n"

    def start_check(app, helper):
        try:
            p = subprocess.run([sys.executable, helper, "--describe", app], capture_output=True, text=True,
                               timeout=appsdiag.START_TIMEOUT, stdin=subprocess.DEVNULL)
        except subprocess.TimeoutExpired:
            return {"ok": False, "error": f"no answer in {appsdiag.START_TIMEOUT} s"}, ""
        try:
            res = json.loads(p.stdout.strip().splitlines()[-1])
        except (ValueError, IndexError):
            res = {"ok": False, "error": f"exit {p.returncode}"}
        if res.get("error") and not re.fullmatch(r"[\w .]{1,60}", str(res["error"])):
            res["error"] = "?"
        return res, appsdiag.trace(p.stderr)

    appsdiag.start_check = start_check
    buf = io.StringIO()
    real, sys.stdout = sys.stdout, buf
    try:
        appsdiag.collect(outdir, os.path.join(HERE, "phone_diag.py"))
    except Exception as e:
        buf.write(f"\nthe apps check stopped ({type(e).__name__})\n")
    finally:
        sys.stdout = real
    return buf.getvalue()


def bundle(req):
    secrets = [str(s) for s in req.get("secrets") or []]
    name = re.sub(r"[^A-Za-z0-9_.-]", "", str(req.get("name") or "osyr-diag-android"))[:80] or "osyr-diag-android"
    out = req["out"]
    work = tempfile.mkdtemp(prefix="osyr-diag-")
    try:
        d = os.path.join(work, name)
        os.makedirs(d)

        def put(rel, text):
            path = os.path.join(d, rel)
            os.makedirs(os.path.dirname(path), exist_ok=True)
            with open(path, "w", encoding="utf-8") as f:
                f.write(scrub(text, secrets))

        description = str(req.get("description") or "").strip()
        if description:
            put("description.txt", clip(description, 64 * 1024) + "\n")  # the first thing to read
        facts = dict(req.get("facts") or {})
        facts.update(runtime_facts())
        put("system.txt", "".join(f"{k}: {v}\n" for k, v in facts.items()))
        put("connection.txt", "\n".join(str(x) for x in req.get("connection") or []) + "\n")
        put("logcat.txt", clip(last_lines(str(req.get("logcat") or ""), LOGCAT_LINES), TEXT_MAX))
        put("agent-stderr.txt", clip(last_lines(str(req.get("agent_stderr") or ""), STDERR_LINES), TEXT_MAX))
        put("reminders.txt", reminders_count() + "\n")
        apps = os.path.join(d, "apps")
        os.makedirs(apps, exist_ok=True)
        summary = apps_summary(apps)
        put("apps/summary.txt", summary)
        for f in os.listdir(apps):  # what appsdiag wrote itself: scrubbed too
            p = os.path.join(apps, f)
            with open(p, encoding="utf-8", errors="replace") as fh:
                text = fh.read()
            with open(p, "w", encoding="utf-8") as fh:
                fh.write(scrub(text, secrets))
        chat = req.get("chat")
        if chat is not None:
            text = json.dumps([{"kind": str(m.get("kind")), "text": str(m.get("text"))} for m in chat],
                              ensure_ascii=False, indent=1)
            put("chat.json", clip(text, CHAT_MAX))

        files = []
        for root, _, names in os.walk(d):
            for n in names:
                rel = os.path.relpath(os.path.join(root, n), d)
                files.append((rel, os.path.getsize(os.path.join(root, n))))
        files.sort(key=lambda f: (f[0] != "description.txt", f[0]))
        tmp = out + ".part"
        with tarfile.open(tmp, "w:gz") as tar:
            for rel, _ in files:
                info = tar.gettarinfo(os.path.join(d, rel), arcname=f"{name}/{rel}")
                info.mode, info.uid, info.gid, info.uname, info.gname = 0o600, 0, 0, "", ""
                with open(os.path.join(d, rel), "rb") as fh:
                    tar.addfile(info, fh)
        os.replace(tmp, out)
    finally:
        shutil.rmtree(work, ignore_errors=True)
    return {"files": [{"name": r, "bytes": b} for r, b in files], "size": os.path.getsize(out)}


def main(argv):
    if argv[:1] == ["--describe"] and len(argv) == 2:
        add_paths()
        from osyr import appsdiag
        return appsdiag.describe(argv[1])
    if argv == ["bundle"]:
        print(json.dumps(bundle(json.loads(sys.stdin.read()))), flush=True)
        return 0
    print(__doc__, file=sys.stderr)
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
