# osyr-mobile — context for Claude Code

OSYR for phones: an **Android app** with the OSYR assistant (the owner's choice, 7 Dec 2026). Not a replacement OS.
It installs on any Android phone, without changing its system.

- **What it is:** the chat, voice and the Falken applications (Notes, Agenda, Music, Photos, Mail, browser, office…)
  with the same rules as OSYR on the laptop. The model is either small and on the phone (1-4B with llama.cpp) or the
  user's own server (the 35B) or an external provider.
- **What is shared with OSYR** (github.com/ccarrillomanzanares/osyr, checked out at ~/osyr): the Falken protocol and
  applications (~/falken), the security rules (~/osyr/docs/SECURITY.md, SECURITY-PLAN.md), the benchmark families
  (~/osyr/bench/wordings). Read ~/osyr/CLAUDE.md, docs/ARCHITECTURE.md and docs/APPS-PLAN.md first.
- **First step:** write docs/PLAN.md (what is shared and how, model on the phone, voice, security on Android,
  building on this VPS, hours) and ask the owner its decisions before writing code.
- **Disk:** the VPS has about 65 GB free (7 Dec 2026). The Android SDK, NDK and Gradle caches take about 15-20 GB;
  keep models out of the repository.
- Project language: English everywhere (docs, comments, file names, UI messages), as in OSYR.
- The rules in ~/.claude/CLAUDE.md apply (answers to the owner in Spanish, short; agent organization; version numbers).
