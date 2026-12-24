package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.wyrdsekai.hermod.Thing;
import org.wyrdsekai.hermod.RecordBody.Grant;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** One machine, sam who made the house, and others at the same computer. */
class WhoMayDoWhatIsSaidAndSignedAtTheKeyboardTest {

    @TempDir Path dir;
    private final Trial.Shifting clock = new Trial.Shifting();
    private Trial desk;

    @BeforeEach void start() throws Exception { desk = new Trial(dir, clock); }
    @AfterEach void stop() { desk.close(); }

    private void kidAsksAndIsLetIn() throws Exception {
        desk.says("kid", "hello", "name", "Kim", "pin", "1111");
        desk.change("sam", "2468", "let-in", "name", "Kim", "groups", "household");
    }

    @Test
    void a_house_is_made_once_and_its_words_bring_its_keys_back() throws Exception {
        assertThat(desk.says("sam", "status").path("house").asText()).isEmpty();
        assertThatThrownBy(() -> desk.says("sam", "people")).hasMessageContaining("belongs to no house yet");
        assertThatThrownBy(() -> desk.says("sam", "house-create", "house", "home", "name", "sam", "machine", "desk", "passphrase", "short", "pin", "2468")).hasMessageContaining("12 characters");
        var words = desk.makeHouse();
        assertThat(OwnerSecret.fromWords(words).houseKey().id()).isEqualTo(desk.program.house().list().houseId());
        assertThatThrownBy(desk::makeHouse).hasMessageContaining("belongs to a house already");
        assertThat(desk.can("sam")).hasSize(2).allMatch(s -> s.startsWith("sam may"));
        desk.restart();
        assertThat(desk.says("sam", "status").path("house").asText()).as("after a restart too").isEqualTo("home");
    }

    @Test
    void somebody_at_the_computer_asks_and_is_let_in() throws Exception {
        desk.makeHouse();
        assertThatThrownBy(() -> desk.can("kid")).hasMessageContaining("does not know you");
        assertThat(desk.says("kid", "status").path("person").asText()).isEmpty();
        assertThatThrownBy(() -> desk.says("kid", "hello", "name", "Sam", "pin", "1111")).hasMessageContaining("already");
        assertThat(desk.says("kid", "hello", "name", "Kim", "pin", "1111").path("words")).hasSize(24);
        assertThat(desk.says("sam", "people").path("waiting").get(0).path("name").asText()).isEqualTo("Kim");
        assertThat(desk.change("sam", "2468", "let-in", "name", "Kim", "groups", "household").toString()).contains("Kim will be in the house", "Kim will be in household");
        assertThat(desk.can("kid")).singleElement().asString().isEqualTo("Kim may use any model of the house, 200,000 tokens a day each, until " + new Words(desk.program.house().list(), clock.instant()).day(clock.instant().plus(NewHouse.LASTS)) + ", because Kim is in household");
        assertThat(desk.says("sam", "people").path("waiting")).isEmpty();
        desk.restart();
        assertThat(desk.can("kid")).hasSize(1);
    }

    @Test
    void nothing_is_signed_without_the_pin_and_guessing_it_takes_years() throws Exception {
        desk.makeHouse();
        desk.says("kid", "hello", "name", "Kim", "pin", "1111");
        for (int i = 0; i < 5; i++) assertThatThrownBy(() -> desk.change("sam", "0000", "let-in", "name", "Kim")).hasMessage("that is not your PIN");
        assertThatThrownBy(() -> desk.change("sam", "2468", "let-in", "name", "Kim")).as("the right one too, now").hasMessageContaining("too many wrong ones");
        assertThatThrownBy(() -> desk.says("sam", "pin", "old", "2468", "pin", "9999")).as("nor by another way").hasMessageContaining("too many wrong ones");
        assertThat(desk.says("sam", "people").path("people")).hasSize(1);
        clock.pass(Duration.ofMinutes(16));
        desk.change("sam", "2468", "let-in", "name", "Kim");
        assertThat(desk.says("sam", "people").path("people")).hasSize(2);
        assertThatThrownBy(() -> desk.says("sam", "pin", "old", "0000", "pin", "9999")).hasMessage("that is not your PIN");
        desk.says("sam", "pin", "old", "2468", "pin", "9999");
        assertThatThrownBy(() -> desk.change("sam", "2468", "allow", "who", "Kim", "what", "models")).hasMessage("that is not your PIN");
    }

