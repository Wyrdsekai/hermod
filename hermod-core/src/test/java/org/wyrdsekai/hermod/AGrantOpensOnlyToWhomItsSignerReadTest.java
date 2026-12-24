package org.wyrdsekai.hermod;

import org.junit.jupiter.api.Test;
import org.wyrdsekai.hermod.RecordBody.Grant;
import org.wyrdsekai.hermod.RecordBody.Person;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A grant to one person says what its signer read them to be called, and counts only while the house calls them so.
 * Whoever shows somebody a false name beside a true id then has a signature that opens nothing.
 */
class AGrantOpensOnlyToWhomItsSignerReadTest {

    private final TestHouse house = new TestHouse();
    private final SigningKey kim = house.person("Kim"), lee = house.person("Lee"), box = house.machine("box");
    private final Offer model = Offer.of(Offer.MODEL, "m");
    private final Thing thing = new Thing.OfferOf(house.id(), box.id(), model);

    private boolean may(SigningKey who, Thing what, String verb) { return house.list.may(who.id(), what, verb, house.clock.now); }

    /** The same grant, as somebody signs it who read another name. */
    private static Grant read(Grant g, String name) {
        return new Grant(g.ownerId(), new Who.Person(((Who.Person) g.who()).id(), name), g.on(), g.may(), g.limits(), g.together(), g.when(), g.start(), g.holds(), g.notice(), g.longest(), g.renews());
    }

    /** The house calls somebody otherwise from now on. */
    private void rename(SigningKey who, String name) {
        house.clock.pass(Duration.ofSeconds(1));
        house.add(house.signed(new Person(who.publicKey(), name), house.key));
    }

    @Test
    void it_counts_while_they_are_called_so_and_stops_when_they_are_called_otherwise() {
        var r = house.grant(house.use(kim));
        assertThat(may(kim, thing, Grant.USE)).isTrue();
        assertThat(house.problem(r)).isEmpty();
        rename(kim, "Robin");
        assertThat(may(kim, thing, Grant.USE)).isFalse();
        assertThat(house.list.allowances(kim.id(), thing, Grant.USE, house.clock.now)).isEmpty();
        assertThat(house.problem(r)).isEqualTo("whoever it is for is not called 'Kim' in the house");
        assertThat(house.list.isForAnotherName(r, house.clock.now)).isTrue();
        rename(kim, "KIM"); // a capital i looks otherwise than a small one: by its letters it fits, and by its look it does not
        assertThat(may(kim, thing, Grant.USE)).as("one of the two keys is not enough").isFalse();
        rename(kim, "kim");
        assertThat(may(kim, thing, Grant.USE)).as("by the keys of names, and not letter by letter").isTrue();
        assertThat(house.list.isForAnotherName(r, house.clock.now)).isFalse();
    }

    @Test
    void a_line_that_gave_a_member_anothers_name_opens_nothing() {
        house.grant(read(house.use(lee), "Kim")); // the owner read "Kim", beside Lee's id
        assertThat(may(lee, thing, Grant.USE)).isFalse();
        assertThat(may(kim, thing, Grant.USE)).as("nor to whom they meant: the id is not theirs").isFalse();
    }

