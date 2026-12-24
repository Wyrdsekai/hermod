package org.wyrdsekai.hermod;

import org.junit.jupiter.api.Test;
import org.wyrdsekai.hermod.HouseList.Outcome;
import org.wyrdsekai.hermod.RecordBody.Grant;
import org.wyrdsekai.hermod.RecordBody.Invitation;
import org.wyrdsekai.hermod.RecordBody.Membership;
import org.wyrdsekai.hermod.RecordBody.OwnKey;
import org.wyrdsekai.hermod.RecordBody.Person;
import org.wyrdsekai.hermod.RecordBody.Revocation;

import java.time.Duration;
import java.time.ZoneOffset;
import java.util.List;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;

/** In 0.2.0 a node trusted permissions it had signed itself. Here a key gives what its holder owns or manages, and nothing else. */
class OnlyWhoeverOwnsItGivesItTest {

    private final TestHouse house = new TestHouse();
    private final SigningKey hub = house.machine("hub");
    private final SigningKey box = house.machine("box");
    private final Offer offer = Offer.of(Offer.MODEL, "m");
    private final Offer card = Offer.of(Offer.CARD, "48 GB");
    private final SigningKey friend = house.person("friend");
    private final SigningKey other = house.person("other");
    private final Thing.OfferOf theOffer = new Thing.OfferOf(house.id(), box.id(), offer);
    private final Thing.OfferOf theCard = new Thing.OfferOf(house.id(), box.id(), card);

    private HouseList.Added add(RecordBody body, SigningKey by, Duration lasts) { return house.list.add(house.signed(body, by, lasts), house.clock.now); }

    private boolean takes(RecordBody body, SigningKey by) { return add(body, by, Duration.ofMinutes(10)).outcome() == Outcome.KEPT; }

    private boolean uses(SigningKey who, Thing thing) { return house.list.may(who.id(), thing, Grant.USE, house.clock.now); }

    private HouseRecord as(HouseRecord r, SigningKey signer, String signerId, long lasts, java.util.Map<String, List<String>> body) {
        var inNameOf = signerId;
        var draft = new HouseRecord(r.version(), r.type(), r.houseId(), r.id(), signerId, inNameOf, r.signedAt(), r.since(), lasts, body, new byte[0]);
        return new HouseRecord(r.version(), r.type(), r.houseId(), r.id(), signerId, inNameOf, r.signedAt(), r.since(), lasts, body, signer == null ? r.signature() : signer.sign(draft.signedBytes()));
    }

    @Test
    void a_machine_signs_no_records_at_all() {
        for (var body : List.of(house.use(friend), house.machineBody(SigningKey.generate(), "mine", true, true), Revocation.ofRecord(RecordBody.MACHINE, hub.id()))) {
            assertThat(add(body, box, Duration.ofHours(1)).reason()).isEqualTo("this list does not know who signed it");
        }
    }

    @Test
    void somebody_who_manages_nothing_gives_nothing_of_the_house() {
        for (var body : List.of(house.use(other), house.manage(friend, new Target.Everything()), house.machineBody(SigningKey.generate(), "mine", true, true),
                new Person(SigningKey.generate().publicKey(), "x"), new Person(friend.publicKey(), "friend", hub.id()), new Invitation(SigningKey.generate().publicKey()),
                TestHouse.in(house.group(GroupName.OWNERS), friend.id()), new RecordBody.House(friend.publicKey(), "mine", ZoneOffset.UTC), new RecordBody.House(house.key.publicKey(), "mine", ZoneOffset.UTC),
                Revocation.ofRecord(RecordBody.MACHINE, box.id()), Revocation.ofKey(box.id()))) {
            assertThat(takes(body, friend)).as(body.type()).isFalse();
        }
    }

    @Test
    void what_is_signed_cannot_be_changed_or_put_in_another_name() {
        var g = house.signed(house.use(friend, box, offer, "at-once 1"), house.key);
        var wider = new TreeMap<>(g.body());
        wider.put("limits", List.of("at-once 50"));
        assertThat(house.refusal(as(g, null, g.signerId(), g.validForSeconds(), wider))).isEqualTo("its signature is not good");
        assertThat(house.refusal(as(g, null, g.signerId(), g.validForSeconds() + 1, g.body()))).isEqualTo("its signature is not good");
        assertThat(house.refusal(as(g, friend, house.id(), g.validForSeconds(), g.body()))).isEqualTo("its signature is not good");
        assertThat(house.refusal(as(g, house.key, house.id(), g.validForSeconds(), wider))).as("an act never changes, not even by its own signer").isEqualTo("its id is not its own");
    }

