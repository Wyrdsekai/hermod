package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.wyrdsekai.hermod.Keys;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/**
 * Where a phone that scanned a QR code and whoever showed it find each other. The code in the picture never comes here:
 * only its fingerprint, under which the phone leaves its public key with a seal that the code alone can make. So nobody
 * answers who has not seen the picture, and no other key gets into the answer on its way.
 */
final class Pairings {

    static final Duration LASTS = Duration.ofMinutes(10);
    private static final int MOST = 50;
    private static final int MOST_OF_ONE = 5;
    private static final int MOST_ANSWERS = 5;

    /**
     * One QR code.
     *
     * @param personId who showed it: whose phone it is to be, or who invites somebody
     * @param kind     {@code phone} for a further key of that person, {@code person} for somebody new, {@code confirm} for
     *                 somebody who is in the house and shows that their first key is theirs by a picture, {@code type} for
     *                 the same by a code that they type at a machine of the house
     * @param name     what the phone or the new person is called, or whom the house wants to confirm
     * @param answers  one for a pairing. Of a code to confirm by the last few, because whoever keeps them cannot tell which is
     *                 right: only whoever showed the code can, and rubbish must not take the place of the right one
     * @param over     once it is closed: of a code to confirm by, the id of the key whose answer was looked at, wherever that was given; empty
     *                 while none was. It is kept until the ten minutes are gone, so that whoever comes second is told
     */
    record Slot(String personId, String kind, String name, Instant until, List<Answer> answers, String over) {
        /** What a phone left that is to be paired: the only one. */
        Answer answer() { return answers.isEmpty() ? null : answers.get(0); }
    }

    /** In the place of a key: two different ones had answered rightly, and so nothing was signed. */
    static final String TWO = "two";

    private static boolean confirms(String kind) { return kind.equals("confirm") || kind.equals("type"); }

    /** Another has answered this code first. */
    static final class Taken extends IllegalArgumentException {
        Taken() { super("another phone has used this QR code already"); }
    }

    /**
     * What a phone left.
     *
     * @param made to be confirmed: how it came by its key, {@link #HERE} or {@link #WORDS}; for a pairing nothing
     */
    record Answer(byte[] key, String name, byte[] seal, byte[] proof, String made) {}

    /** The phone made its key itself, and it has been nowhere else. */
    static final String HERE = "here";
    /** It came back by 24 words, which somebody else may have made or seen. */
    static final String WORDS = "words";

    private static boolean saysHow(Answer a) { return a.made().equals(HERE) || a.made().equals(WORDS); }

    private final Clock clock;
    private final Map<String, Slot> open = new HashMap<>();

    Pairings(Clock clock) { this.clock = clock; }

    synchronized void open(String id, String personId, String kind, String name) {
        if (!id.matches("[0-9a-f]{64}") || !kind.matches("phone|person|confirm|type")) throw new IllegalArgumentException("that is no pairing");
        open.values().removeIf(s -> !clock.instant().isBefore(s.until()));
        // A machine is told once more of a code to confirm by where whoever showed it did not hear that it was told.
        var there = open.get(id);
        if (there != null && confirms(kind) && there.kind().equals(kind) && there.personId().equals(personId)) return;
        if (open.values().stream().filter(s -> s.over().isEmpty()).count() >= MOST || open.values().stream().filter(s -> s.over().isEmpty() && s.personId().equals(personId)).count() >= MOST_OF_ONE
            || open.values().stream().filter(s -> s.personId().equals(personId)).count() >= 10 * MOST_OF_ONE) throw new IllegalArgumentException("too many are being paired just now");
        if (there != null) throw new IllegalArgumentException("that is being paired already");
        open.put(id, new Slot(personId, kind, name, clock.instant().plus(LASTS), List.of(), ""));
    }

