package org.wyrdsekai.hermod;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.wyrdsekai.hermod.AdmissionGate.Verdict;
import org.wyrdsekai.hermod.HouseList.Outcome;
import org.wyrdsekai.hermod.RecordBody.Grant;
import org.wyrdsekai.hermod.RecordBody.Membership;
import org.wyrdsekai.hermod.RecordBody.Person;
import org.wyrdsekai.hermod.RecordBody.Revocation;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * One house, and what its people want of it. Each test is a case somebody could name; together they are what the model
 * of owners, groups and grants has to be able to say. It is Wednesday noon UTC, seven in the morning in this house.
 */
class EveryCaseOfTheHouseTest {

    private final TestHouse house = new TestHouse();
    private final SigningKey laptop = house.machine("laptop");
    private final SigningKey server = house.machine("server");
    private final SigningKey tv = house.machine("tv");
    private final Offer model = Offer.of(Offer.MODEL, "small");
    private final Offer bigModel = Offer.of(Offer.MODEL, "large");
    private final Offer card = Offer.of(Offer.CARD, "48 GB");
    private final Offer printer = Offer.of(Offer.SERVICE, "printer");
    private final Offer tvModel = Offer.of(Offer.MODEL, "small");
    private final SigningKey me = house.person("me");
    private final SigningKey partner = house.person("partner");
    private final SigningKey kid = house.person("kid");
    private final TestHouse.Lender serverDoor = house.lender(server, model, bigModel, card, printer);
    private final TestHouse.Lender tvDoor = house.lender(tv, tvModel);

    /** How the owner sets the house up once. After this it is memberships that change, and seldom a grant. */
    @BeforeEach
    void theUsualGroups() {
        var now = house.clock.now;
        var id = house.id();
        house.grant(Grant.of(id, group(GroupName.OWNERS), new Target.Everything(), now, Grant.USE));
        house.grant(Grant.of(id, group(GroupName.OWNERS), new Target.Everything(), now, Grant.MANAGE));
        house.grant(Grant.of(id, group(GroupName.ADMINS), new Target.Everything(), now, Grant.MANAGE));
        house.grant(Grant.of(id, group(GroupName.HOUSEHOLD), Target.Offers.ofKind(Offer.MODEL), now, Grant.USE).limited("tokens-a-day 2000"));
        house.join(house.group(GroupName.OWNERS), me, house.key);
        house.join(house.group(GroupName.ADMINS), partner, house.key);
        house.join(house.group(GroupName.HOUSEHOLD), partner, house.key);
    }

    private Who group(String name) { return new Who.Group(house.group(name)); }

    private AdmissionGate.Decision ask(SigningKey who, TestHouse.Lender door, Offer what, long tokens) {
        return door.consider(house.request(Task.of("inference.chat", what.kind(), "", Map.of(), tokens), who, laptop, door.machine, what));
    }

    private boolean gets(SigningKey who, TestHouse.Lender door, Offer what) { return ask(who, door, what, 1).verdict() == Verdict.ADMIT; }

    private SigningKey letIn(String name, SigningKey by) {
        var k = SigningKey.generate();
        house.add(house.signed(new Person(k.publicKey(), name), by));
        return k;
    }

    private boolean takes(RecordBody body, SigningKey by) { return house.list.add(house.signed(body, by, Duration.ofHours(1)), house.clock.now).outcome() == Outcome.KEPT; }

    @Test
    void the_owner_uses_anything_and_a_second_owner_is_one_membership() {
        for (var o : List.of(model, bigModel, card, printer)) assertThat(gets(me, serverDoor, o)).as(o.kind()).isTrue();
        assertThat(gets(partner, serverDoor, card)).isFalse();
        house.join(house.group(GroupName.OWNERS), partner, house.key);
        assertThat(gets(partner, serverDoor, card)).isTrue();
    }

    @Test
    void the_household_uses_models_with_a_limit_for_each_of_them() {
        house.join(house.group(GroupName.HOUSEHOLD), kid, house.key);
        assertThat(ask(partner, serverDoor, model, 2000).verdict()).isEqualTo(Verdict.ADMIT);
        assertThat(ask(partner, serverDoor, model, 1).reason()).isEqualTo("0 tokens are left for today");
        assertThat(ask(kid, serverDoor, model, 2000).verdict()).as("the other has their own").isEqualTo(Verdict.ADMIT);
        assertThat(ask(kid, serverDoor, card, 1).reason()).isEqualTo("nothing allows you this card");
    }

