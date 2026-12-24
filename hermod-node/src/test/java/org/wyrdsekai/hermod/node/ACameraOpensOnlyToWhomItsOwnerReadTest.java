package org.wyrdsekai.hermod.node;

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

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Kim gives their camera to somebody by a name that they read. The machine that lends opens it only to somebody whom the
 * house's own key has let in under that name, and who has it alone among those. Sam may let people in, runs a machine with
 * the page, and helps Sly: with all that they can sign and show, Sly never sees through it.
 */
@Timeout(60)
class ACameraOpensOnlyToWhomItsOwnerReadTest {

    private static final Duration DAY = Duration.ofDays(1);

    @TempDir Path dir;
    private SenseDesk d;

    @BeforeEach
    void aCameraOfKims() throws Exception { d = new SenseDesk(dir); }

    @AfterEach
    void stop() { if (d != null) d.close(); }

    /** What Kim's key signs of the camera: to an id, under the name that stood beside it. */
    private void kimSignsFor(String person, String read) throws Exception {
        assertThat(d.signs("kid", d.kim, Grant.of(d.kim, new Who.Person(person, read), new Target.Data(d.eye().data()), d.clock.instant(), Grant.READ), Duration.ofDays(100))).as("it is Kim's word for a real member, and the house keeps it").isEmpty();
    }

    private boolean mayUse(String person) { return Senses.mayUse(d.list(), d.eye(), person, d.clock.instant()); }

    /** Of those whom Sam let in so. */
    private final java.util.Map<String, SigningKey> keys = new java.util.HashMap<>();

    /** Sam lets one more in, by other means than the command, which looks at the name. */
    private SigningKey samLetsIn(String name) throws Exception {
        var key = SigningKey.generate();
        keys.put(key.id(), key);
        samSaysOf(key.publicKey(), name, d.clock.instant());
        return key;
    }

    /** A record of somebody by Sam's own key, with whatever moment written into it. */
    private void samSaysOf(byte[] key, String name, java.time.Instant at) throws Exception {
        var r = HouseRecord.sign(new RecordBody.Person(key, name), d.list().houseId(), d.sam, d.key("sam"), at, at, Duration.ofDays(300));
        assertThat(d.takes(r)).as("a record is taken in whatever its name").isEmpty();
    }

    private byte[] keyOf(String person) { return d.list().person(person, d.clock.instant()).body().key(); }

    private List<String> confirm(String person, String... more) throws Exception {
        var a = new java.util.ArrayList<>(List.of("person", person));
        a.addAll(List.of(more));
        var key = keys.get(person.replace("id:", ""));
        return key == null ? d.desk.change("sam", Trial.PASSPHRASE, "confirm", a.toArray(String[]::new)) : d.desk.confirmedBy(key, Trial.PASSPHRASE, "confirm", a.toArray(String[]::new));
    }

    // ── the three grave ones ──

    @Test
    void digits_are_nobodys_name_when_a_camera_is_set_up_and_when_it_is_given() throws Exception {
        var first = d.lee.substring(0, 8);
        var more = d.lee.substring(0, 12);
        var sly = samLetsIn(first).id();
        var second = samLetsIn(more).id();
        // Root says whose it is as the command hands it on, with the digits as digits: it is Lee's.
        d.share("porch", "camera", SenseDesk.OTHER_CAMERA, "id:" + d.lee);
        assertThat(d.desk.program.devices().settings().stream().filter(x -> x.name().equals("porch")).findFirst().orElseThrow().owner()).isEqualTo(d.lee);
        // Written as a name they are a name, and whoever has it is confirmed by nobody.
        assertThatThrownBy(() -> d.share("shed", "microphone", SenseDesk.MICROPHONE.replace("1.2", "1.4"), first)).hasMessageContaining("the house itself has not confirmed " + first);
        // The same of a grant, by the digits that the house prints to be copied.
        d.desk.change("kid", "1111", "allow", "who", "id:" + more, "what", "desk/eye", "for", "3d");
        assertThat(d.gets("lee", "eye", "3333")).isTrue();
        assertThat(mayUse(sly)).isFalse();
        assertThat(mayUse(second)).isFalse();
        assertThatThrownBy(() -> d.desk.change("kid", "1111", "allow", "who", more, "what", "desk/eye", "for", "3d")).hasMessageContaining("the house itself has not confirmed");
        assertThatThrownBy(() -> d.desk.change("kid", "1111", "allow", "who", d.sam.substring(0, 12), "what", "desk/eye", "for", "3d")).hasMessage("there is no person '" + d.sam.substring(0, 12) + "' in the house; the digits of somebody are written id:" + d.sam.substring(0, 12));
        // Nor does somebody take them by a name that is written like digits.
        samLetsIn("id:" + d.lee.substring(0, 16));
        assertThat(d.desk.change("sam", "2468", "allow", "who", "id:" + d.lee.substring(0, 16), "what", "cards").get(0)).startsWith("Lee may use any card");
    }

