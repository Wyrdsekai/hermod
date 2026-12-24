package org.wyrdsekai.hermod;

import org.junit.jupiter.api.Test;
import org.wyrdsekai.hermod.HouseList.Outcome;
import org.wyrdsekai.hermod.RecordBody.Grant;
import org.wyrdsekai.hermod.RecordBody.Membership;
import org.wyrdsekai.hermod.RecordBody.OwnKey;
import org.wyrdsekai.hermod.RecordBody.Person;
import org.wyrdsekai.hermod.RecordBody.Revocation;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;

/** Copies that heard the same records give the same answers, in any order, and two copies that meet become one. */
class TwoCopiesOfTheListAgreeTest {

    private final TestHouse house = new TestHouse();
    private final Offer offer = Offer.of(Offer.MODEL, "m");

    private static void meet(HouseList a, HouseList b, Instant now) {
        var toB = a.lacking(b.digest(now), now);
        var toA = b.lacking(a.digest(now), now);
        toB.forEach(r -> b.add(r, now));
        toA.forEach(r -> a.add(r, now));
    }

    @Test
    void in_whatever_order_the_records_arrive() {
        var random = new Random(42);
        var machines = List.of(house.machine("one"), house.machine("two"));
        var people = new ArrayList<SigningKey>();
        for (int i = 0; i < 6; i++) people.add(house.person("person " + i));
        var keys = new ArrayList<SigningKey>(people); // whoever may sign: people, and then their further keys
        var names = new HashMap<String, String>();
        people.forEach(p -> names.put(p.id(), p.id()));
        names.put(house.id(), house.id());
        var made = new ArrayList<>(house.list.records(house.clock.now));
        var t = house.clock.now;
        for (int i = 0; i < 4; i++) {
            var k = SigningKey.generate();
            made.add(HouseRecord.sign(OwnKey.of(k, people.get(i).id(), "further"), house.id(), people.get(i), t, t, Duration.ofDays(200)));
            keys.add(k);
            names.put(k.id(), people.get(i).id());
        }
        var groups = List.of(house.group("a"), house.group("b"), new GroupName(people.get(0).id(), "mine"));
        var targets = List.of(new Target.Everything(), Target.Offers.ofKind(Offer.MODEL), new Target.Members("a"), new Target.People(), new Target.Data(""));
        for (int i = 0; i < 160; i++) {
            var at = t.plusMillis(random.nextInt(40));
            var lasts = Duration.ofMinutes(5 + random.nextInt(55));
            var by = random.nextInt(3) == 0 ? house.key : keys.get(random.nextInt(keys.size()));
            var owner = random.nextInt(4) == 0 ? people.get(random.nextInt(3)).id() : house.id();
            var person = people.get(random.nextInt(people.size()));
            Who who = random.nextBoolean() ? TestHouse.the(person.id()) : new Who.Group(new GroupName(owner, "a"));
            var target = targets.get(random.nextInt(targets.size()));
            boolean onlyManaged = target instanceof Target.Members || target instanceof Target.People;
            RecordBody body = switch (random.nextInt(10)) {
                case 0, 1 -> TestHouse.in(groups.get(random.nextInt(groups.size())), person.id());
                case 2, 3 -> Grant.of(owner, who, target, at, Grant.MANAGE);
                case 4, 5 -> Grant.of(owner, who, onlyManaged ? new Target.Everything() : target, at, random.nextBoolean() ? Grant.USE : Grant.READ);
                case 6 -> new Person(person.publicKey(), "renamed " + i);
                case 7 -> { var r = made.get(random.nextInt(made.size())); yield r.type().equals(RecordBody.REVOCATION) || r.type().equals(RecordBody.HOUSE) ? TestHouse.in(groups.get(0), person.id()) : Revocation.of(r); }
                case 8 -> house.machineBody(machines.get(random.nextInt(2)), "renamed " + i, true, true);
                default -> random.nextInt(8) == 0 ? Revocation.ofKey(keys.get(random.nextInt(keys.size())).id()) : TestHouse.in(groups.get(0), person.id());
            };
            // Some were read as somebody else, and some of those who are renamed get their name back.
            var firstName = "person " + people.indexOf(person);
            var read = i % 11 == 0 ? "somebody else" : firstName;
            if (body instanceof Grant g && g.who() instanceof Who.Person p) body = new Grant(g.ownerId(), new Who.Person(p.id(), read), g.on(), g.may(), g.limits(), g.together(), g.when(), g.start(), g.holds(), g.notice(), g.longest(), g.renews());
            if (body instanceof Membership m) body = new Membership(m.group(), m.personId(), read);
            if (body instanceof Person p && i % 5 != 0) body = new Person(p.key(), firstName);
            if (body instanceof Revocation v) lasts = v.isOfKey() ? Duration.ZERO : Protocol.LONGEST_RECORD;
            made.add(HouseRecord.sign(body, house.id(), names.get(by.id()), by, at, at, lasts));
        }
        house.clock.pass(Duration.ofSeconds(1));

        var expected = new ArrayList<Map<String, String>>();
        var interesting = new HashSet<String>();
        for (int run = 0; run < 25; run++) {
            Collections.shuffle(made, random);
            var copy = new HouseList(house.key.publicKey());
            // What arrives before whoever signed it was let in is refused, and sent again when the copies next meet. Each
            // meeting can bring somebody who brings somebody, so it takes a few.
            for (int pass = 0; pass < 5; pass++) made.forEach(r -> copy.add(r, house.clock.now));
            int i = 0;
            for (var later : List.of(Duration.ZERO, Duration.ofMinutes(20), Duration.ofMinutes(45), Duration.ofHours(30), Duration.ofDays(367))) {
                var now = house.clock.now.plus(later);
                var got = answers(copy, machines, people, now);
                got.putAll(copy.digest(now));
                if (run == 0) expected.add(got);
                assertThat(got).as("run %d, after %s", run, later).isEqualTo(expected.get(i++));
                got.values().stream().filter(v -> v.length() < 10).forEach(interesting::add);
            }
        }
        assertThat(interesting).as("the scenario says something only if some answers are yes and some no").contains("yes", "no");
        assertThat(expected.get(0)).isNotEqualTo(expected.get(1));
        assertThat(expected.get(1)).isNotEqualTo(expected.get(3));
    }

