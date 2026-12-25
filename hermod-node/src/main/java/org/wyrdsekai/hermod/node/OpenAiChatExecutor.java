package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.wyrdsekai.hermod.Job;
import org.wyrdsekai.hermod.TaskExecutor;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

/**
 * The reference executor for a standalone compute node: runs
 * {@code inference.chat} envelopes against any OpenAI-compatible
 * chat-completions endpoint (llama.cpp server, vLLM, Ollama, SGLang…).
 *
 * <p>Params: {@code prompt}, optional {@code system}. The model is the one the offer names, and nothing a request
 * says gets it another: a param {@code model} that differs is a failure. The output is the assistant's message. The
 * request's token budget is passed on as {@code max_tokens}, so the model stops where the door was told it would.</p>
 *
 * <p>{@code inference.chat.full} (a serialized tool-carrying request)
 * is deliberately NOT handled here — that shape belongs to platforms
 * with their own request types. A node lends words, not opinions about
 * your schema.</p>
 */
public final class OpenAiChatExecutor implements TaskExecutor {

    /** The task type this executor handles. */
    public static final String TASK_TYPE = "inference.chat";

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final String baseUrl;
    private final HttpClient http;
    private final Duration timeout;

    /**
     * An executor that runs chat tasks against an OpenAI-compatible endpoint.
     *
     * @param baseUrl the endpoint, e.g. {@code http://127.0.0.1:8200}
     * @param timeout how long to wait before giving up on a request
     */
    public OpenAiChatExecutor(String baseUrl, Duration timeout) { this(baseUrl, timeout, Authorities.context()); }

    OpenAiChatExecutor(String baseUrl, Duration timeout, javax.net.ssl.SSLContext believes) {
        this.baseUrl = baseUrl.replaceAll("/v1/?$", "").replaceAll("/$", "");
        this.timeout = timeout != null ? timeout : Duration.ofSeconds(120);
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).sslContext(believes).build();
    }

    @Override
    public boolean handles(String taskType) {
        return TASK_TYPE.equals(taskType);
    }

    @Override
    public TaskResult execute(Job job) {
        var envelope = job.request();
        var model = job.offer().what();
        if (envelope.tokenBudget() <= 0) return TaskResult.fail(envelope.envelopeId(), "a chat needs a token budget");
        if (!envelope.params().getOrDefault("model", model).equals(model)) {
            return TaskResult.fail(envelope.envelopeId(), "this offer is another model");
        }
        try {
            var params = envelope.params();
            var messages = new ArrayList<Map<String, String>>();
            var system = params.getOrDefault("system", "");
            if (!system.isBlank()) {
                messages.add(Map.of("role", "system", "content", system));
            }
            messages.add(Map.of("role", "user",
                "content", params.getOrDefault("prompt", "")));

            var body = new LinkedHashMap<String, Object>();
            body.put("model", model);
            body.put("messages", messages);
            body.put("max_tokens", envelope.tokenBudget());

            var request = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + "/v1/chat/completions"))
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(
                    MAPPER.writeValueAsString(body)))
                .build();
            var call = http.sendAsync(request, HttpResponse.BodyHandlers.ofString());
            job.onCancel(() -> call.cancel(true)); // closes the connection; a model server stops writing when nobody reads
            var response = call.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            if (response.statusCode() != 200) {
                return TaskResult.fail(envelope.envelopeId(),
                    "inference endpoint returned " + response.statusCode());
            }
            var content = MAPPER.readTree(response.body())
                .path("choices").path(0).path("message").path("content").asText("");
            if (content.isBlank()) {
                return TaskResult.fail(envelope.envelopeId(),
                    "inference endpoint returned an empty completion");
            }
            return TaskResult.ok(envelope.envelopeId(), content);
        } catch (CancellationException e) {
            return TaskResult.fail(envelope.envelopeId(), "cancelled");
        } catch (ExecutionException e) {
            if (e.getCause() instanceof CancellationException) return TaskResult.fail(envelope.envelopeId(), "cancelled");
            if (e.getCause() instanceof java.io.IOException io && Authorities.said(io) instanceof Authorities.NotBelieved n) return TaskResult.fail(envelope.envelopeId(), n.getMessage());
            return TaskResult.fail(envelope.envelopeId(), "the inference endpoint failed: " + e.getCause().getClass().getSimpleName());
        } catch (Exception e) {
            return TaskResult.fail(envelope.envelopeId(), "the inference endpoint failed: " + e.getClass().getSimpleName());
        }
    }
}
