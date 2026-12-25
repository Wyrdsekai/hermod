# AGENTS.md

For an AI coding agent (Claude Code, Cursor, Codex and the like) that works in this repository, or that helps somebody
install and use Hermod. If you are a person, start with [README.md](README.md).

## What Hermod is

Hermod lets the computers of one household share what they have: a graphics card, an AI model that runs on it, disk
space, a printer, a screen, the files on a USB stick, a camera. The people of the household decide who may use what.
There is no cloud service and no central computer that decides for the others.

How it works, in five sentences:

1. A household is called a **house**. Its computers are **machines**, and it has **people** and **programs**.
2. One signed list says who belongs and who may do what. Every machine keeps a copy and checks every entry.
3. Each machine tells the others what it lends (a graphics card, a model, disk space, a device) and whether that is
   free.
4. A request is signed by the person who asks and by the machine it comes from. The machine that would do the work
   checks it and may say no.
5. The machines talk through a message program, NATS, which one of them runs.

Words you will meet in the code and the documents: a **grant** is a permission (who may use what, how much, when);
an **offer** is one thing that a machine lends; the **door** is the part of a machine that decides whether to accept a
request; a **carrier** is a machine that runs the message program; the **page** is a web page for phones that one
machine serves.

## What is where

| Path | What it is |
|---|---|
| `hermod-core/` | The rules: the signed list, grants, requests, answers, the door. **No dependencies.** |
| `hermod-nats/` | Carries the messages between machines over NATS; `HermodService` ties a machine together. |
| `hermod-node/` | The `hermod` program that people install, and the page for phones. Scripts that are put on a machine are in `hermod-node/src/main/dist/`. |
| `hermod-phone/` | A Kotlin library for phone apps, with an Android app (`android/`) and an iPhone app (`ios/`). |
| `scripts/` | Scripts that fetch the other programs Hermod uses (NATS, restic, Syncthing) and the Java it runs on, each with a checksum; and those that build, fetch and try the native program. |

| Document | Read it for |
|---|---|
| [README.md](README.md) | what Hermod is, in plain words |
| [INSTALL.md](INSTALL.md) | putting it on computers, step by step |
| [USAGE.md](USAGE.md) | every everyday task, with the command for it |
| [PROTOCOL.md](PROTOCOL.md) | the exact messages and rules; the code in `org.wyrdsekai.hermod` says the same |
| [PROGRAMS.md](PROGRAMS.md) | what a program or an AI agent can ask of a house, and in which form |
| [SECURITY.md](SECURITY.md) | what counts as a security problem, and how to report one |
| [CONTRIBUTING.md](CONTRIBUTING.md) | how to send a change, and how a release is made |
| [CHANGELOG.md](CHANGELOG.md) | what changed in each version |

## Build and test

A JDK, 21 or later. Gradle is included (`./gradlew`). The computers that Hermod is installed on need no Java: Hermod
brings one along, cut down to the modules listed in `hermod-node/src/main/dist/java-modules.txt`.

```bash
./gradlew build          # compiles, runs all tests, and checks that hermod-core has no dependencies (about half an hour; the CI runs the same tests in fourteen parts at once)
./gradlew test           # the tests only
./gradlew :hermod-node:checkJavaModules   # part of build: that list is exactly what the program uses of Java
./gradlew :hermod-node:checkNativeList    # part of build: the lists for the native program are what the program has
./gradlew installDist    # builds the program into hermod-node/build/install/hermod-node/
```

The tests need nothing else installed. Some are skipped unless a real program is at hand, which you name in the
environment:

| Variable | What it turns on |
|---|---|
| `HERMOD_TEST_NATS=nats://127.0.0.1:4222` | tests that use a running NATS server |
| `HERMOD_TEST_NATS_SERVER=<path of a nats-server>` | tests that start their own |
| `HERMOD_TEST_RESTIC=<path of a restic>` | tests that make real backup copies |
| `HERMOD_TEST_SYNCTHING=<path of a syncthing>` | tests that carry real folders |
| `HERMOD_TEST_JAVA=<path of a java-linux-amd64.tar.gz>` | a test that runs Hermod on the Java that it brings along |
| `HERMOD_TEST_SOCAT=<path of a socat>` | tests that open the connection of a loan, for a device that is lent |
| `HERMOD_TEST_SCANIMAGE=<path of a scanimage>` | a test that scans with the pretend scanner of SANE |
| `HERMOD_TEST_STORAGE=yes` | tests that open a real file system as a lent stick has one. **They become root on this computer** |
| `HERMOD_TEST_SCSI=yes` | a test that exchanges two pretend cards. **It loads and removes a module of the kernel (`scsi_debug`), as root** |

`./scripts/fetch-nats-server.sh`, `fetch-restic.sh`, `fetch-syncthing.sh` and `fetch-java.sh` put those programs into
`~/.cache/hermod/`.

