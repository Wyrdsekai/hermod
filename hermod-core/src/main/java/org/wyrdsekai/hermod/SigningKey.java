package org.wyrdsekai.hermod;

import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.spec.NamedParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Arrays;

/**
 * A private key and the id that belongs to it. One key does one job: a house, an issuer, a machine and a person each
 * have their own.
 */
public final class SigningKey implements Signs {

    private final PrivateKey privateKey;
    private final byte[] publicKey;
    private final String id;

    private SigningKey(PrivateKey privateKey, byte[] publicKey) {
        this.privateKey = privateKey;
        this.publicKey = publicKey.clone();
        this.id = Keys.idOf(publicKey);
    }

    /**
     * A new key.
     *
     * @return a key nobody else has
     */
    public static SigningKey generate() {
        try {
            var pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
            return new SigningKey(pair.getPrivate(), pair.getPublic().getEncoded());
        } catch (Exception e) {
            throw new IllegalStateException("this Java has no Ed25519", e);
        }
    }

    /**
     * The key that belongs to a seed: always the same one.
     *
     * @param seed 32 bytes that nobody else knows, which are the private half
     * @return the key
     */
    public static SigningKey fromSeed(byte[] seed) {
        if (seed.length != 32) throw new IllegalArgumentException("a seed has 32 bytes");
        try {
            var g = KeyPairGenerator.getInstance("Ed25519");
            g.initialize(NamedParameterSpec.ED25519, new SecureRandom() { // the generator takes the private half from here, and works out the public one
                @Override public void nextBytes(byte[] b) {
                    if (b.length != seed.length) throw new IllegalStateException("this Java makes Ed25519 keys in another way");
                    System.arraycopy(seed, 0, b, 0, b.length);
                }
            });
            var pair = g.generateKeyPair();
            var held = pair.getPrivate().getEncoded();
            if (!Arrays.equals(held, held.length - seed.length, held.length, seed, 0, seed.length)) throw new IllegalStateException("this Java makes Ed25519 keys in another way");
            return of(pair.getPublic().getEncoded(), held);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("this Java has no Ed25519", e);
        }
    }

    /**
     * A key read back from where it was kept.
     *
     * @param publicKey  the public half, X.509 SPKI bytes
     * @param privateKey the private half, PKCS#8 bytes
     * @return the key
     * @throws IllegalArgumentException if the two halves do not belong together, or are not Ed25519
     */
    public static SigningKey of(byte[] publicKey, byte[] privateKey) {
        try {
            var key = new SigningKey(KeyFactory.getInstance("Ed25519").generatePrivate(new PKCS8EncodedKeySpec(privateKey)), publicKey);
            var probe = new byte[]{1, 2, 3};
            if (!Keys.verify(publicKey, probe, key.sign(probe))) {
                throw new IllegalArgumentException("the two halves of this key do not belong together");
            }
            return key;
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("not an Ed25519 key", e);
        }
    }

    /**
     * The id that belongs to this key.
     *
     * @return the fingerprint of the public half
     */
    @Override
    public String id() { return id; }

    /**
     * The public half.
     *
     * @return X.509 SPKI bytes
     */
    public byte[] publicKey() { return publicKey.clone(); }

    /**
     * The private half, for whoever keeps it. Never send it and never log it.
     *
     * @return PKCS#8 bytes
     */
    public byte[] privateKey() { return privateKey.getEncoded(); }

    /**
     * Sign.
     *
     * @param data what to sign
     * @return the Ed25519 signature, 64 bytes
     */
    @Override
    public byte[] sign(byte[] data) {
        try {
            var s = Signature.getInstance("Ed25519");
            s.initSign(privateKey);
            s.update(data);
            return s.sign();
        } catch (Exception e) {
            throw new IllegalStateException("could not sign", e);
        }
    }

    /** The id only: a key must not end up in a log by being printed. */
    @Override
    public String toString() { return "SigningKey[" + id + "]"; }
}
