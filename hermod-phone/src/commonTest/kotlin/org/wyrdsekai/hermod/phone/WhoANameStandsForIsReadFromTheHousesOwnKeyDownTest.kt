package org.wyrdsekai.hermod.phone

import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The machine with the page says who Kim is and which machine is tank. It could say that Lee is Kim. So the phone reads it
 * in lines of the house's list that rest on the house's own key, and each line here that does not is not believed.
 */
class WhoANameStandsForIsReadFromTheHousesOwnKeyDownTest {

    /** A key that signs in a way of this test's: what counts here is which key signed what. */
    private class Key(n: Int) {
        val spki = byteArrayOf(0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00) + ByteArray(32) { n.toByte() }
        val id = Ids.of(spki)
        fun sign(m: ByteArray) = Sha256.of(spki + m).let { it + it }
    }
    private val checks = object : Checks { override fun isGood(spki: ByteArray, message: ByteArray, signature: ByteArray) = Sha256.of(spki + message).let { it + it }.contentEquals(signature) }

    private val house = Key(1); private val sam = Key(2); private val samsPhone = Key(3); private val kim = Key(4); private val lee = Key(5); private val tank = Key(6); private val nobody = Key(7)
    private val me = Identity(sam.id, samsPhone.id, house.id, Key(8).id, first = false)
    private val now = 1_766_400_000_000L
    private val day = 86_400_000L

    private class Shown(val signed: ByteArray, val signature: ByteArray)

    private fun line(type: String, id: String, by: Key, inNameOf: String, vararg body: Pair<String, List<String>>, at: Long = now - 10 * day, since: Long = at, seconds: Long = 100 * 86_400L, houseId: String = house.id): Shown {
        val b = body.toMap().entries.sortedBy { it.key }
        val signed = Bytes.joined(Bytes.text("hermod/3"), Bytes.text("record"), Bytes.number(3), Bytes.text(type), Bytes.text(houseId), Bytes.text(id), Bytes.text(by.id), Bytes.text(inNameOf), Bytes.number(at), Bytes.number(since), Bytes.number(seconds),
            Bytes.count(b.size), *b.flatMap { (name, values) -> listOf(Bytes.text(name), Bytes.count(values.size)) + values.map(Bytes::text) }.toTypedArray())
        return Shown(signed, by.sign(signed))
    }
    private fun of(key: Key) = "key" to listOf(Bytes.base64(key.spki))
    private fun named(name: String) = "name" to listOf(name)
    private val aHouse = line("house", house.id, house, house.id, of(house), named("home"), "zone" to listOf("UTC"), seconds = 0)
    private fun person(key: Key, name: String, by: Key = house, inNameOf: String = by.id, livesOn: String = "", at: Long = now - 10 * day, seconds: Long = 100 * 86_400L, houseId: String = house.id) =
        line("person", key.id, by, inNameOf, of(key), named(name), "livesOn" to listOf(livesOn), at = at, seconds = seconds, houseId = houseId)
    private fun manages(who: String, by: Key = house, inNameOf: String = by.id, may: String = "manage", on: String = "people", at: Long = now - 20 * day, start: String = "2025-01-01T00:00:00Z", longest: String = "0", owner: String = house.id, seconds: Long = 100 * 86_400L, called: String = if (who == "person " + lee.id) "Lee" else "sam") =
        line("grant", "e".repeat(64), by, inNameOf, *(if (who.startsWith("person ")) arrayOf("called" to listOf(called)) else emptyArray()), "owner" to listOf(owner), "who" to listOf(who), "on" to listOf(on), "may" to listOf(may), "start" to listOf(start), "longestSeconds" to listOf(longest), at = at, seconds = seconds)
    private fun member(who: Key, by: Key = house, group: String = house.id + "/admins", at: Long = now - 20 * day, called: String = "sam") = line("membership", "f".repeat(64), by, by.id, "group" to listOf(group), "person" to listOf(who.id), "called" to listOf(called), at = at)
    private val samIsIn = person(sam, "sam", at = now - 30 * day)

