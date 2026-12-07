"""The phone's side of OSYR's device sync (docs/SYNC-PLAN.md; the protocol and the code are OSYR's: osyr.sync).

The phone only joins a space a laptop made (`osyr sync on` and `osyr sync add` are run there): this program runs
the laptop's own functions (osyr/sync/cli.py: join, now, devices, off) with the phone's folders and its questions
asked on the screen instead of a terminal.

    phone_sync.py status | crypto | join | now | devices | off

The app writes one JSON line first (the request; for join {"server", "code", "name"}; for off {"confirm": "yes"}),
then reads JSON lines:
    {"t": "say", "text": "..."}            what the laptop's command would print (progress)
    {"t": "digits", "digits": "123456"}    join: the check digits; the app answers {"answer": "yes"|"no"}
    {"t": "ask", "question": "..."}        a key change from another device; the app answers
                                           {"answer": "yes"|"no"|"wait"} ("wait": nobody to ask, as the timer)
    {"t": "result", "ok": true|false, "code", "text", ...}   the last line
Only "yes" is a yes; anything else, or the app gone, is not. Only this protocol goes to standard output.

The data are the folders the phone's applications use: HOME is the app's files/home, so ~/Notes, ~/Calendar,
~/.local/share/osyr/chats and memory.json (NOTES_DIR / AGENDA_DIR when set); ~/Documents only if it exists. The
keys and the state are in ~/.local/share/osyr/sync (0700, files 0600), never backed up (the app allows no backup).
One sync at a time: a lock on that folder.
"""
import fcntl
import json
import os
import re
import signal
import sys
import time

PROTOCOL = os.fdopen(os.dup(sys.stdout.fileno()), "w", buffering=1, encoding="utf-8")
sys.stdout = sys.stderr  # a stray print never breaks the protocol
os.environ.setdefault("OSYR_FALKEN", os.environ.get("FALKEN_LIB", ""))  # where the sources find the Falken apps

from osyr.sync import cli  # noqa: E402

LAST = "last.json"
DEFAULT_NAME = "phone"

# The laptop's words for what the phone does another way
PHONE_WORDS = (
    ("Run osyr sync now in a terminal to answer; until then this device sends nothing.",
     "Open OSYR to answer; until then this phone sends nothing."),
    ("(osyr sync now, in a terminal)", "(open OSYR to take it)"),
    ("(osyr sync now asks again)", "(asked again at the next sync with OSYR open)"),
    ("osyr sync off, then join again", "leave sync on this phone, then join again"),
    ("run osyr sync off, then join again", "leave sync on this phone, then join again"),
    ("Run osyr sync off, then join again.", "Leave sync on this phone, then join again."),
)


def send(t, **data):
    PROTOCOL.write(json.dumps(dict(t=t, **data), ensure_ascii=False) + "\n")


def answer(default="no"):
    """The app's answer: one line, JSON {"answer": ...} or the bare word. The app gone: the default."""
    line = sys.stdin.readline()
    if not line:
        return default
    try:
        said = json.loads(line)
        said = said.get("answer", "") if isinstance(said, dict) else str(said)
    except ValueError:
        said = line
    said = str(said).strip().lower()
    return said if said in ("yes", "no", "wait") else default


def phone_words(text):
    for laptop, phone in PHONE_WORDS:
        text = text.replace(laptop, phone)
    return text


def sync_dir():
    from osyr.sync import keys
    return keys.default_dir()


class PhoneAccount(cli.Account):
    """The laptop's account, with the phone's folders: those its applications use; Documents only if there."""

    def sources(self):
        from osyr.sync import sources as S
        found = S.default_sources()
        doc = found.get("doc")
        if doc is not None and not os.path.isdir(doc.root):
            del found["doc"]
        return found


def crypto_check():
    from osyr.sync import crypto
    try:
        crypto._load()
        return {"crypto": "ok"}
    except crypto.Unavailable as e:
        return {"crypto": "unavailable", "detail": str(e)[:400]}


NO_CRYPTO = ("This phone cannot encrypt for sync (OSYR's encryption library did not load), so sync cannot work "
             "here. Please send a problem report.")


# --- One sync at a time ---------------------------------------------------------------------------

class Busy(Exception):
    pass


