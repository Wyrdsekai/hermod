package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A phone lends the model that it has, through the machine that serves it the page. The model is its person's: they
 * ask it without anybody's leave but the house's for its models, others ask it once that person has given it to them,
 * and what the house allows does not open it. When the phone stops, the model is gone.
 */
class APhoneLendsItsOwnModelAndOnlyItsPersonSaysWhoMayAskItTest {

    @TempDir Path dir;
    private final Trial.Shifting clock = new Trial.Shifting();
    private Trial desk;
    private PretendPhone phone;
    private final AtomicBoolean lends = new AtomicBoolean();
    private final AtomicInteger answered = new AtomicInteger();
    private volatile String failing = "";
    private Thread lending;

    @BeforeEach
    void aHouseWithAPageAndThreePeople() throws Exception {
        desk = new Trial(dir.resolve("desk"), clock);
        desk.program.addressPort = 0;
        desk.makeHouse();
        desk.says("sam", "page", "at", "127.0.0.1:0", "pin", "2468");
        desk.says("kid", "hello", "name", "Kim", "pin", "1111");
        desk.change("sam", "2468", "let-in", "name", "Kim");
        desk.says("lee", "hello", "name", "Lee", "pin", "3333");
        desk.change("sam", "2468", "let-in", "name", "Lee");
        clock.pass(Duration.ofMinutes(1)); // a door takes nothing in its first half minute
        phone = new PretendPhone(desk, clock);
        var shown = desk.says("kid", "pair");
        phone.scan(shown.path("url").asText().replaceFirst(".*#", "").replaceFirst("\\..*", ""), "Kim's blue phone");
        var p = desk.says("kid", "paired", "pairing", shown.path("pairing").asText());
        desk.says("kid", "sign", "plan", p.path("plan").asText(), p.path("needs").asText(), "1111");
    }

    @AfterEach
    void stop() throws Exception {
        stopLending();
        if (desk != null) desk.close();
    }

    /** The phone as its app would: it asks for work for as long as lending is switched on, and answers what it is given. */
    private void lend() {
        lends.set(true);
        lending = new Thread(() -> {
            while (lends.get()) {
                try {
                    var work = phone.says("lend", "model", "small-phone");
                    if (!work.has("job")) continue;
                    answered.incrementAndGet();
                    if (!failing.isEmpty()) phone.says("lent", "job", work.path("job").asText(), "failed", failing);
                    else phone.says("lent", "job", work.path("job").asText(), "text", "the phone says: " + work.path("prompt").asText() + (work.path("system").asText().isEmpty() ? "" : " (" + work.path("system").asText() + ")"), "tokens", "12");
                } catch (Exception e) {
                    if (lends.get()) throw new IllegalStateException(e);
                }
            }
        }, "pretend-phone-lends");
        lending.setDaemon(true);
        lending.start();
    }

    private void stopLending() throws Exception {
        if (!lends.getAndSet(false)) return;
        phone.says("lend", "model", "small-phone", "stop", "");
        lending.join(20_000);
    }

    private static void soon(String what, Callable<Boolean> is) throws Exception {
        for (int i = 0; i < 250 && !is.call(); i++) Thread.sleep(40);
        assertThat(is.call()).as(what).isTrue();
    }

    private List<String> models(String user) throws Exception {
        var all = new ArrayList<String>();
        // What a machine lends is heard from its announcements, this machine's own too.
        desk.says(user, "status").path("machines").get(0).path("offers").forEach(o -> { if (o.path("kind").asText().equals("model")) all.add(o.path("what").asText() + ": " + o.path("state").asText()); });
        return all;
    }

    private String ask(String user, String... more) throws Exception {
        var a = new ArrayList<>(List.of("prompt", "hello"));
        a.addAll(List.of(more));
        return desk.says(user, "ask", a.toArray(String[]::new)).path("text").asText();
    }

