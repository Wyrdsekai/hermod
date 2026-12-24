package org.wyrdsekai.hermod.phone

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** PROTOCOL.md §8, "A picture for the app alone" and "Confirming somebody": what an app reads, asks its person, and sends. */
class ThePersonsOwnPhoneAnswersTheHousesPictureTest {

    private val code = "AbCdEfGhIjKlMnOpQrSt-_"; private val print = "x".repeat(43); private val house = "a".repeat(64); private val page = "b".repeat(64); private val sam = "c".repeat(64)
    private val confirm = "hermod:confirm:10.0.0.2:4243/$house#$code.$print"; private val invite = "hermod:invite:house.example/$house#$code"
    private val spki = byteArrayOf(0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00) + ByteArray(32) { 9 }
    private val signed = mutableListOf<ByteArray>()
    private val key = object : PhoneKey { override val spki = this@ThePersonsOwnPhoneAnswersTheHousesPictureTest.spki; override fun sign(message: ByteArray) = ByteArray(64) { 5 }.also { signed += message } }
    private val kim = Ids.of(spki)
    private val me = Identity(kim, kim, house, page, first = true)
    private val asked = mutableListOf<Pair<String, String>>()

    private fun says(kind: String, houseId: String = house) = Transport { path, json ->
        asked += path to json
        Reply(200, if (path == "/pair") "{}" else "{\"kind\":\"$kind\",\"name\":\"Kim\",\"house\":\"home\",\"houseId\":\"$houseId\",\"machineId\":\"$page\",\"personId\":\"$sam\",\"person\":\"sam\"}")
    }
    private fun slot(houseId: String = house) = Pairing.look(says("confirm", houseId), confirm)
    private fun sent(name: String) = Json.parseToJsonElement(asked.last { it.first == "/pair" }.second).jsonObject[name]?.jsonPrimitive?.content

    @Test
    fun a_picture_says_where_the_house_is_and_what_it_is_for() {
        for ((text, base) in listOf(confirm to "https://10.0.0.2:4243", invite to "https://house.example", " hermod:invite:[fd00::2]:4243/$house#$code\n" to "https://[fd00::2]:4243")) assertEquals(base, Pairing.base(text), text)
        assertEquals(code, Pairing.code(confirm)); assertEquals(print, Pairing.print(confirm)); assertNull(Pairing.print(invite))
        assertEquals("confirm", Pairing.kind(confirm)); assertEquals("invite", Pairing.kind(invite)); assertEquals("", Pairing.kind("https://10.0.0.2/#$code"))
        for (odd in listOf("hermod:confirm:10.0.0.2/x#$code", "hermod:confirm:10.0.0.2#$code", "hermod:invite:10.0.0.2/${house}0#$code", "hermod:confirm:a@10.0.0.2/$house#$code", "hermod:confirm:/$house#$code", "hermod:confirm:10.0.0.2/$house#$code.x", "hermod:confirm:10.0.0.2/$house", "hermod:let-in:10.0.0.2/$house#$code", "hermod:invite:https://10.0.0.2/$house#$code", "Hermod:invite:10.0.0.2/$house#$code"))
            for (read in listOf<(String) -> Any?>({ Pairing.base(it) }, { if (it.startsWith("hermod:")) Pairing.code(it) else Pairing.base(it) })) assertFailsWith<IllegalArgumentException>(odd) { read(odd) }
    }

    /** What stood on one screen is read from that screen: a text that came another way could come from anybody. */
    @Test
    fun it_is_taken_from_the_camera_and_from_nowhere_else() {
        for (picture in listOf(confirm, " $invite")) assertFailsWith<IllegalArgumentException> { Pairing.typed(picture) }
        assertEquals("https://10.0.0.2/#$code", Pairing.typed("https://10.0.0.2/#$code"))
    }

    @Test
    fun the_picture_says_what_it_is_for_and_not_the_machine_in_between() {
        assertEquals("person", Pairing.look(says("person"), invite).kind); assertTrue(Pairing.look(says("person"), invite).isForAnApp); assertTrue(!Pairing.look(says("person"), "https://10.0.0.2/#$code").isForAnApp)
        for ((text, kind) in listOf(invite to "phone", invite to "confirm", confirm to "person", confirm to "phone", "https://10.0.0.2/#$code" to "confirm"))
            assertTrue(assertFailsWith<Refused>("$text $kind") { Pairing.look(says(kind), text) }.message!!.startsWith("the machine with the page says that this picture is for something else"))
    }

