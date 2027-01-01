# The Hermod protocol

Version 3. The Java classes in `org.wyrdsekai.hermod` and this document say the same thing; where they differ, one of
them has a bug. The test `TheSignedBytesAreWhatTheDocumentSays` builds the signed bytes of every message that those
classes sign a second time, from this document alone, and checks that the classes produce the same bytes.

Version 3 does not talk to version 2. It has its own subjects (the names under which messages travel on the message
server, §7), so both can run on one message server without disturbing each other.

## How to read this document

This document is for programmers: whoever writes Hermod again in another language, writes another transport (another
way to carry the messages between machines), or checks the Java classes against it. It assumes that you have read
`README.md`, which says what Hermod does and explains its everyday words. A program that only uses a house needs
`PROGRAMS.md`, not this.

The parts, in order:

- §0: the seven rules that everything else follows.
- "Words": the words of this document, and what each one means here.
- "Keys, ids and signed bytes": how keys are written, how ids are made, and how the bytes that a signature covers are
  laid out.
- §1: the house list, the signed records that say who belongs to the house, who owns what and who may do what; and
  how the copies on the machines are kept the same.
- §2: announcements, by which each machine says what it lends.
- §3: how the machine that asks chooses where to send a request.
- §4: requests: what one holds, how the machine that receives it decides, and how use is counted.
- §5: answers, pieces of answers, and cancel messages.
- §6: the tests that a new implementation or transport must pass.
- §7: the reference transport, JSON over NATS.
- §8: what a phone and the machine that serves it the page say to each other over HTTPS.
- §9: devices: how one is offered and asked for, and what is asked and answered over the connection of a loan with
  storage and with a scanner.

Where this document gives the bytes that a signature or a hash covers, it lists the fields in order, in the form that
"Keys, ids and signed bytes" describes. Most such lists follow the words **Signed bytes**. The others are given in a
sentence where they are needed: the id of an act (§1, "A record"), the proof of a further key (§1, `key`, and §8,
"Pairing"), the id of a revocation (§1, "Revoking"), and in §8 what a phone signs when it asks and when it answers a
question.

## §0 Invariants

Seven rules that hold everywhere in the protocol. Many rules further on exist to keep one of these.

1. **No centre.** Every machine holds its own copy of the house list and its own table of offers, and chooses for its
   own requests. A message server may carry. It does not decide.
   The table of offers is what a machine has heard in the others' announcements (§2). A message server passes
   messages between machines, and decides nothing about them.
2. **The machine that does the work decides.** Choosing where to send a request is a proposal. The machine that
   receives it checks everything again, and may refuse. A refusal is normal traffic, not an error.
   So the receiving machine makes every check of §4 itself, whatever the sender checked before.
