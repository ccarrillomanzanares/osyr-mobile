# OSYR for phones — plan

7 December 2026. An ordinary Android app with the OSYR assistant and the Falken applications (the owner, 7 Dec 2026).
It installs like any other app and changes nothing in the phone's system. This plan says what is shared with OSYR
and how, which model answers, voice, security, how it is built and tested on the VPS, and the hours. The
decisions taken by the owner are at the end (D1–D8).

Read with it: `~/osyr/docs/ARCHITECTURE.md` (the agent, "Falken applications"), `~/osyr/docs/APPS-PLAN.md`,
`~/osyr/docs/SECURITY.md` and `SECURITY-PLAN.md`, `~/falken/README.md` and `~/falken/reference/README.md`.

## 1. What the app is, and is not

- **Is:** the OSYR chat (written and spoken) and the Falken applications (Notes, Agenda, Mail, Photos, Music; later
  the office ones and the browser), with the same rules as on the laptop: the person dictates and the assistant
  does the work, every change can be undone, deleting and sending ask with the application's own preview, what
  comes from outside is data and not instructions, nothing leaves the phone to a remote model without a yes.
- **Is not:** a launcher, a replacement of the phone's system, or a remote control of the laptop. There is no shell,
  no `osyr box`, no `osyr sys`/`net`/`update`: the phone's system manages itself. The assistant on the phone has
  only the applications' tools, `remember` and reminders. This removes the largest risk the laptop has (the
  assistant's shell, `shellguard.py`) instead of porting it.

## 2. The shape

```
 Android app (Kotlin, Jetpack Compose)
 ├─ Chat screen, voice button, the questions (tap yes/no), the views of the applications (native)
 ├─ Bridge Kotlin ⇄ Python (one call: "a message from the person" → events: text, tool call, question, view)
 ├─ Embedded CPython 3.14 (arm64)
 │   ├─ osyr agent core  ← the same Python as the laptop's chat (section 3)
 │   ├─ Falken host      ← ~/falken/reference/python/falken (host.py, app.py, mcp.py), unchanged
 │   └─ Falken apps      ← ~/falken/apps (notes, agenda, mail, photos, music…), unchanged, data paths by env vars
 ├─ Model: the person's server (the 35B, llama-hardened) │ an external provider │ llama.cpp on the phone (NDK)
 ├─ Voice: sherpa-onnx (whisper small + Piper voices, the laptop's models), on the phone
 └─ Android pieces: notifications for reminders, Media3 player for Music, MediaStore for Photos, Keystore for keys
```

## 3. What is shared with OSYR, and how

The rule: **one copy of every rule.** If the phone carried its own copy of the confirmation, taint or provider
rules, the two would drift and the phone's would never be tested by the benchmark.

| Piece | Where it lives today | On the phone |
|---|---|---|
| Falken protocol, host, confirm tokens, audit, undo | `~/falken/reference/python/falken` (2,300 lines, stdlib only) | Unchanged, embedded. Synced from a commit, as `scripts/falken-sync.sh` does for the image |
| Falken apps | `~/falken/apps` (stdlib only; no GTK, D-Bus or Qt) | Notes, Agenda, Photos, Mail, Sheets/Documents/Slides logic: unchanged, data folders given by `NOTES_DIR`, `AGENDA_DIR`… |
| Tools built from the apps, taint, "Content from outside" line, who is asked, remote-provider consent, `KEPT_HERE`, memory, digest | Functions inside `osyr-chat` (2,978 lines, a terminal program: `application_tools`, `tools_for`, `risk_now`, `after_outside`, `kept_here`, `run_tool`, `to_model`, `sealed`…) and `osyr/falkencli.py`, `memory.py`, `claude.py`, `ai.py` | **Lifted into a library in the OSYR repository** (`osyr/agent/`), used by `osyr-chat` and by the phone. `osyr-chat` keeps only the terminal, the shell, sudo, the box and the voice of the laptop. See D1 |
| Benchmark families and wordings | `~/osyr/bench/wordings` (163 files), `bench/tasks` | The apps' wordings families run against the phone's core on the VPS (section 8) |
| Security rules | `SECURITY.md`, `SECURITY-PLAN.md` | Section 6: each rule, what enforces it on the laptop, what enforces it on the phone |

**What is not shared and is written for the phone:**

- **The views.** Falken's view is a terminal (`view.py`, `picture.py` with sixel). A view is data (`kind`
  document with `parts`, or list with `items` and `choose`), so the phone draws it with one native renderer for
  every application; the references (part numbers, `Tue 17:00`) are shown as on the laptop.
