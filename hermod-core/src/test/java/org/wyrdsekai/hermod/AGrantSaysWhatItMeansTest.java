package org.wyrdsekai.hermod;

import org.junit.jupiter.api.Test;
import org.wyrdsekai.hermod.RecordBody.Grant;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** A grant that could be read in two ways, or that would be passed over in part, is no grant. */
class AGrantSaysWhatItMeansTest {

    private static final Instant NOW = Instant.parse("2026-12-16T12:00:00Z");
    private final String house = SigningKey.generate().id();
    private final String person = SigningKey.generate().id();
    private final Who them = TestHouse.the(person);
    private final Target offers = Target.Offers.ofKind(Offer.MODEL);
    private final Target one = Target.Offers.one(person, Keys.randomId());

    private void refused(String why, org.assertj.core.api.ThrowableAssert.ThrowingCallable c) { assertThatThrownBy(c).isInstanceOf(IllegalArgumentException.class).hasMessage(why); }

    @Test
    void what_does_not_go_together_is_refused() {
        refused("a grant that allows nothing", () -> Grant.of(house, them, offers, NOW));
        refused("'manage' stands alone", () -> Grant.of(house, them, offers, NOW, Grant.MANAGE, Grant.USE));
        refused("everyone cannot manage", () -> Grant.of(house, new Who.Everyone(), offers, NOW, Grant.MANAGE));
        refused("only the owner's own group can manage", () -> Grant.of(house, new Who.Group(new GroupName(person, "friends")), offers, NOW, Grant.MANAGE));
        refused("'manage' has no hours", () -> Grant.of(house, them, offers, NOW, Grant.MANAGE).at("daily all-day"));
        refused("only 'manage' has a longest grant", () -> Grant.of(house, them, offers, NOW, Grant.USE).givingAtMost(Duration.ofHours(1)));
        refused("the people of a house can be read or managed", () -> Grant.of(house, them, new Target.People(), NOW, Grant.USE));
        refused("the people of a house can be read or managed", () -> Grant.of(house, them, new Target.People(), NOW, Grant.READ, Grant.WRITE));
        refused("a group can only be managed", () -> Grant.of(house, them, new Target.Members("friends"), NOW, Grant.READ));
        assertThat(Grant.of(house, them, new Target.People(), NOW, Grant.READ).may()).as("to be told who is in the house and who may what").containsExactly(Grant.READ);
        refused("only 'use' and 'manage' have limits", () -> Grant.of(person, them, new Target.Data(""), NOW, Grant.READ).limited("at-once 1"));
        // How often somebody may write to private data is counted where it is written; nothing else is counted in times, and writing in nothing else.
        assertThat(Grant.of(person, them, new Target.Data("notices"), NOW, Grant.WRITE).limited("times-a-day 5").limits()).containsExactly(new Limit("times-a-day", 5));
        refused("only writing private data is counted in times a day", () -> Grant.of(house, them, offers, NOW, Grant.USE).limited("times-a-day 5"));
        refused("only writing private data is counted in times a day", () -> Grant.of(person, them, new Target.Data("notices"), NOW, Grant.READ).limited("times-a-day 5"));
        refused("only writing private data is counted in times a day", () -> Grant.of(person, them, new Target.Data("notices"), NOW, Grant.READ, Grant.WRITE).limited("times-a-day 5"));
        refused("only writing private data is counted in times a day", () -> Grant.of(person, new Who.Group(new GroupName(person, "friends")), new Target.Data("notices"), NOW, Grant.MANAGE).limited("times-a-day 5"));
        refused("writing private data is limited in times a day, and in nothing else", () -> Grant.of(person, them, new Target.Data("notices"), NOW, Grant.WRITE).limited("tokens-a-day 5"));
        refused("writing private data is limited in times a day, and in nothing else", () -> Grant.of(person, them, new Target.Data("notices"), NOW, Grant.WRITE).limited("times-a-day 5", "at-once 1"));
        refused("nothing to count together", () -> Grant.of(house, them, offers, NOW, Grant.USE).limitedTogether());
        refused("only one offer can be held", () -> Grant.of(house, them, offers, NOW, Grant.USE).holding());
        refused("a time below zero", () -> Grant.of(house, them, offers, NOW, Grant.USE).withNotice(Duration.ofSeconds(-1)));
    }

    @Test
    void it_comes_back_from_its_fields_as_it_was() {
        for (var g : List.of(Grant.of(house, them, offers, NOW, Grant.USE), Grant.of(house, new Who.Everyone(), new Target.Everything(), NOW, Grant.USE),
                Grant.of(house, them, one, NOW, Grant.USE).limitedTogether("at-once 1", "tokens-a-day 5").at("sat,sun 18:00-23:00", "daily 06:00-07:00").holding().withNotice(Duration.ofSeconds(30)),
                Grant.of(house, new Who.Group(new GroupName(house, "admins")), new Target.People(), NOW, Grant.MANAGE).givingAtMost(Duration.ofDays(2)),
                Grant.of(house, them, new Target.Members("friends"), NOW, Grant.MANAGE), Grant.of(person, them, new Target.Data("photos"), NOW, Grant.READ, Grant.WRITE),
                Grant.of(person, them, new Target.Data(""), NOW, Grant.READ), Grant.of(house, them, new Target.Offers("model", "qwen3.8/27b q4", person, ""), NOW, Grant.USE))) {
            assertThat(RecordBody.read(RecordBody.GRANT, g.fields())).contains(g);
        }
    }

