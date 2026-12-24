package org.wyrdsekai.hermod.phone

import java.math.BigInteger
import java.security.MessageDigest

/**
 * The public half of the Ed25519 key that follows from 32 bytes, as RFC 8032 says it. A JVM gives it when it makes the
 * key itself, but a phone's own library for keys takes the private half and does not say the public one, so it is
 * worked out here. Only this: nothing is signed with these numbers, signing stays with the system's own code.
 *
 * It is done once, when somebody's key is first made from their words or brought back from them, and it takes as long
 * as the numbers happen to take: it is not written to hide them from somebody who measures this program closely.
 */
object FromSeed {

    private val P = BigInteger.TWO.pow(255) - BigInteger.valueOf(19)
    private val D = (-BigInteger.valueOf(121665) * BigInteger.valueOf(121666).modInverse(P)).mod(P)
    private val BX = BigInteger("15112221349535400772501151409588531511454012693041857206046113283949847762202")
    private val BY = BigInteger("46316835694926478169428394003475163141307993866256225615783033603165251855960")
    private val SPKI = byteArrayOf(0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00)
    private val PKCS8 = byteArrayOf(0x30, 0x2e, 0x02, 0x01, 0x00, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x04, 0x22, 0x04, 0x20)

    /** The public key, in the 44 bytes in which keys travel. */
    fun spki(seed: ByteArray): ByteArray {
        require(seed.size == 32) { "a key follows from 32 bytes" }
        val h = MessageDigest.getInstance("SHA-512").digest(seed)
        h[0] = (h[0].toInt() and 248).toByte()
        h[31] = ((h[31].toInt() and 127) or 64).toByte()
        val a = BigInteger(1, h.copyOf(32).reversedArray())
        // The point that the base is multiplied to: doubled and added, bit by bit.
        var x = BigInteger.ZERO; var y = BigInteger.ONE
        var bx = BX; var by = BY
        for (i in 0 until 255) {
            if (a.testBit(i)) { val s = plus(x, y, bx, by); x = s.first; y = s.second }
            val twice = plus(bx, by, bx, by); bx = twice.first; by = twice.second
        }
        val out = y.toByteArray().reversedArray().copyOf(32) // the small end first; what toByteArray puts in front for the sign falls off
        if (x.testBit(0)) out[31] = (out[31].toInt() or 0x80).toByte()
        return SPKI + out
    }

    /** The private half as a file of keys has it (PKCS#8), for the system's own code to sign with. */
    fun pkcs8(seed: ByteArray): ByteArray {
        require(seed.size == 32)
        return PKCS8 + seed
    }

    private fun plus(x1: BigInteger, y1: BigInteger, x2: BigInteger, y2: BigInteger): Pair<BigInteger, BigInteger> {
        val t = D * x1 * x2 % P * y1 % P * y2 % P
        val x = (x1 * y2 + x2 * y1) % P * (BigInteger.ONE + t).modInverse(P) % P
        val y = (y1 * y2 + x1 * x2) % P * (BigInteger.ONE - t).mod(P).modInverse(P) % P
        return x to y
    }
}
