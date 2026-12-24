package org.wyrdsekai.hermod.phone

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** SHA-256 and its HMAC are written out in this library, so they are held to the examples that their standards print. */
class WhatIsHashedHereIsWhatEverybodyHashesTest {

    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(2 * it, 2 * it + 2).toInt(16).toByte() }

    @Test
    fun the_examples_of_the_standard() {
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", Bytes.hex(Sha256.of(ByteArray(0))))
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", Bytes.hex(Sha256.of("abc".encodeToByteArray())))
        assertEquals("248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1", Bytes.hex(Sha256.of("abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq".encodeToByteArray())))
        assertEquals("cdc76e5c9914fb9281a1c7e284d73e67f1809a48a497200e046d39ccc7112cd0", Bytes.hex(Sha256.of(ByteArray(1_000_000) { 'a'.code.toByte() })))
    }

    @Test
    fun the_examples_for_the_hmac() {
        assertEquals("b0344c61d8db38535ca8afceaf0bf12b881dc200c9833da726e9376c2e32cff7", Bytes.hex(Sha256.hmac(ByteArray(20) { 0x0b }, "Hi There".encodeToByteArray())))
        assertEquals("5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843", Bytes.hex(Sha256.hmac("Jefe".encodeToByteArray(), "what do ya want for nothing?".encodeToByteArray())))
        assertEquals("60e431591ee0b67f0d8a26aacbf5b77f8e0bc6213728c5140546040f0ee37f54",
            Bytes.hex(Sha256.hmac(ByteArray(131) { 0xaa.toByte() }, "Test Using Larger Than Block-Size Key - Hash Key First".encodeToByteArray())))
    }

    @Test
    fun fields_are_written_with_their_length_in_front_and_the_large_end_first() {
        assertContentEquals(hex("00000003616263"), Bytes.text("abc"))
        assertContentEquals(hex("00000002c3a9"), Bytes.text("é"), "a text is counted in its bytes, not its letters")
        assertContentEquals(hex("0000018bcfe56800"), Bytes.number(1_700_000_000_000L))
        assertContentEquals(hex("00000100"), Bytes.count(256))
        assertEquals("00ff10ab", Bytes.hex(hex("00ff10ab")))
        assertEquals("AQID/v8=", Bytes.base64(byteArrayOf(1, 2, 3, -2, -1)), "the alphabet with + and /, filled up with =")
        assertTrue(Bytes.isWhole("a \uD83D\uDE00 b"))
        assertFalse(Bytes.isWhole("half \uD83D of a pair"), "one machine would write it as a question mark and another otherwise, and the hash would differ")
        assertFalse(Bytes.isWhole("\uDE00"))
    }

    @Test
    fun a_code_is_the_end_of_the_link_and_the_house_is_asked_by_its_hash() {
        assertEquals("AbCdEfGhIjKlMnOpQrSt-_", Pairing.code("https://10.0.0.2:4243/#AbCdEfGhIjKlMnOpQrSt-_"))
        assertEquals("AbCdEfGhIjKlMnOpQrSt-_", Pairing.code("  AbCdEfGhIjKlMnOpQrSt-_\n"))
        for (no in listOf("", "https://10.0.0.2:4243/", "https://10.0.0.2:4243/#short", "https://10.0.0.2:4243/#AbCdEfGhIjKlMnOpQrSt-_x", "AbCdEfGhIjKlMnOpQrSt+/")) {
            assertTrue(runCatching { Pairing.code(no) }.exceptionOrNull() is IllegalArgumentException, no)
        }
        assertEquals(Bytes.hex(Sha256.of("hermod pairing AbCdEfGhIjKlMnOpQrSt-_".encodeToByteArray())), Pairing.idOf("AbCdEfGhIjKlMnOpQrSt-_"))
        // After the code a link may say by what the house is known at first sight.
        val print = Pairing.printOf("an authority".encodeToByteArray())
        assertEquals(43, print.length)
        val link = "https://10.0.0.2:4243/#AbCdEfGhIjKlMnOpQrSt-_.$print"
        assertEquals("AbCdEfGhIjKlMnOpQrSt-_", Pairing.code(link))
        assertEquals(print, Pairing.print(link))
        assertEquals("https://10.0.0.2:4243", Pairing.base(link))
        assertEquals(null, Pairing.print("https://10.0.0.2:4243/#AbCdEfGhIjKlMnOpQrSt-_"), "a link that names none, as an older house makes them")
        for (no in listOf("https://10.0.0.2:4243/#AbCdEfGhIjKlMnOpQrSt-_.short", "https://10.0.0.2:4243/#AbCdEfGhIjKlMnOpQrSt-_.", "https://10.0.0.2:4243/#AbCdEfGhIjKlMnOpQrSt-_.$print.more")) {
            assertTrue(runCatching { Pairing.code(no) }.exceptionOrNull() is IllegalArgumentException, no)
        }
        assertTrue(runCatching { Pairing.base("http://10.0.0.2/#AbCdEfGhIjKlMnOpQrSt-_") }.isFailure, "a page is reached over https")
        assertEquals(64, Pairing.idOf("AbCdEfGhIjKlMnOpQrSt-_").length)
    }
}
