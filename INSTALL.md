# Installing Hermod

This puts Hermod on the computers of your household, one after another. You sit at one computer for all of it. Plan
about half an hour for the first three computers.

If a word here is new to you, the table "Words used here" in [README.md](README.md) explains it.

## What you need

- **Two or more computers** on the same home network. Linux (with systemd), macOS or Windows.
- **Java 21 or later** on each of them. `java -version` shows which one is there.
- **One computer that is switched on most of the time**, running Linux or Windows. It will run the message program
  through which the others talk. A Mac cannot do this part.
- **A way from your computer into the others**: you can type `ssh north` and get in without being asked for a
  password, and on that computer `sudo` works without a password too. Hermod installs over this way in, and it cannot
  type passwords for you. (On Windows: the account that SSH reaches is an administrator.)
- **The computer you sit at runs Linux**, and has this repository, `git` and `curl`. The other computers are
  installed from it. A Mac or a Windows computer can be in the house, but the installing is not done from one.

You do not need to open anything to the internet, and you need no account anywhere.

## What Hermod puts on a computer

| What | Where (on Linux) |
|---|---|
| the program | `/opt/hermod` |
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
./gradlew installDist                   # builds Hermod; takes a minute or two the first time
```

The script fetches NATS, the message program, from its makers and checks that the file is the expected one.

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
give the address that every computer can reach.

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
warning.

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
| a machine that lends its printer, its speakers, its screen, or a USB device (Linux) | nothing: Hermod tells you what it will add from the machine's own package archive | `hermod lend tv screen --as bigscreen --at 10.0.0.7` |
| a machine at which people use the devices that others lend (Linux) | nothing, as above | `hermod borrows desk` |
| a machine that lends somebody's camera or microphone (Linux) | confirm that person once: `hermod confirm Kim`. Kim scans the picture with the app, or types the letters at their own computer with `hermod code` | `hermod lend tank camera --as eye --whose Kim --at 10.0.0.9` |

The folder for `hermod space` must exist on that machine already, and only its administrator (root) may be able to
change it, or any folder above it: a folder that a group or other users may write to is refused, because one of them
could put a link there (a name that leads to another folder) and have what Hermod is given go somewhere else. Say the
folder by its real path, not through a link. `--at` is the address of that machine that the others reach.

**What lending a device puts on a machine.** A small helper beside the service, which the system starts as
administrator (root) when the service asks for one of a few fixed things: to start and end what plays or shows in the
session of whoever is logged in, or to hand a USB device over and take it back. A machine that lends only a printer
needs no helper. Hermod also opens the ports 22900 to 22915 in the machine's firewall. Through them the borrowing
machine reaches the device, in a connection that is locked so that only the two machines of that loan can open it.
Where they are missing it adds `socat` and `openssl`, and for the sort of device `mpv` (screen), `pipewire-bin`
(speakers), `cups-client` (printer) or the `usbip` tools (USB). `hermod lend <machine> --not --remove` takes the
helper, the ports, and what it added away again.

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

`hermod install <name>` works the same way for a Mac and for a Windows computer.

- **A Mac** can be a member of the house and lend its own chip. It cannot run the message program or give rooms.
- **Devices** (a printer, speakers, a screen, USB, a camera, a microphone) are lent and borrowed between Linux
  machines only, in this version.
- **Windows** can do what a Linux machine does, with one exception: it cannot give rooms. A room is a small, separate
  Linux system on a machine, for one person to run programs in, and the tool that makes rooms (Incus) runs only on
  Debian or Ubuntu Linux. Fetch the Windows parts first, on the computer
  you install from: `./scripts/fetch-nats-server.sh windows-amd64`, and if you want them
  `./scripts/fetch-restic.sh windows-amd64` and `./scripts/fetch-syncthing.sh windows-amd64`. If the Windows computer
  has no Java, `hermod install <name> --runtime <a Java zip file>` brings one along.

## A newer version

Fetch the new source, build it, and run the same install commands again:

```bash
git pull
./gradlew installDist
hermod-node/build/install/hermod-node/bin/hermod install --here
hermod install north --carry 10.0.0.2
hermod install tv --share 0
```

Each machine keeps its place in the house, its settings and what it lends.

## Taking it off again

```bash
hermod uninstall tv          # from your computer: tv leaves the house, and everything is removed from it
```

Do the other machines first and your own computer last. The computer that holds the key of the house refuses a plain
uninstall, so that the house is not lost by accident. When you have your 24 words on paper and really mean it:

```bash
sudo sh /opt/hermod/uninstall.sh --with-the-house-key
```

Backup copies that people kept on a machine are left where they are, and Hermod tells you where.

## If something goes wrong

| What you see | What it means, and what to do |
|---|---|
| `sudo asks for a password there, and this cannot type it` | On that computer, `sudo` must work without a password for the account that SSH reaches. |
| `No machine carries messages for the house yet` | No computer runs the message program. Do step 3. |
| `No message server answers, so the others cannot be heard now` | The computer with the message program is off or cannot be reached. Everything comes back by itself when it is on again. |
| a machine shows `away` | It is switched off, asleep, or off the network. |
| a card shows `busy` right after an install | Normal for the first minute. |
| `The house does not know you on this machine` | You are at a computer that was installed without `--me`. Run the install for it again with `--me`, from the computer where you made the house. On a Windows computer that you reach over SSH you always see this: there you count as its administrator, not as a person of the house. |
| `the house is using '...' now` | The machine that has that model is busy with its own people, or somebody said "mine". Try again later, or ask another model. |
| the phone's browser shows a certificate warning | Expected the first time. See step 6. |

`hermod help` lists every command.
