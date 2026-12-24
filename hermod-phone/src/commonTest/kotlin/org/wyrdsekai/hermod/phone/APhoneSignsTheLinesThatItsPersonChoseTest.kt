package org.wyrdsekai.hermod.phone

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Each kind of line for the house's list, and what in it must be as it was chosen. What a grant on a camera must say is in a test of its own. */
class APhoneSignsTheLinesThatItsPersonChoseTest {

    private val house = "a".repeat(64); private val sam = "c".repeat(64); private val key = "d".repeat(64); private val kim = "1".repeat(64); private val lee = "2".repeat(64)
    private val me = Identity(sam, key, house, "b".repeat(64), first = true)
    private val now = 1_766_400_000_000L
    private val new = byteArrayOf(0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00) + ByteArray(32) { 9 }
    private val strange = new.copyOf(43) + byteArrayOf(8)

    private fun line(type: String, body: Map<String, String>, seconds: Long = 31_536_000, at: Long = now) = Asked.Record(type, house, "e".repeat(64), key, sam, at, at, seconds, body.mapValues { listOf(it.value) })
    private fun no(l: Asked.Record, vararg chosen: Line, before: List<Asked> = emptyList()) = Signs.careful.refuses("sign", mapOf("plan" to "p"), l, me, Expected(chosen.toList()), before, now = now)

    @Test
    fun a_further_key_is_signed_only_for_the_phone_whose_digits_were_compared() {
        val chosen = Line("key", mapOf("name" to listOf("Kim's phone")), Line.YEAR, key = Ids.of(new), proves = { spki, proof -> spki.contentEquals(new) && proof.contentEquals(byteArrayOf(1)) })
        val right = mapOf("key" to Bytes.base64(new), "name" to "Kim's phone", "proof" to Bytes.base64(byteArrayOf(1)))
        assertNull(no(line("key", right), chosen))
        assertEquals("that is another key than the one whose digits were compared", no(line("key", right + ("key" to Bytes.base64(strange))), chosen))
        assertEquals("that is another key than the one whose digits were compared", no(line("key", right + ("key" to "?")), chosen))
        assertEquals("that is for another phone than was chosen", no(line("key", right + ("name" to "another")), chosen))
        assertEquals("the new key has not said that it is this person's", no(line("key", right + ("proof" to Bytes.base64(byteArrayOf(2)))), chosen))
        assertEquals("that says more than was chosen", no(line("key", right + ("more" to "x")), chosen))
        assertEquals("that would last for another time than was chosen", no(line("key", right, seconds = 31_622_400), chosen))
        // Under anything else that was chosen it is no line of that.
        for (other in listOf(Line.membership("$house/friends", kim, "Kim"), Line.grant(house, null, "everyone", "offers", listOf("use"), 86_400, now))) {
            for (type in listOf("key", "person", "invitation", "machine", "house")) assertEquals("a $type was to be signed, and what was chosen is a " + other.type, no(line(type, right), other))
        }
    }

    @Test
    fun somebody_new_is_let_in_with_the_name_the_groups_and_the_time_that_were_chosen() {
        val chosen = arrayOf(Line("person", mapOf("name" to listOf("Kim"), "livesOn" to listOf("")), 604_800, key = Ids.of(new)), Line.membership("$house/friends", Ids.of(new), "Kim"))
        val person = line("person", mapOf("key" to Bytes.base64(new), "name" to "Kim", "livesOn" to ""), 604_800)
        val place = line("membership", mapOf("group" to "$house/friends", "person" to Ids.of(new), "called" to "Kim"))
        assertNull(no(person, *chosen)); assertNull(no(place, *chosen, before = listOf(person)), "each line of a change once")
        assertEquals("more was to be signed than was chosen: that is signed already", no(line("membership", place.body.mapValues { it.value.first() }, at = now + 1), *chosen, before = listOf(person, place)))
        assertEquals("a person was to be signed, and what was chosen is a membership", no(line("person", person.body.mapValues { it.value.first() }, 604_800, now + 1), *chosen, before = listOf(person)))
        assertEquals("that is another key than the one whose digits were compared", no(line("person", mapOf("key" to Bytes.base64(strange), "name" to "Kim", "livesOn" to ""), 604_800), *chosen))
        for (odd in listOf("name" to "Lee", "livesOn" to lee)) assertEquals("that would let in somebody else than was chosen", no(line("person", mapOf("key" to Bytes.base64(new), "name" to "Kim", "livesOn" to "") + odd, 604_800), *chosen))
        for (odd in listOf("group" to "$house/admins", "person" to lee, "group" to "$sam/friends")) assertEquals("that is another group, or somebody else, than was chosen", no(line("membership", mapOf("group" to "$house/friends", "person" to Ids.of(new), "called" to "Kim") + odd), *chosen))
        assertEquals("that calls them otherwise than you read it", no(line("membership", mapOf("group" to "$house/friends", "person" to Ids.of(new), "called" to "Lee")), *chosen))
        assertEquals("that calls them otherwise than you read it", no(line("membership", mapOf("group" to "$house/friends", "person" to Ids.of(new))), *chosen), "nor without a name")
    }