class Lock:
    def __enter__(self):
        d = sync_dir()
        os.makedirs(d, mode=0o700, exist_ok=True)
        os.chmod(d, 0o700)
        self.fd = os.open(os.path.join(d, ".lock"), os.O_RDWR | os.O_CREAT | os.O_NOFOLLOW | os.O_CLOEXEC, 0o600)
        try:
            fcntl.flock(self.fd, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            os.close(self.fd)
            raise Busy() from None
        return self

    def __exit__(self, *exc):
        fcntl.flock(self.fd, fcntl.LOCK_UN)
        os.close(self.fd)


# --- What the app shows -----------------------------------------------------------------------------

def report(r):
    """A cycle's report (engine.cycle) as the app shows it."""
    out = {"sent": int(r.get("sent", 0)), "received": int(r.get("received", 0)), "deleted": int(r.get("deleted", 0)),
           "conflicts": [f"{c.get('kind')} {c.get('id')}: {c.get('what')} (from {c.get('from')})"
                         for c in r.get("conflicts", [])],
           "warnings": [phone_words(w) for w in r.get("warnings", [])]}
    if r.get("rotated"):
        out["rotated"] = f"New key taken (from {r['rotated'].get('from')})."
    return out


def save_last(result):
    """The last sync's result, for the Sync screen (0600 in the sync folder)."""
    d = sync_dir()
    if not os.path.isdir(d):
        return
    path = os.path.join(d, LAST)
    tmp = path + ".tmp"
    fd = os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC | os.O_NOFOLLOW | os.O_CLOEXEC, 0o600)
    with os.fdopen(fd, "w", encoding="utf-8") as f:
        json.dump(result, f, ensure_ascii=False)
    os.replace(tmp, path)


def load_last():
    try:
        with open(os.path.join(sync_dir(), LAST), encoding="utf-8") as f:
            got = json.load(f)
        return got if isinstance(got, dict) else None
    except (OSError, ValueError):
        return None


def failure(code, text):
    return {"ok": False, "code": code, "text": phone_words(text)}


def guarded(fn):
    """The laptop's mapping of errors (cli.run), for the phone: a plain sentence, never a traceback."""
    from osyr.sync.client import Refused as ServerRefused, SyncError
    from osyr.sync.crypto import Unavailable
    try:
        return fn()
    except Busy:
        return failure("SYNC_BUSY", "Another sync is running; try again in a moment.")
    except cli.Stop as e:
        return failure(e.code, e.text)
    except ServerRefused:
        return failure("SYNC_REFUSED", "The sync server refused this phone: it was forgotten from another device "
                                       "(or its token is wrong). Leave sync on this phone, then join again if it "
                                       "should sync.")
    except (SyncError, ValueError) as e:
        return failure("SYNC_SERVER", f"Sync failed: {e}")
    except Unavailable:
        return failure("SYNC_NO_CRYPTO", NO_CRYPTO)
    except (Exception, RecursionError) as e:  # noqa: BLE001  (the last resort)
        print(f"phone_sync: {type(e).__name__}: {e}", file=sys.stderr)
        return failure("SYNC_FAILED", f"Sync stopped: {type(e).__name__}. It is tried again at the next sync.")


# --- The commands -----------------------------------------------------------------------------------

def status(_req):
    """Without the network: joined or not, the server, this phone's name, the devices this phone knows, the
    last result."""
    from osyr.sync import keys
    out = {"ok": True, "joined": False, **crypto_check()}
    try:
        k, me = keys.load_state(sync_dir())
    except FileNotFoundError:
        return out
    except Exception as e:  # noqa: BLE001  (an unreadable keys file: said, not hidden)
        return {**out, "ok": False, "code": "SYNC_STATE", "text": f"The sync keys cannot be read: {e}"}
    out["server"] = me.server
    if k is None:
        out["unfinished"] = True  # a join that did not finish: the next join starts again
        return out
    acc = PhoneAccount()
    acc.keys, acc.me = k, me
    try:
        st = acc.state()
        out["devices"] = [cli.S_clean(d.get("name") or d.get("device", "")[:8]) for d in st.devices]
        out["name"] = next((cli.S_clean(d.get("name")) for d in st.devices if d.get("device") == me.device), "")
    except (OSError, ValueError):
        out["devices"] = []
    out["joined"] = True
    out["last"] = load_last()
    return out


def leave_unfinished(acc):
    """A join that stopped before this phone held the keys: the server forgets it, its files go."""
    from osyr.sync import keys
    try:
        k, me = keys.load_state(acc.dir)
    except FileNotFoundError:
        return
    except Exception:  # noqa: BLE001
        k, me = None, None
    if k is not None:
        return  # (joined: never removed here)
    if me is not None and me.token:
        try:
            from osyr.sync.client import Client
            Client(me.server, me.token).forget(me.device)
        except Exception:  # noqa: BLE001  (unconfirmed devices are dropped by the server anyway)
            pass
    for f in ("keys.json", "state.json", LAST):
        try:
            os.remove(os.path.join(acc.dir, f))
        except FileNotFoundError:
            pass


