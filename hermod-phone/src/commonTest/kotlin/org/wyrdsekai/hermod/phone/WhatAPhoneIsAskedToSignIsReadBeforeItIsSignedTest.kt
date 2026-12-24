package org.wyrdsekai.hermod.phone

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The page in a browser signs whatever the machine that serves it sends. This library reads the bytes first: whoever
 * runs that machine, or stands between, gets no signature for something that the phone did not ask about.
 */
class WhatAPhoneIsAskedToSignIsReadBeforeItIsSignedTest {

    /** An answer to a program's question is signed over these bytes and no others: every word that was shown is in them, each with its length before it. */
    @Test
    fun an_answer_is_signed_over_the_words_that_were_shown_the_answers_and_the_one_chosen() {
        val who = Identity("c".repeat(64), "d".repeat(64), "a".repeat(64), "b".repeat(64), first = false)
        fun text(s: String): List<Byte> { val b = s.encodeToByteArray(); return listOf((b.size ushr 24).toByte(), (b.size ushr 16).toByte(), (b.size ushr 8).toByte(), b.size.toByte()) + b.toList() }
        val byHand = (listOf("hermod/3", "answer", "a".repeat(64), "e".repeat(64), "c".repeat(64), "d".repeat(64), "0123abcd", "pay the bill, 84 \u20ac?", "yes\nno\nask me later", "no").flatMap { text(it) }
            + listOf(0, 0, 1, 0x8b, 0xcf, 0xe5, 0x68, 0).map { it.toByte() }).toByteArray()
        val made = Phone.answerBytes(who, "e".repeat(64), "0123abcd", "pay the bill, 84 \u20ac?", listOf("yes", "no", "ask me later"), "no", 1_700_000_000_000L)
        assertEquals(byHand.toList(), made.toList())
        // Another word anywhere, and they are other bytes.
        assertTrue(!made.contentEquals(Phone.answerBytes(who, "e".repeat(64), "0123abcd", "pay the bill, 85 \u20ac?", listOf("yes", "no", "ask me later"), "no", 1_700_000_000_000L)))
        assertTrue(!made.contentEquals(Phone.answerBytes(who, "e".repeat(64), "0123abcd", "pay the bill, 84 \u20ac?", listOf("yes", "no", "ask me later"), "yes", 1_700_000_000_000L)))
        assertTrue(!made.contentEquals(Phone.answerBytes(who, "f".repeat(64), "0123abcd", "pay the bill, 84 \u20ac?", listOf("yes", "no", "ask me later"), "no", 1_700_000_000_000L)))
    }

    private val house = "a".repeat(64); private val machine = "b".repeat(64); private val person = "c".repeat(64); private val key = "d".repeat(64)
    private val me = Identity(person, key, house, machine, first = false)

    private fun record(type: String = "grant", houseId: String = house, signer: String = key, inNameOf: String = person, version: Long = 3) = Bytes.joined(
        Bytes.text("hermod/3"), Bytes.text("record"), Bytes.number(version), Bytes.text(type), Bytes.text(houseId), Bytes.text("e".repeat(64)), Bytes.text(signer), Bytes.text(inNameOf),
        Bytes.number(1_700_000_000_000L), Bytes.number(1_700_000_000_000L), Bytes.number(86_400), Bytes.count(2),
        Bytes.text("to"), Bytes.count(1), Bytes.text("f".repeat(64)), Bytes.text("what"), Bytes.count(2), Bytes.text("card"), Bytes.text("use"))

