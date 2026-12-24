package org.wyrdsekai.hermod;

import org.junit.jupiter.api.Test;
import org.wyrdsekai.hermod.AdmissionGate.Verdict;
import org.wyrdsekai.hermod.AdmissionGate.Why;
import org.wyrdsekai.hermod.RecordBody.Grant;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** What is left of a grant, counted by the machine that would do the work. It is noon UTC, seven in the morning in this house. */
class TheDoorKeepsToTheLimitsTest {

    private final TestHouse house = new TestHouse();
    private final SigningKey desk = house.machine("desk");
    private final SigningKey box = house.machine("box");
    private final Offer offer = Offer.of(Offer.MODEL, "m");
    private final Offer card = Offer.of(Offer.CARD, "48 GB");
    private final TestHouse.Lender lender = house.lender(box, offer, card);

    private static Task of(long tokens) { return Task.of("inference.chat", Offer.MODEL, "", Map.of(), tokens); }

    private TaskEnvelope ask(SigningKey who, long tokens) { return house.request(of(tokens), who, desk, box, offer); }

    @Test
    void at_once() {
        var kid = house.person("kid", "at-once 2");
        var first = ask(kid, 1);
        assertThat(lender.consider(first).verdict()).isEqualTo(Verdict.ADMIT);
        assertThat(lender.consider(ask(kid, 1)).verdict()).isEqualTo(Verdict.ADMIT);
        assertThat(lender.consider(ask(kid, 1)).why()).isEqualTo(Why.OVER_LIMIT);
        assertThat(lender.consider(ask(house.owner(), 1)).verdict()).as("another person is not held up by it").isEqualTo(Verdict.ADMIT);
        lender.gate.finished(first, -1);
        lender.gate.finished(first, -1);
        assertThat(lender.consider(ask(kid, 1)).verdict()).as("one has ended").isEqualTo(Verdict.ADMIT);
        assertThat(lender.consider(ask(kid, 1)).verdict()).as("and only one").isEqualTo(Verdict.REFUSE);
    }

    @Test
    void the_door_lets_go_when_the_work_ends_well_or_not() {
        var kid = house.person("kid", "at-once 1");
        var door = lender.door(new TaskExecutor() {
            @Override public boolean handles(String t) { return true; }
            @Override public TaskResult execute(Job j) {
                if (j.request().tokenBudget() == 1) throw new IllegalStateException();
                return TaskResult.ok("", "");
            }
        });
        for (long tokens : new long[]{1, 2, 1, 2}) assertThat(door.answer(ask(kid, tokens)).admitted()).isTrue();
    }

    @Test
    void tokens_a_day_and_the_day_is_the_houses_day() {
        var kid = house.person("kid", "tokens-a-day 1000");
        assertThat(lender.consider(ask(kid, 600)).verdict()).isEqualTo(Verdict.ADMIT);
        assertThat(lender.consider(ask(kid, 401)).reason()).isEqualTo("400 tokens are left for today");
        assertThat(lender.consider(ask(kid, 0)).reason()).isEqualTo("a request that is counted in tokens must say how many");
        assertThat(lender.consider(ask(kid, 400)).verdict()).isEqualTo(Verdict.ADMIT);
        house.clock.now = Instant.parse("2026-12-17T04:59:00Z"); // past midnight in UTC, not yet in the house
        assertThat(lender.consider(ask(kid, 1)).verdict()).isEqualTo(Verdict.REFUSE);
        house.clock.now = Instant.parse("2026-12-17T05:01:00Z");
        assertThat(lender.consider(ask(kid, 1000)).verdict()).isEqualTo(Verdict.ADMIT);
    }

    @Test
    void refused_requests_cost_nothing() {
        var kid = house.person("kid", "tokens-a-day 1000");
        lender.offers.set(0, offer.in(OfferState.BUSY));
        assertThat(lender.consider(ask(kid, 1000)).reason()).isEqualTo("busy");
        lender.offers.set(0, offer);
        assertThat(lender.consider(ask(kid, 1000)).verdict()).isEqualTo(Verdict.ADMIT);
    }

