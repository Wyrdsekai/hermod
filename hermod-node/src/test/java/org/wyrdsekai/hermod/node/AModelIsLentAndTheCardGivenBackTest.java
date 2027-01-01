package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** One machine with a card and a model server that its house uses too. Between machines it is the same door. */
class AModelIsLentAndTheCardGivenBackTest {

    @TempDir Path dir;
    private final Trial.Shifting clock = new Trial.Shifting();
    private Trial desk;
    private PretendSwap swap;

    @BeforeEach
    void aCardWithModels() throws Exception {
        swap = new PretendSwap();
        desk = new Trial(dir, clock);
        desk.program.addressPort = 0;
        desk.swap = swap;
        desk.makeHouse();
        assertThat(desk.says("sam", "share-models", "url", swap.url(), "card", "0", "pin", "2468").path("text").asText()).contains("small, large");
        quietMinute();
        soon("free", () -> model("small").equals("free"));
    }

    @AfterEach
    void stop() {
        assertThat(swap.askedThrough.get()).as("the model server takes any other question for use: it would load the model for it, and keep it loaded").isZero();
        desk.close();
        swap.close();
    }

    private static void soon(String what, Callable<Boolean> is) throws Exception {
        for (int i = 0; i < 150 && !is.call(); i++) Thread.sleep(40);
        assertThat(is.call()).as(what).isTrue();
    }

    private void look() { clock.pass(Duration.ofSeconds(5)); desk.program.house().cards().look(); }

    private void quietMinute() { for (int i = 0; i < 14; i++) look(); }

    private String state(String kind, String what) throws Exception {
        for (var o : desk.says("sam", "status").path("machines").get(0).path("offers")) if (o.path("kind").asText().equals(kind) && (what.isEmpty() || o.path("what").asText().equals(what))) return o.path("state").asText();
        return "";
    }

    private String model(String name) throws Exception { return state("model", name); }

    private CompletableFuture<String> asks(String prompt) {
        return CompletableFuture.supplyAsync(() -> {
            try { return desk.says("sam", "ask", "prompt", prompt, "model", "small").path("text").asText(); } catch (Exception e) { return "no: " + e.getMessage(); }
        });
    }

    // ── lending ──

    @Test
    void a_question_is_answered_and_what_it_really_used_is_counted() throws Exception {
        assertThat(asks("hello").get(5, TimeUnit.SECONDS)).isEqualTo("you said: hello");
        assertThat(swap.asked.get(0).path("max_tokens").asLong()).isEqualTo(Asking.TOKENS);
        desk.says("kid", "hello", "name", "Kim", "pin", "1111");
        desk.change("sam", "2468", "let-in", "name", "Kim");
        assertThatThrownBy(() -> desk.says("kid", "ask", "prompt", "x")).hasMessage("there is no model in the house now that you may use");
        desk.change("sam", "2468", "allow", "who", "Kim", "what", "models", "tokens", "100");
        assertThat(desk.says("kid", "ask", "prompt", "x", "tokens", "90").path("text").asText()).isEqualTo("you said: x");
        assertThat(desk.says("kid", "ask", "prompt", "x", "tokens", "58").path("text").asText()).as("42 were used and not 90").isEqualTo("you said: x");
        assertThatThrownBy(() -> desk.says("kid", "ask", "prompt", "x", "tokens", "17")).hasMessageContaining("16 tokens are left for today");
    }

    @Test
    void who_used_how_much_is_told_to_whoever_lends_and_to_each_their_own() throws Exception {
        assertThat(asks("hello").get(5, TimeUnit.SECONDS)).isEqualTo("you said: hello");
        desk.says("kid", "hello", "name", "Kim", "pin", "1111");
        desk.change("sam", "2468", "let-in", "name", "Kim", "groups", "household");
        desk.says("kid", "ask", "prompt", "x");
        desk.says("kid", "ask", "prompt", "y");
        assertThat(Hermod.used(desk.says("sam", "used"))).contains("Kim: 84 tokens in 2 requests, on desk", "sam: 42 tokens in 1 requests");
        assertThat(Hermod.used(desk.says("kid", "used"))).startsWith("Kim: 84 tokens").doesNotContain("sam");
        desk.restart();
        assertThat(Hermod.used(desk.says("kid", "used", "days", "1"))).startsWith("Kim: 84 tokens");
        clock.pass(Duration.ofDays(40));
        assertThat(Hermod.used(desk.says("sam", "used"))).isEqualTo("nothing in 31 days\n");
        assertThat(Hermod.used(desk.says("sam", "used", "days", "92"))).contains("Kim");
        clock.pass(Duration.ofDays(60));
        desk.program.house().ledger().trim(clock.instant());
        assertThat(java.nio.file.Files.readString(desk.home.state().resolve("door.log"))).as("three months, and it does not grow for ever").isEmpty();
        assertThatThrownBy(() -> desk.says("sam", "used", "days", "x")).hasMessageContaining("so many days");
    }