    @Test
    void what_one_person_said_no_other_signs_and_nobody_twice_or_late() throws Exception {
        desk.makeHouse();
        kidAsksAndIsLetIn();
        var plan = desk.says("sam", "plan", "change", "allow", "who", "Kim", "what", "everything").path("plan").asText();
        assertThatThrownBy(() -> desk.says("kid", "sign", "plan", plan, "pin", "1111")).hasMessageContaining("say it again");
        assertThat(desk.can("kid")).hasSize(1);
        desk.says("sam", "sign", "plan", plan, "pin", "2468");
        assertThat(desk.can("kid")).hasSize(2);
        assertThatThrownBy(() -> desk.says("sam", "sign", "plan", plan, "pin", "2468")).hasMessageContaining("say it again");
        var late = desk.says("sam", "plan", "change", "allow", "who", "Kim", "what", "cards").path("plan").asText();
        clock.pass(Duration.ofMinutes(11));
        assertThatThrownBy(() -> desk.says("sam", "sign", "plan", late, "pin", "2468")).hasMessageContaining("too long ago");
    }

    @Test
    void who_may_not_give_something_is_told_before_they_type_their_pin() throws Exception {
        desk.makeHouse();
        kidAsksAndIsLetIn();
        desk.says("friend", "hello", "name", "Robin", "pin", "3333");
        assertThatThrownBy(() -> desk.says("kid", "plan", "change", "let-in", "name", "Robin")).hasMessage("that is not yours to give");
        assertThatThrownBy(() -> desk.says("kid", "plan", "change", "allow", "who", "Kim", "what", "everything")).hasMessage("that is not yours to give");
        assertThatThrownBy(() -> desk.says("kid", "plan", "change", "group-add", "group", "owners", "person", "Kim")).hasMessageContaining("may not say who is in owners");
        assertThatThrownBy(() -> desk.says("kid", "share", "card", "0", "pin", "1111")).hasMessageContaining("only somebody who manages");
    }

    @Test
    void an_admin_is_made_with_the_passphrase_and_what_they_gave_ends_with_them() throws Exception {
        desk.makeHouse();
        kidAsksAndIsLetIn();
        assertThatThrownBy(() -> desk.change("sam", "2468", "group-add", "group", "admins", "person", "Kim")).as("the PIN is not enough").hasMessage("that is not the passphrase");
        assertThat(desk.change("sam", Trial.PASSPHRASE, "group-add", "group", "admins", "person", "Kim").toString()).contains("can then give others");
        desk.says("friend", "hello", "name", "Robin", "pin", "3333");
        desk.change("kid", "1111", "let-in", "name", "Robin", "groups", "household");
        assertThat(desk.can("friend")).hasSize(1);
        assertThat(desk.change("sam", Trial.PASSPHRASE, "put-out", "person", "Kim").toString()).contains("by you", "this also ends what Kim gave", "Robin is in the house");
        assertThatThrownBy(() -> desk.can("sam", "person", "Robin")).hasMessageContaining("no person 'Robin'");
    }

    @Test
    void before_somebody_is_put_out_it_is_said_what_else_ends() throws Exception {
        desk.makeHouse();
        kidAsksAndIsLetIn();
        desk.change("sam", "2468", "allow", "who", "Kim", "what", "cards", "for", "3d");
        var said = desk.change("sam", Trial.PASSPHRASE, "group-remove", "group", "admins", "person", "sam");
        assertThat(said).first().isEqualTo("sam will not be in admins any more");
        assertThat(said.toString()).contains("this also ends what sam gave", "Kim is in the house", "Kim may use any card of the house");
        assertThat(desk.says("sam", "people").path("people")).as("Kim was in by sam's word").hasSize(1);
    }

