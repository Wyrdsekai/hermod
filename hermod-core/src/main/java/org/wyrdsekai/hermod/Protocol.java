package org.wyrdsekai.hermod;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/** The numbers both ends must agree on. PROTOCOL.md says the same ones. */
public final class Protocol {

    private Protocol() {}

    /** The protocol version these classes speak. */
    public static final int VERSION = 3;

    /** The longest a record of the house list may last, unless it has no end. */
    public static final Duration LONGEST_RECORD = Duration.ofDays(366);
    /** How long an invitation lasts, at most. */
    public static final Duration LONGEST_INVITATION = Duration.ofMinutes(10);
    /** How late a record may be renewed without a break. */
    public static final Duration LATE_RENEWAL = Duration.ofDays(30);
    /** The most records signed in one person's name that the list keeps; and as many revocations. */
    public static final int MOST_RECORDS_OF_ONE = 2000;
    /** The most records of a person's further keys that the list keeps. */
    public static final int MOST_KEYS_OF_ONE = 200;
    /** The most records that may come along with a request. */
    public static final int MOST_PROOF = 8;
    /** The most bytes a record may have under its signature. */
    public static final int LARGEST_RECORD = 4 * 1024;
    /**
     * The name of the param by which a request asks for the answer piece by piece as well, with any value. A param and
     * not a field of its own, so that what is signed of a request stays as it is laid out.
     */
    public static final String PIECES = "pieces";
    /** How far past its end a record still counts, for clocks that differ. */
    public static final Duration RECORD_SLACK = Duration.ofMinutes(2);
    /** How far in the future a record may be signed, for clocks that differ. */
    public static final Duration RECORD_AHEAD = Duration.ofMinutes(5);

    /** How often a machine announces itself when nothing changes. */
    public static final Duration ANNOUNCE_EVERY = Duration.ofSeconds(30);
    /** How long an announcement counts, on the hearer's clock, from when it arrived. */
    public static final Duration ANNOUNCEMENT_LASTS = Duration.ofSeconds(90);
    /** How old, or how far ahead, an announcement may be when it arrives. */
    public static final Duration ANNOUNCEMENT_SLACK = Duration.ofSeconds(30);

    /** How long running work gets when the house wants an offer back, where no grant says it: for what is somebody's own. */
    public static final Duration USUAL_NOTICE = Duration.ofSeconds(60);
    /** The part of a day's limit that a machine gives while it hears none of the others: one in this many. */
    public static final int PART_WHEN_CUT_OFF = 10;

    /** The longest a request may live. */
    public static final Duration LONGEST_REQUEST = Duration.ofMinutes(2);
    /** The slack on a request, at both ends. */
    public static final Duration REQUEST_SLACK = Duration.ofSeconds(30);

    /** Signatures cover milliseconds, so a moment is never finer than that. */
    static Instant moment(Instant i) {
        if (i == null) throw new IllegalArgumentException("a moment is missing");
        if (i.isBefore(Instant.EPOCH) || i.isAfter(LATEST)) throw new IllegalArgumentException("a moment out of range");
        return i.truncatedTo(ChronoUnit.MILLIS);
    }

    private static final Instant LATEST = Instant.parse("9999-01-01T00:00:00Z");

    /** What somebody was read to be called, where something is given to one person. */
    static void needCalled(String called) {
        need(called, "called");
        if (!NameKey.isName(called)) throw new IllegalArgumentException("'called' is no name");
    }

    static void needKeyId(String id, String name) {
        if (!Keys.isKeyId(id)) throw new IllegalArgumentException("'" + name + "' is not an id");
    }

    static void needName(String name, String what) {
        if (name == null || !name.matches("[a-z0-9-]{1,32}")) throw new IllegalArgumentException("'" + what + "' is not a name");
    }

    static String[] ownerAndName(String text, String what) {
        int slash = text == null ? -1 : text.indexOf('/');
        if (slash < 0) throw new IllegalArgumentException("'" + what + "' does not say whose it is");
        return new String[]{text.substring(0, slash), text.substring(slash + 1)};
    }

    static <T> T need(T value, String name) {
        if (value == null) throw new IllegalArgumentException("'" + name + "' is missing");
        return value;
    }
}
