"""Phase 0 trial: does what OSYR needs run in Python on this phone?

Prints one JSON line per check: {"step", "ok", "detail", "ms"}; the last line is {"step": "done", ...}.
Runs on the phone (started by the app through the launcher) and on the VPS as plain Python
(`python3 app/src/main/python/smoke.py`), with FALKEN_LIB pointing at the Falken copy.
"""
import json
import os
import subprocess
import sys
import tempfile
import time

RESULTS = []

# Never touch real data: on the VPS (OSYR_SMOKE_TMP=1) everything goes to a folder of its own;
# on the phone the app gives a HOME inside its private storage.
if os.environ.get("OSYR_SMOKE_TMP"):
    os.environ["HOME"] = tempfile.mkdtemp(prefix="osyr-smoke-")
    for var in ("XDG_DATA_HOME", "XDG_STATE_HOME", "XDG_RUNTIME_DIR", "XDG_CONFIG_HOME", "XDG_CACHE_HOME"):
        os.environ.pop(var, None)


def step(name):
    def wrap(fn):
        t = time.monotonic()
        try:
            detail, ok = fn(), True
        except Exception as e:  # a trial: every failure is a result to show
            detail, ok = f"{type(e).__name__}: {e}", False
        line = {"step": name, "ok": ok, "detail": detail, "ms": round((time.monotonic() - t) * 1000)}
        RESULTS.append(line)
        print(json.dumps(line), flush=True)
        return fn
    return wrap


@step("python")
def _():
    api = sys.getandroidapilevel() if hasattr(sys, "getandroidapilevel") else None
    return f"{sys.version.split()[0]} {sys.platform} {os.uname().machine} android-api={api}"


@step("stdlib")
def _():
    import email, imaplib, mailbox, smtplib, sqlite3, zipfile, xml.etree.ElementTree as ET  # noqa: F401
    import pyexpat  # noqa: F401  (ODF files: xml.etree needs it)
    return f"sqlite {sqlite3.sqlite_version}"


@step("ssl")
def _():
    import ssl
    ctx = ssl.create_default_context()
    return f"{ssl.OPENSSL_VERSION}; certificate authorities loaded: {len(ctx.get_ca_certs())}"


@step("https")
def _():
    import urllib.error
    import urllib.request
    try:
        with urllib.request.urlopen("https://ccmai.org/", timeout=15) as r:
            status = r.status
    except urllib.error.HTTPError as e:  # an HTTP answer at all means the TLS handshake held
        status = e.code
    return f"TLS to ccmai.org held; HTTP {status}"


@step("timezone")
def _():
    from zoneinfo import ZoneInfo
    from datetime import datetime
    return datetime(2026, 7, 1, 12, tzinfo=ZoneInfo("Europe/Madrid")).isoformat()


@step("child-process")
def _():
    # The Falken host starts every application as `python3 <app>.py`, found on PATH.
    out = subprocess.run(["python3", "-c", "import sys; print(sys.version.split()[0])"],
                         capture_output=True, text=True, timeout=60)
    if out.returncode:
        raise RuntimeError(f"exit {out.returncode}: {out.stderr.strip()[-300:]}")
    return f"python3 on PATH runs: {out.stdout.strip()}"


def falken():
    lib = os.environ.get("FALKEN_LIB")
    if lib and lib not in sys.path:
        sys.path.insert(0, lib)
    from falken import host
    return host


def check(r, code=None):
    d = r if isinstance(r, dict) else falken().as_dict(r)
    if code is None and not d.get("ok"):
        raise RuntimeError(f"{d.get('code')}: {d.get('hint')}")
    if code is not None and d.get("code") != code:
        raise RuntimeError(f"expected {code}, got {d.get('code')}: {d.get('hint')}")
    return d


@step("notes")
def _():
    host = falken()
    t = time.monotonic()
    check(host.call("notes.create", {"title": "Shopping", "text": "- milk\n- bread"}, views=False, session="smoke"))
    one = time.monotonic() - t
    check(host.call("notes.add", {"note": "shopping", "text": "eggs"}, views=False, session="smoke"))
    got = check(host.call("notes.get", {"note": "shopping"}, views=False, session="smoke"))
    text = json.dumps(got.get("data"))
    if "eggs" not in text:
        raise RuntimeError(f"the note does not say eggs: {text[:200]}")
    asked = check(host.call("notes.delete", {"note": "shopping"}, views=False, session="smoke"), "CONFIRM_REQUIRED")
    check(host.undo("notes", session="smoke"))
    return f"create, add, get; delete asks ({asked.get('hint') or asked.get('say') or 'CONFIRM_REQUIRED'}); undo; one call {one * 1000:.0f} ms"


@step("agenda")
def _():
    host = falken()
    from datetime import date, timedelta
    day = (date.today() + timedelta(days=2)).isoformat()
    check(host.call("agenda.add", {"title": "Dentist", "when": f"{day} 17:00"}, views=False, session="smoke"))
    found = check(host.call("agenda.find", {"words": "dentist"}, views=False, session="smoke"))
    if "Dentist" not in json.dumps(found.get("data")):
        raise RuntimeError("the event was not found")
    return "add and find"


def main():
    ok = all(r["ok"] for r in RESULTS)
    print(json.dumps({"step": "done", "ok": ok, "detail": f"{sum(r['ok'] for r in RESULTS)}/{len(RESULTS)} passed"}),
          flush=True)
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
