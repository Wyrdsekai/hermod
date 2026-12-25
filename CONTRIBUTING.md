# Contributing to hermod

Thank you for your interest in contributing.

## Getting Started

```bash
git clone https://github.com/Wyrdsekai/hermod.git
cd hermod
./gradlew build
```

You need JDK 21 or later. The Gradle wrapper fetches Gradle itself. Running a
node also needs a NATS server.

## Project Structure

- `hermod-core/` — the protocol. **No dependencies**, and the build enforces it.
- `hermod-nats/` — the reference transport over NATS, and `HermodService`
- `hermod-node/` — `hermod`, the program that people install on their computers, with the page for phones; and
  `hermod-node`, a small program to try the libraries with
- `hermod-phone/` — what a phone needs to be a phone of a house, in Kotlin: its key, the pairing, and requests that it
  signs itself. It depends on none of the others; the tests of `hermod-node` let it speak with the real page
- `PROTOCOL.md` — the wire format and the rules
- `README.md`, `INSTALL.md`, `USAGE.md` — what it is, how to install it and how to use it, for people who are not
  programmers. Keep them that plain: explain every word that is Hermod's own, and run every command you write down

## The zero-dependency core

`hermod-core` must resolve to an empty runtime classpath. `checkNoDependencies`
runs as part of `check` and fails the build otherwise.

This is not tidiness. Platforms that cannot take a JVM dependency vendor the
core as a directory copy, and a dependency slipping in would end that without
anyone noticing. If you are about to add a line to `hermod-core`'s
`dependencies`, the class you are writing probably belongs in `hermod-nats`.

## The Java that Hermod brings along

Machines need no Java of their own. `./scripts/fetch-java.sh` makes one for each
kind of machine with `jlink`, from the modules that
`hermod-node/src/main/dist/java-modules.txt` lists, and `hermod install` takes
it along. `checkJavaModules` runs as part of `check`: it reads out of the jars
which modules they use, and fails if the list has one too few or one too many.
If it stops you, add the module with a word on what it is for, run the fetch
script again, and ask yourself first whether the new use is worth its size
(`java.desktop` alone is 15 MB). What is found only by name at run time, it
cannot see.

## The native program, and what it has to be told of

`hermod install --native` puts Hermod on a Linux machine as one native program,
which `./scripts/build-native.sh` makes with GraalVM. Such a program has only
what GraalVM can see that it needs. What is found by its name while the program
runs has to be in a list, or it fails there, and only there: **the unit tests
run on Java and notice nothing.** So the build notices. `checkNativeList` runs as part of
`check`, needs no GraalVM, and fails when the program has something that the
lists in `hermod-node/src/main/native/` do not have:

| File | What it lists | When the build says that it is wrong |
|---|---|---|
| `ours.json` | Hermod's own records, enums and whatever else Jackson could read or write, and the files that come with the program | `./gradlew :hermod-node:writeNativeList`, a few seconds, and commit it |
| `licenses/` | the license text of every library that is inside the program; it goes along in the file that is published | put the text there, under the library's name |
| `by-name.txt` | every place in Hermod's code that finds something by its name: a file, a class, a mapper of Jackson | see that a list has what is found there, then add the line that the build shows |
| `theirs.json`, `made-with.txt` | what the libraries and Java itself find by name, and the libraries that this was seen with | `./scripts/native-list.sh`, which runs the tests under GraalVM's agent and takes about half an hour |

What it cannot see: a library, or Java, that finds something new by its name
because Hermod uses it in a new way, without a new version and without a call
that is one of those. After such a change, run `./scripts/native-list.sh` too,
and try the program.

`nativeListGapsAreFound`, in `check` too, leaves out one entry after another and
fails if `checkNativeList` would let that pass.

Both kinds have a file `made-from` beside the program: a sum over everything in
`src/main` of the three modules, the libraries themselves, the build files, and
the script that makes the native program. An install refuses a native program
that has another sum than its own jars, so after each change it has to be built
again.

`./scripts/try-native.sh` starts the program that was built and makes a house
with it. The CI builds and tries it on every push, and when a release is
published on GitHub, `.github/workflows/release.yml` puts that same file beside
the release. Whether the program runs on an older system is checked where it is
built: it is not kept if it needs a newer C library than
`NativeProgram.C_LIBRARY`, any other library, or a newer processor than the
first ones of x86-64.

It is made for Linux on x86-64 only, so far. Which kind an install takes when
nothing is said is decided in one place, `Kind.USUAL`.

## Installing over an older Hermod

`install.sh`, `install-mac.sh` and `install.ps1` hold two rules, which stand at
the top of the first. At every moment one folder on the machine is known to
have answered, and no step deletes it or takes it for the unproven one. And
once the older Hermod is stopped, the exchange, or putting the older one back,
runs to its end on the machine itself, whatever becomes of the connection.

Before the older one is stopped, the newer one is asked whether it can read what
the machine keeps (`hermod can-read`). It refuses for exactly the
files without which the service does not start
(`ANewerHermodIsAskedWhetherItCanReadWhatIsKeptHereTest` breaks one after the
other and starts the service each time). So when the service comes to read
something new at its start, `KeptHere` has to read it too.

