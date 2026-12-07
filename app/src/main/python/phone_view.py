"""The phone's window for Falken views (what the laptop's terminal window is, falken.view).

Falken starts a view through FALKEN_VIEW_CMD; on the phone that is `phone_view.py hold APP`. The app draws the
view itself: it watches the request files and asks this program what to show.

    hold APP          keeps the view "open" (holds the lock host.view_alive looks at) until the request file says
                      {"close": true} or the lock file is gone. At most one holder per application.
    fetch APP         one JSON line: {"app", "request", "view"} | {"app", "close": true} | {"app", "message"}
    choose APP REF    follows the "choose" of the item with that reference in the view on show, then as fetch
    goto APP JSON     shows the request JSON ({"call", "args"}: the way back), then as fetch
    close APP         writes {"close": true}: the holder ends

A document view carries, in each part, "blocks": the blocks falken.view.blocks makes of its markdown, as
{"k": "heading"|"para"|"item"|"quote"|"code"|"table"|"rule", ...}, so the app never parses markdown.
Only this JSON goes to standard output.
"""
import fcntl
import json
import os
import sys
import time

LIB = os.environ.get("FALKEN_LIB")
if LIB and LIB not in sys.path:
    sys.path.insert(0, LIB)

from falken import host, view as fview  # noqa: E402

POLL = 0.5


def hold(app):
    """Returns when the view is closed. If another holder has the lock, returns at once."""
    try:
        fd = os.open(host.view_lock_path(app), os.O_RDWR | os.O_CREAT, 0o600)
    except OSError:
        return
    try:
        try:
            fcntl.flock(fd, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except OSError:
            return  # someone holds it already
        while True:
            req = host.read_view_request(app)
            if req is not None and req.get("close"):
                return
            if not os.path.exists(host.view_lock_path(app)):
                return
            time.sleep(POLL)
    finally:
        os.close(fd)  # releases the lock


def block_json(kind, data):
    if kind == "heading":
        return {"k": kind, "text": data}
    if kind == "item":
        depth, marker, text = data
        return {"k": kind, "depth": depth, "marker": marker, "text": text}
    if kind == "code":
        return {"k": kind, "lines": list(data)}
    if kind == "table":
        rows, header = data
        return {"k": kind, "rows": rows, "header": bool(header)}
    if kind == "rule":
        return {"k": kind}
    return {"k": kind, "text": data}  # para, quote


def with_blocks(view):
    if view.get("kind") == "document":
        parts = []
        for part in fview._items(view):
            part = dict(part)
            part["blocks"] = [block_json(k, d) for k, d in fview.blocks(str(part.get("text", "")))]
            parts.append(part)
        view = dict(view, parts=parts)
    return view


def show(app):
    """The result for the request on file, as a dict."""
    manifest = host.load_manifests().get(app)
    if manifest is None:
        return {"app": app, "message": "Unknown application."}
    req = host.read_view_request(app)
    if req is None or req.get("close"):
        return {"app": app, "close": True}
    source = fview.Source(manifest)
    try:
        view, message = source.fetch(req)
    finally:
        source.close()
    if view is None:
        return {"app": app, "message": message}
    return {"app": app, "request": {"call": req.get("call"), "args": req.get("args") or {}},
            "view": with_blocks(view)}


def choose(app, ref):
    """Follows the choice of the item `ref` of the view on show."""
    manifest = host.load_manifests().get(app)
    req = host.read_view_request(app)
    if manifest is None or req is None or req.get("close"):
        return show(app)
    source = fview.Source(manifest)
    try:
        view, _ = source.fetch(req)
    finally:
        source.close()
    if view is not None and view.get("kind") == "list":
        for it in fview._items(view):
            if str(it.get("ref")) == ref:
                c = it.get("choose")
                if isinstance(c, dict) and isinstance(c.get("call"), str):
                    args = c.get("args")
                    host.write_view_request(app, {"call": c["call"], "args": args if isinstance(args, dict) else {}})
                break
    return show(app)


def goto(app, text):
    try:
        req = json.loads(text)
    except ValueError:
        req = None
    if isinstance(req, dict) and isinstance(req.get("call"), str):
        args = req.get("args")
        host.write_view_request(app, {"call": req["call"], "args": args if isinstance(args, dict) else {}})
    return show(app)


def emit(result):
    sys.stdout.write(json.dumps(result, ensure_ascii=False) + "\n")


def main(argv):
    if len(argv) < 3:
        sys.stderr.write(__doc__)
        return 2
    cmd, app = argv[1], argv[2]
    if app not in host.load_manifests():
        if cmd == "hold":
            return 0
        emit({"app": app, "message": "Unknown application."})
        return 0
    if cmd == "hold":
        hold(app)
    elif cmd == "fetch":
        emit(show(app))
    elif cmd == "choose" and len(argv) > 3:
        emit(choose(app, argv[3]))
    elif cmd == "goto" and len(argv) > 3:
        emit(goto(app, argv[3]))
    elif cmd == "close":
        host.write_view_request(app, {"close": True})
    else:
        sys.stderr.write(__doc__)
        return 2
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