    @Test
    void its_person_asks_it_and_others_only_once_that_person_has_given_it_to_them() throws Exception {
        desk.change("sam", "2468", "allow", "who", "everyone", "what", "models");
        assertThatThrownBy(() -> ask("kid")).hasMessage("there is no model in the house now that you may use");
        lend();
        soon("the house hears of the phone's model", () -> models("kid").contains("small-phone, on Kim's phone: free"));

        // It is Kim's: shown to Kim, asked by Kim, and neither by anybody else, whatever the house allows for its models.
        assertThat(models("lee")).isEmpty();
        assertThat(models("sam")).as("the owner of the house, at the machine that lends for the phone").isEmpty();
        assertThat(desk.says("lee", "models").path("models")).isEmpty();
        assertThat(ask("kid", "model", "small-phone")).isEqualTo("the phone says: hello");
        assertThat(ask("kid", "system", "be brief")).as("whichever is free: there is no other").isEqualTo("the phone says: hello (be brief)");
        assertThatThrownBy(() -> ask("lee", "model", "small-phone")).hasMessageStartingWith("there is no model 'small-phone' in the house now that you may use");
        assertThatThrownBy(() -> ask("sam")).hasMessage("there is no model in the house now that you may use");
        assertThat(answered.get()).as("nothing but Kim's two questions reached the phone").isEqualTo(2);

        // Nobody gives it for Kim: not the owner of the house, and not Lee to themselves.
        var digits = phone.key.id().substring(0, 16);
        assertThatThrownBy(() -> desk.change("sam", "2468", "allow", "who", "Lee", "what", "phone:" + digits)).hasMessage("you have no phone '" + digits + "': hermod phones");
        assertThatThrownBy(() -> desk.change("lee", "3333", "allow", "who", "Lee", "what", "phone:" + digits)).hasMessage("you have no phone '" + digits + "': hermod phones");
        // Kim does, from the phone, and reads first what that says.
        var said = phone.change("allow", "who", "Lee", "what", "phone:" + digits, "for", "3d");
        assertThat(said).hasSize(1);
        assertThat(said.get(0)).startsWith("Lee may ask the model on Kim's phone 'Kim's blue phone', until ");
        assertThat(models("lee")).containsExactly("small-phone, on Kim's phone: free");
        assertThat(ask("lee", "model", "small-phone")).isEqualTo("the phone says: hello");
        assertThat(models("sam")).as("still not the owner of the house").isEmpty();

        // And takes it back.
        String id = null; // among what Kim gave, as the phone lists it
        for (var l : phone.says("gave").path("lines")) if (l.path("text").asText().startsWith("Lee may ask the model on Kim's phone")) id = l.path("id").asText();
        assertThat(id).isNotNull();
        phone.change("stop", "id", id);
        assertThatThrownBy(() -> ask("lee", "model", "small-phone")).hasMessageStartingWith("there is no model 'small-phone' in the house now that you may use");
        assertThat(answered.get()).isEqualTo(3);

        // At a computer Kim gives it by what the phone is called, with the PIN; and only to a person, whole, from now.
        assertThat(desk.change("kid", "1111", "allow", "who", "Lee", "what", "phone:kim's blue phone").get(0)).startsWith("Lee may ask the model on Kim's phone 'Kim's blue phone', until ");
        assertThat(ask("lee", "model", "small-phone")).isEqualTo("the phone says: hello");
        assertThatThrownBy(() -> desk.change("kid", "1111", "allow", "who", "household", "what", "phone:" + digits)).hasMessage("a phone's model is given to one person: say whom");
        assertThatThrownBy(() -> desk.change("kid", "1111", "allow", "who", "Lee", "what", "phone:" + digits, "tokens", "100")).hasMessage("a phone's model is given from now: only for how long can be said with it");
        assertThatThrownBy(() -> desk.change("kid", "1111", "allow", "who", "Kim", "what", "phone:" + digits)).hasMessage("it is yours already");
        desk.change("sam", "2468", "program-add", "name", "library");
        assertThatThrownBy(() -> desk.says("sam", "propose", "as", "library", "who", "Lee", "what", "phone:" + digits)).hasMessageContaining("a phone's model is given by its person, and by nobody for them");
    }

    @Test
    void what_the_house_allows_for_its_models_still_holds_for_a_phones() throws Exception {
        lend();
        soon("the phone lends", () -> desk.program.phoneModels().lending() == 1);
        // Kim's own phone, and yet: this machine lends for it, and its owner has given Kim no model of the house.
        assertThatThrownBy(() -> ask("kid", "model", "small-phone")).hasMessageStartingWith("there is no model 'small-phone' in the house now that you may use");
        assertThat(desk.says("kid", "models").path("models")).isEmpty();
        desk.change("sam", "2468", "allow", "who", "Kim", "what", "models", "tokens", "100");
        assertThat(ask("kid", "model", "small-phone", "tokens", "60")).isEqualTo("the phone says: hello");
        assertThat(ask("kid", "model", "small-phone", "tokens", "60")).as("12 were used of the hundred, and not 60").isEqualTo("the phone says: hello");
        assertThatThrownBy(() -> ask("kid", "model", "small-phone", "tokens", "80")).hasMessageContaining("76 tokens are left");
    }