    @Test
    void a_manager_gives_what_they_manage_and_no_more() {
        house.grant(house.manage(friend, Target.Offers.ofKind(Offer.MODEL)));
        assertThat(takes(house.use(other, box, offer), friend)).isTrue();
        assertThat(uses(other, theOffer)).isTrue();
        assertThat(takes(house.use(other, box, card), friend)).as("the offer is named, its kind is not").isTrue();
        assertThat(uses(other, theCard)).as("so it is found out when it is used").isFalse();
        assertThat(takes(Grant.of(house.id(), TestHouse.the(other.id()), Target.Offers.ofKind(Offer.CARD), house.clock.now, Grant.USE), friend)).isFalse();
        assertThat(takes(Grant.of(house.id(), TestHouse.the(other.id()), new Target.Everything(), house.clock.now, Grant.USE), friend)).isTrue();
        assertThat(uses(other, theCard)).as("everything of theirs to give").isFalse();
    }

    @Test
    void managing_is_never_passed_on() {
        house.grant(house.manage(friend, new Target.Everything()));
        assertThat(takes(house.manage(other, new Target.Everything()), friend)).isFalse();
        // Nor by way of a group that may manage: who is in it counts only by the owner's own word.
        house.grant(Grant.of(house.id(), new Who.Group(house.group(GroupName.ADMINS)), new Target.Everything(), house.clock.now, Grant.MANAGE));
        house.join(house.group(GroupName.ADMINS), other, friend);
        assertThat(house.list.isMember(other.id(), house.group(GroupName.ADMINS), house.clock.now)).isTrue();
        assertThat(takes(house.use(other), other)).isFalse();
        house.join(house.group(GroupName.ADMINS), other, house.key);
        assertThat(takes(house.use(other), other)).isTrue();
    }

    @Test
    void whoever_manages_was_let_in_by_the_house_key_itself() {
        house.grant(house.manage(friend, new Target.Everything()));
        var guest = SigningKey.generate();
        house.add(house.signed(new Person(guest.publicKey(), "guest"), friend));
        house.grant(house.manage(guest, new Target.Everything()));
        assertThat(takes(house.use(other), guest)).isFalse();
        house.add(house.signed(new Person(guest.publicKey(), "guest"), house.key));
        assertThat(takes(house.use(other), guest)).isTrue();
    }

    /** Two managers whose own records are each other's: worked out carelessly, this goes in circles for ever. */
    @Test
    void two_who_let_each_other_in_do_not_hold_each_other_up() {
        var a = house.person("a");
        var b = house.person("b");
        for (var m : List.of(a, b)) house.grant(house.manage(m, new Target.Everything()));
        house.add(house.signed(new Person(b.publicKey(), "b"), a));
        house.add(house.signed(new Person(a.publicKey(), "a"), b));
        var copy = new HouseList(house.key.publicKey()); // one that never heard the house key's word about them
        house.list.records(house.clock.now).stream().filter(r -> !(r.type().equals(RecordBody.PERSON) && r.signerId().equals(house.id()))).forEach(r -> copy.add(r, house.clock.now));
        assertThat(copy.person(a.id(), house.clock.now).good()).isFalse();
        house.revoke(RecordBody.PERSON, a.id());
        house.revoke(RecordBody.PERSON, b.id());
        assertThat(house.list.person(a.id(), house.clock.now).problem()).isEqualTo("it was revoked");
        assertThat(house.refusal(house.signed(house.use(other), a))).isEqualTo("its signer may not give this: they do not count, it was revoked");
    }

    @Test
    void a_manager_gives_for_no_longer_than_they_may() {
        var night = house.lenderOn(hub);
        assertThat(add(house.use(friend), night, Duration.ofHours(24)).outcome()).isEqualTo(Outcome.KEPT);
        assertThat(add(house.use(friend), night, Duration.ofHours(24).plusSeconds(1)).outcome()).isEqualTo(Outcome.REFUSED);
    }

