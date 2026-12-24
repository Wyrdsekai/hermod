package org.wyrdsekai.hermod;

import org.junit.jupiter.api.Test;
import org.wyrdsekai.hermod.AdmissionGate.Verdict;
import org.wyrdsekai.hermod.AdmissionGate.Why;
import org.wyrdsekai.hermod.RecordBody.Grant;

import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A machine may say of an offer that it takes a grant of its own. Then a grant for every service of the machine, or
 * for everything, does not open it, though the house's list says that it covers it: only one that names it does, and
 * its hours and limits are the ones that count. It is noon UTC, seven in the morning in this house.
 */
class AnOfferThatTakesAGrantOfItsOwnIsOpenedOnlyByOneThatNamesItTest {

    private final TestHouse house = new TestHouse();
    private final SigningKey desk = house.machine("desk");
    private final SigningKey box = house.machine("box");
    private final Offer narrow = Offer.of(Offer.SERVICE, "narrow");
    private final Offer other = Offer.of(Offer.SERVICE, "other");
    private final TestHouse.Lender lender = house.lender(box, narrow, other);

    private TaskEnvelope ask(SigningKey who, Offer offer) { return house.request(Task.of("inference.chat", Offer.SERVICE, offer.what(), Map.of(), 1), who, desk, box, offer); }

    private Grant given(SigningKey who, Target on) { return Grant.of(house.id(), TestHouse.the(who.id()), on, house.clock.now, Grant.USE); }

    @Test
    void a_grant_for_everything_or_for_every_service_of_the_machine_does_not_open_it_and_one_that_names_it_does() {
        lender.gate.byNameOnly(offer -> offer.what().equals("narrow"));
        var kim = house.person("kim");
        assertThat(lender.consider(ask(kim, narrow)).reason()).isEqualTo("nothing allows you this service");

        house.grant(given(kim, new Target.Everything()));
        house.grant(given(kim, Target.Offers.of(box.id())));
        house.grant(given(kim, Target.Offers.ofKind(Offer.SERVICE)));
        house.grant(given(kim, new Target.Offers(Offer.SERVICE, "other", box.id(), "")));
        var refused = lender.consider(ask(kim, narrow));
        assertThat(refused.why()).isEqualTo(Why.NOT_ALLOWED);
        assertThat(refused.reason()).isEqualTo("this takes a grant of its own, which names it");
        assertThat(lender.consider(ask(kim, other)).verdict()).as("what takes no grant of its own is opened as ever").isEqualTo(Verdict.ADMIT);

        house.grant(given(kim, new Target.Offers(Offer.SERVICE, "narrow", box.id(), "")));
        assertThat(lender.consider(ask(kim, narrow)).verdict()).isEqualTo(Verdict.ADMIT);
        // By what it is, on whichever machine; or as this very offer.
        var lee = house.person("lee");
        house.grant(given(lee, new Target.Offers("", "narrow", "", "")));
        assertThat(lender.consider(ask(lee, narrow)).verdict()).isEqualTo(Verdict.ADMIT);
        var robin = house.person("robin");
        house.grant(given(robin, Target.Offers.one(box.id(), narrow.id())));
        assertThat(lender.consider(ask(robin, narrow)).verdict()).isEqualTo(Verdict.ADMIT);
    }

    @Test
    void the_hours_and_the_limits_that_count_are_those_of_the_grant_that_names_it() {
        lender.gate.byNameOnly(offer -> offer.what().equals("narrow"));
        var kim = house.person("kim");
        house.grant(given(kim, new Target.Everything())); // at any hour, and without limits
        house.grant(given(kim, new Target.Offers(Offer.SERVICE, "narrow", box.id(), "")).at("daily 16:00-20:00").limited("at-once 1"));
        assertThat(lender.consider(ask(kim, narrow)).reason()).as("seven in the morning").isEqualTo("not at this hour");
        house.clock.now = Instant.parse("2026-12-16T22:00:00Z"); // five in the afternoon in the house
        assertThat(lender.consider(ask(kim, narrow)).verdict()).isEqualTo(Verdict.ADMIT);
        assertThat(lender.consider(ask(kim, narrow)).why()).as("one at a time, whatever else they were given").isEqualTo(Why.OVER_LIMIT);
        assertThat(lender.ledger.lines().stream().filter(l -> l.admitted()).map(l -> l.grantId()).distinct()).as("and it is written down under that grant").hasSize(1);
    }

    @Test
    void whoever_may_manage_it_needs_none_and_where_nothing_is_said_every_grant_that_covers_opens() {
        var kim = house.person("kim");
        house.grant(given(kim, new Target.Everything()));
        assertThat(lender.consider(ask(kim, narrow)).verdict()).as("a door that was told nothing counts what the list counts").isEqualTo(Verdict.ADMIT);
        lender.gate.byNameOnly(offer -> offer.what().equals("narrow"));
        assertThat(lender.consider(ask(kim, narrow)).verdict()).isEqualTo(Verdict.REFUSE);
        // Whoever manages the machine's offers could give themselves the grant that names it: they are let in by what they have.
        house.grant(house.manage(kim, Target.Offers.of(box.id())));
        assertThat(lender.consider(ask(kim, narrow)).verdict()).isEqualTo(Verdict.ADMIT);
        // To manage something else is not to manage this.
        var lee = house.person("lee");
        house.grant(given(lee, new Target.Everything()));
        house.grant(house.manage(lee, new Target.Offers(Offer.SERVICE, "other", box.id(), "")));
        assertThat(lender.consider(ask(lee, narrow)).reason()).isEqualTo("this takes a grant of its own, which names it");
    }
}
