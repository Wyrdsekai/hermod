package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

/**
 * A model server that loads and unloads models as they are asked for: llama-swap, with llama.cpp behind it. What is used
 * here was tried with versions 255 and 284: {@code /v1/models}, {@code /running}, {@code /api/models/unload/<model>} and
 * {@code /v1/chat/completions}. The house's own programs use the same server, so this never unloads what it did not load.
 *
 * <p>Nothing else is asked through it. It takes every other question for use of the model: it would load one that is not
 * there, and never unload one that it was told to unload when it is idle, so that the card is free for a game. What a
 * model is working on is asked of the model's own server, whose address is in {@code /running}.</p>
 */
final class LlamaSwap {

    static final ObjectMapper JSON = new ObjectMapper();
    /** The program that it starts for each model, by the name that the card shows. */
    static final String STARTS = "llama-server";
    private static final Duration SOON = Duration.ofSeconds(5);
    /** The most text of one model answer kept here, in UTF-8 bytes, across all its parts. */
    static final int LARGEST_ANSWER = 4 * 1024 * 1024;

    private static final class TooLarge extends IOException {
        TooLarge() { super("the model's answer is too large; ask for less"); }
    }

    private final String url;
    private final HttpClient http;

    LlamaSwap(String url) { this(url, Authorities.context()); }

