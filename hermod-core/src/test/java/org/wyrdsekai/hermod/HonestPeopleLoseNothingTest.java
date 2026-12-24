package org.wyrdsekai.hermod;

import org.junit.jupiter.api.Test;
import org.wyrdsekai.hermod.AdmissionGate.Verdict;
import org.wyrdsekai.hermod.RecordBody.Grant;
import org.wyrdsekai.hermod.RecordBody.Membership;
import org.wyrdsekai.hermod.RecordBody.Person;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Found in review, all of it: ways in which the rules, kept to the letter, took something from somebody who had done nothing. */
class HonestPeopleLoseNothingTest {

    private final TestHouse house = new TestHouse();
    private final SigningKey laptop = house.machine("laptop");
    private final SigningKey server = house.machine("server");
    private final Offer model = Offer.of(Offer.MODEL, "m");
    private final Offer card = Offer.of(Offer.CARD, "48 GB");
    private final TestHouse.Lender door = house.lender(server, model, card);
    private final SigningKey me = house.owner();
    private final SigningKey kid = house.person("kid");
    private final SigningKey friend = house.person("friend");
    private final Thing.OfferOf theModel = new Thing.OfferOf(house.id(), server.id(), model);

    private boolean gets(SigningKey who, Offer what, long tokens) {
        return door.consider(house.request(Task.of("inference.chat", what.kind(), "", Map.of(), tokens), who, laptop, server, what)).verdict() == Verdict.ADMIT;
    }

    private SigningKey manager(String name, Target what) {
        var k = house.person(name);
        house.grant(house.manage(k, what));
        return k;
    }

    @Test
    void one_who_may_only_let_people_in_cannot_put_out_whom_another_let_in() {
        var admin = manager("admin", new Target.Everything());
        var doorkeeper = manager("doorkeeper", new Target.People());
        var aunt = SigningKey.generate();
        house.add(house.signed(new Person(aunt.publicKey(), "aunt"), admin));
        var helper = house.person("helper");
        house.add(house.signed(Grant.of(friend.id(), TestHouse.the(aunt.id()), new Target.Data("photos"), house.clock.now, Grant.MANAGE), friend));
        var given = house.add(house.signed(Grant.of(friend.id(), TestHouse.the(helper.id()), new Target.Data("photos"), house.clock.now, Grant.READ), aunt));
        house.clock.pass(Duration.ofMinutes(1));
        house.add(house.signed(new Person(aunt.publicKey(), "aunt", SigningKey.generate().id()), doorkeeper)); // bound to a machine that does not exist
        assertThat(house.list.person(aunt.id(), house.clock.now).good()).isTrue();
        assertThat(house.list.person(aunt.id(), house.clock.now).body().livesOn()).isEmpty();
        house.add(house.signed(new Person(aunt.publicKey(), "aunt"), doorkeeper)); // let in as of now
        assertThat(house.problem(given)).as("and what she did before still counts").isEmpty();
    }

    @Test
    void a_promise_to_somebody_who_has_left_keeps_the_card_from_nobody() {
        house.add(house.signed(house.use(friend, server, card).holding(), house.key, Duration.ofHours(6)));
        assertThat(gets(me, card, 1)).isFalse();
        house.revoke(RecordBody.PERSON, friend.id());
        assertThat(gets(me, card, 1)).isTrue();
    }

    @Test
    void nor_does_one_to_a_group_with_nobody_in_it() {
        house.add(house.signed(Grant.of(house.id(), new Who.Group(house.group("friends")), Target.Offers.one(server.id(), card.id()), house.clock.now, Grant.USE).holding(), house.key));
        assertThat(gets(me, card, 1)).isTrue();
        house.join(house.group("friends"), friend, house.key);
        assertThat(gets(me, card, 1)).isFalse();
        assertThat(gets(friend, card, 1)).isTrue();
        house.revoke(RecordBody.PERSON, friend.id());
        assertThat(gets(me, card, 1)).as("its only member has left").isTrue();
    }

