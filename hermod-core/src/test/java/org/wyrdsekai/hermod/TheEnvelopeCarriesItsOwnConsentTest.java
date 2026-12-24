package org.wyrdsekai.hermod;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Pins that a loan travels with the request it is for, and that a refusal is a normal, cheap outcome. */
class TheEnvelopeCarriesItsOwnConsentTest {

    private final SigningKey someone = SigningKey.generate();

    @Test
    void aDomainlessTaskNeedsNoGrant() {
        assertFalse(TestHouse.chat().touchesPrivateData());
    }

    @Test
    void aTaskIntoSomeonesPhotosRequiresAGrant() {
        var t = TestHouse.chat().reading(TestHouse.photosOf(someone));
        assertTrue(t.touchesPrivateData());
        assertTrue(t.dataDomain().startsWith(someone.id()), "and says whose they are");
    }

    @Test
    void aDoorThatHasNeverHeardOfALoanTakesItFromTheRequest() {
        var house = new TestHouse();
        var desk = house.machine("desk");
        var box = house.machine("box");
        var friend = house.person("friend");
        var offer = Offer.of(Offer.MODEL, "m");
        var lender = house.lender(box, offer);
        var loan = house.signed(house.use(friend, box, offer, "at-once 1"), house.key, Duration.ofHours(1));
        assertEquals("it is not in the house list", house.problem(loan));
        assertEquals(AdmissionGate.Verdict.ADMIT, lender.consider(house.request(TestHouse.chat().with(loan), friend, desk, box, offer)).verdict());
        assertEquals("", house.problem(loan), "and the door has it now");
    }

    @Test
    void aRequestBringsAFewRecordsAndNotAList() {
        var house = new TestHouse();
        var r = house.signed(house.use(someone), house.key);
        var many = new HouseRecord[Protocol.MOST_PROOF + 1];
        java.util.Arrays.fill(many, r);
        var offer = Offer.of(Offer.MODEL, "m");
        assertEquals("too much proof", assertThrows(IllegalArgumentException.class, () -> house.request(TestHouse.chat().with(many), someone, someone, someone, offer)).getMessage());
    }

    @Test
    void refusalIsANormalOutcomeWithAReason() {
        var d = AdmissionGate.Decision.refuse("not charging");
        assertEquals(AdmissionGate.Verdict.REFUSE, d.verdict());
        assertEquals("not charging", d.reason());
        assertEquals(AdmissionGate.Verdict.ADMIT, AdmissionGate.Decision.admit().verdict());
    }

    @Test
    void capabilityAdvertisesResidentDataDomains() {
        var o = Offer.of(Offer.MODEL, "lfm2-8b-a1b").holding(TestHouse.photosOf(someone));
        assertEquals(List.of(someone.id() + "/photos"), o.residency());
    }
}
