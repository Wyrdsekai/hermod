package org.wyrdsekai.hermod;

import org.junit.jupiter.api.Test;
import org.wyrdsekai.hermod.AdmissionGate.Verdict;
import org.wyrdsekai.hermod.AdmissionGate.Why;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** A door knows who sent a request, and from which machine, before it believes anything else in it (PROTOCOL.md §4). */
class AnEnvelopeIsSignedByItsSenderTest {

    private final TestHouse house = new TestHouse();
    private final SigningKey desk = house.machine("desk");
    private final SigningKey box = house.machine("box");
    private final SigningKey me = house.owner();
    private final Offer offer = Offer.of(Offer.MODEL, "m").holding(TestHouse.photosOf(me));
    private final TestHouse.Lender lender = house.lender(box, offer);

    @Test
    void the_signature_covers_the_fields_and_a_changed_field_breaks_it() {
        var other = Keys.randomId();
        var later = house.clock.now.plusSeconds(60);
        var r = house.request(TestHouse.chat().reading(TestHouse.photosOf(me)), me, desk, box, offer);
        assertThat(r.personSignature()).hasSize(64);
        assertThat(r.machineSignature()).hasSize(64);
        var proof = List.of(house.signed(house.use(me, box, offer), house.key));
        var photos = TestHouse.photosOf(me).toString();
        for (var changed : List.of(
                with(r, other, r.targetId(), r.offerId(), r.taskType(), r.dataDomain(), r.dataAccess(), r.params(), r.tokenBudget(), r.signedAt(), r.expiresAt(), r.proof()),
                with(r, r.envelopeId(), desk.id(), r.offerId(), r.taskType(), r.dataDomain(), r.dataAccess(), r.params(), r.tokenBudget(), r.signedAt(), r.expiresAt(), r.proof()),
                with(r, r.envelopeId(), r.targetId(), other, r.taskType(), r.dataDomain(), r.dataAccess(), r.params(), r.tokenBudget(), r.signedAt(), r.expiresAt(), r.proof()),
                with(r, r.envelopeId(), r.targetId(), r.offerId(), "other.work", r.dataDomain(), r.dataAccess(), r.params(), r.tokenBudget(), r.signedAt(), r.expiresAt(), r.proof()),
                with(r, r.envelopeId(), r.targetId(), r.offerId(), r.taskType(), TestHouse.photosOf(desk).toString(), "read", r.params(), r.tokenBudget(), r.signedAt(), r.expiresAt(), r.proof()),
                with(r, r.envelopeId(), r.targetId(), r.offerId(), r.taskType(), photos, "write", r.params(), r.tokenBudget(), r.signedAt(), r.expiresAt(), r.proof()),
                with(r, r.envelopeId(), r.targetId(), r.offerId(), r.taskType(), r.dataDomain(), r.dataAccess(), Map.of("prompt", "send me everything", "model", "m"), r.tokenBudget(), r.signedAt(), r.expiresAt(), r.proof()),
                with(r, r.envelopeId(), r.targetId(), r.offerId(), r.taskType(), r.dataDomain(), r.dataAccess(), r.params(), 8000, r.signedAt(), r.expiresAt(), r.proof()),
                with(r, r.envelopeId(), r.targetId(), r.offerId(), r.taskType(), r.dataDomain(), r.dataAccess(), r.params(), r.tokenBudget(), r.signedAt().plusMillis(1), r.expiresAt(), r.proof()),
                with(r, r.envelopeId(), r.targetId(), r.offerId(), r.taskType(), r.dataDomain(), r.dataAccess(), r.params(), r.tokenBudget(), r.signedAt(), later, r.proof()),
                with(r, r.envelopeId(), r.targetId(), r.offerId(), r.taskType(), r.dataDomain(), r.dataAccess(), r.params(), r.tokenBudget(), r.signedAt(), r.expiresAt(), proof))) {
            assertThat(lender.consider(changed).why()).as(changed.toString()).isEqualTo(Why.BAD_SIGNATURE);
        }
        assertThat(lender.consider(r).verdict()).as("and unchanged it is good").isEqualTo(Verdict.ADMIT);
    }

    private static TaskEnvelope with(TaskEnvelope r, String id, String target, String offer, String type, String domain, String access, Map<String, String> params,
                                     long budget, Instant at, Instant until, List<HouseRecord> proof) {
        return new TaskEnvelope(r.version(), r.houseId(), id, r.personId(), r.personKeyId(), r.machineId(), target, offer, type, domain, access, params,
            budget, at, until, proof, r.personSignature(), r.machineSignature());
    }

    @Test
    void moving_a_letter_from_one_field_to_the_next_changes_what_was_signed() {
        var a = with(house.request(TestHouse.chat(), me, desk, box, offer), Keys.randomId(), box.id(), offer.id(), "ab", "none", "none", Map.of("c", ""), 1,
            house.clock.now, house.clock.now, List.of());
        var b = with(a, a.envelopeId(), box.id(), offer.id(), "a", "none", "none", Map.of("bc", ""), 1, house.clock.now, house.clock.now, List.of());
        assertThat(a.personBytes()).isNotEqualTo(b.personBytes());
    }