    @Test
    void what_the_owner_promised_comes_before_what_a_manager_kept() {
        var minder = manager("minder", Target.Offers.of(server.id()));
        var saturday = house.clock.now.plus(Duration.ofDays(3));
        house.add(house.signed(house.use(friend, server, card).from(saturday).holding(), house.key, Duration.ofDays(4)));
        house.add(house.signed(house.use(minder, server, card).holding(), minder, Duration.ofDays(5)));
        assertThat(gets(minder, card, 1)).as("until then it is kept for the minder").isTrue();
        house.clock.now = saturday;
        assertThat(gets(friend, card, 1)).isTrue();
        assertThat(gets(minder, card, 1)).isFalse();
    }

    @Test
    void renewing_the_usual_way_ends_nothing_that_was_given_under_it() {
        var admin = house.person("admin");
        var manage = house.grant(house.manage(admin, new Target.Everything()));
        var loan = house.add(house.signed(house.use(friend), admin, Duration.ofDays(30)));
        house.clock.pass(Duration.ofHours(1));
        house.add(house.list.renew(manage, house.manage(admin, new Target.Everything()), house.key, TestHouse.YEAR, house.clock.now));
        house.revoke(manage);
        assertThat(house.problem(loan)).isEmpty();
    }

    @Test
    void nor_does_renewing_it_a_little_late() {
        var admin = SigningKey.generate();
        var yearly = house.add(house.signed(new Person(admin.publicKey(), "partner"), house.key, Protocol.LONGEST_RECORD));
        house.clock.pass(Duration.ofDays(100));
        var manage = house.grant(house.manage(admin, new Target.Everything()));
        var member = house.add(house.signed(TestHouse.in(house.group("household"), kid.id()), admin));
        house.clock.pass(Duration.ofDays(266).plusMinutes(5));
        assertThat(house.list.person(admin.id(), house.clock.now).good()).as("a year and five minutes").isFalse();
        assertThat(house.problem(member)).isNotEmpty();
        house.add(house.list.renew(yearly, new Person(admin.publicKey(), "partner"), house.key, TestHouse.YEAR, house.clock.now));
        assertThat(house.problem(member)).isEmpty();

        house.clock.pass(Duration.ofDays(100)); // the grant to manage has ended a day ago
        assertThat(house.problem(manage)).isNotEmpty();
        var later = house.add(house.list.renew(manage, house.manage(admin, new Target.Everything()), house.key, TestHouse.YEAR, house.clock.now));
        assertThat(later.since()).isEqualTo(manage.since());
    }

    @Test
    void but_after_a_month_it_is_a_new_beginning() {
        var body = new Person(SigningKey.generate().publicKey(), "partner");
        var first = house.add(house.signed(body, house.key, Duration.ofDays(1)));
        house.clock.pass(Duration.ofDays(31));
        assertThat(house.list.renew(first, body, house.key, TestHouse.YEAR, house.clock.now).since()).isEqualTo(first.since());
        house.clock.pass(Duration.ofMinutes(3));
        assertThat(house.list.renew(first, body, house.key, TestHouse.YEAR, house.clock.now).since()).isEqualTo(house.clock.now);
    }

    /** The other side of it: somebody who was out and is let in again has not been in all the while. */
    @Test
    void letting_somebody_in_again_is_not_renewing() {
        var sitter = SigningKey.generate();
        house.add(house.signed(new Person(sitter.publicKey(), "sitter"), house.key, Duration.ofDays(7)));
        house.grant(house.manage(sitter, Target.Offers.ofKind(Offer.MODEL)));
        house.clock.pass(Duration.ofDays(10));
        var whileOut = HouseRecord.sign(house.use(friend), house.id(), sitter, house.clock.now, house.clock.now, Duration.ofDays(20));
        assertThat(house.refusal(whileOut)).isNotEmpty();
        house.clock.pass(Duration.ofDays(10));
        house.add(house.signed(new Person(sitter.publicKey(), "sitter"), house.key, Duration.ofDays(7)));
        assertThat(house.refusal(whileOut)).isNotEmpty();
        assertThat(house.refusal(house.signed(house.use(friend), sitter, Duration.ofDays(1)))).isEmpty();
    }

