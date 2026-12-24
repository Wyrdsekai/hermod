package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.JsonNode;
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
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Whoever asks for it reads an answer as it is written, and does not wait for the whole: a program at the address,
 * a phone, and somebody who talks with a program of the house. The whole still comes, signed, and is what counts and
 * what is counted. Whoever did not ask for pieces is sent none, and whoever stops reading stops the work.
 */
class AnAnswerIsReadAsItIsWrittenAndTheWholeIsWhatCountsTest {

    @TempDir Path dir;
    private final Trial.Shifting clock = new Trial.Shifting();
    private PretendSwap swap;
    private Trial desk;
    private String key;

    @BeforeEach
    void aCardWithAModelAndAProgramThatMayUseIt() throws Exception {
        swap = new PretendSwap();
        desk = new Trial(dir, clock);
        desk.program.addressPort = 0;
        desk.swap = swap;
        desk.makeHouse();
        desk.says("sam", "page", "at", "127.0.0.1:0", "pin", "2468");
        desk.says("sam", "share-models", "url", swap.url(), "card", "0", "pin", "2468");
        for (int i = 0; i < 14; i++) { clock.pass(Duration.ofSeconds(5)); desk.program.house().cards().look(); } // a quiet minute, after which the card is lent
        soon("the model is free", () -> desk.says("sam", "status").path("machines").get(0).path("offers").toString().contains("{\"kind\":\"model\",\"what\":\"small\",\"state\":\"free\"}"));
        desk.change("sam", "2468", "program-add", "name", "reader");
        desk.change("sam", "2468", "allow", "who", "reader", "what", "models", "tokens", "100000");
        key = desk.says("sam", "program-key", "name", "reader", "pin", "2468").path("key").asText();
    }

    @AfterEach
    void stop() {
        desk.close();
        swap.close();
    }

    private static void soon(String what, Callable<Boolean> is) throws Exception {
        for (int i = 0; i < 250 && !is.call(); i++) Thread.sleep(40);
        assertThat(is.call()).as(what).isTrue();
    }

    /** One event of an answer that is read as it comes, and when it came. */
    private record Event(JsonNode said, String raw, long at) {}

