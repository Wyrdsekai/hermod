package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.wyrdsekai.hermod.HouseList;
import org.wyrdsekai.hermod.HouseRecord;
import org.wyrdsekai.hermod.RecordBody;
import org.wyrdsekai.hermod.SigningKey;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** One person for each name: at every place where somebody gets one, a name that is the same as somebody's is refused, and another asked for. */
@Timeout(60)
class NobodyIsGivenANameThatSomebodyHasTest {

    private static final String TAKEN = "there is a 'Kim' in the house already";

    @TempDir Path dir;
    private final Trial.Shifting clock = new Trial.Shifting();
    private Trial desk;

    @BeforeEach
    void aHouseWithKim() throws Exception {
        desk = new Trial(dir, clock);
        desk.makeHouse();
        desk.says("sam", "page", "at", "127.0.0.1:0", "pin", "2468");
        desk.says("kid", "hello", "name", "Kim", "pin", "1111");
        desk.change("sam", "2468", "let-in", "name", "Kim");
        clock.pass(Duration.ofMinutes(1)); // a door takes nothing in its first half minute
    }

    @AfterEach
    void stop() { if (desk != null) desk.close(); }

    @Test
    void who_says_hello_and_who_is_let_in() throws Exception {
        assertThatThrownBy(() -> desk.says("other", "hello", "name", "kim", "pin", "3333")).hasMessage(TAKEN + "; choose another name, such as 'kim B.'. Or if that is you: hermod hello --paper");
        assertThatThrownBy(() -> desk.says("other", "hello", "name", "Кіm", "pin", "3333")).hasMessageStartingWith("a name is of the letters of one alphabet");
        assertThatThrownBy(() -> desk.says("other", "hello", "name", "🙂", "pin", "3333")).hasMessageStartingWith("a name has letters and digits");
        // Two who asked at the same time, before either was let in.
        assertThatThrownBy(() -> desk.says("other", "hello", "name", "Kirn", "pin", "3333")).hasMessageStartingWith(TAKEN + ", and 'Kirn' looks the same; choose another name, such as 'Kirn B.'");
        desk.says("other", "hello", "name", "Robin", "pin", "3333");
        desk.says("third", "hello", "name", "RobIn", "pin", "4444");
        assertThatThrownBy(() -> desk.change("sam", "2468", "let-in", "name", "Robin")).as("both fit what was typed").hasMessageStartingWith("'Robin' fits 2: ").hasMessageContaining("who asked in the account 'other' on this machine").hasMessageContaining("who asked in the account 'third' on this machine");
        desk.change("sam", "2468", "let-in", "name", idIn(whyNot("let-in", "name", "Robin"), "Robin \\("));
        assertThatThrownBy(() -> desk.change("sam", "2468", "let-in", "name", "RobIn")).hasMessageStartingWith("there is a 'Robin' in the house already; choose another name");
    }