    @Test
    void whom_the_house_key_let_in_for_a_week_an_admin_may_let_in_another_time() {
        var admin = manager("admin", new Target.Everything());
        var nanny = SigningKey.generate();
        house.add(house.signed(new Person(nanny.publicKey(), "nanny"), house.key, Duration.ofDays(7)));
        house.clock.pass(Duration.ofDays(60));
        assertThat(house.list.person(nanny.id(), house.clock.now).problem()).contains("it ended at");
        house.add(house.signed(new Person(nanny.publicKey(), "nanny"), admin, Duration.ofDays(2)));
        assertThat(house.list.person(nanny.id(), house.clock.now).good()).isTrue();
        // Put out by the house key and let in again by it, for a week: its last word was a yes, and has ended.
        house.revoke(RecordBody.PERSON, nanny.id());
        house.add(house.signed(new Person(nanny.publicKey(), "nanny"), house.key, Duration.ofDays(7)));
        house.clock.pass(Duration.ofDays(60));
        house.add(house.signed(new Person(nanny.publicKey(), "nanny"), admin, Duration.ofDays(2)));
        assertThat(house.list.person(nanny.id(), house.clock.now).good()).isTrue();
    }

    @Test
    void one_way_in_that_binds_to_no_machine_is_enough_whichever_came_first() {
        var one = manager("one", new Target.People());
        var two = manager("two", new Target.People());
        var somebody = SigningKey.generate();
        house.add(house.signed(new Person(somebody.publicKey(), "somebody", laptop.id()), one));
        house.clock.pass(Duration.ofMinutes(1));
        house.add(house.signed(new Person(somebody.publicKey(), "somebody"), two));
        assertThat(house.list.person(somebody.id(), house.clock.now).body().livesOn()).isEmpty();
    }

    /** What the aunt let somebody manage is hers to take back. That they were out of the house for an hour does not end it. */
    @Test
    void what_somebody_manages_for_a_person_ends_by_that_persons_word() {
        var admin = manager("admin", new Target.Everything());
        var aunt = house.person("aunt");
        var helper = SigningKey.generate();
        var in = house.add(house.signed(new Person(helper.publicKey(), "helper"), admin));
        var manage = house.add(house.signed(Grant.of(aunt.id(), TestHouse.the(helper.id()), new Target.Data("photos"), house.clock.now, Grant.MANAGE), aunt));
        var given = house.add(house.signed(Grant.of(aunt.id(), TestHouse.the(friend.id()), new Target.Data("photos"), house.clock.now, Grant.READ), helper));
        house.add(house.signed(org.wyrdsekai.hermod.RecordBody.Revocation.of(in), admin));
        assertThat(house.problem(given)).isNotEmpty();
        house.clock.pass(Duration.ofHours(1));
        house.add(house.signed(new Person(helper.publicKey(), "helper"), admin));
        assertThat(house.problem(given)).isEmpty();
        house.add(house.signed(org.wyrdsekai.hermod.RecordBody.Revocation.of(manage), aunt));
        assertThat(house.problem(given)).isNotEmpty();
        house.clock.pass(Duration.ofHours(1));
        house.add(house.signed(Grant.of(aunt.id(), TestHouse.the(helper.id()), new Target.Data("photos"), house.clock.now, Grant.MANAGE), aunt));
        assertThat(house.problem(given)).as("and that is for good").isNotEmpty();
    }

