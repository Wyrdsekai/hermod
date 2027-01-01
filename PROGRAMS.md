# Programs in a house

A program can be a member of a house, as a person is: an AI agent, a script that runs each night, a service that the
people of the house use. It has a key and a name of its own. It may use what it was given and nothing else, and what
it does is recorded under its own name. This document says what a program can ask of the `hermod` service on its
machine, and in which form. It is for whoever writes such a program, in any language. The everyday words (house,
machine, person, lend, the page, PIN, passphrase, the 24 words) are explained in the table "Words used here" in
`README.md`.

In short:

- **A program needs a key and an address.** Every machine of the house runs `hermod`. A program speaks only with the
  `hermod` on its own machine, over HTTP at a local address ("the address", below), and that `hermod` speaks to the
  other machines for it. So a program needs none of what the machines say to each other; that is in `PROTOCOL.md`.
  Every request carries the program's key, and the key says which program is asking.
- **A program belongs to a person, or to the house.** A person can add a program of their own, and it leaves the
  house with them. A program of the house belongs to nobody and stays when people come and go.
- **A program may use only what it was given.** Like a person, it starts with nothing. It is given things with grants.
  A grant is a signed permission: who may use what, how much, at which hours and until when. The machine that is asked
  checks the grants on every request, and may refuse.
- **A program cannot change the house by itself.** It signs nothing. When it wants something that only a person can
  do, such as giving somebody a permission or putting somebody into a group, it *proposes* it. The proposal waits
  until a person who could do it reads it and says yes or no. Nothing happens until they do.

The sections, in order: who a program belongs to; the address, and asking a model there; what a program of the house
may ask; answering the people of the house; leaving people notes and questions; the other questions that a program
can ask at the address, with the house's list; the tools for AI agents (`hermod mcp`); and proposing.

## Who a program belongs to

A program belongs either to one person or to the house. That decides who adds it, where it runs, and to whom its
proposals go.

**A person's own program.** A person adds it under a name, in their own account on a machine:

```bash
hermod program add reader                   # somebody who may let people in; signed with their PIN
hermod program key reader                   # a key for the address below, shown once
```

It belongs to that person: what it proposes waits for them, and when they leave the house, it leaves with them.

**A program of the house.** It belongs to nobody. It is let in with the house's own key, which takes the house's
passphrase. It runs in an operating-system account of its own on its machine, an account in which nothing else runs:

```bash
hermod program add library --house          # on this machine, in the account 'library'
hermod program add library --house --account books --on tank    # on a machine that was installed from here
hermod program key                          # typed in that account, by the program: its key for the address
```

That account is made by whoever installs the program; `hermod` does not make it. The program stays in the house when
whoever added it leaves. What it proposes waits for whoever could give it: the owner of the thing, and whoever
manages it.

Its key is derived from the house's 24 words (the secret that the house was made from) and its name. So the same
command, typed on another machine by somebody who has the house's passphrase there, makes it the same program again,
with everything that it was given. It also means that whoever holds the house's 24 words can act as any program of
the house.

Either kind is bound to one machine, the one it lives on, and asks only from there. A copy of its key is of no use
anywhere else.

Like a person, a program may use nothing until somebody gives it something:
`hermod allow library models --tokens 100000`.

## The address

The address is where a program asks for everything: a small HTTP server that `hermod` runs on the machine where the
program lives. It can be reached from that machine only:

```
http://127.0.0.1:4220/v1
```

Every request carries the program's key: `Authorization: Bearer hermod-…`. The key says which program asks. It is
shown only once, when it is made, and asking for a new one makes the old one stop working.

Two requests are in the form that most model servers use (OpenAI-compatible):

| request | what it does |
|---|---|
| `GET /v1/models` | the models that this program may use and that some machine has now, in the form that model servers have |
| `POST /v1/chat/completions` | a chat request as model servers commonly take it; the answer in the same form |

A chat request is answered by whichever machine of the house has the model free. Of the request, only what shapes the
answer is passed on (`messages`, `tools`, `tool_choice`, `parallel_tool_calls`, `response_format`, `temperature`,
`top_p`, `top_k`, `min_p`, `seed`, `stop`, the penalties, `chat_template_kwargs`, `reasoning_effort`), and nothing
else. A picture or other media must come inside the request as data, never as an address to fetch, whether the media
field holds the address itself or an object with a `url`. `max_tokens` is the most that the model may write. Until the
answer says how many tokens it really took, `max_tokens` is what counts against a limit; without it, 4096.

