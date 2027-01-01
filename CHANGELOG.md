# Changelog

## 0.5.0 (2027-01-01)

**In short:** interactive admin commands can now show offline-signed release and security notices, and `hermod upgrade`
verifies a signed release manifest and rolls out updates across the house — carriers first — without ever giving the
`hermod` daemon internet access or silent background auto-updates.

### New things you can do

**Signed release and security notices in the admin CLI.** Interactive administrator commands (such as `hermod status`)
check `https://wyrdsekai.org/hermod/v1/notice` at most once every 24 hours, caching verified notices in
`~/.cache/hermod/notice.json`. Routine releases appear as one quiet footer line on `hermod status`; security advisories
(`severity: "security"` or running below `min_safe`) print a prominent `SECURITY NOTICE:` banner to stderr.
- **Daemons stay 100% offline.** `hermod serve`, `hermod mcp`, and install helpers never fetch notices or print banners.
- **Easy opt-out.** Run `hermod config set notices off` (persisted on that machine; older `settings.json` files default
  to notices enabled on upgrade) or set `HERMOD_OFFLINE=1` to stop all release-metadata network access completely.

**Operator-driven `hermod upgrade`.** Check and roll out a signed Hermod release across the household in one command:

```bash
hermod upgrade --check
hermod upgrade [--native|--java] [--force] [--manifest <path|url>] [machine...]
```

- Verifies the Ed25519 signature over the detached release manifest (`release-v1\nhermod\n`) and the SHA-256 digest of
  every downloaded archive before touching any machine.
- Refuses downgrades, missing SSH hosts, untrusted download or redirect hosts, and tar entries with symlinks or parent
  traversal before installing anything.
- Always upgrades **carriers first**, then remaining reachable machines, skipping away or busy machines unless
  `--force` is given, and reusing Hermod's atomic swap, `hermod can-read` pre-check, and rollback path.

**Pure-JDK offline verifier in `hermod-core`.** Added `SignedNotice` and `ReleaseManifest` (zero runtime dependencies;
`:hermod-core:checkNoDependencies` stays green) with strict bounded JSON parsing, SemVer 2.0.0 ordering, domain
separation (`notice-v1\nhermod\n` vs `release-v1\nhermod\n`), and the embedded Ed25519 release public key.

### How this version was tested

**Tried on real computers and programs:**

- Full `hermod-core` (322 tests, including 18 new fail-closed signature, domain-separation, SemVer, and URL-trust
  tests), `hermod-nats` (38 unit tests), `hermod-phone` (83 tests), and `hermod-node` upgrade, notice, redirect,
  tar-precheck, backward-compatible `settings.json`, and all static guardrail suites (68 tests) on Linux x86-64.
- Static module (`checkJavaModules`), zero-dependency (`checkNoDependencies`), native-image reflection metadata
  (`ours.json` via `checkNativeList` and `nativeListGapsAreFound`), zero Javadoc warnings, offline signer roundtrip
  smoke tests (`test-hermod-sign.sh`, 15/15 checks), and clean OSS export (`scripts/export-oss.sh`, 0 HIGH findings).

**Not tried on real hardware.** These may well work, but nobody has checked for 0.5.0 specifically:

- Windows, macOS, and the Android/iPhone apps (phone and device-loan code was unchanged in 0.5.0).
- Live end-to-end `hermod upgrade` against a hosted `wyrdsekai.org/hermod/v1/release` manifest (verified offline and
  against a local HTTP redirect server; first live manifest publishes alongside `v0.5.0`).

### Updating from 0.4.2

