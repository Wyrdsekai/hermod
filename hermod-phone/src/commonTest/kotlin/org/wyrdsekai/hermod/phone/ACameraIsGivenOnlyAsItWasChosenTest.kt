package org.wyrdsekai.hermod.phone

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/**
 * The machine with the page writes the line that gives a camera to somebody, and the phone signs it only if it is the one
 * that its person chose on the screen. Each test here is one lie.
 */
class ACameraIsGivenOnlyAsItWasChosenTest {

    private val house = "a".repeat(64); private val page = "b".repeat(64); private val sam = "c".repeat(64); private val key = "d".repeat(64)
    private val kim = "1".repeat(64); private val lee = "2".repeat(64); private val tank = "3".repeat(64); private val north = "4".repeat(64)
    private val seed = "0123456789abcdef0123456789abcdef"
    private val me = Identity(sam, key, house, page, first = false)
    private val now = 1_766_400_000_000L // 2025-12-22T10:40:00Z

    private fun data(machine: String = tank, owner: String = sam, sort: String = "camera", name: String = "eye", of: String = seed, house: String = this.house) = Things.name(house, machine, owner, sort, name, of)
    private fun given(lasts: String = "7d", days: String = "", from: String = "", till: String = "", program: Boolean = false, sort: String = "camera") =
        Given(Own("eye", sort, "tank", tank, seed, data(sort = sort)), Somebody(kim, "Kim", program, "", ofTheHouse = true), Lasting.of(if (lasts == "once") "10m" else lasts), lasts == "once", Hours.of(days, from, till, "Europe/Berlin"))

    /** The grant as the house writes it for what was chosen; and with it what a lying machine puts in the place of some of it. */
    private fun line(vararg other: Pair<String, List<String>>, type: String = "grant", lasts: Long = 604_800, signedAt: Long = now, since: Long = signedAt, houseId: String = house, inNameOf: String = sam): Asked.Record {
        val body = linkedMapOf("counted" to listOf("each"), "data" to listOf(data()), "group" to listOf(""), "holds" to listOf("no"), "kind" to listOf(""), "limits" to emptyList(), "longestSeconds" to listOf("0"), "machine" to listOf(""),
            "may" to listOf("read"), "noticeSeconds" to listOf("0"), "offer" to listOf(""), "on" to listOf("data"), "owner" to listOf(sam), "renews" to listOf(""), "start" to listOf("2025-12-22T10:39:58.123Z"), "what" to listOf(""), "when" to emptyList(), "who" to listOf("person $kim"), "called" to listOf("Kim"))
        for ((name, values) in other) body[name] = values
        return Asked.Record(type, houseId, "e".repeat(64), key, inNameOf, signedAt, since, lasts, body)
    }

    private fun no(line: Asked, given: Given = given()) = Signs.careful.refuses("sign", mapOf("plan" to "p"), line, me, Expected(listOf(given.line(sam, now))), now = now)

    @Test
    fun what_was_chosen_is_signed() {
        assertNull(no(line()))
        assertNull(no(line(lasts = 600), given("once")))
        assertNull(no(line("when" to listOf("sat,sun 09:00-18:00")), given(days = "sun, sat", from = "09:00", till = "18:00")))
        assertNull(no(line("when" to listOf("daily 09:00-18:00")), given(from = "09:00", till = "18:00")))
        assertNull(no(line("when" to listOf("mon all-day")), given(days = "mon")))
        assertNull(no(line("data" to listOf(data(sort = "microphone"))), given(sort = "microphone")))
    }

    @Test
    fun what_the_person_reads_is_made_from_what_they_chose() {
        val who = "Kim (1111 1111)"
        assertEquals("$who may see through your camera eye of tank for a week from now", given().sentence)
        assertEquals("$who may hear through your microphone eye of tank for ten minutes from now", given("once", sort = "microphone").sentence)
        assertEquals("$who, a program of the house, may see through your camera eye of tank for a day from now, on Saturdays, Sundays, 09:00 to 18:00 by the clock of the house (Europe/Berlin)", given("1d", "sat,sun", "09:00", "18:00", program = true).sentence)
        assertEquals("$who may see through your camera eye of tank for three hours from now, every day, 09:00 to 18:00 by the clock of the house (Europe/Berlin)", given("3h", from = "09:00", till = "18:00").sentence)
        assertEquals("$who, let in by Mallory", Somebody(kim, "Kim", false, "Mallory", false).words)
    }