**Hermod's helper for Macs** is a small program through which a Mac lends its camera and its microphone, and sends its
own screen and sound. Its source is `hermod-node/src/main/mac/`, and only a Mac can build it:
`./scripts/build-mac-helper.sh <a Mac, by its name for ssh>` has it built there and puts it into `~/.cache/hermod/`
here. The tests do not build or run it; they only check its source. `./scripts/build-mac-helper.sh --trial <a Mac>` runs
it on that Mac with a made-up picture and sound, and says which of its rules held.

A built folder with that Java unpacked in it runs where it lies, also on a computer that has none. `installDist` empties
the folder, so unpack it afterwards:

```bash
tar -xzf ~/.cache/hermod/java-linux-amd64.tar.gz -C hermod-node/build/install/hermod-node
```

Hermod also comes as one native program without a Java, for Linux on x86-64: `./scripts/build-native.sh` makes it (a few
minutes), `./scripts/try-native.sh` tries it. The tests above run on Java and prove nothing about it. When you add a
record, an enum or a resource, `./gradlew :hermod-node:writeNativeList` writes the list that it needs anew.

## Helping somebody install and use it

Follow [INSTALL.md](INSTALL.md) and [USAGE.md](USAGE.md); do not make up commands. The shape of an install:

```bash
./scripts/fetch-nats-server.sh amd64
./scripts/fetch-java.sh linux-amd64                               # once for each kind of computer: also linux-arm64, darwin-arm64, darwin-amd64, windows-amd64
./gradlew installDist
hermod-node/build/install/hermod-node/bin/hermod install --here   # this computer
hermod house create                                               # asks for a name, a passphrase and a PIN; shows 24 words once
hermod install north --carry 10.0.0.2                             # another computer, which runs the message program
hermod install tv --share 0                                       # another computer, which lends its graphics card
hermod status
```

`--native` with an install puts the native program there. Add it only if the person asks for it
([INSTALL.md](INSTALL.md#hermod-without-a-java)).

Things to know before you run anything for a person:

- **`hermod help` lists every command.** Check a command there before you suggest it.
- **Installing changes a computer.** `hermod install` adds a service, a system account and files, and asks for a yes
  first. Do not answer that yes for somebody; let them read what it says. `hermod uninstall` removes all of it.
- **The secrets are the person's.** The passphrase, the PIN and the 24 words are typed by the person. Never ask them
  to paste these to you, never store them, and never choose them for a house that is meant to last.
- **The 24 words are shown once.** Make sure the person has written them down before you go on.
- **Remote installs need SSH and `sudo` without a password** on the other computer. If that is missing, say so; do not
  work around it.
- **Some commands cannot be undone**: `hermod update` installs system updates, `hermod restart` restarts a computer,
  `--lost` shuts a key out for good, and `hermod room --drop` deletes what is in a room. Ask first.
- **A refusal is an answer, not an error.** "busy", "nothing allows you this" and the like tell you what to do next:
  wait, ask another machine, or have the owner give a permission (`hermod allow`).

## Rules for changing the code

- **`hermod-core` has no dependencies.** The build fails if that stops being true. If a class needs a library, it
  belongs in another module.
- **`PROTOCOL.md` and the classes in `org.wyrdsekai.hermod` change together**, in one commit. A change to the messages
  needs a new protocol version and a line in the changelog.
- **No by default.** No record, no key, a record that ended, was taken back or was altered: refuse, and say why.
- **The machine that does the work decides.** Choosing a machine is only a proposal. A refusal is normal and sends the
  request to the next machine.
- **No machine chooses for the others.** The message program carries; it does not decide.
- **Everything has an owner, and nobody stands above an owner.** Nothing that the key of the house signs may open a
  person's data.
- **Permissions only allow.** Do not add a record that forbids; the order of rules would start to matter.
- **One key, one job.** The house, a machine, a person and a program each have their own.
- **Availability, not presence.** Hermod says whether a machine and what it lends are available. Never who is there.
- **Record kinds and sizes, never contents.** No prompts, file names or program names in a log, an announcement or a
  total.
- **A rule is only a rule when a test enforces it.** Tests are named for the behaviour they protect, such as
  `ARefusedDoorSendsTheErrandOnwardTest`. New behaviour needs a test. A bug fix needs a test that fails without the
  fix.
- **A new way of carrying messages** must pass `TheAdvertisementSurvivesTheWire`, `TheSignatureSurvivesTheWire` and
  `AKnockAndItsAnswerSurviveTheWire` first.
- **Scripts in `hermod-node/src/main/dist/` run as root on people's computers.** Keep them small, pass nothing
  through that was not checked, and test them.
- **Security problems are reported in private**, as [SECURITY.md](SECURITY.md) says, not in an issue or a pull request.
- **Write documents plainly.** Say what the thing does, in words that somebody new can follow. Run every command that
  you write down.
