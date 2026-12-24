package org.wyrdsekai.hermod;

import org.junit.jupiter.api.Test;
import org.wyrdsekai.hermod.AdmissionGate.Verdict;
import org.wyrdsekai.hermod.AdmissionGate.Why;
import org.wyrdsekai.hermod.RecordBody.Grant;
import org.wyrdsekai.hermod.RecordBody.Membership;
import org.wyrdsekai.hermod.RecordBody.OwnKey;
import org.wyrdsekai.hermod.RecordBody.Person;
import org.wyrdsekai.hermod.RecordBody.Revocation;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Private data belongs to the person whose it is, and not to whoever owns the machines. In 0.2.0 the house opened it. */
class PrivateDataBelongsToItsPersonTest {

    private final TestHouse house = new TestHouse();
    private final SigningKey desk = house.machine("desk");
    private final SigningKey box = house.machine("box");
    private final SigningKey owner = house.owner();
    private final SigningKey kid = house.person("kid", "at-once 100");
    private final SigningKey aunt = house.person("aunt", "at-once 100");
    private final PrivateData photos = TestHouse.photosOf(kid);
    private final PrivateData journal = new PrivateData(kid.id(), "journal");
    private final Offer offer = Offer.of(Offer.MODEL, "m").holding(photos, journal);
    private final TestHouse.Lender lender = house.lender(box, offer);

    private AdmissionGate.Decision ask(SigningKey who, PrivateData data) { return ask(who, who, TestHouse.chat().reading(data)); }

    private AdmissionGate.Decision ask(SigningKey person, SigningKey withKey, Task task) {
        return lender.consider(TaskEnvelope.seal(task, house.id(), person.id(), withKey, desk, box.id(), offer.id(), house.clock.now));
    }

    private boolean reads(SigningKey who) { return ask(who, photos).verdict() == Verdict.ADMIT; }

    private Grant open(PrivateData data, Who who, String... may) { return Grant.of(kid.id(), who, new Target.Data(data.name()), house.clock.now, may); }

    private static Who the(SigningKey person) { return TestHouse.the(person.id()); }

    @Test
    void its_person_needs_nobodys_leave() {
        assertThat(reads(kid)).isTrue();
        assertThat(ask(kid, kid, TestHouse.chat().writing(photos)).verdict()).isEqualTo(Verdict.ADMIT);
    }

    @Test
    void the_owner_of_the_house_is_refused_though_they_may_use_everything() {
        assertThat(ask(owner, photos).why()).isEqualTo(Why.NOT_ALLOWED);
        assertThat(ask(owner, photos).reason()).isEqualTo("the person whose 'photos' this is has not let you read it");
        assertThat(lender.consider(house.request(TestHouse.chat(), owner, desk, box, offer)).verdict()).as("the same offer, without the data").isEqualTo(Verdict.ADMIT);
        house.grant(Grant.of(house.id(), the(owner), new Target.Everything(), house.clock.now, Grant.READ)); // everything of the house's
        assertThat(reads(owner)).as("the kid's photos are not the house's").isFalse();
    }

    @Test
    void nobody_can_open_it_in_their_name() {
        var lenderProgram = house.lenderOn(desk, "at-once 5");
        house.grant(house.manage(aunt, new Target.Everything()));
        for (var signer : List.of(house.key, owner, aunt, lenderProgram)) {
            assertThat(house.list.add(house.signed(open(photos, the(owner), Grant.READ), signer, Duration.ofHours(1)), house.clock.now).reason()).startsWith("its signer may not give this");
            assertThat(house.list.add(house.signed(open(photos, the(owner), Grant.MANAGE), signer), house.clock.now).reason()).startsWith("only the owner of something can let somebody manage it");
        }
        assertThat(reads(owner)).isFalse();
    }

