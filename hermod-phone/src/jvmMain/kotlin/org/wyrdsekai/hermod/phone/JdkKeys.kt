package org.wyrdsekai.hermod.phone

import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.NamedParameterSpec

/**
 * Keys made by the JVM itself. The private half is in the memory of the program and nowhere else unless the app keeps
 * it ([kept]); an app on a phone gives a key that the phone's own keystore guards, where it has one for Ed25519.
 */
object JdkKeys : KeyMaker {

    private val PKCS8 = byteArrayOf(0x30, 0x2e, 0x02, 0x01, 0x00, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x04, 0x22, 0x04, 0x20)

    private class Own(val private: PrivateKey, override val spki: ByteArray) : PhoneKey {
        override fun sign(message: ByteArray): ByteArray = Signature.getInstance("Ed25519").run { initSign(private); update(message); sign() }
    }

    override fun fresh(): PhoneKey {
        val pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
        return Own(pair.private, pair.public.encoded)
    }

    /**
     * The JVM makes a key from 32 bytes of chance, which are the seed that RFC 8032 speaks of. Given these 32 in the
     * place of chance, it makes the key that follows from them, and both halves of it.
     */
    override fun fromSeed(seed: ByteArray): PhoneKey {
        require(seed.size == 32) { "a key follows from 32 bytes" }
        val generator = KeyPairGenerator.getInstance("Ed25519")
        generator.initialize(NamedParameterSpec.ED25519, object : SecureRandom() {
            override fun nextBytes(bytes: ByteArray) { check(bytes.size == 32) { "this JVM makes its keys otherwise" }; seed.copyInto(bytes) }
        })
        val pair = generator.generateKeyPair()
        check(pair.private.encoded.contentEquals(PKCS8 + seed)) { "this JVM makes its keys otherwise" }
        return Own(pair.private, pair.public.encoded)
    }

    /** A key as [kept] gave it. */
    fun from(kept: ByteArray): PhoneKey {
        require(kept.size == 48 && kept.copyOf(16).contentEquals(PKCS8)) { "that is no key as it is kept here" }
        return fromSeed(kept.copyOfRange(16, 48))
    }

    /** The private half, for an app that has nowhere better to keep it than a file of its own. Whoever reads this is the phone. */
    fun kept(key: PhoneKey): ByteArray = (key as? Own)?.private?.encoded ?: throw IllegalArgumentException("that key was not made here")
}