    @Test
    void what_was_given_is_taken_back_by_the_number_in_front_of_it() throws Exception {
        desk.makeHouse();
        kidAsksAndIsLetIn();
        desk.change("sam", "2468", "allow", "who", "household", "what", "desk/cards", "when", "sat 18:00-23:00", "for", "30d", "tokens", "50.000");
        assertThat(desk.can("kid").toString()).contains("Kim may use desk's cards, on Saturdays, 18:00 to 23:00, 50,000 tokens a day each").contains("because Kim is in household");
        var id = desk.says("kid", "can").path("lines").findValues("id").stream().map(x -> x.asText()).filter(i -> !i.isEmpty()).toList();
        for (var i : id) {
            if (desk.says("sam", "plan", "change", "stop", "id", i).path("says").toString().contains("Saturdays")) desk.change("sam", "2468", "stop", "id", i);
        }
        assertThat(desk.can("kid")).hasSize(1);
        assertThatThrownBy(() -> desk.says("sam", "plan", "change", "stop", "id", "abc")).hasMessageContaining("by the digits");
        desk.change("sam", "2468", "group-remove", "group", "household", "person", "Kim");
        assertThat(desk.can("kid")).isEmpty();
        desk.change("sam", "2468", "group-add", "group", "household", "person", "kim");
        assertThat(desk.can("kid")).as("and back").hasSize(1);
        var kim = desk.says("sam", "people").path("people").get(0);
        assertThat(kim.path("groups").toString()).isEqualTo("[\"household\"]");
    }

    @Test
    void a_year_is_renewed_in_one_go_and_loans_are_left_to_end() throws Exception {
        desk.makeHouse();
        kidAsksAndIsLetIn();
        assertThat(desk.change("sam", "", "renew")).containsExactly("nothing ends within 31 days");
        clock.pass(Duration.ofDays(350));
        desk.change("sam", "2468", "allow", "who", "Kim", "what", "cards", "for", "10d");
        var said = desk.change("sam", Trial.PASSPHRASE, "renew");
        assertThat(said.toString()).contains("desk is a machine", "  sam: ", "Kim is in the house", "sam has a key on desk", "sam is in admins", "200,000 tokens").doesNotContain("Kim may use any card");
        assertThat(desk.change("sam", "", "renew")).as("once is enough").containsExactly("nothing ends within 31 days");
        clock.pass(Duration.ofDays(60));
        var h = desk.program.house();
        assertThat(h.list().machine(h.key().id(), clock.instant()).good()).isTrue();
        assertThat(desk.can("kid")).hasSize(1);
        assertThat(desk.can("sam")).hasSize(2);
        desk.change("sam", "2468", "allow", "who", "Kim", "what", "everything");
        assertThat(h.list().may(desk.home.settings().people().get("kid"), new Thing.OfferOf(h.list().houseId(), h.key().id(), org.wyrdsekai.hermod.Offer.of("card", "x")), Grant.USE, clock.instant())).isTrue();
    }

