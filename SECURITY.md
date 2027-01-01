# Security Policy

If you have found a security problem in Hermod, the first two sections say how to report it and what happens then. If
you use Hermod, the rest says what it is meant to prevent and what it does not protect against.

## Reporting a Vulnerability

Please report a security problem in Hermod to us in private, so that it can be fixed before it is made public.

**Do NOT open a public issue.**

Email: wyrd@wyrdsekai.org

We will confirm that we received your report within **3 business days**, and give you a first assessment within
**14 days**. If it needs a fix, we aim to release the fix and publish an advisory (a public notice of the problem and
its fix) within **90 days** of your report, which is the usual time allowed before a problem is made public, and sooner
when somebody is already using the problem in attacks. If we need longer, we will tell you why rather than let the
deadline pass in silence.

## Credit

Unless you ask us not to, we will name you in the advisory and in the release notes for the fix. Tell us how you would
like to be named (name, handle, affiliation, a link); if you say nothing, we will use the name you reported under. We do
not run a bug bounty and cannot pay for reports: credit and a straight answer are what we have.

We will not pursue or support legal action against anyone who reports in good faith, stays within the scope below,
avoids violating anybody's privacy and disrupting any service, and gives us reasonable time to respond before making the
problem public.

## Scope

Hermod lets machines and people use each other's machines, with permission: for example, a laptop can ask an AI model
that runs on the graphics card of another computer in the same home. This section lists what counts as a security
problem in it. These are the words it uses:

| Word | What it means |
|---|---|
| **house** | The machines and the people that belong together, such as one household. |
| **machine** | A computer in the house. |
| **person** | Somebody in the house. Each person has a key of their own and signs with it. |
| **program** | A script or an AI agent that takes part in the house under a name and a key of its own. |
| **house key** | The key that stands for the house. It signs which machines and people belong. |
| **PIN**, **passphrase**, **24 words** | A person's PIN confirms their everyday changes. The passphrase protects the house key. The 24 words are written on paper, and are the way back when a computer or a phone is lost; whoever has the house's 24 words can sign anything that the house key can. |
| **house list** | The signed records that say who belongs to the house and who may do what. Every machine keeps a copy, and checks each record itself. |
| **record** | One signed entry of the house list. It is valid for a set time, and can be revoked before that. |
| **grant** | A signed permission, one kind of record: who may use what, how much, at which hours and until when. |
| **owner**, **manage** | Everything has an owner: the house, or a person. The owner can let somebody manage a thing, which means giving others the use of it. An admin manages the things of the house. |
| **private data** | Data of one person, whoever owns the machine it is on. |
| **lend** | A machine lends something when it makes it available to the others in the house: a graphics card, an AI model, disk space, a device. |
| **device** | Something attached to a machine that it lends under a name: a printer, its speakers, its screen, the files on a USB stick, a scanner, or another thing that is plugged into a USB port. Lending one for a time is called a loan. A camera or a microphone is lent too, but as the private data of one person. |
| **digits**, **confirm** | Sixteen characters that stand for a person's key, for saying whom you mean where a name is not enough. The house confirms a person when it says with its own key who they are, once: after they answered a code on the screen with their phone or at their computer, or typed their account and PIN at the computer that has the key of the house. Only a confirmed person can be given a camera or a microphone. |
| **announcement** | A signed message in which a machine says what it lends, and whether that is free. |
| **the check** | What the machine that is asked to do something does with every request before anything else: it checks who sent it, that it is meant for this machine, that it is new, and that a grant allows it. In the code it is called the door. |
| **message server** | The program through which the machines talk to each other: a NATS server, which one machine of the house runs. |
| **the page** | A web page for phones, which one machine of the house serves. A phone, in its browser or in the app for phones, reaches the house through that machine. |
| **"mine"** | Saying "mine" for a machine or its graphics card keeps it for yourself: nothing new of the house is started on it. |
| **backup copies** | Copies of a person's folders, encrypted on their own computer and kept on a machine that lends disk space. restic makes them. |
| **folders** | Folders that Syncthing keeps the same on a person's own devices, such as a phone and a laptop, and on a machine that lends disk space. |
| **room** | A container on a machine, in which one person runs their own programs. Incus makes it. |
| **upkeep** | A machine bringing its packages up to date, or restarting, when somebody who was given that asks. |

Security problems include:

- **Forged or widened permission.** A record of the house list that is accepted as valid when it should not be: because
  it was signed by somebody who neither owns nor manages what it is about, was changed on the way, lasts longer or
  covers more than its signer may give, has ended, or was revoked.