    /**
     * What was read, what somebody wrote into the line, and what the house calls the one whose id it is. The middle one is the
     * same as the first by one key and the same as the last by the other, and the first and the last are two people.
     */
    @Test
    void a_name_between_two_others_gives_the_one_nothing_that_was_meant_for_the_other() {
        for (var three : List.of(List.of("Ian", "lan", "Lan"), List.of("Eva", "E\u03bda", "Ena"), List.of("Vick", "\u03bdick", "Nick"), List.of("Elia", "ElIa", "Ella"))) {
            var h = new TestHouse();
            var machine = h.machine("box");
            var offer = new Thing.OfferOf(h.id(), machine.id(), model);
            var meant = h.person(three.get(0));
            var other = h.person(three.get(2));
            assertThat(NameKey.same(three.get(0), three.get(1)) && NameKey.same(three.get(1), three.get(2))).as(three + ": it could be taken for either").isTrue();
            assertThat(NameKey.same(three.get(0), three.get(2))).as(three + ": who are two").isFalse();
            var friends = h.group("friends");
            var grant = h.grant(read(h.use(other), three.get(1)));
            var place = h.add(h.signed(new RecordBody.Membership(friends, other.id(), three.get(1)), h.key));
            var data = h.add(h.signed(Grant.of(meant.id(), new Who.Person(other.id(), three.get(1)), new Target.Data("photos"), h.clock.now, Grant.READ), meant));
            assertThat(h.list.may(other.id(), offer, Grant.USE, h.clock.now)).as(three.toString()).isFalse();
            assertThat(h.list.isMember(other.id(), friends, h.clock.now)).as(three.toString()).isFalse();
            assertThat(h.list.may(other.id(), new Thing.Data(TestHouse.photosOf(meant)), Grant.READ, h.clock.now)).as(three.toString()).isFalse();
            for (var r : List.of(grant, place, data)) assertThat(h.list.isForAnotherName(r, h.clock.now)).as(three.toString()).isTrue();
            h.grant(h.use(other)); // by the name as it stands in the list
            assertThat(h.list.may(other.id(), offer, Grant.USE, h.clock.now)).as(three.toString()).isTrue();
        }
    }

    /** The machine that makes what a lied-to phone signs would leave it out. */
    @Test
    void what_does_not_say_whom_its_signer_read_is_refused_where_it_is_made_and_where_it_is_taken_in() {
        for (var none : List.of("", "🙂", " ")) {
            assertThatThrownBy(() -> new Who.Person(kim.id(), none)).as(none).hasMessage("'called' is no name");
            assertThatThrownBy(() -> new RecordBody.Membership(house.group("friends"), kim.id(), none)).as(none).hasMessage("'called' is no name");
        }
        for (var body : List.of(house.use(kim), new RecordBody.Membership(house.group("friends"), kim.id(), "Kim"))) {
            for (List<String> says : java.util.Arrays.<List<String>>asList(null, List.of(""), List.of(), List.of("Kim", "Lee"))) {
                var fields = new java.util.TreeMap<>(body.fields());
                if (says == null) fields.remove("called"); else fields.put("called", says);
                var good = house.signed(body, house.key);
                var bare = new HouseRecord(good.version(), good.type(), good.houseId(), "", good.signerId(), good.inNameOf(), good.signedAt(), good.since(), good.validForSeconds(), fields, new byte[0]);
                var named = new HouseRecord(bare.version(), bare.type(), bare.houseId(), bare.contentId(), bare.signerId(), bare.inNameOf(), bare.signedAt(), bare.since(), bare.validForSeconds(), fields, new byte[0]);
                assertThat(house.refusal(named.signedBy(house.key))).as(body.type() + " " + says).startsWith("it cannot be read: 'called'");
            }
        }
        var everyone = new java.util.TreeMap<>(Grant.of(house.id(), new Who.Everyone(), new Target.Everything(), house.clock.now, Grant.USE).fields());
        assertThat(everyone).doesNotContainKey("called");
        everyone.put("called", List.of("Kim"));
        assertThatThrownBy(() -> RecordBody.read(RecordBody.GRANT, everyone)).hasMessage("only one person is called something");
    }

