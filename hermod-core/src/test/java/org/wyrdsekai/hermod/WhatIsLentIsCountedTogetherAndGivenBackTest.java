package org.wyrdsekai.hermod;

import org.junit.jupiter.api.Test;
import org.wyrdsekai.hermod.AdmissionGate.Verdict;
import org.wyrdsekai.hermod.AdmissionGate.Why;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/** One limit over all machines, what was really used, so much at once, and the house that wants its card back. */
class WhatIsLentIsCountedTogetherAndGivenBackTest {

    private final TestHouse house = new TestHouse();
    private final SigningKey desk = house.machine("desk");
    private final SigningKey kid = house.person("kid");

    /** A machine that lends a model, with its own ledger, and tells the others what it lent. */
    private final class Door {
        final SigningKey key;
        final Offer model = Offer.of(Offer.MODEL, "m");
        final DoorLedger.InMemory ledger = new DoorLedger.InMemory();
        final AtomicBoolean alone = new AtomicBoolean();
        final java.util.Set<String> away = new java.util.HashSet<>();
        final UseTable others;
        final LocalAdmissionGate gate;
        int atOnce = 99;

        Door(SigningKey key) {
            this.key = key;
            others = new UseTable(house.list, key.id(), house.clock, id -> !away.contains(id), alone::get);
            gate = new LocalAdmissionGate(house.list, key.id(), house.list.machine(key.id(), house.clock.now).body().ownerId(), id -> Optional.of(model).filter(o -> o.id().equals(id)),
                t -> true, 1_000_000, ledger, house.clock, (o, running) -> running.size() < atOnce, others, unit -> false);
        }

        TaskEnvelope ask(SigningKey who, long tokens) { return house.request(Task.of("inference.chat", Offer.MODEL, "", Map.of(), tokens), who, desk, key, model); }

        AdmissionGate.Decision gets(SigningKey who, long tokens) { return gate.consider(ask(who, tokens)); }

        Used used() { house.clock.pass(Duration.ofMillis(1)); return Used.sign(house.id(), key, house.clock.now, gate.used()); }
    }

    private final Door one = new Door(house.machine("one"));
    private final Door two = new Door(house.machine("two"));

    { house.clock.pass(Duration.ofMinutes(1)); }

    @Test
    void a_limit_for_every_model_is_one_limit_for_the_whole_house() {
        house.grant(house.use(kid, "tokens-a-day 1000"));
        assertThat(one.gets(kid, 700).verdict()).isEqualTo(Verdict.ADMIT);
        assertThat(two.gets(kid, 301).verdict()).as("nobody has told it yet").isEqualTo(Verdict.ADMIT);
        assertThat(two.others.hear(one.used())).isTrue();
        assertThat(one.others.hear(two.used())).isTrue();
        assertThat(two.gets(kid, 1).why()).isEqualTo(Why.OVER_LIMIT);
        assertThat(one.gets(kid, 1).why()).isEqualTo(Why.OVER_LIMIT);
        house.clock.pass(Duration.ofDays(1));
        assertThat(two.gets(kid, 1000).verdict()).as("another day").isEqualTo(Verdict.ADMIT);
    }

    @Test
    void and_one_for_a_single_machine_is_that_machines() {
        house.grant(Grant(one, "tokens-a-day 1000"));
        house.grant(Grant(two, "tokens-a-day 1000"));
        assertThat(one.gets(kid, 1000).verdict()).isEqualTo(Verdict.ADMIT);
        two.others.hear(one.used());
        assertThat(two.gets(kid, 1000).verdict()).isEqualTo(Verdict.ADMIT);
    }

    private RecordBody.Grant Grant(Door d, String limit) {
        return RecordBody.Grant.of(house.id(), TestHouse.the(kid.id()), Target.Offers.of(d.key.id()), house.clock.now, RecordBody.Grant.USE).limited(limit);
    }

    @Test
    void so_many_at_once_is_counted_together_too_but_not_on_a_machine_that_is_away() {
        house.grant(house.use(kid, "at-once 1"));
        var running = one.ask(kid, 10);
        assertThat(one.gate.consider(running).verdict()).isEqualTo(Verdict.ADMIT);
        two.others.hear(one.used());
        assertThat(two.gets(kid, 10).why()).isEqualTo(Why.OVER_LIMIT);
        two.away.add(one.key.id());
        assertThat(two.gets(kid, 10).verdict()).as("what ran there runs no more").isEqualTo(Verdict.ADMIT);
        one.gate.finished(running, 5);
        assertThat(one.gate.used()).singleElement().satisfies(s -> {
            assertThat(s.running()).isZero();
            assertThat(s.tokens()).isEqualTo(5);
        });
    }

    @Test
    void what_counts_is_what_was_used_and_not_what_was_asked_for() {
        house.grant(house.use(kid, "tokens-a-day 1000"));
        var first = one.ask(kid, 900);
        assertThat(one.gate.consider(first).verdict()).isEqualTo(Verdict.ADMIT);
        assertThat(one.gets(kid, 200).why()).as("while it runs, all that it may use").isEqualTo(Why.OVER_LIMIT);
        one.gate.finished(first, 150);
        assertThat(one.gets(kid, 850).verdict()).isEqualTo(Verdict.ADMIT);
        assertThat(one.gets(kid, 1).why()).isEqualTo(Why.OVER_LIMIT);
        assertThat(one.ledger.lines().stream().filter(l -> l.why() == Why.SETTLED)).singleElement().extracting(DoorLedger.Line::tokens).isEqualTo(-750L);
        var unknown = two.ask(kid, 900);
        two.gate.consider(unknown);
        two.gate.finished(unknown, -1);
        assertThat(two.gets(kid, 101).why()).as("what nobody knows counts whole").isEqualTo(Why.OVER_LIMIT);
    }

