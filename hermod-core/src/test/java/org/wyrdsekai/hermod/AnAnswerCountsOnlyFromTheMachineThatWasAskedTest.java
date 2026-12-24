package org.wyrdsekai.hermod;

import org.junit.jupiter.api.Test;

import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;

/** In 0.2.0 nothing in an answer said who gave it, so whoever answered first was believed. */
class AnAnswerCountsOnlyFromTheMachineThatWasAskedTest {

    private final TestHouse house = new TestHouse();
    private final OfferTable table = new OfferTable(house.list);
    private final SigningKey desk = house.machine("desk");
    private final SigningKey box = house.machine("box");
    private final SigningKey other = house.machine("other");
    private final SigningKey me = house.owner();
    private final Offer offer = Offer.of(Offer.MODEL, "m");

    private TaskExecutor.TaskResult submitWhenAnsweredWith(Function<TaskEnvelope, Reply> answer) {
        table.hear(house.announcement(box, Offer.of(Offer.MODEL, "m")), house.clock.now);
        house.clock.pass(java.time.Duration.ofMillis(1));
        return new Mesh(house.list, new DefaultRouter(table, house.clock), id -> e -> new Mesh.Answered(answer.apply(e)),
            (t, to) -> TaskEnvelope.seal(t, house.id(), me.id(), me, desk, to.machineId(), to.offer().id(), house.clock.now), house.clock).submit(TestHouse.chat());
    }

    private static Reply with(Reply r, String machine, boolean ok, String output) {
        return new Reply(r.version(), r.houseId(), r.answersTo(), machine, r.admitted(), ok, output, r.reason(), r.signature());
    }

    private Reply by(SigningKey machine, TaskEnvelope e, String output) {
        return Reply.done(e, machine, TaskExecutor.TaskResult.ok("", output));
    }

    @Test
    void the_machine_that_was_asked_is_believed() {
        var r = submitWhenAnsweredWith(e -> by(box, e, "forty-two"));
        assertThat(r.ok()).isTrue();
        assertThat(r.output()).isEqualTo("forty-two");
    }

    @Test
    void nobody_else_is() {
        refuses(e -> by(SigningKey.generate(), e, "a stranger's"));
        refuses(e -> by(other, e, "another machine's of the same house"));
        refuses(e -> with(by(other, e, "another machine's, under the name of the one asked"), box.id(), true, "x"));
    }

    @Test
    void nor_is_an_answer_that_was_changed_or_belongs_to_another_request() {
        refuses(e -> with(by(box, e, "true"), box.id(), true, "changed"));
        refuses(e -> with(Reply.done(e, box, TaskExecutor.TaskResult.fail("", "")), box.id(), true, ""));
        refuses(e -> by(box, house.request(TestHouse.chat(), me, desk, box, offer), "to something else"));
    }

    /** Found in review: an answer that named only the request's id could be had from the real machine by asking it something else under that id. */
    @Test
    void nor_is_one_that_somebody_else_got_by_asking_under_the_same_id() {
        var lender = house.lender(box, offer);
        var door = lender.door(TestHouse.echo("what somebody else asked for"));
        var kid = house.person("kid", "at-once 5");
        refuses(e -> door.answer(underTheIdOf(e, kid, other)));
        refuses(e -> door.answer(underTheIdOf(e, SigningKey.generate(), SigningKey.generate()))); // a refusal, by a stranger with no key at all
        // A copy with one thing changed is refused, and that refusal is not an answer to the real one either.
        refuses(e -> door.answer(new TaskEnvelope(e.version(), e.houseId(), e.envelopeId(), e.personId(), e.personKeyId(), e.machineId(), e.targetId(), e.offerId(),
            e.taskType(), e.dataDomain(), e.dataAccess(), e.params(), e.tokenBudget() + 1, e.signedAt(), e.expiresAt(), e.proof(), e.personSignature(), e.machineSignature())));
        // Nor a copy with something else in the proof that came along.
        var proof = house.signed(house.use(me, box, offer), house.key);
        var body = new java.util.TreeMap<>(proof.body());
        body.put("limits", java.util.List.of("at-once 2"));
        var changed = new HouseRecord(proof.version(), proof.type(), proof.houseId(), proof.id(), proof.signerId(), proof.inNameOf(), proof.signedAt(), proof.since(), proof.validForSeconds(), body, proof.signature());
        var withProof = house.request(TestHouse.chat().with(proof), me, desk, box, offer);
        var copy = new TaskEnvelope(withProof.version(), withProof.houseId(), withProof.envelopeId(), withProof.personId(), withProof.personKeyId(), withProof.machineId(),
            withProof.targetId(), withProof.offerId(), withProof.taskType(), withProof.dataDomain(), withProof.dataAccess(), withProof.params(), withProof.tokenBudget(),
            withProof.signedAt(), withProof.expiresAt(), java.util.List.of(changed), withProof.personSignature(), withProof.machineSignature());
        assertThat(door.answer(copy).answers(withProof, house.list, house.clock.now)).isFalse();
        // An exact copy, sent while the real one is being worked on.
        refuses(e -> { door.answer(e); return door.answer(e); });
    }

    private TaskEnvelope underTheIdOf(TaskEnvelope e, SigningKey person, SigningKey machine) {
        var draft = new TaskEnvelope(e.version(), e.houseId(), e.envelopeId(), person.id(), person.id(), machine.id(), e.targetId(), offer.id(), e.taskType(),
            e.dataDomain(), e.dataAccess(), java.util.Map.of("prompt", "something else"), 1, e.signedAt(), e.expiresAt(), e.proof(), new byte[0], new byte[0]);
        var byPerson = new TaskEnvelope(draft.version(), draft.houseId(), draft.envelopeId(), draft.personId(), draft.personKeyId(), draft.machineId(), draft.targetId(),
            draft.offerId(), draft.taskType(), draft.dataDomain(), draft.dataAccess(), draft.params(), 1, draft.signedAt(), draft.expiresAt(), draft.proof(), person.sign(draft.personBytes()), new byte[0]);
        return new TaskEnvelope(draft.version(), draft.houseId(), draft.envelopeId(), draft.personId(), draft.personKeyId(), draft.machineId(), draft.targetId(),
            draft.offerId(), draft.taskType(), draft.dataDomain(), draft.dataAccess(), draft.params(), 1, draft.signedAt(), draft.expiresAt(), draft.proof(), byPerson.personSignature(), machine.sign(byPerson.machineBytes()));
    }

    @Test
    void nor_is_a_machine_that_was_revoked_meanwhile() {
        refuses(e -> { house.revoke(RecordBody.MACHINE, box.id()); return by(box, e, "late"); });
    }

    private void refuses(Function<TaskEnvelope, Reply> answer) {
        var r = submitWhenAnsweredWith(answer);
        assertThat(r.ok()).isFalse();
        assertThat(r.error()).contains("the answer was not signed by that machine");
    }
}