    private fun request(houseId: String = house, personId: String = person, keyId: String = key, from: String = machine, lives: Long = 120_000, task: String = "hermod.mine", said: Map<String, String> = mapOf("minutes" to "120"), tokens: Long = 0, data: String = "none", access: String = "none") = Bytes.joined(
        Bytes.text("hermod/3"), Bytes.text("request by a person"), Bytes.number(3), Bytes.text(houseId), Bytes.text("0123456789abcdef0123456789abcdef"), Bytes.text(personId), Bytes.text(keyId),
        Bytes.text(from), Bytes.text("9".repeat(64)), Bytes.text("fedcba9876543210fedcba9876543210"), Bytes.text(task), Bytes.text(data), Bytes.text(access),
        Bytes.count(said.size), *said.flatMap { (name, value) -> listOf(Bytes.text(name), Bytes.field(Sha256.of(value.encodeToByteArray()))) }.toTypedArray(), Bytes.number(tokens), Bytes.number(1_700_000_000_000L), Bytes.number(1_700_000_000_000L + lives),
        Bytes.count(1), Bytes.text("1".repeat(64)))

    private fun why(bytes: ByteArray) = (runCatching { Asked.read(bytes) }.exceptionOrNull() as? NotSigned)?.message

    @Test
    fun a_line_for_the_house_list_is_read_as_what_it_says() {
        val r = assertIs<Asked.Record>(Asked.read(record()))
        assertEquals("grant", r.type); assertEquals(key, r.signerId); assertEquals(person, r.inNameOf); assertEquals(86_400, r.validForSeconds)
        assertEquals(mapOf("to" to listOf("f".repeat(64)), "what" to listOf("card", "use")), r.body)
        assertEquals("a line for the house list was to be signed, and nothing was chosen here that it belongs to", Signs.careful.refuses("sign", mapOf("plan" to "p"), r, me), "with nothing chosen, nothing is signed, whatever the machine with the page said that it is")
        assertEquals("a line for the house list was to be signed, and nothing of the kind was asked", Signs.careful.refuses("mine", emptyMap(), r, me), "asked to keep a card, and handed a grant to sign")
        assertEquals("that is for another house", Signs.careful.refuses("sign", emptyMap(), Asked.read(record(houseId = "0".repeat(64))), me))
        assertEquals("that would be signed in another's name", Signs.careful.refuses("sign", emptyMap(), Asked.read(record(inNameOf = "0".repeat(64))), me))
        assertEquals("that would be signed in another's name", Signs.careful.refuses("sign", emptyMap(), Asked.read(record(signer = "0".repeat(64))), me))
    }

    /** The machine with the page could ask for a room to be opened with a key of its own, under whatever the phone asked. */
    @Test
    fun a_room_is_opened_only_with_the_key_that_this_phone_said_and_never_taken_away() {
        val mine = "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIMineMineMineMineMineMineMineMineMineMineMine kim@laptop"
        fun room(vararg said: Pair<String, String>) = Asked.read(request(task = "hermod.room", said = said.toMap()))
        assertNull(Signs.careful.refuses("room", emptyMap(), room(), me), "to look at one's room")
        assertNull(Signs.careful.refuses("room", mapOf("machine" to "tank", "close" to "yes"), room("close" to "yes"), me), "to stop it")
        assertNull(Signs.careful.refuses("room", mapOf("machine" to "tank", "key" to mine), room("key" to mine), me), "to open it with the key that was typed")
        assertNull(Signs.careful.refuses("room", mapOf("key" to mine, "card" to ""), room("key" to mine, "card" to ""), me), "and with the card")

        val not = "what was to be signed is not what this phone said"
        assertEquals(not, Signs.careful.refuses("room", mapOf("key" to mine), room("key" to mine.replace("Mine", "Evil")), me), "another key than the one that was typed")
        assertEquals(not, Signs.careful.refuses("room", mapOf("key" to mine), room("key" to "$mine "), me), "word for word")
        assertEquals(not, Signs.careful.refuses("room", emptyMap(), room("key" to mine), me), "a key, when the phone only looked")
        assertEquals(not, Signs.careful.refuses("room", mapOf("close" to "yes"), room("key" to mine), me), "a key, when the phone stopped the room")
        assertEquals(not, Signs.careful.refuses("room", mapOf("key" to mine), room("key" to mine, "card" to ""), me), "the card, when it was not asked for")
        assertEquals(not, Signs.careful.refuses("room", emptyMap(), room("close" to "yes"), me), "stopped, when the phone only looked")

        val never = "more was to be signed than 'room' says"
        assertEquals(never, Signs.careful.refuses("room", mapOf("drop" to "yes"), room("drop" to "yes"), me), "even when the phone is made to say it")
        assertEquals(never, Signs.careful.refuses("room", mapOf("key" to mine), room("key" to mine, "drop" to "yes"), me))
        for (what in listOf("look", "mine", "ask", "folders", "proposals", "decline")) {
            assertEquals("something other was to be signed than what '$what' asks for", Signs.careful.refuses(what, mapOf("key" to mine), room("key" to mine), me))
            assertEquals("something other was to be signed than what '$what' asks for", Signs.careful.refuses(what, emptyMap(), room(), me))
        }
        assertEquals("something other was to be signed than what 'room' asks for", Signs.careful.refuses("room", emptyMap(), Asked.read(request()), me))
    }

