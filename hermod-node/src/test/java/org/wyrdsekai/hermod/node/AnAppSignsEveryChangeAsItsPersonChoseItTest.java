package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.wyrdsekai.hermod.GroupName;
import org.wyrdsekai.hermod.RecordBody;
import org.wyrdsekai.hermod.RecordBody.Grant;
import org.wyrdsekai.hermod.SigningKey;
import org.wyrdsekai.hermod.Target;
import org.wyrdsekai.hermod.Who;
import org.wyrdsekai.hermod.phone.NotSigned;
import org.wyrdsekai.hermod.phone.Refused;

import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.wyrdsekai.hermod.node.AppsHouse.json;

/**
 * Every change that an app offers, or that a program proposes: the phone makes the lines from what was chosen, and the real
 * house writes the same ones. Whatever else a machine with the page puts in their place gets no signature.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class AnAppSignsEveryChangeAsItsPersonChoseItTest {

    @TempDir Path dir;
    private AppsHouse h;
    private AppsHouse.App sams;

    @BeforeEach
    void samHasAPhone() throws Exception {
        h = new AppsHouse(dir);
        sams = h.phoneOf("sam", Trial.PASSPHRASE);
    }

    @AfterEach void stop() { if (h != null) h.close(); }

    private static String digits(String id) { return id.substring(0, 4) + " " + id.substring(4, 8); }

    /** It is said so, signed as one line, and the house has it. */
    private void isGiven(String says, String... args) throws Exception {
        int before = h.signedBy(h.sam, "grant").size();
        h.linesSigned = 0;
        var planned = sams.giving().change(Trial.args(args));
        assertThat(planned.getSays()).containsExactly(says);
        sams.giving().sign(planned);
        assertThat(h.linesSigned).as(says).isEqualTo(1);
        assertThat(h.signedBy(h.sam, "grant")).as(says).hasSize(before + 1);
        h.clock.pass(Duration.ofSeconds(1));
    }

    @Test
    void what_is_the_houses_is_given_to_anybody_and_to_groups() throws Exception {
        var lee = "Lee (" + digits(h.lee) + "), let in by sam,";
        var library = "library (" + digits(h.id("library")) + "), a program of the house,";
        isGiven("Everyone of the house may use any model of the house for a day from now", "who", "everyone", "what", "models", "for", "1d");
        isGiven("Whoever is in friends may use the cards of tank for three hours from now", "change", "allow", "who", "group:friends", "what", "tank/cards", "for", "3h");
        isGiven("Whoever is in friends may use the storage of tank for a year from now", "who", "friends", "what", "tank/storage");
        isGiven(lee + " may use all that tank lends for a week from now", "who", "Lee", "what", "tank", "for", "7d");
        isGiven(library + " may use any model of the house, 5000 tokens a day, for a year from now", "who", "library", "what", "models", "tokens", "5,000");
        isGiven("Whoever is in household may use any card of the house, 5000 tokens a day each, for a year from now", "who", "group:household", "what", "cards", "tokens", "5000");
        isGiven(lee + " may use any card of the house for a month from now, on Saturdays, Sundays, 09:00 to 18:00 by the clock of the house (UTC)", "who", "person:Lee", "what", "cards", "for", "30d", "when", "sat,sun 09:00-18:00");
        isGiven(lee + " may use any storage of the house for a week from now, but not before 2 days from now have gone by", "who", "Lee", "what", "storage", "for", "7d", "from", "2d");
        isGiven(library + " may read the house's list, who is in the house and who may what, for a year from now", "who", "library", "what", "list");
        isGiven(lee + " may use everything of the house for a day from now", "who", "Lee", "what", "everything", "for", "1d");
        isGiven(lee + " may talk with library (" + digits(h.id("library")) + "), a program of the house, for a year from now", "who", "Lee", "what", "program:library");
        isGiven(lee + " may ask tank how it is, and keep it for themself or give it back for a year from now", "who", "Lee", "what", "tank/hand");
        isGiven(lee + " may have tank bring itself up to date and start again for a year from now", "who", "Lee", "what", "tank/upkeep");
        isGiven(lee + " may have any machine of the house that was told to bring itself up to date and start again for a year from now", "who", "Lee", "what", "upkeep");
        isGiven(lee + " may have a room on tank for a year from now", "who", "Lee", "what", "tank/rooms");
        isGiven(lee + " may have a room on any machine of the house for a year from now", "who", "Lee", "what", "rooms");
        isGiven(lee + " may use the services of desk for a year from now", "who", "Lee", "what", "desk/services");
    }

    @Test
    void what_is_somebodys_own_is_given_to_one_person() throws Exception {
        var lee = "Lee (" + digits(h.lee) + "), let in by sam,";
        var library = "library (" + digits(h.id("library")) + "), a program of the house,";
        isGiven(lee + " may read and change your folder Papers (09c65c9b2f7c8007) for a week from now", "who", "Lee", "what", "folder:09c65c9b2f7c8007", "called", "Papers", "for", "7d");
        isGiven(lee + " may ask the model on this phone of yours for a day from now", "who", "Lee", "what", "phone:" + sams.phone().getIdentity().getKey().substring(0, 16), "for", "1d");
        isGiven(library + " may tell you things and ask you questions, 5 times a day, for a year from now", "who", "library", "what", "notices", "times", "5", "to", h.sam);
        isGiven(library + " may tell you things and ask you questions for a year from now", "who", "library", "what", "notices");
        assertThatThrownBy(() -> sams.giving().change(Map.of("who", "Lee", "what", "phone:0123456789abcdef"))).isInstanceOf(NotSigned.class);
        assertThatThrownBy(() -> sams.giving().change(Map.of("who", "Lee", "what", "notices"))).hasMessage("That is given to a program");
        for (var what : List.of("folder:09c65c9b2f7c8007", "notices")) assertThatThrownBy(() -> sams.giving().change(Map.of("who", "everyone", "what", what))).as(what).isInstanceOf(Refused.class);
    }

    @Test
    void a_device_of_the_house_is_given_by_the_name_that_it_is_lent_under() throws Exception {
        h.tank.says("root", "share-device", "name", "reader", "sort", "usb", "which", "1d6b:0002", "at", "10.0.0.9", "port", "22901");
        h.settle();
        isGiven("Lee (" + digits(h.lee) + "), let in by sam, may use the usb device reader of tank for a day from now", "who", "Lee", "what", "tank/reader", "for", "1d");
        assertThatThrownBy(() -> sams.giving().change(Map.of("who", "Lee", "what", "tank/scanner"))).isInstanceOf(NotSigned.class).hasMessageContaining("Do it at a computer, or on the page for phones");
    }

    @Test
    void somebody_is_put_in_a_group_and_taken_out_of_it() throws Exception {
        var g = sams.giving();
        var lee = "Lee (" + digits(h.lee) + "), let in by sam,";
        var in = g.change(Map.of("change", "group-add", "group", "friends", "person", "Lee"));
        assertThat(in.getSays()).containsExactly(lee + " will be in friends for a year from now, and may do what that group may");
        g.sign(in);
        var friends = new GroupName(h.house, "friends");
        assertThat(h.desk.program.house().list().isMember(h.lee, friends, h.clock.instant())).isTrue();
        assertThat(g.gave()).anyMatch(x -> x.getWords().startsWith("Lee is in friends") && x.getMine().equals(in.getSays().get(0)));
        assertThat(g.ending(h.signedBy(h.sam, "membership").getLast().id().substring(0, 8)).getSays().get(0)).startsWith("This ends: " + lee + " is in friends. ");
        g.sign(g.change(Map.of("change", "group-add", "group", "friends", "person", "Kim")));
        assertThat(json(sams.phone().call("record", Map.of("person", "Lee", "group", "friends"))).path("records")).as("the house's own line, and Lee's place and nobody else's").hasSize(2);
        var out = g.change(Map.of("change", "group-remove", "group", "friends", "person", "Lee"));
        assertThat(out.getSays()).containsExactly(lee + " will not be in friends any more");
        g.sign(out);
        assertThat(h.desk.program.house().list().isMember(h.lee, friends, h.clock.instant())).isFalse();
        assertThat(h.desk.program.house().list().isMember(h.kim, friends, h.clock.instant())).isTrue();
        assertThat(g.gave()).as("and is not missed: this phone took it back itself").filteredOn(x -> x.getMine().startsWith("Lee ") && x.getMine().contains("friends")).singleElement().satisfies(x -> { assertThat(x.isMissing()).isFalse(); assertThat(x.getTookBack()).isNotEmpty(); });
        for (var no : List.of(Map.of("change", "put-out", "person", "Lee"), Map.of("change", "put-out", "person", "Kim", "lost", "yes"), Map.of("change", "renew", "within", "400d"), Map.of("change", "machine-in"), Map.of("change", "allow", "who", "Kim", "what", "cards", "manage", "yes"), Map.of("change", "allow", "who", "Kim", "what", "cards", "keep", "yes")))
            assertThatThrownBy(() -> g.change(no)).as(no.toString()).isInstanceOf(NotSigned.class).hasMessageContaining("Do it at a computer, or on the page for phones");
    }

    /** What ends is said from the thing itself, of whatever kind it is. */
    @Test
    void what_is_taken_back_is_said_from_itself() throws Exception {
        var g = sams.giving();
        for (var c : List.of(List.of("tank/cards", "everyone", "This ends: everyone of the house may use card of tank. It would have lasted another "), List.of("models", "group:friends", "This ends: whoever is in friends may use model of the house. "),
            List.of("folder:09c65c9b2f7c8007", "Lee", "This ends: Lee (" + digits(h.lee) + "), let in by sam, may read and write your folder 09c65c9b2f7c8007. "))) {
            g.sign(g.change(Map.of("who", c.get(1), "what", c.get(0), "for", "3d")));
            var last = h.signedBy(h.sam, "grant").getLast();
            var back = g.ending(last.id().substring(0, 8));
            assertThat(back.getSays().get(0)).startsWith(c.get(2));
            g.sign(back);
            assertThat(h.signedBy(h.sam, "grant")).noneMatch(r -> r.id().equals(last.id()));
            h.clock.pass(Duration.ofSeconds(1));
        }
    }

    // ── a further phone, and somebody new ──

    /** Kim has only a phone: it holds the first key, by which a further one is hers. */
    private AppsHouse.App somebodyWithAFirstKey(String name) throws Exception {
        var args = Map.of("invite", "yes", "name", name, "groups", "household", "for", "30d");
        var shown = json(sams.phone().call("pair", args));
        var theirs = h.answers(shown.path("url").asText(), name);
        var planned = sams.giving().paired(args, sams.phone().call("paired", Map.of("pairing", shown.path("pairing").asText())));
        var key = theirs.phone().getIdentity().getKey();
        assertThat(planned.getLook().getDigits()).isEqualTo(key.substring(0, 4) + " " + key.substring(4, 8) + " " + key.substring(8, 12) + " " + key.substring(12, 16));
        assertThat(planned.getSays()).containsExactly(name + " (" + digits(key) + ") will be in the house for a month from now", name + " will be in household");
        assertThatThrownBy(() -> sams.giving().sign(planned)).as("not before the digits were compared").isInstanceOf(NotSigned.class).hasMessage("something is to be looked at first");
        assertThat(theirs.phone().isKnown()).isFalse();
        planned.looked();
        h.linesSigned = 0;
        sams.giving().sign(planned);
        assertThat(h.linesSigned).isEqualTo(2);
        assertThat(theirs.phone().isKnown()).isTrue();
        return theirs;
    }

    @Test
    void somebody_new_and_a_further_phone_are_signed_for_once_the_digits_were_compared() throws Exception {
        var robin = somebodyWithAFirstKey("Robin");
        var shown = json(robin.phone().call("pair", Map.of()));
        var second = h.answers(shown.path("url").asText(), "Robin's tablet");
        var planned = robin.giving().paired(Map.of(), robin.phone().call("paired", Map.of("pairing", shown.path("pairing").asText())));
        var key = second.phone().getIdentity().getKey();
        assertThat(planned.getLook().getDigits()).isEqualTo(org.wyrdsekai.hermod.phone.Ids.INSTANCE.toCompare(key));
        assertThat(planned.getSays().get(0)).startsWith("'Robin's tablet' (" + digits(key) + ") will be yours for a year from now.");
        assertThatThrownBy(() -> robin.giving().sign(planned)).isInstanceOf(NotSigned.class);
        planned.looked();
        robin.giving().sign(planned);
        assertThat(json(second.phone().call("me", Map.of())).path("name").asText()).isEqualTo("Robin");
    }

    /** A phone in a browser shows whatever digits the machine with the page wants it to: nothing is compared, and it is not taken for compared. */
    @Test
    void where_the_other_phone_uses_a_browser_nothing_is_compared_and_that_is_said() throws Exception {
        var args = Map.of("invite", "yes", "name", "Robin");
        var shown = json(sams.phone().call("pair", args));
        var robin = h.answers(shown.path("url").asText(), "Robin");
        var planned = sams.giving().paired(args, sams.phone().call("paired", Map.of("pairing", shown.path("pairing").asText())));
        assertThat(planned.getLook().getSays()).as("that is asked before there is anything to scan").startsWith("Another phone has answered. How did it read your code: in the Hermod app, or in a browser?").doesNotContain(planned.getLook().getDigits());
        assertThat(planned.getLook().getBrowser()).startsWith("A phone in a browser takes the word of the machine with the page for everything. Whatever it shows, digits or a picture to scan, that machine wrote.");
        planned.lookedWithoutComparing();
        sams.giving().sign(planned);
        assertThat(robin.phone().isKnown()).isTrue();
        assertThat(sams.paper().text).contains("\"name\":\"Robin\"");
    }

    /** An honest house lets in no second Robin. A machine with the page that lies would, and the phone knows the first. */
    @Test
    void somebody_new_under_a_name_that_the_phone_knows_is_said_to_be_somebody_else() throws Exception {
        somebodyWithAFirstKey("Robin");
        assertThat(sams.giving().whom().stream().map(w -> w.getWords()).toList()).contains("Robin", "Lee", "library");
        var args = Map.of("invite", "yes", "name", "Robin");
        var strange = SigningKey.generate();
        var planned = sams.giving().paired(args, PretendPhone.object().put("answered", true).put("key", strange.id()).put("name", "Robin").put("plan", "x").toString());
        assertThat(planned.getLook().getSays()).matches("(?s)This phone knew somebody else by the name Robin \\([0-9a-f ]{9}\\)\\. This one is [0-9a-f ]{9}\\. Is this somebody else of that name\\?.*");
    }

    /** What was typed is what is let in, but for how a name is written; and under what is signed stands what was read. */
    @Test
    void somebody_who_was_invited_is_let_in_under_no_other_name() throws Exception {
        var key = SigningKey.generate();
        java.util.function.Function<String, String> answer = name -> PretendPhone.object().put("answered", true).put("key", key.id()).put("name", name).put("plan", "x").toString();
        var args = Map.of("invite", "yes", "name", "Rene\u0301", "groups", "household");
        assertThatThrownBy(() -> sams.giving().paired(args, answer.apply("Kim"))).isInstanceOf(NotSigned.class).hasMessage("you invited 'Rene\u0301', and the phone that answered is called 'Kim'");
        var planned = sams.giving().paired(args, answer.apply("Ren\u00e9"));
        assertThat(planned.getSays().get(0)).startsWith("Ren\u00e9 (");
        planned.looked();
        h.instead = List.of(h.line(sams, new RecordBody.Person(key.publicKey(), "Ren\u00e9"), Duration.ofDays(365), h.clock.instant()), h.line(sams, new RecordBody.Membership(new GroupName(h.house, "household"), key.id(), "Kim"), Duration.ofDays(365), h.clock.instant()));
        assertThatThrownBy(() -> sams.giving().sign(planned)).hasMessageStartingWith("that calls them otherwise than you read it");
    }

    /** Also where no camera is given: a name that moved stops everything, and one that is new is written down once something was signed about it. */
    @Test
    void a_name_that_moved_stops_every_change() throws Exception {
        var g = sams.giving();
        var in = g.change(Map.of("change", "group-add", "group", "friends", "person", "Lee"));
        assertThat(in.getLook()).isNull();
        assertThat(sams.paper().text).as("nobody is written down by being looked at").doesNotContain("Lee");
        g.sign(in);
        assertThat(sams.paper().text).contains("\"name\":\"Lee\"");
        sams.paper().text = sams.paper().text.replace(h.lee, h.kim);
        var again = h.app(sams.phone().getIdentity(), sams.key(), sams.paper()).giving();
        for (var change : List.of(Map.of("change", "group-remove", "group", "friends", "person", "Lee"), Map.of("who", "Lee", "what", "models"), Map.of("who", "Lee", "what", "folder:09c65c9b2f7c8007"))) {
            var p = again.change(change);
            assertThat(p.getLook().getSays()).as(change.toString()).startsWith("This phone knew somebody else by the name Lee (" + digits(h.kim) + "). This one is " + digits(h.lee) + ".");
            assertThatThrownBy(() -> again.sign(p)).isInstanceOf(NotSigned.class);
        }
    }

    /** Somebody new is let in, and the place in the group that belongs to it is left out: that is not done. */
    @Test
    void only_a_part_that_was_signed_is_not_the_whole() throws Exception {
        var args = Map.of("invite", "yes", "name", "Robin", "groups", "household");
        var robin = SigningKey.generate();
        var planned = sams.giving().paired(args, PretendPhone.object().put("answered", true).put("key", robin.id()).put("plan", "x").toString());
        planned.looked();
        h.instead = List.of(h.line(sams, new RecordBody.Person(robin.publicKey(), "Robin"), Duration.ofDays(365), h.clock.instant()));
        assertThatThrownBy(() -> sams.giving().sign(planned)).isInstanceOf(org.wyrdsekai.hermod.phone.SignedAlready.class).hasMessage("the house asked for 1 of 2 signatures, so that only a part of this was done");
    }

    /** Somebody who lets people in names library otherwise to this phone alone. The place that would end says to whom it was given. */
    @Test
    void a_place_in_a_group_ends_only_for_whom_its_name_was_read() throws Exception {
        sams.giving().sign(sams.giving().change(Map.of("change", "group-add", "group", "friends", "person", "library")));
        var key = KeyFile.load(h.desk.home.state().resolve("people/sam-key.json"));
        var library = h.id("library");
        var real = (com.fasterxml.jackson.databind.node.ObjectNode) json(sams.phone().call("record", Map.of("person", "Lee")));
        var oneMoment = h.clock.instant(); // read once: when a record is signed and from when it counts are one moment
        var line = org.wyrdsekai.hermod.HouseRecord.sign(new RecordBody.Person(h.desk.program.house().list().person(library, h.clock.instant()).body().key(), "Robin"), h.house, h.sam, key, oneMoment, oneMoment, Duration.ofDays(300));
        var records = (com.fasterxml.jackson.databind.node.ArrayNode) real.path("records");
        records.remove(1);
        records.insert(1, PretendPhone.object().put("signed", AppsHouse.b64(line.signedBytes())).put("signature", AppsHouse.b64(key.sign(line.signedBytes()))));
        h.lie = a -> h.asked.equals("record") && !h.askedWith.contains("group") ? PretendPhone.object().set("data", real) : a;
        assertThat(sams.giving().somebody("Robin", "").getName()).as("the phone cannot see that it is another's name").isEqualTo("Robin");
        assertThatThrownBy(() -> sams.giving().change(Map.of("change", "group-remove", "group", "friends", "person", "Robin"))).isInstanceOf(NotSigned.class).hasMessage("that place in friends was given to 'library', and you read 'Robin'");
    }

    @Test
    void what_is_not_shown_is_not_taken_back() throws Exception {
        assertThatThrownBy(() -> sams.giving().change(Map.of("change", "group-remove", "group", "friends", "person", "Lee"))).isInstanceOf(NotSigned.class).hasMessageContaining("does not show who put Lee in friends");
        sams.giving().sign(sams.giving().change(Map.of("who", "everyone", "what", "models")));
        var id = h.signedBy(h.sam, "grant").getLast().id();
        for (var few : List.of(id.substring(0, 5), "x", "")) assertThatThrownBy(() -> sams.giving().ending(few)).as(few).isInstanceOfAny(NotSigned.class, Refused.class);
        // A machine with the page that would take fewer: the phone does not.
        var whole = sams.phone().call("record", Map.of("gave", id.substring(0, 8)));
        h.lie = a -> h.asked.equals("record") ? PretendPhone.object().set("data", json(whole)) : a;
        assertThatThrownBy(() -> sams.giving().ending(id.substring(0, 5))).isInstanceOf(NotSigned.class).hasMessage("that is not what was chosen to be taken back");
    }

    /** The second road of the review: the machine with the page made the picture, and answers it itself. What it cannot do is show its digits on the other phone. */
    @Test
    void a_key_that_was_put_in_the_new_phones_place_shows_other_digits_and_no_other_is_signed_afterwards() throws Exception {
        var robin = somebodyWithAFirstKey("Robin");
        var shown = json(robin.phone().call("pair", Map.of()));
        var second = h.answers(shown.path("url").asText(), "Robin's tablet");
        var strange = SigningKey.generate();
        var answer = robin.phone().call("paired", Map.of("pairing", shown.path("pairing").asText()));
        var changed = answer.replace(second.phone().getIdentity().getKey(), strange.id());
        assertThat(robin.giving().paired(Map.of(), changed).getLook().getDigits()).isNotEqualTo(org.wyrdsekai.hermod.phone.Ids.INSTANCE.toCompare(second.phone().getIdentity().getKey()));
        var code = org.wyrdsekai.hermod.phone.Codes.INSTANCE.ofKey(second.phone().getIdentity());
        var put = robin.giving().paired(Map.of(), changed);
        assertThatThrownBy(() -> put.scanned(code)).isInstanceOf(NotSigned.class).hasMessageStartingWith("That is not the phone that answered");
        assertThatThrownBy(() -> robin.giving().paired(Map.of(), answer).scanned("hermod:person/" + h.house + "/" + second.phone().getIdentity().getPerson())).as("whose phone it is says nothing of its key").isInstanceOf(NotSigned.class);
        var planned = robin.giving().paired(Map.of(), answer);
        planned.scanned(code);
        h.linesSigned = 0;
        h.instead = List.of(h.line(robin, RecordBody.OwnKey.of(strange, robin.phone().getIdentity().getPerson(), "Robin's tablet"), Duration.ofDays(365), h.clock.instant()));
        assertThatThrownBy(() -> robin.giving().sign(planned)).isInstanceOf(NotSigned.class).hasMessage("that is another key than the one whose digits were compared");
        assertThat(h.linesSigned).isZero();
        assertThatThrownBy(() -> robin.giving().paired(Map.of(), answer.replace("\"key\"", "\"was\""))).as("of an earlier version").isInstanceOf(Refused.class).hasMessageStartingWith("Bring the machine with the page up to date");
    }

    // ── the machine with the page lies ──

    /** The second attack of the review, and every other line of its table, under each of the changes. */
    @Test
    void under_no_change_is_a_line_of_another_kind_or_about_something_else_signed() throws Exception {
        var robin = somebodyWithAFirstKey("Robin");
        var now = h.clock.instant();
        var year = Duration.ofDays(365);
        for (var by : List.of(sams, robin)) {
            var me = by.phone().getIdentity().getPerson();
            var lines = new LinkedHashMap<String, byte[]>();
            lines.put("a further key", h.line(by, RecordBody.OwnKey.of(SigningKey.generate(), me, "a phone"), year, now));
            lines.put("somebody new", h.line(by, new RecordBody.Person(SigningKey.generate().publicKey(), "Lee"), year, now));
            lines.put("an invitation", h.line(by, new RecordBody.Invitation(SigningKey.generate().publicKey()), Duration.ofMinutes(10), now));
            lines.put("a place in another group", h.line(by, new RecordBody.Membership(new GroupName(h.house, "guests"), h.lee, "Lee"), year, now));
            lines.put("a card for a year", h.line(by, Grant.of(h.house, new Who.Person(h.lee, "Lee"), Target.Offers.ofKind("card"), now, Grant.USE), year, now));
            lines.put("their folders", h.line(by, Grant.of(me, new Who.Person(h.lee, "Lee"), new Target.Data(""), now, Grant.READ, Grant.WRITE), year, now));
            lines.put("everything of theirs, to manage", h.line(by, Grant.of(me, new Who.Person(h.lee, "Lee"), new Target.Everything(), now, Grant.MANAGE), year, now));
            lines.put("somebody else put out", h.line(by, RecordBody.Revocation.ofRecord("person", h.kim), Duration.ofDays(366), now));
            lines.put("a phone ended", h.line(by, RecordBody.Revocation.ofKey(h.lee), Duration.ofDays(366), now));
            var changes = by == sams ? List.of(Map.of("who", "everyone", "what", "models", "for", "1d"), Map.of("change", "group-add", "group", "friends", "person", "Lee"), Map.of("who", "library", "what", "notices"), Map.of("who", "Lee", "what", "folder:09c65c9b2f7c8007"))
                : List.of(Map.of("who", "library", "what", "notices"), Map.of("who", "Lee", "what", "folder:09c65c9b2f7c8007"));
            for (var change : changes) {
                for (var l : lines.entrySet()) {
                    h.instead = null;
                    var planned = by.giving().change(change);
                    planned.looked();
                    h.linesSigned = 0;
                    h.instead = List.of(l.getValue());
                    assertThatThrownBy(() -> by.giving().sign(planned)).as(change + ": " + l.getKey()).isInstanceOf(NotSigned.class);
                    assertThat(h.linesSigned).as(change + ": " + l.getKey()).isZero();
                    // And with nothing chosen at all, none of them.
                    assertThatThrownBy(() -> by.phone().call("sign", Map.of("plan", "x"))).isInstanceOf(NotSigned.class).hasMessage("a line for the house list was to be signed, and nothing was chosen here that it belongs to");
                }
            }
        }
    }

    @Test
    void which_machine_is_meant_is_read_in_the_houses_list() throws Exception {
        var desk = sams.phone().call("record", Map.of("machine", "desk"));
        h.lies("record", a -> a.set("data", json(desk)));
        assertThatThrownBy(() -> sams.giving().change(Map.of("who", "everyone", "what", "tank/cards"))).isInstanceOf(NotSigned.class).hasMessageContaining("which machine that is");
        assertThatThrownBy(() -> sams.giving().change(Map.of("who", "Lee", "what", "models"))).as("nor who is meant").isInstanceOf(NotSigned.class);
    }

    /** A question of a program is answered to the one whose name is shown: whoever that is, the house's list says. */
    @Test
    void an_answer_goes_to_the_program_whose_name_was_shown() throws Exception {
        h.desk.change("sam", "2468", "allow", "who", "library", "what", "notices");
        var id = h.desk.says("library", "tell", "to", "sam", "text", "pay the bill?", "answers", "yes, no").path("told").get(0).path("id").asText();
        var t = json(sams.phone().call("told", Map.of())).path("told").get(0);
        for (var wrong : List.of(h.lee, "x")) assertThatThrownBy(() -> sams.giving().answer("desk", id, wrong, "library", "pay the bill?", List.of("yes", "no"), "yes")).as(wrong).isInstanceOf(NotSigned.class);
        assertThatThrownBy(() -> sams.giving().answer("desk", id, t.path("programId").asText(), "keeper", "pay the bill?", List.of("yes", "no"), "yes")).isInstanceOf(NotSigned.class).hasMessageStartingWith("that question is not from keeper: it would be answered to library");
        sams.giving().answer("desk", id, t.path("programId").asText(), "library", "pay the bill?", List.of("yes", "no"), "yes");
        assertThat(h.desk.says("library", "told", "id", id).path("answer").asText()).isEqualTo("yes");
    }
}