    @Test
    void a_name_that_nobody_can_read_for_certain_is_given_to_nobody() throws Exception {
        for (var good : List.of("Ana", "José", "Kim B.", "J. R. Lee", "O'Neil", "Jean-Luc", "Łukasz", "Robin 2", "library_2", "Νίκος", "Ольга", "김", "陳大文", "さくら", "キム子", "राम", "محمد", "משה", "Արամ",
            "Nərmin", "Məmməd", "Əli", "Kɔfi", "Ɛsi", "Kɔ\u0301fi", "Adébáyọ\u0300", "Ɓala", "ɗan", "อำนาจ", "คำ", "ຄຳ", "Սևակ", "ශ්\u200dරියානි", "علی\u200cرضا", "محم\u0651د", "Kaʻiulani", "ʻIolani", "น้ำ", "ນ້ຳ")) assertThat(Names.problem(good)).as(good).isEmpty();
        for (var no : List.of("", " ", " Ana", "Ana ", "Ana  B", "Ana..", "3fa92c01", "ABCDEF", "decade", "everyone", "id:3fa92c", "Ana/B", "A\nB", "\u202eanA", "An\u200ba", "Ana🙂", "𝗔𝗻𝗮", "Ａｎａ", "Pau\u2223", "Pau|", "Pau\u01c0", "Кіm", "Kim 김", "ꓗꓲꓟ", "Ꮶim", "\u1100\u1175\u11b7", "Jose\u0301", "D\u0133k", "Mi\u017fs", "n".repeat(65),
            "ª", "Joªo", "Mºc", "Peŀla", "ŉa", "ǆ", "ɪan", "Pɑul", "ʻ", "ʻʻA", "Каʻ", "K\u200dim", "K\u200cim", "\u200dක", "ක\u200d", "ක\u200d\u200dක", "ﷴ", "\uFEE1\uFEE2", "ｶﾅ", "Kim\u093e", "á\u0300\u0302\u0303", "Kim\u0336", "ค\u0E4D\u0E32", "ก\u0E31\u0E31น", "रा\u093eम", "ọ\u0300\u0300", "محم\u0651\u0651د")) assertThat(Names.problem(no)).as(no).isNotEmpty();
        assertThat(Names.typed(" Jose\u0301 ")).as("keyboards differ in that, and nobody sees it").isEqualTo("José");
        for (var way : List.of("ค\u0E4D\u0E32", "คำ")) assertThat(Names.typed(way)).isEqualTo("คำ");
        for (var way : List.of("น\u0E49\u0E4D\u0E32", "น\u0E4D\u0E49\u0E32", "น\u0E33\u0E49", "น้ำ")) assertThat(Names.typed(way)).as("wherever the tone was typed").isEqualTo("น\u0E49\u0E33");
        for (var way : List.of("ນ\u0EC9\u0ECD\u0EB2", "ນ\u0ECD\u0EC9\u0EB2", "ນ\u0EB3\u0EC9")) assertThat(Names.typed(way)).isEqualTo("ນ\u0EC9\u0EB3");
        assertThat(Names.isMeant("Jose\u0301", "ab", "José")).isTrue();
        assertThat(Names.plain("ශ්\u200dරියානි")).as("it is written otherwise without").isEqualTo("ශ්\u200dරියානි");
        assertThat(Names.plain("K\u200dim\u202e")).isEqualTo("Kim");
        assertThatThrownBy(() -> desk.says("other", "hello", "name", "3fa92c01", "pin", "3333")).hasMessage("'3fa92c01' could be read as the digits by which the house knows somebody");
        assertThatThrownBy(() -> desk.says("sam", "pair", "invite", "yes", "name", "3fa92c01")).hasMessageContaining("could be read as the digits");
        assertThatThrownBy(() -> desk.change("sam", "2468", "rename", "person", "Kim", "name", "3fa92c01")).hasMessageContaining("could be read as the digits");
    }

    @Test
    void who_comes_back_when_somebody_else_has_their_name() throws Exception {
        desk.change("sam", "2468", "put-out", "person", "Kim");
        desk.says("other", "hello", "name", "Kim", "pin", "3333");
        clock.pass(Duration.ofSeconds(1));
        // Both fit, and one of them has what was given to Kim: neither comes in for the other.
        var said = whyNot("let-in", "name", "Kim");
        assertThat(said).startsWith("'Kim' fits 2: ").contains("), who was in the house before").contains("), who asked in the account 'other' on this machine").contains("say it by the digits: hermod let-in id:");
        var other = idIn(said, "Kim \\((?=[^)]*\\), who asked)");
        assertThat(desk.change("sam", "2468", "let-in", "name", other).get(0)).startsWith("Kim will be in the house, until ").endsWith(": " + Hermod.digits(desk.says("other", "me").path("person").asText().substring(0, 16)));
        assertThatThrownBy(() -> desk.says("kid", "hello", "name", "Kim", "pin", "1111")).hasMessageStartingWith(TAKEN);
        assertThatThrownBy(() -> desk.change("sam", "2468", "let-in", "name", "Kim")).hasMessageStartingWith(TAKEN).hasMessageEndingWith("hermod hello <name>, and are let in by that");
        desk.says("kid", "hello", "name", "Kim B.", "pin", "1111");
        clock.pass(Duration.ofSeconds(1));
        desk.change("sam", "2468", "let-in", "name", "Kim B.");
        assertThat(desk.says("sam", "people").toString()).contains("\"Kim\"", "\"Kim B.\"").doesNotContain("twin");
    }