A chat request may be 4 MiB (4,194,304 bytes) as sent to this address. A question to the house itself, under
`/v1/house/`, keeps the smaller limit of 700,000 bytes. At most two large chat requests (over 700,000 bytes) run on one
machine at once, and one program has at most one of them; ordinary smaller chats do not use those two places. A large
chat that cannot have a place is refused with 429 rather than put in a queue.

With `stream`, the answer comes piece by piece as the model writes it, in the chunks that this form has. Each chunk is
passed on as the machine with the model signed it and sent it. The last one has `finish_reason`; after it comes
`usage`, if `stream_options` asks for it, and then `[DONE]`. Between two machines of a house the first piece arrives
a few thousandths of a second after the model wrote its first word.

A refusal comes as an ordinary error answer, with its status number (below), before any chunk is sent. Once something
was sent, a request that fails is not asked again at another machine: the stream ends with an `error`. A model that a
phone lends answers in one piece at the end. Closing the connection stops the model.

When there is no answer, the HTTP status says why, and the body says it in words, as `{"error": {"message", "type",
"code"}}`:

| status | why |
|---|---|
| 400 | the request is not a valid request |
| 401 | no key, or not the key of a program of this machine |
| 404 | there is no model of that name in the house now that this program may use |
| 413 | a chat request is larger than 4 MiB, a house question is larger than 700,000 bytes, or the signed request does not fit the connected message server; for the last, upgrade every carrier |
| 429 | a limit in one of its grants is reached, or the large-chat places above are full |
| 502 | a model was asked, and the request failed on the way |
| 503 | every machine that has the model is lending it to somebody else or using it itself just now; it was tried for a minute |

Nothing is put in a queue. A program that wants an answer later asks again.

## What a program may ask of the house

Besides asking a model, a program may look at the house and, if it is a program of the house, do some things in it.
This section says what each kind may do, and which grant it needs for each.

A program in somebody's account cannot be told apart from anything else that runs in that account. So it may look at
what is free, ask a model or another program, propose, and leave a note or a question for a person who has allowed it
to (see "Telling people something, and asking them"), and no more, whatever it is given.

A program of the house has an account to itself, and may ask more, under one rule: **it is never treated as somebody
who sits at its machine.** A person at the keyboard may look at that machine and say "mine" (keep its graphics cards
for themselves) just because they are there. A program gets nothing from being there. Everything it asks goes to the
machine in question as a request in the program's own name, also when that is its own machine. That machine checks
the request as it checks every request (`PROTOCOL.md` calls this check the door): it lets the program in only by what
it was given, as it would anybody; it writes the request into its record of requests under the program's name; and it
refuses the program again as soon as what it was given is taken back. So what a program may do is in the house's list,
where everybody can read it, and nowhere else.

| to | it needs a grant for | for example |
|---|---|---|
| look at a machine, say "mine" there and give the cards back, wake another machine from it | that machine's hand (the service through which a machine is looked after) | `hermod allow library tank/hand` |
| keep backup copies of its folders, fetch them back, have them compared with the originals | space on the machine that keeps them | `hermod allow library tank/storage --up-to 50G` |
| have a room (a closed-off space on a machine for its own programs), with a card if it may use the machine's cards | rooms | `hermod allow library tank/rooms` |
| register a device of its own for synced folders, and sync a folder that somebody shared with it | space, and that person's grant for the folder | |
| borrow a device that a machine lends: print, scan, play sound, show a film, read a USB stick, use what is plugged into it | that device, by its name | `hermod allow library tv/bigscreen` |
| copy files to a USB stick that a machine lends | that stick, by its name, with `--write` | `hermod allow library north/stick --write` |
| read the house's list | the list | `hermod allow library list` |
| have a machine update itself, and restart | that machine's upkeep, where upkeep was switched on | `hermod allow library tank/upkeep` |

