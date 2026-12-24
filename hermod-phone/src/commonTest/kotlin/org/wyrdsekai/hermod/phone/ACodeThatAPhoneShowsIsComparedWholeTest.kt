package org.wyrdsekai.hermod.phone

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The code that a phone with a new key shows the one that signs for it. The whole of it is compared, and it is taken for nothing else. */
class ACodeThatAPhoneShowsIsComparedWholeTest {

    private val house = "a".repeat(64); private val key = "d".repeat(64); private val other = "2".repeat(64)
    private val me = Identity("1".repeat(64), key, house, "b".repeat(64), first = false)
    private val link = "https://10.0.0.2:4243/#AbCdEfGhIjKlMnOpQrSt-_." + "x".repeat(43)
    private val asks = Look("", "", "1", "", "a browser", "scan it", Codes.key(house, key))

    private fun planned(look: Look? = asks, says: () -> Unit = {}) = Giving.Planned(listOf("it"), "p", emptyList(), look, accepts = says)
    private fun no(text: String, look: Look = asks) = assertFailsWith<NotSigned> { planned(look).scanned(text) }.message!!

    @Test
    fun the_right_one_goes_on_and_another_ends_it_whatever_is_said_afterwards() {
        assertEquals("hermod:key/$house/$key", Codes.ofKey(me))
        var said = 0
        val right = planned { said++ }; right.scanned(" " + Codes.ofKey(me) + "\n"); assertTrue(right.isLooked && !right.isOver); assertEquals(1, said)
        val wrong = planned { said++ }
        assertTrue(assertFailsWith<NotSigned> { wrong.scanned(Codes.key(house, key.dropLast(1) + "e")) }.message!!.startsWith("That is not the phone that answered"))
        assertTrue(wrong.isOver); wrong.looked(); wrong.lookedWithoutComparing(); assertTrue(!wrong.isLooked)
        assertEquals("another code was scanned for this before. Begin anew", assertFailsWith<NotSigned> { wrong.scanned(Codes.ofKey(me)) }.message)
        assertEquals(1, said)
    }

    @Test
    fun a_code_of_another_kind_is_said_to_be_what_it_is_and_the_right_one_can_still_be_scanned() {
        val right = ". The phone that is being paired shows the right one while it waits"
        val code = "10.0.0.2:4243/$house#AbCdEfGhIjKlMnOpQrSt-_." + "x".repeat(43)
        for (joins in listOf(link, "https://10.0.0.2:4243/#AbCdEfGhIjKlMnOpQrSt-_", "AbCdEfGhIjKlMnOpQrSt-_", "hermod:invite:$code")) assertEquals("That is a code by which a phone, or somebody new, comes into a house$right", no(joins), joins)
        assertEquals("That is a picture by which the house confirms somebody who is in it$right", no("hermod:confirm:$code"))
        assertTrue(no("ABCDEFG-".repeat(8).dropLast(1)).startsWith("That is the code of a device or a machine, for the app that carries folders."))
        assertEquals("That is the code of another house", no(Codes.key("9".repeat(64), key)))
        for (odd in listOf("", "hello", Codes.ofKey(me) + "0", Codes.ofKey(me).uppercase(), "x" + Codes.ofKey(me), "hermod:person/$house/$key", "https://example.org/")) assertEquals("That is no code of Hermod's$right", no(odd), odd)
        assertEquals("there is no code that belongs to this", no(Codes.ofKey(me), Look("", "")))
        val p = planned(); assertFailsWith<NotSigned> { p.scanned(link) }; assertTrue(!p.isOver); p.scanned(Codes.ofKey(me)); assertTrue(p.isLooked)
        assertNull(planned(null).look)
    }

    @Test
    fun it_lets_nobody_into_a_house() {
        for (read in listOf<(String) -> Any?>({ Pairing.code(it) }, { Pairing.base(it) }, { Pairing.print(it) }))
            assertEquals("that is the code of a phone that is just being paired, which shows its new key, and lets nobody in", assertFailsWith<IllegalArgumentException> { read(Codes.ofKey(me)) }.message)
    }

    /** Only where the other phone uses a browser does its person go on without a comparison; a name that moved takes its own yes. */
    @Test
    fun nobody_goes_round_what_is_to_be_read() {
        val moved = planned(Look("Kim was somebody else", "Yes, that is right")); moved.lookedWithoutComparing(); assertTrue(!moved.isLooked); moved.looked(); assertTrue(moved.isLooked)
        val browser = planned(); browser.lookedWithoutComparing(); assertTrue(browser.isLooked)
    }
}
