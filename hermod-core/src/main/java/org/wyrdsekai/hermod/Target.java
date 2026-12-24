package org.wyrdsekai.hermod;

/** What a grant is about: some of the things that its owner owns. */
public sealed interface Target {

    /**
     * Whether a thing is among them. Whose it is has been settled before this is asked.
     *
     * @param thing a thing of the same owner
     * @return true if it is
     */
    boolean covers(Thing thing);

    /**
     * Whether something could be among both this and another target of the same owner. If not, somebody who manages the
     * one has nothing to say about the other.
     *
     * @param other the other target
     * @return false only when there can be no such thing
     */
    default boolean meets(Target other) {
        if (this instanceof Everything || other instanceof Everything) return true;
        if (this instanceof Offers a && other instanceof Offers b) {
            return meets(a.kind(), b.kind()) && meets(a.what(), b.what()) && meets(a.machineId(), b.machineId()) && meets(a.offerId(), b.offerId());
        }
        if (this instanceof Data a && other instanceof Data b) return meets(a.name(), b.name());
        return equals(other);
    }

    private static boolean meets(String a, String b) { return a.isEmpty() || b.isEmpty() || a.equals(b); }

    /** Everything the owner owns: their offers, their data, their groups, and for the house, who belongs to it. */
    record Everything() implements Target {
        @Override public boolean covers(Thing t) { return true; }
    }

    /**
     * Offers. What is empty does not matter; what is given must fit. All empty: every offer.
     *
     * @param kind      such as {@code "model"}
     * @param what      such as a model's name, on whichever machine
     * @param machineId one machine
     * @param offerId   one offer
     */
    record Offers(String kind, String what, String machineId, String offerId) implements Target {
        /** Checks the ids. */
        public Offers {
            Protocol.need(kind, "kind");
            Protocol.need(what, "what");
            if (!machineId.isEmpty()) Protocol.needKeyId(machineId, "machine");
            if (!offerId.isEmpty() && !Keys.isRandomId(offerId)) throw new IllegalArgumentException("'offer' is not an id");
        }
        /**
         * Every offer of one kind.
         *
         * @param kind the kind
         * @return the target
         */
        public static Offers ofKind(String kind) { return new Offers(kind, "", "", ""); }
        /**
         * Every offer of one machine.
         *
         * @param machineId the machine
         * @return the target
         */
        public static Offers of(String machineId) { return new Offers("", "", machineId, ""); }
        /**
         * One offer.
         *
         * @param machineId the machine
         * @param offerId   the offer
         * @return the target
         */
        public static Offers one(String machineId, String offerId) { return new Offers("", "", machineId, offerId); }

        @Override public boolean covers(Thing t) {
            return t instanceof Thing.OfferOf o && (kind.isEmpty() || kind.equals(o.offer().kind())) && (what.isEmpty() || what.equals(o.offer().what()))
                && (machineId.isEmpty() || machineId.equals(o.machineId())) && (offerId.isEmpty() || offerId.equals(o.offer().id()));
        }
    }

    /**
     * The owner's private data.
     *
     * @param name which; empty for all of it
     */
    record Data(String name) implements Target {
        /** Checks the name. */
        public Data { if (!name.isEmpty()) Protocol.needName(name, "data"); }
        @Override public boolean covers(Thing t) { return t instanceof Thing.Data d && (name.isEmpty() || name.equals(d.data().name())); }
    }

    /**
     * Who is in one of the owner's groups.
     *
     * @param name which group
     */
    record Members(String name) implements Target {
        /** Checks the name. */
        public Members { Protocol.needName(name, "group"); }
        @Override public boolean covers(Thing t) { return t instanceof Thing.Members m && name.equals(m.name().name()); }
    }

    /** Who belongs to the house. */
    record People() implements Target {
        @Override public boolean covers(Thing t) { return t instanceof Thing.People; }
    }
}