    @Test
    fun hours_and_lengths_are_read_as_the_house_reads_them() {
        assertEquals("Say both from when and until when, or neither", assertFailsWith<IllegalArgumentException> { given(from = "09:00") }.message)
        for (odd in listOf("9:00", "24:00", "09.00", "09:00-10:00", "10:00")) assertFailsWith<IllegalArgumentException>(odd) { given(from = odd, till = "10:00") }
        assertFailsWith<IllegalArgumentException> { given(days = "someday") }
        assertEquals(listOf("sat,sun 09:00-18:00", "daily all-day"), Hours.of("sun,sat 09:00-18:00; mon,tue,wed,thu,fri,sat,sun all-day", "").windows)
        assertEquals(31_536_000, Lasting.of("").seconds); assertEquals("a year", Lasting.of("").words)
        assertEquals(7_200, Lasting.of("2 hours").seconds); assertEquals("2 hours", Lasting.of("2h").words); assertEquals("2h", Lasting.of("2 hours").said)
        for (odd in listOf("a year", "600", "366d", "0m", "-1d")) assertFailsWith<IllegalArgumentException>(odd) { Lasting.of(odd) }
    }

    @Test
    fun a_grant_on_a_camera_is_not_signed_where_something_else_was_chosen() {
        val models = Expected(listOf(Line.grant(house, null, "everyone", "offers", listOf("use"), 604_800, now, mapOf("kind" to "model"), notice = 60)))
        assertEquals("that would give what is somebody else's", Signs.careful.refuses("sign", mapOf("plan" to "p"), line(), me, models))
        assertEquals("a line for the house list was to be signed, and nothing was chosen here that it belongs to", Signs.careful.refuses("sign", mapOf("plan" to "p"), line(), me))
    }

    /** Two lines a millisecond apart are two grants. One is taken back, and the other is brought to the house afterwards. */
    @Test
    fun one_yes_is_one_line() {
        val chosen = Expected(listOf(given().line(sam, now)))
        assertNull(Signs.careful.refuses("sign", emptyMap(), line(), me, chosen, now = now))
        assertEquals("more was to be signed than was chosen: that is signed already", Signs.careful.refuses("sign", emptyMap(), line(signedAt = now + 1), me, chosen, before = listOf(line()), now = now))
        assertEquals("more was to be signed than was chosen: that is signed already", Signs.careful.refuses("sign", emptyMap(), line(signedAt = now + 240_000), me, chosen, before = listOf(line()), now = now + 240_000), "and also when the first is of some minutes ago")
    }

    @Test
    fun only_a_grant_is_signed() {
        for (type in listOf("key", "membership", "person", "revocation")) assertEquals("a $type was to be signed, and what was chosen is a grant", no(line(type = type)))
    }

    @Test
    fun it_is_signed_only_in_this_persons_own_name_and_on_what_is_theirs() {
        assertEquals("that would be signed in another's name", no(line(inNameOf = lee)))
        assertEquals("that would give what is somebody else's", no(line("owner" to listOf(lee))))
        assertEquals("that would give what is somebody else's", no(line("owner" to listOf(house))))
    }

    @Test
    fun it_is_on_that_camera_and_no_other() {
        val another = "that would give something else than was chosen"
        assertEquals(another, no(line("data" to listOf(data(machine = north)))), "of another machine")
        assertEquals(another, no(line("data" to listOf(data(name = "bedroom")))))
        assertEquals(another, no(line("data" to listOf(data(sort = "microphone")))))
        assertEquals(another, no(line("data" to listOf(""))), "all their data")
        assertEquals(another, no(line("on" to listOf("everything"), "data" to listOf(""))))
        assertEquals(another, no(line("data" to listOf(data(), data(name = "bedroom")))))
    }

    @Test
    fun it_is_for_the_one_person_who_was_chosen_and_for_no_group_and_not_everybody() {
        for (who in listOf("person $lee", "group $sam/friends", "group $house/household", "everyone")) assertEquals("that would give it to somebody else than was chosen", no(line("who" to listOf(who))), who)
    }