    @Test
    void mine_now_is_for_anybody_at_the_computer_and_outlives_a_restart() throws Exception {
        desk.makeHouse();
        desk.says("sam", "share", "card", "0", "pin", "2468");
        assertThat(desk.cardOf("sam", "desk")).isEqualTo("busy");
        quietMinute();
        assertThat(desk.cardOf("sam", "desk")).isEqualTo("free");
        assertThat(desk.says("guest", "mine", "minutes", "90").path("text").asText()).isEqualTo("yours for 90 minutes");
        assertThat(desk.cardOf("sam", "desk")).as("at once").isEqualTo("busy");
        desk.restart();
        quietMinute();
        assertThat(desk.cardOf("sam", "desk")).isEqualTo("busy");
        desk.says("guest", "mine", "release", "yes");
        clock.pass(Duration.ofSeconds(5));
        desk.program.house().cards().look();
        assertThat(desk.cardOf("sam", "desk")).isEqualTo("free");
        desk.says("guest", "mine", "minutes", "30");
        clock.pass(Duration.ofMinutes(31));
        desk.program.house().cards().look();
        assertThat(desk.cardOf("sam", "desk")).as("it ends by itself").isEqualTo("free");
        assertThatThrownBy(() -> desk.says("guest", "mine", "minutes", "0")).hasMessageContaining("from a minute to a month");
        assertThatThrownBy(() -> desk.says("guest", "mine", "card", "7")).hasMessageContaining("no card '7'");
    }

    private void quietMinute() {
        desk.program.house().cards().look();
        clock.pass(Duration.ofSeconds(61));
        desk.program.house().cards().look();
    }

    @Test
    void no_secret_is_left_where_others_can_read_it() throws Exception {
        var words = desk.makeHouse();
        kidAsksAndIsLetIn();
        try (var files = Files.walk(dir)) {
            for (var f : files.filter(Files::isRegularFile).toList()) {
                var text = Files.readString(f);
                assertThat(text).as(f.toString()).doesNotContain("\"2468\"", "\"1111\"", Trial.PASSPHRASE, words.substring(0, 20));
                if (text.contains("privateKey") || f.toString().contains("secret") || f.toString().contains("pin") || f.endsWith("nats-key")) assertThat(Files.getPosixFilePermissions(f)).as(f.toString()).hasSize(2);
            }
        }
    }

