"""The Agenda's reminders on the phone: which to tell now, and when the next one falls.

The laptop asks the Agenda every minute (`osyr remind agenda`, osyr/remind.py); a phone cannot wake every
minute, so the app sets one exact alarm for the next reminder and asks again when it rings, when a turn of the
chat ends (the agenda may have changed) and when the phone starts. The rule of what is told is the laptop's:
each reminder once; the ones missed while the phone was off are told if their appointment began less than
12 hours ago; nothing older than two days is looked at.

    phone_remind.py due     the reminders to tell now, as one JSON line: {"due": [...], "next": <ms or null>}
    phone_remind.py next    only when the next one falls: {"due": [], "next": <ms or null>}

"next" is the time of the next reminder after now, in milliseconds since the epoch (the phone's local time
zone, as the Agenda's times are), looked for in the next 30 days. Each told reminder is
{"title", "when", "missed"}.
"""
import importlib.util
import json
import os
import sys
from datetime import datetime, timedelta

LOOK_BACK = timedelta(days=2)      # after the phone was off, how far back missed ones are looked for
MISSED_FOR = timedelta(hours=12)   # a missed one is still told if its appointment began less than this ago
LOOK_AHEAD = timedelta(days=30)    # how far ahead the next one is looked for
FMT = "%Y-%m-%d %H:%M"


def state_path():
    base = os.environ.get("XDG_STATE_HOME") or os.path.expanduser("~/.local/state")
    return os.path.join(base, "osyr", "agenda-notices.json")


def agenda_app():
    """The Agenda application's code, from the Falken copy the app carries (None if it is not there)."""
    lib = os.environ.get("FALKEN_LIB") or ""
    apps = os.environ.get("FALKEN_APPS") or os.path.join(lib, "apps")
    path = os.path.join(apps, "agenda", "agenda_app.py")
    if not os.path.isfile(path):
        return None
    if lib and lib not in sys.path:
        sys.path.insert(0, lib)
    spec = importlib.util.spec_from_file_location("osyr_agenda_app", path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def load_state(now):
    try:
        with open(state_path()) as f:
            state = json.load(f)
        return datetime.strptime(state["last"], FMT), set(state.get("told", []))
    except (OSError, ValueError, KeyError, TypeError):
        return now, set()


def save_state(upto, told, now):
    week = (now - timedelta(days=7)).strftime("%Y-%m-%d")
    path = state_path()
    os.makedirs(os.path.dirname(path), exist_ok=True)
    tmp = path + ".tmp"
    with open(tmp, "w") as f:
        json.dump({"last": upto.strftime(FMT), "told": sorted(k for k in told if k.split(" ")[1] >= week)}, f)
    os.replace(tmp, path)


def millis(t):
    return int(t.timestamp() * 1000)  # a naive time is the phone's local time


def run(command, clock=None):
    app = agenda_app()
    now = (clock or datetime.now()).replace(second=0, microsecond=0)
    if app is None:
        return {"due": [], "next": None}
    upto = now + timedelta(minutes=1)  # this whole minute
    due = []
    if command == "due":
        last, told = load_state(now)
        if last > upto:  # the clock went back
            last = now
        for n in app.notices(max(last, now - LOOK_BACK), upto):
            key = f'{n["id"]} {n["at"]:%Y-%m-%d %H:%M}'
            if key in told:
                continue
            told.add(key)
            missed = n["at"] < now
            if missed and n["start"] + MISSED_FOR < now:
                continue  # long past: no use telling it now
            due.append({"title": n["title"] or "Appointment", "when": n["when"], "missed": missed})
        save_state(upto, told, now)
    later = app.notices(upto, upto + LOOK_AHEAD)
    return {"due": due, "next": millis(later[0]["at"]) if later else None}


def main(argv):
    if len(argv) != 1 or argv[0] not in ("due", "next"):
        print(__doc__, file=sys.stderr)
        return 2
    print(json.dumps(run(argv[0]), ensure_ascii=False), flush=True)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
