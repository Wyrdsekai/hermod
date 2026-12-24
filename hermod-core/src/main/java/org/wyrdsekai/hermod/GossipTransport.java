package org.wyrdsekai.hermod;

import java.util.function.Consumer;

/**
 * How announcements travel. Hermod binds no wire protocol: {@code hermod-nats} is the reference one, and tests use a
 * loop in memory. A transport is not trusted: whoever hears an announcement checks it.
 */
public interface GossipTransport {
    /**
     * Send this machine's announcement to every machine.
     *
     * @param announcement signed by this machine
     */
    void publish(Announcement announcement);

    /**
     * Listen for announcements.
     *
     * @param onAnnouncement called for each one that arrives, good or not
     */
    void subscribe(Consumer<Announcement> onAnnouncement);

    /**
     * Tell the machines that lend what was lent here under limits. A transport that does not carry this leaves each machine
     * to count for itself.
     *
     * @param used signed by this machine
     */
    default void tell(Used used) {}

    /**
     * Listen for what the others tell.
     *
     * @param onUsed called for each one that arrives, good or not
     */
    default void hear(Consumer<Used> onUsed) {}
}