    private com.fasterxml.jackson.databind.JsonNode agent(String name, String method, String params) {
        var mcp = new Mcp(name, (what, args) -> {
            try { return desk.ask.answer("sam", what, args); } catch (RuntimeException | java.io.IOException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); }
        });
        return mcp.answer("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"" + method + "\",\"params\":" + params + "}");
    }

    private String asks(String tool) { return agent("claude", "tools/call", "{\"name\":\"" + tool + "\",\"arguments\":{}}").path("result").path("content").get(0).path("text").asText(); }

    @Test
    void an_agent_has_a_name_of_its_own_sees_what_it_may_use_and_changes_nothing() throws Exception {
        desk.makeHouse();
        desk.says("sam", "share", "card", "0", "pin", "2468");
        assertThat(asks("house_status")).contains("does not know 'claude'");
        assertThat(desk.change("sam", "2468", "program-add", "name", "claude").toString()).contains("a program on desk", "may use nothing until you allow it");
        assertThat(asks("what_may_i_do")).isEqualTo("nothing yet\n");
        assertThat(agent("claude", "initialize", "{\"protocolVersion\":\"2025-03-26\"}").path("result").path("protocolVersion").asText()).isEqualTo("2025-03-26");
        var tools = new java.util.ArrayList<String>();
        agent("claude", "tools/list", "{}").path("result").path("tools").forEach(t -> tools.add(t.path("name").asText()));
        assertThat(tools).containsExactly("house_status", "house_updates", "my_proposals", "what_may_i_do", "ask_model", "ask_program", "propose_access", "propose_change");
        assertThat(agent("claude", "tools/call", "{\"name\":\"my_proposals\",\"arguments\":{}}").path("result").path("content").get(0).path("text").asText()).isEqualTo("you proposed nothing in the last week");
        assertThat(agent("claude", "tools/call", "{\"name\":\"ask_program\",\"arguments\":{\"program\":\"library\",\"text\":\"hello\"}}").path("result").path("content").get(0).path("text").asText())
            .isEqualTo("no program 'library' of the house is answering now");
        assertThat(asks("house_updates")).as("it may not ask the machines themselves yet").isEqualTo("no machine may be asked that\n");
        desk.change("sam", "2468", "allow", "who", "claude", "what", "models", "tokens", "5000");
        assertThat(asks("what_may_i_do")).contains("claude may use any model of the house, 5,000 tokens a day").doesNotContain("sam");
        assertThat(asks("house_status")).contains("desk (here)");
        for (var what : java.util.List.of("plan", "sign", "mine", "pin", "share", "hello", "people", "house-create")) {
            assertThatThrownBy(() -> desk.says("sam", what, "as", "claude", "change", "allow", "who", "claude", "what", "everything", "pin", "2468")).as(what).hasMessage("a program can look, ask and propose");
        }
        // It proposes what a person could do, and nothing is done by proposing: its person reads it, in the house's words.
        var proposed = agent("claude", "tools/call", "{\"name\":\"propose_change\",\"arguments\":{\"change\":\"restart\",\"machine\":\"desk\"}}");
        assertThat(proposed.path("result").path("content").get(0).path("text").asText()).startsWith("proposed. Your person sees it");
        assertThat(desk.says("sam", "proposals").path("proposals").get(0).path("says").asText()).isEqualTo("start desk again");
        assertThat(agent("claude", "tools/call", "{\"name\":\"propose_change\",\"arguments\":{\"change\":\"machine-in\",\"name\":\"x\"}}").path("result").path("content").get(0).path("text").asText()).startsWith("a program can propose: ");
        assertThat(agent("claude", "tools/call", "{\"name\":\"propose_access\",\"arguments\":{\"change\":\"restart\",\"machine\":\"desk\",\"who\":\"claude\",\"what\":\"cards\"}}").path("result").path("content").get(0).path("text").asText())
            .as("the tool for a grant proposes a grant, whatever is sent with it").startsWith("proposed.");
        assertThat(desk.says("sam", "proposals").path("proposals").get(1).path("change").asText()).isEqualTo("allow");
        desk.says("sam", "decline", "number", "1");
        desk.says("sam", "decline", "number", "2");
        assertThat(agent("claude", "tools/call", "{\"name\":\"allow\"}").path("error").path("message").asText()).isEqualTo("there is no such tool");
        assertThat(agent("claude", "resources/list", "{}").path("error").path("code").asInt()).isEqualTo(-32601);
        assertThatThrownBy(() -> desk.says("kid", "status", "as", "claude")).as("somebody else's program is not theirs").hasMessageContaining("does not know");
        desk.change("sam", "2468", "put-out", "person", "claude");
        assertThat(asks("what_may_i_do")).isEqualTo("nothing yet\n");
    }

    /** The machine that the house was made on is stolen. There is the paper, and any other machine's copy of the list. */
    @Test
    void the_house_goes_on_from_another_machine_with_the_words_on_the_paper(@TempDir Path other) throws Exception {
        var words = desk.makeHouse();
        kidAsksAndIsLetIn();
        var lostKey = desk.program.house().key().id();
        desk.change("sam", "2468", "program-add", "name", "claude");
        desk.change("sam", "2468", "allow", "who", "everyone", "what", "everything"); // the thief, who had seen the PIN
        var list = desk.says("root", "list").toString();
        try (var fresh = new Trial(other, clock)) {
            String[] args = {"words", words, "passphrase", "another good passphrase", "pin", "9753", "machine", "desk", "given", list};
            assertThatThrownBy(() -> fresh.says("sam", "house-restore", "words", String.join(" ", OwnerSecret.random().asWords()), "passphrase", "another good passphrase", "pin", "9753", "machine", "desk", "given", list)).hasMessage("these are the words of another house");
            assertThatThrownBy(() -> fresh.says("sam", "house-restore", "words", words.replaceFirst("^[a-z]+", "hermod"), "passphrase", "another good passphrase", "pin", "9753", "machine", "desk", "given", list)).hasMessage("word 1 is not one of the list");
            assertThatThrownBy(() -> fresh.says("sam", "list")).hasMessageContaining("that is for root");
            assertThatThrownBy(() -> fresh.says("sam", "house-restore", "words", words, "machine", "kim", "given", list, "look", "yes")).as("nor does this machine take somebody's name").hasMessageStartingWith("there is a 'Kim' in the house already, and not a machine");
            assertThat(fresh.says("sam", "status").path("house").asText()).as("nothing was begun").isEmpty();
            var look = fresh.says("sam", "house-restore", "words", words, "machine", "desk", "given", list, "look", "yes").path("text").asText();
            assertThat(look).contains("the lost desk will never count again", "1. Kim is in the house", "2. Kim is in household", "3. Everyone may use everything").doesNotContain("claude");
            assertThat(fresh.says("sam", "status").path("house").asText()).as("only looked at").isEmpty();
            // Under another name nobody knows which one is lost, and it is said that the lost one still counts.
            var out = "hermod put-out id:" + desk.program.house().key().id().substring(0, 12) + " --lost";
            assertThat(fresh.says("sam", "house-restore", "words", words, "machine", "tank", "given", list, "look", "yes").path("text").asText()).startsWith("no computer of the house is called tank, so none is taken out by this.").endsWith("  desk, with a key of yours: " + out);
            try (var another = new Trial(java.nio.file.Files.createDirectory(other.resolve("another")), clock)) {
                assertThat(another.says("sam", "house-restore", "words", words, "passphrase", "another good passphrase", "pin", "9753", "machine", "tank", "given", list).path("text").asText()).startsWith("the house 'home' goes on from tank\nno computer").endsWith(out);
            }
            var sam = desk.says("sam", "me").path("person").asText();
            var called = desk.program.house().list();
            called.add(called.next(new org.wyrdsekai.hermod.RecordBody.Person(org.wyrdsekai.hermod.SigningKey.generate().publicKey(), "desk"), sam, KeyFile.load(desk.home.state().resolve("people").resolve("sam-key.json")), Duration.ofDays(9), clock.instant()), clock.instant());
            var both = desk.says("root", "list").toString();
            assertThatThrownBy(() -> fresh.says("sam", "house-restore", "words", words, "machine", "desk", "given", both, "look", "yes")).hasMessageContaining("and not a machine").hasMessageEndingWith("The lost desk is not taken out by that, and still counts. Afterwards: " + out);
            args = java.util.stream.Stream.concat(java.util.Arrays.stream(args), java.util.stream.Stream.of("without", "3")).toArray(String[]::new);
            assertThat(fresh.says("sam", "house-restore", args).path("text").asText()).isEqualTo("the house 'home' goes on from desk");
            var h = fresh.program.house();
            assertThat(h.list().isKeyRevoked(lostKey)).isTrue();
            assertThat(h.list().machine(h.key().id(), clock.instant()).good()).isTrue();
            assertThat(fresh.can("sam")).hasSize(2);
            assertThat(fresh.can("sam", "person", "Kim")).as("the others have lost nothing").hasSize(1);
            assertThatThrownBy(() -> fresh.change("sam", "another good passphrase", "group-add", "group", "admins", "person", "Kim")).as("their key is on another computer").hasMessageContaining("the house has not confirmed Kim yet");
            fresh.confirmedBy(KeyFile.load(desk.home.state().resolve("people").resolve("kid-key.json")), "another good passphrase", "confirm", "person", "Kim");
            fresh.change("sam", "another good passphrase", "group-add", "group", "admins", "person", "Kim");
            fresh.change("sam", "9753", "allow", "who", "Kim", "what", "cards");
            // What the thief signed and signs on the stolen machine, the house does not take.
            desk.change("sam", "2468", "allow", "who", "everyone", "what", "models");
            desk.program.house().list().records(clock.instant()).forEach(r -> h.list().add(r, clock.instant()));
            assertThat(fresh.can("sam", "person", "Kim").toString()).doesNotContain("because everyone may");
        }
    }
}