    @Test
    void renewing_a_grant_gives_no_second_helping_the_same_day() {
        var g = house.grant(house.use(kid, "tokens-a-day 2000"));
        assertThat(gets(kid, model, 1500)).isTrue();
        house.clock.pass(Duration.ofMinutes(5));
        var second = house.add(house.list.renew(g, house.use(kid, "tokens-a-day 2000"), house.key, TestHouse.YEAR, house.clock.now));
        house.revoke(g);
        assertThat(gets(kid, model, 501)).isFalse();
        assertThat(gets(kid, model, 400)).isTrue();
        house.clock.pass(Duration.ofMinutes(5));
        house.add(house.list.renew(second, house.use(kid, "tokens-a-day 3000"), house.key, TestHouse.YEAR, house.clock.now));
        house.revoke(second);
        assertThat(gets(kid, model, 1101)).as("nor the second time").isFalse();
        assertThat(gets(kid, model, 1100)).as("and more when it was made more").isTrue();
    }

    @Test
    void nobody_spends_somebody_elses_helping_by_claiming_to_renew_it() {
        var g = house.grant(house.use(kid, "tokens-a-day 1000"));
        var admin = manager("admin", new Target.Everything());
        house.add(house.signed(house.use(kid, "tokens-a-day 1000").renewing(g.id()), admin, Duration.ofDays(1)));
        assertThat(gets(kid, model, 1000)).isTrue();
        assertThat(gets(kid, model, 1000)).as("the admin's is an allowance of its own").isTrue();
    }

    @Test
    void an_evening_that_goes_past_midnight_has_one_evenings_tokens() {
        house.grant(house.use(kid, "tokens-a-day 1000").at("sat 20:00-02:00"));
        house.clock.now = Instant.parse("2026-12-20T04:00:00Z"); // Saturday, eleven in the evening there
        assertThat(gets(kid, model, 600)).isTrue();
        house.clock.now = Instant.parse("2026-12-20T05:30:00Z"); // half past midnight: the same evening
        assertThat(gets(kid, model, 401)).isFalse();
        assertThat(gets(kid, model, 400)).isTrue();
        house.clock.now = Instant.parse("2026-12-27T04:00:00Z");
        assertThat(gets(kid, model, 1000)).as("a week later").isTrue();
    }

    @Test
    void and_every_night_has_its_own() {
        house.grant(house.use(kid, "tokens-a-day 1000").at("daily 22:00-02:00", "sun 12:00-13:00"));
        house.clock.now = Instant.parse("2026-12-19T04:00:00Z"); // Friday, eleven in the evening
        assertThat(gets(kid, model, 500)).isTrue();
        house.clock.now = Instant.parse("2026-12-19T06:00:00Z"); // one in the morning, Friday's still
        assertThat(gets(kid, model, 501)).isFalse();
        assertThat(gets(kid, model, 500)).isTrue();
        house.clock.now = Instant.parse("2026-12-20T04:00:00Z"); // Saturday, eleven in the evening
        assertThat(gets(kid, model, 900)).isTrue();
        house.clock.now = Instant.parse("2026-12-20T17:30:00Z"); // Sunday noon: not Saturday's night any more
        assertThat(gets(kid, model, 600)).isTrue();
        house.clock.now = Instant.parse("2026-12-21T04:00:00Z"); // Sunday night, the same day as its noon
        assertThat(gets(kid, model, 401)).isFalse();
        assertThat(gets(kid, model, 400)).isTrue();
    }

    @Test
    void a_manager_who_renews_with_their_other_key_gives_no_second_helping_either() {
        var admin = manager("admin", new Target.Everything());
        var phone = house.furtherKeyOf(admin);
        var g = house.add(house.signed(house.use(kid, "tokens-a-day 1000"), admin, Duration.ofDays(1)));
        assertThat(gets(kid, model, 1000)).isTrue();
        house.add(house.list.renew(g, house.use(kid, "tokens-a-day 1000"), admin.id(), phone, Duration.ofDays(1), house.clock.now));
        assertThat(gets(kid, model, 1)).isFalse();
    }