    @Test
    void when_the_phone_cannot_answer_or_stops_whoever_asked_is_told() throws Exception {
        desk.change("sam", "2468", "allow", "who", "Kim", "what", "models");
        lend();
        soon("the house hears of the phone's model", () -> models("kid").contains("small-phone, on Kim's phone: free"));
        failing = "the model is not ready";
        assertThatThrownBy(() -> ask("kid", "model", "small-phone")).hasMessageContaining("the phone could not answer: the model is not ready");
        failing = "";
        assertThat(ask("kid", "model", "small-phone")).isEqualTo("the phone says: hello");

        stopLending();
        assertThat(models("kid")).as("gone at once").isEmpty();
        assertThatThrownBy(() -> ask("kid", "model", "small-phone")).hasMessageStartingWith("there is no model 'small-phone' in the house now that you may use");
        assertThat(desk.program.phoneModels().lending()).isZero();
    }

    @Test
    void nothing_of_what_was_asked_or_answered_is_kept_on_the_machine_that_lends_for_the_phone() throws Exception {
        desk.change("sam", "2468", "allow", "who", "Kim", "what", "models");
        lend();
        soon("the house hears of the phone's model", () -> models("kid").contains("small-phone, on Kim's phone: free"));
        assertThat(desk.says("kid", "ask", "prompt", "a secret question of Kim's", "model", "small-phone").path("text").asText()).isEqualTo("the phone says: a secret question of Kim's");
        stopLending();
        desk.close();
        desk = null;
        try (var files = Files.walk(dir)) {
            for (var f : files.filter(Files::isRegularFile).toList()) {
                var text = new String(Files.readAllBytes(f), java.nio.charset.StandardCharsets.ISO_8859_1);
                assertThat(text).as(dir.relativize(f).toString()).doesNotContain("secret question").doesNotContain("the phone says");
            }
        }
    }

    @Test
    void a_program_that_was_given_a_phones_model_asks_it_plainly_and_is_not_shown_it_where_it_cannot() throws Exception {
        desk.change("sam", "2468", "allow", "who", "everyone", "what", "models");
        desk.change("sam", "2468", "program-add", "name", "helper"); // a program of sam's, who may let people in
        lend();
        soon("the house hears of the phone's model", () -> models("kid").contains("small-phone, on Kim's phone: free"));
        // A program is somebody of its own: it is given the phone's model by Kim like anybody else.
        assertThat(desk.says("sam", "models", "as", "helper").path("models")).isEmpty();
        desk.change("kid", "1111", "allow", "who", "helper", "what", "phone:" + phone.key.id().substring(0, 16));
        assertThat(desk.says("sam", "models", "as", "helper").path("models").toString()).contains("small-phone");
        assertThat(desk.says("sam", "ask", "as", "helper", "prompt", "hello", "model", "small-phone").path("text").asText()).isEqualTo("the phone says: hello");
        // The address for programs asks in the form that model servers have, which a phone's model does not take: it
        // does not name the model there, and says that there is none when it is asked for.
        assertThat(desk.ask.models("sam:helper")).doesNotContain("small-phone");
        var body = LocalSocket.JSON.createObjectNode().put("model", "small-phone");
        body.putArray("messages").addObject().put("role", "user").put("content", "hello");
        assertThatThrownBy(() -> desk.ask.chat("sam:helper", body, body.toString(), null)).isInstanceOfSatisfying(Address.Refused.class, e -> assertThat(e.status).isEqualTo(404));
        assertThat(answered.get()).isEqualTo(1);
    }

    @Test
    void only_a_phone_lends_and_a_question_for_work_signs_nothing() throws Exception {
        assertThatThrownBy(() -> desk.says("kid", "lend", "model", "small-phone")).hasMessageContaining("does not know 'lend'");
        assertThatThrownBy(() -> desk.says("kid", "lent", "job", "x")).hasMessageContaining("does not know 'lent'");
        JsonNode nothing = phone.says("lend", "model", "small-phone", "stop", "");
        assertThat(nothing.path("lending").asBoolean()).isFalse();
        assertThat(phone.signed).as("the phone was asked to sign nothing for it").isEmpty();
        assertThatThrownBy(() -> phone.says("lend", "model", "Not A Name")).hasMessageContaining("a model's name is small letters");
    }
}
