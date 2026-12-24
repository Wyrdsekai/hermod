package org.wyrdsekai.hermod;

import org.junit.jupiter.api.Test;
import org.wyrdsekai.hermod.HouseList.Outcome;
import org.wyrdsekai.hermod.RecordBody.Grant;
import org.wyrdsekai.hermod.RecordBody.Membership;
import org.wyrdsekai.hermod.RecordBody.Person;
import org.wyrdsekai.hermod.RecordBody.Revocation;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 0.2.0 had no way to revoke anything. */
class WhatWasTakenAwayStaysAwayTest {

    private final TestHouse house = new TestHouse();
    private final SigningKey desk = house.machine("desk");
    private final SigningKey hub = house.machine("hub");
    private final SigningKey box = house.machine("box");
    private final SigningKey me = house.owner();
    private final SigningKey friend = house.person("friend");
    private final Offer offer = Offer.of(Offer.MODEL, "m");
    private final Thing.OfferOf theOffer = new Thing.OfferOf(house.id(), box.id(), offer);

    private boolean uses(SigningKey who) { return house.list.may(who.id(), theOffer, Grant.USE, house.clock.now); }

    private SigningKey admin(String name) {
        var k = house.person(name);
        house.grant(house.manage(k, new Target.Everything()));
        return k;
    }

    // ── machines ──

    @Test
    void a_revoked_machine_that_announces_again_is_not_heard_and_not_listed() {
        var table = new OfferTable(house.list);
        table.hear(house.announcement(hub, offer), house.clock.now);
        assertThat(table.snapshot(house.clock.now)).hasSize(1);
        house.revoke(RecordBody.MACHINE, hub.id());
        assertThat(table.snapshot(house.clock.now)).as("at once, not after ninety seconds").isEmpty();
        house.clock.pass(Duration.ofSeconds(1));
        assertThat(table.hear(house.announcement(hub, offer), house.clock.now).reason()).isEqualTo("the machine does not count: it was revoked");
    }

    @Test
    void its_requests_are_refused_and_its_own_door_takes_none() {
        var boxLends = house.lender(box, offer);
        var hubLends = house.lender(hub, offer);
        house.revoke(RecordBody.MACHINE, hub.id());
        assertThat(boxLends.consider(house.request(TestHouse.chat(), me, hub, box, offer)).reason()).contains("it was revoked");
        assertThat(hubLends.consider(house.request(TestHouse.chat(), me, desk, hub, offer)).reason()).isEqualTo("this machine does not count: it was revoked");
    }

    @Test
    void it_can_be_approved_again_with_the_same_key() {
        house.revoke(RecordBody.MACHINE, hub.id());
        assertThat(house.list.machine(hub.id(), house.clock.now).good()).isFalse();
        house.add(house.signed(house.machineBody(hub, "hub", true, true), house.key)); // at the same moment
        assertThat(house.list.machine(hub.id(), house.clock.now).good()).isTrue();
        house.revoke(RecordBody.MACHINE, hub.id());
        assertThat(house.list.machine(hub.id(), house.clock.now).problem()).as("and revoked again").isEqualTo("it was revoked");
    }

    @Test
    void a_revoked_key_never_comes_back() {
        house.revokeKey(hub);
        for (var later : List.of(Duration.ZERO, Duration.ofDays(1), Duration.ofDays(800))) {
            house.clock.pass(later);
            house.add(house.signed(house.machineBody(hub, "hub", true, true), house.key));
            assertThat(house.list.machine(hub.id(), house.clock.now).problem()).as("after " + later).isEqualTo("its key was revoked");
        }
    }

    @Test
    void the_order_in_which_they_arrive_does_not_matter() {
        var approval = house.signed(house.machineBody(SigningKey.generate(), "new", true, true), house.key);
        house.clock.pass(Duration.ofSeconds(1));
        house.revoke(RecordBody.MACHINE, approval.id());
        house.add(approval); // the older approval arrives after the revocation
        assertThat(house.list.machine(approval.id(), house.clock.now).problem()).isEqualTo("it was revoked");
    }

    // ── acts ──

    @Test
    void an_act_is_revoked_for_good_whichever_clock_was_ahead() {
        var g = HouseRecord.sign(house.use(friend), house.id(), house.key, house.clock.now.plus(Duration.ofMinutes(4)), house.clock.now, Duration.ofDays(30));
        house.add(g);
        var v = HouseRecord.sign(Revocation.of(g), house.id(), house.key, house.clock.now, house.clock.now, Protocol.LONGEST_RECORD); // dated before it
        house.add(v);
        assertThat(uses(friend)).isFalse();
        house.add(house.signed(house.use(friend), house.key));
        assertThat(uses(friend)).as("the same thing, given again, is another act").isTrue();
    }

    @Test
    void whoever_gave_it_takes_it_back_from_whichever_key() {
        var admin = admin("admin");
        var phone = house.furtherKeyOf(admin);
        var g = house.add(house.signed(house.use(friend), admin, Duration.ofDays(1)));
        assertThat(uses(friend)).isTrue();
        house.add(house.signed(Revocation.of(g), phone));
        assertThat(uses(friend)).isFalse();
    }

    @Test
    void and_so_does_the_house_key_but_no_other_manager() {
        var one = admin("one");
        var two = admin("two");
        var g = house.add(house.signed(house.use(friend), one, Duration.ofDays(1)));
        var byHouse = house.grant(house.use(friend));
        assertThat(house.refusal(house.signed(Revocation.of(g), two))).isEqualTo("only whoever gave it, or whose it is, can take it back");
        assertThat(house.refusal(house.signed(Revocation.of(byHouse), two))).isEqualTo("only whoever gave it, or whose it is, can take it back");
        assertThat(house.refusal(house.signed(Revocation.of(g), friend))).isEqualTo("only whoever gave it, or whose it is, can take it back");
        house.revoke(g);
        house.revoke(byHouse);
        assertThat(uses(friend)).isFalse();
    }