Install 0.5.0 over 0.4.2 as usual ([INSTALL.md](INSTALL.md#a-newer-version)), updating carriers first. Existing
`settings.json` files without a `notices` field automatically enable admin-CLI notice checks on upgrade (`hermod config
set notices off` or `HERMOD_OFFLINE=1` turns them off). From 0.5.0 onward, future releases can be rolled out with
`hermod upgrade`.

### Technical notes

For people who look after the computers, and for programmers.

- **Protocol stays at version 3.** Older 0.4.x machines that do not answer `hermod.version` remain upgradeable by name.
- **Zero-dependency core unchanged.** `SignedNotice` and `ReleaseManifest` use only JDK 21 `Ed25519` and a bounded
  strict JSON reader (`:hermod-core:checkNoDependencies` passes).
- **Separate domains.** Notices sign `notice-v1\nhermod\n` + raw UTF-8 bytes; release manifests sign
  `release-v1\nhermod\n` + raw UTF-8 bytes. Neither can replay as the other.

## 0.4.2 (2027-01-01)

**In short:** programs that talk to a lent model through Hermod's local OpenAI-compatible address can now send chat
requests up to 4 MiB — large enough for long coding contexts and several pictures — while smaller chats and house
questions keep their fast path and strict bounds.

### New things you can do

**Send long coding contexts and multi-image chats to lent models (up to 4 MiB).** Previously, chat requests through a
program's local OpenAI-compatible address (`POST /v1/chat/completions`) shared the 700,000-byte message limit used for
ordinary house questions. Coding tools and multimodal chats regularly exceed that. Requests up to 4 MiB now travel
whole to the lent model, while ordinary house questions keep their 700,000-byte limit.

**Large chats stay bounded and do not starve smaller ones.** Up to two large chats (over 700,000 bytes) can run on one
machine at once, at most one per program, and the server checks `Content-Length` and acquires those places before
reading or parsing the full request body. Smaller chats never wait on those places.

**Clearer failure when a carrier has not been updated yet.** Every Hermod-managed message server (`nats-server`) now
sets an 8 MiB message limit. If a 0.4.2 computer sends a large signed chat through an older 0.4.1 carrier whose
message limit is smaller, it fails at once with HTTP `413` telling you to update every carrier, rather than returning a
misleading busy answer.

### Fixes and hardening

- **Bounded model answers.** Model answers returned from a lent llama-swap server are bounded at 4 MiB of text across
  content, reasoning and tool calls (with up to 128 tool-call entries and byte-bounded SSE line reads before JSON
  parsing). An oversized answer returns a prompt signed failure instead of disappearing on the wire.
- **Media must arrive as inline data in every shape.** Pictures and other media in chat requests are accepted only as
  inline `data:` URLs whether the field is a plain text string or an object carrying a `url` key; remote HTTP/file
  addresses are refused in both forms.

### How this version was tested

**Tried on real computers and programs:**

- Full `hermod-core` (304 tests), `hermod-nats` (38 unit tests + 9 real-carrier tests against a live 8 MiB `nats-server`
  2.15.4), and `hermod-node` (54 tests across Unix-domain sockets and clustered live `nats-server` 2.15.4, including
  large-chat concurrency permits, pre-parse `413` rejection, bounded SSE answer streaming, and mixed old/new carrier
  `413` reporting) on Linux x86-64.
- Static module, zero-dependency, native-image reflection metadata (`ours.json`), and clean OSS export dry run
  (`scripts/export-oss.sh --quick`, 0 Javadoc warnings, 0 HIGH scan findings).

**Not tried on real hardware.** These may well work, but nobody has checked for 0.4.2 specifically:

- Windows, macOS, and the Android/iPhone apps (unchanged in 0.4.2; phone and device-loan code was not modified).
- Rebuilding the Linux native binary (`--native`) after the reflection list update (`Mesh$PayloadTooLarge` was added to
  `ours.json` and passed `checkNativeList`).

### Updating from 0.4.1

Install 0.4.2 over 0.4.1 as usual ([INSTALL.md](INSTALL.md#a-newer-version)). **Update every carrier computer first**
so the message server's 8 MiB limit is active before programs send large chats over 700,000 bytes. Ordinary house
questions and chats under 700,000 bytes continue to work between 0.4.1 and 0.4.2 computers while you update.

### Technical notes

For people who look after the computers, and for programmers.

- **Protocol stays at version 3.** Request and answer wire forms are unchanged; `Carriers.MAX_PAYLOAD` moves to 8 MiB
  to carry a signed, wrapped 4 MiB chat with room to spare.
- **Single-pass signing for streamed replies.** Large streamed requests hash their request mark once at each end rather
  than once for every streamed piece.
- **Zero-dependency core unchanged.** `hermod-core` still has no runtime dependencies (`checkNoDependencies` passes).

## 0.4.1 (2026-12-26)

**In short:** computers at home and computers away from home now work together in both directions without subnet
routing, and the Android and iPhone apps switch automatically between home and outside addresses (such as Tailscale)
as you leave and return home.

### New things you can do

**Use your house from both home and outside with `--tailscale`.** A computer that runs the message program can now
answer on more than one address (for example, its home address and its [Tailscale](https://tailscale.com) address):

```bash
hermod install north --carry 10.0.0.2 --tailscale
```

You can also list the addresses by hand, home first (`--carry 10.0.0.2,100.64.0.2`). Computers at home without
Tailscale connect to the home address; laptops or machines outside connect to the Tailscale address; and every computer
in the house talks to every other in both directions. When a laptop leaves home or comes back, Hermod prefers the home
address first, falls back to the outside address automatically, and sticks to whichever address is working so requests
do not stall on the unreachable network.

**Backups, synced folders, rooms and lent devices work across both networks too.** Commands on that computer inherit
its addresses automatically, and `--tailscale` (or `--at 10.0.0.2,100.64.0.2`) now works on all of them:

```bash
hermod page north --tailscale                             # phone apps learn both addresses and switch by themselves
hermod space tank --in /mnt/pool --up-to 2T --tailscale   # backups and synced folders use whichever address answers
hermod rooms tank --up-to 3 --tailscale                   # hermod room puts whichever address answers first
hermod lend tv screen --as bigscreen --tailscale          # device loans connect to whichever address answers
```

Hermod checks that Tailscale is running before accepting `--tailscale`, opens the firewall for every listed address on
Linux and Windows, and includes all listed addresses in the TLS certificates used for message carrying and device loans.

**Phone apps roam between home and outside on their own.** When the page is served at both a home address and an
outside address, the Android and iPhone apps discover both automatically after pairing (over the signed `me` call,
never on the unauthenticated `/about` endpoint), keep them with their pinned certificates, and switch automatically
when you leave home Wi-Fi or come back. Both apps remember whichever address last answered during a session so
subsequent taps do not stall on an unreachable home network, and both bound how long they wait before trying the next
address.

### How this version was tested

**Tried on real computers and hardware:**

- The Android app on a real Android phone: paired using only the home page URL, confirmed it learned and stored both
  endpoints with distinct house certificates, stopped the home page listener, verified automatic failover on refresh and
  on a signed `look` action, and verified a cold app restart while only the outside address was reachable.
- The iPhone library tests (`iosSimulatorArm64Test`) and iPhone app build in Xcode on a Mac with Apple silicon and an
  iOS simulator.
- The Windows firewall script (`firewall.ps1`) and install script (`install.ps1`) on real Windows PowerShell 5.1:
  zero syntax errors, verified comma-separated address arguments pass intact from both PowerShell 5.1 and `cmd`, and
  verified single- and multi-address rule creation and removal with mocked firewall cmdlets.
- Multi-address carriers with a real message program (`nats-server`), multi-address failover, backups/folders, device
  loans, rooms, and dual-address phone roaming integration tests on Linux.
- The Linux native program (`--native`), built and tried on Linux x86-64.

**Not tried on real hardware.** These may well work, but nobody has checked:

- A live Tailscale tailnet spanning a real home LAN and an external cellular or remote network end-to-end (Tailscale
  detection and multi-address failover were tested with multiple local addresses and simulated `tailscale` responses).
- The iPhone app on a physical iPhone switching between Wi-Fi and cellular.
- Live Windows Firewall rule changes on a Windows computer carrying on two addresses (tested with mocked firewall
  cmdlets on PowerShell 5.1, not live rules).
- A real Mac running a multi-address carrier or multi-address firewall rules.

### Updating from 0.4.0

Install 0.4.1 over 0.4.0 as usual (`INSTALL.md#a-newer-version`). Your household, people, permissions and lent
resources stay as they are, and computers on 0.4.0 and 0.4.1 work together in one household. Only the computers that
listen on or connect to a second address need 0.4.1.

### Technical notes

For people who look after the computers, and for programmers.

- **Secondary carrier addresses use a bounded raw-TCP forwarder.** `nats-server` listens on the primary address, and
  Hermod runs a lightweight TCP forwarder (`Forwarder`) on each extra address into the local `nats-server` port,
  retaining end-to-end NATS mTLS and retrying binds in the background if a VPN interface (such as Tailscale) comes up
  after boot.
- **Layered carrier failover.** `Carriers.Pool` tries every carrier's primary (home) addresses before falling back to
  secondary (outside) addresses, and stays on whichever address last connected until it fails.
- **Protocol stays at version 3.** [PROTOCOL.md](PROTOCOL.md) documents two backwards-compatible additions: optional
  `ways` on authenticated `me` answers from the page, and optional `addresses` on device loan `open` answers (covered
  by the loan certificate's Subject Alternative Names).
- **Zero-dependency core unchanged.** `hermod-core` still has no runtime dependencies.

## 0.4.0 (2026-12-25)

**In short:** you can now use a USB stick or a scanner that is plugged into another computer in your home. Macs can now
do what the other computers do: use what they lend, and lend their own speakers, screen, camera and microphone.
Installing is simpler, because you no longer install Java first, and safer, because a failed update leaves the old
version running.

If you already use 0.3.0, read [Updating from 0.3.0](#updating-from-030) further down.

### New things you can do

**Use a USB stick that is plugged into another computer.** Say a stick is plugged into the computer called `north`,
and you sit at another one. From where you sit you can now:

```bash
hermod files                     # see what is on the stick
hermod fetch photos/beach.jpg    # copy a file from the stick to your computer
hermod put letter.pdf            # copy a file from your computer onto the stick
```

The stick stays plugged in where it is. This also works with a USB disk, and with a memory card in a USB card
reader. Whoever set it up decides who may read it, and who may also copy files onto it. Nobody can change or delete
what is already on the stick this way. [USAGE.md](USAGE.md#a-usb-stick-or-a-scanner) shows how to set it up.

One thing to know: while a stick is lent like this, the computer that it is plugged into does not show it on its own
desktop, so that two people do not write to it at the same moment. If you sit at that computer and want the stick for
yourself, type `hermod mine` there.

**Scan a page on a scanner in another room.** Lay the page on the scanner, go back to your own computer, and type
`hermod scan letter.png`. The picture of the page arrives on your computer. It scans one page at a time.

**A Mac can use what other computers lend.** From a Mac you can now print on another computer's printer, play sound
on its speakers, show a video on its screen, use a stick or a scanner as described above, and look through a camera
or listen through a microphone that somebody gave you the use of. The commands are the same as on Linux. One thing
does not work from a Mac: taking over a whole USB device, as `hermod use` does between Linux computers.

**A Mac can lend its speakers and its screen.** Other computers can then play sound or show a video on that Mac. For
this, and for using what others lend, a Mac needs a few free programs from Homebrew, which is a common way to install
programs on a Mac. Hermod tells you which ones, and asks before it installs them.
[INSTALL.md](INSTALL.md#devices-on-a-mac) has the details.

**A Mac can lend its camera and its microphone.** The rules are the same as on other computers: a camera belongs to
one person, and only that person can let somebody else use it, for a limited time. On a Mac there is more to protect
you:

- It works only while the camera's owner is logged in at that Mac.
- While the camera or the microphone is on, a notice is on the screen. Click the notice and it is off at once.
- macOS asks the owner once for permission, as it does for any program that wants the camera.

For this you build a small helper program yourself, on a Mac.
[INSTALL.md](INSTALL.md#the-camera-the-microphone-and-the-screen-of-a-mac) explains how.

**A Mac can show its own screen, or play its own sound, on another computer** (`hermod show --this-screen`,
`hermod play --what-plays-here`). Until now only Linux computers could do that.

### Installing is simpler and safer

**You no longer install Java first.** Hermod is written in a language called Java, and until now every computer
needed Java installed before Hermod could run on it. Now Hermod brings a small copy of Java along. Only Hermod uses
it, and it is removed again when you uninstall Hermod. You still need Java on the one computer where you build Hermod.
[INSTALL.md](INSTALL.md#step-1-get-hermod-and-build-it) says more.

**A failed update no longer leaves a computer without Hermod.** When you install a new version over an old one, the
old one is kept until the new one is up and running. If the new one has not started within a minute, the old one is
switched back on, and you are told so. If your connection to that computer breaks in the middle, the computer finishes
by itself, and the next time you install you are told how it ended. This is so on Linux, on a Mac and on Windows.

**If you want it: a smaller and faster Hermod for Linux.** Add `--native` when you install, as in
`hermod install tv --native`, and you get Hermod as one single program that does not use Java at all. It does exactly
the same things, takes about half the space on the disk, uses less memory and starts faster. It needs a Linux computer
with an Intel or AMD processor and a system from about 2022 or newer. You can go back at any time.
[INSTALL.md](INSTALL.md#hermod-without-a-java) says for whom it is worth it. `hermod status` now tells you which of
the two kinds a computer has.

### Fixed

- **Sound or video that you sent to another computer sometimes stopped right away.** The other computer said that it
  was ready a split second before it really was. This is fixed for everything that can be lent.
- **When something was refused, you often were not told why.** You only saw that the connection had ended. Now you
  are shown the reason, when both computers have this version.
- `hermod mine` now tells you when it stopped sound or video that another computer was playing on yours.

### How this version was tested

**Tried on real computers:**

- Installing, updating and removing Hermod on Linux, on a Mac with an Apple chip, and on Windows. This included
  updates that were made to fail on purpose, to see that the old version comes back.
- Updating a household from 0.3.0 to 0.4.0, also with some computers still on 0.3.0 for a while.
- A real USB stick, and two memory cards in a card reader: copying files to them and back and checking that they
  arrive unchanged, interrupting copies in the middle, and swapping the cards while they were lent.
- A Mac using a stick that a Linux computer lends.
- Showing a picture and playing a sound on a Mac from another computer.
- The built-in camera and microphone of a MacBook, and sending its screen and its sound, with its owner sitting at it.
- The app for Android on a real phone.
- The smaller Hermod without Java (`--native`) on a real Linux computer.

**Not tried on real hardware.** These may well work, but nobody has checked:

- A real scanner. Scanning was tested only with a simulated scanner.
- A stick that is divided into more than one part, and older Linux systems.
- Linux on ARM processors, such as a Raspberry Pi, with the Java that Hermod brings.
- Switching a computer off in the middle of an update.
- The page for phones in a real phone's own browser. It was tested in a browser on a computer.
- On a Mac:
  - whether sound that is played on a Mac can be heard (it was tested with the Mac's sound muted), and stopping a
    video there with the `q` or Escape key;
  - a Mac with its firewall switched on, a Mac with more than one user account, a Mac that asks for a password after
    it slept, and logging out while something is lent;
  - using another computer's printer, scanner, camera, speakers or screen from a Mac (using a stick was tried);
  - lending the camera through an installed Hermod. The camera was tried with the helper program alone.

**One limit on a Mac:** if a video call starts on a Mac while its camera is lent, the camera stays lent. macOS does not
tell Hermod about the call. The notice on the screen shows that the camera is lent. If nobody else is to see a call,
type `hermod mine` before it.

### Updating from 0.3.0

Install 0.4.0 over 0.3.0: get the new source, build it, and run the same install commands as before.
[INSTALL.md](INSTALL.md#a-newer-version) shows it. Your household, its people, what each of them may do, and
everything that is lent stay as they are. Nothing has to be set up again.

- **There is one new step when you build:** run `./scripts/fetch-java.sh` once for each kind of computer that you have
  (Linux, Mac, Windows). It fetches the copy of Java that Hermod now brings along. If you leave it out, Hermod uses the
  Java that is already on each computer, as before. On a Mac, though, it no longer accepts a Java that was installed
  with Homebrew.
- **You can update your computers one at a time.** Computers with 0.3.0 and with 0.4.0 work together in one household.
  Only the new things, a stick and a scanner, need 0.4.0 on both computers that take part.

### Technical notes

For people who look after the computers, and for programmers.

- Hermod now makes its own security certificates and no longer uses a tool of Java's for that. The certificates that
  a computer already has stay.
- On Linux, Hermod also trusts the certificate authorities that you added to the computer yourself. That helps with an
  AI model server that has a certificate of your own making. If a certificate is the reason that a model server cannot
  be used, Hermod says so.
- The Java that Hermod brings gets its security fixes when you update Hermod, not with the updates of the computer's
  own system. `hermod install <name> --runtime none` uses the computer's own Java instead, and
  `--runtime <file>`, which names a Java to bring, now works for Linux and for a Mac as well as for Windows.
- Windows on an ARM processor still needs a Java of its own.
- A folder that holds Hermod and its Java runs from where it is, without being installed.
- Two installs of the same computer at the same time are refused.
- For programmers: [PROTOCOL.md](PROTOCOL.md) has a new section 9 about devices. The version of the protocol stays 3,
  which is why 0.3.0 and 0.4.0 work together. A permission for a stick can say `write` as well as `use`.

## 0.3.0 (2026-12-23)

Version 0.2.0 was a library: it let computers offer AI model calls to each other. Version 0.3.0 is a program that you
install on the computers of a household, so that they share graphics cards, AI models and disk space, with the people
of the household deciding who may use what. [README.md](README.md) says what it is, [INSTALL.md](INSTALL.md) how to
install it, and [USAGE.md](USAGE.md) how to use it.

**If you used 0.2.0:** version 0.3.0 does not work together with 0.2.0. Its messages are different (protocol version
3). Old and new machines can share one message server without disturbing each other, but they do not hear each other.
Move all machines that belong together at the same time.

### New: a program for the whole household

- **`hermod`**, a program for each computer and a command for its people. It shows what is free in the household,
  lets you ask an AI model that runs on another computer, and lets you keep your own computer's graphics card for
  yourself when you need it.
- **Installing from one seat.** `hermod install` puts Hermod on another computer over SSH. It looks first, says what
  it will do, and waits for your yes. `hermod uninstall` removes everything again. It runs on Linux, macOS and
  Windows.
- **Whoever sits at a computer comes first.** Hermod sees when a graphics card is in use by the person at that
  computer and keeps the household's work off it. A model that the household loaded is taken off the card when its
  person wants it.
- **People, groups and permissions.** Everything has an owner. The owner gives a person, a group or everyone the use
  of it, with a limit, at certain hours, until a certain day. What nobody was given is refused, and the refusal says
  why. There is no master account.
- **One person for each name.** Nobody is given a name that somebody in the house has, or one that only looks the
  same. What you give to one person is signed with the name that you read, and it opens nothing to anybody whom the
  house calls something else. `hermod rename` calls somebody otherwise. A person and a machine do not share a name
  either. The digits of a person are written `id:3fa92c01`, so that nobody's name can be taken for them.
- **Confirming who somebody is.** A camera or a microphone can be given only to somebody whom the household itself
  has confirmed, once, with its passphrase: `hermod confirm Kim`, or `hermod invite Kim --confirm` for somebody new.
  Kim scans a picture with the app, or types a code at their own computer (`hermod code`), and the computers find
  out by themselves whether the answer came from Kim's own key. Nobody compares anything.
- **One limit across all computers.** A daily limit counts what a person really used, wherever they used it.
- **`hermod used`** shows who used how much. Amounts only, never what was asked.
- **Lending the models of a model server.** A computer lends the AI models of a llama-swap server that runs on it.
  Programs reach them at `http://127.0.0.1:4220/v1` in the usual chat format, and can read an answer while it is
  being written.
- **Graphics cards from NVIDIA and AMD, and Apple's chips,** can be lent.
- **The household's own message server.** Hermod installs and runs the message program (NATS) on the computer you
  choose. Which computers run it, and who may connect, is part of the signed list of the household.
- **Getting back in.** With the 24 words that are shown once, the household can be restored when the computer that
  made it is lost (`hermod house restore`), and a person can move to another computer (`hermod hello --paper`).
- **Lost computers and phones** are shut out for good with `--lost`.

### New: phones

- **A page for phones**, served by one of your computers on your home network. A phone joins by scanning a QR code,
  makes a key that cannot be copied out of the phone, and signs what its person approves.
- **Inviting somebody who has only a phone.** They get their own 24 words on the phone.
- **Guests from outside.** The page can be reached at a second address, such as one from Tailscale, and an invitation
  can end after some days. A guest sees only what is for them.
- **No certificate warning with Tailscale.** `hermod page --tailscale` uses a certificate that phones already trust.
- **Apps for Android and for iPhones**, to build yourself, on a new library for phone apps (`hermod-phone`). The apps
  read what they are asked to sign before they sign it. In the app a person also answers the picture by which the
  household confirms who they are. To install the iPhone app on an iPhone of your own, you need an Apple developer
  account.
- **A phone can lend its own AI model** (Gemini Nano on Android, Apple's on an iPhone) while its app is open.

### New: backups, folders, rooms

- **Backup copies.** A computer with a large disk lends space (`hermod space`), and people keep copies of their
  folders there (`hermod keep`, `hermod back`). The copies are locked before they leave your computer, so the computer
  that stores them cannot read them. Some files are fetched back and compared from time to time.
- **Folders from a phone.** With a Syncthing app, a phone's folders are kept on that computer too and stay the same
  on the person's other devices (`hermod folders`). A folder can be given to one other person.
- **Rooms.** A computer can give a person a closed-off place to run their own programs in, with their own share of
  processors, memory and disk, and with the graphics card if they may have it (`hermod rooms`, `hermod room`). A room
  reaches the internet, and nothing else at home.
- **How long each room ran** is counted per person and per day, and shown by `hermod used`.

### New: printers, screens, speakers, USB devices

- **A computer lends what is attached to it** (`hermod lend`): a printer, its speakers, its screen, or something
  plugged into a USB port. From another computer you print (`hermod print`), play sound (`hermod play`), show a film
  (`hermod show`), or borrow a USB device as if it were plugged into your own (`hermod use`). Linux only, for now.
- **Each device is given by name.** A permission for everything a machine lends does not include its devices.
- **Whoever is at the computer comes first.** `hermod mine` there takes every device back at once.
- **Never lent:** keyboards, mice, hubs, Bluetooth adapters, readers for smart cards, a disk that the computer itself
  uses, and the adapter its network runs through.
- **Lending a screen is not remote control.** The borrower chooses what the screen shows. They do not see that
  computer's desktop.
- **How long each device was lent** is counted per person and per day, and shown by `hermod used`.

### New: cameras and microphones

- **A camera or a microphone is lent as one person's own** (`hermod lend … camera --whose Kim`). Only that person can
  give it, to one person, for ten minutes (`--once`) or a set time. Not the maker of the house, not an admin, not
  whoever runs the machine. Linux only, for now.
- **Given from a computer, the page or an app,** and only to somebody whom the household has confirmed. Its owner
  must be confirmed too.
- **Nobody else is told that it exists.** Somebody who asks for one they were not given is refused in the same words
  whether it is there or not, and its owner is told that they asked (`hermod asks`).
- **Whoever is at that computer is told while it is on,** and `hermod mine` there switches it off until the same
  person releases it. Where somebody is at the screen and could not be told, it is not lent.
- **What reads the camera is closed off** from the rest of the machine: an account of its own, no network, that one
  device. Hermod tries on each machine whether that holds, and lends none where it does not.
- **The camera is the one in that port.** Plugged in elsewhere, it is set up again.

### New: programs and AI agents

- **A program can take part under its own name**, with its own key and only the permissions it was given. It can be
  one person's (such as an AI agent) or the household's.
- **A program proposes, a person decides.** A program cannot change who may do what. It proposes a change, and a
  person approves or declines it on their phone or with `hermod yes` and `hermod no`. The program can ask afterwards
  what became of its proposal.
- **A program can answer people.** People talk with it from the page, the apps or `hermod say`, and it is told who is
  asking.
- **Notes and questions.** A program can leave a person a note, or ask a question whose answer is signed by that
  person's key. Only if that person allowed it, and only as often as they said. Nothing makes a phone ring.
- **AI agents over MCP.** `hermod mcp` gives an agent tools to see what is free, ask a model and propose changes.
- [PROGRAMS.md](PROGRAMS.md) describes all of this for whoever writes such a program.

### New: keeping computers up to date

- **`hermod updates`, `hermod update`, `hermod restart`.** See which updates wait, install them, and restart a
  computer, from your own seat. Unless you say `--all`, everything that could stop a computer from coming back by
  itself is left for a time when somebody is there: the kernel, graphics drivers, firmware, Docker and similar,
  systemd, and what the computer is reached by. An update never removes anything.
- **A computer can update itself when the household asks** (`hermod upkeep`). It is off until you switch it on for
  that computer. Hermod's own service gets no extra rights for it: a small separate helper does only three things
  (look for updates, install updates of what is already there, restart). Only somebody who was given that
  permission by name may ask, and a program is refused when a restart would interrupt somebody.
- **`hermod move`** takes a Docker Compose job to another computer and puts it back if it does not start there.
- **`hermod wake`** has the computers that are on wake one that sleeps.

### Security: possible in 0.2.0, fixed in 0.3.0

- A computer's key could be replaced by anybody who sent a newer announcement. Keys now come from a list that the
  owner signs, and announcements are signed.
- An announcement dated in the future stayed valid for good. It now counts for 90 seconds.
- A computer accepted permissions that it had signed itself.
- A captured request could be sent again. A request now names the one computer it is for, is accepted once, and is
  valid for two minutes at most.
- Anybody could answer a request. An answer is now signed by the computer that was asked.
- A permission was for a class of device that each device chose for itself. It is now for a person or a group.
- The file with the private key could be read by other accounts on the computer.
- A computer's id was random, so a signature proved nothing about it. It is now derived from its key.
- A request larger than 64 KB could not be signed.
- A computer that lent two things was listed once, and the second replaced the first.
- Nothing was recorded. Each computer now notes who asked, what kind of thing, how much, and yes or no.
- The limit on an answer's length was checked but not passed on to the model.
- A request could name any model on the model server, not only the one that was lent.

### For developers

- The messages changed (protocol version 3), and so did most classes. [PROTOCOL.md](PROTOCOL.md) describes the new
  messages and rules, including what a phone and the page say to each other, which was not written down before.
- A request is signed twice: by the person who asks and by the computer it comes from.
- New in the library: the signed list of a household (`HouseList`), owners, groups and permissions (`Grant`),
  revoking, offers that are kept for somebody, a cancel message, and answers sent in pieces while they are written.
- `TaskExecutor.execute` takes a `Job`: the request, the offer it was accepted for, and a way to hear that it was
  cancelled.
- A computer can require that an offer is opened only by a permission that names it
  (`LocalAdmissionGate.byNameOnly`).
- `hermod-phone` is a new library for phone apps, in Kotlin.
- NATS subjects begin with `hermod3.`.
- Built and tested with nats-server 2.15, restic 0.20, Syncthing 2 and Incus 6.0 and 7.0. Hermod refuses other
  versions of these and says which one it needs. `scripts/check-parts.sh` shows whether newer ones exist.
- `hermod-node run` takes the directory of a machine in place of a scope and a capability class. New:
  `hermod-node trial-house` and `hermod-node ask`.

### Removed

- `Capability`, `CapabilityTable`, `SignedGrant`, `GrantAuthority`, `EnvelopeSigning`, `NodeIdentity` and
  `HermodProbe`. Their work is done by `Announcement`, `Offer`, `OfferTable`, `Grant`, `HouseList`, `TaskEnvelope`
  and `KeyFile`.
- Announcements no longer carry `charging`, `idle` and `loadFactor`. A computer says free, lent or busy.

## 0.2.0 (2026-10-03)

Protocol version 2: a door knows who sent an envelope.

### Changed
- **Envelopes are signed by the sending device.** `EnvelopeSigning` defines
  the bytes (every stable field, length-prefixed, params in key order) and
  signs them with the device's Ed25519 key. In 0.1.0 the signature field was
  carried but never defined or checked.
- **Advertisements carry the device's public key** (`publicKey`, X.509 SPKI).
  The table can look a device up by id (`CapabilityTable.find`).
- **The door verifies the sender before anything else.** `LocalAdmissionGate`
  built with an origin lookup refuses an unknown device, a device that
  advertises no key, a bad signature, or an envelope naming another scope.
  Then expiry, budget and the grant as before.
- **A grant is checked against the sender:** it must be for the envelope's
  scope and for the class of the device that sent the task.
- `HermodService` advertises its key and both of its doors verify;
  `HermodProbe` advertises an ephemeral key and signs with it.

### Build
- The Central bundle is staged from an empty directory and refuses to carry
  any version but the one being released.

### Compatibility
- An old advertisement decodes (no key). A 0.1.0 device's envelopes are
  refused by a 0.2.0 door with "advertises no key"; a 0.1.0 door still admits
  a 0.2.0 device's envelopes, since it never looked. Update the devices that
  send tasks first.
- The four-argument `LocalAdmissionGate` constructor remains, for tests of the
  other checks: it does not verify origins (`verifiesOrigin()` is false).

## 0.1.0 (2026-08-26)

Initial release.

### Features
- **Capability gossip**: devices advertise their class, load, and resident data
  domains; last-write-wins, with entries expiring by TTL. No registry.
- **Local routing**: each device routes from its own view — capability class,
  then data residency, then idle before charging before least-loaded.
- **Executor-owned admission**: placement is a proposal; the receiving device
  re-checks and may decline. Refusal drives concurrency instead of a queue.
- **Consent that travels**: a `SignedGrant` rides in the envelope and is
  verified where the data lives, with canonical length-prefixed signing bytes
  so a grant cannot be widened in transit. Deny by default.
- **Single-offer door protocol**: one request carries the envelope, one reply
  carries admission and result. A dead door times out into a decline.
- **NATS reference transport**: gossip and task RPC, with heartbeats that
  report real OS load.
- **`hermod-node`**: a compute-only mesh member that runs `inference.chat`
  against any OpenAI-compatible endpoint.
- **Zero-dependency core**: `hermod-core` resolves to an empty runtime
  classpath, enforced by the build, so it can be vendored as a directory copy.
