package org.wyrdsekai.hermod;

import java.math.BigInteger;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Set;

/**
 * Public keys and the ids made from them. Every key is Ed25519, carried as X.509 SPKI bytes.
 *
 * <p>The id of a house, an issuer, a machine or a person is the fingerprint of its key, so nobody can take an id
 * without the key that belongs to it.</p>
 */
public final class Keys {

    /** What comes before the 32 key bytes in the one SPKI form that is accepted: one key must have one fingerprint. */
    private static final byte[] SPKI_PREFIX = {0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00};
    private static final int SPKI_LENGTH = SPKI_PREFIX.length + 32;
    private static final BigInteger P = BigInteger.TWO.pow(255).subtract(BigInteger.valueOf(19));
    private static final BigInteger ORDER_8 = new BigInteger("05fc536d880238b13933c6d305acdfd5f098eff289f4c345b027b2c28f95e826", 16);
    /**
     * The heights of the eight points of small order. With such a "key", one fixed signature is good for any message,
     * so anybody could sign for whoever was approved with it.
     */
    private static final Set<BigInteger> SMALL_ORDER =
        Set.of(BigInteger.ZERO, BigInteger.ONE, P.subtract(BigInteger.ONE), ORDER_8, P.subtract(ORDER_8));
    private static final SecureRandom RANDOM = new SecureRandom();

    private Keys() {}

    /**
     * Whether these bytes are an Ed25519 public key in the accepted form, and one that only its owner can sign with.
     *
     * @param spki the bytes
     * @return true if they are
     */
    public static boolean isKey(byte[] spki) {
        if (spki == null || spki.length != SPKI_LENGTH
                || !Arrays.equals(spki, 0, SPKI_PREFIX.length, SPKI_PREFIX, 0, SPKI_PREFIX.length)) return false;
        var height = new byte[32]; // little-endian on the wire; the top bit is the sign of the other coordinate
        for (int i = 0; i < 32; i++) height[i] = spki[SPKI_LENGTH - 1 - i];
        height[0] &= 0x7f;
        var y = new BigInteger(1, height);
        return y.compareTo(P) < 0 && !SMALL_ORDER.contains(y);
    }

    /**
     * The id that belongs to a key: the SHA-256 of its SPKI bytes, as 64 lowercase hex digits.
     *
     * @param spki the public key
     * @return its fingerprint
     * @throws IllegalArgumentException if the bytes are not an Ed25519 key
     */
    public static String idOf(byte[] spki) {
        if (!isKey(spki)) throw new IllegalArgumentException("not an Ed25519 public key");
        return hex(sha256(spki));
    }

    /**
     * A random 128-bit id, for what has no key of its own: a loan, a revocation, an invitation, an offer, a request.
     *
     * @return 32 lowercase hex digits
     */
    public static String randomId() {
        var b = new byte[16];
        RANDOM.nextBytes(b);
        return hex(b);
    }

    /**
     * Whether a signature is this key's signature over these bytes.
     *
     * @param spki      the public key
     * @param data      what was signed
     * @param signature the signature
     * @return true only when it verifies; false for anything missing or malformed
     */
    public static boolean verify(byte[] spki, byte[] data, byte[] signature) {
        if (!isKey(spki) || data == null || signature == null || signature.length != 64) return false;
        try {
            var s = Signature.getInstance("Ed25519");
            s.initVerify(publicKey(spki));
            s.update(data);
            return s.verify(signature);
        } catch (Exception e) {
            return false;
        }
    }

    /** Large-field digests, for the test that proves a stream does not hash its large request once a piece. */
    private static final java.util.concurrent.atomic.LongAdder LARGE_HASHES = new java.util.concurrent.atomic.LongAdder();

    /**
     * How many fields of at least 1 MB have been hashed in this process. Diagnostic only; nothing is decided by it.
     *
     * @return the count of large digests computed so far
     */
    public static long largeHashes() { return LARGE_HASHES.sum(); }

    static PublicKey publicKey(byte[] spki) throws Exception {
        return KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(spki));
    }

    static byte[] sha256(byte[] data) {
        if (data.length >= 1_000_000) LARGE_HASHES.increment();
        try {
            return MessageDigest.getInstance("SHA-256").digest(data);
        } catch (Exception e) {
            throw new IllegalStateException("this Java has no SHA-256", e);
        }
    }

    static String hex(byte[] b) { return HexFormat.of().formatHex(b); }

    /** Whether this is an id made from a key. */
    static boolean isKeyId(String s) { return isHex(s, 64); }

    /** Whether this is a random id. */
    static boolean isRandomId(String s) { return isHex(s, 32); }

    private static boolean isHex(String s, int digits) {
        if (s == null || s.length() != digits) return false;
        for (int i = 0; i < digits; i++) {
            char c = s.charAt(i);
            if (!(c >= '0' && c <= '9' || c >= 'a' && c <= 'f')) return false;
        }
        return true;
    }
}
