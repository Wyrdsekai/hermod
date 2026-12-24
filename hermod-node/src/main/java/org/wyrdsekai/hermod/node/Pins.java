package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.ObjectMapper;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

/**
 * The short PIN that shows that a person is at the keyboard, and not a program that runs under their name. It is asked
 * for with each change and never remembered: whatever a person has just unlocked, their programs could use too.
 */
final class Pins {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int ROUNDS = 200_000;
    static final int SHORTEST = 4;
    private static final int TRIES = 5;
    private static final Duration SHUT = Duration.ofMinutes(15);

    private record Tries(int wrong, Instant last) {}

    private final Path dir;
    private final Clock clock;
    private final Map<String, Tries> wrong = new HashMap<>();

    Pins(Path dir, Clock clock) {
        this.dir = dir;
        this.clock = clock;
    }

    private Path file(String user) { return dir.resolve(user + "-pin.json"); }

    boolean has(String user) { return Files.exists(file(user)); }

    synchronized void set(String user, String pin) throws IOException {
        if (pin == null || pin.length() < SHORTEST) throw new IllegalArgumentException("the PIN needs " + SHORTEST + " digits or more");
        var salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        Files.deleteIfExists(file(user));
        KeyFile.writePrivate(file(user), JSON.writeValueAsBytes(Map.of("salt", Base64.getEncoder().encodeToString(salt), "hash", Base64.getEncoder().encodeToString(hash(pin, salt)))));
    }

    /** What is kept of a PIN, for another machine of the same person. Given only to whoever has just typed the passphrase of the house: a short PIN is soon guessed from it. */
    byte[] kept(String user) throws IOException { return Files.readAllBytes(file(user)); }

    void keep(String user, byte[] kept) throws IOException {
        Files.deleteIfExists(file(user));
        KeyFile.writePrivate(file(user), kept);
    }

    /** Whether it is the PIN of that user. After five wrong ones there is a quarter of an hour to wait. */
    synchronized void need(String user, String pin) throws IOException {
        if (!has(user)) throw new IllegalArgumentException("you have no PIN yet: hermod pin");
        counted(user, () -> isPin(user, pin), "that is not your PIN");
    }

    /** Only for whoever counts the tries: see {@link #counted}. */
    boolean isPin(String user, String pin) throws IOException {
        if (pin == null || !has(user)) return false;
        var json = JSON.readTree(Files.readAllBytes(file(user)));
        var b64 = Base64.getDecoder();
        return MessageDigest.isEqual(hash(pin, b64.decode(json.path("salt").asText())), b64.decode(json.path("hash").asText()));
    }

    interface Check { boolean right() throws IOException; }

    /** The same patience for anything that can be guessed. */
    synchronized void counted(String user, Check check, String wrongly) throws IOException {
        var now = clock.instant();
        var t = wrong.getOrDefault(user, new Tries(0, Instant.EPOCH));
        if (t.wrong() >= TRIES) {
            var until = t.last().plus(SHUT);
            if (now.isBefore(until)) throw new IllegalArgumentException("too many wrong ones; try again in " + Hand.span(Duration.between(now, until).plusMinutes(1)));
            t = new Tries(0, Instant.EPOCH);
        }
        wrong.put(user, new Tries(t.wrong() + 1, now)); // counted before it is looked at, so that asking twice at once gains nothing
        if (!check.right()) throw new IllegalArgumentException(wrongly);
        wrong.remove(user);
    }

    private static byte[] hash(String pin, byte[] salt) {
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(new PBEKeySpec(pin.toCharArray(), salt, ROUNDS, 256)).getEncoded();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("every Java has this", e);
        }
    }
}