    @Test
    void an_admin_runs_the_house_from_day_to_day() {
        var guest = letIn("guest", partner);
        assertThat(gets(guest, serverDoor, card)).as("let in, and allowed nothing yet").isFalse();
        var evening = house.add(house.signed(Grant.of(house.id(), TestHouse.the(guest.id()), Target.Offers.one(server.id(), card.id()), house.clock.now, Grant.USE), partner, Duration.ofHours(6)));
        assertThat(gets(guest, serverDoor, card)).isTrue();
        assertThat(gets(guest, serverDoor, model)).as("the card, and nothing else").isFalse();
        house.add(house.signed(Revocation.of(evening), partner));
        assertThat(gets(guest, serverDoor, card)).isFalse();
        house.join(house.group(GroupName.HOUSEHOLD), kid, partner);
        assertThat(gets(kid, serverDoor, model)).isTrue();
    }

    @Test
    void but_an_admin_makes_no_admins_adds_no_machines_and_opens_no_data() {
        assertThat(takes(Grant.of(house.id(), TestHouse.the(kid.id()), new Target.Everything(), house.clock.now, Grant.MANAGE), partner)).isFalse();
        assertThat(takes(house.machineBody(SigningKey.generate(), "mine", true, true), partner)).isFalse();
        assertThat(takes(Grant.of(kid.id(), TestHouse.the(partner.id()), new Target.Data(""), house.clock.now, Grant.READ), partner)).isFalse();
        // They may put somebody in the group of admins; it is not their word that makes a manager of anybody.
        house.join(house.group(GroupName.ADMINS), kid, partner);
        assertThat(takes(new Person(SigningKey.generate().publicKey(), "x"), kid)).isFalse();
    }

    @Test
    void an_admin_for_a_week() {
        var sitter = house.person("sitter");
        house.add(house.signed(TestHouse.in(house.group(GroupName.ADMINS), sitter.id()), house.key, Duration.ofDays(7)));
        var guest = letIn("guest", sitter);
        assertThat(house.list.person(guest.id(), house.clock.now).good()).isTrue();
        house.clock.pass(Duration.ofDays(8));
        assertThat(takes(new Person(SigningKey.generate().publicKey(), "another"), sitter)).isFalse();
        assertThat(house.list.person(guest.id(), house.clock.now).good()).as("and whom they let in goes with them").isFalse();
    }

    @Test
    void somebody_who_may_only_let_people_in() {
        house.grant(house.manage(kid, new Target.People()));
        var friend = letIn("friend", kid);
        assertThat(house.list.person(friend.id(), house.clock.now).good()).isTrue();
        assertThat(takes(house.use(friend), kid)).as("and lend nothing").isFalse();
        assertThat(takes(TestHouse.in(house.group(GroupName.HOUSEHOLD), friend.id()), kid)).isFalse();
    }

    @Test
    void somebody_who_looks_after_one_machine() {
        house.grant(house.manage(kid, Target.Offers.of(tv.id())));
        house.add(house.signed(house.use(partner, tv, tvModel), kid));
        assertThat(takes(house.use(kid, server, card), kid)).as("that machine and no other").isFalse();
        house.add(house.signed(house.use(kid), kid)); // every model: of theirs to give there are only those on the tv
        assertThat(gets(partner, tvDoor, tvModel)).isTrue();
        assertThat(gets(kid, tvDoor, tvModel)).isTrue();
        assertThat(gets(kid, serverDoor, model)).isFalse();
        assertThat(gets(kid, serverDoor, card)).isFalse();
    }

    @Test
    void somebody_who_runs_a_group() {
        house.grant(Grant.of(house.id(), group("chess-club"), Target.Offers.ofKind(Offer.MODEL), house.clock.now, Grant.USE));
        house.grant(house.manage(kid, new Target.Members("chess-club")));
        var friend = house.person("friend");
        house.join(house.group("chess-club"), friend, kid);
        assertThat(gets(friend, serverDoor, model)).isTrue();
        assertThat(takes(TestHouse.in(house.group(GroupName.OWNERS), friend.id()), kid)).as("that group and no other").isFalse();
    }

    @Test
    void the_kid_in_the_afternoon_and_not_in_the_household() {
        house.grant(Grant.of(house.id(), TestHouse.the(kid.id()), Target.Offers.ofKind(Offer.MODEL), house.clock.now, Grant.USE).limited("tokens-a-day 500")
            .at("mon,tue,wed,thu,fri 16:00-20:00", "sat,sun all-day"));
        assertThat(ask(kid, serverDoor, model, 1).reason()).isEqualTo("not at this hour");
        house.clock.now = Instant.parse("2026-12-16T21:00:00Z"); // four in the afternoon there
        assertThat(ask(kid, serverDoor, model, 500).verdict()).isEqualTo(Verdict.ADMIT);
        assertThat(ask(kid, serverDoor, model, 1).verdict()).isEqualTo(Verdict.REFUSE);
        house.clock.now = Instant.parse("2026-12-19T13:00:00Z"); // Saturday morning
        assertThat(gets(kid, serverDoor, model)).isTrue();
    }

