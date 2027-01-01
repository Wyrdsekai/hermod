package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** Large chats are whole at the address, and only they share the two places kept for them. */
class ALargeChatIsCarriedWholeAndOnlyLargeChatsShareTwoPlacesTest {

    private static final int CHAT_LIMIT = 4 * 1024 * 1024;
    private Address address;
    private final AtomicInteger chats = new AtomicInteger();
    private volatile CountDownLatch begun = new CountDownLatch(1);
    private volatile CountDownLatch finish = new CountDownLatch(0);

    @BeforeEach
    void anAddress() throws Exception {
        address = new Address(0, new Address.Answers() {
            @Override public Optional<String> whose(String key) { return Optional.ofNullable(Map.of("one-key", "one", "two-key", "two").get(key)); }
            @Override public List<String> models(String program) { return List.of("small"); }
            @Override public String chat(String program, JsonNode body, String text, java.util.function.Consumer<String> pieces) {
                chats.incrementAndGet();
                if (text.getBytes(StandardCharsets.UTF_8).length > 700_000) {
                    begun.countDown();
                    try { if (!finish.await(15, TimeUnit.SECONDS)) throw new AssertionError("the test did not let the chat finish"); }
                    catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new AssertionError(e); }
                }
                return text;
            }
            @Override public JsonNode house(String program, String what, Map<String, String> args) { return LlamaSwap.JSON.createObjectNode().put("program", program); }
        });
    }

    @AfterEach
    void close() { if (address != null) address.close(); }

    private HttpResponse<String> post(String path, String key, String body) throws Exception {
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + address.port() + path))
            .header("Authorization", "Bearer " + key).POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String chat(int padding) {
        var body = LlamaSwap.JSON.createObjectNode().put("model", "small");
        body.putArray("messages").addObject().put("role", "user").put("content", "x".repeat(padding));
        return body.toString();
    }

    private static String atChatLimit(int room) {
        var body = chat(0);
        return chat(room - body.getBytes(StandardCharsets.UTF_8).length);
    }

    @Test
    void a_request_over_the_old_limit_is_not_refused_and_the_new_one_is_exact() throws Exception {
        var large = chat(750_000);
        assertThat(post("/v1/chat/completions", "one-key", large).statusCode()).isEqualTo(200);
        assertThat(post("/v1/chat/completions", "one-key", atChatLimit(CHAT_LIMIT)).statusCode()).isEqualTo(200);
        var tooLarge = post("/v1/chat/completions", "one-key", atChatLimit(CHAT_LIMIT + 1));
        assertThat(tooLarge.statusCode()).isEqualTo(413);
        assertThat(tooLarge.body()).contains("4 MiB");
        assertThat(chats.get()).isEqualTo(2);
    }

    @Test
    void several_pictures_come_as_data_and_never_as_an_address() throws Exception {
        var body = LlamaSwap.JSON.createObjectNode().put("model", "small");
        var content = body.putArray("messages").addObject().put("role", "user").putArray("content");
        for (int i = 0; i < 12; i++) content.addObject().put("type", "image_url").putObject("image_url").put("url", "data:image/png;base64," + "QUJD".repeat(65_536));
        var encoded = body.toString();
        assertThat(encoded.getBytes(StandardCharsets.UTF_8)).hasSizeGreaterThan(700_000);
        assertThat(post("/v1/chat/completions", "one-key", encoded).statusCode()).isEqualTo(200);
    }

    @Test
    void only_large_chats_need_a_place_and_one_program_has_one_at_a_time() throws Exception {
        begun = new CountDownLatch(2);
        finish = new CountDownLatch(1);
        var first = CompletableFuture.supplyAsync(() -> quietly(() -> post("/v1/chat/completions", "one-key", chat(750_000))));
        var second = CompletableFuture.supplyAsync(() -> quietly(() -> post("/v1/chat/completions", "two-key", chat(750_001))));
        assertThat(begun.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(post("/v1/chat/completions", "two-key", chat(750_002)).statusCode()).as("two for the node").isEqualTo(429);
        assertThat(post("/v1/chat/completions", "one-key", chat(750_003)).statusCode()).as("one for the program").isEqualTo(429);
        // A third large request is refused before its body is even sent when Content-Length declares it large.
        try (var sock = new java.net.Socket("127.0.0.1", address.port())) {
            sock.setSoTimeout(3_000);
            var out = sock.getOutputStream();
            out.write(("POST /v1/chat/completions HTTP/1.1\r\nHost: 127.0.0.1\r\nAuthorization: Bearer one-key\r\nContent-Length: 900000\r\n\r\n")
                    .getBytes(StandardCharsets.UTF_8));
            out.flush();
            var statusLine = new java.io.BufferedReader(new java.io.InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8)).readLine();
            assertThat(statusLine).as("refused 429 before body bytes arrive").contains("429");
        }
        assertThat(post("/v1/chat/completions", "one-key", chat(20)).statusCode()).as("small chats are not counted here").isEqualTo(200);
        finish.countDown();
        assertThat(first.get(5, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
        assertThat(second.get(5, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
        assertThat(post("/v1/chat/completions", "one-key", chat(750_000)).statusCode()).as("a place is given back").isEqualTo(200);
    }

    @Test
    void a_house_question_keeps_its_old_limit() throws Exception {
        var empty = LlamaSwap.JSON.createObjectNode().put("machine", "").toString();
        var room = 700_000 - empty.getBytes(StandardCharsets.UTF_8).length;
        var small = LlamaSwap.JSON.createObjectNode().put("machine", "x".repeat(room)).toString();
        assertThat(small.getBytes(StandardCharsets.UTF_8)).hasSize(700_000);
        assertThat(post("/v1/house/status", "one-key", small).statusCode()).isEqualTo(200);
        var large = LlamaSwap.JSON.createObjectNode().put("machine", "x".repeat(room + 1)).toString();
        assertThat(large.getBytes(StandardCharsets.UTF_8)).hasSize(700_001);
        assertThat(post("/v1/house/status", "one-key", large).statusCode()).isEqualTo(413);
    }

    private static <T> T quietly(Callable<T> call) {
        try { return call.call(); } catch (Exception e) { throw new AssertionError(e); }
    }
}