- **Music's player.** The app runs `ffmpeg`, `systemd-run`, `wpctl` and signals; on the phone the playlist and tag
  logic stays and playback is Media3 (a small "player" interface the app calls through the bridge). This is a
  change in Falken (a player back-end chosen by an env var), done there, with its tests.
- **Photos' pictures:** read from `Pictures`/`DCIM` with the media permission; shown natively.
- **Exports that need LibreOffice or `pdftoppm`** (PDF, .docx, .xlsx, page images): not on the phone in the first
  versions; the applications already answer when the converter is missing.
- **The browser:** depends on WPE/cog, sway and a WebKit extension. Rewritten later on Android's WebView with the
  same capabilities (read, find, item, fill, press, the preview ticket, password fields refused). Last.

**How the Python runs.** Two ways, chosen in the first step (phase 0) by trying both:

- Chaquopy 17.2 (MIT since 12.0.1, Python 3.10–3.15, minSdk 24, AGP up to 9.5): Kotlin calls Python directly;
  `ssl` with its own CA list. It has no `python3` program to start, so the Falken host's child processes (one per
  application call) would become threads with pipes: a change of how the host starts an app.
- The official CPython Android package (python.org, 3.14.10 and 3.15.2, 25 Oct 2026) with a small launcher placed
  where Android lets an app run its own programs (the native-library folder). The host starts each application as
  a real child process, exactly as on the laptop.

Recommended: the official package, if the launcher works on the owner's phone, because the host and the apps then
run unchanged and each application call is its own process, as on the laptop. Chaquopy otherwise.

## 4. Which model answers

The same three as on the laptop, the same OpenAI-compatible request, the same provider settings:

1. **The person's own server.** For the owner, the Qwen4-35B-A3B on this VPS (llama-hardened). Paired from the phone by
   scanning the QR the pairing page shows (`/osyr-diag/pair`, SECURITY-PLAN 2.7 fixed first). Measured on the
   wordings: 93 % (mp1, 7 Dec). The best answers, and nothing on the phone's battery.
2. **An external provider** with the person's key (Claude through `claude.py`, or any OpenAI-compatible one).
3. **On the phone**, llama.cpp through the NDK (arm64, `examples/llama.android` as the start). Without network.

What is known about 3: on a Snapdragon 8 Gen 3 one report gives a 4B Q4 at 2.4–3 tokens/s written and about
15 tokens/s read. With Notes and Agenda the fixed prompt is about 4,700 tokens (form A, `named`): five minutes the
first time (then kept on disk, as the laptop keeps it), and 30–60 s for a short answer. The 4B scores 87 % on the
wordings, the 2B 23 points less than the 4B on the families (24 Nov). So the model on the phone is an offline
option measured on the owner's phone, not the base (on the Redmi 15C it is not usable for the applications: section
10). The models are downloaded by the app, never inside the APK nor in this
repository. See D2.

## 5. Voice

- **Recognition and speech on the phone** with sherpa-onnx (v2.0.3, an Android library): Whisper small and the Piper
  voices the laptop uses (`~/osyr/models/whisper`, `models/piper`). Downloaded once by the app (~190 MB + one voice
  of ~60 MB). Nothing heard leaves the phone.
- Android's own recogniser is not the default: on many phones it sends the audio to Google. It can be an option.
- Listening only while the person holds the button (or after tapping it, until silence), with the app open:
  Android does not let an app start the microphone from the background, and OSYR does not listen all the time.
- Short spoken answers, as the laptop's voice mode (ARCHITECTURE: "Using it by voice").
- **A spoken "yes" does not confirm** deleting, sending or spending (R4: a played sound could answer). The question
  is answered by a tap on the screen. See D5.

## 6. Security on Android

Each rule of OSYR, what enforces it on the laptop, and what enforces it on the phone.