    /**
     * It is done with: signed for, or not wanted any more. Its place is free for the next, and the code is good no more.
     *
     * @param by of a code to confirm by: the id of the key whose answer was right, or {@link #TWO}
     */
    synchronized void close(String id, String personId, String by) {
        var s = open.get(id);
        if (s == null || !s.personId().equals(personId)) return;
        if (confirms(s.kind()) || s.answer() != null) open.put(id, new Slot(s.personId(), s.kind(), s.name(), s.until(), s.answers(), by.isEmpty() ? "-" : by));
        else open.remove(id);
    }

    synchronized Slot slot(String id) {
        var s = open.get(id);
        return s == null || !clock.instant().isBefore(s.until()) ? null : s;
    }

    /** @param shownBy who had the picture shown, against whom the line counts */
    private record Scanned(String personId, String name, String picture, String shownBy, Instant until) {}

    /** So long a phone that scanned a picture may ask whom the house has confirmed by the name in it. */
    private static final Duration MAY_ASK = Duration.ofDays(7);
    /** So many phones are kept for one picture, and so many for all pictures of one person: nobody's push out another's. */
    private static final int OF_ONE_PICTURE = 10, OF_ONE_PERSON = 20;
    private final java.util.List<Scanned> scanned = new java.util.ArrayList<>();

    /** A phone sends an answer to a picture for confirming, whether it is the first or not. That is written down only for whoever holds the key: they signed for this very picture. */
    synchronized void scanned(String id, Answer a, String houseId) {
        var s = slot(id);
        if (s == null || !s.kind().equals("confirm") || !saysHow(a) || !Keys.isKey(a.key()) || !Keys.verify(a.key(), toConfirm(houseId, Keys.idOf(a.key()), id, a.made()), a.proof())) return;
        var who = Keys.idOf(a.key());
        scanned.removeIf(x -> !clock.instant().isBefore(x.until()) || x.personId().equals(who) && x.picture().equals(id));
        if (scanned.stream().filter(x -> x.picture().equals(id)).count() >= OF_ONE_PICTURE) return;
        var theirs = scanned.stream().filter(x -> x.shownBy().equals(s.personId())).toList();
        if (theirs.size() >= OF_ONE_PERSON) scanned.remove(theirs.getFirst());
        scanned.add(new Scanned(who, s.name(), id, s.personId(), clock.instant().plus(MAY_ASK)));
    }

    /**
     * Whether the phone with this person's first key scanned a picture for confirming that asked for this name. The picture is
     * over as soon as the computer has looked at an answer, and before the passphrase is typed, so this lasts longer than that.
     */
    synchronized boolean hasScanned(String personId, String name) { return scanned.stream().anyMatch(x -> x.personId().equals(personId) && x.name().equals(name) && clock.instant().isBefore(x.until())); }

    /** A phone answers, once; or whoever saw a code to confirm by, until one of them was the right one. */
    synchronized void answer(String id, Answer a) {
        var s = slot(id);
        if (s == null) throw new IllegalArgumentException("this QR code is good no more; show a new one");
        boolean confirms = confirms(s.kind());
        if (!confirms && s.answer() != null) throw new Taken();
        if (!Keys.isKey(a.key()) || a.seal().length != 32 || a.proof().length != 64) throw new IllegalArgumentException("that is no answer");
        if (confirms) { // whose key it is says the list of whoever showed the code, and nobody's word here
            if (!a.name().isEmpty()) throw new IllegalArgumentException("that is no answer");
            if (!saysHow(a)) throw new IllegalArgumentException("it is not understood how this phone came by its key");
            // Kept also when the code is over: whoever showed it looks once more before they sign.
            var all = new java.util.ArrayList<>(s.answers());
            all.add(a);
            open.put(id, new Slot(s.personId(), s.kind(), s.name(), s.until(), List.copyOf(all.subList(Math.max(0, all.size() - MOST_ANSWERS), all.size())), s.over()));
            if (!s.over().isEmpty()) throw new Taken();
            return;
        }
        if (a.name().isBlank() || a.name().length() > 64 || a.name().chars().anyMatch(Character::isISOControl)) throw new IllegalArgumentException("that is no answer");
        open.put(id, new Slot(s.personId(), s.kind(), s.name(), clock.instant().plus(LASTS), List.of(a), "")); // whoever showed it has as long again to see it
    }