    @Test
    void one_at_a_time_and_the_next_waits_for_its_turn() throws Exception {
        swap.slow = true;
        var first = asks("first");
        soon("it works", () -> swap.working.get() == 1);
        soon("and others are told", () -> model("small").equals("lent") && model("large").equals("lent") && state("card", "").equals("lent"));
        var second = asks("second");
        Thread.sleep(700);
        assertThat(second).isNotDone();
        assertThat(swap.working.get()).isEqualTo(1);
        swap.slow = false;
        assertThat(first.get(5, TimeUnit.SECONDS)).isEqualTo("you said: first");
        assertThat(second.get(10, TimeUnit.SECONDS)).isEqualTo("you said: second");
        soon("free again", () -> model("small").equals("free"));
    }

    @Test
    void a_model_that_was_loaded_for_a_loan_does_not_stay_for_ever() throws Exception {
        asks("hello").get(5, TimeUnit.SECONDS);
        quietMinute();
        assertThat(swap.loaded).as("somebody may ask again").isEqualTo("small");
        for (int i = 0; i < 125; i++) look();
        assertThat(swap.unloaded).containsExactly("small");
    }

    // ── giving back ──

    @Test
    void mine_now_takes_nothing_new_lets_running_work_finish_and_gives_the_memory_back() throws Exception {
        swap.slow = true;
        var running = asks("running");
        soon("it works", () -> swap.working.get() == 1);
        look();
        assertThat(desk.says("guest", "mine").path("text").asText()).isEqualTo("yours for 12 hours; somebody's work on it has up to 60 seconds to finish, and nothing new begins");
        assertThat(model("small")).as("at once").isEqualTo("coming back");
        assertThat(asks("too late").get(5, TimeUnit.SECONDS)).isEqualTo("no: the house is using 'small' now");
        look();
        assertThat(swap.unloaded).as("not under somebody's hands").isEmpty();
        swap.slow = false;
        assertThat(running.get(5, TimeUnit.SECONDS)).isEqualTo("you said: running");
        soon("the model is out", () -> { look(); return swap.loaded.isEmpty(); });
        soon("and it is the house's", () -> { look(); return model("small").equals("busy"); });
        assertThat(swap.unloaded).containsExactly("small");
    }

    @Test
    void work_that_takes_longer_than_its_notice_is_stopped_and_told_why() throws Exception {
        swap.slow = true;
        var running = asks("a long story");
        soon("it works", () -> swap.working.get() == 1);
        desk.says("guest", "mine");
        for (int i = 0; i < 11; i++) look(); // 55 seconds
        assertThat(running).isNotDone();
        look();
        look();
        assertThat(running.get(10, TimeUnit.SECONDS)).as("there is no other machine to ask").isEqualTo("no: the house is using 'small' now");
        swap.slow = false;
        soon("the model is out all the same", () -> { look(); return swap.loaded.isEmpty(); });
    }

    /** Found on a real house: lending space on a machine had its card and its models read busy to everybody for a minute. */
    @Test
    void what_else_a_machine_begins_to_lend_does_not_make_its_card_read_busy() throws Exception {
        assertThat(state("card", "")).isEqualTo("free");
        desk.says("root", "share-upkeep");
        assertThat(state("card", "")).as("the service read its settings anew; what its card was seen to do is still known").isEqualTo("free");
        assertThat(model("small")).isEqualTo("free");
        desk.says("root", "share-upkeep", "not", "");
        assertThat(state("card", "")).isEqualTo("free");
        // A card that is lent anew is looked at anew: nothing is known of it yet.
        desk.says("sam", "share", "card", "0", "not", "", "pin", "2468");
        desk.says("sam", "share", "card", "0", "pin", "2468");
        assertThat(state("card", "")).as("lent anew, it is not free until it has been seen quiet").isNotEqualTo("free");
    }