    @Test
    void the_kid_is_grounded_and_comes_back_with_everything_they_had() {
        house.join(house.group(GroupName.HOUSEHOLD), kid, house.key);
        var phone = house.furtherKeyOf(kid);
        house.revoke(RecordBody.PERSON, kid.id());
        assertThat(ask(kid, serverDoor, model, 1).reason()).isEqualTo("the person does not count: it was revoked");
        house.clock.pass(Duration.ofDays(7));
        house.add(house.signed(new Person(kid.publicKey(), "kid"), house.key));
        assertThat(gets(kid, serverDoor, model)).isTrue();
        assertThat(house.list.keyOf(kid.id(), phone.id(), house.clock.now)).as("their phone too").isPresent();
    }

    @Test
    void a_little_more_for_tonight_comes_on_top() {
        assertThat(ask(partner, serverDoor, model, 2000).verdict()).isEqualTo(Verdict.ADMIT);
        house.add(house.signed(house.use(partner, "tokens-a-day 1000"), house.key, Duration.ofHours(6)));
        assertThat(ask(partner, serverDoor, model, 1000).verdict()).isEqualTo(Verdict.ADMIT);
        assertThat(ask(partner, serverDoor, model, 1).verdict()).isEqualTo(Verdict.REFUSE);
    }

    @Test
    void a_program_asks_from_its_own_machine_and_goes_when_that_goes() {
        var program = SigningKey.generate();
        house.add(house.signed(new Person(program.publicKey(), "research", laptop.id()), house.key));
        house.grant(house.use(program, "at-once 2"));
        assertThat(gets(program, serverDoor, model)).isTrue();
        var elsewhere = house.request(TestHouse.chat(), program, tv, server, model);
        assertThat(serverDoor.consider(elsewhere).reason()).as("its key was copied").isEqualTo("this program asks from another machine than its own");
        house.add(house.signed(new Person(program.publicKey(), "research"), partner)); // an admin says it may move about
        assertThat(serverDoor.consider(house.request(TestHouse.chat(), program, tv, server, model)).reason()).as("the house key said where it lives").isEqualTo("this program asks from another machine than its own");
        house.revoke(RecordBody.MACHINE, laptop.id());
        assertThat(house.list.person(program.id(), house.clock.now).problem()).contains("the machine it lives on does not count");
    }

    @Test
    void friends_on_saturday_evening() {
        house.grant(Grant.of(house.id(), group("friends"), Target.Offers.one(server.id(), card.id()), house.clock.now, Grant.USE).at("sat 18:00-23:00"));
        var one = house.person("one");
        house.join(house.group("friends"), one, house.key);
        assertThat(gets(one, serverDoor, card)).as("Wednesday").isFalse();
        house.clock.now = Instant.parse("2026-12-20T03:59:00Z"); // Saturday, a minute to eleven
        assertThat(gets(one, serverDoor, card)).isTrue();
        var late = house.person("late");
        assertThat(gets(late, serverDoor, card)).isFalse();
        house.join(house.group("friends"), late, house.key);
        assertThat(gets(late, serverDoor, card)).as("a new friend needs no new grant").isTrue();
        house.clock.now = Instant.parse("2026-12-20T04:00:00Z");
        assertThat(gets(one, serverDoor, card)).as("eleven").isFalse();
    }

    @Test
    void something_they_share_between_them() {
        var one = house.person("one");
        var two = house.person("two");
        house.join(house.group("friends"), one, house.key);
        house.join(house.group("friends"), two, house.key);
        house.grant(Grant.of(house.id(), group("friends"), Target.Offers.ofKind(Offer.MODEL), house.clock.now, Grant.USE).limitedTogether("tokens-a-day 1000", "at-once 5"));
        assertThat(ask(one, serverDoor, model, 700).verdict()).isEqualTo(Verdict.ADMIT);
        assertThat(ask(two, serverDoor, model, 400).reason()).isEqualTo("300 tokens are left for today");
        assertThat(ask(two, serverDoor, model, 300).verdict()).isEqualTo(Verdict.ADMIT);
    }

