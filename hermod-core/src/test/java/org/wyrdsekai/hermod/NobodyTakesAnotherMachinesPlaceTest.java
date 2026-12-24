package org.wyrdsekai.hermod;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** In 0.2.0 the newest announcement won, whoever sent it, and one dated in the future held the place for good. */
class NobodyTakesAnotherMachinesPlaceTest {

    private final TestHouse house = new TestHouse();
    private final OfferTable table = new OfferTable(house.list);
    private final SigningKey box = house.machine("box");
    private final SigningKey thief = SigningKey.generate();
    private final Offer offer = Offer.of(Offer.MODEL, "m");

    private Announcement signedBy(SigningKey signer, String machineId, Instant at) {
        var draft = new Announcement(Protocol.VERSION, house.id(), machineId, at, List.of(), List.of(offer), false, new byte[0]);
        return new Announcement(draft.version(), draft.houseId(), machineId, draft.signedAt(), draft.networks(), draft.offers(), false, signer.sign(draft.signedBytes()));
    }

    @Test
    void a_replaced_key_is_not_believed() {
        assertThat(table.hear(signedBy(thief, box.id(), house.clock.now), house.clock.now).reason()).isEqualTo("its signature is not good");
        assertThat(table.hear(signedBy(house.machine("another"), box.id(), house.clock.now), house.clock.now).reason())
            .as("nor from a machine of the same house").isEqualTo("its signature is not good");
        assertThat(table.hear(house.announcement(box, offer), house.clock.now).believed()).as("the real one is heard").isTrue();
    }

    @Test
    void a_machine_nobody_approved_is_not_believed() {
        assertThat(table.hear(signedBy(thief, thief.id(), house.clock.now), house.clock.now).reason())
            .isEqualTo("the machine does not count: it is not in the house list");
    }

    @Test
    void a_future_date_holds_no_place() {
        var ahead = signedBy(box, box.id(), house.clock.now.plus(Duration.ofDays(3650)));
        assertThat(table.hear(ahead, house.clock.now).reason()).isEqualTo("it was not signed just now");
        assertThat(table.hear(signedBy(box, box.id(), house.clock.now.plusSeconds(31)), house.clock.now).believed()).isFalse();
        assertThat(table.hear(signedBy(box, box.id(), house.clock.now.minusSeconds(31)), house.clock.now).believed()).as("nor an old one").isFalse();
        assertThat(table.hear(house.announcement(box, offer), house.clock.now).believed()).isTrue();
    }

    @Test
    void an_old_announcement_does_not_come_back_after_a_goodbye() {
        var said = house.announcement(box, offer);
        table.hear(said, house.clock.now);
        house.clock.pass(Duration.ofSeconds(1));
        table.hear(Announcement.sign(house.id(), box, house.clock.now, List.of(), List.of(), true), house.clock.now);
        assertThat(table.hear(said, house.clock.now).believed()).isFalse();
        assertThat(table.snapshot(house.clock.now)).isEmpty();
    }

    @Test
    void a_changed_announcement_is_not_believed() {
        var a = house.announcement(box, offer.in(OfferState.BUSY));
        var freed = new Announcement(a.version(), a.houseId(), a.machineId(), a.signedAt(), a.networks(), List.of(offer), a.leaving(), a.signature());
        assertThat(table.hear(freed, house.clock.now).reason()).isEqualTo("its signature is not good");
    }

    @Test
    void a_machine_offers_only_what_the_house_lets_it() {
        var phone = SigningKey.generate();
        house.add(house.signed(house.machineBody(phone, "phone", true, false), house.key));
        assertThat(table.hear(house.announcement(phone, offer), house.clock.now).believed()).isTrue();
        assertThat(table.snapshot(house.clock.now)).as("it does not share").isEmpty();

        var nas = SigningKey.generate();
        house.add(house.signed(new RecordBody.Machine(nas.publicKey(), "", "nas", house.id(), false, true, true, List.of(Offer.STORAGE), List.of()), house.key));
        var space = Offer.of(Offer.STORAGE, "disk");
        table.hear(house.announcement(nas, offer, space), house.clock.now);
        assertThat(table.snapshot(house.clock.now)).extracting(l -> l.offer().id()).as("storage, and no model").containsExactly(space.id());
    }

    @Test
    void an_id_is_the_fingerprint_of_its_key_so_it_cannot_be_chosen() {
        assertThat(box.id()).isEqualTo(Keys.idOf(box.publicKey())).hasSize(64);
        var r = house.signed(house.machineBody(thief, "box", true, true), house.key);
        assertThat(r.id()).isEqualTo(thief.id());
        var asBox = new HouseRecord(r.version(), r.type(), r.houseId(), box.id(), r.signerId(), r.inNameOf(), r.signedAt(), r.since(), r.validForSeconds(), r.body(), new byte[0]);
        var signed = new HouseRecord(r.version(), r.type(), r.houseId(), box.id(), r.signerId(), r.inNameOf(), r.signedAt(), r.since(), r.validForSeconds(), r.body(), house.key.sign(asBox.signedBytes()));
        assertThat(house.refusal(signed)).as("even when the house signs it by mistake").isEqualTo("its id is not its own");
    }

    @Test
    void nothing_a_machine_says_once_silences_it_for_longer_than_the_slack() {
        table.hear(Announcement.sign(house.id(), box, house.clock.now.plusSeconds(30), List.of(), List.of(), true), house.clock.now);
        house.clock.pass(Duration.ofSeconds(31));
        assertThat(table.hear(house.announcement(box, offer), house.clock.now).believed()).isTrue();
    }
}