    /** The house key lets people in, so it must not be able to say which keys are theirs. */
    @Test
    void nobody_can_give_them_a_key() {
        var planted = SigningKey.generate();
        assertThat(house.refusal(house.signed(OwnKey.of(planted, kid.id(), "planted"), house.key))).isEqualTo("the key has not signed that it is theirs");
        assertThat(house.refusal(house.signed(OwnKey.of(planted, house.id(), "planted"), house.key))).isEqualTo("only the person whose key it is may sign this");
        assertThat(ask(kid, planted, TestHouse.chat().reading(photos)).why()).isEqualTo(Why.UNKNOWN_SENDER);
        // Nor does it help to let in somebody else under their name.
        house.add(house.signed(new Person(planted.publicKey(), "kid"), house.key));
        assertThat(reads(planted)).isFalse();
    }

    @Test
    void nor_take_a_key_that_is_somebody_elses() {
        var phone = house.furtherKeyOf(kid);
        var claim = OwnKey.of(phone, kid.id(), "phone"); // what the phone once signed, for the kid
        assertThat(house.refusal(house.signed(claim, aunt))).isEqualTo("the key has not signed that it is theirs");
    }

    @Test
    void they_open_one_thing_to_one_person_and_close_it_again() {
        var g = house.add(house.signed(open(photos, the(aunt), Grant.READ), kid));
        assertThat(reads(aunt)).isTrue();
        assertThat(ask(aunt, journal).why()).as("the journal was not opened").isEqualTo(Why.NOT_ALLOWED);
        assertThat(ask(aunt, aunt, TestHouse.chat().writing(photos)).reason()).as("nor for writing").contains("has not let you write it");
        assertThat(reads(owner)).as("nor to anybody else").isFalse();
        house.add(house.signed(Revocation.of(g), kid));
        assertThat(reads(aunt)).isFalse();
    }

    @Test
    void for_a_while_or_at_some_hours() {
        house.add(house.signed(open(photos, the(aunt), Grant.READ).at("daily 07:00-08:00"), kid, Duration.ofDays(2)));
        assertThat(reads(aunt)).as("seven in the morning").isTrue();
        house.clock.pass(Duration.ofHours(1));
        assertThat(reads(aunt)).isFalse();
        house.clock.pass(Duration.ofHours(23));
        assertThat(reads(aunt)).isTrue();
        house.clock.pass(Duration.ofDays(2));
        assertThat(reads(aunt)).isFalse();
    }

    @Test
    void with_any_key_of_theirs_and_of_whom_they_opened_it_to() {
        var kidsPhone = house.furtherKeyOf(kid);
        assertThat(ask(kid, kidsPhone, TestHouse.chat().reading(photos)).verdict()).isEqualTo(Verdict.ADMIT);
        house.add(house.signed(open(photos, the(aunt), Grant.READ), kidsPhone)); // the phone speaks for them
        var auntsPhone = house.furtherKeyOf(aunt);
        assertThat(ask(aunt, auntsPhone, TestHouse.chat().reading(photos)).verdict()).isEqualTo(Verdict.ADMIT);
        house.revokeKey(kidsPhone);
        assertThat(reads(aunt)).as("what a lost phone gave is gone").isFalse();
        assertThat(reads(kid)).isTrue();
    }

    @Test
    void to_a_group_of_their_own() {
        var friends = new GroupName(kid.id(), "best-friends");
        house.add(house.signed(open(photos, new Who.Group(friends), Grant.READ), kid));
        assertThat(reads(aunt)).isFalse();
        house.join(friends, aunt, kid);
        assertThat(reads(aunt)).isTrue();
        assertThat(house.list.add(house.signed(TestHouse.in(friends, owner.id()), house.key), house.clock.now).reason()).as("the house key is not in charge of it").startsWith("its signer may not give this");
    }

    /** Whoever runs a group can put themselves in it. */
    @Test
    void and_not_to_a_group_of_the_house() {
        var family = new Who.Group(house.group("family"));
        assertThatThrownBy(() -> open(photos, family, Grant.READ)).hasMessage("private data is shared with a group of one's own");
        house.add(house.signed(Grant.of(kid.id(), family, new Target.Everything(), house.clock.now, Grant.READ, Grant.USE), kid)); // said another way
        house.join(house.group("family"), owner, house.key);
        assertThat(reads(owner)).isFalse();
    }

