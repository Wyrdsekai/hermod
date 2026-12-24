package org.wyrdsekai.hermod;

/** Something that somebody owns, and that a grant can be about. Only its owner, or whom they let manage it, can give it. */
public sealed interface Thing {

    /**
     * Whose it is.
     *
     * @return the id of the house or of a person
     */
    String ownerId();

    /**
     * An offer of a machine. It belongs to whoever the machine belongs to.
     *
     * @param ownerId   whose machine it is
     * @param machineId the machine
     * @param offer     the offer
     */
    record OfferOf(String ownerId, String machineId, Offer offer) implements Thing {}

    /**
     * Somebody's private data.
     *
     * @param data whose and which
     */
    record Data(PrivateData data) implements Thing {
        @Override public String ownerId() { return data.personId(); }
    }

    /**
     * Who is in a group.
     *
     * @param name the group
     */
    record Members(GroupName name) implements Thing {
        @Override public String ownerId() { return name.ownerId(); }
    }

    /**
     * Who belongs to the house.
     *
     * @param ownerId the house
     */
    record People(String ownerId) implements Thing {}
}
