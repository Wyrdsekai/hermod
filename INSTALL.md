# Installing Hermod

This puts Hermod on the computers of your household, one after another. You sit at one computer for all of it. Plan
about half an hour for the first three computers.

If a word here is new to you, the table "Words used here" in [README.md](README.md) explains it.

## What you need

- **Two or more computers** on the same home network. Linux (with systemd), macOS or Windows.
- **One computer that is switched on most of the time**, running Linux or Windows. It will run the message program
  through which the others talk. A Mac cannot do this part.
- **A way from your computer into the others**: you can type `ssh north` and get in without being asked for a
  password, and on that computer `sudo` works without a password too. Hermod installs over this way in, and it cannot
  type passwords for you. (On Windows: the account that SSH reaches is an administrator.)
- **The computer you sit at runs Linux**, and has this repository, `git` and `curl` (and `unzip`, if one of the others
  runs Windows). The other computers are installed from it. A Mac or a Windows computer can be in the house, but the
  installing is not done from one.
- **A Java development kit (JDK), version 21 or later, on that one computer**, because Hermod is built there. Java is
  what Hermod is written in. `javac -version` shows whether it is there; on Ubuntu or Debian,
  `sudo apt install openjdk-21-jdk-headless` or a newer one brings it. The other computers need no Java: Hermod brings
  its own along, for itself alone. Only for Windows on an ARM processor there is none to bring; such a computer needs a
  Java of its own, 21 or later.

You do not need to open anything to the internet, and you need no account anywhere.

## What Hermod puts on a computer

