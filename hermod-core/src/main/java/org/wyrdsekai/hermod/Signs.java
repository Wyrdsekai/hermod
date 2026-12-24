package org.wyrdsekai.hermod;

/**
 * Whatever can sign with one key: the key itself, or somebody who keeps it and gives nothing but signatures, such as a
 * phone.
 */
public interface Signs {

    /**
     * The id that belongs to the key.
     *
     * @return the fingerprint of its public half
     */
    String id();

    /**
     * Sign. It may take as long as a person needs to say yes.
     *
     * @param data what to sign
     * @return the Ed25519 signature, 64 bytes
     */
    byte[] sign(byte[] data);
}