    /** Everything that can be asked, answered. */
    private Map<String, String> answers(HouseList l, List<SigningKey> machines, List<SigningKey> people, Instant now) {
        var all = new TreeMap<String, String>();
        for (var m : machines) all.put("machine " + m.id(), l.machine(m.id(), now).good() ? l.machine(m.id(), now).body().name() : "no");
        for (var p : people) {
            all.put("person " + p.id(), l.person(p.id(), now).good() ? l.person(p.id(), now).body().name() : "no");
            var things = new ArrayList<Thing>(List.of(new Thing.OfferOf(house.id(), machines.get(0).id(), offer), new Thing.People(house.id()), new Thing.Members(house.group("a"))));
            people.forEach(o -> things.add(new Thing.Data(TestHouse.photosOf(o))));
            for (var t : things) for (var verb : List.of(Grant.USE, Grant.READ, Grant.MANAGE)) all.put(p.id() + verb + t, l.may(p.id(), t, verb, now) ? "yes" : "no");
        }
        return all;
    }

    @Test
    void even_about_two_versions_signed_at_the_same_moment() {
        var hub = SigningKey.generate();
        var versions = new ArrayList<HouseRecord>();
        for (int i = 0; i < 8; i++) {
            versions.add(HouseRecord.sign(house.machineBody(hub, "name " + i, true, true), house.id(), house.key, house.clock.now, house.clock.now, TestHouse.YEAR));
        }
        var chosen = new HashSet<String>();
        for (int run = 0; run < 20; run++) {
            Collections.shuffle(versions, new Random(run));
            var copy = new HouseList(house.key.publicKey());
            versions.forEach(r -> copy.add(r, house.clock.now));
            chosen.add(copy.machine(hub.id(), house.clock.now).body().name());
        }
        assertThat(chosen).hasSize(1);
    }

