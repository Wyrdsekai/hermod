# Changelog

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