    @Test
    void what_a_manager_calls_somebody_wakes_no_grant_and_takes_none_from_anybody() throws Exception {
        d.clock.pass(Duration.ofHours(1));
        d.pass(Duration.ofSeconds(80)); // it is heard again after so long
        var sly = samLetsIn("Sly");
        kimSignsFor(sly.id(), "Lee"); // their phone was shown "Lee" beside Sly's id
        kimSignsFor(d.lee, "Lee");
        assertThat(d.gets("lee", "eye", "3333")).isTrue();
        assertThat(mayUse(sly.id())).isFalse();
        // Now Sam calls Lee otherwise, with an earlier date, and Sly "Lee".
        samSaysOf(keyOf(d.lee), "Robin", d.clock.instant().minus(Duration.ofMinutes(50)));
        samSaysOf(sly.publicKey(), "Lee", d.clock.instant());
        assertThat(d.list().person(sly.id(), d.clock.instant()).body().name()).as("for everything else that is what Sly is called").isEqualTo("Lee");
        assertThat(mayUse(sly.id())).as("the grant that slept").isFalse();
        assertThat(d.gets("lee", "eye", "3333")).as("and it is Lee's as before").isTrue();
        assertThatThrownBy(() -> d.desk.change("kid", "1111", "allow", "who", "id:" + sly.id(), "what", "desk/eye", "once", "yes")).hasMessageContaining("the house itself has not confirmed Lee");
        // Lee goes, and the name is free; and later the house's own word of Lee is over.
        d.desk.change("sam", Trial.PASSPHRASE, "put-out", "person", "id:" + d.lee);
        assertThat(mayUse(sly.id())).isFalse();
        // Were whoever has the passphrase taken in as well, it would be by the house's own word, and nobody else's.
        assertThat(confirm("id:" + sly.id()).get(0)).startsWith("Somebody, by way of the computer desk, answered the code on this screen, with the key of the one whom the list of the house calls Lee.");
        assertThat(mayUse(sly.id())).isTrue();
    }

    @Test
    void a_name_that_only_looks_like_another_gives_nothing_and_the_house_does_not_confirm_it() throws Exception {
        d.desk.change("kid", "1111", "allow", "who", "Lee", "what", "desk/eye", "for", "3d");
        for (var name : List.of("\u202eeeL", "Lее", "lee", "𝐋𝐞𝐞", "ꓡee", "L\u200bee", "Lee" + " ".repeat(80) + "x")) {
            var sly = samLetsIn(name).id();
            kimSignsFor(sly, name); // the line was true, and Kim read "Lee"
            assertThat(mayUse(sly)).as(name).isFalse();
            assertThat(d.gets("lee", "eye", "3333")).as("and it takes nothing from Lee").isTrue();
            assertThatThrownBy(() -> confirm("id:" + sly)).as(name).hasMessageMatching("(?s).*(does not confirm somebody as|has confirmed a 'Lee' already).*");
            // By another name it does.
            assertThat(confirm("id:" + sly, "name", "Sly " + sly.replaceAll("[a-f]", "").substring(0, 5)).get(0)).contains("The house will say from now on that this is Sly ");
            assertThat(mayUse(sly)).as("and what Kim signed was for another").isFalse();
        }
    }