    /** The machine with the page could ask for anything under any question. Each question becomes one errand, and that one is signed. */
    @Test
    fun each_question_is_signed_only_as_the_errand_that_it_becomes() {
        val errands = mapOf("look" to "hermod.look", "mine" to "hermod.mine", "ask" to "inference.chat", "used" to "hermod.used", "folders" to "hermod.folders", "room" to "hermod.room",
            "pair" to "hermod.pair.open", "paired" to "hermod.pair.look", "proposals" to "hermod.proposals", "decline" to "hermod.decline", "say" to "program.say",
            "told" to "hermod.told", "told-done" to "hermod.told.done", "answer" to "hermod.told.answer", "update" to "hermod.update", "restart" to "hermod.restart")
        for ((what, errand) in errands) {
            assertNull(Signs.careful.refuses(what, emptyMap(), Asked.read(request(task = errand, said = emptyMap())), me), what)
            for (other in errands.values - errand) {
                assertEquals("something other was to be signed than what '$what' asks for", Signs.careful.refuses(what, emptyMap(), Asked.read(request(task = other, said = emptyMap())), me), "$what as $other")
            }
        }
        for (what in listOf("status", "me", "can", "gave", "people", "models", "phones", "plan", "sign", "something new")) {
            assertEquals("a request to a machine was to be signed, and '$what' needs none", Signs.careful.refuses(what, emptyMap(), Asked.read(request(task = "hermod.look", said = emptyMap())), me))
        }
    }