| Rule | Laptop | Phone |
|---|---|---|
| Code decides, not the model (R1) | the chat and the host | the same code (section 3) |
| Delete, send, spend ask with the app's preview; the model never holds a token (R4) | Falken host + `sealed()` in the chat | the same code; the question is a native dialog answered by a tap, never by the model and never by voice |
| What comes from outside is data; the turn is tainted (R2, 1.2) | `run_tool`, `after_outside` | the same code |
| A mail is not an instruction; sending always asks with the whole mail | Mail app + chat | the same code |
| Nothing goes to a remote model without a yes, per conversation and app | `application_allowed`, `kept_here` | the same code |
| Secrets never reach the model (provider key, mail password) | typed apart, files 0600, separate users | typed in a native field the model never sees; kept encrypted with a key of the Android Keystore; the Python side receives them only for the call that needs them |
| Places the assistant never reads (keys, its own settings) (R5) | `zones.py`, bwrap | the app's private storage: other apps cannot read it; the assistant has no file tool on the phone |
| The assistant's shell, `shellguard` | 1,200+ cases | **there is no shell** |
| Each application call in a box of its own (F.1) | bwrap per call (planned) | not available to an ordinary app. Child processes at least (section 3); `isolatedProcess` services to be tried later (no permissions, no network) |
| Network: nothing listens; https only | nftables, loopback | nothing listens (no server, no exported service); Network Security Config: https only, no user-added CAs |
| Signed releases, key off the build server (R7) | `sign-release.sh` on the owner's computer | the APK's signing key on the owner's computer, never on the VPS; the VPS signs only test builds with a debug key. See D7 |
| Test switches do nothing in production (R9) | `/etc/osyr/testing` | the switches compiled only into the debug build |
| Logged, and only the person sends a problem report | audit, journal, `osyr-diag` | Falken's audit log in private storage; a report the person sends, with the same closed list (counts, codes, never texts) to the same receiver |
| Backups | `osyr backup` without keys | `allowBackup="false"` (Android's cloud backup would copy notes and keys to Google); export is the person's act |
| The phone in someone else's hands | LUKS, screen lock | Android's own encryption and lock; optional: unlock with fingerprint before the app opens, and before sending |

New on the phone: permissions are asked when first needed (microphone, notifications, photos, music, exact alarms
for reminders), never at the start; nothing is exported to other apps except the launcher; no Google Play
services, no analytics.

**Limits by design** (written as in SECURITY.md): the applications run with the app's rights, all in the app's own
sandbox; there is no box per call yet; whatever another app can do with a file the person exports is out of reach.

## 7. Where the data are

Falken keeps standard formats so that there is a way out (Markdown, iCalendar, Maildir, `.m3u8`, OpenDocument). On
the laptop the way out is the box; on the phone it is other apps. Proposed (D3): the data in the app's private
storage, and the way out is "share" or "export" (Android's share sheet), asked for by the person. A shared folder
that any file manager opens is the other choice: easier to reach, but readable by every app with the storage
permission. Photos and Music read the phone's own media folders, read-only, and keep albums and playlists in the
private storage.

Sync with the laptop's `~/Notes`, `~/Calendar/agenda.ics` and `~/Mail` is not in the first versions (D8).

## 8. Building and testing on this VPS

- **Tools** (Linux, command line, no Android Studio): JDK 17, Android command-line tools, SDK platform 36, build
  tools 36, NDK r28 (the default of AGP 9.5), Gradle 9.6, AGP 9.5. About 15–20 GB in `~/android-sdk` and
  `~/.gradle`; 65 GB free today. Only arm64-v8a. minSdk 29 (Android 10), targetSdk 36.
- **No emulator.** The VPS has no KVM; Android's emulator without it is too slow to use. So:
  1. **The Python core** (agent, host, apps) is tested on the VPS as Python: OSYR's and Falken's tests as they are,
     plus the phone's own (data folders, the bridge's events).
  2. **The model, the prompt and the tools as the phone sends them**: the benchmark's wordings families of Notes,
     Agenda, Mail, Photos and Music run against the phone's core on the VPS (x86, same Python), with the 35B here
     and the 4B/2B; the numbers are comparable with OSYR's runs. A driver for the core, not a pseudo-terminal.
  3. **The Kotlin side**: JVM unit tests and Robolectric (the bridge, the views, the dialogs) in the build.
  4. **On a real phone**: the owner's, with a debug APK downloaded from a private address on ccmai.org (or `adb` over
     wifi if he wants). Each version gets a short checklist (start, pairing, a note by voice, a reminder fires, a
     confirmation, the model on the phone).
  5. Firebase Test Lab (real phones in Google's cloud; 5 runs a day free) only if the owner agrees: it is an outside
     service with a Google account.
- **Version numbers:** the app's own, `v0.1.0` first, by the owner's rule (`~/osyr/docs/VERSIONING.md` applies as is).
- **Publishing:** the signed APK at `ccmai.org/osyr/mobile/` with its sha256. Google's developer verification is
  enforced in four countries since 30 Sep 2026 and worldwide in 2027; until then a downloaded APK installs with
  Android's usual warning. Later: register as a developer (identity, package name, key) or F-Droid (they build from
  source; llama.cpp and an embedded Python there are untried). Decided when the app is ready, not now.