def join(req):
    server = str(req.get("server") or "").strip().rstrip("/")
    code = re.sub(r"\s+", "", str(req.get("code") or ""))
    name = " ".join(str(req.get("name") or "").split())[:40] or DEFAULT_NAME
    if not server or not code:
        return failure("SYNC_BAD_REQUEST", "Write the server's address and the code the laptop shows.")
    c = crypto_check()
    if c["crypto"] != "ok":
        return {**failure("SYNC_NO_CRYPTO", NO_CRYPTO), **c}
    acc = PhoneAccount()
    leave_unfinished(acc)  # (a join stopped halfway before: started again)
    if acc.exists():
        return failure("SYNC_ALREADY_ON", "This phone already syncs (leave sync first).")

    def out(text):
        m = re.search(r"Check digits:\s*(\d{3})\s?(\d{3})", str(text))
        if not m:
            send("say", text=phone_words(str(text)))
            return
        send("digits", digits=m.group(1) + m.group(2))
        if answer("no") != "yes":
            raise cli.Stop("SYNC_PAIR_DECLINED", "Not the same digits: stopped, nothing was taken. Say no on the "
                                                 "laptop too.")
        send("say", text="Waiting for the laptop's yes...")

    done = False
    try:
        r = cli.join(server, code, name, acc, out=out)
        done = True
    finally:
        if not done:
            leave_unfinished(acc)
    result = {"ok": True, "code": "OK", "text": f"Joined as '{name}'.", **report(r), "at": int(time.time())}
    save_last(result)
    return result


def now(_req):
    acc = PhoneAccount().load()
    st = acc.state()
    waiting = []

    def approve(question):
        send("ask", question=question)
        said = answer("wait")
        if said != "yes":
            waiting.append(question)
        return True if said == "yes" else (False if said == "no" else None)

    eng = acc.engine(st, approve=approve)
    cli.finish_rotation(acc, st, eng, out=lambda *_: None)  # (the phone never forgets a device: nothing to do)
    r = eng.cycle()
    result = {"ok": True, "code": "OK", **report(r), "at": int(time.time())}
    if waiting:
        result["key_question"] = waiting[-1]
        result["warnings"] = [w for w in result["warnings"] if not w.startswith(waiting[-1])]
    result["text"] = phone_words(cli.report_text(r))
    save_last(result)
    return result


def devices(_req):
    lines = []
    cli.devices(PhoneAccount(), out=lambda text: lines.append(str(text)))
    return {"ok": True, "code": "OK", "lines": lines}


def off(req):
    said = "y" if str(req.get("confirm", "")).strip().lower() == "yes" else "n"
    lines = []
    cli.off(PhoneAccount(), out=lambda text: lines.append(str(text)), ask=lambda _q: said)
    try:
        os.remove(os.path.join(sync_dir(), LAST))
    except FileNotFoundError:
        pass
    return {"ok": True, "code": "OK", "text": "Sync is off on this phone. Your notes and agenda stay. On the laptop, "
                                              "forget this phone too (osyr sync forget) so the others change keys."}


COMMANDS = {"status": status, "crypto": lambda _r: {"ok": True, **crypto_check()}, "join": join, "now": now,
            "devices": devices, "off": off}
LOCKED = ("join", "now", "off")


def main(argv):
    if len(argv) != 2 or argv[1] not in COMMANDS:
        send("result", ok=False, code="SYNC_USAGE", text="usage: phone_sync.py " + "|".join(COMMANDS))
        return 2
    # Killed (the app gave up): the finally blocks still run (an unfinished join is undone)
    signal.signal(signal.SIGTERM, lambda *_: sys.exit(1))
    line = sys.stdin.readline()
    try:
        req = json.loads(line) if line.strip() else {}
    except ValueError:
        req = {}
    req = req if isinstance(req, dict) else {}
    command = argv[1]

    def run():
        if command in LOCKED:
            with Lock():
                return COMMANDS[command](req)
        return COMMANDS[command](req)
    result = guarded(run)
    if command == "now" and not result.get("ok") and result.get("code") not in ("SYNC_BUSY", "SYNC_OFF"):
        save_last({**result, "at": int(time.time())})
    send("result", **result)
    return 0 if result.get("ok") else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv))