    /** By the name the machine that lends sees whom the signer read. So one is there, it is theirs, and it is the only one. */
    @Test
    fun it_calls_them_as_this_person_read_it() {
        val otherwise = "that calls them otherwise than you read it"
        for (called in listOf(listOf("Lee"), listOf("Kim B."), listOf(""), emptyList(), listOf("Kim", "Kim"), listOf("Kim", "Lee"))) assertEquals(otherwise, no(line("called" to called)), called.toString())
        // Letter by letter: one that is only like it could be like another's name too, and the machine with the page would choose it.
        for (like in listOf("KIM", "kim", "Kirn", "K\u0456m", "K. i-m", "Kim ")) assertEquals(otherwise, no(line("called" to listOf(like))), like)
        val ian = Given(given().own, Somebody(kim, "Ian", false, "", true), Lasting.of("7d"), false, Hours.ALWAYS)
        for (like in listOf("lan", "Lan")) assertEquals(otherwise, no(line("called" to listOf(like)), ian), "$like, which is Lan's")
        assertNull(no(line("called" to listOf("Ian")), ian))
        val none = line().body - "called"
        assertEquals(otherwise, no(Asked.Record("grant", house, "e".repeat(64), key, sam, now, now, 604_800, none)), "and one without a name is not signed")
        val all = Line.grant(house, null, "everyone", "offers", listOf("use"), 604_800, now, mapOf("kind" to "model"))
        val toAll = Asked.Record("grant", house, "e".repeat(64), key, sam, now, now, 604_800, all.fields + mapOf("start" to listOf("2025-12-22T10:40:00Z"), "called" to listOf("Kim")))
        assertEquals("that says more than was chosen", Signs.careful.refuses("sign", emptyMap(), toAll, me, Expected(listOf(all)), now = now), "of everybody there is no name")
        assertFailsWith<NotSigned> { Given(given().own, Somebody(kim, "\u200b.", false, "", true), Lasting.of("1d"), false, Hours.ALWAYS).line(sam, now) }
    }

    @Test
    fun it_is_to_read_and_nothing_more() {
        for (may in listOf(listOf("manage"), listOf("read", "write"), listOf("use"), emptyList())) assertEquals("that would let them do something else than was chosen", no(line("may" to may)), may.toString())
    }

    @Test
    fun it_lasts_as_long_as_was_chosen_and_begins_now() {
        for (long in listOf(604_801L, 31_536_000L, 0L)) assertEquals("that would last for another time than was chosen", no(line(lasts = long)), "$long")
        val later = "that would begin at another time than now"
        assertEquals(later, no(line(signedAt = now + 86_400_000)), "or ten minutes of tomorrow night")
        assertEquals(later, no(line(signedAt = now - 86_400_000)))
        assertEquals(later, no(line(since = now - 1)))
        for (odd in listOf("2025-12-23T10:39:58Z", "2025-12-21T10:39:58Z", "whenever")) assertEquals("that would begin at another time than was chosen", no(line("start" to listOf(odd))), odd)
        assertNull(no(line(signedAt = now + 119_000)), "two clocks may differ by two minutes")
    }

    @Test
    fun it_holds_in_the_hours_that_were_chosen() {
        val hours = given(days = "sat", from = "09:00", till = "18:00")
        for (other in listOf(emptyList(), listOf("sat all-day"), listOf("sat 09:00-18:00", "sun all-day"), listOf("daily 09:00-18:00"))) assertEquals("that would hold at other hours than were chosen", no(line("when" to other), hours), other.toString())
        assertEquals("that would hold at other hours than were chosen", no(line("when" to listOf("sat all-day"))), "and none, where none were chosen")
    }

    @Test
    fun it_says_nothing_besides() {
        for (more in listOf("renews" to listOf("e".repeat(64)), "longestSeconds" to listOf("9"), "holds" to listOf("yes"), "counted" to listOf("together"), "noticeSeconds" to listOf("60"), "something" to listOf("new"))) assertEquals("that says more than was chosen", no(line(more)), more.first)
        assertEquals("that would have another limit than was chosen", no(line("limits" to listOf("at-once 1"))))
        assertEquals("that would give something else than was chosen", no(line("machine" to listOf(tank))))
    }