    // ── whom the house has confirmed ──

    @Test
    void whom_only_a_manager_let_in_is_given_none_until_the_house_has_confirmed_them_and_the_owner_is_told_how() throws Exception {
        d.desk.says("robin", "hello", "name", "Robin", "pin", "4444");
        d.desk.change("sam", "2468", "let-in", "name", "Robin");
        var robin = d.list().called("Robin", d.clock.instant()).get(0);
        assertThatThrownBy(() -> d.desk.change("kid", "1111", "allow", "who", "Robin", "what", "desk/eye", "for", "3d"))
            .hasMessage("the house itself has not confirmed Robin, and a camera or a microphone is given to nobody else. At the computer with the key of the house: hermod confirm id:" + robin.substring(0, 12) + ". Then give it again");
        assertThatThrownBy(() -> d.share("porch", "camera", SenseDesk.OTHER_CAMERA, "Robin")).as("nor is one set up as theirs").hasMessageStartingWith("the house itself has not confirmed Robin");
        assertThat(d.gets("robin", "eye", "4444")).as("they hear the one sentence").isFalse();
        var asks = d.desk.says("kid", "asks").path("asks").get(0);
        assertThat(asks.path("confirmed").asBoolean()).isFalse();
        assertThat(asks.path("says").asText()).contains("But the house itself has not confirmed Robin").contains("hermod confirm id:" + robin.substring(0, 12));
        kimSignsFor(robin, "Robin");
        assertThat(d.gets("robin", "eye", "4444")).isFalse();
        assertThat(d.desk.can("kid", "person", "Robin")).singleElement().asString().contains("But it opens nothing yet: the house itself has not confirmed Robin");

        assertThatThrownBy(() -> d.desk.change("sam", "2468", "confirm", "person", "Robin")).as("not by a PIN").hasMessage("that is not the passphrase");
        var said = confirm("Robin");
        assertThat(said).hasSize(1).first().asString().contains("The house will say from now on that this is Robin, until ");
        assertThat(said.toString()).doesNotContain("Somebody else in the house");
        assertThat(d.gets("robin", "eye", "4444")).isTrue();
        assertThatThrownBy(() -> confirm("Robin")).hasMessageStartingWith("the house has confirmed Robin already, until ");
        d.share("porch", "camera", SenseDesk.OTHER_CAMERA, "Robin");
    }

    @Test
    void the_house_confirms_one_person_for_each_name_and_no_program_of_an_account() throws Exception {
        var other = samLetsIn("Lee").id();
        assertThatThrownBy(() -> confirm("id:" + other)).hasMessage("the house has confirmed a 'Lee' already (" + Hermod.digits(d.lee.substring(0, 16)) + "), and has one of each name. If this is somebody else, say another name for them: hermod confirm id:" + other.substring(0, 12) + " --as <name>");
        confirm("id:" + other, "name", "Lee B.");
        assertThat(d.list().confirmedAs("Lee", d.clock.instant())).containsExactly(d.lee);
        // Were there two all the same, neither is let see, and both keep everything else.
        d.desk.change("kid", "1111", "allow", "who", "Lee", "what", "desk/eye", "for", "3d");
        d.desk.change("sam", "2468", "allow", "who", "Lee", "what", "cards");
        var secret = LockedSecret.read(d.desk.home.state().resolve("owner-secret.json"), Trial.PASSPHRASE.toCharArray());
        assertThat(d.takes(d.list().next(new RecordBody.Person(keyOf(other), "Lee"), secret.houseKey(), DAY, d.clock.instant()))).isEmpty();
        assertThat(d.gets("lee", "eye", "3333")).isFalse();
        assertThatThrownBy(() -> d.desk.change("kid", "1111", "allow", "who", "id:" + d.lee, "what", "desk/eye", "once", "yes")).hasMessageStartingWith("the house has confirmed two under the name 'Lee'");
        assertThat(d.desk.can("lee")).anyMatch(l -> l.startsWith("Lee may use any card of the house"));
        // A program is one also where a manager signed a record of it that says nothing of its machine.
        var helper = d.account;
        assertThatThrownBy(() -> d.desk.says("sam", "confirm", "person", "id:" + helper)).hasMessageContaining("is a program in somebody's account");
        d.desk.change("sam", Trial.PASSPHRASE, "group-add", "group", "admins", "person", "Kim");
        d.clock.pass(Duration.ofSeconds(1));
        assertThat(d.signs("kid", d.kim, new RecordBody.Person(keyOf(helper), "helper"), DAY)).isEmpty();
        assertThat(d.list().person(helper, d.clock.instant()).body().livesOn()).as("the one that binds it to no machine speaks for it").isEmpty();
        assertThatThrownBy(() -> d.desk.says("sam", "confirm", "person", "id:" + helper)).hasMessageContaining("is a program in somebody's account");
        assertThatThrownBy(() -> d.desk.change("kid", "1111", "allow", "who", "id:" + helper, "what", "desk/eye", "once", "yes")).isInstanceOf(IllegalArgumentException.class);
        // Whoever is made an admin is confirmed by the same yes, and so with the same look at them.
        d.desk.says("robin", "hello", "name", "Robin", "pin", "4444");
        d.desk.change("sam", "2468", "let-in", "name", "Robin");
        assertThat(d.desk.change("sam", Trial.PASSPHRASE, "group-add", "group", "admins", "person", "Robin").toString()).contains("The key of the one whom the list of the house calls Robin was made on this computer. Robin shows that it is theirs, by typing here which account is theirs, and their PIN for it. The house will say from now on that this is Robin, until ");
    }