    @Test
    void two_copies_that_meet_each_give_what_the_other_lacks() {
        var old = house.machine("old");
        var home = house.machine("home");
        var friend = house.person("friend");
        var lender = house.lenderOn(home);
        var laptop = new HouseList(house.key.publicKey());
        var hub = new HouseList(house.key.publicKey());
        house.list.records(house.clock.now).forEach(r -> { laptop.add(r, house.clock.now); hub.add(r, house.clock.now); });

        // While the hub was off, the laptop approved a machine and revoked another; while the laptop was away, the hub lent something.
        var fresh = house.signed(house.machineBody(SigningKey.generate(), "fresh", true, true), house.key);
        assertThat(laptop.add(fresh, house.clock.now).outcome()).isEqualTo(Outcome.KEPT);
        assertThat(laptop.add(laptop.next(Revocation.ofRecord(RecordBody.MACHINE, old.id()), house.key, Duration.ZERO, house.clock.now), house.clock.now).outcome()).isEqualTo(Outcome.KEPT);
        var loan = house.signed(house.use(friend), lender, Duration.ofHours(1));
        assertThat(hub.add(loan, house.clock.now).outcome()).isEqualTo(Outcome.KEPT);

        meet(laptop, hub, house.clock.now);
        assertThat(hub.machine(old.id(), house.clock.now).good()).as("the hub hears of the revocation").isFalse();
        assertThat(hub.machine(fresh.id(), house.clock.now).good()).isTrue();
        assertThat(laptop.problemWith(loan, house.clock.now)).as("and the laptop of the loan").isEmpty();
        assertThat(laptop.digest(house.clock.now)).isEqualTo(hub.digest(house.clock.now));
        assertThat(laptop.lacking(hub.digest(house.clock.now), house.clock.now)).as("nothing more to say").isEmpty();
    }

    @Test
    void a_new_copy_gets_everything_in_one_go() {
        var home = house.machine("home");
        var admin = house.person("admin");
        house.grant(house.manage(admin, new Target.Everything()));
        var phone = house.furtherKeyOf(admin);
        var guest = SigningKey.generate();
        house.add(house.signed(new Person(guest.publicKey(), "guest"), phone)); // let in by a further key of somebody
        house.furtherKeyOf(guest);
        var loan = house.add(house.signed(house.use(guest), phone, Duration.ofHours(3)));
        house.add(house.signed(Revocation.of(loan), admin));
        house.add(house.signed(TestHouse.in(new GroupName(guest.id(), "friends"), admin.id()), guest));
        house.lenderOn(home);
        var empty = new HouseList(house.key.publicKey());
        meet(house.list, empty, house.clock.now);
        assertThat(empty.digest(house.clock.now)).isEqualTo(house.list.digest(house.clock.now)).hasSize(house.list.records(house.clock.now).size());
        assertThat(house.list.lacking(empty.digest(house.clock.now), house.clock.now)).isEmpty();
    }

    @Test
    void an_older_wider_version_does_not_come_back_when_the_newer_one_has_ended() {
        var phone = SigningKey.generate();
        var wide = house.signed(house.machineBody(phone, "phone", true, true), house.key);
        house.add(wide);
        house.add(house.signed(house.machineBody(phone, "phone", true, false), house.key, Duration.ofDays(30)));
        for (int day = 0; day < 364; day += 7) {
            house.list.add(wide, house.clock.now); // a machine that was off still has it
            var found = house.list.machine(phone.id(), house.clock.now);
            assertThat(found.good() && found.body().shares()).as("day %d", day).isFalse();
            house.clock.pass(Duration.ofDays(7));
        }
    }

    @Test
    void a_type_nobody_knows_yet_is_kept_and_passed_on() {
        var draft = new HouseRecord(Protocol.VERSION, "pairing", house.id(), SigningKey.generate().id(), house.id(), house.id(), house.clock.now, house.clock.now, 86400, Map.of("browser", List.of("a", "b")), new byte[0]);
        var later = new HouseRecord(draft.version(), draft.type(), draft.houseId(), draft.id(), draft.signerId(), draft.inNameOf(), draft.signedAt(), draft.since(), draft.validForSeconds(), draft.body(), house.key.sign(draft.signedBytes()));
        house.add(later);
        var other = new HouseList(house.key.publicKey());
        meet(house.list, other, house.clock.now);
        assertThat(other.records(house.clock.now)).contains(later);
        var friend = house.person("friend");
        var byFriend = new HouseRecord(draft.version(), draft.type(), draft.houseId(), draft.id(), friend.id(), friend.id(), draft.signedAt(), draft.since(), draft.validForSeconds(), draft.body(), new byte[0]);
        var signed = new HouseRecord(draft.version(), draft.type(), draft.houseId(), draft.id(), friend.id(), friend.id(), draft.signedAt(), draft.since(), draft.validForSeconds(), draft.body(), friend.sign(byFriend.signedBytes()));
        assertThat(house.refusal(signed)).as("but not from just anyone").isEqualTo("only the house key may sign what this version does not know");
        house.revoke(later);
        assertThat(house.problem(later)).isEqualTo("it was revoked");
    }