    @Test
    fun what_is_the_houses_is_given_as_it_was_chosen() {
        val tank = "3".repeat(64)
        val chosen = Line.grant(house, null, "group $house/friends", "offers", listOf("use"), 86_400, now, mapOf("kind" to "card", "machine" to tank), listOf("tokens-a-day 5000"), listOf("sat all-day"), notice = 60)
        fun of(vararg other: Pair<String, List<String>>): Asked.Record {
            val body = (chosen.fields + ("start" to listOf("2025-12-22T10:40:00Z"))).toMutableMap(); body.putAll(other)
            return Asked.Record("grant", house, "e".repeat(64), key, sam, now, now, 86_400, body)
        }
        assertNull(no(of(), chosen))
        for (f in listOf("kind", "what", "machine", "offer", "group", "data")) assertEquals("that would give something else than was chosen", no(of(f to listOf("x")), chosen), f)
        assertEquals("that would give something else than was chosen", no(of("on" to listOf("everything")), chosen))
        assertEquals("that would give what is somebody else's", no(of("owner" to listOf(sam)), chosen), "their own things in the place of the house's")
        for (who in listOf("everyone", "group $house/guests", "person $lee")) assertEquals("that would give it to somebody else than was chosen", no(of("who" to listOf(who)), chosen))
        assertEquals("that would let them do something else than was chosen", no(of("may" to listOf("manage")), chosen))
        assertEquals("that would have another limit than was chosen", no(of("limits" to emptyList()), chosen))
        assertEquals("that would hold at other hours than were chosen", no(of("when" to emptyList()), chosen))
    }

    // ── what the phone knows by itself ──

    private class Paper : Keeps { var text = ""; override fun kept() = text; override fun keep(text: String) { this.text = text } }

    @Test
    fun a_name_that_moved_is_said_until_its_person_said_that_it_is_right() {
        val paper = Paper()
        assertNull(Memory(paper).moved(kim, "Kim")); assertEquals("", paper.text, "to look at somebody writes nobody down")
        Memory(paper).seen(kim, "Kim"); assertNull(Memory(paper).moved(kim, "Kim"))
        for (name in listOf("Kim", "KIM", "Kim\u200b", "K\u0456m", "Kirn", "K. i-m")) assertEquals("This phone knew somebody else by the name " + Names.shown(name) + " (1111 1111). This one is 2222 2222.", Memory(paper).moved(lee, name))
        Memory(paper).seen(lee, "Kim")
        assertTrue(Memory(paper).moved(lee, "Kim") != null, "and is said again until its person has said so")
        for (name in listOf("Robin", "kim")) assertEquals("This phone knew whoever this is as Kim. The machine with the page now calls them $name.", Memory(paper).moved(kim, name))
        Memory(paper).accept(lee, "Kim"); assertNull(Memory(paper).moved(lee, "Kim")); assertTrue(Memory(paper).moved(kim, "Kim") != null, "whoever had the name before is not known by it any more")
        assertNull(Memory(Paper().also { it.text = "no JSON" }).moved(kim, "Kim"))
        assertTrue(Memory(Paper().also { it.text = "{\"people\":[{\"id\":\"$kim\",\"name\":\"Kim\",\"compared\":true}],\"signed\":[]}" }).moved(lee, "Kim") != null, "what an earlier app wrote down is still read")
    }