    @Test
    void the_page_says_beside_its_digits_that_nobody_is_confirmed_by_them() throws Exception {
        try (var in = Operations.class.getResourceAsStream("page.js")) {
            var page = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            assertThat(page).contains("These digits tell two people apart.").contains("that takes the app: this page cannot do it, and a page that offers to read a picture for the app is not the app").contains("Coming back there with the words from this page is not enough")
                .contains("That picture is for the Hermod app. No page needs it, and one that asks for it is not the app").doesNotContain("compares these digits").doesNotContain("read them with hermod people");
        }
    }

    @Test
    void no_plan_lets_the_house_say_who_somebody_is_whose_key_nobody_has_looked_at() throws Exception {
        var robin = SigningKey.generate();
        var body = new RecordBody.Person(robin.publicKey(), "Robin");
        assertThatThrownBy(() -> d.desk.ask.kept("sam", d.desk.ask.me("sam"), List.of("Robin"), List.of(new Operations.Step(body, Operations.By.HOUSE)), () -> { }, () -> null))
            .isInstanceOf(IllegalStateException.class).hasMessage("the house would confirm somebody whose key nobody has looked at");
        assertThat(d.desk.ask.kept("sam", d.desk.ask.me("sam"), List.of("Robin"), List.of(new Operations.Step(body, Operations.By.HOUSE, DAY, null, Operations.Look.SCAN)), () -> { }, () -> null).path("needs").asText()).isEqualTo("passphrase");
    }

    /** The sentences of a paper in which digits are to be compared. */
    private static List<String> tellsToCompareDigits(String paper) {
        return java.util.Arrays.stream(paper.replaceAll("\\s+", " ").split("(?<=[.;:|]) ")).filter(l -> l.toLowerCase(java.util.Locale.ROOT).matches(".*\\bcompar.*") && l.toLowerCase(java.util.Locale.ROOT).contains("digits") && !l.contains("Nobody")).toList();
    }