    @Test
    void each_grant_is_counted_by_itself_and_one_without_limits_comes_first() {
        var kid = house.person("kid", "tokens-a-day 100");
        house.grant(house.use(kid, "tokens-a-day 50"));
        assertThat(lender.consider(ask(kid, 100)).verdict()).isEqualTo(Verdict.ADMIT);
        assertThat(lender.consider(ask(kid, 51)).verdict()).as("one request, one grant").isEqualTo(Verdict.REFUSE);
        assertThat(lender.consider(ask(kid, 50)).verdict()).isEqualTo(Verdict.ADMIT);
        assertThat(lender.consider(ask(kid, 1)).verdict()).isEqualTo(Verdict.REFUSE);
        house.grant(house.use(kid));
        assertThat(lender.consider(ask(kid, 5000)).verdict()).isEqualTo(Verdict.ADMIT);
    }

    /** Found in review, of version 3's first form: each loan was inside the limits, and nothing added them up. */
    @Test
    void all_that_a_manager_gives_comes_to_no_more_than_they_may_give() {
        var night = house.lenderOn(desk, "tokens-a-day 1000", "at-once 2");
        var one = house.person("one");
        var two = house.person("two");
        for (int i = 0; i < 5; i++) {
            for (var who : List.of(one, two)) house.add(house.signed(house.use(who), night, Duration.ofHours(1)));
            house.clock.pass(Duration.ofMillis(1)); // the same thing at the same moment would be the same act
        }
        var first = ask(one, 400);
        assertThat(lender.consider(first).verdict()).isEqualTo(Verdict.ADMIT);
        assertThat(lender.consider(ask(two, 400)).verdict()).isEqualTo(Verdict.ADMIT);
        assertThat(lender.consider(ask(one, 100)).reason()).isEqualTo("2 at once, and they are running");
        lender.gate.finished(first, -1);
        assertThat(lender.consider(ask(one, 201)).reason()).isEqualTo("200 tokens are left for today");
        assertThat(lender.consider(ask(one, 200)).verdict()).isEqualTo(Verdict.ADMIT);
    }

    @Test
    void a_limit_nobody_counts_lets_nothing_through() {
        var kid = house.person("kid");
        house.grant(house.use(kid, box, card, "hours-a-day 2"));
        assertThat(lender.consider(house.request(of(1), kid, desk, box, card)).reason()).isEqualTo("this machine cannot count 'hours-a-day'");
        house.grant(house.use(kid, box, card));
        assertThat(lender.consider(house.request(of(1), kid, desk, box, card)).verdict()).as("another grant is not spoiled by it").isEqualTo(Verdict.ADMIT);
    }

    @Test
    void an_offer_that_is_lent_takes_only_whom_it_is_kept_for() {
        var me = house.owner();
        var friend = house.person("friend");
        lender.offers.set(0, offer.in(OfferState.LENT));
        assertThat(lender.consider(ask(me, 1)).reason()).isEqualTo("lent");
        house.grant(house.use(friend, box, offer, "at-once 1").holding());
        assertThat(lender.consider(ask(friend, 1)).verdict()).isEqualTo(Verdict.ADMIT);
        assertThat(lender.consider(ask(friend, 1)).why()).as("and with its own limits").isEqualTo(Why.OVER_LIMIT);
        assertThat(lender.consider(ask(me, 1)).verdict()).isEqualTo(Verdict.QUEUE);
    }

    @Test
    void of_two_it_is_promised_to_the_first_has_it() {
        var one = house.person("one");
        var two = house.person("two");
        var now = house.clock.now;
        for (int i = 0; i < 12; i++) { // their ids fall as they fall, so one offer would prove nothing
            var o = Offer.of(Offer.MODEL, "m");
            house.grant(house.use(two, box, o).from(now.minusSeconds(10)).holding());
            house.grant(house.use(one, box, o).from(now.minusSeconds(20)).holding());
            assertThat(house.list.holder(new Thing.OfferOf(house.id(), box.id(), o), now).orElseThrow().grant().who()).isEqualTo(TestHouse.the(one.id()));
            lender.offers.add(o);
            assertThat(lender.consider(house.request(of(1), one, desk, box, o)).verdict()).isEqualTo(Verdict.ADMIT);
            assertThat(lender.consider(house.request(of(1), two, desk, box, o)).reason()).isEqualTo("lent");
        }
    }