    // ── what both ends work out from the code ──

    /** What is in the picture: 16 random bytes. */
    /**
     * What an authority is known by in a link: its SHA-256 in the letters of a link, 43 of them. With it a phone that
     * knows nothing of the house yet knows which certificate to believe, from the screen of whoever showed the code.
     */
    static String print(byte[] authority) {
        try {
            return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(java.security.MessageDigest.getInstance("SHA-256").digest(authority));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static String newCode() {
        var b = new byte[16];
        new SecureRandom().nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    /** Of which letters a typed code is: none that could be read as another, as 0 and O, 1 and I, 2 and Z, 5 and S, 8 and B are. */
    private static final String TYPED = "34679ACDEFGHJKMNPQRTVWXY";
    private static final int TYPED_LETTERS = 30;

    /**
     * A code to confirm by in a form for typing, for somebody whose key is in an account on a computer: the same 16 bytes, and
     * one more that shows that all are typed rightly, in six groups of five.
     */
    static String typed(String code) {
        var b = Base64.getUrlDecoder().decode(code);
        var n = new java.math.BigInteger(1, java.util.Arrays.copyOf(b, 17)).add(java.math.BigInteger.valueOf(check(b)));
        var out = new StringBuilder();
        for (int i = 0; i < TYPED_LETTERS; i++) {
            var d = n.divideAndRemainder(java.math.BigInteger.valueOf(TYPED.length()));
            out.insert(0, TYPED.charAt(d[1].intValue()));
            n = d[0];
        }
        return out.toString().replaceAll("(.{5})(?=.)", "$1-");
    }

    /** The code that was typed so, in capitals or not, and with spaces, dashes or nothing between the groups. */
    static String fromTyped(String typed) {
        var letters = typed.toUpperCase(java.util.Locale.ROOT).replaceAll("[\\s-]", "");
        if (letters.length() != TYPED_LETTERS || letters.chars().anyMatch(c -> TYPED.indexOf(c) < 0)) throw new IllegalArgumentException("that is not the code: it is six groups of five letters and digits, and none of them is a 0, 1, 2, 5, 8, B, I, L, O, S, U or Z. Type it again");
        var n = java.math.BigInteger.ZERO;
        for (char c : letters.toCharArray()) n = n.multiply(java.math.BigInteger.valueOf(TYPED.length())).add(java.math.BigInteger.valueOf(TYPED.indexOf(c)));
        var b = new byte[17];
        if (n.bitLength() <= 17 * 8) for (int i = 16; i >= 0; i--) { b[i] = n.byteValue(); n = n.shiftRight(8); }
        var code = java.util.Arrays.copyOf(b, 16);
        if (n.signum() != 0 || check(code) != (b[16] & 0xff)) throw new IllegalArgumentException("something in that code is typed wrongly. Look at it again, and type it again");
        return Base64.getUrlEncoder().withoutPadding().encodeToString(code);
    }

    private static int check(byte[] code) {
        try { return MessageDigest.getInstance("SHA-256").digest(code)[0] & 0xff; } catch (GeneralSecurityException e) { throw new IllegalStateException("every Java has this", e); }
    }

    static String idOf(String code) { return idOf("hermod pairing ", code); }

    /** Under what the machine with the page knows a code by which somebody is confirmed, and no other machine. Another than a pairing's: no code can be both. */
    static String idToConfirm(String code) { return idOf("hermod confirming ", code); }

    /**
     * Under what every machine of the house knows the same code where it is typed. Not the one above: at the page anybody can
     * leave an answer without saying who they are, and so only the machine with the page is told what is waited for there.
     */
    static String idToType(String code) { return idOf("hermod typing ", code); }

    private static String idOf(String what, String code) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest((what + code).getBytes(StandardCharsets.UTF_8))); }
        catch (GeneralSecurityException e) { throw new IllegalStateException("every Java has this", e); }
    }