    @Test
    void and_whose_it_is_whoever_gave_it_for_them() {
        var helper = house.person("helper");
        house.add(house.signed(Grant.of(friend.id(), TestHouse.the(helper.id()), new Target.Data("photos"), house.clock.now, Grant.MANAGE), friend));
        var g = house.add(house.signed(Grant.of(friend.id(), TestHouse.the(me.id()), new Target.Data("photos"), house.clock.now, Grant.READ), helper));
        var photos = new Thing.Data(TestHouse.photosOf(friend));
        assertThat(house.list.may(me.id(), photos, Grant.READ, house.clock.now)).isTrue();
        house.add(house.signed(Revocation.of(g), friend));
        assertThat(house.list.may(me.id(), photos, Grant.READ, house.clock.now)).isFalse();
    }

    /** Taking away must not depend on somebody staying: it would all come back by itself. */
    @Test
    void what_they_took_back_stays_so_when_they_leave_and_return() {
        var helper = house.person("helper");
        house.add(house.signed(Grant.of(friend.id(), TestHouse.the(helper.id()), new Target.Data("photos"), house.clock.now, Grant.MANAGE), friend));
        var g = house.add(house.signed(Grant.of(friend.id(), TestHouse.the(me.id()), new Target.Data("photos"), house.clock.now, Grant.READ), friend));
        house.add(house.signed(Revocation.of(g), friend));
        house.revoke(RecordBody.PERSON, friend.id());
        house.add(house.signed(new Person(friend.publicKey(), "friend"), house.key));
        assertThat(house.problem(g)).isEqualTo("it was revoked");
    }

    /** Found in review: revocations by a revoked key still counted, so whoever stole it could go on taking things away for ever. */
    @Test
    void a_stolen_key_takes_nothing_away_once_it_is_revoked() {
        var admin = admin("admin");
        var phone = house.furtherKeyOf(admin);
        var loan = house.add(house.signed(house.use(friend), admin, Duration.ofDays(30)));
        var share = house.add(house.signed(Grant.of(admin.id(), TestHouse.the(friend.id()), new Target.Data("photos"), house.clock.now, Grant.READ), admin));
        house.add(house.signed(Revocation.of(share), phone)); // the thief, before anybody noticed
        assertThat(house.problem(share)).isEqualTo("it was revoked");
        house.revokeKey(phone);
        assertThat(house.problem(share)).as("undone with the key").isEmpty();
        for (var r : List.of(loan, share)) {
            var byThief = house.dated(Revocation.of(r), phone, house.clock.now, house.clock.now, Protocol.LONGEST_RECORD);
            assertThat(house.refusal(byThief)).startsWith("the key that signed it was revoked");
            assertThat(house.problem(r)).isEmpty();
        }
    }

    /** The other side of it: what was honestly taken back with that key must be taken back again, and somebody has to say what. */
    @Test
    void whoever_revokes_a_key_is_told_what_would_come_back() {
        var admin = admin("admin");
        var phone = house.furtherKeyOf(admin);
        var loan = house.add(house.signed(house.use(friend), admin, Duration.ofDays(30)));
        var share = house.add(house.signed(Grant.of(admin.id(), TestHouse.the(friend.id()), new Target.Data("photos"), house.clock.now, Grant.READ), admin));
        var old = house.add(house.signed(house.use(me), admin, Duration.ofHours(1)));
        for (var r : List.of(loan, share, old)) house.add(house.signed(Revocation.of(r), phone));
        house.clock.pass(Duration.ofHours(2));
        var back = house.list.takenBackWith(phone.id(), house.clock.now);
        assertThat(back).as("what has ended does not come back").containsExactlyInAnyOrder(Revocation.of(loan), Revocation.of(share));
        house.add(house.signed(Revocation.of(loan), house.key));
        house.add(house.signed(Revocation.of(share), admin));
        house.revokeKey(phone);
        assertThat(house.problem(loan)).isEqualTo("it was revoked");
        assertThat(house.problem(share)).isEqualTo("it was revoked");
    }

    @Test
    void a_phone_that_was_given_away_takes_nothing_back_either() {
        var phone = SigningKey.generate();
        var isTheirs = house.add(house.signed(RecordBody.OwnKey.of(phone, friend.id(), "phone"), friend));
        var share = house.add(house.signed(Grant.of(friend.id(), TestHouse.the(me.id()), new Target.Data("photos"), house.clock.now, Grant.READ), friend));
        house.add(house.signed(Revocation.of(isTheirs), friend));
        assertThat(house.refusal(house.signed(Revocation.of(share), phone))).startsWith("only whoever gave it, or whose it is, can take it back");
    }

    /** Found in review: a phone whose record had simply run out could still take things back. */
    @Test
    void a_key_takes_back_only_while_it_is_theirs_and_that_goes_on_standing() {
        var phone = SigningKey.generate();
        house.add(house.signed(RecordBody.OwnKey.of(phone, friend.id(), "phone"), friend, Duration.ofDays(1)));
        var one = house.add(house.signed(Grant.of(friend.id(), TestHouse.the(me.id()), new Target.Data("photos"), house.clock.now, Grant.READ), friend));
        var two = house.add(house.signed(Grant.of(friend.id(), TestHouse.the(me.id()), new Target.Data("journal"), house.clock.now, Grant.READ), friend));
        house.add(house.signed(Revocation.of(one), phone));
        house.clock.pass(Duration.ofDays(3)); // nobody took the phone back; its record ran out
        assertThat(house.refusal(house.signed(Revocation.of(two), phone))).startsWith("only whoever gave it, or whose it is, can take it back");
        assertThat(house.problem(two)).isEmpty();
        assertThat(house.problem(one)).as("what it took back in its time stays so").isEqualTo("it was revoked");
    }

