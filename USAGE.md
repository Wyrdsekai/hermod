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
- [A camera or a microphone](#a-camera-or-a-microphone)
- [Guests who are not at home](#guests-who-are-not-at-home)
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
is used up.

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

With `sudo`, the copies are of the machine itself, such as its settings: `sudo hermod keep /etc`. They are kept with
yours on the machine that lends the space, but locked with a key of the machine's own, which Hermod makes the first time
and keeps in `/root/.config/hermod/keep.key`, where only the administrator can read it. Keep a copy of that file
somewhere else: if the machine is lost, its copies cannot be read without it. To get them back on another machine, put
the file there first.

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

In this version both computers must run Linux.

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

If you may use more than one, say which: `hermod show film.mp4 --to bigscreen --on tv`. Ctrl-C ends a sound or a
film. The file goes to the printer as it is, so the printer must be able to print that kind of file. Sound and
video files of the usual kinds work (MP3, WAV, FLAC, OGG, MP4, MKV, WebM, MOV, AVI); your own computer needs the
program `ffmpeg` for them, and Hermod tells you if it is missing.

A USB device is borrowed for a time and then behaves as if it were plugged into your computer:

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
- **Lending a screen is not remote control.** The borrower decides what the screen shows, such as a film. They do
  not see the desktop of that machine and cannot steer it.
- **While something is shown, that screen does not go dark or lock.** A screen that was asleep is woken, and sleeps
  again when the film is over.
- **One at a time.** While somebody has a device, others are told that it is in use. Of the USB devices of one
  machine, one is lent at a time.
- **Not every USB device is lent.** Storage, printers, scanners and sound that only plays are. Keyboards, mice,
  hubs, Bluetooth adapters and readers for smart cards never are, nor a disk that the machine itself uses, nor the
  adapter its network runs through.

## A camera or a microphone

A camera or a microphone belongs to one person. Only that person can let somebody else see or hear through it: not
whoever made the house, not an admin, not whoever runs the machine it is on. Nobody else is told that it exists.

In this version both computers must run Linux.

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
- If nobody is logged in, the camera is still lent. Then only its own light shows that it is on, and a microphone
  has no light.

What to know:

- **Whoever sees or hears can keep it.** Give a camera only to somebody you would let record you.
- **A camera is only on while somebody is looking.** A permission that is not being used records nothing.
- **How long it was used** is shown by `hermod used`, to its owner and to whoever used it, and to nobody else.
- **If the person is renamed,** the camera or microphone they were given stops, and its owner gives it again.

## Guests who are not at home

A guest's phone has to reach the machine that serves the page. [Tailscale](https://tailscale.com) is a good way: share
that one machine with the guest there, and tell Hermod the machine's Tailscale address as a second address:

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
