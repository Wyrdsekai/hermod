package org.wyrdsekai.hermod;

import java.time.Instant;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;

/**
 * What a machine says about itself: which networks it is on, and what it offers. Signed with the machine's key, which
 * is not in here: the hearer takes it from the house list. The list says what may be; this says what is.
 *
 * @param version   the protocol version
 * @param houseId   the house
 * @param machineId the machine that speaks
 * @param signedAt  when, to the millisecond; later than in the machine's last announcement
 * @param networks  names of the networks it is on
 * @param offers    everything it offers, or nothing
 * @param leaving   true for a goodbye
 * @param signature the machine's signature over everything above
 */
public record Announcement(int version, String houseId, String machineId, Instant signedAt, List<String> networks,
                           List<Offer> offers, boolean leaving, byte[] signature) {

    /** Checks the fields. */
    public Announcement {
        Protocol.need(houseId, "houseId");
        Protocol.need(machineId, "machineId");
        Protocol.need(signature, "signature");
        signedAt = Protocol.moment(signedAt);
        networks = List.copyOf(Protocol.need(networks, "networks"));
        offers = List.copyOf(Protocol.need(offers, "offers"));
        var ids = new HashSet<String>();
        for (var o : offers) {
            if (!ids.add(o.id())) throw new IllegalArgumentException("the same offer twice");
            if (!o.state().canBeAnnounced()) throw new IllegalArgumentException("a machine cannot say it is " + o.state().word());
        }
    }

    /**
     * Sign an announcement.
     *
     * @param houseId  the house
     * @param machine  the machine's key
     * @param at       the current time; later than in the last one
     * @param networks the networks it is on
     * @param offers   what it offers
     * @param leaving  true for a goodbye
     * @return the signed announcement
     */
    public static Announcement sign(String houseId, SigningKey machine, Instant at, List<String> networks,
                                    List<Offer> offers, boolean leaving) {
        var draft = new Announcement(Protocol.VERSION, houseId, machine.id(), at, networks, offers, leaving, new byte[0]);
        return new Announcement(draft.version, houseId, draft.machineId, draft.signedAt, draft.networks, draft.offers,
            leaving, machine.sign(draft.signedBytes()));
    }

    /**
     * The bytes the signature covers (PROTOCOL.md §2).
     *
     * @return those bytes
     */
    public byte[] signedBytes() {
        var b = new SignedBytes("announcement").number(version).text(houseId).text(machineId).moment(signedAt)
            .texts(networks).count(offers.size());
        for (var o : offers) {
            b.text(o.id()).text(o.kind()).text(o.what()).number(o.size()).text(o.state().word()).texts(o.residency());
        }
        return b.flag(leaving).done();
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Announcement a && Arrays.equals(signature, a.signature) && Arrays.equals(signedBytes(), a.signedBytes());
    }

    @Override
    public int hashCode() { return Arrays.hashCode(signature); }
}
