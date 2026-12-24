package org.wyrdsekai.hermod.nats;

import org.junit.jupiter.api.Test;
import org.wyrdsekai.hermod.Announcement;
import org.wyrdsekai.hermod.Offer;
import org.wyrdsekai.hermod.OfferState;
import org.wyrdsekai.hermod.SigningKey;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Pins the form of an announcement on the wire: it comes back as it was. */
class TheAdvertisementSurvivesTheWireTest {

    private final SigningKey machine = SigningKey.generate();
    private final Announcement out = Announcement.sign("h", machine, Instant.parse("2026-08-13T12:00:00.123456Z"), List.of("wifi", "lan"),
        List.of(Offer.of(Offer.MODEL, "lfm2-8b-a1b").holding(new org.wyrdsekai.hermod.PrivateData(machine.id(), "photos")), Offer.of(Offer.CARD, "48 GB").in(OfferState.COMING_BACK)), false);

    @Test
    void jsonRoundTrip() throws Exception {
        assertEquals(out, NatsGossip.decode(NatsGossip.encode(out)));
    }

    @Test
    void aStateIsTheWordPeopleSeeAndAnUnknownOneIsNotGuessedAt() throws Exception {
        var json = new String(NatsGossip.encode(out), StandardCharsets.UTF_8);
        assertTrue(json.contains("\"state\":\"coming back\""), json);
        assertThrows(Exception.class, () -> NatsGossip.decode(json.replace("coming back", "negotiable").getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void subjectIsHouseholdScopedAndEachMachinesOwn() {
        assertEquals("hermod3.h.announce.m", NatsGossip.subject("h", "m"));
    }
}