    @Test
    void whom_the_house_itself_put_out_it_lets_in_again_and_nobody_else() throws Exception {
        var kim = desk.says("kid", "me").path("person").asText();
        desk.change("sam", Trial.PASSPHRASE, "confirm", "person", "Kim");
        assertThatThrownBy(() -> desk.change("sam", "2468", "put-out", "person", "Kim")).hasMessage("that is not the passphrase");
        var list = desk.program.house().list();
        clock.pass(Duration.ofSeconds(1));
        assertThat(list.add(samSays(list.person(kim, clock.instant()).body().key(), "Robin"), clock.instant()).outcome()).as("a manager calls them otherwise, and later").isNotEqualTo(HouseList.Outcome.REFUSED);
        desk.change("sam", Trial.PASSPHRASE, "put-out", "person", "Kim");
        assertThat(whyNot("let-in", "name", "Robin")).as("they are who the house said they were").startsWith("nobody of the name 'Robin' has asked on this machine");
        assertThatThrownBy(() -> desk.change("sam", "2468", "let-in", "name", "Kim")).hasMessage("that is not the passphrase");
        clock.pass(Duration.ofSeconds(1));
        assertThat(desk.change("sam", Trial.PASSPHRASE, "let-in", "name", "id:" + kim.substring(0, 12)).toString()).contains("Kim will be in the house again").contains("The key of the one whom the list of the house calls Kim was made on this computer. Kim shows that it is theirs, by typing here which account is theirs, and their PIN for it. The house itself says that this is Kim").doesNotContain("Compare");
        assertThat(desk.program.house().list().confirmed(kim, clock.instant()).good()).isTrue();
    }

    @Test
    void who_comes_back_under_another_name_has_not_what_was_given_to_the_earlier_one() throws Exception {
        desk.change("sam", "2468", "allow", "who", "Kim", "what", "cards");
        desk.change("sam", "2468", "put-out", "person", "Kim");
        clock.pass(Duration.ofSeconds(1));
        desk.says("kid", "hello", "name", "Robin", "pin", "1111");
        assertThat(desk.change("sam", "2468", "let-in", "name", "Robin").toString()).contains("Robin will be in the house again").contains("Somebody who let them in before called them Kim").doesNotContain("card");
        // Nor under one that is Kim by one key alone: what waits for them is said only where it counts.
        desk.change("sam", "2468", "put-out", "person", "Robin");
        clock.pass(Duration.ofSeconds(1));
        desk.says("kid", "hello", "name", "KIM", "pin", "1111");
        assertThat(desk.change("sam", "2468", "let-in", "name", "KIM").toString()).contains("KIM will be in the house again").doesNotContain("any card");
        desk.change("sam", "2468", "put-out", "person", "KIM");
        clock.pass(Duration.ofSeconds(1));
        desk.says("kid", "hello", "name", "Robin", "pin", "1111");
        desk.change("sam", "2468", "let-in", "name", "Robin");
        assertThat(desk.can("kid")).singleElement().asString().contains("But it was given to 'Kim', and the house calls them Robin now");
        assertThat(desk.says("kid", "status").toString()).as("and it opens nothing").doesNotContain("Test Card");
    }

    @Test
    void who_is_invited_also_when_the_name_was_taken_since_the_picture_was_shown() throws Exception {
        assertThatThrownBy(() -> desk.says("sam", "pair", "invite", "yes", "name", "KIM")).hasMessageStartingWith(TAKEN);
        var shown = desk.says("sam", "pair", "invite", "yes", "name", "Robin");
        var phone = new PretendPhone(desk, clock);
        phone.scan(shown.path("url").asText().replaceFirst(".*#", "").replaceFirst("\\..*", ""), "Robin");
        desk.says("other", "hello", "name", "robin", "pin", "3333");
        desk.change("sam", "2468", "let-in", "name", "robin");
        assertThatThrownBy(() -> desk.says("sam", "paired", "pairing", shown.path("pairing").asText())).hasMessageStartingWith("there is a 'robin' in the house already");
    }

