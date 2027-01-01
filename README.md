# Hermod

Hermod lets the computers in one household share what they have with each other: a graphics card, an AI model that
runs on it, space on a disk, a printer, a screen, a camera. The people who live there decide who may use what.

It is made for a home, a shared flat, a small office or a lab: a handful of computers and the people who use them.
Nothing goes through a company's servers. Your computers talk to each other on your own network, through a small
message program that one of them runs.

## What you can do with it

- **See what is free.** One command, or one page on your phone, shows every computer of the household and whether its
  graphics card is free or in use.
- **Use an AI model that runs on another computer.** The computer with the strong graphics card runs the model. The
  laptop in the next room asks it questions.
- **Keep your own computer for yourself when you need it.** Whoever sits at a computer comes first. Say "mine" and
  nothing new from the others is started on its card. Start a game, and Hermod sees that by itself and gets out of
  the way.
- **Decide who may use what.** For each person or group you say which computer, how much, at which hours, and until
  when. What nobody was given is refused.
- **Use a phone.** A phone joins by scanning a QR code. After that it can show what is free, ask a model, and approve
  changes.
- **Keep backup copies** of your folders on a computer with a large disk. Only you can read them.
- **Give somebody a space of their own** on a computer to run their programs in, walled off from everything else
  there. This is called a *room*.
- **Use what is attached to another computer.** Print on the printer in the study, play a film on the screen in the
  living room, copy files from a USB stick that is plugged in upstairs, scan a page on the scanner in the next room.
  Each device is lent by name to the people you choose, and whoever sits at that computer can take it back at any
  moment.
- **Let somebody see through your camera, or listen through your microphone, for a while.** A camera or a
  microphone belongs to one person, and only that person can give it: to one person, for ten minutes or for a time
  they set. Nobody else is told that it exists, and whoever sits at that computer is told while it is on and can
  switch it off.
- **Let your own programs take part.** A script or an AI agent gets an identity of its own and only the permissions
  that you give it.
- **Keep the computers up to date** from one place.

## Get started

1. **[INSTALL.md](INSTALL.md)** puts Hermod on your computers, step by step. The short form, typed on the computer you
   sit at, with the others reachable over SSH:

   ```bash
   ./scripts/fetch-nats-server.sh amd64    # once: fetches the message program
   ./scripts/fetch-java.sh linux-amd64     # once for each kind of computer: the Java that Hermod runs on
   ./gradlew installDist                   # builds Hermod
   hermod-node/build/install/hermod-node/bin/hermod install --here
   hermod house create                     # makes your household; asks for a name, a passphrase and a PIN
   hermod install north --carry 10.0.0.2   # another computer, which will run the message program
   hermod install tv --share 0             # another computer, which lends its graphics card
   hermod status                           # shows the household
   ```

   Every `install` first looks at the computer, tells you what it found and what it will put there, and waits for your
   yes. `hermod uninstall tv` removes all of it again.

2. **[USAGE.md](USAGE.md)** shows how to use it day to day: asking a model, keeping a card for yourself, letting people
   in, phones, backups, and the rest.

## Words used here

