package org.wyrdsekai.hermod.nats;

import com.fasterxml.jackson.core.type.TypeReference;
import org.wyrdsekai.hermod.HouseRecord;

import java.io.IOException;
import java.util.List;

/** Records of the house list as JSON, for the wire and for a file. Reading one proves nothing: the list checks it. */
public final class RecordWire {

    private RecordWire() {}

    /**
     * Write records.
     *
     * @param records the records
     * @return JSON
     * @throws IOException if they cannot be written
     */
    public static byte[] encode(List<HouseRecord> records) throws IOException { return Json.MAPPER.writeValueAsBytes(records); }

    /**
     * Read records.
     *
     * @param json what {@link #encode} wrote
     * @return the records, in the same order
     * @throws IOException if it is not a list of records
     */
    public static List<HouseRecord> decode(byte[] json) throws IOException {
        List<HouseRecord> records = Json.MAPPER.readValue(json, new TypeReference<>() {});
        if (records == null || records.contains(null)) throw new IOException("not a list of records");
        return records;
    }
}
