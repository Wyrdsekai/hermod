package org.wyrdsekai.hermod.node;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Whether the house is using a card, told from what runs on it: fast to busy, slow to free. Only kinds and sizes come in
 * here, never a program's name.
 */
final class Noticing {

    /** What one process does on the card: it computes, or it draws. One that does both counts as drawing. */
    enum Kind { COMPUTES, DRAWS }

    /**
     * A process on a card.
     *
     * @param megabytes what it holds of the card's memory
     * @param known     whether it is a model server that may stay: loaded and idle, it leaves the card free
     */
    record Running(Kind kind, long megabytes, boolean known) {}

    private static final int USE = 10;
    private static final long MORE = 500;
    private static final Duration BEFORE_BUSY = Duration.ofSeconds(10);
    private static final Duration BEFORE_FREE = Duration.ofSeconds(60);

    private final long idleMegabytes;
    private Instant since;
    private Instant lastSign;
    private boolean busy = true; // until it has been seen to be quiet

    /** @param idleMegabytes what the drawing processes hold when nobody uses the machine, such as its desktop */
    Noticing(long idleMegabytes) { this.idleMegabytes = idleMegabytes; }

    /**
     * Take a look in.
     *
     * @param running what runs on the card
     * @param use     how hard the card works, in percent
     * @param now     when it was looked at
     * @return whether the house is using it
     */
    boolean busy(List<Running> running, int use, Instant now) {
        boolean stranger = running.stream().anyMatch(r -> r.kind() == Kind.COMPUTES && !r.known());
        long drawn = running.stream().filter(r -> r.kind() == Kind.DRAWS).mapToLong(Running::megabytes).sum();
        boolean sign = use > USE || drawn > idleMegabytes + MORE;
        if (stranger) { // somebody's own work, and it may need the whole card
            lastSign = now;
            busy = true;
        } else if (sign) { // a moment of it may be a window that opened
            if (since == null) since = now;
            lastSign = now;
            if (!now.isBefore(since.plus(BEFORE_BUSY))) busy = true;
        } else {
            since = null;
            if (lastSign == null) lastSign = now;
            if (!now.isBefore(lastSign.plus(BEFORE_FREE))) busy = false;
        }
        return busy;
    }

    /** The card could not be looked at, so nobody can say that it is free. */
    boolean unseen(Instant now) {
        lastSign = now;
        return busy = true;
    }
}
