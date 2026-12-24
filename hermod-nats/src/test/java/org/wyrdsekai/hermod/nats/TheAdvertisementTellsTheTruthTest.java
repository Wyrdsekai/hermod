package org.wyrdsekai.hermod.nats;

import org.junit.jupiter.api.Test;
import org.wyrdsekai.hermod.DoorLedger;
import org.wyrdsekai.hermod.Offer;
import org.wyrdsekai.hermod.OfferState;
import org.wyrdsekai.hermod.OfferTable;

import java.time.Clock;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** An announcement carries what was declared to live there and the state as it is now, and nothing about who is there. */
class TheAdvertisementTellsTheTruthTest {

    private final SmallHouse house = new SmallHouse();
    private final SmallHouse.Loop loop = new SmallHouse.Loop();

    /** Version 2 sent the machine's load with each one. How hard a machine is working says that somebody is at it. */
    @Test
    void domainsAreDeclaredAndNothingSaysHowHardTheMachineWorks() throws Exception {
        var offer = Offer.of(Offer.MODEL, "m").holding(house.photos);
        try (var svc = new HermodService(loop, house.list, house.box, house.list.houseId(), List.of(offer), null, new DoorLedger.InMemory(), Clock.systemUTC())) {
            svc.networks(List.of("lan"));
            svc.start();
            Thread.sleep(300);
            var said = loop.said.get(0);
            assertEquals(List.of("lan"), said.networks());
            assertEquals(List.of(house.photos.toString()), said.offers().get(0).residency());
            var json = new String(NatsGossip.encode(said));
            for (var word : List.of("load", "idle", "charging")) assertFalse(json.contains(word), json);
        }
    }

    @Test
    void aChangeIsToldAtOnceAndSoIsAGoodbye() {
        var hearer = new OfferTable(house.list);
        hearer.attach(loop, Clock.systemUTC());
        var svc = new HermodService(loop, house.list, house.box, house.list.houseId(), List.of(house.offer), null, new DoorLedger.InMemory(), Clock.systemUTC());
        svc.state(house.offer.id(), OfferState.BUSY);
        assertEquals(OfferState.BUSY, hearer.stateOf(house.box.id(), house.offer.id(), Instant.now()));
        svc.state(house.offer.id(), OfferState.FREE);
        assertEquals(OfferState.FREE, hearer.stateOf(house.box.id(), house.offer.id(), Instant.now()));
        svc.close();
        assertEquals(OfferState.AWAY, hearer.stateOf(house.box.id(), house.offer.id(), Instant.now()));
    }

    @Test
    void anOfferThatIsKeptForSomebodyIsSaidToBeLent() {
        var hearer = new OfferTable(house.list);
        hearer.attach(loop, Clock.systemUTC());
        var svc = new HermodService(loop, house.list, house.box, house.list.houseId(), List.of(house.offer), null, new DoorLedger.InMemory(), Clock.systemUTC());
        house.add(house.loan(house.friend()).holding(), house.key);
        svc.state(house.offer.id(), OfferState.FREE);
        assertEquals(OfferState.LENT, hearer.stateOf(house.box.id(), house.offer.id(), Instant.now()));
        svc.state(house.offer.id(), OfferState.BUSY);
        assertEquals(OfferState.BUSY, hearer.stateOf(house.box.id(), house.offer.id(), Instant.now()));
    }

    @Test
    void aMachineThatRestartsIsHeardAtOnce() throws Exception {
        var hearer = new OfferTable(house.list);
        hearer.attach(loop, Clock.systemUTC());
        var before = new HermodService(loop, house.list, house.box, house.list.houseId(), List.of(house.offer), null, new DoorLedger.InMemory(), Clock.systemUTC());
        for (int i = 0; i < 5; i++) before.state(house.offer.id(), OfferState.BUSY); // and then the power goes: no goodbye
        Thread.sleep(20);
        var after = new HermodService(loop, house.list, house.box, house.list.houseId(), List.of(house.offer), null, new DoorLedger.InMemory(), Clock.systemUTC());
        after.state(house.offer.id(), OfferState.FREE);
        assertEquals(OfferState.FREE, hearer.stateOf(house.box.id(), house.offer.id(), Instant.now()));
    }
}