## 9. Phases and hours

Hours are of my work with agents; the waits are named apart. Each phase ends with its tests and, at the end of a
phase that touches security, an independent review (opus) of the code.

| Phase | What | Hours | Waits / needs |
|---|---|---|---|
| 0. Trial | Install the tools; an APK that runs Notes through the Falken host in embedded Python, both ways of section 3; size of the APK; on the owner's phone | 4–6 | The owner installs one APK and says what he sees |
| 1. Shared core | `osyr/agent/` lifted out of `osyr-chat`, in the OSYR repository; `osyr-chat` uses it; all OSYR tests and a wordings run show no change | 8–12 | a Lambda run of the wordings (about 2 h), or the 35B here |
| 2. v0.1.0 | Chat, pairing with the server, an external provider, Notes and Agenda, the native views, questions by tap, reminders as notifications, undo, the problem report | 12–16 | the owner's phone |
| 3. Voice | sherpa-onnx, Whisper small, Piper; spoken answers | 6–8 | |
| 4. Mail, Photos, Music | Mail (account set up only by the person), Photos from the media folders, Music with Media3 (the player back-end in Falken) | 10–14 | the owner's test mail account (the one already planned for OSYR) |
| 5. Model on the phone | llama.cpp NDK, download of the model, measured on the Redmi 15C (2B and 0.8B on the CPU; it has no GPU back-end worth trying) | 4–6 | |
| 6. Review and benchmark | The phone's core on every applications family; security review of the whole app | 4–6 | |

About 45–70 hours in all. Phases 2 to 5 can partly go in parallel once phase 1 is done.

## 10. Decisions

Taken by the owner on 7 Dec 2026:

| # | Question | Decision |
|---|---|---|
| D1 | The agent's rules: shared with the laptop or copied? | **Shared**: lifted from `osyr-chat` into a library of the OSYR repository (`osyr/agent/`), used by both; checked with OSYR's tests and a wordings run |
| D2 | Which model answers by default? | **The person's own server** (the 35B); the model on the phone is an option measured in phase 5 |
| D3 | Where the data live? | **Private to the app**, out by "share/export" when the person asks |
| D4 | Which phone is the test phone? | **the owner's Redmi 15C** (below) |
| D6 | First applications in v0.1.0 | **Notes and Agenda**; Mail, Photos and Music in phase 4 |

Asked, not answered yet; the plan follows the recommended one until the owner says otherwise:

| # | Question | Followed for now | Other |
|---|---|---|---|
| D5 | Voice | Local (sherpa-onnx); a spoken yes never confirms | Android's recogniser (sends audio to Google on many phones) |
| D7 | The APK's signing key | On the owner's computer, as OSYR's releases; the VPS signs only test builds | On the VPS |
| D8 | Sync with the laptop | Later, after v0.1.0 | In v0.1.0 |

### The test phone: Redmi 15C

8 GB of memory, MediaTek Helio G81-Ultra (2 Cortex-A75 at 2 GHz and 6 Cortex-A55; Mali-G52 graphics), Android 15
with Xiaomi's HyperOS 2.0 (build 2.0.221.0). What it changes in this plan:

- **The model on the phone (phase 5) is not usable on it for the applications.** The two fast cores are about a
  third of a Snapdragon 8 Gen 3, where a 4B already writes only 2–3 tokens/s; there is no Adreno (OpenCL) nor
  Hexagon. Expected, to be measured: the 2B at about 1–2 tokens/s and minutes to read the fixed prompt. Phase 5
  shrinks to one measurement of the 2B (and the 0.8B, for the record) on this phone; the server is the way here.
- **Voice:** Whisper small on these cores is likely several times slower than speech. Phase 3 measures Whisper
  small, base and a streaming model of sherpa-onnx on the phone and keeps the one that answers in about a second
  after the person stops, with the quality checked in Spanish and English.
- **Memory:** 8 GB shared with HyperOS; the app without a local model must stay small (Python + the apps: target
  under 200 MB in use).
- **HyperOS stops apps in the background** more than plain Android. Reminders use exact alarms
  (`SCHEDULE_EXACT_ALARM`/`USE_EXACT_ALARM`) and notifications; the app tells the person once how to allow it to
  start by itself (HyperOS "Autostart"), and the phone checklist includes a reminder with the screen off.
- The phone is arm64 and Android 15, inside minSdk 29 / targetSdk 36.