    /** Found in review: a full copy refused whatever came last, so two that filled up in another order never agreed. */
    @Test
    void also_when_somebody_signed_more_than_there_is_room_for() {
        var guest = house.person("guest");
        var made = new ArrayList<HouseRecord>();
        for (int i = 0; i < Protocol.MOST_RECORDS_OF_ONE + 20; i++) {
            made.add(house.signed(TestHouse.in(new GroupName(guest.id(), "g" + i), guest.id()), guest, Duration.ofDays(30)));
            house.clock.pass(Duration.ofMillis(i % 3));
        }
        var now = house.clock.now;
        var copies = new ArrayList<HouseList>();
        for (int c = 0; c < 3; c++) {
            var copy = new HouseList(house.key.publicKey());
            house.list.records(house.clock.now).forEach(r -> copy.add(r, now));
            made.forEach(r -> copy.add(r, now));
            copies.add(copy);
            if (c == 0) Collections.reverse(made); else Collections.shuffle(made, new Random(7));
        }
        for (var copy : copies) {
            meet(copies.get(0), copy, now);
            assertThat(copy.digest(now)).isEqualTo(copies.get(0).digest(now));
            assertThat(copy.lacking(copies.get(0).digest(now), now)).isEmpty();
        }
    }

    /** Found in review: a manager's revocation was held against the newest word about somebody, whoever's that was. */
    @Test
    void also_about_a_managers_revocation_and_the_houses_own_word() {
        var doorkeeper = house.person("doorkeeper");
        house.grant(house.manage(doorkeeper, new Target.People()));
        var base = house.list.records(house.clock.now);
        var x = SigningKey.generate();
        var letIn = house.add(house.signed(new Person(x.publicKey(), "x"), doorkeeper));
        house.clock.pass(Duration.ofMinutes(1));
        var undo = house.add(house.signed(Revocation.of(letIn), doorkeeper));
        house.clock.pass(Duration.ofMinutes(1));
        var byHouse = house.add(house.signed(new Person(x.publicKey(), "x"), house.key));
        var now = house.clock.now;
        for (var order : List.of(List.of(letIn, undo, byHouse), List.of(letIn, byHouse, undo), List.of(byHouse, letIn, undo))) {
            var copy = new HouseList(house.key.publicKey());
            base.forEach(r -> copy.add(r, now));
            order.forEach(r -> copy.add(r, now));
            assertThat(copy.digest(now)).isEqualTo(house.list.digest(now));
            assertThat(copy.person(x.id(), now).good()).isTrue();
        }
    }

    @Test
    void nor_is_anything_said_about_what_somebody_gave_who_gives_no_more() {
        var admin = house.person("admin");
        var friend = house.person("friend");
        var manage = house.grant(house.manage(admin, new Target.Everything()));
        var loan = house.add(house.signed(house.use(friend), admin, Duration.ofDays(3)));
        house.add(house.signed(Revocation.of(loan), admin));
        house.revoke(manage);
        var other = new HouseList(house.key.publicKey());
        meet(house.list, other, house.clock.now);
        assertThat(house.list.lacking(other.digest(house.clock.now), house.clock.now)).as("a revocation that the other would not take").isEmpty();
        assertThat(other.digest(house.clock.now)).isEqualTo(house.list.digest(house.clock.now));
    }