    @Test
    void what_a_managers_phone_gave_ends_when_its_record_runs_out() {
        var admin = admin("admin");
        var phone = SigningKey.generate();
        var isTheirs = house.add(house.signed(RecordBody.OwnKey.of(phone, admin.id(), "phone"), admin, Duration.ofDays(1)));
        var loan = house.add(house.signed(house.use(friend), phone, Duration.ofDays(30)));
        assertThat(uses(friend)).isTrue();
        house.clock.pass(Duration.ofDays(2));
        assertThat(house.problem(loan)).isEqualTo("its signer may not give this");
        assertThat(uses(friend)).isFalse();
        house.add(house.list.renew(isTheirs, RecordBody.OwnKey.of(phone, admin.id(), "phone"), admin, Duration.ofDays(90), house.clock.now));
        assertThat(uses(friend)).as("and goes on when it is renewed").isTrue();
    }

    /** Found in review: what a stolen phone had signed went on filling its person's room after they had given it up. */
    @Test
    void what_a_key_signed_goes_when_its_person_gives_it_up() {
        var phone = house.furtherKeyOf(friend);
        var t = house.clock.now;
        house.clock.pass(Duration.ofDays(1));
        for (int i = 0; i < Protocol.MOST_RECORDS_OF_ONE; i++) {
            house.list.add(house.dated(TestHouse.in(new GroupName(friend.id(), "g" + i), me.id()), phone, t.plusMillis(i), t, TestHouse.YEAR), house.clock.now);
        }
        assertThat(house.list.isMember(me.id(), new GroupName(friend.id(), "g7"), house.clock.now)).isTrue();
        house.giveUp(phone, friend);
        assertThat(house.list.isMember(me.id(), new GroupName(friend.id(), "g7"), house.clock.now)).isFalse();
        assertThat(house.list.digest(house.clock.now).keySet()).noneMatch(name -> name.contains(phone.id()));
        for (int i = 0; i < Protocol.MOST_RECORDS_OF_ONE; i++) { // and their room is all theirs again
            house.add(house.dated(TestHouse.in(new GroupName(friend.id(), "h" + i), me.id()), friend, house.clock.now.plusMillis(i), house.clock.now, TestHouse.YEAR));
        }
    }

    /** Found in review: to add a phone again moved the moment from which it was theirs, and what it had taken back came back. */
    @Test
    void what_a_phone_took_back_stays_so_when_the_phone_is_added_again_after_its_record_ended() {
        for (boolean late : List.of(false, true)) {
            var phone = SigningKey.generate();
            var isTheirs = house.add(house.signed(RecordBody.OwnKey.of(phone, friend.id(), "phone"), friend, Duration.ofDays(1)));
            var share = house.add(house.signed(Grant.of(friend.id(), TestHouse.the(me.id()), new Target.Data("photos"), house.clock.now, Grant.READ), friend));
            var club = house.add(house.signed(TestHouse.in(new GroupName(friend.id(), "club"), me.id()), phone));
            house.add(house.signed(Revocation.of(share), phone));
            house.clock.pass(Duration.ofDays(40));
            assertThat(house.problem(share)).isEqualTo("it was revoked");
            var again = RecordBody.OwnKey.of(phone, friend.id(), "phone");
            house.add(late ? house.list.renew(isTheirs, again, friend, Duration.ofDays(90), house.clock.now) : house.signed(again, friend));
            assertThat(house.problem(share)).isEqualTo("it was revoked");
            assertThat(house.problem(club)).as("but what it gave then is over: that was a new beginning").isNotEmpty();
            house.clock.pass(Duration.ofDays(1));
        }
    }

    @Test
    void whoever_gave_a_phone_away_has_no_say_in_what_its_new_owner_does_with_it() {
        var after = house.person("after");
        var phone = house.furtherKeyOf(friend);
        var club = new GroupName(friend.id(), "club");
        var hers = house.add(house.signed(TestHouse.in(club, me.id()), phone));
        house.clock.pass(Duration.ofMinutes(1));
        house.giveUp(phone, friend);
        assertThat(house.problem(hers)).isNotEmpty();
        house.clock.pass(Duration.ofDays(200));
        house.add(house.signed(RecordBody.OwnKey.of(phone, after.id(), "phone"), after));
        var share = house.add(house.signed(Grant.of(after.id(), TestHouse.the(me.id()), new Target.Data("photos"), house.clock.now, Grant.READ), phone));
        assertThat(house.refusal(house.signed(Revocation.of(share), friend))).startsWith("only whoever gave it, or whose it is, can take it back");
        assertThat(house.problem(share)).isEmpty();
        var now = house.clock.now;
        assertThat(house.refusal(HouseRecord.sign(TestHouse.in(club, after.id()), house.id(), friend.id(), phone, now, now, Duration.ofDays(1)))).as("nor the other way round").isEqualTo("its signer may not give this");
        for (int i = 0; i < Protocol.MOST_RECORDS_OF_ONE; i++) house.list.add(house.dated(TestHouse.in(new GroupName(after.id(), "g" + i), me.id()), phone, now.plusMillis(i), now, Duration.ofDays(30)), now);
        assertThat(house.refusal(house.signed(TestHouse.in(club, me.id()), friend))).as("and it takes no room from them").isEmpty();
    }

    /** A further key is remembered after its record has ended. What took it back must be remembered as long, or it would speak again. */
    @Test
    void a_phone_that_was_given_up_stays_so_after_its_record_would_have_ended() {
        var phone = SigningKey.generate();
        house.add(house.signed(RecordBody.OwnKey.of(phone, friend.id(), "phone"), friend, Protocol.LONGEST_RECORD));
        house.clock.pass(Duration.ofDays(10));
        house.giveUp(phone, friend);
        house.clock.pass(Duration.ofDays(355));
        house.add(house.signed(new Person(friend.publicKey(), "friend"), house.key));
        var share = house.add(house.signed(Grant.of(friend.id(), TestHouse.the(me.id()), new Target.Data("photos"), house.clock.now, Grant.READ), friend, Protocol.LONGEST_RECORD));
        var dated = house.clock.now.plus(Duration.ofHours(1));
        for (int days : List.of(5, 45, 250)) { // when what gave it up would have ended like anything else, and long after
            house.clock.pass(Duration.ofDays(days));
            assertThat(house.refusal(house.dated(Revocation.of(share), phone, dated, dated, Protocol.LONGEST_RECORD))).startsWith("only whoever gave it, or whose it is, can take it back");
            assertThat(house.problem(share)).isEmpty();
        }
    }