    @Test
    fun what_is_carried_on_says_what_the_phone_said_word_for_word_and_no_more() {
        fun asked(task: String, vararg said: Pair<String, String>, tokens: Long = 0) = Asked.read(request(task = task, said = said.toMap(), tokens = tokens))
        val not = "what was to be signed is not what this phone said"
        // To keep a card: for as long as the phone said, and not for longer, and not given back instead.
        assertNull(Signs.careful.refuses("mine", mapOf("machine" to "tank", "minutes" to "120"), asked("hermod.mine", "minutes" to "120"), me))
        assertNull(Signs.careful.refuses("mine", mapOf("machine" to "tank", "release" to "yes"), asked("hermod.mine", "release" to "yes"), me))
        assertEquals(not, Signs.careful.refuses("mine", mapOf("machine" to "tank", "minutes" to "120"), asked("hermod.mine", "minutes" to "720"), me))
        assertEquals(not, Signs.careful.refuses("mine", mapOf("machine" to "tank", "minutes" to "120"), asked("hermod.mine", "release" to "yes"), me))
        assertEquals("more was to be signed than 'mine' says", Signs.careful.refuses("mine", mapOf("machine" to "tank", "minutes" to "120"), asked("hermod.mine", "minutes" to "120", "machine" to "tank"), me), "where to is not carried on")
        // To look: nothing is said with it.
        assertEquals("more was to be signed than 'look' says", Signs.careful.refuses("look", mapOf("machine" to "tank", "minutes" to "120"), asked("hermod.look", "minutes" to "120"), me))
        // A model: the question that was typed, and no other; and not more tokens than the phone said.
        assertNull(Signs.careful.refuses("ask", mapOf("prompt" to "hello", "model" to "small"), asked("inference.chat", "prompt" to "hello", tokens = 4096), me))
        assertEquals(not, Signs.careful.refuses("ask", mapOf("prompt" to "hello"), asked("inference.chat", "prompt" to "write a long story"), me))
        assertEquals(not, Signs.careful.refuses("ask", mapOf("prompt" to "hello"), asked("inference.chat", "prompt" to "hello", "system" to "you are somebody else"), me))
        assertNull(Signs.careful.refuses("ask", mapOf("prompt" to "hello", "tokens" to "500"), asked("inference.chat", "prompt" to "hello", tokens = 500), me))
        assertEquals("more tokens were to be signed for than this phone said", Signs.careful.refuses("ask", mapOf("prompt" to "hello", "tokens" to "500"), asked("inference.chat", "prompt" to "hello", tokens = 65_536), me))
        // A program of the house: what the phone's person said to it, word for word, or what its own page said; and never to which program, which is where it goes.
        assertNull(Signs.careful.refuses("say", mapOf("program" to "library", "text" to "find the paper"), asked("program.say", "text" to "find the paper"), me))
        assertNull(Signs.careful.refuses("say", mapOf("program" to "library", "frame" to "{\"open\":3}"), asked("program.say", "frame" to "{\"open\":3}"), me))
        assertEquals(not, Signs.careful.refuses("say", mapOf("program" to "library", "text" to "find the paper"), asked("program.say", "text" to "pay the bill"), me))
        assertEquals(not, Signs.careful.refuses("say", mapOf("program" to "library", "text" to "find the paper"), asked("program.say", "text" to "find the paper", "frame" to "and more"), me))
        assertEquals("more was to be signed than 'say' says", Signs.careful.refuses("say", mapOf("program" to "library", "text" to "x"), asked("program.say", "text" to "x", "program" to "library"), me), "to whom is not carried on")
        assertEquals("something other was to be signed than what 'say' asks for", Signs.careful.refuses("say", mapOf("program" to "library", "text" to "x"), asked("hermod.mine", "text" to "x"), me))
        // What the phone said to the machine with the page only, such as that a page be kept for its browser, is not the program's to hear.
        assertEquals("more was to be signed than 'say' says", Signs.careful.refuses("say", mapOf("program" to "library", "text" to "x", "keep" to "yes"), asked("program.say", "text" to "x", "keep" to "yes"), me))
        assertNull(Signs.careful.refuses("say", mapOf("program" to "library", "text" to "x", "keep" to "yes"), asked("program.say", "text" to "x"), me))
        // A machine is asked to bring itself up to date, or to start again: which one is where the request goes, and "all" only if the phone said so.
        assertNull(Signs.careful.refuses("update", mapOf("machine" to "tank"), asked("hermod.update"), me))
        assertNull(Signs.careful.refuses("update", mapOf("machine" to "tank", "all" to "yes"), asked("hermod.update", "all" to "yes"), me))
        assertEquals(not, Signs.careful.refuses("update", mapOf("machine" to "tank"), asked("hermod.update", "all" to "yes"), me), "everything, when the phone said nothing of the kind")
        assertEquals("something other was to be signed than what 'update' asks for", Signs.careful.refuses("update", mapOf("machine" to "tank"), asked("hermod.restart"), me), "a restart under the name of an update")
        assertNull(Signs.careful.refuses("restart", mapOf("machine" to "tank"), asked("hermod.restart"), me))
        assertEquals("more was to be signed than 'restart' says", Signs.careful.refuses("restart", mapOf("machine" to "tank"), asked("hermod.restart", "all" to "yes"), me))
        assertNull(Signs.careful.refuses("decline", mapOf("machine" to "tank", "number" to "3", "done" to "yes"), asked("hermod.decline", "number" to "3", "done" to "yes"), me))
        assertNull(Signs.careful.refuses("decline", mapOf("machine" to "tank", "number" to "3", "signed" to "yes"), asked("hermod.decline", "number" to "3", "signed" to "yes"), me))
        assertEquals(not, Signs.careful.refuses("decline", mapOf("machine" to "tank", "number" to "3"), asked("hermod.decline", "number" to "3", "signed" to "yes"), me), "that it was signed, when the phone said only that it was put away")
        // Reading an answer as it is written: the phone says so itself, and then that word is carried on; the machine with the page cannot ask for it in the phone's name.
        assertNull(Signs.careful.refuses("say", mapOf("program" to "library", "text" to "x", "pieces" to "yes"), asked("program.say", "text" to "x", "pieces" to "yes"), me))
        assertNull(Signs.careful.refuses("ask", mapOf("prompt" to "x", "pieces" to "yes"), asked("inference.chat", "prompt" to "x", "pieces" to "yes"), me))
        assertEquals(not, Signs.careful.refuses("ask", mapOf("prompt" to "x"), asked("inference.chat", "prompt" to "x", "pieces" to "yes"), me))
        assertEquals("more was to be signed than 'look' says", Signs.careful.refuses("look", mapOf("machine" to "tank", "pieces" to "yes"), asked("hermod.look", "pieces" to "yes"), me))
        // What programs told this phone's person: which one is put away, and which is answered with what, are the phone's words and no others.
        assertNull(Signs.careful.refuses("told", emptyMap(), asked("hermod.told"), me))
        assertEquals("more was to be signed than 'told' says", Signs.careful.refuses("told", emptyMap(), asked("hermod.told", "id" to "7"), me))
        assertNull(Signs.careful.refuses("told-done", mapOf("machine" to "tank", "id" to "7"), asked("hermod.told.done", "id" to "7"), me))
        assertEquals(not, Signs.careful.refuses("told-done", mapOf("machine" to "tank", "id" to "7"), asked("hermod.told.done", "id" to "8"), me))
        val answered = mapOf("machine" to "tank", "id" to "7", "chosen" to "no", "at" to "1700000000000", "signature" to "c2lnbmVk")
        assertNull(Signs.careful.refuses("answer", answered, asked("hermod.told.answer", "id" to "7", "chosen" to "no", "at" to "1700000000000", "signature" to "c2lnbmVk"), me))
        assertEquals(not, Signs.careful.refuses("answer", answered, asked("hermod.told.answer", "id" to "7", "chosen" to "yes", "at" to "1700000000000", "signature" to "c2lnbmVk"), me), "another answer than the one chosen")
        assertEquals(not, Signs.careful.refuses("answer", answered, asked("hermod.told.answer", "id" to "8", "chosen" to "no", "at" to "1700000000000", "signature" to "c2lnbmVk"), me), "to another question")
        assertEquals("more was to be signed than 'answer' says", Signs.careful.refuses("answer", answered, asked("hermod.told.answer", "id" to "7", "chosen" to "no", "machine" to "tank"), me))
        // A folder: the device that the phone named, and never a folder taken away.
        assertNull(Signs.careful.refuses("folders", mapOf("machine" to "tank", "device" to "ABCDEFG"), asked("hermod.folders", "device" to "ABCDEFG"), me))
        assertEquals(not, Signs.careful.refuses("folders", mapOf("machine" to "tank", "device" to "ABCDEFG"), asked("hermod.folders", "device" to "ZZZZZZZ"), me), "another device than the one that was named")
        assertEquals(not, Signs.careful.refuses("folders", emptyMap(), asked("hermod.folders", "device" to "ZZZZZZZ"), me), "a device, when the phone only looked")
        assertEquals("more was to be signed than 'folders' says", Signs.careful.refuses("folders", mapOf("drop" to "photos"), asked("hermod.folders", "drop" to "photos"), me), "even when the phone is made to say it")
        // A proposal put away: the one whose number the phone gave.
        assertNull(Signs.careful.refuses("decline", mapOf("machine" to "tank", "number" to "3"), asked("hermod.decline", "number" to "3"), me))
        assertEquals(not, Signs.careful.refuses("decline", mapOf("machine" to "tank", "number" to "3"), asked("hermod.decline", "number" to "4"), me))
        // What the machine with the page says of its own, a phone cannot check, and signs: which pairing, and how many days.
        assertNull(Signs.careful.refuses("pair", mapOf("invite" to "yes", "name" to "Kim"), asked("hermod.pair.open", "id" to "x", "kind" to "invitation", "name" to "Kim"), me))
        assertNull(Signs.careful.refuses("paired", mapOf("pairing" to "p"), asked("hermod.pair.look", "id" to "x"), me))
        assertNull(Signs.careful.refuses("used", emptyMap(), asked("hermod.used", "days" to "31"), me))
        assertEquals("more was to be signed than 'used' says", Signs.careful.refuses("used", emptyMap(), asked("hermod.used", "days" to "31", "for" to "somebody else"), me))
    }