**Upkeep.** A machine updates itself and restarts when it is asked, if somebody who runs it has switched that on there
(`hermod upkeep tank`, at a computer). This is for a house whose machines cannot all be reached from one computer.
Upkeep takes a grant of its own. A grant for the machine's hand does not include it, and neither does a grant for
"every service" of a machine or for "everything": the grant has to name it, as `tank/upkeep`, or as `upkeep` for every
machine that was told to do this. The hours and limits of that grant are the ones that apply. Whoever manages what the
machine lends needs no grant for it.

An update brings what is on the machine already up to date. A package that a newer version needs and that is not
there yet is installed with it, from the package archives that the machine uses. Nothing is removed: a package that
could only be updated by removing another is left as it is. Unless the request says `all`, these are left out: the
kernel and what the machine starts (boots) from, the drivers of its graphics cards and what computes on them, docker
and what rooms run in, systemd, and what the machine is reached by; and so is any update that would bring one of them
with it.

A program is refused where it would end somebody's work. It may not restart a machine, or update all of it (with `all`),
while something runs on its cards, a room runs there, another request is being answered there, or somebody has just said
"mine" for it. This is checked when the program asks, and once more just before anything would be ended. A person is
not refused; work that runs on the cards is given its notice (a short time to finish) first. Whatever somebody said
"mine" for stays theirs through it.

A request only starts the work. A machine does one such thing at a time: a second request while the first still runs
is refused, and the refusal says what runs. How it went is shown by the machine's `updates`; from the moment that a
request is started, what `updates` shows is about that request.

**Devices.** A program of the house borrows a device as a person does (`hermod print`, `hermod play`, `hermod show`,
`hermod files`, `hermod fetch`, `hermod put`, `hermod scan`, `hermod use`), and is not asked for a PIN. The grant has to
name the device: a grant for everything that a machine lends does not include its devices. A program cannot ask for a
USB device of a kind that is not taken by default (`--whatever-it-is`); only a person says that. A program may propose
that it be given a stick to read. It cannot propose that it may copy to it: a person gives that of their own accord,
with `--write`, at a computer. Whoever is at the machine that lends takes a device back with `hermod mine`, also from a
program.

