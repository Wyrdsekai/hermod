# Using Hermod

How to do the everyday things, once Hermod is installed ([INSTALL.md](INSTALL.md)). All commands are typed at a
computer of the house. Most of them can also be done from the page on a phone.

The examples use made-up names: the computers `desk`, `north`, `tv` and `tank`, the people Kim and Lee, and a
program called `library`. `hermod help` lists every command with its options.

## Contents

- [See what is there](#see-what-is-there)
- [Ask an AI model](#ask-an-ai-model)
- [Keep a graphics card for yourself](#keep-a-graphics-card-for-yourself)
- [People](#people)
- [Who may do what](#who-may-do-what)
- [Phones](#phones)
- [Backup copies](#backup-copies)
- [Folders from a phone](#folders-from-a-phone)
- [A space of your own on a machine (a room)](#a-space-of-your-own-on-a-machine-a-room)
- [A printer, a screen, speakers, a USB device](#a-printer-a-screen-speakers-a-usb-device)
- [A USB stick or a scanner](#a-usb-stick-or-a-scanner)
- [A camera or a microphone](#a-camera-or-a-microphone)
- [Using the house away from home, and guests](#using-the-house-away-from-home-and-guests)
- [Programs and AI agents](#programs-and-ai-agents)
- [Who used how much](#who-used-how-much)
- [Keeping machines up to date](#keeping-machines-up-to-date)
- [When something is lost](#when-something-is-lost)
- [Your three secrets](#your-three-secrets)

## See what is there

```bash
hermod status        # every machine, and what it lends
hermod look tv       # one machine: load, memory, disk, graphics card, screen
hermod models        # the AI models you may use right now
```

`hermod status` looks like this:

```
desk (here)                   here
north                         here
tv           RTX 4090 24 GB   free
             small-model      free
```

Below that it says whether Hermod runs on Java on your own computer, or as a native program
([INSTALL.md](INSTALL.md#hermod-without-a-java)). `hermod look tv` says it of another one.

What the words in the last column mean:

| Word | Meaning |
|---|---|
| `here` | The machine is on and in the house. |
| `free` | Nobody uses it. You can. |
| `busy` | Somebody at that machine uses it, or said that it is theirs for now. |
| `lent` | It is doing work for somebody in the house right now. |
| `coming back` | The person at that machine wants it back. Work of the house on it is being wound down. |
| `away` | The machine is off or off the network. |
| `asleep` | The machine sleeps. `hermod wake <machine>` has another machine wake it. |

## Ask an AI model

```bash
hermod ask "What is the capital of Portugal?"
hermod ask "Summarise this in one line: ..." --model small-model
```

Hermod finds a machine that lends such a model and is free, and brings back the answer. If the model is not on the
graphics card yet, the first answer takes longer, because the model has to be loaded.

If every machine says no, you are told why: the card is busy, you were not given that model, or your limit for the day
is used up. A program can send a chat request of up to 4 MiB through its local address, so a long coding context or
several pictures can travel in one request. Pictures and other media must be inside the request as data, not addresses
for the model server to fetch. Two such large chats run on one machine at once, and one program has one at a time;
smaller chats are not held to those two places. [PROGRAMS.md](PROGRAMS.md#the-address) gives the exact limits.

## Keep a graphics card for yourself

Whoever sits at a computer comes first, with or without saying anything. When you start a game or your own program on
the card, Hermod sees it within a few seconds, marks the card `busy`, and takes the house's model off it.

You can also say it outright, for example before you start:

```bash
hermod mine tv --for 2h      # tv's card is yours for two hours; nothing new from others starts on it
hermod release tv            # give it back early
```

Work of others that is already running gets a short time to finish and is then stopped.

## People

**Somebody who has an account on a computer of the house** asks to be let in, at that computer:

```bash
hermod hello Kim             # Kim types this, and chooses a PIN
```

and you let them in:

```bash
hermod let-in Kim --group household      # you confirm with your PIN
```

**Somebody who has only a phone** is invited ([Phones](#phones) must be set up):

```bash
hermod invite Kim --group household      # shows a QR code for Kim's phone
```

Looking, grouping and removing:

```bash
hermod people                # who is in the house, with their digits, and in which groups
hermod group add friends Lee
hermod group remove friends Lee
hermod rename Lee "Lee B."   # the same person, called otherwise from now on
hermod put-out Lee           # Lee is out of the house, and can be let in again later
```

**One person for each name.** A name is how you say whom you mean, so nobody is given a name that somebody in the
house already has, or one that only looks the same. A second Kim is "Kim B.". What you give to a person is signed
together with the name you read, and the machine that lends checks that name against its own list: if that person
is called something else there, it opens nothing.

**Digits.** Every person also has sixteen digits, a short form of their key, which nobody else can have.
`hermod people` shows them. They are for saying whom you mean where a name is not enough, and are written with
`id:` in front, as in `id:3fa92c01`. Nobody ever has to compare them.

**Confirming somebody.** Whoever lets a person in says what that person is called. For most things that is enough.
For a camera or a microphone it is not: the house itself has to say who the person is, once, with its passphrase.
You type one of these at the computer that has the key of the house, which is the one on which you made the house:

```bash
hermod confirm Kim               # Kim is in the house already
hermod invite Kim --confirm      # Kim is new, and joins with the app
hermod let-in Kim --confirm      # Kim typed 'hermod hello' at this same computer
```

What Kim does then depends on where Kim's key is:

| Kim's key is | what Kim does |
|---|---|
| in the Hermod app, on the phone that Kim joined with | scans the picture on your screen with the app |
| in an account on a computer of Kim's own | types `hermod code` there, then the letters on your screen, then their own PIN |
| in an account on the computer where you sit | types there which account is theirs, and the PIN for it |

After that the computer asks you for the passphrase. Nobody compares anything: the computers find out by
themselves whether the answer came from Kim's own key. If somebody else's key answers, your computer says whose it
is and signs nothing.

- **The picture and the letters are for Kim alone.** Show them or say them to Kim, and send them to nobody:
  whoever answers first is taken for Kim.
- **The picture is scanned in the Hermod app**, not with the phone's camera app. A page in a browser that offers to
  read it is not the app.
- **Wait for Kim's own phone or computer to say "Confirmed by the house".** Until it has, look whether it is
  online, and give Kim no camera or microphone. If it says that the house has confirmed another as Kim, the last
  line on your screen says how to take that one back.
- **It is done once.** `hermod renew` keeps it going, together with everything else of the house that lasts a year.

Who cannot be confirmed: somebody who has only the page in a phone's browser, because no installed program holds
their key. They need the app ([INSTALL.md](INSTALL.md), step 6) and a new invitation. The same goes for somebody who
came back with their 24 words before the house had confirmed them. So confirm people early.

Somebody whom the house itself had put out answers in the same way when you let them in again: `hermod let-in Kim`.

After this, nobody but the holder of the passphrase can change what Kim is called.

A new house has three groups:

| Group | What its members may do |
|---|---|
| `owners` | use everything of the house |
| `admins` | give others the use of things |
| `household` | use every AI model, up to 200,000 tokens a day each |

You, who made the house, are in `owners` and `admins`. Say which group somebody joins when you let them in or invite
them, as above. Somebody who is in no group and was given nothing may use nothing: the answer is no until you allow
something.

## Who may do what

A permission says: **who** may use **what**, and optionally how much, at which hours and until when.

```bash
hermod allow Kim models                                # Kim may use every AI model
hermod allow Kim models --tokens 100000                # ... up to 100,000 tokens a day
hermod allow friends tv/cards --when "sat 18:00-23:00" # the group friends may use tv's card on Saturday evenings
hermod allow Lee tank --for 3d                         # Lee may use everything that tank lends, for three days
hermod allow everyone models                           # everybody in the house
```

What you can name after the person or group:

| You write | It means |
|---|---|
| `models` | every AI model in the house |
| `cards` | every graphics card in the house |
| `tv` | everything that the machine `tv` lends |
| `tv/cards`, `tank/storage`, `tank/rooms` | one kind of thing on one machine |
| `tv/bigscreen` | one device of that machine, by the name it is lent under ([below](#a-printer-a-screen-speakers-a-usb-device)). A device is only ever given by its name: `tv` and `everything` do not include it. |
| `north/stick --write` | what is on a USB stick that north lends, to copy files to it as well. Without `--write` it is for reading only ([below](#a-usb-stick-or-a-scanner)) |
| `tank/eye` | your own camera or microphone on that machine, which only you can give ([below](#a-camera-or-a-microphone)) |
| `tank/hand` | looking at that machine, saying "mine" there, and waking another machine from it |
| `tank/upkeep` | asking that machine to update itself or restart ([below](#keeping-machines-up-to-date)) |
| `everything` | everything the house has |

Looking at permissions and taking them back:

```bash
hermod can                   # what you may do, and why
hermod can Kim               # the same for Kim
hermod who tv                # who may use what tv lends
hermod stop 3f9a12bc         # take one back; the digits stand in front of it in the lists above
hermod renew                 # a year more for permissions that end soon
```

Permissions only allow. If two of them apply to you, you get what both give. What no permission allows is refused,
and the refusal says why. A permission can be taken back by whoever gave it or by whoever owns the thing.

## Phones

Set up once ([INSTALL.md](INSTALL.md), step 6): one machine serves the page, and each phone is added with a QR code.

```bash
hermod phone add             # another phone of your own
hermod phones                # your phones, by name
hermod phone remove blue     # that phone is yours no more
hermod phone remove blue --lost   # ... and it was lost or stolen: its key never counts again
```

On the page, or in the app, you can:

- see what is free,
- ask a model,
- say "mine" for a machine and give it back,
- give others the use of things and take that back,
- give one of your own cameras or microphones to somebody, and answer when somebody asks for it,
- invite somebody who has only a phone,
- approve or decline what your programs propose.

In the app only: scan the picture by which the house confirms who you are ([People](#people)).

Each phone makes a key of its own that cannot be copied out of the phone. What you approve on the phone is signed
with that key.

## Backup copies

A machine with a large disk can keep copies of your folders. Only you can read them: they are locked on your computer
before they leave it, with a key that comes from your 24 words. The machine that stores them sees how much there is,
not what.

Once, for the machine with the disk (see [INSTALL.md](INSTALL.md), "Optional parts"):

```bash
hermod space tank --in /mnt/pool --up-to 2T --at 10.0.0.9    # tank lends up to 2 TB in that folder
hermod allow Kim tank/storage --up-to 100G                   # Kim may keep up to 100 GB there
```

Then each person, on their own computer:

```bash
hermod keep ~/photos         # a copy now, and one every day from now on
hermod keep                  # how it is going
hermod keep --stop ~/photos  # stop keeping that folder
hermod back                  # which copies there are
hermod back ~/photos --to ~/restored            # get the newest copy back, into another folder
hermod back ~/photos --of 2026-12-01            # as it was on that day, placed beside what is there
```

After the first copy, and regularly after that, some files are fetched back and compared with yours, so that you know
the copies can really be read. The daily copy is made while you are logged in.

With `sudo`, the copies are of the machine itself, such as its settings: `sudo hermod keep /etc` (on a Mac,
`sudo /opt/hermod/bin/hermod keep /etc`). They are kept with yours on the machine that lends the space, but locked with
a key of the machine's own, which Hermod makes the first time and keeps in `/root/.config/hermod/keep.key`, where only
the administrator can read it. Keep a copy of that file somewhere else: if the machine is lost, its copies cannot be
read without it. To get them back on another machine, put the file there first.

```bash
hermod kept tank             # who keeps how much on tank
```

## Folders from a phone

The pictures or documents of a phone can be kept on that machine as well, and be the same on your other devices. The
phone needs a Syncthing app: Syncthing-Fork on Android, Synctrain on an iPhone. The machine must lend space with
`--folders` ([INSTALL.md](INSTALL.md), "Optional parts").

```bash
hermod folders               # says how to begin, and shows what is there
hermod folders --device <the id that the app shows for the phone>
```

In the app you share the folder with that machine and set a password for it. The machine then stores what it cannot
read. This is not a backup: what you delete on the phone is deleted there too.

To give one folder to somebody else in the house:

```bash
hermod folders --share Papers --with Lee --for 30d
```

Then tell Lee the folder's id and its password. Whoever has the password can read and change the folder.

## A space of your own on a machine (a room)

A room is a closed-off place on a machine in which one person runs their own programs. It has its own share of
processors, memory and disk. It can reach the internet, but not the machine it is on, not your home network, and not
other rooms.

Whoever runs the machine switches rooms on and says who may have one:

```bash
hermod rooms tank --up-to 3 --card       # tank gives up to three rooms, with its graphics card
hermod allow Lee tank/rooms --for 3d     # Lee may have one for three days
```

Lee then opens theirs and connects to it with SSH:

```bash
hermod room --open           # says how to come in, and with which SSH key
hermod room                  # where it is, and whether it runs
hermod room --close          # stop it; what is in it stays
hermod room --drop           # remove it, with everything in it
```

When the permission ends, the room is stopped at once and removed two weeks later.

## A printer, a screen, speakers, a USB device

A machine can lend what is attached to it: a printer, its speakers, its screen, or something that is plugged into
one of its USB ports. You print on the printer in the study from your laptop, play a film on the screen in the living
room, or use a card reader that is plugged in somewhere else as if it were plugged into your own computer.

A Linux computer can lend all of these. A Mac can lend its speakers and its screen, and
[a camera and a microphone](#a-camera-or-a-microphone), and nothing else. You can use what others lend from a Linux
computer and from a Mac; only a USB device as a whole (`hermod use`, below) needs Linux, because a Mac cannot be made to
believe that something is plugged into it. A Windows computer neither lends devices nor uses those of others yet.

The time for which you have a device of another computer is called a **loan**.

**Lending.** Whoever runs the machine says what it lends, and gives each device a name. `--at` is the address of
that machine on your network. Hermod says what it will put on the machine, and asks before it does.

```bash
hermod lend tv screen --as bigscreen --at 10.0.0.7             # tv's screen, with its sound
hermod lend tv speakers --as sound --at 10.0.0.7               # tv's speakers
hermod lend north printer Office_Laser --as paper --at 10.0.0.5  # a printer of north, by its name there
hermod lend north usb 0bda:0326 --as reader --at 10.0.0.5      # what is plugged into north
```

`lpstat -p`, typed at the machine, lists the names of its printers. `hermod look north` lists what is plugged into
north; for a USB device you write its two numbers (maker and product), as `lsusb` shows them.

Then say who may use it. A device is given by its name and in no other way: somebody who may use everything else
that `tv` lends may still not use its screen.

```bash
hermod allow Kim tv/bigscreen
hermod allow Lee north/paper --for 3d
```

**Using.** Say once for each computer at which people will use the devices of others. Hermod adds what that needs,
after telling you what:

```bash
hermod borrows desk
```

These ask for your PIN, borrow the device, and give it back when they are done:

```bash
hermod print letter.pdf      # on the printer you may use
hermod play song.mp3         # on the speakers you may use
hermod show film.mp4         # on the screen you may use, with its sound
```

`hermod play --what-plays-here` sends what your computer plays at the moment, and `hermod show --this-screen` what is on
its screen, without sound. Ctrl-C ends it. Nothing of it is written to a disk.

From a Mac this needs Hermod's helper, a small program of Hermod's own for Macs
([INSTALL.md](INSTALL.md#the-camera-the-microphone-and-the-screen-of-a-mac) says how it gets there). macOS asks you once
whether "Hermod" may record the screen and the sound; Hermod says what to click and waits for it. macOS asks again from
time to time whether Hermod may still do it. With more than one display, the one with the menu bar is sent, and Hermod
says so; `hermod show --this-screen --display 2` sends the second.

If you may use more than one, say which: `hermod show film.mp4 --to bigscreen --on tv`. Ctrl-C ends a sound or a
film. The file goes to the printer as it is, so the printer must be able to print that kind of file. Sound and
video files of the usual kinds work (MP3, WAV, FLAC, OGG, MP4, MKV, WebM, MOV, AVI); your own computer needs the
program `ffmpeg` for them, and Hermod tells you if it is missing.

For the files on a USB stick, and for a scanner, there is a simpler way: see [A USB stick or a
scanner](#a-usb-stick-or-a-scanner). Any other USB device is borrowed for a time, by a Linux computer from a Linux
computer, and then behaves as if it were plugged into yours:

```bash
hermod use reader --on north              # it is yours for two hours
hermod use reader --on north --for 30m    # or for as long as you say, twelve hours at most
hermod use reader --on north --stop       # give it back
```

`hermod devices` shows what your machine lends and what you have borrowed. In `hermod status` each device is
`free`, `lent`, or `busy`.

**Whoever is at the machine comes first.** `hermod mine`, typed at the machine that lends, takes back everything
that it lends, at once. On a screen, Escape or `q` ends what is shown. A device also goes back by itself when its
time is over or when the permission ends.

```bash
hermod lend tv --not bigscreen     # stop lending one device
hermod lend tv --not --remove      # stop lending devices, and take off what was put there for it
```

What to know:

- **Sound and pictures appear in the session of whoever is logged in at that machine.** If nobody is logged in,
  nothing is played or shown.
- **Sound plays as loud as it is sent.** Give speakers only to people you would let play music there.
- **Sound also plays while a Mac is locked,** as long as somebody is logged in at it.
- **Lending a screen is not remote control.** The borrower decides what the screen shows, such as a film. They do
  not see the desktop of that machine and cannot steer it.
- **While something is shown, that screen does not go dark or lock.** A screen that was asleep is woken, and sleeps
  again when the film is over.
- **On a Mac whose screen is locked, nothing is shown.** You are told so, and it works again when somebody there has
  unlocked it. A Mac whose screen goes to sleep often locks itself as well. If only the guest account of a Mac is logged
  in, that counts as nobody.
- **One at a time.** While somebody has a device, others are told that it is in use. Of the USB devices of one
  machine, one is lent at a time.
- **Not every USB device is lent.** Storage, printers, scanners and sound that only plays are. Keyboards, mice,
  hubs, Bluetooth adapters and readers for smart cards never are, nor a disk that the machine itself uses, nor the
  adapter its network runs through.

## A USB stick or a scanner

A stick stays plugged in where it is, and so does a scanner. That computer does what you ask, and only the files, or
the picture of the page, come to you. This works for a USB stick, a USB disk, and a card in a USB card reader. A card
slot that is built into a computer and is not a USB device cannot be lent.

The computer that it is plugged into must run Linux. You can use it from a Linux computer or from a Mac.

**Lending.** Plug it in first. `hermod look north` lists what is plugged into north; you can write the name that it
shows there, or the two numbers (maker and product) that `lsusb` shows. Hermod says what it will do, and asks.

```bash
hermod lend north storage 0781:5581 --as stick --at 10.0.0.5     # what is on a USB stick
hermod lend north scanner 04a9:190e --as glass --at 10.0.0.5     # a scanner
```

Then say who may use it, by its name:

```bash
hermod allow Kim north/stick                      # Kim may read it: see and copy everything that is on it
hermod allow Lee north/stick --write --for 3d     # Lee may copy files to it as well
hermod allow Kim north/glass
```

That a stick may be written to (`--write`) is said at a computer. From a phone you can give it for reading only.

**At the computer that it is plugged into.** While a stick or a card reader is set up to be lent, this computer's own
desktop does not show what is in it: otherwise the desktop would open each stick and each card as it is put in, and then
nobody could borrow it. To use it yourself, say `hermod mine` there. It is taken back from whoever has it, and the
desktop shows it to you like any other stick. When you are done, unmount it and say `hermod release`, or wait until the
time of `hermod mine` is over: then it can be borrowed again, and the desktop hides it as soon as nobody has it open.
`hermod lend north --not stick` gives it back to that desktop for good.

**Using a stick.** Each of these asks for your PIN, borrows the stick, and gives it back when it is done. (If your
computer has never used a device of another one, say `hermod borrows desk` for it once.)

```bash
hermod files                                 # what is on it
hermod files photos                          # what is in one of its folders
hermod fetch photos/beach.jpg                # copy a file from it into the folder you are in
hermod fetch photos --into Pictures          # copy a whole folder, into your folder Pictures
hermod put letter.pdf                        # copy a file to it
hermod put holiday --into photos             # copy a folder to it, into its folder photos
```

If you may use more than one, say which, as in `hermod files --from stick --on north`, and for copying to it
`hermod put letter.pdf --to stick --on north`. `hermod fetch /` copies all that is on it, into a
new folder that is called like the stick: here, `stick`.

To do several things without typing your PIN each time, borrow it for a while first, and give it back at the end:

```bash
hermod use stick --on north --write          # without --write, for reading only
hermod use stick --on north --stop
```

**Scanning a page.** Lay it on the glass, and then:

```bash
hermod scan letter.png                       # an A4 page, in colour, 300 dots to an inch
hermod scan letter.png --grey --dpi 150 --page letter
```

`--dpi` is 75, 100, 150, 200, 300 or 600; `--page` is `a4`, `a5`, `letter` or `legal`. The page comes as a PNG picture.

What to know:

- **Nothing is ever overwritten.** If a file or folder of that name is there already, on the stick or on your computer,
  nothing is copied and Hermod says so.
- **You can look, copy from it and copy to it, and nothing else.** Deleting, renaming, and opening the stick as a drive
  on your computer are not possible.
- **A copy that is interrupted is thrown away.** While it is on its way it is called `.hermod-` and some letters and
  digits, `.part`. If the stick was pulled out in the middle, or one of the two computers was switched off, a file or
  folder of that kind may be left; it is not whole, and you can delete it. The same can happen with a very large folder
  on a very slow stick, when it takes longer than a minute to delete what had come of it.
- **Before you pull the stick out,** say `hermod mine` at that computer. It takes the stick back, looks whether anybody
  still has it open, and says whether it can be pulled out now. If something is still being written to it, wait a moment
  and say it again. If somebody at that computer has it open, unmount it there first, as with any stick. Whoever copied
  to it is told too, when they give it back, whether it can be pulled out.
- **If somebody pulls the stick out in the middle,** or takes the card out of the reader, the loan is over, and whoever
  was copying is told. A stick or card that was pulled out in the middle of a copy should be checked for errors by the
  computer that it is used with next, as after any such accident. (Linux before version 5.15 does not notice a card that
  is exchanged for another within a few seconds. There, what can be taken out is lent for reading only.)
- **It is lent only while nobody there uses it.** If somebody there has the stick open, whoever wants to borrow it is
  told so. Unmount it there first, and leave it plugged in. (On some desktops "eject" or "safely remove" switches the
  stick off altogether: then pull it out and plug it in again.)
- **It is known by the port that it is in.** Plugged in somewhere else, it has to be set up again. Of a card reader, any
  card that is in it is lent, to everybody who was given an earlier one.
- **Which sticks can be read.** Those that are formatted as FAT or exFAT, which is how sticks and memory cards are sold.
  For a disk of another kind that is your own, whoever sets it up adds `--whatever-it-is`; of a disk formatted for
  Linux, only the files that everybody may read are then lent.
- **A disk that is divided into several parts, and a reader with several slots.** One part of one card is lent under one
  name. Where more than one holds files, Hermod lists them with their slot, part and size, and says what to add:
  `--slot 2` for the second slot of a reader, `--part 1` for the first part of a disk, or both. (A stick with several
  parts was not yet tried on a real computer.)
- **One way at a time.** The same stick is lent like this or as a USB device (above), not both.
- **Whoever may scan gets whatever lies on the glass.** One page at a time; a feeder for many pages is not used.
- **Not every scanner is found.** Hermod uses the programs for scanners that Linux has (SANE), through the USB cable.
  Many newer scanners speak only a language of networks, also over USB, and those are not found yet. And no real scanner
  was tried with this version, only the pretend one that SANE has for tests.

## A camera or a microphone

A camera or a microphone belongs to one person. Only that person can let somebody else see or hear through it: not
whoever made the house, not an admin, not whoever runs the machine it is on. Nobody else is told that it exists.

The computer that has the camera runs Linux or is a Mac. You can see and hear through one from a Linux computer or from
a Mac. What is different where the camera is a Mac's is [below](#a-camera-or-a-microphone-of-a-mac).

**Setting it up.** Whoever administers the machine says which camera it is and whose. The owner must be somebody
the house has confirmed ([People](#people)).

```bash
hermod lend tank camera --as eye --whose Kim --at 10.0.0.9
hermod lend tank microphone --as ear --whose Kim --at 10.0.0.9
```

With more than one camera, `--device video2` says which; for a microphone, `--device hw:Webcam,0` (`arecord -l`
lists them). Hermod says which device it found and what it will put on the machine, tries whether what it puts there
can be closed off from the rest of the machine, and refuses if it cannot.

The camera is known by the port it is plugged into. Plugged in somewhere else, it has to be set up again.

**Giving it.** Kim gives it, from any computer or phone of the house, to one person, and always says for how long:

```bash
hermod allow Lee tank/eye --once                                   # ten minutes
hermod allow Lee tank/eye --for 3d                                 # three days
hermod allow Lee tank/eye --for 30d --when "sat,sun 09:00-18:00"   # a month, at those hours only
hermod stop 3f9a12bc                                               # take it back; hermod can shows the digits
```

Lee must be somebody the house has confirmed ([People](#people)). If not, Kim is told so, and what to type.

**Using it.**

```bash
hermod see eye --on tank                  # in a window
hermod see eye --on tank --into clip.ts   # or into a file
hermod hear ear --on tank                 # on your speakers
```

Ctrl-C ends it. Your own computer needs to have been set up once with `hermod borrows desk`, as for other devices.

**Asking.** Somebody who was not given a camera and tries to use it is refused, in the same words whether there is
such a camera or not. Its owner is told that they asked:

```bash
hermod asks                  # Kim sees who asked, and what to type to say yes for ten minutes
```

Not answering means no. An owner who does not want to be asked says `--no-asking` when the camera is set up.

**Whoever is at that computer comes first.**

- While a camera or microphone is on, whoever is logged in at that machine sees a notice on the screen, and so does
  whoever logs in later. If they cannot be told, it is not lent.
- `hermod mine`, typed at that machine, switches it off at once. It stays off until the same person types
  `hermod release` there, or until the time they gave is over. Nobody can release it from another machine.
- If nobody is logged in at a Linux computer, the camera is still lent. Then only its own light shows that it is on, and
  a microphone has no light. (A Mac's camera is not lent then.)

What to know:

- **Whoever sees or hears can keep it.** Give a camera only to somebody you would let record you.
- **A camera is only on while somebody is looking.** A permission that is not being used records nothing.
- **How long it was used** is shown by `hermod used`, to its owner and to whoever used it, and to nobody else.
- **If the person is renamed,** the camera or microphone they were given stops, and its owner gives it again.

### A camera or a microphone of a Mac

The commands and the rules are the same, and Hermod's helper has to be on the Mac first
([INSTALL.md](INSTALL.md#the-camera-the-microphone-and-the-screen-of-a-mac)).

```bash
hermod look south                                          # its cameras and microphones: built-in, usb, or a phone's
hermod lend south camera --as eye --whose Kim --at 10.0.0.8
hermod lend south microphone --as ear --whose Kim --at 10.0.0.8 --device usb
```

With more than one, `--device` says which: `built-in`, `usb`, or the longer name that Hermod shows when there are two of
a kind. A Mac also offers the camera of an iPhone that is near it. Hermod never takes that one by itself, only when you
say `--device phone`.

These things are different, because macOS itself guards the camera and the microphone:

- **Its owner allows it once, by a click at that Mac.** `hermod lend` says when to look at the screen: macOS asks
  whether "Hermod" may use the camera. If the answer was no, macOS does not ask again; the owner switches Hermod on in
  System Settings, Privacy & Security.
- **It is lent only while its owner is logged in at the screen of that Mac.** With nobody logged in, or with somebody
  else's account at the screen, it is not lent, and whoever asks is told only that it cannot be lent now.
- **Say which account of the Mac is the owner's.** It is the one that is at the screen when you set it up, or the one
  that you name: `--account kim`.
- **A click on the notice ends the loan** at once, and nothing of that camera or microphone is lent for a minute. That
  is your time to say `hermod mine`, which keeps it off for longer; otherwise whoever has the permission can borrow it
  again.
- **A video call does not end a loan.** If you begin one while somebody sees through that camera, both go on, and they
  see what your camera sees during your call. macOS does not tell Hermod that another program has begun to use it. The
  notice on your screen is what tells you; click on it, and their loan ends. Do not count on more for a microphone
  either.
- **Before a call that nobody else is to see, say `hermod mine`.** When a loan begins, Hermod does ask macOS whether
  another program uses the camera or the microphone, and does not lend it if the answer is yes. Do not rely on that
  alone.
- **On a locked Mac** a loan can go on, as on Linux. The notice is under the lock then, and is seen once somebody
  unlocks the Mac. The camera's own light is on all the while; a microphone has none.
- **A screen saver hides the notice.** If the screen is locked with it, the loan goes on, as behind a lock. If it is
  not, the loan ends after two seconds.
- **The picture is as large as the camera gives it.** The camera built into a recent Mac gave 1920 by 1080 points, which
  is more than a Linux computer sends (1280 by 720).

What was tried on a real Mac, and what was not, is in [INSTALL.md](INSTALL.md#devices-on-a-mac).

## Using the house away from home, and guests

If a machine of the house runs [Tailscale](https://tailscale.com), adding `--tailscale` (or `--at 10.0.0.2,100.64.0.2`,
home address first) lets your laptops, other computers and phone apps keep working when you leave home without changing
any command:

```bash
hermod install north --carry 10.0.0.2 --tailscale         # machines at home and outside share the house in both directions
hermod page north --tailscale                             # phone apps learn both addresses and switch automatically
hermod space tank --in /mnt/pool --up-to 2T --tailscale   # backups and folders pick whichever address answers
hermod rooms tank --up-to 3 --tailscale                   # hermod room puts whichever address answers first
hermod lend tv screen --as bigscreen --tailscale          # device loans pick whichever address answers
```

A guest's phone only needs to reach the machine that serves the page. Share that one machine with the guest in
Tailscale, and invite them with `--outside`:

```bash
hermod page north --at 10.0.0.2,100.64.0.2             # at home, and from outside
hermod invite Lee --group friends --for 3d --outside   # an invitation that ends after three days
hermod allow friends tv/cards --when "sat 18:00-23:00"
```

A guest sees what is for them, and nothing else.

## Programs and AI agents

A program can take part in the house under a name of its own. It gets a key, and you give it permissions just as you
would a person. It can use only what it was given.

**A program of your own**, such as an AI agent on your computer:

```bash
hermod program add library
hermod program key library               # asks for your PIN, then shows an address and a key for it, once
hermod allow library models --tokens 50000
```

The program then talks to `http://127.0.0.1:4220/v1` with that key, in the same form as the usual AI chat services
(OpenAI-compatible), so most tools work with it unchanged. For AI agents that use MCP, `hermod mcp library` is the
command to configure as their tool server.

**A program of the house**, which stays when people come and go. It runs in an account of its own on its machine.
Make that account first, as you would for any service (here it is called `librarian`):

```bash
hermod program add library --house --account librarian
```

In that account, `hermod program key` gives the program its address and key.

**A program cannot change anything by itself.** It proposes, and a person decides:

```bash
hermod proposals             # what programs propose that you could approve
hermod yes 1                 # approve number 1
hermod no 1                  # decline it
```

**Talking with a program of the house**, if it answers people:

```bash
hermod allow Kim program:library         # Kim may talk with it
hermod say library "where is the atlas"
```

**Notes and questions from a program.** Only if you allow it, and only as often as you say. Nothing makes a phone
ring; notes wait until you look.

```bash
hermod allow library notices --times 5   # library may leave you notes and questions, five times a day
hermod told                              # what programs have told you and ask you
hermod answer 3f9a12bc yes               # answer a question, by the digits in front of it
```

[PROGRAMS.md](PROGRAMS.md) has the details for whoever writes such a program.

## Who used how much

```bash
hermod used                  # who used how many tokens of the models, and whose room ran for how long
hermod used --days 7
```

You see everybody's use if you lend something, and otherwise only your own. Hermod notes amounts, never what was
asked.

## Keeping machines up to date

```bash
hermod updates               # which updates wait on each machine
hermod update tank           # install them on tank, after showing you the list and asking
hermod update tank --all     # ... including the system's core parts (see below)
hermod restart tank          # restart tank, and wait until it is back
```

Without `--all`, Hermod leaves out everything that could stop a machine from coming back by itself, so that somebody
is there when those are installed: the kernel, graphics drivers, firmware, the parts a machine starts from, Docker
and similar, systemd, and what the machine is reached by (SSH, Tailscale, the network programs). Nothing is ever
removed by an update.

These commands reach the machine over SSH from your computer. A machine can instead do this for itself when the house
asks, so that no way in is needed:

```bash
hermod upkeep tank                       # switch that on for tank; hermod upkeep tank --not switches it off
hermod allow library tank/upkeep         # the program library may ask tank for it
```

It is off until you switch it on, for each machine. Only whoever was given `tank/upkeep` by name may ask; a permission
for "everything" does not include it. A program is refused if a restart would interrupt somebody: when the card is in
use, a room runs, or somebody said "mine". A person is not refused.

### Upgrading Hermod itself

```bash
hermod upgrade --check              # check the signed release manifest and planned rollout order
hermod upgrade                      # verify downloads, then upgrade carriers first and the rest after
hermod upgrade --java               # install the Java distribution instead of the native program
hermod upgrade --force              # include busy machines (or permit a downgrade)
hermod upgrade --manifest <path|url>  # verify a specific signed release manifest file or HTTPS URL
```

Routine updates appear as a single quiet line at the bottom of `hermod status`; security advisories appear prominently
on stderr for interactive admin commands. The `hermod` daemon never connects to the internet. To opt out of notice
checks on a machine, run `hermod config set notices off` (or `on` to re-enable), or export `HERMOD_OFFLINE=1` to
disable both notice checks and `hermod upgrade` downloads altogether.

## When something is lost

| What happened | What to do |
|---|---|
| A phone is lost | `hermod phone remove <its name> --lost` |
| Somebody with only a phone has a new phone | On the new phone, open the page and choose "I have my 24 words". |
| You are at another computer of the house | Run the install for that computer again with `--me` ([INSTALL.md](INSTALL.md), step 4). |
| Somebody else moves to another computer | They type `hermod hello --paper` there, and their 24 words. |
| A machine is lost or stolen | `hermod uninstall <machine> --lost`. Its key never counts again. |
| The computer with the key of the house is gone | On another computer of the house: `hermod house restore --from <a machine that is still there>`, with your 24 words. |
| You want another PIN | `hermod pin` |

## Your three secrets

| Secret | What it is for | You type it when |
|---|---|---|
| **PIN** | everyday changes | you give or take back a permission, let somebody in or put them out, or answer a program |
| **Passphrase** | the key of the house | a computer joins or leaves, you add a phone of your own, or you add a program of the house |
| **24 words** | the way back | a computer or a phone was lost, or you move to another one |

Hermod tells you each time which one it wants. Nobody else needs to know any of them. Keep the 24 words on paper,
not in a file.
