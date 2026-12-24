package org.wyrdsekai.hermod.node;

import org.wyrdsekai.hermod.SigningKey;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * The one secret that a house is made from: 32 random bytes, or the 24 words that say the same. Two keys come from it,
 * always the same two: the key of the house, and the owner's own, which their further keys on each machine hang from.
 * So one sheet of paper brings both back.
 *
 * <p>The words are those of BIP-39, so that a mistake in writing them down is noticed.</p>
 */
public final class OwnerSecret {

    private static final List<String> WORDS = words();
    private final byte[] root;

    private OwnerSecret(byte[] root) { this.root = root.clone(); }

    /**
     * A new secret.
     *
     * @return one that nobody else has
     */
    public static OwnerSecret random() {
        var b = new byte[32];
        new SecureRandom().nextBytes(b);
        return new OwnerSecret(b);
    }

    static OwnerSecret of(byte[] root) {
        if (root.length != 32) throw new IllegalArgumentException("the secret has 32 bytes");
        return new OwnerSecret(root);
    }

    /**
     * The secret that 24 words say.
     *
     * @param text the words, with anything between them that is not a letter
     * @return the secret
     * @throws IllegalArgumentException if a word is not in the list, or if they do not belong together. Says which word,
     *                                  by its place.
     */
    public static OwnerSecret fromWords(String text) {
        var given = Arrays.stream(text.toLowerCase(Locale.ROOT).split("[^a-z]+")).filter(w -> !w.isEmpty()).toList();
        if (given.size() != 24) throw new IllegalArgumentException("there are 24 words, and these are " + given.size());
        var bits = new boolean[264];
        for (int i = 0; i < 24; i++) {
            int n = Collections.binarySearch(WORDS, given.get(i));
            if (n < 0) throw new IllegalArgumentException("word " + (i + 1) + " is not one of the list");
            for (int b = 0; b < 11; b++) bits[i * 11 + b] = (n >> (10 - b) & 1) == 1;
        }
        var all = new byte[33];
        for (int i = 0; i < 264; i++) if (bits[i]) all[i / 8] |= (byte) (0x80 >> i % 8);
        var root = Arrays.copyOf(all, 32);
        if (check(root) != all[32]) throw new IllegalArgumentException("these words do not belong together: one is wrong, or two have changed places");
        return new OwnerSecret(root);
    }

    /**
     * The secret as words, to be written on paper.
     *
     * @return 24 words
     */
    public List<String> asWords() {
        var all = Arrays.copyOf(root, 33);
        all[32] = check(root);
        var out = new ArrayList<String>();
        for (int i = 0; i < 24; i++) {
            int n = 0;
            for (int b = i * 11; b < i * 11 + 11; b++) n = n << 1 | all[b / 8] >> (7 - b % 8) & 1;
            out.add(WORDS.get(n));
        }
        return out;
    }

    /**
     * The key of the house.
     *
     * @return the key
     */
    public SigningKey houseKey() { return derived("hermod house key"); }

    /**
     * The key that the owner's own id is made from.
     *
     * @return the key
     */
    public SigningKey personKey() { return derived("hermod person key"); }

    /** What locks the copies that this person keeps on other machines. With the words it can be had again, and the copies with it. */
    String storageKey() { return java.util.HexFormat.of().formatHex(seed("hermod storage key")); }

    /**
     * The key of a program of the house. It follows from the house's words and the program's name, so that the house
     * has the same program again on another machine by what it has on paper, with every grant that names it.
     */
    SigningKey programKey(String name) { return derived("hermod program key " + name.toLowerCase(java.util.Locale.ROOT)); }

    /** What locks the copies that such a program keeps. With the house's words they open again. */
    String programStorageKey(String name) { return java.util.HexFormat.of().formatHex(seed("hermod program storage key " + name.toLowerCase(java.util.Locale.ROOT))); }

    byte[] root() { return root.clone(); }

    private SigningKey derived(String what) { return SigningKey.fromSeed(seed(what)); }

    private byte[] seed(String what) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(root, "HmacSHA256"));
            return mac.doFinal(what.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("every Java has this", e);
        }
    }

    private static byte check(byte[] root) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(root)[0];
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("every Java has this", e);
        }
    }

    private static List<String> words() {
        try (var in = OwnerSecret.class.getResourceAsStream("words.txt")) {
            var all = new String(in.readAllBytes(), StandardCharsets.US_ASCII).lines().toList();
            if (all.size() != 2048) throw new IllegalStateException("the word list is not whole");
            return all;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Nothing of it: a secret must not end up in a log by being printed. */
    @Override
    public String toString() { return "OwnerSecret"; }
}