    @Test
    void a_program_and_whom_a_program_would_invite() throws Exception {
        assertThatThrownBy(() -> desk.change("sam", "2468", "program-add", "name", "KiM")).hasMessageStartingWith(TAKEN);
        assertThatThrownBy(() -> desk.change("sam", Trial.PASSPHRASE, "program-add", "name", "KIM", "house", "yes", "account", "klm")).hasMessageStartingWith("there is a 'KIM' in the house already");
        desk.change("sam", Trial.PASSPHRASE, "program-add", "name", "library", "house", "yes");
        assertThatThrownBy(() -> desk.says("other", "hello", "name", "Library", "pin", "3333")).as("a program has its name too").hasMessageStartingWith("there is a 'library' in the house already");
        assertThatThrownBy(() -> desk.says("library", "propose", "change", "invite", "name", "Kim")).hasMessageStartingWith(TAKEN);
        // The same program again is no second one.
        assertThat(desk.change("sam", Trial.PASSPHRASE, "program-add", "name", "library", "house", "yes").get(0)).startsWith("library is a program of the house on desk already");
    }

    /** A record of somebody by Sam's key, by other means than the command, which looks at the name. */
    private HouseRecord samSays(byte[] key, String name) throws Exception {
        var sam = desk.says("sam", "me").path("person").asText();
        var oneMoment1 = clock.instant(); // read once: when a record is signed and from when it counts are one moment
        return HouseRecord.sign(new RecordBody.Person(key, name), desk.program.house().list().houseId(), sam, KeyFile.load(desk.home.state().resolve("people").resolve("sam-key.json")), oneMoment1, oneMoment1, Duration.ofDays(30));
    }

    /** What is said against a change of Sam's. */
    private String whyNot(String change, String... args) {
        return org.assertj.core.api.Assertions.catchThrowable(() -> desk.change("sam", "2468", change, args)).getMessage();
    }

    /** The digits behind what is looked for, as they are typed. */
    private static String idIn(String said, String before) {
        var m = java.util.regex.Pattern.compile(before + "([0-9a-f ]{19})").matcher(said);
        assertThat(m.find()).as(said).isTrue();
        return Names.DIGITS + m.group(1).replace(" ", "");
    }

    @Test
    void of_two_who_were_here_before_nobody_comes_in_for_the_other() throws Exception {
        var kim = desk.says("kid", "me").path("person").asText();
        desk.change("sam", "2468", "allow", "who", "Kim", "what", "cards");
        desk.change("sam", "2468", "put-out", "person", "Kim");
        desk.says("other", "hello", "name", "Kim B.", "pin", "3333");
        desk.change("sam", "2468", "let-in", "name", "Kim B.");
        var other = desk.says("other", "me").path("person").asText();
        clock.pass(Duration.ofSeconds(1));
        desk.change("sam", "2468", "rename", "person", "Kim B.", "name", "Kim");
        desk.change("sam", "2468", "put-out", "person", "Kim");
        clock.pass(Duration.ofSeconds(1));
        assertThat(whyNot("let-in", "name", "Kim")).startsWith("'Kim' fits 2: ").contains(Hermod.digits(kim.substring(0, 16)), Hermod.digits(other.substring(0, 16)), "hermod let-in id:" + kim.substring(0, 12), "hermod let-in id:" + other.substring(0, 12));
        assertThat(desk.change("sam", "2468", "let-in", "name", "id:" + kim.substring(0, 12)).get(0)).startsWith("Kim will be in the house again, until ").endsWith(": " + Hermod.digits(kim.substring(0, 16)));
        assertThat(desk.program.house().list().called("Kim", clock.instant())).containsExactly(kim);
    }

