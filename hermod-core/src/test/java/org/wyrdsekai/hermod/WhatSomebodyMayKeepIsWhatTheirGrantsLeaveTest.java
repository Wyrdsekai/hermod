package org.wyrdsekai.hermod;

import org.junit.jupiter.api.Test;
import org.wyrdsekai.hermod.RecordBody.Grant;

import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Bytes are counted for as long as they are kept, on the machine that keeps them. */
class WhatSomebodyMayKeepIsWhatTheirGrantsLeaveTest {

    private final TestHouse house = new TestHouse();
    private final SigningKey tank = house.machine("tank");
    private final Offer space = Offer.of(Offer.STORAGE, "space");
    private final Thing.OfferOf thing = new Thing.OfferOf(house.id(), tank.id(), space);
    private final Who.Group friends = new Who.Group(house.group("friends"));

    private long may(SigningKey who, Map<SigningKey, Long> kept) {
        var byId = new java.util.HashMap<String, Long>();
        kept.forEach((k, n) -> byId.put(k.id(), n));
        return house.list.mayKeep(who.id(), thing, byId, house.clock.now);
    }

    private Grant onTank(Who who, String... limits) { return Grant.of(house.id(), who, new Target.Offers(Offer.STORAGE, "", tank.id(), ""), house.clock.now, Grant.USE).limited(limits); }

    private SigningKey friend(String name) {
        var k = house.person(name);
        house.join(house.group("friends"), k, house.key);
        return k;
    }

    @Test
    void nothing_without_a_grant_and_all_there_is_without_a_limit() {
        assertThat(may(house.person("kid"), Map.of())).isZero();
        assertThat(may(house.owner(), Map.of())).isEqualTo(Long.MAX_VALUE);
        assertThat(may(SigningKey.generate(), Map.of())).as("somebody who is not in the house").isZero();
    }

    @Test
    void what_several_grants_allow_adds_up_and_one_for_each_is_not_touched_by_the_others() {
        var kid = friend("kid");
        var lee = friend("lee");
        house.grant(onTank(friends, "bytes 100"));
        assertThat(may(kid, Map.of(lee, 90L, kid, 40L))).isEqualTo(100);
        var more = house.grant(onTank(TestHouse.the(kid.id()), "bytes 500"));
        assertThat(may(kid, Map.of(lee, 90L))).isEqualTo(600);
        house.revoke(more);
        assertThat(may(kid, Map.of(kid, 590L))).as("what is taken back is gone, whatever is there already").isEqualTo(100);
        house.grant(onTank(TestHouse.the(kid.id())));
        assertThat(may(kid, Map.of())).isEqualTo(Long.MAX_VALUE);
    }

    @Test
    void one_for_all_together_leaves_what_the_others_have_not_taken() {
        var kid = friend("kid");
        var lee = friend("lee");
        var stranger = house.person("stranger");
        house.grant(onTank(friends).limitedTogether("bytes 100"));
        assertThat(may(kid, Map.of(kid, 20L, lee, 70L, stranger, 1000L))).isEqualTo(30);
        assertThat(may(kid, Map.of(lee, 170L))).isZero();
    }

    @Test
    void a_manager_gives_away_no_more_than_they_have() {
        var night = house.person("night");
        house.grant(house.manage(night, new Target.Offers(Offer.STORAGE, "", tank.id(), "")).limited("bytes 1000").givingAtMost(Duration.ofHours(24)));
        var one = house.person("one");
        var two = house.person("two");
        for (var who : java.util.List.of(one, two)) house.add(house.signed(onTank(TestHouse.the(who.id()), "bytes 800"), night, Duration.ofHours(1)));
        assertThat(may(one, Map.of())).isEqualTo(800);
        assertThat(may(one, Map.of(two, 700L))).isEqualTo(300);
        var theirs = house.person("theirs");
        house.grant(onTank(TestHouse.the(theirs.id())));
        assertThat(may(one, Map.of(theirs, 5000L))).as("what somebody has by the owner's word is none of it").isEqualTo(800);
    }

    @Test
    void a_limit_for_more_than_one_machine_leaves_nothing_because_nobody_could_count_it() {
        var kid = house.person("kid");
        house.grant(Grant.of(house.id(), TestHouse.the(kid.id()), Target.Offers.ofKind(Offer.STORAGE), house.clock.now, Grant.USE).limited("bytes 100"));
        assertThat(may(kid, Map.of())).isZero();
        house.grant(house.use(kid, tank, space, "bytes 70"));
        assertThat(may(kid, Map.of())).as("another is not spoiled by it").isEqualTo(70);
    }

    @Test
    void the_door_lets_a_limit_in_bytes_through_only_to_work_that_counts_it() {
        var kid = house.person("kid");
        house.grant(house.use(kid, tank, space, "bytes 70"));
        var desk = house.machine("desk");
        for (var counts : new boolean[]{false, true}) {
            var gate = new LocalAdmissionGate(house.list, tank.id(), house.id(), id -> java.util.Optional.of(space), t -> true, 1, new DoorLedger.InMemory(), house.clock, (o, running) -> true, Elsewhere.NOTHING, unit -> counts && unit.equals(Limit.BYTES));
            house.clock.pass(Duration.ofMinutes(1));
            var d = gate.consider(house.request(Task.of("hermod.keep.open", Offer.STORAGE, "", Map.of(), 1), kid, desk, tank, space));
            assertThat(d.verdict()).isEqualTo(counts ? AdmissionGate.Verdict.ADMIT : AdmissionGate.Verdict.REFUSE);
            if (!counts) assertThat(d.reason()).isEqualTo("this machine cannot count 'bytes'");
        }
    }
}
