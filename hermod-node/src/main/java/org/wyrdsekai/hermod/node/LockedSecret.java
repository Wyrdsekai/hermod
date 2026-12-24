package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.ObjectMapper;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;

/**
 * The owner's secret on disk, locked with a passphrase. Whoever copies the file can try passphrases as fast as their
 * machines allow, so each try is made slow and a short one is not taken.
 */
final class LockedSecret {

    /** As slow as a person does not mind: about a third of a second. */
    private static final int ROUNDS = 1_000_000;
    static final int SHORTEST = 12;
    private static final ObjectMapper JSON = new ObjectMapper();

    private LockedSecret() {}

    static void write(Path file, OwnerSecret secret, char[] passphrase) throws IOException {
        check(passphrase);
        var random = new SecureRandom();
        var salt = new byte[16];
        var nonce = new byte[12];
        random.nextBytes(salt);
        random.nextBytes(nonce);
        var locked = cipher(Cipher.ENCRYPT_MODE, passphrase, salt, ROUNDS, nonce, secret.root());
        var b64 = Base64.getEncoder();
        KeyFile.writePrivate(file, JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(Map.of("what", "the owner's secret, locked with a passphrase", "derivation", "PBKDF2WithHmacSHA256",
            "rounds", ROUNDS, "salt", b64.encodeToString(salt), "cipher", "AES-256-GCM", "nonce", b64.encodeToString(nonce), "locked", b64.encodeToString(locked))));
    }

    static void check(char[] passphrase) throws IOException {
        if (passphrase.length < SHORTEST) throw new IOException("the passphrase needs " + SHORTEST + " characters or more; four or five words are easy to remember");
    }

    static OwnerSecret read(Path file, char[] passphrase) throws IOException {
        KeyFile.needPrivate(file);
        try {
            var json = JSON.readTree(java.nio.file.Files.readAllBytes(file));
            var b64 = Base64.getDecoder();
            int rounds = json.path("rounds").asInt();
            if (rounds < 1 || rounds > 100_000_000) throw new IOException(file + " does not hold a locked secret");
            return OwnerSecret.of(cipher(Cipher.DECRYPT_MODE, passphrase, b64.decode(json.path("salt").asText()), rounds, b64.decode(json.path("nonce").asText()), b64.decode(json.path("locked").asText())));
        } catch (IllegalArgumentException | com.fasterxml.jackson.core.JacksonException e) {
            throw new IOException(file + " does not hold a locked secret");
        }
    }

    private static byte[] cipher(int mode, char[] passphrase, byte[] salt, int rounds, byte[] nonce, byte[] data) throws IOException {
        var spec = new PBEKeySpec(passphrase, salt, rounds, 256);
        try {
            var key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            var c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
            c.updateAAD(("hermod owner secret " + rounds).getBytes(StandardCharsets.UTF_8));
            var out = c.doFinal(data);
            Arrays.fill(key, (byte) 0);
            return out;
        } catch (AEADBadTagException e) {
            throw new IOException("that is not the passphrase");
        } catch (GeneralSecurityException e) {
            throw new IOException("the secret cannot be read: " + e.getMessage());
        } finally {
            spec.clearPassword();
        }
    }
}