    @Test
    void a_machine_that_hears_nobody_gives_a_tenth_of_the_day() {
        house.grant(house.use(kid, "tokens-a-day 1000"));
        one.alone.set(true);
        assertThat(one.gets(kid, 101).reason()).isEqualTo("100 tokens are left for today, while this machine cannot hear the others");
        assertThat(one.gets(kid, 100).verdict()).isEqualTo(Verdict.ADMIT);
        one.alone.set(false);
        assertThat(one.gets(kid, 900).verdict()).isEqualTo(Verdict.ADMIT);
    }

    @Test
    void nobody_is_believed_who_has_no_say_in_it() {
        house.grant(house.use(kid, "tokens-a-day 1000"));
        one.gets(kid, 600);
        var aunt = house.person("aunt");
        var hers = house.machineOf(aunt, "hers");
        var said = one.used();
        var forged = new Used(said.version(), said.houseId(), said.machineId(), said.signedAt(), List.of(), said.signature());
        assertThat(two.others.hear(forged)).as("changed on the way").isFalse();
        assertThat(two.others.hear(Used.sign(house.id(), SigningKey.generate(), house.clock.now, said.sums()))).as("a stranger").isFalse();
        assertThat(two.others.hear(said)).isTrue();
        assertThat(two.others.hear(said)).as("a copy").isFalse();
        assertThat(two.others.hear(Used.sign(house.id(), hers, house.clock.now, List.of(new Used.Sum(said.sums().get(0).account(), "", kid.id(), said.sums().get(0).day(), 400, 0))))).isTrue();
        assertThat(two.gets(kid, 400).verdict()).as("her machine does not say what the house's kid has used of the house's").isEqualTo(Verdict.ADMIT);
        assertThat(two.gets(kid, 1).why()).isEqualTo(Why.OVER_LIMIT);
    }

    @Test
    void nothing_is_told_of_what_has_no_limit() {
        var me = house.owner();
        house.grant(house.use(kid, "tokens-a-day 1000"));
        assertThat(one.gets(me, 5000).verdict()).isEqualTo(Verdict.ADMIT);
        assertThat(one.gate.used()).isEmpty();
        one.gets(kid, 10);
        assertThat(one.gate.used()).singleElement().extracting(Used.Sum::personId).isEqualTo(kid.id());
    }

    @Test
    void a_manager_who_lends_up_to_an_amount_lends_it_once_and_not_at_each_machine() {
        var lender = house.person("lender");
        house.grant(house.manage(lender, Target.Offers.ofKind(Offer.MODEL)).limited("tokens-a-day 1000"));
        house.add(house.signed(house.use(kid), lender, Duration.ofDays(1)));
        assertThat(one.gets(kid, 800).verdict()).isEqualTo(Verdict.ADMIT);
        two.others.hear(one.used());
        assertThat(two.gets(kid, 201).why()).isEqualTo(Why.OVER_LIMIT);
        assertThat(two.gets(kid, 200).verdict()).isEqualTo(Verdict.ADMIT);
    }

    @Test
    void a_machine_takes_so_many_at_once_and_says_lent_to_the_next() {
        var me = house.owner();
        one.atOnce = 2;
        var first = one.ask(me, 10);
        one.gate.consider(first);
        one.gets(me, 10);
        assertThat(one.gets(me, 10)).isEqualTo(new AdmissionGate.Decision(Verdict.QUEUE, Why.BUSY, "lent"));
        one.gate.finished(first, 10);
        assertThat(one.gets(me, 10).verdict()).isEqualTo(Verdict.ADMIT);
    }

    /** The grant says how long running work gets, and whoever waits is told why it stopped. */
    @Test
    void running_work_has_its_notice_and_is_then_stopped() throws Exception {
        house.grant(house.use(kid).withNotice(Duration.ofMinutes(5)));
        var began = new CountDownLatch(1);
        var stopped = new CountDownLatch(1);
        var door = new LocalDoor(house.id(), one.key, one.gate, id -> Optional.of(one.model), new TaskExecutor() {
            @Override public boolean handles(String t) { return true; }
            @Override public TaskResult execute(Job j) {
                j.onCancel(stopped::countDown);
                began.countDown();
                try { stopped.await(10, TimeUnit.SECONDS); } catch (InterruptedException e) { throw new IllegalStateException(e); }
                return TaskResult.fail("", "cancelled");
            }
        });
        var answer = new AtomicReference<Reply>();
        var asks = new Thread(() -> answer.set(door.answer(one.ask(kid, 10))));
        asks.start();
        assertThat(began.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(door.underway()).singleElement().satisfies(u -> assertThat(u.notice()).isEqualTo(Duration.ofMinutes(5)));
        door.underway().get(0).stop();
        asks.join(5_000);
        assertThat(answer.get().admitted()).isTrue();
        assertThat(answer.get().ok()).isFalse();
        assertThat(answer.get().reason()).isEqualTo(LocalDoor.WANTED_BACK);
        assertThat(door.underway()).isEmpty();
    }
}