    @Test
    fun by_what_name_the_house_asked_is_known_from_one_start_to_the_next() {
        val paper = Paper()
        Memory(paper).answered(null, 0); assertEquals("", paper.text); assertNull(Memory(paper).picture(78))
        Memory(paper).seen(kim, "Kim"); Memory(paper).answered("Kim", 77); Memory(paper).sign("11", "Kim may", 100)
        assertEquals("Kim", Memory(paper).picture(78)!!.name); assertEquals(77, Memory(paper).picture(78)!!.at); assertEquals(1, Memory(paper).signed(99).size)
        assertTrue(Memory(paper).picture(77 + 604_799_999) != null); assertNull(Memory(paper).picture(77 + 604_800_000), "what came to nothing in a week is forgotten")
        Memory(paper).answered(null, 0); assertNull(Memory(paper).picture(78)); assertTrue(Memory(paper).moved(lee, "Kim") != null)
    }

    @Test
    fun what_this_phone_signed_is_known_to_it_until_it_ends_also_when_it_took_it_back() {
        val paper = Paper()
        Memory(paper).sign("11", "Kim may", 100); Memory(paper).sign("22", "Lee may", 200)
        assertEquals(listOf("11", "22"), Memory(paper).signed(99).map { it.id }); assertEquals(listOf("Lee may"), Memory(paper).signed(100).map { it.says })
        Memory(paper).takeBack("22", "This ends: Lee may", 200, 150); Memory(paper).takeBack("33", "This ends: Robin may", 300, 150)
        assertEquals(listOf("Lee may", "This ends: Robin may"), Memory(paper).signed(160).map { it.says }); assertEquals(listOf<Long?>(150, 150), Memory(paper).signed(160).map { it.tookBack })
        Memory(paper).forget("33"); assertTrue(Memory(paper).signed(200).isEmpty())
    }

    /** Whoever lets somebody in chooses the name, and it is read in the middle of a sentence. */
    @Test
    fun a_name_brings_nothing_into_a_sentence_that_the_phone_seems_to_have_said() {
        assertEquals("Kim _1f3a 99c2_", Names.shown("Kim (1f3a 99c2)")); assertEquals("Kim_ let in by the house_", Names.shown("Kim, let in by the house:"))
        assertEquals("Kim may", Names.shown("Kim\u202e\u200b may")); assertEquals("Kim 1111", Names.shown(" Kim\u00a01111\u3000")); assertEquals("Kim_", Names.shown("Kim\u0661"))
        assertEquals("x".repeat(40) + "\u2026", Names.shown("x".repeat(41))); assertEquals("x".repeat(40), Names.shown("x".repeat(40))); assertEquals("somebody without a name", Names.shown("\u200b"))
        assertEquals("Zo\u00eb O'Neil-Smith_2.x", Names.shown("Zo\u00eb O'Neil-Smith_2.x")); assertEquals("\u041a\u0456\u043c", Names.shown("\u041a\u0456\u043c"))
        for (mixed in listOf("K\u0456m", "\u212aim", "Kim\u0391", "K\u0131m\u0251", "K\uff49m")) assertTrue(Names.isMixed(mixed), mixed)
        for (one in listOf("Kim", "Zo\u00eb 2", "\u041a\u0456\u043c", "\u30ad\u30e0\u6728")) assertTrue(!Names.isMixed(one), one)
        assertEquals("K\u0456m (1111 1111), a name in letters of more than one alphabet, let in by Mallory", Somebody(kim, "K\u0456m", false, "Mallory", false).words)
    }

    // ── asking a machine that takes nothing yet ──

    /** A phone whose machine with the page answers as it is told to, one after the other. */
    private fun phone(waited: MutableList<Long>, answers: List<String>): Pair<Phone, MutableList<String>> {
        val asked = mutableListOf<String>(); val left = answers.toMutableList()
        val own = object : PhoneKey { override val spki = new; override fun sign(message: ByteArray) = ByteArray(64) }
        val by = Transport { path, json -> asked += "$path $json"; Reply(200, if (left.size > 1) left.removeAt(0) else left[0]) }
        return Phone(Identity(sam, Ids.of(new), house, me.machine, true), own, by, { now }, { ByteArray(it) { asked.size.toByte() } }, { waited += it }) to asked
    }