    @Test
    void a_place_in_a_group_is_for_whom_its_signer_read_too() {
        var friends = house.group("friends");
        house.grant(Grant.of(house.id(), new Who.Group(friends), Target.Offers.ofKind(Offer.MODEL), house.clock.now, Grant.USE));
        var wrong = house.add(house.signed(new RecordBody.Membership(friends, lee.id(), "Kim"), house.key)); // read "Kim", beside Lee's id
        assertThat(house.list.isMember(lee.id(), friends, house.clock.now)).isFalse();
        assertThat(may(lee, thing, Grant.USE)).isFalse();
        assertThat(house.list.isForAnotherName(wrong, house.clock.now)).isTrue();
        house.add(house.signed(new RecordBody.Membership(friends, kim.id(), "Kim"), house.key));
        assertThat(may(kim, thing, Grant.USE)).isTrue();
        // And one that lets somebody manage: with it ends what they gave by it.
        house.grant(Grant.of(house.id(), new Who.Group(house.group("admins")), new Target.Everything(), house.clock.now, Grant.MANAGE));
        house.add(house.signed(new RecordBody.Membership(house.group("admins"), kim.id(), "Kim"), house.key));
        house.clock.pass(Duration.ofSeconds(1));
        var given = house.add(house.signed(house.use(lee), kim));
        assertThat(may(lee, thing, Grant.USE)).isTrue();
        rename(kim, "Robin");
        assertThat(may(kim, thing, Grant.USE)).isFalse();
        assertThat(may(kim, thing, Grant.MANAGE)).isFalse();
        assertThat(house.problem(given)).isNotEmpty();
    }

    @Test
    void it_holds_for_every_way_in_which_a_grant_is_honoured() {
        // Private data; managing, and what was given by it; how much somebody may keep; and an offer that is kept for them.
        var photos = new Thing.Data(TestHouse.photosOf(lee));
        house.add(house.signed(Grant.of(lee.id(), new Who.Person(kim.id(), "Kim"), new Target.Data("photos"), house.clock.now, Grant.READ), lee));
        house.grant(house.manage(kim, new Target.Everything()));
        house.clock.pass(Duration.ofSeconds(1));
        var given = house.add(house.signed(house.use(lee), kim));
        var disk = new Thing.OfferOf(house.id(), box.id(), Offer.of(Offer.STORAGE, ""));
        house.grant(Grant.of(house.id(), new Who.Person(kim.id(), "Kim"), new Target.Offers(Offer.STORAGE, "", box.id(), ""), house.clock.now, Grant.USE).limited("bytes 100"));
        house.grant(house.use(kim, box, model).holding());
        var held = new Thing.OfferOf(house.id(), box.id(), model);
        assertThat(may(kim, photos, Grant.READ)).isTrue();
        assertThat(may(kim, thing, Grant.MANAGE)).isTrue();
        assertThat(house.problem(given)).isEmpty();
        assertThat(house.list.mayKeep(kim.id(), disk, Map.of(), house.clock.now)).isEqualTo(100);
        assertThat(house.list.holder(held, house.clock.now)).isPresent();

        rename(kim, "Robin");
        assertThat(may(kim, photos, Grant.READ)).isFalse();
        assertThat(may(kim, thing, Grant.MANAGE)).isFalse();
        assertThat(house.problem(given)).as("nor does what they gave by it").isNotEmpty();
        assertThat(house.list.mayKeep(kim.id(), disk, Map.of(), house.clock.now)).isZero();
        assertThat(house.list.holder(held, house.clock.now)).as("nor is it kept from the others for them").isEmpty();
    }

    @Test
    void they_are_called_what_the_list_gives_as_their_name() {
        // Two managers of the house let Robin in under two names: the older counts, and then the house's own word.
        house.join(house.group("admins"), kim, house.key);
        house.join(house.group("admins"), lee, house.key);
        house.grant(Grant.of(house.id(), new Who.Group(house.group("admins")), new Target.People(), house.clock.now, Grant.MANAGE));
        house.clock.pass(Duration.ofSeconds(1));
        var robin = SigningKey.generate();
        house.add(house.signed(new Person(robin.publicKey(), "Robin"), kim));
        house.clock.pass(Duration.ofSeconds(1));
        house.add(house.signed(new Person(robin.publicKey(), "Robert"), lee));
        house.grant(read(house.use(robin), "Robin"));
        assertThat(may(robin, thing, Grant.USE)).isTrue();
        rename(robin, "Robert");
        assertThat(may(robin, thing, Grant.USE)).isFalse();
        // Out and in again under the name that the grant says, it counts again, as what was given to somebody always waits.
        house.revoke(RecordBody.PERSON, robin.id());
        assertThat(may(robin, thing, Grant.USE)).isFalse();
        rename(robin, "Robin");
        assertThat(may(robin, thing, Grant.USE)).isTrue();
    }