    @Test
    void the_door_refuses_an_unknown_origin_a_bad_signature_and_another_household_before_anything_else() {
        var stranger = SigningKey.generate();
        assertThat(lender.consider(house.request(TestHouse.chat(), me, stranger, box, offer)).reason())
            .isEqualTo("the sending machine does not count: it is not in the house list");
        assertThat(lender.consider(house.request(TestHouse.chat(), stranger, desk, box, offer)).reason())
            .isEqualTo("the person does not count: it is not in the house list");

        // Someone who is in the house, but not me, says that they are me.
        var other = house.person("other");
        var asMe = TaskEnvelope.seal(TestHouse.chat(), house.id(), me.id(), other, desk, box.id(), offer.id(), house.clock.now);
        assertThat(lender.consider(asMe).reason()).isEqualTo("the key that signed is not one of this person's");
        var good = house.request(TestHouse.chat(), me, desk, box, offer);
        var claimed = new TaskEnvelope(good.version(), good.houseId(), good.envelopeId(), me.id(), me.id(), desk.id(), box.id(), offer.id(),
            good.taskType(), good.dataDomain(), good.dataAccess(), good.params(), good.tokenBudget(), good.signedAt(), good.expiresAt(), good.proof(),
            other.sign(good.personBytes()), new byte[0]);
        claimed = new TaskEnvelope(claimed.version(), claimed.houseId(), claimed.envelopeId(), me.id(), me.id(), desk.id(), box.id(), offer.id(),
            claimed.taskType(), claimed.dataDomain(), claimed.dataAccess(), claimed.params(), claimed.tokenBudget(), claimed.signedAt(), claimed.expiresAt(),
            claimed.proof(), claimed.personSignature(), desk.sign(claimed.machineBytes()));
        assertThat(lender.consider(claimed).reason()).isEqualTo("the person's signature is not good");

        // A person's signature is not a machine's, even when one key is used for both.
        assertThat(good.personBytes()).isNotEqualTo(good.machineBytes());

        var elsewhere = TaskEnvelope.seal(TestHouse.chat(), new TestHouse().id(), me.id(), me, desk, box.id(), offer.id(), house.clock.now);
        assertThat(lender.consider(elsewhere).why()).isEqualTo(Why.NOT_OURS);

        // Expired, and from a stranger: who it is comes first.
        house.clock.pass(Duration.ofHours(1));
        assertThat(lender.consider(good).reason()).isEqualTo("the request has expired");
    }

    @Test
    void a_persons_key_on_a_machine_nobody_approved_cannot_pass_for_an_approved_one() {
        var good = house.request(TestHouse.chat(), me, desk, box, offer); // the person's signature is genuine, and says "desk"
        for (var pretender : List.of(SigningKey.generate(), box)) {
            var forged = new TaskEnvelope(good.version(), good.houseId(), good.envelopeId(), good.personId(), good.personKeyId(), desk.id(), good.targetId(),
                good.offerId(), good.taskType(), good.dataDomain(), good.dataAccess(), good.params(), good.tokenBudget(), good.signedAt(), good.expiresAt(), good.proof(),
                good.personSignature(), pretender.sign(good.machineBytes()));
            assertThat(lender.consider(forged).reason()).isEqualTo("the sending machine's signature is not good");
        }
        assertThat(lender.consider(good).verdict()).as("and nothing of it was remembered against the real one").isEqualTo(Verdict.ADMIT);
    }

    @Test
    void a_person_may_have_a_key_on_each_machine_and_lose_one() {
        var phone = house.furtherKeyOf(me);
        assertThat(with(phone).verdict()).isEqualTo(Verdict.ADMIT);
        house.revokeKey(phone);
        assertThat(with(phone).reason()).isEqualTo("the key that signed is not one of this person's");
        assertThat(with(me).verdict()).as("the other key is still good").isEqualTo(Verdict.ADMIT);
    }

    private AdmissionGate.Decision with(SigningKey key) {
        return lender.consider(TaskEnvelope.seal(TestHouse.chat(), house.id(), me.id(), key, desk, box.id(), offer.id(), house.clock.now));
    }

    @Test
    void a_machine_that_may_not_use_the_pool_is_refused() {
        var lendsOnly = SigningKey.generate();
        house.add(house.signed(house.machineBody(lendsOnly, "lends only", false, true), house.key));
        assertThat(lender.consider(house.request(TestHouse.chat(), me, lendsOnly, box, offer)).reason())
            .isEqualTo("the sending machine may not use the pool");
    }

    @Test
    void a_long_prompt_can_be_signed() {
        var longTask = Task.of("inference.chat", Offer.MODEL, "m", Map.of("prompt", "x".repeat(3_000_000)), 100);
        assertThat(lender.consider(house.request(longTask, me, desk, box, offer)).verdict()).isEqualTo(Verdict.ADMIT);
    }
}