`ANewerHermodThatDoesNotWorkLeavesTheOlderOneRunningTest` runs all three
scripts on a made-up machine. The one for Windows it runs with PowerShell 7,
where there is one, and with what only Windows has played: Windows' own
PowerShell is 5.1, so a change to `install.ps1` has to be tried on a Windows
machine.

## Changing the protocol

`PROTOCOL.md` and the classes in `org.wyrdsekai.hermod` describe the same
thing. If you change one, change the other in the same commit — a protocol
document that has drifted from the code is worse than none, because people
trust it.

Wire-format changes need a version bump and a note in the changelog. Adding an
optional field is usually compatible; changing the meaning of an existing one
is not.

## Tests

```bash
./gradlew test
```

Tests are named for the behaviour they pin, not the method they call —
`ARefusedDoorSendsTheErrandOnwardTest` rather than `RouterTest`. A test whose
name does not say what breaks if it fails is hard to act on when it goes red
two years from now.

New behaviour needs a test. A bug fix needs a test that fails before the fix.

The tests need no NATS server. The few that use one are skipped unless you give
its address: `HERMOD_TEST_NATS=nats://127.0.0.1:4222 ./gradlew test`.

Nearly all of the time is the tests of `hermod-node`: about half an hour,
against under a minute for everything else. They run one class at a time,
because many of them wait real seconds for something and are late on a machine
that runs several at once (`-PtestForks=4` does that, for whoever wants to try:
less than half the time on sixteen threads, and now and then a test that gives
up).

The CI is quick another way: it runs them in fourteen parts, each on a machine of
its own (`./gradlew :hermod-node:test -Pshards=14 -Pshard=3` is the third of
them, and `./gradlew :hermod-node:testParts` shows which classes each part
has). Every test class is in exactly one part; nothing is left out to save
time. If the parts grow uneven, `python3 scripts/test-times.py` after a whole
build writes down anew how long each class takes.

## The programs of others

`hermod-node` brings three programs along (nats-server, restic, Syncthing) and
the Java that it runs on (Eclipse Temurin), makes its native program with
GraalVM, drives one that a machine's own packages bring (Incus), and is built with a few
libraries. Each is held to the version it was tried with: the fetch scripts
name a version and its checksums, the program refuses to start one of another
line than the one it was written against (`EachProgramOfAnotherIsHeldToTheLineItWasTriedWithTest`
keeps the two in step), and nothing brings itself up to date.

```bash
./scripts/check-parts.sh
```

says which of them have a newer release, and changes nothing. To take one:
change the number and the checksums, read what its makers say has changed, run
the tests that use the real program (`HERMOD_TEST_NATS_SERVER`,
`HERMOD_TEST_RESTIC`, `HERMOD_TEST_SYNCTHING` and `HERMOD_TEST_JAVA`, each the
path of one), and commit the number and whatever had to change with it together.
What Incus does with the words it is given cannot be tried in a test: that takes
a machine.

## Pull Requests

- One change per PR
- Tests for new behaviour
- `./gradlew build` green, which includes the zero-dependency check
- Update `PROTOCOL.md` if the wire format or the rules changed

## Code Style

Standard Java conventions. Prefer records for data, interfaces for seams, and
comments that explain why rather than what.

## Releasing

Publishing goes from the **public tree**, not this one — what ships should be
built from the source people can read. The build refuses otherwise.

```bash
./scripts/export-oss.sh            # then commit and push ../hermod-oss
cd ../hermod-oss
./gradlew centralBundle            # signs, stages, zips -> build/central/hermod-<version>.zip
```

The bundle carries only the version being released: the staging directory is
emptied first, and the build fails if another version is found in it. Central
is immutable, so a bundle that also carries an already-published version is
refused whole.

Upload the bundle to the Central Publisher Portal. `TOKEN` is the base64 of
`username:password` from the Portal's token page:

```bash
curl -sS --fail-with-body \
  -H "Authorization: Bearer $TOKEN" \
  -F bundle=@build/central/hermod-0.4.0.zip \
  "https://central.sonatype.com/api/v1/publisher/upload?name=hermod-0.4.0"
```

It returns a deployment id. The default is `USER_MANAGED`, so the deployment
waits in the Portal for you to review and publish it — add
`&publishingType=AUTOMATIC` only when you want it to go out on validation alone.

Signing uses the gpg agent. If `GPG_TTY` is not set, gpg has nowhere to draw
its prompt and the build fails with `Inappropriate ioctl for device` — which
reads like a broken key but is only a missing environment variable:

```bash
export GPG_TTY=$(tty)
echo test | gpg --clearsign > /dev/null    # cache the passphrase first
./gradlew centralBundle
```

The agent caches for 10 minutes by default. For a longer run, set
`default-cache-ttl 3600` in `~/.gnupg/gpg-agent.conf` and
`gpgconf --reload gpg-agent`.