    @Test
    void what_the_house_key_says_of_somebody_comes_first() {
        house.grant(house.manage(friend, new Target.People()));
        house.clock.pass(Duration.ofSeconds(1));
        house.add(house.signed(new Person(other.publicKey(), "renamed by a manager"), friend));
        assertThat(house.list.person(other.id(), house.clock.now).body().name()).isEqualTo("other");
    }

    @Test
    void a_further_key_is_signed_for_by_both_ends() {
        var phone = SigningKey.generate();
        assertThat(house.refusal(house.signed(new OwnKey(phone.publicKey(), "phone", new byte[64]), friend))).as("the phone did not agree").isEqualTo("the key has not signed that it is theirs");
        assertThat(house.refusal(house.signed(OwnKey.of(phone, other.id(), "phone"), friend))).as("it agreed to somebody else").isEqualTo("the key has not signed that it is theirs");
        house.add(house.signed(OwnKey.of(phone, friend.id(), "phone"), friend));
        assertThat(house.list.keyOf(friend.id(), phone.id(), house.clock.now)).isPresent();
        assertThat(house.list.keyOf(other.id(), phone.id(), house.clock.now)).isEmpty();
        assertThat(house.refusal(house.signed(OwnKey.of(SigningKey.generate(), friend.id(), "x"), phone))).as("a further key adds no keys").isEqualTo("only the person whose key it is may sign this");
        assertThat(house.refusal(house.signed(OwnKey.of(SigningKey.generate(), phone.id(), "x"), phone))).as("not even to itself").isEqualTo("the key has not signed that it is theirs");
        house.revoke(RecordBody.PERSON, friend.id());
        assertThat(house.refusal(house.signed(OwnKey.of(SigningKey.generate(), friend.id(), "x"), friend))).startsWith("only the person whose key it is may sign this: they do not count");
    }

    @Test
    void nothing_lasts_longer_than_it_may() {
        assertThat(add(house.use(friend), house.key, Duration.ofDays(367)).reason()).isEqualTo("it lasts too long");
        assertThat(add(house.use(friend), house.key, Duration.ZERO).reason()).as("no end").isEqualTo("it lasts too long");
        assertThat(add(new Invitation(SigningKey.generate().publicKey()), house.key, Duration.ofMinutes(11)).reason()).isEqualTo("it lasts too long");
        assertThat(add(house.machineBody(SigningKey.generate(), "m", true, true), house.key, Duration.ZERO).reason()).isEqualTo("it lasts too long");
        assertThat(add(house.machineBody(SigningKey.generate(), "m", true, true), house.key, Protocol.LONGEST_RECORD).outcome()).isEqualTo(Outcome.KEPT);
    }

    @Test
    void a_record_of_another_house_another_version_or_tomorrow_is_refused() {
        var now = house.clock.now;
        assertThat(house.refusal(HouseRecord.sign(house.use(friend), new TestHouse().id(), house.key, now, now, TestHouse.YEAR))).isEqualTo("it is of another house");
        var r = house.signed(house.use(friend), house.key);
        assertThat(house.refusal(new HouseRecord(4, r.type(), r.houseId(), r.id(), r.signerId(), r.inNameOf(), r.signedAt(), r.since(), r.validForSeconds(), r.body(), r.signature()))).isEqualTo("it is of another protocol version");
        assertThat(house.refusal(HouseRecord.sign(house.use(friend), house.id(), house.key, now.plus(Duration.ofMinutes(6)), now, TestHouse.YEAR))).isEqualTo("it is dated in the future");
    }