    private fun lines(vararg all: Shown) = buildJsonObject { put("records", buildJsonArray { for (l in all) add(buildJsonObject { put("signed", Bytes.base64(l.signed)); put("signature", Bytes.base64(l.signature)) }) }) }
    private fun who(meant: String, vararg all: Shown) = Vouched(lines(*all), me, now, checks).person(meant)
    private fun refused(meant: String, vararg all: Shown) = assertFailsWith<NotSigned> { who(meant, *all) }.message
    private val unknown = "no line of the house's list that this phone can check says who that is"

    @Test
    fun somebody_whom_the_house_let_in_is_who_the_line_says() {
        val it = who("kim", aHouse, person(kim, "Kim"))
        assertEquals(kim.id, it.id); assertEquals("Kim", it.name); assertFalse(it.program)
        assertEquals("Kim", who("id:" + kim.id, aHouse, person(kim, "Kim")).name, "or named by their id")
        assertEquals(unknown, refused("Lee", aHouse, person(kim, "Kim")), "another name than was meant")
        assertEquals(unknown, refused("id:" + lee.id, aHouse, person(kim, "Kim")))
        assertEquals(unknown, refused(kim.id, aHouse, person(kim, "Kim")), "digits are digits only where they are written as such")
        assertEquals(lee.id, who(kim.id, aHouse, person(kim, "Kim"), person(lee, kim.id)).id, "else they are a name, whoever has it")
        assertTrue(who("Kim", aHouse, person(kim, "Kim")).isConfirmed, "the house's own key says so"); assertFalse(who("Kim", aHouse, person(kim, "Kim", sam), samIsIn, manages("person " + sam.id)).isConfirmed, "and here only sam")
        assertTrue(who("library", aHouse, person(kim, "library", livesOn = tank.id)).program)
        assertEquals("Kim", who("id:" + kim.id, aHouse, person(kim, "Ki\u202em\u001b")).name, "a name is shown without what would turn the line round")
    }

    @Test
    fun somebody_who_was_let_in_by_a_person_is_believed_where_the_house_let_that_person_do_so() {
        val byGrant = manages("person " + sam.id)
        assertEquals(kim.id, who("Kim", aHouse, person(kim, "Kim", sam), samIsIn, byGrant).id)
        val byGroup = manages("group " + house.id + "/admins")
        assertEquals(kim.id, who("Kim", aHouse, person(kim, "Kim", sam), samIsIn, byGroup, member(sam)).id)
        assertEquals(kim.id, who("Kim", aHouse, person(kim, "Kim", sam), samIsIn, manages("person " + sam.id, on = "everything")).id)
        val withPhone = person(kim, "Kim", samsPhone, sam.id)
        val phones = line("key", "a".repeat(64), sam, sam.id, of(samsPhone), named("a phone"))
        assertEquals(kim.id, who("Kim", aHouse, withPhone, samIsIn, byGrant, phones).id, "also with a further key of theirs")

        assertEquals(unknown, refused("Kim", aHouse, withPhone, samIsIn, byGrant), "a further key that nobody says is theirs")
        assertEquals(unknown, refused("Kim", aHouse, withPhone, samIsIn, byGrant, line("key", "a".repeat(64), lee, sam.id, of(samsPhone), named("a phone"))), "or that another says is")
        assertEquals(unknown, refused("Kim", aHouse, withPhone, samIsIn, byGrant, line("key", "a".repeat(64), sam, sam.id, of(samsPhone), named("a phone"), at = now - day)), "or that was theirs only later")
        assertEquals(unknown, refused("Kim", aHouse, person(kim, "Kim", sam), byGrant), "by somebody of whom nothing is said")
        assertEquals(unknown, refused("Kim", aHouse, person(kim, "Kim", sam), person(sam, "sam", nobody), byGrant), "or whom the house did not let in")
        assertEquals(unknown, refused("Kim", aHouse, person(kim, "Kim", sam), person(sam, "sam", at = now - day), byGrant), "or only later")
        assertEquals(unknown, refused("Kim", aHouse, person(kim, "Kim", sam), samIsIn), "by somebody who may not")
        assertEquals(unknown, refused("Kim", aHouse, person(kim, "Kim", sam), samIsIn, byGroup), "not in the group that may")
        assertEquals(unknown, refused("Kim", aHouse, person(kim, "Kim", sam), samIsIn, byGroup, member(lee)))
        assertEquals(unknown, refused("Kim", aHouse, person(kim, "Kim", sam), samIsIn, byGroup, member(sam, sam)), "put in it by themself")
        assertEquals(unknown, refused("Kim", aHouse, person(kim, "Kim", sam), samIsIn, byGroup, member(sam, group = house.id + "/friends")))
        assertEquals(unknown, refused("Kim", aHouse, person(kim, "Kim", sam), samIsIn, byGroup, member(sam, at = now - day)))
        assertEquals(unknown, refused("Kim", aHouse, person(kim, "Kim", sam), samIsIn, byGroup, member(sam, called = "Robin")), "a place that was given to another name than the house's")
        assertEquals(unknown, refused("Kim", aHouse, person(kim, "Kim", sam), samIsIn, manages("group " + sam.id + "/admins"), member(sam, group = sam.id + "/admins")), "a group of their own")
        for (no in listOf(manages("person " + lee.id), manages("person " + sam.id, sam), manages("person " + sam.id, may = "read"), manages("person " + sam.id, on = "offers"), manages("person " + sam.id, at = now - day),
            manages("person " + sam.id, start = "2025-12-21T00:00:00Z"), manages("person " + sam.id, longest = "3600"), manages("person " + sam.id, owner = sam.id), manages("person " + sam.id, at = now - 20 * day, seconds = 60), manages("everyone"),
            manages("person " + sam.id, called = "Robin"), manages("person " + sam.id, called = "SAM\u200b1"))) {
            assertEquals(unknown, refused("Kim", aHouse, person(kim, "Kim", sam), samIsIn, no))
        }
    }