    @Test
    void a_computer_somebody_brought_is_not_sent_what_concerns_other_peoples_data() {
        var aunt = house.person("aunt");
        var hers = house.machineOf(aunt, "hers");
        var claims = Offer.of(Offer.MODEL, "m").holding(TestHouse.photosOf(kid), TestHouse.photosOf(aunt));
        var table = new OfferTable(house.list);
        table.hear(house.announcement(hers, claims), house.clock.now);
        assertThat(table.snapshot(house.clock.now).get(0).offer().residency()).containsExactly(TestHouse.photosOf(aunt).toString());
        assertThat(new DefaultRouter(table, house.clock).candidates(TestHouse.chat().reading(TestHouse.photosOf(kid)))).isEmpty();
        house.add(house.signed(Grant.of(kid.id(), TestHouse.the(aunt.id()), new Target.Data("photos"), house.clock.now, Grant.READ), kid));
        assertThat(table.snapshot(house.clock.now).get(0).offer().residency()).as("unless they let her read it").hasSize(2);
    }

    @Test
    void the_second_way_in_keeps_somebody_in_when_the_first_goes() {
        var one = manager("one", new Target.People());
        var two = manager("two", new Target.People());
        var guest = SigningKey.generate();
        for (var by : List.of(one, two)) house.add(house.signed(new Person(guest.publicKey(), "guest"), by));
        house.revoke(RecordBody.PERSON, one.id());
        assertThat(house.list.person(guest.id(), house.clock.now).good()).isTrue();
        house.revoke(RecordBody.PERSON, two.id());
        assertThat(house.list.person(guest.id(), house.clock.now).problem()).isEqualTo("whoever let them in may not do that now");
        assertThat(house.list.may(guest.id(), theModel, Grant.USE, house.clock.now)).isFalse();
    }

    /** Found in review: a day's end was looked for at 02:30, which there is not that night. */
    @Test
    void the_night_the_clocks_go_forward_has_one_days_tokens() {
        house.grant(house.use(kid, "tokens-a-day 1000").at("daily 22:00-02:30", "sun all-day"));
        house.clock.now = Instant.parse("2027-03-14T07:10:00Z"); // Sunday, ten past three, ten minutes after the change
        assertThat(gets(kid, model, 1000)).isTrue();
        house.clock.now = Instant.parse("2027-03-14T07:15:00Z");
        assertThat(gets(kid, model, 1)).isFalse();
    }

    @Test
    void and_so_has_the_night_they_go_back() {
        house.grant(house.use(kid, "tokens-a-day 1000").at("daily 22:00-01:30", "sun 09:00-12:00"));
        house.clock.now = Instant.parse("2027-11-07T05:15:00Z"); // a quarter past one, the first time round
        assertThat(gets(kid, model, 600)).isTrue();
        house.clock.now = Instant.parse("2027-11-07T06:15:00Z"); // and the second: Saturday's night still
        assertThat(gets(kid, model, 401)).isFalse();
        assertThat(gets(kid, model, 400)).isTrue();
        house.clock.now = Instant.parse("2027-11-07T15:00:00Z"); // Sunday, ten in the morning
        assertThat(gets(kid, model, 1000)).as("Sunday's own").isTrue();
    }

    /** What a manager may give in a day ended at midnight, also for hours that did not. */
    @Test
    void a_night_is_one_day_for_the_manager_who_gave_it_too() {
        var minder = house.person("minder");
        house.grant(house.manage(minder, Target.Offers.ofKind(Offer.MODEL)).limited("tokens-a-day 1000"));
        house.add(house.signed(house.use(kid).at("daily 22:00-02:00"), minder));
        house.clock.now = Instant.parse("2026-12-19T04:00:00Z"); // Friday, eleven in the evening
        assertThat(gets(kid, model, 1000)).isTrue();
        house.clock.now = Instant.parse("2026-12-19T06:00:00Z"); // one in the morning
        assertThat(gets(kid, model, 1)).isFalse();
        house.clock.now = Instant.parse("2026-12-20T04:00:00Z"); // Saturday, eleven in the evening
        assertThat(gets(kid, model, 1000)).isTrue();
    }