    static boolean isSealed(String code, Answer a) {
        try {
            var m = Mac.getInstance("HmacSHA256");
            m.init(new SecretKeySpec(code.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            m.update(a.key());
            m.update((byte) 0);
            return MessageDigest.isEqual(m.doFinal(a.name().getBytes(StandardCharsets.UTF_8)), a.seal());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("every Java has this", e);
        }
    }

    /**
     * What a phone seals with the code and signs with its key to be confirmed: which house, who it is, for which code, and how it came by its key. So
     * it is good for this one code and for nothing else that a phone ever signs.
     */
    static byte[] toConfirm(String houseId, String personId, String id, String made) {
        var out = new java.io.ByteArrayOutputStream();
        for (var s : new String[] {"hermod/3", "confirm", houseId, personId, id, made}) {
            var b = s.getBytes(StandardCharsets.UTF_8);
            out.writeBytes(java.nio.ByteBuffer.allocate(4).putInt(b.length).array());
            out.writeBytes(b);
        }
        return out.toByteArray();
    }

    /**
     * Whether somebody who saw this code answered with a key that they hold, as the person whose first key that is.
     *
     * @param id under what it was answered, so that an answer of the one way is none of the other
     */
    static boolean isConfirmed(String code, String id, String houseId, Answer a) {
        if (!Keys.isKey(a.key()) || !saysHow(a)) return false;
        var said = toConfirm(houseId, Keys.idOf(a.key()), id, a.made());
        return MessageDigest.isEqual(hmac(code, said), a.seal()) && Keys.verify(a.key(), said, a.proof());
    }

    /** What a computer answers with the key that it holds: the same as an app. */
    static Answer toBeConfirmed(String code, String houseId, org.wyrdsekai.hermod.SigningKey key, String made) {
        var said = toConfirm(houseId, key.id(), idToType(code), made);
        return new Answer(key.publicKey(), "", hmac(code, said), key.sign(said), made);
    }

    private static byte[] hmac(String code, byte[] said) {
        try {
            var m = Mac.getInstance("HmacSHA256");
            m.init(new SecretKeySpec(code.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return m.doFinal(said);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("every Java has this", e);
        }
    }

    /**
     * What is in a picture that only the app reads: {@code hermod:<kind>:<address>/<house>#<code>.<print>}. No browser opens it.
     * With the id of the house in it the app need not take from the machine with the page which house it is.
     */
    static String forTheApp(String kind, String url, String houseId, String code, String print) { return "hermod:" + kind + ":" + url.substring("https://".length()) + "/" + houseId + "#" + code + (print.isEmpty() ? "" : "." + print); }

    /** What whoever opened it is told: the one answer of a pairing, or all that are kept for a code to confirm by. */
    static void write(ObjectNode o, Slot s) {
        o.put("answered", !s.answers().isEmpty());
        if (confirms(s.kind())) { var all = o.putArray("answers"); s.answers().forEach(a -> write(all.addObject(), a)); }
        else if (s.answer() != null) write(o, s.answer());
    }

    private static void write(ObjectNode o, Answer a) {
        var b64 = Base64.getEncoder();
        o.put("key", b64.encodeToString(a.key())).put("name", a.name()).put("seal", b64.encodeToString(a.seal())).put("proof", b64.encodeToString(a.proof()));
        if (!a.made().isEmpty()) o.put("made", a.made());
    }

    static Answer read(com.fasterxml.jackson.databind.JsonNode o) {
        var b64 = Base64.getDecoder();
        return new Answer(b64.decode(o.path("key").asText()), o.path("name").asText(), b64.decode(o.path("seal").asText()), b64.decode(o.path("proof").asText("")), o.path("made").asText(""));
    }
}