    @Test
    fun nobody_else_says_who_somebody_is() {
        val kims = person(kim, "Kim")
        assertEquals(unknown, refused("Kim", aHouse, person(lee, "Kim", nobody, house.id)), "a line in the house's name that another key signed")
        assertEquals(unknown, refused("Kim", aHouse, person(lee, "Kim", lee)), "or that somebody signed for themself")
        assertEquals(unknown, refused("Kim", aHouse, Shown(kims.signed, ByteArray(64))), "or nobody")
        assertEquals(unknown, refused("Kim", aHouse, person(kim, "Kim", house, sam.id)), "the house's key signs in no other name")
        assertEquals(unknown, refused("Kim", aHouse, line("person", lee.id, house, house.id, of(kim), named("Kim"), "livesOn" to listOf(""))), "an id that is not that key's")
        assertEquals(unknown, refused("Kim", aHouse, line("machine", kim.id, house, house.id, of(kim), named("Kim"), "livesOn" to listOf(""))), "a machine is nobody")
        assertEquals(unknown, refused("Kim", aHouse, person(kim, "Kim", houseId = lee.id)), "a line of another house")
        assertEquals(unknown, refused("Kim", aHouse, person(kim, "Kim", at = now - 101 * day)), "one that has ended")
        assertEquals(unknown, refused("Kim", aHouse, person(kim, "Kim", at = now + day)), "one of tomorrow")
        assertEquals(unknown, refused("Kim", aHouse, person(kim, "Kim", at = now - 300 * day, seconds = 400 * 86_400L)), "one that lasts longer than any may")
        assertEquals(unknown, refused("Kim", aHouse, person(kim, "Kim", seconds = 0)), "one without an end")
        assertEquals("helper (" + Somebody.digits(kim.id) + "), a program in somebody's account, let in by sam", who("helper", aHouse, person(kim, "helper", sam, livesOn = tank.id), samIsIn, manages("person " + sam.id)).words)
    }

    @Test
    fun without_the_houses_own_key_nothing_is_believed() {
        val nothing = "the machine with the page did not show the lines of the house's list that this is checked by"
        val another = line("house", nobody.id, nobody, nobody.id, of(nobody), named("home"), "zone" to listOf("UTC"), seconds = 0)
        assertEquals(nothing, refused("Kim", person(kim, "Kim")))
        assertEquals(nothing, refused("Kim", another, person(kim, "Kim", nobody)), "the key of another house, which would vouch for anybody")
        assertEquals(nothing, assertFailsWith<NotSigned> { Vouched(buildJsonObject { put("text", "what is that") }, me, now, checks) }.message)
        assertEquals(nothing, assertFailsWith<NotSigned> { Vouched(buildJsonObject { put("records", buildJsonArray { add(buildJsonObject { put("signed", "&") }) }) }, me, now, checks) }.message)
    }

