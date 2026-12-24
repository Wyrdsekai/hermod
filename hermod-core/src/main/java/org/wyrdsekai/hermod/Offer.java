package org.wyrdsekai.hermod;

import java.util.List;

/**
 * One thing a machine lends.
 *
 * @param id        a random 128-bit id, kept by the machine so that a grant can name it
 * @param kind      {@code "model"}, {@code "service"}, {@code "card"}, {@code "storage"}, or a kind of your own
 * @param what      what it is, such as a model's name
 * @param size      its size in bytes, or 0 when that means nothing
 * @param state     what can be said about it now
 * @param residency private data that lives there and may not leave, each named as {@link PrivateData} does. A request
 *                  that needs it travels to it.
 */
public record Offer(String id, String kind, String what, long size, OfferState state, List<String> residency) {

    /** A model that answers requests. */
    public static final String MODEL = "model";
    /** Some other program that answers requests. */
    public static final String SERVICE = "service";
    /** A graphics card. */
    public static final String CARD = "card";
    /** Space to keep things. */
    public static final String STORAGE = "storage";

    /** Checks the fields. */
    public Offer {
        if (!Keys.isRandomId(id)) throw new IllegalArgumentException("an offer needs a 128-bit id");
        Protocol.need(kind, "kind");
        Protocol.need(what, "what");
        Protocol.need(state, "state");
        if (size < 0) throw new IllegalArgumentException("a size below zero");
        residency = List.copyOf(residency);
        residency.forEach(PrivateData::parse);
    }

    /**
     * A free offer with no size and no private data.
     *
     * @param kind its kind
     * @param what what it is
     * @return the offer, with a new id
     */
    public static Offer of(String kind, String what) {
        return new Offer(Keys.randomId(), kind, what, 0, OfferState.FREE, List.of());
    }

    /**
     * The same offer in another state.
     *
     * @param s the state
     * @return the offer
     */
    public Offer in(OfferState s) { return new Offer(id, kind, what, size, s, residency); }

    /**
     * The same offer, with private data living there.
     *
     * @param data whose and which
     * @return the offer
     */
    public Offer holding(PrivateData... data) {
        return new Offer(id, kind, what, size, state, java.util.Arrays.stream(data).map(PrivateData::toString).toList());
    }
}