    /** What four readings found holes in. */
    @Test
    void nobody_is_told_to_compare_digits_anywhere() throws Exception {
        assertThat(Hermod.HELP).contains("hermod code ").doesNotContain("by-digits").doesNotContain("sixteen digits").doesNotContain("digits were compared");
        for (var file : List.of("Operations.java", "Senses.java", "Install.java", "Hermod.java", "Words.java")) {
            assertThat(java.nio.file.Files.readString(Path.of("src/main/java/org/wyrdsekai/hermod/node").resolve(file))).as(file).doesNotContain("by-digits").doesNotContain("Compare these").doesNotContain("ompare their digits").doesNotContain("Look at the digits");
        }
        // The papers that people read, which lie in the same place in the public tree. That nobody compares anything they may say.
        for (var paper : List.of("README.md", "INSTALL.md", "USAGE.md", "SECURITY.md", "CHANGELOG.md")) {
            var text = java.nio.file.Files.readString(Path.of("..").resolve(paper));
            assertThat(text).as(paper).doesNotContain("by-digits");
            assertThat(tellsToCompareDigits(text)).as(paper).isEmpty();
        }
        assertThat(tellsToCompareDigits("Before you type it, compare the\ndigits it shows with the ones that Kim reads to you.")).as("as it stood there").hasSize(1);
        assertThat(tellsToCompareDigits("confirms a person when whoever has the passphrase has compared those digits and signs")).hasSize(1);
        assertThat(java.nio.file.Files.readString(Path.of("../PROTOCOL.md"))).doesNotContain("by-digits").doesNotContain("compare the first 16 digits");
        assertThatThrownBy(() -> Hermod.read(List.of("confirm", "Kim", "--by-digits"), new java.util.ArrayList<>(), new java.util.HashMap<>())).isInstanceOf(Hermod.Usage.class);
        assertThat(d.desk.says("sam", "confirm", "person", "id:" + samLetsIn("Robin").id(), "by-digits", "yes").has("pairing")).as("nor does the service know it").isTrue();
    }

    @Test
    void a_computer_with_a_further_key_shows_nothing_to_be_confirmed_by() throws Exception {
        // Sam's own first key is on paper; what this computer has was made one of Sam's.
        assertThat(d.desk.says("sam", "people").path("further").asBoolean()).isTrue();
        assertThat(Hermod.people(d.desk.says("sam", "people"))).contains("The key on this computer is a further one of yours. Confirmed by the house, as sam, on ").doesNotContain("You are ");
        assertThat(d.desk.says("kid", "people").path("further").asBoolean(true)).isFalse();
        d.desk.says("robin", "hello", "name", "Robin", "pin", "4444");
        d.desk.change("sam", "2468", "let-in", "name", "Robin");
        assertThat(Hermod.people(d.desk.says("robin", "people"))).contains("You are ").contains("by the key on this computer. The house has not confirmed you.").contains("hermod confirm <person>");
    }

    @Test
    void a_renewal_shows_whom_the_house_goes_on_confirming_and_makes_nobody_new() throws Exception {
        d.clock.pass(Duration.ofDays(350));
        var said = d.desk.change("sam", Trial.PASSPHRASE, "renew");
        var from = said.indexOf("the house itself goes on saying who these are, for a year more, by the same names and digits as before:");
        assertThat(from).isPositive();
        assertThat(said.subList(from + 1, said.size())).contains("  Lee: " + Hermod.digits(d.lee.substring(0, 16)), "  Kim: " + Hermod.digits(d.kim.substring(0, 16)), "  sam: " + Hermod.digits(d.sam.substring(0, 16)));
        assertThat(d.list().confirmed(d.lee, d.clock.instant()).good()).isTrue();
        // A program of the house is named by the house itself, and there is nothing to compare.
        assertThat(d.desk.change("sam", Trial.PASSPHRASE, "program-add", "name", "books", "house", "yes", "account", "books").toString()).doesNotContain("Compare");
    }

    @Test
    void of_two_plans_to_confirm_one_name_neither_ends_in_a_camera() throws Exception {
        var one = samLetsIn("Robin").id();
        var two = samLetsIn("Robin").id();
        kimSignsFor(one, "Robin");
        kimSignsFor(two, "Robin");
        var plans = new java.util.ArrayList<String>();
        for (var id : List.of(one, two)) {
            var shown = d.desk.says("sam", "confirm", "person", "id:" + id);
            var code = Pairings.fromTyped(shown.path("typed").asText());
            d.desk.program.pairings.answer(Pairings.idToType(code), Pairings.toBeConfirmed(code, d.list().houseId(), keys.get(id), Pairings.HERE));
            plans.add(d.desk.says("sam", "confirmed", "pairing", shown.path("pairing").asText()).path("plan").asText());
        }
        d.desk.says("sam", "sign", "plan", plans.get(0), "passphrase", Trial.PASSPHRASE);
        assertThat(mayUse(one)).isTrue();
        d.desk.says("sam", "sign", "plan", plans.get(1), "passphrase", Trial.PASSPHRASE);
        assertThat(d.list().confirmedAs("Robin", d.clock.instant())).hasSize(2);
        assertThat(mayUse(one)).isFalse();
        assertThat(mayUse(two)).isFalse();
    }

