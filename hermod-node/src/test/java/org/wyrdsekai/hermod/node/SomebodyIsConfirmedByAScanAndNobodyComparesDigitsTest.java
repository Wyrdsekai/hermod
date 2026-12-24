package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.wyrdsekai.hermod.HouseList;
import org.wyrdsekai.hermod.HouseRecord;
import org.wyrdsekai.hermod.RecordBody;
import org.wyrdsekai.hermod.SigningKey;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * PROTOCOL.md §8, "Confirming somebody": the house says who somebody is once the computer has found out by itself that the key
 * is theirs. What a phone answers comes through the machine with the page, and nothing of that machine is believed.
 */
@Timeout(90)
class SomebodyIsConfirmedByAScanAndNobodyComparesDigitsTest {

    private static final String HOUSE = "0123456789abcdef".repeat(4);
    private static final String TYPES = "the one whom the house confirms types here which account is theirs, and their PIN for it";
    private static final String NOT_THEIRS = "that account and that PIN do not fit the key of the one whom the list of the house calls so. Nothing is signed";
    @TempDir Path dir;
    private final Trial.Shifting clock = new Trial.Shifting();
    private Trial desk;

    @BeforeEach
    void aHouseWithAPage() throws Exception {
        desk = new Trial(dir, clock);
        desk.makeHouse();
        desk.says("sam", "page", "at", "127.0.0.1:0", "pin", "2468");
        clock.pass(Duration.ofMinutes(1)); // a door takes nothing in its first half minute
    }

    @AfterEach
    void stop() { if (desk != null) desk.close(); }

    // ── the pictures and the phones ──

    private static String code(JsonNode shown) { return shown.path("url").asText().replaceFirst(".*#", "").replaceFirst("\\..*", ""); }

    private HouseList list() { return desk.program.house().list(); }

    private boolean isConfirmed(String id) { return list().confirmed(id, clock.instant()).good(); }

    private JsonNode look(String what, JsonNode shown) throws Exception { return desk.says("sam", what, "pairing", shown.path("pairing").asText()); }

    private static List<String> said(JsonNode plan) {
        var all = new ArrayList<String>();
        plan.path("says").forEach(l -> all.add(l.asText()));
        return all;
    }

    private String signed(JsonNode plan, String with, String typed) throws Exception { return desk.says("sam", "sign", "plan", plan.path("plan").asText(), with, typed).path("text").asText(); }

    /** Whoever is at the keyboard types which account is theirs, and their PIN for it. */
    private String signedAs(JsonNode plan, String account, String pin, String passphrase) throws Exception { return desk.says("sam", "sign", "plan", plan.path("plan").asText(), "account", account, "their-pin", pin, "passphrase", passphrase).path("text").asText(); }

    /** Somebody who joined with a phone, by an invitation that Sam's PIN signs. */
    private PretendPhone joined(String name) throws Exception {
        var phone = new PretendPhone(desk, clock);
        joins(phone, name);
        return phone;
    }

    private void joins(PretendPhone phone, String name) throws Exception {
        var shown = desk.says("sam", "pair", "invite", "yes", "name", name);
        phone.scan(code(shown), name);
        signed(look("paired", shown), "pin", "2468");
    }

    /** What the computer says after a scan: nobody ends a key because a phone is silent. */
    private static String lastLine(String name, PretendPhone phone) {
        return "NAME's own phone or computer says 'confirmed by the house' when it has seen it. Until it has, look whether it is online, and give NAME no camera or microphone.\nOnly if it says that the house has confirmed another as NAME, and NAME has no other phone or computer that this could be, take that one back: hermod put-out id:".replace("NAME", name) + phone.key.id().substring(0, 12);
    }

    private JsonNode shownFor(String person, String... more) throws Exception {
        var a = new ArrayList<>(List.of("person", person));
        a.addAll(List.of(more));
        return desk.says("sam", "confirm", a.toArray(String[]::new));
    }