    @Test
    fun a_machine_goes_by_the_name_that_the_house_gave_it() {
        fun its(name: String, by: Key = house, key: Key = tank) = line("machine", tank.id, by, by.id, of(key), named(name))
        fun name(vararg all: Shown) = Vouched(lines(*all), me, now, checks).machine(tank.id).second
        val no = "no line of the house's list that this phone can check says which machine that is"
        assertEquals("tank", name(aHouse, its("ta\u202enk")), "without what would turn the line round")
        assertEquals(tank.id, Vouched(lines(aHouse, its("tank")), me, now, checks).machine("Tank").first, "or named by its name")
        assertEquals(no, assertFailsWith<NotSigned> { name(aHouse, its("tank", sam), samIsIn, manages("person " + sam.id)) }.message, "nobody but the house says so")
        assertEquals(no, assertFailsWith<NotSigned> { name(aHouse, its("tank", key = lee)) }.message)
        assertEquals(no, assertFailsWith<NotSigned> { name(aHouse, line("machine", lee.id, house, house.id, of(lee), named("tank"))) }.message, "another machine than was asked about")
        assertEquals(no, assertFailsWith<NotSigned> { name(aHouse, person(tank, "tank")) }.message)
    }

    /** Whoever may let people in could show this phone, and nobody else, a line that calls them Kim. The grant would be for them, and the real house would honour it. */
    @Test
    fun whoever_lets_people_in_gives_no_member_anothers_name() {
        val leeIsIn = person(lee, "Lee", at = now - 30 * day); val may = manages("person " + lee.id)
        assertEquals("somebody who lets people in calls themself Kim, and the house does not", refused("Kim", aHouse, person(lee, "Kim", lee), leeIsIn, may))
        assertEquals("somebody who lets people in calls themself Kim, and the house does not", refused("id:" + lee.id, aHouse, person(lee, "Kim", lee), leeIsIn, may), "nor where they are named by their id, as in an asking")
        val two = "the house's list calls whoever that is by two names, Kim being one"
        assertEquals(two, refused("Kim", aHouse, person(sam, "Kim", lee), leeIsIn, may, samIsIn), "nor anybody else whom the house calls otherwise")
        assertEquals(two, refused("Kim", aHouse, person(kim, "Robin", sam), person(kim, "Kim", lee), leeIsIn, may, samIsIn, manages("person " + sam.id)), "or whom another who lets people in calls otherwise")
        assertEquals("Mallory", who("Kim", aHouse, person(kim, "Kim", lee), person(lee, "Mallory", at = now - 30 * day), manages("person " + lee.id, called = "Mallory")).letInBy, "and who let them in is said")
        assertEquals("", who("Kim", aHouse, person(kim, "Kim")).letInBy)
        assertEquals("Kim", who("Kim", aHouse, person(kim, "Kim"), person(kim, "Robin", nobody)).name, "a line that nobody vouches for says nothing about it")
    }

    /** A name that is like the manager's by one key only could be another's. */
    @Test
    fun what_the_house_gave_a_manager_fits_their_name_by_both_keys() {
        val ian = person(sam, "Ian", at = now - 30 * day)
        fun by(called: String) = arrayOf(aHouse, person(kim, "Kim", sam), ian, manages("person " + sam.id, called = called))
        assertEquals("Ian", who("Kim", *by("Ian")).letInBy); assertEquals("Ian", who("Kim", *by("I a-n")).letInBy)
        for (like in listOf("lan", "ian", "Lan")) assertEquals(unknown, refused("Kim", *by(like)), like)
    }