    @Test
    void giving_a_phone_up_takes_back_every_record_that_says_it_is_theirs() {
        var phone = SigningKey.generate();
        var first = house.add(house.signed(RecordBody.OwnKey.of(phone, friend.id(), "phone"), friend, Duration.ofDays(30)));
        house.clock.pass(Duration.ofDays(20));
        var club = house.add(house.signed(TestHouse.in(new GroupName(friend.id(), "club"), me.id()), phone));
        house.add(house.list.renew(first, RecordBody.OwnKey.of(phone, friend.id(), "phone"), friend, Duration.ofDays(60), house.clock.now));
        house.clock.pass(Duration.ofDays(15));
        assertThat(house.problem(club)).as("renewed, so it goes on").isEmpty();
        assertThat(house.list.givingUp(friend.id(), phone.id(), house.clock.now)).as("the one that was renewed is not needed any more").hasSize(1);
        house.clock.pass(Duration.ofDays(60));
        house.add(house.signed(RecordBody.OwnKey.of(phone, friend.id(), "phone"), friend, Duration.ofDays(30))); // and a new beginning
        assertThat(house.list.givingUp(friend.id(), phone.id(), house.clock.now)).hasSize(2);
        house.giveUp(phone, friend);
        assertThat(house.list.keyOf(friend.id(), phone.id(), house.clock.now)).isEmpty();
        assertThat(house.problem(club)).isNotEmpty();
        assertThat(house.list.givingUp(friend.id(), phone.id(), house.clock.now)).as("nothing more to give up").isEmpty();
        house.list.add(first, house.clock.now); // a machine that was off still has the one that was renewed
        assertThat(house.list.givingUp(friend.id(), phone.id(), house.clock.now)).isEmpty();
        assertThat(house.list.keyOf(friend.id(), phone.id(), house.clock.now)).isEmpty();
    }

    @Test
    void a_further_key_takes_away_no_keys() {
        var phone = SigningKey.generate();
        var tablet = SigningKey.generate();
        house.add(house.signed(RecordBody.OwnKey.of(phone, friend.id(), "phone"), friend));
        var theTablet = house.add(house.signed(RecordBody.OwnKey.of(tablet, friend.id(), "tablet"), friend));
        assertThat(house.refusal(house.signed(Revocation.of(theTablet), phone))).startsWith("only whoever gave it, or whose it is, can take it back");
        house.add(house.signed(Revocation.of(theTablet), friend));
        assertThat(house.list.keyOf(friend.id(), tablet.id(), house.clock.now)).isEmpty();
    }

    @Test
    void the_house_key_has_no_say_in_what_people_give_of_their_own() {
        var aunt = house.person("aunt");
        var hers = house.machineOf(aunt, "hers");
        var g = house.add(house.signed(Grant.of(aunt.id(), TestHouse.the(friend.id()), Target.Offers.ofKind(Offer.MODEL), house.clock.now, Grant.USE), aunt));
        var m = house.add(house.signed(TestHouse.in(new GroupName(aunt.id(), "friends"), friend.id()), aunt));
        house.revoke(g);
        house.revoke(m);
        assertThat(house.problem(g) + house.problem(m)).isEmpty();
        assertThat(house.list.may(friend.id(), new Thing.OfferOf(aunt.id(), hers.id(), offer), Grant.USE, house.clock.now)).isTrue();
    }

    // ── who is out is out ──

    /** Found in review: an admin could let in again whom the house key had just put out, and even by accident, months later. */
    @Test
    void whom_the_house_key_put_out_only_the_house_key_lets_in_again() {
        var admin = admin("admin");
        var guest = SigningKey.generate();
        house.add(house.signed(new Person(guest.publicKey(), "guest"), admin));
        house.revoke(RecordBody.PERSON, guest.id());
        house.clock.pass(Duration.ofMinutes(1));
        house.add(house.signed(new Person(guest.publicKey(), "guest"), admin));
        assertThat(house.list.person(guest.id(), house.clock.now).problem()).isEqualTo("it was revoked");
        house.add(house.signed(new Person(guest.publicKey(), "guest"), house.key));
        assertThat(house.list.person(guest.id(), house.clock.now).good()).isTrue();
    }

    @Test
    void and_that_does_not_wear_off_when_the_house_forgets_what_it_once_said() {
        var kid = house.person("kid");
        house.clock.pass(Duration.ofDays(300));
        var admin = admin("admin");
        house.revoke(RecordBody.PERSON, kid.id());
        house.clock.pass(Duration.ofMinutes(1));
        house.add(house.signed(new Person(kid.publicKey(), "kid"), admin));
        for (int month = 0; month < 11; month++) {
            house.clock.pass(Duration.ofDays(30));
            house.list.digest(house.clock.now);
            assertThat(house.list.person(kid.id(), house.clock.now).good()).as("month %d", month).isFalse();
        }
    }

    @Test
    void nobody_takes_back_in_the_name_of_a_key_they_only_claim() {
        var admin = admin("admin");
        var phone = house.furtherKeyOf(admin);
        var g = house.add(house.signed(house.use(friend), phone, Duration.ofDays(1)));
        house.list.add(house.signed(new RecordBody.OwnKey(phone.publicKey(), "mine", new byte[64]), friend), house.clock.now);
        assertThat(house.refusal(house.signed(Revocation.of(g), friend))).isEqualTo("only whoever gave it, or whose it is, can take it back");
    }

    // ── managers ──

    @Test
    void what_a_stolen_key_gave_is_void_whatever_date_it_wrote() {
        var admin = admin("admin");
        var before = house.add(house.signed(house.use(friend), admin, Duration.ofHours(1)));
        assertThat(uses(friend)).isTrue();
        house.revokeKey(admin);
        assertThat(uses(friend)).isFalse();
        assertThat(house.list.records(house.clock.now)).as("what it filled the list with is gone").noneMatch(r -> r.signerId().equals(admin.id()));
        for (var at : List.of(before.signedAt().minus(Duration.ofHours(1)), house.clock.now, house.clock.now.plus(Duration.ofMinutes(4)))) {
            assertThat(house.refusal(HouseRecord.sign(house.use(friend), house.id(), admin, at, at, Duration.ofHours(2)))).startsWith("the key that signed it was revoked");
        }
    }