    /** The machine with the page could show somebody new a house of its own making, in which it says whatever it likes. */
    @Test
    fun the_picture_says_which_house_it_is_and_no_other_is_joined_or_answered() {
        for ((text, kind) in listOf(invite to "person", confirm to "confirm")) assertEquals("the machine with the page says another house than the picture does. Do not go on, and tell whoever looks after the house", assertFailsWith<Refused> { Pairing.look(says(kind, "9".repeat(64)), text) }.message)
        assertEquals(house, Pairing.look(says("person"), invite).houseId)
        Confirming.check(confirm, me)
        assertEquals("That picture is of another house than the one of this phone", assertFailsWith<NotSigned> { Confirming.check(confirm, me.copy(house = "9".repeat(64))) }.message)
        for (joins in listOf(invite, "https://10.0.0.2/#$code", code)) assertTrue(assertFailsWith<NotSigned> { Confirming.check(joins, me) }.message!!.contains("this one is in a house already"), joins)
        for (odd in listOf("hello", Codes.ofKey(me), "hermod:confirm:10.0.0.2#$code")) assertTrue(assertFailsWith<NotSigned> { Confirming.check(odd, me) }.message!!.endsWith("The house shows the right one at a computer: hermod confirm"), odd)
    }

    /** Only "confirmed" has the words that whoever typed the passphrase waits for, and no sentence sends anybody to take something back or to end a key: another key can be this person's own, in an account on a computer. */
    @Test
    fun what_was_seen_is_said_with_its_day_and_nobody_is_sent_to_take_anything_back() {
        val march = "3 March 2026"
        fun all(what: Seen.What) = Seen(what, "Kim", march).let { seen -> listOf(me, me.copy(back = null)).map { Confirming.standing(it, spki, seen) } + Confirming.says(seen) }
        for (text in all(Seen.What.CONFIRMED)) assertTrue(text.startsWith("Confirmed by the house, as Kim, on 3 March 2026."), text)
        for (text in all(Seen.What.CONFIRMED_BEFORE)) assertTrue(text.startsWith("The house had confirmed this phone before, as Kim, on 3 March 2026.") && "cannot see whether the old word still counts" in text, text)
        for (text in all(Seen.What.ANOTHER)) assertEquals("On 3 March 2026 the house confirmed another phone or computer as Kim. If that one is your own, all is well. If it is not, tell whoever has the passphrase of the house now.", text)
        for (text in all(Seen.What.ALIKE)) assertTrue(text.startsWith("On 3 March 2026 the house confirmed somebody as Kim, whose name looks like yours. If that is not somebody you know"), text)
        for (text in all(Seen.What.OLDER)) assertEquals("On 3 March 2026 the house confirmed another phone or computer as Kim. If that one is your own and you still have it, all is well. If you lost it, or never had another, tell whoever has the passphrase of the house.", text)
        for (what in Seen.What.entries) {
            for (text in all(what) + Confirming.heading(Seen(what, "Kim", march))) assertEquals(what == Seen.What.CONFIRMED, text.contains("confirmed by the house", ignoreCase = true), "$what: $text")
            for (text in all(what)) assertTrue(listOf("take that", "take it", "take this", "confirming back", "taken", "put out", "put-out", "end that", "--lost").none { it in text }, "$what: $text")
            assertEquals("", Confirming.standing(me.copy(person = sam), spki, Seen(what, "Kim", march)), "a further phone says nothing")
            assertEquals(what in setOf(Seen.What.CONFIRMED, Seen.What.ANOTHER, Seen.What.ALIKE), Seen(what, "Kim", march).isSettled)
        }
        for (text in all(Seen.What.NOTHING) + Confirming.WAITS) assertTrue(listOf("another", "somebody else", "take ").none { it in text.lowercase() }, text)
    }

    /** Whoever has the passphrase compares it with the day at the computer, which is by the clock of the house. */
    @Test
    fun a_day_is_the_one_that_it_is_in_the_house() {
        val evening = 1_798_074_600_000L // 2026-12-24T01:10:00Z
        assertEquals("23 December 2026", Confirming.day(evening, "America/New_York")); assertEquals("24 December 2026", Confirming.day(evening, "Europe/Berlin")); assertEquals("24 December 2026", Confirming.day(evening, "UTC"))
        assertEquals("25 December 2026", Confirming.day(evening + 43_200_000, "Pacific/Auckland"))
        for (none in listOf("", "Nowhere/Town", "?")) assertEquals("24 December 2026 by the clock of Greenwich", Confirming.day(evening, none), none)
        assertEquals("29 February 2028", Confirming.day(1_835_395_200_000, "UTC")); assertEquals("1 January 2027", Confirming.day(1_798_761_600_000, "UTC"))
    }

    @Test
    fun a_refused_answer_is_said_to_be_what_it_can_mean() {
        val why = Refused("another phone has used this QR code already")
        for (text in listOf(Confirming.refused(why), Confirming.invitationRefused(why))) assertTrue(text.startsWith("Another phone ") && "If you did not do that yourself, tell whoever" in text && why.message!! in text, text)
        assertTrue("tell whoever has the passphrase of the house not to type it" in Confirming.refused(why)); assertTrue("another phone answered" in Confirming.STILL_WAITING)
        assertTrue("forget this house and scan a new one. The words that you wrote down are then good for nothing." in Confirming.invitationRefused(why))
        // A picture that the house does not know at all: the same, before anything was asked.
        val unknown = Transport { _, _ -> Reply(400, "{\"error\":\"this QR code is good no more; show a new one\"}") }
        assertEquals(Confirming.late(Refused("this QR code is good no more; show a new one")), assertFailsWith<Refused> { Pairing.look(unknown, confirm) }.message); assertTrue(assertFailsWith<Refused> { Pairing.look(unknown, invite) }.message!!.startsWith("this QR code"))
    }