    @Test
    void whoever_owns_the_machine_keeps_their_promise_too() {
        var aunt = house.person("aunt");
        var friend = house.person("friend");
        var hers = house.machineOf(aunt, "hers");
        var herOffer = Offer.of(Offer.MODEL, "m");
        var herDoor = house.lender(hers, herOffer);
        assertThat(herDoor.consider(house.request(of(1), aunt, desk, hers, herOffer)).verdict()).isEqualTo(Verdict.ADMIT);
        house.add(house.signed(Grant.of(aunt.id(), TestHouse.the(friend.id()), Target.Offers.one(hers.id(), herOffer.id()), house.clock.now, Grant.USE).holding(), aunt));
        assertThat(herDoor.consider(house.request(of(1), aunt, desk, hers, herOffer)).reason()).isEqualTo("lent");
        assertThat(herDoor.consider(house.request(of(1), friend, desk, hers, herOffer)).verdict()).isEqualTo(Verdict.ADMIT);
    }

    @Test
    void a_grant_whose_hour_it_is_not_does_not_help_one_that_is_used_up() {
        var kid = house.person("kid", "tokens-a-day 10");
        house.grant(house.use(kid).at("daily 16:00-20:00"));
        assertThat(lender.consider(ask(kid, 10)).verdict()).isEqualTo(Verdict.ADMIT);
        assertThat(lender.consider(ask(kid, 1)).reason()).isEqualTo("0 tokens are left for today");
        house.clock.now = Instant.parse("2026-12-16T21:30:00Z");
        assertThat(lender.consider(ask(kid, 1)).verdict()).isEqualTo(Verdict.ADMIT);
    }

    @Test
    void the_machine_has_its_own_ceiling_and_its_own_offers() {
        var me = house.owner();
        assertThat(lender.consider(ask(me, 8193)).why()).isEqualTo(Why.TOO_LARGE);
        assertThat(lender.consider(house.request(of(1), me, desk, box, Offer.of(Offer.MODEL, "m"))).why()).isEqualTo(Why.NO_SUCH_OFFER);
        assertThat(lender.consider(house.request(Task.of("make.coffee", Offer.MODEL, "", Map.of(), 1), me, desk, box, offer)).why()).isEqualTo(Why.NO_SUCH_OFFER);
    }

    @Test
    void a_machine_that_does_not_share_takes_nothing_and_one_that_does_only_for_what_it_may() {
        var me = house.owner();
        house.add(house.signed(new RecordBody.Machine(box.publicKey(), "", "box", house.id(), true, true, true, List.of(Offer.STORAGE), List.of()), house.key));
        assertThat(lender.consider(ask(me, 1)).why()).as("storage only").isEqualTo(Why.NO_SUCH_OFFER);
        house.add(house.signed(house.machineBody(box, "box", true, false), house.key));
        assertThat(lender.consider(ask(me, 1)).why()).as("nothing").isEqualTo(Why.NO_SUCH_OFFER);
    }

    /** The house key signs the machine's record, and must not be able to take somebody's computer with it. */
    @Test
    void a_machine_knows_whose_it_is() {
        var aunt = house.person("aunt");
        var hers = house.machineOf(aunt, "hers");
        var herOffer = Offer.of(Offer.MODEL, "m");
        var herDoor = house.lender(hers, herOffer);
        var me = house.owner();
        house.add(house.signed(house.machineBody(hers, "ours now", true, true), house.key));
        assertThat(herDoor.consider(house.request(of(1), me, desk, hers, herOffer)).reason()).isEqualTo("the house list says this machine is somebody else's than it was told");
        assertThat(house.list.may(aunt.id(), new Thing.OfferOf(aunt.id(), hers.id(), herOffer), Grant.USE, house.clock.now)).isTrue();
    }

    @Test
    void the_work_is_told_which_offer_it_was_let_in_for() {
        var me = house.owner();
        var small = Offer.of(Offer.MODEL, "small");
        lender.offers.add(small);
        var r = house.request(Task.of("inference.chat", Offer.MODEL, "", Map.of("model", "the large one"), 1), me, desk, box, small);
        var answer = lender.door(new TaskExecutor() {
            @Override public boolean handles(String t) { return true; }
            @Override public TaskResult execute(Job j) { return TaskResult.ok("", j.offer().what()); }
        }).answer(r);
        assertThat(answer.output()).isEqualTo("small");
    }
}