3. **Everything has an owner, and only the owner gives.** The house owns its machines and what they offer. A person
   owns their private data, their groups, and a machine they brought. Nobody stands above an owner: the house key
   cannot open somebody's data.
   (Somebody whom the owner lets manage a thing gives in the owner's name: §1, "Managing".)
4. **Deny by default.** What no grant allows is refused, and the refusal says why. Grants only allow; nothing forbids.
   A grant is a signed permission (§1). Since no record forbids anything, the way to allow somebody less is to give
   them less.
5. **What counts is worked out when it is used**, not when it was signed.
   A record, a key or a person "counts" when it is valid now. Whether it is valid is decided each time it is used,
   from the house list as it is at that moment: a record that was valid when it was signed is not valid later if, for
   example, it was revoked since, or its signer may no longer make it.
6. **Everything is signed by the one who says it**: records, announcements, requests, answers and cancel messages.
   Where a message came from proves nothing.
   So a machine checks the signature of every record, announcement, request, answer and cancel message that it
   receives, and never believes one because of the subject it came on, the connection, or the machine that passed it
   on.
7. **Availability, not presence.** Hermod says whether a machine and what it lends are available. It never says who is
   there or what they are doing, and "busy" gives no reason. Transports must not carry presence on these subjects.
   A transport is the way the messages travel, such as NATS (§7). Presence is whether somebody is online or at a
   machine: a transport must not use Hermod's subjects to tell that.

## Words

This document uses the everyday words of `README.md`, and some of its own. Each word below is used in the sense given
here; "the house" also has a narrower sense in §2, "States", which is explained there.

| Word | What it means |
|---|---|
| **house** | A household as Hermod knows it: one owner's set of machines, the people who belong to it, and the key that stands for it. |
| **house key** | The key that stands for the house. It signs what only the house may sign. |
| **machine** | A computer in the house: anything that runs Hermod. |
| **person** | Somebody who belongs to the house. Each person has their own key, so Hermod always knows who is asking. A program is a person with its own key. |
| **program** | A script or an AI agent that takes part in the house under a name of its own. To this protocol it is a person whose record names the machine it runs on (`livesOn`, §1). |
| **group** | Some people under one name. It belongs to the house or to a person. |
| **owner** | Whom a thing belongs to: the house or a person. Only the owner gives others the use of it. |
| **lend** | A machine lends something when it makes it available to the others. |
| **offer** | One thing a machine lends: a model, a service, a card (a graphics card), storage, or a kind of your own. |
| **private data** | Data of one person, whoever owns the machine it is on. |
| **grant** | A signed permission: somebody may do something with some things. `README.md` calls it a permission. A loan is a grant that ends soon. |
| **manage** | To be allowed to give others the use of something, in its owner's name: grants for it; for a group, who is in it (`membership` records); for the `people` of the house, who belongs (`person` and `invitation` records). See §1, "Managing". Whoever may do that is a manager of it. |
| **record** | One signed statement in the house list, such as "this machine belongs to the house" or "this group may use that card". |
| **house list** | All the records of one house. Every machine keeps its own copy (§1). |
| **further key** | Another key of a person, for another device of theirs, such as a phone (§1, `key`). |
| **let in** | To make somebody a person of the house, by signing a `person` record for them. |
| **valid** | A record, a key or a person is valid when it may be acted on now. Rule 5 of §0, and the code, say that it **counts**. |
| **revoke** | To take a record or a key back, with a signed `revocation` record (§1, "Revoking"). |
| **announcement** | What a machine says every 30 seconds: what it lends, and whether that is free (§2). |
| **request** | What one machine sends another to have work done, signed by the person who asks and by the machine it comes from (§4). The code calls it an envelope (`envelopeId`). |
| **task** | What a request asks to be done: its type, such as `inference.chat`, and its params. |
| **answer** | The signed reply to a request (§5). |
| **the door** | The checks that the machine that does the work makes on every request before it does anything (§4). The subject on which a machine receives requests is named after it. |
| **message server** | The program through which the machines talk to each other; `README.md` calls it the message program. In the reference transport (§7) it is NATS. |
| **carrier** | A machine that runs a message server for the house (§1, `machine`). |
| **the page** | A web page for phones, which one machine of the house serves. That machine is **the machine with the page** (§8). |
| **phone** | A phone that holds a key of a person. It is not a machine of the house (§8). |
| **PIN** | A short number of a person's own, for everyday changes. |
| **24 words** | Shown once when somebody makes the house or joins it with only a phone; the only way back if a computer or phone is lost. §8 says how they are made. |

The permissions work like the owners, groups and access lists of file servers and shared documents, with three
differences: there is no superuser, an entry only allows and never forbids, and a group cannot contain another group.

## Keys, ids and signed bytes

How keys are written, how every id is made, and how the bytes that a signature covers are laid out. Everything that is
signed in this document follows these rules.

Every key is Ed25519. A public key travels as its 44 bytes of X.509 SPKI (SubjectPublicKeyInfo, the standard form that
holds a public key together with the name of its algorithm), and no other encoding of it is accepted. Also refused: a
key that is a point of small order, or whose y coordinate is not below 2^255 - 19. Under such a "key", one fixed
signature is good for any message, so anybody could sign as whoever was approved with it.

The **id** of a house, a machine, a person or a further key is the SHA-256 of its public key's SPKI bytes, as 64
lowercase hex digits. The id of any other record is a hash of what it says (§1 says how), in the same form.
An offer and a request have a random 128-bit id, as 32 lowercase hex digits.

A signature covers a sequence of fields. Each field is written as one of these:

- a **text** or **bytes**: the length in 4 bytes, then the bytes; text is UTF-8;
- a **number**: 8 bytes. A **moment** (a point in time) is a number, the milliseconds since 1970. Yes is 1 and no is 0;
- a **count**: 4 bytes;
- a **list**: a count, then each text;
- a **hash**: the 32 bytes of the SHA-256 of a text in UTF-8, written as bytes. Used where a field may be large.

Lengths, counts and numbers are big-endian. The first two fields are always the text `hermod/3` and a text that names
the kind of message, so a signature on one kind is never good for another. Software that uses these rules to sign
messages of its own must name their kind with a text that this document does not use. `page` is taken: it is the kind
of what a phone asks of the machine that serves it the page (§8). Where fields are "in order of name", the order is by
UTF-16 code unit, which for ASCII names is alphabetical.

## §1 The house list

The house list says who belongs to the house, who owns what, and who may do what. It is a list of signed records.
Every machine of the house holds a copy, and a copy can come from anywhere, because each record is checked by its
signature and by the rules below. A machine is given two things from outside the list, and believes them without
checking: the house's public key, and whose machine it is.

### A record

Every record, of any type, has these fields.

| field | |
|---|---|
| `version` | 3 |
| `type` | what kind of record it is; see "The types" below |
| `houseId` | the house |
| `id` | the record's own id |
| `signerId` | the id of the key that signed it |
| `inNameOf` | in whose name it is signed: the id of the house or of a person |
| `signedAt` | a moment |
| `since` | a moment, not later than `signedAt`: since when this record, or what it renews, has been valid without a break |
| `validForSeconds` | how long it lasts from `signedAt`; 0 means it has no end |
| `body` | what it says: a map from a field's name to a list of texts |
| `signature` | |

**Signed bytes**: `hermod/3`, `record`, number `version`, texts `type`, `houseId`, `id`, `signerId`, `inNameOf`,
moments `signedAt`, `since`, number `validForSeconds`, count of body fields, then for each in order of name: text
name, list of values.

The **mark** of a record is the SHA-256, in hex, of its signed bytes followed by its signature. It tells one version
of a record from another.

Records are of two sorts:

- **About a key**: `house`, `machine`, `person`. The record's id is the id of the key it is about (above), and a newer
  record takes the place of an older one with the same `signerId` and `inNameOf`.
- **An act**: `key`, `grant`, `membership`, `invitation`. An act records that something was given once. Its id is the
  SHA-256, in hex, of the same fields as the signed bytes, with `id of a record` in place of `record` and an empty
  `id`. So an act never changes. To change what it says, revoke it and sign another.

**In whose name.** The house key signs in the name of the house, and nothing else does. A person signs in their own
name: either with the key their id is made from, whose id is then both `signerId` and `inNameOf`, or with a further
key that is theirs. Everything that a key signs names the one in whose name it is signed (`inNameOf` in a record,
`personId` in a request, `person` in what a phone signs, §8), so nobody has to work out from a key whom it speaks for.
A phone that passes to another person speaks for its new owner only where what it signs names them, and only while
they have a valid `key` record for it; for the old owner it speaks not at all once they have given its key up (see
"Revoking").

### The types

What each type of record says in its `body`, and who may sign it.

A body field has one value unless the table says it is a list. Keys and signatures in a body are base64. A flag is
`yes` or `no`. An "owner" is the id of the house or of a person. A field that is missing, or is not what it should be,
makes the whole record refused. So does a record with more than 4096 signed bytes.

| type | body | signed by |
|---|---|---|
| `house` | `key`, `name`, `zone` (a time zone name) | the house key |
| `machine` | `key`, `natsKey` (or empty), `name`, `owner`, flags `uses` (it may send requests to the others), `shares` (it may lend to the others), `expected` (its absence is worth telling its owner), `offers` (list of kinds it may offer), `speaksFor` (list of ids), `carrierAt` (list of addresses with a port), `carrierCert` (or empty) | the house key |
| `person` | `key`, `name`, `livesOn` (a machine, or empty) | the house key, or somebody who may manage `people` for the house |
| `key` | `key`, `name`, `proof` | the key that the person's id is made from |
| `membership` | `group` (an owner, a slash, a name), `person`, `called` (what its signer read that person to be called; see "Whom the signer read" below) | the group's owner, or somebody who may manage the group |
| `grant` | see "A grant" below | the owner of the things, or somebody who may manage them |
| `invitation` | `key` (a one-time key, good only for asking to join) | the house key, or somebody who may manage `people` for the house |
| `revocation` | `ofType` and `ofRecord`, or `ofKey`; the others empty | see "Revoking" below |

A house record and the revocation of a key have no end (`validForSeconds` is 0). An invitation lasts 10 minutes at
most, and everything else 366 days at most.

**`person`**: belonging to the house allows nothing by itself; what a person may do with things that are not their
own comes from grants. A program has
a `livesOn`, the machine it runs on: it is valid only while that machine is, and may send requests only from there.

**`machine`**: a machine with a `carrierAt` is a **carrier**: it runs a message server for the house, and the others
reach that server at those addresses. `carrierCert` is the certificate of that server, whole, in DER. The other
machines accept that certificate for it and no other, whatever else the certificate says. A carrier has both fields,
and any other machine neither. `natsKey` is the machine's key for the message server (§7).

**`key`**: a further key of the person who signs the record, for another device of theirs. `proof` is that key's own
signature over `hermod/3`, `this key belongs to`, text: the person's id. So nobody can give a person a key, not even
the house, and nobody can claim a key that is not theirs. Adding the same key again is another act, and changes
nothing about what the key signed under an earlier one.

**`speaksFor`** and `invitation` are signed and passed on in this version, and nothing acts on them yet.

**A type that is not in this table** is kept and passed on, and never acted on, if the house key signed it and its id
is 64 hex digits.

### A grant

A grant is a signed permission: it says that somebody may do something with some of an owner's things. Its body has
these fields.

| field | |
|---|---|
| `owner` | whose things it is about, and in whose name it is given |
| `who` | whom it is for: `person <id>`, `group <owner>/<name>`, or `everyone` who belongs to the house |
| `on` | which of the owner's things: `everything`, `offers`, `data` (private data), `group` (who is in one of their groups) or `people` (the people of the house) |
| `kind`, `what`, `machine`, `offer` | with `offers`: the offers that match every one of these that is given. All empty: every offer |
| `data` | with `data`: the name of the data. Empty: all of it |
| `group` | with `group`: the name of the group |
| `may` | list of what they may do: `use` offers; `use` and `write` together, for storage that is lent as a device (§9); `read` or `write` data; `read` alone, for `people`; or `manage`, and nothing else with it |
| `limits` | list, see "Limits" below. Empty: no limit |
| `counted` | `each`: the limits are for each person it is for. `together`: for all of them together |
| `when` | list of hours, see "Hours" below. Empty: always |
| `start` | ISO-8601: from when it holds |
| `holds` | flag: the one offer it names is kept for them while the grant holds, so that nobody else gets it |
| `noticeSeconds` | how long running work may go on when the house wants the offer back for its own use (§4, "Giving back"); with 0 it is stopped at once |
| `longestSeconds` | with `manage`: the longest grant they may give. 0: no limit of its own |
| `renews` | the id of the first grant of which this is a renewal, or empty |
| `called` | for a grant to one person: what its signer read that person to be called; see "Whom the signer read" below. In a grant to a group or to everyone there is no such field |

A grant ends when its record ends. A field that does not go with `on` must be empty. Also refused:

- `manage` for `everyone`, with hours, or for a group of another owner;
- `group` without `manage`;
- `people` with anything but `manage`, or `read` alone;
- `data` for a group of another owner;
- `limits` with anything but `use` or `manage` (but for the one case under "Limits");
- `holds` with anything but the `use` of one offer.

To `read` the `people` of a house is to be told its list by a machine of the house: who is in it and which keys are
theirs, the groups, the machines, and what was given to whom. The machine answers from its own copy; nothing is sent
between machines for it, and it opens nobody's private data. Whoever may `manage` the people may read them too.

Each grant stands by itself, and what several allow adds up. So to give one person less than the others, do not put
them in the group that gives more.

A word in `may` that a machine does not know allows nothing on that machine. So `write` beside `use` could be added
without a new version: a machine that does not know it there takes the grant for one that allows the use, which for
storage is to read it. A new field that narrows what is allowed needs a new protocol version: a machine that does not
know the field would pass over it, and allow more than was meant.

**Whom the signer read.** A grant names a person by their id, and nobody reads an id: whoever signs it read a name.
Somebody could have shown them another person's name beside it: a phone knows of the house only what the machine with
the page tells it (§8). So a grant to one person, and a `membership`, says in `called` which name its signer read there,
and the machine that looks compares it with its own copy of the list:

- It counts only while the person it is for is called so in the list: **both** keys of the two names are equal ("The
  same name" below). One of the two is not enough here, see "Two questions" there. That holds wherever a grant or a
  place in a group is matched with a person: for the `use` of an offer, for private data, for `manage` and so for all
  that was given under it, for how much somebody may keep, and for an offer that is kept for them.
- Their name in the list is the `name` of the `person` record that applies ("When a record is valid" below).
- `called` is a duty. A record that needs one and has none, or one that is no name, is refused as one that cannot be
  read, and so is a grant to a group or to everyone that has one. Whoever makes the record takes the name from the list,
  or from what stood on the screen that was read.
- No record is refused, now or later, because the names do not fit: it is kept and passed on, and allows nothing while
  they do not. If the person has that name again, it allows what it says again.
- A renewal has the same `called` as what it renews. To give somebody who is called otherwise now what they had, a new
  record is signed.

**Whom the house has confirmed.** What somebody is called is said by whoever let them in. Of several `person` records by
people who may let others in, the oldest applies, and the moment in a record is the signer's to write. So a manager of
the `people` can call somebody otherwise whom another manager let in after them, and can let somebody else in under the
name that is free then; a grant given by name follows that. Only what the house's own key says of a person is out of
their reach: while such a record lasts it decides, and it never gives way to theirs. A person with a valid `person`
record signed by the house key is **confirmed**.

A **camera or a microphone** (`thing-` under "Private data") is opened to a confirmed person only, by a grant whose
`called` is, by both keys, the name in the house's record, and only while no other confirmed person, a program
included, has the same name. Whose a camera is, is a confirmed person too. Whoever holds the house key confirms nobody
under a name that a confirmed person has.

A program that confirms somebody finds out by itself that the key is theirs, in one of these ways, and asks nobody to
compare anything. Their own phone answers a code that was shown on the screen of whoever holds the house key, read by
an app: with an invitation, or with a code for confirming (§8, "Pairing" and "Confirming somebody"). Or somebody types
that code at the computer that has the key, and it answers in the same way. Or the very program that confirms made the
key on its own machine, in an account that still has it, and the person says there which account is theirs and types
its PIN. The program does not name the account: where a key was made does not say whose it is, and another could have
set the same PIN. Or the house key said it before, of the same key and the same name, and has not put that person out
since. After it has, one of the other ways is taken again, because they may have been put out for being the wrong one;
and that holds as long as the list has the record that put them out, also when its time is over.

None of this says who holds the phone or sits at the computer: whoever has the passphrase has to know that. And whoever else has somebody's
first key, or the 24 words that it follows from, is that person. A page in a browser that made the words could have
kept them, so somebody who joined on a page is confirmed by a new invitation, and not by coming back in an app with
the same words: the app says that it came back, and the program that confirms refuses it (§8).

**The same name.** Each name has two keys, one by its letters and one by what it looks like. Two names are the same if
either key of the one equals the same key of the other, and there is a letter or a digit in them at all. The keys are
made from the name's Unicode code points, one after the other, with nothing but what stands here, so that every version
of every program makes the same ones. They are never shown and never signed.

1. Each code point is taken for the first of these that fits:
   - `a` to `z` and `0` to `9` for themselves; `A` to `Z` for the small letter, but `I` and `L` for themselves;
   - one that stands in the table "letters" below, for what stands at the beginning of its line. In a line that begins
     with `+` there are pairs: the first of each is taken for the second;
   - U+FF10 to U+FF19 for `0` to `9`; U+FF21 to U+FF3A as `A` to `Z`, and U+FF41 to U+FF5A for `a` to `z`; U+0531 to
     U+0556 for U+0561 and the ones after it; U+1C90 to U+1CBF for U+10D0 and the ones after it; U+1D400 to U+1D6A3 as
     `A` to `Z` and then `a` to `z`, beginning again after every 52; U+1D7CE to U+1D7FF for `0` to `9`, beginning again
     after every 10;
   - one that lies in one of the ranges "left out" below: it is left out;
   - any other for itself.

   If nothing is left, it is no name.
2. Six small Greek letters are taken for one thing as a letter, which is what their capital is taken for, and for
   another by their look:

   | | | | | | | |
   |---|---|---|---|---|---|---|
   | | `γ` | `η` | `μ` | `ν` | `υ` | `ω` |
   | in the key by its letters | `γ` | `h` | `m` | `n` | `y` | `ω` |
   | in the key by its look | `y` | `n` | `u` | `v` | `u` | `w` |

3. In the key by its letters, `I` is then taken for `i` and `L` for `l`.
4. In the key by its look, `I` and `1` are taken for `l`, and `0` for `o`; then every `rn`, from left to right, for `m`,
   and then every `vv` for `w`. `L` stays, and so does `i`.

So `Kim`, `KIM`, `K. i-m`, `Kirn`, `Кіm` with two Cyrillic letters and `ΚΙΜ` in Greek capitals are the same name as `Kim`;
`PauI` with a capital i, and `Pau1`, the same as `Paul`; `José` the same as `Jose`. `Ella` and `Eila` are two names,
and so are `Ian` and `Lan`, and `Kim` and `Kim B.`

**Two questions.** Whether somebody could be taken for somebody else is asked with **either** key, as above: where a
second person of a name is looked for, and where a name is refused because somebody has it. Whether a name that was
read is the name that a person has is asked with **both**: both keys of the one equal the same keys of the other. That
is so for `called`, and for a name that comes back from a screen. "Either" does not carry over from one name to the
next: `lan` is the same as `Ian` by its look and the same as `Lan` by its letters, and whoever writes the line for a
phone to sign could put `lan` there, for somebody who read `Ian`, and give it to Lan. The same goes for `Eνa` with a
Greek letter between `Eva` and `Ena`, `νick` between `Vick` and `Nick`, and `ElIa` with a capital i between `Elia` and
`Ella`. With both keys, `kim`, `Кіm` and `K. i-m` are still `Kim`, while `Kirn` is not, and neither is `KIM`: a small
`i` or `l` looks otherwise than its capital. So where somebody is called in capitals from now on, what was given to
them may have to be given anew.

**What this finds, and what not.** The table holds the letters of the Latin, Greek and Cyrillic alphabets in these
blocks of Unicode, as of its version 16: U+00A0 to U+02E4, U+0370 to U+052F, U+1C80 to U+1C88, U+1D00 to U+1DBF, U+1E00 to
U+1FFF, U+2070 to U+209C, U+2100 to U+218B, U+2C60 to U+2C7F, U+A720 to U+A7FF and U+FB00 to U+FB06; and three strokes that look like an
`l`. Of these, a letter with a mark (`é`, `ё`, `ώ`) is the letter without it, however the mark is written, and one that
looks like a Latin letter is that letter. A letter of any other block is itself. So these are among what is not found:

- letters that look like others in other alphabets, among themselves or beside Latin ones (Lisu, Cherokee and Coptic have
  many), in later blocks of Cyrillic, and the Greek ones of mathematics;
- a Korean syllable or a Japanese letter that is put together from its parts, beside the one in one piece;
- a name that is turned round by a sign for the direction of writing (U+202E): the sign is left out, and the letters
  are read as they were written;
- letters that look the same in one alphabet other than these, as there are in Arabic and Japanese writing: the last
  letter of `علی` and of `علي`, or `ロ` and `口`; and a letter beside two that look like it, such as `आ` and `अा`, or
  `װ` and `וו`;
- two Latin letters that look like one, but for the two in step 4; and capitals and look-alikes mixed, such as `PAUL`
  beside `PauI`;
- names that sound alike.

No such table is ever whole. That is why a camera does not rest on it alone: it opens only to a person whom the house
has confirmed, after that person's own key has answered ("Whom the house has confirmed" above).

```text letters
0 ⁰₀
1 ¹₁
2 ²₂
3 ³₃
4 ⁴₄
5 ⁵₅
6 ⁶₆
7 ⁷₇
8 ⁸₈
9 ⁹₉
a ªÀÁÂÃÄÅàáâãäåĀāĂăĄąǍǎǞǟǠǡǺǻȀȁȂȃȦȧɑΆΑάαАаӐӑӒӓᴀᴬᵃᵅḀḁẚẠạẢảẤấẦầẨẩẪẫẬậẮắẰằẲẳẴẵẶặἀἁἂἃἄἅἆἇἈἉἊἋἌἍἎἏὰάᾀᾁᾂᾃᾄᾅᾆᾇᾈᾉᾊᾋᾌᾍᾎᾏᾰᾱᾲᾳᾴᾶᾷᾸᾹᾺΆᾼₐÅⱭ
b ƀɃʙΒβϐВЬвьᴮᵇᵝᵦḂḃḄḅḆḇℬ
c ÇçĆćĈĉĊċČčϲϹСсᴄᶜḈḉℂℭⅭⅽꟲ
d ÐðĎďĐđԀԁᴅᴰᵈᶞḊḋḌḍḎḏḐḑḒḓⅅⅆⅮⅾ
e ÈÉÊËèéêëĒēĔĕĖėĘęĚěȄȅȆȇȨȩΈΕέεϵЀЁЕеѐёӖӗᴇᴱᵉḔḕḖḗḘḙḚḛḜḝẸẹẺẻẼẽẾếỀềỂểỄễỆệἐἑἒἓἔἕἘἙἚἛἜἝὲέῈΈₑℯℰⅇ
f ᶠḞḟℱꜰꟳ
g ĜĝĞğĠġĢģǦǧǴǵɡɢԌԍᴳᵍᶢḠḡℊꞬ
h ĤĥĦħȞȟʜʰΉΗНнҺһᴴᵸḢḣḤḥḦḧḨḩḪḫẖἨἩἪἫἬἭἮἯᾘᾙᾚᾛᾜᾝᾞᾟῊΉῌₕℋℌℍℎℏꟸ
I ÌÍÎÏĨĪĬĮİƗǏȈȊɪΊΙΪІЇӀᴵᶦḬḮỈỊἸἹἺἻἼἽἾἿῘῙῚΊℐℑⅠꞮ
i ìíîïĩīĭįıƖǐȉȋɨɩΐίιϊіїᵢᶤᶥḭḯỉịἰἱἲἳἴἵἶἷὶίιῐῑῒΐῖῗⁱℹⅈⅰ
j ĴĵǰȷɈɉʲͿϳЈјᴊᴶⅉⱼ
k ĶķĸǨǩΚκϰЌКкќᴋᴷᵏḰḱḲḳḴḵₖK
L ĹĻĽĿŁʟᴸᶫḶḸḺḼℒⅬ
l |ĺļľŀłǀˡӏḷḹḻḽₗℓⅼ∣│｜
m ΜМмᴍᴹᵐḾḿṀṁṂṃₘℳⅯⅿ
n ÑñŃńŅņŇňŉǸǹɴΝᴺᶰṄṅṆṇṈṉṊṋⁿₙℕ
o ºÒÓÔÕÖØòóôõöøŌōŎŏŐőƠơǑǒǪǫǬǭǾǿȌȍȎȏȪȫȬȭȮȯȰȱΌΟοόОоӦӧᴏᴼᵒṌṍṎṏṐṑṒṓỌọỎỏỐốỒồỔổỖỗỘộỚớỜờỞởỠỡỢợὀὁὂὃὄὅὈὉὊὋὌὍὸόῸΌₒℴ
p ΡρϱРрᴘᴾᵖᵨṔṕṖṗῤῥῬₚℙ
q Ԛԛℚꞯꟴ
r ŔŕŖŗŘřƦȐȑȒȓʀʳᴿᵣṘṙṚṛṜṝṞṟℛℜℝ
s ŚśŜŝŞşŠšſȘșˢЅѕṠṡṢṣṤṥṦṧṨṩẛₛꜱ
t ŢţŤťŦŧȚțΤτТтᴛᵀᵗṪṫṬṭṮṯṰṱẗₜ
u ÙÚÛÜùúûüŨũŪūŬŭŮůŰűŲųƯưǓǔǕǖǗǘǙǚǛǜȔȕȖȗᴜᵁᵘᵤᶸṲṳṴṵṶṷṸṹṺṻỤụỦủỨứỪừỬửỮữỰự
v ƲʋѴѵѶѷᴠᵛᵥᶹṼṽṾṿⅤⅴⱽ
w ŴŵʷԜԝᴡᵂẀẁẂẃẄẅẆẇẈẉẘ
x ˣΧχХхᵡᵪẊẋẌẍₓⅩⅹ
y ÝýÿŶŷŸȲȳʏʸΎΥΫϒϓϔЎУуўҮүӮӯӰӱӲӳẎẏẙỲỳỴỵỶỷỸỹὙὛὝὟῨῩῪΎ
z ŹźŻżŽžƵƶΖζᴢᶻẐẑẒẓẔẕℤℨ
ae ÆæǢǣǼǽᴁᴭ
dz ǄǅǆǱǲǳ
ff ﬀ
ffi ﬃ
ffl ﬄ
fi ﬁ
fl ﬂ
II Ⅱ
ii ⅱ
III Ⅲ
iii ⅲ
Ij Ĳ
ij ĳ
Iv Ⅳ
iv ⅳ
Ix Ⅸ
ix ⅸ
Lj Ǉǈ
lj ǉ
nj Ǌǋǌ
oe Œœɶꟹ
ss ßẞ
st ﬅﬆ
vI Ⅵ
vi ⅵ
vII Ⅶ
vii ⅶ
vIII Ⅷ
viii ⅷ
xI Ⅺ
xi ⅺ
xII Ⅻ
xii ⅻ
ŋ Ŋᵑ
ƫ ᶵ
ǝ Ǝᴲ
ȣ Ȣᴽ
ɐ ᵄⱯ
ɒ ᶛⱰ
ɔ Ɔᵓ
ɕ ᶝ
ə Əᵊₔ
ɛ Ɛᵋℇ
ɜ ᵌᶟꞫ
ɟ ᶡ
ɣ Ɣˠ
ɥ ᶣꞍ
ɦ ʱꞪ
ɭ ᶩ
ɯ Ɯᵚ
ɰ ᶭ
ɱ ᶬⱮ
ɲ Ɲᶮ
ɳ ᶯ
ɵ Ɵᶱ
ɸ ᶲ
ɹ ʴ
ɻ ʵ
ʁ ʶ
ʂ ᶳꟅ
ʃ Ʃᶴ
ʉ Ʉᶶ
ʊ Ʊᶷ
ʌ Ʌᶺ
ʐ ᶼ
ʑ ᶽ
ʒ ƷǮǯᶾ
ʕ ˤ
ʝ ᶨꞲ
γ Γᵞᵧℽℾ
δ Δᵟ
η ήἠἡἢἣἤἥἦἧὴήᾐᾑᾒᾓᾔᾕᾖᾗῂῃῄῆῇ
θ Θϑϴᶿ
μ µ
π Πϖℼℿ
σ Σς
υ ΰϋύὐὑὒὓὔὕὖὗὺύῠῡῢΰῦῧ
φ Φϕᵠᵩ
ω ΏΩώὠὡὢὣὤὥὦὧὨὩὪὫὬὭὮὯὼώᾠᾡᾢᾣᾤᾥᾦᾧᾨᾩᾪᾫᾬᾭᾮᾯῲῳῴῶῷῺΏῼΩ
г ЃГѓ
ж ЖӁӂӜӝ
з ЗӞӟ
и ЍИЙйѝӢӣӤӥ
ч ЧӴӵ
ы ЫӸӹ
э ЭӬӭ
ә ӘӚӛ
ө ӨӪӫ
א ℵ
ב ℶ
ג ℷ
ד ℸ
ᴂ ᵆ
ᴖ ᵔ
ᴗ ᵕ
ᴝ ᵙ
ᴥ ᵜ
ᵻ ᶧ
ᶅ ᶪ
ꝯ Ꝯꝰ
+ ÞþƁɓƂƃƄƅƇƈƉɖƊɗƋƌƑƒƓɠƘƙƢƣƤƥƧƨƬƭƮʈƳƴƸƹƼƽǤǥǶƕǷƿȜȝȠƞȤȥȺⱥȻȼȽƚȾⱦɁɂɆɇɊɋɌɍɎɏͰͱͲͳͶͷΛλΞξΨψϏϗϘϙϚϛϜϝϞϟϠϡϢϣϤϥϦϧϨϩ
+ ϪϫϬϭϮϯϷϸϺϻϽͻϾͼϿͽЂђЄєЉљЊњЋћЏџБбДдЛлПпФфЦцШшЩщЪъЮюЯяѠѡѢѣѤѥѦѧѨѩѪѫѬѭѮѯѰѱѲѳѸѹѺѻѼѽѾѿҀҁҊҋҌҍҎҏҐґҒғҔҕҖҗҘҙҚқҜҝ
+ ҞҟҠҡҢңҤҥҦҧҨҩҪҫҬҭҰұҲҳҴҵҶҷҸҹҼҽҾҿӃӄӅӆӇӈӉӊӋӌӍӎӔӕӠӡӶӷӺӻӼӽӾӿԂԃԄԅԆԇԈԉԊԋԎԏԐԑԒԓԔԕԖԗԘԙԞԟԠԡԢԣԤԥԦԧԨԩԪԫԬԭԮԯỺỻỼỽỾỿ
+ ⱠⱡⱢɫⱣᵽⱤɽⱧⱨⱩⱪⱫⱬⱲⱳⱵⱶⱾȿⱿɀꜢꜣꜤꜥꜦꜧꜨꜩꜪꜫꜬꜭꜮꜯꜲꜳꜴꜵꜶꜷꜸꜹꜺꜻꜼꜽꜾꜿꝀꝁꝂꝃꝄꝅꝆꝇꝈꝉꝊꝋꝌꝍꝎꝏꝐꝑꝒꝓꝔꝕꝖꝗꝘꝙꝚꝛꝜꝝꝞꝟꝠꝡꝢꝣꝤꝥꝦꝧꝨꝩꝪꝫꝬꝭꝹꝺꝻꝼ
+ ꝽᵹꝾꝿꞀꞁꞂꞃꞄꞅꞆꞇꞋꞌꞐꞑꞒꞓꞖꞗꞘꞙꞚꞛꞜꞝꞞꞟꞠꞡꞢꞣꞤꞥꞦꞧꞨꞩꞭɬꞰʞꞱʇꞳꭓꞴꞵꞶꞷꞸꞹꞺꞻꞼꞽꞾꞿꟀꟁꟂꟃꟄꞔꟆᶎꟇꟈꟉꟊꟋɤꟌꟍꟐꟑꟖꟗꟘꟙꟚꟛꟜƛꟵꟶ
```

```text left out
0000-002F 003A-0040 005B-0060 007B-00BF 00D7 00F7 02B0-036F 0374-0375 037A 037E 0384-0385 0387 0482-0489
055A-055F 0589-058F 0591-05C7 05F3-05F4 0600-061F 0640 064B-065F 066A-066D 0670 06D4 06D6-06ED 115F-1160 17B4-17B5
180B-180F 1AB0-1AFF 1DC0-1DFF 1FBD 1FBF-1FC1 1FCD-1FCF 1FDD-1FDF 1FED-1FEF 1FFD-1FFE 2000-2BFF 2E00-2E7F 3000-3004
3008-3020 302A-3030 303D-303F 30FB 3164 A700-A71F D800-F8FF FD3E-FD3F FE00-FE1F FE20-FE6F FEFF FF01-FF0F FF1A-FF20
FF3B-FF40 FF5B-FF65 FFA0 FFE0-FFFF 1D000-1D24F 1F000-1FAFF E0000-10FFFF
```

**Giving somebody a name.** A machine that signs a `person` record, an invitation or anything else by which somebody
gets a name should refuse one that is the same as that of a valid person in its list, and one that nobody can read for
certain or that could be read as the digits of an id, and ask for another. It should also refuse the name of a valid
machine, and give no machine the name of a valid person, so that nobody who puts one of them out puts out the other. It
brings a name into Unicode's form NFC before it signs it, and the Thai and Lao vowels `ำ` and `ຳ` into one piece. That
is a help for honest people and no rule about records: a list takes a `person` record in whatever it says. Two copies of
the list can each take a name before they meet, and whoever means ill can write any moment into what they sign.

**Limits.** A limit is a unit and an amount, such as `tokens-a-day 200000`. The units: `at-once` (requests at the same
time), `tokens-a-day`, `cards`, `hours-a-day`, `bytes`, `times-a-day`. A grant to `use` or to `manage` may have
limits, in any unit but the last. A grant to `write` private data, and nothing besides, may have one in
`times-a-day`: how many times in one day of the house (a day in the house's time zone); whoever keeps that data does
the counting. No other grant has limits.

**Hours**: days and hours in the house's time zone (`zone` in the house record), such as `sat 18:00-23:00`,
`mon,tue 08:00-12:00`, `daily 22:00-06:00`, `sun all-day`. Hours that go past midnight belong to the day they begin
on. Each request is counted for one day, which is written down with it: the day in the house; or, in such hours past
midnight, the day before. That day is the one whose limits the request counts against: those of the grant, and those
of the manager who gave it.

### Managing

Whoever may `manage` something may sign, in its owner's name, the records that give it to others: grants for it;
`membership` records, for a group; `person` and `invitation` records, for the `people` of the house. This part says
when what a manager signs is valid.

Managing something is not using it: a manager who wants to use it must give it to themselves, in a record that
everybody can see.

A record that a manager signed is valid only while all of this is true:

- the manager is a valid person. For things of the house, the house key itself must have let them in;
- a grant to `manage` covers the thing, and the **owner** signed that grant. If it is for a group, the owner signed
  the manager's membership too. Managing is never passed on: a manager cannot let another manage;
- they signed the record no earlier than the `start` and the `since` of that grant, than the `since` of that membership,
  and, for things of the house, than the `since` of their own `person` record and, if they live on a machine
  (`livesOn`), of that machine's record. So once one of these is revoked, what they gave is void for good, also when
  they may manage again later (a new record has a new `since`);
- the record lasts no longer than the `longestSeconds` of that grant.

The limits of a grant to `manage` are the most that everything given under it may come to, at each machine.

A grant to `manage` that a manager signed is refused. A manager cannot sign a `key` record, or any `machine`.

### Private data

Private data belongs to one person, whatever machine it is on. This part says how it is named and who may reach it.

Private data is named by whose it is and what they call it: the person's id, a slash, and 1 to 32 lowercase letters,
digits and dashes, such as `<person id>/photos`. Group names have the same form.

The person whose data it is needs no grant. Anybody else needs a grant to `read` or `write` it, from that person or
from somebody they let manage it. A group in such a grant is accepted only if it belongs to that person, because
whoever runs a group can put themselves in it.

Hermod itself hands the data to nobody without such a grant. It does not hide the data from whoever administers the
machine it is on: data that they must not be able to read has to be encrypted before it gets there.

The `hermod` program uses four such names itself.

A folder that a person's devices copy to a machine and keep up to date there is that person's private data called
`folder-` and the name of its directory on that machine: 16 digits of base 16, which say nothing of what is in it.
Its owner shares it with another person by a grant to `read` and `write` it, and the machine lets a device of that
person into the folder for as long as they may `write`. The machine cannot read the folder, so it cannot hold
anybody to reading only.

`notices` is for what programs may tell a person and ask them (§8). A program does so only with a grant from that
person to `write` it, and only as often in a day as the grant says in `times-a-day`. The machine where the program
lives keeps what the program told, and does the counting.

The model that a phone lends (§8) is private data named `phone-` and the first 16 digits of the id of the phone's key.
The machine that lends for the phone says under `residency` that this data lives at the offer, and hands the phone
only a request that names this data, to `read`. So the door has checked that the phone's person allowed it (§4), and
what the house allows for that machine's models does not, by itself, open somebody's phone. Both must allow it.

A camera or a microphone that a machine lends as one person's own is private data of that person, named `thing-` and
26 hex digits: the first of the SHA-256 of these texts, each written as its length in 4 bytes and then its UTF-8:
`hermod`, `thing`, the ids of the house, of the machine and of the person, `camera` or `microphone`, the name that it
is lent under, and 32 hex digits that the machine chose, which it tells only that person. So the list says of a grant
that something was given, and to whom, and not what. Such a machine opens it only by a grant that the person signed
themself, to `read` exactly this data, to exactly one person or program whom the house has confirmed, alone under the
name that the grant says ("Whom the house has confirmed" above). For what a manager gave, a group, or all of somebody's data it opens nothing.

### Taking a record in

A machine checks every record it is offered before it keeps it, wherever the record came from. This part says what
is refused, how many records a list keeps, and which version of a record wins.

A record is refused if it is of another version or house; if its signature is not good, or the list has no record
that shows that the signing key belongs to the one it names; if its id is not its own; if it is signed more than 5
minutes in the future; if it lasts too long; if its signer's key was revoked; or if its signer may not make it
**now**. A record that arrives before the record that let its signer in is refused; it comes again the next time two
copies of the list meet.

Of what was signed in one person's name, whatever number of keys they have, a list keeps at most 200 `key` records,
2000 revocations and 2000 others. Each of the three is counted apart. When one of them has more, records are removed,
in two steps, until it is within its limit:

1. First, the records whose signer may not make them now, and the acts other than `key` that have ended; and of
   revocations, those that take back nothing the list has.
2. Then, one at a time, the newest by the key that has signed the most, by `signedAt` and then by signature; of keys
   with equally many, the one with the larger id.

So the result does not depend on the order in which records arrive. And each of a person's keys is sure of an equal
share of the space: a stolen phone can fill only what the person's other keys leave unused.

Of each record, a list keeps the newest version with each `signerId` and `inNameOf`. When two have the same moment,
the one with the larger signature, compared as unsigned bytes, is the newer.

A newer version takes the place of an older one only while its signer may make it. A version that they may not make
any more gives way to an older one that they may.

A `key` record takes the place of every earlier one for the same key and person that it covers whole: its `since` is
not later and its end not earlier. That holds also when the newer one was itself revoked. So a phone whose `key`
record is renewed every week takes one place.

**What is forgotten, and when.** A list drops records once they cannot matter any more. Everything is kept for 30 days
and 2 minutes longer than it can matter, so that whoever renews something late still finds out that it was revoked:

| record | is forgotten |
|---|---|
| an act, a revocation | 30 days and 2 minutes after it ended |
| of a machine or a person | 396 days and 2 minutes after it was signed, and not when it ends: a newer, narrower version keeps the older, wider one out even after the newer one has ended, and a machine that was switched off cannot bring the old one back |
| `key` | 396 days and 4 minutes after it ended, because it shows in whose name a revocation was signed |
| a revocation of a `key` record | 762 days and 4 minutes after it was signed, so that it is never forgotten before the `key` record |

### When a record is valid

A record is valid if its signer may make it now, it has not ended (with 2 minutes of slack, for clocks that differ),
and it was not revoked. Also:

- **a machine** is valid only if its key was not revoked and, when it belongs to a person, that person is valid;
- **a person** is valid only if their key was not revoked and the machine they live on is valid. While a `person`
  record about them signed by the house key lasts, that record decides. If the house key revoked the last one, they
  are out of the house for as long as that revocation lasts, whatever others sign. Otherwise one valid record is
  enough, by anybody who may let people in: so nobody can remove somebody whom another let in. Of several valid
  records, the one that applies (whose `name`, `livesOn` and `since` are used) is the oldest one without `livesOn`;
  if every one has a `livesOn`, the oldest;
- **a further key** is a person's while a valid `key` record of theirs names it and the key was not revoked. What it
  signed before the `since` of that record is not valid; when several such records are valid, the earliest `since`
  is the one that applies.

### Revoking

A revocation takes a record or a key back. This part says what it voids, who may sign one, and how long it lasts.

- **A record** (`ofType`, `ofRecord`). For a record about a key, every version signed at or before the moment of the
  revocation is void. That means "not now": a version signed later is valid again. An act is void for good, whatever
  the moments.
- **A key** (`ofKey`): for a key that was lost or stolen. Everything it signed is void, whatever date it carries, and
  no machine or person with that key is valid again. Only the house key signs it. It has no end.

A record is revoked by the one in whose name it was signed, or by the person whose things it is about, with any of their
keys. If they use a further key, one `key` record of theirs for it that they have not revoked must cover the moment of
signing, from its `since` to 2 minutes after its end. One manager cannot revoke what another gave. The house key can
revoke everything but itself and what people give of their own: their grants, the memberships of their groups, their
keys. A `key` record is revoked only by the key that signed it: a further key neither adds keys nor takes them away. To
**give a key up**, for example before a phone is passed on, is to revoke every `key` record for it, the ended ones too.

A revocation stays in force when whoever signed it leaves the house: what was taken away does not come back by
itself. But everything a key signed is void when the key is revoked by `ofKey`, and what it signed in somebody's name
is void when they give it up; its revocations too. Otherwise whoever stole a key could go on taking things away. So
before a key is revoked, whatever it revoked that should stay revoked is revoked again with another key.

A revocation by the house key lasts 366 days exactly. One by a person lasts 366 days exactly if it is of a record
about a key or of a `key` record, and otherwise at least as long as what it revokes, which the list must know. A
person's revocation of a record that the list does not have is refused, as one that its signer may not make now, and
comes again the next time two copies of the list meet.

Its id is the SHA-256, in hex, of `hermod/3`, `what is revoked`, texts `ofType`, `ofRecord`, `ofKey`. So a revocation
can be replaced only by a later one of the same thing. A revocation cannot be revoked.

If the house key is lost or stolen, the house is made again.

### Signing a record so that it is valid

How to choose `signedAt` and `since`, so that a new record takes effect and nothing that rests on the old one is lost.

Whoever signs a record about a key gives it a moment later than every version and revocation of it that they know of.
If the version it replaces is valid, the new one copies its `since`, and so does a `key` record for a key that is
theirs already. Otherwise somebody is being let in, or let in again, and `since` is the moment of signing.

To **renew** a record is to sign a new one that goes on as if there had been no break. That can be done up to 30 days
after the old one ended, if it was not revoked, and only while the list still has it, or what took its place:
otherwise nobody could tell. The new one copies its `since`, and then what was signed in between is valid too. An act
is renewed by another act, and a grant then carries `renews`, the id of the first one. A manager signs no earlier than
the moments listed under "Managing". Because a record is dated by these rules and not only by the signer's clock, a
clock a little behind does not undo what was signed.

### When two copies of the list meet

How two machines make their copies of the house list the same.

Each sends the other a digest, a short summary: for every record whose signer may make it now,
`type/id/signerId/inNameOf` and its mark. A revocation by a person is in it if the record it is about is. Each then
sends what the other lacks or has in another version, sending what a record depends on before the record. Both then
keep the same records, and give the same answers; only for somebody with more than 2000 revocations may one have
refused what the other took. A list keeps 2000 of one person's revocations at most (see "Taking a record in"), so two
copies may then keep different ones, and a record that one copy refuses because of a revocation that it kept may be
taken by the other. Two copies meet when a machine finds a message server, when a carrier and another
machine first hear each other, and now and then. §7 says how this travels. Something new, such as a revocation, is
sent to everybody at once; a machine that does not hear it gets it the next time it meets another.

## §2 Announcements

An announcement is a signed message in which a machine says what it lends and how each thing is. The machine that
asks uses the announcements it has heard to choose where to send a request (§3).

Each machine announces every 30 seconds, and at once when something changes or when it hears a machine that was not
there before.

| field | |
|---|---|
| `version`, `houseId`, `machineId` | |
| `signedAt` | a moment, later than in the machine's last one |
| `networks` | names of the networks it is on |
| `offers` | each with `id`, `kind`, `what` (what it is, such as a model's name), `size` (bytes, or 0), `state` (see "States" below), `residency` (private data that lives there and may not leave) |
| `leaving` | yes for a goodbye |
| `signature` | by the machine's key, which is not in here: the machine that hears it has it from the house list |

**Signed bytes**: `hermod/3`, `announcement`, number `version`, texts `houseId`, `machineId`, moment `signedAt`, list
`networks`, count of offers, then for each: texts `id`, `kind`, `what`, number `size`, text `state`, list `residency`;
then number `leaving`.

A machine that hears an announcement (a hearer) believes it if the announcing machine is valid, the signature is good,
it was signed at most 30 seconds ago or ahead, and later than the last one it believed from that machine. It is then
valid for 90 seconds on the hearer's own clock, from the moment it arrived. A goodbye ends what that machine announced
at once.

An announcement does not say how hard the machine is working. That would tell others that somebody is at it (§0,
rule 7).

A hearer uses an offer only if the machine is valid now, has `shares`, and may make that kind of offer. What a machine
that belongs to a person says under `residency` is believed only of data that this person may read: otherwise that
machine would be sent what others ask about their own data.

### States

The `state` of an offer is one of these words. "The house" here means use on the machine itself, by its own people, as
against a loan through Hermod.

| state | meaning |
|---|---|
| `free` | it can be lent now |
| `lent` | somebody has it, or it is being kept for them (a grant `holds` it) |
| `busy` | the house is using it |
| `coming back` | it is being taken back, because the house wants it |
| `away` | nothing was heard for 90 seconds, or the machine said goodbye |
| `asleep` | away, and known to be wakeable |

A machine announces only the first four. `away` and `asleep` are said by whoever is looking, and never announced. An
announcement with any other state is not believed.

A machine may say of one of its offers that its work answers also while the offer is `lent` (§4, "Work that answers
while it is lent"). The announcement does not tell which offers those are, nor who has one that is `lent`.

## §3 Choosing

How the machine that asks picks where to send a request. The choice is only a proposal (§0, rule 2): the machine that
receives the request checks everything again.

`DefaultRouter.candidates(task)`:

1. The kind of offer must match, and what it is, if the task names one.
2. If the task touches private data, that data must live there: the work travels to the data, never the other way.
3. Only offers that are `free` or `lent`. One that is `lent` may be kept for the asker, or its work may answer also while
   it is lent (§4, check 9): the machine that makes the offer knows that, and the asker does not.
4. Only offers that are the asker's own, or that a grant allows them at this hour, as far as this machine knows.
5. Free before lent. Those that are alike are asked in no fixed order, so that they share the work.

The task is sent to the first. If that machine refuses or does not answer, it is sent to the next.

## §4 Requests

A request asks one machine to do one piece of work with one of its offers. This section gives its fields and what is
signed, the checks that the machine that receives it makes (the door), how use is counted against limits, what is
written down, and the reference task types.

One request, one answer: whether the work was accepted and how it went come back together, in one answer. A request
may also ask to be sent the answer while it is being written, in pieces (§5); that changes nothing of this.

| field | |
|---|---|
| `version`, `houseId` | |
| `envelopeId` | random, and this request's own. The same task sent to another offer is another request |
| `personId`, `personKeyId` | who asks, and which of their keys signed |
| `machineId` | the machine it comes from |
| `targetId`, `offerId` | the machine it is for, and which of its offers |
| `taskType` | what is to be done, such as `inference.chat` |
| `dataDomain` | private data it touches (§1), or `none` |
| `dataAccess` | `read` or `write`; `none` with no data |
| `params` | a map of texts. Small values only: Hermod does not carry files |
| `tokenBudget` | the most it may use |
| `signedAt`, `expiresAt` | moments, 2 minutes apart at most |
| `proof` | a list of 8 records at most that the receiving machine may not have heard of yet. Each is offered to its house list, and goes through every check of "Taking a record in" (§1) |
| `personSignature`, `machineSignature` | |

**Signed bytes**: `hermod/3`, a name, number `version`, texts `houseId`, `envelopeId`, `personId`, `personKeyId`,
`machineId`, `targetId`, `offerId`, `taskType`, `dataDomain`, `dataAccess`, count of params, then for each in order of
name: text name, hash of the value; number `tokenBudget`, moments `signedAt`, `expiresAt`, list of the marks of the
records in `proof`. For the person the name is `request by a person`. For the machine it is `request from a machine`,
and the person's signature follows as bytes.

The **mark** of a request is the SHA-256, in hex, of the same fields under the name `request`, with the person's
signature and then the machine's following as bytes. It changes with anything in the request. An answer names its
request by this mark (§5).

The machine that receives a request checks, in this order:

1. The version and the house.
2. The sending machine is valid and its signature is good. The person is valid, the key is theirs now, and the
   signature is good. Until here nothing in the request is believed.
3. It is for this machine; the sending machine may send requests (`uses`); and a program asks from the machine it
   lives on.
4. It was signed (`signedAt`) at most 30 seconds in the future, lives 2 minutes at most, and ended (`expiresAt`) at
   most 30 seconds ago. It was not signed earlier than 30 seconds after this machine started, because what was seen
   before a restart is forgotten.
5. The sending machine has not sent this `envelopeId` before. Every request that passes 1 to 4 is remembered until it
   can no longer be valid, whether it was accepted or not: one that was refused as busy must not be sent again by
   somebody else.
6. The house list says that this machine belongs to whom it was told it does (§1). There is such an offer here, the
   machine may make it (its record has `shares` and lists the kind under `offers`), and it can do that kind of task.
   The budget is not above the most that this machine takes.
7. The person may have it (below).
8. This machine can take one more request now. If not, it says `lent`.
9. The offer is `free`; or `lent`, and kept for them; or `lent`, and its work answers also while it is lent (below).

**May they have it?** What came as `proof` is offered to the house list first. Then:

- If the request touches private data, the data must live at this offer, and be theirs or open to them for this
  access. No grant of the offer opens it.
- If a grant that `holds` this offer is valid now, and somebody it is for is valid too, only that grant will do. Of
  several: one that the owner signed comes before one by a manager, then the one with the earliest `start`, then the
  smallest id.
- Otherwise the offer must be theirs, because the machine is, or a grant to `use` it must allow it: for them, at this
  hour, with room left. Grants without limits are tried first, then the others in order of id; the request is counted
  against the first with room.
- A machine may say of one of its offers that it needs a grant of its own, one that names it. Then only such a grant
  will do: one whose `what` is the offer's, or whose `offer` is its id. A grant for a kind, for every offer of a machine
  or for everything covers it but does not open it; for whoever may `manage` the offer, a grant that covers it will do.
  None of this is in a message: it is the machine's own setting. A machine may ask for more than the list does, never
  for less.

**Work that answers while it is lent.** A machine may say of one of its offers that its work answers also while the offer
is `lent`. Then being `lent` does not put a request for it off, and the work itself says what may be done: whoever has
the thing gives it back or asks how it is, and anybody else is told that it is in use, never by whom. The reference
program says it of the devices that a machine lends, and of nothing else. Checks 1 to 8 are made as for any offer; if a
grant `holds` the offer, still only that grant will do; and an offer that is `busy` or `coming back` puts the request off
as ever. None of this is in a message: it is the machine's own setting.

**Room in a grant**: how much of a grant's limits is left.

- `at-once` counts the requests that run now.
- `tokens-a-day` counts for the same day (see "Hours"): while a request runs, its whole budget; when it has ended,
  what it used, read and written; and its budget again if nobody can say. A request without a budget is refused.

Both count what was accepted under that grant, or under one it renews that was signed in the same name, for this
person or for all it is for (`counted`). For the limits of the grant to manage behind it, they count what was accepted
under everything given by virtue of that grant to manage. A grant with a unit that this machine cannot count has no
room.

`bytes` is not for a request or a day but for what somebody keeps, for as long as it is kept, and the machine that
keeps it does the counting. It holds in a grant for one machine only; in any other it leaves no room, because no
machine knows what the others keep. Somebody may keep there what their grants allow, added up: under a grant without
a limit, as much as there is; with a limit for each person, that much; with one for all together, what the others it
is for have left of it; and in all of these, no more than the limit of the manager who gave it has left, beside what
the others keep to whom that manager gave it.

**Counting together.** A limit holds over everything that its grant covers: one in a grant for a single machine is
that machine's, and one for every model is the whole house's. So each machine that lends tells the others what it
lent under limits: when a request is accepted, when one ends, and to a machine that has just appeared. It does so in
this message:

| field | |
|---|---|
| `version`, `houseId`, `machineId` | |
| `signedAt` | a moment, later than in the machine's last one |
| `sums` | each with `account` (the id in whose name the grant was signed, a slash, and the id of the first of the grants that renew each other), `viaAccount` (the same for the grant to manage, or empty), `personId`, `day`, `tokens`, `running` |
| `signature` | by the machine's key |

**Signed bytes**: `hermod/3`, `used`, number `version`, texts `houseId`, `machineId`, moment `signedAt`, count of
sums, then for each: texts `account`, `viaAccount`, `personId`, `day` (ISO-8601), numbers `tokens`, `running`.

Each such message holds the whole of yesterday and today, and takes the place of the one before. A machine's door adds
to its own count what the other machines of the grant's owner told it (for a grant of the house, the machines whose
`owner` is the house; a machine that somebody brought has no say in what the house gives), also of one that is away now;
but what was running on a machine that is away is taken to run no more. Nothing is told of what is used without a limit.
A door that hears none of the others, in a house where others lend, allows a tenth of a day's limit, so that nobody is
left with nothing and nobody has the whole of it at each machine. The reference program decides this at each request: it
is so while the machine is connected to no message server and the house list has another valid machine with `shares`.
Two requests that arrive at two machines at the same moment may both be accepted.

Each machine has one door: a second one beside it would count apart, and let everything in twice.

**What is written down**: one line for each request, with the moment, the day it is counted for, the person and
machine if proven, the grant and the grant to manage behind it, the offer's id and kind, the budget, yes or no, and
the reason as one fixed word; and one more line when a request has ended and used less or more than its budget, with
the difference. Never a task type, a model's name, a data domain or a parameter. If the line cannot be written, the
request is refused. When there are many refusals, some may be left out: refusals cost nothing to send, and must not
fill a disk.

**Giving back.** When the house wants an offer back for its own use (§2, "States"), its state is `coming back`, and
nothing new is accepted for it. Work that runs has the `noticeSeconds` of the grant it was accepted under, or 60 seconds
where there is none, from the moment the house wanted the offer; then it is stopped, and whoever asked is told
`the house wants it back`. They may ask another machine. Running work is never moved.

**What does the work** is the offer that the request was accepted for, and no other: a param that names another model
gets a failure. The work gets no private data but the domain the request names, and only for the access it names.

**Task types.** The reference task type is `inference.chat`, with params `prompt` and optional `system` (the system
prompt). A param `model` may be there if it is the offer's own. The output is the text of the answer, and the budget
is the most the model may write.

`inference.openai` has one param, `body`: a chat request in the form that model servers commonly take
(OpenAI-compatible), as JSON. The output is the answer in the same form, without what tells about the machine. The
model is the offer's and the length is the budget, whatever `body` says; only fields that shape the answer are passed
on (the reference program passes `messages`, `tools`, `tool_choice`, `parallel_tool_calls`, `temperature`, `top_p`,
`top_k`, `min_p`, `seed`, `stop`, `presence_penalty`, `frequency_penalty`, `repeat_penalty`, `response_format`,
`chat_template_kwargs` and `reasoning_effort`, and no other); and a picture or other media comes in it as data,
because the model server would fetch any other address itself. This holds whether a media field is a text address or
an object with a `url`. The reference program keeps at most 4 MiB of answer text in UTF-8, across content, reasoning
and tool calls; a model answer past that fails instead of growing without a bound.

`program.say` is for a program of the house that answers its people. The machine on which the program lives offers it
as a `service` with `what` = `program ` and the program's name, for as long as the program asks it for work, and runs
the door for it. A request is accepted as for any offer, and the program is handed what was said together with who
said it, as the door checked them: the person's id, the id of the key that signed, and the machine that the request
came from. Params: `text`, what somebody said, or `frame`, what the program's own page said (§8); one of them at
least, and 200 KB together at most. The output is a JSON object with `text`, with `page` (a page of the program's
own, as HTML in one piece), or with both. When the program will not answer, that is a failure, in its words after
`the program says: `.

`hermod.device` lends a device, gives it back, or says how it is (§9).

Software that builds on Hermod may define task types of its own.

## §5 Answers and cancel messages

What comes back for a request: one signed answer, and before it, if the request asked for them, signed pieces of the
answer as it is written. And how the asker calls a request off.

**An answer**: `version`, `houseId`, `answersTo` (the mark of the request), `machineId`, flags `admitted` (whether the
machine accepted the work) and `ok` (whether the work then succeeded), `output`, `reason` (why it refused, or what
went wrong), `signature`. **Signed bytes**: `hermod/3`, `reply`, number `version`, texts `houseId`, `answersTo`,
`machineId`, numbers `admitted`, `ok`, hash of `output`, hash of `reason`.

An answer is believed only if it is signed by the machine that was asked, that machine is valid, and `answersTo` is
the mark of the request. The request's id would not do: others can read it, ask that machine something else under
it, and pass that answer on. So a transport must go on waiting when anything else arrives first.

**A piece** of an answer that is still being written: `version`, `houseId`, `answersTo` (the mark of the request),
`machineId`, `number` (0 for the first, then one more each time), `text` (what was written since the piece before),
`signature`. **Signed bytes**: `hermod/3`, `piece`, number `version`, texts `houseId`, `answersTo`, `machineId`,
number `number`, hash of `text`.

A request asks for pieces with a param named `pieces`, of any value. The machine that does the work then sends what it
writes to where the answer goes, before the answer, numbered 0, 1, 2 and so on, if the work says what it writes as it
goes: a model's words as it writes them, a program's as it hands them over. For `inference.chat` and `program.say`
the `text` is words; for `inference.openai` it is one `delta` in JSON, as the chunks of that form have it. No machine
sends a piece to an asker that did not ask, and one whose work cannot say what it writes sends none.

A piece is believed only if it is signed by the machine that was asked, that machine is valid, `answersTo` is the mark
of the request, and its number is the next. Any other piece is passed over: one that was read already, and one from
further on when one before it was lost on the way. So what is read is always the beginning of the answer. Pieces are
what was written so far, for whoever reads along: the answer, whole and signed, is what is valid and what is counted,
and it comes whether there were pieces or not. Once a piece of an answer was passed on to whoever reads, a request
that fails is not sent to another machine in its place: what was read cannot be taken back.

`answersTo` is empty when an answer is to no request in particular: to something that cannot be read as a request, and
to a request that this machine has seen before (§4, check 5). So whoever sends a copy of a request cannot get a refusal
that its real sender would believe.

**A cancel message** calls a request off: `version`, `houseId`, `envelopeId`, `machineId` (who sent the request),
`targetId` (where it was sent), `signedAt`, `signature`. **Signed bytes**: `hermod/3`, `cancel`, number `version`,
texts `houseId`, `envelopeId`, `machineId`, `targetId`, moment `signedAt`. It is obeyed if the machine that sent the
request signed it, at most 30 seconds ago or ahead. If it arrives before its request, the request is refused when it
arrives. An asker that stops waiting sends one.

## §6 Conformance

How to check that an implementation, or a new transport, agrees with this one.

Run `./gradlew test`. The test suites are the compatibility contract. If you write a new transport, make
`TheAdvertisementSurvivesTheWire`, `TheSignatureSurvivesTheWire` and `AKnockAndItsAnswerSurviveTheWire` pass against it
before anything else (in these names an advertisement is an announcement, and a knock is a request).
`OverARealMessageServer` runs when `HERMOD_TEST_NATS` holds the address of a NATS server.

When you measure how well choosing works (§3), let the machine's table of offers fill first. A table that has heard a
single announcement measures how fast announcements arrive, not how well the choice was made.

## §7 JSON over NATS

The reference transport: how the messages above are written as JSON, the NATS subjects they travel on, and how the
message server is set up.

The reference transport writes each message as a JSON object with the field names above. Moments are ISO-8601, keys
and signatures base64, states the words of §2. A field that the reader does not know is ignored; no signature covers
it, so nothing may depend on it.

The subjects of a house. In NATS, `*` stands for any one part of a subject, and `>` for all the parts that follow.

| subject | |
|---|---|
| `hermod3.<houseId>.announce.<machineId>` | a machine's announcements. Hearers subscribe to `*` |
| `hermod3.<houseId>.door.<machineId>` | requests for a machine, with a reply subject |
| `hermod3.<houseId>.cancel.<machineId>` | cancel messages for a machine. Not its door, so that one is heard while a request runs |
| `hermod3.<houseId>.list.<machineId>` | another machine compares its house list with this one's, with a reply subject |
| `hermod3.<houseId>.news.<machineId>` | new records, from this machine to everybody. Hearers subscribe to `*` |
| `hermod3.<houseId>.used.<machineId>` | what this machine lent under limits (§4, "Counting together"). Only machines that share may speak or listen there |
| `hermod3.<houseId>.reply.<machineId>.>` | answers to what this machine asked |

**Comparing** (§1, "When two copies of the list meet"). Both sides say `have`, the first 24 hex digits of the mark of
every record in their digest; `give`, records that the other lacks, in an order in which they can be taken in; and
`more`, whether some did not fit. The one who asks begins with nothing to give, and goes on until neither has more. It
adds to its `have` what was sent in this meeting and not taken in, so that it is not sent again. News is the same with
`give` alone.

**The message server.** Each machine connects to one of the carriers, over TLS, and accepts only a certificate that is
in the record of a carrier that is valid now. It proves who it is with its own Ed25519 key for the server, whose public
half is its record's `natsKey`, in the server's own form (`U` and 55 more characters). It never uses its machine key
for this, because the server chooses what is signed. The server's settings are written from the house list, and
written again whenever that changes:

- only machines that are valid now can connect;
- each publishes to `announce` and `news` with its own id, to `door`, `cancel` and `list` of any machine, and to where
  a request said that its answer goes: one answer, and before it the pieces of that answer (§5), 10,000 at most;
- each hears `announce` and `news` of all, and `door`, `cancel`, `list` and `reply` with its own id;
- one that shares also publishes to `used` with its own id, and hears it of all.

Every carrier's settings say `max_payload: 8388608` (8 MiB), for one whole JSON message, request, answer or piece.
Before publishing a request, the reference transport measures its exact encoded bytes against the connected server's
reported limit. One that does not fit fails at once and is not tried at another machine: another door cannot make the
same request smaller. The message says to upgrade every carrier. This is a fact about the connected server, not proof
that every carrier on the way has the new setting, so carriers are upgraded first. An answer whose encoded form would
not fit is replaced at the answering door by a small signed failure, after its real use is settled; a piece that would
not fit is left out, and the whole answer still decides.

The reference program's address takes a chat request of at most 4 MiB and a house question of at most 700,000 bytes.
Only chats over 700,000 bytes use its two large-chat places, one for a program at a time. These are local limits, not
fields of the protocol.

Two carriers connect to each other on a port 2000 higher than the one the others use, and accept only each other's
certificates. A carrier that was off when another was added does not know that one, so it refuses it and stays alone.
So a machine that gets no answer from a carrier through the others goes to that carrier's message server directly,
and compares lists with it there. These settings keep others from listening. They decide nothing: whoever hears a
message checks it all the same.

A carrier can read everything that passes through it, prompts included.

## §8 A phone and the machine that serves it the page

How a phone takes part: how it pairs, how it asks, what it signs and what it should check first, what programs tell
it, how it shows a program's page, how it lends its own model, and whom it believes.

A phone is not a machine of the house. It holds a key of a person: a further key, with a `key` record (§1); or, for
somebody who joined with only a phone, their own key, with a `person` record (see "Pairing", step 4). It asks one
machine, the one that serves the page, over HTTPS. Two things speak this: the page itself, in a browser, and the library
`hermod-phone`, which was written from this section. `TheLibraryForPhonesIsBelievedByTheRealPageTest` checks that the
two agree.

Every question to the machine with the page (`/about`, `/pairing`, `/pair`, `/call`, `/talk`) is a POST with
`Content-Type: application/json` and a `Content-Length`, at most 200,000 bytes; the answer is a JSON object. The page's
own files, `/hermod.crt` and `/frame/<name>` are fetched with GET. Something refused is `{"error": "<why, in words>"}`,
with status 400 where it is refused at once and 200 where it failed along the way. Ids, nonces (random values used once)
and the like are lowercase hex digits; keys, signatures and other bytes are base64 with `+`, `/` and `=`.

**Pairing** is how a phone joins. Somebody of the house shows a link, `https://<address>/#<code>` or
`https://<address>/#<code>.<print>`, as a QR code. The code is 22 characters of base64 with `-` and `_`, good for ten
minutes and for one answer, and it is never sent anywhere: the phone asks by `id`, the SHA-256 in hex of the text
`hermod pairing <code>`. The print is there when the page is served at that address under the house's own
certificate: it is the SHA-256 of the certificate of the house's certificate authority (see "Whom the phone
believes"), as 43 characters of the same base64. Whatever reads a link takes what stands before the dot as the code.

1. `/pairing` with `{"id"}` answers `{"kind", "name", "house", "houseId", "machineId", "personId", "person"}`: `kind` is
   `phone` for a further phone of whoever showed the code, or `person` for somebody new, who is then called `name`.
2. The phone makes a key. For `phone` it is a new one that it keeps to itself. For `person` it follows from 32 random
   bytes, which that person writes down as the 24 words: the seed of the key is the HMAC-SHA256, under those 32 bytes,
   of the text `hermod person key`. The words are those of the English word list of BIP-39, each standing for eleven
   bits of the 32 bytes followed by the first byte of their SHA-256.
3. `/pair` with `{"id", "key", "name", "seal", "proof"}`. `key` is the public key. `proof` is its signature over
   `hermod/3`, `this key belongs to`, and the text of the person's id: for `phone` the `personId` that was told, for
   `person` the id of this very key. `seal` is the HMAC-SHA256, under the code as its 22 characters, of the key's bytes,
   a zero byte and the name in UTF-8. The machine with the page checks neither; whoever showed the code does, and only
   they know the code. So nobody who listens can put their own key in the phone's place, and neither can the machine
   with the page when the code was shown at another machine. When a phone shows the code, that machine made the picture
   and knows the code; then the seal protects nothing from it, and the digits below do.
4. Somebody signs for it: the record is a `key` for a phone, a `person` for somebody new. Until then the phone is not
   known, and asks until it is. Where an app signs for it, its person is first asked how the other phone read the
   code: in the app, or in a browser. In the app: while it waits, that phone shows its key as a code ("The code that
   an app shows", below), which the signing phone scans and compares; or both show the first 16 digits of the new
   key's id, in fours, and the person says that they are the same. In a browser there is nothing to compare: whatever
   such a page shows, digits or a picture, comes from the machine that serves it. The app says so, and its person
   decides whether to go on. `paired` tells the signing phone `key`, the id of the new key, and `name`.

The house's id is not in the code: `/pairing` says it, and `/about` to somebody who comes back with their words. So a
phone takes the word of the machine with the page for which house this is, once, on the day on which it is paired; what
it checks later, it checks against that.

**A picture for the app alone.** A browser that opens a link runs a program that the machine with the page wrote, and
that program reads the code. So where the house key is to say who somebody is, the picture holds no link but
`hermod:invite:<address>/<house>#<code>` or `hermod:confirm:<address>/<house>#<code>`, with `.<print>` behind the code
as in a link. `<address>` is a name or an address, and `:` and a port where that is not 443; the app asks at
`https://<address>`. `<house>` is the id of the house, 64 hex digits. The app takes from the picture which of the two
it is, and which house, and not from what the machine with the page says: where `/pairing` says another `houseId`, or
for `confirm` the picture names another house than the app's own, it answers nothing. It reads such a picture with its
own camera, and does not register `hermod:` with the phone, where another app could take it. Whoever shows it writes
the code nowhere else.

No check can tell the app from a page that reads the picture with the phone's camera. So whoever shows it says that it
is for the app, and that a page that offers to read it is not the app. And an app is to be had from where it is
published, not by a link on the page. Whoever sees the picture first can answer it, also in a photograph of it: it is
shown to the one who is meant and to nobody else. Whether it was its own answer, only the app of the one who was meant
can say (below, "On the phone").

- `invite` is an invitation for somebody new, and goes on as steps 1 to 4 with `kind` = `person`. The house key signs the
  `person` record, after the answer was checked, so that person is confirmed (§1) from the beginning.
- `confirm` is for somebody who is in the house already, or was, and is to be let in again. So the app answers it also while
  the house does not know its phone:

**Confirming somebody.** The code is made as for a pairing, good for ten minutes and one right answer, and never sent. The
`id` is another: the SHA-256 in hex of the text `hermod confirming <code>`. It is answered by an app that reads the
picture, through the machine with the page, or by a machine of the house at which somebody types it.

1. `/pairing` with `{"id"}` answers as above, with `kind` = `confirm` and as `name` whom the house asks for.
2. The app answers only if the id of its person is the SHA-256 of its own public key, which it works out each time. A
   phone with a further key says that it takes the phone with which its person joined. It asks its person first.
3. `/pair` with `{"id", "key", "name", "seal", "proof", "made"}`, where `name` is empty. `made` says how the phone
   came by its key: `here`, if it made the key itself and the key has been nowhere else, or `words`, if it came back
   by 24 words. `seal` is the HMAC-SHA256, under the code as its 22 characters, and `proof` the signature by the key,
   both over the same bytes: the texts `hermod/3`, `confirm`, the id of the house, the id of the person, `id`, and
   `made`. The app takes the house and the person from what it keeps itself, and the `id` from the code. A text is its
   length in four bytes and then its UTF-8.
4. Whoever showed the code makes the same bytes, with the id of the key that came as the person, and checks the seal
   and the signature. An answer whose `made` is missing, or is another word, is none. Then they look in their own copy
   of the list whether that is the first key of a person who is called what was asked for. That person must have been
   called so already when the picture was shown. For `words` nothing is signed, unless the house key has said before,
   of the same key, that it is somebody of that name; that may have run out, but it counts no more if the house key
   has put them out since. Only then does the house key sign a `person` record, for the same key. An answer that is
   right but by another key than that signs nothing, and the code is over. So is it ten minutes after it was shown, by
   the clock of whoever showed it.

The machine with the page passes this on and is believed in nothing. It can keep an answer back. It cannot make one,
or change one, because it has neither the code nor the key; an answer to one code is good for no other; and neither a
pairing nor anything else that a phone signs can be taken for one.

**The code, typed.** Somebody whose first key is in an account on a computer has no app that could read a picture. For
them the same 16 bytes stand in a form for typing: with one byte more, the first of the SHA-256 of the 16, they are
one number, the first byte the highest, written in 30 letters to the base 24, the highest first, in six groups of five
with dashes. The letters stand for 0 to 23 in this order: `34679ACDEFGHJKMNPQRTVWXY`. Capitals and small letters are
alike, and between the groups may be dashes, spaces or nothing. The code itself, under which the seal is made and the
`id`, is as above the 22 characters of base64.

- **The two ways have two ids.** Of the picture only the machine with the page is told, and its `id` is the hash of
  `hermod confirming <code>`, as above. Every machine of the house is told of the typed code, by another: the SHA-256
  in hex of the text `hermod typing <code>`. That is because anybody can leave an answer at the page without saying
  who they are, if they know the `id`. Among the six texts under seal and signature stands the `id` of the way by
  which the answer goes. So an answer of the one way is none of the other.
- Whoever shows the code tells every machine that `id` with `hermod.pair.open` (`id`, `kind` = `type`, `name`) at its
  offer `own`, asks each with `hermod.pair.look` (`id`) for its answers, and tells each with `hermod.pair.done` (`id`,
  `key`) that the code is over. `key` is the id of the key whose answer was right, or `two`. The machine with the page
  is asked and told the same of the other `id`. The page answers nothing, at `/pairing` and `/pair`, about a code of
  the kind `type`. Only whoever opened an `id` at a machine is told what was answered.
- A machine cannot tell which answer is right. It refuses one whose `seal` is not 32 bytes or whose `proof` is not 64,
  and keeps the last five for such a code, until the ten minutes are over, also after it was told that the code is
  over: then it tells whoever answers that another was first, and keeps the answer all the same. `look` answers
  `{"answered", "answers": [...]}`, each with `key`, `name`, `seal`, `proof` and `made` as in `/pair`. (Of a pairing
  it keeps one, and `look` answers with its fields beside `answered`.)
- Whoever showed the code looks at all of them, from every machine. One that cannot be read, or whose seal or
  signature is wrong, is left out, and the code stays open: else any one machine could keep the house from confirming
  anybody. The first look in which there is a right one ends the code. Before the house key signs, they look once
  more. If there are right ones by two keys, in the first look or by then, nothing is signed, because somebody else
  has seen or heard the code. Of two by one key the one counts that says `words`.
- The machine at which the code is typed says what is asked, with the name by which its own list calls the person of
  that account, and takes the person's PIN. It answers only with a person's first key, and makes the same answer as an
  app, the same six texts under seal and signature. `made` is `here` only where that machine knows that it made the
  key itself. It keeps the answer until it is asked for. So the answer comes also from somebody who is not in the
  house now and is to be let in again: they ask nothing of any machine.
- A code that no machine of the house waits for, or that is typed wrongly, uses nothing up. Where another has answered
  before, that machine says so.
- Afterwards it says what an app says, from its own copy of the list.

**Why `made`.** Whoever knows the 24 words has the key too, and a page in a browser that made them could have kept
them. The house cannot see that from the key, so the phone says it, and nobody on the way can change the word.
Somebody who came back by words and is not confirmed yet gets a new key, by a new invitation. An answer to
`hermod:invite:` needs no such word: the phone makes that key in that moment. An app that does not know how it came by
its key says `words`. This protects an honest person from words that somebody else knows. It is no protection against
a phone that lies.

Both the seal and the signature are needed. The signature shows that the key is there now: a pairing's `proof` is the same
bytes each time for a first key, and the machine with the page has had them since that phone joined, while these name this
one code. The seal shows that whoever answers has seen the picture: the machine with the page knows the `id`, so
without a seal somebody far away could sign for it with their own key, while another stands in front of the screen.

*On the phone.* Text that was typed, or that another app hands over, is refused where it begins with `hermod:`. Where
`/pairing` answers with another `kind` than the picture says, that is refused as another house is. A phone that keeps
no house and no key of one takes a picture for `confirm` for no invitation: it says that the picture is for the phone
with which its person joined.

A phone that came back by words, or whose app does not know, tells its person before the yes that the house will not
confirm them by it, unless it had confirmed the same key under the same name before; and that a new invitation does.

Before it answers, the app asks the house `me`: a phone whose clock is wrong is refused there, and answers nothing.
One that the house does not know now answers all the same, because whoever was put out comes back by such a picture.
Then it writes down the name that the picture asked for, and the moment. If `/pair` refuses the answer, another phone
or computer may have answered first. The app says so, and that whoever has the passphrase should not type it, if its
person did not do that themself. In both cases it looks on for a minute, and later whenever it says how its person
stands; it forgets the name once the house has confirmed this phone, or after a week.

While a picture for `confirm` is open, `/pair` takes the answer of whoever comes second as it took the first, and that
phone is not told of the other: it learns from the list what came of it. Once whoever showed the picture has closed
it, it stays known until its ten minutes are over, and nobody is confirmed by it any more: `/pairing` answers as
before, and `/pair` says that another phone was first; it keeps the answer all the same, for whoever showed the
picture (above). For an invitation or a further phone `/pair` says that as soon as one has answered, and `/pairing`
once it is closed. Where `/pairing` does not know a picture for `confirm`, the app tells its person what a refusal can
mean, and that the picture can have run out.

It looks at `person` records itself (`record`, below), and only at those signed by the house's key. The machine with
the page can keep one back, and it can show one that was taken back since, which a phone cannot see. So the app says
the day of each, by the house's own zone (`zone` in the `house` record), and tells apart:

- One that holds the very key that this phone signs with, and was signed after the answer, if there was one, with five
  minutes for the clocks: "confirmed by the house", the words that whoever typed the passphrase waits for. One from
  before the answer is said to be that, and not to be an answer.
- One that gives this person's name, or the name that the picture asked for, by both keys (§1, "Two questions") to
  another key: the house has confirmed another phone or computer by that name. Only a record that counts now, and that
  was signed after this phone's answer, with the same five minutes, is a sign of that. The app asks and does not tell:
  one person can have two first keys, one in the app and one in an account on a computer. If that one is their own,
  all is well; if not, whoever has the passphrase should hear of it now.
- One like it for a name that is the same by one key only: the house confirmed somebody whose name looks like this
  one. It can be somebody honest.
- One like it that is older than the answer, or where this phone has answered no picture: it can be of a phone that
  this person had before, whose key the house has ended since, or of somebody else's. Only they know, and the app
  asks: if it is their own and they still have it, all is well; if they lost it, or never had another, whoever has the
  passphrase should hear of it. After an answer such older ones are not said at all.
- None: not confirmed yet. That proves nothing, because a phone can be offline and the machine with the page can keep
  the list back; so the app says just that, and to look again.

No sentence of the app sends anybody to take something back or to end a key. What is to be done says the computer of
whoever has the passphrase.

A further phone says nothing of being confirmed. Somebody new whose invitation another phone used first is not in the
house, and cannot look. Their app says what the refusal can mean, and while it waits, that another phone answered if
the computer says that one has. And the form of a picture is no proof that the house itself invites: anybody who
invites could draw one. The app says that it will look, and does so once its person is in.

**Asking.** `/call` with `{"person", "key", "what", "args", "at", "nonce", "signature"}`. `what` is the question.
`args` is a JSON object written as a text, and what is signed is that very text. `at` is the phone's clock, a number;
`nonce` is 32 hex digits, used once. The signature covers: `hermod/3`, `page`, texts `houseId`, `machineId` (of the
machine with the page), `person`, `key`, moment `at`, texts `nonce`, `what`, hash of `args`.

The machine with the page checks, in this order: `at` is within two minutes of its own clock; the person is valid and
the key is theirs now (if not: `the house does not know this phone any more`); the signature; the nonce was not seen
in the last four minutes. The clock comes first, so that a phone which the house does not know now hears of it too,
before it answers a picture by which its person comes back.

The answer is one of three. After `data` the question is over; after the other two the phone asks again at `/talk`,
as each says:

- `{"data": {...}}`: the answer.
- `{"wait": true, "talk"}`: not yet. The phone asks again with `{"talk"}`. The machine holds a question for up to twenty
  seconds. With `"more"`, a text: what was written of the answer since the phone last asked, for a phone that said
  `pieces` with `ask` or `say`. The machine answers as soon as there is some, so the pieces come a few at a time, as
  fast as the phone asks. They are for reading along: the answer at the end is the whole, and takes their place.
- `{"sign": <bytes>, "talk"}`: the phone signs these bytes and sends `{"talk", "signature"}` to `/talk`. They are a
  record (§1) when the phone asked to `sign` a change, or a request by a person (§4) that the machine passes on to
  another machine in the phone's name. A phone should read them first, and sign a record only if it is one that its
  person chose ("What a phone signs for the house list", below), and a request only from this machine, for its own
  person and key, and with a `signedAt` within two minutes of the phone's own clock. The machine with the page could ask
  for anything under any question, so a phone should sign a request only if it is the one that its question becomes,
  with nothing in it but what the phone said itself, value for value (a request holds each value as its hash), and what
  the machine with the page adds of its own:

  | the phone asked | the request | what the phone said with it | what the machine with the page adds |
  |---|---|---|---|
  | `look` | `hermod.look` | | |
  | `mine` | `hermod.mine` | whatever it said, but for `machine` | |
  | `ask` | `inference.chat` | `prompt`, `system`, `pieces`; and no more tokens than it said | |
  | `say` | `program.say` | `text`, `frame`, `pieces` | |
  | `used` | `hermod.used` | | `days` |
  | `folders` | `hermod.folders` | `device`, `forget`, `again` | |
  | `room` | `hermod.room` | `key`, `card`, `close` | |
  | `pair` | `hermod.pair.open` | | `id`, `kind`, `name` |
  | `paired` | `hermod.pair.look` | | `id` |
  | `proposals` | `hermod.proposals` | | |
  | `decline` | `hermod.decline` | `number`, `done`, `signed` | |
  | `update` | `hermod.update` | `all` | |
  | `restart` | `hermod.restart` | | |
  | `told` | `hermod.told` | | |
  | `told-done` | `hermod.told.done` | `id` | |
  | `answer` | `hermod.told.answer` | `id`, `chosen`, `at`, `signature` | |
  | `senses` | `hermod.sense` | | `mine`, `who` |
  | `senses` with `give` | `hermod.sense` | | `mine`, `seeds` |
  | `gave` with `senses` | `hermod.sense` | | `mine`, `seeds` |

  What the questions are for: `look`, how a machine is (load, memory, disk, cards); `mine`, taking a machine's cards out
  of lending for a while, so that they read `busy` and nothing new from others starts on them, or giving them back;
  `ask`, asking a model; `say`, talking with a program of the house; `used`, how much was used, and by whom; `folders`,
  which devices of a person bring folders to a machine, and how those are (§1, "Private data"); `room`, a person's room,
  a closed-off space on a machine where they run their own programs; `pair`, showing a pairing code for a further phone
  of one's own, or, with `invite`, for somebody new; `paired`, whether that code was answered; `proposals`, what
  programs have proposed that waits for this person; `decline`, saying no to one of those, or that it was done or
  signed; `update` and `restart`, bringing a machine up to date and starting it again; `told`, `told-done` and `answer`,
  notes and questions from programs (below); `senses`, a person's own cameras and microphones, and `gave`, when what was
  given is to be named with them (below). A request `hermod.sense` without `mine`, or with any name but those in the
  table, would be one to borrow a camera, and is never signed here.

  A question that goes to one machine is one request: `look`, `mine`, `say`, `pair`, `paired`, `decline`, `update`,
  `restart`, `told-done` and `answer`. With `room` and `folders` each machine is asked first how it is, with nothing in
  the request; what the phone said goes into one more, and never into a second. A machine that has just started takes
  nothing for half a minute, and the machine with the page then wants a second request signed. The phone refuses that
  one, waits some seconds, and asks the same question anew, with a new signature, five times at most. So one tap can be
  up to six requests, and the machine with the page can bring that about whenever it likes. `restart`, `update` and `say`
  would be done each time, and are asked once: the app says that its person should look whether it was done.

  For any other question no request is signed, and none for `gave` without `senses`. `machine` is never passed on, and
  neither is `program`: they say where the request goes. Which machine goes by the name in `machine`, an app reads in
  the house list (below, "Whom a name stands for"), and it signs a request only if its target is that machine. Where a
  `program` lives, and which machines are asked when none is named, it does not check. A folder and a room are removed
  (`drop`) only at a computer, with the PIN, and a phone signs for neither. A request that is signed touches no private
  data (§4), but for `ask`, which may `read` the model of somebody's phone: a person's id, a slash, `phone-` and 16
  digits. The page in a browser makes none of these checks: it signs what comes.

**What a phone signs for the house list.** The page in a browser signs what the machine with the page hands it. An app
does not: it makes the records itself, from what its person chose, and signs one that it is handed only if it says the
same. With nothing chosen, nothing is signed. For every record:

- it is of this house, signed with this phone's key, in its person's name;
- it is one that belongs to the choice, and each of those is signed once: one grant for one yes, or a second one could
  be held back, and brought to the house after the first was revoked;
- `signedAt` is within two minutes of the phone's clock, and `since` is the same;
- every field of its body says what the choice says, those that nobody chose are empty as the house writes them, and
  there is no field besides;
- where it is a grant to one person or a place in a group, it has `called` (§1, "Whom the signer read"), and that is
  letter by letter the name that the person read on the screen, while the id is the one that was meant. The machine
  with the page can show somebody under a false name. What is signed then says the false name, and opens nothing; and
  a record with the true one is not what was read, and is not signed. A name that is only like the one that was read
  is not signed either: it could be like another person's too (§1, "Two questions").

| the change | the records | what is held to the choice |
|---|---|---|
| to give what is the house's | one `grant` | `owner` the house; `who` a person by id, with `called`, or a group of the house, or `everyone`, without; `on` with `kind`, `what` and `machine` by id; `may` `use` alone (`read` for the list), so that storage given from a phone is for reading (§9); `limits`, `when`, `start`, `validForSeconds`; `noticeSeconds` 60 (0 for the list) |
| to give a folder, this phone's model, or leave to tell somebody things | one `grant` | `owner` this person; `who` one person or program by id, with `called`; `data` `folder-` and its digits, `phone-` and 16 digits of this phone's own key, or `notices`; `may` `read` and `write`, `read`, or `write`; `limits`, `validForSeconds` |
| to give a camera or a microphone | one `grant` | the same, with `data` as below, `may` `read`, and `when` |
| into a group | one `membership` | the group and the person by id, with `called`; 365 days |
| out of a group | one `revocation` for each `membership` that this person signed | the ids of those records, as the phone works them out; and the `called` of each, which must be the name that was read, by both keys |
| to take something back | one `revocation` | the id of that record, as the phone works it out; until at least the end of what it takes back |
| a further phone | one `key` | the key whose digits were compared, its `name`, its `proof`; 365 days |
| somebody new | one `person`, and one `membership` for each group | the key whose digits were compared, the name that `paired` says, which must be the same name as the one that was typed, `livesOn` empty, `validForSeconds`; the groups, each with that name as `called` |

What a program proposes is one of these, made by the phone in the same way from what the proposal says, with a
sentence of the phone's own. Every other change is made at a computer, or on the page: putting somebody out of the
house, because that record names nobody and nobody could see afterwards that another name was read; a renewal, a grant
to `manage` or to keep something free, anybody or anything that was lost, and a machine.

*Whom a name stands for.* The phone asks `record`, which answers `{"records": [{"signed", "signature"}, ...]}`: lines
of the house list, each as its signed bytes (§1) and its signature. With `person`, a name, or `id:` and a whole id, it
is the `person` record of somebody; with `machine`, a name or a whole id, the `machine` record; with `gave`, at least
six first digits, what this phone's person gave; with `person` and `group`, the places in that group that this phone's
person gave them; with `confirmed`, a name, the `person` records by the house's key of the people, and no programs,
whom it has confirmed under the same name: told to whoever is called so, and for a week to a phone that sent an answer
to a picture that asked for that name, with a good `proof`. Ten such phones are kept for a picture, and twenty for all
pictures that one person showed. With it comes the `house` record; and for a person whom somebody let in who may
manage `people`, one way in which they may: their own `person` record, their `key` record if they signed with a
further key, the grant to `manage`, and their `membership` if that grant is for a group.

To the house the phone names a person by the whole id, `person:id:<id>` in `who` or `id:<id>` in `person`, each with
`named`: the name that was read. A machine whose list calls that person otherwise refuses, and says so. Digits without
`id:` before them are a name. `people` answers `{"people": [...]}`, to whoever lends or lets people in, each with
`person` (the whole id), `digits` (the first sixteen), `name`, `groups`, `confirmed`, `program` where it is a program,
and `twin` where somebody else has the same name; `me` has `confirmed` for the phone's own person. All of that is the
word of the machine with the page. It is for choosing, and nothing rests on it.

The phone knows the house's key by its id. It checks each signature; that each record is of this house, has not ended
and is of the key that its id names; and that a machine was signed for by the house's key, and a person by that key or
by somebody who could let people in when they signed, as §1 says under "Managing". The grant to manage and the
`membership` count only with a `called` that is, by both keys, the name in that somebody's own record. Such a somebody
could give a member another's name in a record that they show to the phone alone, and the phone could not know that
the house's own word goes before theirs. So a person's record that they signed is refused if it is about themself, or
if another good record in the answer gives that id another name.

That does not find every wrong name: a name can be new to the phone. `called` is for that.

*A camera or a microphone* opens only to somebody whom the house's own key has confirmed (§1, "Whom the house has
confirmed"). The phone sees for itself whether that is so: their `person` record is then signed by that key. To
anybody else an app gives none, whatever `people` said. It says how somebody is confirmed; no app can confirm anybody.
To a confirmed person it is given without a further stop. That another confirmed person has the same name, or that the
confirmation was revoked, the phone cannot see; the machine that lends does.

The phone writes down whom it signs something about, by the whole id and the name. In every change, also a taking
back, when a name leads to another id than the phone knew ("The same name", §1), or an id to another name, it says so,
with some digits of both ids to tell them apart, and signs nothing until its person has said that this is right.

A name is shown with letters, ASCII digits, spaces, and `.`, `_`, `'` and `-`; anything else in it as `_`; and 40
characters of it. Where it has letters of more than one alphabet, that is said. Beside it stand the first eight digits
of the id, and who let that person in where it was not the house itself. Eight digits tell two people of one name apart.
They prove nothing: somebody with time finds a key that has the same eight.

*The code that an app shows* is a QR code of `hermod:key/<houseId>/<key>`, each id whole, as 64 hex digits: the id of
the key of a phone that waits to be signed for. The app makes it from what it keeps itself. The phone that reads it
compares all of it with the id that it would sign for. It is no secret, and lets nobody in; and no other code is taken
for it. A page in a browser can draw one too, of whatever key the machine with the page likes. That is why it is asked
first how the other phone read the code.

What a phone cannot see is what it is not shown: that one of these records was revoked since, or that a newer one says
otherwise.

*Taking back.* The id of an act is a hash of all that it says (§1, "A record"), so that a phone knows what it is shown
to be the thing with that id, without its signature. The sentence that the person reads is made from it. Somebody whom
the phone cannot name is called that, with the digits, and hinders no taking back. When fewer records were signed than
belong to a change, the app does not say that it is done, whatever the machine with the page says.

The phone also keeps what it has signed itself, until it would have ended: what it gave, and says when the machine with
the page does not show it; and what it took back, with when. That the house has heard of a taking back, no phone can
know.

**A person's own cameras and microphones.** A camera or a microphone that a machine lends belongs to one person: it is
private data of theirs (§1), and only they can give the use of it. Their phone shows them which they have, gives one to
one person or to one program of the house, and takes that back.

The name of the data is `thing-` and the first 26 hex digits of the SHA-256 of these texts, each as its length in four
bytes and then its UTF-8: `hermod`, `thing`, `houseId`, the id of the machine that has it, the id of the person whose it
is, the sort (`camera` or `microphone`), the name that it was set up under, and its seed: 32 hex digits, which its
machine made once and tells its owner. So another machine, another camera or another owner is another name, and the
phone works it out from what its person read. A program that lives in somebody's account is given none, because it
cannot be told from whatever else runs there; and nobody gives one to themself.

- `senses` answers `{"senses": [...]}`, each with `name`, `sort`, `machine` (its name), `state` (`free`, `in use` or
  `not lent now`), and where somebody has it now, `person`, `personsMachine` and `until`. With `give`, each has `args`:
  `what` (the name of the data), `called`, `at` (the machine's id), `sort` and `seed`. Nobody is told of another's.
- `gave`, what this person gave, names a camera or a microphone when the phone says `senses` with it; without it, it
  says only that something of the person's own was given.
- An asking, somebody who asks for a camera, comes among the `proposals`, with `asking`, and with `args` as above and
  `who` (`person:id:` and an id), `named` and `once`; `confirmed` beside `args` says whether the house has confirmed
  whoever asks. The answer to it is a grant for ten minutes. Not to answer is no.

A phone that was removed, whose record has run out (the `key` or `person` record of a phone lasts 366 days at most), or
whose person was removed from the house, gets `the house does not know this phone any more` at its next question.
Nothing is sent to it before that.

**What programs tell a person, and ask them.** A program of the house leaves notes and questions for a person who
said that it may (with a grant to `write` their `notices`, §1, "Private data"). They wait on the machine where the
program lives. `told` answers `{"told": [...]}`, each with `id`, `machine`, `program` (its name), `programId`, `at`,
`text`, and perhaps `opens` and `answers`. They are a program's words and not the house's: a phone shows them as
that, under the program's name, and so that they cannot be taken for anything that the house asks to have signed.
`told-done` with `machine` and `id` dismisses one: its person has read it, or will not answer it. With `opens`, the
phone may send `say` to that program with `frame` = `opens`.

A note with `answers` is a question, and its answer is the third thing that a phone signs, beside a record and a
request. The phone signs it when its person has chosen one of the answers to the words as it showed them, and makes the
bytes itself from what it showed, once it has seen in the program's `person` record that `programId` goes by the name
that it shows: texts `hermod/3`, `answer`, `houseId`, `programId`, `person`, `key`, the question's `id`, its `text`, the
answers joined by new lines, the one chosen; and the moment, a number. A text is its length in four bytes and then its
UTF-8, and a number is eight bytes, as everywhere. It sends `answer` with `machine`, `id`, `chosen`, `at` and
`signature`. The machine where the question waits makes the same bytes from the words that it holds, checks the
signature against the key that the request came with, accepts only a moment within two minutes of its own, and hands the
program the bytes and the signature. Nothing in the house changes because of it.

**A program's own page.** The answer to `say` may hold `page`: HTML that a program of the house wrote. It is the
program's and not the house's, so a phone shows it shut in (sandboxed): where it can load nothing, go nowhere and
reach nothing that the phone keeps, least of all its key; under a bar of the phone's own that says whose page it is;
and never where the phone asks its person to sign or to type a PIN.

- An app on the phone writes `<meta http-equiv="Content-Security-Policy">` with
  `default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src data:` into the page before
  anything of the program's, and loads it into a web view that has no network, no files and no storage, and that
  refuses every navigation.
- A browser cannot shut in a page that it holds as text: a frame made from text lives by the rules of the page around
  it. So the page for phones says `keep` = `yes` with `say`. The machine then keeps the program's page for two minutes,
  and sixteen pages at most, and answers with `frame`, a name of 32 characters (letters, digits, `-` and `_`) that
  nobody can guess, in place of `page`. `GET /frame/<name>` gives the page with
  `Content-Security-Policy: sandbox allow-scripts;`, the policy of the bullet above, and
  `base-uri 'none'; form-action 'none'; frame-ancestors 'self'`, so that it has no origin however it is opened; and
  gives nothing to a browser that says, with `Sec-Fetch-Dest`, that it wants it for anything but a frame. The house's
  own page shows nothing inside itself that is not from its own address (`frame-src 'self'`).

The phone puts one function into the page, `house.say(text)`. What the page says with it, at most 100 KB and one
thing at a time, the phone sends as `say` with `frame` in place of `text`, in its person's name, to the program whose
page it is and to no other. The answer's `text` goes back into the page; an answer with a `page` takes the place of
the one that is shown.

**A phone lends its own model.** A phone has no copy of the house list, so it cannot tell who may ask. The machine
with the page runs the door for it: it offers the phone's model as a `model` of its own, with the phone's data under
`residency` as its person's private data (§1, "Private data"), accepts requests as for any offer, and hands the phone
those that name that data. The phone uses two questions for this, and no request is signed for either:

- `lend` with `model`, the model's name: lowercase letters, digits, dots and dashes, 48 at most. The phone lends from
  this moment, and the question is held for up to fifteen seconds. The answer is `{"lending": true, "phone"}`, with the
  16 digits by which this phone's model is given to others, and, when there is something to answer, `job`, `prompt`,
  `system` and `tokens`, the most that it may write. With `stop` the phone lends no more: `{"lending": false}`.
- `lent` with `job`, and either `text` and `tokens` (what it read and wrote together, or less than zero if it cannot
  say), or `failed`: why not, in words that whoever asked is told.

A phone lends for as long as it goes on asking: one that has not asked for 45 seconds lends no more, and its offer is
gone. It answers one request at a time, and only `inference.chat`. A request that it has not fetched within 30
seconds was not begun; one that it fetched and did not answer within four minutes has failed. The machine with the
page reads what is asked and what is answered, as a carrier does, and keeps neither.

**Whom the phone believes.** The machine shows a certificate that the house made for that one address, signed by a
certificate authority of the house that can vouch for nothing else; `/hermod.crt` gives the authority, and `/about`
answers `{"houseId", "machineId", "own"}`, with `own` saying whether the certificate is the house's own. The link says
which authority to expect, by its print, and the link comes from the screen of somebody of the house: so a phone that
can check a certificate believes the authority with that print and no other, from the first moment. A browser cannot,
and warns once. Under a public name, such as one of Tailscale, the page is believed as any web site is, and the link
has no print.

When the machine serves the page at more than one address (for example, at home and in Tailscale), an authenticated
`me` answer may also carry `ways`: an array of `{"url", "authority"}` objects in order (home first), where `authority`
is the base64-encoded DER of the house authority for that address or empty when served under a publicly trusted
certificate. Unauthenticated `/about` never lists `ways`. An app may try each address in `ways` when the current one is
unreachable, remembering whichever last answered.

## §9 Devices

A machine lends a device that is attached to it for a time, to one person at one other machine. This section says how a
device is offered and asked for, and then, byte by byte, what is said over the connection of a loan with the two sorts
that are lent by what is done with them: storage and a scanner. What goes over it with the other sorts is the stream or
the protocol of the tool that carries them (a document, raw sound, an MPEG transport stream, `usbip`).

### The offer

A device is an offer of kind `service` with `what` = its **sort**, a colon, and the name that it is lent under, such as
`printer:paper`. The name is 2 to 31 lowercase letters, digits and dashes, and begins with a letter. The sorts of this
version:

| sort | what it is |
|---|---|
| `usb` | a USB device, attached to the machine that borrows it as if it were plugged in there |
| `printer`, `speakers`, `screen` | each takes a stream and does one thing with it |
| `storage` | what is on a stick, a disk or a card, read and written by the machine that it is plugged into |
| `scanner` | a scanner, used by the machine that it is plugged into |

A camera and a microphone are devices too, and are never announced (§1, "Private data", and §8).

**A sort that a machine does not know.** The announcement is believed all the same. The machine that hears it shows the
offer by its `what`, and neither borrows it nor lets anybody give it from there; everything else that is announced with
it is used as before. A grant that names it and was signed elsewhere is kept and passed on like any other, and counts at
the machine that lends the device. So a new sort needs no new version of this protocol: whoever does not know it can do
nothing with it, and the machine that lends it is always one that does. `storage` and `scanner` came with version 0.4.0
of the reference program, and a machine with 0.3.0 does just this with them.

### Who may

A device takes a grant of its own: only one that names its `what` or its offer lets somebody use it, or the right to
manage it together with a grant to use it. A grant for all that a machine offers, or for everything, does not.

`use` alone, for `storage`, is to **read** it. To write to it as well, one and the same grant says `use` and `write`.
The machine that lends the device decides this, when the loan begins and for as long as it lasts: if the grant ends, or
says `write` no more, the loan ends.

### The loan

The task type is `hermod.device`, sent to the device's offer.

| params | meaning |
|---|---|
| `open`, `certificate`, `for` | lend it: `open` is empty; `certificate` is that of the asking end, in PEM, made for this loan alone; `for` how long, in minutes, 720 at most |
| `write` | with `open`, for `storage` only: a loan that may write. Empty. Without it the loan is for reading, whatever the grant says |
| `close` | give it back. The answer is `{"lent": false}`; with `"back": false` in it, the loan is over but the machine has not let go of the device yet: what was written may still be on its way to it, and it should stay plugged in. For `storage`, `"unplug": true` in it says that the machine has just looked, and that nothing of it has the device mounted or open: it can be pulled out. Where neither is in the answer, or none comes, nothing is known of that. Both are said only to whoever had the device last |
| none of these | how it is |

A machine that cannot lend the device just now refuses with `this device cannot be lent now`. Where whoever asked can do
something about it, a colon and one of three kinds of reason follow: that it is in use at that machine, that nothing is
plugged in there or no card is in the reader, or that it is of a kind that is not lent. What the machine found is not
said.

The answer to `open` is a JSON object: `lent` (true), `sort`, `address` and `port` where the machine waits for this
loan, optionally `addresses` (a list of reachable IPv4 addresses, home first, when the machine lends at more than one),
`certificate`, that of its own end (covering every listed address in its Subject Alternative Names), `until`
(milliseconds since 1970), `once` (whether one connection is all that it takes), and `told`, a few words of the sort.
For `storage` this is `{"answers": "files1"}`, and for `scanner` `{"answers": "scan1"}`: which of the two conversations
below is spoken. A machine that does not know the word there gives the device back.

The asking end connects to that address with TLS 1.3. Each end lets in the certificate of the other, and no other. A
loan takes several connections. It ends when it is given back, when its time or its grant is over, when somebody at the
machine that lends takes it back, or when the device, or the card in it, is taken out; then the connections end. A
machine whose system cannot tell one card from another (Linux before 5.15) does not notice a card that is exchanged
quickly, and lends what can be taken out for reading only.

### Messages

Both conversations are made of messages, in both directions: a word of 1 to 16 lowercase letters, a space, a number in
decimal without zeros in front, a line feed (one byte, 10), and then as many bytes as the number says, 65536 at most.
For example `look 6`, a line feed, `photos`. Below, "`look` *path*" is a message with that word and those bytes, and
where no bytes are named there are none. Texts are UTF-8. An end that hears anything else closes the connection.

Whoever borrowed the device speaks first, and asks one thing after the other. The machine that lends answers each before
the next. It may send `wait` at any time in an answer: it is still at work. An end that hears nothing for a minute,
where an answer is due, may take the other for gone.

**`no`** *why* ends an answer: it was not done. *why* is one of these words, and names no file:

| *why* | |
|---|---|
| `missing` | there is no such thing on it; or no scanner is found |
| `kind` | it is not a file |
| `name` | that is no path, or a name in it is one that cannot be had there |
| `there` | something has that name already |
| `reading` | the loan is for reading |
| `closed` | the file system does not let everybody at it |
| `full`, `large` | there is not enough room; a file there cannot be so large |
| `gone` | the device cannot be read or written any more, or what is in it is not what was in it when the loan began: a card was taken out or exchanged |
| `changed`, `short` | the file changed while it was read; less came than was said |
| `order`, `unknown` | this cannot follow here; there is no such message |
| `busy`, `mode`, `resolution` *which it has* | of a scanner: it does not answer; it does not scan so; not as fine as that |
| `failed` | anything else |

### Storage (`files1`)

**A path** is names with a `/` between them, 64 at most, and is empty for the top of the device. A path in which a name
is empty, `.` or `..`, or holds a zero byte, is refused with `name`; so a path never begins or ends with `/`, and
nothing has two paths. The machine that lends goes from folder to folder and never through a link. A size and a moment
(seconds since 1970) are decimal numbers.

- `look` *path*: what is in a folder. For each thing `folder`, `file` or `other`, each with *size* a space *moment* a
  space *name*; the name is the bytes that the device has, to the end of the message. `other` is a link or anything else
  that is neither, and cannot be asked for. The size counts only for a file. In no order. Then `end`.
- `get` *path*: a file. `file` with *size* a space *moment*; `data` *bytes*, as often as it takes; `end`. If something
  goes wrong on the way, `no` comes in place of the next `data` or of `end`. What came is the whole file only if `end`
  came and it has the size that was said.
- `put` *path*: a copy to the device, which will have this path. `ok`, or `no`. Then, each answered before the next:
  - `folder` *rest*: makes a folder. `ok`.
  - `file` *size* a space *moment* a space *rest*: `go`; then `data` *bytes*, as often as it takes, and `end`, from
    whoever copies; `ok` once it is written on the device. If something goes wrong between `go` and `end`, `no` comes at
    once. Whoever copies may stop sending the file, and then says `end` or closes the connection: until one of the two,
    nothing else is answered.
  - `done`: `ok` once the whole copy is on the device under its path.

  *rest* is a path below that of `put`. It is empty for the copy itself, which is said first: it is either one `file`,
  and nothing more follows but `done`, or a `folder`. Until `done` was answered, nothing is on the device under that
  path. What there is of the copy is called `.hermod-`, 16 hex digits, `.part`, beside it; and it is taken away when the
  copy ends in any other way, after a `no` or with the connection. If the device was pulled out just then, it stays
  under that name.

Nothing that is on the device is written over, renamed or deleted, and there is no message for it.

### A scanner (`scan1`)

- `scan` *how* a space *dpi* a space *width* a space *height*: one page. *how* is `colour` or `grey`, *dpi* the dots to
  an inch, and the size of the page is in tenths of a millimetre, from the corner where the scanner begins. The answer
  is `picture` with `png` a space *width* a space *height*, how much of the page is scanned, which is less where the
  glass is smaller; `data` *bytes*, as often as it takes; `end`. If the page could not be scanned to its end, `no` comes
  in place of `end`, and what came is no picture.

A feeder, and more than one page, are not in this conversation.
