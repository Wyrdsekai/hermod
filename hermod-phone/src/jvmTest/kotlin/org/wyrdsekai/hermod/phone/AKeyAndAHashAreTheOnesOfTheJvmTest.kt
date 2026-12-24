package org.wyrdsekai.hermod.phone

import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What is written out in this library gives what the JVM's own gives, and a key is the one that its seed makes everywhere. */
class AKeyAndAHashAreTheOnesOfTheJvmTest {

    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(2 * it, 2 * it + 2).toInt(16).toByte() }

    @Test
    fun the_hash_and_the_hmac_for_texts_of_every_length() {
        val chance = Random(7)
        for (length in (0..300) + listOf(1000, 4095, 4096, 4097, 100_000)) {
            val message = chance.nextBytes(length)
            assertContentEquals(MessageDigest.getInstance("SHA-256").digest(message), Sha256.of(message), "of $length bytes")
            val key = chance.nextBytes(chance.nextInt(1, 200))
            val theirs = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(message)
            assertContentEquals(theirs, Sha256.hmac(key, message), "of $length bytes under a key of ${key.size}")
        }
    }

    @Test
    fun a_key_follows_from_its_seed_as_the_standard_prints_it() {
        // RFC 8032, 7.1, the first example.
        val key = JdkKeys.fromSeed(hex("9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60"))
        assertEquals("302a300506032b6570032100" + "d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a", Bytes.hex(key.spki))
        assertEquals("e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e065224901555fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b", Bytes.hex(key.sign(ByteArray(0))))
        assertEquals(64, Ids.of(key.spki).length)
        assertContentEquals(key.spki, JdkKeys.from(JdkKeys.kept(key)).spki, "kept and taken up again, it is the same key")
    }

    @Test
    fun what_a_fresh_key_signs_is_believed_by_whoever_has_its_public_half() {
        val key = JdkKeys.fresh()
        val other = JdkKeys.fresh()
        assertTrue(!key.spki.contentEquals(other.spki))
        val message = "something to stand for".encodeToByteArray()
        val public = KeyFactory.getInstance("Ed25519").generatePublic(X509EncodedKeySpec(key.spki))
        assertTrue(Signature.getInstance("Ed25519").run { initVerify(public); update(message); verify(key.sign(message)) })
        assertTrue(!Signature.getInstance("Ed25519").run { initVerify(public); update(message); verify(other.sign(message)) })
        assertTrue(runCatching { Ids.of(key.spki.copyOf(43)) }.isFailure)
    }

    @Test
    fun the_public_half_worked_out_here_is_the_one_that_the_jvm_and_the_standard_give() {
        // RFC 8032, 7.1: the first three examples.
        for ((seed, public) in listOf(
            "9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60" to "d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a",
            "4ccd089b28ff96da9db6c346ec114e0f5b8a319f35aba624da8cf6ed4fb8a6fb" to "3d4017c3e843895a92b70aa74d1b7ebc9c982ccf2ec4968cc0cd55f12af4660c",
            "c5aa8df43f9f837bedb7442f31dcb7b166d38535076f094b85ce3a2e0b4458f7" to "fc51cd8e6218a1a38da47ed00230f0580816ed13ba3303ac5deb911548908025")) {
            assertEquals("302a300506032b6570032100$public", Bytes.hex(FromSeed.spki(hex(seed))))
        }
        val chance = Random(11)
        repeat(200) {
            val seed = chance.nextBytes(32)
            assertContentEquals(JdkKeys.fromSeed(seed).spki, FromSeed.spki(seed), "for the seed " + Bytes.hex(seed))
            assertContentEquals(JdkKeys.kept(JdkKeys.fromSeed(seed)), FromSeed.pkcs8(seed))
        }
        // The edges: nothing but zeros, nothing but ones.
        for (seed in listOf(ByteArray(32), ByteArray(32) { -1 })) assertContentEquals(JdkKeys.fromSeed(seed).spki, FromSeed.spki(seed))
    }

    /** The lines that the README shows, here so that they are compiled: what is printed there is what works. */
    @Suppress("unused")
    private fun asTheReadmeSaysIt(link: String) {
        val base = Pairing.base(link)
        val authority = HttpsTransport.known(base, Pairing.print(link)!!)
        val page = HttpsTransport(base, HttpsTransport.authority(authority))
        val slot = Pairing.look(page, link)
        val key = JdkKeys.fresh()
        val me = Pairing.answer(page, slot, key, "Kim's phone")
        val phone = Phone(me, key, page, now = System::currentTimeMillis, random = { n -> ByteArray(n).also(java.security.SecureRandom()::nextBytes) }, pause = Thread::sleep)
        if (phone.isKnown()) println(phone.call("status"))
    }
}
