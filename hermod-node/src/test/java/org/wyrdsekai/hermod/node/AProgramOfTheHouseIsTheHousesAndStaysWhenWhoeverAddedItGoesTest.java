package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A program can be the house's and nobody's: let in with the house's own key, in an account of its own on its machine.
 * It stays when whoever added it goes, what it proposes waits for whoever could sign it, and on another machine it is the
 * same program again by what the house has on paper. A program of somebody's is theirs, and goes with them.
 */
class AProgramOfTheHouseIsTheHousesAndStaysWhenWhoeverAddedItGoesTest {

    @TempDir Path dir;
    private final Trial.Shifting clock = new Trial.Shifting();
    private PretendSwap swap;
    private Trial desk;
    private String words;

    @BeforeEach
    void aHouseWithAModelAndAPage() throws Exception {
        swap = new PretendSwap();
        desk = new Trial(dir.resolve("desk"), clock);
        desk.program.addressPort = 0;
        desk.swap = swap;
        words = desk.makeHouse();
        desk.says("sam", "share-models", "url", swap.url(), "card", "0", "pin", "2468");
        desk.says("sam", "page", "at", "127.0.0.1:0", "pin", "2468");
        for (var who : List.of(List.of("kid", "Kim", "1111"), List.of("lee", "Lee", "3333"), List.of("robin", "Robin", "4444"))) {
            desk.says(who.get(0), "hello", "name", who.get(1), "pin", who.get(2));
            desk.change("sam", "2468", "let-in", "name", who.get(1));
        }
        for (int i = 0; i < 14; i++) { clock.pass(Duration.ofSeconds(5)); desk.program.house().cards().look(); } // a card is lent once it was quiet for a minute
    }

    @AfterEach
    void stop() {
        if (desk != null) desk.close();
        swap.close();
    }

    private String asks(Trial at, String... as) throws Exception {
        var a = new ArrayList<>(List.of("prompt", "hello"));
        a.addAll(List.of(as));
        for (int i = 0; ; i++) { // the model is there a moment after the card was seen to be quiet
            try { return at.says(as.length == 0 ? "library" : "kid", "ask", a.toArray(String[]::new)).path("text").asText(); }
            catch (IllegalArgumentException e) { if (i > 100 || !e.getMessage().contains("now")) throw e; Thread.sleep(50); }
        }
    }

    @Test
    void it_is_let_in_with_the_houses_key_and_asks_as_itself_from_an_account_of_its_own() throws Exception {
        assertThatThrownBy(() -> desk.change("sam", "2468", "program-add", "name", "library", "house", "yes")).as("the PIN of whoever asks is not the word of the house").hasMessage("that is not the passphrase");
        assertThat(desk.change("sam", Trial.PASSPHRASE, "program-add", "name", "library", "house", "yes")).containsExactly(
            "library will be in the house as a program of the house, on desk in the account 'library' there, and may use nothing until somebody allows it",
            "Its key follows from the house's words, and so does what locks its copies");
        var id = desk.says("library", "me").path("person").asText();
        var known = desk.program.house().list().person(id, clock.instant());
        assertThat(known.good()).isTrue();
        assertThat(known.record().signerId()).as("the house itself let it in").isEqualTo(desk.program.house().list().houseId());
        assertThat(known.body().livesOn()).as("and it counts on this machine and on no other").isEqualTo(desk.program.house().key().id());
        assertThat(id).as("its key is the one that follows from the house's paper and its name").isEqualTo(OwnerSecret.fromWords(words).programKey("Library").id());

        // Whatever asks from its account is the program. What changes the house, or is a person's alone, it cannot ask at all.
        assertThat(desk.says("library", "status").path("house").asText()).isEqualTo("home");
        assertThat(desk.says("library", "can").path("lines")).isEmpty();
        assertThatThrownBy(() -> desk.says("library", "ask", "prompt", "hello")).hasMessage("there is no model in the house now that you may use");
        for (var no : List.of("page", "plan", "sign", "people", "share", "pair", "phones", "pin", "share-rooms", "program-take")) {
            assertThatThrownBy(() -> desk.says("library", no, "change", "allow", "who", "everyone", "what", "everything", "at", "127.0.0.1:0")).as(no).hasMessageContaining(no.equals("program-take") ? "that is for root" : "a program can look, ask and propose");
        }
        // Its key for the address comes to it in its own account, where nobody else is.
        var key = desk.says("library", "program-key").path("key").asText();
        assertThat(desk.ask.whose(key)).contains("library");
        assertThatThrownBy(() -> desk.says("sam", "status", "as", "library")).as("nobody is it by saying so").hasMessageContaining("the house does not know 'library' on this machine");

        // A name is one thing in a house.
        assertThatThrownBy(() -> desk.change("sam", Trial.PASSPHRASE, "program-add", "name", "Kim", "house", "yes")).hasMessage("there is a 'Kim' in the house already");
        assertThatThrownBy(() -> desk.change("sam", "2468", "program-add", "name", "library")).hasMessage("there is a 'library' in the house already; choose another name, such as 'library-2'");
        assertThatThrownBy(() -> desk.change("sam", Trial.PASSPHRASE, "program-add", "name", "reader", "house", "yes", "account", "kid")).hasMessage("the account 'kid' on this machine is somebody's already");
        assertThatThrownBy(() -> desk.change("sam", Trial.PASSPHRASE, "program-add", "name", "reader", "house", "yes", "account", "Not A User")).hasMessageContaining("a user name of its machine");
    }