    /** The list asks about the same few people again and again. Found in review: two of them could make it slow. A guard, not a measurement. */
    @Test
    void nobody_makes_a_question_slow_for_the_others() {
        var photos = new Target.Data("photos");
        var t = house.clock.now;
        var once = house.add(house.dated(Grant.of(friend.id(), TestHouse.the(kid.id()), photos, t, Grant.MANAGE), friend, t, t, Duration.ofDays(30)));
        for (int i = 1; i < Protocol.MOST_RECORDS_OF_ONE; i++) { // a friend lets the kid manage her photos, many times, and give them for a day
            house.add(house.dated(Grant.of(friend.id(), TestHouse.the(kid.id()), photos, t, Grant.MANAGE).givingAtMost(Duration.ofDays(1)), friend, t.plusMillis(i), t, Duration.ofDays(30)));
        }
        for (int i = 0; i < Protocol.MOST_RECORDS_OF_ONE; i++) { // the kid gives them for longer, as many times, by the one grant that lets him
            house.add(house.dated(Grant.of(friend.id(), TestHouse.the(me.id()), photos, t, Grant.READ), kid, t.plusMillis(i), t, Duration.ofDays(30)));
        }
        assertThat(house.list.may(me.id(), new Thing.Data(TestHouse.photosOf(friend)), Grant.READ, t)).isTrue();
        house.add(house.signed(org.wyrdsekai.hermod.RecordBody.Revocation.of(once), friend)); // so now each has to be held against each, and none will do
        var theirs = new Thing.Data(TestHouse.photosOf(friend));
        long fastest = Long.MAX_VALUE;
        for (int run = 0; run < 5; run++) {
            var began = System.nanoTime();
            assertThat(house.list.may(me.id(), theirs, Grant.READ, t)).isFalse();
            assertThat(house.list.may(kid.id(), theirs, Grant.READ, t)).isFalse();
            fastest = Math.min(fastest, System.nanoTime() - began);
        }
        assertThat(Duration.ofNanos(fastest)).isLessThan(Duration.ofMillis(150));
    }

    /** Found in review: each renewal took a place of its own for a year, and in the fortieth week there was none left. */
    @Test
    void somebody_who_renews_the_keys_of_five_machines_every_week_keeps_them() {
        var phones = new java.util.ArrayList<SigningKey>();
        for (int i = 0; i < 5; i++) phones.add(SigningKey.generate());
        for (int week = 0; week < 50; week++) {
            for (var p : phones) house.add(house.signed(org.wyrdsekai.hermod.RecordBody.OwnKey.of(p, friend.id(), "machine"), friend, Duration.ofDays(8)));
            house.clock.pass(Duration.ofDays(7));
        }
        assertThat(house.list.records(house.clock.now).stream().filter(r -> r.type().equals(RecordBody.KEY))).hasSize(5);
    }

    /** What has ended is remembered for a month, and somebody who lends much must not run out of room for it. */
    @Test
    void a_lender_who_gives_two_hundred_loans_a_day_does_not_run_out_of_room() {
        var lender = house.lenderOn(server);
        for (int day = 0; day < 15; day++) {
            for (int i = 0; i < 200; i++) assertThat(house.refusal(house.signed(house.use(friend), lender, Duration.ofHours(2)))).as("day " + day).isEmpty();
            house.clock.pass(Duration.ofDays(1));
        }
    }

    @Test
    void a_phone_renewed_for_a_shorter_time_is_theirs_until_the_longer_one_ends() {
        var phone = house.furtherKeyOf(friend); // for a year
        house.clock.pass(Duration.ofDays(1));
        house.add(house.signed(RecordBody.OwnKey.of(phone, friend.id(), "phone"), friend, Duration.ofDays(30)));
        house.clock.pass(Duration.ofDays(60));
        assertThat(house.list.keyOf(friend.id(), phone.id(), house.clock.now)).isPresent();
    }

