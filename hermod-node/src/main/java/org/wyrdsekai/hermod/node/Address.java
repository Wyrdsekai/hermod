package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;

/**
 * The address for programs: on this machine only, in the form that model servers usually have ({@code /v1/models} and
 * {@code /v1/chat/completions}), so that a program needs nothing but another address and a key. Each program is somebody in
 * the house, with grants and limits of its own, and the key says which.
 */
final class Address implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(Address.class);
    static final int PORT = 4220;
    /** A large chat has room for a long context and several pictures; the transport leaves twice as much again for its envelope. */
    static final int LARGEST_CHAT = 4 * 1024 * 1024;
    /** A question to the house itself stays small. */
    private static final int LARGEST_HOUSE = 700_000;
    /** Only large chats use these: ordinary requests keep the concurrency they had. */
    private static final int LARGE_CHATS_AT_ONCE = 2;

    /** What went wrong, in the numbers that programs know. */
    static final class Refused extends Exception {
        private static final long serialVersionUID = 1;
        final int status;
        Refused(int status, String why) { super(why); this.status = status; }
    }

    /** Whoever answers. */
    interface Answers {
        /** Whose a key is. */
        Optional<String> whose(String key);
        /** The models that a program may use and that are there now. */
        List<String> models(String program);
        /**
         * Have a model answer.
         *
         * @param pieces takes each change to the answer as it is written, as a {@code delta} in JSON; nothing when the whole is asked for
         */
        String chat(String program, JsonNode body, String text, java.util.function.Consumer<String> pieces) throws Refused;
        /** What a program asks of the house itself, by name, with what it says with it: the same that the command asks for it. */
        JsonNode house(String program, String what, java.util.Map<String, String> args) throws Refused;
    }

    private final HttpServer http;
    private final Semaphore largeChats = new Semaphore(LARGE_CHATS_AT_ONCE);
    private final ConcurrentHashMap<String, Semaphore> largeByProgram = new ConcurrentHashMap<>();
    private final ExecutorService threads = Executors.newCachedThreadPool(r -> {
        var t = new Thread(r, "hermod-address");
        t.setDaemon(true);
        return t;
    });

    Address(int port, Answers answers) throws IOException {
        http = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0);
        http.setExecutor(threads);
        http.createContext("/", x -> {
            try (x) {
                try { answer(x, answers); }
                catch (Refused e) { send(x, e.status, error(e.status, e.getMessage())); }
                catch (RuntimeException e) {
                    log.warn("hermod: a program's request failed", e);
                    send(x, 500, error(500, "something went wrong here"));
                }
            }
        });
        http.start();
    }

    int port() { return http.getAddress().getPort(); }

    private void answer(HttpExchange x, Answers answers) throws IOException, Refused {
        var path = x.getRequestURI().getPath().replaceFirst("/$", "");
        var key = Optional.ofNullable(x.getRequestHeaders().getFirst("Authorization")).filter(a -> a.startsWith("Bearer ")).map(a -> a.substring(7).strip()).orElse("");
        var program = answers.whose(key).orElseThrow(() -> new Refused(401, "this address needs the key of a program of this machine: hermod program key <name>"));
        if (path.equals("/v1/models") && x.getRequestMethod().equals("GET")) {
            var o = LlamaSwap.JSON.createObjectNode().put("object", "list");
            var data = o.putArray("data");
            for (var m : answers.models(program)) data.addObject().put("id", m).put("object", "model").put("owned_by", "house");
            send(x, 200, o.toString().getBytes(StandardCharsets.UTF_8));
        } else if (path.equals("/v1/chat/completions") && x.getRequestMethod().equals("POST")) {
            long declared = declaredLength(x);
            if (declared > LARGEST_CHAT) throw new Refused(413, "a chat request may have 4 MiB here");
            if (declared > LARGEST_HOUSE) {
                withLargeChatPermit(program, () -> {
                    var b = x.getRequestBody().readNBytes(LARGEST_CHAT + 1);
                    if (b.length > LARGEST_CHAT) throw new Refused(413, "a chat request may have 4 MiB here");
                    chat(x, answers, program, parseChat(b), b);
                });
            } else {
                var head = x.getRequestBody().readNBytes(LARGEST_HOUSE + 1);
                if (head.length <= LARGEST_HOUSE) {
                    chat(x, answers, program, parseChat(head), head);
                } else {
                    withLargeChatPermit(program, () -> {
                        var rest = x.getRequestBody().readNBytes(LARGEST_CHAT - head.length + 1);
                        if (head.length + rest.length > LARGEST_CHAT) throw new Refused(413, "a chat request may have 4 MiB here");
                        var b = new byte[head.length + rest.length];
                        System.arraycopy(head, 0, b, 0, head.length);
                        System.arraycopy(rest, 0, b, head.length, rest.length);
                        chat(x, answers, program, parseChat(b), b);
                    });
                }
            }
        } else if (path.startsWith("/v1/house/") && x.getRequestMethod().equals("POST")) {
            var what = path.substring("/v1/house/".length());
            var b = x.getRequestBody().readNBytes(LARGEST_HOUSE + 1);
            if (b.length > LARGEST_HOUSE) throw new Refused(413, "a request to the house may have 700 KB here");
            var args = new java.util.TreeMap<String, String>();
            if (b.length > 0) {
                JsonNode body;
                try { body = LlamaSwap.JSON.readTree(b); } catch (IOException e) { throw new Refused(400, "what is said with it is not JSON"); }
                if (body == null || !body.isObject()) throw new Refused(400, "what is said with it is one JSON object of texts");
                for (var f : (Iterable<java.util.Map.Entry<String, JsonNode>>) body::fields) {
                    if (!f.getValue().isValueNode()) throw new Refused(400, "what is said with it is one JSON object of texts");
                    args.put(f.getKey(), f.getValue().asText());
                }
            }
            if (!what.matches("[a-z][a-z-]{0,31}")) throw new Refused(404, "there is no such thing to ask");
            send(x, 200, answers.house(program, what, args).toString().getBytes(StandardCharsets.UTF_8));
        } else {
            throw new Refused(404, "there is /v1/models, /v1/chat/completions and /v1/house/<what> here");
        }
    }

    @FunctionalInterface
    private interface ChatWork { void run() throws IOException, Refused; }

    private static long declaredLength(HttpExchange x) {
        var raw = x.getRequestHeaders().getFirst("Content-Length");
        if (raw == null || raw.isBlank()) return -1;
        try { return Long.parseLong(raw.strip()); } catch (NumberFormatException e) { return -1; }
    }

    private static JsonNode parseChat(byte[] b) throws Refused {
        JsonNode body;
        try { body = LlamaSwap.JSON.readTree(b); } catch (IOException e) { throw new Refused(400, "the request is not JSON"); }
        if (body == null || !body.isObject()) throw new Refused(400, "the request is not JSON");
        return body;
    }

    private void withLargeChatPermit(String program, ChatWork work) throws IOException, Refused {
        var own = largeByProgram.computeIfAbsent(program, p -> new Semaphore(1));
        if (!own.tryAcquire()) throw new Refused(429, "this program already has a large chat request running");
        try {
            if (!largeChats.tryAcquire()) throw new Refused(429, "two large chat requests are already running on this machine");
            try { work.run(); } finally { largeChats.release(); }
        } finally { own.release(); }
    }

    private static void chat(HttpExchange x, Answers answers, String program, JsonNode body, byte[] b) throws IOException, Refused {
        if (!body.path("stream").asBoolean()) {
            send(x, 200, answers.chat(program, body, new String(b, StandardCharsets.UTF_8), null).getBytes(StandardCharsets.UTF_8));
            return;
        }
        // Asked for piece by piece: each change goes out as it comes from the machine that writes, and the whole ends it.
        var written = new Written(x, body.path("model").asText(""));
        String said;
        try {
            said = answers.chat(program, body, new String(b, StandardCharsets.UTF_8), written::piece);
        } catch (Refused e) {
            if (!written.begun()) throw e;
            written.failed(e.getMessage()); // what was read cannot be taken back: the stream says why it ends
            return;
        }
        if (written.begun()) written.end(said, body.path("stream_options").path("include_usage").asBoolean());
        else stream(x, said, body.path("stream_options").path("include_usage").asBoolean());
    }

    /**
     * An answer that goes out as it is written, in the usual form of chunks. Nothing is sent before the first piece
     * is there, so that a refusal can still be told as one.
     */
    private static final class Written {
        private final HttpExchange x;
        private final com.fasterxml.jackson.databind.node.ObjectNode chunk;
        private java.io.OutputStream out;

        Written(HttpExchange x, String model) {
            this.x = x;
            this.chunk = LlamaSwap.JSON.createObjectNode().put("id", "chatcmpl-" + org.wyrdsekai.hermod.Keys.randomId()).put("object", "chat.completion.chunk")
                .put("created", System.currentTimeMillis() / 1000).put("model", model);
        }

        boolean begun() { return out != null; }

        private void event(JsonNode o) throws IOException {
            if (out == null) {
                x.getResponseHeaders().set("Content-Type", "text/event-stream");
                x.getResponseHeaders().set("Cache-Control", "no-store");
                x.sendResponseHeaders(200, 0);
                out = x.getResponseBody();
            }
            out.write(("data: " + o + "\n\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
        }

        /** One change to the answer. Whoever reads has gone when it cannot be written, and then the work is stopped by this failing. */
        void piece(String delta) {
            try {
                var c = chunk.deepCopy();
                c.putArray("choices").addObject().put("index", 0).putNull("finish_reason").set("delta", LlamaSwap.JSON.readTree(delta));
                event(c);
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }

        /** The whole is there: how it ended, how much it was if that was asked for, and that it is done. */
        void end(String said, boolean withUsage) throws IOException {
            var whole = LlamaSwap.JSON.readTree(said);
            var last = chunk.deepCopy();
            var choice = last.putArray("choices").addObject().put("index", 0);
            choice.set("finish_reason", whole.path("choices").path(0).path("finish_reason"));
            choice.putObject("delta");
            event(last);
            if (withUsage && whole.has("usage")) {
                var u = chunk.deepCopy();
                u.putArray("choices");
                u.set("usage", whole.path("usage"));
                event(u);
            }
            out.write("data: [DONE]\n\n".getBytes(StandardCharsets.UTF_8));
            out.flush();
        }

        void failed(String why) {
            try {
                var o = LlamaSwap.JSON.createObjectNode();
                o.putObject("error").put("message", why).put("type", "house");
                event(o);
            } catch (IOException e) { /* nobody reads any more */ }
        }
    }

    /** For programs that read an answer piece by piece. It comes whole from the other machine, and so in one piece. */
    private static void stream(HttpExchange x, String said, boolean withUsage) throws IOException {
        var a = (com.fasterxml.jackson.databind.node.ObjectNode) LlamaSwap.JSON.readTree(said);
        var usage = a.remove("usage");
        a.put("object", "chat.completion.chunk");
        for (var c : a.path("choices")) {
            var choice = (com.fasterxml.jackson.databind.node.ObjectNode) c;
            var delta = choice.remove("message");
            if (delta != null) {
                int n = 0;
                for (var t : delta.path("tool_calls")) ((com.fasterxml.jackson.databind.node.ObjectNode) t).put("index", n++);
                choice.set("delta", delta);
            }
        }
        x.getResponseHeaders().set("Content-Type", "text/event-stream");
        x.sendResponseHeaders(200, 0);
        var out = x.getResponseBody();
        out.write(("data: " + a + "\n\n").getBytes(StandardCharsets.UTF_8));
        if (withUsage && usage != null) {
            a.putArray("choices");
            a.set("usage", usage);
            out.write(("data: " + a + "\n\n").getBytes(StandardCharsets.UTF_8));
        }
        out.write("data: [DONE]\n\n".getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] error(int status, String why) {
        var o = LlamaSwap.JSON.createObjectNode();
        o.putObject("error").put("message", why).put("type", status == 429 ? "rate_limit_exceeded" : status >= 500 ? "server_error" : "invalid_request_error").put("code", status);
        return o.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void send(HttpExchange x, int status, byte[] b) throws IOException {
        x.getResponseHeaders().set("Content-Type", "application/json");
        x.sendResponseHeaders(status, b.length);
        x.getResponseBody().write(b);
    }

    @Override
    public void close() {
        http.stop(0);
        threads.shutdownNow();
    }
}