| Word | What it means |
|---|---|
| **house** | Your household as Hermod knows it: the computers and the people that belong together. You make one house and add computers and people to it. |
| **machine** | A computer in the house. |
| **person** | Somebody in the house. Each person has their own key, so Hermod always knows who is asking. |
| **program** | A script or an AI agent that takes part in the house under a name of its own. |
| **lend** | A machine lends something when it makes it available to the others: a graphics card, a model, disk space, a device. |
| **device** | Something attached to a machine that it can lend: a printer, a scanner, its speakers, its screen, the files on a USB stick, or another thing that is plugged into a USB port. A camera or a microphone is lent too, but as one person's own. |
| **loan** | The time for which somebody has a device that a machine lends. It ends when they give it back, when its time is over, or when whoever is at that machine takes it back. |
| **digits** | Sixteen characters that stand for a person's key, shown by `hermod people`. They are for saying whom you mean where a name is not enough. Nobody has to compare them. |
| **"mine"** | What you say to keep a machine for yourself for a while, with `hermod mine` or on the page. It keeps the graphics card free of new work from others. Said at a machine that lends devices, it takes those back at once. |
| **confirm** | The house itself says who a person is, once, with its passphrase, after that person's own phone or computer has answered a code on the screen. Only a confirmed person can be given a camera or a microphone. |
| **room** | A small, separate Linux system on one of your machines, for one person to run their own programs in. It has its own share of processors, memory and disk, and it reaches the internet but nothing else in your home. A machine that offers these "gives rooms". |
| **permission** | A record that says who may use what, how much, at which hours and until when. In commands and in the other documents it is called a *grant*. |
| **message program** | The program through which the machines talk to each other. One machine of the house runs it. It is [NATS](https://nats.io), and Hermod installs it for you. |
| **the page** | A web page for phones, which one of your machines serves on your home network. |
| **passphrase** | A long password that protects the key of the house. It is asked for when something important changes, such as a new computer or a new person. |
| **PIN** | A short number of your own, for everyday changes. |
| **24 words** | Shown once when you make the house or join it with only a phone. Write them on paper. They are the only way back if a computer or phone is lost. |

## How it stays safe

- **Every machine decides for itself.** A machine that is asked for something checks who is asking and whether they
  may have it. It can say no, and that is normal.
- **Nobody stands above everybody.** Each thing has an owner. The house owns its machines; a person owns their own
  data. Only the owner gives others the use of something. There is no master account that can open everybody's data.
- **Everything is signed.** A request carries the signature of the person who asks and of the machine it comes from.
  A changed or copied request is refused.
- **No by default.** Without a permission the answer is no, and the refusal says why.
- **Names are checked.** A permission says the name that its giver read. The machine that lends compares it with its
  own list, and if that person is called something else there, the permission opens nothing.
- **Nothing private is written down.** A machine notes who asked, what kind of thing, and how much. It never notes
  what was asked or what was answered.

[SECURITY.md](SECURITY.md) says what counts as a security problem and how to report one in private.

## What Hermod is not

- **Not a waiting line for jobs.** Nothing is queued. If a machine is busy or gone, you are told so, and the next
  machine is asked.
- **Not a central planner.** No machine chooses for the others.
- **Not a way to move large files.** Requests carry small things: a chat request to a program's local address may be
  4 MiB, including a long context or several pictures. Backups and folders travel by other programs that Hermod starts
  for you (restic and Syncthing).
- **Not remote control of a computer.** A screen that is lent shows what the borrower sends to it, such as a film.
  The borrower does not see that computer's desktop and cannot steer it. Keyboards and mice are never lent.
- **Not a way to watch people.** A camera is given only by the person it belongs to, to one person, for a set time.
  Whoever is at that computer is told while it is on and can switch it off.
- **Not a way to see who is at home.** It says whether a machine and what it lends are available, never who is there
  or what they do.
- **Not a wall against the owner of a machine.** Whoever administers a computer can see what runs on it and what lies
  on its disks, unless it was locked before it got there (your backups are). Whoever runs the message program can
  read what passes through it.

## For developers

Hermod is written in Java, with a library for phones in Kotlin.

| Part | What it is |
|---|---|
| `hermod-core` | The rules: who belongs, who may do what, requests and answers. It depends on nothing else. |
| `hermod-nats` | Carries the messages between machines over NATS. |
| `hermod-node` | The `hermod` program that you install, with the page for phones. |
| `hermod-phone` | A library for phone apps, with a small app for Android and one for iPhones. |

`hermod-core` and `hermod-nats` are published as libraries:

```kotlin
dependencies {
    implementation("org.wyrdsekai:hermod-core:0.5.0")   // the rules only
    implementation("org.wyrdsekai:hermod-nats:0.5.0")   // and the messages over NATS
}
```

To try the libraries on one computer without installing anything, you need a NATS server and a model server that
speaks the usual chat format (OpenAI-compatible). This makes a throwaway house of two pretend machines, has one lend a
model, and asks for it from the other:

```bash
./gradlew installDist
cd hermod-node/build/install/hermod-node/bin
./hermod-node trial-house /tmp/trial desk box
./hermod-node run nats://127.0.0.1:4222 /tmp/trial/box http://127.0.0.1:8200 default
```

and in a second terminal, in the same directory:

```bash
./hermod-node ask nats://127.0.0.1:4222 /tmp/trial/desk default "hello"
```

`run` takes the address of the NATS server, the directory of one pretend machine, the address of the model server, and
the name of a model there. A trial house lasts a week.

In your own program, a machine that only asks looks like this:

```java
var clock = Clock.systemUTC();
var list = new HouseList(housePublicKey);               // the one thing this machine believes unchecked
records.forEach(r -> list.add(r, clock.instant()));     // from a file or from another machine; each one is checked

var nats = Nats.connect("nats://127.0.0.1:4222");
var service = new HermodService(new NatsGossip(nats, list.houseId()), list, machineKey,
    list.houseId(),                                     // whose machine this is: the house's
    List.of(), null,                                    // lends nothing and runs nothing: it only asks
    new DoorLedger.InMemory(), clock);
service.remoteDoors(new NatsDoors(nats, list, machineKey, clock, Duration.ofSeconds(150)));
service.start();

var task = Task.of("inference.chat", Offer.MODEL, "default",
    Map.of("prompt", "hello"), 256);                    // 256 tokens at most
var result = service.mesh(personId, personKey).submit(task);
```

`submit` asks each machine that lends such a model in turn, and gives back the first answer. If every one says no, it
tells you why each of them did. A machine that has just started has heard nobody yet: the others say what they lend
every thirty seconds.

A permission is one kind of record, a grant. This one lets the group `friends` use one graphics card on Saturday
evenings:

```java
var friends = new GroupName(list.houseId(), "friends");
var card = Target.Offers.one(machineId, offerId);
var grant = Grant.of(list.houseId(), new Who.Group(friends), card, now, Grant.USE).at("sat 18:00-23:00");
list.add(list.next(grant, houseKey, Duration.ofDays(90), now), now);
list.add(list.next(new Membership(friends, friendId), houseKey, Duration.ofDays(90), now), now);
```

Where to read on:

- [PROTOCOL.md](PROTOCOL.md): the messages and the rules, exactly.
- [PROGRAMS.md](PROGRAMS.md): what a program or an AI agent can ask of the house, and in which form.
- [CONTRIBUTING.md](CONTRIBUTING.md): how to build, test and send a change.
- [AGENTS.md](AGENTS.md): the same, written for a coding agent.
- [CHANGELOG.md](CHANGELOG.md): what changed in each version.

### How a request travels

| Step | What happens |
|---|---|
| 1. Belong | The house signs a record for each machine and person. Owners sign who may do what. Every machine keeps a copy of this list and checks each record. |
| 2. Announce | Each machine says what it lends and whether that is free or busy, signed with its own key. |
| 3. Choose | The machine that asks picks a fitting offer from what it has heard: the right kind, allowed for this person, free. |
| 4. Decide | The machine that is asked checks who is asking, that the request is new and meant for it, and what that person may use. It may refuse. |
| 5. Run | It does the work and returns a signed answer. It notes who and how much, never what. |

If a machine refuses, the next one is asked.

## Requirements

- **The machines** run Linux (with systemd), macOS or Windows. One of them, with Linux or Windows, runs the message
  program.
- **The computer that you install from** runs Linux, and needs a Java development kit (JDK), version 21 or later, to
  build Hermod.
- **The others need no Java.** Hermod brings its own along, for itself alone. Only Windows on an ARM processor needs a
  Java of its own. On many Linux machines Hermod can also run as one program without any Java, if you [ask for
  it](INSTALL.md#hermod-without-a-java).
- **Devices** are lent and used as this table says. Rooms are given by machines with Debian or Ubuntu Linux.

| | Linux | a Mac | Windows |
|---|---|---|---|
| lends its speakers, its screen, a camera, a microphone | yes | yes | no |
| lends a printer, a USB stick, a scanner, another USB device | yes | no | no |
| uses what others lend | yes | yes, but no USB device as a whole | no |

Whoever uses `hermod-core` or `hermod-nats` as a library needs Java 21 or later.

## License

Apache-2.0. See [LICENSE](LICENSE).