    private static byte[] seal(String code, byte[] said) throws Exception {
        var m = Mac.getInstance("HmacSHA256");
        m.init(new SecretKeySpec(code.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return m.doFinal(said);
    }

    /** What an app sends, each part of its own. */
    private static void answers(PretendPhone by, String id, byte[] key, byte[] seal, byte[] proof) throws Exception { answers(by, id, key, seal, proof, "here"); }

    private static void answers(PretendPhone by, String id, byte[] key, byte[] seal, byte[] proof, String made) throws Exception {
        var b64 = Base64.getEncoder();
        by.post("/pair", PretendPhone.object().put("made", made).put("id", id).put("key", b64.encodeToString(key)).put("name", "").put("seal", b64.encodeToString(seal)).put("proof", b64.encodeToString(proof)));
    }

    /** As PROTOCOL.md says it, and as an app does it. */
    private void answers(PretendPhone phone, JsonNode shown) throws Exception { answersWith(phone, phone.key, shown); }

    private void answersWith(PretendPhone by, SigningKey key, JsonNode shown) throws Exception { answersWith(by, key, shown, "here"); }

    private void answersWith(PretendPhone by, SigningKey key, JsonNode shown, String made) throws Exception {
        var id = Pairings.idToConfirm(code(shown));
        var said = Pairings.toConfirm(list().houseId(), key.id(), id, made);
        answers(by, id, key.publicKey(), seal(code(shown), said), key.sign(said), made);
    }

    private void confirmsNobody(JsonNode shown, String why, String... ids) {
        assertThatThrownBy(() -> look("confirmed", shown)).hasMessageStartingWith(why);
        assertThatThrownBy(() -> look("confirmed", shown)).as("and the code is over").hasMessage("that picture is good no more; show a new one");
        for (var id : ids) assertThat(isConfirmed(id)).isFalse();
    }

    // ── who joins ──

    @Test
    void whoever_joins_by_an_invitation_of_the_house_is_confirmed_from_the_beginning_and_by_one_of_a_manager_is_not() throws Exception {
        assertThat(isConfirmed(joined("Lee").key.id())).isFalse();
        var shown = desk.says("sam", "pair", "invite", "yes", "confirm", "yes", "name", "Kim", "groups", "admins");
        assertThat(shown.path("url").asText()).as("no browser opens it").matches("hermod:invite:127\\.0\\.0\\.1:\\d+/" + list().houseId() + "#[A-Za-z0-9_-]{22}\\.[A-Za-z0-9_-]{43}");
        assertThat(shown.path("text").asText()).isEqualTo("Kim scans this in the Hermod app, within ten minutes. A page in a browser that offers to read it is not the app, whatever it looks like.");
        var phone = new PretendPhone(desk, clock);
        phone.scan(code(shown), "Kim");
        var plan = look("paired", shown);
        assertThat(plan.path("needs").asText()).as("once, and at the end: the key of the house is open for that moment").isEqualTo("passphrase");
        assertThat(said(plan).get(0)).startsWith("A phone answered the code on this screen, with a key that it made. The house will say from now on that this is Kim, until ");
        assertThat(said(plan).toString()).doesNotContain("igits");
        assertThat(isConfirmed(phone.key.id())).isFalse();
        assertThat(signed(plan, "passphrase", Trial.PASSPHRASE)).isEqualTo(lastLine("Kim", phone));
        assertThat(isConfirmed(phone.key.id())).isTrue();
        assertThat(phone.says("me").path("confirmed").asBoolean()).isTrue();
        assertThat(phone.says("me").path("groups").toString()).contains("admins");
    }

    @Test
    void an_invitation_of_the_house_takes_no_phone_that_did_not_see_it_and_is_shown_only_where_its_key_is() throws Exception {
        var shown = desk.says("sam", "pair", "invite", "yes", "confirm", "yes", "name", "Kim");
        var phone = new PretendPhone(desk, clock);
        phone.person = phone.key.id();
        phone.answer(Pairings.idOf(code(shown)), Pairings.newCode(), "Kim");
        assertThatThrownBy(() -> look("paired", shown)).hasMessageStartingWith("what came back was not made by the phone that saw this QR code");
        var late = desk.says("sam", "pair", "invite", "yes", "confirm", "yes", "name", "Kim");
        new PretendPhone(desk, clock).scan(code(late), "Kim");
        clock.pass(Duration.ofMinutes(10));
        assertThatThrownBy(() -> look("paired", late)).hasMessageStartingWith("that QR code is good no more");
        assertThatThrownBy(() -> desk.says("sam", "pair", "confirm", "yes")).hasMessageStartingWith("a further phone is signed for by its person");
        Files.move(desk.home.state().resolve("owner-secret.json"), dir.resolve("elsewhere"));
        assertThatThrownBy(() -> desk.says("sam", "pair", "invite", "yes", "confirm", "yes", "name", "Kim")).hasMessageStartingWith("that takes the key of the house");
        assertThatThrownBy(() -> shownFor("sam")).hasMessageStartingWith("that takes the key of the house");
    }

    @Test
    void whoever_says_hello_at_the_computer_with_the_key_is_confirmed_when_the_house_lets_them_in() throws Exception {
        desk.says("kid", "hello", "name", "Kim", "pin", "1111");
        assertThatThrownBy(() -> desk.change("sam", "2468", "let-in", "name", "Kim", "confirm", "yes")).as("not by a PIN").hasMessage("that is not the passphrase");
        var said = desk.change("sam", Trial.PASSPHRASE, "let-in", "name", "Kim", "confirm", "yes");
        assertThat(said).contains("  The key of the one whom the list of the house calls Kim was made on this computer. Kim shows that it is theirs, by typing here which account is theirs, and their PIN for it. The house itself says that this is Kim").noneMatch(l -> l.contains("igits"));
        assertThat(isConfirmed(desk.says("kid", "me").path("person").asText())).isTrue();
        // With the PIN they are in, and no more; and later no picture is needed either.
        desk.says("other", "hello", "name", "Lee", "pin", "3333");
        assertThat(desk.change("sam", "2468", "let-in", "name", "Lee")).anyMatch(l -> l.contains("the same with --confirm does that at once"));
        var lee = desk.says("other", "me").path("person").asText();
        assertThat(isConfirmed(lee)).isFalse();
        var plan = shownFor("Lee");
        assertThat(plan.has("pairing")).isFalse();
        assertThat(said(plan)).singleElement().asString().startsWith("The key of the one whom the list of the house calls Lee was made on this computer. Lee shows that it is theirs, by typing here which account is theirs, and their PIN for it. The house will say from now on that this is Lee, until ");
        assertThat(plan.path("theirs").asText()).isEqualTo("Lee");
        assertThatThrownBy(() -> signed(plan, "passphrase", Trial.PASSPHRASE)).as("not without it").hasMessage(TYPES);
        assertThat(signedAs(plan, "other", "3333", Trial.PASSPHRASE)).isEqualTo("done");
        assertThat(isConfirmed(lee)).isTrue();
    }

    /** Sly has an account on the computer with the key of the house, and somebody who lets people in has the list call Sly "Kim". */
    @Test
    void where_a_key_was_made_does_not_say_whose_it_is_and_the_pin_of_somebody_else_does_not_open_it() throws Exception {
        desk.says("sly", "hello", "name", "Sly", "pin", "6666");
        desk.change("sam", "2468", "let-in", "name", "Sly");
        desk.says("kid", "hello", "name", "Kim M.", "pin", "1111"); // the real Kim
        desk.change("sam", "2468", "let-in", "name", "Kim M.");
        clock.pass(Duration.ofSeconds(1));
        desk.change("sam", "2468", "rename", "person", "Sly", "name", "Kim");
        var sly = desk.says("sly", "me").path("person").asText();
        for (var typed : List.of("Kim", "id:" + sly.substring(0, 12))) {
            var plan = shownFor(typed);
            assertThat(plan.toString()).as("in which account it is, is not said").doesNotContain("sly");
            assertThatThrownBy(() -> signedAs(plan, "kid", "1111", Trial.PASSPHRASE)).as("Kim types what Kim has").hasMessage(NOT_THEIRS);
            assertThatThrownBy(() -> signed(plan, "passphrase", Trial.PASSPHRASE)).hasMessage(TYPES);
        }
        // Sly has seen Kim's PIN, and sets the same.
        desk.says("sly", "pin", "old", "6666", "pin", "1111");
        var same = shownFor("Kim");
        assertThatThrownBy(() -> signedAs(same, "kid", "1111", Trial.PASSPHRASE)).hasMessage(NOT_THEIRS);
        // To manage what is the house's, and to be let in by the house, are the same.
        var admin = desk.says("sam", "plan", "change", "group-add", "group", "admins", "person", "Kim");
        assertThat(admin.toString()).doesNotContain("sly");
        assertThatThrownBy(() -> signed(admin, "passphrase", Trial.PASSPHRASE)).hasMessage(TYPES);
        desk.change("sam", "2468", "put-out", "person", "Kim");
        clock.pass(Duration.ofSeconds(1));
        desk.says("sly", "hello", "name", "Kim", "pin", "1111");
        var letIn = desk.says("sam", "plan", "change", "let-in", "name", "Kim", "confirm", "yes");
        assertThat(letIn.toString()).as("nor beside it, in which account they asked").doesNotContain("sly");
        assertThatThrownBy(() -> signedAs(letIn, "kid", "1111", Trial.PASSPHRASE)).hasMessage(NOT_THEIRS);
        assertThat(isConfirmed(sly)).isFalse();
    }

    @Test
    void the_pin_is_for_the_key_that_was_read_and_not_for_another_that_the_account_got_since() throws Exception {
        desk.says("kid", "hello", "name", "Kim", "pin", "1111");
        var plan = desk.says("sam", "plan", "change", "let-in", "name", "Kim", "confirm", "yes");
        desk.says("kid", "hello", "name", "Kim", "pin", "1111"); // once more, with a new key
        assertThatThrownBy(() -> signedAs(plan, "kid", "1111", Trial.PASSPHRASE)).hasMessage("the key is another by now; say it again");
    }

    @Test
    void nobody_without_the_passphrase_tries_somebodys_pin_and_nobody_is_kept_from_signing_by_such_tries() throws Exception {
        desk.says("kid", "hello", "name", "Kim", "pin", "1111");
        desk.change("sam", "2468", "let-in", "name", "Kim");
        desk.says("sly", "hello", "name", "Sly", "pin", "6666");
        desk.change("sam", "2468", "let-in", "name", "Sly");
        // Sly begins it, and hears the same whether the PIN was right or not.
        var slys = desk.says("sly", "confirm", "person", "Kim");
        for (var pin : List.of("0000", "1111")) assertThatThrownBy(() -> desk.says("sly", "sign", "plan", slys.path("plan").asText(), "account", "kid", "their-pin", pin, "passphrase", "not the passphrase")).hasMessage("that is not the passphrase");
        var plan = shownFor("Kim");
        for (int i = 0; i < 5; i++) assertThatThrownBy(() -> signedAs(plan, "kid", "0000", Trial.PASSPHRASE)).hasMessage(NOT_THEIRS);
        assertThatThrownBy(() -> signedAs(plan, "kid", "1111", Trial.PASSPHRASE)).as("also here five are enough").hasMessageStartingWith("too many wrong ones");
        assertThat(isConfirmed(desk.says("kid", "me").path("person").asText())).isFalse();
        desk.says("kid", "pin", "old", "1111", "pin", "2222"); // Kim's own tries are Kim's
    }

    @Test
    void nobody_is_let_in_among_those_who_manage_before_the_house_has_said_who_they_are() throws Exception {
        desk.says("kid", "hello", "name", "Kim", "pin", "1111");
        assertThatThrownBy(() -> desk.change("sam", Trial.PASSPHRASE, "let-in", "name", "Kim", "groups", "household,admins")).hasMessage("whoever is in admins manages what is the house's, so the house itself has to say who they are, and that takes the passphrase: the same with --confirm, or without admins");
        assertThatThrownBy(() -> desk.says("sam", "pair", "invite", "yes", "name", "Lee", "groups", "admins")).hasMessageContaining("the same with --confirm");
        desk.change("sam", Trial.PASSPHRASE, "let-in", "name", "Kim", "groups", "household,admins", "confirm", "yes");
        assertThat(desk.says("sam", "people").path("people").toString()).contains("[\"admins\",\"household\"]");
        assertThat(isConfirmed(desk.says("kid", "me").path("person").asText())).isTrue();
    }

    @Test
    void a_key_that_came_here_from_24_words_was_not_made_here() throws Exception {
        var secret = OwnerSecret.random(); // on a page in a browser, say, which could have kept it
        var phone = new PretendPhone(desk, clock);
        phone.key = secret.personKey();
        joins(phone, "Kim");
        desk.says("kid", "hello", "words", String.join(" ", secret.asWords()), "pin", "1111");
        assertThat(desk.says("kid", "me").path("person").asText()).as("the key is on this computer").isEqualTo(phone.key.id());
        assertThat(shownFor("Kim").has("pairing")).as("and shows itself as any other").isTrue();
        assertThatThrownBy(() -> desk.change("sam", Trial.PASSPHRASE, "confirm", "person", "Kim")).hasMessageStartingWith("the key of Kim was not made on this computer");
        assertThatThrownBy(() -> desk.change("sam", Trial.PASSPHRASE, "group-add", "group", "admins", "person", "Kim")).hasMessageContaining("the house has not confirmed Kim yet. First: hermod confirm id:");
        desk.change("sam", "2468", "put-out", "person", "Kim");
        clock.pass(Duration.ofSeconds(1));
        assertThatThrownBy(() -> desk.change("sam", Trial.PASSPHRASE, "let-in", "name", "Kim", "confirm", "yes")).hasMessageStartingWith("The key of Kim was not made on this computer, so they show that it is theirs by a code");
    }

    // ── who is in the house already ──

    @Test
    void one_scan_by_their_own_phone_confirms_somebody_and_two_lines_are_read() throws Exception {
        var kim = joined("Kim");
        var shown = shownFor("Kim");
        assertThat(shown.path("url").asText()).matches("hermod:confirm:127\\.0\\.0\\.1:\\d+/" + list().houseId() + "#[A-Za-z0-9_-]{22}\\.[A-Za-z0-9_-]{43}");
        assertThat(shown.path("text").asText()).startsWith("Kim scans this in the Hermod app, on the phone with which they joined, within ten minutes. A page in a browser that offers to read it is not the app, whatever it looks like.\n\nOr, if Kim joined at a computer: ").contains("Kim types hermod code");
        assertThat(look("confirmed", shown).path("answered").asBoolean(true)).isFalse();
        var asks = kim.post("/pairing", PretendPhone.object().put("id", Pairings.idToConfirm(code(shown))));
        assertThat(asks.path("kind").asText()).isEqualTo("confirm");
        assertThat(asks.path("name").asText()).isEqualTo("Kim");
        // Neither code is good for the other: they are asked for by different names.
        assertThatThrownBy(() -> kim.post("/pairing", PretendPhone.object().put("id", Pairings.idOf(code(shown))))).hasMessageStartingWith("this QR code is good no more");
        var further = desk.says("sam", "pair");
        assertThatThrownBy(() -> answers(kim, further)).hasMessageStartingWith("this QR code is good no more");
        answers(kim, shown);
        var plan = look("confirmed", shown);
        assertThat(plan.path("needs").asText()).isEqualTo("passphrase");
        assertThat(said(plan)).singleElement().asString().startsWith("A phone or a computer answered the code on this screen, with the key of the one whom the list of the house calls Kim. The house will say from now on that this is Kim, until ");
        assertThatThrownBy(() -> signed(plan, "passphrase", "2468")).hasMessage("that is not the passphrase");
        assertThat(isConfirmed(kim.key.id())).isFalse();
        assertThat(signed(plan, "passphrase", Trial.PASSPHRASE)).isEqualTo(lastLine("Kim", kim));
        assertThat(isConfirmed(kim.key.id())).isTrue();
        assertThatThrownBy(() -> shownFor("Kim")).hasMessageStartingWith("the house has confirmed Kim already");
        desk.change("sam", Trial.PASSPHRASE, "put-out", "person", "id:" + kim.key.id().substring(0, 12), "lost", "yes");
        assertThat(isConfirmed(kim.key.id())).as("and it does").isFalse();
    }

    /** Kim was called otherwise in the list, and Sly let in as "Kim"; or a lying page made Kim's phone a further one of Sly. */
    @Test
    void another_key_than_the_first_of_whom_the_list_calls_so_signs_nothing_and_it_is_said_whose_it_is() throws Exception {
        var sly = joined("Kim");
        var kim = joined("Kim M.");
        var shown = shownFor("Kim");
        answers(kim, shown);
        confirmsNobody(shown, "the key that answered belongs to 'Kim M.', by the list of the house, and nothing is signed. If that is the one you mean, the list calls them otherwise than you do: hermod confirm id:" + kim.key.id().substring(0, 12) + " --as <name>", sly.key.id(), kim.key.id());
        // A further phone of Sly's. The app would not answer; were it to, it says so here.
        var further = SigningKey.generate();
        assertThat(list().add(list().next(RecordBody.OwnKey.of(further, sly.key.id(), "Kim's iPhone"), sly.key.id(), sly.key, Duration.ofDays(9), clock.instant()), clock.instant()).outcome()).isNotEqualTo(HouseList.Outcome.REFUSED);
        var second = shownFor("Kim");
        answersWith(kim, further, second);
        confirmsNobody(second, "the key that answered is a further one of Kim, and nothing is signed", sly.key.id(), kim.key.id());
        var third = shownFor("Kim");
        answersWith(kim, SigningKey.generate(), third);
        confirmsNobody(third, "the key that answered belongs to nobody in the house", sly.key.id());
    }

    @Test
    void whoever_was_called_otherwise_while_the_picture_was_shown_is_not_confirmed_under_the_old_name() throws Exception {
        var kim = joined("Kim");
        var shown = shownFor("Kim");
        desk.change("sam", "2468", "rename", "person", "Kim", "name", "Zed");
        answers(kim, shown);
        confirmsNobody(shown, "the key that answered belongs to 'Zed'", kim.key.id());
    }

    /** Most of what the house says tells people to type digits; then only the name beside the picture says who is meant. */
    @Test
    void whom_the_list_begins_to_call_otherwise_while_the_picture_is_shown_is_not_confirmed_also_when_digits_were_typed() throws Exception {
        var sly = joined("Sly");
        var shown = shownFor("id:" + sly.key.id().substring(0, 12));
        assertThat(shown.path("text").asText()).startsWith("Sly scans this");
        desk.change("sam", "2468", "rename", "person", "Sly", "name", "Kim");
        answers(sly, shown);
        confirmsNobody(shown, "while the picture was shown the list of the house began to call the one whose key answered 'Kim', and no more 'Sly'. Nothing is signed.", sly.key.id());
        // And somebody who was no Kim when the picture was shown.
        desk.change("sam", "2468", "rename", "person", "Kim", "name", "Sly");
        var kim = joined("Kim");
        var second = shownFor("Kim");
        desk.change("sam", "2468", "rename", "person", "Kim", "name", "Kim M.");
        desk.change("sam", "2468", "rename", "person", "Sly", "name", "Kim");
        answers(sly, second);
        confirmsNobody(second, "while the picture was shown the list of the house began to call the one whose key answered 'Kim'. Nothing is signed.", sly.key.id(), kim.key.id());
    }

    @Test
    void a_picture_for_somebody_who_is_away_says_that_whoever_sees_it_first_is_taken_for_them() throws Exception {
        var kim = joined("Kim");
        assertThat(kim.key).isNotNull();
        var why = " Whoever sees it first is taken for Kim: show it to them in a call, and send it to nobody.";
        assertThat(shownFor("Kim", "outside", "yes").path("text").asText()).contains(why);
        assertThat(desk.says("sam", "pair", "invite", "yes", "confirm", "yes", "outside", "yes", "name", "Lee").path("text").asText()).endsWith(why.replace("Kim", "Lee"));
    }

    @Test
    void of_two_with_one_name_the_phone_says_which() throws Exception {
        var kim = joined("Kim");
        var other = SigningKey.generate();
        var sam = desk.says("sam", "me").path("person").asText();
        var oneMoment = clock.instant(); // read once: when a record is signed and from when it counts are one moment
        list().add(HouseRecord.sign(new RecordBody.Person(other.publicKey(), "Kim"), list().houseId(), sam, KeyFile.load(desk.home.state().resolve("people").resolve("sam-key.json")), oneMoment, oneMoment, Duration.ofDays(30)), clock.instant());
        var shown = shownFor("Kim");
        answers(kim, shown);
        var plan = look("confirmed", shown);
        assertThat(said(plan)).contains("  Somebody else in the house is called Kim too, and is not confirmed by this");
        signed(plan, "passphrase", Trial.PASSPHRASE);
        assertThat(isConfirmed(kim.key.id())).isTrue();
        assertThat(isConfirmed(other.id())).isFalse();
    }

    // ── how a phone came by its key ──

    @Test
    void a_phone_that_came_back_by_words_is_not_confirmed_and_it_is_said_why_and_what_to_do() throws Exception {
        var kim = joined("Kim");
        desk.change("sam", "2468", "allow", "who", "Kim", "what", "cards");
        for (var body : List.of(RecordBody.OwnKey.of(SigningKey.generate(), kim.key.id(), "tablet"), RecordBody.Grant.of(kim.key.id(), new org.wyrdsekai.hermod.Who.Everyone(), new org.wyrdsekai.hermod.Target.Data("photos"), clock.instant(), RecordBody.Grant.READ))) {
            assertThat(list().add(list().next(body, kim.key.id(), kim.key, Duration.ofDays(9), clock.instant()), clock.instant()).reason()).isEmpty();
        }
        var shown = shownFor("Kim");
        answersWith(kim, kim.key, shown, "words");
        assertThatThrownBy(() -> look("confirmed", shown)).hasMessageStartingWith("Kim's key came back from its 24 words, and the house cannot know where those were made: a page in a browser could have kept them. So nothing is signed. Kim can have a new key by a new invitation: hermod put-out id:"
                + kim.key.id().substring(0, 12) + ", then hermod invite <name> --confirm. This ends with the old key:")
            .as("what it costs").hasMessageContaining("  Kim may use any card").hasMessageContaining("  'tablet', a further phone or computer of theirs").hasMessageContaining(". Kim gave it").hasMessageEndingWith("they are locked with the old key. Fetch them back first");
        assertThat(isConfirmed(kim.key.id())).isFalse();
        // And that is a way.
        desk.change("sam", "2468", "put-out", "person", "id:" + kim.key.id().substring(0, 12));
        clock.pass(Duration.ofSeconds(1));
        var invitation = desk.says("sam", "pair", "invite", "yes", "confirm", "yes", "name", "Kim");
        var anew = new PretendPhone(desk, clock);
        anew.scan(code(invitation), "Kim");
        signed(look("paired", invitation), "passphrase", Trial.PASSPHRASE);
        assertThat(isConfirmed(anew.key.id())).isTrue();
        assertThat(isConfirmed(kim.key.id())).isFalse();
    }

    @Test
    void whom_the_house_has_confirmed_stays_so_when_they_come_back_by_words() throws Exception {
        var kim = joined("Kim");
        var shown = shownFor("Kim"); // twice, and the second is answered after they were confirmed, and came back
        var second = shownFor("Kim");
        answers(kim, shown);
        signed(look("confirmed", shown), "passphrase", Trial.PASSPHRASE);
        answersWith(kim, kim.key, second, "words");
        assertThatThrownBy(() -> look("confirmed", second)).hasMessageStartingWith("the house has confirmed Kim already, until ");
        assertThat(isConfirmed(kim.key.id())).isTrue();
    }

    @Test
    void a_key_that_the_house_had_confirmed_under_that_name_it_knows_again_also_when_it_came_back_by_words() throws Exception {
        var kim = joined("Kim");
        var secret = LockedSecret.read(desk.home.state().resolve("owner-secret.json"), Trial.PASSPHRASE.toCharArray());
        list().add(list().next(new RecordBody.Person(kim.key.publicKey(), "Kim"), secret.houseKey(), Duration.ofSeconds(60), clock.instant()), clock.instant());
        assertThat(isConfirmed(kim.key.id())).isTrue();
        clock.pass(Duration.ofMinutes(10));
        for (int i = 0; i < 300 && desk.program.house().service().table().snapshot(clock.instant()).stream().noneMatch(l -> l.offer().what().equals(PageWork.WHAT)); i++) Thread.sleep(100); // until the page is heard of again
        assertThat(isConfirmed(kim.key.id())).as("it ran out").isFalse();
        var other = shownFor("Kim", "name", "Robin");
        answersWith(kim, kim.key, other, "words");
        confirmsNobody(other, "Kim's key came back from its 24 words", kim.key.id()); // under another name it knows nobody
        var shown = shownFor("Kim");
        answersWith(kim, kim.key, shown, "words");
        signed(look("confirmed", shown), "passphrase", Trial.PASSPHRASE);
        assertThat(isConfirmed(kim.key.id())).isTrue();
    }

    @Test
    void an_answer_that_does_not_say_how_the_phone_came_by_its_key_is_not_understood() throws Exception {
        var kim = joined("Kim");
        var shown = shownFor("Kim");
        for (var none : List.of("", "HERE", "here ", "paper")) {
            assertThatThrownBy(() -> answersWith(kim, kim.key, shown, none)).as(none).hasMessage("it is not understood how this phone came by its key");
            // The page is believed in nothing: a machine that lets it through is refused where the picture is.
            var code = code(shown);
            var said = Pairings.toConfirm(list().houseId(), kim.key.id(), Pairings.idToConfirm(code), none);
            assertThat(Pairings.isConfirmed(code, Pairings.idToConfirm(code), list().houseId(), new Pairings.Answer(kim.key.publicKey(), "", seal(code, said), kim.key.sign(said), none))).as(none).isFalse();
        }
        answers(kim, shown);
        assertThat(look("confirmed", shown).path("needs").asText()).as("and with the word it is").isEqualTo("passphrase");
    }

    // ── the machine between them ──

    @Test
    void whatever_part_of_an_answer_was_changed_on_its_way_nothing_is_signed() throws Exception {
        var kim = joined("Kim");
        var sly = joined("Sly");
        var house = list().houseId();
        var other = SigningKey.generate().id();
        for (var changed : List.of("another key", "another seal", "a proof by another key", "another house", "another person", "a pairing's id", "a pairing's answer", "the seal of an earlier code", "the id of the typed way", "the word", "the word under the signature", "the word under the seal", "nothing sealed")) {
            var shown = shownFor("Kim");
            var code = code(shown);
            var id = Pairings.idToConfirm(code);
            var said = Pairings.toConfirm(house, kim.key.id(), id, "here");
            switch (changed) {
                case "another key" -> answers(kim, id, sly.key.publicKey(), seal(code, said), kim.key.sign(said)); // Sly's key behind Kim's seal
                case "another seal" -> answers(kim, id, kim.key.publicKey(), seal(Pairings.newCode(), said), kim.key.sign(said)); // by whoever has not seen the picture
                case "a proof by another key" -> answers(kim, id, kim.key.publicKey(), seal(code, said), sly.key.sign(said)); // by whoever saw it, and has not the key
                case "another house" -> { var s = Pairings.toConfirm(other, kim.key.id(), id, "here"); answers(kim, id, kim.key.publicKey(), seal(code, s), kim.key.sign(s)); }
                case "another person" -> { var s = Pairings.toConfirm(house, sly.key.id(), id, "here"); answers(kim, id, kim.key.publicKey(), seal(code, s), kim.key.sign(s)); }
                case "a pairing's id" -> { var s = Pairings.toConfirm(house, kim.key.id(), Pairings.idOf(code), "here"); answers(kim, id, kim.key.publicKey(), seal(code, s), kim.key.sign(s)); }
                case "a pairing's answer" -> answers(kim, id, kim.key.publicKey(), seal(code, said), RecordBody.OwnKey.of(kim.key, kim.key.id(), "x").proof()); // which went through that machine when Kim joined
                case "the seal of an earlier code" -> { var s = Pairings.toConfirm(house, kim.key.id(), Pairings.idToConfirm(Pairings.newCode()), "here"); answers(kim, id, kim.key.publicKey(), seal(code, s), kim.key.sign(s)); }
                case "the id of the typed way" -> { var s = Pairings.toConfirm(house, kim.key.id(), Pairings.idToType(code), "here"); answers(kim, id, kim.key.publicKey(), seal(code, s), kim.key.sign(s)); }
                case "the word" -> { var s = Pairings.toConfirm(house, kim.key.id(), id, "words"); answers(kim, id, kim.key.publicKey(), seal(code, s), kim.key.sign(s), "here"); }
                case "the word under the signature" -> answers(kim, id, kim.key.publicKey(), seal(code, said), kim.key.sign(Pairings.toConfirm(house, kim.key.id(), id, "words")), "here"); // by whoever saw the code
                case "the word under the seal" -> answers(kim, id, kim.key.publicKey(), seal(code, Pairings.toConfirm(house, kim.key.id(), id, "words")), kim.key.sign(said), "here");
                default -> answers(kim, id, kim.key.publicKey(), new byte[32], kim.key.sign(said));
            }
            var note = look("confirmed", shown);
            assertThat(note.path("answered").asBoolean(true)).as(changed).isFalse();
            assertThat(note.path("note").asText()).startsWith("By way of the computer desk came something that is no answer to this code. It is left out, and the code stays open for the right one.");
            assertThat(look("confirmed", shown).has("note")).as("it is said once").isFalse();
            assertThat(isConfirmed(kim.key.id()) || isConfirmed(sly.key.id())).isFalse();
            answers(kim, shown);
            assertThat(look("confirmed", shown).path("needs").asText()).as(changed + ", and the right one after it").isEqualTo("passphrase");
        }
    }

    /** Every machine of the house knows under what the typed code is waited for, and the page asks nobody who they are. */
    @Test
    void the_page_takes_no_answer_to_the_code_that_is_typed_and_none_of_another_length() throws Exception {
        var kim = joined("Kim");
        var shown = shownFor("Kim");
        var typed = Pairings.idToType(code(shown));
        assertThat(typed).isNotEqualTo(Pairings.idToConfirm(code(shown)));
        assertThat(desk.program.pairings.slot(typed)).as("it is waited for here").isNotNull();
        assertThatThrownBy(() -> kim.post("/pairing", PretendPhone.object().put("id", typed))).hasMessageStartingWith("this QR code is good no more");
        assertThatThrownBy(() -> answers(kim, typed, kim.key.publicKey(), new byte[32], new byte[64])).hasMessageStartingWith("this QR code is good no more");
        assertThat(desk.program.pairings.slot(typed).answers()).isEmpty();
        var id = Pairings.idToConfirm(code(shown));
        for (var no : List.of(List.of(31, 64), List.of(33, 64), List.of(0, 64), List.of(32, 63), List.of(32, 100_000))) assertThatThrownBy(() -> answers(kim, id, kim.key.publicKey(), new byte[no.get(0)], new byte[no.get(1)])).as(no.toString()).hasMessage("that is no answer");
        answers(kim, shown);
        assertThat(look("confirmed", shown).path("needs").asText()).isEqualTo("passphrase");
    }

    @Test
    void an_answer_is_taken_once_and_within_ten_minutes_by_the_clock_of_whoever_showed_the_picture() throws Exception {
        var kim = joined("Kim");
        var shown = shownFor("Kim");
        answers(kim, shown);
        answers(kim, shown); // again, as an app does that did not hear whether it arrived: by one key it is one answer
        assertThat(look("confirmed", shown).path("answered").asBoolean()).isTrue();
        assertThatThrownBy(() -> look("confirmed", shown)).as("and is given out once").hasMessage("that picture is good no more; show a new one");
        assertThatThrownBy(() -> answers(kim, shown)).as("and whoever comes later is told that another was first").hasMessage("another phone has used this QR code already");
        var others = shownFor("Kim");
        desk.says("kid", "hello", "name", "Lee", "pin", "1111");
        desk.change("sam", "2468", "let-in", "name", "Lee");
        assertThatThrownBy(() -> desk.says("kid", "confirmed", "pairing", others.path("pairing").asText())).as("nor does anybody else at this computer look at it").hasMessage("that picture is good no more; show a new one");
        // The machine with the page keeps an answer for ten minutes more, and a lying one for as long as it likes.
        var late = shownFor("Kim");
        clock.pass(Duration.ofMinutes(9));
        answers(kim, late);
        clock.pass(Duration.ofMinutes(1));
        confirmsNobody(late, "nobody answered within ten minutes, and nothing is signed", kim.key.id());
    }

    @Test
    void the_machine_with_the_page_puts_an_address_into_the_picture_and_nothing_else() throws Exception {
        var said = PretendPhone.object().put("print", "");
        var code = Pairings.newCode();
        assertThat(Operations.forTheApp("confirm", said.put("url", "https://10.0.0.2:4243"), java.util.Map.of(), HOUSE, code)).isEqualTo("hermod:confirm:10.0.0.2:4243/" + HOUSE + "#" + code);
        assertThat(Operations.forTheApp("invite", said.put("url", "https://[fd00::2]"), java.util.Map.of(), HOUSE, code)).isEqualTo("hermod:invite:[fd00::2]/" + HOUSE + "#" + code);
        for (var bad : List.of("https://10.0.0.2/#" + Pairings.newCode(), "http://10.0.0.2", "https://10.0.0.2 x", "https://a@b", "")) assertThatThrownBy(() -> Operations.forTheApp("confirm", said.put("url", bad), java.util.Map.of(), HOUSE, code)).as(bad).hasMessageStartingWith("the machine with the page says an address that is none");
        assertThatThrownBy(() -> Operations.forTheApp("confirm", said.put("url", "https://10.0.0.2").put("print", "x#y"), java.util.Map.of(), HOUSE, code)).hasMessageStartingWith("the machine with the page says an address");
    }

    // ── who is let in again ──

    @Test
    void a_scan_lets_somebody_in_again_whom_nobody_of_the_house_had_confirmed_and_words_do_not() throws Exception {
        var kim = joined("Kim");
        desk.change("sam", "2468", "put-out", "person", "Kim");
        clock.pass(Duration.ofSeconds(1));
        assertThat(desk.says("sam", "let-in", "name", "Kim").path("needs").asText()).as("by Sam's own word that takes no picture").isEqualTo("pin");
        var byWords = desk.says("sam", "let-in", "name", "Kim", "confirm", "yes");
        answersWith(kim, kim.key, byWords, "words");
        confirmsNobody(byWords, "Kim's key came back from its 24 words", kim.key.id());
        var shown = desk.says("sam", "let-in", "name", "Kim", "confirm", "yes", "groups", "admins");
        answers(kim, shown);
        signed(look("confirmed", shown), "passphrase", Trial.PASSPHRASE);
        assertThat(isConfirmed(kim.key.id())).isTrue();
        assertThat(kim.says("me").path("groups").toString()).contains("admins");
    }

    @Test
    void whom_the_house_put_out_and_never_confirmed_it_does_not_let_in_unseen() throws Exception {
        desk.says("kid", "hello", "name", "Lee", "pin", "1111");
        desk.change("sam", "2468", "let-in", "name", "Lee");
        desk.change("sam", Trial.PASSPHRASE, "group-add", "group", "admins", "person", "Lee");
        clock.pass(Duration.ofSeconds(1));
        var phone = new PretendPhone(desk, clock);
        var shown = desk.says("kid", "pair", "invite", "yes", "name", "Kim");
        phone.scan(code(shown), "Kim");
        var p = desk.says("kid", "paired", "pairing", shown.path("pairing").asText());
        desk.says("kid", "sign", "plan", p.path("plan").asText(), "pin", "1111");
        desk.change("sam", Trial.PASSPHRASE, "put-out", "person", "Kim");
        clock.pass(Duration.ofSeconds(1));
        assertThatThrownBy(() -> desk.change("sam", Trial.PASSPHRASE, "let-in", "name", "Kim")).hasMessageStartingWith("the house itself had put Kim out, and nobody else lets them in again.").hasMessageContaining("by a code: hermod let-in id:" + phone.key.id().substring(0, 12) + " --confirm");
        desk.confirmedBy(phone.key, Trial.PASSPHRASE, "let-in", "name", "Kim");
        assertThat(isConfirmed(phone.key.id())).isTrue();
        // That it has said it since is no ground, once it has put them out: they may have been the wrong one.
        desk.change("sam", Trial.PASSPHRASE, "put-out", "person", "Kim");
        clock.pass(Duration.ofSeconds(1));
        assertThatThrownBy(() -> desk.change("sam", Trial.PASSPHRASE, "let-in", "name", "Kim")).hasMessageContaining("by a code");
        assertThat(isConfirmed(phone.key.id())).isFalse();
        var again = desk.says("sam", "let-in", "name", "Kim");
        assertThat(again.path("url").asText()).startsWith("hermod:confirm:");
        var sly = new PretendPhone(desk, clock);
        answers(sly, again);
        confirmsNobody(again, "the key that answered is not the one of Kim. Nothing is signed", phone.key.id());
        var words = desk.says("sam", "let-in", "name", "Kim");
        answers(phone, words);
        var in = look("confirmed", words);
        assertThat(said(in)).anyMatch(l -> l.startsWith("  The house itself had put Kim out on ") && l.endsWith("This lets that same key in again. If it was put out because another had answered in their place, do not sign, and end that key: hermod put-out id:" + phone.key.id().substring(0, 12) + " --lost"))
            .contains("  A phone or a computer answered the code on this screen, with the key of the one whom the list of the house called Kim. The house itself says that this is Kim").noneMatch(l -> l.contains("before, and says again"));
        assertThat(signed(in, "passphrase", Trial.PASSPHRASE)).isEqualTo(lastLine("Kim", phone));
        assertThat(isConfirmed(phone.key.id())).isTrue();
    }

    /** The record that put them out has run out, and the one of the house that it took back is still in the list for a while. */
    @Test
    void whom_the_house_put_out_does_not_come_back_confirmed_by_what_it_said_before_also_after_a_year() throws Exception {
        var sly = joined("Kim");
        desk.confirmedBy(sly.key, Trial.PASSPHRASE, "confirm", "person", "Kim");
        clock.pass(Duration.ofMinutes(5));
        desk.change("sam", Trial.PASSPHRASE, "put-out", "person", "Kim");
        clock.pass(Duration.ofDays(367));
        assertThat(list().records(clock.instant()).stream().filter(r -> r.id().equals(sly.key.id()) && r.signerId().equals(list().houseId()))).as("the list has it still").isNotEmpty();
        var again = desk.says("sam", "let-in", "name", "Kim", "confirm", "yes");
        assertThat(again.has("pairing")).as("they show it again").isTrue();
        assertThatThrownBy(() -> desk.change("sam", Trial.PASSPHRASE, "let-in", "name", "Kim", "confirm", "yes")).hasMessageContaining("by a code");
    }

    @Test
    void words_are_not_enough_for_whom_the_house_put_out_since_it_confirmed_them() throws Exception {
        var kim = joined("Kim");
        desk.confirmedBy(kim.key, Trial.PASSPHRASE, "confirm", "person", "Kim");
        desk.change("sam", Trial.PASSPHRASE, "put-out", "person", "Kim"); // somebody had seen the paper, say
        clock.pass(Duration.ofSeconds(1));
        var shown = desk.says("sam", "let-in", "name", "Kim");
        answersWith(kim, kim.key, shown, "words");
        confirmsNobody(shown, "Kim's key came back from its 24 words", kim.key.id());
    }

    @Test
    void the_key_of_somebody_who_is_out_already_can_be_ended_for_good() throws Exception {
        var kim = joined("Kim");
        assertThatThrownBy(() -> desk.change("sam", Trial.PASSPHRASE, "put-out", "person", "Zed", "lost", "yes")).hasMessageContaining("there is no person 'Zed'");
        desk.change("sam", "2468", "put-out", "person", "Kim");
        clock.pass(Duration.ofSeconds(1));
        assertThatThrownBy(() -> desk.change("sam", "2468", "put-out", "person", "Kim")).as("they are out").hasMessageContaining("there is no person 'Kim'");
        var shown = desk.says("sam", "let-in", "name", "Kim", "confirm", "yes");
        assertThat(desk.change("sam", Trial.PASSPHRASE, "put-out", "person", "id:" + kim.key.id().substring(0, 12), "lost", "yes")).first().asString().startsWith("the key of Kim, who is out of the house (").endsWith(" will never count again, nor anything it signed");
        assertThat(list().isKeyRevoked(kim.key.id())).isTrue();
        // Also while a code is shown for them.
        answers(kim, shown);
        confirmsNobody(shown, "nobody of the name 'Kim' has asked", kim.key.id());
        assertThatThrownBy(() -> desk.says("sam", "let-in", "name", "Kim", "confirm", "yes")).hasMessageContaining("nobody of the name 'Kim'");
    }

    @Test
    void nobody_else_and_no_other_name_comes_in_by_the_code_that_was_shown_for_somebody() throws Exception {
        var kim = joined("Kim");
        var lee = joined("Lee");
        desk.change("sam", "2468", "put-out", "person", "Kim");
        clock.pass(Duration.ofSeconds(1));
        var shown = desk.says("sam", "let-in", "name", "Kim", "confirm", "yes");
        answers(lee, shown);
        confirmsNobody(shown, "the key that answered is not the one of Kim: it belongs to 'Lee', by the list of the house. Nothing is signed", kim.key.id(), lee.key.id());
        // By their digits, and what they are called changes meanwhile.
        var second = desk.says("sam", "let-in", "name", "id:" + kim.key.id().substring(0, 12), "confirm", "yes");
        var sam = desk.says("sam", "me").path("person").asText();
        list().add(list().next(new RecordBody.Person(kim.key.publicKey(), "Zed"), sam, KeyFile.load(desk.home.state().resolve("people").resolve("sam-key.json")), Duration.ofDays(30), clock.instant()), clock.instant());
        var r = list().person(kim.key.id(), clock.instant());
        list().add(list().next(RecordBody.Revocation.of(r.record()), sam, KeyFile.load(desk.home.state().resolve("people").resolve("sam-key.json")), Duration.ofDays(30), clock.instant()), clock.instant());
        answers(kim, second);
        assertThatThrownBy(() -> look("confirmed", second)).hasMessageContaining("is called otherwise now. Nothing is signed");
    }

    /** Whoever has an account at the computer with the key of the house can begin something that takes the passphrase. */
    @Test
    void nobody_keeps_whoever_has_the_passphrase_from_typing_it() throws Exception {
        desk.says("sly", "hello", "name", "Sly", "pin", "6666");
        desk.change("sam", "2468", "let-in", "name", "Sly");
        var slys = desk.says("sly", "confirm", "person", "Sly").path("plan").asText();
        for (int i = 0; i < 5; i++) assertThatThrownBy(() -> desk.says("sly", "sign", "plan", slys, "account", "sly", "their-pin", "6666", "passphrase", "not the passphrase")).hasMessage("that is not the passphrase");
        assertThatThrownBy(() -> desk.says("sly", "sign", "plan", slys, "account", "sly", "their-pin", "6666", "passphrase", Trial.PASSPHRASE)).as("Sly is shut out").hasMessageStartingWith("too many wrong ones");
        assertThat(desk.change("sam", Trial.PASSPHRASE, "put-out", "person", "Sly", "lost", "yes")).as("and nobody else is").isNotEmpty();
    }

    @Test
    void whoever_asks_with_a_key_from_their_paper_is_told_at_once_that_it_is_not_enough() throws Exception {
        var secret = OwnerSecret.random();
        var phone = new PretendPhone(desk, clock);
        phone.key = secret.personKey();
        joins(phone, "Kim");
        desk.change("sam", "2468", "put-out", "person", "Kim");
        clock.pass(Duration.ofSeconds(1));
        desk.says("kid", "hello", "words", String.join(" ", secret.asWords()), "pin", "1111");
        assertThat(desk.says("sam", "let-in", "name", "Kim", "confirm", "yes").path("text").asText()).contains("The key that asks at this computer came from 24 words, and that is not enough here. Only the phone or the account in which it was made can answer.");
    }
}