    private fun wants(id: String, task: String = "hermod.look"): String {
        val b = Bytes.joined(Bytes.text("hermod/3"), Bytes.text("request by a person"), Bytes.number(3), Bytes.text(house), Bytes.text(id.repeat(32)), Bytes.text(sam), Bytes.text(Ids.of(new)), Bytes.text(me.machine), Bytes.text("9".repeat(64)),
            Bytes.text("f".repeat(32)), Bytes.text(task), Bytes.text("none"), Bytes.text("none"), Bytes.count(0), Bytes.number(0), Bytes.number(now), Bytes.number(now + 1000), Bytes.count(0))
        return "{\"sign\":\"" + Bytes.base64(b) + "\",\"talk\":\"t\"}"
    }

    @Test
    fun a_machine_that_has_just_started_is_asked_again_by_the_phone_and_each_question_is_signed_once() {
        val waited = mutableListOf<Long>(); val said = mutableListOf<String>()
        val (phone, asked) = phone(waited, listOf(wants("1"), wants("2"), wants("3"), "{\"data\":{\"text\":\"done\"}}"))
        phone.waits = Phone.Waits { said += it }
        assertEquals("{\"text\":\"done\"}", phone.call("look", emptyMap()))
        assertEquals(1, waited.size); assertTrue(said.single().startsWith("That machine takes nothing yet: it may have just started. This phone asks it again"))
        assertEquals(listOf("/call", "/talk", "/call", "/talk"), asked.map { it.substringBefore(' ') }, "the second request of the first question got no signature")
        // It is not asked for ever.
        val (tired, all) = phone(waited.also { it.clear() }, (1..40).map { wants((it % 10).toString()) })
        assertTrue(kotlin.test.assertFailsWith<NotSigned> { tired.call("look", emptyMap()) }.message!!.startsWith("That machine takes nothing yet: it may have just started. Try again in a minute."))
        assertEquals(Phone.AGAIN, waited.size); assertTrue(waited.sum() in 30_000..40_000); assertEquals(Phone.AGAIN + 1, all.count { it.startsWith("/call") })
    }

    /** The machine with the page can want a second request whenever it likes, and use the first all the same. So what would happen twice is not asked for twice. */
    @Test
    fun what_does_something_each_time_is_asked_once_and_its_person_taps_again() {
        for ((what, task) in listOf("restart" to "hermod.restart", "update" to "hermod.update", "say" to "program.say")) {
            val waited = mutableListOf<Long>()
            val (phone, asked) = phone(waited, listOf(wants("1", task), wants("2", task), "{\"data\":{}}"))
            assertTrue(kotlin.test.assertFailsWith<SignedAlready>(what) { phone.call(what, emptyMap()) }.message!!.contains("may count all the same"))
            assertEquals(1, asked.count { it.startsWith("/call") }); assertTrue(waited.isEmpty())
        }
    }

    /** A signature that got lost on the way is given again for the same bytes, and not without end. */
    @Test
    fun the_same_bytes_are_signed_again_a_few_times() {
        val (phone, asked) = phone(mutableListOf(), listOf(wants("1"), wants("1"), wants("1"), "{\"data\":{}}"))
        assertEquals("{}", phone.call("look", emptyMap())); assertEquals(3, asked.count { it.startsWith("/talk") })
        val (other, all) = phone(mutableListOf(), listOf(wants("1")))
        assertEquals("the machine with the page does not take what this phone signs", kotlin.test.assertFailsWith<Unreachable> { other.call("look", emptyMap()) }.message); assertEquals(4, all.count { it.startsWith("/talk") })
    }

    @Test
    fun a_taking_back_lasts_no_longer_than_anything_may() {
        val act = line("membership", mapOf("group" to "$house/friends", "person" to kim))
        fun ends(seconds: Long) = line("revocation", mapOf("ofKey" to "", "ofRecord" to act.contentId(), "ofType" to "membership"), seconds)
        assertNull(no(ends(31_622_400), Line.ending(act))); assertNull(no(ends(31_536_001), Line.ending(act)))
        for (seconds in listOf(31_622_401L, 31_535_999L)) assertEquals("that would last for another time than was chosen", no(ends(seconds), Line.ending(act)))
    }
}