    /** @param believes whose certificates count, at an {@code https} address */
    LlamaSwap(String url, javax.net.ssl.SSLContext believes) {
        if (!url.matches("https?://[A-Za-z0-9.\\[\\]:-]+/?")) throw new IllegalArgumentException("a model server is written like http://127.0.0.1:8211");
        this.url = url.replaceAll("/$", "");
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).version(HttpClient.Version.HTTP_1_1).sslContext(believes).build();
    }

    /** The models it can load. */
    List<String> models() throws IOException {
        var out = new ArrayList<String>();
        for (var m : get(url + "/v1/models").path("data")) {
            var id = m.path("id").asText();
            if (!id.isEmpty() && id.length() <= 100 && id.chars().noneMatch(Character::isISOControl)) out.add(id);
        }
        return out;
    }

    /** The models in memory now, each with the address of its own server, which is empty when that is not told. */
    Map<String, String> loaded() throws IOException {
        var out = new LinkedHashMap<String, String>();
        for (var m : get(url + "/running").path("running")) if (!m.path("state").asText().equals("stopped")) out.put(m.path("model").asText(), m.path("proxy").asText(""));
        return out;
    }

    /**
     * How many requests a model works on, whoever sent them; -1 when its server does not say.
     *
     * @param itsServer from {@link #loaded}
     */
    int working(String itsServer) {
        if (!itsServer.matches("http://[A-Za-z0-9.\\[\\]:/_-]+")) return -1;
        try {
            int n = 0;
            var slots = get(itsServer.replaceAll("/$", "") + "/slots");
            if (!slots.isArray()) return -1;
            for (var s : slots) if (s.path("is_processing").asBoolean()) n++;
            return n;
        } catch (IOException e) {
            return -1;
        }
    }

    void unload(String model) throws IOException {
        var r = send(HttpRequest.newBuilder(URI.create(url + "/api/models/unload/" + encoded(model))).timeout(Duration.ofSeconds(30)).POST(HttpRequest.BodyPublishers.noBody()).build());
        if (r.statusCode() != 200) throw new IOException("it answered " + r.statusCode());
    }

    /** An answer, or why there is none. {@code begun} says whether the model worked on it, and so whether it used anything. */
    record Answer(JsonNode said, String error, boolean begun) {}

    /**
     * Have a model answer.
     *
     * @param body   the request in the usual form
     * @param stopBy given what stops it, once it has begun
     */
    Answer chat(ObjectNode body, Duration patience, Consumer<Runnable> stopBy) {
        try {
            var call = http.sendAsync(HttpRequest.newBuilder(URI.create(url + "/v1/chat/completions")).timeout(patience).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(JSON.writeValueAsBytes(body))).build(), HttpResponse.BodyHandlers.ofInputStream());
            stopBy.accept(() -> call.cancel(true)); // closes the connection, and then the model stops
            var r = call.get(patience.toMillis(), TimeUnit.MILLISECONDS);
            try (var in = r.body()) {
                var bytes = in.readNBytes(r.statusCode() == 200 ? LARGEST_ANSWER + 1 : 100_000);
                if (r.statusCode() == 200 && (bytes.length > LARGEST_ANSWER || in.read() >= 0)) return new Answer(null, "the model's answer is too large; ask for less", true);
                var said = JSON.readTree(bytes);
                if (r.statusCode() != 200) {
                    var why = said.path("error").path("message").asText("");
                    return new Answer(null, "the model server answered " + r.statusCode() + (why.isEmpty() ? "" : ": " + why.substring(0, Math.min(300, why.length()))), false);
                }
                return new Answer(said, "", true);
            }
        } catch (CancellationException e) {
            return new Answer(null, "cancelled", true);
        } catch (TimeoutException e) {
            return new Answer(null, "the model took too long", true);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof CancellationException) return new Answer(null, "cancelled", true);
            return failed(e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Answer(null, "interrupted", true);
        } catch (IOException e) {
            return new Answer(null, e instanceof TooLarge ? e.getMessage() : "the model server said something that cannot be read", true);
        }
    }

    /**
     * Have a model answer, and be handed what it writes as it writes it. The answer is the same as from
     * {@link #chat(ObjectNode, Duration, Consumer)}: the whole, put together from what was written.
     *
     * @param body    the request in the usual form; that it is to be written piece by piece is said here
     * @param stopBy  given what stops it, once it has begun
     * @param written takes each change as the model server sends it: the {@code delta} of a chunk
     */
    Answer chat(ObjectNode body, Duration patience, Consumer<Runnable> stopBy, Consumer<JsonNode> written) {
        body.put("stream", true).putObject("stream_options").put("include_usage", true); // or nothing says how much was read and written
        java.io.InputStream in = null;
        var late = new java.util.concurrent.atomic.AtomicBoolean();
        java.util.concurrent.ScheduledFuture<?> watch = null;
        try {
            var call = http.sendAsync(HttpRequest.newBuilder(URI.create(url + "/v1/chat/completions")).timeout(patience).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(JSON.writeValueAsBytes(body))).build(), HttpResponse.BodyHandlers.ofInputStream());
            var r = call.get(patience.toMillis(), TimeUnit.MILLISECONDS);
            var stream = in = r.body();
            // The answer has begun, so only closing what is read stops it: that closes the connection, and then the model stops.
            Runnable stop = () -> { try { stream.close(); } catch (IOException e) { /* closed is closed */ } };
            stopBy.accept(stop);
            watch = CLOCK.schedule(() -> { late.set(true); stop.run(); }, patience.toMillis(), TimeUnit.MILLISECONDS);
            if (r.statusCode() != 200) {
                var why = JSON.readTree(stream.readNBytes(100_000)).path("error").path("message").asText("");
                return new Answer(null, "the model server answered " + r.statusCode() + (why.isEmpty() ? "" : ": " + why.substring(0, Math.min(300, why.length()))), false);
            }
            var whole = new Whole();
            var lines = new BoundedLines(stream, LARGEST_ANSWER + 64 * 1024);
            for (var line = lines.readLine(); line != null; line = lines.readLine()) {
                if (!line.startsWith("data:")) continue;
                var said = line.substring(5).strip();
                if (said.equals("[DONE]")) break;
                var chunk = JSON.readTree(said);
                if (chunk.has("error")) return new Answer(null, "the model server failed: " + chunk.path("error").path("message").asText("").transform(w -> w.substring(0, Math.min(300, w.length()))), true);
                var delta = whole.take(chunk);
                if (delta != null) written.accept(delta);
            }
            return whole.finished() ? new Answer(whole.said(), "", true) : new Answer(null, "the model server stopped before the answer was whole", true);
        } catch (CancellationException e) {
            return new Answer(null, "cancelled", true);
        } catch (TimeoutException e) {
            return new Answer(null, "the model took too long", true);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof CancellationException) return new Answer(null, "cancelled", true);
            return failed(e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Answer(null, "interrupted", true);
        } catch (IOException e) {
            // Closed from here: stopped by whoever asked, or it took too long. Anything else is the model server's doing.
            return new Answer(null, e instanceof TooLarge ? e.getMessage() : late.get() ? "the model took too long" : in != null ? "cancelled" : "the model server said something that cannot be read", true);
        } finally {
            if (watch != null) watch.cancel(false);
            if (in != null) try { in.close(); } catch (IOException e) { /* closed is closed */ }
        }
    }

    private static final java.util.concurrent.ScheduledExecutorService CLOCK = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> { var t = new Thread(r, "hermod-model-clock"); t.setDaemon(true); return t; });

    /**
     * Reads UTF-8 lines from an SSE stream with a hard byte bound per line so a single huge
     * newline-free chunk cannot allocate without limit before {@link Whole} sees it.
     */
    private static final class BoundedLines {
        private final java.io.BufferedInputStream in;
        private final int limit;

        BoundedLines(java.io.InputStream in, int limit) {
            this.in = new java.io.BufferedInputStream(in, 8192);
            this.limit = limit;
        }

        String readLine() throws IOException {
            var out = new java.io.ByteArrayOutputStream();
            int b = in.read();
            if (b == -1) return null;
            while (b != -1 && b != '\n') {
                if (b != '\r') {
                    if (out.size() >= limit) throw new TooLarge();
                    out.write(b);
                }
                b = in.read();
            }
            return out.toString(StandardCharsets.UTF_8);
        }
    }

    /**
     * An answer that comes in pieces, put together: what a model server would have said had it been asked for the
     * whole. One answer is asked for, so one is put together.
     */
    static final class Whole {
        static final int MOST_TOOL_CALLS = 128;
        private final ObjectNode said = JSON.createObjectNode();
        private final ObjectNode message = JSON.createObjectNode().put("role", "assistant");
        private final StringBuilder content = new StringBuilder();
        private final StringBuilder reasoning = new StringBuilder();
        private final java.util.TreeMap<Integer, ObjectNode> calls = new java.util.TreeMap<>();
        private String finish;
        private int kept;

        /** Take one chunk. @return what it changes of the answer, to be handed on; or nothing */
        JsonNode take(JsonNode chunk) throws IOException {
            if (!said.has("created") && chunk.has("created")) said.set("created", chunk.path("created"));
            if (chunk.path("usage").isObject()) said.set("usage", chunk.path("usage"));
            var choice = chunk.path("choices").path(0);
            if (choice.isMissingNode() || choice.path("index").asInt(0) != 0) return null;
            if (choice.path("finish_reason").isTextual()) finish = choice.path("finish_reason").asText();
            var delta = choice.path("delta");
            if (!delta.isObject()) return null;
            if (delta.path("content").isTextual()) {
                var text = delta.path("content").asText();
                room(text);
                content.append(text);
            }
            if (delta.path("reasoning_content").isTextual()) {
                var text = delta.path("reasoning_content").asText();
                room(text);
                reasoning.append(text);
            }
            for (var c : delta.path("tool_calls")) {
                int idx = c.path("index").asInt(0);
                var call = calls.get(idx);
                if (call == null) {
                    if (calls.size() >= MOST_TOOL_CALLS) throw new TooLarge();
                    roomBytes(64);
                    call = JSON.createObjectNode();
                    call.put("type", "function").putObject("function").put("name", "").put("arguments", "");
                    calls.put(idx, call);
                }
                if (c.path("id").isTextual()) {
                    room(c.path("id").asText());
                    call.put("id", c.path("id").asText());
                }
                if (c.path("type").isTextual()) {
                    room(c.path("type").asText());
                    call.put("type", c.path("type").asText());
                }
                var f = (ObjectNode) call.path("function");
                if (c.path("function").path("name").isTextual()) {
                    var text = c.path("function").path("name").asText();
                    room(text);
                    f.put("name", f.path("name").asText() + text);
                }
                if (c.path("function").path("arguments").isTextual()) {
                    var text = c.path("function").path("arguments").asText();
                    room(text);
                    f.put("arguments", f.path("arguments").asText() + text);
                }
            }
            // Only what shapes the answer is handed on: a chunk also tells of speeds and paths on this machine.
            var on = JSON.createObjectNode();
            for (var name : List.of("role", "content", "reasoning_content", "tool_calls")) if (delta.has(name) && !delta.path(name).isNull()) on.set(name, delta.path(name));
            return on.isEmpty() ? null : on;
        }

        private void room(String text) throws TooLarge {
            roomBytes(text.getBytes(StandardCharsets.UTF_8).length);
        }

        private void roomBytes(int n) throws TooLarge {
            kept = Math.addExact(kept, n);
            if (kept > LARGEST_ANSWER) throw new TooLarge();
        }

        boolean finished() { return finish != null; }

        JsonNode said() {
            if (!reasoning.isEmpty()) message.put("reasoning_content", reasoning.toString());
            if (calls.isEmpty() || !content.isEmpty()) message.put("content", content.toString()); else message.putNull("content");
            if (!calls.isEmpty()) calls.values().forEach(message.putArray("tool_calls")::add);
            var choice = said.putArray("choices").addObject().put("index", 0).put("finish_reason", finish);
            choice.set("message", message);
            return said;
        }
    }

    private static Answer failed(Throwable why) {
        if (why instanceof IOException e && Authorities.said(e) instanceof Authorities.NotBelieved n) return new Answer(null, n.getMessage(), false);
        return new Answer(null, "the model server failed: " + why.getClass().getSimpleName(), !(why instanceof java.net.ConnectException));
    }

    private JsonNode get(String address) throws IOException {
        var r = send(HttpRequest.newBuilder(URI.create(address)).timeout(SOON).build());
        if (r.statusCode() != 200) throw new IOException("the model server answered " + r.statusCode());
        return JSON.readTree(r.body());
    }

    private HttpResponse<byte[]> send(HttpRequest q) throws IOException {
        try { return http.send(q, HttpResponse.BodyHandlers.ofByteArray()); }
        catch (IOException e) { throw Authorities.said(e); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException("interrupted"); }
    }

    private static String encoded(String model) { return URLEncoder.encode(model, StandardCharsets.UTF_8).replace("+", "%20"); }
}