    @Test
    void or_to_everyone_if_they_say_so() {
        house.add(house.signed(open(photos, new Who.Everyone(), Grant.READ), kid));
        assertThat(reads(owner)).isTrue();
        assertThat(ask(owner, journal).why()).isEqualTo(Why.NOT_ALLOWED);
    }

    @Test
    void somebody_may_look_after_it_for_them() {
        house.add(house.signed(open(photos, the(aunt), Grant.MANAGE), kid));
        assertThat(reads(aunt)).as("which is not to read it").isFalse();
        house.add(house.signed(open(photos, the(owner), Grant.READ), aunt));
        assertThat(reads(owner)).isTrue();
        assertThat(house.refusal(house.signed(open(journal, the(owner), Grant.READ), aunt))).as("the photos, and not the journal").isEqualTo("its signer may not give this");
    }

    @Test
    void a_program_reads_it_for_them_when_they_let_it() {
        var butler = SigningKey.generate();
        house.add(house.signed(new Person(butler.publicKey(), "butler", desk.id()), house.key));
        house.grant(house.use(butler));
        assertThat(reads(butler)).isFalse();
        house.add(house.signed(open(photos, the(butler), Grant.READ), kid));
        assertThat(reads(butler)).isTrue();
    }

    @Test
    void what_they_opened_gives_no_more_of_the_machine() {
        var friend = house.person("friend");
        house.add(house.signed(open(photos, the(friend), Grant.READ), kid));
        assertThat(ask(friend, photos).reason()).as("the data is open, the model is not").isEqualTo("nothing allows you this model");
    }

    @Test
    void a_stolen_key_opens_nothing() {
        house.add(house.signed(open(photos, the(aunt), Grant.READ), kid));
        house.revokeKey(kid);
        assertThat(ask(kid, photos).reason()).isEqualTo("the person does not count: its key was revoked");
        assertThat(reads(aunt)).isFalse();
        assertThat(house.refusal(house.signed(open(photos, the(aunt), Grant.READ), kid))).isEqualTo("the key that signed it was revoked");
    }

    @Test
    void somebody_who_left_the_house_opens_nothing_and_finds_it_as_it_was_when_they_come_back() {
        house.add(house.signed(open(photos, the(aunt), Grant.READ), kid));
        house.revoke(RecordBody.PERSON, kid.id());
        assertThat(reads(aunt)).isFalse();
        assertThat(house.list.may(kid.id(), new Thing.Data(photos), Grant.READ, house.clock.now)).as("nor is it open to them here").isFalse();
        house.add(house.signed(new Person(kid.publicKey(), "kid"), house.key));
        assertThat(reads(aunt)).isTrue();
    }

    @Test
    void it_is_only_asked_for_where_it_lives() {
        var elsewhere = Offer.of(Offer.MODEL, "m");
        lender.offers.add(elsewhere);
        assertThat(lender.consider(house.request(TestHouse.chat().reading(photos), kid, desk, box, elsewhere)).reason()).isEqualTo("'photos' does not live here");
    }

    @Test
    void a_name_says_whose_it_is() {
        assertThat(PrivateData.parse(photos.toString())).isEqualTo(photos);
        for (var bad : List.of("photos", "", "/photos", kid.id(), kid.id() + "/", kid.id() + "/Photos", kid.id() + "/a/b", "x/photos")) {
            assertThatThrownBy(() -> PrivateData.parse(bad)).as(bad).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> GroupName.parse(bad)).as(bad).isInstanceOf(IllegalArgumentException.class);
            var t = new Task(Keys.randomId(), "inference.chat", Offer.MODEL, "", bad, "read", java.util.Map.of(), 1, Duration.ofMinutes(1), List.of());
            assertThatThrownBy(() -> house.request(t, kid, desk, box, offer)).as("nor is it a request: " + bad).isInstanceOf(IllegalArgumentException.class);
        }
        for (var access : List.of("none", "", "manage", "use")) {
            var t = new Task(Keys.randomId(), "inference.chat", Offer.MODEL, "", photos.toString(), access, java.util.Map.of(), 1, Duration.ofMinutes(1), List.of());
            assertThatThrownBy(() -> house.request(t, kid, desk, box, offer)).as(access).hasMessage("data is read or written");
        }
    }
}