    /** Found in review: each newer version of a record had the whole list worked through again. A guard, not a measurement. */
    @Test
    void what_one_record_costs_does_not_grow_with_the_list() {
        var guest = house.person("guest");
        long small = newerVersions(guest);
        for (int i = 0; i < 4_000; i++) house.add(house.signed(Grant.of(house.id(), TestHouse.the(guest.id()), Target.Offers.ofKind("k" + i), house.clock.now, Grant.USE), house.key));
        assertThat(newerVersions(guest)).isLessThan(small * 5);
    }

    private long newerVersions(SigningKey guest) {
        var made = new ArrayList<HouseRecord>();
        for (int i = 0; i < 300; i++) {
            house.clock.pass(Duration.ofMillis(1));
            made.add(house.dated(new Person(guest.publicKey(), "guest " + i), house.key, house.clock.now, house.clock.now, Duration.ofDays(30)));
        }
        made.subList(0, 100).forEach(house::add);
        var began = System.nanoTime();
        made.subList(100, 300).forEach(house::add);
        return System.nanoTime() - began;
    }

    /** Found in review: what had stopped counting still took up room in the copy that had it, and the other had never been sent it. */
    @Test
    void also_when_what_filled_the_room_has_stopped_counting() {
        var friend = house.person("friend");
        var other = house.person("other");
        var phone = SigningKey.generate();
        house.add(house.signed(OwnKey.of(phone, friend.id(), "phone"), friend, Duration.ofDays(1)));
        var t = house.clock.now;
        for (int i = 0; i < Protocol.MOST_RECORDS_OF_ONE - 5; i++) {
            house.add(house.dated(TestHouse.in(new GroupName(friend.id(), "g" + i), other.id()), phone, t.plusMillis(1 + i), t, Duration.ofDays(30)));
        }
        house.clock.pass(Duration.ofDays(2)); // nobody renewed the phone
        var fresh = new HouseList(house.key.publicKey());
        house.meet(house.list, fresh);
        var club = new GroupName(friend.id(), "club");
        for (int i = 0; i < 20; i++) {
            var r = house.add(house.signed(TestHouse.in(club, house.person("p" + i).id()), friend, Duration.ofDays(30)));
            fresh.add(r, house.clock.now);
        }
        house.meet(house.list, fresh);
        assertThat(fresh.digest(house.clock.now)).isEqualTo(house.list.digest(house.clock.now));
        assertThat(fresh.lacking(house.list.digest(house.clock.now), house.clock.now)).isEmpty();
    }

    @Test
    void also_when_several_keys_of_one_person_signed_more_than_there_is_room_for() {
        var guest = house.person("guest");
        var phone = house.furtherKeyOf(guest);
        var tablet = house.furtherKeyOf(guest);
        var base = house.list.records(house.clock.now);
        var t = house.clock.now;
        house.clock.pass(Duration.ofMinutes(1));
        var made = new ArrayList<HouseRecord>();
        for (int i = 0; i < 300; i++) made.add(house.dated(TestHouse.in(new GroupName(guest.id(), "mine" + i), guest.id()), guest, t.plusMillis(9_000 + i), t, Duration.ofDays(30)));
        for (int i = 0; i < 1_500; i++) for (var k : List.of(phone, tablet)) {
            made.add(house.dated(TestHouse.in(new GroupName(guest.id(), "g" + i), guest.id()), k, t.plusMillis(i % 700), t, Duration.ofDays(30)));
        }
        var digests = new HashSet<Map<String, String>>();
        for (int run = 0; run < 4; run++) {
            Collections.shuffle(made, new Random(run));
            var copy = new HouseList(house.key.publicKey());
            base.forEach(r -> copy.add(r, house.clock.now));
            made.forEach(r -> copy.add(r, house.clock.now));
            digests.add(copy.digest(house.clock.now));
            assertThat(copy.records(house.clock.now).stream().filter(r -> r.signerId().equals(guest.id())).count()).as("the one who signed least loses nothing, and both keys are there").isEqualTo(302);
            assertThat(copy.records(house.clock.now).stream().filter(r -> r.signerId().equals(phone.id())).count()).isEqualTo(850);
        }
        assertThat(digests).hasSize(1);
    }

