package org.wyrdsekai.hermod;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Integration: two machines, two doors, one mesh loop. Pins that a refusal moves on, that work travels to the data,
 * and the honest answer when nobody can.
 */
class ARefusedDoorSendsTheErrandOnwardTest {

    private final TestHouse house = new TestHouse();
    private final OfferTable table = new OfferTable(house.list);
    private final SigningKey desk = house.machine("desk");
    private final SigningKey me = house.owner();

    private Mesh mesh(Map<String, Mesh.Door> doors) {
        return new Mesh(house.list, new DefaultRouter(table, house.clock), doors::get,
            (t, to) -> TaskEnvelope.seal(t, house.id(), me.id(), me, desk, to.machineId(), to.offer().id(), house.clock.now), house.clock);
    }

    private Mesh.Door door(SigningKey machine, AdmissionGate gate, String tag) {
        return new LocalDoor(house.id(), machine, gate, id -> java.util.Optional.of(Offer.of(Offer.MODEL, "m")), TestHouse.echo(tag));
    }

    private void hear(SigningKey machine, Offer... offers) {
        var heard = table.hear(house.announcement(machine, offers), house.clock.now);
        assertTrue(heard.believed(), heard.reason());
    }

    @Test
    void firstDoorRefusesSecondAdmits() {
        var one = house.machine("one");
        var two = house.machine("two");
        hear(one, Offer.of(Offer.MODEL, "m"));
        hear(two, Offer.of(Offer.MODEL, "m"));
        var result = mesh(Map.of(
            one.id(), door(one, e -> AdmissionGate.Decision.refuse("draining"), "one"),
            two.id(), door(two, e -> AdmissionGate.Decision.admit(), "two"))).submit(TestHouse.chat());
        assertTrue(result.ok(), result.error());
        assertEquals("two", result.output(), "the errand moved on to the door that admitted it");
    }

    @Test
    void aMachinesOtherOfferIsTriedToo() {
        var box = house.machine("box");
        var lent = Offer.of(Offer.MODEL, "m");
        var other = Offer.of(Offer.MODEL, "m").in(OfferState.LENT); // asked second
        var lender = house.lender(box, lent, other);
        hear(box, lent, other);
        lender.offers.set(0, lent.in(OfferState.BUSY)); // since it was announced
        lender.offers.set(1, other.in(OfferState.FREE));
        var result = mesh(Map.of(box.id(), lender.door(TestHouse.echo("the other one")))).submit(TestHouse.chat());
        assertEquals("the other one", result.output(), result.error());
    }

    @Test
    void offersThatAreAlikeShareTheWork() {
        hear(house.machine("one"), Offer.of(Offer.MODEL, "m"));
        hear(house.machine("two"), Offer.of(Offer.MODEL, "m"));
        var first = new java.util.HashSet<String>();
        for (int i = 0; i < 100; i++) first.add(new DefaultRouter(table, house.clock).candidates(TestHouse.chat()).get(0).machineId());
        assertEquals(2, first.size());
    }

    @Test
    void aMachineThatDoesNotAnswerIsPassedBy() {
        var one = house.machine("one");
        var two = house.machine("two");
        hear(one, Offer.of(Offer.MODEL, "m"));
        hear(two, Offer.of(Offer.MODEL, "m"));
        var result = mesh(Map.of(one.id(), e -> new Mesh.NoAnswer("it did not answer"),
            two.id(), door(two, e -> AdmissionGate.Decision.admit(), "two"))).submit(TestHouse.chat());
        assertEquals("two", result.output());
    }

    @Test
    void aPhotosTaskOnlyGoesWhereThePhotosLive() {
        var big = house.machine("big");
        var phone = house.machine("phone");
        hear(big, Offer.of(Offer.MODEL, "m"));   // stronger, but no photos
        hear(phone, Offer.of(Offer.MODEL, "m").holding(TestHouse.photosOf(me)));
        var candidates = new DefaultRouter(table, house.clock).candidates(TestHouse.chat().reading(TestHouse.photosOf(me)));
        assertEquals(1, candidates.size());
        assertEquals(phone.id(), candidates.get(0).machineId(), "the work travels to the data");
    }

    @Test
    void nobodyCapableGetsAnHonestAnswer() {
        var result = mesh(Map.of()).submit(TestHouse.chat());
        assertFalse(result.ok());
        assertTrue(result.error().contains("no machine offers a model"), result.error());
    }

    @Test
    void aBusyOfferIsNotAskedAndAFreeOneComesBeforeALentOne() {
        var tv = house.machine("tv");
        var lent = house.machine("lent");
        var free = house.machine("free");
        hear(tv, Offer.of(Offer.MODEL, "m").in(OfferState.BUSY), Offer.of(Offer.MODEL, "m").in(OfferState.COMING_BACK));
        hear(lent, Offer.of(Offer.MODEL, "m").in(OfferState.LENT));
        hear(free, Offer.of(Offer.MODEL, "m"));
        var order = new DefaultRouter(table, house.clock).candidates(TestHouse.chat()).stream().map(OfferTable.Listed::machineId).toList();
        assertEquals(List.of(free.id(), lent.id()), order);
    }

    @Test
    void theGateRefusesAnUngrantedDomainTask() {
        var box = house.machine("box");
        var kid = house.person("kid");
        var offer = Offer.of(Offer.MODEL, "m").holding(TestHouse.photosOf(kid));
        var d = house.lender(box, offer).consider(house.request(TestHouse.chat().reading(TestHouse.photosOf(kid)), me, desk, box, offer));
        assertEquals(AdmissionGate.Verdict.REFUSE, d.verdict());
        assertEquals(AdmissionGate.Why.NOT_ALLOWED, d.why(), d.reason());
    }

    @Test
    void theGateVerifiesTheGrantAtTheData() {
        var box = house.machine("box");
        var friend = house.person("friend");
        var offer = Offer.of(Offer.MODEL, "m");
        var lender = house.lender(box, offer);
        var forged = HouseRecord.sign(house.use(friend, box, offer), house.id(), SigningKey.generate(), house.clock.now, house.clock.now, Duration.ofHours(1));
        var d = lender.consider(house.request(TestHouse.chat().with(forged), friend, desk, box, offer));
        assertEquals(AdmissionGate.Verdict.REFUSE, d.verdict());
        assertEquals("nothing allows you this model (what came with the request was refused: this list does not know who signed it)", d.reason());
    }

    @Test
    void nobodyIsAskedWhereTheAnswerIsKnownToBeNo() {
        var one = house.machine("one");
        var two = house.machine("two");
        hear(one, Offer.of(Offer.MODEL, "m"));
        hear(two, Offer.of(Offer.MODEL, "m"));
        var friend = house.person("friend");
        house.grant(RecordBody.Grant.of(house.id(), TestHouse.the(friend.id()), Target.Offers.of(two.id()), house.clock.now, RecordBody.Grant.USE));
        var router = new DefaultRouter(table, house.clock, l -> house.list.may(friend.id(), l.thing(), RecordBody.Grant.USE, house.clock.now));
        assertEquals(List.of(two.id()), router.candidates(TestHouse.chat()).stream().map(OfferTable.Listed::machineId).toList());
    }
}
