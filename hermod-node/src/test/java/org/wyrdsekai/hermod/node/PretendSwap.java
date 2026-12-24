package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/** A model server for tests, that answers as llama-swap 284 does. It takes memory while a model is loaded, and a prompt "slow" works until it is let go. */
final class PretendSwap implements AutoCloseable {

    final HttpServer http;
    final List<String> models = new CopyOnWriteArrayList<>(List.of("small", "large"));
    volatile String loaded = "";
    final AtomicInteger working = new AtomicInteger();
    final AtomicInteger askedThrough = new AtomicInteger();
    /** Requests of the house's own programs, which hermod does not see. */
    volatile int ofTheHouse;
    volatile boolean slow;
    /** Asked to write piece by piece, it waits so long before the first word and between any two. */
    volatile long firstAfterMs;
    volatile long paceMs;
    /** When it wrote the first word of the last answer that it wrote piece by piece, and the last one: by {@link System#nanoTime}. */
    volatile long firstWordAt;
    volatile long lastWordAt;
    /** How many answers it was still writing when whoever read them went away. */
    final AtomicInteger leftUnread = new AtomicInteger();
    volatile boolean tellsSlots = true;
    final List<JsonNode> asked = new CopyOnWriteArrayList<>();
    final List<String> unloaded = new CopyOnWriteArrayList<>();

    PretendSwap() throws IOException {
        http = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        http.setExecutor(Executors.newCachedThreadPool(r -> { var t = new Thread(r); t.setDaemon(true); return t; }));
        http.createContext("/", x -> {
            try (x) {
                var path = x.getRequestURI().getPath();
                var o = LlamaSwap.JSON.createObjectNode();
                int status = 200;
                if (path.equals("/v1/models")) {
                    var d = o.putArray("data");
                    models.forEach(m -> d.addObject().put("id", m));
                } else if (path.equals("/running")) {
                    var r = o.putArray("running");
                    if (!loaded.isEmpty()) r.addObject().put("model", loaded).put("state", "ready").put("cmd", "/secret/path").put("proxy", "http://127.0.0.1:" + x.getLocalAddress().getPort() + "/itself");
                } else if (path.startsWith("/upstream/")) { // the real one loads the model for this, or keeps it loaded
                    askedThrough.incrementAndGet();
                    loaded = path.split("/")[2];
                } else if (path.equals("/itself/slots") && tellsSlots && !loaded.isEmpty()) {
                    var a = LlamaSwap.JSON.createArrayNode();
                    for (int i = 0; i < working.get() + ofTheHouse; i++) a.addObject().put("id", i).put("is_processing", true);
                    a.addObject().put("id", 99).put("is_processing", false);
                    reply(x, 200, a.toString());
                    return;
                } else if (path.startsWith("/api/models/unload/")) {
                    unloaded.add(path.substring(19));
                    if (loaded.equals(path.substring(19))) loaded = "";
                } else if (path.equals("/v1/chat/completions")) {
                    var q = LlamaSwap.JSON.readTree(x.getRequestBody().readAllBytes());
                    asked.add(q);
                    if (!models.contains(q.path("model").asText())) { status = 404; o.putObject("error").put("message", "no router for requested model"); }
                    else {
                        loaded = q.path("model").asText();
                        working.incrementAndGet();
                        try { while (slow) Thread.sleep(20); } catch (InterruptedException e) { return; } finally { working.decrementAndGet(); }
                        if (q.path("stream").asBoolean()) {
                            written(x, q);
                            return;
                        }
                        o.put("model", "/models/" + loaded + ".gguf").put("created", 1).putObject("timings").put("prompt_ms", 5);
                        o.putArray("choices").addObject().put("index", 0).put("finish_reason", "stop").putObject("message").put("role", "assistant")
                            .put("content", "you said: " + q.path("messages").path(q.path("messages").size() - 1).path("content").asText());
                        o.putObject("usage").put("prompt_tokens", 30).put("completion_tokens", 12).put("total_tokens", 42);
                    }
                } else status = 404;
                reply(x, status, o.toString());
            } catch (IOException gone) { /* nobody reads any more */ }
        });
        http.start();
    }

    /** The same answer, written word by word as a model server writes: each chunk tells of this machine too, as a real one does. */
    private void written(com.sun.net.httpserver.HttpExchange x, JsonNode q) throws IOException {
        var answer = "you said: " + q.path("messages").path(q.path("messages").size() - 1).path("content").asText();
        x.getResponseHeaders().set("Content-Type", "text/event-stream");
        x.sendResponseHeaders(200, 0);
        var out = x.getResponseBody();
        working.incrementAndGet();
        try {
            var words = answer.split("(?<= )");
            for (int i = 0; i < words.length; i++) {
                try { Thread.sleep(i == 0 ? firstAfterMs : paceMs); } catch (InterruptedException e) { return; }
                var c = LlamaSwap.JSON.createObjectNode().put("id", "chatcmpl-local").put("object", "chat.completion.chunk").put("created", 1).put("model", "/models/" + loaded + ".gguf");
                var delta = c.putArray("choices").addObject().put("index", 0).putNull("finish_reason").putObject("delta");
                if (i == 0) delta.put("role", "assistant");
                delta.put("content", words[i]);
                c.putObject("timings").put("prompt_ms", 5);
                out.write(("data: " + c + "\n\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
                out.flush();
                if (i == 0) firstWordAt = System.nanoTime();
                lastWordAt = System.nanoTime();
            }
            var end = LlamaSwap.JSON.createObjectNode().put("id", "chatcmpl-local").put("object", "chat.completion.chunk").put("created", 1).put("model", "/models/" + loaded + ".gguf");
            end.putArray("choices").addObject().put("index", 0).put("finish_reason", "stop").putObject("delta");
            out.write(("data: " + end + "\n\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
            if (q.path("stream_options").path("include_usage").asBoolean()) {
                var usage = LlamaSwap.JSON.createObjectNode().put("id", "chatcmpl-local").put("object", "chat.completion.chunk").put("created", 1);
                usage.putArray("choices");
                usage.putObject("usage").put("prompt_tokens", 30).put("completion_tokens", 12).put("total_tokens", 42);
                out.write(("data: " + usage + "\n\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
            out.write("data: [DONE]\n\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            out.flush();
        } catch (IOException gone) {
            leftUnread.incrementAndGet(); // whoever read it closed the connection: a real model stops then
        } finally {
            working.decrementAndGet();
            x.close();
        }
    }

    private static void reply(com.sun.net.httpserver.HttpExchange x, int status, String s) throws IOException {
        var b = s.getBytes();
        x.sendResponseHeaders(status, b.length);
        x.getResponseBody().write(b);
    }

    String url() { return "http://127.0.0.1:" + http.getAddress().getPort(); }

    @Override public void close() { slow = false; http.stop(0); }
}