    /** Found in review: a place in a group was sent before the place that let its signer give it, and was refused. */
    @Test
    void a_new_copy_gets_everything_in_one_go_also_when_one_group_manages_another() {
        var p = house.person("p");
        var h = house.person("h");
        var helpers = new GroupName(p.id(), "helpers");
        house.add(house.signed(TestHouse.in(helpers, h.id()), p));
        house.add(house.signed(Grant.of(p.id(), new Who.Group(helpers), new Target.Members("friends"), house.clock.now, Grant.MANAGE), p));
        for (int i = 0; i < 20; i++) house.add(house.signed(TestHouse.in(new GroupName(p.id(), "friends"), house.person("f" + i).id()), h));
        var fresh = new HouseList(house.key.publicKey());
        house.meet(house.list, fresh);
        assertThat(fresh.digest(house.clock.now)).isEqualTo(house.list.digest(house.clock.now));
    }

    /** Found in review: a phone was sent before the record that lets its person in, if the house key had once let them in too. */
    @Test
    void a_new_copy_gets_the_phone_of_somebody_an_admin_let_in_after_the_house_did() {
        var admin = house.person("admin");
        house.grant(house.manage(admin, new Target.People()));
        var nanny = SigningKey.generate();
        house.add(house.signed(new Person(nanny.publicKey(), "nanny"), house.key, Duration.ofDays(7)));
        house.clock.pass(Duration.ofDays(60));
        house.add(house.signed(new Person(nanny.publicKey(), "nanny"), admin, Duration.ofDays(30)));
        var phone = house.furtherKeyOf(nanny);
        house.add(house.signed(TestHouse.in(new GroupName(nanny.id(), "club"), admin.id()), phone));
        var fresh = new HouseList(house.key.publicKey());
        house.meet(house.list, fresh);
        assertThat(fresh.keyOf(nanny.id(), phone.id(), house.clock.now)).isPresent();
        assertThat(fresh.digest(house.clock.now)).isEqualTo(house.list.digest(house.clock.now));
    }

    /** Found in review: the newer one stood in the way of the older, and was itself nothing that could be passed on. */
    @Test
    void also_about_somebody_whose_newer_way_in_does_not_count_any_more() {
        var admin = house.person("admin");
        house.grant(house.manage(admin, new Target.People()).givingAtMost(Duration.ofDays(30)));
        house.add(house.signed(house.manage(admin, new Target.People()), house.key, Duration.ofDays(2)));
        var other = new HouseList(house.key.publicKey());
        house.meet(house.list, other);
        var guest = SigningKey.generate();
        house.add(house.signed(new Person(guest.publicKey(), "guest"), admin, Duration.ofDays(10)));
        house.meet(house.list, other);
        house.clock.pass(Duration.ofHours(1));
        var longer = house.add(house.signed(new Person(guest.publicKey(), "guest"), admin, Duration.ofDays(60))); // only this copy hears of it
        house.clock.pass(Duration.ofDays(3)); // and the grant that allowed so long has ended
        assertThat(house.problem(longer)).isNotEmpty();
        house.meet(house.list, other);
        var now = house.clock.now;
        assertThat(other.lacking(house.list.digest(now), now)).isEmpty();
        assertThat(house.list.lacking(other.digest(now), now)).isEmpty();
        assertThat(house.list.person(guest.id(), now).good()).isTrue();
        assertThat(other.person(guest.id(), now).good()).isTrue();
    }

    @Test
    void also_about_what_two_people_signed_on_one_computer() {
        var one = house.person("one");
        var two = house.person("two");
        for (var k : List.of(one, two)) house.grant(house.manage(k, new Target.People()));
        var shared = SigningKey.generate();
        for (var k : List.of(one, two)) house.add(house.signed(OwnKey.of(shared, k.id(), "the one in the kitchen"), k));
        var guest = SigningKey.generate();
        var now = house.clock.now;
        for (var k : List.of(one, two)) house.add(HouseRecord.sign(new Person(guest.publicKey(), "guest"), house.id(), k.id(), shared, now, now, Duration.ofDays(1)));
        var fresh = new HouseList(house.key.publicKey());
        house.meet(house.list, fresh);
        assertThat(fresh.lacking(house.list.digest(now), now)).isEmpty();
        assertThat(house.list.lacking(fresh.digest(now), now)).isEmpty();
        assertThat(fresh.records(now)).hasSameSizeAs(house.list.records(now));
    }
}