A program can also speak with a stick or a scanner itself, without `hermod fetch` and the like. It borrows the device
with `hermod use`, and then asks `devices` at the address (`POST /v1/house/devices`, see "Asking the house at the
address"). Under `borrowed`, the answer has for each device `way`: the path of a socket on this machine, at which the
device answers. `PROTOCOL.md`, §9, says what is asked and answered there.

**A camera or a microphone.** A program of the house can be given one, by the person it belongs to and by nobody
else: `hermod allow library tank/eye --for 1d`, always with how long. A program asks for it by proposing, and that
person signs or does not; a program is not told whether there is such a camera. It then uses it like a person:
`hermod see eye --on tank --into <file>` gives an MPEG transport stream with H.264 and no sound, and
`hermod hear ear --on tank --into <file>` raw sound (16 bits, two channels, 48000 times a second). A program in
somebody's account is never given one. Whoever gives a program a microphone lets anybody in that room speak to it.

A program may see what it has used without a grant. What takes a person's PIN stays with a person: removing copies,
and taking a room or a folder away. And a program signs nothing into the house's list; it proposes.

The key that locks a program's backup copies is derived from the house's 24 words and the program's name, as its key
is, so the copies can be opened again on another machine.

In its account, the `hermod` command works for the program as it does for a person, within the limits above:
`hermod keep <folder>`, `hermod back`, `hermod look tank`, `hermod room --open --key …`. A person's copies are made
each day while they are logged in. Nobody logs into a program's account, so a program says `hermod keep --now` when
it wants its copies made.

## Answering the people of the house

A program of the house can be talked with: from the page for phones and the apps, from the command line (`hermod say
library "…"`), and by another program. It needs no address of its own and runs no server. Instead it asks at the
address for something to answer, and it is available to answer for as long as it keeps asking. Each of these is a
request `POST /v1/house/<what>`, as described under "Asking the house at the address"; the middle column says what is
sent with it:

| `<what>` | sent with it | the answer |
|---|---|---|
| `serve` | nothing; or `stop` | `serving`; and when somebody has said something, `question`: `id`, `person`, `key`, `machine`, and `text` or `frame` |
| `answer` | `id`; and `text`, `page`, or both; or `failed`, why not; or `piece`, the next part of what was written | `taken`: whether somebody still waited for it |
| `say` | `program`, and `text` | what that program answered: `text`, `page` |

(`tell` and `told`, for notes and questions, are in the next section.)

A `serve` request is held open for twenty seconds while there is nothing to answer, and then answers without a
`question`; the program asks again. A program that has not asked for a minute is taken to be gone, and nobody is shown
it any more. At most eight questions can wait for one program or be with it unanswered at once. Each must be answered
within a hundred seconds. What is said to the program and what it answers are at most 200 KB each way.

**Who asks** comes with every question. It is filled in by the machine that checked the request and let it in, and is
never taken from what the asker said: `person` is their id in the house, `key` the id of the key of theirs that
signed (a phone's or a computer's), and `machine` the machine that the question came from. When a program asks,
`person` is that program. Names and groups are in the house's list.

Who may talk with a program is decided by grants, as for anything that a machine of the house offers: `hermod allow
Kim program:library`. Somebody who was not allowed does not see the program on their phone, and is refused; so is
somebody who was put out of the house. The program may still say no to anybody, with `failed`; the person is shown
its words as the program's own.

`text` is words for a person to read. `page` is a page of the program's own. `frame` is what that page said to its
program.

A `question` with `pieces` comes from somebody who wants to read the answer while it is being written. Send `answer`
with `piece` each time there is more written, and end with `answer` and the whole `text`, as always. On a phone the
pieces are shown as they come, and the whole text then takes their place. For a question without `pieces` they are
dropped, so a program need not check before it sends them.

### A page of its own

A program may answer with `page`: a whole page of HTML, sent in one piece, as text. A phone shows it under a bar that
says whose page it is, in a part of the screen that the page cannot leave. It is the program's page and not the
house's, so it is shut in:

- It loads nothing from anywhere. Its scripts, styles and pictures are those written into it: `<script>`, `<style>`,
  and `data:` for a picture. It cannot fetch, open a socket, send a form, open a window or go to another address.
- It can reach nothing of the house's: not the phone's key, and nothing that the house's page for phones keeps.
- Whenever the house asks a person to sign something, or for their PIN, it asks outside the program's page, and never
  while that page is shown. The bar says so. A page can still draw a button that says "Sign"; nothing is signed by it.

The page speaks to its program, and to nobody else, through one function that the phone puts into it:

```js
const answer = await house.say('open 3');
```

The program is then asked a question that has `frame` where another has `text`: what the page said, at most 100 KB,
with who is at the phone, as with every question. The `text` of its answer is what `house.say` gives back, and
`failed` makes `house.say` throw an error. An answer with a `page` replaces the page that is shown. A page says one
thing at a time: it can have only one `house.say` waiting for an answer.

A program's page is shown on the page for phones and in both apps. `hermod say` prints the `text` and says that there
is a page, and another program is handed `page` as it was written.

## Telling people something, and asking them

A program can leave a person a note, and ask them a question with a few answers to choose from. Both wait on the
machine where the program lives until that person opens the page for phones or an app, or types `hermod told`.
Nothing is sent to anybody, and no phone is made to ring.

**Whose permission.** Only that person's own; nobody can give it for them: `hermod allow library notices --times 5`,
typed by them or signed on their phone. It reads "library may tell Kim things and ask them questions, 5 times a day".
A program asks for it by proposing it to that one person: `propose` with `who`, itself; `what`, `notices`; `times`;
and `to`, the person (see "Proposing"). Without it, a program tells that person nothing, whatever else the house
allows it.

| `<what>` | sent with it | the answer |
|---|---|---|
| `tell` | `to`, a person or a group; `text`; `opens`; and for a question `answers` | `told`: for each person who was told, `id` and `person`; `not`: who was not, and `why` |
| `told` | `id`; and `wait`, to be held for up to twenty-five seconds while it still waits | `person`; and `waiting`, or `done`, or `answered` with `answer`, `key`, `at`, `signed` and `signature` |

`text` is plain words, 500 characters at most: no markup, and nothing in it but letters, digits, spaces, punctuation
and other symbols, and new lines. `answers` are two to four, separated by commas, each one line of 40 characters at
most. `opens` is up to 200 characters that are said to the program as if from its own page (`frame`) when the person
opens the note; answer that with a `page`, and the note leads into that page. At most twenty notes and questions
from one program wait for one person. A note is `done` when its person has dismissed it, and so is a question that
they dismissed without answering. Everything is kept for a week and then forgotten.

On a phone, a note and a question are shown under the program's name and the words "In its own words, not the
house's", in a colour and a frame that nothing of the house's own has. Before an answer is signed it is shown once
more, and never in the place where the house asks its person to sign something.

**The answer, signed.** A person answers on their phone, or with `hermod answer` and their PIN. Their key signs the
bytes below, and nothing in the house changes by it. Each of the first ten is a text: its length in four bytes,
highest byte first, and then the text in UTF-8.

| bytes | |
|---|---|
| `hermod/3`, `answer` | so that it can be taken for nothing else |
| the house's id, the program's id, the person's id | |
| the id of the key that signs | a phone's, or the one on a computer |
| the question's `id` | |
| the `text` | as the program said it, without spaces at its ends |
| the answers | joined by new lines |
| the answer chosen | |
| the moment | eight bytes: milliseconds since 1970 |

The program is handed these bytes as `signed` and the signature as `signature`, both in base 64, with `key` and `at`.
The machine has checked them before it accepted the answer. A program that wants a yes that it can show to others
afterwards checks them itself, against the key with that id in the house's list (`list`: `people`, `keys`, `key`).
That key is an Ed25519 public key in the usual form (X.509 SPKI, the standard way of writing down a public key), in
base 64:

```bash
{ echo "-----BEGIN PUBLIC KEY-----"; echo "$key"; echo "-----END PUBLIC KEY-----"; } > key.pem
openssl pkeyutl -verify -pubin -inkey key.pem -rawin -in signed -sigfile signature
```

## Asking the house at the address

Besides asking a model, a program asks the house its questions at one more path:

```
POST http://127.0.0.1:4220/v1/house/<what>
```

with the program's key, and with what is sent with it as one JSON object whose values are texts, or with nothing. The
answer is a JSON object. When the program is not allowed, the status is 403, with the reason in words; for what a
program cannot ask at all, it is 404.

| `<what>` | sent with it | the answer |
|---|---|---|
| `me` | | `person`, the program's id in the house; `house`, the house's id |
| `can` | | `lines`: each grant that it has, with `id` (the first digits, by which it is taken back) and `text`, a sentence |
| `list` | `since`, the `mark` of an earlier answer | the house's list, below |
| `look` | `machine`, or this one | `text`: load, memory, disk, cards, what is attached; sizes and kinds, no names of what runs |
| `mine` | `machine`; `minutes`, or `release` | `text`: the machine's cards are kept for the house, or given back |
| `wake` | `machine`, the name it is known by | `text`: from which machines it was called |
| `update` | `machine`; and `"all": "yes"` for the kernel, the drivers and their like too | `text`: that it was started; `updates` says how it went |
| `restart` | `machine` | `text`: that it was started |
| `used` | `days`, 31 if not said | `used`: by person and machine, tokens, requests, and how long rooms ran |
| `propose` | `who`, `what`, and what `hermod allow` takes | `text`, and `number` |
| `proposed` | nothing | `proposed`: each of its proposals of the last week, with `number`, `change`, `at`, and `became` |

`status`, `models`, `updates`, `kept`, `keep-open`, `folders` and `room` are answered as the command of that name
answers, and their form may still change.

### The house's list

The house's list is the record of who belongs to the house and who may do what. Every machine keeps a copy. A program
is given it if it was allowed to read it, or if it manages the people of the house:

- `house`: `id`, `name`, `zone` (its time zone).
- `people`: each with `id`, `name`, `until`; `keys`, each with `id` and `key` (the public key: its 44 bytes, in
  base64), the first being the one that their id is made from, the others with the `name` of the phone or machine and
  `until`; and `groups`, the groups of the house that they are in. A program has `program`, `livesOn` (a machine's
  id) and `ofTheHouse`.
- `groups`: each with `name`, `of` (whose group: the house's id or a person's) and `members`, ids.
- `machines`: each with `id`, `name`, `of`, `carrier` (whether it runs the message program).
- `grants`: each that is valid now, with `id`, `of` (whose things), `by` (in whose name it was signed), `from`,
  `until`, `who` (`person`, or `group` and `of`, or `everyone`), `on` (`everything`, or `people`, or `group`, or
  `offers` with `kind`, `what`, `machine`, `offer` where given, or `data`), `may`, `limits`, `when`, and `says`, the
  same in a sentence. An offer is one thing that a machine lends, such as a card or a model; `data` is somebody's
  private data.
- `mark` (to send back as `since`), `at` (when it answered), and `heard`: when this machine last heard another.

Nobody's private data is named: the list shows that somebody gave others the use of something of their own, and not
what it is called. Nothing of what was used is in it.

To hear of a change, ask again with `since`: the request is held until the list changes, or for twenty-five seconds,
and then answers `{"same": true, "mark"}`. A machine's list is what it heard from the others. A machine that hears none
of the others answers with the list as it last had it, and does not know of a revocation (a record that ends a key or
a grant early) that did not reach it: `heard` says how old its information may be.

## For agents: `hermod mcp`

An AI agent that speaks the Model Context Protocol (MCP) starts `hermod mcp <name>` as its tool server, and has these
tools, which act as the program of that name:

| tool | what it does |
|---|---|
| `house_status` | every machine that is there, and the state of what it lends that this program may use |
| `what_may_i_do` | everything it may use, in sentences, each with the reason |
| `house_updates` | which updates wait on the machines that it may ask, and whether a restart is due |
| `ask_model` | have a model of the house answer a question |
| `ask_program` | say something to a program of the house that answers, as itself |
| `my_proposals` | what became of what it proposed in the last week: waits, signed, done, put away (declined) |
| `propose_access` | propose that somebody may use something |
| `propose_change` | propose something else that a person could do, as under "Proposing" |

## Proposing

A program signs nothing in a house, and changes nothing in it. Instead it proposes: it asks for something that needs
a person's signature, or that only a person may do. A person who could do it reads what it would be, in the house's
own words and not the program's, and signs it or does it, or declines. Until then nothing has changed.

`propose` at the address (`POST /v1/house/propose`), with `change` and what goes with it:

| `change` | sent with it | what a person does with it |
|---|---|---|
| `allow`, or none | `who`, `what`, `when`, `for`, `tokens`, `from`, `times`: what `hermod allow` takes | signs, on a phone or at a computer |
| `stop` | `id`, the digits in front of a grant or of a membership of a group | signs |
| `group-add`, `group-remove` | `group`, `person` | signs |
| `put-out` | `person` | signs |
| `invite` | `name`, `groups`, `for` | shows the invitation to whoever it is for |
| `renew` | `within`, such as `31d`: what ends within so long is renewed | signs, at a computer |
| `update` | `machine`; `all` for the kernel and drivers too | has it done: from their phone, where that machine does it for itself; else at a computer |
| `restart` | `machine` | the same |

A change to the house's list is signed by a person, with whatever that change asks of them. Updating a machine and
restarting it are not signed into the list: they are simply done. Where the machine was told to do that for itself
("Upkeep", above) and the person was given that machine's upkeep, their phone asks the machine, and the machine checks
the request as it checks every request. Where not, a person does it from a computer, with their own way into that
machine, and a phone shows the proposal and says so.

**What became of it.** `propose` answers with the proposal's `number`, and `proposed` tells what became of each in
the last week: `waits`, nobody has answered it yet; `signed`, by somebody who could; `done`, for a change for which
nothing is signed; or `put away`, declined. It does not say by whom. A number belongs to one proposal for that week,
and is given to no other. A program of the house that wants to know whether a change holds reads the house's list.

What somebody's own program proposes waits for them. What a program of the house proposes waits for whoever could do
it: whoever owns the thing or manages it, and for a machine whoever manages what it lends. With `to`, a person's
name, it waits for that one person and nobody else: what each person gives of their own, such as permission to tell
them things, is proposed to each. They see it on their phone and with `hermod proposals`; `hermod yes <number>` signs
it or does it, and `hermod no <number>` declines it. A proposal waits for a week, at most twenty of one program at a
time, on the machine where the program lives; while that machine is off, nobody sees it. A proposal that nobody could
do any more is shown to nobody, and ends when its week is over.
