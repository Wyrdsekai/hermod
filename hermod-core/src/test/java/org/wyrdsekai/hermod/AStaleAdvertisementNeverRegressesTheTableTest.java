package org.wyrdsekai.hermod;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

/** Pins how the table takes announcements in: the newest wins in any order, silence means away, one entry for each offer. */
class AStaleAdvertisementNeverRegressesTheTableTest {

    private final TestHouse house = new TestHouse();
    private final OfferTable table = new OfferTable(house.list);
    private final SigningKey box = house.machine("box");
    private final Offer offer = Offer.of(Offer.MODEL, "m");

    @Test
    void freshBeatsStaleRegardlessOfArrivalOrder() {
        var stale = house.announcement(box, offer.in(OfferState.BUSY));
        house.clock.pass(Duration.ofSeconds(10));
        var fresh = house.announcement(box, offer);
        assertTrue(table.hear(fresh, house.clock.now).believed());
        assertFalse(table.hear(stale, house.clock.now).believed(), "a stale announcement must not win");
        assertFalse(table.hear(fresh, house.clock.now).believed(), "nor the same one twice");
        assertEquals(OfferState.FREE, table.stateOf(box.id(), offer.id(), house.clock.now));
    }

    @Test
    void silenceExpiresACapability() {
        table.hear(house.announcement(box, offer), house.clock.now);
        house.clock.pass(Duration.ofSeconds(89));
        assertEquals(OfferState.FREE, table.stateOf(box.id(), offer.id(), house.clock.now));
        house.clock.pass(Duration.ofSeconds(1));
        assertEquals(OfferState.AWAY, table.stateOf(box.id(), offer.id(), house.clock.now), "ninety seconds of silence is away");
        assertTrue(table.snapshot(house.clock.now).isEmpty());
    }

    @Test
    void theNinetySecondsCountFromArrivalOnTheHearersClock() {
        var sent = house.announcement(box, offer);
        house.clock.pass(Duration.ofSeconds(20)); // slow on the way, or the two clocks differ
        assertTrue(table.hear(sent, house.clock.now).believed());
        house.clock.pass(Duration.ofSeconds(89));
        assertEquals(1, table.snapshot(house.clock.now).size());
    }

    @Test
    void aGoodbyeIsAwayAtOnce() {
        table.hear(house.announcement(box, offer), house.clock.now);
        house.clock.pass(Duration.ofSeconds(1));
        var goodbye = Announcement.sign(house.id(), box, house.clock.now, java.util.List.of(), java.util.List.of(), true);
        assertTrue(table.hear(goodbye, house.clock.now).believed());
        assertEquals(OfferState.AWAY, table.stateOf(box.id(), offer.id(), house.clock.now));
    }

    @Test
    void oneMachineWithTwoThingsToLendKeepsBoth() {
        var card = Offer.of(Offer.CARD, "48 GB");
        table.hear(house.announcement(box, offer, card.in(OfferState.BUSY)), house.clock.now);
        assertEquals(2, table.snapshot(house.clock.now).size());
        assertEquals(OfferState.FREE, table.stateOf(box.id(), offer.id(), house.clock.now));
        assertEquals(OfferState.BUSY, table.stateOf(box.id(), card.id(), house.clock.now));
    }

    @Test
    void aMachineCannotSayItIsAway() {
        assertThrows(IllegalArgumentException.class, () -> house.announcement(box, offer.in(OfferState.AWAY)));
        assertThrows(IllegalArgumentException.class, () -> house.announcement(box, offer.in(OfferState.ASLEEP)));
    }

    @Test
    void loopbackTransportConverges() {
        GossipTransport loop = new GossipTransport() {
            Consumer<Announcement> sink;
            @Override public void publish(Announcement a) { if (sink != null) sink.accept(a); }
            @Override public void subscribe(Consumer<Announcement> s) { this.sink = s; }
        };
        table.attach(loop, house.clock);
        loop.publish(house.announcement(box, offer));
        assertEquals(1, table.snapshot(house.clock.now).size());
    }
}