    /**
     * Found on a real machine: a newer version was put on it while a loan's model was on its card. From then on that
     * model counted as the machine's own, and "mine" left it there.
     */
    @Test
    void what_a_loan_loaded_is_still_a_loans_when_the_service_is_started_anew_and_is_not_left_on_the_card() throws Exception {
        asks("hello").get(5, TimeUnit.SECONDS);
        assertThat(swap.loaded).isEqualTo("small");
        desk.restart();
        // After a start a card is not lent until it was seen quiet for a minute. What the house itself had put there goes in that minute.
        soon("the loan's model is taken off the card", () -> { look(); return swap.loaded.isEmpty(); });
        quietMinute();
        soon("and the card is lent again", () -> model("small").equals("free"));
        // What the machine's own people had loaded stays, as before, through a start too.
        swap.loaded = "small";
        desk.restart();
        quietMinute();
        soon("lent again", () -> model("small").equals("free"));
        assertThat(swap.loaded).as("a model that was not a loan's is the machine's own, and stays").isEqualTo("small");
    }

    @Test
    void a_game_takes_the_card_back_too() throws Exception {
        asks("hello").get(5, TimeUnit.SECONDS);
        assertThat(swap.loaded).isEqualTo("small");
        desk.computing = "a-game 3000";
        soon("the model makes room", () -> { look(); return swap.loaded.isEmpty(); });
        soon("busy", () -> { look(); return state("card", "").equals("busy"); });
    }

    // ── what is the house's own ──

    @Test
    void a_model_that_the_house_had_loaded_is_never_unloaded() throws Exception {
        swap.loaded = "small";
        look();
        assertThat(model("small")).as("loaded and idle").isEqualTo("free");
        asks("hello").get(5, TimeUnit.SECONDS);
        desk.says("guest", "mine");
        for (int i = 0; i < 10; i++) look();
        assertThat(swap.unloaded).isEmpty();
        assertThat(state("card", "")).isEqualTo("busy");
    }

    @Test
    void the_house_asking_its_own_model_makes_it_busy_and_then_the_model_is_the_houses() throws Exception {
        asks("hello").get(5, TimeUnit.SECONDS);
        swap.ofTheHouse = 1;
        for (int i = 0; i < 7; i++) look(); // a quarter of a minute in which it could still be the loan, and ten seconds
        assertThat(model("small")).isEqualTo("busy");
        swap.ofTheHouse = 0;
        quietMinute();
        assertThat(model("small")).isEqualTo("free");
        for (int i = 0; i < 130; i++) look();
        assertThat(swap.unloaded).as("the house used it, so it stays").isEmpty();
    }

    @Test
    void its_own_lending_does_not_look_like_the_house_using_it() throws Exception {
        for (boolean tells : List.of(true, false)) {
            swap.tellsSlots = tells;
            swap.slow = true;
            var running = asks("long");
            soon("it works", () -> swap.working.get() == 1);
            for (int i = 0; i < 8; i++) look();
            assertThat(model("small")).as("slots told: " + tells).isEqualTo("lent");
            assertThat(running).isNotDone();
            swap.slow = false;
            running.get(5, TimeUnit.SECONDS);
        }
    }

    @Test
    void a_model_server_that_does_not_answer_lends_nothing_and_comes_back() throws Exception {
        var all = List.copyOf(swap.models);
        swap.close();
        look();
        soon("nothing is offered", () -> model("small").isEmpty());
        assertThat(state("card", "")).as("the card itself is still there").isEqualTo("free");
        assertThat(all).isNotEmpty();
    }

    /** On the machine this was first tried for there were two model servers, for one card. */
    @Test
    void a_model_of_another_server_on_the_same_card_keeps_loans_away() throws Exception {
        asks("hello").get(5, TimeUnit.SECONDS);
        desk.computing = "llama-server 12000";
        for (int i = 0; i < 3; i++) look();
        assertThat(model("small")).as("a server that was told to stop takes a moment").isEqualTo("free");
        soon("the loan's model makes room for it", () -> { look(); return swap.loaded.isEmpty(); });
        soon("busy", () -> { look(); return model("small").equals("busy"); });
        desk.computing = "";
        quietMinute();
        assertThat(model("small")).isEqualTo("free");
    }