    private HttpRequest asks(String body) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + desk.program.addressPort() + "/v1/chat/completions")).header("Authorization", "Bearer " + key)
            .POST(HttpRequest.BodyPublishers.ofString(body)).build();
    }

    /** Ask at the address, and read what comes line by line, as a program would that shows it to somebody. */
    private List<Event> read(String body) throws Exception {
        var events = new ArrayList<Event>();
        var r = HttpClient.newHttpClient().send(asks(body), HttpResponse.BodyHandlers.ofLines());
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(r.headers().firstValue("content-type")).contains("text/event-stream");
        r.body().forEach(line -> {
            if (!line.startsWith("data: ")) return;
            var said = line.substring(6);
            try { events.add(new Event(said.equals("[DONE]") ? null : LocalSocket.JSON.readTree(said), said, System.nanoTime())); } catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
        });
        return events;
    }

    private static String written(List<Event> events) {
        var all = new StringBuilder();
        for (var e : events) if (e.said() != null) all.append(e.said().path("choices").path(0).path("delta").path("content").asText(""));
        return all.toString();
    }

    @Test
    void at_the_address_each_change_goes_out_as_it_is_written_and_the_whole_ends_it() throws Exception {
        swap.firstAfterMs = 300;
        swap.paceMs = 250;
        var events = read("{\"model\":\"small\",\"messages\":[{\"role\":\"user\",\"content\":\"one two three four\"}],\"stream\":true,\"stream_options\":{\"include_usage\":true},\"max_tokens\":200}");
        assertThat(written(events)).isEqualTo("you said: one two three four");
        var deltas = events.stream().filter(e -> e.said() != null && e.said().path("choices").path(0).path("delta").has("content")).toList();
        assertThat(deltas).as("word by word, as the model wrote").hasSize(6);
        assertThat(deltas.get(0).said().path("choices").get(0).path("delta").path("role").asText()).isEqualTo("assistant");
        // Not when the answer was whole, and within a moment of the model's own first word.
        long after = (deltas.get(0).at() - swap.firstWordAt) / 1_000_000;
        System.out.println("MEASURED on one machine: the first piece left the address " + after + " ms after the model server wrote its first word; the last word was written " + (swap.lastWordAt - swap.firstWordAt) / 1_000_000 + " ms after the first");
        assertThat(after).as("ms from the model's first word to the first piece at the address").isLessThan(1000);
        assertThat(deltas.get(0).at()).as("the first piece is read before the last word is written").isLessThan(swap.lastWordAt);
        assertThat(deltas.get(1).at() - deltas.get(0).at()).as("and the pieces come apart, as they were written").isGreaterThan(Duration.ofMillis(100).toNanos());
        // In the usual form: one id throughout, how it ended, how much it was, and that it is done.
        assertThat(events.stream().filter(e -> e.said() != null).map(e -> e.said().path("id").asText()).distinct()).hasSize(1).first().asString().startsWith("chatcmpl-");
        assertThat(events.stream().filter(e -> e.said() != null).map(e -> e.said().path("object").asText()).distinct()).containsExactly("chat.completion.chunk");
        var ended = events.stream().filter(e -> e.said() != null && e.said().path("choices").path(0).path("finish_reason").isTextual()).toList();
        assertThat(ended).hasSize(1);
        assertThat(ended.get(0).said().path("choices").get(0).path("finish_reason").asText()).isEqualTo("stop");
        assertThat(events.get(events.size() - 2).said().path("usage").path("total_tokens").asInt()).isEqualTo(42);
        assertThat(events.get(events.size() - 1).raw()).isEqualTo("[DONE]");
        assertThat(events.stream().map(Event::raw)).as("nothing that tells of the machine that wrote").noneMatch(r -> r.contains(".gguf") || r.contains("timings") || r.contains("chatcmpl-local"));
        assertThat(swap.asked.get(swap.asked.size() - 1).path("stream").asBoolean()).as("the model server was asked to write piece by piece").isTrue();

        // Whoever asks for the whole gets the whole, and the model server is asked for the whole.
        var whole = HttpClient.newHttpClient().send(asks("{\"model\":\"small\",\"messages\":[{\"role\":\"user\",\"content\":\"one two\"}]}"), HttpResponse.BodyHandlers.ofString());
        assertThat(LocalSocket.JSON.readTree(whole.body()).path("choices").get(0).path("message").path("content").asText()).isEqualTo("you said: one two");
        assertThat(swap.asked.get(swap.asked.size() - 1).path("stream").asBoolean()).isFalse();
        // And what is refused is told as a refusal, not as an answer that begins and breaks off.
        var refused = HttpClient.newHttpClient().send(asks("{\"model\":\"none\",\"messages\":[{\"role\":\"user\",\"content\":\"x\"}],\"stream\":true}"), HttpResponse.BodyHandlers.ofString());
        assertThat(refused.statusCode()).isEqualTo(404);
        // What was used is counted once, from the whole: the pieces add nothing to it.
        assertThat(desk.says("sam", "used").toString()).contains("84");
    }

    @Test
    void whoever_stops_reading_stops_the_model() throws Exception {
        swap.paceMs = 150;
        var long1 = "a b c d e f g h i j k l m n o p q r s t u v w x y z a b c d e f g h i j k l m n o p q r s t u v w x y z";
        var r = HttpClient.newHttpClient().send(asks("{\"model\":\"small\",\"messages\":[{\"role\":\"user\",\"content\":\"" + long1 + "\"}],\"stream\":true}"), HttpResponse.BodyHandlers.ofInputStream());
        var in = r.body();
        assertThat(new String(in.readNBytes(6))).isEqualTo("data: ");
        in.close(); // they have read enough
        soon("the model server is left alone: nobody reads what it would still write", () -> swap.leftUnread.get() == 1 && swap.working.get() == 0);
        assertThat(swap.lastWordAt - swap.firstWordAt).as("it stopped long before the fifty-odd words were written").isLessThan(Duration.ofSeconds(4).toNanos());
    }

    private PretendPhone phoneOf(String user, String pin, String name) throws Exception {
        var phone = new PretendPhone(desk, clock);
        var shown = desk.says(user, "pair");
        phone.scan(shown.path("url").asText().replaceFirst(".*#", "").replaceFirst("\\..*", ""), name);
        var p = desk.says(user, "paired", "pairing", shown.path("pairing").asText());
        desk.says(user, "sign", "plan", p.path("plan").asText(), p.path("needs").asText(), p.path("needs").asText().equals("pin") ? pin : Trial.PASSPHRASE);
        return phone;
    }

    @Test
    void a_phone_that_asks_to_read_along_is_given_what_was_written_since_it_last_asked() throws Exception {
        var phone = phoneOf("sam", "2468", "sam's phone");
        swap.firstAfterMs = 200;
        swap.paceMs = 300;
        var answer = phone.says("ask", "prompt", "one two three", "model", "small", "pieces", "yes");
        assertThat(answer.path("text").asText()).as("the whole, at the end").isEqualTo("you said: one two three");
        assertThat(String.join("", phone.more)).as("and before it, what was written so far, each time the phone asked").isEqualTo("you said: one two three");
        assertThat(phone.more.size()).as("a few at a time, and not all at the end").isGreaterThan(2);
        assertThat(phone.signed).as("the phone signed the request, in which it asks for pieces itself").anyMatch(s -> s.contains("pieces"));
        // A phone that does not ask for pieces is given the whole and nothing before it.
        phone.more.clear();
        assertThat(phone.says("ask", "prompt", "one two", "model", "small").path("text").asText()).isEqualTo("you said: one two");
        assertThat(phone.more).isEmpty();
        assertThat(swap.asked.get(swap.asked.size() - 1).path("stream").asBoolean()).isFalse();
    }

    @Test
    void a_program_of_the_house_answers_in_pieces_and_whoever_asked_to_reads_along() throws Exception {
        desk.change("sam", Trial.PASSPHRASE, "program-add", "name", "library", "house", "yes");
        var serves = new AtomicBoolean(true);
        var asked = new CopyOnWriteArrayList<JsonNode>();
        var serving = new Thread(() -> {
            while (serves.get()) {
                try {
                    var q = desk.says("library", "serve").path("question");
                    if (q.isMissingNode()) continue;
                    asked.add(q);
                    var id = q.path("id").asText();
                    if (q.path("pieces").asBoolean()) {
                        for (var word : List.of("the ", "atlas ", "is ", "upstairs")) {
                            assertThat(desk.says("library", "answer", "id", id, "piece", word).path("taken").asBoolean()).isTrue();
                            Thread.sleep(250);
                        }
                    }
                    desk.says("library", "answer", "id", id, "text", "the atlas is upstairs");
                } catch (Exception e) { if (serves.get()) throw new IllegalStateException(e); }
            }
        }, "a-program-serves");
        serving.setDaemon(true);
        serving.start();
        try {
            clock.pass(Duration.ofMinutes(1));
            soon("it is offered", () -> desk.program.serving().answers("library"));
            var phone = phoneOf("sam", "2468", "sam's phone");
            var answer = phone.says("say", "program", "library", "text", "where is the atlas", "pieces", "yes");
            assertThat(answer.path("text").asText()).isEqualTo("the atlas is upstairs");
            assertThat(String.join("", phone.more)).isEqualTo("the atlas is upstairs");
            assertThat(phone.more.size()).isGreaterThan(1);
            assertThat(asked.get(0).path("pieces").asBoolean()).as("the program is told that somebody reads along").isTrue();
            // Whoever did not ask to read along gets the whole, and the program is not told to write in pieces.
            phone.more.clear();
            assertThat(phone.says("say", "program", "library", "text", "again").path("text").asText()).isEqualTo("the atlas is upstairs");
            assertThat(desk.says("sam", "say", "program", "library", "text", "from a keyboard").path("text").asText()).isEqualTo("the atlas is upstairs");
            assertThat(phone.more).isEmpty();
            assertThat(asked.get(1).has("pieces") || asked.get(2).has("pieces")).isFalse();
            // A piece for a question that nobody waits for any more is not taken, and neither is one from another program's account.
            assertThat(desk.says("library", "answer", "id", asked.get(0).path("id").asText(), "piece", "late").path("taken").asBoolean()).isFalse();
        } finally {
            serves.set(false);
            desk.says("library", "serve", "stop", "");
            serving.join(30_000);
        }
    }
}