    /** What each line of a chain is, is looked at: none stands in the place of another. */
    @Test
    fun a_line_of_another_kind_vouches_for_nobody() {
        val kims = person(kim, "Kim", sam); val byGroup = manages("group " + house.id + "/admins")
        assertEquals(unknown, refused("Kim", aHouse, kims, line("machine", sam.id, house, house.id, of(sam), named("sam"), "livesOn" to listOf(""), at = now - 30 * day), manages("person " + sam.id)), "a machine lets nobody in")
        assertEquals(unknown, refused("Kim", aHouse, kims, line("person", sam.id, house, house.id, of(lee), named("sam"), "livesOn" to listOf(""), at = now - 30 * day), manages("person " + sam.id)), "nor an id that is of another key")
        assertEquals(unknown, refused("Kim", aHouse, person(kim, "Kim", samsPhone, sam.id), samIsIn, manages("person " + sam.id), line("invitation", "a".repeat(64), sam, sam.id, of(samsPhone))), "what is no line for a further key makes none")
        assertEquals(unknown, refused("Kim", aHouse, kims, samIsIn, byGroup, line("grant", "f".repeat(64), house, house.id, "group" to listOf(house.id + "/admins"), "person" to listOf(sam.id), at = now - 20 * day)))
        assertEquals(unknown, refused("Kim", aHouse, line("person", kim.id, house, house.id, of(kim), named("Kim"), "livesOn" to listOf(""), at = now - 10 * day, since = now - 9 * day)), "good since later than it was signed")
        val short = person(kim, "Kim"); assertEquals(unknown, refused("Kim", aHouse, Shown(short.signed, short.signature.copyOf(63))))
        val yes = object : Checks { override fun isGood(spki: ByteArray, message: ByteArray, signature: ByteArray) = true } // however a system reads what is no signature
        assertFailsWith<NotSigned> { Vouched(lines(aHouse, Shown(short.signed, short.signature.copyOf(63))), me, now, yes).person("Kim") }
        assertEquals("Kim", who("Kim", aHouse, person(kim, "Kim", at = now - 100 * day - 119_000)).name, "two minutes after its end it still counts"); assertEquals(unknown, refused("Kim", aHouse, person(kim, "Kim", at = now - 100 * day - 121_000)))
    }

    @Test
    fun by_which_clock_the_house_counts_is_said_by_the_house_itself() {
        val nothing = "the machine with the page did not show the lines of the house's list that this is checked by"
        fun home(by: Key = house, id: String = house.id, zone: String = "Europe/Berlin") = line("house", id, by, by.id, of(house), named("home"), "zone" to listOf(zone), seconds = 0)
        assertEquals("Europe/Berlin", Vouched(lines(home()), me, now, checks).zone)
        assertEquals(nothing, assertFailsWith<NotSigned> { Vouched(lines(home(by = sam)), me, now, checks) }.message)
        assertEquals(nothing, assertFailsWith<NotSigned> { Vouched(lines(Shown(home().signed, home(zone = "UTC").signature)), me, now, checks) }.message, "another zone than was signed")
    }

    /** What is to be taken back is known by what it says: its id is the hash of that, so one that goes by another's id is not taken for it. */
    @Test
    fun what_was_given_goes_by_the_id_that_its_words_make_and_is_this_persons_to_take_back() {
        fun given(id: String, by: Key = sam, owner: String = sam.id, type: String = "grant", houseId: String = house.id) = line(type, id, by, by.id, "owner" to listOf(owner), "who" to listOf("person " + kim.id), at = now - 20 * day, houseId = houseId)
        fun whole(by: Key = sam, owner: String = sam.id, type: String = "grant", houseId: String = house.id) = given((Asked.read(given("e".repeat(64), by, owner, type, houseId).signed) as Asked.Record).contentId(), by, owner, type, houseId)
        fun acts(l: Shown) = Vouched(lines(aHouse, l), me, now, checks).acts()
        assertEquals(1, acts(whole()).size); assertEquals(1, acts(whole(type = "membership")).size)
        assertEquals(1, acts(whole(by = lee)).size, "what somebody else gave of what is this person's")
        assertEquals("what is to be taken back did not come with what it says", assertFailsWith<NotSigned> { acts(given("e".repeat(64))) }.message)
        val not = "that was not given by this phone's person, and is not theirs to take back"
        for (l in listOf(whole(by = lee, owner = lee.id), whole(by = lee, type = "membership"), whole(houseId = lee.id))) assertEquals(not, assertFailsWith<NotSigned> { acts(l) }.message)
        assertEquals(0, acts(whole(type = "person")).size, "and nothing but what was given")
    }
}
