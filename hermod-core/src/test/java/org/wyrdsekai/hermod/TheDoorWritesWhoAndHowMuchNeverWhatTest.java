package org.wyrdsekai.hermod;

import org.junit.jupiter.api.Test;
import org.wyrdsekai.hermod.AdmissionGate.Why;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** 0.2.0 kept no record of what it admitted or refused. */
class TheDoorWritesWhoAndHowMuchNeverWhatTest {

    private final TestHouse house = new TestHouse();
    private final SigningKey desk = house.machine("desk");
    private final SigningKey box = house.machine("box");
    private final SigningKey me = house.owner();
    private final Offer offer = Offer.of(Offer.MODEL, "secret-model-name");
    private final TestHouse.Lender lender = house.lender(box, offer);

    @Test
    void one_line_for_each_request_taken_or_not() {
        lender.consider(house.request(TestHouse.chat(), me, desk, box, offer));
        lender.consider(house.request(TestHouse.chat(), house.person("kid"), desk, box, offer));
        assertThat(lender.ledger.lines()).hasSize(2);
        var taken = lender.ledger.lines().get(0);
        assertThat(taken.admitted()).isTrue();
        assertThat(taken.personId()).isEqualTo(me.id());
        assertThat(taken.machineId()).isEqualTo(desk.id());
        assertThat(taken.kind()).isEqualTo("model");
        assertThat(taken.tokens()).isEqualTo(100);
        assertThat(taken.at()).isEqualTo(house.clock.now);
        assertThat(taken.grantId()).as("and under which grant, by whom").startsWith(house.id() + "/");
        assertThat(lender.ledger.lines().get(1).why()).isEqualTo(Why.NOT_ALLOWED);
    }

    @Test
    void a_name_is_written_only_when_it_was_proven() {
        var stranger = SigningKey.generate();
        lender.consider(TaskEnvelope.seal(TestHouse.chat(), house.id(), me.id(), me, stranger, box.id(), offer.id(), house.clock.now));
        lender.consider(TaskEnvelope.seal(TestHouse.chat(), house.id(), me.id(), stranger, desk, box.id(), offer.id(), house.clock.now));
        assertThat(lender.ledger.lines()).extracting(DoorLedger.Line::personId).containsExactly("", "");
        assertThat(lender.ledger.lines()).extracting(DoorLedger.Line::machineId).containsExactly("", desk.id());
    }

    @Test
    void nothing_the_asker_wrote_is_in_it() {
        var t = Task.of("the-type-they-chose", Offer.MODEL, "secret-model-name", Map.of("prompt", "the prompt", "a name", "x"), 5).reading(new PrivateData(me.id(), "journals-they-named"));
        lender.consider(house.request(t, me, desk, box, offer));
        lender.consider(house.request(TestHouse.chat().reading(new PrivateData(me.id(), "journals-they-named")), me, desk, box, offer));
        lender.consider(house.request(TestHouse.chat(), me, desk, box, offer));
        assertThat(lender.ledger.lines()).hasSize(3);
        assertThat(lender.ledger.lines().toString()).doesNotContain("prompt", "a name", "they-chose", "they-named", "secret-model-name", "hello");
    }

    @Test
    void what_cannot_be_written_down_is_not_lent() {
        var gate = house.justStarted(box, java.util.List.of(offer), new DoorLedger() {
            @Override public void write(Line line) { throw new java.io.UncheckedIOException(new java.io.IOException("the disk is full")); }
            @Override public long tokensUnder(String grantId, String personId, java.time.LocalDate day) { return 0; }
            @Override public long tokensVia(String viaId, java.time.LocalDate day) { return 0; }
            @Override public java.util.List<Used.Sum> sums(java.time.LocalDate from) { return java.util.List.of(); }
        });
        house.clock.pass(java.time.Duration.ofMinutes(1));
        assertThat(gate.consider(house.request(TestHouse.chat(), me, desk, box, offer)).verdict()).isEqualTo(AdmissionGate.Verdict.REFUSE);
    }

    @Test
    void work_that_fails_says_what_kind_of_failure_and_not_what_was_asked() {
        var door = lender.door(new TaskExecutor() {
            @Override public boolean handles(String t) { return true; }
            @Override public TaskResult execute(Job j) { throw new IllegalStateException("could not run: " + j.request().params().get("prompt")); }
        });
        var r = door.answer(house.request(TestHouse.chat(), me, desk, box, offer));
        assertThat(r.admitted()).isTrue();
        assertThat(r.ok()).isFalse();
        assertThat(r.reason()).isEqualTo("the work failed: IllegalStateException");
    }
}
