package org.wyrdsekai.hermod.nats;

import org.wyrdsekai.hermod.HouseRecord;

import java.io.IOException;
import java.util.List;

/** What two copies of the house list say to each other, and the subjects it travels on. */
public final class ListWire {

    private ListWire() {}

    /** How much of a record's mark is said, in hex digits: enough that no two records of a house have the same. */
    static final int MARK = 24;

    /**
     * One side of an exchange.
     *
     * @param have the beginnings of the marks of all the records the sender has
     * @param give records that the other lacks
     * @param more whether there are more of those, which did not fit
     */
    public record Say(List<String> have, List<HouseRecord> give, boolean more) {
        /** Copies the lists. */
        public Say {
            have = List.copyOf(have);
            give = List.copyOf(give);
        }
    }

    /**
     * Where a machine compares its list with another's.
     *
     * @param houseId   the house
     * @param machineId the machine
     * @return the subject
     */
    public static String listSubject(String houseId, String machineId) { return "hermod3." + houseId + ".list." + machineId; }

    /**
     * Where a machine tells the others what is new.
     *
     * @param houseId   the house
     * @param machineId the machine, or {@code "*"} to hear all of them
     * @return the subject
     */
    public static String newsSubject(String houseId, String machineId) { return "hermod3." + houseId + ".news." + machineId; }

    /**
     * Write one side of an exchange.
     *
     * @param s what is said
     * @return JSON
     * @throws IOException if it cannot be written
     */
    public static byte[] encode(Say s) throws IOException { return Json.MAPPER.writeValueAsBytes(s); }

    /**
     * Read one side of an exchange. Nothing in it is believed: the list checks each record.
     *
     * @param json what arrived
     * @return what was said
     * @throws IOException if it is not that
     */
    public static Say decode(byte[] json) throws IOException {
        try {
            var s = Json.MAPPER.readValue(json, Say.class);
            if (s == null) throw new IOException("not an exchange");
            return s;
        } catch (NullPointerException e) {
            throw new IOException("not an exchange");
        }
    }
}