    @Test
    void the_printer_is_for_everyone_who_belongs() {
        house.grant(Grant.of(house.id(), new Who.Everyone(), new Target.Offers(Offer.SERVICE, "printer", "", ""), house.clock.now, Grant.USE));
        var guest = letIn("guest", partner);
        assertThat(gets(guest, serverDoor, printer)).isTrue();
        assertThat(gets(guest, serverDoor, model)).isFalse();
        assertThat(gets(SigningKey.generate(), serverDoor, printer)).as("a stranger does not").isFalse();
    }

    @Test
    void one_model_on_whichever_machine() {
        var guest = house.person("guest");
        house.grant(Grant.of(house.id(), TestHouse.the(guest.id()), new Target.Offers(Offer.MODEL, "small", "", ""), house.clock.now, Grant.USE));
        assertThat(gets(guest, serverDoor, model)).isTrue();
        assertThat(gets(guest, tvDoor, tvModel)).isTrue();
        assertThat(gets(guest, serverDoor, bigModel)).isFalse();
    }

    @Test
    void a_card_kept_for_somebody_from_six_to_nine() {
        var friend = house.person("friend");
        var from = house.clock.now.plus(Duration.ofHours(11));
        house.add(house.signed(house.use(friend, server, card).from(from).holding(), house.key, Duration.ofHours(14)));
        assertThat(gets(me, serverDoor, card)).as("before").isTrue();
        assertThat(gets(friend, serverDoor, card)).isFalse();
        house.clock.now = from;
        assertThat(ask(me, serverDoor, card, 1).reason()).as("the owner too: it was promised").isEqualTo("lent");
        assertThat(gets(friend, serverDoor, card)).isTrue();
        house.clock.pass(Duration.ofHours(3).plusMinutes(3));
        assertThat(gets(me, serverDoor, card)).as("after").isTrue();
    }

    @Test
    void unless_the_owner_takes_it_back() {
        var friend = house.person("friend");
        var promise = house.add(house.signed(house.use(friend, server, card).holding(), house.key, Duration.ofHours(3)));
        house.revoke(promise);
        assertThat(gets(me, serverDoor, card)).isTrue();
        assertThat(gets(friend, serverDoor, card)).isFalse();
    }

    @Test
    void a_machine_that_lends_while_everybody_sleeps() {
        var night = house.lenderOn(tv, "tokens-a-day 1000", "at-once 3");
        var friend = house.person("friend");
        house.add(house.signed(house.use(friend, server, model), night, Duration.ofHours(24)));
        assertThat(ask(friend, serverDoor, model, 1000).verdict()).isEqualTo(Verdict.ADMIT);
        assertThat(ask(friend, serverDoor, model, 1).reason()).as("all it gives away comes to no more than it was given").isEqualTo("0 tokens are left for today");
        assertThat(house.list.add(house.signed(house.use(friend, server, model), night, Duration.ofHours(25)), house.clock.now).outcome()).isEqualTo(Outcome.REFUSED);
    }

    @Test
    void somebody_leaves_the_house_and_all_of_it_goes_with_them() {
        var friend = letIn("friend", partner);
        house.add(house.signed(house.use(friend), partner));
        assertThat(gets(friend, serverDoor, model)).isTrue();
        house.revoke(RecordBody.PERSON, partner.id());
        assertThat(gets(partner, serverDoor, model)).isFalse();
        assertThat(gets(friend, serverDoor, model)).as("what they gave, and whom they let in").isFalse();
    }

    @Test
    void the_aunt_brings_her_own_computer() {
        var aunt = house.person("aunt");
        var hers = house.machineOf(aunt, "aunt's computer");
        var herModel = Offer.of(Offer.MODEL, "small");
        var herDoor = house.lender(hers, herModel);
        assertThat(gets(aunt, herDoor, herModel)).as("it is hers").isTrue();
        assertThat(gets(me, herDoor, herModel)).as("and not the owner's").isFalse();
        assertThat(takes(Grant.of(aunt.id(), TestHouse.the(me.id()), new Target.Everything(), house.clock.now, Grant.USE), house.key)).as("nor can the house key give it").isFalse();
        house.add(house.signed(Grant.of(aunt.id(), new Who.Group(house.group(GroupName.HOUSEHOLD)), Target.Offers.ofKind(Offer.MODEL), house.clock.now, Grant.USE), aunt));
        assertThat(gets(partner, herDoor, herModel)).as("she lets the household use it").isTrue();
        assertThat(gets(aunt, serverDoor, model)).as("which gives her nothing of the house's").isFalse();
    }
}
