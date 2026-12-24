package org.wyrdsekai.hermod;

import java.util.Locale;

/**
 * What can be said about an offer. Nobody is told why an offer is busy, and nothing here says who is at a machine or
 * what they are doing.
 */
public enum OfferState {
    /** It can be lent now. */
    FREE,
    /** Somebody has it, under a grant. */
    LENT,
    /** The house is using it. */
    BUSY,
    /** It is being taken back, because the house wants it. */
    COMING_BACK,
    /** Nothing was heard from its machine for ninety seconds, or the machine said goodbye. Said by whoever is looking. */
    AWAY,
    /** Away, and known to be wakeable. Said by whoever is looking, as away is: a machine announces neither of its own offers. */
    ASLEEP;

    /**
     * The state as it is written on the wire and shown to people.
     *
     * @return such as {@code "coming back"}
     */
    public String word() { return name().toLowerCase(Locale.ROOT).replace('_', ' '); }

    /**
     * Read a state.
     *
     * @param word as {@link #word()} writes it
     * @return the state
     * @throws IllegalArgumentException if there is no such state
     */
    public static OfferState of(String word) {
        for (var s : values()) if (s.word().equals(word)) return s;
        throw new IllegalArgumentException("no such state of an offer");
    }

    /** Whether a machine can say this about its own offer. */
    boolean canBeAnnounced() { return this != AWAY && this != ASLEEP; }

    /** Whether it is worth sending a request there. */
    boolean takesRequests() { return this == FREE || this == LENT; }
}
