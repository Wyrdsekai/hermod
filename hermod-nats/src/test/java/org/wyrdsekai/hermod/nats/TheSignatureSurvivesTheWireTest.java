package org.wyrdsekai.hermod.nats;

import org.junit.jupiter.api.Test;
import org.wyrdsekai.hermod.Announcement;
import org.wyrdsekai.hermod.HouseList;
import org.wyrdsekai.hermod.OfferTable;
import org.wyrdsekai.hermod.Task;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What was signed on one machine is still good on another after JSON. In version 2 the machine's key travelled in its
 * own announcement; in version 3 it comes from the house list, and the announcement carries none.
 */
class TheSignatureSurvivesTheWireTest {

    private final SmallHouse house = new SmallHouse();

    @Test
    void of_a_record_and_a_whole_list_can_travel() throws Exception {
        house.add(house.loan(house.me), house.key);
        house.add(org.wyrdsekai.hermod.RecordBody.OwnKey.of(org.wyrdsekai.hermod.SigningKey.generate(), house.me.id(), "phone"), house.me);
        var other = new HouseList(house.key.publicKey());
        for (var r : RecordWire.decode(RecordWire.encode(house.list.records(Instant.now())))) {
            var added = other.add(r, Instant.now());
            assertThat(added.outcome()).as(r.type() + " " + added.reason()).isEqualTo(HouseList.Outcome.KEPT);
        }
        assertThat(other.digest(Instant.now())).isEqualTo(house.list.digest(Instant.now()));
    }

    @Test
    void of_an_announcement_which_carries_no_key() throws Exception {
        var wire = NatsGossip.encode(Announcement.sign(house.list.houseId(), house.box, Instant.now(), List.of("lan"), List.of(house.offer), false));
        assertThat(new String(wire, StandardCharsets.UTF_8)).doesNotContain(Base64.getEncoder().encodeToString(house.box.publicKey()));
        assertThat(new OfferTable(house.list).hear(NatsGossip.decode(wire), Instant.now()).believed()).isTrue();
    }

    @Test
    void of_a_request_with_its_loan_and_of_letters_that_are_not_ascii() throws Exception {
        var loan = house.add(house.loan(house.me), house.key);
        var task = Task.of("inference.chat", "model", "", Map.of("prompt", "四月, \"quoted\"\n\t\u0001 and 🦊"), 10).reading(house.photos).with(loan);
        var sent = org.wyrdsekai.hermod.TaskEnvelope.seal(task, house.list.houseId(), house.me.id(), house.me, house.desk, house.box.id(), house.offer.id(), Instant.now());
        var back = DoorWire.decodeEnvelope(DoorWire.encodeEnvelope(sent));
        assertThat(back.machineBytes()).isEqualTo(sent.machineBytes());
        assertThat(back.machineSignature()).isEqualTo(sent.machineSignature());
        assertThat(back.personSignature()).isEqualTo(sent.personSignature());
        assertThat(back.proof()).containsExactly(loan);
    }
}