    @Test
    void a_renewal_says_the_same_name() {
        var old = house.grant(house.use(kim));
        house.clock.pass(Duration.ofDays(1));
        var next = house.list.renew(old, RecordBody.read(old.type(), old.body()).orElseThrow(), house.key, TestHouse.YEAR, house.clock.now);
        assertThat(((Grant) RecordBody.read(next.type(), next.body()).orElseThrow()).called()).isEqualTo("Kim");
    }

    @Test
    void nobody_is_refused_for_a_name_and_who_has_one_is_known() {
        var other = house.person("Кіm"); // of the Cyrillic alphabet; taken in like any other
        assertThat(house.list.person(other.id(), house.clock.now).good()).isTrue();
        assertThat(house.list.called("kim", house.clock.now)).containsExactlyInAnyOrder(kim.id(), other.id());
        house.grant(house.use(kim));
        assertThat(may(kim, thing, Grant.USE)).as("it takes nothing from them").isTrue();
        house.revoke(RecordBody.PERSON, other.id());
        assertThat(house.list.called("kim", house.clock.now)).as("whoever does not count has no name here").containsExactly(kim.id());
        assertThat(house.list.called("🙂", house.clock.now)).isEmpty();
    }

    @Test
    void whom_the_houses_own_key_let_in_nobody_else_calls_otherwise_and_who_shares_a_name_is_counted_among_those() {
        house.join(house.group("admins"), lee, house.key);
        house.grant(Grant.of(house.id(), new Who.Group(house.group("admins")), new Target.People(), house.clock.now, Grant.MANAGE));
        house.clock.pass(Duration.ofHours(1));
        var sly = SigningKey.generate();
        house.add(house.signed(new Person(sly.publicKey(), "Kim"), lee)); // a manager lets one more in under the name
        assertThat(house.list.called("Kim", house.clock.now)).hasSize(2);
        assertThat(house.list.confirmed(sly.id(), house.clock.now).good()).isFalse();
        assertThat(house.list.confirmedAs("Kim", house.clock.now)).containsExactly(kim.id());
        assertThat(house.list.isConfirmedAlone(kim.id(), house.clock.now)).as("and it takes nothing from the one whom the house has confirmed").isTrue();
        assertThat(house.list.isConfirmedAlone(sly.id(), house.clock.now)).isFalse();
        // With whatever date.
        house.add(house.dated(new Person(kim.publicKey(), "Robin"), lee, house.clock.now.minus(Duration.ofMinutes(30)), house.clock.now.minus(Duration.ofMinutes(30)), Duration.ofDays(100)));
        assertThat(house.list.person(kim.id(), house.clock.now).body().name()).isEqualTo("Kim");
        assertThat(house.list.confirmed(kim.id(), house.clock.now).body().name()).isEqualTo("Kim");
        // Once the house's record is over, what a manager says of them is no ground for that.
        house.clock.pass(TestHouse.YEAR.plus(Duration.ofDays(1)));
        assertThat(house.list.confirmed(kim.id(), house.clock.now).good()).isFalse();
        assertThat(house.list.isConfirmedAlone(kim.id(), house.clock.now)).isFalse();
        // Two whom the house has confirmed under one name, and one with none.
        var one = house.person("Robin");
        assertThat(house.list.isConfirmedAlone(one.id(), house.clock.now)).isTrue();
        house.person("R0bin");
        assertThat(house.list.isConfirmedAlone(one.id(), house.clock.now)).isFalse();
        assertThat(house.list.isConfirmedAlone(house.person("🙂").id(), house.clock.now)).isFalse();
    }
}
