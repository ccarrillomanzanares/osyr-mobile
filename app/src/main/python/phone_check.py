"""Checks the way to the model server step by step, for the settings screen's "Test connection".

Reads the provider as one JSON line on standard input ({"url", "api_key", "key_header", "model"}), prints one
JSON line per step: {"step", "ok", "detail"}. The key is sent only to the server's own address, never printed.
"""
import json
import socket
import sys
import time
import urllib.error
import urllib.parse
import urllib.request


def say(step, ok, detail):
    print(json.dumps({"step": step, "ok": ok, "detail": detail}, ensure_ascii=False), flush=True)


def main():
    p = json.loads(sys.stdin.readline() or "{}")
    url = str(p.get("url") or "").strip()
    parts = urllib.parse.urlsplit(url)
    host, port = parts.hostname, parts.port or (443 if parts.scheme == "https" else 80)
    say("address", bool(host), f"host {host!r}, port {port}, {len(url)} characters"
        + ("" if url.isascii() else ", it has characters that are not plain letters"))
    if not host:
        return 1
    t = time.monotonic()
    try:
        infos = socket.getaddrinfo(host, port, type=socket.SOCK_STREAM)
        addrs = sorted({i[4][0] for i in infos})
        say("name", True, f"{', '.join(addrs)} ({(time.monotonic() - t) * 1000:.0f} ms)")
    except OSError as e:
        say("name", False, f"{e}")
        for fam, label in ((socket.AF_INET, "IPv4 only"), (socket.AF_INET6, "IPv6 only")):
            try:
                infos = socket.getaddrinfo(host, port, fam, socket.SOCK_STREAM)
                say("name " + label, True, ", ".join(sorted({i[4][0] for i in infos})))
            except OSError as e2:
                say("name " + label, False, str(e2))
        for other in ("ccmai.org", "google.com"):
            try:
                socket.getaddrinfo(other, 443)
                say("name of " + other, True, "found")
            except OSError as e3:
                say("name of " + other, False, str(e3))
        return 1
    headers = {"User-Agent": "osyr-mobile"}
    if p.get("api_key"):
        hdr = p.get("key_header") or "Authorization"
        headers[hdr] = ("Bearer " + p["api_key"]) if hdr.lower() == "authorization" else p["api_key"]
    req = urllib.request.Request(url.rstrip("/") + "/models", headers=headers)
    try:
        with urllib.request.urlopen(req, timeout=20) as r:
            data = json.load(r)
        models = [m.get("id") for m in data.get("data", []) if isinstance(m, dict)]
        say("server", True, "models: " + (", ".join(map(str, models)) or "none listed"))
    except urllib.error.HTTPError as e:
        why = {401: "the key is wrong or missing", 403: "the key is wrong or missing"}.get(e.code, "")
        say("server", False, f"HTTP {e.code} {why}".strip())
        if e.code in (401, 403) and p.get("api_key"):
            # the key may be right and sent the wrong way: try the other usual header, to the same server only
            chosen = (p.get("key_header") or "Authorization").lower()
            other = "X-API-Key" if chosen == "authorization" else "Authorization"
            value = ("Bearer " + p["api_key"]) if other == "Authorization" else p["api_key"]
            retry = urllib.request.Request(req.full_url, headers={"User-Agent": "osyr-mobile", other: value})
            try:
                with urllib.request.urlopen(retry, timeout=20):
                    pass
                say("other header", True, other)
            except (urllib.error.URLError, OSError):
                pass
        return 1
    except (urllib.error.URLError, OSError, ValueError) as e:
        say("server", False, str(getattr(e, "reason", e)))
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