    @Test
    void a_manager_hides_nobody_who_was_here_before_behind_a_name_of_their_own_making() throws Exception {
        var kim = desk.says("kid", "me").path("person").asText();
        desk.change("sam", Trial.PASSPHRASE, "group-add", "group", "admins", "person", "Kim"); // who can let people in, and helps Sly
        desk.says("other", "hello", "name", "Robin", "pin", "3333");
        desk.change("sam", "2468", "let-in", "name", "Robin");
        var robin = desk.says("other", "me").path("person").asText();
        var list = desk.program.house().list();
        clock.pass(Duration.ofSeconds(1));
        var sly = SigningKey.generate();
        var helper = KeyFile.load(desk.home.state().resolve("people").resolve("kid-key.json"));
        for (var r : List.of(new RecordBody.Person(list.person(robin, clock.instant()).body().key(), "Zed"), new RecordBody.Person(sly.publicKey(), "Robin"))) {
            var oneMoment2 = clock.instant(); // read once: when a record is signed and from when it counts are one moment
            assertThat(list.add(HouseRecord.sign(r, list.houseId(), kim, helper, oneMoment2, oneMoment2, Duration.ofDays(30)), clock.instant()).outcome()).isNotEqualTo(HouseList.Outcome.REFUSED);
        }
        clock.pass(Duration.ofSeconds(1));
        for (var r : list.records(clock.instant()).stream().filter(r -> r.type().equals(RecordBody.PERSON) && (r.id().equals(robin) || r.id().equals(sly.id()))).toList()) {
            var by = r.inNameOf().equals(kim) ? helper : KeyFile.load(desk.home.state().resolve("people").resolve("sam-key.json"));
            list.add(list.next(RecordBody.Revocation.of(r), r.inNameOf(), by, Duration.ofDays(30), clock.instant()), clock.instant());
        }
        assertThat(list.person(robin, clock.instant()).good() || list.person(sly.id(), clock.instant()).good()).isFalse();
        clock.pass(Duration.ofSeconds(1));
        assertThat(whyNot("let-in", "name", "Robin")).startsWith("'Robin' fits 2: ").contains(Hermod.digits(robin.substring(0, 16)) + "), who was in the house before and was called Zed too").contains(Hermod.digits(sly.id().substring(0, 16)));
        assertThat(desk.says("sam", "plan", "change", "let-in", "name", "Zed").path("says").toString()).as("they are found by each name, and it is said").contains("Zed will be in the house again", Hermod.digits(robin.substring(0, 16)), "Somebody who let them in before called them Robin");
        var said = desk.change("sam", "2468", "let-in", "name", "id:" + robin.substring(0, 12));
        assertThat(said.get(0)).as("by the digits: what Sam called them, and not what is newer").startsWith("Robin will be in the house again, until ");
        assertThat(said).contains("  Somebody who let them in before called them Zed", "  A name alone is the word of whoever let them in before, or of whoever asks. For them to show that it is theirs: the same with --confirm, at the computer with the key of the house");
    }

    @Test
    void a_list_that_somebody_made_long_is_shown_in_part() throws Exception {
        var list = desk.program.house().list();
        for (int i = 0; i < 12; i++) list.add(samSays(SigningKey.generate().publicKey(), "Ana"), clock.instant());
        clock.pass(Duration.ofDays(31));
        assertThat(whyNot("let-in", "name", "Ana")).startsWith("'Ana' fits 12: ").contains("; and 2 more. Be sure which").satisfies(l -> assertThat(l.split("hermod let-in id:", -1)).hasSize(11));
    }