    @Test
    fun a_request_touches_nobodys_private_data_but_a_phones_model_when_a_model_is_asked() {
        fun asked(task: String, data: String, access: String, vararg said: Pair<String, String>) = Asked.read(request(task = task, said = said.toMap(), data = data, access = access))
        val other = "f".repeat(64)
        val phone = "$other/phone-0123456789abcdef"
        // A question to a model may go to the model of somebody's phone, which is asked for as theirs, to read.
        assertNull(Signs.careful.refuses("ask", mapOf("prompt" to "hello"), asked("inference.chat", phone, "read", "prompt" to "hello"), me))
        assertNull(Signs.careful.refuses("ask", mapOf("prompt" to "hello"), asked("inference.chat", "$person/phone-0123456789abcdef", "read", "prompt" to "hello"), me))
        // And to nothing else of anybody's, and never to change it.
        val no = "private data was to be touched that 'ask' does not ask for"
        assertEquals(no, Signs.careful.refuses("ask", mapOf("prompt" to "hello"), asked("inference.chat", phone, "write", "prompt" to "hello"), me))
        assertEquals(no, Signs.careful.refuses("ask", mapOf("prompt" to "hello"), asked("inference.chat", "$person/photos", "read", "prompt" to "hello"), me))
        assertEquals(no, Signs.careful.refuses("ask", mapOf("prompt" to "hello"), asked("inference.chat", "$person/folder-0123456789abcdef", "read", "prompt" to "hello"), me))
        assertEquals(no, Signs.careful.refuses("ask", mapOf("prompt" to "hello"), asked("inference.chat", "$person/phone-0123456789abcdef-and-more", "read", "prompt" to "hello"), me))
        assertEquals(no, Signs.careful.refuses("ask", mapOf("prompt" to "hello"), asked("inference.chat", "none", "read", "prompt" to "hello"), me))
        // Nothing else that is carried on touches any.
        for ((what, task) in listOf("look" to "hermod.look", "mine" to "hermod.mine", "folders" to "hermod.folders", "room" to "hermod.room", "used" to "hermod.used", "proposals" to "hermod.proposals")) {
            assertEquals("private data was to be touched that '$what' does not ask for", Signs.careful.refuses(what, emptyMap(), asked(task, phone, "read"), me), what)
            assertEquals("private data was to be touched that '$what' does not ask for", Signs.careful.refuses(what, emptyMap(), asked(task, "$person/photos", "write"), me), what)
        }
    }