    @Test
    fun it_is_for_this_house() { assertEquals("that is for another house", no(line(houseId = "0".repeat(64)))) }

    // ── taking back ──

    private fun ends(id: String, type: String = "grant", key: String = "", lasts: Long = 700_000) = Asked.Record("revocation", house, "9".repeat(64), this.key, sam, now, now, lasts, linkedMapOf("ofKey" to listOf(key), "ofRecord" to listOf(id), "ofType" to listOf(type)))
    private fun back(what: Asked.Record, line: Asked.Record) = Signs.careful.refuses("sign", mapOf("plan" to "p"), line, me, Expected(listOf(Line.ending(what))), now = now)

    @Test
    fun what_was_given_is_taken_back_and_nothing_else() {
        val mine = line()
        assertNull(back(mine, ends(mine.contentId())))
        assertNull(back(mine, ends(mine.contentId(), lasts = 31_622_400)))
        val another = "that would take back something else than was chosen"
        assertEquals(another, back(mine, ends(line("who" to listOf("person $lee")).contentId())))
        assertEquals(another, back(mine, ends(mine.contentId(), type = "membership")))
        assertEquals(another, back(mine, ends("", type = "", key = key)), "nor a key")
        assertEquals("a grant was to be signed, and what was chosen is a revocation", back(mine, line()))
        assertEquals("that would last for another time than was chosen", back(mine, ends(mine.contentId(), lasts = 600)), "or what was given comes back in ten minutes")
        assertEquals("that would last for another time than was chosen", back(mine, ends(mine.contentId(), lasts = 0)))
    }

    // ── what is asked of other machines along the way ──

    private fun request(task: String, vararg names: String, data: String = "none", access: String = "none") = Asked.Request(house, "0".repeat(32), sam, key, page, tank, "f".repeat(32), task, data, access, names.toList(), 0, now, now + 120_000)

    @Test
    fun a_machine_is_asked_what_is_this_persons_there_and_never_for_the_use_of_it() {
        val give = mapOf("give" to "yes"); val named = mapOf("senses" to "yes")
        assertNull(Signs.careful.refuses("senses", emptyMap(), request("hermod.sense", "mine", "who"), me))
        assertNull(Signs.careful.refuses("senses", give, request("hermod.sense", "mine", "seeds"), me))
        for (what in listOf("gave", "plan")) {
            if (what == "gave") assertNull(Signs.careful.refuses(what, named, request("hermod.sense", "mine", "seeds"), me), what)
            else assertEquals("a request to a machine was to be signed, and '$what' needs none", Signs.careful.refuses(what, named, request("hermod.sense", "mine", "seeds"), me))
            assertEquals("a request to a machine was to be signed, and '$what' needs none", Signs.careful.refuses(what, emptyMap(), request("hermod.sense", "mine", "seeds"), me))
        }
        assertEquals("more was to be signed than 'senses' says", Signs.careful.refuses("senses", emptyMap(), request("hermod.sense", "mine", "seeds"), me), "the numbers, when the phone only looked")
        for (more in listOf("open", "certificate", "for", "name", "close")) {
            for ((what, said) in listOf("senses" to emptyMap(), "senses" to give, "gave" to named)) {
                assertEquals("more was to be signed than '$what' says", Signs.careful.refuses(what, said, request("hermod.sense", "mine", more), me), "$what $more")
                assertEquals("more was to be signed than '$what' says", Signs.careful.refuses(what, said + (more to "x"), request("hermod.sense", "mine", more), me), "$what $more, also when the phone is made to say it")
            }
        }
        assertEquals("something other was to be signed than what 'senses' asks for", Signs.careful.refuses("senses", emptyMap(), request("hermod.sense", "who"), me))
        assertEquals("something other was to be signed than what 'senses' asks for", Signs.careful.refuses("senses", emptyMap(), request("hermod.mine", "mine"), me))
        assertEquals("private data was to be touched that 'senses' does not ask for", Signs.careful.refuses("senses", emptyMap(), request("hermod.sense", "mine", data = "$sam/" + data(), access = "read"), me))
        assertEquals("a request to a machine was to be signed, and 'record' needs none", Signs.careful.refuses("record", mapOf("person" to "Kim"), request("hermod.sense", "mine"), me))
    }
}
