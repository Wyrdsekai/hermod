package org.wyrdsekai.hermod;

/**
 * The name of a group: whose it is, and what they call it, {@code "<owner id>/friends"}. The owner is the house or a
 * person. A group is nothing but its members; it has no record of its own.
 *
 * @param ownerId whose group it is: the id of the house or of a person
 * @param name    small letters, digits and dashes
 */
public record GroupName(String ownerId, String name) {

    /** The usual groups of a house. They are only names: what they may do is in the grants they are given. */
    public static final String OWNERS = "owners";
    /** Those who may manage the house day by day. */
    public static final String ADMINS = "admins";
    /** Those who live there. */
    public static final String HOUSEHOLD = "household";
    /** Those from outside. */
    public static final String GUESTS = "guests";
    /** Programs, each with its own key. */
    public static final String PROGRAMS = "programs";

    /** Checks both parts. */
    public GroupName {
        Protocol.needKeyId(ownerId, "group");
        Protocol.needName(name, "group");
    }

    /**
     * Read a name.
     *
     * @param text as {@link #toString} writes it
     * @return the name
     * @throws IllegalArgumentException if it is not one
     */
    public static GroupName parse(String text) {
        var p = Protocol.ownerAndName(text, "group");
        return new GroupName(p[0], p[1]);
    }

    @Override
    public String toString() { return ownerId + "/" + name; }
}