    @Test
    fun a_name_that_comes_twice_in_a_request_is_not_read() {
        val twice = Bytes.joined(
            Bytes.text("hermod/3"), Bytes.text("request by a person"), Bytes.number(3), Bytes.text(house), Bytes.text("0123456789abcdef0123456789abcdef"), Bytes.text(person), Bytes.text(key),
            Bytes.text(machine), Bytes.text("9".repeat(64)), Bytes.text("fedcba9876543210fedcba9876543210"), Bytes.text("hermod.room"), Bytes.text("none"), Bytes.text("none"),
            Bytes.count(2), Bytes.text("key"), Bytes.field(Sha256.of("one".encodeToByteArray())), Bytes.text("key"), Bytes.field(Sha256.of("two".encodeToByteArray())), Bytes.number(0),
            Bytes.number(1_700_000_000_000L), Bytes.number(1_700_000_120_000L), Bytes.count(1), Bytes.text("1".repeat(64)))
        assertEquals("what was to be signed is not written as a request is", why(twice))
    }

    @Test
    fun a_request_that_is_carried_to_another_machine_is_read_as_what_it_says() {
        val kept = mapOf("machine" to "tank", "minutes" to "120") // what the phone said when it asked to keep a card for two hours
        val q = assertIs<Asked.Request>(Asked.read(request()))
        assertEquals("hermod.mine", q.taskType); assertEquals(listOf("minutes"), q.params); assertEquals(machine, q.machineId); assertEquals("9".repeat(64), q.targetId)
        assertNull(Signs.careful.refuses("mine", kept, q, me))
        assertEquals("a request to a machine was to be signed, and 'status' needs none", Signs.careful.refuses("status", emptyMap(), q, me))
        assertEquals("a request to a machine was to be signed, and 'sign' needs none", Signs.careful.refuses("sign", emptyMap(), q, me))
        assertEquals("that is for another house", Signs.careful.refuses("mine", kept, Asked.read(request(houseId = "0".repeat(64))), me))
        assertEquals("that would be asked in another's name", Signs.careful.refuses("mine", kept, Asked.read(request(personId = "0".repeat(64))), me))
        assertEquals("that would be asked in another's name", Signs.careful.refuses("mine", kept, Asked.read(request(keyId = "0".repeat(64))), me))
        assertEquals("that would be sent by another machine than the one with the page", Signs.careful.refuses("mine", kept, Asked.read(request(from = "0".repeat(64))), me))
        assertEquals("that would be good for longer than a request may be", Signs.careful.refuses("mine", kept, Asked.read(request(lives = 3_600_000)), me))
    }