    /** Found in review, of version 3's first form: what somebody signed while they were out came good when they were let in again. */
    @Test
    void a_manager_who_was_out_for_a_while_starts_anew() {
        for (var out : List.of("person", "machine", "manage", "membership")) {
            var house = new TestHouse();
            var hub = house.machine("hub");
            var friend = house.person("friend");
            var lender = SigningKey.generate();
            house.add(house.signed(new Person(lender.publicKey(), "lender", hub.id()), house.key));
            var group = house.group("lenders");
            var manage = house.grant(Grant.of(house.id(), new Who.Group(group), new Target.Everything(), house.clock.now, Grant.MANAGE));
            var member = house.join(group, lender, house.key);
            var before = house.add(house.signed(house.use(friend), lender, Duration.ofHours(20)));
            house.clock.pass(Duration.ofSeconds(1));
            switch (out) {
                case "person" -> house.revoke(RecordBody.PERSON, lender.id());
                case "machine" -> house.revoke(RecordBody.MACHINE, hub.id());
                case "manage" -> house.revoke(manage);
                default -> house.revoke(member);
            }
            assertThat(house.problem(before)).as(out).startsWith("its signer may not give this");
            house.clock.pass(Duration.ofSeconds(1));
            var during = HouseRecord.sign(house.use(friend), house.id(), lender, house.clock.now, house.clock.now, Duration.ofHours(20));
            assertThat(house.list.add(during, house.clock.now).outcome()).as(out).isEqualTo(Outcome.REFUSED);
            house.clock.pass(Duration.ofMinutes(1));
            switch (out) {
                case "person" -> house.add(house.signed(new Person(lender.publicKey(), "lender", hub.id()), house.key));
                case "machine" -> house.add(house.signed(house.machineBody(hub, "hub", true, true), house.key));
                case "manage" -> house.grant(Grant.of(house.id(), new Who.Group(group), new Target.Everything(), house.clock.now, Grant.MANAGE));
                default -> house.join(group, lender, house.key);
            }
            assertThat(house.list.add(during, house.clock.now).outcome()).as(out + ", what they signed meanwhile").isEqualTo(Outcome.REFUSED);
            assertThat(house.problem(before)).as(out + ", and before").isNotEmpty();
            var after = house.add(house.signed(house.use(friend), lender, Duration.ofHours(1)));
            assertThat(house.problem(after)).as(out + ", and since").isEmpty();
        }
    }

    /** Found in review too: an ordinary edit ended live loans. */
    @Test
    void renewing_what_counts_ends_nothing() {
        var lender = SigningKey.generate();
        house.add(house.signed(new Person(lender.publicKey(), "lender", hub.id()), house.key));
        var group = house.group("lenders");
        var manage = house.grant(Grant.of(house.id(), new Who.Group(group), new Target.Everything(), house.clock.now, Grant.MANAGE));
        var member = house.join(group, lender, house.key);
        var loan = house.add(house.signed(house.use(friend), lender, Duration.ofHours(12)));
        house.clock.pass(Duration.ofHours(1));
        house.add(house.signed(house.machineBody(hub, "hub, renamed", true, true), house.key));
        house.add(house.signed(new Person(lender.publicKey(), "lender, renamed", hub.id()), house.key));
        var newMember = house.add(house.list.renew(member, TestHouse.in(group, lender.id()), house.key, TestHouse.YEAR, house.clock.now));
        var newManage = house.add(house.list.renew(manage, Grant.of(house.id(), new Who.Group(group), new Target.Offers("", "", "", ""), house.clock.now, Grant.MANAGE).from(house.clock.now.minus(Duration.ofHours(1))),
            house.key, TestHouse.YEAR, house.clock.now));
        house.revoke(member);
        house.revoke(manage);
        assertThat(house.problem(loan)).isEmpty();
        assertThat(newMember.since()).isEqualTo(member.since());
        assertThat(newManage.since()).isEqualTo(manage.since());
    }

    @Test
    void a_renewal_of_something_revoked_starts_anew() {
        var member = house.join(house.group("g"), friend, house.key);
        house.clock.pass(Duration.ofHours(1));
        house.revoke(member);
        var again = house.add(house.list.renew(member, TestHouse.in(house.group("g"), friend.id()), house.key, TestHouse.YEAR, house.clock.now));
        assertThat(again.since()).isEqualTo(again.signedAt());
    }

    @Test
    void who_begins_to_manage_tomorrow_gives_nothing_today() {
        var admin = house.person("admin");
        house.grant(house.manage(admin, new Target.Everything()).from(house.clock.now.plus(Duration.ofDays(1))));
        var early = HouseRecord.sign(house.use(friend), house.id(), admin, house.clock.now, house.clock.now, Duration.ofDays(3));
        assertThat(house.list.add(early, house.clock.now).outcome()).isEqualTo(Outcome.REFUSED);
        house.clock.pass(Duration.ofDays(2));
        assertThat(house.list.add(early, house.clock.now).outcome()).as("nor when tomorrow has come").isEqualTo(Outcome.REFUSED);
        assertThat(house.problem(house.add(house.signed(house.use(friend), admin, Duration.ofDays(1))))).isEmpty();
    }

    @Test
    void a_grant_to_manage_that_is_dated_back_does_not_bring_back_what_was_void() {
        var admin = house.person("admin");
        var manage = house.grant(house.manage(admin, new Target.Everything()));
        var loan = house.add(house.signed(house.use(friend), admin, Duration.ofDays(3)));
        house.clock.pass(Duration.ofHours(1));
        house.revoke(manage);
        house.clock.pass(Duration.ofHours(1));
        house.grant(house.manage(admin, new Target.Everything()).from(house.clock.now.minus(Duration.ofDays(1))));
        assertThat(house.problem(loan)).isNotEmpty();
    }

