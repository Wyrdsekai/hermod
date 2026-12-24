package org.wyrdsekai.hermod.nats;

import io.nats.client.Connection;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.wyrdsekai.hermod.Announcement;
import org.wyrdsekai.hermod.GossipTransport;
import org.wyrdsekai.hermod.Used;

import java.io.IOException;
import java.util.function.Consumer;

/**
 * Announcements over NATS. Each machine has a subject of its own to speak on, so that the message server can be told
 * to let it speak only as itself. Whoever hears one checks it all the same.
 */
public final class NatsGossip implements GossipTransport {

    private static final Logger log = LoggerFactory.getLogger(NatsGossip.class);

    private final Connection nats;
    private final String houseId;

    /**
     * Announcements over a NATS connection.
     *
     * @param nats    an open connection
     * @param houseId the house
     */
    public NatsGossip(Connection nats, String houseId) {
        this.nats = nats;
        this.houseId = houseId;
    }

    /**
     * Where a machine speaks.
     *
     * @param houseId   the house
     * @param machineId the machine, or {@code "*"} to hear all of them
     * @return the subject
     */
    public static String subject(String houseId, String machineId) { return "hermod3." + houseId + ".announce." + machineId; }

    @Override
    public void publish(Announcement a) {
        try {
            nats.publish(subject(houseId, a.machineId()), encode(a));
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    @Override
    public void subscribe(Consumer<Announcement> onAnnouncement) {
        nats.createDispatcher(msg -> {
            try {
                onAnnouncement.accept(decode(msg.getData()));
            } catch (IOException | IllegalArgumentException e) {
                log.debug("hermod: something that is not an announcement was dropped");
            }
        }).subscribe(subject(houseId, "*"));
    }

    /**
     * Where a machine tells what it lent under limits. Only machines that lend may listen there.
     *
     * @param houseId   the house
     * @param machineId the machine, or {@code "*"} to hear all of them
     * @return the subject
     */
    public static String usedSubject(String houseId, String machineId) { return "hermod3." + houseId + ".used." + machineId; }

    @Override
    public void tell(Used used) {
        try {
            nats.publish(usedSubject(houseId, used.machineId()), Json.MAPPER.writeValueAsBytes(used));
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    @Override
    public void hear(Consumer<Used> onUsed) {
        nats.createDispatcher(msg -> {
            try {
                onUsed.accept(decodeUsed(msg.getData()));
            } catch (IOException | IllegalArgumentException e) {
                log.debug("hermod: something that is not a sum was dropped");
            }
        }).subscribe(usedSubject(houseId, "*"));
    }

    static Used decodeUsed(byte[] b) throws IOException {
        var u = Json.MAPPER.readValue(b, Used.class);
        if (u == null) throw new IOException("not a sum");
        return u;
    }

    static byte[] encode(Announcement a) throws IOException { return Json.MAPPER.writeValueAsBytes(a); }

    static Announcement decode(byte[] b) throws IOException {
        var a = Json.MAPPER.readValue(b, Announcement.class);
        if (a == null) throw new IOException("not an announcement");
        return a;
    }
}