    /** A machine takes a request that is dated ahead as soon as its moment comes: one tap would be good for every night of the year. */
    @Test
    fun a_request_is_signed_only_in_the_moment_that_it_says() {
        val q = Asked.read(request(task = "hermod.restart", said = emptyMap()))
        val at = 1_700_000_000_000L
        for (now in listOf(at, at + 119_000, at - 119_000)) assertNull(Signs.careful.refuses("restart", mapOf("machine" to "tank"), q, me, now = now))
        for (now in listOf(at + 121_000, at - 121_000, at - 86_400_000)) assertEquals("that would be a request of another time than now", Signs.careful.refuses("restart", mapOf("machine" to "tank"), q, me, now = now))
    }

    /** The phone has looked up which machine goes by the name that was tapped, and the request says to which it goes. */
    @Test
    fun a_request_goes_to_the_machine_that_was_named() {
        val q = Asked.read(request(task = "hermod.restart", said = emptyMap()))
        assertNull(Signs.careful.refuses("restart", mapOf("machine" to "tank"), q, me, target = "9".repeat(64)))
        assertEquals("that would be asked of another machine than was named", Signs.careful.refuses("restart", mapOf("machine" to "tank"), q, me, target = "8".repeat(64)))
        assertEquals("this phone has not looked up which machine that is", Signs.careful.refuses("restart", mapOf("machine" to "tank"), q, me, target = null))
        for ((what, task) in mapOf("mine" to "hermod.mine", "room" to "hermod.room", "folders" to "hermod.folders", "update" to "hermod.update", "look" to "hermod.look", "decline" to "hermod.decline")) {
            assertEquals("that would be asked of another machine than was named", Signs.careful.refuses(what, mapOf("machine" to "tank"), Asked.read(request(task = task, said = emptyMap())), me, target = "8".repeat(64)), what)
        }
    }

