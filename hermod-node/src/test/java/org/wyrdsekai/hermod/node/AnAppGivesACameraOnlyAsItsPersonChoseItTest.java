package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.wyrdsekai.hermod.HouseRecord;
import org.wyrdsekai.hermod.RecordBody;
import org.wyrdsekai.hermod.RecordBody.Grant;
import org.wyrdsekai.hermod.SigningKey;
import org.wyrdsekai.hermod.Target;
import org.wyrdsekai.hermod.Who;
import org.wyrdsekai.hermod.phone.Giving;
import org.wyrdsekai.hermod.phone.NotSigned;
import org.wyrdsekai.hermod.phone.Phone;
import org.wyrdsekai.hermod.phone.Refused;
import org.wyrdsekai.hermod.phone.SignedAlready;
import org.wyrdsekai.hermod.phone.Things;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.wyrdsekai.hermod.node.AppsHouse.b64;
import static org.wyrdsekai.hermod.node.AppsHouse.json;

/**
 * Kim's phone with the library of the apps, against the real page and service: tank has a camera of Kim's, desk serves the
 * page. First all of it goes as Kim means it. Then the machine with the page lies about one fact after the other, by
 * answering otherwise than the real one would, and the phone signs nothing.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class AnAppGivesACameraOnlyAsItsPersonChoseItTest {

    @TempDir Path dir;
    private AppsHouse h;
    private AppsHouse.App kims;
    private Phone phone;
    private Giving giving;

    @BeforeEach
    void kimHasAPhone() throws Exception {
        h = new AppsHouse(dir);
        h.confirm("Lee");
        h.together();
        kims = h.phoneOf("kid", "1111");
        phone = kims.phone();
        giving = kims.giving();
    }

    @AfterEach void stop() { if (h != null) h.close(); }

    private static String digits(String id) { return id.substring(0, 4) + " " + id.substring(4, 8); }

    private String lee() { return "Lee (" + digits(h.lee) + ")"; }

    private Giving.Planned toLee(String lasts) throws Exception { return to("Lee", lasts); }

    private Giving.Planned to(String whom, String lasts) throws Exception { return giving.planned(giving.given(giving.own(giving.senses().get(0)), giving.somebody(whom, ""), lasts, "", "", "")); }

    /** Its person has read what comes before, where there is something. */
    private static Giving.Planned compared(Giving.Planned p) { p.looked(); return p; }

    private static Map<String, String> flat(JsonNode args) { var m = new HashMap<String, String>(); args.properties().forEach(e -> m.put(e.getKey(), e.getValue().asText())); return m; }

    // ── as Kim means it ──

    @Test
    void its_owner_sees_it_gives_it_finds_it_among_what_they_gave_and_takes_it_back() throws Exception {
        var seen = giving.senses();
        assertThat(seen).hasSize(1);
        assertThat(seen.get(0).getWords() + ": " + seen.get(0).getNow()).isEqualTo("eye, a camera of tank: free");
        assertThat(h.leeGetsIt()).isFalse();
        var planned = toLee("7d");
        assertThat(planned.getSays()).containsExactly(lee() + " may see through your camera eye of tank for a week from now");
        assertThat(h.leeGetsIt()).as("nothing is given by looking at it").isFalse();
        assertThat(planned.getLook()).as("the house has confirmed Lee, and nothing stands before the yes").isNull();
        giving.sign(planned);
        assertThat(h.linesSigned).isEqualTo(1);
        assertThat(h.leeGetsIt()).isTrue();

        h.desk.says("lee", "use", "name", "eye", "machine", "tank", "sort", "camera", "pin", "3333");
        assertThat(giving.senses().get(0).getNow()).startsWith("Lee has it now, at desk, until ");
        assertThat(giving.gave()).hasSize(1);
        assertThat(giving.gave().get(0).getWords()).startsWith("Lee may see through your camera eye of tank, until ");
        assertThat(giving.gave().get(0).getMine()).as("and beside it what this phone signed").isEqualTo(planned.getSays().get(0));
        var back = giving.ending(giving.gave().get(0).getId());
        assertThat(back.getSays()).containsExactly("This ends: " + lee() + " may see through your camera eye of tank. It would have lasted another 6 days");
        giving.sign(back);
        assertThat(giving.gave()).as("the house shows it no more, and the phone still knows that it took it back").singleElement().satisfies(g -> {
            assertThat(g.isMissing()).isFalse(); assertThat(g.getWords()).isEmpty(); assertThat(g.getMine()).isEqualTo(planned.getSays().get(0)); assertThat(g.getTookBack()).isEqualTo("0 minutes");
        });
        h.together();
        h.tank.program.devices().look();
        assertThat(h.tank.program.devices().lent()).as("and it ends at once").isEmpty();
        assertThat(h.leeGetsIt()).isFalse();
    }

    @Test
    void who_asks_is_answered_with_ten_minutes_and_no_more() throws Exception {
        assertThat(h.leeGetsIt()).isFalse();
        var asks = json(phone.call("proposals", Map.of())).path("proposals").get(0);
        assertThat(asks.path("asking").asBoolean()).isTrue();
        var planned = giving.change(flat(asks.path("args")));
        assertThat(planned.getSays()).containsExactly(lee() + " may see through your camera eye of tank for ten minutes from now");
        giving.sign(compared(planned));
        assertThat(h.leeGetsIt()).isTrue();
        h.clock.pass(Duration.ofMinutes(10));
        assertThat(h.leeGetsIt()).isFalse();
    }

    /** What a program proposes is thought through by the phone as if its person had chosen it. */
    @Test
    void a_program_of_the_house_proposes_that_it_is_given_one_and_the_phone_makes_the_sentence_and_the_line() throws Exception {
        h.desk.says("library", "propose", "change", "allow", "who", "library", "what", "tank/eye", "for", "2d", "when", "sat,sun 09:00-18:00", "to", "Kim");
        var p = json(phone.call("proposals", Map.of())).path("proposals").get(0);
        var planned = giving.change(flat(p.path("args")));
        assertThat(planned.getSays()).containsExactly("library (" + digits(h.id("library")) + "), a program of the house, may see through your camera eye of tank for 2 days from now, on Saturdays, Sundays, 09:00 to 18:00 by the clock of the house (UTC)");
        assertThat(planned.getLook()).isNull();
        giving.sign(compared(planned));
        assertThat(h.signedBy(h.kim, "grant")).singleElement().satisfies(r -> assertThat(r.validForSeconds()).isEqualTo(172_800));
        // Without an end, or with more than can be said of a camera, it is not signed.
        assertThatThrownBy(() -> giving.change(Map.of("who", "library", "what", "tank/eye"))).hasMessage("Say for how long");
        assertThatThrownBy(() -> giving.change(Map.of("who", "library", "what", "tank/eye", "for", "2d", "tokens", "5"))).isInstanceOf(NotSigned.class);
    }

    @Test
    void every_length_and_the_hours_are_signed_as_the_house_writes_them() throws Exception {
        var own = giving.own(giving.senses().get(0));
        for (var c : List.of(List.of("once", "", "", "", "600"), List.of("3h", "", "09:00", "18:00", "10800"), List.of("1d", "sun, sat", "", "", "86400"), List.of("7d", "mon,tue,wed,thu,fri", "22:00", "06:00", "604800"), List.of("30d", "", "", "", "2592000"))) {
            giving.sign(compared(giving.planned(giving.given(own, giving.somebody("Lee", ""), c.get(0), c.get(1), c.get(2), c.get(3)))));
            assertThat(Long.toString(h.signedBy(h.kim, "grant").getLast().validForSeconds())).isEqualTo(c.get(4));
            h.clock.pass(Duration.ofSeconds(1));
        }
        assertThatThrownBy(() -> giving.given(own, giving.somebody("Lee", ""), "once", "sat", "", "")).hasMessage("Ten minutes are from now: leave the days and the hours out");
        assertThatThrownBy(() -> giving.given(own, giving.somebody("Lee", ""), "", "", "", "")).hasMessage("Say for how long");
    }

    @Test
    void nobody_sees_what_is_anothers_and_nobody_gives_it_to_themself_a_group_or_a_program_in_an_account() throws Exception {
        for (var no : List.of("household", "everyone", "group:household", "nobody", h.lee.substring(0, 8))) assertThatThrownBy(() -> giving.somebody(no, "")).as(no).isInstanceOf(Refused.class).hasMessageStartingWith("there is no person '" + no + "' in the house");
        assertThatThrownBy(() -> giving.somebody("id:" + h.lee.substring(0, 12), "")).hasMessage("Here somebody is said by their name, and not by some digits");
        assertThatThrownBy(() -> giving.somebody("Kim", "")).hasMessage("It is yours already");
        h.desk.change("sam", "2468", "program-add", "name", "helper");
        var own = giving.own(giving.senses().get(0));
        var helper = giving.somebody("helper", "");
        assertThatThrownBy(() -> giving.given(own, helper, "1d", "", "", "")).isInstanceOf(NotSigned.class).hasMessageContaining("a program in somebody's account");
        h.tank.says("root", "share-device", "name", "eye", "not", "yes");
        assertThat(giving.senses()).isEmpty();
    }

    @Test
    void only_what_has_the_form_of_a_camera_is_shown() throws Exception {
        for (var wrong : List.of(Map.of("name", "Eye"), Map.of("name", "a b"), Map.of("sort", "screen"))) {
            h.lies("senses", a -> { wrong.forEach(((ObjectNode) a.path("data").path("senses").get(0))::put); return a; });
            assertThat(giving.senses()).as(wrong.toString()).isEmpty();
        }
    }

    /** The name that stands for a camera is worked out twice, from the paper and not from each other. */
    @Test
    void a_phone_and_the_house_work_out_the_same_name_for_a_camera() {
        for (var x : List.of(List.of(h.house, h.kim, h.lee, "camera", "eye", "0123456789abcdef0123456789abcdef"), List.of("", "", "", "", "", ""), List.of(h.house, h.lee, h.kim, "microphone", "the-ear-of-t\u00e9", "f".repeat(32)))) {
            assertThat(Things.INSTANCE.name(x.get(0), x.get(1), x.get(2), x.get(3), x.get(4), x.get(5))).isEqualTo(Senses.data(x.get(0), x.get(1), x.get(2), x.get(3), x.get(4), x.get(5)));
        }
        var eye = h.tank.program.devices().settings().get(0);
        assertThat(Things.INSTANCE.name(h.house, h.tank.program.house().key().id(), h.kim, "camera", "eye", eye.seed())).isEqualTo(eye.data());
    }

    // ── what is shown of the house's list ──

    private List<String> typesOf(String... args) throws Exception {
        var types = new ArrayList<String>();
        for (var r : json(phone.call("record", Trial.args(args))).path("records")) types.add(new String(Base64.getDecoder().decode(r.path("signed").asText()), java.nio.charset.StandardCharsets.ISO_8859_1).replaceAll("(?s)^.{12}....record.{8}....([a-z]+).*", "$1"));
        return types;
    }

    @Test
    void of_the_list_a_phone_is_shown_only_the_line_that_it_names_and_one_way_in_which_that_is_so() throws Exception {
        assertThatThrownBy(() -> phone.call("record", Map.of("person", "id:" + h.lee.substring(0, 12)))).as("some digits are not tried out").isInstanceOf(Refused.class).hasMessageContaining("there is no person");
        assertThatThrownBy(() -> phone.call("record", Map.of("person", h.lee))).as("nor taken for digits where they are not written as such").isInstanceOf(Refused.class).hasMessageContaining("there is no person");
        var ada = h.lets("ada", "Ada");
        assertThatThrownBy(() -> phone.call("record", Map.of("machine", h.tank.program.house().key().id().substring(0, 12)))).isInstanceOf(Refused.class).hasMessageContaining("there is no machine");
        giving.sign(compared(toLee("7d")));
        h.desk.change("lee", "3333", "allow", "who", "library", "what", "notices", "for", "3d");
        var lees = h.signedBy(h.lee, "grant").get(0).id();
        for (var no : List.of(lees, lees.substring(0, 8), "", "0")) assertThatThrownBy(() -> phone.call("record", Map.of("gave", no))).as("what another gave").isInstanceOf(Refused.class).hasMessage("that is nothing that you gave, or it has ended");
        assertThat(typesOf("person", "Lee")).as("the house's own word needs no other").containsExactly("house", "person");
        assertThat(typesOf("person", "id:" + ada)).as("Ada, sam who let Ada in, the key that sam did it with, and by what sam could").containsExactly("house", "person", "person", "key", "grant", "membership");
        // Kim may let people in by two grants that name Kim, and by no group. Of somebody whom Kim let in, one of the two is told.
        var list = h.desk.program.house().list();
        var houses = LockedSecret.read(h.desk.home.state().resolve("owner-secret.json"), Trial.PASSPHRASE.toCharArray()).houseKey();
        var kims = KeyFile.load(h.desk.home.state().resolve("people/kid-key.json"));
        for (int days : List.of(8, 9)) {
            var at = h.clock.instant();
            assertThat(list.add(HouseRecord.sign(Grant.of(h.house, new Who.Person(h.kim, "Kim"), new Target.People(), at, Grant.MANAGE), h.house, houses, at, at, Duration.ofDays(days)), at).reason()).isEmpty();
        }
        h.clock.pass(Duration.ofSeconds(1));
        assertThat(list.add(list.next(new RecordBody.Person(SigningKey.generate().publicKey(), "Robin"), h.kim, kims, Duration.ofDays(5), h.clock.instant()), h.clock.instant()).reason()).isEmpty();
        assertThat(typesOf("person", "Robin")).containsExactly("house", "person", "person", "grant");
        assertThat(giving.somebody("Robin", "").getLetInBy()).as("and it is enough for the phone").isEqualTo("Kim");
        assertThat(typesOf("machine", "tank")).containsExactly("house", "machine");
        h.desk.change("sam", "2468", "group-add", "group", "friends", "person", "Lee");
        assertThat(typesOf("person", "Lee", "group", "friends")).as("who is in a group is told to nobody who did not put them there").containsExactly("house");
    }

    /** The phone believes a way only if it held when somebody was let in. So one that did not is not shown to it, though the list has it first. */
    @Test
    void a_way_that_did_not_hold_when_somebody_was_let_in_is_not_shown_in_the_place_of_the_one_that_did() throws Exception {
        var list = h.desk.program.house().list();
        var houses = LockedSecret.read(h.desk.home.state().resolve("owner-secret.json"), Trial.PASSPHRASE.toCharArray()).houseKey();
        var in = list.person(h.lets("ada", "Ada"), h.clock.instant()).record().signedAt();
        h.clock.pass(Duration.ofSeconds(2));
        java.util.function.Supplier<List<HouseRecord>> ways = () -> list.records(h.clock.instant()).stream().filter(r -> RecordBody.read(r.type(), r.body()).orElse(null) instanceof Grant g && g.may().equals(List.of(Grant.MANAGE)) && (g.on() instanceof Target.People || g.on() instanceof Target.Everything)).toList();
        for (var when : List.of(List.of(in.plusSeconds(1), in.minusSeconds(1)), List.of(in.minusSeconds(1), in.plusSeconds(1)))) { // given later; and given before, to begin later
            var first = ways.get().get(0).id();
            HouseRecord late = null;
            for (int n = 0; n < 200_000 && (late == null || late.id().compareTo(first) >= 0); n++)
                late = HouseRecord.sign(Grant.of(h.house, new Who.Person(h.sam, "sam"), new Target.People(), when.get(1), Grant.MANAGE), h.house, houses, when.get(0), when.get(0), Duration.ofDays(9).plusSeconds(n));
            assertThat(list.add(late, h.clock.instant()).reason()).isEmpty();
            assertThat(ways.get().get(0).id()).as("the list has it first").isEqualTo(late.id());
            assertThat(typesOf("person", "Ada")).containsExactly("house", "person", "person", "key", "grant", "membership");
            assertThat(giving.somebody("Ada", "").getLetInBy()).isEqualTo("sam");
        }
    }

    // ── the machine with the page lies ──

    private void refuses(String why, ThrowingCallable what) { refuses(why, what, 0); }

    private void refuses(String why, ThrowingCallable what, int before) {
        assertThatThrownBy(what).as(why).isInstanceOf(NotSigned.class);
        assertThat(h.linesSigned).as(why + ": no line was signed").isEqualTo(before);
    }

    private static ObjectNode shown(byte[] signed, byte[] signature) { return PretendPhone.object().put("signed", b64(signed)).put("signature", b64(signature)); }

    @Test
    void who_a_name_stands_for_is_not_taken_from_the_machine_with_the_page() throws Exception {
        var library = phone.call("record", Map.of("person", "library"));
        h.lies("record", a -> a.set("data", json(library)));
        refuses("another's line", () -> giving.somebody("Lee", ""));
        // A line of its own making, that says that some key is Lee's, with all that the real one rests on.
        var mine = SigningKey.generate();
        var oneMoment1 = h.clock.instant(); // read once: when a record is signed and from when it counts are one moment
        var forged = HouseRecord.sign(new RecordBody.Person(mine.publicKey(), "Lee"), h.house, h.house, AppsHouse.named(h.house), oneMoment1, oneMoment1, Duration.ofDays(9));
        h.lies("record", a -> { ((ArrayNode) a.path("data").path("records")).removeAll().add(shown(forged.signedBytes(), mine.sign(forged.signedBytes()))); return a; });
        refuses("a line of its own making", () -> giving.somebody("Lee", ""));
        // In an asking: whoever it is changed to is who the person reads.
        h.lie = a -> a;
        h.leeGetsIt();
        var args = flat(json(phone.call("proposals", Map.of())).path("proposals").get(0).path("args"));
        args.put("who", "person:id:" + h.id("library"));
        refuses("whom the machine calls Lee", () -> giving.change(args));
        args.put("named", "library");
        assertThat(giving.change(args).getSays().get(0)).startsWith("library (" + digits(h.id("library")) + "), a program of the house, may see through your camera eye of tank for ten minutes");
        args.put("named", "Lee");
        for (var no : List.of("person:Lee", "Lee", "everyone", "person:" + h.lee, "person:id:" + h.lee.substring(0, 12), "person:xyz" + h.lee)) { args.put("who", no); refuses(no, () -> giving.change(args)); }
        args.put("who", "person:id:" + h.lee);
        args.remove("named");
        refuses("nobody says what they are called", () -> giving.change(args));
    }

    private static final String FOLDER = "folder:09c65c9b2f7c8007";

    /** Something other than a camera, for which nobody needs to be confirmed by the house. */
    private Giving.Planned folder(String whom) throws Exception { return giving.change(Map.of("who", whom, "what", FOLDER, "for", "7d")); }

    /** The first attack of the review: sam may let people in, and shows Kim's phone, and nobody else, that sam is called Ada. */
    @Test
    void somebody_who_lets_people_in_and_names_a_member_otherwise_is_not_believed() throws Exception {
        var ada = h.lets("ada", "Ada");
        assertThat(giving.somebody("Ada", "").getLetInBy()).isEqualTo("sam");
        folder("Ada").looked();
        giving.sign(folder("Ada")); // the phone learns who Ada is
        h.linesSigned = 0;
        samNames(h.sam, "Ada");
        assertThatThrownBy(() -> giving.somebody("Ada", "")).isInstanceOf(NotSigned.class).hasMessage("somebody who lets people in calls themself Ada, and the house does not");
        // Somebody else of the house, of whom nothing else is shown: the phone knew another Ada, and says so before anything is signed.
        samNames(h.id("library"), "Ada");
        refuses("a camera goes by the house's own word", () -> to("Ada", "7d"));
        var planned = samsPlan("Ada");
        assertThat(planned.getLook().getSays()).isEqualTo("This phone knew somebody else by the name Ada (" + digits(ada) + "). This one is " + digits(h.id("library")) + ". If you know why, go on. If not, say no, and ask whoever looks after the house.");
        assertThat(planned.getLook().getDigits() + planned.getLook().getScan()).as("nobody compares anything").isEmpty();
        assertThatThrownBy(() -> giving.sign(planned)).isInstanceOf(NotSigned.class).hasMessage("something is to be looked at first");
        planned.lookedWithoutComparing();
        assertThatThrownBy(() -> giving.sign(planned)).as("there is no other way on").isInstanceOf(NotSigned.class);
        assertThat(samsPlan("Ada").getLook()).as("and says it again until its person has looked").isNotNull();
        planned.looked();
        assertThat(samsPlan("Ada").getLook()).isNull();
        // And one that only looks like it.
        samNames(h.id("library"), "\u0410da"); // with a Cyrillic letter at the beginning
        assertThat(samsPlan("\u0410da").getLook().getSays()).contains(" The name is written in letters of more than one alphabet: it may only look like the name of somebody you know.");
        assertThat(h.linesSigned).isZero();
    }

    /** The machine with the page lies about who somebody is, and takes whatever the phone would give them for good. */
    private Giving.Planned samsPlan(String name) throws Exception {
        var lies = h.lie;
        h.lie = a -> h.asked.equals("plan") ? PretendPhone.object().set("data", PretendPhone.object().put("plan", "p")) : lies.apply(a);
        try { return folder(name); } finally { h.lie = lies; }
    }

    /** sam shows Kim's phone, and nobody else, a line that gives a member this name; and whoever is asked for by it, the machine with the page answers with that line. */
    private void samNames(String member, String name) throws Exception {
        var sams = KeyFile.load(h.desk.home.state().resolve("people/sam-key.json"));
        h.lie = a -> a;
        if (h.desk.program.house().list().called("Una", h.clock.instant()).isEmpty()) h.lets("una", "Una");
        var real = (ObjectNode) json(phone.call("record", Map.of("person", "Una")));
        var oneMoment2 = h.clock.instant(); // read once: when a record is signed and from when it counts are one moment
        var line = HouseRecord.sign(new RecordBody.Person(h.desk.program.house().list().person(member, h.clock.instant()).body().key(), name), h.house, h.sam, sams, oneMoment2, oneMoment2, Duration.ofDays(300));
        var records = (ArrayNode) real.path("records");
        records.remove(1);
        records.insert(1, shown(line.signedBytes(), sams.sign(line.signedBytes())));
        // Of a machine the phone is told the truth, and of what it gave.
        h.lie = a -> h.asked.equals("record") && h.askedWith.contains("\"person\"") ? PretendPhone.object().set("data", real) : a;
    }

    /**
     * The attack that the name under a grant is for: a name that nobody of the house has, shown to a phone that never saw
     * its bearer, and so without a word. The phone signs what its person read, and that opens nothing; and what would open
     * something is not what they read.
     */
    @Test
    void somebody_who_was_shown_under_another_name_gets_nothing_by_what_the_phone_signs() throws Exception {
        var library = h.id("library");
        samNames(library, "Robin");
        assertThatThrownBy(() -> folder("Robin")).as("a machine with the page that is honest about it finds it out").isInstanceOf(Refused.class).hasMessageContaining("whom you read as 'Robin' is called 'library' in the house's list");
        var now = h.clock.instant();
        var data = new Target.Data("folder-09c65c9b2f7c8007");
        h.instead = List.of(h.line(kims, Grant.of(h.kim, new Who.Person(library, "library"), data, now, Grant.READ, Grant.WRITE), Duration.ofDays(7), now));
        var honest = samsPlan("Robin");
        assertThat(honest.getLook()).isNull();
        assertThatThrownBy(() -> giving.sign(honest)).isInstanceOf(NotSigned.class).hasMessage("that calls them otherwise than you read it");
        h.instead = List.of(h.line(kims, Grant.of(h.kim, new Who.Person(library, "robin"), data, now, Grant.READ, Grant.WRITE), Duration.ofDays(7), now));
        var small = samsPlan("Robin");
        assertThatThrownBy(() -> giving.sign(small)).as("not even in small letters").isInstanceOf(NotSigned.class);
        assertThat(h.linesSigned).isZero();
        var asRead = Grant.of(h.kim, new Who.Person(library, "Robin"), data, now, Grant.READ, Grant.WRITE);
        h.instead = List.of(h.line(kims, asRead, Duration.ofDays(7), now));
        giving.sign(samsPlan("Robin"));
        assertThat(h.linesSigned).as("that is what its person read").isEqualTo(1);
        // Whoever has that signature brings the line to the house: it is kept, and allows nothing.
        var list = h.desk.program.house().list();
        var line = list.next(asRead, h.kim, KeyFile.load(h.desk.home.state().resolve("people/kid-key.json")), Duration.ofDays(7), now);
        assertThat(list.add(line, now).reason()).isEmpty();
        var folder = new org.wyrdsekai.hermod.Thing.Data(new org.wyrdsekai.hermod.PrivateData(h.kim, "folder-09c65c9b2f7c8007"));
        assertThat(list.may(library, folder, Grant.READ, now)).isFalse();
        assertThat(list.add(list.next(Grant.of(h.kim, new Who.Person(library, "library"), data, now, Grant.READ), h.kim, KeyFile.load(h.desk.home.state().resolve("people/kid-key.json")), Duration.ofDays(7), now.plusMillis(5)), now.plusMillis(5)).reason()).isEmpty();
        assertThat(list.may(library, folder, Grant.READ, now.plusMillis(5))).as("which the true name would").isTrue();
    }

    // ── whom the house has confirmed ──

    @Test
    void to_somebody_whom_the_house_has_not_confirmed_no_camera_is_given_and_it_is_said_what_to_do() throws Exception {
        var ada = h.lets("ada", "Ada");
        h.linesSigned = 0;
        var why = "the house itself has not confirmed Ada, and a camera or a microphone is given to nobody else. No app can do that. At the computer with the key of the house, somebody types hermod confirm id:" + ada.substring(0, 12)
            + ". It shows a picture, and Ada scans it with the app, on the phone with which they joined";
        assertThatThrownBy(() -> to("Ada", "7d")).isInstanceOf(NotSigned.class).hasMessage(why);
        assertThatThrownBy(() -> giving.change(Map.of("who", "Ada", "what", "tank/eye", "for", "1d"))).as("nor where a program proposes it").isInstanceOf(NotSigned.class).hasMessage(why);
        assertThatThrownBy(() -> h.desk.says("ada", "use", "name", "eye", "machine", "tank", "sort", "camera", "pin", "5555")).hasMessage(Senses.NOT_YOURS);
        var asks = json(phone.call("proposals", Map.of())).path("proposals").get(0);
        assertThat(asks.path("confirmed").asBoolean()).isFalse();
        assertThatThrownBy(() -> giving.change(flat(asks.path("args")))).as("nor where they ask").isInstanceOf(NotSigned.class).hasMessage(why);
        // The machine with the page says that the house has confirmed them: the phone reads that in the house's list.
        h.lies("people", a -> { for (var p : a.path("data").path("people")) ((ObjectNode) p).put("confirmed", true); return a; });
        var lied = h.phoneOf("sam", Trial.PASSPHRASE).giving().whom().stream().filter(w -> w.getName().equals("Ada")).findFirst().orElseThrow();
        assertThat(lied.getMayHave()).isTrue();
        assertThatThrownBy(() -> to(lied.getSaid(), "7d")).isInstanceOf(NotSigned.class).hasMessage(why);
        assertThat(h.linesSigned).isZero();
        h.lie = a -> a;
        h.confirm("Ada");
        h.together();
        giving.sign(to("Ada", "7d"));
        assertThat(h.linesSigned).as("and then without a stop").isEqualTo(1);
    }

    /** Two of one name, of whom one was confirmed: a name says neither, and the list tells them apart. */
    @Test
    void of_two_who_have_one_name_the_list_says_which_and_only_the_confirmed_one_can_have_a_camera() throws Exception {
        var list = h.desk.program.house().list();
        var twin = SigningKey.generate();
        assertThat(list.add(list.next(new RecordBody.Person(twin.publicKey(), "LEE"), h.sam, KeyFile.load(h.desk.home.state().resolve("people/sam-key.json")), Duration.ofDays(9), h.clock.instant()), h.clock.instant()).reason()).isEmpty();
        h.together();
        var people = h.phoneOf("sam", Trial.PASSPHRASE).giving().whom();
        var words = people.stream().map(w -> w.getForCamera()).toList();
        assertThat(words).contains("Lee (" + digits(h.lee) + "), and somebody else has this name too, confirmed by the house", "LEE (" + digits(twin.id()) + "), and somebody else has this name too, not confirmed by the house", "library, a program of the house", "Kim, confirmed by the house");
        assertThat(people.stream().filter(w -> w.isMe()).map(w -> w.getName())).containsExactly("sam");
        assertThatThrownBy(() -> giving.somebody("Lee", "")).isInstanceOf(Refused.class).hasMessageStartingWith("Two people of the house have that name, and a name does not say which. Choose them from a list");
        var lee = people.stream().filter(w -> w.getSaid().equals("id:" + h.lee)).findFirst().orElseThrow();
        giving.sign(giving.change(Map.of("who", lee.getSaid(), "named", lee.getName(), "what", "tank/eye", "for", "1d")));
        assertThat(h.leeGetsIt()).isTrue();
        refuses("the other", () -> giving.change(Map.of("who", "id:" + twin.id(), "named", "LEE", "what", "tank/eye", "for", "1d")), 1);
        refuses("another than was read", () -> giving.somebody("id:" + h.lee, "Robin"), 1);
        refuses("one that is only like it", () -> giving.somebody("id:" + h.lee, "lee"), 1);
    }

    /** The house calls Lee otherwise now. What Lee was given by the name of before counts no more, and that is said wherever it is shown. */
    @Test
    void what_was_given_to_somebody_by_their_name_of_before_is_said_to_count_no_more() throws Exception {
        giving.sign(toLee("7d"));
        assertThat(h.leeGetsIt()).isTrue();
        h.desk.change("sam", Trial.PASSPHRASE, "rename", "person", "Lee", "name", "Robin");
        assertThat(h.leeGetsIt()).isFalse();
        var it = giving.gave().get(0);
        assertThat(it.getWords()).contains("But it was given to 'Lee', and the house calls them Robin now: it counts no more. If you mean them, give it anew");
        var back = giving.ending(it.getId());
        assertThat(back.getSays().get(0)).startsWith("This ends: Robin (" + digits(h.lee) + ") may see through your camera eye of tank. It was given to 'Lee', and the machine with the page now shows them as Robin. If that is so, it counts no more; end it all the same. It would have lasted another ");
        var anew = to("Robin", "7d");
        assertThat(anew.getLook().getSays()).startsWith("This phone knew whoever this is as Lee. The machine with the page now calls them Robin. ");
        giving.sign(compared(anew));
        assertThat(h.leeGetsIt()).isTrue();
    }

    /** Every letter that there is, and every pair of two that a key can turn into one: a phone takes a name for the same as the machines of the house do. */
    @Test
    void a_phone_and_the_house_take_the_same_names_for_one() {
        var phones = org.wyrdsekai.hermod.phone.NameKey.INSTANCE;
        var names = new ArrayList<String>(List.of("", "Kim", "Kirn", "K. i-m", "PauI", "Pau1", "Vvill", "WiII", "Ella", "Eila", "\ud800", "\udc00x", "x\ud83d", "rrn", "vvv", "IL1l0O", "Jos\u00e9", "Jose\u0301", "\u039a\u0399\u039c", "\ufb03", "\u200b", "Ian", "lan", "Lan"));
        for (int c = 0; c <= Character.MAX_CODE_POINT; c++) names.add(Character.toString(c));
        for (var name : names) {
            if (phones.byLetters(name).equals(org.wyrdsekai.hermod.NameKey.byLetters(name)) && phones.byLook(name).equals(org.wyrdsekai.hermod.NameKey.byLook(name)) && phones.isName(name) == org.wyrdsekai.hermod.NameKey.isName(name)) continue;
            throw new AssertionError("not the same for " + name.codePoints().mapToObj(Integer::toHexString).toList());
        }
        var few = names.subList(0, 24);
        for (var a : few) for (var b : few) {
            assertThat(phones.same(a, b)).as(a + ", " + b).isEqualTo(org.wyrdsekai.hermod.NameKey.same(a, b));
            assertThat(phones.isOf(a, b)).as(a + " of " + b).isEqualTo(org.wyrdsekai.hermod.NameKey.isOf(a, b));
        }
    }

    /** With a name that was given to somebody else, the end of one grant could be read as the end of another. */
    @Test
    void what_is_taken_back_goes_by_the_memory_too_and_can_be_taken_back_from_somebody_whom_the_phone_cannot_name() throws Exception {
        giving.sign(compared(toLee("7d")));
        var id = giving.gave().get(0).getId();
        samNames(h.lee, "Robin");
        var back = giving.ending(id);
        assertThat(back.getSays().get(0)).startsWith("This ends: Robin (" + digits(h.lee) + ")").contains("It was given to 'Lee', and the machine with the page now shows them as Robin. If that is so, it counts no more; end it all the same.");
        assertThat(back.getLook().getSays()).startsWith("This phone knew whoever this is as Lee. The machine with the page now calls them Robin. ");
        assertThatThrownBy(() -> giving.sign(back)).isInstanceOf(NotSigned.class).hasMessage("something is to be looked at first");
        // A line that nobody vouches for names nobody, and hinders no taking back.
        h.lie = a -> { var all = a.path("data").path("records"); if (h.asked.equals("record") && h.askedWith.contains("\"person\"")) ((ArrayNode) all).remove(all.size() - 1); return a; };
        var nameless = giving.ending(id);
        assertThat(nameless.getSays().get(0)).startsWith("This ends: somebody whom this phone cannot name (" + digits(h.lee) + ") may see through your camera eye of tank");
        giving.sign(nameless);
        assertThat(h.signedBy(h.kim, "grant")).isEmpty();
    }

    /** "Done" is said by the machine with the page. That something was signed, the phone knows by itself. */
    @Test
    void a_taking_back_that_was_never_signed_is_not_done() throws Exception {
        giving.sign(compared(toLee("7d")));
        var back = giving.ending(giving.gave().get(0).getId());
        h.instead = List.of();
        assertThatThrownBy(() -> giving.sign(back)).isInstanceOf(NotSigned.class).hasMessage("the house asked for no signature. Nothing was signed, and nothing has changed");
        h.lies("gave", a -> { ((ObjectNode) a.path("data")).putArray("lines"); return a; });
        assertThat(giving.gave()).as("and the phone has not forgotten what it gave").singleElement().satisfies(g -> { assertThat(g.isMissing()).isTrue(); assertThat(g.getTookBack()).isEmpty(); });
        h.lie = a -> a;
        h.instead = null;
        giving.sign(back);
        assertThatThrownBy(() -> giving.sign(back)).as("a yes is used once").isInstanceOf(NotSigned.class).hasMessage("that is signed already");
        h.clock.pass(Duration.ofHours(3));
        assertThat(giving.gave().get(0).getTookBack()).isEqualTo("3 hours");
        h.clock.pass(Duration.ofDays(7));
        assertThat(giving.gave()).as("until it would have ended by itself").isEmpty();
    }

    @Test
    void which_machine_a_name_stands_for_is_not_taken_from_the_machine_with_the_page() throws Exception {
        // Kim has a camera of the same name at desk. The machine with the page says that it is tank's.
        h.desk.says("root", "share-device", "name", "eye", "sort", "camera", "which", SenseDesk.OTHER_CAMERA, "whose", "Kim", "at", "10.0.0.5");
        h.settle();
        var desks = giving.senses().stream().filter(s -> s.getMachine().equals("desk")).findFirst().orElseThrow();
        var tanks = giving.senses().stream().filter(s -> s.getMachine().equals("tank")).findFirst().orElseThrow();
        assertThat(giving.own(desks).getMachine()).isEqualTo("desk");
        h.lies("senses", a -> { for (var s : a.path("data").path("senses")) ((ObjectNode) s).put("machine", s.path("machine").asText().equals("tank") ? "desk" : "tank"); return a; });
        assertThatThrownBy(() -> giving.own(tanks)).isInstanceOf(NotSigned.class).hasMessage("that is eye, a camera of desk, and not what was chosen");
        // Or it says that the one of tank is at desk: then its name in the house's list is not the one that these facts make.
        var deskId = h.desk.program.house().key().id();
        h.lies("senses", a -> { for (var s : a.path("data").path("senses")) ((ObjectNode) s.path("args")).put("at", deskId); return a; });
        refuses("another machine's id", () -> giving.own(tanks));
    }

    @Test
    void which_camera_it_is_is_not_taken_from_the_machine_with_the_page() throws Exception {
        var eye = giving.senses().get(0);
        for (var wrong : List.of(Map.of("called", "door"), Map.of("sort", "microphone"), Map.of("seed", "0".repeat(32)), Map.of("seed", "x"), Map.of("what", "thing-0123456789abcdef0123456789"), Map.of("at", "tank"))) {
            h.lies("senses", a -> { wrong.forEach(((ObjectNode) a.path("data").path("senses").get(0).path("args"))::put); return a; });
            refuses(wrong.toString(), () -> giving.own(eye));
        }
        // Each part has its form, also where the name of the data is made from the odd one.
        var tanks = h.tank.program.house().key().id();
        for (var odd : List.of(List.of(tanks, "camera", "Bedroom", "0".repeat(32)), List.of(tanks, "screen", "eye", "0".repeat(32)), List.of(tanks, "camera", "eye", "0".repeat(33)), List.of("tank", "camera", "eye", "0".repeat(32)))) {
            var args = new HashMap<>(Map.of("who", "person:id:" + h.lee, "named", "Lee", "at", odd.get(0), "sort", odd.get(1), "called", odd.get(2), "seed", odd.get(3), "once", "yes", "what", Senses.data(h.house, odd.get(0), h.kim, odd.get(1), odd.get(2), odd.get(3))));
            h.lie = a -> a;
            assertThatThrownBy(() -> giving.change(args)).as(odd.toString()).isInstanceOf(NotSigned.class).hasMessage("what was said of that camera or microphone does not hold together");
        }
        // One that hangs together, and is another than the person pointed at.
        var data = Senses.data(h.house, tanks, h.kim, "camera", "bedroom", "0".repeat(32));
        h.lies("senses", a -> { ((ObjectNode) a.path("data").path("senses").get(0).path("args")).put("called", "bedroom").put("seed", "0".repeat(32)).put("what", data); return a; });
        assertThatThrownBy(() -> giving.own(eye)).isInstanceOf(NotSigned.class).hasMessage("that is bedroom, a camera of tank, and not what was chosen");
        assertThat(h.linesSigned).isZero();
    }

    /** What a machine with the page would have the phone sign in the place of what was chosen: each written as the house writes it. */
    @Test
    void another_line_than_was_chosen_gets_no_signature_whatever_the_house_said_before() throws Exception {
        var on = new Target.Data(h.tank.program.devices().settings().get(0).data());
        var now = h.clock.instant();
        var right = Grant.of(h.kim, new Who.Person(h.lee, "Lee"), on, now, Grant.READ);
        var week = Duration.ofDays(7);
        var lines = new java.util.LinkedHashMap<String, byte[]>();
        lines.put("to somebody else", h.line(kims, Grant.of(h.kim, new Who.Person(h.id("library"), "library"), on, now, Grant.READ), week, now));
        lines.put("to Lee, as somebody else", h.line(kims, Grant.of(h.kim, new Who.Person(h.lee, "library"), on, now, Grant.READ), week, now));
        lines.put("to everybody", h.line(kims, Grant.of(h.kim, new Who.Everyone(), on, now, Grant.READ), week, now));
        lines.put("to give to others", h.line(kims, Grant.of(h.kim, new Who.Person(h.lee, "Lee"), on, now, Grant.MANAGE), week, now));
        lines.put("another thing", h.line(kims, Grant.of(h.kim, new Who.Person(h.lee, "Lee"), new Target.Data("thing-" + "0".repeat(26)), now, Grant.READ), week, now));
        lines.put("everything", h.line(kims, Grant.of(h.kim, new Who.Person(h.lee, "Lee"), new Target.Everything(), now, Grant.READ), week, now));
        lines.put("longer", h.line(kims, right, Duration.ofDays(8), now));
        lines.put("at other hours", h.line(kims, right.at("daily 00:00-06:00"), week, now));
        lines.put("later", h.line(kims, right, week, now.plus(Duration.ofDays(1))));
        lines.put("a further key", h.line(kims, RecordBody.OwnKey.of(SigningKey.generate(), h.kim, "another phone"), week, now));
        for (var l : lines.entrySet()) {
            h.instead = null;
            var planned = toLee("7d");
            h.instead = List.of(l.getValue());
            compared(planned);
            refuses(l.getKey(), () -> giving.sign(planned));
        }
        // The very line that all of these were made from is signed: it was the lie in each that was seen.
        h.instead = null;
        var planned = toLee("7d");
        h.instead = List.of(h.line(kims, right, week, now));
        giving.sign(compared(planned));
        assertThat(h.linesSigned).isEqualTo(1);
    }

    /** The third attack of the review: a second grant, a millisecond apart, that is brought to the house once the first is taken back. */
    @Test
    void one_yes_is_one_grant() throws Exception {
        var now = h.clock.instant();
        var right = Grant.of(h.kim, new Who.Person(h.lee, "Lee"), new Target.Data(h.tank.program.devices().settings().get(0).data()), now, Grant.READ);
        var planned = compared(toLee("30d"));
        h.instead = List.of(h.line(kims, right, Duration.ofDays(30), now), h.line(kims, right, Duration.ofDays(30), now.plusMillis(1)));
        assertThatThrownBy(() -> giving.sign(planned)).as("the first is signed, and that is what is said").isInstanceOf(SignedAlready.class).hasMessageStartingWith("more was to be signed than was chosen: that is signed already. What this phone had signed by then may count.");
        assertThat(h.linesSigned).isEqualTo(1);
        h.instead = null;
        assertThat(giving.gave()).as("what it signed the phone knows, whatever became of it").singleElement().satisfies(g -> { assertThat(g.isMissing()).isTrue(); assertThat(g.getMine()).isEqualTo(planned.getSays().get(0)); });
    }

    /** Whatever goes wrong once a signature has left the phone: it is never said that the phone did not sign. */
    @Test
    void what_goes_wrong_after_the_phone_signed_is_said_as_that() throws Exception {
        var after = Map.<String, java.util.function.UnaryOperator<ObjectNode>>of("the house says no", a -> PretendPhone.object().put("error", "something went wrong here"), "nothing that can be read", a -> PretendPhone.object().put("talk", 5).put("sign", "?"),
            "another thing to sign", a -> PretendPhone.object().put("talk", "0").put("sign", b64("pay somebody".getBytes())), "nothing at all", a -> PretendPhone.object());
        for (var how : after.entrySet()) {
            var planned = compared(toLee("7d"));
            h.linesSigned = 0;
            h.lie = a -> h.linesSigned == 0 ? a : how.getValue().apply(a);
            assertThatThrownBy(() -> giving.sign(planned)).as(how.getKey()).isInstanceOf(SignedAlready.class).hasMessageContaining("What this phone had signed by then may count. If you do it once more, there may be two");
            h.lie = a -> a;
            h.clock.pass(Duration.ofSeconds(1));
        }
        assertThat(giving.gave()).hasSize(after.size()).allMatch(g -> !g.getMine().isEmpty());
    }

    /** An asking waits at a machine that has just started: the yes is signed and counts, whatever becomes of putting the asking away. */
    @Test
    void a_machine_that_has_just_started_is_asked_again_with_words_for_the_screen() throws Exception {
        assertThat(h.leeGetsIt()).isFalse();
        var asks = json(phone.call("proposals", Map.of())).path("proposals").get(0);
        h.tank.says("root", "share-device", "name", "ear", "sort", "microphone", "which", SenseDesk.MICROPHONE, "whose", "Lee", "at", "10.0.0.9"); // its doors open anew
        h.together();
        var said = new ArrayList<String>();
        phone.setWaits(said::add);
        h.whenPaused = () -> { h.clock.pass(Duration.ofSeconds(8)); h.together(); };
        assertThat(giving.call("decline", Map.of("machine", "tank", "number", asks.path("number").asText()))).contains("gone");
        assertThat(said).isNotEmpty().allMatch(w -> w.startsWith("That machine takes nothing yet: it may have just started. This phone asks it again"));
    }

    /** The two lines of the list with their digits swapped: what is read is made from what ends, and not from what was shown beside it. */
    @Test
    void what_is_taken_back_is_said_in_words_made_from_it_and_a_list_that_hides_something_is_noticed() throws Exception {
        for (var to : List.of("Lee", "library")) giving.sign(compared(to(to, "7d")));
        h.linesSigned = 0;
        var lees = giving.gave().stream().filter(g -> g.getMine().startsWith("Lee ")).findFirst().orElseThrow();
        var librarys = giving.gave().stream().filter(g -> g.getMine().startsWith("library ")).findFirst().orElseThrow();
        h.lies("gave", a -> { for (var l : a.path("data").path("lines")) ((ObjectNode) l).put("id", l.path("id").asText().equals(lees.getId()) ? librarys.getId() : lees.getId()); return a; });
        var swapped = giving.gave().stream().filter(g -> g.getWords().startsWith("Lee ")).findFirst().orElseThrow();
        assertThat(swapped.getMine()).as("beside the machine's words are the phone's own").startsWith("library ");
        assertThat(giving.ending(swapped.getId()).getSays().get(0)).startsWith("This ends: library (");
        h.lies("gave", a -> { ((ObjectNode) a.path("data")).putArray("lines"); return a; });
        assertThat(giving.gave()).hasSize(2).allMatch(org.wyrdsekai.hermod.phone.Gave::isMissing);
        giving.forget(lees.getId());
        assertThat(giving.gave()).as("until its person wants to hear of it no more").hasSize(1);

        var other = phone.call("record", Map.of("gave", librarys.getId()));
        h.lies("record", a -> { h.lie = x -> x; return a.set("data", json(other)); }); // once: who is meant in it is then asked as ever
        refuses("another than was pointed at", () -> giving.ending(lees.getId()));
        h.lie = a -> a;
        var back = giving.ending(lees.getId());
        var ids = h.signedBy(h.kim, "grant").stream().map(HouseRecord::id).toList();
        h.instead = List.of(h.line(kims, RecordBody.Revocation.ofRecord("grant", ids.stream().filter(i -> i.startsWith(librarys.getId())).findFirst().orElseThrow()), Duration.ofDays(8), h.clock.instant()));
        assertThatThrownBy(() -> giving.sign(back)).isInstanceOf(NotSigned.class).hasMessage("that would take back something else than was chosen");
        assertThat(h.linesSigned).isZero();
    }

    @Test
    void a_machine_with_the_page_of_an_earlier_version_is_named_as_what_is_missing() throws Exception {
        h.lie = a -> h.asked.equals("record") ? PretendPhone.object().put("error", "this version does not know 'record'") : a;
        for (var ask : List.<ThrowingCallable>of(() -> giving.somebody("Lee", ""), () -> giving.ending("00000000"))) assertThatThrownBy(ask).isInstanceOf(Refused.class).hasMessageStartingWith("Bring the machine with the page up to date");
        h.lie = a -> h.asked.equals("record") ? PretendPhone.object().put("error", "there are 2 of the name 'Lee'; say which by the first digits: id:00000000, id:11111111") : a;
        assertThatThrownBy(() -> giving.somebody("Lee", "")).hasMessageContaining("Choose them from a list").hasMessageNotContaining("00000000");
    }
}
