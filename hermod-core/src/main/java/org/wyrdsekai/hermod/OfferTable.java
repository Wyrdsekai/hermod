package org.wyrdsekai.hermod;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * What one machine has heard about everybody's offers: one entry for each machine and offer. It believes an
 * announcement only when the house list knows the machine and its signature is good, and it asks the list again every
 * time it is read, so a machine that was revoked disappears at once.
 */
public final class OfferTable {

    /**
     * An offer and the machine that makes it.
     *
     * @param machineId the machine
     * @param ownerId   whose machine it is, and so whose offer
     * @param networks  the networks it is on
     * @param offer     the offer, as last announced
     * @param heardAt   when, on the hearer's clock
     */
    public record Listed(String machineId, String ownerId, List<String> networks, Offer offer, Instant heardAt) {
        /**
         * The offer as something that a grant can be about.
         *
         * @return the offer, with its owner and machine
         */
        public Thing.OfferOf thing() { return new Thing.OfferOf(ownerId, machineId, offer); }
    }

    /**
     * What became of an announcement.
     *
     * @param believed whether it was taken in
     * @param reason   why not
     */
    public record Heard(boolean believed, String reason) {}

    private record Last(Announcement said, Instant heardAt) {}

    private final HouseList list;
    /** Outlives the entry, so that an old announcement cannot come back after its machine said goodbye. */
    private final Map<String, Instant> lastSigned = new HashMap<>();
    private final Map<String, Last> byMachine = new HashMap<>();
    private final Map<String, Instant> lastHeard = new HashMap<>();

    /**
     * An empty table.
     *
     * @param list the house list, which says whose announcements count
     */
    public OfferTable(HouseList list) { this.list = list; }

    /**
     * Take in an announcement.
     *
     * @param a   what was heard
     * @param now the current time on this machine's clock
     * @return whether it was believed, and why not
     */
    public synchronized Heard hear(Announcement a, Instant now) {
        if (a.version() != Protocol.VERSION) return new Heard(false, "it is of another protocol version");
        if (!a.houseId().equals(list.houseId())) return new Heard(false, "it is of another house");
        var machine = list.machine(a.machineId(), now);
        if (!machine.good()) return new Heard(false, "the machine does not count: " + machine.problem());
        if (!Keys.verify(machine.body().key(), a.signedBytes(), a.signature())) return new Heard(false, "its signature is not good");
        if (Duration.between(a.signedAt(), now).abs().compareTo(Protocol.ANNOUNCEMENT_SLACK) > 0) {
            return new Heard(false, "it was not signed just now");
        }
        if (!a.signedAt().isAfter(lastSigned.getOrDefault(a.machineId(), Instant.EPOCH))) return new Heard(false, "a newer one was heard already");
        lastSigned.put(a.machineId(), a.signedAt());
        lastHeard.put(a.machineId(), now);
        if (a.leaving()) byMachine.remove(a.machineId());
        else byMachine.put(a.machineId(), new Last(a, now));
        return new Heard(true, "");
    }

    /**
     * The offers that can be seen now, those of one machine together, by machine id.
     *
     * @param now the current time
     * @return every offer of a machine that was heard in the last ninety seconds, that shares, and that may make that
     *         kind of offer
     */
    public synchronized List<Listed> snapshot(Instant now) {
        byMachine.values().removeIf(l -> !now.isBefore(l.heardAt().plus(Protocol.ANNOUNCEMENT_LASTS)));
        var all = new ArrayList<Listed>();
        byMachine.forEach((id, last) -> {
            var machine = list.machine(id, now);
            if (!machine.good() || !machine.body().shares()) return;
            for (var o : last.said().offers()) {
                if (machine.body().offers().contains(o.kind())) all.add(new Listed(id, machine.body().ownerId(), last.said().networks(), believed(o, machine.body().ownerId(), now), last.heardAt()));
            }
        });
        all.sort(Comparator.comparing(Listed::machineId));
        return List.copyOf(all);
    }

    /**
     * A machine that somebody brought may say that other people's data lives on it, and would then be sent what they ask
     * about it. It is believed only of data that its owner may read.
     */
    private Offer believed(Offer o, String ownerId, Instant now) {
        if (ownerId.equals(list.houseId())) return o;
        var residency = o.residency().stream().filter(d -> list.may(ownerId, new Thing.Data(PrivateData.parse(d)), RecordBody.Grant.READ, now)).toList();
        return new Offer(o.id(), o.kind(), o.what(), o.size(), o.state(), residency);
    }

    /**
     * Whether a machine is there: it was heard in the last ninety seconds and did not say goodbye. It may offer nothing.
     *
     * @param machineId the machine
     * @param now       the current time
     * @return true if it is
     */
    public synchronized boolean isThere(String machineId, Instant now) {
        var last = byMachine.get(machineId);
        return last != null && now.isBefore(last.heardAt().plus(Protocol.ANNOUNCEMENT_LASTS)) && list.machine(machineId, now).good();
    }

    /**
     * When a machine was last heard.
     *
     * @param machineId the machine
     * @return the moment on this machine's clock; empty if it was not heard since this one started
     */
    public synchronized java.util.Optional<Instant> lastHeard(String machineId) { return java.util.Optional.ofNullable(lastHeard.get(machineId)); }

    /**
     * The state of one offer, as seen from here.
     *
     * @param machineId the machine
     * @param offerId   the offer
     * @param now       the current time
     * @return its state; {@link OfferState#AWAY} when nothing that counts was heard
     */
    public OfferState stateOf(String machineId, String offerId, Instant now) {
        return snapshot(now).stream().filter(l -> l.machineId().equals(machineId) && l.offer().id().equals(offerId))
            .map(l -> l.offer().state()).findFirst().orElse(OfferState.AWAY);
    }

    /**
     * Take in everything a transport hears.
     *
     * @param transport where announcements arrive
     * @param clock     this machine's clock
     */
    public void attach(GossipTransport transport, java.time.Clock clock) { transport.subscribe(a -> hear(a, clock.instant())); }
}
