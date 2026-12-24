package org.wyrdsekai.hermod.phone

/**
 * A key of the phone's own. The private half stays wherever the phone keeps it, and only signatures come out: this
 * library never sees it. An app gives a key that its system guards where it has one.
 */
interface PhoneKey {
    /** The public half, as the 44 bytes of X.509 SPKI in which every key of a house travels. */
    val spki: ByteArray

    /** An Ed25519 signature of exactly these bytes: 64 bytes. */
    fun sign(message: ByteArray): ByteArray
}

/** Whatever makes keys on this kind of machine. */
interface KeyMaker {
    /** A new key, made here and never shown. */
    fun fresh(): PhoneKey

    /** The key that follows from 32 bytes, as RFC 8032 says it: for somebody whose keys come from their 24 words. */
    fun fromSeed(seed: ByteArray): PhoneKey
}

/** The house said no, in its own words. */
class Refused(message: String) : Exception(message)

/** The machine with the page was not reached, or what came from it was not understood. Nothing is known of what was asked. */
class Unreachable(message: String, cause: Throwable? = null) : Exception(message, cause)

/** This phone will not sign what it was asked to, and says why. Nothing was signed. */
open class NotSigned(message: String) : Exception(message)

/** A machine took nothing, and the machine with the page wants a second request signed for the same question. One is signed for one question: the phone asks anew. */
internal class AskAnew(message: String) : NotSigned(message)

/** This phone signed, and then something went wrong. What was signed is out of its hands, and may count. */
class SignedAlready(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Ids, as the protocol makes them. */
object Ids {
    private val SPKI = byteArrayOf(0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00)

    /** The id of a key: the SHA-256 of its 44 bytes, as 64 small hex digits. */
    @Throws(Exception::class)
    fun of(spki: ByteArray): String {
        require(spki.size == 44 && spki.copyOf(12).contentEquals(SPKI)) { "that is no Ed25519 key in the form in which keys travel" }
        return Bytes.hex(Sha256.of(spki))
    }

    /** What two phones show of a new key, for somebody to compare: sixteen digits, in fours. For so many nobody finds another key while two people wait. */
    fun toCompare(id: String): String = id.take(16).chunked(4).joinToString(" ")

    fun isId(s: String): Boolean = s.length == 64 && s.all { it in '0'..'9' || it in 'a'..'f' }
}