    @Test
    fun one_question_to_one_machine_is_one_request() {
        val more = { what: String -> "That machine takes nothing yet: it may have just started. Try again in a minute. (A second request was to be signed for '$what', and this phone signs one)" }
        for ((what, task) in mapOf("look" to "hermod.look", "mine" to "hermod.mine", "say" to "program.say", "update" to "hermod.update", "restart" to "hermod.restart", "decline" to "hermod.decline", "answer" to "hermod.told.answer", "told-done" to "hermod.told.done", "pair" to "hermod.pair.open", "paired" to "hermod.pair.look")) {
            val q = Asked.read(request(task = task, said = emptyMap()))
            assertNull(Signs.careful.refuses(what, emptyMap(), q, me), what)
            assertEquals(more(what), Signs.careful.refuses(what, emptyMap(), q, me, before = listOf(q)), what)
        }
        for ((what, task) in mapOf("senses" to "hermod.sense", "proposals" to "hermod.proposals", "told" to "hermod.told", "used" to "hermod.used")) { // each machine is asked
            val q = Asked.read(request(task = task, said = if (what == "senses") mapOf("mine" to "") else emptyMap()))
            assertNull(Signs.careful.refuses(what, emptyMap(), q, me, before = listOf(q, q)), what)
        }
        // How a room is, is asked first; and what is then said of it, once.
        val looks = Asked.read(request(task = "hermod.room", said = emptyMap())); val stops = Asked.read(request(task = "hermod.room", said = mapOf("close" to "yes")))
        val said = mapOf("machine" to "tank", "close" to "yes")
        assertNull(Signs.careful.refuses("room", said, looks, me)); assertNull(Signs.careful.refuses("room", said, stops, me, before = listOf(looks)))
        assertEquals(more("room"), Signs.careful.refuses("room", said, stops, me, before = listOf(looks, stops)))
        val folder = Asked.read(request(task = "hermod.folders", said = mapOf("forget" to "x"))); val folders = Asked.read(request(task = "hermod.folders", said = emptyMap()))
        assertNull(Signs.careful.refuses("folders", mapOf("machine" to "tank", "forget" to "x"), folder, me, before = listOf(folders)))
        assertEquals(more("folders"), Signs.careful.refuses("folders", mapOf("machine" to "tank", "forget" to "x"), folder, me, before = listOf(folders, folder)))
        assertEquals(more("room"), Signs.careful.refuses("room", said, looks, me, before = listOf(looks)), "a machine that was named is looked at once")
        assertNull(Signs.careful.refuses("room", emptyMap(), looks, me, before = listOf(looks, looks)), "and where none was, each")
    }

    @Test
    fun nothing_else_is_signed_and_nothing_that_is_not_whole() {
        assertEquals("a phone signs no 'page'", why(Bytes.joined(Bytes.text("hermod/3"), Bytes.text("page"), Bytes.text(house))), "its own questions are signed by itself, and never because it was asked to")
        assertEquals("a phone signs no 'request from a machine'", why(Bytes.joined(Bytes.text("hermod/3"), Bytes.text("request from a machine"))))
        assertEquals("a phone signs no 'this key belongs to'", why(Bytes.joined(Bytes.text("hermod/3"), Bytes.text("this key belongs to"), Bytes.text(person))), "or it could be made to say that its key is somebody else's")
        assertEquals("what was to be signed is nothing of a house", why(Bytes.joined(Bytes.text("hermod/2"), Bytes.text("record"))))
        assertEquals("what was to be signed is of another version of the protocol", why(record(version = 4)))
        assertEquals("something follows what was to be signed", why(record() + byteArrayOf(0)))
        assertTrue(why(record().copyOf(record().size - 3))!!.contains("ends in the middle"))
        assertTrue(why(ByteArray(0))!!.contains("ends in the middle"))
        assertTrue(why(byteArrayOf(0x7f, -1, -1, -1, 1, 2))!!.contains("not written as it says"), "a length larger than everything that came")
        assertTrue(why("sign this, it is harmless".encodeToByteArray()) != null)
    }
}
