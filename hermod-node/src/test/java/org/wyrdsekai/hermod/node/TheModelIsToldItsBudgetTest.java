package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.wyrdsekai.hermod.AdmissionGate;
import org.wyrdsekai.hermod.Cancel;
import org.wyrdsekai.hermod.Job;
import org.wyrdsekai.hermod.LocalDoor;
import org.wyrdsekai.hermod.Offer;
import org.wyrdsekai.hermod.SigningKey;
import org.wyrdsekai.hermod.Task;
import org.wyrdsekai.hermod.TaskEnvelope;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/** In 0.2.0 the door checked a token budget and the model was never told of it. */
class TheModelIsToldItsBudgetTest {

    private final SigningKey key = SigningKey.generate();
    private final CountDownLatch asked = new CountDownLatch(1);
    private final CountDownLatch release = new CountDownLatch(1);
    private volatile String body;
    private HttpServer server;
    private OpenAiChatExecutor executor;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/v1/chat/completions", x -> {
            body = new String(x.getRequestBody().readAllBytes());
            asked.countDown();
            try { if (body.contains("wait")) release.await(20, TimeUnit.SECONDS); } catch (InterruptedException e) { return; }
            var answer = "{\"choices\":[{\"message\":{\"content\":\"hi\"}}]}".getBytes();
            x.sendResponseHeaders(200, answer.length);
            x.getResponseBody().write(answer);
            x.close();
        });
        server.start();
        executor = new OpenAiChatExecutor("http://127.0.0.1:" + server.getAddress().getPort(), Duration.ofSeconds(20));
    }

    @AfterEach
    void stop() {
        release.countDown();
        server.stop(0);
    }

    private Job chat(long budget, Map<String, String> params) {
        return new Job(TaskEnvelope.seal(Task.of("inference.chat", "model", "", params, budget), "h", key.id(), key, key, key.id(), "o", Instant.now()), Offer.of("model", "small"));
    }

    @Test
    void as_max_tokens_and_it_is_the_model_that_was_lent() throws Exception {
        assertThat(executor.execute(chat(77, Map.of("prompt", "hello"))).output()).isEqualTo("hi");
        assertThat(new ObjectMapper().readTree(body).path("max_tokens").asLong()).isEqualTo(77);
        assertThat(new ObjectMapper().readTree(body).path("model").asText()).isEqualTo("small");
    }

    /** Found in review: the model was taken from the request, so whoever was lent a small one could have the largest. */
    @Test
    void and_another_model_cannot_be_asked_for() {
        assertThat(executor.execute(chat(77, Map.of("prompt", "hello", "model", "the-72b-one"))).error()).isEqualTo("this offer is another model");
        assertThat(body).as("no model was asked").isNull();
    }

    @Test
    void and_no_budget_is_no_chat() {
        assertThat(executor.execute(chat(0, Map.of("prompt", "hello"))).ok()).isFalse();
        assertThat(body).isNull();
    }

    @Test
    void and_a_cancelled_one_ends_at_once() throws Exception {
        var key = SigningKey.generate();
        var offer = Offer.of("model", "small");
        var request = TaskEnvelope.seal(Task.of("inference.chat", "model", "", Map.of("prompt", "wait"), 10), "h", key.id(), key, key, key.id(), offer.id(), Instant.now());
        var door = new LocalDoor("h", key, new AdmissionGate() {
            @Override public Decision consider(TaskEnvelope e) { return Decision.admit(); }
            @Override public boolean accepts(Cancel c) { return true; }
        }, id -> Optional.of(offer), executor);
        var answer = CompletableFuture.supplyAsync(() -> door.answer(request));
        assertThat(asked.await(10, TimeUnit.SECONDS)).isTrue();
        door.cancel(Cancel.of(request, key, Instant.now()));
        assertThat(answer.get(5, TimeUnit.SECONDS).reason()).isEqualTo("cancelled");
    }
}