    @Test
    void a_person_and_a_machine_do_not_share_a_name_and_what_is_put_out_is_said() throws Exception {
        assertThatThrownBy(() -> desk.says("other", "hello", "name", "Desk", "pin", "3333")).hasMessage("there is a 'desk' in the house already, a machine; choose another name, such as 'Desk B.'");
        assertThatThrownBy(() -> desk.change("sam", "2468", "rename", "person", "Kim", "name", "desk")).hasMessageContaining("in the house already, a machine");
        var tank = SigningKey.generate();
        var b64 = Base64.getEncoder();
        String[] in = {"key", b64.encodeToString(tank.publicKey()), "natsKey", "U" + "A".repeat(55)};
        assertThatThrownBy(() -> desk.change("sam", Trial.PASSPHRASE, "machine-in", "name", "kim", in[0], in[1], in[2], in[3])).hasMessage("there is a 'Kim' in the house already, and not a machine: a machine and a person do not share a name. Choose another for the machine");
        desk.change("sam", Trial.PASSPHRASE, "machine-in", "name", "laptop", in[0], in[1], in[2], in[3]);
        // Somebody who let them in by other means than the command.
        var sly = SigningKey.generate();
        assertThat(desk.program.house().list().add(samSays(sly.publicKey(), "laptop"), clock.instant()).outcome()).isNotEqualTo(HouseList.Outcome.REFUSED);
        assertThatThrownBy(() -> desk.change("sam", Trial.PASSPHRASE, "put-out", "person", "laptop", "lost", "yes")).hasMessage("'laptop' is a person and a machine. Say which by the digits: id:" + sly.id().substring(0, 12) + " is a person, id:" + tank.id().substring(0, 12) + " is a machine");
        assertThat(desk.change("sam", "2468", "put-out", "person", "id:" + sly.id().substring(0, 12)).get(0)).startsWith("laptop, a person, will be out of the house");
        assertThat(desk.change("sam", Trial.PASSPHRASE, "put-out", "person", "laptop").get(0)).startsWith("laptop, a machine, will be out of the house");
        // Both were here before; and while somebody has the name, the machine does not come back under it.
        clock.pass(Duration.ofSeconds(1));
        assertThat(whyNot("let-in", "name", "laptop")).startsWith("'laptop' fits 2: ").contains("a machine that was in the house before", "who was in the house before");
        desk.change("sam", "2468", "let-in", "name", "id:" + sly.id().substring(0, 12));
        assertThatThrownBy(() -> desk.change("sam", Trial.PASSPHRASE, "let-in", "name", "id:" + tank.id().substring(0, 12))).hasMessageStartingWith("there is a 'laptop' in the house already, and not a machine");
        desk.change("sam", "2468", "rename", "person", "laptop", "name", "Sly");
        assertThat(desk.change("sam", Trial.PASSPHRASE, "let-in", "name", "laptop").get(0)).startsWith("laptop will be a machine of the house again, until ");
        assertThat(desk.change("sam", Trial.PASSPHRASE, "put-out", "person", "Sly", "lost", "yes").get(0)).isEqualTo("the key of Sly, a person, will never count again, nor anything it signed");
        assertThat(desk.change("sam", Trial.PASSPHRASE, "put-out", "person", "id:" + tank.id().substring(0, 12), "lost", "yes").get(0)).startsWith("laptop, a machine, will never count again");
    }

    @Test
    void a_program_that_was_put_out_does_not_come_back_as_a_person() throws Exception {
        desk.change("sam", "2468", "program-add", "name", "library");
        assertThat(desk.change("sam", "2468", "put-out", "person", "library").get(0)).startsWith("library, a program, will be out of the house");
        clock.pass(Duration.ofSeconds(1));
        assertThat(whyNot("let-in", "name", "library")).startsWith("nobody of the name 'library' has asked on this machine");
    }

    @Test
    void whom_the_house_had_confirmed_for_a_time_is_told_of_when_they_come_back() throws Exception {
        var kim = desk.says("kid", "me").path("person").asText();
        var secret = LockedSecret.read(desk.home.state().resolve("owner-secret.json"), Trial.PASSPHRASE.toCharArray());
        var list = desk.program.house().list();
        desk.change("sam", "2468", "put-out", "person", "Kim");
        clock.pass(Duration.ofSeconds(1));
        list.add(list.next(new RecordBody.Person(list.records(clock.instant()).stream().filter(r -> r.id().equals(kim)).map(r -> ((RecordBody.Person) RecordBody.read(r.type(), r.body()).orElseThrow()).key()).findFirst().orElseThrow(), "Kim"), secret.houseKey(), Duration.ofDays(30), clock.instant()), clock.instant());
        assertThat(list.confirmed(kim, clock.instant()).good()).isTrue();
        clock.pass(Duration.ofDays(31));
        assertThat(desk.change("sam", "2468", "let-in", "name", "Kim").toString()).contains("The house had confirmed them until ").contains("To be given a camera or a microphone they must be confirmed anew: hermod confirm id:" + kim.substring(0, 12));
    }

    @Test
    void whoever_makes_a_house_has_a_name() throws Exception {
        try (var other = new Trial(java.nio.file.Files.createDirectory(dir.resolve("other")), clock)) {
            assertThatThrownBy(() -> other.says("sam", "house-create", "house", "home", "name", "...", "machine", "tank", "zone", "UTC", "passphrase", Trial.PASSPHRASE, "pin", "2468")).hasMessageStartingWith("a name begins with a letter or a digit");
            assertThatThrownBy(() -> other.says("sam", "house-create", "house", "home", "name", "Tank", "machine", "tank", "zone", "UTC", "passphrase", Trial.PASSPHRASE, "pin", "2468")).hasMessageStartingWith("you and this machine cannot have the same name");
            assertThat(other.program.hasHouse()).isFalse();
        }
    }
}