## 11. Status

- 7 Dec 2026: plan written; D1–D4 and D6 decided by the owner; D5, D7, D8 follow the recommended choice until he
  answers. Next: phase 0.
- 7 Dec 2026, phase 0 started. On the VPS: JDK 17, Android command-line tools, SDK 36, build tools 36, NDK
  r28c (`~/android-sdk`, 2.7 GB), Gradle 9.6 with AGP 9.5.3 (Kotlin built into AGP, no Kotlin plugin). Python is
  python.org's 3.14.10 for Android (`scripts/fetch-python.sh`, sha256 checked, `third_party/`, not in git); Falken
  is OSYR's synced copy, Notes and Agenda only (`scripts/falken-sync.sh`). The way chosen to try first: the
  official package with a launcher (`libpylaunch.so`, `Py_BytesMain`) run from the native-library folder and
  `python3` on PATH as a link to it, so the Falken host starts every application as a child process, as on the
  laptop; no JNI. The trial (`app/src/main/python/smoke.py`: Python, stdlib, ssl, https, time zones, a child
  process, Notes create/add/get/delete-asks/undo, Agenda add/find) passes 8 of 8 on the VPS. Debug APK 13 MB, sent
  to the owner to run on the Redmi 15C. Phase 1 (the shared core) runs in parallel in OSYR's branch `agent-core`.
- 7 Dec 2026, **phase 0 passed on the Redmi 15C** (trial 0.0.3, 8 of 8, twice). What the phone taught, now in the
  build: AGP leaves asset folders starting with `_` out unless `ignoreAssetsPattern` says otherwise (`zipfile/_path`);
  Python's zoneinfo cannot read Android's time zone file, so `tzdata` 2026.6 from PyPI is bundled (sha256 checked);
  OpenSSL 3 does not find Android's certificate authorities by their file names (the old subject hash), so the app
  writes the system's ones (`/apex/com.android.conscrypt/cacerts`, never user-added) to one `cacerts.pem` at every
  start and sets `SSL_CERT_FILE`. Times on the phone, warm (second run; the first one writes the `.pyc`): a Notes
  call as a child process 0.34 s (0.47 s cold), the whole trial 3.5 s; unpacking at first start a few seconds. The
  official CPython package with the launcher is kept; Chaquopy is not needed. Test APKs go to an unlisted address
  under `ccmai.org/osyr/releases/mobile/` (outside the `ccmaiorg` mirror).
- 7 Dec 2026, **phase 1 done**: the agent's core is a library in OSYR (`osyr/agent/`: apps, rules, core, ui),
  used by `osyr-chat` and by the phone (merged in OSYR fadd262 with the owner's yes; the laptop unchanged: same
  prompt and tools byte for byte, all host-side tests pass; reviewed independently). The phone copies it with
  `scripts/osyr-sync.sh` and runs it behind `osyr_phone.py` (a line protocol), with the phone's wording of the
  applications paragraph (`prompt_text(phone=True)`).
- 7 Dec 2026, **v0.1.0-dev** sent to the owner: chat screen, questions with Yes/No/Always, the provider settings (key
  encrypted with the Android Keystore, key header), Notes and Agenda. Checked on the VPS with OSYR's scripted model
  (`tests/bridge_live.py`); not yet with the 35B nor on the phone. Missing for v0.1.0: the applications' views on
  the screen, reminders as notifications, the phone's wording of a few questions ("It is not on this computer").
- 7 Dec 2026, **v0.1.0-dev9: "Send a problem report"** (menu). The person writes what happened, may tick "Include the
  latest conversation" (off by default), sees the list of files and is asked "Send?" before anything leaves the phone;
  success shows the report's name (the receiver returns it) to tell the owner. Same receiver and closed list as the laptop's
  `osyr-diag`: `phone_diag.py` builds the .tar.gz (description first; system facts; connection test without the key;
  the app's own logcat; the last 500 lines of the assistant's stderr, a ring file in the cache; reminders as a count;
  `osyr/appsdiag.py` for the applications: counts and yes/no only). Never the API key (also removed from every text if
  it appears), notes, events, reminders' text. Upload: POST with `Authorization: Bearer <token>` and `X-OSYR-Host:
  android-<model>`; https only (http only to 127.0.0.1, for tests). The token comes from `local/diag.token` (gitignored;
  `scripts/diag-token.sh` copies it from `~/osyr/local/diag.token`) into `BuildConfig` at build time; without it the build
  works and the screen says reports are not set up. Not tried on a phone.