    // ── to be called otherwise ──

    @Test
    void whoever_is_confirmed_under_another_name_is_given_nothing_anew() throws Exception {
        var sly = samLetsIn("Robin").id();
        d.desk.change("sam", "2468", "allow", "who", "Robin", "what", "cards");
        d.desk.change("sam", "2468", "group-add", "group", "household", "person", "Robin");
        var said = confirm("id:" + sly, "name", "Sly");
        var from = said.indexOf("this was given to them under the name that they had. It counts no more, and nothing of it is given anew by this: whoever gave it does that, if they meant this person:");
        assertThat(from).isPositive();
        assertThat(said.subList(from + 1, said.size())).hasSize(2).allMatch(l -> l.endsWith("sam gave it")).anyMatch(l -> l.contains("may use any card")).anyMatch(l -> l.contains("is in household"));
        assertThat(said.toString()).doesNotContain("given to them anew");
        assertThat(d.list().isMember(sly, new org.wyrdsekai.hermod.GroupName(d.list().houseId(), "household"), d.clock.instant())).isFalse();
        assertThat(d.desk.says("sam", "can", "person", "Sly").toString()).contains("But it was given to 'Robin'");
    }

    @Test
    void somebody_is_called_otherwise_without_being_put_out_and_what_they_had_is_given_anew_or_named() throws Exception {
        d.desk.change("sam", "2468", "allow", "who", "Lee", "what", "cards", "for", "30d", "tokens", "500");
        d.desk.change("sam", "2468", "group-add", "group", "household", "person", "Lee");
        d.desk.change("kid", "1111", "allow", "who", "Lee", "what", "desk/eye", "for", "3d");
        d.desk.change("kid", "1111", "allow", "who", "Lee", "what", "folder:0123456789abcdef");
        d.share("porch", "camera", SenseDesk.OTHER_CAMERA, "sam");
        d.desk.change("sam", "2468", "allow", "who", "Lee", "what", "desk/porch", "for", "3d"); // by the one who will call Lee otherwise
        d.use("lee", "eye", "3333");
        d.look();
        assertThat(d.desk.program.devices().lent()).isNotEmpty();
        assertThatThrownBy(() -> d.desk.change("sam", "2468", "rename", "person", "Lee", "name", "Robin")).as("whom the house confirmed only its passphrase calls otherwise").hasMessage("that is not the passphrase");
        assertThatThrownBy(() -> d.desk.change("sam", Trial.PASSPHRASE, "rename", "person", "Lee", "name", "kim")).hasMessageStartingWith("there is a 'Kim' in the house already");
        var said = d.desk.change("sam", Trial.PASSPHRASE, "rename", "person", "Lee", "name", "Robin");
        assertThat(said).containsSubsequence("given to them anew under that name:", "this says the name that they had, and counts no more until whoever gave it gives it anew:");
        assertThat(said.subList(said.indexOf("given to them anew under that name:"), said.size()).toString()).contains("may use any card", "is in household").contains("Kim gave it");
        assertThat(said.subList(said.indexOf("this says the name that they had, and counts no more until whoever gave it gives it anew:"), said.size()).toString()).as("a camera is never one of many lines").contains("camera porch of desk").contains("sam gave it");
        assertThat(d.gets("lee", "porch", "3333")).isFalse();
        d.pass(Duration.ofSeconds(40));
        assertThat(d.desk.program.devices().lent()).as("a loan of the camera ends within a look").isEmpty();
        var can = d.desk.can("lee");
        assertThat(can).filteredOn(l -> l.contains("any card")).singleElement().asString().startsWith("Robin may use any card of the house").doesNotContain("But");
        assertThat(d.desk.says("sam", "people").toString()).contains("\"Robin\"");
        assertThat(d.list().isMember(d.lee, new org.wyrdsekai.hermod.GroupName(d.list().houseId(), "household"), d.clock.instant())).isTrue();
        assertThat(d.gets("lee", "eye", "3333")).isFalse();
        // Its owner reads why, may take it back, and may give it anew.
        var line = d.desk.says("kid", "can", "person", "Robin").path("lines");
        assertThat(line.toString()).contains("But it was given to 'Lee', and the house calls them Robin now: it counts no more. If you mean them, give it anew");
        for (var l : line) if (l.path("text").asText().contains("camera")) d.desk.change("kid", "1111", "stop", "id", l.path("id").asText());
        d.desk.change("kid", "1111", "allow", "who", "Robin", "what", "desk/eye", "for", "3d");
        assertThat(d.gets("lee", "eye", "3333")).isTrue();
        // Back again, nothing counts twice, and what was taken back stays so.
        d.desk.change("sam", Trial.PASSPHRASE, "rename", "person", "Robin", "name", "Lee");
        assertThat(d.desk.can("lee")).filteredOn(l -> l.contains("any card") && !l.contains("But")).hasSize(1);
        assertThat(d.gets("lee", "eye", "3333")).isFalse();
    }