- **Climbing** (gaining rights that one was not given). Any way for somebody who manages something to manage more, to
  let others manage, or to keep what they gave in force after they no longer manage.
- **Getting past the check.** Anything that makes a machine run a request that it should have refused: a request from
  somebody whom the house list does not accept now, one meant for another machine, one it has seen before, one that is
  too old, one above a limit, or one that no grant allows.
- **Opening somebody's private data without them.** Anything that the house key, an admin or another person can sign
  that opens a person's private data.
- **Reading, changing or removing what somebody keeps on another machine.** The machine that lends the space may know
  how much there is, and nothing else. Without the person's PIN, backup copies can only be added.
- **Taking somebody's place.** An announcement, a request or an answer that is believed to come from a machine or a
  person that did not sign it. So is a phone that is accepted into the house without having scanned the QR code.
- **Copies of the house list that disagree.** Two machines that have received the same records, and give different
  answers about them.
- **Saying too much.** A log, an announcement or a ledger (a machine's record of the requests it handled) that holds a
  prompt, a file name, or anything else that the asker wrote.
- **More than three things as root.** The Hermod service, which runs on each machine, runs without root and cannot
  become root. Where somebody who runs a machine has switched upkeep on (`hermod upkeep`), a small helper script,
  `upkeep.sh`, stands beside the service: the system starts it as root for one request from the service. It does three
  things: it asks the package archives what is new, it brings packages up to date that are installed already, and it
  restarts the machine. Only a package that is installed can be named to it. What a newer version needs that is not
  there yet comes with it, from the archives that the machine uses already, as with any upgrade; nothing is removed. It
  does one thing at a time, and reads one line of what it is sent. Anything that makes it do something else is in scope:
  - running what it was sent;
  - installing something on the machine by naming it;
  - removing something;
  - taking an option, a version or a path for the name of a package;
  - restarting the machine while its packages are being changed;
  - letting anything that it runs read the rest of what was sent.

  It can be reached from the service's account only, and so by what the service runs under that account: the service
  itself, its message server, and Syncthing, which keeps the folders in step. If it answers anybody else, that is in
  scope. So is any way to have it asked by somebody who was not given that machine's upkeep by name, or outside the
  hours and limits of that grant.
- **Using a device without being given it by name.** A device is lent only to somebody whom a grant names that device
  for, or who manages what its machine lends. A grant for everything that a machine lends, or for everything in the
  house, does not include it. In scope: anything that lets somebody else use a device; that reaches it through
  somebody else's loan; that keeps it after "mine" was said at its machine, after its time was over, or after the grant
  ended; or that gets two people the same device at once.
- **More as root, for devices, than these few things.** Where a machine lends its speakers, its screen, a USB device,
  what is on a stick, a scanner, a camera or a microphone, or borrows USB devices, a second helper script stands beside
  the service. The system starts it as root for one request from the service, as it does `upkeep.sh`. It is sent one
  line: a fixed word for what to do, then names, numbers or the place of a loan's connection, each of which it checks;
  never a command. Which devices it may lend it reads from a list that only root can write. A machine that lends only a
  printer has no such helper. What it does depends on the system:
  - **On Linux** it is `devices.sh`. It starts and ends what plays or shows in the session of whoever is logged in at
    that machine's screen. It hands a USB device over to the machine that borrows it, and takes it back. On a machine
    that borrows, it attaches the device and lets the system use it. For storage it opens the file system of that one
    device for the time of a loan. For storage, a scanner, a camera or a microphone it starts and ends a closed-off
    service that uses that one device, and tries beforehand whether such a service is really closed off on that machine.
    For a camera or a microphone it also keeps a second service running that tells whoever is at the machine.
  - **On a Mac** it is `devices-mac.pl`. It is there only where the Mac lends its speakers, its screen, a camera or a
    microphone. It starts and ends what plays or shows in the session of whoever is at the screen. For a camera or a
    microphone it starts and ends there a program of Hermod's own, `Hermod.app`, which `INSTALL.md` calls Hermod's
    helper, and when a camera is set up it has macOS ask that person. It never runs `Hermod.app` as root. Whatever
    Hermod runs as root on a Mac, this script and those that install and remove Hermod, it takes from the system's own
    folders and Hermod's, and never from Homebrew's, which one person's account can change. Where Hermod brought no Java
    of its own, it follows the Mac's Java to where it really lies, and runs it as root only if root alone can change it.

  In scope: anything that makes it do something else, act on a device that root did not put on its list, or answer
  anybody but the service's account.
- **What somebody borrowed, for another account of the same computer.** What a person borrows is reached by the account
  from which they borrowed it, and by no other account of that computer but root and the Hermod service. This holds on
  Linux and on a Mac, with two exceptions: a USB device that is borrowed as a whole, and on a Mac the account that
  Homebrew belongs to and the other admins, who can exchange the program that carries the loan (see "Devices" below). In
  scope: any other account that prints, plays, reads or listens through somebody's loan.
- **More of a stick than was lent, or anything beside it.** Storage and a scanner are lent by what is done with them:
  the machine that they are plugged into does it, and only files, or a picture, cross. Whoever was given a stick to read
  can see and copy all that is on it, and write nothing. To copy to it takes a grant that says so, and even then nothing
  that is there is changed or deleted. In scope: anything by which a borrower reads a file of that machine that is not
  on the stick, whatever path they ask for and whatever links are on it; writes with a grant that is for reading, or
  writes over something; uses a USB device other than the scanner that was set up; or has one stick lent as a USB device
  and by its files at once, or while somebody at that machine is using it. In scope too: an account of that machine that
  sees what is on the stick because it is lent; and the name of a file or folder on it in a log, an announcement, a
  total, or anywhere but in the connection between the two machines of the loan.
- **Seeing or hearing through a camera or a microphone without its owner having meant exactly that.** A camera or a
  microphone belongs to one person. It opens only by that person's own signature on a grant that names that one
  camera, for one person whom the house has confirmed, to read, within the time that the grant says. In scope:
  anything else that opens one, such as a grant on everything of the owner's, a grant to a group or to everybody, a
  grant by the house key, by an admin, or by somebody who manages the owner's data or the machine; a grant that has
  ended or was taken back; a camera other than the one that was set up; and anything that tells somebody who is
  neither its owner nor using it that it exists, or that it is in use.
- **A camera that is on while the person at the machine is not told, or cannot end it.** Whoever is logged in at the
  machine's own screen or text console is told while a camera or microphone of that machine is on, and so is whoever
  logs in later; where Hermod cannot tell whether they would see it, nothing is lent. "Mine", said at that machine, ends
  it at once, and it stays off until the same account or root releases it there. In scope: a loan during which such a
  person is not told; one that goes on after "mine"; a "mine" that anybody else lifts, or that is lifted from another
  machine. On a Mac also: a camera or a microphone that is lent while its owner's account is not the one at the screen,
  or while the notice is covered or missing on one of its displays; and anything of Hermod that holds one when nobody is
  looking or listening, or after a loan has ended.
- **A name that leads to another person.** A grant to one person says what its signer read that person to be called,
  and counts only while the list of the machine that looks calls them so. A person is confirmed only with the
  passphrase of the house, and only after one of three things: their own key has answered a code that only the
  screen of whoever has the passphrase showed; or they typed the PIN of their account at the computer that has the
  key of the house, where their key was made; or the house had confirmed that same key under that name before and
  has not put them out since. In scope: a machine that honours such a grant for somebody whom its list calls
  otherwise; any way to a confirmation without the passphrase, or for a key of which none of the three is true; an
  answer that whoever carried it made or changed; two people confirmed under names that are the same, or look the
  same, both being given a camera; digits of a key being taken for a name, or a name for digits.
- **A keyboard through the back door.** A USB device that a machine borrows is held back until the machine has read
  what the device says it is and which of its own drivers would take it. Storage, printers, scanners and sound that
  only plays are let in. A keyboard, a mouse, a hub, a Bluetooth adapter and a reader for smart cards never are,
  whatever the lending machine says and whatever option is given. In scope: anything that gets such a device let in.
- **Forged release notices or unverified upgrades.** Release notices (`notice-v1\nhermod\n`) and release manifests
  (`release-v1\nhermod\n`) are signed with an offline Ed25519 release key whose public key is embedded in `hermod-core`.
  Only interactive admin CLI commands read cached signed notices; the `hermod` daemon (`hermod serve`) and `hermod mcp`
  never contact the internet. Seeing a notice never executes code. `hermod upgrade` verifies the manifest signature,
  rejects downgrades (unless `--force`), restricts download URLs and redirects to trusted HTTPS release hosts, checks
  every archive's SHA-256, and pre-validates tar archive entries before unpacking or touching any machine. In scope:
  any notice or manifest accepted without a valid signature from the embedded key, cross-domain replay between notices
  and manifests, outbound release-metadata requests from the daemon or under `HERMOD_OFFLINE=1`, or an upgrade step
  that installs an unverified or symlink/path-traversal artifact.

## Design Principles

These are the rules that Hermod's security is built on.

- **Everything has an owner, and nobody stands above one.** Each thing belongs to the house or to a person, and no key
  or account ranks above its owner.
- **Deny by default.** No grant, no record, no key, or a record that has ended, was revoked or was changed: each of
  these means the request is refused.
- **The machine that does the work decides.** It checks everything itself, and may always refuse.
- **Whether something is valid is worked out when it is used**, not when it was signed.
- **The transport is not trusted** (the network, and the message server that passes the messages on). Every message is
  signed by whoever sends it, and checked by whoever receives it.
- **Availability, not presence.** Hermod says whether a machine, and what it lends, is available. It is not a way to
  tell who is there.

## What is not in scope

These are the limits of what Hermod protects: what others can see or do in spite of it.

- **The programs that Hermod brings along** (the Java that it runs on, the message server, restic and Syncthing) are
  not brought up to date by the system's own updates. The Java gets its security fixes only when a newer Hermod is
  installed on the machine, or when `scripts/fetch-java.sh` names a newer version, is run again and the machine is
  installed anew. A machine that was installed with `--runtime none` runs Hermod on its own Java instead.
  The native program (`--native`) has parts of Java inside it, and gets their fixes only with a newer Hermod.
- **Who made the native program that you download.** The file beside a release on GitHub is built by GitHub from the
  released source, and its SHA-256 (a checksum) lies beside it. The checksum shows that the file arrived whole and is
  the one that lies there. It does not show who put it there, because both come from the same place. Whoever takes the
  file directly believes GitHub, and those who may publish in this repository. `hermod upgrade` narrows this trust to
  the maintainer's offline Ed25519 release key, which signs the release manifest naming each artifact's SHA-256 and
  trusted HTTPS URL; whoever does not want to rely on a prebuilt binary builds it locally with
  `./scripts/build-native.sh`, which checks what it downloads (GraalVM) against a checksum in the source. (An
  install also looks from which source the program says it was made. That keeps an old one from being taken for the
  present one; it is no protection against somebody who made another program on purpose.)
- **Messages are signed, not encrypted.** Whoever runs the message server (the NATS server) can read what passes through
  it, and can drop it. Securing the connection (TLS, credentials, NATS subject permissions) is the job of whoever sets
  up the house. When a carrier listens on more than one address (for example, at home and in Tailscale), Hermod
  forwards the raw encrypted TLS connections from the extra addresses straight to the local message server, with limits
  on open connections and idle time; the message server's own TLS and client-certificate check still decide who is let
  in.
- **The administrator of a machine.** Whoever administers a machine can see what runs on it.
- **A stolen house key.** It cannot be revoked; the house has to be made again.
- **The machine that serves the page.** The page for phones comes from a machine of the house. A phone's key cannot be
  copied out of the phone, and nothing is signed while the page is closed; but whoever runs that machine could have an
  open page sign something other than what it shows. Trust that machine as you would a computer at which you type a PIN.
  The same goes for an impostor on the network, if the browser's warning about the certificate is waved away. To avoid
  that, let the phone trust the house's own certificate, which can vouch for that one address only, or serve the page
  under the machine's name in Tailscale (`hermod page --tailscale`), whose certificate a public authority signs, so that
  no browser warns. That name is then in the public lists of certificates. When the page is served at more than one
  address, the full list of addresses (`ways`) is returned only to a phone that has signed its request (`me`), and never
  on the unauthenticated `/about` endpoint.
- **The machine that keeps backup copies.** Whoever administers it can delete or damage the copies. They cannot read
  them. That a copy is gone is noticed when the next one is made; damage is found within some weeks, because each weekly
  test reads back a part of everything. The administrator sees how much there is, when it came, and the names of the
  computer and of the user that it came from.
- **Programs in somebody's account, and that person's backup copies.** Any program that runs under somebody's account
  can add backup copies of its own beside theirs, and can read theirs. It cannot remove any.
- **The machine that keeps folders.** A machine that keeps somebody's folders sees how many files and directories there
  are, how large each is, when they arrive, what the owner calls the folder and what the device calls itself. It sees
  neither the names of the files nor what is in them: the device encrypts them, which is Syncthing's doing, and
  Syncthing's makers call that part of it a beta. Whoever administers the machine can delete or damage a folder. A
  folder is not a backup copy: what is deleted on a device is deleted on the machine too.
- **Saying that a device is yours.** The machine takes a person's word that a device is theirs, and a device's id is no
  secret on the network that it is on. Whoever in the house says first that a device is theirs has its folders counted
  as their own, sees what the folders are called and how large they are, and can have them removed from the machine.
  They cannot read them. The device's real owner is told that somebody else has named it.
- **Giving a folder to somebody else.** From then on the folder is as much theirs as its owner's: whoever has its
  password can read it, change it and delete from it, on every device that keeps it. The machine cannot read the folder,
  and so cannot hold anybody to reading only. Taking the folder back puts their devices out of it at that machine within
  about two seconds. It takes back nothing that they have by then, and the password that they know still opens that. The
  house list, which every machine of the house has, says who gave whom a folder and until when, naming the folder by the
  digits of its directory; it does not say what the folder is called.
- **Limits on space hold less exactly for folders than for backup copies.** A folder that does not fit into what its
  owner may keep does not begin to arrive. But a device that adds more while its folder is open (accepting data) can get
  in what arrives within about two seconds, before the folder is closed again. And the list of what a device says it has
  is written down before it is known whether that fits, up to some megabytes; after that, the folder is stopped.
- **Programs.** A program is a person of the house with a key of its own. That key lies on the program's machine with no
  PIN protecting it, so whoever administers that machine has it. The key is valid on that machine alone, so a copy of it
  is of no use elsewhere. A program in a person's account cannot be told apart from anything else that runs there, so it
  may look at what there is, ask a model or another program, propose changes, and leave a note or a question for a
  person who has allowed it to, and no more. A program of the house (one that belongs to
  the house rather than to a person) has an account of its own on its machine; whatever runs in that account is the
  program. Its key is made from the house's 24 words and the program's name, so that the house can have the same program
  again on another machine from the 24 words on paper. So whoever holds those words can be any program of the house, as
  they can already sign anything of the house. A program signs nothing in the house list. What it proposes is shown to a
  person in Hermod's own words, not the program's, before they sign. A program of the house may ask for what it was
  given and nothing else, through the check of the machine that it asks, under its own name. But a program reads what
  others wrote, and what it reads can tell it what to do: give it no more than you would have it misuse.
- **Reading the house list.** Whoever was given the house list to read knows who is in the house, which keys are theirs,
  the groups, the machines, and what was given to whom and until when. They do not learn what anybody's own data is
  called, nor what was used.
- **Devices.** What somebody who was given a device can do with it, and what the two machines of a loan can see:
  - Whoever was given speakers can play as loud as they send.
  - Whoever was given a screen has a player on that machine read their video, in the session of whoever is logged in
    there. The player is held to one kind of file and picture and three kinds of sound, but a fault in it would be a
    fault in that person's session. Give a screen only to somebody whom you would let play a video file on that machine.
  - While something is shown, that screen does not lock, so the desktop of whoever is logged in stays open that long.
  - A printer prints what it is sent, as it would for anybody at its machine.
  - **A Mac is weaker here than a Linux machine, in these ways:**
    - What makes the connection of a loan (`socat` and `openssl`), and what plays and shows (`mpv`, `ffmpeg`), is
      Homebrew's. Whoever can write in Homebrew's folder, which is the account that it belongs to and every admin of
      that Mac, can put something else in its place. That then runs in the Hermod service's account, with the keys of
      the house's machine, and in the session of whoever is at the screen, and can reach what others have borrowed
      there. So a harmful program in that one account reaches further than it would on Linux, where root alone can
      change these programs. It does not become root by it. When the Mac is set up, and again at each loan, Hermod looks
      at the account and at Homebrew's folder: at the folder itself, at those of its programs and libraries, and at each
      program that it runs. It refuses where that account is no admin, and where somebody else than the admins could
      write in one of these. It does not look at each library. On a Mac that was set up neither to lend nor to borrow,
      Hermod runs nothing of Homebrew's.
    - These programs are brought up to date when somebody runs `brew upgrade`, and not with the Mac's own updates.
    - What plays or shows has all the rights of the person at the screen. On Linux it is also kept from gaining more,
      and its memory is limited. A Mac has a way to shut a program in (`sandbox-exec`), which its makers call out of
      date and advise against. A player runs in it without network and without writing files, but whether it then still
      reaches the screen and the sound has not been tried, so this version does not use it.
    - `sudo` on a Mac looks for a command in the folders of whoever types it first. If Homebrew is on the Mac, type the
      whole path with `sudo`, as in `sudo /opt/hermod/bin/hermod`.
    - Any program that runs as the person at the screen can end what plays or shows there, or put itself in its place
      while a loan begins, and would then receive what is sent. That is so on Linux too.
    - The firewall of a Mac lets in by program. Where it is on, Hermod has it let in `socat`, which then holds for
      whatever somebody on that Mac starts `socat` for, and not only for loans.
  - Whoever was given a stick to read can copy all that is on it, also what is hidden, and what a desktop moved into the
    stick's own trash folder and did not delete. Whoever may copy to it can fill it up.
  - A stick that a machine lends by its files is read by that machine's own system (its kernel), as when somebody
    plugs it in and opens it. A stick can be made to attack a fault there, and while it is lent, whoever borrows it
    decides when it is opened: put in only sticks that you would open there by hand. So only FAT and exFAT are read
    unless root says otherwise for that disk. Nothing on it is run. What reads the files is closed off from the
    machine, so a fault in that reaches the stick and not the machine's files; it still speaks to the machine's
    kernel, as every program does.
  - With `--whatever-it-is`, the kernel's own complaints about a damaged disk can name files on it in the system's log.
  - Whoever pulls a stick or a card out while somebody copies to it can damage what is on it, as with any stick. So that
    nothing meant for one card is written to another that is pushed in after it, that machine asks the reader ten times
    a second whether the card is there, stops the reader when it is not, and looks once more before it writes and before
    it says that a file is there. Two cards would have to be exchanged within about a tenth of a second to get past
    that.
  - While somebody at that machine has said `hermod mine`, a stick that it lends is theirs like any stick: their desktop
    can open it, and whoever sits there sees what others copied to it.
  - A stick is known by its port, its maker, its model and its serial number, and says the last three itself. Another of
    the same model that has no serial number of its own, in the same port, is taken for it. Of a card reader, whatever
    card is in it is lent, with the permissions that were given for an earlier one.
  - The machine that borrows never sees the stick, only files that its person asked for. What is in a file is whatever
    somebody put there: open it as you would a file that somebody sends you.
  - The account of the Hermod service at the machine that lends can ask for a stick or a scanner that was set up at any
    time, for writing too. To set one up is to trust it, as with a camera.
  - A scanner scans what lies on its glass, and nobody at its machine is told but by its sound.
  - What scans a page is a large program with a part for each make of scanner, and it reads what the scanner sends. It
    is closed off like what reads a stick, but it sees which USB devices are plugged into that machine, by their names.
  - Other accounts on the borrowing computer can see the command that a person types there, with the names in it, as
    with any command. After a copy that was cut short because the stick was pulled out, a part of it can be left on the
    stick, under a name that says so.
  - A storage device that is borrowed as a USB device (`hermod use`) is read by the borrowing machine like any stick
    that somebody plugs into it. Once let in, it is that machine's: its desktop may open it for whoever sits at the
    screen, not only for the borrower.
  - With `--whatever-it-is`, said both where the machine was set up and by the person who borrows, a machine takes USB
    devices of other kinds too, and then trusts the lending machine as if somebody had plugged the device in by hand.
  - A program on the borrowing machine that lets in new USB devices by itself (USBGuard with such a policy, for one)
    can let a borrowed device in before Hermod has looked at it.
  - The connection of a loan is encrypted between the two machines, and each lets in only the other. Whoever
    administers either machine can see what goes through it. Whoever runs the message server sees who borrows which
    device and when, and nothing of what is printed, played or shown.
- **A camera or a microphone.** What its owner trusts when one is set up, and what others can still learn:
  - **A Mac is stronger here than a Linux machine in these ways:** its camera and its microphone are lent only while
    their owner is logged in at the screen, and never with nobody there. macOS gives them to no program that this person
    has not allowed, and shows a mark of its own while one is used. The notice and the camera are held by one program,
    Hermod's helper: when that ends, both are gone.
  - **And weaker in these:**
    - On Linux, what reads the camera runs under an account that exists only meanwhile, and is closed off from the
      machine. On a Mac it runs in the owner's own session, with the owner's rights, because macOS gives a camera to
      nobody else. It has no code for a network and reads nothing that a borrower sends, but nothing outside it holds it
      to that.
    - What the owner allows, they allow to the helper, and any program that runs in their account can start it. Such a
      program could look through the camera without a permission of its own, for five minutes at a time, and then begin
      again. A notice is on the screen then too, which a click ends (`hermod mine` does not: it is no loan), and macOS
      shows its mark. While another window lies over a notice, nothing is sent, and after two seconds the helper ends;
      only the pointer may lie over it, and the lock and the screen saver while the screen is locked. Other programs
      cannot put parts of their own into the helper: it is signed so that macOS refuses that. The helper is root's to
      change, and nobody else's; in a folder of your own, where you try it by hand, it is yours.
    - The same holds for a recording of the screen, and there no notice of Hermod's is shown, only the mark of macOS: a
      program that runs in the account of somebody who allowed it can use the helper to see their screen and hear what
      plays. Whoever does not send their screen need not allow it.
    - What makes the connection of a loan is Homebrew's (see "Devices" above), and runs in the account of the Hermod
      service. Whoever can change Homebrew's programs on that Mac can do whatever that account can. So they can see and
      hear what is lent, and they can ask for the camera or the microphone themselves whenever its owner is at the
      screen, with the notice showing.
    - Which account of the Mac is the owner's is said by whoever sets it up, and Hermod cannot check it.
    - On a locked Mac the notice is under the lock or the screen saver, as on Linux. A microphone has no light.
    - Whoever holds a permission can tell from a refusal whether the owner is logged in at that Mac at that moment.
    - **A camera that is lent goes on being lent when another program begins to use it.** On Linux only one of the two
      can have it. On a Mac both can, and macOS does not tell Hermod: on a real Mac the helper went on sending from the
      camera while a video call used it too. So whoever has the camera then sees what it sees during the call. What
      tells the person is the notice, and a click on it ends the loan. Hermod asks macOS when a loan begins, and goes on
      asking; where macOS says that another program uses the device, or answers with an error, it is not lent, or the
      loan ends. That is no promise that macOS says so. For a microphone macOS has a way to say so from version 14.2 on,
      which was not tried with a real one.
    - The other accounts of that Mac can see in the list of running programs that something is lent, and not what, under
      which name or to whom.
  - Root on the machine can use the camera without Hermod. The account of the Hermod service there can open a camera
    that was set up for lending, at any time. To set one up is to trust both. Root on a machine where a person's key
    lies can sign as that person.
  - Whoever is given one can keep what they saw and heard.
  - Whoever runs the message server can read that a camera or microphone is asked for, by whom and under which name,
    and who has it; never what it sees or hears. Other accounts on the borrowing computer can see the command that
    a person types there.
  - Only whoever is logged in at the machine itself is told, not somebody who came over the network. On a locked
    screen the notice may be seen only after unlocking. With nobody logged in, only the camera's own light shows that
    it is on; a microphone has no light.
  - A camera is known by the port it is plugged into, its maker, its model and its serial number. Another of the same
    model in the same port cannot be told from it.
  - The service that reads the camera can read what every account of that machine may read. It can write only its own
    folder and temporary files of its own, and has no network and no other device. Hermod tries this on each machine,
    and again after a new kernel or version; where it does not hold, no camera is lent.
  - Whoever manages a machine can notice that a name is taken by something of somebody's own there, not what it is.
- **Names.** What a name is worth:
  - A confirmation says that somebody answered the code on the screen of whoever has the passphrase with the
    person's key: with the app, or by typing the code at the computer that has that key. Or it says that somebody at
    the computer with the key of the house typed the name and the PIN of the account in which the person's key was
    made. It does not say who held the phone or sat at the computer.
  - An invitation can be answered by whoever sees its picture first, also in a photograph. The code for somebody who
    is in the house already can be answered by whoever sees or hears it first, if the list calls the person of their
    key by that name. A page in a browser could read a picture with the phone's camera and keep the key. So the code
    is for that person only, the picture is scanned only in the app, and they are given no camera or microphone
    until their own phone or computer says that the house has confirmed them.
  - The other computers of the house carry an answer. They can hold it back or spoil it, and then nobody is
    confirmed; none of them can make one.
  - A phone is shown the house's records by the machine that serves the page. It checks each one itself, but it
    cannot see that one was taken back, and it can be kept from seeing a new one. So a phone that says nothing
    proves nothing.
  - Whoever else has somebody's first key or their 24 words is that person for the house, and so is whoever is root
    on the computer that has the key. A phone or computer says when its key came back from words, and the house
    then confirms it only if it had confirmed that key under that name before and has not put them out since; one
    that lies about it is not found out. Whoever is root where the passphrase is typed has the passphrase.
  - Somebody who has only the page in a browser cannot be confirmed, because no installed program holds their key.
    They need the app, or an account on a computer of the house.
  - Who is confirmed, and under what name, is no secret inside the house.
  - For everything but a camera and a microphone, what somebody is called who was let in without the house's key is
    said by whoever let them in, and a grant by name follows that. Give what matters to people whom the house has
    confirmed.
  - Names that look alike are treated as one name, for the alphabets and letters that `PROTOCOL.md` lists. No such
    list is complete.
- **Rooms.** A room is a container, and whoever administers its machine can see and change everything in it. Only the
  kernel keeps it apart from the machine: root inside the room is an unprivileged user on the machine, and the room
  reaches the internet but not the machine, the home network or another room. But a fault in the kernel that lets a
  program out of a container lets a guest out. Do not give rooms to people whom you would not let sit at that machine.
  What a room does on the internet is done from the address of the house, or of the machine's VPN; mail is not let out
  of it.
- **What a room is not kept from.** It may fill the machine's swap: its memory is limited, but Incus lets nobody limit
  swap in a place as restricted as the one where the rooms are. How fast it reads its disk and the network is not
  limited. It reaches the house's own address on the internet as any computer outside does, and a router that answers
  machines inside the home at that address answers a room too. It asks the machine to look up names: an answer that is
  an address at home is withheld, but a name that leads to an address of a VPN such as Tailscale is answered, though the
  room cannot reach that address.
- **The service that looks after the rooms.** The Hermod service has no rights of its own with Incus. In the place that
  the machine's owner sets aside for it in Incus, it can make rooms with limits and remove them, and nothing else: no
  port forward into a room, no folder of the machine in a room, and no room whose root is root on the machine. The port
  forwards are made by the machine's owner, one port of the machine led to each room's address. If the service were
  taken over, it could still change a room's own address, and so let two rooms reach each other; it could not change
  what the rooms' network reaches.
- **Rooms reached from outside the home.** A machine that gives rooms can be told a second address, for people who are
  not at home, and then leads the same ports to the rooms at that address too. Whoever reaches that address at such a
  port reaches the SSH server of a room, which accepts its person's key and nothing else. Who can reach that address is
  decided where the address comes from: in Tailscale, by whom the machine is shared with and for which ports. Hermod
  does not look at where somebody comes from, and neither can the room: Tailscale passes everybody on as the machine
  itself.
- **The first connection to a room.** The first time somebody comes into their room, the only thing that says that it is
  really theirs is the room's own key (its SSH host key) that `hermod room` showed them. Compare it with the key that
  SSH shows.
- **Graphics cards in rooms.** A card is taken back from a room by restarting the room, which ends what ran in it. While
  a room works on a card, models that were lent from that card make way, as they do for work of the person at the
  machine itself.
- **Opening a room from a phone.** A room is opened from a phone with a public SSH key that is entered there, and
  whoever holds that key gets into the room. The phone's signature stands in for the PIN. So whoever holds somebody's
  phone unlocked can have a room in their name, as they can say "mine" for a card. A phone cannot remove a
  room.
- **What a phone signs for the machine with the page.** That machine hands the phone what there is to sign. An app made
  with the library for phones signs only what belongs to something that its person has just chosen or asked. A request
  must say what the phone itself said, value for value, and goes only to the machine that was named. A line for the
  house's list must say, field for field, what the person read on the screen, and each is signed once. Who a person
  is, and which machine a name means, the app reads in lines of that list whose signatures it checks itself, down to
  the house's own key. If somebody who may let people in gave a person a false name for this phone alone, the app may
  not notice, but what it signs says that name and opens nothing. It cannot see what that machine keeps from it, nor
  that a line was taken back since. It does not check on which machine a program lives, which machines are asked when
  none is named, or what that machine adds of its own (which pairing, for how many days). The page in a browser makes
  none of these checks and signs what it is given.
- **A phone that lends its own model.** It lends it through the machine that serves it the page. A phone has no copy of
  the house list, so that machine makes the check for it: it decides by the list who is let in, and it reads every
  question and every answer on the way, as the machine that runs the message server does. It keeps neither. The model is
  its person's to give, a question reaches the phone only if it names the phone as that person's, and the phone lends
  only while its app is open on the screen with lending switched on. But the phone cannot tell who asks: if the machine
  with the page were taken over, it could hand the phone anybody's questions for as long as the phone lends. It would
  get the answers, and nothing else of the phone.
- **What lending from a phone tells others.** While a phone lends, every machine of the house hears that this person's
  phone has a model to lend, and so that its app is open now. What the phone's own system keeps of what its model is
  asked is for that system to say, not for Hermod.
- **A phone that somebody else holds while it is unlocked.** `hermod phone remove` ends what it may do. Somebody who was
  invited with a phone and has no other holds on that phone the key that is their identity in the house: for that phone,
  `hermod put-out Kim --lost` ends what it may do.
