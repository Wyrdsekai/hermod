package org.wyrdsekai.hermod;

import java.util.Set;

/**
 * How much: a unit and an amount, {@code "tokens-a-day 200000"}.
 *
 * @param unit   one of the units below
 * @param amount zero or more
 */
public record Limit(String unit, long amount) {

    /** Requests running at the same moment. */
    public static final String AT_ONCE = "at-once";
    /** Tokens in one day of the house. */
    public static final String TOKENS_A_DAY = "tokens-a-day";
    /** How many cards. */
    public static final String CARDS = "cards";
    /** Hours in one day. */
    public static final String HOURS_A_DAY = "hours-a-day";
    /** Bytes kept. */
    public static final String BYTES = "bytes";
    /** How often in one day of the house. Only writing somebody's private data is counted so, where it is written. */
    public static final String TIMES_A_DAY = "times-a-day";

    private static final Set<String> UNITS = Set.of(AT_ONCE, TOKENS_A_DAY, CARDS, HOURS_A_DAY, BYTES, TIMES_A_DAY);

    /** Checks the fields: a limit that cannot be understood must not be taken for none. */
    public Limit {
        if (!UNITS.contains(unit)) throw new IllegalArgumentException("a limit in an unknown unit");
        if (amount < 0) throw new IllegalArgumentException("a limit below zero");
    }

    /**
     * Read a limit.
     *
     * @param text as {@link #toString()} writes it
     * @return the limit
     * @throws IllegalArgumentException if it is not one
     */
    public static Limit parse(String text) {
        var p = text == null ? new String[0] : text.split(" ");
        if (p.length != 2 || !p[1].matches("[0-9]{1,18}")) throw new IllegalArgumentException("not a limit");
        return new Limit(p[0], Long.parseLong(p[1]));
    }

    @Override
    public String toString() { return unit + " " + amount; }
}
