"""The phone's side of OSYR's agent: the shared core (osyr.agent, the laptop's own rules) behind a line protocol.

The app starts this program once and talks to it on its standard input and output, one JSON object a line.

From the app:
    {"t": "start", "provider": {...}}        once, first: the provider (with its key: never written to disk here)
    {"t": "message", "text": "..."}          what the person wrote or said
    {"t": "answer", "answer": "yes"|"no"|"always", "said": ""}   the person's answer to the last "ask"
    {"t": "new"}                             a new conversation

To the app:
    {"t": "ready"}
    {"t": "say", "line": "..."}              a line of the chat's own (what runs, what changed)
    {"t": "text", "piece": "..."}            the answer as it arrives
    {"t": "ask", "question": "...", "always": true|false}   wait for "answer"; nothing runs meanwhile
    {"t": "event", "kind": "...", "data": {...}}
    {"t": "done"}                            the turn is over
    {"t": "error", "message": "..."}

Only this protocol goes to standard output: anything else a library prints goes to standard error (the log).
"""
import json
import os
import sys

PROTOCOL = os.fdopen(os.dup(sys.stdout.fileno()), "w", buffering=1, encoding="utf-8")
sys.stdout = sys.stderr  # a stray print never breaks the protocol
os.environ.setdefault("OSYR_FALKEN", os.environ.get("FALKEN_LIB", ""))  # where osyr.falkencli finds the host

from osyr import agent  # noqa: E402
from osyr import shell as oshell  # noqa: E402  (saved "always" permissions)

SYSTEM = (
    "You are OSYR, the assistant of this phone app. Answer briefly and in the user's language. "
    "The user dictates and you do the work with your tools. Never invent results: base your answer on "
    "what the tools return, and if a result has a hint, follow it or tell the user. "
    "If something is not among your tools, OSYR cannot do it on the phone yet: say so plainly and do not "
    "invent steps. When the user asks you to remember something about them, save it with the remember tool."
)


def send(t, **data):
    PROTOCOL.write(json.dumps(dict(t=t, **data), ensure_ascii=False) + "\n")


def receive():
    line = sys.stdin.readline()
    if not line:
        raise SystemExit(0)  # the app closed the pipe: it is gone
    return json.loads(line)


class PhoneUI(agent.UI):
    """The phone's screen. A question blocks the turn until the person taps an answer."""

    def say(self, line):
        send("say", line=line)

    def text(self, piece):
        send("text", piece=piece)

    def ask(self, question, always=None):
        send("ask", question=question, always=bool(always))
        while True:
            m = receive()
            if m.get("t") != "answer":
                continue  # nothing else is taken while a question is open
            answer = m.get("answer")
            if answer == "always" and always:
                oshell.add(always)
                return "always", ""
            if answer == "yes":
                return "yes", ""
            return "no", str(m.get("said") or "")

    def ask_yes(self, question):
        send("ask", question=question, always=False)
        while True:
            m = receive()
            if m.get("t") == "answer":
                return m.get("answer") == "yes"

    def interactive(self):
        return True

    def event(self, kind, **data):
        send("event", kind=kind, data=data)


def build(ui):
    apps = agent.Applications(os.environ.get("OSYR_APP_TOOLS"), ("remember",))
    system = SYSTEM + apps.prompt_text(phone=True)
    return agent.Agent(ui, apps, system=system, tools=apps.definitions + [agent.remember_tool(bool(apps))])


def main():
    first = receive()
    if first.get("t") != "start":
        send("error", message="the first message must be start")
        return 2
    provider = dict(first["provider"], local=False)
    me = build(PhoneUI())
    sess = me.session(provider)
    messages = [{"role": "system", "content": me.system}]
    send("ready")
    while True:
        m = receive()
        if m.get("t") == "new":
            sess = me.session(provider)
            messages = [{"role": "system", "content": me.system}]
            send("done")
        elif m.get("t") == "message":
            try:
                me.turn(messages, sess, str(m.get("text") or ""))
            except Exception as e:  # the turn failed; the conversation goes on
                send("error", message=f"{type(e).__name__}: {e}")
            send("done")


if __name__ == "__main__":
    sys.exit(main())
