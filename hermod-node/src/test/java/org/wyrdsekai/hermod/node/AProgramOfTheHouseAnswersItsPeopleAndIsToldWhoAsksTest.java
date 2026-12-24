package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A program of the house answers the people of the house: whoever the house allows says something to it, from a
 * computer or a phone, and it answers. With each thing that is said it is told who says it, by the door that let them
 * in and not by them. It answers for as long as it asks for work, and when it stops it is gone.
 */
class AProgramOfTheHouseAnswersItsPeopleAndIsToldWhoAsksTest {

    @TempDir Path dir;
    private final Trial.Shifting clock = new Trial.Shifting();
    private Trial desk;
    private final AtomicBoolean serves = new AtomicBoolean();
    private final List<JsonNode> asked = new CopyOnWriteArrayList<>();
    private volatile String refusing = "";
    private Thread serving;

    @BeforeEach
    void aHouseWithAPageAndAProgramOfItsOwn() throws Exception {
        desk = new Trial(dir.resolve("desk"), clock);
        desk.program.addressPort = 0;
        desk.makeHouse();
        desk.says("sam", "page", "at", "127.0.0.1:0", "pin", "2468");
        for (var who : List.of(List.of("kid", "Kim", "1111"), List.of("lee", "Lee", "3333"))) {
            desk.says(who.get(0), "hello", "name", who.get(1), "pin", who.get(2));
            desk.change("sam", "2468", "let-in", "name", who.get(1));
        }
        desk.change("sam", Trial.PASSPHRASE, "program-add", "name", "library", "house", "yes");
        desk.change("sam", "2468", "program-add", "name", "helper");
        clock.pass(Duration.ofMinutes(1)); // a door takes nothing in its first half minute
    }

    @AfterEach
    void stop() throws Exception {
        stopServing();
        if (desk != null) desk.close();
    }

    /** The program as it would run: it asks for something to answer, answers it, and asks again. */
    private void serve() {
        serves.set(true);
        serving = new Thread(() -> {
            while (serves.get()) {
                try {
                    var q = desk.says("library", "serve").path("question");
                    if (q.isMissingNode()) continue;
                    asked.add(q);
                    if (!refusing.isEmpty()) desk.says("library", "answer", "id", q.path("id").asText(), "failed", refusing);
                    else if (q.has("frame")) desk.says("library", "answer", "id", q.path("id").asText(), "page", "<p>its own page, after " + q.path("frame").asText() + "</p>");
                    else if (q.path("text").asText().equals("show me")) desk.says("library", "answer", "id", q.path("id").asText(), "text", "here it is", "page", "<p>its own page</p>");
                    else desk.says("library", "answer", "id", q.path("id").asText(), "text", "you said: " + q.path("text").asText());
                } catch (Exception e) {
                    if (serves.get()) throw new IllegalStateException(e);
                }
            }
        }, "a-program-serves");
        serving.setDaemon(true);
        serving.start();
    }

    private void stopServing() throws Exception {
        if (!serves.getAndSet(false)) return;
        desk.says("library", "serve", "stop", "");
        serving.join(30_000);
    }

    private static void soon(String what, Callable<Boolean> is) throws Exception {
        for (int i = 0; i < 250 && !is.call(); i++) Thread.sleep(40);
        assertThat(is.call()).as(what).isTrue();
    }

    private List<String> services(String user) throws Exception {
        var all = new ArrayList<String>();
        desk.says(user, "status").path("machines").get(0).path("offers").forEach(o -> { if (o.path("kind").asText().equals("service")) all.add(o.path("what").asText()); });
        return all;
    }

    private PretendPhone phoneOf(String user, String pin, String name) throws Exception {
        var phone = new PretendPhone(desk, clock);
        var shown = desk.says(user, "pair");
        phone.scan(shown.path("url").asText().replaceFirst(".*#", "").replaceFirst("\\..*", ""), name);
        var p = desk.says(user, "paired", "pairing", shown.path("pairing").asText());
        desk.says(user, "sign", "plan", p.path("plan").asText(), p.path("needs").asText(), pin);
        return phone;
    }

