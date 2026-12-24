package org.wyrdsekai.hermod;

/**
 * Data that belongs to one person, such as somebody's photos. Its name begins with the id of the person it belongs to,
 * {@code "<person id>/photos"}, so whose it is can never be in question. It belongs to that person and not to whoever
 * owns the machines: only they can open it to somebody, with a {@link RecordBody.Grant}.
 *
 * @param personId whose it is
 * @param name     what they call it: small letters, digits and dashes
 */
public record PrivateData(String personId, String name) {

    /** Checks both parts. */
    public PrivateData {
        Protocol.needKeyId(personId, "person");
        Protocol.needName(name, "data");
    }

    /**
     * Read a name.
     *
     * @param text as {@link #toString} writes it
     * @return whose data it is, and which
     * @throws IllegalArgumentException if it is not such a name
     */
    public static PrivateData parse(String text) {
        var p = Protocol.ownerAndName(text, "data");
        return new PrivateData(p[0], p[1]);
    }

    @Override
    public String toString() { return personId + "/" + name; }
}
