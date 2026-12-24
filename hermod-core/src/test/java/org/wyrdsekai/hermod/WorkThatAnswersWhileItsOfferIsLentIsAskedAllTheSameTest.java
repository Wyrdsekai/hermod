package org.wyrdsekai.hermod;

import org.junit.jupiter.api.Test;
import org.wyrdsekai.hermod.AdmissionGate.Verdict;
import org.wyrdsekai.hermod.AdmissionGate.Why;
import org.wyrdsekai.hermod.RecordBody.Grant;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A machine may say of an offer that its work answers also while it is lent: whoever has the thing gives it back
 * through the same door. Then lent puts no request for it off. Nothing else at the door changes for it, and nothing at
 * all for any other offer. It is noon UTC, seven in the morning in this house.
 */
class WorkThatAnswersWhileItsOfferIsLentIsAskedAllTheSameTest {

    private final TestHouse house = new TestHouse();
    private final SigningKey desk = house.machine("desk");
    private final SigningKey tank = house.machine("tank");
    private final Offer thing = Offer.of(Offer.SERVICE, "thing");
    private final Offer other = Offer.of(Offer.SERVICE, "other");
    private final Offer model = Offer.of(Offer.MODEL, "m");
    private final TestHouse.Lender lender = house.lender(tank, thing, other, model);

    private void allRead(OfferState state) { lender.offers.replaceAll(o -> o.in(state)); }

    private void thingAnswersWhileLent() { lender.gate.answersWhileLent(offer -> offer.what().equals("thing")); }

    private static Task task(Offer offer) { return Task.of("inference.chat", offer.kind(), offer.what(), Map.of(), 1); }

    private TaskEnvelope ask(SigningKey who, Offer offer) { return house.request(task(offer), who, desk, tank, offer); }

    private Grant given(SigningKey who, Target on) { return Grant.of(house.id(), TestHouse.the(who.id()), on, house.clock.now, Grant.USE); }

    @Test
    void lent_puts_off_no_request_for_such_an_offer_and_every_request_for_any_other() {
        var kim = house.owner();
        allRead(OfferState.LENT);
        for (var o : List.of(thing, other, model)) {
            assertThat(lender.consider(ask(kim, o))).as("a door that was told nothing: " + o.what()).isEqualTo(new AdmissionGate.Decision(Verdict.QUEUE, Why.BUSY, "lent"));
        }
        thingAnswersWhileLent();
        assertThat(lender.consider(ask(kim, thing)).verdict()).isEqualTo(Verdict.ADMIT);
        for (var o : List.of(other, model)) {
            assertThat(lender.consider(ask(kim, o))).as(o.what()).isEqualTo(new AdmissionGate.Decision(Verdict.QUEUE, Why.BUSY, "lent"));
        }
    }

    @Test
    void any_state_but_free_and_lent_puts_it_off_as_any_other() {
        var kim = house.owner();
        thingAnswersWhileLent();
        for (var state : List.of(OfferState.BUSY, OfferState.COMING_BACK)) {
            allRead(state);
            for (var o : List.of(thing, other)) assertThat(lender.consider(ask(kim, o)).reason()).as(state + " " + o.what()).isEqualTo("busy");
        }
        allRead(OfferState.FREE);
        for (var o : List.of(thing, other)) assertThat(lender.consider(ask(kim, o)).verdict()).as(o.what()).isEqualTo(Verdict.ADMIT);
    }

    @Test
    void who_asks_by_which_grant_when_and_how_often_is_checked_as_for_any_offer() {
        thingAnswersWhileLent();
        lender.gate.byNameOnly(offer -> offer.what().equals("thing"));
        allRead(OfferState.LENT);
        var kim = house.person("kim");
        assertThat(lender.consider(ask(kim, thing)).reason()).isEqualTo("nothing allows you this service");
        house.grant(given(kim, new Target.Everything()));
        assertThat(lender.consider(ask(kim, thing)).reason()).isEqualTo("this takes a grant of its own, which names it");
        house.grant(given(kim, new Target.Offers(Offer.SERVICE, "thing", tank.id(), "")).limited("at-once 1"));
        var once = ask(kim, thing);
        assertThat(lender.consider(once).verdict()).isEqualTo(Verdict.ADMIT);
        assertThat(lender.consider(once).why()).isEqualTo(Why.SEEN_BEFORE);
        assertThat(lender.consider(ask(kim, thing)).why()).isEqualTo(Why.OVER_LIMIT);

        var lee = house.person("lee");
        house.grant(given(lee, new Target.Offers(Offer.SERVICE, "thing", tank.id(), "")).at("daily 16:00-20:00"));
        assertThat(lender.consider(ask(lee, thing)).reason()).isEqualTo("not at this hour");
        var old = ask(lee, thing);
        house.clock.pass(Duration.ofMinutes(5));
        assertThat(lender.consider(old).why()).isEqualTo(Why.BAD_TIME);
    }

    @Test
    void where_a_grant_keeps_it_for_somebody_still_only_that_one_will_do() {
        thingAnswersWhileLent();
        allRead(OfferState.LENT);
        var kim = house.owner();
        var lee = house.person("lee");
        house.grant(house.use(lee, tank, thing).holding());
        assertThat(lender.consider(ask(kim, thing)).reason()).isEqualTo("lent");
        assertThat(lender.consider(ask(lee, thing)).verdict()).isEqualTo(Verdict.ADMIT);
    }

    @Test
    void whoever_asks_sends_to_an_offer_that_reads_lent_and_to_none_that_is_busy_and_to_a_free_one_first() {
        var kim = house.owner();
        thingAnswersWhileLent();
        allRead(OfferState.LENT);
        var table = new OfferTable(house.list);
        var router = new DefaultRouter(table, house.clock);
        var door = lender.door(TestHouse.echo("it is in use"));
        var knocks = new java.util.ArrayList<String>();
        var mesh = new Mesh(house.list, router, id -> e -> { knocks.add(e.offerId()); return door.knock(e); },
            (t, to) -> TaskEnvelope.seal(t, house.id(), kim.id(), kim, desk, to.machineId(), to.offer().id(), house.clock.now), house.clock);

        table.hear(house.announcement(tank, thing.in(OfferState.LENT), other.in(OfferState.LENT)), house.clock.now);
        assertThat(mesh.submit(task(thing)).output()).as("the work itself answered").isEqualTo("it is in use");
        assertThat(mesh.submit(task(other)).error()).as("sent as ever, and put off as ever").isEqualTo("all declined: tank: lent");
        assertThat(knocks).containsExactly(thing.id(), other.id());

        house.clock.pass(Duration.ofSeconds(1));
        table.hear(house.announcement(tank, thing.in(OfferState.BUSY), other.in(OfferState.COMING_BACK)), house.clock.now);
        for (var o : List.of(thing, other)) assertThat(mesh.submit(task(o)).error()).startsWith("no machine offers");
        assertThat(knocks).as("nothing was sent").hasSize(2);

        house.clock.pass(Duration.ofSeconds(1));
        table.hear(house.announcement(tank, thing.in(OfferState.LENT), other), house.clock.now);
        assertThat(router.candidates(Task.of("inference.chat", Offer.SERVICE, "", Map.of(), 1)).stream().map(l -> l.offer().what())).as("where none is named").containsExactly("other", "thing");
    }
}