    // ── places in groups, keys, and those who leave ──

    @Test
    void a_place_in_a_group_ends_is_taken_back_and_goes_with_whoever_gave_it() {
        house.grant(Grant.of(house.id(), new Who.Group(house.group("friends")), new Target.Everything(), house.clock.now, Grant.USE));
        var place = house.join(house.group("friends"), friend, house.key);
        assertThat(uses(friend)).isTrue();
        house.revoke(place);
        assertThat(uses(friend)).isFalse();

        house.add(house.signed(TestHouse.in(house.group("friends"), friend.id()), house.key, Duration.ofHours(1)));
        assertThat(uses(friend)).isTrue();
        house.clock.pass(Duration.ofMinutes(63));
        assertThat(uses(friend)).isFalse();

        var admin = house.person("admin");
        var manage = house.grant(house.manage(admin, new Target.Members("friends")));
        house.join(house.group("friends"), friend, admin);
        assertThat(uses(friend)).isTrue();
        house.revoke(manage);
        assertThat(uses(friend)).isFalse();
    }

    @Test
    void a_key_somebody_gives_up_gives_nothing_any_more_and_not_again_when_they_take_it_back() {
        var admin = admin("admin");
        var phone = SigningKey.generate();
        var isTheirs = house.add(house.signed(RecordBody.OwnKey.of(phone, admin.id(), "phone"), admin));
        var loan = house.add(house.signed(house.use(friend), phone, Duration.ofDays(2)));
        var photos = house.add(house.signed(Grant.of(admin.id(), TestHouse.the(friend.id()), new Target.Data("photos"), house.clock.now, Grant.READ), phone, Duration.ofDays(2)));
        assertThat(house.problem(loan) + house.problem(photos)).isEmpty();
        house.clock.pass(Duration.ofSeconds(1));
        house.add(house.signed(Revocation.of(isTheirs), admin)); // they gave the phone away, themselves
        assertThat(house.list.keyOf(admin.id(), phone.id(), house.clock.now)).isEmpty();
        assertThat(house.problem(loan)).isNotEmpty();
        assertThat(house.problem(photos)).isNotEmpty();
        house.clock.pass(Duration.ofHours(1));
        house.add(house.signed(RecordBody.OwnKey.of(phone, admin.id(), "phone"), admin));
        assertThat(house.list.keyOf(admin.id(), phone.id(), house.clock.now)).isPresent();
        for (var old : List.of(loan, photos)) assertThat(house.refusal(old)).as("another copy sends it again").startsWith("its signer may not give this");
        assertThat(house.refusal(house.signed(house.use(friend), phone, Duration.ofDays(1)))).isEmpty();
    }

    @Test
    void whoever_leaves_takes_their_machine_and_what_was_given_in_their_name_with_them() {
        var aunt = house.person("aunt");
        var hers = house.machineOf(aunt, "hers");
        var helper = house.person("helper");
        house.add(house.signed(Grant.of(aunt.id(), TestHouse.the(helper.id()), new Target.Data("photos"), house.clock.now, Grant.MANAGE), aunt));
        house.add(house.signed(Grant.of(aunt.id(), TestHouse.the(friend.id()), new Target.Data("photos"), house.clock.now, Grant.READ), helper));
        var photos = new Thing.Data(TestHouse.photosOf(aunt));
        assertThat(house.list.may(friend.id(), photos, Grant.READ, house.clock.now)).isTrue();
        house.revoke(RecordBody.PERSON, aunt.id());
        assertThat(house.list.machine(hers.id(), house.clock.now).problem()).isEqualTo("whoever it belongs to does not count: it was revoked");
        assertThat(house.list.may(friend.id(), photos, Grant.READ, house.clock.now)).isFalse();
    }

    @Test
    void an_admin_takes_back_whom_they_let_in_and_not_whom_the_house_did() {
        var admin = admin("admin");
        var guest = SigningKey.generate();
        house.add(house.signed(new Person(guest.publicKey(), "guest"), admin));
        house.add(house.signed(new Person(guest.publicKey(), "guest"), house.key));
        house.clock.pass(Duration.ofSeconds(1));
        house.add(house.signed(Revocation.ofRecord(RecordBody.PERSON, guest.id()), admin)); // their own word of it, and no more
        assertThat(house.list.person(guest.id(), house.clock.now).good()).isTrue();
        assertThat(house.refusal(house.signed(Revocation.ofRecord(RecordBody.PERSON, friend.id()), admin))).isEqualTo("only whoever gave it, or whose it is, can take it back");
    }

    /** The list must remember whose a key was for as long as a word of that key can matter. */
    @Test
    void what_a_phone_took_back_stays_so_when_the_phones_own_record_is_old() {
        var phone = house.furtherKeyOf(friend);
        house.clock.pass(Duration.ofDays(360));
        house.add(house.signed(new Person(friend.publicKey(), "friend"), house.key));
        house.add(house.signed(house.machineBody(box, "box", true, true), house.key));
        var photos = house.add(house.signed(Grant.of(friend.id(), TestHouse.the(me.id()), new Target.Data("photos"), house.clock.now, Grant.READ), friend, Duration.ofDays(300)));
        house.add(house.signed(Revocation.of(photos), phone));
        house.clock.pass(Duration.ofDays(200));
        house.list.digest(house.clock.now); // which forgets what is old enough
        assertThat(house.problem(photos)).isEqualTo("it was revoked");
    }

    // ── revocations themselves ──

    @Test
    void the_house_key_cannot_be_revoked_nor_a_revocation() {
        assertThat(house.refusal(house.signed(Revocation.ofKey(house.id()), house.key))).isEqualTo("the house key cannot be revoked");
        assertThatThrownBy(() -> Revocation.ofRecord(RecordBody.HOUSE, house.id())).hasMessage("the house key cannot be revoked");
        assertThatThrownBy(() -> Revocation.ofRecord(RecordBody.REVOCATION, me.id())).hasMessage("a revocation cannot be revoked");
    }

