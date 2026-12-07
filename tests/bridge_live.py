"""Drive osyr_phone.py as the app does, against a provider, and print the protocol.

    OSYR_TEST_URL=http://127.0.0.1:PORT/v1 [OSYR_TEST_MODEL=...] [OSYR_TEST_KEY=... OSYR_TEST_HEADER=X-API-Key] \
        python3 tests/bridge_live.py "message" ...

With OSYR's scripted model (~/osyr/bench/scripted_model.py) it needs no real model. Every question is
answered "yes", and shown. Runs in a fresh HOME: no real data is touched.
"""
import json
import os
import subprocess
import sys
import tempfile

HERE = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
MAIN = os.path.join(HERE, "app", "src", "main")


def main(texts):
    home = tempfile.mkdtemp(prefix="osyr-bridge-")
    env = {k: v for k, v in os.environ.items() if not k.startswith(("XDG_", "OSYR_TEST_"))}
    env.update(HOME=home, PYTHONPATH=os.path.join(MAIN, "osyr-lib"), FALKEN_LIB=os.path.join(MAIN, "falken"),
               FALKEN_APPS=os.path.join(MAIN, "falken", "apps"), FALKEN_VIEW_CMD="none")
    p = subprocess.Popen([sys.executable, "-u", os.path.join(MAIN, "python", "osyr_phone.py")], env=env, cwd=home,
                         stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True)
    provider = {"name": "server", "url": os.environ["OSYR_TEST_URL"], "model": os.environ.get("OSYR_TEST_MODEL", ""),
                "context": 32768}
    if os.environ.get("OSYR_TEST_KEY"):
        provider.update(api_key=os.environ["OSYR_TEST_KEY"], key_header=os.environ.get("OSYR_TEST_HEADER"))

    def send(**m):
        p.stdin.write(json.dumps(m) + "\n")
        p.stdin.flush()

    def until_done():
        answer = []
        for line in p.stdout:
            m = json.loads(line)
            if m["t"] == "text":
                answer.append(m["piece"])
                continue
            if answer:
                print("ANSWER:", "".join(answer).strip())
                answer = []
            if m["t"] == "ask":
                print("ASK:", m["question"], "-> yes")
                send(t="answer", answer="yes")
            elif m["t"] in ("done", "ready"):
                return m["t"]
            else:
                print(m["t"].upper() + ":", json.dumps({k: v for k, v in m.items() if k != "t"}, ensure_ascii=False)[:300])
        return "eof"

    send(t="start", provider=provider)
    if until_done() != "ready":
        return 1
    for text in texts:
        print("\nYOU:", text)
        send(t="message", text=text)
        until_done()
    p.stdin.close()
    p.wait(timeout=30)
    notes = os.path.join(home, "Notes")
    print("\nNotes on disk:", sorted(os.listdir(notes)) if os.path.isdir(notes) else "none")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:] or ["Apunta que tengo que comprar leche y pan", "¿Qué tengo apuntado?"]))