    @Test
    void whom_the_house_has_not_confirmed_whoever_let_them_in_calls_otherwise_and_nobody_else() throws Exception {
        d.desk.says("robin", "hello", "name", "Robin", "pin", "4444");
        d.desk.change("sam", "2468", "let-in", "name", "Robin");
        d.desk.change("sam", "2468", "allow", "who", "Robin", "what", "cards");
        assertThatThrownBy(() -> d.desk.change("kid", "1111", "rename", "person", "Robin", "name", "Ana")).hasMessageStartingWith("sam let Robin in, and says what they are called. Whoever has the passphrase of the house can say it for all: hermod confirm id:");
        var said = d.desk.change("sam", "2468", "rename", "person", "Robin", "name", "Ana");
        assertThat(said.get(0)).startsWith("Is this the same person whom you meant by 'Robin' until now?").contains("do not sign this").contains("ask whoever has");
        assertThat(said.get(1)).startsWith("Robin will be called Ana in the house, until ");
        assertThat(d.desk.can("robin")).singleElement().asString().startsWith("Ana may use any card of the house").doesNotContain("But");
        assertThatThrownBy(() -> d.desk.change("sam", "2468", "rename", "person", "library", "name", "books")).hasMessageStartingWith("a program is known by its name");
    }

    // ── what is said, and to whom ──