    @Test
    void whoever_the_house_allows_talks_with_it_from_a_computer_and_a_phone_and_it_is_told_who_and_with_which_key() throws Exception {
        assertThatThrownBy(() -> desk.says("kid", "say", "program", "library", "text", "hello")).hasMessage("no program 'library' of the house is answering now");
        serve();
        soon("it is offered while it asks for work", () -> desk.program.serving().answers("library"));
        soon("and the owner of the house sees it", () -> services("sam").contains("program library"));

        // Nobody talks with it whom the house has not allowed, and their phone is not shown that it is there.
        var phone = phoneOf("kid", "1111", "Kim's phone");
        assertThat(phone.says("status").toString()).doesNotContain("program library");
        assertThatThrownBy(() -> desk.says("kid", "say", "program", "library", "text", "hello")).hasMessage("you may not ask that of desk");
        assertThatThrownBy(() -> phone.says("say", "program", "library", "text", "hello")).hasMessage("you may not ask that of desk");
        assertThat(desk.change("sam", "2468", "allow", "who", "Kim", "what", "program:library").get(0)).startsWith("Kim may talk with library, a program of the house, until ");
        assertThat(phone.says("status").toString()).contains("program library");

        var kim = desk.says("kid", "me").path("person").asText();
        var said = desk.says("kid", "say", "program", "library", "text", "hello");
        assertThat(said.path("text").asText()).isEqualTo("you said: hello");
        assertThat(said.path("program").asText()).isEqualTo("library");
        assertThat(asked).hasSize(1);
        assertThat(asked.get(0).path("person").asText()).as("who asks, as the door knows them").isEqualTo(kim);
        assertThat(asked.get(0).path("key").asText()).as("and which of their keys signed: here the one on this computer").isEqualTo(kim);
        assertThat(asked.get(0).path("machine").asText()).isEqualTo(desk.program.house().key().id());
        // What is sent with the question says nothing about who asks: it is not even passed on.
        desk.says("kid", "say", "program", "library", "text", "hello", "person", "somebody else", "key", "another");
        assertThat(asked.get(1).path("person").asText()).isEqualTo(kim);

        // From Kim's phone it is Kim, with the phone's key.
        phone.signed.clear();
        assertThat(phone.says("say", "program", "library", "text", "from the phone").path("text").asText()).isEqualTo("you said: from the phone");
        assertThat(asked.get(2).path("person").asText()).isEqualTo(kim);
        assertThat(asked.get(2).path("key").asText()).isEqualTo(phone.key.id());
        assertThat(phone.signed).as("the phone signed the request that its question became").isNotEmpty();

        // Lee was not allowed. And Kim, put out of the house, is refused whatever was given.
        assertThatThrownBy(() -> desk.says("lee", "say", "program", "library", "text", "hello")).hasMessage("you may not ask that of desk");
        desk.change("sam", "2468", "put-out", "person", "Kim");
        assertThatThrownBy(() -> phone.says("say", "program", "library", "text", "again")).hasMessageContaining("the house does not know this phone any more");
        assertThat(asked).hasSize(3);
    }

    @Test
    void another_program_asks_it_as_itself_and_a_grant_taken_back_ends_it() throws Exception {
        serve();
        soon("it is offered", () -> desk.program.serving().answers("library"));
        assertThatThrownBy(() -> desk.says("sam", "say", "as", "helper", "program", "library", "text", "a run, please")).hasMessage("you may not ask that of desk");
        desk.change("sam", "2468", "allow", "who", "helper", "what", "program:library", "for", "3d");
        assertThat(desk.says("sam", "say", "as", "helper", "program", "library", "text", "a run, please").path("text").asText()).isEqualTo("you said: a run, please");
        assertThat(asked.get(0).path("person").asText()).as("it is the program that asks, and not the person whose it is").isEqualTo(desk.says("sam", "me", "as", "helper").path("person").asText());
        var grant = desk.program.house().list().records(clock.instant()).stream().filter(r -> r.type().equals("grant") && r.toString().contains("program library")).reduce((a, b) -> b).orElseThrow().id().substring(0, 8);
        desk.change("sam", "2468", "stop", "id", grant);
        assertThatThrownBy(() -> desk.says("sam", "say", "as", "helper", "program", "library", "text", "again")).hasMessage("you may not ask that of desk");
    }

    @Test
    void it_answers_with_words_or_a_page_of_its_own_and_is_told_what_its_page_says() throws Exception {
        serve();
        soon("it is offered", () -> desk.program.serving().answers("library"));
        var both = desk.says("sam", "say", "program", "library", "text", "show me");
        assertThat(both.path("text").asText()).isEqualTo("here it is");
        assertThat(both.path("page").asText()).isEqualTo("<p>its own page</p>");
        // What its own page says comes to it as that, apart from what a person typed.
        var after = desk.says("sam", "say", "program", "library", "frame", "{\"open\":3}");
        assertThat(after.has("text")).isFalse();
        assertThat(after.path("page").asText()).isEqualTo("<p>its own page, after {\"open\":3}</p>");
        assertThat(asked.get(1).has("text")).isFalse();
        assertThat(asked.get(1).path("frame").asText()).isEqualTo("{\"open\":3}");
        assertThatThrownBy(() -> desk.says("sam", "say", "program", "library")).hasMessage("there is nothing said");
        // What it will not answer, it says in its own words, and they are told as its words.
        refusing = "not for you";
        assertThatThrownBy(() -> desk.says("sam", "say", "program", "library", "text", "hello")).hasMessageContaining("the program says: not for you");
    }

    @Test
    void it_answers_for_as_long_as_it_asks_for_work_and_no_longer() throws Exception {
        serve();
        soon("it is offered", () -> services("sam").contains("program library"));
        stopServing();
        assertThat(services("sam")).as("it said that it stops").doesNotContain("program library");
        assertThatThrownBy(() -> desk.says("sam", "say", "program", "library", "text", "hello")).hasMessage("no program 'library' of the house is answering now");
        // One that only stops asking is gone after a minute.
        assertThat(desk.says("library", "serve").path("serving").asBoolean()).isTrue();
        assertThat(services("sam")).contains("program library");
        clock.pass(Duration.ofSeconds(61));
        desk.program.serving().look();
        assertThat(services("sam")).doesNotContain("program library");

        // Only a program of the house answers: it has an account to itself. Not a person, and not a program of somebody's.
        assertThatThrownBy(() -> desk.says("sam", "serve")).hasMessageContaining("does not know 'serve'");
        assertThatThrownBy(() -> desk.says("sam", "serve", "as", "helper")).hasMessage("a program can look, ask and propose");
        assertThatThrownBy(() -> desk.says("sam", "answer", "as", "helper", "id", "x", "text", "y")).hasMessage("a program can look, ask and propose");
    }
}