| What | Where (on Linux) |
|---|---|
| the program | `/opt/hermod` |
| the Java that it runs on, about 55 to 65 MB. Only Hermod uses it. A Java that the computer has is then not used and not changed. It is there if you fetched it (step 1), and not on a computer with [the native program](#hermod-without-a-java) | `/opt/hermod/runtime` |
| its settings | `/etc/hermod` |
| its key, the list of who belongs, its record of requests | `/var/lib/hermod` |
| a system account that cannot log in, and a service, both named `hermod` | |
| the command `hermod` | `/usr/local/bin/hermod` |

The service is kept small on purpose: little memory, one processor's worth of work, lowest priority, and no rights
beyond its own files. It listens on the network only where you ask it to: on the machine that runs the message
program, and on a machine that serves the page for phones, lends disk space, lends a device, or gives rooms
(walled-off spaces for people to run programs in; "Optional parts" below says more).

`hermod uninstall` takes all of it away again. Nothing else on the computer is changed.

## Step 1: get Hermod and build it

On the computer you sit at:

```bash
git clone https://github.com/Wyrdsekai/hermod.git
cd hermod
./scripts/fetch-nats-server.sh amd64    # fetches the message program; use arm64 for an ARM computer
./scripts/fetch-java.sh linux-amd64     # fetches the Java that Hermod runs on
./gradlew installDist                   # builds Hermod; takes a minute or two the first time
```

The first script fetches NATS, the message program, from its makers and checks that the file is the expected one. The
second does the same for Java (Eclipse Temurin) and cuts it down to the parts that Hermod uses. It runs on a Linux
computer only, and makes the Java for the other systems too. It downloads about 140 MB the first time. Run it once for
each kind of computer in your house:

| Computer | Command |
|---|---|
| Linux, with an Intel or AMD processor | `./scripts/fetch-java.sh linux-amd64` |
| Linux, with an ARM processor (such as a Raspberry Pi with a 64-bit system) | `./scripts/fetch-java.sh linux-arm64` |
| a Mac with Apple's own chip (M1 and later) | `./scripts/fetch-java.sh darwin-arm64` |
| a Mac with an Intel processor | `./scripts/fetch-java.sh darwin-amd64` |
| Windows, with an Intel or AMD processor | `./scripts/fetch-java.sh windows-amd64` |

Each kind after the first is another 80 MB or so. If you leave one out, Hermod runs on the Java that the computer has,
if that is version 21 or later; if it has none, the install stops and names the command that is missing.

The script keeps what it downloaded in a folder whose name begins with `~/.cache/hermod/temurin-`, up to 450 MB, so that
the next kind is quicker. When you have fetched all that you need, you may delete it: `rm -r ~/.cache/hermod/temurin-*`.

**Security fixes for this Java come only with Hermod.** The updates of the computer's own system do not reach it. It
gets them when you fetch a newer Hermod and install it on each computer again ("A newer version" below).

If you want a computer to run Hermod on its own Java (21 or later) instead, whose fixes come with that system's updates,
add `--runtime none` to its install, each time that you install there. On a Mac this works only with a Java that nobody
but the Mac's administrator (root) can change, which is how the installers of Java's makers put it there. Hermod refuses
the Java of Homebrew, and one in somebody's own folder: they belong to one person's account, and Hermod would run them
as administrator.

The Java for Linux on an ARM processor is made in the same way as the others, but this version was not tried on a real
computer of that kind.

You can now go on with step 2. There is another kind of Hermod, for some Linux computers, that needs no Java at all: see
["Hermod without a Java"](#hermod-without-a-java) below. You can change a computer to it at any later time.

## Step 2: your own computer, and the house

```bash
hermod-node/build/install/hermod-node/bin/hermod install --here
```

It shows what it found on this computer and what it will put there, and asks `Go on? (yes)`. Type `yes`. From now on
the command is simply `hermod`.

```bash
hermod house create
```

It asks four things:

| It asks for | What that is | Keep it |
|---|---|---|
| a name for the house | anything, such as `home` | |
| your name | how the others will see you | |
| a passphrase, 12 characters or more | protects the key of the house. You type it when a computer or a person is added or removed | in your head or a password manager |
| a PIN, four digits or more | for everyday changes, such as giving somebody a permission | in your head |

Then it shows **24 words, once**. Write them on paper and keep the paper somewhere safe. If this computer is lost
or broken, these words are the only way to get the house back. Anybody who has them can do everything you can.

## Step 3: the computer that runs the message program

Pick the computer that is on most of the time. You need its address on your home network (on that computer,
`ip -4 addr` shows it; it looks like `10.0.0.2` or `192.168.0.20`).

```bash
hermod install north --carry 10.0.0.2
```

`north` is the name you use with `ssh`. Hermod looks at the computer, says what it will do, and waits for `yes`. Then
it asks for the passphrase of the house, because a new computer is joining.

If your network has two parts that do not reach each other in both directions (often a wired part and a Wi-Fi part),
give the address that every computer can reach. If this computer also runs [Tailscale](https://tailscale.com) and you
want machines outside your home (such as a laptop away from home, or a machine at another site) to reach the house
through it too, add `--tailscale` (or pass both addresses separated by a comma, home first):

```bash
hermod install north --carry 10.0.0.2 --tailscale
```

Hermod checks that Tailscale is running there, opens the firewall for both addresses, and lets machines at home and
outside reach the house seamlessly in both directions. Commands run on `north` afterwards (`hermod page`, `hermod
space`, `hermod rooms`, `hermod lend`) inherit both addresses unless you pass `--at` yourself, and each of them also
takes `--tailscale`.

## Step 4: the other computers

```bash
hermod install south                     # an ordinary computer
hermod install laptop --comes-and-goes   # a laptop that is often away: nobody is told when it is gone
hermod install south --me                # and you are known on it too, with the same PIN
```

Without `--me`, you can use the house only from the computer where you made it. With `--me`, `hermod` also works for
you when you sit at that other computer. You can add `--me` later by running the same command again.

Check what you have:

```bash
hermod status
```

```
desk (here)    here
north          here
south          here
```

## Step 5: a computer that lends its graphics card

```bash
hermod install tv --share 0
```

`0` is the first graphics card of that computer. Its card is now shown to the house as free or busy. Whoever sits at
that computer always comes first: when a program of theirs uses the card, it reads busy and nothing of the house's is
started on it.

### Lending an AI model as well

Hermod does not run AI models itself. It lends the models of a model server that is already on that computer. The
one it works with is [llama-swap](https://github.com/mostlygeek/llama-swap), which starts and stops
[llama.cpp](https://github.com/ggml-org/llama.cpp) for each model. Set that up first, and note its address (for
example `http://127.0.0.1:8080`). Then:

```bash
hermod install tv --share 0 --models http://127.0.0.1:8080 --runners llama-server
```

`--runners llama-server` tells Hermod that programs with that name on the card are the model server's. Without it,
Hermod would take the model server itself for somebody's own work and call the card busy.

What happens then:

- A model is loaded onto the card when somebody in the house asks for it, and taken off again after ten quiet minutes.
- When the person at that computer wants the card, the house's model is taken off it within seconds.
- A model that the people at that computer loaded themselves is never taken off by Hermod.

After an install, a card reads busy for about a minute. Hermod watches a card for a minute before it lends it.

## Step 6: phones

One machine serves a small web page for phones on your home network. Use one that is always on, and give the address
that phones on your Wi-Fi can reach:

```bash
hermod page north --at 10.0.0.2
hermod phone add          # shows a QR code; scan it with the phone's camera
```

The phone opens the page, makes a key of its own, and waits. Back at the computer you confirm with your passphrase or
PIN. From then on the phone is yours in the house.

The first time, the phone's browser warns that it does not know the page's certificate. That is expected: the house
made the certificate itself. The page explains how to make the phone trust it for good. If you use
[Tailscale](https://tailscale.com), `hermod page north --tailscale` gets a certificate that phones accept without a
warning.

There is also a small app for Android and one for iPhones, in `hermod-phone/android` and `hermod-phone/ios`. You build
them yourself; each folder has a README that says how. The app checks the house's certificate by itself and shows no
warning. When the page is served at both a home address and an outside address (such as Tailscale), the app learns
both automatically after pairing and switches between them on its own as you leave and return home.

To let in somebody who has only a phone:

```bash
hermod invite Kim
```

Their phone scans the code and shows them their own 24 words to write down.

With the app, `hermod invite Kim --confirm` does one thing more: the house itself says who Kim is, which a camera or
a microphone needs ([USAGE.md](USAGE.md#people)). It asks for the passphrase in place of your PIN. Kim scans that
picture in the Hermod app, not with the phone's camera app and not on a page in a browser.

## Optional parts

Each of these is switched on for one machine, and switched off again with the same command and `--not`.

| You want | Before installing, once | Then |
|---|---|---|
| backup copies of people's folders on a machine with a big disk | `./scripts/fetch-restic.sh linux-amd64`, then `hermod install` again on the machines that will make copies | `hermod space tank --in /mnt/pool --up-to 2T --at 10.0.0.9` |
| folders from a phone kept on that machine | `./scripts/fetch-syncthing.sh linux-amd64`, then `hermod install tank` again | `hermod space tank --in /mnt/pool --up-to 2T --at 10.0.0.9 --folders` |
| a walled-off space for somebody to run programs in ("a room") | nothing: Hermod installs Incus on that machine (Debian or Ubuntu) after telling you what it will add | `hermod rooms tank --up-to 3` |
| a machine that updates itself when the house asks | | `hermod upkeep tank` |
| a machine that lends its printer, a scanner, its speakers, its screen, what is on a USB stick, or a USB device (Linux; of these a Mac lends its speakers and its screen, [see below](#a-mac-and-windows)) | nothing: Hermod tells you what it will add from the machine's own package archive | `hermod lend tv screen --as bigscreen --at 10.0.0.7` |
| a machine at which people use the devices that others lend (Linux or a Mac) | nothing, as above; on a Mac, [Homebrew](https://brew.sh) | `hermod borrows desk` |
| a machine that lends somebody's camera or microphone (Linux or a Mac; a Mac needs [Hermod's helper](#the-camera-the-microphone-and-the-screen-of-a-mac) first) | confirm that person once: `hermod confirm Kim`. Kim scans the picture with the app, or types the letters at their own computer with `hermod code` | `hermod lend tank camera --as eye --whose Kim --at 10.0.0.9` |

The folder for `hermod space` must exist on that machine already, and only its administrator (root) may be able to
change it, or any folder above it: a folder that a group or other users may write to is refused, because one of them
could put a link there (a name that leads to another folder) and have what Hermod is given go somewhere else. Say the
folder by its real path, not through a link. `--at` is the address of that machine that the others reach.

**What lending a device puts on a machine.** A small helper beside the service, which the system starts as
administrator (root) when the service asks for one of a few fixed things: to start and end what plays or shows in the
session of whoever is logged in, or to hand a USB device over and take it back. A machine that lends only a printer
needs no helper. Hermod also opens the ports 22900 to 22915 in the machine's firewall. Through them the borrowing
machine reaches the device during a *loan*, which is the time for which somebody has it. That connection is locked, so
that only the two machines of that loan can open it. Where they are missing Hermod adds `socat` and `openssl`, and for
the sort of device `mpv` (screen), `pipewire-bin` (speakers), `cups-client` (printer), `sane-utils` (scanner) or the
`usbip` tools (USB). For what is on a USB stick it adds nothing more. `hermod lend <machine> --not --remove` takes the
helper, the ports, and what it added away again. (On a Mac some of this is different:
[Devices on a Mac](#devices-on-a-mac).)

**What lending a USB stick or a scanner does on a machine.** For each loan, the same helper opens the stick in a place
that no account of that machine can look into. It starts a small service that reads and writes the files, or scans the
page, for whoever borrowed it. That service has an account that exists only for that loan, and no network. It sees
nothing of the machine but its installed programs and that one stick or scanner. (The one for a scanner also sees which
USB devices are plugged in, by name.) As for a camera, Hermod tries whether this really holds on that machine, when you
set it up and again after each new kernel or version; where it does not, nothing is lent, and Hermod says why.

While a stick or a card reader is set up to be lent, the desktop of that machine does not show it: Hermod adds a small
rule for the system (udev) that says so, for that one device in that one port. Whoever is at that machine says
`hermod mine` to use it themselves. When you stop lending it, the desktop has it back at once. While somebody copies to
a card, a second rule stops the reader the moment that the card is exchanged for another, so that nothing is written to
the wrong one. That rule goes when the loan ends.

**What lending a camera or a microphone puts on a machine.** The same helper as for other devices. For each loan it
starts a small service that reads that one camera or microphone and nothing else: under an account that exists only
for that time, without network, without the other devices, and seeing nothing of the machine's running programs.
A second small service, as administrator (root), tells whoever is logged in at the machine that the camera is on,
looks every minute for anybody who has come since, and ends the loan if it can no longer look. When you set a
camera up, and again after each new kernel or version, Hermod tries whether such a service is really closed off on
that machine; where it is not, no camera is lent, and Hermod says why. Where they are missing it adds `ffmpeg` (for
a camera), `alsa-utils` (for a microphone) and `libnotify-bin` (for the notice).

[USAGE.md](USAGE.md) shows how each of these is used.

## A Mac, and Windows

`hermod install <name>` works the same way for a Mac and for a Windows computer. Fetch the Java for that kind of
computer first (the table in step 1). The [native program](#hermod-without-a-java) is only for Linux.

- **A Mac** can be a member of the house, lend its own chip, its speakers, its screen, a camera and a microphone, and
  use what other machines lend. It cannot run the message program or give rooms, and it does not lend a printer, a USB
  stick or a scanner in this version.
- **Windows** can do what a Linux machine does, with two exceptions. It neither lends devices (a printer, speakers, a
  screen and so on) nor uses those of others in this version. And it cannot give rooms. A room is a small, separate
  Linux system on a machine, for one person to run programs in, and the tool that makes rooms (Incus) runs only on
  Debian or Ubuntu Linux. Fetch the Windows parts first, on the computer you install from:
  `./scripts/fetch-nats-server.sh windows-amd64`, and if you want them `./scripts/fetch-restic.sh windows-amd64` and
  `./scripts/fetch-syncthing.sh windows-amd64`. For Windows on an ARM processor no Java can be fetched. Install a Java
  21 or later there yourself, or download one for it as a zip file and let Hermod bring that:
  `hermod install <name> --runtime <the zip file>`.

### Devices on a Mac

The commands are the same as for a Linux machine. Hermod says what it will do on that Mac, and asks before it does.

```bash
hermod borrows desk                                   # people at desk, a Mac, use what others lend
hermod lend tv speakers --as sound --at 10.0.0.7      # tv, a Mac, lends its speakers
hermod lend tv screen --as bigscreen --at 10.0.0.7    # and its screen
hermod lend tv camera --as eye --whose Kim --at 10.0.0.7   # and its camera, as Kim's own (see the next section first)
```

**What it needs comes from Homebrew,** the usual way to put free programs on a Mac: `socat` for everything here, `mpv`
for lending speakers and a screen, and `socat`, `mpv` and `ffmpeg` for using what others lend. Hermod does not install
Homebrew itself; if the Mac has none, <https://brew.sh> says how to get it. Things to know before you say yes:

- Homebrew belongs to one account of the Mac, and Hermod has it install as that account, never as administrator (root).
  That account must be one that may administer the Mac.
- These programs need others, some dozens in all. Homebrew is told to leave alone whatever else it has. Two things can
  change all the same: something that is there in an older version than one of these needs is made newer, and a name
  such as `python3` can lead to a newer program that came along. When it is done, Hermod says which did.
- You can lead such a name back. If Hermod says `bin/python3 (python@3.13, now python@3.15)`, type this at the Mac, in
  the account that Homebrew belongs to: `brew unlink python@3.13 && brew link --overwrite python@3.13`.
- Whoever can change what is in Homebrew's folder, which is that account and the other admins of the Mac, can change
  what Hermod runs there.

**What is put on a Mac that uses others' devices.** Beside those programs only a small folder, `/etc/hermod-devices`,
in which it is written that this was wanted. Nothing stays running as administrator for it.

**What is put on a Mac that lends.** That folder, and a small helper beside the service, which the system starts as
administrator when the service asks it. It starts what plays or shows in the session of whoever is logged in at the Mac,
or what sends from a camera or a microphone in the session of its owner, and ends it again.

**If the Mac's firewall is on** (System Settings, Network, Firewall), Hermod tells it to let in what comes to the
program `socat`. A Mac's firewall knows programs and not ports, so this holds for whatever `socat` is started for. If
the firewall is off, Hermod leaves it so. If you switch it on later, or Homebrew has brought a newer `socat`, say the
`hermod lend` command once more; until then Hermod says that the firewall is in the way. Where the firewall is set to
"Block all incoming connections", a Mac cannot lend anything, and Hermod says so. If somebody has told the firewall to
block `socat`, Hermod does not change that: it says so and lends nothing, until an admin of the Mac lets `socat` in or
takes it off that list.

**What was not tried yet on a real Mac:** all that is said here about the firewall when it is on; a Mac with a second
account, one that locks with a password, and a logout in the middle of a loan; a tone that somebody heard; ending what
is shown with the keys `q` and Escape; using a printer, a scanner, a camera, speakers or a screen of another machine
from a Mac (copying from and to a stick was tried); and lending the real camera through an installed Hermod (it was
tried by hand, as the end of the next section describes).

**Taking it away.** `hermod lend tv --not --remove`, or `hermod borrows desk --not --remove`, takes all of it away
again, **and with it the programs that Homebrew brought for Hermod**: `socat`, `mpv`, `ffmpeg` and what came with them,
as far as they were not there before. `hermod uninstall` does the same. If you have come to use one of them yourself,
`ffmpeg` for example, install it again afterwards with `brew install ffmpeg`. A program that something else needs, which
you have installed since, stays, and Hermod names it. What Homebrew made newer stays newer, and a name that leads to a
newer program is not led back by itself.

### The camera, the microphone and the screen of a Mac

macOS gives the camera, the microphone and what is on the screen only to a program that the person at the Mac has
allowed, by a click. For that Hermod has a small program of its own, **Hermod's helper**, which macOS lists as "Hermod".
(It is not the small helper beside the service that the section above speaks of. That one runs as administrator; this
one never does.) You need it on a Mac

- that lends its camera or its microphone, and
- from which somebody sends their own screen or what plays there (`hermod show --this-screen`,
  `hermod play --what-plays-here`).

It does nothing else, it reads nothing that a borrower sends, and it has no code for a network. Without it, everything
else works on a Mac, and Hermod says that it is missing where it is needed.

**Building it.** Only a Mac can build it, with Apple's free command line tools (`xcode-select --install`, typed at that
Mac, brings them; a Mac without them says so, and nothing is made). One Mac builds it for all the Macs of your house,
from macOS 13 on. Type this on the Linux computer on which you have Hermod's source, with the name by which you reach
the Mac over SSH:

```bash
./scripts/build-mac-helper.sh south
hermod install south                    # takes the helper along from now on, to this Mac and to any other
```

**Allowing it.** After `hermod lend south camera …` macOS asks on the screen of that Mac: "Hermod" would like to access
the camera. Click **Allow**. Hermod waits three minutes for that and says how it came out. If nobody was there, the
person whose camera it is types this at the Mac later, in their own account:

```bash
sh /opt/hermod/from-mac.sh allow camera        # or microphone, or screen
sh /opt/hermod/from-mac.sh allowed             # what is allowed now
```

For the screen, macOS opens its settings instead: switch **Hermod** on under Privacy & Security, Screen & System Audio
Recording. Once somebody has said no, macOS does not ask again: switch Hermod on in System Settings, Privacy & Security,
under Camera or Microphone. Each account of the Mac allows it for itself. Hermod cannot click for you and changes
nothing in these lists.

**A newer helper has to be allowed again.** macOS knows the helper by what is in it. When a newer Hermod brings another
one, the install says so. An install that goes back to the older Hermod, because the newer one did not start, leaves the
older helper in place too, and that one is still allowed. If the switch is on and Hermod is refused all the same, take
Hermod off the list with the minus sign and allow it anew.

**To take a permission back,** switch Hermod off in those same lists, or take it off them with the minus sign. Removing
Hermod does not do that for you, and neither does the end of a trial by hand: macOS keeps what you allowed.

**For your own Macs only.** The helper is signed for no account at Apple, which is enough on Macs that you install
yourself. To give it to other people for their Macs, without macOS warning them, takes an Apple developer account.

**If a loan ends by itself after two seconds,** the notice that tells the person at the Mac could not be shown, because
some program keeps a window over the whole screen. Programs that dim the screen do that, and some that arrange windows,
also when nothing of it is seen. Hermod does not lend a camera while anything lies over the notice. Close that program,
or have it leave the screen alone. A screen saver hides the notice too. Only behind a locked screen a loan goes on all
the same.

#### Trying it by hand

This shows whether a Mac is ready, without installing Hermod and without an administrator. Copy
`~/.cache/hermod/mac-helper.tar.gz` to the Mac and unpack it; there is one folder in it, `hermod-mac`. At the Mac, in a
window of its Terminal, in that folder:

```bash
sh from-mac.sh try camera             # for 5 seconds, with the notice on the screen; also: microphone, screen, sound
sh from-mac.sh try microphone 20      # for 20 seconds; 300 at most
```

A trial asks for the click where that is still needed, counts what comes, and says for example `ready: 118 pictures`.
What came is thrown away and goes nowhere. Then it ends, and nothing of Hermod uses the camera any more. A click on the
notice ends it sooner. On a Mac where Hermod is installed the same is typed as `sh /opt/hermod/from-mac.sh try …`.

To look at the picture as well, have another computer listen, here a Linux computer with the address 10.0.0.2:

```bash
nc -l 5000 > seen.ts                               # some versions want: nc -l -p 5000
```

and say its address and that port at the Mac:

```bash
sh from-mac.sh try camera 10.0.0.2 5000            # for 20 seconds
```

What arrives can be played with `mpv seen.ts`, and sound with `ffplay -f s16le -ar 48000 -ch_layout stereo seen.ts`.
This connection is not protected, unlike a loan: anybody on the way can see it.

## Hermod without a Java

Hermod usually comes as a program that needs a Java to run, and brings that along. It can also come as one single
file that a Linux computer runs directly. That is called the **native program**. It does the same as the usual one, with
the same commands, and works in the same house beside it.

**Is it worth it?** On a small computer, or one that is short of memory, perhaps: it takes about half the space on the
disk and less memory, and commands answer at once. How much less memory: about 50 MB less just after it was started, and
between 7 and 40 MB less on computers that had been in use for a while. On an ordinary computer you will notice little
of that, and the usual one has been in use for longer.

**What it needs:** Linux on an Intel or AMD processor (64 bits), and a system from about 2022 or later: Ubuntu 22.04,
Debian 12, Fedora 35, or newer. (Exactly: the GNU C library, version 2.34 or later. `ldd --version` shows it.) A
computer that cannot run it is refused before anything is changed on it, and Hermod says why. For a Mac, for Windows and
for Linux on an ARM processor there is no native program in this version. There Hermod runs on Java, as in step 1.

### First, get the native program

Do this on the computer that you install from, in the folder of the repository. There are two ways, and you need one of
them.

**Build it yourself.** This takes a few minutes and about 3 GB of memory, and needs an Intel or AMD processor:

```bash
sudo apt install gcc zlib1g-dev     # what it is built with, on Ubuntu or Debian
./scripts/build-native.sh
```

The script fetches GraalVM, the tool that makes such programs, from its makers (320 MB, the first time only) and checks
that the file is the expected one. It installs nothing into your system. GraalVM stays in `~/.cache/hermod/` for the
next time, and you may delete it: `rm ~/.cache/hermod/graalvm-*`.

**Or take the one that was published with this version:**

```bash
./scripts/fetch-native.sh
```

It takes the file from Hermod's page for this version on GitHub, and beside it a checksum: a long number that is worked
out from the file and changes when anything in the file does. The script compares the two. **That proves** that the file
arrived whole, and is the one that lies there. **It does not prove** who made it: the number comes from the same page,
so somebody who could change one could change the other. If you do not want to rely on that page, build it yourself. A
version that is not released yet has no such file.

### Then install with one word more

```bash
hermod-node/build/install/hermod-node/bin/hermod install --here --native   # this computer
hermod-node/build/install/hermod-node/bin/hermod install north --native    # another one
```

All the other words that an install takes go with it as usual, such as `--carry` or `--share`.

- **A computer that has Hermod already is changed over** by the same command. It keeps its place in the house, its keys
  and its settings, and the Java that Hermod had there is taken away.
- **It keeps that kind** when you install a newer version, without the word.
- **Back to the usual one:** the same command with `--java` in the place of `--native`.
- `hermod status` says at the end which of the two this computer runs, and `hermod look north` says it of another one.
- **Installing from a computer that has the native program:** it can put itself on others
  (`hermod install tv --native`). It cannot give the usual kind to another computer, because it has none: not to a Mac,
  not to Windows, and not to a Linux computer either. For those, use the command in the folder where you built Hermod,
  `hermod-node/build/install/hermod-node/bin/hermod`, as above.
- **It has to go with the Hermod that installs it.** When you fetched newer source or changed something, run one of the
  two scripts again. Hermod notices if you forgot, and says so.
- **Its security fixes come only with a newer Hermod**, like those of the Java that Hermod brings.

### Without building anything

The file from the release has everything in it that a Linux computer needs. So somebody who wants only the native
program needs no Java development kit and no repository. Take the file and its checksum from Hermod's page for the
version on GitHub, and then, in the folder where they are:

```bash
sha256sum --check hermod-0.5.0-linux-amd64.tar.gz.sha256
tar -xzf hermod-0.5.0-linux-amd64.tar.gz
hermod-0.5.0-linux-amd64/bin/hermod install --here --native
```

(With another version, its number stands in the place of `0.5.0`.) One computer of the house has to run the message
program, which is not in that file: `./scripts/fetch-nats-server.sh amd64`, in the repository, fetches it, and needs no
Java.

## A newer version

### With signed upgrades (`hermod upgrade`)

Once a release is published with a signed release manifest, you can check and upgrade the whole house from your own
computer in one command:

```bash
hermod upgrade --check              # verifies the signed manifest, compares versions, shows rollout order
hermod upgrade                      # upgrades carriers first, then the remaining reachable machines
hermod upgrade north tv             # upgrade specific machines only
hermod upgrade --force              # also upgrade machines whose offers are currently busy, or downgrade
```

`hermod upgrade` fetches the signed manifest and release artifact once into `~/.cache/hermod/upgrades/`, checks the
Ed25519 signature and SHA-256 before touching any machine, skips away or busy machines unless you pass `--force`, and
always upgrades **carriers first** before the remaining machines. Each machine still uses the atomic swap and rollback
path below and asks before changing anything.

Interactive administrator commands (such as `hermod status`) also check a signed release notice at most once every 24
hours so you do not miss routine updates or security fixes. **The `hermod` service itself never contacts the internet.**
To switch notice checks off on a machine or in an offline environment:

```bash
hermod config set notices off       # turn off signed notice checks in this admin CLI
HERMOD_OFFLINE=1 hermod status      # disable all release-metadata network access for one command or shell
```

If you run offline (`HERMOD_OFFLINE=1`), subscribe to the repository's GitHub Security Advisories and Releases Atom
feed (`https://github.com/Wyrdsekai/hermod/releases.atom`) to hear about security patches.

### From source

Fetch the new source, build it, and run the same install commands again:

```bash
git pull
./scripts/fetch-java.sh linux-amd64    # and once for each other kind of computer you have, as in step 1
./gradlew installDist
hermod-node/build/install/hermod-node/bin/hermod install --here
hermod install north --carry 10.0.0.2
hermod install tv --share 0
```

If one of them has [the native program](#hermod-without-a-java), get the new one of that too, before you install:
`./scripts/build-native.sh` or `./scripts/fetch-native.sh`.

Each machine keeps its place in the house, its settings and what it lends. The Java that Hermod brought before is
replaced by the one you fetched. This is also the only way in which that Java gets its security fixes, so do it when a
newer Hermod is out.

**For large chat requests, update the computers that carry messages first.** Their message servers now allow one
message of 8 MiB; the local program address takes chats of 4 MiB. An older carrier still has the smaller limit, and a
new program says so at once instead of waiting for an answer that cannot arrive. After every carrier is updated,
update the other computers. Small requests work throughout a mixed update.

**The older Hermod is kept until the newer one answers.** The newer one is first tried on the machine's settings, keys
and list, while the older one still runs. Then the older one is stopped and the newer one started. If that does not
answer within a minute, the older one is put back and started, and the message says so. A newer one can answer and still
not do all of its work, for example when its message server does not start: then it stays, and the message names what
does not work yet.

**If an install was interrupted** (the connection was lost, or you closed the window), wait two minutes: the machine
finishes it by itself, or goes back to the older Hermod by itself. Then run the same install once more. Before it asks
whether to go on, it says how the one before ended. The same is meant to help after a power cut in the middle, when
Hermod may not run on that machine until you do it; that was not tried on a real machine.

**From version 0.3.0** nothing else has to be done. The line with `fetch-java.sh` is new since then: Hermod now brings
its own Java along. Without it, Hermod goes on using the machine's Java, but on a Mac no longer one that came with
Homebrew.

## Taking it off again

```bash
hermod uninstall tv          # from your computer: tv leaves the house, and everything is removed from it
```

Do the other machines first and your own computer last. The computer that holds the key of the house refuses a plain
uninstall, so that the house is not lost by accident. When you have your 24 words on paper and really mean it:

```bash
sudo /bin/sh /opt/hermod/uninstall.sh --with-the-house-key
```

Backup copies that people kept on a machine are left where they are, and Hermod tells you where.

From a Mac that lent or used devices, the programs that Homebrew brought for Hermod are removed too
([Devices on a Mac](#devices-on-a-mac) says which, and what stays).

## If something goes wrong

| What you see | What it means, and what to do |
|---|---|
| `sudo asks for a password there, and this cannot type it` | On that computer, `sudo` must work without a password for the account that SSH reaches. |
| `it needs Java 21 or later, and hermod can bring its own` | The Java for that kind of computer was not fetched yet. Run the command that the message names, on the computer you install from and in the folder of the repository, and then the install again. |
| `the Java that came along does not run on this machine` | The Java is for another kind of computer, or that computer's system cannot run it: a Raspberry Pi can have a 64-bit processor and a 32-bit system, for example. Nothing was changed there. If you named a file with `--runtime`, fetch the right one with the command that the message names. If you had fetched it already, install a Java 21 or later on that computer in its own way, and add `--runtime none` to the install. |
| `the Java that came along lacks a part that this hermod uses` | The Java was fetched for an older Hermod. Run the command that the message names, and then the install again. |
| `the new hermod cannot read what this machine keeps, so nothing was changed` | The newer Hermod was tried on that computer's settings, keys and house list, and could not read one of them. The Hermod that was there goes on. The rest of the message says which part it is. If it says `this hermod does not know the kind` or `lacks a part`, the newer Hermod has a fault: please report it, and if it was the native program, install with `--java`. If it says `it cannot be read`, that file on the computer is broken, and the Hermod that runs there would not start again either. |
| `the new hermod does not start on this machine. The one that was here before is back in its place, and runs again` | The lines above the message say why it did not start. Nothing is lost, and the older Hermod does its work. |
| `... could not be put back in its place` | Something on that computer holds one of the files. On Windows it can be a window that stands in Hermod's folder: close it. The older Hermod is whole, beside its place. Run the same install once more. |
| `the connection to ... was lost` | The network went away in the middle, or the command here was ended. The machine goes on by itself. Wait a minute or two, and run the same install again: it first says how the one before ended, and changes nothing before you say yes. |
| `could not be copied to ..., and nothing was changed there` | The connection was lost, or the disk there is full, before anything began. Run the install again. |
| `the hermod that it put there does not answer`, or `the hermod there did not answer to ...` | The Hermod on that machine hangs or is very slow. An install does not wait for it: each question has a time after which it goes on, or puts the older one back. |
| `what hermod is to run on did not answer in time` | The Java for that computer started and did not come back. Nothing was changed there. Run the install again; if it says so once more, restart that computer. |
| `another install of this machine is going on` | Somebody else is installing there, or you are, in another window. Wait for that one. |
| `it answers, and this does not work yet: ...` | The newer Hermod runs. What the message names did not start. The log that it names says why. |
| `the native program on this computer was not made from the same source as this hermod` | You have an older native program than the Hermod that you install with, or another one. Run one of the two commands that the message names, and then the install again. |
| `the native program ... is not on this computer yet` | You asked for `--native`, and the file is not there. Run one of the two commands that the message names, in the folder of the repository, and then the install again. |
| `the native program is only for Linux on an x86-64 processor`, or `its C library is ...` | That computer cannot run the native program. Nothing was changed there. Leave `--native` out. |
| `this hermod is the native program, and has none to give that runs on Java` | You are at a computer with the native program, and the other one is to get the usual kind. Run the same command with `hermod-node/build/install/hermod-node/bin/hermod` in the place of `hermod`, in the folder where you built Hermod; or add `--native`, if the other computer can run it. |
| `the certificate of the model server is not believed` | You lend models from a server at an `https` address, and the certificate with which it shows who it is does not do. The rest of the message says why. If it is `no authority that the machine trusts has given it out`, see "A model server with a certificate of your own" below. |
| `No machine carries messages for the house yet` | No computer runs the message program. Do step 3. |
| `No message server answers, so the others cannot be heard now` | The computer with the message program is off or cannot be reached. Everything comes back by itself when it is on again. |
| a machine shows `away` | It is switched off, asleep, or off the network. |
| a card shows `busy` right after an install | Normal for the first minute. |
| `The house does not know you on this machine` | You are at a computer that was installed without `--me`. Run the install for it again with `--me`, from the computer where you made the house. On a Windows computer that you reach over SSH you always see this: there you count as its administrator, not as a person of the house. |
| `the house is using '...' now` | The machine that has that model is busy with its own people, or somebody said "mine". Try again later, or ask another model. |
| the phone's browser shows a certificate warning | Expected the first time. See step 6. |

`hermod help` lists every command.

### A model server with a certificate of your own

This is only for a house that has a certificate authority of its own: a key with which you sign the certificates of your
servers yourself. Hermod believes the authorities that Java knows and, on Linux, those that you added to the computer.
On Debian or Ubuntu that is done like this, with your authority's certificate in the file `the-house.crt`:

```bash
sudo cp the-house.crt /usr/local/share/ca-certificates/
sudo update-ca-certificates
```

**On a Mac and on Windows, Hermod believes only the authorities that Java knows**, not those that you added to the
system. Two things help there:

- If the model server runs on that same computer, give Hermod its `http://127.0.0.1:...` address. Nothing then leaves
  the computer on the way, and no certificate is needed.
- Or add your authority to the Java that Hermod brought. On a Mac:

  ```bash
  sudo /opt/hermod/runtime/bin/keytool -importcert -cacerts -storepass changeit -alias the-house -file the-house.crt
  ```

  On Windows, in a PowerShell window that was opened as administrator:

  ```powershell
  & "$env:ProgramFiles\hermod\runtime\bin\keytool.exe" -importcert -cacerts -storepass changeit -alias the-house -file the-house.crt
  ```

  Then restart the computer. Do it again after each install that brings a Java, because that one is new.
