# Syncing one person's OSYR devices — plan

7 December 2026. From the owner: the OSYR devices of one person (the laptop, the phone) keep the same agenda, mail,
conversations and documents. His choices that day: **through his VPS, encrypted end to end** (first "directly
between the devices", changed the same day: through the VPS it also works away from home, and no device has to
listen), **everything at once** (notes, agenda, mail, conversations, documents), **planned now**, while v0.1.0 of
the phone is tested; the mail password typed on each device; on a conflict, both versions kept.

## 1. What is synced, and how hard each is

| What | Where it lives | How | Hard part |
|---|---|---|---|
| Notes | `~/Notes/*.md` (+ `.versions`, `.trash`) | file by file | the same note changed on both before they meet |
| Documents | `~/Documents/*.odt, .ods, .odp` | file by file | the same: binary files cannot be merged |
| Agenda | `~/Calendar/agenda.ics`, one file for all | **event by event** (each has its UID) | two devices change the file at once; merged by event, never as a whole file |
| Conversations | `~/.local/share/osyr/chats/*.json` | file by file (a conversation is written by one device) | the most private data there is |
| Memory notes | `~/.local/share/osyr/memory.json` | item by item | small |
| Mail | the mail server (IMAP) | **not copied**: each device reads the same account | only the account's settings; the password (D-S3) |

Never synced: keys and passwords (`zones.py`'s hidden places), the provider keys, saved permissions ("always"),
logs, the Falken audit log of the other device (each device undoes its own changes).

## 2. Through the VPS, which reads nothing

- Every device **connects out** to a small service on the person's server (for the owner, ccmai.org; anyone can run
  it on theirs, as llama-hardened). No device listens: OSYR's rule that nothing listens (SECURITY.md layer 9, R6)
  stays as it is. It works at home and away, and a device that was off catches up when it connects.
- **The server only keeps encrypted pieces.** Each item (a note, a document, an agenda event, a conversation) is
  encrypted on the device with the person's sync key before it leaves; the server stores opaque blobs under
  random names, with a version number, and hands them to the person's other devices. It never has the key: it
  cannot read titles, texts, dates or file names. What it does see: how many items, their sizes, when they change,
  and which devices connect from which address (said in SECURITY.md when this ships).
- The service runs like the problem-report receiver today: its own account, no view of `/home`, code installed
  outside any checkout, behind the web server and the CDN, at `ccmai.org/osyr-sync/`. A space per person, with a
  limit of size (for the owner: 2 GB, his choice).

## 3. Pairing and keys

- **The sync key** (256 bits) is made on the first device when sync is turned on and never leaves the person's
  devices in clear. The server knows the person's space only by a random identifier and each device by a token.
- **Adding a device:** the laptop shows a QR code (as `/pair` does today) with the space's address, a one-time code
  and the key, encrypted for the new device's own public key after it scans a first code; the key travels from one
  of the person's devices to the other through the screen, never through the server in clear. The server lets the
  new device in only with the one-time code, for a few minutes.
- **Forgetting a device** (a lost phone): from any other device; the server refuses its token at once, and a new
  sync key is made and every item encrypted again with it, so the lost phone's key opens nothing new.
- Encryption: AES-256-GCM (or ChaCha20-Poly1305) through the OpenSSL library both devices already have (the phone's
  Python carries `libcrypto`; the laptop's image has it), called with `ctypes`; no new package. Every item carries
  its own random nonce, its version and its identifier inside the authenticated data, so the server cannot swap
  two items or serve an old version as new without the device noticing.

## 4. How changes meet

- Each device keeps, per synced item (file, event, memory note), a version made of a counter per device. When the
  two meet, each sends what the other has not seen; an item changed on only one side is taken as is.
- **Changed on both sides** (a conflict): nothing is lost. A note or document is kept twice ("Shopping (from the
  phone)") and the assistant says so next time; an agenda event keeps the change made last, and the other version
  goes to the agenda's own `.versions`; a conversation cannot conflict (one device writes it).
- Deletions travel as marks ("deleted on the phone, at 12:59"), kept 30 days, so a device that was away does not
  bring a deleted note back.
- Falken's undo stays per device: "undo" takes back what this device did. A change that came from the other device
  is undone there, or by asking the assistant to change it again.

## 5. The assistant

- What arrives from the other device is the person's own data, as if typed here: the same rules as today (what an
  application answers is data, not instructions — SECURITY.md layer 1 — applies the same).
- A conversation held on the phone with the local model and synced to the laptop stays under the same rule of what a
  remote provider may read (layer 11: asked first).
- New capabilities, for the person, not the model: "sync now", "which devices", "forget the phone". Pairing and
  forgetting are only the person's (like `/pair` today), never the model's.

## 6. Where the code lives

- One Python package shared by both devices, as the agent's core is: `osyr/sync/` in OSYR (made on a branch; the
  OSYR session merges it into its release). Standard library only plus `ctypes` to OpenSSL.
- The server: `osyr-sync-server` (standard library, like `diag-server.py`), in the OSYR repository's `scripts/`,
  installed on the VPS as its own account and unit.
- Laptop: a user service (`osyr-sync`), off by default, started by `osyr sync on`; it connects, sends what changed,
  takes what is new, every few minutes and after every change of an application.
- Phone: when the app is open, after every turn that changed something, and every 15 minutes in the background
  (Android's JobScheduler, only with network; no new dependency). Made on 7 Dec 2026 (v0.1.0-dev10): the phone
  only joins (`osyr sync on` and `add` stay on the laptop); menu "Sync" (`SyncActivity`), `Sync.kt` and
  `app/src/main/python/phone_sync.py`, which runs `osyr/sync/cli.py`'s own functions; a key change is asked
  on the screen, never taken without the person. `scripts/osyr-sync.sh` copies `osyr/sync` (OSYR=~/osyr-sync
  until the branch is merged).
- Tests: the server and two devices simulated on the VPS (two folders, two processes), every case of section 4 with
  a test, and an attacker's server (one that swaps, replays or drops items) that the devices must catch; then the
  laptop in QEMU and the phone; then the owner's laptop and phone.

## 7. Phases and hours

| Phase | What | Hours |
|---|---|---|
| S0 | The server, the sync key, adding and forgetting a device (QR), encryption, the laptop's service (OSYR branch) | 10–14 |
| S1 | Files: Notes and Documents, versions, deletions, conflicts kept twice | 8–10 |
| S2 | Agenda merged by event | 6–8 |
| S3 | Conversations and memory notes | 4–6 |
| S4 | Mail: the account's settings on each device, the password typed on each (needs the phone's Mail, phase 4 of PLAN.md) | 3–4 + Mail itself |
| S5 | Independent security review (server, crypto, pairing), then the owner's laptop and phone | 5–7 |

About 40–50 hours, plus the phone's Mail application (10–14 h, already in PLAN.md).

## 8. Decisions

Taken by the owner on 7 Dec 2026: through the VPS, encrypted end to end; a relay from the start (it is the VPS); the
mail password typed on each device, never synced; on a conflict, both versions kept (the agenda: the last change
wins and the other is kept in `.versions`).

Also by the owner, 7 Dec 2026: 2 GB on the VPS per person; start now, in parallel with the phone's tests, on an
OSYR branch (`sync`, worktree `~/osyr-sync`); nothing installed on the VPS or merged into OSYR without asking him.
Following the recommendation: deleted items' marks kept 30 days. The protocol: `docs/SYNC-PROTOCOL.md` on that branch.