    @Test
    void whoever_gives_something_to_one_person_says_the_name_that_the_house_calls_them() throws Exception {
        d.desk.change("sam", "2468", "allow", "who", "Lee", "what", "cards", "for", "3d");
        d.desk.change("sam", "2468", "allow", "who", "Lee", "what", "list");
        d.desk.change("kid", "1111", "allow", "who", "Lee", "what", "folder:0123456789abcdef");
        d.desk.change("kid", "1111", "allow", "who", "library", "what", "notices", "times", "5");
        d.desk.change("kid", "1111", "allow", "who", "id:" + d.lee.substring(0, 16), "named", "LEE", "what", "desk/eye", "once", "yes");
        d.desk.change("sam", "2468", "group-add", "group", "friends", "person", "lee");
        var given = d.list().records(d.clock.instant()).stream().map(r -> RecordBody.read(r.type(), r.body()).orElse(null)).toList();
        assertThat(given.stream().filter(b -> b instanceof Grant g && g.who() instanceof Who.Person p && p.id().equals(d.lee)).map(b -> ((Grant) b).called())).as("the name in the list, however they wrote it").hasSize(4).containsOnly("Lee");
        assertThat(given.stream().filter(b -> b instanceof RecordBody.Membership m && m.personId().equals(d.lee)).map(b -> ((RecordBody.Membership) b).called())).containsExactly("Lee");
        assertThatThrownBy(() -> d.desk.change("kid", "1111", "allow", "who", "id:" + d.sam.substring(0, 16), "named", "Lee", "what", "desk/eye", "once", "yes")).hasMessage("whom you read as 'Lee' is called 'sam' in the house's list. Look again whom you mean");
        // What came back from a screen is the name in the list by both of its keys; and typed in capitals it is the list's that is signed.
        var lan = samLetsIn("Lan").id();
        assertThatThrownBy(() -> d.desk.change("sam", "2468", "allow", "who", "id:" + lan, "named", "lan", "what", "cards")).hasMessage("whom you read as 'lan' is called 'Lan' in the house's list. Look again whom you mean");
        assertThatThrownBy(() -> d.desk.change("sam", "2468", "group-add", "group", "friends", "person", "id:" + lan, "named", "Ian")).hasMessageStartingWith("whom you read as 'Ian' is called 'Lan'");
        d.desk.change("sam", "2468", "allow", "who", "lan", "what", "cards");
        assertThat(d.desk.can("sam", "person", "Lan")).singleElement().asString().startsWith("Lan may use any card").doesNotContain("But");
        // Only a small letter for a capital, and it is another name by its look: what was given goes along with the renaming.
        d.desk.change("sam", "2468", "rename", "person", "id:" + lan, "name", "lan");
        assertThat(d.desk.can("sam", "person", "lan")).singleElement().asString().startsWith("lan may use any card").doesNotContain("But");
        // Whoever has no name is given nothing by it, and it is said.
        var nobody = samLetsIn("🙂").id();
        assertThatThrownBy(() -> d.desk.change("sam", "2468", "allow", "who", "id:" + nobody, "what", "cards")).hasMessageContaining("is no name with a letter or a digit in it");
    }

    @Test
    void only_the_owner_reads_why_a_camera_is_not_opened() throws Exception {
        var robin = samLetsIn("Robin").id();
        kimSignsFor(robin, "Robin");
        assertThat(d.desk.can("kid", "person", "Robin")).singleElement().asString().contains("camera eye").contains("has not confirmed Robin");
        for (var somebody : List.of("lee", "sam")) {
            assertThat(d.desk.can(somebody, "person", "Robin")).as(somebody).singleElement().asString().contains("may read something of Kim's own").doesNotContain("But").doesNotContain("confirm");
        }
    }

    @Test
    void the_house_shows_digits_and_names_without_what_turns_or_hides_them() throws Exception {
        assertThat(Hermod.digits("1f3a99c2aa00bb11")).isEqualTo("1f3a 99c2 aa00 bb11");
        var said = Hermod.people(d.desk.says("kid", "people"));
        assertThat(said).contains("Lee").contains(Hermod.digits(d.lee.substring(0, 16))).contains("You are " + Hermod.digits(d.kim.substring(0, 16)) + ", by the key on this computer.").contains("; a program").doesNotContain("not confirmed").doesNotContain("the same name");
        var sly = samLetsIn("\u202eeeL\u200b").id();
        samLetsIn("LEE");
        said = Hermod.people(d.desk.says("sam", "people"));
        assertThat(said).doesNotContain("\u202e").doesNotContain("\u200b").contains("; not confirmed by the house").contains("These have the same name as somebody else, or one that looks the same: ").contains("hermod confirm <person>");
        assertThat(d.desk.says("sam", "can", "person", "id:" + sly).toString()).doesNotContain("\u202e");
        // Somebody who asks is shown by digits that name nobody else.
        assertThatThrownBy(() -> d.use("lee", "eye", "3333")).hasMessage(Senses.NOT_YOURS);
        var asks = d.desk.says("kid", "asks").path("asks").get(0);
        assertThat(asks.path("typed").asText()).isEqualTo("id:" + d.lee.substring(0, 12));
        assertThat(asks.path("args").path("who").asText()).isEqualTo("person:id:" + d.lee);
        assertThat(asks.path("args").path("named").asText()).as("and what is signed says whom its owner read").isEqualTo("Lee");
        assertThat(asks.path("confirmed").asBoolean()).isTrue();
    }
}