    /** On another there is a small server for embeddings, which its owner said may stay. */
    @Test
    void what_was_said_to_may_stay_beside_the_models_keeps_nobody_away() throws Exception {
        desk.says("sam", "share", "card", "0", "runners", "embeddings,llama-server", "pin", "2468");
        desk.computing = "embeddings 1100";
        quietMinute();
        soon("free", () -> { look(); return model("small").equals("free"); });
        assertThat(asks("hello").get(40, TimeUnit.SECONDS)).isEqualTo("you said: hello");
        quietMinute();
        assertThat(model("small")).isEqualTo("free");
    }

    // ── the address for programs ──

    private HttpResponse<String> http(String path, String key, String body) throws Exception {
        var q = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + desk.program.addressPort() + path));
        if (!key.isEmpty()) q.header("Authorization", "Bearer " + key);
        return HttpClient.newHttpClient().send((body.isEmpty() ? q.GET() : q.POST(HttpRequest.BodyPublishers.ofString(body))).build(), HttpResponse.BodyHandlers.ofString());
    }

    private String program(String name, String... allow) throws Exception {
        desk.change("sam", "2468", "program-add", "name", name);
        if (allow.length > 0) desk.change("sam", "2468", "allow", allow);
        return desk.says("sam", "program-key", "name", name, "pin", "2468").path("key").asText();
    }

    @Test
    void a_program_finds_the_models_at_an_address_with_a_key_of_its_own() throws Exception {
        assertThat(desk.program.addressPort()).as("no address while nobody has a key").isZero();
        var key = program("library", "who", "library", "what", "models", "tokens", "5000");
        assertThat(http("/v1/models", "", "").statusCode()).isEqualTo(401);
        assertThat(http("/v1/models", "hermod-guess", "").statusCode()).isEqualTo(401);
        assertThat(http("/v1/models", key, "").body()).contains("\"id\":\"small\"", "\"id\":\"large\"");
        var r = http("/v1/chat/completions", key, "{\"model\":\"small\",\"messages\":[{\"role\":\"user\",\"content\":\"hello\"}],\"temperature\":0.2,\"max_tokens\":100,\"id_slot\":3,\"lora\":[]}");
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(r.body()).contains("you said: hello", "\"total_tokens\":42", "\"model\":\"small\"").doesNotContain(".gguf", "timings");
        var asked = swap.asked.get(swap.asked.size() - 1);
        assertThat(asked.path("temperature").asDouble()).isEqualTo(0.2);
        assertThat(asked.has("id_slot") || asked.has("lora")).as("only what shapes the answer goes on").isFalse();
        var streamed = http("/v1/chat/completions", key, "{\"model\":\"small\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}],\"stream\":true}").body();
        assertThat(streamed).startsWith("data: {").contains("\"delta\":{\"role\":\"assistant\",\"content\":\"you \"}", "\"delta\":{\"content\":\"said: \"}", "\"delta\":{\"content\":\"hi\"}").endsWith("data: [DONE]\n\n");
        assertThat(http("/v1/chat/completions", key, "{\"model\":\"none\",\"messages\":[{\"role\":\"user\",\"content\":\"x\"}]}").statusCode()).isEqualTo(404);
        assertThat(http("/v1/chat/completions", key, "{\"model\":\"small\",\"max_tokens\":9000,\"messages\":[{\"role\":\"user\",\"content\":\"x\"}]}").statusCode()).as("more than its day has").isEqualTo(429);
        assertThat(http("/v1/chat/completions", key, "not json").statusCode()).isEqualTo(400);
        assertThat(http("/elsewhere", key, "").statusCode()).isEqualTo(404);
        var fresh = desk.says("sam", "program-key", "name", "library", "pin", "2468").path("key").asText();
        assertThat(http("/v1/models", key, "").statusCode()).as("the earlier key is good no more").isEqualTo(401);
        assertThat(http("/v1/models", fresh, "").statusCode()).isEqualTo(200);
    }

    @Test
    void a_large_coding_request_reaches_the_model_whole() throws Exception {
        var key = program("library", "who", "library", "what", "models");
        var prompt = "a large coding context: " + "quote \" slash \\ and Unicode \u00e9\n".repeat(25_000);
        var body = LlamaSwap.JSON.createObjectNode().put("model", "small");
        body.putArray("messages").addObject().put("role", "user").put("content", prompt);
        var encoded = LlamaSwap.JSON.writeValueAsString(body);
        assertThat(encoded.getBytes(java.nio.charset.StandardCharsets.UTF_8)).hasSizeGreaterThan(700_000);
        var r = http("/v1/chat/completions", key, encoded);
        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
        assertThat(swap.asked.get(swap.asked.size() - 1).path("messages").path(0).path("content").asText()).isEqualTo(prompt);
    }

    /** The model server would fetch it from inside the house, whatever it is. */
    @Test
    void a_picture_comes_with_the_request_and_never_as_an_address() throws Exception {
        var key = program("library", "who", "library", "what", "models");
        int before = swap.asked.size();
        var body = "{\"model\":\"small\",\"messages\":[{\"role\":\"user\",\"content\":[{\"type\":\"text\",\"text\":\"what is this\"},{\"type\":\"image_url\",\"image_url\":{\"url\":\"%s\"}}]}]}";
        for (var bad : List.of("http://10.0.0.1/router", "file:///etc/passwd", "HTTPS://x")) assertThat(http("/v1/chat/completions", key, body.formatted(bad)).statusCode()).as(bad).isEqualTo(400);
        assertThat(swap.asked).hasSize(before);
        assertThat(http("/v1/chat/completions", key, body.formatted("data:image/png;base64,AAAA")).statusCode()).isEqualTo(200);
    }

    // ── agents ──

    @Test
    void an_agent_asks_a_model_as_itself_and_what_it_proposes_is_signed_by_its_person_or_not() throws Exception {
        desk.change("sam", "2468", "program-add", "name", "claude");
        assertThatThrownBy(() -> desk.says("sam", "ask", "as", "claude", "prompt", "x")).hasMessageContaining("that you may use");
        assertThat(desk.says("sam", "propose", "as", "claude", "who", "claude", "what", "models", "tokens", "500", "why", "because I say so").path("text").asText()).contains("nothing has changed");
        assertThatThrownBy(() -> desk.says("sam", "ask", "as", "claude", "prompt", "x")).hasMessageContaining("that you may use");
        var p = desk.says("sam", "proposals").path("proposals").get(0);
        assertThat(p.path("says").asText()).startsWith("Claude may use any model of the house, 500 tokens a day").doesNotContain("because I say so");
        assertThat(desk.says("kid", "proposals").path("proposals")).as("only its own person sees it").isEmpty();
        assertThatThrownBy(() -> desk.change("kid", "1111", "proposal", "number", "1")).hasMessageContaining("does not know you");
        assertThatThrownBy(() -> desk.change("sam", "0000", "proposal", "number", "1")).hasMessage("that is not your PIN");
        assertThat(desk.change("sam", "2468", "proposal", "number", "1")).singleElement().asString().startsWith("Claude may use any model");
        assertThat(desk.says("sam", "ask", "as", "claude", "prompt", "x", "tokens", "100").path("text").asText()).isEqualTo("you said: x");
        assertThat(desk.says("sam", "proposals").path("proposals")).isEmpty();
        // A number is a proposal's own for as long as anything is known of it: the next one does not get the number of one that is done with.
        assertThat(desk.says("sam", "propose", "as", "claude", "who", "everyone", "what", "everything").path("number").asInt()).isEqualTo(2);
        assertThatThrownBy(() -> desk.says("sam", "decline", "number", "1")).hasMessage("there is no proposal 1");
        desk.says("sam", "decline", "number", "2");
        assertThat(desk.says("sam", "proposals").path("proposals")).isEmpty();
        assertThat(desk.says("sam", "proposed", "as", "claude").path("proposed").toString()).contains("\"number\":1").contains("\"became\":\"signed\"").contains("\"became\":\"put away\"");
        assertThatThrownBy(() -> desk.says("sam", "propose", "as", "claude", "who", "nobody-here", "what", "models")).hasMessageContaining("no person");
        for (int i = 0; i < 20; i++) desk.says("sam", "propose", "as", "claude", "who", "claude", "what", "cards");
        assertThatThrownBy(() -> desk.says("sam", "propose", "as", "claude", "who", "claude", "what", "cards")).hasMessageContaining("nobody has answered");
    }
}