    /** Whoever renews may still have the first record in hand, when a second has long taken its place. */
    @Test
    void a_phone_is_renewed_by_whichever_of_its_records_is_at_hand() {
        var phone = SigningKey.generate();
        var body = RecordBody.OwnKey.of(phone, friend.id(), "phone");
        var first = house.add(house.signed(body, friend, Duration.ofDays(30)));
        house.clock.pass(Duration.ofDays(20));
        house.add(house.list.renew(first, body, friend, Duration.ofDays(30), house.clock.now));
        var club = house.add(house.signed(TestHouse.in(new GroupName(friend.id(), "club"), kid.id()), phone));
        house.clock.pass(Duration.ofDays(40)); // the second has ended ten days ago
        assertThat(house.problem(club)).isNotEmpty();
        house.add(house.list.renew(first, body, friend, Duration.ofDays(30), house.clock.now));
        assertThat(house.problem(club)).isEmpty();
    }

    @Test
    void a_newer_version_takes_no_further_room() {
        var admin = manager("admin", new Target.People());
        var guest = SigningKey.generate();
        for (int i = 0; i < Protocol.MOST_RECORDS_OF_ONE + 10; i++) {
            assertThat(house.refusal(house.signed(new Person(guest.publicKey(), "guest " + i), admin, Duration.ofDays(30)))).isEmpty();
        }
        assertThat(house.signedInTheNameOf(admin)).isEqualTo(1);
    }

    @Test
    void a_card_kept_for_saturday_evening_is_there_for_the_others_all_week() {
        house.add(house.signed(house.use(friend, server, card).at("sat 18:00-23:00").holding(), house.key));
        assertThat(gets(me, card, 1)).as("Wednesday").isTrue();
        house.clock.now = Instant.parse("2026-12-20T00:00:00Z"); // Saturday, seven in the evening
        assertThat(gets(me, card, 1)).isFalse();
        assertThat(gets(friend, card, 1)).isTrue();
    }

    /** Another computer of somebody's may be a little behind the one on which they were let do something. */
    @Test
    void a_clock_a_minute_behind_makes_nothing_void() {
        var admin = manager("admin", new Target.Everything());
        var phone = house.furtherKeyOf(friend); // who manages nothing
        house.clock.pass(Duration.ofMinutes(-1));
        var loan = house.add(house.signed(house.use(friend), admin, Duration.ofDays(1)));
        var club = house.add(house.signed(TestHouse.in(new GroupName(friend.id(), "club"), kid.id()), phone));
        house.clock.pass(Duration.ofMinutes(5));
        assertThat(house.problem(loan)).isEmpty();
        assertThat(house.problem(club)).isEmpty();
    }

    @Test
    void who_will_manage_something_next_week_can_sign_what_is_theirs_today() {
        house.grant(house.manage(friend, Target.Offers.of(server.id())).from(house.clock.now.plus(Duration.ofDays(7))));
        assertThat(house.refusal(house.signed(TestHouse.in(new GroupName(friend.id(), "club"), kid.id()), friend))).isEmpty();
    }

    /** One manager's day can begin at midnight with one grant and end at noon the day after with another. */
    @Test
    void a_day_is_counted_to_its_end_also_when_that_is_the_next_noon() {
        var minder = house.person("minder");
        house.grant(house.manage(minder, Target.Offers.ofKind(Offer.MODEL)).limited("tokens-a-day 1000"));
        house.add(house.signed(house.use(kid), minder));
        house.add(house.signed(house.use(friend).at("fri 13:00-12:00"), minder));
        house.clock.now = Instant.parse("2026-12-18T05:10:00Z"); // Friday, ten past midnight
        assertThat(gets(kid, model, 1000)).isTrue();
        house.clock.now = Instant.parse("2026-12-19T16:00:00Z"); // Saturday, eleven in the morning
        assertThat(gets(me, model, 1)).as("somebody else, by the owner's word").isTrue();
        assertThat(gets(friend, model, 1)).as("Friday's still, and Friday is used up").isFalse();
    }
}