    @Test
    void nothing_has_counted_since_tomorrow() {
        var now = house.clock.now;
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> HouseRecord.sign(house.use(friend), house.id(), house.key, now, now.plusSeconds(1), TestHouse.YEAR)).hasMessageContaining("counts from later than it was signed");
    }

    @Test
    void a_record_is_small_and_names_things_as_they_are_named() {
        assertThat(add(house.machineBody(SigningKey.generate(), "x".repeat(17_000), true, true), house.key, TestHouse.YEAR).reason()).isEqualTo("it is too large");
        var good = house.signed(house.use(friend), house.key);
        for (var broken : List.of("owner=x", "who=friend", "who=person x", "on=the moon", "may=", "limits=lots", "limits=at-once", "when=tomorrow", "holds=maybe", "counted=twice", "machine=x",
                "data=photos", "group=friends", "noticeSeconds=soon", "noticeSeconds=-1")) {
            var field = broken.substring(0, broken.indexOf('='));
            var value = broken.substring(broken.indexOf('=') + 1);
            var body = new TreeMap<>(good.body());
            body.put(field, value.isEmpty() ? List.of() : List.of(value));
            assertThat(house.refusal(as(good, house.key, house.id(), good.validForSeconds(), body))).as(broken).startsWith("it cannot be read");
            body.remove(field);
            assertThat(house.refusal(as(good, house.key, house.id(), good.validForSeconds(), body))).as("without " + field).startsWith("it cannot be read");
        }
    }

    /** Found in review: the cap was for each key, and keys cost nothing. */
    @Test
    void nobody_fills_the_list_whatever_number_of_keys_they_have() {
        var keys = new java.util.ArrayList<>(List.of(friend));
        for (int i = 0; i < 9; i++) keys.add(house.furtherKeyOf(friend));
        for (int i = 0; i < Protocol.MOST_RECORDS_OF_ONE; i++) {
            var by = keys.get(i % keys.size());
            assertThat(house.refusal(house.signed(TestHouse.in(new GroupName(friend.id(), "g" + i), other.id()), by, Duration.ofHours(1)))).isEmpty();
        }
        assertThat(house.signedInTheNameOf(friend)).isEqualTo(Protocol.MOST_RECORDS_OF_ONE);
        house.clock.pass(Duration.ofSeconds(1));
        for (var by : keys) { // each has its share, and what is more is the newest of the one with the most
            assertThat(house.refusal(house.signed(TestHouse.in(new GroupName(friend.id(), "one-more"), other.id()), by, Duration.ofHours(1)))).isEqualTo("its signer has signed too much");
        }
        assertThat(house.signedInTheNameOf(friend)).isEqualTo(Protocol.MOST_RECORDS_OF_ONE);
        for (var by : keys) assertThat(house.list.records(house.clock.now).stream().filter(r -> r.signerId().equals(by.id()) && r.type().equals(RecordBody.MEMBERSHIP)).count()).isEqualTo(200);
        house.clock.pass(Duration.ofHours(2));
        assertThat(house.refusal(house.signed(TestHouse.in(new GroupName(friend.id(), "one-more"), other.id()), friend, Duration.ofHours(1)))).as("when they have ended there is room").isEmpty();
    }

    /** Found in review: a key that lost its own place left what it had signed behind, uncounted, and there was room again. */
    @Test
    void nor_by_crowding_out_their_own_keys() {
        var t = house.clock.now;
        var phone = SigningKey.generate();
        var mine = new GroupName(friend.id(), "mine");
        house.add(house.dated(OwnKey.of(phone, friend.id(), "phone"), friend, t.plusSeconds(240), t.minus(Duration.ofDays(1)), Duration.ofDays(30)));
        var early = house.add(house.dated(TestHouse.in(mine, other.id()), phone, t.minus(Duration.ofHours(5)), t.minus(Duration.ofHours(5)), Duration.ofDays(30)));
        for (int i = 0; i < Protocol.MOST_KEYS_OF_ONE; i++) { // each older than the phone's
            house.add(house.dated(OwnKey.of(SigningKey.generate(), friend.id(), "k" + i), friend, t, t, Duration.ofDays(30)));
        }
        assertThat(house.list.keyOf(friend.id(), phone.id(), t)).isEmpty();
        assertThat(house.problem(early)).as("what it signed does not count without it").isNotEmpty();
        for (int i = 0; i < Protocol.MOST_RECORDS_OF_ONE; i++) {
            house.add(house.dated(TestHouse.in(mine, SigningKey.generate().id()), friend, t.minusMillis(i), t.minusMillis(i), Duration.ofDays(30)));
        }
        assertThat(house.signedInTheNameOf(friend)).isEqualTo(Protocol.MOST_RECORDS_OF_ONE);
        assertThat(house.list.records(house.clock.now)).as("and it makes room first").noneMatch(r -> r.signerId().equals(phone.id()));
        assertThat(house.refusal(house.dated(OwnKey.of(SigningKey.generate(), friend.id(), "one more"), friend, t.plusSeconds(1), t, Duration.ofDays(30)))).isEqualTo("its signer has signed too much");
        var fresh = new HouseList(house.key.publicKey());
        house.list.records(house.clock.now).forEach(r -> fresh.add(r, house.clock.now));
        assertThat(fresh.digest(house.clock.now)).isEqualTo(house.list.digest(house.clock.now));
    }

    /** The record that names a phone can be the newest its person signed. If it went for want of room, so would all the phone signed. */
    @Test
    void a_phone_does_not_go_because_its_person_signed_much_else() {
        var t = house.clock.now;
        house.clock.pass(Duration.ofMinutes(1));
        var phone = house.furtherKeyOf(friend);
        var club = house.add(house.signed(TestHouse.in(new GroupName(friend.id(), "club"), other.id()), phone));
        for (int i = 0; i < Protocol.MOST_RECORDS_OF_ONE + 50; i++) {
            house.list.add(house.dated(TestHouse.in(new GroupName(friend.id(), "g" + i), other.id()), friend, t.plusMillis(i), t, Duration.ofDays(30)), house.clock.now);
        }
        assertThat(house.list.keyOf(friend.id(), phone.id(), house.clock.now)).isPresent();
        assertThat(house.problem(club)).isEmpty();
        assertThat(house.signedInTheNameOf(friend)).isEqualTo(Protocol.MOST_RECORDS_OF_ONE);
    }

    @Test
    void what_there_was_no_room_for_does_not_count_either() {
        var t = house.clock.now;
        var photos = new Target.Data("photos");
        var helper = house.person("helper");
        var club = new GroupName(friend.id(), "club");
        house.add(HouseRecord.sign(Grant.of(friend.id(), new Who.Group(club), photos, t, Grant.READ), house.id(), friend, t, t, TestHouse.YEAR));
        house.add(HouseRecord.sign(TestHouse.in(club, other.id()), house.id(), friend, t, t, TestHouse.YEAR));
        house.add(HouseRecord.sign(Grant.of(friend.id(), TestHouse.the(helper.id()), photos, t, Grant.MANAGE), house.id(), friend, t, t, TestHouse.YEAR));
        house.add(HouseRecord.sign(Grant.of(friend.id(), TestHouse.the(box.id()), photos, t, Grant.READ), house.id(), helper, t, t, TestHouse.YEAR));
        var theirs = new Thing.Data(TestHouse.photosOf(friend));
        var third = house.person("third");
        var early = t.minus(Duration.ofHours(5));
        house.add(HouseRecord.sign(TestHouse.in(club, third.id()), house.id(), friend, early, early, TestHouse.YEAR)); // old enough to stay
        assertThat(house.list.may(other.id(), theirs, Grant.READ, t)).isTrue();
        assertThat(house.list.may(third.id(), theirs, Grant.READ, t)).isTrue();
        assertThat(house.list.allowances(helper.id(), theirs, Grant.MANAGE, t)).hasSize(1);
        for (int i = 0; i < Protocol.MOST_RECORDS_OF_ONE; i++) { // older ones, which stay
            var at = t.minusSeconds(60).minusMillis(i);
            house.list.add(HouseRecord.sign(TestHouse.in(club, SigningKey.generate().id()), house.id(), friend, at, at, TestHouse.YEAR), t);
        }
        assertThat(house.list.isMember(other.id(), club, t)).isFalse();
        assertThat(house.list.allowances(helper.id(), theirs, Grant.MANAGE, t)).isEmpty();
        var fresh = new HouseList(house.key.publicKey());
        house.list.records(house.clock.now).forEach(r -> fresh.add(r, t));
        assertThat(fresh.digest(t)).isEqualTo(house.list.digest(t));
        assertThat(house.list.records(house.clock.now)).noneMatch(r -> r.type().equals(RecordBody.GRANT) && r.signerId().equals(friend.id()));
        assertThat(house.list.isMember(third.id(), club, t)).isTrue();
        assertThat(house.list.may(third.id(), theirs, Grant.READ, t)).as("a place in the group, and no grant to it any more").isFalse();
    }

    // ── in whose name ──

    /** Found in review: the list worked out from the key whom a record spoke for, and a key can be more than one person's in turn. */
    @Test
    void a_record_says_in_whose_name_it_is_and_the_key_must_be_theirs() {
        var phone = house.furtherKeyOf(friend);
        var now = house.clock.now;
        var photos = Grant.of(friend.id(), TestHouse.the(other.id()), new Target.Data("photos"), now, Grant.READ);
        java.util.function.BiFunction<String, SigningKey, String> signed = (name, by) -> house.refusal(HouseRecord.sign(photos, house.id(), name, by, now, now, Duration.ofDays(1)));
        assertThat(signed.apply(friend.id(), other)).as("somebody else's key").isEqualTo("this list does not know who signed it");
        assertThat(signed.apply(friend.id(), house.key)).as("the house key opens nobody's data").startsWith("only the house key signs in the name of the house");
        assertThat(signed.apply(house.id(), friend)).startsWith("only the house key signs in the name of the house");
        assertThat(signed.apply(other.id(), other)).as("in their own name, about what is not theirs").isEqualTo("its signer may not give this");
        assertThat(signed.apply(phone.id(), phone)).as("a further key is nobody by itself").isEqualTo("this list does not know who signed it");
        assertThat(signed.apply(friend.id(), phone)).isEmpty();
    }

    @Test
    void a_name_cannot_be_changed_on_the_way() {
        var phone = house.furtherKeyOf(friend);
        house.add(house.signed(OwnKey.of(phone, other.id(), "shared"), other)); // a computer two people use
        var now = house.clock.now;
        var r = HouseRecord.sign(TestHouse.in(new GroupName(friend.id(), "club"), other.id()), house.id(), friend.id(), phone, now, now, Duration.ofDays(1));
        var changed = new HouseRecord(r.version(), r.type(), r.houseId(), r.id(), r.signerId(), other.id(), r.signedAt(), r.since(), r.validForSeconds(), r.body(), r.signature());
        assertThat(house.refusal(changed)).isEqualTo("its signature is not good");
        assertThat(house.refusal(r)).isEmpty();
    }

    @Test
    void a_key_that_two_people_use_gives_neither_what_is_the_others() {
        var shared = house.furtherKeyOf(friend);
        house.add(house.signed(OwnKey.of(shared, other.id(), "shared"), other));
        var now = house.clock.now;
        var friends = Grant.of(friend.id(), TestHouse.the(box.id()), new Target.Data("photos"), now, Grant.READ);
        assertThat(house.refusal(HouseRecord.sign(friends, house.id(), other.id(), shared, now, now, Duration.ofDays(1)))).isEqualTo("its signer may not give this");
        assertThat(house.refusal(HouseRecord.sign(friends, house.id(), friend.id(), shared, now, now, Duration.ofDays(1)))).isEmpty();
    }

    /** Found in review: the oldest stayed, so whoever had a stolen phone dated things back and pushed out what its person had signed. */
    @Test
    void what_a_stolen_phone_signs_takes_no_room_from_its_person() {
        var phone = house.furtherKeyOf(friend);
        var t = house.clock.now;
        house.clock.pass(Duration.ofHours(1));
        var photos = new Target.Data("photos");
        var share = house.add(house.signed(Grant.of(friend.id(), TestHouse.the(other.id()), photos, house.clock.now, Grant.READ), friend));
        for (int i = 0; i < Protocol.MOST_RECORDS_OF_ONE + 10; i++) {
            var r = house.dated(TestHouse.in(new GroupName(friend.id(), "g" + i), other.id()), phone, t.plusMillis(1 + i), t, Duration.ofDays(30));
            house.list.add(r, house.clock.now);
            house.list.add(house.dated(Revocation.of(r), phone, t.plusMillis(1 + i), t, Duration.ofDays(31)), house.clock.now); // and fills the room for what is taken back
        }
        assertThat(house.problem(share)).isEmpty();
        assertThat(house.refusal(house.signed(TestHouse.in(new GroupName(friend.id(), "club"), other.id()), friend))).as("there is room for more").isEmpty();
        house.add(house.signed(Revocation.of(share), friend));
        assertThat(house.problem(share)).as("and to take back").isEqualTo("it was revoked");
        assertThat(house.signedInTheNameOf(friend)).isEqualTo(Protocol.MOST_RECORDS_OF_ONE);
    }

    /** Found in review: the end was worked out before the length was looked at, and the list threw instead of refusing. */
    @Test
    void what_would_end_after_the_end_of_time_is_refused_like_anything_too_long() {
        var club = house.add(house.signed(TestHouse.in(new GroupName(friend.id(), "club"), other.id()), friend));
        var now = house.clock.now;
        for (long seconds : new long[]{Long.MAX_VALUE / 2, Long.MAX_VALUE / 1000, Protocol.LONGEST_RECORD.toSeconds() + 1}) {
            for (var body : List.of(Revocation.of(club), TestHouse.in(new GroupName(friend.id(), "x"), other.id()), Grant.of(friend.id(), new Who.Everyone(), new Target.Everything(), now, Grant.USE))) {
                assertThat(house.refusal(house.dated(body, friend, now, now, Duration.ofSeconds(seconds)))).as(body.type()).contains("last");
            }
        }
        var server = house.machine("server");
        var model = Offer.of(Offer.MODEL, "m");
        var door = house.lender(server, model);
        house.grant(house.use(friend));
        var proof = house.dated(Revocation.of(club), friend, now, now, Duration.ofSeconds(Long.MAX_VALUE / 2));
        assertThat(door.consider(house.request(TestHouse.chat().with(proof), friend, server, server, model)).verdict()).as("nor does it stop a door").isEqualTo(AdmissionGate.Verdict.ADMIT);
    }

    /** Which of several gives way is written in the document, so that every copy, in whatever language, comes to the same. */
    @Test
    void of_keys_that_signed_equally_many_the_one_with_the_larger_id_gives_way() {
        for (int round = 0; round < 4; round++) {
            var person = house.person("person");
            var keys = new java.util.ArrayList<>(List.of(person, house.furtherKeyOf(person), house.furtherKeyOf(person)));
            keys.sort(java.util.Comparator.comparing(SigningKey::id));
            var t = house.clock.now;
            for (int i = 0; i <= Protocol.MOST_RECORDS_OF_ONE; i++) { // 667 each, which is one too many
                house.list.add(house.dated(TestHouse.in(new GroupName(person.id(), "g" + i), other.id()), keys.get(2 - i % 3), t.plusMillis(i), t, Duration.ofDays(1)), t.plusSeconds(5));
            }
            assertThat(keys.stream().map(k -> house.list.records(t).stream().filter(r -> r.signerId().equals(k.id()) && r.type().equals(RecordBody.MEMBERSHIP)).count())).containsExactly(667L, 667L, 666L);
        }
    }

    /** The list refused what such a person signed, and still answered that they may manage. */
    @Test
    void whoever_is_said_to_manage_something_is_believed_when_they_do() {
        var admins = house.group("admins");
        house.grant(Grant.of(house.id(), new Who.Group(admins), new Target.Everything(), house.clock.now, Grant.MANAGE));
        var admin = house.person("admin");
        house.join(admins, admin, house.key);
        house.join(admins, friend, admin); // an admin may run the group, but this makes nobody an admin
        var doorkeeper = house.person("doorkeeper");
        house.grant(house.manage(doorkeeper, new Target.People()));
        var guest = SigningKey.generate();
        house.add(house.signed(new Person(guest.publicKey(), "guest"), doorkeeper));
        house.grant(house.manage(guest, new Target.Everything())); // let in by a manager, and managing is for those the house key let in
        for (var who : List.of(admin, friend, guest, doorkeeper)) {
            boolean believed = house.refusal(house.signed(house.use(other), who, Duration.ofDays(1))).isEmpty();
            var model = new Thing.OfferOf(house.id(), box.id(), Offer.of(Offer.MODEL, "m"));
            assertThat(house.list.may(who.id(), model, Grant.MANAGE, house.clock.now)).isEqualTo(believed);
            assertThat(house.list.allowances(who.id(), model, Grant.MANAGE, house.clock.now).isEmpty()).isEqualTo(!believed);
            assertThat(believed).isEqualTo(who == admin);
        }
        assertThat(house.list.may(doorkeeper.id(), new Thing.People(house.id()), Grant.MANAGE, house.clock.now)).isTrue();
    }
}
