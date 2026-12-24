package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.wyrdsekai.hermod.Announcement;
import org.wyrdsekai.hermod.HouseList;
import org.wyrdsekai.hermod.HouseRecord;
import org.wyrdsekai.hermod.Mesh;
import org.wyrdsekai.hermod.RecordBody;
import org.wyrdsekai.hermod.SigningKey;
import org.wyrdsekai.hermod.TaskEnvelope;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * PROTOCOL.md §8, "The code, typed": Kim's key is in an account on their own computer, tank. The key of the house is on desk,
 * where Sam sits and no page is served. Kim types the code that stands on Sam's screen, and tank answers as an app does.
 */
@Timeout(value = 120, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class AComputerAnswersTheCodeOfTheHouseTest {

    private static final String TAKEN = "Another has answered this code before you. If you did not do that yourself, tell whoever has the passphrase of the house not to type it.";

    private static final String TWO = "Two different keys have answered this code, and nothing was signed. If the other was not your own, somebody else has seen or heard the code: tell whoever has the passphrase of the house. They show a new one.";

    @TempDir Path dir;
    private final Trial.Shifting clock = new Trial.Shifting();
    private Trial desk, tank;
    private String kim;
    /** Whether the two hear each other. */
    private volatile boolean heard = true;
    /** Everything that went from one to the other. */
    private final List<String> sent = Collections.synchronizedList(new ArrayList<>());

    @BeforeEach
    void kimAtTheirOwnComputer() throws Exception {
        desk = new Trial(dir.resolve("desk"), clock);
        tank = new Trial(dir.resolve("tank"), clock);
        desk.makeHouse();
        var sam = desk.says("sam", "me").path("person").asText();
        var keys = tank.says("root", "keys", "machine", "tank", "person", sam, "user", "sam");
        var plan = desk.says("sam", "plan", "change", "machine-in", "name", "tank", "key", keys.path("key").asText(), "natsKey", keys.path("natsKey").asText(), "host", "tank", "personKey", keys.path("personKey").asText(), "proof", keys.path("proof").asText(), "user", "sam");
        tank.says("root", "join", "given", desk.says("sam", "sign", "plan", plan.path("plan").asText(), "passphrase", Trial.PASSPHRASE).path("given").toString());
        desk.program.doors = id -> listened(tank.program.house().service().door());
        tank.program.doors = id -> listened(desk.program.house().service().door());
        clock.pass(Duration.ofSeconds(40)); // a door that began anew takes nothing in its first half minute
        together();
        tank.says("kid", "hello", "name", "Kim", "pin", "1111");
        tank.change("sam", "2468", "let-in", "name", "Kim");
        kim = tank.says("kid", "me").path("person").asText();
        together();
    }

    @AfterEach
    void stop() {
        if (desk != null) desk.close();
        if (tank != null) tank.close();
    }

    private Mesh.Door listened(Mesh.Door door) {
        return new Mesh.Door() {
            @Override public Mesh.Knock knock(TaskEnvelope e) {
                sent.add(e.taskType() + " " + e.params());
                var k = door.knock(e);
                if (k instanceof Mesh.Answered a) sent.add(a.reply().output() + " " + a.reply().reason());
                return k;
            }
        };
    }

    /** Each hears what the other knows and offers, as the messages between them would bring it. */
    private void together() {
        var now = clock.instant();
        for (var both : List.of(List.of(desk, tank), List.of(tank, desk))) {
            var from = both.get(0).program.house();
            var to = both.get(1).program.house();
            for (int pass = 0; pass < 3; pass++) from.list().records(now).forEach(r -> to.list().add(r, now));
            from.service().speak();
            var offers = from.service().table().snapshot(now).stream().filter(l -> l.machineId().equals(from.key().id())).map(l -> l.offer()).toList();
            if (heard) to.service().table().hear(Announcement.sign(from.list().houseId(), from.key(), now.truncatedTo(ChronoUnit.MILLIS), List.of(), offers, false), now);
        }
    }

    private HouseList list() { return desk.program.house().list(); }

    private boolean isConfirmed(String id) { return list().confirmed(id, clock.instant()).good(); }

    private JsonNode shown(String what, String... args) throws Exception { return desk.says("sam", what, args); }

    private JsonNode look(JsonNode shown) throws Exception { return desk.says("sam", "confirmed", "pairing", shown.path("pairing").asText()); }

    private String signed(JsonNode plan) throws Exception { return desk.says("sam", "sign", "plan", plan.path("plan").asText(), "passphrase", Trial.PASSPHRASE).path("text").asText(); }

    private JsonNode types(String user, JsonNode shown, String pin) throws Exception { return pin.isEmpty() ? tank.says(user, "code", "code", shown.path("typed").asText()) : tank.says(user, "code", "code", shown.path("typed").asText(), "pin", pin); }

    private String seen(JsonNode answered) throws Exception { return tank.says("kid", "code-seen", "id", answered.path("watch").asText()).path("text").asText(); }

    /** A key that Sam lets in by other means than the command. */
    private SigningKey samLetsIn(String name) throws Exception {
        var key = SigningKey.generate();
        var sam = desk.says("sam", "me").path("person").asText();
        assertThat(list().add(list().next(new RecordBody.Person(key.publicKey(), name), sam, KeyFile.load(desk.home.state().resolve("people").resolve("sam-key.json")), Duration.ofDays(30), clock.instant()), clock.instant()).reason()).isEmpty();
        return key;
    }

    /** What the house's own key says of somebody, by other means than the command, and at whatever moment. */
    private void theHouseSays(byte[] key, String name, Instant at) throws Exception {
        var secret = LockedSecret.read(desk.home.state().resolve("owner-secret.json"), Trial.PASSPHRASE.toCharArray());
        assertThat(list().add(HouseRecord.sign(new RecordBody.Person(key, name), list().houseId(), secret.houseKey(), at, at, Duration.ofDays(100)), clock.instant()).reason()).isEmpty();
    }

    private void confirmsNobody(JsonNode shown, String why) {
        assertThatThrownBy(() -> look(shown)).hasMessageStartingWith(why);
        assertThat(isConfirmed(kim)).isFalse();
    }

    @Test
    void the_code_that_is_typed_at_kims_own_computer_confirms_kim() throws Exception {
        var shown = shown("confirm", "person", "Kim");
        assertThat(shown.has("url")).as("no machine serves the page, and no picture is shown").isFalse();
        assertThat(shown.path("typed").asText()).matches("([34679ACDEFGHJKMNPQRTVWXY]{5}-){5}[34679ACDEFGHJKMNPQRTVWXY]{5}");
        assertThat(shown.path("text").asText()).startsWith("at the computer and in the account in which Kim typed hermod hello, Kim types hermod code, and then within ten minutes").contains(shown.path("typed").asText()).contains("This is for Kim alone. Show it or say it to them, and send it to nobody");
        assertThat(look(shown).path("answered").asBoolean(true)).isFalse();
        assertThat(types("kid", shown, "").path("text").asText()).isEqualTo("The house asks whether the key of this account, which it calls Kim, is your own.");
        assertThat(look(shown).path("answered").asBoolean(true)).as("nothing is answered before the PIN").isFalse();
        assertThatThrownBy(() -> types("kid", shown, "0000")).hasMessage("that is not your PIN");
        var answered = types("kid", shown, "1111");
        assertThat(answered.path("text").asText()).isEqualTo("Answered. Now whoever has the passphrase of the house types it.");
        assertThat(seen(answered)).as("nothing yet").isEmpty();
        var plan = look(shown);
        assertThat(plan.path("says")).hasSize(1);
        assertThat(plan.path("says").get(0).asText()).startsWith("Somebody, by way of the computer tank, answered the code on this screen, with the key of the one whom the list of the house calls Kim. The house will say from now on that this is Kim, until ");
        assertThat(seen(answered)).as("and it was this answer that was looked at").isEmpty();
        assertThat(signed(plan)).startsWith("Kim's own phone or computer says 'confirmed by the house' when it has seen it.");
        assertThat(isConfirmed(kim)).isTrue();
        together();
        assertThat(seen(answered)).isEqualTo("Confirmed by the house, as Kim.");
        assertThat(Hermod.people(tank.says("kid", "people"))).contains("by the key on this computer. Confirmed by the house, as Kim, on ");
        // The code went nowhere, in neither of its forms.
        var code = Pairings.fromTyped(shown.path("typed").asText());
        assertThat(sent).anyMatch(l -> l.startsWith(PageWork.LOOK)).noneMatch(l -> l.contains(code) || l.contains(shown.path("typed").asText()) || l.contains(shown.path("typed").asText().replace("-", "")));
    }

    @Test
    void a_code_is_read_however_it_is_typed_and_one_wrong_letter_is_found_before_anything_is_asked() throws Exception {
        for (int i = 0; i < 200; i++) {
            var code = Pairings.newCode();
            var typed = Pairings.typed(code);
            assertThat(Pairings.fromTyped(typed)).isEqualTo(code);
            assertThat(Pairings.fromTyped(" " + typed.toLowerCase(java.util.Locale.ROOT).replace('-', ' ') + " ")).isEqualTo(code);
        }
        for (var all : List.of("AAAAAAAAAAAAAAAAAAAAAA", "_____________________w")) assertThat(Pairings.fromTyped(Pairings.typed(all))).as("the lowest and the highest").isEqualTo(all);
        for (var bad : List.of("", "34679", "O".repeat(30), "Y".repeat(30), Pairings.newCode())) assertThatThrownBy(() -> Pairings.fromTyped(bad)).as(bad).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("again");
        var shown = shown("confirm", "person", "Kim");
        var right = shown.path("typed").asText();
        int found = 0;
        for (int i = 0; i < right.length(); i++) {
            if (right.charAt(i) == '-') continue;
            var wrong = right.substring(0, i) + (right.charAt(i) == 'A' ? 'C' : 'A') + right.substring(i + 1);
            try { tank.says("kid", "code", "code", wrong, "pin", "1111"); } catch (IllegalArgumentException e) { found++; }
        }
        assertThat(found).as("whether by the byte that is there for it, or because nobody waits for that code").isEqualTo(30);
        assertThatThrownBy(() -> tank.says("kid", "code", "code", Pairings.typed(Pairings.newCode()), "pin", "1111")).hasMessageStartingWith("no computer of the house waits for this code now, and nothing was answered.");
        types("kid", shown, "1111"); // it used nothing up
        assertThat(look(shown).path("answered").asBoolean()).isTrue();
        assertThatThrownBy(() -> Hermod.run(List.of("code", right))).as("nor is it taken among the arguments, where it would stand in a history").isInstanceOf(Hermod.Usage.class).hasMessage("hermod code, and nothing behind it: it asks for the code");
    }

    @Test
    void somebody_whom_the_list_calls_otherwise_is_not_confirmed_and_reads_whom_the_house_asks_for() throws Exception {
        tank.change("sam", "2468", "rename", "person", "Kim", "name", "Kim M.");
        together();
        samLetsIn("Kim"); // who is Sly
        var shown = shown("confirm", "person", "Kim");
        assertThat(types("kid", shown, "").path("text").asText()).isEqualTo("The house asks whether the key of this account, which it calls Kim M., is your own. It asks for 'Kim'.");
        types("kid", shown, "1111");
        confirmsNobody(shown, "the key that answered belongs to 'Kim M.', by the list of the house, and nothing is signed.");
    }

    @Test
    void whoever_comes_second_is_told_that_another_was_first_and_sees_whom_the_house_confirmed() throws Exception {
        tank.change("sam", "2468", "rename", "person", "Kim", "name", "Kim M.");
        together();
        var sly = samLetsIn("Kim");
        var shown = shown("confirm", "person", "Kim");
        var code = Pairings.fromTyped(shown.path("typed").asText());
        desk.program.pairings.answer(Pairings.idToType(code), Pairings.toBeConfirmed(code, list().houseId(), sly, Pairings.HERE));
        var plan = look(shown);
        var second = types("kid", shown, "1111");
        assertThat(second.path("text").asText()).isEqualTo(TAKEN);
        // Kim's answer was kept, and Sam's computer looks once more: nothing is signed, and both are named.
        assertThatThrownBy(() -> signed(plan)).hasMessageStartingWith("two different keys answered this code, and nothing is signed: ").hasMessageContaining("that of 'Kim', by way of the computer desk").hasMessageContaining("that of 'Kim M.', by way of the computer tank");
        assertThatThrownBy(() -> signed(plan)).as("nor when it is typed again").hasMessageContaining("too long ago");
        assertThat(isConfirmed(sly.id())).isFalse();
        assertThat(seen(second)).isEqualTo(TWO);
        // Where Sam has signed before Kim came.
        var next = shown("confirm", "person", "Kim");
        var its = Pairings.fromTyped(next.path("typed").asText());
        desk.program.pairings.answer(Pairings.idToType(its), Pairings.toBeConfirmed(its, list().houseId(), sly, Pairings.HERE));
        signed(look(next));
        second = types("kid", next, "1111");
        assertThat(second.path("text").asText()).isEqualTo(TAKEN);
        together();
        assertThat(seen(second)).isEqualTo("The house has confirmed another key as Kim, and not this one. Is that one yours, on a phone or a computer that you have or had? If you do not know it, tell whoever has the passphrase of the house.");
    }

    @Test
    void only_what_the_house_signed_after_the_answer_says_what_became_of_it() throws Exception {
        var before = SigningKey.generate(); // a phone that Kim had, say
        theHouseSays(before.publicKey(), "Kim", clock.instant().minus(Duration.ofDays(3)));
        together();
        assertThat(Hermod.people(tank.says("kid", "people"))).contains("the house confirmed another key as Kim, and not this one. Is that one yours, on a phone or a computer that you have or had?");
        var code = Pairings.newCode();
        var sam = desk.says("sam", "me").path("person").asText();
        tank.program.pairings.open(Pairings.idToType(code), sam, "type", "Kim");
        var answered = tank.says("kid", "code", "code", Pairings.typed(code), "pin", "1111");
        assertThat(seen(answered)).as("that one is older").isEmpty();
        clock.pass(Duration.ofMinutes(9));
        assertThat(seen(answered)).isEmpty();
        clock.pass(Duration.ofMinutes(1));
        assertThat(seen(answered)).startsWith("This computer has not seen that the house confirmed you. That proves nothing yet");
        // One that counts no more says nothing either, whenever it was signed.
        var secret = LockedSecret.read(desk.home.state().resolve("owner-secret.json"), Trial.PASSPHRASE.toCharArray());
        var another = SigningKey.generate();
        theHouseSays(another.publicKey(), "Kim", clock.instant());
        list().add(list().next(RecordBody.Revocation.ofKey(another.id()), secret.houseKey(), Duration.ofDays(9), clock.instant()), clock.instant());
        together();
        assertThat(seen(answered)).startsWith("This computer has not seen");
        // And one of this very key from before is said for what it is.
        theHouseSays(list().person(kim, clock.instant()).body().key(), "Kim", clock.instant().minus(Duration.ofDays(2)));
        together();
        assertThat(seen(answered)).startsWith("The house had confirmed this key before, as Kim, on ");
        assertThatThrownBy(() -> tank.says("sam", "code-seen", "id", answered.path("watch").asText())).as("it is for whoever typed it").hasMessage("nothing was answered here for that code");
    }

    @Test
    void after_ten_minutes_by_the_clock_of_whoever_showed_it_nothing_is_signed() throws Exception {
        var shown = shown("confirm", "person", "Kim");
        clock.pass(Duration.ofMinutes(9));
        types("kid", shown, "1111");
        clock.pass(Duration.ofMinutes(1));
        together();
        confirmsNobody(shown, "nobody answered within ten minutes, and nothing is signed");
        var late = shown("confirm", "person", "Kim");
        clock.pass(Duration.ofMinutes(10));
        assertThatThrownBy(() -> types("kid", late, "1111")).hasMessageStartingWith("no computer of the house waits for this code now");
    }

    @Test
    void a_key_that_came_here_from_words_answers_so_and_a_further_key_answers_nothing() throws Exception {
        var shown = shown("confirm", "person", "Kim");
        assertThatThrownBy(() -> types("sam", shown, "2468")).as("sam's key at tank is a further one").hasMessageStartingWith("the key of this account is a further one of yours, and not the one that the house asks for.");
        var secret = OwnerSecret.random();
        var sam = desk.says("sam", "me").path("person").asText();
        list().add(list().next(new RecordBody.Person(secret.personKey().publicKey(), "Robin"), sam, KeyFile.load(desk.home.state().resolve("people").resolve("sam-key.json")), Duration.ofDays(30), clock.instant()), clock.instant());
        together();
        tank.says("robin", "hello", "words", String.join(" ", secret.asWords()), "pin", "4444");
        var robins = shown("confirm", "person", "Robin");
        types("robin", robins, "4444");
        assertThatThrownBy(() -> look(robins)).hasMessageStartingWith("Robin's key came back from its 24 words");
        assertThat(isConfirmed(secret.personKey().id())).isFalse();
    }

    @Test
    void whatever_the_machine_that_keeps_the_answer_changes_in_it_nothing_is_signed() throws Exception {
        var key = KeyFile.load(tank.home.state().resolve("people").resolve("kid-key.json"));
        var other = SigningKey.generate();
        for (int part = 0; part < 5; part++) {
            var shown = shown("confirm", "person", "Kim");
            var code = Pairings.fromTyped(shown.path("typed").asText());
            var a = Pairings.toBeConfirmed(code, list().houseId(), key, Pairings.HERE);
            tank.program.pairings.answer(Pairings.idToType(code), new Pairings.Answer(part == 0 ? other.publicKey() : a.key(), "", part == 1 ? new byte[32] : a.seal(), part == 2 ? other.sign(new byte[1]) : a.proof(), part == 3 ? Pairings.WORDS : a.made()));
            if (part < 4) {
                assertThat(look(shown).path("note").asText()).startsWith("By way of the computer tank came something that is no answer to this code.");
                assertThat(isConfirmed(kim)).isFalse();
            }
            else assertThat(look(shown).path("needs").asText()).as("and unchanged it is good").isEqualTo("passphrase");
        }
    }

    @Test
    void only_whoever_showed_the_code_is_told_the_answer_that_waits_for_it_and_ends_it() throws Exception {
        desk.says("lee", "hello", "name", "Lee", "pin", "3333");
        desk.change("sam", "2468", "let-in", "name", "Lee");
        together();
        var shown = shown("confirm", "person", "Kim");
        var id = java.util.Map.of("id", Pairings.idToType(Pairings.fromTyped(shown.path("typed").asText())));
        var there = tank.program.house().key().id();
        desk.ask.atMachine(desk.ask.me("lee"), there, OwnWork.WHAT, PageWork.DONE, id); // or Kim would be told that another was first
        assertThat(types("kid", shown, "1111").path("text").asText()).startsWith("Answered.");
        assertThatThrownBy(() -> desk.ask.atMachine(desk.ask.me("lee"), there, OwnWork.WHAT, PageWork.LOOK, id)).hasMessageContaining("good no more");
        assertThatThrownBy(() -> desk.ask.atMachine(desk.ask.me("lee"), there, OwnWork.WHAT, PageWork.OPEN, java.util.Map.of("id", "ab".repeat(32), "kind", "person", "name", "Zed"))).as("nor is a phone invited by a machine without the page").hasMessageContaining("that is asked of the page");
        assertThat(look(shown).path("needs").asText()).isEqualTo("passphrase");
    }

    /** By a program of its own, or by a fault; and whoever knows under what the code is asked for can send rubbish to the page. */
    @Test
    void no_machine_keeps_the_house_from_confirming_somebody_by_what_it_sends() throws Exception {
        var shown = shown("confirm", "person", "Kim");
        var code = Pairings.fromTyped(shown.path("typed").asText());
        var id = Pairings.idToType(code);
        var rubbish = new Pairings.Answer(SigningKey.generate().publicKey(), "", new byte[32], new byte[64], Pairings.HERE);
        for (int i = 0; i < 20; i++) desk.program.pairings.answer(id, rubbish);
        assertThat(look(shown).path("note").asText()).contains("the computer desk").doesNotContain("tank").contains("If this comes with the next code too, look who runs that computer");
        // What cannot even be read.
        var door = desk.program.doors;
        var tanks = tank.home.machine().machineKey();
        desk.program.doors = to -> new Mesh.Door() {
            @Override public Mesh.Knock knock(TaskEnvelope e) {
                if (!e.taskType().equals(PageWork.LOOK)) return door.apply(to).knock(e);
                return new Mesh.Answered(org.wyrdsekai.hermod.Reply.done(e, tanks, org.wyrdsekai.hermod.TaskExecutor.TaskResult.ok(e.envelopeId(), "{\"answered\":true,\"answers\":[{\"key\":\"%%\",\"seal\":\"?\"},{},7]}", 0)));
            }
        };
        assertThat(look(shown).path("note").asText()).contains("the computer tank");
        assertThat(look(shown).path("answered").asBoolean(true)).isFalse();
        desk.program.doors = door;
        for (int i = 0; i < 20; i++) tank.program.pairings.answer(id, rubbish);
        types("kid", shown, "1111");
        for (int i = 0; i < 4; i++) tank.program.pairings.answer(id, rubbish);
        var plan = look(shown);
        assertThat(plan.path("needs").asText()).as("the right one counts, wherever rubbish lies").isEqualTo("passphrase");
        signed(plan);
        assertThat(isConfirmed(kim)).isTrue();
    }

    @Test
    void where_two_keys_answer_rightly_nothing_is_signed_and_both_are_named() throws Exception {
        var sly = samLetsIn("Sly"); // who stood behind Sam
        var shown = shown("confirm", "person", "Kim");
        var code = Pairings.fromTyped(shown.path("typed").asText());
        var kims = types("kid", shown, "1111");
        desk.program.pairings.answer(Pairings.idToType(code), Pairings.toBeConfirmed(code, list().houseId(), sly, Pairings.HERE));
        assertThatThrownBy(() -> look(shown)).hasMessageStartingWith("two different keys answered this code, and nothing is signed: ").hasMessageContaining("that of 'Kim', by way of the computer tank").hasMessageContaining("that of 'Sly', by way of the computer desk")
            .hasMessageEndingWith("somebody else has seen or heard the code. Show a new one, to the one who is meant and to nobody else: hermod confirm Kim");
        assertThat(isConfirmed(kim) || isConfirmed(sly.id())).isFalse();
        assertThatThrownBy(() -> look(shown)).as("and the code is over").hasMessageContaining("good no more");
        assertThat(seen(kims)).isEqualTo(TWO);
        assertThat(types("kid", shown, "").path("text").asText()).isEqualTo(TWO);
        // One key that answers twice is one.
        var again = shown("confirm", "person", "Kim");
        types("kid", again, "1111");
        types("kid", again, "1111");
        signed(look(again));
        assertThat(isConfirmed(kim)).isTrue();
        assertThat(types("kid", again, "").path("text").asText()).isEqualTo("You have answered this code already.");
    }

    @Test
    void of_two_answers_by_one_key_the_one_counts_that_says_that_it_came_from_words() throws Exception {
        var key = KeyFile.load(tank.home.state().resolve("people").resolve("kid-key.json"));
        for (var order : List.of(List.of(Pairings.HERE, Pairings.WORDS), List.of(Pairings.WORDS, Pairings.HERE))) {
            var shown = shown("confirm", "person", "Kim");
            var code = Pairings.fromTyped(shown.path("typed").asText());
            for (var made : order) tank.program.pairings.answer(Pairings.idToType(code), Pairings.toBeConfirmed(code, list().houseId(), key, made));
            confirmsNobody(shown, "Kim's key came back from its 24 words");
        }
    }

    @Test
    void whom_the_house_had_put_out_types_the_code_at_their_own_computer_to_be_let_in_again() throws Exception {
        var first = shown("confirm", "person", "Kim");
        types("kid", first, "1111");
        signed(look(first));
        desk.change("sam", Trial.PASSPHRASE, "put-out", "person", "Kim");
        clock.pass(Duration.ofSeconds(1));
        together();
        assertThat(tank.program.house().list().person(kim, clock.instant()).good()).as("they are nobody's member now, and ask nothing of any machine").isFalse();
        var shown = shown("let-in", "name", "Kim");
        assertThat(types("kid", shown, "").path("text").asText()).startsWith("The house asks whether the key of this account, which it calls Kim, is your own.");
        var answered = types("kid", shown, "1111");
        var plan = look(shown);
        assertThat(plan.path("says").toString()).contains("The house itself had put Kim out on ").contains("Somebody, by way of the computer tank, answered the code on this screen");
        assertThat(signed(plan)).startsWith("Kim's own phone or computer says");
        together();
        assertThat(isConfirmed(kim)).isTrue();
        assertThat(seen(answered)).isEqualTo("Confirmed by the house, as Kim.");
    }

    @Test
    void a_computer_that_is_heard_only_after_the_code_was_shown_can_answer_it_too() throws Exception {
        heard = false;
        clock.pass(Duration.ofMinutes(5));
        together();
        var shown = shown("confirm", "person", "Kim");
        assertThatThrownBy(() -> types("kid", shown, "1111")).hasMessageStartingWith("no computer of the house waits for this code now");
        heard = true;
        together();
        assertThat(look(shown).path("answered").asBoolean(true)).isFalse();
        types("kid", shown, "1111");
        assertThat(look(shown).path("needs").asText()).isEqualTo("passphrase");
    }

    @Test
    void who_said_hello_at_their_own_computer_and_is_not_in_yet_is_let_in_there_first() throws Exception {
        tank.says("lee", "hello", "name", "Lee", "pin", "3333");
        assertThatThrownBy(() -> desk.says("sam", "let-in", "name", "Lee", "confirm", "yes")).hasMessageContaining("nobody of the name 'Lee' has asked on this machine");
        tank.change("sam", "2468", "let-in", "name", "Lee");
        together();
        var shown = shown("confirm", "person", "Lee");
        types("lee", shown, "3333");
        signed(look(shown));
        assertThat(list().confirmedAs("Lee", clock.instant())).hasSize(1);
        assertThat(Files.exists(dir)).isTrue();
    }
}