    @Test
    void a_revocation_cannot_be_turned_into_one_of_something_else_and_a_second_takes_the_place_of_the_first() {
        house.revokeKey(hub);
        var v = house.list.records(house.clock.now).stream().filter(r -> r.type().equals(RecordBody.REVOCATION)).findFirst().orElseThrow();
        var body = Revocation.ofRecord(RecordBody.MACHINE, desk.id());
        var draft = new HouseRecord(v.version(), v.type(), v.houseId(), v.id(), v.signerId(), v.inNameOf(), v.signedAt().plusSeconds(1), v.since(), Protocol.LONGEST_RECORD.toSeconds(), body.fields(), new byte[0]);
        assertThat(house.refusal(new HouseRecord(v.version(), v.type(), v.houseId(), v.id(), v.signerId(), v.inNameOf(), draft.signedAt(), v.since(), draft.validForSeconds(), draft.body(), house.key.sign(draft.signedBytes()))))
            .isEqualTo("its id is not its own");
        int kept = house.list.records(house.clock.now).size();
        house.clock.pass(Duration.ofSeconds(1));
        house.revokeKey(hub);
        assertThat(house.list.records(house.clock.now)).hasSize(kept);
    }

    @Test
    void a_revocation_outlives_what_it_voids() {
        var approval = house.signed(house.machineBody(SigningKey.generate(), "new", true, true), house.key, Protocol.LONGEST_RECORD);
        var grant = house.signed(house.use(friend), house.key, Protocol.LONGEST_RECORD);
        var admin = admin("admin");
        var loan = house.signed(house.use(friend), admin, Duration.ofDays(200));
        for (var r : List.of(approval, grant, loan)) house.add(r);
        house.revoke(RecordBody.MACHINE, approval.id());
        house.revoke(grant);
        house.add(house.signed(Revocation.of(loan), admin));
        for (int day = 0; day < 370; day++) {
            assertThat(house.list.machine(approval.id(), house.clock.now).good()).as("day %d", day).isFalse();
            assertThat(uses(friend)).as("day %d", day).isFalse();
            for (var r : List.of(approval, grant, loan)) house.list.add(r, house.clock.now); // somebody keeps sending them
            house.clock.pass(Duration.ofDays(1));
        }
    }

    @Test
    void one_that_would_end_sooner_is_refused() {
        var now = house.clock.now;
        var admin = admin("admin");
        var loan = house.add(house.signed(house.use(friend), admin, Duration.ofHours(10)));
        for (var signer : List.of(house.key, admin)) {
            assertThat(house.refusal(HouseRecord.sign(Revocation.of(loan), house.id(), signer, now, now, Duration.ofHours(9)))).isEqualTo("it does not last as long as what it revokes");
        }
    }

    /** Found in review: every question read every revocation again. A guard against that coming back, not a measurement. */
    @Test
    void many_records_do_not_make_the_list_slow_and_there_is_an_end_to_them() {
        var lender = house.lenderOn(hub);
        int before = house.list.records(house.clock.now).size();
        for (int i = 0; i < Protocol.MOST_RECORDS_OF_ONE; i++) {
            var g = house.add(house.signed(house.use(friend, box, Offer.of(Offer.MODEL, "m" + i)), lender, Duration.ofHours(24)));
            if (i % 2 == 0) house.add(house.signed(Revocation.of(g), lender));
        }
        house.clock.pass(Duration.ofMillis(1));
        assertThat(house.refusal(house.signed(house.use(friend), lender, Duration.ofHours(24)))).isEqualTo("its signer has signed too much");
        var began = System.nanoTime();
        for (int i = 0; i < 300; i++) uses(friend);
        assertThat(Duration.ofNanos(System.nanoTime() - began)).isLessThan(Duration.ofSeconds(3));
        house.clock.pass(Duration.ofHours(25));
        assertThat(house.refusal(house.signed(house.use(friend), lender, Duration.ofHours(24)))).as("when they have ended there is room").isEmpty();
        house.clock.pass(Duration.ofDays(32));
        house.list.digest(house.clock.now);
        assertThat(house.list.records(house.clock.now)).as("and a month later they are forgotten").hasSize(before);
    }

    /** Each would be in by the other's word, and the list would go round in circles to find out. */
    @Test
    void two_who_let_each_other_in_are_both_out_when_the_house_key_says_no_more() {
        var one = SigningKey.generate();
        var two = SigningKey.generate();
        for (var k : List.of(one, two)) {
            house.add(house.signed(new Person(k.publicKey(), "a doorkeeper"), house.key, Duration.ofDays(7)));
            house.grant(house.manage(k, new Target.People()));
        }
        house.add(house.signed(new Person(one.publicKey(), "one"), two));
        house.add(house.signed(new Person(two.publicKey(), "two"), one));
        house.clock.pass(Duration.ofDays(8));
        assertThat(house.list.person(one.id(), house.clock.now).good()).isFalse();
        assertThat(house.list.person(two.id(), house.clock.now).problem()).isEqualTo("whoever let them in may not do that now");
        assertThat(house.list.digest(house.clock.now).keySet()).noneMatch(name -> name.endsWith(one.id() + "/" + one.id()));
        assertThat(house.refusal(house.signed(new Person(SigningKey.generate().publicKey(), "a guest"), one))).startsWith("its signer may not give this: they do not count");
    }

    /** Found in review: both were forgotten when it had ended, and a month is time enough to renew it without looking. */
    @Test
    void what_was_taken_back_does_not_come_back_by_renewing_it_after_it_would_have_ended() {
        var helper = house.person("helper");
        var photos = new Target.Data("photos");
        var theirs = new Thing.Data(TestHouse.photosOf(friend));
        var lets = Grant.of(friend.id(), TestHouse.the(helper.id()), photos, house.clock.now, Grant.MANAGE);
        var manage = house.add(house.signed(lets, friend, Duration.ofDays(30)));
        house.clock.pass(Duration.ofMinutes(1));
        house.add(house.signed(Grant.of(friend.id(), TestHouse.the(me.id()), photos, house.clock.now, Grant.READ), helper, Duration.ofDays(90)));
        house.add(house.signed(Revocation.of(manage), friend));
        for (int days : List.of(31, 28, 5)) { // a day after it would have ended, a month, and longer
            house.clock.pass(Duration.ofDays(days));
            house.list.digest(house.clock.now);
            house.add(house.list.renew(manage, lets, friend, Duration.ofDays(30), house.clock.now));
            assertThat(house.list.may(me.id(), theirs, Grant.READ, house.clock.now)).isFalse();
        }
    }