    /** A new phone on the first screen scans the picture that is for its person's old one: no 24 words are written down for nothing. */
    @Test
    fun a_phone_that_is_in_no_house_does_not_take_a_confirming_for_an_invitation() {
        assertEquals("This picture is for a phone that is in the house already. Scan it with the one with which you joined", assertFailsWith<IllegalArgumentException> { Pairing.toJoin(" $confirm\n") }.message)
        for (joins in listOf(invite, "https://10.0.0.2/#$code", "nonsense")) assertEquals(joins, Pairing.toJoin(joins))
        assertEquals("This picture says that the house itself invites you, as Kim. When you are in, this app says whether it has confirmed you.", Pairing.look(says("person"), invite).invites)
        assertEquals("sam invites you, as Kim.", Pairing.look(says("person"), "https://10.0.0.2/#$code").invites)
    }

    @Test
    fun its_person_is_asked_one_plain_question_and_what_is_sent_is_bound_to_the_picture() {
        val slot = slot()
        assertEquals("/pairing" to "{\"id\":\"" + Bytes.hex(Sha256.of("hermod confirming $code".encodeToByteArray())) + "\"}", asked.single(), "asked by a hash that is no pairing's")
        val asking = Confirming.asking(slot, me, spki)
        assertEquals("The house \"home\" asks whether this phone is Kim's own.", asking.says); assertEquals("Yes", asking.yes)
        assertTrue(signed.isEmpty() && asked.size == 1, "nothing before the yes")
        Confirming.answer(says("confirm"), slot, me, key)
        var said = byteArrayOf()
        for (text in listOf("hermod/3", "confirm", house, kim, slot.id, "here")) said += byteArrayOf(0, 0, 0, text.length.toByte()) + text.encodeToByteArray()
        assertContentEquals(said, signed.single())
        assertEquals(slot.id, sent("id")); assertEquals(Bytes.base64(spki), sent("key")); assertEquals("", sent("name")); assertEquals("here", sent("made")); assertEquals(Bytes.base64(ByteArray(64) { 5 }), sent("proof"))
        assertEquals(Bytes.base64(Sha256.hmac(code.encodeToByteArray(), said)), sent("seal"))
        assertTrue(asked.none { code in it.second }, "the code is never sent")
    }

    /** Told whose it is, and told that its key is the first one: it looks at the key itself. */
    @Test
    fun a_further_phone_cannot_answer_and_says_which_can() {
        for (told in listOf(me.copy(person = sam), me.copy(person = sam, key = sam))) {
            val asking = Confirming.asking(slot(), told, spki)
            assertTrue(!asking.isAnswerable && asking.says.startsWith("This phone cannot answer.") && "the phone with which Kim joined" in asking.says, asking.says)
            assertFailsWith<NotSigned> { Confirming.answer(says("confirm"), slot(), told, key) }
        }
        val other = Identity(kim, kim, "9".repeat(64), page, first = true)
        assertTrue(!Confirming.asking(slot(), other, spki).isAnswerable); assertFailsWith<NotSigned> { Confirming.answer(says("confirm"), slot(), other, key) }
        assertFailsWith<NotSigned> { Confirming.answer(says("person"), Pairing.look(says("person"), invite), me, key) }
        assertTrue(signed.isEmpty() && asked.none { it.first == "/pair" })
    }

    @Test
    fun a_phone_that_came_back_by_words_says_so_to_its_person_first_and_to_the_house() {
        for ((back, why) in listOf(true to "This phone's key came back by 24 words.", null to "This app does not know whether this phone's key was made here")) {
            val then = me.copy(back = back); val asking = Confirming.asking(slot(), then, spki)
            assertTrue(why in asking.says && "it will not confirm Kim by this phone, unless it had confirmed this same key as Kim before." in asking.says && "a new invitation" in asking.says, asking.says); assertEquals("Answer", asking.yes)
            Confirming.answer(says("confirm"), slot(), then, key)
            assertEquals("words", sent("made")); assertContentEquals(Confirming.said(house, kim, slot().id, "words"), signed.last())
        }
        assertEquals(true, Identity.from(me.copy(back = true).kept()).back); assertEquals(false, Identity.from(me.kept()).back)
        assertNull(Identity.from(me.kept().replace(",\"back\":false", "")).back, "where an earlier app kept nothing of it, it is not known"); assertNull(Identity.from(me.copy(back = null).kept()).back)
    }
}