    @Test
    void it_stays_when_whoever_added_it_is_put_out_and_a_program_of_theirs_goes_with_them() throws Exception {
        desk.change("sam", Trial.PASSPHRASE, "group-add", "group", "admins", "person", "Kim");
        // Kim adds both: one for the house, with the house's passphrase, and one of her own, with her PIN.
        desk.change("kid", Trial.PASSPHRASE, "program-add", "name", "library", "house", "yes");
        desk.change("kid", "1111", "program-add", "name", "helper");
        desk.change("sam", "2468", "allow", "who", "everyone", "what", "models");
        assertThat(asks(desk)).isEqualTo("you said: hello");
        assertThat(asks(desk, "as", "helper")).isEqualTo("you said: hello");
        var list = desk.program.house().list();
        var library = desk.says("library", "me").path("person").asText();
        var helper = desk.says("kid", "me", "as", "helper").path("person").asText();

        desk.change("sam", Trial.PASSPHRASE, "put-out", "person", "Kim"); // the house itself had let her in, as it does whoever manages
        assertThat(list.person(helper, clock.instant()).good()).as("what Kim let in went with her").isFalse();
        assertThat(list.person(library, clock.instant()).good()).as("what the house let in is the house's").isTrue();
        assertThat(asks(desk)).isEqualTo("you said: hello");
    }

    @Test
    void what_it_proposes_waits_for_whoever_could_sign_it_and_an_admin_who_did_not_add_it_signs_on_a_phone() throws Exception {
        desk.change("sam", Trial.PASSPHRASE, "program-add", "name", "library", "house", "yes");
        desk.change("sam", Trial.PASSPHRASE, "group-add", "group", "admins", "person", "Lee");
        clock.pass(Duration.ofMinutes(1));
        var phone = new PretendPhone(desk, clock);
        var shown = desk.says("lee", "pair");
        phone.scan(shown.path("url").asText().replaceFirst(".*#", "").replaceFirst("\\..*", ""), "Lee's phone");
        var paired = desk.says("lee", "paired", "pairing", shown.path("pairing").asText());
        desk.says("lee", "sign", "plan", paired.path("plan").asText(), paired.path("needs").asText(), "3333");

        assertThat(desk.says("library", "propose", "who", "library", "what", "models", "tokens", "5000").path("text").asText()).startsWith("proposed. Whoever could do that sees it");
        // It waits for whoever could give it: the admins, at this machine and on their phones. Not for anybody else.
        for (var who : List.of("sam", "lee")) {
            var waits = desk.says(who, "proposals").path("proposals");
            assertThat(waits).as(who).hasSize(1);
            assertThat(waits.get(0).path("program").asText()).isEqualTo("library");
            assertThat(waits.get(0).path("says").asText()).startsWith("Library may use any model of the house, 5,000 tokens a day, until ");
        }
        assertThat(desk.says("robin", "proposals").path("proposals")).isEmpty();
        assertThat(desk.says("kid", "proposals").path("proposals")).isEmpty();
        assertThatThrownBy(() -> desk.says("robin", "decline", "number", "1")).hasMessage("there is no proposal 1");
        var onThePhone = phone.says("proposals").path("proposals");
        assertThat(onThePhone).hasSize(1);
        assertThat(onThePhone.get(0).path("machine").asText()).isEqualTo("desk");

        // Lee, who did not add it, reads what it would be and signs on the phone; then it is done with.
        var said = phone.change("allow", "who", "library", "what", "models", "tokens", "5000");
        assertThat(said.get(0)).startsWith("Library may use any model of the house, 5,000 tokens a day, until ");
        phone.says("decline", "machine", "desk", "number", onThePhone.get(0).path("number").asText());
        assertThat(desk.says("sam", "proposals").path("proposals")).isEmpty();
        assertThat(asks(desk)).isEqualTo("you said: hello");
        var grant = desk.program.house().list().records(clock.instant()).stream().filter(r -> r.type().equals("grant")).reduce((a, b) -> b).orElseThrow();
        assertThat(grant.signerId()).as("signed with Lee's phone").isEqualTo(phone.key.id());

        // What is somebody's own to give, no program proposes for them.
        assertThatThrownBy(() -> desk.says("library", "propose", "who", "library", "what", "folder:0123456789abcdef")).hasMessageContaining("a folder is given by its owner");
    }

