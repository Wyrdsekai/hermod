package org.wyrdsekai.hermod.phone

import kotlin.io.encoding.Base64

/**
 * How a signature's fields are written, as PROTOCOL.md says it: a text or bytes as their length in four bytes and then
 * themselves, a number in eight, both with the large end first.
 */
internal object Bytes {

    fun field(bytes: ByteArray): ByteArray = count(bytes.size) + bytes

    fun text(s: String): ByteArray = field(s.encodeToByteArray())

    fun count(n: Int): ByteArray = byteArrayOf((n ushr 24).toByte(), (n ushr 16).toByte(), (n ushr 8).toByte(), n.toByte())

    fun number(n: Long): ByteArray = ByteArray(8) { i -> (n ushr (56 - 8 * i)).toByte() }

    fun joined(vararg parts: ByteArray): ByteArray {
        val out = ByteArray(parts.sumOf { it.size })
        var at = 0
        for (p in parts) { p.copyInto(out, at); at += p.size }
        return out
    }

    private const val HEX = "0123456789abcdef"

    /** Always small letters: an id in capitals is another text, and the house would not find it. */
    fun hex(bytes: ByteArray): String {
        val out = StringBuilder(bytes.size * 2)
        for (b in bytes) { out.append(HEX[(b.toInt() shr 4) and 15]); out.append(HEX[b.toInt() and 15]) }
        return out.toString()
    }

    /** The alphabet with + and /, and = to fill up: what every key and signature travels in. */
    fun base64(bytes: ByteArray): String = Base64.Default.encode(bytes)

    fun fromBase64(s: String): ByteArray = Base64.Default.decode(s)

    /** In the letters that a link may hold, with nothing to fill up. */
    fun forALink(bytes: ByteArray): String = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).encode(bytes)

    /** A text that would not be the same bytes everywhere: half of a pair of code units, which one machine writes as a question mark and another otherwise. */
    fun isWhole(s: String): Boolean {
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c.isHighSurrogate()) { if (i + 1 >= s.length || !s[i + 1].isLowSurrogate()) return false; i += 2; continue }
            if (c.isLowSurrogate()) return false
            i++
        }
        return true
    }
}