    /** A later version may know more words. A word that allows gives nothing here, and does not spoil the rest. */
    @Test
    void a_verb_nobody_knows_yet_gives_nothing() {
        var h = new TestHouse();
        var friend = h.person("friend");
        var box = h.machine("box");
        h.grant(Grant.of(h.id(), TestHouse.the(friend.id()), new Target.Everything(), h.clock.now, "restart", Grant.USE));
        var offer = new Thing.OfferOf(h.id(), box.id(), Offer.of(Offer.MODEL, "m"));
        assertThat(h.list.may(friend.id(), offer, Grant.USE, h.clock.now)).isTrue();
        assertThat(h.list.may(friend.id(), offer, "restart", h.clock.now)).as("for a machine that knows the word").isTrue();
        assertThat(h.list.may(friend.id(), offer, "reboot", h.clock.now)).isFalse();
    }

    private static boolean open(String window, String at) { return Window.parse(window).isOpen(ZonedDateTime.parse(at + ":00-05:00[America/New_York]")); }

    @Test
    void hours_and_days() { // the 19th of December 2026 is a Saturday
        assertThat(open("sat 18:00-23:00", "2026-12-19T18:00")).isTrue();
        assertThat(open("sat 18:00-23:00", "2026-12-19T22:59")).isTrue();
        assertThat(open("sat 18:00-23:00", "2026-12-19T23:00")).isFalse();
        assertThat(open("sat 18:00-23:00", "2026-12-20T19:00")).isFalse();
        assertThat(open("mon,fri all-day", "2026-12-18T00:00")).isTrue();
        assertThat(open("mon,fri all-day", "2026-12-19T00:00")).isFalse();
        assertThat(Window.parse("daily all-day").isOpen(null)).as("when the house's zone is not known").isFalse();
    }

    @Test
    void past_midnight_belongs_to_the_day_it_began() {
        assertThat(open("sat 22:00-02:00", "2026-12-19T23:00")).isTrue();
        assertThat(open("sat 22:00-02:00", "2026-12-20T01:59")).as("Sunday, of Saturday's").isTrue();
        assertThat(open("sat 22:00-02:00", "2026-12-20T02:00")).isFalse();
        assertThat(open("sat 22:00-02:00", "2026-12-19T01:00")).as("Saturday, of Friday's").isFalse();
        assertThat(open("sun 22:00-02:00", "2026-12-21T01:00")).as("Monday, of Sunday's").isTrue();
    }

    @Test
    void the_hours_are_the_houses_also_when_the_clocks_change() {
        var zone = ZoneId.of("America/New_York");
        var evening = Window.parse("daily 18:00-19:00");
        assertThat(evening.isOpen(Instant.parse("2026-07-01T22:30:00Z").atZone(zone))).isTrue();
        assertThat(evening.isOpen(Instant.parse("2026-12-01T23:30:00Z").atZone(zone))).isTrue();
    }

    @Test
    void what_cannot_be_understood_is_not_guessed_at() {
        for (var text : List.of("", "sat", "sat 18:00", "sat 25:00-26:00", "sat 18:00-18:00", "caturday all-day", "sat, 18:00-19:00", "Sat all-day", "daily 6:00-7:00", "daily  all-day")) {
            assertThatThrownBy(() -> Window.parse(text)).as(text).isInstanceOf(IllegalArgumentException.class);
        }
        for (var text : List.of("", "at-once", "at-once lots", "at-once -1", "at-once +1", "sometimes 4", "at-once 1 2", "at-once 99999999999999999999")) {
            assertThatThrownBy(() -> Limit.parse(text)).as(text).isInstanceOf(IllegalArgumentException.class);
        }
        for (var text : List.of("", "somebody", "person", "person x", "group friends", "Everyone")) {
            assertThatThrownBy(() -> Who.parse(text, "")).as(text).isInstanceOf(IllegalArgumentException.class);
        }
    }

    /** The grant in README.md, as it stands there. Change both or neither. */
    @Test
    void the_example_in_the_readme() {
        var h = new TestHouse();
        var list = h.list;
        var houseKey = h.key;
        var now = h.clock.now;
        var machineId = h.machine("server").id();
        var theCard = Offer.of(Offer.CARD, "48 GB");
        var offerId = theCard.id();
        var friendId = h.person("friend").id();

        var friends = new GroupName(list.houseId(), "friends");
        var card = Target.Offers.one(machineId, offerId);
        var grant = Grant.of(list.houseId(), new Who.Group(friends), card, now, Grant.USE).at("sat 18:00-23:00");
        list.add(list.next(grant, houseKey, Duration.ofDays(90), now), now);
        list.add(list.next(TestHouse.in(friends, friendId), houseKey, Duration.ofDays(90), now), now);

        var thing = new Thing.OfferOf(h.id(), machineId, theCard);
        assertThat(list.may(friendId, thing, Grant.USE, Instant.parse("2026-12-20T01:00:00Z"))).as("Saturday at eight").isTrue();
        assertThat(list.may(friendId, thing, Grant.USE, now)).isFalse();
    }
}