    @Test
    void on_another_machine_it_is_the_same_program_by_what_the_house_has_on_paper(@TempDir Path other) throws Exception {
        desk.change("sam", Trial.PASSPHRASE, "program-add", "name", "library", "house", "yes");
        desk.change("sam", "2468", "allow", "who", "library", "what", "models", "tokens", "5000");
        var was = desk.says("library", "me").path("person").asText();
        var locked = Files.readString(desk.home.state().resolve("people/library-storage-key")).strip();
        var list = desk.says("root", "list").toString();
        // Its machine is gone. The house goes on from another, with the words on the paper and a copy of the list.
        try (var fresh = new Trial(other, clock)) {
            fresh.says("sam", "house-restore", "words", words, "passphrase", "another good passphrase", "pin", "9753", "machine", "desk", "given", list);
            assertThatThrownBy(() -> fresh.says("library", "me")).hasMessageContaining("the house does not know you on this machine yet");
            assertThat(fresh.program.house().list().person(was, clock.instant()).good()).as("it lived on the machine that is gone").isFalse();
            assertThat(fresh.change("sam", "another good passphrase", "program-add", "name", "library", "house", "yes").get(0))
                .isEqualTo("library, a program of the house whose machine is in the house no more, will live on desk in the account 'library' there, with everything that it might before");
            assertThat(fresh.says("library", "me").path("person").asText()).as("the same program: its key follows from the paper").isEqualTo(was);
            assertThat(fresh.can("library")).as("so what was given to it is still its own").hasSize(1).first().asString().startsWith("library may use any model of the house, 5,000 tokens a day");
            assertThat(Files.readString(fresh.home.state().resolve("people/library-storage-key")).strip()).as("and what locks its copies is what locked them").isEqualTo(locked);
        }
    }

    @Test
    void it_moves_to_another_machine_of_the_house_and_counts_only_there() throws Exception {
        try (var tank = new Trial(dir.resolve("tank"), clock)) {
            var keys = tank.says("root", "keys", "machine", "tank");
            var in = desk.says("sam", "plan", "change", "machine-in", "name", "tank", "key", keys.path("key").asText(), "natsKey", keys.path("natsKey").asText(), "host", "tank");
            tank.says("root", "join", "given", desk.says("sam", "sign", "plan", in.path("plan").asText(), "passphrase", Trial.PASSPHRASE).path("given").toString());
            desk.change("sam", Trial.PASSPHRASE, "program-add", "name", "library", "house", "yes");
            var was = desk.says("library", "me").path("person").asText();

            var plan = desk.says("sam", "plan", "change", "program-add", "name", "library", "house", "yes", "machine", "tank", "account", "books");
            assertThat(plan.path("says").get(0).asText()).isEqualTo("library, a program of the house, will live on tank from now on, in the account 'books' there, with everything that it may. On desk it counts no more");
            var given = desk.says("sam", "sign", "plan", plan.path("plan").asText(), "passphrase", Trial.PASSPHRASE).path("given");
            assertThat(given.path("machine").asText()).isEqualTo("tank");
            // Its key is handed to the machine that it lives on, which takes it only once the house has said so.
            assertThatThrownBy(() -> tank.says("sam", "program-take", "given", given.toString())).hasMessageContaining("that is for root");
            assertThatThrownBy(() -> tank.says("root", "program-take", "given", given.toString())).hasMessageContaining("the house has not said that this program lives on this machine");
            tank.says("root", "hear", "given", desk.says("sam", "news").toString());
            assertThat(tank.says("root", "program-take", "given", given.toString()).path("text").asText()).isEqualTo("library lives here now, in the account 'books'");
            assertThat(tank.says("books", "me").path("person").asText()).isEqualTo(was);
            assertThat(tank.program.house().list().person(was, clock.instant()).body().livesOn()).isEqualTo(tank.program.house().key().id());
            assertThat(desk.program.house().list().person(was, clock.instant()).body().livesOn()).as("the house has one word for where it lives").isEqualTo(tank.program.house().key().id());
        }
    }
}