    /** The same of a person whom the house key put out early in the year: what they signed while they were out would have counted. */
    @Test
    void nor_is_somebody_in_again_since_the_beginning_whom_the_house_key_put_out() {
        var sitter = SigningKey.generate();
        var yearly = house.add(house.signed(new Person(sitter.publicKey(), "sitter"), house.key, Protocol.LONGEST_RECORD));
        house.clock.pass(Duration.ofDays(1));
        house.revoke(yearly);
        house.clock.pass(Duration.ofDays(380));
        house.list.digest(house.clock.now);
        var again = house.add(house.list.renew(yearly, new Person(sitter.publicKey(), "sitter"), house.key, TestHouse.YEAR, house.clock.now));
        assertThat(again.since()).isEqualTo(house.clock.now);
    }

    @Test
    void a_phone_speaks_for_nobody_before_it_is_theirs() {
        var share = house.add(house.signed(Grant.of(friend.id(), TestHouse.the(me.id()), new Target.Data("photos"), house.clock.now, Grant.READ), friend));
        var before = house.clock.now;
        house.clock.pass(Duration.ofHours(1));
        var phone = house.furtherKeyOf(friend);
        assertThat(house.refusal(house.dated(Revocation.of(share), phone, before, before, Protocol.LONGEST_RECORD))).startsWith("only whoever gave it, or whose it is, can take it back");
        assertThat(house.refusal(house.dated(Revocation.of(share), phone, house.clock.now, house.clock.now, Protocol.LONGEST_RECORD))).isEmpty();
    }

    @Test
    void giving_a_phone_up_lasts_as_long_as_any_revocation_can() {
        var phone = SigningKey.generate();
        var isTheirs = house.add(house.signed(RecordBody.OwnKey.of(phone, friend.id(), "phone"), friend, Duration.ofDays(30)));
        var now = house.clock.now;
        assertThat(house.refusal(house.dated(Revocation.of(isTheirs), friend, now, now, Duration.ofDays(31)))).isEqualTo("it does not last as long as what it revokes");
        assertThat(house.signed(Revocation.of(isTheirs), friend).validForSeconds()).isEqualTo(Protocol.LONGEST_RECORD.toSeconds());
    }

    @Test
    void a_phone_that_was_given_up_can_be_added_again_for_a_shorter_time() {
        var phone = house.furtherKeyOf(friend); // for a year
        house.clock.pass(Duration.ofDays(1));
        house.giveUp(phone, friend);
        assertThat(house.list.keyOf(friend.id(), phone.id(), house.clock.now)).isEmpty();
        house.clock.pass(Duration.ofDays(1));
        house.add(house.signed(RecordBody.OwnKey.of(phone, friend.id(), "phone"), friend, Duration.ofDays(30)));
        assertThat(house.list.keyOf(friend.id(), phone.id(), house.clock.now)).isPresent();
    }

    /** What a phone took back stands by the record that named it, so that one stays also when it has ended and room is short. */
    @Test
    void what_a_phone_took_back_stays_so_when_its_person_names_many_more_keys() {
        var phone = SigningKey.generate();
        house.add(house.signed(RecordBody.OwnKey.of(phone, friend.id(), "phone"), friend, Duration.ofDays(1)));
        var share = house.add(house.signed(Grant.of(friend.id(), TestHouse.the(me.id()), new Target.Data("photos"), house.clock.now, Grant.READ), friend));
        house.add(house.signed(Revocation.of(share), phone));
        house.clock.pass(Duration.ofDays(3));
        for (int i = 0; i < Protocol.MOST_KEYS_OF_ONE + 5; i++) {
            house.clock.pass(Duration.ofMillis(1));
            house.list.add(house.signed(RecordBody.OwnKey.of(SigningKey.generate(), friend.id(), "k" + i), friend), house.clock.now);
        }
        assertThat(house.problem(share)).isEqualTo("it was revoked");
    }

    @Test
    void whom_the_house_key_put_out_an_admin_may_let_in_again_after_a_year_and_not_before() {
        var sitter = SigningKey.generate();
        house.add(house.signed(new Person(sitter.publicKey(), "sitter"), house.key, Duration.ofDays(7)));
        house.revoke(RecordBody.PERSON, sitter.id());
        house.clock.pass(Duration.ofDays(360));
        var admin = admin("admin");
        house.add(house.signed(new Person(sitter.publicKey(), "sitter"), admin, Duration.ofDays(30)));
        assertThat(house.list.person(sitter.id(), house.clock.now).problem()).isEqualTo("it was revoked");
        house.clock.pass(Duration.ofDays(7)); // a year and a day
        assertThat(house.list.person(sitter.id(), house.clock.now).good()).isTrue();
    }

    /** A list that does not have the old one cannot know that it was not taken back. */
    @Test
    void what_a_list_never_heard_of_is_not_renewed_there_but_begins_anew() {
        var elsewhere = new HouseList(house.key.publicKey());
        house.list.records(house.clock.now).forEach(r -> elsewhere.add(r, house.clock.now));
        var manage = house.grant(house.manage(friend, new Target.Everything()));
        house.clock.pass(Duration.ofDays(1));
        assertThat(house.list.renew(manage, house.manage(friend, new Target.Everything()), house.key, TestHouse.YEAR, house.clock.now).since()).isEqualTo(manage.since());
        assertThat(elsewhere.renew(manage, house.manage(friend, new Target.Everything()), house.key, TestHouse.YEAR, house.clock.now).since()).isEqualTo(house.clock.now);
    }
}
